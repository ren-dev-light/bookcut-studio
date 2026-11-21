package io.github.bookcut.studio.engine.audio

import io.github.bookcut.studio.core.model.AppliedEffectInstance
import io.github.bookcut.studio.core.model.EqFilterShape
import io.github.bookcut.studio.core.model.FairlightDynamicsSettings
import io.github.bookcut.studio.core.model.FairlightEqBand
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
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
 * 14-Plugin Stateful Insert FX Processors, Soft-Knee Dynamics Stage, 6-Band Parametric EQ Stage,
 * RBJ Audio EQ Cookbook Filter Design, and ITU-R BS.1770-4 K-Weighting / 4x Polyphase True-Peak Math.
 *
 * Signal Processing Details:
 * - **Insert FX (14 processors)**: Freeverb/Schroeder stereo Reverb, filtered Ping-Pong Delay, LFO Chorus &
 *   through-zero/feedback Flanger, 4-stage allpass Phaser / Tremolo / Ring Modulator, split-band De-Esser,
 *   5-harmonic mains notch De-Hummer (`50/60 Hz`), 3-band spectral expander Noise Reduction, Dialogue Processor,
 *   Vocal Channel, Linkwitz-Riley 3-band Multiband Compressor, 64-frame lookahead True-Peak Limiter, 4x
 *   oversampled `tanh`/cubic Soft Clipper, and M/S Stereo Fixer with `<120 Hz` mono bass crossover.
 * - **Dynamics Stage**: Downward Gate/Expander with hold counter, variable-knee (`0..24 dB`) Compressor with
 *   external sidechain key/listen and parallel dry/wet blend, lookahead Limiter, and make-up gain.
 * - **6-Band EQ & Filter Math**: Cascaded `6/12/18/24 dB/oct` Butterworth/RBJ slopes, 5 EQ Personalities
 *   (`Clean`, `Earth`, `Air`, `Ice`, `Fire`), bilinear pre-warped BS.1770-4 K-weighting Stage 1 & 2 biquads
 *   for arbitrary sample rates, and 48-tap (`4 x 12`) polyphase FIR True Peak interpolation.
 *
 * 14 種ステートフル Insert FX プロセッサ・ダイナミクス段・6 バンドパラメトリック EQ 段・
 * RBJ バイクアッド係数設計・ITU-R BS.1770-4 K 重み付け / 4 倍ポリフェーズ True Peak 演算。
 *
 * 信号処理詳細:
 * - **Insert FX（全 14 種）**: Schroeder/Freeverb リバーブ、ピンポンディレイ、コーラス、フランジャー、
 *   4 段オールパスフェイザー/トレモロ/リング変調、ディエッサー、5 倍音ノッチ・デハマー、3 帯域ノイズリダクション、
 *   ダイアログプロセッサ、ボーカルチャンネル、マルチバンドコンプ、64 サンプル先読み True Peak リミッター、
 *   4 倍オーバーサンプリング・ソフトクリッパー、M/S ステレオフィクサーを実装します。
 * - **ダイナミクス段**: ホールド付きゲート/エキスパンダー、ソフトニー (`0..24 dB`)・パラレルミックス・外部サイドチェイン対応
 *   コンプレッサー、ブリックウォールリミッターを統合処理します。
 * - **6 バンド EQ とフィルタ設計**: `6/12/18/24 dB/oct` スロープと 5 種の EQ パーソナリティ、任意のサンプルレートへ
 *   双一次変換プリワーピング適応する BS.1770-4 K 重み付けフィルタ、および 48 タップ (`4x12`) FIR True Peak 補間を提供します。
 */

// =========================================================================
// STATEFUL 14-PLUGIN INSERT FX ENGINE
// =========================================================================

internal fun FairlightDspEngine.applyInsertEffectsStateful(
    buf: FloatArray,
    numFrames: Int,
    sr: Int,
    inserts: List<AppliedEffectInstance>,
    stripState: StripDspState
) {
    val sampleCount = (numFrames * 2).coerceAtMost(buf.size)
    if (sampleCount <= 0) return

    for (fx in inserts) {
        if (!fx.enabled) continue
        val slotKey = fx.id.ifBlank { fx.displayName }
        val fxState = stripState.insertStates.getOrPut(slotKey) { InsertSlotDspState(sr) }
        val name = fx.displayName.ifBlank { fx.effectId }.trim().lowercase(Locale.US)
        val p = fx.parameters

        val macroAmt = readMacroAmount01(p)
        val hasOnlyMacroKeys = macroAmt != null && p.keys.all {
            it.equals("Amount", ignoreCase = true) || it.equals("Blend", ignoreCase = true)
        }
        val rawBlend01 = if (!p.containsKey("mix")) readMacroBlend01(p) else null
        val effBlend01 = when {
            hasOnlyMacroKeys && macroAmt <= 0.0005f -> 0f
            else -> rawBlend01
        }
        val drySnapshot = if (effBlend01 != null && effBlend01 < 0.9995f) {
            buf.copyOf(sampleCount)
        } else null
        val effP = if (macroAmt != null) buildMacroEffectiveParams(name, p, macroAmt) else p

        when {
            name.contains("reverb") -> processReverbFx(buf, numFrames, sr, effP, fxState)
            name.contains("delay") -> processDelayFx(buf, numFrames, sr, effP, fxState)
            name.contains("chorus") -> processChorusFx(buf, numFrames, sr, effP, fxState)
            name.contains("flanger") -> processFlangerFx(buf, numFrames, sr, effP, fxState)
            name.contains("modulation") -> processModulationFx(buf, numFrames, sr, effP, fxState)
            name.contains("de-esser") || name.contains("deesser") -> processDeEsserFx(buf, numFrames, sr, effP, fxState)
            name.contains("de-hummer") || name.contains("dehummer") -> processDeHummerFx(buf, numFrames, sr, effP, fxState)
            name.contains("noise reduction") -> processNoiseReductionFx(buf, numFrames, sr, effP, fxState)
            name.contains("dialogue processor") -> processDialogueProcessorFx(buf, numFrames, sr, effP, fxState)
            name.contains("dialogue leveler") -> processDialogueLevelerFx(buf, numFrames, sr, effP, fxState)
            name.contains("voice isolation") -> processVoiceIsolationFx(buf, numFrames, sr, effP, fxState)
            name.contains("vocal channel") -> processVocalChannelFx(buf, numFrames, sr, effP, fxState)
            name.contains("multiband") -> processMultibandCompFx(buf, numFrames, sr, effP, fxState)
            name.contains("compressor") -> processCompressorFx(buf, numFrames, sr, effP, fxState)
            name.contains("limiter") -> processLimiterFx(buf, numFrames, sr, effP, fxState)
            name.contains("soft clipper") || name.contains("clipper") || name == "saturator" || name == "distortion" ->
                processSoftClipperFx(buf, numFrames, effP, fxState)
            name.contains("stereo fixer") || name == "stereo width" ->
                processStereoFixerFx(buf, numFrames, sr, effP, fxState)
            name == "gain" || effP.containsKey("gainDb") -> {
                val g = dbToLinear(effP["gainDb"] ?: 0.0f)
                for (i in 0 until sampleCount) buf[i] *= g
            }
        }

        if (drySnapshot != null && effBlend01 != null) {
            val wet = effBlend01.coerceIn(0f, 1f)
            val dry = 1f - wet
            for (i in 0 until sampleCount) {
                buf[i] = drySnapshot[i] * dry + buf[i] * wet
            }
        }
    }
}

/**
 * Reads the Edit/Cut/Inspector generic `"Amount"` (`0f..1f` or `0f..100f`) macro slider when present.
 * Edit/Cut/インスペクタ共通の `"Amount"`（`0f..1f` または `0f..100f`）マクロスライダー値を読み取ります。
 */
private fun readMacroAmount01(params: Map<String, Float>): Float? {
    val raw = params["Amount"] ?: return null
    if (!raw.isFinite()) return null
    return if (raw > 1.001f) (raw / 100f).coerceIn(0f, 1f) else raw.coerceIn(0f, 1f)
}

/**
 * Reads the Edit/Cut/Inspector generic `"Blend"` (`0f..1f` or `0f..100f`) dry/wet fallback slider.
 * `"mix"` 未指定時にフォールバック適用する `"Blend"`（ドライ/ウェット比率 `0f..1f`）を読み取ります。
 */
private fun readMacroBlend01(params: Map<String, Float>): Float? {
    val raw = params["Blend"] ?: params["blend"] ?: return null
    if (!raw.isFinite()) return null
    return if (raw > 1.001f) (raw / 100f).coerceIn(0f, 1f) else raw.coerceIn(0f, 1f)
}

/**
 * Maps generic Inspector `"Amount"` (`0f..1f`) onto sensible plugin parameters when explicit DSP keys are absent.
 * 明示的な個別DSPキーが未設定の場合、汎用 `"Amount"` スライダー値を各プラグイン固有パラメータへ変換します。
 */
