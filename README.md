# Spectrogram for Android

See sound and hear pictures. The Android sibling of [Spectrogram for Windows](https://github.com/polemarxos/Spectrogram).

| Tab | What it does |
|---|---|
| **Live** | Scrolling spectrogram of the microphone. Shows the loudest frequency and its musical note; touch the picture to read any frequency. Record to WAV and open the recording in Sound → Image. Settings: colour map, linear or musical (log) scale, frequency range, sensitivity, contrast, detail, scroll speed, raw microphone. |
| **Image → Sound** | Turns a picture from the gallery, a camera photo or typed text into a sound whose spectrogram shows the picture. Duration up to 10 minutes, frequency range, scale, detail, invert, and RGB colour mode (red, green and blue in three frequency bands). Play it, save or share the WAV, or see its spectrogram straight away. |
| **Sound → Image** | The spectrogram of any sound file Android can read (MP3, M4A/AAC, OGG/Opus, FLAC, WAV, AMR, also the sound of videos). Six colour maps, dB or linear brightness, detail, RGB colour mode. Save or share it as PNG, or turn it back into a sound. |

Everything the app saves (recordings, sounds and spectrogram pictures) goes to **Download/Spectrogram**. Pictures and sounds can also be shared to the app from other apps. Everything is processed on the phone.

The conversions use the same method as the Windows app, so a sound made on one can be read on the other with the same frequency range and scale.

## Download

Get `Spectrogram.apk` from [Releases](../../releases) (Android 10 or newer). The app checks this repository at start and installs new versions itself (Info → Check for updates).

## Build

```
./gradlew testDebugUnitTest assembleRelease
```

Store screenshots and a layout check (narrow phone, large text) are rendered with Robolectric:
`./gradlew testDebugUnitTest -Pscreenshots --tests '*Screens*'` → `store/screenshots/1-3.png`, `app/build/layout/`.

Releases: raise `appVersion` and `appVersionCode` (+1) in `app/build.gradle.kts`, add a section at the top of `CHANGES.md`, push to `main`. GitHub Actions builds, tests and publishes the release when that version has none yet.

The release key is `keystore/release.jks` (every version must be signed with it so updates install over the old one).
