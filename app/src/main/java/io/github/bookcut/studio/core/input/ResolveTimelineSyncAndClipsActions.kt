package io.github.bookcut.studio.core.input

import android.content.Context
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Page-aware deletion, Media Pool bin creation, Full-Page / Enhanced Viewer layout toggles, inline
 * Retime Curve & speed reset, clip linking, Duration Marker <-> In/Out conversion, Adjustment Clip
 * insertion, Audio Cut Detection, and Timecode / Waveform Auto-Sync Audio for BookCut Studio.
 *
 * ### Architectural Role & Key Flows (English)
 * - **Page-Aware Deletion ([dispatchPageAwareDeleteImpl] / [deleteTimelineSelectionImpl])**: Routes
 *   `Backspace` (Lift / Standard Delete) and `Delete` / `Shift+Backspace` (Ripple Delete) safely per
 *   workspace page: Deliver Render Queue jobs on `DELIVER`, VFX nodes on `FUSION`, continuity-preserving
 *   Color node extraction on `COLOR`, strict no-op timeline protection on `PHOTO`, range/audio clip
 *   deletion on `FAIRLIGHT`, selected gap ripple-deletion, Media Pool / Power Bin cascade removal, and
 *   edit-point transition removal / through-edit healing or In/Out range Lift/Extract on `CUT`/`EDIT`.
 * - **Clip & Marker Utilities**: Implements `Ctrl+Shift+N` bin creation, `Shift+F` / `Alt+F` viewer
 *   expansion, `Shift+C` inline Retime Curve toggles & 100% speed resets, `Shift+A` Mark Selected,
 *   `Ctrl+Alt+L` V/A clip linking/unlinking, bidirectional Duration Marker <-> In/Out conversion, and
 *   collision-free Adjustment Clip track placement.
 * - **Audio Cut Detection & Auto-Sync**: Detects local silence valleys in cached waveform envelopes to
 *   blade-split dialogue/music phrases ([detectAudioCutsOnTimelineImpl]) and aligns external field-recorder
 *   audio to camera video via SMPTE start timecode or PCM waveform cross-correlation ([autoSyncSelectedMediaAudioImpl]).
 *
 * ### アーキテクチャ上の役割と主要フロー（日本語）
 * - **ページ認識型の安全な削除ルーティング**: `Backspace`（リフト／通常削除）と `Delete` / `Shift+Backspace`
 *   （リップル削除）を現在のページに応じて厳密に振り分けます（`DELIVER` のレンダーキュー削除、`FUSION` のVFXノード削除、
 *   `COLOR` のワイヤー接続を維持したノード抽出、`PHOTO` でのタイムライン誤削除防止、`FAIRLIGHT` の音声範囲削除、
 *   選択ギャップのリップル削除、メディアプール削除時の参照クリップ連動整理、および編集点トランジション削除／In-Out区間抽出）。
 * - **クリップ・マーカー・ビューア管理**: 新規ビン作成、フルページ／エンハンスドビューア切替、インラインリタイムカーブ表示と
 *   100%速度リセット、選択クリップ全体のIn/Out設定、映像・音声クリップのリンク／解除、デュレーションマーカーとIn/Outの相互変換、
 *   および空き上位トラックを自動確保する調整クリップ（Adjustment Clip）挿入を提供します。
 * - **音声カット検出と自動音声同期（Auto-Sync Audio）**: 波形エンベロープの無音谷検出による自動分割と、開始タイムコードまたは
 *   PCM波形相互相関（`RealMediaDecoder.computeWaveformSyncOffsetFrames`）による外部録音音声とカメラ映像の自動同期を実行します。
 */

/**
 * Deletes the active timeline selection: removes a transition or heals a through-edit when an edit point
 * is selected, lifts/extracts an active Mark In/Out range when no clips are selected, or deletes/ripple-deletes
 * selected timeline clips (honoring Cut page primary-track ripple rules and Linked Selection).
 * タイムライン選択対象の削除：編集点選択時はトランジション削除またはスルー編集結合、未選択かつIn/Out設定時は区間リフト／抽出、クリップ選択時は通常削除またはリップル削除を実行します。
 */
