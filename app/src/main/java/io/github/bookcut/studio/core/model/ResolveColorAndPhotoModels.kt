/**
 * Photo Page Culling/RAW/Album Models and Color Grading 26-Step Node Pipeline Models for BookCut Studio.
 *
 * Architectural Role:
 * - Models non-destructive source-bound photography workflows ([PhotoCullState], [PhotoRawSettings],
 *   [PhotoPrimaryAdjustments], [PhotoGradeVersion], [PhotoAlbum]) where Photo adjustments map 1:1 with Color Node 1.
 * - Defines the directed-acyclic Color Node Graph ([ColorNodeGraph], [ColorNode], [ColorGraphConnection]) supporting
 *   Serial, Parallel, Layer, Outside, Splitter/Combiner, and Key Mixer topologies, Color Space Transforms ([ColorSpaceTransformSpec]),
 *   6-zone HDR Exposure ([HdrPaletteSpec]), 2D Color Warper, 7-vector [ColorSliceSpec], HSL/RGB/LUM/3D Qualifiers,
 *   Power Windows, Gallery Stills, and Video Scopes ([ScopeViewType]).
 *
 * BookCut Studio フォト現像・アルバムモデル＆カラーグレーディング26段ノードパイプラインモデル
 *
 * アーキテクチャ上の役割:
 * - ソース静止画に非破壊で紐付く選別・RAW現像・プライマリ調整・アルバム管理モデル（[PhotoRawSettings],
 *   [PhotoGradeVersion], [PhotoAlbum] 等）を定義し、カラーページのノード1と1対1で同期します。
 * - シリアル・パラレル・レイヤー・アウトサイド・スプリッター／コンバイナー・キーミキサー対応の有向非巡回カラーノードグラフ
 *   （[ColorNodeGraph], [ColorNode]）、カラースペース変換（CST）、HDR 6ゾーン露出、カラーワーパー、カラースライス、
 *   クオリファイア、パワーウィンドウ、ギャラリースチル、およびビデオスコープ種別を定義します。
 */
package io.github.bookcut.studio.core.model

import kotlinx.serialization.Serializable

// ============================================================================
// PAGE 2: PHOTO PAGE & PHOTO ALBUM MODELS
// ページ2: フォトページ（選別・RAW現像・アルバム管理）モデル
// ============================================================================

/**
 * Pick / Neutral / Reject culling flag assigned to a still image on the Photo Page.
 * フォトページでの写真選別（採用 Pick／未分類 Neutral／除外 Reject）フラグ。
 */
@Serializable
enum class PhotoCullState {
    PICK,
    NEUTRAL,
    REJECT
}

/**
 * Lossless 90-degree step orientation metadata applied to source photos.
 * 静止画ソースに適用される90度単位の回転方向定義。
 */
@Serializable
enum class PhotoImageOrientation(val degrees: Int, val label: String) {
    DEG_0(0, "0°"),
    DEG_90_CW(90, "90° Right"),
    DEG_180(180, "180°"),
    DEG_90_CCW(270, "90° Left")
}

/**
 * Standard aspect-ratio presets for non-destructive Photo Page cropping.
 * フォトページの非破壊クロップで使用する標準アスペクト比プリセット。
 */
@Serializable
enum class PhotoCropRatio(val label: String, val aspectWidthToHeight: Float?) {
    AS_SHOT("As Shot", null),
    CUSTOM("Custom", null),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_1_1("1:1", 1f),
    RATIO_4_5("4:5", 4f / 5f),
    RATIO_2_3("2:3", 2f / 3f),
    RATIO_4_3("4:3", 4f / 3f)
}

/**
 * One-click creative photographic look profiles applied prior to primary grading.
 * プライマリ調整の前段に適用可能なフォトクリエイティブルック種別。
 */
@Serializable
enum class PhotoLookType(val displayName: String) {
    DEFAULT("Default (Original)"),
    BW("Black & White"),
    BRIGHT("Bright"),
    COOL("Cool"),
    DRAMATIC("Dramatic"),
    GOLD("Gold"),
    NATURAL("Natural"),
    RICH_CONTRAST("Rich Contrast"),
    ROSE("Rose"),
    VIBRANT("Vibrant"),
    WARM("Warm")
}

/**
 * 32-bit float Camera RAW / DNG development controls (Exposure EV, Kelvin WB, Highlight Recovery, Luma/Chroma NR).
 * 32bit浮動小数点ベースのCamera RAW／DNG現像パラメータ（露出EV・色温度・ハイライト復元・ノイズ低減等）。
 */
@Serializable
data class PhotoRawSettings(
    val decodeQuality: String = "Full",
    val whiteBalancePreset: String = "As Shot",
    val exposureEv: Float = 0f,        // -5.0 .. +5.0 EV (32-bit float)
    val highlightRecovery: Boolean = false,
    val colorTempKelvin: Float = 5600f,
    val tint: Float = 0f,
    val sharpness: Float = 10f,        // Sharpness = 10.0 is unity! / 10.0 が基準値（無変化）
    val noiseReductionLuma: Float = 0f,
    val noiseReductionChroma: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val colorBoost: Float = 0f,
    val saturation: Float = 50f,
    val lift: Float = 0f,
    val midtoneDetail: Float = 0f,
    val gain: Float = 1f,
    val contrast: Float = 1f
)

/**
 * Source-level spatial geometry transform (Zoom, Pan/Tilt, Rotation, Pitch/Yaw, Flip, Orientation) for stills.
 * 静止画ソース単位の幾何トランスフォーム設定（ズーム・パン・回転・ピッチ／ヨー・反転・向き）。
 */
@Serializable
data class PhotoSourceTransform(
    val enabled: Boolean = true,
    val zoomX: Float = 1f,
    val zoomY: Float = 1f,
    val zoomGang: Boolean = true,
    val panX: Float = 0f,
    val tiltY: Float = 0f,
    val rotationAngle: Float = 0f,
    val anchorX: Float = 0f,
    val anchorY: Float = 0f,
    val pitch: Float = 0f,
    val yaw: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val orientation: PhotoImageOrientation = PhotoImageOrientation.DEG_0
)

