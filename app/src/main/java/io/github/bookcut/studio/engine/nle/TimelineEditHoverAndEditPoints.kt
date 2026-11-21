/**
 * Media handle boundary predicates, Through-Edit detection, pointer hover zone hit-testing
 * (`Selection Mode` vs `Trim Edit Mode`), selected edit-point trimming/extension/transition/healing,
 * OGraf auto-stop keyframe scheduling, batch duration changes, and vertical track movement.
 *
 * Pointer Zone & Edit-Point Semantics:
 * - Classifies pointer `(frame, y)` coordinates into `OUTGOING_RESIZE`, `INCOMING_RESIZE`, `CENTER_ROLL`,
 *   `OUTGOING_RIPPLE`, `INCOMING_RIPPLE`, `SLIP_UPPER`, `SLIDE_LOWER`, `FADE_IN_HANDLE`, `FADE_OUT_HANDLE`,
 *   `TRANSITION_BADGE`, `INLINE_KEYFRAME`, and `SPEED_POINT` zones.
 * - Deleting a selected edit point removes its transition first, or heals a contiguous same-source
 *   Through Edit (`isThroughEditPair`) back into a single unbroken clip.
 *
 * 日本語概要 (メディアハンドル判定・ポインタ当たり判定・編集点操作・一括変更):
 * - メディア先頭/末尾ハンドル枯渇判定、同一ソース連続分割点 (スルーエディット) 判定、およびマウス/タッチ座標から
 *   リサイズ・リップル・ロール・スリップ・スライド・フェードハンドル等を識別するヒットテストを実装します。
 * - 選択編集点に対するトリム・再生ヘッドへの延長・トランジション適用・トランジション削除およびスルーエディット結合 (Heal)、
 *   OGraf テンプレート自動停止スケジュール同期、全体ギャップ削除、クリップ尺一括変更、上下トラック移動を提供します。
 */
package io.github.bookcut.studio.engine.nle

import io.github.bookcut.studio.core.model.EditPointSide
import io.github.bookcut.studio.core.model.EditToolMode
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.SelectedEditPoint
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TransitionSpec
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

// =========================================================================
// EDIT-POINT HOVER, ROLLER & TRIM INTERACTION / 編集点ホバー・ロール・トリム操作
// =========================================================================

internal fun TimelineEditEngine.hasZeroHeadHandleImpl(
    clip: TimelineClip
): Boolean {
    if (isUnboundedSourceClip(clip)) return false
    val sf = clipSpeedFactor(clip)
    if (sf <= 0.0) return false
    return if (clip.properties.reverseSpeed) {
        val consumedSrc = (clip.durationFrames * sf).roundToLong()
        (clip.sourceStartFrame + consumedSrc) >= clip.sourceMaxFrames
    } else {
        clip.sourceStartFrame <= 0L
    }
}

internal fun TimelineEditEngine.hasZeroTailHandleImpl(
    clip: TimelineClip
): Boolean {
    if (isUnboundedSourceClip(clip)) return false
    val sf = clipSpeedFactor(clip)
    if (sf <= 0.0) return false
    return if (clip.properties.reverseSpeed) {
        clip.sourceStartFrame <= 0L
    } else {
        val consumedSrc = (clip.durationFrames * sf).roundToLong()
        (clip.sourceStartFrame + consumedSrc) >= clip.sourceMaxFrames
    }
}

internal fun TimelineEditEngine.isThroughEditPairImpl(
    outgoing: TimelineClip?,
    incoming: TimelineClip?
): Boolean {
    if (outgoing == null || incoming == null) return false
    if (outgoing.mediaPoolItemId == null || outgoing.mediaPoolItemId != incoming.mediaPoolItemId) return false
    if (outgoing.recordEndFrame != incoming.recordStartFrame) return false
    val safeSpeedPct = outgoing.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
    val speedFactor = (safeSpeedPct / 100.0).coerceAtLeast(0.01)
    val expectedNextSrc = outgoing.sourceStartFrame + (outgoing.durationFrames * speedFactor).roundToLong()
    return abs(expectedNextSrc - incoming.sourceStartFrame) <= 1L
}

internal fun TimelineEditEngine.isEditPointAtMediaLimitImpl(
    outClip: TimelineClip?,
    inClip: TimelineClip?,
    side: EditPointSide
): Boolean {
    return when (side) {
        EditPointSide.OUTGOING -> outClip != null && hasZeroTailHandle(outClip)
        EditPointSide.INCOMING -> inClip != null && hasZeroHeadHandle(inClip)
        EditPointSide.ROLL -> (outClip != null && hasZeroTailHandle(outClip)) || (inClip != null && hasZeroHeadHandle(inClip))
    }
}

internal fun TimelineEditEngine.isEditPointAtMediaLimitImpl(
    timeline: TimelineModel,
    editPoint: SelectedEditPoint
): Boolean {
    val outClip = editPoint.outgoingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
    val inClip = editPoint.incomingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
    return isEditPointAtMediaLimit(outClip, inClip, editPoint.side)
}

/**
 * Pointer zone classifier for timeline tracks:
 * - Even in default `Selection Mode (A)`, hovering the center seam between two abutting clips
 *   yields [TimelinePointerZoneKind.CENTER_ROLL] (`][` dual-roller Roll trim with `0` net timeline delta),
 *   whereas hovering slightly left yields `OUTGOING_RESIZE` (`]`) and slightly right yields `INCOMING_RESIZE` (`[`).
 * - In `Trim Edit Mode (T)` / `Dynamic Trim (W)`, outer left/right zones yield `OUTGOING_RIPPLE` / `INCOMING_RIPPLE`,
 *   center seam yields `CENTER_ROLL`, upper clip body yields `SLIP_UPPER`, and lower clip body yields `SLIDE_LOWER`.
 * - Top-left / top-right corners (`pointerY <= 13f`) yield `FADE_IN_HANDLE` / `FADE_OUT_HANDLE`.
 *
 * 日本語: 選択モード (`A`) / トリム編集モード (`T`) に応じて、トラック上のポインタ座標からロール・リサイズ・リップル・スリップ・スライド・フェードハンドル等の操作ゾーンを判定します。
 */
