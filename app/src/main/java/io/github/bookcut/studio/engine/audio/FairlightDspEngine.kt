package io.github.bookcut.studio.engine.audio

import io.github.bookcut.studio.core.model.AppliedEffectInstance
import io.github.bookcut.studio.core.model.FairlightChannelStrip
import io.github.bookcut.studio.core.model.FairlightDynamicsSettings
import io.github.bookcut.studio.core.model.FairlightEqBand
import io.github.bookcut.studio.core.model.FairlightStageBlock
import io.github.bookcut.studio.core.model.LoudnessMeterReading
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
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
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Parameter metadata descriptor for the 14 built-in Fairlight FX processors (`FairlightFxPluginModalDialog`).
 * 内蔵 14 種オーディオ FX プラグインのパラメータ定義メタデータ。
 */
data class FairlightFxParamSpec(
    val key: String,
    val label: String,
    val unit: String,
    val minVal: Float,
    val maxVal: Float,
    val defaultVal: Float
)

/**
 * Pure-Kotlin 64-bit internal precision Audio DSP Engine & Channel Strip Pipeline for BookCut Studio.
 *
 * Core Responsibilities:
 * - Manages click-free stateful per-strip (`strip.id`) Direct-Form II Transposed biquad cascades,
 *   dynamics envelope followers, sidechain key buses, automatic BGM ducking, and isolated offline
 *   render sessions ([DspRenderSession], [StreamingBs1770Session], [ClipVoiceDialogProcessor]).
 * - Executes reorderable channel strip signal chains (`FX -> DY -> EQ` in any permutation via [reorderStageBlock]),
 *   polarity inversion, input trim, 2D/3D stereo/binaural panning (ITD delay + head-shadow ILD + LFE crossover),
 *   and 16/24/32f RIFF WAVE export.
 * - Delegates FFT RTA spectrum analysis, BS.1770-4 loudness measurement, SFX synthesis, AI Voice Isolation /
 *   Dialogue Leveler, 14-plugin Insert FX, Soft-Knee Dynamics, and 6-Band RBJ Parametric EQ to sibling files.
 *
 * BookCut Studio 向けの純 Kotlin 64-bit 倍精度内部演算オーディオ DSP エンジンおよびチャンネルストリップ基盤。
 *
 * 主な役割:
 * - ストリップ単位の Direct Form II Transposed バイクアッド遅延状態、ダイナミクス包絡線、サイドチェインキーバス、
 *   自動ダッキング、およびオフライン書き出し用の独立セッション ([DspRenderSession], [StreamingBs1770Session],
 *   [ClipVoiceDialogProcessor]) をノイズレス（ゼロクリック）で管理します。
 * - 任意の順序に並べ替え可能なストリップ信号経路 (`FX -> DY -> EQ`)、位相反転、入力トリム、2D/3D ステレオ・
 *   バイノーラルパンニング（両耳間時間差 ITD・頭部陰影 ILD・LFE ローパス）、RIFF WAVE 書き出しを実行します。
 * - FFT スペクトラム解析、ITU-R BS.1770-4 ラウドネス計測、効果音合成、AI 音声分離/レベラー、14 種インサート FX、
 *   ダイナミクス、6 バンド RBJ パラメトリック EQ を同一パッケージの機能別ファイルへ委譲します。
 */
object FairlightDspEngine {

    /** Complete 14-plugin Audio FX catalog. */
    val FAIRLIGHT_FX_CATALOG: List<String> = listOf(
        "Reverb",
        "Delay",
        "Chorus",
        "Flanger",
        "Modulation",
        "De-Esser",
        "De-Hummer",
        "Noise Reduction",
        "Dialogue Processor",
        "Vocal Channel",
        "Multiband Compressor",
        "Limiter",
        "Soft Clipper",
        "Stereo Fixer"
    )

    val EQ_PERSONALITIES: List<String> = listOf("Clean", "Earth", "Air", "Ice", "Fire")

    internal const val FFT_SIZE = 2048
    internal const val FFT_HALF = FFT_SIZE / 2
    const val RTA_BIN_COUNT = 64

    // Precomputed 2048-point Hann window & bit-reversal table for zero-allocation FFT execution
    internal val hannWindow = DoubleArray(FFT_SIZE) { n ->
        0.5 * (1.0 - cos(2.0 * PI * n.toDouble() / (FFT_SIZE - 1).toDouble()))
    }
    internal val bitReverseTable = IntArray(FFT_SIZE) { idx ->
        var x = idx
        var rev = 0
        var bits = 11 // log2(2048) = 11
        while (bits > 0) {
            rev = (rev shl 1) or (x and 1)
            x = x ushr 1
            bits--
        }
        rev
    }

    // Persistent per-strip DSP state map for click-free chunk continuity
    internal val stripStates = ConcurrentHashMap<String, StripDspState>()

    // Persistent per-clip Voice Isolation & Dialogue Leveler DSP state map
    internal val clipVoiceDialogStates = ConcurrentHashMap<String, VoiceDialogDspState>()

    // Persistent per-clip/track automatic ducking (`audioDuckingListen`) envelope state map
    internal val clipAutoDuckStates = ConcurrentHashMap<String, AutoDuckDspState>()

    // Persistent sidechain bus buffer registry (e.g. strip with `sidechainSend = true` feeds key bus)
    internal val sidechainBusLock = Any()
    internal var latestSidechainKeyStereo: FloatArray = FloatArray(0)
    internal var latestSidechainHasSend: Boolean = false

