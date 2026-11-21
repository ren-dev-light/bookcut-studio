/*
 * BookCut Studio — 4-Level Color & Photo Node Graph, Versions, Memories, LUTs & Auto Match
 * (core/state/ResolveViewModelColorGrading.kt)
 *
 * [English]
 * Orchestrates Color Page and Photo Page grading operations across all 4 stack tiers
 * (`Group Pre-Clip`, `Clip` / Remote Grades, `Group Post-Clip`, `Timeline`), including node
 * insertion/toggling/bypass, Ripple Node Changes, local/remote Grade Versions, A–H Color Memories,
 * Printer Lights hotkeys, Gallery Still capture, `.cube` 3D LUT generation, Auto Color Balance,
 * and Reference Still / Clip Shot Matching.
 *
 * Grading Invariants:
 * 1. Lock &Keyframe Respect: `mutateActiveColorGraph` enforces node and clip graph locks, updates
 *    photo primary adjustments <-> Node 1 bi-directionally on the Photo Page, and writes snapshots
 *    into active Color Keyframes when dynamic keyframing is enabled on a clip.
 * 2. Color-Managed Analysis: Auto Color Balance and Shot Match evaluate input frames after applying
 *    any active color-management IDT into working space so corrections stay Exposure/Gamut accurate.
 *
 * [日本語]
 * Color ページ（Group Pre-Clip・Clip / リモートグレード・Group Post-Clip・Timeline の4階層）および
 * Photo ページのノードグラフ編集、ノード追加/無効化、リップル変更、グレードバージョン管理、A〜H カラーメモリ、
 * プリンターライト操作、ギャラリースチル保存、`.cube` 3D LUT 書き出し、自動カラーバランス、および
 * ショットマッチを統括します。
 *
 * グレーディングの不変条件:
 * 1. ノードロック・キーフレーム整合: `mutateActiveColorGraph` はノード/グラフロックを厳守し、Photo ページでは
 *    Node 1 とプライマリ現像パラメータを双方向同期、タイムラインクリップではカラーキーフレームへ自動反映します。
 * 2. カラーマネジメント空間での解析: 自動カラーバランスとショットマッチは IDT 変換後のワーキング色空間ピクセルを
 *    解析し、色空間設定に依存しない正確な補正値を算出します。
 */
package io.github.bookcut.studio.core.state

import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.color.CubeLutEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.color.ColorGraphMutations
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.update

internal fun ResolveViewModelImpl.resolveActivePhotoItem(
    state: ResolveWorkspaceState,
    proj: ResolveProject = state.activeProject
): MediaPoolItem? {
    val albumPhotoId = proj.activePhotoAlbum?.selectedPhotoMediaId
    return albumPhotoId?.let { aid -> proj.mediaPool.firstOrNull { it.id == aid } }
        ?: state.selectedMediaPoolItemIds.firstNotNullOfOrNull { sid ->
            proj.mediaPool.firstOrNull {
                it.id == sid && (it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO)
            }
        }
        ?: proj.mediaPool.firstOrNull {
            it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
        }
}

