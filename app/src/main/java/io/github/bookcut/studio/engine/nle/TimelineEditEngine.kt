/**
 * Core non-linear editorial (NLE) engine entry point, domain models, blade/delete/move primitives,
 * track management, and binary-compatible public member forwarders for BookCut Studio.
 *
 * Architectural Overview:
 * - Acts as a pure, immutable state transformer (`(TimelineModel, ...) -> TimelineModel`) shared across
 *   Cut, Edit, VFX, Color, Audio, and Scripting workflows.
 * - Enforces Track Lock (`isLocked`), Sync Lock (`isSyncLocked`), Auto-Select (`isAutoSelected`),
 *   linked V/A clip pairing (`linkedClipId`), J/L-cut split offsets, and the single-active-subtitle-track invariant.
 * - Delegates specialized trim/transition, 3-point/4-point edit, multicam/compound, variable speed ramp,
 *   and pointer hit-testing operations to sibling `internal fun TimelineEditEngine.*Impl` modules.
 *
 * 日本語概要 (BookCut Studio コア NLE 編集エンジン):
 * - カット・エディット・VFX・カラー・オーディオ・スクリプトの各ワークフローで共通利用される、
 *   純粋かつ不変 (Immutable) なタイムライン状態変換エンジン (`(TimelineModel, ...) -> TimelineModel`) です。
 * - トラックロック (`isLocked`)、シンクロック (`isSyncLocked`)、オートセレクト (`isAutoSelected`)、
 *   映像/音声リンク (`linkedClipId`)、Jカット/Lカットのオフセット維持、および「同時に有効化できる字幕トラックは最大1つ」
 *   という不変条件 (Invariant) を厳密に保証します。
 * - トリム/トランジション、3点/4点編集、マルチカム/複合クリップ、可変スピードランプ、ポインタ当たり判定などの機能は、
 *   互換性を維持する1行フォワーダ経由で同一パッケージ内の各機能ファイル (`*Impl`) へ委譲されます。
 */
package io.github.bookcut.studio.engine.nle

import io.github.bookcut.studio.core.model.EditPointSide
import io.github.bookcut.studio.core.model.EditToolMode
import io.github.bookcut.studio.core.model.FairlightTimeRange
import io.github.bookcut.studio.core.model.MarkerModel
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.PasteAttributesSelection
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.SelectedEditPoint
import io.github.bookcut.studio.core.model.SelectedTimelineGap
import io.github.bookcut.studio.core.model.SpeedPoint
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TransitionSpec
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong

/**
 * Primary non-linear edit actions supported by [TimelineEditEngine.executeEdit].
 * 日本語: [TimelineEditEngine.executeEdit] がサポートする主要ノンリニア編集アクション種別。
 */
enum class EditActionType {
    INSERT_F9,
    OVERWRITE_F10,
    REPLACE_F11,
    FIT_TO_FILL_SHIFT_F11,
    PLACE_ON_TOP_F12,
    RIPPLE_OVERWRITE_SHIFT_F10,
    APPEND_AT_END_SHIFT_F12,
    SMART_INSERT,
    CLOSE_UP,
    SOURCE_OVERWRITE
}

/**
 * Trim interaction modes supported by [TimelineEditEngine.trimClip].
 * 日本語: [TimelineEditEngine.trimClip] で実行可能なトリム操作種別 (リサイズ・リップル・ロール・スリップ・スライド)。
 */
enum class TrimOperation {
    RESIZE_START,
    RESIZE_END,
    RIPPLE_START,
    RIPPLE_END,
    ROLL,
    SLIP,
    SLIDE
}

/**
 * Pointer hover and trim interaction zones along a timeline track.
 * 日本語: タイムライントラック上のポインタホバーおよびトリム操作ゾーン種別。
 */
enum class TimelinePointerZoneKind {
    NONE,
    CLIP_BODY,
    BLADE_SPLIT,
    SLIP_UPPER,
    SLIDE_LOWER,
    OUTGOING_RESIZE,
    OUTGOING_RIPPLE,
    CENTER_ROLL,
    INCOMING_RESIZE,
    INCOMING_RIPPLE,
    FADE_IN_HANDLE,
    FADE_OUT_HANDLE,
    TRANSITION_BADGE,
    INLINE_KEYFRAME,
    SPEED_POINT;

    val isHorizontalTrimOrFade: Boolean
        get() = this == OUTGOING_RESIZE ||
            this == OUTGOING_RIPPLE ||
            this == CENTER_ROLL ||
            this == INCOMING_RESIZE ||
            this == INCOMING_RIPPLE ||
            this == FADE_IN_HANDLE ||
            this == FADE_OUT_HANDLE ||
            this == INLINE_KEYFRAME ||
            this == SPEED_POINT

    val isEditPointZone: Boolean
        get() = this == OUTGOING_RESIZE ||
            this == OUTGOING_RIPPLE ||
            this == CENTER_ROLL ||
            this == INCOMING_RESIZE ||
            this == INCOMING_RIPPLE ||
            this == TRANSITION_BADGE
}

/**
 * Result of hit-testing a pointer position on a timeline track via [TimelineEditEngine.hitTestTrackPointerZone].
 * 日本語: [TimelineEditEngine.hitTestTrackPointerZone] によるトラック上のポインタ当たり判定結果。
 */
data class TrackHoverHitResult(
    val kind: TimelinePointerZoneKind,
    val trackType: TrackType,
    val trackIndex: Int,
    val cutFrame: Long = 0L,
    val primaryClipId: String? = null,
    val outgoingClipId: String? = null,
    val incomingClipId: String? = null,
    val editPointSide: EditPointSide? = null,
    val hasTransition: Boolean = false,
    val isThroughEdit: Boolean = false,
    val atMediaHandleLimit: Boolean = false,
    val keyframeParamKey: String? = null,
    val keyframeFrameOffset: Long = 0L,
    val speedPointIndex: Int = -1
) {
    val isEditPointZone: Boolean
        get() = kind.isEditPointZone

    fun toSelectedEditPoint(): SelectedEditPoint? {
        val side = editPointSide ?: return null
        if (outgoingClipId == null && incomingClipId == null) return null
        return SelectedEditPoint(
            trackType = trackType,
            trackIndex = trackIndex,
            cutFrame = cutFrame,
            outgoingClipId = outgoingClipId,
            incomingClipId = incomingClipId,
            side = side,
            isTransitionSelected = kind == TimelinePointerZoneKind.TRANSITION_BADGE || hasTransition
        )
    }
}

/**
 * Stateless NLE timeline transformation engine for BookCut Studio.
 * 日本語: BookCut Studio のステートレス NLE タイムライン状態変換エンジン。
 */
object TimelineEditEngine {

    internal val clipIdSequence = AtomicLong(1000L)

