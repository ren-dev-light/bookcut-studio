package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.model.ResolveColorSpace
import io.github.bookcut.studio.core.model.ResolveGammaCurve
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Video Scopes Telemetry & Colorimetric Binning Engine for BookCut Studio (`engine/color`).
 *
 * Computes broadcast-grade real-time scope distributions from viewer frames in a single cache-friendly pass:
 * Histogram (`0..1023` 10-bit code graticule), RGB Parade, Luma/YRGB Waveform, ITU-R BT.709 `Cb/Cr` Vectorscope
 * (`123°` Skin Tone I-line), CIE 1931 `xy` Chromaticity, and CIE 1976 `u'v'` UCS Chromaticity.
 *
 * BookCut Studio リアルタイム・ビデオスコープ解析および測色ビニングエンジン (`engine/color`)。
 * ビューアフレームから1回のキャッシュ効率的な走査で放送基準の各種スコープ分布を算出します：
 * - ヒストグラム (`0..1023` 10bit コード目盛り・スパイク耐性ピーク正規化付き)
 * - RGB パレード & 輝度波形モニター (列ごとの最小/最大エクスカーション包絡線 `Extents` 対応)
 * - ITU-R BT.709 `Cb/Cr` ベクトルスコープ (無彩色中心・`123°` スキントーン I ライン対応)
 * - CIE 1931 `xy` 色度図および CIE 1976 `u'v'` 均等色度図 (標準観測者スペクトル軌跡・色域三角形対応)
 */

/**
 * Exact normalized coordinates of a hovered/sampled Viewer pixel across all Video Scopes
 * (`Display Qualifier Focus` target rings).
 *
 * ビューア上でホバーまたはサンプリングされたピクセルの全ビデオスコープ座標系における正規化フォーカス座標
 * (`Display Qualifier Focus` ターゲットリング表示用)。
 */
data class ScopePixelFocus(
    val r01: Float,
    val g01: Float,
    val b01: Float,
    val luma01: Float,
    val normX: Float,
    val vecCb: Float,      // [-0.5 .. +0.5] Rec.709 Cb
    val vecCr: Float,      // [-0.5 .. +0.5] Rec.709 Cr
    val cieX: Float,       // CIE 1931 x
    val cieY: Float,       // CIE 1931 y
    val cieUPrime: Float,  // CIE 1976 u'
    val cieVPrime: Float   // CIE 1976 v'
)

/**
 * Real-time broadcast scope telemetry container for BookCut Studio Video Scopes:
 * - Histogram (`Y, R, G, B` over `0..1023` 10-bit code graticule)
 * - RGB Parade (`0..1023` side-by-side spatial waveform columns + min/max `Extents` envelopes)
 * - Luma/YRGB Waveform (`0..1023` full-width spatial trace, optional Colorize + min/max `Extents`)
 * - Rec.709 Cb/Cr Vectorscope (with neutral center at `vectorscopeDim / 2`, Skin Tone I-line, and 2x Zoom)
 * - CIE 1931 xy Chromaticity Scope (`x in [0..0.85], y in [0..0.90]` with spectral horseshoe locus & gamut triangle)
 * - CIE 1976 u'v' UCS Chromaticity Scope (`u' in [0..0.65], v' in [0..0.65]` with spectral locus & gamut triangle)
 *
 * BookCut Studio ビデオスコープ用のリアルタイム計測テレメトリ格納クラス：
 * ヒストグラム、RGBパレード、輝度波形、Rec.709 `Cb/Cr` ベクトルスコープ、CIE 1931 `xy` / CIE 1976 `u'v'` 色度分布、
 * およびセカンダリカーブ背景用の色相・彩度64ビンヒストグラムを保持します。
 */