private fun buildMacroEffectiveParams(
    lowerName: String,
    baseParams: Map<String, Float>,
    amount01: Float
): Map<String, Float> {
    val a = amount01.coerceIn(0f, 1f)
    fun safePct(pct: Float): Float = when {
        pct <= 0.05f -> 0f
        pct < 1.01f -> 1.01f
        else -> pct.coerceAtMost(200f)
    }
    val out = LinkedHashMap<String, Float>(baseParams.size + 4)
    out.putAll(baseParams)
    fun putIfAbsent(k: String, v: Float) {
        if (!out.containsKey(k)) out[k] = v
    }
    when {
        lowerName.contains("reverb") -> {
            putIfAbsent("roomSize", safePct(25f + 70f * a))
            putIfAbsent("decay", safePct(20f + 72f * a))
            putIfAbsent("mix", safePct(65f * a))
        }
        lowerName.contains("delay") -> {
            putIfAbsent("feedback", safePct(15f + 60f * a))
            putIfAbsent("mix", safePct(65f * a))
        }
        lowerName.contains("chorus") -> {
            putIfAbsent("depth", safePct(100f * a))
            putIfAbsent("mix", safePct(75f * a))
        }
        lowerName.contains("flanger") -> {
            putIfAbsent("depth", safePct(100f * a))
            putIfAbsent("feedback", safePct(75f * a))
            putIfAbsent("mix", safePct(75f * a))
        }
        lowerName.contains("modulation") -> {
            putIfAbsent("depth", safePct(100f * a))
            putIfAbsent("mix", safePct(85f * a))
        }
        lowerName.contains("de-esser") || lowerName.contains("deesser") -> {
            putIfAbsent("amountDb", 20f * a)
            putIfAbsent("thresholdDb", -10f - 26f * a)
        }
        lowerName.contains("de-hummer") || lowerName.contains("dehummer") -> {
            putIfAbsent("amount", safePct(100f * a))
        }
        lowerName.contains("noise reduction") -> {
            putIfAbsent("reductionDb", 32f * a)
            putIfAbsent("thresholdDb", -54f + 22f * a)
        }
        lowerName.contains("dialogue processor") -> {
            putIfAbsent("compAmount", safePct(100f * a))
            putIfAbsent("deEss", safePct(75f * a))
            putIfAbsent("presenceDb", 4.5f * a)
        }
        lowerName.contains("dialogue leveler") -> {
            putIfAbsent("softness", safePct(80f - 55f * a))
            putIfAbsent("outputDb", 2.5f * a)
        }
        lowerName.contains("voice isolation") -> {
            putIfAbsent("amount", safePct(100f * a))
        }
        lowerName.contains("vocal channel") -> {
            putIfAbsent("compAmount", safePct(90f * a))
            putIfAbsent("midGainDb", 4.5f * a)
            putIfAbsent("airGainDb", 3.5f * a)
        }
        lowerName.contains("multiband") -> {
            putIfAbsent("thresholdDb", -8f - 26f * a)
            putIfAbsent("ratio", 1.2f + 5.8f * a)
        }
        lowerName.contains("compressor") -> {
            putIfAbsent("thresholdDb", -6f - 28f * a)
            putIfAbsent("ratio", 1.2f + 6.8f * a)
            putIfAbsent("makeUpGainDb", 4.0f * a)
        }
        lowerName.contains("limiter") -> {
            putIfAbsent("driveDb", 14f * a)
        }
        lowerName.contains("soft clipper") || lowerName.contains("clipper") ||
            lowerName == "saturator" || lowerName == "distortion" -> {
            if (!out.containsKey("drive")) {
                putIfAbsent("driveDb", 18f * a)
            }
        }
        lowerName.contains("stereo fixer") || lowerName == "stereo width" -> {
            putIfAbsent("width", safePct(200f * a))
        }
        lowerName == "gain" -> {
            putIfAbsent("gainDb", (a - 0.5f) * 24f)
        }
    }
    return out
}

internal fun FairlightDspEngine.readPct01(params: Map<String, Float>, key: String, defaultPct: Float): Double {
    val raw = params[key] ?: return (defaultPct / 100.0).coerceIn(0.0, 1.0)
    // Support both 0..1 normalized (from legacy callers) and 0..100% UI sliders seamlessly
    return if (raw in 0.0f..1.0f && defaultPct > 1.5f && raw > 0f && raw < 1.0f) {
        raw.toDouble().coerceIn(0.0, 1.0)
    } else {
        (raw.toDouble() / 100.0).coerceIn(0.0, 1.0)
    }
}

/** 1. Reverb: Schroeder / Freeverb stereo 4 damped parallel comb filters + 2 series allpass filters + Pre-Delay. */
internal fun FairlightDspEngine.processReverbFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val roomSize = readPct01(p, "roomSize", 58f)
    val decay = readPct01(p, "decay", 52f)
    val damping = readPct01(p, "damping", 42f).coerceIn(0.02, 0.95)
    val preDelayMs = (p["preDelayMs"] ?: 18f).coerceIn(0f, 150f)
    val wet = readPct01(p, "mix", 28f)
    val dry = 1.0 - wet * 0.55

    val feedback = (0.68 + 0.28 * (0.5 * roomSize + 0.5 * decay)).coerceIn(0.50, 0.965)
    val preDelaySamples = ((preDelayMs / 1000.0) * sr).roundToInt().coerceIn(0, st.maxDelaySamples - 2)

    for (f in 0 until numFrames) {
        val dryL = buf[f * 2].toDouble()
        val dryR = buf[f * 2 + 1].toDouble()

        val wPos = st.delayWritePos
        st.delayBufL[wPos] = (dryL * 0.25).toFloat()
        st.delayBufR[wPos] = (dryR * 0.25).toFloat()
        val rPos = (wPos - preDelaySamples + st.maxDelaySamples) % st.maxDelaySamples
        val inL = st.delayBufL[rPos].toDouble()
        val inR = st.delayBufR[rPos].toDouble()
        st.delayWritePos = (wPos + 1) % st.maxDelaySamples

        var accL = 0.0
        var accR = 0.0
        for (c in 0 until 4) {
            val cBufL = st.combBufsL[c]
            val idxL = st.combIdxL[c]
            val outCL = cBufL[idxL].toDouble()
            st.combDampL[c] = outCL * (1.0 - damping) + st.combDampL[c] * damping
            cBufL[idxL] = (inL + st.combDampL[c] * feedback).toFloat()
            st.combIdxL[c] = (idxL + 1) % cBufL.size
            accL += outCL

            val cBufR = st.combBufsR[c]
            val idxR = st.combIdxR[c]
            val outCR = cBufR[idxR].toDouble()
            st.combDampR[c] = outCR * (1.0 - damping) + st.combDampR[c] * damping
            cBufR[idxR] = (inR + st.combDampR[c] * feedback).toFloat()
            st.combIdxR[c] = (idxR + 1) % cBufR.size
            accR += outCR
        }

        var revL = accL
        var revR = accR
        for (a in 0 until 2) {
            val apL = st.apBufsL[a]
            val aIdxL = st.apIdxL[a]
            val bufOutL = apL[aIdxL].toDouble()
            val nextInL = revL + bufOutL * 0.5
            apL[aIdxL] = nextInL.toFloat()
            st.apIdxL[a] = (aIdxL + 1) % apL.size
            revL = bufOutL - revL * 0.5

            val apR = st.apBufsR[a]
            val aIdxR = st.apIdxR[a]
            val bufOutR = apR[aIdxR].toDouble()
            val nextInR = revR + bufOutR * 0.5
            apR[aIdxR] = nextInR.toFloat()
            st.apIdxR[a] = (aIdxR + 1) % apR.size
            revR = bufOutR - revR * 0.5
        }

        buf[f * 2] = (dryL * dry + revL * wet).toFloat()
        buf[f * 2 + 1] = (dryR * dry + revR * wet).toFloat()
    }
}

/** 2. Delay: Circular stereo delay line with Feedback, Low/High Cut filters, and Ping-Pong cross-feed. */
internal fun FairlightDspEngine.processDelayFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val delayMs = (p["delayMs"] ?: 280f).coerceIn(1f, 1950f)
    val feedback = readPct01(p, "feedback", 35f).coerceIn(0.0, 0.92)
    val lowCutHz = (p["lowCutHz"] ?: 110f).coerceIn(20f, 2000f).toDouble()
    val highCutHz = (p["highCutHz"] ?: 6500f).coerceIn(1000f, 20000f).toDouble()
    val pingPong = readPct01(p, "pingPong", 50f)
    val wet = readPct01(p, "mix", 30f)

    val delaySamples = ((delayMs / 1000.0) * sr).roundToInt().coerceIn(1, st.maxDelaySamples - 2)
    val lpAlpha = (1.0 - exp(-2.0 * PI * highCutHz / sr)).coerceIn(0.02, 0.99)
    val hpAlpha = (1.0 - exp(-2.0 * PI * lowCutHz / sr)).coerceIn(0.001, 0.5)

    for (f in 0 until numFrames) {
        val dryL = buf[f * 2].toDouble()
        val dryR = buf[f * 2 + 1].toDouble()
        val wPos = st.delayWritePos
        val rPos = (wPos - delaySamples + st.maxDelaySamples) % st.maxDelaySamples

        val tapL = st.delayBufL[rPos].toDouble()
        val tapR = st.delayBufR[rPos].toDouble()

        // Filter feedback path (Low-cut + High-cut)
        st.fbLpL += lpAlpha * (tapL - st.fbLpL)
        st.fbLpR += lpAlpha * (tapR - st.fbLpR)
        st.fbHpL += hpAlpha * (st.fbLpL - st.fbHpL)
        st.fbHpR += hpAlpha * (st.fbLpR - st.fbHpR)
        val filtL = st.fbLpL - st.fbHpL
        val filtR = st.fbLpR - st.fbHpR

        val crossL = filtL * (1.0 - pingPong) + filtR * pingPong
        val crossR = filtR * (1.0 - pingPong) + filtL * pingPong
        val inMonoPanL = dryL * (1.0 - 0.4 * pingPong)
        val inMonoPanR = dryR * (1.0 - 0.4 * pingPong) + dryL * 0.4 * pingPong

        st.delayBufL[wPos] = (inMonoPanL + crossL * feedback).toFloat()
        st.delayBufR[wPos] = (inMonoPanR + crossR * feedback).toFloat()
        st.delayWritePos = (wPos + 1) % st.maxDelaySamples

        buf[f * 2] = (dryL * (1.0 - wet * 0.4) + tapL * wet).toFloat()
        buf[f * 2 + 1] = (dryR * (1.0 - wet * 0.4) + tapR * wet).toFloat()
    }
}

/** 3. Chorus: Multi-tap quadrature LFO modulated fractional delay (`15..25 ms`). */
internal fun FairlightDspEngine.processChorusFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val rateHz = (p["rateHz"] ?: 0.85f).coerceIn(0.05f, 8.0f).toDouble()
    val depth = readPct01(p, "depth", 55f)
    val centerMs = (p["delayMs"] ?: 19f).coerceIn(15f, 25f).toDouble()
    val wet = readPct01(p, "mix", 40f)
    val phaseInc = 2.0 * PI * rateHz / sr.toDouble()
    val centerSamples = (centerMs / 1000.0) * sr
    val sweepSamples = (0.005 * depth) * sr // up to +/- 5 ms around 15..25 ms

    for (f in 0 until numFrames) {
        val dryL = buf[f * 2].toDouble()
        val dryR = buf[f * 2 + 1].toDouble()
        val wPos = st.delayWritePos
        st.delayBufL[wPos] = dryL.toFloat()
        st.delayBufR[wPos] = dryR.toFloat()

        val modL1 = centerSamples + sweepSamples * sin(st.lfoPhase)
        val modL2 = centerSamples * 1.12 + sweepSamples * 0.7 * sin(st.lfoPhase + 2.094)
        val modR1 = centerSamples + sweepSamples * cos(st.lfoPhase)
        val modR2 = centerSamples * 1.12 + sweepSamples * 0.7 * cos(st.lfoPhase + 4.188)

        val wetL = 0.55 * readFracDelay(st.delayBufL, wPos, modL1) + 0.45 * readFracDelay(st.delayBufL, wPos, modL2)
        val wetR = 0.55 * readFracDelay(st.delayBufR, wPos, modR1) + 0.45 * readFracDelay(st.delayBufR, wPos, modR2)

        st.delayWritePos = (wPos + 1) % st.maxDelaySamples
        st.lfoPhase = (st.lfoPhase + phaseInc) % (2.0 * PI)

        buf[f * 2] = (dryL * (1.0 - wet * 0.5) + wetL * wet).toFloat()
        buf[f * 2 + 1] = (dryR * (1.0 - wet * 0.5) + wetR * wet).toFloat()
    }
}

