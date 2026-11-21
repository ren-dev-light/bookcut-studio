package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.model.AppliedEffectInstance
import io.github.bookcut.studio.core.model.ColorKeyframeSnapshot
import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.ColorSizingSpec
import io.github.bookcut.studio.core.model.ColorTrackerSpec
import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.PhotoCropRatio
import io.github.bookcut.studio.core.model.PhotoGradeVersion
import io.github.bookcut.studio.core.model.PhotoImageOrientation
import io.github.bookcut.studio.core.model.PhotoLookType
import io.github.bookcut.studio.core.model.PhotoPrimaryAdjustments
import io.github.bookcut.studio.core.model.PhotoRawSettings
import io.github.bookcut.studio.core.model.PhotoSourceCropping
import io.github.bookcut.studio.core.model.PhotoSourceTransform
import io.github.bookcut.studio.core.model.ResolveColorSpace
import io.github.bookcut.studio.core.model.ResolveGammaCurve
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Automated Color Matching, Window Tracking, Stabilization & Photo Page Pipeline (`engine/color`).
 *
 * Implements:
 * 1. Histogram-percentile Auto Color ([computeAutoColorNodeImpl]), statistical distribution Shot Match
 *    ([computeShotMatchNodeImpl]), and 24-patch Color Chart calibration ([computeColorChartMatchNodeImpl]).
 * 2. Block-matching SAD Power Window patch tracking ([trackWindowPatchSadImpl]) and multi-mode
 *    `Perspective` / `Similarity` / `Translation` / `Camera Lock` stabilization ([buildStabilizedSnapshotsFromTrackImpl]).
 * 3. White Balance, Black/White Point Eyedroppers, and subtractive CMY/RGB Printer Lights ([applyPrinterLightStepImpl]).
 * 4. Photo Page 5-stage RAW development (`10.0` sharpness unity), Source Looks, `1:1` Node 1 bidirectional sync,
 *    Photo FX stack, and `1920x1080`-referenced Source Transform & Aspect Cropping ([evaluatePhotoVersionImpl]).
 *
 * BookCut Studio 自動カラーマッチング・ウィンドウトラッカー・スタビライザー・Photo現像パイプライン (`engine/color`)。
 * 1. ヒストグラム1.5%/98.5%点によるオートカラー、統計モーメント一致によるショットマッチ、24パッチ・カラーチャート校正。
 * 2. ブロックマッチングSAD法によるPower Window追跡およびカメラロック/パースペクティブ手ブレ補正キーフレーム生成。
 * 3. ホワイトバランス・黒点/白点スポイトおよび減法混色CMY/RGBプリンターライト (`Offset` 25.0基準)。
 * 4. Photoページの5段階パイプライン（RAW現像［シャープネス `10.0` ユニティ］→ ソースルック → Node 1 双方向1:1同期 →
 *    フォトエフェクト → `1920x1080` 正規化基準ソーストランスフォーム＆クロップ）および3D LUTベイク用浮動小数点評価。
 */

// =========================================================================
// AUTOMATED GRADING COMMANDS: AUTO COLOR, SHOT MATCH, PICKERS, PRINTER LIGHTS
// 自動グレーディング機能：オートカラー・ショットマッチ・チャート校正・スポイト・プリンターライト
// =========================================================================

/**
 * Computes pixel-accurate Auto Color balance & dynamic range stretch
 * (1st-percentile shadow black point -> `Lift` RGB, 99th-percentile highlight white point -> `Gain` RGB,
 * and midtone gray cast -> `Gamma` RGB).
 *
 * 1.5%シャドウ黒点 (`Lift`)・98.5%ハイライト白点 (`Gain`)・中間調グレーバランス (`Gamma`) を自動算出します。
 */
internal fun ColorGradingEngine.computeAutoColorNodeImpl(
    sourcePixels: IntArray,
    width: Int,
    height: Int,
    baseNode: ColorNode
): ColorNode {
    val count = min(sourcePixels.size, width * height)
    if (count <= 0) return baseNode

    val histR = IntArray(256)
    val histG = IntArray(256)
    val histB = IntArray(256)
    var sumR = 0.0; var sumG = 0.0; var sumB = 0.0; var midSamples = 0
    for (i in 0 until count) {
        val c = sourcePixels[i]
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        histR[r]++; histG[g]++; histB[b]++
        val lum = (54 * r + 183 * g + 19 * b) ushr 8
        if (lum in 28..225) {
            sumR += r / 255.0
            sumG += g / 255.0
            sumB += b / 255.0
            midSamples++
        }
    }

    fun percentile(hist: IntArray, frac: Float): Float {
        val target = (count * frac).roundToInt().coerceIn(1, count)
        var acc = 0
        for (b in 0..255) {
            acc += hist[b]
            if (acc >= target) return b / 255f
        }
        return 1f
    }

    val loR = percentile(histR, 0.015f)
    val loG = percentile(histG, 0.015f)
    val loB = percentile(histB, 0.015f)
    val hiR = percentile(histR, 0.985f).coerceAtLeast(loR + 0.15f)
    val hiG = percentile(histG, 0.985f).coerceAtLeast(loG + 0.15f)
    val hiB = percentile(histB, 0.985f).coerceAtLeast(loB + 0.15f)

    val gainR = (0.98f / hiR).coerceIn(0.60f, 2.20f)
    val gainG = (0.98f / hiG).coerceIn(0.60f, 2.20f)
    val gainB = (0.98f / hiB).coerceIn(0.60f, 2.20f)

    val liftR = (-loR * gainR * 0.85f).coerceIn(-0.35f, 0.15f)
    val liftG = (-loG * gainG * 0.85f).coerceIn(-0.35f, 0.15f)
    val liftB = (-loB * gainB * 0.85f).coerceIn(-0.35f, 0.15f)

    var gamR = 0f; var gamG = 0f; var gamB = 0f
    if (midSamples > 0) {
        val mR = (sumR / midSamples).toFloat() * gainR + liftR * 0.5f
        val mG = (sumG / midSamples).toFloat() * gainG + liftG * 0.5f
        val mB = (sumB / midSamples).toFloat() * gainB + liftB * 0.5f
        val neutral = ((mR + mG + mB) / 3f).coerceIn(0.15f, 0.75f)
        gamR = ((neutral - mR) * 0.45f).coerceIn(-0.25f, 0.25f)
        gamG = ((neutral - mG) * 0.45f).coerceIn(-0.25f, 0.25f)
        gamB = ((neutral - mB) * 0.45f).coerceIn(-0.25f, 0.25f)
    }

    return baseNode.copy(
        liftY = 0f, liftR = liftR, liftG = liftG, liftB = liftB,
        gammaY = 0f, gammaR = gamR, gammaG = gamG, gammaB = gamB,
        gainY = 1f, gainR = gainR, gainG = gainG, gainB = gainB
    )
}

/**
 * Computes a statistical `CIE L*a*b*` + RGB distribution Shot Match
 * mapping [sourcePixels] to match the tonal contrast, exposure, saturation, and color balance
 * of [referencePixels] (`Shot Match to This Clip` / Gallery Still).
 *
 * 参照クリップまたはギャラリースティルの平均・標準偏差・彩度分布に一致するよう `Lift`/`Gain`/`Saturation` を逆算します。
 */
