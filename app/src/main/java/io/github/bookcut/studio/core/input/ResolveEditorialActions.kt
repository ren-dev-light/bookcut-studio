package io.github.bookcut.studio.core.input

import android.content.Context
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TrimOperation
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Core timeline editorial, trim, clipboard, compound-clip, nested-timeline breadcrumb, and audio-track
 * command facade (`object ResolveEditorialActions`) for BookCut Studio.
 *
 * ### Architectural Role & Zero-Breakage Modular Split (English)
 * - Serves as the shared, non-stub action layer invoked identically by hardware shortcuts
 *   ([resolveHardwareShortcuts]), semantic command IDs ([dispatchCommandId]), and top-level/context
 *   menus (`ResolveGlobalChrome`).
 * - Directly implements frame-rate & fit-zoom helpers, Audio track Solo/Mute, link-aware timeline
 *   Copy/Cut/Paste (both ripple-bisecting Paste Insert and link-preserving Overwrite Paste),
 *   edit-point selection & Roll/Ripple cycling (`V`/`U`/`E`), Nudge/Slip (`,`/`.`), playhead trims &
 *   fades, Compound/VFX Clip creation & decomposition, nested timeline breadcrumb navigation,
 *   through-edit joining, smart transitions, track cleanup, retime controls, and freeze frames.
 * - Exposes 1-line public member forwarders (preserving exact signatures and default parameters) to
 *   sibling `internal fun ResolveEditorialActions.*Impl` modules:
 *   - `ResolveSourceMulticamAndMarkersActions.kt` (Source Tape, Match Frame, Multicam, Markers, Navigation)
 *   - `ResolveTimelineSyncAndClipsActions.kt` (Page-aware Delete, Bins, Viewer modes, Link, Auto-Sync Audio)
 *   - `ResolveColorPhotoAndFusionActions.kt` (Color node graph, Photo culling/grades, VFX flow & Saver export)
 *
 * ### アーキテクチャ上の役割とモジュール分割設計（日本語）
 * - **BookCut Studio** において、ハードウェアショートカット（[resolveHardwareShortcuts]）、コマンドIDルーター
 *   （[dispatchCommandId]）、および上部グローバルメニュー／コンテキストメニューから共通呼び出しされる
 *   編集アクション・ファサード（`object ResolveEditorialActions`）です。
 * - 本ファイルでは実効FPS解決・全体表示ズーム、オーディオトラックのSolo/Mute、リンク選択を維持した
 *   コピー／カット／ペースト（速度カーブ積分を伴うリップル挿入分割およびリンク保持型上書き）、編集点選択と
 *   Roll/Ripple切替（`V`/`U`/`E`）、ナッジ／スリップ（`,`/`.`）、再生ヘッド基準トリム＆フェード、複合クリップ・
 *   VFXクリップの生成／分解、ネストされたタイムラインのパンくず階層移動、スルー編集結合、標準トランジション、
 *   不要クリップ平坦化・空トラック削除、リタイム表示、フリーズフレーム挿入を直接実装しています。
 * - 既存のUI画面やテストからの `import io.github.bookcut.studio.core.input.ResolveEditorialActions` を一切壊さないよう、
 *   兄弟ファイルへ分離されたソース／マルチカム／マーカー系、削除／同期／クリップ管理系、およびカラー／Photo／VFX系の
 *   全公開メソッドに対して、デフォルト引数を含む完全同一シグネチャの1行フォワーダーを保持しています。
 */

/**
 * Shared non-stub editorial, mark, clip, color, and transport actions invoked by both
 * hardware keyboard shortcuts and the top-level menus in `ResolveGlobalChrome`.
 *
 * ハードウェアショートカットおよび上部グローバルメニューの双方から呼び出される共通編集アクション群です。
 */
object ResolveEditorialActions {

    /**
     * Resolves the effective frame rate (FPS) for the currently focused viewer (Source media FPS when
     * Source Viewer is focused, custom timeline FPS if enabled, or project timeline frame rate).
     * 現在のフォーカス対象（ソースビューア選択時は素材FPS、カスタム設定時はタイムラインFPS、それ以外はプロジェクトFPS）から実効フレームレートを算出します。
     */
    fun activeEffectiveFps(state: ResolveWorkspaceState): Double {
        val proj = state.activeProject
        val tl = proj.activeTimeline
        val raw = when {
            state.isSourceViewerFocused -> {
                val srcId = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull()
                proj.mediaPool.firstOrNull { it.id == srcId }?.fps ?: proj.settings.timelineFrameRate
            }
            tl?.useCustomSettings == true -> tl.customFps
            else -> proj.settings.timelineFrameRate
        }
        return raw.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    }

    /**
     * Steps transport forward or backward by exactly one second (`round(effectiveFps)` frames).
     * 実効フレームレートに基づき、再生ヘッドを正確に1秒分（前後）ステップ移動します。
     */
    fun stepOneSecond(state: ResolveWorkspaceState, controller: ResolveController, forward: Boolean) {
        val oneSecFrames = activeEffectiveFps(state).roundToLong().coerceAtLeast(1L)
        controller.stepFrames(if (forward) oneSecFrames else -oneSecFrames)
    }

    /**
     * Handles `Shift+Z` Zoom-to-Fit: toggles timeline fit zoom (`0.45f`) while remembering and restoring
     * the user's previous zoom level on Cut/Edit/Audio pages, or resets viewer pan/zoom to Fit elsewhere.
     * `Shift+Z`（全体表示ズーム）を処理します。Cut/Edit/Audioページでは直前のズーム倍率を記憶・復元しつつ全体表示を切り替え、他ページではビューアのパン／ズームをリセットします。
     */
    fun handleShiftZFitZoom(state: ResolveWorkspaceState, controller: ResolveController) {
        when (state.currentPage) {
            ResolvePage.FAIRLIGHT -> {
                controller.updateUi { cur ->
                    val fitZoom = 0.45f
                    val curZ = cur.fairlightTimelineZoom.takeIf { it.isFinite() } ?: 1.0f
                    val nextZ = if (abs(curZ - fitZoom) <= 0.03f) 1.0f else fitZoom
                    cur.copy(fairlightTimelineZoom = nextZ)
                }
            }
            ResolvePage.EDIT, ResolvePage.CUT -> {
                controller.updateUi { cur ->
                    val fitZoom = 0.45f
                    val curZ = cur.editTimelineZoom.takeIf { it.isFinite() } ?: 1.0f
                    if (abs(curZ - fitZoom) <= 0.03f) {
                        val restored = (cur.previousEditTimelineZoom ?: 1.0f).coerceIn(0.2f, 8.0f)
                        cur.copy(editTimelineZoom = restored, previousEditTimelineZoom = null)
                    } else {
                        cur.copy(
                            previousEditTimelineZoom = curZ,
                            editTimelineZoom = fitZoom
                        )
                    }
                }
            }
            else -> {
                controller.updateUi { cur ->
                    cur.copy(
                        photoViewerZoom = 1f,
                        photoViewerPanX = 0f,
                        photoViewerPanY = 0f,
                        viewerZoomPreset = "Fit",
                        viewerZoomResetSignal = cur.viewerZoomResetSignal + 1L
                    )
                }
            }
        }
    }

