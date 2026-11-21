/**
 * Multitrack Audio Post-Production (Channel Strips, 6-Band EQ, Dynamics, Buses, BS.1770 Loudness, ADR)
 * and Deliver Render Queue / Export Settings Models for BookCut Studio.
 *
 * Architectural Role:
 * - Models the Audio Page mixing console ([FairlightChannelStrip], [FairlightEqBand], [FairlightDynamicsSettings],
 *   [AuxSendSpec], [FairlightLinkGroup], [FairlightVcaGroup]), ITU-R BS.1770-4 [LoudnessMeterReading], and [AdrCueItem] takes.
 * - Models Deliver Page & Photo Quick Export configurations ([DeliverPresetType], [DeliverRenderSettings],
 *   [PhotoDeliverSettings], [RenderQueueJob], [CustomDeliverPreset]) plus rolling [TimelineBackupEntry] snapshots.
 *
 * BookCut Studio マルチトラックオーディオ（チャンネルストリップ・6バンドEQ・ダイナミクス・バス・ラウドネス・ADR）
 * ＆ デリバー書き出し設定・レンダーキューモデル
 *
 * アーキテクチャ上の役割:
 * - オーディオページのミキサーコンソール信号経路（[FairlightChannelStrip], [FairlightEqBand], [FairlightDynamicsSettings],
 *   リンク／VCAグループ）、ITU-R BS.1770-4 ラウドネス計測値、およびADRアフレコ収録キューを定義します。
 * - デリバーページおよびフォト書き出し設定（[DeliverRenderSettings], [PhotoDeliverSettings], [RenderQueueJob]）と
 *   タイムライン自動バックアップエントリ（[TimelineBackupEntry]）を保持します。
 */
package io.github.bookcut.studio.core.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

// ============================================================================
// PAGE 7: AUDIO POST-PRODUCTION MODELS
// ページ7: オーディオポストプロダクション（ミキサー・EQ・ダイナミクス・ADR）モデル
// ============================================================================

/**
 * Reorderable DSP processing stages inside a [FairlightChannelStrip] (`FX` -> `DY` -> `EQ` by default).
 * チャンネルストリップ内で処理順序を自在に入れ替え可能な3つのDSPステージブロック（FX・ダイナミクス・EQ）。
 */
@Serializable
enum class FairlightStageBlock(val shortCode: String) {
    INSERT_FX("FX"),
    DYNAMICS("DY"),
    EQ("EQ")
}

/**
 * Biquad / cascaded filter transfer shapes available per band in the 6-band track/bus Equalizer.
 * 6バンド・パラメトリックEQの各バンドで選択可能なフィルター特性形状。
 */
@Serializable
enum class EqFilterShape(val label: String) {
    HPF_6("Hi-Pass 6dB/oct"),
    HPF_12("Hi-Pass 12dB/oct"),
    HPF_18("Hi-Pass 18dB/oct"),
    HPF_24("Hi-Pass 24dB/oct"),
    LOW_SHELF("Lo-Shelf"),
    BELL("Bell"),
    NOTCH("Notch"),
    HIGH_SHELF("Hi-Shelf"),
    LPF_6("Lo-Pass 6dB/oct"),
    LPF_12("Lo-Pass 12dB/oct"),
    LPF_18("Lo-Pass 18dB/oct"),
    LPF_24("Lo-Pass 24dB/oct")
}

/**
 * Single parametric band configuration (`1..6`) in a channel strip's 6-Band Equalizer.
 * チャンネルストリップ6バンドEQの単一バンド設定（周波数Hz・ゲインdB・Q値・フィルター形状）。
 */
@Serializable
data class FairlightEqBand(
    val bandNumber: Int, // 1..6
    val enabled: Boolean,
    val shape: EqFilterShape,
    val frequencyHz: Float,
    val gainDb: Float = 0f, // -20 .. +20 dB
    val qFactor: Float = 1.4f // 0.3 .. 10.3
)