internal fun ResolveViewModelImpl.cloneColorGraphWithFreshIds(donor: ColorNodeGraph): ColorNodeGraph {
    if (donor.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
    val idRemap = HashMap<String, String>(donor.nodes.size)
    val clonedNodes = donor.nodes.map { n ->
        val freshId = "node_${UUID.randomUUID().toString().take(6)}"
        idRemap[n.id] = freshId
        n.copy(id = freshId)
    }
    val clonedConns = donor.connections.map { conn ->
        conn.copy(
            id = "conn_${UUID.randomUUID().toString().take(6)}",
            fromNodeId = idRemap[conn.fromNodeId] ?: conn.fromNodeId,
            toNodeId = idRemap[conn.toNodeId] ?: conn.toNodeId
        )
    }
    val mappedSel = idRemap[donor.selectedNodeId] ?: clonedNodes.first().id
    return donor.copy(
        nodes = clonedNodes,
        connections = clonedConns,
        selectedNodeId = mappedSel
    )
}

internal fun ResolveViewModelImpl.syncPhotoVersionWithGraphMutation(
    ver: PhotoGradeVersion,
    transform: (ColorNodeGraph) -> ColorNodeGraph
): PhotoGradeVersion {
    val baseGraph = ver.nodeGraph.let {
        if (it.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else it
    }
    val preSyncedNode1 = ColorGradingEngine.syncPhotoAdjustmentsToNode1(
        adjustments = ver.adjustments,
        baseNode = baseGraph.nodes.first()
    )
    val preSyncedGraph = baseGraph.copy(nodes = listOf(preSyncedNode1) + baseGraph.nodes.drop(1))
    val nextGraph = transform(preSyncedGraph)
    val node1 = nextGraph.nodes.firstOrNull { it.nodeNumber == 1 } ?: nextGraph.nodes.firstOrNull()
    val nextAdj = if (node1 != null) {
        ColorGradingEngine.extractPhotoAdjustmentsFromNode1(node1).copy(
            enabled = ver.adjustments.enabled,
            autoBalanced = ver.adjustments.autoBalanced
        )
    } else {
        ver.adjustments
    }
    return ver.copy(
        adjustments = nextAdj,
        nodeGraph = nextGraph
    )
}

internal fun ResolveViewModelImpl.applyUpdatedGraphToTimelineClip(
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
 * Central Color & Photo node-graph mutator supporting Photo versions (with Node 1 <-> adjustments sync)
 * and all 4 timeline grading stack levels (`Group Pre-Clip`, `Clip`/Remote, `Group Post-Clip`, `Timeline`),
 * enforcing node/graph locks, Color Keyframes, and optional Ripple Node Changes.
 *
 * Color ページ（4階層ノードスタック・リモートグレード・リップル変更・カラーキーフレーム）および Photo ページ
 * （Node 1 と現像パラメータの双方向同期）のノードグラフ変更を一元的に適用する中核ミューテータです。
 */
internal fun ResolveViewModelImpl.mutateActiveColorGraph(
    bannerMessage: String,
    checkSelectedNodeLock: Boolean = true,
    rippleTransform: ((ColorNodeGraph) -> ColorNodeGraph)? = null,
    transform: (ColorNodeGraph) -> ColorNodeGraph
) {
    val cur = _uiState.value

    // 1. Photo Page Support: mutate active PhotoGradeVersion.nodeGraph and sync Node 1 <-> adjustments
    if (cur.currentPage == ResolvePage.PHOTO) {
        val activePhoto = resolveActivePhotoItem(cur) ?: return
        val verIdx = activePhoto.activePhotoVersionIndex
            .coerceIn(0, (activePhoto.photoVersions.size - 1).coerceAtLeast(0))
        val curVer = activePhoto.photoVersions.getOrElse(verIdx) { PhotoGradeVersion() }
        if (checkSelectedNodeLock &&
            curVer.nodeGraph.nodes.firstOrNull { it.id == curVer.nodeGraph.selectedNodeId }?.isLocked == true
        ) {
            _uiState.update { it.copy(statusBannerMessage = "Node is locked") }
            return
        }
        mutateProject(UndoStackDomain.COLOR_AND_PHOTO, bannerMessage) { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { m ->
                    if (m.id != activePhoto.id) m else {
                        val versions = m.photoVersions.ifEmpty { listOf(PhotoGradeVersion()) }
                        val idx = m.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
                        val updatedVer = syncPhotoVersionWithGraphMutation(versions[idx], transform)
                        m.copy(
                            photoVersions = versions.mapIndexed { i, v -> if (i == idx) updatedVer else v }
                        )
                    }
                }
            )
        }
        return
    }

    val tl = cur.activeProject.activeTimeline
    val targetClip = resolveActiveColorClip(cur)
    val groupId = targetClip?.colorGroupId
    val hasGroup = groupId != null && cur.activeProject.colorGroups.any { it.id == groupId }
    val effectiveLevel = when {
        cur.colorNodeStackLevel == ColorNodeStackLevel.TIMELINE -> ColorNodeStackLevel.TIMELINE
        targetClip == null -> ColorNodeStackLevel.TIMELINE
        cur.colorNodeStackLevel == ColorNodeStackLevel.GROUP_PRE_CLIP ->
            if (hasGroup) ColorNodeStackLevel.GROUP_PRE_CLIP else ColorNodeStackLevel.CLIP
        cur.colorNodeStackLevel == ColorNodeStackLevel.GROUP_POST_CLIP ->
            if (hasGroup) ColorNodeStackLevel.GROUP_POST_CLIP else ColorNodeStackLevel.CLIP
        else -> ColorNodeStackLevel.CLIP
    }

    // 2. Node & Graph Lock Enforcement
    if (effectiveLevel == ColorNodeStackLevel.CLIP && targetClip?.isNodeGraphLocked == true) {
        _uiState.update { it.copy(statusBannerMessage = "Node graph is locked") }
        return
    }

    val inspectedGraph: ColorNodeGraph? = when (effectiveLevel) {
        ColorNodeStackLevel.TIMELINE -> tl?.timelineNodeGraph
        ColorNodeStackLevel.GROUP_PRE_CLIP -> cur.activeProject.colorGroups.firstOrNull { it.id == groupId }?.preClipGraph
        ColorNodeStackLevel.GROUP_POST_CLIP -> cur.activeProject.colorGroups.firstOrNull { it.id == groupId }?.postClipGraph
        ColorNodeStackLevel.CLIP -> {
            if (targetClip?.useRemoteGrades == true && targetClip.mediaPoolItemId != null) {
                cur.activeProject.mediaPool.firstOrNull { it.id == targetClip.mediaPoolItemId }?.remoteColorNodeGraph
                    ?: targetClip.colorNodeGraph
            } else {
                targetClip?.colorNodeGraph
            }
        }
    }
    if (checkSelectedNodeLock &&
        inspectedGraph?.nodes?.firstOrNull { it.id == inspectedGraph.selectedNodeId }?.isLocked == true
    ) {
        _uiState.update { it.copy(statusBannerMessage = "Node is locked") }
        return
    }

    mutateProject(UndoStackDomain.COLOR_AND_PHOTO, bannerMessage) { proj ->
        if (tl == null) {
            val autoTl = TimelineModel(
                id = "tl_auto_1",
                name = "Timeline 1",
                timelineNodeGraph = transform(ColorNodeGraph.defaultSingleNode())
            )
            return@mutateProject proj.copy(
                timelines = proj.timelines + autoTl,
                activeTimelineId = autoTl.id
            )
        }
        when (effectiveLevel) {
            ColorNodeStackLevel.TIMELINE -> proj.copy(
                timelines = proj.timelines.map { t ->
                    if (t.id == tl.id) t.copy(timelineNodeGraph = transform(t.timelineNodeGraph)) else t
                }
            )
            ColorNodeStackLevel.GROUP_PRE_CLIP -> proj.copy(
                colorGroups = proj.colorGroups.map { g ->
                    if (g.id == groupId) g.copy(preClipGraph = transform(g.preClipGraph)) else g
                }
            )
            ColorNodeStackLevel.GROUP_POST_CLIP -> proj.copy(
                colorGroups = proj.colorGroups.map { g ->
                    if (g.id == groupId) g.copy(postClipGraph = transform(g.postClipGraph)) else g
                }
            )
            ColorNodeStackLevel.CLIP -> {
                val clipId = targetClip?.id ?: return@mutateProject proj
                val liveTl = proj.timelines.firstOrNull { it.id == tl.id } ?: return@mutateProject proj
                val livePrimary = liveTl.clips.firstOrNull { it.id == clipId } ?: return@mutateProject proj
                if (livePrimary.isNodeGraphLocked) return@mutateProject proj

                val remoteGraphUpdates = LinkedHashMap<String, ColorNodeGraph>()
                val primaryBase = if (livePrimary.useRemoteGrades && livePrimary.mediaPoolItemId != null) {
                    proj.mediaPool.firstOrNull { it.id == livePrimary.mediaPoolItemId }?.remoteColorNodeGraph
                        ?: livePrimary.colorNodeGraph
                } else {
                    livePrimary.colorNodeGraph
                }
                val primaryNext = transform(primaryBase)
                if (livePrimary.useRemoteGrades && livePrimary.mediaPoolItemId != null) {
                    remoteGraphUpdates[livePrimary.mediaPoolItemId] = primaryNext
                }

                val rippleIds = if (cur.colorRippleNodeChanges && cur.selectedTimelineClipIds.size > 1) {
                    cur.selectedTimelineClipIds - clipId
                } else {
                    emptySet()
                }
                val effectiveRippleFn = rippleTransform ?: transform

                val nextTimelines = proj.timelines.map { t ->
                    if (t.id != tl.id) t else t.copy(
                        clips = t.clips.map { clip ->
                            when {
                                clip.id == clipId -> {
                                    applyUpdatedGraphToTimelineClip(clip, primaryNext, t.playheadFrame)
                                }
                                clip.id in rippleIds && clip.trackType == TrackType.VIDEO && !clip.isNodeGraphLocked -> {
                                    val cBase = if (clip.useRemoteGrades && clip.mediaPoolItemId != null) {
                                        remoteGraphUpdates[clip.mediaPoolItemId]
                                            ?: proj.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }?.remoteColorNodeGraph
                                            ?: clip.colorNodeGraph
                                    } else {
                                        clip.colorNodeGraph
                                    }
                                    val nodeLocked = checkSelectedNodeLock &&
                                        cBase.nodes.firstOrNull { it.id == cBase.selectedNodeId }?.isLocked == true
                                    if (nodeLocked) {
                                        clip
                                    } else {
                                        val cNext = effectiveRippleFn(cBase)
                                        if (clip.useRemoteGrades && clip.mediaPoolItemId != null) {
                                            remoteGraphUpdates[clip.mediaPoolItemId] = cNext
                                        }
                                        applyUpdatedGraphToTimelineClip(clip, cNext, t.playheadFrame)
                                    }
                                }
                                clip.useRemoteGrades && clip.mediaPoolItemId != null &&
                                    remoteGraphUpdates.containsKey(clip.mediaPoolItemId) -> {
                                    clip.copy(colorNodeGraph = remoteGraphUpdates.getValue(clip.mediaPoolItemId))
                                }
                                else -> clip
                            }
                        }
                    )
                }
                val nextPool = if (remoteGraphUpdates.isEmpty()) {
                    proj.mediaPool
                } else {
                    proj.mediaPool.map { m ->
                        val rg = remoteGraphUpdates[m.id]
                        if (rg != null) m.copy(remoteColorNodeGraph = rg) else m
                    }
                }
                proj.copy(timelines = nextTimelines, mediaPool = nextPool)
            }
        }
    }
}

/**
 * Appends a new Color node ([nodeType]: Serial, Parallel, Layer, Outside, Splitter-Combiner, Key Mixer) to the active stack.
 * 現在アクティブなノードグラフ階層へ指定種別 ([nodeType]) の新規カラーノードを追加します。
 */
internal fun ResolveViewModelImpl.appendColorNodeToActiveClipImpl(nodeType: ColorNodeType) {
    mutateActiveColorGraph(
        bannerMessage = "Added ${nodeType.label} node (${nodeType.shortcutHint})",
        checkSelectedNodeLock = false
    ) { graph ->
        addNodeToColorGraph(graph, nodeType)
    }
}

internal fun ResolveViewModelImpl.appendSerialColorNodeWithWindowImpl(shape: PowerWindowShape) {
    val defaultPoints = if (shape == PowerWindowShape.POLYGON || shape == PowerWindowShape.CURVE) {
        listOf(
            CurveControlPoint(0.35f, 0.35f),
            CurveControlPoint(0.65f, 0.35f),
            CurveControlPoint(0.65f, 0.65f),
            CurveControlPoint(0.35f, 0.65f)
        )
    } else {
        emptyList()
    }
    mutateActiveColorGraph(
        bannerMessage = "Added Serial Node + ${shape.label} Window",
        checkSelectedNodeLock = false
    ) { graph ->
        val appended = ColorGraphMutations.addSerialNode(graph)
        val newId = appended.selectedNodeId
        appended.copy(
            nodes = appended.nodes.map { n ->
                if (n.id == newId) {
                    n.copy(
                        powerWindow = PowerWindowSpec(
                            enabled = true,
                            shape = shape,
                            points = defaultPoints
                        )
                    )
                } else n
            }
        )
    }
    _uiState.update {
        it.copy(
            colorCenterPaletteTab = "Window",
            colorShowPowerWindowOverlay = true,
            colorViewerOverlayMode = "Window"
        )
    }
}

internal fun ResolveViewModelImpl.prependSerialColorNodeBeforeImpl() {
    mutateActiveColorGraph(
        bannerMessage = "Added Serial Node Before (Shift+S)",
        checkSelectedNodeLock = false
    ) { graph ->
        ColorGraphMutations.addSerialNodeBefore(graph)
    }
}

internal fun ResolveViewModelImpl.toggleSelectedColorNodeEnabledImpl() {
    val cur = _uiState.value
    val selectedNum = resolveActiveColorClip(cur)?.colorNodeGraph?.let { g ->
        g.nodes.firstOrNull { it.id == g.selectedNodeId }?.nodeNumber
    }
    mutateActiveColorGraph(
        bannerMessage = "Toggled Color Node enable (Ctrl+D)",
        checkSelectedNodeLock = true,
        rippleTransform = { g ->
            val targetId = selectedNum?.let { num -> g.nodes.firstOrNull { it.nodeNumber == num }?.id }
                ?: g.selectedNodeId
            g.copy(nodes = g.nodes.map { n -> if (n.id == targetId) n.copy(enabled = !n.enabled) else n })
        }
    ) { graph ->
        val selectedNodeId = graph.selectedNodeId
        graph.copy(
            nodes = graph.nodes.map { n ->
                if (n.id == selectedNodeId) n.copy(enabled = !n.enabled) else n
            }
        )
    }
}

internal fun ResolveViewModelImpl.disableAllColorNodesInCurrentStackImpl() {
    mutateActiveColorGraph(
        bannerMessage = "Toggled All Color Nodes Bypass (Alt+D)",
        checkSelectedNodeLock = false
    ) { graph ->
        ColorGraphMutations.disableAllNodes(graph)
    }
}

/**
 * Cycles backward or forward through local Grade Versions on the active clip (or Photo Versions on the Photo Page).
 * アクティブクリップのグレードバージョン（Photo ページでは写真バージョン）を前後へ切り替えます。
 */
internal fun ResolveViewModelImpl.switchColorGradeVersionImpl(delta: Int) {
    val cur = _uiState.value
    if (cur.currentPage == ResolvePage.PHOTO) {
        val activePhoto = resolveActivePhotoItem(cur) ?: return
        val versions = activePhoto.photoVersions.ifEmpty { listOf(PhotoGradeVersion()) }
        if (versions.size <= 1) return
        val curIdx = activePhoto.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
        val nextIdx = ((curIdx + delta) % versions.size + versions.size) % versions.size
        if (nextIdx == curIdx) return
        val nextVer = versions[nextIdx]
        mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Switched Photo Grade to ${nextVer.name}") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { m ->
                    if (m.id == activePhoto.id) m.copy(activePhotoVersionIndex = nextIdx) else m
                }
            )
        }
        return
    }

    val tl = cur.activeProject.activeTimeline ?: return
    val targetClip = resolveActiveColorClip(cur) ?: return
    if (targetClip.isNodeGraphLocked) {
        _uiState.update { it.copy(statusBannerMessage = "Node graph is locked") }
        return
    }
    val versions = targetClip.gradeVersionNames.ifEmpty { listOf("Version 1") }
    val curIdx = versions.indexOf(targetClip.activeGradeVersionName).coerceAtLeast(0)
    val nextIdx = ((curIdx + delta) % versions.size + versions.size) % versions.size
    val nextVer = versions[nextIdx]
    if (nextVer == targetClip.activeGradeVersionName) return

    mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Switched Grade to $nextVer") { proj ->
        var updatedRemote: Pair<String, ColorNodeGraph>? = null
        val nextTimelines = proj.timelines.map { t ->
            if (t.id != tl.id) t else t.copy(
                clips = t.clips.map { c ->
                    if (c.id != targetClip.id) c else {
                        val currentEffective = if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                            proj.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }?.remoteColorNodeGraph
                                ?: c.colorNodeGraph
                        } else {
                            c.colorNodeGraph
                        }
                        val saved = c.extraGradeVersions + (c.activeGradeVersionName to currentEffective)
                        val loadedGraph = saved[nextVer] ?: currentEffective
                        if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                            updatedRemote = c.mediaPoolItemId to loadedGraph
                        }
                        c.copy(
                            extraGradeVersions = saved,
                            activeGradeVersionName = nextVer,
                            colorNodeGraph = loadedGraph
                        )
                    }
                }
            )
        }
        val nextPool = updatedRemote?.let { (mid, rg) ->
            proj.mediaPool.map { m -> if (m.id == mid) m.copy(remoteColorNodeGraph = rg) else m }
        } ?: proj.mediaPool
        proj.copy(timelines = nextTimelines, mediaPool = nextPool)
    }
}

