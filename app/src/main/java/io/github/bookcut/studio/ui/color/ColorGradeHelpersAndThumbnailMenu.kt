/**
 * Grade Cloning, Gallery Still Synthesis & Clip Thumbnail Context Menu (`ui.color`).
 *
 * Provides pure helper utilities for resolving timeline dimensions/FPS, Materializing shared
 * nodes onto clip graphs, deep-cloning `ColorNodeGraph` instances with fresh node/connection IDs,
 * applying or appending donor grades across clips, toggling Remote vs. Local grading modes,
 * middle-click grade copying, and rendering the cursor-anchored `ClipThumbnailGradeContextMenu`.
 *
 * 日本語 (Japanese):
 * BookCut Studio カラーページにおけるグレード複製・ギャラリースチル生成・クリップサムネイル右クリックメニュー (`ui.color`)。
 * タイムライン解像度／フレームレート解決、共有ノード (`Shared Node`) のグラフ解決、新規IDを採番した
 * `ColorNodeGraph` のディープクローン生成、アクティブクリップへのグレード適用／追記 (`Apply` / `Append`)、
 * リモート／ローカルグレード切替、中クリックによるワンクリックグレードコピー、およびサムネイルコンテキストメニューを提供します。
 */
package io.github.bookcut.studio.ui.color

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.state.SplitScreenCompareMode
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.color.CubeLutEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json

