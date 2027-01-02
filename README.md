# BookCut Studio

**Desktop-Class Non-Linear Video Editor (NLE), Color Grading, Node VFX & Audio Post-Production Suite for Android Desktop / Googlebook (Beta)**  
**Android デスクトップ / Googlebook 向け 本格非破壊動画編集（NLE）・カラーグレーディング・ノードVFX・オーディオポストプロダクション統合スイート（ベータ版）**

[![Status](https://img.shields.io/badge/Status-Beta-orange.svg)](https://github.com/ren-dev-light/bookcut-studio/releases)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](./LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android_Desktop_%2F_Google_Book_OS-3DDC84.svg)](#)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF.svg)](#)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack_Compose-4285F4.svg)](#)

---

## Overview / 概要

**BookCut Studio** (`io.github.bookcut.studio`) is an open-source desktop-class non-linear video editing application engineered specifically for large-screen Android Desktop and Google Book OS laptops/workstations, with full hardware keyboard, multi-button mouse/trackpad, high-DPI display, and `MediaCodec` / OpenGL ES 3.0 acceleration support.

**BookCut Studio**（`io.github.bookcut.studio`）は、大画面 Android デスクトップおよび Google Book OS ラップトップ／ワークステーション向けに設計されたオープンソースのデスクトップ級非破壊動画編集（NLE）アプリケーションです。物理キーボードショートカット、マウス／トラックパッド操作、高DPIディスプレイ、`MediaCodec` / OpenGL ES 3.0 ハードウェアアクセラレーションに完全対応しています。

All source files across `core/`, `engine/`, and `ui/` are modularly organized by feature (~500–1,600 lines per file) and documented in **both English and Japanese (`English` / `日本語`)** so contributors can easily navigate, extend, and maintain every subsystem.

すべてのソースコード（`core/`・`engine/`・`ui/`）は機能単位（1ファイルあたり約500〜1,600行）でモジュール分割されており、人間が長期的にメンテナンスしやすいよう **日英両言語（`日本語` / `English`）** で丁寧な KDoc・実装コメントが付与されています。

> **Beta Status / ベータ版について**: Current builds (`v1.0.0-beta.x`) are public beta previews undergoing real-device testing and refinement on Googlebook. Because the current beta APK uses a test certificate, upgrading to the upcoming signed `v1.0.0` stable release will require a one-time clean reinstall.  
> 現在の公開ビルド（`v1.0.0-beta.x`）は Googlebook 実機での検証・調整を進めているベータ版です。現在のベータ版 APK はテスト署名となっているため、今後の正式署名版（`v1.0.0`）へ移行する際は一度アンインストールしてからの再インストールが必要になります。

---

## Installation / インストール方法

Pre-built APKs are published on [**GitHub Releases**](https://github.com/ren-dev-light/bookcut-studio/releases). Scroll to the **`Assets`** section at the bottom of the release notes, download `.apk` (`Android 10+`), and open it on your device to install — no build tools required.

ビルド済みの APK は [**GitHub Releases**](https://github.com/ren-dev-light/bookcut-studio/releases) で配布しています。リリースページ下部の **`Assets`** 欄から `.apk` ファイル（`Android 10` 以降対応）をダウンロードして開くだけでインストールできます（開発ツールやビルド作業は不要です）。

---

## Screenshots / 画面イメージ

### Multi-Track Edit & Layer Compositing Workspace / マルチトラック編集・レイヤー合成（Edit）
![Edit Workspace](./docs/screenshots/01_edit_workspace.png)

| Scene-Referred Color Grading & Scopes / カラーグレーディング＆スコープ（Color） | 48 kHz Multitrack Audio & Loudness / マルチトラック整音＆ラウドネス（Audio） |
| --- | --- |
| ![Color Workspace](./docs/screenshots/02_color_workspace.png) | ![Audio Workspace](./docs/screenshots/03_audio_workspace.png) |

| Non-Destructive Photo & 3D LUT Studio / 静止画現像・3D LUT生成（Photo） | Hardware Render Queue & Interchange / ハードウェア書き出し（Deliver） |
| --- | --- |
| ![Photo Workspace](./docs/screenshots/04_photo_workspace.png) | ![Deliver Workspace](./docs/screenshots/05_deliver_workspace.png) |

### Full Japanese Localization & Built-in MCP AI Assistant Bridge / 日本語UI＆AIアシスタント（MCP）連携
![Japanese UI and AI MCP Setup](./docs/screenshots/06_japanese_ui_and_mcp.png)

---

## Key Capabilities / 主な機能

1. **8 Integrated Workspaces / 8つの統合ワークスペース**
   - **Media**: Storage volume browser, camera card checksum clone tool (ASC-MHL), Smart Bins, EXIF/codec metadata inspector, waveform/timecode audio sync, and scene cut detection.  
     ストレージブラウザ、ASC-MHLチェックサム検証付きクローンツール、スマートビン、メタデータ管理、波形／タイムコード音声同期、シーンカット検出。
   - **Photo**: Non-destructive still/RAW culling, 5-up split compare, primary/curves/effects grading, EXIF 4-column card, and 33/65-point `.cube` 3D LUT export.  
     静止画／RAWの非破壊セレクト、分割比較、プライマリ／カーブ調整、EXIF表示、`.cube` 3D LUT書き出し。
   - **Cut**: Dual overview + center-anchored detail timeline, Source Tape, Sync Bin live multicam overwrite, and rapid assembly tools.  
     全体俯瞰＋固定プレイヘッド詳細タイムライン、ソーステープ、Sync Binマルチカム高速カット編集。
   - **Edit**: Full multi-track NLE timeline (`Insert`, `Overwrite`, `Replace`, `Fit to Fill`, `Place on Top`, `Ripple Overwrite`), asymmetric/roll/slip/slide trimming, J/K/L shuttle, variable speed ramps, multicam & compound clips, keyframe curve editor, and rich typography/OGraf templates.  
     本格的なマルチトラック編集（3点編集、ロール／スリップ／スライドトリム、J/K/Lシャトル、可変スピードランプ、マルチカム／複合クリップ、キーフレームカーブ、テロップ／OGrafテンプレート）。
   - **VFX (Node Compositor)**: 32-bit float DAG node compositor featuring 59 tools (`MediaIn`/`MediaOut`, `Merge`, `Transform`, `Text+`, `DeltaKeyer`, `PlanarTracker`, `AnimCurves`, `Particles`, 3D Blinn-Phong scene rasterizer, and `.setting` macros).  
     59種類のツールを備えた32-bit浮動小数点ノードベースVFXコンポジター（キーヤー、プラナートラッカー、パーティクル、3D空間ラスタライザ対応）。
   - **Color**: Scene-referred 32-bit float color pipeline (`Studio Wide Gamut` / `ACEScct` / `Rec.709` / `Rec.2020`), serial/parallel/layer node graph, ASC CDL (`Slope`/`Offset`/`Power`/`Saturation`), Primary/Log/HDR wheels, Custom & Hue curves, Color Slice, 2D Color Warper, HSL/3D Qualifier, Power Windows with SAD tracker, Gallery stills, and real-time Waveform/Parade/Vectorscope/Histogram/CIE scopes.  
     シーンリファード32-bit浮動小数点カラーパイプライン、シリアル／パラレル／レイヤーノードグラフ、ASC CDL、各種カラーホイール／カーブ、クオリファイア、トラッカー付きパワーウィンドウ、リアルタイムビデオスコープ。
   - **Audio**: Multitrack sample-accurate 48 kHz audio mixer, per-channel 6-band parametric EQ, compressor/expander/gate/limiter dynamics, 14 insert FX plugins, AI Voice Isolation & Dialogue Leveler, ADR cue recording, WSOLA pitch-preserving time-stretch, and ITU-R BS.1770-4 (`LUFS` / True Peak `dBTP`) loudness metering & normalization.  
     48 kHzサンプル精度マルチトラックミキサー、6バンドEQ、ダイナミクス、14種インサートFX、AIボイスアイソレーション、ADR録音、WSOLAタイムストレッチ、ITU-R BS.1770-4ラウドネスメーター＆ノーマライズ。
   - **Deliver**: Hardware `MediaCodec` + `MediaMuxer` export (`MP4 H.264/HEVC/AV1`, `MOV`, `MKV/WebM`, `WAV 16/24/32f`, `M4A`, `DPX`, `OpenEXR`, `TIFF`, `PNG`, `JPEG`), embedded `tx3g` captions & Nero `chpl` chapters, individual clip rendering, and NLE timeline interchange (`FCPXML`, `CMX 3600 EDL`, `AAF`, `.srt`, `.vtt`).  
     ハードウェアエンコード書き出し（MP4 / MOV / WebM / WAV / M4A / DPX / EXR / PNG / JPEG）、チャプター・字幕埋め込み、および各種NLEタイムライン互換フォーマット入出力。

2. **Scripting & MCP Automation / スクリプト＆MCP自動化**
   - Built-in Python & Lua scripting console plus a local HTTP JSON-RPC 2.0 Model Context Protocol (`bookcut-studio-mcp`) server for AI assistant & pipeline automation.  
     内蔵 Python / Lua スクリプトコンソールおよび AI アシスタント連携用 JSON-RPC 2.0 MCP サーバーを搭載。

---

## Modular Codebase Structure / モジュール構成

The codebase (`app/src/main/java/io/github/bookcut/studio/`) is cleanly layered into three top-level domains so UI, state management, and media/math engines remain decoupled:

コードベース（`app/src/main/java/io/github/bookcut/studio/`）は、UI・状態管理・メディア処理エンジンが疎結合になるよう3層に整理されています。

```text
app/src/main/java/io/github/bookcut/studio/
├── MainActivity.kt & ResolveApplication.kt      # Android Desktop window, SAF, drag-and-drop & lifecycle / アプリ起動・SAF・ウィンドウ制御
├── core/
│   ├── model/       # Serializable domain models split by Media, Timeline, Color/Photo, VFX/Gfx, Audio/Deliver / ドメインモデル群
│   ├── state/       # Unidirectional ViewModel state & Undo/Redo split into 9 feature controllers / 状態管理・Undo/Redo・機能別コントローラ
│   ├── input/       # Hardware keyboard shortcut catalog, chord dispatcher & NLE editorial actions / ショートカット＆編集アクション
│   ├── i18n/        # Bilingual EN/JP UI localization / 日英UIローカライゼーション
│   ├── theme/       # Dark studio color tokens & typography / ダークスタジオテーマ定義
│   ├── ui/          # Reusable desktop widgets, scrubbers, context menus & BookCut emblem / 共通デスクトップUIコンポーネント
│   └── gfx/         # Headless frame utilities / フレーム補助ユーティリティ
├── engine/
│   ├── nle/         # Non-destructive 3-point editorial, trim, multicam, speed ramp & edit-point engines / 非破壊タイムライン編集エンジン
│   ├── render/      # Multi-track frame compositor, spatial transform, OpenFX, transitions, titles & subtitles / フレーム合成エンジン
│   ├── color/       # 32-bit float color science, DAG node evaluator, ASC CDL, curves, qualifiers, LUTs & scopes / カラーグレーディング＆スコープ
│   ├── fusion/      # 59-node VFX DAG compositor, spline animation, keyers, 3D rasterizer & particles / ノードVFXコンポジットエンジン
│   ├── audio/       # 48 kHz multitrack mixer, EQ/dynamics/insert DSP, BS.1770-4 loudness, silence & ASR / オーディオDSP＆ミキサー
│   ├── media/       # Hardware video/still/RAW/audio decoder, thumbnail pool & streaming playback / 実メディアデコーダ＆再生ストリーム
│   ├── deliver/     # Hardware MP4/MOV/WAV/DPX/EXR render pipeline, MediaStore exporter, MHL & FCPXML/EDL/AAF / 書き出し＆互換交換エンジン
│   ├── gfx/         # EBU OGraf v1.0, Lottie vector animation & template bundle (.drfx/.ograf) engines / モーショングラフィックスエンジン
│   ├── scripting/   # Embedded Python/Lua interpreter & automation DOM / 内蔵スクリプトインタープリタ
│   └── mcp/         # JSON-RPC 2.0 MCP server & 25 automation tools / MCPサーバー実装
└── ui/
    ├── chrome/      # Desktop top menu bar, bottom workspace switcher & system dialogs / トップメニュー＆ページ切替バー
    ├── viewer/      # Dual/single video viewport, multicam grid, trim HUD & on-canvas spatial gizmos / ビューア＆空間ギズモ
    ├── media/       # Media workspace panels & modals / メディアページUI
    ├── photo/       # Photo workspace panels, split compare & EXIF inspector / フォトページUI
    ├── cut/         # Cut workspace overview/detail timelines & Sync Bin drawers / カットページUI
    ├── edit/        # Edit workspace timeline canvas, curves, inspector & dock panels / エディットページUI
    ├── fusion/      # VFX workspace node flow editor, spline editor & inspector / VFXページUI
    ├── color/       # Color workspace wheels, curves, warper, node editor, gallery & scopes / カラーページUI
    ├── fairlight/   # Audio workspace multitrack timeline, mixer console, ADR & EQ/dynamics modals / オーディオページUI
    ├── deliver/     # Deliver workspace codec tabs, range timeline & render queue / デリバーページUI
    └── modals/      # Project Manager, Project Settings, Quick Export, Preferences & AI/Scripting modals / 各種モーダルダイアログ
```

---

## Building from Source / ソースコードからのビルド手順

*(For developers building or modifying the source code locally / ソースコードを自分でビルド・改変する開発者向けの手順です)*

### Prerequisites / ビルド要件
- **JDK 17+**
- **Android SDK (API 35)** (`compileSdk = 35`, `minSdk = 29`)

### Run Full Unit Test Suite / 単体テストの実行
```bash
./gradlew testDebugUnitTest
```

### Build Release APK & Run Lint Verification / リリースAPKビルド＆Lint検証
```bash
./gradlew assembleRelease lintVitalRelease
```
The unsigned release APK is generated at `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign with `apksigner` (Android SDK Build-Tools) before installing onto an Android Desktop / Google Book OS device via `adb install`.

---

## License & Legal Notice / ライセンスおよび法的表記

- **License / ライセンス**: Licensed under the [Apache License, Version 2.0](./LICENSE). All runtime libraries (`AndroidX`, `Jetpack Compose`, `AndroidX Media3`, `Kotlinx`) are permissively licensed under Apache-2.0. See [NOTICE](./NOTICE) for third-party open-source attributions.
- **Independent Open-Source Project / 独立したオープンソースプロジェクト**:
  BookCut Studio is an independent, clean-room open-source video editing application for Android and Google Book OS. It is **not affiliated with, endorsed by, sponsored by, or derived from** Blackmagic Design Pty. Ltd., Apple Inc., Avid Technology, Inc., Adobe Inc., or any other third-party NLE vendor. Interoperability support for open or industry interchange formats (`.fcpxml`, `CMX 3600 .edl`, `.aaf`, `.cube`, `.ograf`, `.srt`, `.vtt`, `.drp`/`.drt` compatibility) and legacy scripting entrypoints is provided strictly for user workflow compatibility. See [NOTICE](./NOTICE) for details.
