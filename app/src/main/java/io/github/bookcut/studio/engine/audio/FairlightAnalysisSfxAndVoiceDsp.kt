package io.github.bookcut.studio.engine.audio

import io.github.bookcut.studio.core.model.FairlightDynamicsSettings
import io.github.bookcut.studio.engine.audio.FairlightDspEngine.ClipVoiceDialogProcessor
import io.github.bookcut.studio.engine.audio.FairlightDspEngine.DspRenderSession
import io.github.bookcut.studio.core.model.FairlightEqBand
import io.github.bookcut.studio.core.model.FairlightStageBlock
import io.github.bookcut.studio.core.model.LoudnessMeterReading
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/**
 * Analytical EQ/Dynamics Transfer Curves, 2048-pt FFT RTA Spectrum, ITU-R BS.1770-4 Loudness Metering,
 * Sound Library SFX Synthesizer, Stateful Biquad/Strip Containers, and Voice Isolation / Dialogue Leveler.
 *
 * DSP Subsystems:
 * - Evaluates exact complex z-plane magnitude `|H(e^{jw})|` across cascaded 1-pole & DF2T biquad EQ sections
 *   and runs an in-place 2048-pt Hann-windowed radix-2 Cooley-Tukey FFT mapped onto 64 log-spaced RTA bins.
 * - Implements both single-pass offline and 100ms-hop sliding-window ITU-R BS.1770-4 loudness analyzers
 *   with `-70 LUFS` absolute gating, `-10 LU` relative gating, EBU Tech 3342 LRA (`P95 - P10`), and 4x FIR True Peak.
 * - Houses DF2T biquad state containers (`OnePoleState`, `BiquadDf2TState`, `InsertSlotDspState`, `StripDspState`),
 *   procedural stereo SFX synthesis, and dual-band speech-bandpass + hysteresis gate Voice Isolation &
 *   dual-time-constant (`short` vs `phrase` RMS) Dialogue Leveler.
 *
 * EQ/ダイナミクス伝達関数解析・2048 点 FFT リアルタイムスペクトラム (RTA)・ITU-R BS.1770-4 ラウドネス計測・
 * サウンドライブラリ効果音合成・バイクアッド状態クラス・AI 音声分離およびダイアログレベラー実装。
 *
 * 主な DSP サブシステム:
 * - カスケード接続された 1 次フィルタおよび DF2T バイクアッドの複素周波数応答 `|H(e^{jw})|` 厳密評価と、
 *   2048 点ハニング窓基数 2 Cooley-Tukey FFT による 64 対数ビン RTA 解析を行います。
 * - ITU-R BS.1770-4 に準拠した 2 段階ゲーティング（`-70 LUFS` 絶対ゲート・`-10 LU` 相対ゲート）、
 *   EBU Tech 3342 ラウドネスレンジ (`LRA`)、および 4 倍オーバーサンプリング True Peak (`dBTP`) を計測します。
 * - 状態保持クラス群、プロシージャル効果音シンセサイザ、およびヒステリシス音声帯域ゲートと二重時定数 RMS 制御による
 *   Voice Isolation / Dialogue Leveler を提供します。
 */

// =========================================================================
// ANALYTICAL EQ CURVE & 2048-PT HANN FFT RTA SPECTRUM ANALYZER
// =========================================================================

/**
 * Analytical transfer function `|H(e^jw)|` in dB at [freqHz] across all enabled bands
 * including cascaded 6/12/18/24 dB/oct filter slopes and EQ [personality].
 */
internal fun FairlightDspEngine.computeEqCurveDbImpl(
    bands: List<FairlightEqBand>,
    freqHz: Float,
    sampleRate: Int = 48000,
    personality: String = "Clean"
): Float {
    if (bands.isEmpty()) return 0.0f
    val sr = sampleRate.coerceAtLeast(8000).toDouble()
    val safeFreq = (freqHz.takeIf { it.isFinite() } ?: 1000f).toDouble().coerceIn(1.0, sr * 0.499)
    val omega = 2.0 * PI * safeFreq / sr
    val cosW = cos(omega)
    val sinW = sin(omega)
    val cos2W = cos(2.0 * omega)
    val sin2W = sin(2.0 * omega)

    var totalDb = 0.0
    for (band in bands) {
        if (!band.enabled) continue
        val cascade = computeBandCascade(band, sr, personality)

        if (cascade.onePole != null) {
            val p = cascade.onePole
            val numRe = p.b0 + p.b1 * cosW
            val numIm = -(p.b1 * sinW)
            val denRe = 1.0 + p.a1 * cosW
            val denIm = -(p.a1 * sinW)
            val magSq = (numRe * numRe + numIm * numIm) /
                (denRe * denRe + denIm * denIm).coerceAtLeast(1e-20)
            totalDb += if (magSq <= 1e-12) -120.0 else 10.0 * log10(magSq)
        }

        for (c in cascade.biquads) {
            val numRe = c.b0 + c.b1 * cosW + c.b2 * cos2W
            val numIm = -(c.b1 * sinW + c.b2 * sin2W)
            val denRe = 1.0 + c.a1 * cosW + c.a2 * cos2W
            val denIm = -(c.a1 * sinW + c.a2 * sin2W)

            val magSq = (numRe * numRe + numIm * numIm) /
                (denRe * denRe + denIm * denIm).coerceAtLeast(1e-20)
            val bandDb = if (magSq <= 1e-12) -120.0 else 10.0 * log10(magSq)
            totalDb += bandDb
        }
    }

    return totalDb.coerceIn(-96.0, 48.0).toFloat()
}

/**
 * Pushes an interleaved stereo PCM chunk into the 2048-sample sliding window and computes
 * 64 log-spaced (`20 Hz .. 20 kHz`) Hann-windowed FFT magnitude bins in dBFS (`-90..0 dB`).
 */
internal fun FairlightDspEngine.computeLiveRtaSpectrum64BinsDbImpl(
    interleavedStereo: FloatArray,
    sampleRate: Int = 48000
): FloatArray {
    val numFrames = interleavedStereo.size / 2
    if (numFrames <= 0) {
        synchronized(spectrumLock) {
            return smoothedSpectrumBinsDb?.copyOf() ?: FloatArray(RTA_BIN_COUNT) { -90f }
        }
    }

    val re = DoubleArray(FFT_SIZE)
    val im = DoubleArray(FFT_SIZE)

    synchronized(spectrumLock) {
        for (i in 0 until numFrames) {
            val mono = 0.5f * (interleavedStereo[i * 2] + interleavedStereo[i * 2 + 1])
            spectrumRing[spectrumWritePos] = if (mono.isFinite()) mono else 0f
            spectrumWritePos = (spectrumWritePos + 1) and (FFT_SIZE - 1)
            if (spectrumSamplesFilled < FFT_SIZE) spectrumSamplesFilled++
        }

        // Copy oldest..newest in chronological order multiplied by Hann window
        val startIdx = if (spectrumSamplesFilled >= FFT_SIZE) spectrumWritePos else 0
        val count = min(spectrumSamplesFilled, FFT_SIZE)
        val offset = FFT_SIZE - count
        for (n in 0 until count) {
            val sample = spectrumRing[(startIdx + n) and (FFT_SIZE - 1)].toDouble()
            val winIdx = offset + n
            re[bitReverseTable[winIdx]] = sample * hannWindow[winIdx]
        }
    }

    // In-place Radix-2 Cooley-Tukey 2048-pt FFT
    var len = 2
    while (len <= FFT_SIZE) {
        val half = len shr 1
        val ang = -2.0 * PI / len.toDouble()
        val wLenRe = cos(ang)
        val wLenIm = sin(ang)
        var i = 0
        while (i < FFT_SIZE) {
            var wRe = 1.0
            var wIm = 0.0
            for (j in 0 until half) {
                val uIdx = i + j
                val vIdx = uIdx + half
                val vRe = re[vIdx] * wRe - im[vIdx] * wIm
                val vIm = re[vIdx] * wIm + im[vIdx] * wRe
                re[vIdx] = re[uIdx] - vRe
                im[vIdx] = im[uIdx] - vIm
                re[uIdx] += vRe
                im[uIdx] += vIm
                val nextWRe = wRe * wLenRe - wIm * wLenIm
                wIm = wRe * wLenIm + wIm * wLenRe
                wRe = nextWRe
            }
            i += len
        }
        len = len shl 1
    }

    val sr = sampleRate.coerceAtLeast(8000).toDouble()
    val binHz = sr / FFT_SIZE.toDouble()
    // Coherent gain of Hann window is 0.5 -> normalize magnitude by (FFT_SIZE * 0.25) for 0 dBFS sine calibration
    val normScale = 1.0 / (FFT_SIZE.toDouble() * 0.25)
    val rawBins = FloatArray(RTA_BIN_COUNT)
    val logMin = ln(20.0)
    val logMax = ln(20000.0)

    for (b in 0 until RTA_BIN_COUNT) {
        val frac0 = b.toDouble() / RTA_BIN_COUNT.toDouble()
        val frac1 = (b + 1).toDouble() / RTA_BIN_COUNT.toDouble()
        val f0 = exp(logMin + frac0 * (logMax - logMin))
        val f1 = exp(logMin + frac1 * (logMax - logMin))
        val k0 = (f0 / binHz).toInt().coerceIn(1, FFT_HALF - 1)
        val k1 = max(k0, (f1 / binHz).toInt().coerceIn(1, FFT_HALF))

        var peakMag = 0.0
        for (k in k0..k1) {
            val mag = sqrt(re[k] * re[k] + im[k] * im[k]) * normScale
            if (mag > peakMag) peakMag = mag
        }
        val db = if (peakMag <= 1e-5) -90.0 else (20.0 * log10(peakMag)).coerceIn(-90.0, 6.0)
        rawBins[b] = db.toFloat()
    }

    synchronized(spectrumLock) {
        val prev = smoothedSpectrumBinsDb
        if (prev == null || prev.size != RTA_BIN_COUNT) {
            val copy = rawBins.copyOf()
            smoothedSpectrumBinsDb = copy
            return copy.copyOf()
        }
        for (b in 0 until RTA_BIN_COUNT) {
            // Fast attack (0.55), musical release (0.28)
            val alpha = if (rawBins[b] > prev[b]) 0.55f else 0.28f
            prev[b] = (prev[b] + alpha * (rawBins[b] - prev[b])).coerceIn(-90f, 6f)
        }
        return prev.copyOf()
    }
}

