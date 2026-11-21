package io.github.bookcut.studio.engine.fusion

import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.FusionPortRole
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine.Affine2D
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine.FusionImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * VFX Optical Filters, Chroma/Luma Keyers, SDF/B-Spline Masks, Trackers, Macros & OpenPBR (`engine/fusion`).
 *
 * Implements:
 * 1. Optical & spatial convolution filters: 2-pass separable `Blur`, vector `DirectionalBlur`, disc-bokeh
 *    `Defocus` with highlight bloom boost ([evalDefocusNode]), thresholded `Sharpen` / `UnsharpMask`,
 *    dual-octave `SoftGlow`, screen-halo `Glow`, radial ray-marched crepuscular `LightRays` ([evalLightRaysNode]),
 *    drop `Shadow`, `Vignette`, midtone-weighted celluloid `FilmGrain`, and motion-echo `Trails`.
 * 2. Production keyers & matte tools: primary-excess spill-suppressed `DeltaKeyer` ([evalDeltaKeyerNode]),
 *    `ChromaKeyer`, `UltraKeyer`, `LumaKeyer`, `MatteControl` (morphological erode/dilate, blur, clean black/white,
 *    alpha combine), analytical SDF `Rectangle` / `Ellipse` / `Polygon` / periodic cubic `BSpline` masks
 *    ([evalMaskNode]), and channel-selectable `BitmapMask`.
 * 3. Match-move / stabilize `Tracker` & `PlanarTracker`, motion-blurred `TimeSpeed` / `TimeStretcher`,
 *    recursive sub-composition `GroupMacro` ([evalGroupMacroNode]), and `OpenPBR` surface shading ([evalOpenPbrNode]).
 *
 * BookCut Studio VFX 光学フィルタ・キーヤー・SDF/Bスプラインマスク・トラッカー・マクロ・OpenPBR 実装 (`engine/fusion`)。
 * 1. 分離型 `Blur`、`DirectionalBlur`、ハイライトブルーム付き円盤ボケ `Defocus`、`Sharpen`/`UnsharpMask`、
 *    2階層 `SoftGlow`、`Glow`、放射レイマーチング `LightRays`、`Shadow`、`Vignette`、`FilmGrain`、`Trails`。
 * 2. 肌色や黄金色を保護するスピル抑制付き `DeltaKeyer`/`ChromaKeyer`/`UltraKeyer`、`LumaKeyer`、形態学収縮/膨張付き
 *    `MatteControl`、符号付き距離場 (SDF) と周期3次Bスプライン細分割による `Rectangle`/`Ellipse`/`Polygon`/`BSpline` マスク。
 * 3. マッチムーブ/スタビライズ対応 `Tracker`＆`PlanarTracker`、`TimeSpeed`/`TimeStretcher`、公開パラメータ連動サブDAGを
 *    再帰評価する `GroupMacro`、およびメタリック/ラフネス/フレネル対応 `OpenPBR` シェーダーを実装します。
 */

// =========================================================================
// FILTER & OPTICAL NODE IMPLEMENTATIONS
// 光学フィルタ・ボケ Defocus・グロー・ボリュメトリック LightRays・グレイン・残像 Trails
// =========================================================================

internal fun FusionFlowEngine.evalBlurNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    if (!node.blurSize.isFinite() || node.blurSize <= EPS || input.width < 3 || input.height < 3) {
        return input
    }
    val radius = safeRoundToInt(node.blurSize, 1).coerceIn(1, 36)
    val r = separableBlur2Pass(input.r, input.width, input.height, radius)
    val g = separableBlur2Pass(input.g, input.width, input.height, radius)
    val b = separableBlur2Pass(input.b, input.width, input.height, radius)
    val a = separableBlur2Pass(input.a, input.width, input.height, radius)

    val wet = FusionImage(input.width, input.height, r, g, b, a)
    return applyCommonMaskAndBlend(node, input, wet, effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalDirectionalBlurNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val len = node.blurSize.coerceIn(0f, 48f)
    if (len <= 0.4f) return input
    val w = input.width
    val h = input.height
    val samples = (len.roundToInt() * 2 + 1).coerceIn(3, 33)
    val rad = (node.angle * PI.toFloat()) / 180f
    val dxStep = cos(rad) * len / samples
    val dyStep = -sin(rad) * len / samples
    val count = w * h
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)
    val inv = 1f / samples
    val half = samples / 2

    for (py in 0 until h) {
        val row = py * w
        for (px in 0 until w) {
            var sr = 0f; var sg = 0f; var sb = 0f; var sa = 0f
            for (s in -half..half) {
                val sx = (px + s * dxStep).roundToInt().coerceIn(0, w - 1)
                val sy = (py + s * dyStep).roundToInt().coerceIn(0, h - 1)
                val sIdx = sy * w + sx
                sr += input.r[sIdx]
                sg += input.g[sIdx]
                sb += input.b[sIdx]
                sa += input.a[sIdx]
            }
            val idx = row + px
            r[idx] = sr * inv
            g[idx] = sg * inv
            b[idx] = sb * inv
            a[idx] = (sa * inv).coerceIn(0f, 1f)
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, r, g, b, a), effectMask, garbageMask)
}

/**
 * Optical Disc Bokeh `Defocus` with highlight bloom boost.
 *
 * ハイライト閾値ブルーム強調を伴う円盤（ディスク）ボケ畳み込み `Defocus` フィルタ。
 */
