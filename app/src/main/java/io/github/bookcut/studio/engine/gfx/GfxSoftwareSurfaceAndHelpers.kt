package io.github.bookcut.studio.engine.gfx

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Pure-Kotlin Anti-Aliased Software Vector Surface, Dual-Mode CJK/Latin Typography Rasterizer,
 * and Color / Easing / JSON Primitives for `engine/gfx/`.
 *
 * Technical Highlights:
 * - [SoftwareSurface] implements straight-alpha Porter-Duff `SRC_OVER` compositing, signed-distance-field (SDF)
 *   anti-aliased rounded rectangles, gradients, soft shadows, circles, strokes, and 3x vertical-supersampled
 *   even-odd scanline polygon fills.
 * - Typography (`drawText`) renders full CJK/Latin vector glyphs with stroke & drop-shadow via Android `Canvas`
 *   at runtime, while transparently falling back to bilinearly-sampled 5x7 AA bitmap glyphs in headless JVM tests.
 * - Provides package-internal easing curves (`easeOutCubic`, `easeInOutCubic`, `easeOutExpo`, `easeOutBack`),
 *   GDD `#RRGGBB` / `#RRGGBBAA` color parsers, and safe `JsonElement` scalar extractors.
 *
 * 純 Kotlin 製アンチエイリアス・ソフトウェアベクターサーフェス、Android `Canvas` / ヘッドレス 5x7 フォールバック対応
 * 日本語・欧文タイポグラフィ描画、およびイージング・カラー・JSON ヘルパー群。
 *
 * 技術的特徴:
 * - [SoftwareSurface] はストレートアルファの Porter-Duff `SRC_OVER` 合成、SDF（符号付き距離場）による角丸矩形・円・
 *   ソフトシャドウ・線分描画、および 3x サブピクセル走査線ポリゴン塗りつぶしを提供します。
 * - `drawText` は実機上で Android `Canvas` による高品質な日本語/欧文アウトライン・ドロップシャドウ文字を描画し、
 *   ヘッドレス JVM 単体テスト環境では自動的に 5x7 AA ビットマップフォントへフォールバックします。
 * - イージング関数、GDD `#RRGGBBAA` カラー変換、および安全な `JsonElement` プリミティブ抽出拡張を提供します。
 */

