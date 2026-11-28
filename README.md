# Kothika

**Kothika: Voice Journal.** Think out loud. Everything stays on your phone.

A minimal voice journal for Android. Tap, speak, tap — saved.

Everything stays on your device. No account, no cloud.

## Features

- Tap anywhere to record, tap to pause, hold to finish; the circle reacts to your voice.
- Entries saved with a timestamp title.
- Swipe up for the list (by month): rename, delete, play back.
- Going back mid-recording keeps it as a draft; reopen to carry on (also after a crash). While paused, Discard throws it away (with Undo).
- Finished entries are saved to `Documents/Kothika/`, dated by when they were finished. Renaming an entry renames its file.
- Each entry is transcribed on the phone (whisper.cpp), saved beside the audio as a `.txt`. The language is detected first: English is transcribed; Bengali is recognised and comes in a later version.
- Light and dark themes follow the system.

## Requirements

- Android 8.0+ (API 26)
- To build: [Android Studio](https://developer.android.com/studio) (bundled JDK and Android SDK), NDK 29 and CMake 3.31.6 (the build asks for them)
- Clone with submodules: `git clone --recursive`, or `git submodule update --init` afterwards
- The first build downloads the speech models (~93 MB) into `models/`

## Build & run

```sh
./gradlew installDebug   # build and install on a connected device
```

Or open the project in Android Studio and press **Run**.

**Release:** add a git-ignored `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), then run `./gradlew bundleRelease` for Play (AAB) or `./gradlew assembleRelease` for an APK.

## Tech

Kotlin · Jetpack Compose · Room · Media3 · AudioRecord + MediaCodec · WorkManager · whisper.cpp (NDK)

Font: [Figtree](https://github.com/erikdkennedy/figtree), SIL Open Font License 1.1 ([licenses/Figtree-OFL.txt](licenses/Figtree-OFL.txt)).
Speech: [whisper.cpp](https://github.com/ggml-org/whisper.cpp), MIT ([licenses/whisper.cpp-MIT.txt](licenses/whisper.cpp-MIT.txt)); Whisper and Silero VAD models, MIT ([licenses/models.txt](licenses/models.txt)).
