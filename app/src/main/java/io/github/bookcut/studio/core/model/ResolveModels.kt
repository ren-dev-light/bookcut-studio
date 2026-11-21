/**
 * Core Workspace, Preferences, Project Settings, Media Pool, and Timecode Models for BookCut Studio.
 *
 * Architectural Role:
 * - Defines global 8-page workspace navigation ([ResolvePage]) and 3-domain independent Undo/Redo partitioning ([UndoStackDomain]).
 * - Models system/user preferences, color-managed [ProjectSettings], Media Pool items/bins/smart-bins, camera card [CloneJob] specs,
 *   and the root serializable [ResolveProject] container (`.drp` / `.dra` persistence).
 * - Provides deterministic SMPTE drop/non-drop [TimecodeUtils] shorthand parsing and Cut/Edit [SourceTapeHelper] frame resolution.
 *
 * BookCut Studio コアモデル（ワークスペース・環境設定・プロジェクト設定・メディアプール・タイムコード）
 *
 * アーキテクチャ上の役割:
 * - 8ページのワークスペース構成（[ResolvePage]）および3系統の独立Undo/Redoドメイン（[UndoStackDomain]）を定義します。
 * - システム／ユーザー環境設定、カラーマネジメント対応のプロジェクト設定（[ProjectSettings]）、メディアプール項目・ビン・スマートビン、
 *   カメラカード複製ジョブ（[CloneJob]）、およびプロジェクト全体のルート永続化モデル（[ResolveProject]）を保持します。
 * - SMPTEドロップ／ノンドロップフレーム対応のタイムコード変換（[TimecodeUtils]）とソーステープ解決（[SourceTapeHelper]）を提供します。
 */
package io.github.bookcut.studio.core.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

// ============================================================================
// WORKSPACE PAGES, UNDO DOMAINS & GLOBAL PREFERENCES
// ワークスペースページ・Undoドメイン・グローバル環境設定
// ============================================================================

/**
 * 8-page workspace order in BookCut Studio.
 * BookCut Studio の下部ページスイッチャーに並ぶ8ページの定義。
 */
@Serializable
enum class ResolvePage(val displayName: String, val scriptId: String) {
    MEDIA("Media", "media"),
    PHOTO("Photo", "photo"),
    CUT("Cut", "cut"),
    EDIT("Edit", "edit"),
    FUSION("VFX", "fusion"),
    COLOR("Color", "color"),
    FAIRLIGHT("Audio", "fairlight"),
    DELIVER("Deliver", "deliver");

    /**
     * BookCut Studio maintains 3 independent Undo/Redo stacks per project:
     * 1) Media + Cut + Edit + Audio + Deliver ([UndoStackDomain.TIMELINE_EDITORIAL])
     * 2) VFX node compositing ([UndoStackDomain.FUSION_COMPOSITING])
     * 3) Color + Photo grading ([UndoStackDomain.COLOR_AND_PHOTO])
     *
     * プロジェクトごとに3つの独立したUndo/Redo履歴スタックを管理します:
     * 1) メディア・カット・エディット・オーディオ・デリバー編集系
     * 2) VFXノード合成系
     * 3) カラー・フォトグレーディング系
     */
    val undoDomain: UndoStackDomain
        get() = when (this) {
            MEDIA, CUT, EDIT, FAIRLIGHT, DELIVER -> UndoStackDomain.TIMELINE_EDITORIAL
            FUSION -> UndoStackDomain.FUSION_COMPOSITING
            COLOR, PHOTO -> UndoStackDomain.COLOR_AND_PHOTO
        }
}

/**
 * Independent Undo/Redo history domains preventing cross-page accidental undo of grades or node graphs.
 * ページを跨いだ誤操作を防ぐための独立Undo/Redo履歴ドメイン。
 */
@Serializable
enum class UndoStackDomain {
    TIMELINE_EDITORIAL,
    FUSION_COMPOSITING,
    COLOR_AND_PHOTO
}

/**
 * Project Manager database storage tab categories.
 * プロジェクトマネージャーのデータベース保存先タブ種別。
 */
@Serializable
enum class ProjectDatabaseTab(val label: String) {
    LOCAL("Local"),
    NETWORK("Network"),
    CLOUD("Cloud")
}

/**
 * Project-wide color science pipeline mode (Scene-Referred YRGB, Color Managed, or ACES).
 * プロジェクト全体のカラーサイエンス処理パイプラインモード。
 */
@Serializable
enum class ColorScienceMode(val displayName: String, val scriptId: String) {
    DAVINCI_YRGB("Scene-Referred YRGB", "davinciYRGB"),
    DAVINCI_YRGB_COLOR_MANAGED("Studio YRGB Color Managed", "davinciYRGBColorManagedv2"),
    ACES_CC("ACEScc", "acescc"),
    ACES_CCT("ACEScct", "acescct")
}

/**
 * Spatial framing behavior when source clip aspect ratio differs from timeline/output resolution.
 * ソース素材とタイムライン／出力解像度のアスペクト比が異なる際のスケーリング方式。
 */
@Serializable
enum class InputScalingPreset(val displayName: String, val scriptId: String) {
    SCALE_ENTIRE_IMAGE_TO_FIT("Scale entire image to fit", "scaleToFit"),
    SCALE_FULL_FRAME_WITH_CROP("Scale full frame with crop", "scaleToCrop"),
    CENTER_CROP_NO_RESIZING("Center crop with no resizing", "centerCrop"),
    STRETCH_FRAME_TO_ALL_CORNERS("Stretch frame to all corners", "stretch")
}

