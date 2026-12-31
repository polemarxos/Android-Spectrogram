# Changes

## 1.2.0
- New: everything the Windows version has.
- Live: choose Microphone or Phone sound (what other apps are playing). Save the live picture. Touching the picture now shows the level and how many seconds ago, not only the frequency.
- Image → Sound: Hide in song. The picture is mixed into a song you choose, at the loudness you choose, stretched over the whole song or with the song looped or cut to fit. Choice of sample rate (22.05, 44.1 or 48 kHz).
- Text → Sound: choice of font, size, bold and italic.
- Sound → Image: save or share with frequency and time axes and a colour legend, as PNG or JPEG. Edit opens the spectrogram in the editor.
- New Editor tab: paint and erase on a spectrogram or any picture, with undo, then send it to Image → Sound to hear it.
- New Batch tab: turn a whole folder of pictures into WAV sounds, or of sounds into spectrogram pictures (axes optional).
- Updates are checked with SHA-256 before they install.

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
