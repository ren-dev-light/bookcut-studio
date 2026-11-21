package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.model.AppliedEffectInstance
import io.github.bookcut.studio.core.model.BlurPaletteMode
import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorSliceSpec
import io.github.bookcut.studio.core.model.ColorSliceVector
import io.github.bookcut.studio.core.model.ColorWarperSpec
import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.HdrZoneSpec
import io.github.bookcut.studio.core.model.ResolveGammaCurve
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Intra-Node Mathematical Kernels: HDR Zones, Primaries, Splines, ColorSlice, Warper & Spatial FX (`engine/color`).
 *
 * Implements the core colorimetric and spatial operators invoked inside the 26-step corrector pipeline:
 * - Photometric 6-Zone + Global HDR Palette ([applyHdrPalettePixelInto]): linearizes via the node's transfer
 *   curve (`0.0 EV = 0.18` middle gray), evaluates smooth overlapping zone weights (`Black`, `Dark`, `Shadow`,
 *   `Light`, `Highlight`, `Specular`), applies EV exposure & linear pivot contrast, and re-encodes.
 * - Primary `Lift / Gamma / Gain` ([applyPrimaryChannel]), monotone Hermite / editable Bezier YRGB curves
 *   ([evalCurveSplineImpl]), and 3-period wrapped `[-1, 2)` non-cascading HSL Secondary Curves
 *   ([buildPeriodicHueSplineImpl], [applySecondaryCurvesPixelInto]).
 * - Subtractive filmic density 7-paddle `ColorSlice` ([applyColorSlicePixelInto]) with `Skin Clean / Undertone / Tan`.
 * - Polar spiderweb (`Hue-Sat`) & rotated-axis Cartesian (`Chroma-Luma`) 2D `Color Warper` ([applyColorWarperMeshPixelInto]).
 * - Exponential knee `Soft Clip` ([applySoftClip]), node FX (`Grain`, `Dehaze`, `Halation`, `Glow`),
 *   edge-preserving YCbCr bilateral `Spatial NR` ([applySpatialNoiseReduction]), `Midtone Detail`,
 *   `Blur / Sharpen / Mist` (`0.50` unity), separable/anisotropic box blurs, and 3D `Node Sizing`.
 *
 * BookCut Studio ノード内数学カーネル群：HDR測光ゾーン・プライマリ・スプライン・ColorSlice・Warper・空間FX (`engine/color`)。
 * - 測光6ゾーン＋グローバルHDRパレット ([applyHdrPalettePixelInto])：伝達関数をシーンリニアへ復号し（`0.0 EV = 0.18` ミドルグレー基準）、
 *   `Black / Dark / Shadow / Light / Highlight / Specular` の滑らかな重複重みでEV露光・コントラスト・色味を計算。
 * - プライマリ `Lift / Gamma / Gain`、単調エルミート/編集可能ベジェ YRGB カーブ ([evalCurveSplineImpl])、
 *   および `0°/360°` 境界を連続接続する3周期ラップ `[-1, 2)` 非カスケードHSLセカンダリカーブ ([buildPeriodicHueSplineImpl])。
 * - 減法混色フィルム濃度モデルに基づく7パドル `ColorSlice` ([applyColorSlicePixelInto]) および極座標/直交2D `Color Warper`。
 * - 指数ニー特性ソフトクリップ、エッジ保持YCbCrバイラテラル空間NR、ミッドトーンディテール、ブラー/シャープ/ミスト (`0.50` ユニティ)、
 *   分離型/異方性ボックスブラー、および3Dパースペクティブ対応ノードサイジングを実装します。
 */

// =========================================================================
// INTRA-NODE MATHEMATICAL KERNELS
// ノード内測色・トーンカーブ・減法混色・空間フィルタ数学カーネル
// =========================================================================

/** Downsamples an ARGB frame buffer to a crisp preview thumbnail for Node tiles & Gallery Stills. */
internal fun ColorGradingEngine.generateNodePreviewThumbnailImpl(
    pixels: IntArray,
    width: Int,
    height: Int,
    thumbW: Int = 72,
    thumbH: Int = 42
): IntArray {
    val tw = thumbW.coerceAtLeast(1)
    val th = thumbH.coerceAtLeast(1)
    val out = IntArray(tw * th)
    if (pixels.isEmpty() || width <= 0 || height <= 0) return out
    val count = min(pixels.size, width * height)
    for (ty in 0 until th) {
        val sy = ((ty + 0.5f) * height / th.toFloat()).toInt().coerceIn(0, height - 1)
        val srcRow = sy * width
        val dstRow = ty * tw
        for (tx in 0 until tw) {
            val sx = ((tx + 0.5f) * width / tw.toFloat()).toInt().coerceIn(0, width - 1)
            val idx = (srcRow + sx).coerceIn(0, count - 1)
            out[dstRow + tx] = pixels[idx] or (0xFF shl 24)
        }
    }
    return out
}

internal fun ColorGradingEngine.isHdrZoneIdentity(z: HdrZoneSpec): Boolean =
    abs(z.exposure) <= EPS &&
        abs(z.saturation - 1f) <= EPS &&
        abs(z.colorX) <= EPS &&
        abs(z.colorY) <= EPS

internal fun ColorGradingEngine.isHdrIdentity(node: ColorNode): Boolean {
    if (abs(node.hdrGlobalExp) > EPS ||
        abs(node.hdrBlackExp) > EPS ||
        abs(node.hdrDarkExp) > EPS ||
        abs(node.hdrShadowExp) > EPS ||
        abs(node.hdrLightExp) > EPS ||
        abs(node.hdrHighlightExp) > EPS ||
        abs(node.hdrSpecularExp) > EPS
    ) return false
    val p = node.hdrPalette
    return isHdrZoneIdentity(p.global) &&
        isHdrZoneIdentity(p.black) &&
        isHdrZoneIdentity(p.dark) &&
        isHdrZoneIdentity(p.shadow) &&
        isHdrZoneIdentity(p.light) &&
        isHdrZoneIdentity(p.highlight) &&
        isHdrZoneIdentity(p.specular) &&
        abs(p.temp) <= EPS &&
        abs(p.tint) <= EPS &&
        abs(p.hue) <= EPS &&
        abs(p.contrast - 1f) <= EPS &&
        abs(p.blackOffset) <= EPS &&
        abs(p.midtoneDetail) <= 1e-4f
}

internal fun ColorGradingEngine.effHdrZoneExp(legacy: Float, zoneExp: Float): Float =
    if (abs(zoneExp) > EPS && abs(legacy - zoneExp) <= 1e-4f) zoneExp else (legacy + zoneExp)

/**
 * Photometric 6-Zone + Global HDR Palette evaluation.
 * - `0.0 EV` = 18% middle gray (`0.18` scene-linear).
 * - Decodes `rIn, gIn, bIn` via `ColorScienceEngine.decodeGammaScalar(v, effNodeGamma)` so Log curves
 *   (`Studio Intermediate`, `ACEScct`, `S-Log3`, `LogC3/4`) and display gammas map accurately to scene-linear EV!
 * - Deduplicates mirrored UI fields (`hdrGlobalExp` vs `hdrPalette.global.exposure`, etc.) via [effHdrZoneExp].
 * - Low-side zones (`Black <= -4.0`, `Dark <= -1.5`, `Shadow <= +1.0` EV) roll off smoothly upward.
 * - High-side zones (`Light >= -1.0`, `Highlight >= +1.5`, `Specular >= +4.0` EV) roll on smoothly upward.
 * - `Shadow` and `Light` overlap across `[-1.0 .. +1.0] EV` (2 stops around middle gray).
 * - `blackOffset` pins the shadow floor so darkening exposure never crushes below `blackOffset`.
 *
 * シーンリニア光量 (`0.0 EV = 0.18`) 上で6つの測光ゾーン重みを評価し、EV露光・ピボットコントラスト・色差回転を行います。
 */