class ScopeAnalysisResult(
    val histogramR: IntArray,     // size 256 (displayed over 0..1023 10-bit graticule)
    val histogramG: IntArray,     // size 256
    val histogramB: IntArray,     // size 256
    val histogramLuma: IntArray,  // size 256
    val paradeCols: Int,          // e.g. 256
    val paradeBins: Int,          // e.g. 256 (bin 0 = black 0 code, bin 255 = white 1023 code)
    val paradeR: IntArray,        // paradeCols * paradeBins (indexed [bin * paradeCols + col])
    val paradeG: IntArray,
    val paradeB: IntArray,
    val waveformLuma: IntArray,   // paradeCols * paradeBins (indexed [bin * paradeCols + col])
    val vectorscopeDim: Int,      // e.g. 192
    val vectorscopeBins: IntArray,// vectorscopeDim * vectorscopeDim (Cb/Cr distribution, [vy * vectorscopeDim + vx])
    val cieDim: Int = 128,
    val cie1931Bins: IntArray = IntArray(128 * 128), // [cy * cieDim + cx] where cx=x/0.85, cy=y/0.90
    val hueHist: IntArray = IntArray(64),
    val satHist: IntArray = IntArray(64),
    val cie1976Bins: IntArray = IntArray(0),         // [cv * cieDim + cu] where cu=u'/0.65, cv=v'/0.65
    val paradeMinR: IntArray = IntArray(0),          // per-column minimum active bin (or -1 if empty)
    val paradeMaxR: IntArray = IntArray(0),          // per-column maximum active bin (or -1 if empty)
    val paradeMinG: IntArray = IntArray(0),
    val paradeMaxG: IntArray = IntArray(0),
    val paradeMinB: IntArray = IntArray(0),
    val paradeMaxB: IntArray = IntArray(0),
    val waveformMinY: IntArray = IntArray(0),
    val waveformMaxY: IntArray = IntArray(0)
)

/**
 * Stateless broadcast video scope analyzer and colorimetric projection utility.
 *
 * ステートレスな放送規格ビデオスコープ解析・測色投影エンジン。
 */
object VideoScopesEngine {

    const val DEFAULT_PARADE_COLS = 256
    const val DEFAULT_PARADE_BINS = 256
    const val DEFAULT_VECTORSCOPE_DIM = 192
    const val DEFAULT_CIE_DIM = 160
    const val CIE_MAX_X = 0.85f
    const val CIE_MAX_Y = 0.90f
    const val CIE_MAX_U = 0.65f
    const val CIE_MAX_V = 0.65f
    const val GRATICULE_MAX_10BIT = 1023
    const val SKIN_TONE_I_LINE_ANGLE_DEG = 123f

    /**
     * Authoritative CIE 1931 2-degree standard observer spectral locus `(x, y)` from 380nm -> 700nm
     * (closed along the line of purples back to 380nm) for rendering the CIE Chromaticity horseshoe.
     *
     * CIE 1931 2度標準観測者の単色光スペクトル軌跡 `(x, y)` (380nm〜700nm、純紫線で閉路化)。
     * CIE色度スコープの馬蹄形境界の描画に使用します。
     */
    val SPECTRAL_LOCUS_XY: FloatArray = floatArrayOf(
        0.1741f, 0.0050f, // 380nm
        0.1733f, 0.0048f, // 400nm
        0.1714f, 0.0051f, // 420nm
        0.1644f, 0.0109f, // 440nm
        0.1440f, 0.0297f, // 460nm
        0.1241f, 0.0578f, // 470nm
        0.0913f, 0.1327f, // 480nm
        0.0454f, 0.2950f, // 490nm
        0.0082f, 0.5384f, // 500nm
        0.0139f, 0.7502f, // 510nm
        0.0743f, 0.8338f, // 520nm
        0.1547f, 0.8059f, // 530nm
        0.2296f, 0.7543f, // 540nm
        0.3016f, 0.6923f, // 550nm
        0.3731f, 0.6245f, // 560nm
        0.4441f, 0.5547f, // 570nm
        0.5125f, 0.4866f, // 580nm
        0.5752f, 0.4242f, // 590nm
        0.6270f, 0.3725f, // 600nm
        0.6658f, 0.3340f, // 610nm
        0.6915f, 0.3083f, // 620nm
        0.7079f, 0.2920f, // 630nm
        0.7190f, 0.2809f, // 640nm
        0.7260f, 0.2740f, // 650nm
        0.7334f, 0.2666f, // 680nm
        0.7347f, 0.2653f  // 700nm
    )

