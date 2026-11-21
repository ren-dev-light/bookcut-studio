package io.github.bookcut.studio.engine.audio

import android.content.Context
import io.github.bookcut.studio.core.model.FairlightChannelStrip
import io.github.bookcut.studio.core.model.FairlightVcaGroup
import io.github.bookcut.studio.core.model.KeyframePoint
import io.github.bookcut.studio.core.model.LoudnessMeterReading
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.TrackType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Real-time & offline peak, loudness, gain-reduction, and 64-bin RTA meter snapshot emitted per mixed block.
 * ミックスブロックごとに生成されるピーク・BS.1770 ラウドネス・ゲインリダクション・64 ビン RTA メータースナップショット。
 */
data class AudioMeterSnapshot(
    val masterLeftDb: Float = -60f,
    val masterRightDb: Float = -60f,
    val trackPeaksDb: Map<Int, Pair<Float, Float>> = emptyMap(),
    val busPeaksDb: Map<String, Pair<Float, Float>> = emptyMap(),
    val loudness: LoudnessMeterReading = LoudnessMeterReading(),
    val gainReductionDb: Map<String, Float> = emptyMap(),
    val eqSpectrumBinsDb: FloatArray? = null
)

/**
 * Sample-accurate 48 kHz Stereo Timeline Audio Mixer & Fairlight Multi-Bus Signal Router for BookCut Studio.
 *
 * Mixing Architecture:
 * - Sub-slices offline renders (`> 512` frames) into `256`-sample (`~5.33 ms`) sub-blocks so rapid fader,
 *   pan, trim, and EQ automation curves never stair-step across chunk boundaries.
 * - Evaluates all audible audio tracks with clip gain keyframes, fade envelopes, crossfades, speed ramps,
 *   WSOLA pitch-preserving time-stretch, Voice Isolation / Dialogue Leveler, and automatic sidechain ducking.
 * - Routes tracks through [FairlightChannelStrip] DSP chains, VCA Groups, pre/post-fader Aux Sends,
 *   topologically sorted Submix Buses, and Master `Bus 1` with Control Room Dim (`-20 dB`) and BS.1770 metering.
 * - Keeps [ResolvedClipAudioSource] nested on [TimelineAudioMixer] and forwards routing, automation, and
 *   per-sample clip transfer helpers to sibling files in `engine/audio/`.
 *
 * BookCut Studio のサンプル精度 48 kHz ステレオ・タイムラインオーディオミキサーおよびマルチバスルーター。
 *
 * ミキシングアーキテクチャ:
 * - オフラインレンダー時は `256` サンプル（約 `5.33 ms`）単位でサブブロック分割し、高速なフェーダー・パン・EQ
 *   オートメーションの階段状劣化を防止します。
 * - クリップゲインキーフレーム、フェード曲線、クロスフェード、可変速度ランプ、WSOLA ピッチ維持タイムストレッチ、
 *   Voice Isolation / Dialogue Leveler、自動 BGM ダッキングを統合評価します。
 * - トラック出力を [FairlightChannelStrip] DSP チェーン、VCA グループ、Pre/Post Aux センド、トポロジカルソート済み
 *   サブミックスバス、およびマスター `Bus 1`（Control Room Dim `-20 dB`・BS.1770 ラウドネス計測付き）へルーティングします。
 */
object TimelineAudioMixer {

    const val SAMPLE_RATE_48K = 48_000
    internal const val DIM_LINEAR = 0.10f // -20 dB Control Room Dim (10^(-20/20) = 0.10)

    // Live UI-synced Fairlight Automation & RTA target state (updated by FairlightPageScreen)
    @Volatile
    var liveAutomationEnabled: Boolean = false

    @Volatile
    var liveAutomationMode: String = "Off"

    @Volatile
    var liveAutomationSyncedFromUi: Boolean = false

    @Volatile
    var activeSpectrumStripId: String? = null

    @Volatile
    internal var lastKnownProject: ResolveProject? = null

    internal val continuityLock = Any()
    internal var lastMixedTimelineId: String = ""
    internal var lastExpectedNextSample48k: Long = -1L

    fun syncAutomationFromWorkspace(enabled: Boolean, mode: String) {
        liveAutomationEnabled = enabled
        liveAutomationMode = mode
        liveAutomationSyncedFromUi = true
    }

    fun busMeterKey(stripId: String): Int =
        -((stripId.hashCode() and 0x3FFFFFFF).coerceAtLeast(1))

    internal fun isMainBusStrip(strip: FairlightChannelStrip): Boolean {
        if (!strip.isBus) return false
        return strip.id.equals("bus_main", ignoreCase = true) ||
            strip.id.equals("strip_bus1", ignoreCase = true) ||
            strip.targetTrackOrBusId.equals("bus_1", ignoreCase = true) ||
            strip.targetTrackOrBusId.equals("bus1", ignoreCase = true) ||
            strip.busType.equals("Main", ignoreCase = true) ||
            strip.label.equals("Bus 1", ignoreCase = true)
    }

    internal fun isNoOutputDestination(dest: String?): Boolean {
        if (dest == null) return false
        val trimmed = dest.trim()
        return trimmed.equals("No Output", ignoreCase = true) ||
            trimmed.equals("None", ignoreCase = true) ||
            trimmed.equals("Unassigned", ignoreCase = true)
    }

    /**
     * Mixes `frameCount` stereo samples at 48,000 Hz starting at `startSample48k` across all
     * audible Audio tracks in [timeline], routing through per-track [FairlightChannelStrip],
     * Aux/Submix buses, VCA groups, and the Master Bus (`Bus 1`).
     */
    fun mixTimelineStereoBlock(
        context: Context?,
        project: ResolveProject,
        timeline: TimelineModel,
        startSample48k: Long,
        frameCount: Int,
        fps: Double,
        customStrips: List<FairlightChannelStrip> = project.fairlightStrips,
        monitorDim: Boolean = false,
        speedRatio: Double = 1.0,
        onlyTrackIndex: Int? = null,
        automationOverrideEnabled: Boolean? = null,
        skipMasterBus: Boolean = false,
        offlineRender: Boolean = false,
        dspSession: FairlightDspEngine.DspRenderSession? = null
    ): Pair<FloatArray, AudioMeterSnapshot> {
        if (!offlineRender) {
            lastKnownProject = project
        }
        val isOffline = offlineRender || dspSession != null
        val effectiveSession = dspSession ?: if (isOffline) FairlightDspEngine.DspRenderSession() else null
        val safeTotalFrames = frameCount.coerceIn(1, SAMPLE_RATE_48K * 4)
        val safeSpeed = (if (speedRatio.isFinite()) abs(speedRatio) else 1.0).coerceIn(0.125, 16.0)

        // Sub-slice large offline render blocks (> 512 samples) into 256-sample (~5.33ms) sub-blocks
        // so fast fader / trim / pan / EQ automation curves never stairstep at 85ms chunk boundaries!
        if (isOffline && safeTotalFrames > 512) {
            val subBlockSize = 256
            val combinedOut = FloatArray(safeTotalFrames * 2)
            var maxMasterL = -60f
            var maxMasterR = -60f
            val aggTrackPeaks = HashMap<Int, Pair<Float, Float>>()
            val aggBusPeaks = HashMap<String, Pair<Float, Float>>()
            val aggGr = HashMap<String, Float>()

            var renderedFrames = 0
            while (renderedFrames < safeTotalFrames) {
                val sliceFrames = min(subBlockSize, safeTotalFrames - renderedFrames)
                val sliceStartSample = startSample48k + (renderedFrames.toDouble() * safeSpeed).roundToLong()
                val (slicePcm, sliceSnap) = mixTimelineStereoBlockInternal(
                    context = context,
                    project = project,
                    timeline = timeline,
                    startSample48k = sliceStartSample,
                    frameCount = sliceFrames,
                    fps = fps,
                    customStrips = customStrips,
                    monitorDim = monitorDim,
                    speedRatio = safeSpeed,
                    onlyTrackIndex = onlyTrackIndex,
                    automationOverrideEnabled = automationOverrideEnabled,
                    skipMasterBus = skipMasterBus,
                    offlineRender = true,
                    dspSession = effectiveSession,
                    recursionDepth = 0
                )
                val copyFloats = min(sliceFrames * 2, slicePcm.size)
                System.arraycopy(slicePcm, 0, combinedOut, renderedFrames * 2, copyFloats)
                if (sliceSnap.masterLeftDb > maxMasterL) maxMasterL = sliceSnap.masterLeftDb
                if (sliceSnap.masterRightDb > maxMasterR) maxMasterR = sliceSnap.masterRightDb
                for ((k, v) in sliceSnap.trackPeaksDb) {
                    val prev = aggTrackPeaks[k]
                    aggTrackPeaks[k] = if (prev == null) v else max(prev.first, v.first) to max(prev.second, v.second)
                }
                for ((k, v) in sliceSnap.busPeaksDb) {
                    val prev = aggBusPeaks[k]
                    aggBusPeaks[k] = if (prev == null) v else max(prev.first, v.first) to max(prev.second, v.second)
                }
                for ((k, v) in sliceSnap.gainReductionDb) {
                    val prev = aggGr[k] ?: 0f
                    if (v > prev) aggGr[k] = v
                }
                renderedFrames += sliceFrames
            }
            return combinedOut to AudioMeterSnapshot(
                masterLeftDb = maxMasterL,
                masterRightDb = maxMasterR,
                trackPeaksDb = aggTrackPeaks,
                busPeaksDb = aggBusPeaks,
                gainReductionDb = aggGr
            )
        }

        return mixTimelineStereoBlockInternal(
            context = context,
            project = project,
            timeline = timeline,
            startSample48k = startSample48k,
            frameCount = safeTotalFrames,
            fps = fps,
            customStrips = customStrips,
            monitorDim = monitorDim,
            speedRatio = safeSpeed,
            onlyTrackIndex = onlyTrackIndex,
            automationOverrideEnabled = automationOverrideEnabled,
            skipMasterBus = skipMasterBus,
            offlineRender = isOffline,
            dspSession = effectiveSession,
            recursionDepth = 0
        )
    }

