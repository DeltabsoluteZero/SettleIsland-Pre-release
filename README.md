# SettleIsland (Android)

A Dynamic Island for Android that floats at the top of the screen and syncs live with whatever song is playing
(Spotify, YouTube Music, local players, anything that publishes a media session). Settings use Material 3
(with Material You dynamic colors on Android 12+).

## Island
- Four screen styles: **Floating pill** (normal screens), **Punch-hole**, **Notch**, **Waterdrop**.
- **Auto-detect my cutout** (Android 11+) sets the style, position and camera gap for you; sliders fine-tune it.
- Preview mode shows a demo island so you can line it up without playing music.
- Visualizers: bars, wave, dots. Accent from album art or a preset color. Black or tinted background.
- Gestures: tap / swipe down-up to expand and collapse, swipe left-right for next/previous, long-press opens the music app.
- Peek on song change, haptics, auto-collapse timer, hide after pause.

## Setup
1. Open the folder in Android Studio (or let GitHub Actions build it) and install on Android 8.0+.
2. In the app: allow **display over other apps** and **notification access**.
3. Optional: allow the **audio visualizer** (microphone permission) for real beat-reactive visuals.
4. Play music in any app.
