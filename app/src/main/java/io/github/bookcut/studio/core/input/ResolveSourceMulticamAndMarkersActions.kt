package io.github.bookcut.studio.core.input

import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Source Tape & Poster Frame actions, Match Frame, Cut Sync Bin & Edit Multicam angle switching/cutting,
 * Clip Attributes, Mark Clip / Subclips, Smart Markers (`M`, Modify, Delete), vertical track movement,
 * and boundary/marker/keyframe/In-Out transport navigation for BookCut Studio.
 *
 * ### Architectural Role & Key Invariants (English)
 * - **Source Tape & Match Frame**: [isSourceTapeModeImpl] and [resolveFocusedSourceMediaAndFrameImpl]
 *   transparently map virtual global Source Tape playhead frames back to individual [MediaPoolItem]
 *   local frames via [SourceTapeHelper]. [matchFrameAtPlayheadImpl] (`F`) resolves Multicam active
 *   angles and sync offsets so matching a Multicam timeline clip loads the exact underlying camera angle
 *   into the Source Viewer with synchronized In/Out marks.
 * - **Multicam & Sync Bin Safety**: [switchOrCutMulticamAngleImpl] handles both Cut-page Sync Bin
 *   live V2 video-only cutaways (leaving `A1` master audio untouched!) and Edit/Cut Multicam clip
 *   switching (`Alt+1..9`) / blade-cutting (`1..9`), strictly guarding against splitting ordinary
 *   non-multicam clips when the Multicam viewer happens to be open.
 * - **Mark Clip & Smart Markers**: [markClipAtPlayheadImpl] (`X`) follows a 3-tier priority (selected
 *   clip at playhead -> Auto-Select unlocked track clip -> empty gap on patched/Auto-Select track),
 *   and [addSmartMarkerAtPlayheadImpl] (`M`) routes markers to Source Media, Timeline Clip, or Timeline
 *   ruler depending on viewer focus and selection.
 *
 * ### アーキテクチャ上の役割と不変条件（日本語）
 * - **ソーステープ解決とマッチフレーム（`F`）**: [resolveFocusedSourceMediaAndFrameImpl] はソーステープ上の
 *   仮想グローバルフレームを個別メディアのローカルフレームへ逆変換します。[matchFrameAtPlayheadImpl] は
 *   マルチカムクリップのアクティブアングルと同期オフセットを考慮し、再生ヘッド下の実カメラ素材とIn/Out点をソースビューアへ正確に呼び出します。
 * - **マルチカム切替／カットとSync Bin安全保護**: [switchOrCutMulticamAngleImpl] は、Cutページ Sync Bin における
 *   `A1` マスター音声を保護した `V2` 映像専用カットアウェイ配置と、マルチカムクリップのアングル切替（`Alt+1..9`）／
 *   再生ヘッド分割カット（`1..9`）を統合処理し、通常の非マルチカムクリップを誤って分割しない厳密なガードを備えています。
 * - **クリップマーク（`X`）とスマートマーカー（`M`）**: 選択クリップ → Auto-Selectトラック → ギャップ区間の3段階優先度による
 *   In/Out設定、サブクリップ生成（`Alt+B`）、フォーカスに応じたソース／クリップ／タイムラインマーカーの自動振り分け、
 *   および境界・マーカー・キーフレーム間のジャンプ移動を実装しています。
 */

/**
 * Returns `true` when the active Cut or Edit viewer is currently displaying unified Source Tape mode.
 * CutページまたはEditページのソースビューアが「ソーステープ（Source Tape）」表示モードであるかを判定します。
 */
internal fun ResolveEditorialActions.isSourceTapeModeImpl(state: ResolveWorkspaceState): Boolean =
    (state.currentPage == ResolvePage.CUT && state.cutViewerMode == "Source Tape") ||
        (state.currentPage == ResolvePage.EDIT && state.activeEditViewer == "Source" && state.editSourceViewerMode == "SourceTape")

/**
 * Resolves the active [MediaPoolItem] (including Power Bin items) and clip-local frame in the Source Viewer,
 * translating virtual tape frames via [SourceTapeHelper] when Source Tape mode is active.
 * ソースビューアで注目中のメディアアイテムとローカルフレーム位置を解決します（ソーステープ表示時は仮想テープ位置から個別素材フレームへ変換）。
 */
internal fun ResolveEditorialActions.resolveFocusedSourceMediaAndFrameImpl(state: ResolveWorkspaceState): Pair<MediaPoolItem, Long>? {
    val proj = state.activeProject
    if (isSourceTapeMode(state)) {
        val tapeClips = SourceTapeHelper.collectSourceTapeClips(proj, state.selectedBinId, state.powerBinItems)
        val segments = SourceTapeHelper.buildSegments(tapeClips)
        val hit = SourceTapeHelper.resolveAtGlobalFrame(segments, state.cutSourceTapeFrame)
        if (hit != null) {
            val poolItem = proj.mediaPool.firstOrNull { it.id == hit.segment.item.id } ?: hit.segment.item
            return poolItem to hit.localFrame
        }
    }
    val srcId = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull() ?: return null
    val item = proj.mediaPool.firstOrNull { it.id == srcId }
        ?: state.powerBinItems.firstOrNull { it.id == srcId }
        ?: return null
    val localFrame = state.sourceViewerFrame.coerceIn(0L, (item.durationFrames - 1L).coerceAtLeast(0L))
    return item to localFrame
}

/**
 * Sets the thumbnail poster frame (`Ctrl+P`) on the focused Media Pool or Power Bin item.
 * 現在フォーカス中のメディアプール素材またはパワービン素材にポスターフレーム（サムネイル代表フレーム）を設定します（`Ctrl+P`）。
 */
internal fun ResolveEditorialActions.setSourcePosterFrameImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val (mediaItem, localFrame) = resolveFocusedSourceMediaAndFrame(state) ?: return
    if (isSourceTapeMode(state)) {
        controller.updateUi { it.copy(sourceViewerMediaId = mediaItem.id, sourceViewerFrame = localFrame) }
    }
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Poster Frame set") { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { item ->
                if (item.id == mediaItem.id) item.copy(posterFrame = localFrame) else item
            }
        )
    }
    if (state.powerBinItems.any { it.id == mediaItem.id }) {
        controller.updateUi { ui ->
            ui.copy(
                powerBinItems = ui.powerBinItems.map { item ->
                    if (item.id == mediaItem.id) item.copy(posterFrame = localFrame) else item
                },
                statusBannerMessage = "Poster Frame set"
            )
        }
    }
}