    internal fun mixTimelineStereoBlockInternal(
        context: Context?,
        project: ResolveProject,
        timeline: TimelineModel,
        startSample48k: Long,
        frameCount: Int,
        fps: Double,
        customStrips: List<FairlightChannelStrip>,
        monitorDim: Boolean,
        speedRatio: Double,
        onlyTrackIndex: Int?,
        automationOverrideEnabled: Boolean?,
        skipMasterBus: Boolean,
        offlineRender: Boolean,
        dspSession: FairlightDspEngine.DspRenderSession?,
        recursionDepth: Int
    ): Pair<FloatArray, AudioMeterSnapshot> {
        val safeFrames = frameCount.coerceIn(1, SAMPLE_RATE_48K * 4)
        val safeFps = (if (fps.isFinite() && fps > 0.0) fps else 24.0).coerceIn(1.0, 240.0)
        val safeSpeed = (if (speedRatio.isFinite()) abs(speedRatio) else 1.0).coerceIn(0.125, 16.0)
        val masterBuffer = FloatArray(safeFrames * 2)
        if (recursionDepth > 4) {
            return masterBuffer to AudioMeterSnapshot()
        }

        val effectiveStrips = customStrips.ifEmpty { project.fairlightStrips }

        // Detect non-contiguous seek / timeline switch on live stream only:
        // clear transient filter/compressor states WITHOUT wiping BS.1770-4 Integrated/LRA/True-Peak loudness history!
        if (recursionDepth == 0 && !offlineRender && dspSession == null) {
            synchronized(continuityLock) {
                val expected = lastExpectedNextSample48k
                val maxTolerance = max(96L, (safeFrames * safeSpeed * 0.25).roundToLong())
                if (timeline.id != lastMixedTimelineId || expected < 0L || abs(startSample48k - expected) > maxTolerance) {
                    FairlightDspEngine.resetFilterStateOnSeek()
                }
                lastMixedTimelineId = timeline.id
                lastExpectedNextSample48k = startSample48k + (safeFrames.toDouble() * safeSpeed).roundToLong()
            }
        }

        val explicitAudioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }
        val knownAudioIndices = explicitAudioTracks.map { it.index }.toSet()
        val implicitAudioTracks = timeline.clips
            .filter { it.trackType == TrackType.AUDIO && it.trackIndex !in knownAudioIndices }
            .map { it.trackIndex }
            .distinct()
            .sorted()
            .map { idx ->
                TimelineTrack(
                    id = "a$idx",
                    type = TrackType.AUDIO,
                    index = idx,
                    name = "Audio $idx",
                    isEnabled = true
                )
            }
        val allAudioTracks = (explicitAudioTracks + implicitAudioTracks).sortedBy { it.index }

        fun findTrackStrip(trk: TimelineTrack): FairlightChannelStrip? =
            effectiveStrips.firstOrNull {
                !it.isBus && (
                    it.targetTrackOrBusId == trk.id ||
                        it.id == "strip_${trk.id}" ||
                        it.targetTrackOrBusId.equals("a${trk.index}", ignoreCase = true)
                    )
            }

        val allAuxAndSubmixBuses = effectiveStrips.filter { it.isBus && !isMainBusStrip(it) }
        val (topoSortedAllBuses, blockedCycleEdges) = topologicalSortBuses(allAuxAndSubmixBuses)
        val busById = topoSortedAllBuses.associateBy { it.id }

        // Determine referenced sidechain key tracks & buses when exporting an isolated track stem (`onlyTrackIndex != null`)
        val neededStemSidechainBusIds = HashSet<String>()
        val neededStemSidechainTrackIndices = HashSet<Int>()
        if (onlyTrackIndex != null) {
            val targetTrk = allAudioTracks.firstOrNull { it.index == onlyTrackIndex }
            val targetSt = targetTrk?.let(::findTrackStrip)
            val targetClipsNeedDuck = timeline.clips.any {
                it.trackType == TrackType.AUDIO && it.trackIndex == onlyTrackIndex && it.enabled && it.properties.audioDuckingListen
            }
            val targetKeySrc = targetSt?.dynamics?.sidechainKeySource?.trim().orEmpty()
            val targetWantsSpecificKey = targetKeySrc.isNotEmpty() &&
                !targetKeySrc.equals("None", ignoreCase = true) &&
                !targetKeySrc.equals("Any Sidechain", ignoreCase = true) &&
                !targetKeySrc.equals("SC Key 1", ignoreCase = true)
            val targetWantsBroadcastKey = targetClipsNeedDuck ||
                (targetSt != null && !targetSt.dynamics.sidechainSend && (
                    targetSt.dynamics.sidechainListen ||
                        targetKeySrc.equals("Any Sidechain", ignoreCase = true) ||
                        targetKeySrc.equals("SC Key 1", ignoreCase = true)
                    ))

            if (targetWantsSpecificKey) {
                for (b in topoSortedAllBuses) {
                    if (matchesStripOrTrackKey(targetKeySrc, b, null)) {
                        neededStemSidechainBusIds.add(b.id)
                    }
                }
                for (t in allAudioTracks) {
                    if (t.index != onlyTrackIndex && matchesStripOrTrackKey(targetKeySrc, findTrackStrip(t), t)) {
                        neededStemSidechainTrackIndices.add(t.index)
                    }
                }
            }
            if (targetWantsBroadcastKey) {
                for (b in topoSortedAllBuses) {
                    if (b.dynamics.sidechainSend) neededStemSidechainBusIds.add(b.id)
                }
                for (t in allAudioTracks) {
                    if (t.index == onlyTrackIndex) continue
                    val st = findTrackStrip(t)
                    val clipSend = timeline.clips.any {
                        it.trackType == TrackType.AUDIO && it.trackIndex == t.index && it.enabled && it.properties.audioDuckingKeySend
                    }
                    if (st?.dynamics?.sidechainSend == true || clipSend) {
                        neededStemSidechainTrackIndices.add(t.index)
                    }
                }
            }
            // Transitively include any upstream buses & tracks feeding `neededStemSidechainBusIds`
            if (neededStemSidechainBusIds.isNotEmpty()) {
                var changed = true
                while (changed) {
                    changed = false
                    for (b in topoSortedAllBuses) {
                        if (b.id in neededStemSidechainBusIds) {
                            // Also include sidechain keys referenced by this key bus itself
                            val bKey = b.dynamics.sidechainKeySource.trim()
                            if (bKey.isNotEmpty() && !bKey.equals("None", ignoreCase = true)) {
                                topoSortedAllBuses.filter { matchesStripOrTrackKey(bKey, it, null) }
                                    .forEach { if (neededStemSidechainBusIds.add(it.id)) changed = true }
                                allAudioTracks.filter { matchesStripOrTrackKey(bKey, findTrackStrip(it), it) }
                                    .forEach { neededStemSidechainTrackIndices.add(it.index) }
                            }
                            continue
                        }
                        val destBus = resolveBusByDestination(b.busDestination, topoSortedAllBuses, b.id)
                        val feedsNeeded = (destBus != null && destBus.id in neededStemSidechainBusIds && (b.id to destBus.id) !in blockedCycleEdges) ||
                            b.auxSends.any { snd ->
                                snd.enabled && snd.levelDb > -99.5f &&
                                    resolveBusByDestination(snd.busId, topoSortedAllBuses, b.id)?.let { tb ->
                                        tb.id in neededStemSidechainBusIds && (b.id to tb.id) !in blockedCycleEdges
                                    } == true
                            }
                        if (feedsNeeded && neededStemSidechainBusIds.add(b.id)) {
                            changed = true
                        }
                    }
                }
                for (t in allAudioTracks) {
                    if (t.index == onlyTrackIndex) continue
                    val st = findTrackStrip(t) ?: continue
                    val destBus = resolveBusByDestination(st.busDestination, topoSortedAllBuses, null)
                    val feedsBus = (destBus != null && destBus.id in neededStemSidechainBusIds) ||
                        st.auxSends.any { snd ->
                            snd.enabled && snd.levelDb > -99.5f &&
                                resolveBusByDestination(snd.busId, topoSortedAllBuses, null)?.id in neededStemSidechainBusIds
                        }
                    if (feedsBus) {
                        neededStemSidechainTrackIndices.add(t.index)
                    }
                }
            }
        }

