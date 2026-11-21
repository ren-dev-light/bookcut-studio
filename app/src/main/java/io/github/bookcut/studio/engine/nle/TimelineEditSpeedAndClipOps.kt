/**
 * Piecewise variable speed ramps (`SpeedPoint` curve extraction, segment retiming, smooth ramps),
 * Freeze Frame insertion, Cut/Edit clip duplication, ripple reordering, adjacent clip swapping,
 * selective Paste Attributes, and Audio time-range deletion.
 *
 * Speed Curve & Retime Mathematics:
 * - Partitions `clip.properties.speedPoints` into contiguous timeline segments `[b_i, b_{i+1}]`,
 *   computing each segment's exact source frame span `srcSpan_i = len_i * (speed_i / 100)` so retiming or
 *   moving a single speed point preserves upstream/downstream source frame anchors without drift.
 * - Freeze Frames (`speedPercent = 0f` or zero-slope hold segments) pin a single source frame over a
 *   configurable timeline duration while shifting downstream timeline content and markers cleanly.
 *
 * 日本語概要 (可変スピードランプ・フリーズフレーム・クリップ並び替え・属性ペースト):
 * - 可変スピードポイント (`SpeedPoint`) による区分的線形/スムーズ速度カーブの抽出・区間別リタイム・ポイント追加/移動/削除を
 *   ソースフレーム消費量 (`srcSpan = 区間長 * 速度倍率`) の厳密な保存則に基づいて計算します。
 * - 指定フレームを静止保持するフリーズフレーム挿入、クリップ複製、カットタイムライン上のリップル並び替え、
 *   隣接クリップとのスワップ入替、選択項目の属性ペースト (`applyPasteAttributes`)、およびオーディオ範囲削除を提供します。
 */
package io.github.bookcut.studio.engine.nle

import io.github.bookcut.studio.core.model.ColorKeyframeSnapshot
import io.github.bookcut.studio.core.model.FairlightTimeRange
import io.github.bookcut.studio.core.model.KeyframePoint
import io.github.bookcut.studio.core.model.PasteAttributesSelection
import io.github.bookcut.studio.core.model.SpeedPoint
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import kotlin.math.abs
import kotlin.math.roundToLong

internal data class ExtractedSpeedSegments(
    val interiorPoints: List<SpeedPoint>,
    val boundaries: List<Long>,
    val speeds: List<Float>,
    val smoothFlags: List<Boolean>,
    val srcSpans: List<Double>,
    val origLens: List<Double>
)

