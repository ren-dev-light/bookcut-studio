package io.github.bookcut.studio.engine.fusion

import io.github.bookcut.studio.core.model.AnimCurveModifierSpec
import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.FusionPipe
import io.github.bookcut.studio.core.model.FusionPortRole
import io.github.bookcut.studio.core.model.KeyframePoint
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Metadata entry for the VFX `Shift+Space` Select Tool modal, Effects Library, and Quick Tool Bar.
 *
 * `Shift+Space` ツール選択モーダル・エフェクトライブラリ・クイックツールバー用のノード定義メタデータ。
 */
data class FusionToolSpec(
    val id: String,
    val label: String,
    val shortCode: String,
    val category: String,
    val nodeType: FusionNodeType,
    val extraParams: Map<String, Float> = emptyMap(),
    val keywords: String = ""
)

/**
 * BookCut Studio VFX 32-Bit Float Linear-Light Node Graph, 3D & Particle Compositing Core (`engine/fusion`).
 *
 * Defines the complete 73-entry tool catalog ([FusionFlowEngine.ALL_TOOLS]), resolution-independent
 * concatenated 2D affine transforms (`Affine2D`), premultiplied 32-bit float RGBA image planes
 * (`FusionImage`), reference-counted DAG evaluation ([FusionFlowEngine.evaluateComposition]),
 * bidirectional Edit `Text+` synchronization, identity passthrough detection, and cycle-safe graph
 * splicing, wiring, and deletion.
 *
 * Sibling files in `engine/fusion` implement animation splines, expressions & the 59-node dispatcher
 * (`FusionAnimAndNodeDispatcher.kt`), I/O, generators & 5-element `Text+` typography
 * (`FusionIoGeneratorsAndTextNodes.kt`), color, Porter-Duff Merge, transform & perspective/mesh warps
 * (`FusionColorTransformAndWarpNodes.kt`), optical filters, chroma/luma keyers, SDF/B-spline masks,
 * trackers & macros (`FusionFilterKeyerTrackerAndMacroNodes.kt`), and the Z-buffered 3D Blinn-Phong
 * rasterizer & Lagrangian particle simulator (`Fusion3DParticlesAndRasterHelpers.kt`).
 *
 * BookCut Studio VFX 32bit浮動小数点リニアライト・ノードコンポジット／3D／パーティクル統合コア (`engine/fusion`)。
 * - プリマルチプライド 32bit float RGBA パイプライン (`FusionImage`) と、連続する `Transform` / `Merge` 行列を
 *   単一のリサンプリングパスへ遅延結合する 2D アフィン変換 (`Affine2D`) を中核に据えています。
 * - 黄色プライマリ入力 (`YELLOW_PRIMARY_BG`) がキャンバス解像度を厳密に決定し、青エフェクトマスク・ピンクガベージマスク・
 *   白プリマスク・マゼンタ3D/パーティクル配管を含む全59ノード種別＋14サブツールを欠落なく評価します。
 * - 下流コンシューマ参照カウントによる4K中間バッファ即時解放、未変更コンポジションのゼロ割当パススルー、
 *   および閉路（サイクル）検証付きノード挿入・スプライス・削除APIを提供します。
 */
object FusionFlowEngine {

    internal const val EPS = 1e-5f

    // Sub-tool numeric codes stored in `FusionNode.extraParams["subTool"]` for tools sharing a host enum
    const val SUBTOOL_PLASMA = 1f
    const val SUBTOOL_MANDELBROT = 2f
    const val SUBTOOL_DAY_SKY = 3f
    const val SUBTOOL_COLOR_GAIN = 1f
    const val SUBTOOL_GAMUT = 2f
    const val SUBTOOL_OCIO_COLOR_SPACE = 3f
    const val SUBTOOL_WHITE_BALANCE = 4f
    const val SUBTOOL_UNSHARP_MASK = 1f
    const val SUBTOOL_LIGHT_RAYS = 1f
    const val SUBTOOL_TEXT_3D = 10f
    const val SUBTOOL_DIRECTIONAL_LIGHT = 11f
    const val SUBTOOL_AMBIENT_LIGHT = 12f
    const val SUBTOOL_P_BOUNCE = 20f
    const val SUBTOOL_P_KILL = 21f

    internal val BUILTIN_ANIMATED_FIELDS: Set<String> = setOf(
        "blend", "mergeSubtractiveAdditive", "mergeAlphaGain", "mergeBurnIn",
        "centerX", "centerY", "size", "sizeY", "pivotX", "pivotY", "angle",
        "cornerTopLeftX", "cornerTopLeftY", "cornerTopRightX", "cornerTopRightY",
        "cornerBottomLeftX", "cornerBottomLeftY", "cornerBottomRightX", "cornerBottomRightY",
        "ccLift", "ccGamma", "ccContrast", "ccBrightness", "ccSaturation", "ccHueShift",
        "textSize", "textTracking", "textWriteOnStart", "textWriteOnEnd", "textOutlineWidth",
        "textBackgroundOpacity", "textBackgroundCornerRadius", "textBackgroundPaddingX", "textBackgroundPaddingY",
        "textOuterOutlineWidth",
        "colorR", "colorG", "colorB", "colorA",
        "blurSize", "glowStrength", "noiseDetail", "noiseContrast", "noiseSeetheRate",
        "keyColorR", "keyColorG", "keyColorB", "keyTolerance", "keySoftness", "keySpillSuppression",
        "maskWidth", "maskHeight", "maskCornerRadius", "maskBorderWidth", "maskSoftEdge",
        "speedFactor"
    )

