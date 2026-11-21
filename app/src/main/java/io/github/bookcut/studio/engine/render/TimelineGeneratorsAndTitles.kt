/**
 * Broadcast test pattern & procedural background generators (`EBU`, `SMPTE RP 219`, `HDR BT.2111`
 * color bars, `YCbCr` ramp, calibration window patch, noise gradient) and resolution-independent
 * Android `Canvas` + pure-Kotlin fallback multi-layer Title rasterizers.
 *
 * Generator & Typography Pipeline:
 * - Broadcast Reference Signals: Synthesizes mathematically accurate standard/HDR color bars and ramps
 *   for video scope calibration and leader slates.
 * - Static Title LRU Cache: Caches tightly cropped premultiplied/straight ARGB bounding boxes keyed by
 *   `(width, height, generatorType, clipName, TimelineClipProperties)` to bypass redundant text layout during playback.
 * - Dual Rasterizer Backend: Uses anti-aliased Android `Canvas`/`Paint` typography (`Basic Title`,
 *   `Lower Third`, `Scroll`, background pills, strokes, drop shadows) with a deterministic pure-Kotlin
 *   headless rasterizer fallback when `Canvas` metrics return zero in unit-test JVMs.
 *
 * 日本語概要 (放送用テストパターン生成・解像度非依存タイトルラスタライザ):
 * - EBU / SMPTE RP 219 / HDR BT.2111 カラーバー、YCbCr ランプ、キャリブレーションウィンドウ、ノイズグラデーション等の
 *   放送基準テストパターンおよびプロシージャル背景ジェネレータを実装します。
 * - 静止タイトルの描画結果を描画領域バウンディングボックス単位で LRU キャッシュし、再生中の不要な再ラスタライズを回避します。
 * - Android `Canvas`/`Paint` による高品質アンチエイリアス文字組版 (縁取り・ドロップシャドウ・背景ピル・ローワーサード・エンドロール)
 *   に加え、ヘッドレス単体テスト環境でも同一レイアウトを描画できる純粋 Kotlin フォールバックラスタライザを備えています。
 */
package io.github.bookcut.studio.engine.render

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor.StaticTitleCacheEntry
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor.StaticTitleCacheKey
import java.util.Locale
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// =========================================================================
// NATIVE GENERATORS, ANIMATED SCROLL TITLE & RICH TITLES / テストパターン生成＆リッチタイトル描画
// =========================================================================

/**
 * Dispatches procedural generators (`Solid Color`, `100%` / `EBU` / `SMPTE` / `HDR` Color Bars, `YCbCr` Ramp,
 * Calibration Patch, Four-Color / Linear Gradient, Noise) and rich/multi-layer Titles (`Basic Title`,
 * `Lower Third`, `Scroll`, `Text+`), consulting `staticTitleLruCache` for static titles.
 *
 * 日本語: 各種ジェネレータ (単色、カラーバー各種、YCbCrランプ、グラデーション、ノイズ) およびタイトル (`Basic Title`,
 * `Lower Third`, `Scroll` 等) のピクセル生成をディスパッチし、静止タイトルには `staticTitleLruCache` を活用します。
 */