    /**
     * ITU-R BS.1770-4 Annex 2 Table 3 48-tap (4-phase x 12-tap polyphase) FIR True Peak filter,
     * with each 12-tap phase normalized to exact unit DC sum (`1.0`) for `0.00 dBTP` calibration.
     */
    internal val BS1770_TRUE_PEAK_POLYPHASE_4X12: Array<DoubleArray> = run {
        val rawPhases = arrayOf(
            doubleArrayOf(
                0.0017089843750, 0.0109863281250, -0.0196533203125, 0.0332031250000,
                -0.0594482421875, 0.1373291015625, 0.9721679687500, -0.1022949218750,
                0.0476074218750, -0.0266113281250, 0.0148925781250, -0.0083007812500
            ),
            doubleArrayOf(
                -0.00291748046875, 0.0292968750000, -0.0517578125000, 0.0891113281250,
                -0.1665039062500, 0.4650878906250, 0.7797851562500, -0.2003173828125,
                0.1015625000000, -0.0582275390625, 0.0330810546875, -0.0189208984375
            ),
            doubleArrayOf(
                -0.0189208984375, 0.0330810546875, -0.0582275390625, 0.1015625000000,
                -0.2003173828125, 0.7797851562500, 0.4650878906250, -0.1665039062500,
                0.0891113281250, -0.0517578125000, 0.0292968750000, -0.00291748046875
            ),
            doubleArrayOf(
                -0.0083007812500, 0.0148925781250, -0.0266113281250, 0.0476074218750,
                -0.1022949218750, 0.9721679687500, 0.1373291015625, -0.0594482421875,
                0.0332031250000, -0.0196533203125, 0.0109863281250, 0.0017089843750
            )
        )
        Array(4) { p ->
            val sum = rawPhases[p].sum().takeIf { abs(it) > 1e-9 } ?: 1.0
            DoubleArray(12) { j -> rawPhases[p][j] / sum }
        }
    }

    /**
     * Isolated per-render DSP state container used by offline Deliver exports & Fairlight Bounces
     * so background rendering never collides with or resets live Fairlight playback states.
     */
    class DspRenderSession {
        internal val stripStates = ConcurrentHashMap<String, StripDspState>()
        internal val clipVoiceDialogStates = ConcurrentHashMap<String, VoiceDialogDspState>()
        internal val clipAutoDuckStates = ConcurrentHashMap<String, AutoDuckDspState>()
        private val sidechainLock = Any()
        private var sidechainKeyStereo: FloatArray = FloatArray(0)
        private var sidechainHasSend: Boolean = false

        fun clearSidechainKeyBuffer(requiredSize: Int = 0) {
            synchronized(sidechainLock) {
                sidechainHasSend = false
                if (requiredSize <= 0) {
                    if (sidechainKeyStereo.isNotEmpty()) sidechainKeyStereo.fill(0f)
                } else if (sidechainKeyStereo.size != requiredSize) {
                    sidechainKeyStereo = FloatArray(requiredSize)
                } else {
                    sidechainKeyStereo.fill(0f)
                }
            }
        }

        fun accumulateSidechainKeyBuffer(interleavedStereo: FloatArray) {
            if (interleavedStereo.isEmpty()) return
            synchronized(sidechainLock) {
                sidechainHasSend = true
                if (sidechainKeyStereo.size < interleavedStereo.size) {
                    val expanded = FloatArray(interleavedStereo.size)
                    if (sidechainKeyStereo.isNotEmpty()) {
                        System.arraycopy(sidechainKeyStereo, 0, expanded, 0, sidechainKeyStereo.size)
                    }
                    sidechainKeyStereo = expanded
                }
                for (i in interleavedStereo.indices) {
                    val v = interleavedStereo[i]
                    if (v.isFinite() && v != 0f) {
                        sidechainKeyStereo[i] = (sidechainKeyStereo[i] + v).coerceIn(-8f, 8f)
                    }
                }
            }
        }

        fun publishSidechainKeyBuffer(interleavedStereo: FloatArray) {
            synchronized(sidechainLock) {
                sidechainHasSend = interleavedStereo.isNotEmpty()
                if (sidechainKeyStereo.size != interleavedStereo.size) {
                    sidechainKeyStereo = interleavedStereo.copyOf()
                } else {
                    System.arraycopy(interleavedStereo, 0, sidechainKeyStereo, 0, interleavedStereo.size)
                }
            }
        }

        fun getSidechainKeySnapshot(requiredSize: Int): FloatArray? {
            synchronized(sidechainLock) {
                if (!sidechainHasSend || sidechainKeyStereo.isEmpty()) return null
                return sidechainKeyStereo.copyOf(requiredSize)
            }
        }

        fun getLastGainReductionDb(stripId: String, stateKeySuffix: String = ""): Float {
            val key = if (stateKeySuffix.isEmpty()) stripId else "$stripId$stateKeySuffix"
            return stripStates[key]?.lastGainReductionDb?.coerceIn(0f, 48f) ?: 0f
        }
    }

    /**
     * Dedicated streaming ITU-R BS.1770-4 K-weighted loudness + 4x True Peak session
     * for full-duration offline measurement in bounded 4096-sample chunks (O(1) chunk memory).
     */
    class StreamingBs1770Session(private val sampleRate: Int = 48_000) {
        private val inner = RealtimeBs1770State()
        private var lastReading = LoudnessMeterReading(
            momentaryLufs = -70f,
            shortTermLufs = -70f,
            shortTermMaxLufs = -70f,
            loudnessRangeLu = 0f,
            integratedLufs = -70f,
            truePeakDbtp = -100f,
            isPaused = false
        )

        fun pushChunk(interleavedStereo: FloatArray): LoudnessMeterReading {
            if (interleavedStereo.isNotEmpty()) {
                lastReading = inner.pushChunk(interleavedStereo, sampleRate)
            }
            return lastReading
        }

        fun pushInterleavedStereo(interleavedStereo: FloatArray, frameCount: Int = interleavedStereo.size / 2): LoudnessMeterReading {
            val neededLen = (frameCount.coerceAtLeast(0) * 2).coerceAtMost(interleavedStereo.size)
            if (neededLen <= 0) return lastReading
            val slice = if (neededLen == interleavedStereo.size) {
                interleavedStereo
            } else {
                interleavedStereo.copyOfRange(0, neededLen)
            }
            return pushChunk(slice)
        }