/** 4. Flanger: Short LFO feedback comb delay (`1..8 ms`). */
internal fun FairlightDspEngine.processFlangerFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val rateHz = (p["rateHz"] ?: 0.35f).coerceIn(0.02f, 8.0f).toDouble()
    val depth = readPct01(p, "depth", 70f)
    val rawFb = p["feedback"] ?: 55f
    val feedback = (if (abs(rawFb) <= 1f) rawFb.toDouble() else rawFb.toDouble() / 100.0).coerceIn(-0.88, 0.88)
    val wet = readPct01(p, "mix", 50f)
    val phaseInc = 2.0 * PI * rateHz / sr.toDouble()
    val minSamples = 0.001 * sr
    val spanSamples = 0.007 * depth * sr // 1..8 ms

    for (f in 0 until numFrames) {
        val dryL = buf[f * 2].toDouble()
        val dryR = buf[f * 2 + 1].toDouble()
        val wPos = st.delayWritePos

        val dL = minSamples + spanSamples * (0.5 + 0.5 * sin(st.lfoPhase))
        val dR = minSamples + spanSamples * (0.5 + 0.5 * sin(st.lfoPhase + 0.5 * PI))
        val tapL = readFracDelay(st.delayBufL, wPos, dL)
        val tapR = readFracDelay(st.delayBufR, wPos, dR)

        st.delayBufL[wPos] = (dryL + tapL * feedback).toFloat()
        st.delayBufR[wPos] = (dryR + tapR * feedback).toFloat()
        st.delayWritePos = (wPos + 1) % st.maxDelaySamples
        st.lfoPhase = (st.lfoPhase + phaseInc) % (2.0 * PI)

        buf[f * 2] = (dryL * (1.0 - wet * 0.5) + tapL * wet).toFloat()
        buf[f * 2 + 1] = (dryR * (1.0 - wet * 0.5) + tapR * wet).toFloat()
    }
}

/** 5. Modulation: 4-Stage Allpass Phaser / Stereo Tremolo / Ring Modulator LFO. */
internal fun FairlightDspEngine.processModulationFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val mode = (p["mode"] ?: 0f).roundToInt().coerceIn(0, 2)
    val rateHz = (p["rateHz"] ?: 1.2f).coerceIn(0.05f, 30.0f).toDouble()
    val depth = readPct01(p, "depth", 65f)
    val feedback = readPct01(p, "feedback", 45f).coerceIn(0.0, 0.88)
    val wet = readPct01(p, "mix", 50f)
    val phaseInc = 2.0 * PI * rateHz / sr.toDouble()

    for (f in 0 until numFrames) {
        val dryL = buf[f * 2].toDouble()
        val dryR = buf[f * 2 + 1].toDouble()
        val lfoL = sin(st.lfoPhase)
        val lfoR = cos(st.lfoPhase)

        val wetL: Double
        val wetR: Double
        when (mode) {
            1 -> {
                // Stereo Tremolo / Auto-Pan
                val gL = 1.0 - depth * (0.5 + 0.5 * lfoL)
                val gR = 1.0 - depth * (0.5 + 0.5 * lfoR)
                wetL = dryL * gL
                wetR = dryR * gR
            }
            2 -> {
                // Ring Modulator (carrier 80..680 Hz modulated by LFO)
                val carrierHz = 80.0 + 500.0 * feedback + 60.0 * depth * lfoL
                st.env1 = (st.env1 + 2.0 * PI * carrierHz / sr.toDouble()) % (2.0 * PI)
                val mod = sin(st.env1)
                wetL = dryL * mod
                wetR = dryR * mod
            }
            else -> {
                // 4-stage Allpass Phaser sweeping 300 Hz .. 2400 Hz
                val fSweepL = 300.0 + 2100.0 * depth * (0.5 + 0.5 * lfoL)
                val fSweepR = 300.0 + 2100.0 * depth * (0.5 + 0.5 * lfoR)
                val tL = tan(PI * fSweepL / sr.toDouble())
                val tR = tan(PI * fSweepR / sr.toDouble())
                val aL = (tL - 1.0) / (tL + 1.0)
                val aR = (tR - 1.0) / (tR + 1.0)

                var yL = dryL + st.phaserLastL * feedback
                var yR = dryR + st.phaserLastR * feedback
                for (s in 0 until 4) {
                    val nextL = -aL * yL + st.phaserStagesL[s]
                    st.phaserStagesL[s] = yL + aL * nextL
                    yL = nextL

                    val nextR = -aR * yR + st.phaserStagesR[s]
                    st.phaserStagesR[s] = yR + aR * nextR
                    yR = nextR
                }
                st.phaserLastL = yL.coerceIn(-2.0, 2.0)
                st.phaserLastR = yR.coerceIn(-2.0, 2.0)
                wetL = yL
                wetR = yR
            }
        }

        st.lfoPhase = (st.lfoPhase + phaseInc) % (2.0 * PI)
        buf[f * 2] = (dryL * (1.0 - wet) + wetL * wet).toFloat()
        buf[f * 2 + 1] = (dryR * (1.0 - wet) + wetR * wet).toFloat()
    }
}

/** 6. De-Esser: `4..9 kHz` sibilance bandpass detector dynamically attenuating high band. */
internal fun FairlightDspEngine.processDeEsserFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val freqHz = (p["freqHz"] ?: 6400f).coerceIn(4000f, 9000f).toDouble()
    val thresholdLin = dbToLinear(p["thresholdDb"] ?: -24f).toDouble()
    val maxRedDb = (p["amountDb"] ?: 10f).coerceIn(0f, 24f).toDouble()
    val listen = (p["listen"] ?: 0f) >= 0.5f

    val bpCoeffs = computeRbjBandpassCoeffs(freqHz, 2.2, sr.toDouble())
    val attCoeff = exp(-1.0 / (0.0015 * sr))
    val relCoeff = exp(-1.0 / (0.045 * sr))

    for (f in 0 until numFrames) {
        val xL = buf[f * 2].toDouble()
        val xR = buf[f * 2 + 1].toDouble()
        val sibL = st.biquadsL[0].process(xL, bpCoeffs)
        val sibR = st.biquadsR[0].process(xR, bpCoeffs)

        if (listen) {
            buf[f * 2] = sibL.toFloat()
            buf[f * 2 + 1] = sibR.toFloat()
            continue
        }

        val det = max(abs(sibL), abs(sibR))
        st.env1 = if (det > st.env1) attCoeff * st.env1 + (1.0 - attCoeff) * det
        else relCoeff * st.env1 + (1.0 - relCoeff) * det

        var cutGain = 0.0
        if (st.env1 > thresholdLin && thresholdLin > 1e-7) {
            val overDb = 20.0 * log10(st.env1 / thresholdLin)
            val redDb = (overDb * 0.75).coerceIn(0.0, maxRedDb)
            cutGain = 1.0 - 10.0.pow(-redDb / 20.0)
        }
        buf[f * 2] = (xL - sibL * cutGain).toFloat()
        buf[f * 2 + 1] = (xR - sibR * cutGain).toFloat()
    }
}

/** 7. De-Hummer: 50 Hz / 60 Hz fundamental + 2nd..5th harmonic high-Q cascaded notch filters. */
internal fun FairlightDspEngine.processDeHummerFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val rawBase = p["baseHz"] ?: 60f
    val baseHz = if (rawBase < 55f) 50.0 else 60.0
    val harmonics = (p["harmonics"] ?: 5f).roundToInt().coerceIn(1, 5)
    val q = (p["qFactor"] ?: 18f).coerceIn(4f, 40f).toDouble()
    val amount = readPct01(p, "amount", 100f)

    val notchCoeffs = Array(harmonics) { h ->
        val fHarm = (baseHz * (h + 1)).coerceAtMost(sr * 0.48)
        computeBandCoeffs(
            FairlightEqBand(
                bandNumber = h + 1,
                enabled = true,
                shape = EqFilterShape.NOTCH,
                frequencyHz = fHarm.toFloat(),
                qFactor = q.toFloat()
            ),
            sr.toDouble()
        )
    }

    for (f in 0 until numFrames) {
        val dryL = buf[f * 2].toDouble()
        val dryR = buf[f * 2 + 1].toDouble()
        var yL = dryL
        var yR = dryR
        for (h in 0 until harmonics) {
            yL = st.biquadsL[h].process(yL, notchCoeffs[h])
            yR = st.biquadsR[h].process(yR, notchCoeffs[h])
        }
        buf[f * 2] = (dryL * (1.0 - amount) + yL * amount).toFloat()
        buf[f * 2 + 1] = (dryR * (1.0 - amount) + yR * amount).toFloat()
    }
}

