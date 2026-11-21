/**
 * Track/interval geometry helpers, link-preserving sub-span clipping, Multicam angle timeline
 * construction & live angle switching/flattening, Compound Clip nesting/decomposition,
 * Extend Edit to Playhead, and frame-accurate horizontal clip nudging.
 *
 * Container & Geometry Invariants:
 * - Interval Subtraction (`clearRangesPreservingLinks`): Splits or trims stationary clips overlapped by
 *   incoming edits while preserving V/A `linkedClipId` partnerships across surviving sub-spans.
 * - Multicam (`MULTICAM_CLIP`): Backed by a real nested `TimelineModel` (`V1/A1 .. Vk/Ak` per angle),
 *   supporting bidirectional sync when opened in timeline, live cut/switch (`1..16`), and native flattening.
 * - Compound Clips (`COMPOUND_CLIP`): Encapsulates multi-track selections into a nested timeline or
 *   decomposes wrappers back onto parent tracks with exact record-frame and handle offsets.
 *
 * 日本語概要 (区間ジオメトリ演算・マルチカム・複合クリップ・ナッジ操作):
 * - トラック自動生成、リンクを維持した区間消去 (`clearRangesPreservingLinks`)、部分クリップ切り出し (`buildSubSpanClip`)
 *   などのタイムライン区間ジオメトリ基盤を提供します。
 * - マルチカムクリップ (`MULTICAM_CLIP`) のアングル別ネストタイムライン生成・双方向同期・アングル切替/ライブカット・
 *   元カメラクリップへのフラット化 (`Flatten`) を実装します。
 * - 選択クリップ群を単一の複合クリップ (`COMPOUND_CLIP`) にまとめるネスト処理と、親タイムラインへ元の構成を展開する
 *   分解 (`Decompose`) 処理、さらに再生ヘッドへの編集点延長およびフレーム単位のナッジ移動を提供します。
 */
package io.github.bookcut.studio.engine.nle

import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.MulticamAngle
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.SpeedPoint
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import kotlin.math.abs
import kotlin.math.roundToLong

// =========================================================================
// TRACK & CLIP GEOMETRY HELPERS / トラック＆クリップ区間ジオメトリ補助関数
// =========================================================================

/**
 * Guarantees that `(type, trackIndex)` exists on [timeline], creating sequential intermediate tracks
 * (`1..trackIndex`) if needed while respecting the single-active-subtitle-track rule.
 *
 * 日本語: 指定された種別・番号のトラックが存在することを保証し、不足している場合は連番でトラックを自動生成します。
 */
internal fun TimelineEditEngine.ensureTrackExistsImpl(
    timeline: TimelineModel,
    type: TrackType,
    targetIndex: Int
): TimelineModel {
    var working = timeline
    var currentMax = working.tracks.filter { it.type == type }.maxOfOrNull { it.index } ?: 0
    while (currentMax < targetIndex) {
        working = addTrack(working, type)
        currentMax++
    }
    return working
}

internal fun TimelineEditEngine.findOrCreateUnoccupiedTrackIndex(
    timeline: TimelineModel,
    type: TrackType,
    minIndex: Int,
    rangeStart: Long,
    rangeEnd: Long
): Int {
    val maxExisting = timeline.tracks.filter { it.type == type }.maxOfOrNull { it.index } ?: 0
    for (idx in minIndex..maxExisting) {
        val trk = timeline.tracks.firstOrNull { it.type == type && it.index == idx }
        if (trk != null && trk.isLocked) continue
        val occupied = timeline.clips.any { c ->
            c.trackType == type &&
                c.trackIndex == idx &&
                c.recordStartFrame < rangeEnd &&
                c.recordEndFrame > rangeStart
        }
        if (!occupied) return idx
    }
    return maxOf(minIndex, maxExisting + 1)
}

internal fun TimelineEditEngine.subtractIntervals(
    clipStart: Long,
    clipEnd: Long,
    cutIntervals: List<Pair<Long, Long>>
): List<Pair<Long, Long>> {
    if (clipEnd <= clipStart) return emptyList()
    if (cutIntervals.isEmpty()) return listOf(clipStart to clipEnd)
    val out = ArrayList<Pair<Long, Long>>(2)
    var cursor = clipStart
    for ((cutS, cutE) in cutIntervals) {
        if (cutE <= cursor) continue
        if (cutS >= clipEnd) break
        if (cutS > cursor) {
            out.add(cursor to minOf(cutS, clipEnd))
        }
        cursor = maxOf(cursor, cutE)
        if (cursor >= clipEnd) break
    }
    if (cursor < clipEnd) {
        out.add(cursor to clipEnd)
    }
    return out
}

internal fun TimelineEditEngine.buildSubSpanClip(
    orig: TimelineClip,
    newId: String,
    subStart: Long,
    subEnd: Long,
    newLinkedClipId: String?
): TimelineClip {
    val subDur = (subEnd - subStart).coerceAtLeast(1L)
    if (subStart == orig.recordStartFrame && subEnd == orig.recordEndFrame) {
        return if (newId == orig.id && newLinkedClipId == orig.linkedClipId) {
            orig
        } else {
            orig.copy(id = newId, linkedClipId = newLinkedClipId)
        }
    }
    val localStart = (subStart - orig.recordStartFrame).coerceAtLeast(0L)
    val localEnd = (subEnd - orig.recordStartFrame).coerceAtLeast(localStart)
    val rawSpeed = orig.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
    val isFreeze = rawSpeed <= 0.001f

    val totalSrcSpan = if (isFreeze) 0L else orig.integrateSpeedOffsetFrames(orig.durationFrames.toDouble()).roundToLong().coerceAtLeast(0L)
    val startSrcSpan = if (isFreeze) 0L else orig.integrateSpeedOffsetFrames(localStart.toDouble()).roundToLong().coerceAtLeast(0L)
    val endSrcSpan = if (isFreeze) 0L else orig.integrateSpeedOffsetFrames(localEnd.toDouble()).roundToLong().coerceAtLeast(0L)

    val newSrcStart = when {
        isFreeze -> orig.sourceStartFrame
        orig.properties.reverseSpeed -> orig.sourceStartFrame + (totalSrcSpan - endSrcSpan).coerceAtLeast(0L)
        else -> orig.sourceStartFrame + startSrcSpan
    }

    val (newSpeedPoints, newBaseSpeed) = if (isFreeze) {
        val frz = if (orig.speedPoints.isNotEmpty()) listOf(SpeedPoint(0L, 0f, false)) else emptyList()
        frz to 0f
    } else if (orig.speedPoints.isEmpty()) {
        emptyList<SpeedPoint>() to rawSpeed
    } else {
        val baseAtSubStart = activeSpeedAtOffset(orig, localStart)
        val slicedPts = orig.speedPoints
            .sortedBy { it.timelineOffsetFrames }
            .filter { it.timelineOffsetFrames > localStart && it.timelineOffsetFrames < localEnd }
            .map { it.copy(timelineOffsetFrames = (it.timelineOffsetFrames - localStart).coerceAtLeast(1L)) }
        slicedPts to baseAtSubStart
    }

    return orig.copy(
        id = newId,
        recordStartFrame = subStart,
        durationFrames = subDur,
        sourceStartFrame = newSrcStart,
        speedPoints = newSpeedPoints,
        properties = orig.properties.copy(speedPercent = newBaseSpeed),
        startTransition = if (subStart == orig.recordStartFrame) orig.startTransition else null,
        endTransition = if (subEnd == orig.recordEndFrame) orig.endTransition else null,
        linkedClipId = newLinkedClipId
    )
}

