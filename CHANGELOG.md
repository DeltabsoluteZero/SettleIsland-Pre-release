# Changelog

## v3.0 — The Promising (Phase 2)

### Stacked Multi-Activity Cards & Custom Notification SFX
- Added vertical multi-card stacking when expanding with both an active Timer/Stopwatch and Flashlight, with independent Pause, Reset, Power, and beam brightness controls.
- Added a live Timer header sub-card when expanding Media playback alongside an active Timer or Stopwatch.
- Added Custom Notification SFX picker (`ACTION_OPEN_DOCUMENT` audio/*), persistent local audio storage, volume slider, preview button, and ringer-aware notification sound playback.

## v3.0 — The Promising (Phase 1)

### Interactive Flashlight Beam Card
- Added Android 13+ multi-level torch brightness control (`turnOnTorchWithStrengthLevel`) with live hardware step synchronization and fallback for single-level LEDs.
- Redesigned the expanded Flashlight card with a dynamic volumetric light-beam cone, interactive intensity slider bar, step notches, and a dedicated Power Off button.


## Latest Update

### Visuals & Motion
- Switched Liquid Glass to pure optical rendering without WindowManager blur so overlays stay stable across OEM ROMs.
- Added multi-layer Prismatic Aurora Beam sweep with counter-glint highlights and reactive album-art edge glow.
- Upgraded Album Poster mode with slow Ken Burns zoom/pan, track-switch crossfades, and 3D shared-element morphing when expanding or collapsing.
- Added 2D elastic touch-release bounce, orbiting audio sparks, and 24-particle poof bursts when dismissing cards or copying OTP codes.
- Fixed live Studio theme switching so changing background or cutout styles updates the active overlay immediately.

### Live Activities & Controls
- Fixed Play/Pause button hit-box above the volume slider and added a MediaSession/key-event wake-up fallback for paused tracks.
- Added active call pill and expanded call controls (live timer, voice bars, Mute, Speaker, End) for dialer and messaging calls.
- Added turn-by-turn navigation pill, download progress ring, and hardware pop-ins for charger, ringer mode, and Bluetooth audio.
- Added automatic Game Mode HUD (FPS and network speed) plus landscape auto-shift so fullscreen apps stay clear.
- Added expanded dock chips for Keep-Awake (AWAKE/SLEEP), Shizuku Lock/Screenshot, battery temperature, and latest clipboard snippet.

### App & Documentation
- Added System Health Check banner in MainActivity for overlay, notification listener, and battery optimization status.
- Added Base64 Preset Share Codes (export/import) and an in-app GitHub Release changelog checker.
- Removed all emojis from overlay controls and labels.
- Updated project documentation in docs/WIKI.md.