/**
 * Non-destructive edge cropping and aspect lock state bound to a photo grade version.
 * 写真グレードバージョンに紐付く非破壊クロップおよびアスペクト比ロック状態。
 */
@Serializable
data class PhotoSourceCropping(
    val enabled: Boolean = true,
    val ratio: PhotoCropRatio = PhotoCropRatio.AS_SHOT,
    val lockAspectRatio: Boolean = true,
    val cropLeft: Float = 0f,
    val cropRight: Float = 0f,
    val cropTop: Float = 0f,
    val cropBottom: Float = 0f,
    val cropSoftness: Float = 0f
)

/**
 * Photo Tab Primary Adjustments that map 1:1 with Color Page Node 1.
 * カラーページのノード1と1対1で双方向同期するフォトプライマリ色調整パラメータ。
 */
@Serializable
data class PhotoPrimaryAdjustments(
    val enabled: Boolean = true,
    val autoBalanced: Boolean = false,
    val temp: Float = 0f,              // -4000 .. +4000
    val tint: Float = 0f,              // -150 .. +150
    val lift: Float = 0f,              // -1.0 .. +1.0
    val gamma: Float = 0f,             // -1.0 .. +1.0
    val gain: Float = 1f,              // 0.01 .. 4.0 (1.00 = unity)
    val contrast: Float = 1f,          // 0.0 .. 2.0 (1.000 = unity)
    val pivot: Float = 0.435f,         // 0.0 .. 1.0 (0.435 = unity!)
    val midtoneDetails: Float = 0f,    // -100 .. +100
    val shadows: Float = 0f,           // -100 .. +100
    val highlights: Float = 0f,        // -100 .. +100
    val saturation: Float = 50f,       // 0 .. 100 (50.00 = unity!)
    val hue: Float = 50f,              // 0 .. 100 (50.00 = unity!)
    val colorBoost: Float = 0f         // -100 .. +100
)

/**
 * Complete named non-destructive Photo Grade Version stored on a [MediaPoolItem].
 * 1枚の静止画に対して複数保持できる非破壊現像・グレーディングバージョン。
 */
@Serializable
data class PhotoGradeVersion(
    val name: String = "Version 1",
    val rawSettings: PhotoRawSettings = PhotoRawSettings(),
    val sourceTransform: PhotoSourceTransform = PhotoSourceTransform(),
    val sourceCropping: PhotoSourceCropping = PhotoSourceCropping(),
    val sourceLookEnabled: Boolean = true,
    val sourceLook: PhotoLookType = PhotoLookType.DEFAULT,
    val sourceLookIntensity: Float = 100f,
    val adjustments: PhotoPrimaryAdjustments = PhotoPrimaryAdjustments(),
    val appliedEffects: List<AppliedEffectInstance> = emptyList(),
    val nodeGraph: ColorNodeGraph = ColorNodeGraph.defaultSingleNode()
)

/**
 * Filmstrip ordering attribute for a [PhotoAlbum].
 * フォトアルバム内のフィルムストリップ並び替えキー。
 */
@Serializable
enum class PhotoSortOrder(val label: String) {
    FILE_NAME("Clip Name"),
    DATE_ADDED("Date Added"),
    RATING("Rating"),
    COLOR_TAG("Clip Color")
}

/**
 * Live culling/rating/flag filter predicate applied to a [PhotoAlbum] view.
 * フォトアルバム表示に適用される選別状態・星評価・フラグ／クリップカラーの絞り込み条件。
 */
@Serializable
data class PhotoFilterCriteria(
    val enabled: Boolean = false,
    val picksOnly: Boolean = false,
    val hideRejected: Boolean = false,
    val minStars: Int = 0,
    val requiredFlagColor: String? = null,
    val requiredClipColor: String? = null
)

/**
 * Photo Album Container:
 * - Zero frame rate; preserves each still's native sensor dimensions & aspect ratio.
 * - Order is governed by `sortOrder` + `filterCriteria` rather than manual timeline frame offsets.
 *
 * フォトアルバムコンテナ:
 * - フレームレートを持たず、各静止画のネイティブセンサー解像度とアスペクト比を保持します。
 * - 表示順は `sortOrder` と `filterCriteria` によって決定論的に制御されます。
 */
@Serializable
data class PhotoAlbum(
    val id: String,
    val name: String,
    val photoMediaIds: List<String> = emptyList(),
    val sortOrder: PhotoSortOrder = PhotoSortOrder.FILE_NAME,
    val ascending: Boolean = true,
    val filterCriteria: PhotoFilterCriteria = PhotoFilterCriteria(),
    val selectedPhotoMediaId: String? = null
)

// ============================================================================
// PAGE 6: COLOR GRADING & 26-STEP NODE PIPELINE MODELS
// ページ6: カラーグレーディング＆26段ノードパイプラインモデル
// ============================================================================

/**
 * Primaries / gamut color spaces supported by Color Management, CST nodes, and per-node working space.
 * カラーマネジメント、CST（色空間変換）、およびノード単位の作業色空間で選択可能なカラースペース定義。
 */
@Serializable
enum class ResolveColorSpace(val displayName: String) {
    USE_TIMELINE("Use Timeline"),
    REC_709("Rec.709"),
    SRGB("sRGB"),
    REC_2020("Rec.2020"),
    DCI_P3_D65("P3-D65"),
    DAVINCI_WIDE_GAMUT("Studio Wide Gamut"),
    ACES_AP0("ACES (AP0)"),
    ACES_AP1("ACEScg / ACEScct (AP1)"),
    SONY_SGAMUT3_CINE("Camera IDT: S-Gamut3.Cine"),
    ARRI_WIDE_GAMUT_3("Camera IDT: AWG3"),
    ARRI_WIDE_GAMUT_4("Camera IDT: AWG4"),
    BMD_WIDE_GAMUT_GEN5("Camera IDT: BMD WG Gen 4/5"),
    CIE_XYZ("CIE 1931 XYZ"),
    HSV("HSV"),
    YUV("YUV"),
    CIE_LAB("CIE L*a*b*")
}