/**
 * Clears the custom poster frame (`Alt+P`) on the focused Media Pool or Power Bin item.
 * 現在フォーカス中のメディア素材に設定されたカスタムポスターフレームを解除します（`Alt+P`）。
 */
internal fun ResolveEditorialActions.clearSourcePosterFrameImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val (mediaItem, _) = resolveFocusedSourceMediaAndFrame(state) ?: return
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Poster Frame cleared") { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { item ->
                if (item.id == mediaItem.id) item.copy(posterFrame = null) else item
            }
        )
    }
    if (state.powerBinItems.any { it.id == mediaItem.id }) {
        controller.updateUi { ui ->
            ui.copy(
                powerBinItems = ui.powerBinItems.map { item ->
                    if (item.id == mediaItem.id) item.copy(posterFrame = null) else item
                },
                statusBannerMessage = "Poster Frame cleared"
            )
        }
    }
}

/**
 * Match Frame (`F`): Finds the highest-priority enabled clip under the timeline playhead, resolves any
 * active Multicam camera angle and sync offset, updates source Mark In/Out to the clip's used span, and
 * loads the exact matching source frame into the Source Viewer.
 * マッチフレーム（`F`）：再生ヘッド下の最優先クリップ（マルチカムの場合は選択中アングル素材と同期オフセット）を特定し、使用範囲のIn/Outを設定して該当ソースフレームをソースビューアに開きます。
 */
internal fun ResolveEditorialActions.matchFrameAtPlayheadImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val projSnap = state.activeProject
    val tl = projSnap.activeTimeline ?: return
    val ph = tl.playheadFrame
    val enabledVideoTracks = tl.tracks.filter { it.type == TrackType.VIDEO && it.isEnabled }.map { it.index }.toSet()
    val enabledAudioTracks = tl.tracks.filter { it.type == TrackType.AUDIO && it.isEnabled && !it.isMuted }.map { it.index }.toSet()
        .ifEmpty { tl.tracks.filter { it.type == TrackType.AUDIO && it.isEnabled }.map { it.index }.toSet() }

    val clip = tl.clips
        .filter {
            it.enabled &&
                it.mediaPoolItemId != null &&
                ph in it.recordStartFrame until it.recordEndFrame &&
                ((it.trackType == TrackType.VIDEO && (enabledVideoTracks.isEmpty() || it.trackIndex in enabledVideoTracks)) ||
                    (it.trackType == TrackType.AUDIO && (enabledAudioTracks.isEmpty() || it.trackIndex in enabledAudioTracks)))
        }
        .sortedWith(
            compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }
                .thenByDescending { it.trackIndex }
        )
        .firstOrNull() ?: return

    val rawMedia = projSnap.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId } ?: return
    val activeAngleIdx = if (clip.trackType == TrackType.AUDIO) clip.activeMulticamAudioAngle else clip.activeMulticamVideoAngle
    val matchedAngle = if (rawMedia.type == MediaItemType.MULTICAM_CLIP && rawMedia.multicamAngles.isNotEmpty()) {
        rawMedia.multicamAngles.firstOrNull { it.angleIndex == activeAngleIdx }
            ?: rawMedia.multicamAngles.getOrNull(activeAngleIdx)
            ?: rawMedia.multicamAngles.first()
    } else null
    val targetMedia = matchedAngle?.let { ang -> projSnap.mediaPool.firstOrNull { it.id == ang.mediaItemId } } ?: rawMedia
    val angleOffset = if (targetMedia.id != rawMedia.id) (matchedAngle?.syncOffsetFrames ?: 0L) else 0L

    val mediaDur = targetMedia.durationFrames.coerceAtLeast(1L)
    val matchedSrcFrame = (clip.computeSourceFrameAt(ph) + angleOffset).coerceIn(0L, (mediaDur - 1L).coerceAtLeast(0L))
    val newMarkIn = (clip.sourceStartFrame + angleOffset).coerceIn(0L, (mediaDur - 1L).coerceAtLeast(0L))
    val newMarkOut = (clip.sourceStartFrame + angleOffset + clip.durationFrames).coerceIn(newMarkIn + 1L, mediaDur)

    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Match Frame '${targetMedia.name}'") { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { item ->
                if (item.id == targetMedia.id) {
                    item.copy(markInFrame = newMarkIn, markOutFrame = newMarkOut)
                } else item
            }
        )
    }
    controller.updateUi { ui ->
        ui.copy(
            sourceViewerMediaId = targetMedia.id,
            sourceViewerFrame = matchedSrcFrame,
            selectedMediaPoolItemIds = setOf(targetMedia.id),
            activeEditViewer = "Source",
            editSourceViewerMode = if (ui.editSourceViewerMode == "SourceTape" || ui.editSourceViewerMode == "Multicam") "Clip" else ui.editSourceViewerMode,
            cutViewerMode = if (ui.currentPage == ResolvePage.CUT) "Source Clip" else ui.cutViewerMode,
            statusBannerMessage = "Match Frame: ${targetMedia.name}"
        )
    }
}

/**
 * Checks whether number keys `1..9` / `Alt+1..9` should route to Multicam / Sync Bin angle operations.
 * 数字キー `1..9` および `Alt+1..9` をマルチカム／Sync Bin のアングル操作として解釈すべき状態かを判定します。
 */
internal fun ResolveEditorialActions.isMulticamContextActiveImpl(state: ResolveWorkspaceState): Boolean {
    if (state.currentPage == ResolvePage.CUT && state.cutLeftDrawer == "Sync Bin") return true
    if (state.editSourceViewerMode == "Multicam") return true
    val proj = state.activeProject
    val tl = proj.activeTimeline ?: return false
    val ph = tl.playheadFrame
    val candidateClips = tl.clips
        .filter { ph in it.recordStartFrame until it.recordEndFrame }
        .ifEmpty { tl.clips.filter { it.id in state.selectedTimelineClipIds } }
    return candidateClips.any { clip ->
        val media = clip.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
        media?.type == MediaItemType.MULTICAM_CLIP ||
            media?.multicamAngles?.isNotEmpty() == true
    }
}