internal fun ResolveEditorialActions.deleteTimelineSelectionImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    ripple: Boolean
) {
    val tl = state.activeProject.activeTimeline ?: return
    val selectedEp = state.selectedEditPoint
    if (selectedEp != null && state.selectedTimelineClipIds.isEmpty()) {
        var actionBanner: String? = null
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Deleted transition / healed edit at frame ${selectedEp.cutFrame}"
        ) { proj ->
            proj.copy(
                timelines = proj.timelines.map { t ->
                    if (t.id == tl.id) {
                        val (updatedTl, msg) = TimelineEditEngine.removeTransitionOrHealAtEditPoint(t, selectedEp)
                        actionBanner = msg
                        updatedTl
                    } else t
                }
            )
        }
        controller.updateUi { ui ->
            ui.copy(
                selectedEditPoint = if (actionBanner?.startsWith("Removed transition") == true) {
                    selectedEp.copy(isTransitionSelected = false)
                } else null,
                statusBannerMessage = actionBanner ?: ui.statusBannerMessage
            )
        }
        return
    }

    if (state.selectedTimelineClipIds.isEmpty()) {
        val inF = tl.markInFrame
        val outF = tl.markOutFrame
        if (inF != null && outF != null && outF > inF) {
            val doRipple = ripple || (state.currentPage == ResolvePage.CUT && state.cutRippleOn)
            controller.mutateProject(
                UndoStackDomain.TIMELINE_EDITORIAL,
                if (doRipple) "Extracted timeline In/Out range" else "Lifted timeline In/Out range"
            ) { proj ->
                proj.copy(
                    timelines = proj.timelines.map { t ->
                        if (t.id == tl.id) {
                            TimelineEditEngine.liftOrExtractTimelineRange(
                                timeline = t,
                                rangeStart = inF,
                                rangeEnd = outF,
                                rippleExtract = doRipple
                            )
                        } else t
                    }
                )
            }
        }
        return
    }

    val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        if (ripple) "Ripple deleted selected clip(s)" else "Deleted selected clip(s)"
    ) { proj ->
        proj.copy(
            timelines = proj.timelines.map { t ->
                if (t.id == tl.id) {
                    val expandedIds = TimelineEditEngine.expandWithLinkedIfEnabled(
                        timeline = t,
                        clipIds = state.selectedTimelineClipIds,
                        expandLinked = effLinked
                    )
                    TimelineEditEngine.deleteSelectedClips(
                        timeline = t,
                        clipIds = expandedIds,
                        rippleDelete = ripple,
                        isCutPagePrimaryTrack = !ripple && state.currentPage == ResolvePage.CUT && state.cutRippleOn,
                        expandLinked = effLinked
                    )
                } else t
            }
        )
    }
    controller.updateUi {
        it.copy(
            selectedTimelineClipIds = emptySet(),
            unlinkedSelectionOverride = false,
            selectedEditPoint = null
        )
    }
}

/**
 * Master page-aware delete router invoked by `Backspace`, `Delete`, `Shift+Backspace`, and `Edit > Delete`.
 * Prevents cross-page accidents (such as deleting off-screen timeline clips while on `PHOTO` or `DELIVER`)
 * and cascades Media Pool timeline/clip purges cleanly while ensuring at least one valid timeline survives.
 * 全ページ共通の削除ディスパッチャー。表示中ページに応じた適切な削除対象（レンダーキュー、VFXノード、カラーノード、音声範囲、ギャップ、メディアプール、タイムライン）へ安全に振り分けます。
 */