/** 8. Noise Reduction: 3-band spectral Wiener-style noise-floor gate/expander with Auto-Learn. */
internal fun FairlightDspEngine.processNoiseReductionFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val threshLin = dbToLinear(p["thresholdDb"] ?: -44f).toDouble()
    val maxRedDb = (p["reductionDb"] ?: 16f).coerceIn(0f, 42f).toDouble()
    val learn = (p["learn"] ?: 0f) >= 0.5f
    val smoothMs = (p["attackMs"] ?: 15f).coerceIn(1f, 100f).toDouble()
    val wet = readPct01(p, "mix", 100f)
    val minGain = 10.0.pow(-maxRedDb / 20.0)

    // Split into 3 perceptual bands (<280 Hz, 280..3200 Hz speech band, >3200 Hz hiss band)
    val lpLow = computeBandCoeffs(FairlightEqBand(1, true, EqFilterShape.LPF_12, 280f, 0f, 0.707f), sr.toDouble())
    val hpHigh = computeBandCoeffs(FairlightEqBand(2, true, EqFilterShape.HPF_12, 3200f, 0f, 0.707f), sr.toDouble())
    val envAlpha = 1.0 - exp(-1.0 / ((smoothMs / 1000.0) * sr))

    for (f in 0 until numFrames) {
        val xL = buf[f * 2].toDouble()
        val xR = buf[f * 2 + 1].toDouble()

        val lowL = st.biquadsL[0].process(xL, lpLow)
        val lowR = st.biquadsR[0].process(xR, lpLow)
        val highL = st.biquadsL[1].process(xL, hpHigh)
        val highR = st.biquadsR[1].process(xR, hpHigh)
        val midL = xL - lowL - highL
        val midR = xR - lowR - highR

        val p1 = max(abs(lowL), abs(lowR))
        val p2 = max(abs(midL), abs(midR))
        val p3 = max(abs(highL), abs(highR))

        st.env1 += envAlpha * (p1 - st.env1)
        st.env2 += envAlpha * (p2 - st.env2)
        st.env3 += envAlpha * (p3 - st.env3)

        if (learn) {
            st.floor1 = 0.995 * st.floor1 + 0.005 * st.env1
            st.floor2 = 0.995 * st.floor2 + 0.005 * st.env2
            st.floor3 = 0.995 * st.floor3 + 0.005 * st.env3
        }

        val effFloor1 = if (learn) max(st.floor1 * 1.6, threshLin * 0.5) else threshLin
        val effFloor2 = if (learn) max(st.floor2 * 1.4, threshLin * 0.4) else threshLin * 0.75
        val effFloor3 = if (learn) max(st.floor3 * 1.8, threshLin * 0.6) else threshLin * 1.15

        fun wienerGain(sigEnv: Double, noiseFloor: Double): Double {
            if (sigEnv <= 1e-8) return minGain
            val snr = (sigEnv * sigEnv) / (sigEnv * sigEnv + noiseFloor * noiseFloor)
            return minGain + (1.0 - minGain) * snr.coerceIn(0.0, 1.0)
        }

        val g1 = wienerGain(st.env1, effFloor1)
        val g2 = wienerGain(st.env2, effFloor2)
        val g3 = wienerGain(st.env3, effFloor3)

        val nrL = lowL * g1 + midL * g2 + highL * g3
        val nrR = lowR * g1 + midR * g2 + highR * g3

        buf[f * 2] = (xL * (1.0 - wet) + nrL * wet).toFloat()
        buf[f * 2 + 1] = (xR * (1.0 - wet) + nrR * wet).toFloat()
    }
}

/** 9. Dialogue Processor: De-Rumble HPF + De-Pop + Vocal Comp + De-Esser + Presence/Warmth chain. */
internal fun FairlightDspEngine.processDialogueProcessorFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val hpfHz = (p["deRumbleHz"] ?: 80f).coerceIn(25f, 200f)
    val dePop = readPct01(p, "dePop", 45f)
    val compAmt = readPct01(p, "compAmount", 50f)
    val deEss = readPct01(p, "deEss", 40f)
    val presenceDb = (p["presenceDb"] ?: 2.5f).coerceIn(-9f, 9f)
    val outLin = dbToLinear(p["outputDb"] ?: 0f).toDouble()

    val hpfC = computeBandCoeffs(FairlightEqBand(1, true, EqFilterShape.HPF_12, hpfHz, 0f, 0.707f), sr.toDouble())
    val warmC = computeBandCoeffs(FairlightEqBand(2, true, EqFilterShape.BELL, 185f, presenceDb * 0.45f, 1.1f), sr.toDouble())
    val presC = computeBandCoeffs(FairlightEqBand(3, true, EqFilterShape.BELL, 3200f, presenceDb, 1.2f), sr.toDouble())
    val sibBp = computeRbjBandpassCoeffs(6500.0, 2.0, sr.toDouble())
    val att = exp(-1.0 / (0.008 * sr))
    val rel = exp(-1.0 / (0.110 * sr))

    for (f in 0 until numFrames) {
        var yL = st.biquadsL[0].process(buf[f * 2].toDouble(), hpfC)
        var yR = st.biquadsR[0].process(buf[f * 2 + 1].toDouble(), hpfC)

        // De-Pop plosive transient softener
        if (dePop > 0.01) {
            val ceil = 0.72 - 0.35 * dePop
            if (abs(yL) > ceil) yL = ceil * tanh(yL / ceil)
            if (abs(yR) > ceil) yR = ceil * tanh(yR / ceil)
        }

        // Smooth vocal compressor
        val pk = max(abs(yL), abs(yR))
        st.env1 = if (pk > st.env1) att * st.env1 + (1.0 - att) * pk else rel * st.env1 + (1.0 - rel) * pk
        val thresh = 0.16 // ~ -16 dBFS
        var compGain = 1.0
        if (compAmt > 0.01 && st.env1 > thresh) {
            val overDb = 20.0 * log10(st.env1 / thresh)
            val grDb = overDb * (0.62 * compAmt)
            compGain = 10.0.pow((-grDb + 2.0 * compAmt) / 20.0)
        }
        yL *= compGain
        yR *= compGain

        // Sibilance tamer
        val sL = st.biquadsL[1].process(yL, sibBp)
        val sR = st.biquadsR[1].process(yR, sibBp)
        if (deEss > 0.01 && max(abs(sL), abs(sR)) > 0.06) {
            yL -= sL * (0.55 * deEss)
            yR -= sR * (0.55 * deEss)
        }

        // Warmth + Presence EQ
        yL = st.biquadsL[3].process(st.biquadsL[2].process(yL, warmC), presC)
        yR = st.biquadsR[3].process(st.biquadsR[2].process(yR, warmC), presC)

        buf[f * 2] = (yL * outLin).toFloat()
        buf[f * 2 + 1] = (yR * outLin).toFloat()
    }
}

/** 10. Vocal Channel: Adjustable HPF + 3-Band Vocal EQ + Opto-style smooth compressor. */
internal fun FairlightDspEngine.processVocalChannelFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val hpfHz = (p["hpfHz"] ?: 85f).coerceIn(20f, 300f)
    val lowGain = (p["lowGainDb"] ?: 1.5f).coerceIn(-15f, 15f)
    val midGain = (p["midGainDb"] ?: 2.5f).coerceIn(-15f, 15f)
    val airGain = (p["airGainDb"] ?: 2.0f).coerceIn(-15f, 15f)
    val compAmt = readPct01(p, "compAmount", 45f)
    val outLin = dbToLinear(p["outputDb"] ?: 0f).toDouble()

    val cHpf = computeBandCoeffs(FairlightEqBand(1, true, EqFilterShape.HPF_12, hpfHz, 0f, 0.707f), sr.toDouble())
    val cLow = computeBandCoeffs(FairlightEqBand(2, true, EqFilterShape.LOW_SHELF, 150f, lowGain, 0.8f), sr.toDouble())
    val cMid = computeBandCoeffs(FairlightEqBand(3, true, EqFilterShape.BELL, 2800f, midGain, 1.1f), sr.toDouble())
    val cAir = computeBandCoeffs(FairlightEqBand(4, true, EqFilterShape.HIGH_SHELF, 10000f, airGain, 0.8f), sr.toDouble())

    val att = exp(-1.0 / (0.015 * sr))
    val rel = exp(-1.0 / (0.180 * sr))

    for (f in 0 until numFrames) {
        var yL = st.biquadsL[3].process(st.biquadsL[2].process(st.biquadsL[1].process(st.biquadsL[0].process(buf[f * 2].toDouble(), cHpf), cLow), cMid), cAir)
        var yR = st.biquadsR[3].process(st.biquadsR[2].process(st.biquadsR[1].process(st.biquadsR[0].process(buf[f * 2 + 1].toDouble(), cHpf), cLow), cMid), cAir)

        val pk = max(abs(yL), abs(yR))
        st.env1 = if (pk > st.env1) att * st.env1 + (1.0 - att) * pk else rel * st.env1 + (1.0 - rel) * pk
        if (compAmt > 0.01 && st.env1 > 0.14) {
            val overDb = 20.0 * log10(st.env1 / 0.14)
            val gainDb = -overDb * (0.65 * compAmt) + 2.5 * compAmt
            val g = 10.0.pow(gainDb / 20.0)
            yL *= g
            yR *= g
        }

        buf[f * 2] = (yL * outLin).toFloat()
        buf[f * 2 + 1] = (yR * outLin).toFloat()
    }
}

/** 11. Multiband Compressor: 3-Band crossover (`200 Hz`, `2.8 kHz`) + independent band compression. */
internal fun FairlightDspEngine.processMultibandCompFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val threshLin = dbToLinear(p["thresholdDb"] ?: -20f).toDouble()
    val ratio = (p["ratio"] ?: 3.5f).coerceIn(1.1f, 20f).toDouble()
    val gLowMakeup = dbToLinear(p["lowGainDb"] ?: 1.0f).toDouble()
    val gMidMakeup = dbToLinear(p["midGainDb"] ?: 0.5f).toDouble()
    val gHighMakeup = dbToLinear(p["highGainDb"] ?: 1.0f).toDouble()
    val wet = readPct01(p, "mix", 100f)

    val lp200 = computeBandCoeffs(FairlightEqBand(1, true, EqFilterShape.LPF_12, 200f, 0f, 0.707f), sr.toDouble())
    val hp2800 = computeBandCoeffs(FairlightEqBand(2, true, EqFilterShape.HPF_12, 2800f, 0f, 0.707f), sr.toDouble())
    val att = exp(-1.0 / (0.010 * sr))
    val rel = exp(-1.0 / (0.100 * sr))

    fun bandGain(env: Double, makeup: Double): Double {
        if (env <= threshLin || threshLin <= 1e-7) return makeup
        val overDb = 20.0 * log10(env / threshLin)
        val redDb = overDb * (1.0 - 1.0 / ratio)
        return 10.0.pow(-redDb / 20.0) * makeup
    }

    for (f in 0 until numFrames) {
        val dryL = buf[f * 2].toDouble()
        val dryR = buf[f * 2 + 1].toDouble()

        val lowL = st.biquadsL[0].process(dryL, lp200)
        val lowR = st.biquadsR[0].process(dryR, lp200)
        val highL = st.biquadsL[1].process(dryL, hp2800)
        val highR = st.biquadsR[1].process(dryR, hp2800)
        val midL = dryL - lowL - highL
        val midR = dryR - lowR - highR

        val pk1 = max(abs(lowL), abs(lowR))
        val pk2 = max(abs(midL), abs(midR))
        val pk3 = max(abs(highL), abs(highR))

        st.env1 = if (pk1 > st.env1) att * st.env1 + (1.0 - att) * pk1 else rel * st.env1 + (1.0 - rel) * pk1
        st.env2 = if (pk2 > st.env2) att * st.env2 + (1.0 - att) * pk2 else rel * st.env2 + (1.0 - rel) * pk2
        st.env3 = if (pk3 > st.env3) att * st.env3 + (1.0 - att) * pk3 else rel * st.env3 + (1.0 - rel) * pk3

        val g1 = bandGain(st.env1, gLowMakeup)
        val g2 = bandGain(st.env2, gMidMakeup)
        val g3 = bandGain(st.env3, gHighMakeup)

        val wetL = lowL * g1 + midL * g2 + highL * g3
        val wetR = lowR * g1 + midR * g2 + highR * g3

        buf[f * 2] = (dryL * (1.0 - wet) + wetL * wet).toFloat()
        buf[f * 2 + 1] = (dryR * (1.0 - wet) + wetR * wet).toFloat()
    }
}