/**
 * Switches (`Alt+1..9`, `cutAtPlayhead = false`) or live-cuts (`1..9`, `cutAtPlayhead = true`) to
 * [angleNumber1Based], supporting both Cut-page Sync Bin V2 video-only cutaways (synchronized by timecode
 * or multicam offset while leaving `A1` untouched) and timeline `MULTICAM_CLIP` angle edits.
 * 指定されたカメラアングル（1始まり）への切り替え（`Alt+1..9`）または再生ヘッド位置でのライブカット（`1..9`）を実行します。CutページのSync Bin V2カットアウェイ配置とマルチカムクリップ編集の両方に対応します。
 */
internal fun ResolveEditorialActions.switchOrCutMulticamAngleImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    angleNumber1Based: Int,
    cutAtPlayhead: Boolean = true
) {
    val angleIdx = (angleNumber1Based - 1).coerceIn(0, 15)

    // Cut Page Sync Bin `1..9` camera selection & synced V2 video-only cutaway
    if (state.currentPage == ResolvePage.CUT && state.cutLeftDrawer == "Sync Bin") {
        val projSnap = state.activeProject
        val tlSnap = projSnap.activeTimeline
        val binId = state.selectedBinId.ifBlank { "master" }
        val eligibleInBin = projSnap.mediaPool.filter { item ->
            (item.binId == binId || projSnap.mediaPool.none { it.binId == binId }) &&
                (item.type == MediaItemType.VIDEO || item.type == MediaItemType.VIDEO_ONLY ||
                    item.type == MediaItemType.SUBCLIP || item.type == MediaItemType.MULTICAM_CLIP)
        }
        val syncCameraEntries: List<Pair<MediaPoolItem, Long>> = eligibleInBin.flatMap { item ->
            if (item.type == MediaItemType.MULTICAM_CLIP && item.multicamAngles.isNotEmpty()) {
                item.multicamAngles
                    .groupBy { it.angleIndex }
                    .toSortedMap()
                    .values
                    .mapNotNull { list ->
                        val ang = list.first()
                        val cam = projSnap.mediaPool.firstOrNull { it.id == ang.mediaItemId && it.type != MediaItemType.AUDIO }
                        cam?.let { it to (ang.syncOffsetFrames - ang.timelineStartOffsetFrames) }
                    }
            } else {
                listOf(item to 0L)
            }
        }.distinctBy { it.first.id }

        if (angleIdx !in syncCameraEntries.indices) return
        controller.updateUi {
            it.copy(
                multicamUi = it.multicamUi.copy(activeCutSyncBinAngleIndex = angleIdx),
                sourceViewerMediaId = syncCameraEntries[angleIdx].first.id
            )
        }
        if (!cutAtPlayhead || tlSnap == null) return

        val (chosenCam, mcBaseOffset) = syncCameraEntries[angleIdx]
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Sync Bin Cutaway: Camera ${angleIdx + 1} (${chosenCam.name}) on V2"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val ph = curTl.playheadFrame.coerceAtLeast(0L)
            val fps = (if (curTl.useCustomSettings) curTl.customFps else proj.settings.timelineFrameRate)
                .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            val v1Under = curTl.clips.firstOrNull {
                it.trackType == TrackType.VIDEO && it.trackIndex == 1 && ph in it.recordStartFrame until it.recordEndFrame
            }
            val v1Media = v1Under?.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
            val syncedCamSrc = if (v1Under != null && v1Media != null) {
                val v1SrcAtPh = v1Under.computeSourceFrameAt(ph)
                val v1Tc = TimecodeUtils.parseTimecodeToFrames(v1Media.startTc, fps) + v1SrcAtPh
                val camTc = TimecodeUtils.parseTimecodeToFrames(chosenCam.startTc, fps)
                val tcDerived = v1Tc - camTc
                when {
                    tcDerived in 0L until chosenCam.durationFrames -> tcDerived
                    (v1SrcAtPh + mcBaseOffset) in 0L until chosenCam.durationFrames -> v1SrcAtPh + mcBaseOffset
                    else -> v1SrcAtPh.coerceIn(0L, (chosenCam.durationFrames - 1L).coerceAtLeast(0L))
                }
            } else {
                ph.coerceIn(0L, (chosenCam.durationFrames - 1L).coerceAtLeast(0L))
            }
            val availTail = (chosenCam.durationFrames - syncedCamSrc).coerceAtLeast(1L)
            val v1Rem = v1Under?.let { (it.recordEndFrame - ph).coerceAtLeast(1L) } ?: (5.0 * fps).roundToLong()
            val cutDur = minOf((5.0 * fps).roundToLong().coerceAtLeast(12L), v1Rem, availTail).coerceAtLeast(1L)
            val tempMarkedCam = chosenCam.copy(
                markInFrame = syncedCamSrc,
                markOutFrame = syncedCamSrc + cutDur
            )
            val updatedTl = TimelineEditEngine.executeEdit(
                timeline = curTl,
                mediaItem = tempMarkedCam,
                sourcePlayheadFrame = syncedCamSrc,
                action = EditActionType.PLACE_ON_TOP_F12,
                targetVideoTrack = 2,
                targetAudioTrack = 0, // Video-only cutaway leaving A1 master untouched!
                projectFps = fps,
                mediaPool = proj.mediaPool
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
        }
        return
    }

    val tl = state.activeProject.activeTimeline ?: return
    val ph = tl.playheadFrame
    val switchVideo = state.multicamSwitchMode != MediaDragInsertMode.AUDIO_ONLY
    val switchAudio = state.multicamSwitchMode != MediaDragInsertMode.VIDEO_ONLY

    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        if (cutAtPlayhead) "Multicam cut to Angle $angleNumber1Based" else "Switched Multicam to Angle $angleNumber1Based"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        fun resolveMcMedia(c: TimelineClip): MediaPoolItem? {
            val media = c.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
                ?: return null
            return media.takeIf { it.type == MediaItemType.MULTICAM_CLIP || it.multicamAngles.isNotEmpty() }
        }

        // On Alt+1..9 (`!cutAtPlayhead`), if multiple Multicam clips are selected, switch all of them at once!
        val selectedMcClips = curTl.clips.filter { it.id in state.selectedTimelineClipIds && resolveMcMedia(it) != null }
        if (!cutAtPlayhead && selectedMcClips.size > 1) {
            val updatedTl = selectedMcClips.fold(curTl) { accTl, mcClip ->
                val mcItem = resolveMcMedia(mcClip) ?: return@fold accTl
                val maxAngles = mcItem.multicamAngles.map { it.angleIndex }.distinct().size.takeIf { it > 0 } ?: Int.MAX_VALUE
                TimelineEditEngine.cutOrSwitchMulticamAngle(
                    timeline = accTl,
                    clipId = mcClip.id,
                    newAngleIndex = angleIdx,
                    atFrame = ph,
                    cutAtPlayhead = false,
                    switchVideo = switchVideo,
                    switchAudio = switchAudio,
                    maxAngleCount = maxAngles
                )
            }
            return@mutateProject proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
        }

        // Strict guard: NEVER blade-split an ordinary non-multicam clip when Multicam viewer mode happens to be open!
        val underPlayhead = curTl.clips
            .filter { ph in it.recordStartFrame until it.recordEndFrame && resolveMcMedia(it) != null }
            .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }.thenByDescending { it.trackIndex })
            .firstOrNull()
            ?: selectedMcClips
                .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }.thenByDescending { it.trackIndex })
                .firstOrNull()
            ?: return@mutateProject proj

        val mcItem = resolveMcMedia(underPlayhead) ?: return@mutateProject proj
        val maxAngles = mcItem.multicamAngles.map { it.angleIndex }.distinct().size.takeIf { it > 0 } ?: Int.MAX_VALUE
        if (angleIdx !in 0 until maxAngles) return@mutateProject proj

        val updatedTl = TimelineEditEngine.cutOrSwitchMulticamAngle(
            timeline = curTl,
            clipId = underPlayhead.id,
            newAngleIndex = angleIdx,
            atFrame = ph,
            cutAtPlayhead = cutAtPlayhead,
            switchVideo = switchVideo,
            switchAudio = switchAudio,
            maxAngleCount = maxAngles
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Collects media IDs from selected Media Pool items, selected timeline clips, and the Source Viewer,
 * and opens the Clip Attributes dialog.
 * 選択中のメディアプール項目・タイムラインクリップ・ソースビューア素材を対象として「クリップ属性」ダイアログを開きます。
 */
internal fun ResolveEditorialActions.openClipAttributesImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val proj = state.activeProject
    val tl = proj.activeTimeline
    val fromTimeline = tl?.clips
        ?.filter { it.id in state.selectedTimelineClipIds }
        ?.mapNotNull { it.mediaPoolItemId }
        .orEmpty()
    val targetMediaIds = (state.selectedMediaPoolItemIds + fromTimeline + setOfNotNull(state.sourceViewerMediaId))
        .filter { id -> proj.mediaPool.any { it.id == id } }
        .toSet()
    controller.updateUi {
        it.copy(
            clipAttributesTargetIds = targetMediaIds,
            showClipAttributesDialog = true
        )
    }
}