// =========================================================================
// DYNAMICS TRANSFER CURVE (SOFT KNEE, EXPANDER/GATE, LIMITER)
// =========================================================================

/** Computes dynamics transfer curve output dBFS for a given input dBFS (-60..0 dBFS) for Dynamics Graph UI. */
internal fun FairlightDspEngine.computeDynamicsOutputDbImpl(
    dynamics: FairlightDynamicsSettings,
    inputDb: Float
): Float {
    if (!dynamics.enabled) return inputDb

    var levelDb = inputDb

    // 1. Expander / Gate (Downward Expander attenuation = below * (R - 1))
    if (dynamics.gateEnabled && levelDb < dynamics.gateThresholdDb) {
        val below = dynamics.gateThresholdDb - levelDb
        val slope = if (dynamics.gateIsExpander) {
            dynamics.gateRatio.coerceIn(1.0f, 20.0f) - 1.0f
        } else {
            20.0f
        }
        val atten = (below * slope).coerceIn(0.0f, dynamics.gateRangeDb.coerceAtLeast(0.0f))
        levelDb -= atten
    }

    // 2. Compressor with Soft/Hard Knee (0..24 dB) + Linear Parallel Dry/Wet Blend
    if (dynamics.compressorEnabled) {
        val ratio = dynamics.compRatio.coerceAtLeast(1.0f)
        val kneeWidthDb = dynamics.compKnee.coerceIn(0.0f, 24.0f)
        if (ratio > 1.0f) {
            val over = levelDb - dynamics.compThresholdDb
            val halfKnee = kneeWidthDb * 0.5f
            val compressedDb = when {
                kneeWidthDb <= 0.01f -> {
                    if (over > 0.0f) dynamics.compThresholdDb + (over / ratio) else levelDb
                }
                over <= -halfKnee -> levelDb
                over >= halfKnee -> dynamics.compThresholdDb + (over / ratio)
                else -> {
                    val delta = over + halfKnee
                    levelDb + ((1.0f / ratio - 1.0f) * delta * delta) / (2.0f * kneeWidthDb)
                }
            }
            val compGrDb = (levelDb - compressedDb).coerceAtLeast(0.0f)
            val wet = (dynamics.compDryWet / 100.0f).coerceIn(0.0f, 1.0f)
            val compBlendLin = (1.0f - wet) + wet * 10.0.pow(-compGrDb.toDouble() / 20.0).toFloat()
            levelDb += 20.0f * log10(compBlendLin.coerceAtLeast(1e-6f))
        }
    }

    // 3. Limiter (brickwall ceiling)
    if (dynamics.limiterEnabled && levelDb > dynamics.limiterThresholdDb) {
        levelDb = dynamics.limiterThresholdDb
    }

    // 4. Output Make-Up Gain
    levelDb += dynamics.makeUpGainDb

    return levelDb
}

// =========================================================================
// ITU-R BS.1770-4 LOUDNESS (STATELESS SINGLE-PASS + STATEFUL SLIDING WINDOW)
// =========================================================================

/** Stateless ITU-R BS.1770-4 K-weighted loudness & 4x True Peak analyzer (used for clip/export measurement). */
internal fun FairlightDspEngine.analyzeLoudnessBs1770Impl(
    interleavedStereo: FloatArray,
    sampleRate: Int
): LoudnessMeterReading {
    val numFrames = interleavedStereo.size / 2
    if (numFrames == 0) {
        return LoudnessMeterReading(
            momentaryLufs = -70.0f,
            shortTermLufs = -70.0f,
            shortTermMaxLufs = -70.0f,
            loudnessRangeLu = 0.0f,
            integratedLufs = -70.0f,
            truePeakDbtp = -100.0f,
            isPaused = false
        )
    }

    val sr = sampleRate.coerceAtLeast(8000)
    val (stage1Coeffs, stage2Coeffs) = computeBs1770KWeightingCoeffs(sr)
    val stage1L = BiquadDf2TState()
    val stage2L = BiquadDf2TState()
    val stage1R = BiquadDf2TState()
    val stage2R = BiquadDf2TState()

    val framePowerSum = DoubleArray(numFrames)
    var maxTruePeak = 0.0

    val tpHistL = DoubleArray(12)
    val tpHistR = DoubleArray(12)
    var tpHistPos = 0

    for (i in 0 until numFrames) {
        val rawL = interleavedStereo[i * 2].toDouble()
        val rawR = interleavedStereo[i * 2 + 1].toDouble()
        val xL = if (rawL.isFinite()) rawL else 0.0
        val xR = if (rawR.isFinite()) rawR else 0.0

        val pkSample = max(abs(xL), abs(xR))
        if (pkSample > maxTruePeak) maxTruePeak = pkSample

        tpHistL[tpHistPos] = xL
        tpHistR[tpHistPos] = xR
        val nextTpPos = (tpHistPos + 1) % 12
        val tpL = evaluateBs1770TruePeak4x(tpHistL, nextTpPos)
        val tpR = evaluateBs1770TruePeak4x(tpHistR, nextTpPos)
        tpHistPos = nextTpPos
        val pkInter = max(tpL, tpR)
        if (pkInter > maxTruePeak) maxTruePeak = pkInter

        val yL = stage2L.process(stage1L.process(xL, stage1Coeffs), stage2Coeffs)
        val yR = stage2R.process(stage1R.process(xR, stage1Coeffs), stage2Coeffs)
        framePowerSum[i] = yL * yL + yR * yR
    }
    // Flush 6-sample group delay of 48-tap FIR so transients at the very end of short buffers are captured
    for (flush in 0 until 6) {
        tpHistL[tpHistPos] = 0.0
        tpHistR[tpHistPos] = 0.0
        val nextTpPos = (tpHistPos + 1) % 12
        val tpFlush = max(evaluateBs1770TruePeak4x(tpHistL, nextTpPos), evaluateBs1770TruePeak4x(tpHistR, nextTpPos))
        tpHistPos = nextTpPos
        if (tpFlush > maxTruePeak) maxTruePeak = tpFlush
    }

    val prefixEnergy = DoubleArray(numFrames + 1)
    for (i in 0 until numFrames) {
        prefixEnergy[i + 1] = prefixEnergy[i] + framePowerSum[i]
    }

    fun windowMeanPower(startFrame: Int, endFrameExclusive: Int): Double {
        val len = (endFrameExclusive - startFrame).coerceAtLeast(1)
        return (prefixEnergy[endFrameExclusive] - prefixEnergy[startFrame]) / len.toDouble()
    }

    fun powerToLufs(power: Double): Double =
        if (power <= 1e-14) -70.0 else (-0.691 + 10.0 * log10(power)).coerceIn(-70.0, 6.0)

    val momentaryWin = min(numFrames, (sr * 0.400).toInt().coerceAtLeast(1))
    val momentaryLufs = powerToLufs(windowMeanPower(numFrames - momentaryWin, numFrames))

    val shortTermWin = min(numFrames, sr * 3)
    val shortTermLufs = powerToLufs(windowMeanPower(numFrames - shortTermWin, numFrames))

    val blockSize = (sr * 0.400).toInt().coerceAtLeast(1)
    val hopSize = (sr * 0.100).toInt().coerceAtLeast(1)
    val blockEnergies = mutableListOf<Double>()

    if (numFrames < blockSize) {
        blockEnergies.add(windowMeanPower(0, numFrames))
    } else {
        var start = 0
        while (start + blockSize <= numFrames) {
            blockEnergies.add(windowMeanPower(start, start + blockSize))
            start += hopSize
        }
    }

    val absThresholdPower = 10.0.pow((-70.0 + 0.691) / 10.0)
    val absGated = blockEnergies.filter { it > absThresholdPower }

    val integratedLufs = if (absGated.isEmpty()) {
        -70.0
    } else {
        val meanAbsPower = absGated.average()
        val gammaAbs = -0.691 + 10.0 * log10(meanAbsPower)
        val relThresholdPower = 10.0.pow((gammaAbs - 10.0 + 0.691) / 10.0)
        val relGated = absGated.filter { it > relThresholdPower }
        if (relGated.isEmpty()) -70.0 else powerToLufs(relGated.average())
    }

    var shortTermMax = shortTermLufs
    val stBlocksLufs = mutableListOf<Double>()
    if (numFrames >= sr * 3) {
        val stLen = sr * 3
        var s = 0
        while (s + stLen <= numFrames) {
            val lufs = powerToLufs(windowMeanPower(s, s + stLen))
            if (lufs > shortTermMax) shortTermMax = lufs
            if (lufs > -70.0) stBlocksLufs.add(lufs)
            s += hopSize
        }
    } else if (shortTermLufs > -70.0) {
        stBlocksLufs.add(shortTermLufs)
    }

    val lra = computeLraFromShortTermBlocks(stBlocksLufs)

    val truePeakDbtp = if (maxTruePeak <= 1e-5) {
        -100.0f
    } else {
        (20.0 * log10(maxTruePeak)).coerceIn(-100.0, 12.0).toFloat()
    }

    return LoudnessMeterReading(
        momentaryLufs = momentaryLufs.toFloat(),
        shortTermLufs = shortTermLufs.toFloat(),
        shortTermMaxLufs = shortTermMax.toFloat(),
        loudnessRangeLu = lra.toFloat(),
        integratedLufs = integratedLufs.toFloat(),
        truePeakDbtp = truePeakDbtp,
        isPaused = false
    )
}