/**
 * Opto-electronic / electro-optical transfer functions (OETF / EOTF / Log / HDR PQ & HLG).
 * ガンマカーブ・Log伝達関数・HDR（ST2084 PQ / HLG）トランスファー特性定義。
 */
@Serializable
enum class ResolveGammaCurve(val displayName: String) {
    USE_TIMELINE("Use Timeline"),
    LINEAR("Linear"),
    REC_709_SCENE("Rec.709 (Scene)"),
    GAMMA_2_2("Gamma 2.2"),
    GAMMA_2_4("Gamma 2.4"),
    GAMMA_2_6("Gamma 2.6"),
    SRGB("sRGB"),
    DAVINCI_INTERMEDIATE("Studio Intermediate"),
    ACES_CCT("ACEScct"),
    ACES_CC("ACEScc"),
    ARRI_LOGC3("Camera IDT: LogC3"),
    ARRI_LOGC4("Camera IDT: LogC4"),
    SONY_SLOG3("Camera IDT: S-Log3"),
    BMD_FILM_GEN5("Camera IDT: BMD Film Gen 5"),
    CINEON_FILM_LOG("Cineon Film Log"),
    ST2084_PQ("ST2084 1000 nit (PQ)"),
    HLG("Rec.2100 HLG")
}

/**
 * HDR-to-SDR / cross-luminance rolloff curves used inside [ColorSpaceTransformSpec].
 * カラースペース変換（CST）時に適用されるトーンマッピング方式。
 */
@Serializable
enum class ToneMappingMethod(val displayName: String) {
    NONE("None"),
    DAVINCI("Studio Luminance"),
    LUMINANCE_MAPPING("Luminance Mapping"),
    SIMPLE("Simple")
}

/**
 * Out-of-gamut chroma compression strategies used inside [ColorSpaceTransformSpec].
 * 広色域から狭色域へ変換する際のガマットマッピング（彩度圧縮／クリッピング）方式。
 */
@Serializable
enum class GamutMappingMethod(val displayName: String) {
    NONE("None"),
    SATURATION_COMPRESSION("Saturation Compression"),
    FORWARD_OOTF("Clipping")
}

/**
 * Per-node Color Space Transform (CST) specification with chromatic adaptation, tone mapping, and gamut compression.
 * ノード内で任意の入力色空間・ガンマから出力色空間・ガンマへ数学的に変換するCST仕様。
 */
@Serializable
data class ColorSpaceTransformSpec(
    val enabled: Boolean = false,
    val inputColorSpace: ResolveColorSpace = ResolveColorSpace.USE_TIMELINE,
    val inputGamma: ResolveGammaCurve = ResolveGammaCurve.USE_TIMELINE,
    val outputColorSpace: ResolveColorSpace = ResolveColorSpace.USE_TIMELINE,
    val outputGamma: ResolveGammaCurve = ResolveGammaCurve.USE_TIMELINE,
    val toneMapping: ToneMappingMethod = ToneMappingMethod.DAVINCI,
    val maxInputNits: Float = 1000f,
    val maxOutputNits: Float = 100f,
    val gamutMapping: GamutMappingMethod = GamutMappingMethod.SATURATION_COMPRESSION,
    val saturationKnee: Float = 0.90f,
    val saturationMax: Float = 1.00f,
    val chromaticAdaptation: Boolean = true
)

/**
 * Topological node operator roles inside the Color Page Node Editor.
 * カラーノードエディタにおけるノード種別（シリアル・パラレル・レイヤー・アウトサイド・スプリッター・キーミキサー）。
 */
@Serializable
enum class ColorNodeType(val label: String, val shortcutHint: String) {
    SERIAL_CORRECTOR("Corrector", "Alt+S"),
    PARALLEL_MIXER("Parallel Mixer", "Alt+P"),
    LAYER_MIXER("Layer Mixer", "Alt+L"),
    OUTSIDE_NODE("Outside", "Alt+O"),
    SPLITTER_COMBINER("Splitter/Combiner", "Alt+Y"),
    KEY_MIXER("Key Mixer", "Alt+K")
}

/**
 * 3-channel decomposition space for [ColorNodeType.SPLITTER_COMBINER] nodes.
 * スプリッター／コンバイナーノードで3系統に分解・再結合するチャンネル空間。
 */
@Serializable
enum class SplitterChannelMode(val label: String) {
    RGB("RGB"),
    YUV("YUV"),
    HSL("HSL"),
    LAB("LAB")
}

/**
 * Alpha/matte boolean combination algebra for [ColorNodeType.KEY_MIXER] nodes.
 * キーミキサーノードで複数のアルファマットを合成する演算モード。
 */
@Serializable
enum class KeyMixerMode(val label: String) {
    ADD("Add"),
    SUBTRACT("Subtract"),
    INTERSECT("Intersect"),
    MAX("Max"),
    MIN("Min")
}

/**
 * Active sub-tab in the Color Page Curves palette (`Custom` YRGB + 6 HSL/Luma/Sat secondary curves + `Soft Clip`).
 * カラーページ「カーブ」パレットの表示モード（カスタムYRGB・各種セカンダリカーブ・ソフトクリップ）。
 */
@Serializable
enum class CurvePaletteMode(val label: String) {
    CUSTOM("Custom"),
    HUE_VS_HUE("Hue vs Hue"),
    HUE_VS_SAT("Hue vs Sat"),
    HUE_VS_LUM("Hue vs Lum"),
    LUM_VS_SAT("Lum vs Sat"),
    SAT_VS_SAT("Sat vs Sat"),
    SAT_VS_LUM("Sat vs Lum"),
    SOFT_CLIP("Soft Clip")
}