    /**
     * Core editorial rules:
     * - 3-Point & 4-Point Precedence: When all 4 marks (sourceIn, sourceOut, timeline.markInFrame, timeline.markOutFrame) exist,
     *   Timeline [In..Out] duration ALWAYS wins EXCEPT for FIT_TO_FILL_SHIFT_F11 (retimes source speedPercent to fill timeline [In..Out])
     *   and RIPPLE_OVERWRITE_SHIFT_F10 (replaces timeline [In..Out] with source [In..Out] and ripples downstream!).
     * - INSERT_F9: Never splits bridging clips on unpatched tracks when Sync Lock is off; splits/shifts synced tracks when isSyncLocked == true!
     *   Respects Track Lock (never mutates locked tracks).
     * - SMART_INSERT (Cut Page): Finds nearest edit cut point on Track 1 to playhead (Smart Indicator) and inserts cleanly without splitting any clip!
     * - CLOSE_UP (Cut Page): Places a 1.5x zoomed (zoomX=1.5f, zoomY=1.5f) clip on Video Track 2 (creating V2 if needed) above playhead!
     * - PLACE_ON_TOP_F12: Snaps start to nearest edit point if <= 5 frames away from playhead, else playhead!
     * - SOURCE_OVERWRITE: Matches source timecode to Track 1 timecode; NO-OP if timecodes do not overlap!
     *
     * 日本語: ソースビューアまたはメディアプールから指定された編集アクション ([EditActionType]) を実行します。
     * - 3点/4点優先規則: 4つのIn/Out点がすべて存在する場合、通常編集ではタイムライン `[In..Out)` 尺が優先されます
     *   (`FIT_TO_FILL` は速度自動調整、`RIPPLE_OVERWRITE` はソース尺で置換＋下流リップル)。
     * - `INSERT_F9`: シンクロック有効トラックのみ分割・リップル移動し、ロック済みトラックは一切変更しません。
     */
    fun executeEdit(
        timeline: TimelineModel,
        mediaItem: MediaPoolItem,
        sourcePlayheadFrame: Long = 0L,
        action: EditActionType,
        targetVideoTrack: Int = 1, // <= 0 means Video unpatched (Audio-Only)!
        targetAudioTrack: Int = 1, // <= 0 means Audio unpatched (Video-Only)!
        projectFps: Double = 24.0,
        mediaPool: List<MediaPoolItem> = emptyList(),
        selectedClipIds: Set<String> = emptySet()
    ): TimelineModel {
        // Photo Albums cannot be edited onto video timelines.
        if (mediaItem.type == MediaItemType.PHOTO_ALBUM) return timeline

        val effectiveFps = (if (timeline.useCustomSettings) timeline.customFps else projectFps).coerceAtLeast(1.0)
        val hasVideo = targetVideoTrack > 0 && mediaItem.type != MediaItemType.AUDIO
        val hasAudio = targetAudioTrack > 0 && when (mediaItem.type) {
            MediaItemType.VIDEO,
            MediaItemType.COMPOUND_CLIP,
            MediaItemType.TIMELINE,
            MediaItemType.MULTICAM_CLIP,
            MediaItemType.SUBCLIP -> mediaItem.audioChannels > 0 || mediaItem.syncedAudioMediaId != null
            MediaItemType.AUDIO -> true
            else -> mediaItem.syncedAudioMediaId != null
        }
        if (!hasVideo && !hasAudio && !(action == EditActionType.CLOSE_UP && targetVideoTrack > 0 && mediaPool.isNotEmpty())) {
            return timeline
        }

        return when (action) {
            EditActionType.INSERT_F9 -> executeInsert(
                timeline = timeline,
                mediaItem = mediaItem,
                sourcePlayheadFrame = sourcePlayheadFrame,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                mediaPool = mediaPool
            )
            EditActionType.OVERWRITE_F10 -> executeOverwrite(
                timeline = timeline,
                mediaItem = mediaItem,
                sourcePlayheadFrame = sourcePlayheadFrame,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                mediaPool = mediaPool
            )
            EditActionType.REPLACE_F11 -> executeReplace(
                timeline = timeline,
                mediaItem = mediaItem,
                sourcePlayheadFrame = sourcePlayheadFrame,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                selectedClipIds = selectedClipIds,
                mediaPool = mediaPool
            )
            EditActionType.FIT_TO_FILL_SHIFT_F11 -> executeFitToFill(
                timeline = timeline,
                mediaItem = mediaItem,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                mediaPool = mediaPool
            )
            EditActionType.PLACE_ON_TOP_F12 -> executePlaceOnTop(
                timeline = timeline,
                mediaItem = mediaItem,
                sourcePlayheadFrame = sourcePlayheadFrame,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                mediaPool = mediaPool
            )
            EditActionType.RIPPLE_OVERWRITE_SHIFT_F10 -> executeRippleOverwrite(
                timeline = timeline,
                mediaItem = mediaItem,
                sourcePlayheadFrame = sourcePlayheadFrame,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                selectedClipIds = selectedClipIds,
                mediaPool = mediaPool
            )
            EditActionType.APPEND_AT_END_SHIFT_F12 -> executeAppendAtEnd(
                timeline = timeline,
                mediaItem = mediaItem,
                sourcePlayheadFrame = sourcePlayheadFrame,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                mediaPool = mediaPool
            )
            EditActionType.SMART_INSERT -> executeSmartInsert(
                timeline = timeline,
                mediaItem = mediaItem,
                sourcePlayheadFrame = sourcePlayheadFrame,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                mediaPool = mediaPool
            )
            EditActionType.CLOSE_UP -> executeCloseUp(
                timeline = timeline,
                mediaItem = mediaItem,
                sourcePlayheadFrame = sourcePlayheadFrame,
                hasVideo = hasVideo,
                fps = effectiveFps,
                mediaPool = mediaPool
            )
            EditActionType.SOURCE_OVERWRITE -> executeSourceOverwrite(
                timeline = timeline,
                mediaItem = mediaItem,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                targetVideoTrack = targetVideoTrack,
                targetAudioTrack = targetAudioTrack,
                fps = effectiveFps,
                mediaPool = mediaPool
            )
        }
    }


    /**
     * Expands [seedIds] to include paired `linkedClipId` counterparts whenever [includeLinked] is enabled.
     *
     * 日本語: [includeLinked] が有効な場合、[seedIds] にリンクされた映像/音声ペア (`linkedClipId`) を含めて選択ID集合を拡張します。
     */
    fun expandWithLinkedIfEnabled(
        timeline: TimelineModel,
        clipIds: Set<String>,
        expandLinked: Boolean
    ): Set<String> {
        if (!expandLinked || clipIds.isEmpty()) return clipIds
        val trackMap = timeline.tracks.associateBy { it.type to it.index }
        val clipById = timeline.clips.associateBy { it.id }
        val expanded = LinkedHashSet<String>(clipIds)
        for (id in clipIds) {
            val clip = clipById[id] ?: continue
            val partnerId = clip.linkedClipId ?: continue
            val partner = clipById[partnerId] ?: continue
            if (trackMap[partner.trackType to partner.trackIndex]?.isLocked != true) {
                expanded.add(partner.id)
            }
        }
        for (c in timeline.clips) {
            if (c.linkedClipId != null && c.linkedClipId in clipIds &&
                trackMap[c.trackType to c.trackIndex]?.isLocked != true
            ) {
                expanded.add(c.id)
            }
        }
        return expanded
    }

    internal fun activeSpeedAtOffset(clip: TimelineClip, offsetFrames: Long): Float {
        val base = clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
        if (clip.speedPoints.isEmpty()) return base
        val sorted = clip.speedPoints.sortedBy { it.timelineOffsetFrames }
        var prevTl = 0.0
        var curSpeed = base.toDouble()
        val target = offsetFrames.toDouble()
        for (pt in sorted) {
            val segEnd = pt.timelineOffsetFrames.toDouble().coerceAtLeast(prevTl)
            val nextSpeed = (pt.speedPercent.takeIf { it.isFinite() } ?: 100f).toDouble()
            if (target < segEnd) {
                val segLen = segEnd - prevTl
                return if (pt.smoothRamp && segLen > 1e-6) {
                    val u = ((target - prevTl) / segLen).coerceIn(0.0, 1.0)
                    val s = u * u * (3.0 - 2.0 * u)
                    (curSpeed + (nextSpeed - curSpeed) * s).toFloat()
                } else {
                    curSpeed.toFloat()
                }
            }
            prevTl = segEnd
            curSpeed = nextSpeed
        }
        return curSpeed.toFloat()
    }

    internal fun partitionSpeedPointsForSplit(
        clip: TimelineClip,
        leftDuration: Long,
        rightStartOffset: Long
    ): Triple<List<SpeedPoint>, List<SpeedPoint>, Float> {
        val baseSpeed = clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
        if (baseSpeed <= 0.001f) {
            val frz = if (clip.speedPoints.isNotEmpty()) listOf(SpeedPoint(0L, 0f, false)) else emptyList()
            return Triple(frz, frz, 0f)
        }
        if (clip.speedPoints.isEmpty()) {
            return Triple(emptyList(), emptyList(), baseSpeed)
        }
        val sorted = clip.speedPoints.sortedBy { it.timelineOffsetFrames }
        val leftPts = sorted.filter { it.timelineOffsetFrames in 1L until leftDuration }
        val rightBaseSpeed = activeSpeedAtOffset(clip, rightStartOffset)
        val rightPts = sorted
            .filter { it.timelineOffsetFrames > rightStartOffset }
            .map { it.copy(timelineOffsetFrames = (it.timelineOffsetFrames - rightStartOffset).coerceAtLeast(1L)) }
        return Triple(leftPts, rightPts, rightBaseSpeed)
    }