/**
 * Stateful sliding-window ITU-R BS.1770-4 analyzer for continuous real-time playback chunks (`32 ms`).
 * Maintains true `400 ms` Momentary (`M`), `3.0 s` Short-Term (`S`), Two-Stage Gated Integrated (`I`),
 * EBU Tech 3342 `LRA`, and 4x oversampled True Peak (`dBTP`) across consecutive chunks.
 */
internal fun FairlightDspEngine.updateRealtimeLoudnessBs1770Impl(
    interleavedStereo: FloatArray,
    sampleRate: Int
): LoudnessMeterReading {
    synchronized(realtimeLoudnessLock) {
        return realtimeLoudnessState.pushChunk(interleavedStereo, sampleRate)
    }
}

internal fun FairlightDspEngine.computeLraFromShortTermBlocks(stBlocksLufs: List<Double>): Double {
    if (stBlocksLufs.size < 2) return 0.0
    val absFiltered = stBlocksLufs.filter { it >= -70.0 }
    if (absFiltered.size < 2) return 0.0
    val meanLin = absFiltered.sumOf { 10.0.pow((it + 0.691) / 10.0) } / absFiltered.size.toDouble()
    val relGateLufs = (-0.691 + 10.0 * log10(meanLin.coerceAtLeast(1e-14))) - 20.0
    val relFiltered = absFiltered.filter { it >= relGateLufs }.sorted()
    if (relFiltered.size < 2) return 0.0
    val p10 = relFiltered[(relFiltered.size * 0.10).toInt().coerceIn(0, relFiltered.lastIndex)]
    val p95 = relFiltered[(relFiltered.size * 0.95).toInt().coerceIn(0, relFiltered.lastIndex)]
    return (p95 - p10).coerceAtLeast(0.0)
}

// =========================================================================
// FAIRLIGHT FX PARAMETER METADATA & DEFAULTS (ALL 14 PLUGINS)
// =========================================================================