        fun finish(): LoudnessMeterReading = lastReading
    }

    // Persistent sliding-window BS.1770-4 loudness analyzer state for real-time playback
    internal val realtimeLoudnessLock = Any()
    internal val realtimeLoudnessState = RealtimeBs1770State()

    // Persistent 2048-sample ring buffer for RTA FFT spectrum analysis
    internal val spectrumLock = Any()
    internal val spectrumRing = FloatArray(FFT_SIZE)
    internal var spectrumWritePos = 0
    internal var spectrumSamplesFilled = 0
    internal var smoothedSpectrumBinsDb: FloatArray? = null

    /**
     * Clears persistent Biquad delay lines, FX buffers, Dynamics envelopes, FFT ring, and/or
     * realtime loudness sliding windows on transport seek/stop so old tails never click or bleed.
     */
    fun resetState(stripId: String? = null) {
        if (stripId != null) {
            stripStates.remove(stripId)
            clipVoiceDialogStates.remove(stripId)
            clipAutoDuckStates.remove(stripId)
        } else {
            stripStates.clear()
            clipVoiceDialogStates.clear()
            clipAutoDuckStates.clear()
            synchronized(sidechainBusLock) {
                latestSidechainKeyStereo = FloatArray(0)
                latestSidechainHasSend = false
            }
            synchronized(spectrumLock) {
                spectrumRing.fill(0f)
                spectrumWritePos = 0
                spectrumSamplesFilled = 0
                smoothedSpectrumBinsDb = null
            }
            resetRealtimeLoudness()
        }
    }

    /**
     * Clears transient Biquad/Compressor/Insert-FX delay lines on non-contiguous timeline seek
     * WITHOUT wiping accumulated ITU-R BS.1770-4 Integrated/Short-Term/LRA/True-Peak loudness history.
     */
    fun resetFilterStateOnSeek() {
        stripStates.clear()
        clipVoiceDialogStates.clear()
        clipAutoDuckStates.clear()
        synchronized(sidechainBusLock) {
            latestSidechainKeyStereo = FloatArray(0)
            latestSidechainHasSend = false
        }
        synchronized(spectrumLock) {
            spectrumRing.fill(0f)
            spectrumWritePos = 0
            spectrumSamplesFilled = 0
        }
        synchronized(realtimeLoudnessLock) {
            realtimeLoudnessState.resetFilterStateOnSeek()
        }
    }

    fun resetRealtimeLoudness() {
        synchronized(realtimeLoudnessLock) {
            realtimeLoudnessState.reset()
        }
    }

    /** Returns the latest positive Gain Reduction magnitude in dB (`0f..48f`) measured on [stripId]. */
    fun getLastGainReductionDb(stripId: String, stateKeySuffix: String = ""): Float {
        val key = if (stateKeySuffix.isEmpty()) stripId else "$stripId$stateKeySuffix"
        return stripStates[key]?.lastGainReductionDb?.coerceIn(0f, 48f) ?: 0f
    }

    /** Zeroes/clears the shared Fairlight Sidechain Key Bus at the start of a mix chunk or when senders go silent. */
    fun clearSidechainKeyBuffer(requiredSize: Int = 0) {
        synchronized(sidechainBusLock) {
            latestSidechainHasSend = false
            if (requiredSize <= 0) {
                if (latestSidechainKeyStereo.isNotEmpty()) {
                    latestSidechainKeyStereo.fill(0f)
                }
            } else if (latestSidechainKeyStereo.size != requiredSize) {
                latestSidechainKeyStereo = FloatArray(requiredSize)
            } else {
                latestSidechainKeyStereo.fill(0f)
            }
        }
    }

    /** Accumulates (sums) a stereo key buffer into the current chunk's shared Fairlight Sidechain Key Bus. */
    fun accumulateSidechainKeyBuffer(interleavedStereo: FloatArray) {
        if (interleavedStereo.isEmpty()) return
        synchronized(sidechainBusLock) {
            latestSidechainHasSend = true
            if (latestSidechainKeyStereo.size < interleavedStereo.size) {
                val expanded = FloatArray(interleavedStereo.size)
                if (latestSidechainKeyStereo.isNotEmpty()) {
                    System.arraycopy(latestSidechainKeyStereo, 0, expanded, 0, latestSidechainKeyStereo.size)
                }
                latestSidechainKeyStereo = expanded
            }
            for (i in interleavedStereo.indices) {
                val v = interleavedStereo[i]
                if (v.isFinite() && v != 0f) {
                    latestSidechainKeyStereo[i] = (latestSidechainKeyStereo[i] + v).coerceIn(-8f, 8f)
                }
            }
        }
    }

    /** Publishes a stereo buffer into the shared Fairlight Sidechain Key Bus when `sidechainSend` is active. */
    fun publishSidechainKeyBuffer(interleavedStereo: FloatArray) {
        synchronized(sidechainBusLock) {
            latestSidechainHasSend = interleavedStereo.isNotEmpty()
            if (latestSidechainKeyStereo.size != interleavedStereo.size) {
                latestSidechainKeyStereo = interleavedStereo.copyOf()
            } else {
                System.arraycopy(interleavedStereo, 0, latestSidechainKeyStereo, 0, interleavedStereo.size)
            }
        }
    }

    fun getSidechainKeySnapshot(requiredSize: Int): FloatArray? {
        synchronized(sidechainBusLock) {
            if (!latestSidechainHasSend || latestSidechainKeyStereo.isEmpty()) return null
            return latestSidechainKeyStereo.copyOf(requiredSize)
        }
    }