    /**
     * Splits target or Auto-Selected clips cleanly at [splitFrame] (`Ctrl+B` / Blade tool), partitioning
     * variable speed curves, clip keyframes, color keyframes, and linked V/A clip IDs across left/right halves.
     *
     * 日本語: 指定フレーム ([splitFrame]) で対象クリップを分割 (ブレードカット) し、可変スピードポイント・
     * 各種キーフレーム・リンク関係を左右の分割クリップへ正確に引き継ぎます。
     */
    fun bladeSplitAtFrame(
        timeline: TimelineModel,
        frame: Long,
        selectedClipIds: Set<String> = emptySet(),
        expandLinked: Boolean = true
    ): TimelineModel {
        if (frame <= 0L) return timeline
        val trackMap = timeline.tracks.associateBy { it.type to it.index }

        val expandedSelected = expandWithLinkedIfEnabled(timeline, selectedClipIds, expandLinked)
        val selectedSpanningIds: Set<String> = if (expandedSelected.isNotEmpty()) {
            val baseSpanning = timeline.clips.filter { clip ->
                val trk = trackMap[clip.trackType to clip.trackIndex]
                clip.id in expandedSelected &&
                    trk?.isLocked != true &&
                    frame > clip.recordStartFrame &&
                    frame < clip.recordEndFrame
            }.map { it.id }.toSet()
            expandWithLinkedIfEnabled(timeline, baseSpanning, expandLinked).filter { cid ->
                val c = timeline.clips.firstOrNull { it.id == cid } ?: return@filter false
                val trk = trackMap[c.trackType to c.trackIndex]
                trk?.isLocked != true && frame > c.recordStartFrame && frame < c.recordEndFrame
            }.toSet()
        } else {
            emptySet()
        }

        // Explicit clip selection spanning playhead wins; if NO selected clip spans
        // `frame` (e.g. Clip 1 selected off-playhead while parked over Clip 3), fall back to Auto-Select!
        val candidateIds: Set<String> = selectedSpanningIds.ifEmpty {
            val autoSelectedSpanning = timeline.clips.filter { clip ->
                val trk = trackMap[clip.trackType to clip.trackIndex]
                trk != null &&
                    !trk.isLocked &&
                    trk.isAutoSelect &&
                    frame > clip.recordStartFrame &&
                    frame < clip.recordEndFrame
            }.map { it.id }.toSet()
            expandWithLinkedIfEnabled(timeline, autoSelectedSpanning, expandLinked).filter { cid ->
                val c = timeline.clips.firstOrNull { it.id == cid } ?: return@filter false
                val trk = trackMap[c.trackType to c.trackIndex]
                trk?.isLocked != true && frame > c.recordStartFrame && frame < c.recordEndFrame
            }.toSet()
        }

        if (candidateIds.isEmpty()) return timeline

        val clipById = timeline.clips.associateBy { it.id }
        val rightIdByOriginalId = candidateIds.associateWith { origId ->
            nextClipId("${origId}_split")
        }

        // If a J-cut / L-cut clip splits inside its overhang where its partner does NOT span `frame`,
        // keep the partner linked to whichever half actually overlaps the partner (and update partner's link).
        val unsplitPartnerNewLink = HashMap<String, String>()
        val rawUpdatedClips = ArrayList<TimelineClip>(timeline.clips.size + candidateIds.size)

        for (clip in timeline.clips) {
            if (clip.id !in candidateIds) {
                rawUpdatedClips.add(clip)
                continue
            }
            val leftDuration = frame - clip.recordStartFrame
            val rightDuration = clip.recordEndFrame - frame
            val rawSpeed = clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
            val isFreeze = rawSpeed <= 0.001f

            val totalSrcSpan = if (isFreeze) 0L else clip.integrateSpeedOffsetFrames(clip.durationFrames.toDouble()).roundToLong().coerceAtLeast(0L)
            val leftSrcSpan = if (isFreeze) 0L else clip.integrateSpeedOffsetFrames(leftDuration.toDouble()).roundToLong().coerceAtLeast(0L)
            val rightSrcSpan = (totalSrcSpan - leftSrcSpan).coerceAtLeast(0L)

            val (leftSrcStart, rightSrcStart) = if (isFreeze) {
                clip.sourceStartFrame to clip.sourceStartFrame
            } else if (clip.properties.reverseSpeed) {
                (clip.sourceStartFrame + rightSrcSpan) to clip.sourceStartFrame
            } else {
                clip.sourceStartFrame to (clip.sourceStartFrame + leftSrcSpan)
            }

            val (leftPts, rightPts, rightBaseSpeed) = partitionSpeedPointsForSplit(clip, leftDuration, leftDuration)
            val rightId = rightIdByOriginalId.getValue(clip.id)

            val origLinkedId = clip.linkedClipId
            val (leftLinkedId, rightLinkedId) = when {
                origLinkedId == null -> null to null
                origLinkedId in rightIdByOriginalId -> origLinkedId to rightIdByOriginalId[origLinkedId]
                else -> {
                    val partner = clipById[origLinkedId]
                    if (partner == null) {
                        null to null
                    } else {
                        val leftOverlap = (minOf(frame, partner.recordEndFrame) - maxOf(clip.recordStartFrame, partner.recordStartFrame)).coerceAtLeast(0L)
                        val rightOverlap = (minOf(clip.recordEndFrame, partner.recordEndFrame) - maxOf(frame, partner.recordStartFrame)).coerceAtLeast(0L)
                        if (rightOverlap > leftOverlap) {
                            unsplitPartnerNewLink[partner.id] = rightId
                            null to partner.id
                        } else {
                            partner.id to null
                        }
                    }
                }
            }

            val leftHalf = clip.copy(
                durationFrames = leftDuration,
                sourceStartFrame = leftSrcStart,
                speedPoints = leftPts,
                endTransition = null,
                linkedClipId = leftLinkedId
            )
            val rightHalf = clip.copy(
                id = rightId,
                recordStartFrame = frame,
                durationFrames = rightDuration,
                sourceStartFrame = rightSrcStart,
                speedPoints = rightPts,
                properties = clip.properties.copy(speedPercent = rightBaseSpeed),
                startTransition = null,
                linkedClipId = rightLinkedId
            )
            rawUpdatedClips.add(leftHalf)
            rawUpdatedClips.add(rightHalf)
        }

        val finalClips = if (unsplitPartnerNewLink.isEmpty()) {
            rawUpdatedClips
        } else {
            rawUpdatedClips.map { c ->
                val remapped = unsplitPartnerNewLink[c.id]
                if (remapped != null) c.copy(linkedClipId = remapped) else c
            }
        }

        return timeline.copy(clips = finalClips)
    }