internal fun TimelineEditEngine.extractSpeedSegments(clip: TimelineClip): ExtractedSpeedSegments {
    val interiorPts = clip.speedPoints
        .filter { it.timelineOffsetFrames > 0L }
        .sortedBy { it.timelineOffsetFrames }
    val k = interiorPts.size
    val boundaries = ArrayList<Long>(k + 2)
    boundaries.add(0L)
    var prevB = 0L
    for (pt in interiorPts) {
        val clamped = pt.timelineOffsetFrames.coerceIn(prevB, clip.durationFrames.coerceAtLeast(prevB))
        boundaries.add(clamped)
        prevB = clamped
    }
    boundaries.add(clip.durationFrames.coerceAtLeast(prevB))

    val speeds = ArrayList<Float>(k + 1)
    speeds.add((clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(0f, 10000f))
    for (pt in interiorPts) {
        speeds.add((pt.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(0f, 10000f))
    }

    val smoothFlags = interiorPts.map { it.smoothRamp }
    val srcSpans = ArrayList<Double>(k + 1)
    val origLens = ArrayList<Double>(k + 1)
    for (i in 0..k) {
        val s0 = clip.integrateSpeedOffsetFrames(boundaries[i].toDouble())
        val s1 = clip.integrateSpeedOffsetFrames(boundaries[i + 1].toDouble())
        srcSpans.add((s1 - s0).coerceAtLeast(0.0))
        origLens.add((boundaries[i + 1] - boundaries[i]).coerceAtLeast(1L).toDouble())
    }
    return ExtractedSpeedSegments(
        interiorPoints = interiorPts,
        boundaries = boundaries,
        speeds = speeds,
        smoothFlags = smoothFlags,
        srcSpans = srcSpans,
        origLens = origLens
    )
}

internal fun TimelineEditEngine.reconstructSpeedPointsAndDuration(
    speeds: List<Float>,
    smoothFlags: List<Boolean>,
    srcSpans: List<Double>,
    origLens: List<Double>
): Pair<List<SpeedPoint>, Long> {
    val k = smoothFlags.size
    var cumTl = 0.0
    var prevOff = 0L
    val builtPts = ArrayList<SpeedPoint>(k)
    for (i in 0..k) {
        val curV = speeds[i]
        val effFactor = if (i < k && smoothFlags[i]) {
            0.5 * (curV.toDouble() + speeds[i + 1].toDouble()) / 100.0
        } else {
            curV.toDouble() / 100.0
        }
        val segLen = when {
            curV <= 0.001f -> origLens[i].coerceAtLeast(1.0)
            srcSpans[i] <= 1e-6 -> (origLens[i] / effFactor.coerceAtLeast(0.001)).coerceAtLeast(1.0)
            else -> (srcSpans[i] / effFactor.coerceAtLeast(0.001)).coerceAtLeast(1.0)
        }
        cumTl += segLen
        if (i < k) {
            val off = cumTl.roundToLong().coerceAtLeast(prevOff + 1L)
            prevOff = off
            builtPts.add(
                SpeedPoint(
                    timelineOffsetFrames = off,
                    speedPercent = speeds[i + 1],
                    smoothRamp = smoothFlags[i]
                )
            )
        }
    }
    val totalDur = cumTl.roundToLong().coerceAtLeast(prevOff + 1L)
    return builtPts to totalDur
}

internal fun TimelineEditEngine.applyRetimedClipAndPartnerToTimeline(
    timeline: TimelineModel,
    target: TimelineClip,
    newBaseSpeed: Float,
    newSpeedPoints: List<SpeedPoint>,
    newDuration: Long,
    showRetimeControls: Boolean,
    rippleTimeline: Boolean,
    retimeLinked: Boolean
): TimelineModel {
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    val safeDur = newDuration.coerceAtLeast((newSpeedPoints.lastOrNull()?.timelineOffsetFrames ?: 0L) + 1L)
    val deltaDur = safeDur - target.durationFrames
    val durationRatio = safeDur.toDouble() / target.durationFrames.coerceAtLeast(1L).toDouble()

    val linkedOrig = if (retimeLinked && target.linkedClipId != null) {
        timeline.clips.firstOrNull { it.id == target.linkedClipId }?.takeIf { partner ->
            !partner.positionLocked && trackMap[partner.trackType to partner.trackIndex]?.isLocked != true
        }
    } else null
    val linkedId = linkedOrig?.id

    var updatedClips = timeline.clips.map { c ->
        when (c.id) {
            target.id -> c.copy(
                durationFrames = safeDur,
                speedPoints = newSpeedPoints,
                properties = c.properties.copy(speedPercent = newBaseSpeed),
                showRetimeControls = showRetimeControls
            )
            linkedId -> {
                val minLinkedDur = (newSpeedPoints.lastOrNull()?.timelineOffsetFrames ?: 0L) + 1L
                val nextLinkedDur = if (c.durationFrames == target.durationFrames) {
                    safeDur
                } else {
                    (c.durationFrames * durationRatio).roundToLong().coerceAtLeast(minLinkedDur)
                }
                c.copy(
                    durationFrames = nextLinkedDur,
                    speedPoints = newSpeedPoints,
                    properties = c.properties.copy(speedPercent = newBaseSpeed)
                )
            }
            else -> c
        }
    }

    if (!rippleTimeline && deltaDur > 0L) {
        val newEnd = target.recordStartFrame + safeDur
        val movingIds = setOfNotNull(target.id, linkedId)
        val stationary = updatedClips.filterNot { it.id in movingIds }
        val linkedUpdated = linkedId?.let { id -> updatedClips.firstOrNull { it.id == id } }
        val clearRanges = buildList {
            add(Triple(target.trackType, target.trackIndex, target.recordEndFrame to newEnd))
            if (linkedOrig != null && linkedUpdated != null && linkedUpdated.recordEndFrame > linkedOrig.recordEndFrame) {
                add(Triple(linkedUpdated.trackType, linkedUpdated.trackIndex, linkedOrig.recordEndFrame to linkedUpdated.recordEndFrame))
            }
        }
        val cleared = clearRangesPreservingLinks(stationary, clearRanges)
        updatedClips = cleared + updatedClips.filter { it.id in movingIds }
    } else if (rippleTimeline && deltaDur != 0L) {
        val linkedUpdated = linkedId?.let { id -> updatedClips.firstOrNull { it.id == id } }
        val editedPivots = buildMap {
            put(target.trackType to target.trackIndex, target.recordEndFrame to (target.recordStartFrame + safeDur))
            if (linkedOrig != null && linkedUpdated != null) {
                put(linkedOrig.trackType to linkedOrig.trackIndex, linkedOrig.recordEndFrame to linkedUpdated.recordEndFrame)
            }
        }
        updatedClips = shiftDownstreamClipsForMultiTrim(
            clips = updatedClips,
            trackMap = trackMap,
            editedClipIds = setOfNotNull(target.id, linkedId),
            editedPivotsByTrack = editedPivots,
            defaultPivotFrame = target.recordEndFrame,
            shiftFrames = deltaDur
        )
    }

    return timeline.copy(clips = updatedClips)
}

internal fun TimelineEditEngine.activeSpeedSegmentIndexAtFrameImpl(
    clip: TimelineClip,
    timelineFrame: Long
): Int {
    val interiorPts = clip.speedPoints
        .filter { it.timelineOffsetFrames > 0L }
        .sortedBy { it.timelineOffsetFrames }
    if (interiorPts.isEmpty()) return 0
    val localOffset = (timelineFrame - clip.recordStartFrame).coerceIn(0L, clip.durationFrames)
    return interiorPts.count { it.timelineOffsetFrames <= localOffset }.coerceIn(0, interiorPts.size)
}

internal fun TimelineEditEngine.activeSegmentSpeedAtFrameImpl(
    clip: TimelineClip,
    timelineFrame: Long
): Float {
    val baseSpeed = clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
    val interiorPts = clip.speedPoints
        .filter { it.timelineOffsetFrames > 0L }
        .sortedBy { it.timelineOffsetFrames }
    if (interiorPts.isEmpty()) return baseSpeed
    val segIdx = activeSpeedSegmentIndexAtFrame(clip, timelineFrame)
    return if (segIdx <= 0) {
        baseSpeed
    } else {
        interiorPts[segIdx - 1].speedPercent.takeIf { it.isFinite() } ?: baseSpeed
    }
}

/**
 * Retimes variable-speed segment [segmentIndex] inside [clipId] to [newSegmentSpeedPercent], preserving the
 * segment's consumed source span while shifting subsequent speed points and optionally rippling the timeline.
 *
 * 日本語: クリップ内の指定スピード区間 ([segmentIndex]) の速度を変更し、該当区間のソースフレーム消費量を維持したまま後続スピードポイントを再計算します。
 */
internal fun TimelineEditEngine.retimeSpeedSegmentImpl(
    timeline: TimelineModel,
    clipId: String,
    segmentIndex: Int,
    newSpeedPercent: Float,
    rippleTimeline: Boolean,
    retimeLinked: Boolean
): TimelineModel {
    val target = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[target.trackType to target.trackIndex]?.isLocked == true) return timeline

    val extracted = extractSpeedSegments(target)
    if (extracted.interiorPoints.isEmpty()) {
        if (segmentIndex != 0) return timeline
        return retimeClip(
            timeline = timeline,
            clipId = clipId,
            newSpeedPercent = newSpeedPercent,
            rippleTimeline = rippleTimeline,
            retimeLinked = retimeLinked
        )
    }
    if (segmentIndex !in extracted.speeds.indices) return timeline

    val rawSpeed = newSpeedPercent.takeIf { it.isFinite() } ?: 100f
    val clampedSpeed = if (rawSpeed <= 0.001f) 0f else rawSpeed.coerceIn(0.1f, 10000f)
    val nextSpeeds = extracted.speeds.toMutableList().apply {
        this[segmentIndex] = clampedSpeed
    }
    val (nextPts, newDur) = reconstructSpeedPointsAndDuration(
        speeds = nextSpeeds,
        smoothFlags = extracted.smoothFlags,
        srcSpans = extracted.srcSpans,
        origLens = extracted.origLens
    )
    return applyRetimedClipAndPartnerToTimeline(
        timeline = timeline,
        target = target,
        newBaseSpeed = nextSpeeds[0],
        newSpeedPoints = nextPts,
        newDuration = newDur,
        showRetimeControls = true,
        rippleTimeline = rippleTimeline,
        retimeLinked = retimeLinked
    )
}

internal fun TimelineEditEngine.removeSpeedPointImpl(
    timeline: TimelineModel,
    clipId: String,
    speedPointIndex: Int,
    rippleTimeline: Boolean,
    retimeLinked: Boolean
): TimelineModel {
    val target = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[target.trackType to target.trackIndex]?.isLocked == true) return timeline

    val sortedAll = target.speedPoints.sortedBy { it.timelineOffsetFrames }
    if (speedPointIndex !in sortedAll.indices) return timeline
    if (sortedAll.size == 1 && sortedAll[0].timelineOffsetFrames <= 0L && target.properties.speedPercent <= 0.001f) {
        return retimeClip(timeline, clipId, 100f, rippleTimeline = rippleTimeline, retimeLinked = retimeLinked)
    }

    val extracted = extractSpeedSegments(target)
    if (speedPointIndex !in extracted.interiorPoints.indices) return timeline

    val idx = speedPointIndex
    val mergedSpeeds = extracted.speeds.filterIndexed { sIdx, _ -> sIdx != idx + 1 }
    val mergedSmooth = extracted.smoothFlags.filterIndexed { pIdx, _ -> pIdx != idx }
    val mergedSrcSpans = ArrayList<Double>(extracted.srcSpans.size - 1)
    val mergedOrigLens = ArrayList<Double>(extracted.origLens.size - 1)
    for (sIdx in extracted.srcSpans.indices) {
        when (sIdx) {
            idx -> {
                mergedSrcSpans.add(extracted.srcSpans[idx] + extracted.srcSpans[idx + 1])
                mergedOrigLens.add(extracted.origLens[idx] + extracted.origLens[idx + 1])
            }
            idx + 1 -> Unit
            else -> {
                mergedSrcSpans.add(extracted.srcSpans[sIdx])
                mergedOrigLens.add(extracted.origLens[sIdx])
            }
        }
    }

    val (nextPts, newDur) = reconstructSpeedPointsAndDuration(
        speeds = mergedSpeeds,
        smoothFlags = mergedSmooth,
        srcSpans = mergedSrcSpans,
        origLens = mergedOrigLens
    )
    return applyRetimedClipAndPartnerToTimeline(
        timeline = timeline,
        target = target,
        newBaseSpeed = mergedSpeeds[0],
        newSpeedPoints = nextPts,
        newDuration = newDur,
        showRetimeControls = target.showRetimeControls || nextPts.isNotEmpty(),
        rippleTimeline = rippleTimeline,
        retimeLinked = retimeLinked
    )
}

