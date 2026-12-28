# Changelog

## v0.9

### Highlights & Improvements
- **Pure Valhalla Routing Engine:**
  - Removed the OSRM bike bypass and fallback so every profile (`Bike`, `Trekking`, `Moto`, `Auto`, `Custom`) routes directly through Valhalla (`valhalla1.openstreetmap.de`).
  - Removed undocumented `use_tracks` from Valhalla `bicycle` costing so surface/road sliders accurately drive route calculation.
  - Switched the Valhalla request to top-level `directions_type: "maneuvers"` (removing deprecated `narrative: false` that could omit maneuvers) and added a geometry turn-extraction fallback so planned routes never show "Arrived" at the start point; also fixed the Italian GPS standby chip label (`Standby ±Xm` instead of `Caldo ±Xm`).
- **Advanced Valhalla Routing Sliders:**
  - Added a collapsible **Advanced** section inside both the navigation search dialog and the on-map Route Planner card (so you can tweak and recalculate a planned route live) with per-profile controls and a **Reset** button.
  - **Bike:** `Bicycle type` (`Road`, `Hybrid`, `Cross`, `Mountain`), cruising speed, `Use roads`, `Hills willingness`, `Avoid bad surfaces`, `Shortest path`, and `Ferries`.
  - **Trekking / Custom:** walking speed, `Max trail difficulty` (SAC `0`–`T6`), `Hills willingness`, `Step penalty`, `Lit streets`, `Forest tracks`, and `Ferries`.
  - **Moto:** `Highways`, `Toll roads`, `Trails / unpaved`, `Forest tracks`, and `Ferries`.
  - **Auto:** `Highways`, `Toll roads`, `Forest tracks`, and `Ferries`.
  - Sliders use local draft state and only recalculate on release to stay responsive without flooding the routing server.
  - Custom routing sliders are persisted across restarts and included in **Backup v2** export/restore.
- **Field Notes & Camera Gallery:**
  - Photos captured during a track via the quick Camera button are now also copied to the device's default `DCIM/Camera` folder using zero-permission `MediaStore` while preserving the internal copy for Cairn, Backup v2, and Video Studio.
  - Removed the duplicate camera button inside the Add Note dialog so it focuses on quick text notes and reading saved notes.
  - Added a **Track notes** viewer dialog reachable from the **Notes (N)** chip on saved track cards in **Tracks** and from the **Read saved notes (N)** button inside the Add Note dialog while recording, with photo thumbnails, tap-to-open external viewer, and note deletion.
- **Offline Map Along Route:**
  - Added a buffered corridor tile downloader accessible from the Route Planner header and from the **Offline** chip on saved track cards in **Tracks**.
  - Choose corridor width (`±300 m`, `±500 m`, `±1 km`), zoom range, and active map source (Base or Overlay), with live tile/MB estimate, cancellation, and storage inside the protected manual cache (never auto-evicted).
- **Open GPX Web Links:**
  - Registered `http`/`https` `.gpx`/`.GPX` links (and `application/gpx+xml` MIME links) in Android **Open with** so tapping GPX links on websites downloads, validates, and imports the track straight into **Tracks**.
  - Added strict safeguards: public-host-only validation (blocks loopback/private/local addresses across redirects and DNS), 15 MB size cap, timeouts, and GPX XML payload verification.
- **Open Directions & Map Links:**
  - Registered Cairn in Android's chooser for `geo:`, `google.navigation:`, Google Maps (`maps.google.*`, `google.*/maps`, short `maps.app.goo.gl` / `goo.gl/maps` links), and OpenStreetMap (`openstreetmap.org`, `osm.org`) links so tapping "directions" links on websites opens the route preview directly on the **Explore** map.
  - Parses exact pins, viewport coordinates, labeled locations, or falls back to place search for address-only links, while validating coordinate ranges, sanitizing labels, and resolving short links strictly over public hosts.
- **Refreshed App Icon:**
  - Replaced the launcher icon with a cleaner minimalist cairn design (stacked terracotta and cream pebbles topped with a GPS navigation arrow over a subtle trail curve on a solid dark pine background), with seamless adaptive and circular fallback assets across all densities.
  - Updated the brand badge inside the Video Studio top HUD bar to match the new icon.
- **Cleaner Explore Map & Recording Controls:**
  - Moved the **Map orientation** and **Ghost tracks** toggles into the top bar alongside the compact **Area** offline download button, uniformly sized to `40 dp` circles with `20 dp` icons matching the right-side column while fitting cleanly on narrow phones.
  - Renamed the tilted map mode from **3D POV Navigator** / **POV 3D** to **Perspective** consistently across EN/IT/FR strings and docs (since the map tiles are flat 2D tilted in perspective), and removed the unused live route-metric computation on the Explore screen.
  - Moved the **REC** toggle directly above **Recenter GPS** with matching glass styling and a crisp red rounded-square icon, and unified the recording deck so telemetry (aligned in three equal columns), **Photo**/**Note**, and alternating **Start** / **Stop** stay in place without layout jumps.
  - Truly centered both the right-side button column and the slim left vertical overlay opacity slider along the vertical midline of the visible map area with symmetric edge margins.
  - Locked the app to **portrait** orientation so rotation never breaks map overlays or control positioning.
  - Removed the `Solid / Elevation / Speed / Grade` route color strip from the Explore screen (still available in Track analysis and Video Studio).
  - Added a **Discard** option (with confirmation) alongside **Save GPX** and **Continue** when stopping an active recording.
  - Streamlined the compact **Navigate** search dialog to focus on place search (plus results with live distance and the planner shortcut), removing duplicated profile, road, and voice toggles that live in the on-map Route Planner card and navigation HUD.
  - Changed the default Video Studio soundtrack from **Drums** to **Horizon** (`Orizzonte`) and tightened imported-audio preview synchronization (starting video and audio together at the current playhead without artificial delay, leaving MP4 export unchanged).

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