    /**
     * Complete VFX Node Tool Catalog (all 59 `FusionNodeType`s + 14 named sub-tools).
     * 全59種の `FusionNodeType` と14種の名前付きサブツールを網羅するVFXツールカタログ。
     */
    val ALL_TOOLS: List<FusionToolSpec> = listOf(
        // I/O
        FusionToolSpec("media_in", "MediaIn", "MIn", "I/O", FusionNodeType.MEDIA_IN, keywords = "source input timeline clip"),
        FusionToolSpec("media_out", "MediaOut", "MOut", "I/O", FusionNodeType.MEDIA_OUT, keywords = "output timeline render"),
        FusionToolSpec("loader", "Loader", "LD", "I/O", FusionNodeType.LOADER, keywords = "file plate image sequence import"),
        FusionToolSpec("saver", "Saver", "SV", "I/O", FusionNodeType.SAVER, keywords = "export disk exr dpx write"),

        // Generators
        FusionToolSpec("background", "Background", "BG", "Generators", FusionNodeType.BACKGROUND, keywords = "solid gradient four corner radial color"),
        FusionToolSpec("fast_noise", "FastNoise", "FN", "Generators", FusionNodeType.FAST_NOISE, keywords = "perlin simplex clouds smoke procedural"),
        FusionToolSpec("text_plus", "Text+", "Txt+", "Generators", FusionNodeType.TEXT_PLUS, keywords = "title typography font write on Lower Third"),
        FusionToolSpec("paint", "Paint", "Pnt", "Generators", FusionNodeType.PAINT, keywords = "brush clone wire removal stroke"),
        FusionToolSpec("plasma", "Plasma", "Pls", "Generators", FusionNodeType.BACKGROUND, mapOf("subTool" to SUBTOOL_PLASMA), "interference psychedelic wave"),
        FusionToolSpec("mandelbrot", "Mandelbrot", "Mnd", "Generators", FusionNodeType.BACKGROUND, mapOf("subTool" to SUBTOOL_MANDELBROT), "fractal escape zoom julia"),
        FusionToolSpec("day_sky", "DaySky", "Sky", "Generators", FusionNodeType.BACKGROUND, mapOf("subTool" to SUBTOOL_DAY_SKY), "atmosphere sun horizon rayleigh"),

        // Color
        FusionToolSpec("color_corrector", "ColorCorrector", "CC", "Color", FusionNodeType.COLOR_CORRECTOR, keywords = "grade wheel lift gamma gain hue sat tint"),
        FusionToolSpec("brightness_contrast", "BrightnessContrast", "BC", "Color", FusionNodeType.BRIGHTNESS_CONTRAST, keywords = "lift gamma gain clip black white exposure"),
        FusionToolSpec("color_curves", "ColorCurves", "CCv", "Color", FusionNodeType.COLOR_CURVES, keywords = "lut spline yrgb contrast"),
        FusionToolSpec("hue_curves", "HueCurves", "HCv", "Color", FusionNodeType.HUE_CURVES, keywords = "selective hue sat luma"),
        FusionToolSpec("color_gain", "ColorGain", "CGn", "Color", FusionNodeType.BRIGHTNESS_CONTRAST, mapOf("subTool" to SUBTOOL_COLOR_GAIN), "rgba multiplier offset"),
        FusionToolSpec("gamut", "Gamut", "Gmt", "Color", FusionNodeType.BRIGHTNESS_CONTRAST, mapOf("subTool" to SUBTOOL_GAMUT, "gamutSrc" to 1f, "gamutDst" to 3f), "srgb rec709 linear gamma transfer"),
        FusionToolSpec("ocio_color_space", "OCIOColorSpace", "OCIO", "Color", FusionNodeType.BRIGHTNESS_CONTRAST, mapOf("subTool" to SUBTOOL_OCIO_COLOR_SPACE, "ocioMode" to 1f), "aces acescg agx filmic"),
        FusionToolSpec("white_balance", "WhiteBalance", "WB", "Color", FusionNodeType.BRIGHTNESS_CONTRAST, mapOf("subTool" to SUBTOOL_WHITE_BALANCE, "wbTemp" to 6500f, "wbTint" to 0f), "kelvin temperature tint"),

        // Composite & Transform
        FusionToolSpec("merge", "Merge", "Mrg", "Composite/Transform", FusionNodeType.MERGE, keywords = "over composite blend layer porter duff"),
        FusionToolSpec("dissolve", "Dissolve", "DX", "Composite/Transform", FusionNodeType.DISSOLVE, mapOf("mix" to 0.5f), "crossfade mix switch transition"),
        FusionToolSpec("channel_booleans", "ChannelBooleans", "Bol", "Composite/Transform", FusionNodeType.CHANNEL_BOOLEANS, keywords = "math add subtract multiply copy alpha rgba"),
        FusionToolSpec("transform", "Transform", "XF", "Composite/Transform", FusionNodeType.TRANSFORM, keywords = "move scale rotate size center pivot"),
        FusionToolSpec("crop", "Crop", "Crp", "Composite/Transform", FusionNodeType.CROP, keywords = "trim canvas window"),
        FusionToolSpec("letterbox", "Letterbox", "Lbx", "Composite/Transform", FusionNodeType.LETTERBOX, mapOf("aspect" to 2.39f), "cinemascope bars blanking pan scan"),
        FusionToolSpec("dve", "DVE", "DVE", "Composite/Transform", FusionNodeType.DVE, mapOf("dveRotX" to 0f, "dveRotY" to 18f, "dveZ" to 1f), "3d card pitch yaw roll perspective"),
        FusionToolSpec("corner_pin", "CornerPin", "CPn", "Composite/Transform", FusionNodeType.CORNER_PIN, keywords = "4 point perspective homography screen insert"),
        FusionToolSpec("grid_warp", "GridWarp", "GWr", "Composite/Transform", FusionNodeType.GRID_WARP, mapOf("warpX" to 0.08f, "warpY" to 0.04f), "mesh distort Pin"),
        FusionToolSpec("displace", "Displace", "Dsp", "Composite/Transform", FusionNodeType.DISPLACE, mapOf("refractX" to 0.06f, "refractY" to 0.06f), "refraction glass heat haze uv"),
        FusionToolSpec("duplicate", "Duplicate", "Dup", "Composite/Transform", FusionNodeType.DUPLICATE, mapOf("copies" to 4f, "gainNest" to 0.82f), "echo repeat step array"),

        // Filter / Optical
        FusionToolSpec("blur", "Blur", "Blur", "Warp/Optical", FusionNodeType.BLUR, keywords = "gaussian box soften"),
        FusionToolSpec("directional_blur", "DirectionalBlur", "DBlr", "Warp/Optical", FusionNodeType.DIRECTIONAL_BLUR, keywords = "motion vector streak zoom"),
        FusionToolSpec("defocus", "Defocus", "Dfc", "Warp/Optical", FusionNodeType.DEFOCUS, keywords = "bokeh lens disc bloom depth"),
        FusionToolSpec("sharpen", "Sharpen", "Shrp", "Warp/Optical", FusionNodeType.SHARPEN, keywords = "crisp detail enhance"),
        FusionToolSpec("unsharp_mask", "UnsharpMask", "USM", "Warp/Optical", FusionNodeType.SHARPEN, mapOf("subTool" to SUBTOOL_UNSHARP_MASK, "threshold" to 0.02f), "edge contrast"),
        FusionToolSpec("soft_glow", "SoftGlow", "SGlo", "Warp/Optical", FusionNodeType.SOFT_GLOW, keywords = "halation bloom atmosphere"),
        FusionToolSpec("glow", "Glow", "Glo", "Warp/Optical", FusionNodeType.GLOW, keywords = "halo highlight shine"),
        FusionToolSpec("light_rays", "LightRays", "LRay", "Warp/Optical", FusionNodeType.GLOW, mapOf("subTool" to SUBTOOL_LIGHT_RAYS), "god rays volumetric crepuscular"),
        FusionToolSpec("shadow", "Shadow", "Shd", "Warp/Optical", FusionNodeType.SHADOW, mapOf("shadowOffsetX" to 0.03f, "shadowOffsetY" to -0.03f), "drop shadow cast"),
        FusionToolSpec("vignette", "Vignette", "Vig", "Warp/Optical", FusionNodeType.VIGNETTE, keywords = "lens falloff dark corners"),
        FusionToolSpec("film_grain", "FilmGrain", "FGr", "Warp/Optical", FusionNodeType.FILM_GRAIN, keywords = "35mm noise texture celluloid"),

        // Masks & Keyers
        FusionToolSpec("delta_keyer", "DeltaKeyer", "DK", "Masks/Keyers", FusionNodeType.DELTA_KEYER, keywords = "greenscreen bluescreen chroma despill"),
        FusionToolSpec("chroma_keyer", "ChromaKeyer", "CK", "Masks/Keyers", FusionNodeType.CHROMA_KEYER, keywords = "color key green blue"),
        FusionToolSpec("luma_keyer", "LumaKeyer", "LK", "Masks/Keyers", FusionNodeType.LUMA_KEYER, mapOf("lumaLow" to 0.15f, "lumaHigh" to 0.85f), "luminance sky key"),
        FusionToolSpec("ultra_keyer", "UltraKeyer", "UK", "Masks/Keyers", FusionNodeType.ULTRA_KEYER, keywords = "studio greenscreen key"),
        FusionToolSpec("matte_control", "MatteControl", "Mat", "Masks/Keyers", FusionNodeType.MATTE_CONTROL, keywords = "erode dilate garbage matte alpha spill"),
        FusionToolSpec("rectangle", "Rectangle", "Rec", "Masks/Keyers", FusionNodeType.RECTANGLE_MASK, keywords = "box mask shape"),
        FusionToolSpec("ellipse", "Ellipse", "Elp", "Masks/Keyers", FusionNodeType.ELLIPSE_MASK, keywords = "circle oval mask shape"),
        FusionToolSpec("polygon", "Polygon", "Ply", "Masks/Keyers", FusionNodeType.POLYGON_MASK, keywords = "bezier roto spline vertices mask"),
        FusionToolSpec("bspline", "BSpline", "BSp", "Masks/Keyers", FusionNodeType.BSPLINE_MASK, keywords = "roto smooth spline mask"),
        FusionToolSpec("bitmap", "Bitmap", "Bmp", "Masks/Keyers", FusionNodeType.BITMAP_MASK, keywords = "channel luma alpha mask"),

        // Tracking, Time & Macro
        FusionToolSpec("tracker", "Tracker", "Trk", "Composite/Transform", FusionNodeType.TRACKER, keywords = "point match move stabilize intellitrack"),
        FusionToolSpec("planar_tracker", "PlanarTracker", "PTrk", "Composite/Transform", FusionNodeType.PLANAR_TRACKER, keywords = "surface corner pin stabilize"),
        FusionToolSpec("time_speed", "TimeSpeed", "TSpd", "Composite/Transform", FusionNodeType.TIME_SPEED, keywords = "retime slow fast optical flow"),
        FusionToolSpec("time_stretcher", "TimeStretcher", "TSt", "Composite/Transform", FusionNodeType.TIME_STRETCHER, keywords = "freeze remap speed curve"),
        FusionToolSpec("trails", "Trails", "Trls", "Warp/Optical", FusionNodeType.TRAILS, keywords = "echo ghost motion blur feedback"),
        FusionToolSpec("group_macro", "Group / Macro", "Grp", "Composite/Transform", FusionNodeType.GROUP_MACRO, keywords = "subcomp container preset"),

        // 3D & Material
        FusionToolSpec("shape_3d", "Shape3D", "S3D", "Particles/3D", FusionNodeType.SHAPE_3D, mapOf("shapeType" to 0f), "sphere cube cylinder torus mesh"),
        FusionToolSpec("image_plane_3d", "ImagePlane3D", "IP3", "Particles/3D", FusionNodeType.IMAGE_PLANE_3D, keywords = "card 3d layer billboard"),
        FusionToolSpec("text_3d", "Text3D", "T3D", "Particles/3D", FusionNodeType.SHAPE_3D, mapOf("subTool" to SUBTOOL_TEXT_3D), "extruded 3d title bevel"),
        FusionToolSpec("merge_3d", "Merge3D", "M3D", "Particles/3D", FusionNodeType.MERGE_3D, keywords = "scene graph combine 3d"),
        FusionToolSpec("camera_3d", "Camera3D", "C3D", "Particles/3D", FusionNodeType.CAMERA_3D, mapOf("camFov" to 45f, "camZ" to 3.2f), "lens perspective fov"),
        FusionToolSpec("point_light", "PointLight", "PLt", "Particles/3D", FusionNodeType.POINT_LIGHT_3D, keywords = "omni lamp 3d light"),
        FusionToolSpec("directional_light", "DirectionalLight", "DLt", "Particles/3D", FusionNodeType.POINT_LIGHT_3D, mapOf("subTool" to SUBTOOL_DIRECTIONAL_LIGHT), "sun parallel 3d light"),
        FusionToolSpec("ambient_light", "AmbientLight", "ALt", "Particles/3D", FusionNodeType.POINT_LIGHT_3D, mapOf("subTool" to SUBTOOL_AMBIENT_LIGHT), "fill environment 3d light"),
        FusionToolSpec("open_pbr", "OpenPBR", "PBR", "Particles/3D", FusionNodeType.OPEN_PBR, keywords = "material shader metallic roughness pbr surface"),
        FusionToolSpec("renderer_3d", "Renderer3D", "R3D", "Particles/3D", FusionNodeType.RENDERER_3D, keywords = "rasterizer zbuffer 3d output"),

        // Particles
        FusionToolSpec("p_emitter", "pEmitter", "pEm", "Particles/3D", FusionNodeType.P_EMITTER, mapOf("pRate" to 18f, "pLife" to 60f, "pVel" to 0.012f), "particle spawn fountain"),
        FusionToolSpec("p_directional_force", "pDirectionalForce", "pDF", "Particles/3D", FusionNodeType.P_DIRECTIONAL_FORCE, mapOf("pForce" to 0.00045f), "gravity wind particle"),
        FusionToolSpec("p_turbulence", "pTurbulence", "pTrb", "Particles/3D", FusionNodeType.P_TURBULENCE, mapOf("pTurb" to 0.0035f), "swirl curl noise particle"),
        FusionToolSpec("p_bounce", "pBounce", "pBnc", "Particles/3D", FusionNodeType.P_TURBULENCE, mapOf("subTool" to SUBTOOL_P_BOUNCE, "pRestitution" to 0.72f), "collide floor deflect particle"),
        FusionToolSpec("p_kill", "pKill", "pKll", "Particles/3D", FusionNodeType.P_TURBULENCE, mapOf("subTool" to SUBTOOL_P_KILL, "pKillRadius" to 0.45f), "cull boundary destroy particle"),
        FusionToolSpec("p_render", "pRender", "pRn", "Particles/3D", FusionNodeType.P_RENDER, keywords = "particle output sprite")
    )