/**
 * Clears `[rangeStart, rangeEnd)` intervals across one or more `(trackType, trackIndex)` pairs simultaneously:
 * - Preserves paired `linkedClipId` across both `leftHalf`s and `rightHalf`s when linked V+A clips are bisected together!
 * - Cleans up dangling `linkedClipId = null` when only one partner was completely overwritten!
 * - Computes `sourceStartFrame` & `speedPoints` accurately for `speedPercent == 0f` (freeze), constant/variable speed, and `reverseSpeed`!
 *
 * 日本語: 指定されたトラック・フレーム区間と重なる既存クリップをトリムまたは前後分割して空白化し、残存部分の映像/音声リンク (`linkedClipId`) を再接続して維持します。
 */
internal fun TimelineEditEngine.clearRangesPreservingLinksImpl(
    clips: List<TimelineClip>,
    ranges: List<Triple<TrackType, Int, Pair<Long, Long>>>
): List<TimelineClip> {
    val validRanges = ranges.filter { it.third.second > it.third.first }
    if (validRanges.isEmpty() || clips.isEmpty()) return clips

    val mergedByTrack: Map<Pair<TrackType, Int>, List<Pair<Long, Long>>> = validRanges
        .groupBy({ it.first to it.second }, { it.third })
        .mapValues { (_, list) -> mergeIntervals(list) }

    val survivingSpansById = HashMap<String, List<Pair<Long, Long>>>(clips.size)
    val removedIds = HashSet<String>()
    val spanIdsById = HashMap<String, List<String>>(clips.size)

    for (clip in clips) {
        val trackCuts = mergedByTrack[clip.trackType to clip.trackIndex]
        val spans = if (trackCuts == null) {
            listOf(clip.recordStartFrame to clip.recordEndFrame)
        } else {
            subtractIntervals(clip.recordStartFrame, clip.recordEndFrame, trackCuts)
        }
        survivingSpansById[clip.id] = spans
        if (spans.isEmpty()) {
            removedIds.add(clip.id)
        } else {
            val ids = ArrayList<String>(spans.size)
            ids.add(clip.id)
            for (k in 1 until spans.size) {
                ids.add(nextClipId("${clip.id}_rem"))
            }
            spanIdsById[clip.id] = ids
        }
    }

    val result = ArrayList<TimelineClip>(clips.size + 2)
    for (clip in clips) {
        val spans = survivingSpansById[clip.id] ?: continue
        if (spans.isEmpty()) continue
        val myIds = spanIdsById.getValue(clip.id)

        val origPartnerId = clip.linkedClipId
        val partnerSpans = origPartnerId?.let { survivingSpansById[it] }
        val partnerIds = origPartnerId?.let { spanIdsById[it] }

        for (idx in spans.indices) {
            val (subS, subE) = spans[idx]
            val subId = myIds[idx]

            val resolvedLink: String? = when {
                origPartnerId == null || origPartnerId in removedIds || partnerSpans.isNullOrEmpty() || partnerIds == null -> null
                spans.size == partnerSpans.size -> partnerIds[idx]
                partnerSpans.size == 1 -> {
                    // Partner was not bisected, whereas `clip` was bisected -> only link the half with greater overlap to partner
                    val (pS, pE) = partnerSpans[0]
                    val bestIdx = spans.indices.maxByOrNull { k ->
                        (minOf(spans[k].second, pE) - maxOf(spans[k].first, pS)).coerceAtLeast(0L)
                    } ?: 0
                    if (idx == bestIdx) partnerIds[0] else null
                }
                else -> {
                    // `clip` has 1 (or different) span count while partner was bisected -> link to best overlapping partner half
                    val bestPartnerIdx = partnerSpans.indices.maxByOrNull { pIdx ->
                        (minOf(subE, partnerSpans[pIdx].second) - maxOf(subS, partnerSpans[pIdx].first)).coerceAtLeast(0L)
                    } ?: 0
                    val bestMyIdxForThatPartner = spans.indices.maxByOrNull { k ->
                        (minOf(spans[k].second, partnerSpans[bestPartnerIdx].second) - maxOf(spans[k].first, partnerSpans[bestPartnerIdx].first)).coerceAtLeast(0L)
                    } ?: 0
                    if (idx == bestMyIdxForThatPartner) partnerIds[bestPartnerIdx] else null
                }
            }

            result.add(buildSubSpanClip(clip, subId, subS, subE, resolvedLink))
        }
    }
    return result
}

internal fun TimelineEditEngine.clearRangeOnSingleTrack(
    clips: List<TimelineClip>,
    trackType: TrackType,
    trackIndex: Int,
    rangeStart: Long,
    rangeEnd: Long
): List<TimelineClip> {
    if (rangeEnd <= rangeStart) return clips
    return clearRangesPreservingLinks(clips, listOf(Triple(trackType, trackIndex, rangeStart to rangeEnd)))
}

internal fun TimelineEditEngine.shiftDownstreamClipsForMultiTrim(
    clips: List<TimelineClip>,
    trackMap: Map<Pair<TrackType, Int>, TimelineTrack>,
    editedClipIds: Set<String>,
    editedPivotsByTrack: Map<Pair<TrackType, Int>, Pair<Long, Long>>,
    defaultPivotFrame: Long,
    shiftFrames: Long
): List<TimelineClip> {
    if (shiftFrames == 0L) return clips
    val grouped = clips.groupBy { it.trackType to it.trackIndex }
    val result = ArrayList<TimelineClip>(clips.size)

    for ((trackKey, trackClips) in grouped) {
        val trk = trackMap[trackKey]
        val editedPivotFloor = editedPivotsByTrack[trackKey]
        val canRipple = trk != null && !trk.isLocked && (editedPivotFloor != null || trk.isSyncLocked)
        if (!canRipple) {
            result.addAll(trackClips)
            continue
        }
        val pivot = editedPivotFloor?.first ?: defaultPivotFrame
        val sorted = trackClips.sortedBy { it.recordStartFrame }
        var prevEnd = 0L
        for (c in sorted) {
            if (c.id !in editedClipIds && c.recordStartFrame >= pivot && !c.positionLocked) {
                val floor = if (editedPivotFloor != null) maxOf(editedPivotFloor.second, prevEnd) else prevEnd
                val shifted = c.copy(recordStartFrame = (c.recordStartFrame + shiftFrames).coerceAtLeast(floor))
                result.add(shifted)
                prevEnd = maxOf(prevEnd, shifted.recordEndFrame)
            } else {
                result.add(c)
                prevEnd = maxOf(prevEnd, c.recordEndFrame)
            }
        }
    }
    return result
}

internal fun TimelineEditEngine.shiftDownstreamClipsForTrim(
    clips: List<TimelineClip>,
    trackMap: Map<Pair<TrackType, Int>, TimelineTrack>,
    editedClipId: String,
    editedTrackKey: Pair<TrackType, Int>,
    pivotFrame: Long,
    minFloorFrame: Long,
    shiftFrames: Long
): List<TimelineClip> {
    return shiftDownstreamClipsForMultiTrim(
        clips = clips,
        trackMap = trackMap,
        editedClipIds = if (editedClipId.isEmpty()) emptySet() else setOf(editedClipId),
        editedPivotsByTrack = mapOf(editedTrackKey to (pivotFrame to minFloorFrame)),
        defaultPivotFrame = pivotFrame,
        shiftFrames = shiftFrames
    )
}

