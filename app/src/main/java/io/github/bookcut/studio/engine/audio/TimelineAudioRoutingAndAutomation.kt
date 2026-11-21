package io.github.bookcut.studio.engine.audio

import android.content.Context
import io.github.bookcut.studio.core.model.EqFilterShape
import io.github.bookcut.studio.core.model.FairlightChannelStrip
import io.github.bookcut.studio.core.model.KeyframePoint
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TransitionSpec
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Submix Bus Topological Routing, Sidechain Key Registry, Source Viewer Audio Playback,
 * `+3 dB / 0 dB / -3 dB` Crossfade Handle Clamping, and Fairlight Strip Automation Evaluator.
 *
 * Key Algorithms:
 * - **Topological Bus Sort (`topologicalSortBuses`)**: Orders Aux/Submix buses via Kahn's in-degree DAG
 *   algorithm so multi-stage bus-to-bus chains sum cleanly in a single pass before Master `Bus 1`.
 * - **Source Viewer Mixing (`mixSourceMediaStereoBlockImpl`)**: Streams direct media, subclips, nested
 *   timelines, multicam active angles, and dual-system synced audio (`syncedAudioMediaId`) with BS.1770 metering.
 * - **Handle-Safe Audio Crossfades**: Supports Equal Power (`+3 dB`, `sin/cos`), Linear (`0 dB`), and
 *   Logarithmic Dip (`-3 dB`, `u^(3/2)`) laws, clamping overlap windows via 16-step binary search to valid media handles.
 * - **Strip Automation**: Evaluates `faderDb`, `faderTrimDb`, `panX`, and `eqGainDb` automation curves with
 *   `Hold`, `StepOut`, `EaseIn`, `EaseOut`, and `Bezier` Hermite interpolation.
 *
 * サブミックスバスのトポロジカルルーティング・サイドチェインキー解決・ソースビューア音声ミックス・
 * ハンドル境界保護付きクロスフェード (`+3 dB / 0 dB / -3 dB`)・チャンネルストリップオートメーション評価。
 *
 * 主なアルゴリズム:
 * - **トポロジカルバスソート**: Kahn の入次数アルゴリズムにより Aux / Submix バスの多段ルーティング依存順を解決します。
 * - **ソースビューア再生**: 単体メディア・サブクリップ・ネストタイムライン・マルチカム・外部同期音声を直接ミックスします。
 * - **クロスフェード窓クランプ**: 等パワー (`+3 dB`)・リニア (`0 dB`)・ディップ (`-3 dB`) の各フェード則に対応し、
 *   16 段二分探索で前後クリップの有効メディアハンドル範囲内にクロスフェード区間を厳密制限します。
 * - **ストリップオートメーション**: `faderDb`・`faderTrimDb`・`panX`・`eqGainDb` カーブを補間評価します。
 */

internal fun TimelineAudioMixer.isMainBusDestinationName(dest: String): Boolean {
    val trimmed = dest.trim()
    return trimmed.isEmpty() ||
        trimmed.equals("Bus 1", ignoreCase = true) ||
        trimmed.equals("bus_main", ignoreCase = true) ||
        trimmed.equals("strip_bus1", ignoreCase = true) ||
        trimmed.equals("bus_1", ignoreCase = true) ||
        trimmed.equals("bus1", ignoreCase = true) ||
        trimmed.equals("Main Out", ignoreCase = true) ||
        trimmed.equals("Main", ignoreCase = true)
}

internal fun TimelineAudioMixer.normalizeRoutingToken(raw: String): String =
    raw.trim().lowercase(Locale.US).replace(Regex("[_\\s]+"), "")

internal fun TimelineAudioMixer.resolveBusByDestination(
    dest: String?,
    buses: List<FairlightChannelStrip>,
    selfId: String? = null
): FairlightChannelStrip? {
    if (dest == null || buses.isEmpty()) return null
    val trimmed = dest.trim()
    if (trimmed.isEmpty() || isNoOutputDestination(trimmed) || isMainBusDestinationName(trimmed)) {
        return null
    }
    val norm = normalizeRoutingToken(trimmed)
    return buses.firstOrNull { b ->
        b.id != selfId && (
            b.id.equals(trimmed, ignoreCase = true) ||
                b.targetTrackOrBusId.equals(trimmed, ignoreCase = true) ||
                b.label.equals(trimmed, ignoreCase = true) ||
                normalizeRoutingToken(b.targetTrackOrBusId) == norm ||
                normalizeRoutingToken(b.label) == norm
            )
    }
}