/**
 * Channel strip Dynamics processor combining Gate/Expander, Sidechain-capable Compressor, Brickwall Limiter, and Make-Up Gain.
 * ゲート／エキスパンダー、サイドチェイン対応コンプレッサー、リミッター、メイクアップゲインを統合したダイナミクス設定。
 */
@Serializable
data class FairlightDynamicsSettings(
    val enabled: Boolean = false,
    // Expander / Gate / エキスパンダー・ゲート
    val gateEnabled: Boolean = false,
    val gateIsExpander: Boolean = true,
    val gateThresholdDb: Float = -45f,
    val gateRangeDb: Float = 24f,
    val gateRatio: Float = 4.0f,
    // Compressor / コンプレッサー（サイドチェイン対応）
    val compressorEnabled: Boolean = true,
    val compThresholdDb: Float = -18f,
    val compRatio: Float = 3.0f, // 1.0 .. 20.0
    val compKnee: Float = 0.5f,
    val compDryWet: Float = 100f,
    val compAttackMs: Float = 15f,
    val compHoldMs: Float = 0f,
    val compReleaseMs: Float = 120f,
    val sidechainSend: Boolean = false,
    val sidechainListen: Boolean = false,
    val sidechainKeySource: String = "None",
    // Limiter / リミッター
    val limiterEnabled: Boolean = false,
    val limiterThresholdDb: Float = -1.0f,
    val limiterReleaseMs: Float = 80f,
    // Output Make-Up / 出力メイクアップゲイン
    val makeUpGainDb: Float = 0f
)

/**
 * Pre-fader or post-fader Auxiliary Bus send tap on an audio channel strip.
 * チャンネルストリップからAux／サブミックスバスへ分岐送出するセンド設定（プリ／ポストフェーダー対応）。
 */
@Serializable
data class AuxSendSpec(
    val busId: String,
    val levelDb: Float = -6f,
    val preFader: Boolean = false,
    val enabled: Boolean = true
)

/**
 * Parameter-linking group coupling Fader, Pan, Mute, Solo, EQ, or Dynamics across multiple audio tracks.
 * 複数オーディオトラック間でフェーダー・パン・ミュート・ソロ・EQ・ダイナミクスを連動させるリンクグループ。
 */
@Serializable
data class FairlightLinkGroup(
    val id: String,
    val name: String,
    val trackIds: List<String> = emptyList(),
    val linkFader: Boolean = true,
    val linkPan: Boolean = false,
    val linkMute: Boolean = true,
    val linkSolo: Boolean = true,
    val linkEq: Boolean = false,
    val linkDynamics: Boolean = false
)

/**
 * Voltage-Controlled Amplifier (VCA) master fader group applying relative dB trim/mute/solo to assigned strips.
 * 割り当てられた複数ストリップに対して相対的なdBゲイン・ミュート・ソロを一括制御するVCAマスターグループ。
 */
@Serializable
data class FairlightVcaGroup(
    val id: String,
    val name: String,
    val faderDb: Float = 0f,
    val isMuted: Boolean = false,
    val isSolo: Boolean = false
)

/**
 * Audio Channel Strip:
 * Signal flow: Input -> Track FX -> Path (Polarity, Trim) -> Reorderable Effects Order Trio (FX, DY, EQ)
 * -> Pan -> Fader (-inf .. +10 dB) -> Mute/Solo/Solo Safe -> Meter -> Bus Outputs (Bus 1 default).
 *
 * オーディオミキサー・チャンネルストリップ（トラックまたはバス）:
 * 信号経路: 入力 → AI音声処理 → 極性反転／入力トリム → 順序変更可能な3段処理（Insert FX・Dynamics・6バンドEQ）
 * → 3Dパン → フェーダー（-∞〜+10 dB） → ミュート／ソロ → メーター → 出力バス（既定は Bus 1）。
 */
