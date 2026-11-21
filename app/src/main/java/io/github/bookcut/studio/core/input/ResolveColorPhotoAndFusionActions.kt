package io.github.bookcut.studio.core.input

import android.graphics.Bitmap
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

/**
 * Color node-graph operations, Photo album culling & grade clipboard workflows, and VFX node-flow
 * layout & Saver image export actions for BookCut Studio.
 *
 * ### Architectural Role & Pipeline Invariants (English)
 * - **Color Node Graph & Multi-Stack Mutation**: [mutateActiveColorNodeGraph] uniformly mutates the
 *   active node stack (`TIMELINE`, `GROUP_PRE_CLIP`, `GROUP_POST_CLIP`, `CLIP`, or `PHOTO` active
 *   version), enforcing node/graph lock guards, synchronizing Remote Grades across Media Pool items,
 *   rippling transforms to multi-selected clips when `colorRippleNodeChanges` is active, updating
 *   named grade versions & dynamic Color Keyframes ([applySyncedGraphToClip]), and keeping Photo
 *   primary adjustments bidirectionally synced with Node 1.
 * - **Continuity-Preserving Node Extraction (`E`)**: [extractNodePreservingContinuityImpl] splices out
 *   the selected node while bridging all incoming RGB and Key pipes to outgoing targets, rejecting any
 *   candidate that would leave a disconnected node.
 * - **Photo Page Culling & Grade Clipboard**: [computeVisibleFilteredPhotosImpl] applies album pick/reject,
 *   star, flag, and clip-color filters plus sort order; [copyActivePhotoGradeImpl] and
 *   [pasteClipboardPhotoGradeImpl] clone node graphs with fresh UUIDs while preserving destination RAW
 *   settings on non-RAW stills.
 * - **VFX Flow Layout & Saver Rendering**: Assigns nodes to dual VFX viewers (`1`/`2`), toggles pass-through,
 *   deletes unlocked non-IO nodes (resyncing `Text+` clip properties), arranges flows to a 40px grid or
 *   Kahn's-algorithm BFS topological columns, and evaluates `SAVER` nodes to PNG/JPEG/WebP with a
 *   pure-Kotlin 32-bit BGRA `.bmp` fallback ([writeArgbAsBmp32]) for headless JVM unit tests.
 *
 * ### アーキテクチャ上の役割とパイプライン不変条件（日本語）
 * - **マルチスタック対応カラーノード変更基盤**: [mutateActiveColorNodeGraph] は、`TIMELINE` / `GROUP_PRE_CLIP` /
 *   `GROUP_POST_CLIP` / `CLIP` / `PHOTO` の全ノード階層を統一的に更新し、ロック保護、リモートグレード連動、
 *   選択クリップへの一括リップル反映、カラーキーフレーム同期（[applySyncedGraphToClip]）、およびPhoto調整値と
 *   Node 1 の双方向同期を保証します。
 * - **ワイヤー連続性を維持するノード抽出（`E`）**: [extractNodePreservingContinuityImpl] は選択ノードを除去する際、
 *   入力RGB／Keyパイプを出力先へ自動的にブリッジ接続し、未接続ノードが発生しないことを検証します。
 * - **Photo選別・グレードコピー＆ペースト**: アルバムのフィルタ（Pick/Reject・星評価・フラグ・クリップ色）と並び順の計算、
 *   および非RAW静止画側のRAW設定を保護しつつUUIDを再採番するグレード貼り付けを実装しています。
 * - **VFXノード整列とSaver書き出し**: ビューアスロット割当（`1`/`2`）、パススルー切替、`Text+` 同期付きノード削除、
 *   40pxグリッドスナップおよびトポロジカル深さ順の自動整列、さらにヘッドレス環境でも確実に書き出せる純Kotlin製
 *   32bit BGRA `.bmp` フォールバック付きの `SAVER` ノードレンダリングを提供します。
 */

/**
 * Splices the currently selected serial/corrector node out of `ColorNodeGraph` (`E` on Color page)
 * while bridging incoming RGB/Key pipes directly to outgoing pipes.
 * 現在選択されているカラーノードをグラフから抽出し、前後のRGB／Keyワイヤーを直結して接続連続性を維持します（`E`）。
 */
internal fun ResolveEditorialActions.extractCurrentColorNodeImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    mutateActiveColorNodeGraph(state, controller, "Extracted Color Node") { graph ->
        extractNodePreservingContinuity(graph)
    }
}

/**
 * Pure graph transform that removes `selectedNodeId` (or resets Node 1 in a single-node graph),
 * bridges Cartesian incoming-to-outgoing RGB and Key connections, renumbers surviving nodes `1..N`,
 * and guards against `hasDisconnectedNode()`.
 * 選択ノードの除去（単一ノード時はNode 1の初期化）、入出力RGB／Key接続のブリッジ生成、ノード番号の連番振り直しを行う純粋関数です。
 */
internal fun ResolveEditorialActions.extractNodePreservingContinuityImpl(graph: ColorNodeGraph): ColorNodeGraph {
    if (graph.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
    val sel = graph.nodes.firstOrNull { it.id == graph.selectedNodeId } ?: graph.nodes.last()
    if (graph.nodes.size <= 1) {
        // Single-node graph: reset node 1 in place while preserving source -> node -> output continuity
        val cleanId = sel.id
        return ColorNodeGraph(
            nodes = listOf(ColorNode(id = cleanId, nodeNumber = 1, gridX = sel.gridX, gridY = sel.gridY)),
            connections = listOf(
                ColorGraphConnection(id = "c_src_$cleanId", fromNodeId = "source", toNodeId = cleanId),
                ColorGraphConnection(id = "c_${cleanId}_out", fromNodeId = cleanId, toNodeId = "output")
            ),
            selectedNodeId = cleanId,
            bypassAllGrades = graph.bypassAllGrades,
            hasAlphaOutput = graph.hasAlphaOutput
        )
    }

    val selId = sel.id
    val inRgb = graph.connections.filter { !it.isKeyChannel && it.toNodeId == selId }
    val outRgb = graph.connections.filter { !it.isKeyChannel && it.fromNodeId == selId }
    val inKey = graph.connections.filter { it.isKeyChannel && it.toNodeId == selId }
    val outKey = graph.connections.filter { it.isKeyChannel && it.fromNodeId == selId }

    val bridgedRgb = ArrayList<ColorGraphConnection>()
    for (inc in inRgb) {
        for (outc in outRgb) {
            if (inc.fromNodeId == outc.toNodeId) continue
            bridgedRgb.add(
                ColorGraphConnection(
                    id = "c_${inc.fromNodeId}_${outc.toNodeId}_${inc.fromChannelSlot}_${outc.inputSlotIndex}",
                    fromNodeId = inc.fromNodeId,
                    toNodeId = outc.toNodeId,
                    isKeyChannel = false,
                    inputSlotIndex = outc.inputSlotIndex,
                    fromChannelSlot = inc.fromChannelSlot
                )
            )
        }
    }
    val bridgedKey = ArrayList<ColorGraphConnection>()
    for (inc in inKey) {
        for (outc in outKey) {
            if (inc.fromNodeId == outc.toNodeId) continue
            bridgedKey.add(
                ColorGraphConnection(
                    id = "ck_${inc.fromNodeId}_${outc.toNodeId}_${outc.inputSlotIndex}",
                    fromNodeId = inc.fromNodeId,
                    toNodeId = outc.toNodeId,
                    isKeyChannel = true,
                    inputSlotIndex = outc.inputSlotIndex,
                    fromChannelSlot = inc.fromChannelSlot
                )
            )
        }
    }

    val survivingConnections = graph.connections
        .filterNot { it.fromNodeId == selId || it.toNodeId == selId }
    val mergedConnections = (survivingConnections + bridgedRgb + bridgedKey)
        .distinctBy { listOf(it.fromNodeId, it.toNodeId, it.isKeyChannel, it.inputSlotIndex, it.fromChannelSlot) }

    val survivingNodes = graph.nodes
        .filterNot { it.id == selId }
        .mapIndexed { idx, node -> node.copy(nodeNumber = idx + 1) }

    val nextSelected = outRgb.firstOrNull()?.toNodeId?.takeIf { id -> survivingNodes.any { it.id == id } }
        ?: inRgb.firstOrNull()?.fromNodeId?.takeIf { id -> survivingNodes.any { it.id == id } }
        ?: survivingNodes.first().id

    val candidate = graph.copy(
        nodes = survivingNodes,
        connections = mergedConnections,
        selectedNodeId = nextSelected
    )
    return if (candidate.hasDisconnectedNode()) graph else candidate
}

/**
 * Resets all color adjustments on the selected node while keeping its ID, number, label, type, and grid coordinates.
 * 選択中のカラーノードのID・番号・ラベル・種別・配置座標を維持したまま、グレーディング調整値のみを初期状態へリセットします。
 */
internal fun ResolveEditorialActions.resetSelectedColorNodeImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    mutateActiveColorNodeGraph(state, controller, "Reset Selected Color Node") { graph ->
        val sel = graph.nodes.firstOrNull { it.id == graph.selectedNodeId } ?: return@mutateActiveColorNodeGraph graph
        val clean = ColorNode(
            id = sel.id,
            nodeNumber = sel.nodeNumber,
            label = sel.label,
            nodeColor = sel.nodeColor,
            type = sel.type,
            enabled = true,
            gridX = sel.gridX,
            gridY = sel.gridY
        )
        graph.copy(nodes = graph.nodes.map { if (it.id == sel.id) clean else it })
    }
}

