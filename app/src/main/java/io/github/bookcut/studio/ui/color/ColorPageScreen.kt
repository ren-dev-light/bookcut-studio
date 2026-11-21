/**
 * BookCut Studio Color Page Primary Workspace & Multi-Stack Grading Orchestrator (`ui.color`).
 *
 * Coordinates the 4-level node stack (`Group Pre-Clip`, `Clip`, `Group Post-Clip`, `Timeline`),
 * asynchronous dual-precision frame evaluation (`FAST_SCRUB` / `PLAYBACK_STREAM` live preview +
 * debounced `FRAME_ACCURATE` paused refinement), per-node 48x27 thumbnail capture, locked-node
 * & Shared Node reconciliation, multi-clip ripple grading, `.cube` 3D LUT generation, Shot Match,
 * upper 3-pane workspace layout, lower grading deck, and floating scopes window.
 *
 * 日本語 (Japanese):
 * BookCut Studio カラーページのメインワークスペースおよびマルチスタック・グレーディング統合コントローラ (`ui.color`)。
 * 4階層ノードスタック (`Group Pre-Clip` / `Clip` / `Group Post-Clip` / `Timeline`) の切替、
 * 非同期2段階フレーム評価（再生・スクラブ時の高速プレビューと一時停止時の高精度フレーム再評価）、
 * ノード別サムネイル生成、ノードロック保護と共有ノード (`Shared Node`) 同期、複数選択クリップへのリップル反映、
 * 33/65点 `.cube` 3D LUT書き出し、ショットマッチ、上部3ペイン構成および下部グレーディングデッキを統括します。
 */