internal fun TimelineEditEngine.hitTestTrackPointerZoneImpl(
    clipsOnTrack: List<TimelineClip>,
    trackType: TrackType,
    trackIndex: Int,
    pointerX: Float,
    pointerY: Float,
    laneHeightPx: Float,
    pxPerFrame: Float,
    toolMode: EditToolMode
): TrackHoverHitResult {
    val safePx = pxPerFrame.takeIf { it.isFinite() && it > 0.001f } ?: 3.0f
    if (!pointerX.isFinite() || !pointerY.isFinite() || clipsOnTrack.isEmpty()) {
        return TrackHoverHitResult(TimelinePointerZoneKind.NONE, trackType, trackIndex)
    }

    val sorted = clipsOnTrack.sortedBy { it.recordStartFrame }
    val safeLaneH = laneHeightPx.coerceAtLeast(24f)

    // 0. Blade Mode (`B`) — razor split anywhere inside a clip
    if (toolMode == EditToolMode.BLADE) {
        val hit = sorted.firstOrNull { c ->
            val x0 = c.recordStartFrame * safePx
            val x1 = c.recordEndFrame * safePx
            pointerX in x0..x1
        }
        return if (hit != null) {
            val frame = (pointerX / safePx).roundToLong().coerceIn(hit.recordStartFrame, hit.recordEndFrame)
            TrackHoverHitResult(
                kind = TimelinePointerZoneKind.BLADE_SPLIT,
                trackType = trackType,
                trackIndex = trackIndex,
                cutFrame = frame,
                primaryClipId = hit.id
            )
        } else {
            TrackHoverHitResult(TimelinePointerZoneKind.NONE, trackType, trackIndex)
        }
    }

    // 1. Inline Keyframe Diamonds & Retime SpeedPoints
    for (c in sorted) {
        val x0 = c.recordStartFrame * safePx
        val x1 = c.recordEndFrame * safePx
        if (pointerX !in (x0 - 8f)..(x1 + 8f)) continue
        if (c.showInlineKeyframes && c.keyframes.isNotEmpty() && pointerY >= safeLaneH - 14f) {
            for ((kKey, kList) in c.keyframes) {
                for (kp in kList) {
                    val kx = x0 + kp.frameOffset * safePx
                    if (abs(pointerX - kx) <= 9f) {
                        return TrackHoverHitResult(
                            kind = TimelinePointerZoneKind.INLINE_KEYFRAME,
                            trackType = trackType,
                            trackIndex = trackIndex,
                            primaryClipId = c.id,
                            keyframeParamKey = kKey,
                            keyframeFrameOffset = kp.frameOffset
                        )
                    }
                }
            }
        }
        if (c.showRetimeControls && c.speedPoints.isNotEmpty()) {
            c.speedPoints.forEachIndexed { idx, sp ->
                val sx = x0 + sp.timelineOffsetFrames * safePx
                if (abs(pointerX - sx) <= 8f) {
                    return TrackHoverHitResult(
                        kind = TimelinePointerZoneKind.SPEED_POINT,
                        trackType = trackType,
                        trackIndex = trackIndex,
                        primaryClipId = c.id,
                        speedPointIndex = idx
                    )
                }
            }
        }
    }

    // 2. Top-Corner Fade-In / Fade-Out Handles (`pointerY <= 13f` on Video/Audio clips)
    if (pointerY <= 13f && trackType != TrackType.SUBTITLE) {
        for (c in sorted) {
            val x0 = c.recordStartFrame * safePx
            val x1 = c.recordEndFrame * safePx
            val w = (x1 - x0).coerceAtLeast(4f)
            if (w < 36f || pointerX !in (x0 - 6f)..(x1 + 6f)) continue
            val maxInPx = ((c.durationFrames - c.properties.fadeOutFrames).coerceAtLeast(0L) * safePx).coerceAtMost(w)
            val maxOutPx = ((c.durationFrames - c.properties.fadeInFrames).coerceAtLeast(0L) * safePx).coerceAtMost(w)
            val fadeInX = x0 + (c.properties.fadeInFrames * safePx).coerceIn(0f, maxInPx)
            val fadeOutX = x1 - (c.properties.fadeOutFrames * safePx).coerceIn(0f, maxOutPx)
            val hitIn = abs(pointerX - fadeInX) <= 7.5f
            val hitOut = abs(pointerX - fadeOutX) <= 7.5f
            if (hitIn && (!hitOut || abs(pointerX - fadeInX) < abs(pointerX - fadeOutX) || (c.properties.fadeInFrames > 0L && c.properties.fadeOutFrames == 0L))) {
                return TrackHoverHitResult(
                    kind = TimelinePointerZoneKind.FADE_IN_HANDLE,
                    trackType = trackType,
                    trackIndex = trackIndex,
                    cutFrame = c.recordStartFrame,
                    primaryClipId = c.id
                )
            }
            if (hitOut) {
                return TrackHoverHitResult(
                    kind = TimelinePointerZoneKind.FADE_OUT_HANDLE,
                    trackType = trackType,
                    trackIndex = trackIndex,
                    cutFrame = c.recordEndFrame,
                    primaryClipId = c.id
                )
            }
        }
    }

    val isTrimTool = toolMode == EditToolMode.TRIM || toolMode == EditToolMode.DYNAMIC_TRIM

    // 3. Abutting 2-Clip Cut Seams: [Outgoing Zone `]` | Center Roll Seam `][` | Incoming Zone `[`]
    for (i in 0 until sorted.size - 1) {
        val outClip = sorted[i]
        val inClip = sorted[i + 1]
        if (outClip.recordEndFrame != inClip.recordStartFrame) continue
        val cutFrame = inClip.recordStartFrame
        val xCut = cutFrame * safePx
        val outW = (outClip.durationFrames * safePx).coerceAtLeast(4f)
        val inW = (inClip.durationFrames * safePx).coerceAtLeast(4f)
        val outerTol = minOf(14f, maxOf(6f, minOf(outW, inW) * 0.30f))
        val rollHalfTol = minOf(5f, outerTol * 0.42f)

        if (abs(pointerX - xCut) <= outerTol) {
            val hasTr = inClip.startTransition != null || outClip.endTransition != null
            val through = isThroughEditPair(outClip, inClip)
            return when {
                abs(pointerX - xCut) <= rollHalfTol -> TrackHoverHitResult(
                    kind = TimelinePointerZoneKind.CENTER_ROLL,
                    trackType = trackType,
                    trackIndex = trackIndex,
                    cutFrame = cutFrame,
                    primaryClipId = inClip.id,
                    outgoingClipId = outClip.id,
                    incomingClipId = inClip.id,
                    editPointSide = EditPointSide.ROLL,
                    hasTransition = hasTr,
                    isThroughEdit = through,
                    atMediaHandleLimit = hasZeroTailHandle(outClip) || hasZeroHeadHandle(inClip)
                )
                pointerX < xCut -> TrackHoverHitResult(
                    kind = if (isTrimTool) TimelinePointerZoneKind.OUTGOING_RIPPLE else TimelinePointerZoneKind.OUTGOING_RESIZE,
                    trackType = trackType,
                    trackIndex = trackIndex,
                    cutFrame = cutFrame,
                    primaryClipId = outClip.id,
                    outgoingClipId = outClip.id,
                    incomingClipId = inClip.id,
                    editPointSide = EditPointSide.OUTGOING,
                    hasTransition = hasTr,
                    isThroughEdit = through,
                    atMediaHandleLimit = hasZeroTailHandle(outClip)
                )
                else -> TrackHoverHitResult(
                    kind = if (isTrimTool) TimelinePointerZoneKind.INCOMING_RIPPLE else TimelinePointerZoneKind.INCOMING_RESIZE,
                    trackType = trackType,
                    trackIndex = trackIndex,
                    cutFrame = cutFrame,
                    primaryClipId = inClip.id,
                    outgoingClipId = outClip.id,
                    incomingClipId = inClip.id,
                    editPointSide = EditPointSide.INCOMING,
                    hasTransition = hasTr,
                    isThroughEdit = through,
                    atMediaHandleLimit = hasZeroHeadHandle(inClip)
                )
            }
        }
    }

    // 4. Single-Sided Clip Head / Tail Edges (adjacent to gap, frame 0, or timeline tail)
    for (i in sorted.indices) {
        val c = sorted[i]
        val prev = sorted.getOrNull(i - 1)
        val next = sorted.getOrNull(i + 1)
        val x0 = c.recordStartFrame * safePx
        val x1 = c.recordEndFrame * safePx
        val w = (x1 - x0).coerceAtLeast(4f)
        val edgeTol = minOf(12f, (w * 0.25f).coerceAtLeast(5f))

        val abutsPrev = prev != null && prev.recordEndFrame == c.recordStartFrame
        val abutsNext = next != null && next.recordStartFrame == c.recordEndFrame

        if (!abutsPrev && pointerX in (x0 - 4f)..(x0 + edgeTol)) {
            return TrackHoverHitResult(
                kind = if (isTrimTool) TimelinePointerZoneKind.INCOMING_RIPPLE else TimelinePointerZoneKind.INCOMING_RESIZE,
                trackType = trackType,
                trackIndex = trackIndex,
                cutFrame = c.recordStartFrame,
                primaryClipId = c.id,
                outgoingClipId = null,
                incomingClipId = c.id,
                editPointSide = EditPointSide.INCOMING,
                hasTransition = c.startTransition != null,
                atMediaHandleLimit = hasZeroHeadHandle(c)
            )
        }
        if (!abutsNext && pointerX in (x1 - edgeTol)..(x1 + 4f)) {
            return TrackHoverHitResult(
                kind = if (isTrimTool) TimelinePointerZoneKind.OUTGOING_RIPPLE else TimelinePointerZoneKind.OUTGOING_RESIZE,
                trackType = trackType,
                trackIndex = trackIndex,
                cutFrame = c.recordEndFrame,
                primaryClipId = c.id,
                outgoingClipId = c.id,
                incomingClipId = null,
                editPointSide = EditPointSide.OUTGOING,
                hasTransition = c.endTransition != null,
                atMediaHandleLimit = hasZeroTailHandle(c)
            )
        }
    }

    // 5. Transition Badge Interior & Clip Body (`CLIP_BODY` in `A`; `SLIP_UPPER` / `SLIDE_LOWER` in `T`/`W`)
    for (i in sorted.indices) {
        val c = sorted[i]
        val x0 = c.recordStartFrame * safePx
        val x1 = c.recordEndFrame * safePx
        val w = (x1 - x0).coerceAtLeast(4f)
        if (pointerX !in x0..x1) continue

        c.startTransition?.let { tr ->
            val tw = minOf(w * 0.5f, tr.durationFrames * safePx)
            if (pointerX <= x0 + tw) {
                val prevAbut = sorted.getOrNull(i - 1)?.takeIf { it.recordEndFrame == c.recordStartFrame }
                return TrackHoverHitResult(
                    kind = TimelinePointerZoneKind.TRANSITION_BADGE,
                    trackType = trackType,
                    trackIndex = trackIndex,
                    cutFrame = c.recordStartFrame,
                    primaryClipId = c.id,
                    outgoingClipId = prevAbut?.id,
                    incomingClipId = c.id,
                    editPointSide = if (prevAbut != null) EditPointSide.ROLL else EditPointSide.INCOMING,
                    hasTransition = true
                )
            }
        }
        c.endTransition?.let { tr ->
            val tw = minOf(w * 0.5f, tr.durationFrames * safePx)
            if (pointerX >= x1 - tw) {
                val nextAbut = sorted.getOrNull(i + 1)?.takeIf { it.recordStartFrame == c.recordEndFrame }
                return TrackHoverHitResult(
                    kind = TimelinePointerZoneKind.TRANSITION_BADGE,
                    trackType = trackType,
                    trackIndex = trackIndex,
                    cutFrame = c.recordEndFrame,
                    primaryClipId = c.id,
                    outgoingClipId = c.id,
                    incomingClipId = nextAbut?.id,
                    editPointSide = if (nextAbut != null) EditPointSide.ROLL else EditPointSide.OUTGOING,
                    hasTransition = true
                )
            }
        }

        return if (isTrimTool) {
            TrackHoverHitResult(
                kind = if (pointerY < safeLaneH * 0.52f) TimelinePointerZoneKind.SLIP_UPPER else TimelinePointerZoneKind.SLIDE_LOWER,
                trackType = trackType,
                trackIndex = trackIndex,
                cutFrame = c.recordStartFrame,
                primaryClipId = c.id
            )
        } else {
            TrackHoverHitResult(
                kind = TimelinePointerZoneKind.CLIP_BODY,
                trackType = trackType,
                trackIndex = trackIndex,
                cutFrame = c.recordStartFrame,
                primaryClipId = c.id
            )
        }
    }

    return TrackHoverHitResult(TimelinePointerZoneKind.NONE, trackType, trackIndex)
}

