package io.github.bookcut.studio.engine.fusion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine.FusionImage
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * VFX Media I/O, Procedural Generators, Multi-Element `Text+` Typography & Vector Paint Nodes (`engine/fusion`).
 *
 * Implements:
 * - Timeline & external plate I/O: `MediaIn` ([evalMediaInNode]), `MediaOut` ([evalMediaOutNode]),
 *   `Loader` ([evalLoaderNode]), `OgrafFusion` ([evalOgrafFusionNode]), and `Saver` ([evalSaverNode]).
 * - Procedural 32-bit float generators: `Background` ([evalBackgroundNode] — solid, linear, radial, 4-corner),
 *   4-wave interference `Plasma` ([evalPlasmaGenerator]), smooth escape-potential `Mandelbrot`
 *   ([evalMandelbrotGenerator], $z_{n+1} = z_n^2 + c$), Rayleigh + Mie `DaySky` ([evalDaySkyGenerator]),
 *   and fractional-octave 3D `FastNoise` ([evalFastNoiseNode]).
 * - Broadcast `Text+` ([evalTextPlusNode]): Android `Canvas`/`Paint` anti-aliased multi-line renderer with
 *   Write-On slicing, Element 4 rounded background box (`座布団`), Element 3 drop shadow, Element 5 outer stroke
 *   (`二重縁取り`), Element 2 inner stroke, and Element 1 fill, plus a pure-Kotlin headless JVM fallback.
 * - Parametric brush/clone/stroke `Paint` ([evalPaintNode]).
 *
 * BookCut Studio VFX 入出力・プロシージャルジェネレーター・5エレメント `Text+` 組版・ベクターペイント実装 (`engine/fusion`)。
 * - `MediaIn` / `MediaOut` / `Loader` / `OgrafFusion` / `Saver` のフレーム範囲トリム・外部フェッチ・リーガルクリップ処理。
 * - 単色/4コーナーグラデーション `Background`、干渉波 `Plasma`、連続ポテンシャル着色マンデルブロ集合 `Mandelbrot`、
 *   レイリー＋ミー大気散乱 `DaySky`、非整数オクターブ対応3D `FastNoise` ジェネレーター。
 * - マルチライン・Write-On・角丸背景ボックス（座布団）・ドロップシャドウ・二重縁取り（ラウンド結合）・内側縁取り・塗りの
 *   5階層描画を備えた `Text+`（Android Canvas 描画＋ヘッドレスJVM純Kotlinフォールバック両対応）および `Paint` ノード。
 */

// =========================================================================
// I/O, PROCEDURAL GENERATORS, 5-ELEMENT TEXT+ TYPOGRAPHY & PAINT NODES
// 入出力 (MediaIn/Out/Loader/Saver/OGraf)・プロシージャル生成・5階層 Text+ 組版・ペイント
// =========================================================================

internal fun FusionFlowEngine.evalMediaInNode(
    node: FusionNode,
    mediaInImage: FusionImage,
    defaultWidth: Int,
    defaultHeight: Int,
    currentFrame: Long,
    rootFrameIndex: Long,
    frameFetcher: ((FusionNode, Long, Int, Int) -> IntArray?)?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val outOffset = node.outFrameOffset
    if ((node.inFrameOffset > 0L && currentFrame < node.inFrameOffset) ||
        (outOffset != null && currentFrame > outOffset)
    ) {
        return FusionImage.transparent(defaultWidth, defaultHeight)
    }

    val shouldFetch = frameFetcher != null && (
        node.layerTrackIndex != null ||
            !node.mediaPoolItemId.isNullOrBlank() ||
            !node.id.equals("mediain1", ignoreCase = true) ||
            currentFrame != rootFrameIndex ||
            node.inFrameOffset != 0L
        )
    val base: FusionImage = if (shouldFetch && frameFetcher != null) {
        val reqLocal = (currentFrame - node.inFrameOffset).coerceAtLeast(0L)
        val fetched = frameFetcher(node, reqLocal, defaultWidth, defaultHeight)
        if (fetched != null) {
            argbToPremultipliedImage(fetched, defaultWidth, defaultHeight)
        } else {
            mediaInImage
        }
    } else {
        mediaInImage
    }
    return if (effectMask == null && garbageMask == null && node.blend >= 1f - EPS) {
        base
    } else {
        applyGeneratorMaskAndBlend(node, base.flattened(), effectMask, garbageMask)
    }
}

