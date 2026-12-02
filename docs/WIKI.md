# SettleIsland Wiki

**SettleIsland** is a native Kotlin Android overlay application delivering a 120Hz physics-driven Dynamic Island experience built directly on Android's `Canvas`, `WindowManager`, and `NotificationListenerService` APIs.

---

## 1. Architecture & Modules

| Module | File | Role |
| :--- | :--- | :--- |
| **Rendering & Physics Engine** | `IslandView.kt` | Custom `Canvas` renderer, 6-step damped harmonic spring solver, Pure Optical Prismatic Liquid Glass, Ken Burns Album Poster cover, orbiting audio sparks, poof particles, and interactive HUD cards. |
| **Overlay & System Bridge** | `SettleIslandService.kt` | Manages the `TYPE_APPLICATION_OVERLAY` window, `MediaSessionManager` playback wake-up controls, Smart OTP extraction, Navigation & Download progress parsing, hardware events, and `FLAG_KEEP_SCREEN_ON`. |
| **Studio & Health UI** | `MainActivity.kt` | Live customization studio for geometry, cutout alignment, Liquid Glass parameters, presets, OTA updates, and the OEM System Health Check card. |
| **Live Activity Hub** | `LiveActivityHub.kt` | Coordinates concurrent media sessions and swipeable live cards. |
| **Type-Safe Storage** | `Prefs.kt` | Type-safe `SharedPreferences` wrapper preventing `ClassCastException` across app updates. |

---

## 2. Visual Themes & 120Hz Motion Engine

* **Pure Optical Prismatic Liquid Glass:** Renders a smoked-crystal translucent shell with zero `WindowManager` blur overhead, layered with a multi-sweep **Prismatic Aurora Beam**, traveling chromatic rim flares, reactive album-color glow, and a dual Fresnel rim.
* **Animated Album Poster Cover:** Full-bleed album artwork with 120Hz Ken Burns breathing zoom, 360ms crossfades between tracks, shared-element 3D perspective morphing on expand/collapse, and a dual readability scrim.
* **120Hz Harmonic Spring Physics:** 6-step sub-frame integration with decoupled X/Y springs, cushioned touch press, underdamped 2D wobbly jelly release, and 24-particle poof bursts on dismissal.
* **Luminance-Aware Text Shadows:** Automatically applies dark contrast shadows behind light typography over bright wallpapers.

---

## 3. Interactive Live Activities (Waves 1–3 & Utilities)

* **Media Player:** Waveform scrubbing seekbar, thumb-drag media volume slider (`STREAM_MUSIC`), synced mini-lyrics strip, orbiting audio sparks, and dormant session wake-up for Play/Pause.
* **Smart Notifications & 1-Tap OTP:** Spring arrival banners with inline action chips plus automatic 4–8 digit verification code detection with single-tap clipboard copy (`COPIED ✓`).
* **Built-In Timer & Stopwatch:** Self-contained countdown timer and stopwatch with circular progress ring, **+1m / Pause / Reset** controls, and a liquid metaball twin-pill bridge when playing music.
* **Navigation & Download Progress:** Automatic turn-by-turn direction/ETA pill and circular file-download progress indicator.
* **Hardware Pop-Ins & Auto Game HUD:** Instant pop-in pills for Charger, Ringer Mode (`Ring / Vibrate / Silent`), and Bluetooth audio, plus an automatic **GAME | FPS | NET SPEED** compact telemetry bar during games.
* **Utility Quick Dock & Keep-Screen-On:** Quick-launch shortcuts alongside a one-tap **☀ AWAKE** toggle (`FLAG_KEEP_SCREEN_ON`).

---

## 4. Gesture Controls

| State | Gesture | Action |
| :--- | :--- | :--- |
| **Compact Pill** | Tap | Expands into interactive card (or copies active OTP code) |
| **Compact Pill** | Swipe Left / Right | Cycles active media sessions and live cards |
| **Compact Pill** | Swipe Up | Dismisses active notification/card with particle poof |
| **Expanded Card** | Tap Outside | Collapses immediately (`ACTION_OUTSIDE`) |
| **Expanded Media** | Drag Waveform / Volume | Scrubs track timeline or adjusts media volume |
| **Expanded Dock** | Tap `☀ AWAKE / SLEEP` | Toggles screen keep-awake mode |
| **Drag Mode** | Drag Pill | Adjusts `X / Y` position with cutout alignment reticle HUD |


---

## 5. Deep System, Audio & Release Capabilities

* **Active Call Pill & Quick Actions:** Automatically detects `CATEGORY_CALL` notifications (Phone, WhatsApp, Discord, LINE) to display a live `MM:SS` timer, pulsing voice waveform, and one-tap **Mute**, **Speaker**, and **End** buttons.
* **Real-Time FFT Visualizer:** Captures global output audio frequencies via `android.media.audiofx.Visualizer` to drive bass-reactive outer glow and orbiting sparks.
* **Shizuku Quick Actions & Telemetry:** Optional reflective Shizuku bridge supporting one-tap **🔒 LOCK**, **📸 SHOT**, and live battery temperature (`°C`) in the expanded utility dock.
* **Landscape Auto-Shift:** Automatically tucks the compact island pill toward the side edge in landscape orientation so fullscreen games and videos remain unobstructed.
* **3-Slot Clipboard Stash & Preset Share Codes:** Stores recent clipboard snippets for instant re-copying, plus `SI1:` Base64 preset codes and an in-app GitHub Release changelog & APK installer in `MainActivity`.