internal fun FairlightDspEngine.getFxParameterSpecsImpl(pluginName: String): List<FairlightFxParamSpec> {
    val norm = pluginName.trim().lowercase(Locale.US)
    return when {
        norm.contains("reverb") -> listOf(
            FairlightFxParamSpec("roomSize", "Room Size", "%", 0f, 100f, 58f),
            FairlightFxParamSpec("decay", "Decay Time", "%", 5f, 98f, 52f),
            FairlightFxParamSpec("preDelayMs", "Pre-Delay", "ms", 0f, 150f, 18f),
            FairlightFxParamSpec("damping", "HF Damping", "%", 0f, 100f, 42f),
            FairlightFxParamSpec("mix", "Wet / Dry Mix", "%", 0f, 100f, 28f)
        )
        norm.contains("delay") -> listOf(
            FairlightFxParamSpec("delayMs", "Delay Time", "ms", 10f, 1500f, 280f),
            FairlightFxParamSpec("feedback", "Feedback", "%", 0f, 92f, 35f),
            FairlightFxParamSpec("lowCutHz", "Low Cut", "Hz", 20f, 800f, 110f),
            FairlightFxParamSpec("highCutHz", "High Cut", "Hz", 1500f, 18000f, 6500f),
            FairlightFxParamSpec("pingPong", "Ping-Pong Stereo", "%", 0f, 100f, 50f),
            FairlightFxParamSpec("mix", "Wet / Dry Mix", "%", 0f, 100f, 30f)
        )
        norm.contains("chorus") -> listOf(
            FairlightFxParamSpec("rateHz", "LFO Rate", "Hz", 0.1f, 5.0f, 0.85f),
            FairlightFxParamSpec("depth", "Depth", "%", 0f, 100f, 55f),
            FairlightFxParamSpec("delayMs", "Center Delay", "ms", 15f, 25f, 19f),
            FairlightFxParamSpec("mix", "Wet / Dry Mix", "%", 0f, 100f, 40f)
        )
        norm.contains("flanger") -> listOf(
            FairlightFxParamSpec("rateHz", "Sweep Rate", "Hz", 0.05f, 5.0f, 0.35f),
            FairlightFxParamSpec("depth", "Sweep Depth", "%", 0f, 100f, 70f),
            FairlightFxParamSpec("feedback", "Feedback", "%", -85f, 85f, 55f),
            FairlightFxParamSpec("mix", "Wet / Dry Mix", "%", 0f, 100f, 50f)
        )
        norm.contains("modulation") -> listOf(
            FairlightFxParamSpec("mode", "Mode (0=Phaser,1=Trem,2=Ring)", "", 0f, 2f, 0f),
            FairlightFxParamSpec("rateHz", "LFO Rate", "Hz", 0.1f, 12.0f, 1.2f),
            FairlightFxParamSpec("depth", "Depth", "%", 0f, 100f, 65f),
            FairlightFxParamSpec("feedback", "Resonance / Tone", "%", 0f, 90f, 45f),
            FairlightFxParamSpec("mix", "Wet / Dry Mix", "%", 0f, 100f, 50f)
        )
        norm.contains("de-esser") || norm.contains("deesser") -> listOf(
            FairlightFxParamSpec("freqHz", "Sibilance Freq", "Hz", 4000f, 9000f, 6400f),
            FairlightFxParamSpec("thresholdDb", "Threshold", "dB", -48f, 0f, -24f),
            FairlightFxParamSpec("amountDb", "Max Reduction", "dB", 0f, 24f, 10f),
            FairlightFxParamSpec("listen", "Sibilance Listen", "", 0f, 1f, 0f)
        )
        norm.contains("de-hummer") || norm.contains("dehummer") -> listOf(
            FairlightFxParamSpec("baseHz", "Mains Freq (50 / 60)", "Hz", 50f, 60f, 60f),
            FairlightFxParamSpec("harmonics", "Harmonics Count", "x", 1f, 5f, 5f),
            FairlightFxParamSpec("qFactor", "Notch Selectivity Q", "", 6f, 30f, 18f),
            FairlightFxParamSpec("amount", "Hum Attenuation", "%", 0f, 100f, 100f)
        )
        norm.contains("noise reduction") -> listOf(
            FairlightFxParamSpec("thresholdDb", "Noise Floor", "dB", -72f, -18f, -44f),
            FairlightFxParamSpec("reductionDb", "Reduction", "dB", 0f, 36f, 16f),
            FairlightFxParamSpec("learn", "Auto Learn Floor", "", 0f, 1f, 0f),
            FairlightFxParamSpec("attackMs", "Smoothing", "ms", 2f, 80f, 15f),
            FairlightFxParamSpec("mix", "Dry / Wet", "%", 0f, 100f, 100f)
        )
        norm.contains("dialogue processor") -> listOf(
            FairlightFxParamSpec("deRumbleHz", "De-Rumble HPF", "Hz", 30f, 160f, 80f),
            FairlightFxParamSpec("dePop", "De-Pop Amount", "%", 0f, 100f, 45f),
            FairlightFxParamSpec("compAmount", "Leveler / Comp", "%", 0f, 100f, 50f),
            FairlightFxParamSpec("deEss", "De-Esser", "%", 0f, 100f, 40f),
            FairlightFxParamSpec("presenceDb", "Presence / Warmth", "dB", -6f, 9f, 2.5f),
            FairlightFxParamSpec("outputDb", "Output Gain", "dB", -12f, 12f, 0f)
        )
        norm.contains("dialogue leveler") -> listOf(
            FairlightFxParamSpec("softness", "Softness", "%", 0f, 100f, 50f),
            FairlightFxParamSpec("bgReduction", "Background Reduction", "", 0f, 1f, 1f),
            FairlightFxParamSpec("outputDb", "Output Gain", "dB", -12f, 12f, 0f),
            FairlightFxParamSpec("mix", "Dry / Wet", "%", 0f, 100f, 100f)
        )
        norm.contains("voice isolation") -> listOf(
            FairlightFxParamSpec("amount", "Isolation Amount", "%", 0f, 100f, 75f),
            FairlightFxParamSpec("mix", "Dry / Wet", "%", 0f, 100f, 100f)
        )
        norm.contains("vocal channel") -> listOf(
            FairlightFxParamSpec("hpfHz", "High-Pass", "Hz", 20f, 250f, 85f),
            FairlightFxParamSpec("lowGainDb", "Warmth (150 Hz)", "dB", -12f, 12f, 1.5f),
            FairlightFxParamSpec("midGainDb", "Clarity (2.8 kHz)", "dB", -12f, 12f, 2.5f),
            FairlightFxParamSpec("airGainDb", "Air (10 kHz)", "dB", -12f, 12f, 2.0f),
            FairlightFxParamSpec("compAmount", "Opto Compression", "%", 0f, 100f, 45f),
            FairlightFxParamSpec("outputDb", "Output Trim", "dB", -12f, 12f, 0f)
        )
        norm.contains("multiband") -> listOf(
            FairlightFxParamSpec("thresholdDb", "Threshold", "dB", -45f, 0f, -20f),
            FairlightFxParamSpec("ratio", "Ratio", ":1", 1.2f, 12.0f, 3.5f),
            FairlightFxParamSpec("lowGainDb", "Low Band (<200Hz)", "dB", -12f, 12f, 1.0f),
            FairlightFxParamSpec("midGainDb", "Mid Band", "dB", -12f, 12f, 0.5f),
            FairlightFxParamSpec("highGainDb", "High Band (>2.8kHz)", "dB", -12f, 12f, 1.0f),
            FairlightFxParamSpec("mix", "Parallel Mix", "%", 0f, 100f, 100f)
        )
        norm.contains("compressor") -> listOf(
            FairlightFxParamSpec("thresholdDb", "Threshold", "dB", -48f, 0f, -18f),
            FairlightFxParamSpec("ratio", "Ratio", ":1", 1.0f, 20.0f, 4.0f),
            FairlightFxParamSpec("attackMs", "Attack", "ms", 0.5f, 200f, 10f),
            FairlightFxParamSpec("releaseMs", "Release", "ms", 10f, 1000f, 120f),
            FairlightFxParamSpec("kneeDb", "Soft Knee", "dB", 0f, 24f, 6f),
            FairlightFxParamSpec("makeUpGainDb", "Make-Up Gain", "dB", -12f, 24f, 2f),
            FairlightFxParamSpec("mix", "Parallel Mix", "%", 0f, 100f, 100f)
        )
        norm.contains("limiter") -> listOf(
            FairlightFxParamSpec("driveDb", "Input Drive", "dB", 0f, 18f, 2.0f),
            FairlightFxParamSpec("ceilingDb", "True Peak Ceiling", "dB", -12f, 0f, -1.0f),
            FairlightFxParamSpec("releaseMs", "Release", "ms", 10f, 400f, 65f)
        )
        norm.contains("soft clipper") || norm.contains("clipper") -> listOf(
            FairlightFxParamSpec("driveDb", "Drive", "dB", 0f, 24f, 6.0f),
            FairlightFxParamSpec("ceilingDb", "Output Ceiling", "dB", -12f, 0f, -0.5f),
            FairlightFxParamSpec("shape", "Curve (0=Tanh,1=Cubic)", "", 0f, 1f, 0f),
            FairlightFxParamSpec("mix", "Wet / Dry Mix", "%", 0f, 100f, 100f)
        )
        norm.contains("stereo fixer") -> listOf(
            FairlightFxParamSpec("width", "Stereo Width", "%", 0f, 200f, 100f),
            FairlightFxParamSpec("monoBass", "Mono Bass < 120 Hz", "", 0f, 1f, 0f),
            FairlightFxParamSpec("swapLR", "Swap L / R", "", 0f, 1f, 0f),
            FairlightFxParamSpec("invertL", "Phase Invert L", "", 0f, 1f, 0f),
            FairlightFxParamSpec("invertR", "Phase Invert R", "", 0f, 1f, 0f)
        )
        else -> listOf(
            FairlightFxParamSpec("gainDb", "Gain", "dB", -24f, 24f, 0f),
            FairlightFxParamSpec("mix", "Mix", "%", 0f, 100f, 100f)
        )
    }
}

internal fun FairlightDspEngine.defaultParametersForFxImpl(pluginName: String): Map<String, Float> {
    return getFxParameterSpecs(pluginName).associate { it.key to it.defaultVal }
}

// =========================================================================
// SOUND LIBRARY SYNTHESIZER & WAV WRITER (PLAYABLE FAIRLIGHT SFX LIBRARY)
// =========================================================================

