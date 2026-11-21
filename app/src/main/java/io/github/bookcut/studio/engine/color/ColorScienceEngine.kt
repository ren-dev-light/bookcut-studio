package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.model.ColorScienceMode
import io.github.bookcut.studio.core.model.ColorSpaceTransformSpec
import io.github.bookcut.studio.core.model.GamutMappingMethod
import io.github.bookcut.studio.core.model.ProjectSettings
import io.github.bookcut.studio.core.model.ResolveColorSpace
import io.github.bookcut.studio.core.model.ResolveGammaCurve
import io.github.bookcut.studio.core.model.ToneMappingMethod
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign

/**
 * Reference 32-bit IEEE float Color Science Engine for BookCut Studio (`engine/color`).
 *
 * Implements:
 * 1. Exact OETF / Inverse-OETF transfer functions (`Studio Intermediate`, `ACEScct`, `ACEScc`,
 *    `S-Log3`, `LogC3`, `LogC4`, `Cinema Film Gen 5`, `Cineon Film Log`,
 *    `ST.2084 PQ`, `Rec.2100 HLG`, `Rec.709 Scene`, `sRGB`, `Gamma 2.2/2.4/2.6`, `Linear`).
 * 2. Exact 3x3 RGB <-> CIE 1931 XYZ (D65 / D60) gamut matrices (`Studio Wide Gamut`, `Rec.709`,
 *    `Rec.2020`, `P3-D65`, `ACES AP0` & `ACES AP1` Bradford-adapted to D65,
 *    `S-Gamut3.Cine`, `AWG3 & AWG4`, `Cinema Wide Gamut Gen 4/5`).
 * 3. Per-node non-RGB analytical color spaces (`HSV`, `YUV`, `CIE L*a*b*`).
 * 4. Studio FX Color Space Transform (`CST`) with Luminance Tone Mapping and
 *    Saturation Compression Gamut Mapping.
 * 5. CIE 1931 `xy` chromaticity coordinates and gamut primary vertices for Video Scopes.
 *
 * BookCut Studio リファレンス 32bit IEEE 浮動小数点カラーサイエンス・エンジン (`engine/color`)。
 * 1. 厳密な OETF / 逆OETF (EOTF) 伝達関数（`Studio Intermediate`、`ACEScct`、`ACEScc`、`S-Log3`、
 *    `LogC3`、`LogC4`、`Cinema Film Gen 5`、`Cineon Film Log`、`ST.2084 PQ`、`Rec.2100 HLG`、
 *    `Rec.709 Scene`、`sRGB`、`Gamma 2.2/2.4/2.6`、`Linear`）の相互変換。
 * 2. 厳密な 3x3 RGB <-> CIE 1931 XYZ (D65 / D60) 原色変換行列および Bradford 錐体応答色順応変換 (CAT)。
 * 3. ノード単位の解析的非RGB作業色空間（`HSV`、`YUV`、`CIE L*a*b*`）。
 * 4. 輝度トーンマッピング（エルミート/双曲線ロールオフ）および彩度圧縮ガマットマッピングを備えた CST パイプライン。
 * 5. ビデオスコープ用の CIE 1931 `xy` 色度座標および色域プライマリ三角形頂点定義。
 */
object ColorScienceEngine {

    // Studio Intermediate log transfer constants
    private const val DI_A = 0.0075f
    private const val DI_B = 7.0f
    private const val DI_C = 0.07329248f
    private const val DI_M = 10.44426855f
    private const val DI_LIN_CUT = 0.00262409f
    private const val DI_LOG_CUT = 0.02740668f

    // Camera IDT Film Gen 5 log constants
    private const val BMD5_A = 0.08692876f
    private const val BMD5_B = 0.0054940724f
    private const val BMD5_C = 0.5300133f
    private const val BMD5_D = 8.283606f
    private const val BMD5_E = 0.09246575f
    private const val BMD5_LIN_CUT = 0.005f
    private const val BMD5_LOG_CUT = BMD5_D * BMD5_LIN_CUT + BMD5_E

    // ACEScct constants (Academy S-2016-001)
    private const val ACESCCT_X_BRK = 0.0078125f
    private const val ACESCCT_Y_BRK = 0.15525114f
    private const val ACESCCT_A = 10.540237f
    private const val ACESCCT_B = 0.07290553f

    // ARRI LogC3 EI 800 constants
    private const val LOGC3_CUT = 0.010591f
    private const val LOGC3_A = 5.555556f
    private const val LOGC3_B = 0.052272f
    private const val LOGC3_C = 0.247190f
    private const val LOGC3_D = 0.385537f
    private const val LOGC3_E = 5.367655f
    private const val LOGC3_F = 0.092809f
    private const val LOGC3_ENC_CUT = LOGC3_E * LOGC3_CUT + LOGC3_F

    // ARRI LogC4 constants (ALEXA 35)
    private const val LOGC4_A = 2231.8264f
    private const val LOGC4_B = 0.90713584f
    private const val LOGC4_C = 0.092864126f
    private const val LOGC4_S = 0.11359721f
    private const val LOGC4_T = -0.018056996f

    // SMPTE ST 2084 PQ constants
    private const val PQ_M1 = 2610f / 16384f
    private const val PQ_M2 = 2523f / 32f
    private const val PQ_C1 = 3424f / 4096f
    private const val PQ_C2 = 2413f / 128f
    private const val PQ_C3 = 2392f / 128f

    // Rec.2100 HLG constants
    private const val HLG_A = 0.17883277f
    private const val HLG_B = 0.28466892f
    private const val HLG_C = 0.5599107f

    // D65 & ACES D60 Reference Whites in CIE 1931 XYZ
    private const val D65_X = 0.95047f
    private const val D65_Y = 1.00000f
    private const val D65_Z = 1.08883f

    private const val D60_X = 0.95264607f
    private const val D60_Y = 1.00000000f
    private const val D60_Z = 1.00882518f

    // =========================================================================
    // 3x3 PRIMARIES <-> CIE 1931 XYZ (D65 / D60) MATRICES (Row-Major 9 floats)
    // 3x3 色域プライマリ <-> CIE 1931 XYZ (D65 / D60) 変換行列（行優先 9要素）および Bradford 色順応
    // =========================================================================