    /**
     * CIE 1976 UCS `(u', v')` spectral locus derived directly from [SPECTRAL_LOCUS_XY]:
     * `u' = 4x / (-2x + 12y + 3)`, `v' = 9y / (-2x + 12y + 3)`.
     *
     * [SPECTRAL_LOCUS_XY] から射影変換 `u' = 4x / (-2x + 12y + 3)`, `v' = 9y / (-2x + 12y + 3)` により
     * 導出された CIE 1976 UCS `(u', v')` 均等色度スペクトル軌跡。
     */
    val SPECTRAL_LOCUS_UV: FloatArray = FloatArray(SPECTRAL_LOCUS_XY.size).also { out ->
        var i = 0
        while (i + 1 < SPECTRAL_LOCUS_XY.size) {
            val uv = xyToUvPrime(SPECTRAL_LOCUS_XY[i], SPECTRAL_LOCUS_XY[i + 1])
            out[i] = uv.first
            out[i + 1] = uv.second
            i += 2
        }
    }

    // Precomputed 2.4-gamma EOTF lookup table for zero-pow-overhead CIE XYZ / u'v' conversion per pixel
    // ピクセルごとのべき乗演算を省き高速に CIE XYZ / u'v' へ変換するための事前計算済み Gamma 2.4 EOTF テーブル
    private val GAMMA24_LUT = FloatArray(256) { i -> (i / 255f).pow(2.4f) }

    /**
     * Converts CIE 1931 `(x, y)` chromaticity coordinates to CIE 1976 UCS `(u', v')`.
     *
     * CIE 1931 `(x, y)` 色度座標を CIE 1976 UCS `(u', v')` 均等色度座標へ射影変換します。
     */
    fun xyToUvPrime(x: Float, y: Float): Pair<Float, Float> {
        val denom = (-2f * x + 12f * y + 3f).coerceAtLeast(1e-5f)
        return (4f * x / denom).coerceIn(0f, 1f) to (9f * y / denom).coerceIn(0f, 1f)
    }

    /**
     * Maps an 8-bit bin (`0..255`) onto the 10-bit Video Scopes code scale (`0..1023`).
     *
     * 8bit ビン (`0..255`) をビデオスコープの 10bit コード値目盛り (`0..1023`) に丸め変換します。
     */
    fun bin256To10BitCode(bin256: Int): Int =
        ((bin256.coerceIn(0, 255) * GRATICULE_MAX_10BIT) + 127) / 255

