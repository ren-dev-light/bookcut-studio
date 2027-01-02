# BookCut Studio

[![CI](https://github.com/ren-dev-light/bookcut-studio/actions/workflows/android-ci.yml/badge.svg)](https://github.com/ren-dev-light/bookcut-studio/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/badge/Release-v1.0.0--beta.1_(Beta)-orange.svg)](https://github.com/ren-dev-light/bookcut-studio/releases)
[![Platform](https://img.shields.io/badge/Platform-Android_10%2B_%C2%B7_Android_Desktop_%C2%B7_Googlebook-3DDC84.svg)](https://github.com/ren-dev-light/bookcut-studio/releases)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](./LICENSE)

🌐 **表示言語 / Languages**: **[English (README.md)](./README.md)** | **日本語**

**BookCut Studio**（`io.github.bookcut.studio`）は、大画面 Android デスクトップおよび Googlebook ラップトップ／ワークステーション向けに設計されたオープンソースのデスクトップ級非破壊動画編集（NLE）・カラーグレーディング・32-bit 浮動小数点ノード VFX・マルチトラック整音統合スイートです。物理キーボードショートカット、マルチボタンマウス／トラックパッド操作、高 DPI マルチウィンドウ表示、`MediaCodec` / OpenGL ES 3.0 ハードウェアアクセラレーションに対応しています。

![マルチトラック編集・レイヤー合成ワークスペース（Edit）](./docs/screenshots/01_edit_workspace.png)

> **ベータ版について（Beta Status）**: 現在の公開ビルド（`v1.0.0-beta.x`）は Googlebook 実機での検証・調整を進めているパブリックベータ版です。現在のベータ版 APK はテスト署名となっているため、今後の正式署名版（`v1.0.0`）へ移行する際は一度アンインストールしてからの再インストールが必要になります。

---

## インストール方法

ビルド済みの APK は [**GitHub Releases**](https://github.com/ren-dev-light/bookcut-studio/releases) で配布しています。リリースページ下部の **`Assets`** 欄から `.apk` ファイル（`Android 10` 以降対応）をダウンロードして端末上で開くだけでインストールできます（開発ツールやビルド作業は不要です）。

---

## 画面イメージ

| シーンリファード・カラーグレーディング＆スコープ（`Color`） | 48 kHz マルチトラック整音＆ラウドネス（`Audio`） |
| --- | --- |
| ![Color Workspace](./docs/screenshots/02_color_workspace.png) | ![Audio Workspace](./docs/screenshots/03_audio_workspace.png) |

| 静止画／RAW 非破壊現像・3D LUT 生成（`Photo`） | ハードウェア書き出しキュー＆互換交換（`Deliver`） |
| --- | --- |
| ![Photo Workspace](./docs/screenshots/04_photo_workspace.png) | ![Deliver Workspace](./docs/screenshots/05_deliver_workspace.png) |

### 日本語 UI ローカライズ ＆ AI アシスタント（MCP）連携
![日本語UI＆AI MCP連携](./docs/screenshots/06_japanese_ui_and_mcp.png)

---

## 主な機能

1. **8つの統合ワークスペース**
   - **Media**: ストレージボリュームブラウザ、ASC-MHL チェックサム検証付きカメラカードクローンツール、スマートビン、EXIF／コーデックメタデータ確認、波形／タイムコード音声同期、シーンカット自動検出。
   - **Photo**: 静止画／RAW の非破壊セレクト、最大5分割比較表示、プライマリ／カーブ／エフェクト現像、EXIF 4列カード表示、33/65点 `.cube` 3D LUT 書き出し。
   - **Cut**: 全体俯瞰＋中央固定プレイヘッドのデュアルタイムライン、ソーステープ、Sync Bin ライブマルチカム上書き編集、高速アセンブリ機能。
   - **Edit**: 本格的なマルチトラック編集（`Insert` / `Overwrite` / `Replace` / `Fit to Fill` / `Place on Top` / `Ripple Overwrite`）、非対称・ロール・スリップ・スライドトリム、J/K/L シャトル、可変スピードランプ、マルチカム／複合クリップ、キーフレームカーブエディタ、リッチタイポグラフィ／EBU OGraf テンプレート。
   - **VFX (Node Compositor)**: 59種類のツールを備えた 32-bit 浮動小数点 DAG ノードコンポジター（`MediaIn`/`MediaOut`、`Merge`、`Transform`、`Text+`、`DeltaKeyer`、`PlanarTracker`、`AnimCurves`、`Particles`、3D 空間ラスタライザ、`.setting` マクロ対応）。
   - **Color**: シーンリファード 32-bit 浮動小数点カラーパイプライン（`Studio Wide Gamut` / `ACEScct` / `Rec.709` / `Rec.2020`）、シリアル／パラレル／レイヤーノードグラフ、ASC CDL、プライマリ／Log／HDR ホイール、各種カーブ、カラースライス、2D カラーワーパー、HSL/3D クオリファイア、トラッカー付きパワーウィンドウ、ギャラリー静止画比較、リアルタイムビデオスコープ（Waveform / Parade / Vectorscope / Histogram / CIE）。
   - **Audio**: 48 kHz サンプル精度マルチトラックミキサー、各チャンネル 6バンドパラメトリック EQ、ダイナミクス（コンプレッサー／エキスパンダー／ゲート／リミッター）、14種インサート FX、AI ボイスアイソレーション＆ダイアログレベラー、ADR 録音、WSOLA ピッチ維持タイムストレッチ、ITU-R BS.1770-4（`LUFS` / True Peak `dBTP`）ラウドネス計測＆ノーマライズ。
   - **Deliver**: ハードウェア `MediaCodec` + `MediaMuxer` 書き出し（`MP4 H.264/HEVC/AV1`、`MOV`、`MKV/WebM`、`WAV 16/24/32f`、`M4A`、`DPX`、`OpenEXR`、`TIFF`、`PNG`、`JPEG`）、チャプター・字幕埋め込み、個別クリップ書き出し、および各種 NLE タイムライン互換フォーマット（`FCPXML`、`CMX 3600 EDL`、`AAF`、`.srt`、`.vtt`）入出力。

2. **スクリプト・MCP 自動化 ＆ 日英バイリンガル UI**
   - 内蔵 Python / Lua スクリプトコンソールおよび AI アシスタント連携用ローカル HTTP JSON-RPC 2.0 MCP サーバー（`bookcut-studio-mcp`）を搭載し、日本語／英語 UI の即時切り替えに対応。

---

## モジュール構成

すべてのソースコード（`core/`・`engine/`・`ui/`）は機能単位（1ファイルあたり約500〜1,600行）でモジュール分割されており、長期的に保守しやすいよう日英両言語でコメントが付与されています。

```text
app/src/main/java/io/github/bookcut/studio/
├── MainActivity.kt & ResolveApplication.kt      # アプリ起動・SAF・ドラッグ＆ドロップ・ウィンドウ制御
├── core/
│   ├── model/       # Media, Timeline, Color/Photo, VFX/Gfx, Audio/Deliver 別ドメインモデル群
│   ├── state/       # 単方向 ViewModel 状態管理・Undo/Redo・9つの機能別コントローラ
│   ├── input/       # 物理キーボードショートカットカタログ＆編集アクションディスパッチャ
│   ├── i18n/        # 日英UIローカライゼーション
│   ├── theme/       # ダークスタジオテーマ定義
│   ├── ui/          # 共通デスクトップUIコンポーネント・スクラバー・コンテキストメニュー
│   └── gfx/         # フレーム補助ユーティリティ
├── engine/
│   ├── nle/         # 非破壊タイムライン3点編集・トリム・マルチカム・スピードランプエンジン
│   ├── render/      # マルチトラックフレーム合成・空間変換・トランジション・テロップエンジン
│   ├── color/       # 32-bit浮動小数点カラーサイエンス・ノード評価・ASC CDL・LUT・スコープ
│   ├── fusion/      # 59ノードVFXコンポジット・スプライン・キーヤー・3Dラスタライザ・パーティクル
│   ├── audio/       # 48 kHzマルチトラックミキサー・EQ/ダイナミクスDSP・BS.1770-4ラウドネス
│   ├── media/       # ハードウェア動画/静止画/RAW/音声デコーダ＆サムネイルキャッシュ
│   ├── deliver/     # ハードウェアMP4/MOV/WAV/DPX/EXR書き出し＆FCPXML/EDL/AAF互換交換エンジン
│   ├── gfx/         # EBU OGraf v1.0・Lottieベクターアニメーション・テンプレートエンジン
│   ├── scripting/   # 内蔵Python/Luaスクリプトインタープリタ＆自動化DOM
│   └── mcp/         # JSON-RPC 2.0 MCPサーバー＆自動化ツール群
└── ui/
    ├── chrome/      # トップメニューバー・下部ワークスペース切替バー・システムダイアログ
    ├── viewer/      # デュアル/シングルビューア・マルチカムグリッド・トリムHUD・空間ギズモ
    ├── media/       # メディアページUI
    ├── photo/       # フォトページUI・分割比較・EXIFインスペクタ
    ├── cut/         # カットページUI・デュアルタイムライン・Sync Bin
    ├── edit/        # エディットページUI・タイムライン・カーブ・インスペクタ
    ├── fusion/      # VFXページUI・ノードフローエディタ・スプラインエディタ
    ├── color/       # カラーページUI・ホイール・カーブ・ワーパー・ノード・スコープ
    ├── fairlight/   # オーディオページUI・マルチトラック・ミキサー・ADR・EQ/ダイナミクス
    ├── deliver/     # デリバーページUI・コーデック設定・レンダーキュー
    └── modals/      # プロジェクト管理・環境設定・クイック書き出し・AI/スクリプトモーダル
```

---

## ソースコードからのビルド手順

*(ソースコードを自分でビルド・改変する開発者向けの手順です)*

### ビルド要件
- **JDK 17 以上**（または JDK 21）
- **Android SDK (API 35)**（`compileSdk = 35`、`minSdk = 29`）

### 単体テストの実行
```bash
./gradlew testDebugUnitTest
```

### リリース APK ビルド ＆ Lint 検証
```bash
./gradlew assembleRelease lintVitalRelease
```
未署名のリリース APK が `app/build/outputs/apk/release/app-release-unsigned.apk` に出力されます。実機へインストールする前に Android SDK Build-Tools の `apksigner` で署名してください。

---

## ライセンスおよび法的表記

- **ライセンス**: [Apache License, Version 2.0](./LICENSE) の下で公開されています。使用しているランタイムライブラリ（`AndroidX`、`Jetpack Compose`、`AndroidX Media3`、`Kotlinx`）もすべて Apache-2.0 ライセンスです。サードパーティ帰属表記の詳細は [NOTICE](./NOTICE) を参照してください。
- **独立したオープンソースプロジェクト**: BookCut Studio は Android デスクトップおよび Googlebook 向けに独自開発されたクリーンルーム実装のオープンソース動画編集アプリです。Blackmagic Design Pty. Ltd.、Apple Inc.、Avid Technology, Inc.、Adobe Inc.、その他のいかなるサードパーティ NLE ベンダーとも**提携・公認・スポンサー関係になく、派生ソフトウェアでもありません**。オープンフォーマットおよび業界標準交換フォーマット（`.fcpxml`、`CMX 3600 .edl`、`.aaf`、`.cube`、`.ograf`、`.srt`、`.vtt` 等）の入出力対応はユーザーのワークフロー互換性のために提供されています。詳細は [NOTICE](./NOTICE) を参照してください。