internal fun TimelineEditEngine.isExtendableGeneratorOrStill(mediaItem: MediaPoolItem): Boolean =
    mediaItem.type == MediaItemType.STILL_IMAGE ||
        mediaItem.type == MediaItemType.RAW_PHOTO ||
        mediaItem.type == MediaItemType.GENERATOR ||
        mediaItem.type == MediaItemType.TITLE

internal fun TimelineEditEngine.computeSourceMaxFrames(mediaItem: MediaPoolItem, requestedDuration: Long, fps: Double): Long {
    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    return if (isExtendableGeneratorOrStill(mediaItem)) {
        // Stills/generators extendable up to 17 hours 40 minutes (63,600 seconds)
        maxOf((63_600.0 * safeFps).roundToLong(), requestedDuration)
    } else if (mediaItem.durationFrames > 0L) {
        mediaItem.durationFrames.coerceAtLeast(1L)
    } else {
        requestedDuration.coerceAtLeast(1L)
    }
}

internal fun TimelineEditEngine.buildIncomingClipPair(
    mediaItem: MediaPoolItem,
    placeVideo: Boolean,
    placeAudio: Boolean,
    videoTrackIndex: Int,
    audioTrackIndex: Int,
    recordStart: Long,
    duration: Long,
    sourceStart: Long,
    fps: Double,
    customProperties: TimelineClipProperties = TimelineClipProperties(),
    appendedSyncedAudio: MediaPoolItem? = null,
    appendedAudioTrackIndex: Int = audioTrackIndex + 1
): List<TimelineClip> {
    val vId = if (placeVideo) nextClipId("tl_v${videoTrackIndex}_${mediaItem.id}") else null
    val aId = if (placeAudio) nextClipId("tl_a${audioTrackIndex}_${mediaItem.id}") else null
    val a2Id = if (placeAudio && appendedSyncedAudio != null) {
        nextClipId("tl_a${appendedAudioTrackIndex}_${appendedSyncedAudio.id}")
    } else null
    val srcMax = computeSourceMaxFrames(mediaItem, sourceStart + duration, fps)
    val genType = when (mediaItem.type) {
        MediaItemType.GENERATOR -> mediaItem.templateGeneratorType ?: mediaItem.name
        MediaItemType.TITLE -> mediaItem.templateGeneratorType ?: "Text+"
        MediaItemType.OGRAF -> "OGraf:${mediaItem.ografManifest?.id ?: mediaItem.name}"
        MediaItemType.LOTTIE -> "Lottie"
        else -> mediaItem.templateGeneratorType
    }
    val baseProps = mediaItem.templateClipProperties ?: customProperties
    val props = if (mediaItem.type == MediaItemType.TITLE && baseProps.textContent.isEmpty()) {
        baseProps.copy(textContent = mediaItem.name)
    } else {
        baseProps
    }
    val ografManifest = mediaItem.ografManifest
    val initialOgrafId = ografManifest?.id
    val initialOgrafValues = ografManifest?.defaultValuesMap() ?: emptyMap()
    val initialOgrafSchedule = ografManifest?.buildInitialSchedule(duration, fps) ?: emptyList()
    val initialFusionComp = mediaItem.templateFusionComposition ?: FusionComposition.defaultPassthrough()

    val out = ArrayList<TimelineClip>(3)
    if (vId != null) {
        out.add(
            TimelineClip(
                id = vId,
                mediaPoolItemId = mediaItem.id,
                name = mediaItem.name,
                trackType = TrackType.VIDEO,
                trackIndex = videoTrackIndex,
                recordStartFrame = recordStart,
                durationFrames = duration,
                sourceStartFrame = sourceStart,
                sourceMaxFrames = srcMax,
                linkedClipId = aId,
                clipColor = mediaItem.clipColor,
                flags = mediaItem.flags,
                properties = props,
                fusionComposition = initialFusionComp,
                generatorType = genType,
                ografTemplateId = initialOgrafId,
                ografValues = initialOgrafValues,
                ografScheduledActions = initialOgrafSchedule
            )
        )
    }
    if (aId != null) {
        out.add(
            TimelineClip(
                id = aId,
                mediaPoolItemId = mediaItem.id,
                name = mediaItem.name,
                trackType = TrackType.AUDIO,
                trackIndex = audioTrackIndex,
                recordStartFrame = recordStart,
                durationFrames = duration,
                sourceStartFrame = sourceStart,
                sourceMaxFrames = srcMax,
                linkedClipId = vId,
                clipColor = mediaItem.clipColor,
                flags = mediaItem.flags,
                properties = props
            )
        )
    }
    if (a2Id != null && appendedSyncedAudio != null) {
        val appendedSrcStart = (sourceStart + mediaItem.syncedAudioOffsetFrames).coerceAtLeast(0L)
        val appendedSrcMax = computeSourceMaxFrames(appendedSyncedAudio, appendedSrcStart + duration, fps)
        out.add(
            TimelineClip(
                id = a2Id,
                mediaPoolItemId = appendedSyncedAudio.id,
                name = appendedSyncedAudio.name,
                trackType = TrackType.AUDIO,
                trackIndex = appendedAudioTrackIndex,
                recordStartFrame = recordStart,
                durationFrames = duration,
                sourceStartFrame = appendedSrcStart,
                sourceMaxFrames = appendedSrcMax,
                linkedClipId = vId ?: aId,
                clipColor = appendedSyncedAudio.clipColor,
                flags = appendedSyncedAudio.flags,
                properties = props
            )
        )
    }
    return out
}

internal fun TimelineEditEngine.collectEditPoints(timeline: TimelineModel): List<Long> {
    val unlockedKeys = timeline.tracks.filter { !it.isLocked }.map { it.type to it.index }.toSet()
    val pts = sortedSetOf(0L)
    for (clip in timeline.clips) {
        if ((clip.trackType to clip.trackIndex) in unlockedKeys) {
            pts.add(clip.recordStartFrame)
            pts.add(clip.recordEndFrame)
        }
    }
    return pts.toList()
}

internal fun TimelineEditEngine.mergeIntervals(intervals: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
    val valid = intervals.filter { it.second > it.first }.sortedBy { it.first }
    if (valid.isEmpty()) return emptyList()
    val merged = ArrayList<Pair<Long, Long>>(valid.size)
    var (curS, curE) = valid[0]
    for (i in 1 until valid.size) {
        val (nextS, nextE) = valid[i]
        if (nextS <= curE) {
            curE = maxOf(curE, nextE)
        } else {
            merged.add(curS to curE)
            curS = nextS
            curE = nextE
        }
    }
    merged.add(curS to curE)
    return merged
}

/**
 * Ensures [multicamMediaId] has a real backing nested [TimelineModel] (`linkedTimelineId`)
 * with one `V(k+1)` + `A(k+1)` track pair per camera angle (`Open in Timeline`).
 * Angle 1 (`A1`) is unmuted by default while Angles `2..N` (`A2..AN`) start muted so previewing the
 * angle timeline plays cleanly without simultaneous multi-mic echo.
 *
 * 日本語: マルチカムクリップに対応するアングル別ネストタイムライン (`V1/A1 .. Vk/Ak`) の存在を保証し、未作成の場合は自動構築します。
 */