@Serializable
data class FairlightChannelStrip(
    val id: String,
    val targetTrackOrBusId: String, // "a1", "a2", ..., or "bus1"
    val label: String,
    val isBus: Boolean = false,
    val busType: String = "Main", // Main, Submix, Aux
    val busFormat: String = "2.0",
    val inputSource: String = "No Input",
    val polarityInverted: Boolean = false,
    val trimGainDb: Float = 0f,
    val effectsMasterBypass: Boolean = false,
    // Default order: FX -> DY -> EQ / 標準処理順: FX → DY → EQ
    val effectsOrder: List<FairlightStageBlock> = listOf(
        FairlightStageBlock.INSERT_FX,
        FairlightStageBlock.DYNAMICS,
        FairlightStageBlock.EQ
    ),
    val inserts: List<AppliedEffectInstance> = emptyList(),
    val dynamics: FairlightDynamicsSettings = FairlightDynamicsSettings(),
    val eqEnabled: Boolean = true,
    val eqPersonality: String = "Earth", // Earth, Air, Ice, Fire
    val eqBands: List<FairlightEqBand> = defaultSixBands(),
    val auxSends: List<AuxSendSpec> = emptyList(),
    val panX: Float = 0f, // -1.0 Left .. +1.0 Right
    val panY: Float = 0f, // -1.0 Rear .. +1.0 Front
    val panZ: Float = 0f, // Height -1.0 .. +1.0
    val spread: Float = 0f,
    val divergence: Float = 0f,
    val lfeLevelDb: Float = -100f,
    val binauralMonitoring: Boolean = false,
    val faderDb: Float = 0f, // -100 (-inf) .. +10 dB
    val isMuted: Boolean = false,
    val isSolo: Boolean = false,
    val isSoloSafe: Boolean = false,
    val busDestination: String = "Bus 1",
    val vcaGroupId: String? = null,
    val linkGroupId: String? = null,
    val automationCurves: Map<String, List<KeyframePoint>> = emptyMap(), // "faderDb", "faderTrimDb", "panX", "mute", "eqGainDb"
    val showAutomationLane: Boolean = false,
    val activeAutomationParam: String = "faderDb",
    val isCollapsedInTimeline: Boolean = false,
    // Track-level Voice Isolation & Dialogue Leveler / トラック単位AIボイスアイソレーション・ダイアログレベラー
    val voiceIsolationEnabled: Boolean = false,
    val voiceIsolationAmount: Int = 50,
    val dialogueLevelerEnabled: Boolean = false,
    val dialogueLevelerBgReduction: Boolean = true,
    val dialogueLevelerSoftness: Float = 50f,
    val dialogueLevelerOutputGainDb: Float = 0f
) {
    companion object {
        /**
         * Band 1 HPF off by default; Bands 2-5 ON by default; Band 6 LPF off by default.
         * 標準6バンド初期値（バンド1 HPF・バンド6 LPFは既定OFF、中間バンド2〜5は既定ON）。
         */
        fun defaultSixBands(): List<FairlightEqBand> = listOf(
            FairlightEqBand(1, enabled = false, shape = EqFilterShape.HPF_12, frequencyHz = 50f, gainDb = 0f, qFactor = 0.7f),
            FairlightEqBand(2, enabled = true, shape = EqFilterShape.LOW_SHELF, frequencyHz = 100f, gainDb = 0f, qFactor = 1.0f),
            FairlightEqBand(3, enabled = true, shape = EqFilterShape.BELL, frequencyHz = 350f, gainDb = 0f, qFactor = 1.4f),
            FairlightEqBand(4, enabled = true, shape = EqFilterShape.BELL, frequencyHz = 1800f, gainDb = 0f, qFactor = 1.4f),
            FairlightEqBand(5, enabled = true, shape = EqFilterShape.HIGH_SHELF, frequencyHz = 6500f, gainDb = 0f, qFactor = 1.0f),
            FairlightEqBand(6, enabled = false, shape = EqFilterShape.LPF_12, frequencyHz = 14000f, gainDb = 0f, qFactor = 0.7f)
        )
    }
}