/**
 * Topologically sorts Aux & Submix buses from upstream leaves to downstream targets,
 * breaking any routing cycles safely and returning `(sortedBuses, blockedCycleEdges)`.
 */
internal fun TimelineAudioMixer.topologicalSortBuses(
    buses: List<FairlightChannelStrip>
): Pair<List<FairlightChannelStrip>, Set<Pair<String, String>>> {
    if (buses.size <= 1) return buses to emptySet()
    val visiting = HashSet<String>(buses.size)
    val visited = HashSet<String>(buses.size)
    val postOrder = ArrayList<FairlightChannelStrip>(buses.size)
    val blockedEdges = HashSet<Pair<String, String>>()

    fun dfs(bus: FairlightChannelStrip) {
        visiting.add(bus.id)
        val downstreamTargets = ArrayList<FairlightChannelStrip>(2)
        resolveBusByDestination(bus.busDestination, buses, bus.id)?.let { downstreamTargets.add(it) }
        for (snd in bus.auxSends) {
            if (!snd.enabled || snd.levelDb <= -99.5f) continue
            val tb = resolveBusByDestination(snd.busId, buses, bus.id)
            if (tb != null && downstreamTargets.none { it.id == tb.id }) {
                downstreamTargets.add(tb)
            }
        }
        for (nxt in downstreamTargets) {
            if (nxt.id in visiting) {
                blockedEdges.add(bus.id to nxt.id)
            } else if (nxt.id !in visited) {
                dfs(nxt)
            }
        }
        visiting.remove(bus.id)
        visited.add(bus.id)
        postOrder.add(bus)
    }

    for (b in buses) {
        if (b.id !in visited) {
            dfs(b)
        }
    }
    postOrder.reverse()
    return postOrder to blockedEdges
}

internal fun TimelineAudioMixer.matchesStripOrTrackKey(
    rawKeySource: String,
    strip: FairlightChannelStrip?,
    track: TimelineTrack?
): Boolean {
    val trimmed = rawKeySource.trim()
    if (trimmed.isEmpty()) return false
    val norm = normalizeRoutingToken(trimmed)
    if (strip != null) {
        if (strip.id.equals(trimmed, ignoreCase = true) ||
            strip.targetTrackOrBusId.equals(trimmed, ignoreCase = true) ||
            strip.label.equals(trimmed, ignoreCase = true) ||
            normalizeRoutingToken(strip.targetTrackOrBusId) == norm ||
            normalizeRoutingToken(strip.label) == norm
        ) {
            return true
        }
    }
    if (track != null) {
        if (track.id.equals(trimmed, ignoreCase = true) ||
            track.name.equals(trimmed, ignoreCase = true) ||
            trimmed.equals("a${track.index}", ignoreCase = true) ||
            trimmed.equals("audio ${track.index}", ignoreCase = true) ||
            norm == "audio${track.index}" ||
            norm == "a${track.index}"
        ) {
            return true
        }
    }
    return false
}

internal fun TimelineAudioMixer.registerSidechainSourceBuffer(
    map: MutableMap<String, FloatArray>,
    strip: FairlightChannelStrip?,
    track: TimelineTrack?,
    stereoBuf: FloatArray
) {
    if (strip != null) {
        if (strip.id.isNotBlank()) {
            val k = strip.id.trim().lowercase(Locale.US)
            map[k] = stereoBuf
            map[normalizeRoutingToken(k)] = stereoBuf
        }
        if (strip.targetTrackOrBusId.isNotBlank()) {
            val k = strip.targetTrackOrBusId.trim().lowercase(Locale.US)
            map[k] = stereoBuf
            map[normalizeRoutingToken(k)] = stereoBuf
        }
        if (strip.label.isNotBlank()) {
            val k = strip.label.trim().lowercase(Locale.US)
            map[k] = stereoBuf
            map[normalizeRoutingToken(k)] = stereoBuf
        }
    }
    if (track != null) {
        map[track.id.trim().lowercase(Locale.US)] = stereoBuf
        map[track.name.trim().lowercase(Locale.US)] = stereoBuf
        map[normalizeRoutingToken(track.name)] = stereoBuf
        map["a${track.index}"] = stereoBuf
        map["audio ${track.index}"] = stereoBuf
        map["audio${track.index}"] = stereoBuf
    }
}