    /**
     * Toggles Solo state on the targeted Audio track (`Alt+S` on Audio page).
     * 対象オーディオトラックのソロ（Solo）状態を切り替えます。
     */
    fun toggleFairlightTrackSolo(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val targetIdx = resolveTargetFairlightAudioTrackIndex(state, tl) ?: return
        val trk = tl.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetIdx } ?: return
        val nextSolo = !trk.isSolo
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "${if (nextSolo) "Soloed" else "Unsoloed"} ${trk.name}"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updatedTl = curTl.copy(
                tracks = curTl.tracks.map {
                    if (it.type == TrackType.AUDIO && it.index == targetIdx) it.copy(isSolo = nextSolo) else it
                }
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
        }
    }

    /**
     * Toggles Mute state on the targeted Audio track (`Alt+M` on Audio page).
     * 対象オーディオトラックのミュート（Mute）状態を切り替えます。
     */
    fun toggleFairlightTrackMute(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val targetIdx = resolveTargetFairlightAudioTrackIndex(state, tl) ?: return
        val trk = tl.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == targetIdx } ?: return
        val nextMuted = !trk.isMuted
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "${if (nextMuted) "Muted" else "Unmuted"} ${trk.name}"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updatedTl = curTl.copy(
                tracks = curTl.tracks.map {
                    if (it.type == TrackType.AUDIO && it.index == targetIdx) it.copy(isMuted = nextMuted) else it
                }
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
        }
    }

    /**
     * Copies selected timeline clips (expanding linked V/A pairs when Linked Selection is active, or falling
     * back to clips under the playhead) into [ResolveWorkspaceState.clipboardTimelineClips].
     * 選択中のタイムラインクリップ（リンク選択有効時はペア展開、未選択時は再生ヘッド下のクリップ）をクリップボードへコピーします。
     */
    fun copySelectedClips(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        val expandedSelIds = TimelineEditEngine.expandWithLinkedIfEnabled(
            timeline = tl,
            clipIds = state.selectedTimelineClipIds,
            expandLinked = effLinked
        )
        val selected = tl.clips.filter { it.id in expandedSelIds }
            .ifEmpty {
                val atPhIds = tl.clips
                    .filter { tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                    .map { it.id }
                    .toSet()
                val expandedAtPh = TimelineEditEngine.expandWithLinkedIfEnabled(tl, atPhIds, effLinked)
                tl.clips.filter { it.id in expandedAtPh }
            }
        if (selected.isEmpty()) return
        controller.updateUi {
            it.copy(
                clipboardTimelineClips = selected,
                statusBannerMessage = "Copied ${selected.size} clip(s) to clipboard"
            )
        }
    }

    /**
     * Cuts selected timeline clips to the clipboard, performing either a Lift (`Ctrl+X`) or Ripple Cut (`Ctrl+Shift+X`).
     * 選択中のタイムラインクリップをクリップボードへ切り取り、通常カット（Lift）またはリップルカットを実行します。
     */
    fun cutSelectedClips(state: ResolveWorkspaceState, controller: ResolveController, ripple: Boolean) {
        val tl = state.activeProject.activeTimeline ?: return
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        val expandedIds = TimelineEditEngine.expandWithLinkedIfEnabled(
            timeline = tl,
            clipIds = state.selectedTimelineClipIds,
            expandLinked = effLinked
        )
        val selected = tl.clips.filter { it.id in expandedIds }
        if (selected.isEmpty()) return
        val selectedIds = selected.map { it.id }.toSet()
        controller.updateUi { it.copy(clipboardTimelineClips = selected) }
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            if (ripple) "Ripple Cut ${selected.size} clip(s)" else "Cut ${selected.size} clip(s)"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.deleteSelectedClips(
                timeline = curTl,
                clipIds = selectedIds,
                rippleDelete = ripple,
                isCutPagePrimaryTrack = !ripple && state.currentPage == ResolvePage.CUT && state.cutRippleOn,
                expandLinked = effLinked
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
        controller.updateUi { it.copy(selectedTimelineClipIds = emptySet(), unlinkedSelectionOverride = false) }
    }

    /**
     * Pastes clipboard clips at the playhead (`Ctrl+V` Overwrite or `Ctrl+Shift+V` Paste Insert).
     * - **Paste Insert (`insertRipple = true`)**: Bisects unlocked/sync-locked clips straddling the playhead
     *   (integrating variable speed curves and reverse-speed source offsets) and ripples downstream clips right.
     * - **Overwrite (`insertRipple = false`)**: Clears overlapped spans on unlocked target tracks via
     *   [TimelineEditEngine.clearRangesPreservingLinks] without orphaning surviving linked clips.
     *
     * 再生ヘッド位置にクリップボード内のクリップを貼り付けます（上書きペーストまたはリップル挿入ペースト）。
     * リップル挿入時は再生ヘッドを跨ぐクリップを速度カーブ積分込みで正確に分割して後続を右へシフトし、上書き時はリンク関係を保ったまま重なり区間を消去します。
     */
    fun pasteClipsAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController, insertRipple: Boolean) {
        val clipboard = state.clipboardTimelineClips
        if (clipboard.isEmpty()) return
        val minOrigStart = clipboard.minOf { it.recordStartFrame }
        val maxOrigEnd = clipboard.maxOf { it.recordEndFrame }
        val pasteSpan = (maxOrigEnd - minOrigStart).coerceAtLeast(1L)
        val idRemap = clipboard.associate { it.id to "paste_${UUID.randomUUID().toString().take(8)}" }

        var newIds: Set<String> = emptySet()
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            if (insertRipple) "Paste Insert ${clipboard.size} clip(s)" else "Pasted ${clipboard.size} clip(s)"
        ) { proj ->
            var workingTl = proj.activeTimeline ?: return@mutateProject proj
            for (orig in clipboard) {
                workingTl = TimelineEditEngine.ensureTrackExists(workingTl, orig.trackType, orig.trackIndex.coerceAtLeast(1))
            }
            val insertAt = workingTl.playheadFrame.coerceAtLeast(0L)
            val trackMap = workingTl.tracks.associateBy { it.type to it.index }

            val unlockedClipboard = clipboard.filter { orig ->
                trackMap[orig.trackType to orig.trackIndex.coerceAtLeast(1)]?.isLocked != true
            }
            if (unlockedClipboard.isEmpty()) return@mutateProject proj
            val placedOrigIds = unlockedClipboard.map { it.id }.toSet()

            val pastedClips = unlockedClipboard.map { orig ->
                val newId = idRemap.getValue(orig.id)
                val newLinked = orig.linkedClipId?.takeIf { it in placedOrigIds }?.let { idRemap[it] }
                orig.copy(
                    id = newId,
                    trackIndex = orig.trackIndex.coerceAtLeast(1),
                    linkedClipId = newLinked,
                    recordStartFrame = insertAt + (orig.recordStartFrame - minOrigStart)
                )
            }
            newIds = pastedClips.map { it.id }.toSet()

            val existingAdjusted = if (insertRipple) {
                val affectedTracks = pastedClips.map { it.trackType to it.trackIndex }.toSet()
                val bisectedIds = workingTl.clips.filter { c ->
                    val trk = trackMap[c.trackType to c.trackIndex]
                    trk != null &&
                        !trk.isLocked &&
                        !c.positionLocked &&
                        ((c.trackType to c.trackIndex) in affectedTracks || trk.isSyncLocked) &&
                        c.recordStartFrame < insertAt &&
                        c.recordEndFrame > insertAt
                }.map { it.id }.toSet()
                val rightIdByOriginalId = bisectedIds.associateWith {
                    "split_${UUID.randomUUID().toString().take(8)}"
                }

                val out = ArrayList<TimelineClip>(workingTl.clips.size + bisectedIds.size)
                for (c in workingTl.clips) {
                    val trk = trackMap[c.trackType to c.trackIndex]
                    if (trk == null || trk.isLocked || c.positionLocked ||
                        ((c.trackType to c.trackIndex) !in affectedTracks && !trk.isSyncLocked)
                    ) {
                        out.add(c)
                        continue
                    }
                    when {
                        c.recordEndFrame <= insertAt -> out.add(c)
                        c.recordStartFrame >= insertAt -> out.add(c.copy(recordStartFrame = c.recordStartFrame + pasteSpan))
                        else -> {
                            val leftDur = insertAt - c.recordStartFrame
                            val rightDur = c.recordEndFrame - insertAt
                            val rawSpeed = c.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
                            val isFreeze = rawSpeed <= 0.001f
                            val totalSrcSpan = if (isFreeze) 0L else c.integrateSpeedOffsetFrames(c.durationFrames.toDouble()).roundToLong().coerceAtLeast(0L)
                            val leftSrcSpan = if (isFreeze) 0L else c.integrateSpeedOffsetFrames(leftDur.toDouble()).roundToLong().coerceAtLeast(0L)
                            val rightSrcSpan = (totalSrcSpan - leftSrcSpan).coerceAtLeast(0L)
                            val (leftSrc, rightSrc) = when {
                                isFreeze -> c.sourceStartFrame to c.sourceStartFrame
                                c.properties.reverseSpeed -> (c.sourceStartFrame + rightSrcSpan) to c.sourceStartFrame
                                else -> c.sourceStartFrame to (c.sourceStartFrame + leftSrcSpan)
                            }
                            val rightId = rightIdByOriginalId.getValue(c.id)
                            val rightLinked = c.linkedClipId?.let { rightIdByOriginalId[it] }
                            out.add(
                                c.copy(
                                    durationFrames = leftDur,
                                    sourceStartFrame = leftSrc,
                                    endTransition = null
                                )
                            )
                            out.add(
                                c.copy(
                                    id = rightId,
                                    recordStartFrame = insertAt + pasteSpan,
                                    durationFrames = rightDur,
                                    sourceStartFrame = rightSrc,
                                    startTransition = null,
                                    linkedClipId = rightLinked
                                )
                            )
                        }
                    }
                }
                out
            } else {
                // Overwrite mode: clear overlapped ranges on unlocked destination tracks while preserving paired linkedClipIds!
                val clearRanges = pastedClips.map { pc ->
                    Triple(pc.trackType, pc.trackIndex, pc.recordStartFrame to pc.recordEndFrame)
                }
                TimelineEditEngine.clearRangesPreservingLinks(workingTl.clips, clearRanges)
            }

            val updatedTl = workingTl.copy(
                clips = existingAdjusted + pastedClips,
                playheadFrame = insertAt + pasteSpan
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == workingTl.id) updatedTl else it })
        }
        if (newIds.isNotEmpty()) {
            controller.updateUi { it.copy(selectedTimelineClipIds = newIds) }
        }
    }

    /**
     * Selects all clips on the active timeline and clears any active edit-point selection (`Ctrl+A`).
     * アクティブなタイムライン上の全クリップを選択し、編集点選択を解除します。
     */
    fun selectAllTimelineClips(state: ResolveWorkspaceState, controller: ResolveController) {
        val allIds = state.activeProject.activeTimeline?.clips?.map { it.id }?.toSet().orEmpty()
        controller.updateUi { it.copy(selectedTimelineClipIds = allIds, selectedEditPoint = null) }
    }

    /**
     * Clears timeline clip and edit-point selections (`Ctrl+Shift+A`).
     * タイムライン上のクリップ選択および編集点選択をすべて解除します。
     */
    fun deselectAllTimelineClips(controller: ResolveController) {
        controller.updateUi { it.copy(selectedTimelineClipIds = emptySet(), selectedEditPoint = null) }
    }

    /**
     * Selects the nearest cut/edit point relative to the playhead on the patched track (`V`) and snaps the playhead to it.
     * パッチ対象トラックを優先して再生ヘッドに最も近い編集点を選択し（`V`）、再生ヘッドをそのカット点へ移動します。
     */
    fun selectNearestEditPoint(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val nearest = TimelineEditEngine.findNearestSelectableEditPoint(
            timeline = tl,
            fromFrame = tl.playheadFrame,
            patchedVideoTrackIndex = state.patchedVideoTrackIndex
        ) ?: return
        controller.seekTimelineFrame(nearest.cutFrame)
        controller.updateUi {
            it.copy(
                selectedTimelineClipIds = emptySet(),
                unlinkedSelectionOverride = false,
                selectedEditPoint = nearest,
                statusBannerMessage = "Selected edit point ${nearest.side.bracketGlyph} at frame ${nearest.cutFrame}"
            )
        }
    }

    /**
     * Cycles the active edit-point trim side (`ROLL` <-> `OUTGOING` <-> `INCOMING`) via `U`, keeping Cut page
     * ripple state synchronized with the bracket selection.
     * 選択中の編集点タイプ（ロール／アウト側／イン側）を `U` キーで順送り切り替えし、Cutページのリップル状態とも同期させます。
     */
    fun toggleRollRippleMode(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline
        val existingEp = state.selectedEditPoint
            ?: tl?.let {
                TimelineEditEngine.findNearestSelectableEditPoint(
                    timeline = it,
                    fromFrame = it.playheadFrame,
                    patchedVideoTrackIndex = state.patchedVideoTrackIndex
                )
            }
        if (existingEp != null) {
            val nextSide = existingEp.side.nextCycle(
                hasOutgoing = existingEp.outgoingClipId != null,
                hasIncoming = existingEp.incomingClipId != null
            )
            val updatedEp = existingEp.copy(
                side = nextSide,
                unlinkedOverride = existingEp.unlinkedOverride
            )
            controller.updateUi { cur ->
                cur.copy(
                    selectedTimelineClipIds = emptySet(),
                    selectedEditPoint = updatedEp,
                    cutRippleOn = if (cur.currentPage == ResolvePage.CUT) {
                        nextSide != EditPointSide.ROLL
                    } else {
                        cur.cutRippleOn
                    },
                    statusBannerMessage = "Edit Point Type: ${nextSide.label} ${nextSide.bracketGlyph} (U)"
                )
            }
        } else if (state.currentPage == ResolvePage.CUT) {
            controller.updateUi { cur ->
                val nextRipple = !cur.cutRippleOn
                cur.copy(
                    editToolMode = EditToolMode.TRIM,
                    cutRippleOn = nextRipple,
                    statusBannerMessage = if (nextRipple) "Trim Point: Ripple Mode (U)" else "Trim Point: Roll Mode (U)"
                )
            }
        } else {
            controller.updateUi { cur ->
                cur.copy(statusBannerMessage = "No selectable edit point on timeline")
            }
        }
    }

    /**
     * Extends or trims the selected edit point (or nearest clip head/tail) directly to the current playhead frame (`E`),
     * honoring Selection (Resize/Roll) vs. Trim (Ripple) tool modes and linked selection overrides.
     * 選択中の編集点（または最近傍クリップの開始／終了端）を現在の再生ヘッド位置まで延長・トリムします（`E`）。ツールモードに応じたロール／リップル動作とリンク選択を維持します。
     */
    fun extendEditToPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val playhead = tl.playheadFrame
        val isRippleTool = state.editToolMode == EditToolMode.TRIM ||
            state.editToolMode == EditToolMode.DYNAMIC_TRIM ||
            (state.currentPage == ResolvePage.CUT && state.cutRippleOn)
        val effectiveToolMode = if (isRippleTool) EditToolMode.TRIM else EditToolMode.SELECTION
        val selectedEp = state.selectedEditPoint
        if (selectedEp != null) {
            if (playhead == selectedEp.cutFrame) return
            val effTrimLinked = state.editLinkedSelection && !selectedEp.unlinkedOverride
            var nextEp: SelectedEditPoint = selectedEp
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Extended edit point to playhead") { proj ->
                val curTl = proj.activeTimeline ?: return@mutateProject proj
                val (updatedTl, updatedPoint) = TimelineEditEngine.extendSelectedEditPointToPlayhead(
                    timeline = curTl,
                    editPoint = selectedEp,
                    playheadFrame = playhead,
                    toolMode = effectiveToolMode,
                    trimLinked = effTrimLinked
                )
                nextEp = updatedPoint.copy(unlinkedOverride = selectedEp.unlinkedOverride)
                proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
            }
            controller.updateUi { it.copy(selectedEditPoint = nextEp) }
            return
        }

        val target = tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
            ?: tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds }
            ?: tl.clips.minByOrNull { minOf(abs(it.recordEndFrame - playhead), abs(it.recordStartFrame - playhead)) }
            ?: return

        val distStart = abs(playhead - target.recordStartFrame)
        val distEnd = abs(playhead - target.recordEndFrame)
        val op = if (distStart < distEnd && playhead < target.recordEndFrame) {
            if (isRippleTool) TrimOperation.RIPPLE_START else TrimOperation.RESIZE_START
        } else {
            if (isRippleTool) TrimOperation.RIPPLE_END else TrimOperation.RESIZE_END
        }
        val delta = if (op == TrimOperation.RESIZE_START || op == TrimOperation.RIPPLE_START) {
            playhead - target.recordStartFrame
        } else {
            playhead - target.recordEndFrame
        }
        if (delta == 0L) return
        val effClipTrimLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride

        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Extended edit to playhead") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.trimClip(
                timeline = curTl,
                clipId = target.id,
                operation = op,
                deltaFrames = delta,
                trimLinked = effClipTrimLinked
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Context-sensitive frame nudge (`,` / `.` for +/-1 frame, `Shift+,` / `Shift+.` for multiframe fast nudge):
     * 1. Trims the selected edit point when an edit point is active.
     * 2. Slips selected whole clips in place when Trim / Dynamic Trim mode (`T`/`W`) is active.
     * 3. Nudges selected clips horizontally in Selection mode, or steps the playhead when nothing is selected.
     *
     * 状況認識型のフレームナッジ処理（`,` / `.` で1フレーム、`Shift+,` / `Shift+.` で複数フレーム）：
     * 編集点選択時は編集点トリム、トリムモードでのクリップ選択時はスリップ（Slip）、通常選択時はクリップ移動、未選択時は再生ヘッド移動を行います。
     */
    fun nudgeSelectionOrPlayhead(state: ResolveWorkspaceState, controller: ResolveController, deltaFrames: Long) {
        if (deltaFrames == 0L) return
        if (state.currentPage == ResolvePage.DELIVER) {
            controller.stepFrames(deltaFrames)
            return
        }
        val tl = state.activeProject.activeTimeline
        val isRippleTool = state.editToolMode == EditToolMode.TRIM ||
            state.editToolMode == EditToolMode.DYNAMIC_TRIM ||
            (state.currentPage == ResolvePage.CUT && state.cutRippleOn)
        val effectiveToolMode = if (isRippleTool) EditToolMode.TRIM else EditToolMode.SELECTION
        val selectedEp = state.selectedEditPoint
        if (tl != null && selectedEp != null) {
            val effEpLinked = state.editLinkedSelection && !selectedEp.unlinkedOverride
            var nextEp: SelectedEditPoint = selectedEp
            controller.mutateProject(
                UndoStackDomain.TIMELINE_EDITORIAL,
                "Trimmed edit point ${if (deltaFrames > 0) "+$deltaFrames" else "$deltaFrames"} frame(s)"
            ) { proj ->
                val curTl = proj.activeTimeline ?: return@mutateProject proj
                val (updatedTl, updatedPoint) = TimelineEditEngine.trimSelectedEditPoint(
                    timeline = curTl,
                    editPoint = selectedEp,
                    deltaFrames = deltaFrames,
                    toolMode = effectiveToolMode,
                    trimLinked = effEpLinked
                )
                nextEp = updatedPoint.copy(unlinkedOverride = selectedEp.unlinkedOverride)
                proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
            }
            controller.updateUi { it.copy(selectedEditPoint = nextEp) }
            return
        }

        val selectedIds = state.selectedTimelineClipIds
        if (tl == null || selectedIds.isEmpty()) {
            controller.stepFrames(deltaFrames)
            return
        }
        val effClipLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        val isTrimSlipMode = state.editToolMode == EditToolMode.TRIM || state.editToolMode == EditToolMode.DYNAMIC_TRIM
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            if (isTrimSlipMode) {
                "Slipped ${if (deltaFrames > 0) "+$deltaFrames" else "$deltaFrames"} frame(s)"
            } else {
                "Nudged ${if (deltaFrames > 0) "+$deltaFrames" else "$deltaFrames"} frame(s)"
            }
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            if (isTrimSlipMode) {
                // When a whole clip (no edit point) is selected in Trim Edit Mode (T/W),
                // `,` / `.` (`Shift+,` / `Shift+.`) Slips the selected clip by deltaFrames!
                var workingTl = curTl
                val processedIds = HashSet<String>()
                val orderedSelected = workingTl.clips
                    .filter { it.id in selectedIds }
                    .sortedByDescending { it.trackType == TrackType.VIDEO }
                for (clip in orderedSelected) {
                    if (clip.id in processedIds) continue
                    workingTl = TimelineEditEngine.slipClip(
                        timeline = workingTl,
                        clipId = clip.id,
                        deltaFrames = deltaFrames,
                        trimLinked = effClipLinked
                    )
                    processedIds.add(clip.id)
                    if (effClipLinked && clip.linkedClipId != null) {
                        processedIds.add(clip.linkedClipId)
                    }
                }
                proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) workingTl else it })
            } else {
                val updatedTl = TimelineEditEngine.nudgeSelectedClips(
                    timeline = curTl,
                    selectedClipIds = selectedIds,
                    deltaFrames = deltaFrames,
                    nudgeLinked = effClipLinked
                )
                proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
            }
        }
    }

    /**
     * Trims the target clip's head (In point) to the playhead (`Shift+[`), using Ripple or Resize per active tool mode.
     * 対象クリップの開始点（ヘッド）を再生ヘッド位置までトリムします（`Shift+[`）。
     */
    fun trimStartToPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val ph = tl.playheadFrame
        val target = findTargetClipAtOrSelected(state, tl) ?: return
        if (ph <= target.recordStartFrame || ph >= target.recordEndFrame) return
        val delta = ph - target.recordStartFrame
        val useRipple = state.editToolMode == EditToolMode.TRIM ||
            state.editToolMode == EditToolMode.DYNAMIC_TRIM ||
            (state.currentPage == ResolvePage.CUT && state.cutRippleOn)
        val op = if (useRipple) TrimOperation.RIPPLE_START else TrimOperation.RESIZE_START
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Trimmed start to playhead") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.trimClip(curTl, target.id, op, delta, effLinked)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Trims the target clip's tail (Out point) to the playhead (`Shift+]`), using Ripple or Resize per active tool mode.
     * 対象クリップの終了点（テール）を再生ヘッド位置までトリムします（`Shift+]`）。
     */
    fun trimEndToPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val ph = tl.playheadFrame
        val target = findTargetClipAtOrSelected(state, tl) ?: return
        if (ph <= target.recordStartFrame || ph >= target.recordEndFrame) return
        val delta = ph - target.recordEndFrame
        val useRipple = state.editToolMode == EditToolMode.TRIM ||
            state.editToolMode == EditToolMode.DYNAMIC_TRIM ||
            (state.currentPage == ResolvePage.CUT && state.cutRippleOn)
        val op = if (useRipple) TrimOperation.RIPPLE_END else TrimOperation.RESIZE_END
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Trimmed end to playhead") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.trimClip(curTl, target.id, op, delta, effLinked)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Always ripple-trims the target clip's start to the playhead (`Ctrl+Shift+[`), shifting downstream clips left.
     * ツールモードに関わらず、対象クリップの開始点を再生ヘッド位置までリップルトリムします（`Ctrl+Shift+[`）。
     */
    fun rippleTrimStartToPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val ph = tl.playheadFrame
        val target = findTargetClipAtOrSelected(state, tl) ?: return
        if (ph <= target.recordStartFrame || ph >= target.recordEndFrame) return
        val delta = ph - target.recordStartFrame
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Ripple trimmed start to playhead") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.trimClip(curTl, target.id, TrimOperation.RIPPLE_START, delta, effLinked)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Always ripple-trims the target clip's end to the playhead (`Ctrl+Shift+]`), shifting downstream clips left.
     * ツールモードに関わらず、対象クリップの終了点を再生ヘッド位置までリップルトリムします（`Ctrl+Shift+]`）。
     */
    fun rippleTrimEndToPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val ph = tl.playheadFrame
        val target = findTargetClipAtOrSelected(state, tl) ?: return
        if (ph <= target.recordStartFrame || ph >= target.recordEndFrame) return
        val delta = ph - target.recordEndFrame
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Ripple trimmed end to playhead") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.trimClip(curTl, target.id, TrimOperation.RIPPLE_END, delta, effLinked)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Swaps the selected clip with its immediate neighbor on the left (`Ctrl+Shift+,`) or right (`Ctrl+Shift+.`) without leaving gaps.
     * 選択クリップを同一トラック上の左隣（`Ctrl+Shift+,`）または右隣（`Ctrl+Shift+.`）のクリップとギャップなしで入れ替えます。
     */
    fun swapSelectedClipAdjacent(
        state: ResolveWorkspaceState,
        controller: ResolveController,
        directionLeft: Boolean
    ) {
        val tl = state.activeProject.activeTimeline ?: return
        val target = tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
            ?: tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds }
            ?: findTargetClipAtOrSelected(state, tl)
            ?: return
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            if (directionLeft) "Swapped clip towards left" else "Swapped clip towards right"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.swapClipAdjacent(curTl, target.id, directionLeft)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Sets the clip's Fade-In handle duration from clip start to the current playhead position (`Ctrl+Alt+D`).
     * クリップ開始位置から現在の再生ヘッド位置までのフレーム数をフェードイン長として設定します（`Ctrl+Alt+D`）。
     */
    fun fadeInToPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val ph = tl.playheadFrame
        val target = findTargetClipAtOrSelected(state, tl) ?: return
        val fadeFrames = (ph - target.recordStartFrame).coerceIn(0L, target.durationFrames)
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        val ids = buildSet {
            add(target.id)
            if (effLinked && target.linkedClipId != null) add(target.linkedClipId)
        }
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Fade In set to $fadeFrames frames") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = curTl.copy(
                clips = curTl.clips.map { c ->
                    if (c.id in ids) c.copy(properties = c.properties.copy(fadeInFrames = fadeFrames)) else c
                }
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Sets the clip's Fade-Out handle duration from the current playhead position to clip end (`Ctrl+Alt+G`).
     * 現在の再生ヘッド位置からクリップ終了位置までのフレーム数をフェードアウト長として設定します（`Ctrl+Alt+G`）。
     */
    fun fadeOutToPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val ph = tl.playheadFrame
        val target = findTargetClipAtOrSelected(state, tl) ?: return
        val fadeFrames = (target.recordEndFrame - ph).coerceIn(0L, target.durationFrames)
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
        val ids = buildSet {
            add(target.id)
            if (effLinked && target.linkedClipId != null) add(target.linkedClipId)
        }
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Fade Out set to $fadeFrames frames") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = curTl.copy(
                clips = curTl.clips.map { c ->
                    if (c.id in ids) c.copy(properties = c.properties.copy(fadeOutFrames = fadeFrames)) else c
                }
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Collapses selected clips (or playhead clips) into either a standard nested `COMPOUND_CLIP` or a
     * multi-layer stacked VFX Clip (`isFusionClip = true`, normalizing video tracks `V1..VK` into `MediaIn` layers).
     *
     * 選択クリップ群を標準の複合クリップ（`COMPOUND_CLIP`）またはマルチレイヤーVFXクリップ（`isFusionClip = true`、
     * ビデオトラック `V1..VK` を正規化してノードコンポジションの `MediaIn` レイヤーへ接続）に変換します。
     */
    fun createCompoundClip(
        state: ResolveWorkspaceState,
        controller: ResolveController,
        customName: String? = null,
        isFusionClip: Boolean = false
    ) {
        val tl = state.activeProject.activeTimeline ?: return
        val baseClips = tl.clips.filter { it.id in state.selectedTimelineClipIds }
            .ifEmpty {
                tl.clips.filter { it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
            }
        if (baseClips.isEmpty()) return
        val baseIds = baseClips.map { it.id }.toSet()
        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride

        var createdIds: Set<String> = emptySet()
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            if (isFusionClip) "Created New VFX Clip" else "Created Compound Clip"
        ) { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val nextIdx = proj.mediaPool.count { it.type == MediaItemType.COMPOUND_CLIP } + 1
            val compName = customName?.takeIf { it.isNotBlank() }
                ?: if (isFusionClip) "VFX Clip $nextIdx" else "Compound Clip $nextIdx"
            val beforeIds = curTl.clips.map { it.id }.toSet()

            if (!isFusionClip) {
                val updatedProj = TimelineEditEngine.createCompoundClip(
                    project = proj,
                    timelineId = curTl.id,
                    selectedClipIds = baseIds,
                    compoundName = compName,
                    binId = SourceTapeHelper.writableTargetBinId(state.selectedBinId, proj.bins),
                    expandLinked = effLinked
                )
                val afterIds = updatedProj.activeTimeline?.clips?.map { it.id }?.toSet().orEmpty()
                createdIds = afterIds - beforeIds
                return@mutateProject updatedProj
            }

            // VFX Clip: video-only stacked composition normalized to V1..VK
            val videoClips = curTl.clips.filter { it.id in baseIds && it.trackType == TrackType.VIDEO }
                .ifEmpty { curTl.clips.filter { it.id in baseIds } }
            if (videoClips.isEmpty()) return@mutateProject proj
            val minStart = videoClips.minOf { it.recordStartFrame }
            val maxEnd = videoClips.maxOf { it.recordEndFrame }
            val compDur = (maxEnd - minStart).coerceAtLeast(1L)
            val minV = videoClips.filter { it.trackType == TrackType.VIDEO }.minOfOrNull { it.trackIndex } ?: 1
            val nestedTlId = "tl_comp_${UUID.randomUUID().toString().take(8)}"
            val compMediaId = "media_comp_${UUID.randomUUID().toString().take(8)}"
            val idRemap = videoClips.associate { it.id to "nested_${UUID.randomUUID().toString().take(8)}" }

            val nestedClips = videoClips.map { c ->
                c.copy(
                    id = idRemap.getValue(c.id),
                    trackType = TrackType.VIDEO,
                    trackIndex = (c.trackIndex - minV + 1).coerceAtLeast(1),
                    recordStartFrame = (c.recordStartFrame - minStart).coerceAtLeast(0L),
                    linkedClipId = null
                )
            }
            val maxV = (nestedClips.maxOfOrNull { it.trackIndex } ?: 1).coerceAtLeast(1)
            val nestedTracks = (1..maxV).map { v ->
                TimelineTrack(id = "v$v", type = TrackType.VIDEO, index = v, name = "Video $v")
            }
            val nestedTimeline = TimelineModel(
                id = nestedTlId,
                name = compName,
                tracks = nestedTracks,
                clips = nestedClips
            )
            val sortedVideoTrackSpecs = nestedClips
                .filter { it.trackType == TrackType.VIDEO }
                .groupBy { it.trackIndex }
                .entries
                .sortedBy { it.key }
                .map { (trkIdx, trkClips) ->
                    val firstClipOnTrack = trkClips.minByOrNull { it.recordStartFrame }
                    trkIdx to firstClipOnTrack?.mediaPoolItemId
                }
            val multiComp = FusionComposition.multiLayerFusionClip(sortedVideoTrackSpecs)
            val compMediaItem = MediaPoolItem(
                id = compMediaId,
                binId = SourceTapeHelper.writableTargetBinId(state.selectedBinId, proj.bins),
                name = compName,
                type = MediaItemType.COMPOUND_CLIP,
                width = proj.settings.timelineResolutionWidth,
                height = proj.settings.timelineResolutionHeight,
                fps = proj.settings.timelineFrameRate,
                durationFrames = compDur,
                audioChannels = 0,
                videoCodec = "VFX Clip",
                linkedTimelineId = nestedTlId,
                templateFusionComposition = multiComp
            )
            val vClipId = "tl_comp_v_${UUID.randomUUID().toString().take(8)}"
            createdIds = setOf(vClipId)
            val replacement = TimelineClip(
                id = vClipId,
                mediaPoolItemId = compMediaId,
                name = compName,
                trackType = TrackType.VIDEO,
                trackIndex = minV,
                recordStartFrame = minStart,
                durationFrames = compDur,
                sourceMaxFrames = compDur,
                fusionComposition = multiComp
            )
            val removedVideoIds = videoClips.map { it.id }.toSet()
            val survivingClips = curTl.clips
                .filterNot { it.id in removedVideoIds }
                .map { c -> if (c.linkedClipId in removedVideoIds) c.copy(linkedClipId = null) else c } + replacement
            proj.copy(
                mediaPool = proj.mediaPool + compMediaItem,
                timelines = proj.timelines.map { if (it.id == curTl.id) curTl.copy(clips = survivingClips) else it } + nestedTimeline
            )
        }
        if (createdIds.isNotEmpty()) {
            controller.updateUi {
                it.copy(
                    selectedTimelineClipIds = createdIds,
                    selectedEditPoint = null,
                    selectedTimelineGap = null
                )
            }
        }
    }

    /**
     * Decomposes a selected Compound/Nested clip in place on the active timeline (`Clip > Decompose in Place`).
     * タイムライン上の複合クリップをその場で元の構成クリップ群へ展開・復元します（Decompose in Place）。
     */
    fun decomposeCompoundClipInPlace(state: ResolveWorkspaceState, controller: ResolveController) {
        val projSnapshot = state.activeProject
        val tl = projSnapshot.activeTimeline ?: return
        val compClip = tl.clips.firstOrNull { c ->
            c.id in state.selectedTimelineClipIds &&
                projSnapshot.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }?.linkedTimelineId != null
        } ?: tl.clips.firstOrNull { c ->
            tl.playheadFrame in c.recordStartFrame until c.recordEndFrame &&
                projSnapshot.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }?.linkedTimelineId != null
        } ?: return

        var decomposedIds: Set<String> = emptySet()
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Decomposed '${compClip.name}' in place") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val beforeIds = curTl.clips.map { it.id }.toSet()
            val updatedProj = TimelineEditEngine.decomposeCompoundClip(
                project = proj,
                timelineId = curTl.id,
                compoundClipId = compClip.id
            )
            val afterIds = updatedProj.activeTimeline?.clips?.map { it.id }?.toSet().orEmpty()
            decomposedIds = afterIds - beforeIds
            updatedProj
        }
        if (decomposedIds.isNotEmpty()) {
            controller.updateUi { it.copy(selectedTimelineClipIds = decomposedIds) }
        }
    }

    /**
     * Opens a `COMPOUND_CLIP`, `MULTICAM_CLIP` (`ensureMulticamAngleTimeline`), or nested `TIMELINE`
     * in the Timeline editor (`Clip > Open in Timeline`), pushing the parent
     * timeline onto [ResolveWorkspaceState.timelineStackBreadcrumbs] so the bottom-left breadcrumb bar
     * (`Timeline 1 > Multicam Clip 1`) returns cleanly!
     * ネストされた複合クリップ／マルチカムクリップ／タイムラインを下部パンくずスタックへ親を積みつつ開きます。
     */
    fun openNestedContainerInTimeline(
        state: ResolveWorkspaceState,
        controller: ResolveController,
        mediaItemId: String? = null
    ): Boolean {
        val projSnapshot = state.activeProject
        val curTl = projSnapshot.activeTimeline
        val candidateMedia: MediaPoolItem = (when {
            !mediaItemId.isNullOrBlank() -> projSnapshot.mediaPool.firstOrNull { it.id == mediaItemId }
            else -> {
                val fromSelectedTlClip = curTl?.clips
                    ?.filter { it.id in state.selectedTimelineClipIds && !it.mediaPoolItemId.isNullOrBlank() }
                    ?.sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }.thenByDescending { it.trackIndex })
                    ?.firstNotNullOfOrNull { c ->
                        projSnapshot.mediaPool.firstOrNull {
                            it.id == c.mediaPoolItemId &&
                                (it.type == MediaItemType.MULTICAM_CLIP || it.type == MediaItemType.COMPOUND_CLIP || it.linkedTimelineId != null)
                        }
                    }
                val fromPlayheadClip = if (fromSelectedTlClip == null && curTl != null) {
                    val ph = curTl.playheadFrame
                    curTl.clips
                        .filter { it.enabled && ph in it.recordStartFrame until it.recordEndFrame && !it.mediaPoolItemId.isNullOrBlank() }
                        .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }.thenByDescending { it.trackIndex })
                        .firstNotNullOfOrNull { c ->
                            projSnapshot.mediaPool.firstOrNull {
                                it.id == c.mediaPoolItemId &&
                                    (it.type == MediaItemType.MULTICAM_CLIP || it.type == MediaItemType.COMPOUND_CLIP || it.linkedTimelineId != null)
                            }
                        }
                } else null
                val fromMediaPoolSelection = projSnapshot.mediaPool.firstOrNull {
                    it.id in state.selectedMediaPoolItemIds &&
                        (it.type == MediaItemType.MULTICAM_CLIP || it.type == MediaItemType.COMPOUND_CLIP || it.linkedTimelineId != null)
                }
                fromSelectedTlClip ?: fromPlayheadClip ?: fromMediaPoolSelection
            }
        }) ?: return false

        val canOpen = candidateMedia.type == MediaItemType.MULTICAM_CLIP ||
            candidateMedia.type == MediaItemType.COMPOUND_CLIP ||
            candidateMedia.type == MediaItemType.TIMELINE ||
            !candidateMedia.linkedTimelineId.isNullOrBlank()
        if (!canOpen) return false

        val parentTlId = projSnapshot.activeTimelineId
        if (!candidateMedia.linkedTimelineId.isNullOrBlank() && candidateMedia.linkedTimelineId == parentTlId) {
            return false
        }

        var openedTimelineId: String? = null
        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Opened '${candidateMedia.name}' in Timeline"
        ) { proj ->
            if (candidateMedia.type == MediaItemType.MULTICAM_CLIP) {
                val (projWithMcTl, mcTlId) = TimelineEditEngine.ensureMulticamAngleTimeline(proj, candidateMedia.id)
                    ?: return@mutateProject proj
                openedTimelineId = mcTlId
                projWithMcTl.copy(activeTimelineId = mcTlId)
            } else {
                val targetTlId = candidateMedia.linkedTimelineId?.takeIf { tid ->
                    proj.timelines.any { it.id == tid }
                } ?: return@mutateProject proj
                openedTimelineId = targetTlId
                proj.copy(activeTimelineId = targetTlId)
            }
        }

        val resolvedOpenedId = openedTimelineId ?: return false
        controller.updateUi { ui ->
            val nextBreadcrumbs = if (!parentTlId.isNullOrBlank() &&
                parentTlId != resolvedOpenedId &&
                ui.timelineStackBreadcrumbs.lastOrNull() != parentTlId
            ) {
                ui.timelineStackBreadcrumbs + parentTlId
            } else {
                ui.timelineStackBreadcrumbs
            }
            ui.copy(
                currentPage = if (ui.currentPage == ResolvePage.MEDIA) ResolvePage.EDIT else ui.currentPage,
                timelineStackBreadcrumbs = nextBreadcrumbs,
                selectedTimelineClipIds = emptySet(),
                selectedEditPoint = null,
                selectedTimelineGap = null,
                editSourceViewerMode = if (ui.editSourceViewerMode == "Multicam") "Clip" else ui.editSourceViewerMode,
                cutViewerMode = if (ui.currentPage == ResolvePage.CUT) "Timeline" else ui.cutViewerMode,
                statusBannerMessage = "Opened '${candidateMedia.name}' in Timeline"
            )
        }
        return true
    }

    /**
     * Closes the active nested `COMPOUND_CLIP` / `MULTICAM_CLIP` timeline back to [targetTimelineId]
     * (or the immediate parent in [ResolveWorkspaceState.timelineStackBreadcrumbs]), automatically
     * syncing any slipped/nudged Multicam angle edits back onto the parent `MULTICAM_CLIP`!
     * ネストされたタイムラインを閉じて親タイムラインへ戻り、マルチカム角度のスリップ／ナッジ編集を親へ自動同期します。
     */
    fun closeNestedTimelineToBreadcrumb(
        state: ResolveWorkspaceState,
        controller: ResolveController,
        targetTimelineId: String? = null
    ): Boolean {
        val projSnapshot = state.activeProject
        val currentActiveId = projSnapshot.activeTimelineId
        val destTimelineId = targetTimelineId?.takeIf { tid ->
            projSnapshot.timelines.any { it.id == tid }
        } ?: state.timelineStackBreadcrumbs.lastOrNull { tid ->
            projSnapshot.timelines.any { it.id == tid }
        } ?: return false

        if (destTimelineId == currentActiveId) return false
        val destName = projSnapshot.timelines.firstOrNull { it.id == destTimelineId }?.name ?: "Timeline"

        controller.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Returned to '$destName'"
        ) { proj ->
            val synced = if (!currentActiveId.isNullOrBlank()) {
                TimelineEditEngine.syncMulticamAnglesFromNestedTimeline(proj, currentActiveId)
            } else {
                proj
            }
            synced.copy(activeTimelineId = destTimelineId)
        }

        controller.updateUi { ui ->
            val idx = ui.timelineStackBreadcrumbs.indexOf(destTimelineId)
            val nextBreadcrumbs = if (idx >= 0) {
                ui.timelineStackBreadcrumbs.take(idx)
            } else {
                ui.timelineStackBreadcrumbs.dropLast(1)
            }
            ui.copy(
                timelineStackBreadcrumbs = nextBreadcrumbs,
                selectedTimelineClipIds = emptySet(),
                selectedEditPoint = null,
                selectedTimelineGap = null,
                statusBannerMessage = "Returned to '$destName'"
            )
        }
        return true
    }

    /**
     * Heals contiguous split ("through-edit") clip pairs originating from the same Media Pool item and
     * continuous source frames (`Alt+\`).
     * 同一メディア素材かつ連続したソースフレームを持つ隣接分割クリップ（スルー編集点）を再結合します（`Alt+\`）。
     */
    fun joinAdjacentSplitClips(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Joined through-edit clip(s)") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val ph = curTl.playheadFrame
            val sel = state.selectedTimelineClipIds
            val byTrack = curTl.clips.groupBy { it.trackType to it.trackIndex }
            val mergedAll = ArrayList<TimelineClip>(curTl.clips.size)

            for ((_, trackClips) in byTrack) {
                val sorted = trackClips.sortedBy { it.recordStartFrame }
                var i = 0
                while (i < sorted.size) {
                    val cur = sorted[i]
                    val next = sorted.getOrNull(i + 1)
                    val canJoinPair = next != null &&
                        cur.mediaPoolItemId != null &&
                        cur.mediaPoolItemId == next.mediaPoolItemId &&
                        cur.recordEndFrame == next.recordStartFrame &&
                        abs((cur.sourceStartFrame + cur.durationFrames) - next.sourceStartFrame) <= 1L &&
                        (sel.isEmpty() && abs(cur.recordEndFrame - ph) <= 2L || cur.id in sel || next.id in sel)
                    if (canJoinPair) {
                        mergedAll.add(
                            cur.copy(
                                durationFrames = cur.durationFrames + next.durationFrames,
                                endTransition = next.endTransition
                            )
                        )
                        i += 2
                    } else {
                        mergedAll.add(cur)
                        i += 1
                    }
                }
            }
            val updated = curTl.copy(clips = mergedAll)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Applies the user's standard default transition (`Cross Dissolve` for video, `Cross Fade +3 dB` for audio)
     * at the selected edit point or smart-targeted clip boundary (`Ctrl+T`).
     * 選択中の編集点または対象クリップ境界に標準トランジション（映像はクロスディゾルブ、音声は +3 dB クロスフェード）を追加します（`Ctrl+T`）。
     */
    fun addDefaultTransition(state: ResolveWorkspaceState, controller: ResolveController) {
        val fps = activeEffectiveFps(state)
        val defaultFrames = (state.userPreferences.standardTransitionDurationSec * fps)
            .roundToLong()
            .coerceIn(2L, 120L)
        val selectedEp = state.selectedEditPoint
        if (selectedEp != null) {
            val isAudio = selectedEp.trackType == TrackType.AUDIO || state.currentPage == ResolvePage.FAIRLIGHT
            val trType = if (isAudio) "Cross Fade +3 dB" else "Cross Dissolve"
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added $trType at frame ${selectedEp.cutFrame}") { proj ->
                val curTl = proj.activeTimeline ?: return@mutateProject proj
                val updated = TimelineEditEngine.applyTransitionAtEditPoint(
                    timeline = curTl,
                    editPoint = selectedEp,
                    transition = TransitionSpec(type = trType, durationFrames = defaultFrames),
                    applyLinkedAudioCrossfade = !isAudio && state.editLinkedSelection && !selectedEp.unlinkedOverride
                )
                proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
            }
            controller.updateUi { it.copy(selectedEditPoint = selectedEp.copy(isTransitionSelected = true)) }
            return
        }
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Cross Dissolve transition") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.applyTransitionSmart(
                timeline = curTl,
                transition = TransitionSpec(type = "Cross Dissolve", durationFrames = defaultFrames),
                selectedClipIds = state.selectedTimelineClipIds,
                playheadFrame = curTl.playheadFrame,
                audioTransition = state.currentPage == ResolvePage.FAIRLIGHT
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Removes disabled video clips and clips completely occluded by an opaque `NORMAL`-blend clip on a higher video track.
     * 無効化されたビデオクリップ、および上位トラックの不透明クリップによって完全に遮蔽されている下位クリップを整理・削除します。
     */
    fun flattenUnusedClips(state: ResolveWorkspaceState, controller: ResolveController) {
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Flattened unused & occluded video clips") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val enabledVideos = curTl.clips.filter { it.trackType == TrackType.VIDEO && it.enabled }
            val kept = curTl.clips.filter { clip ->
                if (clip.trackType != TrackType.VIDEO) return@filter true
                if (!clip.enabled) return@filter false
                // Remove clips completely covered by an opaque higher-track clip
                val completelyOccluded = enabledVideos.any { upper ->
                    upper.trackIndex > clip.trackIndex &&
                        upper.properties.opacity >= 99.5f &&
                        upper.properties.compositeMode == CompositeMode.NORMAL &&
                        upper.recordStartFrame <= clip.recordStartFrame &&
                        upper.recordEndFrame >= clip.recordEndFrame
                }
                !completelyOccluded
            }
            val updated = curTl.copy(clips = kept)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Deletes all empty video/audio/subtitle tracks while always preserving primary `V1` and `A1`.
     * クリップが存在しない空トラックを一括削除します（基本トラックである `V1` と `A1` は常に保持します）。
     */
    fun deleteEmptyTracks(state: ResolveWorkspaceState, controller: ResolveController) {
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted empty timeline tracks") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val nonEmptyKeys = curTl.clips.map { it.trackType to it.trackIndex }.toSet()
            val keptTracks = curTl.tracks.filter { trk ->
                (trk.type to trk.index) in nonEmptyKeys ||
                    (trk.type == TrackType.VIDEO && trk.index == 1) ||
                    (trk.type == TrackType.AUDIO && trk.index == 1)
            }
            val updated = curTl.copy(tracks = keptTracks)
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Toggles inline Retime Controls (`Ctrl+R`) on the selected or playhead clip.
     * 選択中または再生ヘッド位置のクリップに対するインライン・リタイムコントロール表示を切り替えます（`Ctrl+R`）。
     */
    fun toggleRetimeControls(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val target = findTargetClipAtOrSelected(state, tl) ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled Retime Controls") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = curTl.copy(
                clips = curTl.clips.map { c ->
                    if (c.id == target.id) c.copy(showRetimeControls = !c.showRetimeControls) else c
                }
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    /**
     * Inserts a 2-second freeze-frame hold segment at the current playhead position (`Shift+R`).
     * 現在の再生ヘッド位置に2秒間のフリーズフレーム（静止フレーム保持）セグメントを挿入します（`Shift+R`）。
     */
    fun freezeFrameAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
        val tl = state.activeProject.activeTimeline ?: return
        val ph = tl.playheadFrame
        val target = findTargetClipAtOrSelected(state, tl) ?: return
        val fps = activeEffectiveFps(state)
        val freezeHoldFrames = (2.0 * fps).roundToLong().coerceAtLeast(6L)

        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Inserted Freeze Frame at frame $ph") { proj ->
            val curTl = proj.activeTimeline ?: return@mutateProject proj
            val updated = TimelineEditEngine.insertFreezeFrameSegment(
                timeline = curTl,
                clipId = target.id,
                timelineFrame = curTl.playheadFrame,
                freezeDurationFrames = freezeHoldFrames
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updated else it })
        }
    }

    // =========================================================================
    // 1-Line Public Forwarders -> ResolveSourceMulticamAndMarkersActions.kt
    // ソーステープ／ポスターフレーム／マッチフレーム／マルチカム／マーカー／移動系フォワーダー
    // =========================================================================
    fun isSourceTapeMode(state: ResolveWorkspaceState): Boolean = isSourceTapeModeImpl(state)
    fun resolveFocusedSourceMediaAndFrame(state: ResolveWorkspaceState): Pair<MediaPoolItem, Long>? = resolveFocusedSourceMediaAndFrameImpl(state)
    fun setSourcePosterFrame(state: ResolveWorkspaceState, controller: ResolveController) = setSourcePosterFrameImpl(state, controller)
    fun clearSourcePosterFrame(state: ResolveWorkspaceState, controller: ResolveController) = clearSourcePosterFrameImpl(state, controller)
    fun matchFrameAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController) = matchFrameAtPlayheadImpl(state, controller)
    fun isMulticamContextActive(state: ResolveWorkspaceState): Boolean = isMulticamContextActiveImpl(state)
    fun switchOrCutMulticamAngle(state: ResolveWorkspaceState, controller: ResolveController, angleNumber1Based: Int, cutAtPlayhead: Boolean = true) = switchOrCutMulticamAngleImpl(state, controller, angleNumber1Based, cutAtPlayhead)
    fun openClipAttributes(state: ResolveWorkspaceState, controller: ResolveController) = openClipAttributesImpl(state, controller)
    fun toggleSelectedClipsEnabled(state: ResolveWorkspaceState, controller: ResolveController) = toggleSelectedClipsEnabledImpl(state, controller)
    fun markClipAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController) = markClipAtPlayheadImpl(state, controller)
    fun clearMarkInOnly(state: ResolveWorkspaceState, controller: ResolveController) = clearMarkInOnlyImpl(state, controller)
    fun clearMarkOutOnly(state: ResolveWorkspaceState, controller: ResolveController) = clearMarkOutOnlyImpl(state, controller)
    fun createSubclipFromSourceInOut(state: ResolveWorkspaceState, controller: ResolveController) = createSubclipFromSourceInOutImpl(state, controller)
    fun addSmartMarkerAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController, color: String = "Blue"): Pair<String?, Long>? = addSmartMarkerAtPlayheadImpl(state, controller, color)
    fun handleMarkerShortcutM(state: ResolveWorkspaceState, controller: ResolveController, onFallbackAddMarker: () -> Unit = {}) = handleMarkerShortcutMImpl(state, controller, onFallbackAddMarker)
    fun moveSelectedClipsVertical(state: ResolveWorkspaceState, controller: ResolveController, up: Boolean) = moveSelectedClipsVerticalImpl(state, controller, up)
    fun openModifyMarkerAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController) = openModifyMarkerAtPlayheadImpl(state, controller)
    fun deleteMarkerAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController) = deleteMarkerAtPlayheadImpl(state, controller)
    fun jumpToClipBoundary(state: ResolveWorkspaceState, controller: ResolveController, next: Boolean) = jumpToClipBoundaryImpl(state, controller, next)
    fun jumpToMarker(state: ResolveWorkspaceState, controller: ResolveController, next: Boolean) = jumpToMarkerImpl(state, controller, next)
    fun jumpToKeyframe(state: ResolveWorkspaceState, controller: ResolveController, next: Boolean) = jumpToKeyframeImpl(state, controller, next)
    fun jumpToMarkIn(state: ResolveWorkspaceState, controller: ResolveController) = jumpToMarkInImpl(state, controller)
    fun jumpToMarkOut(state: ResolveWorkspaceState, controller: ResolveController) = jumpToMarkOutImpl(state, controller)

    // =========================================================================
    // 1-Line Public Forwarders -> ResolveTimelineSyncAndClipsActions.kt
    // ページ認識削除／ビン作成／ビューア表示／リタイムカーブ／リンク／音声自動同期系フォワーダー
    // =========================================================================
    fun deleteTimelineSelection(state: ResolveWorkspaceState, controller: ResolveController, ripple: Boolean) = deleteTimelineSelectionImpl(state, controller, ripple)
    fun dispatchPageAwareDelete(
        state: ResolveWorkspaceState,
        controller: ResolveController,
        ripple: Boolean,
        fallbackTimelineDelete: (Boolean) -> Unit = { doRipple ->
            deleteTimelineSelection(state, controller, doRipple)
        }
    ) = dispatchPageAwareDeleteImpl(state, controller, ripple, fallbackTimelineDelete)
    fun createNewBinInSelectedFolder(state: ResolveWorkspaceState, controller: ResolveController) = createNewBinInSelectedFolderImpl(state, controller)
    fun toggleFullPageViewer(state: ResolveWorkspaceState, controller: ResolveController) = toggleFullPageViewerImpl(state, controller)
    fun toggleEnhancedViewer(state: ResolveWorkspaceState, controller: ResolveController) = toggleEnhancedViewerImpl(state, controller)
    fun toggleRetimeCurve(state: ResolveWorkspaceState, controller: ResolveController) = toggleRetimeCurveImpl(state, controller)
    fun resetRetimeOnSelectedClips(state: ResolveWorkspaceState, controller: ResolveController) = resetRetimeOnSelectedClipsImpl(state, controller)
    fun markSelectedClips(state: ResolveWorkspaceState, controller: ResolveController) = markSelectedClipsImpl(state, controller)
    fun toggleLinkSelectedTimelineClips(state: ResolveWorkspaceState, controller: ResolveController) = toggleLinkSelectedTimelineClipsImpl(state, controller)
    fun convertInOutToDurationMarker(state: ResolveWorkspaceState, controller: ResolveController) = convertInOutToDurationMarkerImpl(state, controller)
    fun convertDurationMarkerToInOut(state: ResolveWorkspaceState, controller: ResolveController) = convertDurationMarkerToInOutImpl(state, controller)
    fun insertAdjustmentClipAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController) = insertAdjustmentClipAtPlayheadImpl(state, controller)
    fun detectAudioCutsOnTimeline(state: ResolveWorkspaceState, controller: ResolveController) = detectAudioCutsOnTimelineImpl(state, controller)
    fun autoSyncSelectedMediaAudio(state: ResolveWorkspaceState, controller: ResolveController, byWaveform: Boolean, appendTracks: Boolean = false, context: Context? = null) = autoSyncSelectedMediaAudioImpl(state, controller, byWaveform, appendTracks, context)

    // =========================================================================
    // 1-Line Public Forwarders -> ResolveColorPhotoAndFusionActions.kt
    // カラーノード操作／Photo選別・グレード／VFXノード整列・Saver書き出し系フォワーダー
    // =========================================================================
    fun extractCurrentColorNode(state: ResolveWorkspaceState, controller: ResolveController) = extractCurrentColorNodeImpl(state, controller)
    fun extractNodePreservingContinuity(graph: ColorNodeGraph): ColorNodeGraph = extractNodePreservingContinuityImpl(graph)
    fun resetSelectedColorNode(state: ResolveWorkspaceState, controller: ResolveController) = resetSelectedColorNodeImpl(state, controller)
    fun resetAllGradesAndNodes(state: ResolveWorkspaceState, controller: ResolveController) = resetAllGradesAndNodesImpl(state, controller)
    fun grabColorStill(state: ResolveWorkspaceState, controller: ResolveController) = grabColorStillImpl(state, controller)
    fun computeVisibleFilteredPhotos(proj: ResolveProject): List<MediaPoolItem> = computeVisibleFilteredPhotosImpl(proj)
    fun copyActivePhotoGrade(state: ResolveWorkspaceState, controller: ResolveController) = copyActivePhotoGradeImpl(state, controller)
    fun pasteClipboardPhotoGrade(state: ResolveWorkspaceState, controller: ResolveController) = pasteClipboardPhotoGradeImpl(state, controller)
    fun setPhotoRatingOrCull(state: ResolveWorkspaceState, controller: ResolveController, stars: Int? = null, toggleCull: PhotoCullState? = null, explicitCull: PhotoCullState? = null) = setPhotoRatingOrCullImpl(state, controller, stars, toggleCull, explicitCull)
    fun stepPhotoSelection(state: ResolveWorkspaceState, controller: ResolveController, delta: Int) = stepPhotoSelectionImpl(state, controller, delta)
    fun resolveActiveFusionClip(state: ResolveWorkspaceState, tl: TimelineModel): TimelineClip? = resolveActiveFusionClipImpl(state, tl)
    fun toggleFusionViewerAssignment(state: ResolveWorkspaceState, controller: ResolveController, viewerSlot: Int) = toggleFusionViewerAssignmentImpl(state, controller, viewerSlot)
    fun toggleFusionNodePassThrough(state: ResolveWorkspaceState, controller: ResolveController) = toggleFusionNodePassThroughImpl(state, controller)
    fun deleteSelectedFusionNode(state: ResolveWorkspaceState, controller: ResolveController) = deleteSelectedFusionNodeImpl(state, controller)
    fun autoBalanceSelectedClips(state: ResolveWorkspaceState, controller: ResolveController) = autoBalanceSelectedClipsImpl(state, controller)
    fun arrangeFusionToolsToGrid(state: ResolveWorkspaceState, controller: ResolveController) = arrangeFusionToolsToGridImpl(state, controller)
    fun arrangeFusionToolsToConnected(state: ResolveWorkspaceState, controller: ResolveController) = arrangeFusionToolsToConnectedImpl(state, controller)
    fun renderAllFusionSavers(state: ResolveWorkspaceState, controller: ResolveController, targetSaverNodeId: String? = null): File? = renderAllFusionSaversImpl(state, controller, targetSaverNodeId)
    fun selectAdjacentColorNode(state: ResolveWorkspaceState, controller: ResolveController, delta: Int) = selectAdjacentColorNodeImpl(state, controller, delta)
    fun rippleNodeGradeToSelectedClips(state: ResolveWorkspaceState, controller: ResolveController) = rippleNodeGradeToSelectedClipsImpl(state, controller)
    fun resetColorNodesKeepStructure(state: ResolveWorkspaceState, controller: ResolveController) = resetColorNodesKeepStructureImpl(state, controller)
}