/**
 * Playback proxy media resolution preference (`Playback > Proxy Handling`).
 * 再生時のプロキシメディア優先モード設定。
 */
@Serializable
enum class ProxyHandlingMode(val displayName: String) {
    PREFER_PROXIES("Prefer Proxies"),
    PREFER_CAMERA_ORIGINALS("Prefer Camera Originals"),
    DISABLE_ALL_PROXIES("Disable All Proxies");

    companion object {
        fun fromLabel(label: String): ProxyHandlingMode = when {
            label.contains("Disable", ignoreCase = true) -> DISABLE_ALL_PROXIES
            label.contains("Original", ignoreCase = true) -> PREFER_CAMERA_ORIGINALS
            else -> PREFER_PROXIES
        }
    }
}

/**
 * Real-time viewer raster downscale factor (`Full`, `Half`, `Quarter`) for smooth high-FPS playback.
 * リアルタイム再生負荷を軽減するためのビューア解像度スケール（フル／1/2／1/4）。
 */
@Serializable
enum class TimelinePlaybackResolution(val displayName: String, val scaleFactor: Float) {
    FULL("Full", 1.0f),
    HALF("Half", 0.5f),
    QUARTER("Quarter", 0.25f);

    companion object {
        fun fromLabel(label: String): TimelinePlaybackResolution = when {
            label.equals("Quarter", ignoreCase = true) -> QUARTER
            label.equals("Half", ignoreCase = true) -> HALF
            else -> FULL
        }
    }
}

/**
 * Overlay metadata burn-in configuration rendered onto viewers and Deliver exports (`Workspace > Data Burn-In`).
 * ビューア表示およびデリバー書き出し映像に焼き込むタイムコード・クリップ名等のオーバーレイ設定。
 */
@Serializable
data class DataBurnInConfig(
    val recordTimecode: Boolean = false,
    val sourceTimecode: Boolean = false,
    val recordFrameNumber: Boolean = false,
    val sourceFrameNumber: Boolean = false,
    val clipName: Boolean = false,
    val sourceClipName: Boolean = false,
    val reelName: Boolean = false,
    val customText1: String = "",
    val customText2: String = "",
    val fontSizePt: Int = 28,
    val opacity: Float = 0.75f,
    val positionX: Float = 0.50f,
    val positionY: Float = 0.92f,
    val textColorHex: Long = 0xFFFFFFFF,
    val backgroundColorHex: Long = 0xFF000000
) {
    val hasAnyEnabled: Boolean
        get() = recordTimecode || sourceTimecode || recordFrameNumber || sourceFrameNumber ||
            clipName || sourceClipName || reelName || customText1.isNotBlank() || customText2.isNotBlank()
}

/**
 * Hardware, memory, scratch disk, and local MCP/scripting server settings (`Preferences > System`).
 * ハードウェア支援、メモリ上限、スクラッチ保存先、外部スクリプト／MCPサーバー設定（システム環境設定）。
 */
@Serializable
data class SystemPreferencesState(
    val maxRamPercent: Int = 70,
    val fusionRamPercent: Int = 50,
    val gpuProcessingMode: String = "Auto", // Auto, Metal / Vulkan, OpenCL
    val useNeuralEngine: Boolean = true,
    val decodeH264H265Hardware: Boolean = true,
    val use10BitPrecisionViewers: Boolean = true,
    val monitorDimLevelDb: Float = -20f,
    val smartCacheIdleTimeoutSec: Int = 5,
    val primaryScratchLocation: String = "/storage/emulated/0/Movies/BookCut Studio Media",
    val proxyGenerationLocation: String = "Ask When Creating",
    // Preferences > System > General / システム全般（外部スクリプト・MCPポート）
    val externalScriptingMode: String = "Local", // None, Local, Network
    val automaticScriptedActions: String = "Allow safe", // Allow safe, Allow all
    val mcpServerPort: Int = 11440
)

/**
 * UI localization, Live Save, backup cadence, and default duration settings (`Preferences > User`).
 * UI表示言語、ライブ保存、自動バックアップ間隔、標準デュレーション等を保持するユーザー環境設定。
 */
@Serializable
data class UserPreferencesState(
    val uiLanguage: String = "English",
    val useGrayBackgroundInViewers: Boolean = false,
    val showFocusIndicators: Boolean = true,
    val liveSaveEnabled: Boolean = false,
    val projectBackupsEnabled: Boolean = true,
    val projectBackupIntervalMin: Int = 10,
    val timelineBackupsEnabled: Boolean = true,
    val standardGeneratorDurationSec: Float = 5f,
    val standardTransitionDurationSec: Float = 1f,
    val standardStillDurationSec: Float = 5f,
    val defaultHandlesLengthSec: Float = 1f,
    val defaultFastNudgeFrames: Int = 5,
    val actionSafeAreaPercent: Float = 93f,
    val titleSafeAreaPercent: Float = 90f,
    val alignAudioEditsToFrameBoundaries: Boolean = false,
    val includeMixerEventsInUndo: Boolean = true,
    val performanceMode: String = "Auto",
    val defaultProjectSettingsPreset: ProjectSettings? = null,
    val savedProjectSettingsPresets: Map<String, ProjectSettings> = emptyMap()
)