/**
 * Replaces the active Color/Photo node graph with a clean default single-node graph (`Ctrl+Home`), bypassing single-node lock checks.
 * アクティブなカラー／Photoノードグラフ全体を、初期状態の単一ノード構成へ完全リセットします（`Ctrl+Home`）。
 */
internal fun ResolveEditorialActions.resetAllGradesAndNodesImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    mutateActiveColorNodeGraph(
        state = state,
        controller = controller,
        banner = "Reset All Grades and Nodes",
        checkSelectedNodeLock = false
    ) {
        ColorNodeGraph.defaultSingleNode()
    }
}

/**
 * Captures a `GalleryStill` (`Ctrl+Alt+G`) containing the effective clip/timeline `ColorNodeGraph`
 * and a rendered 160x90 ARGB preview thumbnail at the current playhead frame.
 * 現在の再生ヘッド位置における実効ノードグラフと 160x90 プレビューサムネイルをキャプチャし、ギャラリーへスチル保存します（`Ctrl+Alt+G`）。
 */
internal fun ResolveEditorialActions.grabColorStillImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (controller is ResolveViewModelImpl) {
        controller.grabColorStillFromActiveViewer()
        return
    }
    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Grabbed Still to Gallery") { proj ->
        val tl = proj.activeTimeline
        val ph = tl?.playheadFrame ?: 0L
        val activeClip = tl?.clips
            ?.filter { it.trackType == TrackType.VIDEO && it.enabled && ph in it.recordStartFrame until it.recordEndFrame }
            ?.maxByOrNull { it.trackIndex }
            ?: tl?.clips?.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
            ?: tl?.clips?.firstOrNull { it.trackType == TrackType.VIDEO }
        val mediaItem = activeClip?.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
        val localFrame = activeClip?.let { (ph - it.recordStartFrame).coerceAtLeast(0L) } ?: 0L
        val graph = if (activeClip != null) {
            ColorGradingEngine.resolveEffectiveClipGrade(activeClip, mediaItem, localFrame).first
        } else {
            tl?.timelineNodeGraph ?: ColorNodeGraph.defaultSingleNode()
        }
        val fps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val srcOffset = activeClip?.computeSourceFrameAt(ph) ?: 0L
        val albumName = proj.galleryStills.lastOrNull { !it.isPowerGrade }?.albumName?.ifBlank { "Stills 1" } ?: "Stills 1"
        val countInAlbum = proj.galleryStills.count { it.albumName == albumName }
        val thumbW = 160
        val thumbH = 90
        val thumbPixels = runCatching {
            TimelineFrameCompositor.renderTimelineFrame(
                context = ResolveApplication.instance,
                project = proj,
                timeline = tl,
                frameIndex = ph,
                width = thumbW,
                height = thumbH,
                bypassColorAndFusion = false,
                customLuts = controller.customLuts,
                precision = DecodePrecision.FAST_SCRUB
            ).gradedPixels.toList()
        }.getOrElse {
            List(thumbW * thumbH) { 0xFF1E2228.toInt() }
        }
        val still = GalleryStill(
            id = "still_${UUID.randomUUID().toString().take(8)}",
            label = "1.1.${countInAlbum + 1}",
            timecode = TimecodeUtils.framesToTimecode(ph, fps, tl?.startTimecode ?: "01:00:00:00"),
            albumName = albumName,
            sourceMediaId = activeClip?.mediaPoolItemId,
            sourceFrameOffset = srcOffset,
            nodeGraph = graph,
            thumbWidth = thumbW,
            thumbHeight = thumbH,
            previewArgbThumb = thumbPixels
        )
        proj.copy(galleryStills = proj.galleryStills + still)
    }
}

/**
 * Evaluates the active `PhotoAlbum` filter criteria (Picks only, Hide Rejected, minimum stars, flag color,
 * clip color) and sort order (`FILE_NAME`, `DATE_ADDED`, `RATING`, `COLOR_TAG`, ascending/descending).
 * アクティブなPhotoアルバムのフィルタ条件（Pick/Reject・最低星数・フラグ・クリップ色）およびソート順を適用した表示対象写真リストを返します。
 */
internal fun ResolveEditorialActions.computeVisibleFilteredPhotosImpl(proj: ResolveProject): List<MediaPoolItem> {
    val mediaById = proj.mediaPool.associateBy { it.id }
    val album = proj.activePhotoAlbum
    if (album == null) {
        return proj.mediaPool.filter {
            it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
        }
    }
    val fc = album.filterCriteria
    val rawItems = album.photoMediaIds.distinct().mapNotNull { mediaById[it] }
        .filter { item ->
            if (!fc.enabled) true
            else {
                val passesPick = !fc.picksOnly || item.photoCullState == PhotoCullState.PICK
                val passesReject = !fc.hideRejected || item.photoCullState != PhotoCullState.REJECT
                val passesStars = item.photoRatingStars >= fc.minStars
                val passesFlag = fc.requiredFlagColor == null || fc.requiredFlagColor in item.flags
                val passesColor = fc.requiredClipColor == null || item.clipColor == fc.requiredClipColor
                passesPick && passesReject && passesStars && passesFlag && passesColor
            }
        }
    val sorted = when (album.sortOrder) {
        PhotoSortOrder.FILE_NAME -> rawItems.sortedBy { it.name.lowercase(Locale.US) }
        PhotoSortOrder.DATE_ADDED -> rawItems
        PhotoSortOrder.RATING -> rawItems.sortedWith(
            compareByDescending<MediaPoolItem> { it.photoRatingStars }
                .thenBy { it.name.lowercase(Locale.US) }
        )
        PhotoSortOrder.COLOR_TAG -> rawItems.sortedBy { it.clipColor }
    }
    return if (album.ascending) sorted else sorted.reversed()
}

/**
 * Copies the active `PhotoGradeVersion` of the focused photo into the workspace Photo grade clipboard (`Ctrl+C` on Photo page).
 * Photoページで選択中の写真からアクティブなグレードバージョンをクリップボードへコピーします（`Ctrl+C`）。
 */
internal fun ResolveEditorialActions.copyActivePhotoGradeImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val proj = state.activeProject
    val visible = computeVisibleFilteredPhotos(proj)
    val albumSelId = proj.activePhotoAlbum?.selectedPhotoMediaId
    val selectedPhoto = visible.firstOrNull { it.id == albumSelId }
        ?: visible.firstOrNull { it.id in state.selectedMediaPoolItemIds }
        ?: visible.firstOrNull()
        ?: proj.mediaPool.firstOrNull { it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO }
        ?: return
    val ver = selectedPhoto.photoVersions.getOrElse(
        selectedPhoto.activePhotoVersionIndex.coerceIn(0, (selectedPhoto.photoVersions.size - 1).coerceAtLeast(0))
    ) { PhotoGradeVersion(name = "Version 1") }
    controller.updateUi {
        it.copy(
            clipboardPhotoVersion = ver,
            clipboardPhotoRawExt = if (selectedPhoto.isRawStill) "RAW" else "RGB",
            statusBannerMessage = "Copied Grade '${ver.name}' from '${selectedPhoto.name}'"
        )
    }
}