internal fun FairlightDspEngine.synthesizeSoundLibrarySfxStereo48kImpl(
    sfxNameOrId: String,
    durationSec: Float = 1.8f,
    sampleRate: Int = 48000
): FloatArray {
    val sr = sampleRate.coerceAtLeast(8000)
    val frames = (durationSec.coerceIn(0.4f, 8.0f) * sr).roundToInt().coerceAtLeast(1024)
    val out = FloatArray(frames * 2)
    val norm = sfxNameOrId.lowercase(Locale.US)
    var rng = (sfxNameOrId.hashCode().toLong() and 0x7FFFFFFFL) xor 0x5DEECE66DL
    fun nextNoise(): Double {
        rng = (rng * 25214903917L + 11L) and ((1L shl 48) - 1L)
        return ((rng ushr 16).toInt().toDouble() / 2147483648.0) - 1.0
    }

    var lpL = 0.0
    var lpR = 0.0
    var phase = 0.0

    for (i in 0 until frames) {
        val t = i.toDouble() / sr.toDouble()
        val progress = i.toDouble() / frames.toDouble()
        val fadeEnv = min(1.0, min(t * 25.0, (1.0 - progress) * 14.0)).coerceAtLeast(0.0)
        var sL: Double
        var sR: Double

        when {
            norm.contains("footstep") -> {
                // 4 crisp wood footsteps spaced evenly
                val stepPhase = (t * 2.2) % 1.0
                val hitEnv = exp(-stepPhase * 32.0)
                val thud = sin(2.0 * PI * (125.0 - 55.0 * stepPhase) * stepPhase) * hitEnv
                val woodClick = nextNoise() * exp(-stepPhase * 95.0) * 0.55
                val v = (thud * 0.55 + woodClick) * 0.52
                val panShift = if (((t * 2.2).toInt() and 1) == 0) 0.85 else 1.15
                sL = v * panShift
                sR = v * (2.0 - panShift)
            }
            norm.contains("whoosh") || norm.contains("transition") -> {
                // Swept resonant sub + air whoosh peaking at center
                val bell = sin(PI * progress).pow(2.2)
                val sweepHz = 90.0 + 1800.0 * bell
                val alpha = (2.0 * PI * sweepHz / sr.toDouble()).coerceIn(0.005, 0.65)
                lpL += alpha * (nextNoise() - lpL)
                lpR += alpha * (nextNoise() - lpR)
                phase += 2.0 * PI * (55.0 + 75.0 * bell) / sr.toDouble()
                val sub = sin(phase) * bell * 0.45
                val pan = progress * 2.0 - 1.0 // sweeps Left -> Right!
                val gL = cos((pan + 1.0) * PI * 0.25)
                val gR = sin((pan + 1.0) * PI * 0.25)
                sL = (lpL * 1.4 + sub) * bell * gL * 0.75
                sR = (lpR * 1.4 + sub) * bell * gR * 0.75
            }
            norm.contains("impact") || norm.contains("boom") -> {
                val decay = exp(-t * 3.2)
                val freq = 38.0 + 95.0 * exp(-t * 18.0)
                phase += 2.0 * PI * freq / sr.toDouble()
                val transient = nextNoise() * exp(-t * 50.0) * 0.5
                val body = tanh((sin(phase) * 1.6 + transient) * decay) * 0.65
                sL = body
                sR = body * 0.98
            }
            norm.contains("beep") || norm.contains("telemetry") || norm.contains("sci") -> {
                val noteIdx = (t * 8.0).toInt()
                val freqs = doubleArrayOf(880.0, 1320.0, 1046.5, 1760.0, 1174.6, 1567.9)
                val f = freqs[noteIdx % freqs.size]
                val gate = if (((t * 8.0) % 1.0) < 0.68) 1.0 else 0.0
                phase += 2.0 * PI * f / sr.toDouble()
                val v = sin(phase) * gate * 0.28
                sL = v * 0.9
                sR = v * 1.0
            }
            norm.contains("rain") || norm.contains("weather") -> {
                lpL += 0.28 * (nextNoise() - lpL)
                lpR += 0.28 * (nextNoise() - lpR)
                val drop = if ((i % 680) < 18) sin(2.0 * PI * 2400.0 * t) * 0.12 else 0.0
                sL = lpL * 0.30 + drop
                sR = lpR * 0.30 + drop * 0.6
            }
            norm.contains("city") -> {
                lpL += 0.035 * (nextNoise() - lpL)
                lpR += 0.035 * (nextNoise() - lpR)
                val distantTraffic = 0.08 * sin(2.0 * PI * (68.0 + 8.0 * sin(t * 0.9)) * t)
                sL = lpL * 0.38 + distantTraffic
                sR = lpR * 0.38 + distantTraffic * 0.92
            }
            else -> {
                // Warm low-level studio Room Tone
                lpL += 0.02 * (nextNoise() - lpL)
                lpR += 0.02 * (nextNoise() - lpR)
                sL = lpL * 0.16 + 0.015 * sin(2.0 * PI * 60.0 * t)
                sR = lpR * 0.16 + 0.015 * sin(2.0 * PI * 60.0 * t + 0.3)
            }
        }

        out[i * 2] = (sL * fadeEnv).toFloat().coerceIn(-0.98f, 0.98f)
        out[i * 2 + 1] = (sR * fadeEnv).toFloat().coerceIn(-0.98f, 0.98f)
    }
    return out
}


// INTERNAL STATEFUL DSP STRUCTURES & STAGE PROCESSORS
// =========================================================================

internal data class OnePoleCoeffs(
    val b0: Double,
    val b1: Double,
    val a1: Double
)

internal data class BiquadCoeffs(
    val b0: Double,
    val b1: Double,
    val b2: Double,
    val a1: Double,
    val a2: Double
)

internal data class BandFilterCascade(
    val onePole: OnePoleCoeffs?,
    val biquads: List<BiquadCoeffs>
)

internal class OnePoleState {
    var x1: Double = 0.0
    var y1: Double = 0.0

    fun reset() {
        x1 = 0.0
        y1 = 0.0
    }

    fun process(x: Double, c: OnePoleCoeffs): Double {
        val y = c.b0 * x + c.b1 * x1 - c.a1 * y1
        x1 = if (!x.isFinite() || abs(x) < 1e-30) 0.0 else x
        y1 = if (!y.isFinite() || abs(y) < 1e-30) 0.0 else y
        return y1
    }
}

/** Direct Form II Transposed biquad state — click-free under live parameter automation/drag. */
internal class BiquadDf2TState {
    var z1: Double = 0.0
    var z2: Double = 0.0

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    fun process(x: Double, c: BiquadCoeffs): Double {
        val y = c.b0 * x + z1
        z1 = c.b1 * x - c.a1 * y + z2
        z2 = c.b2 * x - c.a2 * y
        if (!z1.isFinite() || abs(z1) < 1e-30) z1 = 0.0
        if (!z2.isFinite() || abs(z2) < 1e-30) z2 = 0.0
        return if (y.isFinite()) y else 0.0
    }
}

internal class EqBandStateSlot {
    val onePoleL = OnePoleState()
    val onePoleR = OnePoleState()
    val biquad1L = BiquadDf2TState()
    val biquad1R = BiquadDf2TState()
    val biquad2L = BiquadDf2TState()
    val biquad2R = BiquadDf2TState()

    fun reset() {
        onePoleL.reset()
        onePoleR.reset()
        biquad1L.reset()
        biquad1R.reset()
        biquad2L.reset()
        biquad2R.reset()
    }
}

internal class InsertSlotDspState(sampleRate: Int) {
    // Delay / Pre-Delay circular lines (up to 2.0s)
    val maxDelaySamples = (sampleRate * 2).coerceIn(8192, 192_000)
    val delayBufL = FloatArray(maxDelaySamples)
    val delayBufR = FloatArray(maxDelaySamples)
    var delayWritePos = 0
    var fbLpL = 0.0
    var fbLpR = 0.0
    var fbHpL = 0.0
    var fbHpR = 0.0

    // Schroeder / Freeverb 4 parallel comb + 2 series allpass per channel (scaled to sampleRate)
    private val srScale = sampleRate.toDouble() / 44100.0
    val combLengthsL = intArrayOf(
        (1116 * srScale).roundToInt().coerceAtLeast(64),
        (1188 * srScale).roundToInt().coerceAtLeast(64),
        (1277 * srScale).roundToInt().coerceAtLeast(64),
        (1356 * srScale).roundToInt().coerceAtLeast(64)
    )
    val combLengthsR = intArrayOf(
        ((1116 + 23) * srScale).roundToInt().coerceAtLeast(64),
        ((1188 + 23) * srScale).roundToInt().coerceAtLeast(64),
        ((1277 + 23) * srScale).roundToInt().coerceAtLeast(64),
        ((1356 + 23) * srScale).roundToInt().coerceAtLeast(64)
    )
    val combBufsL = Array(4) { FloatArray(combLengthsL[it]) }
    val combBufsR = Array(4) { FloatArray(combLengthsR[it]) }
    val combIdxL = IntArray(4)
    val combIdxR = IntArray(4)
    val combDampL = DoubleArray(4)
    val combDampR = DoubleArray(4)

    val apLengthsL = intArrayOf(
        (556 * srScale).roundToInt().coerceAtLeast(32),
        (441 * srScale).roundToInt().coerceAtLeast(32)
    )
    val apLengthsR = intArrayOf(
        ((556 + 23) * srScale).roundToInt().coerceAtLeast(32),
        ((441 + 23) * srScale).roundToInt().coerceAtLeast(32)
    )
    val apBufsL = Array(2) { FloatArray(apLengthsL[it]) }
    val apBufsR = Array(2) { FloatArray(apLengthsR[it]) }
    val apIdxL = IntArray(2)
    val apIdxR = IntArray(2)

    // LFO & Allpass Phaser states
    var lfoPhase = 0.0
    val phaserStagesL = DoubleArray(4)
    val phaserStagesR = DoubleArray(4)
    var phaserLastL = 0.0
    var phaserLastR = 0.0