internal fun FusionFlowEngine.evalDefocusNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val radius = safeRoundToInt(node.blurSize, 4).coerceIn(1, 14)
    if (radius <= 0) return input
    val w = input.width
    val h = input.height
    val count = w * h
    val bloomBoost = 1f + node.glowStrength.coerceIn(0f, 3f) * 2.2f
    val bloomThreshold = (node.extraParams["bloomThreshold"] ?: 0.68f).coerceIn(0f, 1f)

    val boostedR = FloatArray(count)
    val boostedG = FloatArray(count)
    val boostedB = FloatArray(count)
    for (i in 0 until count) {
        val lum = 0.2126f * input.r[i] + 0.7152f * input.g[i] + 0.0722f * input.b[i]
        val gain = if (lum > bloomThreshold) 1f + (lum - bloomThreshold) * (bloomBoost - 1f) * 2.5f else 1f
        boostedR[i] = input.r[i] * gain
        boostedG[i] = input.g[i] * gain
        boostedB[i] = input.b[i] * gain
    }

    // Precompute disc offsets
    val offsets = ArrayList<IntArray>()
    val step = if (radius > 7) 2 else 1
    var dy = -radius
    while (dy <= radius) {
        var dx = -radius
        while (dx <= radius) {
            if (dx * dx + dy * dy <= radius * radius) {
                offsets.add(intArrayOf(dx, dy))
            }
            dx += step
        }
        dy += step
    }
    if (offsets.isEmpty()) return input
    val inv = 1f / offsets.size

    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)
    for (py in 0 until h) {
        val row = py * w
        for (px in 0 until w) {
            var sr = 0f; var sg = 0f; var sb = 0f; var sa = 0f
            for (k in 0 until offsets.size) {
                val off = offsets[k]
                val sx = (px + off[0]).coerceIn(0, w - 1)
                val sy = (py + off[1]).coerceIn(0, h - 1)
                val idxS = sy * w + sx
                sr += boostedR[idxS]
                sg += boostedG[idxS]
                sb += boostedB[idxS]
                sa += input.a[idxS]
            }
            val idx = row + px
            outR[idx] = sr * inv
            outG[idx] = sg * inv
            outB[idx] = sb * inv
            outA[idx] = (sa * inv).coerceIn(0f, 1f)
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, outA), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalSharpenNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    if (w < 3 || h < 3) return input
    val rad = safeRoundToInt(node.blurSize.coerceIn(1f, 16f), 2).coerceIn(1, 16)
    val amount = (node.glowStrength.takeIf { it > 0.01f } ?: 1.0f) * 1.35f
    val threshold = node.extraParams["threshold"] ?: 0f
    val bR = separableBoxPass(input.r, w, h, rad)
    val bG = separableBoxPass(input.g, w, h, rad)
    val bB = separableBoxPass(input.b, w, h, rad)
    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    for (i in 0 until count) {
        val dr = input.r[i] - bR[i]
        val dg = input.g[i] - bG[i]
        val db = input.b[i] - bB[i]
        val mag = max(abs(dr), max(abs(dg), abs(db)))
        val m = if (mag >= threshold) amount else 0f
        outR[i] = max(0f, input.r[i] + dr * m)
        outG[i] = max(0f, input.g[i] + dg * m)
        outB[i] = max(0f, input.b[i] + db * m)
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, input.a.copyOf()), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalSoftGlowNode(
    node: FusionNode,
    input: FusionImage,
    preMask: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    if (w < 3 || h < 3 || node.glowStrength <= EPS) return input
    val count = w * h
    val thresh = (node.extraParams["glowThreshold"] ?: 0.2f).coerceIn(0f, 0.95f)
    val emR = FloatArray(count)
    val emG = FloatArray(count)
    val emB = FloatArray(count)
    for (i in 0 until count) {
        val pm = preMask?.let { sampleMaskAlpha(it, i % w, i / w, w, h) } ?: 1f
        val lum = 0.2126f * input.r[i] + 0.7152f * input.g[i] + 0.0722f * input.b[i]
        val wgt = smoothstep(thresh, thresh + 0.45f, lum) * pm
        emR[i] = input.r[i] * wgt
        emG[i] = input.g[i] * wgt
        emB[i] = input.b[i] * wgt
    }
    val r1 = safeRoundToInt(node.blurSize, 4).coerceIn(1, 24)
    val r2 = (r1 * 2).coerceIn(2, 40)
    val g1R = separableBoxPass(emR, w, h, r1); val g2R = separableBoxPass(g1R, w, h, r2)
    val g1G = separableBoxPass(emG, w, h, r1); val g2G = separableBoxPass(g1G, w, h, r2)
    val g1B = separableBoxPass(emB, w, h, r1); val g2B = separableBoxPass(g1B, w, h, r2)
    val gain = node.glowStrength
    val outR = FloatArray(count) { input.r[it] + (0.5f * g1R[it] + 0.5f * g2R[it]) * gain * node.colorR }
    val outG = FloatArray(count) { input.g[it] + (0.5f * g1G[it] + 0.5f * g2G[it]) * gain * node.colorG }
    val outB = FloatArray(count) { input.b[it] + (0.5f * g1B[it] + 0.5f * g2B[it]) * gain * node.colorB }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, input.a.copyOf()), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalGlowNode(
    node: FusionNode,
    input: FusionImage,
    preMask: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    if ((node.extraParams["subTool"] ?: 0f).roundToInt() == 1) {
        return evalLightRaysNode(node, input, preMask, effectMask, garbageMask)
    }
    val w = input.width
    val h = input.height
    val count = w * h
    if (!node.glowStrength.isFinite() || node.glowStrength <= EPS || w < 3 || h < 3) return input

    val srcR = FloatArray(count)
    val srcG = FloatArray(count)
    val srcB = FloatArray(count)
    for (i in 0 until count) {
        val pm = preMask?.let { sampleMaskAlpha(it, i % w, i / w, w, h) } ?: 1f
        val lum = 0.2126f * input.r[i] + 0.7152f * input.g[i] + 0.0722f * input.b[i]
        val hi = smoothstep(0.35f, 0.85f, lum) * pm
        srcR[i] = input.r[i] * hi
        srcG[i] = input.g[i] * hi
        srcB[i] = input.b[i] * hi
    }

    val radius = safeRoundToInt(node.blurSize, 1).coerceIn(1, 32)
    val glowR = separableBlur2Pass(srcR, w, h, radius)
    val glowG = separableBlur2Pass(srcG, w, h, radius)
    val glowB = separableBlur2Pass(srcB, w, h, radius)

    val strength = node.glowStrength.coerceAtLeast(0f) * 1.4f
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = input.a.copyOf()
    for (i in 0 until count) {
        val hr = glowR[i] * strength * node.colorR
        val hg = glowG[i] * strength * node.colorG
        val hb = glowB[i] * strength * node.colorB
        outR[i] = 1f - (1f - input.r[i].coerceIn(0f, 1f)) * (1f - hr.coerceIn(0f, 1f)) + max(0f, hr - 1f)
        outG[i] = 1f - (1f - input.g[i].coerceIn(0f, 1f)) * (1f - hg.coerceIn(0f, 1f)) + max(0f, hg - 1f)
        outB[i] = 1f - (1f - input.b[i].coerceIn(0f, 1f)) * (1f - hb.coerceIn(0f, 1f)) + max(0f, hb - 1f)
    }

    val wet = FusionImage(w, h, outR, outG, outB, outA)
    return applyCommonMaskAndBlend(node, input, wet, effectMask, garbageMask)
}

/**
 * Volumetric radial crepuscular `LightRays` marching toward `(centerX, centerY)`.
 *
 * 光源中心 `(centerX, centerY)` へ向かう放射状レイマーチングによるボリュメトリック光芒 (`LightRays`)。
 */
internal fun FusionFlowEngine.evalLightRaysNode(
    node: FusionNode,
    input: FusionImage,
    preMask: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val cx = node.centerX * w
    val cy = (1f - node.centerY) * h
    val steps = 20
    val rayLen = (node.blurSize / 25f).coerceIn(0.08f, 0.95f)
    val decay = 0.93f
    val weight = (node.glowStrength * 0.14f).coerceAtLeast(0f)

    val emR = FloatArray(count)
    val emG = FloatArray(count)
    val emB = FloatArray(count)
    for (i in 0 until count) {
        val pm = preMask?.let { sampleMaskAlpha(it, i % w, i / w, w, h) } ?: 1f
        val lum = 0.2126f * input.r[i] + 0.7152f * input.g[i] + 0.0722f * input.b[i]
        val hi = smoothstep(0.42f, 0.90f, lum) * pm
        emR[i] = input.r[i] * hi
        emG[i] = input.g[i] * hi
        emB[i] = input.b[i] * hi
    }

    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    for (py in 0 until h) {
        val row = py * w
        for (px in 0 until w) {
            val dx = (cx - px) * rayLen / steps
            val dy = (cy - py) * rayLen / steps
            var sx = px.toFloat()
            var sy = py.toFloat()
            var illum = 1f
            var accR = 0f; var accG = 0f; var accB = 0f
            for (s in 0 until steps) {
                sx += dx
                sy += dy
                val ix = sx.roundToInt().coerceIn(0, w - 1)
                val iy = sy.roundToInt().coerceIn(0, h - 1)
                val sIdx = iy * w + ix
                accR += emR[sIdx] * illum
                accG += emG[sIdx] * illum
                accB += emB[sIdx] * illum
                illum *= decay
            }
            val idx = row + px
            outR[idx] = input.r[idx] + accR * weight * node.colorR
            outG[idx] = input.g[idx] + accG * weight * node.colorG
            outB[idx] = input.b[idx] + accB * weight * node.colorB
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, input.a.copyOf()), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalShadowNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val offX = ((node.extraParams["shadowOffsetX"] ?: (node.centerX - 0.5f + 0.025f)) * w).roundToInt()
    val offY = (-(node.extraParams["shadowOffsetY"] ?: (node.centerY - 0.5f - 0.025f)) * h).roundToInt()
    val count = w * h
    val shiftedA = FloatArray(count)
    for (py in 0 until h) {
        val sy = py - offY
        if (sy !in 0 until h) continue
        val dstRow = py * w
        val srcRow = sy * w
        for (px in 0 until w) {
            val sx = px - offX
            if (sx in 0 until w) shiftedA[dstRow + px] = input.a[srcRow + sx]
        }
    }
    val blurRad = safeRoundToInt(node.blurSize, 4).coerceIn(0, 24)
    val softA = if (blurRad > 0 && w >= 3 && h >= 3) separableBlur2Pass(shiftedA, w, h, blurRad) else shiftedA
    val shOpacity = (if (abs(node.colorA - 1f) < EPS) 0.68f else node.colorA).coerceIn(0f, 1f)
    val shR = if (node.colorR == 1f && node.colorG == 1f && node.colorB == 1f) 0f else node.colorR
    val shG = if (node.colorR == 1f && node.colorG == 1f && node.colorB == 1f) 0f else node.colorG
    val shB = if (node.colorR == 1f && node.colorG == 1f && node.colorB == 1f) 0f else node.colorB

    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)
    for (i in 0 until count) {
        val sa = (softA[i] * shOpacity).coerceIn(0f, 1f)
        val fa = input.a[i].coerceIn(0f, 1f)
        outR[i] = input.r[i] + shR * sa * (1f - fa)
        outG[i] = input.g[i] + shG * sa * (1f - fa)
        outB[i] = input.b[i] + shB * sa * (1f - fa)
        outA[i] = (fa + sa * (1f - fa)).coerceIn(0f, 1f)
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, outA), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalVignetteNode(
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
    val rad = (node.size * 0.65f).coerceIn(0.1f, 2.0f)
    val soft = (node.maskSoftEdge.takeIf { it > 0.05f } ?: 0.45f).coerceAtLeast(0.05f)
    val strength = node.glowStrength.coerceIn(0f, 1f)
    for (py in 0 until h) {
        val dy = 1f - (py + 0.5f) / h - node.centerY
        val row = py * w
        for (px in 0 until w) {
            val dx = (px + 0.5f) / w - node.centerX
            val d = hypot(dx, dy)
            val vig = 1f - smoothstep(rad - soft * 0.5f, rad + soft * 0.5f, d) * strength
            val idx = row + px
            r[idx] = input.r[idx] * vig
            g[idx] = input.g[idx] * vig
            b[idx] = input.b[idx] * vig
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, r, g, b, input.a.copyOf()), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalFilmGrainNode(
    node: FusionNode,
    input: FusionImage,
    frameIndex: Long,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val grainSize = (node.blurSize * 0.25f).coerceIn(0.5f, 6f)
    val strength = (node.glowStrength * 0.12f).coerceIn(0f, 0.5f)
    val seedZ = (frameIndex % 1024L).toFloat() * 19.37f
    val colorSplit = node.ccSaturation.coerceIn(0f, 1f)

    for (py in 0 until h) {
        val gy = py / grainSize
        val row = py * w
        for (px in 0 until w) {
            val gx = px / grainSize
            val idx = row + px
            val al = input.a[idx]
            if (al <= EPS) continue
            val lum = (0.2126f * input.r[idx] + 0.7152f * input.g[idx] + 0.0722f * input.b[idx]) / al
            val filmResponse = (4f * lum * (1f - lum.coerceIn(0f, 1f)) + 0.25f) * strength * al
            val mono = valueNoise3D(gx, gy, seedZ) - 0.5f
            val nr = mono + (valueNoise3D(gx + 31f, gy, seedZ) - 0.5f) * colorSplit * 0.6f
            val ng = mono + (valueNoise3D(gx, gy + 57f, seedZ) - 0.5f) * colorSplit * 0.6f
            val nb = mono + (valueNoise3D(gx + 83f, gy + 19f, seedZ) - 0.5f) * colorSplit * 0.6f
            r[idx] = max(0f, input.r[idx] + nr * filmResponse)
            g[idx] = max(0f, input.g[idx] + ng * filmResponse)
            b[idx] = max(0f, input.b[idx] + nb * filmResponse)
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, r, g, b, input.a.copyOf()), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalTrailsNode(
    node: FusionNode,
    input: FusionImage,
    frameIndex: Long,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val echoes = 4
    val decay = node.glowStrength.coerceIn(0.1f, 0.95f)
    val w = input.width
    val h = input.height
    val aspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
    val accR = input.r.copyOf()
    val accG = input.g.copyOf()
    val accB = input.b.copyOf()
    val accA = input.a.copyOf()
    val driftX = if (abs(node.centerX - 0.5f) > EPS) (node.centerX - 0.5f) else -0.015f
    val driftY = node.centerY - 0.5f
    var gain = decay
    for (e in 1..echoes) {
        val mtx = Affine2D.fromFusionTransform(
            centerX = 0.5f + driftX * e,
            centerY = 0.5f + driftY * e,
            size = 1f - 0.02f * e,
            angleDeg = node.angle * e,
            aspect = aspect
        )
        val echo = rasterizeTransform(input, mtx, w, h)
        for (i in 0 until w * h) {
            accR[i] = max(accR[i], echo.r[i] * gain)
            accG[i] = max(accG[i], echo.g[i] * gain)
            accB[i] = max(accB[i], echo.b[i] * gain)
            accA[i] = max(accA[i], echo.a[i] * gain).coerceIn(0f, 1f)
        }
        gain *= decay
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, accR, accG, accB, accA), effectMask, garbageMask)
}

// =========================================================================
// KEYERS & SIGNED-DISTANCE / B-SPLINE MASK IMPLEMENTATIONS
// クロマ/ルマキーヤー・MatteControl・符号付き距離場(SDF)＆周期Bスプラインマスク
// =========================================================================

/**
 * Spill-suppressed `DeltaKeyer [DK]` around `(keyColorR, keyColorG, keyColorB)` with
 * `keyGain`/`keyTolerance`, `keyBalance`, `keySpillSuppression`, `cleanBlack/White`, and `matteBlur`.
 *
 * 主成分超過量に基づくクリーンなクロマ抽出・肌色保護デスピル・収縮/膨張・Clean Black/White を備えた `DeltaKeyer`。
 */
internal fun FusionFlowEngine.evalDeltaKeyerNode(
    node: FusionNode,
    input: FusionImage,
    solidMatte: FusionImage?,
    garbageMask: FusionImage?,
    effectMask: FusionImage? = null
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val kr = node.keyColorR
    val kg = node.keyColorG
    val kb = node.keyColorB
    val greenDominant = kg >= kb && kg >= kr
    val blueDominant = !greenDominant && kb >= kr
    val keyGain = (node.extraParams["keyGain"] ?: 1.25f).coerceIn(0.1f, 8f)
    val keyBalance = (node.extraParams["keyBalance"] ?: 0.5f).coerceIn(0f, 1f)
    val cleanBlack = (node.extraParams["cleanBlack"] ?: 0.08f).coerceIn(0f, 0.9f)
    val cleanWhite = (node.extraParams["cleanWhite"] ?: 0.92f).coerceIn(cleanBlack + 0.02f, 1f)
    val despill = node.keySpillSuppression.coerceIn(0f, 1f)
    val refKeyG = kr * keyBalance + kb * (1f - keyBalance)
    val keyExcessG = (kg - max(kr, kb) * 0.65f - refKeyG * 0.35f).coerceAtLeast(0.08f)
    val refKeyB = kr * keyBalance + kg * (1f - keyBalance)
    val keyExcessB = (kb - max(kr, kg) * 0.65f - refKeyB * 0.35f).coerceAtLeast(0.08f)

    var matte = FloatArray(count)
    val srArr = FloatArray(count)
    val sgArr = FloatArray(count)
    val sbArr = FloatArray(count)

    for (i in 0 until count) {
        val inA = input.a[i]
        if (inA <= EPS) continue
        var sr = input.r[i] / inA
        var sg = input.g[i] / inA
        var sb = input.b[i] / inA

        val screenness = when {
            greenDominant -> {
                val maxOther = max(sr, sb)
                if (sr > sg * 1.02f || sb > sg * 1.02f || sg <= maxOther) {
                    0f
                } else {
                    val ref = sr * keyBalance + sb * (1f - keyBalance)
                    val primaryExcess = sg - maxOther * 0.65f - ref * 0.35f
                    ((primaryExcess / keyExcessG) * keyGain).coerceAtLeast(0f)
                }
            }
            blueDominant -> {
                val maxOther = max(sr, sg)
                if (sr > sb * 1.02f || sg > sb * 1.02f || sb <= maxOther) {
                    0f
                } else {
                    val ref = sr * keyBalance + sg * (1f - keyBalance)
                    val primaryExcess = sb - maxOther * 0.65f - ref * 0.35f
                    ((primaryExcess / keyExcessB) * keyGain).coerceAtLeast(0f)
                }
            }
            else -> {
                val dist = sqrt((sr - kr) * (sr - kr) + (sg - kg) * (sg - kg) + (sb - kb) * (sb - kb))
                (1f - dist * keyGain).coerceAtLeast(0f)
            }
        }
        var alpha = (1f - screenness).coerceIn(0f, 1f)
        alpha = ((alpha - cleanBlack) / (cleanWhite - cleanBlack).coerceAtLeast(0.02f)).coerceIn(0f, 1f)

        // Spill suppression (strictly above max(sr, sb) / max(sr, sg) so warm gold, yellow & skin remain 100% pure)
        if (despill > EPS) {
            if (greenDominant) {
                val maxOther = max(sr, sb)
                if (sg > maxOther) {
                    val excess = (sg - maxOther) * despill
                    sg -= excess
                    sr += excess * 0.35f
                    sb += excess * 0.15f
                }
            } else if (blueDominant) {
                val maxOther = max(sr, sg)
                if (sb > maxOther) {
                    val excess = (sb - maxOther) * despill
                    sb -= excess
                    sr += excess * 0.25f
                    sg += excess * 0.35f
                }
            }
        }

        matte[i] = alpha * inA
        srArr[i] = sr
        sgArr[i] = sg
        sbArr[i] = sb
    }

    val matteErode = (node.extraParams["matteErode"] ?: 0f).coerceIn(-5f, 5f)
    if (abs(matteErode) > 0.05f && w >= 3 && h >= 3) {
        val rad = ceil(abs(matteErode)).toInt().coerceIn(1, 5)
        val frac = (abs(matteErode) / rad.toFloat()).coerceIn(0f, 1f)
        val isDilate = matteErode > 0f
        val hPass = FloatArray(count)
        for (py in 0 until h) {
            val row = py * w
            for (px in 0 until w) {
                var best = matte[row + px]
                for (dx in -rad..rad) {
                    val v = matte[row + (px + dx).coerceIn(0, w - 1)]
                    best = if (isDilate) max(best, v) else min(best, v)
                }
                hPass[row + px] = best
            }
        }
        val morphed = FloatArray(count)
        for (py in 0 until h) {
            for (px in 0 until w) {
                var best = hPass[py * w + px]
                for (dy in -rad..rad) {
                    val v = hPass[(py + dy).coerceIn(0, h - 1) * w + px]
                    best = if (isDilate) max(best, v) else min(best, v)
                }
                val idx = py * w + px
                morphed[idx] = matte[idx] + (best - matte[idx]) * frac
            }
        }
        matte = morphed
    }

    val blurPx = safeRoundToInt((node.extraParams["matteBlur"] ?: (node.keySoftness * 20f)), 0).coerceIn(0, 16)
    if (blurPx > 0 && w >= 3 && h >= 3) {
        matte = separableBoxPass(matte, w, h, blurPx)
    }

    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)
    for (i in 0 until count) {
        val px = i % w
        val py = i / w
        var m = matte[i].coerceIn(0f, 1f)
        if (solidMatte != null) m = max(m, sampleMaskAlpha(solidMatte, px, py, w, h))
        if (garbageMask != null) m *= (1f - sampleMaskAlpha(garbageMask, px, py, w, h))
        outR[i] = srArr[i] * m
        outG[i] = sgArr[i] * m
        outB[i] = sbArr[i] * m
        outA[i] = m
    }
    val wet = FusionImage(w, h, outR, outG, outB, outA)
    return if (effectMask == null && node.blend >= 1f - EPS) {
        wet
    } else {
        applyCommonMaskAndBlend(node, input, wet, effectMask, null)
    }
}

internal fun FusionFlowEngine.evalChromaKeyerNode(
    node: FusionNode,
    input: FusionImage,
    solidMatte: FusionImage?,
    garbageMask: FusionImage?,
    effectMask: FusionImage? = null
): FusionImage {
    val wet = evalDeltaKeyerNode(node.copy(blend = 1f), input, solidMatte, garbageMask, null)
    return if (effectMask == null && node.blend >= 1f - EPS) {
        wet
    } else {
        applyCommonMaskAndBlend(node, input, wet, effectMask, null)
    }
}

internal fun FusionFlowEngine.evalUltraKeyerNode(
    node: FusionNode,
    input: FusionImage,
    solidMatte: FusionImage?,
    garbageMask: FusionImage?,
    effectMask: FusionImage? = null
): FusionImage {
    val wet = evalDeltaKeyerNode(node.copy(blend = 1f), input, solidMatte, garbageMask, null)
    return if (effectMask == null && node.blend >= 1f - EPS) {
        wet
    } else {
        applyCommonMaskAndBlend(node, input, wet, effectMask, null)
    }
}

internal fun FusionFlowEngine.evalLumaKeyerNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val low = (node.extraParams["lumaLow"] ?: (node.keyTolerance * 0.6f)).coerceIn(0f, 0.98f)
    val high = (node.extraParams["lumaHigh"] ?: (low + 0.35f + node.keySoftness)).coerceIn(low + 0.01f, 1f)
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)
    for (i in 0 until count) {
        val inA = input.a[i]
        if (inA <= EPS) continue
        val sr = input.r[i] / inA
        val sg = input.g[i] / inA
        val sb = input.b[i] / inA
        val lum = 0.2126f * sr + 0.7152f * sg + 0.0722f * sb
        var m = smoothstep(low, high, lum)
        if (node.maskInvert) m = 1f - m
        if (garbageMask != null) m *= (1f - sampleMaskAlpha(garbageMask, i % w, i / w, w, h))
        m = (m * inA).coerceIn(0f, 1f)
        outR[i] = sr * m
        outG[i] = sg * m
        outB[i] = sb * m
        outA[i] = m
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, outR, outG, outB, outA), effectMask, null)
}

/**
 * `MatteControl [Mat]` — erode/dilate, blur, black/white clip, invert, spill suppression & alpha combine.
 */
internal fun FusionFlowEngine.evalMatteControlNode(
    node: FusionNode,
    input: FusionImage,
    fgMatte: FusionImage?,
    solidMatte: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val count = w * h
    val combineOp = (node.extraParams["combineOp"] ?: 0f).roundToInt() // 0=Current/CopyFG, 1=Add, 2=Sub, 3=Mul, 4=Min, 5=Max
    var alpha = FloatArray(count) { idx ->
        val a0 = input.a[idx].coerceIn(0f, 1f)
        if (fgMatte == null) a0 else {
            val fa = sampleMaskAlpha(fgMatte, idx % w, idx / w, w, h)
            when (combineOp) {
                0 -> fa
                1 -> (a0 + fa).coerceIn(0f, 1f)
                2 -> (a0 - fa).coerceIn(0f, 1f)
                3 -> a0 * fa
                4 -> min(a0, fa)
                else -> max(a0, fa)
            }
        }
    }

    // Erode / Dilate morphological filter
    val erodeDilate = safeRoundToInt((node.extraParams["erodeDilate"] ?: 0f) * 10f, 0).coerceIn(-8, 8)
    if (erodeDilate != 0 && w >= 3 && h >= 3) {
        val rad = abs(erodeDilate)
        val morphed = FloatArray(count)
        for (py in 0 until h) {
            for (px in 0 until w) {
                var best = if (erodeDilate > 0) 0f else 1f
                for (dy in -rad..rad) {
                    val sy = (py + dy).coerceIn(0, h - 1) * w
                    for (dx in -rad..rad) {
                        val v = alpha[sy + (px + dx).coerceIn(0, w - 1)]
                        best = if (erodeDilate > 0) max(best, v) else min(best, v)
                    }
                }
                morphed[py * w + px] = best
            }
        }
        alpha = morphed
    }

    val blurRad = safeRoundToInt(node.blurSize.coerceAtLeast(node.keySoftness * 20f), 0).coerceIn(0, 16)
    if (blurRad > 0 && w >= 3 && h >= 3 && (node.extraParams.containsKey("matteBlur") || node.keySoftness > 0.05f)) {
        alpha = separableBoxPass(alpha, w, h, blurRad)
    }

    val lowClip = (node.extraParams["cleanBlack"] ?: 0f).coerceIn(0f, 0.95f)
    val highClip = (node.extraParams["cleanWhite"] ?: 1f).coerceIn(lowClip + 0.02f, 1f)
    val despill = node.keySpillSuppression.coerceIn(0f, 1f)

    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)
    for (i in 0 until count) {
        val px = i % w
        val py = i / w
        var m = ((alpha[i] - lowClip) / (highClip - lowClip)).coerceIn(0f, 1f)
        if (node.maskInvert) m = 1f - m
        if (solidMatte != null) m = max(m, sampleMaskAlpha(solidMatte, px, py, w, h))
        if (garbageMask != null) m *= (1f - sampleMaskAlpha(garbageMask, px, py, w, h))

        val inA = input.a[i]
        var sr = if (inA > EPS) input.r[i] / inA else input.r[i]
        var sg = if (inA > EPS) input.g[i] / inA else input.g[i]
        val sb = if (inA > EPS) input.b[i] / inA else input.b[i]
        if (despill > EPS && sg > 0.5f * (sr + sb)) {
            val ex = (sg - 0.5f * (sr + sb)) * despill
            sg -= ex
            sr += ex * 0.3f
        }
        val scale = if (node.preDividePostMultiply) m else 1f
        outR[i] = sr * scale
        outG[i] = sg * scale
        outB[i] = sb * scale
        outA[i] = m
    }
    val wet = FusionImage(w, h, outR, outG, outB, outA)
    return if (node.blend >= 1f - EPS) wet else applyCommonMaskAndBlend(node, input, wet, null, null)
}