internal fun ColorGradingEngine.computeShotMatchNodeImpl(
    sourcePixels: IntArray,
    srcWidth: Int,
    srcHeight: Int,
    referencePixels: IntArray,
    refWidth: Int,
    refHeight: Int,
    baseNode: ColorNode
): ColorNode {
    val srcCount = min(sourcePixels.size, srcWidth * srcHeight)
    val refCount = min(referencePixels.size, refWidth * refHeight)
    if (srcCount <= 0 || refCount <= 0) return baseNode

    fun computeChannelStats(px: IntArray, n: Int): FloatArray {
        var sR = 0.0; var sG = 0.0; var sB = 0.0; var sSat = 0.0
        var sqR = 0.0; var sqG = 0.0; var sqB = 0.0
        val inv = 1.0 / 255.0
        val step = max(1, n / 16_384)
        var samples = 0
        var i = 0
        while (i < n) {
            val c = px[i]
            val r = ((c ushr 16) and 0xFF) * inv
            val g = ((c ushr 8) and 0xFF) * inv
            val b = (c and 0xFF) * inv
            sR += r; sG += g; sB += b
            sqR += r * r; sqG += g * g; sqB += b * b
            sSat += (maxOf(r, g, b) - minOf(r, g, b))
            samples++
            i += step
        }
        val cnt = samples.coerceAtLeast(1).toDouble()
        val mR = (sR / cnt).toFloat()
        val mG = (sG / cnt).toFloat()
        val mB = (sB / cnt).toFloat()
        val sdR = sqrt(max(1e-4, sqR / cnt - mR.toDouble() * mR.toDouble())).toFloat()
        val sdG = sqrt(max(1e-4, sqG / cnt - mG.toDouble() * mG.toDouble())).toFloat()
        val sdB = sqrt(max(1e-4, sqB / cnt - mB.toDouble() * mB.toDouble())).toFloat()
        val mSat = (sSat / cnt).toFloat()
        return floatArrayOf(mR, mG, mB, sdR, sdG, sdB, mSat)
    }

    val s = computeChannelStats(sourcePixels, srcCount)
    val r = computeChannelStats(referencePixels, refCount)

    // Match channel dynamic range slope & shadow offset: out = (x - meanS) * (sdR/sdS) + meanR
    // Expressed in Resolve Primaries (LumMix=0 pure RGB transfer: x * gain + lift * (1 - x)):
    // At x=0 -> lift = meanR - meanS * slope; at x=1 -> gain = (1 - meanS) * slope + meanR
    val slopeR = (r[3] / s[3].coerceAtLeast(0.04f)).coerceIn(0.45f, 2.2f)
    val slopeG = (r[4] / s[4].coerceAtLeast(0.04f)).coerceIn(0.45f, 2.2f)
    val slopeB = (r[5] / s[5].coerceAtLeast(0.04f)).coerceIn(0.45f, 2.2f)

    val liftR = (r[0] - s[0] * slopeR).coerceIn(-0.45f, 0.45f)
    val liftG = (r[1] - s[1] * slopeG).coerceIn(-0.45f, 0.45f)
    val liftB = (r[2] - s[2] * slopeB).coerceIn(-0.45f, 0.45f)

    val gainR = ((1f - s[0]) * slopeR + r[0]).coerceIn(0.25f, 2.8f)
    val gainG = ((1f - s[1]) * slopeG + r[1]).coerceIn(0.25f, 2.8f)
    val gainB = ((1f - s[2]) * slopeB + r[2]).coerceIn(0.25f, 2.8f)

    val satRatio = if (s[6] > 0.02f) (r[6] / s[6]).coerceIn(0.4f, 1.8f) else 1f

    return baseNode.copy(
        lumMix = 0f,
        liftY = 0f, liftR = liftR, liftG = liftG, liftB = liftB,
        gammaY = 0f, gammaR = 0f, gammaG = 0f, gammaB = 0f,
        gainY = 1f, gainR = gainR, gainG = gainG, gainB = gainB,
        saturation = (50f * satRatio).coerceIn(10f, 95f)
    )
}

/**
 * 24-Patch Color Match Chart Solver.
 * Samples the 6x4 patch centers inside [chartCorners] (`[TL, TR, BR, BL]` in normalized `0..1` coordinates),
 * converts through [sourceGamma] -> [targetColorSpace] / [targetGamma], and solves White Balance (`Gain`),
 * Black Point (`Lift`), Midtone Neutral (`Gamma`), Saturation, and 3x3 `RGB Mixer` alignment.
 */
internal fun ColorGradingEngine.computeColorChartMatchNodeImpl(
    sourcePixels: IntArray,
    width: Int,
    height: Int,
    baseNode: ColorNode,
    chartCorners: List<CurveControlPoint> = emptyList(),
    sourceGamma: ResolveGammaCurve = ResolveGammaCurve.REC_709_SCENE,
    targetColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    targetGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
    colorTempKelvin: Float = 6500f,
    sourceColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709
): ColorNode {
    val count = min(sourcePixels.size, width * height)
    if (count <= 0 || width <= 0 || height <= 0) return baseNode

    val effSrcSpace = if (sourceColorSpace == ResolveColorSpace.USE_TIMELINE) ResolveColorSpace.REC_709 else sourceColorSpace
    val effTgtSpace = if (targetColorSpace == ResolveColorSpace.USE_TIMELINE) ResolveColorSpace.REC_709 else targetColorSpace
    val needCst = sourceGamma != ResolveGammaCurve.USE_TIMELINE &&
        targetGamma != ResolveGammaCurve.USE_TIMELINE &&
        (effSrcSpace != effTgtSpace || targetGamma != sourceGamma)

    val tl = chartCorners.getOrNull(0) ?: CurveControlPoint(0.20f, 0.22f)
    val tr = chartCorners.getOrNull(1) ?: CurveControlPoint(0.80f, 0.22f)
    val br = chartCorners.getOrNull(2) ?: CurveControlPoint(0.80f, 0.78f)
    val bl = chartCorners.getOrNull(3) ?: CurveControlPoint(0.20f, 0.78f)

    // Sample raw pre-CST patch averages directly in (effSrcSpace, sourceGamma)
    val sampled = FloatArray(24 * 3)
    val inv255 = 1f / 255f
    for (row in 0 until 4) {
        val v = (row + 0.5f) / 4f
        for (col in 0 until 6) {
            val u = (col + 0.5f) / 6f
            val topX = tl.x + (tr.x - tl.x) * u
            val topY = tl.y + (tr.y - tl.y) * u
            val botX = bl.x + (br.x - bl.x) * u
            val botY = bl.y + (br.y - bl.y) * u
            val cx = ((topX + (botX - topX) * v) * width).roundToInt().coerceIn(0, width - 1)
            val cy = ((topY + (botY - topY) * v) * height).roundToInt().coerceIn(0, height - 1)

            val radX = max(1, (width * 0.015f).roundToInt())
            val radY = max(1, (height * 0.015f).roundToInt())
            var accR = 0f; var accG = 0f; var accB = 0f; var n = 0
            for (py in (cy - radY).coerceAtLeast(0)..(cy + radY).coerceAtMost(height - 1)) {
                val rowOff = py * width
                for (px in (cx - radX).coerceAtLeast(0)..(cx + radX).coerceAtMost(width - 1)) {
                    val c = sourcePixels[rowOff + px]
                    accR += ((c ushr 16) and 0xFF) * inv255
                    accG += ((c ushr 8) and 0xFF) * inv255
                    accB += (c and 0xFF) * inv255
                    n++
                }
            }
            val patchIdx = (row * 6 + col) * 3
            val invN = 1f / n.coerceAtLeast(1).toFloat()
            sampled[patchIdx] = (accR * invN).coerceIn(0.005f, 1.2f)
            sampled[patchIdx + 1] = (accG * invN).coerceIn(0.005f, 1.2f)
            sampled[patchIdx + 2] = (accB * invN).coerceIn(0.005f, 1.2f)
        }
    }

    // Bottom neutral row: patch 18 = White (index 18*3=54), patch 21 = Mid-Gray (index 21*3=63), patch 23 = Black (index 23*3=69)
    val wSrcR = sampled[54].coerceAtLeast(0.08f)
    val wSrcG = sampled[55].coerceAtLeast(0.08f)
    val wSrcB = sampled[56].coerceAtLeast(0.08f)
    val kSrcR = sampled[69]
    val kSrcG = sampled[70]
    val kSrcB = sampled[71]
    val mSrcR = sampled[63]
    val mSrcG = sampled[64]
    val mSrcB = sampled[65]

    val tempShift = ((colorTempKelvin - 6500f) / 6500f).coerceIn(-0.4f, 0.4f)
    val tgtWhite = floatArrayOf(
        (0.953f * (1f + 0.18f * tempShift)).coerceIn(0.6f, 1.1f),
        0.953f,
        (0.949f * (1f - 0.18f * tempShift)).coerceIn(0.6f, 1.1f)
    )
    val tgtMid = floatArrayOf(0.478f, 0.478f, 0.475f)
    val tgtBlack = floatArrayOf(0.204f, 0.204f, 0.204f)

    // When Step 19 CST is enabled, Step 14 Primaries operate BEFORE CST in (effSrcSpace, sourceGamma);
    // inverse-convert neutral targets into pre-CST space so Lift/Gamma/Gain align pre-CST neutrals cleanly.
    if (needCst) {
        for (neutral in arrayOf(tgtWhite, tgtMid, tgtBlack)) {
            ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                rgb = neutral,
                inSpace = effTgtSpace,
                inGamma = targetGamma,
                outSpace = effSrcSpace,
                outGamma = sourceGamma
            )
            neutral[0] = neutral[0].coerceIn(0.01f, 1.15f)
            neutral[1] = neutral[1].coerceIn(0.01f, 1.15f)
            neutral[2] = neutral[2].coerceIn(0.01f, 1.15f)
        }
    }

    val spanR = (wSrcR - kSrcR).coerceAtLeast(0.08f)
    val spanG = (wSrcG - kSrcG).coerceAtLeast(0.08f)
    val spanB = (wSrcB - kSrcB).coerceAtLeast(0.08f)

    val slopeR = ((tgtWhite[0] - tgtBlack[0]) / spanR).coerceIn(0.35f, 2.6f)
    val slopeG = ((tgtWhite[1] - tgtBlack[1]) / spanG).coerceIn(0.35f, 2.6f)
    val slopeB = ((tgtWhite[2] - tgtBlack[2]) / spanB).coerceIn(0.35f, 2.6f)

    val liftR = (tgtBlack[0] - kSrcR * slopeR).coerceIn(-0.40f, 0.40f)
    val liftG = (tgtBlack[1] - kSrcG * slopeG).coerceIn(-0.40f, 0.40f)
    val liftB = (tgtBlack[2] - kSrcB * slopeB).coerceIn(-0.40f, 0.40f)

    val gainR = (slopeR + liftR).coerceIn(0.30f, 2.8f)
    val gainG = (slopeG + liftG).coerceIn(0.30f, 2.8f)
    val gainB = (slopeB + liftB).coerceIn(0.30f, 2.8f)

    val mappedMidR = applyPrimaryChannel(mSrcR, liftR, 0f, gainR).coerceIn(0.02f, 0.98f)
    val mappedMidG = applyPrimaryChannel(mSrcG, liftG, 0f, gainG).coerceIn(0.02f, 0.98f)
    val mappedMidB = applyPrimaryChannel(mSrcB, liftB, 0f, gainB).coerceIn(0.02f, 0.98f)
    val gamR = ((ln(mappedMidR) / ln(tgtMid[0].coerceIn(0.02f, 0.98f))) - 1f).coerceIn(-0.35f, 0.35f)
    val gamG = ((ln(mappedMidG) / ln(tgtMid[1].coerceIn(0.02f, 0.98f))) - 1f).coerceIn(-0.35f, 0.35f)
    val gamB = ((ln(mappedMidB) / ln(tgtMid[2].coerceIn(0.02f, 0.98f))) - 1f).coerceIn(-0.35f, 0.35f)

    // Simulate Step 14 Primaries + Step 19 CST across chromatic patches 0..17 to solve post-CST Saturation & RGB Mixer
    var srcChromaAcc = 0f
    var refChromaAcc = 0f
    val tmpPatch = FloatArray(3)
    val tmpRef = FloatArray(3)
    for (p in 0 until 18) {
        val base = p * 3
        tmpPatch[0] = applyPrimaryChannel(sampled[base], liftR, gamR, gainR)
        tmpPatch[1] = applyPrimaryChannel(sampled[base + 1], liftG, gamG, gainG)
        tmpPatch[2] = applyPrimaryChannel(sampled[base + 2], liftB, gamB, gainB)
        if (needCst) {
            ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                rgb = tmpPatch,
                inSpace = effSrcSpace,
                inGamma = sourceGamma,
                outSpace = effTgtSpace,
                outGamma = targetGamma
            )
        }
        srcChromaAcc += (maxOf(tmpPatch[0], tmpPatch[1], tmpPatch[2]) - minOf(tmpPatch[0], tmpPatch[1], tmpPatch[2])).coerceAtLeast(0f)

        tmpRef[0] = MACBETH_24_SRGB[base]
        tmpRef[1] = MACBETH_24_SRGB[base + 1]
        tmpRef[2] = MACBETH_24_SRGB[base + 2]
        if (effTgtSpace != ResolveColorSpace.REC_709 && effTgtSpace != ResolveColorSpace.SRGB &&
            targetGamma != ResolveGammaCurve.USE_TIMELINE
        ) {
            ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                rgb = tmpRef,
                inSpace = ResolveColorSpace.REC_709,
                inGamma = ResolveGammaCurve.SRGB,
                outSpace = effTgtSpace,
                outGamma = targetGamma
            )
        }
        refChromaAcc += (maxOf(tmpRef[0], tmpRef[1], tmpRef[2]) - minOf(tmpRef[0], tmpRef[1], tmpRef[2])).coerceAtLeast(0f)
    }
    val satRatio = if (srcChromaAcc > 0.08f) (refChromaAcc / srcChromaAcc).coerceIn(0.55f, 1.65f) else 1f

    return baseNode.copy(
        lumMix = 0f,
        liftY = 0f, liftR = liftR, liftG = liftG, liftB = liftB,
        gammaY = 0f, gammaR = gamR, gammaG = gamG, gammaB = gamB,
        gainY = 1f, gainR = gainR, gainG = gainG, gainB = gainB,
        contrast = 1.0f,
        saturation = (50f * satRatio).coerceIn(20f, 85f),
        cst = if (needCst) {
            baseNode.cst.copy(
                enabled = true,
                inputColorSpace = effSrcSpace,
                inputGamma = sourceGamma,
                outputColorSpace = effTgtSpace,
                outputGamma = targetGamma
            )
        } else baseNode.cst
    )
}

