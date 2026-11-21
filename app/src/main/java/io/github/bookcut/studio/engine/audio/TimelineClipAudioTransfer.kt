package io.github.bookcut.studio.engine.audio

import android.content.Context
import io.github.bookcut.studio.core.model.AppliedEffectInstance
import io.github.bookcut.studio.core.model.KeyframePoint
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Per-Clip Audio Transfer Context, Variable Speed Curve Integration, Dual-Grain Hann WSOLA Time-Stretching
 * & Pitch Shifting, Shaped Fade Envelopes, and Nested/Multicam/Synced Source Resolution.
 *
 * Signal Transfer Pipeline:
 * - [ClipAudioTransferContext] precomputes 48 kHz record/eval sample bounds, crossfade partner windows,
 *   constant-power stereo pan gains, channel muting/mono flags, WSOLA grain geometry, and Voice DSP handles.
 * - Integrates piecewise speed ramps (`clip.speedPoints`) and reverse playback to map any 48 kHz timeline
 *   sample onto an exact fractional source sample index.
 * - When `pitchCorrection` (Elastic Wave) or `pitchSemitones != 0` is active, synthesizes 50%-overlapped
 *   complementary Hann grains (`sin^2 + cos^2 == 1`) with phase-locked pitch resampling so time-stretched
 *   dialogue preserves natural vocal formant pitch without comb-filtering artifacts.
 *
 * クリップ単位の音声転送コンテキスト・可変速度カーブ積分・2 グレイン Hann 窓 WSOLA タイムストレッチ＆ピッチシフト・
 * フェードエンベロープ評価・ネスト/マルチカム/外部同期ソース解決。
 *
 * 信号転送パイプライン:
 * - [ClipAudioTransferContext] に 48 kHz サンプル境界、クロスフェード窓、等パワーパンゲイン、チャンネルミュート、
 *   WSOLA グレイン長、および音声 DSP ハンドルを事前構築します。
 * - 可変速度ポイント (`speedPoints`) と逆再生を連続積分し、タイムライン上の任意サンプル位置からソース上の浮動小数点
 *   サンプル位置を正確に算出します。
 * - ピッチ維持 (`pitchCorrection`) または半音シフト (`pitchSemitones`) 有効時は、50% オーバーラップ相補ハニング窓
 *   (`sin^2 + cos^2 = 1`) による WSOLA グレイン合成を実行し、速度変更時も自然な声質を維持します。
 */

internal class ClipAudioTransferContext(
    val clip: TimelineClip,
    val mediaItem: MediaPoolItem?,
    val nestedStereoPcm48k: FloatArray?,
    val nestedBufferStartSample48k: Long,
    val totalSourceSamples48k: Long,
    val subclipInFrame: Long,
    val syncedAudioOffsetFrames: Long,
    val multicamSyncOffsetFrames: Long,
    val timelineFps: Double,
    val recordStartSample48k: Double,
    val recordEndSample48k: Double,
    var evalStartSample48k: Double,
    var evalEndSample48k: Double,
    val durationSamples48k: Double,
    val totalReverseSpanFrames: Double,
    val leftTransitionWindow: TransitionSampleWindow?,
    val rightTransitionWindow: TransitionSampleWindow?,
    val baseGainLinear: Float,
    val panGainL: Float,
    val panGainR: Float,
    val fadeInSamples48k: Double,
    val fadeOutSamples48k: Double,
    val fadeInCurveShape: Float,
    val fadeOutCurveShape: Float,
    val volumeKeyframes: List<KeyframePoint>?,
    val panKeyframes: List<KeyframePoint>?,
    val muteLeft: Boolean,
    val muteRight: Boolean,
    val forceMono: Boolean,
    val useWsolaPitchProcessor: Boolean,
    val pitchFactor: Double,
    val grainLengthSamples: Double,
    val voiceDialogProcessor: FairlightDspEngine.ClipVoiceDialogProcessor?,
    var enabledClipEffects: List<AppliedEffectInstance> = emptyList(),
    var leftPartner: ClipAudioTransferContext? = null,
    var rightPartner: ClipAudioTransferContext? = null
)