    /**
     * Projects a normalized Viewer RGB sample (`0..1`) onto all Video Scope coordinate spaces
     * for live `Display Qualifier Focus` target rings.
     *
     * 正規化されたビューア RGB サンプル (`0..1`) を全スコープ座標空間（輝度、Rec.709 `Cb/Cr`、
     * CIE 1931 `xy`、CIE 1976 `u'v'`）へ投影します。
     */
    fun projectRgbToScopeFocus(
        r01: Float,
        g01: Float,
        b01: Float,
        normX: Float = 0.5f,
        colorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
        gamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4
    ): ScopePixelFocus {
        val r = r01.coerceIn(0f, 1f)
        val g = g01.coerceIn(0f, 1f)
        val b = b01.coerceIn(0f, 1f)
        val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
        val cb = ((b - luma) / 1.8556f).coerceIn(-0.5f, 0.5f)
        val cr = ((r - luma) / 1.5748f).coerceIn(-0.5f, 0.5f)

        val effSpace = if (colorSpace == ResolveColorSpace.USE_TIMELINE) ResolveColorSpace.REC_709 else colorSpace
        val effGamma = if (gamma == ResolveGammaCurve.USE_TIMELINE) ResolveGammaCurve.GAMMA_2_4 else gamma
        val cieX: Float
        val cieY: Float
        val cieZ: Float
        if (effSpace == ResolveColorSpace.REC_709 && effGamma == ResolveGammaCurve.GAMMA_2_4) {
            val rl = r.pow(2.4f)
            val gl = g.pow(2.4f)
            val bl = b.pow(2.4f)
            cieX = 0.4124564f * rl + 0.3575761f * gl + 0.1804375f * bl
            cieY = 0.2126729f * rl + 0.7151522f * gl + 0.0721750f * bl
            cieZ = 0.0193339f * rl + 0.1191920f * gl + 0.9503041f * bl
        } else {
            val rl = ColorScienceEngine.decodeGammaScalar(r, effGamma).coerceAtLeast(0f)
            val gl = ColorScienceEngine.decodeGammaScalar(g, effGamma).coerceAtLeast(0f)
            val bl = ColorScienceEngine.decodeGammaScalar(b, effGamma).coerceAtLeast(0f)
            val mtx = ColorScienceEngine.rgbToXyzMatrix(effSpace)
            cieX = mtx[0] * rl + mtx[1] * gl + mtx[2] * bl
            cieY = mtx[3] * rl + mtx[4] * gl + mtx[5] * bl
            cieZ = mtx[6] * rl + mtx[7] * gl + mtx[8] * bl
        }
        val sumXyz = cieX + cieY + cieZ
        val chX: Float
        val chY: Float
        val uPrime: Float
        val vPrime: Float
        if (sumXyz > 1e-6f) {
            chX = (cieX / sumXyz).coerceIn(0f, CIE_MAX_X)
            chY = (cieY / sumXyz).coerceIn(0f, CIE_MAX_Y)
            val uvDenom = (cieX + 15f * cieY + 3f * cieZ).coerceAtLeast(1e-6f)
            uPrime = (4f * cieX / uvDenom).coerceIn(0f, CIE_MAX_U)
            vPrime = (9f * cieY / uvDenom).coerceIn(0f, CIE_MAX_V)
        } else {
            // D65 neutral white-point fallback for pure 0,0,0 black
            chX = 0.3127f
            chY = 0.3290f
            uPrime = 0.1978f
            vPrime = 0.4683f
        }
        return ScopePixelFocus(
            r01 = r,
            g01 = g,
            b01 = b,
            luma01 = luma,
            normX = normX.coerceIn(0f, 1f),
            vecCb = cb,
            vecCr = cr,
            cieX = chX,
            cieY = chY,
            cieUPrime = uPrime,
            cieVPrime = vPrime
        )
    }