internal fun TimelineEditEngine.moveSpeedPointImpl(
    timeline: TimelineModel,
    clipId: String,
    speedPointIndex: Int,
    newTimelineOffsetFrames: Long,
    adjustSegmentSpeed: Boolean,
    retimeLinked: Boolean
): TimelineModel {
    val target = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[target.trackType to target.trackIndex]?.isLocked == true) return timeline

    val sortedPts = target.speedPoints.sortedBy { it.timelineOffsetFrames }
    if (speedPointIndex !in sortedPts.indices) return timeline

    val prevOff = if (speedPointIndex > 0) sortedPts[speedPointIndex - 1].timelineOffsetFrames else 0L
    if (!adjustSegmentSpeed) {
        val nextOff = if (speedPointIndex + 1 < sortedPts.size) {
            sortedPts[speedPointIndex + 1].timelineOffsetFrames
        } else {
            Long.MAX_VALUE / 4
        }
        val lo = (prevOff + 1L).coerceAtLeast(1L)
        val hi = (nextOff - 1L).coerceAtLeast(lo)
        val clampedOff = newTimelineOffsetFrames.coerceIn(lo, hi)

        val origSrcSpan = target.integrateSpeedOffsetFrames(target.durationFrames.toDouble())
            .coerceAtLeast(1.0)
        val updatedPts = sortedPts.mapIndexed { i, pt ->
            if (i == speedPointIndex) pt.copy(timelineOffsetFrames = clampedOff) else pt
        }
        val tempTarget = target.copy(speedPoints = updatedPts)
        val lastPt = updatedPts.last()
        val srcBeforeLast = tempTarget.integrateSpeedOffsetFrames(lastPt.timelineOffsetFrames.toDouble())
        val remSrc = (origSrcSpan - srcBeforeLast).coerceAtLeast(1.0)
        val tailFactor = ((lastPt.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceAtLeast(0.1f) / 100.0)
        val newDuration = (lastPt.timelineOffsetFrames + (remSrc / tailFactor).roundToLong())
            .coerceAtLeast(lastPt.timelineOffsetFrames + 1L)

        return applyRetimedClipAndPartnerToTimeline(
            timeline = timeline,
            target = target,
            newBaseSpeed = target.properties.speedPercent,
            newSpeedPoints = updatedPts,
            newDuration = newDuration,
            showRetimeControls = true,
            rippleTimeline = false,
            retimeLinked = retimeLinked
        )
    } else {
        val extracted = extractSpeedSegments(target)
        if (speedPointIndex !in extracted.interiorPoints.indices) return timeline
        val idx = speedPointIndex
        val nextBound = if (idx + 1 < extracted.interiorPoints.size) {
            extracted.interiorPoints[idx + 1].timelineOffsetFrames
        } else {
            target.durationFrames
        }
        val lo = (prevOff + 1L).coerceAtLeast(1L)
        val hi = (nextBound - 1L).coerceAtLeast(lo)
        val clampedOff = newTimelineOffsetFrames.coerceIn(lo, hi)

        val lenLeft = (clampedOff - prevOff).coerceAtLeast(1L).toDouble()
        val lenRight = (nextBound - clampedOff).coerceAtLeast(1L).toDouble()
        val newLeftSpeed = ((extracted.srcSpans[idx] / lenLeft) * 100.0).toFloat().coerceIn(0.1f, 10000f)
        val newRightSpeed = ((extracted.srcSpans[idx + 1] / lenRight) * 100.0).toFloat().coerceIn(0.1f, 10000f)

        val nextBaseSpeed = if (idx == 0) newLeftSpeed else extracted.speeds[0]
        val updatedPts = extracted.interiorPoints.mapIndexed { pIdx, pt ->
            when (pIdx) {
                idx - 1 -> pt.copy(speedPercent = newLeftSpeed)
                idx -> pt.copy(timelineOffsetFrames = clampedOff, speedPercent = newRightSpeed)
                else -> pt
            }
        }
        return applyRetimedClipAndPartnerToTimeline(
            timeline = timeline,
            target = target,
            newBaseSpeed = nextBaseSpeed,
            newSpeedPoints = updatedPts,
            newDuration = target.durationFrames,
            showRetimeControls = true,
            rippleTimeline = false,
            retimeLinked = retimeLinked
        )
    }
}

/**
 * Adds or updates a variable-speed ramp [SpeedPoint] at [timelineOffsetFrames] inside [clipId],
 * anchoring existing segments' source spans so editing/inserting an earlier point shifts downstream
 * `SpeedPoint.timelineOffsetFrames` cleanly while preserving total consumed source content span!
 *
 * 日本語: クリップ内の指定タイムラインオフセット位置に可変スピードポイント ([SpeedPoint]) を追加または更新し、既存区間のソースフレーム範囲を保持します。
 */
internal fun TimelineEditEngine.addOrUpdateSpeedPointImpl(
    timeline: TimelineModel,
    clipId: String,
    timelineOffsetFrames: Long,
    speedPercent: Float,
    smoothRamp: Boolean,
    rippleTimeline: Boolean,
    retimeLinked: Boolean
): TimelineModel {
    val target = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[target.trackType to target.trackIndex]?.isLocked == true) return timeline

    val safeOff = timelineOffsetFrames.coerceIn(1L, (target.durationFrames - 1L).coerceAtLeast(1L))
    val safeSpeed = (speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(1f, 10000f)
    val extracted = extractSpeedSegments(target)
    val existingIdx = extracted.interiorPoints.indexOfFirst { abs(it.timelineOffsetFrames - safeOff) <= 1L }

    if (existingIdx >= 0) {
        val nextSpeeds = extracted.speeds.toMutableList().apply {
            this[existingIdx + 1] = safeSpeed
        }
        val nextSmooth = extracted.smoothFlags.toMutableList().apply {
            this[existingIdx] = smoothRamp
        }
        val (nextPts, newDur) = reconstructSpeedPointsAndDuration(
            speeds = nextSpeeds,
            smoothFlags = nextSmooth,
            srcSpans = extracted.srcSpans,
            origLens = extracted.origLens
        )
        return applyRetimedClipAndPartnerToTimeline(
            timeline = timeline,
            target = target,
            newBaseSpeed = nextSpeeds[0],
            newSpeedPoints = nextPts,
            newDuration = newDur,
            showRetimeControls = true,
            rippleTimeline = rippleTimeline,
            retimeLinked = retimeLinked
        )
    }

    // Inserting a new SpeedPoint at safeOff inside segment segIdx:
    // Keep new point anchored at safeOff on the timeline while preserving the split segment's
    // remaining source frames and every downstream segment's exact source span!
    val k = extracted.interiorPoints.size
    var segIdx = 0
    for (i in 0..k) {
        if (safeOff >= extracted.boundaries[i] && safeOff <= extracted.boundaries[i + 1]) {
            segIdx = i
            break
        }
    }
    val segStartOff = extracted.boundaries[segIdx]
    val leftLen = (safeOff - segStartOff).coerceAtLeast(1L).toDouble()
    val leftSpeed = extracted.speeds[segIdx]
    val leftConsumedSrc = if (smoothRamp) {
        leftLen * 0.5 * (leftSpeed.toDouble() + safeSpeed.toDouble()) / 100.0
    } else {
        leftLen * (leftSpeed.toDouble() / 100.0)
    }
    val rightRemSrc = (extracted.srcSpans[segIdx] - leftConsumedSrc).coerceAtLeast(1.0)
    val rightOrigLen = (extracted.boundaries[segIdx + 1] - safeOff).coerceAtLeast(1L).toDouble()

    val newSpeeds = ArrayList<Float>(k + 2).apply {
        for (i in 0..segIdx) add(extracted.speeds[i])
        add(safeSpeed)
        for (i in (segIdx + 1)..k) add(extracted.speeds[i])
    }
    val newSmooth = ArrayList<Boolean>(k + 1).apply {
        for (i in 0 until segIdx) add(extracted.smoothFlags[i])
        add(smoothRamp)
        for (i in segIdx until k) add(extracted.smoothFlags[i])
    }
    val newSrcSpans = ArrayList<Double>(k + 2).apply {
        for (i in 0 until segIdx) add(extracted.srcSpans[i])
        add(leftConsumedSrc.coerceAtLeast(0.0))
        add(rightRemSrc)
        for (i in (segIdx + 1)..k) add(extracted.srcSpans[i])
    }
    val newOrigLens = ArrayList<Double>(k + 2).apply {
        for (i in 0 until segIdx) add(extracted.origLens[i])
        add(leftLen)
        add(rightOrigLen)
        for (i in (segIdx + 1)..k) add(extracted.origLens[i])
    }

    val (nextPts, newDur) = reconstructSpeedPointsAndDuration(
        speeds = newSpeeds,
        smoothFlags = newSmooth,
        srcSpans = newSrcSpans,
        origLens = newOrigLens
    )
    return applyRetimedClipAndPartnerToTimeline(
        timeline = timeline,
        target = target,
        newBaseSpeed = newSpeeds[0],
        newSpeedPoints = nextPts,
        newDuration = newDur,
        showRetimeControls = true,
        rippleTimeline = rippleTimeline,
        retimeLinked = retimeLinked
    )
}

