/**
 * Three-point & four-point edit timing resolution matrix and all ten primary NLE edit actions
 * (`Insert`, `Overwrite`, `Replace`, `Fit to Fill`, `Place on Top`, `Ripple Overwrite`,
 * `Append at End`, `Smart Insert`, `Close Up`, and `Source Overwrite`).
 *
 * Timing Precedence & Track Rules:
 * - 3-Point / 4-Point Matrix: When all four marks (`sourceIn`, `sourceOut`, `timeline.markInFrame`,
 *   `timeline.markOutFrame`) are set, the timeline `[In..Out)` duration takes precedence for standard edits,
 *   whereas `FIT_TO_FILL` dynamically retimes `speedPercent` to map source `[In..Out)` into timeline `[In..Out)`,
 *   and `RIPPLE_OVERWRITE` replaces timeline `[In..Out)` with source `[In..Out)` while rippling downstream clips.
 * - Sync-Lock Ripple: `INSERT` splits and ripples `isSyncLocked` tracks at the insertion frame, but never splits
 *   bridging clips on unpatched tracks when Sync Lock is disabled.
 *
 * 日本語概要 (3点・4点編集タイミング解決および主要10編集アクション):
 * - ソース側およびタイムライン側の In/Out 点から編集区間を決定する 3点/4点編集マトリクスと、10種類の主要編集コマンド
 *   (`Insert`, `Overwrite`, `Replace`, `Fit to Fill`, `Place on Top`, `Ripple Overwrite`, `Append at End`,
 *   `Smart Insert`, `Close Up`, `Source Overwrite`) を実装します。
 * - 4点すべてが指定された場合、通常編集ではタイムライン側の `[In..Out)` 尺が優先されます。例外として、
 *   `FIT_TO_FILL` はソース区間がタイムライン区間に収まるよう再生速度 (`speedPercent`) を自動計算し、
 *   `RIPPLE_OVERWRITE` はタイムライン区間をソース区間尺で置換した差分だけ下流をリップル移動します。
 * - `INSERT` 実行時は、シンクロック (`isSyncLocked`) が有効なトラックのみ挿入点で分割・リップル移動を行い、
 *   シンクロック無効の未パッチトラックを跨ぐクリップは分割しません。
 */
package io.github.bookcut.studio.engine.nle

import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import kotlin.math.abs
import kotlin.math.roundToLong

// =========================================================================
// INTERNAL EDITORIAL ACTION IMPLEMENTATIONS / 内部編集アクション実装 (3点・4点編集)
// =========================================================================

internal data class ResolvedEditTiming(
    val recordStart: Long,
    val editDuration: Long,
    val sourceStart: Long
)

/**
 * Implements the exact 3-Point & 4-Point resolution matrix:
 * When all 4 marks exist, Timeline [In..Out] ALWAYS wins for standard edits (srcOut is ignored).
 *
 * 日本語: 3点・4点編集の優先順位マトリクスに従い `(recordStart, editDuration, sourceStart)` を決定します。
 * 4点すべてが存在する場合はタイムライン側の `[In..Out)` 尺を優先し、不足している点は対向するIn/Out点または再生ヘッドから逆算します。
 */
internal fun TimelineEditEngine.resolveStandardTiming(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L
): ResolvedEditTiming {
    val mediaDur = mediaItem.durationFrames.coerceAtLeast(1L)
    val isFiniteMedia = !isExtendableGeneratorOrStill(mediaItem) && mediaItem.durationFrames > 0L
    val defaultSrcStart = sourcePlayheadFrame.coerceIn(0L, (mediaDur - 1L).coerceAtLeast(0L))
    val srcIn = mediaItem.markInFrame
    val srcOut = mediaItem.markOutFrame?.takeIf { srcIn == null || it > srcIn }
    val tlIn = timeline.markInFrame
    val tlOut = timeline.markOutFrame?.takeIf { tlIn == null || it > tlIn }

    // Case 1: Both Timeline In and Out exist (covers 4-point AND 3-point TL-bounded forward/backtimed + 2-point TL)
    if (tlIn != null && tlOut != null) {
        val requestedDur = (tlOut - tlIn).coerceAtLeast(1L)
        val rawSrcStart = when {
            srcIn != null -> srcIn.coerceAtLeast(0L)
            srcOut != null -> (srcOut - requestedDur).coerceAtLeast(0L) // Backtimed Timeline 3-Point
            else -> defaultSrcStart
        }
        val resolvedSrcStart = if (isFiniteMedia) {
            rawSrcStart.coerceIn(0L, (mediaDur - 1L).coerceAtLeast(0L))
        } else {
            rawSrcStart
        }
        val dur = if (isFiniteMedia) {
            requestedDur.coerceAtMost((mediaDur - resolvedSrcStart).coerceAtLeast(1L))
        } else {
            requestedDur
        }
        return ResolvedEditTiming(recordStart = tlIn.coerceAtLeast(0L), editDuration = dur, sourceStart = resolvedSrcStart)
    }

    // Case 2: Source range resolved from Source In/Out (or sourcePlayheadFrame .. mediaDur when unmarked)
    val (rawSrcStart, rawDur) = when {
        srcIn != null && srcOut != null -> srcIn.coerceAtLeast(0L) to (srcOut - srcIn).coerceAtLeast(1L)
        srcIn != null -> srcIn.coerceAtLeast(0L) to (mediaDur - srcIn).coerceAtLeast(1L)
        srcOut != null -> 0L to srcOut.coerceAtLeast(1L)
        else -> defaultSrcStart to (mediaDur - defaultSrcStart).coerceAtLeast(1L)
    }
    val resolvedSrcStart = if (isFiniteMedia) {
        rawSrcStart.coerceIn(0L, (mediaDur - 1L).coerceAtLeast(0L))
    } else {
        rawSrcStart
    }
    val dur = if (isFiniteMedia) {
        rawDur.coerceAtMost((mediaDur - resolvedSrcStart).coerceAtLeast(1L))
    } else {
        rawDur
    }

    val resolvedRecordStart = when {
        tlIn != null -> tlIn.coerceAtLeast(0L)
        tlOut != null -> (tlOut - dur).coerceAtLeast(0L) // Backtimed Source 3-Point
        else -> timeline.playheadFrame.coerceAtLeast(0L)
    }

    return ResolvedEditTiming(
        recordStart = resolvedRecordStart,
        editDuration = dur,
        sourceStart = resolvedSrcStart
    )
}