    /**
     * Stateful automatic clip-level sidechain ducking (`clip.properties.audioDuckingListen == true`),
     * smoothly attenuating [interleavedStereo] by up to [duckAmountDb] whenever [sidechainKeyStereo]
     * exceeds [thresholdDb] (default `-32 dBFS`), even if the Fairlight Dynamics strip modal wasn't manually opened.
     */
    fun applyClipAutoDuckingStateful(
        duckKey: String,
        interleavedStereo: FloatArray,
        sidechainKeyStereo: FloatArray?,
        sampleRate: Int = 48_000,
        duckAmountDb: Float = 14f,
        thresholdDb: Float = -32.0f,
        dspSession: DspRenderSession? = null
    ): Float {
        val numFrames = interleavedStereo.size / 2
        if (numFrames <= 0) return 0f
        val maxDuckDb = (duckAmountDb.takeIf { it.isFinite() } ?: 14f).coerceIn(0f, 42f).toDouble()
        if (maxDuckDb <= 0.05) return 0f

        val sr = sampleRate.coerceAtLeast(8000)
        val map = dspSession?.clipAutoDuckStates ?: clipAutoDuckStates
        val st = map.computeIfAbsent(duckKey) { AutoDuckDspState() }
        val attCoeff = exp(-1.0 / (0.012 * sr))
        val relCoeff = exp(-1.0 / (0.220 * sr))
        val holdSamples = (0.040 * sr).roundToInt()

        var maxAppliedGrDb = 0.0
        synchronized(st) {
            var env = st.envLinear
            var holdRem = st.holdSamplesRemaining
            for (f in 0 until numFrames) {
                val idxL = f * 2
                val idxR = idxL + 1
                val keyL = if (sidechainKeyStereo != null && idxR < sidechainKeyStereo.size) {
                    sidechainKeyStereo[idxL].toDouble()
                } else 0.0
                val keyR = if (sidechainKeyStereo != null && idxR < sidechainKeyStereo.size) {
                    sidechainKeyStereo[idxR].toDouble()
                } else 0.0
                val pk = max(abs(keyL), abs(keyR))
                if (pk > env) {
                    env = attCoeff * env + (1.0 - attCoeff) * pk
                } else if (holdRem > 0) {
                    holdRem--
                } else {
                    env = relCoeff * env + (1.0 - relCoeff) * pk
                }

                val envDb = if (env <= 1e-6) -120.0 else 20.0 * log10(env)
                if (envDb > thresholdDb.toDouble()) {
                    holdRem = holdSamples
                    val overDb = (envDb - thresholdDb.toDouble()).coerceAtLeast(0.0)
                    val kneeNorm = (overDb / 8.0).coerceIn(0.0, 1.0)
                    val smooth = kneeNorm * kneeNorm * (3.0 - 2.0 * kneeNorm)
                    val grDb = maxDuckDb * smooth
                    if (grDb > maxAppliedGrDb) maxAppliedGrDb = grDb
                    val duckGain = 10.0.pow(-grDb / 20.0).toFloat()
                    interleavedStereo[idxL] *= duckGain
                    interleavedStereo[idxR] *= duckGain
                }
            }
            st.envLinear = env
            st.holdSamplesRemaining = holdRem
        }
        return maxAppliedGrDb.toFloat().coerceIn(0f, 42f)
    }

    /**
     * Evaluates clip-level [effects] (`TimelineClip.effects`) on an interleaved stereo slice using
     * persistent per-clip filter & delay states (`clipfx:<clipId>:<depth>`) isolated per [dspSession].
     * クリップ単位の音声エフェクト (`TimelineClip.effects`) を状態保持付きでステレオバッファへ適用します。
     */
    fun applyClipEffectsStateful(
        clipStateKey: String,
        interleavedStereo: FloatArray,
        numFrames: Int,
        sampleRate: Int,
        effects: List<AppliedEffectInstance>,
        dspSession: DspRenderSession? = null
    ) {
        if (numFrames <= 0 || effects.isEmpty()) return
        val sr = sampleRate.coerceAtLeast(8000)
        val stateMap = dspSession?.stripStates ?: stripStates
        val state = stateMap.computeIfAbsent(clipStateKey) { StripDspState() }
        synchronized(state) {
            if (state.lastSampleRate != sr) {
                state.resetForConfig(sr, emptyList())
            }
            applyInsertEffectsStateful(interleavedStereo, numFrames, sr, effects, state)
        }
    }

    /**
     * Processes an interleaved stereo float PCM buffer (`[L0, R0, L1, R1, ...]`) through [strip]
     * using persistent per-strip filter & envelope states for zero-click chunk continuity.
     */
    fun processStereoBuffer(
        interleavedStereo: FloatArray,
        sampleRate: Int,
        strip: FairlightChannelStrip
    ): FloatArray {
        return processStereoBufferInternal(
            interleavedStereo = interleavedStereo,
            sampleRate = sampleRate,
            strip = strip,
            sidechainKeyStereo = null,
            overrideFaderDb = null,
            overridePanX = null,
            applyFaderAndPan = true,
            accumulateSidechainSend = false
        )
    }

    /**
     * Extended channel-strip processor used by [TimelineAudioMixer] to support automation overrides,
     * pre-fader Aux tap capture, external sidechain bus keying, and 3D/Binaural panning.
     */
    fun processStereoBufferAdvanced(
        interleavedStereo: FloatArray,
        sampleRate: Int,
        strip: FairlightChannelStrip,
        sidechainKeyStereo: FloatArray? = null,
        overrideFaderDb: Float? = null,
        overridePanX: Float? = null,
        preFaderTapOut: FloatArray? = null,
        accumulateSidechainSend: Boolean = false,
        dspSession: DspRenderSession? = null,
        sidechainAccumOut: FloatArray? = null,
        stateKeySuffix: String = ""
    ): FloatArray {
        return processStereoBufferInternal(
            interleavedStereo = interleavedStereo,
            sampleRate = sampleRate,
            strip = strip,
            sidechainKeyStereo = sidechainKeyStereo,
            overrideFaderDb = overrideFaderDb,
            overridePanX = overridePanX,
            applyFaderAndPan = true,
            preFaderTapOut = preFaderTapOut,
            accumulateSidechainSend = accumulateSidechainSend,
            dspSession = dspSession,
            sidechainAccumOut = sidechainAccumOut,
            stateKeySuffix = stateKeySuffix
        )
    }