internal fun TimelineAudioMixer.evaluateSpeedCurve(clip: TimelineClip, localFramesDouble: Double): Pair<Double, Double> {
    val props = clip.properties
    val rawBasePct = props.speedPercent.takeIf { it.isFinite() } ?: 100f
    val baseSpeedFactor = abs(rawBasePct).coerceIn(0f, 10000f) / 100.0

    if (clip.speedPoints.isEmpty()) {
        return (localFramesDouble * baseSpeedFactor) to baseSpeedFactor
    }

    val sorted = clip.speedPoints.sortedBy { it.timelineOffsetFrames }
    if (localFramesDouble < 0.0) {
        val firstPt = sorted.first()
        val preSpeed = if (firstPt.timelineOffsetFrames <= 0L) {
            abs(firstPt.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(0f, 10000f) / 100.0
        } else {
            baseSpeedFactor
        }
        return (localFramesDouble * preSpeed) to preSpeed
    }

    val mappedSrcFrames = clip.integrateSpeedOffsetFrames(localFramesDouble)
    var prevTl = 0.0
    var curSpeed = baseSpeedFactor
    for (pt in sorted) {
        val segEnd = pt.timelineOffsetFrames.toDouble().coerceAtLeast(prevTl)
        val nextSpeed = abs(pt.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(0f, 10000f) / 100.0
        val segLen = segEnd - prevTl
        if (localFramesDouble <= segEnd) {
            val dt = (localFramesDouble - prevTl).coerceAtLeast(0.0)
            val instSpeed = if (pt.smoothRamp && segLen > 1e-6) {
                val u = (dt / segLen).coerceIn(0.0, 1.0)
                val smoothStep = u * u * (3.0 - 2.0 * u)
                curSpeed + (nextSpeed - curSpeed) * smoothStep
            } else {
                curSpeed
            }
            return mappedSrcFrames to instSpeed
        }
        prevTl = segEnd
        curSpeed = nextSpeed
    }
    return mappedSrcFrames to curSpeed
}

internal fun TimelineAudioMixer.computeSourceSampleAtTimelineSample(
    clip: TimelineClip,
    recordStartSample48k: Double,
    samplesPerFrame: Double,
    totalReverseSpanFrames: Double,
    extraSourceOffsetFrames: Double,
    timelineSample48k: Double
): Pair<Double, Double> {
    val rawLocalSamples = timelineSample48k - recordStartSample48k
    val localFramesDouble = rawLocalSamples / samplesPerFrame
    val (mappedLocalFrames, instSpeed) = evaluateSpeedCurve(clip, localFramesDouble)
    val unclampedSourceFrames = if (clip.properties.reverseSpeed) {
        clip.sourceStartFrame.toDouble() + extraSourceOffsetFrames + totalReverseSpanFrames - mappedLocalFrames
    } else {
        clip.sourceStartFrame.toDouble() + extraSourceOffsetFrames + mappedLocalFrames
    }
    return (unclampedSourceFrames * samplesPerFrame) to instSpeed
}

internal fun TimelineAudioMixer.buildClipAudioTransferContext(
    context: Context?,
    project: ResolveProject,
    clip: TimelineClip,
    resolvedSource: TimelineAudioMixer.ResolvedClipAudioSource,
    timelineFps: Double,
    evalStartSample48k: Double,
    evalEndSample48k: Double,
    leftTransitionWindow: TransitionSampleWindow?,
    rightTransitionWindow: TransitionSampleWindow?,
    blockStartSample48k: Double,
    blockEndSample48k: Double,
    offlineRender: Boolean,
    dspSession: FairlightDspEngine.DspRenderSession?,
    recursionDepth: Int
): ClipAudioTransferContext? {
    if (resolvedSource.isUnresolvedMulticam) {
        return null
    }
    if (resolvedSource.isCompoundOrTimeline && (resolvedSource.nestedTimeline == null || recursionDepth >= 4)) {
        return null
    }
    val mediaItem = resolvedSource.mediaItem
    if (!resolvedSource.isCompoundOrTimeline && mediaItem != null && !RealAudioDecoder.isAudibleMediaItem(mediaItem)) {
        return null
    }

    val samplesPerFrame = SAMPLE_RATE_48K.toDouble() / timelineFps
    val recStartSample = clip.recordStartFrame.toDouble() * samplesPerFrame
    val durSamples = max(1.0, clip.durationFrames.toDouble() * samplesPerFrame)
    val recEndSample = recStartSample + durSamples

    val props = clip.properties
    val totalRevSpan = if (props.reverseSpeed) {
        val revEndLocalFrames = (clip.durationFrames.toDouble() - (1.0 / samplesPerFrame)).coerceAtLeast(0.0)
        clip.integrateSpeedOffsetFrames(revEndLocalFrames).coerceAtLeast(0.0)
    } else 0.0

    val totalSourceSamples48k: Long = when {
        resolvedSource.nestedTimeline != null -> {
            val nTl = resolvedSource.nestedTimeline
            val nFps = (if (nTl.useCustomSettings) nTl.customFps else project.settings.timelineFrameRate)
                .let { if (it.isFinite() && it > 0.0) it else timelineFps }
            val nFrames = max(nTl.durationFrames, nTl.clips.maxOfOrNull { it.recordEndFrame } ?: 0L).coerceAtLeast(1L)
            (nFrames.toDouble() * SAMPLE_RATE_48K.toDouble() / nFps).roundToLong().coerceAtLeast(1L)
        }
        mediaItem != null -> {
            if (offlineRender && mediaItem.filePathOrUri.isNotBlank() && AudioWaveformCache.getDirectEnvelope(mediaItem) == null) {
                runCatching { RealAudioDecoder.ensureDecodedBlocking(context, mediaItem) }
            }
            val cachedTotal = (AudioWaveformCache.getDirectEnvelope(mediaItem) ?: AudioWaveformCache.getCachedEnvelope(mediaItem))
                ?.totalSourceSamples48k?.takeIf { it > 0L }
            cachedTotal ?: run {
                val itemFps = ((mediaItem.nativeFps.takeIf { it.isFinite() && it > 0.0 }
                    ?: mediaItem.fps.takeIf { it.isFinite() && it > 0.0 }) ?: timelineFps).coerceIn(1.0, 240.0)
                val containerFrames = if (mediaItem.type == MediaItemType.SUBCLIP) {
                    val parentDur = mediaItem.parentMediaId
                        ?.let { pid -> project.mediaPool.firstOrNull { it.id == pid }?.durationFrames }
                        ?: 0L
                    maxOf(
                        parentDur,
                        mediaItem.subclipOutFrame ?: 0L,
                        mediaItem.subclipInFrame + mediaItem.durationFrames,
                        mediaItem.subclipInFrame + clip.sourceMaxFrames
                    )
                } else {
                    max(clip.sourceMaxFrames, mediaItem.durationFrames)
                }
                val maxFrames = containerFrames.takeIf { it > 0L }
                    ?: (clip.sourceStartFrame + resolvedSource.sourceBaseFrames.coerceAtLeast(0L) + clip.durationFrames).coerceAtLeast(1L)
                (maxFrames.toDouble() * SAMPLE_RATE_48K.toDouble() / itemFps).roundToLong().coerceAtLeast(1L)
            }
        }
        else -> 0L
    }

    val baseGain = FairlightDspEngine.dbToLinear(props.audioVolumeDb)
    val rawClipPan = props.audioPan.takeIf { it.isFinite() } ?: 0f
    val panClamped = (if (abs(rawClipPan) > 1.001f) rawClipPan / 100f else rawClipPan).coerceIn(-1.0f, 1.0f)
    val theta = (panClamped + 1.0) * (PI * 0.25)
    // Unity at center (pan = 0 -> cos(pi/4) * sqrt(2) = 1.0) so unpanned clips retain exact source amplitude
    val sqrt2 = 1.4142135f
    val panL = (cos(theta).toFloat() * sqrt2).coerceIn(0f, 1.42f)
    val panR = (sin(theta).toFloat() * sqrt2).coerceIn(0f, 1.42f)

    val fadeInSamples = (props.fadeInFrames.coerceAtLeast(0L).toDouble() * samplesPerFrame).coerceAtMost(durSamples)
    val fadeOutSamples = (props.fadeOutFrames.coerceAtLeast(0L).toDouble() * samplesPerFrame).coerceAtMost(durSamples)

    // Support canonical intra-clip gain keyframe keys: "volumeDb", "audioVolumeDb", "volume"
    // Prefer whichever key has the active points (supporting both Fairlight Range Ducking "audioVolumeDb" and "volumeDb")
    val volKfs = (clip.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() }
        ?: clip.keyframes["volumeDb"]?.takeIf { it.isNotEmpty() }
        ?: clip.keyframes["volume"]?.takeIf { it.isNotEmpty() })
        ?.sortedBy { it.frameOffset }
    val panKfs = (clip.keyframes["audioPan"] ?: clip.keyframes["pan"])
        ?.takeIf { it.isNotEmpty() }
        ?.sortedBy { it.frameOffset }

    val mutedSet = mediaItem?.mutedAudioChannels?.toSet() ?: emptySet()
    val forceMono = mediaItem?.audioTrackChannelFormat.equals("Mono", ignoreCase = true)

    val pitchSemi = props.pitchSemitones.takeIf { it.isFinite() }?.coerceIn(-24f, 24f) ?: 0f
    val pitchFactor = 2.0.pow(pitchSemi.toDouble() / 12.0)
    val speedNotUnity = abs(props.speedPercent - 100f) > 0.25f || clip.speedPoints.isNotEmpty()
    val useWsola = abs(pitchSemi) > 0.02f ||
        ((props.elasticWaveEnabled || props.pitchCorrection) && speedNotUnity)
    val grainLen = if (props.elasticWaveMode.equals("Voice", ignoreCase = true)) {
        1344.0 // 28 ms vocal grain window preserving formant clarity
    } else {
        2048.0 // 42.6 ms general polyphonic WSOLA grain window
    }

    // Pre-mix nested Compound Clip / Timeline audio slice for the overlapping block window
    var nestedPcm: FloatArray? = null
    var nestedBaseSample = 0L
    val nestedTl = resolvedSource.nestedTimeline
    if (nestedTl != null && recursionDepth < 4) {
        val ovStart = max(blockStartSample48k, evalStartSample48k)
        val ovEnd = min(blockEndSample48k, evalEndSample48k)
        if (ovEnd >= ovStart) {
            val extraFrames = resolvedSource.subclipInFrame.toDouble() +
                resolvedSource.syncedAudioOffsetFrames.toDouble() +
                resolvedSource.multicamSyncOffsetFrames.toDouble()
            val s0 = computeSourceSampleAtTimelineSample(clip, recStartSample, samplesPerFrame, totalRevSpan, extraFrames, ovStart).first
            val sMid = computeSourceSampleAtTimelineSample(clip, recStartSample, samplesPerFrame, totalRevSpan, extraFrames, 0.5 * (ovStart + ovEnd)).first
            val s1 = computeSourceSampleAtTimelineSample(clip, recStartSample, samplesPerFrame, totalRevSpan, extraFrames, ovEnd).first
            var minSrc = min(s0, min(sMid, s1))
            var maxSrc = max(s0, max(sMid, s1))
            for (sp in clip.speedPoints) {
                val spTlSample = recStartSample + sp.timelineOffsetFrames.toDouble() * samplesPerFrame
                if (spTlSample in ovStart..ovEnd) {
                    val sPt = computeSourceSampleAtTimelineSample(clip, recStartSample, samplesPerFrame, totalRevSpan, extraFrames, spTlSample).first
                    if (sPt < minSrc) minSrc = sPt
                    if (sPt > maxSrc) maxSrc = sPt
                }
            }
            val margin = if (useWsola) (grainLen * 2.5).toLong() + 64L else 64L
            nestedBaseSample = max(0L, floor(minSrc).toLong() - margin)
            val nestedEndSample = ceil(maxSrc).toLong() + margin
            val nestedCount = (nestedEndSample - nestedBaseSample + 2L)
                .coerceIn(4L, (SAMPLE_RATE_48K * 4).toLong())
                .toInt()
            val nestedFps = (if (nestedTl.useCustomSettings) nestedTl.customFps else project.settings.timelineFrameRate)
                .let { if (it.isFinite() && it > 0.0) it else timelineFps }
            nestedPcm = mixTimelineStereoBlockInternal(
                context = context,
                project = project,
                timeline = nestedTl,
                startSample48k = nestedBaseSample,
                frameCount = nestedCount,
                fps = nestedFps,
                customStrips = project.fairlightStrips,
                monitorDim = false,
                speedRatio = 1.0,
                onlyTrackIndex = null,
                automationOverrideEnabled = null,
                skipMasterBus = true,
                offlineRender = offlineRender,
                dspSession = dspSession,
                recursionDepth = recursionDepth + 1
            ).first
        }
    }

    val vdProcessor = FairlightDspEngine.acquireClipVoiceDialogProcessor(
        clipKey = "clip:${clip.id}:$recursionDepth",
        sampleRate = SAMPLE_RATE_48K,
        voiceIsolationEnabled = props.voiceIsolationEnabled,
        voiceIsolationAmount = props.voiceIsolationAmount,
        dialogueLevelerEnabled = props.dialogueLevelerEnabled,
        dialogueLevelerBgReduction = props.dialogueLevelerBgReduction,
        dialogueLevelerSoftness = props.dialogueLevelerSoftness,
        dialogueLevelerOutputGainDb = props.dialogueLevelerOutputGainDb,
        dspSession = dspSession
    )

    return ClipAudioTransferContext(
        clip = clip,
        mediaItem = mediaItem,
        nestedStereoPcm48k = nestedPcm,
        nestedBufferStartSample48k = nestedBaseSample,
        totalSourceSamples48k = totalSourceSamples48k,
        subclipInFrame = resolvedSource.subclipInFrame,
        syncedAudioOffsetFrames = resolvedSource.syncedAudioOffsetFrames,
        multicamSyncOffsetFrames = resolvedSource.multicamSyncOffsetFrames,
        timelineFps = timelineFps,
        recordStartSample48k = recStartSample,
        recordEndSample48k = recEndSample,
        evalStartSample48k = evalStartSample48k,
        evalEndSample48k = evalEndSample48k,
        durationSamples48k = durSamples,
        totalReverseSpanFrames = totalRevSpan,
        leftTransitionWindow = leftTransitionWindow,
        rightTransitionWindow = rightTransitionWindow,
        baseGainLinear = baseGain,
        panGainL = panL,
        panGainR = panR,
        fadeInSamples48k = fadeInSamples,
        fadeOutSamples48k = fadeOutSamples,
        fadeInCurveShape = props.fadeInCurve.coerceIn(-1f, 1f),
        fadeOutCurveShape = props.fadeOutCurve.coerceIn(-1f, 1f),
        volumeKeyframes = volKfs,
        panKeyframes = panKfs,
        muteLeft = 1 in mutedSet,
        muteRight = 2 in mutedSet,
        forceMono = forceMono,
        useWsolaPitchProcessor = useWsola,
        pitchFactor = pitchFactor,
        grainLengthSamples = grainLen,
        voiceDialogProcessor = vdProcessor,
        enabledClipEffects = clip.effects.filter { it.enabled }
    )
}

/**
 * Evaluates `LINEAR`, `EQUAL_POWER` (`> 0.15`), or `S_CURVE` (`< -0.15`) fade envelope in `[0..1]`.
 */
internal fun TimelineAudioMixer.evaluateFadeEnvelopeImpl(progress01: Double, curveShape: Float): Float {
    val u = progress01.coerceIn(0.0, 1.0)
    return when {
        curveShape > 0.15f -> {
            // Equal Power (constant-power cosine curve; blend by curveShape intensity)
            val eqPow = sin(u * PI * 0.5)
            val amt = curveShape.coerceIn(0f, 1f).toDouble()
            (u * (1.0 - amt) + eqPow * amt).toFloat()
        }
        curveShape < -0.15f -> {
            // Smooth S-Curve (`3u^2 - 2u^3`)
            val sCurve = u * u * (3.0 - 2.0 * u)
            val amt = (-curveShape).coerceIn(0f, 1f).toDouble()
            (u * (1.0 - amt) + sCurve * amt).toFloat()
        }
        else -> u.toFloat() // Linear
    }
}

internal fun TimelineAudioMixer.readClipSourceSample48k(
    context: Context?,
    ctx: ClipAudioTransferContext,
    srcSample48k: Double,
    outLR: FloatArray
) {
    val nestedBuf = ctx.nestedStereoPcm48k
    if (nestedBuf != null) {
        val framesAvail = nestedBuf.size / 2
        if (framesAvail <= 0) {
            outLR[0] = 0f
            outLR[1] = 0f
            return
        }
        val rel = srcSample48k - ctx.nestedBufferStartSample48k.toDouble()
        if (rel < 0.0 || rel >= framesAvail.toDouble()) {
            outLR[0] = 0f
            outLR[1] = 0f
            return
        }
        val idx0 = floor(rel).toInt().coerceIn(0, framesAvail - 1)
        val idx1 = min(idx0 + 1, framesAvail - 1)
        val frac = (rel - idx0.toDouble()).toFloat().coerceIn(0f, 1f)
        outLR[0] = nestedBuf[idx0 * 2] + (nestedBuf[idx1 * 2] - nestedBuf[idx0 * 2]) * frac
        outLR[1] = nestedBuf[idx0 * 2 + 1] + (nestedBuf[idx1 * 2 + 1] - nestedBuf[idx0 * 2 + 1]) * frac
        return
    }
    RealAudioDecoder.readStereoSample48k(context, ctx.mediaItem, srcSample48k, outLR)
}

internal fun TimelineAudioMixer.isClipSampleValidAtTimelineSample(
    ctx: ClipAudioTransferContext,
    timelineSample48k: Double
): Boolean {
    if (ctx.totalSourceSamples48k <= 0L) return false
    val samplesPerFrame = SAMPLE_RATE_48K.toDouble() / ctx.timelineFps
    val rawLocalSamples = timelineSample48k - ctx.recordStartSample48k
    val localFramesDouble = rawLocalSamples / samplesPerFrame
    val (mappedLocalFrames, instSpeed) = evaluateSpeedCurve(ctx.clip, localFramesDouble)
    if (instSpeed < 0.05) return false
    val extraOffsetFrames = ctx.subclipInFrame.toDouble() +
        ctx.syncedAudioOffsetFrames.toDouble() +
        ctx.multicamSyncOffsetFrames.toDouble()
    val unclampedSourceFrames = if (ctx.clip.properties.reverseSpeed) {
        ctx.clip.sourceStartFrame.toDouble() + extraOffsetFrames + ctx.totalReverseSpanFrames - mappedLocalFrames
    } else {
        ctx.clip.sourceStartFrame.toDouble() + extraOffsetFrames + mappedLocalFrames
    }
    if (!unclampedSourceFrames.isFinite()) return false
    val sampleIdx = floor(unclampedSourceFrames * samplesPerFrame).toLong()
    return sampleIdx in 0L until ctx.totalSourceSamples48k
}

internal fun TimelineAudioMixer.evaluateClipStereoAtTimelineSample(
    context: Context?,
    ctx: ClipAudioTransferContext,
    timelineSample48k: Double,
    transportSpeed: Double,
    outLR: FloatArray
) {
    val rawLocalSamples = timelineSample48k - ctx.recordStartSample48k
    val samplesPerFrame = SAMPLE_RATE_48K.toDouble() / ctx.timelineFps
    val localFramesDouble = rawLocalSamples / samplesPerFrame

    // If extended past clip record bounds for a crossfade whose partner is missing/unlinked, stop at clip boundary
    if (ctx.leftTransitionWindow?.isCrossfade == true && ctx.leftPartner == null && timelineSample48k < ctx.recordStartSample48k) {
        outLR[0] = 0f
        outLR[1] = 0f
        return
    }
    if (ctx.rightTransitionWindow?.isCrossfade == true && ctx.rightPartner == null && timelineSample48k >= ctx.recordEndSample48k) {
        outLR[0] = 0f
        outLR[1] = 0f
        return
    }

    // Retime / Variable Speed Ramp / Reverse / Freeze-Frame evaluation with sub-sample precision
    val (mappedLocalFrames, instantaneousClipSpeed) = evaluateSpeedCurve(ctx.clip, localFramesDouble)
    if (instantaneousClipSpeed < 0.05 || ctx.totalSourceSamples48k <= 0L) {
        // Freeze-frame (< 5% speed, e.g. 0% freeze frame) or empty source: output clean silence instead of creeping!
        outLR[0] = 0f
        outLR[1] = 0f
        return
    }

    val extraOffsetFrames = ctx.subclipInFrame.toDouble() +
        ctx.syncedAudioOffsetFrames.toDouble() +
        ctx.multicamSyncOffsetFrames.toDouble()

    // NEVER clamp negative unclampedSourceFrames to 0.0 (which would freeze sample #0 and cause DC clicks!)
    val unclampedSourceFrames = if (ctx.clip.properties.reverseSpeed) {
        ctx.clip.sourceStartFrame.toDouble() + extraOffsetFrames + ctx.totalReverseSpanFrames - mappedLocalFrames
    } else {
        ctx.clip.sourceStartFrame.toDouble() + extraOffsetFrames + mappedLocalFrames
    }
    if (!unclampedSourceFrames.isFinite()) {
        outLR[0] = 0f
        outLR[1] = 0f
        return
    }

    val centerSourceSample48k = unclampedSourceFrames * samplesPerFrame
    val centerSampleIdx = floor(centerSourceSample48k).toLong()
    if (centerSampleIdx !in 0L until ctx.totalSourceSamples48k) {
        outLR[0] = 0f
        outLR[1] = 0f
        return
    }

    var l: Float
    var r: Float

    if (ctx.useWsolaPitchProcessor) {
        // Dual-head unity-sum Hann grain pitch shifter & WSOLA time-stretcher:
        // Grain centers advance at clip speed while grain read pointers advance at exact `±pitchFactor`!
        val G = ctx.grainLengthSamples
        val safeTransport = transportSpeed.coerceAtLeast(0.125)
        val rawPhaseA = (rawLocalSamples / safeTransport) / G
        val phaseA = rawPhaseA - floor(rawPhaseA)
        val rawPhaseB = phaseA + 0.5
        val phaseB = rawPhaseB - floor(rawPhaseB)

        // Complementary Hann windows: wA + wB == 1.0 identically for all phases!
        val wA = (0.5 * (1.0 - cos(2.0 * PI * phaseA))).toFloat()
        val wB = (0.5 * (1.0 - cos(2.0 * PI * phaseB))).toFloat()

        val effectiveAdvanceRate = instantaneousClipSpeed.coerceIn(0.05, 8.0) * safeTransport
        val rateDelta = if (ctx.clip.properties.reverseSpeed) {
            (-ctx.pitchFactor) - (-effectiveAdvanceRate)
        } else {
            ctx.pitchFactor - effectiveAdvanceRate
        }
        val maxValidSample = (ctx.totalSourceSamples48k - 1L).coerceAtLeast(0L).toDouble()

        val srcSampleA = (centerSourceSample48k + (phaseA - 0.5) * G * rateDelta).coerceIn(0.0, maxValidSample)
        val srcSampleB = (centerSourceSample48k + (phaseB - 0.5) * G * rateDelta).coerceIn(0.0, maxValidSample)

        readClipSourceSample48k(context, ctx, srcSampleA, outLR)
        val aL = outLR[0]
        val aR = outLR[1]
        readClipSourceSample48k(context, ctx, srcSampleB, outLR)
        val bL = outLR[0]
        val bR = outLR[1]

        l = aL * wA + bL * wB
        r = aR * wA + bR * wB
    } else {
        readClipSourceSample48k(context, ctx, centerSourceSample48k, outLR)
        l = outLR[0]
        r = outLR[1]
    }

    if (ctx.muteLeft) l = 0f
    if (ctx.muteRight) r = 0f
    if (ctx.forceMono) {
        val m = if (ctx.muteLeft xor ctx.muteRight) (l + r) else 0.5f * (l + r)
        l = m
        r = m
    }

    // Stateful per-clip Voice Isolation (2nd-order vocal presence bandpass + RMS expander) & Dialogue Leveler
    if (ctx.voiceDialogProcessor != null) {
        ctx.voiceDialogProcessor.processSampleStereo(l, r, outLR)
        l = outLR[0]
        r = outLR[1]
    }

    // Intra-clip Volume Keyframes (`audioVolumeDb` / `volumeDb`) multiplied by base clip gain (`audioVolumeDb`)
    val clampedLocalFrames = localFramesDouble.coerceIn(0.0, ctx.clip.durationFrames.toDouble())
    var envGain = if (ctx.volumeKeyframes != null) {
        val kfDb = interpolateKeyframes(ctx.volumeKeyframes, clampedLocalFrames, 0f)
        FairlightDspEngine.dbToLinear(kfDb) * ctx.baseGainLinear
    } else {
        ctx.baseGainLinear
    }

    val leftWin = ctx.leftTransitionWindow
    if (leftWin != null) {
        if (leftWin.isCrossfade) {
            val partner = ctx.leftPartner
            if (partner != null && isClipSampleValidAtTimelineSample(partner, timelineSample48k)) {
                envGain *= leftWin.gainAt(timelineSample48k)
            }
        } else {
            envGain *= leftWin.gainAt(timelineSample48k)
        }
    } else if (ctx.fadeInSamples48k > 1.0 && rawLocalSamples < ctx.fadeInSamples48k) {
        envGain *= evaluateFadeEnvelope((rawLocalSamples / ctx.fadeInSamples48k).coerceIn(0.0, 1.0), ctx.fadeInCurveShape)
    }

    val rightWin = ctx.rightTransitionWindow
    if (rightWin != null) {
        if (rightWin.isCrossfade) {
            val partner = ctx.rightPartner
            if (partner != null && isClipSampleValidAtTimelineSample(partner, timelineSample48k)) {
                envGain *= rightWin.gainAt(timelineSample48k)
            }
        } else {
            envGain *= rightWin.gainAt(timelineSample48k)
        }
    } else {
        val remainingSamples = ctx.durationSamples48k - rawLocalSamples
        if (ctx.fadeOutSamples48k > 1.0 && remainingSamples < ctx.fadeOutSamples48k) {
            envGain *= evaluateFadeEnvelope((remainingSamples / ctx.fadeOutSamples48k).coerceIn(0.0, 1.0), ctx.fadeOutCurveShape)
        }
    }

    val pL: Float
    val pR: Float
    if (ctx.panKeyframes != null) {
        val rawKfPan = interpolateKeyframes(ctx.panKeyframes, clampedLocalFrames, ctx.clip.properties.audioPan)
        val kfPan = (if (abs(rawKfPan) > 1.001f) rawKfPan / 100f else rawKfPan).coerceIn(-1f, 1f)
        val th = (kfPan + 1.0) * (PI * 0.25)
        val sqrt2 = 1.4142135f
        pL = (cos(th).toFloat() * sqrt2).coerceIn(0f, 1.42f)
        pR = (sin(th).toFloat() * sqrt2).coerceIn(0f, 1.42f)
    } else {
        pL = ctx.panGainL
        pR = ctx.panGainR
    }

    outLR[0] = l * envGain * pL
    outLR[1] = r * envGain * pR
}

internal fun TimelineAudioMixer.resolveClipAudioSourceImpl(
    project: ResolveProject,
    timeline: TimelineModel,
    clip: TimelineClip,
    probeTimelineFrame: Long? = null
): TimelineAudioMixer.ResolvedClipAudioSource {
    val direct = clip.mediaPoolItemId?.let { id -> project.mediaPool.firstOrNull { it.id == id } }
        ?: clip.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid }?.mediaPoolItemId }
            ?.let { id -> project.mediaPool.firstOrNull { it.id == id } }
        ?: return TimelineAudioMixer.ResolvedClipAudioSource(mediaItem = null)

    // 1. Nested Compound Clip or Timeline (`linkedTimelineId`) — NEVER Multicam Clip!
    if (direct.type != MediaItemType.MULTICAM_CLIP &&
        (direct.type == MediaItemType.COMPOUND_CLIP || direct.type == MediaItemType.TIMELINE || direct.linkedTimelineId != null)
    ) {
        val nestedTl = direct.linkedTimelineId?.let { tid ->
            project.timelines.firstOrNull { it.id == tid && it.id != timeline.id }
        }
        return TimelineAudioMixer.ResolvedClipAudioSource(
            mediaItem = null,
            nestedTimeline = nestedTl,
            isCompoundOrTimeline = true,
            subclipInFrame = direct.subclipInFrame
        )
    }

    // 2. Multicam Clip — resolve active audio angle (`clip.activeMulticamAudioAngle`) + (`syncOffsetFrames - timelineStartOffsetFrames`)
    if (direct.type == MediaItemType.MULTICAM_CLIP) {
        val activeAngleIdx = clip.activeMulticamAudioAngle.coerceAtLeast(0)
        val probeMcFrame = clip.computeSourceFrameAt(probeTimelineFrame ?: clip.recordStartFrame).coerceAtLeast(0L)
        val poolById = project.mediaPool.associateBy { it.id }

        var resolvedAngleItem: MediaPoolItem? = null
        var effectiveMcOffsetFrames = 0L

        val nestedMcTl = direct.linkedTimelineId?.let { tid ->
            project.timelines.firstOrNull { it.id == tid && it.id != timeline.id }
        }
        if (nestedMcTl != null) {
            val targetTrackIdx = activeAngleIdx + 1
            val nestedCandidates = nestedMcTl.clips
                .filter {
                    it.enabled &&
                        it.trackIndex == targetTrackIdx &&
                        it.mediaPoolItemId != null &&
                        it.mediaPoolItemId != direct.id &&
                        (it.trackType == TrackType.AUDIO || it.trackType == TrackType.VIDEO)
                }
                .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.AUDIO }.thenBy { it.recordStartFrame })
            val chosenNested = nestedCandidates.firstOrNull { probeMcFrame in it.recordStartFrame until it.recordEndFrame }
                ?: nestedCandidates.lastOrNull { probeMcFrame >= it.recordStartFrame }
                ?: nestedCandidates.firstOrNull()
            val nestedMedia = chosenNested?.mediaPoolItemId?.let { poolById[it] }
            if (chosenNested != null && nestedMedia != null) {
                resolvedAngleItem = nestedMedia
                effectiveMcOffsetFrames = chosenNested.sourceStartFrame - chosenNested.recordStartFrame
            }
        }

        if (resolvedAngleItem == null) {
            val matchingAngles = direct.multicamAngles.filter { it.angleIndex == activeAngleIdx }
            val angle = matchingAngles.firstOrNull { ang ->
                val m = poolById[ang.mediaItemId]
                val availDur = ((m?.durationFrames ?: 0L) - ang.syncOffsetFrames).coerceAtLeast(1L)
                probeMcFrame >= ang.timelineStartOffsetFrames && probeMcFrame < ang.timelineStartOffsetFrames + availDur
            } ?: matchingAngles.lastOrNull { probeMcFrame >= it.timelineStartOffsetFrames }
                ?: matchingAngles.firstOrNull()
                ?: direct.multicamAngles.getOrNull(activeAngleIdx)
                ?: direct.multicamAngles.firstOrNull()
                ?: return TimelineAudioMixer.ResolvedClipAudioSource(mediaItem = null, isUnresolvedMulticam = true)

            resolvedAngleItem = poolById[angle.mediaItemId]
                ?: return TimelineAudioMixer.ResolvedClipAudioSource(mediaItem = null, isUnresolvedMulticam = true)
            effectiveMcOffsetFrames = angle.syncOffsetFrames - angle.timelineStartOffsetFrames
        }

        val angleItem = resolvedAngleItem
        val replaceAngleAudio = angleItem.syncedAudioMediaId != null && !angleItem.syncedAudioAppendTracks
        val syncedFromAngle = if (replaceAngleAudio) {
            angleItem.syncedAudioMediaId?.let { poolById[it] }
        } else null
        val parentFromAngle = if (syncedFromAngle == null && angleItem.parentMediaId != null && angleItem.filePathOrUri.isBlank()) {
            poolById[angleItem.parentMediaId]
        } else null

        val finalMedia = syncedFromAngle ?: parentFromAngle ?: angleItem
        val totalSubclipIn = direct.subclipInFrame + angleItem.subclipInFrame + (parentFromAngle?.subclipInFrame ?: 0L)
        val syncedOffset = if (replaceAngleAudio && syncedFromAngle != null) angleItem.syncedAudioOffsetFrames else 0L

        return TimelineAudioMixer.ResolvedClipAudioSource(
            mediaItem = finalMedia,
            subclipInFrame = totalSubclipIn,
            syncedAudioOffsetFrames = syncedOffset,
            multicamSyncOffsetFrames = effectiveMcOffsetFrames
        )
    }

    // 3. Regular Clip, Subclip (`subclipInFrame` + `parentMediaId`), or Auto-Synced Clip (`syncedAudioMediaId` + `syncedAudioOffsetFrames`)
    //    When `direct.syncedAudioAppendTracks == true`, A1 keeps camera scratch audio (`direct`) while A2 plays the appended synced audio clip!
    val replaceWithSynced = direct.syncedAudioMediaId != null && !direct.syncedAudioAppendTracks
    val syncedMedia = if (replaceWithSynced) {
        direct.syncedAudioMediaId?.let { sid ->
            project.mediaPool.firstOrNull { it.id == sid }
        }
    } else null
    val parentMedia = if (syncedMedia == null && direct.parentMediaId != null && direct.filePathOrUri.isBlank()) {
        project.mediaPool.firstOrNull { it.id == direct.parentMediaId }
    } else null

    val resolvedMedia = syncedMedia ?: parentMedia ?: direct
    val totalSubclipIn = direct.subclipInFrame + (parentMedia?.subclipInFrame ?: 0L)
    val syncedOffset = if (replaceWithSynced && syncedMedia != null) direct.syncedAudioOffsetFrames else 0L

    return TimelineAudioMixer.ResolvedClipAudioSource(
        mediaItem = resolvedMedia,
        subclipInFrame = totalSubclipIn,
        syncedAudioOffsetFrames = syncedOffset
    )
}

