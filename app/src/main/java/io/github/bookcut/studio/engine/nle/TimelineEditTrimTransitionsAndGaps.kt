/**
 * Trim solver (`Resize`, `Ripple`, `Roll`, `Slip`, `Slide`), uniform clip retiming, smart cut-point
 * transition placement/removal, Media Pool cascade purge, and timeline gap closure operations.
 *
 * Editorial & Sync-Lock Invariants:
 * - `RIPPLE_START` / `RIPPLE_END`: Shifts downstream clips on the trimmed track and compensates unlocked
 *   `isSyncLocked` tracks without splitting bridging clips unless explicitly required.
 * - `ROLL`: Moves a shared cut seam by `deltaFrames` with zero net timeline duration change, clamped
 *   simultaneously by outgoing tail handles and incoming head handles.
 * - `SLIP` / `SLIDE`: Adjusts `sourceStartFrame` (`SLIP`) or shifts clip position between abutting neighbors
 *   (`SLIDE`) while preserving clip duration and media handle bounds.
 * - Smart Transitions: Attaches 2-clip transitions to valid abutting seams and optionally trims handles when needed.
 *
 * 日本語概要 (トリム演算・トランジション配置・ギャップ削除モジュール):
 * - リサイズ (`RESIZE`)、リップル (`RIPPLE`)、ロール (`ROLL`)、スリップ (`SLIP`)、スライド (`SLIDE`) の各トリム演算、
 *   定速リタイム、スマートトランジション配置/解除、メディアプール削除時の連動パージ、およびギャップ削除を担当します。
 * - リップルトリム時はシンクロック (`isSyncLocked`) 有効トラックの下流クリップ・マーカー・In/Out点を同期シフトし、
 *   ロールトリム時は前後クリップのメディアハンドル上限内でタイムライン総尺を変えずに編集点のみを移動します。
 * - スリップはタイムライン上の位置と尺を固定したままソース開始フレームを移動し、スライドは隣接クリップの尺を増減させて
 *   対象クリップを前後へスライドさせます。
 */
package io.github.bookcut.studio.engine.nle

import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.SelectedTimelineGap
import io.github.bookcut.studio.core.model.SpeedPoint
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TransitionSpec
import kotlin.math.abs
import kotlin.math.roundToLong

internal data class SlideTrackPlan(
    val target: TimelineClip,
    val prevClip: TimelineClip?,
    val nextClip: TimelineClip?,
    val prevAbuts: Boolean,
    val nextAbuts: Boolean,
    val minDelta: Long,
    val maxDelta: Long
)

internal fun TimelineEditEngine.computeSlidePlanForClip(timeline: TimelineModel, c: TimelineClip): SlideTrackPlan? {
    if (c.positionLocked) return null
    val sameTrackClips = timeline.clips
        .filter { it.trackType == c.trackType && it.trackIndex == c.trackIndex && it.id != c.id }
        .sortedBy { it.recordStartFrame }

    val prevClip = sameTrackClips.lastOrNull { it.recordEndFrame <= c.recordStartFrame }
    val nextClip = sameTrackClips.firstOrNull { it.recordStartFrame >= c.recordEndFrame }
    val prevAbuts = prevClip != null && prevClip.recordEndFrame == c.recordStartFrame
    val nextAbuts = nextClip != null && nextClip.recordStartFrame == c.recordEndFrame

    var minDelta = -c.recordStartFrame
    var maxDelta = Long.MAX_VALUE / 4

    if (prevAbuts && prevClip != null) {
        if (prevClip.positionLocked) return null
        val (loPrev, hiPrev) = tailTrimBounds(prevClip)
        minDelta = maxOf(minDelta, loPrev)
        maxDelta = minOf(maxDelta, hiPrev)
    } else if (prevClip != null) {
        minDelta = maxOf(minDelta, prevClip.recordEndFrame - c.recordStartFrame)
    }

    if (nextAbuts && nextClip != null) {
        if (nextClip.positionLocked) return null
        val (loNext, hiNext) = headTrimBounds(nextClip, clampTimelineZero = true)
        minDelta = maxOf(minDelta, loNext)
        maxDelta = minOf(maxDelta, hiNext)
    } else if (nextClip != null) {
        maxDelta = minOf(maxDelta, nextClip.recordStartFrame - c.recordEndFrame)
    }

    return SlideTrackPlan(c, prevClip, nextClip, prevAbuts, nextAbuts, minDelta, maxDelta)
}

/**
 * Executes `RESIZE_START`, `RESIZE_END`, `RIPPLE_START`, `RIPPLE_END`, `ROLL`, `SLIP`, or `SLIDE`
 * by [deltaFrames] on [clipId] (and its linked clip when [trimLinked] is true), enforcing media source
 * handle bounds, track locks, clip position locks, and Sync-Lock downstream ripple compensation.
 *
 * 日本語: 指定クリップ ([clipId]) に対してリサイズ・リップル・ロール・スリップ・スライドの各トリム操作を実行します。
 * メディアのソースハンドル上限、トラックロック、クリップ位置ロック、およびシンクロック連動リップル補正を厳密に適用します。
 */
