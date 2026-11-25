# Murmur

A minimal voice journal for Android. Tap, speak, tap — saved.

Everything stays on your device. No account, no cloud.

## Features

- Tap anywhere to record, tap to pause, hold to finish; the circle reacts to your voice.
- Entries saved with a timestamp title.
- Swipe up for the list (by month): rename, delete, play back.
- Going back mid-recording keeps it as a draft; reopen to carry on (also after a crash).
- Finished murmurs are saved to `Documents/Murmur/`, dated by when they were finished. Renaming a murmur renames its file.
- Light and dark themes follow the system.

## Requirements

- Android 8.0+ (API 26)
- To build: [Android Studio](https://developer.android.com/studio) (bundled JDK and Android SDK)

## Build & run

```sh
./gradlew installDebug   # build and install on a connected device
```

Or open the project in Android Studio and press **Run**.

**Release:** add a git-ignored `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), then run `./gradlew bundleRelease` for Play (AAB) or `./gradlew assembleRelease` for an APK.

## Tech

Kotlin · Jetpack Compose · Room · Media3 · AudioRecord + MediaCodec

See [PLAN.md](PLAN.md) for scope.

Font: [Figtree](https://github.com/erikdkennedy/figtree), SIL Open Font License 1.1 ([licenses/Figtree-OFL.txt](licenses/Figtree-OFL.txt)).