    /**
     * Computes Histogram, RGB Parade, Luma Waveform, Rec.709 Cb/Cr Vectorscope,
     * CIE 1931 xy Chromaticity, AND CIE 1976 u'v' Chromaticity distributions in a single
     * cache-friendly pass over [argbPixels], with optional 3-tap horizontal [lowPassFilter]
     * and min/max excursion [computeExtents] envelopes.
     *
     * [argbPixels] を1パスで走査し、ヒストグラム・RGBパレード・輝度波形・Rec.709 `Cb/Cr` ベクトルスコープ・
     * CIE 1931 `xy` 色度・CIE 1976 `u'v'` 色度の全2次元/1次元ビン分布を一括算出します。
     * 3タップ水平ローパスフィルタ `[0.25, 0.50, 0.25]` ([lowPassFilter]) および列ごとの最小/最大包絡線 ([computeExtents]) に対応。
     */
    fun analyzeFrame(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        lowPassFilter: Boolean = false,
        computeExtents: Boolean = true,
        colorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
        gamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4
    ): ScopeAnalysisResult {
        val pCols = DEFAULT_PARADE_COLS
        val pBins = DEFAULT_PARADE_BINS
        val vDim = DEFAULT_VECTORSCOPE_DIM
        val cDim = DEFAULT_CIE_DIM

        val histR = IntArray(256)
        val histG = IntArray(256)
        val histB = IntArray(256)
        val histLuma = IntArray(256)

        val paradeR = IntArray(pCols * pBins)
        val paradeG = IntArray(pCols * pBins)
        val paradeB = IntArray(pCols * pBins)
        val waveLuma = IntArray(pCols * pBins)
        val vecBins = IntArray(vDim * vDim)
        val cieBins = IntArray(cDim * cDim)
        val cie76Bins = IntArray(cDim * cDim)
        val hueHist = IntArray(64)
        val satHist = IntArray(64)

        val minR = if (computeExtents) IntArray(pCols) { pBins } else IntArray(0)
        val maxR = if (computeExtents) IntArray(pCols) { -1 } else IntArray(0)
        val minG = if (computeExtents) IntArray(pCols) { pBins } else IntArray(0)
        val maxG = if (computeExtents) IntArray(pCols) { -1 } else IntArray(0)
        val minB = if (computeExtents) IntArray(pCols) { pBins } else IntArray(0)
        val maxB = if (computeExtents) IntArray(pCols) { -1 } else IntArray(0)
        val minY = if (computeExtents) IntArray(pCols) { pBins } else IntArray(0)
        val maxY = if (computeExtents) IntArray(pCols) { -1 } else IntArray(0)

        if (width <= 0 || height <= 0 || argbPixels.isEmpty()) {
            if (computeExtents) {
                for (c in 0 until pCols) {
                    minR[c] = -1; minG[c] = -1; minB[c] = -1; minY[c] = -1
                }
            }
            return ScopeAnalysisResult(
                histogramR = histR,
                histogramG = histG,
                histogramB = histB,
                histogramLuma = histLuma,
                paradeCols = pCols,
                paradeBins = pBins,
                paradeR = paradeR,
                paradeG = paradeG,
                paradeB = paradeB,
                waveformLuma = waveLuma,
                vectorscopeDim = vDim,
                vectorscopeBins = vecBins,
                cieDim = cDim,
                cie1931Bins = cieBins,
                hueHist = hueHist,
                satHist = satHist,
                cie1976Bins = cie76Bins,
                paradeMinR = minR,
                paradeMaxR = maxR,
                paradeMinG = minG,
                paradeMaxG = maxG,
                paradeMinB = minB,
                paradeMaxB = maxB,
                waveformMinY = minY,
                waveformMaxY = maxY
            )
        }

        val safeHeight = min(height, argbPixels.size / width)
        val colLookup = IntArray(width) { x -> ((x.toLong() * pCols) / width).toInt().coerceIn(0, pCols - 1) }

        val halfVec = vDim / 2 // exact neutral gray (Cb=0, Cr=0) origin
        val vecScale = (vDim - 4).toFloat()
        val inv255 = 1f / 255f
        val cieScaleX = (cDim - 1) / CIE_MAX_X
        val cieScaleY = (cDim - 1) / CIE_MAX_Y
        val cieScaleU = (cDim - 1) / CIE_MAX_U
        val cieScaleV = (cDim - 1) / CIE_MAX_V

        val stepY = if (width * safeHeight > 524_288) max(1, safeHeight / 540) else 1
        val stepX = if (width * safeHeight > 524_288) max(1, width / 960) else 1
        val applyLpf = lowPassFilter && width >= 3

        val effSpace = if (colorSpace == ResolveColorSpace.USE_TIMELINE) ResolveColorSpace.REC_709 else colorSpace
        val effGamma = if (gamma == ResolveGammaCurve.USE_TIMELINE) ResolveGammaCurve.GAMMA_2_4 else gamma
        val gammaLut = if (effSpace == ResolveColorSpace.REC_709 && effGamma == ResolveGammaCurve.GAMMA_2_4) {
            GAMMA24_LUT
        } else {
            FloatArray(256) { i -> ColorScienceEngine.decodeGammaScalar(i / 255f, effGamma).coerceAtLeast(0f) }
        }
        val xyzMtx = ColorScienceEngine.rgbToXyzMatrix(effSpace)
        val m0 = xyzMtx[0]; val m1 = xyzMtx[1]; val m2 = xyzMtx[2]
        val m3 = xyzMtx[3]; val m4 = xyzMtx[4]; val m5 = xyzMtx[5]
        val m6 = xyzMtx[6]; val m7 = xyzMtx[7]; val m8 = xyzMtx[8]

        var y = 0
        while (y < safeHeight) {
            val rowOffset = y * width
            var x = 0
            while (x < width) {
                val r: Int
                val g: Int
                val b: Int
                if (applyLpf) {
                    // 3-tap [0.25, 0.50, 0.25] horizontal chroma/luma pre-filter
                    val xl = if (x > 0) x - 1 else 0
                    val xr = if (x + 1 < width) x + 1 else width - 1
                    val cL = argbPixels[rowOffset + xl]
                    val cC = argbPixels[rowOffset + x]
                    val cR = argbPixels[rowOffset + xr]
                    r = (((cL ushr 16) and 0xFF) + 2 * ((cC ushr 16) and 0xFF) + ((cR ushr 16) and 0xFF) + 2) ushr 2
                    g = (((cL ushr 8) and 0xFF) + 2 * ((cC ushr 8) and 0xFF) + ((cR ushr 8) and 0xFF) + 2) ushr 2
                    b = ((cL and 0xFF) + 2 * (cC and 0xFF) + (cR and 0xFF) + 2) ushr 2
                } else {
                    val argb = argbPixels[rowOffset + x]
                    r = (argb ushr 16) and 0xFF
                    g = (argb ushr 8) and 0xFF
                    b = argb and 0xFF
                }

                // Exact ITU-R BT.709 integer luma (54 + 183 + 19 == 256 -> preserves neutral v -> v)
                // 厳密な ITU-R BT.709 整数輝度近似 (係数和 54 + 183 + 19 = 256 により無彩色階調 v -> v を完全保持)
                val luma = ((54 * r + 183 * g + 19 * b + 128) ushr 8).coerceIn(0, 255)

                histR[r]++
                histG[g]++
                histB[b]++
                histLuma[luma]++

                val col = colLookup[x]
                val binR = (r * pBins) ushr 8
                val binG = (g * pBins) ushr 8
                val binB = (b * pBins) ushr 8
                val binY = (luma * pBins) ushr 8

                paradeR[binR * pCols + col]++
                paradeG[binG * pCols + col]++
                paradeB[binB * pCols + col]++
                waveLuma[binY * pCols + col]++

                if (computeExtents) {
                    if (binR < minR[col]) minR[col] = binR
                    if (binR > maxR[col]) maxR[col] = binR
                    if (binG < minG[col]) minG[col] = binG
                    if (binG > maxG[col]) maxG[col] = binG
                    if (binB < minB[col]) minB[col] = binB
                    if (binB > maxB[col]) maxB[col] = binB
                    if (binY < minY[col]) minY[col] = binY
                    if (binY > maxY[col]) maxY[col] = binY
                }

                // ITU-R BT.709 Cb / Cr chrominance in [-0.5, +0.5]: Cb = (B - Y) / 1.8556, Cr = (R - Y) / 1.5748
                // ITU-R BT.709 色差信号 Cb / Cr ([-0.5, +0.5] 正規化、北向き +Cr・東向き +Cb のベクトルスコープ極座標へ投影)
                val rf = r * inv255
                val gf = g * inv255
                val bf = b * inv255
                val yf = 0.2126f * rf + 0.7152f * gf + 0.0722f * bf
                val cb = (bf - yf) / 1.8556f
                val cr = (rf - yf) / 1.5748f

                val vx = (halfVec + (cb * vecScale).roundToInt()).coerceIn(0, vDim - 1)
                val vy = (halfVec - (cr * vecScale).roundToInt()).coerceIn(0, vDim - 1)
                vecBins[vy * vDim + vx]++

                // CIE 1931 xy & CIE 1976 u'v' Chromaticity
                val rl = gammaLut[r]
                val gl = gammaLut[g]
                val bl = gammaLut[b]
                val cieX = m0 * rl + m1 * gl + m2 * bl
                val cieY = m3 * rl + m4 * gl + m5 * bl
                val cieZ = m6 * rl + m7 * gl + m8 * bl
                val sumXyz = cieX + cieY + cieZ
                if (sumXyz > 1e-5f) {
                    val chX = cieX / sumXyz
                    val chY = cieY / sumXyz
                    val cxIdx = (chX * cieScaleX).roundToInt().coerceIn(0, cDim - 1)
                    val cyIdx = (chY * cieScaleY).roundToInt().coerceIn(0, cDim - 1)
                    cieBins[cyIdx * cDim + cxIdx]++

                    val uvDenom = cieX + 15f * cieY + 3f * cieZ
                    if (uvDenom > 1e-5f) {
                        val uPrime = (4f * cieX) / uvDenom
                        val vPrime = (9f * cieY) / uvDenom
                        val cuIdx = (uPrime * cieScaleU).roundToInt().coerceIn(0, cDim - 1)
                        val cvIdx = (vPrime * cieScaleV).roundToInt().coerceIn(0, cDim - 1)
                        cie76Bins[cvIdx * cDim + cuIdx]++
                    }
                }

                // Hue & Saturation 64-bin histograms for Secondary Curves
                val maxC = maxOf(r, g, b)
                val minC = minOf(r, g, b)
                val deltaC = maxC - minC
                val satBin = if (maxC <= 0) 0 else ((deltaC * 63) / maxC).coerceIn(0, 63)
                satHist[satBin]++
                if (deltaC >= 6) {
                    var h6 = when (maxC) {
                        r -> ((g - b).toFloat() / deltaC) % 6f
                        g -> ((b - r).toFloat() / deltaC) + 2f
                        else -> ((r - g).toFloat() / deltaC) + 4f
                    }
                    if (h6 < 0f) h6 += 6f
                    val hBin = ((h6 / 6f) * 64f).toInt().coerceIn(0, 63)
                    hueHist[hBin]++
                }
                x += stepX
            }
            y += stepY
        }

        if (computeExtents) {
            for (c in 0 until pCols) {
                if (maxR[c] < 0) minR[c] = -1
                if (maxG[c] < 0) minG[c] = -1
                if (maxB[c] < 0) minB[c] = -1
                if (maxY[c] < 0) minY[c] = -1
            }
        }

        return ScopeAnalysisResult(
            histogramR = histR,
            histogramG = histG,
            histogramB = histB,
            histogramLuma = histLuma,
            paradeCols = pCols,
            paradeBins = pBins,
            paradeR = paradeR,
            paradeG = paradeG,
            paradeB = paradeB,
            waveformLuma = waveLuma,
            vectorscopeDim = vDim,
            vectorscopeBins = vecBins,
            cieDim = cDim,
            cie1931Bins = cieBins,
            hueHist = hueHist,
            satHist = satHist,
            cie1976Bins = cie76Bins,
            paradeMinR = minR,
            paradeMaxR = maxR,
            paradeMinG = minG,
            paradeMaxG = maxG,
            paradeMinB = minB,
            paradeMaxB = maxB,
            waveformMinY = minY,
            waveformMaxY = maxY
        )
    }