internal fun TimelineEditEngine.shiftTimelineMarkersAndMarksRight(
    timeline: TimelineModel,
    anchorFrame: Long,
    shiftFrames: Long
): TimelineModel {
    if (shiftFrames == 0L) return timeline
    val nextMarkers = if (timeline.markers.isEmpty()) {
        timeline.markers
    } else {
        timeline.markers.map { m ->
            if (m.frameId >= anchorFrame) m.copy(frameId = m.frameId + shiftFrames) else m
        }.sortedBy { it.frameId }
    }
    val nextMarkIn = timeline.markInFrame?.let { if (it >= anchorFrame) it + shiftFrames else it }
    val nextMarkOut = timeline.markOutFrame?.let { if (it >= anchorFrame) it + shiftFrames else it }
    return timeline.copy(
        markers = nextMarkers,
        markInFrame = nextMarkIn,
        markOutFrame = nextMarkOut
    )
}

/**
 * Always inserts a Freeze Frame segment of [freezeDurationFrames] on [clipId] around [timelineFrame]
 * (never overwriting the entire clip to `0%`), resolving linked Video when invoked on an Audio clip,
 * splitting bridging linked/sync-locked clips at boundary `anchorFrame`, and shifting downstream clips,
 * markers, and In/Out marks right by `safeFreezeDur`!
 *
 * 日本語: 指定フレーム周辺のソース静止画を保持するフリーズフレーム区間を挿入し、クリップ全体を潰すことなく前後の通常再生区間を維持します。
 */
internal fun TimelineEditEngine.insertFreezeFrameSegmentImpl(
    timeline: TimelineModel,
    clipId: String,
    timelineFrame: Long,
    freezeDurationFrames: Long
): TimelineModel {
    val rawTarget = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val videoTarget = when (rawTarget.trackType) {
        TrackType.AUDIO -> rawTarget.linkedClipId?.let { lid ->
            timeline.clips.firstOrNull { it.id == lid && it.trackType == TrackType.VIDEO }
        } ?: return timeline
        TrackType.VIDEO -> rawTarget
        TrackType.SUBTITLE -> return timeline
    }
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[videoTarget.trackType to videoTarget.trackIndex]?.isLocked == true) return timeline

    val safeFreezeDur = freezeDurationFrames.coerceAtLeast(6L)
    if (timelineFrame > videoTarget.recordStartFrame && timelineFrame < videoTarget.recordEndFrame) {
        return freezeFrameAtPlayhead(
            timeline = timeline,
            clipId = videoTarget.id,
            timelineFrame = timelineFrame,
            freezeDurationFrames = safeFreezeDur
        )
    }

    val linkedPartner = videoTarget.linkedClipId?.let { lid ->
        timeline.clips.firstOrNull { it.id == lid }
    }?.takeIf { lp ->
        !lp.positionLocked && trackMap[lp.trackType to lp.trackIndex]?.isLocked != true
    }

    val insertAtStart = timelineFrame <= videoTarget.recordStartFrame
    val anchorFrame = if (insertAtStart) videoTarget.recordStartFrame else videoTarget.recordEndFrame
    val sampleFrame = if (insertAtStart) {
        videoTarget.recordStartFrame
    } else {
        (videoTarget.recordEndFrame - 1L).coerceAtLeast(videoTarget.recordStartFrame)
    }
    val heldSrcFrame = videoTarget.computeSourceFrameAt(sampleFrame)

    // Split any linked or unlocked sync-locked clips strictly bridging anchorFrame (e.g. J-cut / L-cut audio)
    // BEFORE shifting clips starting >= anchorFrame by +safeFreezeDur!
    val bridgingIds = timeline.clips.filter { c ->
        val trk = trackMap[c.trackType to c.trackIndex]
        val isTargetTrack = c.trackType == videoTarget.trackType && c.trackIndex == videoTarget.trackIndex
        val isLinkedPartnerOrTrack = linkedPartner != null && (
            c.id == linkedPartner.id ||
                (c.trackType == linkedPartner.trackType && c.trackIndex == linkedPartner.trackIndex)
            )
        !c.positionLocked &&
            trk?.isLocked != true &&
            c.recordStartFrame < anchorFrame &&
            c.recordEndFrame > anchorFrame &&
            (isTargetTrack || isLinkedPartnerOrTrack || trk?.isSyncLocked == true)
    }.map { it.id }.toSet()

    val preSplitTl = if (bridgingIds.isNotEmpty() && anchorFrame > 0L) {
        bladeSplitAtFrame(timeline, anchorFrame, bridgingIds, expandLinked = false)
    } else {
        timeline
    }
    val currentVideoTarget = preSplitTl.clips.firstOrNull { it.id == videoTarget.id } ?: videoTarget

    val freezeClip = currentVideoTarget.copy(
        id = nextClipId("${videoTarget.id}_frz"),
        recordStartFrame = anchorFrame,
        durationFrames = safeFreezeDur,
        sourceStartFrame = heldSrcFrame,
        linkedClipId = null,
        startTransition = null,
        endTransition = null,
        speedPoints = listOf(SpeedPoint(0L, 0f, false)),
        properties = currentVideoTarget.properties.copy(speedPercent = 0f),
        showRetimeControls = true
    )

    val shiftedClips = preSplitTl.clips.map { c ->
        val trk = trackMap[c.trackType to c.trackIndex]
        val isTargetTrack = c.trackType == videoTarget.trackType && c.trackIndex == videoTarget.trackIndex
        val isLinkedPartnerTrack = linkedPartner != null &&
            c.trackType == linkedPartner.trackType &&
            c.trackIndex == linkedPartner.trackIndex
        val shouldShift = !c.positionLocked &&
            trk?.isLocked != true &&
            c.recordStartFrame >= anchorFrame &&
            (isTargetTrack || isLinkedPartnerTrack || trk?.isSyncLocked == true)
        if (shouldShift) {
            c.copy(recordStartFrame = c.recordStartFrame + safeFreezeDur)
        } else {
            c
        }
    }
    return shiftTimelineMarkersAndMarksRight(
        timeline = preSplitTl.copy(clips = shiftedClips + freezeClip),
        anchorFrame = anchorFrame,
        shiftFrames = safeFreezeDur
    )
}

/**
 * Inserts a Freeze Frame segment starting at [timelineFrame] on [clipId] (`Shift+R` / Retime -> Freeze Frame).
 * Uses `speedPercent = 0f` (`SpeedPoint(0L, 0f, false)`), sets `linkedClipId = null` on `freezeClip`,
 * splits linked audio & unlocked sync-locked bridging clips, and shifts linked audio + all unlocked sync-locked tracks right!
 *
 * 日本語: 再生ヘッド位置から始まるフリーズフレーム区間 (`speedPercent = 0f`) を挿入し、後続クリップおよびマーカーをシフトします。
 */
