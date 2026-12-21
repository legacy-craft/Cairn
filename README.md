# Cairn

![Android](https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white)
[![License: GPLv3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
![AI-Assisted](https://img.shields.io/badge/Development-AI--Assisted-8A2BE2)

**Privacy-first offline GPS track recorder, dual-layer XYZ/WMS map viewer with cross-fade & split-curtain compare, ghost tracks, quick field notes, and Relive-style vertical video studio for Android.**

Cairn runs **100% locally and anonymously** on your device — no accounts, no login, no proprietary backend, no telemetry, and no analytics. Recorded GPX tracks, map presets, offline tile caches, photos, field notes, and exported MP4 videos never leave your device unless you explicitly choose to share them.

> **License:** Distributed under the **GNU General Public License v3.0 (GPLv3)**. See [`LICENSE`](LICENSE) for details.

---

## Features

### 1. Dual-Layer Maps & Custom XYZ / WMS Sources
- Smooth **dual-layer raster tile canvas** with a real-time **0%–100% cross-fade opacity slider** (always accessible on the live recording map and inside the video studio).
- Worldwide ready-to-use presets (with visible attribution):
  - **OpenTopoMap** — contour lines and alpine topography
  - **OpenStreetMap Standard**
  - **CyclOSM** — cycling and trail cartography
  - **Esri World Imagery** — satellite layer
- Local **Map Sources / WMS Manager** to add, edit, and delete custom sources:
  - **XYZ** templates (`{s}`, `{z}`, `{x}`, `{y}`) with optional subdomains
  - **WMS 1.1.1 & 1.3.0** with automatic per-tile `BBOX` calculation in `EPSG:3857` or `EPSG:4326` (strictly respecting WMS 1.3.0 `lat,lon` axis order)
  - Format selector (`image/png` / `image/jpeg`), `TRANSPARENT` toggle, `LAYERS` input, and built-in **`GetCapabilities`** XML parser to browse and select layers directly from the endpoint.

### 2. Hybrid Online / Offline Tile Engine & Storage Manager
- **Hybrid caching order:**
  1. In-memory LRU bitmap cache for smooth 60fps panning & video previews
  2. Manually downloaded offline area storage
  3. Automatic on-the-fly LRU cache
  4. Bounded concurrent network fetch (max 4 requests, 5s timeout, transient retry) only in **Auto** mode when online
- Instant **`Auto` / `Offline only`** toggle available even while recording.
- Silent **multi-level parent-tile overzoom** when offline or missing tiles — no error popups and no black flashing tiles.
- Interactive **Download Area** tool with bounding-box framing guide, zoom range selector (`z8–z17`), live tile & MB estimate, progress bar, and cancel button.
- Separate **Manual vs Auto (LRU)** cache accounting per map source, configurable max auto-cache limit (`100–1000 MB`), and one-tap clearing.

### 3. Resilient Background GPS Recording
- Real Android **`ForegroundService` (`foregroundServiceType="location"`)** with persistent notification and `PARTIAL_WAKE_LOCK` for screen-off tracking.
- **Incremental crash-safe persistence**: every accepted GPS fix is written straight to Room immediately.
- **Pause / Resume** starts a new `<trkseg>` block in exported standard `.gpx` files so pauses never create straight lines across the map.
- Selectable & customizable **Activity Profiles** (changeable even mid-activity):
  - **Walking / Hiking**: `5 s` / `8 m`
  - **Running / Trail**: `2 s` / `5 m`
  - **Bike / MTB**: `1 s` / `6 m`
  - **Car / Moto**: `1 s` / `12 m`
  - **Custom**: configurable interval (`1–30 s`) and minimum distance (`1–50 m`)
- Live **North-Up** and **POV Navigator** (heading-up rotation) camera toggle.
- Battery optimization status chip linked to `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, plus OEM-specific background tips (Xiaomi, Huawei, Samsung, OnePlus/OPPO).

### 4. Relive-Style Social Video Studio
- Open any recorded track or import an external `.gpx` file via Android's Storage Access Framework (SAF).
- **Camera Orientation Modes** for both live preview and exported video:
  - **North-Up** — classic cartographic overview
  - **POV Navigator** — smoothly rotates the map into the direction of travel with a directional chevron and upright North compass badge while keeping HUD, peak labels, and photo cards upright
- **Noise-filtered GPS statistics** (anti-spike velocity percentile & elevation hysteresis): total distance, D+ / D-, highest peak pin, max speed, and duration.
- **Privacy Trim ("Trim start & end")**: hide `0 m`, `300 m`, `500 m`, `1 km`, or a custom distance from both map preview and exported video.
- **EXIF & Manual Photo Pinning** (privacy-friendly!):
  - Uses the zero-permission **Android Photo Picker**
  - Reads EXIF GPS coordinates or `DateTimeOriginal` timestamp automatically when available
  - Works seamlessly with **geotag-stripped photos**: choose **Auto (EXIF)** or **Manual** placement on import, filter pins by **All / EXIF GPS / EXIF Time / Manual**, inspect pins on the visual timeline bar, see live km/altitude/estimated time under each slider, and adjust with **`-5%` / `+5%`**, **Peak**, and **Reapply EXIF** actions.
- **Animated or static overlay cross-fade** across the timeline.
- **Native Hardware H.264 MP4 Export** via Android `MediaCodec` + `MediaMuxer`:
  - **`1080×1920` (9:16)** for Reels, TikTok, and Shorts, or **`1080×1080` (1:1)** square
  - `30 fps`, configurable `20–45 s` duration, `8–10 Mbps` target bitrate
  - **Padded multi-zoom tile preloading** (`targetZ`, `z-1`, `z-2`) to prevent blank/flashing tiles during panning and POV rotation
  - **Zero GPS metadata** written into the final `.mp4` container
  - Saved privately and published cleanly to `Movies/Cairn` via `MediaStore` on Android 10+.

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material Design 3 (adaptive `NavigationBar` / `NavigationRail`, edge-to-edge)
- **Persistence:** Room (tracks, incremental track points with `segmentIndex`, custom map/WMS sources, tile cache LRU index) + Jetpack DataStore Preferences
- **Networking & Parsing:** OkHttp (bounded concurrency), `XmlPullParser` (GPX & WMS `GetCapabilities`)
- **Media & EXIF:** `androidx.exifinterface`, Coil, native `MediaCodec` (`video/avc`) + `MediaMuxer`
- **Typography:** Bundled Space Grotesk, Plus Jakarta Sans, and JetBrains Mono (tabular numerals)

---

## Permissions

Cairn follows strict least-privilege practices:

| Permission | Purpose |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Downloading XYZ/WMS map tiles & WMS `GetCapabilities` |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | Live GPS track recording |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `WAKE_LOCK` | Reliable screen-off GPS tracking |
| `POST_NOTIFICATIONS` | Ongoing recording notification on Android 13+ |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional user-initiated exemption for uninterrupted tracking |

No broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`) are requested — photo selection uses the **Android Photo Picker** and GPX import uses **SAF (`OpenDocument`)**.

---

## Build & Run

1. Open the repository in **Android Studio** (JDK 11+, Android SDK 37 / `minSdk 24`).
2. Sync Gradle dependencies.
3. Build and run the `:app` debug configuration:
   ```bash
   ./gradlew :app:assembleDebug
   ```
   *(No API keys, Firebase project, or backend services are required.)*

---

## Map Attribution

Always preserve attribution when using third-party map servers and respect each provider's tile usage policy:
- © OpenStreetMap contributors (`openstreetmap.org`)
- © OpenTopoMap (CC-BY-SA), SRTM
- CyclOSM (`openstreetmap.fr`)
- Tiles © Esri — Esri, Maxar, Earthstar Geographics

---

## License

Copyright (C) 2026 Cairn contributors.

This program is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License** as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the [`LICENSE`](LICENSE) file for the full license text.
