package io.github.bookcut.studio.engine.fusion

import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine.Affine2D
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine.FusionImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * VFX Color Grading, Porter-Duff `Merge`, Concatenated `Transform` & Spatial Warp Nodes (`engine/fusion`).
 *
 * Implements:
 * 1. Straight-alpha-aware (`preDividePostMultiply`) color nodes: tonal-range `ColorCorrector`
 *    ([evalColorCorrectorNode]), multi-mode `BrightnessContrast` ([evalBrightnessContrastNode] hosting
 *    `ColorGain`, `Gamut` sRGB/Rec.709/Linear, `OCIOColorSpace` ACES/AgX filmic, and Kelvin `WhiteBalance`),
 *    256-entry spline `ColorCurves` ([evalColorCurvesNode]), and sector-weighted `HueCurves` ([evalHueCurvesNode]).
 * 2. Concatenated `Transform` ([evalTransformNode]) deferring `Affine2D` resampling until a pixel consumer
 *    or `flattenTransform`, and `Merge` ([evalMergeNode]) combining foreground `Affine2D` concatenation with
 *    8 Porter-Duff operators (`Over`, `In`, `Held Out`, `Atop`, `XOR`, `Under`, `Mask`, `Stencil`), separable
 *    blend modes, `Subtractive/Additive` premultiply mix, `AlphaGain`, and `BurnIn`.
 * 3. `Dissolve`, 9-op `ChannelBooleans`, `Crop`, CinemaScope `Letterbox`, exact 3x3 projective homography
 *    `CornerPin` ([evalCornerPinNode]), 3D perspective card `DVE` ([evalDveNode]), `GridWarp`, `Displace`, and `Duplicate`.
 *
 * BookCut Studio VFX カラーノード・Porter-Duff `Merge` 合成・遅延結合 `Transform`・空間ワープノード群 (`engine/fusion`)。
 * 1. プリディバイド/ポストマルチプライ対応カラー処理：シャドウ/ミッド/ハイライト別 `ColorCorrector`、
 *    サブツール統合型 `BrightnessContrast` (`ColorGain` / `Gamut` / `OCIOColorSpace` / `WhiteBalance`)、`ColorCurves`、`HueCurves`。
 * 2. アフィン行列を遅延結合する劣化ゼロ `Transform` ([evalTransformNode])、および全8種 Porter-Duff 演算子・ブレンドモード・
 *    `Subtractive/Additive`・`AlphaGain`・`BurnIn` を完全実装した `Merge` ([evalMergeNode])。
 * 3. `Dissolve`、`ChannelBooleans`、`Crop`、`Letterbox`、厳密な 3x3 射影ホモグラフィ逆変換による `CornerPin`、
 *    3D回転パースペクティブ `DVE`、メッシュ変形 `GridWarp`、屈折マップ `Displace`、反復合成 `Duplicate` を提供します。
 */

// =========================================================================
// COLOR NODE IMPLEMENTATIONS (PRE-DIVIDE / POST-MULTIPLY LINEAR-LIGHT)
// カラー補正ノード実装（プリディバイド／ポストマルチプライ対応リニアライト処理）
// =========================================================================

/**
 * Full `ColorCorrector [CC]` evaluating Master + Shadows/Midtones/Highlights ranges:
 * `ccHueShift`, `ccSaturation`, `ccTintAngle`, `ccTintStrength`, `ccLift`, `ccGamma`,
 * `ccGain` + `colorR/G/B`, `ccContrast`, `ccBrightness`, and `preDividePostMultiply`.
 *
 * マスターおよびシャドウ/ミッドトーン/ハイライト領域別の色相・彩度・ティント・Lift/Gamma/Gainとプリディバイド処理を実行します。
 */