internal fun TimelineEditEngine.freezeFrameAtPlayheadImpl(
    timeline: TimelineModel,
    clipId: String,
    timelineFrame: Long,
    freezeDurationFrames: Long
): TimelineModel {
    val rawTarget = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val target = when (rawTarget.trackType) {
        TrackType.AUDIO -> rawTarget.linkedClipId?.let { lid ->
            timeline.clips.firstOrNull { it.id == lid && it.trackType == TrackType.VIDEO }
        } ?: return timeline
        TrackType.VIDEO -> rawTarget
        TrackType.SUBTITLE -> return timeline
    }
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[target.trackType to target.trackIndex]?.isLocked == true) return timeline

    val heldSrcFrame = target.computeSourceFrameAt(timelineFrame)
    val safeFreezeDur = freezeDurationFrames.coerceAtLeast(6L)

    if (timelineFrame <= target.recordStartFrame || timelineFrame >= target.recordEndFrame) {
        return timeline.copy(
            clips = timeline.clips.map { c ->
                if (c.id == target.id) {
                    c.copy(
                        sourceStartFrame = heldSrcFrame,
                        speedPoints = listOf(SpeedPoint(0L, 0f, false)),
                        properties = c.properties.copy(speedPercent = 0f),
                        showRetimeControls = true
                    )
                } else c
            }
        )
    }

    val linkedPartner = target.linkedClipId?.let { lid ->
        timeline.clips.firstOrNull { it.id == lid }
    }?.takeIf { lp ->
        !lp.positionLocked && trackMap[lp.trackType to lp.trackIndex]?.isLocked != true
    }

    val splitIds = buildSet {
        add(target.id)
        linkedPartner?.let { add(it.id) }
        timeline.clips.forEach { c ->
            val trk = trackMap[c.trackType to c.trackIndex]
            if (trk != null && !trk.isLocked && trk.isSyncLocked && !c.positionLocked &&
                timelineFrame > c.recordStartFrame && timelineFrame < c.recordEndFrame
            ) {
                add(c.id)
            }
        }
    }
    val split = bladeSplitAtFrame(timeline, timelineFrame, splitIds, expandLinked = false)
    val rightHalf = split.clips.firstOrNull {
        it.trackType == target.trackType &&
            it.trackIndex == target.trackIndex &&
            it.recordStartFrame == timelineFrame
    } ?: return split

    val freezeClip = rightHalf.copy(
        id = nextClipId("${target.id}_frz"),
        recordStartFrame = timelineFrame,
        durationFrames = safeFreezeDur,
        sourceStartFrame = heldSrcFrame,
        linkedClipId = null,
        startTransition = null,
        endTransition = null,
        speedPoints = listOf(SpeedPoint(0L, 0f, false)),
        properties = rightHalf.properties.copy(speedPercent = 0f),
        showRetimeControls = true
    )

    val shiftedClips = split.clips.map { c ->
        val trk = trackMap[c.trackType to c.trackIndex]
        val isTargetTrack = c.trackType == target.trackType && c.trackIndex == target.trackIndex
        val isLinkedPartnerTrack = linkedPartner != null &&
            c.trackType == linkedPartner.trackType &&
            c.trackIndex == linkedPartner.trackIndex &&
            trk?.isLocked != true
        val shouldShift = !c.positionLocked &&
            c.recordStartFrame >= timelineFrame &&
            (isTargetTrack || isLinkedPartnerTrack || (trk != null && !trk.isLocked && trk.isSyncLocked))
        if (shouldShift) {
            c.copy(recordStartFrame = c.recordStartFrame + freezeClip.durationFrames)
        } else {
            c
        }
    }
    return shiftTimelineMarkersAndMarksRight(
        timeline = split.copy(clips = shiftedClips + freezeClip),
        anchorFrame = timelineFrame,
        shiftFrames = freezeClip.durationFrames
    )
}

/**
 * Clones [sourceClipId] (and its linked counterpart when [duplicateLinked] is true) with fresh clip IDs onto
 * [targetTrackIndex] at [targetStartFrame] (`Alt+Drag` clip duplication).
 *
 * 日本語: 指定クリップ(およびリンク有効時はペアクリップ)に新しいIDを採番し、指定トラック・開始フレームへ複製配置します。
 */
internal fun TimelineEditEngine.duplicateClipToTrackAndFrameImpl(
    timeline: TimelineModel,
    clipId: String,
    newRecordStartFrame: Long,
    newTrackIndex: Int?,
    duplicateLinked: Boolean
): TimelineModel {
    val orig = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val dstTrackIdx = (newTrackIndex ?: orig.trackIndex).coerceAtLeast(1)

    var working = ensureTrackExists(timeline, orig.trackType, dstTrackIdx)
    val dstTrack = working.tracks.firstOrNull { it.type == orig.trackType && it.index == dstTrackIdx }
    if (dstTrack?.isLocked == true) return timeline

    val deltaTrack = dstTrackIdx - orig.trackIndex

    val linkedOrig = if (duplicateLinked && orig.linkedClipId != null) {
        working.clips.firstOrNull { it.id == orig.linkedClipId }
    } else null

    var linkedDstTrackIdx = 1
    var canDupLinked = false
    if (linkedOrig != null) {
        linkedDstTrackIdx = (linkedOrig.trackIndex + deltaTrack).coerceAtLeast(1)
        working = ensureTrackExists(working, linkedOrig.trackType, linkedDstTrackIdx)
        val lDstTrack = working.tracks.firstOrNull { it.type == linkedOrig.trackType && it.index == linkedDstTrackIdx }
        canDupLinked = lDstTrack?.isLocked != true
    }

    val effLinked = if (canDupLinked) linkedOrig else null
    // Clamp deltaStart by -minOf(orig.recordStartFrame, linked.recordStartFrame) so J-cut duplicates never desync at frame 0!
    val rawDeltaStart = newRecordStartFrame - orig.recordStartFrame
    val minDeltaStart = -minOf(orig.recordStartFrame, effLinked?.recordStartFrame ?: orig.recordStartFrame)
    val deltaStart = maxOf(rawDeltaStart, minDeltaStart)

    val clonedId = nextClipId("${orig.id}_dup")
    val clonedLinkedId = if (effLinked != null) nextClipId("${effLinked.id}_dup") else null

    val clonedPrimary = orig.copy(
        id = clonedId,
        trackIndex = dstTrackIdx,
        recordStartFrame = (orig.recordStartFrame + deltaStart).coerceAtLeast(0L),
        linkedClipId = clonedLinkedId
    )
    val clonedLinked = if (effLinked != null && clonedLinkedId != null) {
        effLinked.copy(
            id = clonedLinkedId,
            trackIndex = linkedDstTrackIdx,
            recordStartFrame = (effLinked.recordStartFrame + deltaStart).coerceAtLeast(0L),
            linkedClipId = clonedId
        )
    } else null

    val clearRanges = buildList {
        add(Triple(clonedPrimary.trackType, clonedPrimary.trackIndex, clonedPrimary.recordStartFrame to clonedPrimary.recordEndFrame))
        if (clonedLinked != null) {
            add(Triple(clonedLinked.trackType, clonedLinked.trackIndex, clonedLinked.recordStartFrame to clonedLinked.recordEndFrame))
        }
    }
    val clearedClips = clearRangesPreservingLinks(working.clips, clearRanges)

    val resultClips = buildList {
        addAll(clearedClips)
        add(clonedPrimary)
        if (clonedLinked != null) add(clonedLinked)
    }
    return working.copy(clips = resultClips)
}

/**
 * Cut Page ripple-reorder: extracts [clipId] (closing its old gap on `V1`/`A1`) and ripple-inserts it at
 * [newInsertFrame] in a single atomic timeline operation.
 *
 * 日本語: カットページのリップル並び替え — 対象クリップを元の位置から抜き出してギャップを詰め、[newInsertFrame] へアトミックにリップル再挿入します。
 */