/**
 * Pastes the clipboard `PhotoGradeVersion` onto all selected visible photos (`Ctrl+V` on Photo page),
 * remapping node/connection UUIDs, syncing adjustments to Node 1, and only applying RAW settings to RAW targets.
 * クリップボードのPhotoグレードを選択中の表示写真へ貼り付けます（ノードUUIDの再採番・Node 1同期を行い、RAW設定はRAW素材にのみ適用）。
 */
internal fun ResolveEditorialActions.pasteClipboardPhotoGradeImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val donorVer = state.clipboardPhotoVersion ?: return
    val proj = state.activeProject
    val visible = computeVisibleFilteredPhotos(proj)
    val visibleIds = visible.map { it.id }.toSet()
    val albumSelId = proj.activePhotoAlbum?.selectedPhotoMediaId
    val activePhotoId = visible.firstOrNull { it.id == albumSelId }?.id
        ?: visible.firstOrNull { it.id in state.selectedMediaPoolItemIds }?.id
        ?: visible.firstOrNull()?.id
        ?: return
    val targetIds = state.selectedMediaPoolItemIds.filter { it in visibleIds }.toSet()
        .ifEmpty { setOf(activePhotoId) }

    controller.mutateProject(
        UndoStackDomain.COLOR_AND_PHOTO,
        "Pasted Photo Grade '${donorVer.name}' to ${targetIds.size} photo(s)"
    ) { p ->
        p.copy(
            mediaPool = p.mediaPool.map { item ->
                if (item.id !in targetIds) item
                else {
                    val versions = item.photoVersions.ifEmpty { listOf(PhotoGradeVersion(name = "Version 1")) }.toMutableList()
                    val idx = item.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
                    val curVer = versions[idx]
                    val donorBase = donorVer.nodeGraph.let {
                        if (it.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else it
                    }
                    val idMap = HashMap<String, String>(donorBase.nodes.size)
                    val clonedNodes = donorBase.nodes.map { n ->
                        val nid = "node_${UUID.randomUUID().toString().take(6)}"
                        idMap[n.id] = nid
                        n.copy(id = nid)
                    }
                    val syncedNode1 = ColorGradingEngine.syncPhotoAdjustmentsToNode1(
                        adjustments = donorVer.adjustments,
                        baseNode = clonedNodes.first()
                    )
                    val clonedGraph = donorBase.copy(
                        nodes = listOf(syncedNode1) + clonedNodes.drop(1),
                        connections = donorBase.connections.map { conn ->
                            conn.copy(
                                id = "conn_${UUID.randomUUID().toString().take(6)}",
                                fromNodeId = idMap[conn.fromNodeId] ?: conn.fromNodeId,
                                toNodeId = idMap[conn.toNodeId] ?: conn.toNodeId
                            )
                        },
                        selectedNodeId = idMap[donorBase.selectedNodeId] ?: syncedNode1.id
                    )
                    versions[idx] = curVer.copy(
                        rawSettings = if (item.isRawStill) donorVer.rawSettings else curVer.rawSettings,
                        sourceLookEnabled = donorVer.sourceLookEnabled,
                        sourceLook = donorVer.sourceLook,
                        sourceLookIntensity = donorVer.sourceLookIntensity,
                        adjustments = donorVer.adjustments,
                        nodeGraph = clonedGraph,
                        appliedEffects = donorVer.appliedEffects
                    )
                    item.copy(photoVersions = versions, activePhotoVersionIndex = idx)
                }
            }
        )
    }
}

/**
 * Updates star ratings (`0..5`) and/or Pick/Neutral/Reject cull flags (`P`/`U`/`X`) on selected visible photos.
 * 選択中の表示写真に対して、星レーティング（`0..5`）およびセレクト／ニュートラル／リジェクト判定（`P`/`U`/`X`）を一括更新します。
 */
internal fun ResolveEditorialActions.setPhotoRatingOrCullImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    stars: Int? = null,
    toggleCull: PhotoCullState? = null,
    explicitCull: PhotoCullState? = null
) {
    val proj = state.activeProject
    val visiblePhotos = computeVisibleFilteredPhotos(proj)
    if (visiblePhotos.isEmpty()) return
    val visibleIdSet = visiblePhotos.map { it.id }.toSet()
    val activePhotoId = proj.activePhotoAlbum?.selectedPhotoMediaId?.takeIf { it in visibleIdSet }
        ?: state.selectedMediaPoolItemIds.firstOrNull { it in visibleIdSet }
        ?: visiblePhotos.first().id
    val targetIds = state.selectedMediaPoolItemIds.filter { it in visibleIdSet }.toSet()
        .ifEmpty { setOf(activePhotoId) }

    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Updated Photo Rating / Flag") { p ->
        p.copy(
            mediaPool = p.mediaPool.map { item ->
                if (item.id !in targetIds) item
                else item.copy(
                    photoRatingStars = stars ?: item.photoRatingStars,
                    photoCullState = when {
                        explicitCull != null -> explicitCull
                        toggleCull != null -> if (item.photoCullState == toggleCull) PhotoCullState.NEUTRAL else toggleCull
                        else -> item.photoCullState
                    }
                )
            }
        )
    }
}

/**
 * Steps active photo selection backward or forward (`Left` / `Right` on Photo page) within the filtered album order.
 * フィルタ適用後のアルバム並び順に沿って、選択中の写真を前後（`Left` / `Right`）へステップ移動します。
 */
internal fun ResolveEditorialActions.stepPhotoSelectionImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    delta: Int
) {
    if (delta == 0) return
    val proj = state.activeProject
    val album = proj.activePhotoAlbum
    val orderedPhotos = computeVisibleFilteredPhotos(proj)
    if (orderedPhotos.isEmpty()) return

    val currentId = album?.selectedPhotoMediaId?.takeIf { id -> orderedPhotos.any { it.id == id } }
        ?: state.selectedMediaPoolItemIds.firstOrNull { id -> orderedPhotos.any { it.id == id } }
        ?: orderedPhotos.first().id
    val curIdx = orderedPhotos.indexOfFirst { it.id == currentId }.let { if (it < 0) 0 else it }
    val nextIdx = (curIdx + delta).coerceIn(0, orderedPhotos.lastIndex)
    val nextPhoto = orderedPhotos[nextIdx]

    if (album != null && album.selectedPhotoMediaId != nextPhoto.id) {
        controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, null) { p ->
            p.copy(
                photoAlbums = p.photoAlbums.map { a ->
                    if (a.id == album.id) a.copy(selectedPhotoMediaId = nextPhoto.id) else a
                }
            )
        }
    }
    controller.updateUi {
        it.copy(
            selectedMediaPoolItemIds = setOf(nextPhoto.id),
            sourceViewerMediaId = nextPhoto.id
        )
    }
}

/**
 * Delegates to [FusionFlowEngine.resolveActiveFusionClip] to identify the timeline clip currently targeted by the VFX page.
 * VFXページで現在編集対象となっているタイムラインクリップを [FusionFlowEngine.resolveActiveFusionClip] により特定します。
 */
internal fun ResolveEditorialActions.resolveActiveFusionClipImpl(state: ResolveWorkspaceState, tl: TimelineModel): TimelineClip? =
    FusionFlowEngine.resolveActiveFusionClip(tl, state.selectedTimelineClipIds)

/**
 * Toggles assignment of the selected VFX node to Viewer 1 (`1`) or Viewer 2 (`2`).
 * 選択中のVFXノードのビューア1（`1` キー）またはビューア2（`2` キー）への表示割り当てを切り替えます。
 */