/**
 * Per-project master timeline resolution, frame-rate, color management, loudness, and cache settings.
 * Mastering/timeline resolution supports up to Ultra HD (3840x2160) 60fps.
 * `timelineFrameRate` locks permanently once the first timeline/clip is created.
 *
 * プロジェクト単位のマスター解像度・フレームレート・カラーマネジメント・ラウドネス基準・キャッシュ設定。
 * 最大 Ultra HD (3840x2160) 60fps に対応し、最初のタイムライン／クリップ作成後は `timelineFrameRate` が固定されます。
 */
@Serializable
data class ProjectSettings(
    val timelineResolutionWidth: Int = 1920,
    val timelineResolutionHeight: Int = 1080,
    val timelinePixelAspectRatio: String = "Square",
    val timelineFrameRate: Double = 24.0,
    val isTimelineFrameRateLocked: Boolean = false,
    val playbackFrameRate: Double = 24.0,
    val dropFrameTimecode: Boolean = false,
    val enableInterlaceProcessing: Boolean = false,
    val alignClipsToFrameBoundaries: Boolean = true,
    val colorScienceMode: ColorScienceMode = ColorScienceMode.DAVINCI_YRGB,
    val useSeparateColorSpaceAndGamma: Boolean = true,
    val colorProcessingMode: String = "SDR",
    val acesVersion: String = "ACES 1.3",
    val timelineColorSpace: String = "Rec.709 (Scene)",
    val timelineGamma: String = "Gamma 2.4",
    val outputColorSpace: String = "Rec.709 (Scene)",
    val lut3dInterpolation: String = "Tetrahedral", // Trilinear, Tetrahedral
    val makeBroadcastSafe: Boolean = false,
    val broadcastSafeLevel: String = "0 - 100",
    val resizeFilter: String = "Sharper",
    val deinterlaceQuality: String = "Normal",
    val retimeProcess: String = "Nearest", // Nearest, Frame Blend, Optical Flow
    val motionEstimationMode: String = "Standard Better",
    val inputMismatchBehavior: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
    val outputMismatchBehavior: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
    val projectMediaLocation: String = "/storage/emulated/0/Movies/BookCut Studio Media",
    val workingLuminanceNits: Int = 100,
    val audioSampleRateHz: Int = 48000,
    val targetLoudnessLufs: Double = -14.0, // BS.1770-4 / YouTube -14 or EBU R128 -23
    val loudnessScaleName: String = "BS.1770-4",
    val renderCacheMode: String = "Smart",
    val renderCacheFormat: String = "DNxHR HQX",
    val proxyMediaMode: String = "Prefer Proxies",
    val proxyMediaResolution: String = "Choose automatically",
    val proxyMediaFormat: String = "H.264",
    val optimizedMediaResolution: String = "Choose automatically",
    val optimizedMediaFormat: String = "DNxHR HQX",
    val proxyGenerationLocationPath: String = "",
    val cacheFilesLocationPath: String = "",
    val galleryStillsLocationPath: String = "",
    val rawProfile: String = "Camera RAW",
    val rawDecodeQuality: String = "Full Res.",
    val rawColorScience: String = "Gen 5",
    val subtitleMaxCharsPerLine: Int = 42,
    val subtitleCharsPerSecond: Int = 15,
    val pathMappings: Map<String, String> = emptyMap(),
    val dataBurnInTimecode: Boolean = false,
    val dataBurnInClipName: Boolean = false,
    val dataBurnInConfig: DataBurnInConfig = DataBurnInConfig(),
    val printerLightStep: Float = 1.0f,
    val inputColorSpace: String = "Rec.709 (Scene)"
) {
    val proxyHandlingModeEnum: ProxyHandlingMode
        get() = ProxyHandlingMode.fromLabel(proxyMediaMode)

    /**
     * Auto vertical workspace layout adaptation when timeline Width < Height.
     * 縦型動画（幅 < 高さ）のタイムラインであるかを判定し、UIレイアウト自動最適化に使用します。
     */
    val isVerticalAspect: Boolean
        get() = timelineResolutionWidth < timelineResolutionHeight

    /**
     * Clamps resolution and frame rate within supported UHD (3840x2160 / 2160x3840) and 16..60 fps bounds.
     * 解像度とフレームレートをサポート上限（UHD・16〜60fps）の安全な範囲にクランプします。
     */
    fun clampedForFreeEdition(): ProjectSettings {
        val maxDimW = if (isVerticalAspect) 2160 else 3840
        val maxDimH = if (isVerticalAspect) 3840 else 2160
        val safeFps = (timelineFrameRate.takeIf { it.isFinite() } ?: 24.0).coerceIn(16.0, 60.0)
        return copy(
            timelineResolutionWidth = timelineResolutionWidth.coerceIn(256, maxDimW),
            timelineResolutionHeight = timelineResolutionHeight.coerceIn(256, maxDimH),
            timelineFrameRate = safeFps
        )
    }
}

// ============================================================================
// PAGE 1: MEDIA POOL, BINS, SMART BINS, CLONE TOOL & MARKERS
// ページ1: メディアプール・ビン・スマートビン・クローンツール・マーカー
// ============================================================================

/**
 * Asset classification for items stored in the Media Pool or Power Bins.
 * メディアプールおよびパワービンに格納されるアセット種別。
 */
@Serializable
enum class MediaItemType(val label: String) {
    VIDEO("Video + Audio"),
    VIDEO_ONLY("Video"),
    AUDIO("Audio"),
    STILL_IMAGE("Still"),
    RAW_PHOTO("RAW Still"),
    TIMELINE("Timeline"),
    PHOTO_ALBUM("Photo Album"),
    COMPOUND_CLIP("Compound Clip"),
    MULTICAM_CLIP("Multicam Clip"),
    SUBCLIP("Subclip"),
    GENERATOR("Generator"),
    TITLE("Title"),
    OGRAF("OGraf Graphic"),
    LOTTIE("Lottie Vector")
}

