# BookCut Studio — Agent & Contributor Engineering Guide (`GEMINI.md`)

This document provides persistent architectural context, invariants, and development workflows for AI coding agents (Google Antigravity) and human contributors working on **BookCut Studio** (`io.github.bookcut.studio`).

本書は、**BookCut Studio**（`io.github.bookcut.studio`）の開発・保守を行う AI コーディングエージェント（Google Antigravity）および開発者向けの設計規約・アーキテクチャ指針です。

---

## 1. Project Identity & Scope / プロジェクト概要

- **Name / 名称**: `BookCut Studio`
- **Application ID / Namespace**: `io.github.bookcut.studio`
- **Target Platform / 対象環境**: Android Desktop & Google Book OS (`minSdk = 29`, `compileSdk = 35`, `targetSdk = 35`, hardware keyboard, multi-button mouse/trackpad, high-DPI multi-window, `MediaCodec` + OpenGL ES 3.0)
- **License / ライセンス**: Apache License, Version 2.0 (`LICENSE`, `NOTICE`)

---

## 2. Modular Architecture (3-Layer Feature Split) / 3層モジュール構造

All production Kotlin sources live under `app/src/main/java/io/github/bookcut/studio/` and are organized by feature (~500–1,600 lines per file) across three decoupled layers:

1. **`core/` — Models, Unidirectional State, Input & Shared Desktop UI**
   - `core/model/`: `@Serializable` immutable data models (`ResolveProject`, `TimelineModel`, `TimelineClip`, `ColorNodeGraph`, `FusionComposition`, `DeliverRenderSettings`, etc.).
   - `core/state/`: `ResolveController` interface, `ResolveWorkspaceState`, and `ResolveViewModelImpl` split across focused feature extension files (`ResolveViewModelProjectAndImport.kt`, `ResolveViewModelFairlightAudio.kt`, `ResolveViewModelColorAndPhoto.kt`, `ResolveViewModelAiScriptingAndTemplates.kt`, etc.) with 3-domain Undo/Redo (`TIMELINE_EDITORIAL`, `COLOR_PHOTO`, `FUSION`).
   - `core/input/`: Hardware keyboard shortcut catalog (`ResolveCommandCatalog.kt`), chord dispatcher (`ResolveShortcutDispatcher.kt`), and editorial actions (`ResolveEditorialActions.kt`).
   - `core/i18n/`: Bilingual English / Japanese runtime UI localization (`ResolveI18n.kt`).
   - `core/ui/` & `core/theme/`: Studio dark theme tokens and reusable desktop widgets (`ResolveComponents.kt`, including `ResolveDesktopDialog`).

2. **`engine/` — Pure & Hardware-Accelerated Processing Engines**
   - `engine/nle/`: Non-destructive 3-point/4-point editing (`F9`–`F12`), ripple/roll/slip/slide trim, speed ramps, multicam, and edit-point logic (`TimelineEditEngine`).
   - `engine/render/`: Frame compositor (`TimelineFrameCompositor`), spatial transforms (`Zoom`, `Pan`, `Tilt`, `Pitch`, `Yaw`, `Flip`, feathered `Crop`), 32 composite blend modes, transitions, OpenFX, titles, and subtitles.
   - `engine/color/`: 32-bit float scene-referred color science (`Studio Wide Gamut`, `ACEScct`, `Rec.709`, `Rec.2020`), serial/parallel/layer node DAG, `ASC CDL`, Primary/Log/HDR wheels, curves, HSL/3D qualifiers, Power Windows, 17/33/65-pt `.cube` 3D LUTs, and video scopes.
   - `engine/fusion/`: 59-node 32-bit float VFX DAG compositor (`Text+`, `Merge`, `Transform`, `DeltaKeyer`, `PlanarTracker`, `AnimCurves`, `Particles`, 3D scene/OpenPBR rasterizer, `.setting` macros).
   - `engine/audio/`: 48 kHz sample-accurate stereo/bus mixer (`TimelineAudioMixer`), 6-band EQ, compressor/gate/limiter dynamics, AI Voice Isolation & Dialogue Leveler, WSOLA pitch-preserving time-stretch, waveform sync, silence removal, and ITU-R BS.1770-4 (`LUFS` / `dBTP`) loudness engine.
   - `engine/media/`: Hardware `MediaExtractor` + `MediaCodec` sequential ring-buffer video stream decoder (`SequentialVideoStreamDecoder`), pooled `MediaMetadataRetriever`, still/RAW/EXIF decoder, and `MappedByteBuffer` 48 kHz float32 audio cache (`RealAudioDecoder`).
   - `engine/deliver/`: Hardware `MediaCodec` + `MediaMuxer` video/audio render pipeline (`DeliverRenderEngine`), Scoped Storage / SAF publisher (`MediaStoreExporter`), cinema image sequences (`DPX`, `EXR`, `TIFF`, `PNG`), and NLE interchange (`FCPXML 1.10`, `CMX 3600 EDL`, `AAF`, `.srt`, `.vtt`).
   - `engine/gfx/`: EBU OGraf v1.0 & Lottie vector graphics engines and `.drfx` / `.ograf` template bundle packager.
   - `engine/scripting/` & `engine/mcp/`: Embedded Python & Lua scripting interpreter (`ResolveScriptingEngine`) and Streamable HTTP MCP `2025-03-26` server (`ResolveMcpServer`, default port `11440`, 28 NLE automation tools).

