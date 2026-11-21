package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.ColorScienceMode
import io.github.bookcut.studio.core.model.GamutMappingMethod
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.PhotoPrimaryAdjustments
import io.github.bookcut.studio.core.model.ResolveColorSpace
import io.github.bookcut.studio.core.model.ResolveGammaCurve
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.ToneMappingMethod
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

/**
 * 1D/3D `.cube` Lookup Table Lattice Sampler, Built-In Film Print Catalog, Parser & 32-Bit Float LUT Baker (`engine/color`).
 *
 * Provides IRIDAS `.cube` parsing (including combined 1D shaper + 3D lattice pre-baking), 8-vertex trilinear
 * and 4-vertex Sakamoto tetrahedral simplex interpolation, built-in film print/technical 3D LUTs, and
 * 33-point / 65-point `.cube` baking across single node graphs and multi-level Color Page pipelines.
 *
 * BookCut Studio 1D/3D `.cube` ルックアップテーブル補間・内蔵フィルムプリントLUTカタログ・パーサー・32bit浮動小数点LUTベイカー (`engine/color`)。
 * - IRIDAS `.cube` 仕様（R最速・G中間・B最遅格納、1Dシェイパー＋3D格子の事前合成を含む）の解析
 * - 8頂点トライリニア補間および無彩色対角線 (`c000 -> c111`) を共有する6分割・4頂点テトラヘドラル（四面体）単体補間
 * - 33点 / 65点 `.cube` 3D LUT の単一ノードグラフおよびマルチレベル・カラーパイプラインからの高精度出力
 */

/**
 * 3D Lookup Table (.cube) lattice with both hardware-style Trilinear (8-vertex box)
 * and mastering-grade Tetrahedral (4-vertex Sakamoto simplex) interpolation.
 *
 * Lattice storage convention (IRIDAS .cube standard):
 * Red index varies fastest, Green second, Blue slowest:
 * `offset = ((bIdx * size + gIdx) * size + rIdx) * 3`
 *
 * トライリニア補間（8頂点ボックス）およびマスタリング品質のテトラヘドラル補間（坂本式4頂点シンプレックス）を備えた
 * 3D LUT (`.cube`) 格子データ構造。
 * 格子配列は IRIDAS `.cube` 規格に従い Red 最速・Green 中間・Blue 最遅 (`offset = ((bIdx * size + gIdx) * size + rIdx) * 3`) で格納されます。
 */
