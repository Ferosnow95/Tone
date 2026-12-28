# Technical notes

How Tone works inside, and what changed in each version. The overview is in the [README](../README.md).

## 0.3.3.2

The preamp has its own card and switch at the top of Dynamics. "Lower preamp" turns it on, says how far it went and offers Undo; while it is on, the level shows under the graph and opens the card. Before, it changed a slider inside the limiter card without a word. Saved cuts stay active.

## 0.3.3.1

A new signing key, kept outside the repository. Versions up to 0.3.3 have to be uninstalled first, which clears their settings; see [SIGNING.md](SIGNING.md).

## 0.3.3

Up to three scripts at once, eight new ones, and two touches on Home. Saved profiles load unchanged and sound the same.

- **Script stack.** The Scripts card holds up to three scripts, each with its own switch and parameters. They run in the order shown, and can be moved and removed. Depth surround has its own slot and runs before them. A script that fails or produces bad samples is switched off alone.
- **Old settings.** A running script becomes the first entry. A script that was picked but not running is kept, switched off. Older versions cannot read the new script settings.
- **New scripts.** De-esser, Mono bass, Punch, Tape, Vinyl, 8D rotation, Tremolo and auto-pan, Air. The picker is grouped into Fix, Space, Movement, Colour and Utility, with imported ones under My scripts.
- **Scroll cue.** The folded Home shows "Rooms and effects" above the tabs while there is more below. In short windows only the arrow remains.
- **Burst.** The hero shape has rounded tips and valleys.

## 0.3.2.1

Swipe sideways to move between tabs. The page follows the finger; a short flick or a third of the width changes it. Sliders, the dial and the graph keep their own drags. On wide layouts the swipe belongs to the right side.

## 0.3.2

The rest of libjamesdsp for captured apps, a parametric equaliser, and reorganised menus. Profiles from 0.3.1.1 load unchanged and sound the same: every new effect starts off.

### Getting around
- **Tabs.** Home (narrow screens only), Tone, Space and Dynamics. The chip with the app's name opens Pipeline, whose tiles run in processing order.
- **Cards.** One per effect, with its switch and a line saying what it is set to. An effect set to nothing starts closed and says "Off".
- **Needs capture.** While the current app uses system effects, the capture-only cards are gathered under this heading with a button to switch the app over.
- **Docked graph (cover screen).** Tap or drag the handle to fold it into a strip with a small curve, and back; the choice is remembered. Dynamics shows the strip.
- **Settings.** Appearance, Apps, Saved outputs, About and diagnostics, each on its own page.
- **Gamepad.** D-pad or stick to move, A to select, B back, L1/R1 tabs, hold X for the original. On the graph, A starts editing: left/right and up/down move between points and change gain. In parametric mode left/right is frequency, up/down gain, L2/R2 width, Y (or A) the next point.

