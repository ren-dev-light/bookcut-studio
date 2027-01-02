# BookCut Studio

[![CI](https://github.com/ren-dev-light/bookcut-studio/actions/workflows/android-ci.yml/badge.svg)](https://github.com/ren-dev-light/bookcut-studio/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/badge/Release-v1.0.0--beta.1_(Beta)-orange.svg)](https://github.com/ren-dev-light/bookcut-studio/releases)
[![Platform](https://img.shields.io/badge/Platform-Android_10%2B_%C2%B7_Android_Desktop_%C2%B7_Googlebook-3DDC84.svg)](https://github.com/ren-dev-light/bookcut-studio/releases)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](./LICENSE)

🌐 **Languages**: **English** | **[日本語 (README.ja.md)](./README.ja.md)**

**BookCut Studio** (`io.github.bookcut.studio`) is an open-source, desktop-class non-linear video editing (NLE), scene-referred color grading, 32-bit float node VFX compositing, and multitrack audio post-production suite built for large-screen Android Desktop and Googlebook workstations, featuring hardware keyboard shortcuts, multi-button mouse/trackpad controls, high-DPI multi-window support, and `MediaCodec` / OpenGL ES 3.0 acceleration.

![Multi-Track Edit & Layer Compositing Workspace](./docs/screenshots/01_edit_workspace.png)

> **Beta Status**: Current builds (`v1.0.0-beta.x`) are public beta previews undergoing real-device testing and refinement on Googlebook. Because the current beta APK uses a test certificate, upgrading to the upcoming signed `v1.0.0` stable release will require a one-time clean reinstall.

---

## Installation

Pre-built APKs are published on [**GitHub Releases**](https://github.com/ren-dev-light/bookcut-studio/releases). Scroll to the **`Assets`** section at the bottom of the release notes, download the `.apk` file (`Android 10+`), and open it on your device to install (no build tools required).

---

## Workspace Screenshots

| Scene-Referred Color Grading & Scopes (`Color`) | 48 kHz Multitrack Audio & Loudness (`Audio`) |
| --- | --- |
| ![Color Workspace](./docs/screenshots/02_color_workspace.png) | ![Audio Workspace](./docs/screenshots/03_audio_workspace.png) |

| Non-Destructive Photo & 3D LUT Studio (`Photo`) | Hardware Render Queue & Interchange (`Deliver`) |
| --- | --- |
| ![Photo Workspace](./docs/screenshots/04_photo_workspace.png) | ![Deliver Workspace](./docs/screenshots/05_deliver_workspace.png) |

### Full Japanese Localization & Built-in MCP AI Assistant Bridge
![Japanese UI and AI MCP Setup](./docs/screenshots/06_japanese_ui_and_mcp.png)

---

## Key Capabilities

1. **8 Integrated Workspaces**
   - **Media**: Storage volume browser, camera card checksum clone tool (ASC-MHL), Smart Bins, EXIF/codec metadata inspector, waveform/timecode audio sync, and scene cut detection.
   - **Photo**: Non-destructive still/RAW culling, 5-up split compare, primary/curves/effects grading, EXIF 4-column card, and 33/65-point `.cube` 3D LUT export.
   - **Cut**: Dual overview + center-anchored detail timeline, Source Tape, Sync Bin live multicam overwrite, and rapid assembly tools.
   - **Edit**: Full multi-track NLE timeline (`Insert`, `Overwrite`, `Replace`, `Fit to Fill`, `Place on Top`, `Ripple Overwrite`), asymmetric/roll/slip/slide trimming, J/K/L shuttle, variable speed ramps, multicam & compound clips, keyframe curve editor, and rich typography / EBU OGraf templates.
   - **VFX (Node Compositor)**: 32-bit float DAG node compositor featuring 59 tools (`MediaIn`/`MediaOut`, `Merge`, `Transform`, `Text+`, `DeltaKeyer`, `PlanarTracker`, `AnimCurves`, `Particles`, 3D Blinn-Phong scene rasterizer, and `.setting` macros).
   - **Color**: Scene-referred 32-bit float color pipeline (`Studio Wide Gamut` / `ACEScct` / `Rec.709` / `Rec.2020`), serial/parallel/layer node graph, ASC CDL (`Slope`/`Offset`/`Power`/`Saturation`), Primary/Log/HDR wheels, Custom & Hue curves, Color Slice, 2D Color Warper, HSL/3D Qualifier, Power Windows with SAD tracker, Gallery stills, and real-time Waveform/Parade/Vectorscope/Histogram/CIE scopes.
   - **Audio**: Multitrack sample-accurate 48 kHz audio mixer, per-channel 6-band parametric EQ, compressor/expander/gate/limiter dynamics, 14 insert FX plugins, AI Voice Isolation & Dialogue Leveler, ADR cue recording, WSOLA pitch-preserving time-stretch, and ITU-R BS.1770-4 (`LUFS` / True Peak `dBTP`) loudness metering & normalization.
   - **Deliver**: Hardware `MediaCodec` + `MediaMuxer` export (`MP4 H.264/HEVC/AV1`, `MOV`, `MKV/WebM`, `WAV 16/24/32f`, `M4A`, `DPX`, `OpenEXR`, `TIFF`, `PNG`, `JPEG`), embedded `tx3g` captions & Nero `chpl` chapters, individual clip rendering, and NLE timeline interchange (`FCPXML`, `CMX 3600 EDL`, `AAF`, `.srt`, `.vtt`).

2. **Scripting, MCP Automation & Bilingual UI**
   - Built-in Python & Lua scripting console plus a local HTTP JSON-RPC 2.0 Model Context Protocol (`bookcut-studio-mcp`) server for AI assistant & pipeline automation, alongside runtime switching between English and Japanese UI.

---

## Modular Codebase Structure

All source files across `core/`, `engine/`, and `ui/` are modularly organized by feature (~500–1,600 lines per file) and documented in both English and Japanese so contributors can navigate and maintain each subsystem cleanly:

```text
app/src/main/java/io/github/bookcut/studio/
├── MainActivity.kt & ResolveApplication.kt      # Android Desktop window, SAF, drag-and-drop & lifecycle
├── core/
│   ├── model/       # Serializable domain models split by Media, Timeline, Color/Photo, VFX/Gfx, Audio/Deliver
│   ├── state/       # Unidirectional ViewModel state & Undo/Redo split into 9 feature controllers
│   ├── input/       # Hardware keyboard shortcut catalog, chord dispatcher & NLE editorial actions
│   ├── i18n/        # Bilingual EN/JP UI localization
│   ├── theme/       # Dark studio color tokens & typography
│   ├── ui/          # Reusable desktop widgets, scrubbers, context menus & BookCut emblem
│   └── gfx/         # Headless frame utilities
├── engine/
│   ├── nle/         # Non-destructive 3-point editorial, trim, multicam, speed ramp & edit-point engines
│   ├── render/      # Multi-track frame compositor, spatial transform, OpenFX, transitions, titles & subtitles
│   ├── color/       # 32-bit float color science, DAG node evaluator, ASC CDL, curves, qualifiers, LUTs & scopes
│   ├── fusion/      # 59-node VFX DAG compositor, spline animation, keyers, 3D rasterizer & particles
│   ├── audio/       # 48 kHz multitrack mixer, EQ/dynamics/insert DSP, BS.1770-4 loudness, silence & ASR
│   ├── media/       # Hardware video/still/RAW/audio decoder, thumbnail pool & streaming playback
│   ├── deliver/     # Hardware MP4/MOV/WAV/DPX/EXR render pipeline, MediaStore exporter, MHL & FCPXML/EDL/AAF
│   ├── gfx/         # EBU OGraf v1.0, Lottie vector animation & template bundle (.drfx/.ograf) engines
│   ├── scripting/   # Embedded Python/Lua interpreter & automation DOM
│   └── mcp/         # JSON-RPC 2.0 MCP server & automation tools
└── ui/
    ├── chrome/      # Desktop top menu bar, bottom workspace switcher & system dialogs
    ├── viewer/      # Dual/single video viewport, multicam grid, trim HUD & on-canvas spatial gizmos
    ├── media/       # Media workspace panels & modals
    ├── photo/       # Photo workspace panels, split compare & EXIF inspector
    ├── cut/         # Cut workspace overview/detail timelines & Sync Bin drawers
    ├── edit/        # Edit workspace timeline canvas, curves, inspector & dock panels
    ├── fusion/      # VFX workspace node flow editor, spline editor & inspector
    ├── color/       # Color workspace wheels, curves, warper, node editor, gallery & scopes
    ├── fairlight/   # Audio workspace multitrack timeline, mixer console, ADR & EQ/dynamics modals
    ├── deliver/     # Deliver workspace codec tabs, range timeline & render queue
    └── modals/      # Project Manager, Project Settings, Quick Export, Preferences & AI/Scripting modals
```

---

## Building from Source

*(For developers building or modifying the source code locally)*

### Prerequisites
- **JDK 17+** (or JDK 21)
- **Android SDK (API 35)** (`compileSdk = 35`, `minSdk = 29`)

### Run Full Unit Test Suite
```bash
./gradlew testDebugUnitTest
```

### Build Release APK & Run Lint Verification
```bash
./gradlew assembleRelease lintVitalRelease
```
The unsigned release APK is generated at `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign with `apksigner` (Android SDK Build-Tools) before installing onto an Android Desktop / Googlebook device.

---

## License & Legal Notice

- **License**: Licensed under the [Apache License, Version 2.0](./LICENSE). All runtime libraries (`AndroidX`, `Jetpack Compose`, `AndroidX Media3`, `Kotlinx`) are permissively licensed under Apache-2.0. See [NOTICE](./NOTICE) for third-party open-source attributions.
- **Independent Open-Source Project**: BookCut Studio is an independent, clean-room open-source video editing application for Android Desktop and Googlebook. It is **not affiliated with, endorsed by, sponsored by, or derived from** Blackmagic Design Pty. Ltd., Apple Inc., Avid Technology, Inc., Adobe Inc., or any other third-party NLE vendor. Interoperability support for open or industry interchange formats (`.fcpxml`, `CMX 3600 .edl`, `.aaf`, `.cube`, `.ograf`, `.srt`, `.vtt`, `.drp`/`.drt` compatibility) and scripting entrypoints is provided strictly for user workflow compatibility. See [NOTICE](./NOTICE) for details.
