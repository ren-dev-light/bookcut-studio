/**
 * Deterministic Procedural Test-Pattern & Reference Chart Frame Generator for BookCut Studio.
 *
 * Architectural Role:
 * - Synthesizes pure-Kotlin `ARGB_8888` pixel buffers and Android [Bitmap] frames for built-in test clips,
 *   SMPTE Color Bars, 24-patch ColorChecker charts, and animated skin-tone / grayscale ramp reference slates.
 * - Enables deterministic unit testing, Video Scopes calibration (Waveform, Parade, Vectorscope skin-tone I-line),
 *   and Color Chart Match verification without requiring external camera files on disk.
 *
 * BookCut Studio プロシージャル基準フレーム＆カラーチャート生成エンジン
 *
 * アーキテクチャ上の役割:
 * - 内蔵テストクリップ、SMPTEカラーバー、24パッチ基準カラーチャート、およびスキントーン／16階調グレースケールを含む
 *   決定論的な `ARGB_8888` ピクセル配列および [Bitmap] を純粋Kotlin演算で生成します。
 * - 外部メディアファイルに依存しない単体テスト、ビデオスコープ（ベクトルスコープのスキントーンIライン等）の校正、
 *   およびカラーチャート自動マッチ機能の検証を支えます。
 */
package io.github.bookcut.studio.core.gfx

import android.graphics.Bitmap
import kotlin.math.*

/**
 * Generates deterministic `ARGB_8888` frames for built-in test clips, generators, and ColorChecker stills,
 * while coexisting with decoded camera/video Bitmaps from Android `MediaMetadataRetriever` / `BitmapFactory`.
 *
 * 内蔵テストクリップ・ジェネレーター・カラーチャート静止画向けの決定論的 `ARGB_8888` フレーム生成器。
 */
object ProceduralFrameGenerator {

    /**
     * Standard 24-patch sRGB reference colors (4 rows x 6 columns: Dark/Light Skin, Foliage, Primary RGBCMY, 6-step Neutral Gray).
     * 標準24パッチ基準チャート色（4行×6列: 肌色・自然色・RGBCMY原色・6段階ニュートラルグレー）。
     */
    private val macbethColors = intArrayOf(
        0xFF735244.toInt(), 0xFFC29682.toInt(), 0xFF627A9D.toInt(), 0xFF576C43.toInt(), 0xFF8580B1.toInt(), 0xFF67BDAA.toInt(),
        0xFFD67E2C.toInt(), 0xFF505BA6.toInt(), 0xFFC15A63.toInt(), 0xFF5E3C6C.toInt(), 0xFF9DBC40.toInt(), 0xFFE0A32E.toInt(),
        0xFF383D96.toInt(), 0xFF469449.toInt(), 0xFFAF363C.toInt(), 0xFFE7C71F.toInt(), 0xFFBB5695.toInt(), 0xFF0885A1.toInt(),
        0xFFF3F3F2.toInt(), 0xFFC8C8C8.toInt(), 0xFFA0A0A0.toInt(), 0xFF7A7A79.toInt(), 0xFF555555.toInt(), 0xFF343434.toInt()
    )

    /**
     * 75% broadcast SMPTE primary & secondary vertical color bar values (White, Yellow, Cyan, Green, Magenta, Red, Blue).
     * 放送基準 75% SMPTE カラーバーの7色配列（白・黄・シアン・緑・マゼンタ・赤・青）。
     */
    private val smpteBars = intArrayOf(
        0xFFEBEBEB.toInt(), // White / 白
        0xFFDBD916.toInt(), // Yellow / 黄
        0xFF16D9DB.toInt(), // Cyan / シアン
        0xFF16DB26.toInt(), // Green / 緑
        0xFFDB16C8.toInt(), // Magenta / マゼンタ
        0xFFDB1E16.toInt(), // Red / 赤
        0xFF1624DB.toInt()  // Blue / 青
    )

    /**
     * Synthesizes a packed `ARGB_8888` [IntArray] of size `max(16, width) * max(16, height)` for [patternId] at [frameIndex].
     * 指定されたパターンIDとフレーム番号に対応する `ARGB_8888` ピクセル配列を生成します（最小16×16ピクセル保証）。
     */
    fun generatePixels(
        patternId: String,
        width: Int,
        height: Int,
        frameIndex: Long = 0L
    ): IntArray {
        val w = width.coerceAtLeast(16)
        val h = height.coerceAtLeast(16)
        val pixels = IntArray(w * h)
        when (patternId) {
            "smpte_color_bars", "SMPTE Color Bar" -> fillSmpteBars(pixels, w, h, frameIndex)
            "colorchecker_horizon_sunset", "colorchecker_twilight" -> fillColorCheckerScene(
                pixels, w, h, twilight = patternId == "colorchecker_twilight"
            )
            else -> fillCinemaGradientShapes(pixels, w, h, frameIndex)
        }
        return pixels
    }