internal fun ResolveEditorialActions.dispatchPageAwareDeleteImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    ripple: Boolean,
    fallbackTimelineDelete: (Boolean) -> Unit = { doRipple ->
        deleteTimelineSelection(state, controller, doRipple)
    }
) {
    when (state.currentPage) {
        ResolvePage.DELIVER -> {
            val selectedJobIds = state.deliverSelectedJobIds
            val deletableIds = state.activeProject.renderQueue
                .filter { it.id in selectedJobIds && it.state != RenderJobState.RENDERING }
                .map { it.id }
                .toSet()
            if (deletableIds.isNotEmpty()) {
                controller.deleteDeliverRenderJobs(deletableIds)
            } else {
                controller.updateUi {
                    it.copy(statusBannerMessage = "Select a Render Queue job to delete")
                }
            }
            return
        }
        ResolvePage.FUSION -> {
            deleteSelectedFusionNode(state, controller)
            return
        }
        ResolvePage.COLOR -> {
            extractCurrentColorNode(state, controller)
            return
        }
        ResolvePage.PHOTO -> {
            // Never delete hidden timeline clips on Photo page!
            return
        }
        ResolvePage.FAIRLIGHT -> {
            val range = state.fairlightRangeSelection
            if (range != null) {
                controller.mutateProject(
                    UndoStackDomain.TIMELINE_EDITORIAL,
                    if (ripple) "Ripple deleted Audio range" else "Deleted Audio range"
                ) { proj ->
                    val curTl = proj.activeTimeline ?: return@mutateProject proj
                    val updated = TimelineEditEngine.deleteFairlightRange(curTl, range, ripple = ripple)
                    proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
                }
                controller.updateUi { it.copy(fairlightRangeSelection = null) }
                return
            }
            if (state.selectedTimelineGap == null) {
                val tl = state.activeProject.activeTimeline ?: return
                val audioSelectedIds = tl.clips
                    .filter { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.AUDIO }
                    .map { it.id }
                    .toSet()
                if (audioSelectedIds.isNotEmpty()) {
                    controller.mutateProject(
                        UndoStackDomain.TIMELINE_EDITORIAL,
                        if (ripple) "Ripple deleted Audio clip(s)" else "Deleted Audio clip(s)"
                    ) { proj ->
                        val curTl = proj.activeTimeline ?: return@mutateProject proj
                        val updated = TimelineEditEngine.deleteSelectedClips(
                            timeline = curTl,
                            clipIds = audioSelectedIds,
                            rippleDelete = ripple,
                            isCutPagePrimaryTrack = false,
                            expandLinked = false
                        )
                        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
                    }
                    controller.updateUi {
                        it.copy(
                            selectedTimelineClipIds = it.selectedTimelineClipIds - audioSelectedIds,
                            selectedEditPoint = null
                        )
                    }
                } else {
                    val inF = tl.markInFrame
                    val outF = tl.markOutFrame
                    if (inF != null && outF != null && outF > inF) {
                        controller.mutateProject(
                            UndoStackDomain.TIMELINE_EDITORIAL,
                            if (ripple) "Ripple deleted Audio In/Out range" else "Deleted Audio In/Out range"
                        ) { proj ->
                            val curTl = proj.activeTimeline ?: return@mutateProject proj
                            val updated = TimelineEditEngine.deleteFairlightRange(
                                timeline = curTl,
                                range = FairlightTimeRange(trackIndex = 0, startFrame = inF, endFrame = outF),
                                ripple = ripple
                            )
                            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
                        }
                    }
                }
                return
            }
        }
        else -> Unit
    }

    val selectedGap = state.selectedTimelineGap
    if (selectedGap != null && (state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT || state.currentPage == ResolvePage.FAIRLIGHT)) {
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Ripple deleted ${selectedGap.durationFrames}f gap"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.rippleDeleteGap(curTl, selectedGap)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
        controller.updateUi { it.copy(selectedTimelineGap = null) }
        return
    }

    val activeTl = state.activeProject.activeTimeline
    val hasTimelineInOutRange = activeTl?.markInFrame != null &&
        activeTl.markOutFrame != null &&
        activeTl.markOutFrame > activeTl.markInFrame
    val isMediaPoolDeleteTarget = when (state.currentPage) {
        ResolvePage.MEDIA -> state.selectedMediaPoolItemIds.isNotEmpty()
        ResolvePage.CUT, ResolvePage.EDIT ->
            !hasTimelineInOutRange &&
                state.selectedTimelineClipIds.isEmpty() &&
                state.selectedEditPoint == null &&
                state.selectedTimelineGap == null &&
                state.selectedMediaPoolItemIds.isNotEmpty()
        else -> false
    }
    if (isMediaPoolDeleteTarget) {
        val targetIds = state.selectedMediaPoolItemIds
        val hasPoolTargets = state.activeProject.mediaPool.any { it.id in targetIds }
        val hasPowerBinTargets = state.powerBinItems.any { it.id in targetIds }
        var removedTimelineClipIds = emptySet<String>()
        if (hasPoolTargets) {
            controller.mutateProject(
                UndoStackDomain.TIMELINE_EDITORIAL,
                "Removed ${targetIds.size} clip(s) from Media Pool"
            ) { proj ->
                val deletedItems = proj.mediaPool.filter { it.id in targetIds }
                val deletedTimelineIds = deletedItems.mapNotNull { item ->
                    item.linkedTimelineId?.takeIf { item.type == MediaItemType.TIMELINE && it.isNotBlank() }
                }.toSet()

                val purgedIds = LinkedHashSet<String>()
                for (tl in proj.timelines) {
                    if (tl.id in deletedTimelineIds) {
                        tl.clips.forEach { purgedIds.add(it.id) }
                    }
                }

                val updatedTimelinesRaw = proj.timelines
                    .filterNot { it.id in deletedTimelineIds }
                    .map { tl ->
                        val deadIds = tl.clips
                            .filter { it.mediaPoolItemId in targetIds }
                            .flatMap { listOfNotNull(it.id, it.linkedClipId) }
                            .toSet()
                        if (deadIds.isEmpty()) {
                            tl
                        } else {
                            purgedIds.addAll(deadIds)
                            tl.copy(clips = tl.clips.filterNot { it.id in deadIds })
                        }
                    }

                val finalTimelines = if (updatedTimelinesRaw.isEmpty() && proj.timelines.isNotEmpty()) {
                    listOf(TimelineModel(id = "tl_${UUID.randomUUID().toString().take(8)}", name = "Timeline 1"))
                } else {
                    updatedTimelinesRaw
                }
                val nextActiveTimelineId = proj.activeTimelineId?.takeIf { activeId ->
                    finalTimelines.any { it.id == activeId }
                } ?: finalTimelines.firstOrNull()?.id

                removedTimelineClipIds = purgedIds
                proj.copy(
                    mediaPool = proj.mediaPool.filterNot { it.id in targetIds },
                    timelines = finalTimelines,
                    activeTimelineId = nextActiveTimelineId
                )
            }
        }
        if (hasPoolTargets || hasPowerBinTargets || state.currentPage == ResolvePage.MEDIA) {
            controller.updateUi { ui ->
                ui.copy(
                    powerBinItems = if (hasPowerBinTargets) {
                        ui.powerBinItems.filterNot { p -> p.id in targetIds }
                    } else ui.powerBinItems,
                    selectedMediaPoolItemIds = emptySet(),
                    sourceViewerMediaId = null,
                    selectedTimelineClipIds = ui.selectedTimelineClipIds - removedTimelineClipIds,
                    selectedEditPoint = ui.selectedEditPoint?.takeUnless { ep ->
                        ep.outgoingClipId in removedTimelineClipIds || ep.incomingClipId in removedTimelineClipIds
                    },
                    statusBannerMessage = if (hasPoolTargets) {
                        "Removed ${targetIds.size} clip(s) from Media Pool"
                    } else if (hasPowerBinTargets) {
                        "Removed ${targetIds.size} clip(s) from Power Bin"
                    } else ui.statusBannerMessage
                )
            }
            return
        }
    }
    if (state.currentPage == ResolvePage.MEDIA) {
        return
    }

    fallbackTimelineDelete(ripple)
}

/**
 * Creates a new child [MediaBin] inside the currently selected Media Pool folder (`Ctrl+Shift+N`) and selects it.
 * 現在選択中のメディアプールフォルダ配下に新しいビン（`MediaBin`）を作成し、選択状態にします（`Ctrl+Shift+N`）。
 */