/** 12. Limiter: 64-sample lookahead True-Peak brickwall ceiling limiter (zero hard-clipping!). */
internal fun FairlightDspEngine.processLimiterFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val driveLin = dbToLinear(p["driveDb"] ?: 2.0f).toDouble()
    val ceilingLin = dbToLinear((p["ceilingDb"] ?: -1.0f).coerceIn(-24f, 0f)).toDouble()
    // Tiny 0.996 (-0.035 dB) inter-sample safety margin ensures post-limiter 4x FIR True Peak never exceeds ceilingDb
    val effCeiling = (ceilingLin * 0.996).coerceAtLeast(1e-6)
    val releaseMs = (p["releaseMs"] ?: 65f).coerceIn(5f, 1000f).toDouble()
    val relCoeff = exp(-1.0 / ((releaseMs / 1000.0) * sr))
    val lookLen = st.lookaheadFrames

    for (f in 0 until numFrames) {
        val rawL = buf[f * 2].toDouble()
        val rawR = buf[f * 2 + 1].toDouble()
        val inL = (if (rawL.isFinite()) rawL else 0.0) * driveLin
        val inR = (if (rawR.isFinite()) rawR else 0.0) * driveLin

        val pos = st.lookaheadPos
        val delayedL = st.lookaheadL[pos].toDouble()
        val delayedR = st.lookaheadR[pos].toDouble()
        val exitingPeak = max(st.lookaheadPeak[pos].toDouble(), max(abs(delayedL), abs(delayedR)))

        // 4x ITU-R BS.1770-4 True Peak estimation on incoming driven signal
        st.limTpHistL[st.limTpHistPos] = inL
        st.limTpHistR[st.limTpHistPos] = inR
        val nextTpPos = (st.limTpHistPos + 1) % 12
        val tp4x = max(
            evaluateBs1770TruePeak4x(st.limTpHistL, nextTpPos),
            evaluateBs1770TruePeak4x(st.limTpHistR, nextTpPos)
        )
        st.limTpHistPos = nextTpPos

        st.lookaheadL[pos] = inL.toFloat()
        st.lookaheadR[pos] = inR.toFloat()
        st.lookaheadPeak[pos] = max(abs(inL), abs(inR)).toFloat()
        // Stamp 12-tap FIR main-lobe peak onto the corresponding sample ~5 frames earlier in lookahead (still 59 frames ahead!)
        val centerSlot = (pos - 5 + lookLen) % lookLen
        if (tp4x.toFloat() > st.lookaheadPeak[centerSlot]) {
            st.lookaheadPeak[centerSlot] = tp4x.toFloat()
        }
        val nextPos = (pos + 1) % lookLen
        st.lookaheadPos = nextPos

        // Scan exiting sample (d=1) + all 64 lookahead samples (d=1..64) so limGain smoothly reaches ceiling BEFORE exit!
        var maxRequiredDrop = 0.0
        var minFutureReqGain = 1.0
        if (exitingPeak > effCeiling && exitingPeak > 1e-9) {
            val reqExit = effCeiling / exitingPeak
            if (reqExit < minFutureReqGain) minFutureReqGain = reqExit
            if (reqExit < st.limGain) {
                maxRequiredDrop = st.limGain - reqExit
            }
        }
        for (d in 1..lookLen) {
            val idx = (nextPos + d - 1) % lookLen
            val pk = st.lookaheadPeak[idx].toDouble()
            if (pk > effCeiling && pk > 1e-9) {
                val req = effCeiling / pk
                if (req < minFutureReqGain) minFutureReqGain = req
                if (req < st.limGain) {
                    val stepDrop = (st.limGain - req) / d.toDouble()
                    if (stepDrop > maxRequiredDrop) {
                        maxRequiredDrop = stepDrop
                    }
                }
            }
        }

        st.limGain = if (maxRequiredDrop > 0.0) {
            (st.limGain - maxRequiredDrop).coerceIn(1e-5, 1.0)
        } else if (minFutureReqGain < 1.0 && st.limGain <= minFutureReqGain + 1e-4) {
            // Hold steady while another over-threshold peak is approaching inside the 64-sample window
            st.limGain
        } else {
            (relCoeff * st.limGain + (1.0 - relCoeff) * 1.0).coerceIn(1e-5, 1.0)
        }

        val outL = delayedL * st.limGain
        val outR = delayedR * st.limGain
        buf[f * 2] = outL.toFloat()
        buf[f * 2 + 1] = outR.toFloat()
    }
}

/** 13. Soft Clipper: 4x linear-oversampled `tanh` / cubic soft saturation with persistent cross-chunk state. */
internal fun FairlightDspEngine.processSoftClipperFx(buf: FloatArray, numFrames: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    if (numFrames <= 0) return
    val driveLin = dbToLinear(p["driveDb"] ?: (p["drive"]?.let { it * 6f } ?: 6.0f)).toDouble()
    val ceilingLin = dbToLinear((p["ceilingDb"] ?: -0.5f).coerceIn(-24f, 0f)).toDouble()
    val useCubic = (p["shape"] ?: 0f) >= 0.5f
    val wet = readPct01(p, "mix", 100f)

    fun shapeSample(x: Double): Double {
        return if (useCubic) {
            val c = x.coerceIn(-1.5, 1.5)
            (c - (c * c * c) / 6.75) // smooth cubic soft clip peaking at +/-1.0
        } else {
            tanh(x)
        }
    }

    var prevL = if (st.softClipHasPrev) st.softClipPrevL else buf[0].toDouble()
    var prevR = if (st.softClipHasPrev) st.softClipPrevR else buf[1].toDouble()

    for (f in 0 until numFrames) {
        val dryL = buf[f * 2].toDouble()
        val dryR = buf[f * 2 + 1].toDouble()

        // 4x linear oversampling + boxcar anti-alias decimation
        var sumL = 0.0
        var sumR = 0.0
        for (os in 1..4) {
            val t = os * 0.25
            val subL = (prevL + (dryL - prevL) * t) * driveLin
            val subR = (prevR + (dryR - prevR) * t) * driveLin
            sumL += shapeSample(subL)
            sumR += shapeSample(subR)
        }
        prevL = dryL
        prevR = dryR

        val satL = (sumL * 0.25 * ceilingLin).coerceIn(-ceilingLin, ceilingLin)
        val satR = (sumR * 0.25 * ceilingLin).coerceIn(-ceilingLin, ceilingLin)
        buf[f * 2] = (dryL * (1.0 - wet) + satL * wet).toFloat()
        buf[f * 2 + 1] = (dryR * (1.0 - wet) + satR * wet).toFloat()
    }
    st.softClipPrevL = prevL
    st.softClipPrevR = prevR
    st.softClipHasPrev = true
}

/** 14. Stereo Fixer: M/S Width, L/R Swap, Phase Invert L/R, and Mono Bass < 120 Hz. */
internal fun FairlightDspEngine.processStereoFixerFx(buf: FloatArray, numFrames: Int, sr: Int, p: Map<String, Float>, st: InsertSlotDspState) {
    val rawWidth = p["width"] ?: 100f
    val width = (if (rawWidth <= 2.5f) rawWidth.toDouble() else rawWidth.toDouble() / 100.0).coerceIn(0.0, 2.5)
    val swapLR = (p["swapLR"] ?: 0f) >= 0.5f
    val invL = if ((p["invertL"] ?: 0f) >= 0.5f) -1.0 else 1.0
    val invR = if ((p["invertR"] ?: 0f) >= 0.5f) -1.0 else 1.0
    val monoBass = (p["monoBass"] ?: 0f) >= 0.5f
    val bassAlpha = (1.0 - exp(-2.0 * PI * 120.0 / sr.toDouble())).coerceIn(0.001, 0.25)

    for (f in 0 until numFrames) {
        var sL = buf[f * 2].toDouble()
        var sR = buf[f * 2 + 1].toDouble()
        if (swapLR) {
            val tmp = sL; sL = sR; sR = tmp
        }
        sL *= invL
        sR *= invR

        val mid = 0.5 * (sL + sR)
        val side = 0.5 * (sL - sR) * width
        var outL = mid + side
        var outR = mid - side

        if (monoBass) {
            // Fold side signal below 120 Hz to mono while keeping coherent phase!
            st.fbLpL += bassAlpha * ((outL - outR) * 0.5 - st.fbLpL)
            outL -= st.fbLpL
            outR += st.fbLpL
        }

        buf[f * 2] = outL.toFloat()
        buf[f * 2 + 1] = outR.toFloat()
    }
}

/**
 * 15. Dialogue Leveler: Dual-window speech RMS rider with background noise-floor guard.
 * 2窓RMS包絡線と無音ノイズフロア保護を備えたダイアログレベラー処理。
 */
