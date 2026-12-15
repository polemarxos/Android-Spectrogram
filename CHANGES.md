# Changes

## 1.1.0
- Everything the app saves (recordings, sounds and spectrogram pictures) now goes to Download/Spectrogram instead of Music and Pictures. Files saved before stay where they are.

## 1.0.1
- Fixed: Save WAV could write an empty file.
- Fixed: messages such as "Saved to Music/Spectrogram/…" never appeared, so saving looked like it did nothing.
- WAV files are saved with the type Android's music apps expect (audio/x-wav).
- The Camera and Open sound buttons no longer close the app on a phone without a camera or file app.
- If the microphone was refused for good, the Live tab now offers to open the app's settings instead of a button that did nothing.
- Shared files are kept for an hour, so an app you share to can still read them.
- Text for Text → Sound is limited to 200 characters (very long text made a picture too big for memory).

## 1.0.0
- First version of Spectrogram for Android.
- Live: scrolling spectrogram of the microphone with the loudest frequency and its musical note, touch to read any frequency, record to WAV.
- Image → Sound: turn a picture, a photo or typed text into a sound whose spectrogram shows the picture (grey or RGB colour), play it, save or share the WAV.
- Sound → Image: see the spectrogram of any sound file (MP3, M4A, OGG, FLAC, WAV…) or recording, with six colour maps; save or share it as PNG.
- Updates itself from GitHub.