internal fun ResolveEditorialActions.toggleFusionViewerAssignmentImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    viewerSlot: Int
) {
    val tl = state.activeProject.activeTimeline ?: return
    val clip = resolveActiveFusionClip(state, tl) ?: return
    val selId = clip.fusionComposition.selectedNodeId
        ?: clip.fusionComposition.nodes.firstOrNull()?.id
        ?: return
    controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Assigned node to VFX Viewer $viewerSlot") { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { c ->
                if (c.id != clip.id) c
                else {
                    val comp = c.fusionComposition
                    val nextComp = if (viewerSlot == 1) {
                        comp.copy(viewer1NodeId = if (comp.viewer1NodeId == selId) null else selId)
                    } else {
                        comp.copy(viewer2NodeId = if (comp.viewer2NodeId == selId) null else selId)
                    }
                    c.copy(fusionComposition = nextComp)
                }
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Toggles pass-through (`enabled` flag, `Ctrl+P` / `Ctrl+D`) on the selected VFX node (excluding `MEDIA_OUT`).
 * 選択中のVFXノード（`MEDIA_OUT` を除く）のパススルー（有効／無効）状態を切り替えます（`Ctrl+P` / `Ctrl+D`）。
 */
internal fun ResolveEditorialActions.toggleFusionNodePassThroughImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val clip = resolveActiveFusionClip(state, tl) ?: return
    val selId = clip.fusionComposition.selectedNodeId ?: return
    val selNode = clip.fusionComposition.nodes.firstOrNull { it.id == selId } ?: return
    if (selNode.type == FusionNodeType.MEDIA_OUT) return
    controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Toggled Pass-Through on '${selNode.name}'") { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { c ->
                if (c.id != clip.id) c
                else {
                    val comp = c.fusionComposition
                    c.copy(
                        fusionComposition = comp.copy(
                            nodes = comp.nodes.map { n ->
                                if (n.id == selId) n.copy(enabled = !n.enabled) else n
                            }
                        )
                    )
                }
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Deletes the selected VFX node (`Backspace` / `Delete` on VFX page) if unlocked and not a protected
 * root endpoint (`mediain1` / `mediaout1` / `MEDIA_OUT`), resyncing `Text+` clip properties if needed.
 * ロックされておらず入出力終端（`mediain1` / `mediaout1`）ではない選択VFXノードを削除し、`Text+` クリップの場合はプロパティを再同期します。
 */
internal fun ResolveEditorialActions.deleteSelectedFusionNodeImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val clip = resolveActiveFusionClip(state, tl) ?: return
    val comp = clip.fusionComposition
    val selId = comp.selectedNodeId ?: return
    val selNode = comp.nodes.firstOrNull { it.id == selId } ?: return
    if (selNode.isLocked) {
        controller.updateUi { it.copy(statusBannerMessage = "Node '${selNode.name}' is locked") }
        return
    }
    if (selId == "mediain1" || selId == "mediaout1" || selNode.type == FusionNodeType.MEDIA_OUT) {
        return
    }
    controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Deleted VFX node '${selNode.name}'") { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val resH = proj.settings.timelineResolutionHeight.coerceAtLeast(1)
        val resW = proj.settings.timelineResolutionWidth.coerceAtLeast(1)
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { c ->
                if (c.id == clip.id) {
                    val nextComp = FusionFlowEngine.deleteNode(c.fusionComposition, selId)
                    val nextProps = if (c.generatorType.equals("Text+", ignoreCase = true)) {
                        FusionFlowEngine.syncFusionTextPlusToClipProps(nextComp, c.properties, resH, resW)
                    } else {
                        c.properties
                    }
                    c.copy(fusionComposition = nextComp, properties = nextProps)
                } else c
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Applies an updated [ColorNodeGraph] to [clip], keeping `extraGradeVersions` (for named versions) and
 * any active `colorKeyframes` at [playheadFrame] synchronized.
 * 更新された [ColorNodeGraph] をクリップへ反映し、名前付きグレードバージョン辞書および再生ヘッド位置のカラーキーフレームを同期更新します。
 */
internal fun ResolveEditorialActions.applySyncedGraphToClip(
    clip: TimelineClip,
    nextG: ColorNodeGraph,
    playheadFrame: Long
): TimelineClip {
    val nextExtra = if (clip.activeGradeVersionName.isNotBlank()) {
        clip.extraGradeVersions + (clip.activeGradeVersionName to nextG)
    } else {
        clip.extraGradeVersions
    }
    val nextKeyframes = if (clip.colorKeyframes.isEmpty()) {
        emptyList()
    } else {
        val localFrame = (playheadFrame - clip.recordStartFrame)
            .coerceIn(0L, (clip.durationFrames - 1L).coerceAtLeast(0L))
        val existingIdx = clip.colorKeyframes.indexOfFirst { it.localFrameOffset == localFrame }
        if (existingIdx >= 0) {
            clip.colorKeyframes.mapIndexed { idx, kf ->
                if (idx == existingIdx) kf.copy(graph = nextG) else kf
            }
        } else {
            val dyn = clip.colorKeyframes.lastOrNull()?.isDynamic ?: true
            (clip.colorKeyframes + ColorKeyframeSnapshot(
                localFrameOffset = localFrame,
                isDynamic = dyn,
                graph = nextG,
                inputSizing = clip.inputSizing
            )).sortedBy { it.localFrameOffset }
        }
    }
    return clip.copy(
        colorNodeGraph = nextG,
        extraGradeVersions = nextExtra,
        colorKeyframes = nextKeyframes
    )
}

/**
 * Unified mutator for the currently inspected Color or Photo node graph:
 * - Handles `PHOTO` active grade versions with bidirectional `PhotoAdjustments` <-> Node 1 sync.
 * - Handles `TIMELINE`, `GROUP_PRE_CLIP`, `GROUP_POST_CLIP`, and `CLIP` stacks (including Remote Grades
 *   on `MediaPoolItem.remoteColorNodeGraph` and multi-clip `colorRippleNodeChanges` propagation).
 *
 * 現在操作中のカラー／Photoノードグラフに対する統一変更ヘルパー。PhotoページのNode 1双方向同期、タイムライン／グループ前後／クリップ各階層、リモートグレード、および複数クリップへのリップル伝播を一括処理します。
 */
internal fun ResolveEditorialActions.mutateActiveColorNodeGraph(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    banner: String,
    checkSelectedNodeLock: Boolean = true,
    transform: (ColorNodeGraph) -> ColorNodeGraph
) {
    val snapProj = state.activeProject
    if (state.currentPage == ResolvePage.PHOTO) {
        val visible = computeVisibleFilteredPhotos(snapProj)
        val photoId = snapProj.activePhotoAlbum?.selectedPhotoMediaId
            ?: state.selectedMediaPoolItemIds.firstOrNull { sid -> visible.any { it.id == sid } }
            ?: visible.firstOrNull()?.id
            ?: state.selectedMediaPoolItemIds.firstOrNull()
            ?: return
        val targetPhoto = snapProj.mediaPool.firstOrNull { it.id == photoId } ?: return
        val curVer = targetPhoto.photoVersions.getOrElse(
            targetPhoto.activePhotoVersionIndex.coerceIn(0, (targetPhoto.photoVersions.size - 1).coerceAtLeast(0))
        ) { PhotoGradeVersion() }
        if (checkSelectedNodeLock &&
            curVer.nodeGraph.nodes.firstOrNull { it.id == curVer.nodeGraph.selectedNodeId }?.isLocked == true
        ) {
            controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
            return
        }
        controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, banner) { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { item ->
                    if (item.id != photoId) item
                    else {
                        val versions = item.photoVersions.ifEmpty { listOf(PhotoGradeVersion()) }
                        val idx = item.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
                        val updatedVers = versions.mapIndexed { i, ver ->
                            if (i != idx) ver else {
                                val baseG = ver.nodeGraph.let {
                                    if (it.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else it
                                }
                                val preSynced = ColorGradingEngine.syncPhotoAdjustmentsToNode1(
                                    ver.adjustments,
                                    baseG.nodes.first()
                                )
                                val nextG = transform(baseG.copy(nodes = listOf(preSynced) + baseG.nodes.drop(1)))
                                val node1 = nextG.nodes.firstOrNull { it.nodeNumber == 1 } ?: nextG.nodes.firstOrNull()
                                val nextAdj = if (node1 != null) {
                                    ColorGradingEngine.extractPhotoAdjustmentsFromNode1(node1).copy(
                                        enabled = ver.adjustments.enabled,
                                        autoBalanced = ver.adjustments.autoBalanced
                                    )
                                } else {
                                    ver.adjustments
                                }
                                ver.copy(adjustments = nextAdj, nodeGraph = nextG)
                            }
                        }
                        item.copy(photoVersions = updatedVers)
                    }
                }
            )
        }
        return
    }

    val tlSnap = snapProj.activeTimeline ?: return
    val phSnap = tlSnap.playheadFrame
    val snapClip = tlSnap.clips.firstOrNull {
        it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO &&
            it.enabled && phSnap in it.recordStartFrame until it.recordEndFrame
    } ?: tlSnap.clips.filter {
        it.trackType == TrackType.VIDEO && it.enabled && phSnap in it.recordStartFrame until it.recordEndFrame
    }.maxByOrNull { it.trackIndex }
        ?: tlSnap.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
        ?: tlSnap.clips.firstOrNull { it.trackType == TrackType.VIDEO }

    val effectiveStack = when {
        state.colorNodeStackLevel == ColorNodeStackLevel.TIMELINE -> ColorNodeStackLevel.TIMELINE
        snapClip == null -> ColorNodeStackLevel.TIMELINE
        (state.colorNodeStackLevel == ColorNodeStackLevel.GROUP_PRE_CLIP ||
            state.colorNodeStackLevel == ColorNodeStackLevel.GROUP_POST_CLIP) &&
            snapClip.colorGroupId != null &&
            snapProj.colorGroups.any { it.id == snapClip.colorGroupId } -> state.colorNodeStackLevel
        else -> ColorNodeStackLevel.CLIP
    }

    if (effectiveStack == ColorNodeStackLevel.CLIP && snapClip?.isNodeGraphLocked == true) {
        controller.updateUi { it.copy(statusBannerMessage = "Node graph is locked") }
        return
    }

    val activeInspectGraph: ColorNodeGraph? = when (effectiveStack) {
        ColorNodeStackLevel.TIMELINE -> tlSnap.timelineNodeGraph
        ColorNodeStackLevel.GROUP_PRE_CLIP -> snapProj.colorGroups.firstOrNull { it.id == snapClip?.colorGroupId }?.preClipGraph
        ColorNodeStackLevel.GROUP_POST_CLIP -> snapProj.colorGroups.firstOrNull { it.id == snapClip?.colorGroupId }?.postClipGraph
        ColorNodeStackLevel.CLIP -> {
            if (snapClip?.useRemoteGrades == true && snapClip.mediaPoolItemId != null) {
                snapProj.mediaPool.firstOrNull { it.id == snapClip.mediaPoolItemId }?.remoteColorNodeGraph
                    ?: snapClip.colorNodeGraph
            } else {
                snapClip?.colorNodeGraph
            }
        }
    }
    if (checkSelectedNodeLock &&
        activeInspectGraph?.nodes?.firstOrNull { it.id == activeInspectGraph.selectedNodeId }?.isLocked == true
    ) {
        controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
        return
    }

    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, banner) { proj ->
        val tl = proj.activeTimeline ?: return@mutateProject proj
        if (effectiveStack == ColorNodeStackLevel.TIMELINE) {
            val updatedTl = tl.copy(timelineNodeGraph = transform(tl.timelineNodeGraph))
            return@mutateProject proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it })
        }
        val clip = snapClip?.let { sc -> tl.clips.firstOrNull { it.id == sc.id } } ?: return@mutateProject proj
        if (effectiveStack == ColorNodeStackLevel.GROUP_PRE_CLIP ||
            effectiveStack == ColorNodeStackLevel.GROUP_POST_CLIP
        ) {
            return@mutateProject proj.copy(
                colorGroups = proj.colorGroups.map { grp ->
                    if (grp.id != clip.colorGroupId) grp
                    else if (effectiveStack == ColorNodeStackLevel.GROUP_PRE_CLIP) {
                        grp.copy(preClipGraph = transform(grp.preClipGraph))
                    } else {
                        grp.copy(postClipGraph = transform(grp.postClipGraph))
                    }
                }
            )
        }

        if (clip.isNodeGraphLocked) return@mutateProject proj
        val remoteUpdates = LinkedHashMap<String, ColorNodeGraph>()
        val baseGraph = if (clip.useRemoteGrades && clip.mediaPoolItemId != null) {
            proj.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }?.remoteColorNodeGraph ?: clip.colorNodeGraph
        } else {
            clip.colorNodeGraph
        }
        val nextPrimary = transform(baseGraph)
        if (clip.useRemoteGrades && clip.mediaPoolItemId != null) {
            remoteUpdates[clip.mediaPoolItemId] = nextPrimary
        }
        val rippleIds = if (state.colorRippleNodeChanges && state.selectedTimelineClipIds.size > 1) {
            state.selectedTimelineClipIds - clip.id
        } else {
            emptySet()
        }

        val updatedTl = tl.copy(
            clips = tl.clips.map { c ->
                when {
                    c.id == clip.id -> applySyncedGraphToClip(c, nextPrimary, tl.playheadFrame)
                    c.id in rippleIds && c.trackType == TrackType.VIDEO && !c.isNodeGraphLocked -> {
                        val cBase = if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                            remoteUpdates[c.mediaPoolItemId]
                                ?: proj.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }?.remoteColorNodeGraph
                                ?: c.colorNodeGraph
                        } else {
                            c.colorNodeGraph
                        }
                        val nodeLocked = checkSelectedNodeLock &&
                            cBase.nodes.firstOrNull { it.id == cBase.selectedNodeId }?.isLocked == true
                        if (nodeLocked) c else {
                            val cNext = transform(cBase)
                            if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                                remoteUpdates[c.mediaPoolItemId] = cNext
                            }
                            applySyncedGraphToClip(c, cNext, tl.playheadFrame)
                        }
                    }
                    c.useRemoteGrades && c.mediaPoolItemId != null && remoteUpdates.containsKey(c.mediaPoolItemId) ->
                        c.copy(colorNodeGraph = remoteUpdates.getValue(c.mediaPoolItemId))
                    else -> c
                }
            }
        )
        val updatedPool = if (remoteUpdates.isEmpty()) {
            proj.mediaPool
        } else {
            proj.mediaPool.map { item ->
                remoteUpdates[item.id]?.let { rg -> item.copy(remoteColorNodeGraph = rg) } ?: item
            }
        }
        proj.copy(
            timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it },
            mediaPool = updatedPool
        )
    }
}