internal fun ColorGradingEngine.applyHdrPalettePixelInto(
    rIn: Float,
    gIn: Float,
    bIn: Float,
    node: ColorNode,
    effNodeGamma: ResolveGammaCurve,
    outRgb: FloatArray
) {
    var r = rIn
    var g = gIn
    var b = bIn
    val p = node.hdrPalette

    // HDR Temperature / Tint
    if (abs(p.temp) > EPS || abs(p.tint) > EPS) {
        val tN = (p.temp / 4000f).coerceIn(-2f, 2f)
        val mN = (p.tint / 150f).coerceIn(-2f, 2f)
        r *= (1f + 0.32f * tN + 0.14f * mN).coerceAtLeast(0.05f)
        g *= (1f - 0.04f * tN - 0.24f * mN).coerceAtLeast(0.05f)
        b *= (1f - 0.34f * tN + 0.14f * mN).coerceAtLeast(0.05f)
    }

    // Decode node transfer curve to scene-linear for true photometric EV zone & exposure math
    var rLin = ColorScienceEngine.decodeGammaScalar(r, effNodeGamma)
    var gLin = ColorScienceEngine.decodeGammaScalar(g, effNodeGamma)
    var bLin = ColorScienceEngine.decodeGammaScalar(b, effNodeGamma)
    val linY = max(1e-6f, LUMA_R * rLin + LUMA_G * gLin + LUMA_B * bLin)
    val ev = log2(linY / 0.18f).coerceIn(-12f, 12f)

    fun lowZoneWeight(z: HdrZoneSpec): Float {
        val span = (z.falloff * 6f).coerceAtLeast(0.30f)
        return 1f - smoothstep(z.zoneBoundaryEv - span * 0.5f, z.zoneBoundaryEv + span, ev)
    }

    fun highZoneWeight(z: HdrZoneSpec): Float {
        val span = (z.falloff * 6f).coerceAtLeast(0.30f)
        return smoothstep(z.zoneBoundaryEv - span, z.zoneBoundaryEv + span * 0.5f, ev)
    }

    val wBlack = lowZoneWeight(p.black)
    val wDark = lowZoneWeight(p.dark)
    val wShadow = lowZoneWeight(p.shadow)
    val wLight = highZoneWeight(p.light)
    val wHigh = highZoneWeight(p.highlight)
    val wSpec = highZoneWeight(p.specular)

    val totalEv = effHdrZoneExp(node.hdrGlobalExp, p.global.exposure) +
        effHdrZoneExp(node.hdrBlackExp, p.black.exposure) * wBlack +
        effHdrZoneExp(node.hdrDarkExp, p.dark.exposure) * wDark +
        effHdrZoneExp(node.hdrShadowExp, p.shadow.exposure) * wShadow +
        effHdrZoneExp(node.hdrLightExp, p.light.exposure) * wLight +
        effHdrZoneExp(node.hdrHighlightExp, p.highlight.exposure) * wHigh +
        effHdrZoneExp(node.hdrSpecularExp, p.specular.exposure) * wSpec

    if (abs(totalEv) > EPS) {
        val evMult = 2f.pow(totalEv)
        rLin *= evMult
        gLin *= evMult
        bLin *= evMult
    }

    // HDR Contrast around Pivot EV in scene-linear space
    if (abs(p.contrast - 1f) > EPS) {
        val pivotLin = 0.18f * 2f.pow(p.pivotEv)
        rLin = pivotLin + (rLin - pivotLin) * p.contrast
        gLin = pivotLin + (gLin - pivotLin) * p.contrast
        bLin = pivotLin + (bLin - pivotLin) * p.contrast
    }

    if (abs(totalEv) > EPS || abs(p.contrast - 1f) > EPS) {
        r = ColorScienceEngine.encodeGammaScalar(rLin, effNodeGamma)
        g = ColorScienceEngine.encodeGammaScalar(gLin, effNodeGamma)
        b = ColorScienceEngine.encodeGammaScalar(bLin, effNodeGamma)
    }

    val floor = p.blackOffset.coerceIn(-0.2f, 0.5f)
    if (abs(floor) > EPS) {
        if (floor > 0f) {
            r = floor + max(0f, r) * (1f - floor)
            g = floor + max(0f, g) * (1f - floor)
            b = floor + max(0f, b) * (1f - floor)
        } else {
            r += floor
            g += floor
            b += floor
        }
    }

    // Zone Color Balance (X/Y) + Zone Saturation + Global Hue
    val dColorX = p.global.colorX +
        p.black.colorX * wBlack + p.dark.colorX * wDark + p.shadow.colorX * wShadow +
        p.light.colorX * wLight + p.highlight.colorX * wHigh + p.specular.colorX * wSpec
    val dColorY = p.global.colorY +
        p.black.colorY * wBlack + p.dark.colorY * wDark + p.shadow.colorY * wShadow +
        p.light.colorY * wLight + p.highlight.colorY * wHigh + p.specular.colorY * wSpec
    val satDelta = (p.global.saturation - 1f) +
        (p.black.saturation - 1f) * wBlack +
        (p.dark.saturation - 1f) * wDark +
        (p.shadow.saturation - 1f) * wShadow +
        (p.light.saturation - 1f) * wLight +
        (p.highlight.saturation - 1f) * wHigh +
        (p.specular.saturation - 1f) * wSpec
    val satMult = (1f + satDelta).coerceAtLeast(0f)

    if (abs(dColorX) > EPS || abs(dColorY) > EPS || abs(satMult - 1f) > EPS || abs(p.hue) > EPS) {
        val y = LUMA_R * r + LUMA_G * g + LUMA_B * b
        var cb = (b - y) / 1.8556f + dColorX * 0.30f
        var cr = (r - y) / 1.5748f + dColorY * 0.30f
        val hRad = (p.hue * PI.toFloat()) / 180f
        val ch = cos(hRad)
        val sh = sin(hRad)
        val nCb = (cb * ch - cr * sh) * satMult
        val nCr = (cb * sh + cr * ch) * satMult
        r = y + 1.5748f * nCr
        b = y + 1.8556f * nCb
        g = (y - LUMA_R * r - LUMA_B * b) / LUMA_G
    }

    outRgb[0] = r
    outRgb[1] = g
    outRgb[2] = b
}

internal fun ColorGradingEngine.applyPrimaryChannel(x: Float, lift: Float, gammaWheel: Float, gain: Float): Float {
    // Lift anchored at white (1.0), Gain anchored at black (0.0)
    var v = x * gain + lift * (1f - x)
    if (abs(gammaWheel) > EPS && v > 0f) {
        val exp = 1f / (1f + gammaWheel).coerceAtLeast(0.08f)
        v = v.pow(exp)
    }
    return v
}