internal fun TimelineEditEngine.trimClipImpl(
    timeline: TimelineModel,
    clipId: String,
    operation: TrimOperation,
    deltaFrames: Long,
    trimLinked: Boolean
): TimelineModel {
    if (deltaFrames == 0L) return timeline
    val target = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    if (target.durationFrames <= 0L) return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[target.trackType to target.trackIndex]?.isLocked == true) return timeline

    val linked: TimelineClip? = if (trimLinked && target.linkedClipId != null) {
        val partner = timeline.clips.firstOrNull { it.id == target.linkedClipId && it.durationFrames > 0L }
        if (partner != null) {
            val partnerLocked = partner.positionLocked ||
                trackMap[partner.trackType to partner.trackIndex]?.isLocked == true
            if (partnerLocked) {
                // Block linked trim/slip/slide/roll when partner or its track is locked so sync never breaks silently
                return timeline
            }
            partner
        } else null
    } else null

    // Unlinked single-component split edit on a linked clip (Alt+Drag / unlinked trim):
    // RIPPLE_START / RIPPLE_END must NOT shift sourceStartFrame at fixed recordStartFrame or ripple
    // downstream tracks away from its linked partner! Convert to RESIZE_START / RESIZE_END so J/L-cuts stay 100% lip-synced.
    val effectiveOperation = if (!trimLinked && target.linkedClipId != null) {
        when (operation) {
            TrimOperation.RIPPLE_START -> TrimOperation.RESIZE_START
            TrimOperation.RIPPLE_END -> TrimOperation.RESIZE_END
            else -> operation
        }
    } else {
        operation
    }

    return when (effectiveOperation) {
        TrimOperation.RESIZE_START -> {
            if (target.positionLocked) return timeline
            val (loT, hiT) = headTrimBounds(target, clampTimelineZero = true)
            val (loL, hiL) = if (linked != null) {
                headTrimBounds(linked, clampTimelineZero = true)
            } else {
                -(Long.MAX_VALUE / 4) to (Long.MAX_VALUE / 4)
            }
            val lo = maxOf(loT, loL)
            val hi = minOf(hiT, hiL)
            if (lo > hi) return timeline
            val effDelta = deltaFrames.coerceIn(lo, hi)
            if (effDelta == 0L) return timeline

            val trimmedTarget = applyHeadTrimToClip(target, effDelta, moveRecordStart = true)
            val trimmedLinked = linked?.let { applyHeadTrimToClip(it, effDelta, moveRecordStart = true) }
            val editedIds = setOfNotNull(trimmedTarget.id, trimmedLinked?.id)

            val stationary = timeline.clips.filterNot { it.id in editedIds }
            val othersCleared = if (effDelta < 0L) {
                val ranges = buildList {
                    add(Triple(target.trackType, target.trackIndex, trimmedTarget.recordStartFrame to target.recordStartFrame))
                    if (linked != null && trimmedLinked != null) {
                        add(Triple(linked.trackType, linked.trackIndex, trimmedLinked.recordStartFrame to linked.recordStartFrame))
                    }
                }
                clearRangesPreservingLinks(stationary, ranges)
            } else {
                stationary
            }
            timeline.copy(clips = othersCleared + listOfNotNull(trimmedTarget, trimmedLinked))
        }

        TrimOperation.RESIZE_END -> {
            if (target.positionLocked) return timeline
            val (loT, hiT) = tailTrimBounds(target)
            val (loL, hiL) = if (linked != null) {
                tailTrimBounds(linked)
            } else {
                -(Long.MAX_VALUE / 4) to (Long.MAX_VALUE / 4)
            }
            val lo = maxOf(loT, loL)
            val hi = minOf(hiT, hiL)
            if (lo > hi) return timeline
            val effDelta = deltaFrames.coerceIn(lo, hi)
            if (effDelta == 0L) return timeline

            val trimmedTarget = applyTailTrimToClip(target, effDelta)
            val trimmedLinked = linked?.let { applyTailTrimToClip(it, effDelta) }
            val editedIds = setOfNotNull(trimmedTarget.id, trimmedLinked?.id)

            val stationary = timeline.clips.filterNot { it.id in editedIds }
            val othersCleared = if (effDelta > 0L) {
                val ranges = buildList {
                    add(Triple(target.trackType, target.trackIndex, target.recordEndFrame to trimmedTarget.recordEndFrame))
                    if (linked != null && trimmedLinked != null) {
                        add(Triple(linked.trackType, linked.trackIndex, linked.recordEndFrame to trimmedLinked.recordEndFrame))
                    }
                }
                clearRangesPreservingLinks(stationary, ranges)
            } else {
                stationary
            }
            timeline.copy(clips = othersCleared + listOfNotNull(trimmedTarget, trimmedLinked))
        }

        TrimOperation.RIPPLE_START -> {
            if (target.positionLocked) return timeline
            val (loT, hiT) = headTrimBounds(target, clampTimelineZero = false)
            val (loL, hiL) = if (linked != null) {
                headTrimBounds(linked, clampTimelineZero = false)
            } else {
                -(Long.MAX_VALUE / 4) to (Long.MAX_VALUE / 4)
            }
            val lo = maxOf(loT, loL)
            val hi = minOf(hiT, hiL)
            if (lo > hi) return timeline
            val effDelta = deltaFrames.coerceIn(lo, hi)
            if (effDelta == 0L) return timeline

            val oldEndT = target.recordEndFrame
            val trimmedTarget = applyHeadTrimToClip(target, effDelta, moveRecordStart = false)
            val oldEndL = linked?.recordEndFrame
            val trimmedLinked = linked?.let { applyHeadTrimToClip(it, effDelta, moveRecordStart = false) }
            val rippleShift = -effDelta

            val editedIds = setOfNotNull(trimmedTarget.id, trimmedLinked?.id)
            val editedPivots = buildMap {
                put(target.trackType to target.trackIndex, oldEndT to trimmedTarget.recordEndFrame)
                if (linked != null && trimmedLinked != null && oldEndL != null) {
                    put(linked.trackType to linked.trackIndex, oldEndL to trimmedLinked.recordEndFrame)
                }
            }
            val preTrimmed = timeline.clips.map { c ->
                when (c.id) {
                    trimmedTarget.id -> trimmedTarget
                    trimmedLinked?.id -> trimmedLinked
                    else -> c
                }
            }
            val shiftedClips = shiftDownstreamClipsForMultiTrim(
                clips = preTrimmed,
                trackMap = trackMap,
                editedClipIds = editedIds,
                editedPivotsByTrack = editedPivots,
                defaultPivotFrame = oldEndT,
                shiftFrames = rippleShift
            )
            timeline.copy(clips = shiftedClips)
        }

        TrimOperation.RIPPLE_END -> {
            if (target.positionLocked) return timeline
            val (loT, hiT) = tailTrimBounds(target)
            val (loL, hiL) = if (linked != null) {
                tailTrimBounds(linked)
            } else {
                -(Long.MAX_VALUE / 4) to (Long.MAX_VALUE / 4)
            }
            val lo = maxOf(loT, loL)
            val hi = minOf(hiT, hiL)
            if (lo > hi) return timeline
            val effDelta = deltaFrames.coerceIn(lo, hi)
            if (effDelta == 0L) return timeline

            val oldEndT = target.recordEndFrame
            val trimmedTarget = applyTailTrimToClip(target, effDelta)
            val oldEndL = linked?.recordEndFrame
            val trimmedLinked = linked?.let { applyTailTrimToClip(it, effDelta) }

            val editedIds = setOfNotNull(trimmedTarget.id, trimmedLinked?.id)
            val editedPivots = buildMap {
                put(target.trackType to target.trackIndex, oldEndT to trimmedTarget.recordEndFrame)
                if (linked != null && trimmedLinked != null && oldEndL != null) {
                    put(linked.trackType to linked.trackIndex, oldEndL to trimmedLinked.recordEndFrame)
                }
            }
            val preTrimmed = timeline.clips.map { c ->
                when (c.id) {
                    trimmedTarget.id -> trimmedTarget
                    trimmedLinked?.id -> trimmedLinked
                    else -> c
                }
            }
            val shiftedClips = shiftDownstreamClipsForMultiTrim(
                clips = preTrimmed,
                trackMap = trackMap,
                editedClipIds = editedIds,
                editedPivotsByTrack = editedPivots,
                defaultPivotFrame = oldEndT,
                shiftFrames = effDelta
            )
            timeline.copy(clips = shiftedClips)
        }

        TrimOperation.ROLL -> {
            val sameTrackClips = timeline.clips
                .filter { it.trackType == target.trackType && it.trackIndex == target.trackIndex }
                .sortedBy { it.recordStartFrame }

            // Prefer rolling target's outgoing tail against abutting next clip; else incoming head against abutting prev clip.
            val nextAbutting = sameTrackClips.firstOrNull { it.id != target.id && it.recordStartFrame == target.recordEndFrame }
            val prevAbutting = sameTrackClips.lastOrNull { it.id != target.id && it.recordEndFrame == target.recordStartFrame }

            val (outgoing, incoming, rollingOutgoingOfTarget) = when {
                nextAbutting != null -> Triple(target, nextAbutting, true)
                prevAbutting != null -> Triple(prevAbutting, target, false)
                else -> return timeline
            }
            if (outgoing.positionLocked || incoming.positionLocked) return timeline

            val (loOutT, hiOutT) = tailTrimBounds(outgoing)
            val (loInT, hiInT) = headTrimBounds(incoming, clampTimelineZero = true)
            var minDelta = maxOf(loOutT, loInT)
            var maxDelta = minOf(hiOutT, hiInT)

            var outL: TimelineClip? = null
            var inL: TimelineClip? = null
            if (trimLinked) {
                val cutFrame = outgoing.recordEndFrame
                val directOutL = outgoing.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid } }
                val directInL = incoming.linkedClipId?.let { lid -> timeline.clips.firstOrNull { it.id == lid } }
                val linkedSpansAcrossCut = (directOutL != null && directOutL.recordStartFrame < cutFrame && directOutL.recordEndFrame > cutFrame) ||
                    (directInL != null && directInL.recordStartFrame < cutFrame && directInL.recordEndFrame > cutFrame) ||
                    (directOutL != null && directOutL.id == directInL?.id)

                if (!linkedSpansAcrossCut && (directOutL != null || directInL != null)) {
                    val refClip = if (rollingOutgoingOfTarget) (directOutL ?: directInL!!) else (directInL ?: directOutL!!)
                    val linkedTrackClips = timeline.clips
                        .filter { it.trackType == refClip.trackType && it.trackIndex == refClip.trackIndex }
                        .sortedBy { it.recordStartFrame }

                    val candOutL = (directOutL ?: directInL?.let { il ->
                        linkedTrackClips.lastOrNull { it.id != il.id && it.recordEndFrame == il.recordStartFrame }
                    })?.takeIf { it.recordEndFrame == outgoing.recordEndFrame }

                    val candInL = (directInL ?: directOutL?.let { ol ->
                        linkedTrackClips.firstOrNull { it.id != ol.id && it.recordStartFrame == ol.recordEndFrame }
                    })?.takeIf { it.recordStartFrame == incoming.recordStartFrame }

                    if (candOutL != null && (candOutL.positionLocked || trackMap[candOutL.trackType to candOutL.trackIndex]?.isLocked == true)) {
                        return timeline
                    }
                    if (candInL != null && (candInL.positionLocked || trackMap[candInL.trackType to candInL.trackIndex]?.isLocked == true)) {
                        return timeline
                    }
                    outL = candOutL
                    inL = candInL

                    if (outL != null) {
                        val (loOL, hiOL) = tailTrimBounds(outL)
                        minDelta = maxOf(minDelta, loOL)
                        maxDelta = minOf(maxDelta, hiOL)
                        if (inL == null) {
                            val nextAfterGap = linkedTrackClips.firstOrNull {
                                it.id != outL.id && it.recordStartFrame >= outL.recordEndFrame
                            }
                            if (nextAfterGap != null) {
                                maxDelta = minOf(maxDelta, nextAfterGap.recordStartFrame - outL.recordEndFrame)
                            }
                        }
                    }
                    if (inL != null) {
                        val (loIL, hiIL) = headTrimBounds(inL, clampTimelineZero = true)
                        minDelta = maxOf(minDelta, loIL)
                        maxDelta = minOf(maxDelta, hiIL)
                        if (outL == null) {
                            val prevBeforeGap = linkedTrackClips.lastOrNull {
                                it.id != inL.id && it.recordEndFrame <= inL.recordStartFrame
                            }
                            if (prevBeforeGap != null) {
                                minDelta = maxOf(minDelta, prevBeforeGap.recordEndFrame - inL.recordStartFrame)
                            }
                        }
                    }
                }
            }

            if (minDelta > maxDelta) return timeline
            val effDelta = deltaFrames.coerceIn(minDelta, maxDelta)
            if (effDelta == 0L) return timeline

            val newOut = applyTailTrimToClip(outgoing, effDelta)
            val newIn = applyHeadTrimToClip(incoming, effDelta, moveRecordStart = true)
            val newOutL = outL?.let { applyTailTrimToClip(it, effDelta) }
            val newInL = inL?.let { applyHeadTrimToClip(it, effDelta, moveRecordStart = true) }

            timeline.copy(
                clips = timeline.clips.map { c ->
                    when (c.id) {
                        newOut.id -> newOut
                        newIn.id -> newIn
                        newOutL?.id -> newOutL
                        newInL?.id -> newInL
                        else -> c
                    }
                }
            )
        }

        TrimOperation.SLIP -> {
            val (loT, hiT) = slipDeltaBounds(target)
            val (loL, hiL) = if (linked != null) {
                slipDeltaBounds(linked)
            } else {
                -(Long.MAX_VALUE / 4) to (Long.MAX_VALUE / 4)
            }
            val lo = maxOf(loT, loL)
            val hi = minOf(hiT, hiL)
            if (lo > hi) return timeline
            val effDelta = deltaFrames.coerceIn(lo, hi)
            if (effDelta == 0L) return timeline

            val slippedTarget = applySlipToClip(target, effDelta)
            val slippedLinked = linked?.let { applySlipToClip(it, effDelta) }
            if (slippedTarget.sourceStartFrame == target.sourceStartFrame &&
                (linked == null || slippedLinked?.sourceStartFrame == linked.sourceStartFrame)
            ) {
                return timeline
            }
            timeline.copy(
                clips = timeline.clips.map { c ->
                    when (c.id) {
                        slippedTarget.id -> slippedTarget
                        slippedLinked?.id -> slippedLinked
                        else -> c
                    }
                }
            )
        }

        TrimOperation.SLIDE -> {
            val planT = computeSlidePlanForClip(timeline, target) ?: return timeline
            val planL = if (linked != null) {
                computeSlidePlanForClip(timeline, linked) ?: return timeline
            } else null

            val lo = if (planL != null) maxOf(planT.minDelta, planL.minDelta) else planT.minDelta
            val hi = if (planL != null) minOf(planT.maxDelta, planL.maxDelta) else planT.maxDelta
            if (lo > hi) return timeline
            val effDelta = deltaFrames.coerceIn(lo, hi)
            if (effDelta == 0L) return timeline

            val replacements = HashMap<String, TimelineClip>(6)
            fun recordPlanUpdates(plan: SlideTrackPlan) {
                replacements[plan.target.id] = plan.target.copy(recordStartFrame = plan.target.recordStartFrame + effDelta)
                if (plan.prevAbuts && plan.prevClip != null) {
                    replacements[plan.prevClip.id] = applyTailTrimToClip(plan.prevClip, effDelta)
                }
                if (plan.nextAbuts && plan.nextClip != null) {
                    replacements[plan.nextClip.id] = applyHeadTrimToClip(plan.nextClip, effDelta, moveRecordStart = true)
                }
            }
            recordPlanUpdates(planT)
            if (planL != null) recordPlanUpdates(planL)

            timeline.copy(clips = timeline.clips.map { c -> replacements[c.id] ?: c })
        }
    }
}