/**
 * Decodes 192x108 fast-scrub frames for all unlocked selected video clips (transforming into timeline
 * working color space when color-managed) and applies [ColorGradingEngine.computeAutoColorNode] in batch.
 * 選択されたロック解除済みビデオクリップ群から 192x108 フレームをデコード（カラーマネジメント時は作業色空間へ変換）し、自動カラーバランスを一括適用します。
 */
internal fun ResolveEditorialActions.autoBalanceSelectedClipsImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    if (state.currentPage == ResolvePage.PHOTO) {
        controller.autoColorBalanceActiveClip()
        return
    }
    val proj = state.activeProject
    val tl = proj.activeTimeline ?: return
    val targets = tl.clips.filter { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
        .ifEmpty {
            listOfNotNull(
                tl.clips.filter {
                    it.trackType == TrackType.VIDEO && it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame
                }.maxByOrNull { it.trackIndex }
                    ?: tl.clips.firstOrNull { it.trackType == TrackType.VIDEO }
            )
        }
    if (targets.isEmpty()) return
    val unlockedTargets = targets.filterNot { it.isNodeGraphLocked }
    if (unlockedTargets.isEmpty()) {
        controller.updateUi { it.copy(statusBannerMessage = "Node graph is locked") }
        return
    }

    val w = 192
    val h = 108
    val ctx = ResolveApplication.instance
    val isColorManaged = proj.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB
    val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(proj.settings)
    val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(proj.settings)

    val decodedByClipId = LinkedHashMap<String, IntArray>(unlockedTargets.size)
    for (clip in unlockedTargets) {
        val mediaItem = clip.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
        val localOff = (tl.playheadFrame - clip.recordStartFrame)
            .coerceIn(0L, (clip.durationFrames - 1L).coerceAtLeast(0L))
        val srcFrame = (clip.sourceStartFrame + localOff).coerceAtLeast(0L)
        var px = if (mediaItem != null && mediaItem.linkedTimelineId == null && clip.generatorType == null) {
            RealMediaDecoder.decodeFramePixels(
                context = ctx,
                item = mediaItem,
                frameIndex = srcFrame,
                width = w,
                height = h,
                scalingPreset = proj.settings.inputMismatchBehavior,
                precision = DecodePrecision.FAST_SCRUB,
                mediaPool = proj.mediaPool
            )
        } else {
            val probeF = tl.playheadFrame.coerceIn(clip.recordStartFrame, (clip.recordEndFrame - 1L).coerceAtLeast(clip.recordStartFrame))
            TimelineFrameCompositor.renderTimelineFrame(
                context = ctx,
                project = proj,
                timeline = tl,
                frameIndex = probeF,
                width = w,
                height = h,
                bypassColorAndFusion = true,
                precision = DecodePrecision.FAST_SCRUB
            ).gradedPixels
        }
        if (isColorManaged && mediaItem != null &&
            (mediaItem.inputColorSpace != tlSpace || mediaItem.inputGamma != tlGamma)
        ) {
            px = ColorGradingEngine.transformPixelBufferColorSpace(
                pixels = px,
                width = w,
                height = h,
                inSpace = mediaItem.inputColorSpace,
                inGamma = mediaItem.inputGamma,
                outSpace = tlSpace,
                outGamma = tlGamma
            )
        }
        decodedByClipId[clip.id] = px
    }

    controller.mutateProject(
        UndoStackDomain.COLOR_AND_PHOTO,
        "Applied Auto Color Balance to ${unlockedTargets.size} clip(s)"
    ) { p ->
        val curTl = p.activeTimeline ?: return@mutateProject p
        val remoteUpdates = LinkedHashMap<String, ColorNodeGraph>()
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { c ->
                val px = decodedByClipId[c.id] ?: return@map c
                if (c.isNodeGraphLocked) return@map c
                val g = if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                    remoteUpdates[c.mediaPoolItemId]
                        ?: p.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }?.remoteColorNodeGraph
                        ?: c.colorNodeGraph
                } else {
                    c.colorNodeGraph
                }
                val targetNode = g.nodes.firstOrNull { it.id == g.selectedNodeId } ?: g.nodes.firstOrNull()
                    ?: return@map c
                if (targetNode.isLocked) return@map c
                val balanced = ColorGradingEngine.computeAutoColorNode(px, w, h, targetNode)
                val nextG = g.copy(nodes = g.nodes.map { n -> if (n.id == balanced.id) balanced else n })
                if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                    remoteUpdates[c.mediaPoolItemId] = nextG
                }
                applySyncedGraphToClip(c, nextG, curTl.playheadFrame)
            }
        )
        val updatedPool = if (remoteUpdates.isEmpty()) {
            p.mediaPool
        } else {
            p.mediaPool.map { item ->
                remoteUpdates[item.id]?.let { rg -> item.copy(remoteColorNodeGraph = rg) } ?: item
            }
        }
        p.copy(
            timelines = p.timelines.map { if (it.id == curTl.id) updatedTl else it },
            mediaPool = updatedPool
        )
    }
}