internal fun FusionFlowEngine.evalColorCorrectorNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = input.a.copyOf()

    val masterGain = node.extraParams["ccGain"] ?: 1f
    val gainR = node.colorR * masterGain
    val gainG = node.colorG * masterGain
    val gainB = node.colorB * masterGain
    val lift = node.ccLift
    val invGamma = 1f / node.ccGamma.coerceAtLeast(0.05f)
    val contrast = node.ccContrast
    val brightness = node.ccBrightness

    // Support legacy Inspector fallback if `size` or `angle` was modified on a CC node while ccSat/ccHue stayed default
    val satMaster = if (abs(node.ccSaturation - 1f) > 1e-4f) node.ccSaturation else if (abs(node.size - 1f) > 1e-4f) node.size else 1f
    val hueDeg = if (abs(node.ccHueShift) > 1e-4f) {
        // If normalized [-1..1] vs degrees [-180..180]: Inspector slider uses [-180..180] degrees (or [-1..1] turns if small? Keep degrees!)
        node.ccHueShift
    } else {
        node.angle
    }
    val hueRad = (hueDeg * PI.toFloat()) / 180f
    val cosH = cos(hueRad)
    val sinH = sin(hueRad)

    val tintStrength = (node.extraParams["ccTintStrength"] ?: 0f).coerceIn(0f, 2f)
    val tintRad = ((node.extraParams["ccTintAngle"] ?: 0f) * PI.toFloat()) / 180f
    val tintDr = tintStrength * 0.35f * cos(tintRad)
    val tintDg = tintStrength * 0.35f * cos(tintRad - 2.094395f)
    val tintDb = tintStrength * 0.35f * cos(tintRad + 2.094395f)

    // Tonal range modifiers (Shadows / Midtones / Highlights)
    val shLift = node.extraParams["ccShadowLift"] ?: 0f
    val shGain = node.extraParams["ccShadowGain"] ?: 1f
    val midGamma = (node.extraParams["ccMidGamma"] ?: 1f).coerceAtLeast(0.1f)
    val hiGain = node.extraParams["ccHighGain"] ?: 1f
    val shSat = node.extraParams["ccSatShadows"] ?: 1f
    val midSat = node.extraParams["ccSatMidtones"] ?: 1f
    val hiSat = node.extraParams["ccSatHighlights"] ?: 1f
    val hasRanges = abs(shLift) > EPS || abs(shGain - 1f) > EPS || abs(midGamma - 1f) > EPS ||
        abs(hiGain - 1f) > EPS || abs(shSat - 1f) > EPS || abs(midSat - 1f) > EPS || abs(hiSat - 1f) > EPS

    for (i in 0 until count) {
        val alpha = a[i]
        val preDiv = node.preDividePostMultiply && alpha > EPS
        var sr = if (preDiv) input.r[i] / alpha else input.r[i]
        var sg = if (preDiv) input.g[i] / alpha else input.g[i]
        var sb = if (preDiv) input.b[i] / alpha else input.b[i]

        val inLum = 0.2126f * sr + 0.7152f * sg + 0.0722f * sb
        var wS = 0f; var wM = 0f; var wH = 0f
        if (hasRanges) {
            wS = 1f - smoothstep(0.0f, 0.45f, inLum)
            wH = smoothstep(0.55f, 1.0f, inLum)
            wM = (1f - wS - wH).coerceAtLeast(0f)
            val rangeGain = wS * shGain + wM * 1f + wH * hiGain
            sr = sr * rangeGain + wS * shLift
            sg = sg * rangeGain + wS * shLift
            sb = sb * rangeGain + wS * shLift
        }

        // Master Gain + Lift + Brightness
        sr = sr * gainR + lift + brightness + tintDr
        sg = sg * gainG + lift + brightness + tintDg
        sb = sb * gainB + lift + brightness + tintDb

        // Contrast around 0.5
        if (abs(contrast - 1f) > EPS) {
            sr = 0.5f + (sr - 0.5f) * contrast
            sg = 0.5f + (sg - 0.5f) * contrast
            sb = 0.5f + (sb - 0.5f) * contrast
        }

        // Gamma
        val effInvGamma = if (hasRanges && abs(midGamma - 1f) > EPS) {
            invGamma / (1f + (midGamma - 1f) * wM).coerceAtLeast(0.1f)
        } else invGamma
        if (abs(effInvGamma - 1f) > EPS) {
            sr = if (sr > 0f) sr.pow(effInvGamma) else sr
            sg = if (sg > 0f) sg.pow(effInvGamma) else sg
            sb = if (sb > 0f) sb.pow(effInvGamma) else sb
        }

        // Hue rotation & Saturation in luma-preserving Rec.709 opponent plane
        val effSat = if (hasRanges) satMaster * (wS * shSat + wM * midSat + wH * hiSat) else satMaster
        if (abs(hueDeg) > EPS || abs(effSat - 1f) > EPS) {
            val y = 0.2126f * sr + 0.7152f * sg + 0.0722f * sb
            val cb = sb - y
            val cr = sr - y
            val rCb = (cb * cosH - cr * sinH) * effSat
            val rCr = (cb * sinH + cr * cosH) * effSat
            sr = y + rCr
            sb = y + rCb
            sg = (y - 0.2126f * sr - 0.0722f * sb) / 0.7152f
        }

        val postScale = if (preDiv) alpha else 1f
        r[i] = sr * postScale
        g[i] = sg * postScale
        b[i] = sb * postScale
    }

    val wet = FusionImage(w, h, r, g, b, a)
    return applyCommonMaskAndBlend(node, input, wet, effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalBrightnessContrastNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val subTool = (node.extraParams["subTool"] ?: 0f).roundToInt()
    val w = input.width
    val h = input.height
    val count = w * h
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = input.a.copyOf()

    val gainMaster = node.extraParams["bcGain"] ?: 1f
    val clipBlack = (node.extraParams["clipBlack"] ?: 0f) > 0.5f
    val clipWhite = (node.extraParams["clipWhite"] ?: 0f) > 0.5f
    val invGamma = 1f / node.ccGamma.coerceAtLeast(0.05f)
    val gamutSrc = (node.extraParams["gamutSrc"] ?: 1f).roundToInt() // 0=None, 1=sRGB, 2=Rec709, 3=Linear
    val gamutDst = (node.extraParams["gamutDst"] ?: 3f).roundToInt()
    val ocioMode = (node.extraParams["ocioMode"] ?: 1f).roundToInt() // 1=Linear->ACES Filmic, 2=ACEScct->Rec709, 3=AgX
    val wbTemp = node.extraParams["wbTemp"] ?: 6500f
    val wbTint = node.extraParams["wbTint"] ?: 0f
    val tempShift = ((wbTemp - 6500f) / 4500f).coerceIn(-1f, 1f)
    val tintShift = (wbTint / 100f).coerceIn(-1f, 1f)

    for (i in 0 until count) {
        val alpha = a[i]
        val preDiv = node.preDividePostMultiply && alpha > EPS
        var sr = if (preDiv) input.r[i] / alpha else input.r[i]
        var sg = if (preDiv) input.g[i] / alpha else input.g[i]
        var sb = if (preDiv) input.b[i] / alpha else input.b[i]

        when (subTool) {
            1 -> { // ColorGain
                sr = (sr * node.colorR + node.ccLift).let { if (it > 0f && abs(invGamma - 1f) > EPS) it.pow(invGamma) else it }
                sg = (sg * node.colorG + node.ccLift).let { if (it > 0f && abs(invGamma - 1f) > EPS) it.pow(invGamma) else it }
                sb = (sb * node.colorB + node.ccLift).let { if (it > 0f && abs(invGamma - 1f) > EPS) it.pow(invGamma) else it }
                a[i] = (alpha * node.colorA).coerceIn(0f, 1f)
            }
            2 -> { // Gamut (Remove / Add Gamma)
                fun toLin(v: Float, sp: Int): Float = when (sp) {
                    1 -> if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
                    2 -> if (v < 0.081f) v / 4.5f else ((v + 0.099f) / 1.099f).pow(1f / 0.45f)
                    else -> v
                }
                fun fromLin(v: Float, sp: Int): Float = when (sp) {
                    1 -> if (v <= 0.0031308f) v * 12.92f else 1.055f * max(0f, v).pow(1f / 2.4f) - 0.055f
                    2 -> if (v < 0.018f) v * 4.5f else 1.099f * max(0f, v).pow(0.45f) - 0.099f
                    else -> v
                }
                sr = fromLin(toLin(sr, gamutSrc), gamutDst)
                sg = fromLin(toLin(sg, gamutSrc), gamutDst)
                sb = fromLin(toLin(sb, gamutSrc), gamutDst)
            }
            3 -> { // OCIOColorSpace (ACES / AgX Filmic RRT+ODT)
                fun acesFilm(x: Float): Float {
                    val v = max(0f, x * gainMaster)
                    return ((v * (2.51f * v + 0.03f)) / (v * (2.43f * v + 0.59f) + 0.14f)).coerceIn(0f, 1f)
                }
                when (ocioMode) {
                    2 -> { // Log -> Rec.709 S-curve
                        sr = smoothstep(0.04f, 0.96f, sr * gainMaster)
                        sg = smoothstep(0.04f, 0.96f, sg * gainMaster)
                        sb = smoothstep(0.04f, 0.96f, sb * gainMaster)
                    }
                    else -> {
                        sr = acesFilm(sr); sg = acesFilm(sg); sb = acesFilm(sb)
                    }
                }
            }
            4 -> { // WhiteBalance (Kelvin Temp + Tint)
                sr *= (1f + tempShift * 0.38f + tintShift * 0.10f)
                sg *= (1f - tintShift * 0.25f)
                sb *= (1f - tempShift * 0.38f + tintShift * 0.10f)
            }
            else -> { // Standard BrightnessContrast
                sr = (sr * gainMaster * node.colorR) + node.ccLift + node.ccBrightness
                sg = (sg * gainMaster * node.colorG) + node.ccLift + node.ccBrightness
                sb = (sb * gainMaster * node.colorB) + node.ccLift + node.ccBrightness
                if (abs(node.ccContrast - 1f) > EPS) {
                    sr = 0.5f + (sr - 0.5f) * node.ccContrast
                    sg = 0.5f + (sg - 0.5f) * node.ccContrast
                    sb = 0.5f + (sb - 0.5f) * node.ccContrast
                }
                if (abs(invGamma - 1f) > EPS) {
                    sr = if (sr > 0f) sr.pow(invGamma) else sr
                    sg = if (sg > 0f) sg.pow(invGamma) else sg
                    sb = if (sb > 0f) sb.pow(invGamma) else sb
                }
                if (abs(node.ccSaturation - 1f) > EPS) {
                    val lum = 0.2126f * sr + 0.7152f * sg + 0.0722f * sb
                    sr = lum + (sr - lum) * node.ccSaturation
                    sg = lum + (sg - lum) * node.ccSaturation
                    sb = lum + (sb - lum) * node.ccSaturation
                }
                if (clipBlack) { sr = max(0f, sr); sg = max(0f, sg); sb = max(0f, sb) }
                if (clipWhite) { sr = min(1f, sr); sg = min(1f, sg); sb = min(1f, sb) }
            }
        }

        val postScale = if (preDiv) a[i] else 1f
        r[i] = sr * postScale
        g[i] = sg * postScale
        b[i] = sb * postScale
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, r, g, b, a), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalColorCurvesNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val pts = if (node.polygonVertices.size >= 2) {
        node.polygonVertices.sortedBy { it.x }
    } else {
        val sh = node.extraParams["curveShadow"] ?: 0.25f
        val mid = node.extraParams["curveMid"] ?: 0.50f
        val hi = node.extraParams["curveHigh"] ?: 0.75f
        listOf(
            CurveControlPoint(0f, node.ccLift.coerceIn(0f, 0.5f)),
            CurveControlPoint(0.25f, sh),
            CurveControlPoint(0.50f, mid),
            CurveControlPoint(0.75f, hi),
            CurveControlPoint(1f, 1f)
        )
    }
    val lut = FloatArray(256) { idx ->
        val x = idx / 255f
        evalPiecewiseCurve(pts, x)
    }
    val count = input.width * input.height
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    for (i in 0 until count) {
        val al = input.a[i]
        val pre = al > EPS && node.preDividePostMultiply
        val sr = if (pre) input.r[i] / al else input.r[i]
        val sg = if (pre) input.g[i] / al else input.g[i]
        val sb = if (pre) input.b[i] / al else input.b[i]
        val mr = sampleLut1D(lut, sr) * node.colorR
        val mg = sampleLut1D(lut, sg) * node.colorG
        val mb = sampleLut1D(lut, sb) * node.colorB
        val post = if (pre) al else 1f
        r[i] = mr * post
        g[i] = mg * post
        b[i] = mb * post
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(input.width, input.height, r, g, b, input.a.copyOf()), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalHueCurvesNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val count = input.width * input.height
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val hueShift = node.ccHueShift / 360f
    val satGain = node.ccSaturation
    val redSat = node.extraParams["hueRedSat"] ?: 1f
    val greenSat = node.extraParams["hueGreenSat"] ?: 1f
    val blueSat = node.extraParams["hueBlueSat"] ?: 1f
    for (i in 0 until count) {
        val al = input.a[i]
        val pre = al > EPS
        val sr = (if (pre) input.r[i] / al else input.r[i]).coerceIn(0f, 1f)
        val sg = (if (pre) input.g[i] / al else input.g[i]).coerceIn(0f, 1f)
        val sb = (if (pre) input.b[i] / al else input.b[i]).coerceIn(0f, 1f)
        val hsv = rgbToHsv(sr, sg, sb)
        val h01 = hsv[0]
        val wR = max(0f, 1f - min(abs(h01), abs(1f - h01)) * 4f)
        val wG = max(0f, 1f - abs(h01 - 0.333f) * 4f)
        val wB = max(0f, 1f - abs(h01 - 0.667f) * 4f)
        val sectorSat = 1f + wR * (redSat - 1f) + wG * (greenSat - 1f) + wB * (blueSat - 1f)
        val nh = ((h01 + hueShift) % 1f + 1f) % 1f
        val ns = (hsv[1] * satGain * sectorSat).coerceIn(0f, 1f)
        val nv = (hsv[2] + node.ccBrightness).coerceIn(0f, 1f)
        val rgb = hsvToRgb(nh, ns, nv)
        val post = if (pre) al else 1f
        r[i] = rgb[0] * post
        g[i] = rgb[1] * post
        b[i] = rgb[2] * post
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(input.width, input.height, r, g, b, input.a.copyOf()), effectMask, garbageMask)
}

// =========================================================================
// COMPOSITE, CONCATENATED TRANSFORM, HOMOGRAPHY & WARP IMPLEMENTATIONS
// Porter-Duff Merge 合成・遅延結合 Transform・射影ホモグラフィ CornerPin・3D DVE・ワープ
// =========================================================================

internal fun FusionFlowEngine.evalTransformNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val aspect = input.width.toFloat() / input.height.coerceAtLeast(1).toFloat()
    val localMtx = Affine2D.fromFusionTransform(
        centerX = node.centerX,
        centerY = node.centerY,
        size = node.size,
        angleDeg = node.angle,
        aspect = aspect,
        sizeY = node.sizeY,
        useIndependentXY = !node.useSizeAndAspect,
        pivotX = node.pivotX,
        pivotY = node.pivotY,
        flipH = node.flipH,
        flipV = node.flipV
    )
    val combinedMtx = input.pendingTransform.then(localMtx)

    val hasMaskOrPartialBlend = effectMask != null || garbageMask != null || node.blend < 1f - EPS
    if (!node.flattenTransform && !hasMaskOrPartialBlend) {
        return FusionImage(
            width = input.width,
            height = input.height,
            r = input.r,
            g = input.g,
            b = input.b,
            a = input.a,
            pendingTransform = combinedMtx,
            edgesMode = node.edgesMode
        )
    }

    val dry = input.flattened()
    val wet = rasterizeTransform(
        src = FusionImage(input.width, input.height, input.r, input.g, input.b, input.a, Affine2D.IDENTITY),
        matrix = combinedMtx,
        outWidth = input.width,
        outHeight = input.height,
        edgesMode = node.edgesMode
    )
    return applyCommonMaskAndBlend(node, dry, wet, effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalMergeNode(
    node: FusionNode,
    bgInput: FusionImage?,
    fgInput: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?,
    defaultWidth: Int,
    defaultHeight: Int
): FusionImage {
    val bg = bgInput?.flattened() ?: FusionImage.transparent(defaultWidth, defaultHeight)
    if (fgInput == null) return bg

    val w = bg.width
    val h = bg.height
    val aspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
    val mergeFgMtx = Affine2D.fromFusionTransform(
        centerX = node.centerX,
        centerY = node.centerY,
        size = node.size,
        angleDeg = node.angle,
        aspect = aspect,
        sizeY = node.sizeY,
        useIndependentXY = !node.useSizeAndAspect,
        pivotX = node.pivotX,
        pivotY = node.pivotY,
        flipH = node.flipH,
        flipV = node.flipV
    )
    val totalFgMtx = fgInput.pendingTransform.then(mergeFgMtx)
    val fg = if (totalFgMtx.isIdentity() && fgInput.width == w && fgInput.height == h) {
        fgInput
    } else {
        rasterizeTransform(
            src = FusionImage(fgInput.width, fgInput.height, fgInput.r, fgInput.g, fgInput.b, fgInput.a),
            matrix = totalFgMtx,
            outWidth = w,
            outHeight = h,
            edgesMode = node.edgesMode
        )
    }

    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)

    val applyMode = node.mergeApplyMode.trim().lowercase()
    val op = node.mergeOperator.trim().lowercase()
    val subAdd = node.mergeSubtractiveAdditive.coerceIn(0f, 1f)
    val alphaGain = node.mergeAlphaGain.coerceIn(0f, 1f)
    val burnIn = node.mergeBurnIn.coerceIn(0f, 1f)

    for (i in 0 until count) {
        val rB = bg.r[i]
        val gB = bg.g[i]
        val bB = bg.b[i]
        val aB = bg.a[i].coerceIn(0f, 1f)

        val rawRF = fg.r[i]
        val rawGF = fg.g[i]
        val rawBF = fg.b[i]
        val rawAF = fg.a[i].coerceIn(0f, 1f)

        val fgFactor = subAdd + (1f - subAdd) * rawAF
        val rF = rawRF * fgFactor
        val gF = rawGF * fgFactor
        val bF = rawBF * fgFactor

        val aF = (rawAF * alphaGain).coerceIn(0f, 1f)
        val aFOcc = (aF * (1f - burnIn)).coerceIn(0f, 1f)

        if (applyMode == "normal") {
            var x = 1f
            var y = 1f - aFOcc
            var ax = 1f
            var ay = 1f - aFOcc

            when (op) {
                "over" -> { x = 1f; y = 1f - aFOcc; ax = 1f; ay = 1f - aFOcc }
                "in" -> { x = aB; y = 0f; ax = aB; ay = 0f }
                "held out", "heldout", "out" -> { x = 1f - aB; y = 0f; ax = 1f - aB; ay = 0f }
                "atop" -> { x = aB; y = 1f - aFOcc; ax = aB; ay = 1f - aFOcc }
                "xor" -> { x = 1f - aB; y = 1f - aFOcc; ax = 1f - aB; ay = 1f - aFOcc }
                "under" -> { x = 1f - aB; y = 1f; ax = 1f - aB; ay = 1f }
                "mask" -> { x = 0f; y = aF; ax = 0f; ay = aF }
                "stencil" -> { x = 0f; y = 1f - aF; ax = 0f; ay = 1f - aF }
            }

            outR[i] = rF * x + rB * y
            outG[i] = gF * x + gB * y
            outB[i] = bF * x + bB * y
            outA[i] = (aF * ax + aB * ay).coerceIn(0f, 1f)
        } else {
            val srF = if (rawAF > EPS) (rF / rawAF) else rF
            val sgF = if (rawAF > EPS) (gF / rawAF) else gF
            val sbF = if (rawAF > EPS) (bF / rawAF) else bF

            val srB = if (aB > EPS) (rB / aB) else rB
            val sgB = if (aB > EPS) (gB / aB) else gB
            val sbB = if (aB > EPS) (bB / aB) else bB

            val br = evalBlendMode1D(srB, srF, applyMode)
            val bgCh = evalBlendMode1D(sgB, sgF, applyMode)
            val bb = evalBlendMode1D(sbB, sbF, applyMode)

            if (applyMode == "add" || applyMode == "linear dodge" || applyMode == "linear dodge (add)") {
                outR[i] = rB + rF * alphaGain
                outG[i] = gB + gF * alphaGain
                outB[i] = bB + bF * alphaGain
                outA[i] = (aF + aB * (1f - aFOcc)).coerceIn(0f, 1f)
            } else if (applyMode == "dissolve") {
                val px = i % w.coerceAtLeast(1)
                val py = i / w.coerceAtLeast(1)
                var hBits = (px * 374761393) xor (py * 668265263) xor (i * 1274126177)
                hBits = (hBits xor (hBits ushr 13)) * 1274126177
                hBits = hBits xor (hBits ushr 16)
                val rand01 = (hBits and 0x7FFFFFFF).toFloat() / Int.MAX_VALUE.toFloat()
                if (aF >= 1f - EPS || (aF > EPS && rand01 < aF)) {
                    outR[i] = srF
                    outG[i] = sgF
                    outB[i] = sbF
                    outA[i] = 1f
                } else {
                    outR[i] = rB
                    outG[i] = gB
                    outB[i] = bB
                    outA[i] = aB
                }
            } else {
                val effRF = rF * alphaGain
                val effGF = gF * alphaGain
                val effBF = bF * alphaGain
                val overlap = aF * aB
                outR[i] = effRF * (1f - aB) + rB * (1f - aFOcc) + overlap * br
                outG[i] = effGF * (1f - aB) + gB * (1f - aFOcc) + overlap * bgCh
                outB[i] = effBF * (1f - aB) + bB * (1f - aFOcc) + overlap * bb
                outA[i] = (aF + aB * (1f - aFOcc)).coerceIn(0f, 1f)
            }
        }
    }

    val merged = FusionImage(w, h, outR, outG, outB, outA)
    return applyCommonMaskAndBlend(node, bg, merged, effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalDissolveNode(
    node: FusionNode,
    bgInput: FusionImage?,
    fgInput: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?,
    defaultWidth: Int,
    defaultHeight: Int
): FusionImage {
    val bg = bgInput?.flattened() ?: FusionImage.transparent(defaultWidth, defaultHeight)
    val fg = fgInput?.flattened() ?: return bg
    val mix = (node.extraParams["mix"] ?: node.blend).coerceIn(0f, 1f)
    if (mix <= EPS) return bg
    val w = bg.width
    val h = bg.height
    val fgResized = if (fg.width == w && fg.height == h) fg else rasterizeTransform(fg, Affine2D.IDENTITY, w, h)
    val count = w * h
    val r = FloatArray(count) { bg.r[it] + (fgResized.r[it] - bg.r[it]) * mix }
    val g = FloatArray(count) { bg.g[it] + (fgResized.g[it] - bg.g[it]) * mix }
    val b = FloatArray(count) { bg.b[it] + (fgResized.b[it] - bg.b[it]) * mix }
    val a = FloatArray(count) { (bg.a[it] + (fgResized.a[it] - bg.a[it]) * mix).coerceIn(0f, 1f) }
    val out = FusionImage(w, h, r, g, b, a)
    return if (effectMask == null && garbageMask == null) out else applyCommonMaskAndBlend(node.copy(blend = 1f), bg, out, effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalChannelBooleansNode(
    node: FusionNode,
    bgInput: FusionImage,
    fgInput: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = bgInput.width
    val h = bgInput.height
    val fg = if (fgInput != null && (fgInput.width != w || fgInput.height != h)) {
        rasterizeTransform(fgInput, Affine2D.IDENTITY, w, h)
    } else fgInput
    val op = (node.extraParams["boolOp"] ?: 0f).roundToInt() // 0=CopyFG, 1=Add, 2=Sub, 3=Mul, 4=Div, 5=Max, 6=Min, 7=InvertBG, 8=LumaToAlpha
    val count = w * h
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)

    fun calc(bv: Float, fv: Float): Float = when (op) {
        0 -> fv
        1 -> bv + fv
        2 -> bv - fv
        3 -> bv * fv
        4 -> if (abs(fv) > EPS) bv / fv else 0f
        5 -> max(bv, fv)
        6 -> min(bv, fv)
        7 -> 1f - bv
        else -> bv
    }

    for (i in 0 until count) {
        val fr = fg?.r?.get(i) ?: bgInput.r[i]
        val fgCh = fg?.g?.get(i) ?: bgInput.g[i]
        val fb = fg?.b?.get(i) ?: bgInput.b[i]
        val fa = fg?.a?.get(i) ?: bgInput.a[i]
        if (op == 8) {
            val lum = (0.2126f * bgInput.r[i] + 0.7152f * bgInput.g[i] + 0.0722f * bgInput.b[i]).coerceIn(0f, 1f)
            r[i] = bgInput.r[i] * lum
            g[i] = bgInput.g[i] * lum
            b[i] = bgInput.b[i] * lum
            a[i] = lum
        } else {
            r[i] = calc(bgInput.r[i], fr)
            g[i] = calc(bgInput.g[i], fgCh)
            b[i] = calc(bgInput.b[i], fb)
            a[i] = calc(bgInput.a[i], fa).coerceIn(0f, 1f)
        }
    }
    return applyCommonMaskAndBlend(node, bgInput, FusionImage(w, h, r, g, b, a), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalCropNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)
    val halfW = (node.maskWidth.takeIf { it > 0.01f } ?: 0.8f) * 0.5f * node.size
    val halfH = (node.maskHeight.takeIf { it > 0.01f } ?: 0.8f) * 0.5f * node.size
    val minU = node.centerX - halfW
    val maxU = node.centerX + halfW
    val minV = node.centerY - halfH
    val maxV = node.centerY + halfH
    for (py in 0 until h) {
        val v = 1f - (py + 0.5f) / h
        if (v < minV || v > maxV) continue
        val row = py * w
        for (px in 0 until w) {
            val u = (px + 0.5f) / w
            if (u in minU..maxU) {
                val idx = row + px
                r[idx] = input.r[idx]
                g[idx] = input.g[idx]
                b[idx] = input.b[idx]
                a[idx] = input.a[idx]
            }
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, r, g, b, a), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalLetterboxNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val targetAspect = (node.extraParams["aspect"] ?: 2.39f).coerceIn(0.5f, 4.0f)
    val frameAspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
    val r = input.r.copyOf()
    val g = input.g.copyOf()
    val b = input.b.copyOf()
    val a = input.a.copyOf()
    if (targetAspect > frameAspect + 0.01f) {
        val activeFracH = (frameAspect / targetAspect).coerceIn(0.05f, 1f)
        val centerV = node.centerY.coerceIn(activeFracH * 0.5f, 1f - activeFracH * 0.5f)
        val loV = centerV - activeFracH * 0.5f
        val hiV = centerV + activeFracH * 0.5f
        for (py in 0 until h) {
            val v = 1f - (py + 0.5f) / h
            if (v < loV || v > hiV) {
                val row = py * w
                for (px in 0 until w) {
                    val idx = row + px
                    r[idx] = 0f; g[idx] = 0f; b[idx] = 0f; a[idx] = 1f
                }
            }
        }
    } else if (targetAspect < frameAspect - 0.01f) {
        val activeFracW = (targetAspect / frameAspect).coerceIn(0.05f, 1f)
        val loU = node.centerX - activeFracW * 0.5f
        val hiU = node.centerX + activeFracW * 0.5f
        for (py in 0 until h) {
            val row = py * w
            for (px in 0 until w) {
                val u = (px + 0.5f) / w
                if (u < loU || u > hiU) {
                    val idx = row + px
                    r[idx] = 0f; g[idx] = 0f; b[idx] = 0f; a[idx] = 1f
                }
            }
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, r, g, b, a), effectMask, garbageMask)
}

/**
 * Exact 3x3 Projective Homography `CornerPin [CPn]` mapping unit square `[0..1]^2`
 * to `(BL, BR, TR, TL)` and inverting per pixel for perspective-correct resampling!
 *
 * 単位正方形 `[0..1]^2` から任意四角形 `(BL, BR, TR, TL)` への 3x3 射影ホモグラフィ行列を逆行列化して透視補正リサンプリングします。
 */
internal fun FusionFlowEngine.evalCornerPinNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    // Unit square -> Quad homography H: (0,0)->BL, (1,0)->BR, (1,1)->TR, (0,1)->TL
    val x0 = node.cornerBottomLeftX; val y0 = node.cornerBottomLeftY
    val x1 = node.cornerBottomRightX; val y1 = node.cornerBottomRightY
    val x2 = node.cornerTopRightX; val y2 = node.cornerTopRightY
    val x3 = node.cornerTopLeftX; val y3 = node.cornerTopLeftY

    val dx1 = x1 - x2; val dx2 = x3 - x2; val sx = x0 - x1 + x2 - x3
    val dy1 = y1 - y2; val dy2 = y3 - y2; val sy = y0 - y1 + y2 - y3
    val denom = dx1 * dy2 - dx2 * dy1
    if (abs(denom) < 1e-7f) return input

    val gProj = (sx * dy2 - sy * dx2) / denom
    val hProj = (dx1 * sy - dy1 * sx) / denom
    val a00 = x1 - x0 + gProj * x1
    val a01 = x3 - x0 + hProj * x3
    val a02 = x0
    val a10 = y1 - y0 + gProj * y1
    val a11 = y3 - y0 + hProj * y3
    val a12 = y0
    val a20 = gProj
    val a21 = hProj
    val a22 = 1f

    val invH = invert3x3(floatArrayOf(a00, a01, a02, a10, a11, a12, a20, a21, a22)) ?: return input
    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)

    for (py in 0 until h) {
        val vDst = 1f - (py + 0.5f) / h
        val row = py * w
        for (px in 0 until w) {
            val uDst = (px + 0.5f) / w
            val denomW = invH[6] * uDst + invH[7] * vDst + invH[8]
            if (denomW <= 1e-5f) continue
            val uSrc = (invH[0] * uDst + invH[1] * vDst + invH[2]) / denomW
            val vSrc = (invH[3] * uDst + invH[4] * vDst + invH[5]) / denomW
            if (uSrc < 0f || uSrc > 1f || vSrc < 0f || vSrc > 1f) continue
            val sxPx = uSrc * w - 0.5f
            val syPx = (1f - vSrc) * h - 0.5f
            val idx = row + px
            outR[idx] = sampleEdgeBilinear(input.r, w, h, sxPx, syPx, node.edgesMode)
            outG[idx] = sampleEdgeBilinear(input.g, w, h, sxPx, syPx, node.edgesMode)
            outB[idx] = sampleEdgeBilinear(input.b, w, h, sxPx, syPx, node.edgesMode)
            outA[idx] = sampleEdgeBilinear(input.a, w, h, sxPx, syPx, node.edgesMode).coerceIn(0f, 1f)
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, outA), effectMask, garbageMask)
}

/**
 * 3D Digital Video Effect (`DVE`) perspective card with Pitch (`dveRotX`), Yaw (`dveRotY`),
 * Roll (`angle`), and Z-Depth (`dveZ` / `size`).
 */
internal fun FusionFlowEngine.evalDveNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val aspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
    val rx = ((node.extraParams["dveRotX"] ?: 0f) * PI.toFloat()) / 180f
    val ry = ((node.extraParams["dveRotY"] ?: 0f) * PI.toFloat()) / 180f
    val rz = (node.angle * PI.toFloat()) / 180f
    val zDist = (node.extraParams["dveZ"] ?: 1f) / node.size.coerceAtLeast(0.08f)

    val cx = cos(rx); val sx = sin(rx)
    val cy = cos(ry); val sy = sin(ry)
    val cz = cos(rz); val sz = sin(rz)

    // Card local axes (Right X, Up Y, Normal Z) rotated by Rz * Ry * Rx
    val ux = cy * cz
    val uy = cy * sz
    val uz = -sy

    val vx = sx * sy * cz - cx * sz
    val vy = sx * sy * sz + cx * cz
    val vz = sx * cy

    val nx = cx * sy * cz + sx * sz
    val ny = cx * sy * sz - sx * cz
    val nz = cx * cy

    val cardCenterX = (node.centerX - 0.5f) * aspect
    val cardCenterY = (node.centerY - 0.5f)
    val focal = 1.6f
    val cardCenterZ = focal * zDist.coerceAtLeast(0.15f)

    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)

    val pDotN = cardCenterX * nx + cardCenterY * ny + cardCenterZ * nz
    for (py in 0 until h) {
        val scrY = (0.5f - (py + 0.5f) / h)
        val row = py * w
        for (px in 0 until w) {
            val scrX = ((px + 0.5f) / w - 0.5f) * aspect
            val rDotN = scrX * nx + scrY * ny + focal * nz
            if (abs(rDotN) < 1e-5f) continue
            val t = pDotN / rDotN
            if (t <= 0f) continue
            val hitX = scrX * t - cardCenterX
            val hitY = scrY * t - cardCenterY
            val hitZ = focal * t - cardCenterZ

            val localX = (hitX * ux + hitY * uy + hitZ * uz) / aspect
            val localY = hitX * vx + hitY * vy + hitZ * vz
            val uSrc = localX + 0.5f
            val vSrc = localY + 0.5f
            if (uSrc < 0f || uSrc > 1f || vSrc < 0f || vSrc > 1f) continue

            val sxPx = uSrc * w - 0.5f
            val syPx = (1f - vSrc) * h - 0.5f
            val idx = row + px
            outR[idx] = sampleEdgeBilinear(input.r, w, h, sxPx, syPx, node.edgesMode)
            outG[idx] = sampleEdgeBilinear(input.g, w, h, sxPx, syPx, node.edgesMode)
            outB[idx] = sampleEdgeBilinear(input.b, w, h, sxPx, syPx, node.edgesMode)
            outA[idx] = sampleEdgeBilinear(input.a, w, h, sxPx, syPx, node.edgesMode).coerceIn(0f, 1f)
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, outA), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalGridWarpNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)
    val warpX = node.extraParams["warpX"] ?: ((node.size - 1f) * 0.25f)
    val warpY = node.extraParams["warpY"] ?: (node.angle / 360f)
    val radius = (node.maskWidth.takeIf { it > 0.05f } ?: 0.45f)

    for (py in 0 until h) {
        val v = 1f - (py + 0.5f) / h
        val row = py * w
        for (px in 0 until w) {
            val u = (px + 0.5f) / w
            val dx = u - node.centerX
            val dy = v - node.centerY
            val dist = hypot(dx, dy)
            val falloff = (1f - (dist / radius).coerceIn(0f, 1f)).pow(2f)
            val uSrc = u - warpX * falloff - sin(v * PI.toFloat() * 2f) * warpX * 0.25f
            val vSrc = v - warpY * falloff - sin(u * PI.toFloat() * 2f) * warpY * 0.25f
            val sxPx = uSrc * w - 0.5f
            val syPx = (1f - vSrc) * h - 0.5f
            val idx = row + px
            outR[idx] = sampleEdgeBilinear(input.r, w, h, sxPx, syPx, "Duplicate")
            outG[idx] = sampleEdgeBilinear(input.g, w, h, sxPx, syPx, "Duplicate")
            outB[idx] = sampleEdgeBilinear(input.b, w, h, sxPx, syPx, "Duplicate")
            outA[idx] = sampleEdgeBilinear(input.a, w, h, sxPx, syPx, "Duplicate").coerceIn(0f, 1f)
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, outA), effectMask, garbageMask)
}

/**
 * `Displace [Dsp]` UV refraction driven by Green FG / Gray map (or self-luma gradient if unconnected).
 */
internal fun FusionFlowEngine.evalDisplaceNode(
    node: FusionNode,
    input: FusionImage,
    dispMap: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)
    val refX = (node.extraParams["refractX"] ?: (node.blurSize * 0.01f))
    val refY = (node.extraParams["refractY"] ?: (node.blurSize * 0.01f))
    val centerBias = node.extraParams["dispOffset"] ?: 0.5f

    for (py in 0 until h) {
        val row = py * w
        for (px in 0 until w) {
            val mx: Float
            val my: Float
            if (dispMap != null) {
                val mapX = (px * dispMap.width / w).coerceIn(0, dispMap.width - 1)
                val mapY = (py * dispMap.height / h).coerceIn(0, dispMap.height - 1)
                val mIdx = mapY * dispMap.width + mapX
                mx = dispMap.r[mIdx] - centerBias
                my = dispMap.g[mIdx] - centerBias
            } else {
                val idxL = row + (px - 1).coerceAtLeast(0)
                val idxR = row + (px + 1).coerceAtMost(w - 1)
                val idxU = (py - 1).coerceAtLeast(0) * w + px
                val idxD = (py + 1).coerceAtMost(h - 1) * w + px
                mx = (input.r[idxR] - input.r[idxL]) * 2f
                my = (input.g[idxD] - input.g[idxU]) * 2f
            }
            val sxPx = px + mx * refX * w
            val syPx = py - my * refY * h
            val idx = row + px
            outR[idx] = sampleEdgeBilinear(input.r, w, h, sxPx, syPx, "Duplicate")
            outG[idx] = sampleEdgeBilinear(input.g, w, h, sxPx, syPx, "Duplicate")
            outB[idx] = sampleEdgeBilinear(input.b, w, h, sxPx, syPx, "Duplicate")
            outA[idx] = sampleEdgeBilinear(input.a, w, h, sxPx, syPx, "Duplicate").coerceIn(0f, 1f)
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, outA), effectMask, garbageMask)
}