/**
 * Toggles the enabled/disabled state (`D`) of selected timeline clips (or the clip under the playhead),
 * respecting Linked Selection.
 * 選択中（または再生ヘッド下）のタイムラインクリップの有効／無効状態をリンク選択設定に従って切り替えます（`D`）。
 */
internal fun ResolveEditorialActions.toggleSelectedClipsEnabledImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
    val ids = if (state.selectedTimelineClipIds.isNotEmpty()) {
        TimelineEditEngine.expandWithLinkedIfEnabled(tl, state.selectedTimelineClipIds, effLinked)
    } else {
        findTargetClipAtOrSelected(state, tl)?.let { target ->
            TimelineEditEngine.expandWithLinkedIfEnabled(tl, setOf(target.id), effLinked)
        }.orEmpty()
    }
    if (ids.isEmpty()) return
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled clip enable state") { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updated = curTl.copy(
            clips = curTl.clips.map { c -> if (c.id in ids) c.copy(enabled = !c.enabled) else c }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
    }
}

/**
 * Mark Clip (`X`): Marks the full duration of the focused source clip, or on the timeline marks:
 * 1. Selected clip spanning the playhead on an unlocked track,
 * 2. Topmost clip spanning the playhead on an unlocked Auto-Select track, or
 * 3. Empty gap spanning the playhead on the patched / highest Auto-Select track.
 * クリップマーク（`X`）：ソースフォーカス時は素材全体を、タイムライン時は（1）再生ヘッド上の選択クリップ →（2）Auto-Selectトラック上のクリップ →（3）再生ヘッドを含むギャップ区間の順にIn/Outを設定します。
 */