/**
 * Single camera angle entry inside a [MediaItemType.MULTICAM_CLIP] container.
 * マルチカムクリップ内の各カメラアングル定義と同期オフセット。
 */
@Serializable
data class MulticamAngle(
    val angleIndex: Int,
    val mediaItemId: String,
    val angleName: String,
    val syncOffsetFrames: Long = 0L,
    val timelineStartOffsetFrames: Long = 0L
)

/**
 * Metadata predicate evaluated dynamically by a [SmartBinDefinition].
 * スマートビンの動的フィルタリングで評価される単一条件ルール。
 */
@Serializable
data class SmartBinRule(
    val category: String = "Media Pool Properties",
    val field: String = "Clip Name",
    val operator: String = "contains", // contains, is, is not, starts with, >, <
    val value: String = ""
)

/**
 * Saved rule-based Smart Bin query (`matchAll = true` for AND, `false` for OR).
 * ルールベースでメディアを自動抽出するスマートビン定義（AND／OR条件対応）。
 */
@Serializable
data class SmartBinDefinition(
    val id: String,
    val name: String,
    val matchAll: Boolean = true,
    val rules: List<SmartBinRule> = listOf(SmartBinRule())
)

/**
 * Normalized freehand grease-pencil stroke drawn over a viewer frame and attached to a [MarkerModel].
 * ビューア上にフリーハンド描画され、マーカーに紐付けられる正規化座標ストローク。
 */
@Serializable
data class ViewerAnnotationStroke(
    val colorHex: Long = 0xFFEE5340,
    val strokeWidth: Float = 3f,
    val pointsNormalized: List<CurveControlPoint> = emptyList()
)

/**
 * Cryptographic / fast hash verification algorithms supported by the Media Page Clone Tool.
 * メディアページのクローンツールで使用可能なチェックサム検証アルゴリズム。
 */
@Serializable
enum class CloneChecksumType(val label: String) {
    NONE("None (Size Only)"),
    CRC32("CRC32"),
    MD5("MD5"),
    SHA1("SHA-1"),
    SHA256("SHA-256"),
    SHA512("SHA-512"),
    XXHASH64("XXHash64")
}

/**
 * Camera card backup & checksum verification job in the Media Page Clone panel.
 * カメラカード素材のバックアップコピーとハッシュ検証状態を保持するクローンジョブ。
 */
@Serializable
data class CloneJob(
    val id: String,
    val sourcePath: String,
    val destinationPath: String,
    val checksumType: CloneChecksumType = CloneChecksumType.MD5,
    val status: String = "Ready", // Ready, Cloning, Complete, Failed
    val progressPercent: Float = 0f,
    val computedHash: String = ""
)

/**
 * Frame-accurate timeline or source clip marker supporting duration spans, notes, keywords, and annotations.
 * タイムラインまたはソースクリップに付与されるマーカー（デュレーション範囲・メモ・キーワード・手描き注釈対応）。
 */
@Serializable
data class MarkerModel(
    val frameId: Long,
    val color: String = "Blue",
    val name: String = "Marker 1",
    val note: String = "",
    val durationFrames: Long = 1L,
    val keywords: List<String> = emptyList(),
    val annotations: List<ViewerAnnotationStroke> = emptyList(),
    val customData: String = ""
)

/**
 * Camera EXIF metadata extracted for still and RAW photos on the Media and Photo pages.
 * 静止画およびRAW写真から抽出されたカメラ撮影EXIFメタデータ。
 */
@Serializable
data class ExifPhotoMetadata(
    val cameraMakeModel: String = "Generic Full-Frame Camera",
    val lensModel: String = "24-70mm f/2.8",
    val iso: Int = 400,
    val shutterSpeed: String = "1/125s",
    val aperture: String = "f/2.8",
    val whiteBalanceKelvin: Int = 5600,
    val focalLengthMm: Int = 35
)

/**
 * Master Media Pool asset record representing imported video/audio/still media, timelines, albums,
 * subclips, proxies, synced audio, RCM input color tags, transcriptions, or motion graphics templates.
 * Photo grades & versions bind directly to the source still in the Media Pool.
 *
 * メディアプール内のマスターアセット項目。
 * 動画・音声・静止画・タイムライン・フォトアルバム・サブクリップ・プロキシ・同期音声・入力カラースペース・
 * 文字起こしデータ・テンプレート属性を一元保持します（写真のグレードとバージョンもソース素材に直接紐付きます）。
 */