internal fun FairlightDspEngine.processDialogueLevelerFx(
    buf: FloatArray,
    numFrames: Int,
    sr: Int,
    p: Map<String, Float>,
    st: InsertSlotDspState
) {
    if (numFrames <= 0) return
    val wet = readPct01(p, "mix", 100f)
    if (wet <= 0.001) return
    val softness = (readPct01(p, "softness", 50f) * 100.0).toFloat().coerceIn(0f, 100f)
    val bgRed = (p["bgReduction"] ?: 1f) >= 0.5f
    val outDb = (p["outputDb"] ?: 0f).coerceIn(-12f, 12f)
    val dryBuf = if (wet < 0.999) buf.copyOf(numFrames * 2) else null
    applyVoiceIsolationAndDialogueLevelerBuffer(
        buf = buf,
        numFrames = numFrames,
        sr = sr,
        voiceIsolationEnabled = false,
        voiceIsolationAmount = 0,
        dialogueLevelerEnabled = true,
        dialogueLevelerBgReduction = bgRed,
        dialogueLevelerSoftness = softness,
        dialogueLevelerOutputGainDb = outDb,
        vdState = st.voiceDialogState
    )
    if (dryBuf != null) {
        val wF = wet.toFloat()
        val dF = 1f - wF
        for (i in 0 until numFrames * 2) {
            buf[i] = dryBuf[i] * dF + buf[i] * wF
        }
    }
}

/**
 * 16. Voice Isolation: Vocal presence bandpass + smooth hysteresis RMS expander.
 * 音声帯域バンドパスとヒステリシスRMSエキスパンダーによるボイスアイソレーション処理。
 */
internal fun FairlightDspEngine.processVoiceIsolationFx(
    buf: FloatArray,
    numFrames: Int,
    sr: Int,
    p: Map<String, Float>,
    st: InsertSlotDspState
) {
    if (numFrames <= 0) return
    val isoPct = (readPct01(p, "amount", 75f) * 100.0).roundToInt().coerceIn(0, 100)
    val wet = readPct01(p, "mix", 100f)
    if (isoPct <= 0 || wet <= 0.001) return
    val dryBuf = if (wet < 0.999) buf.copyOf(numFrames * 2) else null
    applyVoiceIsolationAndDialogueLevelerBuffer(
        buf = buf,
        numFrames = numFrames,
        sr = sr,
        voiceIsolationEnabled = true,
        voiceIsolationAmount = isoPct,
        dialogueLevelerEnabled = false,
        dialogueLevelerBgReduction = false,
        dialogueLevelerSoftness = 50f,
        dialogueLevelerOutputGainDb = 0f,
        vdState = st.voiceDialogState
    )
    if (dryBuf != null) {
        val wF = wet.toFloat()
        val dF = 1f - wF
        for (i in 0 until numFrames * 2) {
            buf[i] = dryBuf[i] * dF + buf[i] * wF
        }
    }
}

/**
 * 17. Single-Band Compressor: Variable soft-knee envelope compressor with parallel dry/wet mix.
 * ソフトニー・メイクアップゲイン・パラレルミックス対応のシングルバンド・コンプレッサー処理。
 */
internal fun FairlightDspEngine.processCompressorFx(
    buf: FloatArray,
    numFrames: Int,
    sr: Int,
    p: Map<String, Float>,
    st: InsertSlotDspState
) {
    if (numFrames <= 0) return
    val threshDb = (p["thresholdDb"] ?: -18f).coerceIn(-60f, 0f)
    val ratio = (p["ratio"] ?: 4.0f).coerceIn(1.0f, 20.0f)
    val attackSec = ((p["attackMs"] ?: 10f).coerceIn(0.1f, 250f)) / 1000.0
    val releaseSec = ((p["releaseMs"] ?: 120f).coerceIn(5f, 2000f)) / 1000.0
    val kneeW = (p["kneeDb"] ?: p["knee"] ?: 6f).coerceIn(0f, 24f)
    val makeupLin = dbToLinear((p["makeUpGainDb"] ?: p["makeupDb"] ?: 2f).coerceIn(-24f, 24f)).toDouble()
    val wet = readPct01(p, "mix", 100f)

    val attCoeff = exp(-1.0 / (attackSec * sr))
    val relCoeff = exp(-1.0 / (releaseSec * sr))
    val halfK = kneeW * 0.5f

    for (f in 0 until numFrames) {
        val idxL = f * 2
        val idxR = idxL + 1
        val dryL = buf[idxL].toDouble()
        val dryR = buf[idxR].toDouble()
        val pk = max(abs(dryL), abs(dryR))
        st.env1 = if (pk > st.env1) {
            attCoeff * st.env1 + (1.0 - attCoeff) * pk
        } else {
            relCoeff * st.env1 + (1.0 - relCoeff) * pk
        }
        val envDb = if (st.env1 <= 1e-6) -120f else (20.0 * log10(st.env1)).toFloat()
        var outDb = envDb
        if (ratio > 1.001f) {
            val over = envDb - threshDb
            outDb = when {
                kneeW <= 0.01f -> if (over > 0f) threshDb + (over / ratio) else envDb
                over <= -halfK -> envDb
                over >= halfK -> threshDb + (over / ratio)
                else -> {
                    val d = over + halfK
                    envDb + ((1.0f / ratio - 1.0f) * d * d) / (2.0f * kneeW)
                }
            }
        }
        val grDb = (envDb - outDb).coerceAtLeast(0f).toDouble()
        val compGain = 10.0.pow(-grDb / 20.0) * makeupLin
        val wetL = dryL * compGain
        val wetR = dryR * compGain
        buf[idxL] = (dryL * (1.0 - wet) + wetL * wet).toFloat()
        buf[idxR] = (dryR * (1.0 - wet) + wetR * wet).toFloat()
    }
}

internal fun FairlightDspEngine.readFracDelay(delayBuf: FloatArray, writePos: Int, delaySamples: Double): Double {
    val size = delayBuf.size
    val clamped = delaySamples.coerceIn(1.0, (size - 3).toDouble())
    val intPart = clamped.toInt()
    val frac = clamped - intPart.toDouble()
    val idx0 = (writePos - intPart + size) % size
    val idx1 = (idx0 - 1 + size) % size
    return delayBuf[idx0] * (1.0 - frac) + delayBuf[idx1] * frac
}

// =========================================================================
// STATEFUL DYNAMICS STAGE (SOFT KNEE, DRY/WET, SIDECHAIN, GR METERING)
// =========================================================================

internal fun FairlightDspEngine.applyDynamicsStageStateful(
    buf: FloatArray,
    numFrames: Int,
    sr: Int,
    dyn: FairlightDynamicsSettings,
    state: StripDspState,
    sidechainKeyStereo: FloatArray?
) {
    val attackSec = (dyn.compAttackMs.coerceAtLeast(0.05f)) / 1000.0
    val releaseSec = (dyn.compReleaseMs.coerceAtLeast(1.0f)) / 1000.0
    val limReleaseSec = (dyn.limiterReleaseMs.coerceAtLeast(5.0f)) / 1000.0
    val holdSamples = ((dyn.compHoldMs.coerceAtLeast(0.0f) / 1000.0) * sr).toInt()

    val attCoeff = exp(-1.0 / (attackSec * sr))
    val relCoeff = exp(-1.0 / (releaseSec * sr))
    val limRelCoeff = exp(-1.0 / (limReleaseSec * sr))

    var envLinear = state.dynEnvLinear
    var selfEnvLinear = state.dynSelfEnvLinear
    var holdRemaining = state.dynHoldSamplesRemaining
    var wasCompressing = state.dynWasCompressing
    var limGain = state.dynLimiterGain
    val wetComp = (dyn.compDryWet / 100.0f).coerceIn(0.0f, 1.0f).toDouble()
    val limCeilingLin = dbToLinear(dyn.limiterThresholdDb).toDouble()
    val makeupLin = dbToLinear(dyn.makeUpGainDb).toDouble()

    var maxGrDb = 0.0

    for (f in 0 until numFrames) {
        val idxL = f * 2
        val idxR = idxL + 1
        val dryL = buf[idxL].toDouble()
        val dryR = buf[idxR].toDouble()

        val selfPeak = max(abs(dryL), abs(dryR))
        selfEnvLinear = if (selfPeak > selfEnvLinear) {
            attCoeff * selfEnvLinear + (1.0 - attCoeff) * selfPeak
        } else {
            relCoeff * selfEnvLinear + (1.0 - relCoeff) * selfPeak
        }

        val hasExternalKey = sidechainKeyStereo != null && idxR < sidechainKeyStereo.size
        val keySourceActive = !dyn.sidechainKeySource.equals("None", ignoreCase = true) &&
            dyn.sidechainKeySource.isNotBlank()
        val useSidechainDetector = !dyn.sidechainSend && (hasExternalKey || keySourceActive)
        // In Dynamics, `Listen` feeds the Sidechain Bus into the Compressor when Compressor is ON,
        // and auditions the raw Sidechain key signal when Compressor is OFF!
        val auditionRawKey = dyn.sidechainListen && useSidechainDetector && !dyn.compressorEnabled
        val keyL = if (useSidechainDetector) {
            if (hasExternalKey) sidechainKeyStereo!![idxL].toDouble() else 0.0
        } else {
            dryL
        }
        val keyR = if (useSidechainDetector) {
            if (hasExternalKey) sidechainKeyStereo!![idxR].toDouble() else 0.0
        } else {
            dryR
        }

        val peak = max(abs(keyL), abs(keyR))
        envLinear = if (peak > envLinear) {
            attCoeff * envLinear + (1.0 - attCoeff) * peak
        } else {
            if (holdRemaining > 0) {
                holdRemaining--
                envLinear
            } else {
                relCoeff * envLinear + (1.0 - relCoeff) * peak
            }
        }

        val envDb = if (envLinear <= 1e-6) -120.0f else (20.0 * log10(envLinear)).toFloat()
        val compressingNow = dyn.compressorEnabled && envDb > dyn.compThresholdDb
        if (compressingNow) {
            wasCompressing = true
            holdRemaining = holdSamples
        } else if (wasCompressing) {
            wasCompressing = false
        }

        // Compute Gate (in series) + Soft-Knee Compressor (with parallel Dry/Wet strictly on Compressor) + Limiter:
        // When Sidechain Key drives the Compressor, Gate/Expander tracks smoothed `selfEnvLinear` (zero zero-crossing distortion!).
        var gateAttenDb = 0.0f
        if (dyn.gateEnabled) {
            val gateDetDb = if (useSidechainDetector) {
                if (selfEnvLinear <= 1e-6) -120.0f else (20.0 * log10(selfEnvLinear)).toFloat()
            } else {
                envDb
            }
            if (gateDetDb < dyn.gateThresholdDb) {
                val below = dyn.gateThresholdDb - gateDetDb
                val slope = if (dyn.gateIsExpander) (dyn.gateRatio.coerceIn(1.0f, 20.0f) - 1.0f) else 20.0f
                gateAttenDb = (below * slope).coerceIn(0.0f, dyn.gateRangeDb.coerceAtLeast(0.0f))
            }
        }

        val compInputDb = envDb - if (useSidechainDetector) 0.0f else gateAttenDb
        var compProcessedDb = compInputDb
        if (dyn.compressorEnabled) {
            val ratio = dyn.compRatio.coerceAtLeast(1.0f)
            val kneeW = dyn.compKnee.coerceIn(0.0f, 24.0f)
            if (ratio > 1.0f) {
                val over = compProcessedDb - dyn.compThresholdDb
                val halfK = kneeW * 0.5f
                compProcessedDb = when {
                    kneeW <= 0.01f -> if (over > 0f) dyn.compThresholdDb + (over / ratio) else compProcessedDb
                    over <= -halfK -> compProcessedDb
                    over >= halfK -> dyn.compThresholdDb + (over / ratio)
                    else -> {
                        val d = over + halfK
                        compProcessedDb + ((1.0f / ratio - 1.0f) * d * d) / (2.0f * kneeW)
                    }
                }
            }
        }

        val compGrDb = (compInputDb - compProcessedDb).coerceAtLeast(0.0f)
        val gateLin = 10.0.pow(-gateAttenDb.toDouble() / 20.0)
        val compBlendLin = (1.0 - wetComp) + wetComp * 10.0.pow(-compGrDb.toDouble() / 20.0)

        var procL = dryL * gateLin * compBlendLin * makeupLin
        var procR = dryR * gateLin * compBlendLin * makeupLin

        var limGrDb = 0.0
        if (dyn.limiterEnabled) {
            val postPeak = max(abs(procL), abs(procR))
            val reqLimGain = if (postPeak > limCeilingLin && postPeak > 1e-9) limCeilingLin / postPeak else 1.0
            limGain = if (reqLimGain < limGain) reqLimGain else limRelCoeff * limGain + (1.0 - limRelCoeff) * reqLimGain
            procL = (procL * limGain).coerceIn(-limCeilingLin, limCeilingLin)
            procR = (procR * limGain).coerceIn(-limCeilingLin, limCeilingLin)
            if (limGain < 0.999) {
                limGrDb = (-20.0 * log10(limGain.coerceAtLeast(1e-4))).coerceAtLeast(0.0)
            }
        }

        val compEffectiveGrDb = (-20.0 * log10(compBlendLin.coerceAtLeast(1e-6))).coerceAtLeast(0.0)
        val totalGrDb = gateAttenDb.toDouble() + compEffectiveGrDb + limGrDb
        if (totalGrDb > maxGrDb) maxGrDb = totalGrDb

        if (auditionRawKey) {
            buf[idxL] = (keyL * makeupLin).toFloat()
            buf[idxR] = (keyR * makeupLin).toFloat()
        } else {
            buf[idxL] = procL.toFloat()
            buf[idxR] = procR.toFloat()
        }
    }

    state.dynEnvLinear = envLinear
    state.dynSelfEnvLinear = selfEnvLinear
    state.dynHoldSamplesRemaining = holdRemaining
    state.dynWasCompressing = wasCompressing
    state.dynLimiterGain = limGain
    state.lastGainReductionDb = maxGrDb.toFloat().coerceIn(0f, 48f)
}