    /**
     * Deletes [clipIds] via Lift (`rippleDelete == false`, leaves gap) or Ripple Delete (`rippleDelete == true`,
     * closes gap and compensates unlocked `isSyncLocked` tracks, timeline markers, and In/Out marks).
     *
     * 日本語: 選択クリップを削除します (`rippleDelete == false`: ギャップを残すリフト削除、
     * `rippleDelete == true`: ギャップを詰めてシンクロック有効トラック・マーカー・In/Out点を同期シフトするリップル削除)。
     */
    fun deleteSelectedClips(
        timeline: TimelineModel,
        clipIds: Set<String>,
        rippleDelete: Boolean,
        isCutPagePrimaryTrack: Boolean = false,
        expandLinked: Boolean = false
    ): TimelineModel {
        val effectiveIds = expandWithLinkedIfEnabled(timeline, clipIds, expandLinked)
        if (effectiveIds.isEmpty()) return timeline
        val trackMap = timeline.tracks.associateBy { it.type to it.index }

        val toDelete = timeline.clips.filter { clip ->
            clip.id in effectiveIds && trackMap[clip.trackType to clip.trackIndex]?.isLocked != true
        }
        if (toDelete.isEmpty()) return timeline
        val deletedIdSet = toDelete.map { it.id }.toSet()

        // Determine if this delete ripples.
        val shouldRipple = when {
            rippleDelete -> true
            isCutPagePrimaryTrack -> {
                val hasPrimaryTrackClip = toDelete.any { it.trackIndex == 1 && it.trackType != TrackType.SUBTITLE }
                if (hasPrimaryTrackClip) {
                    true
                } else {
                    // Cut Page Conditional Ripple Law: Track 2+ ripples only if Track 1 has no underlying clip!
                    val v1Clips = timeline.clips.filter {
                        it.id !in deletedIdSet && it.trackType == TrackType.VIDEO && it.trackIndex == 1
                    }
                    toDelete.any { del ->
                        v1Clips.none { v1 -> v1.recordStartFrame < del.recordEndFrame && v1.recordEndFrame > del.recordStartFrame }
                    }
                }
            }
            else -> false
        }

        var remaining = timeline.clips
            .filterNot { it.id in deletedIdSet }
            .map { clip ->
                if (clip.linkedClipId != null && clip.linkedClipId in deletedIdSet) {
                    clip.copy(linkedClipId = null)
                } else {
                    clip
                }
            }

        if (!shouldRipple) {
            return timeline.copy(clips = remaining)
        }

        // Merge deleted spans so linked V1+A1 clips (including J-cut / L-cut split edits) ripple once, not twice!
        val mergedSpans = mergeIntervals(toDelete.map { it.recordStartFrame to it.recordEndFrame })
        val deletedTrackKeys = toDelete.map { it.trackType to it.trackIndex }.toSet()
        var markers = timeline.markers
        var markIn = timeline.markInFrame
        var markOut = timeline.markOutFrame

        // Process from rightmost span to leftmost span.
        for ((spanStart, spanEnd) in mergedSpans.asReversed()) {
            val spanWidth = spanEnd - spanStart
            if (spanWidth <= 0L) continue

            val spanDeletedClips = toDelete.filter {
                it.recordStartFrame < spanEnd && it.recordEndFrame > spanStart
            }
            val delEndByTrack: Map<Pair<TrackType, Int>, Long> = spanDeletedClips
                .groupBy { it.trackType to it.trackIndex }
                .mapValues { (_, list) -> list.maxOf { it.recordEndFrame } }

            val byTrack = remaining.groupBy { it.trackType to it.trackIndex }

            // Compute common minimum allowed shift across all unlocked affected / sync-locked tracks
            // so J-cuts & L-cuts NEVER shift V1 and A1 by different frame counts!
            val trackAllowedShifts = ArrayList<Long>()
            for (track in timeline.tracks) {
                if (track.isLocked) continue
                val trackKey = track.type to track.index
                val canRippleTrack = trackKey in deletedTrackKeys ||
                    track.isSyncLocked ||
                    isCutPagePrimaryTrack
                if (!canRippleTrack) continue
                // Subtitle tracks with no deleted clips do not clamp editorial V/A sync-lock shifts
                if (track.type == TrackType.SUBTITLE && trackKey !in deletedTrackKeys) continue

                val sorted = (byTrack[trackKey] ?: emptyList()).sortedBy { it.recordStartFrame }
                val pivot = delEndByTrack[trackKey] ?: spanEnd
                val firstDownstream = sorted.firstOrNull { it.recordStartFrame >= pivot && !it.positionLocked }
                val prevSurvivingEnd = sorted
                    .filter { it.recordStartFrame < pivot }
                    .maxOfOrNull { it.recordEndFrame } ?: 0L

                // Stationary spanning clips starting < spanStart on non-deleted tracks stay untouched
                // and must NOT block V1+A1 from rippling by spanWidth!
                if (firstDownstream != null && (trackKey in deletedTrackKeys || prevSurvivingEnd <= spanEnd)) {
                    val gapBeforeDownstream = (firstDownstream.recordStartFrame - maxOf(spanStart, prevSurvivingEnd))
                        .coerceAtLeast(0L)
                    trackAllowedShifts.add(minOf(spanWidth, gapBeforeDownstream))
                }
            }

            val actualShift = if (trackAllowedShifts.isEmpty()) {
                spanWidth
            } else {
                trackAllowedShifts.minOrNull() ?: spanWidth
            }
            if (actualShift <= 0L) continue

            val nextRemaining = ArrayList<TimelineClip>(remaining.size)
            for ((trackKey, trackClips) in byTrack) {
                val track = trackMap[trackKey]
                val canRippleTrack = track != null && !track.isLocked && (
                    trackKey in deletedTrackKeys ||
                        track.isSyncLocked ||
                        isCutPagePrimaryTrack
                    )
                if (!canRippleTrack) {
                    nextRemaining.addAll(trackClips)
                    continue
                }
                val pivot = delEndByTrack[trackKey] ?: spanEnd
                val sorted = trackClips.sortedBy { it.recordStartFrame }
                var prevEnd = 0L
                for (c in sorted) {
                    if (c.recordStartFrame >= pivot && !c.positionLocked) {
                        val shiftedStart = (c.recordStartFrame - actualShift).coerceAtLeast(prevEnd)
                        val updated = c.copy(recordStartFrame = shiftedStart)
                        nextRemaining.add(updated)
                        prevEnd = maxOf(prevEnd, updated.recordEndFrame)
                    } else {
                        nextRemaining.add(c)
                        prevEnd = maxOf(prevEnd, c.recordEndFrame)
                    }
                }
            }
            remaining = nextRemaining

            fun shiftFrameForSpan(f: Long): Long = when {
                f >= spanEnd -> (f - actualShift).coerceAtLeast(spanStart)
                f > spanStart -> f.coerceAtMost(spanEnd - actualShift).coerceAtLeast(spanStart)
                else -> f
            }
            if (markers.isNotEmpty()) {
                markers = markers
                    .map { m -> m.copy(frameId = shiftFrameForSpan(m.frameId)) }
                    .distinctBy { it.frameId }
                    .sortedBy { it.frameId }
            }
            markIn = markIn?.let(::shiftFrameForSpan)
            markOut = markOut?.let(::shiftFrameForSpan)?.takeIf { markIn == null || it > markIn }
        }

        return timeline.copy(
            clips = remaining,
            markers = markers,
            markInFrame = markIn,
            markOutFrame = markOut
        )
    }

    /**
     * Lifts (`rippleExtract == false`, `Backspace`) or Extracts (`rippleExtract == true`, `Shift+Backspace`)
     * the timeline `[rangeStart, rangeEnd)` span across unlocked Auto-Select tracks.
     *
     * 日本語: ロックされていないオートセレクト有効トラックに対して `[rangeStart, rangeEnd)` 区間のリフト消去または
     * リップル抽出 (区間削除＋下流およびマーカーの前詰め) を実行します。
     */
    fun liftOrExtractTimelineRange(
        timeline: TimelineModel,
        rangeStart: Long,
        rangeEnd: Long,
        rippleExtract: Boolean
    ): TimelineModel {
        val start = rangeStart.coerceAtLeast(0L)
        if (rangeEnd <= start) return timeline
        val spanDur = rangeEnd - start

        val unlockedTracks = timeline.tracks.filter { !it.isLocked }
        if (unlockedTracks.isEmpty()) return timeline
        val autoSelectTracks = unlockedTracks.filter { it.isAutoSelect }
        val targetTracks = autoSelectTracks.ifEmpty { unlockedTracks }
        val affectedKeys = targetTracks.map { it.type to it.index }.toSet()

        val clearRanges = targetTracks.map { trk ->
            Triple(trk.type, trk.index, start to rangeEnd)
        }
        val clearedClips = clearRangesPreservingLinks(timeline.clips, clearRanges)

        if (!rippleExtract) {
            return timeline.copy(
                clips = clearedClips,
                markInFrame = null,
                markOutFrame = null,
                playheadFrame = start
            )
        }

        val trackMap = timeline.tracks.associateBy { it.type to it.index }
        val byTrack = clearedClips.groupBy { it.trackType to it.trackIndex }
        val rippledClips = ArrayList<TimelineClip>(clearedClips.size)
        for ((trkKey, trkClips) in byTrack) {
            val trk = trackMap[trkKey]
            val canShift = trk != null && !trk.isLocked && (trkKey in affectedKeys || trk.isSyncLocked)
            if (!canShift) {
                rippledClips.addAll(trkClips)
                continue
            }
            val sorted = trkClips.sortedBy { it.recordStartFrame }
            var prevEnd = 0L
            for (c in sorted) {
                if (c.recordStartFrame >= rangeEnd && !c.positionLocked) {
                    val shifted = c.copy(recordStartFrame = (c.recordStartFrame - spanDur).coerceAtLeast(prevEnd))
                    rippledClips.add(shifted)
                    prevEnd = maxOf(prevEnd, shifted.recordEndFrame)
                } else {
                    rippledClips.add(c)
                    prevEnd = maxOf(prevEnd, c.recordEndFrame)
                }
            }
        }

        val updatedMarkers = timeline.markers
            .filterNot { it.frameId in start until rangeEnd }
            .map { m ->
                if (m.frameId >= rangeEnd) {
                    m.copy(frameId = (m.frameId - spanDur).coerceAtLeast(start))
                } else {
                    m
                }
            }
            .distinctBy { it.frameId }
            .sortedBy { it.frameId }

        return timeline.copy(
            clips = rippledClips,
            markers = updatedMarkers,
            markInFrame = null,
            markOutFrame = null,
            playheadFrame = start
        )
    }