internal fun FusionFlowEngine.evalMediaOutNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val flat = input.flattened()
    return if (effectMask == null && garbageMask == null) flat
    else applyGeneratorMaskAndBlend(node, flat, effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalLoaderNode(
    node: FusionNode,
    upstream: FusionImage?,
    width: Int,
    height: Int,
    currentFrame: Long,
    frameFetcher: ((FusionNode, Long, Int, Int) -> IntArray?)?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val outOffset = node.outFrameOffset
    if ((node.inFrameOffset > 0L && currentFrame < node.inFrameOffset) ||
        (outOffset != null && currentFrame > outOffset)
    ) {
        return FusionImage.transparent(width, height)
    }
    if (frameFetcher != null) {
        val reqLocal = (currentFrame - node.inFrameOffset).coerceAtLeast(0L)
        val fetched = frameFetcher(node, reqLocal, width, height)
        if (fetched != null) {
            return applyGeneratorMaskAndBlend(
                node,
                argbToPremultipliedImage(fetched, width, height),
                effectMask,
                garbageMask
            )
        }
    }
    if (upstream != null) {
        return applyGeneratorMaskAndBlend(node, upstream.flattened(), effectMask, garbageMask)
    }
    val frameIndex = (currentFrame - node.inFrameOffset).coerceAtLeast(0L)
    val count = width * height
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)
    val ca = node.colorA.coerceIn(0f, 1f)
    val style = (node.extraParams["loaderStyle"] ?: 0f).roundToInt()
    val drift = frameIndex * 0.008f
    for (py in 0 until height) {
        val v = 1f - (py + 0.5f) / height
        val row = py * width
        for (px in 0 until width) {
            val u = (px + 0.5f) / width
            val idx = row + px
            var cr: Float
            var cg: Float
            var cb: Float
            when (style) {
                1 -> { // Cinema horizon gradient + grid markers
                    val sky = smoothstep(0.35f, 0.95f, v)
                    cr = 0.85f * (1f - sky) + 0.12f * sky
                    cg = 0.42f * (1f - sky) + 0.28f * sky
                    cb = 0.18f * (1f - sky) + 0.62f * sky
                }
                2 -> { // Technical UV calibration grid
                    val gx = abs(((u * 12f) % 1f) - 0.5f) < 0.04f
                    val gy = abs(((v * 8f) % 1f) - 0.5f) < 0.04f
                    val line = if (gx || gy) 0.75f else 0.12f
                    cr = line * u
                    cg = line * v
                    cb = line
                }
                else -> { // SMPTE-inspired reference bars + moving sync pulse
                    val bar = (u * 7f).toInt().coerceIn(0, 6)
                    val barColors = arrayOf(
                        floatArrayOf(0.75f, 0.75f, 0.75f),
                        floatArrayOf(0.75f, 0.75f, 0.05f),
                        floatArrayOf(0.05f, 0.75f, 0.75f),
                        floatArrayOf(0.05f, 0.75f, 0.05f),
                        floatArrayOf(0.75f, 0.05f, 0.75f),
                        floatArrayOf(0.75f, 0.05f, 0.05f),
                        floatArrayOf(0.05f, 0.05f, 0.75f)
                    )
                    val bc = barColors[bar]
                    val wave = 0.5f + 0.5f * sin((u + drift) * 6.28318f)
                    cr = if (v > 0.22f) bc[0] else wave
                    cg = if (v > 0.22f) bc[1] else wave
                    cb = if (v > 0.22f) bc[2] else wave
                }
            }
            r[idx] = cr * node.colorR * ca
            g[idx] = cg * node.colorG * ca
            b[idx] = cb * node.colorB * ca
            a[idx] = ca
        }
    }
    return applyGeneratorMaskAndBlend(node, FusionImage(width, height, r, g, b, a), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalOgrafFusionNode(
    node: FusionNode,
    yellowBg: FusionImage?,
    defaultWidth: Int,
    defaultHeight: Int,
    currentFrame: Long,
    totalDurationFrames: Long,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = yellowBg?.width ?: defaultWidth
    val h = yellowBg?.height ?: defaultHeight
    val outOffset = node.outFrameOffset
    if ((node.inFrameOffset > 0L && currentFrame < node.inFrameOffset) ||
        (outOffset != null && currentFrame > outOffset)
    ) {
        return yellowBg?.flattened() ?: FusionImage.transparent(w, h)
    }
    val rawId = node.ografTemplateId?.trim()?.removePrefix("OGraf:").orEmpty()
    val installedPkgs = ResolveViewModelImpl.activeController?.uiState?.value?.installedTemplatePackages.orEmpty()
    val manifest = OgrafAndLottieEngine.findTemplateManifest(rawId, installedPkgs)
        ?: return yellowBg?.flattened() ?: FusionImage.transparent(w, h)
    val localFrame = (currentFrame - node.inFrameOffset).coerceAtLeast(0L)
    val safeDur = totalDurationFrames.coerceAtLeast(1L)
    val bgFlat = yellowBg?.flattened()
    val bgArgb = bgFlat?.let { premultipliedImageToArgb(it, w * h) }
    val renderedArgb = OgrafAndLottieEngine.renderOgrafFrame(
        manifest = manifest,
        values = node.ografValues.ifEmpty { manifest.defaultValuesMap() },
        scheduledActions = emptyList(),
        localFrame = localFrame,
        clipDurationFrames = safeDur,
        fps = 24.0,
        width = w,
        height = h,
        looping = false,
        backgroundArgb = bgArgb
    )
    val wet = argbToPremultipliedImage(renderedArgb, w, h)
    return if (bgFlat != null) {
        applyCommonMaskAndBlend(node, bgFlat, wet, effectMask, garbageMask)
    } else {
        applyGeneratorMaskAndBlend(node, wet, effectMask, garbageMask)
    }
}

internal fun FusionFlowEngine.evalSaverNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val flat = input.flattened()
    val legalClip = (node.extraParams["legalRange"] ?: 0f) > 0.5f
    if (!legalClip) return applyCommonMaskAndBlend(node, flat, flat, effectMask, garbageMask)
    val count = flat.width * flat.height
    val r = FloatArray(count) { flat.r[it].coerceIn(0f, 1f) }
    val g = FloatArray(count) { flat.g[it].coerceIn(0f, 1f) }
    val b = FloatArray(count) { flat.b[it].coerceIn(0f, 1f) }
    return applyCommonMaskAndBlend(node, flat, FusionImage(flat.width, flat.height, r, g, b, flat.a.copyOf()), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalBackgroundNode(
    node: FusionNode,
    width: Int,
    height: Int,
    frameIndex: Long,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val subTool = (node.extraParams["subTool"] ?: 0f).roundToInt()
    if (subTool == 1) return evalPlasmaGenerator(node, width, height, frameIndex, effectMask, garbageMask)
    if (subTool == 2) return evalMandelbrotGenerator(node, width, height, effectMask, garbageMask)
    if (subTool == 3) return evalDaySkyGenerator(node, width, height, effectMask, garbageMask)

    val count = width * height
    val ca = node.colorA.coerceIn(0f, 1f)
    val mode = node.bgType.trim().lowercase()
    if (mode == "solid color" || mode == "solid" || mode.isEmpty()) {
        val pr = node.colorR * ca
        val pg = node.colorG * ca
        val pb = node.colorB * ca
        val gen = FusionImage(
            width, height,
            FloatArray(count) { pr },
            FloatArray(count) { pg },
            FloatArray(count) { pb },
            FloatArray(count) { ca }
        )
        return applyGeneratorMaskAndBlend(node, gen, effectMask, garbageMask)
    }

    val secRgb = parseHexColorRgb(node.bgSecondaryColorHex, 0.08f, 0.14f, 0.28f)
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count) { ca }
    val radMax = (node.size * 0.65f).coerceAtLeast(0.02f)

    for (py in 0 until height) {
        val v = 1f - (py + 0.5f) / height
        val row = py * width
        for (px in 0 until width) {
            val u = (px + 0.5f) / width
            val t = when (mode) {
                "horizontal" -> u
                "vertical" -> v
                "radial" -> (hypot(u - node.centerX, v - node.centerY) / radMax).coerceIn(0f, 1f)
                "four corner", "fourcorner" -> {
                    val c00r = node.colorR; val c00g = node.colorG; val c00b = node.colorB
                    val c10r = secRgb[0]; val c10g = secRgb[1]; val c10b = secRgb[2]
                    val c01r = secRgb[0] * 0.4f + node.colorR * 0.6f
                    val c01g = secRgb[1] * 0.7f + node.colorG * 0.3f
                    val c01b = (secRgb[2] + 0.35f).coerceAtMost(1f)
                    val c11r = (node.colorR * 0.3f + 0.55f).coerceAtMost(1f)
                    val c11g = (node.colorG * 0.5f + 0.25f).coerceAtMost(1f)
                    val c11b = secRgb[2]
                    val idx = row + px
                    val botR = c00r * (1f - u) + c10r * u
                    val topR = c01r * (1f - u) + c11r * u
                    val botG = c00g * (1f - u) + c10g * u
                    val topG = c01g * (1f - u) + c11g * u
                    val botB = c00b * (1f - u) + c10b * u
                    val topB = c01b * (1f - u) + c11b * u
                    r[idx] = (botR * (1f - v) + topR * v) * ca
                    g[idx] = (botG * (1f - v) + topG * v) * ca
                    b[idx] = (botB * (1f - v) + topB * v) * ca
                    -1f
                }
                else -> u
            }
            if (t >= 0f) {
                val idx = row + px
                r[idx] = (node.colorR + (secRgb[0] - node.colorR) * t) * ca
                g[idx] = (node.colorG + (secRgb[1] - node.colorG) * t) * ca
                b[idx] = (node.colorB + (secRgb[2] - node.colorB) * t) * ca
            }
        }
    }
    return applyGeneratorMaskAndBlend(node, FusionImage(width, height, r, g, b, a), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalPlasmaGenerator(
    node: FusionNode,
    width: Int,
    height: Int,
    frameIndex: Long,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val count = width * height
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)
    val ca = node.colorA.coerceIn(0f, 1f)
    val scale = (8f / node.size.coerceAtLeast(0.1f))
    val phase = frameIndex * node.noiseSeetheRate.coerceAtLeast(0.03f) * 2.2f
    for (py in 0 until height) {
        val v = (1f - (py + 0.5f) / height - node.centerY) * scale
        val row = py * width
        for (px in 0 until width) {
            val u = ((px + 0.5f) / width - node.centerX) * scale
            val w1 = sin(u * 1.3f + phase)
            val w2 = sin(v * 1.5f - phase * 0.8f)
            val w3 = sin((u + v) * 0.9f + phase * 0.5f)
            val w4 = sin(hypot(u, v) * 1.4f - phase)
            val p = (w1 + w2 + w3 + w4) * 0.25f * PI.toFloat()
            val idx = row + px
            r[idx] = (0.5f + 0.5f * sin(p)) * node.colorR * ca
            g[idx] = (0.5f + 0.5f * sin(p + 2.094f)) * node.colorG * ca
            b[idx] = (0.5f + 0.5f * sin(p + 4.188f)) * node.colorB * ca
            a[idx] = ca
        }
    }
    return applyGeneratorMaskAndBlend(node, FusionImage(width, height, r, g, b, a), effectMask, garbageMask)
}

/**
 * Real Mandelbrot escape-time fractal generator ($z_{n+1} = z_n^2 + c$) with smooth log-potential coloring.
 *
 * 連続対数ポテンシャル着色を用いたマンデルブロ集合 ($z_{n+1} = z_n^2 + c$) フラクタル生成ノード。
 */
internal fun FusionFlowEngine.evalMandelbrotGenerator(
    node: FusionNode,
    width: Int,
    height: Int,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val count = width * height
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)
    val ca = node.colorA.coerceIn(0f, 1f)
    val aspect = width.toFloat() / height.coerceAtLeast(1).toFloat()
    val zoom = (node.size * (node.extraParams["zoom"] ?: 1f)).coerceAtLeast(0.15f)
    val spanY = 2.6f / zoom
    val spanX = spanY * aspect
    val cx = -0.55f + (node.centerX - 0.5f) * 2.4f
    val cy = (node.centerY - 0.5f) * 2.4f
    val maxIter = (node.extraParams["maxIter"] ?: 56f).toInt().coerceIn(16, 160)

    for (py in 0 until height) {
        val ci = cy + (0.5f - (py + 0.5f) / height) * spanY
        val row = py * width
        for (px in 0 until width) {
            val cr = cx + ((px + 0.5f) / width - 0.5f) * spanX
            var zr = 0f
            var zi = 0f
            var iter = 0
            while (iter < maxIter && zr * zr + zi * zi <= 16f) {
                val tmp = zr * zr - zi * zi + cr
                zi = 2f * zr * zi + ci
                zr = tmp
                iter++
            }
            val idx = row + px
            if (iter >= maxIter) {
                r[idx] = 0.02f * ca
                g[idx] = 0.02f * ca
                b[idx] = 0.04f * ca
            } else {
                val mag2 = (zr * zr + zi * zi).coerceAtLeast(1.0001f)
                val smooth = iter + 1f - (ln(0.5f * ln(mag2)) / ln(2f))
                val t = smooth * 0.12f
                r[idx] = (0.5f + 0.5f * cos(3.0f + t * 1.0f)) * node.colorR * ca
                g[idx] = (0.5f + 0.5f * cos(3.0f + t * 1.0f + 0.6f)) * node.colorG * ca
                b[idx] = (0.5f + 0.5f * cos(3.0f + t * 1.0f + 1.15f)) * node.colorB * ca
            }
            a[idx] = ca
        }
    }
    return applyGeneratorMaskAndBlend(node, FusionImage(width, height, r, g, b, a), effectMask, garbageMask)
}

/**
 * Physically inspired Rayleigh + Mie sky dome + sun disc & aureole generator.
 *
 * レイリー天頂散乱・ミー地平ヘイズ・太陽円盤と光冠を合成するプロシージャル青空ジェネレーター。
 */
internal fun FusionFlowEngine.evalDaySkyGenerator(
    node: FusionNode,
    width: Int,
    height: Int,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val count = width * height
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)
    val ca = node.colorA.coerceIn(0f, 1f)
    val aspect = width.toFloat() / height.coerceAtLeast(1).toFloat()
    val sunX = node.centerX
    val sunY = if (abs(node.centerY - 0.5f) < 1e-4f) 0.66f else node.centerY
    val turbidity = (node.glowStrength.coerceIn(0.05f, 2f))
    val sunWarmth = (1f - sunY.coerceIn(0f, 1f)).pow(1.4f)

    for (py in 0 until height) {
        val v = 1f - (py + 0.5f) / height
        val row = py * width
        val zenith = v.coerceIn(0f, 1f)
        val horizonHaze = (1f - zenith).pow(3.2f)
        for (px in 0 until width) {
            val u = (px + 0.5f) / width
            val dx = (u - sunX) * aspect
            val dy = v - sunY
            val sunDist = hypot(dx, dy)

            // Rayleigh zenith blue -> warm Mie horizon
            var sr = 0.09f * zenith + (0.62f + 0.35f * sunWarmth) * horizonHaze
            var sg = 0.28f * zenith + (0.68f - 0.12f * sunWarmth) * horizonHaze
            var sb = 0.78f * zenith + (0.82f - 0.42f * sunWarmth) * horizonHaze

            // Mie solar aureole & crisp solar disc
            val aureole = exp(-sunDist * (7f / turbidity.coerceAtLeast(0.2f))) * 0.55f * turbidity
            val disc = 1f - smoothstep(0.022f * node.size, 0.030f * node.size, sunDist)
            sr += aureole * 1.15f + disc * 1.4f
            sg += aureole * (0.92f - 0.25f * sunWarmth) + disc * 1.25f
            sb += aureole * (0.65f - 0.40f * sunWarmth) + disc * 0.95f

            // Ground below horizon v < 0.08
            if (v < 0.08f) {
                val gFade = smoothstep(0.06f, 0.085f, v)
                sr = sr * gFade + 0.08f * (1f - gFade)
                sg = sg * gFade + 0.09f * (1f - gFade)
                sb = sb * gFade + 0.11f * (1f - gFade)
            }

            val idx = row + px
            r[idx] = sr.coerceIn(0f, 1.5f) * node.colorR * ca
            g[idx] = sg.coerceIn(0f, 1.5f) * node.colorG * ca
            b[idx] = sb.coerceIn(0f, 1.5f) * node.colorB * ca
            a[idx] = ca
        }
    }
    return applyGeneratorMaskAndBlend(node, FusionImage(width, height, r, g, b, a), effectMask, garbageMask)
}

internal fun FusionFlowEngine.evalFastNoiseNode(
    node: FusionNode,
    width: Int,
    height: Int,
    frameIndex: Long,
    preMask: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val count = width * height
    val r = FloatArray(count)
    val g = FloatArray(count)
    val b = FloatArray(count)
    val a = FloatArray(count)

    val octaves = node.noiseDetail.coerceIn(1f, 8f)
    val intOct = octaves.toInt().coerceAtLeast(1)
    val fracOct = octaves - intOct
    val seetheZ = frameIndex.toFloat() * node.noiseSeetheRate + (node.extraParams["noiseSeethe"] ?: 0f)
    val baseFreq = (4f / node.size.coerceAtLeast(0.1f))
    val contrast = node.noiseContrast.coerceAtLeast(0f)
    val brightness = node.extraParams["noiseBrightness"] ?: 0f
    val ca = node.colorA.coerceIn(0f, 1f)
    val rad = (-node.angle * PI.toFloat()) / 180f
    val cosA = cos(rad)
    val sinA = sin(rad)

    for (y in 0 until height) {
        val dy = (y + 0.5f) / height - (1f - node.centerY)
        val row = y * width
        for (x in 0 until width) {
            val dx = (x + 0.5f) / width - node.centerX
            val nx = dx * cosA - dy * sinA + 0.5f
            val ny = dx * sinA + dy * cosA + 0.5f
            var amp = 1f
            var freq = baseFreq
            var sum = 0f
            var norm = 0f
            for (o in 0 until intOct) {
                sum += amp * valueNoise3D(nx * freq, ny * freq, seetheZ + o * 13.7f)
                norm += amp
                amp *= 0.5f
                freq *= 2f
            }
            if (fracOct > EPS) {
                sum += amp * fracOct * valueNoise3D(nx * freq, ny * freq, seetheZ + intOct * 13.7f)
                norm += amp * fracOct
            }

            var nVal = (sum / norm.coerceAtLeast(1e-5f))
            nVal = (0.5f + (nVal - 0.5f) * contrast + brightness).coerceIn(0f, 1f)

            val idx = row + x
            if (preMask != null) {
                val pm = sampleMaskAlpha(preMask, x, y, width, height)
                nVal = (nVal * pm).coerceIn(0f, 1f)
            }

            val outAlpha = nVal * ca
            r[idx] = node.colorR * outAlpha
            g[idx] = node.colorG * outAlpha
            b[idx] = node.colorB * outAlpha
            a[idx] = outAlpha
        }
    }

    val gen = FusionImage(width, height, r, g, b, a)
    return applyGeneratorMaskAndBlend(node, gen, effectMask, garbageMask)
}

/**
 * Real crisp anti-aliased `Text+ [Txt+]` typography via `android.graphics.Bitmap` + `Canvas` + `Paint`
 * (supporting multi-line `\n` text, Font Family, Bold, Italic, Size, Tracking, Line Spacing, H/V Alignment,
 * Write-On slicing, Element 4 Rounded Background Box `座布団`, Element 3 Drop Shadow behind strokes,
 * Element 5 Outer Outline double-border `二重縁取り` with `Paint.Join.ROUND`, Element 2 Inner Outline,
 * and Element 1 Fill), with a headless pure-Kotlin fallback when running in JVM unit tests!
 *
 * Android `Canvas`/`Paint` によるアンチエイリアス組版（角丸座布団・影・二重縁取り・内側縁取り・塗りの5層構造）と、
 * JVM単体テスト環境向けの純Kotlinフォールバックラスタライザを備えた `Text+` 実装。
 */
internal fun FusionFlowEngine.evalTextPlusNode(
    node: FusionNode,
    bgInput: FusionImage?,
    defaultWidth: Int,
    defaultHeight: Int,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val base = bgInput?.flattened()
    val w = (base?.width ?: defaultWidth).coerceAtLeast(1)
    val h = (base?.height ?: defaultHeight).coerceAtLeast(1)
    val count = w * h

    val r = base?.r?.copyOf() ?: FloatArray(count)
    val g = base?.g?.copyOf() ?: FloatArray(count)
    val b = base?.b?.copyOf() ?: FloatArray(count)
    val a = base?.a?.copyOf() ?: FloatArray(count)

    // Write-On character slicing (normalizing CRLF -> LF for multi-line text)
    val rawText = node.styledText.replace("\r\n", "\n")
    val woStart = node.textWriteOnStart.coerceIn(0f, 1f)
    val woEnd = node.textWriteOnEnd.coerceIn(0f, 1f)
    val loFrac = min(woStart, woEnd)
    val hiFrac = max(woStart, woEnd)
    val sIdx = floor(rawText.length * loFrac).toInt().coerceIn(0, rawText.length)
    val eIdx = ceil(rawText.length * hiFrac).toInt().coerceIn(sIdx, rawText.length)
    val visibleText = if (hiFrac <= EPS || sIdx >= eIdx) "" else rawText.substring(sIdx, eIdx)

    if (visibleText.any { !it.isWhitespace() } && w >= 1 && h >= 1) {
        val androidPixels = tryRenderAndroidTextPlus(node, visibleText, w, h)
        if (androidPixels != null) {
            val inv255 = 1f / 255f
            for (i in 0 until count) {
                val px = androidPixels[i]
                val tA = ((px ushr 24) and 0xFF) * inv255
                if (tA > EPS) {
                    // android.graphics.Bitmap ARGB_8888 getPixels returns unpremultiplied ARGB
                    val tR = ((px ushr 16) and 0xFF) * inv255 * tA
                    val tG = ((px ushr 8) and 0xFF) * inv255 * tA
                    val tB = (px and 0xFF) * inv255 * tA
                    r[i] = tR + r[i] * (1f - tA)
                    g[i] = tG + g[i] * (1f - tA)
                    b[i] = tB + b[i] * (1f - tA)
                    a[i] = (tA + a[i] * (1f - tA)).coerceIn(0f, 1f)
                }
            }
        } else {
            rasterizeFallbackTextPlus(node, visibleText, w, h, r, g, b, a)
        }
    }

    val rendered = FusionImage(w, h, r, g, b, a)
    return if (base != null) {
        applyCommonMaskAndBlend(node, base, rendered, effectMask, garbageMask)
    } else {
        applyGeneratorMaskAndBlend(node, rendered, effectMask, garbageMask)
    }
}

internal fun FusionFlowEngine.tryRenderAndroidTextPlus(
    node: FusionNode,
    visibleText: String,
    w: Int,
    h: Int
): IntArray? {
    return try {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) ?: return null
        val canvas = Canvas(bmp)
        val safeTextSize = (node.textSize.takeIf { it.isFinite() } ?: 0.08f).coerceIn(0.008f, 0.85f)
        val safeScale = (node.size.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(0.08f)
        val pxSize = (h * safeTextSize * safeScale * 1.35f).coerceAtLeast(6f)
        val resScale = (h / 1080f).coerceAtLeast(0.25f)

        val isItalic = (node.extraParams["textItalic"] ?: 0f) > 0.5f
        val tfStyle = when {
            node.textBold && isItalic -> Typeface.BOLD_ITALIC
            node.textBold -> Typeface.BOLD
            isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val familyName = when (node.textFontFamily.lowercase()) {
            "serif", "times", "georgia" -> "serif"
            "monospace", "mono", "courier" -> "monospace"
            else -> "sans-serif"
        }
        val typeface = Typeface.create(familyName, tfStyle)

        val masterAlpha = node.colorA.coerceIn(0f, 1f)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface
            this.textSize = pxSize
            this.style = Paint.Style.FILL
            this.strokeJoin = Paint.Join.ROUND
            this.strokeCap = Paint.Cap.ROUND
            this.letterSpacing = (node.textTracking - 1f).coerceIn(-0.4f, 2.0f) * 0.25f
            val aInt = (masterAlpha * 255f).roundToInt().coerceIn(0, 255)
            val rInt = (node.colorR.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val gInt = (node.colorG.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            val bInt = (node.colorB.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            this.color = (aInt shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
        }

        val alignH = (node.extraParams["textAlignH"] ?: 1f).roundToInt().coerceIn(0, 2) // 0=L, 1=C, 2=R
        val alignV = (node.extraParams["textAlignV"] ?: 1f).roundToInt().coerceIn(0, 2) // 0=Top, 1=Mid, 2=Bot
        val lineSpacing = (node.extraParams["textLineSpacing"] ?: 1.2f).coerceIn(0.6f, 3.0f)

        val lines = visibleText.split('\n')
        val lineHeight = pxSize * lineSpacing
        val totalBlockH = pxSize + (lines.size - 1) * lineHeight

        val cxPx = (node.centerX.takeIf { it.isFinite() } ?: 0.5f) * w
        val cyPx = (1f - (node.centerY.takeIf { it.isFinite() } ?: 0.5f)) * h
        val angleDeg = -(node.angle.takeIf { it.isFinite() } ?: 0f)

        canvas.save()
        canvas.translate(cxPx, cyPx)
        if (abs(angleDeg) > EPS) canvas.rotate(angleDeg)
        if (!node.useSizeAndAspect && abs(node.sizeY - node.size) > EPS) {
            canvas.scale(1f, (node.sizeY / node.size.coerceAtLeast(0.05f)).coerceIn(0.1f, 8f))
        }

        val startBaselineY = when (alignV) {
            0 -> pxSize * 0.82f
            2 -> -totalBlockH + pxSize * 0.82f
            else -> -totalBlockH * 0.5f + pxSize * 0.82f
        }

        val lineWidths = FloatArray(lines.size) { idx ->
            val line = lines[idx]
            if (line.isEmpty()) 0f else fillPaint.measureText(line)
        }
        val maxLineW = lineWidths.maxOrNull()?.coerceAtLeast(pxSize * 0.4f) ?: (pxSize * 0.4f)

        val innerStrokePx = when {
            node.textOutlineWidth > 0.5f -> (node.textOutlineWidth * resScale * 1.35f).coerceIn(1f, 36f)
            node.textOutlineWidth > EPS -> (node.textOutlineWidth * h * 0.12f + pxSize * node.textOutlineWidth * 0.5f).coerceIn(1f, 36f)
            else -> 0f
        }
        val outerStrokeDeltaPx = if (node.textOuterOutlineEnabled && node.textOuterOutlineWidth > EPS) {
            (node.textOuterOutlineWidth * resScale * 1.55f).coerceIn(1f, 48f)
        } else 0f
        val totalOuterStrokePx = if (outerStrokeDeltaPx > EPS) {
            innerStrokePx + outerStrokeDeltaPx * 2f
        } else {
            innerStrokePx
        }

        fun drawAllLines(p: Paint, offX: Float = 0f, offY: Float = 0f) {
            for ((idx, line) in lines.withIndex()) {
                if (line.isEmpty()) continue
                val lineW = lineWidths[idx]
                val x = when (alignH) {
                    0 -> 0f
                    2 -> -lineW
                    else -> -lineW * 0.5f
                }
                val y = startBaselineY + idx * lineHeight
                canvas.drawText(line, x + offX, y + offY, p)
            }
        }

        // 1. Element 4: Optional Rounded Background Box (`座布団`)
        if (node.textBackgroundEnabled && node.textBackgroundOpacity > EPS) {
            val bgRgb = parseHexColorRgb(node.textBackgroundColorHex, 0f, 0f, 0f)
            val bgAlpha = (node.textBackgroundOpacity.coerceIn(0f, 1f) * masterAlpha * 255f).roundToInt().coerceIn(0, 255)
            if (bgAlpha > 0) {
                val padX = node.textBackgroundPaddingX.coerceAtLeast(0f) * resScale
                val padY = node.textBackgroundPaddingY.coerceAtLeast(0f) * resScale
                val cornerR = node.textBackgroundCornerRadius.coerceAtLeast(0f) * resScale
                val strokePad = totalOuterStrokePx * 0.5f
                val boxLeft = when (alignH) {
                    0 -> 0f
                    2 -> -maxLineW
                    else -> -maxLineW * 0.5f
                } - strokePad - padX
                val boxRight = boxLeft + maxLineW + (strokePad + padX) * 2f
                val boxTop = startBaselineY - pxSize * 0.84f - strokePad - padY
                val boxBottom = startBaselineY + (lines.size - 1) * lineHeight + pxSize * 0.22f + strokePad + padY
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    val br = (bgRgb[0] * 255f).roundToInt().coerceIn(0, 255)
                    val bg = (bgRgb[1] * 255f).roundToInt().coerceIn(0, 255)
                    val bb = (bgRgb[2] * 255f).roundToInt().coerceIn(0, 255)
                    color = (bgAlpha shl 24) or (br shl 16) or (bg shl 8) or bb
                }
                canvas.drawRoundRect(RectF(boxLeft, boxTop, boxRight, boxBottom), cornerR, cornerR, bgPaint)
            }
        }

        // 2. Element 3: Drop Shadow pass (rendered BEHIND outer & inner strokes and fill!)
        if (node.textDropShadow) {
            val shadowPaint = Paint(fillPaint).apply {
                if (totalOuterStrokePx > EPS) {
                    style = Paint.Style.FILL_AND_STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = totalOuterStrokePx
                } else {
                    style = Paint.Style.FILL
                }
                val sa = (masterAlpha * 175f).roundToInt().coerceIn(0, 255)
                color = (sa shl 24) or 0x050508
            }
            val shOff = max(2f, pxSize * 0.068f + totalOuterStrokePx * 0.2f)
            drawAllLines(shadowPaint, shOff, shOff)
        }

        // 3. Element 5: Optional Outer Outline Double-Border (`二重縁取り`)
        if (outerStrokeDeltaPx > EPS) {
            val outerRgb = parseHexColorRgb(node.textOuterOutlineColorHex, 1f, 1f, 1f)
            val outerPaint = Paint(fillPaint).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                strokeWidth = totalOuterStrokePx
                val sa = (masterAlpha * 255f).roundToInt().coerceIn(0, 255)
                val sr = (outerRgb[0] * 255f).roundToInt().coerceIn(0, 255)
                val sg = (outerRgb[1] * 255f).roundToInt().coerceIn(0, 255)
                val sb = (outerRgb[2] * 255f).roundToInt().coerceIn(0, 255)
                color = (sa shl 24) or (sr shl 16) or (sg shl 8) or sb
            }
            drawAllLines(outerPaint)
        }

        // 4. Element 2: Optional Inner Outline Stroke pass (`Paint.Join.ROUND`)
        if (innerStrokePx > EPS) {
            val outRgb = parseHexColorRgb(node.textOutlineColorHex, 0f, 0f, 0f)
            val strokePaint = Paint(fillPaint).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                strokeWidth = innerStrokePx
                val sa = (masterAlpha * 255f).roundToInt().coerceIn(0, 255)
                val sr = (outRgb[0] * 255f).roundToInt().coerceIn(0, 255)
                val sg = (outRgb[1] * 255f).roundToInt().coerceIn(0, 255)
                val sb = (outRgb[2] * 255f).roundToInt().coerceIn(0, 255)
                color = (sa shl 24) or (sr shl 16) or (sg shl 8) or sb
            }
            drawAllLines(strokePaint)
        }

        // 5. Element 1: Primary Fill pass
        drawAllLines(fillPaint)
        canvas.restore()

        val out = IntArray(w * h)
        bmp.getPixels(out, 0, w, 0, 0, w, h)
        bmp.recycle()
        val anyDrawn = out.any { (it ushr 24) != 0 }
        if (anyDrawn) out else null
    } catch (_: Throwable) {
        null
    }
}

/**
 * Pure-Kotlin multi-line anti-aliased glyph rasterizer fallback (headless JUnit tests)
 * supporting Write-On, Tracking, Line Spacing, H/V Alignment, Bold/Italic, Background Box (`座布団`),
 * Outer Outline (`二重縁取り`), Inner Outline & Drop Shadow behind strokes.
 */
internal fun FusionFlowEngine.rasterizeFallbackTextPlus(
    node: FusionNode,
    visibleText: String,
    w: Int,
    h: Int,
    r: FloatArray,
    g: FloatArray,
    b: FloatArray,
    a: FloatArray
) {
    val safeTextSize = (node.textSize.takeIf { it.isFinite() } ?: 0.08f).coerceIn(0.02f, 0.8f)
    val safeScale = (node.size.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(0.1f)
    val resScale = (h / 1080f).coerceAtLeast(0.25f)
    val glyphPxH = (h * safeTextSize * safeScale).coerceAtLeast(7f)
    val glyphPxW = glyphPxH * (5f / 7f) * (if (node.textBold) 1.08f else 1f)
    val trackMul = node.textTracking.coerceIn(0.5f, 3.0f)
    val advancePx = glyphPxW * 1.22f * trackMul
    val lineSpacing = (node.extraParams["textLineSpacing"] ?: 1.2f).coerceIn(0.7f, 3.0f)
    val lineStepPx = glyphPxH * lineSpacing
    val lines = visibleText.split('\n')
    val maxLineChars = lines.maxOfOrNull { it.length } ?: 0
    if (maxLineChars <= 0) return

    val totalBlockW = maxLineChars * advancePx
    val totalBlockH = glyphPxH + (lines.size - 1) * lineStepPx

    val safeCenterX = node.centerX.takeIf { it.isFinite() } ?: 0.5f
    val safeCenterY = node.centerY.takeIf { it.isFinite() } ?: 0.5f
    val safeAngle = node.angle.takeIf { it.isFinite() } ?: 0f
    val cxPx = safeCenterX * w
    val cyPx = (1f - safeCenterY) * h
    val rad = (safeAngle * PI.toFloat()) / 180f
    val cosA = cos(rad)
    val sinA = sin(rad)
    val isItalic = (node.extraParams["textItalic"] ?: 0f) > 0.5f
    val alignH = (node.extraParams["textAlignH"] ?: 1f).roundToInt().coerceIn(0, 2)
    val alignV = (node.extraParams["textAlignV"] ?: 1f).roundToInt().coerceIn(0, 2)
    val yRatio = if (!node.useSizeAndAspect && abs(node.sizeY - node.size) > EPS) {
        (node.sizeY / node.size.coerceAtLeast(0.05f)).coerceIn(0.1f, 8f)
    } else {
        1f
    }

    val outOff = when {
        node.textOutlineWidth > 0.5f -> (node.textOutlineWidth * resScale * 0.85f).coerceIn(0.6f, 8f)
        node.textOutlineWidth > EPS -> (node.textOutlineWidth * glyphPxH * 0.45f).coerceIn(0f, 8f)
        else -> 0f
    }
    val outerDelta = if (node.textOuterOutlineEnabled && node.textOuterOutlineWidth > EPS) {
        (node.textOuterOutlineWidth * resScale * 0.9f).coerceIn(0.6f, 10f)
    } else 0f
    val totalOutOff = outOff + outerDelta
    val bgPadX = if (node.textBackgroundEnabled) node.textBackgroundPaddingX.coerceAtLeast(0f) * resScale else 0f
    val bgPadY = if (node.textBackgroundEnabled) node.textBackgroundPaddingY.coerceAtLeast(0f) * resScale else 0f
    val bgCornerR = node.textBackgroundCornerRadius.coerceAtLeast(0f) * resScale

    val blockOffX = when (alignH) {
        0 -> 0f
        2 -> -totalBlockW
        else -> -totalBlockW * 0.5f
    }
    val blockOffY = when (alignV) {
        0 -> 0f
        2 -> -totalBlockH
        else -> -totalBlockH * 0.5f
    }

    val pad = max(8f, glyphPxH * 0.25f + totalOutOff + max(bgPadX, bgPadY) + 4f)
    val boundHalf = hypot(totalBlockW + pad, totalBlockH * max(1f, yRatio) + pad) + 2f
    val minX = floor(cxPx - boundHalf).toInt().coerceIn(0, w - 1)
    val maxX = ceil(cxPx + boundHalf).toInt().coerceIn(0, w - 1)
    val minY = floor(cyPx - boundHalf).toInt().coerceIn(0, h - 1)
    val maxY = ceil(cyPx + boundHalf).toInt().coerceIn(0, h - 1)

    val ca = node.colorA.coerceIn(0f, 1f)
    val fgR = node.colorR * ca
    val fgG = node.colorG * ca
    val fgB = node.colorB * ca
    val outRgb = parseHexColorRgb(node.textOutlineColorHex, 0f, 0f, 0f)
    val outerRgb = parseHexColorRgb(node.textOuterOutlineColorHex, 1f, 1f, 1f)
    val bgRgb = parseHexColorRgb(node.textBackgroundColorHex, 0f, 0f, 0f)
    val bgOpacity = if (node.textBackgroundEnabled) node.textBackgroundOpacity.coerceIn(0f, 1f) * ca else 0f

    fun sampleTextBlockAt(localX: Float, localY: Float): Float {
        if (localY < 0f || localY >= totalBlockH) return 0f
        val lineIdx = (localY / lineStepPx).toInt()
        if (lineIdx !in lines.indices) return 0f
        val inLineY = localY - lineIdx * lineStepPx
        if (inLineY >= glyphPxH) return 0f
        val lineStr = lines[lineIdx]
        if (lineStr.isEmpty()) return 0f
        val lineW = lineStr.length * advancePx - (advancePx - glyphPxW)
        val lineStartX = when (alignH) {
            0 -> 0f
            2 -> totalBlockW - lineW
            else -> (totalBlockW - lineW) * 0.5f
        }
        val italicShift = if (isItalic) (0.5f - inLineY / glyphPxH) * glyphPxW * 0.28f else 0f
        val relX = localX - lineStartX - italicShift
        if (relX < 0f || relX >= lineW) return 0f
        val charIndex = (relX / advancePx).toInt()
        if (charIndex !in lineStr.indices) return 0f
        val inCharX = relX - charIndex * advancePx
        if (inCharX >= glyphPxW) return 0f
        val gx = (inCharX / glyphPxW) * 5f
        val gy = (inLineY / glyphPxH) * 7f
        var cov = sampleGlyph5x7(lineStr[charIndex], gx, gy)
        if (node.textBold && cov < 1f) {
            cov = max(cov, sampleGlyph5x7(lineStr[charIndex], gx - 0.35f, gy) * 0.85f)
        }
        return cov
    }

    fun sampleDilated(localX: Float, localY: Float, radius: Float): Float {
        if (radius <= 0.25f) return sampleTextBlockAt(localX, localY)
        val diag = radius * 0.7071f
        var m = sampleTextBlockAt(localX, localY)
        m = max(m, max(sampleTextBlockAt(localX - radius, localY), sampleTextBlockAt(localX + radius, localY)))
        m = max(m, max(sampleTextBlockAt(localX, localY - radius), sampleTextBlockAt(localX, localY + radius)))
        m = max(m, max(sampleTextBlockAt(localX - diag, localY - diag), sampleTextBlockAt(localX + diag, localY - diag)))
        m = max(m, max(sampleTextBlockAt(localX - diag, localY + diag), sampleTextBlockAt(localX + diag, localY + diag)))
        return m
    }

    val shOff = max(1.5f, glyphPxH * 0.07f + totalOutOff * 0.25f)
    val halfBoxW = totalBlockW * 0.5f + totalOutOff + bgPadX
    val halfBoxH = totalBlockH * 0.5f + totalOutOff + bgPadY
    val clampedCorner = min(bgCornerR, min(halfBoxW, halfBoxH))
    val boxCenterX = blockOffX + totalBlockW * 0.5f
    val boxCenterY = blockOffY + totalBlockH * 0.5f

    for (py in minY..maxY) {
        val dy = (py + 0.5f) - cyPx
        val row = py * w
        for (px in minX..maxX) {
            val dx = (px + 0.5f) - cxPx
            val rotX = dx * cosA - dy * sinA
            val rotY = (dx * sinA + dy * cosA) / yRatio
            val lx = rotX - blockOffX
            val ly = rotY - blockOffY
            val idx = row + px

            // 1. Rounded Background Box (`座布団`)
            if (bgOpacity > EPS) {
                val qx = abs(rotX - boxCenterX) - (halfBoxW - clampedCorner)
                val qy = abs(rotY - boxCenterY) - (halfBoxH - clampedCorner)
                val sdf = hypot(max(qx, 0f), max(qy, 0f)) + min(max(qx, qy), 0f) - clampedCorner
                if (sdf < 0.75f) {
                    val bCov = ((0.75f - sdf) / 1.5f).coerceIn(0f, 1f) * bgOpacity
                    if (bCov > EPS) {
                        r[idx] = bgRgb[0] * bCov + r[idx] * (1f - bCov)
                        g[idx] = bgRgb[1] * bCov + g[idx] * (1f - bCov)
                        b[idx] = bgRgb[2] * bCov + b[idx] * (1f - bCov)
                        a[idx] = (bCov + a[idx] * (1f - bCov)).coerceIn(0f, 1f)
                    }
                }
            }

            // 2. Drop Shadow behind strokes & fill
            if (node.textDropShadow) {
                val sCov = sampleDilated(lx - shOff, ly - shOff, totalOutOff) * 0.62f * ca
                if (sCov > EPS) {
                    r[idx] *= (1f - sCov)
                    g[idx] *= (1f - sCov)
                    b[idx] *= (1f - sCov)
                    a[idx] = (sCov + a[idx] * (1f - sCov)).coerceIn(0f, 1f)
                }
            }

            // 3. Outer Outline (`二重縁取り`)
            if (outerDelta > 0.25f) {
                val ooCov = sampleDilated(lx, ly, totalOutOff) * ca
                if (ooCov > EPS) {
                    r[idx] = outerRgb[0] * ooCov + r[idx] * (1f - ooCov)
                    g[idx] = outerRgb[1] * ooCov + g[idx] * (1f - ooCov)
                    b[idx] = outerRgb[2] * ooCov + b[idx] * (1f - ooCov)
                    a[idx] = (ooCov + a[idx] * (1f - ooCov)).coerceIn(0f, 1f)
                }
            }

            // 4. Inner Outline
            if (outOff > 0.25f) {
                val oCov = sampleDilated(lx, ly, outOff) * ca
                if (oCov > EPS) {
                    r[idx] = outRgb[0] * oCov + r[idx] * (1f - oCov)
                    g[idx] = outRgb[1] * oCov + g[idx] * (1f - oCov)
                    b[idx] = outRgb[2] * oCov + b[idx] * (1f - oCov)
                    a[idx] = (oCov + a[idx] * (1f - oCov)).coerceIn(0f, 1f)
                }
            }

            // 5. Primary Fill
            val cov = sampleTextBlockAt(lx, ly)
            if (cov > EPS) {
                val effA = cov * ca
                r[idx] = fgR * cov + r[idx] * (1f - effA)
                g[idx] = fgG * cov + g[idx] * (1f - effA)
                b[idx] = fgB * cov + b[idx] * (1f - effA)
                a[idx] = (effA + a[idx] * (1f - effA)).coerceIn(0f, 1f)
            }
        }
    }
}

internal fun FusionFlowEngine.evalPaintNode(
    node: FusionNode,
    input: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val w = input.width
    val h = input.height
    val r = input.r.copyOf()
    val g = input.g.copyOf()
    val b = input.b.copyOf()
    val a = input.a.copyOf()

    val paintMode = (node.extraParams["paintMode"] ?: 0f).roundToInt() // 0=Brush, 1=Clone, 2=WireRemoval
    val brushRadius = (node.maskBorderWidth.takeIf { it > 0.002f } ?: (node.blurSize * 0.004f + 0.025f)).coerceIn(0.005f, 0.25f)
    val soft = node.maskSoftEdge.coerceAtLeast(0.005f)
    val pts = if (node.polygonVertices.size >= 2) {
        node.polygonVertices
    } else {
        listOf(
            CurveControlPoint(node.centerX - 0.16f, node.centerY - 0.05f),
            CurveControlPoint(node.centerX, node.centerY + 0.06f),
            CurveControlPoint(node.centerX + 0.16f, node.centerY - 0.03f)
        )
    }
    val aspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
    val ca = node.colorA.coerceIn(0f, 1f)
    val cloneOffX = ((node.extraParams["cloneOffsetX"] ?: 0.08f) * w).roundToInt()
    val cloneOffY = ((node.extraParams["cloneOffsetY"] ?: 0.04f) * h).roundToInt()

    for (py in 0 until h) {
        val v = 1f - (py + 0.5f) / h
        val row = py * w
        for (px in 0 until w) {
            val u = (px + 0.5f) / w
            var minDist = Float.MAX_VALUE
            for (i in 0 until pts.size - 1) {
                val ax = pts[i].x; val ay = pts[i].y
                val bx = pts[i + 1].x; val by = pts[i + 1].y
                val ex = (bx - ax) * aspect
                val ey = by - ay
                val wx = (u - ax) * aspect
                val wy = v - ay
                val t = ((wx * ex + wy * ey) / (ex * ex + ey * ey).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
                val d = hypot(wx - ex * t, wy - ey * t)
                if (d < minDist) minDist = d
            }
            if (minDist < brushRadius + soft) {
                val cov = (1f - smoothstep(brushRadius - soft * 0.5f, brushRadius + soft * 0.5f, minDist)) * ca
                if (cov > EPS) {
                    val idx = row + px
                    when (paintMode) {
                        1 -> { // Clone brush
                            val sx = (px + cloneOffX).coerceIn(0, w - 1)
                            val sy = (py + cloneOffY).coerceIn(0, h - 1)
                            val sIdx = sy * w + sx
                            r[idx] += (input.r[sIdx] - r[idx]) * cov
                            g[idx] += (input.g[sIdx] - g[idx]) * cov
                            b[idx] += (input.b[sIdx] - b[idx]) * cov
                        }
                        2 -> { // Wire Removal bilateral neighbor average
                            val off = max(2, (brushRadius * h * 1.4f).roundToInt())
                            val s1 = py * w + (px - off).coerceIn(0, w - 1)
                            val s2 = py * w + (px + off).coerceIn(0, w - 1)
                            r[idx] += (0.5f * (input.r[s1] + input.r[s2]) - r[idx]) * cov
                            g[idx] += (0.5f * (input.g[s1] + input.g[s2]) - g[idx]) * cov
                            b[idx] += (0.5f * (input.b[s1] + input.b[s2]) - b[idx]) * cov
                        }
                        else -> { // Paint stroke
                            r[idx] = node.colorR * cov + r[idx] * (1f - cov)
                            g[idx] = node.colorG * cov + g[idx] * (1f - cov)
                            b[idx] = node.colorB * cov + b[idx] * (1f - cov)
                            a[idx] = (cov + a[idx] * (1f - cov)).coerceIn(0f, 1f)
                        }
                    }
                }
            }
        }
    }
    return applyCommonMaskAndBlend(node, input, FusionImage(w, h, r, g, b, a), effectMask, garbageMask)
}