internal fun TimelineAudioMixer.resolveSidechainKeyForStrip(
    strip: FairlightChannelStrip,
    sharedSidechainKey: FloatArray,
    perSourceMap: Map<String, FloatArray>,
    hasBroadcastSender: Boolean
): FloatArray? {
    val rawSrc = strip.dynamics.sidechainKeySource.trim()
    if (rawSrc.isEmpty() || rawSrc.equals("None", ignoreCase = true)) {
        return if (hasBroadcastSender) sharedSidechainKey else null
    }
    if (rawSrc.equals("Any Sidechain", ignoreCase = true) ||
        rawSrc.equals("SC Key 1", ignoreCase = true)
    ) {
        return sharedSidechainKey
    }
    val lower = rawSrc.lowercase(Locale.US)
    return perSourceMap[lower]
        ?: perSourceMap[normalizeRoutingToken(lower)]
        ?: if (hasBroadcastSender) sharedSidechainKey else FloatArray(sharedSidechainKey.size)
}

/**
 * Mixes `frameCount` stereo samples directly from a Source Viewer [MediaPoolItem]
 * (Media Page, Cut Source Tape, or Edit Source Viewer playback & scrubbing).
 */
internal fun TimelineAudioMixer.mixSourceMediaStereoBlockImpl(
    context: Context?,
    item: MediaPoolItem?,
    startSample48k: Long,
    frameCount: Int,
    speedRatio: Double = 1.0,
    monitorDim: Boolean = false,
    project: ResolveProject? = null
): Pair<FloatArray, AudioMeterSnapshot> {
    if (project != null) {
        lastKnownProject = project
    }
    val safeFrames = frameCount.coerceIn(1, SAMPLE_RATE_48K * 4)
    val out = FloatArray(safeFrames * 2)
    if (item == null) {
        return out to AudioMeterSnapshot()
    }

    val effProject = project ?: lastKnownProject
    val pool = effProject?.mediaPool.orEmpty()
    val safeSpeed = (if (speedRatio.isFinite()) abs(speedRatio) else 1.0).coerceIn(0.125, 16.0)
    val safeItemFps = (if (item.fps.isFinite() && item.fps > 0.0) {
        item.fps
    } else {
        effProject?.settings?.timelineFrameRate ?: 24.0
    }).coerceIn(1.0, 240.0)

    // Nested Compound Clip / Timeline preview in Source Viewer (NEVER Multicam — Multicam must only play active angle!)
    if (item.type != MediaItemType.MULTICAM_CLIP &&
        (item.type == MediaItemType.COMPOUND_CLIP || item.type == MediaItemType.TIMELINE || item.linkedTimelineId != null)
    ) {
        val nestedTl = item.linkedTimelineId?.let { tid -> effProject?.timelines?.firstOrNull { it.id == tid } }
        if (effProject != null && nestedTl != null) {
            val nestedFps = if (nestedTl.useCustomSettings) nestedTl.customFps else effProject.settings.timelineFrameRate
            val subclipSampleOffset = (item.subclipInFrame.toDouble() * (SAMPLE_RATE_48K.toDouble() / safeItemFps)).roundToLong()
            return mixTimelineStereoBlockInternal(
                context = context,
                project = effProject,
                timeline = nestedTl,
                startSample48k = (startSample48k + subclipSampleOffset).coerceAtLeast(0L),
                frameCount = safeFrames,
                fps = nestedFps,
                customStrips = effProject.fairlightStrips,
                monitorDim = monitorDim,
                speedRatio = safeSpeed,
                onlyTrackIndex = null,
                automationOverrideEnabled = null,
                skipMasterBus = true,
                offlineRender = false,
                dspSession = null,
                recursionDepth = 1
            )
        }
        return out to AudioMeterSnapshot()
    }

    // Multicam Clip preview in Source Viewer (resolve active/first angle + syncOffsetFrames - timelineStartOffsetFrames)
    var baseItem: MediaPoolItem = item
    var extraOffsetFrames: Long = item.subclipInFrame
    if (item.type == MediaItemType.MULTICAM_CLIP) {
        val localFrame = ((startSample48k.toDouble() / SAMPLE_RATE_48K.toDouble()) * safeItemFps).toLong().coerceAtLeast(0L)
        val nestedMcTl = item.linkedTimelineId?.let { tid -> effProject?.timelines?.firstOrNull { it.id == tid } }
        val nestedAngleClip = nestedMcTl?.clips
            ?.filter {
                it.enabled &&
                    it.trackIndex == 1 &&
                    it.mediaPoolItemId != null &&
                    it.mediaPoolItemId != item.id &&
                    (it.trackType == TrackType.AUDIO || it.trackType == TrackType.VIDEO)
            }
            ?.sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.AUDIO }.thenBy { it.recordStartFrame })
            ?.let { list ->
                list.firstOrNull { localFrame in it.recordStartFrame until it.recordEndFrame }
                    ?: list.lastOrNull { localFrame >= it.recordStartFrame }
                    ?: list.firstOrNull()
            }
        val nestedAngleMedia = nestedAngleClip?.mediaPoolItemId?.let { mid -> pool.firstOrNull { it.id == mid } }
        if (nestedAngleClip != null && nestedAngleMedia != null) {
            baseItem = nestedAngleMedia
            extraOffsetFrames += nestedAngleMedia.subclipInFrame + (nestedAngleClip.sourceStartFrame - nestedAngleClip.recordStartFrame)
        } else {
            val matching = item.multicamAngles.filter { it.angleIndex == 0 }
            val angle = matching.firstOrNull { ang ->
                val m = pool.firstOrNull { it.id == ang.mediaItemId }
                val availDur = ((m?.durationFrames ?: 0L) - ang.syncOffsetFrames).coerceAtLeast(1L)
                localFrame >= ang.timelineStartOffsetFrames && localFrame < ang.timelineStartOffsetFrames + availDur
            } ?: matching.lastOrNull { localFrame >= it.timelineStartOffsetFrames }
                ?: matching.firstOrNull()
                ?: item.multicamAngles.firstOrNull()
                ?: return out to AudioMeterSnapshot()
            val angleItem = pool.firstOrNull { it.id == angle.mediaItemId } ?: return out to AudioMeterSnapshot()
            baseItem = angleItem
            extraOffsetFrames += angleItem.subclipInFrame + angle.syncOffsetFrames - angle.timelineStartOffsetFrames
        }
    }

    val syncedItem = baseItem.syncedAudioMediaId?.let { sid -> pool.firstOrNull { it.id == sid } }
    val appendDualSystem = baseItem.syncedAudioAppendTracks && syncedItem != null
    val parentItem = if ((syncedItem == null || appendDualSystem) && baseItem.parentMediaId != null && baseItem.filePathOrUri.isBlank()) {
        pool.firstOrNull { it.id == baseItem.parentMediaId }
    } else null
    val effectiveItem = if (appendDualSystem) (parentItem ?: baseItem) else (syncedItem ?: parentItem ?: baseItem)

    val primaryAudible = RealAudioDecoder.isAudibleMediaItem(effectiveItem)
    val appendedAudible = appendDualSystem && RealAudioDecoder.isAudibleMediaItem(syncedItem)
    if (!primaryAudible && !appendedAudible) {
        return out to AudioMeterSnapshot()
    }

    if (parentItem != null) {
        extraOffsetFrames += parentItem.subclipInFrame
    }
    val baseOffsetSamples48k = extraOffsetFrames.toDouble() * (SAMPLE_RATE_48K.toDouble() / safeItemFps)
    val syncedOffsetSamples48k = baseItem.syncedAudioOffsetFrames.toDouble() * (SAMPLE_RATE_48K.toDouble() / safeItemFps)
    val offsetSamples48k = if (!appendDualSystem && syncedItem != null) baseOffsetSamples48k + syncedOffsetSamples48k else baseOffsetSamples48k

    val mutedSet = effectiveItem.mutedAudioChannels.ifEmpty { item.mutedAudioChannels }.toSet()
    val muteLeft = 1 in mutedSet
    val muteRight = 2 in mutedSet
    val forceMono = effectiveItem.audioTrackChannelFormat.equals("Mono", ignoreCase = true) ||
        item.audioTrackChannelFormat.equals("Mono", ignoreCase = true)

    val scratch = FloatArray(2)
    val scratchSync = if (appendedAudible) FloatArray(2) else null
    var peakL = 0f
    var peakR = 0f

    for (i in 0 until safeFrames) {
        val baseSample = startSample48k.toDouble() + offsetSamples48k + i.toDouble() * safeSpeed
        var l = 0f
        var r = 0f
        if (primaryAudible && baseSample >= 0.0) {
            RealAudioDecoder.readStereoSample48k(context, effectiveItem, baseSample, scratch)
            l = if (muteLeft) 0f else scratch[0]
            r = if (muteRight) 0f else scratch[1]
            if (forceMono && (muteLeft xor muteRight)) {
                val monoUnity = l + r
                l = monoUnity
                r = monoUnity
            }
        }
        if (appendedAudible && scratchSync != null) {
            val syncSample = startSample48k.toDouble() + baseOffsetSamples48k + syncedOffsetSamples48k + i.toDouble() * safeSpeed
            if (syncSample >= 0.0) {
                RealAudioDecoder.readStereoSample48k(context, syncedItem, syncSample, scratchSync)
                val sL = scratchSync[0]
                val sR = scratchSync[1]
                if ((abs(l) > 1e-4f || abs(r) > 1e-4f) && (abs(sL) > 1e-4f || abs(sR) > 1e-4f)) {
                    l = (l + sL) * 0.70710677f
                    r = (r + sR) * 0.70710677f
                } else {
                    l += sL
                    r += sR
                }
            }
        }
        if (forceMono) {
            val m = 0.5f * (l + r)
            l = m
            r = m
        }
        l = if (l.isFinite()) l.coerceIn(-64f, 64f) else 0f
        r = if (r.isFinite()) r.coerceIn(-64f, 64f) else 0f
        out[i * 2] = l
        out[i * 2 + 1] = r
        if (abs(l) > peakL) peakL = abs(l)
        if (abs(r) > peakR) peakR = abs(r)
    }

    val loudness = FairlightDspEngine.updateRealtimeLoudnessBs1770(out, SAMPLE_RATE_48K)
    for (i in 0 until safeFrames * 2) {
        out[i] = out[i].coerceIn(-8f, 8f)
    }
    return out to AudioMeterSnapshot(
        masterLeftDb = linearToDbClamped(peakL),
        masterRightDb = linearToDbClamped(peakR),
        loudness = loudness
    )
}