    /**
     * Wraps [generatePixels] into an Android `Bitmap.Config.ARGB_8888` instance for UI thumbnail and viewer display.
     * [generatePixels] の出力を Android の `ARGB_8888` [Bitmap] として生成します。
     */
    fun generateBitmap(
        patternId: String,
        width: Int = 320,
        height: Int = 180,
        frameIndex: Long = 0L
    ): Bitmap {
        val w = width.coerceAtLeast(16)
        val h = height.coerceAtLeast(16)
        val px = generatePixels(patternId, w, h, frameIndex)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Renders 7 vertical SMPTE color bars (top 78%), a 16-step grayscale staircase (bottom 22%),
     * and a horizontally sweeping motion-verification disc synced to `frame % 96`.
     *
     * 上部78%に7色SMPTEバー、下部22%に16段階グレースケール階段を描画し、再生フレーム同期確認用の移動マーカー円を重畳します。
     */
    private fun fillSmpteBars(pixels: IntArray, w: Int, h: Int, frame: Long) {
        val barAreaH = (h * 0.78f).toInt()
        val bounceX = (((frame % 96L) / 96.0f) * w).toInt()
        val bounceY = (h * 0.42f).toInt()
        val ballR2 = (min(w, h) * 0.07f).let { (it * it).toInt() }

        for (y in 0 until h) {
            for (x in 0 until w) {
                val base = if (y < barAreaH) {
                    val idx = ((x * smpteBars.size) / w).coerceIn(0, smpteBars.lastIndex)
                    smpteBars[idx]
                } else {
                    val step = (x * 16) / w
                    val v = ((step * 255) / 15).coerceIn(0, 255)
                    (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
                val dx = x - bounceX
                val dy = y - bounceY
                pixels[y * w + x] = if (dx * dx + dy * dy <= ballR2) 0xFFFF5E3A.toInt() else base
            }
        }
    }

    /**
     * Renders a smooth cinematic gradient backdrop, 16-step bottom luma ramp, cyan saturation patch,
     * neutral white reference circle, and an oscillating skin-tone circle calibrated to the Vectorscope I-line.
     *
     * シネマ風グラデーション背景、下部16階調ルマランプ、シアン彩度パッチ、ホワイト基準円、およびベクトルスコープの
     * スキントーンIライン上に乗る肌色基準円をフレームアニメーション付きで描画します。
     */
    private fun fillCinemaGradientShapes(pixels: IntArray, w: Int, h: Int, frame: Long) {
        val rampTop = (h * 0.88f).toInt()
        val t = (frame % 240L) / 240f
        val skinCx = (w * (0.45f + 0.08f * sin(t * 2f * PI.toFloat())))
        val skinCy = h * 0.42f
        val skinR2 = (min(w, h) * 0.14f).let { it * it }

        val whiteCx = (w * (0.15f + 0.65f * t))
        val whiteCy = h * 0.46f
        val whiteR2 = (min(w, h) * 0.09f).let { it * it }

        val cyanLeft = (w * 0.74f).toInt()
        val cyanRight = (w * 0.84f).toInt()
        val cyanTop = (h * 0.52f).toInt()
        val cyanBottom = (h * 0.68f).toInt()

        for (y in 0 until h) {
            val fy = y.toFloat() / h.toFloat()
            for (x in 0 until w) {
                if (y >= rampTop) {
                    val step = (x * 16) / w
                    val g = ((step * 255) / 15).coerceIn(0, 255)
                    pixels[y * w + x] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
                    continue
                }
                val fx = x.toFloat() / w.toFloat()
                var r = (65f + 185f * fx).toInt().coerceIn(0, 255)
                var g = (85f + 145f * fx - 30f * fy).toInt().coerceIn(0, 255)
                var b = (225f - 140f * fx + 20f * fy).toInt().coerceIn(0, 255)

                val dSkin = (x - skinCx) * (x - skinCx) + (y - skinCy) * (y - skinCy)
                val dWhite = (x - whiteCx) * (x - whiteCx) + (y - whiteCy) * (y - whiteCy)
                if (dSkin <= skinR2) {
                    // Skin-tone reference circle (aligns with Vectorscope I-line) / スキントーン基準円（Iライン整合）
                    r = 210; g = 161; b = 132
                } else if (dWhite <= whiteR2) {
                    r = 242; g = 240; b = 232
                } else if (x in cyanLeft..cyanRight && y in cyanTop..cyanBottom) {
                    r = 38; g = 210; b = 236
                }
                pixels[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    /**
     * Renders an outdoor sunset or twilight landscape containing a solar highlight disc, concentric resolution rings,
     * and a 6x4 24-patch ColorChecker chart in the lower-left quadrant for Color Match & RAW grading workflows.
     *
     * 夕景／トワイライトの空と地上グラデーション、ハイライト太陽円、解像力確認用同心円リング、および左下の
     * 6×4パッチ基準カラーチャートを描画します（カラーマッチ・RAW現像検証用）。
     */
    private fun fillColorCheckerScene(pixels: IntArray, w: Int, h: Int, twilight: Boolean) {
        val horizonY = (h * 0.56f).toInt()
        val sunCx = if (twilight) w * 0.34f else w * 0.72f
        val sunCy = h * 0.32f
        val sunR2 = (min(w, h) * 0.095f).let { it * it }

        val targetCx = w * 0.71f
        val targetCy = h * 0.68f
        val targetMaxR = min(w, h) * 0.21f

        val chartLeft = (w * 0.06f).toInt()
        val chartRight = (w * 0.48f).toInt()
        val chartTop = (h * 0.48f).toInt()
        val chartBottom = (h * 0.86f).toInt()

        for (y in 0 until h) {
            val fy = y.toFloat() / h.toFloat()
            for (x in 0 until w) {
                var argb = if (y < horizonY) {
                    val t = y.toFloat() / horizonY.toFloat()
                    if (twilight) {
                        val r = (92f + 128f * t).toInt().coerceIn(0, 255)
                        val g = (48f + 78f * t).toInt().coerceIn(0, 255)
                        val b = (128f + 18f * t).toInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    } else {
                        val r = (44f + 190f * t).toInt().coerceIn(0, 255)
                        val g = (96f + 84f * t).toInt().coerceIn(0, 255)
                        val b = (168f - 62f * t).toInt().coerceIn(0, 255)
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                } else {
                    val gMix = ((fy - 0.56f) * 40f).toInt()
                    val r = (42 - gMix / 2).coerceIn(16, 80)
                    val g = (86 - gMix).coerceIn(32, 110)
                    val b = (68 - gMix / 2).coerceIn(24, 95)
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }

                val dSun = (x - sunCx) * (x - sunCx) + (y - sunCy) * (y - sunCy)
                if (dSun <= sunR2) {
                    argb = 0xFFF7ECB5.toInt()
                }

                val dTarget = sqrt((x - targetCx) * (x - targetCx) + (y - targetCy) * (y - targetCy))
                if (dTarget <= targetMaxR) {
                    val ring = ((dTarget / targetMaxR) * 9f).toInt()
                    argb = if (ring % 2 == 0) 0xFF141414.toInt() else 0xFFF5F5F5.toInt()
                }

                // 6x4 ColorChecker grid with dark matte cell borders / 黒枠付き 6×4 カラーチャート描画
                if (x in chartLeft..chartRight && y in chartTop..chartBottom) {
                    val cw = (chartRight - chartLeft).coerceAtLeast(6)
                    val ch = (chartBottom - chartTop).coerceAtLeast(4)
                    val col = (((x - chartLeft) * 6) / cw).coerceIn(0, 5)
                    val row = (((y - chartTop) * 4) / ch).coerceIn(0, 3)
                    val cellW = cw / 6
                    val cellH = ch / 4
                    val localX = (x - chartLeft) % cellW.coerceAtLeast(1)
                    val localY = (y - chartTop) % cellH.coerceAtLeast(1)
                    val border = max(2, min(cellW, cellH) / 12)
                    argb = if (localX < border || localY < border || localX > cellW - border || localY > cellH - border) {
                        0xFF1D1D1D.toInt()
                    } else {
                        macbethColors[row * 6 + col]
                    }
                }

                pixels[y * w + x] = argb
            }
        }
    }
}