/**
 * Resolves the nearest edit point to [fromFrame] on unlocked Auto-Selected tracks (`V` shortcut).
 *
 * 日本語: ロックされていないオートセレクト有効トラック上で、[fromFrame] に最も近い選択可能な編集点を検索します (`V` ショートカット)。
 */
internal fun TimelineEditEngine.findNearestSelectableEditPointImpl(
    timeline: TimelineModel,
    fromFrame: Long,
    preferredSide: EditPointSide?,
    patchedVideoTrackIndex: Int
): SelectedEditPoint? {
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    val unlockedAuto = timeline.tracks.filter { !it.isLocked && it.isAutoSelect }.map { it.type to it.index }.toSet()
    val unlockedAll = timeline.tracks.filter { !it.isLocked }.map { it.type to it.index }.toSet()
    val eligibleKeys = unlockedAuto.ifEmpty { unlockedAll }
    if (eligibleKeys.isEmpty()) return null

    data class Candidate(
        val trackType: TrackType,
        val trackIndex: Int,
        val cutFrame: Long,
        val outgoing: TimelineClip?,
        val incoming: TimelineClip?
    )

    val candidates = ArrayList<Candidate>()
    for ((tType, tIdx) in eligibleKeys) {
        val trkClips = timeline.clips
            .filter { it.trackType == tType && it.trackIndex == tIdx }
            .sortedBy { it.recordStartFrame }
        if (trkClips.isEmpty()) continue
        val cutFrames = LinkedHashSet<Long>()
        trkClips.forEach {
            cutFrames.add(it.recordStartFrame)
            cutFrames.add(it.recordEndFrame)
        }
        for (cf in cutFrames) {
            val outC = trkClips.lastOrNull { it.recordEndFrame == cf }
            val inC = trkClips.firstOrNull { it.recordStartFrame == cf }
            if (outC != null || inC != null) {
                candidates.add(Candidate(tType, tIdx, cf, outC, inC))
            }
        }
    }
    if (candidates.isEmpty()) return null

    val nonZeroStartCandidates = candidates.filterNot { it.cutFrame == 0L && it.outgoing == null }
    val pool = nonZeroStartCandidates.ifEmpty { candidates }
    val safePatchedV = patchedVideoTrackIndex.takeIf { it > 0 } ?: 1

    val best = pool.minWithOrNull(
        compareBy<Candidate> { abs(it.cutFrame - fromFrame) }
            .thenByDescending { trackMap[it.trackType to it.trackIndex]?.isAutoSelect == true }
            .thenByDescending { it.trackType == TrackType.VIDEO && it.trackIndex == safePatchedV }
            .thenByDescending { it.outgoing != null && it.incoming != null }
            .thenByDescending { it.trackType == TrackType.VIDEO }
            .thenBy { it.trackIndex }
    ) ?: return null

    val side = when {
        preferredSide == EditPointSide.ROLL && best.outgoing != null && best.incoming != null -> EditPointSide.ROLL
        preferredSide == EditPointSide.OUTGOING && best.outgoing != null -> EditPointSide.OUTGOING
        preferredSide == EditPointSide.INCOMING && best.incoming != null -> EditPointSide.INCOMING
        best.outgoing != null && best.incoming != null -> EditPointSide.ROLL
        best.outgoing != null -> EditPointSide.OUTGOING
        else -> EditPointSide.INCOMING
    }
    val hasTr = best.incoming?.startTransition != null || best.outgoing?.endTransition != null
    return SelectedEditPoint(
        trackType = best.trackType,
        trackIndex = best.trackIndex,
        cutFrame = best.cutFrame,
        outgoingClipId = best.outgoing?.id,
        incomingClipId = best.incoming?.id,
        side = side,
        isTransitionSelected = hasTr
    )
}