    internal fun clipSpeedFactor(c: TimelineClip): Double {
        val s = c.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
        return if (s <= 0.001f) 0.0 else (s / 100.0).coerceAtLeast(0.001)
    }

    internal fun isUnboundedSourceClip(c: TimelineClip): Boolean =
        c.mediaPoolItemId == null ||
            c.generatorType != null ||
            c.ografTemplateId != null ||
            c.sourceMaxFrames <= 0L

    internal fun headTrimBounds(c: TimelineClip, clampTimelineZero: Boolean): Pair<Long, Long> {
        val hi = c.durationFrames - 1L
        val sf = clipSpeedFactor(c)
        val minBySource = if (sf <= 0.0 || isUnboundedSourceClip(c)) {
            -(Long.MAX_VALUE / 4)
        } else if (c.properties.reverseSpeed) {
            val consumedSrc = (c.durationFrames * sf).roundToLong()
            val upperAvail = (c.sourceMaxFrames - (c.sourceStartFrame + consumedSrc)).coerceAtLeast(0L)
            -(upperAvail / sf).toLong()
        } else {
            -(c.sourceStartFrame.coerceAtLeast(0L) / sf).toLong()
        }
        val lo = if (clampTimelineZero) {
            maxOf(-c.recordStartFrame.coerceAtLeast(0L), minBySource)
        } else {
            minBySource
        }
        return lo to hi
    }

    internal fun applyHeadTrimToClip(c: TimelineClip, effDelta: Long, moveRecordStart: Boolean): TimelineClip {
        val sf = clipSpeedFactor(c)
        val newDur = (c.durationFrames - effDelta).coerceAtLeast(1L)
        val newStart = if (moveRecordStart) (c.recordStartFrame + effDelta).coerceAtLeast(0L) else c.recordStartFrame
        val newSrcStart = if (c.properties.reverseSpeed || sf <= 0.0) {
            c.sourceStartFrame
        } else {
            (c.sourceStartFrame + (effDelta * sf).roundToLong()).coerceAtLeast(0L)
        }
        return c.copy(
            recordStartFrame = newStart,
            durationFrames = newDur,
            sourceStartFrame = newSrcStart
        )
    }

    internal fun tailTrimBounds(c: TimelineClip): Pair<Long, Long> {
        val lo = -(c.durationFrames - 1L)
        val sf = clipSpeedFactor(c)
        val hi = if (sf <= 0.0 || isUnboundedSourceClip(c)) {
            Long.MAX_VALUE / 4
        } else if (c.properties.reverseSpeed) {
            (c.sourceStartFrame.coerceAtLeast(0L) / sf).toLong()
        } else {
            val consumedSrc = (c.durationFrames * sf).roundToLong()
            val tailAvail = (c.sourceMaxFrames - (c.sourceStartFrame + consumedSrc)).coerceAtLeast(0L)
            (tailAvail / sf).toLong()
        }
        return lo to hi
    }

    internal fun applyTailTrimToClip(c: TimelineClip, effDelta: Long): TimelineClip {
        val sf = clipSpeedFactor(c)
        val newDur = (c.durationFrames + effDelta).coerceAtLeast(1L)
        val newSrcStart = if (c.properties.reverseSpeed && sf > 0.0) {
            (c.sourceStartFrame - (effDelta * sf).roundToLong()).coerceAtLeast(0L)
        } else {
            c.sourceStartFrame
        }
        return c.copy(
            durationFrames = newDur,
            sourceStartFrame = newSrcStart
        )
    }

    internal fun slipDeltaBounds(c: TimelineClip): Pair<Long, Long> {
        val sf = clipSpeedFactor(c)
        if (sf <= 0.0) return 0L to 0L
        val consumedSrc = (c.durationFrames * sf).roundToLong()
        val unbounded = isUnboundedSourceClip(c)
        val maxSrcStart = if (!unbounded) (c.sourceMaxFrames - consumedSrc).coerceAtLeast(0L) else Long.MAX_VALUE / 2
        return if (c.properties.reverseSpeed) {
            val lo = -(c.sourceStartFrame.coerceAtLeast(0L) / sf).toLong()
            val hi = if (!unbounded) ((maxSrcStart - c.sourceStartFrame).coerceAtLeast(0L) / sf).toLong() else Long.MAX_VALUE / 4
            lo to hi
        } else {
            val lo = if (!unbounded) -((maxSrcStart - c.sourceStartFrame).coerceAtLeast(0L) / sf).toLong() else -(Long.MAX_VALUE / 4)
            val hi = (c.sourceStartFrame.coerceAtLeast(0L) / sf).toLong()
            lo to hi
        }
    }

    internal fun applySlipToClip(c: TimelineClip, effDelta: Long): TimelineClip {
        val sf = clipSpeedFactor(c)
        if (sf <= 0.0) return c
        val consumedSrc = (c.durationFrames * sf).roundToLong()
        val maxSrcStart = if (!isUnboundedSourceClip(c)) {
            (c.sourceMaxFrames - consumedSrc).coerceAtLeast(0L)
        } else {
            Long.MAX_VALUE / 2
        }
        val srcSlip = ((if (c.properties.reverseSpeed) effDelta else -effDelta) * sf).roundToLong()
        val newSrcStart = (c.sourceStartFrame + srcSlip).coerceIn(0L, maxSrcStart)
        return c.copy(sourceStartFrame = newSrcStart)
    }


    /**
     * Moves a single clip (and its linked V/A counterpart when [moveLinked] is enabled) to [newStartFrame]
     * and [newTrackIndex], clamping J/L-cut pairs against frame `0` so linked offsets never desynchronize,
     * and overwriting overlapped stationary spans while preserving surviving links.
     *
     * 日本語: 単一クリップ (およびリンク有効時はペアクリップ) を指定開始フレーム・トラックへ移動します。
     * Jカット/Lカットがフレーム0でズレないよう移動量をクランプし、移動先で重なる既存クリップをリンク維持のままトリム/分割します。
     */
    fun moveClip(
        timeline: TimelineModel,
        clipId: String,
        newStartFrame: Long,
        newTrackIndex: Int,
        moveLinked: Boolean = true
    ): TimelineModel {
        val primary = timeline.clips.firstOrNull { it.id == clipId } ?: return timeline
        if (primary.positionLocked) return timeline

        val clampedTrackIdx = newTrackIndex.coerceAtLeast(1)
        var workingTimeline = ensureTrackExists(timeline, primary.trackType, clampedTrackIdx)
        val srcTrack = workingTimeline.tracks.firstOrNull { it.type == primary.trackType && it.index == primary.trackIndex }
        val dstTrack = workingTimeline.tracks.firstOrNull { it.type == primary.trackType && it.index == clampedTrackIdx }
        if (srcTrack?.isLocked == true || dstTrack?.isLocked == true) return timeline

        val deltaTrack = clampedTrackIdx - primary.trackIndex
        val linkedClip = if (moveLinked && primary.linkedClipId != null) {
            workingTimeline.clips.firstOrNull { it.id == primary.linkedClipId }
        } else null

        var linkedDstIdx = 1
        val canMoveLinked = if (linkedClip != null) {
            if (linkedClip.positionLocked) return timeline
            linkedDstIdx = (linkedClip.trackIndex + deltaTrack).coerceAtLeast(1)
            workingTimeline = ensureTrackExists(workingTimeline, linkedClip.trackType, linkedDstIdx)
            val lSrc = workingTimeline.tracks.firstOrNull { it.type == linkedClip.trackType && it.index == linkedClip.trackIndex }
            val lDst = workingTimeline.tracks.firstOrNull { it.type == linkedClip.trackType && it.index == linkedDstIdx }
            if (lSrc?.isLocked == true || lDst?.isLocked == true) return timeline
            linkedClip
        } else null

        // Clamp deltaStart by -minOf(primary.recordStartFrame, linked.recordStartFrame) so J-cuts never desync at frame 0!
        val rawDeltaStart = newStartFrame - primary.recordStartFrame
        val minDeltaStart = -minOf(primary.recordStartFrame, canMoveLinked?.recordStartFrame ?: primary.recordStartFrame)
        val deltaStart = maxOf(rawDeltaStart, minDeltaStart)

        val movedPrimary = primary.copy(
            recordStartFrame = (primary.recordStartFrame + deltaStart).coerceAtLeast(0L),
            trackIndex = clampedTrackIdx
        )
        val movedLinked = canMoveLinked?.copy(
            recordStartFrame = (canMoveLinked.recordStartFrame + deltaStart).coerceAtLeast(0L),
            trackIndex = linkedDstIdx
        )

        val movingIds = setOfNotNull(movedPrimary.id, movedLinked?.id)
        val stationaryClips = workingTimeline.clips.filterNot { it.id in movingIds }
        val clearRanges = buildList {
            add(Triple(movedPrimary.trackType, movedPrimary.trackIndex, movedPrimary.recordStartFrame to movedPrimary.recordEndFrame))
            if (movedLinked != null) {
                add(Triple(movedLinked.trackType, movedLinked.trackIndex, movedLinked.recordStartFrame to movedLinked.recordEndFrame))
            }
        }
        val clearedStationary = clearRangesPreservingLinks(stationaryClips, clearRanges)

        val finalClips = buildList {
            addAll(clearedStationary)
            add(movedPrimary)
            if (movedLinked != null) add(movedLinked)
        }
        return workingTimeline.copy(clips = finalClips)
    }