        val audioTracks = allAudioTracks.filter { trk ->
            onlyTrackIndex == null ||
                trk.index == onlyTrackIndex ||
                trk.index in neededStemSidechainTrackIndices
        }
        if (audioTracks.isEmpty()) {
            return masterBuffer to AudioMeterSnapshot()
        }

        val auxAndSubmixBuses = if (onlyTrackIndex == null) {
            topoSortedAllBuses
        } else {
            topoSortedAllBuses.filter { it.id in neededStemSidechainBusIds }
        }
        val audioTracksById = allAudioTracks.associateBy { it.id }

        fun hasMutedFolderAncestor(trk: TimelineTrack): Boolean {
            var curId = trk.folderTrackId
            var depth = 0
            val seen = HashSet<String>(4)
            while (!curId.isNullOrBlank() && depth < 4 && seen.add(curId)) {
                val ancestorFolder = audioTracksById[curId] ?: break
                if (ancestorFolder.isMuted || findTrackStrip(ancestorFolder)?.isMuted == true) return true
                curId = ancestorFolder.folderTrackId
                depth++
            }
            return false
        }

        fun hasSoloFolderAncestor(trk: TimelineTrack): Boolean {
            var curId = trk.folderTrackId
            var depth = 0
            val seen = HashSet<String>(4)
            while (!curId.isNullOrBlank() && depth < 4 && seen.add(curId)) {
                val ancestorFolder = audioTracksById[curId] ?: break
                if (ancestorFolder.isSolo || findTrackStrip(ancestorFolder)?.isSolo == true) return true
                curId = ancestorFolder.folderTrackId
                depth++
            }
            return false
        }

        fun hasSoloSafeFolderAncestor(trk: TimelineTrack): Boolean {
            var curId = trk.folderTrackId
            var depth = 0
            val seen = HashSet<String>(4)
            while (!curId.isNullOrBlank() && depth < 4 && seen.add(curId)) {
                val ancestorFolder = audioTracksById[curId] ?: break
                if (ancestorFolder.isSoloSafe || findTrackStrip(ancestorFolder)?.isSoloSafe == true) return true
                curId = ancestorFolder.folderTrackId
                depth++
            }
            return false
        }

        val anyTrackSolo = onlyTrackIndex == null && allAudioTracks.any { trk ->
            trk.isSolo || findTrackStrip(trk)?.isSolo == true || hasSoloFolderAncestor(trk)
        }
        val anyAuxBusSolo = onlyTrackIndex == null && auxAndSubmixBuses.any { it.isSolo }
        val anySubmixSolo = onlyTrackIndex == null && auxAndSubmixBuses.any {
            it.isSolo && !it.busType.equals("Aux", ignoreCase = true)
        }
        val vcaById = project.vcaGroups.associateBy { it.id }
        val anyVcaSolo = onlyTrackIndex == null && project.vcaGroups.any { it.isSolo }

        // Precompute which buses route (directly or transitively) to a soloed Submix/Aux, and which buses carry a soloed upstream bus
        fun busReachesSoloedBus(startBus: FairlightChannelStrip): Boolean {
            var cur: FairlightChannelStrip? = startBus
            val seen = HashSet<String>(8)
            while (cur != null && seen.add(cur.id)) {
                if (cur.isMuted) return false
                if (cur.isSolo) return true
                val next = resolveBusByDestination(cur.busDestination, auxAndSubmixBuses, cur.id)
                cur = if (next != null && (cur.id to next.id) !in blockedCycleEdges) next else null
            }
            return false
        }

        val busesCarryingUpstreamSolo = HashSet<String>()
        if (anyAuxBusSolo) {
            for (b in auxAndSubmixBuses) {
                if (b.isSolo && !b.isMuted) {
                    var cur = resolveBusByDestination(b.busDestination, auxAndSubmixBuses, b.id)
                    val seen = HashSet<String>(8)
                    var prevId = b.id
                    while (cur != null && seen.add(cur.id)) {
                        if ((prevId to cur.id) in blockedCycleEdges) break
                        busesCarryingUpstreamSolo.add(cur.id)
                        prevId = cur.id
                        cur = resolveBusByDestination(cur.busDestination, auxAndSubmixBuses, cur.id)
                    }
                }
            }
        }

        val blockStartSample48k = startSample48k.toDouble()
        val blockEndSample48k = startSample48k.toDouble() + safeFrames.toDouble() * safeSpeed
        val exactPlayheadFrameDouble = (((startSample48k.toDouble() + (safeFrames * 0.5 * safeSpeed)) / SAMPLE_RATE_48K.toDouble()) * safeFps)
            .coerceAtLeast(0.0)
        val currentPlayheadFrame = exactPlayheadFrameDouble.roundToLong().coerceAtLeast(0L)
        val stateKeySuffix = if (recursionDepth > 0) "@d${recursionDepth}_${timeline.id}" else ""

        val trackPeaksDb = HashMap<Int, Pair<Float, Float>>()
        val busPeaksDb = HashMap<String, Pair<Float, Float>>()
        val gainReductionMap = HashMap<String, Float>()
        val scratchLR = FloatArray(2)
        var capturedSpectrumBuffer: FloatArray? = null
        val wantedSpectrumStripId = if (recursionDepth == 0 && !offlineRender) activeSpectrumStripId else null

        val auxBusBuffers = HashMap<String, FloatArray>(auxAndSubmixBuses.size)
        for (auxBus in auxAndSubmixBuses) {
            auxBusBuffers[auxBus.id] = FloatArray(safeFrames * 2)
        }
        val perSourceSidechainMap = HashMap<String, FloatArray>()
        val chunkSharedSidechainBus = FloatArray(safeFrames * 2)
        val chunkClipSidechainKey = FloatArray(safeFrames * 2)
        var hasBroadcastSidechainSender = effectiveStrips.any { it.dynamics.sidechainSend } ||
            timeline.clips.any { it.trackType == TrackType.AUDIO && it.enabled && it.properties.audioDuckingKeySend }

        if (recursionDepth == 0) {
            if (dspSession != null) {
                dspSession.clearSidechainKeyBuffer(safeFrames * 2)
            } else {
                FairlightDspEngine.clearSidechainKeyBuffer(safeFrames * 2)
            }
        }

        class PreparedTrackMixChunk(
            val track: TimelineTrack,
            val trackStrip: FairlightChannelStrip?,
            val vca: FairlightVcaGroup?,
            val autoActive: Boolean,
            val trackAudible: Boolean,
            val isTrackSoloOrSafe: Boolean,
            val feedsSoloedSubmix: Boolean,
            val trackBuffer: FloatArray?,
            val hasNonZero: Boolean,
            val isStripSidechainSender: Boolean,
            val isStripSidechainListener: Boolean,
            val clipDuckListenAmountDb: Float
        ) {
            val isSidechainReceiverTrack: Boolean
                get() = isStripSidechainListener || clipDuckListenAmountDb > 0f
        }

        val preparedTracks = ArrayList<PreparedTrackMixChunk>(audioTracks.size)
        val samplesPerFrame = SAMPLE_RATE_48K.toDouble() / safeFps