internal fun ResolveViewModelImpl.applyGradeFromClipsPriorImpl(stepsBack: Int) {
    val cur = _uiState.value
    val proj = cur.activeProject
    val tl = proj.activeTimeline ?: return
    val videoClips = tl.clips
        .filter { it.trackType == TrackType.VIDEO }
        .sortedWith(compareBy<TimelineClip> { it.recordStartFrame }.thenBy { it.trackIndex })
    val activeClip = resolveActiveColorClip(cur) ?: return
    val curIdx = videoClips.indexOfFirst { it.id == activeClip.id }
    val donor = videoClips.getOrNull(curIdx - stepsBack) ?: return
    val donorGraph = if (donor.useRemoteGrades && donor.mediaPoolItemId != null) {
        proj.mediaPool.firstOrNull { it.id == donor.mediaPoolItemId }?.remoteColorNodeGraph
            ?: donor.colorNodeGraph
    } else {
        donor.colorNodeGraph
    }
    mutateActiveColorGraph(
        bannerMessage = "Applied Grade from $stepsBack Clip(s) Prior",
        checkSelectedNodeLock = false
    ) {
        cloneColorGraphWithFreshIds(donorGraph)
    }
}

/**
 * Saves the active clip's [ColorNodeGraph] into one of the 8 project-wide Color Memory slots (`A`–`H`).
 * アクティブクリップのノードグラフをプロジェクト共通のカラーメモリスロット (`A`〜`H`) に保存します。
 */