internal fun TimelineEditEngine.reorderClipRippleOnCutTimelineImpl(
    timeline: TimelineModel,
    clipId: String,
    targetRecordFrame: Long,
    targetVideoTrackIndex: Int
): TimelineModel {
    val primary = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    if (primary.positionLocked) return timeline
    val linked = primary.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid && !it.positionLocked } }
    val dstTrackIdx = targetVideoTrackIndex.coerceAtLeast(1)
    val clampedTarget = targetRecordFrame.coerceAtLeast(0L)

    var working = ensureTrackExists(timeline, TrackType.VIDEO, dstTrackIdx)
    val trackMap = working.tracks.associateBy { it.type to it.index }
    if (trackMap[primary.trackType to primary.trackIndex]?.isLocked == true) return timeline
    if (trackMap[TrackType.VIDEO to dstTrackIdx]?.isLocked == true) return timeline

    val movingIds = setOfNotNull(primary.id, linked?.id)
    val wasOnV1 = primary.trackType == TrackType.VIDEO && primary.trackIndex == 1
    val dur = primary.durationFrames.coerceAtLeast(1L)

    // Remove moving clip (+ linked audio) and ripple close vacated V1/A1 gap if clip came from V1.
    var remaining = working.clips.filterNot { it.id in movingIds }
    if (wasOnV1) {
        remaining = remaining.map { c ->
            val isPrimaryStoryline = (c.trackType == TrackType.VIDEO && c.trackIndex == 1) ||
                (c.trackType == TrackType.AUDIO && c.trackIndex == 1)
            if (isPrimaryStoryline && !c.positionLocked && trackMap[c.trackType to c.trackIndex]?.isLocked != true &&
                c.recordStartFrame >= primary.recordEndFrame
            ) {
                c.copy(recordStartFrame = (c.recordStartFrame - dur).coerceAtLeast(0L))
            } else {
                c
            }
        }
    }

    if (dstTrackIdx == 1) {
        val v1Remaining = remaining.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
            .sortedBy { it.recordStartFrame }
        val adjustedTarget = if (wasOnV1 && clampedTarget > primary.recordStartFrame) {
            (clampedTarget - dur).coerceAtLeast(0L)
        } else {
            clampedTarget
        }

        val insertFrame = if (v1Remaining.isEmpty()) {
            0L
        } else {
            val cutPts = buildSet {
                add(0L)
                v1Remaining.forEach {
                    add(it.recordStartFrame)
                    add(it.recordEndFrame)
                }
            }.filter { pt ->
                v1Remaining.none { c -> pt > c.recordStartFrame && pt < c.recordEndFrame }
            }.sorted()
            val nearest = cutPts.minByOrNull { abs(it - adjustedTarget) } ?: adjustedTarget
            if (wasOnV1 && clampedTarget > primary.recordEndFrame && nearest == primary.recordStartFrame) {
                cutPts.firstOrNull { it > primary.recordStartFrame } ?: nearest
            } else {
                nearest
            }
        }

        val shifted = remaining.map { c ->
            val isPrimaryStoryline = (c.trackType == TrackType.VIDEO && c.trackIndex == 1) ||
                (c.trackType == TrackType.AUDIO && c.trackIndex == 1)
            if (isPrimaryStoryline && !c.positionLocked && trackMap[c.trackType to c.trackIndex]?.isLocked != true &&
                c.recordStartFrame >= insertFrame
            ) {
                c.copy(recordStartFrame = c.recordStartFrame + dur)
            } else {
                c
            }
        }

        val placedPrimary = primary.copy(
            trackType = if (primary.trackType == TrackType.AUDIO) TrackType.AUDIO else TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = insertFrame
        )
        val placedLinked = linked?.let { lc ->
            working = ensureTrackExists(working, lc.trackType, 1)
            lc.copy(trackIndex = 1, recordStartFrame = insertFrame)
        }
        val clearedForLinked = if (placedLinked != null && placedLinked.trackType == TrackType.AUDIO) {
            // Guarantee clean audio slot if an unlinked bed occupied A1
            shifted
        } else shifted

        return working.copy(
            clips = clearedForLinked + listOfNotNull(placedPrimary, placedLinked),
            playheadFrame = insertFrame
        )
    } else {
        var dstAudioIdx = linked?.trackIndex ?: 2
        if (linked != null) {
            dstAudioIdx = maxOf(2, linked.trackIndex)
            working = ensureTrackExists(working, linked.trackType, dstAudioIdx)
        }
        var cleared = clearRangeOnSingleTrack(
            clips = remaining,
            trackType = TrackType.VIDEO,
            trackIndex = dstTrackIdx,
            rangeStart = clampedTarget,
            rangeEnd = clampedTarget + dur
        )
        val placedLinked = if (linked != null &&
            working.tracks.firstOrNull { it.type == linked.trackType && it.index == dstAudioIdx }?.isLocked != true
        ) {
            cleared = clearRangeOnSingleTrack(
                clips = cleared,
                trackType = linked.trackType,
                trackIndex = dstAudioIdx,
                rangeStart = clampedTarget,
                rangeEnd = clampedTarget + linked.durationFrames
            )
            linked.copy(trackIndex = dstAudioIdx, recordStartFrame = clampedTarget)
        } else null

        val placedPrimary = primary.copy(
            trackIndex = dstTrackIdx,
            recordStartFrame = clampedTarget,
            linkedClipId = if (placedLinked != null) placedLinked.id else primary.linkedClipId
        )
        return working.copy(
            clips = cleared + listOfNotNull(placedPrimary, placedLinked),
            playheadFrame = clampedTarget
        )
    }
}

/**
 * Swaps [clipId] with its immediate left (`directionLeft == true`) or right (`directionLeft == false`)
 * neighbor on the same track (`Ctrl+Shift+,` / `Ctrl+Shift+.`), keeping linked audio/video synchronized.
 *
 * 日本語: 対象クリップを同一トラック上の直前または直後のクリップと順序スワップし、リンクされた音声/映像も同期移動します。
 */
internal fun TimelineEditEngine.swapClipAdjacentImpl(
    timeline: TimelineModel,
    clipId: String,
    directionLeft: Boolean
): TimelineModel {
    val clip = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    if (clip.positionLocked) return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[clip.trackType to clip.trackIndex]?.isLocked == true) return timeline

    val sameTrack = timeline.clips
        .filter { it.trackType == clip.trackType && it.trackIndex == clip.trackIndex }
        .sortedBy { it.recordStartFrame }
    val adj = if (directionLeft) {
        sameTrack.lastOrNull { it.id != clip.id && it.recordEndFrame <= clip.recordStartFrame }
    } else {
        sameTrack.firstOrNull { it.id != clip.id && it.recordStartFrame >= clip.recordEndFrame }
    } ?: return timeline
    if (adj.positionLocked) return timeline

    val clipLinked = clip.linkedClipId?.let { lid ->
        val partner = timeline.clips.firstOrNull { it.id == lid }
        if (partner != null && (partner.positionLocked || trackMap[partner.trackType to partner.trackIndex]?.isLocked == true)) {
            return timeline
        }
        partner
    }
    val adjLinked = adj.linkedClipId?.let { lid ->
        val partner = timeline.clips.firstOrNull { it.id == lid }
        if (partner != null && (partner.positionLocked || trackMap[partner.trackType to partner.trackIndex]?.isLocked == true)) {
            return timeline
        }
        partner
    }

    val firstStart = minOf(clip.recordStartFrame, adj.recordStartFrame)
    val (newClipStart, newAdjStart) = if (directionLeft) {
        firstStart to (firstStart + clip.durationFrames)
    } else {
        (firstStart + adj.durationFrames) to firstStart
    }

    val clipDelta = newClipStart - clip.recordStartFrame
    val adjDelta = newAdjStart - adj.recordStartFrame

    fun moveLinkedPreservingSync(partner: TimelineClip, delta: Long): TimelineClip {
        val rawStart = partner.recordStartFrame + delta
        if (rawStart >= 0L) {
            return partner.copy(recordStartFrame = rawStart)
        }
        // Pre-roll overhang below timeline frame 0: head-trim (-rawStart) so sync at >= 0 stays exact!
        val trimOverhang = (-rawStart).coerceAtMost(partner.durationFrames - 1L)
        return applyHeadTrimToClip(
            partner.copy(recordStartFrame = 0L),
            effDelta = trimOverhang,
            moveRecordStart = false
        )
    }

    val updatedClips = timeline.clips.map { c ->
        when (c.id) {
            clip.id -> c.copy(recordStartFrame = newClipStart)
            adj.id -> c.copy(recordStartFrame = newAdjStart)
            clipLinked?.id -> moveLinkedPreservingSync(c, clipDelta)
            adjLinked?.id -> moveLinkedPreservingSync(c, adjDelta)
            else -> c
        }
    }

    return timeline.copy(
        clips = updatedClips,
        playheadFrame = (timeline.playheadFrame + clipDelta).coerceAtLeast(0L)
    )
}

/**
 * Selectively copies spatial transforms, cropping, dynamic zoom, composite mode, color grade, OpenFX,
 * retime speed, or audio volume/EQ attributes from [donorClip] onto [targetClipIds] (`Alt+V` Paste Attributes).
 *
 * 日本語: コピー元クリップ ([donorClip]) から選択された属性項目 ([selection]: 変形・クロップ・カラー・エフェクト・速度・音声等) のみを対象クリップ群へ一括ペーストします。
 */