internal fun ResolveEditorialActions.markClipAtPlayheadImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (state.isSourceViewerFocused) {
        val (srcItem, localFrame) = resolveFocusedSourceMediaAndFrame(state) ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked Source Clip In/Out") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { item ->
                    if (item.id == srcItem.id) item.copy(markInFrame = 0L, markOutFrame = item.durationFrames) else item
                }
            )
        }
        if (isSourceTapeMode(state)) {
            controller.updateUi { it.copy(sourceViewerMediaId = srcItem.id, sourceViewerFrame = localFrame) }
        }
        return
    }
    val tl = state.activeProject.activeTimeline ?: return
    val ph = tl.playheadFrame
    val trackMap = tl.tracks.associateBy { it.type to it.index }

    // 1. Check selectedTimelineClipIds spanning playhead first (on unlocked tracks)
    val selectedAtPh = tl.clips
        .filter { c ->
            c.id in state.selectedTimelineClipIds &&
                c.enabled &&
                trackMap[c.trackType to c.trackIndex]?.isLocked != true &&
                ph in c.recordStartFrame until c.recordEndFrame
        }
        .sortedWith(
            compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO && it.trackIndex == state.patchedVideoTrackIndex }
                .thenByDescending { it.trackType == TrackType.VIDEO }
                .thenByDescending { it.trackIndex }
        )
        .firstOrNull()

    // 2. Else check unlocked Auto-Select tracks (falling back to unlocked tracks if none has Auto-Select)
    val autoTracks = tl.tracks.filter {
        !it.isLocked && it.isAutoSelect && (it.type != TrackType.VIDEO || it.isEnabled)
    }
    val eligibleKeys = (if (autoTracks.isNotEmpty()) autoTracks else tl.tracks.filter { !it.isLocked })
        .map { it.type to it.index }
        .toSet()

    val clipAtPh = selectedAtPh ?: tl.clips
        .filter { c ->
            c.enabled &&
                (c.trackType to c.trackIndex) in eligibleKeys &&
                ph in c.recordStartFrame until c.recordEndFrame
        }
        .sortedWith(
            compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO && it.trackIndex == state.patchedVideoTrackIndex }
                .thenByDescending { it.trackType == TrackType.VIDEO }
                .thenByDescending { it.trackIndex }
        )
        .firstOrNull()

    val onDeliver = state.currentPage == ResolvePage.DELIVER
    if (clipAtPh != null) {
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Marked Clip '${clipAtPh.name}' [${clipAtPh.recordStartFrame}..${clipAtPh.recordEndFrame}]"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            proj.copy(
                timelines = proj.timelines.map {
                    if (it.id == curTl.id) it.copy(markInFrame = clipAtPh.recordStartFrame, markOutFrame = clipAtPh.recordEndFrame) else it
                },
                deliverSettings = if (onDeliver) {
                    proj.deliverSettings.copy(renderEntireTimeline = false)
                } else proj.deliverSettings
            )
        }
        return
    }

    // 3. No clip spans ph -> mark empty gap spanning ph on patchedVideoTrackIndex (or highest Auto-Select video track)
    val patchedVTrack = tl.tracks.firstOrNull {
        it.type == TrackType.VIDEO && it.index == state.patchedVideoTrackIndex && !it.isLocked
    }
    val highestAutoVTrack = tl.tracks
        .filter { it.type == TrackType.VIDEO && it.isAutoSelect && !it.isLocked }
        .maxByOrNull { it.index }
    val fallbackAutoAudioTrack = tl.tracks
        .filter { it.type == TrackType.AUDIO && it.isAutoSelect && !it.isLocked }
        .maxByOrNull { it.index }
    val gapCandidateTracks = listOfNotNull(
        patchedVTrack?.takeIf { it.isAutoSelect },
        highestAutoVTrack,
        patchedVTrack,
        fallbackAutoAudioTrack
    ).distinctBy { it.type to it.index }

    val gap = gapCandidateTracks.firstNotNullOfOrNull { trk ->
        TimelineEditEngine.findGapAtFrame(tl, trk.type, trk.index, ph)
    } ?: return

    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Marked Gap [${gap.startFrame}..${gap.endFrame}]"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        proj.copy(
            timelines = proj.timelines.map {
                if (it.id == curTl.id) it.copy(markInFrame = gap.startFrame, markOutFrame = gap.endFrame) else it
            },
            deliverSettings = if (onDeliver) {
                proj.deliverSettings.copy(renderEntireTimeline = false)
            } else proj.deliverSettings
        )
    }
}

/**
 * Clears Mark In (`Alt+I`) on the focused Source clip or active Timeline (restoring full-timeline Deliver range if both marks become null).
 * フォーカス中のソース素材またはアクティブタイムラインのMark Inのみを解除します（`Alt+I`）。
 */
internal fun ResolveEditorialActions.clearMarkInOnlyImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (state.isSourceViewerFocused) {
        val (srcItem, _) = resolveFocusedSourceMediaAndFrame(state) ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Source Mark In") { proj ->
            proj.copy(mediaPool = proj.mediaPool.map { if (it.id == srcItem.id) it.copy(markInFrame = null) else it })
        }
    } else {
        val onDeliver = state.currentPage == ResolvePage.DELIVER
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Timeline Mark In") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val nextTl = curTl.copy(markInFrame = null)
            val resetDeliverRange = onDeliver && nextTl.markInFrame == null && nextTl.markOutFrame == null
            proj.copy(
                timelines = proj.timelines.map { if (it.id == curTl.id) nextTl else it },
                deliverSettings = if (resetDeliverRange) {
                    proj.deliverSettings.copy(renderEntireTimeline = true)
                } else proj.deliverSettings
            )
        }
    }
}

/**
 * Clears Mark Out (`Alt+O`) on the focused Source clip or active Timeline (restoring full-timeline Deliver range if both marks become null).
 * フォーカス中のソース素材またはアクティブタイムラインのMark Outのみを解除します（`Alt+O`）。
 */
internal fun ResolveEditorialActions.clearMarkOutOnlyImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (state.isSourceViewerFocused) {
        val (srcItem, _) = resolveFocusedSourceMediaAndFrame(state) ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Source Mark Out") { proj ->
            proj.copy(mediaPool = proj.mediaPool.map { if (it.id == srcItem.id) it.copy(markOutFrame = null) else it })
        }
    } else {
        val onDeliver = state.currentPage == ResolvePage.DELIVER
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Timeline Mark Out") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val nextTl = curTl.copy(markOutFrame = null)
            val resetDeliverRange = onDeliver && nextTl.markInFrame == null && nextTl.markOutFrame == null
            proj.copy(
                timelines = proj.timelines.map { if (it.id == curTl.id) nextTl else it },
                deliverSettings = if (resetDeliverRange) {
                    proj.deliverSettings.copy(renderEntireTimeline = true)
                } else proj.deliverSettings
            )
        }
    }
}

/**
 * Creates a bounded `MediaItemType.SUBCLIP` in the Media Pool from the active source clip's In/Out range (`Alt+B`),
 * computing accurate start timecode and cumulative subclip bounds.
 * ソース素材のIn/Out区間から新しいサブクリップ（`SUBCLIP`）を生成してメディアプールへ追加し、開始タイムコードと境界オフセットを継承します（`Alt+B`）。
 */