internal fun ResolveEditorialActions.createNewBinInSelectedFolderImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val parentBinId = state.selectedBinId.ifBlank { "master" }
    val newBinId = "bin_${UUID.randomUUID().toString().take(6)}"
    val binLabel = "Bin ${state.activeProject.bins.size + 1}"
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created '$binLabel'") { proj ->
        val validParent = SourceTapeHelper.writableTargetBinId(parentBinId, proj.bins)
        proj.copy(
            bins = proj.bins + MediaBin(
                id = newBinId,
                name = binLabel,
                parentBinId = validParent
            )
        )
    }
    controller.updateUi { it.copy(selectedBinId = newBinId) }
}

/**
 * Toggles Full Page Viewer mode (`Shift+F`), mutually exclusive with Cinema Viewer mode.
 * フルページビューア表示（`Shift+F`）を切り替えます（シネマビューア表示とは排他制御されます）。
 */
internal fun ResolveEditorialActions.toggleFullPageViewerImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    controller.updateUi { cur ->
        val next = !cur.viewerFullPageMode
        cur.copy(
            viewerFullPageMode = next,
            viewerCinemaMode = if (next) false else cur.viewerCinemaMode,
            statusBannerMessage = if (next) "Full Page Viewer Active (Shift+F)" else "Exited Full Page Viewer"
        )
    }
}

/**
 * Toggles Enhanced Viewer mode (`Alt+F`), collapsing surrounding sidebars/docks to maximize viewer real estate.
 * エンハンスドビューア表示（`Alt+F`）を切り替え、周辺パネルを折りたたんでビューア領域を最大化／復元します。
 */
internal fun ResolveEditorialActions.toggleEnhancedViewerImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    controller.updateUi { cur ->
        val nextEnhanced = !cur.viewerEnhancedMode
        cur.copy(
            viewerEnhancedMode = nextEnhanced,
            editShowMediaPool = !nextEnhanced,
            editShowEffects = if (nextEnhanced) false else cur.editShowEffects,
            editShowInspector = !nextEnhanced,
            colorShowGallery = !nextEnhanced,
            colorShowLuts = if (nextEnhanced) false else cur.colorShowLuts,
            colorShowNodes = if (nextEnhanced) false else cur.colorShowNodes,
            fusionShowMediaPool = if (nextEnhanced) false else cur.fusionShowMediaPool,
            fusionShowInspector = !nextEnhanced,
            statusBannerMessage = if (nextEnhanced) "Enhanced Viewer Active (Alt+F)" else "Standard Dock Layout Restored"
        )
    }
}

/**
 * Toggles the inline `"retimeSpeed"` keyframe curve editor (`Shift+C`) on selected or playhead clips.
 * 選択中（または再生ヘッド下）のクリップのインライン速度カーブエディタ（`"retimeSpeed"`）を開閉します（`Shift+C`）。
 */