internal fun ResolveViewModelImpl.saveColorMemoryImpl(slot: String) {
    val cur = _uiState.value
    val proj = cur.activeProject
    val graphToSave: ColorNodeGraph = if (cur.currentPage == ResolvePage.PHOTO) {
        val photo = resolveActivePhotoItem(cur, proj) ?: return
        val ver = photo.photoVersions.getOrElse(photo.activePhotoVersionIndex.coerceAtLeast(0)) { PhotoGradeVersion() }
        val baseG = ver.nodeGraph.let { if (it.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else it }
        val syncedN1 = ColorGradingEngine.syncPhotoAdjustmentsToNode1(ver.adjustments, baseG.nodes.first())
        baseG.copy(nodes = listOf(syncedN1) + baseG.nodes.drop(1))
    } else {
        val clip = resolveActiveColorClip(cur)
        when (cur.colorNodeStackLevel) {
            ColorNodeStackLevel.TIMELINE -> proj.activeTimeline?.timelineNodeGraph
            ColorNodeStackLevel.GROUP_PRE_CLIP -> clip?.colorGroupId?.let { gid ->
                proj.colorGroups.firstOrNull { it.id == gid }?.preClipGraph
            } ?: clip?.colorNodeGraph
            ColorNodeStackLevel.GROUP_POST_CLIP -> clip?.colorGroupId?.let { gid ->
                proj.colorGroups.firstOrNull { it.id == gid }?.postClipGraph
            } ?: clip?.colorNodeGraph
            ColorNodeStackLevel.CLIP -> {
                if (clip?.useRemoteGrades == true && clip.mediaPoolItemId != null) {
                    proj.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }?.remoteColorNodeGraph
                        ?: clip.colorNodeGraph
                } else {
                    clip?.colorNodeGraph
                }
            }
        } ?: proj.activeTimeline?.timelineNodeGraph ?: return
    }
    val clonedForSlot = cloneColorGraphWithFreshIds(graphToSave)
    mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Saved Grade to Memory $slot") { p ->
        p.copy(colorMemories = p.colorMemories + (slot to clonedForSlot))
    }
}