        // PASS 0: Evaluate raw clip PCM across all active tracks in the chunk
        for (track in audioTracks) {
            val trackStrip = findTrackStrip(track)

            // VCA Group Mute / Solo / Fader inheritance
            val vca = trackStrip?.vcaGroupId?.let { vcaById[it] }
            val vcaMuted = (vca?.isMuted == true) || (anyVcaSolo && vca?.isSolo != true)

            // Automation curve evaluation (`Off / Read / Touch / Latch / Trim`)
            val autoActive = shouldEvaluateAutomation(trackStrip, automationOverrideEnabled, offlineRender)
            val autoMute = if (autoActive && trackStrip != null) {
                val mPts = trackStrip.automationCurves["mute"]
                if (!mPts.isNullOrEmpty()) evaluateAutomationAtFrameDouble(mPts, exactPlayheadFrameDouble, 0f) >= 0.5f else false
            } else false

            val isTrackMuted = track.isMuted || trackStrip?.isMuted == true || hasMutedFolderAncestor(track)
            val isTrackSolo = track.isSolo || trackStrip?.isSolo == true || hasSoloFolderAncestor(track)
            val isTrackSoloSafe = track.isSoloSafe || trackStrip?.isSoloSafe == true || hasSoloSafeFolderAncestor(track)
            val directDestBus = resolveBusByDestination(trackStrip?.busDestination, auxAndSubmixBuses, null)
            val feedsSoloedSubmix = onlyTrackIndex == null && directDestBus != null && busReachesSoloedBus(directDestBus)

            val trackAudible = track.isEnabled &&
                !isTrackMuted &&
                !vcaMuted &&
                !autoMute &&
                (!anyTrackSolo || isTrackSolo || isTrackSoloSafe || feedsSoloedSubmix)

            val isSender = trackStrip?.dynamics?.sidechainSend == true
            val rawKeySrc = trackStrip?.dynamics?.sidechainKeySource?.trim().orEmpty()
            val hasExplicitKeySrc = rawKeySrc.isNotEmpty() && !rawKeySrc.equals("None", ignoreCase = true)
            val isListener = (trackStrip?.dynamics?.sidechainListen == true || hasExplicitKeySrc) && !isSender

            if (!trackAudible) {
                preparedTracks.add(
                    PreparedTrackMixChunk(
                        track = track,
                        trackStrip = trackStrip,
                        vca = vca,
                        autoActive = autoActive,
                        trackAudible = false,
                        isTrackSoloOrSafe = isTrackSolo || isTrackSoloSafe,
                        feedsSoloedSubmix = feedsSoloedSubmix,
                        trackBuffer = null,
                        hasNonZero = false,
                        isStripSidechainSender = isSender,
                        isStripSidechainListener = isListener,
                        clipDuckListenAmountDb = 0f
                    )
                )
                continue
            }

            // Gather all enabled audio clips on this track sorted by recordStartFrame so abutting crossfades
            // (including pre-in head handles & post-out tail handles) are detected and evaluated accurately.
            val trackClipsSorted = timeline.clips
                .filter { it.trackType == TrackType.AUDIO && it.trackIndex == track.index && it.enabled }
                .sortedBy { it.recordStartFrame }

            if (trackClipsSorted.isEmpty()) {
                preparedTracks.add(
                    PreparedTrackMixChunk(
                        track = track,
                        trackStrip = trackStrip,
                        vca = vca,
                        autoActive = autoActive,
                        trackAudible = true,
                        isTrackSoloOrSafe = isTrackSolo || isTrackSoloSafe,
                        feedsSoloedSubmix = feedsSoloedSubmix,
                        trackBuffer = null,
                        hasNonZero = false,
                        isStripSidechainSender = isSender,
                        isStripSidechainListener = isListener,
                        clipDuckListenAmountDb = 0f
                    )
                )
                continue
            }

            val clipContexts = ArrayList<ClipAudioTransferContext>(4)
            var maxClipDuckListenDb = 0f

            for (idx in trackClipsSorted.indices) {
                val clip = trackClipsSorted[idx]
                val prevClip = trackClipsSorted.getOrNull(idx - 1)
                val nextClip = trackClipsSorted.getOrNull(idx + 1)

                val abutsPrev = prevClip != null && abs(clip.recordStartFrame - prevClip.recordEndFrame) <= 1L
                val abutsNext = nextClip != null && abs(nextClip.recordStartFrame - clip.recordEndFrame) <= 1L

                val leftCrossSpec = if (abutsPrev) {
                    (clip.startTransition ?: prevClip?.endTransition)?.takeIf { it.durationFrames > 0L }
                } else null
                val rightCrossSpec = if (abutsNext) {
                    (nextClip?.startTransition ?: clip.endTransition)?.takeIf { it.durationFrames > 0L }
                } else null

                val standaloneStartSpec = if (!abutsPrev) {
                    clip.startTransition?.takeIf { it.durationFrames > 0L }
                } else null
                val standaloneEndSpec = if (!abutsNext) {
                    clip.endTransition?.takeIf { it.durationFrames > 0L }
                } else null

                val recStartSample = clip.recordStartFrame.toDouble() * samplesPerFrame
                val durSamples = max(1.0, clip.durationFrames.toDouble() * samplesPerFrame)
                val recEndSample = recStartSample + durSamples

                val leftWin: TransitionSampleWindow? = when {
                    leftCrossSpec != null -> computeCrossfadeWindow48k(
                        cutFrame = clip.recordStartFrame,
                        spec = leftCrossSpec,
                        samplesPerFrame = samplesPerFrame,
                        isIncoming = true,
                        isCrossfade = true,
                        partnerClipId = prevClip?.id
                    )
                    standaloneStartSpec != null -> {
                        val dSamples = min(durSamples, standaloneStartSpec.durationFrames.coerceAtLeast(1L).toDouble() * samplesPerFrame)
                        TransitionSampleWindow(
                            startSample48k = recStartSample,
                            endSample48k = max(recStartSample + 1.0, recStartSample + dSamples),
                            law = resolveCrossfadeLaw(standaloneStartSpec),
                            isIncoming = true,
                            isCrossfade = false,
                            partnerClipId = null
                        )
                    }
                    else -> null
                }

                val rightWin: TransitionSampleWindow? = when {
                    rightCrossSpec != null -> computeCrossfadeWindow48k(
                        cutFrame = nextClip!!.recordStartFrame,
                        spec = rightCrossSpec,
                        samplesPerFrame = samplesPerFrame,
                        isIncoming = false,
                        isCrossfade = true,
                        partnerClipId = nextClip.id
                    )
                    standaloneEndSpec != null -> {
                        val dSamples = min(durSamples, standaloneEndSpec.durationFrames.coerceAtLeast(1L).toDouble() * samplesPerFrame)
                        TransitionSampleWindow(
                            startSample48k = max(recStartSample, recEndSample - dSamples),
                            endSample48k = max(recStartSample + 1.0, recEndSample),
                            law = resolveCrossfadeLaw(standaloneEndSpec),
                            isIncoming = false,
                            isCrossfade = false,
                            partnerClipId = null
                        )
                    }
                    else -> null
                }

                val evalStartSample = if (leftCrossSpec != null && leftWin != null) {
                    leftWin.startSample48k
                } else {
                    recStartSample
                }
                val evalEndSample = if (rightCrossSpec != null && rightWin != null) {
                    rightWin.endSample48k
                } else {
                    recEndSample
                }

                // Skip clips whose extended evaluation window doesn't overlap the current 48kHz block
                if (evalEndSample < blockStartSample48k - 2.0 || evalStartSample > blockEndSample48k + 2.0) {
                    continue
                }

                val probeTlFrame = (blockStartSample48k / samplesPerFrame).toLong()
                    .coerceIn(clip.recordStartFrame, (clip.recordEndFrame - 1L).coerceAtLeast(clip.recordStartFrame))
                val resolvedSource = resolveClipAudioSource(project, timeline, clip, probeTlFrame)
                val ctx = buildClipAudioTransferContext(
                    context = context,
                    project = project,
                    clip = clip,
                    resolvedSource = resolvedSource,
                    timelineFps = safeFps,
                    evalStartSample48k = evalStartSample,
                    evalEndSample48k = evalEndSample,
                    leftTransitionWindow = leftWin,
                    rightTransitionWindow = rightWin,
                    blockStartSample48k = blockStartSample48k,
                    blockEndSample48k = blockEndSample48k,
                    offlineRender = offlineRender,
                    dspSession = dspSession,
                    recursionDepth = recursionDepth
                )
                if (ctx != null) {
                    if (ctx.enabledClipEffects.isEmpty() && clip.linkedClipId != null) {
                        val linkedFx = timeline.clips.firstOrNull { it.id == clip.linkedClipId }
                            ?.effects
                            ?.filter { fx ->
                                fx.enabled && (
                                    fx.category.equals("Audio FX", ignoreCase = true) ||
                                        fx.category.equals("Fairlight FX", ignoreCase = true) ||
                                        fx.category.equals("AudioFX", ignoreCase = true)
                                    )
                            }
                            .orEmpty()
                        if (linkedFx.isNotEmpty()) {
                            ctx.enabledClipEffects = linkedFx
                        }
                    }
                    clipContexts.add(ctx)
                    if (clip.properties.audioDuckingListen) {
                        val amt = (clip.properties.audioDuckingAmountDb.takeIf { it.isFinite() } ?: 14f).coerceIn(0f, 42f)
                        if (amt > maxClipDuckListenDb) maxClipDuckListenDb = amt
                    }
                }
            }

            if (clipContexts.size >= 2) {
                val ctxById = clipContexts.associateBy { it.clip.id }
                for (c in clipContexts) {
                    c.leftPartner = c.leftTransitionWindow?.partnerClipId?.let { ctxById[it] }
                    c.rightPartner = c.rightTransitionWindow?.partnerClipId?.let { ctxById[it] }
                }
                // Clamp each abutting crossfade TransitionSampleWindow to valid source handles on BOTH clips
                for (c in clipContexts) {
                    val rWin = c.rightTransitionWindow
                    val partner = c.rightPartner
                    val lWin = partner?.leftTransitionWindow
                    if (rWin != null && rWin.isCrossfade && partner != null && lWin != null && lWin.isCrossfade) {
                        clampSharedCrossfadeWindowToValidHandles(c, partner, rWin, lWin)
                    }
                }
            }

            if (clipContexts.isEmpty()) {
                preparedTracks.add(
                    PreparedTrackMixChunk(
                        track = track,
                        trackStrip = trackStrip,
                        vca = vca,
                        autoActive = autoActive,
                        trackAudible = true,
                        isTrackSoloOrSafe = isTrackSolo || isTrackSoloSafe,
                        feedsSoloedSubmix = feedsSoloedSubmix,
                        trackBuffer = null,
                        hasNonZero = false,
                        isStripSidechainSender = isSender,
                        isStripSidechainListener = isListener,
                        clipDuckListenAmountDb = 0f
                    )
                )
                continue
            }

            val trackBuffer = FloatArray(safeFrames * 2)
            var hasNonZero = false
            val anyClipHasFx = clipContexts.any { it.enabledClipEffects.isNotEmpty() }

            if (!anyClipHasFx) {
                // Zero-effect fast path / クリップエフェクト未使用時の高速パス
                for (s in 0 until safeFrames) {
                    val timelineSample48k = startSample48k.toDouble() + s.toDouble() * safeSpeed
                    var sumL = 0f
                    var sumR = 0f

                    for (ctx in clipContexts) {
                        if (timelineSample48k < ctx.evalStartSample48k || timelineSample48k >= ctx.evalEndSample48k) {
                            continue
                        }
                        evaluateClipStereoAtTimelineSample(
                            context = context,
                            ctx = ctx,
                            timelineSample48k = timelineSample48k,
                            transportSpeed = safeSpeed,
                            outLR = scratchLR
                        )
                        val cL = scratchLR[0]
                        val cR = scratchLR[1]
                        sumL += cL
                        sumR += cR
                        if (ctx.clip.properties.audioDuckingKeySend && !isSender && (cL != 0f || cR != 0f)) {
                            chunkClipSidechainKey[s * 2] = (chunkClipSidechainKey[s * 2] + cL).coerceIn(-8f, 8f)
                            chunkClipSidechainKey[s * 2 + 1] = (chunkClipSidechainKey[s * 2 + 1] + cR).coerceIn(-8f, 8f)
                            hasBroadcastSidechainSender = true
                        }
                    }

                    if (sumL != 0f || sumR != 0f) {
                        hasNonZero = true
                        trackBuffer[s * 2] = sumL
                        trackBuffer[s * 2 + 1] = sumR
                    }
                }
            } else {
                // Per-clip stateful Audio FX path (`clipfx:<clipId>:<depth>`) / クリップ単位音声FX評価パス
                for (ctx in clipContexts) {
                    val clipFxList = ctx.enabledClipEffects
                    if (clipFxList.isEmpty()) {
                        for (s in 0 until safeFrames) {
                            val timelineSample48k = startSample48k.toDouble() + s.toDouble() * safeSpeed
                            if (timelineSample48k < ctx.evalStartSample48k || timelineSample48k >= ctx.evalEndSample48k) {
                                continue
                            }
                            evaluateClipStereoAtTimelineSample(
                                context = context,
                                ctx = ctx,
                                timelineSample48k = timelineSample48k,
                                transportSpeed = safeSpeed,
                                outLR = scratchLR
                            )
                            val cL = scratchLR[0]
                            val cR = scratchLR[1]
                            if (cL != 0f || cR != 0f) {
                                hasNonZero = true
                                trackBuffer[s * 2] += cL
                                trackBuffer[s * 2 + 1] += cR
                                if (ctx.clip.properties.audioDuckingKeySend && !isSender) {
                                    chunkClipSidechainKey[s * 2] = (chunkClipSidechainKey[s * 2] + cL).coerceIn(-8f, 8f)
                                    chunkClipSidechainKey[s * 2 + 1] = (chunkClipSidechainKey[s * 2 + 1] + cR).coerceIn(-8f, 8f)
                                    hasBroadcastSidechainSender = true
                                }
                            }
                        }
                    } else {
                        var firstS = -1
                        var lastS = -1
                        for (s in 0 until safeFrames) {
                            val timelineSample48k = startSample48k.toDouble() + s.toDouble() * safeSpeed
                            if (timelineSample48k >= ctx.evalStartSample48k && timelineSample48k < ctx.evalEndSample48k) {
                                if (firstS < 0) firstS = s
                                lastS = s
                            }
                        }
                        if (firstS >= 0 && lastS >= firstS) {
                            val spanFrames = lastS - firstS + 1
                            val clipSlice = FloatArray(spanFrames * 2)
                            for (k in 0 until spanFrames) {
                                val s = firstS + k
                                val timelineSample48k = startSample48k.toDouble() + s.toDouble() * safeSpeed
                                evaluateClipStereoAtTimelineSample(
                                    context = context,
                                    ctx = ctx,
                                    timelineSample48k = timelineSample48k,
                                    transportSpeed = safeSpeed,
                                    outLR = scratchLR
                                )
                                clipSlice[k * 2] = scratchLR[0]
                                clipSlice[k * 2 + 1] = scratchLR[1]
                            }
                            FairlightDspEngine.applyClipEffectsStateful(
                                clipStateKey = "clipfx:${ctx.clip.id}:$recursionDepth",
                                interleavedStereo = clipSlice,
                                numFrames = spanFrames,
                                sampleRate = SAMPLE_RATE_48K,
                                effects = clipFxList,
                                dspSession = dspSession
                            )
                            val sendKey = ctx.clip.properties.audioDuckingKeySend && !isSender
                            for (k in 0 until spanFrames) {
                                val cL = clipSlice[k * 2]
                                val cR = clipSlice[k * 2 + 1]
                                if (cL != 0f || cR != 0f) {
                                    val s = firstS + k
                                    hasNonZero = true
                                    trackBuffer[s * 2] += cL
                                    trackBuffer[s * 2 + 1] += cR
                                    if (sendKey) {
                                        chunkClipSidechainKey[s * 2] = (chunkClipSidechainKey[s * 2] + cL).coerceIn(-8f, 8f)
                                        chunkClipSidechainKey[s * 2 + 1] = (chunkClipSidechainKey[s * 2 + 1] + cR).coerceIn(-8f, 8f)
                                        hasBroadcastSidechainSender = true
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Pre-register raw pre-fader clip buffer under canonical track/strip keys so even strip-less tracks or mutual sidechains resolve!
            registerSidechainSourceBuffer(perSourceSidechainMap, trackStrip, track, trackBuffer)

            preparedTracks.add(
                PreparedTrackMixChunk(
                    track = track,
                    trackStrip = trackStrip,
                    vca = vca,
                    autoActive = autoActive,
                    trackAudible = true,
                    isTrackSoloOrSafe = isTrackSolo || isTrackSoloSafe,
                    feedsSoloedSubmix = feedsSoloedSubmix,
                    trackBuffer = trackBuffer,
                    hasNonZero = hasNonZero,
                    isStripSidechainSender = isSender,
                    isStripSidechainListener = isListener,
                    clipDuckListenAmountDb = maxClipDuckListenDb
                )
            )
        }

        // Helper to synchronize `chunkSidechainKey` from `chunkSharedSidechainBus` + `chunkClipSidechainKey`
        var chunkSidechainKey = FloatArray(safeFrames * 2)
        fun rebuildChunkSidechainKey() {
            var anyNonZero = false
            for (i in 0 until safeFrames * 2) {
                val sum = (chunkSharedSidechainBus[i] + chunkClipSidechainKey[i]).coerceIn(-8f, 8f)
                chunkSidechainKey[i] = sum
                if (sum != 0f) anyNonZero = true
            }
            if (anyNonZero && onlyTrackIndex == null && recursionDepth == 0) {
                if (dspSession != null) dspSession.publishSidechainKeyBuffer(chunkSidechainKey)
                else FairlightDspEngine.publishSidechainKeyBuffer(chunkSidechainKey)
            }
        }
        rebuildChunkSidechainKey()

        // Partition tracks & topologically-sorted buses into 4 deterministic DSP stages:
        // Stage 1: Non-sidechain-receiving tracks (e.g. Dialogue A1/A2, or Track 2 keying Track 1)
        // Stage 2: Non-sidechain-receiving upstream Submix/Aux buses not fed by Stage-3 tracks (e.g. Dialogue Submix)
        // Stage 3: Sidechain-receiving tracks (e.g. Music Track keyed by Dialogue Submix or Track 2!)
        // Stage 4: Remaining downstream / sidechain-receiving Submix/Aux buses (e.g. Music Submix, Shared Reverb Aux)
        val (stage3Tracks, stage1Tracks) = preparedTracks.partition { it.isSidechainReceiverTrack }

        fun isBusSidechainReceiver(bus: FairlightChannelStrip): Boolean {
            val dyn = bus.dynamics
            if (dyn.sidechainSend) return false
            val kSrc = dyn.sidechainKeySource.trim()
            return (kSrc.isNotEmpty() && !kSrc.equals("None", ignoreCase = true)) || dyn.sidechainListen
        }

        val stage4BusIds = HashSet<String>()
        for (bus in auxAndSubmixBuses) {
            if (isBusSidechainReceiver(bus)) {
                stage4BusIds.add(bus.id)
            }
        }
        // Any bus fed directly by an audible Stage-3 track belongs in Stage 4 unless that bus is explicitly
        // referenced as a sidechainKeySource by a Stage-3 track!
        val explicitKeyTargetsOfStage3 = stage3Tracks.mapNotNull { prep ->
            prep.trackStrip?.dynamics?.sidechainKeySource?.trim()?.takeIf {
                it.isNotEmpty() && !it.equals("None", ignoreCase = true)
            }
        }
        for (prep in stage3Tracks) {
            if (!prep.trackAudible) continue
            val st = prep.trackStrip ?: continue
            val dBus = resolveBusByDestination(st.busDestination, auxAndSubmixBuses, null)
            if (dBus != null && explicitKeyTargetsOfStage3.none { matchesStripOrTrackKey(it, dBus, null) } && !dBus.dynamics.sidechainSend) {
                stage4BusIds.add(dBus.id)
            }
            for (snd in st.auxSends) {
                if (!snd.enabled || snd.levelDb <= -99.5f) continue
                val sBus = resolveBusByDestination(snd.busId, auxAndSubmixBuses, null)
                if (sBus != null && explicitKeyTargetsOfStage3.none { matchesStripOrTrackKey(it, sBus, null) } && !sBus.dynamics.sidechainSend) {
                    stage4BusIds.add(sBus.id)
                }
            }
        }
        // Propagate Stage 4 downstream along non-cyclic bus edges so if Upstream Submix is in Stage 4, Downstream Submix is too!
        var busStageChanged = true
        while (busStageChanged) {
            busStageChanged = false
            for (bus in auxAndSubmixBuses) {
                if (bus.id !in stage4BusIds) continue
                val dBus = resolveBusByDestination(bus.busDestination, auxAndSubmixBuses, bus.id)
                if (dBus != null && (bus.id to dBus.id) !in blockedCycleEdges && stage4BusIds.add(dBus.id)) {
                    busStageChanged = true
                }
                for (snd in bus.auxSends) {
                    if (!snd.enabled || snd.levelDb <= -99.5f) continue
                    val sBus = resolveBusByDestination(snd.busId, auxAndSubmixBuses, bus.id)
                    if (sBus != null && (bus.id to sBus.id) !in blockedCycleEdges && stage4BusIds.add(sBus.id)) {
                        busStageChanged = true
                    }
                }
            }
        }
        val stage2Buses = auxAndSubmixBuses.filter { it.id !in stage4BusIds }
        val stage4Buses = auxAndSubmixBuses.filter { it.id in stage4BusIds }

        fun processPreparedTrack(prep: PreparedTrackMixChunk) {
            val track = prep.track
            val isStemHelperTrack = onlyTrackIndex != null && track.index != onlyTrackIndex
            val trackStrip = prep.trackStrip

            if (!prep.trackAudible || prep.trackBuffer == null) {
                if (prep.trackAudible && prep.isStripSidechainListener && trackStrip != null) {
                    val gapKey = resolveSidechainKeyForStrip(
                        strip = trackStrip,
                        sharedSidechainKey = chunkSidechainKey,
                        perSourceMap = perSourceSidechainMap,
                        hasBroadcastSender = hasBroadcastSidechainSender
                    )
                    val dspStrip = applyAutomatedEqOffsetToStrip(trackStrip, exactPlayheadFrameDouble, prep.autoActive)
                    FairlightDspEngine.processStereoBufferAdvanced(
                        interleavedStereo = FloatArray(safeFrames * 2),
                        sampleRate = SAMPLE_RATE_48K,
                        strip = dspStrip,
                        sidechainKeyStereo = gapKey,
                        overrideFaderDb = -100f,
                        overridePanX = 0f,
                        dspSession = dspSession,
                        stateKeySuffix = stateKeySuffix
                    )
                }
                if (!isStemHelperTrack) {
                    trackPeaksDb[track.index] = -60f to -60f
                    if (trackStrip != null) gainReductionMap[trackStrip.id] = 0f
                }
                return
            }

            val trackBuffer = prep.trackBuffer
            val hasNonZero = prep.hasNonZero

            var autoDuckGrDb = 0f
            val stripAlreadySidechainDucking = trackStrip?.dynamics?.enabled == true && prep.isStripSidechainListener
            if (prep.clipDuckListenAmountDb > 0f && !stripAlreadySidechainDucking) {
                autoDuckGrDb = FairlightDspEngine.applyClipAutoDuckingStateful(
                    duckKey = "autoduck:${timeline.id}:${track.id}:$recursionDepth",
                    interleavedStereo = trackBuffer,
                    sidechainKeyStereo = chunkSidechainKey,
                    sampleRate = SAMPLE_RATE_48K,
                    duckAmountDb = prep.clipDuckListenAmountDb,
                    thresholdDb = -32.0f,
                    dspSession = dspSession
                )
            }

            val preFaderTap = FloatArray(safeFrames * 2)
            val extKey = if (prep.isStripSidechainListener && trackStrip != null) {
                resolveSidechainKeyForStrip(
                    strip = trackStrip,
                    sharedSidechainKey = chunkSidechainKey,
                    perSourceMap = perSourceSidechainMap,
                    hasBroadcastSender = hasBroadcastSidechainSender
                )
            } else null

            val hasTimeTailFx = trackStrip?.inserts?.any { fx ->
                fx.enabled && (fx.displayName.contains("Reverb", true) || fx.displayName.contains("Delay", true))
            } == true

            val processedTrack: FloatArray = if (trackStrip != null && (hasNonZero || prep.isStripSidechainListener || prep.isStripSidechainSender || hasTimeTailFx)) {
                val effFaderDb = if (hasNonZero || hasTimeTailFx || prep.isStripSidechainListener) {
                    computeEffectiveStripFaderDb(trackStrip, prep.vca?.faderDb ?: 0f, exactPlayheadFrameDouble, prep.autoActive)
                } else {
                    -100f
                }
                val effPanX = computeEffectiveStripPanX(trackStrip, exactPlayheadFrameDouble, prep.autoActive)
                val dspStrip = applyAutomatedEqOffsetToStrip(trackStrip, exactPlayheadFrameDouble, prep.autoActive)
                if (prep.isStripSidechainSender) {
                    hasBroadcastSidechainSender = true
                }
                FairlightDspEngine.processStereoBufferAdvanced(
                    interleavedStereo = trackBuffer,
                    sampleRate = SAMPLE_RATE_48K,
                    strip = dspStrip,
                    sidechainKeyStereo = extKey,
                    overrideFaderDb = effFaderDb,
                    overridePanX = effPanX,
                    preFaderTapOut = preFaderTap,
                    accumulateSidechainSend = prep.isStripSidechainSender,
                    dspSession = dspSession,
                    sidechainAccumOut = if (prep.isStripSidechainSender) chunkSharedSidechainBus else null,
                    stateKeySuffix = stateKeySuffix
                )
            } else {
                System.arraycopy(trackBuffer, 0, preFaderTap, 0, safeFrames * 2)
                trackBuffer
            }

            // Register PRE-FADER key signal (post-Trim/Insert/EQ, pre-Fader/Pan!) in `perSourceSidechainMap`
            registerSidechainSourceBuffer(perSourceSidechainMap, trackStrip, track, preFaderTap)

            if (!isStemHelperTrack) {
                if (trackStrip != null) {
                    val stripGr = if (dspSession != null) {
                        dspSession.getLastGainReductionDb(trackStrip.id, stateKeySuffix)
                    } else {
                        FairlightDspEngine.getLastGainReductionDb(trackStrip.id, stateKeySuffix)
                    }
                    gainReductionMap[trackStrip.id] = max(stripGr, autoDuckGrDb)
                    if (wantedSpectrumStripId == trackStrip.id) {
                        capturedSpectrumBuffer = processedTrack
                    }
                } else if (autoDuckGrDb > 0f) {
                    gainReductionMap["strip_${track.id}"] = autoDuckGrDb
                }
            }

            // Route Pre-Fader and Post-Fader Aux Sends into Aux/Submix buses
            if (trackStrip != null && auxBusBuffers.isNotEmpty()) {
                for (send in trackStrip.auxSends) {
                    if (!send.enabled || send.levelDb <= -99.5f) continue
                    val targetBus = resolveBusByDestination(send.busId, auxAndSubmixBuses, null) ?: continue
                    // Suppress unsoloed tracks' Aux Sends when `anyAuxBusSolo && !anyTrackSolo`
                    if (onlyTrackIndex == null && anyAuxBusSolo) {
                        val allowSendUnderBusSolo = prep.isTrackSoloOrSafe ||
                            prep.feedsSoloedSubmix ||
                            (!anySubmixSolo && !anyTrackSolo && targetBus.isSolo)
                        if (!allowSendUnderBusSolo) continue
                    }
                    val targetBusBuf = auxBusBuffers[targetBus.id] ?: continue
                    val sendGain = FairlightDspEngine.dbToLinear(send.levelDb)
                    val srcTap = if (send.preFader) preFaderTap else processedTrack
                    for (i in 0 until safeFrames * 2) {
                        targetBusBuf[i] += srcTap[i] * sendGain
                    }
                }
            }

            // Route Main Track Output either to assigned Submix Bus, No Output, or directly to Main Bus 1
            val trackDest = trackStrip?.busDestination
            val trackIsNoOutput = isNoOutputDestination(trackDest)
            val routedSubmix = if (!trackIsNoOutput && trackStrip != null && auxBusBuffers.isNotEmpty()) {
                resolveBusByDestination(trackDest, auxAndSubmixBuses, null)
            } else null

            val destAccum: FloatArray? = when {
                isStemHelperTrack -> {
                    // Stem helper track: feed referenced sidechain Submix if needed, NEVER sum directly to stem masterBuffer!
                    if (routedSubmix != null && routedSubmix.id in neededStemSidechainBusIds) {
                        auxBusBuffers[routedSubmix.id]
                    } else null
                }
                onlyTrackIndex != null && track.index == onlyTrackIndex -> {
                    if (trackIsNoOutput) null else masterBuffer
                }
                trackIsNoOutput -> null
                routedSubmix != null -> {
                    val allowIntoSubmix = !anyAuxBusSolo ||
                        prep.isTrackSoloOrSafe ||
                        prep.feedsSoloedSubmix ||
                        routedSubmix.isSoloSafe
                    if (allowIntoSubmix) auxBusBuffers[routedSubmix.id] else null
                }
                anyAuxBusSolo && !prep.isTrackSoloOrSafe -> null
                anyTrackSolo && !prep.isTrackSoloOrSafe -> null
                else -> masterBuffer
            }

            var peakL = 0f
            var peakR = 0f
            for (s in 0 until safeFrames) {
                val l = processedTrack[s * 2]
                val r = processedTrack[s * 2 + 1]
                val absL = abs(l)
                val absR = abs(r)
                if (absL > peakL) peakL = absL
                if (absR > peakR) peakR = absR
                if (destAccum != null) {
                    destAccum[s * 2] += l
                    destAccum[s * 2 + 1] += r
                }
            }
            if (!isStemHelperTrack) {
                trackPeaksDb[track.index] = linearToDbClamped(peakL) to linearToDbClamped(peakR)
            }
        }

        val processedBusIds = HashSet<String>(auxAndSubmixBuses.size)
        fun processSingleAuxOrSubmixBus(auxBus: FairlightChannelStrip) {
            processedBusIds.add(auxBus.id)
            val rawBusBuf = auxBusBuffers[auxBus.id] ?: return
            val vca = auxBus.vcaGroupId?.let { vcaById[it] }
            val vcaMuted = vca?.isMuted == true || (anyVcaSolo && vca?.isSolo != true)
            val autoActive = shouldEvaluateAutomation(auxBus, automationOverrideEnabled, offlineRender)
            val busAutoMute = if (autoActive) {
                val mPts = auxBus.automationCurves["mute"]
                if (!mPts.isNullOrEmpty()) evaluateAutomationAtFrameDouble(mPts, exactPlayheadFrameDouble, 0f) >= 0.5f else false
            } else false
            val busAudible = !auxBus.isMuted &&
                !vcaMuted &&
                !busAutoMute &&
                (!anyAuxBusSolo || auxBus.isSolo || auxBus.isSoloSafe || auxBus.id in busesCarryingUpstreamSolo)

            if (!busAudible) {
                val silentPair = -60f to -60f
                if (onlyTrackIndex == null) {
                    busPeaksDb[auxBus.id] = silentPair
                    trackPeaksDb[busMeterKey(auxBus.id)] = silentPair
                    gainReductionMap[auxBus.id] = 0f
                }
                return
            }

            val effFaderDb = computeEffectiveStripFaderDb(auxBus, vca?.faderDb ?: 0f, exactPlayheadFrameDouble, autoActive)
            val effPanX = computeEffectiveStripPanX(auxBus, exactPlayheadFrameDouble, autoActive)
            val isScReceiver = isBusSidechainReceiver(auxBus)
            val busExtKey = if (isScReceiver) {
                resolveSidechainKeyForStrip(
                    strip = auxBus,
                    sharedSidechainKey = chunkSidechainKey,
                    perSourceMap = perSourceSidechainMap,
                    hasBroadcastSender = hasBroadcastSidechainSender
                )
            } else null

            val busPreFaderTap = FloatArray(safeFrames * 2)
            val dspBusStrip = applyAutomatedEqOffsetToStrip(auxBus, exactPlayheadFrameDouble, autoActive)
            if (auxBus.dynamics.sidechainSend) {
                hasBroadcastSidechainSender = true
            }
            val processedAux = FairlightDspEngine.processStereoBufferAdvanced(
                interleavedStereo = rawBusBuf,
                sampleRate = SAMPLE_RATE_48K,
                strip = dspBusStrip,
                sidechainKeyStereo = busExtKey,
                overrideFaderDb = effFaderDb,
                overridePanX = effPanX,
                preFaderTapOut = busPreFaderTap,
                accumulateSidechainSend = auxBus.dynamics.sidechainSend,
                dspSession = dspSession,
                sidechainAccumOut = if (auxBus.dynamics.sidechainSend) chunkSharedSidechainBus else null,
                stateKeySuffix = stateKeySuffix
            )

            // Register pre-fader / post-submix-DSP key buffer under all canonical bus keys
            registerSidechainSourceBuffer(perSourceSidechainMap, auxBus, null, busPreFaderTap)

            if (auxBus.dynamics.sidechainSend) {
                rebuildChunkSidechainKey()
            }

            if (onlyTrackIndex == null) {
                gainReductionMap[auxBus.id] = if (dspSession != null) {
                    dspSession.getLastGainReductionDb(auxBus.id, stateKeySuffix)
                } else {
                    FairlightDspEngine.getLastGainReductionDb(auxBus.id, stateKeySuffix)
                }
                if (wantedSpectrumStripId == auxBus.id) {
                    capturedSpectrumBuffer = processedAux
                }

                var bPeakL = 0f
                var bPeakR = 0f
                for (s in 0 until safeFrames) {
                    val al = abs(processedAux[s * 2])
                    val ar = abs(processedAux[s * 2 + 1])
                    if (al > bPeakL) bPeakL = al
                    if (ar > bPeakR) bPeakR = ar
                }
                val busPair = linearToDbClamped(bPeakL) to linearToDbClamped(bPeakR)
                busPeaksDb[auxBus.id] = busPair
                trackPeaksDb[busMeterKey(auxBus.id)] = busPair
            }

            // Evaluate Bus -> Bus Aux Sends (cycle-protected!)
            for (send in auxBus.auxSends) {
                if (!send.enabled || send.levelDb <= -99.5f) continue
                val targetBus = resolveBusByDestination(send.busId, auxAndSubmixBuses, auxBus.id) ?: continue
                if ((auxBus.id to targetBus.id) in blockedCycleEdges || targetBus.id in processedBusIds) continue
                val targetBuf = auxBusBuffers[targetBus.id] ?: continue
                val sendGain = FairlightDspEngine.dbToLinear(send.levelDb)
                val srcTap = if (send.preFader) busPreFaderTap else processedAux
                for (i in 0 until safeFrames * 2) {
                    targetBuf[i] += srcTap[i] * sendGain
                }
            }

            // Route Bus Output to downstream Submix/Aux Bus or Main Bus 1 (never sum helper key buses into stem export!)
            val busDest = auxBus.busDestination
            if (!isNoOutputDestination(busDest)) {
                val downstreamBus = resolveBusByDestination(busDest, auxAndSubmixBuses, auxBus.id)
                val validDownstreamBuf = if (downstreamBus != null &&
                    (auxBus.id to downstreamBus.id) !in blockedCycleEdges &&
                    downstreamBus.id !in processedBusIds
                ) {
                    auxBusBuffers[downstreamBus.id]
                } else null

                val targetOut: FloatArray? = when {
                    validDownstreamBuf != null -> validDownstreamBuf
                    onlyTrackIndex != null -> null
                    else -> masterBuffer
                }
                if (targetOut != null) {
                    for (i in 0 until safeFrames * 2) {
                        targetOut[i] += processedAux[i]
                    }
                }
            }
        }

        // Execute 4-Stage Mix Graph
        for (prep in stage1Tracks) {
            processPreparedTrack(prep)
        }
        rebuildChunkSidechainKey()

        for (bus in stage2Buses) {
            processSingleAuxOrSubmixBus(bus)
        }
        rebuildChunkSidechainKey()

        for (prep in stage3Tracks) {
            processPreparedTrack(prep)
        }
        rebuildChunkSidechainKey()

        for (bus in stage4Buses) {
            processSingleAuxOrSubmixBus(bus)
        }

        // Apply Bus 1 Master Fairlight strip if configured (skip master strip for isolated track stems, nested compound clips, or explicit pre-Bus-1 track sum)
        val busStrip = if (onlyTrackIndex == null && !skipMasterBus && recursionDepth == 0) {
            effectiveStrips.firstOrNull { isMainBusStrip(it) }
        } else null

        val masterProcessed = if (busStrip != null) {
            val vca = busStrip.vcaGroupId?.let { vcaById[it] }
            val mainVcaMuted = vca?.isMuted == true || (anyVcaSolo && vca?.isSolo != true)
            val autoActive = shouldEvaluateAutomation(busStrip, automationOverrideEnabled, offlineRender)
            val mainAutoMute = if (autoActive) {
                val mPts = busStrip.automationCurves["mute"]
                if (!mPts.isNullOrEmpty()) evaluateAutomationAtFrameDouble(mPts, exactPlayheadFrameDouble, 0f) >= 0.5f else false
            } else false
            if (busStrip.isMuted || mainVcaMuted || mainAutoMute || isNoOutputDestination(busStrip.busDestination)) {
                gainReductionMap[busStrip.id] = 0f
                FloatArray(safeFrames * 2)
            } else {
                val effFaderDb = computeEffectiveStripFaderDb(busStrip, vca?.faderDb ?: 0f, exactPlayheadFrameDouble, autoActive)
                val effPanX = computeEffectiveStripPanX(busStrip, exactPlayheadFrameDouble, autoActive)
                val dspMainStrip = applyAutomatedEqOffsetToStrip(busStrip, exactPlayheadFrameDouble, autoActive)
                val mainExtKey = if (!busStrip.dynamics.sidechainSend &&
                    (!busStrip.dynamics.sidechainKeySource.equals("None", ignoreCase = true) || busStrip.dynamics.sidechainListen)
                ) {
                    resolveSidechainKeyForStrip(
                        strip = busStrip,
                        sharedSidechainKey = chunkSidechainKey,
                        perSourceMap = perSourceSidechainMap,
                        hasBroadcastSender = hasBroadcastSidechainSender
                    )
                } else null
                FairlightDspEngine.processStereoBufferAdvanced(
                    interleavedStereo = masterBuffer,
                    sampleRate = SAMPLE_RATE_48K,
                    strip = dspMainStrip,
                    sidechainKeyStereo = mainExtKey,
                    overrideFaderDb = effFaderDb,
                    overridePanX = effPanX,
                    dspSession = dspSession,
                    stateKeySuffix = stateKeySuffix
                ).also {
                    gainReductionMap[busStrip.id] = if (dspSession != null) {
                        dspSession.getLastGainReductionDb(busStrip.id, stateKeySuffix)
                    } else {
                        FairlightDspEngine.getLastGainReductionDb(busStrip.id, stateKeySuffix)
                    }
                    if (wantedSpectrumStripId == busStrip.id) {
                        capturedSpectrumBuffer = it
                    }
                }
            }
        } else {
            masterBuffer
        }

        // NEVER apply Control Room `monitorDim` or `[-1, 1]` clipping to Bus 1 Peak Meters, Master RTA,
        // BS.1770-4 Loudness, or offline float32 renders! Keep finite guard ±64f (~+36 dBFS headroom).
        var masterPeakL = 0f
        var masterPeakR = 0f
        for (s in 0 until safeFrames) {
            val rawL = masterProcessed[s * 2]
            val rawR = masterProcessed[s * 2 + 1]
            val l = if (rawL.isFinite()) rawL.coerceIn(-64.0f, 64.0f) else 0f
            val r = if (rawR.isFinite()) rawR.coerceIn(-64.0f, 64.0f) else 0f
            masterProcessed[s * 2] = l
            masterProcessed[s * 2 + 1] = r
            val al = abs(l)
            val ar = abs(r)
            if (al > masterPeakL) masterPeakL = al
            if (ar > masterPeakR) masterPeakR = ar
        }

        val masterPair = linearToDbClamped(masterPeakL) to linearToDbClamped(masterPeakR)
        if (busStrip != null) {
            busPeaksDb[busStrip.id] = masterPair
            trackPeaksDb[busMeterKey(busStrip.id)] = masterPair
        }

        if (recursionDepth > 0 || offlineRender) {
            // Preserve full unclipped float32 headroom for Compound Clips, 32-bit IEEE Float WAV, and Deliver Loudness Normalization!
            return masterProcessed to AudioMeterSnapshot(
                masterLeftDb = masterPair.first,
                masterRightDb = masterPair.second,
                trackPeaksDb = trackPeaksDb,
                busPeaksDb = busPeaksDb,
                gainReductionDb = gainReductionMap
            )
        }

        val loudness = if (onlyTrackIndex == null) {
            FairlightDspEngine.updateRealtimeLoudnessBs1770(masterProcessed, SAMPLE_RATE_48K)
        } else {
            FairlightDspEngine.analyzeLoudnessBs1770(masterProcessed, SAMPLE_RATE_48K)
        }

        val spectrumSource = capturedSpectrumBuffer ?: masterProcessed
        val spectrumBins = if (onlyTrackIndex == null) {
            FairlightDspEngine.computeLiveRtaSpectrum64BinsDb(spectrumSource, SAMPLE_RATE_48K)
        } else null

        // Safety bound ±8f on live speaker return (Control Room Dim/Volume/Mono is applied downstream by ResolveViewModelImpl)
        for (i in 0 until safeFrames * 2) {
            masterProcessed[i] = masterProcessed[i].coerceIn(-8.0f, 8.0f)
        }

        val snapshot = AudioMeterSnapshot(
            masterLeftDb = masterPair.first,
            masterRightDb = masterPair.second,
            trackPeaksDb = trackPeaksDb,
            busPeaksDb = busPeaksDb,
            loudness = loudness,
            gainReductionDb = gainReductionMap,
            eqSpectrumBinsDb = spectrumBins
        )

        return masterProcessed to snapshot
    }


    internal data class ResolvedClipAudioSource(
        val mediaItem: MediaPoolItem?,
        val nestedTimeline: TimelineModel? = null,
        val isCompoundOrTimeline: Boolean = false,
        val isUnresolvedMulticam: Boolean = false,
        val subclipInFrame: Long = 0L,
        val syncedAudioOffsetFrames: Long = 0L,
        val multicamSyncOffsetFrames: Long = 0L
    ) {
        val sourceBaseFrames: Long
            get() = subclipInFrame + syncedAudioOffsetFrames + multicamSyncOffsetFrames
    }


    // =========================================================================
    // PUBLIC & INTERNAL MEMBER FORWARDERS / ルーティング・クリップ転送への委譲メソッド
    // =========================================================================

    fun mixSourceMediaStereoBlock(
        context: Context?,
        item: MediaPoolItem?,
        startSample48k: Long,
        frameCount: Int,
        speedRatio: Double = 1.0,
        monitorDim: Boolean = false,
        project: ResolveProject? = null
    ): Pair<FloatArray, AudioMeterSnapshot> = mixSourceMediaStereoBlockImpl(
        context = context,
        item = item,
        startSample48k = startSample48k,
        frameCount = frameCount,
        speedRatio = speedRatio,
        monitorDim = monitorDim,
        project = project
    )

    fun evaluateAutomationAtFrame(
        points: List<KeyframePoint>,
        frame: Long,
        fallback: Float
    ): Float = evaluateAutomationAtFrameImpl(points, frame, fallback)

    fun evaluateAutomationAtFrameDouble(
        points: List<KeyframePoint>,
        frameDouble: Double,
        fallback: Float
    ): Float = evaluateAutomationAtFrameDoubleImpl(points, frameDouble, fallback)

    fun evaluateFadeEnvelope(progress01: Double, curveShape: Float): Float =
        evaluateFadeEnvelopeImpl(progress01, curveShape)

    internal fun resolveClipAudioSource(
        project: ResolveProject,
        timeline: TimelineModel,
        clip: TimelineClip,
        probeTimelineFrame: Long? = null
    ): ResolvedClipAudioSource = resolveClipAudioSourceImpl(
        project = project,
        timeline = timeline,
        clip = clip,
        probeTimelineFrame = probeTimelineFrame
    )
}