internal val colorDrxJson = Json {
    prettyPrint = true
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun resolveEffectiveTimelineDimensions(project: ResolveProject, timeline: TimelineModel?): Pair<Int, Int> {
    val rawW = if (timeline?.useCustomSettings == true) timeline.customWidth else project.settings.timelineResolutionWidth
    val rawH = if (timeline?.useCustomSettings == true) timeline.customHeight else project.settings.timelineResolutionHeight
    return rawW.coerceAtLeast(1) to rawH.coerceAtLeast(1)
}

internal fun resolveEffectiveTimelineFps(project: ResolveProject, timeline: TimelineModel?): Double =
    if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate

internal fun resolveGraphSharedNodes(graph: ColorNodeGraph, sharedNodes: Map<String, ColorNode>): ColorNodeGraph {
    if (sharedNodes.isEmpty()) return graph
    return graph.copy(
        nodes = graph.nodes.map { n ->
            val shared = n.sharedNodeId?.let { sharedNodes[it] }
            if (shared != null) {
                shared.copy(
                    id = n.id,
                    nodeNumber = n.nodeNumber,
                    gridX = n.gridX,
                    gridY = n.gridY,
                    enabled = n.enabled,
                    isLocked = n.isLocked,
                    sharedNodeId = n.sharedNodeId
                )
            } else n
        }
    )
}

/**
 * Deep-clones a [ColorNodeGraph] with newly minted node and connection IDs so pasted/applied grades never alias donor IDs.
 * 日本語: ペーストや適用時に元クリップのノードIDと衝突しないよう、新しいノードID／接続IDを採番して [ColorNodeGraph] をディープクローンします。
 */
internal fun cloneColorNodeGraphFreshIds(src: ColorNodeGraph): ColorNodeGraph {
    if (src.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
    val stamp = System.nanoTime() % 100000L
    val idMap = HashMap<String, String>(src.nodes.size)
    val clonedNodes = src.nodes.mapIndexed { idx, node ->
        val freshId = "node_%02d_${stamp}_$idx".format(node.nodeNumber)
        idMap[node.id] = freshId
        node.copy(id = freshId)
    }
    val clonedConnections = src.connections.mapIndexed { idx, conn ->
        val mappedFrom = if (conn.fromNodeId == "source") "source" else idMap[conn.fromNodeId] ?: conn.fromNodeId
        val mappedTo = if (conn.toNodeId == "output") "output" else idMap[conn.toNodeId] ?: conn.toNodeId
        conn.copy(
            id = "c_${stamp}_$idx",
            fromNodeId = mappedFrom,
            toNodeId = mappedTo
        )
    }
    val mappedSel = idMap[src.selectedNodeId] ?: clonedNodes.first().id
    return src.copy(
        nodes = clonedNodes,
        connections = clonedConnections,
        selectedNodeId = mappedSel
    )
}

internal fun resolveDonorClipGradeClone(donorClip: TimelineClip, project: ResolveProject): ColorNodeGraph {
    val item = project.mediaPool.firstOrNull { it.id == donorClip.mediaPoolItemId }
    val rawGraph = if (donorClip.useRemoteGrades) {
        item?.remoteColorNodeGraph ?: donorClip.colorNodeGraph
    } else {
        donorClip.colorNodeGraph
    }
    return cloneColorNodeGraphFreshIds(rawGraph)
}

internal fun applyGradeOntoActiveClip(
    controller: ResolveController,
    timelineId: String?,
    activeClip: TimelineClip?,
    donorGraph: ColorNodeGraph,
    donorInputSizing: ColorSizingSpec? = null,
    banner: String
) {
    val targetClip = activeClip ?: return
    if (targetClip.isNodeGraphLocked || targetClip.colorNodeGraph.nodes.any { it.isLocked }) {
        controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
        return
    }
    val targetClipId = targetClip.id
    val tid = timelineId ?: return
    val freshGraph = cloneColorNodeGraphFreshIds(donorGraph)
    controller.mutateProject(
        domain = UndoStackDomain.COLOR_AND_PHOTO,
        bannerMessage = banner
    ) { proj ->
        val curTl = proj.timelines.firstOrNull { it.id == tid } ?: return@mutateProject proj
        val curTarget = curTl.clips.firstOrNull { it.id == targetClipId } ?: return@mutateProject proj
        val nextMediaPool = if (curTarget.useRemoteGrades && curTarget.mediaPoolItemId != null) {
            proj.mediaPool.map { m ->
                if (m.id == curTarget.mediaPoolItemId) m.copy(remoteColorNodeGraph = freshGraph) else m
            }
        } else {
            proj.mediaPool
        }
        proj.copy(
            mediaPool = nextMediaPool,
            timelines = proj.timelines.map { tl ->
                if (tl.id != tid) tl
                else tl.copy(
                    clips = tl.clips.map { c ->
                        if (c.id != targetClipId) c
                        else {
                            val updatedVersions = if (c.extraGradeVersions.isNotEmpty()) {
                                c.extraGradeVersions + (c.activeGradeVersionName to freshGraph)
                            } else c.extraGradeVersions
                            c.copy(
                                colorNodeGraph = freshGraph,
                                inputSizing = donorInputSizing ?: c.inputSizing,
                                extraGradeVersions = updatedVersions
                            )
                        }
                    }
                )
            }
        )
    }
}

internal fun appendGradeOntoActiveClip(
    controller: ResolveController,
    timelineId: String?,
    activeClip: TimelineClip?,
    donorGraph: ColorNodeGraph,
    banner: String
) {
    val targetClip = activeClip ?: return
    if (targetClip.isNodeGraphLocked) {
        controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
        return
    }
    val targetClipId = targetClip.id
    val tid = timelineId ?: return
    val freshDonor = cloneColorNodeGraphFreshIds(donorGraph)
    controller.mutateProject(
        domain = UndoStackDomain.COLOR_AND_PHOTO,
        bannerMessage = banner
    ) { proj ->
        val curTl = proj.timelines.firstOrNull { it.id == tid } ?: return@mutateProject proj
        val curTarget = curTl.clips.firstOrNull { it.id == targetClipId } ?: return@mutateProject proj
        val mediaItem = proj.mediaPool.firstOrNull { it.id == curTarget.mediaPoolItemId }
        val baseGraph = if (curTarget.useRemoteGrades) {
            mediaItem?.remoteColorNodeGraph ?: curTarget.colorNodeGraph
        } else {
            curTarget.colorNodeGraph
        }
        val appended = ColorGraphMutations.appendNodeGraph(baseGraph, freshDonor)
        val nextMediaPool = if (curTarget.useRemoteGrades && curTarget.mediaPoolItemId != null) {
            proj.mediaPool.map { m ->
                if (m.id == curTarget.mediaPoolItemId) m.copy(remoteColorNodeGraph = appended) else m
            }
        } else {
            proj.mediaPool
        }
        proj.copy(
            mediaPool = nextMediaPool,
            timelines = proj.timelines.map { tl ->
                if (tl.id != tid) tl
                else tl.copy(
                    clips = tl.clips.map { c ->
                        if (c.id != targetClipId) c
                        else c.copy(colorNodeGraph = appended)
                    }
                )
            }
        )
    }
}

internal fun resetClickedClipNodeGraph(
    controller: ResolveController,
    timelineId: String?,
    clickedClip: TimelineClip
) {
    if (clickedClip.isNodeGraphLocked || clickedClip.colorNodeGraph.nodes.any { it.isLocked }) {
        controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
        return
    }
    val tid = timelineId ?: return
    val resetGraph = ColorNodeGraph.defaultSingleNode()
    controller.mutateProject(
        domain = UndoStackDomain.COLOR_AND_PHOTO,
        bannerMessage = "Reset Node Graph on ${clickedClip.name}"
    ) { proj ->
        val nextMediaPool = if (clickedClip.useRemoteGrades && clickedClip.mediaPoolItemId != null) {
            proj.mediaPool.map { m ->
                if (m.id == clickedClip.mediaPoolItemId) m.copy(remoteColorNodeGraph = resetGraph) else m
            }
        } else {
            proj.mediaPool
        }
        proj.copy(
            mediaPool = nextMediaPool,
            timelines = proj.timelines.map { tl ->
                if (tl.id != tid) tl
                else tl.copy(
                    clips = tl.clips.map { c ->
                        if (c.id != clickedClip.id) c
                        else c.copy(colorNodeGraph = resetGraph)
                    }
                )
            }
        )
    }
}

internal fun buildGalleryStillForClip(
    context: android.content.Context,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel?,
    clip: TimelineClip,
    albumName: String,
    isPowerGrade: Boolean,
    seqIndex: Int
): GalleryStill {
    val item = project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
    val srcFrame = clip.computeSourceFrameAt(clip.recordStartFrame)
    val effectiveGraph = ColorGradingEngine.resolveEffectiveClipGrade(clip, item, 0L).first
    val grabGraph = cloneColorNodeGraphFreshIds(effectiveGraph)
    val tw = 160
    val th = 90
    val (fallbackSrc, alreadyWorking) = TimelineFrameCompositor.decodeColorPageClipSourcePixels(
        context,
        project,
        timeline,
        clip,
        item,
        clip.recordStartFrame,
        tw,
        th,
        customLuts = controller.customLuts
    )
    var gradedThumbPx = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
        sourcePixels = fallbackSrc,
        width = tw,
        height = th,
        project = project,
        clip = clip,
        mediaItem = item,
        customLuts = controller.customLuts,
        applyRcmOutputTransform = timeline == null && project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB,
        localClipFrame = 0L,
        alreadyInTimelineWorkingSpace = alreadyWorking
    )
    if (timeline != null && ColorGradingEngine.hasActiveModifications(timeline.timelineNodeGraph)) {
        val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings)
        val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings)
        gradedThumbPx = ColorGradingEngine.evaluateNodeGraph(
            sourcePixels = gradedThumbPx,
            width = tw,
            height = th,
            graph = timeline.timelineNodeGraph,
            customLuts = controller.customLuts,
            timelineColorSpace = tlSpace,
            timelineGamma = tlGamma,
            sharedNodes = project.sharedNodes,
            lut3dInterpolation = project.settings.lut3dInterpolation,
            localClipFrame = 0L
        )
    }
    if (timeline != null && project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
        !(clip.bypassColorManagement || item?.bypassColorManagement == true)
    ) {
        val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings)
        val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings)
        val outSpace = ColorScienceEngine.resolveProjectOutputColorSpace(project.settings)
        val outGamma = ColorScienceEngine.resolveProjectOutputGamma(project.settings)
        if (tlSpace != outSpace || tlGamma != outGamma) {
            gradedThumbPx = ColorGradingEngine.transformPixelBufferColorSpace(
                pixels = gradedThumbPx,
                width = tw,
                height = th,
                inSpace = tlSpace,
                inGamma = tlGamma,
                outSpace = outSpace,
                outGamma = outGamma,
                toneMapping = ToneMappingMethod.DAVINCI,
                gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
            )
        }
    }
    val thumbPx = gradedThumbPx.toList()
    val tc = TimecodeUtils.framesToTimecode(
        clip.recordStartFrame,
        resolveEffectiveTimelineFps(project, timeline),
        timeline?.startTimecode ?: "01:00:00:00"
    )
    return GalleryStill(
        id = "still_${System.nanoTime()}_$seqIndex",
        label = "1.1.$seqIndex",
        timecode = tc,
        albumName = albumName,
        isPowerGrade = isPowerGrade,
        sourceMediaId = item?.id,
        sourceFrameOffset = srcFrame,
        nodeGraph = grabGraph,
        thumbWidth = tw,
        thumbHeight = th,
        previewArgbThumb = thumbPx
    )
}