/**
 * Trims [editPoint] by [deltaFrames] obeying `Selection Mode (A)` vs `Trim Edit Mode (T)` and [EditPointSide]:
 * - `EditPointSide.ROLL`: Rolls the cut point in BOTH `A` and `T` modes (`0` net timeline duration change)!
 * - `EditPointSide.OUTGOING`: `RIPPLE_END` in `T`/`W` mode, `RESIZE_END` in `A` mode.
 * - `EditPointSide.INCOMING`: `RIPPLE_START` in `T`/`W` mode, `RESIZE_START` in `A` mode.
 *
 * 日本語: 選択中の編集点 ([editPoint]) を編集モードおよび選択サイド (`OUTGOING` / `INCOMING` / `ROLL`) に従って [deltaFrames] トリムします。
 */
internal fun TimelineEditEngine.trimSelectedEditPointImpl(
    timeline: TimelineModel,
    editPoint: SelectedEditPoint,
    deltaFrames: Long,
    toolMode: EditToolMode,
    trimLinked: Boolean
): Pair<TimelineModel, SelectedEditPoint> {
    if (deltaFrames == 0L) return timeline to editPoint
    val isRippleTool = toolMode == EditToolMode.TRIM || toolMode == EditToolMode.DYNAMIC_TRIM

    return when (editPoint.side) {
        EditPointSide.ROLL -> {
            val outId = editPoint.outgoingClipId
            val inId = editPoint.incomingClipId
            val updated = when {
                outId != null && inId != null -> rollTrim(
                    timeline = timeline,
                    clipId = outId,
                    deltaFrames = deltaFrames,
                    rollIncomingEdge = false,
                    trimLinked = trimLinked
                )
                outId == null && inId != null -> rollTrim(
                    timeline = timeline,
                    clipId = inId,
                    deltaFrames = deltaFrames,
                    rollIncomingEdge = true,
                    trimLinked = trimLinked
                )
                outId != null && inId == null -> trimClip(
                    timeline = timeline,
                    clipId = outId,
                    operation = TrimOperation.RESIZE_END,
                    deltaFrames = deltaFrames,
                    trimLinked = trimLinked
                )
                else -> return timeline to editPoint
            }
            val nextCut = outId?.let { id ->
                updated.clips.firstOrNull { it.id == id }?.recordEndFrame
            } ?: inId?.let { id ->
                updated.clips.firstOrNull { it.id == id }?.recordStartFrame
            } ?: editPoint.cutFrame
            updated to editPoint.copy(cutFrame = nextCut)
        }
        EditPointSide.OUTGOING -> {
            val outId = editPoint.outgoingClipId ?: return timeline to editPoint
            val op = if (isRippleTool) TrimOperation.RIPPLE_END else TrimOperation.RESIZE_END
            val updated = trimClip(timeline, outId, op, deltaFrames, trimLinked = trimLinked)
            val nextCut = updated.clips.firstOrNull { it.id == outId }?.recordEndFrame ?: editPoint.cutFrame
            updated to editPoint.copy(cutFrame = nextCut)
        }
        EditPointSide.INCOMING -> {
            val inId = editPoint.incomingClipId ?: return timeline to editPoint
            val op = if (isRippleTool) TrimOperation.RIPPLE_START else TrimOperation.RESIZE_START
            val updated = trimClip(timeline, inId, op, deltaFrames, trimLinked = trimLinked)
            val nextCut = updated.clips.firstOrNull { it.id == inId }?.recordStartFrame ?: editPoint.cutFrame
            updated to editPoint.copy(cutFrame = nextCut)
        }
    }
}

