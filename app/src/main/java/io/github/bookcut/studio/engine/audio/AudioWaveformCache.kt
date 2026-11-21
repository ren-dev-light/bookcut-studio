package io.github.bookcut.studio.engine.audio

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.bookcut.studio.core.model.KeyframePoint
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Multi-tier Audio Waveform Envelope Cache, Nested Container / Synced-Audio Resolver,
 * and Keyframe-Aware Timeline Clip Bar-Height Sampler for BookCut Studio.
 *
 * Caching & Rendering Pipeline:
 * - Stores 2048-bucket stereo peak envelopes ([WaveformEnvelope]) decoded from real 48 kHz PCM streams
 *   ([RealAudioDecoder]), along with shifted/derived envelopes for dual-system synced audio (`syncedAudioMediaId`),
 *   subclips, compound clips, timelines, and multicam audio angles.
 * - Exposes reactive Compose state (`rememberClipWaveform`) backed by a lock-free `ConcurrentHashMap` +
 *   `MutableStateFlow` revision counter so timeline clips smoothly upgrade from synthetic preview envelopes
 *   to exact decoded waveforms without blocking UI layout.
 * - Evaluates subclip offsets, reverse/speed-ramp curves, fade-in/out shapes, clip gain (`audioVolumeDb`),
 *   and intra-clip volume keyframes in `sampleClipBarHeight` for WYSIWYG timeline waveform rendering.
 *
 * BookCut Studio 向けの多階層オーディオ波形エンベロープキャッシュ・複合コンテナ解決・
 * 音量キーフレーム連動タイムライン波形バー高サンプラー。
 *
 * キャッシュおよび描画パイプライン:
 * - [RealAudioDecoder] が生成する 2048 バケットのステレオピーク包絡線 ([WaveformEnvelope]) を保持し、
 *   外部同期音声 (`syncedAudioMediaId`)・サブクリップ・複合クリップ・マルチカム音声アングル向けの派生波形を生成します。
 * - ロックフリー `ConcurrentHashMap` とリビジョン `MutableStateFlow` を組み合わせた `@Composable rememberClipWaveform`
 *   により、UI スレッドを一切ブロックせず実デコード波形へリアクティブに更新します。
 * - `sampleClipBarHeight` において速度ランプ・逆再生・フェードイン/アウト・クリップゲイン・音量キーフレーム曲線を
 *   リアルタイム反映した WYSIWYG 波形バー高を算出します。
 */
class WaveformEnvelope(
    val peaksL: FloatArray,
    val peaksR: FloatArray,
    val totalSourceSamples48k: Long
) {
    val bucketCount: Int
        get() = minOf(peaksL.size, peaksR.size)

    val peaks: FloatArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val count = bucketCount
        FloatArray(count) { idx ->
            max(abs(peaksL[idx]), abs(peaksR[idx])).coerceIn(0f, 1f)
        }
    }

    fun samplePeakMono(normalizedStart: Float, normalizedEnd: Float): Float {
        return samplePeakMonoUnclipped(normalizedStart, normalizedEnd).coerceIn(0f, 1f)
    }

    fun samplePeakMonoUnclipped(normalizedStart: Float, normalizedEnd: Float): Float {
        val count = bucketCount
        if (count <= 0) return 0f
        if (!normalizedStart.isFinite() || !normalizedEnd.isFinite()) return 0f

        val lo = min(normalizedStart, normalizedEnd).coerceIn(0f, 1f)
        val hi = max(normalizedStart, normalizedEnd).coerceIn(lo, 1f)
        val maxIdx = count - 1
        val i0 = (lo * maxIdx).toInt().coerceIn(0, maxIdx)
        val i1 = ceil((hi * maxIdx).toDouble()).toInt().coerceIn(i0, maxIdx)

        var peak = 0f
        for (i in i0..i1) {
            val m = max(abs(peaksL[i]), abs(peaksR[i]))
            if (m > peak) peak = m
        }
        return peak.coerceIn(0f, 64f)
    }

    fun samplePeakStereo(normalizedPos: Float): Pair<Float, Float> {
        val count = bucketCount
        if (count <= 0 || !normalizedPos.isFinite()) return 0f to 0f
        val maxIdx = count - 1
        val idx = (normalizedPos.coerceIn(0f, 1f) * maxIdx).roundToInt().coerceIn(0, maxIdx)
        return peaksL[idx].coerceIn(0f, 1f) to peaksR[idx].coerceIn(0f, 1f)
    }
}