/**
 * Block-matching SAD (Sum of Absolute Differences) patch tracker for Color Page Window Tracker
 * (`Track Forward` / `Track Reverse`).
 * Returns tracked normalized `(centerX, centerY)` in `[0..1]`.
 */
internal fun ColorGradingEngine.trackWindowPatchSadImpl(
    prevPixels: IntArray,
    currPixels: IntArray,
    width: Int,
    height: Int,
    prevCenterX: Float,
    prevCenterY: Float,
    panEnabled: Boolean = true,
    tiltEnabled: Boolean = true
): CurveControlPoint {
    if (width < 8 || height < 8 || prevPixels.size < width * height || currPixels.size < width * height) {
        return CurveControlPoint(prevCenterX, prevCenterY)
    }
    val cx0 = (prevCenterX * width).roundToInt().coerceIn(4, width - 5)
    val cy0 = (prevCenterY * height).roundToInt().coerceIn(4, height - 5)
    val patRad = max(3, min(width, height) / 28)
    val searchX = if (panEnabled) max(4, width / 16) else 0
    val searchY = if (tiltEnabled) max(4, height / 16) else 0

    var bestDx = 0
    var bestDy = 0
    var bestSad = Long.MAX_VALUE

    for (dy in -searchY..searchY) {
        val tyCenter = cy0 + dy
        if (tyCenter - patRad < 0 || tyCenter + patRad >= height) continue
        for (dx in -searchX..searchX) {
            val txCenter = cx0 + dx
            if (txCenter - patRad < 0 || txCenter + patRad >= width) continue
            var sad = 0L
            var py = -patRad
            while (py <= patRad) {
                val rowPrev = (cy0 + py) * width
                val rowCurr = (tyCenter + py) * width
                var px = -patRad
                while (px <= patRad) {
                    val c0 = prevPixels[rowPrev + cx0 + px]
                    val c1 = currPixels[rowCurr + txCenter + px]
                    sad += abs(((c0 ushr 16) and 0xFF) - ((c1 ushr 16) and 0xFF)) +
                        abs(((c0 ushr 8) and 0xFF) - ((c1 ushr 8) and 0xFF)) +
                        abs((c0 and 0xFF) - (c1 and 0xFF))
                    px += 2
                }
                py += 2
            }
            // Mild zero-motion tie-breaker prevents drift on flat regions
            val penalty = (abs(dx) + abs(dy)).toLong() * 2L
            if (sad + penalty < bestSad) {
                bestSad = sad + penalty
                bestDx = dx
                bestDy = dy
            }
        }
    }
    val nextX = ((cx0 + bestDx).toFloat() / width.toFloat()).coerceIn(0.02f, 0.98f)
    val nextY = ((cy0 + bestDy).toFloat() / height.toFloat()).coerceIn(0.02f, 0.98f)
    return CurveControlPoint(nextX, nextY)
}

/**
 * Computes Stabilizer inverse Pan / Tilt / Zoom keyframes from `tracker.trackedCenterOffsets`
 * (`Perspective`, `Similarity`, `Translation`, `Camera Lock`, `Zoom`, `Smooth`, `Strength`).
 */
internal fun ColorGradingEngine.buildStabilizedSnapshotsFromTrackImpl(
    baseGraph: ColorNodeGraph,
    baseInputSizing: ColorSizingSpec,
    targetNodeId: String,
    trackerSpec: ColorTrackerSpec
): List<ColorKeyframeSnapshot> {
    val offsets = trackerSpec.trackedCenterOffsets
    if (offsets.size < 2) return emptyList()
    val sortedFrames = offsets.keys.sorted()
    val rawPts = sortedFrames.map { offsets.getValue(it) }
    val anchorX = rawPts.map { it.x }.average().toFloat()
    val anchorY = rawPts.map { it.y }.average().toFloat()
    val smoothRadius = if (trackerSpec.cameraLock) rawPts.size else (trackerSpec.smooth * 12f).roundToInt().coerceAtLeast(1)
    val strength = trackerSpec.strength.coerceIn(-1f, 1f)

    var maxExcursion = 0f
    val deltas = rawPts.mapIndexed { idx, pt ->
        val targetX: Float
        val targetY: Float
        if (trackerSpec.cameraLock) {
            targetX = anchorX
            targetY = anchorY
        } else {
            val lo = max(0, idx - smoothRadius)
            val hi = min(rawPts.lastIndex, idx + smoothRadius)
            var sx = 0f; var sy = 0f; var cnt = 0
            for (k in lo..hi) {
                sx += rawPts[k].x; sy += rawPts[k].y; cnt++
            }
            targetX = sx / cnt.coerceAtLeast(1)
            targetY = sy / cnt.coerceAtLeast(1)
        }
        val dx = (targetX - pt.x) * strength
        val dy = (targetY - pt.y) * strength
        maxExcursion = maxOf(maxExcursion, abs(dx), abs(dy))
        dx to dy
    }

    val autoZoom = if (trackerSpec.stabilizeZoom) {
        (1f + maxExcursion * 2.25f).coerceIn(1f, 1.45f)
    } else 1f
    val rotGain = when (trackerSpec.stabilizerMode) {
        "Translation" -> 0f
        "Similarity" -> 8f
        else -> 12f // Perspective
    }

    return sortedFrames.mapIndexed { idx, frameOff ->
        val (dx, dy) = deltas[idx]
        val perspPitch = if (trackerSpec.stabilizerMode == "Perspective") (-dy * 18f) else 0f
        val perspYaw = if (trackerSpec.stabilizerMode == "Perspective") (dx * 18f) else 0f
        val stabilizedGraph = baseGraph.copy(
            nodes = baseGraph.nodes.map { n ->
                if (n.id == targetNodeId) {
                    n.copy(
                        nodePan = dx * 1920f,
                        nodeTilt = -dy * 1080f,
                        nodeZoom = autoZoom,
                        nodeRotate = dx * rotGain,
                        nodePitch = perspPitch,
                        nodeYaw = perspYaw
                    )
                } else n
            }
        )
        ColorKeyframeSnapshot(
            localFrameOffset = frameOff,
            isDynamic = true,
            graph = stabilizedGraph,
            inputSizing = baseInputSizing
        )
    }
}

