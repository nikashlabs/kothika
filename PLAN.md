# Murmur

A minimal, voice-first, on-device journaling application for Android.

**Core loop:** Open → Speak → Stop → Saved.

### Open

- Launch from the app icon.
- User can set it so that side button long press will launch it.

### Speak

- User will tap (once) the circle shown in the main page and speak their mind out.
- During the speech, the circle will modulate based on the receivved audio intensity (animation).

### Stop

- User will tap again to stop and save the recording.
- The recording will be saved with the current timestamp as a title.

### Saved

- The main page will show a list icon at the top right corner.
- Upon clicking the list icon, the list of recordings will be shown in chronological order (newest to oldest). The name of the each entry will be editable by the user. And each entry will have a gesture or button to delete itself.
- Upon clicking each item, the recording page will be shown.
- The recording page will have playback control for listening to the recording. 


### Data model

```
Entry
├── id
├── title
├── created_at
├── updated_at
├── duration_ms
├── audio_path        (relative to the app's storage folder)
└── status            (recording | draft | complete)
```

### Stack
Kotlin, Jetpack Compose, Room, Media3. Capture: `AudioRecord` + `MediaCodec` (one pipeline gives both crash-safe recording and voice levels for the circle). Target the Galaxy A55; set the minimum Android version early (it affects the foreground-service rules).