/**
 * `Rectangle [Rec]`, `Ellipse [Elp]`, `Polygon [Ply]`, and `BSpline [BSp]` mask generators.
 * Supports interactive `polygonVertices` control points, uniform periodic cubic B-spline subdivision,
 * `maskCornerRadius`, `maskBorderWidth`, `maskSolid`, `maskSoftEdge`, `maskInvert`, `maskPaintMode`,
 * upstream mask chaining on `YELLOW_PRIMARY_BG`, and Garbage Matte subtraction on `PINK_GARBAGE_MASK`.
 *
 * 符号付き距離場 (SDF) と一様周期3次Bスプライン細分割によるシェイプマスク生成および上流マスクブール結合。
 */
internal fun FusionFlowEngine.evalMaskNode(
    node: FusionNode,
    chainedUpstreamMask: FusionImage?,
    garbageMask: FusionImage?,
    defaultWidth: Int,
    defaultHeight: Int
): FusionImage {
    val w = chainedUpstreamMask?.width ?: defaultWidth
    val h = chainedUpstreamMask?.height ?: defaultHeight
    val count = w * h

    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)

    val halfW = (node.maskWidth * 0.5f * node.size).coerceAtLeast(0.002f)
    val halfH = (node.maskHeight * 0.5f * node.size).coerceAtLeast(0.002f)
    val soft = node.maskSoftEdge.coerceAtLeast(0.0005f)
    val borderHalf = (node.maskBorderWidth * 0.5f).coerceAtLeast(0f)
    val cornerRad = (node.maskCornerRadius * min(halfW, halfH)).coerceIn(0f, min(halfW, halfH) * 0.99f)
    val rad = (-node.angle * PI.toFloat()) / 180f
    val cosA = cos(rad)
    val sinA = sin(rad)
    val level = node.blend.coerceIn(0f, 1f)
    val paintMode = node.maskPaintMode.trim().lowercase()

    // Build closed polygon or subdivided B-Spline vertices in Fusion [0..1] world or local [-1..1] space
    val hasCustomVerts = node.polygonVertices.size >= 3
    val polyX: FloatArray
    val polyY: FloatArray
    if (node.type == FusionNodeType.POLYGON_MASK || node.type == FusionNodeType.BSPLINE_MASK) {
        val ctrl = if (hasCustomVerts) node.polygonVertices else defaultPolygonVertices()
        if (node.type == FusionNodeType.BSPLINE_MASK) {
            val subdiv = subdivideClosedCubicBSpline(ctrl, stepsPerSegment = 8)
            polyX = FloatArray(subdiv.size) { subdiv[it].x }
            polyY = FloatArray(subdiv.size) { subdiv[it].y }
        } else {
            polyX = FloatArray(ctrl.size) { ctrl[it].x }
            polyY = FloatArray(ctrl.size) { ctrl[it].y }
        }
    } else {
        polyX = FloatArray(0)
        polyY = FloatArray(0)
    }

    val aspect = (w.toFloat() / h.coerceAtLeast(1).toFloat()).coerceAtLeast(0.01f)
    val hasAngle = abs(node.angle) > EPS

    for (py in 0 until h) {
        val v = 1f - (py + 0.5f) / h
        val dv = v - node.centerY
        val row = py * w
        for (px in 0 until w) {
            val u = (px + 0.5f) / w
            val du = u - node.centerX

            val lu: Float
            val lv: Float
            if (hasAngle) {
                val duAsp = du * aspect
                lu = (duAsp * cosA - dv * sinA) / aspect
                lv = duAsp * sinA + dv * cosA
            } else {
                lu = du
                lv = dv
            }

            val signedDist = when (node.type) {
                FusionNodeType.RECTANGLE_MASK -> {
                    val dx = abs(lu) - (halfW - cornerRad)
                    val dy = abs(lv) - (halfH - cornerRad)
                    hypot(max(dx, 0f), max(dy, 0f)) + min(max(dx, dy), 0f) - cornerRad
                }
                FusionNodeType.ELLIPSE_MASK -> {
                    (hypot(lu / halfW, lv / halfH) - 1f) * min(halfW, halfH)
                }
                else -> {
                    // Transform pixel around (centerX, centerY) by (angle, size) into [0..1] polygon space
                    val sc = node.size.coerceAtLeast(0.05f)
                    val pu = 0.5f + (lu / sc) + (node.centerX - 0.5f) * (if (hasCustomVerts) 0f else 0f)
                    val pv = 0.5f + (lv / sc)
                    // Note: custom vertices are stored in [0..1] viewer coords; shifting by (centerX-0.5, centerY-0.5) translates the whole mask!
                    signedDistPolygon(pu, pv, polyX, polyY) * sc
                }
            }

            var m = if (node.maskSolid) {
                val adjDist = signedDist - borderHalf
                1f - smoothstep(-soft * 0.5f, soft * 0.5f, adjDist)
            } else {
                val strokeHalf = borderHalf.coerceAtLeast(0.006f)
                1f - smoothstep(strokeHalf - soft * 0.5f, strokeHalf + soft * 0.5f, abs(signedDist))
            }

            if (node.maskInvert) m = 1f - m
            m = (m * level).coerceIn(0f, 1f)

            if (chainedUpstreamMask != null) {
                val upA = chainedUpstreamMask.a[row + px].coerceIn(0f, 1f)
                m = when (paintMode) {
                    "add" -> (upA + m).coerceIn(0f, 1f)
                    "subtract" -> (upA - m).coerceIn(0f, 1f)
                    "minimum", "min" -> min(upA, m)
                    "maximum", "max", "merge" -> max(upA, m)
                    "multiply" -> upA * m
                    "invert" -> abs(upA - m)
                    else -> max(upA, m)
                }
            }

            if (garbageMask != null) {
                val ga = sampleMaskAlpha(garbageMask, px, py, w, h)
                m *= (1f - ga)
            }

            val idx = row + px
            r[idx] = m
            g[idx] = m
            b[idx] = m
            a[idx] = m
        }
    }

    return FusionImage(w, h, r, g, b, a)
}