/**
 * Resolves the target Audio track index for Solo/Mute shortcuts by checking selected audio clips,
 * active Audio range selection, patched audio track index, and finally the first audio track.
 * Solo/Muteショートカットの対象となるオーディオトラック番号を、選択クリップ → 範囲選択 → パッチ設定 → 先頭トラックの優先順で解決します。
 */
internal fun ResolveEditorialActions.resolveTargetFairlightAudioTrackIndex(state: ResolveWorkspaceState, tl: TimelineModel): Int? {
    return tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.AUDIO }?.trackIndex
        ?: state.fairlightRangeSelection?.let { r -> r.trackIndices.firstOrNull() ?: r.trackIndex.takeIf { it > 0 } }
        ?: state.patchedAudioTrackIndex.takeIf { idx -> tl.tracks.any { it.type == TrackType.AUDIO && it.index == idx } }
        ?: tl.tracks.firstOrNull { it.type == TrackType.AUDIO }?.index
}

/**
 * Resolves the primary timeline clip for playhead-relative editorial commands, prioritizing a selected
 * clip spanning the playhead, then any selected video/audio clip, and finally the topmost enabled clip under the playhead.
 * 再生ヘッド基準の編集コマンド対象となるクリップを、再生ヘッド上の選択クリップ → 選択中の映像／音声クリップ → 再生ヘッド下の最上位有効クリップの順で特定します。
 */
internal fun ResolveEditorialActions.findTargetClipAtOrSelected(state: ResolveWorkspaceState, tl: TimelineModel): TimelineClip? {
    val ph = tl.playheadFrame
    return tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && ph in it.recordStartFrame until it.recordEndFrame }
        ?: tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
        ?: tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds }
        ?: tl.clips.filter { it.enabled && ph in it.recordStartFrame until it.recordEndFrame }
            .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }.thenByDescending { it.trackIndex })
            .firstOrNull()
}