    /**
     * Lightweight pre-curve Input Histogram pass (Custom & HSL Curves display
     * the input histogram of the node by default so the curve maps input X -> output Y cleanly).
     *
     * カスタムYRGBカーブおよびHSLセカンダリカーブの背景表示用に、ノード入力段のYRGB/色相/彩度ヒストグラムのみを
     * 高速算出する軽量パス（入力 X -> 出力 Y のトーンマッピング対応を直感的に視認可能にします）。
     */
    fun analyzeHistogramOnly(argbPixels: IntArray, width: Int, height: Int): ScopeAnalysisResult {
        val histR = IntArray(256)
        val histG = IntArray(256)
        val histB = IntArray(256)
        val histLuma = IntArray(256)
        val hueHist = IntArray(64)
        val satHist = IntArray(64)

        if (width > 0 && height > 0 && argbPixels.isNotEmpty()) {
            val safeHeight = min(height, argbPixels.size / width)
            val stepY = if (width * safeHeight > 524_288) max(1, safeHeight / 540) else 1
            val stepX = if (width * safeHeight > 524_288) max(1, width / 960) else 1
            var y = 0
            while (y < safeHeight) {
                val rowOffset = y * width
                var x = 0
                while (x < width) {
                    val argb = argbPixels[rowOffset + x]
                    val r = (argb ushr 16) and 0xFF
                    val g = (argb ushr 8) and 0xFF
                    val b = argb and 0xFF
                    val luma = ((54 * r + 183 * g + 19 * b + 128) ushr 8).coerceIn(0, 255)
                    histR[r]++
                    histG[g]++
                    histB[b]++
                    histLuma[luma]++

                    val maxC = maxOf(r, g, b)
                    val minC = minOf(r, g, b)
                    val deltaC = maxC - minC
                    val satBin = if (maxC <= 0) 0 else ((deltaC * 63) / maxC).coerceIn(0, 63)
                    satHist[satBin]++
                    if (deltaC >= 6) {
                        var h6 = when (maxC) {
                            r -> ((g - b).toFloat() / deltaC) % 6f
                            g -> ((b - r).toFloat() / deltaC) + 2f
                            else -> ((r - g).toFloat() / deltaC) + 4f
                        }
                        if (h6 < 0f) h6 += 6f
                        val hBin = ((h6 / 6f) * 64f).toInt().coerceIn(0, 63)
                        hueHist[hBin]++
                    }
                    x += stepX
                }
                y += stepY
            }
        }

        return ScopeAnalysisResult(
            histogramR = histR,
            histogramG = histG,
            histogramB = histB,
            histogramLuma = histLuma,
            paradeCols = 1,
            paradeBins = 1,
            paradeR = IntArray(0),
            paradeG = IntArray(0),
            paradeB = IntArray(0),
            waveformLuma = IntArray(0),
            vectorscopeDim = 1,
            vectorscopeBins = IntArray(0),
            cieDim = 1,
            cie1931Bins = IntArray(0),
            hueHist = hueHist,
            satHist = satHist
        )
    }