internal fun TimelineEditEngine.applyPasteAttributesImpl(
    timeline: TimelineModel,
    donorClip: TimelineClip,
    targetClipIds: Set<String>,
    selection: PasteAttributesSelection,
    audioDonorClip: TimelineClip?
): TimelineModel {
    if (targetClipIds.isEmpty()) return timeline
    val effAudioDonor = audioDonorClip ?: donorClip
    val donorDur = donorClip.durationFrames.coerceAtLeast(1L).toDouble()
    val audioDonorDur = effAudioDonor.durationFrames.coerceAtLeast(1L).toDouble()
    val hasAnyAudioAttr = selection.audioVolume || selection.audioPan ||
        selection.voiceIsolationAndLeveler || selection.audioPlugins

    val linkedAudioOnlyIds = if (hasAnyAudioAttr || selection.retimeEffects) {
        timeline.clips.filter { it.id in targetClipIds }
            .mapNotNull { it.linkedClipId }
            .filter { lid ->
                lid !in targetClipIds &&
                    timeline.clips.any { c -> c.id == lid && c.trackType == TrackType.AUDIO }
            }
            .toSet()
    } else emptySet()

    val audioKeyNames = setOf("audioVolumeDb", "audioPan", "volume")

    fun remapKeyframesForKeys(
        targetClip: TimelineClip,
        targetDurFrames: Long,
        keysToCopy: Set<String>
    ): Map<String, List<KeyframePoint>> {
        if (keysToCopy.isEmpty()) return targetClip.keyframes
        val videoScale = targetDurFrames.coerceAtLeast(1L).toDouble() / donorDur
        val audioScale = targetDurFrames.coerceAtLeast(1L).toDouble() / audioDonorDur
        val nextMap = targetClip.keyframes.toMutableMap()
        for (k in keysToCopy) {
            val isAudioKey = k in audioKeyNames
            val donorPts = if (isAudioKey) {
                effAudioDonor.keyframes[k] ?: donorClip.keyframes[k]
            } else {
                donorClip.keyframes[k]
            }
            val keyScale = if (isAudioKey) audioScale else videoScale
            if (donorPts != null) {
                nextMap[k] = donorPts.map { kp ->
                    val mappedOffset = if (!selection.maintainTiming) {
                        (kp.frameOffset * keyScale).roundToLong().coerceIn(0L, targetDurFrames)
                    } else {
                        kp.frameOffset.coerceIn(0L, targetDurFrames)
                    }
                    kp.copy(frameOffset = mappedOffset)
                }.sortedBy { it.frameOffset }
            } else {
                nextMap.remove(k)
            }
        }
        return nextMap
    }

    val dp = donorClip.properties
    val adp = effAudioDonor.properties
    val donorRawSpeed = dp.speedPercent.takeIf { it.isFinite() } ?: 100f
    val donorIsFreeze = donorRawSpeed <= 0.001f
    val donorAvgSpeedFactor = if (donorIsFreeze) {
        0.0
    } else {
        val donorSrcSpan = donorClip.integrateSpeedOffsetFrames(donorDur)
            .takeIf { it > 0.0 } ?: (donorDur * (donorRawSpeed / 100.0))
        (donorSrcSpan / donorDur).coerceAtLeast(0.001)
    }

    val updatedClips = timeline.clips.map { clip ->
        val isFullTarget = clip.id in targetClipIds
        val isLinkedAudioTarget = clip.id in linkedAudioOnlyIds
        if (!isFullTarget && !isLinkedAudioTarget) return@map clip

        val effSel = if (isLinkedAudioTarget) {
            PasteAttributesSelection(
                zoom = false,
                position = false,
                rotationAngle = false,
                pitchYaw = false,
                flip = false,
                crop = false,
                dynamicZoom = false,
                composite = false,
                retimeEffects = selection.retimeEffects,
                stabilization = false,
                colorCorrection = false,
                fusionEffects = false,
                plugins = false,
                audioVolume = selection.audioVolume,
                audioPan = selection.audioPan,
                voiceIsolationAndLeveler = selection.voiceIsolationAndLeveler,
                audioPlugins = selection.audioPlugins,
                maintainTiming = selection.maintainTiming
            )
        } else selection

        val nextDurationFrames = if (effSel.retimeEffects && !donorIsFreeze && donorAvgSpeedFactor > 0.0) {
            val origSrcSpan = clip.integrateSpeedOffsetFrames(clip.durationFrames.toDouble())
                .takeIf { it > 0.0 } ?: clip.durationFrames.coerceAtLeast(1L).toDouble()
            (origSrcSpan / donorAvgSpeedFactor).roundToLong().coerceAtLeast(1L)
        } else {
            clip.durationFrames
        }

        var p = clip.properties
        val copiedKeyframeKeys = HashSet<String>()

        val anyTransformPasted = effSel.zoom || effSel.position || effSel.rotationAngle || effSel.pitchYaw || effSel.flip
        if (anyTransformPasted) {
            p = p.copy(transformEnabled = dp.transformEnabled)
        }
        if (effSel.zoom) {
            p = p.copy(zoomX = dp.zoomX, zoomY = dp.zoomY, zoomGang = dp.zoomGang)
            copiedKeyframeKeys += listOf("zoomX", "zoomY")
        }
        if (effSel.position) {
            p = p.copy(positionX = dp.positionX, positionY = dp.positionY, anchorX = dp.anchorX, anchorY = dp.anchorY)
            copiedKeyframeKeys += listOf("positionX", "positionY", "anchorX", "anchorY")
        }
        if (effSel.rotationAngle) {
            p = p.copy(rotationAngle = dp.rotationAngle)
            copiedKeyframeKeys += "rotationAngle"
        }
        if (effSel.pitchYaw) {
            p = p.copy(pitch = dp.pitch, yaw = dp.yaw)
            copiedKeyframeKeys += listOf("pitch", "yaw")
        }
        if (effSel.flip) {
            p = p.copy(flipH = dp.flipH, flipV = dp.flipV)
        }
        if (effSel.crop) {
            p = p.copy(
                croppingEnabled = dp.croppingEnabled,
                cropLeft = dp.cropLeft,
                cropRight = dp.cropRight,
                cropTop = dp.cropTop,
                cropBottom = dp.cropBottom,
                cropSoftness = dp.cropSoftness,
                retainImagePosition = dp.retainImagePosition
            )
            copiedKeyframeKeys += listOf("cropLeft", "cropRight", "cropTop", "cropBottom", "cropSoftness")
        }
        if (effSel.dynamicZoom) {
            p = p.copy(
                dynamicZoomEnabled = dp.dynamicZoomEnabled,
                dynamicZoomEase = dp.dynamicZoomEase,
                dynamicZoomStartLeft = dp.dynamicZoomStartLeft,
                dynamicZoomStartTop = dp.dynamicZoomStartTop,
                dynamicZoomStartRight = dp.dynamicZoomStartRight,
                dynamicZoomStartBottom = dp.dynamicZoomStartBottom,
                dynamicZoomEndLeft = dp.dynamicZoomEndLeft,
                dynamicZoomEndTop = dp.dynamicZoomEndTop,
                dynamicZoomEndRight = dp.dynamicZoomEndRight,
                dynamicZoomEndBottom = dp.dynamicZoomEndBottom
            )
        }
        if (effSel.composite) {
            p = p.copy(
                compositeEnabled = dp.compositeEnabled,
                compositeMode = dp.compositeMode,
                opacity = dp.opacity,
                fadeInFrames = if (clip.trackType == TrackType.VIDEO) dp.fadeInFrames.coerceAtMost(nextDurationFrames) else p.fadeInFrames,
                fadeOutFrames = if (clip.trackType == TrackType.VIDEO) dp.fadeOutFrames.coerceAtMost(nextDurationFrames) else p.fadeOutFrames,
                fadeInCurve = if (clip.trackType == TrackType.VIDEO) dp.fadeInCurve else p.fadeInCurve,
                fadeOutCurve = if (clip.trackType == TrackType.VIDEO) dp.fadeOutCurve else p.fadeOutCurve
            )
            copiedKeyframeKeys += "opacity"
        }
        if (effSel.retimeEffects) {
            p = p.copy(
                speedPercent = dp.speedPercent,
                reverseSpeed = dp.reverseSpeed,
                retimeProcess = dp.retimeProcess,
                pitchCorrection = dp.pitchCorrection
            )
        }
        if (effSel.stabilization) {
            p = p.copy(
                stabilizationEnabled = dp.stabilizationEnabled,
                stabilizationMode = dp.stabilizationMode,
                lensDistortion = dp.lensDistortion
            )
        }
        if (effSel.audioVolume) {
            p = p.copy(
                audioVolumeDb = adp.audioVolumeDb,
                fadeInFrames = if (clip.trackType == TrackType.AUDIO) adp.fadeInFrames.coerceAtMost(nextDurationFrames) else p.fadeInFrames,
                fadeOutFrames = if (clip.trackType == TrackType.AUDIO) adp.fadeOutFrames.coerceAtMost(nextDurationFrames) else p.fadeOutFrames,
                fadeInCurve = if (clip.trackType == TrackType.AUDIO) adp.fadeInCurve else p.fadeInCurve,
                fadeOutCurve = if (clip.trackType == TrackType.AUDIO) adp.fadeOutCurve else p.fadeOutCurve
            )
            copiedKeyframeKeys += "audioVolumeDb"
            if ("volume" in effAudioDonor.keyframes) copiedKeyframeKeys += "volume"
        }
        if (effSel.audioPan) {
            p = p.copy(audioPan = adp.audioPan)
            copiedKeyframeKeys += "audioPan"
        }
        if (effSel.voiceIsolationAndLeveler) {
            p = p.copy(
                voiceIsolationEnabled = adp.voiceIsolationEnabled,
                voiceIsolationAmount = adp.voiceIsolationAmount,
                dialogueLevelerEnabled = adp.dialogueLevelerEnabled,
                dialogueLevelerBgReduction = adp.dialogueLevelerBgReduction,
                dialogueLevelerSoftness = adp.dialogueLevelerSoftness,
                dialogueLevelerOutputGainDb = adp.dialogueLevelerOutputGainDb
            )
        }

        val scale = nextDurationFrames.coerceAtLeast(1L).toDouble() / donorDur
        val nextSpeedPoints = if (effSel.retimeEffects) {
            donorClip.speedPoints.map { sp ->
                val mapped = if (!effSel.maintainTiming) {
                    (sp.timelineOffsetFrames * scale).roundToLong().coerceIn(0L, nextDurationFrames)
                } else {
                    sp.timelineOffsetFrames.coerceIn(0L, nextDurationFrames)
                }
                sp.copy(timelineOffsetFrames = mapped)
            }
        } else clip.speedPoints

        val nextColorKeyframes: List<ColorKeyframeSnapshot> = if (effSel.colorCorrection) {
            donorClip.colorKeyframes.map { ck ->
                val mapped = if (!effSel.maintainTiming) {
                    (ck.localFrameOffset * scale).roundToLong().coerceIn(0L, nextDurationFrames)
                } else {
                    ck.localFrameOffset.coerceIn(0L, nextDurationFrames)
                }
                ck.copy(localFrameOffset = mapped)
            }
        } else clip.colorKeyframes

        fun isAudioFxCategory(cat: String): Boolean =
            cat.equals("Audio FX", ignoreCase = true) ||
                cat.equals("Fairlight FX", ignoreCase = true) ||
                cat.equals("AudioFX", ignoreCase = true)

        val nextEffects = buildList {
            if (effSel.plugins) {
                addAll(donorClip.effects.filter { !isAudioFxCategory(it.category) }.map { it.copy(id = nextClipId("fx")) })
            } else {
                addAll(clip.effects.filter { !isAudioFxCategory(it.category) })
            }
            if (effSel.audioPlugins) {
                addAll(effAudioDonor.effects.filter { isAudioFxCategory(it.category) }.map { it.copy(id = nextClipId("afx")) })
            } else {
                addAll(clip.effects.filter { isAudioFxCategory(it.category) })
            }
        }

        clip.copy(
            durationFrames = nextDurationFrames,
            properties = p,
            keyframes = remapKeyframesForKeys(clip, nextDurationFrames, copiedKeyframeKeys),
            speedPoints = nextSpeedPoints,
            colorNodeGraph = if (effSel.colorCorrection) donorClip.colorNodeGraph else clip.colorNodeGraph,
            inputSizing = if (effSel.colorCorrection) donorClip.inputSizing else clip.inputSizing,
            autoColorEnabled = if (effSel.colorCorrection) donorClip.autoColorEnabled else clip.autoColorEnabled,
            colorKeyframes = nextColorKeyframes,
            fusionComposition = if (effSel.fusionEffects) donorClip.fusionComposition else clip.fusionComposition,
            effects = nextEffects
        )
    }

    return timeline.copy(clips = updatedClips)
}