/**
 * Active sub-mode in the Blur / Sharpen / Mist palette.
 * ブラー／シャープ／ミストパレットの動作モード。
 */
@Serializable
enum class BlurPaletteMode(val label: String) {
    BLUR("Blur"),
    SHARPEN("Sharpen"),
    MIST("Mist")
}

/**
 * Secondary keyer selection domain (`HSL`, `RGB`, `LUM`, or `3D` color-volume swatches).
 * セカンダリ・クオリファイアの色抽出モード（HSL・RGB・輝度LUM・3Dボクセルスウォッチ）。
 */
@Serializable
enum class QualifierMode(val label: String) {
    HSL("HSL"),
    RGB("RGB"),
    LUM("LUM"),
    THREE_D("3D")
}

/**
 * 2D mesh coordinate system in the Color Warper palette (polar `Hue - Saturation` or Cartesian `Chroma - Luma`).
 * カラーワーパーの2次元メッシュ座標系（極座標の色相-彩度、または直交座標のクロマ-輝度）。
 */
@Serializable
enum class ColorWarperMode(val label: String) {
    HUE_SAT("Hue - Saturation"),
    CHROMA_LUMA("Chroma - Luma")
}

/**
 * Photometric exposure, saturation, chromaticity offset, and EV boundary for a single HDR grading zone.
 * HDRパレット内の単一測光ゾーンの露出（EV）・彩度・色度オフセット・ロールオフ境界定義。
 */
@Serializable
data class HdrZoneSpec(
    val exposure: Float = 0f,      // -4.00 .. +4.00 EV
    val saturation: Float = 1f,    // 0.00 .. 2.00 (1.00 = unity)
    val colorX: Float = 0f,        // -1.00 .. +1.00 wheel X
    val colorY: Float = 0f,        // -1.00 .. +1.00 wheel Y
    val falloff: Float = 0.25f,    // 0.05 .. 1.00 zone rolloff
    val zoneBoundaryEv: Float = 0f // Photometric EV boundary
)

/**
 * Full HDR Grade Palette state: Global wheel + 6 overlapping photometric zones (Black, Dark, Shadow, Light, Highlight, Specular).
 * HDRパレット全体の設定（Global および Black〜Specular の6つのオーバーラップ測光ゾーン）。
 */
@Serializable
data class HdrPaletteSpec(
    val global: HdrZoneSpec = HdrZoneSpec(),
    val black: HdrZoneSpec = HdrZoneSpec(zoneBoundaryEv = -4.0f, falloff = 0.20f),
    val dark: HdrZoneSpec = HdrZoneSpec(zoneBoundaryEv = -1.5f, falloff = 0.20f),
    val shadow: HdrZoneSpec = HdrZoneSpec(zoneBoundaryEv = 1.0f, falloff = 0.22f),
    val light: HdrZoneSpec = HdrZoneSpec(zoneBoundaryEv = -1.0f, falloff = 0.22f),
    val highlight: HdrZoneSpec = HdrZoneSpec(zoneBoundaryEv = 1.5f, falloff = 0.20f),
    val specular: HdrZoneSpec = HdrZoneSpec(zoneBoundaryEv = 4.0f, falloff = 0.20f),
    val temp: Float = 0f,
    val tint: Float = 0f,
    val hue: Float = 0f,
    val contrast: Float = 1f,
    val pivotEv: Float = 0f,
    val midtoneDetail: Float = 0f,
    val blackOffset: Float = 0f
)

/**
 * Displaced or pinned control vertex on a 2D [ColorWarperSpec] spiderweb/grid mesh.
 * カラーワーパーの2Dスパイダーウェブ／グリッド上の制御点変位およびピン固定フラグ。
 */
@Serializable
data class WarperMeshPoint(
    val ring: Int,
    val spoke: Int,
    val dAngleOrChroma: Float = 0f,
    val dRadiusOrLuma: Float = 0f,
    val pinned: Boolean = false
)

/**
 * 2D Color Warper mesh configuration for both polar Hue-Saturation and Chroma-Luma grids.
 * カラーワーパーの極座標（色相×彩度）およびクロマ×輝度メッシュ設定。
 */
@Serializable
data class ColorWarperSpec(
    val mode: ColorWarperMode = ColorWarperMode.HUE_SAT,
    val gridSpokes: Int = 12,
    val gridRings: Int = 6,
    val points: List<WarperMeshPoint> = emptyList(),
    val chromaAxisAngleDeg: Float = 0f,
    val chromaColumns: Int = 9,
    val lumaRows: Int = 5,
    val chromaLumaPoints: List<WarperMeshPoint> = emptyList(),
    val lowRange: Float = 0f,
    val highRange: Float = 100f
)

/**
 * Sampled RGB sphere stroke in the 3D Qualifier (`isSubtract = true` carves out matte regions).
 * 3DクオリファイアでサンプリングされたRGB色空間球体スウォッチ（加算／減算マット対応）。
 */
@Serializable
data class Qualifier3DSwatch(
    val r: Float,
    val g: Float,
    val b: Float,
    val radius: Float = 0.14f,
    val softness: Float = 0.08f,
    val isSubtract: Boolean = false
)

/**
 * Input / Output / Node spatial sizing and blanking specification on the Color Page.
 * カラーページの入力サイジング・出力サイジングおよびブランキング（黒帯マスク）仕様。
 */