    /**
     * 2D Affine matrix in resolution-independent coordinates `(u, v) in [0..1]^2`,
     * where `(0, 0)` = bottom-left, `(0.5, 0.5)` = frame center, `(1, 1)` = top-right.
     *
     * 解像度非依存の正規化座標系 `(u, v) in [0..1]^2`（左下 `(0,0)`・中央 `(0.5,0.5)`・右上 `(1,1)`）における 2x3 アフィン変換行列。
     */
    internal class Affine2D(
        val m00: Float, val m01: Float, val m02: Float,
        val m10: Float, val m11: Float, val m12: Float
    ) {
        fun isIdentity(): Boolean =
            abs(m00 - 1f) <= EPS && abs(m01) <= EPS && abs(m02) <= EPS &&
                abs(m10) <= EPS && abs(m11 - 1f) <= EPS && abs(m12) <= EPS

        /** Returns `after * this` (applying `this` first, then `after`). */
        fun then(after: Affine2D): Affine2D = Affine2D(
            m00 = after.m00 * m00 + after.m01 * m10,
            m01 = after.m00 * m01 + after.m01 * m11,
            m02 = after.m00 * m02 + after.m01 * m12 + after.m02,
            m10 = after.m10 * m00 + after.m11 * m10,
            m11 = after.m10 * m01 + after.m11 * m11,
            m12 = after.m10 * m02 + after.m11 * m12 + after.m12
        )

        fun invertOrNull(): Affine2D? {
            val det = m00 * m11 - m01 * m10
            if (abs(det) < 1e-8f) return null
            val invDet = 1f / det
            val i00 = m11 * invDet
            val i01 = -m01 * invDet
            val i10 = -m10 * invDet
            val i11 = m00 * invDet
            val i02 = -(i00 * m02 + i01 * m12)
            val i12 = -(i10 * m02 + i11 * m12)
            return Affine2D(i00, i01, i02, i10, i11, i12)
        }

        companion object {
            val IDENTITY = Affine2D(1f, 0f, 0f, 0f, 1f, 0f)

            fun fromFusionTransform(
                centerX: Float,
                centerY: Float,
                size: Float,
                angleDeg: Float,
                aspect: Float,
                sizeY: Float = size,
                useIndependentXY: Boolean = false,
                pivotX: Float = 0.5f,
                pivotY: Float = 0.5f,
                flipH: Boolean = false,
                flipV: Boolean = false
            ): Affine2D {
                val sxMag = size.coerceAtLeast(1e-4f) * (if (flipH) -1f else 1f)
                val syMag = (if (useIndependentXY) sizeY else size).coerceAtLeast(1e-4f) * (if (flipV) -1f else 1f)
                val rad = (angleDeg * PI.toFloat()) / 180f
                val c = cos(rad)
                val sn = sin(rad)
                val safeAspect = aspect.coerceAtLeast(1e-3f)

                val a00 = sxMag * c
                val a01 = -syMag * sn / safeAspect
                val a02 = centerX + (pivotX - 0.5f) - pivotX * a00 - pivotY * a01

                val a10 = sxMag * sn * safeAspect
                val a11 = syMag * c
                val a12 = centerY + (pivotY - 0.5f) - pivotX * a10 - pivotY * a11

                return Affine2D(a00, a01, a02, a10, a11, a12)
            }
        }
    }

    /**
     * Premultiplied 32-bit float RGBA image buffer with deferred `pendingTransform`
     * enabling lossless multi-node Transform concatenation.
     *
     * 連続するTransformノードを1回の逆変換リサンプリングにまとめる遅延行列 `pendingTransform` 付きプリマルチプライド32bit float RGBA画像。
     */
    internal class FusionImage(
        val width: Int,
        val height: Int,
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val a: FloatArray,
        val pendingTransform: Affine2D = Affine2D.IDENTITY,
        val edgesMode: String = "Canvas"
    ) {
        fun flattened(): FusionImage {
            if (pendingTransform.isIdentity()) return this
            return FusionFlowEngine.rasterizeTransform(this, pendingTransform, width, height, edgesMode)
        }

        companion object {
            fun transparent(width: Int, height: Int): FusionImage {
                val w = width.coerceAtLeast(1)
                val h = height.coerceAtLeast(1)
                val n = w * h
                return FusionImage(w, h, FloatArray(n), FloatArray(n), FloatArray(n), FloatArray(n))
            }
        }
    }

    // =========================================================================
    // PUBLIC EVALUATION & GRAPH EDITING API
    // パブリックDAG評価およびサイクル安全ノードグラフ編集API
    // =========================================================================

    /**
     * Evaluates [composition] DAG up to [targetNodeId] (or `MediaOut1` if null).
     */
    fun evaluateComposition(
        mediaInPixels: IntArray,
        width: Int,
        height: Int,
        composition: FusionComposition,
        targetNodeId: String? = null,
        frameIndex: Long = 0L,
        totalDurationFrames: Long = 120L,
        transitionProgress: Float? = null,
        frameFetcher: ((node: FusionNode, requestedLocalFrame: Long, width: Int, height: Int) -> IntArray?)? = null
    ): IntArray {
        if (width <= 0 || height <= 0 || (mediaInPixels.isEmpty() && frameFetcher == null)) {
            return mediaInPixels.copyOf()
        }
        if (composition.nodes.isEmpty()) {
            return mediaInPixels.copyOf()
        }

        val targetNode = if (targetNodeId != null) {
            composition.nodes.firstOrNull { it.id == targetNodeId }
        } else {
            composition.nodes.firstOrNull { it.type == FusionNodeType.MEDIA_OUT }
                ?: composition.nodes.lastOrNull()
        } ?: return mediaInPixels.copyOf()

        val nodesById = composition.nodes.associateBy { it.id }

        // Zero-allocation passthrough fast-path for default/unmodified compositions
        // (MediaIn -> [disabled or identity nodes] -> MediaOut with no active masks/animation):
        if (isCompositionUnmodifiedPassthrough(composition, nodesById, targetNode, targetNodeId, frameIndex)) {
            val expectedCount = width * height
            return if (mediaInPixels.size == expectedCount) {
                mediaInPixels.copyOf()
            } else {
                IntArray(expectedCount) { idx -> if (idx < mediaInPixels.size) mediaInPixels[idx] else 0 }
            }
        }

        val hasTimeRemap = composition.nodes.any {
            it.type == FusionNodeType.TIME_SPEED ||
                it.type == FusionNodeType.TIME_STRETCHER ||
                (it.type == FusionNodeType.GROUP_MACRO && it.macroSubNodes.any { sub ->
                    sub.type == FusionNodeType.TIME_SPEED || sub.type == FusionNodeType.TIME_STRETCHER
                })
        }

        val mediaInImage = argbToPremultipliedImage(mediaInPixels, width, height)
        val memo = HashMap<String, FusionImage>(composition.nodes.size + 4)
        val visiting = HashSet<String>()

        // Precompute active downstream consumer counts so upstream 4K FusionImage planes
        // are evicted from `memo` immediately once their last downstream consumer finishes
        // (skipped when `TimeSpeed`/`TimeStretcher` evaluates upstream nodes across multiple timestamps).
        val remainingConsumers = if (hasTimeRemap) {
            HashMap()
        } else {
            computeDownstreamConsumerCounts(composition, nodesById, targetNode.id)
        }

        fun findUpstream(nodeId: String, role: FusionPortRole, reqFrame: Long): FusionImage? {
            val pipe = composition.pipes.lastOrNull { it.toNodeId == nodeId && it.toPortRole == role }
                ?: return null
            val upImg = evalNode(
                nodeId = pipe.fromNodeId,
                composition = composition,
                nodesById = nodesById,
                mediaInImage = mediaInImage,
                defaultWidth = width,
                defaultHeight = height,
                currentFrame = reqFrame,
                rootFrameIndex = frameIndex,
                totalDurationFrames = totalDurationFrames,
                transitionProgress = transitionProgress,
                hasTimeRemap = hasTimeRemap,
                frameFetcher = frameFetcher,
                memo = memo,
                visiting = visiting,
                findUpstream = ::findUpstream
            )
            if (!hasTimeRemap) {
                val rem = (remainingConsumers[pipe.fromNodeId] ?: 1) - 1
                if (rem <= 0) {
                    remainingConsumers.remove(pipe.fromNodeId)
                    memo.remove(pipe.fromNodeId)
                } else {
                    remainingConsumers[pipe.fromNodeId] = rem
                }
            }
            return upImg
        }

        val finalImg = evalNode(
            nodeId = targetNode.id,
            composition = composition,
            nodesById = nodesById,
            mediaInImage = mediaInImage,
            defaultWidth = width,
            defaultHeight = height,
            currentFrame = frameIndex,
            rootFrameIndex = frameIndex,
            totalDurationFrames = totalDurationFrames,
            transitionProgress = transitionProgress,
            hasTimeRemap = hasTimeRemap,
            frameFetcher = frameFetcher,
            memo = memo,
            visiting = visiting,
            findUpstream = ::findUpstream
        ).flattened()
        memo.clear()

        return premultipliedImageToArgb(finalImg, max(width * height, mediaInPixels.size))
    }