3. **`ui/` — 8 Integrated Desktop Workspaces & Modals**
   - `ui/media/`, `ui/photo/`, `ui/cut/`, `ui/edit/`, `ui/fusion/` (VFX), `ui/color/`, `ui/fairlight/` (Audio), `ui/deliver/`, plus `ui/chrome/`, `ui/viewer/`, and `ui/modals/`.

---

## 3. Critical Engineering Invariants (MUST FOLLOW) / 厳守すべき設計ルール

1. **Bilingual English + Japanese Comments / 日英両言語コメントの維持**
   - Every new or modified file, class, public method, and non-trivial logic block MUST include clear, accurate comments in **both English and Japanese** so contributors can maintain the codebase effortlessly.
   - 新規・変更コードには必ず英語・日本語の両方で意図が明確に伝わる KDoc／実装コメントを記述してください。

2. **`ResolveWorkspaceState` JVM 255-Parameter Slot Ceiling / JVM 255スロット上限の厳守**
   - Kotlin data classes with default parameter values generate synthetic `$default` constructors with bitmask `Int` parameters, capping primary constructor parameters around `245–254` slots on the JVM.
   - **NEVER add new top-level constructor parameters directly to `ResolveWorkspaceState`**. Instead, add new fields inside one of its nested sub-state data classes (e.g., `editorialUi`, `colorPhotoUi`, `fairlightDeliverUi`, `mcpRuntimeUi`) and expose a computed property / `copy` helper if needed.
   - `ResolveWorkspaceState` のプライマリコンストラクタには直接フィールドを追加せず、必ず既存のネストされたサブ状態データクラス内に追加してください。

3. **Android Desktop Modal Escape Handling / デスクトップモーダルの Escape キー対応**
   - On Android Desktop / Google Book OS, Jetpack Compose `Dialog` creates a separate window where the Activity's root key listener does not fire. Always wrap modal dialogs with `ResolveDesktopDialog` (`core/ui/ResolveComponents.kt`) so physical `Escape` dismisses modals reliably.
   - モーダルダイアログには必ず `ResolveDesktopDialog` を使用し、物理 `Escape` キーで確実に閉じられるようにしてください。

4. **512 MB Heap Budget & Consecutive Export Safety / メモリ予算と連続書き出し保護**
   - Keep `SequentialVideoStreamDecoder.MAX_POOL_TOTAL_BYTES` (`<= 160 MB`) and `RealMediaDecoder.trimForDeliverExport()` before/after video & image-sequence jobs in `DeliverJobOrchestratorAndPhotoExport.kt` so back-to-back multi-track 1080p/4K renders never trigger `OutOfMemoryError` or exhaust hardware `MediaCodec` instances.

5. **Clean Open-Source Branding & Zero Sensitive Data / オープンソースクリーン性と機密情報混入防止**
   - Maintain independent `BookCut Studio` branding (`io.github.bookcut.studio`) and Apache-2.0 legal cleanliness (`NOTICE`). Never commit API keys, keystores (`*.jks`, `*.keystore`), compiled binaries (`*.apk`), local machine paths, or private LAN IP addresses.

---

## 4. Build, Test & Cloud CI Workflow / ビルド・テスト・クラウドCI手順

### Local Verification (Mac / Linux Workstation) / ローカル検証
```bash
./gradlew testDebugUnitTest assembleRelease lintVitalRelease
```

### Lightweight Remote Editing (Googlebook / On-the-Go) / 外出先での軽量修正フロー
- When editing code on a lightweight laptop (such as Googlebook) without running heavy local Gradle builds, simply edit the Kotlin files and `git push` to GitHub.
- GitHub Actions (`.github/workflows/android-ci.yml`) automatically runs the full unit test suite, `lintVitalRelease`, `assembleRelease`, `zipalign`, and APK signing in the cloud, publishing an installable `BookCutStudio-1.0.0-GoogleBookOS.apk` under the workflow run's **Artifacts**.