@Serializable
data class ColorSizingSpec(
    val pan: Float = 0f,
    val tilt: Float = 0f,
    val zoom: Float = 1f,
    val rotate: Float = 0f,
    val widthScale: Float = 1f,
    val heightScale: Float = 1f,
    val pitch: Float = 0f,
    val yaw: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val blankingTop: Float = 0f,
    val blankingBottom: Float = 0f,
    val blankingLeft: Float = 0f,
    val blankingRight: Float = 0f
) {
    /**
     * Returns true when all sizing transforms and blanking margins are at unity/zero within [eps].
     * 全サイジング変形およびブランキングが初期値（無変化）であるかを高速判定します。
     */
    fun isIdentity(eps: Float = 1e-4f): Boolean =
        kotlin.math.abs(pan) <= eps &&
            kotlin.math.abs(tilt) <= eps &&
            kotlin.math.abs(zoom - 1f) <= eps &&
            kotlin.math.abs(rotate) <= eps &&
            kotlin.math.abs(widthScale - 1f) <= eps &&
            kotlin.math.abs(heightScale - 1f) <= eps &&
            kotlin.math.abs(pitch) <= eps &&
            kotlin.math.abs(yaw) <= eps &&
            !flipH && !flipV &&
            blankingTop <= eps && blankingBottom <= eps && blankingLeft <= eps && blankingRight <= eps
}

/**
 * Multi-clip Color Group owning shared `Pre-Clip` and `Post-Clip` node graphs evaluated around each member clip's grade.
 * 複数クリップに共通の「グループプリクリップ」「グループポストクリップ」ノードグラフを適用するカラーグループ。
 */
@Serializable
data class ColorGroup(
    val id: String,
    val name: String,
    val preClipGraph: ColorNodeGraph = ColorNodeGraph.defaultSingleNode(),
    val postClipGraph: ColorNodeGraph = ColorNodeGraph.defaultSingleNode()
)

/**
 * Geometric mask primitive types in the Color Page Power Window palette.
 * パワーウィンドウの幾何マスク形状種別（リニア・円形・ポリゴン・Bスプライン曲線・グラデーション）。
 */
@Serializable
enum class PowerWindowShape(val label: String) {
    LINEAR("Linear"),
    CIRCLE("Circle"),
    POLYGON("Polygon"),
    CURVE("Curve"),
    GRADIENT("Gradient")
}

/**
 * Power Window spatial mask specification with inside/outside feathering, 3D pitch/yaw, and subtract-mask support.
 * パワーウィンドウの空間マスク仕様（内側／外側ソフトネス・3D回転・減算マスク・自由頂点対応）。
 */
@Serializable
data class PowerWindowSpec(
    val enabled: Boolean = false,
    val shape: PowerWindowShape = PowerWindowShape.CIRCLE,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val sizeX: Float = 0.35f,
    val sizeY: Float = 0.35f,
    val aspect: Float = 50f,
    val pan: Float = 0f,
    val tilt: Float = 0f,
    val rotate: Float = 0f,
    val softness: Float = 12f,
    val opacity: Float = 100f,
    val invert: Boolean = false,
    val id: String = "win_1",
    val insideSoftness: Float = -1f,
    val outsideSoftness: Float = -1f,
    val softEdge1: Float = -1f,
    val softEdge2: Float = -1f,
    val softEdge3: Float = -1f,
    val softEdge4: Float = -1f,
    val isSubtractMask: Boolean = false,
    val pitch: Float = 0f,
    val yaw: Float = 0f,
    val points: List<CurveControlPoint> = emptyList()
)

/**
 * Window SAD tracker & clip stabilizer state on the Color Page Tracker palette.
 * カラーページ「トラッカー」パレットのウィンドウ追従オフセットおよびスタビライザー設定。
 */
@Serializable
data class ColorTrackerSpec(
    val mode: String = "Window", // Window, Stabilizer, FX
    val panEnabled: Boolean = true,
    val tiltEnabled: Boolean = true,
    val zoomEnabled: Boolean = true,
    val rotateEnabled: Boolean = true,
    val perspective3D: Boolean = false,
    val frameMode: Boolean = false, // false = Clip, true = Frame
    val stabilizerMode: String = "Perspective", // Perspective, Similarity, Translation
    val cameraLock: Boolean = false,
    val stabilizeZoom: Boolean = true,
    val smooth: Float = 0.25f,
    val strength: Float = 1.0f,
    val trackedCenterOffsets: Map<Long, CurveControlPoint> = emptyMap()
)

/**
 * HSL / RGB / Luma / 3D secondary keyer and Matte Finesse (Clean Black/White, Blur, In/Out Ratio, Despill) parameters.
 * HSL／RGB／輝度／3Dクオリファイアの色域抽出パラメータおよびマットフィネス（エッジ調整・デスピル）設定。
 */
@Serializable
data class HslQualifierSpec(
    val enabled: Boolean = false,
    val hueCenter: Float = 20f,       // 0..360 (Skin tone ~20 deg)
    val hueWidth: Float = 35f,
    val hueSoftness: Float = 10f,
    val satLow: Float = 15f,          // 0..100
    val satHigh: Float = 100f,
    val satSoftness: Float = 10f,
    val lumLow: Float = 10f,          // 0..100
    val lumHigh: Float = 95f,
    val lumSoftness: Float = 10f,
    val denoise: Float = 0f,
    val cleanBlack: Float = 0f,
    val cleanWhite: Float = 0f,
    val blurRadius: Float = 0f,
    val invert: Boolean = false,
    // Extended Qualifier Modes (HSL / RGB / LUM / 3D) & Matte Finesse / 拡張モード・マットフィネス
    val mode: QualifierMode = QualifierMode.HSL,
    val hueEnabled: Boolean = true,
    val satEnabled: Boolean = true,
    val lumEnabled: Boolean = true,
    val hueSymmetry: Float = 0f,
    val satLowSoft: Float = -1f,
    val satHighSoft: Float = -1f,
    val lumLowSoft: Float = -1f,
    val lumHighSoft: Float = -1f,
    val redLow: Float = 0f, val redHigh: Float = 100f, val redSoft: Float = 10f,
    val greenLow: Float = 0f, val greenHigh: Float = 100f, val greenSoft: Float = 10f,
    val blueLow: Float = 0f, val blueHigh: Float = 100f, val blueSoft: Float = 10f,
    val swatches3D: List<Qualifier3DSwatch> = emptyList(),
    val preFilter: Float = 0f,
    val blackClip: Float = 0f,
    val whiteClip: Float = 100f,
    val inOutRatio: Float = 0f,
    val postFilter: Float = 0f,
    val despill: Float = 0f
)