@Serializable
data class MediaPoolItem(
    val id: String,
    val binId: String = "master",
    val name: String,
    val filePathOrUri: String = "",
    val type: MediaItemType,
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Double = 24.0,
    val nativeFps: Double = 0.0,
    val durationFrames: Long = 120L,
    val startTc: String = "01:00:00:00",
    val videoCodec: String = "H.264 High L4.0",
    val audioCodec: String = "AAC",
    val audioChannels: Int = 2,
    val audioSampleRate: Int = 48000,
    val bitDepth: Int = 8,
    val clipColor: String = "",
    val flags: List<String> = emptyList(),
    val markers: List<MarkerModel> = emptyList(),
    val markInFrame: Long? = null,
    val markOutFrame: Long? = null,
    val posterFrame: Long? = null,
    val reelName: String = "",
    val keywords: List<String> = emptyList(),
    val isFavorite: Boolean = false,
    val proceduralPatternId: String = "", // Non-empty ONLY for synthetic built-in demo/generator items / 内蔵テストパターン識別子
    // Photo Source-Bound Attributes / フォトページ用ソース紐付け属性
    val exif: ExifPhotoMetadata = ExifPhotoMetadata(),
    val photoRatingStars: Int = 0, // 0..5
    val photoCullState: PhotoCullState = PhotoCullState.NEUTRAL,
    val activePhotoVersionIndex: Int = 0,
    val photoVersions: List<PhotoGradeVersion> = listOf(PhotoGradeVersion(name = "Version 1")),
    // Linked Timeline or Photo Album ID if type == TIMELINE or PHOTO_ALBUM / タイムライン・アルバム参照ID
    val linkedTimelineId: String? = null,
    val linkedPhotoAlbumId: String? = null,
    // Subclip, Proxy, Synced Audio, Multicam, Clip Attributes & Metadata / サブクリップ・プロキシ・同期音声・メタデータ
    val parentMediaId: String? = null,
    val subclipInFrame: Long = 0L,
    val subclipOutFrame: Long? = null,
    val proxyFilePath: String? = null,
    val proxyStatus: String = "None", // None, Generating, Available, Offline
    val optimizedMediaFilePath: String? = null,
    val optimizedMediaStatus: String = "None", // None, Generating, Available
    val syncedAudioMediaId: String? = null,
    val syncedAudioOffsetFrames: Long = 0L,
    val syncedAudioAppendTracks: Boolean = false,
    val multicamAngles: List<MulticamAngle> = emptyList(),
    val pixelAspectRatio: String = "Square",
    val alphaMode: String = "Premultiplied", // None, Premultiplied, Straight, Invert
    val dataLevels: String = "Auto",         // Auto, Video, Full
    val superScaleMode: String = "None",     // None, 2x, 2x Enhanced, 3x, 4x
    val enableDeinterlacing: Boolean = false,
    val orientationDegrees: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val audioTrackChannelFormat: String = "Stereo",
    val mutedAudioChannels: List<Int> = emptyList(),
    val scene: String = "",
    val shot: String = "",
    val take: String = "",
    val cameraAngle: String = "",
    val description: String = "",
    val comments: String = "",
    val people: String = "",
    val goodTake: Boolean = false,
    val sourceTransform: PhotoSourceTransform = PhotoSourceTransform(),
    val sourceCropping: PhotoSourceCropping = PhotoSourceCropping(),
    val inputLutName: String = "",
    val remoteColorNodeGraph: ColorNodeGraph? = null,
    // Color Management Input Color Space & Gamma / 入力カラースペース・ガンマ
    val inputColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    val inputGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
    val bypassColorManagement: Boolean = false,
    // Power Bins Template Persistence, Transcription & OGraf/Lottie Payloads / パワービン・文字起こし・モーショングラフィックス
    val transcription: MediaTranscription? = null,
    val templateClipProperties: TimelineClipProperties? = null,
    val templateFusionComposition: FusionComposition? = null,
    val templateGeneratorType: String? = null,
    val ografManifest: OgrafManifest? = null,
    val lottieJsonPayload: String? = null
) {
    val isStillOrPhotoContainer: Boolean
        get() = type == MediaItemType.STILL_IMAGE || type == MediaItemType.RAW_PHOTO || type == MediaItemType.PHOTO_ALBUM

    val isRawStill: Boolean
        get() = type == MediaItemType.RAW_PHOTO

    val timelineRefId: String?
        get() = linkedTimelineId
}

/**
 * Hierarchical folder (Bin or cross-project Power Bin) organizing [MediaPoolItem] entries.
 * メディアプール項目を階層整理するビン（通常ビン／プロジェクト間共有パワービン）。
 */
@Serializable
data class MediaBin(
    val id: String,
    val name: String,
    val parentBinId: String? = null,
    val isPowerBin: Boolean = false,
    val isSmartBin: Boolean = false,
    val smartFilterKeyword: String = "",
    val binColor: String = ""
)

// ============================================================================
// TOP-LEVEL PROJECT CONTAINER (.drp / .dra Persistence) & TIMECODE / TAPE UTILS
// ルートプロジェクトコンテナ（.drp / .dra 永続化）・タイムコード＆ソーステープユーティリティ
// ============================================================================

/**
 * Complete serializable BookCut Studio project state persisted to JSON/DRP and `.dra` archives.
 * JSON / `.drp` ファイルおよび `.dra` アーカイブとして保存・復元されるプロジェクト全体のルートモデル。
 */