internal fun ColorGradingEngine.hasZeroBezierTangents(pt: CurveControlPoint): Boolean =
    abs(pt.inTangentX) < 1e-4f &&
        abs(pt.inTangentY) < 1e-4f &&
        abs(pt.outTangentX) < 1e-4f &&
        abs(pt.outTangentY) < 1e-4f

internal fun ColorGradingEngine.isIdentityCurve(points: List<CurveControlPoint>): Boolean {
    if (points.isEmpty()) return true
    if (points.size < 2) return false
    val sorted = if (points.size == 2 && points[0].x <= points[1].x) points else points.sortedBy { it.x }
    val first = sorted.first()
    val last = sorted.last()
    if (abs(first.x) > EPS || abs(first.y) > EPS) return false
    if (abs(last.x - 1f) > EPS || abs(last.y - 1f) > EPS) return false
    return sorted.all { abs(it.x - it.y) <= EPS && hasZeroBezierTangents(it) }
}

internal fun ColorGradingEngine.isFlatMidCurve(points: List<CurveControlPoint>): Boolean {
    if (points.isEmpty()) return true
    return points.all { abs(it.y - 0.5f) <= EPS && hasZeroBezierTangents(it) }
}

/**
 * Builds a 3-period wrapped control-point list on `[-1, 2)` for `Hue vs *` curves so Red (`0°/360°`)
 * wraps seamlessly across `0.0` and `1.0` without discontinuity.
 *
 * `Hue vs *` カーブの赤色境界 (`0.0` と `1.0`) で傾きが不連続にならないよう `[-1, 2)` の3周期制御点列を生成します。
 */
internal fun ColorGradingEngine.buildPeriodicHueSplineImpl(points: List<CurveControlPoint>): List<CurveControlPoint> {
    if (points.isEmpty()) return listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f))
    val wrapped = ArrayList<CurveControlPoint>(points.size)
    for (pt in points) {
        val wx = ((pt.x % 1f) + 1f) % 1f
        // Merge duplicate mod-1 positions (e.g. x=0.0 and x=1.0), keeping whichever was moved further from 0.5
        val existingIdx = wrapped.indexOfFirst { abs(it.x - wx) < 1e-3f }
        if (existingIdx >= 0) {
            if (abs(pt.y - 0.5f) > abs(wrapped[existingIdx].y - 0.5f)) {
                wrapped[existingIdx] = pt.copy(x = wx)
            }
        } else {
            wrapped.add(pt.copy(x = wx))
        }
    }
    wrapped.sortBy { it.x }
    if (wrapped.size == 1) {
        val p0 = wrapped[0]
        return listOf(p0.copy(x = -1f), p0.copy(x = 0f), p0.copy(x = 1f), p0.copy(x = 2f))
    }
    val tiled = ArrayList<CurveControlPoint>(wrapped.size * 3)
    for (p in wrapped) tiled.add(p.copy(x = p.x - 1f))
    for (p in wrapped) tiled.add(p)
    for (p in wrapped) tiled.add(p.copy(x = p.x + 1f))
    return tiled
}