    /**
     * Canonical active Fusion clip resolver shared across Cut/Edit -> Fusion handoff and Fusion Page:
     * 1. Excludes disabled video tracks (`!track.isEnabled`).
     * 2. Prefers selected enabled video clip under `playheadFrame` (highest `trackIndex`).
     * 3. Falls back to topmost enabled video clip under `playheadFrame`.
     * 4. Falls back to selected enabled video clip anywhere on timeline (highest `trackIndex`).
     * 5. Falls back to earliest enabled video clip (`recordStartFrame`).
     */
    fun resolveActiveFusionClip(
        timeline: TimelineModel?,
        selectedClipIds: Set<String>
    ): TimelineClip? {
        if (timeline == null) return null
        val disabledVideoTracks = timeline.tracks
            .filter { it.type == TrackType.VIDEO && !it.isEnabled }
            .map { it.index }
            .toSet()
        val enabledVideoClips = timeline.clips
            .filter {
                it.trackType == TrackType.VIDEO &&
                    it.enabled &&
                    it.trackIndex !in disabledVideoTracks
            }
            .sortedBy { it.recordStartFrame }
        if (enabledVideoClips.isEmpty()) return null
        val ph = timeline.playheadFrame
        val atPh = enabledVideoClips.filter { ph >= it.recordStartFrame && ph < it.recordEndFrame }
        return atPh.filter { it.id in selectedClipIds }.maxByOrNull { it.trackIndex }
            ?: atPh.maxByOrNull { it.trackIndex }
            ?: enabledVideoClips.filter { it.id in selectedClipIds }.maxByOrNull { it.trackIndex }
            ?: enabledVideoClips.firstOrNull()
    }

    /**
     * Bidirectional Edit Inspector `TimelineClipProperties` -> Fusion `Text+` (`Text1`) node sync.
     */
    fun syncClipPropsToFusionTextPlus(
        props: TimelineClipProperties,
        comp: FusionComposition,
        frameHeight: Int = 1080,
        frameWidth: Int = 1920
    ): FusionComposition {
        val safeH = frameHeight.coerceAtLeast(1)
        val hasTextPlus = comp.nodes.any { it.type == FusionNodeType.TEXT_PLUS }
        val isUnmodifiedPassthrough = comp.nodes.size <= 2 &&
            comp.nodes.all { it.type == FusionNodeType.MEDIA_IN || it.type == FusionNodeType.MEDIA_OUT }
        val wasPromoted = !hasTextPlus && isUnmodifiedPassthrough
        val baseComp = if (wasPromoted) {
            FusionComposition.defaultTextPlus(
                styledText = props.textContent.ifEmpty { "Text+" },
                fontSizePx = props.fontSize,
                frameHeight = 1080
            )
        } else {
            comp
        }
        val primaryText = baseComp.nodes.firstOrNull { it.type == FusionNodeType.TEXT_PLUS } ?: return baseComp
        val rgb = parseHexColorRgb(props.textColorHex, 1f, 1f, 1f)
        val fillAlpha = if (props.textFillEnabled) props.textFillOpacity.coerceIn(0f, 1f) else 0f
        val normSize = (props.fontSize / 1080f).coerceIn(0.008f, 0.5f)
        val isBold = props.fontWeight.contains("Bold", ignoreCase = true) ||
            props.fontWeight.contains("Black", ignoreCase = true)
        val tracking = if (props.textTracking == 0f) {
            1f
        } else {
            (1f + props.textTracking * 0.02f).coerceIn(0.5f, 3f)
        }
        val bgEnabled = props.textBackgroundEnabled || props.textBackgroundOpacity > 0.01f
        val bgOpacity = when {
            props.textBackgroundOpacity > 0.01f -> props.textBackgroundOpacity.coerceIn(0f, 1f)
            props.textBackgroundEnabled -> 0.7f
            else -> 0f
        }
        val alignCode = when (props.textAlignment.trim().lowercase()) {
            "left" -> 0f
            "right" -> 2f
            else -> 1f
        }
        val nextExtra = HashMap<String, Float>(primaryText.extraParams).apply {
            put("textLineSpacing", primaryText.extraParams["textLineSpacing"] ?: 1.2f)
            put("textItalic", if (props.fontItalic) 1f else 0f)
            put("textAlignH", alignCode)
        }
        val updatedTextNode = primaryText.copy(
            styledText = if (wasPromoted && props.textContent.isEmpty()) "Text+" else props.textContent,
            textFontFamily = props.fontFamily,
            textBold = isBold,
            textSize = normSize,
            colorR = rgb[0],
            colorG = rgb[1],
            colorB = rgb[2],
            colorA = fillAlpha,
            textTracking = tracking,
            textOutlineWidth = if (props.textStrokeEnabled) props.textStrokeWidth.coerceAtLeast(0f) else 0f,
            textOutlineColorHex = props.textStrokeColorHex,
            textDropShadow = props.textDropShadow,
            textBackgroundEnabled = bgEnabled,
            textBackgroundColorHex = props.textBackgroundColorHex,
            textBackgroundOpacity = bgOpacity,
            textBackgroundCornerRadius = props.textBackgroundCornerRadius,
            textBackgroundPaddingX = props.textBackgroundPaddingX,
            textBackgroundPaddingY = props.textBackgroundPaddingY,
            textOuterOutlineEnabled = props.textOuterStrokeEnabled,
            textOuterOutlineWidth = props.textOuterStrokeWidth,
            textOuterOutlineColorHex = props.textOuterStrokeColorHex,
            extraParams = nextExtra
        )
        return baseComp.copy(
            nodes = baseComp.nodes.map { if (it.id == primaryText.id) updatedTextNode else it }
        )
    }