// =========================================================================
// STATEFUL 6-BAND CASCADED EQ STAGE + PERSONALITY COLORATION
// =========================================================================

internal fun FairlightDspEngine.applySixBandEqStageStateful(
    buf: FloatArray,
    numFrames: Int,
    sr: Int,
    bands: List<FairlightEqBand>,
    personality: String,
    state: StripDspState
) {
    val srDouble = sr.toDouble()
    bands.forEachIndexed { idx, band ->
        if (!band.enabled) return@forEachIndexed
        val slot = state.eqSlots[idx.coerceIn(0, state.eqSlots.lastIndex)]
        val cascade = computeBandCascade(band, srDouble, personality)
        val onePole = cascade.onePole
        val bqList = cascade.biquads

        for (f in 0 until numFrames) {
            val idxL = f * 2
            val idxR = idxL + 1
            var sL = buf[idxL].toDouble()
            var sR = buf[idxR].toDouble()

            if (onePole != null) {
                sL = slot.onePoleL.process(sL, onePole)
                sR = slot.onePoleR.process(sR, onePole)
            }
            if (bqList.isNotEmpty()) {
                sL = slot.biquad1L.process(sL, bqList[0])
                sR = slot.biquad1R.process(sR, bqList[0])
                if (bqList.size >= 2) {
                    sL = slot.biquad2L.process(sL, bqList[1])
                    sR = slot.biquad2R.process(sR, bqList[1])
                }
            }

            buf[idxL] = sL.toFloat()
            buf[idxR] = sR.toFloat()
        }
    }

    // Subtle musical analog saturation for Earth / Fire personalities (unity small-signal slope: tanh(x * drive) / drive)
    val pNorm = personality.trim().lowercase(Locale.US)
    if (pNorm == "earth" || pNorm == "fire") {
        val drive = if (pNorm == "fire") 1.10 else 1.045
        val invDrive = 1.0 / drive
        val blend = if (pNorm == "fire") 0.35 else 0.22
        for (i in 0 until numFrames * 2) {
            val x = buf[i].toDouble()
            val sat = tanh(x * drive) * invDrive
            buf[i] = (x * (1.0 - blend) + sat * blend).toFloat()
        }
    }
}

// =========================================================================
// FILTER CASCADE & RBJ AUDIO EQ COOKBOOK COEFFICIENTS (6/12/18/24 dB/oct)
// =========================================================================

internal fun FairlightDspEngine.computeBandCascade(
    band: FairlightEqBand,
    sr: Double,
    personality: String = "Clean"
): BandFilterCascade {
    val f0 = (band.frequencyHz.takeIf { it.isFinite() } ?: 1000f).toDouble().coerceIn(10.0, sr * 0.48)
    val rawQ = (band.qFactor.takeIf { it.isFinite() } ?: 0.707f).toDouble().coerceIn(0.1, 24.0)
    val rawGain = (band.gainDb.takeIf { it.isFinite() } ?: 0f).toDouble().coerceIn(-30.0, 30.0)

    // Apply Fairlight EQ Personality Q/Gain shaping
    val pNorm = personality.trim().lowercase(Locale.US)
    val (qPers, gainPers) = when (pNorm) {
        "earth" -> (rawQ * 0.88).coerceIn(0.1, 24.0) to (if (f0 < 350.0) rawGain * 1.06 else rawGain)
        "air" -> (if (f0 > 3500.0) rawQ * 0.90 else rawQ).coerceIn(0.1, 24.0) to (if (f0 > 4000.0) rawGain * 1.08 else rawGain)
        "ice" -> (rawQ * 1.18).coerceIn(0.1, 24.0) to rawGain
        "fire" -> {
            val propQ = rawQ * (1.0 + 0.02 * abs(rawGain))
            propQ.coerceIn(0.1, 24.0) to (rawGain * 1.05).coerceIn(-30.0, 30.0)
        }
        else -> rawQ to rawGain
    }

    val qRatio = (qPers / 0.70710678).coerceIn(0.25, 8.0)

    return when (band.shape) {
        EqFilterShape.HPF_6 -> BandFilterCascade(
            onePole = computeOnePoleHighPass(f0, sr),
            biquads = emptyList()
        )
        EqFilterShape.HPF_12 -> BandFilterCascade(
            onePole = null,
            biquads = listOf(computeRbjHighPass(f0, qPers, sr))
        )
        EqFilterShape.HPF_18 -> BandFilterCascade(
            onePole = computeOnePoleHighPass(f0, sr),
            biquads = listOf(computeRbjHighPass(f0, (1.0 * qRatio).coerceIn(0.2, 20.0), sr))
        )
        EqFilterShape.HPF_24 -> BandFilterCascade(
            onePole = null,
            biquads = listOf(
                computeRbjHighPass(f0, (0.5411961 * qRatio).coerceIn(0.2, 20.0), sr),
                computeRbjHighPass(f0, (1.3065630 * qRatio).coerceIn(0.2, 20.0), sr)
            )
        )
        EqFilterShape.LPF_6 -> BandFilterCascade(
            onePole = computeOnePoleLowPass(f0, sr),
            biquads = emptyList()
        )
        EqFilterShape.LPF_12 -> BandFilterCascade(
            onePole = null,
            biquads = listOf(computeRbjLowPass(f0, qPers, sr))
        )
        EqFilterShape.LPF_18 -> BandFilterCascade(
            onePole = computeOnePoleLowPass(f0, sr),
            biquads = listOf(computeRbjLowPass(f0, (1.0 * qRatio).coerceIn(0.2, 20.0), sr))
        )
        EqFilterShape.LPF_24 -> BandFilterCascade(
            onePole = null,
            biquads = listOf(
                computeRbjLowPass(f0, (0.5411961 * qRatio).coerceIn(0.2, 20.0), sr),
                computeRbjLowPass(f0, (1.3065630 * qRatio).coerceIn(0.2, 20.0), sr)
            )
        )
        EqFilterShape.BELL, EqFilterShape.NOTCH, EqFilterShape.LOW_SHELF, EqFilterShape.HIGH_SHELF -> {
            val modBand = band.copy(
                frequencyHz = f0.toFloat(),
                qFactor = qPers.toFloat(),
                gainDb = gainPers.toFloat()
            )
            BandFilterCascade(
                onePole = null,
                biquads = listOf(computeBandCoeffs(modBand, sr))
            )
        }
    }
}

internal fun FairlightDspEngine.computeOnePoleHighPass(f0: Double, sr: Double): OnePoleCoeffs {
    val wc = tan(PI * f0.coerceIn(5.0, sr * 0.48) / sr)
    val g = 1.0 / (1.0 + wc)
    return OnePoleCoeffs(b0 = g, b1 = -g, a1 = (wc - 1.0) * g)
}