internal fun ColorGradingEngine.applySecondaryCurvesPixelInto(
    rIn: Float,
    gIn: Float,
    bIn: Float,
    cleanStep1R: Float,
    cleanStep1G: Float,
    cleanStep1B: Float,
    hasHueVsHue: Boolean,
    periodicHvH: List<CurveControlPoint>,
    hasHueVsSat: Boolean,
    periodicHvS: List<CurveControlPoint>,
    hasHueVsLum: Boolean,
    periodicHvL: List<CurveControlPoint>,
    hasLumVsSat: Boolean,
    sortedLvS: List<CurveControlPoint>,
    hasSatVsSat: Boolean,
    sortedSvS: List<CurveControlPoint>,
    hasSatVsLum: Boolean,
    sortedSvL: List<CurveControlPoint>,
    outRgb: FloatArray
) {
    var r = rIn
    var g = gIn
    var b = bIn

    // Sample selector hue & chroma gate from Step-1 CLEAN node input (non-cascading rule!)
    var srcHue01 = 0f
    var srcChromaGate = 0f
    if (hasHueVsHue || hasHueVsSat || hasHueVsLum) {
        val maxS = maxOf(cleanStep1R, cleanStep1G, cleanStep1B)
        val minS = minOf(cleanStep1R, cleanStep1G, cleanStep1B)
        val dS = maxS - minS
        srcChromaGate = smoothstep(0.015f, 0.14f, dS.coerceIn(0f, 1f))
        if (dS > 1e-6f) {
            var h6 = when (maxS) {
                cleanStep1R -> ((cleanStep1G - cleanStep1B) / dS) % 6f
                cleanStep1G -> ((cleanStep1B - cleanStep1R) / dS) + 2f
                else -> ((cleanStep1R - cleanStep1G) / dS) + 4f
            }
            if (h6 < 0f) h6 += 6f
            srcHue01 = (h6 / 6f).coerceIn(0f, 0.99999f)
        }
    }

    var hueRotDeg = 0f
    var satMult = 1f
    var lumDelta = 0f

    if (hasHueVsHue && srcChromaGate > EPS) {
        hueRotDeg += (evalCurveSpline(periodicHvH, srcHue01) - 0.5f) * 120f * srcChromaGate
    }
    if (hasHueVsSat) {
        val hSat = (evalCurveSpline(periodicHvS, srcHue01) * 2f).coerceAtLeast(0f)
        satMult *= (1f + (hSat - 1f) * srcChromaGate).coerceAtLeast(0f)
    }
    if (hasHueVsLum && srcChromaGate > EPS) {
        lumDelta += (evalCurveSpline(periodicHvL, srcHue01) - 0.5f) * 0.70f * srcChromaGate
    }

    if (hasLumVsSat) {
        val curLum = (LUMA_R * r + LUMA_G * g + LUMA_B * b).coerceIn(0f, 1f)
        satMult *= (evalCurveSpline(sortedLvS, curLum) * 2f).coerceAtLeast(0f)
    }

    if (hasSatVsSat || hasSatVsLum) {
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val curSat = if (maxC <= 1e-5f) 0f else ((maxC - minC) / maxC.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        if (hasSatVsSat) {
            satMult *= (evalCurveSpline(sortedSvS, curSat) * 2f).coerceAtLeast(0f)
        }
        if (hasSatVsLum) {
            lumDelta += (evalCurveSpline(sortedSvL, curSat) - 0.5f) * 0.70f * curSat
        }
    }

    val y = LUMA_R * r + LUMA_G * g + LUMA_B * b + lumDelta
    val cb = (b - (y - lumDelta)) / 1.8556f
    val cr = (r - (y - lumDelta)) / 1.5748f
    val rad = (hueRotDeg * PI.toFloat()) / 180f
    val ch = cos(rad)
    val sh = sin(rad)
    val cb2 = (cb * ch - cr * sh) * satMult
    val cr2 = (cb * sh + cr * ch) * satMult
    val nr = y + 1.5748f * cr2
    val nb = y + 1.8556f * cb2
    val ng = (y - LUMA_R * nr - LUMA_B * nb) / LUMA_G
    outRgb[0] = nr
    outRgb[1] = ng
    outRgb[2] = nb
}

internal fun ColorGradingEngine.evalCurveSplineImpl(
    sorted: List<CurveControlPoint>,
    x: Float,
    useBezierTangents: Boolean = false
): Float {
    if (sorted.isEmpty()) return x
    if (sorted.size == 1) return sorted[0].y
    val first = sorted.first()
    val last = sorted.last()
    if (x <= first.x) {
        val dx = (sorted[1].x - first.x).coerceAtLeast(1e-4f)
        val slope = (sorted[1].y - first.y) / dx
        return first.y + (x - first.x) * slope
    }
    if (x >= last.x) {
        val prev = sorted[sorted.size - 2]
        val dx = (last.x - prev.x).coerceAtLeast(1e-4f)
        val slope = (last.y - prev.y) / dx
        return last.y + (x - last.x) * slope
    }

    var seg = 0
    for (i in 0 until sorted.size - 1) {
        if (x <= sorted[i + 1].x) {
            seg = i
            break
        }
    }
    val p0 = sorted[seg]
    val p1 = sorted[seg + 1]
    val h = p1.x - p0.x
    if (h <= 1e-6f) return p1.y
    val t = (x - p0.x) / h

    val hasCustomOut = abs(p0.outTangentX) > EPS || abs(p0.outTangentY) > EPS
    val hasCustomIn = abs(p1.inTangentX) > EPS || abs(p1.inTangentY) > EPS

    // Monotone Catmull-Rom / Hermite tangents, overridden by Editable Splines Bezier handles when active
    val m0 = if ((useBezierTangents || hasCustomOut) && hasCustomOut) {
        (p0.outTangentY / p0.outTangentX.coerceAtLeast(1e-4f)).coerceIn(-12f, 12f)
    } else if (seg > 0) {
        (p1.y - sorted[seg - 1].y) / (p1.x - sorted[seg - 1].x).coerceAtLeast(1e-4f)
    } else {
        (p1.y - p0.y) / h
    }
    val m1 = if ((useBezierTangents || hasCustomIn) && hasCustomIn) {
        ((-p1.inTangentY) / (-p1.inTangentX).coerceAtLeast(1e-4f)).coerceIn(-12f, 12f)
    } else if (seg + 2 < sorted.size) {
        (sorted[seg + 2].y - p0.y) / (sorted[seg + 2].x - p0.x).coerceAtLeast(1e-4f)
    } else {
        (p1.y - p0.y) / h
    }

    val t2 = t * t
    val t3 = t2 * t
    val h00 = 2f * t3 - 3f * t2 + 1f
    val h10 = t3 - 2f * t2 + t
    val h01 = -2f * t3 + 3f * t2
    val h11 = t3 - t2
    return h00 * p0.y + h10 * h * m0 + h01 * p1.y + h11 * h * m1
}

internal fun ColorGradingEngine.isIdentityColorSlice(spec: ColorSliceSpec): Boolean {
    fun vecZero(v: ColorSliceVector) =
        abs(v.density) <= EPS && abs(v.saturation) <= EPS && abs(v.hueShift) <= EPS && abs(v.centerShift) <= EPS
    return spec.soloHighlightSlice.isBlank() &&
        abs(spec.center) <= EPS &&
        abs(spec.globalSat) <= EPS &&
        abs(spec.globalDensity) <= EPS &&
        abs(spec.denDepth) <= EPS &&
        abs(spec.satBalance) <= EPS &&
        abs(spec.satDepth) <= EPS &&
        abs(spec.globalHue) <= EPS &&
        abs(spec.skinClean) <= EPS &&
        abs(spec.skinUndertone) <= EPS &&
        abs(spec.skinTan) <= EPS &&
        vecZero(spec.red) &&
        vecZero(spec.skin) &&
        vecZero(spec.yellow) &&
        vecZero(spec.green) &&
        vecZero(spec.cyan) &&
        vecZero(spec.blue) &&
        vecZero(spec.magenta)
}

/**
 * Subtractive filmic density model across 7 ColorSlice paddles
 * (Red 0°, Skin 24°, Yellow 60°, Green 120°, Cyan 180°, Blue 240°, Magenta 300°) +
 * Global Density, Den.Depth, Saturation, Sat.Balance, Sat.Depth, Hue, per-slice Center shift,
 * Skin `Clean` / `Undertone` / `Tan`, and per-slice `Solo` (`soloHighlightSlice`) isolation.
 *
 * 彩度・濃度を上げるほどフィルム的に輝度が深まる減法混色7ベクトル (`Red/Skin/Yellow/Green/Cyan/Blue/Magenta`) モデル。
 */
internal fun ColorGradingEngine.applyColorSlicePixelInto(
    rIn: Float,
    gIn: Float,
    bIn: Float,
    spec: ColorSliceSpec,
    outRgb: FloatArray
) {
    var r = rIn
    var g = gIn
    var b = bIn

    // Tonal center contrast shift
    if (abs(spec.center) > EPS) {
        val exp = 2f.pow(-spec.center * 0.5f)
        if (r > 0f) r = r.pow(exp)
        if (g > 0f) g = g.pow(exp)
        if (b > 0f) b = b.pow(exp)
    }

    val maxCh = maxOf(r, g, b)
    val minCh = minOf(r, g, b)
    val delta = maxCh - minCh
    val hueDeg = if (delta <= 1e-6f) {
        0f
    } else {
        val rawH = when (maxCh) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        if (rawH < 0f) rawH + 360f else rawH
    }
    val chroma = delta.coerceIn(0f, 1f)
    val chromaGate = smoothstep(0.02f, 0.22f, chroma)

    var totalDensity = spec.globalDensity * chromaGate + spec.denDepth * chroma * chroma
    var totalSatDelta = spec.globalSat +
        spec.satBalance * (0.5f - chroma) * chromaGate * 0.8f +
        spec.satDepth * chroma * 0.5f
    var totalHueDegDelta = spec.globalHue * 30f * chromaGate

    fun sliceWeight(centerDeg: Float, halfWidth: Float, vec: ColorSliceVector): Float {
        val shiftedCenter = ((centerDeg + vec.centerShift * (halfWidth * 0.65f)) % 360f + 360f) % 360f
        val d = angularDistanceDeg(hueDeg, shiftedCenter)
        if (d >= halfWidth) return 0f
        val u = d / halfWidth
        return 0.5f * (1f + cos(u * PI.toFloat())) * chromaGate
    }

    fun accPaddle(w: Float, vec: ColorSliceVector) {
        if (w <= EPS) return
        totalDensity += vec.density * w
        totalSatDelta += vec.saturation * w
        totalHueDegDelta += vec.hueShift * 30f * w
    }

    val wRed = sliceWeight(0f, 45f, spec.red)
    val wSkin = sliceWeight(24f, 32f, spec.skin)
    val wYellow = sliceWeight(60f, 45f, spec.yellow)
    val wGreen = sliceWeight(120f, 55f, spec.green)
    val wCyan = sliceWeight(180f, 55f, spec.cyan)
    val wBlue = sliceWeight(240f, 55f, spec.blue)
    val wMagenta = sliceWeight(300f, 55f, spec.magenta)

    accPaddle(wRed, spec.red)
    accPaddle(wSkin, spec.skin)
    accPaddle(wYellow, spec.yellow)
    accPaddle(wGreen, spec.green)
    accPaddle(wCyan, spec.cyan)
    accPaddle(wBlue, spec.blue)
    accPaddle(wMagenta, spec.magenta)

    // Skin-specific controls: Undertone (golden <-> rose), Tan (bronzed density + warmth), Clean (hue/blotch unification)
    if (wSkin > EPS) {
        if (abs(spec.skinUndertone) > EPS) {
            totalHueDegDelta += spec.skinUndertone * 15f * wSkin
        }
        if (abs(spec.skinTan) > EPS) {
            totalDensity += spec.skinTan * 0.50f * wSkin
            totalSatDelta += spec.skinTan * 0.25f * wSkin
        }
        if (abs(spec.skinClean) > EPS) {
            val skinCenter = ((24f + spec.skin.centerShift * 20f) % 360f + 360f) % 360f
            val signedSkinErr = ((skinCenter - hueDeg + 540f) % 360f) - 180f
            val cleanAmt = spec.skinClean.coerceIn(-1f, 1f) * wSkin
            totalHueDegDelta += signedSkinErr * 0.45f * cleanAmt
            totalSatDelta -= (chroma - 0.28f).coerceAtLeast(0f) * 0.35f * cleanAmt
        }
    }

    // Subtractive density: increasing saturation or density deepens filmic luminance!
    val densityMult = 2f.pow(-totalDensity * 0.85f) *
        (1f - 0.22f * totalSatDelta.coerceAtLeast(0f) * chromaGate).coerceAtLeast(0.2f)
    r *= densityMult
    g *= densityMult
    b *= densityMult

    val satMult = (1f + totalSatDelta + 0.25f * totalDensity.coerceAtLeast(0f)).coerceAtLeast(0f)
    val hueRad = (totalHueDegDelta * PI.toFloat()) / 180f
    val y = LUMA_R * r + LUMA_G * g + LUMA_B * b
    val cb = (b - y) / 1.8556f
    val cr = (r - y) / 1.5748f
    val ch = cos(hueRad)
    val sh = sin(hueRad)
    val cb2 = (cb * ch - cr * sh) * satMult
    val cr2 = (cb * sh + cr * ch) * satMult
    var outR = y + 1.5748f * cr2
    var outB = y + 1.8556f * cb2
    var outG = (y - LUMA_R * outR - LUMA_B * outB) / LUMA_G

    if (spec.soloHighlightSlice.isNotBlank()) {
        val wSolo = when (spec.soloHighlightSlice.trim().lowercase()) {
            "red" -> wRed
            "skin" -> wSkin
            "yellow" -> wYellow
            "green" -> wGreen
            "cyan" -> wCyan
            "blue" -> wBlue
            "magenta" -> wMagenta
            else -> 1f
        }.coerceIn(0f, 1f)
        val neutral = y * 0.72f
        outR = neutral + (outR - neutral) * wSolo
        outG = neutral + (outG - neutral) * wSolo
        outB = neutral + (outB - neutral) * wSolo
    }

    outRgb[0] = outR
    outRgb[1] = outG
    outRgb[2] = outB
}

/**
 * Evaluates 2D Color Warper Mesh (`Hue - Saturation` polar spiderweb with
 * implicit spoke isolation & pinned ring bounds, AND `Chroma - Luma` axis-projected rectangular mesh).
 *
 * 隣接スポークを固定境界とする極座標スパイダーウェブ (`Hue-Sat`) と回転軸投影 `Chroma-Luma` 2Dメッシュ変形を評価します。
 */
internal fun ColorGradingEngine.applyColorWarperMeshPixelInto(
    rIn: Float,
    gIn: Float,
    bIn: Float,
    spec: ColorWarperSpec,
    outRgb: FloatArray
) {
    val hasRangeLimit = spec.lowRange > EPS || spec.highRange < 100f - EPS
    val rangeWeight = if (hasRangeLimit) {
        val lumPct = (LUMA_R * rIn + LUMA_G * gIn + LUMA_B * bIn).coerceIn(0f, 1f) * 100f
        val wLow = if (spec.lowRange > EPS) {
            smoothstep(
                (spec.lowRange - 6f).coerceAtLeast(0f),
                (spec.lowRange + 6f).coerceAtMost(100f).coerceAtLeast(0.01f),
                lumPct
            )
        } else 1f
        val wHigh = if (spec.highRange < 100f - EPS) {
            1f - smoothstep(
                (spec.highRange - 6f).coerceAtLeast(0f),
                (spec.highRange + 6f).coerceAtMost(100f).coerceAtLeast(0.01f),
                lumPct
            )
        } else 1f
        (wLow * wHigh).coerceIn(0f, 1f)
    } else 1f

    if (rangeWeight <= EPS) {
        outRgb[0] = rIn
        outRgb[1] = gIn
        outRgb[2] = bIn
        return
    }

    var r = rIn
    var g = gIn
    var b = bIn

    // 1. Hue - Saturation Spiderweb Mesh
    if (spec.points.isNotEmpty()) {
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        val sat01 = if (maxC <= 1e-5f) 0f else (delta / maxC.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        if (sat01 > 1e-4f || spec.points.any { it.ring == 0 && (abs(it.dAngleOrChroma) > EPS || abs(it.dRadiusOrLuma) > EPS) }) {
            val hueDeg = if (delta <= 1e-6f) 0f else {
                val rawH = when (maxC) {
                    r -> 60f * (((g - b) / delta) % 6f)
                    g -> 60f * (((b - r) / delta) + 2f)
                    else -> 60f * (((r - g) / delta) + 4f)
                }
                if (rawH < 0f) rawH + 360f else rawH
            }
            val spokes = spec.gridSpokes.coerceAtLeast(6)
            val rings = spec.gridRings.coerceAtLeast(2)
            val spokeStep = 360f / spokes.toFloat()

            var dHueTotal = 0f
            var dSatTotal = 0f
            for (pt in spec.points) {
                if (abs(pt.dAngleOrChroma) <= EPS && abs(pt.dRadiusOrLuma) <= EPS) continue
                val spokeDeg = ((pt.spoke % spokes) + spokes) % spokes * spokeStep
                val angDist = angularDistanceDeg(hueDeg, spokeDeg)
                // Implicit spoke isolation: zero influence at or beyond adjacent spokes!
                if (angDist >= spokeStep) continue
                val wAng = 0.5f * (1f + cos((angDist / spokeStep) * PI.toFloat()))

                val rCenter = (pt.ring.coerceIn(0, rings) / rings.toFloat())
                // Find nearest pinned rings on this same spoke (center ring 0 & outer ring pinned unless moved)
                var rLow = 0f
                var rHigh = 1.05f
                for (other in spec.points) {
                    if (other.spoke == pt.spoke && other.pinned && other.ring != pt.ring) {
                        val rOther = other.ring.coerceIn(0, rings) / rings.toFloat()
                        if (rOther < rCenter && rOther > rLow) rLow = rOther
                        if (rOther > rCenter && rOther < rHigh) rHigh = rOther
                    }
                }
                val wRad = when {
                    pt.ring == 0 -> 1f - smoothstep(0f, 1f / rings.toFloat(), sat01)
                    sat01 < rLow || sat01 > rHigh -> 0f
                    sat01 <= rCenter -> {
                        val denom = (rCenter - rLow).coerceAtLeast(1e-4f)
                        smoothstep(0f, 1f, (sat01 - rLow) / denom)
                    }
                    else -> {
                        val denom = (rHigh - rCenter).coerceAtLeast(1e-4f)
                        smoothstep(0f, 1f, (rHigh - sat01) / denom)
                    }
                }
                val w = wAng * wRad
                dHueTotal += pt.dAngleOrChroma * w
                dSatTotal += pt.dRadiusOrLuma * w
            }

            if (abs(dHueTotal) > EPS || abs(dSatTotal) > EPS) {
                val y = LUMA_R * r + LUMA_G * g + LUMA_B * b
                val cb = (b - y) / 1.8556f
                val cr = (r - y) / 1.5748f
                val rad = (dHueTotal * PI.toFloat()) / 180f
                val ch = cos(rad)
                val sh = sin(rad)
                val satScale = ((sat01 + dSatTotal).coerceAtLeast(0f) / sat01.coerceAtLeast(0.02f)).coerceIn(0f, 4f)
                val cb2 = (cb * ch - cr * sh) * satScale
                val cr2 = (cb * sh + cr * ch) * satScale
                r = y + 1.5748f * cr2
                b = y + 1.8556f * cb2
                g = (y - LUMA_R * r - LUMA_B * b) / LUMA_G
            }
        }
    }

    // 2. Chroma - Luma Rectangular Mesh along rotatable Chroma Axis
    if (spec.chromaLumaPoints.isNotEmpty()) {
        var y = LUMA_R * r + LUMA_G * g + LUMA_B * b
        val cb = (b - y) / 1.8556f
        val cr = (r - y) / 1.5748f
        val axisRad = (spec.chromaAxisAngleDeg * PI.toFloat()) / 180f
        val cosAx = cos(axisRad)
        val sinAx = sin(axisRad)
        val cAlong = cb * cosAx + cr * sinAx
        val cPerp = -cb * sinAx + cr * cosAx

        val cols = spec.chromaColumns.coerceAtLeast(3)
        val rows = spec.lumaRows.coerceAtLeast(3)
        val colSpan = 1f / (cols - 1).toFloat()
        val rowSpan = 1f / (rows - 1).toFloat()
        val normChroma = (cAlong + 0.5f).coerceIn(0f, 1f)
        val normLuma = y.coerceIn(0f, 1f)

        var dChroma = 0f
        var dLuma = 0f
        for (pt in spec.chromaLumaPoints) {
            if (abs(pt.dAngleOrChroma) <= EPS && abs(pt.dRadiusOrLuma) <= EPS) continue
            val cx = (pt.spoke.coerceIn(0, cols - 1)) * colSpan
            val cy = (pt.ring.coerceIn(0, rows - 1)) * rowSpan
            val dx = abs(normChroma - cx) / (colSpan * 1.5f)
            val dy = abs(normLuma - cy) / (rowSpan * 1.5f)
            if (dx < 1f && dy < 1f) {
                val wx = 0.5f * (1f + cos(dx * PI.toFloat()))
                val wy = 0.5f * (1f + cos(dy * PI.toFloat()))
                val w = wx * wy
                dChroma += pt.dAngleOrChroma * w
                dLuma += pt.dRadiusOrLuma * w
            }
        }
        if (abs(dChroma) > EPS || abs(dLuma) > EPS) {
            y += dLuma
            val newAlong = cAlong + dChroma * 0.5f
            val nCb = newAlong * cosAx - cPerp * sinAx
            val nCr = newAlong * sinAx + cPerp * cosAx
            r = y + 1.5748f * nCr
            b = y + 1.8556f * nCb
            g = (y - LUMA_R * r - LUMA_B * b) / LUMA_G
        }
    }

    if (rangeWeight < 1f - EPS) {
        outRgb[0] = rIn + (r - rIn) * rangeWeight
        outRgb[1] = gIn + (g - gIn) * rangeWeight
        outRgb[2] = bIn + (b - bIn) * rangeWeight
    } else {
        outRgb[0] = r
        outRgb[1] = g
        outRgb[2] = b
    }
}

internal fun ColorGradingEngine.applySoftClip(
    vIn: Float,
    rawLow: Float,
    rawHigh: Float,
    lowSoftness: Float = 1f,
    highSoftness: Float = 1f
): Float {
    var v = vIn
    val low = if (rawLow > 1f) (rawLow / 100f).coerceIn(0f, 0.9f) else rawLow.coerceIn(0f, 0.9f)
    val high = if (rawHigh > 1f) (rawHigh / 100f).coerceIn(0f, 0.9f) else rawHigh.coerceIn(0f, 0.9f)
    val lSoft = lowSoftness.coerceIn(0.05f, 4f)
    val hSoft = highSoftness.coerceIn(0.05f, 4f)

    if (low > EPS) {
        val floor = low * 0.35f
        val kneeTop = (floor + (low - floor) * lSoft).coerceAtLeast(floor + 1e-4f)
        if (v < kneeTop) {
            val t = ((kneeTop - v) / (kneeTop - floor).coerceAtLeast(1e-4f)).coerceAtLeast(0f)
            v = floor + (kneeTop - floor) * exp(-t * 1.5f)
        }
        v = v.coerceAtLeast(floor)
    }
    if (high > EPS) {
        val ceiling = (1f - high * 0.25f).coerceAtLeast(0.1f)
        val kneeStart = (ceiling - high * 0.45f * hSoft).coerceIn(0.02f, ceiling - 1e-4f)
        if (v > kneeStart) {
            val room = (ceiling - kneeStart).coerceAtLeast(1e-4f)
            val excess = v - kneeStart
            v = kneeStart + room * (1f - exp(-excess / room))
        }
        v = v.coerceAtMost(ceiling)
    }
    return v
}

internal fun ColorGradingEngine.applyNodeResolveFx(
    rArr: FloatArray,
    gArr: FloatArray,
    bArr: FloatArray,
    width: Int,
    height: Int,
    count: Int,
    fx: AppliedEffectInstance,
    allowSpatialOps: Boolean
) {
    val blend = (fx.parameters["blend"] ?: 1f).coerceIn(0f, 1f)
    if (blend <= EPS) return
    val id = fx.effectId.lowercase()
    when {
        "grain" in id -> {
            val strength = (fx.parameters["strength"] ?: 0.25f).coerceIn(0f, 1f) * 0.12f * blend
            for (i in 0 until count) {
                // Deterministic organic pseudo-grain seeded by pixel index
                val hash = (((i * 1103515245 + 12345) ushr 16) and 0x7FFF) / 16383.5f - 1f
                val lum = (LUMA_R * rArr[i] + LUMA_G * gArr[i] + LUMA_B * bArr[i]).coerceIn(0f, 1f)
                val filmicMask = 4f * lum * (1f - 0.65f * lum)
                val gDelta = hash * strength * filmicMask
                rArr[i] += gDelta
                gArr[i] += gDelta * 0.95f
                bArr[i] += gDelta * 1.05f
            }
        }
        "dehaze" in id -> {
            val amt = (fx.parameters["strength"] ?: 0.45f).coerceIn(-1f, 1f) * blend
            for (i in 0 until count) {
                val minC = minOf(rArr[i], gArr[i], bArr[i]).coerceIn(0f, 0.85f)
                val haze = minC * amt * 0.55f
                val scale = (1f / (1f - haze.coerceIn(-0.5f, 0.65f))).coerceIn(0.4f, 2.5f)
                rArr[i] = (rArr[i] - haze) * scale
                gArr[i] = (gArr[i] - haze) * scale
                bArr[i] = (bArr[i] - haze) * scale
            }
        }
        "halation" in id || "glow" in id || "film_look" in id -> {
            if (allowSpatialOps && width >= 3 && height >= 3) {
                val thresh = (fx.parameters["threshold"] ?: 0.65f).coerceIn(0.1f, 0.98f)
                val amt = (fx.parameters["strength"] ?: fx.parameters["amount"] ?: 0.45f) * blend
                val hi = FloatArray(count) { i -> max(0f, LUMA_R * rArr[i] + LUMA_G * gArr[i] + LUMA_B * bArr[i] - thresh) }
                val spread = boxBlurSeparable(hi, width, height, 3)
                val isHalation = "halation" in id || "film_look" in id
                for (i in 0 until count) {
                    val h = spread[i] * amt
                    if (isHalation) {
                        rArr[i] += h * 1.35f
                        gArr[i] += h * 0.38f
                        bArr[i] += h * 0.08f
                    } else {
                        rArr[i] += h
                        gArr[i] += h
                        bArr[i] += h
                    }
                }
            }
        }
        else -> {
            if (allowSpatialOps) {
                applyPhotoEffect(rArr, gArr, bArr, width, height, count, fx)
            }
        }
    }
}

internal fun ColorGradingEngine.applySpatialNoiseReduction(
    rArr: FloatArray,
    gArr: FloatArray,
    bArr: FloatArray,
    width: Int,
    height: Int,
    nrLuma: Float,
    nrChroma: Float
) {
    val count = width * height
    val yIn = FloatArray(count)
    val cbIn = FloatArray(count)
    val crIn = FloatArray(count)
    for (i in 0 until count) {
        val y = LUMA_R * rArr[i] + LUMA_G * gArr[i] + LUMA_B * bArr[i]
        yIn[i] = y
        cbIn[i] = bArr[i] - y
        crIn[i] = rArr[i] - y
    }

    val lumaMix = (nrLuma / 100f).coerceIn(0f, 1f)
    val chromaMix = (nrChroma / 100f).coerceIn(0f, 1f)
    val invSigmaY2 = 1f / (0.04f + 0.18f * lumaMix).let { it * it }
    val invSigmaC2 = 1f / (0.06f + 0.28f * chromaMix).let { it * it }

    for (y in 0 until height) {
        val y0 = max(0, y - 1)
        val y1 = min(height - 1, y + 1)
        for (x in 0 until width) {
            val x0 = max(0, x - 1)
            val x1 = min(width - 1, x + 1)
            val idx = y * width + x
            val cY = yIn[idx]
            val cCb = cbIn[idx]
            val cCr = crIn[idx]

            var sumWY = 0f; var accY = 0f
            var sumWC = 0f; var accCb = 0f; var accCr = 0f

            for (ny in y0..y1) {
                val row = ny * width
                for (nx in x0..x1) {
                    val nIdx = row + nx
                    val dy = yIn[nIdx] - cY
                    val wy = exp(-(dy * dy) * invSigmaY2)
                    sumWY += wy
                    accY += yIn[nIdx] * wy

                    val dc = (cbIn[nIdx] - cCb) * (cbIn[nIdx] - cCb) + (crIn[nIdx] - cCr) * (crIn[nIdx] - cCr)
                    val wc = exp(-dc * invSigmaC2)
                    sumWC += wc
                    accCb += cbIn[nIdx] * wc
                    accCr += crIn[nIdx] * wc
                }
            }

            val outY = cY + ((accY / sumWY.coerceAtLeast(1e-5f)) - cY) * lumaMix
            val outCb = cCb + ((accCb / sumWC.coerceAtLeast(1e-5f)) - cCb) * chromaMix
            val outCr = cCr + ((accCr / sumWC.coerceAtLeast(1e-5f)) - cCr) * chromaMix

            val nr = outY + outCr
            val nb = outY + outCb
            val ng = (outY - LUMA_R * nr - LUMA_B * nb) / LUMA_G
            rArr[idx] = nr
            gArr[idx] = ng
            bArr[idx] = nb
        }
    }
}

internal fun ColorGradingEngine.applyMidtoneDetail(
    rArr: FloatArray,
    gArr: FloatArray,
    bArr: FloatArray,
    width: Int,
    height: Int,
    midtoneDetail: Float
) {
    val count = width * height
    val luma = FloatArray(count) { i -> LUMA_R * rArr[i] + LUMA_G * gArr[i] + LUMA_B * bArr[i] }
    val blurred = boxBlurSeparable(luma, width, height, 2)
    val strength = (midtoneDetail / 100f) * 1.25f

    for (i in 0 until count) {
        val y = luma[i]
        val yc = y.coerceIn(0f, 1f)
        val highFreq = y - blurred[i]
        // Edge-stopping coring protects hard silhouettes while sculpting midtone skin/texture
        val edgeMask = exp(-(highFreq * highFreq) / 0.045f)
        val midMask = 4f * yc * (1f - yc)
        val delta = strength * highFreq * edgeMask * midMask
        rArr[i] += delta
        gArr[i] += delta
        bArr[i] += delta
    }
}

/**
 * Full Blur / Sharpen / Mist evaluation:
 * - `Radius == 0.50f` is UNITY (`< 0.50f` sharpens, `> 0.50f` blurs).
 * - Supports independent RGB channel radii (`blurGangRgb = false`), anisotropic `blurHvRatio` (`0.50` = isotropic),
 *   `blurScaling` (`0.25` = unity sharpen scale) + `sharpenLevel` + `sharpenCoringSoftness` grain coring,
 *   and `Mist` optical pro-mist highlight diffusion (`blurMix` < 100 blends soft bloom!).
 */
internal fun ColorGradingEngine.applyBlurSharpenMistNode(
    rArr: FloatArray,
    gArr: FloatArray,
    bArr: FloatArray,
    width: Int,
    height: Int,
    node: ColorNode,
    radR: Float,
    radG: Float,
    radB: Float
) {
    val mix = (node.blurMix / 100f).coerceIn(0f, 1f)
    if (mix <= EPS) return
    val count = width * height
    val hv = node.blurHvRatio.coerceIn(0f, 1f)
    val scaleX = (1f + (0.5f - hv) * 1.8f).coerceIn(0.1f, 2f)
    val scaleY = (1f + (hv - 0.5f) * 1.8f).coerceIn(0.1f, 2f)
    val scaleGain = (node.blurScaling / 0.25f).coerceIn(0.1f, 8f)
    val normSharpenLevel = if (node.sharpenLevel <= 1.0f) {
        node.sharpenLevel.coerceIn(0f, 1f)
    } else {
        (node.sharpenLevel / 100f).coerceIn(0f, 1f)
    }
    val normCoringSoft = if (node.sharpenCoringSoftness <= 1.0f) {
        node.sharpenCoringSoftness.coerceIn(0f, 1f)
    } else {
        (node.sharpenCoringSoftness / 100f).coerceIn(0f, 1f)
    }
    val coringThresh = normSharpenLevel * 0.12f
    val coringSoft = (normCoringSoft * 0.08f).coerceAtLeast(0.002f)

    fun processPlane(plane: FloatArray, radiusParam: Float) {
        if (abs(radiusParam - 0.50f) <= EPS) return
        if (node.blurMode == BlurPaletteMode.MIST) {
            if (radiusParam < 0.50f) {
                // Negative Mist (< 0.50f): crisp micro-contrast / high-frequency detail boost
                val detailAmt = (((0.50f - radiusParam) / 0.50f).coerceIn(0f, 3f)) * 1.35f * scaleGain * mix
                val rx = max(1, (2f * scaleX).roundToInt())
                val ry = max(1, (2f * scaleY).roundToInt())
                val diffused = boxBlurAnisotropic(plane, width, height, rx, ry)
                for (i in 0 until count) {
                    val hf = plane[i] - diffused[i]
                    val coringWeight = if (coringThresh <= EPS) 1f else smoothstep(coringThresh, coringThresh + coringSoft, abs(hf))
                    plane[i] += detailAmt * hf * coringWeight
                }
            } else {
                // Positive Mist (> 0.50f): optical pro-mist highlight diffusion blended by blurMix
                val pxRad = ((radiusParam - 0.50f) * 14f).coerceIn(1f, 28f)
                val rx = max(1, (pxRad * scaleX).roundToInt())
                val ry = max(1, (pxRad * scaleY).roundToInt())
                val diffused = boxBlurAnisotropic(plane, width, height, rx, ry)
                val strength = ((radiusParam - 0.50f) * 1.6f).coerceIn(0f, 1f) * mix
                for (i in 0 until count) {
                    val orig = plane[i]
                    val soft = max(orig * 0.85f, diffused[i])
                    plane[i] = orig + (soft - orig) * (strength * 0.75f)
                }
            }
            return
        }

        if (radiusParam < 0.50f) {
            val sharpenAmt = (((0.50f - radiusParam) / 0.50f).coerceIn(0f, 3f)) * 1.6f * scaleGain * mix
            val rx = max(1, scaleX.roundToInt())
            val ry = max(1, scaleY.roundToInt())
            val blurred = boxBlurAnisotropic(plane, width, height, rx, ry)
            for (i in 0 until count) {
                val hf = plane[i] - blurred[i]
                val coringWeight = if (coringThresh <= EPS) 1f else smoothstep(coringThresh, coringThresh + coringSoft, abs(hf))
                plane[i] += sharpenAmt * hf * coringWeight
            }
        } else {
            val scaledRadius = ((radiusParam - 0.50f) * 12f).coerceIn(0f, 36f)
            val rxFloat = scaledRadius * scaleX
            val ryFloat = scaledRadius * scaleY
            val intRx = rxFloat.toInt()
            val intRy = ryFloat.toInt()
            if (intRx == 0 && intRy == 0) {
                val frac = max(rxFloat, ryFloat).coerceIn(0f, 1f) * mix
                val blurred = boxBlurAnisotropic(plane, width, height, 1, 1)
                for (i in 0 until count) {
                    plane[i] = plane[i] * (1f - frac) + blurred[i] * frac
                }
            } else {
                var cur = boxBlurAnisotropic(plane, width, height, intRx, intRy)
                cur = boxBlurAnisotropic(cur, width, height, intRx / 2, intRy / 2)
                if (mix >= 1f - EPS) {
                    System.arraycopy(cur, 0, plane, 0, count)
                } else {
                    for (i in 0 until count) {
                        plane[i] = plane[i] * (1f - mix) + cur[i] * mix
                    }
                }
            }
        }
    }

    processPlane(rArr, radR)
    processPlane(gArr, radG)
    processPlane(bArr, radB)
}

internal fun ColorGradingEngine.boxBlurAnisotropicImpl(src: FloatArray, width: Int, height: Int, radX: Int, radY: Int): FloatArray {
    val rx = radX.coerceIn(0, max(1, width))
    val ry = radY.coerceIn(0, max(1, height))
    if (rx == 0 && ry == 0) return src.copyOf()
    val tmp = if (rx > 0) {
        val buf = FloatArray(width * height)
        val invW = 1f / (2 * rx + 1).toFloat()
        for (y in 0 until height) {
            val row = y * width
            var acc = 0f
            for (k in -rx..rx) acc += src[row + k.coerceIn(0, width - 1)]
            for (x in 0 until width) {
                buf[row + x] = acc * invW
                val outX = (x - rx).coerceIn(0, width - 1)
                val inX = (x + rx + 1).coerceIn(0, width - 1)
                acc += src[row + inX] - src[row + outX]
            }
        }
        buf
    } else {
        src.copyOf()
    }
    if (ry <= 0) return tmp
    val dst = FloatArray(width * height)
    val invH = 1f / (2 * ry + 1).toFloat()
    for (x in 0 until width) {
        var acc = 0f
        for (k in -ry..ry) acc += tmp[k.coerceIn(0, height - 1) * width + x]
        for (y in 0 until height) {
            dst[y * width + x] = acc * invH
            val outY = (y - ry).coerceIn(0, height - 1)
            val inY = (y + ry + 1).coerceIn(0, height - 1)
            acc += tmp[inY * width + x] - tmp[outY * width + x]
        }
    }
    return dst
}

internal fun ColorGradingEngine.boxBlurSeparableImpl(src: FloatArray, width: Int, height: Int, radius: Int): FloatArray {
    val r = radius.coerceIn(1, max(width, height))
    return boxBlurAnisotropic(src, width, height, r, r)
}

internal fun ColorGradingEngine.applyNodeSizingExtended(
    rArr: FloatArray,
    gArr: FloatArray,
    bArr: FloatArray,
    width: Int,
    height: Int,
    zoom: Float,
    widthScale: Float = 1f,
    heightScale: Float = 1f,
    pan: Float,
    tilt: Float,
    rotateDeg: Float,
    pitch: Float = 0f,
    yaw: Float = 0f,
    flipH: Boolean = false,
    flipV: Boolean = false
): Array<FloatArray> {
    val count = width * height
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)

    val zx = (zoom * widthScale).coerceAtLeast(0.05f)
    val zy = (zoom * heightScale).coerceAtLeast(0.05f)
    val panPx = pan * (width / 1920f)
    val tiltPx = -tilt * (height / 1080f)
    val rad = (-rotateDeg * PI.toFloat()) / 180f
    val cosA = cos(rad)
    val sinA = sin(rad)
    val cx = width * 0.5f
    val cy = height * 0.5f
    val pitchFactor = (pitch / 100f).coerceIn(-0.85f, 0.85f)
    val yawFactor = (yaw / 100f).coerceIn(-0.85f, 0.85f)

    for (y in 0 until height) {
        val dy = (y + 0.5f) - cy - tiltPx
        val normY = dy / cy.coerceAtLeast(1f)
        val row = y * width
        for (x in 0 until width) {
            val dx = (x + 0.5f) - cx - panPx
            val normX = dx / cx.coerceAtLeast(1f)
            // Perspective keystone homography denominator for Pitch & Yaw
            val persp = (1f + pitchFactor * normY - yawFactor * normX).coerceAtLeast(0.15f)
            var rx = (dx * cosA - dy * sinA) / (zx * persp)
            var ry = (dx * sinA + dy * cosA) / (zy * persp)
            if (flipH) rx = -rx
            if (flipV) ry = -ry
            val sx = cx + rx - 0.5f
            val sy = cy + ry - 0.5f
            val idx = row + x
            if (sx < -0.5f || sx > width - 0.5f || sy < -0.5f || sy > height - 0.5f) {
                outR[idx] = 0f; outG[idx] = 0f; outB[idx] = 0f
            } else {
                outR[idx] = sampleBilinear(rArr, width, height, sx, sy)
                outG[idx] = sampleBilinear(gArr, width, height, sx, sy)
                outB[idx] = sampleBilinear(bArr, width, height, sx, sy)
            }
        }
    }
    return arrayOf(outR, outG, outB)
}