@Serializable
data class ResolveProject(
    val id: String,
    val name: String = "New Project 1",
    val databaseTab: ProjectDatabaseTab = ProjectDatabaseTab.LOCAL,
    val folderPath: String = "Projects",
    val createdAtEpochMs: Long = 1794420000000L,
    val modifiedAtEpochMs: Long = 1794420000000L,
    val notes: String = "",
    val settings: ProjectSettings = ProjectSettings(),
    val bins: List<MediaBin> = listOf(
        MediaBin(id = "master", name = "Master"),
        MediaBin(id = "power_master", name = "Master", isPowerBin = true)
    ),
    val smartBins: List<SmartBinDefinition> = emptyList(),
    val mediaPool: List<MediaPoolItem> = emptyList(),
    val photoAlbums: List<PhotoAlbum> = emptyList(),
    val activePhotoAlbumId: String? = null,
    val timelines: List<TimelineModel> = emptyList(),
    val activeTimelineId: String? = null,
    val timelineBackups: List<TimelineBackupEntry> = emptyList(),
    val galleryStills: List<GalleryStill> = emptyList(),
    val colorGroups: List<ColorGroup> = emptyList(),
    val colorMemories: Map<String, ColorNodeGraph> = emptyMap(),
    val sharedNodes: Map<String, ColorNode> = emptyMap(),
    val fairlightStrips: List<FairlightChannelStrip> = emptyList(),
    val linkGroups: List<FairlightLinkGroup> = emptyList(),
    val vcaGroups: List<FairlightVcaGroup> = emptyList(),
    val adrCues: List<AdrCueItem> = emptyList(),
    val cloneJobs: List<CloneJob> = emptyList(),
    val deliverSettings: DeliverRenderSettings = DeliverRenderSettings(),
    val customDeliverPresets: List<CustomDeliverPreset> = emptyList(),
    val photoDeliverSettings: PhotoDeliverSettings = PhotoDeliverSettings(),
    val renderQueue: List<RenderQueueJob> = emptyList()
) {
    val activeTimeline: TimelineModel?
        get() = timelines.firstOrNull { it.id == activeTimelineId } ?: timelines.firstOrNull()

    val activePhotoAlbum: PhotoAlbum?
        get() = photoAlbums.firstOrNull { it.id == activePhotoAlbumId } ?: photoAlbums.firstOrNull()
}

/**
 * SMPTE Drop-Frame (`;`) and Non-Drop-Frame (`:`) timecode conversion utilities obeying NLE shorthand rules:
 * e.g. typing `.` expands to `00` (`15.` -> `1500` -> `00:00:15:00`, `+12` -> relative +12 frames).
 *
 * SMPTEドロップフレーム（`;`）およびノンドロップフレーム（`:`）対応のタイムコード変換ユーティリティ。
 * ピリオド `.` の `00` 展開（例: `15.` → `00:00:15:00`）や、`+12` / `-15` の相対フレームジャンプ記法をサポートします。
 */
object TimecodeUtils {
    private fun dropFramesPerMinute(nominalFps: Int): Int = when (nominalFps) {
        30 -> 2
        60 -> 4
        else -> 0
    }

    /**
     * Converts a timeline/source frame offset into `HH:MM:SS:FF` (or `HH:MM:SS;FF` drop-frame) format.
     * フレーム番号を開始タイムコード基準の `HH:MM:SS:FF`（DF時は `;FF`）文字列へ変換します。
     */
    fun framesToTimecode(
        frame: Long,
        fps: Double,
        startTc: String = "00:00:00:00",
        dropFrame: Boolean = false
    ): String {
        val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val nominalFps = safeFps.roundToInt().coerceAtLeast(1)
        val useDrop = (dropFrame || startTc.contains(';')) && dropFramesPerMinute(nominalFps) > 0
        val baseFrames = parseTimecodeToFrames(startTc, safeFps, useDrop)
        val total = (baseFrames + frame).coerceAtLeast(0L)
        if (useDrop) {
            val drop = dropFramesPerMinute(nominalFps).toLong()
            val framesPer10Min = nominalFps * 600L - drop * 9L
            val framesPerMin = nominalFps * 60L - drop
            val d = total / framesPer10Min
            val m = total % framesPer10Min
            val adjusted = if (m < drop) {
                total + drop * 9L * d
            } else {
                total + drop * 9L * d + drop * ((m - drop) / framesPerMin)
            }
            val ff = adjusted % nominalFps
            val totalSeconds = adjusted / nominalFps
            val ss = totalSeconds % 60
            val mm = (totalSeconds / 60) % 60
            val hh = (totalSeconds / 3600) % 24
            return "%02d:%02d:%02d;%02d".format(hh, mm, ss, ff)
        }
        val ff = total % nominalFps
        val totalSeconds = total / nominalFps
        val ss = totalSeconds % 60
        val mm = (totalSeconds / 60) % 60
        val hh = (totalSeconds / 3600) % 24
        return "%02d:%02d:%02d:%02d".format(hh, mm, ss, ff)
    }

    /**
     * Parses a full or shorthand timecode string into absolute frame count at [fps].
     * タイムコード文字列または省略数値入力を絶対フレーム数にパースします。
     */
    fun parseTimecodeToFrames(
        tcOrShorthand: String,
        fps: Double,
        dropFrame: Boolean = false
    ): Long {
        val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val nominalFps = safeFps.roundToInt().coerceAtLeast(1)
        val isSemi = tcOrShorthand.contains(';')
        val useDrop = (dropFrame || isSemi) && dropFramesPerMinute(nominalFps) > 0
        val cleaned = tcOrShorthand.trim().replace(';', ':').replace(".", "00")
        val (hh, mm, ss, ff) = if (cleaned.contains(":")) {
            val parts = cleaned.split(":").map { it.filter { ch -> ch in '0'..'9' }.take(9).toLongOrNull() ?: 0L }
            val padded = List(4 - parts.size.coerceAtMost(4)) { 0L } + parts.takeLast(4)
            padded
        } else {
            val digits = cleaned.filter { it in '0'..'9' }
            if (digits.isEmpty()) return 0L
            val paddedDigits = digits.padStart(8, '0').takeLast(8)
            listOf(
                paddedDigits.substring(0, 2).toLongOrNull() ?: 0L,
                paddedDigits.substring(2, 4).toLongOrNull() ?: 0L,
                paddedDigits.substring(4, 6).toLongOrNull() ?: 0L,
                paddedDigits.substring(6, 8).toLongOrNull() ?: 0L
            )
        }
        if (useDrop) {
            val drop = dropFramesPerMinute(nominalFps).toLong()
            val totalMinutes = hh * 60L + mm
            val dropped = drop * (totalMinutes - (totalMinutes / 10L))
            return ((((hh * 3600L) + (mm * 60L) + ss) * nominalFps) + ff - dropped).coerceAtLeast(0L)
        }
        return (((hh * 3600L) + (mm * 60L) + ss) * nominalFps) + ff
    }