    internal fun processStereoBufferInternal(
        interleavedStereo: FloatArray,
        sampleRate: Int,
        strip: FairlightChannelStrip,
        sidechainKeyStereo: FloatArray?,
        overrideFaderDb: Float?,
        overridePanX: Float?,
        applyFaderAndPan: Boolean,
        preFaderTapOut: FloatArray? = null,
        accumulateSidechainSend: Boolean = false,
        dspSession: DspRenderSession? = null,
        sidechainAccumOut: FloatArray? = null,
        stateKeySuffix: String = ""
    ): FloatArray {
        val out = interleavedStereo.copyOf()
        val numFrames = out.size / 2
        if (numFrames == 0) return out
        val sr = sampleRate.coerceAtLeast(8000)

        val activeOrder = strip.effectsOrder.ifEmpty {
            listOf(
                FairlightStageBlock.INSERT_FX,
                FairlightStageBlock.DYNAMICS,
                FairlightStageBlock.EQ
            )
        }

        val baseStateKey = strip.id.ifBlank { strip.targetTrackOrBusId.ifBlank { "default_strip" } }
        val stateKey = if (stateKeySuffix.isEmpty()) baseStateKey else "$baseStateKey$stateKeySuffix"
        val stateMap = dspSession?.stripStates ?: stripStates
        val state = stateMap.computeIfAbsent(stateKey) { StripDspState() }

        synchronized(state) {
            if (state.lastSampleRate != sr || state.lastEffectsOrder != activeOrder) {
                state.resetForConfig(sr, activeOrder)
            }

            // Stage 1: Polarity Invert (Ø) & Input Trim Gain (dB)
            val polarity = if (strip.polarityInverted) -1.0f else 1.0f
            val trimLinear = dbToLinear(strip.trimGainDb) * polarity
            if (trimLinear != 1.0f) {
                for (i in 0 until numFrames * 2) {
                    out[i] *= trimLinear
                }
            }

            // Stage 2: Track Voice Isolation & Dialogue Leveler + Reorderable Effects Order Trio (FX, DY, EQ)
            if (!strip.effectsMasterBypass) {
                if (strip.voiceIsolationEnabled || strip.dialogueLevelerEnabled) {
                    applyVoiceIsolationAndDialogueLevelerBuffer(
                        buf = out,
                        numFrames = numFrames,
                        sr = sr,
                        voiceIsolationEnabled = strip.voiceIsolationEnabled,
                        voiceIsolationAmount = strip.voiceIsolationAmount,
                        dialogueLevelerEnabled = strip.dialogueLevelerEnabled,
                        dialogueLevelerBgReduction = strip.dialogueLevelerBgReduction,
                        dialogueLevelerSoftness = strip.dialogueLevelerSoftness,
                        dialogueLevelerOutputGainDb = strip.dialogueLevelerOutputGainDb,
                        vdState = state.voiceDialogState
                    )
                }
                for (stage in activeOrder) {
                    when (stage) {
                        FairlightStageBlock.INSERT_FX -> {
                            applyInsertEffectsStateful(out, numFrames, sr, strip.inserts, state)
                        }
                        FairlightStageBlock.DYNAMICS -> {
                            if (strip.dynamics.sidechainSend) {
                                if (sidechainAccumOut != null) {
                                    val copyLen = min(out.size, sidechainAccumOut.size)
                                    for (i in 0 until copyLen) {
                                        val v = out[i]
                                        if (v.isFinite() && v != 0f) {
                                            sidechainAccumOut[i] = (sidechainAccumOut[i] + v).coerceIn(-8f, 8f)
                                        }
                                    }
                                }
                                if (stateKeySuffix.isEmpty()) {
                                    if (accumulateSidechainSend) {
                                        if (dspSession != null) dspSession.accumulateSidechainKeyBuffer(out)
                                        else accumulateSidechainKeyBuffer(out)
                                    } else {
                                        if (dspSession != null) dspSession.publishSidechainKeyBuffer(out)
                                        else publishSidechainKeyBuffer(out)
                                    }
                                }
                            }
                            if (strip.dynamics.enabled) {
                                val explicitKeySelected = !strip.dynamics.sidechainKeySource.equals("None", ignoreCase = true) &&
                                    strip.dynamics.sidechainKeySource.isNotBlank()
                                val keyBuf = if (!strip.dynamics.sidechainSend) {
                                    when {
                                        sidechainKeyStereo != null -> sidechainKeyStereo
                                        explicitKeySelected -> {
                                            (if (dspSession != null) dspSession.getSidechainKeySnapshot(numFrames * 2)
                                            else getSidechainKeySnapshot(numFrames * 2)) ?: FloatArray(numFrames * 2)
                                        }
                                        strip.dynamics.sidechainListen -> {
                                            // Only use external sidechain snapshot when an external sidechainSend is actually active;
                                            // NEVER replace internal detector with a zeroed buffer when sidechainKeySource == "None"!
                                            if (dspSession != null) dspSession.getSidechainKeySnapshot(numFrames * 2)
                                            else getSidechainKeySnapshot(numFrames * 2)
                                        }
                                        else -> null
                                    }
                                } else null
                                applyDynamicsStageStateful(out, numFrames, sr, strip.dynamics, state, keyBuf)
                            } else {
                                state.lastGainReductionDb = 0f
                            }
                        }
                        FairlightStageBlock.EQ -> {
                            if (strip.eqEnabled) {
                                applySixBandEqStageStateful(out, numFrames, sr, strip.eqBands, strip.eqPersonality, state)
                            }
                        }
                    }
                }
            } else {
                if (strip.dynamics.sidechainSend && !accumulateSidechainSend && stateKeySuffix.isEmpty()) {
                    if (dspSession != null) dspSession.clearSidechainKeyBuffer(numFrames * 2)
                    else clearSidechainKeyBuffer(numFrames * 2)
                }
                state.lastGainReductionDb = 0f
            }

            // Capture Pre-Fader Aux / Sidechain Key tap if requested (post-Trim/Insert/EQ, pre-Pan/Fader!)
            if (preFaderTapOut != null && preFaderTapOut.size >= numFrames * 2) {
                System.arraycopy(out, 0, preFaderTapOut, 0, numFrames * 2)
            }

            if (!applyFaderAndPan) {
                return out
            }

            // Stage 3: 2D / 3D Stereo & Binaural Panner (-3 dB Equal-Power Pan Law + Spread/Divergence/LFE/Binaural)
            // Stage 4: Fader dB (-100 = -inf mute .. +10 dB)
            val effFaderDb = overrideFaderDb ?: strip.faderDb
            val faderLinear = if (effFaderDb <= -99.9f) {
                0.0f
            } else {
                dbToLinear(effFaderDb.coerceAtMost(10.0f))
            }

            val effPanX = (overridePanX ?: strip.panX).coerceIn(-1.0f, 1.0f)
            val panY = strip.panY.coerceIn(-1.0f, 1.0f)
            val panZ = strip.panZ.coerceIn(-1.0f, 1.0f)
            val spread = strip.spread.coerceIn(0.0f, 1.0f)
            val divergence = strip.divergence.coerceIn(0.0f, 1.0f)
            val hasLfe = strip.lfeLevelDb.isFinite() && strip.lfeLevelDb > -99.0f
            val lfeFoldLinear = if (hasLfe) {
                dbToLinear(strip.lfeLevelDb.coerceIn(-100.0f, 6.0f)) * faderLinear * 0.70710677f
            } else {
                0.0f
            }

            val isMainBusUnpanned = strip.isBus &&
                abs(effPanX) < 1e-4f &&
                abs(divergence) < 1e-4f &&
                (strip.busType.equals("Main", ignoreCase = true) ||
                    strip.id.equals("bus_main", ignoreCase = true) ||
                    strip.id.equals("strip_bus1", ignoreCase = true) ||
                    strip.targetTrackOrBusId.equals("bus1", ignoreCase = true) ||
                    strip.targetTrackOrBusId.equals("bus_1", ignoreCase = true))

            val pannedGainL: Float
            val pannedGainR: Float
            if (isMainBusUnpanned) {
                // Main Bus (`Bus 1`) has no panner cell -> 0.0 dB fader is exact 1.0x unity!
                pannedGainL = faderLinear
                pannedGainR = faderLinear
            } else {
                val theta = (effPanX + 1.0) * (PI * 0.25) // 0 (hard L) .. pi/4 (center -3dB) .. pi/2 (hard R)
                val baseGainL = cos(theta)
                val baseGainR = sin(theta)

                // Constant-power normalized Divergence blending directional hard panning smoothly toward phantom center
                val centerLaw = cos(PI * 0.25)
                val divMix = divergence.toDouble() * 0.5
                val rawDivL = baseGainL * (1.0 - divMix) + centerLaw * divMix
                val rawDivR = baseGainR * (1.0 - divMix) + centerLaw * divMix
                val divPow = rawDivL * rawDivL + rawDivR * rawDivR
                val divNorm = if (divPow > 1e-10) 1.0 / sqrt(divPow) else 1.0
                pannedGainL = (rawDivL * divNorm).toFloat() * faderLinear
                pannedGainR = (rawDivR * divNorm).toFloat() * faderLinear
            }

            val isSimpleStereoPan = !strip.binauralMonitoring &&
                !hasLfe &&
                abs(spread) < 0.001f &&
                abs(panY) < 0.001f &&
                abs(panZ) < 0.001f

            if (isSimpleStereoPan) {
                for (frame in 0 until numFrames) {
                    val idxL = frame * 2
                    val idxR = idxL + 1
                    out[idxL] *= pannedGainL
                    out[idxR] *= pannedGainR
                }
            } else {
                // 3D Depth / Elevation cue + M/S Spread + <120 Hz LFE Sub-Bass + Binaural ITD/ILD Head-Shadowing
                val rearAtten = if (panY < 0f) (1.0f + panY * 0.18f).coerceIn(0.75f, 1.0f) else 1.0f
                val elevFactor = 1.0f + panZ * 0.08f
                val widthFactor = 1.0f + (spread * 0.5f)
                val lfeLpCoeffs = if (hasLfe) computeRbjLowPass(120.0, 0.70710678, sr.toDouble()) else null
                val binauralBufL = state.binauralDelayL
                val binauralBufR = state.binauralDelayR
                val maxItdSamples = ((0.00065 * sr).roundToInt()).coerceIn(1, binauralBufL.size - 2)
                val itdSamplesL = if (strip.binauralMonitoring && effPanX > 0.02f) {
                    (effPanX * maxItdSamples).roundToInt().coerceIn(0, maxItdSamples)
                } else 0
                val itdSamplesR = if (strip.binauralMonitoring && effPanX < -0.02f) {
                    ((-effPanX) * maxItdSamples).roundToInt().coerceIn(0, maxItdSamples)
                } else 0
                // Head-shadow LPF alpha on contra-lateral ear
                val shadowAlpha = (0.35f + 0.60f * (1.0f - abs(effPanX))).coerceIn(0.25f, 1.0f)

                for (frame in 0 until numFrames) {
                    val idxL = frame * 2
                    val idxR = idxL + 1
                    var sL = out[idxL]
                    var sR = out[idxR]
                    val lfeSub = if (lfeLpCoeffs != null) {
                        state.lfeLpState.process(0.5 * (sL.toDouble() + sR.toDouble()), lfeLpCoeffs).toFloat() * lfeFoldLinear
                    } else 0f

                    if (abs(spread) >= 0.001f) {
                        val mid = 0.5f * (sL + sR)
                        val side = 0.5f * (sL - sR) * widthFactor
                        sL = mid + side
                        sR = mid - side
                    }

                    if (strip.binauralMonitoring) {
                        val wPos = state.binauralWritePos
                        binauralBufL[wPos] = sL
                        binauralBufR[wPos] = sR
                        val rPosL = (wPos - itdSamplesL + binauralBufL.size) % binauralBufL.size
                        val rPosR = (wPos - itdSamplesR + binauralBufR.size) % binauralBufR.size
                        var dL = binauralBufL[rPosL]
                        var dR = binauralBufR[rPosR]
                        if (effPanX > 0.05f) {
                            state.binauralShadowL += shadowAlpha * (dL - state.binauralShadowL)
                            dL = state.binauralShadowL
                        } else if (effPanX < -0.05f) {
                            state.binauralShadowR += shadowAlpha * (dR - state.binauralShadowR)
                            dR = state.binauralShadowR
                        }
                        state.binauralWritePos = (wPos + 1) % binauralBufL.size
                        sL = dL
                        sR = dR
                    }

                    out[idxL] = sL * pannedGainL * rearAtten * elevFactor + lfeSub
                    out[idxR] = sR * pannedGainR * rearAtten * elevFactor + lfeSub
                }
            }
        }

        return out
    }