internal fun ResolveViewModelImpl.loadColorMemoryImpl(slot: String) {
    val mem = _uiState.value.activeProject.colorMemories[slot] ?: return
    mutateActiveColorGraph(
        bannerMessage = "Loaded Grade from Memory $slot",
        checkSelectedNodeLock = false
    ) {
        cloneColorGraphWithFreshIds(mem)
    }
}

internal fun ResolveViewModelImpl.addColorGradeVersionImpl() {
    val cur = _uiState.value
    if (cur.currentPage == ResolvePage.PHOTO) {
        val activePhoto = resolveActivePhotoItem(cur) ?: return
        mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Added New Photo Grade Version") { proj ->
            proj.copy(
                mediaPool = proj.mediaPool.map { m ->
                    if (m.id != activePhoto.id) m else {
                        val versions = m.photoVersions.ifEmpty { listOf(PhotoGradeVersion()) }
                        val curVer = versions.getOrElse(m.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)) {
                            versions.first()
                        }
                        val nextVerName = "Version ${versions.size + 1}"
                        val clonedVer = curVer.copy(
                            name = nextVerName,
                            nodeGraph = cloneColorGraphWithFreshIds(curVer.nodeGraph)
                        )
                        val nextList = versions + clonedVer
                        m.copy(
                            photoVersions = nextList,
                            activePhotoVersionIndex = nextList.lastIndex
                        )
                    }
                }
            )
        }
        return
    }

    val tl = cur.activeProject.activeTimeline ?: return
    val targetClip = resolveActiveColorClip(cur) ?: return
    if (targetClip.isNodeGraphLocked) {
        _uiState.update { it.copy(statusBannerMessage = "Node graph is locked") }
        return
    }
    mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Added New Grade Version") { proj ->
        proj.copy(
            timelines = proj.timelines.map { t ->
                if (t.id != tl.id) t else t.copy(
                    clips = t.clips.map { c ->
                        if (c.id != targetClip.id) c else {
                            val effectiveGraph = if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                                proj.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }?.remoteColorNodeGraph
                                    ?: c.colorNodeGraph
                            } else {
                                c.colorNodeGraph
                            }
                            val clonedNext = cloneColorGraphWithFreshIds(effectiveGraph)
                            val nextVer = "Version ${c.gradeVersionNames.size + 1}"
                            val saved = c.extraGradeVersions +
                                (c.activeGradeVersionName to effectiveGraph) +
                                (nextVer to clonedNext)
                            c.copy(
                                colorNodeGraph = if (c.useRemoteGrades) c.colorNodeGraph else clonedNext,
                                gradeVersionNames = (c.gradeVersionNames + nextVer).distinct(),
                                extraGradeVersions = saved,
                                activeGradeVersionName = nextVer
                            )
                        }
                    }
                )
            }
        )
    }
}

/**
 * Applies calibrated Printer Lights offset increments (`Master`, `Red`, `Green`, `Blue`, `Cyan`, `Magenta`, `Yellow`) to the selected node.
 * 選択中のカラーノードに対してプリンターライトの色光オフセット増減を適用します。
 */
internal fun ResolveViewModelImpl.triggerPrinterLightHotkeyImpl(channel: String, step: Float) {
    val cur = _uiState.value
    val scale = cur.colorPrinterLightStepScale
    val selectedNum = resolveActiveColorClip(cur)?.colorNodeGraph?.let { g ->
        g.nodes.firstOrNull { it.id == g.selectedNodeId }?.nodeNumber
    }
    mutateActiveColorGraph(
        bannerMessage = "Printer Light $channel (${if (step >= 0f) "+" else ""}${"%.2f".format(Locale.US, step * scale)})",
        checkSelectedNodeLock = true,
        rippleTransform = { graph ->
            val targetId = selectedNum?.let { num -> graph.nodes.firstOrNull { it.nodeNumber == num }?.id }
                ?: graph.selectedNodeId
            graph.copy(
                nodes = graph.nodes.map { n ->
                    if (n.id == targetId) ColorGradingEngine.applyPrinterLightStep(n, channel, step * scale).copy(ascCdl = null) else n
                }
            )
        }
    ) { graph ->
        val selId = graph.selectedNodeId
        graph.copy(
            nodes = graph.nodes.map { n ->
                if (n.id == selId) ColorGradingEngine.applyPrinterLightStep(n, channel, step * scale).copy(ascCdl = null) else n
            }
        )
    }
}

/**
 * Renders the active Color or Photo viewer frame and saves both pixel preview data and the complete
 * [ColorNodeGraph] into the project Gallery Stills collection (`Grab Still`).
 *
 * 現在の Color / Photo ビューアフレームを評価し、サムネイル画像とノードグラフ一式をギャラリースチルとして保存します。
 */