/**
 * Real-time ITU-R BS.1770-4 / EBU R128 loudness & 4x oversampled True Peak (`dBTP`) meter snapshot.
 * ITU-R BS.1770-4 / EBU R128 準拠のラウドネス（Momentary・Short-Term・Integrated・LRA）およびトゥルーピーク計測値。
 */
@Serializable
data class LoudnessMeterReading(
    val momentaryLufs: Float = -24.0f,
    val shortTermLufs: Float = -23.5f,
    val shortTermMaxLufs: Float = -21.0f,
    val loudnessRangeLu: Float = 4.2f,
    val integratedLufs: Float = -14.2f,
    val truePeakDbtp: Float = -1.2f,
    val standard: String = "BS.1770-4",
    val scaleMode: String = "EBU +9",
    val isPaused: Boolean = false
)

/**
 * Automated Dialogue Replacement (ADR) script cue, frame range, and recorded take list on the Audio Page.
 * オーディオページADRパネルの台詞アフレコキュー項目と収録テイク一覧。
 */
@Serializable
data class AdrCueItem(
    val id: String,
    val cueNumber: Int,
    val characterName: String,
    val inFrame: Long,
    val outFrame: Long,
    val dialogueText: String,
    val isRecorded: Boolean = false,
    val targetTrackIndex: Int = 1,
    val takesCount: Int = 0,
    val takeMediaIds: List<String> = emptyList(),
    val selectedTakeIndex: Int = 0,
    val ratingStars: Int = 0
)

// ============================================================================
// PAGE 8: DELIVER RENDER SETTINGS & QUEUE MODELS
// ページ8: デリバー書き出し設定・レンダーキューモデル
// ============================================================================

/**
 * Built-in presets for the Deliver Page `Preset` ribbon (Web/Social, Broadcast Masters, Audio Only, and NLE XML/AAF Interchange).
 * デリバーページ上部のプリセットリボンに並ぶ内蔵書き出しプリセット（SNS・放送マスター・音声単体・XML/AAF交換形式）。
 */
@Serializable
enum class DeliverPresetType(
    val displayName: String,
    val defaultFormat: String,
    val defaultVideoCodec: String,
    val exportVideo: Boolean = true,
    val exportAudio: Boolean = true,
    val defaultWidth: Int = 1920,
    val defaultHeight: Int = 1080,
    val isTimelineMetadataExport: Boolean = false
) {
    CUSTOM_EXPORT("Custom Export", "MP4", "H.264"),
    H264_MASTER("H.264 Master", "MP4", "H.264"),
    HYPERDECK("Broadcast Deck Master", "QuickTime", "H.264"),
    H265_MASTER("H.265 Master", "MP4", "H.265"),
    PRORES_422_HQ("ProRes 422 HQ", "QuickTime", "Apple ProRes 422 HQ"),
    DNXHR_MASTER("DNxHR", "QuickTime", "DNxHR HQX"),
    YOUTUBE_1080P("YouTube 1080p", "MP4", "H.264"),
    YOUTUBE_2160P("YouTube 2160p", "MP4", "H.264", defaultWidth = 3840, defaultHeight = 2160),
    VIMEO_1080P("Vimeo 1080p", "MP4", "H.264"),
    VIMEO_2160P("Vimeo 2160p", "MP4", "H.264", defaultWidth = 3840, defaultHeight = 2160),
    TIKTOK_1080P("TikTok 1080p", "MP4", "H.264", defaultWidth = 1080, defaultHeight = 1920),
    TWITTER_1080P("Twitter / X 1080p", "MP4", "H.264"),
    PRESENTATIONS("Presentations", "MP4", "H.264"),
    DROPBOX_1080P("Dropbox 1080p", "MP4", "H.264"),
    IMF_GENERIC("IMF Generic", "IMF", "JPEG 2000"),
    FINAL_CUT_PRO_XML("Final Cut Pro", "FCPXML", "XML", isTimelineMetadataExport = true),
    PREMIERE_XML("Premiere XML", "FCPXML", "XML", isTimelineMetadataExport = true),
    AUDIO_ONLY("Audio Only", "WAV", "Linear PCM", exportVideo = false, exportAudio = true),
    AVID_AAF("AVID AAF", "AAF", "EDL/AAF", isTimelineMetadataExport = true),
    PRO_TOOLS("Pro Tools", "AAF", "WAV/AAF", exportVideo = false, isTimelineMetadataExport = true)
}