internal fun TimelineEditEngine.ensureMulticamAngleTimelineImpl(
    project: ResolveProject,
    multicamMediaId: String
): Pair<ResolveProject, String>? {
    val mcItem = project.mediaPool.firstOrNull {
        it.id == multicamMediaId && it.type == MediaItemType.MULTICAM_CLIP
    } ?: return null

    val existingTlId = mcItem.linkedTimelineId?.takeIf { tid ->
        tid.isNotBlank() && project.timelines.any { it.id == tid }
    }
    if (existingTlId != null) {
        return project to existingTlId
    }

    val nestedTlId = mcItem.linkedTimelineId?.takeIf { it.isNotBlank() } ?: nextClipId("tl_mc")
    val poolById = project.mediaPool.associateBy { it.id }
    val distinctAngles = mcItem.multicamAngles
        .map { it.angleIndex.coerceAtLeast(0) }
        .distinct()
        .sorted()
        .ifEmpty { listOf(0) }

    val nestedTracks = buildList {
        for (angleIdx in distinctAngles) {
            val trackNum = angleIdx + 1
            val angleLabel = mcItem.multicamAngles
                .firstOrNull { it.angleIndex == angleIdx }
                ?.angleName
                ?.takeIf { it.isNotBlank() }
                ?: "Angle $trackNum"
            add(
                TimelineTrack(
                    id = "mc_v$trackNum",
                    type = TrackType.VIDEO,
                    index = trackNum,
                    name = angleLabel
                )
            )
            add(
                TimelineTrack(
                    id = "mc_a$trackNum",
                    type = TrackType.AUDIO,
                    index = trackNum,
                    name = angleLabel,
                    isMuted = angleIdx > 0
                )
            )
        }
    }

    val nestedClips = buildList {
        for (angle in mcItem.multicamAngles) {
            val srcItem = poolById[angle.mediaItemId] ?: continue
            val trackNum = angle.angleIndex.coerceAtLeast(0) + 1
            val srcStart = angle.syncOffsetFrames.coerceAtLeast(0L)
            val recStart = angle.timelineStartOffsetFrames.coerceAtLeast(0L)
            val dur = (srcItem.durationFrames - srcStart).coerceAtLeast(1L)
            val srcMax = maxOf(srcItem.durationFrames.coerceAtLeast(1L), srcStart + dur)
            val hasV = srcItem.type != MediaItemType.AUDIO
            val hasA = srcItem.type == MediaItemType.AUDIO ||
                srcItem.audioChannels > 0 ||
                srcItem.syncedAudioMediaId != null ||
                srcItem.type == MediaItemType.VIDEO
            val vId = if (hasV) nextClipId("mc_ang_v$trackNum") else null
            val aId = if (hasA) nextClipId("mc_ang_a$trackNum") else null
            if (vId != null) {
                add(
                    TimelineClip(
                        id = vId,
                        mediaPoolItemId = srcItem.id,
                        name = srcItem.name,
                        trackType = TrackType.VIDEO,
                        trackIndex = trackNum,
                        recordStartFrame = recStart,
                        durationFrames = dur,
                        sourceStartFrame = srcStart,
                        sourceMaxFrames = srcMax,
                        linkedClipId = aId,
                        clipColor = srcItem.clipColor,
                        flags = srcItem.flags
                    )
                )
            }
            if (aId != null) {
                add(
                    TimelineClip(
                        id = aId,
                        mediaPoolItemId = srcItem.id,
                        name = srcItem.name,
                        trackType = TrackType.AUDIO,
                        trackIndex = trackNum,
                        recordStartFrame = recStart,
                        durationFrames = dur,
                        sourceStartFrame = srcStart,
                        sourceMaxFrames = srcMax,
                        linkedClipId = vId,
                        clipColor = srcItem.clipColor,
                        flags = srcItem.flags
                    )
                )
            }
        }
    }

    val nestedTimeline = TimelineModel(
        id = nestedTlId,
        name = mcItem.name,
        startTimecode = mcItem.startTc.ifBlank { "01:00:00:00" },
        useCustomSettings = true,
        customWidth = mcItem.width.takeIf { it > 0 } ?: project.settings.timelineResolutionWidth,
        customHeight = mcItem.height.takeIf { it > 0 } ?: project.settings.timelineResolutionHeight,
        customFps = mcItem.fps.takeIf { it.isFinite() && it > 0.0 } ?: project.settings.timelineFrameRate,
        tracks = nestedTracks,
        clips = nestedClips
    )

    val updatedPool = project.mediaPool.map { item ->
        if (item.id == mcItem.id) item.copy(linkedTimelineId = nestedTlId) else item
    }
    val updatedProject = project.copy(
        mediaPool = updatedPool,
        timelines = project.timelines + nestedTimeline
    )
    return updatedProject to nestedTlId
}

/**
 * Synchronizes manual slip/nudge/trim edits inside an `Open in Timeline` Multicam angle timeline
 * (`nestedTimelineId`) back onto the parent `MULTICAM_CLIP`'s [MulticamAngle] list.
 *
 * 日本語: 「タイムラインで開く」で編集されたマルチカム内部タイムラインのスリップ・トリム結果を親の `MulticamAngle` 定義へ同期反映します。
 */
internal fun TimelineEditEngine.syncMulticamAnglesFromNestedTimelineImpl(
    project: ResolveProject,
    nestedTimelineId: String
): ResolveProject {
    val nestedTl = project.timelines.firstOrNull { it.id == nestedTimelineId } ?: return project
    val mcItem = project.mediaPool.firstOrNull {
        it.type == MediaItemType.MULTICAM_CLIP && it.linkedTimelineId == nestedTimelineId
    } ?: return project

    val maxTrackIdx = maxOf(
        nestedTl.tracks.maxOfOrNull { it.index } ?: 0,
        nestedTl.clips.maxOfOrNull { it.trackIndex } ?: 0
    )
    if (maxTrackIdx <= 0) return project

    val rebuiltAngles = ArrayList<MulticamAngle>()
    for (trackNum in 1..maxTrackIdx) {
        val angleIdx = trackNum - 1
        val videoClipsOnTrack = nestedTl.clips
            .filter {
                it.trackType == TrackType.VIDEO &&
                    it.trackIndex == trackNum &&
                    it.enabled &&
                    !it.mediaPoolItemId.isNullOrBlank() &&
                    it.mediaPoolItemId != mcItem.id
            }
            .sortedBy { it.recordStartFrame }
        val repClips = videoClipsOnTrack.ifEmpty {
            nestedTl.clips
                .filter {
                    it.trackType == TrackType.AUDIO &&
                        it.trackIndex == trackNum &&
                        it.enabled &&
                        !it.mediaPoolItemId.isNullOrBlank() &&
                        it.mediaPoolItemId != mcItem.id
                }
                .sortedBy { it.recordStartFrame }
        }
        if (repClips.isEmpty()) continue

        val trackName = nestedTl.tracks
            .firstOrNull { it.type == TrackType.VIDEO && it.index == trackNum }
            ?.name
            ?.takeIf { it.isNotBlank() }

        for (clip in repClips) {
            val mid = clip.mediaPoolItemId ?: continue
            val existingAngle = mcItem.multicamAngles.firstOrNull {
                it.angleIndex == angleIdx && it.mediaItemId == mid
            } ?: mcItem.multicamAngles.firstOrNull { it.angleIndex == angleIdx }
            val angleName = existingAngle?.angleName?.takeIf { it.isNotBlank() }
                ?: trackName
                ?: "Angle $trackNum"
            rebuiltAngles.add(
                MulticamAngle(
                    angleIndex = angleIdx,
                    mediaItemId = mid,
                    angleName = angleName,
                    syncOffsetFrames = clip.sourceStartFrame.coerceAtLeast(0L),
                    timelineStartOffsetFrames = clip.recordStartFrame.coerceAtLeast(0L)
                )
            )
        }
    }

    if (rebuiltAngles.isEmpty()) return project
    val newDuration = nestedTl.clips.maxOfOrNull { it.recordEndFrame }?.coerceAtLeast(1L) ?: mcItem.durationFrames
    return project.copy(
        mediaPool = project.mediaPool.map { item ->
            if (item.id == mcItem.id) {
                item.copy(
                    multicamAngles = rebuiltAngles,
                    durationFrames = newDuration
                )
            } else {
                item
            }
        }
    )
}