internal fun TimelineEditEngine.resolveSourceOnlyRange(
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L
): Pair<Long, Long> {
    val mediaDur = mediaItem.durationFrames.coerceAtLeast(1L)
    val isFiniteMedia = !isExtendableGeneratorOrStill(mediaItem) && mediaItem.durationFrames > 0L
    val defaultSrcStart = sourcePlayheadFrame.coerceIn(0L, (mediaDur - 1L).coerceAtLeast(0L))
    val srcIn = mediaItem.markInFrame
    val srcOut = mediaItem.markOutFrame?.takeIf { srcIn == null || it > srcIn }
    val (rawStart, rawDur) = when {
        srcIn != null && srcOut != null -> srcIn.coerceAtLeast(0L) to (srcOut - srcIn).coerceAtLeast(1L)
        srcIn != null -> srcIn.coerceAtLeast(0L) to (mediaDur - srcIn).coerceAtLeast(1L)
        srcOut != null -> 0L to srcOut.coerceAtLeast(1L)
        else -> defaultSrcStart to (mediaDur - defaultSrcStart).coerceAtLeast(1L)
    }
    return if (isFiniteMedia) {
        val safeStart = rawStart.coerceIn(0L, (mediaDur - 1L).coerceAtLeast(0L))
        safeStart to rawDur.coerceAtMost((mediaDur - safeStart).coerceAtLeast(1L))
    } else {
        rawStart to rawDur
    }
}

internal fun TimelineEditEngine.resolveAppendedSyncedAudio(
    mediaItem: MediaPoolItem,
    placeAudio: Boolean,
    mediaPool: List<MediaPoolItem>
): MediaPoolItem? {
    if (!placeAudio || !mediaItem.syncedAudioAppendTracks) return null
    val sid = mediaItem.syncedAudioMediaId?.takeIf { it.isNotBlank() } ?: return null
    return mediaPool.firstOrNull { it.id == sid }
}

/**
 * `INSERT_F9`: Splices incoming media at `timing.recordStart`, splitting and rippling unlocked patched and
 * `isSyncLocked` tracks rightward by `timing.editDuration` while leaving unlocked non-sync-locked unpatched
 * bridging clips intact.
 *
 * 日本語: `INSERT (F9)` — 挿入点でパッチ対象トラックおよびシンクロック有効トラックを分割して後方へリップル移動し、
 * 新規クリップを挿入します (シンクロック無効の未パッチトラックを跨ぐクリップは分割しません)。
 */
internal fun TimelineEditEngine.executeInsert(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int,
    targetAudioTrack: Int,
    fps: Double,
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    var working = timeline
    if (hasVideo) working = ensureTrackExists(working, TrackType.VIDEO, targetVideoTrack)
    if (hasAudio) working = ensureTrackExists(working, TrackType.AUDIO, targetAudioTrack)

    val vTrack = if (hasVideo) working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == targetVideoTrack } else null
    val aTrack = if (hasAudio) working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetAudioTrack } else null
    val placeVideo = hasVideo && vTrack?.isLocked != true
    val placeAudio = hasAudio && aTrack?.isLocked != true
    if (!placeVideo && !placeAudio) return timeline

    val appendedAudioItem = resolveAppendedSyncedAudio(mediaItem, placeAudio, mediaPool)
    val appendedAudioTrack = targetAudioTrack + 1
    if (appendedAudioItem != null) {
        working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
    }
    val placeAppendedAudio = appendedAudioItem != null &&
        working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == appendedAudioTrack }?.isLocked != true

    val timing = resolveStandardTiming(working, mediaItem, sourcePlayheadFrame)
    val insertFrame = timing.recordStart
    val dur = timing.editDuration

    val patchedTrackKeys = buildSet {
        if (placeVideo) add(TrackType.VIDEO to targetVideoTrack)
        if (placeAudio) add(TrackType.AUDIO to targetAudioTrack)
        if (placeAppendedAudio) add(TrackType.AUDIO to appendedAudioTrack)
    }
    val trackMap = working.tracks.associateBy { it.type to it.index }
    val clipById = working.clips.associateBy { it.id }

    val bisectedIds = working.clips.filter { clip ->
        val trkKey = clip.trackType to clip.trackIndex
        val trk = trackMap[trkKey]
        trk != null &&
            !trk.isLocked &&
            !clip.positionLocked &&
            (trkKey in patchedTrackKeys || (trk.isAutoSelect && trk.isSyncLocked)) &&
            clip.recordStartFrame < insertFrame &&
            clip.recordEndFrame > insertFrame
    }.map { it.id }.toSet()

    val rightIdByOriginalId = bisectedIds.associateWith { origId ->
        nextClipId("${origId}_ins")
    }
    val unsplitPartnerNewLink = HashMap<String, String>()

    val rawUpdatedClips = ArrayList<TimelineClip>(working.clips.size + bisectedIds.size + 3)
    for (clip in working.clips) {
        val trkKey = clip.trackType to clip.trackIndex
        val trk = trackMap[trkKey]
        // Respect Track Lock: locked tracks are NEVER mutated.
        if (trk == null || trk.isLocked || clip.positionLocked) {
            rawUpdatedClips.add(clip)
            continue
        }
        val isPatched = trkKey in patchedTrackKeys
        // Unpatched tracks without both Auto-Select and Sync Lock ON: NEVER split bridging clips and NEVER shift!
        if (!isPatched && !(trk.isAutoSelect && trk.isSyncLocked)) {
            rawUpdatedClips.add(clip)
            continue
        }

        when {
            clip.recordEndFrame <= insertFrame -> rawUpdatedClips.add(clip)
            clip.recordStartFrame >= insertFrame -> {
                rawUpdatedClips.add(clip.copy(recordStartFrame = clip.recordStartFrame + dur))
            }
            else -> {
                // Clip bridges across insertFrame on a patched OR Sync-Locked track -> split & shift right half!
                val leftDur = insertFrame - clip.recordStartFrame
                val rightDur = clip.recordEndFrame - insertFrame
                val rawSpeed = clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
                val isFreeze = rawSpeed <= 0.001f

                val totalSrcSpan = if (isFreeze) 0L else clip.integrateSpeedOffsetFrames(clip.durationFrames.toDouble()).roundToLong().coerceAtLeast(0L)
                val leftSrcSpan = if (isFreeze) 0L else clip.integrateSpeedOffsetFrames(leftDur.toDouble()).roundToLong().coerceAtLeast(0L)
                val rightSrcSpan = (totalSrcSpan - leftSrcSpan).coerceAtLeast(0L)

                val (leftSrcStart, rightSrcStart) = if (isFreeze) {
                    clip.sourceStartFrame to clip.sourceStartFrame
                } else if (clip.properties.reverseSpeed) {
                    (clip.sourceStartFrame + rightSrcSpan) to clip.sourceStartFrame
                } else {
                    clip.sourceStartFrame to (clip.sourceStartFrame + leftSrcSpan)
                }
                val (leftPts, rightPts, rightBaseSpeed) = partitionSpeedPointsForSplit(clip, leftDur, leftDur)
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
                            val leftOverlap = (minOf(insertFrame, partner.recordEndFrame) - maxOf(clip.recordStartFrame, partner.recordStartFrame)).coerceAtLeast(0L)
                            val rightOverlap = (minOf(clip.recordEndFrame, partner.recordEndFrame) - maxOf(insertFrame, partner.recordStartFrame)).coerceAtLeast(0L)
                            if (rightOverlap > leftOverlap) {
                                unsplitPartnerNewLink[partner.id] = rightId
                                null to partner.id
                            } else {
                                partner.id to null
                            }
                        }
                    }
                }

                rawUpdatedClips.add(
                    clip.copy(
                        durationFrames = leftDur,
                        sourceStartFrame = leftSrcStart,
                        speedPoints = leftPts,
                        endTransition = null,
                        linkedClipId = leftLinkedId
                    )
                )
                rawUpdatedClips.add(
                    clip.copy(
                        id = rightId,
                        recordStartFrame = insertFrame + dur,
                        durationFrames = rightDur,
                        sourceStartFrame = rightSrcStart,
                        speedPoints = rightPts,
                        properties = clip.properties.copy(speedPercent = rightBaseSpeed),
                        startTransition = null,
                        linkedClipId = rightLinkedId
                    )
                )
            }
        }
    }

    val updatedClips = if (unsplitPartnerNewLink.isEmpty()) {
        rawUpdatedClips
    } else {
        ArrayList(rawUpdatedClips.map { c ->
            val remapped = unsplitPartnerNewLink[c.id]
            if (remapped != null) c.copy(linkedClipId = remapped) else c
        })
    }

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = placeVideo,
        placeAudio = placeAudio,
        videoTrackIndex = if (placeVideo) targetVideoTrack else 1,
        audioTrackIndex = if (placeAudio) targetAudioTrack else 1,
        recordStart = insertFrame,
        duration = dur,
        sourceStart = timing.sourceStart,
        fps = fps,
        appendedSyncedAudio = if (placeAppendedAudio) appendedAudioItem else null,
        appendedAudioTrackIndex = appendedAudioTrack
    )
    updatedClips.addAll(incoming)

    return working.copy(
        clips = updatedClips,
        playheadFrame = insertFrame + dur
    )
}

