# SettleIsland Wiki

SettleIsland is a native Kotlin Android overlay app built on Android Canvas, WindowManager, and NotificationListenerService with 120Hz spring physics.

## Architecture

- **IslandView.kt**: Custom Canvas renderer, 6-step harmonic spring physics, optical Prismatic Liquid Glass, Ken Burns Album Poster cover, orbiting audio sparks, poof particles, and live activity cards.
- **SettleIslandService.kt**: Manages the overlay window, MediaSession playback controls and wake-up fallbacks, OTP extraction, active call parsing, navigation/download progress, hardware pop-ins, FFT audio capture, and Shizuku actions.
- **MainActivity.kt**: Studio customization UI, System Health Check banner, Preset Share Code import/export, and GitHub OTA changelog viewer.
- **LiveActivityHub.kt**: Coordinates concurrent media sessions and swipeable cards.
- **Prefs.kt**: Type-safe SharedPreferences wrapper.

## Visuals & Motion

- **Optical Prismatic Liquid Glass**: Smoked translucent crystal shell without WindowManager blur, paired with a multi-layer Prismatic Aurora Beam, traveling edge flares, reactive album-art glow, and a dual Fresnel rim.
- **Album Poster Cover**: Full-bleed artwork with slow Ken Burns breathing zoom/pan, 360ms crossfades between tracks, 3D shared-element morphing during expand/collapse, and a top-to-bottom readability scrim.
- **120Hz Spring Physics**: Decoupled X/Y harmonic springs, cushioned touch press, 2D elastic bounce on release, and 24-particle poof bursts on dismissal.

## Live Activities & Utilities

- **Media Player**: Waveform seekbar, thumb-drag media volume slider, synced mini-lyrics strip, orbiting sparks, and dormant session wake-up for Play/Pause.
- **Calls, Notifications & OTP**: Live call timer and Mute/Speaker/End buttons for ongoing calls, spring notification banners, and 1-tap OTP code copy.
- **Timer & Stopwatch**: Countdown timer and stopwatch with circular progress ring, +1m / Pause / Reset controls, and a liquid twin-pill bridge alongside music.
- **Navigation, Downloads & Hardware Pop-Ins**: Turn-by-turn direction/ETA pill, circular download progress ring, and pop-in pills for charger, ringer mode, and Bluetooth audio.
- **Game HUD & Expanded Dock**: Automatic FPS and network speed bar during games, landscape corner auto-tuck, plus expanded dock chips for AWAKE/SLEEP, Shizuku LOCK/SHOT, battery temperature, and latest clipboard item.

## Gestures

- **Tap compact pill**: Expand card (or copy active OTP code).
- **Swipe Left / Right**: Cycle active media sessions and live cards.
- **Swipe Up**: Dismiss active notification or card with particle poof.
- **Tap outside expanded card**: Collapse immediately.
- **Drag waveform or volume bar**: Scrub track position or adjust media volume.
- **Drag mode**: Reposition X/Y coordinates with cutout alignment reticle HUD.