### Effects
| Screen | Effect | Apps on system effects |
|---|---|---|
| Tone | EQ curve: Simple (ten points) or Parametric (up to 32 peak, shelf, pass and notch filters; both, left or right). Parametric replaces the ten points | yes, as a 30 band curve, left and right averaged |
| Tone | Bass, Loudness, Balance, AutoEQ, target and tilt | yes |
| Tone | DDC (`.vdc`; captured apps run the file's own filters when it has 44.1 and 48 kHz sets) | yes, as a 30 band curve |
| Tone | Virtual bass, Volume-aware loudness, Hearing match | no |
| Space | Reverb (adjustable) and Virtualizer | yes |
| Space | Reverb studio presets, Depth surround, Crossfeed, Stereo widening, Convolver (as is, trimmed, minimum phase; level normalising) | no |
| Dynamics | Compressor and night mode, Dynamic bass, Analog warmth, Limiter and preamp | yes (preamp trim: capture) |
| Dynamics | Multiband compander (seven bands), Vacuum tube, Ear safety, Scripts (LiveProg) | no |

- **Parametric EQ on the graph.** Drag a point sideways for frequency and up or down for gain, pinch for width, long-press empty space to add, double tap to zero. The editor for the selected point is in the EQ curve card. "Start from my simple curve" turns the ten points into filters.
- **One script at a time.** Depth surround is the bundled `depthsurround.eel`, so it and the Scripts card switch each other off.
- **Hearing match.** A guided test per headphone, ear by ear; boosts of 0 to 8 dB with a matching cut so nothing gets louder. It is not a medical test, not an audiogram and not a hearing aid.
- **Ear safety.** A weekly dose estimate after WHO / ITU-T H.870 (80 dBA for 40 hours is 100 %), with reminders, a spike guard and an automatic guard. It is computed from the digital signal and an assumed headphone loudness: an estimate, not a measurement.
- **A/B.** "Hold: original" bypasses all of it. Styles leave the new effects as they are. The style formerly called "Depth surround" is now "Wide stage".

## 0.3.1.1

A visualizer that sets the Space amount in place of the unfolded hero, a layout with a side rail for low landscape windows (handhelds such as the AYN Odin 3), gamepad control (D-pad or stick to move, A to select, B to go back, L1/R1 for tabs, hold X for the original), and capture support where Shizuku runs as root.

## 0.3.1

New interface; the audio engines are unchanged apart from read-only taps for the graph.

- Live graph, docked in the navigation bar on the cover screen and on the left when unfolded. It shows the combined response of everything applied. Drag one of the ten band points to change its gain, double tap to set it to 0 dB.
- Spectrum on the graph (bars, filled, line or off; behind or over the curve; speed; peak hold), from the capture engine's output or from the Visualizer for system-effect apps.
- Left and right meters beside the graph on the capture engine, with "Lower preamp" when a channel goes over. System effects give no per-channel levels, so no meters are shown there.
- "Hold: original" under the graph.
- Five hero shapes (Cookie, Pebble, Clover, Burst, Ripple), filled to the Space amount.

Screen renders for review are written to `app/build/shots` by `./gradlew :app:testDebugUnitTest`.

## How it works
- Finds audio sessions from `OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION` broadcasts and by polling
  `dumpsys media.audio_flinger` / `dumpsys audio` through a Shizuku user service (every 2 s while something plays).
- Per session it holds insert effects at maximum priority: EnvironmentalReverb (insert descriptor
  `c7a511a0-a3bb-11df-860e-0002a5d5c51b`, created by reflection), Virtualizer, DynamicsProcessing
  (30-band third-octave pre-EQ with every EQ layer summed into it, a 4-band compressor, a 30-band post-EQ and a limiter) and LoudnessEnhancer.
- Effects stay alive for 15 s after a session closes. Parameters and the enabled state are re-asserted within
  about 100 ms of an OPEN, a thread/track change, a route change, or a lost enable/control callback. A 3 s watchdog
  checks the dump (present, enabled, our pid holds control). Every re-assert is logged; long-press the Pipeline
  button to view or export the log.
- Settings are stored separately for headphones and speaker.

## Diagnostics
Long-press the title on Home, or use the overflow icon: Share diagnostics (zip: event log, settings with the
mapped engine values, every parameter write with return code and readback, DynamicsProcessing as applied, raw
dumpsys, filtered logcat, device info), Event log, Verbose logging (logs each change from UI value to written
value, readback and a Visualizer level before and after) and Self-check (each effect at maximum against bypass).

## Capability probe and switches (0.1.2)

On the first effect creation per device the app probes each reverb parameter (write plus readback, bisecting min and max), the virtualizer strength, loudness gain and DynamicsProcessing band gain. Results are cached per device, shown in the diagnostics (capabilities.json), and every mapped value is clamped to them. Re-probe from the overflow menu. Every effect and the Tone and Space groups have their own on/off switch, stored per device profile.

Virtualizer modes follow the output by default (Auto: headphones, Bluetooth and wired are binaural, the speaker is transaural). A mode the device refuses is remembered per output and the effect falls back to its own automatic mode.

## 0.2.0 / 0.2.1

All of it runs inside the existing per-session DynamicsProcessing; nothing new is attached to a session.

- **AutoEQ.** Headphone profiles come from the AutoEq database (`ParametricEQ.txt`: preamp plus peak, low-shelf and high-shelf filters). The picker is searchable; the index and each profile are cached on the phone, so it works offline after the first download. Imported filters can be edited (preamp, type, frequency, gain, Q, add or remove). The profile is remembered per output (Bluetooth address, falling back to the device name) and switches when that output connects. It is one layer of the pre-EQ, summed with your own curve.
- **Target curves and tilts.** Harman, Neutral and Harman + bass, plus bass tilt and treble tilt (+-6 dB). With an AutoEQ profile active a target only adds its difference to Harman, which those profiles already contain.
- **Bass tuner and balance.** Low-shelf corner frequency (40 to 250 Hz) with the bass amount; left/right balance through the per-channel input gain.
- **Effect styles.** Depth surround, Club, Live stage and Intimate: one tap sets the room, virtualizer and a few tone settings. Editing any of them clears the highlight.
- **Dynamics.** Four-band compressor with a Night mode (strong compression, makeup gain, tighter limiter, noise gate), dynamic bass (a low-band lift that is compressed away towards full scale), analog warmth (low-mid lift and slight high-shelf rolloff in the post-EQ, plus a soft compressor on the mid bands).
- **ViPER DDC library.** A searchable picker (like AutoEQ) lists about 490 community `.vdc` files from jadilson12/Viper4Android-presets and programminghoch10/ViPER4AndroidRepackaged. The list is bundled with the app (Refresh re-reads it with one GitHub tree call per collection); a file is downloaded once when chosen and cached. The choice is remembered per headphone output like AutoEQ. "Import file" still loads a `.vdc` from storage. The biquad cascade is evaluated on the equaliser band grid, which keeps magnitude only, so narrow notches and phase are approximated. Coefficients are read as 1 - a1 z^-1 - a2 z^-2, checked against all 940 files in those collections.
- **Layout.** On the unfolded screen (window width 600 dp or more) the dial stays on the left and Space, Tone or Pipeline fills the right.
- **Font.** Google Sans Flex (SIL OFL 1.1, `licenses/GoogleSansFlex-OFL.txt`), bundled as a variable font.

Every new parameter write is recorded in the event log and the diagnostics export; the Pipeline diagram shows the new stages. The app now needs the INTERNET permission, used only for the AutoEq download.

## 0.2.3

- AutoEQ status on the Tone screen (applied / assigned elsewhere / no profile for the current output) with one-tap assign or pick; the event log notes outputs without a profile.
- Slider and AutoEQ editor edits preview live and reach the audio engine at most every 150 ms (and on release).
- Per-app switches (Settings and Pipeline): media apps on by default; communication, notification and alarm audio and apps like WhatsApp, Messages, Phone, Meet and Teams off. Switching an app off releases its chains.
- Live response curve docked in the floating nav on Space and Tone: summed pre-EQ, post-EQ and preamp, reverb and virtualizer as overlays.
- Settings (gear on Home): hero shape motion intensity, speed, size, reduce motion, amount indicator style (arc, notch, fill, lobes), match-playing-app colours and a theme picker (Graphite, Ocean, Ember, Forest, Violet, Mono, System).

## 0.3.0: a second engine

Each app now has a choice in the Apps list: **Auto**, **Capture**, **System** or **Off**. Auto captures the common music
apps and keeps system effects for everything else; earlier on/off switches carry over.

- **Capture** (needs Shizuku). A helper running as the shell user registers a loopback audio policy for the chosen
  apps only, Tone processes their audio at 48 kHz float with libjamesdsp and plays it on its own session. An app is
  never processed by both engines. If Shizuku stops, a call or ringtone starts, or an app delivers only silence while
  playing, capture is released and the app is heard as usual.
- The EQ layers become one graphic equalizer, preamp and balance run before it, loudness and the limiter after.
  Reverb, virtualizer, compressor, night mode and dynamic bass stay Android effects on Tone's output session.
- Capture only: crossfeed, stereo widening and a convolver (bundled or imported wav, flac or irs files).
- Home shows peak meters with clip lights, and **Hold to compare** plays the original at matched loudness (system-engine
  apps are simply bypassed while held).

`tools/run_dsp_tests.sh` builds the native engine for the host (gcc) and checks it.