internal class SoftwareSurface(
    val width: Int,
    val height: Int,
    val pixels: IntArray
) {
    fun blendPixel(x: Int, y: Int, srcArgb: Int) {
        if (x !in 0 until width || y !in 0 until height) return
        val sa = (srcArgb ushr 24) and 0xFF
        if (sa <= 0) return
        val idx = y * width + x
        if (sa >= 255) {
            pixels[idx] = srcArgb
            return
        }
        val dst = pixels[idx]
        val da = (dst ushr 24) and 0xFF
        val sr = (srcArgb ushr 16) and 0xFF
        val sg = (srcArgb ushr 8) and 0xFF
        val sb = srcArgb and 0xFF
        if (da <= 0) {
            pixels[idx] = srcArgb
            return
        }
        val invSa = 255 - sa
        val outA = sa + (da * invSa + 127) / 255
        if (outA <= 0) return
        // Straight-alpha Porter-Duff SRC_OVER
        val saF = sa / 255f
        val daF = (da / 255f) * (1f - saF)
        val outAF = (saF + daF).coerceAtLeast(1e-5f)
        val dr = (dst ushr 16) and 0xFF
        val dg = (dst ushr 8) and 0xFF
        val db = dst and 0xFF
        val or8 = (((sr * saF + dr * daF) / outAF)).roundToInt().coerceIn(0, 255)
        val og8 = (((sg * saF + dg * daF) / outAF)).roundToInt().coerceIn(0, 255)
        val ob8 = (((sb * saF + db * daF) / outAF)).roundToInt().coerceIn(0, 255)
        pixels[idx] = (outA.coerceIn(0, 255) shl 24) or (or8 shl 16) or (og8 shl 8) or ob8
    }

    fun fillRoundedRect(x: Float, y: Float, w: Float, h: Float, radius: Float, colorArgb: Int) {
        val baseA = (colorArgb ushr 24) and 0xFF
        if (baseA <= 0 || w <= 0.25f || h <= 0.25f) return
        val cx = x + w * 0.5f
        val cy = y + h * 0.5f
        val hw = w * 0.5f
        val hh = h * 0.5f
        val r = radius.coerceIn(0f, min(hw, hh))
        val minX = floor(x - 1f).toInt().coerceIn(0, width - 1)
        val maxX = ceil(x + w + 1f).toInt().coerceIn(0, width - 1)
        val minY = floor(y - 1f).toInt().coerceIn(0, height - 1)
        val maxY = ceil(y + h + 1f).toInt().coerceIn(0, height - 1)
        val rgb = colorArgb and 0x00FFFFFF

        for (py in minY..maxY) {
            val dy = abs((py + 0.5f) - cy) - (hh - r)
            for (px in minX..maxX) {
                val dx = abs((px + 0.5f) - cx) - (hw - r)
                val sdf = hypot(max(dx, 0f), max(dy, 0f)) + min(max(dx, dy), 0f) - r
                if (sdf < 0.7f) {
                    val cov = ((0.7f - sdf) / 1.4f).coerceIn(0f, 1f)
                    val a8 = (baseA * cov).roundToInt()
                    if (a8 > 0) blendPixel(px, py, (a8 shl 24) or rgb)
                }
            }
        }
    }

    fun fillGradientRoundedRect(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        radius: Float,
        colorStartArgb: Int,
        colorEndArgb: Int,
        horizontal: Boolean,
        clipRightX: Float = x + w
    ) {
        if (w <= 0.25f || h <= 0.25f) return
        val cx = x + w * 0.5f
        val cy = y + h * 0.5f
        val hw = w * 0.5f
        val hh = h * 0.5f
        val r = radius.coerceIn(0f, min(hw, hh))
        val minX = floor(x - 1f).toInt().coerceIn(0, width - 1)
        val maxX = ceil(min(x + w, clipRightX) + 1f).toInt().coerceIn(0, width - 1)
        val minY = floor(y - 1f).toInt().coerceIn(0, height - 1)
        val maxY = ceil(y + h + 1f).toInt().coerceIn(0, height - 1)

        for (py in minY..maxY) {
            val dy = abs((py + 0.5f) - cy) - (hh - r)
            for (px in minX..maxX) {
                if (px + 0.5f > clipRightX) continue
                val dx = abs((px + 0.5f) - cx) - (hw - r)
                val sdf = hypot(max(dx, 0f), max(dy, 0f)) + min(max(dx, dy), 0f) - r
                if (sdf < 0.7f) {
                    val cov = ((0.7f - sdf) / 1.4f).coerceIn(0f, 1f)
                    val t = if (horizontal) ((px + 0.5f - x) / w).coerceIn(0f, 1f) else ((py + 0.5f - y) / h).coerceIn(0f, 1f)
                    val gradArgb = lerpArgb(colorStartArgb, colorEndArgb, t)
                    val a8 = (((gradArgb ushr 24) and 0xFF) * cov).roundToInt()
                    if (a8 > 0) blendPixel(px, py, (a8 shl 24) or (gradArgb and 0x00FFFFFF))
                }
            }
        }
    }

    fun strokeRoundedRect(x: Float, y: Float, w: Float, h: Float, radius: Float, strokeWidth: Float, colorArgb: Int) {
        val baseA = (colorArgb ushr 24) and 0xFF
        if (baseA <= 0 || strokeWidth <= 0.1f || w <= 0.5f || h <= 0.5f) return
        val cx = x + w * 0.5f
        val cy = y + h * 0.5f
        val hw = w * 0.5f
        val hh = h * 0.5f
        val r = radius.coerceIn(0f, min(hw, hh))
        val halfSw = strokeWidth * 0.5f
        val minX = floor(x - halfSw - 1.5f).toInt().coerceIn(0, width - 1)
        val maxX = ceil(x + w + halfSw + 1.5f).toInt().coerceIn(0, width - 1)
        val minY = floor(y - halfSw - 1.5f).toInt().coerceIn(0, height - 1)
        val maxY = ceil(y + h + halfSw + 1.5f).toInt().coerceIn(0, height - 1)
        val rgb = colorArgb and 0x00FFFFFF

        for (py in minY..maxY) {
            val dy = abs((py + 0.5f) - cy) - (hh - r)
            for (px in minX..maxX) {
                val dx = abs((px + 0.5f) - cx) - (hw - r)
                val sdf = hypot(max(dx, 0f), max(dy, 0f)) + min(max(dx, dy), 0f) - r
                val ringDist = abs(sdf) - halfSw
                if (ringDist < 0.75f) {
                    val cov = ((0.75f - ringDist) / 1.5f).coerceIn(0f, 1f)
                    val a8 = (baseA * cov).roundToInt()
                    if (a8 > 0) blendPixel(px, py, (a8 shl 24) or rgb)
                }
            }
        }
    }

    fun drawSoftShadowRoundedRect(x: Float, y: Float, w: Float, h: Float, radius: Float, spread: Float, colorArgb: Int) {
        val baseA = (colorArgb ushr 24) and 0xFF
        if (baseA <= 0 || spread <= 0.5f) return
        val cx = x + w * 0.5f
        val cy = y + h * 0.5f
        val hw = w * 0.5f
        val hh = h * 0.5f
        val r = radius.coerceIn(0f, min(hw, hh))
        val minX = floor(x - spread).toInt().coerceIn(0, width - 1)
        val maxX = ceil(x + w + spread).toInt().coerceIn(0, width - 1)
        val minY = floor(y - spread).toInt().coerceIn(0, height - 1)
        val maxY = ceil(y + h + spread).toInt().coerceIn(0, height - 1)
        val rgb = colorArgb and 0x00FFFFFF

        for (py in minY..maxY) {
            val dy = abs((py + 0.5f) - cy) - (hh - r)
            for (px in minX..maxX) {
                val dx = abs((px + 0.5f) - cx) - (hw - r)
                val sdf = hypot(max(dx, 0f), max(dy, 0f)) + min(max(dx, dy), 0f) - r
                if (sdf < spread) {
                    val t = (1f - (max(0f, sdf) / spread)).coerceIn(0f, 1f)
                    val a8 = (baseA * t * t).roundToInt()
                    if (a8 > 0) blendPixel(px, py, (a8 shl 24) or rgb)
                }
            }
        }
    }

    fun fillCircle(cx: Float, cy: Float, radius: Float, colorArgb: Int) {
        val baseA = (colorArgb ushr 24) and 0xFF
        if (baseA <= 0 || radius <= 0.2f) return
        val minX = floor(cx - radius - 1f).toInt().coerceIn(0, width - 1)
        val maxX = ceil(cx + radius + 1f).toInt().coerceIn(0, width - 1)
        val minY = floor(cy - radius - 1f).toInt().coerceIn(0, height - 1)
        val maxY = ceil(cy + radius + 1f).toInt().coerceIn(0, height - 1)
        val rgb = colorArgb and 0x00FFFFFF
        for (py in minY..maxY) {
            for (px in minX..maxX) {
                val d = hypot((px + 0.5f) - cx, (py + 0.5f) - cy) - radius
                if (d < 0.7f) {
                    val cov = ((0.7f - d) / 1.4f).coerceIn(0f, 1f)
                    val a8 = (baseA * cov).roundToInt()
                    if (a8 > 0) blendPixel(px, py, (a8 shl 24) or rgb)
                }
            }
        }
    }

    fun strokeCircle(cx: Float, cy: Float, radius: Float, strokeWidth: Float, colorArgb: Int) {
        val baseA = (colorArgb ushr 24) and 0xFF
        if (baseA <= 0 || radius <= 0.2f || strokeWidth <= 0.1f) return
        val halfSw = strokeWidth * 0.5f
        val minX = floor(cx - radius - halfSw - 1.5f).toInt().coerceIn(0, width - 1)
        val maxX = ceil(cx + radius + halfSw + 1.5f).toInt().coerceIn(0, width - 1)
        val minY = floor(cy - radius - halfSw - 1.5f).toInt().coerceIn(0, height - 1)
        val maxY = ceil(cy + radius + halfSw + 1.5f).toInt().coerceIn(0, height - 1)
        val rgb = colorArgb and 0x00FFFFFF
        for (py in minY..maxY) {
            for (px in minX..maxX) {
                val d = abs(hypot((px + 0.5f) - cx, (py + 0.5f) - cy) - radius) - halfSw
                if (d < 0.75f) {
                    val cov = ((0.75f - d) / 1.5f).coerceIn(0f, 1f)
                    val a8 = (baseA * cov).roundToInt()
                    if (a8 > 0) blendPixel(px, py, (a8 shl 24) or rgb)
                }
            }
        }
    }

    fun drawAaLine(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, colorArgb: Int) {
        val baseA = (colorArgb ushr 24) and 0xFF
        if (baseA <= 0 || thickness <= 0.1f) return
        val halfT = thickness * 0.5f
        val minX = floor(min(x0, x1) - halfT - 1.5f).toInt().coerceIn(0, width - 1)
        val maxX = ceil(max(x0, x1) + halfT + 1.5f).toInt().coerceIn(0, width - 1)
        val minY = floor(min(y0, y1) - halfT - 1.5f).toInt().coerceIn(0, height - 1)
        val maxY = ceil(max(y0, y1) + halfT + 1.5f).toInt().coerceIn(0, height - 1)
        val vx = x1 - x0
        val vy = y1 - y0
        val len2 = (vx * vx + vy * vy).coerceAtLeast(1e-5f)
        val rgb = colorArgb and 0x00FFFFFF

        for (py in minY..maxY) {
            val wy = (py + 0.5f) - y0
            for (px in minX..maxX) {
                val wx = (px + 0.5f) - x0
                val t = ((wx * vx + wy * vy) / len2).coerceIn(0f, 1f)
                val d = hypot(wx - vx * t, wy - vy * t) - halfT
                if (d < 0.75f) {
                    val cov = ((0.75f - d) / 1.5f).coerceIn(0f, 1f)
                    val a8 = (baseA * cov).roundToInt()
                    if (a8 > 0) blendPixel(px, py, (a8 shl 24) or rgb)
                }
            }
        }
    }

    fun strokeSubPath(sp: LottieSubPath, strokeWidth: Float, colorArgb: Int) {
        val n = sp.pointsX.size
        if (n < 2) return
        val segs = if (sp.closed) n else n - 1
        for (i in 0 until segs) {
            val ni = (i + 1) % n
            drawAaLine(sp.pointsX[i], sp.pointsY[i], sp.pointsX[ni], sp.pointsY[ni], strokeWidth, colorArgb)
        }
    }

    fun fillPolygonsScanline(paths: List<LottieSubPath>, colorArgb: Int) {
        val baseA = (colorArgb ushr 24) and 0xFF
        if (baseA <= 0 || paths.isEmpty()) return
        var minY = height - 1
        var maxY = 0
        for (p in paths) {
            for (y in p.pointsY) {
                minY = min(minY, floor(y).toInt())
                maxY = max(maxY, ceil(y).toInt())
            }
        }
        minY = minY.coerceIn(0, height - 1)
        maxY = maxY.coerceIn(0, height - 1)
        if (minY > maxY) return

        val rgb = colorArgb and 0x00FFFFFF
        val subSamples = floatArrayOf(0.18f, 0.50f, 0.82f)
        val coverageRow = IntArray(width)
        val nodes = FloatArray(256)

        for (py in minY..maxY) {
            coverageRow.fill(0)
            for (syOff in subSamples) {
                val scanY = py + syOff
                var nodeCount = 0
                for (p in paths) {
                    val n = p.pointsX.size
                    if (n < 3) continue
                    var j = n - 1
                    for (i in 0 until n) {
                        val yi = p.pointsY[i]
                        val yj = p.pointsY[j]
                        if ((yi < scanY && yj >= scanY) || (yj < scanY && yi >= scanY)) {
                            val xHit = p.pointsX[i] + (scanY - yi) / (yj - yi) * (p.pointsX[j] - p.pointsX[i])
                            if (nodeCount < nodes.size) nodes[nodeCount++] = xHit
                        }
                        j = i
                    }
                }
                if (nodeCount >= 2) {
                    nodes.sort(0, nodeCount)
                    var k = 0
                    while (k + 1 < nodeCount) {
                        val xStart = nodes[k].coerceAtLeast(0f)
                        val xEnd = nodes[k + 1].coerceAtMost(width.toFloat())
                        if (xEnd > xStart) {
                            val ix0 = floor(xStart).toInt().coerceIn(0, width - 1)
                            val ix1 = floor(xEnd).toInt().coerceIn(0, width - 1)
                            if (ix0 == ix1) {
                                coverageRow[ix0] += ((xEnd - xStart) * 85f).roundToInt()
                            } else {
                                coverageRow[ix0] += ((ix0 + 1f - xStart) * 85f).roundToInt()
                                for (mx in (ix0 + 1) until ix1) coverageRow[mx] += 85
                                if (ix1 < width) coverageRow[ix1] += ((xEnd - ix1) * 85f).roundToInt()
                            }
                        }
                        k += 2
                    }
                }
            }
            for (px in 0 until width) {
                val cov255 = coverageRow[px]
                if (cov255 > 0) {
                    val a8 = (baseA * cov255) / 255
                    if (a8 > 0) blendPixel(px, py, (a8.coerceAtMost(255) shl 24) or rgb)
                }
            }
        }
    }

    fun fillPolygonsGradientScanline(
        paths: List<LottieSubPath>,
        radial: Boolean,
        sx: Float, sy: Float,
        ex: Float, ey: Float,
        stops: FloatArray,
        opacity: Float
    ) {
        if (opacity <= 0.002f || paths.isEmpty()) return
        var minY = height - 1
        var maxY = 0
        for (p in paths) {
            for (y in p.pointsY) {
                minY = min(minY, floor(y).toInt())
                maxY = max(maxY, ceil(y).toInt())
            }
        }
        minY = minY.coerceIn(0, height - 1)
        maxY = maxY.coerceIn(0, height - 1)
        if (minY > maxY) return

        val dx = ex - sx
        val dy = ey - sy
        val len2 = (dx * dx + dy * dy).coerceAtLeast(1e-4f)
        val radLen = sqrt(len2)
        val nodes = FloatArray(256)

        fun sampleGradColor(t: Float): Int {
            val stopCount = (stops.size / 4).coerceAtLeast(2)
            val tc = t.coerceIn(0f, 1f)
            var prevOff = stops[0]
            var pr = stops[1]; var pg = stops[2]; var pb = stops[3]
            if (tc <= prevOff) return packFloatRgba(pr, pg, pb, 1f)
            for (s in 1 until stopCount) {
                val base = s * 4
                if (base + 3 >= stops.size) break
                val curOff = stops[base]
                val cr = stops[base + 1]; val cg = stops[base + 2]; val cb = stops[base + 3]
                if (tc <= curOff) {
                    val f = ((tc - prevOff) / (curOff - prevOff).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
                    return packFloatRgba(pr + (cr - pr) * f, pg + (cg - pg) * f, pb + (cb - pb) * f, 1f)
                }
                prevOff = curOff; pr = cr; pg = cg; pb = cb
            }
            return packFloatRgba(pr, pg, pb, 1f)
        }

        for (py in minY..maxY) {
            val scanY = py + 0.5f
            var nodeCount = 0
            for (p in paths) {
                val n = p.pointsX.size
                if (n < 3) continue
                var j = n - 1
                for (i in 0 until n) {
                    val yi = p.pointsY[i]
                    val yj = p.pointsY[j]
                    if ((yi < scanY && yj >= scanY) || (yj < scanY && yi >= scanY)) {
                        val xHit = p.pointsX[i] + (scanY - yi) / (yj - yi) * (p.pointsX[j] - p.pointsX[i])
                        if (nodeCount < nodes.size) nodes[nodeCount++] = xHit
                    }
                    j = i
                }
            }
            if (nodeCount >= 2) {
                nodes.sort(0, nodeCount)
                var k = 0
                while (k + 1 < nodeCount) {
                    val ix0 = floor(nodes[k]).toInt().coerceIn(0, width - 1)
                    val ix1 = ceil(nodes[k + 1]).toInt().coerceIn(0, width - 1)
                    for (px in ix0..ix1) {
                        val cxP = px + 0.5f
                        if (cxP < nodes[k] - 0.5f || cxP > nodes[k + 1] + 0.5f) continue
                        val edgeCov = min(cxP - nodes[k] + 0.5f, nodes[k + 1] - cxP + 0.5f).coerceIn(0f, 1f)
                        val gt = if (radial) {
                            hypot(cxP - sx, scanY - sy) / radLen
                        } else {
                            ((cxP - sx) * dx + (scanY - sy) * dy) / len2
                        }
                        val gCol = sampleGradColor(gt)
                        val a8 = (opacity * edgeCov * 255f).roundToInt().coerceIn(0, 255)
                        if (a8 > 0) blendPixel(px, py, (a8 shl 24) or (gCol and 0x00FFFFFF))
                    }
                    k += 2
                }
            }
        }
    }

    /**
     * Renders anti-aliased CJK/Latin typography via `android.graphics.Canvas` when running on Android /
     * Google Book OS, and automatically falls back to crisp pure-Kotlin 5x7 AA glyphs in headless JVM tests.
     */
    fun drawText(
        text: String,
        x: Float,
        y: Float,
        pxSize: Float,
        colorArgb: Int,
        bold: Boolean = true,
        fontFamily: String = "Sans-Serif",
        alignH: Int = 1, // 0=Left, 1=Center, 2=Right
        strokeWidthPx: Float = 0f,
        strokeColorArgb: Int = 0xFF000000.toInt(),
        shadowAlpha: Float = 0f
    ) {
        val baseA = (colorArgb ushr 24) and 0xFF
        if (text.isBlank() || baseA <= 0 || pxSize < 4f) return
        if (tryDrawAndroidCanvasText(text, x, y, pxSize, colorArgb, bold, fontFamily, alignH, strokeWidthPx, strokeColorArgb, shadowAlpha)) {
            return
        }
        drawFallbackGlyphText(text, x, y, pxSize, colorArgb, bold, alignH, strokeWidthPx, strokeColorArgb, shadowAlpha)
    }

    private fun tryDrawAndroidCanvasText(
        text: String,
        x: Float,
        y: Float,
        pxSize: Float,
        colorArgb: Int,
        bold: Boolean,
        fontFamily: String,
        alignH: Int,
        strokeWidthPx: Float,
        strokeColorArgb: Int,
        shadowAlpha: Float
    ): Boolean {
        return try {
            val tfName = when (fontFamily.lowercase(Locale.US)) {
                "serif", "times", "georgia" -> "serif"
                "monospace", "mono", "courier" -> "monospace"
                else -> "sans-serif"
            }
            val tf = Typeface.create(tfName, if (bold) Typeface.BOLD else Typeface.NORMAL)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = tf
                textSize = pxSize
                style = Paint.Style.FILL
                color = colorArgb
            }
            val measuredW = paint.measureText(text)
            if (!measuredW.isFinite() || measuredW <= 0.5f) return false

            val pad = ceil(max(6f, strokeWidthPx + pxSize * 0.25f)).toInt()
            val stripW = (ceil(measuredW).toInt() + pad * 2).coerceIn(4, width)
            val stripH = (ceil(pxSize * 1.45f).toInt() + pad * 2).coerceIn(4, height)
            val bmp = Bitmap.createBitmap(stripW, stripH, Bitmap.Config.ARGB_8888) ?: return false
            val canvas = Canvas(bmp)
            val drawX = pad.toFloat()
            val baselineY = pad + pxSize * 0.92f

            if (shadowAlpha > 0.02f) {
                val shPaint = Paint(paint).apply {
                    val sa = (shadowAlpha.coerceIn(0f, 1f) * 200f).roundToInt().coerceIn(0, 255)
                    color = (sa shl 24) or 0x05060A
                }
                val shOff = max(1.5f, pxSize * 0.06f)
                canvas.drawText(text, drawX + shOff, baselineY + shOff, shPaint)
            }
            if (strokeWidthPx > 0.25f) {
                val stPaint = Paint(paint).apply {
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = strokeWidthPx * 2f
                    color = strokeColorArgb
                }
                canvas.drawText(text, drawX, baselineY, stPaint)
            }
            canvas.drawText(text, drawX, baselineY, paint)

            val strip = IntArray(stripW * stripH)
            bmp.getPixels(strip, 0, stripW, 0, 0, stripW, stripH)
            bmp.recycle()
            if (strip.none { (it ushr 24) != 0 }) return false

            val dstLeft = when (alignH) {
                0 -> (x - pad).roundToInt()
                2 -> (x - measuredW - pad).roundToInt()
                else -> (x - measuredW * 0.5f - pad).roundToInt()
            }
            val dstTop = (y - pxSize * 0.36f - pad).roundToInt()

            for (sy in 0 until stripH) {
                val dy = dstTop + sy
                if (dy !in 0 until height) continue
                val sRow = sy * stripW
                for (sx in 0 until stripW) {
                    val dx = dstLeft + sx
                    if (dx !in 0 until width) continue
                    val c = strip[sRow + sx]
                    if ((c ushr 24) != 0) blendPixel(dx, dy, c)
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun drawFallbackGlyphText(
        text: String,
        x: Float,
        y: Float,
        pxSize: Float,
        colorArgb: Int,
        bold: Boolean,
        alignH: Int,
        strokeWidthPx: Float,
        strokeColorArgb: Int,
        shadowAlpha: Float
    ) {
        val glyphH = (pxSize * 0.78f).coerceAtLeast(5f)
        val glyphW = glyphH * (5f / 7f) * (if (bold) 1.08f else 1f)
        val advance = glyphW * 1.22f
        val totalW = text.length * advance - (advance - glyphW)
        val startX = when (alignH) {
            0 -> x
            2 -> x - totalW
            else -> x - totalW * 0.5f
        }
        val startY = y - glyphH * 0.5f
        val baseA = (colorArgb ushr 24) and 0xFF
        val rgb = colorArgb and 0x00FFFFFF
        val stRgb = strokeColorArgb and 0x00FFFFFF
        val stA = (strokeColorArgb ushr 24) and 0xFF

        val pad = ceil(strokeWidthPx + 3f).toInt()
        val minX = floor(startX - pad).toInt().coerceIn(0, width - 1)
        val maxX = ceil(startX + totalW + pad).toInt().coerceIn(0, width - 1)
        val minY = floor(startY - pad).toInt().coerceIn(0, height - 1)
        val maxY = ceil(startY + glyphH + pad).toInt().coerceIn(0, height - 1)

        fun sampleAt(px: Float, py: Float): Float {
            val rx = px - startX
            val ry = py - startY
            if (ry < 0f || ry >= glyphH || rx < 0f || rx >= totalW) return 0f
            val ci = (rx / advance).toInt()
            if (ci !in text.indices) return 0f
            val inX = rx - ci * advance
            if (inX >= glyphW) return 0f
            val gx = (inX / glyphW) * 5f
            val gy = (ry / glyphH) * 7f
            var cov = sampleBitmapGlyph5x7(text[ci], gx, gy)
            if (bold && cov < 1f) cov = max(cov, sampleBitmapGlyph5x7(text[ci], gx - 0.35f, gy) * 0.85f)
            return cov
        }

        val shOff = max(1.2f, glyphH * 0.08f)
        for (py in minY..maxY) {
            for (px in minX..maxX) {
                val fx = px + 0.5f
                val fy = py + 0.5f
                if (shadowAlpha > 0.02f) {
                    val sc = sampleAt(fx - shOff, fy - shOff)
                    if (sc > 0.02f) {
                        val sa8 = (sc * shadowAlpha * 180f).roundToInt().coerceIn(0, 255)
                        if (sa8 > 0) blendPixel(px, py, (sa8 shl 24) or 0x05060A)
                    }
                }
                if (strokeWidthPx > 0.25f && stA > 0) {
                    val r = strokeWidthPx.coerceAtMost(4f)
                    val oc = max(
                        max(sampleAt(fx - r, fy), sampleAt(fx + r, fy)),
                        max(sampleAt(fx, fy - r), sampleAt(fx, fy + r))
                    )
                    if (oc > 0.02f) {
                        val oa8 = (oc * stA).roundToInt().coerceIn(0, 255)
                        if (oa8 > 0) blendPixel(px, py, (oa8 shl 24) or stRgb)
                    }
                }
                val cov = sampleAt(fx, fy)
                if (cov > 0.02f) {
                    val a8 = (cov * baseA).roundToInt().coerceIn(0, 255)
                    if (a8 > 0) blendPixel(px, py, (a8 shl 24) or rgb)
                }
            }
        }
    }
}

// =========================================================================
// 7. COLOR, EASING, JSON & BITMAP FONT HELPERS
// =========================================================================

internal fun easeOutCubic(t: Float): Float {
    val inv = 1f - t.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

internal fun easeInOutCubic(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3f) * 0.5f
}

internal fun easeOutExpo(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return if (x >= 1f) 1f else 1f - 2f.pow(-10f * x)
}

internal fun easeOutBack(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val xm = x - 1f
    return 1f + c3 * xm * xm * xm + c1 * xm * xm
}

internal fun parseColorArgb(hex: String?, fallback: Int): Int {
    if (hex.isNullOrBlank()) return fallback
    val clean = hex.trim().removePrefix("#")
    return when (clean.length) {
        6 -> {
            val rgb = clean.toLongOrNull(16) ?: return fallback
            (0xFF000000L or rgb).toInt()
        }
        8 -> {
            // GDD color-rrggbbaa uses #RRGGBBAA -> convert to Android ARGB
            val rgba = clean.toLongOrNull(16) ?: return fallback
            val rrggbb = (rgba ushr 8) and 0xFFFFFFL
            val aa = rgba and 0xFFL
            ((aa shl 24) or rrggbb).toInt()
        }
        3 -> {
            val r = clean[0].digitToIntOrNull(16) ?: return fallback
            val g = clean[1].digitToIntOrNull(16) ?: return fallback
            val b = clean[2].digitToIntOrNull(16) ?: return fallback
            (0xFF shl 24) or ((r * 17) shl 16) or ((g * 17) shl 8) or (b * 17)
        }
        else -> fallback
    }
}

internal fun withAlphaMul(argb: Int, mul: Float): Int {
    val a = (((argb ushr 24) and 0xFF) * mul.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
    return (a shl 24) or (argb and 0x00FFFFFF)
}

internal fun blendRgb(c0: Int, c1: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val r = (((c0 ushr 16) and 0xFF) * (1f - f) + ((c1 ushr 16) and 0xFF) * f).roundToInt().coerceIn(0, 255)
    val g = (((c0 ushr 8) and 0xFF) * (1f - f) + ((c1 ushr 8) and 0xFF) * f).roundToInt().coerceIn(0, 255)
    val b = ((c0 and 0xFF) * (1f - f) + (c1 and 0xFF) * f).roundToInt().coerceIn(0, 255)
    return (c0 and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
}

internal fun lerpArgb(c0: Int, c1: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val a = (((c0 ushr 24) and 0xFF) * (1f - f) + ((c1 ushr 24) and 0xFF) * f).roundToInt().coerceIn(0, 255)
    val r = (((c0 ushr 16) and 0xFF) * (1f - f) + ((c1 ushr 16) and 0xFF) * f).roundToInt().coerceIn(0, 255)
    val g = (((c0 ushr 8) and 0xFF) * (1f - f) + ((c1 ushr 8) and 0xFF) * f).roundToInt().coerceIn(0, 255)
    val b = ((c0 and 0xFF) * (1f - f) + (c1 and 0xFF) * f).roundToInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

internal fun packFloatRgba(r: Float, g: Float, b: Float, a: Float): Int {
    val a8 = (a.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val r8 = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val g8 = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val b8 = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return (a8 shl 24) or (r8 shl 16) or (g8 shl 8) or b8
}

internal fun normalizeDurationToMs(raw: Double): Long {
    if (!raw.isFinite() || raw <= 0.0) return 0L
    return if (raw < 25.0) (raw * 1000.0).roundToInt().toLong() else raw.roundToInt().toLong()
}

internal fun slugifyId(raw: String): String =
    raw.lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .ifBlank { "ograf-graphic" }

internal fun humanizePropertyKey(key: String): String {
    val spaced = key.replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .replace('_', ' ')
        .replace('-', ' ')
        .trim()
    return spaced.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
}

internal fun JsonElement?.strOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

internal fun JsonElement?.primitiveStringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

internal fun JsonElement?.boolOrNull(): Boolean? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.lowercase(Locale.US)?.toBooleanStrictOrNull()

internal fun JsonElement?.intOrNull(): Int? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.let {
        it.toIntOrNull() ?: it.toDoubleOrNull()?.roundToInt()
    }

internal fun JsonElement?.longOrNull(): Long? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.let {
        it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong()
    }

internal fun JsonElement?.floatOrNull(): Float? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toFloatOrNull()

internal fun JsonElement?.doubleOrNull(): Double? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull()

internal fun glyphBits5x7(ch: Char): Long = when (ch.uppercaseChar()) {
    'A' -> 0b01110_10001_10001_11111_10001_10001_10001L
    'B' -> 0b11110_10001_10001_11110_10001_10001_11110L
    'C' -> 0b01110_10001_10000_10000_10000_10001_01110L
    'D' -> 0b11100_10010_10001_10001_10001_10010_11100L
    'E' -> 0b11111_10000_10000_11110_10000_10000_11111L
    'F' -> 0b11111_10000_10000_11110_10000_10000_10000L
    'G' -> 0b01110_10001_10000_10111_10001_10001_01110L
    'H' -> 0b10001_10001_10001_11111_10001_10001_10001L
    'I' -> 0b01110_00100_00100_00100_00100_00100_01110L
    'J' -> 0b00111_00010_00010_00010_10010_10010_01100L
    'K' -> 0b10001_10010_10100_11000_10100_10010_10001L
    'L' -> 0b10000_10000_10000_10000_10000_10000_11111L
    'M' -> 0b10001_11011_10101_10101_10001_10001_10001L
    'N' -> 0b10001_11001_10101_10011_10001_10001_10001L
    'O' -> 0b01110_10001_10001_10001_10001_10001_01110L
    'P' -> 0b11110_10001_10001_11110_10000_10000_10000L
    'Q' -> 0b01110_10001_10001_10001_10101_10010_01101L
    'R' -> 0b11110_10001_10001_11110_10100_10010_10001L
    'S' -> 0b01111_10000_10000_01110_00001_00001_11110L
    'T' -> 0b11111_00100_00100_00100_00100_00100_00100L
    'U' -> 0b10001_10001_10001_10001_10001_10001_01110L
    'V' -> 0b10001_10001_10001_10001_10001_01010_00100L
    'W' -> 0b10001_10001_10001_10101_10101_11011_10001L
    'X' -> 0b10001_10001_01010_00100_01010_10001_10001L
    'Y' -> 0b10001_10001_01010_00100_00100_00100_00100L
    'Z' -> 0b11111_00001_00010_00100_01000_10000_11111L
    '0' -> 0b01110_10001_10011_10101_11001_10001_01110L
    '1' -> 0b00100_01100_00100_00100_00100_00100_01110L
    '2' -> 0b01110_10001_00001_00110_01000_10000_11111L
    '3' -> 0b11110_00001_00001_01110_00001_00001_11110L
    '4' -> 0b00010_00110_01010_10010_11111_00010_00010L
    '5' -> 0b11111_10000_11110_00001_00001_10001_01110L
    '6' -> 0b00110_01000_10000_11110_10001_10001_01110L
    '7' -> 0b11111_00001_00010_00100_01000_01000_01000L
    '8' -> 0b01110_10001_10001_01110_10001_10001_01110L
    '9' -> 0b01110_10001_10001_01111_00001_00010_01100L
    '+' -> 0b00000_00100_00100_11111_00100_00100_00000L
    '-' -> 0b00000_00000_00000_11111_00000_00000_00000L
    '_' -> 0b00000_00000_00000_00000_00000_00000_11111L
    '.' -> 0b00000_00000_00000_00000_00000_01100_01100L
    ':' -> 0b00000_01100_01100_00000_01100_01100_00000L
    '%' -> 0b11001_11010_00010_00100_01000_01011_10011L
    '@' -> 0b01110_10001_10111_10101_10111_10000_01110L
    '•' -> 0b00000_00000_01110_01110_01110_00000_00000L
    '/' -> 0b00001_00010_00010_00100_01000_01000_10000L
    '!' -> 0b00100_00100_00100_00100_00100_00000_00100L
    ' ' -> 0L
    else -> 0b01110_10101_11111_10101_11111_10101_01110L
}

internal fun sampleBitmapGlyph5x7(ch: Char, gx: Float, gy: Float): Float {
    if (ch == ' ') return 0f
    val bits = glyphBits5x7(ch)
    if (bits == 0L) return 0f
    fun bitAt(ix: Int, iy: Int): Float {
        if (ix !in 0..4 || iy !in 0..6) return 0f
        val shift = (6 - iy) * 5 + (4 - ix)
        return if (((bits ushr shift) and 1L) != 0L) 1f else 0f
    }
    val cx = gx - 0.5f
    val cy = gy - 0.5f
    val x0 = floor(cx).toInt()
    val y0 = floor(cy).toInt()
    val fx = (cx - x0).coerceIn(0f, 1f)
    val fy = (cy - y0).coerceIn(0f, 1f)
    val top = bitAt(x0, y0) * (1f - fx) + bitAt(x0 + 1, y0) * fx
    val bot = bitAt(x0, y0 + 1) * (1f - fx) + bitAt(x0 + 1, y0 + 1) * fx
    return (top * (1f - fy) + bot * fy).coerceIn(0f, 1f)
}
