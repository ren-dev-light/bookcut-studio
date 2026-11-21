/**
 * BookCut Studio Node-Based VFX Compositor Workspace & Dual-Viewer Evaluation Loop (`ui.fusion`).
 *
 * Orchestrates the VFX composition page (`FusionPageScreen`): ensures valid `MediaIn1 -> MediaOut1`
 * DAG topology, runs asynchronous dual-precision composition evaluation (`Viewer 1` `[1]`, `Viewer 2` `[2]`,
 * and single-viewer buffers), binds keyboard shortcuts (`Shift+Space` fuzzy tool search modal, `[1]`/`[2]`
 * viewer routing, `Ctrl+D` pass-through, `Del` node removal), and hosts the top panel visibility toolbar.
 *
 * 日本語 (Japanese):
 * BookCut Studio ノードベースVFXコンポジター・メインワークスペースおよび非同期評価ループ (`ui.fusion`)。
 * `MediaIn1 -> MediaOut1` のDAG整合性保証、`Viewer 1 [1]` / `Viewer 2 [2]` のデュアルビューア非同期フレーム評価、
 * キーボードショートカット（`Shift+Space` ファジー検索ツール追加モーダル `FusionSelectToolModal`、`[1]`/`[2]` ビューア割当、
 * `Ctrl+D` バイパス、`Del` ノード削除）、および上部ツールバー `FusionTopToolbar` を統括します。
 */
package io.github.bookcut.studio.ui.fusion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.fusion.FusionToolSpec
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dual-viewer pixel evaluation bundle holding `Viewer 1 [1]`, `Viewer 2 [2]`, and single-viewer ARGB buffers at `(width, height)`.
 * 日本語: `Viewer 1 [1]`・`Viewer 2 [2]`・シングルビューアの各合成済みARGBバッファと解像度を保持するVFX評価バンドル。
 */
internal class FusionEvaluatedBundle(
    val viewer1Pixels: IntArray,
    val viewer2Pixels: IntArray,
    val singleViewerPixels: IntArray,
    val width: Int,
    val height: Int
)

internal val FUSION_MERGE_APPLY_MODES = listOf(
    "Normal", "Screen", "Dissolve", "Linear Dodge (Add)",
    "Darken", "Multiply", "Color Burn", "Linear Burn", "Darker Color",
    "Lighten", "Color Dodge", "Lighter Color",
    "Overlay", "Soft Light", "Hard Light", "Vivid Light", "Linear Light", "Pin Light",
    "Difference", "Exclusion", "Subtract", "Hypotenuse", "Geometric"
)

internal val FUSION_MERGE_OPERATORS = listOf(
    "Over", "In", "Held Out", "Atop", "XOr", "Mask", "Stencil", "Under"
)

internal val FUSION_EDGES_MODES = listOf("Canvas", "Wrap", "Duplicate", "Mirror")
internal val FUSION_BG_TYPES = listOf("Solid Color", "Horizontal", "Vertical", "Four Corner", "Radial")
internal val FUSION_MASK_PAINT_MODES = listOf("Merge", "Add", "Subtract", "Minimum", "Maximum", "Multiply", "Invert")

/**
 * Node Compositor Quick Tool Bar organized into 6 divider-separated groups.
 * 日本語: VFXノードフロー上部に表示される6系統（ジェネレータ・カラー・合成／変形・エフェクト・マスク・パーティクル／3D）のクイックツール定義。
 */
internal val QUICK_TOOLBAR_GROUPS: List<Pair<String, List<String>>> = listOf(
    "Generators" to listOf("background", "fast_noise", "text_plus", "paint", "day_sky"),
    "Color" to listOf("color_corrector", "brightness_contrast", "color_curves", "hue_curves", "white_balance"),
    "Composite/Transform" to listOf("merge", "dissolve", "transform", "crop", "corner_pin", "dve"),
    "Warp/Optical" to listOf("blur", "directional_blur", "defocus", "sharpen", "glow", "light_rays", "displace"),
    "Masks/Keyers" to listOf("rectangle", "ellipse", "polygon", "bspline", "delta_keyer", "matte_control", "tracker"),
    "Particles/3D" to listOf("image_plane_3d", "shape_3d", "open_pbr", "merge_3d", "camera_3d", "point_light", "renderer_3d", "p_emitter", "p_render")
)