internal fun FusionFlowEngine.evalBitmapMaskNode(
    node: FusionNode,
    sourceInput: FusionImage,
    garbageMask: FusionImage?
): FusionImage {
    val w = sourceInput.width
    val h = sourceInput.height
    val count = w * h
    val channel = (node.extraParams["bitmapChannel"] ?: 0f).roundToInt() // 0=Alpha, 1=Luminance, 2=Red, 3=Green, 4=Blue
    val clipLow = (node.extraParams["clipLow"] ?: 0f).coerceIn(0f, 0.98f)
    val clipHigh = (node.extraParams["clipHigh"] ?: 1f).coerceIn(clipLow + 0.01f, 1f)
    var mask = FloatArray(count) { i ->
        val v = when (channel) {
            1 -> 0.2126f * sourceInput.r[i] + 0.7152f * sourceInput.g[i] + 0.0722f * sourceInput.b[i]
            2 -> sourceInput.r[i]
            3 -> sourceInput.g[i]
            4 -> sourceInput.b[i]
            else -> sourceInput.a[i]
        }
        var m = ((v - clipLow) / (clipHigh - clipLow)).coerceIn(0f, 1f)
        if (node.maskInvert) m = 1f - m
        m * node.blend.coerceIn(0f, 1f)
    }
    val blurPx = safeRoundToInt(node.maskSoftEdge * 60f, 0).coerceIn(0, 16)
    if (blurPx > 0 && w >= 3 && h >= 3) mask = separableBoxPass(mask, w, h, blurPx)
    if (garbageMask != null) {
        for (i in 0 until count) {
            mask[i] *= (1f - sampleMaskAlpha(garbageMask, i % w, i / w, w, h))
        }
    }
    return FusionImage(w, h, mask.copyOf(), mask.copyOf(), mask.copyOf(), mask)
}