    /**
     * Computes a spike-resistant vertical normalization reference for YRGB Histograms
     * (`Curves - Custom` and `Scopes - Histogram`):
     * isolated digital clipping spikes at `0` / `255` or flat graphic overlays clip cleanly at `1.0`
     * without crushing continuous tonal distributions to the floor.
     *
     * YRGBヒストグラム描画用のスパイク耐性垂直正規化リファレンス値を算出します：
     * 黒潰れ (`0`) や白飛び (`255`) の単一ビンスパイクを除外した内部階調 (`1..254`) の94パーセンタイル値と平均値を用い、
     * 連続的な階調分布が潰れるのを防ぎます。
     */
    fun computeHistogramReferencePeak(
        histR: IntArray,
        histG: IntArray,
        histB: IntArray,
        histLuma: IntArray? = null
    ): Float {
        val interior = IntArray(254 * 4)
        var count = 0
        var sum = 0L
        var rawMax = 1
        for (i in 0 until 256) {
            val vr = if (i < histR.size) histR[i] else 0
            val vg = if (i < histG.size) histG[i] else 0
            val vb = if (i < histB.size) histB[i] else 0
            val vy = if (histLuma != null && i < histLuma.size) histLuma[i] else 0
            rawMax = maxOf(rawMax, vr, vg, vb, vy)
            if (i in 1..254) {
                if (vr > 0) { interior[count++] = vr; sum += vr }
                if (vg > 0) { interior[count++] = vg; sum += vg }
                if (vb > 0) { interior[count++] = vb; sum += vb }
                if (vy > 0) { interior[count++] = vy; sum += vy }
            }
        }
        if (count < 12) return rawMax.coerceAtLeast(1).toFloat()
        java.util.Arrays.sort(interior, 0, count)
        val p94 = interior[((count - 1) * 94) / 100].toFloat()
        val mean = (sum.toDouble() / count.toDouble()).toFloat()
        return max(p94 * 1.35f, mean * 3.0f).coerceAtLeast(1f)
    }
}