/**
 * `OVERWRITE_F10`: Replaces `[recordStart, recordStart + editDuration)` directly on patched target tracks
 * with zero ripple shift to downstream timeline frames.
 *
 * 日本語: `OVERWRITE (F10)` — 下流クリップの位置を変えず、パッチ対象トラックの該当フレーム区間を新規クリップで上書きします。
 */
internal fun TimelineEditEngine.executeOverwrite(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int,
    targetAudioTrack: Int,
    fps: Double,
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    var working = timeline
    if (hasVideo) working = ensureTrackExists(working, TrackType.VIDEO, targetVideoTrack)
    if (hasAudio) working = ensureTrackExists(working, TrackType.AUDIO, targetAudioTrack)

    val vTrack = if (hasVideo) working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == targetVideoTrack } else null
    val aTrack = if (hasAudio) working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetAudioTrack } else null
    val placeVideo = hasVideo && vTrack?.isLocked != true
    val placeAudio = hasAudio && aTrack?.isLocked != true
    if (!placeVideo && !placeAudio) return timeline

    val appendedAudioItem = resolveAppendedSyncedAudio(mediaItem, placeAudio, mediaPool)
    val appendedAudioTrack = targetAudioTrack + 1
    if (appendedAudioItem != null) {
        working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
    }
    val placeAppendedAudio = appendedAudioItem != null &&
        working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == appendedAudioTrack }?.isLocked != true

    val timing = resolveStandardTiming(working, mediaItem, sourcePlayheadFrame)
    val start = timing.recordStart
    val end = start + timing.editDuration

    val clearRanges = buildList {
        if (placeVideo) add(Triple(TrackType.VIDEO, targetVideoTrack, start to end))
        if (placeAudio) add(Triple(TrackType.AUDIO, targetAudioTrack, start to end))
        if (placeAppendedAudio) add(Triple(TrackType.AUDIO, appendedAudioTrack, start to end))
    }
    val clips = clearRangesPreservingLinks(working.clips, clearRanges)

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = placeVideo,
        placeAudio = placeAudio,
        videoTrackIndex = if (placeVideo) targetVideoTrack else 1,
        audioTrackIndex = if (placeAudio) targetAudioTrack else 1,
        recordStart = start,
        duration = timing.editDuration,
        sourceStart = timing.sourceStart,
        fps = fps,
        appendedSyncedAudio = if (placeAppendedAudio) appendedAudioItem else null,
        appendedAudioTrackIndex = appendedAudioTrack
    )

    return working.copy(
        clips = clips + incoming,
        playheadFrame = end
    )
}

/**
 * `REPLACE_F11`: Replaces the clip under the timeline playhead (or selected clip) while aligning the source
 * playhead frame directly to the timeline playhead frame and preserving the replaced clip's exact duration.
 *
 * 日本語: `REPLACE (F11)` — タイムライン再生ヘッド直下のクリップの尺を維持したまま、ソース再生ヘッドフレームと
 * タイムライン再生ヘッドフレームが一致するようにクリップを差し替えます。
 */