    /**
     * Bidirectional Fusion `Text+` (`Text1`) node -> Edit Inspector `TimelineClipProperties` sync.
     */
    fun syncFusionTextPlusToClipProps(
        comp: FusionComposition,
        props: TimelineClipProperties,
        frameHeight: Int = 1080,
        frameWidth: Int = 1920
    ): TimelineClipProperties {
        val node = comp.nodes.firstOrNull { it.type == FusionNodeType.TEXT_PLUS } ?: return props
        val safeH = frameHeight.coerceAtLeast(1)
        val rInt = (node.colorR.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val gInt = (node.colorG.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val bInt = (node.colorB.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val hexColor = 0xFF000000L or (rInt.toLong() shl 16) or (gInt.toLong() shl 8) or bInt.toLong()
        val fillOpacity = node.colorA.coerceIn(0f, 1f)
        val italic = (node.extraParams["textItalic"] ?: 0f) > 0.5f
        val mappedAlign = if (node.extraParams.containsKey("textAlignH")) {
            when ((node.extraParams["textAlignH"] ?: 1f).roundToInt()) {
                0 -> "Left"
                2 -> "Right"
                else -> "Center"
            }
        } else {
            props.textAlignment
        }
        return props.copy(
            textContent = node.styledText,
            fontFamily = node.textFontFamily,
            fontWeight = if (node.textBold) "Bold" else "Regular",
            fontItalic = italic,
            fontSize = (node.textSize * 1080f).coerceIn(8f, 300f),
            textColorHex = hexColor,
            textFillEnabled = fillOpacity > EPS,
            textFillOpacity = fillOpacity,
            textTracking = (node.textTracking - 1f) * 50f,
            textAlignment = mappedAlign,
            textStrokeWidth = node.textOutlineWidth.coerceAtLeast(0f),
            textStrokeEnabled = node.textOutlineWidth > EPS,
            textStrokeColorHex = node.textOutlineColorHex,
            textDropShadow = node.textDropShadow,
            textBackgroundEnabled = node.textBackgroundEnabled,
            textBackgroundColorHex = node.textBackgroundColorHex,
            textBackgroundOpacity = if (node.textBackgroundEnabled) node.textBackgroundOpacity.coerceIn(0f, 1f) else 0f,
            textBackgroundCornerRadius = node.textBackgroundCornerRadius,
            textBackgroundPaddingX = node.textBackgroundPaddingX,
            textBackgroundPaddingY = node.textBackgroundPaddingY,
            textOuterStrokeEnabled = node.textOuterOutlineEnabled,
            textOuterStrokeWidth = node.textOuterOutlineWidth,
            textOuterStrokeColorHex = node.textOuterOutlineColorHex
        )
    }

    fun isCompositionUnmodifiedPassthrough(
        composition: FusionComposition,
        frameIndex: Long = 0L
    ): Boolean {
        if (composition.nodes.isEmpty()) return true
        val targetNode = composition.nodes.firstOrNull { it.type == FusionNodeType.MEDIA_OUT } ?: return false
        val nodesById = composition.nodes.associateBy { it.id }
        return isCompositionUnmodifiedPassthrough(
            composition = composition,
            nodesById = nodesById,
            targetNode = targetNode,
            targetNodeId = null,
            frameIndex = frameIndex
        )
    }

    private fun isCompositionUnmodifiedPassthrough(
        composition: FusionComposition,
        nodesById: Map<String, FusionNode>,
        targetNode: FusionNode,
        targetNodeId: String?,
        frameIndex: Long
    ): Boolean {
        if (targetNodeId != null &&
            targetNode.type != FusionNodeType.MEDIA_OUT &&
            targetNode.type != FusionNodeType.MEDIA_IN
        ) {
            return false
        }
        if (composition.nodes.count { it.type == FusionNodeType.MEDIA_IN } > 1) {
            return false
        }
        val visited = HashSet<String>(composition.nodes.size + 1)
        var cur: FusionNode? = targetNode
        while (cur != null) {
            if (!visited.add(cur.id)) return false
            if (cur.keyframes.isNotEmpty() ||
                cur.styledTextKeyframes.isNotEmpty() ||
                cur.expressions.isNotEmpty() ||
                cur.animCurves.isNotEmpty() ||
                cur.macroSubNodes.isNotEmpty() ||
                cur.versionSnapshots[cur.activeVersion]?.isNotEmpty() == true ||
                cur.outFrameOffset != null ||
                abs(cur.speedFactor - 1f) > 1e-4f ||
                !cur.mediaPoolItemId.isNullOrBlank() ||
                cur.layerTrackIndex != null ||
                !cur.ografTemplateId.isNullOrBlank()
            ) {
                return false
            }
            val hasMaskPipe = composition.pipes.any {
                it.toNodeId == cur!!.id && (
                    it.toPortRole == FusionPortRole.BLUE_EFFECT_MASK ||
                        it.toPortRole == FusionPortRole.PINK_GARBAGE_MASK ||
                        it.toPortRole == FusionPortRole.WHITE_PRE_MASK
                    )
            }
            if (cur.enabled && hasMaskPipe) return false

            when (cur.type) {
                FusionNodeType.MEDIA_IN -> {
                    if (!cur.enabled) return false
                    if (cur.inFrameOffset != 0L) return false
                    if (cur.blend < 1f - EPS) return false
                    return true
                }
                FusionNodeType.MEDIA_OUT -> {
                    if (!cur.enabled || cur.inFrameOffset != 0L || cur.blend < 1f - EPS) return false
                    val yellowPipe = composition.pipes.lastOrNull {
                        it.toNodeId == cur!!.id && it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG
                    } ?: return false
                    cur = nodesById[yellowPipe.fromNodeId] ?: return false
                }
                else -> {
                    val isBypass = !cur.enabled ||
                        (cur.blend <= EPS && cur.type != FusionNodeType.DISSOLVE) ||
                        isFusionNodeIdentity(cur)
                    if (!isBypass) return false
                    val yellowPipe = composition.pipes.lastOrNull {
                        it.toNodeId == cur!!.id && it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG
                    } ?: return false
                    cur = nodesById[yellowPipe.fromNodeId] ?: return false
                }
            }
        }
        return false
    }

    fun isFusionNodeIdentity(node: FusionNode): Boolean {
        if (node.animCurves.isNotEmpty() ||
            node.keyframes.isNotEmpty() ||
            node.expressions.isNotEmpty() ||
            abs(node.blend - 1f) > 1e-4f
        ) {
            return false
        }
        return when (node.type) {
            FusionNodeType.TRANSFORM ->
                abs(node.centerX - 0.5f) <= 1e-4f &&
                    abs(node.centerY - 0.5f) <= 1e-4f &&
                    abs(node.size - 1f) <= 1e-4f &&
                    (node.useSizeAndAspect || abs(node.sizeY - 1f) <= 1e-4f) &&
                    abs(node.angle) <= 1e-4f &&
                    !node.flipH &&
                    !node.flipV &&
                    !node.motionBlur
            FusionNodeType.BRIGHTNESS_CONTRAST,
            FusionNodeType.COLOR_CORRECTOR -> {
                val subTool = (node.extraParams["subTool"] ?: 0f).roundToInt()
                subTool == 0 &&
                    abs(node.colorR - 1f) <= 1e-4f &&
                    abs(node.colorG - 1f) <= 1e-4f &&
                    abs(node.colorB - 1f) <= 1e-4f &&
                    abs(node.colorA - 1f) <= 1e-4f &&
                    abs(node.ccLift) <= 1e-4f &&
                    abs(node.ccGamma - 1f) <= 1e-4f &&
                    abs(node.ccContrast - 1f) <= 1e-4f &&
                    abs(node.ccBrightness) <= 1e-4f &&
                    abs(node.ccSaturation - 1f) <= 1e-4f &&
                    abs(node.ccHueShift) <= 1e-4f &&
                    abs((node.extraParams["ccGain"] ?: 1f) - 1f) <= 1e-4f &&
                    abs((node.extraParams["bcGain"] ?: 1f) - 1f) <= 1e-4f &&
                    abs(node.extraParams["ccTintStrength"] ?: 0f) <= 1e-4f &&
                    abs(node.extraParams["clipBlack"] ?: 0f) <= 1e-4f &&
                    abs(node.extraParams["clipWhite"] ?: 0f) <= 1e-4f &&
                    abs(node.extraParams["ccShadowLift"] ?: 0f) <= 1e-4f &&
                    abs((node.extraParams["ccShadowGain"] ?: 1f) - 1f) <= 1e-4f &&
                    abs((node.extraParams["ccMidGamma"] ?: 1f) - 1f) <= 1e-4f &&
                    abs((node.extraParams["ccHighGain"] ?: 1f) - 1f) <= 1e-4f &&
                    abs((node.extraParams["ccSatShadows"] ?: 1f) - 1f) <= 1e-4f &&
                    abs((node.extraParams["ccSatMidtones"] ?: 1f) - 1f) <= 1e-4f &&
                    abs((node.extraParams["ccSatHighlights"] ?: 1f) - 1f) <= 1e-4f &&
                    (node.type != FusionNodeType.COLOR_CORRECTOR || (abs(node.size - 1f) <= 1e-4f && abs(node.angle) <= 1e-4f))
            }
            else -> false
        }
    }

    private fun computeDownstreamConsumerCounts(
        composition: FusionComposition,
        nodesById: Map<String, FusionNode>,
        rootNodeId: String
    ): HashMap<String, Int> {
        val counts = HashMap<String, Int>(composition.nodes.size + 2)
        val visited = HashSet<String>(composition.nodes.size + 2)
        val scene3DTypes = setOf(
            FusionNodeType.SHAPE_3D,
            FusionNodeType.IMAGE_PLANE_3D,
            FusionNodeType.MERGE_3D,
            FusionNodeType.CAMERA_3D,
            FusionNodeType.POINT_LIGHT_3D,
            FusionNodeType.OPEN_PBR
        )
        val particleTypes = setOf(
            FusionNodeType.P_EMITTER,
            FusionNodeType.P_DIRECTIONAL_FORCE,
            FusionNodeType.P_TURBULENCE,
            FusionNodeType.P_RENDER
        )

        fun visit(nid: String) {
            if (!visited.add(nid)) return
            val node = nodesById[nid] ?: return
            // Effective incoming pipes per role (matching `composition.pipes.lastOrNull`)
            for (role in FusionPortRole.entries) {
                val pipe = composition.pipes.lastOrNull { it.toNodeId == nid && it.toPortRole == role }
                    ?: continue
                val upNode = nodesById[pipe.fromNodeId] ?: continue
                // Only count 2D FusionImage consumer edges (3D/Particle internal scene pipes don't populate `memo`)
                val isInternal3DOrParticleEdge =
                    role == FusionPortRole.MAGENTA_PARTICLE_3D ||
                        (node.type in (scene3DTypes + FusionNodeType.RENDERER_3D) && upNode.type in scene3DTypes) ||
                        (node.type in particleTypes && upNode.type in particleTypes && role == FusionPortRole.YELLOW_PRIMARY_BG)
                if (!isInternal3DOrParticleEdge) {
                    counts[pipe.fromNodeId] = (counts[pipe.fromNodeId] ?: 0) + 1
                }
                visit(pipe.fromNodeId)
            }
        }
        visit(rootNodeId)
        return counts
    }

    /**
     * Quick-tool toolbar insertion helper (`Background` / `FastNoise` / `Text+` auto-`Merge`,
     * masks -> `BLUE_EFFECT_MASK`, filters/transforms -> inline downstream splice).
     */
    fun insertQuickToolNode(
        comp: FusionComposition,
        type: FusionNodeType
    ): FusionComposition = insertToolAfterSelected(comp, type)

    /**
     * Inserts a `FusionToolSpec` (including sub-tool `extraParams` and custom base name) after the selected node.
     */
    fun insertToolSpecAfterSelected(
        composition: FusionComposition,
        spec: FusionToolSpec
    ): FusionComposition = insertToolAfterSelected(
        composition = composition,
        type = spec.nodeType,
        extraParams = spec.extraParams,
        customBasePrefix = spec.label.filter { it.isLetterOrDigit() }.ifEmpty { spec.nodeType.shortTag }
    )

    /**
     * Creates a `FusionNode` initialized with standard per-tool defaults:
     * `BACKGROUND` (solid) initializes to opaque black `(0, 0, 0, 1)`, while `TEXT_PLUS` stays opaque white `(1, 1, 1, 1)`.
     */
    fun createDefaultNode(
        id: String,
        name: String,
        type: FusionNodeType,
        gridX: Float = 220f,
        gridY: Float = 140f,
        extraParams: Map<String, Float> = emptyMap()
    ): FusionNode {
        val defaultVerts = if (type == FusionNodeType.POLYGON_MASK || type == FusionNodeType.BSPLINE_MASK) {
            defaultPolygonVertices()
        } else {
            emptyList()
        }
        return when (type) {
            FusionNodeType.BACKGROUND -> {
                val hasSubTool = extraParams.containsKey("subTool")
                FusionNode(
                    id = id,
                    name = name,
                    type = type,
                    gridX = gridX,
                    gridY = gridY,
                    colorR = if (hasSubTool) 1f else 0f,
                    colorG = if (hasSubTool) 1f else 0f,
                    colorB = if (hasSubTool) 1f else 0f,
                    colorA = if (hasSubTool) 0.85f else 1f,
                    extraParams = extraParams
                )
            }
            FusionNodeType.FAST_NOISE -> FusionNode(
                id = id,
                name = name,
                type = type,
                gridX = gridX,
                gridY = gridY,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 0.65f,
                extraParams = extraParams
            )
            FusionNodeType.TEXT_PLUS -> FusionNode(
                id = id,
                name = name,
                type = type,
                gridX = gridX,
                gridY = gridY,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 1f,
                textTracking = 1f,
                extraParams = extraParams
            )
            FusionNodeType.CORNER_PIN -> FusionNode(
                id = id,
                name = name,
                type = type,
                gridX = gridX,
                gridY = gridY,
                cornerTopLeftX = 0f,
                cornerTopLeftY = 1f,
                cornerTopRightX = 1f,
                cornerTopRightY = 1f,
                cornerBottomLeftX = 0f,
                cornerBottomLeftY = 0f,
                cornerBottomRightX = 1f,
                cornerBottomRightY = 0f,
                extraParams = extraParams
            )
            else -> FusionNode(
                id = id,
                name = name,
                type = type,
                gridX = gridX,
                gridY = gridY,
                textTracking = 1f,
                cornerTopLeftY = 1f,
                cornerTopRightY = 1f,
                cornerBottomLeftY = 0f,
                cornerBottomRightY = 0f,
                polygonVertices = defaultVerts,
                extraParams = extraParams
            )
        }
    }

    /**
     * Adds an unconnected standalone tool node at `(gridX, gridY)` and returns `(updatedComposition, newNodeId)`.
     * Used when dragging a tool chip from the Quick Toolbar or Effects Library onto the Node Flow canvas/pipes.
     */
    fun addUnconnectedToolSpec(
        composition: FusionComposition,
        spec: FusionToolSpec,
        gridX: Float,
        gridY: Float
    ): Pair<FusionComposition, String> {
        val existingIds = composition.nodes.map { it.id }.toSet()
        val existingNames = composition.nodes.map { it.name }.toSet()
        val basePrefix = spec.label.filter { it.isLetterOrDigit() }.ifEmpty { spec.nodeType.shortTag }
        var suffix = 1
        while (
            "${basePrefix}${suffix}" in existingNames ||
            "${basePrefix.lowercase().filter { it.isLetterOrDigit() }}${suffix}" in existingIds
        ) {
            suffix++
        }
        val newId = "${basePrefix.lowercase().filter { it.isLetterOrDigit() }}${suffix}"
        val newName = "${basePrefix}${suffix}"
        val node = createDefaultNode(
            id = newId,
            name = newName,
            type = spec.nodeType,
            gridX = gridX.coerceAtLeast(16f),
            gridY = gridY.coerceAtLeast(16f),
            extraParams = spec.extraParams
        )
        return composition.copy(
            nodes = composition.nodes + node,
            selectedNodeId = newId
        ) to newId
    }

    /**
     * Inserts a new node of [type] immediately downstream of the selected node.
     */
    fun insertNodeAfterSelected(
        composition: FusionComposition,
        type: FusionNodeType
    ): FusionComposition = insertToolAfterSelected(composition, type)

    fun insertToolAfterSelected(
        composition: FusionComposition,
        type: FusionNodeType,
        extraParams: Map<String, Float> = emptyMap(),
        customBasePrefix: String? = null
    ): FusionComposition {
        val existingIds = composition.nodes.map { it.id }.toSet()
        val existingNames = composition.nodes.map { it.name }.toSet()

        val rawPrefix = customBasePrefix
            ?: type.label.trimEnd { it.isDigit() }.replace(" ", "").replace("/", "").ifEmpty { type.shortTag }
        val basePrefix = rawPrefix.ifEmpty { type.shortTag }
        var suffix = 1
        while ("${basePrefix}${suffix}" in existingNames || "${basePrefix.lowercase().filter { it.isLetterOrDigit() }}${suffix}" in existingIds) {
            suffix++
        }
        val newId = "${basePrefix.lowercase().filter { it.isLetterOrDigit() }}${suffix}"
        val newName = "${basePrefix}${suffix}"

        val selectedAnchor = composition.nodes.firstOrNull { it.id == composition.selectedNodeId }
            ?: composition.nodes.firstOrNull { it.type == FusionNodeType.MEDIA_IN }
            ?: composition.nodes.lastOrNull()

        val maskTypes = setOf(
            FusionNodeType.RECTANGLE_MASK,
            FusionNodeType.ELLIPSE_MASK,
            FusionNodeType.POLYGON_MASK,
            FusionNodeType.BSPLINE_MASK,
            FusionNodeType.BITMAP_MASK
        )
        val isMaskType = type in maskTypes

        if (selectedAnchor == null) {
            val soloNode = createDefaultNode(
                id = newId,
                name = newName,
                type = type,
                gridX = 220f,
                gridY = 140f,
                extraParams = extraParams
            )
            return composition.copy(nodes = listOf(soloNode), selectedNodeId = newId)
        }

        val anchor = if (selectedAnchor.type == FusionNodeType.MEDIA_OUT) {
            val inbound = composition.pipes.firstOrNull {
                it.toNodeId == selectedAnchor.id && it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG
            }
            inbound?.let { pipe -> composition.nodes.firstOrNull { it.id == pipe.fromNodeId } } ?: selectedAnchor
        } else {
            selectedAnchor
        }

        // Mask chaining: when inserting a mask while an existing mask node is selected,
        // connect `anchor -> newMask (BLUE_EFFECT_MASK)` and rewire `anchor`'s outgoing `BLUE_EFFECT_MASK` pipes to `newMask`.
        if (isMaskType && anchor.type in maskTypes) {
            val newMask = createDefaultNode(
                id = newId,
                name = newName,
                type = type,
                gridX = anchor.gridX + 120f,
                gridY = anchor.gridY,
                extraParams = extraParams
            )
            val rewiredPipes = composition.pipes.map { p ->
                if (p.fromNodeId == anchor.id && p.toPortRole == FusionPortRole.BLUE_EFFECT_MASK) {
                    p.copy(
                        id = "pipe_${newId}_to_${p.toNodeId}_mask",
                        fromNodeId = newId
                    )
                } else {
                    p
                }
            }
            val chainPipe = FusionPipe(
                id = "pipe_${anchor.id}_to_${newId}_mask",
                fromNodeId = anchor.id,
                toNodeId = newId,
                toPortRole = FusionPortRole.BLUE_EFFECT_MASK
            )
            return composition.copy(
                nodes = composition.nodes + newMask,
                pipes = rewiredPipes + chainPipe,
                selectedNodeId = newId
            )
        }

        // Mask nodes attach to BLUE_EFFECT_MASK on active processing/merge/generator nodes
        val anchorAcceptsEffectMask = anchor.type != FusionNodeType.MEDIA_IN &&
            anchor.type != FusionNodeType.MEDIA_OUT &&
            anchor.type !in maskTypes

        if (isMaskType && type != FusionNodeType.BITMAP_MASK && anchorAcceptsEffectMask) {
            val maskNode = createDefaultNode(
                id = newId,
                name = newName,
                type = type,
                gridX = anchor.gridX,
                gridY = (anchor.gridY - 95f).coerceAtLeast(20f),
                extraParams = extraParams
            )
            val maskPipe = FusionPipe(
                id = "pipe_${newId}_to_${anchor.id}_mask",
                fromNodeId = newId,
                toNodeId = anchor.id,
                toPortRole = FusionPortRole.BLUE_EFFECT_MASK
            )
            val cleanedPipes = composition.pipes.filterNot {
                it.toNodeId == anchor.id && it.toPortRole == FusionPortRole.BLUE_EFFECT_MASK
            }
            return composition.copy(
                nodes = composition.nodes + maskNode,
                pipes = cleanedPipes + maskPipe,
                selectedNodeId = newId
            )
        }

        // 3D & Particle workspace smart wiring via MAGENTA_PARTICLE_3D
        val is3DNode = type in setOf(
            FusionNodeType.SHAPE_3D,
            FusionNodeType.IMAGE_PLANE_3D,
            FusionNodeType.MERGE_3D,
            FusionNodeType.CAMERA_3D,
            FusionNodeType.POINT_LIGHT_3D,
            FusionNodeType.RENDERER_3D
        )
        val anchorIs3D = anchor.type in setOf(
            FusionNodeType.SHAPE_3D,
            FusionNodeType.IMAGE_PLANE_3D,
            FusionNodeType.MERGE_3D,
            FusionNodeType.CAMERA_3D,
            FusionNodeType.POINT_LIGHT_3D
        )
        val isParticleNode = type in setOf(
            FusionNodeType.P_EMITTER,
            FusionNodeType.P_DIRECTIONAL_FORCE,
            FusionNodeType.P_TURBULENCE,
            FusionNodeType.P_RENDER
        )
        val anchorIsParticle = anchor.type in setOf(
            FusionNodeType.P_EMITTER,
            FusionNodeType.P_DIRECTIONAL_FORCE,
            FusionNodeType.P_TURBULENCE
        )

        if ((is3DNode && anchorIs3D) || (isParticleNode && anchorIsParticle)) {
            val insertX = anchor.gridX + 140f
            val insertY = anchor.gridY
            val shiftedNodes = composition.nodes.map { n ->
                if (n.id != anchor.id && n.gridX >= insertX - 40f) n.copy(gridX = n.gridX + 140f) else n
            }
            val newNode = createDefaultNode(
                id = newId,
                name = newName,
                type = type,
                gridX = insertX,
                gridY = insertY,
                extraParams = extraParams
            )
            val outPortRole = if (type == FusionNodeType.RENDERER_3D || type == FusionNodeType.P_RENDER) {
                FusionPortRole.YELLOW_PRIMARY_BG
            } else {
                FusionPortRole.MAGENTA_PARTICLE_3D
            }
            val rewiredPipes = composition.pipes.map { p ->
                if (p.fromNodeId == anchor.id) p.copy(fromNodeId = newId, toPortRole = if (outPortRole == FusionPortRole.YELLOW_PRIMARY_BG && p.toPortRole == FusionPortRole.MAGENTA_PARTICLE_3D) FusionPortRole.YELLOW_PRIMARY_BG else p.toPortRole) else p
            }
            val upstreamPipe = FusionPipe(
                id = "pipe_${anchor.id}_to_${newId}_3d",
                fromNodeId = anchor.id,
                toNodeId = newId,
                toPortRole = FusionPortRole.MAGENTA_PARTICLE_3D
            )
            return composition.copy(
                nodes = shiftedNodes + newNode,
                pipes = rewiredPipes + upstreamPipe,
                selectedNodeId = newId
            )
        }

        // Auto-Merge for 0-input 2D Generators (`Background`, `FastNoise`, `Text+`, `Loader`, `Plasma`, `Mandelbrot`, `DaySky`)
        // while a 2D node is selected: existing stream -> Yellow BG, new Generator -> Green FG!
        val isZeroInputGenerator = type in setOf(
            FusionNodeType.BACKGROUND,
            FusionNodeType.FAST_NOISE,
            FusionNodeType.TEXT_PLUS,
            FusionNodeType.LOADER
        )
        val hasActiveStream = composition.pipes.any { it.fromNodeId == anchor.id } ||
            anchor.type == FusionNodeType.MEDIA_IN
        if (isZeroInputGenerator && hasActiveStream && anchor.type != FusionNodeType.MEDIA_OUT && !anchorIs3D && !anchorIsParticle) {
            var mergeSuffix = 1
            while (
                "Merge${mergeSuffix}" in existingNames ||
                "merge${mergeSuffix}" in existingIds ||
                "merge${mergeSuffix}" == newId
            ) {
                mergeSuffix++
            }
            val mergeId = "merge${mergeSuffix}"
            val mergeName = "Merge${mergeSuffix}"

            val insertX = anchor.gridX + 140f
            val insertY = anchor.gridY
            val shiftedNodes = composition.nodes.map { n ->
                if (n.id != anchor.id && n.gridX >= insertX - 40f) {
                    n.copy(gridX = n.gridX + 140f)
                } else {
                    n
                }
            }

            val generatorNode = createDefaultNode(
                id = newId,
                name = newName,
                type = type,
                gridX = insertX,
                gridY = (insertY - 95f).coerceAtLeast(20f),
                extraParams = extraParams
            )

            val mergeNode = FusionNode(
                id = mergeId,
                name = mergeName,
                type = FusionNodeType.MERGE,
                gridX = insertX,
                gridY = insertY
            )

            val rewiredPipes = composition.pipes.map { p ->
                if (p.fromNodeId == anchor.id) p.copy(fromNodeId = mergeId) else p
            }
            val bgPipe = FusionPipe(
                id = "pipe_${anchor.id}_to_${mergeId}_bg",
                fromNodeId = anchor.id,
                toNodeId = mergeId,
                toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
            )
            val fgPipe = FusionPipe(
                id = "pipe_${newId}_to_${mergeId}_fg",
                fromNodeId = newId,
                toNodeId = mergeId,
                toPortRole = FusionPortRole.GREEN_SECONDARY_FG
            )

            return composition.copy(
                nodes = shiftedNodes + listOf(generatorNode, mergeNode),
                pipes = rewiredPipes + listOf(bgPipe, fgPipe),
                selectedNodeId = newId
            )
        }

        // Standard inline downstream splice
        val insertX = anchor.gridX + 140f
        val insertY = anchor.gridY
        val shiftedNodes = composition.nodes.map { n ->
            if (n.id != anchor.id && n.gridX >= insertX - 40f) {
                n.copy(gridX = n.gridX + 140f)
            } else {
                n
            }
        }
        val newNode = createDefaultNode(
            id = newId,
            name = newName,
            type = type,
            gridX = insertX,
            gridY = insertY,
            extraParams = extraParams
        )

        val rewiredPipes = composition.pipes.map { p ->
            if (p.fromNodeId == anchor.id) p.copy(fromNodeId = newId) else p
        }
        val upstreamPipe = FusionPipe(
            id = "pipe_${anchor.id}_to_${newId}",
            fromNodeId = anchor.id,
            toNodeId = newId,
            toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
        )

        return composition.copy(
            nodes = shiftedNodes + newNode,
            pipes = rewiredPipes + upstreamPipe,
            selectedNodeId = newId
        )
    }

    /**
     * Connects `fromNodeId` output square to `(toNodeId, toPortRole)`, preventing self-loops and DAG cycles.
     */
    fun connectPorts(
        composition: FusionComposition,
        fromNodeId: String,
        toNodeId: String,
        toPortRole: FusionPortRole
    ): FusionComposition {
        if (fromNodeId == toNodeId || toPortRole == FusionPortRole.OUTPUT_SQUARE) return composition
        if (wouldCreateCycle(composition.pipes, fromNodeId, toNodeId)) return composition
        // Allow multiple 3D/particle branches into MERGE_3D; single input per port role otherwise
        val toNode = composition.nodes.firstOrNull { it.id == toNodeId } ?: return composition
        val allowMultiOnPort = toNode.type == FusionNodeType.MERGE_3D && toPortRole == FusionPortRole.MAGENTA_PARTICLE_3D
        val cleaned = if (allowMultiOnPort) {
            composition.pipes.filterNot { it.fromNodeId == fromNodeId && it.toNodeId == toNodeId && it.toPortRole == toPortRole }
        } else {
            composition.pipes.filterNot { it.toNodeId == toNodeId && it.toPortRole == toPortRole }
        }
        val newPipe = FusionPipe(
            id = "pipe_${fromNodeId}_to_${toNodeId}_${toPortRole.name.lowercase()}_${cleaned.size}",
            fromNodeId = fromNodeId,
            toNodeId = toNodeId,
            toPortRole = toPortRole
        )
        return composition.copy(
            pipes = cleaned + newPipe,
            selectedNodeId = toNodeId
        )
    }

    /**
     * Disconnects a single pipe by [pipeId].
     */
    fun disconnectPipe(composition: FusionComposition, pipeId: String): FusionComposition =
        composition.copy(pipes = composition.pipes.filterNot { it.id == pipeId })

    /**
     * Splices an existing disconnected/free [nodeId] inline onto [pipeId] when dragged onto a wire.
     * Zero-input 2D generators (`TEXT_PLUS`, `BACKGROUND`, `FAST_NOISE`, `LOADER`) automatically spawn
     * a `MergeN` node inline (`fromNodeId -> MergeN.YELLOW_PRIMARY_BG`, `generator -> MergeN.GREEN_SECONDARY_FG`,
     * `MergeN -> toNodeId`) with the generator positioned cleanly above `MergeN`.
     */
    fun spliceNodeOntoPipe(
        composition: FusionComposition,
        nodeId: String,
        pipeId: String
    ): FusionComposition {
        val pipe = composition.pipes.firstOrNull { it.id == pipeId } ?: return composition
        val node = composition.nodes.firstOrNull { it.id == nodeId } ?: return composition
        if (pipe.fromNodeId == nodeId || pipe.toNodeId == nodeId) return composition
        if (node.type == FusionNodeType.MEDIA_IN || node.type == FusionNodeType.MEDIA_OUT) return composition

        val isZeroInputGenerator = node.type in setOf(
            FusionNodeType.TEXT_PLUS,
            FusionNodeType.BACKGROUND,
            FusionNodeType.FAST_NOISE,
            FusionNodeType.LOADER
        )
        val hasNoOutgoingPipes = composition.pipes.none { it.fromNodeId == nodeId }

        if (isZeroInputGenerator && hasNoOutgoingPipes) {
            val withoutTargetPipe = composition.pipes.filterNot { it.id == pipeId }
            if (wouldCreateCycle(withoutTargetPipe, nodeId, pipe.toNodeId)) return composition

            val existingIds = composition.nodes.map { it.id }.toSet()
            val existingNames = composition.nodes.map { it.name }.toSet()
            var mergeSuffix = 1
            while ("Merge${mergeSuffix}" in existingNames || "merge${mergeSuffix}" in existingIds) {
                mergeSuffix++
            }
            val mergeId = "merge${mergeSuffix}"
            val mergeName = "Merge${mergeSuffix}"

            val fromNode = composition.nodes.firstOrNull { it.id == pipe.fromNodeId }
            val toNode = composition.nodes.firstOrNull { it.id == pipe.toNodeId }
            val minMergeX = (fromNode?.gridX ?: 60f) + 140f
            val mergeX = if (fromNode != null) {
                max(minMergeX, node.gridX.coerceAtLeast(16f)).let { raw ->
                    if (toNode != null && toNode.gridX >= minMergeX + 120f) min(raw, toNode.gridX - 40f) else minMergeX
                }
            } else {
                node.gridX.coerceAtLeast(16f)
            }
            val baseMergeY = toNode?.gridY ?: fromNode?.gridY ?: max(115f, node.gridY)
            val genY = (baseMergeY - 95f).coerceAtLeast(20f)
            val effectiveMergeY = if (baseMergeY - genY < 60f) genY + 95f else baseMergeY
            val needsDownstreamShift = toNode != null && toNode.gridX < mergeX + 110f

            val updatedNodes = composition.nodes.map { n ->
                when {
                    n.id == nodeId -> n.copy(gridX = mergeX, gridY = genY)
                    needsDownstreamShift && n.id != fromNode?.id && n.gridX >= mergeX - 40f ->
                        n.copy(gridX = n.gridX + 140f)
                    else -> n
                }
            }
            val mergeNode = FusionNode(
                id = mergeId,
                name = mergeName,
                type = FusionNodeType.MERGE,
                gridX = mergeX,
                gridY = effectiveMergeY
            )
            val bgPipe = FusionPipe(
                id = "pipe_${pipe.fromNodeId}_to_${mergeId}_bg",
                fromNodeId = pipe.fromNodeId,
                toNodeId = mergeId,
                toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
            )
            val fgPipe = FusionPipe(
                id = "pipe_${nodeId}_to_${mergeId}_fg",
                fromNodeId = nodeId,
                toNodeId = mergeId,
                toPortRole = FusionPortRole.GREEN_SECONDARY_FG
            )
            val outPipe = FusionPipe(
                id = "pipe_${mergeId}_to_${pipe.toNodeId}_${pipe.toPortRole.name.lowercase()}",
                fromNodeId = mergeId,
                toNodeId = pipe.toNodeId,
                toPortRole = pipe.toPortRole
            )
            return composition.copy(
                nodes = updatedNodes + mergeNode,
                pipes = withoutTargetPipe + listOf(bgPipe, fgPipe, outPipe),
                selectedNodeId = nodeId
            )
        }

        val withoutTargetPipe = composition.pipes.filterNot {
            it.id == pipeId || (it.toNodeId == nodeId && it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG)
        }
        if (wouldCreateCycle(withoutTargetPipe, pipe.fromNodeId, nodeId) ||
            wouldCreateCycle(withoutTargetPipe, nodeId, pipe.toNodeId)
        ) {
            return composition
        }

        val inRole = if (node.type in setOf(FusionNodeType.MERGE_3D, FusionNodeType.RENDERER_3D, FusionNodeType.P_DIRECTIONAL_FORCE, FusionNodeType.P_TURBULENCE, FusionNodeType.P_RENDER)) {
            FusionPortRole.MAGENTA_PARTICLE_3D
        } else {
            FusionPortRole.YELLOW_PRIMARY_BG
        }

        val p1 = FusionPipe(
            id = "pipe_${pipe.fromNodeId}_to_${nodeId}_${inRole.name.lowercase()}",
            fromNodeId = pipe.fromNodeId,
            toNodeId = nodeId,
            toPortRole = inRole
        )
        val p2 = FusionPipe(
            id = "pipe_${nodeId}_to_${pipe.toNodeId}_${pipe.toPortRole.name.lowercase()}",
            fromNodeId = nodeId,
            toNodeId = pipe.toNodeId,
            toPortRole = pipe.toPortRole
        )
        return composition.copy(pipes = withoutTargetPipe + listOf(p1, p2), selectedNodeId = nodeId)
    }

    private fun wouldCreateCycle(pipes: List<FusionPipe>, fromNodeId: String, toNodeId: String): Boolean {
        if (fromNodeId == toNodeId) return true
        val visited = HashSet<String>()
        val stack = ArrayDeque<String>()
        stack.add(toNodeId)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            if (cur == fromNodeId) return true
            if (visited.add(cur)) {
                pipes.forEach { p ->
                    if (p.fromNodeId == cur) stack.add(p.toNodeId)
                }
            }
        }
        return false
    }

    /**
     * Deletes [nodeId] from [composition] while automatically healing any serial
     * `YELLOW_PRIMARY_BG` (or `MAGENTA_PARTICLE_3D`) -> output pipe passing through it.
     */
    fun deleteNode(composition: FusionComposition, nodeId: String): FusionComposition {
        val target = composition.nodes.firstOrNull { it.id == nodeId } ?: return composition
        if (target.isLocked) return composition
        val primaryInPipe = composition.pipes.firstOrNull {
            it.toNodeId == nodeId && (it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG || it.toPortRole == FusionPortRole.MAGENTA_PARTICLE_3D)
        }
        val upstreamId = primaryInPipe?.fromNodeId

        val healedPipes = ArrayList<FusionPipe>(composition.pipes.size)
        for (pipe in composition.pipes) {
            when {
                pipe.toNodeId == nodeId -> {}
                pipe.fromNodeId == nodeId -> {
                    if (upstreamId != null && upstreamId != pipe.toNodeId) {
                        val healed = pipe.copy(
                            id = "pipe_${upstreamId}_to_${pipe.toNodeId}_${pipe.toPortRole.name.lowercase()}",
                            fromNodeId = upstreamId
                        )
                        val duplicate = healedPipes.any {
                            it.fromNodeId == healed.fromNodeId &&
                                it.toNodeId == healed.toNodeId &&
                                it.toPortRole == healed.toPortRole
                        }
                        if (!duplicate) healedPipes.add(healed)
                    }
                }
                else -> healedPipes.add(pipe)
            }
        }

        val remainingNodes = composition.nodes.filterNot { it.id == target.id }
        val fallbackSelected = upstreamId ?: remainingNodes.firstOrNull()?.id

        return composition.copy(
            nodes = remainingNodes,
            pipes = healedPipes,
            selectedNodeId = if (composition.selectedNodeId == nodeId) fallbackSelected else composition.selectedNodeId,
            viewer1NodeId = if (composition.viewer1NodeId == nodeId) fallbackSelected else composition.viewer1NodeId,
            viewer2NodeId = if (composition.viewer2NodeId == nodeId) {
                remainingNodes.firstOrNull { it.type == FusionNodeType.MEDIA_OUT }?.id ?: fallbackSelected
            } else {
                composition.viewer2NodeId
            }
        )
    }

    // =========================================================================
    // 1-LINE PUBLIC MEMBER FORWARDERS (ZERO-BREAKAGE MODULE API)
    // 1行パブリックメンバーフォワーダー（外部呼び出し互換性を100%維持する委譲API）
    // =========================================================================

    fun evaluateAnimCurveValue(spec: AnimCurveModifierSpec, normalizedProgress: Float): Float =
        evaluateAnimCurveValueImpl(spec, normalizedProgress)

    fun evaluateAnimatedParam(
        node: FusionNode, paramName: String, baseValue: Float, frameIndex: Long,
        totalDurationFrames: Long = 120L, transitionProgress: Float? = null
    ): Float = evaluateAnimatedParamImpl(node, paramName, baseValue, frameIndex, totalDurationFrames, transitionProgress)

    fun evaluateKeyframeList(keyframes: List<KeyframePoint>, frameIndex: Long, loop: Boolean = false): Float =
        evaluateKeyframeListImpl(keyframes, frameIndex, loop)

    fun evaluateSimpleExpression(rawExpression: String, frameIndex: Long, currentValue: Float = 0f, node: FusionNode? = null): Float? =
        evaluateSimpleExpressionImpl(rawExpression, frameIndex, currentValue, node)

    fun defaultExtraParamValue(key: String): Float = defaultExtraParamValueImpl(key)

    fun evaluateStyledTextAt(node: FusionNode, frameIndex: Long): String =
        evaluateStyledTextAtImpl(node, frameIndex)

    fun toggleKeyframeAtCurrentFrame(node: FusionNode, paramName: String, localFrame: Long, fallbackDefault: Float? = null): FusionNode =
        toggleKeyframeAtCurrentFrameImpl(node, paramName, localFrame, fallbackDefault)

    fun resolveAnimatedNode(
        node: FusionNode, frameIndex: Long, totalDurationFrames: Long = 120L, transitionProgress: Float? = null
    ): FusionNode = resolveAnimatedNodeImpl(node, frameIndex, totalDurationFrames, transitionProgress)

    fun trackPatchSad(
        prevPixels: IntArray, currPixels: IntArray, width: Int, height: Int,
        centerX: Float, centerY: Float, patternHalfSizeNorm: Float = 0.045f, searchHalfSizeNorm: Float = 0.11f
    ): Pair<Float, Float> = trackPatchSadImpl(prevPixels, currPixels, width, height, centerX, centerY, patternHalfSizeNorm, searchHalfSizeNorm)

    fun defaultPolygonVertices(): List<CurveControlPoint> = defaultPolygonVerticesImpl()
}