data class CubeLut3D(
    val title: String,
    val size: Int,
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
    val tableRgb: FloatArray
) {
    init {
        require(size >= 2) { "CubeLut3D size must be >= 2, got $size" }
        require(domainMin.size >= 3 && domainMax.size >= 3) { "Domain bounds must have 3 channels" }
        require(tableRgb.size >= size * size * size * 3) {
            "tableRgb length (${tableRgb.size}) smaller than required ${size * size * size * 3}"
        }
    }

    private fun normalizeChannel(v: Float, ch: Int): Float {
        val lo = domainMin[ch]
        val hi = domainMax[ch]
        val span = hi - lo
        if (abs(span) < 1e-7f) return 0f
        return ((v - lo) / span).coerceIn(0f, 1f)
    }

    private fun vertexOffset(ri: Int, gi: Int, bi: Int): Int =
        ((bi * size + gi) * size + ri) * 3

    /**
     * Standard 8-point Trilinear interpolation.
     *
     * 標準的な8頂点トライリニア（三線形）補間。サブキューブ内の `(dr, dg, db)` に沿ってR→G→B軸順に線形補間します。
     */
    fun sampleTrilinear(r: Float, g: Float, b: Float): FloatArray {
        val maxIdx = size - 1
        val sr = normalizeChannel(r, 0) * maxIdx
        val sg = normalizeChannel(g, 1) * maxIdx
        val sb = normalizeChannel(b, 2) * maxIdx

        val r0 = sr.toInt().coerceIn(0, maxIdx)
        val g0 = sg.toInt().coerceIn(0, maxIdx)
        val b0 = sb.toInt().coerceIn(0, maxIdx)
        val r1 = (r0 + 1).coerceAtMost(maxIdx)
        val g1 = (g0 + 1).coerceAtMost(maxIdx)
        val b1 = (b0 + 1).coerceAtMost(maxIdx)

        val dr = (sr - r0).coerceIn(0f, 1f)
        val dg = (sg - g0).coerceIn(0f, 1f)
        val db = (sb - b0).coerceIn(0f, 1f)

        val i000 = vertexOffset(r0, g0, b0)
        val i100 = vertexOffset(r1, g0, b0)
        val i010 = vertexOffset(r0, g1, b0)
        val i110 = vertexOffset(r1, g1, b0)
        val i001 = vertexOffset(r0, g0, b1)
        val i101 = vertexOffset(r1, g0, b1)
        val i011 = vertexOffset(r0, g1, b1)
        val i111 = vertexOffset(r1, g1, b1)

        val out = FloatArray(3)
        val omr = 1f - dr
        val omg = 1f - dg
        val omb = 1f - db

        for (ch in 0..2) {
            val c00 = tableRgb[i000 + ch] * omr + tableRgb[i100 + ch] * dr
            val c10 = tableRgb[i010 + ch] * omr + tableRgb[i110 + ch] * dr
            val c01 = tableRgb[i001 + ch] * omr + tableRgb[i101 + ch] * dr
            val c11 = tableRgb[i011 + ch] * omr + tableRgb[i111 + ch] * dr

            val c0 = c00 * omg + c10 * dg
            val c1 = c01 * omg + c11 * dg
            out[ch] = c0 * omb + c1 * db
        }
        return out
    }

    /**
     * Mastering-grade 4-vertex Tetrahedral simplex interpolation.
     * Partitions each sub-cube into 6 tetrahedra sharing the neutral diagonal (c000 -> c111)
     * so neutral grays never cross-contaminate with off-axis chromatic vertices.
     *
     * マスタリング品質の4頂点テトラヘドラル（四面体）補間。
     * 各サブキューブを無彩色対角線 (`c000 -> c111`) を共有する6つの四面体 (`T1..T6`) に分割するため、
     * ニュートラルグレーが軸外の有彩色格子点と混色汚染を起こしません。
     */
    fun sampleTetrahedral(r: Float, g: Float, b: Float): FloatArray {
        val out = FloatArray(3)
        sampleTetrahedralInto(r, g, b, out)
        return out
    }

    /**
     * Zero-allocation tetrahedral LUT sampler writing `[R, G, B]` directly into [out].
     *
     * ヒープ割り当てゼロでテトラヘドラル補間結果 `[R, G, B]` を [out] に直接書き込む高速サンプラー。
     */
    fun sampleTetrahedralInto(r: Float, g: Float, b: Float, out: FloatArray) {
        val maxIdx = size - 1
        val sr = normalizeChannel(r, 0) * maxIdx
        val sg = normalizeChannel(g, 1) * maxIdx
        val sb = normalizeChannel(b, 2) * maxIdx

        val r0 = sr.toInt().coerceIn(0, maxIdx)
        val g0 = sg.toInt().coerceIn(0, maxIdx)
        val b0 = sb.toInt().coerceIn(0, maxIdx)
        val r1 = (r0 + 1).coerceAtMost(maxIdx)
        val g1 = (g0 + 1).coerceAtMost(maxIdx)
        val b1 = (b0 + 1).coerceAtMost(maxIdx)

        val dr = (sr - r0).coerceIn(0f, 1f)
        val dg = (sg - g0).coerceIn(0f, 1f)
        val db = (sb - b0).coerceIn(0f, 1f)

        val i000 = vertexOffset(r0, g0, b0)
        val i111 = vertexOffset(r1, g1, b1)

        when {
            dr >= dg && dg >= db -> {
                // T1: R >= G >= B -> c000, c100, c110, c111
                val i100 = vertexOffset(r1, g0, b0)
                val i110 = vertexOffset(r1, g1, b0)
                for (ch in 0..2) {
                    val c000 = tableRgb[i000 + ch]
                    val c100 = tableRgb[i100 + ch]
                    val c110 = tableRgb[i110 + ch]
                    val c111 = tableRgb[i111 + ch]
                    out[ch] = c000 + dr * (c100 - c000) + dg * (c110 - c100) + db * (c111 - c110)
                }
            }
            dr >= db && db >= dg -> {
                // T2: R >= B >= G -> c000, c100, c101, c111
                val i100 = vertexOffset(r1, g0, b0)
                val i101 = vertexOffset(r1, g0, b1)
                for (ch in 0..2) {
                    val c000 = tableRgb[i000 + ch]
                    val c100 = tableRgb[i100 + ch]
                    val c101 = tableRgb[i101 + ch]
                    val c111 = tableRgb[i111 + ch]
                    out[ch] = c000 + dr * (c100 - c000) + db * (c101 - c100) + dg * (c111 - c101)
                }
            }
            db >= dr && dr >= dg -> {
                // T3: B >= R >= G -> c000, c001, c101, c111
                val i001 = vertexOffset(r0, g0, b1)
                val i101 = vertexOffset(r1, g0, b1)
                for (ch in 0..2) {
                    val c000 = tableRgb[i000 + ch]
                    val c001 = tableRgb[i001 + ch]
                    val c101 = tableRgb[i101 + ch]
                    val c111 = tableRgb[i111 + ch]
                    out[ch] = c000 + db * (c001 - c000) + dr * (c101 - c001) + dg * (c111 - c101)
                }
            }
            dg >= dr && dr >= db -> {
                // T4: G >= R >= B -> c000, c010, c110, c111
                val i010 = vertexOffset(r0, g1, b0)
                val i110 = vertexOffset(r1, g1, b0)
                for (ch in 0..2) {
                    val c000 = tableRgb[i000 + ch]
                    val c010 = tableRgb[i010 + ch]
                    val c110 = tableRgb[i110 + ch]
                    val c111 = tableRgb[i111 + ch]
                    out[ch] = c000 + dg * (c010 - c000) + dr * (c110 - c010) + db * (c111 - c110)
                }
            }
            dg >= db && db >= dr -> {
                // T5: G >= B >= R -> c000, c010, c011, c111
                val i010 = vertexOffset(r0, g1, b0)
                val i011 = vertexOffset(r0, g1, b1)
                for (ch in 0..2) {
                    val c000 = tableRgb[i000 + ch]
                    val c010 = tableRgb[i010 + ch]
                    val c011 = tableRgb[i011 + ch]
                    val c111 = tableRgb[i111 + ch]
                    out[ch] = c000 + dg * (c010 - c000) + db * (c011 - c010) + dr * (c111 - c011)
                }
            }
            else -> {
                // T6: B >= G >= R -> c000, c001, c011, c111
                val i001 = vertexOffset(r0, g0, b1)
                val i011 = vertexOffset(r0, g1, b1)
                for (ch in 0..2) {
                    val c000 = tableRgb[i000 + ch]
                    val c001 = tableRgb[i001 + ch]
                    val c011 = tableRgb[i011 + ch]
                    val c111 = tableRgb[i111 + ch]
                    out[ch] = c000 + db * (c001 - c000) + dg * (c011 - c001) + dr * (c111 - c011)
                }
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CubeLut3D) return false
        return title == other.title &&
            size == other.size &&
            domainMin.contentEquals(other.domainMin) &&
            domainMax.contentEquals(other.domainMax) &&
            tableRgb.contentEquals(other.tableRgb)
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + size
        result = 31 * result + domainMin.contentHashCode()
        result = 31 * result + domainMax.contentHashCode()
        result = 31 * result + tableRgb.contentHashCode()
        return result
    }
}

/**
 * Factory catalog of BookCut Studio Film Print, Technical & Creative 3D LUTs.
 *
 * BookCut Studio 内蔵フィルムプリントエミュレーション・テクニカル変換・クリエイティブ 3D LUT カタログ。
 * 17x17x17 格子で遅延生成され、大文字小文字を区別しない名前解決および互換エイリアス検索 ([resolveKey], [find]) に対応します。
 */
object BuiltInLuts {

    private const val BUILTIN_SIZE = 17

    val catalog: Map<String, CubeLut3D> by lazy {
        linkedMapOf(
            "Cinema Log Gen 6 to Rec.709" to buildLut("Cinema Log Gen 6 to Rec.709") { r, g, b ->
                // Log-to-Rec.709 filmic toe + soft highlight roll-off + gamut expansion
                fun filmCurve(x: Float): Float {
                    val centered = (x - 0.38f) * 5.2f
                    val sig = 1f / (1f + kotlin.math.exp(-centered))
                    val s0 = 1f / (1f + kotlin.math.exp(0.38f * 5.2f))
                    val s1 = 1f / (1f + kotlin.math.exp(-(1f - 0.38f) * 5.2f))
                    return ((sig - s0) / (s1 - s0)).coerceIn(0f, 1f)
                }
                val cr = filmCurve(r)
                val cg = filmCurve(g)
                val cb = filmCurve(b)
                val luma = 0.2126f * cr + 0.7152f * cg + 0.0722f * cb
                val sat = 1.24f - 0.18f * luma * luma
                floatArrayOf(
                    (luma + (cr - luma) * sat).coerceIn(0f, 1f),
                    (luma + (cg - luma) * sat).coerceIn(0f, 1f),
                    (luma + (cb - luma) * sat).coerceIn(0f, 1f)
                )
            },
            "Rec.709 Print Film Warm (2383-Style) D65" to buildLut("Rec.709 Print Film Warm (2383-Style) D65") { r, g, b ->
                // Classic warm print film emulation (2383-style, D65 white point)
                fun printContrast(x: Float): Float {
                    val c = x.coerceIn(0f, 1f)
                    val s = c * c * (3f - 2f * c)
                    return (0.015f + 0.975f * (0.35f * c + 0.65f * s)).coerceIn(0f, 1f)
                }
                var pr = printContrast(r)
                var pg = printContrast(g)
                var pb = printContrast(b)
                val luma = 0.2126f * pr + 0.7152f * pg + 0.0722f * pb
                // Subtractive cyan-blue shift in sky + warm golden highlight split + deep reds
                val hiWeight = luma * luma
                val shWeight = (1f - luma) * (1f - luma)
                val blueExcess = max(0f, pb - 0.5f * (pr + pg))
                pr = (pr + 0.032f * hiWeight - 0.015f * shWeight).coerceIn(0f, 1f)
                pg = (pg + 0.014f * hiWeight + 0.14f * blueExcess).coerceIn(0f, 1f)
                pb = (pb - 0.028f * hiWeight + 0.022f * shWeight - 0.05f * blueExcess).coerceIn(0f, 1f)
                // Preserve neutral D65 white at (1,1,1)
                val neutralMask = 1f - (maxOf(r, g, b) - minOf(r, g, b)).coerceIn(0f, 1f)
                val d65Lock = neutralMask * hiWeight * 0.65f
                floatArrayOf(
                    pr * (1f - d65Lock) + luma * d65Lock,
                    pg * (1f - d65Lock) + luma * d65Lock,
                    pb * (1f - d65Lock) + luma * d65Lock
                )
            },
            "Rec.709 Print Film Cool (3513-Style) D65" to buildLut("Rec.709 Print Film Cool (3513-Style) D65") { r, g, b ->
                // Cool print stock emulation (3513-style, D65): emerald greens, clean magenta/red separation
                fun fujiCurve(x: Float): Float {
                    val c = x.coerceIn(0f, 1f)
                    val toe = c.pow(1.08f)
                    val shoulder = 1f - (1f - toe).pow(1.12f)
                    return (0.01f + 0.985f * shoulder).coerceIn(0f, 1f)
                }
                val fr = fujiCurve(r)
                val fg = fujiCurve(g)
                val fb = fujiCurve(b)
                val greenDominance = max(0f, fg - max(fr, fb))
                val luma = 0.2126f * fr + 0.7152f * fg + 0.0722f * fb
                val sh = (1f - luma) * (1f - luma)
                floatArrayOf(
                    (fr - 0.08f * greenDominance - 0.012f * sh).coerceIn(0f, 1f),
                    (fg + 0.03f * greenDominance + 0.008f * sh).coerceIn(0f, 1f),
                    (fb + 0.10f * greenDominance + 0.018f * sh).coerceIn(0f, 1f)
                )
            },
            "Cinematic Teal & Orange" to buildLut("Cinematic Teal & Orange") { r, g, b ->
                val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                val shadowW = (1f - luma).pow(1.6f) * (4f * luma * (1f - luma * 0.5f)).coerceIn(0f, 1f)
                val warmMask = max(0f, r - 0.5f * (g + b))
                val cr = (r - 0.09f * shadowW + 0.14f * warmMask).coerceIn(0f, 1f)
                val cg = (g + 0.03f * shadowW + 0.04f * warmMask).coerceIn(0f, 1f)
                val cb = (b + 0.12f * shadowW - 0.11f * warmMask).coerceIn(0f, 1f)
                // Gentle filmic S-curve around 0.435 pivot
                fun contrast(v: Float) = (0.435f + (v - 0.435f) * 1.12f).coerceIn(0f, 1f)
                floatArrayOf(contrast(cr), contrast(cg), contrast(cb))
            },
            "Bleach Bypass" to buildLut("Bleach Bypass") { r, g, b ->
                // Silver retention: mixes high-contrast silver luma overlay with desaturated color
                val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
                val desat = 0.48f
                val dr = luma + (r - luma) * desat
                val dg = luma + (g - luma) * desat
                val db = luma + (b - luma) * desat
                fun overlay(base: Float, silver: Float): Float =
                    if (base < 0.5f) 2f * base * silver else 1f - 2f * (1f - base) * (1f - silver)
                val mix = 0.62f
                floatArrayOf(
                    (dr * (1f - mix) + overlay(dr, luma) * mix).coerceIn(0f, 1f),
                    (dg * (1f - mix) + overlay(dg, luma) * mix).coerceIn(0f, 1f),
                    (db * (1f - mix) + overlay(db, luma) * mix).coerceIn(0f, 1f)
                )
            },
            "Monochrome Silver" to buildLut("Monochrome Silver") { r, g, b ->
                // Panchromatic silver-halide B&W stock curve
                val panLuma = (0.28f * r + 0.62f * g + 0.10f * b).coerceIn(0f, 1f)
                val curved = (0.5f + 0.5f * tanh((panLuma - 0.46f) * 2.55f) / tanh(0.54f * 2.55f))
                    .coerceIn(0f, 1f)
                floatArrayOf(curved, curved, curved)
            }
        )
    }

    fun resolveKey(name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        if (catalog.containsKey(trimmed)) return trimmed
        val stem = trimmed
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .removeSuffix(".cube")
            .removeSuffix(".CUBE")
            .trim()
        catalog.keys.firstOrNull { it.equals(stem, ignoreCase = true) || it.equals(trimmed, ignoreCase = true) }?.let { return it }
        return when {
            trimmed.contains("Gen 6", ignoreCase = true) &&
                (trimmed.contains("Film", ignoreCase = true) ||
                    trimmed.contains("Cinema Log", ignoreCase = true) ||
                    trimmed.contains("Log", ignoreCase = true)) ->
                "Cinema Log Gen 6 to Rec.709"
            trimmed.contains("2383", ignoreCase = true) ->
                "Rec.709 Print Film Warm (2383-Style) D65"
            trimmed.contains("3513", ignoreCase = true) ->
                "Rec.709 Print Film Cool (3513-Style) D65"
            else -> null
        }
    }

    fun find(name: String): CubeLut3D? = resolveKey(name)?.let { catalog[it] }

    private inline fun buildLut(
        title: String,
        transform: (Float, Float, Float) -> FloatArray
    ): CubeLut3D {
        val n = BUILTIN_SIZE
        val table = FloatArray(n * n * n * 3)
        val denom = (n - 1).toFloat()
        var idx = 0
        for (bi in 0 until n) {
            val b = bi / denom
            for (gi in 0 until n) {
                val g = gi / denom
                for (ri in 0 until n) {
                    val r = ri / denom
                    val rgb = transform(r, g, b)
                    table[idx++] = rgb[0]
                    table[idx++] = rgb[1]
                    table[idx++] = rgb[2]
                }
            }
        }
        return CubeLut3D(title = title, size = n, tableRgb = table)
    }
}

/**
 * `.cube` 1D/3D parser and 33-point / 65-point `.cube` LUT generator.
 *
 * IRIDAS `.cube` 形式の1D/3Dパーサーおよび33点・65点 `.cube` 3D LUT ジェネレーター。
 */
object CubeLutEngine {

    /**
     * Parses a standard IRIDAS `.cube` LUT text into a [CubeLut3D].
     * Supports `TITLE`, `DOMAIN_MIN`, `DOMAIN_MAX`, `LUT_3D_SIZE`, and `LUT_1D_SIZE`
     * (including combined 1D shaper + 3D lattice: 1D always executes before 3D).
     *
     * 標準 IRIDAS `.cube` テキストを解析して [CubeLut3D] を生成します。
     * `TITLE`、`DOMAIN_MIN`、`DOMAIN_MAX`、`LUT_3D_SIZE`、`LUT_1D_SIZE` に対応し、
     * 1Dシェイパー＋3D格子の複合LUTでは仕様通り「1Dシェイパー適用後に3Dテトラヘドラル補間」の順で事前合成します。
     */
    fun parseCubeLut(cubeText: String, fallbackTitle: String = "Custom LUT"): CubeLut3D {
        val swappedArgs = !cubeText.contains('\n') && fallbackTitle.contains('\n')
        val effectiveCubeText = if (swappedArgs) fallbackTitle else cubeText
        val effectiveFallbackTitle = if (swappedArgs) cubeText else fallbackTitle
        var title = effectiveFallbackTitle
        val domainMin = floatArrayOf(0f, 0f, 0f)
        val domainMax = floatArrayOf(1f, 1f, 1f)
        var size3D = 0
        var size1D = 0
        val triplets = ArrayList<Float>(4096)

        for (rawLine in effectiveCubeText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue

            val upper = line.uppercase(Locale.US)
            when {
                upper.startsWith("TITLE") -> {
                    val firstQuote = line.indexOf('"')
                    val lastQuote = line.lastIndexOf('"')
                    title = if (firstQuote >= 0 && lastQuote > firstQuote) {
                        line.substring(firstQuote + 1, lastQuote)
                    } else {
                        line.substring(5).trim().trim('"').ifEmpty { effectiveFallbackTitle }
                    }
                }
                upper.startsWith("DOMAIN_MIN") -> {
                    val parts = splitWhitespace(line)
                    if (parts.size >= 4) {
                        domainMin[0] = parts[1].toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
                        domainMin[1] = parts[2].toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
                        domainMin[2] = parts[3].toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
                    }
                }
                upper.startsWith("DOMAIN_MAX") -> {
                    val parts = splitWhitespace(line)
                    if (parts.size >= 4) {
                        domainMax[0] = parts[1].toFloatOrNull()?.takeIf { it.isFinite() } ?: 1f
                        domainMax[1] = parts[2].toFloatOrNull()?.takeIf { it.isFinite() } ?: 1f
                        domainMax[2] = parts[3].toFloatOrNull()?.takeIf { it.isFinite() } ?: 1f
                    }
                }
                upper.startsWith("LUT_1D_INPUT_RANGE") || upper.startsWith("LUT_3D_INPUT_RANGE") -> {
                    val parts = splitWhitespace(line)
                    if (parts.size >= 3) {
                        val lo = parts[1].toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
                        val hi = parts[2].toFloatOrNull()?.takeIf { it.isFinite() } ?: 1f
                        domainMin.fill(lo)
                        domainMax.fill(hi)
                    }
                }
                upper.startsWith("LUT_3D_SIZE") -> {
                    val parts = splitWhitespace(line)
                    if (parts.size >= 2) {
                        size3D = (parts[1].toIntOrNull() ?: 0).coerceIn(2, 129)
                    }
                }
                upper.startsWith("LUT_1D_SIZE") -> {
                    val parts = splitWhitespace(line)
                    if (parts.size >= 2) {
                        size1D = (parts[1].toIntOrNull() ?: 0).coerceAtLeast(2)
                    }
                }
                else -> {
                    val parts = splitWhitespace(line)
                    if (parts.size >= 3) {
                        val r = parts[0].toFloatOrNull()?.takeIf { it.isFinite() }
                        val g = parts[1].toFloatOrNull()?.takeIf { it.isFinite() }
                        val b = parts[2].toFloatOrNull()?.takeIf { it.isFinite() }
                        if (r != null && g != null && b != null) {
                            triplets.add(r)
                            triplets.add(g)
                            triplets.add(b)
                        }
                    }
                }
            }
        }

        // Case 1: Combined 1D Shaper + 3D LUT (1D LUT executes BEFORE 3D LUT)
        if (size1D >= 2 && size3D >= 2 && triplets.size >= (size1D + size3D * size3D * size3D) * 3) {
            val table1D = FloatArray(size1D * 3) { triplets[it] }
            val offset3D = size1D * 3
            val raw3D = FloatArray(size3D * size3D * size3D * 3) { triplets[offset3D + it] }
            val lut3D = CubeLut3D(title = title, size = size3D, tableRgb = raw3D)
            val baked = FloatArray(size3D * size3D * size3D * 3)
            val denom = (size3D - 1).toFloat()
            var outIdx = 0
            for (bi in 0 until size3D) {
                val sb = sample1DChannel(table1D, size1D, bi / denom, 2)
                for (gi in 0 until size3D) {
                    val sg = sample1DChannel(table1D, size1D, gi / denom, 1)
                    for (ri in 0 until size3D) {
                        val sr = sample1DChannel(table1D, size1D, ri / denom, 0)
                        val sampled = lut3D.sampleTetrahedral(sr, sg, sb)
                        baked[outIdx++] = sampled[0]
                        baked[outIdx++] = sampled[1]
                        baked[outIdx++] = sampled[2]
                    }
                }
            }
            return CubeLut3D(
                title = title,
                size = size3D,
                domainMin = domainMin,
                domainMax = domainMax,
                tableRgb = baked
            )
        }

        // Case 2: Standard 3D LUT
        if (size3D >= 2) {
            val expected = size3D * size3D * size3D * 3
            require(triplets.size >= expected) {
                "Invalid .cube 3D LUT '$title': expected ${expected / 3} RGB lines for size $size3D, found ${triplets.size / 3}"
            }
            val table = FloatArray(expected) { triplets[it] }
            return CubeLut3D(
                title = title,
                size = size3D,
                domainMin = domainMin,
                domainMax = domainMax,
                tableRgb = table
            )
        }

        // Case 3: Pure 1D LUT -> promote to separable 33-point 3D lattice
        if (size1D >= 2 && triplets.size >= size1D * 3) {
            val table1D = FloatArray(size1D * 3) { triplets[it] }
            val n = min(33, max(17, size1D.coerceAtMost(33)))
            val table3D = FloatArray(n * n * n * 3)
            val denom = (n - 1).toFloat()
            var idx = 0
            for (bi in 0 until n) {
                val bVal = sample1DChannel(table1D, size1D, bi / denom, 2)
                for (gi in 0 until n) {
                    val gVal = sample1DChannel(table1D, size1D, gi / denom, 1)
                    for (ri in 0 until n) {
                        val rVal = sample1DChannel(table1D, size1D, ri / denom, 0)
                        table3D[idx++] = rVal
                        table3D[idx++] = gVal
                        table3D[idx++] = bVal
                    }
                }
            }
            return CubeLut3D(
                title = title,
                size = n,
                domainMin = domainMin,
                domainMax = domainMax,
                tableRgb = table3D
            )
        }

        // Case 4: Infer cube root if header omitted LUT_3D_SIZE
        val count = triplets.size / 3
        val inferred = Math.cbrt(count.toDouble()).let { kotlin.math.round(it).toInt() }
        if (inferred >= 2 && inferred * inferred * inferred == count) {
            val table = FloatArray(count * 3) { triplets[it] }
            return CubeLut3D(
                title = title,
                size = inferred,
                domainMin = domainMin,
                domainMax = domainMax,
                tableRgb = table
            )
        }

        throw IllegalArgumentException("Unable to parse valid .cube LUT from input (triplets=$count)")
    }

    /**
     * Bakes ONLY [PhotoPrimaryAdjustments] (never RAW tab settings or Effects tab plugins!)
     * into a 33-point (33x33x33) `.cube` string.
     *
     * Photoページのプライマリ調整 ([PhotoPrimaryAdjustments]) のみを Node 1 に同期し、
     * RAW現像設定や空間エフェクトを含まない純粋な33点 (`33x33x33`) `.cube` 文字列としてベイク出力します。
     */
    fun generate33PointCubeFromPhotoPrimaries(
        adjustments: PhotoPrimaryAdjustments,
        title: String = "ResolvePhotoGrade"
    ): String {
        val node1 = ColorGradingEngine.syncPhotoAdjustmentsToNode1(
            adjustments = adjustments,
            baseNode = ColorNode(id = "node_01", nodeNumber = 1)
        )
        val singleNodeGraph = ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(node1))
        return generateCubeFromNodeGraph(
            graph = singleNodeGraph,
            size = 33,
            title = title
        )
    }

    /**
     * Generates a `.cube` 3D LUT baking all deterministic color transforms of [graph]
     * (excluding spatial PowerWindows, Blur/Sharpen, Node Sizing, and spatial effects).
     *
     * [graph] 内の決定論的な色変換（空間PowerWindow・ブラー/シャープ・ノードサイジング・空間FXを除く）を
     * 32bit浮動小数点のまま評価し、`.cube` 3D LUT テキストを生成します。
     */
    fun generateCubeFromNodeGraph(
        graph: ColorNodeGraph,
        size: Int = 33,
        title: String = "ResolveGrade",
        customLuts: Map<String, CubeLut3D> = emptyMap(),
        sharedNodes: Map<String, ColorNode> = emptyMap(),
        timelineColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
        timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
        lut3dInterpolation: String = "Tetrahedral"
    ): String {
        val lutSize = size.coerceIn(2, 65)
        val totalVertices = lutSize * lutSize * lutSize
        val rArr = FloatArray(totalVertices)
        val gArr = FloatArray(totalVertices)
        val bArr = FloatArray(totalVertices)

        val denom = (lutSize - 1).toFloat()
        var idx = 0
        for (bi in 0 until lutSize) {
            val b = bi / denom
            for (gi in 0 until lutSize) {
                val g = gi / denom
                for (ri in 0 until lutSize) {
                    val r = ri / denom
                    rArr[idx] = r
                    gArr[idx] = g
                    bArr[idx] = b
                    idx++
                }
            }
        }

        val graded = ColorGradingEngine.evaluateGraphColorOnlyFloat(
            inR = rArr,
            inG = gArr,
            inB = bArr,
            graph = graph,
            customLuts = customLuts,
            sharedNodes = sharedNodes,
            timelineColorSpace = timelineColorSpace,
            timelineGamma = timelineGamma,
            lut3dInterpolation = lut3dInterpolation
        )

        return formatCubeFromPlanes(graded[0], graded[1], graded[2], lutSize, title)
    }

    /**
     * Generates a 33-point or 65-point `.cube` 3D LUT baking the full multi-level Color Page stack
     * (`Group Pre-Clip -> Effective Clip Graph -> Group Post-Clip -> Timeline Graph`, plus clip Input LUT
     * and RCM transforms when active) directly in 32-bit IEEE float across the `size^3` lattice.
     *
     * カラーページの全マルチレベル・グレードスタック（入力LUT → RCM入力変換 → グループPre-Clip →
     * 有効クリップグラフ → グループPost-Clip → タイムライングラフ → RCM出力変換 ODT）を `size^3` 格子上で
     * 32bit IEEE 浮動小数点精度のまま一括ベイクし、33点または65点の `.cube` 3D LUT を生成します。
     */
    fun generateCubeFromMultiLevelPipeline(
        project: ResolveProject,
        timeline: TimelineModel?,
        clip: TimelineClip,
        mediaItem: MediaPoolItem?,
        customLuts: Map<String, CubeLut3D> = emptyMap(),
        size: Int = 33,
        title: String = "ResolveGrade"
    ): String {
        val lutSize = size.coerceIn(2, 65)
        val totalVertices = lutSize * lutSize * lutSize
        var curR = FloatArray(totalVertices)
        var curG = FloatArray(totalVertices)
        var curB = FloatArray(totalVertices)

        val denom = (lutSize - 1).toFloat()
        var idx = 0
        for (bi in 0 until lutSize) {
            val b = bi / denom
            for (gi in 0 until lutSize) {
                val g = gi / denom
                for (ri in 0 until lutSize) {
                    val r = ri / denom
                    curR[idx] = r
                    curG[idx] = g
                    curB[idx] = b
                    idx++
                }
            }
        }

        val settings = project.settings
        val lutInterp = settings.lut3dInterpolation
        val useTrilinear = lutInterp.equals("Trilinear", ignoreCase = true)
        val isColorManaged = settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB
        val bypassRcm = clip.bypassColorManagement || (mediaItem?.bypassColorManagement ?: false)
        val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(settings)
        val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(settings)
        val effTimeline = timeline ?: project.activeTimeline
        val playhead = effTimeline?.playheadFrame ?: clip.recordStartFrame
        val localClipFrame = (playhead - clip.recordStartFrame).coerceAtLeast(0L)

        // Optional Clip Attributes Input 3D LUT
        val inLutKey = mediaItem?.inputLutName?.trim().orEmpty()
        if (inLutKey.isNotEmpty() && !inLutKey.equals("None", ignoreCase = true) && !inLutKey.equals("No LUT", ignoreCase = true)) {
            val inLut = customLuts[inLutKey]
                ?: BuiltInLuts.find(inLutKey)
                ?: customLuts.entries.firstOrNull { it.key.equals(inLutKey, ignoreCase = true) }?.value
            if (inLut != null) {
                val tmp = FloatArray(3)
                for (i in 0 until totalVertices) {
                    if (useTrilinear) {
                        val s = inLut.sampleTrilinear(curR[i], curG[i], curB[i])
                        curR[i] = s[0]; curG[i] = s[1]; curB[i] = s[2]
                    } else {
                        inLut.sampleTetrahedralInto(curR[i], curG[i], curB[i], tmp)
                        curR[i] = tmp[0]; curG[i] = tmp[1]; curB[i] = tmp[2]
                    }
                }
            }
        }

        // RCM Input -> Timeline Working Space
        if (isColorManaged && !bypassRcm) {
            val inSpace = mediaItem?.inputColorSpace ?: ResolveColorSpace.REC_709
            val inGamma = mediaItem?.inputGamma ?: ResolveGammaCurve.GAMMA_2_4
            if (inSpace != tlSpace || inGamma != tlGamma) {
                val tmp = FloatArray(3)
                for (i in 0 until totalVertices) {
                    tmp[0] = curR[i]; tmp[1] = curG[i]; tmp[2] = curB[i]
                    ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                        rgb = tmp,
                        inSpace = inSpace,
                        inGamma = inGamma,
                        outSpace = tlSpace,
                        outGamma = tlGamma
                    )
                    curR[i] = tmp[0]; curG[i] = tmp[1]; curB[i] = tmp[2]
                }
            }
        }

        val group = clip.colorGroupId?.let { gid -> project.colorGroups.firstOrNull { it.id == gid } }
        val (effectiveClipGraph, _) = ColorGradingEngine.resolveEffectiveClipGrade(clip, mediaItem, localClipFrame)

        // 1. Group Pre-Clip
        if (group != null && ColorGradingEngine.hasActiveModifications(group.preClipGraph)) {
            val planes = ColorGradingEngine.evaluateGraphColorOnlyFloat(
                inR = curR, inG = curG, inB = curB,
                graph = group.preClipGraph,
                customLuts = customLuts,
                sharedNodes = project.sharedNodes,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                lut3dInterpolation = lutInterp
            )
            curR = planes[0]; curG = planes[1]; curB = planes[2]
        }

        // 2. Effective Clip Graph
        if (ColorGradingEngine.hasActiveModifications(effectiveClipGraph)) {
            val planes = ColorGradingEngine.evaluateGraphColorOnlyFloat(
                inR = curR, inG = curG, inB = curB,
                graph = effectiveClipGraph,
                customLuts = customLuts,
                sharedNodes = project.sharedNodes,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                lut3dInterpolation = lutInterp
            )
            curR = planes[0]; curG = planes[1]; curB = planes[2]
        }

        // 3. Group Post-Clip
        if (group != null && ColorGradingEngine.hasActiveModifications(group.postClipGraph)) {
            val planes = ColorGradingEngine.evaluateGraphColorOnlyFloat(
                inR = curR, inG = curG, inB = curB,
                graph = group.postClipGraph,
                customLuts = customLuts,
                sharedNodes = project.sharedNodes,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                lut3dInterpolation = lutInterp
            )
            curR = planes[0]; curG = planes[1]; curB = planes[2]
        }

        // 4. Timeline Node Graph
        if (effTimeline != null && ColorGradingEngine.hasActiveModifications(effTimeline.timelineNodeGraph)) {
            val planes = ColorGradingEngine.evaluateGraphColorOnlyFloat(
                inR = curR, inG = curG, inB = curB,
                graph = effTimeline.timelineNodeGraph,
                customLuts = customLuts,
                sharedNodes = project.sharedNodes,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                lut3dInterpolation = lutInterp
            )
            curR = planes[0]; curG = planes[1]; curB = planes[2]
        }

        // RCM Timeline -> Output Transform
        if (isColorManaged && !bypassRcm) {
            val outSpace = ColorScienceEngine.resolveProjectOutputColorSpace(settings)
            val outGamma = ColorScienceEngine.resolveProjectOutputGamma(settings)
            if (tlSpace != outSpace || tlGamma != outGamma) {
                val (maxInNits, maxOutNits) = ColorScienceEngine.resolveRcmOdtNits(settings, tlGamma, outGamma)
                val tmp = FloatArray(3)
                for (i in 0 until totalVertices) {
                    tmp[0] = curR[i]; tmp[1] = curG[i]; tmp[2] = curB[i]
                    ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                        rgb = tmp,
                        inSpace = tlSpace,
                        inGamma = tlGamma,
                        outSpace = outSpace,
                        outGamma = outGamma,
                        toneMapping = ToneMappingMethod.DAVINCI,
                        maxInputNits = maxInNits,
                        maxOutputNits = maxOutNits,
                        gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
                    )
                    curR[i] = tmp[0]; curG[i] = tmp[1]; curB[i] = tmp[2]
                }
            }
        }

        return formatCubeFromPlanes(curR, curG, curB, lutSize, title)
    }

    private fun formatCubeFromPlanes(
        outR: FloatArray,
        outG: FloatArray,
        outB: FloatArray,
        lutSize: Int,
        title: String
    ): String {
        val totalVertices = lutSize * lutSize * lutSize
        val sanitizedTitle = title.replace('"', '\'').trim().ifEmpty { "ResolveGrade" }
        val sb = StringBuilder(totalVertices * 30 + 256)
        sb.append("# Created by BookCut Studio 1.0.0\n")
        sb.append("TITLE \"").append(sanitizedTitle).append("\"\n")
        sb.append("LUT_3D_SIZE ").append(lutSize).append('\n')
        sb.append("DOMAIN_MIN 0.0 0.0 0.0\n")
        sb.append("DOMAIN_MAX 1.0 1.0 1.0\n")

        for (i in 0 until totalVertices) {
            val cr = outR[i].coerceIn(0f, 1f)
            val cg = outG[i].coerceIn(0f, 1f)
            val cb = outB[i].coerceIn(0f, 1f)
            sb.append(String.format(Locale.US, "%.6f %.6f %.6f\n", cr, cg, cb))
        }
        return sb.toString()
    }

    private fun sample1DChannel(table1D: FloatArray, size1D: Int, t: Float, ch: Int): Float {
        val scaled = t.coerceIn(0f, 1f) * (size1D - 1)
        val i0 = scaled.toInt().coerceIn(0, size1D - 1)
        val i1 = (i0 + 1).coerceAtMost(size1D - 1)
        val frac = scaled - i0
        return table1D[i0 * 3 + ch] * (1f - frac) + table1D[i1 * 3 + ch] * frac
    }

    private fun splitWhitespace(s: String): List<String> {
        val result = ArrayList<String>(4)
        var start = -1
        for (i in s.indices) {
            val ws = s[i].isWhitespace()
            if (!ws && start < 0) {
                start = i
            } else if (ws && start >= 0) {
                result.add(s.substring(start, i))
                start = -1
            }
        }
        if (start >= 0) {
            result.add(s.substring(start))
        }
        return result
    }
}