internal fun toggleClickedClipRemoteGrades(
    controller: ResolveController,
    timelineId: String?,
    clickedClip: TimelineClip
) {
    val tid = timelineId ?: return
    val enableRemote = !clickedClip.useRemoteGrades
    controller.mutateProject(
        domain = UndoStackDomain.COLOR_AND_PHOTO,
        bannerMessage = if (enableRemote) "Enabled Remote Grades on ${clickedClip.name}" else "Switched ${clickedClip.name} to Local Grades"
    ) { proj ->
        val nextMediaPool = if (enableRemote && clickedClip.mediaPoolItemId != null) {
            proj.mediaPool.map { m ->
                if (m.id == clickedClip.mediaPoolItemId && m.remoteColorNodeGraph == null) {
                    m.copy(remoteColorNodeGraph = cloneColorNodeGraphFreshIds(clickedClip.colorNodeGraph))
                } else m
            }
        } else {
            proj.mediaPool
        }
        proj.copy(
            mediaPool = nextMediaPool,
            timelines = proj.timelines.map { tl ->
                if (tl.id != tid) tl
                else tl.copy(
                    clips = tl.clips.map { c ->
                        if (c.id != clickedClip.id) c
                        else c.copy(useRemoteGrades = enableRemote)
                    }
                )
            }
        )
    }
}