    // Biquad banks for De-Esser, De-Hummer (5 harmonics), Vocal/Dialogue EQ, Multiband & NR crossovers
    val biquadsL = Array(8) { BiquadDf2TState() }
    val biquadsR = Array(8) { BiquadDf2TState() }

    // Envelope followers & adaptive noise floor estimates
    var env1 = 0.0
    var env2 = 0.0
    var env3 = 0.0
    var floor1 = 0.001
    var floor2 = 0.001
    var floor3 = 0.001

    // Lookahead brickwall True-Peak limiter ring buffer (64 stereo frames + 12-tap FIR history)
    val lookaheadFrames = 64
    val lookaheadL = FloatArray(lookaheadFrames)
    val lookaheadR = FloatArray(lookaheadFrames)
    val lookaheadPeak = FloatArray(lookaheadFrames)
    var lookaheadPos = 0
    var limGain = 1.0
    val limTpHistL = DoubleArray(12)
    val limTpHistR = DoubleArray(12)
    var limTpHistPos = 0

    // Persistent 4x Soft Clipper boundary state
    var softClipPrevL = 0.0
    var softClipPrevR = 0.0
    var softClipHasPrev = false

    // Stateful Voice Isolation & Dialogue Leveler slot state / 音声分離・ダイアログレベラー用スロット状態
    val voiceDialogState = VoiceDialogDspState().also { it.reset(sampleRate) }
}


/**
 * Precomputes per-chunk bandpass coefficients and envelope alphas for per-clip Voice Isolation & Dialogue Leveler.
 * クリップ単位の Voice Isolation / Dialogue Leveler 用バンドパス係数および包絡線時定数を事前計算します。
 */
internal fun FairlightDspEngine.acquireClipVoiceDialogProcessorImpl(
    clipKey: String,
    sampleRate: Int,
    voiceIsolationEnabled: Boolean,
    voiceIsolationAmount: Int,
    dialogueLevelerEnabled: Boolean,
    dialogueLevelerBgReduction: Boolean,
    dialogueLevelerSoftness: Float,
    dialogueLevelerOutputGainDb: Float,
    dspSession: DspRenderSession? = null
): ClipVoiceDialogProcessor? {
    val isoAmt = if (voiceIsolationEnabled) voiceIsolationAmount.coerceIn(0, 100) else 0
    if (isoAmt <= 0 && !dialogueLevelerEnabled) return null

    val sr = sampleRate.coerceAtLeast(8000)
    val vdMap = dspSession?.clipVoiceDialogStates ?: clipVoiceDialogStates
    val st = vdMap.computeIfAbsent(clipKey) { VoiceDialogDspState() }
    synchronized(st) {
        if (st.sampleRate != sr) {
            st.reset(sr)
        }
    }
    val srD = sr.toDouble()
    val hp110 = computeRbjHighPass(110.0, 0.70710678, srD)
    val lp7500 = computeRbjLowPass(7500.0, 0.70710678, srD)
    val isoWet = (isoAmt / 100.0).coerceIn(0.0, 1.0)
    val isoAttCoeff = exp(-1.0 / (0.005 * srD))     // ~5 ms RMS attack
    val isoRelCoeff = exp(-1.0 / (0.110 * srD))     // ~110 ms RMS release
    val isoGainSmooth = exp(-1.0 / (0.0035 * srD))  // ~3.5 ms click-free gain smoothing
    val isoOpenThresh = 0.0045 + 0.014 * isoWet
    val isoCloseThresh = isoOpenThresh * 0.67       // ~3.5 dB hysteresis floor
    val isoMinFloorGain = (1.0 - 0.90 * isoWet).coerceIn(0.08, 1.0)

    val soft01 = (if (dialogueLevelerSoftness.isFinite()) dialogueLevelerSoftness else 50f).coerceIn(0f, 100f) / 100.0
    val levExponent = 0.78 - 0.30 * soft01
    val levShortAlpha = exp(-1.0 / (0.040 * srD))   // ~40 ms short speech syllable RMS
    val levPhraseAlpha = exp(-1.0 / (0.300 * srD))  // ~300 ms phrase RMS
    val levGainTauSec = 0.035 + 0.145 * soft01
    val levGainSmooth = exp(-1.0 / (levGainTauSec * srD))
    val levOutLin = dbToLinear(
        (if (dialogueLevelerOutputGainDb.isFinite()) dialogueLevelerOutputGainDb else 0f).coerceIn(-12f, 12f)
    ).toDouble()

    return ClipVoiceDialogProcessor(
        state = st,
        hp110 = hp110,
        lp7500 = lp7500,
        isoWet = isoWet,
        isoAttCoeff = isoAttCoeff,
        isoRelCoeff = isoRelCoeff,
        isoGainSmoothCoeff = isoGainSmooth,
        isoOpenThresh = isoOpenThresh,
        isoCloseThresh = isoCloseThresh,
        isoMinFloorGain = isoMinFloorGain,
        levelerEnabled = dialogueLevelerEnabled,
        levelerBgReduction = dialogueLevelerBgReduction,
        levelerExponent = levExponent,
        levelerShortAlpha = levShortAlpha,
        levelerPhraseAlpha = levPhraseAlpha,
        levelerGainSmooth = levGainSmooth,
        levelerOutLin = levOutLin
    )
}

internal fun FairlightDspEngine.applyVoiceIsolationAndDialogueLevelerBuffer(
    buf: FloatArray,
    numFrames: Int,
    sr: Int,
    voiceIsolationEnabled: Boolean,
    voiceIsolationAmount: Int,
    dialogueLevelerEnabled: Boolean,
    dialogueLevelerBgReduction: Boolean,
    dialogueLevelerSoftness: Float,
    dialogueLevelerOutputGainDb: Float,
    vdState: VoiceDialogDspState
) {
    val isoAmt = if (voiceIsolationEnabled) voiceIsolationAmount.coerceIn(0, 100) else 0
    if (isoAmt <= 0 && !dialogueLevelerEnabled) return
    if (vdState.sampleRate != sr) {
        vdState.reset(sr)
    }
    val srD = sr.toDouble()
    val hp110 = computeRbjHighPass(110.0, 0.70710678, srD)
    val lp7500 = computeRbjLowPass(7500.0, 0.70710678, srD)
    val isoWet = (isoAmt / 100.0).coerceIn(0.0, 1.0)
    val isoAttCoeff = exp(-1.0 / (0.005 * srD))
    val isoRelCoeff = exp(-1.0 / (0.110 * srD))
    val isoGainSmooth = exp(-1.0 / (0.0035 * srD))
    val isoOpenThresh = 0.0045 + 0.014 * isoWet
    val isoCloseThresh = isoOpenThresh * 0.67
    val isoMinFloorGain = (1.0 - 0.90 * isoWet).coerceIn(0.08, 1.0)

    val soft01 = (if (dialogueLevelerSoftness.isFinite()) dialogueLevelerSoftness else 50f).coerceIn(0f, 100f) / 100.0
    val levExponent = 0.78 - 0.30 * soft01
    val levShortAlpha = exp(-1.0 / (0.040 * srD))
    val levPhraseAlpha = exp(-1.0 / (0.300 * srD))
    val levGainTauSec = 0.035 + 0.145 * soft01
    val levGainSmooth = exp(-1.0 / (levGainTauSec * srD))
    val levOutLin = dbToLinear(
        (if (dialogueLevelerOutputGainDb.isFinite()) dialogueLevelerOutputGainDb else 0f).coerceIn(-12f, 12f)
    ).toDouble()

    val scratch = FloatArray(2)
    for (f in 0 until numFrames) {
        val idxL = f * 2
        val idxR = idxL + 1
        processVoiceAndLevelerFrame(
            xL = buf[idxL].toDouble(),
            xR = buf[idxR].toDouble(),
            st = vdState,
            hp110 = hp110,
            lp7500 = lp7500,
            isoWet = isoWet,
            isoAttCoeff = isoAttCoeff,
            isoRelCoeff = isoRelCoeff,
            isoGainSmoothCoeff = isoGainSmooth,
            isoOpenThresh = isoOpenThresh,
            isoCloseThresh = isoCloseThresh,
            isoMinFloorGain = isoMinFloorGain,
            levelerEnabled = dialogueLevelerEnabled,
            levelerBgReduction = dialogueLevelerBgReduction,
            levelerExponent = levExponent,
            levelerShortAlpha = levShortAlpha,
            levelerPhraseAlpha = levPhraseAlpha,
            levelerGainSmooth = levGainSmooth,
            levelerOutLin = levOutLin,
            outLR = scratch
        )
        buf[idxL] = scratch[0]
        buf[idxR] = scratch[1]
    }
}