// =========================================================================
// AUDIO CROSSFADE & TRANSITION HELPERS (+3 dB, 0 dB, -3 dB)
// =========================================================================

internal enum class AudioCrossfadeLaw {
    EQUAL_POWER_PLUS_3DB,
    LINEAR_0DB,
    DIP_MINUS_3DB
}

internal class TransitionSampleWindow(
    var startSample48k: Double,
    var endSample48k: Double,
    val law: AudioCrossfadeLaw,
    val isIncoming: Boolean,
    var isCrossfade: Boolean = false,
    val partnerClipId: String? = null,
    var disabled: Boolean = false
) {
    fun gainAt(timelineSample48k: Double): Float {
        if (disabled) return 1f
        if (timelineSample48k < startSample48k) {
            return if (isIncoming) 0f else 1f
        }
        if (timelineSample48k >= endSample48k) {
            return if (isIncoming) 1f else 0f
        }
        val span = (endSample48k - startSample48k).coerceAtLeast(1.0)
        val u = ((timelineSample48k - startSample48k) / span).coerceIn(0.0, 1.0).toFloat()
        return when (law) {
            AudioCrossfadeLaw.EQUAL_POWER_PLUS_3DB -> {
                if (isIncoming) sin(u.toDouble() * PI * 0.5).toFloat()
                else cos(u.toDouble() * PI * 0.5).toFloat()
            }
            AudioCrossfadeLaw.LINEAR_0DB -> {
                if (isIncoming) u else (1f - u)
            }
            AudioCrossfadeLaw.DIP_MINUS_3DB -> {
                if (isIncoming) {
                    val safeU = u.coerceAtLeast(0f)
                    safeU * sqrt(safeU)
                } else {
                    val inv = (1f - u).coerceAtLeast(0f)
                    inv * sqrt(inv)
                }
            }
        }
    }
}