internal fun ResolveEditorialActions.createSubclipFromSourceInOutImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val projSnapshot = state.activeProject
    val srcItem = state.sourceViewerMediaId?.let { id -> projSnapshot.mediaPool.firstOrNull { it.id == id } }
        ?: projSnapshot.mediaPool.firstOrNull { it.id in state.selectedMediaPoolItemIds }
        ?: projSnapshot.mediaPool.firstOrNull { it.type == MediaItemType.VIDEO || it.type == MediaItemType.AUDIO }
        ?: return

    val inF = (srcItem.markInFrame ?: 0L).coerceIn(0L, (srcItem.durationFrames - 1L).coerceAtLeast(0L))
    val outF = (srcItem.markOutFrame?.takeIf { it > inF } ?: srcItem.durationFrames).coerceAtLeast(inF + 1L)
    val subDur = (outF - inF).coerceAtLeast(1L)
    val newId = "subclip_${UUID.randomUUID().toString().take(8)}"

    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Created Subclip (${subDur}f) from '${srcItem.name}'"
    ) { proj ->
        val subCount = proj.mediaPool.count { it.type == MediaItemType.SUBCLIP && (it.parentMediaId == srcItem.id || it.parentMediaId == srcItem.parentMediaId) } + 1
        val baseName = srcItem.name.substringBeforeLast('.').ifBlank { srcItem.name }
        val subclip = srcItem.copy(
            id = newId,
            binId = state.selectedBinId.ifBlank { srcItem.binId },
            name = "$baseName Subclip $subCount",
            type = MediaItemType.SUBCLIP,
            parentMediaId = srcItem.parentMediaId ?: srcItem.id,
            subclipInFrame = srcItem.subclipInFrame + inF,
            subclipOutFrame = srcItem.subclipInFrame + outF,
            durationFrames = subDur,
            startTc = TimecodeUtils.framesToTimecode(inF, srcItem.fps, srcItem.startTc),
            markInFrame = null,
            markOutFrame = null
        )
        proj.copy(mediaPool = proj.mediaPool + subclip)
    }
    controller.updateUi {
        it.copy(
            selectedMediaPoolItemIds = setOf(newId),
            sourceViewerMediaId = newId,
            sourceViewerFrame = 0L
        )
    }
}

/**
 * Smart Add Marker (`M`):
 * - When Source Viewer is focused (or on `MEDIA`), adds/updates the marker on `MediaPoolItem.markers`
 *   at the active source clip frame (resolving via [SourceTapeHelper] in `Source Tape` mode).
 * - Otherwise, if a selected timeline clip contains the playhead, adds the marker to `TimelineClip.markers`
 *   at the clip-local frame (`playhead - clip.recordStartFrame`); else adds to `TimelineModel.markers`.
 *
 * スマートマーカー追加（`M`）：ソースフォーカス時（またはMediaページ）はメディア素材へ、再生ヘッドを含むタイムラインクリップ選択時はクリップローカル位置へ、それ以外はタイムラインルーラーへマーカーを追加します。
 */
internal fun ResolveEditorialActions.addSmartMarkerAtPlayheadImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    color: String = "Blue"
): Pair<String?, Long>? {
    if (state.isSourceViewerFocused || state.currentPage == ResolvePage.MEDIA) {
        val (mediaItem, localFrame) = resolveFocusedSourceMediaAndFrame(state) ?: return null
        if (isSourceTapeMode(state)) {
            controller.updateUi { it.copy(sourceViewerMediaId = mediaItem.id, sourceViewerFrame = localFrame) }
        }
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Added Source Marker on '${mediaItem.name}' (+${localFrame}f)"
        ) { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { item ->
                    if (item.id == mediaItem.id) {
                        val existing = item.markers.firstOrNull { it.frameId == localFrame }
                        val marker = existing ?: MarkerModel(
                            frameId = localFrame,
                            color = color,
                            name = "Marker ${item.markers.size + 1}"
                        )
                        val deduped = (item.markers.filterNot { it.frameId == localFrame } + marker).sortedBy { it.frameId }
                        item.copy(markers = deduped)
                    } else item
                }
            )
        }
        return "media:${mediaItem.id}" to localFrame
    }

    val tl = state.activeProject.activeTimeline ?: return null
    val ph = tl.playheadFrame
    val selectedClipAtPh = tl.clips
        .filter { it.id in state.selectedTimelineClipIds && ph in it.recordStartFrame until it.recordEndFrame }
        .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }.thenByDescending { it.trackIndex })
        .firstOrNull()

    return if (selectedClipAtPh != null) {
        val localFrame = (ph - selectedClipAtPh.recordStartFrame).coerceAtLeast(0L)
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Added Clip Marker on '${selectedClipAtPh.name}' (+${localFrame}f)"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updatedClips = curTl.clips.map { c ->
                if (c.id == selectedClipAtPh.id) {
                    val marker = MarkerModel(
                        frameId = localFrame,
                        color = color,
                        name = "Marker ${c.markers.size + 1}"
                    )
                    val deduped = (c.markers.filterNot { it.frameId == localFrame } + marker).sortedBy { it.frameId }
                    c.copy(markers = deduped)
                } else c
            }
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) curTl.copy(clips = updatedClips) else it })
        }
        selectedClipAtPh.id to localFrame
    } else {
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Added Timeline Marker at frame $ph"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val marker = MarkerModel(
                frameId = ph,
                color = color,
                name = "Marker ${curTl.markers.size + 1}"
            )
            proj.copy(
                timelines = proj.timelines.map {
                    if (it.id == curTl.id) TimelineEditEngine.addOrUpdateMarker(it, marker) else it
                }
            )
        }
        null to ph
    }
}

/**
 * Handles pressing `M`: opens the Modify Marker dialog when the playhead is already parked on an existing
 * timeline or selected-clip marker (double-press `M` workflow), otherwise adds a new smart marker.
 * `M` キー押下時の処理：再生ヘッド位置に既存マーカーがある場合はマーカー編集ダイアログを開き（2回押し編集ワークフロー）、無い場合は新規マーカーを追加します。
 */