    fun reorderStageBlock(
        strip: FairlightChannelStrip,
        fromIndex: Int,
        toIndex: Int
    ): FairlightChannelStrip {
        val baseOrder = strip.effectsOrder.ifEmpty {
            listOf(
                FairlightStageBlock.INSERT_FX,
                FairlightStageBlock.DYNAMICS,
                FairlightStageBlock.EQ
            )
        }
        if (fromIndex !in baseOrder.indices || toIndex !in baseOrder.indices || fromIndex == toIndex) {
            return strip
        }
        val reordered = baseOrder.toMutableList()
        val moved = reordered.removeAt(fromIndex)
        reordered.add(toIndex, moved)
        return strip.copy(effectsOrder = reordered)
    }


    /**
     * Precomputed per-chunk stateful processor handle for per-clip Voice Isolation & Dialogue Leveler.
     * Avoids per-sample map lookups and trig recomputations inside [TimelineAudioMixer].
     */
    class ClipVoiceDialogProcessor internal constructor(
        private val state: VoiceDialogDspState,
        private val hp110: BiquadCoeffs,
        private val lp7500: BiquadCoeffs,
        private val isoWet: Double,
        private val isoAttCoeff: Double,
        private val isoRelCoeff: Double,
        private val isoGainSmoothCoeff: Double,
        private val isoOpenThresh: Double,
        private val isoCloseThresh: Double,
        private val isoMinFloorGain: Double,
        private val levelerEnabled: Boolean,
        private val levelerBgReduction: Boolean,
        private val levelerExponent: Double,
        private val levelerShortAlpha: Double,
        private val levelerPhraseAlpha: Double,
        private val levelerGainSmooth: Double,
        private val levelerOutLin: Double
    ) {
        fun processSampleStereo(lIn: Float, rIn: Float, outLR: FloatArray) {
            synchronized(state) {
                FairlightDspEngine.processVoiceAndLevelerFrame(
                    xL = lIn.toDouble(),
                    xR = rIn.toDouble(),
                    st = state,
                    hp110 = hp110,
                    lp7500 = lp7500,
                    isoWet = isoWet,
                    isoAttCoeff = isoAttCoeff,
                    isoRelCoeff = isoRelCoeff,
                    isoGainSmoothCoeff = isoGainSmoothCoeff,
                    isoOpenThresh = isoOpenThresh,
                    isoCloseThresh = isoCloseThresh,
                    isoMinFloorGain = isoMinFloorGain,
                    levelerEnabled = levelerEnabled,
                    levelerBgReduction = levelerBgReduction,
                    levelerExponent = levelerExponent,
                    levelerShortAlpha = levelerShortAlpha,
                    levelerPhraseAlpha = levelerPhraseAlpha,
                    levelerGainSmooth = levelerGainSmooth,
                    levelerOutLin = levelerOutLin,
                    outLR = outLR
                )
            }
        }
    }