internal fun TimelineEditEngine.executeReplace(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int,
    targetAudioTrack: Int,
    fps: Double,
    selectedClipIds: Set<String> = emptySet(),
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    var working = timeline
    if (hasVideo) working = ensureTrackExists(working, TrackType.VIDEO, targetVideoTrack)
    if (hasAudio) working = ensureTrackExists(working, TrackType.AUDIO, targetAudioTrack)

    val trackMap = working.tracks.associateBy { it.type to it.index }
    val vTrack = if (hasVideo) working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == targetVideoTrack } else null
    val aTrack = if (hasAudio) working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetAudioTrack } else null
    var effVideoTrack = targetVideoTrack
    var effAudioTrack = targetAudioTrack
    var placeVideo = hasVideo && vTrack?.isLocked != true
    var placeAudio = hasAudio && aTrack?.isLocked != true
    if (!placeVideo && !placeAudio) return timeline

    val tlIn = working.markInFrame
    val tlOut = working.markOutFrame?.takeIf { tlIn != null && it > tlIn }

    val (slotStart, slotEnd) = if (tlIn != null && tlOut != null) {
        tlIn to tlOut
    } else {
        val selectedSpanning = if (selectedClipIds.isNotEmpty()) {
            working.clips
                .filter { c ->
                    c.id in selectedClipIds &&
                        trackMap[c.trackType to c.trackIndex]?.isLocked != true &&
                        working.playheadFrame >= c.recordStartFrame &&
                        working.playheadFrame < c.recordEndFrame &&
                        ((hasVideo && c.trackType == TrackType.VIDEO) || (hasAudio && c.trackType == TrackType.AUDIO))
                }
                .sortedWith(
                    compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO && hasVideo }
                        .thenByDescending { it.trackIndex }
                )
                .firstOrNull()
        } else null

        val underPlayhead = if (selectedSpanning != null) {
            val linkedPartner = selectedSpanning.linkedClipId?.let { lid ->
                working.clips.firstOrNull { it.id == lid && trackMap[it.trackType to it.trackIndex]?.isLocked != true }
            }
            if (selectedSpanning.trackType == TrackType.VIDEO) {
                effVideoTrack = selectedSpanning.trackIndex
                placeVideo = hasVideo
                if (linkedPartner?.trackType == TrackType.AUDIO) {
                    effAudioTrack = linkedPartner.trackIndex
                    placeAudio = hasAudio
                }
            } else if (selectedSpanning.trackType == TrackType.AUDIO) {
                effAudioTrack = selectedSpanning.trackIndex
                placeAudio = hasAudio
                if (linkedPartner?.trackType == TrackType.VIDEO) {
                    effVideoTrack = linkedPartner.trackIndex
                    placeVideo = hasVideo
                }
            }
            selectedSpanning
        } else {
            val primaryType = if (placeVideo) TrackType.VIDEO else TrackType.AUDIO
            val primaryIdx = if (placeVideo) targetVideoTrack else targetAudioTrack
            working.clips.firstOrNull { c ->
                c.trackType == primaryType &&
                    c.trackIndex == primaryIdx &&
                    working.playheadFrame >= c.recordStartFrame &&
                    working.playheadFrame < c.recordEndFrame
            } ?: return timeline
        }
        underPlayhead.recordStartFrame to underPlayhead.recordEndFrame
    }

    val slotDuration = (slotEnd - slotStart).coerceAtLeast(1L)
    val anchorPlayhead = working.playheadFrame.coerceIn(slotStart, slotEnd)
    val headOffset = anchorPlayhead - slotStart
    val requiredSrcStart = sourcePlayheadFrame - headOffset
    val maxSrcFrames = computeSourceMaxFrames(mediaItem, slotDuration, fps)

    // Abort if source lacks sufficient head/tail media handles.
    if (requiredSrcStart < 0L || (!isExtendableGeneratorOrStill(mediaItem) && requiredSrcStart + slotDuration > mediaItem.durationFrames)) {
        return timeline
    }
    if (requiredSrcStart + slotDuration > maxSrcFrames) return timeline

    val appendedAudioItem = resolveAppendedSyncedAudio(mediaItem, placeAudio, mediaPool)
    val appendedAudioTrack = effAudioTrack + 1
    if (appendedAudioItem != null) {
        working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
    }
    val placeAppendedAudio = appendedAudioItem != null &&
        working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == appendedAudioTrack }?.isLocked != true

    val clearRanges = buildList {
        if (placeVideo) add(Triple(TrackType.VIDEO, effVideoTrack, slotStart to slotEnd))
        if (placeAudio) add(Triple(TrackType.AUDIO, effAudioTrack, slotStart to slotEnd))
        if (placeAppendedAudio) add(Triple(TrackType.AUDIO, appendedAudioTrack, slotStart to slotEnd))
    }
    val clips = clearRangesPreservingLinks(working.clips, clearRanges)

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = placeVideo,
        placeAudio = placeAudio,
        videoTrackIndex = if (placeVideo) effVideoTrack else 1,
        audioTrackIndex = if (placeAudio) effAudioTrack else 1,
        recordStart = slotStart,
        duration = slotDuration,
        sourceStart = requiredSrcStart,
        fps = fps,
        appendedSyncedAudio = if (placeAppendedAudio) appendedAudioItem else null,
        appendedAudioTrackIndex = appendedAudioTrack
    )

    return working.copy(clips = clips + incoming)
}

/**
 * `FIT_TO_FILL_SHIFT_F11`: Maps the marked source span into the marked timeline `[In..Out)` range (or target
 * clip span) by dynamically computing `speedPercent = (sourceDuration / timelineDuration) * 100f`.
 *
 * 日本語: `FIT TO FILL (Shift+F11)` — ソース区間がタイムライン指定区間にぴったり収まるよう再生速度 (`speedPercent`) を自動調整して配置します。
 */
internal fun TimelineEditEngine.executeFitToFill(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int,
    targetAudioTrack: Int,
    fps: Double,
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    var working = timeline
    if (hasVideo) working = ensureTrackExists(working, TrackType.VIDEO, targetVideoTrack)
    if (hasAudio) working = ensureTrackExists(working, TrackType.AUDIO, targetAudioTrack)

    val vTrack = if (hasVideo) working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == targetVideoTrack } else null
    val aTrack = if (hasAudio) working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetAudioTrack } else null
    val placeVideo = hasVideo && vTrack?.isLocked != true
    val placeAudio = hasAudio && aTrack?.isLocked != true
    if (!placeVideo && !placeAudio) return timeline

    val appendedAudioItem = resolveAppendedSyncedAudio(mediaItem, placeAudio, mediaPool)
    val appendedAudioTrack = targetAudioTrack + 1
    if (appendedAudioItem != null) {
        working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
    }
    val placeAppendedAudio = appendedAudioItem != null &&
        working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == appendedAudioTrack }?.isLocked != true

    val (srcStart, srcDuration) = resolveSourceOnlyRange(mediaItem)
    val tlIn = working.markInFrame
    val tlOut = working.markOutFrame?.takeIf { tlIn != null && it > tlIn }

    val (slotStart, slotDuration) = if (tlIn != null && tlOut != null) {
        tlIn.coerceAtLeast(0L) to (tlOut - tlIn).coerceAtLeast(1L)
    } else {
        val primaryType = if (placeVideo) TrackType.VIDEO else TrackType.AUDIO
        val primaryIdx = if (placeVideo) targetVideoTrack else targetAudioTrack
        val under = working.clips.firstOrNull { c ->
            c.trackType == primaryType &&
                c.trackIndex == primaryIdx &&
                working.playheadFrame >= c.recordStartFrame &&
                working.playheadFrame < c.recordEndFrame
        }
        if (under != null) {
            under.recordStartFrame to under.durationFrames.coerceAtLeast(1L)
        } else {
            working.playheadFrame.coerceAtLeast(0L) to srcDuration
        }
    }

    val speedPercent = ((srcDuration.toDouble() / slotDuration.toDouble()) * 100.0).toFloat()
    val slotEnd = slotStart + slotDuration

    val clearRanges = buildList {
        if (placeVideo) add(Triple(TrackType.VIDEO, targetVideoTrack, slotStart to slotEnd))
        if (placeAudio) add(Triple(TrackType.AUDIO, targetAudioTrack, slotStart to slotEnd))
        if (placeAppendedAudio) add(Triple(TrackType.AUDIO, appendedAudioTrack, slotStart to slotEnd))
    }
    val clips = clearRangesPreservingLinks(working.clips, clearRanges)

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = placeVideo,
        placeAudio = placeAudio,
        videoTrackIndex = if (placeVideo) targetVideoTrack else 1,
        audioTrackIndex = if (placeAudio) targetAudioTrack else 1,
        recordStart = slotStart,
        duration = slotDuration,
        sourceStart = srcStart,
        fps = fps,
        customProperties = TimelineClipProperties(speedPercent = speedPercent),
        appendedSyncedAudio = if (placeAppendedAudio) appendedAudioItem else null,
        appendedAudioTrackIndex = appendedAudioTrack
    )

    return working.copy(
        clips = clips + incoming,
        playheadFrame = slotEnd
    )
}

/**
 * `PLACE_ON_TOP_F12`: Places the incoming clip onto the lowest unoccupied video/audio track above existing
 * material, snapping start within `<= 5` frames of the nearest edit point when no timeline marks are active.
 *
 * 日本語: `PLACE ON TOP (F12)` — 既存クリップと重ならない最下位の空き上位トラックを自動選択(または新規作成)して配置します。
 */