/**
 * Extends [editPoint] directly to [playheadFrame] (`E` shortcut).
 *
 * 日本語: 選択中の編集点 ([editPoint]) を再生ヘッド位置 ([playheadFrame]) まで直接延長またはトリムします。
 */
internal fun TimelineEditEngine.extendSelectedEditPointToPlayheadImpl(
    timeline: TimelineModel,
    editPoint: SelectedEditPoint,
    playheadFrame: Long,
    toolMode: EditToolMode,
    trimLinked: Boolean
): Pair<TimelineModel, SelectedEditPoint> {
    val delta = playheadFrame - editPoint.cutFrame
    return trimSelectedEditPoint(timeline, editPoint, delta, toolMode, trimLinked)
}

/**
 * Applies [transition] directly to [editPoint] with alignment following [EditPointSide]:
 * `OUTGOING` -> `"Right"` (End on Edit), `ROLL` -> `"Center"` (Center on Edit), `INCOMING` -> `"Left"` (Start on Edit).
 *
 * 日本語: 選択中の編集点 ([editPoint]) に選択サイドに応じたアライメント (`Right` / `Center` / `Left`) でトランジションを適用します。
 */
internal fun TimelineEditEngine.applyTransitionAtEditPointImpl(
    timeline: TimelineModel,
    editPoint: SelectedEditPoint,
    transition: TransitionSpec,
    applyLinkedAudioCrossfade: Boolean
): TimelineModel {
    val outClip = editPoint.outgoingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
    val inClip = editPoint.incomingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
    if (outClip == null && inClip == null) return timeline

    val maxAllowed = when {
        outClip != null && inClip != null -> maxOf(2L, minOf(outClip.durationFrames, inClip.durationFrames))
        inClip != null -> maxOf(2L, inClip.durationFrames)
        else -> maxOf(2L, outClip!!.durationFrames)
    }
    val clampedDur = transition.durationFrames.coerceIn(2L, maxAllowed)
    val align = when {
        outClip != null && inClip != null -> {
            val outTailHandles = (outClip.sourceMaxFrames - (outClip.sourceStartFrame + outClip.durationFrames)).coerceAtLeast(0L)
            val inHeadHandles = inClip.sourceStartFrame.coerceAtLeast(0L)
            when (editPoint.side) {
                EditPointSide.ROLL -> "Center"
                EditPointSide.INCOMING -> if (outTailHandles >= clampedDur) "Left" else "Center"
                EditPointSide.OUTGOING -> if (inHeadHandles >= clampedDur) "Right" else "Center"
            }
        }
        editPoint.side == EditPointSide.OUTGOING -> "Right"
        editPoint.side == EditPointSide.INCOMING -> "Left"
        else -> "Center"
    }
    val spec = transition.copy(durationFrames = clampedDur, alignment = align)

    val linkedAudioInId = if (applyLinkedAudioCrossfade && inClip?.trackType == TrackType.VIDEO) inClip.linkedClipId else null
    val linkedAudioOutId = if (applyLinkedAudioCrossfade && outClip?.trackType == TrackType.VIDEO) outClip.linkedClipId else null
    val audioSpec = TransitionSpec(
        type = "Cross Fade +3 dB",
        durationFrames = clampedDur,
        alignment = align,
        audioFadeShape = "Equal Power"
    )

    return timeline.copy(
        clips = timeline.clips.map { c ->
            when {
                inClip != null && c.id == inClip.id -> c.copy(startTransition = spec)
                inClip != null && outClip != null && c.id == outClip.id -> c.copy(endTransition = null)
                inClip == null && outClip != null && c.id == outClip.id -> c.copy(endTransition = spec)
                linkedAudioInId != null && c.id == linkedAudioInId -> c.copy(startTransition = audioSpec)
                linkedAudioInId != null && linkedAudioOutId != null && c.id == linkedAudioOutId -> c.copy(endTransition = null)
                linkedAudioInId == null && linkedAudioOutId != null && c.id == linkedAudioOutId -> c.copy(endTransition = audioSpec)
                else -> c
            }
        }
    )
}