// =========================================================================
// TRACKING, TIME REMAPPING, SUB-DAG MACROS & OPENPBR SHADER
// ポイント/プラナートラッカー・時間リマップ・サブグラフ Macro・OpenPBR マテリアル
// =========================================================================

internal fun FusionFlowEngine.evalTrackerNode(
    node: FusionNode,
    rawNode: FusionNode,
    bgInput: FusionImage,
    fgInput: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?,
    frameIndex: Long
): FusionImage {
    val op = (node.extraParams["trackerOp"] ?: 0f).roundToInt() // 0=MatchMove FG over BG, 1=MatchMove FG only, 2=Stabilize BG
    val refX = rawNode.keyframes["centerX"]?.minByOrNull { it.frameOffset }?.value ?: 0.5f
    val refY = rawNode.keyframes["centerY"]?.minByOrNull { it.frameOffset }?.value ?: 0.5f
    val deltaX = node.centerX - refX
    val deltaY = node.centerY - refY

    if (op == 2) {
        // Stabilize BG by applying inverse tracked offset
        val aspect = bgInput.width.toFloat() / bgInput.height.coerceAtLeast(1).toFloat()
        val invMtx = Affine2D.fromFusionTransform(
            centerX = 0.5f - deltaX,
            centerY = 0.5f - deltaY,
            size = node.size,
            angleDeg = -node.angle,
            aspect = aspect
        )
        val stabilized = rasterizeTransform(bgInput, invMtx, bgInput.width, bgInput.height, "Duplicate")
        return applyCommonMaskAndBlend(node, bgInput, stabilized, effectMask, garbageMask)
    }

    if (fgInput == null) return bgInput
    val synthMerge = node.copy(
        type = FusionNodeType.MERGE,
        centerX = 0.5f + deltaX,
        centerY = 0.5f + deltaY
    )
    return evalMergeNode(
        node = synthMerge,
        bgInput = if (op == 1) FusionImage.transparent(bgInput.width, bgInput.height) else bgInput,
        fgInput = fgInput,
        effectMask = effectMask,
        garbageMask = garbageMask,
        defaultWidth = bgInput.width,
        defaultHeight = bgInput.height
    )
}