    /**
     * Resolves interactive Go-To Timecode & Viewer Timecode entries:
     * - Leading `+` or `-` computes a relative frame offset from [currentPlayheadFrame] (`+1.12` -> `+36f` at 24fps, `-15` -> `-15f`).
     * - Period `.` expands to `00` (`1..` -> `00:01:00:00`).
     * - Partial digits without colons inherit leading `HH:MM:SS` fields from the current timecode.
     *
     * タイムコード入力欄のジャンプ先フレーム解決:
     * - 先頭の `+` / `-` は現在再生ヘッドからの相対オフセットとして計算します。
     * - ピリオド `.` は `00` に展開され、コロン無しの部分桁入力は現在タイムコードの上位桁を継承します。
     */
    fun resolveTimecodeEntry(
        rawEntry: String,
        currentPlayheadFrame: Long,
        fps: Double,
        startTc: String = "01:00:00:00"
    ): Long {
        val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val trimmed = rawEntry.trim()
        if (trimmed.isEmpty()) return currentPlayheadFrame
        if (trimmed.startsWith("+") || trimmed.startsWith("-")) {
            val sign = if (trimmed.startsWith("-")) -1L else 1L
            val deltaFrames = parseTimecodeToFrames(trimmed.drop(1), safeFps)
            return (currentPlayheadFrame + sign * deltaFrames).coerceAtLeast(0L)
        }
        val baseFrames = parseTimecodeToFrames(startTc, safeFps)
        val currentAbsTc = framesToTimecode(currentPlayheadFrame, safeFps, startTc)
        val curDigits = currentAbsTc.filter { it in '0'..'9' }.padStart(8, '0')
        val expanded = trimmed.replace(".", "00")
        val absTargetFrames = if (expanded.contains(":")) {
            parseTimecodeToFrames(expanded, safeFps)
        } else {
            val typedDigits = expanded.filter { it in '0'..'9' }
            if (typedDigits.isEmpty()) return currentPlayheadFrame
            val mergedDigits = if (typedDigits.length >= 8) {
                typedDigits.takeLast(8)
            } else {
                curDigits.substring(0, 8 - typedDigits.length) + typedDigits
            }
            parseTimecodeToFrames(mergedDigits, safeFps)
        }
        return (absTargetFrames - baseFrames).coerceAtLeast(0L)
    }
}

/**
 * Ephemeral in-app drag-and-drop payload shared across Media Pool, Effects Library, Cut, Edit, and Audio.
 * メディアプール・エフェクトライブラリからカット／エディット／オーディオタイムラインへの内部ドラッグ＆ドロップ用ペイロード。
 */
sealed interface ResolveDragPayload {
    data class MediaPoolClip(
        val mediaItemId: String,
        val insertMode: MediaDragInsertMode = MediaDragInsertMode.VIDEO_AND_AUDIO
    ) : ResolveDragPayload
    data class EffectTemplate(
        val effectId: String,
        val displayName: String,
        val category: String = "Studio FX" // "Transition", "Audio Transition", "Title", "Generator", "Studio FX", "Audio FX", "VFX"
    ) : ResolveDragPayload
}

typealias SourceTapeSegment = SourceTapeHelper.SourceTapeSegment
typealias SourceTapeHit = SourceTapeHelper.SourceTapeHit

/**
 * Shared Cut / Edit Source Tape resolver so playback, marking (`I`/`O`), transport stepping,
 * and UI scrubber rendering never desynchronize clip lists or global tape frames.
 *
 * カット／エディットページ共通の「ソーステープ（仮想連結テープ）」フレーム解決ヘルパー。
 * ビン内の全クリップを単一テープ状に連結した際の再生位置・I/Oマーク・スクラブ位置の一貫性を保証します。
 */
object SourceTapeHelper {
    data class SourceTapeSegment(
        val item: MediaPoolItem,
        val tapeStartFrame: Long,
        val tapeEndFrame: Long,
        val clipDurationFrames: Long
    )

    data class SourceTapeHit(
        val segment: SourceTapeSegment,
        val segmentIndex: Int,
        val localFrame: Long,
        val totalTapeFrames: Long
    )

    /**
     * Returns true when [id] identifies a virtual cross-project Power Bin selector across Media, Cut, or Edit pages.
     * 指定された [id] が仮想パワービン識別子（`"power_master"` / `"__power_bin__"` / `"__power_bins__"`）であるかを判定します。
     */
    fun isVirtualPowerBinId(id: String): Boolean =
        id == "power_master" || id == "__power_bin__" || id == "__power_bins__"

    /**
     * Resolves a [SmartBinDefinition] matching either raw [SmartBinDefinition.id] or `"smart_${id}"` prefixed sidebar IDs.
     * 生のスマートビンIDまたは `"smart_"` プレフィックス付きの選択IDから対応する [SmartBinDefinition] を解決します。
     */
    fun resolveSmartBin(selectedBinId: String, smartBins: List<SmartBinDefinition>): SmartBinDefinition? =
        smartBins.firstOrNull { it.id == selectedBinId || "smart_${it.id}" == selectedBinId }