/**
 * `Delete` / `Backspace` on a selected edit point:
 * 1. Deletes any applied Transition on that edit point;
 * 2. Else heals a Through Edit back into one unbroken clip;
 * 3. Else ripple-closes an adjacent empty gap on that track!
 *
 * 日本語: 選択編集点上のトランジションを削除し、トランジションが無い場合は同一ソースの連続分割点(スルーエディット)を単一クリップへ結合修復(Heal)します。
 */
internal fun TimelineEditEngine.removeTransitionOrHealAtEditPointImpl(
    timeline: TimelineModel,
    editPoint: SelectedEditPoint
): Pair<TimelineModel, String?> {
    val outClip = editPoint.outgoingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
    val inClip = editPoint.incomingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }

    // 1. Remove applied transition if present
    if (inClip?.startTransition != null || outClip?.endTransition != null) {
        val linkedInA = inClip?.linkedClipId
        val linkedOutA = outClip?.linkedClipId
        val updated = timeline.copy(
            clips = timeline.clips.map { c ->
                when (c.id) {
                    inClip?.id -> c.copy(startTransition = null)
                    outClip?.id -> c.copy(endTransition = null)
                    linkedInA -> c.copy(startTransition = null)
                    linkedOutA -> c.copy(endTransition = null)
                    else -> c
                }
            }
        )
        return updated to "Removed transition at frame ${editPoint.cutFrame}"
    }

    // 2. Join Through Edit (split of same master clip with contiguous source frames)
    if (outClip != null && inClip != null && isThroughEditPair(outClip, inClip)) {
        val linkedOut = outClip.linkedClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
        val linkedIn = inClip.linkedClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
        val joinLinked = linkedOut != null && linkedIn != null && isThroughEditPair(linkedOut, linkedIn)

        val healedOut = outClip.copy(
            durationFrames = outClip.durationFrames + inClip.durationFrames,
            endTransition = inClip.endTransition
        )
        val healedLinked = if (joinLinked && linkedOut != null && linkedIn != null) {
            linkedOut.copy(
                durationFrames = linkedOut.durationFrames + linkedIn.durationFrames,
                endTransition = linkedIn.endTransition
            )
        } else null

        val dropIds = setOfNotNull(inClip.id, if (joinLinked) linkedIn?.id else null)
        val updated = timeline.copy(
            clips = timeline.clips
                .filterNot { it.id in dropIds }
                .map { c ->
                    when {
                        c.id == healedOut.id -> healedOut
                        healedLinked != null && c.id == healedLinked.id -> healedLinked
                        else -> c
                    }
                }
        )
        return updated to "Joined through edit on '${outClip.name}'"
    }

    // 3. Ripple-close adjacent gap on that track if one side is empty
    val sameTrack = timeline.clips
        .filter { it.trackType == editPoint.trackType && it.trackIndex == editPoint.trackIndex }
        .sortedBy { it.recordStartFrame }
    if (outClip == null && inClip != null) {
        val prevEnd = sameTrack.lastOrNull { it.recordEndFrame <= inClip.recordStartFrame }?.recordEndFrame ?: 0L
        val gapWidth = inClip.recordStartFrame - prevEnd
        if (gapWidth > 0L) {
            val trackMap = timeline.tracks.associateBy { it.type to it.index }
            val shifted = shiftDownstreamClipsForTrim(
                clips = timeline.clips,
                trackMap = trackMap,
                editedClipId = "",
                editedTrackKey = editPoint.trackType to editPoint.trackIndex,
                pivotFrame = inClip.recordStartFrame,
                minFloorFrame = prevEnd,
                shiftFrames = -gapWidth
            )
            return timeline.copy(clips = shifted) to "Closed ${gapWidth}f gap"
        }
    } else if (outClip != null && inClip == null) {
        val nextClip = sameTrack.firstOrNull { it.recordStartFrame > outClip.recordEndFrame }
        if (nextClip != null) {
            val gapWidth = nextClip.recordStartFrame - outClip.recordEndFrame
            val trackMap = timeline.tracks.associateBy { it.type to it.index }
            val shifted = shiftDownstreamClipsForTrim(
                clips = timeline.clips,
                trackMap = trackMap,
                editedClipId = "",
                editedTrackKey = editPoint.trackType to editPoint.trackIndex,
                pivotFrame = nextClip.recordStartFrame,
                minFloorFrame = outClip.recordEndFrame,
                shiftFrames = -gapWidth
            )
            return timeline.copy(clips = shifted) to "Closed ${gapWidth}f gap"
        }
    }

    return timeline to null
}