internal fun FairlightDspEngine.computeOnePoleLowPass(f0: Double, sr: Double): OnePoleCoeffs {
    val wc = tan(PI * f0.coerceIn(5.0, sr * 0.48) / sr)
    val norm = 1.0 / (1.0 + wc)
    val b = wc * norm
    return OnePoleCoeffs(b0 = b, b1 = b, a1 = (wc - 1.0) * norm)
}

internal fun FairlightDspEngine.computeRbjHighPass(f0: Double, q: Double, sr: Double): BiquadCoeffs {
    val w0 = 2.0 * PI * f0.coerceIn(10.0, sr * 0.48) / sr
    val cosW0 = cos(w0)
    val alpha = sin(w0) / (2.0 * q.coerceIn(0.1, 24.0))
    val b0 = (1.0 + cosW0) * 0.5
    val b1 = -(1.0 + cosW0)
    val b2 = (1.0 + cosW0) * 0.5
    val a0 = 1.0 + alpha
    val a1 = -2.0 * cosW0
    val a2 = 1.0 - alpha
    val invA0 = 1.0 / a0.coerceAtLeast(1e-12)
    return BiquadCoeffs(b0 * invA0, b1 * invA0, b2 * invA0, a1 * invA0, a2 * invA0)
}

internal fun FairlightDspEngine.computeRbjLowPass(f0: Double, q: Double, sr: Double): BiquadCoeffs {
    val w0 = 2.0 * PI * f0.coerceIn(10.0, sr * 0.48) / sr
    val cosW0 = cos(w0)
    val alpha = sin(w0) / (2.0 * q.coerceIn(0.1, 24.0))
    val b0 = (1.0 - cosW0) * 0.5
    val b1 = 1.0 - cosW0
    val b2 = (1.0 - cosW0) * 0.5
    val a0 = 1.0 + alpha
    val a1 = -2.0 * cosW0
    val a2 = 1.0 - alpha
    val invA0 = 1.0 / a0.coerceAtLeast(1e-12)
    return BiquadCoeffs(b0 * invA0, b1 * invA0, b2 * invA0, a1 * invA0, a2 * invA0)
}

internal fun FairlightDspEngine.computeRbjBandpassCoeffs(f0: Double, q: Double, sr: Double): BiquadCoeffs {
    val w0 = 2.0 * PI * f0.coerceIn(20.0, sr * 0.48) / sr
    val cosW0 = cos(w0)
    val alpha = sin(w0) / (2.0 * q.coerceIn(0.2, 24.0))
    val a0 = 1.0 + alpha
    val invA0 = 1.0 / a0.coerceAtLeast(1e-12)
    return BiquadCoeffs(
        b0 = alpha * invA0,
        b1 = 0.0,
        b2 = -alpha * invA0,
        a1 = (-2.0 * cosW0) * invA0,
        a2 = (1.0 - alpha) * invA0
    )
}

internal fun FairlightDspEngine.computeBandCoeffs(band: FairlightEqBand, sr: Double): BiquadCoeffs {
    val f0 = band.frequencyHz.toDouble().coerceIn(10.0, sr * 0.48)
    val q = band.qFactor.toDouble().coerceIn(0.1, 24.0)
    val gainDb = band.gainDb.toDouble().coerceIn(-30.0, 30.0)

    val w0 = 2.0 * PI * f0 / sr
    val cosW0 = cos(w0)
    val sinW0 = sin(w0)
    val alpha = sinW0 / (2.0 * q)
    val aAmp = 10.0.pow(gainDb / 40.0)

    var b0: Double
    var b1: Double
    var b2: Double
    var a0: Double
    var a1: Double
    var a2: Double

    when (band.shape) {
        EqFilterShape.BELL -> {
            b0 = 1.0 + alpha * aAmp
            b1 = -2.0 * cosW0
            b2 = 1.0 - alpha * aAmp
            a0 = 1.0 + alpha / aAmp
            a1 = -2.0 * cosW0
            a2 = 1.0 - alpha / aAmp
        }
        EqFilterShape.NOTCH -> {
            b0 = 1.0
            b1 = -2.0 * cosW0
            b2 = 1.0
            a0 = 1.0 + alpha
            a1 = -2.0 * cosW0
            a2 = 1.0 - alpha
        }
        EqFilterShape.LOW_SHELF -> {
            val twoSqrtAAlpha = 2.0 * sqrt(aAmp) * alpha
            b0 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cosW0 + twoSqrtAAlpha)
            b1 = 2.0 * aAmp * ((aAmp - 1.0) - (aAmp + 1.0) * cosW0)
            b2 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cosW0 - twoSqrtAAlpha)
            a0 = (aAmp + 1.0) + (aAmp - 1.0) * cosW0 + twoSqrtAAlpha
            a1 = -2.0 * ((aAmp - 1.0) + (aAmp + 1.0) * cosW0)
            a2 = (aAmp + 1.0) + (aAmp - 1.0) * cosW0 - twoSqrtAAlpha
        }
        EqFilterShape.HIGH_SHELF -> {
            val twoSqrtAAlpha = 2.0 * sqrt(aAmp) * alpha
            b0 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cosW0 + twoSqrtAAlpha)
            b1 = -2.0 * aAmp * ((aAmp - 1.0) + (aAmp + 1.0) * cosW0)
            b2 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cosW0 - twoSqrtAAlpha)
            a0 = (aAmp + 1.0) - (aAmp - 1.0) * cosW0 + twoSqrtAAlpha
            a1 = 2.0 * ((aAmp - 1.0) - (aAmp + 1.0) * cosW0)
            a2 = (aAmp + 1.0) - (aAmp - 1.0) * cosW0 - twoSqrtAAlpha
        }
        EqFilterShape.HPF_6, EqFilterShape.HPF_12, EqFilterShape.HPF_18, EqFilterShape.HPF_24 -> {
            b0 = (1.0 + cosW0) * 0.5
            b1 = -(1.0 + cosW0)
            b2 = (1.0 + cosW0) * 0.5
            a0 = 1.0 + alpha
            a1 = -2.0 * cosW0
            a2 = 1.0 - alpha
        }
        EqFilterShape.LPF_6, EqFilterShape.LPF_12, EqFilterShape.LPF_18, EqFilterShape.LPF_24 -> {
            b0 = (1.0 - cosW0) * 0.5
            b1 = 1.0 - cosW0
            b2 = (1.0 - cosW0) * 0.5
            a0 = 1.0 + alpha
            a1 = -2.0 * cosW0
            a2 = 1.0 - alpha
        }
    }

    val invA0 = 1.0 / a0.coerceAtLeast(1e-12)
    return BiquadCoeffs(
        b0 = b0 * invA0,
        b1 = b1 * invA0,
        b2 = b2 * invA0,
        a1 = a1 * invA0,
        a2 = a2 * invA0
    )
}

/**
 * ITU-R BS.1770-4 Stage 1 (+4 dB high-shelf head acoustics) & Stage 2 (RLB high-pass) coefficients.
 */
internal fun FairlightDspEngine.computeBs1770KWeightingCoeffs(sampleRate: Int): Pair<BiquadCoeffs, BiquadCoeffs> {
    if (sampleRate == 48000) {
        val stage1 = BiquadCoeffs(
            b0 = 1.53512485958697,
            b1 = -2.69169618940638,
            b2 = 1.19839281085285,
            a1 = -1.69065929318241,
            a2 = 0.73248077421585
        )
        val stage2 = BiquadCoeffs(
            b0 = 1.0,
            b1 = -2.0,
            b2 = 1.0,
            a1 = -1.99004745483398,
            a2 = 0.99007225036621
        )
        return stage1 to stage2
    }

    val sr = sampleRate.toDouble()
    val f0Shelf = 1681.974450955533
    val gShelf = 3.999843853973347
    val qShelf = 0.7071752369554196
    val k1 = tan(PI * f0Shelf / sr)
    val vh = 10.0.pow(gShelf / 20.0)
    val vb = vh.pow(0.4996667741545416)
    val a0s = 1.0 + k1 / qShelf + k1 * k1
    val stage1 = BiquadCoeffs(
        b0 = (vh + vb * k1 / qShelf + k1 * k1) / a0s,
        b1 = 2.0 * (k1 * k1 - vh) / a0s,
        b2 = (vh - vb * k1 / qShelf + k1 * k1) / a0s,
        a1 = 2.0 * (k1 * k1 - 1.0) / a0s,
        a2 = (1.0 - k1 / qShelf + k1 * k1) / a0s
    )

    val f0Hp = 38.13547087602444
    val qHp = 0.5003270373238773
    val k2 = tan(PI * f0Hp / sr)
    val a0h = 1.0 + k2 / qHp + k2 * k2
    val stage2 = BiquadCoeffs(
        b0 = 1.0 / a0h,
        b1 = -2.0 / a0h,
        b2 = 1.0 / a0h,
        a1 = 2.0 * (k2 * k2 - 1.0) / a0h,
        a2 = (1.0 - k2 / qHp + k2 * k2) / a0h
    )
    return stage1 to stage2
}

/**
 * ITU-R BS.1770-4 Annex 2 48-tap (4x12 polyphase) FIR True Peak reconstructor.
 * [oldestIdx] points to the oldest sample `x[n - 11]` in the 12-sample circular history [hist12],
 * and `(oldestIdx + 11) % 12` holds the newest sample `x[n]`.
 */
internal fun FairlightDspEngine.evaluateBs1770TruePeak4x(hist12: DoubleArray, oldestIdx: Int): Double {
    var maxPeak = 0.0
    for (phase in 0 until 4) {
        val taps = BS1770_TRUE_PEAK_POLYPHASE_4X12[phase]
        var acc = 0.0
        var ringIdx = oldestIdx
        for (j in 0 until 12) {
            // Reverse impulse response h[4*j + phase] convolved with x[n - j]:
            // newest sample x[n] is at (oldestIdx + 11) % 12 -> j_newest = 11 -> taps[11 - k] or taps[k]!
            // Because Phase 3 == reverse(Phase 0) and Phase 2 == reverse(Phase 1), both causal directions
            // span the exact same 4 fractional inter-sample phases!
            acc += taps[j] * hist12[ringIdx]
            ringIdx++
            if (ringIdx == 12) ringIdx = 0
        }
        val a = abs(acc)
        if (a > maxPeak) maxPeak = a
    }
    return maxPeak
}

internal fun FairlightDspEngine.dbToLinearImpl(db: Float): Float {
    if (!db.isFinite() || db <= -99.9f) return 0.0f
    return 10.0.pow(db.toDouble() / 20.0).toFloat()
}