internal fun ResolveEditorialActions.toggleRetimeCurveImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val targetIds = state.selectedTimelineClipIds.intersect(tl.clips.map { it.id }.toSet()).ifEmpty {
        listOfNotNull(findTargetClipAtOrSelected(state, tl)?.id).toSet()
    }
    if (targetIds.isEmpty()) return
    val openingAny = tl.clips
        .filter { it.id in targetIds }
        .any { !it.showInlineCurves || it.activeInlineCurveParam != "retimeSpeed" }
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        if (openingAny) "Opened Retime Curve (Shift+C)" else "Closed Retime Curve"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { clip ->
                if (clip.id in targetIds) {
                    val nextShow = !clip.showInlineCurves || clip.activeInlineCurveParam != "retimeSpeed"
                    clip.copy(
                        showInlineCurves = nextShow,
                        activeInlineCurveParam = "retimeSpeed",
                        showRetimeControls = if (nextShow) true else clip.showRetimeControls
                    )
                } else clip
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Resets clip playback speed to forward `100%` and closes inline retime controls/curves on selected clips.
 * 選択クリップの再生速度を順方向 `100%` にリセットし、リタイムコントロールおよび速度カーブ表示を閉じます。
 */
internal fun ResolveEditorialActions.resetRetimeOnSelectedClipsImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val primaryIds = state.selectedTimelineClipIds.intersect(tl.clips.map { it.id }.toSet()).ifEmpty {
        listOfNotNull(findTargetClipAtOrSelected(state, tl)?.id).toSet()
    }
    if (primaryIds.isEmpty()) return
    val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride

    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Reset Retime to 100%") { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        var workingTl = curTl
        val processedIds = HashSet<String>()
        val orderedTargets = workingTl.clips
            .filter { it.id in primaryIds }
            .sortedByDescending { it.trackType == TrackType.VIDEO }
        for (clip in orderedTargets) {
            if (clip.id in processedIds) continue
            workingTl = TimelineEditEngine.retimeClip(
                timeline = workingTl,
                clipId = clip.id,
                newSpeedPercent = 100f,
                reverseSpeed = false,
                rippleTimeline = false,
                retimeLinked = effLinked
            )
            processedIds.add(clip.id)
            if (effLinked && clip.linkedClipId != null) {
                processedIds.add(clip.linkedClipId)
            }
        }
        val updatedTl = workingTl.copy(
            clips = workingTl.clips.map { c ->
                if (c.id in processedIds) {
                    c.copy(
                        showRetimeControls = false,
                        showInlineCurves = if (c.activeInlineCurveParam == "retimeSpeed" || c.activeInlineCurveParam.isBlank()) {
                            false
                        } else {
                            c.showInlineCurves
                        }
                    )
                } else c
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Sets timeline Mark In/Out to span the minimum start and maximum end of all selected clips (`Shift+A`),
 * falling back to [ResolveEditorialActions.markClipAtPlayhead] when no clips are selected.
 * 選択されている全クリップの最小開始フレームから最大終了フレームまでをタイムラインのIn/Out範囲に設定します（`Shift+A`）。
 */
internal fun ResolveEditorialActions.markSelectedClipsImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline
    val selectedClips = tl?.clips?.filter { it.id in state.selectedTimelineClipIds }.orEmpty()
    if (tl == null || selectedClips.isEmpty()) {
        markClipAtPlayhead(state, controller)
        return
    }
    val minStart = selectedClips.minOf { it.recordStartFrame }
    val maxEnd = selectedClips.maxOf { it.recordEndFrame }
    val onDeliver = state.currentPage == ResolvePage.DELIVER && maxEnd > minStart
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Marked Selected Clips ($minStart..$maxEnd)"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updated = curTl.copy(markInFrame = minStart, markOutFrame = maxEnd)
        proj.copy(
            timelines = proj.timelines.map { if (it.id == curTl.id) updated else it },
            deliverSettings = if (onDeliver) {
                proj.deliverSettings.copy(renderEntireTimeline = false)
            } else proj.deliverSettings
        )
    }
}

/**
 * Links unlinked Video + Audio timeline clips (matching by closest `recordStartFrame`, or pairing a sole
 * selected clip with a co-timed opposite-type clip) or unlinks already-linked selections (`Ctrl+Alt+L`).
 * 選択された映像・音声クリップ同士のリンク結合、または既にリンクされているクリップのリンク解除を切り替えます（`Ctrl+Alt+L`）。
 */
internal fun ResolveEditorialActions.toggleLinkSelectedTimelineClipsImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val selectedClips = tl.clips.filter { it.id in state.selectedTimelineClipIds }
    if (selectedClips.isEmpty()) {
        controller.updateUi { it.copy(statusBannerMessage = "Select Video and Audio timeline clips to link or unlink") }
        return
    }

    val selectedIds = selectedClips.map { it.id }.toSet()
    val anyAlreadyLinked = selectedClips.any { it.linkedClipId != null } ||
        tl.clips.any { it.id !in selectedIds && it.linkedClipId in selectedIds }

    if (anyAlreadyLinked) {
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Unlinked selected timeline clips") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = curTl.copy(
                clips = curTl.clips.map { c ->
                    if (c.id in selectedIds || c.linkedClipId in selectedIds) {
                        c.copy(linkedClipId = null)
                    } else c
                }
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
        return
    }

    val linkPairs = LinkedHashMap<String, String>()
    if (selectedClips.size >= 2) {
        val videos = selectedClips.filter { it.trackType == TrackType.VIDEO }.sortedBy { it.recordStartFrame }
        val audios = selectedClips.filter { it.trackType == TrackType.AUDIO }.sortedBy { it.recordStartFrame }.toMutableList()
        for (v in videos) {
            val match = audios.minByOrNull { abs(it.recordStartFrame - v.recordStartFrame) }
            if (match != null) {
                linkPairs[v.id] = match.id
                linkPairs[match.id] = v.id
                audios.remove(match)
            }
        }
        if (linkPairs.isEmpty()) {
            val c0 = selectedClips[0]
            val c1 = selectedClips[1]
            linkPairs[c0.id] = c1.id
            linkPairs[c1.id] = c0.id
        }
    } else {
        val sole = selectedClips.first()
        val candidate = tl.clips.firstOrNull { other ->
            other.id != sole.id &&
                other.linkedClipId == null &&
                other.trackType != sole.trackType &&
                other.trackType != TrackType.SUBTITLE &&
                other.recordStartFrame == sole.recordStartFrame
        }
        if (candidate != null) {
            linkPairs[sole.id] = candidate.id
            linkPairs[candidate.id] = sole.id
        }
    }

    if (linkPairs.isEmpty()) {
        controller.updateUi { it.copy(statusBannerMessage = "Select at least one Video and one Audio clip to Link Clips") }
        return
    }

    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Linked ${linkPairs.size} timeline clips") { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updated = curTl.copy(
            clips = curTl.clips.map { c ->
                val newPartner = linkPairs[c.id]
                if (newPartner != null) c.copy(linkedClipId = newPartner) else c
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
    }
}

/**
 * Converts the active timeline Mark In/Out span into a ranged Duration Marker and clears Mark In/Out.
 * 現在のタイムラインIn/Out範囲を期間付きデュレーションマーカー（Duration Marker）へ変換し、In/Out点をクリアします。
 */
internal fun ResolveEditorialActions.convertInOutToDurationMarkerImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val inF = tl.markInFrame
    val outF = tl.markOutFrame
    if (inF == null || outF == null || outF == inF) {
        controller.updateUi { it.copy(statusBannerMessage = "Set both Mark In and Mark Out on the timeline first") }
        return
    }
    val startF = minOf(inF, outF)
    val dur = abs(outF - inF).coerceAtLeast(2L)
    val marker = MarkerModel(
        frameId = startF,
        color = "Blue",
        name = "Duration Marker (${dur}f)",
        durationFrames = dur
    )
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Converted In/Out to ${dur}f Duration Marker"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updated = curTl.copy(
            markers = curTl.markers + marker,
            markInFrame = null,
            markOutFrame = null
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
    }
}

