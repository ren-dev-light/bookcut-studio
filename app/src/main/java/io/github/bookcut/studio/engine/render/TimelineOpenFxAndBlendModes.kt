/**
 * Real-time CPU OpenFX pixel shaders, 2-clip cut-point video transitions & standalone fade envelopes,
 * separable box blur, 32-mode layer compositing (`CompositeMode`), and Luma/Alpha travel mattes.
 *
 * Shaders, Transitions & Compositing Stages:
 * - OpenFX Stack (`applyOpenFxStack`): Executes Directional/Zoom/Radial Spin Blurs, Glow/Halation,
 *   Vignette, Film Grain & Look, Chromatic Aberration, Mosaic Pixelate, Drop Shadow, Camera Shake,
 *   and Unsharp/Contrast Pop shaders directly on ARGB pixel buffers.
 * - Video Transitions (`blendTransitionPixels`): Supports Cross/Additive/Non-Additive/Dip-to-Color Dissolves,
 *   Iris/Clock/Linear/Edge/Venetian/Checkerboard Wipes, Push/Slide/Split/Zoom/Spin DVE transitions.
 * - 32-Mode Layer Blender (`compositeLayerInPlace`): Implements Porter-Duff alpha, separable blend modes
 *   (`Multiply`, `Screen`, `Overlay`, `SoftLight`, `HardLight`, `LinearLight`, `VividLight`, `PinLight`, etc.),
 *   non-separable HSL modes (`Hue`, `Saturation`, `Color`, `Luminosity`), and Luma/Alpha inverted/normal travel mattes.
 *
 * 日本語概要 (OpenFXピクセルシェーダ・トランジション合成・32種ブレンド＆トラベルマット):
 * - ブラー各種 (方向/ズーム/回転)、グロー/ハレーション、ビネット、フィルムグレイン、色収差、モザイク、ドロップシャドウ、
 *   カメラシェイク、シャープ/コントラスト強調などの OpenFX エフェクト群を ARGB バッファ上で直接実行します。
 * - クロス/加算/非加算ディゾルブ、ディップトゥカラー、各種ワイプ (アイリス/クロック/リニア/ベネチアン/チェッカーボード)、
 *   プッシュ/スライド/ズーム/スピン等の2クリップ間ビデオトランジションおよび単体フェードイン/アウトを合成します。
 * - さらに、32種類のレイヤー合成モード (`CompositeMode`) とルミナンス/アルファ・トラベルマット演算を提供します。
 */
package io.github.bookcut.studio.engine.render

import io.github.bookcut.studio.core.model.AppliedEffectInstance
import io.github.bookcut.studio.core.model.CompositeMode
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor.VideoTransitionWindow
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// =========================================================================
// REAL OPENFX PIXEL SHADERS (`clip.effects`) / OpenFX ピクセルシェーダ群
// =========================================================================

/**
 * Evaluates all enabled [AppliedEffectInstance] plugins on [clip] sequentially, blending each effect's
 * output by its animated `globalBlend` mix parameter.
 *
 * 日本語: クリップに適用された有効な全 OpenFX エフェクト ([AppliedEffectInstance]) を順番に評価し、
 * 各エフェクトの `globalBlend` パラメータに応じて元ピクセルとブレンドします。
 */