internal fun Modifier.middleClickCopyClipGrade(
    donorClip: TimelineClip,
    activeClip: TimelineClip?,
    timelineId: String?,
    project: ResolveProject,
    controller: ResolveController
): Modifier = composed {
    val latestDonorClip by rememberUpdatedState(donorClip)
    val latestActiveClip by rememberUpdatedState(activeClip)
    val latestTimelineId by rememberUpdatedState(timelineId)
    val latestProject by rememberUpdatedState(project)
    val latestController by rememberUpdatedState(controller)
    this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.type == PointerEventType.Press && ev.buttons.isTertiaryPressed) {
                    ev.changes.forEach { it.consume() }
                    val donor = latestDonorClip
                    val proj = latestProject
                    val cloned = resolveDonorClipGradeClone(donor, proj)
                    applyGradeOntoActiveClip(
                        controller = latestController,
                        timelineId = latestTimelineId,
                        activeClip = latestActiveClip,
                        donorGraph = cloned,
                        donorInputSizing = donor.inputSizing,
                        banner = "Copied grade from ${donor.name}"
                    )
                }
            }
        }
    }
}

/**
 * Cursor-anchored context menu on Color clip thumbnails for applying, appending, resetting, locking, and grouping grades.
 * 日本語: カラーページのクリップサムネイル上でグレード適用・追記・リセット・ロック・グループ割当を行う右クリックメニュー。
 */
