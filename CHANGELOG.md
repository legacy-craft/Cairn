# Changelog

## v0.7

### Highlights & Improvements
- **Navigation & Turn Guidance (inspired by BRouter & OsmAnd):**
  - Smarter GPX turn extraction with calibrated angle bands, plateau-peak detection, non-overlapping wiggle cancellation, sweeping-curve detection, and trailing arc-shoulder merging to avoid missed or duplicated junctions.
  - Adaptive off-route tolerance combining base activity tolerance with live GPS accuracy, soft heading tie-breaking for overlapping out-and-backs, and wrong-way detection.
  - Off-route hysteresis (requires consecutive reliable fixes to enter/exit), back-on-route voice cue, and exponential backoff for repeated off-route reminders and automatic rerouting.
  - Speed-adaptive turn announcement timing with low-speed scaling down to 12 m, chained close-turn prompts (`then ...`), FIFO voice queue with category deduplication, and full non-truncating two-row HUD banner.
  - Rejected stale cached GPS fixes before recording starts, fixed Valhalla maneuver JSON parsing guards, and removed the non-functional long-press roadblock pin.
- **Elevation Accuracy:**
  - Two-stage elevation gain/loss filtering per track segment (monotonic approximation rejecting >70% slope spikes followed by Douglas-Peucker simplification with a 7 m elevation threshold in true cumulative distance space).
- **GPX File Opening & Sharing:**
  - Registered Cairn in Android **Open with** (`ACTION_VIEW`, covering GPX MIME types, generic MIME types with `.gpx`/`.GPX` extensions, and no-MIME launches) and the **Share** sheet (`ACTION_SEND`). Opening or sharing a GPX imports it automatically and jumps straight to the **Tracks** tab.
- **Video Studio (inspired by travelback):**
  - Export resolutions streamlined to **1080p** and **720p** (480p removed), with **720p defaulting to 3 Mbps**.
  - Scale-invariant adaptive closing overview zoom (consistent across Preview / 720p / 1080p) driven by actual route extent, with full-viewport tile preloading for `9:16`, `1:1`, and `16:9` frames.
  - Switched animation progress, photo/summit/max-speed pin placement, and the interactive elevation scrubber to true **cumulative distance interpolation** with duplicate-plateau bearing recovery, antimeridian-safe longitude deltas, and strict segment-break isolation.
  - Segment-local camera smoothing with adaptive windows scaled to track length so short walks remain responsive and long rides do not lag hairpins.
  - Unified mid-tone translucent HUD glass style with shorter opening title hold, tighter top-bar transition, and distance-proportional min/max bucketing for the elevation profile so sharp peaks are preserved on dense tracks.
- **Explore Map UI:**
  - Matched floating map buttons (including top `Auto`, `GPS`, battery, and `Area` pills), overlay bars, navigation/planner banners, and the recording card (plus its inner control circles) to a darker translucent glass background (`80%` opacity) with a softer top scrim so controls stand out cleanly over bright maps.
- **Backup v2 & State Persistence:**
  - Backup v2 optimized for unsigned APK upgrades (uninstall/reinstall): also saves map orientation mode, navigation preferences, and the active Video Studio session (automatically re-linked to the restored track). Restores custom map sources before preferences, picks the newest backup in a linked folder, and applies all settings immediately without restarting the app.
  - Selected maps, overlay opacity, camera position, active tab, and the Video Editor session are reliably preserved when switching apps.
- **Maps & Reliability:**
  - Preserved support for custom API-key map sources (`?apikey=`, e.g. Thunderforest) while removing non-free built-in presets.
  - Fixed GPS executor shutdown cleanup, Video Editor audio/render loop pause in background, and hourly WakeLock renewal for long screen-off hikes.
- **Documentation:** updated `README.md` with step-by-step unsigned APK upgrade instructions, updated map presets, and video export details.

### Upgrade (Unsigned APK)
See *Upgrading Between Versions (Unsigned APK)* in `README.md`: verify or export your backup, uninstall the previous version, install `v0.7`, and restore from `Documents/Cairn` or the exported `.json` file.