internal fun TimelineAudioMixer.interpolateKeyframes(sortedPoints: List<KeyframePoint>, localFrame: Double, fallback: Float): Float {
    if (sortedPoints.isEmpty()) return fallback
    if (localFrame <= sortedPoints.first().frameOffset.toDouble()) return sortedPoints.first().value
    if (localFrame >= sortedPoints.last().frameOffset.toDouble()) return sortedPoints.last().value
    for (i in 0 until sortedPoints.lastIndex) {
        val a = sortedPoints[i]
        val b = sortedPoints[i + 1]
        val aF = a.frameOffset.toDouble()
        val bF = b.frameOffset.toDouble()
        if (localFrame >= aF && localFrame <= bF) {
            val span = (bF - aF).coerceAtLeast(1e-6)
            val rawT = ((localFrame - aF) / span).coerceIn(0.0, 1.0).toFloat()
            val t = when (a.interpolation.trim().lowercase(Locale.US)) {
                "hold", "stepin", "step" -> 0f
                "stepout" -> 1f
                "easein" -> rawT * rawT
                "easeout" -> 1f - (1f - rawT) * (1f - rawT)
                "bezier", "smooth", "easeinandout" -> rawT * rawT * (3f - 2f * rawT)
                else -> rawT
            }
            return a.value + (b.value - a.value) * t
        }
    }
    return fallback
}

internal fun TimelineAudioMixer.linearToDbClamped(linearPeak: Float): Float {
    if (!linearPeak.isFinite() || linearPeak <= 0.001f) return -60.0f
    return (20.0 * log10(linearPeak.toDouble())).toFloat().coerceIn(-60.0f, 6.0f)
}