package io.github.bookcut.studio.ui.color

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.state.SplitScreenCompareMode
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.color.CubeLutEngine
import io.github.bookcut.studio.engine.color.ResolveGlColorRenderer
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Top-level `@Composable` workspace for the BookCut Studio Color Page.
 * 日本語: BookCut Studio カラーページ全体のレイアウト・非同期評価・ノードグラフ更新を統括するトップレベル `@Composable` 画面。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun ColorPageScreen(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val disabledVideoTracks = remember(timeline?.tracks) {
        timeline?.tracks
            ?.filter { it.type == TrackType.VIDEO && !it.isEnabled }
            ?.map { it.index }
            ?.toSet()
            .orEmpty()
    }
    val videoClips = remember(timeline?.clips, disabledVideoTracks) {
        timeline?.clips
            ?.filter { it.trackType == TrackType.VIDEO && it.trackIndex !in disabledVideoTracks }
            ?.sortedBy { it.recordStartFrame }
            .orEmpty()
    }
    val playheadFrame = timeline?.playheadFrame ?: 0L

    val activeClip = remember(videoClips, state.selectedTimelineClipIds, playheadFrame, project.mediaPool) {
        val mediaById = project.mediaPool.associateBy { it.id }
        fun isDeprioritizedAutoClip(c: TimelineClip): Boolean {
            val m = c.mediaPoolItemId?.let { mediaById[it] }
            if (TimelineFrameCompositor.isAdjustmentClip(c, m)) return true
            if (c.generatorType != null || c.ografTemplateId != null) return true
            if (m?.type in setOf(MediaItemType.TITLE, MediaItemType.GENERATOR, MediaItemType.OGRAF, MediaItemType.LOTTIE)) return true
            if (m == null && c.properties.textContent.isNotBlank()) return true
            return false
        }
        val atPlayhead = videoClips.filter {
            it.enabled && playheadFrame >= it.recordStartFrame && playheadFrame < it.recordEndFrame
        }
        when {
            atPlayhead.isNotEmpty() -> {
                atPlayhead.firstOrNull { it.id in state.selectedTimelineClipIds }
                    ?: atPlayhead.filterNot(::isDeprioritizedAutoClip).maxByOrNull { it.trackIndex }
                    ?: atPlayhead.maxByOrNull { it.trackIndex }
            }
            else -> videoClips.firstOrNull { it.id in state.selectedTimelineClipIds }
        }
    }

    // Full-Screen Lightbox Mode Mutation
    if (state.colorShowLightbox) {
        ColorLightboxFullScreen(
            state = state,
            project = project,
            clips = videoClips,
            activeClip = activeClip,
            activeClipId = activeClip?.id,
            timelineId = timeline?.id,
            controller = controller
        )
        return
    }

    val activeStackLevel = state.colorNodeStackLevel
    val activeGroup = remember(project.colorGroups, activeClip?.colorGroupId) {
        project.colorGroups.firstOrNull { it.id == activeClip?.colorGroupId }
    }
    val effectiveStackLevel = when {
        activeStackLevel == ColorNodeStackLevel.TIMELINE -> ColorNodeStackLevel.TIMELINE
        activeClip == null -> ColorNodeStackLevel.TIMELINE
        (activeStackLevel == ColorNodeStackLevel.GROUP_PRE_CLIP || activeStackLevel == ColorNodeStackLevel.GROUP_POST_CLIP) && activeGroup == null -> ColorNodeStackLevel.CLIP
        else -> activeStackLevel
    }
    val isTimelineGraphLevel = effectiveStackLevel == ColorNodeStackLevel.TIMELINE

    val mediaItem = remember(project.mediaPool, activeClip?.mediaPoolItemId) {
        project.mediaPool.firstOrNull { it.id == activeClip?.mediaPoolItemId }
    }

    val localFrame = if (activeClip != null) {
        (playheadFrame - activeClip.recordStartFrame)
            .coerceIn(0L, (activeClip.durationFrames - 1L).coerceAtLeast(0L))
    } else 0L
    val sourceFrame = activeClip?.computeSourceFrameAt(playheadFrame) ?: localFrame

    val resolvedClipGradePair = remember(
        activeClip?.id,
        activeClip?.colorNodeGraph,
        activeClip?.inputSizing,
        activeClip?.useRemoteGrades,
        activeClip?.colorKeyframes,
        mediaItem?.remoteColorNodeGraph,
        localFrame
    ) {
        if (activeClip != null) {
            ColorGradingEngine.resolveEffectiveClipGrade(activeClip, mediaItem, localFrame)
        } else null
    }

    val rawActiveGraph = when (effectiveStackLevel) {
        ColorNodeStackLevel.GROUP_PRE_CLIP -> activeGroup?.preClipGraph ?: resolvedClipGradePair?.first ?: ColorNodeGraph.defaultSingleNode()
        ColorNodeStackLevel.GROUP_POST_CLIP -> activeGroup?.postClipGraph ?: resolvedClipGradePair?.first ?: ColorNodeGraph.defaultSingleNode()
        ColorNodeStackLevel.TIMELINE -> timeline?.timelineNodeGraph ?: ColorNodeGraph.defaultSingleNode()
        ColorNodeStackLevel.CLIP -> resolvedClipGradePair?.first ?: activeClip?.colorNodeGraph ?: timeline?.timelineNodeGraph ?: ColorNodeGraph.defaultSingleNode()
    }
    val activeGraph = remember(rawActiveGraph, project.sharedNodes) {
        resolveGraphSharedNodes(rawActiveGraph, project.sharedNodes)
    }
    val activeNode = activeGraph.nodes.firstOrNull { it.id == activeGraph.selectedNodeId }
        ?: activeGraph.nodes.firstOrNull()
        ?: ColorNode(id = "node_01", nodeNumber = 1)

    // Auto-enable Qualifier Eyedropper ONLY on tab transition into "Qualifier" so Picker toggle can turn it OFF while staying on Qualifier!
    var prevCenterPaletteTab by remember { mutableStateOf(state.colorCenterPaletteTab) }
    LaunchedEffect(state.colorCenterPaletteTab) {
        if (state.colorCenterPaletteTab == "Qualifier" && prevCenterPaletteTab != "Qualifier") {
            controller.updateUi {
                if (it.colorQualifierEyedropperActive) it else it.copy(colorQualifierEyedropperActive = true)
            }
        }
        prevCenterPaletteTab = state.colorCenterPaletteTab
    }

    // Keep colorReferenceWipeActive & colorSplitScreenWipe unified and decouple SplitScreenCompareMode when Wipe activates
    LaunchedEffect(state.colorReferenceWipeActive, state.colorSplitScreenWipe) {
        val either = state.colorReferenceWipeActive || state.colorSplitScreenWipe
        if (either && (!state.colorReferenceWipeActive || !state.colorSplitScreenWipe || state.colorSplitScreenMode != SplitScreenCompareMode.OFF)) {
            controller.updateUi {
                it.copy(
                    colorReferenceWipeActive = true,
                    colorSplitScreenWipe = true,
                    colorSplitScreenMode = SplitScreenCompareMode.OFF
                )
            }
        }
    }

    val effectiveHighlightMode = when {
        state.colorHighlightMode != HighlightViewMode.OFF -> state.colorHighlightMode
        state.colorHighlightMattePreview -> HighlightViewMode.COLOR
        else -> HighlightViewMode.OFF
    }
    val isHighlightOn = effectiveHighlightMode != HighlightViewMode.OFF

    var activeGalleryAlbum by remember { mutableStateOf("Stills 1") }
    var chartCorners by remember {
        mutableStateOf(
            listOf(
                CurveControlPoint(0.22f, 0.22f),
                CurveControlPoint(0.78f, 0.22f),
                CurveControlPoint(0.78f, 0.78f),
                CurveControlPoint(0.22f, 0.78f)
            )
        )
    }

    val context = LocalContext.current
    val (projW, projH) = resolveEffectiveTimelineDimensions(project, timeline)
    val timelineFps = resolveEffectiveTimelineFps(project, timeline)
    val isVertical = projH > projW || (timeline?.useCustomSettings != true && project.settings.isVerticalAspect)

    val scopeColorSpace = if (project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB) {
        ColorScienceEngine.resolveProjectOutputColorSpace(project.settings)
    } else {
        state.colorCieGamutOverlay
    }
    val scopeGamma = if (project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB) {
        ColorScienceEngine.resolveProjectOutputGamma(project.settings)
    } else {
        ResolveGammaCurve.GAMMA_2_4
    }

    val (liveColorW, liveColorH) = remember(projW, projH, isVertical) {
        val maxEdge = min(max(projW, projH).coerceAtLeast(320), 960)
        if (!isVertical && projW >= projH) {
            val h = ((maxEdge.toFloat() / projW) * projH).roundToInt().coerceAtLeast(64) and 0xFFFE
            (maxEdge and 0xFFFE) to h
        } else {
            val w = ((maxEdge.toFloat() / projH) * projW).roundToInt().coerceAtLeast(64) and 0xFFFE
            w to (maxEdge and 0xFFFE)
        }
    }
    val (pausedColorW, pausedColorH) = remember(projW, projH, isVertical) {
        val maxEdge = min(max(projW, projH).coerceAtLeast(320), 1280)
        if (!isVertical && projW >= projH) {
            val h = ((maxEdge.toFloat() / projW) * projH).roundToInt().coerceAtLeast(64) and 0xFFFE
            (maxEdge and 0xFFFE) to h
        } else {
            val w = ((maxEdge.toFloat() / projH) * projW).roundToInt().coerceAtLeast(64) and 0xFFFE
            w to (maxEdge and 0xFFFE)
        }
    }

    val glRenderer = remember { ResolveGlColorRenderer() }
    LaunchedEffect(activeNode, state.bypassColorAndFusion, state.customLutNames) {
        glRenderer.updateColorNode(activeNode, bypass = state.bypassColorAndFusion)
        val customLut = controller.customLuts[activeNode.lutPathOrBuiltInId]
            ?: controller.customLuts[activeNode.lutName]
        if (customLut != null) {
            glRenderer.updateLut3D(customLut)
        }
    }

    val allReferenceStills = remember(project.galleryStills, state.powerGradeStills) {
        project.galleryStills + state.powerGradeStills
    }

    fun buildColorBundle(w: Int, h: Int, precision: DecodePrecision): ColorEvaluatedBundle =
        buildColorPageBundle(
            context = context,
            state = state,
            controller = controller,
            project = project,
            timeline = timeline,
            videoClips = videoClips,
            activeClip = activeClip,
            mediaItem = mediaItem,
            allReferenceStills = allReferenceStills,
            playheadFrame = playheadFrame,
            sourceFrame = sourceFrame,
            localFrame = localFrame,
            projW = projW,
            projH = projH,
            effectiveStackLevel = effectiveStackLevel,
            isTimelineGraphLevel = isTimelineGraphLevel,
            activeNode = activeNode,
            effectiveHighlightMode = effectiveHighlightMode,
            isHighlightOn = isHighlightOn,
            scopeColorSpace = scopeColorSpace,
            scopeGamma = scopeGamma,
            w = w,
            h = h,
            precision = precision
        )

    var asyncColorBundle by remember { mutableStateOf<ColorEvaluatedBundle?>(null) }
    val evalHolder = remember {
        object {
            @Volatile var eval: (Int, Int, DecodePrecision) -> ColorEvaluatedBundle = { w, h, p -> buildColorBundle(w, h, p) }
            @Volatile var liveW: Int = liveColorW
            @Volatile var liveH: Int = liveColorH
            @Volatile var pausedW: Int = pausedColorW
            @Volatile var pausedH: Int = pausedColorH
            @Volatile var hasMediaUri: Boolean = mediaItem?.filePathOrUri?.isNotBlank() == true
        }
    }
    evalHolder.eval = { w, h, p -> buildColorBundle(w, h, p) }
    evalHolder.liveW = liveColorW
    evalHolder.liveH = liveColorH
    evalHolder.pausedW = pausedColorW
    evalHolder.pausedH = pausedColorH
    evalHolder.hasMediaUri = mediaItem?.filePathOrUri?.isNotBlank() == true

    val latestIsPlaying = rememberUpdatedState(state.isPlaying)
    val latestFrame = rememberUpdatedState(playheadFrame)
    val colorEvalSignal = remember { Channel<Unit>(Channel.CONFLATED) }

    LaunchedEffect(
        mediaItem?.id,
        mediaItem?.filePathOrUri,
        mediaItem?.proceduralPatternId,
        mediaItem?.inputColorSpace,
        mediaItem?.inputGamma,
        mediaItem?.bypassColorManagement,
        mediaItem?.remoteColorNodeGraph,
        mediaItem?.photoVersions,
        mediaItem?.activePhotoVersionIndex,
        playheadFrame,
        sourceFrame,
        localFrame,
        state.isPlaying,
        project.settings,
        project.mediaPool,
        project.colorGroups,
        project.sharedNodes,
        project.galleryStills,
        state.powerGradeStills,
        activeClip?.id,
        activeClip?.trackIndex,
        activeClip?.properties,
        activeClip?.fusionComposition,
        activeClip?.colorNodeGraph,
        activeClip?.inputSizing,
        activeClip?.colorGroupId,
        activeClip?.useRemoteGrades,
        activeClip?.bypassColorManagement,
        activeClip?.colorKeyframes,
        timeline?.useCustomSettings,
        timeline?.customWidth,
        timeline?.customHeight,
        timeline?.clips,
        timeline?.tracks,
        timeline?.timelineNodeGraph,
        timeline?.outputSizing,
        timeline?.outputBlankingRatio,
        state.bypassColorAndFusion,
        state.colorUnmixActive,
        state.colorHighlightMattePreview,
        state.colorHighlightMode,
        state.colorReferenceWipeActive,
        state.colorSplitScreenWipe,
        state.colorReferenceWipeMode,
        state.colorReferenceWipePosition,
        state.colorReferenceWipeInvert,
        state.colorReferenceStillId,
        state.colorReferenceSizing,
        state.colorWipeSourceMode,
        state.colorWipeTimelineClipId,
        state.colorSplitScreenMode,
        state.colorScopeLowPassFilter,
        state.colorScopeExtents,
        state.colorCieGamutOverlay,
        state.customLutNames,
        effectiveStackLevel,
        activeNode.id,
        liveColorW,
        liveColorH,
        pausedColorW,
        pausedColorH
    ) {
        colorEvalSignal.trySend(Unit)
    }

    LaunchedEffect(Unit) {
        for (sig in colorEvalSignal) {
            if (!isActive) break
            val playing = latestIsPlaying.value
            val startF = latestFrame.value
            val fastPrec = if (playing) DecodePrecision.PLAYBACK_STREAM else DecodePrecision.FAST_SCRUB
            val lw = evalHolder.liveW
            val lh = evalHolder.liveH
            val fastBundle = withContext(Dispatchers.Default) {
                evalHolder.eval(lw, lh, fastPrec)
            }
            asyncColorBundle = fastBundle

            val pw = evalHolder.pausedW
            val ph = evalHolder.pausedH
            if (!playing && colorEvalSignal.isEmpty && (pw > lw || evalHolder.hasMediaUri)) {
                delay(55L)
                if (colorEvalSignal.isEmpty && !latestIsPlaying.value && latestFrame.value == startF) {
                    val fullBundle = withContext(Dispatchers.Default) {
                        evalHolder.eval(pw, ph, DecodePrecision.FRAME_ACCURATE)
                    }
                    if (colorEvalSignal.isEmpty && latestFrame.value == startF) {
                        asyncColorBundle = fullBundle
                    }
                }
            }
        }
    }

    val activeColorBundle = asyncColorBundle ?: remember(activeClip?.id, mediaItem?.filePathOrUri, isVertical) {
        if (activeClip != null && mediaItem?.filePathOrUri.isNullOrBlank()) {
            val initW = if (isVertical) 180 else 320
            val initH = if (isVertical) 320 else 180
            buildColorBundle(initW, initH, DecodePrecision.FAST_SCRUB)
        } else {
            val initW = if (isVertical) 36 else 64
            val initH = if (isVertical) 64 else 36
            val blk = IntArray(initW * initH) { 0xFF000000.toInt() }
            val blkScopes = VideoScopesEngine.analyzeFrame(
                argbPixels = blk,
                width = initW,
                height = initH,
                colorSpace = scopeColorSpace,
                gamma = scopeGamma
            )
            ColorEvaluatedBundle(
                rawPixels = blk,
                alreadyInWorkingSpace = false,
                cleanNodeInputPixels = blk,
                gradedPixels = blk.copyOf(),
                wipedPixels = blk.copyOf(),
                width = initW,
                height = initH,
                scopes = blkScopes,
                inputScopes = blkScopes,
                bitmap = createSafeColorBitmap(blk, initW, initH)
            )
        }
    }

    val evalW = activeColorBundle.width
    val evalH = activeColorBundle.height
    val rawPixels = activeColorBundle.rawPixels
    val alreadyInWorkingSpace = activeColorBundle.alreadyInWorkingSpace
    val cleanNodeInputPixels = activeColorBundle.cleanNodeInputPixels
    val gradedPixels = activeColorBundle.gradedPixels
    val wipedPixels = activeColorBundle.wipedPixels
    val scopeAnalysis = activeColorBundle.scopes
    val inputScopeAnalysis = activeColorBundle.inputScopes
    val gradedBitmap = activeColorBundle.bitmap

    // Single-pass 48x27 per-node preview thumbnails for ColorNodeEditorPanel via capturePerNodeOutputs
    val nodeThumbBitmaps = remember(rawPixels, evalW, evalH, activeGraph, project.sharedNodes, state.customLutNames, project.settings.lut3dInterpolation, localFrame) {
        if (rawPixels.isEmpty() || evalW <= 0 || evalH <= 0 || activeGraph.nodes.isEmpty()) {
            emptyMap()
        } else {
            val tw = 48
            val th = 27
            val miniRaw = IntArray(tw * th) { idx ->
                val sx = ((idx % tw) * evalW / tw).coerceIn(0, evalW - 1)
                val sy = ((idx / tw) * evalH / th).coerceIn(0, evalH - 1)
                rawPixels[(sy * evalW + sx).coerceIn(0, rawPixels.lastIndex)]
            }
            val perNodeMap = HashMap<String, IntArray>(activeGraph.nodes.size)
            ColorGradingEngine.evaluateNodeGraph(
                sourcePixels = miniRaw,
                width = tw,
                height = th,
                graph = activeGraph,
                customLuts = controller.customLuts,
                timelineColorSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings),
                timelineGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings),
                sharedNodes = project.sharedNodes,
                lut3dInterpolation = project.settings.lut3dInterpolation,
                localClipFrame = localFrame,
                capturePerNodeOutputs = perNodeMap
            )
            activeGraph.nodes.associate { n ->
                val px = perNodeMap[n.id] ?: miniRaw
                n.id to createSafeColorBitmap(px, tw, th)
            }
        }
    }

    val latestTimelineState = rememberUpdatedState(timeline)
    val latestActiveClipState = rememberUpdatedState(activeClip)
    val latestStackLevelState = rememberUpdatedState(effectiveStackLevel)
    val latestActiveGraphState = rememberUpdatedState(activeGraph)
    val latestStateRef = rememberUpdatedState(state)

    fun isPureGraphSelection(prevGraph: ColorNodeGraph, nextGraph: ColorNodeGraph): Boolean =
        nextGraph.nodes == prevGraph.nodes &&
            nextGraph.connections == prevGraph.connections &&
            nextGraph.hasAlphaOutput == prevGraph.hasAlphaOutput &&
            nextGraph.bypassAllGrades == prevGraph.bypassAllGrades

    fun violatesColorLock(prevGraph: ColorNodeGraph, nextGraph: ColorNodeGraph, wholeClipGraphLocked: Boolean): Boolean {
        if (isPureGraphSelection(prevGraph, nextGraph)) return false
        if (wholeClipGraphLocked) return true
        for (prev in prevGraph.nodes) {
            if (!prev.isLocked) continue
            val after = nextGraph.nodes.firstOrNull { it.id == prev.id } ?: return true
            if (!after.isLocked) continue
            val normalizedPrev = prev.copy(gridX = 0f, gridY = 0f, nodeNumber = 0)
            val normalizedAfter = after.copy(gridX = 0f, gridY = 0f, nodeNumber = 0)
            if (normalizedAfter != normalizedPrev) return true
        }
        return false
    }

    fun reconcileSharedNodesOnMutation(
        prevResolvedGraph: ColorNodeGraph,
        rawNextGraph: ColorNodeGraph,
        curSharedMap: Map<String, ColorNode>
    ): Pair<ColorNodeGraph, Map<String, ColorNode>> {
        var nextShared = curSharedMap
        val prevById = prevResolvedGraph.nodes.associateBy { it.id }
        val reconciledNodes = rawNextGraph.nodes.map { afterNode ->
            val sid = afterNode.sharedNodeId ?: return@map afterNode
            val prevNode = prevById[afterNode.id]
            val existingShared = nextShared[sid]
            when {
                prevNode?.sharedNodeId == sid || existingShared == null -> {
                    nextShared = nextShared + (sid to afterNode.copy(id = sid, sharedNodeId = sid))
                    afterNode
                }
                else -> {
                    // Newly linked to an existing Shared Node: adopt the shared node's grade while preserving node topology metadata
                    existingShared.copy(
                        id = afterNode.id,
                        nodeNumber = afterNode.nodeNumber,
                        gridX = afterNode.gridX,
                        gridY = afterNode.gridY,
                        enabled = afterNode.enabled,
                        isLocked = afterNode.isLocked,
                        sharedNodeId = sid
                    )
                }
            }
        }
        return rawNextGraph.copy(nodes = reconciledNodes) to nextShared
    }

    fun mutateActiveGraph(
        banner: String? = null,
        rippleTransform: ((ColorNodeGraph) -> ColorNodeGraph)? = null,
        transform: (ColorNodeGraph) -> ColorNodeGraph
    ) {
        val curGraphSnap = latestActiveGraphState.value
        val curClipSnap = latestActiveClipState.value
        val curLevelSnap = latestStackLevelState.value
        val wholeClipLocked = curLevelSnap == ColorNodeStackLevel.CLIP && curClipSnap?.isNodeGraphLocked == true
        val previewNext = transform(curGraphSnap)
        if (violatesColorLock(curGraphSnap, previewNext, wholeClipLocked)) {
            controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
            return
        }
        controller.mutateProject(
            domain = UndoStackDomain.COLOR_AND_PHOTO,
            bannerMessage = banner
        ) { proj ->
            val curTl = latestTimelineState.value ?: proj.activeTimeline
            if (curTl == null) {
                val base = resolveGraphSharedNodes(ColorNodeGraph.defaultSingleNode(), proj.sharedNodes)
                val (nextGraph, nextShared) = reconcileSharedNodesOnMutation(base, transform(base), proj.sharedNodes)
                val autoTl = TimelineModel(
                    id = "tl_auto_1",
                    name = "Timeline 1",
                    timelineNodeGraph = nextGraph
                )
                return@mutateProject proj.copy(
                    timelines = proj.timelines + autoTl,
                    activeTimelineId = autoTl.id,
                    sharedNodes = nextShared
                )
            }
            val tlId = curTl.id
            val curClip = latestActiveClipState.value
            val curLevel = latestStackLevelState.value
            when (curLevel) {
                ColorNodeStackLevel.GROUP_PRE_CLIP,
                ColorNodeStackLevel.GROUP_POST_CLIP -> {
                    val existingGid = curClip?.colorGroupId
                    val targetGrp = existingGid?.let { gid -> proj.colorGroups.firstOrNull { it.id == gid } }
                    if (targetGrp != null) {
                        val baseGrpGraph = resolveGraphSharedNodes(
                            if (curLevel == ColorNodeStackLevel.GROUP_PRE_CLIP) targetGrp.preClipGraph else targetGrp.postClipGraph,
                            proj.sharedNodes
                        )
                        val (nextGrpGraph, nextShared) = reconcileSharedNodesOnMutation(baseGrpGraph, transform(baseGrpGraph), proj.sharedNodes)
                        proj.copy(
                            sharedNodes = nextShared,
                            colorGroups = proj.colorGroups.map { grp ->
                                if (grp.id != targetGrp.id) grp
                                else if (curLevel == ColorNodeStackLevel.GROUP_PRE_CLIP) {
                                    grp.copy(preClipGraph = nextGrpGraph)
                                } else {
                                    grp.copy(postClipGraph = nextGrpGraph)
                                }
                            }
                        )
                    } else {
                        // Never secretly auto-create a ColorGroup!
                        proj
                    }
                }
                ColorNodeStackLevel.TIMELINE -> {
                    val liveTl = proj.timelines.firstOrNull { it.id == tlId } ?: curTl
                    val baseTlGraph = resolveGraphSharedNodes(liveTl.timelineNodeGraph, proj.sharedNodes)
                    val (nextTlGraph, nextShared) = reconcileSharedNodesOnMutation(baseTlGraph, transform(baseTlGraph), proj.sharedNodes)
                    proj.copy(
                        sharedNodes = nextShared,
                        timelines = proj.timelines.map { tl ->
                            if (tl.id != tlId) tl else tl.copy(timelineNodeGraph = nextTlGraph)
                        }
                    )
                }
                ColorNodeStackLevel.CLIP -> {
                    val clipId = curClip?.id
                    if (clipId == null) {
                        val liveTl = proj.timelines.firstOrNull { it.id == tlId } ?: curTl
                        val baseTlGraph = resolveGraphSharedNodes(liveTl.timelineNodeGraph, proj.sharedNodes)
                        val (nextTlGraph, nextShared) = reconcileSharedNodesOnMutation(baseTlGraph, transform(baseTlGraph), proj.sharedNodes)
                        proj.copy(
                            sharedNodes = nextShared,
                            timelines = proj.timelines.map { tl ->
                                if (tl.id != tlId) tl else tl.copy(timelineNodeGraph = nextTlGraph)
                            }
                        )
                    } else {
                        val curLocalF = (curTl.playheadFrame - curClip.recordStartFrame)
                            .coerceIn(0L, (curClip.durationFrames - 1L).coerceAtLeast(0L))
                        val curMediaId = curClip.mediaPoolItemId
                        val curMedia = proj.mediaPool.firstOrNull { it.id == curMediaId }
                        val (rawEffectiveSourceGraph, effectiveSizingAtF) = ColorGradingEngine.resolveEffectiveClipGrade(curClip, curMedia, curLocalF)
                        val effectiveSourceGraph = resolveGraphSharedNodes(rawEffectiveSourceGraph, proj.sharedNodes)
                        val rawNextGraph = transform(effectiveSourceGraph)
                        val (nextGraph, nextShared) = reconcileSharedNodesOnMutation(effectiveSourceGraph, rawNextGraph, proj.sharedNodes)
                        val pureSel = isPureGraphSelection(effectiveSourceGraph, nextGraph)

                        val uiSnap = latestStateRef.value
                        val rippleIds = if (!pureSel && uiSnap.colorRippleNodeChanges && uiSnap.selectedTimelineClipIds.size > 1) {
                            uiSnap.selectedTimelineClipIds - clipId
                        } else emptySet()
                        val effectiveRippleFn = rippleTransform ?: transform
                        val remoteUpdates = HashMap<String, ColorNodeGraph>()
                        if (curClip.useRemoteGrades && curMediaId != null) {
                            remoteUpdates[curMediaId] = nextGraph
                        }

                        val nextTimelines = proj.timelines.map { tl ->
                            tl.copy(
                                clips = tl.clips.map { c ->
                                    if (tl.id == tlId && c.id == clipId) {
                                        val clampedLocalF = (tl.playheadFrame - c.recordStartFrame)
                                            .coerceIn(0L, (c.durationFrames - 1L).coerceAtLeast(0L))
                                        val updatedKfs = when {
                                            c.colorKeyframes.isEmpty() || pureSel -> c.colorKeyframes
                                            c.colorKeyframes.any { it.localFrameOffset == clampedLocalF } -> {
                                                c.colorKeyframes.map { snap ->
                                                    if (snap.localFrameOffset == clampedLocalF) snap.copy(graph = nextGraph) else snap
                                                }
                                            }
                                            else -> {
                                                val prevSnap = c.colorKeyframes.lastOrNull { it.localFrameOffset <= clampedLocalF }
                                                    ?: c.colorKeyframes.first()
                                                (c.colorKeyframes + ColorKeyframeSnapshot(
                                                    localFrameOffset = clampedLocalF,
                                                    isDynamic = prevSnap.isDynamic,
                                                    graph = nextGraph,
                                                    inputSizing = effectiveSizingAtF
                                                )).sortedBy { it.localFrameOffset }
                                            }
                                        }
                                        c.copy(
                                            colorNodeGraph = nextGraph,
                                            extraGradeVersions = c.extraGradeVersions + (c.activeGradeVersionName to nextGraph),
                                            colorKeyframes = updatedKfs
                                        )
                                    } else if (tl.id == tlId && c.id in rippleIds && c.trackType == TrackType.VIDEO && !c.isNodeGraphLocked) {
                                        val cMedia = proj.mediaPool.firstOrNull { it.id == c.mediaPoolItemId }
                                        val cLocalF = (tl.playheadFrame - c.recordStartFrame)
                                            .coerceIn(0L, (c.durationFrames - 1L).coerceAtLeast(0L))
                                        val (cEffGraphRaw, cEffSizing) = ColorGradingEngine.resolveEffectiveClipGrade(c, cMedia, cLocalF)
                                        val cEffGraph = resolveGraphSharedNodes(cEffGraphRaw, nextShared)
                                        val cNext = effectiveRippleFn(cEffGraph)
                                        if (c.useRemoteGrades && c.mediaPoolItemId != null) {
                                            remoteUpdates[c.mediaPoolItemId] = cNext
                                        }
                                        val cKfs = when {
                                            c.colorKeyframes.isEmpty() -> c.colorKeyframes
                                            c.colorKeyframes.any { it.localFrameOffset == cLocalF } -> {
                                                c.colorKeyframes.map { s -> if (s.localFrameOffset == cLocalF) s.copy(graph = cNext) else s }
                                            }
                                            else -> {
                                                val prevSnap = c.colorKeyframes.lastOrNull { it.localFrameOffset <= cLocalF } ?: c.colorKeyframes.first()
                                                (c.colorKeyframes + ColorKeyframeSnapshot(
                                                    localFrameOffset = cLocalF,
                                                    isDynamic = prevSnap.isDynamic,
                                                    graph = cNext,
                                                    inputSizing = cEffSizing
                                                )).sortedBy { it.localFrameOffset }
                                            }
                                        }
                                        c.copy(
                                            colorNodeGraph = cNext,
                                            extraGradeVersions = c.extraGradeVersions + (c.activeGradeVersionName to cNext),
                                            colorKeyframes = cKfs
                                        )
                                    } else if (c.useRemoteGrades && c.mediaPoolItemId != null && c.mediaPoolItemId in remoteUpdates) {
                                        c.copy(colorNodeGraph = remoteUpdates[c.mediaPoolItemId] ?: c.colorNodeGraph)
                                    } else c
                                }
                            )
                        }

                        val nextPool = if (remoteUpdates.isNotEmpty()) {
                            proj.mediaPool.map { m ->
                                val rg = remoteUpdates[m.id]
                                if (rg != null) m.copy(remoteColorNodeGraph = rg) else m
                            }
                        } else proj.mediaPool

                        proj.copy(
                            sharedNodes = nextShared,
                            mediaPool = nextPool,
                            timelines = nextTimelines
                        )
                    }
                }
            }
        }
    }

    val latestActiveNodeRef = rememberUpdatedState(activeNode)

    fun updateActiveNode(updated: ColorNode, banner: String? = null) {
        val curClipSnap = latestActiveClipState.value
        val curLevelSnap = latestStackLevelState.value
        if (curLevelSnap == ColorNodeStackLevel.CLIP && curClipSnap?.isNodeGraphLocked == true) {
            controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
            return
        }
        val prevNode = latestActiveGraphState.value.nodes.firstOrNull { it.id == updated.id } ?: latestActiveNodeRef.value
        if (prevNode.isLocked && updated.isLocked) {
            controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
            return
        }
        mutateActiveGraph(
            banner = banner,
            rippleTransform = { g ->
                val matchNode = g.nodes.firstOrNull { it.id == updated.id }
                    ?: g.nodes.firstOrNull { it.nodeNumber == updated.nodeNumber }
                if (matchNode == null || matchNode.isLocked) {
                    g
                } else {
                    g.copy(
                        nodes = g.nodes.map { n ->
                            if (n.id == matchNode.id) {
                                updated.copy(
                                    id = n.id,
                                    nodeNumber = n.nodeNumber,
                                    gridX = n.gridX,
                                    gridY = n.gridY,
                                    sharedNodeId = n.sharedNodeId
                                )
                            } else n
                        }
                    )
                }
            }
        ) { g ->
            g.copy(nodes = g.nodes.map { if (it.id == updated.id) updated else it })
        }
    }

    fun grabCurrentViewerStill() {
        val tc = TimecodeUtils.framesToTimecode(
            playheadFrame,
            timelineFps,
            timeline?.startTimecode ?: "01:00:00:00"
        )
        val rawEffectiveGraph = if (effectiveStackLevel == ColorNodeStackLevel.CLIP && activeClip != null) {
            resolveGraphSharedNodes(
                ColorGradingEngine.resolveEffectiveClipGrade(activeClip, mediaItem, localFrame).first,
                project.sharedNodes
            )
        } else {
            activeGraph
        }
        val grabGraph = cloneColorNodeGraphFreshIds(rawEffectiveGraph)
        val tw = 160
        val th = 90
        val thumbPx = if (gradedPixels.isNotEmpty() && evalW >= 64 && evalH >= 36) {
            resampleArgbNearest(gradedPixels, evalW, evalH, tw, th).toList()
        } else {
            val (fallbackSrc, fbAlreadyWorking) = if (activeClip == null) {
                IntArray(tw * th) { 0xFF000000.toInt() } to false
            } else {
                TimelineFrameCompositor.decodeColorPageClipSourcePixels(
                    context,
                    project,
                    timeline,
                    activeClip,
                    mediaItem,
                    playheadFrame,
                    tw,
                    th,
                    customLuts = controller.customLuts
                )
            }
            if (activeClip != null) {
                ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                    sourcePixels = fallbackSrc,
                    width = tw,
                    height = th,
                    project = project,
                    clip = activeClip,
                    mediaItem = mediaItem,
                    customLuts = controller.customLuts,
                    applyRcmOutputTransform = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB,
                    localClipFrame = localFrame,
                    alreadyInTimelineWorkingSpace = fbAlreadyWorking
                ).toList()
            } else {
                ColorGradingEngine.evaluateNodeGraph(
                    sourcePixels = fallbackSrc,
                    width = tw,
                    height = th,
                    graph = grabGraph,
                    customLuts = controller.customLuts,
                    sharedNodes = project.sharedNodes,
                    lut3dInterpolation = project.settings.lut3dInterpolation,
                    localClipFrame = localFrame
                ).toList()
            }
        }
        val isPg = activeGalleryAlbum == "Gallery Grade 1"
        val nextIdx = (if (isPg) state.powerGradeStills.size else project.galleryStills.size) + 1
        val still = GalleryStill(
            id = "still_${System.nanoTime()}",
            label = "1.1.$nextIdx",
            timecode = tc,
            albumName = activeGalleryAlbum,
            isPowerGrade = isPg,
            sourceMediaId = mediaItem?.id,
            sourceFrameOffset = sourceFrame,
            nodeGraph = grabGraph,
            thumbWidth = tw,
            thumbHeight = th,
            previewArgbThumb = thumbPx
        )
        if (isPg) {
            controller.updateUi {
                it.copy(
                    powerGradeStills = it.powerGradeStills + still,
                    colorReferenceStillId = still.id,
                    statusBannerMessage = "Grabbed Gallery Still ${still.label} ($tc)"
                )
            }
        } else {
            controller.mutateProject(
                domain = UndoStackDomain.COLOR_AND_PHOTO,
                bannerMessage = "Grabbed Still ${still.label} ($tc)"
            ) { proj ->
                proj.copy(galleryStills = proj.galleryStills + still)
            }
            controller.updateUi { it.copy(colorReferenceStillId = still.id) }
        }
    }

    fun grabOneStillPerScene() {
        if (videoClips.isEmpty()) {
            controller.updateUi { it.copy(statusBannerMessage = "No video clips on active timeline") }
            return
        }
        val isPg = activeGalleryAlbum == "Gallery Grade 1"
        val baseCount = if (isPg) state.powerGradeStills.size else project.galleryStills.size
        val sceneStills = videoClips.mapIndexed { idx, vClip ->
            buildGalleryStillForClip(
                context = context,
                controller = controller,
                project = project,
                timeline = timeline,
                clip = vClip,
                albumName = activeGalleryAlbum,
                isPowerGrade = isPg,
                seqIndex = baseCount + idx + 1
            )
        }
        if (isPg) {
            controller.updateUi {
                it.copy(
                    powerGradeStills = it.powerGradeStills + sceneStills,
                    colorReferenceStillId = sceneStills.last().id,
                    statusBannerMessage = "Grabbed ${sceneStills.size} Gallery Still(s) (One Still Per Scene)"
                )
            }
        } else {
            controller.mutateProject(
                domain = UndoStackDomain.COLOR_AND_PHOTO,
                bannerMessage = "Grabbed ${sceneStills.size} Still(s) (One Still Per Scene)"
            ) { proj ->
                proj.copy(galleryStills = proj.galleryStills + sceneStills)
            }
            controller.updateUi { it.copy(colorReferenceStillId = sceneStills.last().id) }
        }
    }

    fun exportActivePipelineAsCubeLut(lutPointSize: Int = 33) {
        controller.exportActiveClipCubeLut(if (lutPointSize >= 65) 65 else 33)
    }

    fun cycleHighlightMode() {
        val next = when (effectiveHighlightMode) {
            HighlightViewMode.OFF -> HighlightViewMode.COLOR
            HighlightViewMode.COLOR -> HighlightViewMode.BW_MATTE
            HighlightViewMode.BW_MATTE -> HighlightViewMode.DIFFERENCE
            HighlightViewMode.DIFFERENCE -> HighlightViewMode.OFF
        }
        controller.updateUi {
            it.copy(
                colorHighlightMode = next,
                colorHighlightMattePreview = next != HighlightViewMode.OFF
            )
        }
    }

    fun applyGalleryStillGradeToClip(still: GalleryStill, append: Boolean = false) {
        val cloned = cloneColorNodeGraphFreshIds(still.nodeGraph)
        if (append) {
            mutateActiveGraph(banner = "Appended Node Graph from ${still.label}") { cur ->
                ColorGraphMutations.appendNodeGraph(cur, cloned)
            }
        } else {
            mutateActiveGraph(banner = "Applied Gallery Still ${still.label}") { cloned }
        }
    }

    fun shotMatchActiveClipToStill(still: GalleryStill) {
        val stItem = still.sourceMediaId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } } ?: mediaItem
        val matchW = evalW.coerceAtLeast(160)
        val matchH = evalH.coerceAtLeast(90)
        val refPx = if (stItem != null) {
            val effFrame = if (still.sourceMediaId != null) still.sourceFrameOffset else sourceFrame
            var stSrc = RealMediaDecoder.decodeFramePixels(
                context = context,
                item = stItem,
                frameIndex = effFrame,
                width = matchW,
                height = matchH,
                scalingPreset = project.settings.inputMismatchBehavior,
                precision = DecodePrecision.FRAME_ACCURATE
            )
            if ((stItem.type == MediaItemType.STILL_IMAGE || stItem.type == MediaItemType.RAW_PHOTO) &&
                stItem.photoVersions.isNotEmpty()
            ) {
                val pv = stItem.photoVersions[stItem.activePhotoVersionIndex.coerceIn(0, stItem.photoVersions.lastIndex)]
                stSrc = ColorGradingEngine.evaluatePhotoVersion(
                    stSrc,
                    matchW,
                    matchH,
                    stItem.isRawStill || stItem.type == MediaItemType.RAW_PHOTO,
                    pv,
                    customLuts = controller.customLuts,
                    sharedNodes = project.sharedNodes
                )
            }
            val syntheticStillClip = TimelineClip(
                id = "still_ref_${still.id}",
                mediaPoolItemId = stItem.id,
                name = still.label,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 1L,
                colorNodeGraph = still.nodeGraph
            )
            // Evaluate refStill in working space WITHOUT applyRcmOutputTransform = true (matching cleanNodeInputPixels!)
            ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                sourcePixels = stSrc,
                width = matchW,
                height = matchH,
                project = project,
                clip = syntheticStillClip,
                mediaItem = stItem,
                customLuts = controller.customLuts,
                applyRcmOutputTransform = false,
                localClipFrame = 0L
            )
        } else if (still.previewArgbThumb.isNotEmpty() && still.thumbWidth > 0 && still.thumbHeight > 0) {
            var thumbResampled = resampleArgbNearest(still.previewArgbThumb.toIntArray(), still.thumbWidth, still.thumbHeight, matchW, matchH)
            if (project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB) {
                val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings)
                val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings)
                val outSpace = ColorScienceEngine.resolveProjectOutputColorSpace(project.settings)
                val outGamma = ColorScienceEngine.resolveProjectOutputGamma(project.settings)
                if (tlSpace != outSpace || tlGamma != outGamma) {
                    thumbResampled = ColorGradingEngine.transformPixelBufferColorSpace(
                        pixels = thumbResampled,
                        width = matchW,
                        height = matchH,
                        inSpace = outSpace,
                        inGamma = outGamma,
                        outSpace = tlSpace,
                        outGamma = tlGamma,
                        toneMapping = ToneMappingMethod.NONE,
                        gamutMapping = GamutMappingMethod.NONE
                    )
                }
            }
            thumbResampled
        } else {
            ColorGradingEngine.evaluateNodeGraph(
                sourcePixels = cleanNodeInputPixels,
                width = evalW,
                height = evalH,
                graph = still.nodeGraph,
                customLuts = controller.customLuts,
                sharedNodes = project.sharedNodes,
                lut3dInterpolation = project.settings.lut3dInterpolation
            )
        }
        val rw = if (refPx.size >= matchW * matchH) matchW else evalW
        val rh = if (refPx.size >= matchW * matchH) matchH else evalH
        val matched = ColorGradingEngine.computeShotMatchNode(cleanNodeInputPixels, evalW, evalH, refPx, rw, rh, latestActiveNodeRef.value)
        updateActiveNode(matched, "Shot Matched to Still ${still.label}")
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ResolveColors.GlobalBarBg)
        ) {
            // 1. Standard Color Top Bar
            ColorTopToolbar(state = state, controller = controller)
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // 2. Upper Tier: Gallery / LUTs / Media Pool | Graded Viewer | Color Node Editor (+ optional Effects)
            Row(
                modifier = Modifier
                    .weight(0.45f)
                    .fillMaxWidth()
            ) {

                // Left Browser (Gallery OR LUTs OR Media Pool)
                if (state.colorShowGallery || state.colorShowLuts || state.colorShowMediaPool) {
                    ColorUpperLeftBrowser(
                        state = state,
                        controller = controller,
                        project = project,
                        activeMediaItem = mediaItem,
                        sourceFrame = sourceFrame,
                        activeGalleryAlbum = activeGalleryAlbum,
                        onSelectGalleryAlbum = { activeGalleryAlbum = it },
                        onGrabStill = ::grabCurrentViewerStill,
                        onGrabOneStillPerScene = ::grabOneStillPerScene,
                        onRenameStill = { stillId, newLabel ->
                            val trimmed = newLabel.trim().ifBlank { "1.1.1" }
                            if (state.powerGradeStills.any { it.id == stillId }) {
                                controller.updateUi {
                                    it.copy(
                                        powerGradeStills = it.powerGradeStills.map { s ->
                                            if (s.id == stillId) s.copy(label = trimmed) else s
                                        },
                                        statusBannerMessage = "Renamed Gallery Still to '$trimmed'"
                                    )
                                }
                            } else {
                                controller.mutateProject(
                                    domain = UndoStackDomain.COLOR_AND_PHOTO,
                                    bannerMessage = "Renamed Gallery Still to '$trimmed'"
                                ) { proj ->
                                    proj.copy(
                                        galleryStills = proj.galleryStills.map { s ->
                                            if (s.id == stillId) s.copy(label = trimmed) else s
                                        }
                                    )
                                }
                            }
                        },
                        onApplyStill = { still -> applyGalleryStillGradeToClip(still, append = false) },
                        onAppendStill = { still -> applyGalleryStillGradeToClip(still, append = true) },
                        onShotMatchStill = ::shotMatchActiveClipToStill,
                        onDeleteStill = { stillId ->
                            if (state.powerGradeStills.any { it.id == stillId }) {
                                controller.updateUi {
                                    it.copy(
                                        powerGradeStills = it.powerGradeStills.filterNot { s -> s.id == stillId },
                                        statusBannerMessage = "Deleted Gallery Still"
                                    )
                                }
                            } else {
                                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Deleted Gallery Still") { proj ->
                                    proj.copy(galleryStills = proj.galleryStills.filterNot { it.id == stillId })
                                }
                            }
                        },
                        onApplyBuiltInLut = { lutKey, lutTitle ->
                            val curNode = latestActiveNodeRef.value
                            updateActiveNode(
                                curNode.copy(lutName = lutTitle, lutPathOrBuiltInId = lutKey),
                                banner = if (lutTitle.isEmpty()) "Cleared Node LUT" else "Applied LUT: $lutTitle"
                            )
                        },
                        onApplyLutToNewSerialNode = { lutKey, lutTitle ->
                            mutateActiveGraph(banner = "Applied LUT '$lutTitle' to New Serial Node") { curGraph ->
                                val withSerial = ColorGraphMutations.addSerialNode(curGraph)
                                val newId = withSerial.selectedNodeId
                                withSerial.copy(
                                    nodes = withSerial.nodes.map { n ->
                                        if (n.id == newId) n.copy(lutName = lutTitle, lutPathOrBuiltInId = lutKey) else n
                                    }
                                )
                            }
                        },
                        onExportCubeLut = { exportActivePipelineAsCubeLut(33) },
                        modifier = Modifier.weight(0.88f).fillMaxHeight()
                    )
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                }

                // Center Live Graded Color Viewer
                ColorGradedViewerPane(
                    state = state,
                    controller = controller,
                    project = project,
                    timeline = timeline,
                    activeClip = activeClip,
                    videoClips = videoClips,
                    activeMediaItem = mediaItem,
                    rawPixels = rawPixels,
                    alreadyInWorkingSpace = alreadyInWorkingSpace,
                    cleanNodeInputPixels = cleanNodeInputPixels,
                    gradedPixels = gradedPixels,
                    wipedPixels = wipedPixels,
                    evalW = evalW,
                    evalH = evalH,
                    projW = projW,
                    projH = projH,
                    activeNode = activeNode,
                    bypassAllGrades = activeGraph.bypassAllGrades,
                    localFrame = localFrame,
                    hasDisconnectedNode = activeGraph.hasDisconnectedNode(),
                    chartCorners = chartCorners,
                    onUpdateChartCorners = { chartCorners = it },
                    onCycleHighlightMode = ::cycleHighlightMode,
                    onGrabStill = ::grabCurrentViewerStill,
                    onApplyGalleryStill = { still -> applyGalleryStillGradeToClip(still, append = false) },
                    onUpdateNode = { updateActiveNode(it) },
                    onUpdatePowerWindow = { newPw ->
                        updateActiveNode(latestActiveNodeRef.value.copy(powerWindow = newPw))
                    },
                    onUpdateQualifier = { newQual ->
                        updateActiveNode(latestActiveNodeRef.value.copy(qualifier = newQual))
                    },
                    modifier = Modifier.weight(1.35f).fillMaxHeight()
                )

                // Right Interactive Color Node Editor
                if (state.colorShowNodes) {
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    ColorNodeEditorPanel(
                        graph = activeGraph,
                        isTimelineLevel = isTimelineGraphLevel,
                        onToggleGraphLevel = { tlMode ->
                            controller.updateUi {
                                it.copy(colorNodeStackLevel = if (tlMode) ColorNodeStackLevel.TIMELINE else ColorNodeStackLevel.CLIP)
                            }
                        },
                        miniThumbBitmap = gradedBitmap,
                        onMutateGraph = { banner, fn -> mutateActiveGraph(banner = banner, transform = fn) },
                        modifier = Modifier.weight(0.95f).fillMaxHeight(),
                        activeStackLevel = effectiveStackLevel,
                        onSelectStackLevel = { lvl -> controller.updateUi { it.copy(colorNodeStackLevel = lvl) } },
                        colorGroups = project.colorGroups,
                        clipGroupId = activeClip?.colorGroupId,
                        onAssignColorGroup = { gid ->
                            val cid = activeClip?.id ?: return@ColorNodeEditorPanel
                            val tid = timeline?.id ?: return@ColorNodeEditorPanel
                            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, if (gid == null) "Removed from Color Group" else "Assigned to Color Group") { proj ->
                                proj.copy(
                                    timelines = proj.timelines.map { tl ->
                                        if (tl.id != tid) tl
                                        else tl.copy(clips = tl.clips.map { c -> if (c.id == cid) c.copy(colorGroupId = gid) else c })
                                    }
                                )
                            }
                        },
                        onCreateColorGroup = { groupName ->
                            val cid = activeClip?.id
                            val tid = timeline?.id
                            val gid = "grp_${System.nanoTime() % 100000}"
                            val grp = ColorGroup(id = gid, name = groupName.ifBlank { "Group ${project.colorGroups.size + 1}" })
                            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Created Color Group ${grp.name}") { proj ->
                                proj.copy(
                                    colorGroups = proj.colorGroups + grp,
                                    timelines = if (cid != null && tid != null) {
                                        proj.timelines.map { tl ->
                                            if (tl.id != tid) tl
                                            else tl.copy(clips = tl.clips.map { c -> if (c.id == cid) c.copy(colorGroupId = gid) else c })
                                        }
                                    } else proj.timelines
                                )
                            }
                        },
                        sharedNodes = project.sharedNodes.values.toList(),
                        onSaveSharedNode = { nodeToShare ->
                            val sid = nodeToShare.sharedNodeId ?: "shared_${project.sharedNodes.size + 1}_${System.nanoTime() % 1000}"
                            val sharedLabel = nodeToShare.label.ifBlank { "Shared ${project.sharedNodes.size + 1}" }
                            val sharedCopy = nodeToShare.copy(
                                sharedNodeId = sid,
                                label = sharedLabel
                            )
                            // Single mutateProject call via mutateActiveGraph -> reconcileSharedNodesOnMutation (1 Undo entry!)
                            mutateActiveGraph(banner = "Saved Shared Node $sharedLabel") { g ->
                                g.copy(nodes = g.nodes.map { if (it.id == nodeToShare.id) sharedCopy else it })
                            }
                        },
                        nodeThumbBitmaps = nodeThumbBitmaps,
                        customLutNames = state.customLutNames,
                        onApplyClipsPrior = { steps ->
                            val curClipSnap = latestActiveClipState.value
                            if (curClipSnap?.isNodeGraphLocked == true || latestActiveGraphState.value.nodes.any { it.isLocked }) {
                                controller.updateUi { it.copy(statusBannerMessage = "Node is locked") }
                            } else {
                                controller.applyGradeFromClipsPrior(steps)
                            }
                        },
                        onGenerateCubeLut = { lutSize -> exportActivePipelineAsCubeLut(lutSize) }
                    )
                }

                // Optional Studio FX Spatial & CST Drawer (Library | Settings)
                if (state.colorShowEffects) {
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    ColorResolveFxDrawer(
                        activeNode = activeNode,
                        onUpdateNode = { updated, banner -> updateActiveNode(updated, banner) },
                        onApplyQuickFx = { fxName ->
                            val curNode = latestActiveNodeRef.value
                            when (fxName) {
                                "Color Space Transform" -> updateActiveNode(
                                    curNode.copy(
                                        cst = curNode.cst.copy(
                                            enabled = !curNode.cst.enabled,
                                            inputColorSpace = ResolveColorSpace.DAVINCI_WIDE_GAMUT,
                                            inputGamma = ResolveGammaCurve.DAVINCI_INTERMEDIATE,
                                            outputColorSpace = ResolveColorSpace.REC_709,
                                            outputGamma = ResolveGammaCurve.GAMMA_2_4
                                        )
                                    ),
                                    "Toggled Studio FX Color Space Transform (CST)"
                                )
                                "Halation" -> {
                                    val inst = AppliedEffectInstance(id = "fx_hal_${System.nanoTime() % 9999}", effectId = "halation", displayName = "Halation", parameters = mapOf("strength" to 0.45f, "threshold" to 0.65f, "blend" to 1.0f))
                                    updateActiveNode(curNode.copy(nodeEffects = curNode.nodeEffects.filterNot { it.effectId == "halation" } + inst), "Applied Film Halation")
                                }
                                "Film Grain" -> {
                                    val inst = AppliedEffectInstance(id = "fx_grn_${System.nanoTime() % 9999}", effectId = "film_grain", displayName = "Film Grain", parameters = mapOf("strength" to 0.30f, "blend" to 1.0f))
                                    updateActiveNode(curNode.copy(nodeEffects = curNode.nodeEffects.filterNot { it.effectId == "film_grain" } + inst), "Applied 35mm Film Grain")
                                }
                                "Glow" -> {
                                    val inst = AppliedEffectInstance(id = "fx_glw_${System.nanoTime() % 9999}", effectId = "glow", displayName = "Glow", parameters = mapOf("strength" to 0.40f, "threshold" to 0.60f, "blend" to 1.0f))
                                    updateActiveNode(curNode.copy(nodeEffects = curNode.nodeEffects.filterNot { it.effectId == "glow" } + inst), "Applied Studio FX Glow")
                                }
                                "Dehaze" -> {
                                    val inst = AppliedEffectInstance(id = "fx_dhz_${System.nanoTime() % 9999}", effectId = "dehaze", displayName = "Dehaze", parameters = mapOf("strength" to 0.45f, "blend" to 1.0f))
                                    updateActiveNode(curNode.copy(nodeEffects = curNode.nodeEffects.filterNot { it.effectId == "dehaze" } + inst), "Applied Studio FX Dehaze")
                                }
                                "Gaussian Blur" -> {
                                    val inst = AppliedEffectInstance(id = "fx_blr_${System.nanoTime() % 9999}", effectId = "gaussian_blur", displayName = "Gaussian Blur", parameters = mapOf("strength" to 0.55f, "radius" to 0.65f, "blend" to 1.0f))
                                    updateActiveNode(curNode.copy(nodeEffects = curNode.nodeEffects.filterNot { it.effectId == "gaussian_blur" } + inst), "Applied Gaussian Blur")
                                }
                                "Contrast Pop" -> {
                                    val inst = AppliedEffectInstance(id = "fx_pop_${System.nanoTime() % 9999}", effectId = "contrast_pop", displayName = "Contrast Pop", parameters = mapOf("strength" to 0.50f, "blend" to 1.0f))
                                    updateActiveNode(curNode.copy(nodeEffects = curNode.nodeEffects.filterNot { it.effectId == "contrast_pop" } + inst), "Applied Contrast Pop")
                                }
                                "Vignette" -> {
                                    val inst = AppliedEffectInstance(id = "fx_vig_${System.nanoTime() % 9999}", effectId = "vignette", displayName = "Vignette", parameters = mapOf("strength" to 0.55f, "radius" to 0.65f, "blend" to 1.0f))
                                    updateActiveNode(curNode.copy(nodeEffects = curNode.nodeEffects.filterNot { it.effectId == "vignette" } + inst), "Applied Studio FX Vignette")
                                }
                                else -> updateActiveNode(curNode.copy(colorBoost = 18f), "Applied $fxName")
                            }
                        },
                        modifier = Modifier.width(224.dp).fillMaxHeight()
                    )
                }
            }

            // 3. Middle Tier: Grade Management Bar + Numbered Clips Filmstrip + Compact Color Mini-Timeline
            if (state.colorShowClips || state.colorShowTimeline) {
                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                ColorClipsAndMiniTimelineStrip(
                    state = state,
                    showClips = state.colorShowClips,
                    showMiniTimeline = state.colorShowTimeline,
                    clips = videoClips,
                    timeline = timeline,
                    project = project,
                    customLutNames = state.customLutNames,
                    controller = controller,
                    activeClip = activeClip,
                    activeClipId = activeClip?.id,
                    activeGalleryAlbum = activeGalleryAlbum,
                    onSelectClip = { clip ->
                        controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                        controller.seekTimelineFrame(clip.recordStartFrame)
                    },
                    onSeekFrame = { controller.seekTimelineFrame(it) },
                    onSwitchOrAddVersion = { verName, addNew ->
                        val cid = activeClip?.id ?: return@ColorClipsAndMiniTimelineStrip
                        val tid = timeline?.id ?: return@ColorClipsAndMiniTimelineStrip
                        controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, if (addNew) "Created $verName" else "Switched to $verName") { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != tid) tl
                                    else tl.copy(
                                        clips = tl.clips.map { c ->
                                            if (c.id != cid) c
                                            else {
                                                val savedMap = c.extraGradeVersions + (c.activeGradeVersionName to c.colorNodeGraph)
                                                if (addNew) {
                                                    val newGraph = cloneColorNodeGraphFreshIds(c.colorNodeGraph)
                                                    c.copy(
                                                        useRemoteGrades = false,
                                                        gradeVersionNames = (c.gradeVersionNames + verName).distinct(),
                                                        extraGradeVersions = savedMap + (verName to newGraph),
                                                        activeGradeVersionName = verName,
                                                        colorNodeGraph = newGraph
                                                    )
                                                } else {
                                                    val loaded = savedMap[verName] ?: ColorNodeGraph.defaultSingleNode()
                                                    c.copy(
                                                        useRemoteGrades = false,
                                                        extraGradeVersions = savedMap,
                                                        activeGradeVersionName = verName,
                                                        colorNodeGraph = loaded
                                                    )
                                                }
                                            }
                                        }
                                    )
                                }
                            )
                        }
                    },
                    onSaveOrLoadMemory = { slot, isSave ->
                        if (isSave) {
                            val savedClone = cloneColorNodeGraphFreshIds(activeGraph)
                            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Saved Grade to Memory $slot") { proj ->
                                proj.copy(colorMemories = proj.colorMemories + (slot to savedClone))
                            }
                        } else {
                            val mem = project.colorMemories[slot]
                            if (mem != null) {
                                val loadedClone = cloneColorNodeGraphFreshIds(mem)
                                mutateActiveGraph(banner = "Loaded Memory $slot") { loadedClone }
                            }
                        }
                    },
                    onApplyClipsPrior = { stepsBack ->
                        val curIdx = videoClips.indexOfFirst { it.id == activeClip?.id }
                        val donor = videoClips.getOrNull(curIdx - stepsBack)
                        if (donor != null) {
                            val cloned = resolveDonorClipGradeClone(donor, project)
                            mutateActiveGraph(banner = "Applied Grade from $stepsBack Clip(s) Prior") { cloned }
                        }
                    },
                    onExportCubeLut = { exportActivePipelineAsCubeLut(33) }
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // 4. Lower 3-Column Grading Deck: Left Palette | Center Palette (11 Tabs) | Right Scopes
            ColorLowerGradingDeckRow(
                state = state,
                controller = controller,
                project = project,
                timeline = timeline,
                activeClip = activeClip,
                mediaItem = mediaItem,
                playheadFrame = playheadFrame,
                localFrame = localFrame,
                projW = projW,
                projH = projH,
                evalW = evalW,
                evalH = evalH,
                cleanNodeInputPixels = cleanNodeInputPixels,
                scopeAnalysis = scopeAnalysis,
                inputScopeAnalysis = inputScopeAnalysis,
                scopeColorSpace = scopeColorSpace,
                scopeGamma = scopeGamma,
                resolvedClipGradePair = resolvedClipGradePair,
                activeGraph = activeGraph,
                activeNode = activeNode,
                latestActiveNodeRef = latestActiveNodeRef,
                allReferenceStills = allReferenceStills,
                chartCorners = chartCorners,
                effectiveHighlightMode = effectiveHighlightMode,
                isHighlightOn = isHighlightOn,
                onUpdateActiveNode = { node, banner -> updateActiveNode(node, banner) },
                onCycleHighlightMode = ::cycleHighlightMode,
                onShotMatchStill = ::shotMatchActiveClipToStill
            )
        }

        // Draggable Floating Video Scopes Window
        if (state.showFloatingScopesWindow) {
            FloatingVideoScopesWindow(
                scopeData = scopeAnalysis,
                primaryScopeType = state.colorScopeType,
                onSelectPrimaryScopeType = { st -> controller.updateUi { it.copy(colorScopeType = st) } },
                scopesLayoutCount = state.colorScopesLayoutCount,
                onChangeScopesLayoutCount = { cnt -> controller.updateUi { it.copy(colorScopesLayoutCount = cnt) } },
                quadrantTypes = state.colorScopeQuadrantTypes,
                onChangeQuadrantType = { qIdx, st ->
                    controller.updateUi { cur ->
                        val padded = List(4) { i -> cur.colorScopeQuadrantTypes.getOrElse(i) { ScopeViewType.entries[i % ScopeViewType.entries.size] } }
                        cur.copy(colorScopeQuadrantTypes = padded.mapIndexed { i, old -> if (i == qIdx) st else old })
                    }
                },
                showExtents = state.colorScopeExtents,
                onToggleExtents = { controller.updateUi { it.copy(colorScopeExtents = !it.colorScopeExtents) } },
                lowPassFilter = state.colorScopeLowPassFilter,
                onToggleLowPassFilter = { controller.updateUi { it.copy(colorScopeLowPassFilter = !it.colorScopeLowPassFilter) } },
                viewerHoveredRgb = state.viewerHoveredRgb,
                viewerHoveredCoord = state.viewerHoveredCoord,
                onClose = { controller.updateUi { it.copy(showFloatingScopesWindow = false) } },
                colorizeWaveformParam = state.colorWaveformColorize,
                onToggleColorizeWaveformParam = { controller.updateUi { it.copy(colorWaveformColorize = !it.colorWaveformColorize) } },
                vectorscope2xZoomParam = state.colorVectorscope2xZoom,
                onToggleVectorscope2xParam = { controller.updateUi { it.copy(colorVectorscope2xZoom = !it.colorVectorscope2xZoom) } },
                cieGamutSpaceParam = state.colorCieGamutOverlay,
                onSelectCieGamutSpaceParam = { cs -> controller.updateUi { it.copy(colorCieGamutOverlay = cs) } },
                displayQualifierFocusParam = state.colorScopesDisplayQualifierFocus,
                onToggleDisplayQualifierFocusParam = {
                    controller.updateUi {
                        it.copy(colorPhotoUi = it.colorPhotoUi.copy(scopesDisplayQualifierFocus = !it.colorScopesDisplayQualifierFocus))
                    }
                },
                scopeColorSpace = scopeColorSpace,
                scopeGamma = scopeGamma
            )
        }
    }
}