    /**
     * Moves a multi-clip selection rigidly relative to [leadClipId], preserving all inter-clip timing and
     * track offsets while auto-creating destination tracks as needed.
     *
     * 日本語: 複数選択されたクリップ群を [leadClipId] を基準に相対位置とトラック間隔を維持したまま一括移動します。
     */
    fun moveClips(
        timeline: TimelineModel,
        clipIds: Set<String>,
        leadClipId: String,
        newLeadStartFrame: Long,
        newLeadTrackIndex: Int? = null,
        moveLinked: Boolean = true
    ): TimelineModel {
        val expandedIds = expandWithLinkedIfEnabled(timeline, clipIds + leadClipId, moveLinked)
        val lead = timeline.clips.firstOrNull { it.id == leadClipId } ?: return timeline
        if (expandedIds.size <= 2 && (expandedIds - setOfNotNull(lead.id, lead.linkedClipId)).isEmpty()) {
            return moveClip(
                timeline = timeline,
                clipId = leadClipId,
                newStartFrame = newLeadStartFrame,
                newTrackIndex = newLeadTrackIndex ?: lead.trackIndex,
                moveLinked = moveLinked
            )
        }
        val trackMap = timeline.tracks.associateBy { it.type to it.index }
        val movingClips = timeline.clips.filter { c ->
            c.id in expandedIds && !c.positionLocked && trackMap[c.trackType to c.trackIndex]?.isLocked != true
        }
        if (movingClips.isEmpty() || movingClips.none { it.id == leadClipId }) return timeline

        val rawDeltaStart = newLeadStartFrame - lead.recordStartFrame
        val minGroupStart = movingClips.minOf { it.recordStartFrame }
        val deltaStart = maxOf(rawDeltaStart, -minGroupStart)
        val deltaTrack = (newLeadTrackIndex ?: lead.trackIndex).coerceAtLeast(1) - lead.trackIndex

        var working = timeline
        val movedList = ArrayList<TimelineClip>(movingClips.size)
        for (c in movingClips) {
            val dstIdx = if (c.trackType != TrackType.SUBTITLE) {
                (c.trackIndex + deltaTrack).coerceAtLeast(1)
            } else {
                c.trackIndex
            }
            working = ensureTrackExists(working, c.trackType, dstIdx)
            if (working.tracks.firstOrNull { it.type == c.trackType && it.index == dstIdx }?.isLocked == true) {
                return timeline
            }
            movedList.add(
                c.copy(
                    recordStartFrame = (c.recordStartFrame + deltaStart).coerceAtLeast(0L),
                    trackIndex = dstIdx
                )
            )
        }

        val movingIdSet = movedList.map { it.id }.toSet()
        val stationary = working.clips.filterNot { it.id in movingIdSet }
        val clearRanges = movedList.map { m ->
            Triple(m.trackType, m.trackIndex, m.recordStartFrame to m.recordEndFrame)
        }
        val cleared = clearRangesPreservingLinks(stationary, clearRanges)
        return working.copy(clips = cleared + movedList)
    }


    /**
     * Appends a new Video, Audio, or Subtitle track (`V(n+1)`, `A(n+1)`, or `ST(n+1)`), upholding the
     * single-active-subtitle-track invariant when existing subtitle tracks are already enabled.
     *
     * 日本語: 新しいビデオ・オーディオ・字幕トラックを追加します (既存の字幕トラックが有効な場合、新規字幕トラックは非アクティブ状態で作成されます)。
     */
    fun addTrack(timeline: TimelineModel, type: TrackType): TimelineModel {
        val nextIndex = (timeline.tracks.filter { it.type == type }.maxOfOrNull { it.index } ?: 0) + 1
        val (idPrefix, namePrefix) = when (type) {
            TrackType.VIDEO -> "v" to "Video"
            TrackType.AUDIO -> "a" to "Audio"
            TrackType.SUBTITLE -> "st" to "Subtitle"
        }
        // At most 1 Subtitle track can be enabled at once!
        val initialEnabled = if (type == TrackType.SUBTITLE) {
            timeline.tracks.none { it.type == TrackType.SUBTITLE && it.isEnabled }
        } else {
            true
        }
        val newTrack = TimelineTrack(
            id = "$idPrefix$nextIndex",
            type = type,
            index = nextIndex,
            name = "$namePrefix $nextIndex",
            isEnabled = initialEnabled
        )
        return timeline.copy(tracks = timeline.tracks + newTrack)
    }

    /**
     * INVARIANT: Single Active Subtitle Track! Enabling one ST track disables all other ST tracks.
     *
     * 日本語: 指定トラックの有効/無効を切り替えます。字幕トラックを有効化した場合は他の全字幕トラックを自動的に無効化します。
     */
    fun toggleTrackEnabled(timeline: TimelineModel, trackId: String): TimelineModel {
        val target = timeline.tracks.firstOrNull { it.id == trackId } ?: return timeline
        val nextEnabled = !target.isEnabled
        val updatedTracks = timeline.tracks.map { track ->
            when {
                track.id == trackId -> track.copy(isEnabled = nextEnabled)
                target.type == TrackType.SUBTITLE && nextEnabled && track.type == TrackType.SUBTITLE ->
                    track.copy(isEnabled = false)
                else -> track
            }
        }
        return timeline.copy(tracks = updatedTracks)
    }


    /**
     * Finds the nearest clip start/end cut point strictly after (`forward == true`) or before (`forward == false`)
     * [fromFrame] across all tracks (`Up` / `Down` transport navigation).
     *
     * 日本語: 全トラックの編集点 (クリップ開始・終了境界) から、[fromFrame] の直後または直前の編集点フレームを検索します。
     */
    fun findNearestEditPoint(timeline: TimelineModel, fromFrame: Long, forward: Boolean): Long {
        val editPoints = collectEditPoints(timeline)
        if (editPoints.isEmpty()) return 0L
        return if (forward) {
            editPoints.firstOrNull { it > fromFrame } ?: editPoints.last()
        } else {
            editPoints.lastOrNull { it < fromFrame } ?: 0L
        }
    }

    /**
     * Inserts or updates a timeline marker at [marker.frameId], deduplicating `frameId` so Compose
     * LazyLists keyed on `frameId` can never encounter duplicate marker keys.
     *
     * 日本語: `marker.frameId` 位置にタイムラインマーカーを追加または更新します (同一フレームの重複キーを排除して昇順整列します)。
     */
    fun addOrUpdateMarker(timeline: TimelineModel, marker: MarkerModel): TimelineModel {
        val updated = (timeline.markers.filterNot { it.frameId == marker.frameId } + marker)
            .sortedBy { it.frameId }
        return timeline.copy(markers = updated)
    }


