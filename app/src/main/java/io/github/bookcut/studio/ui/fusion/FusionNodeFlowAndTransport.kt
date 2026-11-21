/**
 * VFX Timeline Frame Ruler, Playback Transport, Quick Tool Shelf & DAG Node Flow Canvas (`ui.fusion`).
 *
 * Implements `FusionFrameRuler` (with animated keyframe ticks and playhead scrubbing), `FusionTransportBar`,
 * the 6-group `FusionQuickNodeShelf` with drag-onto-wire auto-splice support, and `FusionNodeFlowEditor` —
 * an interactive pan/zoom node graph `Canvas` with orthogonal/curved pipe routing, color-coded input/output
 * ports (Background yellow, Foreground green, EffectMask blue, Output white), marquee selection, snap-to-grid,
 * `[1]`/`[2]` viewer dots, and right-click graph context menus.
 *
 * 日本語 (Japanese):
 * BookCut Studio VFXフレームルーラー・トランスポート・クイックツールシェルフ・ノードフローDAGエディタ (`ui.fusion`)。
 * キーフレーム目盛付き `FusionFrameRuler`、再生制御 `FusionTransportBar`、ワイヤー上へのドラッグ挿入に対応する
 * 6グループ構成 `FusionQuickNodeShelf`、およびパン／ズーム・色分け入出力ポート結線・複数ノード矩形選択・グリッドスナップ・
 * `[1]`/`[2]` ビューアインジケータを備えるノードフロー `FusionNodeFlowEditor` を実装します。
 */
package io.github.bookcut.studio.ui.fusion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.fusion.FusionToolSpec
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// =========================================================================
// FRAME RULER, TRANSPORT BAR & 6-GROUP QUICK TOOL BAR
// =========================================================================

/**
 * Scrubbable composition frame ruler displaying local frame ticks, in/out bounds, and selected-node keyframe markers.
 * 日本語: ローカルフレーム目盛・レンダー範囲・選択ノードのキーフレーム位置を表示しスクラブ移動できるフレームルーラー。
 */
@Composable
internal fun FusionFrameRuler(
    currentFrame: Long,
    durationFrames: Long,
    selectedNode: FusionNode?,
    onSeekLocalFrame: (Long) -> Unit
) {
    val latestDuration by rememberUpdatedState(durationFrames)
    val latestOnSeek by rememberUpdatedState(onSeekLocalFrame)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp)
            .background(ResolveColors.SubToolbarBg)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    fun seekAt(xPx: Float) {
                        if (size.width > 0 && xPx.isFinite()) {
                            val maxF = (latestDuration - 1L).coerceAtLeast(0L)
                            val f = ((xPx / size.width) * maxF.toFloat()).roundToInt().toLong().coerceIn(0L, maxF)
                            latestOnSeek(f)
                        }
                    }
                    seekAt(down.position.x)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        seekAt(ch.position.x)
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val maxF = (durationFrames - 1L).coerceAtLeast(1L).toFloat()
            drawLine(
                color = ResolveColors.MeterSafeGreen.copy(alpha = 0.55f),
                start = Offset(8f, size.height - 2f),
                end = Offset(size.width * 0.72f, size.height - 2f),
                strokeWidth = 2f
            )
            drawLine(ResolveColors.FairlightFxAmber, Offset(2f, 2f), Offset(2f, size.height - 2f), 2f)
            drawLine(ResolveColors.FairlightFxAmber, Offset(size.width - 2f, 2f), Offset(size.width - 2f, size.height - 2f), 2f)

            val tickStep = (durationFrames / 24L).coerceAtLeast(2L)
            var f = 0L
            while (f < durationFrames) {
                val x = (f.toFloat() / maxF) * (size.width - 12f) + 6f
                val major = (f % (tickStep * 2L) == 0L)
                drawLine(
                    color = ResolveColors.TextMuted.copy(alpha = if (major) 0.7f else 0.35f),
                    start = Offset(x, if (major) 6f else 12f),
                    end = Offset(x, size.height - 4f),
                    strokeWidth = 1f
                )
                f += tickStep
            }

            // Keyframe tick markers for selected node
            selectedNode?.keyframes?.values?.flatten()?.distinctBy { it.frameOffset }?.forEach { kf ->
                val kx = (kf.frameOffset.coerceIn(0L, durationFrames - 1L).toFloat() / maxF) * (size.width - 12f) + 6f
                drawLine(ResolveColors.FusionPortGreenFg, Offset(kx, 2f), Offset(kx, size.height - 2f), 2f)
            }

            val px = (currentFrame.toFloat() / maxF) * (size.width - 12f) + 6f
            drawLine(
                color = ResolveColors.CoralRed,
                start = Offset(px, 0f),
                end = Offset(px, size.height),
                strokeWidth = 2.5f
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val quarter = durationFrames / 4
            listOf(0L, quarter, quarter * 2, quarter * 3, durationFrames - 1L).forEach { f ->
                Text(
                    text = f.toString(),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted
                )
            }
        }
    }
}

/**
 * VFX composition playback transport bar with step/loop controls and live frame counter badges.
 * 日本語: コマ送り・再生／停止・ループ切替および現在フレーム番号バッジを備えるVFXトランスポートバー。
 */
@Composable
internal fun FusionTransportBar(
    localFrame: Long,
    durationFrames: Long,
    fps: Double,
    isPlaying: Boolean,
    loopPlayback: Boolean,
    onSeekStart: () -> Unit,
    onStepBack: () -> Unit,
    onStop: () -> Unit,
    onPlayPause: () -> Unit,
    onStepForward: () -> Unit,
    onSeekEnd: () -> Unit,
    onToggleLoop: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .background(ResolveColors.PanelHeaderBg)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FrameNumberBadge("0.0")
        Spacer(Modifier.width(4.dp))
        FrameNumberBadge("${durationFrames - 1}.0")
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Default.VolumeUp,
            contentDescription = "Audio",
            tint = ResolveColors.TextSecondary,
            modifier = Modifier.size(14.dp)
        )

        Spacer(Modifier.weight(1f))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.SkipPrevious, "Start", tint = ResolveColors.TextSecondary, modifier = Modifier.size(16.dp).clickable(onClick = onSeekStart))
            Icon(Icons.Default.ChevronLeft, "Step Back", tint = ResolveColors.TextSecondary, modifier = Modifier.size(16.dp).clickable(onClick = onStepBack))
            Icon(Icons.Default.Stop, "Stop", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp).clickable(onClick = onStop))
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = "Play/Pause",
                tint = if (isPlaying) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                modifier = Modifier.size(18.dp).clickable(onClick = onPlayPause)
            )
            Icon(Icons.Default.ChevronRight, "Step Forward", tint = ResolveColors.TextSecondary, modifier = Modifier.size(16.dp).clickable(onClick = onStepForward))
            Icon(Icons.Default.SkipNext, "End", tint = ResolveColors.TextSecondary, modifier = Modifier.size(16.dp).clickable(onClick = onSeekEnd))
            Icon(
                imageVector = Icons.Default.Loop,
                contentDescription = "Loop",
                tint = if (loopPlayback) ResolveColors.CoralRed else ResolveColors.TextMuted,
                modifier = Modifier.size(15.dp).clickable(onClick = onToggleLoop)
            )
        }

        Spacer(Modifier.weight(1f))

        Text(
            text = "${"%.1f".format(fps)} fps",
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = ResolveColors.TextMuted
        )
        Spacer(Modifier.width(8.dp))
        FrameNumberBadge("$localFrame.0", highlight = true)
    }
}

@Composable
internal fun FrameNumberBadge(text: String, highlight: Boolean = false) {
    Box(
        modifier = Modifier
            .height(20.dp)
            .widthIn(min = 44.dp)
            .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
            .border(0.5.dp, if (highlight) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextPrimary)
    }
}

/**
 * 6-group quick tool shelf supporting one-click insertion and drag-and-drop splicing onto node flow pipes.
 * 日本語: ワンクリック追加およびノードワイヤー上へのドラッグ割り込み挿入に対応した6グループ構成のクイックツールバー。
 */