@Composable
internal fun ClipThumbnailGradeContextMenu(
    expanded: Boolean,
    cursorOffsetPx: Offset = Offset.Zero,
    onDismiss: () -> Unit,
    clickedClip: TimelineClip,
    activeClip: TimelineClip?,
    timelineId: String?,
    project: ResolveProject,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    activeGalleryAlbum: String = "Stills 1"
) {
    val context = LocalContext.current
    var showNewGroupDialog by remember(clickedClip.id) { mutableStateOf(false) }
    var newGroupNameBuffer by remember(clickedClip.id) { mutableStateOf("") }

    fun mutateClickedClip(domain: UndoStackDomain = UndoStackDomain.COLOR_AND_PHOTO, banner: String, transform: (TimelineClip) -> TimelineClip) {
        val tid = timelineId ?: return
        controller.mutateProject(domain = domain, bannerMessage = banner) { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != tid) tl
                    else tl.copy(clips = tl.clips.map { c -> if (c.id == clickedClip.id) transform(c) else c })
                }
            )
        }
    }

    val versionNames = clickedClip.gradeVersionNames.ifEmpty { listOf("Version 1") }

    ResolveCursorContextMenu(
        expanded = expanded,
        cursorOffsetPx = cursorOffsetPx,
        onDismissRequest = onDismiss,
        items = listOf(
            ResolveContextMenuEntry(
                label = "Copy Grade",
                onClick = {
                    val cloned = resolveDonorClipGradeClone(clickedClip, project)
                    controller.updateUi {
                        it.copy(
                            clipboardGradeNodeGraph = cloned,
                            statusBannerMessage = "Copied grade from ${clickedClip.name}"
                        )
                    }
                }
            ),
            ResolveContextMenuEntry(
                label = "Apply Grade",
                onClick = {
                    val clipboard = state.clipboardGradeNodeGraph
                    if (clickedClip.id == activeClip?.id && clipboard != null) {
                        applyGradeOntoActiveClip(
                            controller = controller,
                            timelineId = timelineId,
                            activeClip = activeClip,
                            donorGraph = clipboard,
                            donorInputSizing = null,
                            banner = "Applied Grade to ${activeClip.name}"
                        )
                    } else {
                        val cloned = resolveDonorClipGradeClone(clickedClip, project)
                        applyGradeOntoActiveClip(
                            controller = controller,
                            timelineId = timelineId,
                            activeClip = activeClip ?: clickedClip,
                            donorGraph = cloned,
                            donorInputSizing = clickedClip.inputSizing,
                            banner = "Copied grade from ${clickedClip.name}"
                        )
                    }
                }
            ),
            ResolveContextMenuEntry(
                label = "Append Node Graph",
                onClick = {
                    val clipboard = state.clipboardGradeNodeGraph
                    val donor = if (clickedClip.id == activeClip?.id && clipboard != null) {
                        clipboard
                    } else {
                        resolveDonorClipGradeClone(clickedClip, project)
                    }
                    appendGradeOntoActiveClip(
                        controller = controller,
                        timelineId = timelineId,
                        activeClip = activeClip ?: clickedClip,
                        donorGraph = donor,
                        banner = "Appended Node Graph from ${clickedClip.name}"
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = if (controller.uiState.value.userPreferences.uiLanguage.startsWith("ja", ignoreCase = true)) {
                    "このクリップにショットマッチ"
                } else {
                    "Shot Match to This Clip"
                },
                enabled = activeClip != null && activeClip.id != clickedClip.id && !activeClip.isNodeGraphLocked,
                onClick = {
                    val targetClip = activeClip ?: return@ResolveContextMenuEntry
                    if (targetClip.isNodeGraphLocked || targetClip.colorNodeGraph.nodes.any { it.isLocked }) {
                        controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
                        return@ResolveContextMenuEntry
                    }
                    val tl = project.timelines.firstOrNull { it.id == timelineId } ?: project.activeTimeline
                    val ph = tl?.playheadFrame ?: targetClip.recordStartFrame
                    val (projW, projH) = resolveEffectiveTimelineDimensions(project, tl)
                    val matchW = min(max(projW, 320), 960).coerceAtLeast(160)
                    val matchH = ((matchW.toFloat() / projW) * projH).roundToInt().coerceAtLeast(90)

                    val donorMedia = project.mediaPool.firstOrNull { it.id == clickedClip.mediaPoolItemId }
                    val (donorRaw, donorAlreadyWorking) = TimelineFrameCompositor.decodeColorPageClipSourcePixels(
                        context,
                        project,
                        tl,
                        clickedClip,
                        donorMedia,
                        clickedClip.recordStartFrame,
                        matchW,
                        matchH,
                        customLuts = controller.customLuts
                    )
                    // Evaluate reference clip in working space WITHOUT applyRcmOutputTransform = true (matching clipPreRef's space!)
                    val refGraded = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                        sourcePixels = donorRaw,
                        width = matchW,
                        height = matchH,
                        project = project,
                        clip = clickedClip,
                        mediaItem = donorMedia,
                        customLuts = controller.customLuts,
                        applyRcmOutputTransform = false,
                        localClipFrame = 0L,
                        alreadyInTimelineWorkingSpace = donorAlreadyWorking
                    )

                    val targetMedia = project.mediaPool.firstOrNull { it.id == targetClip.mediaPoolItemId }
                    val targetEvalFrame = ph.coerceIn(
                        targetClip.recordStartFrame,
                        (targetClip.recordEndFrame - 1L).coerceAtLeast(targetClip.recordStartFrame)
                    )
                    val (targetBase, targetAlreadyWorking) = TimelineFrameCompositor.decodeColorPageClipSourcePixels(
                        context,
                        project,
                        tl,
                        targetClip,
                        targetMedia,
                        targetEvalFrame,
                        matchW,
                        matchH,
                        customLuts = controller.customLuts
                    )
                    val targetLocalFrame = (targetEvalFrame - targetClip.recordStartFrame)
                        .coerceIn(0L, (targetClip.durationFrames - 1L).coerceAtLeast(0L))
                    val (curTargetGraph, _) = ColorGradingEngine.resolveEffectiveClipGrade(
                        targetClip,
                        targetMedia,
                        targetLocalFrame
                    )
                    val baseTargetNode = curTargetGraph.nodes.firstOrNull { it.id == curTargetGraph.selectedNodeId }
                        ?: curTargetGraph.nodes.firstOrNull()
                        ?: ColorNode(id = "node_01", nodeNumber = 1)
                    val cleanTargetMap = HashMap<String, IntArray>(1)
                    ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                        sourcePixels = targetBase,
                        width = matchW,
                        height = matchH,
                        project = project,
                        clip = targetClip,
                        mediaItem = targetMedia,
                        customLuts = controller.customLuts,
                        applyRcmOutputTransform = false,
                        localClipFrame = targetLocalFrame,
                        highlightStackLevel = ColorNodeStackLevel.CLIP,
                        alreadyInTimelineWorkingSpace = targetAlreadyWorking,
                        captureActiveStackCleanNodeInputId = baseTargetNode.id,
                        capturedCleanNodeInputOut = cleanTargetMap
                    )
                    val clipPreRef = cleanTargetMap[baseTargetNode.id] ?: targetBase
                    val matchedNode = ColorGradingEngine.computeShotMatchNode(
                        sourcePixels = clipPreRef,
                        srcWidth = matchW,
                        srcHeight = matchH,
                        referencePixels = refGraded,
                        refWidth = matchW,
                        refHeight = matchH,
                        baseNode = baseTargetNode
                    )
                    val nextGraph = curTargetGraph.copy(
                        nodes = curTargetGraph.nodes.map { n -> if (n.id == matchedNode.id) matchedNode else n }
                    )
                    applyGradeOntoActiveClip(
                        controller = controller,
                        timelineId = timelineId,
                        activeClip = targetClip,
                        donorGraph = nextGraph,
                        donorInputSizing = null,
                        banner = "Shot Matched ${targetClip.name} to ${clickedClip.name}"
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = "Reset Node Graph",
                isDividerAfter = true,
                onClick = { resetClickedClipNodeGraph(controller, timelineId, clickedClip) }
            ),
            ResolveContextMenuEntry(
                label = "Local Versions",
                children = buildList {
                    add(
                        ResolveContextMenuEntry(
                            label = "Create New Version",
                            isDividerAfter = true,
                            onClick = {
                                var n = versionNames.size + 1
                                while ("Version $n" in versionNames) n++
                                val newVerName = "Version $n"
                                mutateClickedClip(banner = "Created $newVerName on ${clickedClip.name}") { c ->
                                    val savedMap = c.extraGradeVersions + (c.activeGradeVersionName to c.colorNodeGraph)
                                    val clonedCur = cloneColorNodeGraphFreshIds(c.colorNodeGraph)
                                    c.copy(
                                        useRemoteGrades = false,
                                        gradeVersionNames = c.gradeVersionNames.ifEmpty { listOf("Version 1") } + newVerName,
                                        activeGradeVersionName = newVerName,
                                        colorNodeGraph = clonedCur,
                                        extraGradeVersions = savedMap + (newVerName to clonedCur)
                                    )
                                }
                            }
                        )
                    )
                    versionNames.forEachIndexed { idx, verName ->
                        add(
                            ResolveContextMenuEntry(
                                label = "Load: $verName",
                                isChecked = !clickedClip.useRemoteGrades && clickedClip.activeGradeVersionName == verName,
                                isDividerAfter = idx == versionNames.lastIndex,
                                onClick = {
                                    mutateClickedClip(banner = "Loaded $verName on ${clickedClip.name}") { c ->
                                        val savedMap = c.extraGradeVersions + (c.activeGradeVersionName to c.colorNodeGraph)
                                        val targetGraph = savedMap[verName]?.let(::cloneColorNodeGraphFreshIds)
                                            ?: cloneColorNodeGraphFreshIds(c.colorNodeGraph)
                                        c.copy(
                                            useRemoteGrades = false,
                                            activeGradeVersionName = verName,
                                            colorNodeGraph = targetGraph,
                                            extraGradeVersions = savedMap + (verName to targetGraph)
                                        )
                                    }
                                }
                            )
                        )
                    }
                    add(
                        ResolveContextMenuEntry(
                            label = "Delete Current Version",
                            enabled = versionNames.size > 1 && !clickedClip.useRemoteGrades,
                            onClick = {
                                mutateClickedClip(banner = "Deleted ${clickedClip.activeGradeVersionName} on ${clickedClip.name}") { c ->
                                    val remaining = c.gradeVersionNames.filterNot { it == c.activeGradeVersionName }.ifEmpty { listOf("Version 1") }
                                    val fallbackVer = remaining.first()
                                    val nextMap = c.extraGradeVersions - c.activeGradeVersionName
                                    val nextGraph = nextMap[fallbackVer]?.let(::cloneColorNodeGraphFreshIds) ?: ColorNodeGraph.defaultSingleNode()
                                    c.copy(
                                        gradeVersionNames = remaining,
                                        activeGradeVersionName = fallbackVer,
                                        colorNodeGraph = nextGraph,
                                        extraGradeVersions = nextMap
                                    )
                                }
                            }
                        )
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = "Group",
                children = buildList {
                    add(
                        ResolveContextMenuEntry(
                            label = "Create New Group...",
                            isDividerAfter = project.colorGroups.isNotEmpty(),
                            onClick = {
                                newGroupNameBuffer = "Group ${project.colorGroups.size + 1}"
                                showNewGroupDialog = true
                            }
                        )
                    )
                    project.colorGroups.forEachIndexed { idx, grp ->
                        add(
                            ResolveContextMenuEntry(
                                label = "Assign to: ${grp.name}",
                                isChecked = clickedClip.colorGroupId == grp.id,
                                isDividerAfter = idx == project.colorGroups.lastIndex,
                                onClick = {
                                    mutateClickedClip(banner = "Assigned ${clickedClip.name} to ${grp.name}") { c ->
                                        c.copy(colorGroupId = grp.id)
                                    }
                                }
                            )
                        )
                    }
                    add(
                        ResolveContextMenuEntry(
                            label = "Remove from Group",
                            enabled = clickedClip.colorGroupId != null,
                            onClick = {
                                mutateClickedClip(banner = "Removed ${clickedClip.name} from Color Group") { c ->
                                    c.copy(colorGroupId = null)
                                }
                            }
                        )
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = "Use Remote Grades",
                isChecked = clickedClip.useRemoteGrades,
                onClick = { toggleClickedClipRemoteGrades(controller, timelineId, clickedClip) }
            ),
            ResolveContextMenuEntry(
                label = "Lock Node Graph",
                isChecked = clickedClip.isNodeGraphLocked,
                isDividerAfter = true,
                onClick = {
                    val nextLocked = !clickedClip.isNodeGraphLocked
                    mutateClickedClip(
                        banner = if (nextLocked) "Locked Node Graph on ${clickedClip.name}" else "Unlocked Node Graph on ${clickedClip.name}"
                    ) { c ->
                        c.copy(isNodeGraphLocked = nextLocked)
                    }
                }
            ),
            ResolveContextMenuEntry(
                label = "Grab Still",
                onClick = {
                    val tl = project.timelines.firstOrNull { it.id == timelineId } ?: project.activeTimeline
                    val isPg = activeGalleryAlbum == "Gallery Grade 1"
                    val nextIdx = (if (isPg) state.powerGradeStills.size else project.galleryStills.size) + 1
                    val still = buildGalleryStillForClip(
                        context = context,
                        controller = controller,
                        project = project,
                        timeline = tl,
                        clip = clickedClip,
                        albumName = activeGalleryAlbum,
                        isPowerGrade = isPg,
                        seqIndex = nextIdx
                    )
                    if (isPg) {
                        controller.updateUi {
                            it.copy(
                                powerGradeStills = it.powerGradeStills + still,
                                colorReferenceStillId = still.id,
                                statusBannerMessage = "Grabbed Gallery Still ${still.label} from ${clickedClip.name}"
                            )
                        }
                    } else {
                        controller.mutateProject(
                            domain = UndoStackDomain.COLOR_AND_PHOTO,
                            bannerMessage = "Grabbed Still ${still.label} from ${clickedClip.name}"
                        ) { proj ->
                            proj.copy(galleryStills = proj.galleryStills + still)
                        }
                        controller.updateUi { it.copy(colorReferenceStillId = still.id) }
                    }
                }
            ),
            ResolveContextMenuEntry(
                label = "Set as Timeline Wipe Reference",
                onClick = {
                    controller.updateUi {
                        it.copy(
                            colorPhotoUi = it.colorPhotoUi.copy(
                                wipeSourceMode = "Timeline",
                                wipeTimelineClipId = clickedClip.id
                            ),
                            colorReferenceWipeActive = true,
                            colorSplitScreenWipe = true,
                            colorSplitScreenMode = SplitScreenCompareMode.OFF,
                            statusBannerMessage = "Timeline Wipe Reference: ${clickedClip.name}"
                        )
                    }
                }
            ),
            ResolveContextMenuEntry(
                label = "Generate LUT",
                isDividerAfter = true,
                children = listOf(33, 65).map { lutSize ->
                    ResolveContextMenuEntry(
                        label = "$lutSize Point Cube",
                        onClick = {
                            val tl = project.timelines.firstOrNull { it.id == timelineId } ?: project.activeTimeline
                            val cMedia = project.mediaPool.firstOrNull { it.id == clickedClip.mediaPoolItemId }
                            val clipTag = clickedClip.name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(18)
                            val lutTitle = "${clipTag}_${lutSize}pt_${state.customLutNames.size + 1}"
                            val cubeText = CubeLutEngine.generateCubeFromMultiLevelPipeline(
                                project,
                                tl,
                                clickedClip,
                                cMedia,
                                customLuts = controller.customLuts,
                                size = lutSize,
                                title = lutTitle
                            )
                            runCatching {
                                val outDir = java.io.File(context.filesDir, "luts").apply { mkdirs() }
                                java.io.File(outDir, "$lutTitle.cube").writeText(cubeText)
                            }
                            controller.importCubeLutText(lutTitle, cubeText, applyToActiveNode = false)
                        }
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = "Clip Color",
                children = ResolveStandardClipColors.map { (cName, cVal) ->
                    ResolveContextMenuEntry(
                        label = cName,
                        swatchColor = cVal,
                        isChecked = clickedClip.clipColor.equals(cName, ignoreCase = true),
                        onClick = {
                            mutateClickedClip(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                banner = "Set Clip Color: $cName"
                            ) { c -> c.copy(clipColor = cName) }
                        }
                    )
                } + ResolveContextMenuEntry(
                    label = "Clear Clip Color",
                    enabled = clickedClip.clipColor.isNotBlank(),
                    onClick = {
                        mutateClickedClip(
                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                            banner = "Cleared Clip Color"
                        ) { c -> c.copy(clipColor = "") }
                    }
                )
            ),
            ResolveContextMenuEntry(
                label = "Flags",
                isDividerAfter = true,
                children = ResolveStandardFlagColors.map { (fName, fVal) ->
                    val hasFlag = clickedClip.flags.any { it.equals(fName, ignoreCase = true) }
                    ResolveContextMenuEntry(
                        label = fName,
                        swatchColor = fVal,
                        isChecked = hasFlag,
                        onClick = {
                            mutateClickedClip(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                banner = if (hasFlag) "Removed $fName Flag" else "Added $fName Flag"
                            ) { c ->
                                val nextFlags = if (hasFlag) {
                                    c.flags.filterNot { it.equals(fName, ignoreCase = true) }
                                } else {
                                    c.flags + fName
                                }
                                c.copy(flags = nextFlags)
                            }
                        }
                    )
                } + ResolveContextMenuEntry(
                    label = "Clear Flags",
                    enabled = clickedClip.flags.isNotEmpty(),
                    onClick = {
                        mutateClickedClip(
                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                            banner = "Cleared Flags on ${clickedClip.name}"
                        ) { c -> c.copy(flags = emptyList()) }
                    }
                )
            ),
            ResolveContextMenuEntry(
                label = "Find in Media Pool",
                enabled = clickedClip.mediaPoolItemId != null,
                onClick = {
                    val mid = clickedClip.mediaPoolItemId ?: return@ResolveContextMenuEntry
                    val mediaObj = project.mediaPool.firstOrNull { it.id == mid }
                    controller.updateUi {
                        it.copy(
                            colorShowLightbox = false,
                            colorShowMediaPool = true,
                            colorShowGallery = false,
                            colorShowLuts = false,
                            selectedMediaPoolItemIds = setOf(mid),
                            sourceViewerMediaId = mid,
                            selectedBinId = mediaObj?.binId ?: it.selectedBinId,
                            statusBannerMessage = "Found '${mediaObj?.name ?: clickedClip.name}' in Media Pool"
                        )
                    }
                }
            )
        )
    )

    if (showNewGroupDialog) {
        AlertDialog(
            onDismissRequest = {
                showNewGroupDialog = false
                controller.updateUi { it.copy(isTextFieldFocused = false) }
            },
            containerColor = ResolveColors.ElevatedCardBg,
            title = {
                Text("Create New Color Group", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            },
            text = {
                ResolveTextField(
                    value = newGroupNameBuffer,
                    onValueChange = { newGroupNameBuffer = it },
                    placeholder = "Group Name",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val tid = timelineId
                        val finalName = newGroupNameBuffer.trim().ifBlank { "Group ${project.colorGroups.size + 1}" }
                        val gid = "grp_${System.nanoTime() % 100000}"
                        val newGrp = ColorGroup(id = gid, name = finalName)
                        controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Created Color Group $finalName") { proj ->
                            proj.copy(
                                colorGroups = proj.colorGroups + newGrp,
                                timelines = if (tid == null) proj.timelines else proj.timelines.map { tl ->
                                    if (tl.id != tid) tl
                                    else tl.copy(clips = tl.clips.map { c -> if (c.id == clickedClip.id) c.copy(colorGroupId = gid) else c })
                                }
                            )
                        }
                        showNewGroupDialog = false
                        controller.updateUi { it.copy(isTextFieldFocused = false) }
                    }
                ) {
                    Text("OK", color = ResolveColors.CoralRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showNewGroupDialog = false
                        controller.updateUi { it.copy(isTextFieldFocused = false) }
                    }
                ) {
                    Text("Cancel", color = ResolveColors.TextSecondary)
                }
            }
        )
    }
}