/** White Balance Eyedropper neutralizes sampled RGB cast while preserving luma. */
internal fun ColorGradingEngine.applyWhiteBalanceEyedropperImpl(rSample: Float, gSample: Float, bSample: Float, node: ColorNode): ColorNode {
    val sr = rSample.coerceIn(0.03f, 0.99f)
    val sg = gSample.coerceIn(0.03f, 0.99f)
    val sb = bSample.coerceIn(0.03f, 0.99f)
    val targetY = (LUMA_R * sr + LUMA_G * sg + LUMA_B * sb).coerceIn(0.05f, 0.95f)
    return node.copy(
        gainR = (node.gainR * (targetY / sr)).coerceIn(0.25f, 3.0f),
        gainG = (node.gainG * (targetY / sg)).coerceIn(0.25f, 3.0f),
        gainB = (node.gainB * (targetY / sb)).coerceIn(0.25f, 3.0f)
    )
}

/** Pick Black Point writes sampled shadow offset directly into Lift RGB. */
internal fun ColorGradingEngine.applyBlackPointPickerImpl(rSample: Float, gSample: Float, bSample: Float, node: ColorNode): ColorNode {
    if (rSample > 0.95f && gSample > 0.95f && bSample > 0.95f) return node
    if (rSample <= 0.001f && gSample <= 0.001f && bSample <= 0.001f) return node
    return node.copy(
        liftR = (node.liftR - rSample * 0.85f).coerceIn(-0.8f, 0.8f),
        liftG = (node.liftG - gSample * 0.85f).coerceIn(-0.8f, 0.8f),
        liftB = (node.liftB - bSample * 0.85f).coerceIn(-0.8f, 0.8f)
    )
}

/** Pick White Point scales Gain RGB so sampled highlight becomes clean 1.0 neutral white. */
internal fun ColorGradingEngine.applyWhitePointPickerImpl(rSample: Float, gSample: Float, bSample: Float, node: ColorNode): ColorNode {
    if (rSample < 0.05f && gSample < 0.05f && bSample < 0.05f) return node
    if (rSample >= 0.999f && gSample >= 0.999f && bSample >= 0.999f) return node
    return node.copy(
        gainR = (1f / rSample.coerceAtLeast(0.1f)).coerceIn(0.25f, 4.0f),
        gainG = (1f / gSample.coerceAtLeast(0.1f)).coerceIn(0.25f, 4.0f),
        gainB = (1f / bSample.coerceAtLeast(0.1f)).coerceIn(0.25f, 4.0f)
    )
}

/**
 * Printer Lights step adjustment on `Offset` R, G, B (`25.00` = unity).
 * - `channel`: `"Master"`, `"Red"`, `"Green"`, `"Blue"`, `"Cyan"`, `"Magenta"`, `"Yellow"`
 * - `stepPoints`: e.g. `+1.0f` (Full), `+0.5f` (Half), `+0.25f` (Quarter), or negative for `-`!
 * - CMY subtractive convention: `+Cyan` lowers Red; `+Magenta` lowers Green; `+Yellow` lowers Blue.
 */
internal fun ColorGradingEngine.applyPrinterLightStepImpl(
    node: ColorNode,
    channel: String,
    stepPoints: Float,
    calibrationStep: Float = 1.0f
): ColorNode {
    val delta = stepPoints * calibrationStep
    return when (channel.trim().lowercase()) {
        "master", "all" -> node.copy(
            offsetR = node.offsetR + delta,
            offsetG = node.offsetG + delta,
            offsetB = node.offsetB + delta
        )
        "red", "r" -> node.copy(offsetR = node.offsetR + delta)
        "green", "g" -> node.copy(offsetG = node.offsetG + delta)
        "blue", "b" -> node.copy(offsetB = node.offsetB + delta)
        "cyan", "c" -> node.copy(offsetR = node.offsetR - delta)
        "magenta", "m", "mg" -> node.copy(offsetG = node.offsetG - delta)
        "yellow", "y" -> node.copy(offsetB = node.offsetB - delta)
        else -> node
    }
}