/**
 * Snaps all nodes in the active VFX composition onto a clean 40px grid, resolving collisions horizontally.
 * アクティブなVFXコンポジション内の全ノードを40pxグリッドへスナップ整列し、座標重複時は水平方向へ自動オフセットします。
 */
internal fun ResolveEditorialActions.arrangeFusionToolsToGridImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val clip = resolveActiveFusionClip(state, tl) ?: return
    controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Arranged VFX Tools to Grid (40px)") { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { c ->
                if (c.id != clip.id) c
                else {
                    val occupied = HashSet<Pair<Int, Int>>()
                    val snappedNodes = c.fusionComposition.nodes.map { n ->
                        var gx = ((n.gridX / 40f).toInt() * 40).coerceAtLeast(40)
                        val gy = ((n.gridY / 40f).toInt() * 40).coerceAtLeast(40)
                        while (!occupied.add(gx to gy)) {
                            gx += 120
                        }
                        n.copy(gridX = gx.toFloat(), gridY = gy.toFloat())
                    }
                    c.copy(fusionComposition = c.fusionComposition.copy(nodes = snappedNodes))
                }
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Computes longest-path DAG topological depths via Kahn's BFS algorithm and arranges VFX nodes into
 * clean left-to-right flow columns (`160px` column pitch, `88px` row pitch).
 * Kahn法（BFSトポロジカル走査）でパイプ接続の深さを算出し、VFXノードを左から右への整然としたフロー列へ自動配置します。
 */
internal fun ResolveEditorialActions.arrangeFusionToolsToConnectedImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val tl = state.activeProject.activeTimeline ?: return
    val clip = resolveActiveFusionClip(state, tl) ?: return
    controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Arranged VFX Tools to Connected Flow") { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { c ->
                if (c.id != clip.id) c
                else {
                    val comp = c.fusionComposition
                    val depths = HashMap<String, Int>()
                    val inDegree = comp.nodes.associate { it.id to 0 }.toMutableMap()
                    comp.pipes.forEach { p ->
                        if (p.fromNodeId in inDegree && p.toNodeId in inDegree) {
                            inDegree[p.toNodeId] = (inDegree[p.toNodeId] ?: 0) + 1
                        }
                    }
                    val queue = ArrayDeque<String>()
                    comp.nodes.forEach { n ->
                        if ((inDegree[n.id] ?: 0) == 0) {
                            depths[n.id] = 0
                            queue.addLast(n.id)
                        }
                    }
                    while (queue.isNotEmpty()) {
                        val u = queue.removeFirst()
                        val dU = depths[u] ?: 0
                        comp.pipes.filter { it.fromNodeId == u }.forEach { edge ->
                            val v = edge.toNodeId
                            depths[v] = maxOf(depths[v] ?: 0, dU + 1)
                            val nextDeg = (inDegree[v] ?: 1) - 1
                            inDegree[v] = nextDeg
                            if (nextDeg <= 0) queue.addLast(v)
                        }
                    }
                    val rowCountByDepth = HashMap<Int, Int>()
                    val arrangedNodes = comp.nodes.map { n ->
                        val col = depths[n.id] ?: if (n.type == FusionNodeType.MEDIA_OUT) 3 else 1
                        val row = rowCountByDepth[col] ?: 0
                        rowCountByDepth[col] = row + 1
                        n.copy(
                            gridX = 100f + col * 160f,
                            gridY = 120f + row * 88f
                        )
                    }
                    c.copy(fusionComposition = comp.copy(nodes = arrangedNodes))
                }
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Evaluates all enabled `FusionNodeType.SAVER` nodes (or a specific [targetSaverNodeId]) at frame-accurate
 * precision and writes PNG/JPEG/WebP images to disk (with automatic 32-bit `.bmp` fallback in headless environments).
 * 有効なすべてのVFX `SAVER` ノード（または指定IDのSaver）をフレーム精度で評価し、PNG/JPEG/WebP画像（ヘッドレス環境では32bit BMPへ自動フォールバック）として書き出します。
 */