    /** Writes an interleaved stereo float buffer (`-1..1`) to a spec-compliant 16-bit RIFF WAVE file. */
    fun writeStereoFloatToWav16File(interleavedStereo: FloatArray, sampleRate: Int, destFile: File): Boolean {
        return writeStereoFloatToWavFile(interleavedStereo, sampleRate, destFile, bitDepth = 16)
    }

    /** Writes an interleaved stereo float buffer to a 16-bit PCM, 24-bit PCM, or 32-bit IEEE Float RIFF WAVE file. */
    fun writeStereoFloatToWavFile(
        interleavedStereo: FloatArray,
        sampleRate: Int,
        destFile: File,
        bitDepth: Int = 24
    ): Boolean {
        val frames = interleavedStereo.size / 2
        if (frames <= 0) return false
        val effBits = when {
            bitDepth >= 32 -> 32
            bitDepth >= 24 -> 24
            else -> 16
        }
        val audioFmt: Short = if (effBits == 32) 3 else 1 // 3 = WAVE_FORMAT_IEEE_FLOAT, 1 = PCM
        val bytesPerSample = effBits / 8
        val blockAlign = 2 * bytesPerSample
        return runCatching {
            destFile.parentFile?.mkdirs()
            val dataBytes = frames * blockAlign
            BufferedOutputStream(FileOutputStream(destFile), 32 * 1024).use { out ->
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("RIFF".toByteArray(Charsets.US_ASCII))
                    putInt(36 + dataBytes)
                    put("WAVE".toByteArray(Charsets.US_ASCII))
                    put("fmt ".toByteArray(Charsets.US_ASCII))
                    putInt(16)
                    putShort(audioFmt)
                    putShort(2) // Stereo
                    putInt(sampleRate)
                    putInt(sampleRate * blockAlign)
                    putShort(blockAlign.toShort())
                    putShort(effBits.toShort())
                    put("data".toByteArray(Charsets.US_ASCII))
                    putInt(dataBytes)
                }
                out.write(header.array())
                val chunkFrames = 2048
                val buf = ByteBuffer.allocate(chunkFrames * blockAlign).order(ByteOrder.LITTLE_ENDIAN)
                var idx = 0
                while (idx < frames) {
                    buf.clear()
                    val end = min(frames, idx + chunkFrames)
                    when (effBits) {
                        32 -> {
                            for (f in idx until end) {
                                val l = interleavedStereo[f * 2].let { if (it.isFinite()) it else 0f }
                                val r = interleavedStereo[f * 2 + 1].let { if (it.isFinite()) it else 0f }
                                buf.putFloat(l)
                                buf.putFloat(r)
                            }
                        }
                        24 -> {
                            for (f in idx until end) {
                                val sL = (interleavedStereo[f * 2].let { if (it.isFinite()) it else 0f }.coerceIn(-1f, 1f) * 8_388_607f)
                                    .roundToInt().coerceIn(-8_388_608, 8_388_607)
                                val sR = (interleavedStereo[f * 2 + 1].let { if (it.isFinite()) it else 0f }.coerceIn(-1f, 1f) * 8_388_607f)
                                    .roundToInt().coerceIn(-8_388_608, 8_388_607)
                                buf.put((sL and 0xFF).toByte())
                                buf.put(((sL ushr 8) and 0xFF).toByte())
                                buf.put(((sL ushr 16) and 0xFF).toByte())
                                buf.put((sR and 0xFF).toByte())
                                buf.put(((sR ushr 8) and 0xFF).toByte())
                                buf.put(((sR ushr 16) and 0xFF).toByte())
                            }
                        }
                        else -> {
                            for (f in idx until end) {
                                val sL = (interleavedStereo[f * 2].let { if (it.isFinite()) it else 0f }.coerceIn(-1f, 1f) * 32767f)
                                    .roundToInt().coerceIn(-32768, 32767).toShort()
                                val sR = (interleavedStereo[f * 2 + 1].let { if (it.isFinite()) it else 0f }.coerceIn(-1f, 1f) * 32767f)
                                    .roundToInt().coerceIn(-32768, 32767).toShort()
                                buf.putShort(sL)
                                buf.putShort(sR)
                            }
                        }
                    }
                    out.write(buf.array(), 0, (end - idx) * blockAlign)
                    idx = end
                }
            }
            destFile.exists() && destFile.length() > 44L
        }.getOrDefault(false)
    }


    // =========================================================================
    // PUBLIC DSP & LOUDNESS MEMBER FORWARDERS / 機能別ファイルへの公開委譲メソッド
    // =========================================================================

    fun computeEqCurveDb(
        bands: List<FairlightEqBand>,
        freqHz: Float,
        sampleRate: Int = 48000,
        personality: String = "Clean"
    ): Float = computeEqCurveDbImpl(bands, freqHz, sampleRate, personality)

    fun computeLiveRtaSpectrum64BinsDb(
        interleavedStereo: FloatArray,
        sampleRate: Int = 48000
    ): FloatArray = computeLiveRtaSpectrum64BinsDbImpl(interleavedStereo, sampleRate)

    fun computeDynamicsOutputDb(
        dynamics: FairlightDynamicsSettings,
        inputDb: Float
    ): Float = computeDynamicsOutputDbImpl(dynamics, inputDb)

    fun analyzeLoudnessBs1770(
        interleavedStereo: FloatArray,
        sampleRate: Int
    ): LoudnessMeterReading = analyzeLoudnessBs1770Impl(interleavedStereo, sampleRate)

    fun updateRealtimeLoudnessBs1770(
        interleavedStereo: FloatArray,
        sampleRate: Int
    ): LoudnessMeterReading = updateRealtimeLoudnessBs1770Impl(interleavedStereo, sampleRate)

    fun getFxParameterSpecs(pluginName: String): List<FairlightFxParamSpec> =
        getFxParameterSpecsImpl(pluginName)

    fun defaultParametersForFx(pluginName: String): Map<String, Float> =
        defaultParametersForFxImpl(pluginName)

    fun synthesizeSoundLibrarySfxStereo48k(
        sfxNameOrId: String,
        durationSec: Float = 1.8f,
        sampleRate: Int = 48000
    ): FloatArray = synthesizeSoundLibrarySfxStereo48kImpl(sfxNameOrId, durationSec, sampleRate)

    fun acquireClipVoiceDialogProcessor(
        clipKey: String,
        sampleRate: Int,
        voiceIsolationEnabled: Boolean,
        voiceIsolationAmount: Int,
        dialogueLevelerEnabled: Boolean,
        dialogueLevelerBgReduction: Boolean,
        dialogueLevelerSoftness: Float,
        dialogueLevelerOutputGainDb: Float,
        dspSession: DspRenderSession? = null
    ): ClipVoiceDialogProcessor? = acquireClipVoiceDialogProcessorImpl(
        clipKey = clipKey,
        sampleRate = sampleRate,
        voiceIsolationEnabled = voiceIsolationEnabled,
        voiceIsolationAmount = voiceIsolationAmount,
        dialogueLevelerEnabled = dialogueLevelerEnabled,
        dialogueLevelerBgReduction = dialogueLevelerBgReduction,
        dialogueLevelerSoftness = dialogueLevelerSoftness,
        dialogueLevelerOutputGainDb = dialogueLevelerOutputGainDb,
        dspSession = dspSession
    )

    fun dbToLinear(db: Float): Float = dbToLinearImpl(db)
}