    private val MAT_IDENTITY = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    )

    // Bradford Cone Response Matrix (Chromatic Adaptation)
    private val MAT_BRADFORD = floatArrayOf(
        0.8951000f, 0.2664000f, -0.1614000f,
        -0.7502000f, 1.7135000f, 0.0367000f,
        0.0389000f, -0.0685000f, 1.0296000f
    )
    private val MAT_INV_BRADFORD = invert3x3(MAT_BRADFORD)

    val MAT_BRADFORD_D60_TO_D65: FloatArray = buildBradfordAdaptationMatrix(
        srcX = D60_X, srcY = D60_Y, srcZ = D60_Z,
        dstX = D65_X, dstY = D65_Y, dstZ = D65_Z
    )
    val MAT_BRADFORD_D65_TO_D60: FloatArray = buildBradfordAdaptationMatrix(
        srcX = D65_X, srcY = D65_Y, srcZ = D65_Z,
        dstX = D60_X, dstY = D60_Y, dstZ = D60_Z
    )

    // ITU-R BT.709 / sRGB (D65)
    private val MAT_REC709_TO_XYZ = floatArrayOf(
        0.4124564f, 0.3575761f, 0.1804375f,
        0.2126729f, 0.7151522f, 0.0721750f,
        0.0193339f, 0.1191920f, 0.9503041f
    )
    private val MAT_XYZ_TO_REC709 = floatArrayOf(
        3.2404542f, -1.5371385f, -0.4985314f,
        -0.9692660f, 1.8760108f, 0.0415560f,
        0.0556434f, -0.2040259f, 1.0572252f
    )

    // ITU-R BT.2020 (D65)
    private val MAT_REC2020_TO_XYZ = floatArrayOf(
        0.6369580f, 0.1446169f, 0.1688810f,
        0.2627002f, 0.6779981f, 0.0593017f,
        0.0000000f, 0.0280727f, 1.0609851f
    )
    private val MAT_XYZ_TO_REC2020 = floatArrayOf(
        1.7166512f, -0.3556708f, -0.2533663f,
        -0.6666844f, 1.6164812f, 0.0157685f,
        0.0176399f, -0.0427706f, 0.9421031f
    )

    // Display P3 / P3-D65
    private val MAT_P3D65_TO_XYZ = floatArrayOf(
        0.4865709f, 0.2656677f, 0.1982173f,
        0.2289746f, 0.6917385f, 0.0792869f,
        0.0000000f, 0.0451134f, 1.0439444f
    )
    private val MAT_XYZ_TO_P3D65 = floatArrayOf(
        2.4934969f, -0.9313836f, -0.4027108f,
        -0.8294890f, 1.7626641f, 0.0236247f,
        0.0358458f, -0.0761724f, 0.9568845f
    )

    // Studio Wide Gamut (D65)
    private val MAT_DWG_TO_XYZ = floatArrayOf(
        0.70062239f, 0.14877482f, 0.10105872f,
        0.27411851f, 0.87363190f, -0.14775041f,
        -0.09896291f, -0.13789533f, 1.32591599f
    )
    private val MAT_XYZ_TO_DWG = floatArrayOf(
        1.51667204f, -0.28147805f, -0.14696363f,
        -0.46491710f, 1.25142378f, 0.17488461f,
        0.06484905f, 0.10913934f, 0.76141462f
    )

    // ACES AP0 (SMPTE ST 2065-1 native D60 XYZ & Bradford-adapted D65 XYZ)
    private val MAT_AP0_D60_TO_XYZ = floatArrayOf(
        0.95255240f, 0.00000000f, 0.00009368f,
        0.34396645f, 0.72816610f, -0.07213255f,
        0.00000000f, 0.00000000f, 1.00882518f
    )
    private val MAT_XYZ_TO_AP0_D60 = invert3x3(MAT_AP0_D60_TO_XYZ)
    private val MAT_AP0_TO_XYZ = mulMat3x3(MAT_BRADFORD_D60_TO_D65, MAT_AP0_D60_TO_XYZ)
    private val MAT_XYZ_TO_AP0 = invert3x3(MAT_AP0_TO_XYZ)

    // ACEScg / ACEScct AP1 (Academy S-2014-004 native D60 XYZ & Bradford-adapted D65 XYZ)
    private val MAT_AP1_D60_TO_XYZ = floatArrayOf(
        0.66245418f, 0.13400421f, 0.15618769f,
        0.27222872f, 0.67408177f, 0.05368952f,
        -0.00557465f, 0.00406073f, 1.01033910f
    )
    private val MAT_XYZ_TO_AP1_D60 = invert3x3(MAT_AP1_D60_TO_XYZ)
    private val MAT_AP1_TO_XYZ = mulMat3x3(MAT_BRADFORD_D60_TO_D65, MAT_AP1_D60_TO_XYZ)
    private val MAT_XYZ_TO_AP1 = invert3x3(MAT_AP1_TO_XYZ)

    // Camera IDT: S-Gamut3.Cine (D65)
    private val MAT_SGAMUT3CINE_TO_XYZ = floatArrayOf(
        0.5990839f, 0.2489255f, 0.1024465f,
        0.2150758f, 0.8850685f, -0.1001443f,
        -0.0320658f, -0.0276584f, 1.1487820f
    )
    private val MAT_XYZ_TO_SGAMUT3CINE = invert3x3(MAT_SGAMUT3CINE_TO_XYZ)

    // Camera IDT: AWG3 (D65)
    private val MAT_AWG3_TO_XYZ = floatArrayOf(
        0.638008f, 0.214704f, 0.097744f,
        0.291954f, 0.823841f, -0.115795f,
        0.002798f, -0.067034f, 1.153294f
    )
    private val MAT_XYZ_TO_AWG3 = invert3x3(MAT_AWG3_TO_XYZ)

    // Camera IDT: AWG4 (D65)
    private val MAT_AWG4_TO_XYZ = floatArrayOf(
        0.7048583f, 0.1297603f, 0.1158373f,
        0.2545242f, 0.7814777f, -0.0360019f,
        0.0000000f, 0.0000000f, 1.0890578f
    )
    private val MAT_XYZ_TO_AWG4 = invert3x3(MAT_AWG4_TO_XYZ)

    // Camera IDT: WG Gen 4/5 (D65)
    private val MAT_BMD_GEN5_TO_XYZ = floatArrayOf(
        0.606530f, 0.220408f, 0.123518f,
        0.267989f, 0.832731f, -0.100720f,
        -0.029442f, -0.086611f, 1.205111f
    )
    private val MAT_XYZ_TO_BMD_GEN5 = invert3x3(MAT_BMD_GEN5_TO_XYZ)

    // =========================================================================
    // TRANSFER FUNCTIONS: SCENE LINEAR <-> ENCODED GAMMA / LOG
    // 伝達関数 (OETF / EOTF): シーンリニア光量 <-> エンコード済みガンマ / Log 信号
    // =========================================================================

    /**
     * Encodes a scene-linear light scalar (`1.0` = SDR 100-nit reference white, `0.18` = 18% middle gray)
     * into the non-linear [curve] domain (OETF / Inverse-EOTF), preserving negative out-of-gamut excursions
     * on power/piecewise curves via odd-symmetric sign extension.
     *
     * シーンリニア光量スカラー値 (`1.0` = SDR 100 nit 基準白、`0.18` = 18% ミドルグレー) を指定された非線形伝達関数
     * [curve] 領域へエンコード (OETF) します。広色域の負値成分も符号対称拡張により保持します。
     */
    fun encodeGammaScalar(linear: Float, curve: ResolveGammaCurve): Float {
        return when (curve) {
            ResolveGammaCurve.USE_TIMELINE, ResolveGammaCurve.LINEAR -> linear
            ResolveGammaCurve.GAMMA_2_2 -> signedPow(linear, 1f / 2.2f)
            ResolveGammaCurve.GAMMA_2_4 -> signedPow(linear, 1f / 2.4f)
            ResolveGammaCurve.GAMMA_2_6 -> signedPow(linear, 1f / 2.6f)
            ResolveGammaCurve.SRGB -> {
                val s = if (linear < 0f) -1f else 1f
                val a = abs(linear)
                val v = if (a <= 0.0031308f) 12.92f * a else 1.055f * a.pow(1f / 2.4f) - 0.055f
                s * v
            }
            ResolveGammaCurve.REC_709_SCENE -> {
                val s = if (linear < 0f) -1f else 1f
                val a = abs(linear)
                val v = if (a < 0.018f) 4.5f * a else 1.099f * a.pow(0.45f) - 0.099f
                s * v
            }
            ResolveGammaCurve.DAVINCI_INTERMEDIATE -> {
                if (linear > DI_LIN_CUT) {
                    (log2(linear + DI_A) + DI_B) * DI_C
                } else {
                    linear * DI_M
                }
            }
            ResolveGammaCurve.ACES_CCT -> {
                if (linear <= ACESCCT_X_BRK) {
                    ACESCCT_A * linear + ACESCCT_B
                } else {
                    (log2(linear) + 9.72f) / 17.52f
                }
            }
            ResolveGammaCurve.ACES_CC -> {
                when {
                    linear <= 0f -> (log2(2f.pow(-16f)) + 9.72f) / 17.52f
                    linear < 2f.pow(-15f) -> (log2(2f.pow(-16f) + linear * 0.5f) + 9.72f) / 17.52f
                    else -> (log2(linear) + 9.72f) / 17.52f
                }
            }
            ResolveGammaCurve.SONY_SLOG3 -> {
                if (linear >= 0.01125f) {
                    (420f + log10((linear + 0.01f) / 0.19f) * 261.5f) / 1023f
                } else {
                    (linear * (171.21029f - 95f) / 0.01125f + 95f) / 1023f
                }
            }
            ResolveGammaCurve.ARRI_LOGC3 -> {
                if (linear > LOGC3_CUT) {
                    LOGC3_C * log10(LOGC3_A * linear + LOGC3_B) + LOGC3_D
                } else {
                    LOGC3_E * linear + LOGC3_F
                }
            }
            ResolveGammaCurve.ARRI_LOGC4 -> {
                if (linear >= LOGC4_T) {
                    (log2(LOGC4_A * linear + 64f) - 6f) / 14f * LOGC4_B + LOGC4_C
                } else {
                    (linear - LOGC4_T) / LOGC4_S
                }
            }
            ResolveGammaCurve.BMD_FILM_GEN5 -> {
                if (linear < BMD5_LIN_CUT) {
                    BMD5_D * linear + BMD5_E
                } else {
                    BMD5_A * ln(linear + BMD5_B) + BMD5_C
                }
            }
            ResolveGammaCurve.CINEON_FILM_LOG -> {
                val offset = 0.01079775f
                val safeL = max(linear, -offset + 1e-6f)
                (685f + 300f * log10(safeL * (1f - offset) + offset)) / 1023f
            }
            ResolveGammaCurve.ST2084_PQ -> {
                // 1.0 linear = 100 nits SDR reference -> 0.01 of 10,000 nit PQ ceiling
                val y = (max(0f, linear) * 0.01f).coerceAtMost(1f)
                val ym1 = y.pow(PQ_M1)
                ((PQ_C1 + PQ_C2 * ym1) / (1f + PQ_C3 * ym1)).pow(PQ_M2)
            }
            ResolveGammaCurve.HLG -> {
                val e = max(0f, linear)
                if (e <= 1f / 12f) {
                    kotlin.math.sqrt(3f * e)
                } else {
                    HLG_A * ln(12f * e - HLG_B) + HLG_C
                }
            }
        }
    }

    /**
     * Exact analytical inverse of [encodeGammaScalar]: decodes an encoded gamma/log scalar back into
     * scene-linear light (`1.0` = 100 nits for PQ/SDR).
     *
     * [encodeGammaScalar] の厳密な解析的逆関数 (EOTF / 逆OETF)。エンコードされたガンマ/Log信号を
     * シーンリニア光量（PQ/SDR では `1.0` = 100 nits 基準）へデコードします。
     */
    fun decodeGammaScalar(encoded: Float, curve: ResolveGammaCurve): Float {
        return when (curve) {
            ResolveGammaCurve.USE_TIMELINE, ResolveGammaCurve.LINEAR -> encoded
            ResolveGammaCurve.GAMMA_2_2 -> signedPow(encoded, 2.2f)
            ResolveGammaCurve.GAMMA_2_4 -> signedPow(encoded, 2.4f)
            ResolveGammaCurve.GAMMA_2_6 -> signedPow(encoded, 2.6f)
            ResolveGammaCurve.SRGB -> {
                val s = if (encoded < 0f) -1f else 1f
                val a = abs(encoded)
                val v = if (a <= 0.04045f) a / 12.92f else ((a + 0.055f) / 1.055f).pow(2.4f)
                s * v
            }
            ResolveGammaCurve.REC_709_SCENE -> {
                val s = if (encoded < 0f) -1f else 1f
                val a = abs(encoded)
                val v = if (a < 0.081f) a / 4.5f else ((a + 0.099f) / 1.099f).pow(1f / 0.45f)
                s * v
            }
            ResolveGammaCurve.DAVINCI_INTERMEDIATE -> {
                if (encoded > DI_LOG_CUT) {
                    2f.pow((encoded / DI_C) - DI_B) - DI_A
                } else {
                    encoded / DI_M
                }
            }
            ResolveGammaCurve.ACES_CCT -> {
                if (encoded > ACESCCT_Y_BRK) {
                    2f.pow(encoded * 17.52f - 9.72f)
                } else {
                    (encoded - ACESCCT_B) / ACESCCT_A
                }
            }
            ResolveGammaCurve.ACES_CC -> {
                if (encoded < (9.72f - 15f) / 17.52f) {
                    (2f.pow(encoded * 17.52f - 9.72f) - 2f.pow(-16f)) * 2f
                } else {
                    2f.pow(encoded * 17.52f - 9.72f)
                }
            }
            ResolveGammaCurve.SONY_SLOG3 -> {
                val cut = 171.21029f / 1023f
                if (encoded >= cut) {
                    10f.pow((encoded * 1023f - 420f) / 261.5f) * 0.19f - 0.01f
                } else {
                    (encoded * 1023f - 95f) * 0.01125f / (171.21029f - 95f)
                }
            }
            ResolveGammaCurve.ARRI_LOGC3 -> {
                if (encoded > LOGC3_ENC_CUT) {
                    (10f.pow((encoded - LOGC3_D) / LOGC3_C) - LOGC3_B) / LOGC3_A
                } else {
                    (encoded - LOGC3_F) / LOGC3_E
                }
            }
            ResolveGammaCurve.ARRI_LOGC4 -> {
                if (encoded >= 0f) {
                    (2f.pow(14f * ((encoded - LOGC4_C) / LOGC4_B) + 6f) - 64f) / LOGC4_A
                } else {
                    encoded * LOGC4_S + LOGC4_T
                }
            }
            ResolveGammaCurve.BMD_FILM_GEN5 -> {
                if (encoded < BMD5_LOG_CUT) {
                    (encoded - BMD5_E) / BMD5_D
                } else {
                    exp((encoded - BMD5_C) / BMD5_A) - BMD5_B
                }
            }
            ResolveGammaCurve.CINEON_FILM_LOG -> {
                val offset = 0.01079775f
                (10f.pow((encoded * 1023f - 685f) / 300f) - offset) / (1f - offset)
            }
            ResolveGammaCurve.ST2084_PQ -> {
                val v = max(0f, encoded)
                val vp = v.pow(1f / PQ_M2)
                val num = max(0f, vp - PQ_C1)
                val den = max(1e-6f, PQ_C2 - PQ_C3 * vp)
                (num / den).pow(1f / PQ_M1) * 100f
            }
            ResolveGammaCurve.HLG -> {
                val v = max(0f, encoded)
                if (v <= 0.5f) {
                    (v * v) / 3f
                } else {
                    (exp((v - HLG_C) / HLG_A) + HLG_B) / 12f
                }
            }
        }
    }

    private fun signedPow(v: Float, exp: Float): Float {
        if (v == 0f) return 0f
        return sign(v) * abs(v).pow(exp)
    }

    // =========================================================================
    // GAMUT MATRICES & COLOR SPACE TRANSFORMS (CST & RCM)
    // 色域プライマリ行列およびカラースペース変換 (CST / カラーマネジメント RCM)
    // =========================================================================

    /**
     * Returns the D65-adapted 3x3 RGB -> CIE 1931 XYZ matrix for [space] (`ACES AP0` and `ACES AP1`
     * are pre-multiplied by [MAT_BRADFORD_D60_TO_D65]).
     *
     * [space] から D65 基準白色点の CIE 1931 XYZ への 3x3 変換行列を返します（D60 ネイティブの ACES AP0/AP1 は
     * [MAT_BRADFORD_D60_TO_D65] による色順応済み行列を返します）。
     */
    fun primariesToXyzMatrix(space: ResolveColorSpace): FloatArray = when (space) {
        ResolveColorSpace.REC_709, ResolveColorSpace.SRGB, ResolveColorSpace.USE_TIMELINE -> MAT_REC709_TO_XYZ
        ResolveColorSpace.REC_2020 -> MAT_REC2020_TO_XYZ
        ResolveColorSpace.DCI_P3_D65 -> MAT_P3D65_TO_XYZ
        ResolveColorSpace.DAVINCI_WIDE_GAMUT -> MAT_DWG_TO_XYZ
        ResolveColorSpace.ACES_AP0 -> MAT_AP0_TO_XYZ
        ResolveColorSpace.ACES_AP1 -> MAT_AP1_TO_XYZ
        ResolveColorSpace.SONY_SGAMUT3_CINE -> MAT_SGAMUT3CINE_TO_XYZ
        ResolveColorSpace.ARRI_WIDE_GAMUT_3 -> MAT_AWG3_TO_XYZ
        ResolveColorSpace.ARRI_WIDE_GAMUT_4 -> MAT_AWG4_TO_XYZ
        ResolveColorSpace.BMD_WIDE_GAMUT_GEN5 -> MAT_BMD_GEN5_TO_XYZ
        ResolveColorSpace.CIE_XYZ -> MAT_IDENTITY
        ResolveColorSpace.HSV, ResolveColorSpace.YUV, ResolveColorSpace.CIE_LAB -> MAT_REC709_TO_XYZ
    }

    /**
     * Returns the native 3x3 RGB -> CIE 1931 XYZ matrix for [space] (native D60 white point for
     * `ACES_AP0` / `ACES_AP1`, D65 for all D65 spaces), used by CIE 1931 `xy` & CIE 1976 `u'v'` Scopes
     * and Bradford chromatic adaptation in [convertRgbBetweenSpacesInPlace].
     *
     * [space] のネイティブ白色点（ACES AP0/AP1 は D60、その他は D65）に基づく 3x3 RGB -> CIE 1931 XYZ 行列を返します。
     */
    fun rgbToXyzMatrix(space: ResolveColorSpace): FloatArray = when (space) {
        ResolveColorSpace.REC_709, ResolveColorSpace.SRGB, ResolveColorSpace.USE_TIMELINE -> MAT_REC709_TO_XYZ
        ResolveColorSpace.REC_2020 -> MAT_REC2020_TO_XYZ
        ResolveColorSpace.DCI_P3_D65 -> MAT_P3D65_TO_XYZ
        ResolveColorSpace.DAVINCI_WIDE_GAMUT -> MAT_DWG_TO_XYZ
        ResolveColorSpace.ACES_AP0 -> MAT_AP0_D60_TO_XYZ
        ResolveColorSpace.ACES_AP1 -> MAT_AP1_D60_TO_XYZ
        ResolveColorSpace.SONY_SGAMUT3_CINE -> MAT_SGAMUT3CINE_TO_XYZ
        ResolveColorSpace.ARRI_WIDE_GAMUT_3 -> MAT_AWG3_TO_XYZ
        ResolveColorSpace.ARRI_WIDE_GAMUT_4 -> MAT_AWG4_TO_XYZ
        ResolveColorSpace.BMD_WIDE_GAMUT_GEN5 -> MAT_BMD_GEN5_TO_XYZ
        ResolveColorSpace.CIE_XYZ -> MAT_IDENTITY
        ResolveColorSpace.HSV, ResolveColorSpace.YUV, ResolveColorSpace.CIE_LAB -> MAT_REC709_TO_XYZ
    }

    private fun nativeXyzToRgbMatrix(space: ResolveColorSpace): FloatArray = when (space) {
        ResolveColorSpace.REC_709, ResolveColorSpace.SRGB, ResolveColorSpace.USE_TIMELINE -> MAT_XYZ_TO_REC709
        ResolveColorSpace.REC_2020 -> MAT_XYZ_TO_REC2020
        ResolveColorSpace.DCI_P3_D65 -> MAT_XYZ_TO_P3D65
        ResolveColorSpace.DAVINCI_WIDE_GAMUT -> MAT_XYZ_TO_DWG
        ResolveColorSpace.ACES_AP0 -> MAT_XYZ_TO_AP0_D60
        ResolveColorSpace.ACES_AP1 -> MAT_XYZ_TO_AP1_D60
        ResolveColorSpace.SONY_SGAMUT3_CINE -> MAT_XYZ_TO_SGAMUT3CINE
        ResolveColorSpace.ARRI_WIDE_GAMUT_3 -> MAT_XYZ_TO_AWG3
        ResolveColorSpace.ARRI_WIDE_GAMUT_4 -> MAT_XYZ_TO_AWG4
        ResolveColorSpace.BMD_WIDE_GAMUT_GEN5 -> MAT_XYZ_TO_BMD_GEN5
        ResolveColorSpace.CIE_XYZ -> MAT_IDENTITY
        ResolveColorSpace.HSV, ResolveColorSpace.YUV, ResolveColorSpace.CIE_LAB -> MAT_XYZ_TO_REC709
    }

    private fun isD60WhiteSpace(space: ResolveColorSpace): Boolean =
        space == ResolveColorSpace.ACES_AP0 || space == ResolveColorSpace.ACES_AP1

    fun xyzToPrimariesMatrix(space: ResolveColorSpace): FloatArray = when (space) {
        ResolveColorSpace.REC_709, ResolveColorSpace.SRGB, ResolveColorSpace.USE_TIMELINE -> MAT_XYZ_TO_REC709
        ResolveColorSpace.REC_2020 -> MAT_XYZ_TO_REC2020
        ResolveColorSpace.DCI_P3_D65 -> MAT_XYZ_TO_P3D65
        ResolveColorSpace.DAVINCI_WIDE_GAMUT -> MAT_XYZ_TO_DWG
        ResolveColorSpace.ACES_AP0 -> MAT_XYZ_TO_AP0
        ResolveColorSpace.ACES_AP1 -> MAT_XYZ_TO_AP1
        ResolveColorSpace.SONY_SGAMUT3_CINE -> MAT_XYZ_TO_SGAMUT3CINE
        ResolveColorSpace.ARRI_WIDE_GAMUT_3 -> MAT_XYZ_TO_AWG3
        ResolveColorSpace.ARRI_WIDE_GAMUT_4 -> MAT_XYZ_TO_AWG4
        ResolveColorSpace.BMD_WIDE_GAMUT_GEN5 -> MAT_XYZ_TO_BMD_GEN5
        ResolveColorSpace.CIE_XYZ -> MAT_IDENTITY
        ResolveColorSpace.HSV, ResolveColorSpace.YUV, ResolveColorSpace.CIE_LAB -> MAT_XYZ_TO_REC709
    }

    /**
     * Transforms `[R, G, B]` in-place through a full Color Space Transform
     * (`Input CS/Gamma -> Linear XYZ -> Bradford CAT -> Output Linear RGB -> Tone Mapping -> Gamut Mapping -> Output Gamma`).
     *
     * `[R, G, B]` 配列をインプレースで完全なカラースペース変換パイプライン
     * （入力ガンマ復号 → リニアXYZ → Bradford D60/D65色順応 → 出力リニアRGB → 輝度トーンマッピング → 彩度圧縮ガマットマッピング → 出力ガンマ符号化）に通します。
     */
    fun applyColorSpaceTransformInPlace(
        rgb: FloatArray,
        spec: ColorSpaceTransformSpec,
        timelineSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
        timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4
    ) {
        if (!spec.enabled) return
        val inSpace = if (spec.inputColorSpace == ResolveColorSpace.USE_TIMELINE) timelineSpace else spec.inputColorSpace
        val inGamma = if (spec.inputGamma == ResolveGammaCurve.USE_TIMELINE) timelineGamma else spec.inputGamma
        val outSpace = if (spec.outputColorSpace == ResolveColorSpace.USE_TIMELINE) timelineSpace else spec.outputColorSpace
        val outGamma = if (spec.outputGamma == ResolveGammaCurve.USE_TIMELINE) timelineGamma else spec.outputGamma

        convertRgbBetweenSpacesInPlace(
            rgb = rgb,
            inSpace = inSpace,
            inGamma = inGamma,
            outSpace = outSpace,
            outGamma = outGamma,
            toneMapping = spec.toneMapping,
            maxInputNits = spec.maxInputNits,
            maxOutputNits = spec.maxOutputNits,
            gamutMapping = spec.gamutMapping,
            satKnee = spec.saturationKnee,
            satMax = spec.saturationMax,
            chromaticAdaptation = spec.chromaticAdaptation
        )
    }

    /**
     * Core in-place colorimetric conversion between any two [ResolveColorSpace] / [ResolveGammaCurve] pairs,
     * including analytical node spaces (`HSV`, `YUV`, `CIE_LAB`), optional Bradford `D60 <-> D65` chromatic
     * adaptation, HDR->SDR knee/shoulder luminance tone mapping, and achromatic-axis gamut compression.
     *
     * 任意の入力・出力 [ResolveColorSpace] / [ResolveGammaCurve] 間でインプレース色空間変換を実行します。
     * 解析的色空間 (`HSV`, `YUV`, `CIE_LAB`) の高速パス、Bradford 色順応、HDR→SDR ニー/ショルダートーンマッピング、
     * および無彩色軸からの距離を滑らかに圧縮するガマットマッピングを統合しています。
     */
    fun convertRgbBetweenSpacesInPlace(
        rgb: FloatArray,
        inSpace: ResolveColorSpace,
        inGamma: ResolveGammaCurve,
        outSpace: ResolveColorSpace,
        outGamma: ResolveGammaCurve,
        toneMapping: ToneMappingMethod = ToneMappingMethod.NONE,
        maxInputNits: Float = 1000f,
        maxOutputNits: Float = 100f,
        gamutMapping: GamutMappingMethod = GamutMappingMethod.NONE,
        satKnee: Float = 0.90f,
        satMax: Float = 1.00f,
        chromaticAdaptation: Boolean = true
    ) {
        // Fast component-only path when converting between an RGB timeline space and HSV/YUV
        // without an explicit per-node gamma override (inGamma/outGamma == USE_TIMELINE).
        if ((outSpace == ResolveColorSpace.HSV || outSpace == ResolveColorSpace.YUV) &&
            inSpace != ResolveColorSpace.HSV && inSpace != ResolveColorSpace.YUV && inSpace != ResolveColorSpace.CIE_LAB &&
            outGamma == ResolveGammaCurve.USE_TIMELINE
        ) {
            if (outSpace == ResolveColorSpace.HSV) rgbToHsvInPlace(rgb) else rgbToYuvInPlace(rgb)
            return
        }
        if ((inSpace == ResolveColorSpace.HSV || inSpace == ResolveColorSpace.YUV) &&
            outSpace != ResolveColorSpace.HSV && outSpace != ResolveColorSpace.YUV && outSpace != ResolveColorSpace.CIE_LAB &&
            inGamma == ResolveGammaCurve.USE_TIMELINE
        ) {
            if (inSpace == ResolveColorSpace.HSV) hsvToRgbInPlace(rgb) else yuvToRgbInPlace(rgb)
            return
        }

        // 1. Handle analytical perceptual/component spaces on input if applicable
        when (inSpace) {
            ResolveColorSpace.HSV -> {
                hsvToRgbInPlace(rgb)
                if (inGamma != ResolveGammaCurve.USE_TIMELINE) {
                    rgb[0] = decodeGammaScalar(rgb[0], inGamma)
                    rgb[1] = decodeGammaScalar(rgb[1], inGamma)
                    rgb[2] = decodeGammaScalar(rgb[2], inGamma)
                }
            }
            ResolveColorSpace.YUV -> {
                yuvToRgbInPlace(rgb)
                if (inGamma != ResolveGammaCurve.USE_TIMELINE) {
                    rgb[0] = decodeGammaScalar(rgb[0], inGamma)
                    rgb[1] = decodeGammaScalar(rgb[1], inGamma)
                    rgb[2] = decodeGammaScalar(rgb[2], inGamma)
                }
            }
            ResolveColorSpace.CIE_LAB -> {
                labToXyzInPlace(rgb)
                // CIE L*a*b* -> D65 XYZ is now in rgb; if outSpace is also CIE_LAB, re-encode below
            }
            else -> {
                // 2. Decode input transfer function to scene-linear
                rgb[0] = decodeGammaScalar(rgb[0], inGamma)
                rgb[1] = decodeGammaScalar(rgb[1], inGamma)
                rgb[2] = decodeGammaScalar(rgb[2], inGamma)
            }
        }

        // 3. Convert scene-linear gamut primaries (with Bradford D60 <-> D65 chromatic adaptation when enabled)
        if (inSpace == ResolveColorSpace.CIE_LAB && outSpace == ResolveColorSpace.CIE_LAB) {
            xyzToLabInPlace(rgb)
            return
        } else if (inSpace == ResolveColorSpace.CIE_LAB) {
            val effectiveOut = when (outSpace) {
                ResolveColorSpace.HSV, ResolveColorSpace.YUV -> ResolveColorSpace.REC_709
                else -> outSpace
            }
            if (chromaticAdaptation && isD60WhiteSpace(effectiveOut)) {
                mulMat3InPlace(MAT_BRADFORD_D65_TO_D60, rgb)
            }
            mulMat3InPlace(nativeXyzToRgbMatrix(effectiveOut), rgb)
        } else if (outSpace == ResolveColorSpace.CIE_LAB) {
            val effectiveIn = when (inSpace) {
                ResolveColorSpace.HSV, ResolveColorSpace.YUV -> ResolveColorSpace.REC_709
                else -> inSpace
            }
            mulMat3InPlace(rgbToXyzMatrix(effectiveIn), rgb)
            if (chromaticAdaptation && isD60WhiteSpace(effectiveIn)) {
                mulMat3InPlace(MAT_BRADFORD_D60_TO_D65, rgb)
            }
            xyzToLabInPlace(rgb)
            return
        } else {
            val effectiveInPrimaries = when (inSpace) {
                ResolveColorSpace.HSV, ResolveColorSpace.YUV ->
                    if (outSpace != ResolveColorSpace.HSV && outSpace != ResolveColorSpace.YUV) outSpace else ResolveColorSpace.REC_709
                else -> inSpace
            }
            val effectiveOutPrimaries = when (outSpace) {
                ResolveColorSpace.HSV, ResolveColorSpace.YUV -> effectiveInPrimaries
                else -> outSpace
            }
            if (effectiveInPrimaries != effectiveOutPrimaries) {
                mulMat3InPlace(rgbToXyzMatrix(effectiveInPrimaries), rgb)
                val inD60 = isD60WhiteSpace(effectiveInPrimaries)
                val outD60 = isD60WhiteSpace(effectiveOutPrimaries)
                if (chromaticAdaptation && inD60 != outD60) {
                    if (inD60) {
                        mulMat3InPlace(MAT_BRADFORD_D60_TO_D65, rgb)
                    } else {
                        mulMat3InPlace(MAT_BRADFORD_D65_TO_D60, rgb)
                    }
                }
                mulMat3InPlace(nativeXyzToRgbMatrix(effectiveOutPrimaries), rgb)
            }
        }

        // 4. Optional Studio Luminance Tone Mapping
        if (toneMapping != ToneMappingMethod.NONE && maxInputNits > maxOutputNits + 1f) {
            applyToneMappingInPlace(rgb, toneMapping, maxInputNits, maxOutputNits)
        }

        // 5. Optional Saturation Compression Gamut Mapping
        if (gamutMapping != GamutMappingMethod.NONE) {
            applyGamutMappingInPlace(rgb, gamutMapping, satKnee, satMax)
        }

        // 6. Encode output transfer function or convert into analytical node space
        when (outSpace) {
            ResolveColorSpace.HSV -> {
                if (outGamma != ResolveGammaCurve.USE_TIMELINE) {
                    rgb[0] = encodeGammaScalar(rgb[0], outGamma)
                    rgb[1] = encodeGammaScalar(rgb[1], outGamma)
                    rgb[2] = encodeGammaScalar(rgb[2], outGamma)
                }
                rgbToHsvInPlace(rgb)
            }
            ResolveColorSpace.YUV -> {
                if (outGamma != ResolveGammaCurve.USE_TIMELINE) {
                    rgb[0] = encodeGammaScalar(rgb[0], outGamma)
                    rgb[1] = encodeGammaScalar(rgb[1], outGamma)
                    rgb[2] = encodeGammaScalar(rgb[2], outGamma)
                }
                rgbToYuvInPlace(rgb)
            }
            ResolveColorSpace.CIE_LAB -> {
                mulMat3InPlace(MAT_REC709_TO_XYZ, rgb)
                xyzToLabInPlace(rgb)
            }
            else -> {
                rgb[0] = encodeGammaScalar(rgb[0], outGamma)
                rgb[1] = encodeGammaScalar(rgb[1], outGamma)
                rgb[2] = encodeGammaScalar(rgb[2], outGamma)
            }
        }
    }

    private fun applyToneMappingInPlace(
        rgb: FloatArray,
        method: ToneMappingMethod,
        maxInNits: Float,
        maxOutNits: Float
    ) {
        val peakIn = (maxInNits / 100f).coerceAtLeast(1.01f)
        val peakOut = (maxOutNits / 100f).coerceAtLeast(0.1f)
        val luma = max(0f, 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2])
        val maxCh = max(luma, max(rgb[0], max(rgb[1], rgb[2])))
        val drive = if (method == ToneMappingMethod.DAVINCI) maxCh else luma
        if (drive <= 1e-6f) return

        val knee = peakOut * 0.65f
        if (drive <= knee) return

        val mappedDrive = when (method) {
            ToneMappingMethod.SIMPLE -> (drive * peakOut) / (peakOut + drive)
            ToneMappingMethod.LUMINANCE_MAPPING, ToneMappingMethod.DAVINCI -> {
                // Smooth Hermite/hyperbolic shoulder mapping [knee .. peakIn] -> [knee .. peakOut]
                val spanIn = (peakIn - knee).coerceAtLeast(0.01f)
                val spanOut = (peakOut - knee).coerceAtLeast(0.01f)
                val t = ((drive - knee) / spanIn).coerceAtLeast(0f)
                val compressed = t / (1f + t * (spanIn / spanOut - 1f).coerceAtLeast(0.25f) + 0.35f * t)
                (knee + spanOut * compressed.coerceAtMost(1f)).coerceAtMost(peakOut)
            }
            ToneMappingMethod.NONE -> drive
        }

        val scale = mappedDrive / drive
        rgb[0] *= scale
        rgb[1] *= scale
        rgb[2] *= scale
        if (method == ToneMappingMethod.DAVINCI && scale < 1f) {
            // Subtle highlight roll-off desaturation toward mapped luminance to prevent neon highlight clipping
            val newLuma = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2]
            val desat = (1f - (1f - scale) * 0.25f).coerceIn(0.60f, 1f)
            rgb[0] = (newLuma + (rgb[0] - newLuma) * desat).coerceAtMost(peakOut)
            rgb[1] = (newLuma + (rgb[1] - newLuma) * desat).coerceAtMost(peakOut)
            rgb[2] = (newLuma + (rgb[2] - newLuma) * desat).coerceAtMost(peakOut)
        }
    }

    private fun applyGamutMappingInPlace(
        rgb: FloatArray,
        method: GamutMappingMethod,
        knee: Float,
        maxLimit: Float
    ) {
        when (method) {
            GamutMappingMethod.NONE -> Unit
            GamutMappingMethod.FORWARD_OOTF -> {
                rgb[0] = max(0f, rgb[0])
                rgb[1] = max(0f, rgb[1])
                rgb[2] = max(0f, rgb[2])
            }
            GamutMappingMethod.SATURATION_COMPRESSION -> {
                // Compress distance from achromatic axis so negative/out-of-gamut channels smoothly enter [0..max]
                val ach = max(max(rgb[0], rgb[1]), rgb[2])
                if (ach <= 1e-6f) {
                    rgb[0] = 0f; rgb[1] = 0f; rgb[2] = 0f
                    return
                }
                val safeKnee = knee.coerceIn(0.5f, 0.99f)
                val safeMax = maxLimit.coerceIn(safeKnee + 0.005f, 1.2f)
                for (i in 0..2) {
                    val dist = (ach - rgb[i]) / ach
                    if (dist > safeKnee) {
                        val excess = dist - safeKnee
                        val headroom = (safeMax - safeKnee).coerceAtLeast(0.01f)
                        val compressedDist = safeKnee + headroom * (excess / (excess + headroom))
                        rgb[i] = ach * (1f - compressedDist)
                    }
                }
            }
        }
    }

    // =========================================================================
    // ANALYTICAL PER-NODE COLOR SPACES (HSV, YUV, CIE L*a*b*)
    // ノード単位の解析的作業色空間変換 (HSV / HSL / Rec.709 YUV / D65 CIE L*a*b*)
    // =========================================================================

    fun rgbToHsvInPlace(rgb: FloatArray) {
        val r = rgb[0]
        val g = rgb[1]
        val b = rgb[2]
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC

        val h = when {
            delta <= 1e-6f -> 0f
            maxC == r -> (((g - b) / delta) % 6f + 6f) % 6f / 6f
            maxC == g -> (((b - r) / delta) + 2f) / 6f
            else -> (((r - g) / delta) + 4f) / 6f
        }
        val s = if (maxC <= 1e-6f) 0f else (delta / maxC).coerceIn(0f, 1f)
        rgb[0] = h.coerceIn(0f, 1f)
        rgb[1] = s
        rgb[2] = maxC
    }

    fun hsvToRgbInPlace(hsv: FloatArray) {
        val h = ((hsv[0] % 1f) + 1f) % 1f * 6f
        val s = hsv[1].coerceIn(0f, 1f)
        val v = hsv[2]
        val c = v * s
        val x = c * (1f - abs((h % 2f) - 1f))
        val m = v - c
        val (r1, g1, b1) = when (h.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        hsv[0] = r1 + m
        hsv[1] = g1 + m
        hsv[2] = b1 + m
    }

    fun rgbToHsl01InPlace(rgb: FloatArray) {
        val r = rgb[0].coerceIn(0f, 1f)
        val g = rgb[1].coerceIn(0f, 1f)
        val b = rgb[2].coerceIn(0f, 1f)
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val l = 0.5f * (maxC + minC)
        val delta = maxC - minC
        if (delta <= 1e-6f) {
            rgb[0] = 0f
            rgb[1] = 0f
            rgb[2] = l
            return
        }
        val s = (delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
        var h6 = when (maxC) {
            r -> ((g - b) / delta) % 6f
            g -> ((b - r) / delta) + 2f
            else -> ((r - g) / delta) + 4f
        }
        if (h6 < 0f) h6 += 6f
        rgb[0] = (h6 / 6f).coerceIn(0f, 1f)
        rgb[1] = s
        rgb[2] = l
    }

    fun hsl01ToRgbInPlace(hsl: FloatArray) {
        val h = ((hsl[0] % 1f) + 1f) % 1f * 6f
        val s = hsl[1].coerceIn(0f, 1f)
        val l = hsl[2].coerceIn(0f, 1f)
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h % 2f) - 1f))
        val m = l - 0.5f * c
        val (r1, g1, b1) = when (h.toInt().coerceIn(0, 5)) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        hsl[0] = r1 + m
        hsl[1] = g1 + m
        hsl[2] = b1 + m
    }

    fun rgbToYuvInPlace(rgb: FloatArray) {
        val r = rgb[0]
        val g = rgb[1]
        val b = rgb[2]
        val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val u = ((b - y) / 1.8556f) + 0.5f
        val v = ((r - y) / 1.5748f) + 0.5f
        rgb[0] = y
        rgb[1] = u
        rgb[2] = v
    }

    fun yuvToRgbInPlace(yuv: FloatArray) {
        val y = yuv[0]
        val u = yuv[1] - 0.5f
        val v = yuv[2] - 0.5f
        val r = y + 1.5748f * v
        val b = y + 1.8556f * u
        val g = (y - 0.2126f * r - 0.0722f * b) / 0.7152f
        yuv[0] = r
        yuv[1] = g
        yuv[2] = b
    }

    fun xyzToLabInPlace(xyz: FloatArray) {
        fun f(t: Float): Float {
            val d = 6f / 29f
            return if (t > d * d * d) cbrt(t) else (t / (3f * d * d)) + (4f / 29f)
        }
        val fx = f(max(0f, xyz[0] / D65_X))
        val fy = f(max(0f, xyz[1] / D65_Y))
        val fz = f(max(0f, xyz[2] / D65_Z))
        val lStar = 116f * fy - 16f // 0..100
        val aStar = 500f * (fx - fy) // ~ -128..+127
        val bStar = 200f * (fy - fz)
        xyz[0] = lStar / 100f
        xyz[1] = (aStar + 128f) / 256f
        xyz[2] = (bStar + 128f) / 256f
    }

    fun labToXyzInPlace(labNorm: FloatArray) {
        val lStar = labNorm[0] * 100f
        val aStar = labNorm[1] * 256f - 128f
        val bStar = labNorm[2] * 256f - 128f
        val fy = (lStar + 16f) / 116f
        val fx = aStar / 500f + fy
        val fz = fy - bStar / 200f
        val d = 6f / 29f
        fun finv(t: Float): Float = if (t > d) t * t * t else 3f * d * d * (t - 4f / 29f)
        labNorm[0] = D65_X * finv(fx)
        labNorm[1] = D65_Y * finv(fy)
        labNorm[2] = D65_Z * finv(fz)
    }

    // =========================================================================
    // PROJECT SETTINGS RCM RESOLVERS & CIE 1931 GAMUT VERTICES
    // プロジェクト設定カラーマネジメント (RCM) 解決・互換文字列パーサー・CIE 1931 色域頂点
    // =========================================================================

    fun resolveProjectTimelineColorSpace(settings: ProjectSettings): ResolveColorSpace = when (settings.colorScienceMode) {
        ColorScienceMode.ACES_CC, ColorScienceMode.ACES_CCT -> ResolveColorSpace.ACES_AP1
        ColorScienceMode.DAVINCI_YRGB, ColorScienceMode.DAVINCI_YRGB_COLOR_MANAGED ->
            parseColorSpaceString(settings.timelineColorSpace)
    }

    fun resolveProjectTimelineGamma(settings: ProjectSettings): ResolveGammaCurve = when (settings.colorScienceMode) {
        ColorScienceMode.ACES_CC -> ResolveGammaCurve.ACES_CC
        ColorScienceMode.ACES_CCT -> ResolveGammaCurve.ACES_CCT
        ColorScienceMode.DAVINCI_YRGB, ColorScienceMode.DAVINCI_YRGB_COLOR_MANAGED -> {
            val cs = settings.timelineColorSpace.trim()
            val gm = settings.timelineGamma.trim()
            val gmIsDefault24 = gm.isEmpty() || gm.equals("Gamma 2.4", ignoreCase = true)
            if ((cs.contains("Studio Wide Gamut", ignoreCase = true) ||
                    cs.contains("Studio WG", ignoreCase = true) ||
                    cs.contains("DaVinci WG", ignoreCase = true) ||
                    cs.contains("DaVinci Wide Gamut", ignoreCase = true) ||
                    cs.contains("Intermediate", ignoreCase = true) ||
                    isWideGamutShorthand(cs)) &&
                (!settings.useSeparateColorSpaceAndGamma || gmIsDefault24)
            ) {
                ResolveGammaCurve.DAVINCI_INTERMEDIATE
            } else if (settings.useSeparateColorSpaceAndGamma && gm.isNotEmpty() && !gmIsDefault24) {
                parseGammaString(gm)
            } else if (hasEmbeddedNonDefaultGamma(cs)) {
                parseGammaString(cs)
            } else {
                parseGammaString(gm.ifEmpty { cs })
            }
        }
    }

    private fun isWideGamutShorthand(s: String): Boolean =
        s.equals("SWG", ignoreCase = true) ||
            s.equals("DWG", ignoreCase = true) ||
            s.contains("SWG/", ignoreCase = true) ||
            s.contains("DWG/", ignoreCase = true)

    private fun hasEmbeddedNonDefaultGamma(s: String): Boolean =
        isWideGamutShorthand(s) ||
            s.contains("Intermediate", ignoreCase = true) ||
            s.contains("Studio Wide Gamut", ignoreCase = true) ||
            s.contains("Studio WG", ignoreCase = true) ||
            s.contains("DaVinci WG", ignoreCase = true) ||
            s.contains("DaVinci Wide Gamut", ignoreCase = true) ||
            s.contains("Linear", ignoreCase = true) ||
            s.contains("ACEScct", ignoreCase = true) ||
            s.contains("ACEScc", ignoreCase = true) ||
            s.contains("S-Log3", ignoreCase = true) ||
            s.contains("LogC4", ignoreCase = true) ||
            s.contains("LogC3", ignoreCase = true) ||
            s.contains("BMD Film", ignoreCase = true) ||
            s.contains("Gen 5", ignoreCase = true) ||
            s.contains("Cineon", ignoreCase = true) ||
            s.contains("2084", ignoreCase = true) ||
            s.contains("PQ", ignoreCase = true) ||
            s.contains("HLG", ignoreCase = true) ||
            s.contains("sRGB", ignoreCase = true) ||
            s.contains("2.2", ignoreCase = true) ||
            s.contains("2.6", ignoreCase = true)

    fun resolveProjectOutputColorSpace(settings: ProjectSettings): ResolveColorSpace =
        parseColorSpaceString(settings.outputColorSpace)

    fun resolveProjectOutputGamma(settings: ProjectSettings): ResolveGammaCurve {
        val s = settings.outputColorSpace.trim()
        if (s.isEmpty() || s.equals("Rec.709 (Scene)", ignoreCase = true) || s.equals("Rec.709", ignoreCase = true)) {
            return ResolveGammaCurve.GAMMA_2_4
        }
        return parseGammaString(s)
    }

    /**
     * Resolves `(maxInputNits, maxOutputNits)` for RCM Output Transform (ODT) honoring
     * `ProjectSettings.workingLuminanceNits` (`100`, `400`, `1000`, etc.).
     *
     * プロジェクト設定の作業輝度 (`workingLuminanceNits`: `100`, `400`, `1000` nit 等) とタイムライン/出力ガンマに基づき、
     * RCM 出力変換 (ODT) 用の `(最大入力輝度 nits, 最大出力輝度 nits)` ペアを決定します。
     */
    fun resolveRcmOdtNits(
        settings: ProjectSettings,
        tlGamma: ResolveGammaCurve,
        outGamma: ResolveGammaCurve
    ): Pair<Float, Float> {
        val workingNits = settings.workingLuminanceNits.toFloat().coerceIn(50f, 10_000f)
        val isHdrOut = outGamma == ResolveGammaCurve.ST2084_PQ || outGamma == ResolveGammaCurve.HLG
        if (isHdrOut) {
            val outNits = workingNits.coerceAtLeast(100f)
            val inNits = max(4000f, outNits * 2f)
            return inNits to outNits
        }
        val isSceneOrHdrTimeline = when (tlGamma) {
            ResolveGammaCurve.DAVINCI_INTERMEDIATE,
            ResolveGammaCurve.ACES_CC,
            ResolveGammaCurve.ACES_CCT,
            ResolveGammaCurve.ARRI_LOGC3,
            ResolveGammaCurve.ARRI_LOGC4,
            ResolveGammaCurve.SONY_SLOG3,
            ResolveGammaCurve.BMD_FILM_GEN5,
            ResolveGammaCurve.CINEON_FILM_LOG,
            ResolveGammaCurve.ST2084_PQ,
            ResolveGammaCurve.HLG,
            ResolveGammaCurve.LINEAR -> true
            else -> false
        }
        val maxIn = when {
            settings.workingLuminanceNits != 100 -> workingNits
            isSceneOrHdrTimeline -> 1000f
            else -> 100f
        }
        return maxIn to 100f
    }

    fun parseColorScienceModeString(raw: String): ColorScienceMode {
        val s = raw.trim()
        return when {
            s.contains("ACEScct", ignoreCase = true) -> ColorScienceMode.ACES_CCT
            s.contains("ACEScc", ignoreCase = true) -> ColorScienceMode.ACES_CC
            s.contains("Color Managed", ignoreCase = true) ||
                s.equals("studioColorManaged", ignoreCase = true) ||
                s.equals("davinciYRGBColorManaged", ignoreCase = true) ||
                s.equals("studioYRGBColorManaged", ignoreCase = true) -> ColorScienceMode.DAVINCI_YRGB_COLOR_MANAGED
            s.contains("Scene-Referred YRGB", ignoreCase = true) ||
                s.contains("DaVinci YRGB", ignoreCase = true) ||
                s.equals("studioYRGB", ignoreCase = true) ||
                s.equals("davinciYRGB", ignoreCase = true) -> ColorScienceMode.DAVINCI_YRGB
            else -> ColorScienceMode.DAVINCI_YRGB
        }
    }

    fun parseToneMappingString(raw: String): ToneMappingMethod {
        val s = raw.trim()
        return when {
            s.equals("None", ignoreCase = true) || s.isEmpty() -> ToneMappingMethod.NONE
            s.contains("Simple", ignoreCase = true) -> ToneMappingMethod.SIMPLE
            s.contains("Studio Luminance", ignoreCase = true) ||
                s.contains("DaVinci", ignoreCase = true) -> ToneMappingMethod.DAVINCI
            s.contains("Luminance", ignoreCase = true) -> ToneMappingMethod.LUMINANCE_MAPPING
            else -> ToneMappingMethod.DAVINCI
        }
    }

    fun parseColorSpaceString(raw: String): ResolveColorSpace {
        val s = raw.trim()
        return when {
            isWideGamutShorthand(s) ||
                s.contains("Studio Wide Gamut", ignoreCase = true) ||
                s.contains("Studio WG", ignoreCase = true) ||
                s.contains("Studio Intermediate", ignoreCase = true) ||
                s.contains("DaVinci", ignoreCase = true) -> ResolveColorSpace.DAVINCI_WIDE_GAMUT
            s.contains("2020", ignoreCase = true) -> ResolveColorSpace.REC_2020
            s.contains("P3", ignoreCase = true) -> ResolveColorSpace.DCI_P3_D65
            s.contains("ACEScg", ignoreCase = true) || s.contains("AP1", ignoreCase = true) -> ResolveColorSpace.ACES_AP1
            s.contains("ACES", ignoreCase = true) -> ResolveColorSpace.ACES_AP0
            s.contains("S-Gamut", ignoreCase = true) -> ResolveColorSpace.SONY_SGAMUT3_CINE
            s.contains("AWG4", ignoreCase = true) || s.contains("ARRI Wide Gamut 4", ignoreCase = true) ->
                ResolveColorSpace.ARRI_WIDE_GAMUT_4
            s.contains("AWG3", ignoreCase = true) || s.contains("ARRI", ignoreCase = true) ->
                ResolveColorSpace.ARRI_WIDE_GAMUT_3
            s.contains("BMD WG", ignoreCase = true) ||
                s.contains("Gen 4/5", ignoreCase = true) ||
                s.contains("Gen 5", ignoreCase = true) ||
                s.contains("Gen 4", ignoreCase = true) ||
                s.contains("BMD Wide Gamut", ignoreCase = true) ||
                s.contains("Blackmagic", ignoreCase = true) -> ResolveColorSpace.BMD_WIDE_GAMUT_GEN5
            s.contains("sRGB", ignoreCase = true) -> ResolveColorSpace.SRGB
            else -> ResolveColorSpace.REC_709
        }
    }

    fun parseGammaString(raw: String): ResolveGammaCurve {
        val s = raw.trim()
        return when {
            isWideGamutShorthand(s) ||
                s.contains("Intermediate", ignoreCase = true) ||
                s.contains("Studio Wide Gamut", ignoreCase = true) ||
                s.contains("Studio WG", ignoreCase = true) ||
                s.contains("DaVinci WG", ignoreCase = true) ||
                s.contains("DaVinci Wide Gamut", ignoreCase = true) -> ResolveGammaCurve.DAVINCI_INTERMEDIATE
            s.contains("Linear", ignoreCase = true) -> ResolveGammaCurve.LINEAR
            s.contains("ACEScct", ignoreCase = true) -> ResolveGammaCurve.ACES_CCT
            s.contains("ACEScc", ignoreCase = true) -> ResolveGammaCurve.ACES_CC
            s.contains("S-Log3", ignoreCase = true) -> ResolveGammaCurve.SONY_SLOG3
            s.contains("LogC4", ignoreCase = true) -> ResolveGammaCurve.ARRI_LOGC4
            s.contains("LogC3", ignoreCase = true) -> ResolveGammaCurve.ARRI_LOGC3
            s.contains("BMD Film", ignoreCase = true) || s.contains("Gen 5", ignoreCase = true) ->
                ResolveGammaCurve.BMD_FILM_GEN5
            s.contains("Cineon", ignoreCase = true) -> ResolveGammaCurve.CINEON_FILM_LOG
            s.contains("2084", ignoreCase = true) || s.contains("PQ", ignoreCase = true) -> ResolveGammaCurve.ST2084_PQ
            s.contains("HLG", ignoreCase = true) -> ResolveGammaCurve.HLG
            s.contains("sRGB", ignoreCase = true) -> ResolveGammaCurve.SRGB
            s.contains("2.2", ignoreCase = true) -> ResolveGammaCurve.GAMMA_2_2
            s.contains("2.4", ignoreCase = true) -> ResolveGammaCurve.GAMMA_2_4
            s.contains("2.6", ignoreCase = true) -> ResolveGammaCurve.GAMMA_2_6
            s.contains("709", ignoreCase = true) -> ResolveGammaCurve.REC_709_SCENE
            else -> ResolveGammaCurve.GAMMA_2_4
        }
    }

    /**
     * Returns `(Rx, Ry, Gx, Gy, Bx, By)` CIE 1931 `xy` chromaticity triangle vertices
     * for the CIE Chromaticity Video Scope.
     *
     * CIE 色度ビデオスコープのガマット三角形オーバーレイ用に、指定色空間の R/G/B 原色頂点 `(Rx, Ry, Gx, Gy, Bx, By)` を返します。
     */
    fun gamutCie1931TriangleXy(space: ResolveColorSpace): FloatArray = when (space) {
        ResolveColorSpace.REC_2020 -> floatArrayOf(0.708f, 0.292f, 0.170f, 0.797f, 0.131f, 0.046f)
        ResolveColorSpace.DCI_P3_D65 -> floatArrayOf(0.680f, 0.320f, 0.265f, 0.690f, 0.150f, 0.060f)
        ResolveColorSpace.DAVINCI_WIDE_GAMUT -> floatArrayOf(0.8000f, 0.3130f, 0.1682f, 0.9877f, 0.0790f, -0.1155f)
        ResolveColorSpace.ACES_AP0 -> floatArrayOf(0.7347f, 0.2653f, 0.0000f, 1.0000f, 0.0001f, -0.0770f)
        ResolveColorSpace.ACES_AP1 -> floatArrayOf(0.713f, 0.293f, 0.165f, 0.830f, 0.128f, 0.044f)
        else -> floatArrayOf(0.640f, 0.330f, 0.300f, 0.600f, 0.150f, 0.060f) // Rec.709 / sRGB
    }

    fun gamutTriangleChromaticities(space: ResolveColorSpace): FloatArray = gamutCie1931TriangleXy(space)

    /** D65 White Point in CIE 1931 `xy`. */
    const val CIE_D65_WHITE_X = 0.3127f
    const val CIE_D65_WHITE_Y = 0.3290f

    fun mulMat3InPlace(m: FloatArray, v: FloatArray) {
        val x = v[0]
        val y = v[1]
        val z = v[2]
        v[0] = m[0] * x + m[1] * y + m[2] * z
        v[1] = m[3] * x + m[4] * y + m[5] * z
        v[2] = m[6] * x + m[7] * y + m[8] * z
    }

    private fun mulMat3x3(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(9)
        for (r in 0..2) {
            val rOff = r * 3
            for (c in 0..2) {
                out[rOff + c] = a[rOff] * b[c] + a[rOff + 1] * b[3 + c] + a[rOff + 2] * b[6 + c]
            }
        }
        return out
    }

    private fun buildBradfordAdaptationMatrix(
        srcX: Float, srcY: Float, srcZ: Float,
        dstX: Float, dstY: Float, dstZ: Float
    ): FloatArray {
        val srcCone = floatArrayOf(srcX, srcY, srcZ).also { mulMat3InPlace(MAT_BRADFORD, it) }
        val dstCone = floatArrayOf(dstX, dstY, dstZ).also { mulMat3InPlace(MAT_BRADFORD, it) }
        val s0 = dstCone[0] / srcCone[0].coerceAtLeast(1e-6f)
        val s1 = dstCone[1] / srcCone[1].coerceAtLeast(1e-6f)
        val s2 = dstCone[2] / srcCone[2].coerceAtLeast(1e-6f)
        val diagTimesBfd = floatArrayOf(
            MAT_BRADFORD[0] * s0, MAT_BRADFORD[1] * s0, MAT_BRADFORD[2] * s0,
            MAT_BRADFORD[3] * s1, MAT_BRADFORD[4] * s1, MAT_BRADFORD[5] * s1,
            MAT_BRADFORD[6] * s2, MAT_BRADFORD[7] * s2, MAT_BRADFORD[8] * s2
        )
        return mulMat3x3(MAT_INV_BRADFORD, diagTimesBfd)
    }

    private fun invert3x3(m: FloatArray): FloatArray {
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]

        val c00 = e * i - f * h
        val c01 = -(d * i - f * g)
        val c02 = d * h - e * g
        val c10 = -(b * i - c * h)
        val c11 = a * i - c * g
        val c12 = -(a * h - b * g)
        val c20 = b * f - c * e
        val c21 = -(a * f - c * d)
        val c22 = a * e - b * d

        val det = a * c00 + b * c01 + c * c02
        if (abs(det) < 1e-12f) return MAT_IDENTITY.copyOf()
        val invDet = 1f / det
        return floatArrayOf(
            c00 * invDet, c10 * invDet, c20 * invDet,
            c01 * invDet, c11 * invDet, c21 * invDet,
            c02 * invDet, c12 * invDet, c22 * invDet
        )
    }
}