internal fun ResolveEditorialActions.handleMarkerShortcutMImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onFallbackAddMarker: () -> Unit = {}
) {
    if (!state.isSourceViewerFocused &&
        state.currentPage in setOf(
            ResolvePage.CUT,
            ResolvePage.EDIT,
            ResolvePage.FAIRLIGHT,
            ResolvePage.COLOR,
            ResolvePage.DELIVER
        )
    ) {
        val tl = state.activeProject.activeTimeline
        if (tl != null) {
            val ph = tl.playheadFrame
            if (tl.markers.any { it.frameId == ph }) {
                controller.updateUi {
                    it.copy(
                        showModifyMarkerDialog = true,
                        editingMarkerFrame = ph,
                        editingMarkerClipId = null
                    )
                }
                return
            }
            val selClipAtPh = tl.clips
                .filter { it.id in state.selectedTimelineClipIds && ph in it.recordStartFrame until it.recordEndFrame }
                .sortedWith(
                    compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }
                        .thenByDescending { it.trackIndex }
                )
                .firstOrNull()
            if (selClipAtPh != null) {
                val localF = (ph - selClipAtPh.recordStartFrame).coerceAtLeast(0L)
                if (selClipAtPh.markers.any { it.frameId == localF }) {
                    controller.updateUi {
                        it.copy(
                            showModifyMarkerDialog = true,
                            editingMarkerFrame = localF,
                            editingMarkerClipId = selClipAtPh.id
                        )
                    }
                    return
                }
            }
        }
    }
    if (addSmartMarkerAtPlayhead(state, controller) == null) {
        onFallbackAddMarker()
    }
}

/**
 * Moves selected timeline clips (and linked partners when enabled) one track up (`Alt+Up`) or down (`Alt+Down`).
 * 選択中のタイムラインクリップ（およびリンク有効時のペア）を1トラック上（`Alt+Up`）または下（`Alt+Down`）へ移動します。
 */
internal fun ResolveEditorialActions.moveSelectedClipsVerticalImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    up: Boolean
) {
    if (state.selectedTimelineClipIds.isEmpty()) return
    val delta = if (up) +1 else -1
    val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        if (up) "Moved Selected Clips Up" else "Moved Selected Clips Down"
    ) { proj ->
        val tl = proj.activeTimeline ?: return@mutateProject proj
        val targetIds = TimelineEditEngine.expandWithLinkedIfEnabled(
            tl,
            state.selectedTimelineClipIds,
            effLinked
        )
        val updatedTl = TimelineEditEngine.moveSelectedClipsVerticalTrack(
            tl,
            targetIds,
            delta
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it })
    }
}

/**
 * Opens the Modify Marker dialog (`Ctrl+M`) for the marker under the playhead (creating one first if none exists).
 * 再生ヘッド位置のマーカー（未作成の場合は新規作成して）に対するマーカー編集ダイアログを開きます（`Ctrl+M`）。
 */
internal fun ResolveEditorialActions.openModifyMarkerAtPlayheadImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (state.isSourceViewerFocused || state.currentPage == ResolvePage.MEDIA) {
        val (mediaItem, localFrame) = resolveFocusedSourceMediaAndFrame(state) ?: return
        if (mediaItem.markers.none { it.frameId == localFrame }) {
            addSmartMarkerAtPlayhead(state, controller)
        }
        controller.updateUi {
            it.copy(
                sourceViewerMediaId = mediaItem.id,
                sourceViewerFrame = localFrame,
                editingMarkerClipId = "media:${mediaItem.id}",
                editingMarkerFrame = localFrame,
                showModifyMarkerDialog = true
            )
        }
        return
    }

    val tl = state.activeProject.activeTimeline ?: return
    val ph = tl.playheadFrame
    val selClip = tl.clips
        .filter { it.id in state.selectedTimelineClipIds && ph in it.recordStartFrame until it.recordEndFrame }
        .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }.thenByDescending { it.trackIndex })
        .firstOrNull()

    if (selClip != null) {
        val localF = ph - selClip.recordStartFrame
        if (selClip.markers.any { it.frameId == localF }) {
            controller.updateUi {
                it.copy(
                    editingMarkerClipId = selClip.id,
                    editingMarkerFrame = localF,
                    showModifyMarkerDialog = true
                )
            }
            return
        }
    }
    if (tl.markers.any { it.frameId == ph }) {
        controller.updateUi {
            it.copy(
                editingMarkerClipId = null,
                editingMarkerFrame = ph,
                showModifyMarkerDialog = true
            )
        }
        return
    }
    // Add marker at playhead first if none exists there, then open Modify Marker dialog
    val created = addSmartMarkerAtPlayhead(state, controller) ?: return
    controller.updateUi {
        it.copy(
            editingMarkerClipId = created.first,
            editingMarkerFrame = created.second,
            showModifyMarkerDialog = true
        )
    }
}

/**
 * Deletes any Source, Clip, or Timeline marker within +/-1 frame of the current playhead (`Alt+M`).
 * 現在の再生ヘッド位置（±1フレーム許容）にあるソース／クリップ／タイムラインマーカーを削除します（`Alt+M`）。
 */
internal fun ResolveEditorialActions.deleteMarkerAtPlayheadImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (state.isSourceViewerFocused || state.currentPage == ResolvePage.MEDIA) {
        val (mediaItem, localFrame) = resolveFocusedSourceMediaAndFrame(state) ?: return
        if (mediaItem.markers.any { abs(it.frameId - localFrame) <= 1L }) {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Source Clip Marker") { proj ->
                proj.copy(
                    mediaPool = proj.mediaPool.map { item ->
                        if (item.id == mediaItem.id) {
                            item.copy(markers = item.markers.filterNot { abs(it.frameId - localFrame) <= 1L })
                        } else item
                    }
                )
            }
        }
        return
    }

    val tl = state.activeProject.activeTimeline ?: return
    val ph = tl.playheadFrame
    val selClip = tl.clips
        .filter { it.id in state.selectedTimelineClipIds && ph in it.recordStartFrame until it.recordEndFrame }
        .firstOrNull { c -> c.markers.any { abs(it.frameId - (ph - c.recordStartFrame)) <= 1L } }

    if (selClip != null) {
        val localF = ph - selClip.recordStartFrame
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Clip Marker") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updatedClips = curTl.clips.map { c ->
                if (c.id == selClip.id) {
                    c.copy(markers = c.markers.filterNot { abs(it.frameId - localF) <= 1L })
                } else c
            }
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) curTl.copy(clips = updatedClips) else it })
        }
    } else if (tl.markers.any { abs(it.frameId - ph) <= 1L }) {
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Timeline Marker") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = curTl.copy(markers = curTl.markers.filterNot { abs(it.frameId - ph) <= 1L })
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }
}