@Composable
internal fun FusionQuickNodeShelf(
    onInsertToolSpec: (FusionToolSpec) -> Unit,
    onOpenSelectToolModal: () -> Unit,
    onToolDragStart: (FusionToolSpec, Offset) -> Unit = { _, _ -> },
    onToolDragMove: (Offset) -> Unit = {},
    onToolDragEnd: (FusionToolSpec, Offset) -> Unit = { _, _ -> },
    onToolDragCancel: () -> Unit = {}
) {
    val specsById = remember { FusionFlowEngine.ALL_TOOLS.associateBy { it.id } }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.SubToolbarBg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        QUICK_TOOLBAR_GROUPS.forEachIndexed { grpIdx, (grpName, ids) ->
            if (grpIdx > 0) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .width(1.dp)
                        .height(16.dp)
                        .background(ResolveColors.SubtleBorder)
                )
            }
            ids.mapNotNull { specsById[it] }.forEach { spec ->
                val accent = when (grpName) {
                    "Composite/Transform" -> if (spec.nodeType == FusionNodeType.MERGE) ResolveColors.FusionPortGreenFg else ResolveColors.TextSecondary
                    "Masks/Keyers" -> ResolveColors.FusionPortBlueMask
                    "Particles/3D" -> ResolveColors.FairlightFxAmber
                    else -> ResolveColors.TextSecondary
                }
                ResolvePlainTooltip(tooltip = "$grpName: ${spec.label} (${spec.shortCode})") {
                    Box(
                        modifier = Modifier
                            .height(22.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.ElevatedCardBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                            .clickable { onInsertToolSpec(spec) }
                            .fusionDraggableToolChip(
                                spec = spec,
                                onDragStartRoot = onToolDragStart,
                                onDragMoveRoot = onToolDragMove,
                                onDragEndRoot = onToolDragEnd,
                                onDragCancel = onToolDragCancel
                            )
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = spec.shortCode,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = accent
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .width(1.dp)
                .height(16.dp)
                .background(ResolveColors.SubtleBorder)
        )
        Box(
            modifier = Modifier
                .height(22.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ResolveColors.CoralRedDim)
                .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                .clickable(onClick = onOpenSelectToolModal)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("+ Select Tool (⇧Space)", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
        }
    }
}

// =========================================================================
// VFX NODE FLOW EDITOR (PORT-TO-PORT WIRING, PIPE DISCONNECT, SPLICE, NO STALE LAMBDAS!)
// =========================================================================

private var clipboardFusionPipes: List<FusionPipe> = emptyList()

/**
 * Interactive DAG node graph `Canvas` supporting pan/zoom, color-coded Background/Foreground/Mask port wiring, marquee selection, and `[1]`/`[2]` viewer routing.
 * 日本語: パン／ズーム、色分けされたBackground／Foreground／EffectMaskポート結線、矩形選択、`[1]`/`[2]` ビューア割当を備えるVFXノードフローエディタ。
 */
@Composable
internal fun FusionNodeFlowEditor(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    composition: FusionComposition,
    clipLabel: String,
    mediaPool: List<MediaPoolItem> = emptyList(),
    onMutateComposition: (String?, (FusionComposition) -> FusionComposition) -> Unit,
    onAssignViewerSlot: (Int, String) -> Unit,
    onOpenAddToolPopup: () -> Unit,
    onRequestRenameNode: (FusionNode) -> Unit = {},
    onRegisterExternalToolDrop: (((FusionToolSpec, Offset) -> Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var flowBoundsInRoot by remember { mutableStateOf(Rect.Zero) }

    var draggingNodeId by remember { mutableStateOf<String?>(null) }
    var dragDeltaDp by remember { mutableStateOf(Offset.Zero) }

    // Interactive port-to-port wire drag state
    var wireDragFromNodeId by remember { mutableStateOf<String?>(null) }
    var wireDragPosPx by remember { mutableStateOf(Offset.Zero) }

    var contextMenuExpanded by remember { mutableStateOf(false) }
    var contextNodeId by remember { mutableStateOf<String?>(null) }
    var menuCursorOffset by remember { mutableStateOf(Offset.Zero) }
    var lastNodeRightClickNano by remember { mutableLongStateOf(0L) }
    var multiSelectedNodeIds by remember(composition.nodes.size) { mutableStateOf<Set<String>>(emptySet()) }

    val nodeW = 116f
    val nodeH = 26f
    val safeZoom = zoom.takeIf { it.isFinite() }?.coerceIn(0.25f, 3.0f) ?: 1f
    val safePanOffset = Offset(
        x = panOffset.x.takeIf { it.isFinite() } ?: 0f,
        y = panOffset.y.takeIf { it.isFinite() } ?: 0f
    )

    // Updated-state references for `pointerInput(Unit)` so switching clips NEVER captures a stale clip lambda!
    val latestComposition by rememberUpdatedState(composition)
    val latestMutate by rememberUpdatedState(onMutateComposition)
    val latestAssignViewer by rememberUpdatedState(onAssignViewerSlot)
    val latestZoom by rememberUpdatedState(safeZoom)
    val latestPan by rememberUpdatedState(safePanOffset)
    val latestMultiSelectedIds by rememberUpdatedState(multiSelectedNodeIds)
    val isGroupDragging = draggingNodeId != null && draggingNodeId in multiSelectedNodeIds && multiSelectedNodeIds.size > 1

    SideEffect {
        onRegisterExternalToolDrop?.invoke { spec, rootPosPx ->
            val bounds = flowBoundsInRoot
            if (bounds.width <= 1f || bounds.height <= 1f || !bounds.contains(rootPosPx)) {
                false
            } else {
                val localPx = rootPosPx - bounds.topLeft
                val z = latestZoom
                val pan = latestPan
                val gridX = with(density) { ((localPx.x - pan.x) / z).toDp().value - nodeW * 0.5f }.coerceAtLeast(16f)
                val gridY = with(density) { ((localPx.y - pan.y) / z).toDp().value - nodeH * 0.5f }.coerceAtLeast(16f)
                val compSnap = latestComposition
                val nodesMap = compSnap.nodes.associateBy { it.id }
                val centerDp = Offset(gridX + nodeW * 0.5f, gridY + nodeH * 0.5f)
                val splicePipe = if (spec.nodeType != FusionNodeType.MEDIA_IN && spec.nodeType != FusionNodeType.MEDIA_OUT) {
                    compSnap.pipes.firstOrNull { pipe ->
                        val fn = nodesMap[pipe.fromNodeId] ?: return@firstOrNull false
                        val tn = nodesMap[pipe.toNodeId] ?: return@firstOrNull false
                        val p0 = Offset(fn.gridX + nodeW, fn.gridY + nodeH * 0.5f)
                        val p1 = Offset(tn.gridX, tn.gridY + nodeH * 0.5f)
                        pointToSegmentDist(centerDp, p0, p1) <= 22f
                    }
                } else null
                latestMutate(
                    if (splicePipe != null) "Dropped & spliced ${spec.label} onto pipe" else "Added ${spec.label} to Flow"
                ) { comp ->
                    val (withNode, newId) = FusionFlowEngine.addUnconnectedToolSpec(comp, spec, gridX, gridY)
                    if (splicePipe != null) {
                        FusionFlowEngine.spliceNodeOntoPipe(withNode, newId, splicePipe.id)
                    } else {
                        withNode
                    }
                }
                true
            }
        }
    }

    fun nodeAvailableInputRoles(node: FusionNode): List<FusionPortRole> {
        val roles = ArrayList<FusionPortRole>(5)
        val is3DOrParticle = node.type in setOf(
            FusionNodeType.SHAPE_3D, FusionNodeType.MERGE_3D, FusionNodeType.CAMERA_3D,
            FusionNodeType.POINT_LIGHT_3D, FusionNodeType.RENDERER_3D,
            FusionNodeType.P_EMITTER, FusionNodeType.P_DIRECTIONAL_FORCE,
            FusionNodeType.P_TURBULENCE, FusionNodeType.P_RENDER
        )
        if (is3DOrParticle && node.type != FusionNodeType.P_EMITTER) {
            roles.add(FusionPortRole.MAGENTA_PARTICLE_3D)
        }
        val isPureGenerator = node.type in setOf(
            FusionNodeType.MEDIA_IN,
            FusionNodeType.BACKGROUND,
            FusionNodeType.FAST_NOISE,
            FusionNodeType.P_EMITTER
        )
        if (!isPureGenerator) {
            roles.add(FusionPortRole.YELLOW_PRIMARY_BG)
        }
        if (node.type in setOf(
                FusionNodeType.MERGE, FusionNodeType.DISSOLVE, FusionNodeType.CHANNEL_BOOLEANS,
                FusionNodeType.DISPLACE, FusionNodeType.MATTE_CONTROL,
                FusionNodeType.TRACKER, FusionNodeType.PLANAR_TRACKER, FusionNodeType.P_RENDER
            )
        ) {
            roles.add(FusionPortRole.GREEN_SECONDARY_FG)
        }
        // Blue Effect Mask supported on ALL processing/generator nodes AND MediaIn!
        if (node.type != FusionNodeType.MEDIA_OUT) {
            roles.add(FusionPortRole.BLUE_EFFECT_MASK)
        }
        if (node.type in setOf(
                FusionNodeType.TRACKER, FusionNodeType.PLANAR_TRACKER,
                FusionNodeType.RECTANGLE_MASK, FusionNodeType.ELLIPSE_MASK,
                FusionNodeType.POLYGON_MASK, FusionNodeType.BSPLINE_MASK, FusionNodeType.BITMAP_MASK,
                FusionNodeType.DELTA_KEYER, FusionNodeType.CHROMA_KEYER, FusionNodeType.LUMA_KEYER,
                FusionNodeType.ULTRA_KEYER, FusionNodeType.MATTE_CONTROL
            )
        ) {
            roles.add(FusionPortRole.PINK_GARBAGE_MASK)
        }
        if (node.type in setOf(FusionNodeType.GLOW, FusionNodeType.SOFT_GLOW, FusionNodeType.FAST_NOISE, FusionNodeType.DISPLACE)) {
            roles.add(FusionPortRole.WHITE_PRE_MASK)
        }
        return roles
    }

    fun portOffsetForRole(pos: Offset, sz: Size, role: FusionPortRole): Offset = when (role) {
        FusionPortRole.YELLOW_PRIMARY_BG -> Offset(pos.x, pos.y + sz.height * 0.5f)
        FusionPortRole.GREEN_SECONDARY_FG -> Offset(pos.x + sz.width * 0.5f, pos.y)
        FusionPortRole.BLUE_EFFECT_MASK -> Offset(pos.x + sz.width * 0.78f, pos.y)
        FusionPortRole.PINK_GARBAGE_MASK -> Offset(pos.x + sz.width * 0.24f, pos.y)
        FusionPortRole.WHITE_PRE_MASK -> Offset(pos.x + sz.width * 0.5f, pos.y + sz.height)
        FusionPortRole.MAGENTA_PARTICLE_3D -> Offset(pos.x, pos.y + sz.height * 0.28f)
        FusionPortRole.GRAY_NOISE_MAP -> Offset(pos.x + sz.width * 0.12f, pos.y)
        FusionPortRole.OUTPUT_SQUARE -> Offset(pos.x + sz.width, pos.y + sz.height * 0.5f)
    }

    Column(modifier = modifier.background(ResolveColors.ViewerSurround)) {
        ResolvePanelHeader(
            title = "Nodes",
            subtitle = if (wireDragFromNodeId != null) "Release on target port/node to wire..." else "Drag squares to wire • Click pipe to disconnect"
        ) {
            Text(
                text = "+ Tool",
                fontSize = 10.sp,
                color = ResolveColors.CoralRed,
                modifier = Modifier.clickable(onClick = onOpenAddToolPopup).padding(horizontal = 6.dp)
            )
            val zoomPct = (safeZoom * 100f).let { if (it.isFinite()) it.roundToInt() else 100 }
            Text(
                text = "${zoomPct}%",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextMuted,
                modifier = Modifier.clickable {
                    zoom = 1f
                    panOffset = Offset.Zero
                }
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(ResolveColors.ViewerSurround)
                .onGloballyPositioned { coords ->
                    flowBoundsInRoot = Rect(
                        coords.positionInRoot(),
                        Size(coords.size.width.toFloat(), coords.size.height.toFloat())
                    )
                }
                .resolveViewportGestures(
                    onCursorAnchoredZoom = { factor, _ ->
                        if (factor.isFinite() && factor > 0f) {
                            zoom = (safeZoom * factor).coerceIn(0.25f, 3.0f)
                        }
                    },
                    onPanPx = { dx, dy ->
                        if (dx.isFinite() && dy.isFinite()) {
                            panOffset = Offset(safePanOffset.x - dx, safePanOffset.y - dy)
                        }
                    }
                )
                .desktopContextMenu { canvasOffsetPx ->
                    if (System.nanoTime() - lastNodeRightClickNano < 80_000_000L) return@desktopContextMenu
                    contextNodeId = null
                    menuCursorOffset = canvasOffsetPx
                    contextMenuExpanded = true
                }
                // Unified Canvas Pointer Handler (`pointerInput(Unit)`):
                // 1) Drag from Output Square -> Port-to-Port Wire Dragging!
                // 2) Click on Pipe -> Disconnect Pipe!
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                        if (down.isConsumed) return@awaitEachGesture

                        val z = latestZoom
                        val pan = latestPan
                        val comp = latestComposition
                        val nwPx = (nodeW.dp.toPx() * z).coerceAtLeast(8f)
                        val nhPx = (nodeH.dp.toPx() * z).coerceAtLeast(8f)

                        fun rectOf(n: FusionNode): Pair<Offset, Size> {
                            val x = n.gridX.dp.toPx() * z + pan.x
                            val y = n.gridY.dp.toPx() * z + pan.y
                            return Offset(x, y) to Size(nwPx, nhPx)
                        }

                        // Check if pressing near any node's Output Square
                        val outHitRadius = 11.dp.toPx()
                        val hitOutNode = comp.nodes.firstOrNull { n ->
                            if (n.type == FusionNodeType.MEDIA_OUT) false
                            else {
                                val (p, s) = rectOf(n)
                                val outCenter = Offset(p.x + s.width + 3.dp.toPx() * z, p.y + s.height * 0.5f)
                                (outCenter - down.position).getDistance() <= outHitRadius
                            }
                        }

                        if (hitOutNode != null) {
                            down.consume()
                            wireDragFromNodeId = hitOutNode.id
                            wireDragPosPx = down.position
                            var lastPos = down.position
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                if (!ch.pressed) break
                                ch.consume()
                                lastPos = ch.position
                                wireDragPosPx = lastPos
                            }
                            val fromId = wireDragFromNodeId
                            wireDragFromNodeId = null
                            if (fromId != null) {
                                val endComp = latestComposition
                                val portHitDist = 16.dp.toPx()
                                var bestNode: FusionNode? = null
                                var bestRole: FusionPortRole? = null
                                var bestDist = portHitDist

                                for (cand in endComp.nodes) {
                                    if (cand.id == fromId) continue
                                    val (cp, cs) = rectOf(cand)
                                    for (role in nodeAvailableInputRoles(cand)) {
                                        val pOff = portOffsetForRole(cp, cs, role)
                                        val d = (pOff - lastPos).getDistance()
                                        if (d < bestDist) {
                                            bestDist = d
                                            bestNode = cand
                                            bestRole = role
                                        }
                                    }
                                    // Fallback: dropped inside node body -> smart default input port
                                    if (bestNode == null &&
                                        lastPos.x in cp.x..(cp.x + cs.width) &&
                                        lastPos.y in cp.y..(cp.y + cs.height)
                                    ) {
                                        val srcType = endComp.nodes.firstOrNull { it.id == fromId }?.type
                                        val autoRole = when {
                                            srcType in setOf(
                                                FusionNodeType.RECTANGLE_MASK, FusionNodeType.ELLIPSE_MASK,
                                                FusionNodeType.POLYGON_MASK, FusionNodeType.BSPLINE_MASK,
                                                FusionNodeType.BITMAP_MASK
                                            ) -> FusionPortRole.BLUE_EFFECT_MASK
                                            cand.type in setOf(FusionNodeType.MERGE_3D, FusionNodeType.RENDERER_3D, FusionNodeType.P_DIRECTIONAL_FORCE, FusionNodeType.P_TURBULENCE, FusionNodeType.P_RENDER) &&
                                                srcType in setOf(FusionNodeType.SHAPE_3D, FusionNodeType.IMAGE_PLANE_3D, FusionNodeType.MERGE_3D, FusionNodeType.CAMERA_3D, FusionNodeType.POINT_LIGHT_3D, FusionNodeType.P_EMITTER, FusionNodeType.P_DIRECTIONAL_FORCE, FusionNodeType.P_TURBULENCE) ->
                                                FusionPortRole.MAGENTA_PARTICLE_3D
                                            cand.type == FusionNodeType.SHAPE_3D &&
                                                srcType !in setOf(
                                                    FusionNodeType.SHAPE_3D,
                                                    FusionNodeType.IMAGE_PLANE_3D,
                                                    FusionNodeType.MERGE_3D,
                                                    FusionNodeType.CAMERA_3D,
                                                    FusionNodeType.POINT_LIGHT_3D
                                                ) -> FusionPortRole.YELLOW_PRIMARY_BG
                                            cand.type == FusionNodeType.MERGE &&
                                                endComp.pipes.any { it.toNodeId == cand.id && it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG } ->
                                                FusionPortRole.GREEN_SECONDARY_FG
                                            else -> nodeAvailableInputRoles(cand).firstOrNull()
                                        }
                                        if (autoRole != null) {
                                            bestNode = cand
                                            bestRole = autoRole
                                        }
                                    }
                                }

                                if (bestNode != null && bestRole != null) {
                                    val targetId = bestNode.id
                                    val role = bestRole
                                    latestMutate("Connected ${bestNode.name} (${role.name.lowercase()})") { c ->
                                        FusionFlowEngine.connectPorts(c, fromId, targetId, role)
                                    }
                                }
                            }
                            return@awaitEachGesture
                        }

                        // Check if clicking on an existing pipe to disconnect!
                        val nodesById = comp.nodes.associateBy { it.id }
                        val pipeHitRadius = 8.dp.toPx()
                        val hitPipe = comp.pipes.firstOrNull { pipe ->
                            val fn = nodesById[pipe.fromNodeId] ?: return@firstOrNull false
                            val tn = nodesById[pipe.toNodeId] ?: return@firstOrNull false
                            val (fp, fs) = rectOf(fn)
                            val (tp, ts) = rectOf(tn)
                            val p0 = Offset(fp.x + fs.width + 4.dp.toPx(), fp.y + fs.height * 0.5f)
                            val p1 = portOffsetForRole(tp, ts, pipe.toPortRole)
                            pointToSegmentDist(down.position, p0, p1) <= pipeHitRadius
                        }
                        if (hitPipe != null) {
                            // Wait for release without large drag so viewport pan doesn't accidentally disconnect
                            val startPos = down.position
                            var movedFar = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if ((ch.position - startPos).getDistance() > 8.dp.toPx()) movedFar = true
                                if (!ch.pressed) {
                                    if (!movedFar) {
                                        ch.consume()
                                        val pid = hitPipe.id
                                        latestMutate("Disconnected pipe") { c ->
                                            FusionFlowEngine.disconnectPipe(c, pid)
                                        }
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
        ) {
            // 1. Grid + Pipes + Port Triangles + Live Rubber-band Wire Canvas
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (state.fusionShowGrid) {
                    val gridPx = (36f * safeZoom).coerceAtLeast(6f)
                    val startX = ((safePanOffset.x % gridPx) + gridPx) % gridPx
                    val startY = ((safePanOffset.y % gridPx) + gridPx) % gridPx
                    var gx = startX
                    var xSteps = 0
                    while (gx < size.width && xSteps < 2000) {
                        drawLine(Color(0xFF232327), Offset(gx, 0f), Offset(gx, size.height), 1f)
                        gx += gridPx
                        xSteps++
                    }
                    var gy = startY
                    var ySteps = 0
                    while (gy < size.height && ySteps < 2000) {
                        drawLine(Color(0xFF232327), Offset(0f, gy), Offset(size.width, gy), 1f)
                        gy += gridPx
                        ySteps++
                    }
                }

                fun nodeRectPx(node: FusionNode): Pair<Offset, Size> {
                    val isMoving = draggingNodeId == node.id || (isGroupDragging && node.id in multiSelectedNodeIds)
                    val dx = if (isMoving) dragDeltaDp.x else 0f
                    val dy = if (isMoving) dragDeltaDp.y else 0f
                    val x = (node.gridX + dx).dp.toPx() * safeZoom + safePanOffset.x
                    val y = (node.gridY + dy).dp.toPx() * safeZoom + safePanOffset.y
                    return Offset(x, y) to Size(
                        (nodeW.dp.toPx() * safeZoom).coerceAtLeast(8f),
                        (nodeH.dp.toPx() * safeZoom).coerceAtLeast(8f)
                    )
                }

                val nodesById = composition.nodes.associateBy { it.id }

                // Draw pipes
                composition.pipes.forEach { pipe ->
                    val fromNode = nodesById[pipe.fromNodeId] ?: return@forEach
                    val toNode = nodesById[pipe.toNodeId] ?: return@forEach
                    val (fromPos, fromSz) = nodeRectPx(fromNode)
                    val (toPos, toSz) = nodeRectPx(toNode)

                    val pStart = Offset(fromPos.x + fromSz.width + 4.dp.toPx(), fromPos.y + fromSz.height * 0.5f)
                    val pEnd = portOffsetForRole(toPos, toSz, pipe.toPortRole)
                    val pipeColor = portRoleColor(pipe.toPortRole)
                    drawLine(
                        color = pipeColor,
                        start = pStart,
                        end = pEnd,
                        strokeWidth = (2.2f * safeZoom).coerceAtLeast(1f),
                        cap = StrokeCap.Round
                    )
                    val angle = atan2(pEnd.y - pStart.y, pEnd.x - pStart.x)
                    val arrowLen = 7.dp.toPx() * safeZoom
                    val a1 = Offset(pEnd.x - arrowLen * cos(angle - 0.45f), pEnd.y - arrowLen * sin(angle - 0.45f))
                    val a2 = Offset(pEnd.x - arrowLen * cos(angle + 0.45f), pEnd.y - arrowLen * sin(angle + 0.45f))
                    val arrowPath = Path().apply {
                        moveTo(pEnd.x, pEnd.y); lineTo(a1.x, a1.y); lineTo(a2.x, a2.y); close()
                    }
                    drawPath(arrowPath, pipeColor)
                }

                // Active rubber-band wire while dragging from an Output Square
                val activeWireSrc = wireDragFromNodeId?.let { nodesById[it] }
                if (activeWireSrc != null) {
                    val (fp, fs) = nodeRectPx(activeWireSrc)
                    val p0 = Offset(fp.x + fs.width + 4.dp.toPx(), fp.y + fs.height * 0.5f)
                    drawLine(
                        color = ResolveColors.CoralRed,
                        start = p0,
                        end = wireDragPosPx,
                        strokeWidth = 2.4f,
                        cap = StrokeCap.Round
                    )
                    drawCircle(ResolveColors.CoralRed, 5.dp.toPx(), wireDragPosPx)
                }

                val triSize = 4.8.dp.toPx() * safeZoom
                val sqSize = 6.5.dp.toPx() * safeZoom

                fun drawTriRight(tip: Offset, color: Color) {
                    val p = Path().apply {
                        moveTo(tip.x + 2f, tip.y)
                        lineTo(tip.x - triSize * 1.4f, tip.y - triSize)
                        lineTo(tip.x - triSize * 1.4f, tip.y + triSize)
                        close()
                    }
                    drawPath(p, color)
                }
                fun drawTriDown(tip: Offset, color: Color) {
                    val p = Path().apply {
                        moveTo(tip.x, tip.y + 2f)
                        lineTo(tip.x - triSize, tip.y - triSize * 1.4f)
                        lineTo(tip.x + triSize, tip.y - triSize * 1.4f)
                        close()
                    }
                    drawPath(p, color)
                }
                fun drawTriUp(tip: Offset, color: Color) {
                    val p = Path().apply {
                        moveTo(tip.x, tip.y - 2f)
                        lineTo(tip.x - triSize, tip.y + triSize * 1.4f)
                        lineTo(tip.x + triSize, tip.y + triSize * 1.4f)
                        close()
                    }
                    drawPath(p, color)
                }

                composition.nodes.forEach { node ->
                    val (pos, sz) = nodeRectPx(node)
                    for (role in nodeAvailableInputRoles(node)) {
                        val pt = portOffsetForRole(pos, sz, role)
                        val col = portRoleColor(role)
                        when (role) {
                            FusionPortRole.YELLOW_PRIMARY_BG,
                            FusionPortRole.MAGENTA_PARTICLE_3D -> drawTriRight(pt, col)
                            FusionPortRole.WHITE_PRE_MASK -> drawTriUp(pt, col)
                            else -> drawTriDown(pt, col)
                        }
                        if (wireDragFromNodeId != null && wireDragFromNodeId != node.id &&
                            (wireDragPosPx - pt).getDistance() <= 16.dp.toPx()
                        ) {
                            drawCircle(Color.White, 7.dp.toPx(), pt, style = Stroke(width = 1.8f))
                        }
                    }

                    val hasOutgoing = composition.pipes.any { it.fromNodeId == node.id }
                    val sqColor = when {
                        wireDragFromNodeId == node.id -> ResolveColors.CoralRed
                        hasOutgoing || node.type == FusionNodeType.MEDIA_OUT -> ResolveColors.FusionOutputSquare
                        else -> ResolveColors.CoralRed.copy(alpha = 0.85f)
                    }
                    drawRect(
                        color = sqColor,
                        topLeft = Offset(pos.x + sz.width, pos.y + sz.height * 0.5f - sqSize * 0.5f),
                        size = Size(sqSize, sqSize)
                    )
                }
            }

            // 2. Interactive Node Tiles + Viewer 1 & Viewer 2 Dots (`key(node.id)` + `pointerInput(Unit)` + `rememberUpdatedState`!)
            composition.nodes.forEach { node ->
                key(node.id) {
                    val latestNode by rememberUpdatedState(node)
                    val isMoving = draggingNodeId == node.id || (isGroupDragging && node.id in multiSelectedNodeIds)
                    val dx = if (isMoving) dragDeltaDp.x else 0f
                    val dy = if (isMoving) dragDeltaDp.y else 0f
                    val rawOffsetX = with(density) { (node.gridX + dx).dp.toPx() * safeZoom + safePanOffset.x }
                    val rawOffsetY = with(density) { (node.gridY + dy).dp.toPx() * safeZoom + safePanOffset.y }
                    val offsetX = if (rawOffsetX.isFinite()) rawOffsetX.roundToInt() else 0
                    val offsetY = if (rawOffsetY.isFinite()) rawOffsetY.roundToInt() else 0
                    val isSelected = node.id == composition.selectedNodeId || node.id in multiSelectedNodeIds
                    val isV1 = composition.viewer1NodeId == node.id
                    val isV2 = composition.viewer2NodeId == node.id

                    Column(
                        modifier = Modifier
                            .offset { IntOffset(offsetX, offsetY) }
                            .width((nodeW * safeZoom).coerceAtLeast(28f).dp)
                    ) {
                        val tileBg = when {
                            !node.enabled -> Color(0xFF2B2C31)
                            isSelected || node.type == FusionNodeType.MEDIA_IN -> ResolveColors.FusionActiveNode.copy(alpha = 0.36f)
                            else -> ResolveColors.FusionIdleNode
                        }
                        val borderCol = when {
                            isSelected -> ResolveColors.CoralRed
                            node.type == FusionNodeType.MEDIA_OUT -> ResolveColors.FusionActiveNode
                            else -> ResolveColors.SubtleBorder
                        }
                        val baseLabel = if (node.type == FusionNodeType.MEDIA_IN) {
                            val linkedName = node.mediaPoolItemId?.let { mid ->
                                mediaPool.firstOrNull { it.id == mid }?.name
                            }
                            when {
                                node.id != "mediain1" && linkedName != null -> "${node.name}: $linkedName"
                                node.id != "mediain1" -> node.name
                                linkedName != null -> linkedName
                                else -> clipLabel
                            }
                        } else {
                            node.name
                        }
                        val displayLabel = if (node.isLocked) "🔒 $baseLabel" else baseLabel

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((nodeH * safeZoom).coerceAtLeast(14f).dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(tileBg)
                                .border(if (isSelected) 1.5.dp else 1.dp, borderCol, RoundedCornerShape(3.dp))
                                .clickable {
                                    multiSelectedNodeIds = emptySet()
                                    latestMutate(null) { it.copy(selectedNodeId = latestNode.id) }
                                }
                                .desktopContextMenu { tileLocalOffsetPx ->
                                    lastNodeRightClickNano = System.nanoTime()
                                    val cur = latestNode
                                    if (cur.id !in multiSelectedNodeIds) {
                                        multiSelectedNodeIds = emptySet()
                                    }
                                    latestMutate(null) { it.copy(selectedNodeId = cur.id) }
                                    contextNodeId = cur.id
                                    menuCursorOffset = Offset(offsetX + tileLocalOffsetPx.x, offsetY + tileLocalOffsetPx.y)
                                    contextMenuExpanded = true
                                }
                                // CRITICAL FIX: `pointerInput(Unit)` + `rememberUpdatedState` so switching clips NEVER captures Clip 1's lambda!
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = {
                                            draggingNodeId = latestNode.id
                                            dragDeltaDp = Offset.Zero
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            val z = latestZoom
                                            if (dragAmount.x.isFinite() && dragAmount.y.isFinite()) {
                                                val addX = with(density) { (dragAmount.x / z).toDp().value }
                                                val addY = with(density) { (dragAmount.y / z).toDp().value }
                                                if (addX.isFinite() && addY.isFinite()) {
                                                    dragDeltaDp += Offset(addX, addY)
                                                }
                                            }
                                        },
                                        onDragEnd = {
                                            val committedDelta = dragDeltaDp
                                            val curNode = latestNode
                                            val selSet = latestMultiSelectedIds
                                            draggingNodeId = null
                                            dragDeltaDp = Offset.Zero

                                            if (curNode.id in selSet && selSet.size > 1) {
                                                latestMutate(null) { comp ->
                                                    comp.copy(
                                                        selectedNodeId = curNode.id,
                                                        nodes = comp.nodes.map { n ->
                                                            if (n.id in selSet) {
                                                                n.copy(
                                                                    gridX = (n.gridX + committedDelta.x).coerceAtLeast(16f),
                                                                    gridY = (n.gridY + committedDelta.y).coerceAtLeast(16f)
                                                                )
                                                            } else n
                                                        }
                                                    )
                                                }
                                            } else {
                                                val newGridX = (curNode.gridX + committedDelta.x).coerceAtLeast(16f)
                                                val newGridY = (curNode.gridY + committedDelta.y).coerceAtLeast(16f)

                                                // Check if dropped onto an existing pipe to splice inline!
                                                val compSnap = latestComposition
                                                val nodesMap = compSnap.nodes.associateBy { it.id }
                                                val centerDp = Offset(newGridX + nodeW * 0.5f, newGridY + nodeH * 0.5f)
                                                val isUnwired = compSnap.pipes.none { it.fromNodeId == curNode.id }
                                                val splicePipe = if (isUnwired && curNode.type != FusionNodeType.MEDIA_IN && curNode.type != FusionNodeType.MEDIA_OUT) {
                                                    compSnap.pipes.firstOrNull { pipe ->
                                                        if (pipe.fromNodeId == curNode.id || pipe.toNodeId == curNode.id) return@firstOrNull false
                                                        val fn = nodesMap[pipe.fromNodeId] ?: return@firstOrNull false
                                                        val tn = nodesMap[pipe.toNodeId] ?: return@firstOrNull false
                                                        val p0 = Offset(fn.gridX + nodeW, fn.gridY + nodeH * 0.5f)
                                                        val p1 = Offset(tn.gridX, tn.gridY + nodeH * 0.5f)
                                                        pointToSegmentDist(centerDp, p0, p1) <= 18f
                                                    }
                                                } else null

                                                latestMutate(if (splicePipe != null) "Spliced ${curNode.name} onto pipe" else null) { comp ->
                                                    val moved = comp.copy(
                                                        selectedNodeId = curNode.id,
                                                        nodes = comp.nodes.map {
                                                            if (it.id == curNode.id) it.copy(gridX = newGridX, gridY = newGridY) else it
                                                        }
                                                    )
                                                    if (splicePipe != null) {
                                                        FusionFlowEngine.spliceNodeOntoPipe(moved, curNode.id, splicePipe.id)
                                                    } else {
                                                        moved
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = displayLabel,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (node.enabled) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = node.type.shortTag,
                                fontSize = 8.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextMuted
                            )
                        }

                        // Viewer 1 & Viewer 2 assignment dots
                        Row(
                            modifier = Modifier
                                .padding(start = 4.dp, top = 2.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0xAA141416))
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isV1) ResolveColors.TextPrimary else Color(0xFF45464E))
                                    .border(0.5.dp, ResolveColors.TextSecondary, CircleShape)
                                    .clickable { latestAssignViewer(1, latestNode.id) }
                            )
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isV2) ResolveColors.TextPrimary else Color(0xFF45464E))
                                    .border(0.5.dp, ResolveColors.TextSecondary, CircleShape)
                                    .clickable { latestAssignViewer(2, latestNode.id) }
                            )
                        }
                    }
                }
            }

            // 3. Top-Right Radar Mini-Map Navigator
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(width = 110.dp, height = 58.dp)
                    .background(Color(0xCC121215), RoundedCornerShape(3.dp))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .padding(4.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val maxX = (composition.nodes.maxOfOrNull { it.gridX } ?: 600f).coerceAtLeast(600f) + 140f
                    val maxY = (composition.nodes.maxOfOrNull { it.gridY } ?: 240f).coerceAtLeast(240f) + 80f
                    composition.nodes.forEach { n ->
                        val rx = (n.gridX / maxX) * size.width
                        val ry = (n.gridY / maxY) * size.height
                        val col = when {
                            n.id == composition.selectedNodeId -> ResolveColors.CoralRed
                            n.type == FusionNodeType.MEDIA_OUT -> ResolveColors.FusionActiveNode
                            else -> ResolveColors.TextMuted
                        }
                        drawRect(col, topLeft = Offset(rx, ry), size = Size(12f, 4f))
                    }
                    drawRect(
                        color = Color.White.copy(alpha = 0.55f),
                        topLeft = Offset(2f, 2f),
                        size = Size(size.width * 0.78f, size.height * 0.82f),
                        style = Stroke(width = 1f)
                    )
                }
            }

            // 4. Cursor-Anchored Right-Click Context Menu (Canvas vs. Node)
            val targetNode = composition.nodes.firstOrNull { it.id == contextNodeId }
            val orderedCategories = listOf(
                "Composite", "Transform", "Color", "Filter", "Effect", "Generator",
                "Matte", "Mask", "Tracking", "Warp", "3D", "Particles", "I/O"
            )
            val allCategories = remember {
                val extras = FusionNodeType.entries.map { it.category }.distinct().filterNot { it in orderedCategories }
                orderedCategories + extras
            }
            val contextMenuEntries = if (targetNode == null) {
                // Empty Node Flow Canvas Context Menu
                val addToolCategoryItems = allCategories.mapNotNull { cat ->
                    val toolsInCat = FusionNodeType.entries.filter { it.category == cat }
                    if (toolsInCat.isEmpty()) null
                    else ResolveContextMenuEntry(
                        label = cat,
                        children = toolsInCat.map { toolType ->
                            ResolveContextMenuEntry(
                                label = toolType.label,
                                shortcut = toolType.shortTag,
                                onClick = {
                                    val clickX = with(density) {
                                        ((menuCursorOffset.x - safePanOffset.x) / safeZoom).toDp().value - nodeW * 0.5f
                                    }.coerceAtLeast(16f)
                                    val clickY = with(density) {
                                        ((menuCursorOffset.y - safePanOffset.y) / safeZoom).toDp().value - nodeH * 0.5f
                                    }.coerceAtLeast(16f)
                                    onMutateComposition("Added ${toolType.label}") { comp ->
                                        if (comp.selectedNodeId != null &&
                                            toolType != FusionNodeType.MEDIA_IN &&
                                            toolType != FusionNodeType.MEDIA_OUT
                                        ) {
                                            FusionFlowEngine.insertNodeAfterSelected(comp, toolType)
                                        } else {
                                            FusionFlowEngine.addUnconnectedToolSpec(
                                                comp,
                                                FusionToolSpec(
                                                    id = toolType.name.lowercase(),
                                                    label = toolType.label,
                                                    shortCode = toolType.shortTag,
                                                    category = cat,
                                                    nodeType = toolType
                                                ),
                                                clickX,
                                                clickY
                                            ).first
                                        }
                                    }
                                }
                            )
                        }
                    )
                }
                listOf(
                    ResolveContextMenuEntry(
                        label = "Add Tool...",
                        shortcut = "Shift+Space",
                        onClick = onOpenAddToolPopup
                    ),
                    ResolveContextMenuEntry(
                        label = "Add Tool",
                        isDividerAfter = true,
                        children = addToolCategoryItems
                    ),
                    ResolveContextMenuEntry(
                        label = "Paste",
                        shortcut = "Ctrl+V",
                        enabled = state.clipboardFusionNodes.isNotEmpty(),
                        isDividerAfter = true,
                        onClick = {
                            val clipNodes = state.clipboardFusionNodes
                            if (clipNodes.isNotEmpty()) {
                                val clickX = with(density) {
                                    ((menuCursorOffset.x - safePanOffset.x) / safeZoom).toDp().value - nodeW * 0.5f
                                }.coerceAtLeast(16f)
                                val clickY = with(density) {
                                    ((menuCursorOffset.y - safePanOffset.y) / safeZoom).toDp().value - nodeH * 0.5f
                                }.coerceAtLeast(16f)
                                onMutateComposition("Pasted ${clipNodes.size} tool(s)") { comp ->
                                    val usedIds = comp.nodes.map { it.id }.toMutableSet()
                                    val usedNames = comp.nodes.map { it.name }.toMutableSet()
                                    val minX = clipNodes.minOf { it.gridX }
                                    val minY = clipNodes.minOf { it.gridY }
                                    val idRemap = HashMap<String, String>(clipNodes.size)
                                    val pastedNodes = clipNodes.map { src ->
                                        val basePrefix = src.name.trimEnd { it.isDigit() }
                                            .ifEmpty { src.type.label.trimEnd { it.isDigit() }.ifEmpty { src.type.shortTag } }
                                        var idx = 1
                                        while (
                                            "${basePrefix}${idx}" in usedNames ||
                                            "${basePrefix.lowercase().filter { it.isLetterOrDigit() }}${idx}" in usedIds
                                        ) {
                                            idx++
                                        }
                                        val newName = "${basePrefix}${idx}"
                                        val newId = "${basePrefix.lowercase().filter { it.isLetterOrDigit() }}${idx}"
                                        usedNames.add(newName)
                                        usedIds.add(newId)
                                        idRemap[src.id] = newId
                                        src.copy(
                                            id = newId,
                                            name = newName,
                                            gridX = (clickX + (src.gridX - minX)).coerceAtLeast(16f),
                                            gridY = (clickY + (src.gridY - minY)).coerceAtLeast(16f)
                                        )
                                    }
                                    val sourcePipes = clipboardFusionPipes
                                        .filter { it.fromNodeId in idRemap && it.toNodeId in idRemap }
                                        .ifEmpty {
                                            comp.pipes.filter { it.fromNodeId in idRemap && it.toNodeId in idRemap }
                                        }
                                    val pastedPipes = sourcePipes.mapIndexed { pIdx, p ->
                                        p.copy(
                                            id = "pipe_${System.nanoTime()}_$pIdx",
                                            fromNodeId = idRemap.getValue(p.fromNodeId),
                                            toNodeId = idRemap.getValue(p.toNodeId)
                                        )
                                    }
                                    multiSelectedNodeIds = if (pastedNodes.size > 1) {
                                        pastedNodes.map { it.id }.toSet()
                                    } else {
                                        emptySet()
                                    }
                                    comp.copy(
                                        nodes = comp.nodes + pastedNodes,
                                        pipes = comp.pipes + pastedPipes,
                                        selectedNodeId = pastedNodes.lastOrNull()?.id ?: comp.selectedNodeId
                                    )
                                }
                            }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Arrange Tools",
                        children = listOf(
                            ResolveContextMenuEntry(
                                label = "To Grid",
                                onClick = {
                                    onMutateComposition("Arranged Node Tools to Grid") { comp ->
                                        val colStep = 148f
                                        val rowStep = 52f
                                        val occupied = HashSet<Pair<Int, Int>>()
                                        val arranged = comp.nodes
                                            .sortedWith(compareBy<FusionNode> { it.gridX }.thenBy { it.gridY })
                                            .map { n ->
                                                var col = ((n.gridX - 40f) / colStep).roundToInt().coerceAtLeast(0)
                                                val row = ((n.gridY - 40f) / rowStep).roundToInt().coerceAtLeast(0)
                                                while ((col to row) in occupied) {
                                                    col++
                                                }
                                                occupied.add(col to row)
                                                n.copy(
                                                    gridX = 48f + col * colStep,
                                                    gridY = 48f + row * rowStep
                                                )
                                            }
                                        val byId = arranged.associateBy { it.id }
                                        comp.copy(nodes = comp.nodes.map { byId[it.id] ?: it })
                                    }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "To Connected",
                                onClick = {
                                    onMutateComposition("Arranged Connected Node Tools") { comp ->
                                        val depthMap = HashMap<String, Int>()
                                        comp.nodes.forEach { depthMap[it.id] = 0 }
                                        repeat(comp.nodes.size.coerceAtMost(64)) {
                                            var changed = false
                                            for (p in comp.pipes) {
                                                val dFrom = depthMap[p.fromNodeId] ?: 0
                                                val dTo = depthMap[p.toNodeId] ?: 0
                                                if (dFrom + 1 > dTo) {
                                                    depthMap[p.toNodeId] = dFrom + 1
                                                    changed = true
                                                }
                                            }
                                            if (!changed) return@repeat
                                        }
                                        val grouped = comp.nodes.groupBy { depthMap[it.id] ?: 0 }
                                        val updatedById = HashMap<String, FusionNode>(comp.nodes.size)
                                        grouped.entries.sortedBy { it.key }.forEach { (depth, colNodes) ->
                                            val sortedCol = colNodes.sortedBy { it.gridY }
                                            val startY = (130f - (sortedCol.size - 1) * 32f).coerceAtLeast(36f)
                                            sortedCol.forEachIndexed { idx, n ->
                                                updatedById[n.id] = n.copy(
                                                    gridX = 56f + depth * 154f,
                                                    gridY = startY + idx * 64f
                                                )
                                            }
                                        }
                                        comp.copy(nodes = comp.nodes.map { updatedById[it.id] ?: it })
                                    }
                                }
                            )
                        )
                    ),
                    ResolveContextMenuEntry(
                        label = "Scale to Fit",
                        onClick = {
                            if (composition.nodes.isNotEmpty()) {
                                val minX = composition.nodes.minOf { it.gridX }
                                val maxX = composition.nodes.maxOf { it.gridX } + nodeW
                                val minY = composition.nodes.minOf { it.gridY }
                                val maxY = composition.nodes.maxOf { it.gridY } + nodeH
                                val spanW = with(density) { (maxX - minX + 80f).coerceAtLeast(160f).dp.toPx() }
                                val spanH = with(density) { (maxY - minY + 80f).coerceAtLeast(100f).dp.toPx() }
                                val viewW = flowBoundsInRoot.width.takeIf { it > 40f } ?: 720f
                                val viewH = flowBoundsInRoot.height.takeIf { it > 40f } ?: 260f
                                val fitZ = min(viewW / spanW, viewH / spanH).coerceIn(0.35f, 1.5f)
                                val centerContentX = with(density) { ((minX + maxX) * 0.5f).dp.toPx() } * fitZ
                                val centerContentY = with(density) { ((minY + maxY) * 0.5f).dp.toPx() } * fitZ
                                zoom = fitZ
                                panOffset = Offset(viewW * 0.5f - centerContentX, viewH * 0.5f - centerContentY)
                            } else {
                                zoom = 1f
                                panOffset = Offset.Zero
                            }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Show Grid",
                        isChecked = state.fusionShowGrid,
                        onClick = {
                            controller.updateUi { it.copy(fusionShowGrid = !it.fusionShowGrid) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Select All",
                        shortcut = "Ctrl+A",
                        onClick = {
                            multiSelectedNodeIds = composition.nodes.map { it.id }.toSet()
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = rStr("Macro", "マクロ"),
                        isDividerAfter = true,
                        children = listOf(
                            ResolveContextMenuEntry(
                                label = rStr("Create Macro...", "マクロを作成..."),
                                onClick = {
                                    controller.updateUi { it.copy(showCreateMacroModal = true) }
                                }
                            )
                        )
                    ),
                    ResolveContextMenuEntry(
                        label = "Reset Default Composition",
                        onClick = {
                            onMutateComposition("Reset Node Flow") { FusionComposition.defaultPassthrough() }
                        }
                    )
                )
            } else {
                // Node Tile Context Menu
                val canDelete = targetNode.id != "mediain1" && targetNode.type != FusionNodeType.MEDIA_OUT
                buildList {
                    add(
                        ResolveContextMenuEntry(
                            label = "View on Left Viewer",
                            shortcut = "1",
                            isChecked = composition.viewer1NodeId == targetNode.id,
                            onClick = { onAssignViewerSlot(1, targetNode.id) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "View on Right Viewer",
                            shortcut = "2",
                            isChecked = composition.viewer2NodeId == targetNode.id,
                            isDividerAfter = true,
                            onClick = { onAssignViewerSlot(2, targetNode.id) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = rStr("Macro", "マクロ"),
                            children = listOf(
                                ResolveContextMenuEntry(
                                    label = rStr("Create Macro...", "マクロを作成..."),
                                    onClick = {
                                        controller.updateUi { it.copy(showCreateMacroModal = true) }
                                    }
                                )
                            )
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Rename...",
                            shortcut = "F2",
                            onClick = { onRequestRenameNode(targetNode) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Pass-Through",
                            shortcut = "Ctrl+P",
                            enabled = targetNode.type != FusionNodeType.MEDIA_OUT,
                            isChecked = !targetNode.enabled,
                            onClick = {
                                if (targetNode.type != FusionNodeType.MEDIA_OUT) {
                                    onMutateComposition("Toggled ${targetNode.name} Pass-Through") { comp ->
                                        comp.copy(
                                            nodes = comp.nodes.map {
                                                if (it.id == targetNode.id) it.copy(enabled = !it.enabled) else it
                                            }
                                        )
                                    }
                                }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Lock Node",
                            isChecked = targetNode.isLocked,
                            onClick = {
                                onMutateComposition(
                                    if (!targetNode.isLocked) "Locked ${targetNode.name}" else "Unlocked ${targetNode.name}"
                                ) { comp ->
                                    comp.copy(
                                        nodes = comp.nodes.map {
                                            if (it.id == targetNode.id) it.copy(isLocked = !it.isLocked) else it
                                        }
                                    )
                                }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Cache to Disk",
                            isChecked = targetNode.cacheToDisk,
                            isDividerAfter = true,
                            onClick = {
                                onMutateComposition(
                                    if (!targetNode.cacheToDisk) "Enabled disk cache on ${targetNode.name}" else "Cleared disk cache on ${targetNode.name}"
                                ) { comp ->
                                    comp.copy(
                                        nodes = comp.nodes.map {
                                            if (it.id == targetNode.id) it.copy(cacheToDisk = !it.cacheToDisk) else it
                                        }
                                    )
                                }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Cut",
                            shortcut = "Ctrl+X",
                            enabled = (canDelete && !targetNode.isLocked) ||
                                (targetNode.id in multiSelectedNodeIds && composition.nodes.any {
                                    it.id in multiSelectedNodeIds && it.id != "mediain1" && it.type != FusionNodeType.MEDIA_OUT && !it.isLocked
                                }),
                            onClick = {
                                val nodesToCut = if (targetNode.id in multiSelectedNodeIds && multiSelectedNodeIds.size > 1) {
                                    composition.nodes.filter {
                                        it.id in multiSelectedNodeIds && it.id != "mediain1" && it.type != FusionNodeType.MEDIA_OUT && !it.isLocked
                                    }.ifEmpty { if (canDelete && !targetNode.isLocked) listOf(targetNode) else emptyList() }
                                } else {
                                    if (canDelete && !targetNode.isLocked) listOf(targetNode) else emptyList()
                                }
                                if (nodesToCut.isNotEmpty()) {
                                    val cutIds = nodesToCut.map { it.id }.toSet()
                                    clipboardFusionPipes = composition.pipes.filter { it.fromNodeId in cutIds && it.toNodeId in cutIds }
                                    controller.updateUi { it.copy(clipboardFusionNodes = nodesToCut) }
                                    multiSelectedNodeIds = emptySet()
                                    val cutBanner = if (nodesToCut.size == 1) "Cut ${nodesToCut.first().name}" else "Cut ${nodesToCut.size} tools"
                                    onMutateComposition(cutBanner) { comp ->
                                        nodesToCut.fold(comp) { acc, nd -> FusionFlowEngine.deleteNode(acc, nd.id) }
                                    }
                                }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Copy",
                            shortcut = "Ctrl+C",
                            onClick = {
                                val nodesToCopy = if (targetNode.id in multiSelectedNodeIds && multiSelectedNodeIds.size > 1) {
                                    composition.nodes.filter {
                                        it.id in multiSelectedNodeIds && it.id != "mediain1" && it.type != FusionNodeType.MEDIA_OUT
                                    }.ifEmpty { listOf(targetNode) }
                                } else {
                                    listOf(targetNode)
                                }
                                val copiedIds = nodesToCopy.map { it.id }.toSet()
                                clipboardFusionPipes = composition.pipes.filter { it.fromNodeId in copiedIds && it.toNodeId in copiedIds }
                                controller.updateUi {
                                    it.copy(
                                        clipboardFusionNodes = nodesToCopy,
                                        statusBannerMessage = if (nodesToCopy.size == 1) {
                                            "Copied '${nodesToCopy.first().name}' to VFX clipboard"
                                        } else {
                                            "Copied ${nodesToCopy.size} tools to VFX clipboard"
                                        }
                                    )
                                }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Paste Settings",
                            enabled = state.clipboardFusionNodes.isNotEmpty() && !targetNode.isLocked,
                            isDividerAfter = true,
                            onClick = {
                                val src = state.clipboardFusionNodes.firstOrNull() ?: return@ResolveContextMenuEntry
                                onMutateComposition("Pasted settings from '${src.name}' onto '${targetNode.name}'") { comp ->
                                    comp.copy(
                                        nodes = comp.nodes.map { n ->
                                            if (n.id != targetNode.id) n
                                            else {
                                                val mergedExtra = if (n.extraParams.containsKey("subTool")) {
                                                    src.extraParams + ("subTool" to n.extraParams.getValue("subTool"))
                                                } else {
                                                    src.extraParams
                                                }
                                                src.copy(
                                                    id = n.id,
                                                    name = n.name,
                                                    type = n.type,
                                                    gridX = n.gridX,
                                                    gridY = n.gridY,
                                                    isLocked = n.isLocked,
                                                    extraParams = mergedExtra
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Reset Default",
                            enabled = !targetNode.isLocked,
                            isDividerAfter = canDelete,
                            onClick = {
                                onMutateComposition("Reset '${targetNode.name}' to default parameters") { comp ->
                                    val preservedSubTool = targetNode.extraParams.filterKeys { it == "subTool" }
                                    val resetNode = FusionFlowEngine.createDefaultNode(
                                        id = targetNode.id,
                                        name = targetNode.name,
                                        type = targetNode.type,
                                        gridX = targetNode.gridX,
                                        gridY = targetNode.gridY,
                                        extraParams = preservedSubTool
                                    ).copy(
                                        enabled = targetNode.enabled,
                                        isLocked = targetNode.isLocked,
                                        cacheToDisk = targetNode.cacheToDisk
                                    )
                                    comp.copy(
                                        nodes = comp.nodes.map { if (it.id == targetNode.id) resetNode else it }
                                    )
                                }
                            }
                        )
                    )
                    if (canDelete) {
                        add(
                            ResolveContextMenuEntry(
                                label = "Delete '${targetNode.name}'",
                                shortcut = "Del",
                                enabled = !targetNode.isLocked,
                                onClick = {
                                    onMutateComposition("Deleted ${targetNode.name}") { comp ->
                                        FusionFlowEngine.deleteNode(comp, targetNode.id)
                                    }
                                }
                            )
                        )
                    }
                }
            }

            ResolveCursorContextMenu(
                expanded = contextMenuExpanded,
                cursorOffsetPx = menuCursorOffset,
                onDismissRequest = { contextMenuExpanded = false },
                items = contextMenuEntries
            )
        }
    }
}

internal fun portRoleColor(role: FusionPortRole): Color = when (role) {
    FusionPortRole.YELLOW_PRIMARY_BG -> ResolveColors.FusionPipeYellowBg
    FusionPortRole.GREEN_SECONDARY_FG -> ResolveColors.FusionPortGreenFg
    FusionPortRole.BLUE_EFFECT_MASK -> ResolveColors.FusionPortBlueMask
    FusionPortRole.PINK_GARBAGE_MASK -> ResolveColors.FusionPortPinkGarbage
    FusionPortRole.WHITE_PRE_MASK -> ResolveColors.FusionPortWhitePre
    FusionPortRole.MAGENTA_PARTICLE_3D -> Color(0xFFD84AE6)
    FusionPortRole.GRAY_NOISE_MAP -> Color(0xFF9EA2AD)
    FusionPortRole.OUTPUT_SQUARE -> ResolveColors.FusionOutputSquare
}

internal fun polygonVertexToWorldUv(pt: CurveControlPoint, node: FusionNode, asp: Float): Pair<Float, Float> {
    val sc = node.size.coerceAtLeast(0.05f)
    val lu = (pt.x - 0.5f) * sc
    val lv = (pt.y - 0.5f) * sc
    val fwdRad = (node.angle * Math.PI / 180.0).toFloat()
    val cosF = cos(fwdRad)
    val sinF = sin(fwdRad)
    val safeAsp = asp.coerceAtLeast(0.01f)
    val u = node.centerX + ((lu * safeAsp) * cosF - lv * sinF) / safeAsp
    val v = node.centerY + (lu * safeAsp) * sinF + lv * cosF
    return u to v
}

internal fun worldUvToPolygonVertex(u: Float, v: Float, node: FusionNode, asp: Float): CurveControlPoint {
    val sc = node.size.coerceAtLeast(0.05f)
    val du = u - node.centerX
    val dv = v - node.centerY
    val invRad = (-node.angle * Math.PI / 180.0).toFloat()
    val cosA = cos(invRad)
    val sinA = sin(invRad)
    val safeAsp = asp.coerceAtLeast(0.01f)
    val lu = ((du * safeAsp) * cosA - dv * sinA) / safeAsp
    val lv = (du * safeAsp) * sinA + dv * cosA
    return CurveControlPoint(
        x = (0.5f + lu / sc).coerceIn(-0.5f, 1.5f),
        y = (0.5f + lv / sc).coerceIn(-0.5f, 1.5f)
    )
}

internal fun pointToSegmentDist(p: Offset, a: Offset, b: Offset): Float {
    val ab = b - a
    val len2 = ab.x * ab.x + ab.y * ab.y
    if (len2 < 1e-4f) return (p - a).getDistance()
    val t = (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / len2).coerceIn(0f, 1f)
    val proj = Offset(a.x + ab.x * t, a.y + ab.y * t)
    return (p - proj).getDistance()
}