/**
 * `Duplicate [Dup]` — composites `copies` iterative stepped transform instances!
 */
internal fun FusionFlowEngine.evalDuplicateNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val copies = (node.extraParams["copies"] ?: 4f).roundToInt().coerceIn(1, 24)
    if (copies <= 1) return input
    val w = input.width
    val h = input.height
    val aspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
    val gainNest = (node.extraParams["gainNest"] ?: 0.85f).coerceIn(0f, 1.2f)
    val underMode = (node.extraParams["dupUnder"] ?: 1f) > 0.5f

    val stepDx = if (abs(node.centerX - 0.5f) > 1e-4f) node.centerX - 0.5f else 0.045f
    val stepDy = node.centerY - 0.5f
    val stepScale = if (abs(node.size - 1f) > 1e-4f) node.size else 0.94f
    val stepAngle = node.angle

    val count = w * h
    val accR = input.r.copyOf()
    val accG = input.g.copyOf()
    val accB = input.b.copyOf()
    val accA = input.a.copyOf()

    var curScale = 1f
    var curAngle = 0f
    var curGain = 1f

    for (c in 1 until copies) {
        curScale *= stepScale
        curAngle += stepAngle
        curGain *= gainNest
        val mtx = Affine2D.fromFusionTransform(
            centerX = 0.5f + stepDx * c,
            centerY = 0.5f + stepDy * c,
            size = curScale.coerceAtLeast(0.02f),
            angleDeg = curAngle,
            aspect = aspect
        )
        val inst = rasterizeTransform(input, mtx, w, h, node.edgesMode)
        for (i in 0 until count) {
            val ir = inst.r[i] * curGain
            val ig = inst.g[i] * curGain
            val ib = inst.b[i] * curGain
            val ia = (inst.a[i] * curGain).coerceIn(0f, 1f)
            if (underMode) {
                val invBg = 1f - accA[i].coerceIn(0f, 1f)
                accR[i] += ir * invBg
                accG[i] += ig * invBg
                accB[i] += ib * invBg
                accA[i] = (accA[i] + ia * invBg).coerceIn(0f, 1f)
            } else {
                val invFg = 1f - ia
                accR[i] = ir + accR[i] * invFg
                accG[i] = ig + accG[i] * invFg
                accB[i] = ib + accB[i] * invFg
                accA[i] = (ia + accA[i] * invFg).coerceIn(0f, 1f)
            }
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, accR, accG, accB, accA), effectMask, garbageMask)
}