/**
 * Output still-image container formats supported by Photo Album / Single Photo Quick Export.
 * フォトアルバム／静止画クイックエクスポートで選択可能な画像フォーマット。
 */
@Serializable
enum class PhotoExportFormatType(val label: String, val extension: String) {
    JPEG("JPEG", "jpg"),
    PNG("PNG", "png"),
    WEBP("WebP", "webp"),
    HEIC("HEIC", "heic"),
    TIFF("TIFF", "tiff")
}

/**
 * Output dimension scaling rules for Photo exports (Original sensor dimensions, Long/Short side, Percentage, or Megapixels).
 * 静止画書き出し時の解像度リサイズ基準（オリジナル・幅と高さ・短辺・長辺・パーセント・メガピクセル指定）。
 */
@Serializable
enum class PhotoExportScaleMode(val label: String) {
    ORIGINAL("Original"),
    WIDTH_AND_HEIGHT("Width and Height"),
    SHORT_SIDE("Short Side"),
    LONG_SIDE("Long Side"),
    PERCENTAGE("Percentage"),
    MEGAPIXELS("Megapixels")
}

/**
 * Export configuration for rendering a single graded still or an entire [PhotoAlbum].
 * 現像済み静止画またはフォトアルバム一括書き出しのフォーマット・リサイズ・品質設定。
 */
@Serializable
data class PhotoDeliverSettings(
    val format: PhotoExportFormatType = PhotoExportFormatType.PNG,
    val exportEntireAlbum: Boolean = true,
    val fileNamePrefix: String = "Photo Album 1",
    val scaleMode: PhotoExportScaleMode = PhotoExportScaleMode.ORIGINAL,
    val scaleWidth: Int = 1920,
    val scaleHeight: Int = 1280,
    val scaleShortSide: Int = 1080,
    val scaleLongSide: Int = 1920,
    val scalePercent: Int = 100,
    val scaleMegapixels: Float = 12.0f,
    val resolutionPpi: Int = 72,
    val jpegQuality: Int = 92,
    val bitDepth: Int = 8,
    val includeMetadata: Boolean = true,
    val targetDirectory: String = ""
)

/**
 * Master Video, Audio, Subtitle, File Naming, Loudness Normalization, and Chapter Marker settings on the Deliver Page.
 * デリバーページのビデオ・オーディオ・字幕・ファイル命名トークン・ラウドネス正規化・チャプター埋め込み設定。
 */