internal fun TimelineAudioMixer.clampSharedCrossfadeWindowToValidHandles(
    outCtx: ClipAudioTransferContext,
    inCtx: ClipAudioTransferContext,
    outRightWin: TransitionSampleWindow,
    inLeftWin: TransitionSampleWindow
) {
    val rawStart = max(outCtx.recordStartSample48k, max(outRightWin.startSample48k, inLeftWin.startSample48k))
    val rawEnd = min(inCtx.recordEndSample48k, min(outRightWin.endSample48k, inLeftWin.endSample48k))
    val cutSample = inCtx.recordStartSample48k

    // Find earliest sample in [rawStart, cutSample] where incoming clip has valid pre-in head handle
    var effStart = rawStart.coerceAtMost(cutSample)
    if (effStart < cutSample && !isClipSampleValidAtTimelineSample(inCtx, effStart)) {
        var lo = effStart
        var hi = cutSample
        repeat(16) {
            val mid = 0.5 * (lo + hi)
            if (isClipSampleValidAtTimelineSample(inCtx, mid)) {
                hi = mid
            } else {
                lo = mid
            }
        }
        effStart = ceil(hi)
    }

    // Find latest sample in [cutSample, rawEnd] where outgoing clip has valid post-out tail handle
    var effEnd = rawEnd.coerceAtLeast(cutSample)
    if (effEnd > cutSample && !isClipSampleValidAtTimelineSample(outCtx, effEnd - 1.0)) {
        var lo = cutSample
        var hi = effEnd
        repeat(16) {
            val mid = 0.5 * (lo + hi)
            if (isClipSampleValidAtTimelineSample(outCtx, mid)) {
                lo = mid
            } else {
                hi = mid
            }
        }
        effEnd = floor(lo)
    }

    if (effEnd - effStart < 2.0) {
        // Zero valid source handle overlap on both sides: clamp evaluation strictly to each clip's record bounds
        outRightWin.disabled = true
        inLeftWin.disabled = true
        outCtx.evalEndSample48k = outCtx.recordEndSample48k
        inCtx.evalStartSample48k = inCtx.recordStartSample48k
    } else {
        outRightWin.startSample48k = effStart
        outRightWin.endSample48k = effEnd
        inLeftWin.startSample48k = effStart
        inLeftWin.endSample48k = effEnd
        outCtx.evalEndSample48k = max(outCtx.recordEndSample48k, effEnd)
        inCtx.evalStartSample48k = min(inCtx.recordStartSample48k, effStart)
    }
}