internal fun TimelineFrameCompositor.applyOpenFxStack(
    src: IntArray,
    w: Int,
    h: Int,
    clip: TimelineClip,
    timelineFrame: Long,
    localFrame: Long,
    safeFps: Double = 24.0
): IntArray {
    var cur = src
    val installedPkgs = resolveInstalledTemplatePackages()
    for (fx in clip.effects) {
        if (!fx.enabled) continue
        val amount = (fx.parameters["Amount"] ?: fx.parameters["Strength"] ?: fx.parameters["Radius"] ?: 0.5f)
            .takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.5f
        val blend = (fx.parameters["Blend"] ?: 1f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        if (amount <= 0.001f || blend <= 0.001f) continue

        val ografFxManifest = OgrafAndLottieEngine.findTemplateManifest(
            templateId = fx.effectId.removePrefix("OGraf:"),
            installedPackages = installedPkgs
        )
        if (ografFxManifest != null) {
            val clipDur = clip.durationFrames.coerceAtLeast(1L)
            val ografOut = OgrafAndLottieEngine.renderOgrafFrame(
                manifest = ografFxManifest,
                values = clip.ografValues.ifEmpty { ografFxManifest.defaultValuesMap() },
                scheduledActions = clip.ografScheduledActions.ifEmpty { ografFxManifest.buildInitialSchedule(clipDur, safeFps) },
                localFrame = localFrame,
                clipDurationFrames = clipDur,
                fps = safeFps,
                width = w,
                height = h,
                looping = clip.isLoopingGraphic,
                backgroundArgb = cur
            )
            val effMix = (amount * blend).coerceIn(0f, 1f)
            cur = if (effMix < 0.999f) {
                val mixed = IntArray(w * h)
                for (i in mixed.indices) {
                    mixed[i] = lerpArgb(cur[i], ografOut[i], effMix)
                }
                mixed
            } else {
                ografOut
            }
            continue
        }

        val key = "${fx.displayName} ${fx.effectId}".lowercase(Locale.US)
        val processed = when {
            key.contains("gaussian") -> {
                val r = (amount * min(w, h) * 0.035f).roundToInt().coerceIn(1, 40)
                val pass1 = separableBoxBlurArgb(cur, w, h, r)
                separableBoxBlurArgb(pass1, w, h, max(1, r / 2))
            }
            key.contains("box blur") || (key.contains("blur") && !key.contains("directional") && !key.contains("zoom") && !key.contains("radial") && !key.contains("prism") && !key.contains("mosaic")) -> {
                val r = (amount * min(w, h) * 0.045f).roundToInt().coerceIn(1, 48)
                separableBoxBlurArgb(cur, w, h, r)
            }
            key.contains("directional") -> applyDirectionalBlur(cur, w, h, amount, fx.parameters["Angle"] ?: 0f)
            key.contains("zoom blur") -> applyZoomBlur(cur, w, h, amount)
            key.contains("radial") -> applyRadialSpinBlur(cur, w, h, amount)
            key.contains("glow") || key.contains("light ray") || key.contains("halation") -> {
                val isHalation = key.contains("halation")
                val isRays = key.contains("ray")
                val thresh = (fx.parameters["Threshold"] ?: if (isHalation) 0.62f else 0.55f).coerceIn(0.05f, 0.98f)
                applyGlowOrHalation(cur, w, h, amount, thresh, isHalation, isRays)
            }
            key.contains("vignette") -> {
                val softness = (fx.parameters["Softness"] ?: 0.45f).coerceIn(0.05f, 1f)
                val roundness = (fx.parameters["Roundness"] ?: 0.8f).coerceIn(0.2f, 1.5f)
                applyVignetteShader(cur, w, h, amount, softness, roundness)
            }
            key.contains("film grain") || key.contains("film look") -> {
                applyFilmGrainAndLook(cur, w, h, amount, timelineFrame + localFrame, isFilmLook = key.contains("film look"))
            }
            key.contains("chromatic") || key.contains("prism") -> {
                applyChromaticAberration(cur, w, h, amount, isPrism = key.contains("prism"))
            }
            key.contains("mosaic") || key.contains("pixelate") -> {
                applyMosaicPixelate(cur, w, h, amount)
            }
            key.contains("drop shadow") || key.contains("shadow") -> {
                val offX = fx.parameters["Offset X"] ?: 0.025f
                val offY = fx.parameters["Offset Y"] ?: 0.03f
                applyDropShadowShader(cur, w, h, amount, offX, offY)
            }
            key.contains("camera shake") || key.contains("shake") -> {
                applyCameraShakeShader(cur, w, h, amount, timelineFrame)
            }
            key.contains("sharpen") || key.contains("contrast pop") -> {
                applyUnsharpOrContrastPop(cur, w, h, amount, isContrastPop = key.contains("contrast"))
            }
            else -> cur
        }

        cur = if (blend < 0.999f && processed !== cur) {
            val mixed = IntArray(w * h)
            for (i in mixed.indices) {
                mixed[i] = lerpArgb(cur[i], processed[i], blend)
            }
            mixed
        } else {
            processed
        }
    }
    return cur
}

internal fun TimelineFrameCompositor.applyDirectionalBlur(src: IntArray, w: Int, h: Int, amount: Float, angleDeg: Float): IntArray {
    val out = IntArray(w * h)
    val rad = Math.toRadians(angleDeg.toDouble())
    val maxSpan = amount * min(w, h) * 0.045f
    val dx = (cos(rad) * maxSpan).toFloat()
    val dy = (sin(rad) * maxSpan).toFloat()
    val taps = 9
    val half = taps / 2
    for (y in 0 until h) {
        val row = y * w
        for (x in 0 until w) {
            var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
            for (k in -half..half) {
                val f = k.toFloat() / half.toFloat()
                val sx = (x + dx * f).roundToInt().coerceIn(0, w - 1)
                val sy = (y + dy * f).roundToInt().coerceIn(0, h - 1)
                val px = src[sy * w + sx]
                sumA += (px ushr 24) and 0xFF
                sumR += (px ushr 16) and 0xFF
                sumG += (px ushr 8) and 0xFF
                sumB += px and 0xFF
            }
            out[row + x] = ((sumA / taps) shl 24) or ((sumR / taps) shl 16) or ((sumG / taps) shl 8) or (sumB / taps)
        }
    }
    return out
}

internal fun TimelineFrameCompositor.applyZoomBlur(src: IntArray, w: Int, h: Int, amount: Float): IntArray {
    val out = IntArray(w * h)
    val cx = w * 0.5f
    val cy = h * 0.5f
    val strength = amount * 0.22f
    val taps = 7
    for (y in 0 until h) {
        val vy = y - cy
        val row = y * w
        for (x in 0 until w) {
            val vx = x - cx
            var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
            for (t in 0 until taps) {
                val s = 1f - strength * (t.toFloat() / (taps - 1).toFloat())
                val sx = (cx + vx * s).roundToInt().coerceIn(0, w - 1)
                val sy = (cy + vy * s).roundToInt().coerceIn(0, h - 1)
                val px = src[sy * w + sx]
                sumA += (px ushr 24) and 0xFF
                sumR += (px ushr 16) and 0xFF
                sumG += (px ushr 8) and 0xFF
                sumB += px and 0xFF
            }
            out[row + x] = ((sumA / taps) shl 24) or ((sumR / taps) shl 16) or ((sumG / taps) shl 8) or (sumB / taps)
        }
    }
    return out
}

internal fun TimelineFrameCompositor.applyRadialSpinBlur(src: IntArray, w: Int, h: Int, amount: Float): IntArray {
    val out = IntArray(w * h)
    val cx = w * 0.5f
    val cy = h * 0.5f
    val maxAngle = amount * 0.20f
    val taps = 7
    val half = taps / 2
    val cosTab = FloatArray(taps)
    val sinTab = FloatArray(taps)
    for (i in 0 until taps) {
        val ang = ((i - half).toFloat() / half.toFloat()) * maxAngle
        cosTab[i] = cos(ang)
        sinTab[i] = sin(ang)
    }
    for (y in 0 until h) {
        val dy = y - cy
        val row = y * w
        for (x in 0 until w) {
            val dx = x - cx
            var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
            for (i in 0 until taps) {
                val sx = (cx + dx * cosTab[i] - dy * sinTab[i]).roundToInt().coerceIn(0, w - 1)
                val sy = (cy + dx * sinTab[i] + dy * cosTab[i]).roundToInt().coerceIn(0, h - 1)
                val px = src[sy * w + sx]
                sumA += (px ushr 24) and 0xFF
                sumR += (px ushr 16) and 0xFF
                sumG += (px ushr 8) and 0xFF
                sumB += px and 0xFF
            }
            out[row + x] = ((sumA / taps) shl 24) or ((sumR / taps) shl 16) or ((sumG / taps) shl 8) or (sumB / taps)
        }
    }
    return out
}

internal fun TimelineFrameCompositor.applyGlowOrHalation(
    src: IntArray,
    w: Int,
    h: Int,
    amount: Float,
    threshold: Float,
    isHalation: Boolean,
    isLightRays: Boolean
): IntArray {
    val bright = IntArray(w * h)
    val thresh255 = (threshold * 255f).roundToInt().coerceIn(1, 250)
    val invSpan = 1f / (255 - thresh255).coerceAtLeast(1).toFloat()
    for (i in src.indices) {
        val px = src[i]
        val r = (px ushr 16) and 0xFF
        val g = (px ushr 8) and 0xFF
        val b = px and 0xFF
        val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b)
        if (luma > thresh255) {
            val gain = ((luma - thresh255) * invSpan).coerceIn(0f, 1f)
            val br = (r * gain * (if (isHalation) 1.0f else 1.0f)).roundToInt().coerceIn(0, 255)
            val bg = (g * gain * (if (isHalation) 0.36f else 1.0f)).roundToInt().coerceIn(0, 255)
            val bb = (b * gain * (if (isHalation) 0.16f else 1.0f)).roundToInt().coerceIn(0, 255)
            bright[i] = (0xFF shl 24) or (br shl 16) or (bg shl 8) or bb
        }
    }
    val radius = (max(2f, min(w, h) * (0.018f + amount * 0.035f))).roundToInt().coerceIn(2, 48)
    val blurred = if (isLightRays) {
        applyZoomBlur(separableBoxBlurArgb(bright, w, h, max(2, radius / 2)), w, h, (amount * 1.4f).coerceAtMost(1f))
    } else {
        separableBoxBlurArgb(bright, w, h, radius)
    }
    val out = IntArray(w * h)
    val glowGain = amount * 1.35f
    for (i in src.indices) {
        val base = src[i]
        val gl = blurred[i]
        val a = (base ushr 24) and 0xFF
        val r = min(255, ((base ushr 16) and 0xFF) + (((gl ushr 16) and 0xFF) * glowGain).roundToInt())
        val g = min(255, ((base ushr 8) and 0xFF) + (((gl ushr 8) and 0xFF) * glowGain).roundToInt())
        val b = min(255, (base and 0xFF) + ((gl and 0xFF) * glowGain).roundToInt())
        out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
    }
    return out
}