/**
 * Subtractive density, saturation, and hue vector for a single hue sector in [ColorSliceSpec].
 * カラースライス内の単一色相ベクトル（減法混色フィルム濃度 Density・彩度・色相シフト）。
 */
@Serializable
data class ColorSliceVector(
    val density: Float = 0f,     // -1.0 .. +1.0 (subtractive filmic density!)
    val saturation: Float = 0f,  // -1.0 .. +1.0 (0.0 = 1.00 UI unity)
    val hueShift: Float = 0f,    // -1.0 .. +1.0
    val centerShift: Float = 0f  // -1.0 .. +1.0 slice qualifying center shift
)

/**
 * 7 paddles in ColorSlice (Red, Skin, Yellow, Green, Cyan, Blue, Magenta) plus global subtractive density & saturation controls.
 * 7系統の色相スライス（赤・スキントーン・黄・緑・シアン・青・マゼンタ）とグローバル減法彩度・濃度設定。
 */
@Serializable
data class ColorSliceSpec(
    val center: Float = 0f,
    val globalSat: Float = 0f,
    val red: ColorSliceVector = ColorSliceVector(),
    val skin: ColorSliceVector = ColorSliceVector(),
    val yellow: ColorSliceVector = ColorSliceVector(),
    val green: ColorSliceVector = ColorSliceVector(),
    val cyan: ColorSliceVector = ColorSliceVector(),
    val blue: ColorSliceVector = ColorSliceVector(),
    val magenta: ColorSliceVector = ColorSliceVector(),
    val globalDensity: Float = 0f,
    val denDepth: Float = 0f,
    val satBalance: Float = 0f,
    val satDepth: Float = 0f,
    val globalHue: Float = 0f,
    val skinClean: Float = 0f,
    val skinUndertone: Float = 0f,
    val skinTan: Float = 0f,
    val soloHighlightSlice: String = ""
)

/**
 * 2D control knot `(x, y)` with optional cubic tangent vectors used across Curves, B-Spline Windows, Masks, and Annotations.
 * カーブ・Bスプラインウィンドウ・マスク・手描き注釈で共通利用される2次元制御点と接線ベクトル。
 */
@Serializable
data class CurveControlPoint(
    val x: Float,
    val y: Float,
    val inTangentX: Float = 0f,
    val inTangentY: Float = 0f,
    val outTangentX: Float = 0f,
    val outTangentY: Float = 0f
)

/**
 * American Society of Cinematographers Color Decision List (ASC CDL) Slope / Offset / Power / Saturation tuple.
 * ASC CDL（Slope・Offset・Power・Saturation）標準10パラメータ仕様。
 */
@Serializable
data class AscCdlSpec(
    val slopeR: Float = 1f,
    val slopeG: Float = 1f,
    val slopeB: Float = 1f,
    val offsetR: Float = 0f,
    val offsetG: Float = 0f,
    val offsetB: Float = 0f,
    val powerR: Float = 1f,
    val powerG: Float = 1f,
    val powerB: Float = 1f,
    val saturation: Float = 1f
)

/**
 * Single Node in the Color Node Graph (26-step intra-node evaluation order).
 * Unity values:
 * - Lift = (0,0,0,0), Gamma = (0,0,0,0), Gain = (1,1,1,1), Offset = (25,25,25) [0 delta]
 * - Contrast = 1.000, Pivot = 0.435
 * - Saturation = 50.00, Hue = 50.00, Lum Mix = 100.00
 * - Blur Radius = 0.50 (<0.50 sharpens, >0.50 blurs)
 * - Key Output Gain = 1.00, Key Output Offset = 0.00
 *
 * カラーノードグラフ内の単一ノードモデル（ノード内26段階の厳密な信号処理順で評価）。
 * 基準値（無変化値）: Gain=1.0, Offset=25.0, Contrast=1.0, Pivot=0.435, Sat/Hue=50.0, BlurRadius=0.50。
 */