internal fun TimelineEditEngine.executePlaceOnTop(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int,
    targetAudioTrack: Int,
    fps: Double,
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    val hasTimelineMarks = timeline.markInFrame != null || timeline.markOutFrame != null
    val (recordStart, editDuration, sourceStart) = if (hasTimelineMarks) {
        val t = resolveStandardTiming(timeline, mediaItem, sourcePlayheadFrame)
        Triple(t.recordStart, t.editDuration, t.sourceStart)
    } else {
        // 5-Frame Smart Proximity Rule!
        val editPoints = collectEditPoints(timeline)
        val nearestPoint = editPoints.minByOrNull { abs(it - timeline.playheadFrame) }
        val snappedStart = if (nearestPoint != null && abs(nearestPoint - timeline.playheadFrame) <= 5L) {
            nearestPoint
        } else {
            timeline.playheadFrame.coerceAtLeast(0L)
        }
        val (srcStart, srcDur) = resolveSourceOnlyRange(mediaItem, sourcePlayheadFrame)
        Triple(snappedStart, srcDur, srcStart)
    }
    val endFrame = recordStart + editDuration

    var working = timeline
    var chosenVideoTrack: Int? = null
    if (hasVideo) {
        val highestOccupiedVideo = working.clips
            .filter { it.trackType == TrackType.VIDEO && it.recordEndFrame > recordStart && it.recordStartFrame < endFrame }
            .maxOfOrNull { it.trackIndex } ?: 0
        var desiredV = if (highestOccupiedVideo == 0) {
            targetVideoTrack.coerceAtLeast(1)
        } else {
            maxOf(targetVideoTrack, highestOccupiedVideo + 1)
        }
        working = ensureTrackExists(working, TrackType.VIDEO, desiredV)
        while (working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == desiredV }?.isLocked == true) {
            desiredV++
            working = ensureTrackExists(working, TrackType.VIDEO, desiredV)
        }
        chosenVideoTrack = desiredV
    }

    var chosenAudioTrack: Int? = null
    if (hasAudio) {
        val highestOccupiedAudio = working.clips
            .filter { it.trackType == TrackType.AUDIO && it.recordEndFrame > recordStart && it.recordStartFrame < endFrame }
            .maxOfOrNull { it.trackIndex } ?: 0
        var desiredA = if (highestOccupiedAudio == 0) {
            targetAudioTrack.coerceAtLeast(1)
        } else {
            maxOf(targetAudioTrack, highestOccupiedAudio + 1)
        }
        working = ensureTrackExists(working, TrackType.AUDIO, desiredA)
        while (working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == desiredA }?.isLocked == true) {
            desiredA++
            working = ensureTrackExists(working, TrackType.AUDIO, desiredA)
        }
        chosenAudioTrack = desiredA
    }

    if (chosenVideoTrack == null && chosenAudioTrack == null) return timeline

    val appendedAudioItem = resolveAppendedSyncedAudio(mediaItem, chosenAudioTrack != null, mediaPool)
    var appendedAudioTrack = (chosenAudioTrack ?: 1) + 1
    if (appendedAudioItem != null) {
        working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
        while (working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == appendedAudioTrack }?.isLocked == true) {
            appendedAudioTrack++
            working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
        }
    }

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = chosenVideoTrack != null,
        placeAudio = chosenAudioTrack != null,
        videoTrackIndex = chosenVideoTrack ?: 1,
        audioTrackIndex = chosenAudioTrack ?: 1,
        recordStart = recordStart,
        duration = editDuration,
        sourceStart = sourceStart,
        fps = fps,
        appendedSyncedAudio = appendedAudioItem,
        appendedAudioTrackIndex = appendedAudioTrack
    )

    return working.copy(
        clips = working.clips + incoming,
        playheadFrame = endFrame
    )
}

/**
 * `RIPPLE_OVERWRITE_SHIFT_F10`: Replaces a timeline `[In..Out)` span or target clip with the full source
 * `[In..Out)` duration, rippling downstream clips by `(sourceDuration - replacedDuration)`.
 *
 * 日本語: `RIPPLE OVERWRITE (Shift+F10)` — 対象区間をソース区間尺で置換し、元区間との尺差分だけ後続タイムラインをリップル伸縮します。
 */
internal fun TimelineEditEngine.executeRippleOverwrite(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int,
    targetAudioTrack: Int,
    fps: Double,
    selectedClipIds: Set<String> = emptySet(),
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    var working = timeline
    if (hasVideo) working = ensureTrackExists(working, TrackType.VIDEO, targetVideoTrack)
    if (hasAudio) working = ensureTrackExists(working, TrackType.AUDIO, targetAudioTrack)

    val vTrack = if (hasVideo) working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == targetVideoTrack } else null
    val aTrack = if (hasAudio) working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetAudioTrack } else null
    val placeVideo = hasVideo && vTrack?.isLocked != true
    val placeAudio = hasAudio && aTrack?.isLocked != true
    if (!placeVideo && !placeAudio) return timeline

    val appendedAudioItem = resolveAppendedSyncedAudio(mediaItem, placeAudio, mediaPool)
    val appendedAudioTrack = targetAudioTrack + 1
    if (appendedAudioItem != null) {
        working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
    }
    val placeAppendedAudio = appendedAudioItem != null &&
        working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == appendedAudioTrack }?.isLocked != true

    val (srcStart, editDuration) = resolveSourceOnlyRange(mediaItem, sourcePlayheadFrame)

    val tlIn = working.markInFrame
    val tlOut = working.markOutFrame?.takeIf { tlIn != null && it > tlIn }

    var replacedTargetClip: TimelineClip? = null
    val (slotStart, slotEnd) = if (tlIn != null && tlOut != null) {
        tlIn.coerceAtLeast(0L) to tlOut
    } else {
        val primaryType = if (placeVideo) TrackType.VIDEO else TrackType.AUDIO
        val primaryIdx = if (placeVideo) targetVideoTrack else targetAudioTrack
        val playhead = working.playheadFrame.coerceAtLeast(0L)
        val candidates = working.clips.filter { it.trackType == primaryType && it.trackIndex == primaryIdx }
        val under = candidates.firstOrNull { c ->
            playhead >= c.recordStartFrame && playhead < c.recordEndFrame
        } ?: candidates.firstOrNull { c ->
            c.id in selectedClipIds
        } ?: candidates.lastOrNull { c ->
            c.recordEndFrame == playhead
        } ?: candidates.minByOrNull { c ->
            minOf(abs(playhead - c.recordStartFrame), abs(playhead - c.recordEndFrame))
        }?.takeIf { c ->
            minOf(abs(playhead - c.recordStartFrame), abs(playhead - c.recordEndFrame)) <= 12L
        }
        if (under != null) {
            replacedTargetClip = under
            under.recordStartFrame to under.recordEndFrame
        } else {
            val pt = (tlIn ?: playhead).coerceAtLeast(0L)
            pt to pt
        }
    }

    val trackMap = working.tracks.associateBy { it.type to it.index }
    val linkedReplaced = replacedTargetClip?.linkedClipId?.let { lid ->
        working.clips.firstOrNull { it.id == lid }?.takeIf { lp ->
            trackMap[lp.trackType to lp.trackIndex]?.isLocked != true
        }
    }

    val targetDuration = slotEnd - slotStart
    val rippleDelta = editDuration - targetDuration
    val patchedKeys = buildSet {
        if (placeVideo) add(TrackType.VIDEO to targetVideoTrack)
        if (placeAudio) add(TrackType.AUDIO to targetAudioTrack)
        if (placeAppendedAudio) add(TrackType.AUDIO to appendedAudioTrack)
        linkedReplaced?.let { add(it.trackType to it.trackIndex) }
    }

    var clips = working.clips
    if (linkedReplaced != null) {
        clips = clips.filterNot { it.id == linkedReplaced.id }
            .map { c -> if (c.linkedClipId == linkedReplaced.id) c.copy(linkedClipId = null) else c }
    }
    if (slotEnd > slotStart) {
        val clearRanges = buildList {
            if (placeVideo) add(Triple(TrackType.VIDEO, targetVideoTrack, slotStart to slotEnd))
            if (placeAudio) add(Triple(TrackType.AUDIO, targetAudioTrack, slotStart to slotEnd))
            if (placeAppendedAudio) add(Triple(TrackType.AUDIO, appendedAudioTrack, slotStart to slotEnd))
        }
        clips = clearRangesPreservingLinks(clips, clearRanges)
    }

    if (rippleDelta != 0L) {
        val newEnd = slotStart + editDuration
        clips = clips.map { c ->
            val trkKey = c.trackType to c.trackIndex
            val trk = trackMap[trkKey]
            val canShift = trk != null && !trk.isLocked && !c.positionLocked &&
                (trkKey in patchedKeys || trk.isSyncLocked)
            if (canShift && c.recordStartFrame >= slotEnd) {
                val floor = if (trkKey in patchedKeys) newEnd else 0L
                c.copy(recordStartFrame = (c.recordStartFrame + rippleDelta).coerceAtLeast(floor))
            } else {
                c
            }
        }
    }

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = placeVideo,
        placeAudio = placeAudio,
        videoTrackIndex = if (placeVideo) targetVideoTrack else 1,
        audioTrackIndex = if (placeAudio) targetAudioTrack else 1,
        recordStart = slotStart,
        duration = editDuration,
        sourceStart = srcStart,
        fps = fps,
        appendedSyncedAudio = if (placeAppendedAudio) appendedAudioItem else null,
        appendedAudioTrackIndex = appendedAudioTrack
    )

    return working.copy(
        clips = clips + incoming,
        playheadFrame = slotStart + editDuration
    )
}