/**
 * Rolls the shared cut seam between an outgoing clip's tail and an abutting incoming clip's head by
 * [deltaFrames] with zero net timeline duration change.
 *
 * 日本語: 隣接する先行クリップ末尾と後続クリップ先頭の編集点を、タイムライン全体の尺を変えずに [deltaFrames] だけロール移動します。
 */
internal fun TimelineEditEngine.rollTrimImpl(
    timeline: TimelineModel,
    clipId: String,
    deltaFrames: Long,
    rollIncomingEdge: Boolean,
    trimLinked: Boolean
): TimelineModel {
    if (deltaFrames == 0L) return timeline
    val target = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    if (rollIncomingEdge) {
        val prev = timeline.clips.lastOrNull {
            it.trackType == target.trackType &&
                it.trackIndex == target.trackIndex &&
                it.recordEndFrame == target.recordStartFrame
        }
        if (prev == null) {
            return trimClip(timeline, clipId, TrimOperation.RESIZE_START, deltaFrames, trimLinked = trimLinked)
        }
        return trimClip(timeline, prev.id, TrimOperation.ROLL, deltaFrames, trimLinked = trimLinked)
    }
    return trimClip(timeline, clipId, TrimOperation.ROLL, deltaFrames, trimLinked = trimLinked)
}