internal fun TimelineFrameCompositor.applyVignetteShader(
    src: IntArray,
    w: Int,
    h: Int,
    amount: Float,
    softness: Float,
    roundness: Float
): IntArray {
    val out = IntArray(w * h)
    val innerR = (1f - amount * 0.55f).coerceIn(0.15f, 0.95f)
    val outerR = (innerR + softness.coerceAtLeast(0.08f)).coerceAtLeast(innerR + 0.05f)
    for (y in 0 until h) {
        val ny = (((y + 0.5f) / h.toFloat()) - 0.5f) * 2f / roundness
        val row = y * w
        for (x in 0 until w) {
            val nx = (((x + 0.5f) / w.toFloat()) - 0.5f) * 2f
            val dist = hypot(nx, ny)
            val u = ((dist - innerR) / (outerR - innerR)).coerceIn(0f, 1f)
            val falloff = 1f - amount * (u * u * (3f - 2f * u))
            val px = src[row + x]
            val a = (px ushr 24) and 0xFF
            val r = (((px ushr 16) and 0xFF) * falloff).roundToInt().coerceIn(0, 255)
            val g = (((px ushr 8) and 0xFF) * falloff).roundToInt().coerceIn(0, 255)
            val b = ((px and 0xFF) * falloff).roundToInt().coerceIn(0, 255)
            out[row + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return out
}

internal fun TimelineFrameCompositor.applyFilmGrainAndLook(
    src: IntArray,
    w: Int,
    h: Int,
    amount: Float,
    frameSeed: Long,
    isFilmLook: Boolean
): IntArray {
    val out = IntArray(w * h)
    val amp = amount * (if (isFilmLook) 18f else 30f)
    val baseSeed = (frameSeed * 73856093L).toInt() xor 0x5A17C3
    for (i in src.indices) {
        val px = src[i]
        val a = (px ushr 24) and 0xFF
        var r = ((px ushr 16) and 0xFF).toFloat()
        var g = ((px ushr 8) and 0xFF).toFloat()
        var b = (px and 0xFF).toFloat()

        if (isFilmLook) {
            var nr = r / 255f
            var ng = g / 255f
            var nb = b / 255f
            val sMix = (amount * 0.55f).coerceIn(0f, 1f)
            nr = nr * (1f - sMix) + (nr * nr * (3f - 2f * nr)) * sMix
            ng = ng * (1f - sMix) + (ng * ng * (3f - 2f * ng)) * sMix
            nb = nb * (1f - sMix) + (nb * nb * (3f - 2f * nb)) * sMix
            val luma = 0.2126f * nr + 0.7152f * ng + 0.0722f * nb
            // Filmic warm highlights + cool shadows split-tone
            nr = (nr + amount * 0.05f * luma - amount * 0.02f * (1f - luma)).coerceIn(0f, 1f)
            nb = (nb - amount * 0.04f * luma + amount * 0.045f * (1f - luma)).coerceIn(0f, 1f)
            r = nr * 255f
            g = ng * 255f
            b = nb * 255f
        }

        var hash = baseSeed xor (i * 19349663)
        hash = hash xor (hash ushr 13)
        hash *= 1274126177
        hash = hash xor (hash ushr 16)
        val noiseNorm = ((hash and 0xFFFF) / 32767.5f) - 1f
        val midWeight = 1f - 0.45f * abs(((r + g + b) / (3f * 255f)) * 2f - 1f)
        val grain = noiseNorm * amp * midWeight

        val outR = (r + grain).roundToInt().coerceIn(0, 255)
        val outG = (g + grain * 0.96f).roundToInt().coerceIn(0, 255)
        val outB = (b + grain * 1.05f).roundToInt().coerceIn(0, 255)
        out[i] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
    }
    return out
}

internal fun TimelineFrameCompositor.applyChromaticAberration(
    src: IntArray,
    w: Int,
    h: Int,
    amount: Float,
    isPrism: Boolean
): IntArray {
    val out = IntArray(w * h)
    val cx = w * 0.5f
    val cy = h * 0.5f
    val shift = amount * (if (isPrism) 0.045f else 0.024f)
    val scaleR = 1f - shift
    val scaleB = 1f + shift
    for (y in 0 until h) {
        val dy = y - cy
        val row = y * w
        for (x in 0 until w) {
            val dx = x - cx
            val base = src[row + x]
            val rx = (cx + dx * scaleR).roundToInt().coerceIn(0, w - 1)
            val ry = (cy + dy * scaleR).roundToInt().coerceIn(0, h - 1)
            val bx = (cx + dx * scaleB).roundToInt().coerceIn(0, w - 1)
            val by = (cy + dy * scaleB).roundToInt().coerceIn(0, h - 1)
            val a = (base ushr 24) and 0xFF
            val r = (src[ry * w + rx] ushr 16) and 0xFF
            val g = (base ushr 8) and 0xFF
            val b = src[by * w + bx] and 0xFF
            out[row + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return out
}

internal fun TimelineFrameCompositor.applyMosaicPixelate(src: IntArray, w: Int, h: Int, amount: Float): IntArray {
    val block = (2 + (amount * min(w, h) * 0.065f).roundToInt()).coerceAtLeast(2)
    val out = IntArray(w * h)
    var by = 0
    while (by < h) {
        val yEnd = min(h, by + block)
        var bx = 0
        while (bx < w) {
            val xEnd = min(w, bx + block)
            var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
            var cnt = 0
            for (yy in by until yEnd) {
                val rOff = yy * w
                for (xx in bx until xEnd) {
                    val px = src[rOff + xx]
                    sumA += (px ushr 24) and 0xFF
                    sumR += (px ushr 16) and 0xFF
                    sumG += (px ushr 8) and 0xFF
                    sumB += px and 0xFF
                    cnt++
                }
            }
            val avg = if (cnt > 0) {
                ((sumA / cnt) shl 24) or ((sumR / cnt) shl 16) or ((sumG / cnt) shl 8) or (sumB / cnt)
            } else 0xFF000000.toInt()
            for (yy in by until yEnd) {
                val rOff = yy * w
                for (xx in bx until xEnd) {
                    out[rOff + xx] = avg
                }
            }
            bx += block
        }
        by += block
    }
    return out
}

internal fun TimelineFrameCompositor.applyDropShadowShader(
    src: IntArray,
    w: Int,
    h: Int,
    amount: Float,
    offsetXNorm: Float,
    offsetYNorm: Float
): IntArray {
    val dx = (offsetXNorm * w).roundToInt()
    val dy = (offsetYNorm * h).roundToInt()
    val shadowAlphaMask = IntArray(w * h)
    val shadowOpacity = (amount * 0.85f).coerceIn(0f, 1f)
    for (y in 0 until h) {
        val sy = y - dy
        if (sy !in 0 until h) continue
        val dstRow = y * w
        val srcRow = sy * w
        for (x in 0 until w) {
            val sx = x - dx
            if (sx !in 0 until w) continue
            val a = (((src[srcRow + sx] ushr 24) and 0xFF) * shadowOpacity).roundToInt().coerceIn(0, 255)
            shadowAlphaMask[dstRow + x] = a shl 24
        }
    }
    val blurR = (max(1f, min(w, h) * 0.015f * amount)).roundToInt().coerceIn(1, 24)
    val blurredShadow = separableBoxBlurArgb(shadowAlphaMask, w, h, blurR)
    val out = blurredShadow.copyOf()
    compositeLayerInPlace(out, src, CompositeMode.NORMAL, 1f)
    return out
}

internal fun TimelineFrameCompositor.applyCameraShakeShader(
    src: IntArray,
    w: Int,
    h: Int,
    amount: Float,
    timelineFrame: Long
): IntArray {
    val t = timelineFrame.toDouble()
    val maxShiftX = w * 0.032f * amount
    val maxShiftY = h * 0.032f * amount
    val shiftX = (sin(t * 0.73) * 0.65 + sin(t * 1.97 + 1.3) * 0.35).toFloat() * maxShiftX
    val shiftY = (cos(t * 0.89 + 0.4) * 0.65 + sin(t * 2.31) * 0.35).toFloat() * maxShiftY
    val rotRad = ((sin(t * 0.61) * 0.025) * amount).toFloat()
    val safeZoom = 1f + 0.075f * amount
    val invZ = 1f / safeZoom
    val cosA = cos(-rotRad)
    val sinA = sin(-rotRad)
    val cx = w * 0.5f
    val cy = h * 0.5f
    val out = IntArray(w * h)
    for (y in 0 until h) {
        val dy = y - cy - shiftY
        val row = y * w
        for (x in 0 until w) {
            val dx = x - cx - shiftX
            val sx = ((dx * cosA - dy * sinA) * invZ + cx).roundToInt().coerceIn(0, w - 1)
            val sy = ((dx * sinA + dy * cosA) * invZ + cy).roundToInt().coerceIn(0, h - 1)
            out[row + x] = src[sy * w + sx]
        }
    }
    return out
}

internal fun TimelineFrameCompositor.applyUnsharpOrContrastPop(
    src: IntArray,
    w: Int,
    h: Int,
    amount: Float,
    isContrastPop: Boolean
): IntArray {
    val radius = if (isContrastPop) {
        (min(w, h) * 0.014f).roundToInt().coerceIn(2, 14)
    } else {
        1
    }
    val blurred = separableBoxBlurArgb(src, w, h, radius)
    val out = IntArray(w * h)
    val gain = amount * (if (isContrastPop) 1.15f else 1.65f)
    for (i in src.indices) {
        val c = src[i]
        val bPx = blurred[i]
        val a = (c ushr 24) and 0xFF
        val cr = (c ushr 16) and 0xFF
        val cg = (c ushr 8) and 0xFF
        val cb = c and 0xFF
        val r = (cr + (cr - ((bPx ushr 16) and 0xFF)) * gain).roundToInt().coerceIn(0, 255)
        val g = (cg + (cg - ((bPx ushr 8) and 0xFF)) * gain).roundToInt().coerceIn(0, 255)
        val b = (cb + (cb - (bPx and 0xFF)) * gain).roundToInt().coerceIn(0, 255)
        out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
    }
    return out
}

// =========================================================================
// 2-CLIP TRANSITIONS & STANDALONE CLIP FADES / 2クリップ間トランジション＆単体フェード合成
// =========================================================================

internal fun TimelineFrameCompositor.buildTrackVideoTransitions(trackClips: List<TimelineClip>): List<VideoTransitionWindow> {
    if (trackClips.size < 2) return emptyList()
    val windows = ArrayList<VideoTransitionWindow>()
    for (i in 0 until trackClips.size - 1) {
        val clipA = trackClips[i]
        val clipB = trackClips[i + 1]
        if (abs(clipA.recordEndFrame - clipB.recordStartFrame) > 1L) continue
        val spec = clipB.startTransition ?: clipA.endTransition ?: continue
        val d = spec.durationFrames.coerceAtLeast(2L)
        val cut = clipB.recordStartFrame
        val alignLower = spec.alignment.trim().lowercase(Locale.US)
        val (winStart, winEnd) = when {
            alignLower == "left" || alignLower.startsWith("start") -> cut to (cut + d)
            alignLower == "right" || alignLower.startsWith("end") -> (cut - d) to cut
            else -> (cut - d / 2L) to (cut - d / 2L + d)
        }
        val effOutClip = if (clipA.endTransition == null) clipA.copy(endTransition = spec) else clipA
        val effInClip = if (clipB.startTransition == null) clipB.copy(startTransition = spec) else clipB
        windows.add(VideoTransitionWindow(effOutClip, effInClip, spec, winStart, winEnd, d))
    }
    return windows
}

internal fun TimelineFrameCompositor.evaluateVideoFadeEnvelope(linearT: Float, curve: Float): Float {
    val u = linearT.coerceIn(0f, 1f)
    val c = (if (curve.isFinite()) curve else 0f).coerceIn(-1f, 1f)
    return when {
        c < -0.05f -> {
            // < 0 = Logarithmic (fast convex rise)
            val amt = (-c).coerceIn(0f, 1f)
            val logCurve = sin(u * (PI * 0.5)).toFloat()
            u * (1f - amt) + logCurve * amt
        }
        c > 0.05f -> {
            // > 0 = S-Curve (3u^2 - 2u^3)
            val amt = c.coerceIn(0f, 1f)
            val scurve = u * u * (3f - 2f * u)
            u * (1f - amt) + scurve * amt
        }
        else -> u // 0 = Linear
    }.coerceIn(0f, 1f)
}

internal fun TimelineFrameCompositor.computeStandaloneClipFadeAlpha(
    clip: TimelineClip,
    frameIndex: Long,
    hasTouchingPrev: Boolean,
    hasTouchingNext: Boolean,
    allowStartFade: Boolean = true,
    allowEndFade: Boolean = true
): Float {
    var alpha = 1f
    if (allowStartFade) {
        val startTrans = clip.startTransition
        if (!hasTouchingPrev && startTrans != null) {
            val dIn = startTrans.durationFrames.coerceAtLeast(1L)
            if (frameIndex < clip.recordStartFrame + dIn) {
                val p = ((frameIndex - clip.recordStartFrame).toFloat() / dIn.toFloat()).coerceIn(0f, 1f)
                alpha *= p
            }
        } else if (startTrans == null && clip.properties.fadeInFrames > 0L) {
            val dIn = clip.properties.fadeInFrames.coerceAtLeast(1L)
            if (frameIndex < clip.recordStartFrame + dIn) {
                val u = ((frameIndex - clip.recordStartFrame).toFloat() / dIn.toFloat()).coerceIn(0f, 1f)
                alpha *= evaluateVideoFadeEnvelope(u, clip.properties.fadeInCurve)
            }
        }
    }
    if (allowEndFade) {
        val endTrans = clip.endTransition
        if (!hasTouchingNext && endTrans != null) {
            val dOut = endTrans.durationFrames.coerceAtLeast(1L)
            val fadeOutStart = clip.recordEndFrame - dOut
            if (frameIndex >= fadeOutStart) {
                val p = ((frameIndex - fadeOutStart + 1L).toFloat() / dOut.toFloat()).coerceIn(0f, 1f)
                alpha *= (1f - p).coerceIn(0f, 1f)
            }
        } else if (endTrans == null && clip.properties.fadeOutFrames > 0L) {
            val dOut = clip.properties.fadeOutFrames.coerceAtLeast(1L)
            val fadeOutStart = clip.recordEndFrame - dOut
            if (frameIndex >= fadeOutStart) {
                val u = ((clip.recordEndFrame - 1L - frameIndex).toFloat() / dOut.toFloat()).coerceIn(0f, 1f)
                alpha *= evaluateVideoFadeEnvelope(u, clip.properties.fadeOutCurve)
            }
        }
    }
    return alpha.coerceIn(0f, 1f)
}

internal fun TimelineFrameCompositor.compositeOverOpaqueBlackInPlace(pixels: IntArray) {
    for (i in pixels.indices) {
        val px = pixels[i]
        val a = px ushr 24
        if (a == 255) continue
        if (a == 0) {
            pixels[i] = 0xFF000000.toInt()
        } else {
            val r = ((px ushr 16) and 0xFF) * a + 128
            val g = ((px ushr 8) and 0xFF) * a + 128
            val b = (px and 0xFF) * a + 128
            val outR = (r + (r ushr 8)) ushr 8
            val outG = (g + (g ushr 8)) ushr 8
            val outB = (b + (b ushr 8)) ushr 8
            pixels[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
        }
    }
}

internal fun TimelineFrameCompositor.applyClipOpacityToAlphaInPlace(
    pixels: IntArray,
    clip: TimelineClip,
    timelineFrame: Long
) {
    if (!clip.properties.compositeEnabled) return
    val opPct = evaluateClipKeyframedValue(clip, "opacity", clip.properties.opacity, timelineFrame)
    val op = (opPct / 100f).coerceIn(0f, 1f)
    if (op < 0.999f) {
        multiplyPixelAlphaInPlace(pixels, op)
    }
}

internal fun TimelineFrameCompositor.multiplyPixelAlphaInPlace(pixels: IntArray, factor: Float) {
    val f = factor.coerceIn(0f, 1f)
    if (f >= 0.999f) return
    if (f <= 0.0005f) {
        for (i in pixels.indices) {
            pixels[i] = pixels[i] and 0x00FFFFFF
        }
        return
    }
    for (i in pixels.indices) {
        val px = pixels[i]
        val a = (((px ushr 24) and 0xFF) * f).roundToInt().coerceIn(0, 255)
        pixels[i] = (a shl 24) or (px and 0x00FFFFFF)
    }
}

/**
 * Composites outgoing pixels ([outPx]) and incoming pixels ([inPx]) at normalized progress `t in [0, 1]`
 * across Dissolve, Dip-to-Color, Iris/Clock/Linear/Venetian/Checkerboard Wipe, Push, Slide, Split, Zoom,
 * and Spin transition types.
 *
 * 日本語: 先行クリップ ([outPx]) と後続クリップ ([inPx]) を正規化進行度 `t in [0, 1]` でトランジション合成します
 * (ディゾルブ各種、ディップトゥカラー、アイリス/クロック/リニア/ベネチアン/チェッカーボード等のワイプ、プッシュ/スライド/ズーム/スピンに対応)。
 */
internal fun TimelineFrameCompositor.blendTransitionPixels(
    outgoing: IntArray,
    incoming: IntArray,
    w: Int,
    h: Int,
    transitionType: String,
    progress: Float,
    dipColorHex: Long = 0xFF000000L,
    borderWidth: Float = 0f,
    borderFeather: Float = 0f,
    ease: String = "None",
    direction: String = "Left",
    reverse: Boolean = false
): IntArray {
    val rawT = progress.coerceIn(0f, 1f)
    val easeLower = ease.trim().lowercase(Locale.US)
    val easedT = when {
        easeLower.contains("in") && easeLower.contains("out") -> rawT * rawT * (3f - 2f * rawT)
        easeLower == "in" || easeLower == "ease in" -> rawT * rawT
        easeLower == "out" || easeLower == "ease out" -> 1f - (1f - rawT) * (1f - rawT)
        else -> rawT
    }.coerceIn(0f, 1f)
    val lower = transitionType.lowercase(Locale.US)
    val isSpatialTransition = lower.contains("push") ||
        lower.contains("slide") ||
        lower.contains("wipe") ||
        lower.contains("iris") ||
        lower.contains("oval") ||
        lower.contains("circle") ||
        lower.contains("diamond") ||
        lower.contains("barn") ||
        lower.contains("split")
    val t = if (reverse && !isSpatialTransition) (1f - easedT).coerceIn(0f, 1f) else easedT

    val count = w * h
    if (outgoing.size < count || incoming.size < count) return incoming.copyOf()

    val safeBorderW = borderWidth.takeIf { it.isFinite() && it > 0.05f } ?: 0f
    val safeBorderFeather = borderFeather.takeIf { it.isFinite() && it > 0f } ?: 0f
    val hasActiveBorder = safeBorderW > 0f && t in 0.002f..0.998f
    val borderArgb = (0xFF shl 24) or (dipColorHex.toInt() and 0x00FFFFFF)
    val dirNorm = direction.trim().lowercase(Locale.US)

    if (lower.contains("push") || lower.contains("slide")) {
        val isPush = lower.contains("push")
        val effDir = when {
            dirNorm == "right" -> if (reverse) "left" else "right"
            dirNorm == "up" -> if (reverse) "down" else "up"
            dirNorm == "down" -> if (reverse) "up" else "down"
            else -> if (reverse) "right" else "left"
        }
        val out = IntArray(count)
        val borderHalfPx = if (hasActiveBorder) {
            max(1f, safeBorderW * (min(w, h).toFloat() / 1080f).coerceAtLeast(0.35f) * 1.5f)
        } else {
            0f
        }
        val bSoftPx = max(0.5f, (safeBorderFeather / 100f) * min(w, h).toFloat() * 0.12f)

        if (effDir == "up" || effDir == "down") {
            val shiftY = (t * h.toFloat()).roundToInt().coerceIn(0, h)
            val splitRow = if (effDir == "up") (h - shiftY).coerceIn(0, h) else shiftY
            for (y in 0 until h) {
                val row = y * w
                val d = abs((y + 0.5f) - splitRow.toFloat())
                val bMix = if (borderHalfPx > 0f && d <= borderHalfPx + bSoftPx) {
                    if (d <= borderHalfPx) 1f else ((borderHalfPx + bSoftPx - d) / bSoftPx).coerceIn(0f, 1f)
                } else 0f
                if (effDir == "up") {
                    if (y < splitRow) {
                        val srcOutY = if (isPush) (y + shiftY).coerceIn(0, h - 1) else y
                        val sRow = srcOutY * w
                        for (x in 0 until w) {
                            var px = outgoing[sRow + x]
                            if (bMix > 0f) px = lerpArgb(px, borderArgb, bMix)
                            out[row + x] = px
                        }
                    } else {
                        val srcInY = (y - splitRow).coerceIn(0, h - 1)
                        val sRow = srcInY * w
                        for (x in 0 until w) {
                            var px = incoming[sRow + x]
                            if (bMix > 0f) px = lerpArgb(px, borderArgb, bMix)
                            out[row + x] = px
                        }
                    }
                } else {
                    if (y < splitRow) {
                        val srcInY = (h - splitRow + y).coerceIn(0, h - 1)
                        val sRow = srcInY * w
                        for (x in 0 until w) {
                            var px = incoming[sRow + x]
                            if (bMix > 0f) px = lerpArgb(px, borderArgb, bMix)
                            out[row + x] = px
                        }
                    } else {
                        val srcOutY = if (isPush) (y - shiftY).coerceIn(0, h - 1) else y
                        val sRow = srcOutY * w
                        for (x in 0 until w) {
                            var px = outgoing[sRow + x]
                            if (bMix > 0f) px = lerpArgb(px, borderArgb, bMix)
                            out[row + x] = px
                        }
                    }
                }
            }
            return out
        }

        val shiftX = (t * w.toFloat()).roundToInt().coerceIn(0, w)
        val splitCol = if (effDir == "right") shiftX else (w - shiftX).coerceIn(0, w)
        for (y in 0 until h) {
            val row = y * w
            if (effDir == "right") {
                for (x in 0 until splitCol) {
                    val srcInX = (w - splitCol + x).coerceIn(0, w - 1)
                    var px = incoming[row + srcInX]
                    if (borderHalfPx > 0f) {
                        val d = abs((x + 0.5f) - splitCol.toFloat())
                        if (d <= borderHalfPx + bSoftPx) {
                            val bMix = if (d <= borderHalfPx) 1f else ((borderHalfPx + bSoftPx - d) / bSoftPx).coerceIn(0f, 1f)
                            px = lerpArgb(px, borderArgb, bMix)
                        }
                    }
                    out[row + x] = px
                }
                for (x in splitCol until w) {
                    val srcOutX = if (isPush) (x - shiftX).coerceIn(0, w - 1) else x
                    var px = outgoing[row + srcOutX]
                    if (borderHalfPx > 0f) {
                        val d = abs((x + 0.5f) - splitCol.toFloat())
                        if (d <= borderHalfPx + bSoftPx) {
                            val bMix = if (d <= borderHalfPx) 1f else ((borderHalfPx + bSoftPx - d) / bSoftPx).coerceIn(0f, 1f)
                            px = lerpArgb(px, borderArgb, bMix)
                        }
                    }
                    out[row + x] = px
                }
            } else {
                for (x in 0 until splitCol) {
                    val srcOutX = if (isPush) (x + shiftX).coerceIn(0, w - 1) else x
                    var px = outgoing[row + srcOutX]
                    if (borderHalfPx > 0f) {
                        val d = abs((x + 0.5f) - splitCol.toFloat())
                        if (d <= borderHalfPx + bSoftPx) {
                            val bMix = if (d <= borderHalfPx) 1f else ((borderHalfPx + bSoftPx - d) / bSoftPx).coerceIn(0f, 1f)
                            px = lerpArgb(px, borderArgb, bMix)
                        }
                    }
                    out[row + x] = px
                }
                for (x in splitCol until w) {
                    val srcInX = (x - splitCol).coerceIn(0, w - 1)
                    var px = incoming[row + srcInX]
                    if (borderHalfPx > 0f) {
                        val d = abs((x + 0.5f) - splitCol.toFloat())
                        if (d <= borderHalfPx + bSoftPx) {
                            val bMix = if (d <= borderHalfPx) 1f else ((borderHalfPx + bSoftPx - d) / bSoftPx).coerceIn(0f, 1f)
                            px = lerpArgb(px, borderArgb, bMix)
                        }
                    }
                    out[row + x] = px
                }
            }
        }
        return out
    }

    if (lower.contains("blur")) {
        val maxRadius = max(2, (min(w, h) * 0.045f).roundToInt())
        val radius = (sin(t.toDouble() * PI) * maxRadius.toDouble()).roundToInt().coerceAtLeast(0)
        val blurredOut = if (radius > 0) separableBoxBlurArgb(outgoing, w, h, radius) else outgoing
        val blurredIn = if (radius > 0) separableBoxBlurArgb(incoming, w, h, radius) else incoming
        val out = IntArray(count)
        for (i in 0 until count) {
            out[i] = lerpArgb(blurredOut[i], blurredIn[i], t)
        }
        return out
    }

    val out = IntArray(count)
    val aspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
    val maxIrisRadius = hypot(0.5f * aspect, 0.5f).coerceAtLeast(0.5f)
    val feather = (0.015f + (safeBorderFeather / 100f) * 0.22f).coerceIn(0.002f, 0.35f)
    val dipRgb24 = dipColorHex.toInt() and 0x00FFFFFF
    val normHalfBorder = if (hasActiveBorder) {
        max(1f / min(w, h).coerceAtLeast(1).toFloat(), (safeBorderW * 1.5f) / 1080f)
    } else {
        0f
    }
    val borderSoftness = max(0.003f, 0.75f / min(w, h).coerceAtLeast(1).toFloat()) + (safeBorderFeather / 100f) * 0.12f

    fun evalWipeMetricWithBorder(cA: Int, cB: Int, rawMetric: Float): Int {
        val metric = if (reverse) (1f - rawMetric).coerceIn(0f, 1f) else rawMetric.coerceIn(0f, 1f)
        val edgeMix = smoothEdge(metric, t, feather)
        val basePx = lerpArgb(cA, cB, edgeMix)
        if (normHalfBorder <= 0f) return basePx
        val dist = abs(metric - t)
        if (dist >= normHalfBorder + borderSoftness) return basePx
        val bMix = if (dist <= normHalfBorder) {
            1f
        } else {
            ((normHalfBorder + borderSoftness - dist) / borderSoftness).coerceIn(0f, 1f)
        }
        val aA = (cA ushr 24) and 0xFF
        val bA = (cB ushr 24) and 0xFF
        val borderA = max(aA, bA)
        val effBorderArgb = (borderA shl 24) or dipRgb24
        return lerpArgb(basePx, effBorderArgb, bMix)
    }

    for (y in 0 until h) {
        val row = y * w
        val yNorm01 = (y + 0.5f) / h.toFloat()
        val ny = yNorm01 - 0.5f
        for (x in 0 until w) {
            val idx = row + x
            val cA = outgoing[idx]
            val cB = incoming[idx]

            out[idx] = when {
                lower.contains("dip") -> {
                    val aA = ((cA ushr 24) and 0xFF).toFloat()
                    val bA = ((cB ushr 24) and 0xFF).toFloat()
                    val modDipAlpha = (aA * (1f - t) + bA * t).roundToInt().coerceIn(0, 255)
                    val modDipArgb = (modDipAlpha shl 24) or dipRgb24
                    if (t < 0.5f) {
                        lerpArgb(cA, modDipArgb, t * 2f)
                    } else {
                        lerpArgb(modDipArgb, cB, (t - 0.5f) * 2f)
                    }
                }

                lower.contains("non-additive") || lower.contains("non additive") -> {
                    val smoothT = t * t * (3f - 2f * t)
                    when {
                        smoothT <= 0.0005f -> cA
                        smoothT >= 0.9995f -> cB
                        else -> {
                            val aA = ((cA ushr 24) and 0xFF) / 255f
                            val bA = ((cB ushr 24) and 0xFF) / 255f
                            val lumA = ((0.2126f * ((cA ushr 16) and 0xFF) +
                                0.7152f * ((cA ushr 8) and 0xFF) +
                                0.0722f * (cA and 0xFF)) / 255f) * aA
                            val lumB = ((0.2126f * ((cB ushr 16) and 0xFF) +
                                0.7152f * ((cB ushr 8) and 0xFF) +
                                0.0722f * (cB and 0xFF)) / 255f) * bA
                            val scaledA = (lumA + 0.02f) * (1f - smoothT)
                            val scaledB = (lumB + 0.02f) * smoothT
                            val u = (((scaledB - scaledA) / 0.12f) * 0.5f + 0.5f).coerceIn(0f, 1f)
                            val mixB = u * u * (3f - 2f * u)
                            lerpArgb(cA, cB, mixB)
                        }
                    }
                }

                lower.contains("additive") -> {
                    val smoothT = t * t * (3f - 2f * t)
                    val aA = ((cA ushr 24) and 0xFF) / 255f
                    val bA = ((cB ushr 24) and 0xFF) / 255f
                    val wA = min(1f, (1f - smoothT) * 2f) * aA
                    val wB = min(1f, smoothT * 2f) * bA
                    val outAf = max(wA, wB).coerceIn(0f, 1f)
                    val outA = (outAf * 255f).roundToInt().coerceIn(0, 255)
                    if (outA <= 0 || outAf <= 1e-4f) {
                        0x00000000
                    } else {
                        val invOutA = 1f / outAf
                        val r = ((((cA ushr 16) and 0xFF) * wA + ((cB ushr 16) and 0xFF) * wB) * invOutA).roundToInt().coerceIn(0, 255)
                        val g = ((((cA ushr 8) and 0xFF) * wA + ((cB ushr 8) and 0xFF) * wB) * invOutA).roundToInt().coerceIn(0, 255)
                        val b = (((cA and 0xFF) * wA + (cB and 0xFF) * wB) * invOutA).roundToInt().coerceIn(0, 255)
                        (outA shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }

                lower.contains("barn") || lower.contains("split") -> {
                    val distCenter = if (dirNorm == "up" || dirNorm == "down") {
                        abs(yNorm01 - 0.5f) * 2f
                    } else {
                        abs(((x + 0.5f) / w.toFloat()) - 0.5f) * 2f
                    }
                    evalWipeMetricWithBorder(cA, cB, distCenter)
                }

                lower.contains("diamond") -> {
                    // Exact Manhattan diamond metric: |dx|/W + |dy|/H in [0..1]
                    val dxNorm = abs(((x + 0.5f) / w.toFloat()) - 0.5f)
                    val dyNorm = abs(ny)
                    val diamondDist = dxNorm + dyNorm
                    evalWipeMetricWithBorder(cA, cB, diamondDist)
                }

                lower.contains("iris") || lower.contains("oval") || lower.contains("circle") -> {
                    val nx = (((x + 0.5f) / w.toFloat()) - 0.5f) * aspect
                    val normRad = hypot(nx, ny) / maxIrisRadius
                    evalWipeMetricWithBorder(cA, cB, normRad)
                }

                lower.contains("wipe") -> {
                    val xNorm01 = (x + 0.5f) / w.toFloat()
                    val pos = when (dirNorm) {
                        "right" -> 1f - xNorm01
                        "up" -> 1f - yNorm01
                        "down" -> yNorm01
                        else -> xNorm01
                    }
                    evalWipeMetricWithBorder(cA, cB, pos)
                }

                else -> {
                    val smoothT = if (lower.contains("smooth")) t * t * (3f - 2f * t) else t
                    lerpArgb(cA, cB, smoothT)
                }
            }
        }
    }
    return out
}

internal fun TimelineFrameCompositor.smoothEdge(pos: Float, threshold: Float, feather: Float): Float {
    if (threshold <= 0.001f) return 0f
    if (threshold >= 0.999f) return 1f
    val lo = threshold - feather
    val hi = threshold + feather
    if (pos <= lo) return 1f
    if (pos >= hi) return 0f
    val u = (pos - lo) / (hi - lo).coerceAtLeast(1e-5f)
    return (1f - u * u * (3f - 2f * u)).coerceIn(0f, 1f)
}

internal fun TimelineFrameCompositor.separableBoxBlurArgb(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
    val r = radius.coerceIn(1, 64)
    val horiz = IntArray(w * h)
    val out = IntArray(w * h)
    val kernel = 2 * r + 1

    for (y in 0 until h) {
        val row = y * w
        var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
        for (k in -r..r) {
            val px = src[row + k.coerceIn(0, w - 1)]
            sumA += (px ushr 24) and 0xFF
            sumR += (px ushr 16) and 0xFF
            sumG += (px ushr 8) and 0xFF
            sumB += px and 0xFF
        }
        for (x in 0 until w) {
            horiz[row + x] = ((sumA / kernel) shl 24) or
                ((sumR / kernel) shl 16) or
                ((sumG / kernel) shl 8) or
                (sumB / kernel)

            val outX = (x - r).coerceIn(0, w - 1)
            val inX = (x + r + 1).coerceIn(0, w - 1)
            val pOut = src[row + outX]
            val pIn = src[row + inX]
            sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
            sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
            sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
            sumB += (pIn and 0xFF) - (pOut and 0xFF)
        }
    }

    for (x in 0 until w) {
        var sumA = 0; var sumR = 0; var sumG = 0; var sumB = 0
        for (k in -r..r) {
            val px = horiz[k.coerceIn(0, h - 1) * w + x]
            sumA += (px ushr 24) and 0xFF
            sumR += (px ushr 16) and 0xFF
            sumG += (px ushr 8) and 0xFF
            sumB += px and 0xFF
        }
        for (y in 0 until h) {
            out[y * w + x] = ((sumA / kernel) shl 24) or
                ((sumR / kernel) shl 16) or
                ((sumG / kernel) shl 8) or
                (sumB / kernel)

            val outY = (y - r).coerceIn(0, h - 1)
            val inY = (y + r + 1).coerceIn(0, h - 1)
            val pOut = horiz[outY * w + x]
            val pIn = horiz[inY * w + x]
            sumA += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
            sumR += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
            sumG += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
            sumB += (pIn and 0xFF) - (pOut and 0xFF)
        }
    }
    return out
}

internal fun TimelineFrameCompositor.lerpArgb(cA: Int, cB: Int, t: Float): Int {
    val clampedT = t.coerceIn(0f, 1f)
    if (clampedT <= 0.0005f) return cA
    if (clampedT >= 0.9995f) return cB
    val inv = 1f - clampedT
    val aA = (cA ushr 24) and 0xFF
    val bA = (cB ushr 24) and 0xFF
    val aR = (cA ushr 16) and 0xFF
    val aG = (cA ushr 8) and 0xFF
    val aB = cA and 0xFF
    val bR = (cB ushr 16) and 0xFF
    val bG = (cB ushr 8) and 0xFF
    val bB = cB and 0xFF
    if (aA == 255 && bA == 255) {
        val outR = (aR * inv + bR * clampedT).roundToInt().coerceIn(0, 255)
        val outG = (aG * inv + bG * clampedT).roundToInt().coerceIn(0, 255)
        val outB = (aB * inv + bB * clampedT).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
    }
    val wA = aA * inv
    val wB = bA * clampedT
    val outAf = wA + wB
    val outA = outAf.roundToInt().coerceIn(0, 255)
    if (outA <= 0 || outAf <= 1e-4f) return 0x00000000
    val invOutA = 1f / outAf
    val outR = ((aR * wA + bR * wB) * invOutA).roundToInt().coerceIn(0, 255)
    val outG = ((aG * wA + bG * wB) * invOutA).roundToInt().coerceIn(0, 255)
    val outB = ((aB * wA + bB * wB) * invOutA).roundToInt().coerceIn(0, 255)
    return (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
}

// =========================================================================
// 32-MODE TRACK LAYER COMPOSITING & TRAVEL MATTES / 32種レイヤー合成＆トラベルマット
// =========================================================================

internal fun TimelineFrameCompositor.isMatteCompositeMode(mode: CompositeMode): Boolean =
    mode == CompositeMode.ALPHA ||
        mode == CompositeMode.INVERTED_ALPHA ||
        mode == CompositeMode.LUM ||
        mode == CompositeMode.LUMA_MASK ||
        mode == CompositeMode.INVERTED_LUM

internal fun TimelineFrameCompositor.buildTravelMattePlane(
    fgPixels: IntArray,
    totalPixels: Int,
    mode: CompositeMode,
    opacity: Float
): FloatArray {
    val op = opacity.coerceIn(0f, 1f)
    val matte = FloatArray(totalPixels)
    val limit = min(totalPixels, fgPixels.size)
    val inv255 = 1f / 255f
    for (i in 0 until limit) {
        val fPx = fgPixels[i]
        val fA = ((fPx ushr 24) and 0xFF) * inv255
        val m = when (mode) {
            CompositeMode.ALPHA -> fA * op
            CompositeMode.INVERTED_ALPHA -> (1f - fA) * op
            CompositeMode.LUM, CompositeMode.LUMA_MASK -> {
                val fr = ((fPx ushr 16) and 0xFF) * inv255
                val fg = ((fPx ushr 8) and 0xFF) * inv255
                val fb = (fPx and 0xFF) * inv255
                (0.2126f * fr + 0.7152f * fg + 0.0722f * fb) * fA * op
            }
            CompositeMode.INVERTED_LUM -> {
                val fr = ((fPx ushr 16) and 0xFF) * inv255
                val fg = ((fPx ushr 8) and 0xFF) * inv255
                val fb = (fPx and 0xFF) * inv255
                (1f - (0.2126f * fr + 0.7152f * fg + 0.0722f * fb) * fA) * op
            }
            else -> fA * op
        }
        matte[i] = m.coerceIn(0f, 1f)
    }
    return matte
}

internal fun TimelineFrameCompositor.applyStandaloneMatteToCanvasInPlace(dst: IntArray, matte: FloatArray) {
    val limit = min(dst.size, matte.size)
    for (i in 0 until limit) {
        val m = matte[i].coerceIn(0f, 1f)
        if (m <= 0.0005f) {
            dst[i] = 0xFF000000.toInt()
        } else if (m < 0.9995f) {
            val bPx = dst[i]
            val r = (((bPx ushr 16) and 0xFF) * m).roundToInt().coerceIn(0, 255)
            val g = (((bPx ushr 8) and 0xFF) * m).roundToInt().coerceIn(0, 255)
            val b = ((bPx and 0xFF) * m).roundToInt().coerceIn(0, 255)
            dst[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}

internal fun TimelineFrameCompositor.multiplyPixelAlphaByMatteInPlace(pixels: IntArray, matte: FloatArray) {
    val limit = min(pixels.size, matte.size)
    for (i in 0 until limit) {
        val px = pixels[i]
        val m = matte[i].coerceIn(0f, 1f)
        if (m <= 0.0005f) {
            pixels[i] = px and 0x00FFFFFF
        } else if (m < 0.9995f) {
            val a = (((px ushr 24) and 0xFF) * m).roundToInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (px and 0x00FFFFFF)
        }
    }
}

internal fun TimelineFrameCompositor.setLumInto(rIn: Float, gIn: Float, bIn: Float, targetLum: Float, outRgb: FloatArray) {
    val curLum = 0.2126f * rIn + 0.7152f * gIn + 0.0722f * bIn
    val d = targetLum - curLum
    var r = rIn + d
    var g = gIn + d
    var b = bIn + d
    val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
    val n = min(r, min(g, b))
    val x = max(r, max(g, b))
    if (n < 0f && l - n > 1e-6f) {
        val scale = l / (l - n)
        r = l + (r - l) * scale
        g = l + (g - l) * scale
        b = l + (b - l) * scale
    }
    if (x > 1f && x - l > 1e-6f) {
        val scale = (1f - l) / (x - l)
        r = l + (r - l) * scale
        g = l + (g - l) * scale
        b = l + (b - l) * scale
    }
    outRgb[0] = r.coerceIn(0f, 1f)
    outRgb[1] = g.coerceIn(0f, 1f)
    outRgb[2] = b.coerceIn(0f, 1f)
}

internal fun TimelineFrameCompositor.setSatInto(r: Float, g: Float, b: Float, s: Float, outRgb: FloatArray) {
    val cMin = min(r, min(g, b))
    val cMax = max(r, max(g, b))
    val span = cMax - cMin
    if (span <= 1e-6f || s <= 1e-6f) {
        outRgb[0] = 0f
        outRgb[1] = 0f
        outRgb[2] = 0f
        return
    }
    outRgb[0] = ((r - cMin) * s) / span
    outRgb[1] = ((g - cMin) * s) / span
    outRgb[2] = ((b - cMin) * s) / span
}

/**
 * Blends foreground layer [fg] onto destination canvas [dst] in-place using one of 32 [CompositeMode]
 * formulas (Porter-Duff alpha, separable blend modes, and non-separable HSL `HUE`/`SATURATION`/`COLOR`/`LUMINOSITY`).
 *
 * 日本語: 前景レイヤー ([fg]) を背景キャンバス ([dst]) 上へ 32 種類の合成モード ([CompositeMode]:
 * 通常アルファ・乗算・スクリーン・オーバーレイ・ソフトライト・HSL非分離モード等) でインプレース合成します。
 */
internal fun TimelineFrameCompositor.compositeLayerInPlace(
    dst: IntArray,
    fg: IntArray,
    mode: CompositeMode,
    opacity: Float
) {
    val op = opacity.coerceIn(0f, 1f)
    val limit = min(dst.size, fg.size)
    if (limit <= 0) return

    if (isMatteCompositeMode(mode)) {
        val matte = buildTravelMattePlane(fg, limit, mode, op)
        applyStandaloneMatteToCanvasInPlace(dst, matte)
        return
    }

    if (op <= 0.001f) return

    if (mode == CompositeMode.NORMAL || mode == CompositeMode.FOREGROUND) {
        if (op >= 0.999f) {
            for (i in 0 until limit) {
                val src = fg[i]
                val srcA = src ushr 24
                if (srcA == 0) continue
                if (srcA == 255) {
                    dst[i] = src
                    continue
                }
                val bPx = dst[i]
                val invA = 255 - srcA
                val br = (bPx ushr 16) and 0xFF
                val bg = (bPx ushr 8) and 0xFF
                val bb = bPx and 0xFF
                val fr = (src ushr 16) and 0xFF
                val fgCh = (src ushr 8) and 0xFF
                val fb = src and 0xFF
                val tr = br * invA + fr * srcA + 128
                val tg = bg * invA + fgCh * srcA + 128
                val tb = bb * invA + fb * srcA + 128
                val outR = (tr + (tr ushr 8)) ushr 8
                val outG = (tg + (tg ushr 8)) ushr 8
                val outB = (tb + (tb ushr 8)) ushr 8
                dst[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        } else {
            val op256 = (op * 256f).roundToInt().coerceIn(1, 256)
            for (i in 0 until limit) {
                val src = fg[i]
                val rawA = src ushr 24
                if (rawA == 0) continue
                val srcA = (rawA * op256 + 128) ushr 8
                if (srcA <= 0) continue
                if (srcA >= 255) {
                    dst[i] = src or (0xFF shl 24)
                    continue
                }
                val bPx = dst[i]
                val invA = 255 - srcA
                val br = (bPx ushr 16) and 0xFF
                val bg = (bPx ushr 8) and 0xFF
                val bb = bPx and 0xFF
                val fr = (src ushr 16) and 0xFF
                val fgCh = (src ushr 8) and 0xFF
                val fb = src and 0xFF
                val tr = br * invA + fr * srcA + 128
                val tg = bg * invA + fgCh * srcA + 128
                val tb = bb * invA + fb * srcA + 128
                val outR = (tr + (tr ushr 8)) ushr 8
                val outG = (tg + (tg ushr 8)) ushr 8
                val outB = (tb + (tb ushr 8)) ushr 8
                dst[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return
    }

    val tmpRgb = FloatArray(3)
    for (i in 0 until limit) {
        val fPx = fg[i]
        val fAlpha = (((fPx ushr 24) and 0xFF) / 255f) * op
        if (fAlpha <= 0.001f) continue

        val bPx = dst[i]
        val br = ((bPx ushr 16) and 0xFF) / 255f
        val bg = ((bPx ushr 8) and 0xFF) / 255f
        val bb = (bPx and 0xFF) / 255f

        val fr = ((fPx ushr 16) and 0xFF) / 255f
        val fgCh = ((fPx ushr 8) and 0xFF) / 255f
        val fb = (fPx and 0xFF) / 255f

        val mr: Float
        val mg: Float
        val mb: Float
        when (mode) {
            CompositeMode.LIGHTER_COLOR -> {
                val lumB = 0.2126f * br + 0.7152f * bg + 0.0722f * bb
                val lumF = 0.2126f * fr + 0.7152f * fgCh + 0.0722f * fb
                if (lumF > lumB) {
                    mr = fr; mg = fgCh; mb = fb
                } else {
                    mr = br; mg = bg; mb = bb
                }
            }
            CompositeMode.DARKER_COLOR -> {
                val lumB = 0.2126f * br + 0.7152f * bg + 0.0722f * bb
                val lumF = 0.2126f * fr + 0.7152f * fgCh + 0.0722f * fb
                if (lumF < lumB) {
                    mr = fr; mg = fgCh; mb = fb
                } else {
                    mr = br; mg = bg; mb = bb
                }
            }
            CompositeMode.HUE -> {
                val satB = max(br, max(bg, bb)) - min(br, min(bg, bb))
                val lumB = 0.2126f * br + 0.7152f * bg + 0.0722f * bb
                setSatInto(fr, fgCh, fb, satB, tmpRgb)
                setLumInto(tmpRgb[0], tmpRgb[1], tmpRgb[2], lumB, tmpRgb)
                mr = tmpRgb[0]; mg = tmpRgb[1]; mb = tmpRgb[2]
            }
            CompositeMode.SATURATE -> {
                val satF = max(fr, max(fgCh, fb)) - min(fr, min(fgCh, fb))
                val lumB = 0.2126f * br + 0.7152f * bg + 0.0722f * bb
                setSatInto(br, bg, bb, satF, tmpRgb)
                setLumInto(tmpRgb[0], tmpRgb[1], tmpRgb[2], lumB, tmpRgb)
                mr = tmpRgb[0]; mg = tmpRgb[1]; mb = tmpRgb[2]
            }
            CompositeMode.COLORIZE -> {
                val lumB = 0.2126f * br + 0.7152f * bg + 0.0722f * bb
                setLumInto(fr, fgCh, fb, lumB, tmpRgb)
                mr = tmpRgb[0]; mg = tmpRgb[1]; mb = tmpRgb[2]
            }
            else -> {
                mr = blendChannel(br, fr, mode)
                mg = blendChannel(bg, fgCh, mode)
                mb = blendChannel(bb, fb, mode)
            }
        }

        val outR = ((br * (1f - fAlpha) + mr * fAlpha) * 255f).roundToInt().coerceIn(0, 255)
        val outG = ((bg * (1f - fAlpha) + mg * fAlpha) * 255f).roundToInt().coerceIn(0, 255)
        val outB = ((bb * (1f - fAlpha) + mb * fAlpha) * 255f).roundToInt().coerceIn(0, 255)
        dst[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
    }
}

internal fun TimelineFrameCompositor.blendChannel(b: Float, f: Float, mode: CompositeMode): Float = when (mode) {
    CompositeMode.NORMAL, CompositeMode.FOREGROUND -> f
    CompositeMode.ADD, CompositeMode.LINEAR_DODGE -> (b + f).coerceIn(0f, 1f)
    CompositeMode.SUBTRACT -> (b - f).coerceIn(0f, 1f)
    CompositeMode.DIFFERENCE -> abs(b - f)
    CompositeMode.MULTIPLY -> b * f
    CompositeMode.SCREEN -> 1f - (1f - b) * (1f - f)
    CompositeMode.OVERLAY -> if (b < 0.5f) 2f * b * f else 1f - 2f * (1f - b) * (1f - f)
    CompositeMode.HARD_LIGHT -> if (f < 0.5f) 2f * b * f else 1f - 2f * (1f - b) * (1f - f)
    CompositeMode.SOFT_LIGHT -> (1f - 2f * f) * b * b + 2f * f * b
    CompositeMode.DARKEN, CompositeMode.DARKER_COLOR -> min(b, f)
    CompositeMode.LIGHTEN, CompositeMode.LIGHTER_COLOR -> max(b, f)
    CompositeMode.COLOR_DODGE -> if (f >= 0.999f) 1f else (b / (1f - f)).coerceIn(0f, 1f)
    CompositeMode.COLOR_BURN -> if (f <= 0.001f) 0f else (1f - (1f - b) / f).coerceIn(0f, 1f)
    CompositeMode.EXCLUSION -> b + f - 2f * b * f
    CompositeMode.DIVIDE -> if (f <= 0.001f) 1f else (b / f).coerceIn(0f, 1f)
    CompositeMode.LINEAR_BURN -> (b + f - 1f).coerceIn(0f, 1f)
    CompositeMode.LINEAR_LIGHT -> (b + 2f * f - 1f).coerceIn(0f, 1f)
    CompositeMode.VIVID_LIGHT -> if (f < 0.5f) {
        if (f <= 0.001f) 0f else (1f - (1f - b) / (2f * f)).coerceIn(0f, 1f)
    } else {
        if (f >= 0.999f) 1f else (b / (2f * (1f - f))).coerceIn(0f, 1f)
    }
    CompositeMode.PIN_LIGHT -> if (f < 0.5f) min(b, 2f * f) else max(b, 2f * (f - 0.5f))
    CompositeMode.HARD_MIX -> if (b + f >= 1f) 1f else 0f
    CompositeMode.HUE, CompositeMode.SATURATE, CompositeMode.COLORIZE -> (0.35f * b + 0.65f * f).coerceIn(0f, 1f)
    CompositeMode.LUMA_MASK, CompositeMode.ALPHA, CompositeMode.INVERTED_ALPHA,
    CompositeMode.LUM, CompositeMode.INVERTED_LUM -> f
}
