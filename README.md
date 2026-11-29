# Space EQ

Reverb, virtualization and a 10-band EQ for all media playback on a non-rooted Android phone.
Kotlin, Jetpack Compose, Material 3 Expressive. minSdk 29, targetSdk 37.

## How it works
- Finds audio sessions from `OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION` broadcasts and by polling
  `dumpsys media.audio_flinger` / `dumpsys audio` through a Shizuku user service (every 2 s while something plays).
- Per session it holds insert effects at maximum priority: EnvironmentalReverb (insert descriptor
  `c7a511a0-a3bb-11df-860e-0002a5d5c51b`, created by reflection), Virtualizer, DynamicsProcessing
  (10-band pre-EQ with the bass shelf folded in, plus limiter) and LoudnessEnhancer.
- Effects stay alive for 15 s after a session closes. Parameters and the enabled state are re-asserted within
  about 100 ms of an OPEN, a thread/track change, a route change, or a lost enable/control callback. A 3 s watchdog
  checks the dump (present, enabled, our pid holds control). Every re-assert is logged; long-press the Pipeline
  button to view or export the log.
- Settings are stored separately for headphones and speaker.

## Build
```
./gradlew :app:testDebugUnitTest
./gradlew :app:dist          # signed, minified release at dist/SpaceEQ-0.1.4.apk
```
The signing key is `app/keystore/spaceeq.jks` (passwords in `app/build.gradle.kts`).

## First run
1. Start Shizuku, then allow Space EQ in the setup screen.
2. Tap "Grant" to self-grant DUMP and microphone (used by the visualizer).
3. Allow notifications.
4. Optional: turn on Spotify's "Device broadcast status".

## Diagnostics
Long-press the title on Home, or use the overflow icon: Share diagnostics (zip: event log, settings with the
mapped engine values, every parameter write with return code and readback, DynamicsProcessing as applied, raw
dumpsys, filtered logcat, device info), Event log, Verbose logging (logs each change from UI value to written
value, readback and a Visualizer level before and after) and Self-check (each effect at maximum against bypass).

## Capability probe and switches (0.1.2)

On the first effect creation per device the app probes each reverb parameter (write plus readback, bisecting min and max), the virtualizer strength, loudness gain and DynamicsProcessing band gain. Results are cached per device, shown in the diagnostics (capabilities.json), and every mapped value is clamped to them. Re-probe from the overflow menu. Every effect and the Tone and Space groups have their own on/off switch, stored per device profile.

Virtualizer modes follow the output by default (Auto: headphones, Bluetooth and wired are binaural, the speaker is transaural). A mode the device refuses is remembered per output and the effect falls back to its own automatic mode.