/**
 * Slips the internal source In/Out window of [clipId] by [deltaFrames] while keeping its timeline
 * `recordStartFrame` and `durationFrames` unchanged.
 *
 * 日本語: タイムライン上の配置位置と尺を固定したまま、クリップ内部で使用するソース開始/終了範囲のみをスリップ移動します。
 */
internal fun TimelineEditEngine.slipClipImpl(
    timeline: TimelineModel,
    clipId: String,
    deltaFrames: Long,
    trimLinked: Boolean
): TimelineModel {
    return trimClip(timeline, clipId, TrimOperation.SLIP, deltaFrames, trimLinked = trimLinked)
}

/**
 * Slides [clipId] horizontally by [deltaFrames] between its previous and next neighbors on the same track,
 * inversely trimming abutting neighbor tails/heads so surrounding timeline timing stays locked.
 *
 * 日本語: 前後の隣接クリップの末尾・先頭を逆方向にトリムしながら、対象クリップを同一トラック上でスライド移動します。
 */
internal fun TimelineEditEngine.slideClipImpl(
    timeline: TimelineModel,
    clipId: String,
    deltaFrames: Long,
    trimLinked: Boolean
): TimelineModel {
    return trimClip(timeline, clipId, TrimOperation.SLIDE, deltaFrames, trimLinked = trimLinked)
}

/**
 * Retimes [clipId] (and its linked V/A counterpart when [retimeLinked] == true) to [newSpeedPercent],
 * rescaling `durationFrames` inversely so the clip plays the exact same source range at the new speed!
 *
 * 日本語: クリップの再生速度を [newSpeedPercent] に変更し、同一ソース範囲を再生するようタイムライン尺を逆比例で再計算します
 * ([rippleTimeline] 有効時は尺の変化分だけ後続クリップをリップル移動します)。
 */