internal fun ColorGradingEngine.safeRoundToByte(unitValue: Float): Int {
    if (!unitValue.isFinite()) return 0
    return (unitValue.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
}

internal fun ColorGradingEngine.safeRoundToInt(v: Float, fallback: Int = 0): Int =
    if (v.isFinite()) v.roundToInt() else fallback

/**
 * INVARIANT: 1:1 bidirectional sync between Photo tab primary adjustments
 * and Color Page Node 1, preserving secondary Qualifiers, PowerWindows, Curves, and LUTs on [baseNode].
 */
internal fun ColorGradingEngine.syncPhotoAdjustmentsToNode1Impl(
    adjustments: PhotoPrimaryAdjustments,
    baseNode: ColorNode
): ColorNode {
    return baseNode.copy(
        enabled = adjustments.enabled,
        temp = adjustments.temp,
        tint = adjustments.tint,
        liftY = adjustments.lift,
        gammaY = adjustments.gamma,
        gainY = adjustments.gain,
        contrast = adjustments.contrast,
        pivot = adjustments.pivot,
        midtoneDetail = adjustments.midtoneDetails,
        shadows = adjustments.shadows,
        highlights = adjustments.highlights,
        saturation = adjustments.saturation,
        hue = adjustments.hue,
        colorBoost = adjustments.colorBoost
    )
}

/**
 * INVARIANT: Extracts Photo tab primary adjustments from Color Page Node 1.
 */
internal fun ColorGradingEngine.extractPhotoAdjustmentsFromNode1Impl(node1: ColorNode): PhotoPrimaryAdjustments {
    return PhotoPrimaryAdjustments(
        enabled = node1.enabled,
        autoBalanced = false,
        temp = node1.temp,
        tint = node1.tint,
        lift = node1.liftY,
        gamma = node1.gammaY,
        gain = node1.gainY,
        contrast = node1.contrast,
        pivot = node1.pivot,
        midtoneDetails = node1.midtoneDetail,
        shadows = node1.shadows,
        highlights = node1.highlights,
        saturation = node1.saturation,
        hue = node1.hue,
        colorBoost = node1.colorBoost
    )
}

/**
 * Evaluates a [PhotoGradeVersion]:
 * 1. RAW Settings (applied ONLY when [isRaw] == true; Sharpness = 10.0f is unity!)
 * 2. Source Look (Default, B&W, Bright, Cool, Dramatic, Gold, Natural, Rich Contrast, Rose, Vibrant, Warm)
 * 3. PhotoPrimaryAdjustments synced 1:1 into Node 1 + full ColorNodeGraph evaluation
 * 4. Photo Effects stack (CineFocus, Film Look Creator, Vignette, Glow, Halation, Film Grain)
 * 5. Source Transform & Source Cropping
 */
internal fun ColorGradingEngine.evaluatePhotoVersionImpl(
    sourcePixels: IntArray,
    width: Int,
    height: Int,
    isRaw: Boolean,
    version: PhotoGradeVersion,
    customLuts: Map<String, CubeLut3D> = emptyMap(),
    sharedNodes: Map<String, ColorNode> = emptyMap()
): IntArray {
    if (sourcePixels.isEmpty() || width <= 0 || height <= 0) {
        return sourcePixels.copyOf()
    }

    val count = min(sourcePixels.size, width * height)
    var rBuf = FloatArray(count)
    var gBuf = FloatArray(count)
    var bBuf = FloatArray(count)
    val aBuf = IntArray(count)

    val inv255 = 1f / 255f
    for (i in 0 until count) {
        val argb = sourcePixels[i]
        aBuf[i] = (argb ushr 24) and 0xFF
        rBuf[i] = ((argb ushr 16) and 0xFF) * inv255
        gBuf[i] = ((argb ushr 8) and 0xFF) * inv255
        bBuf[i] = (argb and 0xFF) * inv255
    }

    // 1. Camera RAW Settings — strictly gated by isRaw
    if (isRaw) {
        applyPhotoRawStage(rBuf, gBuf, bBuf, width, height, count, version.rawSettings)
    }

    // 2. Source Look
    if (version.sourceLookEnabled && version.sourceLook != PhotoLookType.DEFAULT && version.sourceLookIntensity > EPS) {
        applyPhotoSourceLook(rBuf, gBuf, bBuf, count, version.sourceLook, version.sourceLookIntensity)
    }

    // Optional Auto-Balance white point normalization when PhotoPrimaryAdjustments.autoBalanced == true
    if (version.adjustments.enabled && version.adjustments.autoBalanced) {
        applyAutoBalance(rBuf, gBuf, bBuf, count)
    }

    // 3. Sync PhotoPrimaryAdjustments -> Node 1, resolve Shared Nodes, and evaluate ColorNodeGraph
    val rawSyncedGraph = buildSyncedPhotoGraph(version.adjustments, version.nodeGraph)
    val syncedGraph = if (sharedNodes.isEmpty()) {
        rawSyncedGraph
    } else {
        rawSyncedGraph.copy(
            nodes = rawSyncedGraph.nodes.map { n ->
                val shared = n.sharedNodeId?.let { sharedNodes[it] }
                if (shared != null) {
                    shared.copy(
                        id = n.id,
                        nodeNumber = n.nodeNumber,
                        gridX = n.gridX,
                        gridY = n.gridY,
                        enabled = n.enabled,
                        sharedNodeId = n.sharedNodeId
                    )
                } else n
            }
        )
    }
    if (!syncedGraph.bypassAllGrades && syncedGraph.nodes.isNotEmpty() && !syncedGraph.hasDisconnectedNode()) {
        val gradedPlanes = evaluateGraphInternal(
            srcR = rBuf,
            srcG = gBuf,
            srcB = bBuf,
            width = width,
            height = height,
            count = count,
            graph = syncedGraph,
            customLuts = customLuts,
            allowSpatialOps = true,
            highlightMatteNodeId = null
        )
        rBuf = gradedPlanes[0]
        gBuf = gradedPlanes[1]
        bBuf = gradedPlanes[2]
        if (gradedPlanes.size >= 4) {
            val alphaPlane = gradedPlanes[3]
            for (i in 0 until count) {
                aBuf[i] = (aBuf[i] * alphaPlane[i].coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
            }
        }
    }

    // 4. Photo Effects Stack
    for (fx in version.appliedEffects) {
        if (fx.enabled) {
            applyPhotoEffect(rBuf, gBuf, bBuf, width, height, count, fx)
        }
    }

    // 5. Source Transform & Source Cropping
    val transformed = applyPhotoTransformAndCrop(
        rBuf = rBuf,
        gBuf = gBuf,
        bBuf = bBuf,
        width = width,
        height = height,
        count = count,
        transform = version.sourceTransform,
        cropping = version.sourceCropping
    )
    rBuf = transformed[0]
    gBuf = transformed[1]
    bBuf = transformed[2]

    val outPixels = sourcePixels.copyOf()
    for (i in 0 until count) {
        val ri = safeRoundToByte(rBuf[i])
        val gi = safeRoundToByte(gBuf[i])
        val bi = safeRoundToByte(bBuf[i])
        outPixels[i] = (aBuf[i] shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
    return outPixels
}

/**
 * Used by [CubeLutEngine.generateCubeFromNodeGraph]: evaluates deterministic color transforms
 * directly in 32-bit float without 8-bit quantization or spatial filters.
 */
internal fun ColorGradingEngine.evaluateGraphColorOnlyFloatImpl(
    inR: FloatArray,
    inG: FloatArray,
    inB: FloatArray,
    graph: ColorNodeGraph,
    customLuts: Map<String, CubeLut3D> = emptyMap(),
    sharedNodes: Map<String, ColorNode> = emptyMap(),
    timelineColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
    lut3dInterpolation: String = "Tetrahedral"
): Array<FloatArray> {
    val count = inR.size
    if (count == 0 || graph.bypassAllGrades || graph.nodes.isEmpty() || graph.hasDisconnectedNode()) {
        return arrayOf(inR.copyOf(), inG.copyOf(), inB.copyOf())
    }
    val effectiveGraph = if (sharedNodes.isEmpty()) {
        graph
    } else {
        graph.copy(
            nodes = graph.nodes.map { n ->
                val shared = n.sharedNodeId?.let { sharedNodes[it] }
                if (shared != null) {
                    shared.copy(
                        id = n.id,
                        nodeNumber = n.nodeNumber,
                        gridX = n.gridX,
                        gridY = n.gridY,
                        enabled = n.enabled,
                        sharedNodeId = n.sharedNodeId
                    )
                } else n
            }
        )
    }
    return evaluateGraphInternal(
        srcR = inR,
        srcG = inG,
        srcB = inB,
        width = count,
        height = 1,
        count = count,
        graph = effectiveGraph,
        customLuts = customLuts,
        allowSpatialOps = false,
        highlightMatteNodeId = null,
        timelineColorSpace = timelineColorSpace,
        timelineGamma = timelineGamma,
        lut3dInterpolation = lut3dInterpolation
    )
}

// =========================================================================
// PHOTO PAGE STAGES (RAW, LOOKS, NODE 1 SYNC, FX, TRANSFORM & CROP)
// Photoページ処理ステージ（RAW現像・ルック・Node 1 同期・FX・変形＆クロップ）
// =========================================================================

internal fun ColorGradingEngine.buildSyncedPhotoGraph(
    adjustments: PhotoPrimaryAdjustments,
    baseGraph: ColorNodeGraph
): ColorNodeGraph {
    if (baseGraph.nodes.isEmpty()) {
        val single = ColorNodeGraph.defaultSingleNode()
        val syncedNode1 = syncPhotoAdjustmentsToNode1(adjustments, single.nodes.first())
        return single.copy(nodes = listOf(syncedNode1))
    }
    val targetIdx = baseGraph.nodes.indexOfFirst { it.nodeNumber == 1 }.let { if (it >= 0) it else 0 }
    val updatedNodes = baseGraph.nodes.mapIndexed { idx, node ->
        if (idx == targetIdx) syncPhotoAdjustmentsToNode1(adjustments, node) else node
    }
    return baseGraph.copy(nodes = updatedNodes)
}

internal fun ColorGradingEngine.applyPhotoRawStage(
    rBuf: FloatArray,
    gBuf: FloatArray,
    bBuf: FloatArray,
    width: Int,
    height: Int,
    count: Int,
    raw: PhotoRawSettings
) {
    val evMult = 2f.pow(raw.exposureEv)
    val tempNorm = ((raw.colorTempKelvin - 5600f) / 4000f).coerceIn(-2f, 2f)
    val tintNorm = (raw.tint / 150f).coerceIn(-2f, 2f)
    val wbR = (1f + 0.30f * tempNorm + 0.12f * tintNorm).coerceAtLeast(0.1f)
    val wbG = (1f - 0.04f * tempNorm - 0.22f * tintNorm).coerceAtLeast(0.1f)
    val wbB = (1f - 0.32f * tempNorm + 0.12f * tintNorm).coerceAtLeast(0.1f)

    val hasToneOrChroma = abs(raw.highlights) > EPS ||
        abs(raw.shadows) > EPS ||
        abs(raw.gain - 1f) > EPS ||
        abs(raw.lift) > EPS ||
        abs(raw.contrast - 1f) > EPS ||
        abs(raw.colorBoost) > EPS ||
        abs(raw.saturation - 50f) > EPS

    val hasPixelRawChange = abs(raw.exposureEv) > EPS ||
        raw.highlightRecovery ||
        abs(raw.colorTempKelvin - 5600f) > 1f ||
        abs(raw.tint) > EPS ||
        hasToneOrChroma

    if (hasPixelRawChange) {
        val satScale = (raw.saturation / 50f).coerceAtLeast(0f)
        val hasVibOrSat = abs(raw.colorBoost) > EPS || abs(raw.saturation - 50f) > EPS
        for (i in 0 until count) {
            var r = rBuf[i]
            var g = gBuf[i]
            var b = bBuf[i]
            if (raw.highlightRecovery) {
                val maxCh = maxOf(r, g, b)
                val minCh = minOf(r, g, b)
                if (maxCh > 0.92f && minCh < 0.90f) {
                    val avg = (r + g + b) / 3f
                    val recMix = smoothstep(0.92f, 1.0f, maxCh) * 0.65f
                    r = r * (1f - recMix) + avg * recMix
                    g = g * (1f - recMix) + avg * recMix
                    b = b * (1f - recMix) + avg * recMix
                }
            }
            r = r * evMult * wbR
            g = g * evMult * wbG
            b = b * evMult * wbB

            if (abs(raw.gain - 1f) > EPS || abs(raw.lift) > EPS) {
                r = r * raw.gain + raw.lift * (1f - r)
                g = g * raw.gain + raw.lift * (1f - g)
                b = b * raw.gain + raw.lift * (1f - b)
            }

            if (abs(raw.shadows) > EPS || abs(raw.highlights) > EPS) {
                val lum = (LUMA_R * r + LUMA_G * g + LUMA_B * b).coerceIn(0f, 1f)
                if (abs(raw.shadows) > EPS) {
                    val sw = (1f - lum) * (1f - lum)
                    val d = (raw.shadows / 100f) * 0.35f * sw
                    r += d; g += d; b += d
                }
                if (abs(raw.highlights) > EPS) {
                    val hw = lum * lum
                    val d = (raw.highlights / 100f) * 0.35f * hw
                    r += d; g += d; b += d
                }
            }

            if (abs(raw.contrast - 1f) > EPS) {
                r = 0.435f + (r - 0.435f) * raw.contrast
                g = 0.435f + (g - 0.435f) * raw.contrast
                b = 0.435f + (b - 0.435f) * raw.contrast
            }

            if (hasVibOrSat) {
                val y = LUMA_R * r + LUMA_G * g + LUMA_B * b
                val chroma = (maxOf(r, g, b) - minOf(r, g, b)).coerceIn(0f, 1f)
                val vibGain = if (abs(raw.colorBoost) > EPS) {
                    (1f + (raw.colorBoost / 100f) * (1f - 0.65f * chroma)).coerceAtLeast(0f)
                } else 1f
                val totalSat = (satScale * vibGain).coerceAtLeast(0f)
                r = y + (r - y) * totalSat
                g = y + (g - y) * totalSat
                b = y + (b - y) * totalSat
            }

            rBuf[i] = r
            gBuf[i] = g
            bBuf[i] = b
        }
    }

    // RAW Clarity (midtoneDetail: -100..100, 0 = unity)
    if (width >= 3 && height >= 3 && abs(raw.midtoneDetail) > EPS) {
        val lumArr = FloatArray(count) { i -> (LUMA_R * rBuf[i] + LUMA_G * gBuf[i] + LUMA_B * bBuf[i]).coerceIn(0f, 1f) }
        val blurLum = boxBlurSeparable(lumArr, width, height, 2)
        val mdStrength = (raw.midtoneDetail / 100f) * 0.85f
        for (i in 0 until count) {
            val lum = lumArr[i]
            val midWeight = 4f * lum * (1f - lum)
            val delta = mdStrength * midWeight * (lum - blurLum[i])
            rBuf[i] += delta
            gBuf[i] += delta
            bBuf[i] += delta
        }
    }

    if (width >= 3 && height >= 3 && (raw.noiseReductionLuma > EPS || raw.noiseReductionChroma > EPS)) {
        applySpatialNoiseReduction(rBuf, gBuf, bBuf, width, height, raw.noiseReductionLuma, raw.noiseReductionChroma)
    }

    // INVARIANT: Sharpness = 10.0f is UNITY (<10 softens, >10 sharpens)!
    if (width >= 3 && height >= 3 && abs(raw.sharpness - 10f) > EPS) {
        val br = boxBlurSeparable(rBuf, width, height, 1)
        val bg = boxBlurSeparable(gBuf, width, height, 1)
        val bb = boxBlurSeparable(bBuf, width, height, 1)
        if (raw.sharpness > 10f) {
            val amount = ((raw.sharpness - 10f) / 45f).coerceIn(0f, 2.5f)
            for (i in 0 until count) {
                rBuf[i] += amount * (rBuf[i] - br[i])
                gBuf[i] += amount * (gBuf[i] - bg[i])
                bBuf[i] += amount * (bBuf[i] - bb[i])
            }
        } else {
            val blurMix = ((10f - raw.sharpness) / 10f).coerceIn(0f, 1f)
            for (i in 0 until count) {
                rBuf[i] = rBuf[i] * (1f - blurMix) + br[i] * blurMix
                gBuf[i] = gBuf[i] * (1f - blurMix) + bg[i] * blurMix
                bBuf[i] = bBuf[i] * (1f - blurMix) + bb[i] * blurMix
            }
        }
    }
}

internal fun ColorGradingEngine.applyPhotoSourceLook(
    rBuf: FloatArray,
    gBuf: FloatArray,
    bBuf: FloatArray,
    count: Int,
    look: PhotoLookType,
    intensity: Float = 100f
) {
    val mix = (intensity / 100f).coerceIn(0f, 2f)
    if (mix <= EPS || look == PhotoLookType.DEFAULT) return
    for (i in 0 until count) {
        val origR = rBuf[i]
        val origG = gBuf[i]
        val origB = bBuf[i]
        var r = origR
        var g = origG
        var b = origB
        val lum = LUMA_R * r + LUMA_G * g + LUMA_B * b
        when (look) {
            PhotoLookType.DEFAULT -> Unit
            PhotoLookType.BW -> {
                val mono = 0.25f * r + 0.65f * g + 0.10f * b
                val c = 0.435f + (mono - 0.435f) * 1.15f
                r = c; g = c; b = c
            }
            PhotoLookType.BRIGHT -> {
                r = (r.coerceAtLeast(0f) * 1.14f).pow(0.92f)
                g = (g.coerceAtLeast(0f) * 1.14f).pow(0.92f)
                b = (b.coerceAtLeast(0f) * 1.14f).pow(0.92f)
            }
            PhotoLookType.COOL -> {
                r *= 0.92f; g *= 0.99f; b *= 1.12f
            }
            PhotoLookType.DRAMATIC -> {
                val desat = 0.68f
                r = 0.435f + ((lum + (r - lum) * desat) - 0.435f) * 1.32f
                g = 0.435f + ((lum + (g - lum) * desat) - 0.435f) * 1.32f
                b = 0.435f + ((lum + (b - lum) * desat) - 0.435f) * 1.32f
            }
            PhotoLookType.GOLD -> {
                r = r * 1.12f + 0.02f * lum
                g = g * 1.04f + 0.01f * lum
                b *= 0.86f
            }
            PhotoLookType.NATURAL -> {
                val sat = 1.08f
                r = lum + (r - lum) * sat
                g = lum + (g - lum) * sat
                b = lum + (b - lum) * sat
            }
            PhotoLookType.RICH_CONTRAST -> {
                r = 0.435f + (r - 0.435f) * 1.24f
                g = 0.435f + (g - 0.435f) * 1.24f
                b = 0.435f + (b - 0.435f) * 1.24f
            }
            PhotoLookType.ROSE -> {
                r *= 1.09f; g *= 0.95f; b *= 1.04f
            }
            PhotoLookType.VIBRANT -> {
                val chroma = (maxOf(r, g, b) - minOf(r, g, b)).coerceIn(0f, 1f)
                val sat = 1f + 0.42f * (1f - 0.5f * chroma)
                r = lum + (r - lum) * sat
                g = lum + (g - lum) * sat
                b = lum + (b - lum) * sat
            }
            PhotoLookType.WARM -> {
                r *= 1.10f; g *= 1.02f; b *= 0.90f
            }
        }
        rBuf[i] = origR + (r - origR) * mix
        gBuf[i] = origG + (g - origG) * mix
        bBuf[i] = origB + (b - origB) * mix
    }
}

internal fun ColorGradingEngine.applyAutoBalance(rBuf: FloatArray, gBuf: FloatArray, bBuf: FloatArray, count: Int) {
    if (count <= 0) return
    var sumR = 0.0; var sumG = 0.0; var sumB = 0.0
    for (i in 0 until count) {
        sumR += rBuf[i].coerceIn(0f, 1f)
        sumG += gBuf[i].coerceIn(0f, 1f)
        sumB += bBuf[i].coerceIn(0f, 1f)
    }
    val avgR = (sumR / count).toFloat().coerceAtLeast(0.05f)
    val avgG = (sumG / count).toFloat().coerceAtLeast(0.05f)
    val avgB = (sumB / count).toFloat().coerceAtLeast(0.05f)
    val gray = (avgR + avgG + avgB) / 3f
    val kR = (1f + 0.5f * (gray / avgR - 1f)).coerceIn(0.65f, 1.45f)
    val kG = (1f + 0.5f * (gray / avgG - 1f)).coerceIn(0.65f, 1.45f)
    val kB = (1f + 0.5f * (gray / avgB - 1f)).coerceIn(0.65f, 1.45f)
    for (i in 0 until count) {
        rBuf[i] *= kR
        gBuf[i] *= kG
        bBuf[i] *= kB
    }
}

internal fun ColorGradingEngine.applyPhotoEffect(
    rBuf: FloatArray,
    gBuf: FloatArray,
    bBuf: FloatArray,
    width: Int,
    height: Int,
    count: Int,
    fx: AppliedEffectInstance
) {
    val blend = (fx.parameters["blend"] ?: 1f).coerceIn(0f, 1f)
    if (blend <= EPS) return
    val strength = (fx.parameters["strength"] ?: fx.parameters["amount"] ?: 0.5f).coerceIn(0f, 1f)
    val radiusParam = fx.parameters["radius"]
    val idLower = fx.effectId.lowercase()
    when {
        "vignette" in idLower -> {
            val effStr = strength * blend
            val innerEdge = (radiusParam ?: 0.25f).coerceIn(0.05f, 0.75f)
            for (y in 0 until height) {
                val ny = (y + 0.5f) / height - 0.5f
                for (x in 0 until width) {
                    val nx = (x + 0.5f) / width - 0.5f
                    val d = hypot(nx * 1.4f, ny * 1.4f)
                    val v = (1f - effStr * smoothstep(innerEdge, 0.95f, d)).coerceIn(0f, 1f)
                    val idx = y * width + x
                    rBuf[idx] *= v; gBuf[idx] *= v; bBuf[idx] *= v
                }
            }
        }
        "cine_focus" in idLower || "cinefocus" in idLower || "blur" in idLower -> {
            if (width >= 3 && height >= 3) {
                val rawStr = fx.parameters["strength"] ?: fx.parameters["amount"] ?: 0.5f
                val rad = when {
                    rawStr > 1f -> safeRoundToInt(rawStr, 4).coerceIn(1, 16)
                    radiusParam != null && radiusParam > 1f -> safeRoundToInt(radiusParam, 4).coerceIn(1, 16)
                    else -> safeRoundToInt(
                        1f + strength * 8f + (radiusParam ?: 0.35f).coerceIn(0f, 1f) * 4f,
                        4
                    ).coerceIn(1, 16)
                }
                val br = boxBlurSeparable(rBuf, width, height, rad)
                val bg = boxBlurSeparable(gBuf, width, height, rad)
                val bb = boxBlurSeparable(bBuf, width, height, rad)
                val focusX = fx.parameters["focusX"] ?: 0.5f
                val focusY = fx.parameters["focusY"] ?: 0.5f
                val isCineFocus = "cine_focus" in idLower || "cinefocus" in idLower
                for (y in 0 until height) {
                    val ny = (y + 0.5f) / height
                    for (x in 0 until width) {
                        val nx = (x + 0.5f) / width
                        val idx = y * width + x
                        val coc = if (isCineFocus) {
                            smoothstep(0.10f, 0.52f, hypot(nx - focusX, ny - focusY)) * blend
                        } else {
                            (0.25f + 0.75f * strength) * blend
                        }
                        rBuf[idx] = rBuf[idx] * (1f - coc) + br[idx] * coc
                        gBuf[idx] = gBuf[idx] * (1f - coc) + bg[idx] * coc
                        bBuf[idx] = bBuf[idx] * (1f - coc) + bb[idx] * coc
                    }
                }
            }
        }
        "grain" in idLower -> {
            val grainAmp = (0.02f + strength * 0.16f) * blend
            for (i in 0 until count) {
                val h1 = (((i * 1103515245 + 12345) ushr 16) and 0x7FFF) / 16383.5f - 1f
                val h2 = (((i * 1664525 + 1013904223) ushr 16) and 0x7FFF) / 16383.5f - 1f
                val lum = (LUMA_R * rBuf[i] + LUMA_G * gBuf[i] + LUMA_B * bBuf[i]).coerceIn(0f, 1f)
                val filmicMask = (0.25f + 3.2f * lum * (1f - 0.65f * lum)).coerceIn(0.15f, 1.2f)
                val gLuma = h1 * grainAmp * filmicMask
                val gChroma = h2 * grainAmp * 0.22f * filmicMask
                rBuf[i] += gLuma + gChroma
                gBuf[i] += gLuma - gChroma * 0.5f
                bBuf[i] += gLuma - gChroma * 0.5f
            }
        }
        "sharpen" in idLower -> {
            if (width >= 3 && height >= 3) {
                val rad = if (radiusParam != null) {
                    safeRoundToInt(1f + radiusParam.coerceIn(0f, 1f) * 3f, 2).coerceIn(1, 5)
                } else 2
                val br = boxBlurSeparable(rBuf, width, height, rad)
                val bg = boxBlurSeparable(gBuf, width, height, rad)
                val bb = boxBlurSeparable(bBuf, width, height, rad)
                val amt = (0.45f + strength * 2.15f) * blend
                for (i in 0 until count) {
                    rBuf[i] += (rBuf[i] - br[i]) * amt
                    gBuf[i] += (gBuf[i] - bg[i]) * amt
                    bBuf[i] += (bBuf[i] - bb[i]) * amt
                }
            }
        }
        "contrast_pop" in idLower -> {
            val cGain = 1f + strength * 0.65f * blend
            val clarityLum = if (width >= 3 && height >= 3) {
                val lumIn = FloatArray(count) { i -> LUMA_R * rBuf[i] + LUMA_G * gBuf[i] + LUMA_B * bBuf[i] }
                val blurLum = boxBlurSeparable(lumIn, width, height, 2)
                FloatArray(count) { i -> (lumIn[i] - blurLum[i]) * (0.40f + strength * 0.80f) * blend }
            } else null
            for (i in 0 until count) {
                val cl = clarityLum?.get(i) ?: 0f
                rBuf[i] = 0.45f + (rBuf[i] + cl - 0.45f) * cGain
                gBuf[i] = 0.45f + (gBuf[i] + cl - 0.45f) * cGain
                bBuf[i] = 0.45f + (bBuf[i] + cl - 0.45f) * cGain
            }
        }
        "dehaze" in idLower -> {
            val rawAmt = (fx.parameters["strength"] ?: fx.parameters["amount"] ?: 0.5f).coerceIn(-1f, 1f) * blend
            for (i in 0 until count) {
                val minC = minOf(rBuf[i], gBuf[i], bBuf[i]).coerceIn(0f, 0.85f)
                val haze = minC * rawAmt * 0.58f
                val scale = (1f / (1f - haze.coerceIn(-0.5f, 0.68f))).coerceIn(0.4f, 2.6f)
                val r = (rBuf[i] - haze) * scale
                val g = (gBuf[i] - haze) * scale
                val b = (bBuf[i] - haze) * scale
                val cRec = 1f + abs(rawAmt) * 0.16f
                rBuf[i] = 0.45f + (r - 0.45f) * cRec
                gBuf[i] = 0.45f + (g - 0.45f) * cRec
                bBuf[i] = 0.45f + (b - 0.45f) * cRec
            }
        }
        "colored_border" in idLower || "border" in idLower -> {
            val borderFrac = (0.03f + 0.11f * (radiusParam ?: strength).coerceIn(0f, 1f)).coerceIn(0.02f, 0.25f)
            val borderPx = max(1, (min(width, height) * borderFrac).roundToInt())
            val brCol = (fx.parameters["borderR"] ?: 0.96f).coerceIn(0f, 1f)
            val bgCol = (fx.parameters["borderG"] ?: 0.95f).coerceIn(0f, 1f)
            val bbCol = (fx.parameters["borderB"] ?: 0.91f).coerceIn(0f, 1f)
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) {
                    if (x < borderPx || x >= width - borderPx || y < borderPx || y >= height - borderPx) {
                        val idx = row + x
                        rBuf[idx] = rBuf[idx] * (1f - blend) + brCol * blend
                        gBuf[idx] = gBuf[idx] * (1f - blend) + bgCol * blend
                        bBuf[idx] = bBuf[idx] * (1f - blend) + bbCol * blend
                    }
                }
            }
        }
        "comic_book" in idLower || "comic" in idLower -> {
            val lumIn = FloatArray(count) { i ->
                (LUMA_R * rBuf[i] + LUMA_G * gBuf[i] + LUMA_B * bBuf[i]).coerceIn(0f, 1f)
            }
            val levels = (7f - strength * 3.5f).coerceIn(3f, 7f)
            val satBoost = 1f + 0.45f * strength
            for (y in 0 until height) {
                val ym1 = max(0, y - 1); val yp1 = min(height - 1, y + 1)
                val row = y * width
                for (x in 0 until width) {
                    val xm1 = max(0, x - 1); val xp1 = min(width - 1, x + 1)
                    val idx = row + x
                    val edgeInk = if (width >= 3 && height >= 3) {
                        val tl = lumIn[ym1 * width + xm1]; val tc = lumIn[ym1 * width + x]; val tr = lumIn[ym1 * width + xp1]
                        val ml = lumIn[row + xm1]; val mr = lumIn[row + xp1]
                        val bl = lumIn[yp1 * width + xm1]; val bc = lumIn[yp1 * width + x]; val br = lumIn[yp1 * width + xp1]
                        val gx = (tr + 2f * mr + br) - (tl + 2f * ml + bl)
                        val gy = (bl + 2f * bc + br) - (tl + 2f * tc + tr)
                        smoothstep(0.05f, 0.24f, hypot(gx, gy) * (0.85f + strength))
                    } else 0f
                    val lum = lumIn[idx]
                    val rSat = (lum + (rBuf[idx] - lum) * satBoost).coerceIn(0f, 1f)
                    val gSat = (lum + (gBuf[idx] - lum) * satBoost).coerceIn(0f, 1f)
                    val bSat = (lum + (bBuf[idx] - lum) * satBoost).coerceIn(0f, 1f)
                    val inkMult = 1f - edgeInk * 0.92f
                    val cr = ((rSat * levels).roundToInt() / levels) * inkMult
                    val cg = ((gSat * levels).roundToInt() / levels) * inkMult
                    val cb = ((bSat * levels).roundToInt() / levels) * inkMult
                    rBuf[idx] = rBuf[idx] * (1f - blend) + cr * blend
                    gBuf[idx] = gBuf[idx] * (1f - blend) + cg * blend
                    bBuf[idx] = bBuf[idx] * (1f - blend) + cb * blend
                }
            }
        }
        "film" in idLower || "halation" in idLower || "glow" in idLower -> {
            if (width >= 3 && height >= 3) {
                val thresh = (fx.parameters["threshold"] ?: 0.55f).coerceIn(0.1f, 0.95f)
                val rad = if (radiusParam != null) {
                    safeRoundToInt(2f + radiusParam.coerceIn(0f, 1f) * 5f, 4).coerceIn(1, 10)
                } else 4
                val hiLum = FloatArray(count) { i ->
                    max(0f, LUMA_R * rBuf[i] + LUMA_G * gBuf[i] + LUMA_B * bBuf[i] - thresh)
                }
                val blurHi = boxBlurSeparable(hiLum, width, height, rad)
                val amt = (0.20f + strength * 0.95f) * blend
                val isGlow = "glow" in idLower
                for (i in 0 until count) {
                    val h = blurHi[i] * amt
                    if (isGlow) {
                        rBuf[i] += h
                        gBuf[i] += h
                        bBuf[i] += h
                    } else {
                        rBuf[i] += h * 1.25f
                        gBuf[i] += h * 0.45f
                        bBuf[i] += h * 0.15f
                    }
                }
            }
        }
    }
}

internal fun ColorGradingEngine.applyPhotoTransformAndCrop(
    rBuf: FloatArray,
    gBuf: FloatArray,
    bBuf: FloatArray,
    width: Int,
    height: Int,
    count: Int,
    transform: PhotoSourceTransform,
    cropping: PhotoSourceCropping
): Array<FloatArray> {
    val hasTransform = transform.enabled && (
        abs(transform.zoomX - 1f) > EPS ||
            abs(transform.zoomY - 1f) > EPS ||
            abs(transform.panX) > EPS ||
            abs(transform.tiltY) > EPS ||
            abs(transform.rotationAngle) > EPS ||
            abs(transform.anchorX) > EPS ||
            abs(transform.anchorY) > EPS ||
            abs(transform.pitch) > EPS ||
            abs(transform.yaw) > EPS ||
            transform.flipH ||
            transform.flipV ||
            transform.orientation != PhotoImageOrientation.DEG_0
        )
    val hasCrop = cropping.enabled && (
        cropping.ratio != PhotoCropRatio.AS_SHOT && cropping.ratio != PhotoCropRatio.CUSTOM ||
            cropping.cropLeft > EPS ||
            cropping.cropRight > EPS ||
            cropping.cropTop > EPS ||
            cropping.cropBottom > EPS ||
            cropping.cropSoftness > EPS
        )

    if (!hasTransform && !hasCrop) {
        return arrayOf(rBuf, gBuf, bBuf)
    }

    var curR = rBuf
    var curG = gBuf
    var curB = bBuf

    if (hasTransform) {
        val outR = FloatArray(count)
        val outG = FloatArray(count)
        val outB = FloatArray(count)
        val zx = transform.zoomX.coerceAtLeast(0.05f)
        val zy = (if (transform.zoomGang) transform.zoomX else transform.zoomY).coerceAtLeast(0.05f)
        val totalAngle = transform.rotationAngle + transform.orientation.degrees.toFloat()
        val rad = (-totalAngle * PI.toFloat()) / 180f
        val cosA = cos(rad)
        val sinA = sin(rad)
        // Keep PhotoPageScreen's normalized [-1..1] panX/tiltY/anchorX/anchorY conversion directly here
        val panPx = if (abs(transform.panX) <= 2f) transform.panX * width * 0.5f else transform.panX * (width / 1920f)
        val tiltPx = if (abs(transform.tiltY) <= 2f) -transform.tiltY * height * 0.5f else -transform.tiltY * (height / 1080f)
        val ancOffX = if (abs(transform.anchorX) <= 2f) transform.anchorX * width * 0.5f else transform.anchorX * (width / 1920f)
        val ancOffY = if (abs(transform.anchorY) <= 2f) -transform.anchorY * height * 0.5f else -transform.anchorY * (height / 1080f)
        val pivotX = width * 0.5f + ancOffX
        val pivotY = height * 0.5f + ancOffY
        val halfW = (width * 0.5f).coerceAtLeast(1f)
        val halfH = (height * 0.5f).coerceAtLeast(1f)
        val pitchFactor = (transform.pitch / 100f).coerceIn(-0.85f, 0.85f)
        val yawFactor = (transform.yaw / 100f).coerceIn(-0.85f, 0.85f)

        for (y in 0 until height) {
            val dy = (y + 0.5f) - pivotY - tiltPx
            val normY = dy / halfH
            val row = y * width
            for (x in 0 until width) {
                val dx = (x + 0.5f) - pivotX - panPx
                val normX = dx / halfW
                val persp = (1f + pitchFactor * normY - yawFactor * normX).coerceAtLeast(0.15f)
                var rx = (dx * cosA - dy * sinA) / (zx * persp)
                var ry = (dx * sinA + dy * cosA) / (zy * persp)
                if (transform.flipH) rx = -rx
                if (transform.flipV) ry = -ry
                val sx = pivotX + rx - 0.5f
                val sy = pivotY + ry - 0.5f
                val idx = row + x
                if (sx >= -0.5f && sx <= width - 0.5f && sy >= -0.5f && sy <= height - 0.5f) {
                    outR[idx] = sampleBilinear(curR, width, height, sx, sy)
                    outG[idx] = sampleBilinear(curG, width, height, sx, sy)
                    outB[idx] = sampleBilinear(curB, width, height, sx, sy)
                }
            }
        }
        curR = outR; curG = outG; curB = outB
    }

    if (hasCrop) {
        var leftNorm = (if (cropping.cropLeft >= 1f) cropping.cropLeft / 1920f else cropping.cropLeft).coerceIn(0f, 0.95f)
        var rightNorm = (if (cropping.cropRight >= 1f) cropping.cropRight / 1920f else cropping.cropRight).coerceIn(0f, 0.95f)
        var topNorm = (if (cropping.cropTop >= 1f) cropping.cropTop / 1080f else cropping.cropTop).coerceIn(0f, 0.95f)
        var botNorm = (if (cropping.cropBottom >= 1f) cropping.cropBottom / 1080f else cropping.cropBottom).coerceIn(0f, 0.95f)

        val targetAspect = cropping.ratio.aspectWidthToHeight
        if (targetAspect != null && targetAspect > 0f) {
            val curAspect = width.toFloat() / height.toFloat()
            if (curAspect > targetAspect) {
                val keepW = targetAspect / curAspect
                val trim = (1f - keepW) * 0.5f
                leftNorm = max(leftNorm, trim)
                rightNorm = max(rightNorm, trim)
            } else if (curAspect < targetAspect) {
                val keepH = curAspect / targetAspect
                val trim = (1f - keepH) * 0.5f
                topNorm = max(topNorm, trim)
                botNorm = max(botNorm, trim)
            }
        }

        val xMin = (leftNorm * width).toInt().coerceIn(0, width)
        val xMax = ((1f - rightNorm) * width).toInt().coerceIn(xMin, width)
        val yMin = (topNorm * height).toInt().coerceIn(0, height)
        val yMax = ((1f - botNorm) * height).toInt().coerceIn(yMin, height)
        val softPx = (cropping.cropSoftness / 100f).coerceIn(0f, 1f) * (min(width, height) * 0.25f)

        val outR = curR.copyOf()
        val outG = curG.copyOf()
        val outB = curB.copyOf()
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                if (x < xMin || x >= xMax || y < yMin || y >= yMax) {
                    outR[idx] = 0f; outG[idx] = 0f; outB[idx] = 0f
                } else if (softPx > 0.5f) {
                    val dL = (x + 0.5f) - xMin
                    val dR = xMax - (x + 0.5f)
                    val dT = (y + 0.5f) - yMin
                    val dB = yMax - (y + 0.5f)
                    val minEdgeDist = min(min(dL, dR), min(dT, dB))
                    if (minEdgeDist < softPx) {
                        val w = smoothstep(0f, softPx, minEdgeDist)
                        outR[idx] *= w
                        outG[idx] *= w
                        outB[idx] *= w
                    }
                }
            }
        }
        curR = outR; curG = outG; curB = outB
    }

    return arrayOf(curR, curG, curB)
}