/**
 * Top-level `@Composable` workspace for BookCut Studio's node-based VFX compositor.
 * 日本語: BookCut Studio のノードベースVFXコンポジター全体を統括するトップレベル `@Composable` ワークスペース。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
fun FusionPageScreen(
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

    val activeClip = remember(timeline, state.selectedTimelineClipIds) {
        FusionFlowEngine.resolveActiveFusionClip(timeline, state.selectedTimelineClipIds)
    }

    val mediaItem = remember(project.mediaPool, activeClip?.mediaPoolItemId) {
        project.mediaPool.firstOrNull { it.id == activeClip?.mediaPoolItemId }
    }

    val composition = activeClip?.fusionComposition ?: FusionComposition.defaultPassthrough()
    val clipDuration = (activeClip?.durationFrames ?: 120L).coerceAtLeast(1L)
    val localFrame = if (activeClip != null) {
        (playheadFrame - activeClip.recordStartFrame).coerceIn(0L, clipDuration - 1L)
    } else {
        0L
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val projW = project.settings.timelineResolutionWidth.coerceAtLeast(1)
    val projH = project.settings.timelineResolutionHeight.coerceAtLeast(1)
    val isVertical = project.settings.isVerticalAspect

    val (liveFusionW, liveFusionH) = remember(projW, projH, isVertical) {
        val maxEdge = min(max(projW, projH).coerceAtLeast(320), 854)
        if (!isVertical && projW >= projH) {
            val h = ((maxEdge.toFloat() / projW) * projH).roundToInt().coerceAtLeast(64) and 0xFFFE
            (maxEdge and 0xFFFE) to h
        } else {
            val w = ((maxEdge.toFloat() / projH) * projW).roundToInt().coerceAtLeast(64) and 0xFFFE
            w to (maxEdge and 0xFFFE)
        }
    }
    val (pausedFusionW, pausedFusionH) = remember(projW, projH, isVertical) {
        val maxEdge = min(max(projW, projH).coerceAtLeast(320), 1280)
        if (!isVertical && projW >= projH) {
            val h = ((maxEdge.toFloat() / projW) * projH).roundToInt().coerceAtLeast(64) and 0xFFFE
            (maxEdge and 0xFFFE) to h
        } else {
            val w = ((maxEdge.toFloat() / projH) * projW).roundToInt().coerceAtLeast(64) and 0xFFFE
            w to (maxEdge and 0xFFFE)
        }
    }

    var dualViewerMode by remember { mutableStateOf(true) }
    // Tracks whether the user most recently routed slot 1 in Single-Viewer mode; default resolves viewer2NodeId ?: viewer1NodeId ?: mediaOutId
    var singleViewerPreferSlot1 by remember { mutableStateOf(false) }
    var observedViewer1Id by remember(activeClip?.id) { mutableStateOf(composition.viewer1NodeId) }
    var observedViewer2Id by remember(activeClip?.id) { mutableStateOf(composition.viewer2NodeId) }
    LaunchedEffect(composition.viewer1NodeId, composition.viewer2NodeId) {
        if (composition.viewer1NodeId != observedViewer1Id) {
            observedViewer1Id = composition.viewer1NodeId
            if (composition.viewer1NodeId != null) {
                singleViewerPreferSlot1 = true
            }
        }
        if (composition.viewer2NodeId != observedViewer2Id) {
            observedViewer2Id = composition.viewer2NodeId
            if (composition.viewer2NodeId != null) {
                singleViewerPreferSlot1 = false
            }
        }
    }

    val mediaOutId = remember(composition.nodes) {
        composition.nodes.firstOrNull { it.type == FusionNodeType.MEDIA_OUT }?.id ?: "mediaout1"
    }
    val effectiveSingleViewerNodeId = remember(composition.viewer1NodeId, composition.viewer2NodeId, mediaOutId, singleViewerPreferSlot1) {
        if (singleViewerPreferSlot1 && composition.viewer1NodeId != null) {
            composition.viewer1NodeId
        } else {
            composition.viewer2NodeId ?: composition.viewer1NodeId ?: mediaOutId
        }
    }

    val sourceFrame = activeClip?.computeSourceFrameAt(playheadFrame) ?: localFrame

    fun buildFusionBundle(w: Int, h: Int, precision: DecodePrecision): FusionEvaluatedBundle {
        val frameFetcher = TimelineFrameCompositor.buildFusionFrameFetcher(
            context = context,
            project = project,
            timeline = timeline,
            hostClip = activeClip,
            mediaItem = mediaItem,
            timelineFrame = playheadFrame,
            precision = precision,
            customLuts = controller.customLuts
        )
        val mediaIn = when {
            activeClip == null -> IntArray(w * h) { 0xFF000000.toInt() }
            timeline != null && TimelineFrameCompositor.isAdjustmentClip(activeClip, mediaItem) ->
                TimelineFrameCompositor.renderUnderlyingTracksPixels(
                    context = context,
                    project = project,
                    timeline = timeline,
                    belowTrackIndex = activeClip.trackIndex,
                    frameIndex = playheadFrame,
                    width = w,
                    height = h,
                    precision = precision,
                    customLuts = controller.customLuts
                )
            activeClip.generatorType.equals("Text+", ignoreCase = true) ||
                activeClip.generatorType.equals("VFX Composition", ignoreCase = true) ||
                activeClip.generatorType.equals("Node Composition", ignoreCase = true) ||
                activeClip.generatorType.equals("Fusion Composition", ignoreCase = true) ->
                IntArray(w * h)
            mediaItem?.linkedTimelineId != null &&
                composition.nodes.any { it.type == FusionNodeType.MEDIA_IN && it.layerTrackIndex != null } ->
                composition.nodes.firstOrNull { it.id == "mediain1" }
                    ?.let { frameFetcher(it, localFrame, w, h) }
                    ?: IntArray(w * h)
            else ->
                TimelineFrameCompositor.decodeSingleClipPreColorPixels(
                    context = context,
                    project = project,
                    timeline = timeline,
                    clip = activeClip,
                    timelineFrame = playheadFrame,
                    width = w,
                    height = h,
                    precision = precision,
                    customLuts = controller.customLuts
                )
        }
        val v1Id = composition.viewer1NodeId
        val v2Id = composition.viewer2NodeId ?: mediaOutId
        val singleId = effectiveSingleViewerNodeId ?: mediaOutId

        if (state.bypassColorAndFusion) {
            val copy1 = if (v1Id != null) mediaIn.copyOf() else IntArray(w * h)
            val copy2 = mediaIn.copyOf()
            return FusionEvaluatedBundle(copy1, copy2, mediaIn, w, h)
        }

        val v1 = if (v1Id != null) {
            FusionFlowEngine.evaluateComposition(
                mediaInPixels = mediaIn,
                width = w,
                height = h,
                composition = composition,
                targetNodeId = v1Id,
                frameIndex = localFrame,
                totalDurationFrames = clipDuration,
                frameFetcher = frameFetcher
            )
        } else {
            IntArray(w * h)
        }
        val v2 = if (v2Id == v1Id) {
            v1
        } else {
            FusionFlowEngine.evaluateComposition(
                mediaInPixels = mediaIn,
                width = w,
                height = h,
                composition = composition,
                targetNodeId = v2Id,
                frameIndex = localFrame,
                totalDurationFrames = clipDuration,
                frameFetcher = frameFetcher
            )
        }
        val single = when (singleId) {
            v2Id -> v2
            v1Id -> v1
            else -> FusionFlowEngine.evaluateComposition(
                mediaInPixels = mediaIn,
                width = w,
                height = h,
                composition = composition,
                targetNodeId = singleId,
                frameIndex = localFrame,
                totalDurationFrames = clipDuration,
                frameFetcher = frameFetcher
            )
        }
        return FusionEvaluatedBundle(v1, v2, single, w, h)
    }

    var asyncFusionBundle by remember { mutableStateOf<FusionEvaluatedBundle?>(null) }
    val evalHolder = remember {
        object {
            @Volatile var eval: (Int, Int, DecodePrecision) -> FusionEvaluatedBundle = { w, h, p -> buildFusionBundle(w, h, p) }
            @Volatile var liveW: Int = liveFusionW
            @Volatile var liveH: Int = liveFusionH
            @Volatile var pausedW: Int = pausedFusionW
            @Volatile var pausedH: Int = pausedFusionH
            @Volatile var hasMediaUri: Boolean = mediaItem?.filePathOrUri?.isNotBlank() == true
        }
    }
    evalHolder.eval = { w, h, p -> buildFusionBundle(w, h, p) }
    evalHolder.liveW = liveFusionW
    evalHolder.liveH = liveFusionH
    evalHolder.pausedW = pausedFusionW
    evalHolder.pausedH = pausedFusionH
    evalHolder.hasMediaUri = mediaItem?.filePathOrUri?.isNotBlank() == true

    val latestIsPlaying = rememberUpdatedState(state.isPlaying)
    val latestFrame = rememberUpdatedState(playheadFrame)
    val fusionEvalSignal = remember { Channel<Unit>(Channel.CONFLATED) }

    LaunchedEffect(
        activeClip?.id,
        activeClip?.trackIndex,
        activeClip?.generatorType,
        activeClip?.properties,
        activeClip?.ografTemplateId,
        activeClip?.ografValues,
        activeClip?.activeMulticamVideoAngle,
        timeline?.clips,
        timeline?.tracks,
        project.timelines,
        project.mediaPool,
        state.installedTemplatePackages,
        mediaItem?.id,
        mediaItem?.filePathOrUri,
        mediaItem?.proceduralPatternId,
        playheadFrame,
        sourceFrame,
        localFrame,
        state.isPlaying,
        dualViewerMode,
        singleViewerPreferSlot1,
        project.settings.inputMismatchBehavior,
        composition,
        state.bypassColorAndFusion,
        liveFusionW,
        liveFusionH,
        pausedFusionW,
        pausedFusionH
    ) {
        fusionEvalSignal.trySend(Unit)
    }

    LaunchedEffect(Unit) {
        for (sig in fusionEvalSignal) {
            if (!isActive) break
            val playing = latestIsPlaying.value
            val startF = latestFrame.value
            val fastPrec = if (playing) DecodePrecision.PLAYBACK_STREAM else DecodePrecision.FAST_SCRUB
            val lw = evalHolder.liveW
            val lh = evalHolder.liveH
            val fastBundle = withContext(Dispatchers.Default) {
                evalHolder.eval(lw, lh, fastPrec)
            }
            asyncFusionBundle = fastBundle

            val pw = evalHolder.pausedW
            val ph = evalHolder.pausedH
            if (!playing && fusionEvalSignal.isEmpty && (pw > lw || evalHolder.hasMediaUri)) {
                delay(55L)
                if (fusionEvalSignal.isEmpty && !latestIsPlaying.value && latestFrame.value == startF) {
                    val fullBundle = withContext(Dispatchers.Default) {
                        evalHolder.eval(pw, ph, DecodePrecision.FRAME_ACCURATE)
                    }
                    if (fusionEvalSignal.isEmpty && latestFrame.value == startF) {
                        asyncFusionBundle = fullBundle
                    }
                }
            }
        }
    }

    val activeFusionBundle = asyncFusionBundle ?: remember(mediaItem?.filePathOrUri, isVertical) {
        if (mediaItem?.filePathOrUri.isNullOrBlank()) {
            val initW = if (isVertical) 180 else 320
            val initH = if (isVertical) 320 else 180
            buildFusionBundle(initW, initH, DecodePrecision.FAST_SCRUB)
        } else {
            val initW = if (isVertical) 36 else 64
            val initH = if (isVertical) 64 else 36
            val blk = IntArray(initW * initH) { 0xFF000000.toInt() }
            FusionEvaluatedBundle(blk, blk.copyOf(), blk.copyOf(), initW, initH)
        }
    }

    val evalW = activeFusionBundle.width
    val evalH = activeFusionBundle.height
    val viewer1Pixels = activeFusionBundle.viewer1Pixels
    val viewer2Pixels = activeFusionBundle.viewer2Pixels
    val singleViewerPixels = activeFusionBundle.singleViewerPixels

    var probeNormX by remember { mutableFloatStateOf(0.50f) }
    var probeNormY by remember { mutableFloatStateOf(0.50f) }
    var probeArgb by remember { mutableIntStateOf(0xFFB4AE6B.toInt()) }

    val latestActiveClip by rememberUpdatedState(activeClip)
    val latestTimelineId by rememberUpdatedState(timeline?.id)

    fun mutateActiveComposition(banner: String? = null, transform: (FusionComposition) -> FusionComposition) {
        val targetClipId = latestActiveClip?.id ?: return
        val tlId = latestTimelineId ?: return
        controller.mutateProject(
            domain = UndoStackDomain.FUSION_COMPOSITING,
            bannerMessage = banner
        ) { proj ->
            val pH = proj.settings.timelineResolutionHeight.coerceAtLeast(1)
            val pW = proj.settings.timelineResolutionWidth.coerceAtLeast(1)
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != tlId) tl
                    else tl.copy(
                        clips = tl.clips.map { c ->
                            if (c.id == targetClipId) {
                                val nextComp = transform(c.fusionComposition)
                                val nextProps = if (c.generatorType.equals("Text+", ignoreCase = true)) {
                                    FusionFlowEngine.syncFusionTextPlusToClipProps(nextComp, c.properties, pH, pW)
                                } else {
                                    c.properties
                                }
                                c.copy(fusionComposition = nextComp, properties = nextProps)
                            } else c
                        }
                    )
                }
            )
        }
    }

    fun updateSelectedNodeInComp(updated: FusionNode) {
        val existing = composition.nodes.firstOrNull { it.id == updated.id }
        if (existing?.isLocked == true &&
            updated.isLocked == existing.isLocked &&
            updated.enabled == existing.enabled &&
            updated.cacheToDisk == existing.cacheToDisk &&
            updated.name == existing.name
        ) {
            controller.updateUi { it.copy(statusBannerMessage = "Node '${existing.name}' is locked") }
            return
        }
        mutateActiveComposition(null) { comp ->
            comp.copy(nodes = comp.nodes.map { if (it.id == updated.id) updated else it })
        }
    }

    var renamingNodeId by remember { mutableStateOf<String?>(null) }
    var renameNodeDraft by remember { mutableStateOf("") }

    // Real multi-frame SAD patch tracking runner invoked by Tracker / PlanarTracker Inspector
    fun runSadTracker(forward: Boolean) {
        val clip = latestActiveClip ?: return
        val sel = composition.nodes.firstOrNull { it.id == composition.selectedNodeId } ?: return
        val startLocal = localFrame
        val endLocal = if (forward) min(clipDuration - 1L, startLocal + 24L) else max(0L, startLocal - 24L)
        if (startLocal == endLocal) return

        val projSnapshot = project
        val tlSnapshot = timeline
        val lutsSnapshot = controller.customLuts

        scope.launch(Dispatchers.Default) {
            val tw = 192
            val th = 108
            fun filterRange(list: List<KeyframePoint>): MutableList<KeyframePoint> =
                list.filterNot {
                    if (forward) it.frameOffset in startLocal..endLocal else it.frameOffset in endLocal..startLocal
                }.toMutableList()

            fun decodeTrackFrame(localF: Long): IntArray =
                TimelineFrameCompositor.decodeSingleClipPreColorPixels(
                    context = context,
                    project = projSnapshot,
                    timeline = tlSnapshot,
                    clip = clip,
                    timelineFrame = clip.recordStartFrame + localF,
                    width = tw,
                    height = th,
                    precision = DecodePrecision.FAST_SCRUB,
                    customLuts = lutsSnapshot
                )

            val isPlanar = sel.type == FusionNodeType.PLANAR_TRACKER
            var curX = FusionFlowEngine.evaluateAnimatedParam(sel, "centerX", sel.centerX, startLocal)
            var curY = FusionFlowEngine.evaluateAnimatedParam(sel, "centerY", sel.centerY, startLocal)
            val kfX = filterRange(sel.keyframes["centerX"].orEmpty())
            val kfY = filterRange(sel.keyframes["centerY"].orEmpty())
            kfX.add(KeyframePoint(startLocal, curX, "Linear"))
            kfY.add(KeyframePoint(startLocal, curY, "Linear"))

            var tlX = FusionFlowEngine.evaluateAnimatedParam(sel, "cornerTopLeftX", sel.cornerTopLeftX, startLocal)
            var tlY = FusionFlowEngine.evaluateAnimatedParam(sel, "cornerTopLeftY", sel.cornerTopLeftY, startLocal)
            var trX = FusionFlowEngine.evaluateAnimatedParam(sel, "cornerTopRightX", sel.cornerTopRightX, startLocal)
            var trY = FusionFlowEngine.evaluateAnimatedParam(sel, "cornerTopRightY", sel.cornerTopRightY, startLocal)
            var blX = FusionFlowEngine.evaluateAnimatedParam(sel, "cornerBottomLeftX", sel.cornerBottomLeftX, startLocal)
            var blY = FusionFlowEngine.evaluateAnimatedParam(sel, "cornerBottomLeftY", sel.cornerBottomLeftY, startLocal)
            var brX = FusionFlowEngine.evaluateAnimatedParam(sel, "cornerBottomRightX", sel.cornerBottomRightX, startLocal)
            var brY = FusionFlowEngine.evaluateAnimatedParam(sel, "cornerBottomRightY", sel.cornerBottomRightY, startLocal)

            val kfTlX = filterRange(sel.keyframes["cornerTopLeftX"].orEmpty())
            val kfTlY = filterRange(sel.keyframes["cornerTopLeftY"].orEmpty())
            val kfTrX = filterRange(sel.keyframes["cornerTopRightX"].orEmpty())
            val kfTrY = filterRange(sel.keyframes["cornerTopRightY"].orEmpty())
            val kfBlX = filterRange(sel.keyframes["cornerBottomLeftX"].orEmpty())
            val kfBlY = filterRange(sel.keyframes["cornerBottomLeftY"].orEmpty())
            val kfBrX = filterRange(sel.keyframes["cornerBottomRightX"].orEmpty())
            val kfBrY = filterRange(sel.keyframes["cornerBottomRightY"].orEmpty())

            if (isPlanar) {
                kfTlX.add(KeyframePoint(startLocal, tlX, "Linear"))
                kfTlY.add(KeyframePoint(startLocal, tlY, "Linear"))
                kfTrX.add(KeyframePoint(startLocal, trX, "Linear"))
                kfTrY.add(KeyframePoint(startLocal, trY, "Linear"))
                kfBlX.add(KeyframePoint(startLocal, blX, "Linear"))
                kfBlY.add(KeyframePoint(startLocal, blY, "Linear"))
                kfBrX.add(KeyframePoint(startLocal, brX, "Linear"))
                kfBrY.add(KeyframePoint(startLocal, brY, "Linear"))
            }

            var prevPixels = decodeTrackFrame(startLocal)

            val step = if (forward) 1L else -1L
            var f = startLocal + step
            while (if (forward) f <= endLocal else f >= endLocal) {
                val currPixels = decodeTrackFrame(f)
                if (isPlanar) {
                    val (nTlX, nTlY) = FusionFlowEngine.trackPatchSad(prevPixels, currPixels, tw, th, tlX, tlY)
                    val (nTrX, nTrY) = FusionFlowEngine.trackPatchSad(prevPixels, currPixels, tw, th, trX, trY)
                    val (nBlX, nBlY) = FusionFlowEngine.trackPatchSad(prevPixels, currPixels, tw, th, blX, blY)
                    val (nBrX, nBrY) = FusionFlowEngine.trackPatchSad(prevPixels, currPixels, tw, th, brX, brY)
                    tlX = nTlX; tlY = nTlY
                    trX = nTrX; trY = nTrY
                    blX = nBlX; blY = nBlY
                    brX = nBrX; brY = nBrY
                    curX = (tlX + trX + blX + brX) * 0.25f
                    curY = (tlY + trY + blY + brY) * 0.25f
                    kfTlX.add(KeyframePoint(f, tlX, "Linear"))
                    kfTlY.add(KeyframePoint(f, tlY, "Linear"))
                    kfTrX.add(KeyframePoint(f, trX, "Linear"))
                    kfTrY.add(KeyframePoint(f, trY, "Linear"))
                    kfBlX.add(KeyframePoint(f, blX, "Linear"))
                    kfBlY.add(KeyframePoint(f, blY, "Linear"))
                    kfBrX.add(KeyframePoint(f, brX, "Linear"))
                    kfBrY.add(KeyframePoint(f, brY, "Linear"))
                    kfX.add(KeyframePoint(f, curX, "Linear"))
                    kfY.add(KeyframePoint(f, curY, "Linear"))
                } else {
                    val (nx, ny) = FusionFlowEngine.trackPatchSad(
                        prevPixels = prevPixels,
                        currPixels = currPixels,
                        width = tw,
                        height = th,
                        centerX = curX,
                        centerY = curY
                    )
                    curX = nx
                    curY = ny
                    kfX.add(KeyframePoint(f, curX, "Linear"))
                    kfY.add(KeyframePoint(f, curY, "Linear"))
                }
                prevPixels = currPixels
                f += step
            }

            withContext(Dispatchers.Main) {
                val newKfs = sel.keyframes.toMutableMap()
                newKfs["centerX"] = kfX.sortedBy { it.frameOffset }
                newKfs["centerY"] = kfY.sortedBy { it.frameOffset }
                if (isPlanar) {
                    newKfs["cornerTopLeftX"] = kfTlX.sortedBy { it.frameOffset }
                    newKfs["cornerTopLeftY"] = kfTlY.sortedBy { it.frameOffset }
                    newKfs["cornerTopRightX"] = kfTrX.sortedBy { it.frameOffset }
                    newKfs["cornerTopRightY"] = kfTrY.sortedBy { it.frameOffset }
                    newKfs["cornerBottomLeftX"] = kfBlX.sortedBy { it.frameOffset }
                    newKfs["cornerBottomLeftY"] = kfBlY.sortedBy { it.frameOffset }
                    newKfs["cornerBottomRightX"] = kfBrX.sortedBy { it.frameOffset }
                    newKfs["cornerBottomRightY"] = kfBrY.sortedBy { it.frameOffset }
                }
                mutateActiveComposition("Tracked ${abs(endLocal - startLocal)} frames") { comp ->
                    comp.copy(
                        nodes = comp.nodes.map { n ->
                            if (n.id != sel.id) n
                            else if (isPlanar) {
                                n.copy(
                                    centerX = curX,
                                    centerY = curY,
                                    cornerTopLeftX = tlX,
                                    cornerTopLeftY = tlY,
                                    cornerTopRightX = trX,
                                    cornerTopRightY = trY,
                                    cornerBottomLeftX = blX,
                                    cornerBottomLeftY = blY,
                                    cornerBottomRightX = brX,
                                    cornerBottomRightY = brY,
                                    keyframes = newKfs
                                )
                            } else {
                                n.copy(centerX = curX, centerY = curY, keyframes = newKfs)
                            }
                        }
                    )
                }
                controller.seekTimelineFrame(clip.recordStartFrame + endLocal)
            }
        }
    }

    val selectedNode = remember(composition.nodes, composition.selectedNodeId) {
        composition.nodes.firstOrNull { it.id == composition.selectedNodeId }
    }
    val resolvedSelectedNode = remember(selectedNode, localFrame, clipDuration) {
        selectedNode?.let { FusionFlowEngine.resolveAnimatedNode(it, localFrame, totalDurationFrames = clipDuration) }
    }

    var pageRootPosPx by remember { mutableStateOf(Offset.Zero) }
    var draggedToolSpec by remember { mutableStateOf<FusionToolSpec?>(null) }
    var draggedToolRootPosPx by remember { mutableStateOf(Offset.Zero) }
    var flowToolDropReceiver by remember { mutableStateOf<((FusionToolSpec, Offset) -> Boolean)?>(null) }

    val onToolDragStart: (FusionToolSpec, Offset) -> Unit = { spec, rootPos ->
        draggedToolSpec = spec
        draggedToolRootPosPx = rootPos
    }
    val onToolDragMove: (Offset) -> Unit = { rootPos ->
        draggedToolRootPosPx = rootPos
    }
    val onToolDragEnd: (FusionToolSpec, Offset) -> Unit = { spec, rootPos ->
        val receiver = flowToolDropReceiver
        draggedToolSpec = null
        receiver?.invoke(spec, rootPos)
    }
    val onToolDragCancel: () -> Unit = {
        draggedToolSpec = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.GlobalBarBg)
            .onGloballyPositioned { coords -> pageRootPosPx = coords.positionInRoot() }
            .onPreviewKeyEvent { kev ->
                if (kev.type != KeyEventType.KeyDown || state.isTextFieldFocused) return@onPreviewKeyEvent false
                when {
                    kev.isShiftPressed && kev.key == Key.Spacebar -> {
                        controller.updateUi { it.copy(showFusionToolSelectPopup = true) }
                        true
                    }
                    kev.key == Key.One && !kev.isCtrlPressed && !kev.isMetaPressed -> {
                        val selId = composition.selectedNodeId ?: return@onPreviewKeyEvent false
                        singleViewerPreferSlot1 = true
                        mutateActiveComposition(null) { comp ->
                            comp.copy(viewer1NodeId = if (comp.viewer1NodeId == selId && dualViewerMode) null else selId)
                        }
                        true
                    }
                    kev.key == Key.Two && !kev.isCtrlPressed && !kev.isMetaPressed -> {
                        val selId = composition.selectedNodeId ?: return@onPreviewKeyEvent false
                        singleViewerPreferSlot1 = false
                        mutateActiveComposition(null) { comp ->
                            comp.copy(viewer2NodeId = if (comp.viewer2NodeId == selId && dualViewerMode) null else selId)
                        }
                        true
                    }
                    (kev.isCtrlPressed || kev.isMetaPressed) && kev.key == Key.P -> {
                        val sel = selectedNode ?: return@onPreviewKeyEvent false
                        if (sel.type != FusionNodeType.MEDIA_OUT) {
                            updateSelectedNodeInComp(sel.copy(enabled = !sel.enabled))
                        }
                        true
                    }
                    kev.key == Key.F2 -> {
                        val sel = selectedNode ?: return@onPreviewKeyEvent false
                        renamingNodeId = sel.id
                        renameNodeDraft = sel.name
                        true
                    }
                    else -> false
                }
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Top Toolbar
            FusionTopToolbar(state = state, controller = controller)
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // 2. Main Workspace Body
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Left Drawer: Media Pool & Effects Library (All 73 Node Tools)
                if (state.fusionShowMediaPool || state.fusionShowEffects) {
                    FusionLeftLibraryColumn(
                        state = state,
                        controller = controller,
                        project = project,
                        onAddMediaItemAsNode = { item ->
                            mutateActiveComposition("Added '${item.name}' as MediaIn") { comp ->
                                insertMediaPoolItemIntoComposition(comp, item)
                            }
                        },
                        onInsertToolSpec = { spec ->
                            mutateActiveComposition("Inserted ${spec.label}") { comp ->
                                FusionFlowEngine.insertToolSpecAfterSelected(comp, spec)
                            }
                        },
                        onInsertTemplateMacro = { pkg, tpl ->
                            mutateActiveComposition("Inserted template '${tpl.name}'") { comp ->
                                insertInstalledTemplateIntoComposition(comp, pkg, tpl)
                            }
                        },
                        onToolDragStart = onToolDragStart,
                        onToolDragMove = onToolDragMove,
                        onToolDragEnd = onToolDragEnd,
                        onToolDragCancel = onToolDragCancel
                    )
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                }

                // Center Compositing Column
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Row(
                        modifier = Modifier
                            .weight(0.48f)
                            .fillMaxWidth()
                            .background(ResolveColors.ViewerSurround)
                    ) {
                        val v1Node = composition.nodes.firstOrNull { it.id == composition.viewer1NodeId }
                        val v2Node = composition.nodes.firstOrNull { it.id == composition.viewer2NodeId }
                        val singleNode = composition.nodes.firstOrNull { it.id == effectiveSingleViewerNodeId }
                        fun mediaNodeViewerTitle(node: FusionNode): String {
                            if (node.type != FusionNodeType.MEDIA_IN) return node.name
                            val linkedName = node.mediaPoolItemId?.let { mid ->
                                project.mediaPool.firstOrNull { it.id == mid }?.name
                            }
                            return when {
                                linkedName != null -> "${node.name}: $linkedName"
                                node.id == "mediain1" -> "${node.name}: ${activeClip?.name ?: "No Clip"}"
                                else -> node.name
                            }
                        }

                        if (dualViewerMode) {
                            FusionFloat32ViewerPane(
                                viewerIndex = 1,
                                title = v1Node?.let(::mediaNodeViewerTitle) ?: "Left Viewer (Unassigned)",
                                pixels = viewer1Pixels,
                                comparePixels = viewer2Pixels,
                                evalW = evalW,
                                evalH = evalH,
                                projW = projW,
                                projH = projH,
                                dualViewerMode = true,
                                selectedNode = selectedNode,
                                resolvedNode = resolvedSelectedNode,
                                localFrame = localFrame,
                                onUpdateSelectedNode = ::updateSelectedNodeInComp,
                                onToggleDualViewer = { dualViewerMode = false },
                                onPixelHover = { nx, ny, argb ->
                                    probeNormX = nx
                                    probeNormY = ny
                                    probeArgb = argb
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                            FusionFloat32ViewerPane(
                                viewerIndex = 2,
                                title = v2Node?.let(::mediaNodeViewerTitle) ?: "MediaOut1",
                                pixels = viewer2Pixels,
                                comparePixels = viewer1Pixels,
                                evalW = evalW,
                                evalH = evalH,
                                projW = projW,
                                projH = projH,
                                dualViewerMode = true,
                                selectedNode = selectedNode,
                                resolvedNode = resolvedSelectedNode,
                                localFrame = localFrame,
                                onUpdateSelectedNode = ::updateSelectedNodeInComp,
                                onToggleDualViewer = { dualViewerMode = false },
                                onPixelHover = { nx, ny, argb ->
                                    probeNormX = nx
                                    probeNormY = ny
                                    probeArgb = argb
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        } else {
                            // Single-Viewer Mode: resolves viewer2NodeId ?: viewer1NodeId ?: mediaOutId (or slot 1 when pressed)
                            FusionFloat32ViewerPane(
                                viewerIndex = 2,
                                title = singleNode?.let(::mediaNodeViewerTitle) ?: "MediaOut1",
                                pixels = singleViewerPixels,
                                comparePixels = if (effectiveSingleViewerNodeId == composition.viewer1NodeId) viewer2Pixels else viewer1Pixels,
                                evalW = evalW,
                                evalH = evalH,
                                projW = projW,
                                projH = projH,
                                dualViewerMode = false,
                                selectedNode = selectedNode,
                                resolvedNode = resolvedSelectedNode,
                                localFrame = localFrame,
                                onUpdateSelectedNode = ::updateSelectedNodeInComp,
                                onToggleDualViewer = { dualViewerMode = true },
                                onPixelHover = { nx, ny, argb ->
                                    probeNormX = nx
                                    probeNormY = ny
                                    probeArgb = argb
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }

                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    // Frame Ruler (pointerInput(Unit) + rememberUpdatedState)
                    FusionFrameRuler(
                        currentFrame = localFrame,
                        durationFrames = clipDuration,
                        selectedNode = selectedNode,
                        onSeekLocalFrame = { targetLocal ->
                            val base = activeClip?.recordStartFrame ?: 0L
                            controller.seekTimelineFrame(base + targetLocal.coerceIn(0L, clipDuration - 1L))
                        }
                    )

                    // Transport Bar
                    FusionTransportBar(
                        localFrame = localFrame,
                        durationFrames = clipDuration,
                        fps = project.settings.timelineFrameRate,
                        isPlaying = state.isPlaying,
                        loopPlayback = state.loopPlayback,
                        onSeekStart = { controller.seekTimelineFrame(activeClip?.recordStartFrame ?: 0L) },
                        onStepBack = { controller.stepFrames(-1L) },
                        onStop = { controller.shuttleStopK() },
                        onPlayPause = { controller.togglePlayPause() },
                        onStepForward = { controller.stepFrames(1L) },
                        onSeekEnd = {
                            val base = activeClip?.recordStartFrame ?: 0L
                            controller.seekTimelineFrame((base + clipDuration - 1L).coerceAtLeast(0L))
                        },
                        onToggleLoop = { controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) } }
                    )

                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                    // 6-Group Quick Tool Bar + Shift+Space Select Tool launcher
                    FusionQuickNodeShelf(
                        onInsertToolSpec = { spec ->
                            mutateActiveComposition("Inserted ${spec.label}") { comp ->
                                FusionFlowEngine.insertToolSpecAfterSelected(comp, spec)
                            }
                        },
                        onOpenSelectToolModal = {
                            controller.updateUi { it.copy(showFusionToolSelectPopup = true) }
                        },
                        onToolDragStart = onToolDragStart,
                        onToolDragMove = onToolDragMove,
                        onToolDragEnd = onToolDragEnd,
                        onToolDragCancel = onToolDragCancel
                    )

                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    // Lower 3-Way Horizontal Split: Nodes | Spline | Keyframes
                    val anyLowerPanel = state.fusionShowNodes || state.fusionShowSpline || state.fusionShowKeyframes
                    if (anyLowerPanel) {
                        Row(
                            modifier = Modifier
                                .weight(0.52f)
                                .fillMaxWidth()
                        ) {
                            if (state.fusionShowNodes) {
                                FusionNodeFlowEditor(
                                    state = state,
                                    controller = controller,
                                    composition = composition,
                                    clipLabel = activeClip?.name ?: "MediaIn1",
                                    mediaPool = project.mediaPool,
                                    onMutateComposition = { desc, fn -> mutateActiveComposition(desc, fn) },
                                    onAssignViewerSlot = { slot, nodeId ->
                                        if (slot == 1) {
                                            singleViewerPreferSlot1 = true
                                            mutateActiveComposition(null) { comp ->
                                                val toggleOff = comp.viewer1NodeId == nodeId && dualViewerMode
                                                comp.copy(viewer1NodeId = if (toggleOff) null else nodeId)
                                            }
                                        } else {
                                            singleViewerPreferSlot1 = false
                                            mutateActiveComposition(null) { comp ->
                                                val toggleOff = comp.viewer2NodeId == nodeId && dualViewerMode
                                                comp.copy(viewer2NodeId = if (toggleOff) null else nodeId)
                                            }
                                        }
                                    },
                                    onOpenAddToolPopup = {
                                        controller.updateUi { it.copy(showFusionToolSelectPopup = true) }
                                    },
                                    onRequestRenameNode = { node ->
                                        renamingNodeId = node.id
                                        renameNodeDraft = node.name
                                    },
                                    onRegisterExternalToolDrop = { handler ->
                                        flowToolDropReceiver = handler
                                    },
                                    modifier = Modifier
                                        .weight(if (state.fusionShowSpline || state.fusionShowKeyframes) 1.25f else 1f)
                                        .fillMaxHeight()
                                )
                            }

                            if (state.fusionShowSpline) {
                                if (state.fusionShowNodes) {
                                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                                }
                                FusionSplineEditorPanel(
                                    composition = composition,
                                    currentFrame = localFrame,
                                    durationFrames = clipDuration,
                                    onUpdateNode = ::updateSelectedNodeInComp,
                                    onSeekLocalFrame = { targetLocal ->
                                        val base = activeClip?.recordStartFrame ?: 0L
                                        controller.seekTimelineFrame(base + targetLocal.coerceIn(0L, clipDuration - 1L))
                                    },
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                )
                            }

                            if (state.fusionShowKeyframes) {
                                if (state.fusionShowNodes || state.fusionShowSpline) {
                                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                                }
                                FusionKeyframesPanel(
                                    composition = composition,
                                    clipName = activeClip?.name ?: "No Clip",
                                    currentFrame = localFrame,
                                    durationFrames = clipDuration,
                                    onSelectNode = { nodeId ->
                                        mutateActiveComposition { it.copy(selectedNodeId = nodeId) }
                                    },
                                    onUpdateNode = { updated ->
                                        mutateActiveComposition(null) { comp ->
                                            comp.copy(nodes = comp.nodes.map { if (it.id == updated.id) updated else it })
                                        }
                                    },
                                    onSeekLocalFrame = { targetLocal ->
                                        val base = activeClip?.recordStartFrame ?: 0L
                                        controller.seekTimelineFrame(base + targetLocal.coerceIn(0L, clipDuration - 1L))
                                    },
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                )
                            }
                        }
                    }

                    // Bottom Clips Filmstrip
                    if (state.fusionShowClips && videoClips.isNotEmpty()) {
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                        FusionClipsStrip(
                            clips = videoClips,
                            project = project,
                            activeClipId = activeClip?.id,
                            onSelectClip = { clip ->
                                controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                                controller.seekTimelineFrame(clip.recordStartFrame)
                            }
                        )
                    }
                }

                // Right Metadata & Inspector Column
                if (state.fusionShowMetadata || state.fusionShowInspector) {
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    Column(
                        modifier = Modifier
                            .width(316.dp)
                            .fillMaxHeight()
                            .background(ResolveColors.PanelBodyBg)
                    ) {
                        if (state.fusionShowMetadata) {
                            FusionMetadataCard(
                                clip = activeClip,
                                mediaItem = mediaItem,
                                projW = projW,
                                projH = projH,
                                nodeCount = composition.nodes.size
                            )
                            if (state.fusionShowInspector) {
                                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                            }
                        }
                        if (state.fusionShowInspector) {
                            FusionInspectorPanel(
                                composition = composition,
                                clipName = activeClip?.name ?: "No Clip",
                                localFrame = localFrame,
                                clipDuration = clipDuration,
                                probeArgb = probeArgb,
                                installedTemplatePackages = state.installedTemplatePackages,
                                mediaPool = project.mediaPool,
                                onUpdateSelectedNode = ::updateSelectedNodeInComp,
                                onSwapMergeInputs = { mergeId ->
                                    mutateActiveComposition("Swapped Merge BG/FG inputs") { comp ->
                                        comp.copy(
                                            pipes = comp.pipes.map { p ->
                                                if (p.toNodeId != mergeId) p
                                                else when (p.toPortRole) {
                                                    FusionPortRole.YELLOW_PRIMARY_BG -> p.copy(toPortRole = FusionPortRole.GREEN_SECONDARY_FG)
                                                    FusionPortRole.GREEN_SECONDARY_FG -> p.copy(toPortRole = FusionPortRole.YELLOW_PRIMARY_BG)
                                                    else -> p
                                                }
                                            }
                                        )
                                    }
                                },
                                onRunTracker = { forward -> runSadTracker(forward) },
                                onDeleteNode = { nodeId ->
                                    val target = composition.nodes.firstOrNull { it.id == nodeId }
                                    if (target?.isLocked == true) {
                                        controller.updateUi { it.copy(statusBannerMessage = "Node '${target.name}' is locked") }
                                    } else if (nodeId != "mediain1" && target?.type != FusionNodeType.MEDIA_OUT) {
                                        mutateActiveComposition("Deleted VFX node") { comp ->
                                            FusionFlowEngine.deleteNode(comp, nodeId)
                                        }
                                    }
                                },
                                onRenderSaver = { saverId ->
                                    ResolveEditorialActions.renderAllFusionSavers(
                                        state = state,
                                        controller = controller,
                                        targetSaverNodeId = saverId
                                    )
                                },
                                onOpenCreateMacro = {
                                    controller.updateUi { it.copy(showCreateMacroModal = true) }
                                },
                                modifier = Modifier.weight(1f).fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // 3. Telemetry Footer
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            FusionTelemetryFooter(
                normX = probeNormX,
                normY = probeNormY,
                projW = projW,
                projH = projH,
                argb = probeArgb,
                nodeCount = composition.nodes.size
            )
        }

        // 3b. Floating ghost tile when dragging a tool chip onto the Node Flow / onto a Pipe
        val activeDraggedSpec = draggedToolSpec
        if (activeDraggedSpec != null) {
            val ghostLocal = draggedToolRootPosPx - pageRootPosPx
            val gx = ghostLocal.x.takeIf { it.isFinite() }?.roundToInt() ?: 0
            val gy = ghostLocal.y.takeIf { it.isFinite() }?.roundToInt() ?: 0
            Box(
                modifier = Modifier
                    .offset { IntOffset(gx - 48, gy - 14) }
                    .height(26.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(ResolveColors.FusionActiveNode.copy(alpha = 0.88f))
                    .border(1.5.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${activeDraggedSpec.label} [${activeDraggedSpec.shortCode}]",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
            }
        }

        // 4. Floating `Shift+Space` Select Tool Fuzzy Search Modal
        if (state.showFusionToolSelectPopup) {
            FusionSelectToolModal(
                onDismiss = { controller.updateUi { it.copy(showFusionToolSelectPopup = false) } },
                onSelectTool = { spec ->
                    controller.updateUi { it.copy(showFusionToolSelectPopup = false) }
                    mutateActiveComposition("Added ${spec.label}") { comp ->
                        FusionFlowEngine.insertToolSpecAfterSelected(comp, spec)
                    }
                }
            )
        }

        // 5. Inline Rename Tool Dialog (F2 / Right-Click -> Rename...)
        val activeRenamingId = renamingNodeId
        if (activeRenamingId != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x88000000))
                    .pointerInput(Unit) { detectTapGestures { renamingNodeId = null } },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .width(340.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(ResolveColors.PanelBodyBg)
                        .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                        .pointerInput(Unit) { detectTapGestures { /* consume */ } }
                ) {
                    ResolvePanelHeader(title = "Rename Tool") {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(15.dp).clickable { renamingNodeId = null }
                        )
                    }
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Enter a new name for this Node tool:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                        ResolveTextField(
                            value = renameNodeDraft,
                            onValueChange = { renameNodeDraft = it },
                            placeholder = "Tool Name",
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            ResolvePillButton(text = "Cancel", onClick = { renamingNodeId = null }, height = 24.dp)
                            Spacer(Modifier.width(8.dp))
                            ResolvePillButton(
                                text = "OK",
                                isPrimaryAccent = true,
                                enabled = renameNodeDraft.trim().isNotEmpty(),
                                height = 24.dp,
                                onClick = {
                                    val clean = renameNodeDraft.trim()
                                    if (clean.isNotEmpty()) {
                                        mutateActiveComposition("Renamed tool to '$clean'") { comp ->
                                            comp.copy(
                                                nodes = comp.nodes.map { n ->
                                                    if (n.id == activeRenamingId) n.copy(name = clean) else n
                                                }
                                            )
                                        }
                                    }
                                    renamingNodeId = null
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun Modifier.fusionDraggableToolChip(
    spec: FusionToolSpec,
    onDragStartRoot: (FusionToolSpec, Offset) -> Unit,
    onDragMoveRoot: (Offset) -> Unit,
    onDragEndRoot: (FusionToolSpec, Offset) -> Unit,
    onDragCancel: () -> Unit
): Modifier = composed {
    var chipRootPos by remember { mutableStateOf(Offset.Zero) }
    var lastRootPos by remember { mutableStateOf(Offset.Zero) }
    val latestSpec by rememberUpdatedState(spec)
    val latestStart by rememberUpdatedState(onDragStartRoot)
    val latestMove by rememberUpdatedState(onDragMoveRoot)
    val latestEnd by rememberUpdatedState(onDragEndRoot)
    val latestCancel by rememberUpdatedState(onDragCancel)
    this
        .onGloballyPositioned { coords -> chipRootPos = coords.positionInRoot() }
        .pointerInput(spec.id) {
            detectDragGestures(
                onDragStart = { localOffset ->
                    val rp = chipRootPos + localOffset
                    lastRootPos = rp
                    latestStart(latestSpec, rp)
                },
                onDrag = { change, _ ->
                    change.consume()
                    val rp = chipRootPos + change.position
                    lastRootPos = rp
                    latestMove(rp)
                },
                onDragEnd = {
                    latestEnd(latestSpec, lastRootPos)
                },
                onDragCancel = {
                    latestCancel()
                }
            )
        }
}

// =========================================================================
// `Shift+Space` SELECT TOOL FUZZY SEARCH MODAL
// =========================================================================

/**
 * Fuzzy-searchable `Shift+Space` tool launcher modal for inserting VFX nodes directly into the active flow.
 * 日本語: `Shift+Space` で起動し、ファジー検索からVFXノードを即座にフローへ挿入するツール選択モーダル。
 */
@Composable
internal fun FusionSelectToolModal(
    onDismiss: () -> Unit,
    onSelectTool: (FusionToolSpec) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selectedIdx by remember { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }

    val filteredTools = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            FusionFlowEngine.ALL_TOOLS
        } else {
            FusionFlowEngine.ALL_TOOLS
                .mapNotNull { tool ->
                    val lbl = tool.label.lowercase()
                    val code = tool.shortCode.lowercase()
                    val cat = tool.category.lowercase()
                    val kw = tool.keywords.lowercase()
                    val score = when {
                        code == q || lbl == q -> 1000
                        lbl.startsWith(q) -> 800 - lbl.length
                        code.startsWith(q) -> 750
                        lbl.contains(q) -> 600 - lbl.indexOf(q)
                        kw.contains(q) || cat.contains(q) -> 400
                        isFuzzySubsequence(q, lbl) -> 250
                        else -> -1
                    }
                    if (score >= 0) score to tool else null
                }
                .sortedByDescending { it.first }
                .map { it.second }
        }
    }

    LaunchedEffect(filteredTools.size) {
        selectedIdx = selectedIdx.coerceIn(0, (filteredTools.size - 1).coerceAtLeast(0))
    }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x88000000))
            .pointerInput(Unit) {
                detectTapGestures { onDismiss() }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .heightIn(max = 460.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                .pointerInput(Unit) { detectTapGestures { /* consume inside modal */ } }
                .onPreviewKeyEvent { kev ->
                    if (kev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (kev.key) {
                        Key.Escape -> {
                            onDismiss()
                            true
                        }
                        Key.DirectionDown -> {
                            if (filteredTools.isNotEmpty()) {
                                selectedIdx = (selectedIdx + 1).coerceAtMost(filteredTools.lastIndex)
                            }
                            true
                        }
                        Key.DirectionUp -> {
                            if (filteredTools.isNotEmpty()) {
                                selectedIdx = (selectedIdx - 1).coerceAtLeast(0)
                            }
                            true
                        }
                        Key.Enter, Key.NumPadEnter -> {
                            filteredTools.getOrNull(selectedIdx)?.let(onSelectTool)
                            true
                        }
                        else -> false
                    }
                }
        ) {
            ResolvePanelHeader(title = "Select Tool", subtitle = "${filteredTools.size} Tools (Shift+Space)") {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier.size(15.dp).clickable(onClick = onDismiss)
                )
            }
            Box(modifier = Modifier.padding(8.dp)) {
                ResolveTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        selectedIdx = 0
                    },
                    placeholder = "Type tool name or code (e.g. Text+, CC, DK, Mandelbrot, R3D)...",
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                )
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                itemsIndexed(filteredTools, key = { _, t -> t.id }) { idx, spec ->
                    val active = idx == selectedIdx
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.25f) else ResolveColors.ElevatedCardBg)
                            .border(
                                0.5.dp,
                                if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                RoundedCornerShape(4.dp)
                            )
                            .clickable { onSelectTool(spec) }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = spec.label,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = ResolveColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(ResolveColors.SubToolbarBg)
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(spec.category, fontSize = 9.sp, color = ResolveColors.TextSecondary)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "(${spec.shortCode})",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.FusionPipeYellowBg
                        )
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                ResolvePillButton(text = "Cancel", onClick = onDismiss, height = 22.dp)
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = "Add",
                    onClick = { filteredTools.getOrNull(selectedIdx)?.let(onSelectTool) },
                    isPrimaryAccent = true,
                    enabled = filteredTools.isNotEmpty(),
                    height = 22.dp
                )
            }
        }
    }
}