internal fun FairlightDspEngine.processVoiceAndLevelerFrame(
    xL: Double,
    xR: Double,
    st: VoiceDialogDspState,
    hp110: BiquadCoeffs,
    lp7500: BiquadCoeffs,
    isoWet: Double,
    isoAttCoeff: Double,
    isoRelCoeff: Double,
    isoGainSmoothCoeff: Double,
    isoOpenThresh: Double,
    isoCloseThresh: Double,
    isoMinFloorGain: Double,
    levelerEnabled: Boolean,
    levelerBgReduction: Boolean,
    levelerExponent: Double,
    levelerShortAlpha: Double,
    levelerPhraseAlpha: Double,
    levelerGainSmooth: Double,
    levelerOutLin: Double,
    outLR: FloatArray
) {
    var yL = xL
    var yR = xR

    // 1. Stateful Voice Isolation: 2nd-order vocal presence bandpass (~110 Hz HPF + ~7.5 kHz LPF)
    //    + smooth RMS envelope expander (~5 ms attack, ~110 ms release, hysteresis floor — zero zero-crossing distortion)
    if (isoWet > 0.001) {
        val bpL = st.voiceLpL.process(st.voiceHpL.process(yL, hp110), lp7500)
        val bpR = st.voiceLpR.process(st.voiceHpR.process(yR, hp110), lp7500)
        val instPow = 0.5 * (bpL * bpL + bpR * bpR)
        st.voiceRmsPower = if (instPow > st.voiceRmsPower) {
            isoAttCoeff * st.voiceRmsPower + (1.0 - isoAttCoeff) * instPow
        } else {
            isoRelCoeff * st.voiceRmsPower + (1.0 - isoRelCoeff) * instPow
        }
        val rmsEnv = sqrt(st.voiceRmsPower.coerceAtLeast(0.0))
        if (rmsEnv >= isoOpenThresh) {
            st.voiceGateOpen = true
        } else if (rmsEnv <= isoCloseThresh) {
            st.voiceGateOpen = false
        }
        val effThresh = if (st.voiceGateOpen) isoCloseThresh else isoOpenThresh
        val targetExpGain = if (rmsEnv >= effThresh || effThresh <= 1e-7) {
            1.0
        } else {
            val r = (rmsEnv / effThresh).coerceIn(0.0, 1.0)
            val smoothStep = r * r * (3.0 - 2.0 * r)
            isoMinFloorGain + (1.0 - isoMinFloorGain) * smoothStep
        }
        st.voiceSmoothedGain = isoGainSmoothCoeff * st.voiceSmoothedGain + (1.0 - isoGainSmoothCoeff) * targetExpGain
        val isoL = bpL * st.voiceSmoothedGain
        val isoR = bpR * st.voiceSmoothedGain
        yL = yL * (1.0 - isoWet) + isoL * isoWet
        yR = yR * (1.0 - isoWet) + isoR * isoWet
    }

    // 2. Stateful Dialogue Leveler: dual-window RMS speech envelope rider (~40 ms shortRMS, ~300 ms phraseRMS)
    //    riding toward -18 dBFS (0.125f) within [0.45x .. 2.4x] with bgReduction noise-floor guard & outputGainDb
    if (levelerEnabled) {
        val instPow = 0.5 * (yL * yL + yR * yR)
        st.shortRmsPower = levelerShortAlpha * st.shortRmsPower + (1.0 - levelerShortAlpha) * instPow
        st.phraseRmsPower = levelerPhraseAlpha * st.phraseRmsPower + (1.0 - levelerPhraseAlpha) * instPow

        val shortRms = sqrt(st.shortRmsPower.coerceAtLeast(1e-12))
        val phraseRms = sqrt(st.phraseRmsPower.coerceAtLeast(1e-12))
        val detRms = max(0.35 * shortRms + 0.65 * phraseRms, shortRms * 0.85)

        val targetSpeechRms = 0.125 // -18 dBFS speech target
        var desiredGain = if (detRms > 1e-4) {
            (targetSpeechRms / detRms).pow(levelerExponent).coerceIn(0.45, 2.40)
        } else {
            1.0
        }

        if (desiredGain > 1.0) {
            if (levelerBgReduction) {
                // Suppress upward gain boost when shortRMS < noiseFloor (~ -42.5 dBFS) so room tone/breaths aren't boosted
                val noiseFloor = 0.0075
                val speechGate = ((shortRms - noiseFloor * 0.5) / noiseFloor).coerceIn(0.0, 1.0)
                val gateSmooth = speechGate * speechGate * (3.0 - 2.0 * speechGate)
                desiredGain = 1.0 + (desiredGain - 1.0) * gateSmooth
            } else if (shortRms < 0.0012) {
                // Guard true silence even when bgReduction is off
                val silGate = (shortRms / 0.0012).coerceIn(0.0, 1.0)
                desiredGain = 1.0 + (desiredGain - 1.0) * silGate
            }
        }

        st.levelerGain = (levelerGainSmooth * st.levelerGain + (1.0 - levelerGainSmooth) * desiredGain)
            .coerceIn(0.45, 2.40)
        val totalGain = st.levelerGain * levelerOutLin
        yL *= totalGain
        yR *= totalGain
    }

    outLR[0] = if (yL.isFinite()) yL.toFloat() else 0f
    outLR[1] = if (yR.isFinite()) yR.toFloat() else 0f
}

internal class VoiceDialogDspState {
    var sampleRate: Int = 48000
    val voiceHpL = BiquadDf2TState()
    val voiceHpR = BiquadDf2TState()
    val voiceLpL = BiquadDf2TState()
    val voiceLpR = BiquadDf2TState()
    var voiceRmsPower: Double = 0.0
    var voiceGateOpen: Boolean = false
    var voiceSmoothedGain: Double = 1.0

    var shortRmsPower: Double = 0.0
    var phraseRmsPower: Double = 0.0
    var levelerGain: Double = 1.0

    fun reset(sr: Int = 48000) {
        sampleRate = sr
        voiceHpL.reset()
        voiceHpR.reset()
        voiceLpL.reset()
        voiceLpR.reset()
        voiceRmsPower = 0.0
        voiceGateOpen = false
        voiceSmoothedGain = 1.0
        shortRmsPower = 0.0
        phraseRmsPower = 0.0
        levelerGain = 1.0
    }
}

internal class AutoDuckDspState {
    var envLinear: Double = 0.0
    var holdSamplesRemaining: Int = 0
}

internal class StripDspState {
    var lastSampleRate: Int = 48000
    var lastEffectsOrder: List<FairlightStageBlock> = emptyList()

    // Persistent Track-level Voice Isolation & Dialogue Leveler state
    val voiceDialogState = VoiceDialogDspState()

    // 6 EQ bands persistent filter cascades
    val eqSlots = Array(8) { EqBandStateSlot() }

    // Dynamics persistent envelope state
    var dynEnvLinear: Double = 0.0
    var dynSelfEnvLinear: Double = 0.0
    var dynHoldSamplesRemaining: Int = 0
    var dynWasCompressing: Boolean = false
    var dynLimiterGain: Double = 1.0
    @Volatile var lastGainReductionDb: Float = 0f

    // Per-insert FX state keyed by effect instance ID
    val insertStates = HashMap<String, InsertSlotDspState>()

    // 3D Panner LFE <120 Hz low-pass & Binaural ITD/ILD delay line
    val lfeLpState = BiquadDf2TState()
    val binauralDelayL = FloatArray(128)
    val binauralDelayR = FloatArray(128)
    var binauralWritePos = 0
    var binauralShadowL = 0f
    var binauralShadowR = 0f

    fun resetForConfig(sr: Int, order: List<FairlightStageBlock>) {
        lastSampleRate = sr
        lastEffectsOrder = order.toList()
        voiceDialogState.reset(sr)
        for (slot in eqSlots) slot.reset()
        dynEnvLinear = 0.0
        dynSelfEnvLinear = 0.0
        dynHoldSamplesRemaining = 0
        dynWasCompressing = false
        dynLimiterGain = 1.0
        lastGainReductionDb = 0f
        insertStates.clear()
        lfeLpState.reset()
        binauralDelayL.fill(0f)
        binauralDelayR.fill(0f)
        binauralWritePos = 0
        binauralShadowL = 0f
        binauralShadowR = 0f
    }
}