/**
 * Jumps playhead to the previous (`;`) or next (`'`) clip start boundary, updating clip selection when
 * `selectionFollowsPlayhead` is enabled.
 * 前のクリップ先頭（`;`）または次のクリップ先頭（`'`）へジャンプし、`selectionFollowsPlayhead` 有効時は選択状態も追従更新します。
 */
internal fun ResolveEditorialActions.jumpToClipBoundaryImpl(state: ResolveWorkspaceState, controller: ResolveController, next: Boolean) {
    val tl = state.activeProject.activeTimeline ?: return
    val starts = tl.clips.map { it.recordStartFrame }.distinct().sorted()
    if (starts.isEmpty()) return
    val target = if (next) {
        starts.firstOrNull { it > tl.playheadFrame } ?: starts.last()
    } else {
        starts.lastOrNull { it < tl.playheadFrame } ?: starts.first()
    }
    controller.seekTimelineFrame(target)
    if (state.selectionFollowsPlayhead) {
        val clipAtTarget = tl.clips.filter { target in it.recordStartFrame until it.recordEndFrame }
            .maxByOrNull { if (it.trackType == TrackType.VIDEO) 100 + it.trackIndex else it.trackIndex }
        if (clipAtTarget != null) {
            val nextSel = TimelineEditEngine.expandWithLinkedIfEnabled(
                tl,
                setOf(clipAtTarget.id),
                state.editLinkedSelection
            )
            controller.updateUi { it.copy(selectedTimelineClipIds = nextSel) }
        }
    }
}

/**
 * Jumps playhead to the previous (`Shift+Up`) or next (`Shift+Down`) timeline or clip marker.
 * タイムラインマーカーおよびクリップマーカーを統合走査し、前（`Shift+Up`）または次（`Shift+Down`）のマーカー位置へ移動します。
 */
internal fun ResolveEditorialActions.jumpToMarkerImpl(state: ResolveWorkspaceState, controller: ResolveController, next: Boolean) {
    val tl = state.activeProject.activeTimeline ?: return
    val clipMarkerFrames = tl.clips.flatMap { c -> c.markers.map { m -> c.recordStartFrame + m.frameId } }
    val allFrames = (tl.markers.map { it.frameId } + clipMarkerFrames).distinct().sorted()
    if (allFrames.isEmpty()) return
    val target = if (next) {
        allFrames.firstOrNull { it > tl.playheadFrame } ?: allFrames.last()
    } else {
        allFrames.lastOrNull { it < tl.playheadFrame } ?: allFrames.first()
    }
    controller.seekTimelineFrame(target)
}

/**
 * Jumps playhead to the previous (`[`) or next (`]`) property, color, or speed keyframe (falling back to
 * edit points if no keyframes exist on the timeline).
 * プロパティ／カラー／速度変更の全キーフレームを走査して前後（`[` / `]`）へジャンプします（キーフレームが無い場合は編集点移動へフォールバック）。
 */
internal fun ResolveEditorialActions.jumpToKeyframeImpl(state: ResolveWorkspaceState, controller: ResolveController, next: Boolean) {
    val tl = state.activeProject.activeTimeline ?: return
    val kfFrames = tl.clips.flatMap { c ->
        val editKf = c.keyframes.values.flatten().map { c.recordStartFrame + it.frameOffset }
        val colorKf = c.colorKeyframes.map { c.recordStartFrame + it.localFrameOffset }
        val speedKf = c.speedPoints.map { c.recordStartFrame + it.timelineOffsetFrames }
        editKf + colorKf + speedKf
    }.distinct().sorted()
    if (kfFrames.isEmpty()) {
        if (next) controller.jumpNextEditPoint() else controller.jumpPrevEditPoint()
        return
    }
    val target = if (next) {
        kfFrames.firstOrNull { it > tl.playheadFrame } ?: kfFrames.last()
    } else {
        kfFrames.lastOrNull { it < tl.playheadFrame } ?: kfFrames.first()
    }
    controller.seekTimelineFrame(target)
}

/**
 * Seeks the focused Source Viewer or active Timeline to its Mark In frame (`Shift+I`, or `0` if unset).
 * フォーカス中のソースビューアまたはタイムラインのMark In位置へジャンプします（`Shift+I`）。
 */
internal fun ResolveEditorialActions.jumpToMarkInImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (state.isSourceViewerFocused) {
        val srcId = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull() ?: return
        val inF = state.activeProject.mediaPool.firstOrNull { it.id == srcId }?.markInFrame ?: 0L
        controller.seekSourceFrame(inF)
    } else {
        val inF = state.activeProject.activeTimeline?.markInFrame ?: 0L
        controller.seekTimelineFrame(inF)
    }
}

/**
 * Seeks the focused Source Viewer or active Timeline to the last inclusive frame before Mark Out (`Shift+O`).
 * フォーカス中のソースビューアまたはタイムラインのMark Out直前フレーム（最終表示フレーム）へジャンプします（`Shift+O`）。
 */
internal fun ResolveEditorialActions.jumpToMarkOutImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (state.isSourceViewerFocused) {
        val srcId = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull() ?: return
        val item = state.activeProject.mediaPool.firstOrNull { it.id == srcId } ?: return
        val outF = item.markOutFrame?.let { (it - 1L).coerceAtLeast(0L) }
            ?: (item.durationFrames - 1L).coerceAtLeast(0L)
        controller.seekSourceFrame(outF)
    } else {
        val tl = state.activeProject.activeTimeline ?: return
        val outF = tl.markOutFrame?.let { (it - 1L).coerceAtLeast(0L) }
            ?: (tl.durationFrames - 1L).coerceAtLeast(0L)
        controller.seekTimelineFrame(outF)
    }
}