internal fun FusionFlowEngine.evalPlanarTrackerNode(
    node: FusionNode,
    rawNode: FusionNode,
    bgInput: FusionImage,
    fgInput: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?,
    frameIndex: Long
): FusionImage {
    val op = (node.extraParams["trackerOp"] ?: 0f).roundToInt() // 0=CornerPin FG over BG, 2=Stabilize BG
    val refX = rawNode.keyframes["centerX"]?.minByOrNull { it.frameOffset }?.value ?: 0.5f
    val refY = rawNode.keyframes["centerY"]?.minByOrNull { it.frameOffset }?.value ?: 0.5f
    val dx = node.centerX - refX
    val dy = node.centerY - refY
    if (op == 2) {
        val aspect = bgInput.width.toFloat() / bgInput.height.coerceAtLeast(1).toFloat()
        val invMtx = Affine2D.fromFusionTransform(
            centerX = 0.5f - dx,
            centerY = 0.5f - dy,
            size = 1f / node.size.coerceAtLeast(0.1f),
            angleDeg = -node.angle,
            aspect = aspect
        )
        val stab = rasterizeTransform(bgInput, invMtx, bgInput.width, bgInput.height, "Duplicate")
        return applyCommonMaskAndBlend(node, bgInput, stab, effectMask, garbageMask)
    }
    if (fgInput == null) return bgInput
    val cornersUnmodified = abs(node.cornerTopLeftX) <= EPS &&
        abs(node.cornerTopLeftY - 1f) <= EPS &&
        abs(node.cornerTopRightX - 1f) <= EPS &&
        abs(node.cornerTopRightY - 1f) <= EPS &&
        abs(node.cornerBottomLeftX) <= EPS &&
        abs(node.cornerBottomLeftY) <= EPS &&
        abs(node.cornerBottomRightX - 1f) <= EPS &&
        abs(node.cornerBottomRightY) <= EPS
    val pinNode = if (cornersUnmodified && (abs(dx) > EPS || abs(dy) > EPS)) {
        node.copy(
            blend = 1f,
            cornerTopLeftX = node.cornerTopLeftX + dx,
            cornerTopLeftY = node.cornerTopLeftY + dy,
            cornerTopRightX = node.cornerTopRightX + dx,
            cornerTopRightY = node.cornerTopRightY + dy,
            cornerBottomLeftX = node.cornerBottomLeftX + dx,
            cornerBottomLeftY = node.cornerBottomLeftY + dy,
            cornerBottomRightX = node.cornerBottomRightX + dx,
            cornerBottomRightY = node.cornerBottomRightY + dy
        )
    } else {
        node.copy(blend = 1f)
    }
    val pinnedFg = evalCornerPinNode(pinNode, fgInput, null, null)
    return evalMergeNode(
        node = node.copy(type = FusionNodeType.MERGE, centerX = 0.5f, centerY = 0.5f, size = 1f, angle = 0f),
        bgInput = bgInput,
        fgInput = pinnedFg,
        effectMask = effectMask,
        garbageMask = garbageMask,
        defaultWidth = bgInput.width,
        defaultHeight = bgInput.height
    )
}