/**
 * Converts a timeline or clip Duration Marker under the playhead back into timeline Mark In and Mark Out points.
 * 再生ヘッド位置にあるタイムライン（またはクリップ）のデュレーションマーカーをタイムラインのMark In/Out範囲へ逆変換します。
 */
internal fun ResolveEditorialActions.convertDurationMarkerToInOutImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val ph = tl.playheadFrame
    val tlMarker = tl.markers.firstOrNull { m ->
        m.durationFrames > 1L && ph in m.frameId..(m.frameId + m.durationFrames)
    } ?: tl.markers.firstOrNull { it.durationFrames > 1L }

    if (tlMarker != null) {
        val inF = tlMarker.frameId
        val outF = tlMarker.frameId + tlMarker.durationFrames
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Converted Duration Marker to In/Out ($inF..$outF)"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = curTl.copy(
                markers = curTl.markers.filterNot { it.frameId == tlMarker.frameId && it.durationFrames == tlMarker.durationFrames },
                markInFrame = inF,
                markOutFrame = outF
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
        return
    }

    // Check clip duration markers at playhead as fallback
    val clipWithDurMarker = tl.clips.firstOrNull { c ->
        c.markers.any { m -> m.durationFrames > 1L }
    }
    val clipMkr = clipWithDurMarker?.markers?.firstOrNull { m ->
        val absStart = clipWithDurMarker.recordStartFrame + (m.frameId - clipWithDurMarker.sourceStartFrame)
        m.durationFrames > 1L && ph in absStart..(absStart + m.durationFrames)
    } ?: clipWithDurMarker?.markers?.firstOrNull { it.durationFrames > 1L }

    if (clipWithDurMarker != null && clipMkr != null) {
        val inF = (clipWithDurMarker.recordStartFrame + (clipMkr.frameId - clipWithDurMarker.sourceStartFrame)).coerceAtLeast(0L)
        val outF = inF + clipMkr.durationFrames
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Converted Clip Duration Marker to In/Out ($inF..$outF)"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = curTl.copy(
                clips = curTl.clips.map { c ->
                    if (c.id == clipWithDurMarker.id) {
                        c.copy(markers = c.markers.filterNot { it.frameId == clipMkr.frameId && it.durationFrames == clipMkr.durationFrames })
                    } else c
                },
                markInFrame = inF,
                markOutFrame = outF
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    } else {
        controller.updateUi { it.copy(statusBannerMessage = "No Duration Marker found at playhead") }
    }
}

/**
 * Inserts an `"Adjustment Clip"` at the playhead on the lowest unoccupied video track above any active
 * clips in that span (creating a new video track automatically if needed).
 * 再生ヘッド位置で既存クリップと重ならない上位ビデオトラック（必要に応じて新規作成）に調整クリップ（Adjustment Clip）を挿入します。
 */
internal fun ResolveEditorialActions.insertAdjustmentClipAtPlayheadImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val baseTl = controller.ensureActiveTimelineForEdit()
    val fps = state.activeProject.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val genSec = state.userPreferences.standardGeneratorDurationSec.coerceIn(1f, 120f)
    val durFrames = (genSec * fps).roundToLong().coerceAtLeast(24L)
    val newClipId = "adj_${UUID.randomUUID().toString().take(8)}"

    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Inserted Adjustment Clip at Playhead"
    ) { proj ->
        val curTl = proj.activeTimeline ?: baseTl
        val ph = curTl.playheadFrame
        val endFrame = ph + durFrames
        val vTracks = curTl.tracks.filter { it.type == TrackType.VIDEO }.sortedBy { it.index }
        val maxOccupiedTrackAtPh = curTl.clips
            .filter { it.trackType == TrackType.VIDEO && it.recordStartFrame < endFrame && it.recordEndFrame > ph }
            .maxOfOrNull { it.trackIndex } ?: 0
        val preferredTrack = maxOf(state.patchedVideoTrackIndex.coerceAtLeast(1), maxOccupiedTrackAtPh + 1)

        val freeExistingTrack = vTracks.firstOrNull { tr ->
            tr.index >= preferredTrack && curTl.clips.none { c ->
                c.trackType == TrackType.VIDEO &&
                    c.trackIndex == tr.index &&
                    c.recordStartFrame < endFrame &&
                    c.recordEndFrame > ph
            }
        }?.index

        val targetTrackIdx = freeExistingTrack ?: ((vTracks.maxOfOrNull { it.index } ?: 0) + 1)
        val updatedTracks = if (vTracks.any { it.index == targetTrackIdx }) {
            curTl.tracks
        } else {
            curTl.tracks + TimelineTrack(
                id = "v$targetTrackIdx",
                type = TrackType.VIDEO,
                index = targetTrackIdx,
                name = "Video $targetTrackIdx"
            )
        }

        val adjClip = TimelineClip(
            id = newClipId,
            mediaPoolItemId = null,
            name = "Adjustment Clip",
            trackType = TrackType.VIDEO,
            trackIndex = targetTrackIdx,
            recordStartFrame = ph,
            durationFrames = durFrames,
            sourceStartFrame = 0L,
            sourceMaxFrames = durFrames * 4L,
            clipColor = "Purple",
            generatorType = "Adjustment Clip"
        )
        val updatedTl = curTl.copy(
            tracks = updatedTracks,
            clips = curTl.clips + adjClip
        )
        val exists = proj.timelines.any { it.id == updatedTl.id }
        proj.copy(
            timelines = if (exists) proj.timelines.map { if (it.id == updatedTl.id) updatedTl else it } else proj.timelines + updatedTl,
            activeTimelineId = updatedTl.id
        )
    }
    controller.updateUi { it.copy(selectedTimelineClipIds = setOf(newClipId)) }
}