/**
 * Nests [selectedClipIds] into a new `COMPOUND_CLIP` [MediaPoolItem] backed by a child [TimelineModel],
 * replacing the selected clips in-place on [timelineId].
 *
 * 日本語: 選択された複数クリップを新しい子タイムラインを持つ複合クリップ (`COMPOUND_CLIP`) にまとめ、元の位置へ単一クリップとして置換配置します。
 */
internal fun TimelineEditEngine.createCompoundClipImpl(
    project: ResolveProject,
    timelineId: String,
    selectedClipIds: Set<String>,
    compoundName: String,
    binId: String,
    startTimecode: String,
    expandLinked: Boolean
): ResolveProject {
    if (selectedClipIds.isEmpty()) return project
    val parentTimeline = project.timelines.firstOrNull { it.id == timelineId } ?: return project
    val expandedIds = expandWithLinkedIfEnabled(parentTimeline, selectedClipIds, expandLinked)
    val clipsToNest = parentTimeline.clips.filter { it.id in expandedIds }
    if (clipsToNest.isEmpty()) return project

    val minRecordStart = clipsToNest.minOf { it.recordStartFrame }
    val maxRecordEnd = clipsToNest.maxOf { it.recordEndFrame }
    val compoundDuration = (maxRecordEnd - minRecordStart).coerceAtLeast(1L)

    val minVTrack = clipsToNest.filter { it.trackType == TrackType.VIDEO }.minOfOrNull { it.trackIndex } ?: 1
    val minATrack = clipsToNest.filter { it.trackType == TrackType.AUDIO }.minOfOrNull { it.trackIndex } ?: 1
    val minSTrack = clipsToNest.filter { it.trackType == TrackType.SUBTITLE }.minOfOrNull { it.trackIndex } ?: 1

    val idRemap = clipsToNest.associate { it.id to nextClipId("${it.id}_nest") }
    val nestedTlId = nextClipId("tl_comp")
    val normalizedNestedClips = clipsToNest.map { c ->
        val normTrackIdx = when (c.trackType) {
            TrackType.VIDEO -> (c.trackIndex - minVTrack + 1).coerceAtLeast(1)
            TrackType.AUDIO -> (c.trackIndex - minATrack + 1).coerceAtLeast(1)
            TrackType.SUBTITLE -> (c.trackIndex - minSTrack + 1).coerceAtLeast(1)
        }
        c.copy(
            id = idRemap.getValue(c.id),
            trackIndex = normTrackIdx,
            recordStartFrame = (c.recordStartFrame - minRecordStart).coerceAtLeast(0L),
            linkedClipId = c.linkedClipId?.let { idRemap[it] }
        )
    }

    val maxNormV = (normalizedNestedClips.filter { it.trackType == TrackType.VIDEO }.maxOfOrNull { it.trackIndex } ?: 1).coerceAtLeast(1)
    val maxNormA = (normalizedNestedClips.filter { it.trackType == TrackType.AUDIO }.maxOfOrNull { it.trackIndex } ?: 1).coerceAtLeast(1)
    val maxNormS = normalizedNestedClips.filter { it.trackType == TrackType.SUBTITLE }.maxOfOrNull { it.trackIndex } ?: 0
    val nestedTracks = buildList {
        for (v in 1..maxNormV) add(TimelineTrack(id = "v$v", type = TrackType.VIDEO, index = v, name = "Video $v"))
        for (a in 1..maxNormA) add(TimelineTrack(id = "a$a", type = TrackType.AUDIO, index = a, name = "Audio $a"))
        for (s in 1..maxNormS) add(TimelineTrack(id = "st$s", type = TrackType.SUBTITLE, index = s, name = "Subtitle $s"))
    }

    val safeStartTc = startTimecode.trim().ifBlank { "01:00:00:00" }
    val nestedTimeline = TimelineModel(
        id = nestedTlId,
        name = compoundName,
        startTimecode = safeStartTc,
        useCustomSettings = parentTimeline.useCustomSettings,
        customWidth = parentTimeline.customWidth,
        customHeight = parentTimeline.customHeight,
        customFps = parentTimeline.customFps,
        tracks = nestedTracks,
        clips = normalizedNestedClips,
        subtitleTrackStyle = parentTimeline.subtitleTrackStyle
    )

    val hasVideo = clipsToNest.any { it.trackType == TrackType.VIDEO || it.trackType == TrackType.SUBTITLE }
    val hasAudio = clipsToNest.any { it.trackType == TrackType.AUDIO }
    val mpId = nextClipId("mp_comp")
    val fps = if (parentTimeline.useCustomSettings) parentTimeline.customFps else project.settings.timelineFrameRate
    val compoundMedia = MediaPoolItem(
        id = mpId,
        binId = binId.ifBlank { "master" },
        name = compoundName,
        type = MediaItemType.COMPOUND_CLIP,
        width = if (parentTimeline.useCustomSettings) parentTimeline.customWidth else project.settings.timelineResolutionWidth,
        height = if (parentTimeline.useCustomSettings) parentTimeline.customHeight else project.settings.timelineResolutionHeight,
        fps = fps,
        durationFrames = compoundDuration,
        startTc = safeStartTc,
        audioChannels = if (hasAudio) 2 else 0,
        videoCodec = "Compound Clip",
        linkedTimelineId = nestedTlId
    )

    val targetVTrack = minVTrack
    val targetATrack = minATrack
    val vClipId = if (hasVideo) nextClipId("tl_v_comp") else null
    val aClipId = if (hasAudio) nextClipId("tl_a_comp") else null

    val replacementClips = buildList {
        if (vClipId != null) {
            add(
                TimelineClip(
                    id = vClipId,
                    mediaPoolItemId = mpId,
                    name = compoundName,
                    trackType = TrackType.VIDEO,
                    trackIndex = targetVTrack,
                    recordStartFrame = minRecordStart,
                    durationFrames = compoundDuration,
                    sourceStartFrame = 0L,
                    sourceMaxFrames = compoundDuration,
                    linkedClipId = aClipId
                )
            )
        }
        if (aClipId != null) {
            add(
                TimelineClip(
                    id = aClipId,
                    mediaPoolItemId = mpId,
                    name = compoundName,
                    trackType = TrackType.AUDIO,
                    trackIndex = targetATrack,
                    recordStartFrame = minRecordStart,
                    durationFrames = compoundDuration,
                    sourceStartFrame = 0L,
                    sourceMaxFrames = compoundDuration,
                    linkedClipId = vClipId
                )
            )
        }
    }

    val updatedParent = parentTimeline.copy(
        clips = parentTimeline.clips.filterNot { it.id in expandedIds } + replacementClips
    )
    return project.copy(
        mediaPool = project.mediaPool + compoundMedia,
        timelines = project.timelines.map { if (it.id == parentTimeline.id) updatedParent else it } + nestedTimeline
    )
}