    // --- Delegated to TimelineEditTrimTransitionsAndGaps.kt (互換フォワーダ) ---
    fun trimClip(timeline: TimelineModel, clipId: String, operation: TrimOperation, deltaFrames: Long, trimLinked: Boolean = false): TimelineModel = trimClipImpl(timeline = timeline, clipId = clipId, operation = operation, deltaFrames = deltaFrames, trimLinked = trimLinked)
    fun rollTrim(timeline: TimelineModel, clipId: String, deltaFrames: Long, rollIncomingEdge: Boolean = false, trimLinked: Boolean = true): TimelineModel = rollTrimImpl(timeline = timeline, clipId = clipId, deltaFrames = deltaFrames, rollIncomingEdge = rollIncomingEdge, trimLinked = trimLinked)
    fun slipClip(timeline: TimelineModel, clipId: String, deltaFrames: Long, trimLinked: Boolean = true): TimelineModel = slipClipImpl(timeline = timeline, clipId = clipId, deltaFrames = deltaFrames, trimLinked = trimLinked)
    fun slideClip(timeline: TimelineModel, clipId: String, deltaFrames: Long, trimLinked: Boolean = true): TimelineModel = slideClipImpl(timeline = timeline, clipId = clipId, deltaFrames = deltaFrames, trimLinked = trimLinked)
    fun retimeClip(timeline: TimelineModel, clipId: String, newSpeedPercent: Float, reverseSpeed: Boolean? = null, rippleTimeline: Boolean = false, retimeLinked: Boolean = true): TimelineModel = retimeClipImpl(timeline = timeline, clipId = clipId, newSpeedPercent = newSpeedPercent, reverseSpeed = reverseSpeed, rippleTimeline = rippleTimeline, retimeLinked = retimeLinked)
    fun applyTransitionSmart(timeline: TimelineModel, transition: TransitionSpec, targetTrackType: TrackType = TrackType.VIDEO, selectedClipIds: Set<String> = emptySet(), targetCutFrameOverride: Long? = null, targetTrackIndexOverride: Int? = null, trimIfInsufficientHandles: Boolean = false, linkedSelection: Boolean = true): TimelineModel = applyTransitionSmartImpl(timeline = timeline, transition = transition, targetTrackType = targetTrackType, selectedClipIds = selectedClipIds, targetCutFrameOverride = targetCutFrameOverride, targetTrackIndexOverride = targetTrackIndexOverride, trimIfInsufficientHandles = trimIfInsufficientHandles, linkedSelection = linkedSelection)
    fun applyTransitionSmart(timeline: TimelineModel, transition: TransitionSpec, selectedClipIds: Set<String> = emptySet(), playheadFrame: Long = timeline.playheadFrame, audioTransition: Boolean, trimIfInsufficientHandles: Boolean = false, linkedSelection: Boolean = true): TimelineModel = applyTransitionSmartImpl(timeline = timeline, transition = transition, selectedClipIds = selectedClipIds, playheadFrame = playheadFrame, audioTransition = audioTransition, trimIfInsufficientHandles = trimIfInsufficientHandles, linkedSelection = linkedSelection)
    fun removeTransitionAtFrame(timeline: TimelineModel, cutFrame: Long, trackType: TrackType = TrackType.VIDEO, trackIndex: Int? = null): TimelineModel = removeTransitionAtFrameImpl(timeline = timeline, cutFrame = cutFrame, trackType = trackType, trackIndex = trackIndex)
    fun purgeMediaPoolItemsFromProject(project: ResolveProject, targetMediaIds: Set<String>): Pair<ResolveProject, Set<String>> = purgeMediaPoolItemsFromProjectImpl(project = project, targetMediaIds = targetMediaIds)
    fun deleteAllGaps(timeline: TimelineModel): TimelineModel = deleteAllGapsImpl(timeline = timeline)
    fun findGapAtFrame(timeline: TimelineModel, trackType: TrackType, trackIndex: Int, frame: Long): SelectedTimelineGap? = findGapAtFrameImpl(timeline = timeline, trackType = trackType, trackIndex = trackIndex, frame = frame)
    fun rippleDeleteGap(timeline: TimelineModel, gap: SelectedTimelineGap): TimelineModel = rippleDeleteGapImpl(timeline = timeline, gap = gap)

    // --- Delegated to TimelineEditMulticamAndContainers.kt (互換フォワーダ) ---
    fun ensureTrackExists(timeline: TimelineModel, type: TrackType, targetIndex: Int): TimelineModel = ensureTrackExistsImpl(timeline = timeline, type = type, targetIndex = targetIndex)
    fun clearRangesPreservingLinks(clips: List<TimelineClip>, ranges: List<Triple<TrackType, Int, Pair<Long, Long>>>): List<TimelineClip> = clearRangesPreservingLinksImpl(clips = clips, ranges = ranges)
    fun ensureMulticamAngleTimeline(project: ResolveProject, multicamMediaId: String): Pair<ResolveProject, String>? = ensureMulticamAngleTimelineImpl(project = project, multicamMediaId = multicamMediaId)
    fun syncMulticamAnglesFromNestedTimeline(project: ResolveProject, nestedTimelineId: String): ResolveProject = syncMulticamAnglesFromNestedTimelineImpl(project = project, nestedTimelineId = nestedTimelineId)
    fun createCompoundClip(project: ResolveProject, timelineId: String = project.activeTimelineId ?: "", selectedClipIds: Set<String>, compoundName: String = "Compound Clip 1", binId: String = "master", startTimecode: String = "01:00:00:00", expandLinked: Boolean = true): ResolveProject = createCompoundClipImpl(project = project, timelineId = timelineId, selectedClipIds = selectedClipIds, compoundName = compoundName, binId = binId, startTimecode = startTimecode, expandLinked = expandLinked)
    fun decomposeCompoundClip(project: ResolveProject, timelineId: String = project.activeTimelineId ?: "", compoundClipId: String): ResolveProject = decomposeCompoundClipImpl(project = project, timelineId = timelineId, compoundClipId = compoundClipId)
    fun cutOrSwitchMulticamAngle(timeline: TimelineModel, clipId: String, newAngleIndex: Int, atFrame: Long? = null, cutAtPlayhead: Boolean = false, switchVideo: Boolean = true, switchAudio: Boolean = false, maxAngleCount: Int = Int.MAX_VALUE): TimelineModel = cutOrSwitchMulticamAngleImpl(timeline = timeline, clipId = clipId, newAngleIndex = newAngleIndex, atFrame = atFrame, cutAtPlayhead = cutAtPlayhead, switchVideo = switchVideo, switchAudio = switchAudio, maxAngleCount = maxAngleCount)
    fun extendEditToPlayhead(timeline: TimelineModel, selectedClipIds: Set<String>, trimLinked: Boolean = true): TimelineModel = extendEditToPlayheadImpl(timeline = timeline, selectedClipIds = selectedClipIds, trimLinked = trimLinked)
    fun nudgeSelectedClips(timeline: TimelineModel, selectedClipIds: Set<String>, deltaFrames: Long, nudgeLinked: Boolean = true): TimelineModel = nudgeSelectedClipsImpl(timeline = timeline, selectedClipIds = selectedClipIds, deltaFrames = deltaFrames, nudgeLinked = nudgeLinked)
    fun nudgeClips(timeline: TimelineModel, clipIds: Set<String>, deltaFrames: Long, expandLinked: Boolean = true): TimelineModel = nudgeClipsImpl(timeline = timeline, clipIds = clipIds, deltaFrames = deltaFrames, expandLinked = expandLinked)
    fun flattenMulticamClip(timeline: TimelineModel, mediaPool: List<MediaPoolItem>, clipId: String, projectTimelines: List<TimelineModel> = emptyList()): TimelineModel = flattenMulticamClipImpl(timeline = timeline, mediaPool = mediaPool, clipId = clipId, projectTimelines = projectTimelines)
    fun flattenMulticamClips(timeline: TimelineModel, mediaPool: List<MediaPoolItem>, clipIds: Set<String>, projectTimelines: List<TimelineModel> = emptyList()): TimelineModel = flattenMulticamClipsImpl(timeline = timeline, mediaPool = mediaPool, clipIds = clipIds, projectTimelines = projectTimelines)