internal fun FusionFlowEngine.evalTimeSpeedNode(
    node: FusionNode,
    input: FusionImage,
    frameIndex: Long,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    if (abs(node.speedFactor - 1f) <= EPS || !node.motionBlur) return input
    val blur = node.copy(blurSize = abs(node.speedFactor - 1f) * 4f)
    return evalDirectionalBlurNode(blur, input, effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalTimeStretcherNode(
    node: FusionNode,
    input: FusionImage,
    frameIndex: Long,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage = evalTimeSpeedNode(node, input, frameIndex, effectMask, garbageMask)

internal fun FusionFlowEngine.evalGroupMacroNode(
    node: FusionNode,
    input: FusionImage,
    fgInput: FusionImage?,
    defaultWidth: Int,
    defaultHeight: Int,
    frameIndex: Long,
    totalDurationFrames: Long,
    transitionProgress: Float?,
    frameFetcher: ((FusionNode, Long, Int, Int) -> IntArray?)?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    if (node.macroSubNodes.isNotEmpty()) {
        val patchedSubNodes = applyMacroExposedInputsToSubNodes(node, node.macroSubNodes)
        val subComp = FusionComposition(
            nodes = patchedSubNodes,
            pipes = node.macroSubPipes
        )
        val subNodesById = patchedSubNodes.associateBy { it.id }
        val subTarget = patchedSubNodes.firstOrNull { it.type == FusionNodeType.MEDIA_OUT }
            ?: patchedSubNodes.last()
        val subHasTimeRemap = patchedSubNodes.any {
            it.type == FusionNodeType.TIME_SPEED || it.type == FusionNodeType.TIME_STRETCHER
        }
        val subMemo = HashMap<String, FusionImage>(patchedSubNodes.size + 2)
        val subVisiting = HashSet<String>()
        val mediaInIds = patchedSubNodes.filter { it.type == FusionNodeType.MEDIA_IN }.map { it.id }
        val secondaryMediaInId = mediaInIds.getOrNull(1)

        fun findSubUpstream(subNodeId: String, role: FusionPortRole, reqFrame: Long): FusionImage? {
            val pipe = subComp.pipes.lastOrNull { it.toNodeId == subNodeId && it.toPortRole == role }
                ?: return null
            if (secondaryMediaInId != null && pipe.fromNodeId == secondaryMediaInId && fgInput != null) {
                return fgInput
            }
            return evalNode(
                nodeId = pipe.fromNodeId,
                composition = subComp,
                nodesById = subNodesById,
                mediaInImage = input,
                defaultWidth = defaultWidth,
                defaultHeight = defaultHeight,
                currentFrame = reqFrame,
                rootFrameIndex = frameIndex,
                totalDurationFrames = totalDurationFrames,
                transitionProgress = transitionProgress,
                hasTimeRemap = subHasTimeRemap,
                frameFetcher = frameFetcher,
                memo = subMemo,
                visiting = subVisiting,
                findUpstream = ::findSubUpstream
            )
        }

        val subWet = if (secondaryMediaInId != null && subTarget.id == secondaryMediaInId && fgInput != null) {
            fgInput
        } else {
            evalNode(
                nodeId = subTarget.id,
                composition = subComp,
                nodesById = subNodesById,
                mediaInImage = input,
                defaultWidth = defaultWidth,
                defaultHeight = defaultHeight,
                currentFrame = frameIndex,
                rootFrameIndex = frameIndex,
                totalDurationFrames = totalDurationFrames,
                transitionProgress = transitionProgress,
                hasTimeRemap = subHasTimeRemap,
                frameFetcher = frameFetcher,
                memo = subMemo,
                visiting = subVisiting,
                findUpstream = ::findSubUpstream
            ).flattened()
        }
        subMemo.clear()
        return applyCommonMaskAndBlend(node, input, subWet, effectMask, garbageMask)
    }

    if (abs(node.ccContrast - 1f) <= EPS && abs(node.ccSaturation - 1f) <= EPS && abs(node.ccBrightness) <= EPS) {
        return applyCommonMaskAndBlend(node, input, input, effectMask, garbageMask)
    }
    return evalColorCorrectorNode(node, input, effectMask, garbageMask)
}

internal fun FusionFlowEngine.applyMacroExposedInputsToSubNodes(
    macroNode: FusionNode,
    subNodes: List<FusionNode>
): List<FusionNode> {
    if (macroNode.macroExposedInputs.isEmpty()) return subNodes
    val overridesByNode = macroNode.macroExposedInputs.groupBy { it.sourceNodeId }
    return subNodes.map { sub ->
        val exposedList = overridesByNode[sub.id]
            ?: macroNode.macroExposedInputs.filter { it.sourceNodeId.equals(sub.name, ignoreCase = true) }
        if (exposedList.isEmpty()) return@map sub
        var cur = sub
        for (exp in exposedList) {
            if (exp.sourceParamKey.equals("styledText", ignoreCase = true) ||
                exp.sourceParamKey.equals("StyledText", ignoreCase = true)
            ) {
                val strVal = if ((macroNode.styledText != "Title Text" && macroNode.styledText != "DaVinci Resolve 21") || exp.defaultValue.isEmpty()) {
                    macroNode.styledText
                } else {
                    exp.defaultValue
                }
                cur = cur.copy(styledText = strVal)
                continue
            }
            val numVal = macroNode.extraParams[exp.inputId]
                ?: macroNode.extraParams["macro_${exp.inputId}"]
                ?: exp.defaultValue.toFloatOrNull()
                ?: continue
            cur = applyNumericFieldToNode(cur, exp.sourceParamKey, numVal)
        }
        cur
    }
}

internal fun FusionFlowEngine.applyNumericFieldToNode(node: FusionNode, key: String, v: Float): FusionNode = when (key) {
    "blend", "Blend" -> node.copy(blend = v)
    "size", "Size" -> node.copy(size = v)
    "sizeY", "YSize" -> node.copy(sizeY = v)
    "centerX", "Center.X" -> node.copy(centerX = v)
    "centerY", "Center.Y" -> node.copy(centerY = v)
    "angle", "Angle" -> node.copy(angle = v)
    "blurSize", "XBlurSize" -> node.copy(blurSize = v)
    "glowStrength", "Glow" -> node.copy(glowStrength = v)
    "textSize" -> node.copy(textSize = v)
    "textTracking", "Tracking" -> node.copy(textTracking = v)
    "textWriteOnStart", "Start" -> node.copy(textWriteOnStart = v)
    "textWriteOnEnd", "End" -> node.copy(textWriteOnEnd = v)
    "textOutlineWidth", "Thickness1" -> node.copy(textOutlineWidth = v)
    "textBackgroundOpacity" -> node.copy(textBackgroundOpacity = v)
    "textOuterOutlineWidth" -> node.copy(textOuterOutlineWidth = v)
    "ccLift", "Lift" -> node.copy(ccLift = v)
    "ccGamma", "Gamma" -> node.copy(ccGamma = v)
    "ccContrast", "Contrast" -> node.copy(ccContrast = v)
    "ccBrightness", "Brightness" -> node.copy(ccBrightness = v)
    "ccSaturation", "Saturation" -> node.copy(ccSaturation = v)
    "ccHueShift", "Hue" -> node.copy(ccHueShift = v)
    "colorR", "TopLeftRed", "Red1" -> node.copy(colorR = v)
    "colorG", "TopLeftGreen", "Green1" -> node.copy(colorG = v)
    "colorB", "TopLeftBlue", "Blue1" -> node.copy(colorB = v)
    "colorA", "TopLeftAlpha", "Alpha1" -> node.copy(colorA = v)
    "maskWidth", "Width" -> node.copy(maskWidth = v)
    "maskHeight", "Height" -> node.copy(maskHeight = v)
    "maskCornerRadius", "CornerRadius" -> node.copy(maskCornerRadius = v)
    "maskSoftEdge", "SoftEdge" -> node.copy(maskSoftEdge = v)
    "speedFactor", "Speed" -> node.copy(speedFactor = v)
    else -> node.copy(extraParams = node.extraParams + (key to v))
}

internal fun FusionFlowEngine.evalOpenPbrNode(
    node: FusionNode,
    albedoInput: FusionImage?,
    defaultWidth: Int,
    defaultHeight: Int,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = albedoInput?.width ?: defaultWidth
    val h = albedoInput?.height ?: defaultHeight
    val count = w * h
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)

    val lx = -0.45f; val ly = 0.55f; val lz = 0.70f
    val ca = node.colorA.coerceIn(0f, 1f)
    val roughness = node.glowStrength.coerceIn(0.04f, 1f)
    val metallic = node.mergeBurnIn.coerceIn(0f, 1f)
    val shininess = (2f / (roughness * roughness).coerceAtLeast(0.005f)).coerceIn(2f, 180f)

    for (py in 0 until h) {
        val nyNorm = ((h * 0.5f - (py + 0.5f)) / (min(w, h) * 0.42f))
        val row = py * w
        for (px in 0 until w) {
            val nxNorm = (((px + 0.5f) - w * 0.5f) / (min(w, h) * 0.42f))
            val idx = row + px

            if (albedoInput != null) {
                val inA = albedoInput.a[idx].coerceIn(0f, 1f)
                val nz = sqrt(max(0.08f, 1f - 0.35f * (nxNorm * nxNorm + nyNorm * nyNorm)))
                val ndotl = max(0.18f, nxNorm * 0.3f * lx + nyNorm * 0.3f * ly + nz * lz)
                val spec = max(0f, nz).pow(shininess * 0.5f) * (0.18f + metallic * 0.45f) * inA
                r[idx] = albedoInput.r[idx] * node.colorR * ndotl * (1f - metallic * 0.5f) + spec * (1f - metallic + metallic * node.colorR)
                g[idx] = albedoInput.g[idx] * node.colorG * ndotl * (1f - metallic * 0.5f) + spec * (1f - metallic + metallic * node.colorG)
                b[idx] = albedoInput.b[idx] * node.colorB * ndotl * (1f - metallic * 0.5f) + spec * (1f - metallic + metallic * node.colorB)
                a[idx] = inA
            } else {
                val r2 = nxNorm * nxNorm + nyNorm * nyNorm
                if (r2 <= 1f) {
                    val nz = sqrt(max(0f, 1f - r2))
                    val ndotl = max(0.08f, nxNorm * lx + nyNorm * ly + nz * lz)
                    val halfLen = hypot(lx, hypot(ly, lz + 1f))
                    val ndoth = max(0f, (nxNorm * lx + nyNorm * ly + nz * (lz + 1f)) / halfLen)
                    val spec = ndoth.pow(shininess) * (0.45f * (1f - roughness * 0.6f) + metallic * 0.4f)
                    val fresnel = (1f - nz).pow(4f) * 0.18f
                    val diffScale = 1f - metallic * 0.75f
                    r[idx] = (node.colorR * ndotl * diffScale + spec * (1f - metallic + metallic * node.colorR) + fresnel) * ca
                    g[idx] = (node.colorG * ndotl * diffScale + spec * (1f - metallic + metallic * node.colorG) + fresnel) * ca
                    b[idx] = (node.colorB * ndotl * diffScale + spec * (1f - metallic + metallic * node.colorB) + fresnel) * ca
                    a[idx] = ca
                }
            }
        }
    }

    val wet = FusionImage(w, h, r, g, b, a)
    return if (albedoInput != null) {
        applyCommonMaskAndBlend(node, albedoInput, wet, effectMask, garbageMask)
    } else {
        applyGeneratorMaskAndBlend(node, wet, effectMask, garbageMask)
    }
}