/**
 * Decomposes a Compound Clip or nested Timeline clip in place back into its constituent clips
 * on [timelineId] relative to the wrapper clip's track (`Decompose in Place`),
 * so decomposing a `V2` Compound Clip unpacks onto `V2, V3...` without wiping `V1` underneath!
 *
 * 日本語: 複合クリップまたはネストタイムラインクリップをその場で展開し、内部の構成クリップ群を親タイムラインの各トラックへ復元配置します。
 */
internal fun TimelineEditEngine.decomposeCompoundClipImpl(
    project: ResolveProject,
    timelineId: String,
    compoundClipId: String
): ResolveProject {
    val parentTimeline = project.timelines.firstOrNull { it.id == timelineId } ?: return project
    val compClip = parentTimeline.clips.firstOrNull { it.id == compoundClipId } ?: return project
    val partnerClip = compClip.linkedClipId?.let { lid -> parentTimeline.clips.firstOrNull { it.id == lid } }
    val mediaItem = compClip.mediaPoolItemId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } } ?: return project
    val childTimelineId = mediaItem.linkedTimelineId ?: return project
    val childTimeline = project.timelines.firstOrNull { it.id == childTimelineId } ?: return project

    val videoWrapper = when {
        compClip.trackType == TrackType.VIDEO -> compClip
        partnerClip?.trackType == TrackType.VIDEO -> partnerClip
        else -> null
    }
    val audioWrapper = when {
        compClip.trackType == TrackType.AUDIO -> compClip
        partnerClip?.trackType == TrackType.AUDIO -> partnerClip
        else -> null
    }
    val baseVideoTrack = (videoWrapper?.trackIndex ?: 1).coerceAtLeast(1)
    val baseAudioTrack = (audioWrapper?.trackIndex ?: 1).coerceAtLeast(1)
    val minNestedV = (childTimeline.clips.filter { it.trackType == TrackType.VIDEO }.minOfOrNull { it.trackIndex } ?: 1).coerceAtLeast(1)
    val minNestedA = (childTimeline.clips.filter { it.trackType == TrackType.AUDIO }.minOfOrNull { it.trackIndex } ?: 1).coerceAtLeast(1)

    val removeIds = setOfNotNull(compClip.id, compClip.linkedClipId)
    val compSpeedScale = ((compClip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f) / 100.0).coerceAtLeast(0.01)
    val effectiveCompSrcStart = compClip.sourceStartFrame
    val winStart = compClip.recordStartFrame
    val winEnd = compClip.recordEndFrame

    val idRemap = childTimeline.clips.associate { it.id to nextClipId("${it.id}_dec") }
    val expandedClips = ArrayList<TimelineClip>()
    var workingTimeline = parentTimeline.copy(clips = parentTimeline.clips.filterNot { it.id in removeIds })

    for (nested in childTimeline.clips) {
        val relStartInComp = ((nested.recordStartFrame - effectiveCompSrcStart).toDouble() / compSpeedScale).roundToLong()
        val scaledNestedDur = (nested.durationFrames.toDouble() / compSpeedScale).roundToLong().coerceAtLeast(1L)
        val mappedStart = winStart + relStartInComp
        val mappedEnd = mappedStart + scaledNestedDur
        val clampedStart = maxOf(mappedStart, winStart)
        val clampedEnd = minOf(mappedEnd, winEnd)
        val clampedDur = clampedEnd - clampedStart
        if (clampedDur <= 0L) continue

        val trimHead = clampedStart - mappedStart
        val nestedSpeedScale = ((nested.properties.speedPercent.takeIf { it.isFinite() } ?: 100f) / 100.0).coerceAtLeast(0.01)
        val effectiveNestedSpeed = (nestedSpeedScale * compSpeedScale)
        val adjSrcStart = (nested.sourceStartFrame + (trimHead * effectiveNestedSpeed).roundToLong()).coerceAtLeast(0L)

        val dstTrackIdx = when (nested.trackType) {
            TrackType.VIDEO -> (baseVideoTrack + (nested.trackIndex - minNestedV)).coerceAtLeast(1)
            TrackType.AUDIO -> (baseAudioTrack + (nested.trackIndex - minNestedA)).coerceAtLeast(1)
            TrackType.SUBTITLE -> nested.trackIndex.coerceAtLeast(1)
        }

        workingTimeline = ensureTrackExists(workingTimeline, nested.trackType, dstTrackIdx)
        expandedClips.add(
            nested.copy(
                id = idRemap[nested.id] ?: nextClipId("dec"),
                trackIndex = dstTrackIdx,
                recordStartFrame = clampedStart,
                durationFrames = clampedDur,
                sourceStartFrame = adjSrcStart,
                properties = if (abs(compSpeedScale - 1.0) > 1e-4) {
                    nested.properties.copy(speedPercent = (effectiveNestedSpeed * 100.0).toFloat())
                } else {
                    nested.properties
                },
                linkedClipId = nested.linkedClipId?.let { idRemap[it] }
            )
        )
    }

    if (expandedClips.isNotEmpty()) {
        val clearRanges = expandedClips.map { ec ->
            Triple(ec.trackType, ec.trackIndex, ec.recordStartFrame to ec.recordEndFrame)
        }
        workingTimeline = workingTimeline.copy(
            clips = clearRangesPreservingLinks(workingTimeline.clips, clearRanges) + expandedClips
        )
    }

    return project.copy(
        timelines = project.timelines.map { if (it.id == parentTimeline.id) workingTimeline else it }
    )
}

/**
 * Switches or live-cuts a Multicam clip to [newAngleIndex] (`0`-based angle index for `Angles 1..16`).
 * Ignores out-of-range angle indices (`>= maxAngleCount`) cleanly.
 *
 * 日本語: マルチカムクリップの表示/音声アングルを指定インデックス (`0`始まり) へ切り替え、または再生ヘッド位置でライブカット分割します。
 */