/**
 * `APPEND_AT_END_SHIFT_F12`: Appends the incoming clip immediately after the last clip across the timeline.
 *
 * 日本語: `APPEND AT END (Shift+F12)` — タイムライン末尾フレームの直後に新規クリップを連結追加します。
 */
internal fun TimelineEditEngine.executeAppendAtEnd(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int,
    targetAudioTrack: Int,
    fps: Double,
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    var working = timeline
    if (hasVideo) working = ensureTrackExists(working, TrackType.VIDEO, targetVideoTrack)
    if (hasAudio) working = ensureTrackExists(working, TrackType.AUDIO, targetAudioTrack)

    val vTrack = if (hasVideo) working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == targetVideoTrack } else null
    val aTrack = if (hasAudio) working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetAudioTrack } else null
    val placeVideo = hasVideo && vTrack?.isLocked != true
    val placeAudio = hasAudio && aTrack?.isLocked != true
    if (!placeVideo && !placeAudio) return timeline

    val appendedAudioItem = resolveAppendedSyncedAudio(mediaItem, placeAudio, mediaPool)
    val appendedAudioTrack = targetAudioTrack + 1
    if (appendedAudioItem != null) {
        working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
    }
    val placeAppendedAudio = appendedAudioItem != null &&
        working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == appendedAudioTrack }?.isLocked != true

    val trackMap = working.tracks.associateBy { it.type to it.index }
    val appendFrame = if (placeVideo) {
        working.clips
            .filter {
                trackMap[it.trackType to it.trackIndex]?.isLocked != true && (
                    it.trackType == TrackType.VIDEO ||
                        (placeAudio && it.trackType == TrackType.AUDIO && it.trackIndex == targetAudioTrack)
                    )
            }
            .maxOfOrNull { it.recordEndFrame } ?: 0L
    } else {
        working.clips
            .filter {
                it.trackType == TrackType.AUDIO &&
                    it.trackIndex == targetAudioTrack &&
                    trackMap[it.trackType to it.trackIndex]?.isLocked != true
            }
            .maxOfOrNull { it.recordEndFrame }
            ?: working.clips
                .filter { it.trackType != TrackType.SUBTITLE && trackMap[it.trackType to it.trackIndex]?.isLocked != true }
                .maxOfOrNull { it.recordEndFrame }
            ?: 0L
    }

    val (srcStart, editDuration) = resolveSourceOnlyRange(mediaItem, sourcePlayheadFrame)
    val endFrame = appendFrame + editDuration

    val clearRanges = buildList {
        if (placeVideo) add(Triple(TrackType.VIDEO, targetVideoTrack, appendFrame to endFrame))
        if (placeAudio) add(Triple(TrackType.AUDIO, targetAudioTrack, appendFrame to endFrame))
        if (placeAppendedAudio) add(Triple(TrackType.AUDIO, appendedAudioTrack, appendFrame to endFrame))
    }
    val clips = clearRangesPreservingLinks(working.clips, clearRanges)

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = placeVideo,
        placeAudio = placeAudio,
        videoTrackIndex = if (placeVideo) targetVideoTrack else 1,
        audioTrackIndex = if (placeAudio) targetAudioTrack else 1,
        recordStart = appendFrame,
        duration = editDuration,
        sourceStart = srcStart,
        fps = fps,
        appendedSyncedAudio = if (placeAppendedAudio) appendedAudioItem else null,
        appendedAudioTrackIndex = appendedAudioTrack
    )

    return working.copy(
        clips = clips + incoming,
        playheadFrame = endFrame
    )
}

/**
 * `SMART_INSERT` (Cut Page): Resolves the Smart Indicator (nearest edit cut point on `V1` / `A1` to playhead)
 * and performs a non-destructive ripple insert right at that seam without splitting mid-clip.
 *
 * 日本語: `SMART INSERT` (カットページ) — トラック1上で再生ヘッドに最も近い編集点(スマートインジケータ位置)を特定し、
 * クリップ途中を切断することなく綺麗にリップル挿入します。
 */