/**
 * Lifts or ripple-deletes an audio sub-frame/frame range ([FairlightTimeRange]) on its target track(s).
 *
 * 日本語: オーディオ編集ページの範囲選択 ([FairlightTimeRange]) に対してリフト消去またはリップル削除を実行します。
 */
internal fun TimelineEditEngine.deleteFairlightRangeImpl(
    timeline: TimelineModel,
    range: FairlightTimeRange,
    ripple: Boolean
): TimelineModel {
    if (range.endFrame <= range.startFrame) return timeline
    val dur = range.durationFrames
    val affectedAudioTracks = timeline.tracks.filter {
        it.type == TrackType.AUDIO &&
            !it.isLocked &&
            range.matchesTrackIndex(it.index)
    }
    if (affectedAudioTracks.isEmpty()) return timeline

    if (!ripple) {
        val clearRanges = affectedAudioTracks.map { trk ->
            Triple(TrackType.AUDIO, trk.index, range.startFrame to range.endFrame)
        }
        val clearedClips = clearRangesPreservingLinks(timeline.clips, clearRanges)
        return timeline.copy(clips = clearedClips)
    }

    val syncLockedCompanionTracks = timeline.tracks.filter {
        it.type != TrackType.AUDIO && !it.isLocked && it.isSyncLocked
    }
    val tracksToClearAndRipple = (affectedAudioTracks + syncLockedCompanionTracks)
        .distinctBy { it.type to it.index }
    val clearRanges = tracksToClearAndRipple.map { trk ->
        Triple(trk.type, trk.index, range.startFrame to range.endFrame)
    }
    val clearedClips = clearRangesPreservingLinks(timeline.clips, clearRanges)

    val affectedKeys = tracksToClearAndRipple.map { it.type to it.index }.toSet()
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    val byTrack = clearedClips.groupBy { it.trackType to it.trackIndex }
    val rippledClips = ArrayList<TimelineClip>(clearedClips.size)

    for ((trkKey, trkClips) in byTrack) {
        val trk = trackMap[trkKey]
        val canRipple = trk != null && !trk.isLocked && trkKey in affectedKeys
        if (!canRipple) {
            rippledClips.addAll(trkClips)
            continue
        }
        val sorted = trkClips.sortedBy { it.recordStartFrame }
        var prevEnd = 0L
        for (c in sorted) {
            if (c.recordStartFrame >= range.endFrame && !c.positionLocked) {
                val floor = maxOf(range.startFrame, prevEnd)
                val shifted = c.copy(recordStartFrame = (c.recordStartFrame - dur).coerceAtLeast(floor))
                rippledClips.add(shifted)
                prevEnd = maxOf(prevEnd, shifted.recordEndFrame)
            } else {
                rippledClips.add(c)
                prevEnd = maxOf(prevEnd, c.recordEndFrame)
            }
        }
    }

    val updatedMarkers = timeline.markers
        .filterNot { it.frameId in range.startFrame until range.endFrame }
        .map { m ->
            if (m.frameId >= range.endFrame) {
                m.copy(frameId = (m.frameId - dur).coerceAtLeast(range.startFrame))
            } else {
                m
            }
        }
        .distinctBy { it.frameId }
        .sortedBy { it.frameId }

    return timeline.copy(
        clips = rippledClips,
        markers = updatedMarkers
    )
}