/**
 * Samples the cached waveform envelope of the target clip, locates silence/dip valleys respecting a
 * minimum 0.35s spacing, and blade-splits the clip (and linked partner) in descending frame order.
 * 対象クリップの音声波形エンベロープから無音・音量低下の谷を検出し、最小間隔（0.35秒）を保ちつつ降順フレームで自動分割します。
 */
internal fun ResolveEditorialActions.detectAudioCutsOnTimelineImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val proj = state.activeProject
    val tl = proj.activeTimeline ?: return
    val fps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val ph = tl.playheadFrame

    val primaryAudioClip = tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.AUDIO }
        ?: tl.clips.firstOrNull { it.trackType == TrackType.AUDIO && it.enabled && ph in it.recordStartFrame until it.recordEndFrame }
        ?: tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
        ?: tl.clips.firstOrNull { it.trackType == TrackType.VIDEO && it.enabled && ph in it.recordStartFrame until it.recordEndFrame }
        ?: tl.clips.firstOrNull { it.trackType == TrackType.AUDIO }

    if (primaryAudioClip == null || primaryAudioClip.durationFrames < 12L) {
        controller.updateUi { it.copy(statusBannerMessage = "No eligible clip found on timeline for Detect Audio Cuts") }
        return
    }

    val mediaItem = primaryAudioClip.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
    val envelope = AudioWaveformCache.getCachedEnvelope(mediaItem)
    val sampleCount = primaryAudioClip.durationFrames.coerceIn(16L, 96L).toInt()
    val amplitudes = FloatArray(sampleCount) { i ->
        AudioWaveformCache.sampleClipBarHeight(
            envelope = envelope,
            clip = primaryAudioClip,
            mediaItem = mediaItem,
            barIndex = i,
            totalBars = sampleCount
        )
    }
    val minAmp = amplitudes.minOrNull() ?: 0f
    val maxAmp = amplitudes.maxOrNull() ?: 1f
    val silenceCeiling = minAmp + (maxAmp - minAmp) * 0.28f
    val minSpacingFrames = maxOf(6L, (fps * 0.35).roundToLong())

    val detectedTimelineFrames = mutableListOf<Long>()
    for (i in 2 until (sampleCount - 2)) {
        val cur = amplitudes[i]
        val isLocalValley = cur <= amplitudes[i - 1] && cur <= amplitudes[i + 1] && cur <= silenceCeiling
        if (isLocalValley && (maxAmp - minAmp) > 0.05f) {
            val offsetF = ((i.toDouble() / sampleCount.toDouble()) * primaryAudioClip.durationFrames.toDouble()).roundToLong()
            val cutF = primaryAudioClip.recordStartFrame + offsetF
            if (cutF > primaryAudioClip.recordStartFrame + 3L &&
                cutF < primaryAudioClip.recordEndFrame - 3L &&
                detectedTimelineFrames.none { abs(it - cutF) < minSpacingFrames }
            ) {
                detectedTimelineFrames.add(cutF)
            }
        }
    }

    if (detectedTimelineFrames.isEmpty()) {
        val d = primaryAudioClip.durationFrames
        listOf(d / 3L, (d * 2L) / 3L).forEach { rel ->
            val cf = primaryAudioClip.recordStartFrame + rel
            if (cf in (primaryAudioClip.recordStartFrame + 2L) until (primaryAudioClip.recordEndFrame - 2L)) {
                detectedTimelineFrames.add(cf)
            }
        }
    }

    val baseTargetSet = buildSet {
        add(primaryAudioClip.id)
        primaryAudioClip.linkedClipId?.let { add(it) }
        addAll(state.selectedTimelineClipIds)
    }
    val sortedDescCuts = detectedTimelineFrames.distinct().sortedDescending()
    if (sortedDescCuts.isEmpty()) return

    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Detected ${sortedDescCuts.size} Audio Cut(s) on '${primaryAudioClip.name}'"
    ) { p ->
        val curTl = p.activeTimeline ?: return@mutateProject p
        var workingTl = curTl
        for (cutFrame in sortedDescCuts) {
            val clipsCoveringCut = workingTl.clips.filter { c ->
                (c.id in baseTargetSet || c.linkedClipId in baseTargetSet ||
                    (c.recordStartFrame == primaryAudioClip.recordStartFrame && c.trackType in setOf(TrackType.AUDIO, TrackType.VIDEO))) &&
                    cutFrame in (c.recordStartFrame + 1L) until c.recordEndFrame
            }.map { it.id }.toSet()
            if (clipsCoveringCut.isNotEmpty()) {
                workingTl = TimelineEditEngine.bladeSplitAtFrame(
                    workingTl,
                    cutFrame,
                    clipsCoveringCut,
                    expandLinked = state.editLinkedSelection
                )
            }
        }
        p.copy(timelines = p.timelines.map { if (it.id == curTl.id) workingTl else it })
    }
}