internal fun TimelineEditEngine.retimeClipImpl(
    timeline: TimelineModel,
    clipId: String,
    newSpeedPercent: Float,
    reverseSpeed: Boolean?,
    rippleTimeline: Boolean,
    retimeLinked: Boolean
): TimelineModel {
    val target = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    if (trackMap[target.trackType to target.trackIndex]?.isLocked == true) return timeline

    val rawSpeed = newSpeedPercent.takeIf { it.isFinite() } ?: 100f
    if (rawSpeed <= 0.001f) {
        val nextReverse = reverseSpeed ?: target.properties.reverseSpeed
        val linkedId = if (retimeLinked) target.linkedClipId else null
        return timeline.copy(
            clips = timeline.clips.map { c ->
                if (c.id == target.id || (linkedId != null && c.id == linkedId)) {
                    c.copy(
                        speedPoints = listOf(SpeedPoint(0L, 0f, false)),
                        properties = c.properties.copy(speedPercent = 0f, reverseSpeed = nextReverse)
                    )
                } else c
            }
        )
    }

    val clampedSpeed = rawSpeed.coerceIn(0.1f, 10000f)
    val rawIntegrated = target.integrateSpeedOffsetFrames(target.durationFrames.toDouble())
    val sourceConsumed = if (rawIntegrated > 0.001) {
        rawIntegrated.coerceAtLeast(1.0)
    } else {
        target.durationFrames.coerceAtLeast(1L).toDouble()
    }
    val newDuration = (sourceConsumed / (clampedSpeed / 100.0)).roundToLong().coerceAtLeast(1L)
    val deltaDur = newDuration - target.durationFrames
    val nextReverse = reverseSpeed ?: target.properties.reverseSpeed

    val linkedOrig = if (retimeLinked && target.linkedClipId != null) {
        timeline.clips.firstOrNull { it.id == target.linkedClipId }?.takeIf {
            trackMap[it.trackType to it.trackIndex]?.isLocked != true && !it.positionLocked
        }
    } else null
    val linkedId = linkedOrig?.id
    val durationRatio = newDuration.toDouble() / target.durationFrames.coerceAtLeast(1L).toDouble()
    var updatedClips = timeline.clips.map { c ->
        when (c.id) {
            target.id -> c.copy(
                durationFrames = newDuration,
                speedPoints = emptyList(),
                properties = c.properties.copy(
                    speedPercent = clampedSpeed,
                    reverseSpeed = nextReverse
                )
            )
            linkedId -> {
                val nextLinkedDur = if (c.durationFrames == target.durationFrames) {
                    newDuration
                } else {
                    (c.durationFrames * durationRatio).roundToLong().coerceAtLeast(1L)
                }
                c.copy(
                    durationFrames = nextLinkedDur,
                    speedPoints = emptyList(),
                    properties = c.properties.copy(
                        speedPercent = clampedSpeed,
                        reverseSpeed = nextReverse
                    )
                )
            }
            else -> c
        }
    }

    if (!rippleTimeline && deltaDur > 0L) {
        val newEnd = target.recordStartFrame + newDuration
        val movingIds = setOfNotNull(target.id, linkedId)
        val stationary = updatedClips.filterNot { it.id in movingIds }
        val linkedUpdated = linkedId?.let { id -> updatedClips.firstOrNull { it.id == id } }
        val clearRanges = buildList {
            add(Triple(target.trackType, target.trackIndex, target.recordEndFrame to newEnd))
            if (linkedOrig != null && linkedUpdated != null) {
                add(Triple(linkedUpdated.trackType, linkedUpdated.trackIndex, linkedOrig.recordEndFrame to linkedUpdated.recordEndFrame))
            }
        }
        val cleared = clearRangesPreservingLinks(stationary, clearRanges)
        updatedClips = cleared + updatedClips.filter { it.id in movingIds }
    } else if (rippleTimeline && deltaDur != 0L) {
        val linkedUpdated = linkedId?.let { id -> updatedClips.firstOrNull { it.id == id } }
        val editedPivots = buildMap {
            put(target.trackType to target.trackIndex, target.recordEndFrame to (target.recordStartFrame + newDuration))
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

/**
 * Smart cut-point transition placement:
 * Prefers placing [transition] at a real 2-clip abutting cut point closest to `targetCutFrameOverride`
 * or `timeline.playheadFrame` (or on the selected clip's nearest cut boundary) instead of blindly attaching to frame 0!
 *
 * 日本語: 再生ヘッドまたは指定カット位置に最も近い有効な2クリップ隣接編集点を自動検出し、トランジションをスマート配置します。
 */
internal fun TimelineEditEngine.applyTransitionSmartImpl(
    timeline: TimelineModel,
    transition: TransitionSpec,
    targetTrackType: TrackType,
    selectedClipIds: Set<String>,
    targetCutFrameOverride: Long?,
    targetTrackIndexOverride: Int?,
    trimIfInsufficientHandles: Boolean,
    linkedSelection: Boolean
): TimelineModel {
    return applyTransitionSmartInternal(
        timeline = timeline,
        transition = transition,
        desiredType = targetTrackType,
        selectedClipIds = if (targetCutFrameOverride != null) emptySet() else selectedClipIds,
        anchorFrame = targetCutFrameOverride ?: timeline.playheadFrame,
        targetTrackIndexOverride = targetTrackIndexOverride,
        forceAnchorOverride = targetCutFrameOverride != null,
        trimIfInsufficientHandles = trimIfInsufficientHandles,
        linkedSelection = linkedSelection
    )
}

internal fun TimelineEditEngine.applyTransitionSmartImpl(
    timeline: TimelineModel,
    transition: TransitionSpec,
    selectedClipIds: Set<String>,
    playheadFrame: Long,
    audioTransition: Boolean,
    trimIfInsufficientHandles: Boolean,
    linkedSelection: Boolean
): TimelineModel {
    return applyTransitionSmartInternal(
        timeline = timeline,
        transition = transition,
        desiredType = if (audioTransition) TrackType.AUDIO else TrackType.VIDEO,
        selectedClipIds = selectedClipIds,
        anchorFrame = playheadFrame,
        targetTrackIndexOverride = null,
        forceAnchorOverride = false,
        trimIfInsufficientHandles = trimIfInsufficientHandles,
        linkedSelection = linkedSelection
    )
}

internal fun TimelineEditEngine.applyTransitionSmartInternal(
    timeline: TimelineModel,
    transition: TransitionSpec,
    desiredType: TrackType,
    selectedClipIds: Set<String>,
    anchorFrame: Long,
    targetTrackIndexOverride: Int?,
    forceAnchorOverride: Boolean,
    trimIfInsufficientHandles: Boolean = false,
    linkedSelection: Boolean = true
): TimelineModel {
    val unlockedTracks = timeline.tracks
        .filter {
            it.type == desiredType &&
                !it.isLocked &&
                (targetTrackIndexOverride == null || it.index == targetTrackIndexOverride)
        }
        .map { it.index }
        .toSet()
    if (unlockedTracks.isEmpty()) return timeline

    val candidateClips = timeline.clips
        .filter { it.trackType == desiredType && it.trackIndex in unlockedTracks }
        .sortedWith(compareBy<TimelineClip> { it.trackIndex }.thenBy { it.recordStartFrame })
    if (candidateClips.isEmpty()) return timeline

    data class AbuttingCut(val outgoing: TimelineClip, val incoming: TimelineClip, val cutFrame: Long)
    val cuts = ArrayList<AbuttingCut>()
    val byTrack = candidateClips.groupBy { it.trackIndex }
    for ((_, trkClips) in byTrack) {
        val sorted = trkClips.sortedBy { it.recordStartFrame }
        for (i in 0 until sorted.size - 1) {
            val outClip = sorted[i]
            val inClip = sorted[i + 1]
            if (abs(inClip.recordStartFrame - outClip.recordEndFrame) <= 1L) {
                cuts.add(AbuttingCut(outClip, inClip, inClip.recordStartFrame))
            }
        }
    }

    val selectedSet = if (selectedClipIds.isEmpty()) emptySet() else {
        val direct = timeline.clips.filter { it.id in selectedClipIds }
        (direct.map { it.id } + direct.mapNotNull { it.linkedClipId }).toSet()
    }

    val normalizedAlignment = transition.alignment.ifBlank { "Center" }

    val chosenCut = if (forceAnchorOverride) {
        cuts.minByOrNull { abs(it.cutFrame - anchorFrame) }
            ?.takeIf { cuts.size == 1 || abs(it.cutFrame - anchorFrame) <= 240L }
    } else {
        cuts
            .filter { selectedSet.isEmpty() || it.outgoing.id in selectedSet || it.incoming.id in selectedSet }
            .minByOrNull { abs(it.cutFrame - anchorFrame) }
            ?: cuts.minByOrNull { abs(it.cutFrame - anchorFrame) }
    }

    if (chosenCut != null && (forceAnchorOverride || selectedSet.isNotEmpty() || abs(chosenCut.cutFrame - anchorFrame) <= 240L || cuts.size == 1)) {
        fun isFiniteMediaClip(c: TimelineClip): Boolean =
            c.generatorType == null &&
                c.mediaPoolItemId != null &&
                c.sourceMaxFrames < 1_000_000L &&
                !(c.sourceStartFrame == 0L && c.sourceMaxFrames >= maxOf(2400L, c.durationFrames * 8L))

        val alignLower = normalizedAlignment.trim().lowercase()
        val outFinite = isFiniteMediaClip(chosenCut.outgoing)
        val inFinite = isFiniteMediaClip(chosenCut.incoming)
        val outAvail = if (outFinite) {
            (chosenCut.outgoing.sourceMaxFrames - (chosenCut.outgoing.sourceStartFrame + chosenCut.outgoing.durationFrames))
                .coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE / 4L
        }
        val inAvail = if (inFinite) {
            chosenCut.incoming.sourceStartFrame.coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE / 4L
        }

        val maxAllowedDur = if (trimIfInsufficientHandles) {
            when {
                alignLower == "left" || alignLower.startsWith("start") -> {
                    val maxOut = if (outFinite) ((chosenCut.outgoing.durationFrames + outAvail) / 2L) else chosenCut.outgoing.durationFrames
                    maxOf(2L, minOf(maxOut, chosenCut.incoming.durationFrames))
                }
                alignLower == "right" || alignLower.startsWith("end") -> {
                    val maxIn = if (inFinite) ((chosenCut.incoming.durationFrames + inAvail) / 2L) else chosenCut.incoming.durationFrames
                    maxOf(2L, minOf(chosenCut.outgoing.durationFrames, maxIn))
                }
                else -> {
                    val maxOutHalf = if (outFinite) ((chosenCut.outgoing.durationFrames + outAvail) / 2L) else (chosenCut.outgoing.durationFrames / 2L)
                    val maxInHalf = if (inFinite) ((chosenCut.incoming.durationFrames + inAvail) / 2L) else (chosenCut.incoming.durationFrames / 2L)
                    maxOf(2L, minOf(maxOutHalf, maxInHalf).coerceAtLeast(1L) * 2L)
                }
            }
        } else {
            maxOf(2L, minOf(chosenCut.outgoing.durationFrames, chosenCut.incoming.durationFrames))
        }

        val safeDur = transition.durationFrames
            .coerceAtLeast(2L)
            .coerceAtMost(maxAllowedDur)
        val clampedSpec = transition.copy(durationFrames = safeDur, alignment = normalizedAlignment)
        val linkedAudioOutId = if (desiredType == TrackType.VIDEO) chosenCut.outgoing.linkedClipId else null
        val linkedAudioInId = if (desiredType == TrackType.VIDEO) chosenCut.incoming.linkedClipId else null
        val applyCompanionAudio = linkedSelection && linkedAudioOutId != null && linkedAudioInId != null
        val companionAudioSpec = TransitionSpec(
            type = "Cross Fade 0 dB",
            durationFrames = safeDur,
            alignment = clampedSpec.alignment
        )

        val inHeadNeeded = when {
            alignLower == "left" || alignLower.startsWith("start") -> 0L
            alignLower == "right" || alignLower.startsWith("end") -> safeDur
            else -> safeDur / 2L
        }
        val outTailNeeded = when {
            alignLower == "left" || alignLower.startsWith("start") -> safeDur
            alignLower == "right" || alignLower.startsWith("end") -> 0L
            else -> safeDur - (safeDur / 2L)
        }
        val trimOutTail = if (trimIfInsufficientHandles && outFinite) {
            (outTailNeeded - outAvail).coerceAtLeast(0L).coerceAtMost((chosenCut.outgoing.durationFrames - 2L).coerceAtLeast(0L))
        } else 0L
        val trimInHead = if (trimIfInsufficientHandles && inFinite) {
            (inHeadNeeded - inAvail).coerceAtLeast(0L).coerceAtMost((chosenCut.incoming.durationFrames - 2L).coerceAtLeast(0L))
        } else 0L
        val totalRippleShift = trimOutTail + trimInHead

        if (totalRippleShift > 0L) {
            val trackMap = timeline.tracks.associateBy { it.type to it.index }
            val cutTrackKey = chosenCut.incoming.trackType to chosenCut.incoming.trackIndex
            val companionTrackKey = if (applyCompanionAudio) {
                timeline.clips.firstOrNull { it.id == linkedAudioInId }?.let { it.trackType to it.trackIndex }
            } else null
            val downstreamPivot = chosenCut.incoming.recordEndFrame
            val byTrack = timeline.clips.groupBy { it.trackType to it.trackIndex }
            val updatedClips = ArrayList<TimelineClip>(timeline.clips.size)
            for ((trkKey, trkClips) in byTrack) {
                val trk = trackMap[trkKey]
                val canShiftDownstream = trk != null && !trk.isLocked && trk.type != TrackType.SUBTITLE &&
                    (trkKey == cutTrackKey || trkKey == companionTrackKey || trk.isSyncLocked)
                val sorted = trkClips.sortedBy { it.recordStartFrame }
                var prevEnd = 0L
                for (c in sorted) {
                    val nextClip = when {
                        c.id == chosenCut.outgoing.id -> c.copy(
                            durationFrames = (c.durationFrames - trimOutTail).coerceAtLeast(2L),
                            endTransition = null
                        )
                        c.id == chosenCut.incoming.id -> c.copy(
                            recordStartFrame = (c.recordStartFrame - trimOutTail).coerceAtLeast(prevEnd),
                            durationFrames = (c.durationFrames - trimInHead).coerceAtLeast(2L),
                            sourceStartFrame = c.sourceStartFrame + trimInHead,
                            startTransition = clampedSpec
                        )
                        applyCompanionAudio && c.id == linkedAudioOutId -> c.copy(
                            durationFrames = (c.durationFrames - trimOutTail).coerceAtLeast(2L),
                            endTransition = null
                        )
                        applyCompanionAudio && c.id == linkedAudioInId -> c.copy(
                            recordStartFrame = (c.recordStartFrame - trimOutTail).coerceAtLeast(prevEnd),
                            durationFrames = (c.durationFrames - trimInHead).coerceAtLeast(2L),
                            sourceStartFrame = c.sourceStartFrame + trimInHead,
                            startTransition = c.startTransition ?: companionAudioSpec
                        )
                        canShiftDownstream && c.recordStartFrame >= downstreamPivot && !c.positionLocked -> c.copy(
                            recordStartFrame = (c.recordStartFrame - totalRippleShift).coerceAtLeast(prevEnd)
                        )
                        else -> c
                    }
                    updatedClips.add(nextClip)
                    prevEnd = maxOf(prevEnd, nextClip.recordEndFrame)
                }
            }
            val shiftedPlayhead = when {
                timeline.playheadFrame >= downstreamPivot ->
                    (timeline.playheadFrame - totalRippleShift).coerceAtLeast(chosenCut.outgoing.recordStartFrame)
                timeline.playheadFrame >= chosenCut.cutFrame ->
                    (timeline.playheadFrame - trimOutTail).coerceAtLeast(chosenCut.outgoing.recordStartFrame)
                else -> timeline.playheadFrame
            }
            return timeline.copy(clips = updatedClips, playheadFrame = shiftedPlayhead)
        }

        return timeline.copy(
            clips = timeline.clips.map { c ->
                when {
                    c.id == chosenCut.outgoing.id -> c.copy(endTransition = null)
                    c.id == chosenCut.incoming.id -> c.copy(startTransition = clampedSpec)
                    applyCompanionAudio && c.id == linkedAudioOutId -> c.copy(endTransition = null)
                    applyCompanionAudio && c.id == linkedAudioInId && c.startTransition == null ->
                        c.copy(startTransition = companionAudioSpec)
                    else -> c
                }
            }
        )
    }

    val fallbackClip = candidateClips
        .filter { selectedSet.isEmpty() || it.id in selectedSet }
        .minByOrNull { minOf(abs(anchorFrame - it.recordStartFrame), abs(anchorFrame - it.recordEndFrame)) }
        ?: candidateClips.minByOrNull { minOf(abs(anchorFrame - it.recordStartFrame), abs(anchorFrame - it.recordEndFrame)) }
        ?: return timeline

    val safeDur = transition.durationFrames.coerceAtLeast(2L).coerceAtMost(fallbackClip.durationFrames.coerceAtLeast(2L))
    val clampedSpec = transition.copy(durationFrames = safeDur, alignment = normalizedAlignment)
    val distToStart = abs(anchorFrame - fallbackClip.recordStartFrame)
    val distToEnd = abs(anchorFrame - fallbackClip.recordEndFrame)
    val applyToStart = distToStart <= distToEnd
    return timeline.copy(
        clips = timeline.clips.map { c ->
            if (c.id == fallbackClip.id) {
                if (applyToStart) c.copy(startTransition = clampedSpec) else c.copy(endTransition = clampedSpec)
            } else {
                c
            }
        }
    )
}

/**
 * Removes any transition overlapping [cutFrame] on [trackType]/[trackIndex] (plus linked V/A transitions).
 *
 * 日本語: 指定された編集点フレーム ([cutFrame]) 上のトランジション (およびリンクされたペア側のトランジション) を削除します。
 */
internal fun TimelineEditEngine.removeTransitionAtFrameImpl(
    timeline: TimelineModel,
    cutFrame: Long,
    trackType: TrackType,
    trackIndex: Int?
): TimelineModel {
    val unlockedIndices = timeline.tracks
        .filter { it.type == trackType && !it.isLocked && (trackIndex == null || it.index == trackIndex) }
        .map { it.index }
        .toSet()
    if (unlockedIndices.isEmpty()) return timeline

    val linkedClearStartIds = HashSet<String>()
    val linkedClearEndIds = HashSet<String>()
    if (trackType == TrackType.VIDEO) {
        timeline.clips.forEach { clip ->
            if (clip.trackType == TrackType.VIDEO && clip.trackIndex in unlockedIndices) {
                val linkedId = clip.linkedClipId ?: return@forEach
                if (clip.startTransition != null && abs(clip.recordStartFrame - cutFrame) <= 2L) {
                    linkedClearStartIds.add(linkedId)
                }
                if (clip.endTransition != null && abs(clip.recordEndFrame - cutFrame) <= 2L) {
                    linkedClearEndIds.add(linkedId)
                }
            }
        }
    }

    return timeline.copy(
        clips = timeline.clips.map { clip ->
            if (clip.trackType == trackType && clip.trackIndex in unlockedIndices) {
                val clearStart = clip.startTransition != null && abs(clip.recordStartFrame - cutFrame) <= 2L
                val clearEnd = clip.endTransition != null && abs(clip.recordEndFrame - cutFrame) <= 2L
                if (clearStart || clearEnd) {
                    clip.copy(
                        startTransition = if (clearStart) null else clip.startTransition,
                        endTransition = if (clearEnd) null else clip.endTransition
                    )
                } else {
                    clip
                }
            } else if (clip.id in linkedClearStartIds || clip.id in linkedClearEndIds) {
                clip.copy(
                    startTransition = if (clip.id in linkedClearStartIds) null else clip.startTransition,
                    endTransition = if (clip.id in linkedClearEndIds) null else clip.endTransition
                )
            } else {
                clip
            }
        }
    )
}

/**
 * Cascades Media Pool item removal across every timeline in [project], removing all timeline clips
 * referencing [targetMediaIds] along with their linked V+A partner clips.
 * Returns the updated [ResolveProject] paired with the set of removed [TimelineClip.id]s.
 *
 * 日本語: メディアプールから削除されたアイテムを参照する全タイムライン上のクリップおよびリンクペアをプロジェクト全体から一括除去します。
 */
internal fun TimelineEditEngine.purgeMediaPoolItemsFromProjectImpl(
    project: ResolveProject,
    targetMediaIds: Set<String>
): Pair<ResolveProject, Set<String>> {
    if (targetMediaIds.isEmpty()) return project to emptySet()
    val removedClipIds = LinkedHashSet<String>()
    val updatedTimelines = project.timelines.map { tl ->
        val directIds = tl.clips
            .filter { it.mediaPoolItemId != null && it.mediaPoolItemId in targetMediaIds }
            .map { it.id }
            .toSet()
        if (directIds.isEmpty()) {
            tl
        } else {
            val forwardLinked = tl.clips
                .filter { it.id in directIds }
                .mapNotNull { it.linkedClipId }
                .toSet()
            val reverseLinked = tl.clips
                .filter { it.linkedClipId != null && it.linkedClipId in directIds }
                .map { it.id }
                .toSet()
            val purgeSet = directIds + forwardLinked + reverseLinked
            removedClipIds.addAll(purgeSet)
            val remainingClips = tl.clips
                .filterNot { it.id in purgeSet }
                .map { c ->
                    if (c.linkedClipId != null && c.linkedClipId in purgeSet) {
                        c.copy(linkedClipId = null)
                    } else {
                        c
                    }
                }
            val maxEnd = remainingClips.maxOfOrNull { it.recordEndFrame } ?: 0L
            tl.copy(
                clips = remainingClips,
                playheadFrame = tl.playheadFrame.coerceIn(0L, maxEnd)
            )
        }
    }
    val updatedProject = project.copy(
        mediaPool = project.mediaPool.filterNot { it.id in targetMediaIds },
        timelines = updatedTimelines
    )
    return updatedProject to removedClipIds
}

/**
 * Closes full-vertical gaps across Auto-Selected unlocked tracks without cutting bridging clips,
 * shifting timeline markers, In/Out marks, and playhead left by the cumulative closed gap!
 *
 * 日本語: ロックされていないオートセレクト有効トラック全体で完全に空白となっている垂直ギャップを検出し、ブリッジクリップを切断せずに前詰め削除します。
 */
internal fun TimelineEditEngine.deleteAllGapsImpl(
    timeline: TimelineModel
): TimelineModel {
    if (timeline.clips.isEmpty()) return timeline
    val unlockedTracks = timeline.tracks.filter { !it.isLocked }
    if (unlockedTracks.isEmpty()) return timeline

    val editorialAutoSelected = unlockedTracks.filter { it.isAutoSelect && it.type != TrackType.SUBTITLE }
    val activeTrackKeys = (if (editorialAutoSelected.isNotEmpty()) editorialAutoSelected else unlockedTracks)
        .map { it.type to it.index }
        .toSet()

    val activeClips = timeline.clips.filter { (it.trackType to it.trackIndex) in activeTrackKeys }
    if (activeClips.isEmpty()) return timeline

    val occupied = mergeIntervals(activeClips.map { it.recordStartFrame to it.recordEndFrame })
    if (occupied.isEmpty()) return timeline

    // Compute cumulative full-vertical gap width before each occupied island.
    val gapBeforeIsland = LongArray(occupied.size)
    var cumulativeGap = occupied[0].first.coerceAtLeast(0L)
    gapBeforeIsland[0] = cumulativeGap
    for (i in 1 until occupied.size) {
        val interIslandGap = (occupied[i].first - occupied[i - 1].second).coerceAtLeast(0L)
        cumulativeGap += interIslandGap
        gapBeforeIsland[i] = cumulativeGap
    }
    if (cumulativeGap == 0L) return timeline

    fun mapShiftedFrame(frame: Long): Long {
        if (frame <= 0L) return 0L
        for (i in occupied.indices) {
            val (islStart, islEnd) = occupied[i]
            if (frame < islStart) {
                return if (i == 0) 0L else (occupied[i - 1].second - gapBeforeIsland[i - 1]).coerceAtLeast(0L)
            }
            if (frame <= islEnd) {
                return (frame - gapBeforeIsland[i]).coerceAtLeast(0L)
            }
        }
        return (frame - gapBeforeIsland.last()).coerceAtLeast(0L)
    }

    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    val updatedClips = timeline.clips.map { clip ->
        val trk = trackMap[clip.trackType to clip.trackIndex]
        val canShift = trk != null && !trk.isLocked && !clip.positionLocked &&
            ((clip.trackType to clip.trackIndex) in activeTrackKeys || trk.isSyncLocked)
        if (!canShift) return@map clip

        var shiftLeft = 0L
        for (i in occupied.indices) {
            val (islStart, islEnd) = occupied[i]
            if (clip.recordStartFrame >= islStart) {
                shiftLeft = gapBeforeIsland[i]
                if (clip.recordStartFrame < islEnd) break
            } else {
                val prevEnd = if (i == 0) 0L else occupied[i - 1].second - gapBeforeIsland[i - 1]
                val rawShifted = (clip.recordStartFrame - shiftLeft).coerceAtLeast(prevEnd)
                return@map clip.copy(recordStartFrame = rawShifted)
            }
        }
        clip.copy(recordStartFrame = (clip.recordStartFrame - shiftLeft).coerceAtLeast(0L))
    }

    val shiftedMarkers = timeline.markers
        .map { m -> m.copy(frameId = mapShiftedFrame(m.frameId)) }
        .distinctBy { it.frameId }
        .sortedBy { it.frameId }
    val shiftedMarkIn = timeline.markInFrame?.let(::mapShiftedFrame)
    val shiftedMarkOut = timeline.markOutFrame?.let(::mapShiftedFrame)
        ?.takeIf { shiftedMarkIn == null || it > shiftedMarkIn }

    return timeline.copy(
        clips = updatedClips,
        markers = shiftedMarkers,
        markInFrame = shiftedMarkIn,
        markOutFrame = shiftedMarkOut,
        playheadFrame = mapShiftedFrame(timeline.playheadFrame)
    )
}

/**
 * Detects an empty gap `[gapStartFrame, gapEndFrame)` at [frame] on `(trackType, trackIndex)` bounded by
 * frame `0` (or the previous clip's end) and the next downstream clip's start.
 *
 * 日本語: 指定トラック・フレーム位置に存在する空白ギャップ区間 `[gapStartFrame, gapEndFrame)` を検出します
 * (後続クリップが存在しない末尾以降の空白は対象外とします)。
 */
internal fun TimelineEditEngine.findGapAtFrameImpl(
    timeline: TimelineModel,
    trackType: TrackType,
    trackIndex: Int,
    frame: Long
): SelectedTimelineGap? {
    if (frame < 0L) return null
    val trackClips = timeline.clips
        .filter { it.trackType == trackType && it.trackIndex == trackIndex }
        .sortedBy { it.recordStartFrame }
    if (trackClips.any { frame >= it.recordStartFrame && frame < it.recordEndFrame }) {
        return null
    }

    val nextOnTrack = trackClips.firstOrNull { it.recordStartFrame > frame }
    val nextAcrossTracks = timeline.clips
        .filter { it.recordStartFrame > frame }
        .minByOrNull { it.recordStartFrame }
    if (nextOnTrack == null && nextAcrossTracks == null) return null

    val startFrame = trackClips.lastOrNull { it.recordEndFrame <= frame }?.recordEndFrame ?: 0L
    val endFrame = nextOnTrack?.recordStartFrame ?: nextAcrossTracks!!.recordStartFrame
    return if (endFrame > startFrame) {
        SelectedTimelineGap(
            trackType = trackType,
            trackIndex = trackIndex,
            startFrame = startFrame,
            endFrame = endFrame
        )
    } else {
        null
    }
}

/**
 * Ripple-deletes [gap] by shifting downstream clips left by `gap.durationFrames` on the target track and
 * all unlocked `isSyncLocked` tracks without cutting bridging clips on other tracks.
 *
 * 日本語: 選択されたギャップ ([gap]) をリップル削除し、対象トラックおよびシンクロック有効トラックの後続クリップ・マーカー・In/Out点を前詰めします。
 */
internal fun TimelineEditEngine.rippleDeleteGapImpl(
    timeline: TimelineModel,
    gap: SelectedTimelineGap
): TimelineModel {
    val gapDur = gap.durationFrames
    if (gapDur <= 0L) return timeline
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    val targetTrack = trackMap[gap.trackType to gap.trackIndex]
    if (targetTrack == null || targetTrack.isLocked) return timeline

    val syncTracks = timeline.tracks.filter {
        !it.isLocked &&
            it.type != TrackType.SUBTITLE &&
            (it.isSyncLocked || (it.type == gap.trackType && it.index == gap.trackIndex))
    }

    fun maxTrackShiftBeforeGapEnd(tType: TrackType, tIdx: Int): Long {
        val blockingEnd = timeline.clips
            .filter { it.trackType == tType && it.trackIndex == tIdx && it.recordStartFrame < gap.endFrame }
            .maxOfOrNull { it.recordEndFrame } ?: 0L
        return (gap.endFrame - blockingEnd).coerceIn(0L, gapDur)
    }

    val minAcrossSync = syncTracks.minOfOrNull { maxTrackShiftBeforeGapEnd(it.type, it.index) } ?: gapDur

    fun shiftFrameAcrossGap(f: Long, shift: Long): Long = when {
        f >= gap.endFrame -> (f - shift).coerceAtLeast(gap.startFrame)
        f > gap.startFrame -> f.coerceAtMost(gap.endFrame - shift).coerceAtLeast(gap.startFrame)
        else -> f
    }

    if (minAcrossSync > 0L) {
        val safeShift = minAcrossSync
        val syncKeys = syncTracks.map { it.type to it.index }.toSet()
        val byTrack = timeline.clips.groupBy { it.trackType to it.trackIndex }
        val updatedClips = ArrayList<TimelineClip>(timeline.clips.size)
        for ((trkKey, trkClips) in byTrack) {
            val trk = trackMap[trkKey]
            val canShift = trk != null && !trk.isLocked && (trkKey in syncKeys || trk.isSyncLocked)
            if (!canShift) {
                updatedClips.addAll(trkClips)
                continue
            }
            val sorted = trkClips.sortedBy { it.recordStartFrame }
            var prevEnd = 0L
            for (c in sorted) {
                if (c.recordStartFrame >= gap.endFrame && !c.positionLocked) {
                    val shifted = c.copy(recordStartFrame = (c.recordStartFrame - safeShift).coerceAtLeast(prevEnd))
                    updatedClips.add(shifted)
                    prevEnd = maxOf(prevEnd, shifted.recordEndFrame)
                } else {
                    updatedClips.add(c)
                    prevEnd = maxOf(prevEnd, c.recordEndFrame)
                }
            }
        }
        val shiftedMarkers = timeline.markers
            .map { m -> m.copy(frameId = shiftFrameAcrossGap(m.frameId, safeShift)) }
            .distinctBy { it.frameId }
            .sortedBy { it.frameId }
        val shiftedIn = timeline.markInFrame?.let { shiftFrameAcrossGap(it, safeShift) }
        val shiftedOut = timeline.markOutFrame?.let { shiftFrameAcrossGap(it, safeShift) }
            ?.takeIf { shiftedIn == null || it > shiftedIn }
        return timeline.copy(
            clips = updatedClips,
            markers = shiftedMarkers,
            markInFrame = shiftedIn,
            markOutFrame = shiftedOut,
            playheadFrame = shiftFrameAcrossGap(timeline.playheadFrame, safeShift)
        )
    }

    // Another unlocked track has a bridging clip across [gap.startFrame..gap.endFrame):
    // shift (gap.trackType, gap.trackIndex) + unobstructed linked partner clips by targetShift without eating clips!
    val targetShift = maxTrackShiftBeforeGapEnd(gap.trackType, gap.trackIndex)
    if (targetShift <= 0L) return timeline

    val targetDownstream = timeline.clips.filter {
        it.trackType == gap.trackType &&
            it.trackIndex == gap.trackIndex &&
            it.recordStartFrame >= gap.endFrame &&
            !it.positionLocked
    }
    if (targetDownstream.isEmpty()) return timeline
    val linkedIds = targetDownstream.mapNotNull { it.linkedClipId }.toSet()
    val movableLinkedIds = timeline.clips.filter { c ->
        val linkedTrk = trackMap[c.trackType to c.trackIndex]
        c.id in linkedIds &&
            !c.positionLocked &&
            linkedTrk != null &&
            !linkedTrk.isLocked &&
            linkedTrk.isSyncLocked &&
            c.recordStartFrame >= gap.endFrame &&
            maxTrackShiftBeforeGapEnd(c.trackType, c.trackIndex) >= targetShift
    }.map { it.id }.toSet()
    val shiftIdSet = targetDownstream.map { it.id }.toSet() + movableLinkedIds

    val byTrack = timeline.clips.groupBy { it.trackType to it.trackIndex }
    val updatedClips = ArrayList<TimelineClip>(timeline.clips.size)
    for ((_, trkClips) in byTrack) {
        val sorted = trkClips.sortedBy { it.recordStartFrame }
        var prevEnd = 0L
        for (c in sorted) {
            if (c.id in shiftIdSet) {
                val shifted = c.copy(recordStartFrame = (c.recordStartFrame - targetShift).coerceAtLeast(prevEnd))
                updatedClips.add(shifted)
                prevEnd = maxOf(prevEnd, shifted.recordEndFrame)
            } else {
                updatedClips.add(c)
                prevEnd = maxOf(prevEnd, c.recordEndFrame)
            }
        }
    }
    return timeline.copy(
        clips = updatedClips,
        playheadFrame = shiftFrameAcrossGap(timeline.playheadFrame, targetShift)
    )
}
