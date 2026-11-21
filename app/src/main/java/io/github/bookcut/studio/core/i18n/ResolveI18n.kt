/**
 * Live Reactive English / Japanese (`日本語`) UI Localization Engine for BookCut Studio.
 *
 * Architectural Role:
 * - Provides Compose [LocalResolveUiLang] composition-local propagation so switching `Preferences > User > UI Settings > Language`
 *   between English and Japanese updates all 8 pages, top menus, panels, Inspector headers, and dialogs instantaneously
 *   without restarting the Activity or losing timeline/playback state.
 * - Exposes zero-allocation `@ReadOnlyComposable` helpers ([rStr] for explicit bilingual pairs and [rAuto] for dictionary-backed
 *   canonical NLE term lookup) alongside non-composable [ResolveI18n] translation functions.
 *
 * BookCut Studio リアルタイム日英UIローカライゼーション基盤
 *
 * アーキテクチャ上の役割:
 * - Compose の [LocalResolveUiLang] を介して言語設定をリアクティブに伝播し、「環境設定 > ユーザー > UI設定 > 言語」の切り替え時に
 *   アプリ再起動なしで全8ページ・上部メニュー・インスペクタ・モーダルの表示言語を即時更新します。
 * - 明示的な日英ペア指定用の [rStr] と、NLE専門用語辞書に基づく自動変換用の [rAuto] / [ResolveI18n] を提供します。
 */
package io.github.bookcut.studio.core.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Reactive UI language mode (`Preferences > User > UI Settings > Language`).
 * When set to [ResolveUiLang.EN] (the default `"English"`), all display strings use English UI labels.
 * When switched to `"日本語"` / `"日本語 (Japanese)"`, menus, page switchers, panels, Inspector sections,
 * Effects Library, Modals, and Deliver switch live to Japanese terminology without requiring a restart.
 *
 * リアクティブUI表示言語モード（英語 [EN] ／ 日本語 [JA]）。
 */
enum class ResolveUiLang {
    EN,
    JA;

    val isJa: Boolean
        get() = this == JA

    companion object {
        /**
         * Parses a persisted user preference string (e.g. `"English"`, `"日本語"`, `"ja-JP"`) into [ResolveUiLang].
         * 保存された環境設定の言語文字列から [ResolveUiLang] を解決します。
         */
        fun fromPreference(raw: String?): ResolveUiLang {
            if (raw.isNullOrBlank()) return EN
            val trimmed = raw.trim()
            return if (
                trimmed.startsWith("日本語") ||
                trimmed.equals("ja", ignoreCase = true) ||
                trimmed.startsWith("ja-", ignoreCase = true) ||
                trimmed.startsWith("ja_", ignoreCase = true) ||
                trimmed.contains("Japanese", ignoreCase = true)
            ) {
                JA
            } else {
                EN
            }
        }
    }
}

/**
 * Root Compose `CompositionLocal` holding the active [ResolveUiLang] for the entire Studio window tree.
 * スタジオ画面ツリー全体で現在アクティブな [ResolveUiLang] を共有する `CompositionLocal`。
 */
val LocalResolveUiLang = staticCompositionLocalOf { ResolveUiLang.EN }

/**
 * Returns [ja] when [LocalResolveUiLang] is Japanese, or [en] when English.
 * 現在のUI言語設定に応じて英語（[en]）または日本語（[ja]）の文字列を返します。
 */
@Composable
@ReadOnlyComposable
fun rStr(en: String, ja: String): String =
    if (LocalResolveUiLang.current.isJa) ja else en

/**
 * Automatically translates a canonical English Studio label [text] into Japanese via [ResolveI18n] when in `JA` mode.
 * `JA` モード時に標準英語UIラベル [text] を [ResolveI18n] の用語辞書で自動翻訳して返します。
 */
@Composable
@ReadOnlyComposable
fun rAuto(text: String): String =
    ResolveI18n.tr(text, LocalResolveUiLang.current.isJa)

/**
 * Non-composable NLE terminology translation dictionary and lookup utilities.
 * 非Composable領域からも呼び出し可能なNLE専門用語の日英翻訳辞書および検索ヘルパー。
 */
object ResolveI18n {

    fun isJapanese(uiLanguage: String?): Boolean =
        ResolveUiLang.fromPreference(uiLanguage).isJa