internal fun TimelineEditEngine.cutOrSwitchMulticamAngleImpl(
    timeline: TimelineModel,
    clipId: String,
    newAngleIndex: Int,
    atFrame: Long?,
    cutAtPlayhead: Boolean,
    switchVideo: Boolean,
    switchAudio: Boolean,
    maxAngleCount: Int
): TimelineModel {
    if (!switchVideo && !switchAudio) return timeline
    if (newAngleIndex < 0 || newAngleIndex >= maxAngleCount) return timeline
    val safeAngle = newAngleIndex.coerceAtLeast(0)
    val target = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val partner = target.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid } }
    val videoClip = when {
        target.trackType == TrackType.VIDEO -> target
        partner?.trackType == TrackType.VIDEO -> partner
        else -> null
    }
    val audioClip = when {
        target.trackType == TrackType.AUDIO -> target
        partner?.trackType == TrackType.AUDIO -> partner
        else -> null
    }
    val splitFrame = atFrame ?: timeline.playheadFrame

    val spansSplitVideo = videoClip != null && splitFrame > videoClip.recordStartFrame && splitFrame < videoClip.recordEndFrame
    val spansSplitAudio = audioClip != null && splitFrame > audioClip.recordStartFrame && splitFrame < audioClip.recordEndFrame

    if (cutAtPlayhead && ((switchVideo && spansSplitVideo) || (switchAudio && (spansSplitAudio || (audioClip == null && spansSplitVideo))))) {
        val splitTargets = buildSet {
            if (switchVideo && videoClip != null) add(videoClip.id)
            if (switchAudio) {
                if (audioClip != null) add(audioClip.id)
                else if (videoClip != null) add(videoClip.id)
            }
        }
        // Pass expandLinked = false so VIDEO_ONLY never splits A1 master boom audio (and AUDIO_ONLY never splits V1)!
        val splitTl = bladeSplitAtFrame(timeline, splitFrame, splitTargets, expandLinked = false)
        return splitTl.copy(
            clips = splitTl.clips.map { c ->
                val isRightHalfVideo = switchVideo &&
                    videoClip != null &&
                    c.trackType == videoClip.trackType &&
                    c.trackIndex == videoClip.trackIndex &&
                    c.recordStartFrame == splitFrame &&
                    c.mediaPoolItemId == videoClip.mediaPoolItemId
                val isRightHalfAudio = switchAudio &&
                    audioClip != null &&
                    c.trackType == audioClip.trackType &&
                    c.trackIndex == audioClip.trackIndex &&
                    c.recordStartFrame == splitFrame &&
                    c.mediaPoolItemId == audioClip.mediaPoolItemId
                val isEmbeddedSingleTrackAudio = switchAudio &&
                    audioClip == null &&
                    videoClip != null &&
                    c.trackType == videoClip.trackType &&
                    c.trackIndex == videoClip.trackIndex &&
                    c.recordStartFrame == splitFrame &&
                    c.mediaPoolItemId == videoClip.mediaPoolItemId
                when {
                    isRightHalfVideo && (switchAudio && (audioClip != null || isEmbeddedSingleTrackAudio)) ->
                        c.copy(activeMulticamVideoAngle = safeAngle, activeMulticamAudioAngle = safeAngle)
                    isRightHalfVideo ->
                        c.copy(activeMulticamVideoAngle = safeAngle)
                    isRightHalfAudio ->
                        c.copy(activeMulticamAudioAngle = safeAngle)
                    isEmbeddedSingleTrackAudio ->
                        c.copy(activeMulticamAudioAngle = safeAngle)
                    else -> c
                }
            }
        )
    }

    return timeline.copy(
        clips = timeline.clips.map { c ->
            when {
                videoClip != null && c.id == videoClip.id -> c.copy(
                    activeMulticamVideoAngle = if (switchVideo) safeAngle else c.activeMulticamVideoAngle,
                    activeMulticamAudioAngle = if (switchAudio && (switchVideo || audioClip == null)) safeAngle else c.activeMulticamAudioAngle
                )
                audioClip != null && c.id == audioClip.id && switchAudio -> c.copy(
                    activeMulticamAudioAngle = safeAngle
                )
                else -> c
            }
        }
    )
}

/**
 * Extends or trims the nearest edge of [selectedClipIds] directly to `timeline.playheadFrame` (`E` shortcut).
 *
 * 日本語: 選択クリップの最も近い端点を再生ヘッド位置まで延長またはトリムします (`E` ショートカット)。
 */
internal fun TimelineEditEngine.extendEditToPlayheadImpl(
    timeline: TimelineModel,
    selectedClipIds: Set<String>,
    trimLinked: Boolean
): TimelineModel {
    val ph = timeline.playheadFrame.coerceAtLeast(0L)
    val candidate = timeline.clips.firstOrNull { it.id in selectedClipIds && it.trackType == TrackType.VIDEO }
        ?: timeline.clips.firstOrNull { it.id in selectedClipIds }
        ?: timeline.clips
            .filter { it.trackType == TrackType.VIDEO }
            .minByOrNull { minOf(abs(it.recordStartFrame - ph), abs(it.recordEndFrame - ph)) }
        ?: return timeline

    val distStart = abs(ph - candidate.recordStartFrame)
    val distEnd = abs(ph - candidate.recordEndFrame)
    return if (distStart < distEnd) {
        val delta = ph - candidate.recordStartFrame
        trimClip(timeline, candidate.id, TrimOperation.RESIZE_START, delta, trimLinked = trimLinked)
    } else {
        val delta = ph - candidate.recordEndFrame
        trimClip(timeline, candidate.id, TrimOperation.RESIZE_END, delta, trimLinked = trimLinked)
    }
}

/**
 * Nudges [selectedClipIds] horizontally by [deltaFrames] (`,` / `.` 1f or `Shift+,` / `Shift+.` 5f),
 * expanding linked clips when [nudgeLinked] is enabled, clamping group delta against frame `0`,
 * and clearing overlapped stationary clip ranges cleanly!
 *
 * 日本語: 選択クリップ群(およびリンク有効時はペアクリップ)を水平方向へ [deltaFrames] フレームだけナッジ移動します。
 */
internal fun TimelineEditEngine.nudgeSelectedClipsImpl(
    timeline: TimelineModel,
    selectedClipIds: Set<String>,
    deltaFrames: Long,
    nudgeLinked: Boolean
): TimelineModel {
    if (deltaFrames == 0L || selectedClipIds.isEmpty()) return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    val expandedIds = expandWithLinkedIfEnabled(timeline, selectedClipIds, nudgeLinked)
    // If nudgeLinked is enabled and any selected clip has a locked linked partner, block to preserve sync
    if (nudgeLinked) {
        for (c in timeline.clips) {
            if (c.id !in selectedClipIds) continue
            val partner = c.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid } } ?: continue
            if (partner.positionLocked || trackMap[partner.trackType to partner.trackIndex]?.isLocked == true) {
                return timeline
            }
        }
    }
    val movable = timeline.clips.filter { c ->
        c.id in expandedIds && !c.positionLocked && trackMap[c.trackType to c.trackIndex]?.isLocked != true
    }
    if (movable.isEmpty()) return timeline

    val minCurrentStart = movable.minOf { it.recordStartFrame }
    val clampedDelta = if (minCurrentStart + deltaFrames < 0L) -minCurrentStart else deltaFrames
    if (clampedDelta == 0L) return timeline

    val movableIdSet = movable.map { it.id }.toSet()
    val movedClips = movable.map { c ->
        c.copy(recordStartFrame = (c.recordStartFrame + clampedDelta).coerceAtLeast(0L))
    }
    val stationary = timeline.clips.filterNot { it.id in movableIdSet }
    val clearRanges = movedClips.map { m ->
        Triple(m.trackType, m.trackIndex, m.recordStartFrame to m.recordEndFrame)
    }
    val clearedStationary = clearRangesPreservingLinks(stationary, clearRanges)
    return timeline.copy(clips = clearedStationary + movedClips)
}