    /**
     * Normalizes [selectedBinId] to a concrete writable Media Pool folder ID, falling back to `"master"` when a virtual/Power/Smart bin is active.
     * 仮想ビン・パワービン・スマートビン選択時に `"master"` へ安全にフォールバックし、実在する通常ビンIDを返します。
     */
    fun writableTargetBinId(selectedBinId: String, bins: List<MediaBin>): String =
        if (bins.any { it.id == selectedBinId && !it.isPowerBin && !it.isSmartBin }) selectedBinId else "master"

    private fun evaluateFallbackSmartBin(smartBin: SmartBinDefinition, item: MediaPoolItem): Boolean {
        if (smartBin.rules.isEmpty()) return true
        val evalRule: (SmartBinRule) -> Boolean = { rule ->
            val needle = rule.value.trim()
            if (needle.isEmpty()) {
                true
            } else {
                val haystack = when (rule.field.trim().lowercase()) {
                    "codec", "video codec" -> "${item.videoCodec} ${item.audioCodec}"
                    "resolution" -> "${item.width}x${item.height}"
                    "keywords" -> item.keywords.joinToString(" ")
                    "file path", "path" -> item.filePathOrUri
                    else -> item.name
                }
                when (rule.operator.trim().lowercase()) {
                    "is" -> haystack.equals(needle, ignoreCase = true)
                    "is not" -> !haystack.equals(needle, ignoreCase = true)
                    "starts with" -> haystack.startsWith(needle, ignoreCase = true)
                    else -> haystack.contains(needle, ignoreCase = true)
                }
            }
        }
        return if (smartBin.matchAll) smartBin.rules.all(evalRule) else smartBin.rules.any(evalRule)
    }

    /**
     * Collects playable Media Pool or Power Bin clips visible in the Source Tape for [selectedBinId].
     * 現在選択中のビン（通常ビン・パワービン・スマートビン）に対応するソーステープ対象クリップ群を収集します。
     */
    fun collectSourceTapeClips(
        project: ResolveProject,
        selectedBinId: String,
        powerBinItems: List<MediaPoolItem> = emptyList(),
        smartBinFilter: ((SmartBinDefinition, MediaPoolItem) -> Boolean)? = null
    ): List<MediaPoolItem> {
        val activeSmartBin = resolveSmartBin(selectedBinId, project.smartBins)
        val activeBin = project.bins.firstOrNull { it.id == selectedBinId }
        val isVirtualPower = isVirtualPowerBinId(selectedBinId)
        val isPowerSelection = isVirtualPower || activeBin?.isPowerBin == true
        val poolSource = when {
            isVirtualPower -> {
                powerBinItems + project.mediaPool.filter { item ->
                    project.bins.firstOrNull { it.id == item.binId }?.isPowerBin == true
                }
            }
            activeBin?.isPowerBin == true -> {
                powerBinItems.filter { it.binId == selectedBinId } +
                    project.mediaPool.filter { it.binId == selectedBinId }
            }
            else -> project.mediaPool
        }
        return poolSource.filter { item ->
            val inBin = when {
                activeSmartBin != null -> smartBinFilter?.invoke(activeSmartBin, item) ?: evaluateFallbackSmartBin(activeSmartBin, item)
                isPowerSelection -> true
                selectedBinId == "master" || selectedBinId.isBlank() -> true
                else -> item.binId == selectedBinId
            }
            inBin &&
                item.type != MediaItemType.PHOTO_ALBUM &&
                item.type != MediaItemType.TIMELINE
        }.distinctBy { it.id }
    }

    fun buildSegments(clips: List<MediaPoolItem>): List<SourceTapeSegment> {
        if (clips.isEmpty()) return emptyList()
        val out = ArrayList<SourceTapeSegment>(clips.size)
        var acc = 0L
        for (c in clips) {
            val dur = c.durationFrames.coerceAtLeast(1L)
            out.add(
                SourceTapeSegment(
                    item = c,
                    tapeStartFrame = acc,
                    tapeEndFrame = acc + dur,
                    clipDurationFrames = dur
                )
            )
            acc += dur
        }
        return out
    }

    fun resolveAtGlobalFrame(
        segments: List<SourceTapeSegment>,
        globalFrame: Long
    ): SourceTapeHit? {
        if (segments.isEmpty()) return null
        val total = segments.last().tapeEndFrame.coerceAtLeast(1L)
        val clamped = globalFrame.coerceIn(0L, total - 1L)
        for (i in segments.indices) {
            val seg = segments[i]
            if (clamped < seg.tapeEndFrame || i == segments.lastIndex) {
                val local = (clamped - seg.tapeStartFrame).coerceIn(0L, (seg.clipDurationFrames - 1L).coerceAtLeast(0L))
                return SourceTapeHit(
                    segment = seg,
                    segmentIndex = i,
                    localFrame = local,
                    totalTapeFrames = total
                )
            }
        }
        return null
    }

    fun globalFrameForClipLocal(
        segments: List<SourceTapeSegment>,
        mediaId: String,
        localFrame: Long
    ): Long? {
        val seg = segments.firstOrNull { it.item.id == mediaId } ?: return null
        val clampedLocal = localFrame.coerceIn(0L, (seg.clipDurationFrames - 1L).coerceAtLeast(0L))
        return seg.tapeStartFrame + clampedLocal
    }
}