/**
 * OGraf auto-follow rule: any `stopAction` with `isAutoStop == true`
 * automatically shifts when the clip is trimmed, extended, or retimed so its exit animation
 * completes cleanly on the clip's last frame.
 *
 * 日本語: クリップのトリム・延長・リタイム時に、OGraf テンプレートの `isAutoStop == true` 停止アクション時刻をクリップ末尾に合わせて自動追従させます。
 */
internal fun TimelineEditEngine.syncOgrafAutoStopScheduleImpl(
    clip: TimelineClip,
    fps: Double
): TimelineClip {
    if (clip.ografScheduledActions.none { it.isAutoStop }) return clip
    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val updatedActions = clip.ografScheduledActions.map { act ->
        if (act.isAutoStop && act.type == "stopAction") {
            val stopFrames = kotlin.math.ceil((act.durationMs.coerceAtLeast(100L) / 1000.0) * safeFps)
                .toLong()
                .coerceAtLeast(1L)
            act.copy(frameOffset = (clip.durationFrames - stopFrames).coerceAtLeast(0L))
        } else {
            act
        }
    }
    return clip.copy(ografScheduledActions = updatedActions)
}

/**
 * `Edit > Delete Gaps` / `Timeline.DeleteGaps()`:
 * Closes empty spans across all unlocked tracks where ZERO clips are active simultaneously,
 * rippling downstream clips and timeline markers cleanly.
 *
 * 日本語: 全アンロックトラックを通して同時に1つもクリップが存在しない完全空白区間を一括検出し、前詰め削除します。
 */
internal fun TimelineEditEngine.deleteAllTimelineGapsImpl(
    timeline: TimelineModel
): TimelineModel {
    val unlockedKeys = timeline.tracks.filter { !it.isLocked }.map { it.type to it.index }.toSet()
    val movable = timeline.clips.filter { (it.trackType to it.trackIndex) in unlockedKeys && !it.positionLocked }
    if (movable.isEmpty()) return timeline

    val intervals = movable.map { it.recordStartFrame to it.recordEndFrame }.sortedBy { it.first }
    val merged = ArrayList<Pair<Long, Long>>()
    for ((s, e) in intervals) {
        if (merged.isEmpty() || s > merged.last().second) {
            merged.add(s to e)
        } else {
            val last = merged.removeAt(merged.lastIndex)
            merged.add(last.first to kotlin.math.max(last.second, e))
        }
    }
    val gaps = ArrayList<Pair<Long, Long>>()
    var prevEnd = 0L
    for ((s, e) in merged) {
        if (s > prevEnd) {
            gaps.add(prevEnd to (s - prevEnd))
        }
        prevEnd = kotlin.math.max(prevEnd, e)
    }
    if (gaps.isEmpty()) return timeline

    fun shiftFrame(f: Long): Long {
        var delta = 0L
        for ((gapStart, gapLen) in gaps) {
            if (f >= gapStart + gapLen) {
                delta += gapLen
            } else if (f > gapStart) {
                delta += (f - gapStart)
            }
        }
        return (f - delta).coerceAtLeast(0L)
    }

    val newClips = timeline.clips.map { c ->
        if ((c.trackType to c.trackIndex) in unlockedKeys && !c.positionLocked) {
            c.copy(recordStartFrame = shiftFrame(c.recordStartFrame))
        } else {
            c
        }
    }
    val newMarkers = timeline.markers.map { m -> m.copy(frameId = shiftFrame(m.frameId)) }
    return timeline.copy(
        clips = newClips,
        markers = newMarkers,
        playheadFrame = shiftFrame(timeline.playheadFrame)
    )
}

/**
 * `Clip > Change Clip Duration...` (`Ctrl+D` / `Cmd+D`):
 * Changes the duration of selected clips (clamping real media to speed-adjusted available handles
 * while allowing unbounded duration up to 17h40m on Titles, Adjustment Clips, Generators, OGraf,
 * Lottie, and Media Pool Stills/RAW Photos), honoring [expandLinked] and rippling `isSyncLocked`
 * tracks in a single pass per simultaneous clip group.
 *
 * 日本語: 選択クリップ群の表示尺を一括変更します (実写メディアはソースハンドル上限でクランプし、オプションで後続をリップル移動します)。
 */