internal fun ResolveViewModelImpl.grabColorStillFromActiveViewerImpl() {
    val cur = _uiState.value
    val proj = cur.activeProject
    val thumbW = 160
    val thumbH = 90

    if (cur.currentPage == ResolvePage.PHOTO) {
        val photo = resolveActivePhotoItem(cur, proj) ?: return
        val ver = photo.photoVersions.getOrElse(photo.activePhotoVersionIndex.coerceAtLeast(0)) { PhotoGradeVersion() }
        val raw = RealMediaDecoder.decodeFramePixels(
            context = appContext,
            item = photo,
            frameIndex = 0L,
            width = thumbW,
            height = thumbH,
            scalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
            precision = DecodePrecision.FAST_SCRUB,
            mediaPool = proj.mediaPool
        )
        val graded = ColorGradingEngine.evaluatePhotoVersion(
            raw,
            thumbW,
            thumbH,
            photo.isRawStill,
            ver,
            customLuts = customLuts,
            sharedNodes = proj.sharedNodes
        )
        val baseG = ver.nodeGraph.let { if (it.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else it }
        val n1 = ColorGradingEngine.syncPhotoAdjustmentsToNode1(ver.adjustments, baseG.nodes.first())
        val syncedGraph = cloneColorGraphWithFreshIds(baseG.copy(nodes = listOf(n1) + baseG.nodes.drop(1)))
        val label = "1.1.${proj.galleryStills.size + 1}"
        val newStill = GalleryStill(
            id = "still_${UUID.randomUUID().toString().take(6)}",
            albumName = "Stills 1",
            label = label,
            timecode = "01:00:00:00",
            sourceMediaId = photo.id,
            sourceFrameOffset = 0L,
            nodeGraph = syncedGraph,
            thumbWidth = thumbW,
            thumbHeight = thumbH,
            previewArgbThumb = graded.toList()
        )
        mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Grabbed Still $label to Gallery") { p ->
            p.copy(galleryStills = p.galleryStills + newStill)
        }
        if (cur.colorReferenceStillId == null) {
            _uiState.update { it.copy(colorReferenceStillId = newStill.id) }
        }
        return
    }

    val tl = proj.activeTimeline ?: return
    val activeClip = resolveActiveColorClip(cur)
    val rendered = TimelineFrameCompositor.renderTimelineFrame(
        context = appContext,
        project = proj,
        timeline = tl,
        frameIndex = tl.playheadFrame,
        width = thumbW,
        height = thumbH,
        bypassColorAndFusion = false,
        customLuts = customLuts,
        precision = DecodePrecision.FAST_SCRUB
    ).gradedPixels

    val mediaItem = activeClip?.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
    val localFrame = activeClip?.let { (tl.playheadFrame - it.recordStartFrame).coerceAtLeast(0L) } ?: 0L
    val effectiveGraph = if (activeClip != null) {
        ColorGradingEngine.resolveEffectiveClipGrade(activeClip, mediaItem, localFrame).first
    } else {
        tl.timelineNodeGraph
    }
    val srcFrameOffset = activeClip?.let { (it.sourceStartFrame + localFrame).coerceAtLeast(0L) } ?: 0L
    val label = "1.1.${proj.galleryStills.size + 1}"
    val effFps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
    val stillTc = TimecodeUtils.framesToTimecode(
        TimecodeUtils.parseTimecodeToFrames(tl.startTimecode, effFps) + tl.playheadFrame,
        effFps
    )
    val newStill = GalleryStill(
        id = "still_${UUID.randomUUID().toString().take(6)}",
        albumName = "Stills 1",
        label = label,
        timecode = stillTc,
        sourceMediaId = activeClip?.mediaPoolItemId,
        sourceFrameOffset = srcFrameOffset,
        nodeGraph = cloneColorGraphWithFreshIds(effectiveGraph),
        thumbWidth = thumbW,
        thumbHeight = thumbH,
        previewArgbThumb = rendered.toList()
    )
    mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Grabbed Still $label to Gallery (Ctrl+Alt+G)") { p ->
        p.copy(galleryStills = p.galleryStills + newStill)
    }
    if (cur.colorReferenceStillId == null) {
        _uiState.update { it.copy(colorReferenceStillId = newStill.id) }
    }
}

/**
 * Generates a `.cube` 3D LUT (`17`..`65` lattice size) baking the active clip's grading pipeline,
 * writes it to the exports directory, and registers it in the live LUT catalog.
 *
 * アクティブクリップのグレーディング結果を焼き込んだ `.cube` 3D LUT を生成・保存し、LUT カタログへ即時登録します。
 */
internal fun ResolveViewModelImpl.exportActiveClipCubeLutImpl(pointSize: Int): String {
    val validSize = when (pointSize) {
        17 -> 17
        65 -> 65
        else -> 33
    }
    val cur = _uiState.value
    val proj = cur.activeProject
    val lutsDir = File(storageRootDir, "LUTs").apply { mkdirs() }

    val (sanitizedTitle, cubeText) = if (cur.currentPage == ResolvePage.PHOTO) {
        val photo = resolveActivePhotoItem(cur, proj) ?: return ""
        val ver = photo.photoVersions.getOrElse(photo.activePhotoVersionIndex.coerceAtLeast(0)) { PhotoGradeVersion() }
        val baseG = ver.nodeGraph.let { if (it.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else it }
        val n1 = ColorGradingEngine.syncPhotoAdjustmentsToNode1(ver.adjustments, baseG.nodes.first())
        val syncedGraph = baseG.copy(nodes = listOf(n1) + baseG.nodes.drop(1))
        val safe = photo.name.substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "PhotoGrade" }
        val lutTitle = "${safe}_${validSize}pt"
        val cube = CubeLutEngine.generateCubeFromNodeGraph(
            syncedGraph,
            size = validSize,
            title = lutTitle,
            customLuts = customLuts,
            sharedNodes = proj.sharedNodes
        )
        safe to cube
    } else {
        val tl = proj.activeTimeline ?: return ""
        val clip = resolveActiveColorClip(cur)
        if (clip != null) {
            val mediaItem = proj.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
            val safe = clip.name.substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "ClipGrade" }
            val lutTitle = "${safe}_${validSize}pt"
            val cube = CubeLutEngine.generateCubeFromMultiLevelPipeline(
                proj,
                tl,
                clip,
                mediaItem,
                customLuts = customLuts,
                size = validSize,
                title = lutTitle
            )
            safe to cube
        } else {
            val safe = tl.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "TimelineGrade" }
            val lutTitle = "${safe}_${validSize}pt"
            val cube = CubeLutEngine.generateCubeFromNodeGraph(
                tl.timelineNodeGraph,
                size = validSize,
                title = lutTitle,
                customLuts = customLuts,
                sharedNodes = proj.sharedNodes
            )
            safe to cube
        }
    }

    val outFile = File(lutsDir, "${sanitizedTitle}_${validSize}pt.cube")
    runCatching {
        outFile.parentFile?.mkdirs()
        outFile.writeText(cubeText, Charsets.UTF_8)
    }
    val lutTitle = "${sanitizedTitle}_${validSize}pt"
    runCatching {
        val parsed = CubeLutEngine.parseCubeLut(cubeText, lutTitle)
        _customLuts[parsed.title] = parsed
    }
    _uiState.update {
        it.copy(
            customLutNames = _customLuts.keys.sorted(),
            lastExportedUriOrPath = outFile.absolutePath,
            statusBannerMessage = "Generated ${validSize}-point 3D LUT '${outFile.name}'"
        )
    }
    return outFile.absolutePath
}

