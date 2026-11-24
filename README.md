# Murmur

A minimal voice journal for Android. Tap, speak, tap — saved.

Everything stays on your device. No account, no cloud.

## Features

- One-tap recording; the circle reacts to your voice.
- Entries saved with a timestamp title.
- List of entries (newest first): rename, delete, play back.

## Requirements

- Android 8.0+ (API 26)
- To build: [Android Studio](https://developer.android.com/studio) (bundled JDK and Android SDK)

## Build & run

```sh
./gradlew installDebug   # build and install on a connected device
```

Or open the project in Android Studio and press **Run**.

## Tech

Kotlin · Jetpack Compose · Room · Media3 · AudioRecord + MediaCodec

See [PLAN.md](PLAN.md) for scope.