internal fun TimelineEditEngine.changeClipsDurationImpl(
    timeline: TimelineModel,
    clipIds: Set<String>,
    newDurationFrames: Long,
    fps: Double,
    ripple: Boolean,
    expandLinked: Boolean,
    mediaPool: Collection<MediaPoolItem>
): TimelineModel {
    val targetDur = newDurationFrames.coerceAtLeast(1L)
    if (clipIds.isEmpty()) return timeline
    val expandedIds = expandWithLinkedIfEnabled(timeline, clipIds, expandLinked)
    if (expandedIds.isEmpty()) return timeline

    val poolById = mediaPool.associateBy { it.id }
    val trackMap = timeline.tracks.associateBy { it.type to it.index }
    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val maxStillFrames = (63_600.0 * safeFps).roundToLong().coerceAtLeast(targetDur)

    var cur = timeline
    val initialGroups: List<List<String>> = cur.clips
        .filter { it.id in expandedIds && !it.positionLocked && trackMap[it.trackType to it.trackIndex]?.isLocked != true }
        .groupBy { it.recordStartFrame }
        .toSortedMap()
        .values
        .map { grp -> grp.map { it.id } }

    for (groupIdList in initialGroups) {
        val groupIdSet = groupIdList.toSet()
        val groupClips = cur.clips.filter { it.id in groupIdSet }
        if (groupClips.isEmpty()) continue

        val resizedById = HashMap<String, TimelineClip>(groupClips.size)
        val oldEndById = HashMap<String, Long>(groupClips.size)
        val newEndById = HashMap<String, Long>(groupClips.size)
        val deltaById = HashMap<String, Long>(groupClips.size)

        for (currentClip in groupClips) {
            val mediaItem = currentClip.mediaPoolItemId?.let { poolById[it] }
            val unbounded = currentClip.generatorType != null ||
                currentClip.ografTemplateId != null ||
                currentClip.mediaPoolItemId == null ||
                (mediaItem != null && isExtendableGeneratorOrStill(mediaItem))

            val rawSpeed = currentClip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
            val isFreeze = abs(rawSpeed) <= 0.001f
            val maxAllowed: Long = when {
                unbounded -> maxOf(Long.MAX_VALUE / 4L, maxStillFrames)
                isFreeze -> Long.MAX_VALUE / 4L
                else -> {
                    val speedFactor = (abs(rawSpeed).toDouble() / 100.0).coerceAtLeast(0.001)
                    val availSourceFrames = (currentClip.sourceMaxFrames - currentClip.sourceStartFrame).coerceAtLeast(1L)
                    kotlin.math.floor(availSourceFrames.toDouble() / speedFactor).toLong().coerceAtLeast(1L)
                }
            }
            val appliedDur = targetDur.coerceIn(1L, maxAllowed)
            val delta = appliedDur - currentClip.durationFrames
            if (delta == 0L) continue

            val updatedSrcMax = if (unbounded) {
                maxOf(currentClip.sourceMaxFrames, currentClip.sourceStartFrame + appliedDur)
            } else {
                currentClip.sourceMaxFrames
            }
            val resized = syncOgrafAutoStopSchedule(
                currentClip.copy(
                    durationFrames = appliedDur,
                    sourceMaxFrames = updatedSrcMax
                ),
                safeFps
            )
            resizedById[currentClip.id] = resized
            oldEndById[currentClip.id] = currentClip.recordEndFrame
            newEndById[currentClip.id] = resized.recordEndFrame
            deltaById[currentClip.id] = delta
        }

        if (resizedById.isEmpty()) continue

        var workingClips = cur.clips.map { c -> resizedById[c.id] ?: c }
        if (ripple) {
            val editedPivotsByTrack = HashMap<Pair<TrackType, Int>, Pair<Long, Long>>()
            for ((cid, resized) in resizedById) {
                val oldEnd = oldEndById.getValue(cid)
                val newEnd = newEndById.getValue(cid)
                editedPivotsByTrack[resized.trackType to resized.trackIndex] = oldEnd to newEnd
            }
            val groupShift = deltaById.values.maxByOrNull { abs(it) } ?: 0L
            val defaultPivot = oldEndById.values.minOrNull() ?: 0L
            workingClips = shiftDownstreamClipsForMultiTrim(
                clips = workingClips,
                trackMap = trackMap,
                editedClipIds = resizedById.keys,
                editedPivotsByTrack = editedPivotsByTrack,
                defaultPivotFrame = defaultPivot,
                shiftFrames = groupShift
            )
        } else {
            val clearRanges = buildList {
                for ((cid, resized) in resizedById) {
                    val delta = deltaById.getValue(cid)
                    if (delta > 0L) {
                        val oldEnd = oldEndById.getValue(cid)
                        val newEnd = newEndById.getValue(cid)
                        add(Triple(resized.trackType, resized.trackIndex, oldEnd to newEnd))
                    }
                }
            }
            if (clearRanges.isNotEmpty()) {
                val stationary = workingClips.filterNot { it.id in resizedById }
                val clearedStationary = clearRangesPreservingLinks(stationary, clearRanges)
                    .map { syncOgrafAutoStopSchedule(it, safeFps) }
                workingClips = clearedStationary + resizedById.values
            }
        }

        cur = cur.copy(clips = workingClips)
    }
    return cur
}

/**
 * `Edit > Move Clips Up / Down` (`Alt+Up` / `Alt+Down`):
 * Moves selected clips vertically by [trackDelta] (`+1` or `-1`), automatically creating upper
 * Video/Audio tracks (`V2`, `V3`, `A2`, `A3`...) when moving above the current top track.
 *
 * 日本語: 選択クリップ群を垂直方向 ([trackDelta]: `+1` 上 / `-1` 下) のトラックへ移動し、必要に応じて上位トラックを自動生成します。
 */
internal fun TimelineEditEngine.moveSelectedClipsVerticalTrackImpl(
    timeline: TimelineModel,
    clipIds: Set<String>,
    trackDelta: Int
): TimelineModel {
    if (clipIds.isEmpty() || trackDelta == 0) return timeline
    var working = timeline
    val movedClips = ArrayList<TimelineClip>()
    val movedIds = HashSet<String>()

    for (c in working.clips) {
        if (c.id !in clipIds || c.positionLocked) continue
        val srcTrk = working.tracks.firstOrNull { it.type == c.trackType && it.index == c.trackIndex }
        if (srcTrk?.isLocked == true) continue
        val newIdx = (c.trackIndex + trackDelta).coerceAtLeast(1)
        if (newIdx == c.trackIndex) continue
        working = ensureTrackExists(working, c.trackType, newIdx)
        val dstTrk = working.tracks.firstOrNull { it.type == c.trackType && it.index == newIdx }
        if (dstTrk?.isLocked == true) continue
        val moved = c.copy(trackIndex = newIdx)
        movedClips.add(moved)
        movedIds.add(c.id)
    }
    if (movedClips.isEmpty()) return timeline

    val stationary = working.clips.filterNot { it.id in movedIds }
    val clearRanges = movedClips.map { m ->
        Triple(m.trackType, m.trackIndex, m.recordStartFrame to m.recordEndFrame)
    }
    val clearedStationary = clearRangesPreservingLinks(stationary, clearRanges)
    val sortedTracks = working.tracks.sortedWith(compareBy({ it.type.ordinal }, { it.index }))
    return working.copy(tracks = sortedTracks, clips = clearedStationary + movedClips)
}
