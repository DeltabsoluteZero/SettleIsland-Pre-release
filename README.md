# SettleIsland (Android)

A Dynamic Island for Android. It floats at the top of the screen and syncs live with whatever song is playing
(Spotify, YouTube Music, local players, anything that publishes a media session).

- Compact pill: album art, title, beat bars.
- Tap to expand: art, title/artist, seekable progress, prev / play-pause / next.
- Springy morph animation, accent color pulled from the album art, glow ring that pulses with the bass.
- Auto-peeks open for a few seconds on every track change.

## Setup
1. Open the folder in Android Studio (it will generate the Gradle wrapper) and run on a device (Android 8.0+).
2. In the app: allow **display over other apps** and **notification access**.
3. Optional: allow the **audio visualizer** (microphone permission) for real beat-reactive bars. Without it the bars use a built-in animation.
4. Play music in any app.
