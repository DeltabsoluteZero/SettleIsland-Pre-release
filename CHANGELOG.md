# Changelog

## v3.1 — The Opium

### The Opium UI Redesign
- Redesigned `MainActivity` with the dark **Opium** obsidian card palette (`#12151E`, `22dp` corner radius, hairline borders) and added `34dp` top clearance so the header never hides behind the Dynamic Island.
- Fixed System Health and Tools row insertion order so `SettleIsland • Opium` stays cleanly pinned at the top.
- Replaced wrapped multi-line tool buttons with crisp single-line Material 3 pill buttons (`Share`, `Changelog`, `Tutorial`) and shortened `"Smart Hub"` to `"Hub"` in bottom navigation.
- Added a **4-step Interactive Tutorial** on first launch with **Skip**, **Back**, **Next / Finish**, and a **Tutorial** replay button.

### Smooth Motion & Cubic-Bezier Engine
- Added **Animation Curve Templates** (*Silk Cubic*, *Snappy Expo*, *Soft Cushion*, *iOS Spring*, and *Custom Cubic*) with live `Cubic P1 X/Y` & `Cubic P2 X/Y` sliders and real-time graph preview.
- Implemented segment-based cubic interpolation (`cubicStartK -> targetK`) so spam-tapping mid-animation reverses smoothly from the current position with zero frame teleports.
- Eliminated `onDraw()` synchronous `requestLayout()` calls, redundant `wm.updateViewLayout()` jitter, bass-driven whole-island scale shake, and 2.5s periodic visualizer jumps.
- Tuned tap-release wobble to a crisp, critically-damped cushion (`stiffness = 460f`, `damping = 36f`) and expanded compact pill vertical touch margin to `12dp`.

### Flashlight Cone Beam & Controls
- Upgraded the expanded Flashlight card with a glowing **cone-beam slider** and curved wavefront arc that scales with drag intensity.
- Wired `ACTION_DOWN` / `ACTION_MOVE` / `ACTION_UP` touch scrubbing (`scrubbingTorch`) and the top-right **Power Off** button.
- Improved camera torch selection (`resolveBestTorchCameraId`) to target the primary rear flash with the highest hardware brightness levels, while preserving smooth visual beam scrubbing on On/Off-only camera HALs.

### New Features & Core Bug Fixes
- **Compact-Only App Rules & Live Preview Chips:** Added `Compact-Only Apps` picker using real-time `UsageEvents` foreground detection, plus quick state trigger chips inside Studio's Live Preview card.
- **Double-Tap Gesture, Persistent Charging Pill & Night Dim Slider:** Added configurable compact pill double-tap actions, an optional persistent charging/temperature pill, a `40%–95%` Night Dim Brightness slider, and `.json` file backup/restore.
- **Quick Settings Tile Sync & TWS Battery Pop-Ins:** Synced `IslandTileService` immediately on Start/Stop and surfaced `L / R / Case` earbud battery percentages in Bluetooth connected alerts.
- **Long-Press Gesture Customizer:** Configure compact pill long-press to *Open App*, *Toggle Quick Dock*, *Play / Pause*, *Skip Next*, *Screenshot (Shizuku)*, or *Lock Screen (Shizuku)*.
- **Multi-Activity Side Brackets & Badge Guard:** Added `(  )` side-bracket indicators for multi-activity pills and fixed `FPS` / `NetSpeed` overlapping device/battery labels.
- **Reliability Fixes:** Fixed invisible inline-reply close button (`✕`), marshaled `refresh()` to the main Looper thread, matched `LiveActivityHub` removals by `sbn.key`, fixed `Prefs` preset/backup `JSONArray` handling, added semver OTA comparison, moved Shizuku permission grants off the UI thread, and removed dead duplicate files.

## v3.0 — The Promising

### Visuals & Motion
- Unified expand and collapse transitions on a single 120Hz sub-stepped spring engine and synchronized layout bounds across onMeasure and onDraw, eliminating the 0.5-second post-close pill and touch-box twitch.
- Upgraded Twin-Pill Split Bubble with a liquid-gooey metaball neck, live circular timer/stopwatch progress ring, and simultaneous media playback readout.
- Added crisp vector hardware badges (Airplane Mode, Wi-Fi, Bluetooth, Charging, and Ringer Mode) inside transient hardware pop-in pills.

### Live Activities & Controls
- Added interactive Flashlight Beam Card with live camera torch brightness slider, level presets, and toggle control when torch is active.
- Added Stacked Multi-Activity Expanded Layout so active timers or stopwatches render in a compact top strip above full media controls.
- Added transient hardware pop-in alerts for Airplane Mode, Wi-Fi state changes, Bluetooth adapter toggles, and Bluetooth device connect/disconnect events.
- Added Custom Notification Sound Effect (SFX) picker, volume slider, and live preview button in Studio.

### Previous Updates
- Switched Liquid Glass to pure optical rendering without WindowManager blur so overlays stay stable across OEM ROMs.
- Added multi-layer Prismatic Aurora Beam sweep with counter-glint highlights and reactive album-art edge glow.
- Upgraded Album Poster mode with slow Ken Burns zoom/pan, track-switch crossfades, and 3D shared-element morphing.
- Added 2D elastic touch-release bounce, orbiting audio sparks, and 24-particle poof bursts.
- Added active call pill, turn-by-turn navigation pill, download progress ring, automatic Game Mode HUD, and expanded dock chips.
- Added System Health Check banner, Base64 Preset Share Codes, and in-app GitHub Release changelog checker.