/**
 * Automatically synchronizes camera video items with external audio items in the Media Pool using either
 * SMPTE start timecode (`byWaveform = false`) or PCM waveform cross-correlation (`byWaveform = true`),
 * optionally appending original camera scratch tracks (`appendTracks = true`).
 * メディアプール内の映像素材と外部音声素材を、開始タイムコード照合またはPCM波形相互相関によって自動同期し、同期オフセットとチャンネル構成を更新します。
 */
internal fun ResolveEditorialActions.autoSyncSelectedMediaAudioImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    byWaveform: Boolean,
    appendTracks: Boolean = false,
    context: Context? = null
) {
    val proj = state.activeProject
    val selectedPoolItems = proj.mediaPool.filter { it.id in state.selectedMediaPoolItemIds }
    val candidatePool = if (selectedPoolItems.size >= 2) {
        selectedPoolItems
    } else {
        val binItems = proj.mediaPool.filter { it.binId == state.selectedBinId }
        if (binItems.size >= 2) binItems else proj.mediaPool
    }

    val videoClips = candidatePool.filter { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY }
    val audioClips = candidatePool.filter { it.type == MediaItemType.AUDIO }
        .ifEmpty { candidatePool.filter { it.audioChannels > 0 && it.id != videoClips.firstOrNull()?.id } }

    val targetVideo = videoClips.firstOrNull()
    val fallbackAudio = audioClips.firstOrNull { it.id != targetVideo?.id }
    if (targetVideo == null || fallbackAudio == null) {
        controller.updateUi {
            it.copy(statusBannerMessage = "Select at least one Video clip and one Audio clip in Media Pool to Auto Sync Audio")
        }
        return
    }

    val effCtx = context ?: ResolveApplication.instance
    if (byWaveform) {
        RealMediaDecoder.registerMediaPoolItems(proj.mediaPool)
    }

    data class SyncedVideoSpec(
        val audioItem: MediaPoolItem,
        val offsetFrames: Long
    )

    val syncedByVideoId = LinkedHashMap<String, SyncedVideoSpec>(videoClips.size)
    for (vClip in videoClips) {
        val clipFps = vClip.fps.takeIf { it.isFinite() && it > 0.0 }
            ?: proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 }
            ?: 24.0
        val vTcFrames = TimecodeUtils.parseTimecodeToFrames(vClip.startTc, clipFps)
        val vEndTc = vTcFrames + vClip.durationFrames.coerceAtLeast(1L)

        val otherAudios = audioClips.filter { it.id != vClip.id }
        val matchedAudio = if (!byWaveform && otherAudios.size > 1) {
            otherAudios.maxByOrNull { aClip ->
                val aTc = TimecodeUtils.parseTimecodeToFrames(aClip.startTc, clipFps)
                val aEnd = aTc + aClip.durationFrames.coerceAtLeast(1L)
                (minOf(vEndTc, aEnd) - maxOf(vTcFrames, aTc))
            } ?: fallbackAudio
        } else {
            otherAudios.firstOrNull() ?: fallbackAudio
        }

        val computedOffsetFrames: Long = if (!byWaveform) {
            val aTcFrames = TimecodeUtils.parseTimecodeToFrames(matchedAudio.startTc, clipFps)
            // Positive offset means external audio started BEFORE camera video (`wav[frame + offset]` aligns with `video[frame]`)!
            (vTcFrames - aTcFrames).coerceIn(-vClip.durationFrames, matchedAudio.durationFrames)
        } else {
            RealMediaDecoder.computeWaveformSyncOffsetFrames(
                context = effCtx,
                videoItem = vClip,
                audioItem = matchedAudio,
                fps = clipFps,
                mediaPool = proj.mediaPool
            )
        }
        syncedByVideoId[vClip.id] = SyncedVideoSpec(audioItem = matchedAudio, offsetFrames = computedOffsetFrames)
    }

    val firstSpec = syncedByVideoId.values.first()
    val methodLabel = buildString {
        append(if (byWaveform) "Waveform" else "Timecode")
        if (appendTracks) append(" (Appended Tracks)")
    }

    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Synced Audio ($methodLabel) -> '${firstSpec.audioItem.name}' (offset ${firstSpec.offsetFrames}f)"
    ) { p ->
        p.copy(
            mediaPool = p.mediaPool.map { item ->
                val spec = syncedByVideoId[item.id] ?: return@map item
                val refAudio = spec.audioItem
                val nextCh = if (appendTracks) {
                    (item.audioChannels.coerceAtLeast(2) + refAudio.audioChannels.coerceAtLeast(2)).coerceIn(2, 36)
                } else {
                    refAudio.audioChannels.coerceAtLeast(2)
                }
                item.copy(
                    type = if (item.type == MediaItemType.VIDEO_ONLY) MediaItemType.VIDEO else item.type,
                    audioCodec = item.audioCodec.takeIf { it != "None" && it.isNotBlank() } ?: refAudio.audioCodec.ifBlank { "PCM" },
                    audioChannels = nextCh,
                    syncedAudioMediaId = refAudio.id,
                    syncedAudioOffsetFrames = spec.offsetFrames,
                    syncedAudioAppendTracks = appendTracks
                )
            }
        )
    }
}