@Serializable
data class DeliverRenderSettings(
    val preset: DeliverPresetType = DeliverPresetType.CUSTOM_EXPORT,
    val customFileName: String = "Timeline 1",
    val useTimelineNameToken: Boolean = true,
    val useSourceName: Boolean = false,
    val filePrefix: String = "",
    val fileSuffix: String = "",
    val fileSubfolder: String = "",
    val filenameDigits: Int = 4,
    val useUniqueFilenames: Boolean = false,
    val targetDirectory: String = "",
    val renderSingleClip: Boolean = true, // true = Single clip, false = Individual clips
    val frameHandles: Int = 0,
    val renderAtSourceResolution: Boolean = false,
    val exportVideo: Boolean = true,
    val format: String = "MP4",           // MP4, QuickTime, WAV, AAC, PNG Sequence, TIFF Sequence, FCPXML, EDL, SRT, AAF
    val videoCodec: String = "H.264",     // H.264, H.265, Apple ProRes 422 HQ, DNxHR HQX, PNG, TIFF
    val width: Int = 1920,
    val height: Int = 1080,
    val frameRate: Double = 24.0,
    val automaticQuality: Boolean = true,
    val qualityTier: String = "Best",     // Best, High, Medium, Least
    val qualityBitrateKbps: Int = 16000,  // 16 Mbps default -> realistic Estimated File Size
    val keyframeIntervalFrames: Int = 24,
    val exportAlpha: Boolean = false,
    val alphaMode: String = "Straight",   // Straight, Premultiplied
    val dataLevels: String = "Auto",      // Auto, Video, Full
    val exportAudio: Boolean = true,
    val audioCodec: String = "AAC",       // AAC, Linear PCM
    val audioSampleRate: Int = 48000,
    val audioBitDepth: Int = 16,
    val outputAudioSource: String = "Bus 1 (Main)", // Bus 1 (Main), All Timeline Tracks, Timeline Track 1..N
    val renderOneTrackPerChannel: Boolean = false,
    val normalizeAudioOnExport: Boolean = false,
    val normalizeTargetLufs: Double = -14.0,
    val exportSubtitle: Boolean = true,
    val subtitleMode: String = "Burn into video", // Burn into video, As separate SRT file, Embedded captions
    val renderEntireTimeline: Boolean = true,     // true = Entire Timeline, false = In/Out Range
    val dataBurnInMode: String = "Same as Project", // Same as Project, None, Custom
    val dataBurnInTimecode: Boolean = false,
    val dataBurnInClipName: Boolean = false,
    val addToQuickExport: Boolean = false,
    val flatPassMode: String = "Off", // Off, With clip settings, Always On
    val useRenderCachedImages: Boolean = false,
    val useProxyMedia: Boolean = false,
    val useOptimizedMedia: Boolean = false,
    val forceSizingHighestQuality: Boolean = false,
    val forceDebayerHighestQuality: Boolean = false,
    val outputColorSpaceTag: String = "Same as Project",
    val outputGammaTag: String = "Same as Project",
    val renderSpeedLimitPercent: Int = 100,
    // Deliver > Chapters from Markers (YouTube & MP4/MOV chpl atom) / マーカーからのチャプター出力設定
    val chaptersFromMarkers: Boolean = false,
    val chapterMarkerColor: String = "Blue"
) {
    /**
     * Computes realistic estimated output size in MB from video codec/sequence bit-depth, audio PCM/AAC stems, and duration.
     * 映像コーデック／連番ビット深度、音声PCM／AACステム数、および書き出し秒数から推定ファイルサイズ（MB）を算出します。
     */
    fun estimatedSizeMegabytes(durationSeconds: Double, stemCount: Int = 1): Double {
        val dur = (durationSeconds.takeIf { it.isFinite() } ?: 1.0).coerceAtLeast(1.0)
        val upperFmt = format.trim().uppercase()
        val isTextMetadataOnly = preset.isTimelineMetadataExport ||
            upperFmt in setOf("EDL", "SRT", "VTT", "WEBVTT", "WEBVTT (.VTT)", "FCPXML", "XML", "CSV", "ALE") ||
            (upperFmt == "AAF" && !videoCodec.contains("WAV", ignoreCase = true))
        if (isTextMetadataOnly) return 0.1
        val videoKbps = if (exportVideo && upperFmt !in setOf("WAV", "AAC", "M4A", "MP3", "AIFF")) {
            when {
                upperFmt.contains("PNG") || upperFmt.contains("TIFF") || upperFmt.contains("DPX") || upperFmt.contains("EXR") -> {
                    val bytesPerPixel = when {
                        upperFmt.contains("EXR") -> 8.0
                        upperFmt.contains("DPX") -> 4.0
                        videoCodec.contains("16", ignoreCase = true) -> 6.0
                        else -> 3.0
                    }
                    (width.coerceAtLeast(16) * height.coerceAtLeast(16) * bytesPerPixel * (frameRate.takeIf { it > 0.0 } ?: 24.0) * 8.0) / 1000.0 * 0.55
                }
                automaticQuality -> {
                    val isUhd = width.toLong() * height.toLong() >= 3840L * 2160L / 2L
                    when (qualityTier.lowercase()) {
                        "best" -> if (isUhd) 60000.0 else 20000.0
                        "high" -> if (isUhd) 40000.0 else 16000.0
                        "medium" -> if (isUhd) 24000.0 else 10000.0
                        "least", "low" -> if (isUhd) 12000.0 else 5000.0
                        else -> qualityBitrateKbps.toDouble()
                    }
                }
                else -> qualityBitrateKbps.toDouble()
            }
        } else 0.0
        val safeStems = stemCount.coerceAtLeast(1)
        val audioKbps = if (exportAudio) {
            val isPcm = audioCodec.contains("PCM", ignoreCase = true) ||
                upperFmt == "WAV" || upperFmt == "AIFF" ||
                (upperFmt == "AAF" && videoCodec.contains("WAV", ignoreCase = true))
            val perStem = if (isPcm) {
                (audioSampleRate.coerceAtLeast(8000).toDouble() * audioBitDepth.coerceIn(16, 32) * 2.0) / 1000.0
            } else {
                320.0
            }
            perStem * safeStems
        } else 0.0
        val totalBytes = ((videoKbps + audioKbps) * 1000.0 / 8.0) * dur
        val rawTenths = (totalBytes / (1024.0 * 1024.0)) * 10.0
        if (!rawTenths.isFinite()) return 0.1
        return (rawTenths.roundToInt() / 10.0).coerceAtLeast(0.1)
    }
}

