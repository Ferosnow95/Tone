# Tone

**System-wide sound shaping for Android: equaliser, headphone correction, reverb, surround and dynamics for the music, video and games you already play.** No root needed.

**[Download the latest release](https://github.com/Ferosnow95/Tone/releases/latest)**

![Tone unfolded with the live graph beside the effects, and the Home screen on a phone](docs/images/hero.png)

## Highlights

- **Works with the apps you use.** Music apps such as Spotify run through Tone's own audio engine. Video and games use Android's built-in effects, which keep picture and sound in sync. You can choose per app.
- **A live graph you can grab.** The spectrum moves behind the curve while you drag points on it. Left and right meters show which side is clipping.
- **Made for your headphones.** AutoEQ and DDC corrections are remembered per output and switch when it connects.
- **Over 20 effects.** From a simple bass slider to a 32 band parametric EQ, a multiband compander and stacked LiveProg scripts.
- **Swipe between pages.** Drag sideways anywhere that isn't a slider or the graph.
- **Compare honestly.** Hold one button to hear the original.
- **Fits the screen.** Separate layouts for phones, unfolded foldables and landscape handhelds, with gamepad control.

## Shape the tone

![Parametric EQ with separate curves for the left and right channel](docs/images/parametric.png)

Start with V-shape, U-shape, Flat or Custom, or switch to **Parametric** for up to 32 filters: peak, shelf, pass and notch, on both channels or just one. Drag a point for frequency and gain, pinch for width, long-press to add another. The solid line is the left channel, the dashed line the right.

## Every effect in its own card

![Cards for the multiband compander, virtual bass, volume-aware loudness, reverb, virtualizer and crossfeed](docs/images/cards.png)

| | All apps | Apps on the capture engine |
|---|---|---|
| **Tone** | EQ curve, bass, loudness, balance, AutoEQ, target curves and tilt, DDC | Exact parametric EQ and DDC filters, virtual bass, volume-aware loudness, hearing match |
| **Space** | Adjustable reverb, virtualizer, one-tap styles | Studio reverb presets, depth surround, crossfeed, stereo widening, convolver with your own impulse responses |
| **Dynamics** | Compressor, night mode, dynamic bass, analog warmth, limiter | Multiband compander, vacuum tube, ear safety, 31 LiveProg scripts plus import, up to three at once |

On all other apps the parametric EQ and DDC run as a close 30 band curve.

## On the phone

![Tone, Space, the hearing match test and the script picker on a phone](docs/images/phones.png)

- **Hearing match** plays faint tones to each ear and builds a gentle correction for that pair of headphones. It is not a medical test.
- **Ear safety** estimates your weekly listening dose and can turn loud passages down. The numbers are estimates, not measurements.

## On a handheld

![Landscape layout with a side rail](docs/images/handheld.png)

D-pad or stick to move, A to select, B to go back, L1/R1 for tabs, hold X for the original. On the parametric graph the D-pad moves the point and L2/R2 change its width.

## Two engines

| | Capture | System |
|---|---|---|
| **Used for** | Music apps | Video, games and everything else |
| **How** | Tone takes the app's audio, processes it at 48 kHz float with libjamesdsp and plays it back | Android's own effects are attached to the app's audio |
| **Effects** | All | The "All apps" column above |
| **Delay** | Some, which is why video stays on System | No capture delay |

**Auto** picks for you. If capture is not available, the app falls back to system effects and Tone shows the reason with a Retry button.

## Getting started

Needs Android 10 or later, a 64-bit ARM device and [Shizuku](https://shizuku.rikka.app/).

1. Install the APK from the [latest release](https://github.com/Ferosnow95/Tone/releases/latest).
2. Start Shizuku, then allow Tone in the setup screen.
3. Tap **Grant** to give Tone the access it needs for finding audio sessions and drawing the spectrum.
4. Allow notifications.
5. Optional: turn on **Device broadcast status** in Spotify.

Something not working? **Settings > About and diagnostics** has the event log and a self-check.

## Status

0.3.3.2 is the current development version. Its new effects pass the automated and host audio checks and are now being tried on devices. Saved presets, backup and a larger convolver library come next.

## Build

```
./gradlew :app:testDebugUnitTest   # unit tests; also renders the screens to app/build/shots
./gradlew :app:dist                # signed release at dist/Tone-0.3.3.2.apk
tools/run_dsp_tests.sh             # builds the native engine for the host and checks it
```

Kotlin, Jetpack Compose and Material 3 Expressive, with a native engine in C. The NDK and CMake versions are named in `app/build.gradle.kts`.

How it works inside and the version history: [docs/NOTES.md](docs/NOTES.md). The pictures on this page are rendered from the app's own screens with sample data.

## Credits and licences

- **libjamesdsp** by James Fung (GPL-3.0): the native engine.
- **RootlessJamesDSP** by Tim Schneeberger (GPL-3.0): wrapper code and the LiveProg parameter format.
- **TarnDSP** (GPL-3.0): the ear safety model, DDC files and other capture code.
- **LiveProg scripts** in `app/src/main/assets/Liveprog` keep the author and licence notes in their headers. One script whose author reserves commercial rights is not included.
- **AutoEq** by Jaakko Pasanen: headphone correction data, downloaded on request.
- **Google Sans Flex**: SIL OFL 1.1, `licenses/GoogleSansFlex-OFL.txt`.

The app as a whole is distributed under the GNU GPL version 3: `licenses/GPL-3.0.txt`, with attribution in `licenses/NOTICE-JamesDSP.md`.