internal fun ResolveViewModelImpl.decodeClipWorkingSpaceInputPixels(
    proj: ResolveProject,
    tl: TimelineModel,
    clip: TimelineClip,
    width: Int = 192,
    height: Int = 108
): IntArray {
    val mediaItem = clip.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
    val localOffset = (tl.playheadFrame - clip.recordStartFrame)
        .coerceIn(0L, (clip.durationFrames - 1L).coerceAtLeast(0L))
    val srcFrame = (clip.sourceStartFrame + localOffset).coerceAtLeast(0L)
    var pixels = if (mediaItem != null && mediaItem.linkedTimelineId == null && clip.generatorType == null) {
        RealMediaDecoder.decodeFramePixels(
            context = appContext,
            item = mediaItem,
            frameIndex = srcFrame,
            width = width,
            height = height,
            scalingPreset = proj.settings.inputMismatchBehavior,
            precision = DecodePrecision.FAST_SCRUB,
            mediaPool = proj.mediaPool
        )
    } else {
        val probeFrame = tl.playheadFrame.coerceIn(clip.recordStartFrame, (clip.recordEndFrame - 1L).coerceAtLeast(clip.recordStartFrame))
        TimelineFrameCompositor.renderTimelineFrame(
            context = appContext,
            project = proj,
            timeline = tl,
            frameIndex = probeFrame,
            width = width,
            height = height,
            bypassColorAndFusion = true,
            precision = DecodePrecision.FAST_SCRUB
        ).gradedPixels
    }

    if (proj.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB && mediaItem != null) {
        val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(proj.settings)
        val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(proj.settings)
        val inSpace = mediaItem.inputColorSpace
        val inGamma = mediaItem.inputGamma
        if (inSpace != tlSpace || inGamma != tlGamma) {
            pixels = ColorGradingEngine.transformPixelBufferColorSpace(
                pixels = pixels,
                width = width,
                height = height,
                inSpace = inSpace,
                inGamma = inGamma,
                outSpace = tlSpace,
                outGamma = tlGamma
            )
        }
    }
    return pixels
}

/**
 * Analyzes working-space input pixels of the active clip (or photo) to compute automatic white-balance
 * and tonal stretch corrections (`Auto Color Balance`).
 *
 * アクティブクリップ（または写真）のワーキング色空間ピクセルを解析し、自動ホワイトバランス・階調補正を適用します。
 */
internal fun ResolveViewModelImpl.autoColorBalanceActiveClipImpl() {
    val cur = _uiState.value
    val proj = cur.activeProject
    val w = 192
    val h = 108

    if (cur.currentPage == ResolvePage.PHOTO) {
        val photo = resolveActivePhotoItem(cur, proj) ?: return
        val raw = RealMediaDecoder.decodeFramePixels(
            context = appContext,
            item = photo,
            frameIndex = 0L,
            width = w,
            height = h,
            scalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
            precision = DecodePrecision.FAST_SCRUB,
            mediaPool = proj.mediaPool
        )
        mutateActiveColorGraph(
            bannerMessage = "Applied Auto Color Balance to '${photo.name}'",
            checkSelectedNodeLock = true
        ) { graph ->
            val selId = graph.selectedNodeId
            graph.copy(
                nodes = graph.nodes.map { n ->
                    if (n.id == selId) ColorGradingEngine.computeAutoColorNode(raw, w, h, n) else n
                }
            )
        }
        return
    }

    val tl = proj.activeTimeline ?: return
    val activeClip = resolveActiveColorClip(cur) ?: return
    val activePixels = decodeClipWorkingSpaceInputPixels(proj, tl, activeClip, w, h)
    mutateActiveColorGraph(
        bannerMessage = "Applied Auto Color Balance to '${activeClip.name}' (Alt+A)",
        checkSelectedNodeLock = true
    ) { graph ->
        val selId = graph.selectedNodeId
        graph.copy(
            nodes = graph.nodes.map { n ->
                if (n.id == selId) ColorGradingEngine.computeAutoColorNode(activePixels, w, h, n).copy(ascCdl = null) else n
            }
        )
    }
}

/**
 * Matches the tonal and chromatic distribution of the active clip against a reference Gallery Still
 * or timeline clip (`Shot Match`), respecting color-managed working spaces.
 *
 * リファレンススチルまたは参照クリップの色味・階調分布へ現在のクリップを合わせるショットマッチ補正を実行します。
 */