    // --- Delegated to TimelineEditSpeedAndClipOps.kt (互換フォワーダ) ---
    fun activeSpeedSegmentIndexAtFrame(clip: TimelineClip, timelineFrame: Long): Int = activeSpeedSegmentIndexAtFrameImpl(clip = clip, timelineFrame = timelineFrame)
    fun activeSegmentSpeedAtFrame(clip: TimelineClip, timelineFrame: Long): Float = activeSegmentSpeedAtFrameImpl(clip = clip, timelineFrame = timelineFrame)
    fun retimeSpeedSegment(timeline: TimelineModel, clipId: String, segmentIndex: Int, newSpeedPercent: Float, rippleTimeline: Boolean = false, retimeLinked: Boolean = true): TimelineModel = retimeSpeedSegmentImpl(timeline = timeline, clipId = clipId, segmentIndex = segmentIndex, newSpeedPercent = newSpeedPercent, rippleTimeline = rippleTimeline, retimeLinked = retimeLinked)
    fun removeSpeedPoint(timeline: TimelineModel, clipId: String, speedPointIndex: Int, rippleTimeline: Boolean = false, retimeLinked: Boolean = true): TimelineModel = removeSpeedPointImpl(timeline = timeline, clipId = clipId, speedPointIndex = speedPointIndex, rippleTimeline = rippleTimeline, retimeLinked = retimeLinked)
    fun moveSpeedPoint(timeline: TimelineModel, clipId: String, speedPointIndex: Int, newTimelineOffsetFrames: Long, adjustSegmentSpeed: Boolean = false, retimeLinked: Boolean = true): TimelineModel = moveSpeedPointImpl(timeline = timeline, clipId = clipId, speedPointIndex = speedPointIndex, newTimelineOffsetFrames = newTimelineOffsetFrames, adjustSegmentSpeed = adjustSegmentSpeed, retimeLinked = retimeLinked)
    fun addOrUpdateSpeedPoint(timeline: TimelineModel, clipId: String, timelineOffsetFrames: Long, speedPercent: Float, smoothRamp: Boolean = true, rippleTimeline: Boolean = false, retimeLinked: Boolean = true): TimelineModel = addOrUpdateSpeedPointImpl(timeline = timeline, clipId = clipId, timelineOffsetFrames = timelineOffsetFrames, speedPercent = speedPercent, smoothRamp = smoothRamp, rippleTimeline = rippleTimeline, retimeLinked = retimeLinked)
    fun insertFreezeFrameSegment(timeline: TimelineModel, clipId: String, timelineFrame: Long = timeline.playheadFrame, freezeDurationFrames: Long = 48L): TimelineModel = insertFreezeFrameSegmentImpl(timeline = timeline, clipId = clipId, timelineFrame = timelineFrame, freezeDurationFrames = freezeDurationFrames)
    fun freezeFrameAtPlayhead(timeline: TimelineModel, clipId: String, timelineFrame: Long = timeline.playheadFrame, freezeDurationFrames: Long = 48L): TimelineModel = freezeFrameAtPlayheadImpl(timeline = timeline, clipId = clipId, timelineFrame = timelineFrame, freezeDurationFrames = freezeDurationFrames)
    fun duplicateClipToTrackAndFrame(timeline: TimelineModel, clipId: String, newRecordStartFrame: Long, newTrackIndex: Int? = null, duplicateLinked: Boolean = true): TimelineModel = duplicateClipToTrackAndFrameImpl(timeline = timeline, clipId = clipId, newRecordStartFrame = newRecordStartFrame, newTrackIndex = newTrackIndex, duplicateLinked = duplicateLinked)
    fun reorderClipRippleOnCutTimeline(timeline: TimelineModel, clipId: String, targetRecordFrame: Long, targetVideoTrackIndex: Int = 1): TimelineModel = reorderClipRippleOnCutTimelineImpl(timeline = timeline, clipId = clipId, targetRecordFrame = targetRecordFrame, targetVideoTrackIndex = targetVideoTrackIndex)
    fun swapClipAdjacent(timeline: TimelineModel, clipId: String, directionLeft: Boolean): TimelineModel = swapClipAdjacentImpl(timeline = timeline, clipId = clipId, directionLeft = directionLeft)
    fun applyPasteAttributes(timeline: TimelineModel, donorClip: TimelineClip, targetClipIds: Set<String>, selection: PasteAttributesSelection, audioDonorClip: TimelineClip? = null): TimelineModel = applyPasteAttributesImpl(timeline = timeline, donorClip = donorClip, targetClipIds = targetClipIds, selection = selection, audioDonorClip = audioDonorClip)
    fun deleteFairlightRange(timeline: TimelineModel, range: FairlightTimeRange, ripple: Boolean = false): TimelineModel = deleteFairlightRangeImpl(timeline = timeline, range = range, ripple = ripple)

    // --- Delegated to TimelineEditHoverAndEditPoints.kt (互換フォワーダ) ---
    fun hasZeroHeadHandle(clip: TimelineClip): Boolean = hasZeroHeadHandleImpl(clip = clip)
    fun hasZeroTailHandle(clip: TimelineClip): Boolean = hasZeroTailHandleImpl(clip = clip)
    fun isThroughEditPair(outgoing: TimelineClip?, incoming: TimelineClip?): Boolean = isThroughEditPairImpl(outgoing = outgoing, incoming = incoming)
    fun isEditPointAtMediaLimit(outClip: TimelineClip?, inClip: TimelineClip?, side: EditPointSide): Boolean = isEditPointAtMediaLimitImpl(outClip = outClip, inClip = inClip, side = side)
    fun isEditPointAtMediaLimit(timeline: TimelineModel, editPoint: SelectedEditPoint): Boolean = isEditPointAtMediaLimitImpl(timeline = timeline, editPoint = editPoint)
    fun hitTestTrackPointerZone(clipsOnTrack: List<TimelineClip>, trackType: TrackType, trackIndex: Int, pointerX: Float, pointerY: Float, laneHeightPx: Float, pxPerFrame: Float, toolMode: EditToolMode): TrackHoverHitResult = hitTestTrackPointerZoneImpl(clipsOnTrack = clipsOnTrack, trackType = trackType, trackIndex = trackIndex, pointerX = pointerX, pointerY = pointerY, laneHeightPx = laneHeightPx, pxPerFrame = pxPerFrame, toolMode = toolMode)
    fun findNearestSelectableEditPoint(timeline: TimelineModel, fromFrame: Long, preferredSide: EditPointSide? = null, patchedVideoTrackIndex: Int = 1): SelectedEditPoint? = findNearestSelectableEditPointImpl(timeline = timeline, fromFrame = fromFrame, preferredSide = preferredSide, patchedVideoTrackIndex = patchedVideoTrackIndex)
    fun trimSelectedEditPoint(timeline: TimelineModel, editPoint: SelectedEditPoint, deltaFrames: Long, toolMode: EditToolMode, trimLinked: Boolean = true): Pair<TimelineModel, SelectedEditPoint> = trimSelectedEditPointImpl(timeline = timeline, editPoint = editPoint, deltaFrames = deltaFrames, toolMode = toolMode, trimLinked = trimLinked)
    fun extendSelectedEditPointToPlayhead(timeline: TimelineModel, editPoint: SelectedEditPoint, playheadFrame: Long = timeline.playheadFrame, toolMode: EditToolMode = EditToolMode.SELECTION, trimLinked: Boolean = true): Pair<TimelineModel, SelectedEditPoint> = extendSelectedEditPointToPlayheadImpl(timeline = timeline, editPoint = editPoint, playheadFrame = playheadFrame, toolMode = toolMode, trimLinked = trimLinked)
    fun applyTransitionAtEditPoint(timeline: TimelineModel, editPoint: SelectedEditPoint, transition: TransitionSpec, applyLinkedAudioCrossfade: Boolean = false): TimelineModel = applyTransitionAtEditPointImpl(timeline = timeline, editPoint = editPoint, transition = transition, applyLinkedAudioCrossfade = applyLinkedAudioCrossfade)
    fun removeTransitionOrHealAtEditPoint(timeline: TimelineModel, editPoint: SelectedEditPoint): Pair<TimelineModel, String?> = removeTransitionOrHealAtEditPointImpl(timeline = timeline, editPoint = editPoint)
    fun syncOgrafAutoStopSchedule(clip: TimelineClip, fps: Double): TimelineClip = syncOgrafAutoStopScheduleImpl(clip = clip, fps = fps)
    fun deleteAllTimelineGaps(timeline: TimelineModel): TimelineModel = deleteAllTimelineGapsImpl(timeline = timeline)
    fun changeClipsDuration(timeline: TimelineModel, clipIds: Set<String>, newDurationFrames: Long, fps: Double = 24.0, ripple: Boolean = false, expandLinked: Boolean = true, mediaPool: Collection<MediaPoolItem> = emptyList()): TimelineModel = changeClipsDurationImpl(timeline = timeline, clipIds = clipIds, newDurationFrames = newDurationFrames, fps = fps, ripple = ripple, expandLinked = expandLinked, mediaPool = mediaPool)
    fun moveSelectedClipsVerticalTrack(timeline: TimelineModel, clipIds: Set<String>, trackDelta: Int): TimelineModel = moveSelectedClipsVerticalTrackImpl(timeline = timeline, clipIds = clipIds, trackDelta = trackDelta)
    internal fun nextClipId(prefix: String): String =
        "${prefix}_${clipIdSequence.incrementAndGet()}"
}