@Serializable
data class ColorNode(
    val id: String,
    val nodeNumber: Int = 1,
    val label: String = "",
    val nodeColor: String = "",
    val type: ColorNodeType = ColorNodeType.SERIAL_CORRECTOR,
    val enabled: Boolean = true,
    val gridX: Float = 200f,
    val gridY: Float = 90f,
    // Step 3: Spatial NR / 空間的ノイズリダクション
    val spatialNrLuma: Float = 0f,
    val spatialNrChroma: Float = 0f,
    // Step 9-12: Shadows/Highlights, Midtone Detail, Color Boost, Temp/Tint / 基本トーン・色温度
    val shadows: Float = 0f,
    val highlights: Float = 0f,
    val midtoneDetail: Float = 0f,
    val colorBoost: Float = 0f,
    val temp: Float = 0f,
    val tint: Float = 0f,
    // Step 13: HDR Global Exposure & 6 Photometric Zones (Black, Dark, Shadow, Light, Highlight, Specular)
    val hdrGlobalExp: Float = 0f,
    val hdrBlackExp: Float = 0f,
    val hdrDarkExp: Float = 0f,
    val hdrShadowExp: Float = 0f,
    val hdrLightExp: Float = 0f,
    val hdrHighlightExp: Float = 0f,
    val hdrSpecularExp: Float = 0f,
    val hdrPalette: HdrPaletteSpec = HdrPaletteSpec(),
    // Step 14: Primaries Lift / Gamma / Gain (Master Y + RGB) & Exact ASC CDL SOP+Sat
    val liftY: Float = 0f, val liftR: Float = 0f, val liftG: Float = 0f, val liftB: Float = 0f,
    val gammaY: Float = 0f, val gammaR: Float = 0f, val gammaG: Float = 0f, val gammaB: Float = 0f,
    val gainY: Float = 1f, val gainR: Float = 1f, val gainG: Float = 1f, val gainB: Float = 1f,
    val lumMix: Float = 100f, // 0..100 (100 = scene-referred YRGB luminance mix; 0 = pure RGB)
    val ascCdl: AscCdlSpec? = null,
    // Step 15: Contrast & Pivot / コントラスト・ピボット
    val contrast: Float = 1f,
    val pivot: Float = 0.435f,
    // Step 16: Custom YRGB Curves + 5 Secondary HSL/Luma/Sat Curves + Per-Channel Intensity / 各種カーブ
    val curveMode: CurvePaletteMode = CurvePaletteMode.CUSTOM,
    val curveGangYrgb: Boolean = true,
    val curveIntensityY: Float = 100f,
    val curveIntensityR: Float = 100f,
    val curveIntensityG: Float = 100f,
    val curveIntensityB: Float = 100f,
    val customCurveLuma: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f)),
    val customCurveR: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f)),
    val customCurveG: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f)),
    val customCurveB: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f)),
    val hueVsHueCurve: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f)),
    val hueVsSatCurve: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f)),
    val hueVsLumCurve: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f)),
    val lumVsSatCurve: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f)),
    val satVsSatCurve: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f)),
    val satVsLumCurve: List<CurveControlPoint> = listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f)),
    // Step 17: Log Controls + Offset (ignores Lum Mix!) / Logホイール・オフセット
    val offsetR: Float = 25f, val offsetG: Float = 25f, val offsetB: Float = 25f, // 25.00 = unity in UI!
    val logShadowR: Float = 0f, val logShadowG: Float = 0f, val logShadowB: Float = 0f,
    val logMidtoneR: Float = 0f, val logMidtoneG: Float = 0f, val logMidtoneB: Float = 0f,
    val logHighlightR: Float = 0f, val logHighlightG: Float = 0f, val logHighlightB: Float = 0f,
    val logLowRange: Float = 0.33f,
    val logHighRange: Float = 0.55f,
    // Step 18: Hue & Saturation / 色相・彩度
    val hue: Float = 50f,        // 50.00 = unity (0..100)
    val saturation: Float = 50f, // 50.00 = unity (0..100)
    // Step 19: 1D/3D LUT (.cube) & Color Space Transform (CST) / LUT・色空間変換
    val lutName: String = "",
    val lutPathOrBuiltInId: String = "",
    val cst: ColorSpaceTransformSpec = ColorSpaceTransformSpec(),
    // Step 21: ColorSlice & Color Warper (Global + 2D Hue-Sat / Chroma-Luma Mesh) / カラースライス・ワーパー
    val colorSlice: ColorSliceSpec = ColorSliceSpec(),
    val warperHueShift: Float = 0f,
    val warperChromaScale: Float = 1f,
    val colorWarper: ColorWarperSpec = ColorWarperSpec(),
    // Step 22: RGB Mixer / RGBチャンネルミキサー
    val rgbOutRR: Float = 1f, val rgbOutRG: Float = 0f, val rgbOutRB: Float = 0f,
    val rgbOutGR: Float = 0f, val rgbOutGG: Float = 1f, val rgbOutGB: Float = 0f,
    val rgbOutBR: Float = 0f, val rgbOutBG: Float = 0f, val rgbOutBB: Float = 1f,
    val rgbMonochrome: Boolean = false,
    val rgbPreserveLuminance: Boolean = true,
    // Step 23: Soft Clip (Master + Unlinked R/G/B + Low/High Softness) / ソフトクリップ
    val softClipLow: Float = 0f,
    val softClipHigh: Float = 0f,
    val softClipGangRgb: Boolean = true,
    val softClipLowSoft: Float = 1f,
    val softClipHighSoft: Float = 1f,
    val softClipLowR: Float = 0f, val softClipLowG: Float = 0f, val softClipLowB: Float = 0f,
    val softClipHighR: Float = 0f, val softClipHighG: Float = 0f, val softClipHighB: Float = 0f,
    // Step 24: Blur / Sharpen / Mist (0.50 Radius = unity!) / ブラー・シャープ・ミスト
    val blurMode: BlurPaletteMode = BlurPaletteMode.BLUR,
    val blurGangRgb: Boolean = true,
    val blurRadius: Float = 0.50f,
    val blurRadiusR: Float = 0.50f,
    val blurRadiusG: Float = 0.50f,
    val blurRadiusB: Float = 0.50f,
    val blurHvRatio: Float = 0.50f,
    val blurScaling: Float = 0.25f,
    val sharpenCoringSoftness: Float = 0f,
    val sharpenLevel: Float = 0f,
    val blurMix: Float = 100f,
    // Step 25: Node Sizing / ノード単位の空間サイジング
    val nodeZoom: Float = 1f,
    val nodePan: Float = 0f,
    val nodeTilt: Float = 0f,
    val nodeRotate: Float = 0f,
    val nodeWidthScale: Float = 1f,
    val nodeHeightScale: Float = 1f,
    val nodePitch: Float = 0f,
    val nodeYaw: Float = 0f,
    val nodeFlipH: Boolean = false,
    val nodeFlipV: Boolean = false,
    // Qualifiers, Multi-Window Stack & Step 26 Key Input / Key Output / クオリファイア・パワーウィンドウ・キー入出力
    val qualifier: HslQualifierSpec = HslQualifierSpec(),
    val powerWindow: PowerWindowSpec = PowerWindowSpec(),
    val extraPowerWindows: List<PowerWindowSpec> = emptyList(),
    val keyInputGain: Float = 1f,
    val keyInputOffset: Float = 0f,
    val keyInputInvert: Boolean = false,
    val keyInputBlur: Float = 0f,
    val keyOutputGain: Float = 1f,
    val keyOutputOffset: Float = 0f,
    val keyOutputInvert: Boolean = false,
    val qualifierKeyGain: Float = 1f,
    val qualifierKeyOffset: Float = 0f,
    val keyMixerMode: KeyMixerMode = KeyMixerMode.ADD,
    // Layer Mixer Composite Mode, Channel Enables, Node Working Space, Shared Node & Studio FX
    val layerCompositeMode: CompositeMode = CompositeMode.NORMAL,
    val enableChannel1: Boolean = true,
    val enableChannel2: Boolean = true,
    val enableChannel3: Boolean = true,
    val nodeColorSpace: ResolveColorSpace = ResolveColorSpace.USE_TIMELINE,
    val nodeGamma: ResolveGammaCurve = ResolveGammaCurve.USE_TIMELINE,
    val splitterMode: SplitterChannelMode = SplitterChannelMode.RGB,
    val sharedNodeId: String? = null,
    val nodeCacheMode: String = "Auto", // Auto, On, Off
    val editableSplines: Boolean = false,
    val hslCurveInputIntensity: Float = 100f,
    val hslCurveOutputIntensity: Float = 100f,
    val tracker: ColorTrackerSpec = ColorTrackerSpec(),
    val rawExposureEv: Float = 0f,
    val rawColorTemp: Float = 5600f,
    val rawTint: Float = 0f,
    val rawSharpness: Float = 10f,
    val rawHighlightRecovery: Boolean = false,
    val spatialNrMode: String = "Better", // Faster, Better, Enhanced
    val spatialNrRadius: String = "Small", // Small, Medium, Large
    val nodeEffects: List<AppliedEffectInstance> = emptyList(),
    val isLocked: Boolean = false,
    val useOfxAlpha: Boolean = false
)