    fun tr(en: String, ja: String, isJa: Boolean): String =
        if (isJa) ja else en

    /**
     * Translates [text] using [EXACT_JA_MAP], preserving trailing `"..."` menu ellipses even when only the base phrase is registered.
     * 完全一致辞書 [EXACT_JA_MAP] を用いて翻訳し、末尾に `"..."` が付くメニュー項目もベース語句から自動補完します。
     */
    fun tr(text: String, isJa: Boolean): String {
        if (!isJa || text.isEmpty()) return text
        EXACT_JA_MAP[text]?.let { return it }
        // Handle trailing ellipsis "..." cleanly if base phrase is registered / 末尾の三点リーダー「...」を透過補完
        if (text.endsWith("...")) {
            val stem = text.removeSuffix("...")
            EXACT_JA_MAP[stem]?.let { return "$it..." }
        }
        return text
    }

    /**
     * Canonical English-to-Japanese Studio NLE terminology map covering pages, menus, tools, Inspector, and Deliver.
     * 全8ページ・トップメニュー・編集ツール・インスペクタ・デリバーを網羅する標準日英対訳マップ。
     */
    private val EXACT_JA_MAP: Map<String, String> = buildMap {
        // 8 Bottom Pages / 下部8ページスイッチャー
        put("Media", "メディア")
        put("Photo", "フォト")
        put("Cut", "カット")
        put("Edit", "エディット")
        put("VFX", "VFX")
        put("Color", "カラー")
        put("Audio", "オーディオ")
        put("Deliver", "デリバー")

        // Top Menu Titles / 上部メニューバー項目
        put("BookCut Studio", "BookCut Studio")
        put("File", "ファイル")
        put("Trim", "トリム")
        put("Timeline", "タイムライン")
        put("Clip", "クリップ")
        put("Mark", "マーク")
        put("View", "表示")
        put("Playback", "再生")
        put("Workspace", "ワークスペース")
        put("Help", "ヘルプ")

        // BookCut Studio Application Menu / アプリケーションメニュー
        put("About BookCut Studio", "BookCut Studio について")
        put("Preferences...", "環境設定...")
        put("Preferences", "環境設定")
        put("Keyboard Customization...", "キーボードのカスタマイズ...")
        put("Keyboard Customization", "キーボードのカスタマイズ")
        put("Extras Download Manager...", "追加機能ダウンロードマネージャー...")
        put("Extras Download Manager", "追加機能ダウンロードマネージャー")
        put("Quit BookCut Studio", "BookCut Studio を終了")

        // File Menu / ファイルメニュー
        put("New Project", "新規プロジェクト")
        put("New Folder...", "新規フォルダー...")
        put("New Timeline...", "新規タイムライン...")
        put("New Bin", "新規ビン")
        put("New Photo Album...", "新規フォトアルバム...")
        put("Save Project", "プロジェクトを保存")
        put("Save Project As...", "別名でプロジェクトを保存...")
        put("Project Manager...", "プロジェクトマネージャー...")
        put("Project Manager", "プロジェクトマネージャー")
        put("Project Settings...", "プロジェクト設定...")
        put("Project Settings", "プロジェクト設定")
        put("Import", "読み込み")
        put("Export", "書き出し")
        put("Media...", "メディア...")
        put("Timeline...", "タイムライン...")
        put("Timeline... (.fcpxml/.edl/.aaf/.drt)", "タイムライン... (.fcpxml/.edl/.aaf/.drt)")
        put("XML / AAF / EDL...", "XML / AAF / EDL...")
        put("Subtitle...", "字幕...")
        put("Subtitle... (.srt/.vtt)", "字幕... (.srt/.vtt)")
        put("Bin...", "ビン...")
        put("Bin... (.drb)", "ビン... (.drb)")
        put("Project...", "プロジェクト...")
        put("Project... (.drp)", "プロジェクト... (.drp)")
        put("Project Archive...", "プロジェクトアーカイブ...")
        put("Project Archive... (.dra)", "プロジェクトアーカイブ... (.dra)")
        put("Metadata to Media Pool... (.csv/.ale)", "メディアプールへメタデータを読み込み... (.csv/.ale)")
        put("Compatible .drt Timeline (.drt)", "互換 .drt タイムライン (.drt)")
        put("Final Cut Pro XML (.fcpxml)", "Final Cut Pro XML (.fcpxml)")
        put("CMX 3600 EDL (.edl)", "CMX 3600 EDL (.edl)")
        put("Avid AAF (.aaf)", "Avid AAF (.aaf)")
        put("Current Frame as Still", "現在のフレームをスチルとして書き出し")
        put("Subtitle (.srt)", "字幕 (.srt)")
        put("Subtitle (.vtt)", "字幕 (.vtt)")
        put("Metadata from Media Pool (.csv)", "メディアプールからメタデータを書き出し (.csv)")
        put("Metadata from Media Pool (.ale)", "メディアプールからメタデータを書き出し (.ale)")
        put("Timeline Markers to EDL...", "タイムラインマーカーをEDLへ書き出し...")
        put("Timeline Markers to CSV...", "タイムラインマーカーをCSVへ書き出し...")
        put("Edit Index to CSV...", "エディットインデックスをCSVへ書き出し...")
        put("Template Bundle (.drfx / .ograf / .lottie)...", "テンプレートバンドル (.drfx / .ograf / .lottie)...")
        put("Quick Export...", "クイックエクスポート...")
        put("Quick Export", "クイックエクスポート")
        put("Media Management...", "メディア管理...")
        put("Setup AI Assistants...", "AIアシスタントのセットアップ...")
        put("Setup AI Assistants", "AIアシスタントのセットアップ")

        // Edit / Trim / Timeline / Clip / Mark / View / Playback / Workspace / Help common items / 編集・再生・表示コマンド
        put("Undo", "取り消し")
        put("Redo", "やり直し")
        put("History", "履歴")
        put("Cut", "カット")
        put("Copy", "コピー")
        put("Paste", "ペースト")
        put("Paste Insert", "挿入ペースト")
        put("Paste Attributes...", "属性をペースト...")
        put("Paste Attributes", "属性をペースト")
        put("Delete Selected", "選択項目を削除")
        put("Ripple Delete", "リップル削除")
        put("Delete Gaps", "ギャップを削除")
        put("Select All", "すべて選択")
        put("Deselect All", "選択をすべて解除")
        put("Insert", "インサート")
        put("Overwrite", "上書き")
        put("Replace", "置き換え")
        put("Fit to Fill", "フィット・トゥ・フィル")
        put("Place on Top", "上のトラックに配置")
        put("Ripple Overwrite", "リップル上書き")
        put("Append at End", "末尾に追加")
        put("Selection Mode", "選択モード")
        put("Trim Edit Mode", "トリム編集モード")
        put("Dynamic Trim Mode", "ダイナミックトリムモード")
        put("Blade Edit Mode", "ブレード編集モード")
        put("Snapping", "スナップ")
        put("Linked Selection", "リンク選択")
        put("Position Lock", "位置ロック")
        put("Split Clip", "クリップを分割")
        put("Join Clip", "クリップを結合")
        put("Trim Start", "先頭をトリム")
        put("Trim End", "末尾をトリム")
        put("Ripple Start to Playhead", "再生ヘッドまで先頭をリップルトリム")
        put("Ripple End to Playhead", "再生ヘッドまで末尾をリップルトリム")
        put("AI Tools", "AIツール")
        put("Create Subtitles from Audio...", "オーディオから字幕を作成...")
        put("Create Subtitles from Audio", "オーディオから字幕を作成")
        put("Audio Transcription", "オーディオ文字起こし")
        put("Transcribe Audio", "オーディオを文字起こし")
        put("Clear Audio Transcription", "オーディオ文字起こしを消去")
        put("Scene Cut Detection...", "シーンカット検出...")
        put("Detect Scene Cuts", "シーンカット検出")
        put("Change Clip Speed...", "クリップの速度を変更...")
        put("Change Clip Speed", "クリップの速度を変更")
        put("Change Clip Duration...", "クリップの長さを変更...")
        put("Change Clip Duration", "クリップの長さを変更")
        put("Freeze Frame", "フリーズフレーム")
        put("New Compound Clip...", "新規複合クリップ...")
        put("New Compound Clip", "新規複合クリップ")
        put("Decompose in Place", "現在の位置で分解")
        put("Open in Timeline", "タイムラインで開く")
        put("New Multicam Clip...", "新規マルチカムクリップ...")
        put("New Multicam Clip", "新規マルチカムクリップ")
        put("Create New Multicam Clip...", "新規マルチカムクリップを作成...")
        put("Multicam", "マルチカム")
        put("Multicam Editing", "マルチカム編集")
        put("Multicam Cut", "マルチカムカット")
        put("Multicam Switch", "マルチカム切り替え")
        put("Flatten Multicam Clip", "マルチカムクリップをフラット化")
        put("Video and Audio", "ビデオとオーディオ")
        put("Video Only", "ビデオのみ")
        put("Audio Only", "オーディオのみ")
        put("Previous Angle", "前のアングル")
        put("Next Angle", "次のアングル")
        put("Sync Bin", "同期ビン")
        put("Auto Sync Audio", "オーディオを自動同期")
        put("Auto Sync Audio...", "オーディオを自動同期...")
        put("Based on Timecode", "タイムコードに基づく")
        put("Based on Timecode and Append Tracks", "タイムコードに基づきトラックを追加")
        put("Based on Waveform", "波形に基づく")
        put("Based on Waveform and Append Tracks", "波形に基づきトラックを追加")
        put("Detect clips from same camera", "同じカメラのクリップを検出")
        put("New VFX Clip...", "新規VFXクリップ...")
        put("New VFX Clip", "新規VFXクリップ")
        put("Audio Operations", "オーディオ操作")
        put("Trim Audio Levels", "オーディオレベルをトリム")
        put("Increase by 1 dB", "1 dB上げる")
        put("Decrease by 1 dB", "1 dB下げる")
        put("Increase by 3 dB", "3 dB上げる")
        put("Decrease by 3 dB", "3 dB下げる")
        put("Ripple Delete Silence...", "無音部分をリップル削除...")
        put("Ripple Delete Silence", "無音部分をリップル削除")
        put("Normalize Audio Levels...", "オーディオレベルをノーマライズ...")
        put("Normalize Audio Levels", "オーディオレベルをノーマライズ")
        put("Clip Attributes...", "クリップ属性...")
        put("Clip Attributes", "クリップ属性")
        put("Clip Color", "クリップカラー")
        put("Mark In", "イン点をマーク")
        put("Mark Out", "アウト点をマーク")
        put("Clear In and Out", "イン点とアウト点を消去")
        put("Add Marker", "マーカーを追加")
        put("Modify Marker...", "マーカーを変更...")
        put("Play / Stop", "再生 / 停止")
        put("Loop", "ループ")
        put("Fast Review", "ファストレビュー")
        put("Timeline Playback Resolution", "タイムライン再生解像度")
        put("Proxy Handling", "プロキシの処理")
        put("Prefer Proxies", "プロキシを優先")
        put("Prefer Camera Originals", "カメラオリジナルを優先")
        put("Disable All Proxies", "すべてのプロキシを無効化")
        put("Use Optimized Media if Available", "最適化メディアがあれば使用")
        put("Render Cache", "レンダーキャッシュ")
        put("Console", "コンソール")
        put("Scripts", "スクリプト")
        put("Motion Graphics Workshop...", "モーショングラフィックス・ワークショップ...")
        put("Motion Graphics Workshop", "モーショングラフィックス・ワークショップ")
        put("Template & Package Manager...", "テンプレート＆パッケージマネージャー...")
        put("Template & Package Manager", "テンプレート＆パッケージマネージャー")
        put("Data Burn-In...", "データ焼き付け...")
        put("Timecode Window", "タイムコードウィンドウ")
        put("Video Scopes", "ビデオスコープ")
        put("Reset UI Layout", "UIレイアウトをリセット")

        // Panels, Inspector, Toolbox & Deliver / パネル・インスペクタ・エフェクト・デリバー設定
        put("Media Pool", "メディアプール")
        put("Effects", "エフェクト")
        put("Effects Library", "エフェクトライブラリ")
        put("Edit Index", "エディットインデックス")
        put("Index", "インデックス")
        put("Sound Library", "サウンドライブラリ")
        put("Mixer", "ミキサー")
        put("Metadata", "メタデータ")
        put("Inspector", "インスペクタ")
        put("Power Bins", "パワービン")
        put("Smart Bins", "スマートビン")
        put("Master", "マスター")
        put("Video", "ビデオ")
        put("Audio", "オーディオ")
        put("Transition", "トランジション")
        put("Image", "イメージ")
        put("Titles", "タイトル")
        put("Generators", "ジェネレーター")
        put("Video Transitions", "ビデオトランジション")
        put("Audio Transitions", "オーディオトランジション")
        put("Open FX", "オープンFX")
        put("Studio FX", "スタジオFX")
        put("Studio FX Color", "スタジオFX カラー")
        put("Studio FX Film & Light", "スタジオFX フィルム＆ライト")
        put("Studio FX Blur", "スタジオFX ブラー")
        put("Audio FX", "オーディオFX")
        put("VFX Composition", "VFXコンポジション")
        put("VFX Overlay", "VFXオーバーレイ")
        put("Bypass Color and VFX", "カラーとVFXをバイパス")
        put("Viewer Overlay", "ビューアオーバーレイ")
        put("Crop", "クロップ")
        put("Power Window", "パワーウィンドウ")
        put("Qualifier", "クオリファイア")
        put("Annotations", "注釈")
        put("AI Object Mask", "AIオブジェクトマスク")
        put("Gallery", "ギャラリー")
        put("Gallery Grade", "ギャラリーグレード")
        put("Gallery Grade 1", "ギャラリーグレード 1")
        put("Stills 1", "スチル 1")
        put("LUTs", "LUT")
        put("Lightbox", "ライトボックス")
        put("Lightbox View", "ライトボックス表示")
        put("Cloud Library", "クラウドライブラリ")
        put("Template Workshop", "テンプレートワークショップ")
        put("Template Workshop Custom", "テンプレートワークショップ（カスタム）")
        put("Studio Workshop Custom", "スタジオワークショップ（カスタム）")
        put("Media Storage", "メディアストレージ")
        put("Nodes", "ノード")
        put("Spline", "スプライン")
        put("Keyframes", "キーフレーム")
        put("Clips", "クリップ")
        put("Photo Album", "フォトアルバム")
        put("Favorites", "お気に入り")
        put("All", "すべて")
        put("Adjustment Clip", "調整クリップ")
        put("Text+", "テキスト+")
        put("Text", "テキスト")
        put("Transform", "変形")
        put("Cropping", "クロップ")
        put("Dynamic Zoom", "ダイナミックズーム")
        put("Composite", "合成")
        put("Speed Change", "速度変更")
        put("Stabilization", "スタビライズ")
        put("Lens Correction", "レンズ補正")
        put("Volume and Pan", "ボリュームとパン")
        put("Voice Isolation", "ボイスアイソレーション")
        put("Dialogue Leveler", "ダイアログレベラー")
        put("Equalizer", "イコライザー")
        put("Scheduled Actions", "スケジュールアクション")
        put("Inspector Presets", "インスペクタプリセット")
        put("Save Preset...", "プリセットを保存...")
        put("Delete Preset", "プリセットを削除")
        put("Swap", "入れ替え")
        put("Shading", "シェーディング")
        put("Layout", "レイアウト")
        put("Render Settings", "レンダー設定")
        put("Render Queue", "レンダーキュー")
        put("Add to Render Queue", "レンダーキューに追加")
        put("Render All", "すべてレンダー")
        put("Chapters from Markers", "マーカーからチャプターを作成")
        put("Copy YouTube Chapters", "YouTubeチャプターをコピー")
        put("Advanced Settings", "詳細設定")
        put("Subtitle Settings", "字幕設定")
        put("Export Subtitle", "字幕を書き出し")
        put("Burn into video", "映像に焼き込み")
        put("As separate SRT file", "別ファイルとして書き出し (.srt)")
        put("Embedded captions", "埋め込みキャプション (MP4 + .srt)")
        put("Live Save", "ライブ保存")
        put("Edited", "編集済み")
        put("System", "システム")
        put("User", "ユーザー")
        put("General", "一般")
        put("UI Settings", "UI設定")
        put("Project Save and Load", "プロジェクトの保存と読み込み")
        put("External scripting using", "外部スクリプトの使用")
        put("Master Settings", "マスター設定")
        put("Save Current Settings as Default Preset", "現在の設定をデフォルトプリセットとして保存")

        // Help Menu / ヘルプメニュー
        put("BookCut Studio User Guide", "BookCut Studio ユーザーガイド")
        put("Keyboard Shortcuts Reference", "キーボードショートカット一覧")
        put("Welcome Tour", "ウェルカムツアー")
        put("System & GPU/Codec Diagnostics", "システム＆GPU/コーデック診断")
    }
}