internal fun ResolveEditorialActions.renderAllFusionSaversImpl(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    targetSaverNodeId: String? = null
): File? {
    val proj = state.activeProject
    val tl = proj.activeTimeline
    val activeClip = FusionFlowEngine.resolveActiveFusionClip(tl, state.selectedTimelineClipIds)

    val clipSaverPairs: List<Pair<TimelineClip, List<FusionNode>>> = if (targetSaverNodeId != null && activeClip != null) {
        val single = activeClip.fusionComposition.nodes.firstOrNull {
            it.id == targetSaverNodeId && it.type == FusionNodeType.SAVER
        }
        if (single != null) listOf(activeClip to listOf(single)) else emptyList()
    } else {
        val clipsWithSavers = tl?.clips?.filter { c ->
            c.fusionComposition.nodes.any { it.type == FusionNodeType.SAVER && it.enabled }
        }.orEmpty()
        when {
            clipsWithSavers.isNotEmpty() -> clipsWithSavers.map { c ->
                c to c.fusionComposition.nodes.filter { it.type == FusionNodeType.SAVER && it.enabled }
            }
            activeClip != null && activeClip.fusionComposition.nodes.any { it.type == FusionNodeType.SAVER } -> listOf(
                activeClip to activeClip.fusionComposition.nodes.filter { it.type == FusionNodeType.SAVER }
            )
            else -> emptyList()
        }
    }

    if (clipSaverPairs.isEmpty()) {
        controller.updateUi {
            it.copy(statusBannerMessage = "No active Saver [SV] nodes in VFX composition — add Insert Tool > Saver first")
        }
        return null
    }

    val projW = proj.settings.timelineResolutionWidth.coerceIn(16, 3840)
    val projH = proj.settings.timelineResolutionHeight.coerceIn(16, 3840)
    val effCtx = ResolveApplication.instance
    val exportsDir: File = (controller as? ResolveViewModelImpl)?.exportsDir
        ?: effCtx?.filesDir?.let { File(it, "exports").apply { mkdirs() } }
        ?: proj.deliverSettings.targetDirectory
            .takeIf { it.isNotBlank() && !it.startsWith("/storage/emulated") }
            ?.let { File(it).apply { mkdirs() } }
        ?: proj.settings.projectMediaLocation
            .takeIf { it.isNotBlank() && !it.startsWith("/storage/emulated") }
            ?.let { File(it, "exports").apply { mkdirs() } }
        ?: File(System.getProperty("java.io.tmpdir"), "resolve_exports").apply { mkdirs() }
    exportsDir.mkdirs()

    var evaluatedSaverCount = 0
    var lastSavedFile: File? = null

    for ((clip, savers) in clipSaverPairs) {
        val playhead = tl?.playheadFrame ?: clip.recordStartFrame
        val evalTlFrame = if (playhead in clip.recordStartFrame until clip.recordEndFrame) {
            playhead
        } else {
            clip.recordStartFrame
        }
        val clipDur = clip.durationFrames.coerceAtLeast(1L)
        val localFrame = (evalTlFrame - clip.recordStartFrame).coerceIn(0L, clipDur - 1L)
        val mediaItem = proj.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
        val comp = clip.fusionComposition
        val fetcher = TimelineFrameCompositor.buildFusionFrameFetcher(
            context = effCtx,
            project = proj,
            timeline = tl,
            hostClip = clip,
            mediaItem = mediaItem,
            timelineFrame = evalTlFrame,
            precision = DecodePrecision.FRAME_ACCURATE,
            customLuts = controller.customLuts
        )
        val mediaInPixels = when {
            tl != null && TimelineFrameCompositor.isAdjustmentClip(clip, mediaItem) ->
                TimelineFrameCompositor.renderUnderlyingTracksPixels(
                    context = effCtx,
                    project = proj,
                    timeline = tl,
                    belowTrackIndex = clip.trackIndex,
                    frameIndex = evalTlFrame,
                    width = projW,
                    height = projH,
                    precision = DecodePrecision.FRAME_ACCURATE,
                    customLuts = controller.customLuts
                )
            clip.generatorType.equals("Text+", ignoreCase = true) ||
                clip.generatorType.equals("VFX Composition", ignoreCase = true) ||
                clip.generatorType.equals("Node Composition", ignoreCase = true) ||
                clip.generatorType.equals("Fusion Composition", ignoreCase = true) ->
                IntArray(projW * projH)
            mediaItem?.linkedTimelineId != null &&
                comp.nodes.any { it.type == FusionNodeType.MEDIA_IN && it.layerTrackIndex != null } ->
                comp.nodes.firstOrNull { it.id == "mediain1" }?.let { fetcher(it, localFrame, projW, projH) }
                    ?: IntArray(projW * projH)
            else ->
                TimelineFrameCompositor.decodeSingleClipPreColorPixels(
                    context = effCtx,
                    project = proj,
                    timeline = tl,
                    clip = clip,
                    timelineFrame = evalTlFrame,
                    width = projW,
                    height = projH,
                    precision = DecodePrecision.FRAME_ACCURATE,
                    customLuts = controller.customLuts
                )
        }

        for (sv in savers) {
            val pixels = FusionFlowEngine.evaluateComposition(
                mediaInPixels = mediaInPixels,
                width = projW,
                height = projH,
                composition = comp,
                targetNodeId = sv.id,
                frameIndex = localFrame,
                totalDurationFrames = clipDur,
                frameFetcher = fetcher
            )
            val fmtUpper = sv.saverFormat.trim().uppercase(Locale.US)
            val (ext, compressFmt) = when (fmtUpper) {
                "JPG", "JPEG" -> "jpg" to Bitmap.CompressFormat.JPEG
                "WEBP" -> "webp" to @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                else -> "png" to Bitmap.CompressFormat.PNG
            }
            val targetFile = resolveSaverOutputFile(sv, clip, localFrame, ext, exportsDir)
            val writtenFile = writeSaverImageOrFallbackBmp(pixels, projW, projH, targetFile, compressFmt, exportsDir)
            lastSavedFile = writtenFile
            evaluatedSaverCount++
        }
    }

    val savedPathText = lastSavedFile?.absolutePath ?: exportsDir.absolutePath
    controller.updateUi {
        it.copy(statusBannerMessage = "Rendered $evaluatedSaverCount VFX Saver node(s) to $savedPathText")
    }
    return lastSavedFile
}

/**
 * Resolves a safe writable destination [File] for a VFX `SAVER` node, sanitizing relative or emulated paths into [exportsDir].
 * VFX `SAVER` ノードの書き出し先パスを検証・正規化し、安全な出力先 [File] を決定します。
 */
internal fun ResolveEditorialActions.resolveSaverOutputFile(
    saver: FusionNode,
    clip: TimelineClip,
    localFrame: Long,
    ext: String,
    exportsDir: File
): File {
    val rawPath = saver.saverPath.trim()
    if (rawPath.isNotBlank()) {
        val candidate = File(rawPath)
        if (candidate.isAbsolute && !rawPath.startsWith("/storage/emulated")) {
            val parent = candidate.parentFile
            if (parent != null && runCatching { parent.exists() || parent.mkdirs() }.getOrDefault(false)) {
                return if (candidate.extension.isBlank()) {
                    File(parent, "${candidate.name}.$ext")
                } else {
                    candidate
                }
            }
        }
        val cleanName = candidate.name.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { saver.name }
        val hasKnownExt = cleanName.substringAfterLast('.', "").lowercase(Locale.US) in setOf("png", "jpg", "jpeg", "webp", "bmp")
        return File(exportsDir, if (hasKnownExt) cleanName else "$cleanName.$ext")
    }
    val safeClip = clip.name.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "Clip" }
    val safeSaver = saver.name.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "Saver" }
    return File(exportsDir, "${safeClip}_${safeSaver}_${String.format(Locale.US, "%04d", localFrame)}.$ext")
}

/**
 * Compresses ARGB [pixels] via Android [Bitmap.compress], automatically falling back to [writeArgbAsBmp32]
 * when running under headless JVM unit tests where `Bitmap.createBitmap` returns null/stubbed output.
 * Android [Bitmap.compress] で画像を書き出し、ヘッドレスJVMテスト環境等で圧縮が無効な場合は純Kotlin製BMP書き出し（[writeArgbAsBmp32]）へフォールバックします。
 */