internal fun TimelineEditEngine.executeSmartInsert(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int,
    targetAudioTrack: Int,
    fps: Double,
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    var working = timeline
    if (hasVideo) working = ensureTrackExists(working, TrackType.VIDEO, targetVideoTrack)
    if (hasAudio) working = ensureTrackExists(working, TrackType.AUDIO, targetAudioTrack)

    val vTrack = if (hasVideo) working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == targetVideoTrack } else null
    val aTrack = if (hasAudio) working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetAudioTrack } else null
    val placeVideo = hasVideo && vTrack?.isLocked != true
    val placeAudio = hasAudio && aTrack?.isLocked != true
    if (!placeVideo && !placeAudio) return timeline

    val appendedAudioItem = resolveAppendedSyncedAudio(mediaItem, placeAudio, mediaPool)
    val appendedAudioTrack = targetAudioTrack + 1
    if (appendedAudioItem != null) {
        working = ensureTrackExists(working, TrackType.AUDIO, appendedAudioTrack)
    }
    val placeAppendedAudio = appendedAudioItem != null &&
        working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == appendedAudioTrack }?.isLocked != true

    // Smart Indicator finds nearest edit cut point on Track 1 (including 0L when leading gap exists) and NEVER splits any clip!
    val primaryTrackType = if (placeVideo) TrackType.VIDEO else TrackType.AUDIO
    val track1Clips = working.clips.filter { it.trackType == primaryTrackType && it.trackIndex == 1 }
    val cutCandidates = if (track1Clips.isEmpty()) {
        listOf(0L)
    } else {
        buildSet {
            add(0L)
            track1Clips.forEach { c ->
                add(c.recordStartFrame)
                add(c.recordEndFrame)
            }
        }.filter { pt ->
            // Guarantee zero splits on Track 1!
            track1Clips.none { c -> pt > c.recordStartFrame && pt < c.recordEndFrame }
        }.sorted()
    }

    val smartInsertFrame = cutCandidates.minByOrNull { abs(it - working.playheadFrame) } ?: 0L
    val tlIn = working.markInFrame
    val tlOut = working.markOutFrame
    val (srcStart, editDuration) = if (tlIn != null && tlOut != null && tlOut > tlIn) {
        val std = resolveStandardTiming(working, mediaItem, sourcePlayheadFrame)
        std.sourceStart to std.editDuration
    } else {
        resolveSourceOnlyRange(mediaItem, sourcePlayheadFrame)
    }

    val patchedKeys = buildSet {
        if (placeVideo) add(TrackType.VIDEO to targetVideoTrack)
        if (placeAudio) add(TrackType.AUDIO to targetAudioTrack)
        if (placeAppendedAudio) add(TrackType.AUDIO to appendedAudioTrack)
    }
    val trackMap = working.tracks.associateBy { it.type to it.index }

    // Shift clips starting >= smartInsertFrame without splitting any clip!
    val shiftedClips = working.clips.map { clip ->
        val trkKey = clip.trackType to clip.trackIndex
        val trk = trackMap[trkKey]
        val shouldShift = trk != null && !trk.isLocked && !clip.positionLocked &&
            (trkKey in patchedKeys || trk.isSyncLocked) &&
            clip.recordStartFrame >= smartInsertFrame
        if (shouldShift) clip.copy(recordStartFrame = clip.recordStartFrame + editDuration) else clip
    }

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = placeVideo,
        placeAudio = placeAudio,
        videoTrackIndex = if (placeVideo) targetVideoTrack else 1,
        audioTrackIndex = if (placeAudio) targetAudioTrack else 1,
        recordStart = smartInsertFrame,
        duration = editDuration,
        sourceStart = srcStart,
        fps = fps,
        appendedSyncedAudio = if (placeAppendedAudio) appendedAudioItem else null,
        appendedAudioTrackIndex = appendedAudioTrack
    )

    return working.copy(
        clips = shiftedClips + incoming,
        playheadFrame = smartInsertFrame + editDuration
    )
}

/**
 * `CLOSE_UP` (Cut Page): Places a `1.5x` punch-in (`zoomX = 1.5f, zoomY = 1.5f`) video-only shot onto `V2`
 * directly above the playhead or active `V1` clip.
 *
 * 日本語: `CLOSE UP` (カットページ) — `1.5倍` ズーム (`zoomX = 1.5f, zoomY = 1.5f`) を適用したクローズアップ映像を上位トラック (`V2`) に配置します。
 */
internal fun TimelineEditEngine.executeCloseUp(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    sourcePlayheadFrame: Long = 0L,
    hasVideo: Boolean,
    fps: Double,
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    val working = ensureTrackExists(timeline, TrackType.VIDEO, 2)
    val v2Track = working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == 2 }
    if (v2Track?.isLocked == true) return timeline

    val playhead = working.playheadFrame.coerceAtLeast(0L)
    val v1Clips = working.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
    val v1Under = v1Clips.firstOrNull { c ->
        playhead >= c.recordStartFrame && playhead < c.recordEndFrame
    } ?: v1Clips.lastOrNull { c ->
        c.recordEndFrame == playhead
    } ?: v1Clips.minByOrNull { c ->
        minOf(abs(playhead - c.recordStartFrame), abs(playhead - c.recordEndFrame))
    }?.takeIf { c ->
        minOf(abs(playhead - c.recordStartFrame), abs(playhead - c.recordEndFrame)) <= 12L
    }
    val v1Media = v1Under?.let { u ->
        mediaPool.firstOrNull { it.id == u.mediaPoolItemId }
            ?: mediaItem.takeIf { it.id == u.mediaPoolItemId }
    }?.takeIf { it.type != MediaItemType.AUDIO }

    val hasExplicitTlMarks = working.markInFrame != null || working.markOutFrame != null

    if (v1Under != null && v1Media != null && !hasExplicitTlMarks) {
        val targetFiveSec = (5.0 * fps).roundToLong().coerceAtLeast(12L)
        val winStart = playhead.coerceIn(
            v1Under.recordStartFrame,
            (v1Under.recordEndFrame - 1L).coerceAtLeast(v1Under.recordStartFrame)
        )
        val winDur = minOf(targetFiveSec, (v1Under.recordEndFrame - winStart).coerceAtLeast(1L)).coerceAtLeast(1L)
        val winEnd = winStart + winDur
        val syncedSourceStart = v1Under.computeSourceFrameAt(winStart)
            .coerceIn(0L, (v1Media.durationFrames - 1L).coerceAtLeast(0L))

        val clearedV2 = clearRangeOnSingleTrack(working.clips, TrackType.VIDEO, 2, winStart, winEnd)
        val closeUpProps = v1Under.properties.copy(
            zoomX = 1.5f,
            zoomY = 1.5f,
            zoomGang = true
        )
        val incoming = buildIncomingClipPair(
            mediaItem = v1Media,
            placeVideo = true,
            placeAudio = false,
            videoTrackIndex = 2,
            audioTrackIndex = 1,
            recordStart = winStart,
            duration = winDur,
            sourceStart = syncedSourceStart,
            fps = fps,
            customProperties = closeUpProps
        )
        return working.copy(
            clips = clearedV2 + incoming,
            playheadFrame = winEnd
        )
    }

    if (!hasVideo) return timeline
    val std = resolveStandardTiming(working, mediaItem, sourcePlayheadFrame)
    val recordStart = std.recordStart
    val editDuration = std.editDuration
    val sourceStart = std.sourceStart
    val endFrame = recordStart + editDuration
    val clearedV2 = clearRangeOnSingleTrack(working.clips, TrackType.VIDEO, 2, recordStart, endFrame)

    val closeUpProps = TimelineClipProperties(
        zoomX = 1.5f,
        zoomY = 1.5f,
        zoomGang = true
    )
    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = true,
        placeAudio = false,
        videoTrackIndex = 2,
        audioTrackIndex = 1,
        recordStart = recordStart,
        duration = editDuration,
        sourceStart = sourceStart,
        fps = fps,
        customProperties = closeUpProps
    )

    return working.copy(
        clips = clearedV2 + incoming,
        playheadFrame = endFrame
    )
}