/**
 * Execution lifecycle badge state for a queued [RenderQueueJob].
 * レンダーキュージョブの実行ステータス（待機中・レンダリング中・完了・失敗・キャンセル）。
 */
@Serializable
enum class RenderJobState(val badgeText: String) {
    READY("Ready"),
    RENDERING("Rendering"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

/**
 * Queued Deliver render job capturing a frozen snapshot of [DeliverRenderSettings], target timeline, In/Out bounds, and MediaStore URI.
 * レンダーキューに登録された書き出しジョブ（設定スナップショット・進捗率・実測FPS・MediaStore公開URIを保持）。
 */
@Serializable
data class RenderQueueJob(
    val id: String,
    val jobNumber: Int,
    val projectName: String,
    val timelineName: String,
    val settings: DeliverRenderSettings,
    val outputFilePath: String,
    val state: RenderJobState = RenderJobState.READY,
    val progressPercent: Int = 0,
    val currentFps: Float = 0f,
    val elapsedSeconds: Long = 0L,
    val errorMessage: String? = null,
    val markInFrameSnapshot: Long? = null,
    val markOutFrameSnapshot: Long? = null,
    val timelineId: String = "",
    val publishedUri: String = ""
)

/**
 * User-created custom Deliver export preset saved to the Preset ribbon.
 * ユーザーが保存したカスタム書き出しプリセット。
 */
@Serializable
data class CustomDeliverPreset(
    val id: String,
    val name: String,
    val settings: DeliverRenderSettings
)

/**
 * Rolling timeline recovery snapshot stored in `ResolveProject.timelineBackups`.
 * タイムライン自動バックアップ機能で保存される復元用スナップショットエントリ。
 */
@Serializable
data class TimelineBackupEntry(
    val id: String,
    val timeline: TimelineModel,
    val createdAtEpochMs: Long,
    val historyActionLabels: List<String> = emptyList()
)