internal fun TimelineFrameCompositor.generateGeneratorOrTitlePixels(
    clip: TimelineClip,
    w: Int,
    h: Int,
    localFrame: Long
): IntArray {
    val gen = clip.generatorType ?: "Title"
    if (gen.equals("Text+", ignoreCase = true) &&
        !isFusionPassthrough(clip.fusionComposition, localFrame) &&
        clip.fusionComposition.nodes.any { it.type == FusionNodeType.TEXT_PLUS }
    ) {
        return IntArray(w * h)
    }
    if (isNodeCompositionGenerator(gen)) {
        return IntArray(w * h)
    }
    return when (gen) {
        "EBU Color Bar" -> renderEbuColorBars(w, h)
        "SMPTE Color Bar" -> renderSmpteRp219ColorBars(w, h)
        "HDR BT.2111 Color Bar" -> renderHdrBt2111ColorBars(w, h)
        "100 mV Steps", "10 Step" -> {
            val steps = if (gen == "100 mV Steps") 11 else 10
            val out = IntArray(w * h)
            for (x in 0 until w) {
                val idx = ((x * steps) / w.coerceAtLeast(1)).coerceIn(0, steps - 1)
                val v = (idx * 255 / (steps - 1).coerceAtLeast(1)).coerceIn(0, 255)
                val col = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                for (y in 0 until h) out[y * w + x] = col
            }
            out
        }
        "Grey Scale" -> {
            val out = IntArray(w * h)
            for (x in 0 until w) {
                val v = (x * 255 / (w - 1).coerceAtLeast(1)).coerceIn(0, 255)
                val col = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                for (y in 0 until h) out[y * w + x] = col
            }
            out
        }
        "YCbCr Ramp" -> renderYCbCrRamp(w, h)
        "Window" -> renderCalibrationWindowPatch(clip, w, h)
        "Solid Color" -> {
            val chosenHex = when {
                clip.properties.textColorHex != 0xFFFFFFFFL -> clip.properties.textColorHex
                clip.properties.generatorPrimaryColorHex != 0xFF2858A8L -> clip.properties.generatorPrimaryColorHex
                else -> clip.properties.textColorHex
            }
            val argb = (chosenHex.toInt() and 0x00FFFFFF) or (0xFF shl 24)
            IntArray(w * h) { argb }
        }
        "Four Color Gradient" -> {
            val c1 = clip.properties.generatorPrimaryColorHex.toInt()
            val c2 = clip.properties.generatorSecondaryColorHex.toInt()
            val rTL = if (clip.properties.generatorPrimaryColorHex != 0xFF2858A8L) ((c1 ushr 16) and 0xFF).toFloat() else 230f
            val gTL = if (clip.properties.generatorPrimaryColorHex != 0xFF2858A8L) ((c1 ushr 8) and 0xFF).toFloat() else 75f
            val bTL = if (clip.properties.generatorPrimaryColorHex != 0xFF2858A8L) (c1 and 0xFF).toFloat() else 95f

            val rBR = if (clip.properties.generatorSecondaryColorHex != 0xFFE86A33L) ((c2 ushr 16) and 0xFF).toFloat() else 45f
            val gBR = if (clip.properties.generatorSecondaryColorHex != 0xFFE86A33L) ((c2 ushr 8) and 0xFF).toFloat() else 80f
            val bBR = if (clip.properties.generatorSecondaryColorHex != 0xFFE86A33L) (c2 and 0xFF).toFloat() else 220f

            val out = IntArray(w * h)
            for (y in 0 until h) {
                val fy = y.toFloat() / h.coerceAtLeast(1).toFloat()
                for (x in 0 until w) {
                    val fx = x.toFloat() / w.coerceAtLeast(1).toFloat()
                    val r = ((1f - fx) * (1f - fy) * rTL + fx * (1f - fy) * 55f + (1f - fx) * fy * 240f + fx * fy * rBR)
                        .roundToInt().coerceIn(0, 255)
                    val g = ((1f - fx) * (1f - fy) * gTL + fx * (1f - fy) * 185f + (1f - fx) * fy * 195f + fx * fy * gBR)
                        .roundToInt().coerceIn(0, 255)
                    val b = ((1f - fx) * (1f - fy) * bTL + fx * (1f - fy) * 235f + (1f - fx) * fy * 50f + fx * fy * bBR)
                        .roundToInt().coerceIn(0, 255)
                    out[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            out
        }
        "Noise Gradient" -> renderNoiseGradient(clip, w, h, localFrame)
        else -> renderResolutionIndependentTitlePixels(clip, gen, w, h, localFrame)
    }
}

internal fun TimelineFrameCompositor.renderEbuColorBars(w: Int, h: Int): IntArray {
    // EBU 100/0/75/0: 100% White, then 75% Yellow, Cyan, Green, Magenta, Red, Blue, Black
    val bars = intArrayOf(
        0xFFFFFFFF.toInt(),
        0xFFBFBF00.toInt(),
        0xFF00BFBF.toInt(),
        0xFF00BF00.toInt(),
        0xFFBF00BF.toInt(),
        0xFFBF0000.toInt(),
        0xFF0000BF.toInt(),
        0xFF000000.toInt()
    )
    val out = IntArray(w * h)
    for (x in 0 until w) {
        val col = bars[((x * 8) / w.coerceAtLeast(1)).coerceIn(0, 7)]
        for (y in 0 until h) out[y * w + x] = col
    }
    return out
}

internal fun TimelineFrameCompositor.renderSmpteRp219ColorBars(w: Int, h: Int): IntArray {
    val topBars = intArrayOf(
        0xFFBFBFBF.toInt(), // 75% White
        0xFFBFBF00.toInt(), // 75% Yellow
        0xFF00BFBF.toInt(), // 75% Cyan
        0xFF00BF00.toInt(), // 75% Green
        0xFFBF00BF.toInt(), // 75% Magenta
        0xFFBF0000.toInt(), // 75% Red
        0xFF0000BF.toInt()  // 75% Blue
    )
    val midBars = intArrayOf(
        0xFF0000BF.toInt(),
        0xFF101010.toInt(),
        0xFFBF00BF.toInt(),
        0xFF101010.toInt(),
        0xFF00BFBF.toInt(),
        0xFF101010.toInt(),
        0xFFBFBFBF.toInt()
    )
    val out = IntArray(w * h)
    val yMid = (h * 0.67f).roundToInt().coerceIn(0, h)
    val yBot = (h * 0.75f).roundToInt().coerceIn(yMid, h)

    for (y in 0 until yMid) {
        val row = y * w
        for (x in 0 until w) {
            out[row + x] = topBars[((x * 7) / w.coerceAtLeast(1)).coerceIn(0, 6)]
        }
    }
    for (y in yMid until yBot) {
        val row = y * w
        for (x in 0 until w) {
            out[row + x] = midBars[((x * 7) / w.coerceAtLeast(1)).coerceIn(0, 6)]
        }
    }
    for (y in yBot until h) {
        val row = y * w
        for (x in 0 until w) {
            val u = x.toFloat() / w.coerceAtLeast(1).toFloat()
            out[row + x] = when {
                u < 1f / 6f -> 0xFF00214C.toInt()     // -I
                u < 2f / 6f -> 0xFFFFFFFF.toInt()     // 100% White
                u < 3f / 6f -> 0xFF32006A.toInt()     // +Q
                u < 5f / 7f -> 0xFF101010.toInt()     // Black reference
                u < 5f / 7f + 1f / 21f -> 0xFF070707.toInt() // PLUGE -4%
                u < 5f / 7f + 2f / 21f -> 0xFF101010.toInt() // PLUGE 0%
                u < 6f / 7f -> 0xFF1A1A1A.toInt()            // PLUGE +4%
                else -> 0xFF101010.toInt()
            }
        }
    }
    return out
}

internal fun TimelineFrameCompositor.renderHdrBt2111ColorBars(w: Int, h: Int): IntArray {
    val hdrTop = intArrayOf(
        0xFFFFFFFF.toInt(), // 1000 nit peak white ref
        0xFFD8D800.toInt(),
        0xFF00D8D8.toInt(),
        0xFF00D800.toInt(),
        0xFFD800D8.toInt(),
        0xFFD80000.toInt(),
        0xFF0000D8.toInt()
    )
    val sdr75 = intArrayOf(
        0xFF949494.toInt(), // 203 nit HLG/PQ diffuse white ref
        0xFF949400.toInt(),
        0xFF009494.toInt(),
        0xFF009400.toInt(),
        0xFF940094.toInt(),
        0xFF940000.toInt(),
        0xFF000094.toInt()
    )
    val out = IntArray(w * h)
    val y1 = (h * 0.50f).roundToInt().coerceIn(0, h)
    val y2 = (h * 0.72f).roundToInt().coerceIn(y1, h)
    for (y in 0 until y1) {
        val row = y * w
        for (x in 0 until w) {
            out[row + x] = hdrTop[((x * 7) / w.coerceAtLeast(1)).coerceIn(0, 6)]
        }
    }
    for (y in y1 until y2) {
        val row = y * w
        for (x in 0 until w) {
            out[row + x] = sdr75[((x * 7) / w.coerceAtLeast(1)).coerceIn(0, 6)]
        }
    }
    for (y in y2 until h) {
        val row = y * w
        for (x in 0 until w) {
            val step = ((x * 12) / w.coerceAtLeast(1)).coerceIn(0, 11)
            val v = (step * 255 / 11).coerceIn(0, 255)
            out[row + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
    return out
}

internal fun TimelineFrameCompositor.renderYCbCrRamp(w: Int, h: Int): IntArray {
    val out = IntArray(w * h)
    val midY = h / 2
    for (y in 0 until h) {
        val row = y * w
        for (x in 0 until w) {
            val fx = x.toFloat() / (w - 1).coerceAtLeast(1).toFloat()
            if (y < midY) {
                val v = (fx * 255f).roundToInt().coerceIn(0, 255)
                out[row + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            } else {
                val luma = 0.5f
                val cb = if (fx < 0.5f) (fx * 2f - 0.5f) else 0f
                val cr = if (fx >= 0.5f) ((fx - 0.5f) * 2f - 0.5f) else 0f
                val r = ((luma + 1.5748f * cr) * 255f).roundToInt().coerceIn(0, 255)
                val g = ((luma - 0.1873f * cb - 0.4681f * cr) * 255f).roundToInt().coerceIn(0, 255)
                val b = ((luma + 1.8556f * cb) * 255f).roundToInt().coerceIn(0, 255)
                out[row + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
    return out
}

internal fun TimelineFrameCompositor.renderCalibrationWindowPatch(clip: TimelineClip, w: Int, h: Int): IntArray {
    val out = IntArray(w * h) { 0xFF000000.toInt() }
    // 18% area calibration window (~42.4% width x 42.4% height)
    val sideScale = 0.424f
    val x0 = ((w * (1f - sideScale) * 0.5f)).roundToInt().coerceIn(0, w - 1)
    val x1 = ((w * (1f + sideScale) * 0.5f)).roundToInt().coerceIn(x0, w)
    val y0 = ((h * (1f - sideScale) * 0.5f)).roundToInt().coerceIn(0, h - 1)
    val y1 = ((h * (1f + sideScale) * 0.5f)).roundToInt().coerceIn(y0, h)
    val patchColor = if (clip.properties.generatorPrimaryColorHex != 0xFF2858A8L) {
        (0xFF shl 24) or (clip.properties.generatorPrimaryColorHex.toInt() and 0x00FFFFFF)
    } else {
        0xFFE0E0E0.toInt()
    }
    for (y in y0 until y1) {
        val row = y * w
        for (x in x0 until x1) {
            out[row + x] = patchColor
        }
    }
    return out
}

internal fun TimelineFrameCompositor.renderNoiseGradient(clip: TimelineClip, w: Int, h: Int, localFrame: Long): IntArray {
    val out = IntArray(w * h)
    val c1 = clip.properties.generatorPrimaryColorHex.toInt()
    val c2 = clip.properties.generatorSecondaryColorHex.toInt()
    val phase = localFrame * 0.04f
    for (y in 0 until h) {
        val fy = y.toFloat() / h.coerceAtLeast(1).toFloat()
        val row = y * w
        for (x in 0 until w) {
            val fx = x.toFloat() / w.coerceAtLeast(1).toFloat()
            val n1 = sin((fx * 6.2f + phase).toDouble()) * cos((fy * 5.4f - phase * 0.6f).toDouble())
            val n2 = sin(((fx + fy) * 11.5f + phase * 1.1f).toDouble()) * 0.35
            val t = ((n1 + n2 + 1.35) / 2.70).toFloat().coerceIn(0f, 1f)
            out[row + x] = lerpArgb((0xFF shl 24) or (c1 and 0x00FFFFFF), (0xFF shl 24) or (c2 and 0x00FFFFFF), t)
        }
    }
    return out
}

internal fun TimelineFrameCompositor.resolveTypefaceStyle(fontWeight: String, fontItalic: Boolean): Int {
    val isBold = fontWeight.contains("bold", ignoreCase = true) || fontWeight.contains("black", ignoreCase = true)
    return when {
        isBold && fontItalic -> Typeface.BOLD_ITALIC
        isBold -> Typeface.BOLD
        fontItalic -> Typeface.ITALIC
        else -> Typeface.NORMAL
    }
}

/**
 * Rasterizes resolution-independent typography (`Basic Title`, `Lower Third`, `Scroll` crawl, background
 * rounded pills, outline strokes, and drop shadows) onto an `ARGB_8888` [Bitmap] via Android `Canvas`,
 * falling back to [renderPureKotlinMultiLayerTitlePixels] in headless JVM environments.
 *
 * 日本語: Android `Canvas` を用いて解像度非依存のリッチタイトル (縁取り・ドロップシャドウ・角丸背景ピル・ローワーサード・
 * エンドロールスクロール) を描画し、ヘッドレスJVM環境では純粋Kotlinラスタライザへ自動フォールバックします。
 */
internal fun TimelineFrameCompositor.renderResolutionIndependentTitlePixels(
    clip: TimelineClip,
    gen: String,
    w: Int,
    h: Int,
    localFrame: Long = 0L
): IntArray {
    if (w <= 0 || h <= 0) return IntArray(0)
    val props = clip.properties
    val rawText = props.textContent.ifBlank { clip.name }
    val lines = rawText.split('\n').filter { it.isNotEmpty() }.ifEmpty { listOf(clip.name.ifBlank { "Title" }) }
    val resScale = (h.toFloat() / 1080f).coerceAtLeast(0.05f)
    val isLowerThird = gen.contains("Lower", ignoreCase = true) || clip.name.contains("Lower", ignoreCase = true)
    val isScroll = gen.equals("Scroll", ignoreCase = true) || clip.name.equals("Scroll", ignoreCase = true)
    val scrollProgress = if (isScroll) {
        (localFrame.toFloat() / clip.durationFrames.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
    } else {
        0.5f
    }

    val safeBgOpacity = props.textBackgroundOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val computedBgAlpha = if (safeBgOpacity <= 0.005f) {
        0
    } else {
        (safeBgOpacity * 255f).roundToInt().coerceIn(0, 255)
    }
    val hasBgPass = computedBgAlpha > 0 && (props.textBackgroundEnabled || isLowerThird || safeBgOpacity > 0.005f)
    val innerStrokePx = when {
        props.textStrokeEnabled && props.textStrokeWidth > 0.05f ->
            (props.textStrokeWidth * resScale * 1.2f).coerceAtLeast(0.8f)
        props.textStrokeEnabled && isLowerThird ->
            (2.0f * resScale).coerceAtLeast(0.8f)
        else -> 0f
    }
    val hasInnerStrokePass = innerStrokePx > 0f && props.textStrokeOpacity > 0.005f
    val outerStrokeTotalPx = if (props.textOuterStrokeEnabled && props.textOuterStrokeWidth > 0.05f) {
        innerStrokePx + (props.textOuterStrokeWidth * 2f * resScale).coerceAtLeast(1.2f)
    } else {
        0f
    }
    val hasOuterStrokePass = outerStrokeTotalPx > 0f && props.textOuterStrokeOpacity > 0.005f
    val hasShadowPass = props.textDropShadow && props.textShadowOpacity > 0.005f
    val hasFillPass = props.textFillEnabled && props.textFillOpacity > 0.005f

    if (!hasBgPass && !hasShadowPass && !hasOuterStrokePass && !hasInnerStrokePass && !hasFillPass) {
        return IntArray(w * h)
    }

    val staticCacheKey = if (!isScroll) {
        StaticTitleCacheKey(w, h, gen, clip.name, props)
    } else {
        null
    }
    if (staticCacheKey != null) {
        val cachedTitle = synchronized(staticTitleCacheLock) { staticTitleLruCache[staticCacheKey] }
        if (cachedTitle != null) {
            val out = IntArray(w * h)
            val cx = cachedTitle.cropX
            val cy = cachedTitle.cropY
            val cw = cachedTitle.cropW
            val ch = cachedTitle.cropH
            if (cw > 0 && ch > 0) {
                for (r in 0 until ch) {
                    System.arraycopy(cachedTitle.croppedPixels, r * cw, out, (cy + r) * w + cx, cw)
                }
            }
            return out
        }
    }

    try {
        val bmp: Bitmap? = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (bmp != null) {
            try {
                bmp.eraseColor(0x00000000)
                val canvas = Canvas(bmp)
                val fontPx = (props.fontSize.coerceAtLeast(12f) * resScale * 1.35f)
                    .coerceIn(8f, h * 0.36f)
                val tfStyle = resolveTypefaceStyle(
                    fontWeight = if (props.fontWeight == "Regular" && !isLowerThird) "Regular" else props.fontWeight,
                    fontItalic = props.fontItalic
                )
                val resolvedTypeface = Typeface.create(props.fontFamily, tfStyle)
                val trackingEm = (props.textTracking * 0.02f).coerceIn(-0.3f, 1.2f)

                val align = if (isLowerThird) {
                    Paint.Align.LEFT
                } else {
                    when (props.textAlignment.trim().lowercase(Locale.US)) {
                        "left" -> Paint.Align.LEFT
                        "right" -> Paint.Align.RIGHT
                        else -> Paint.Align.CENTER
                    }
                }

                val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = fontPx
                    typeface = resolvedTypeface
                    letterSpacing = trackingEm
                    textAlign = align
                }

                val lineSpacing = fontPx * 1.24f
                val totalBlockH = lines.size * lineSpacing
                val lineWidths = lines.map { measurePaint.measureText(it).coerceAtLeast(0f) }
                val maxLineW = lineWidths.maxOrNull() ?: 0f

                val drawX: Float
                val firstBaselineY: Float
                val blockTopY: Float

                if (isLowerThird) {
                    val basePadX = (if (!props.textBackgroundEnabled) max(28f, props.textBackgroundPaddingX) else props.textBackgroundPaddingX)
                        .coerceAtLeast(0f) * resScale
                    val basePadY = (if (!props.textBackgroundEnabled) max(18f, props.textBackgroundPaddingY) else props.textBackgroundPaddingY)
                        .coerceAtLeast(0f) * resScale
                    val boxLeft = w * 0.075f + props.textBackgroundOffsetX * resScale
                    val boxBottom = h * 0.86f + props.textBackgroundOffsetY * resScale
                    val boxTop = (boxBottom - totalBlockH - basePadY * 2f).coerceAtLeast(h * 0.04f)
                    val boxRight = (boxLeft + maxLineW + basePadX * 2.4f).coerceAtMost(w * 0.94f)
                    val corner = (props.textBackgroundCornerRadius.coerceAtLeast(2f) * resScale).coerceAtLeast(2f)

                    // Pass 1 (Element 4 Background Box / 座布団 + Lower Third bar)
                    if (hasBgPass && computedBgAlpha > 0) {
                        val bgAlpha = computedBgAlpha
                        val bgRgb = props.textBackgroundColorHex.toInt() and 0x00FFFFFF
                        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (bgAlpha shl 24) or bgRgb }
                        canvas.drawRoundRect(RectF(boxLeft, boxTop, boxRight, boxBottom), corner, corner, barPaint)

                        val accentW = (8f * resScale).coerceAtLeast(2f)
                        val accentAlpha = ((safeBgOpacity / 0.65f).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
                        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (accentAlpha shl 24) or 0xE64B3D }
                        canvas.drawRect(boxLeft, boxTop, boxLeft + accentW, boxBottom, accentPaint)
                    }

                    val accentW = (8f * resScale).coerceAtLeast(2f)
                    blockTopY = boxTop + basePadY
                    firstBaselineY = blockTopY - measurePaint.ascent()
                    drawX = boxLeft + accentW + basePadX * 0.85f
                } else {
                    drawX = when (align) {
                        Paint.Align.LEFT -> w * 0.08f
                        Paint.Align.RIGHT -> w * 0.92f
                        else -> w * 0.5f
                    }
                    blockTopY = if (isScroll) {
                        h.toFloat() - scrollProgress * (h.toFloat() + totalBlockH)
                    } else {
                        (h - totalBlockH) * 0.5f
                    }
                    firstBaselineY = blockTopY - measurePaint.ascent()

                    // Pass 1 (Element 4 Background Box / 座布団 — Block or Per-Line)
                    if (hasBgPass) {
                        val padX = props.textBackgroundPaddingX.coerceAtLeast(0f) * resScale
                        val padY = props.textBackgroundPaddingY.coerceAtLeast(0f) * resScale
                        val corner = props.textBackgroundCornerRadius.coerceAtLeast(0f) * resScale
                        val offX = props.textBackgroundOffsetX * resScale
                        val offY = props.textBackgroundOffsetY * resScale
                        val bgAlpha = (safeBgOpacity * 255f).roundToInt().coerceIn(0, 255)
                        if (bgAlpha > 0) {
                            val bgColor = (bgAlpha shl 24) or (props.textBackgroundColorHex.toInt() and 0x00FFFFFF)
                            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                style = Paint.Style.FILL
                                color = bgColor
                            }

                            if (props.textBackgroundPerLine) {
                                for (idx in lines.indices) {
                                    val lw = lineWidths[idx]
                                    val bgLeft = when (align) {
                                        Paint.Align.LEFT -> drawX - padX
                                        Paint.Align.RIGHT -> drawX - lw - padX
                                        else -> drawX - lw * 0.5f - padX
                                    } + offX
                                    val bgRight = bgLeft + lw + padX * 2f
                                    val lineTop = blockTopY + idx * lineSpacing - padY * 0.5f + offY
                                    val lineBottom = blockTopY + (idx + 1) * lineSpacing + padY * 0.5f + offY
                                    canvas.drawRoundRect(RectF(bgLeft, lineTop, bgRight, lineBottom), corner, corner, bgPaint)
                                }
                            } else {
                                val bgLeft = when (align) {
                                    Paint.Align.LEFT -> drawX - padX
                                    Paint.Align.RIGHT -> drawX - maxLineW - padX
                                    else -> drawX - maxLineW * 0.5f - padX
                                } + offX
                                val bgRight = bgLeft + maxLineW + padX * 2f
                                val bgTop = blockTopY - padY * 0.5f + offY
                                val bgBottom = blockTopY + totalBlockH + padY * 0.5f + offY
                                canvas.drawRoundRect(RectF(bgLeft, bgTop, bgRight, bgBottom), corner, corner, bgPaint)
                            }
                        }
                    }
                }

                // Pass 2 (Element 3 Drop Shadow — dedicated shadowPaint behind all strokes & fill!)
                if (hasShadowPass) {
                    val widestOutlinePx = max(
                        if (hasOuterStrokePass) outerStrokeTotalPx else 0f,
                        if (hasInnerStrokePass) innerStrokePx else 0f
                    )
                    val shadowAlpha = (props.textShadowOpacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
                    val shadowColor = (shadowAlpha shl 24) or (props.textShadowColorHex.toInt() and 0x00FFFFFF)
                    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = shadowColor
                        style = if (widestOutlinePx > 0f) Paint.Style.FILL_AND_STROKE else Paint.Style.FILL
                        strokeWidth = widestOutlinePx
                        strokeJoin = Paint.Join.ROUND
                        strokeCap = Paint.Cap.ROUND
                        textSize = fontPx
                        typeface = resolvedTypeface
                        letterSpacing = trackingEm
                        textAlign = align
                        if (props.textShadowBlur > 0.5f) {
                            runCatching {
                                maskFilter = BlurMaskFilter(
                                    (props.textShadowBlur * resScale).coerceAtLeast(0.5f),
                                    BlurMaskFilter.Blur.NORMAL
                                )
                            }
                        }
                    }
                    val sx = drawX + props.textShadowOffsetX * resScale
                    var sy = firstBaselineY + props.textShadowOffsetY * resScale
                    for (line in lines) {
                        canvas.drawText(line, sx, sy, shadowPaint)
                        sy += lineSpacing
                    }
                }

                // Pass 3 (Element 5 Outer Outline / 二重縁取り — Join.ROUND + Cap.ROUND)
                if (hasOuterStrokePass) {
                    val outerAlpha = (props.textOuterStrokeOpacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
                    val outerColor = (outerAlpha shl 24) or (props.textOuterStrokeColorHex.toInt() and 0x00FFFFFF)
                    val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = outerColor
                        style = Paint.Style.STROKE
                        strokeWidth = outerStrokeTotalPx
                        strokeJoin = Paint.Join.ROUND
                        strokeCap = Paint.Cap.ROUND
                        textSize = fontPx
                        typeface = resolvedTypeface
                        letterSpacing = trackingEm
                        textAlign = align
                    }
                    var by = firstBaselineY
                    for (line in lines) {
                        canvas.drawText(line, drawX, by, outerPaint)
                        by += lineSpacing
                    }
                }

                // Pass 4 (Element 2 Inner Outline / 縁取り — Join.ROUND + Cap.ROUND eliminates CJK miter spikes!)
                if (hasInnerStrokePass) {
                    val innerBaseAlpha = if (props.textStrokeWidth > 0.05f) 255f else 170f
                    val innerAlpha = (props.textStrokeOpacity.coerceIn(0f, 1f) * innerBaseAlpha).roundToInt().coerceIn(1, 255)
                    val innerRgb = if (props.textStrokeWidth > 0.05f) {
                        props.textStrokeColorHex.toInt() and 0x00FFFFFF
                    } else {
                        0x000000
                    }
                    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = (innerAlpha shl 24) or innerRgb
                        style = Paint.Style.STROKE
                        strokeWidth = innerStrokePx
                        strokeJoin = Paint.Join.ROUND
                        strokeCap = Paint.Cap.ROUND
                        textSize = fontPx
                        typeface = resolvedTypeface
                        letterSpacing = trackingEm
                        textAlign = align
                        if (props.textStrokeSoftness > 0.5f) {
                            runCatching {
                                maskFilter = BlurMaskFilter(
                                    (props.textStrokeSoftness * resScale).coerceAtLeast(0.5f),
                                    BlurMaskFilter.Blur.NORMAL
                                )
                            }
                        }
                    }
                    var by = firstBaselineY
                    for (line in lines) {
                        canvas.drawText(line, drawX, by, strokePaint)
                        by += lineSpacing
                    }
                }

                // Pass 5 (Element 1 Fill / 塗り — crisp Paint.Style.FILL on top with ZERO setShadowLayer!)
                if (hasFillPass) {
                    val fillAlpha = (props.textFillOpacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
                    val fillColor = (fillAlpha shl 24) or (props.textColorHex.toInt() and 0x00FFFFFF)
                    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = fillColor
                        style = Paint.Style.FILL
                        textSize = fontPx
                        typeface = resolvedTypeface
                        letterSpacing = trackingEm
                        textAlign = align
                    }
                    var by = firstBaselineY
                    for (line in lines) {
                        canvas.drawText(line, drawX, by, fillPaint)
                        by += lineSpacing
                    }
                }

                val out = IntArray(w * h)
                bmp.getPixels(out, 0, w, 0, 0, w, h)
                var minX = w
                var minY = h
                var maxX = -1
                var maxY = -1
                for (py in 0 until h) {
                    val rowOff = py * w
                    for (px in 0 until w) {
                        if (out[rowOff + px] != 0) {
                            if (px < minX) minX = px
                            if (px > maxX) maxX = px
                            if (py < minY) minY = py
                            if (py > maxY) maxY = py
                        }
                    }
                }
                if (maxX >= minX && maxY >= minY) {
                    if (staticCacheKey != null) {
                        val cw = maxX - minX + 1
                        val ch = maxY - minY + 1
                        val cropped = IntArray(cw * ch)
                        for (r in 0 until ch) {
                            System.arraycopy(out, (minY + r) * w + minX, cropped, r * cw, cw)
                        }
                        synchronized(staticTitleCacheLock) {
                            staticTitleLruCache[staticCacheKey] = StaticTitleCacheEntry(minX, minY, cw, ch, cropped)
                        }
                    }
                    return out
                }
            } finally {
                runCatching { bmp.recycle() }
            }
        }
    } catch (_: Throwable) {
    }

    // Pure-Kotlin 5-pass ARGB fallback for headless JVM unit tests without Robolectric graphics
    return renderPureKotlinMultiLayerTitlePixels(
        props = props,
        lines = lines,
        w = w,
        h = h,
        resScale = resScale,
        isLowerThird = isLowerThird,
        isScroll = isScroll,
        scrollProgress = scrollProgress,
        hasBgPass = hasBgPass,
        hasShadowPass = hasShadowPass,
        hasOuterStrokePass = hasOuterStrokePass,
        hasInnerStrokePass = hasInnerStrokePass,
        hasFillPass = hasFillPass,
        innerStrokePx = innerStrokePx,
        outerStrokeTotalPx = outerStrokeTotalPx
    )
}

internal fun TimelineFrameCompositor.blendOverArgbPixel(dst: Int, srcArgb: Int): Int {
    val sa = (srcArgb ushr 24) and 0xFF
    if (sa <= 0) return dst
    if (sa >= 255) return srcArgb
    val da = (dst ushr 24) and 0xFF
    if (da <= 0) return srcArgb
    val sr = (srcArgb ushr 16) and 0xFF
    val sg = (srcArgb ushr 8) and 0xFF
    val sb = srcArgb and 0xFF
    val dr = (dst ushr 16) and 0xFF
    val dg = (dst ushr 8) and 0xFF
    val db = dst and 0xFF
    val invSa = 255 - sa
    val outA = (sa + (da * invSa + 127) / 255).coerceIn(0, 255)
    if (outA <= 0) return 0
    val premulR = sr * sa + ((dr * da + 127) / 255) * invSa
    val premulG = sg * sa + ((dg * da + 127) / 255) * invSa
    val premulB = sb * sa + ((db * da + 127) / 255) * invSa
    val outR = ((premulR + outA / 2) / outA).coerceIn(0, 255)
    val outG = ((premulG + outA / 2) / outA).coerceIn(0, 255)
    val outB = ((premulB + outA / 2) / outA).coerceIn(0, 255)
    return (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
}

internal fun TimelineFrameCompositor.drawPureKotlinRoundRect(
    pixels: IntArray,
    w: Int,
    h: Int,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cornerRadius: Float,
    argbColor: Int
) {
    if (((argbColor ushr 24) and 0xFF) <= 0) return
    val x0 = floor(left).toInt().coerceIn(0, w - 1)
    val x1 = floor(right).toInt().coerceIn(0, w - 1)
    val y0 = floor(top).toInt().coerceIn(0, h - 1)
    val y1 = floor(bottom).toInt().coerceIn(0, h - 1)
    if (x1 < x0 || y1 < y0) return
    val maxR = min((right - left) * 0.5f, (bottom - top) * 0.5f).coerceAtLeast(0f)
    val r = cornerRadius.coerceIn(0f, maxR)
    val rSq = r * r
    for (py in y0..y1) {
        val cy = py + 0.5f
        val dy = when {
            r > 0.5f && cy < top + r -> (top + r) - cy
            r > 0.5f && cy > bottom - r -> cy - (bottom - r)
            else -> 0f
        }
        val rowOff = py * w
        for (px in x0..x1) {
            if (dy > 0f) {
                val cx = px + 0.5f
                val dx = when {
                    cx < left + r -> (left + r) - cx
                    cx > right - r -> cx - (right - r)
                    else -> 0f
                }
                if (dx > 0f && dx * dx + dy * dy > rSq) continue
            }
            pixels[rowOff + px] = blendOverArgbPixel(pixels[rowOff + px], argbColor)
        }
    }
}

internal fun TimelineFrameCompositor.renderPureKotlinMultiLayerTitlePixels(
    props: TimelineClipProperties,
    lines: List<String>,
    w: Int,
    h: Int,
    resScale: Float,
    isLowerThird: Boolean,
    isScroll: Boolean,
    scrollProgress: Float,
    hasBgPass: Boolean,
    hasShadowPass: Boolean,
    hasOuterStrokePass: Boolean,
    hasInnerStrokePass: Boolean,
    hasFillPass: Boolean,
    innerStrokePx: Float,
    outerStrokeTotalPx: Float
): IntArray {
    val out = IntArray(w * h)
    val glyphH = (props.fontSize.coerceAtLeast(16f) * resScale).roundToInt().coerceIn(7, max(7, h / 3))
    val scaleY = max(1, glyphH / 7)
    val scaleX = max(1, (glyphH * 5) / 35)
    val charW = 5 * scaleX
    val charH = 7 * scaleY
    val gapX = max(1, scaleX + (props.textTracking * 0.1f * resScale).roundToInt()).coerceAtLeast(1)
    val lineStepY = charH + max(2, scaleY * 2)

    val lineWidths = lines.map { line ->
        val len = line.length.coerceAtLeast(1)
        len * (charW + gapX) - gapX
    }
    val maxLineW = lineWidths.maxOrNull() ?: charW
    val blockH = lines.size * lineStepY - (lineStepY - charH)

    val alignKey = if (isLowerThird) "left" else props.textAlignment.trim().lowercase(Locale.US)
    val topY = when {
        isLowerThird -> (h * 0.86f - blockH - 18f * resScale).roundToInt().coerceIn(0, (h - blockH).coerceAtLeast(0))
        isScroll -> (h.toFloat() - scrollProgress * (h.toFloat() + blockH)).roundToInt()
        else -> (h - blockH) / 2
    }

    val lineStartXs = IntArray(lines.size) { idx ->
        val lw = lineWidths[idx]
        when {
            isLowerThird -> (w * 0.075f + 32f * resScale).roundToInt()
            alignKey == "left" -> (w * 0.08f).roundToInt()
            alignKey == "right" -> (w * 0.92f - lw).roundToInt()
            else -> (w - lw) / 2
        }
    }

    // Pass 1 (Element 4 Background Box / 座布団)
    val safeBgOp = props.textBackgroundOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val bgAlpha = if (safeBgOp <= 0.005f) {
        0
    } else {
        (safeBgOp * 255f).roundToInt().coerceIn(0, 255)
    }
    if (hasBgPass && bgAlpha > 0) {
        val padX = (if (isLowerThird && !props.textBackgroundEnabled) max(28f, props.textBackgroundPaddingX) else props.textBackgroundPaddingX)
            .coerceAtLeast(0f) * resScale
        val padY = (if (isLowerThird && !props.textBackgroundEnabled) max(18f, props.textBackgroundPaddingY) else props.textBackgroundPaddingY)
            .coerceAtLeast(0f) * resScale
        val corner = props.textBackgroundCornerRadius.coerceAtLeast(0f) * resScale
        val offX = props.textBackgroundOffsetX * resScale
        val offY = props.textBackgroundOffsetY * resScale
        val bgRgb = props.textBackgroundColorHex.toInt() and 0x00FFFFFF
        val bgArgb = (bgAlpha shl 24) or bgRgb
        if (props.textBackgroundPerLine && !isLowerThird) {
            for (idx in lines.indices) {
                val lx = lineStartXs[idx].toFloat()
                val lw = lineWidths[idx].toFloat()
                val ly = (topY + idx * lineStepY).toFloat()
                drawPureKotlinRoundRect(
                    out, w, h,
                    left = lx - padX + offX,
                    top = ly - padY + offY,
                    right = lx + lw + padX + offX,
                    bottom = ly + charH + padY + offY,
                    cornerRadius = corner,
                    argbColor = bgArgb
                )
            }
        } else {
            val minLx = (lineStartXs.minOrNull() ?: (w / 2)).toFloat()
            val boxLeft = if (isLowerThird) w * 0.075f + offX else minLx - padX + offX
            val boxRight = boxLeft + maxLineW + padX * 2f
            val boxTop = topY - padY + offY
            val boxBottom = topY + blockH + padY + offY
            drawPureKotlinRoundRect(out, w, h, boxLeft, boxTop, boxRight, boxBottom, corner, bgArgb)
            if (isLowerThird) {
                val accentW = (8f * resScale).coerceAtLeast(2f)
                val accentAlpha = ((safeBgOp / 0.65f).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
                drawPureKotlinRoundRect(out, w, h, boxLeft, boxTop, boxLeft + accentW, boxBottom, 0f, (accentAlpha shl 24) or 0xE64B3D)
            }
        }
    }

    // Build base glyph mask once so Passes 2..5 dilate & composite cleanly back-to-front
    val glyphMask = BooleanArray(w * h)
    for ((lineIdx, line) in lines.withIndex()) {
        var curX = lineStartXs[lineIdx]
        val curY = topY + lineIdx * lineStepY
        for (ch in line) {
            val bitmap5x7 = if (ch.code > 0xFF && !ch.isWhitespace()) {
                // Distinct CJK telop block glyph for headless tests
                intArrayOf(0b11111, 0b10101, 0b11111, 0b00100, 0b11111, 0b10101, 0b10101)
            } else {
                miniFont5x7(ch)
            }
            for (gy in 0 until 7) {
                val rowBits = bitmap5x7[gy]
                for (gx in 0 until 5) {
                    if (((rowBits shr (4 - gx)) and 1) != 0) {
                        for (sy in 0 until scaleY) {
                            val py = curY + gy * scaleY + sy
                            if (py !in 0 until h) continue
                            val dstRow = py * w
                            for (sx in 0 until scaleX) {
                                val px = curX + gx * scaleX + sx
                                if (px in 0 until w) {
                                    glyphMask[dstRow + px] = true
                                }
                            }
                        }
                    }
                }
            }
            curX += charW + gapX
        }
    }

    fun dilateGlyphMask(radiusPx: Int): BooleanArray {
        if (radiusPx <= 0) return glyphMask
        val dilated = BooleanArray(w * h)
        val rSq = radiusPx * radiusPx
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (!glyphMask[row + x]) continue
                val yMin = (y - radiusPx).coerceAtLeast(0)
                val yMax = (y + radiusPx).coerceAtMost(h - 1)
                val xMin = (x - radiusPx).coerceAtLeast(0)
                val xMax = (x + radiusPx).coerceAtMost(w - 1)
                for (ny in yMin..yMax) {
                    val dy = ny - y
                    val dySq = dy * dy
                    val nRow = ny * w
                    for (nx in xMin..xMax) {
                        val dx = nx - x
                        if (dx * dx + dySq <= rSq) {
                            dilated[nRow + nx] = true
                        }
                    }
                }
            }
        }
        return dilated
    }

    val innerRad = if (hasInnerStrokePass) (innerStrokePx * 0.5f).roundToInt().coerceIn(1, 24) else 0
    val outerRad = if (hasOuterStrokePass) (outerStrokeTotalPx * 0.5f).roundToInt().coerceIn(max(1, innerRad + 1), 36) else 0
    val widestRad = max(outerRad, innerRad)

    // Pass 2 (Element 3 Drop Shadow — strictly behind strokes & fill!)
    if (hasShadowPass) {
        val shadowMask = dilateGlyphMask(widestRad)
        val offX = (props.textShadowOffsetX * resScale).roundToInt()
        val offY = (props.textShadowOffsetY * resScale).roundToInt()
        val shAlpha = (props.textShadowOpacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
        val shArgb = (shAlpha shl 24) or (props.textShadowColorHex.toInt() and 0x00FFFFFF)
        for (y in 0 until h) {
            val sy = y - offY
            if (sy !in 0 until h) continue
            val srcRow = sy * w
            val dstRow = y * w
            for (x in 0 until w) {
                val sx = x - offX
                if (sx in 0 until w && shadowMask[srcRow + sx]) {
                    out[dstRow + x] = blendOverArgbPixel(out[dstRow + x], shArgb)
                }
            }
        }
    }

    // Pass 3 (Element 5 Outer Outline / 二重縁取り)
    if (hasOuterStrokePass) {
        val outerMask = dilateGlyphMask(outerRad)
        val outAlpha = (props.textOuterStrokeOpacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
        val outArgb = (outAlpha shl 24) or (props.textOuterStrokeColorHex.toInt() and 0x00FFFFFF)
        for (i in out.indices) {
            if (outerMask[i]) out[i] = blendOverArgbPixel(out[i], outArgb)
        }
    }

    // Pass 4 (Element 2 Inner Outline / 縁取り)
    if (hasInnerStrokePass) {
        val innerMask = dilateGlyphMask(innerRad)
        val innerBaseAlpha = if (props.textStrokeWidth > 0.05f) 255f else 170f
        val inAlpha = (props.textStrokeOpacity.coerceIn(0f, 1f) * innerBaseAlpha).roundToInt().coerceIn(1, 255)
        val inRgb = if (props.textStrokeWidth > 0.05f) (props.textStrokeColorHex.toInt() and 0x00FFFFFF) else 0x000000
        val inArgb = (inAlpha shl 24) or inRgb
        for (i in out.indices) {
            if (innerMask[i]) out[i] = blendOverArgbPixel(out[i], inArgb)
        }
    }

    // Pass 5 (Element 1 Fill / 塗り)
    if (hasFillPass) {
        val fillAlpha = (props.textFillOpacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(1, 255)
        val fillArgb = (fillAlpha shl 24) or (props.textColorHex.toInt() and 0x00FFFFFF)
        for (i in out.indices) {
            if (glyphMask[i]) out[i] = blendOverArgbPixel(out[i], fillArgb)
        }
    }

    return out
}