internal fun TimelineAudioMixer.resolveCrossfadeLaw(spec: TransitionSpec): AudioCrossfadeLaw {
    val t = spec.type
    val shape = spec.audioFadeShape
    return when {
        t.contains("-3") -> AudioCrossfadeLaw.DIP_MINUS_3DB
        t.contains("0 dB", ignoreCase = true) || t.contains("0dB", ignoreCase = true) -> AudioCrossfadeLaw.LINEAR_0DB
        t.contains("+3") -> AudioCrossfadeLaw.EQUAL_POWER_PLUS_3DB
        shape.equals("Logarithmic", ignoreCase = true) || shape.contains("-3") -> AudioCrossfadeLaw.DIP_MINUS_3DB
        shape.equals("Linear", ignoreCase = true) || shape.contains("0 dB", ignoreCase = true) || shape.contains("0dB", ignoreCase = true) -> AudioCrossfadeLaw.LINEAR_0DB
        shape.equals("Equal Power", ignoreCase = true) || shape.contains("+3") -> AudioCrossfadeLaw.EQUAL_POWER_PLUS_3DB
        else -> AudioCrossfadeLaw.EQUAL_POWER_PLUS_3DB
    }
}

internal fun TimelineAudioMixer.computeCrossfadeWindow48k(
    cutFrame: Long,
    spec: TransitionSpec,
    samplesPerFrame: Double,
    isIncoming: Boolean,
    isCrossfade: Boolean = true,
    partnerClipId: String? = null
): TransitionSampleWindow {
    val d = spec.durationFrames.coerceAtLeast(1L)
    val align = spec.alignment.trim()
    val winStartFrame: Long
    val winEndFrame: Long
    when {
        align.equals("Left", ignoreCase = true) || align.equals("Start", ignoreCase = true) -> {
            winStartFrame = cutFrame
            winEndFrame = cutFrame + d
        }
        align.equals("Right", ignoreCase = true) || align.equals("End", ignoreCase = true) -> {
            winStartFrame = cutFrame - d
            winEndFrame = cutFrame
        }
        else -> {
            val half = d / 2L
            winStartFrame = cutFrame - half
            winEndFrame = winStartFrame + d
        }
    }
    val startSmp = max(0.0, winStartFrame.toDouble() * samplesPerFrame)
    val endSmp = max(startSmp + 1.0, winEndFrame.toDouble() * samplesPerFrame)
    return TransitionSampleWindow(
        startSample48k = startSmp,
        endSample48k = endSmp,
        law = resolveCrossfadeLaw(spec),
        isIncoming = isIncoming,
        isCrossfade = isCrossfade,
        partnerClipId = partnerClipId
    )
}