/**
 * Directed RGB (`isKeyChannel = false`) or Alpha Key (`isKeyChannel = true`) pipe connecting nodes in [ColorNodeGraph].
 * カラーノードグラフ内のノード間を結ぶ有向エッジ（緑色RGBパイプまたは青色アルファキーパイプ）。
 */
@Serializable
data class ColorGraphConnection(
    val id: String,
    val fromNodeId: String, // "source" for graph RGB input, or node.id
    val toNodeId: String,   // "output" for graph RGB output, or node.id
    val isKeyChannel: Boolean = false, // false = Green RGB pipe, true = Blue Key/Alpha pipe
    val inputSlotIndex: Int = 0,       // For Parallel/Layer Mixer: higher index = lower visual port (bottom input highest priority on Layer Mixer!)
    val fromChannelSlot: Int = 0       // For Splitter/Combiner 3-channel routing (0=R/Y/H, 1=G/U/S, 2=B/V/L)
)

/**
 * Complete directed acyclic Color Node Graph for a clip, group pre/post stage, timeline, or photo version.
 * クリップ・グループ前後段・タイムライン・フォトバージョンに保持されるカラーノードグラフ全体。
 */
@Serializable
data class ColorNodeGraph(
    val nodes: List<ColorNode> = emptyList(),
    val connections: List<ColorGraphConnection> = emptyList(),
    val selectedNodeId: String = "node_01",
    val bypassAllGrades: Boolean = false,
    val hasAlphaOutput: Boolean = false
) {
    /**
     * Disconnected node invariant:
     * Any single disconnected node in the Color Node Editor disables the clip's entire grade!
     * (Key Mixer nodes connect exclusively via Blue Key pipes rather than Green RGB pipes.)
     *
     * 未接続ノード不変条件の検証:
     * グラフ内に未接続ノードが1つでも存在する場合、クリップ全体のグレード評価をバイパスします
     * （キーミキサーは青色キーパイプのみで接続判定を行います）。
     */
    fun hasDisconnectedNode(): Boolean {
        if (nodes.isEmpty()) return false
        for (node in nodes) {
            if (node.type == ColorNodeType.KEY_MIXER) {
                val hasKeyIn = connections.any { it.isKeyChannel && it.toNodeId == node.id }
                val hasKeyOut = connections.any { it.isKeyChannel && it.fromNodeId == node.id }
                if (!hasKeyIn || !hasKeyOut) return true
            } else {
                val hasRgbIn = connections.any { !it.isKeyChannel && it.toNodeId == node.id }
                val hasAnyOut = connections.any { it.fromNodeId == node.id }
                if (!hasRgbIn || !hasAnyOut) return true
            }
        }
        return false
    }

    companion object {
        fun defaultSingleNode(): ColorNodeGraph = ColorNodeGraph(
            nodes = listOf(ColorNode(id = "node_01", nodeNumber = 1, gridX = 180f, gridY = 85f)),
            connections = listOf(
                ColorGraphConnection(id = "c_in_1", fromNodeId = "source", toNodeId = "node_01"),
                ColorGraphConnection(id = "c_1_out", fromNodeId = "node_01", toNodeId = "output")
            ),
            selectedNodeId = "node_01"
        )
    }
}

/**
 * Captured reference still & [ColorNodeGraph] grade preset stored in the Color Page Gallery / PowerGrade albums.
 * カラーページの「ギャラリー」（スチルアルバム／パワーグレード）に保存される参照静止画とノードグラフ。
 */
@Serializable
data class GalleryStill(
    val id: String,
    val label: String,
    val timecode: String,
    val albumName: String = "Stills 1",
    val isPowerGrade: Boolean = false,
    val notes: String = "",
    val sourceMediaId: String? = null,
    val sourceFrameOffset: Long = 0L,
    val nodeGraph: ColorNodeGraph,
    val thumbWidth: Int = 0,
    val thumbHeight: Int = 0,
    val previewArgbThumb: List<Int> = emptyList()
)

/**
 * Real-time broadcast and colorimetric Video Scope instruments available across Media, Cut, Edit, Color, and Photo pages.
 * リアルタイム描画されるビデオスコープ種別（パレード・波形・ベクトルスコープ・ヒストグラム・CIE色度図）。
 */
@Serializable
enum class ScopeViewType(val displayName: String) {
    PARADE("Parade"),
    WAVEFORM("Waveform"),
    VECTORSCOPE("Vectorscope"),
    HISTOGRAM("Histogram"),
    CIE_CHROMATICITY("CIE 1931 xy"),
    CIE_1976_UV("CIE 1976 u'v'")
}