/**
 * Thread-safe singleton registry of decoded, container-derived, and synthetic [WaveformEnvelope] instances.
 * デコード済み・コンテナ派生・合成フォールバックの [WaveformEnvelope] を一元管理するスレッドセーフキャッシュ。
 */
object AudioWaveformCache {

    const val DEFAULT_BUCKET_COUNT = 2048

    private val envelopeMap = ConcurrentHashMap<String, WaveformEnvelope>()
    private val derivedEnvelopeMap = ConcurrentHashMap<String, WaveformEnvelope>()
    private val syntheticMap = ConcurrentHashMap<String, WaveformEnvelope>()
    private val revisionFlow = MutableStateFlow(0)

    fun putEnvelope(key: String, envelope: WaveformEnvelope) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        envelopeMap[trimmed] = envelope
        derivedEnvelopeMap.clear()
        revisionFlow.update { it + 1 }
    }

    fun getDirectEnvelope(item: MediaPoolItem?): WaveformEnvelope? {
        if (item == null) return null
        val uri = item.filePathOrUri.trim()
        return if (uri.isNotEmpty()) {
            envelopeMap[uri] ?: envelopeMap[item.id]
        } else {
            envelopeMap[item.id]
        }
    }

    private fun resolveUnderlyingAudioTarget(
        item: MediaPoolItem,
        mediaPool: List<MediaPoolItem>,
        timelines: List<TimelineModel>,
        multicamAudioAngle: Int,
        depth: Int = 0
    ): Pair<MediaPoolItem, Long>? {
        if (depth >= 4) return null
        val activeProj = if (mediaPool.isEmpty() || timelines.isEmpty()) {
            ResolveViewModelImpl.activeController?.uiState?.value?.activeProject
        } else null
        val effPool = if (mediaPool.isNotEmpty()) mediaPool else activeProj?.mediaPool.orEmpty()
        val effTimelines = if (timelines.isNotEmpty()) timelines else activeProj?.timelines.orEmpty()
        if (effPool.isEmpty() && effTimelines.isEmpty()) return null

        val poolById = effPool.associateBy { it.id }

        if (item.type == MediaItemType.MULTICAM_CLIP) {
            val safeAngle = multicamAudioAngle.coerceAtLeast(0)
            val linkedTl = item.linkedTimelineId?.let { tid -> effTimelines.firstOrNull { it.id == tid } }
            if (linkedTl != null) {
                val targetTrackIdx = safeAngle + 1
                val nestedClip = linkedTl.clips
                    .filter {
                        it.enabled &&
                            it.trackIndex == targetTrackIdx &&
                            it.mediaPoolItemId != null &&
                            it.mediaPoolItemId != item.id &&
                            (it.trackType == TrackType.AUDIO || it.trackType == TrackType.VIDEO)
                    }
                    .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.AUDIO }.thenBy { it.recordStartFrame })
                    .firstOrNull()
                val childItem = nestedClip?.mediaPoolItemId?.let { poolById[it] }
                if (nestedClip != null && childItem != null) {
                    val baseOffset = nestedClip.sourceStartFrame - nestedClip.recordStartFrame
                    val deeper = resolveUnderlyingAudioTarget(childItem, effPool, effTimelines, 0, depth + 1)
                    return if (deeper != null) {
                        deeper.first to (baseOffset + deeper.second)
                    } else {
                        childItem to baseOffset
                    }
                }
            }
            val angle = item.multicamAngles.firstOrNull { it.angleIndex == safeAngle }
                ?: item.multicamAngles.getOrNull(safeAngle)
                ?: item.multicamAngles.firstOrNull()
                ?: return null
            val angleItem = poolById[angle.mediaItemId]?.takeIf { it.id != item.id } ?: return null
            val baseOffset = angle.syncOffsetFrames - angle.timelineStartOffsetFrames
            val deeper = resolveUnderlyingAudioTarget(angleItem, effPool, effTimelines, 0, depth + 1)
            return if (deeper != null) {
                deeper.first to (baseOffset + deeper.second)
            } else {
                angleItem to baseOffset
            }
        }

        if (item.type == MediaItemType.COMPOUND_CLIP || item.type == MediaItemType.TIMELINE) {
            val linkedTl = item.linkedTimelineId?.let { tid -> effTimelines.firstOrNull { it.id == tid } }
                ?: effTimelines.firstOrNull { it.name == item.name }
                ?: return null
            val firstAudioClip = linkedTl.clips
                .filter {
                    it.enabled &&
                        it.mediaPoolItemId != null &&
                        it.mediaPoolItemId != item.id &&
                        (it.trackType == TrackType.AUDIO || it.trackType == TrackType.VIDEO)
                }
                .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.AUDIO }.thenBy { it.trackIndex }.thenBy { it.recordStartFrame })
                .firstOrNull { c ->
                    val m = poolById[c.mediaPoolItemId]
                    m != null && m.audioChannels > 0 && m.type != MediaItemType.VIDEO_ONLY
                } ?: return null
            val childItem = poolById[firstAudioClip.mediaPoolItemId] ?: return null
            val baseOffset = firstAudioClip.sourceStartFrame - firstAudioClip.recordStartFrame
            val deeper = resolveUnderlyingAudioTarget(childItem, effPool, effTimelines, 0, depth + 1)
            return if (deeper != null) {
                deeper.first to (baseOffset + deeper.second)
            } else {
                childItem to baseOffset
            }
        }

        if (item.syncedAudioMediaId != null && !item.syncedAudioAppendTracks) {
            val syncedItem = poolById[item.syncedAudioMediaId]?.takeIf { it.id != item.id }
            if (syncedItem != null) {
                return syncedItem to (item.subclipInFrame + item.syncedAudioOffsetFrames)
            }
        }

        if (item.parentMediaId != null && item.filePathOrUri.isBlank()) {
            val parentItem = poolById[item.parentMediaId]?.takeIf { it.id != item.id }
            if (parentItem != null) {
                return parentItem to item.subclipInFrame
            }
        }

        return null
    }

    private fun buildShiftedEnvelope(
        containerItem: MediaPoolItem,
        rawEnv: WaveformEnvelope,
        offsetFrames: Long
    ): WaveformEnvelope {
        val count = rawEnv.bucketCount
        if (count <= 0 || rawEnv.totalSourceSamples48k <= 0L) return rawEnv
        val safeFps = (containerItem.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0).coerceIn(1.0, 240.0)
        val containerDurFrames = containerItem.durationFrames.coerceAtLeast(1L)
        val containerSamples48k = ((containerDurFrames.toDouble() / safeFps) * 48_000.0).roundToLong().coerceAtLeast(480L)
        if (offsetFrames == 0L && abs(containerSamples48k - rawEnv.totalSourceSamples48k) <= 960L) {
            return rawEnv
        }
        val cacheKey = "${containerItem.id}|$containerDurFrames|$offsetFrames|${rawEnv.totalSourceSamples48k}|${rawEnv.hashCode()}"
        return derivedEnvelopeMap.getOrPut(cacheKey) {
            val buckets = DEFAULT_BUCKET_COUNT
            val outL = FloatArray(buckets)
            val outR = FloatArray(buckets)
            val underlyingSamples = rawEnv.totalSourceSamples48k.coerceAtLeast(1L).toDouble()
            val offsetSamples48k = (offsetFrames.toDouble() / safeFps) * 48_000.0
            val maxSrcIdx = count - 1
            for (b in 0 until buckets) {
                val s0 = (b.toDouble() / buckets.toDouble()) * containerSamples48k.toDouble() + offsetSamples48k
                val s1 = ((b + 1).toDouble() / buckets.toDouble()) * containerSamples48k.toDouble() + offsetSamples48k
                if (s1 <= 0.0 || s0 >= underlyingSamples) {
                    outL[b] = 0f
                    outR[b] = 0f
                } else {
                    val u0 = (s0 / underlyingSamples).coerceIn(0.0, 1.0)
                    val u1 = (s1 / underlyingSamples).coerceIn(u0, 1.0)
                    val i0 = (u0 * maxSrcIdx).toInt().coerceIn(0, maxSrcIdx)
                    val i1 = ceil(u1 * maxSrcIdx).toInt().coerceIn(i0, maxSrcIdx)
                    var pkL = 0f
                    var pkR = 0f
                    for (i in i0..i1) {
                        val vl = abs(rawEnv.peaksL[i])
                        val vr = abs(rawEnv.peaksR[i])
                        if (vl > pkL) pkL = vl
                        if (vr > pkR) pkR = vr
                    }
                    outL[b] = pkL.coerceIn(0f, 64f)
                    outR[b] = pkR.coerceIn(0f, 64f)
                }
            }
            WaveformEnvelope(outL, outR, containerSamples48k)
        }
    }

    @JvmOverloads
    fun getCachedEnvelope(
        item: MediaPoolItem?,
        mediaPool: List<MediaPoolItem> = emptyList(),
        timelines: List<TimelineModel> = emptyList(),
        multicamAudioAngle: Int = 0
    ): WaveformEnvelope? {
        if (item == null) return null
        if (item.type == MediaItemType.STILL_IMAGE || item.type == MediaItemType.RAW_PHOTO) {
            return null
        }

        val resolvedTarget = resolveUnderlyingAudioTarget(item, mediaPool, timelines, multicamAudioAngle)
        if (resolvedTarget != null) {
            val (underlying, offsetFrames) = resolvedTarget
            val underlyingUri = underlying.filePathOrUri.trim()
            val rawUnderlyingEnv = if (underlyingUri.isNotEmpty()) {
                envelopeMap[underlyingUri] ?: envelopeMap[underlying.id]
            } else {
                envelopeMap[underlying.id] ?: syntheticMap.getOrPut(underlying.id) { buildSyntheticEnvelope(underlying) }
            }
            if (rawUnderlyingEnv != null) {
                return buildShiftedEnvelope(item, rawUnderlyingEnv, offsetFrames)
            }
            if (underlyingUri.isNotEmpty()) {
                return null
            }
        }

        if (item.audioChannels <= 0 || item.type == MediaItemType.VIDEO_ONLY) {
            return null
        }

        val uri = item.filePathOrUri.trim()
        if (uri.isNotEmpty()) {
            return envelopeMap[uri] ?: envelopeMap[item.id]
        }

        // Synthetic built-in demo media envelope so starter projects render realistic speech/music peaks
        return syntheticMap.getOrPut(item.id) {
            buildSyntheticEnvelope(item)
        }
    }

    @JvmOverloads
    fun getOrLoadEnvelope(
        context: Context?,
        item: MediaPoolItem?,
        mediaPool: List<MediaPoolItem> = emptyList(),
        timelines: List<TimelineModel> = emptyList(),
        multicamAudioAngle: Int = 0
    ): WaveformEnvelope? {
        if (item == null) return null
        val target = resolveUnderlyingAudioTarget(item, mediaPool, timelines, multicamAudioAngle)?.first ?: item
        val targetUri = target.filePathOrUri.trim()
        if (targetUri.isNotEmpty() && getDirectEnvelope(target) == null) {
            runCatching { RealAudioDecoder.ensureDecodedBlocking(context, target) }
        }
        return getCachedEnvelope(item, mediaPool, timelines, multicamAudioAngle)
    }

    @JvmOverloads
    fun loadEnvelope(
        context: Context?,
        item: MediaPoolItem?,
        mediaPool: List<MediaPoolItem> = emptyList(),
        timelines: List<TimelineModel> = emptyList(),
        multicamAudioAngle: Int = 0
    ): WaveformEnvelope? = getOrLoadEnvelope(context, item, mediaPool, timelines, multicamAudioAngle)

    /**
     * Remembers and asynchronously loads the [WaveformEnvelope] for [item], recomposing automatically on decode completion.
     * [item] の [WaveformEnvelope] を記憶し、`Dispatchers.IO` での非同期デコード完了時に自動再コンポーズします。
     */
    @Composable
    fun rememberClipWaveform(
        item: MediaPoolItem?,
        mediaPool: List<MediaPoolItem> = emptyList(),
        timelines: List<TimelineModel> = emptyList(),
        multicamAudioAngle: Int = 0
    ): WaveformEnvelope? {
        val context = LocalContext.current
        val revision by revisionFlow.collectAsState()

        val resolvedTarget = remember(
            item?.id,
            item?.type,
            item?.filePathOrUri,
            item?.syncedAudioMediaId,
            item?.syncedAudioOffsetFrames,
            item?.syncedAudioAppendTracks,
            item?.linkedTimelineId,
            item?.multicamAngles,
            mediaPool,
            timelines,
            multicamAudioAngle
        ) {
            if (item != null) resolveUnderlyingAudioTarget(item, mediaPool, timelines, multicamAudioAngle)?.first ?: item else null
        }
        val targetUri = resolvedTarget?.filePathOrUri?.trim().orEmpty()
        val hasRealAudio = resolvedTarget != null &&
            targetUri.isNotEmpty() &&
            resolvedTarget.audioChannels > 0 &&
            resolvedTarget.type != MediaItemType.VIDEO_ONLY &&
            resolvedTarget.type != MediaItemType.STILL_IMAGE &&
            resolvedTarget.type != MediaItemType.RAW_PHOTO

        if (hasRealAudio) {
            LaunchedEffect(resolvedTarget.id, targetUri, multicamAudioAngle) {
                if (getDirectEnvelope(resolvedTarget) == null) {
                    val appCtx = context.applicationContext ?: context
                    withContext(Dispatchers.IO) {
                        RealAudioDecoder.ensureDecodedBlocking(appCtx, resolvedTarget)
                    }
                }
            }
        }

        return remember(
            item?.id,
            targetUri,
            item?.audioChannels,
            item?.type,
            item?.syncedAudioMediaId,
            item?.syncedAudioOffsetFrames,
            item?.syncedAudioAppendTracks,
            multicamAudioAngle,
            revision
        ) {
            getCachedEnvelope(item, mediaPool, timelines, multicamAudioAngle)
        }
    }

    @JvmOverloads
    /**
     * Computes normalized `[0..1]` waveform bar height at [barFraction] across [clip], incorporating speed curves,
     * fade envelopes, `audioVolumeDb`, and intra-clip volume keyframes.
     *
     * クリップ内の正規化位置 [barFraction] における波形バー高 (`0..1`) を、速度カーブ・フェード・クリップ音量・
     * ボリュームキーフレームを反映して算出します。
     */
    fun sampleClipBarHeight(
        envelope: WaveformEnvelope?,
        clip: TimelineClip,
        mediaItem: MediaPoolItem?,
        barIndex: Int,
        totalBars: Int,
        timelineFps: Double = 0.0
    ): Float {
        if (mediaItem != null && (
                (mediaItem.audioChannels <= 0 && mediaItem.type != MediaItemType.MULTICAM_CLIP && mediaItem.syncedAudioMediaId == null) ||
                    mediaItem.type == MediaItemType.VIDEO_ONLY ||
                    mediaItem.type == MediaItemType.STILL_IMAGE ||
                    mediaItem.type == MediaItemType.RAW_PHOTO
                )
        ) {
            return 0.02f
        }
        val activeProj = ResolveViewModelImpl.activeController?.uiState?.value?.activeProject
        val effectiveEnvelope = if (mediaItem != null && mediaItem.type == MediaItemType.MULTICAM_CLIP && clip.activeMulticamAudioAngle > 0) {
            getCachedEnvelope(
                item = mediaItem,
                mediaPool = activeProj?.mediaPool.orEmpty(),
                timelines = activeProj?.timelines.orEmpty(),
                multicamAudioAngle = clip.activeMulticamAudioAngle
            ) ?: envelope
        } else {
            envelope
        }

        val safeBars = totalBars.coerceAtLeast(1)
        val safeBarIdx = barIndex.coerceIn(0, safeBars - 1)
        val b0 = safeBarIdx.toFloat() / safeBars.toFloat()
        val b1 = (safeBarIdx + 1).toFloat() / safeBars.toFloat()
        val bMid = (b0 + b1) * 0.5f

        val clipDurFrames = clip.durationFrames.coerceAtLeast(1L).toDouble()
        val localFrame0 = b0.toDouble() * clipDurFrames
        val localFrame1 = b1.toDouble() * clipDurFrames
        val mapped0 = clip.integrateSpeedOffsetFrames(localFrame0)
        val mapped1 = clip.integrateSpeedOffsetFrames(localFrame1)

        val (rawSrc0, rawSrc1) = if (clip.properties.reverseSpeed) {
            val totalRevSpan = clip.integrateSpeedOffsetFrames(clipDurFrames).coerceAtLeast(0.0)
            val r0 = clip.sourceStartFrame.toDouble() + totalRevSpan - mapped1
            val r1 = clip.sourceStartFrame.toDouble() + totalRevSpan - mapped0
            min(r0, r1) to max(r0, r1)
        } else {
            val s0 = clip.sourceStartFrame.toDouble() + mapped0
            val s1 = clip.sourceStartFrame.toDouble() + mapped1
            min(s0, s1) to max(s0, s1)
        }

        val effFps = when {
            timelineFps.isFinite() && timelineFps > 0.0 -> timelineFps
            activeProj != null -> {
                val activeTl = activeProj.activeTimeline
                val rawTlFps = if (activeTl?.useCustomSettings == true) activeTl.customFps else activeProj.settings.timelineFrameRate
                if (rawTlFps.isFinite() && rawTlFps > 0.0) rawTlFps else (mediaItem?.fps ?: 24.0)
            }
            mediaItem != null && mediaItem.fps.isFinite() && mediaItem.fps > 0.0 -> mediaItem.fps
            else -> 24.0
        }.coerceIn(1.0, 240.0)

        val norm0: Float
        val norm1: Float
        if (effectiveEnvelope != null && effectiveEnvelope.bucketCount > 0 && effectiveEnvelope.totalSourceSamples48k > 0L) {
            val samplesPerTlFrame = 48_000.0 / effFps
            val totalEnvSamples = effectiveEnvelope.totalSourceSamples48k.toDouble().coerceAtLeast(1.0)
            val s0 = rawSrc0 * samplesPerTlFrame
            val s1 = rawSrc1 * samplesPerTlFrame
            if (s1 <= 0.0 || s0 >= totalEnvSamples) {
                return 0.02f
            }
            norm0 = (s0 / totalEnvSamples).toFloat().coerceIn(0f, 1f)
            norm1 = (s1 / totalEnvSamples).toFloat().coerceIn(norm0, 1f)
        } else {
            val totalSourceFrames = (
                mediaItem?.durationFrames?.takeIf { it > 0L }
                    ?: clip.sourceMaxFrames.takeIf { it > 0L }
                    ?: (clip.sourceStartFrame + clip.durationFrames).coerceAtLeast(1L)
                ).toDouble().coerceAtLeast(1.0)
            if (rawSrc1 <= 0.0 || rawSrc0 >= totalSourceFrames) {
                return 0.02f
            }
            norm0 = (rawSrc0 / totalSourceFrames).toFloat().coerceIn(0f, 1f)
            norm1 = (rawSrc1 / totalSourceFrames).toFloat().coerceIn(norm0, 1f)
        }

        val rawPeak = if (effectiveEnvelope != null && effectiveEnvelope.bucketCount > 0) {
            effectiveEnvelope.samplePeakMonoUnclipped(norm0, norm1)
        } else {
            val seed = (clip.id.hashCode() and 0x7FFF).toFloat() * 0.013f
            val ph = norm0 * 48f + seed
            (0.14f + 0.42f * abs(sin(ph) * cos(ph * 0.37f))).coerceIn(0.05f, 0.85f)
        }

        val localFrameDouble = (bMid.toDouble() * clipDurFrames).coerceIn(0.0, clipDurFrames)
        val volumeKeyframes = clip.keyframes["audioVolumeDb"]?.takeIf { it.isNotEmpty() }
            ?: clip.keyframes["volumeDb"]?.takeIf { it.isNotEmpty() }
            ?: clip.keyframes["volume"]?.takeIf { it.isNotEmpty() }
        val kfDb = if (!volumeKeyframes.isNullOrEmpty()) {
            evaluateVolumeKeyframes(volumeKeyframes, 0f, localFrameDouble)
        } else {
            0f
        }
        val volDb = clip.properties.audioVolumeDb + kfDb
        if (volDb <= -99.5f) return 0.01f
        val gainLinear = 10.0.pow(volDb.toDouble() / 20.0).toFloat().coerceIn(0f, 16f)

        val localFrameFloat = localFrameDouble.toFloat()
        val fadeInGain = if (clip.properties.fadeInFrames > 0L && localFrameFloat < clip.properties.fadeInFrames.toFloat()) {
            TimelineAudioMixer.evaluateFadeEnvelope(
                (localFrameFloat / clip.properties.fadeInFrames.toFloat()).toDouble(),
                clip.properties.fadeInCurve
            )
        } else {
            1f
        }
        val framesRemaining = (clipDurFrames.toFloat() - localFrameFloat).coerceAtLeast(0f)
        val fadeOutGain = if (clip.properties.fadeOutFrames > 0L && framesRemaining < clip.properties.fadeOutFrames.toFloat()) {
            TimelineAudioMixer.evaluateFadeEnvelope(
                (framesRemaining / clip.properties.fadeOutFrames.toFloat()).toDouble(),
                clip.properties.fadeOutCurve
            )
        } else {
            1f
        }

        return (rawPeak * gainLinear * fadeInGain * fadeOutGain).coerceIn(0.02f, 1f)
    }

    fun clearAll() {
        envelopeMap.clear()
        derivedEnvelopeMap.clear()
        syntheticMap.clear()
        revisionFlow.update { it + 1 }
    }

    private fun evaluateVolumeKeyframes(
        points: List<KeyframePoint>?,
        baseValue: Float,
        localFrame: Double
    ): Float {
        if (points.isNullOrEmpty()) return baseValue
        val sorted = if (points.size <= 1) points else points.sortedBy { it.frameOffset }
        if (localFrame <= sorted.first().frameOffset.toDouble()) return sorted.first().value
        if (localFrame >= sorted.last().frameOffset.toDouble()) return sorted.last().value
        for (i in 0 until sorted.size - 1) {
            val p0 = sorted[i]
            val p1 = sorted[i + 1]
            val f0 = p0.frameOffset.toDouble()
            val f1 = p1.frameOffset.toDouble()
            if (localFrame in f0..f1) {
                val span = f1 - f0
                if (span <= 1e-6) return p1.value
                val t = ((localFrame - f0) / span).toFloat().coerceIn(0f, 1f)
                return when (p0.interpolation.lowercase(Locale.US)) {
                    "stepout", "hold", "stepin", "step" -> if (p0.interpolation.equals("stepout", true)) p1.value else p0.value
                    "easein" -> p0.value + (p1.value - p0.value) * (t * t)
                    "easeout" -> p0.value + (p1.value - p0.value) * (1f - (1f - t) * (1f - t))
                    "smooth", "bezier", "easeinandout" -> {
                        val s = t * t * (3f - 2f * t)
                        p0.value + (p1.value - p0.value) * s
                    }
                    else -> p0.value + (p1.value - p0.value) * t
                }
            }
        }
        return baseValue
    }

    private fun buildSyntheticEnvelope(item: MediaPoolItem): WaveformEnvelope {
        val buckets = DEFAULT_BUCKET_COUNT
        val peaksL = FloatArray(buckets)
        val peaksR = FloatArray(buckets)
        val fps = if (item.fps.isFinite() && item.fps > 0.0) item.fps else 24.0
        val durSec = (item.durationFrames.coerceAtLeast(1L).toDouble() / fps).coerceAtLeast(0.5)
        val totalSamples = (durSec * 48_000.0).toLong().coerceAtLeast(480L)
        val seed = (item.id.hashCode() and 0xFFFF) * 0.017

        for (i in 0 until buckets) {
            val t = i.toDouble() / buckets.toDouble()
            val cadence = 0.5 + 0.5 * sin(2.0 * PI * 3.5 * t + seed)
            val syllable = abs(sin(2.0 * PI * 19.0 * t + seed * 1.7))
            val env = (0.14 + 0.42 * cadence * syllable).toFloat().coerceIn(0.05f, 0.75f)
            peaksL[i] = env
            peaksR[i] = (env * (0.92f + 0.08f * cos(t * 17.0).toFloat())).coerceIn(0.05f, 0.75f)
        }
        return WaveformEnvelope(peaksL, peaksR, totalSamples)
    }
}