internal fun isFuzzySubsequence(needle: String, haystack: String): Boolean {
    if (needle.isEmpty()) return true
    var ni = 0
    for (ch in haystack) {
        if (ch == needle[ni]) {
            ni++
            if (ni == needle.length) return true
        }
    }
    return false
}

// =========================================================================
// TOP TOOLBAR & LEFT EFFECTS / MEDIA POOL COLUMN
// =========================================================================

/**
 * Top VFX workspace bar toggling Effects Library, Clips, Dual/Single Viewers, Nodes, Spline, Keyframes, Metadata, and Inspector panels.
 * 日本語: エフェクトライブラリ・クリップ帯・1/2画面ビューア・ノード・スプライン・キーフレーム・インスペクタの表示を切り替える上部バー。
 */
@Composable
internal fun FusionTopToolbar(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ResolveToolbarToggle(
            label = "Media Pool",
            icon = Icons.Default.Folder,
            active = state.fusionShowMediaPool,
            onClick = { controller.updateUi { it.copy(fusionShowMediaPool = !it.fusionShowMediaPool) } }
        )
        ResolveToolbarToggle(
            label = "Effects",
            icon = Icons.Default.Build,
            active = state.fusionShowEffects,
            onClick = { controller.updateUi { it.copy(fusionShowEffects = !it.fusionShowEffects) } }
        )
        ResolveToolbarToggle(
            label = "Clips",
            icon = Icons.Default.Movie,
            active = state.fusionShowClips,
            onClick = { controller.updateUi { it.copy(fusionShowClips = !it.fusionShowClips) } }
        )
        ResolveToolbarToggle(
            label = "Nodes",
            icon = Icons.Default.AccountTree,
            active = state.fusionShowNodes,
            onClick = { controller.updateUi { it.copy(fusionShowNodes = !it.fusionShowNodes) } }
        )

        Spacer(Modifier.weight(1f))
        Text(
            text = state.activeProject.name,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextPrimary
        )
        if (state.isEdited) {
            Spacer(Modifier.width(6.dp))
            Text("Edited", fontSize = 10.sp, color = ResolveColors.TextMuted)
        }
        Spacer(Modifier.weight(1f))

        ResolveToolbarToggle(
            label = "Spline",
            icon = Icons.Default.Timeline,
            active = state.fusionShowSpline,
            onClick = { controller.updateUi { it.copy(fusionShowSpline = !it.fusionShowSpline) } }
        )
        ResolveToolbarToggle(
            label = "Keyframes",
            icon = Icons.Default.Layers,
            active = state.fusionShowKeyframes,
            onClick = { controller.updateUi { it.copy(fusionShowKeyframes = !it.fusionShowKeyframes) } }
        )
        ResolveToolbarToggle(
            label = "Metadata",
            icon = Icons.Default.Info,
            active = state.fusionShowMetadata,
            onClick = { controller.updateUi { it.copy(fusionShowMetadata = !it.fusionShowMetadata) } }
        )
        ResolveToolbarToggle(
            label = "Inspector",
            icon = Icons.Default.Tune,
            active = state.fusionShowInspector,
            onClick = { controller.updateUi { it.copy(fusionShowInspector = !it.fusionShowInspector) } }
        )
    }
}