internal fun ResolveViewModelImpl.shotMatchActiveClipToReferenceImpl(referenceStillId: String?) {
    val cur = _uiState.value
    val proj = cur.activeProject
    val tl = proj.activeTimeline ?: return
    val activeClip = resolveActiveColorClip(cur) ?: return
    val w = 192
    val h = 108

    val srcPixels = decodeClipWorkingSpaceInputPixels(proj, tl, activeClip, w, h)
    val isColorManaged = proj.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB
    val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(proj.settings)
    val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(proj.settings)

    var refPixels: IntArray? = null
    var refW = w
    var refH = h
    var refLabel = "Reference"

    val useTimelineWipeSource = referenceStillId == null &&
        cur.colorWipeSourceMode.equals("Timeline", ignoreCase = true)

    if (useTimelineWipeSource) {
        val refClip = cur.colorWipeTimelineClipId?.let { cid ->
            tl.clips.firstOrNull { it.id == cid && it.trackType == TrackType.VIDEO }
        } ?: tl.clips.firstOrNull {
            it.trackType == TrackType.VIDEO && it.id in cur.selectedTimelineClipIds && it.id != activeClip.id
        } ?: tl.clips.firstOrNull {
            it.trackType == TrackType.VIDEO && it.id != activeClip.id
        }
        if (refClip != null) {
            val rawRef = decodeClipWorkingSpaceInputPixels(proj, tl, refClip, w, h)
            val refMedia = refClip.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
            val refGraph = ColorGradingEngine.resolveEffectiveClipGrade(refClip, refMedia, 0L).first
            refPixels = ColorGradingEngine.evaluateNodeGraph(
                sourcePixels = rawRef,
                width = w,
                height = h,
                graph = refGraph,
                customLuts = customLuts,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                sharedNodes = proj.sharedNodes
            )
            refLabel = refClip.name
        }
    }

    if (refPixels == null) {
        val allStills = proj.galleryStills + cur.powerGradeStills
        val targetStill = referenceStillId?.let { sid -> allStills.firstOrNull { it.id == sid } }
            ?: cur.colorReferenceStillId?.let { sid -> allStills.firstOrNull { it.id == sid } }
            ?: allStills.lastOrNull()

        if (targetStill != null) {
            refLabel = "Still ${targetStill.label}"
            val stillMedia = targetStill.sourceMediaId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
            if (stillMedia != null) {
                var stillRaw = RealMediaDecoder.decodeFramePixels(
                    context = appContext,
                    item = stillMedia,
                    frameIndex = targetStill.sourceFrameOffset.coerceAtLeast(0L),
                    width = w,
                    height = h,
                    scalingPreset = proj.settings.inputMismatchBehavior,
                    precision = DecodePrecision.FAST_SCRUB,
                    mediaPool = proj.mediaPool
                )
                if (isColorManaged && (stillMedia.inputColorSpace != tlSpace || stillMedia.inputGamma != tlGamma)) {
                    stillRaw = ColorGradingEngine.transformPixelBufferColorSpace(
                        pixels = stillRaw,
                        width = w,
                        height = h,
                        inSpace = stillMedia.inputColorSpace,
                        inGamma = stillMedia.inputGamma,
                        outSpace = tlSpace,
                        outGamma = tlGamma
                    )
                }
                refPixels = ColorGradingEngine.evaluateNodeGraph(
                    sourcePixels = stillRaw,
                    width = w,
                    height = h,
                    graph = targetStill.nodeGraph,
                    customLuts = customLuts,
                    timelineColorSpace = tlSpace,
                    timelineGamma = tlGamma,
                    sharedNodes = proj.sharedNodes
                )
            } else if (targetStill.previewArgbThumb.isNotEmpty()) {
                refPixels = targetStill.previewArgbThumb.toIntArray()
                refW = targetStill.thumbWidth.coerceAtLeast(1)
                refH = targetStill.thumbHeight.coerceAtLeast(1)
            }
        } else {
            val fallbackClip = tl.clips.firstOrNull {
                it.trackType == TrackType.VIDEO && it.id in cur.selectedTimelineClipIds && it.id != activeClip.id
            } ?: tl.clips.firstOrNull {
                it.trackType == TrackType.VIDEO && it.id != activeClip.id
            }
            if (fallbackClip != null) {
                val rawRef = decodeClipWorkingSpaceInputPixels(proj, tl, fallbackClip, w, h)
                val refMedia = fallbackClip.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
                val refGraph = ColorGradingEngine.resolveEffectiveClipGrade(fallbackClip, refMedia, 0L).first
                refPixels = ColorGradingEngine.evaluateNodeGraph(
                    sourcePixels = rawRef,
                    width = w,
                    height = h,
                    graph = refGraph,
                    customLuts = customLuts,
                    timelineColorSpace = tlSpace,
                    timelineGamma = tlGamma,
                    sharedNodes = proj.sharedNodes
                )
                refLabel = fallbackClip.name
            }
        }
    }

    val resolvedRef = refPixels
    if (resolvedRef == null) {
        _uiState.update {
            it.copy(statusBannerMessage = "Grab a Gallery Still (Ctrl+Alt+G) or select a reference clip to Shot Match")
        }
        return
    }

    mutateActiveColorGraph(
        bannerMessage = "Shot Matched '${activeClip.name}' to $refLabel",
        checkSelectedNodeLock = true
    ) { graph ->
        val selId = graph.selectedNodeId
        graph.copy(
            nodes = graph.nodes.map { n ->
                if (n.id == selId) {
                    ColorGradingEngine.computeShotMatchNode(srcPixels, w, h, resolvedRef, refW, refH, n).copy(ascCdl = null)
                } else n
            }
        )
    }
}

internal fun ResolveViewModelImpl.resolveActiveColorClip(state: ResolveWorkspaceState): TimelineClip? {
    val tl = state.activeProject.activeTimeline ?: return null
    val videoClips = tl.clips.filter { it.trackType == TrackType.VIDEO }
    val atPlayhead = videoClips.filter {
        it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame
    }
    return atPlayhead.firstOrNull { it.id in state.selectedTimelineClipIds }
        ?: atPlayhead.maxByOrNull { it.trackIndex }
        ?: videoClips.firstOrNull { it.id in state.selectedTimelineClipIds }
        ?: videoClips.firstOrNull()
}

internal fun ResolveViewModelImpl.addNodeToColorGraph(graph: ColorNodeGraph, nodeType: ColorNodeType): ColorNodeGraph =
    when (nodeType) {
        ColorNodeType.SERIAL_CORRECTOR -> ColorGraphMutations.addSerialNode(graph)
        ColorNodeType.PARALLEL_MIXER, ColorNodeType.LAYER_MIXER -> ColorGraphMutations.addParallelOrLayerBranch(graph, nodeType)
        ColorNodeType.OUTSIDE_NODE -> ColorGraphMutations.addOutsideNode(graph)
        ColorNodeType.SPLITTER_COMBINER -> ColorGraphMutations.addSplitterCombinerNodes(graph)
        ColorNodeType.KEY_MIXER -> ColorGraphMutations.addKeyMixerNode(graph)
    }