internal fun ResolveEditorialActions.writeSaverImageOrFallbackBmp(
    pixels: IntArray,
    w: Int,
    h: Int,
    targetFile: File,
    compressFmt: Bitmap.CompressFormat,
    exportsDir: File
): File {
    targetFile.parentFile?.mkdirs()
    var compressedOk = false
    try {
        val bmp: Bitmap? = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        if (bmp != null) {
            try {
                FileOutputStream(targetFile).use { fos ->
                    compressedOk = bmp.compress(compressFmt, 95, fos)
                }
                if (compressedOk && targetFile.length() <= 0L) {
                    compressedOk = false
                }
            } finally {
                runCatching { bmp.recycle() }
            }
        }
    } catch (_: Throwable) {
        compressedOk = false
    }
    if (compressedOk) {
        return targetFile
    }
    if (targetFile.exists() && targetFile.length() <= 0L) {
        runCatching { targetFile.delete() }
    }
    val bmpFile = if (targetFile.extension.equals("bmp", ignoreCase = true)) {
        targetFile
    } else {
        File(targetFile.parentFile ?: exportsDir, "${targetFile.nameWithoutExtension}.bmp")
    }
    writeArgbAsBmp32(bmpFile, pixels, w, h)
    return bmpFile
}

/**
 * Pure-Kotlin uncompressed 32-bit BGRA Windows V3 `.bmp` encoder (bottom-up scanlines, 54-byte header).
 * 純Kotlin実装の非圧縮32bit BGRA Windows V3 `.bmp` エンコーダ（54バイトヘッダ・ボトムアップ走査線出力）です。
 */
internal fun ResolveEditorialActions.writeArgbAsBmp32(outFile: File, pixels: IntArray, w: Int, h: Int) {
    outFile.parentFile?.mkdirs()
    val rowBytes = w * 4
    val imageBytes = rowBytes * h
    val fileSize = 54 + imageBytes
    val header = ByteArray(54)
    fun putIntLE(offset: Int, v: Int) {
        header[offset] = (v and 0xFF).toByte()
        header[offset + 1] = ((v ushr 8) and 0xFF).toByte()
        header[offset + 2] = ((v ushr 16) and 0xFF).toByte()
        header[offset + 3] = ((v ushr 24) and 0xFF).toByte()
    }
    fun putShortLE(offset: Int, v: Int) {
        header[offset] = (v and 0xFF).toByte()
        header[offset + 1] = ((v ushr 8) and 0xFF).toByte()
    }
    header[0] = 'B'.code.toByte()
    header[1] = 'M'.code.toByte()
    putIntLE(2, fileSize)
    putIntLE(6, 0)
    putIntLE(10, 54)
    putIntLE(14, 40)
    putIntLE(18, w)
    putIntLE(22, h)
    putShortLE(26, 1)
    putShortLE(28, 32)
    putIntLE(30, 0)
    putIntLE(34, imageBytes)
    putIntLE(38, 2835)
    putIntLE(42, 2835)
    putIntLE(46, 0)
    putIntLE(50, 0)

    BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
        bos.write(header)
        val rowBuf = ByteArray(rowBytes)
        for (y in (h - 1) downTo 0) {
            val srcRow = y * w
            var bi = 0
            for (x in 0 until w) {
                val idx = srcRow + x
                val argb = if (idx in pixels.indices) pixels[idx] else 0xFF000000.toInt()
                rowBuf[bi] = (argb and 0xFF).toByte()
                rowBuf[bi + 1] = ((argb ushr 8) and 0xFF).toByte()
                rowBuf[bi + 2] = ((argb ushr 16) and 0xFF).toByte()
                rowBuf[bi + 3] = ((argb ushr 24) and 0xFF).toByte()
                bi += 4
            }
            bos.write(rowBuf)
        }
        bos.flush()
    }
}

/**
 * Cycles `selectedNodeId` to the previous or next node ordered by `nodeNumber` (wrapping modulo graph size).
 * ノード番号順に沿って、前または次のカラーノードへ選択対象を循環移動します。
 */
internal fun ResolveEditorialActions.selectAdjacentColorNodeImpl(state: ResolveWorkspaceState, controller: ResolveController, delta: Int) {
    mutateActiveColorNodeGraph(
        state = state,
        controller = controller,
        banner = if (delta >= 0) "Selected Next Color Node" else "Selected Previous Color Node"
    ) { graph ->
        val ordered = graph.nodes.sortedBy { it.nodeNumber }
        if (ordered.isEmpty()) graph
        else {
            val curIdx = ordered.indexOfFirst { it.id == graph.selectedNodeId }.let { if (it < 0) 0 else it }
            val nextIdx = (curIdx + delta).mod(ordered.size)
            graph.copy(selectedNodeId = ordered[nextIdx].id)
        }
    }
}

/**
 * Copies the active node's grade from the playhead clip onto matching `nodeNumber` nodes across all
 * other currently selected timeline video clips.
 * 再生ヘッド下のクリップで選択中のノードのグレード値を、同時選択されている他のビデオクリップの対応ノード番号へ一括リップル反映します。
 */
internal fun ResolveEditorialActions.rippleNodeGradeToSelectedClipsImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    val proj = state.activeProject
    val tl = proj.activeTimeline ?: return
    val ph = tl.playheadFrame
    val sourceClip = tl.clips.filter { it.trackType == TrackType.VIDEO && it.enabled && ph in it.recordStartFrame until it.recordEndFrame }
        .maxByOrNull { it.trackIndex }
        ?: tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
        ?: return
    val sourceGraph = sourceClip.colorNodeGraph
    val sourceNode = sourceGraph.nodes.firstOrNull { it.id == sourceGraph.selectedNodeId }
        ?: sourceGraph.nodes.firstOrNull()
        ?: return

    val targetVideoIds = state.selectedTimelineClipIds
        .filter { id -> id != sourceClip.id && tl.clips.any { it.id == id && it.trackType == TrackType.VIDEO } }
        .toSet()

    if (targetVideoIds.isEmpty()) {
        controller.updateUi {
            it.copy(statusBannerMessage = "Select additional video clips on the timeline to Ripple Node ${sourceNode.nodeNumber} changes")
        }
        return
    }

    controller.mutateProject(
        UndoStackDomain.COLOR_AND_PHOTO,
        "Rippled Node ${sourceNode.nodeNumber} grade to ${targetVideoIds.size} selected clip(s)"
    ) { p ->
        val curTl = p.activeTimeline ?: return@mutateProject p
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { c ->
                if (c.id !in targetVideoIds) c
                else {
                    val g = c.colorNodeGraph
                    val matchId = g.nodes.firstOrNull { it.nodeNumber == sourceNode.nodeNumber }?.id
                        ?: g.nodes.firstOrNull()?.id
                    if (matchId == null) c
                    else {
                        val updatedNodes = g.nodes.map { tn ->
                            if (tn.id != matchId) tn
                            else sourceNode.copy(
                                id = tn.id,
                                nodeNumber = tn.nodeNumber,
                                label = tn.label.ifBlank { sourceNode.label },
                                type = tn.type,
                                gridX = tn.gridX,
                                gridY = tn.gridY
                            )
                        }
                        c.copy(colorNodeGraph = g.copy(nodes = updatedNodes))
                    }
                }
            }
        )
        p.copy(timelines = p.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

/**
 * Resets primary/curve/qualifier/window adjustments on every node in the active graph while preserving
 * the multi-node topology, labels, splitter/combiner modes, and pipe connections.
 * ノードグラフの接続構造・ラベル・コンバイナ／レイヤーモードを保持したまま、全ノードのグレーディング調整値のみを一括初期化します。
 */
internal fun ResolveEditorialActions.resetColorNodesKeepStructureImpl(state: ResolveWorkspaceState, controller: ResolveController) {
    mutateActiveColorNodeGraph(
        state = state,
        controller = controller,
        banner = "Reset Node Grades (Kept Node Graph Structure)"
    ) { graph ->
        graph.copy(
            nodes = graph.nodes.map { n ->
                ColorNode(
                    id = n.id,
                    nodeNumber = n.nodeNumber,
                    label = n.label,
                    nodeColor = n.nodeColor,
                    type = n.type,
                    enabled = n.enabled,
                    gridX = n.gridX,
                    gridY = n.gridY,
                    splitterMode = n.splitterMode,
                    keyMixerMode = n.keyMixerMode,
                    layerCompositeMode = n.layerCompositeMode
                )
            }
        )
    }
}