internal fun TimelineEditEngine.nudgeClipsImpl(
    timeline: TimelineModel,
    clipIds: Set<String>,
    deltaFrames: Long,
    expandLinked: Boolean
): TimelineModel = nudgeSelectedClips(
    timeline = timeline,
    selectedClipIds = clipIds,
    deltaFrames = deltaFrames,
    nudgeLinked = expandLinked
)

/**
 * Convenience single-clip wrapper around [flattenMulticamClips] converting one Multicam segment into its
 * active camera angle media clip.
 *
 * 日本語: 単一のマルチカムクリップを選択中アングルの元カメラメディアクリップへフラット化します。
 */
internal fun TimelineEditEngine.flattenMulticamClipImpl(
    timeline: TimelineModel,
    mediaPool: List<MediaPoolItem>,
    clipId: String,
    projectTimelines: List<TimelineModel>
): TimelineModel = flattenMulticamClips(
    timeline = timeline,
    mediaPool = mediaPool,
    clipIds = setOf(clipId),
    projectTimelines = projectTimelines
)

/**
 * Flattens all selected `MULTICAM_CLIP` timeline segments (+ linked multicam partners) back into
 * native camera clips with exact synced `sourceStartFrame` (including manual slip/nudge offsets from
 * `Open in Timeline`) and transfers any camera-level Color grade from the nested angle clip.
 *
 * 日本語: 選択されたすべてのマルチカムクリップ区間(およびリンクペア)を、同期済みのソース範囲・グレードを引き継いだ元カメラクリップへフラット化します。
 */
internal fun TimelineEditEngine.flattenMulticamClipsImpl(
    timeline: TimelineModel,
    mediaPool: List<MediaPoolItem>,
    clipIds: Set<String>,
    projectTimelines: List<TimelineModel>
): TimelineModel {
    if (clipIds.isEmpty()) return timeline
    val poolById = mediaPool.associateBy { it.id }
    val timelinesById = projectTimelines.associateBy { it.id }
    val clipById = timeline.clips.associateBy { it.id }

    val targetIds = LinkedHashSet<String>()
    for (cid in clipIds) {
        val clip = clipById[cid] ?: continue
        val mcMedia = clip.mediaPoolItemId?.let { poolById[it] } ?: continue
        if (mcMedia.type != MediaItemType.MULTICAM_CLIP) continue
        targetIds.add(clip.id)
        clip.linkedClipId?.let { lid ->
            val partner = clipById[lid]
            if (partner != null && partner.mediaPoolItemId == mcMedia.id) {
                targetIds.add(partner.id)
            }
        }
    }
    if (targetIds.isEmpty()) return timeline

    val updatedClips = timeline.clips.map { c ->
        if (c.id !in targetIds) {
            c
        } else {
            val mcMedia = c.mediaPoolItemId?.let { poolById[it] } ?: return@map c
            if (mcMedia.type != MediaItemType.MULTICAM_CLIP) return@map c

            val angleIdx = (if (c.trackType == TrackType.AUDIO) c.activeMulticamAudioAngle else c.activeMulticamVideoAngle)
                .coerceAtLeast(0)
            val probeMcFrame = c.sourceStartFrame.coerceAtLeast(0L)

            var underlying: MediaPoolItem? = null
            var effectiveOffset = 0L
            var nestedAngleColorGraph: ColorNodeGraph? = null

            val nestedMcTl = mcMedia.linkedTimelineId?.let { timelinesById[it] }
            if (nestedMcTl != null) {
                val targetTrackNum = angleIdx + 1
                val preferredType = if (c.trackType == TrackType.AUDIO) TrackType.AUDIO else TrackType.VIDEO
                val nestedCandidates = nestedMcTl.clips
                    .filter {
                        it.enabled &&
                            it.trackIndex == targetTrackNum &&
                            !it.mediaPoolItemId.isNullOrBlank() &&
                            it.mediaPoolItemId != mcMedia.id &&
                            (it.trackType == TrackType.VIDEO || it.trackType == TrackType.AUDIO)
                    }
                    .sortedWith(
                        compareByDescending<TimelineClip> { it.trackType == preferredType }
                            .thenBy { it.recordStartFrame }
                    )
                val chosenNested = nestedCandidates.firstOrNull { probeMcFrame in it.recordStartFrame until it.recordEndFrame }
                    ?: nestedCandidates.lastOrNull { probeMcFrame >= it.recordStartFrame }
                    ?: nestedCandidates.firstOrNull()
                val nestedMedia = chosenNested?.mediaPoolItemId?.let { poolById[it] }
                if (chosenNested != null && nestedMedia != null) {
                    underlying = nestedMedia
                    effectiveOffset = chosenNested.sourceStartFrame - chosenNested.recordStartFrame
                    val videoNested = if (chosenNested.trackType == TrackType.VIDEO) {
                        chosenNested
                    } else {
                        nestedCandidates.firstOrNull {
                            it.trackType == TrackType.VIDEO && it.mediaPoolItemId == nestedMedia.id
                        }
                    }
                    nestedAngleColorGraph = videoNested?.colorNodeGraph
                }
            }

            if (underlying == null) {
                if (mcMedia.multicamAngles.isEmpty()) return@map c
                val matchingAngles = mcMedia.multicamAngles.filter { it.angleIndex == angleIdx }
                val angle = matchingAngles.firstOrNull { ang ->
                    val m = poolById[ang.mediaItemId]
                    val availDur = ((m?.durationFrames ?: 0L) - ang.syncOffsetFrames).coerceAtLeast(1L)
                    probeMcFrame >= ang.timelineStartOffsetFrames &&
                        probeMcFrame < ang.timelineStartOffsetFrames + availDur
                } ?: matchingAngles.lastOrNull { probeMcFrame >= it.timelineStartOffsetFrames }
                    ?: matchingAngles.firstOrNull()
                    ?: mcMedia.multicamAngles.getOrNull(angleIdx)
                    ?: mcMedia.multicamAngles.first()
                underlying = poolById[angle.mediaItemId] ?: return@map c
                effectiveOffset = angle.syncOffsetFrames - angle.timelineStartOffsetFrames
            }

            val resolvedUnderlying = underlying
            val newSrcStart = (c.sourceStartFrame + effectiveOffset).coerceAtLeast(0L)
            val newSrcMax = maxOf(resolvedUnderlying.durationFrames.coerceAtLeast(1L), newSrcStart + c.durationFrames)
            val nextColorGraph = if (c.trackType == TrackType.VIDEO &&
                nestedAngleColorGraph != null &&
                nestedAngleColorGraph.nodes.any { it.enabled && !ColorGradingEngine.isNodeIdentity(it) } &&
                c.colorNodeGraph.nodes.all { !it.enabled || ColorGradingEngine.isNodeIdentity(it) }
            ) {
                nestedAngleColorGraph
            } else {
                c.colorNodeGraph
            }

            c.copy(
                mediaPoolItemId = resolvedUnderlying.id,
                name = resolvedUnderlying.name,
                sourceStartFrame = newSrcStart,
                sourceMaxFrames = newSrcMax,
                colorNodeGraph = nextColorGraph
            )
        }
    }

    return timeline.copy(clips = updatedClips)
}