/**
 * Stateful 100ms-subblock ITU-R BS.1770-4 K-weighted loudness & 4x True Peak accumulator.
 * 100ms サブブロック単位で K 重み付けラウドネスおよび 4 倍 True Peak を連続集計する状態クラス。
 */
internal class RealtimeBs1770State {
    private var sampleRate = 48000
    private var stage1Coeffs = BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
    private var stage2Coeffs = BiquadCoeffs(1.0, 0.0, 0.0, 0.0, 0.0)
    private val s1L = BiquadDf2TState()
    private val s2L = BiquadDf2TState()
    private val s1R = BiquadDf2TState()
    private val s2R = BiquadDf2TState()
    private val tpHistL = DoubleArray(12)
    private val tpHistR = DoubleArray(12)
    private var tpHistPos = 0

    // 100ms sub-block accumulator
    private var subBlockTargetFrames = 4800
    private var currentSubSumPower = 0.0
    private var currentSubFrames = 0

    // Ring of recent 30 x 100ms sub-blocks (3.0s Short-Term, last 4 = 400ms Momentary)
    private val subBlockRing = DoubleArray(30)
    private var subBlockWriteIdx = 0
    private var subBlocksCount = 0

    // Gated Integrated & LRA history (400ms blocks pushed every 100ms)
    private val gatingBlocks400ms = ArrayList<Double>(2048)
    private val shortTermBlocksLufs = ArrayList<Double>(1024)
    private var shortTermMaxLufs = -70.0
    private var maxTruePeakLinear = 0.0

    init {
        configureSampleRate(48000)
    }

    private fun configureSampleRate(sr: Int) {
        sampleRate = sr.coerceAtLeast(8000)
        val (c1, c2) = FairlightDspEngine.computeBs1770KWeightingCoeffs(sampleRate)
        stage1Coeffs = c1
        stage2Coeffs = c2
        subBlockTargetFrames = (sampleRate / 10).coerceAtLeast(100)
    }

    fun resetFilterStateOnSeek() {
        s1L.reset(); s2L.reset(); s1R.reset(); s2R.reset()
        tpHistL.fill(0.0)
        tpHistR.fill(0.0)
        tpHistPos = 0
        currentSubSumPower = 0.0
        currentSubFrames = 0
    }

    fun reset() {
        resetFilterStateOnSeek()
        subBlockRing.fill(0.0)
        subBlockWriteIdx = 0
        subBlocksCount = 0
        gatingBlocks400ms.clear()
        shortTermBlocksLufs.clear()
        shortTermMaxLufs = -70.0
        maxTruePeakLinear = 0.0
    }

    fun pushChunk(interleavedStereo: FloatArray, sr: Int): LoudnessMeterReading {
        val safeSr = sr.coerceAtLeast(8000)
        if (safeSr != sampleRate) {
            reset()
            configureSampleRate(safeSr)
        }
        val numFrames = interleavedStereo.size / 2
        if (numFrames <= 0) return snapshot()

        for (i in 0 until numFrames) {
            val rawL = interleavedStereo[i * 2].toDouble()
            val rawR = interleavedStereo[i * 2 + 1].toDouble()
            val xL = if (rawL.isFinite()) rawL else 0.0
            val xR = if (rawR.isFinite()) rawR else 0.0

            val pk = max(abs(xL), abs(xR))
            if (pk > maxTruePeakLinear) maxTruePeakLinear = pk
            tpHistL[tpHistPos] = xL
            tpHistR[tpHistPos] = xR
            val nextTpPos = (tpHistPos + 1) % 12
            val tpL = FairlightDspEngine.evaluateBs1770TruePeak4x(tpHistL, nextTpPos)
            val tpR = FairlightDspEngine.evaluateBs1770TruePeak4x(tpHistR, nextTpPos)
            tpHistPos = nextTpPos
            val pkInter = max(tpL, tpR)
            if (pkInter > maxTruePeakLinear) maxTruePeakLinear = pkInter

            val yL = s2L.process(s1L.process(xL, stage1Coeffs), stage2Coeffs)
            val yR = s2R.process(s1R.process(xR, stage1Coeffs), stage2Coeffs)
            currentSubSumPower += (yL * yL + yR * yR)
            currentSubFrames++

            if (currentSubFrames >= subBlockTargetFrames) {
                val meanSubPower = currentSubSumPower / currentSubFrames.toDouble()
                subBlockRing[subBlockWriteIdx] = meanSubPower
                subBlockWriteIdx = (subBlockWriteIdx + 1) % 30
                if (subBlocksCount < 30) subBlocksCount++
                currentSubSumPower = 0.0
                currentSubFrames = 0

                // Every 100ms step once at least 400ms (4 sub-blocks) accumulated, record gating block
                if (subBlocksCount >= 4) {
                    val mPower = recentSubBlocksMean(4)
                    if (gatingBlocks400ms.size >= 36_000) {
                        gatingBlocks400ms.removeAt(0)
                    }
                    gatingBlocks400ms.add(mPower)
                }
                if (subBlocksCount >= 30) {
                    val stPower = recentSubBlocksMean(30)
                    val stLufs = powerToLufs(stPower)
                    if (stLufs > shortTermMaxLufs) shortTermMaxLufs = stLufs
                    if (stLufs > -70.0) {
                        if (shortTermBlocksLufs.size >= 18_000) {
                            shortTermBlocksLufs.removeAt(0)
                        }
                        shortTermBlocksLufs.add(stLufs)
                    }
                }
            }
        }
        return snapshot()
    }

    private fun recentSubBlocksMean(wantedCount: Int): Double {
        val count = min(wantedCount, subBlocksCount)
        if (count <= 0) {
            return if (currentSubFrames > 0) currentSubSumPower / currentSubFrames.toDouble() else 0.0
        }
        var sum = 0.0
        for (k in 0 until count) {
            val idx = (subBlockWriteIdx - 1 - k + 30) % 30
            sum += subBlockRing[idx]
        }
        // Include partial in-flight sub-block weighted proportionally for ultra-responsive 32ms updates
        if (currentSubFrames > 0 && count < wantedCount) {
            val totalFrames = count * subBlockTargetFrames + currentSubFrames
            return (sum * subBlockTargetFrames + currentSubSumPower) / totalFrames.toDouble()
        }
        return sum / count.toDouble()
    }

    private fun powerToLufs(power: Double): Double =
        if (power <= 1e-14) -70.0 else (-0.691 + 10.0 * log10(power)).coerceIn(-70.0, 6.0)

    private fun snapshot(): LoudnessMeterReading {
        val mPower = recentSubBlocksMean(4)
        val stPower = recentSubBlocksMean(30)
        val mLufs = powerToLufs(mPower)
        val stLufs = powerToLufs(stPower)
        if (stLufs > shortTermMaxLufs && (subBlocksCount > 0 || currentSubFrames > 0)) {
            shortTermMaxLufs = stLufs
        }

        val absThresholdPower = 10.0.pow((-70.0 + 0.691) / 10.0)
        val integrated = if (gatingBlocks400ms.isEmpty()) {
            if (mPower > absThresholdPower) mLufs else -70.0
        } else {
            val absGated = gatingBlocks400ms.filter { it > absThresholdPower }
            if (absGated.isEmpty()) {
                -70.0
            } else {
                val meanAbs = absGated.average()
                val gammaAbs = -0.691 + 10.0 * log10(meanAbs)
                val relThresh = 10.0.pow((gammaAbs - 10.0 + 0.691) / 10.0)
                val relGated = absGated.filter { it > relThresh }
                if (relGated.isEmpty()) -70.0 else powerToLufs(relGated.average())
            }
        }

        val lra = FairlightDspEngine.computeLraFromShortTermBlocks(shortTermBlocksLufs)
        val tpDbtp = if (maxTruePeakLinear <= 1e-5) {
            -100.0f
        } else {
            (20.0 * log10(maxTruePeakLinear)).coerceIn(-100.0, 12.0).toFloat()
        }

        return LoudnessMeterReading(
            momentaryLufs = mLufs.toFloat(),
            shortTermLufs = stLufs.toFloat(),
            shortTermMaxLufs = shortTermMaxLufs.toFloat(),
            loudnessRangeLu = lra.toFloat(),
            integratedLufs = integrated.toFloat(),
            truePeakDbtp = tpDbtp,
            isPaused = false
        )
    }
}