// =========================================================================
// AUTOMATION EVALUATION HELPERS
// =========================================================================

internal fun TimelineAudioMixer.shouldEvaluateAutomation(
    strip: FairlightChannelStrip?,
    overrideEnabled: Boolean?,
    offlineRender: Boolean = false
): Boolean {
    if (strip == null || strip.automationCurves.isEmpty()) return false
    if (overrideEnabled == false) return false
    if (liveAutomationSyncedFromUi && (!liveAutomationEnabled || liveAutomationMode.equals("Off", ignoreCase = true))) {
        // Respect explicit "Off" mode from Fairlight UI even during offline renders / bounces!
        if (offlineRender || overrideEnabled == null) return false
    }
    if (overrideEnabled != null) return overrideEnabled
    if (liveAutomationSyncedFromUi) {
        return liveAutomationEnabled && !liveAutomationMode.equals("Off", ignoreCase = true)
    }
    // Default for offline renders / headless tests when curves exist on strip
    return strip.automationCurves.values.any { it.isNotEmpty() }
}

internal fun TimelineAudioMixer.evaluateAutomationAtFrameImpl(points: List<KeyframePoint>, frame: Long, fallback: Float): Float =
    evaluateAutomationAtFrameDouble(points, frame.toDouble(), fallback)

internal fun TimelineAudioMixer.evaluateAutomationAtFrameDoubleImpl(points: List<KeyframePoint>, frameDouble: Double, fallback: Float): Float {
    if (points.isEmpty()) return fallback
    val sorted = if (points.size > 1 && points[0].frameOffset > points.last().frameOffset) {
        points.sortedBy { it.frameOffset }
    } else points
    if (frameDouble <= sorted.first().frameOffset.toDouble()) return sorted.first().value
    if (frameDouble >= sorted.last().frameOffset.toDouble()) return sorted.last().value

    for (i in 0 until sorted.lastIndex) {
        val a = sorted[i]
        val b = sorted[i + 1]
        val aF = a.frameOffset.toDouble()
        val bF = b.frameOffset.toDouble()
        if (frameDouble in aF..bF) {
            val span = (bF - aF).coerceAtLeast(1e-6)
            val rawT = ((frameDouble - aF) / span).coerceIn(0.0, 1.0).toFloat()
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

internal fun TimelineAudioMixer.computeEffectiveStripFaderDb(
    strip: FairlightChannelStrip,
    vcaOffsetDb: Float,
    frameDouble: Double,
    automationActive: Boolean
): Float {
    val faderPts = strip.automationCurves["faderDb"] ?: strip.automationCurves["fader"]
    val trimPts = strip.automationCurves["faderTrimDb"]
    val baseDb = if (automationActive && !faderPts.isNullOrEmpty()) {
        evaluateAutomationAtFrameDouble(faderPts, frameDouble, strip.faderDb)
    } else {
        strip.faderDb
    }
    val trimDeltaDb = if (automationActive && !trimPts.isNullOrEmpty()) {
        evaluateAutomationAtFrameDouble(trimPts, frameDouble, 0f)
    } else {
        0f
    }
    if (baseDb <= -99.5f) return -100f
    val combinedDb = baseDb + trimDeltaDb
    if (combinedDb <= -99.5f) return -100f
    return (combinedDb + vcaOffsetDb).coerceIn(-100f, 10f)
}

internal fun TimelineAudioMixer.computeEffectiveStripPanX(
    strip: FairlightChannelStrip,
    frameDouble: Double,
    automationActive: Boolean
): Float {
    val panPts = strip.automationCurves["panX"] ?: strip.automationCurves["pan"]
    val basePan = if (automationActive && !panPts.isNullOrEmpty()) {
        evaluateAutomationAtFrameDouble(panPts, frameDouble, strip.panX)
    } else {
        strip.panX
    }
    return basePan.coerceIn(-1f, 1f)
}

internal fun TimelineAudioMixer.applyAutomatedEqOffsetToStrip(
    strip: FairlightChannelStrip,
    frameDouble: Double,
    automationActive: Boolean
): FairlightChannelStrip {
    if (!automationActive) return strip
    val eqPts = strip.automationCurves["eqGainDb"]
    if (eqPts.isNullOrEmpty()) return strip
    val eqOffsetDb = evaluateAutomationAtFrameDouble(eqPts, frameDouble, 0f)
    if (!eqOffsetDb.isFinite() || abs(eqOffsetDb) <= 1e-4f) return strip

    val baseBands = strip.eqBands.ifEmpty { FairlightChannelStrip.defaultSixBands() }
    val hasActiveBellOrShelf = baseBands.any { b ->
        b.enabled && (b.shape == EqFilterShape.BELL || b.shape == EqFilterShape.LOW_SHELF || b.shape == EqFilterShape.HIGH_SHELF)
    }
    val adjustedBands = if (hasActiveBellOrShelf) {
        baseBands.map { b ->
            if (b.enabled && (b.shape == EqFilterShape.BELL || b.shape == EqFilterShape.LOW_SHELF || b.shape == EqFilterShape.HIGH_SHELF)) {
                b.copy(gainDb = (b.gainDb + eqOffsetDb).coerceIn(-24f, 24f))
            } else {
                b
            }
        }
    } else {
        val targetIdx = baseBands.indexOfFirst {
            it.shape == EqFilterShape.BELL || it.shape == EqFilterShape.LOW_SHELF || it.shape == EqFilterShape.HIGH_SHELF
        }.let { if (it >= 0) it else 0 }
        baseBands.mapIndexed { idx, b ->
            if (idx == targetIdx) {
                val effShape = if (b.shape == EqFilterShape.BELL || b.shape == EqFilterShape.LOW_SHELF || b.shape == EqFilterShape.HIGH_SHELF) {
                    b.shape
                } else {
                    EqFilterShape.BELL
                }
                b.copy(enabled = true, shape = effShape, gainDb = (b.gainDb + eqOffsetDb).coerceIn(-24f, 24f))
            } else {
                b
            }
        }
    }
    return strip.copy(eqEnabled = true, eqBands = adjustedBands)
}