/**
 * `SOURCE_OVERWRITE` (Cut Page): Matches incoming source timecode against underlying `V1` camera timecode
 * and overwrites onto an upper video track (`V2+`) only where timecodes overlap.
 *
 * 日本語: `SOURCE OVERWRITE` (カットページ) — ソースタイムコードと `V1` 上のクリップのタイムコードを照合し、
 * 時間軸が一致する区間のみ上位トラックへ同期上書きします。
 */
internal fun TimelineEditEngine.executeSourceOverwrite(
    timeline: TimelineModel,
    mediaItem: MediaPoolItem,
    hasVideo: Boolean,
    hasAudio: Boolean,
    targetVideoTrack: Int = 1,
    targetAudioTrack: Int = 1,
    fps: Double,
    mediaPool: List<MediaPoolItem> = emptyList()
): TimelineModel {
    // Matches incoming Source Camera TC against V1 clips' Source Camera TC (falling back to timeline TC when mediaPool is empty)!
    val v1Clips = timeline.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
    if (v1Clips.isEmpty()) return timeline

    val srcBaseTcFrames = TimecodeUtils.parseTimecodeToFrames(mediaItem.startTc, fps)
    val (localSrcIn, srcRangeDur) = resolveSourceOnlyRange(mediaItem)
    val incTcStart = srcBaseTcFrames + localSrcIn
    val incTcEnd = incTcStart + srcRangeDur

    // 1. Primary path: match against V1 clips' Source Camera Timecode when mediaPool is provided!
    data class CameraTcMatch(
        val recordStart: Long,
        val editDuration: Long,
        val resolvedSrcStart: Long
    )

    val cameraMatch: CameraTcMatch? = if (mediaPool.isNotEmpty()) {
        val orderedV1 = v1Clips.sortedByDescending { c ->
            timeline.playheadFrame >= c.recordStartFrame && timeline.playheadFrame <= c.recordEndFrame
        }
        orderedV1.firstNotNullOfOrNull { v1Clip ->
            val v1Media = v1Clip.mediaPoolItemId?.let { mid -> mediaPool.firstOrNull { it.id == mid } }
                ?: return@firstNotNullOfOrNull null
            val v1BaseTc = TimecodeUtils.parseTimecodeToFrames(v1Media.startTc, fps)
            val v1ClipSrcTcStart = v1BaseTc + v1Clip.sourceStartFrame
            val v1ClipSrcTcEnd = v1ClipSrcTcStart + v1Clip.durationFrames
            val overlapStart = maxOf(incTcStart, v1ClipSrcTcStart)
            val overlapEnd = minOf(incTcEnd, v1ClipSrcTcEnd)
            if (overlapEnd > overlapStart) {
                val recOffset = overlapStart - v1ClipSrcTcStart
                val recStart = (v1Clip.recordStartFrame + recOffset).coerceAtLeast(0L)
                val dur = overlapEnd - overlapStart
                val headTrim = overlapStart - incTcStart
                CameraTcMatch(
                    recordStart = recStart,
                    editDuration = dur,
                    resolvedSrcStart = localSrcIn + headTrim
                )
            } else {
                null
            }
        }
    } else null

    val resolvedMatch: CameraTcMatch = cameraMatch ?: run {
        val tlBaseTcFrames = TimecodeUtils.parseTimecodeToFrames(timeline.startTimecode, fps)
        val mergedV1Spans = mergeIntervals(v1Clips.map { it.recordStartFrame to it.recordEndFrame })
        val orderedSpans = mergedV1Spans.sortedByDescending { (s, e) ->
            timeline.playheadFrame >= s && timeline.playheadFrame <= e
        }
        val matchingSpan = orderedSpans.firstOrNull { (s, e) ->
            val spanTcStart = tlBaseTcFrames + s
            val spanTcEnd = tlBaseTcFrames + e
            maxOf(incTcStart, spanTcStart) < minOf(incTcEnd, spanTcEnd)
        } ?: return timeline

        val spanTcStart = tlBaseTcFrames + matchingSpan.first
        val spanTcEnd = tlBaseTcFrames + matchingSpan.second
        val overlapTcStart = maxOf(incTcStart, spanTcStart)
        val overlapTcEnd = minOf(incTcEnd, spanTcEnd)
        if (overlapTcEnd <= overlapTcStart) return timeline

        CameraTcMatch(
            recordStart = (overlapTcStart - tlBaseTcFrames).coerceAtLeast(0L),
            editDuration = overlapTcEnd - overlapTcStart,
            resolvedSrcStart = localSrcIn + (overlapTcStart - incTcStart)
        )
    }

    val recordStart = resolvedMatch.recordStart
    val editDuration = resolvedMatch.editDuration
    val resolvedSrcStart = resolvedMatch.resolvedSrcStart
    val endFrame = recordStart + editDuration

    var working = timeline
    var chosenVideoTrack: Int? = null
    if (hasVideo) {
        val desiredV = maxOf(2, targetVideoTrack)
        working = ensureTrackExists(working, TrackType.VIDEO, desiredV)
        val vTrk = working.tracks.firstOrNull { it.type == TrackType.VIDEO && it.index == desiredV }
        if (vTrk?.isLocked != true) {
            chosenVideoTrack = desiredV
        }
    }
    var chosenAudioTrack: Int? = null
    if (!hasVideo && hasAudio) {
        val desiredA = maxOf(2, targetAudioTrack)
        working = ensureTrackExists(working, TrackType.AUDIO, desiredA)
        val aTrk = working.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == desiredA }
        if (aTrk?.isLocked != true) {
            chosenAudioTrack = desiredA
        }
    }
    if (chosenVideoTrack == null && chosenAudioTrack == null) return timeline

    val srcOverwriteRanges = buildList {
        if (chosenVideoTrack != null) add(Triple(TrackType.VIDEO, chosenVideoTrack, recordStart to endFrame))
        if (chosenAudioTrack != null) add(Triple(TrackType.AUDIO, chosenAudioTrack, recordStart to endFrame))
    }
    val clips = clearRangesPreservingLinks(working.clips, srcOverwriteRanges)

    val incoming = buildIncomingClipPair(
        mediaItem = mediaItem,
        placeVideo = chosenVideoTrack != null,
        placeAudio = chosenAudioTrack != null,
        videoTrackIndex = chosenVideoTrack ?: 2,
        audioTrackIndex = chosenAudioTrack ?: 2,
        recordStart = recordStart,
        duration = editDuration,
        sourceStart = resolvedSrcStart,
        fps = fps
    )

    return working.copy(
        clips = clips + incoming,
        playheadFrame = endFrame
    )
}
