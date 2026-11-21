/**
 * Interactive Color Node Graph Canvas Editor & 4-Level Stack Header (`ui.color`).
 *
 * Renders `ColorNodeEditorPanel` featuring the 4-dot Node Stack switcher (`Group Pre-Clip`, `Clip`,
 * `Group Post-Clip`, `Timeline`), Color Group assignment dropdown, quick node insertion toolbar chips,
 * cubic Bezier RGB (green) & Key/Alpha (cyan) connection wires with click-to-sever hit-testing,
 * drag-to-connect port wiring, live per-node 48x27 graded thumbnails, status badges (LUT, Window,
 * Qualifier, FX, Lock, Shared Node), and inline node label renaming.
 *
 * 日本語 (Japanese):
 * BookCut Studio インタラクティブ・カラーノードグラフエディタ (`ui.color`)。
 * 4階層ノードスタック切替インジケータ、カラーグループ割当メニュー、クイックノード追加ツールバー、
 * クリック切断およびドラッグ結線に対応した3次ベジェRGB（緑）／Key（シアン）ワイヤー描画、
 * ノード別ライブサムネイルカードと状態バッジ（LUT・Window・Qualifier・FX・Lock・Shared）、
 * ならびにノードラベル変更ダイアログを備える `ColorNodeEditorPanel` を提供します。
 */
package io.github.bookcut.studio.ui.color

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.BuiltInLuts
import kotlin.math.roundToInt

internal fun distancePointToSegmentColor(p: Offset, a: Offset, b: Offset): Float {
    val ab = b - a
    val lenSq = ab.x * ab.x + ab.y * ab.y
    if (lenSq < 1e-4f) return (p - a).getDistance()
    val t = (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / lenSq).coerceIn(0f, 1f)
    val proj = Offset(a.x + ab.x * t, a.y + ab.y * t)
    return (p - proj).getDistance()
}

internal fun computeNodeRgbInputYOffsets(g: ColorNodeGraph, node: ColorNode, ch: Float): List<Pair<Int, Float>> =
    when (node.type) {
        ColorNodeType.KEY_MIXER -> emptyList()
        ColorNodeType.SPLITTER_COMBINER -> listOf(
            0 to ch * 0.18f,
            1 to ch * 0.46f,
            2 to ch * 0.74f
        )
        ColorNodeType.PARALLEL_MIXER,
        ColorNodeType.LAYER_MIXER -> {
            val maxConnected = g.connections
                .filter { !it.isKeyChannel && it.toNodeId == node.id }
                .maxOfOrNull { it.inputSlotIndex } ?: 0
            val count = (maxConnected + 2).coerceIn(2, 8)
            (0 until count).map { s ->
                val frac = if (count <= 1) 0.30f else 0.16f + (s.toFloat() / (count - 1).toFloat()) * 0.52f
                s to (ch * frac)
            }
        }
        else -> listOf(0 to ch * 0.28f)
    }

internal fun computeNodeKeyInputYOffsets(g: ColorNodeGraph, node: ColorNode, ch: Float): List<Pair<Int, Float>> =
    when (node.type) {
        ColorNodeType.KEY_MIXER -> {
            val maxConnected = g.connections
                .filter { it.isKeyChannel && it.toNodeId == node.id }
                .maxOfOrNull { it.inputSlotIndex } ?: 0
            val count = (maxConnected + 2).coerceIn(2, 8)
            (0 until count).map { s ->
                val frac = if (count <= 1) 0.50f else 0.18f + (s.toFloat() / (count - 1).toFloat()) * 0.64f
                s to (ch * frac)
            }
        }
        ColorNodeType.SPLITTER_COMBINER -> listOf(0 to ch * 0.90f)
        ColorNodeType.PARALLEL_MIXER,
        ColorNodeType.LAYER_MIXER -> listOf(0 to ch * 0.86f)
        else -> listOf(0 to ch * 0.76f)
    }

internal fun computeNodeRgbOutputYOffsets(node: ColorNode, ch: Float): List<Pair<Int, Float>> =
    when (node.type) {
        ColorNodeType.KEY_MIXER -> emptyList()
        ColorNodeType.SPLITTER_COMBINER -> listOf(
            0 to ch * 0.18f,
            1 to ch * 0.46f,
            2 to ch * 0.74f
        )
        ColorNodeType.PARALLEL_MIXER,
        ColorNodeType.LAYER_MIXER -> listOf(0 to ch * 0.30f)
        else -> listOf(0 to ch * 0.28f)
    }

internal fun computeNodeKeyOutputYOffset(node: ColorNode, ch: Float): Float =
    when (node.type) {
        ColorNodeType.KEY_MIXER -> ch * 0.50f
        ColorNodeType.SPLITTER_COMBINER -> ch * 0.90f
        else -> ch * 0.76f
    }

/**
 * Interactive DAG node graph editor with 4-dot stack switcher, Bezier RGB/Key wire drawing, drag-to-connect ports, and live node thumbnails.
 * 日本語: 4階層ノードスタック切替、RGB／Keyベジェ結線、ドラッグ配線、ノード別サムネイル表示を備えるインタラクティブ・ノードエディタ。
 */
@Composable
fun ColorNodeEditorPanel(
    graph: ColorNodeGraph,
    isTimelineLevel: Boolean,
    onToggleGraphLevel: (Boolean) -> Unit,
    miniThumbBitmap: ImageBitmap,
    onMutateGraph: (String?, (ColorNodeGraph) -> ColorNodeGraph) -> Unit,
    modifier: Modifier = Modifier,
    activeStackLevel: ColorNodeStackLevel = if (isTimelineLevel) ColorNodeStackLevel.TIMELINE else ColorNodeStackLevel.CLIP,
    onSelectStackLevel: ((ColorNodeStackLevel) -> Unit)? = null,
    colorGroups: List<ColorGroup> = emptyList(),
    clipGroupId: String? = null,
    onAssignColorGroup: ((String?) -> Unit)? = null,
    onCreateColorGroup: ((String) -> Unit)? = null,
    sharedNodes: List<ColorNode> = emptyList(),
    onSaveSharedNode: ((ColorNode) -> Unit)? = null,
    nodeThumbBitmaps: Map<String, ImageBitmap> = emptyMap(),
    customLutNames: List<String> = emptyList(),
    onApplyClipsPrior: ((Int) -> Unit)? = null,
    onGenerateCubeLut: ((Int) -> Unit)? = null
) {
    val density = LocalDensity.current
    var draggingNodeId by remember { mutableStateOf<String?>(null) }
    var dragDeltaDp by remember { mutableStateOf(Offset.Zero) }
    var wireDragFromId by remember { mutableStateOf<String?>(null) }
    var wireDragIsKey by remember { mutableStateOf(false) }
    var wireDragFromSlot by remember { mutableIntStateOf(0) }
    var wireDragStartPx by remember { mutableStateOf(Offset.Zero) }
    var wireDragCurrentPx by remember { mutableStateOf(Offset.Zero) }

    var contextMenuExpanded by remember { mutableStateOf(false) }
    var contextMenuNodeId by remember { mutableStateOf<String?>(null) }
    var menuCursorOffset by remember { mutableStateOf(Offset.Zero) }
    var lastNodeRightClickNano by remember { mutableLongStateOf(0L) }
    var renamingNode by remember { mutableStateOf<ColorNode?>(null) }
    var renameLabelDraft by remember { mutableStateOf("") }
    var groupMenuExpanded by remember { mutableStateOf(false) }

    val hasOrphan = graph.hasDisconnectedNode()
    val cardW = 76.dp
    val cardH = 52.dp
    val selectedNode = graph.nodes.firstOrNull { it.id == graph.selectedNodeId } ?: graph.nodes.firstOrNull()
    val activeGroup = colorGroups.firstOrNull { it.id == clipGroupId }
    val latestGraph by rememberUpdatedState(graph)
    val latestOnMutateGraph by rememberUpdatedState(onMutateGraph)

    Column(modifier = modifier.background(ResolveColors.SubToolbarBg)) {
        // Header: 4-Dot Node Stack Switcher (Group Pre-Clip | Clip | Group Post-Clip | Timeline) + Node Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // 4-Dot Node Stack Indicator + Stack Level Dropdown
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.SubToolbarBg)
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val enabledLevels = if (activeGroup != null) {
                    ColorNodeStackLevel.entries
                } else {
                    listOf(ColorNodeStackLevel.CLIP, ColorNodeStackLevel.TIMELINE)
                }
                ColorNodeStackLevel.entries.forEach { lvl ->
                    val isGroupLvl = lvl == ColorNodeStackLevel.GROUP_PRE_CLIP || lvl == ColorNodeStackLevel.GROUP_POST_CLIP
                    val isLvlEnabled = !isGroupLvl || activeGroup != null
                    val isAct = activeStackLevel == lvl && isLvlEnabled
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isAct -> ResolveColors.CoralRed
                                    isLvlEnabled -> ResolveColors.TextMuted.copy(alpha = 0.55f)
                                    else -> ResolveColors.TextDisabled.copy(alpha = 0.22f)
                                }
                            )
                            .clickable(enabled = isLvlEnabled) {
                                if (onSelectStackLevel != null) {
                                    onSelectStackLevel(lvl)
                                } else {
                                    onToggleGraphLevel(lvl == ColorNodeStackLevel.TIMELINE)
                                }
                            }
                    )
                }
                Text(
                    text = activeStackLevel.label,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (activeStackLevel == ColorNodeStackLevel.CLIP) ResolveColors.TextPrimary else ResolveColors.FairlightFxAmber,
                    modifier = Modifier.clickable {
                        val idx = enabledLevels.indexOf(activeStackLevel).coerceAtLeast(0)
                        val next = enabledLevels[(idx + 1) % enabledLevels.size]
                        if (onSelectStackLevel != null) {
                            onSelectStackLevel(next)
                        } else {
                            onToggleGraphLevel(next == ColorNodeStackLevel.TIMELINE)
                        }
                    }
                )
            }

            // Color Group selector pill
            if (onAssignColorGroup != null || onCreateColorGroup != null) {
                Box {
                    NodeToolbarChip(
                        label = activeGroup?.name ?: "Group v",
                        accent = if (activeGroup != null) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted
                    ) { groupMenuExpanded = true }
                    DropdownMenu(
                        expanded = groupMenuExpanded,
                        onDismissRequest = { groupMenuExpanded = false },
                        containerColor = ResolveColors.PanelHeaderBg
                    ) {
                        DropdownMenuItem(
                            text = { Text("+ Assign to New Group", fontSize = 11.sp) },
                            onClick = {
                                groupMenuExpanded = false
                                onCreateColorGroup?.invoke("Group ${colorGroups.size + 1}")
                            }
                        )
                        colorGroups.forEach { grp ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (grp.id == clipGroupId) "✓ ${grp.name}" else grp.name,
                                        fontSize = 11.sp,
                                        color = if (grp.id == clipGroupId) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                    )
                                },
                                onClick = {
                                    groupMenuExpanded = false
                                    onAssignColorGroup?.invoke(grp.id)
                                }
                            )
                        }
                        if (clipGroupId != null) {
                            HorizontalDivider(color = ResolveColors.SubtleBorder)
                            DropdownMenuItem(
                                text = { Text("Remove from Group", fontSize = 11.sp, color = ResolveColors.CoralRed) },
                                onClick = {
                                    groupMenuExpanded = false
                                    onAssignColorGroup?.invoke(null)
                                }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NodeToolbarChip("+ Serial") {
                    onMutateGraph("Added Serial Node (Alt+S)") { ColorGraphMutations.addSerialNode(it) }
                }
                NodeToolbarChip("- Del", accent = ResolveColors.CoralRed) {
                    onMutateGraph("Deleted Node") { ColorGraphMutations.deleteNode(it, it.selectedNodeId) }
                }
                NodeToolbarChip("+ Before") {
                    onMutateGraph("Added Serial Before (Shift+S)") { ColorGraphMutations.addSerialNodeBefore(it) }
                }
                NodeToolbarChip("+ Parallel") {
                    onMutateGraph("Added Parallel Mixer (Alt+P)") {
                        ColorGraphMutations.addParallelOrLayerBranch(it, ColorNodeType.PARALLEL_MIXER)
                    }
                }
                NodeToolbarChip("+ Layer") {
                    onMutateGraph("Added Layer Mixer (Alt+L)") {
                        ColorGraphMutations.addParallelOrLayerBranch(it, ColorNodeType.LAYER_MIXER)
                    }
                }
                NodeToolbarChip("+ Outside") {
                    onMutateGraph("Added Outside Node (Alt+O)") { ColorGraphMutations.addOutsideNode(it) }
                }
                NodeToolbarChip("+ Split/Comb") {
                    onMutateGraph("Added Splitter/Combiner (Alt+Y)") { ColorGraphMutations.addSplitterCombinerNodes(it) }
                }
                NodeToolbarChip("+ KeyMix", accent = ResolveColors.ColorKeyPortBlue) {
                    onMutateGraph("Added Key Mixer (Alt+K)") { ColorGraphMutations.addKeyMixerNode(it) }
                }
                NodeToolbarChip("Extract (E)") {
                    onMutateGraph("Extracted Current Node (E)") { ColorGraphMutations.extractNode(it, it.selectedNodeId) }
                }
                NodeToolbarChip(
                    label = if (graph.hasAlphaOutput) "Alpha Out ON" else "+ Alpha Out",
                    accent = if (graph.hasAlphaOutput) ResolveColors.ColorKeyPortBlue else ResolveColors.TextSecondary
                ) {
                    onMutateGraph("Toggled Alpha Output") { g ->
                        val next = !g.hasAlphaOutput
                        if (next) {
                            val selId = g.selectedNodeId.ifEmpty { g.nodes.lastOrNull()?.id ?: "" }
                            if (selId.isNotEmpty()) {
                                ColorGraphMutations.connectPorts(g.copy(hasAlphaOutput = true), selId, "output", isKeyChannel = true)
                            } else g.copy(hasAlphaOutput = true)
                        } else {
                            g.copy(
                                hasAlphaOutput = false,
                                connections = g.connections.filterNot { it.isKeyChannel && it.toNodeId == "output" }
                            )
                        }
                    }
                }
                NodeToolbarChip("Ctrl+D") {
                    onMutateGraph("Toggled Node Enable") { g ->
                        g.copy(nodes = g.nodes.map { n -> if (n.id == g.selectedNodeId) n.copy(enabled = !n.enabled) else n })
                    }
                }
                NodeToolbarChip("Alt+D") {
                    onMutateGraph("Toggled All Nodes (Alt+D)") { ColorGraphMutations.disableAllNodes(it) }
                }
                NodeToolbarChip(
                    label = if (graph.bypassAllGrades) "Bypass ON" else "Bypass",
                    accent = if (graph.bypassAllGrades) ResolveColors.CoralRed else ResolveColors.TextSecondary
                ) {
                    onMutateGraph("Toggled Bypass All Grades (Shift+D)") { g -> g.copy(bypassAllGrades = !g.bypassAllGrades) }
                }
                NodeToolbarChip("Menu") {
                    contextMenuNodeId = selectedNode?.id
                    menuCursorOffset = Offset(140f, 32f)
                    contextMenuExpanded = true
                }
                NodeToolbarChip(
                    label = if (hasOrphan) "Reconnect" else "Disconnect Pipe",
                    accent = if (hasOrphan) ResolveColors.ColorRgbPortGreen else ResolveColors.CoralRed
                ) {
                    if (hasOrphan) {
                        onMutateGraph("Reconnected Color Node Graph") { ColorGraphMutations.reconnectAllSerially(it) }
                    } else {
                        onMutateGraph("Disconnected RGB Pipe — Clip Grade Disabled") {
                            ColorGraphMutations.disconnectSelectedNodePipe(it)
                        }
                    }
                }
            }
        }

        // DISCONNECTED NODE INVARIANT WARNING BANNER
        if (hasOrphan) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF5A1D1B))
                    .border(0.5.dp, ResolveColors.CoralRed)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Disconnected Node Warning",
                    tint = ResolveColors.FairlightFxAmber,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Disconnected Node: Entire clip grade disabled",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Fix Pipe",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.ColorRgbPortGreen,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.PanelHeaderBg)
                        .clickable {
                            onMutateGraph("Reconnected all Color nodes") { ColorGraphMutations.reconnectAllSerially(it) }
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        // Interactive #212126 Node Canvas with Port-to-Port Wire Dragging & Pipe Click Disconnect
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(ResolveColors.SubToolbarBg)
                .desktopContextMenu { canvasOffsetPx ->
                    if (System.nanoTime() - lastNodeRightClickNano < 80_000_000L) return@desktopContextMenu
                    contextMenuNodeId = null
                    menuCursorOffset = canvasOffsetPx
                    contextMenuExpanded = true
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val firstEv = awaitPointerEvent()
                        if (size.width <= 8 || size.height <= 8) return@awaitEachGesture
                        if (firstEv.buttons.isSecondaryPressed) return@awaitEachGesture
                        val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                        val p0 = down.position
                        val gNow = latestGraph
                        val cw = cardW.toPx()
                        val ch = cardH.toPx()
                        val srcAnchor = Offset(12.dp.toPx(), size.height * 0.50f)
                        val outAnchor = Offset(size.width - 12.dp.toPx(), size.height * 0.50f)
                        val alphaOutAnchor = Offset(size.width - 12.dp.toPx(), size.height * 0.76f)
                        val hitRadius = 13.dp.toPx()

                        val maxNodeGridXNow = (gNow.nodes.maxOfOrNull { it.gridX } ?: 200f).coerceAtLeast(200f)
                        fun nodeOriginPx(n: ColorNode): Offset {
                            val minX = 24.dp.toPx()
                            val minY = 10.dp.toPx()
                            val maxAllowedX = (size.width - cw - 26.dp.toPx()).coerceAtLeast(minX)
                            val maxAllowedY = (size.height - ch - 12.dp.toPx()).coerceAtLeast(minY)
                            val fitScaleX = if ((maxNodeGridXNow * 0.65f).dp.toPx() > maxAllowedX) {
                                (maxAllowedX / maxNodeGridXNow.dp.toPx()).coerceIn(0.18f, 0.65f)
                            } else 0.65f
                            val rawX = (n.gridX * fitScaleX).dp.toPx()
                            val rawY = (n.gridY * 0.65f).dp.toPx()
                            return Offset(
                                (if (rawX.isFinite()) rawX else minX).coerceIn(minX, maxAllowedX),
                                (if (rawY.isFinite()) rawY else minY).coerceIn(minY, maxAllowedY)
                            )
                        }

                        // 1. Check Output Port Hit (Source RGB Square, Node Green RGB Out Square(s), Node Blue Key Out Square)
                        var startFromId: String? = null
                        var startIsKey = false
                        var startSlot = 0
                        var startAnchor = Offset.Zero

                        if ((p0 - srcAnchor).getDistance() <= hitRadius) {
                            startFromId = "source"
                            startIsKey = false
                            startAnchor = srcAnchor
                        } else {
                            var bestOutDist = hitRadius
                            for (n in gNow.nodes) {
                                val np = nodeOriginPx(n)
                                for ((slotIdx, yOff) in computeNodeRgbOutputYOffsets(n, ch)) {
                                    val rgbOutPt = Offset(np.x + cw + 3.dp.toPx(), np.y + yOff)
                                    val d = (p0 - rgbOutPt).getDistance()
                                    if (d <= bestOutDist) {
                                        bestOutDist = d
                                        startFromId = n.id
                                        startIsKey = false
                                        startSlot = slotIdx
                                        startAnchor = rgbOutPt
                                    }
                                }
                                val keyOutPt = Offset(np.x + cw + 3.dp.toPx(), np.y + computeNodeKeyOutputYOffset(n, ch))
                                val dk = (p0 - keyOutPt).getDistance()
                                if (dk <= bestOutDist) {
                                    bestOutDist = dk
                                    startFromId = n.id
                                    startIsKey = true
                                    startSlot = 0
                                    startAnchor = keyOutPt
                                }
                            }
                        }

                        if (startFromId != null) {
                            down.consume()
                            wireDragFromId = startFromId
                            wireDragIsKey = startIsKey
                            wireDragFromSlot = startSlot
                            wireDragStartPx = startAnchor
                            wireDragCurrentPx = p0
                            var lastPos = p0
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                if (!c.pressed) break
                                c.consume()
                                lastPos = c.position
                                wireDragCurrentPx = lastPos
                            }
                            wireDragFromId = null
                            // Hit-test target input port on release
                            val gEnd = latestGraph
                            var targetId: String? = null
                            var targetSlot = 0
                            var replaceSpecificSlot = false
                            if (!startIsKey && (lastPos - outAnchor).getDistance() <= hitRadius * 1.4f) {
                                targetId = "output"
                            } else if (startIsKey && (lastPos - alphaOutAnchor).getDistance() <= hitRadius * 1.5f) {
                                targetId = "output"
                            } else {
                                var bestInDist = hitRadius * 1.35f
                                for (n in gEnd.nodes) {
                                    if (n.id == startFromId) continue
                                    val np = nodeOriginPx(n)
                                    val candidatePorts = if (startIsKey) {
                                        computeNodeKeyInputYOffsets(gEnd, n, ch)
                                    } else {
                                        computeNodeRgbInputYOffsets(gEnd, n, ch)
                                    }
                                    for ((slotIdx, yOff) in candidatePorts) {
                                        val inPt = Offset(np.x - 3.dp.toPx(), np.y + yOff)
                                        val d = (lastPos - inPt).getDistance()
                                        if (d <= bestInDist) {
                                            bestInDist = d
                                            targetId = n.id
                                            targetSlot = slotIdx
                                            replaceSpecificSlot = true
                                        }
                                    }
                                }
                                if (targetId == null) {
                                    for (n in gEnd.nodes) {
                                        if (n.id == startFromId) continue
                                        if (!startIsKey && n.type == ColorNodeType.KEY_MIXER) continue
                                        val np = nodeOriginPx(n)
                                        val insideCard = lastPos.x in (np.x - hitRadius)..(np.x + cw * 0.55f) &&
                                            lastPos.y in (np.y - 6f)..(np.y + ch + 6f)
                                        if (insideCard) {
                                            targetId = n.id
                                            targetSlot = 0
                                            replaceSpecificSlot = false
                                            break
                                        }
                                    }
                                }
                            }
                            if (targetId != null) {
                                val fromIdFinal = startFromId
                                val toIdFinal = targetId
                                val keyFinal = startIsKey
                                val slotFinal = targetSlot
                                val replaceFinal = replaceSpecificSlot
                                latestOnMutateGraph("Connected ${if (keyFinal) "Key" else "RGB"} Pipe") { g ->
                                    ColorGraphMutations.connectPorts(g, fromIdFinal, toIdFinal, keyFinal, slotFinal, startSlot, replaceTargetSlot = replaceFinal)
                                }
                            }
                            return@awaitEachGesture
                        }

                        // 2. Clicking Alpha Output socket directly toggles Alpha Output
                        if ((p0 - alphaOutAnchor).getDistance() <= hitRadius) {
                            down.consume()
                            latestOnMutateGraph("Toggled Alpha Output") { g ->
                                val next = !g.hasAlphaOutput
                                if (next) {
                                    val selId = g.selectedNodeId.ifEmpty { g.nodes.lastOrNull()?.id ?: "" }
                                    if (selId.isNotEmpty()) ColorGraphMutations.connectPorts(g.copy(hasAlphaOutput = true), selId, "output", isKeyChannel = true)
                                    else g.copy(hasAlphaOutput = true)
                                } else {
                                    g.copy(hasAlphaOutput = false, connections = g.connections.filterNot { it.isKeyChannel && it.toNodeId == "output" })
                                }
                            }
                            return@awaitEachGesture
                        }

                        // 3. Clicking an existing connection wire segment disconnects it!
                        val nodesById = gNow.nodes.associateBy { it.id }
                        val hitConn = gNow.connections.firstOrNull { conn ->
                            val a = if (conn.fromNodeId == "source") srcAnchor else {
                                val fn = nodesById[conn.fromNodeId] ?: return@firstOrNull false
                                val fp = nodeOriginPx(fn)
                                val outY = if (conn.isKeyChannel) {
                                    computeNodeKeyOutputYOffset(fn, ch)
                                } else {
                                    val outs = computeNodeRgbOutputYOffsets(fn, ch)
                                    outs.firstOrNull { it.first == conn.fromChannelSlot }?.second ?: outs.firstOrNull()?.second ?: (ch * 0.28f)
                                }
                                Offset(fp.x + cw, fp.y + outY)
                            }
                            val b = if (conn.toNodeId == "output") {
                                if (conn.isKeyChannel) alphaOutAnchor else outAnchor
                            } else {
                                val tn = nodesById[conn.toNodeId] ?: return@firstOrNull false
                                val tp = nodeOriginPx(tn)
                                val inY = if (conn.isKeyChannel) {
                                    val ins = computeNodeKeyInputYOffsets(gNow, tn, ch)
                                    ins.firstOrNull { it.first == conn.inputSlotIndex }?.second ?: ins.lastOrNull()?.second ?: (ch * 0.76f)
                                } else {
                                    val ins = computeNodeRgbInputYOffsets(gNow, tn, ch)
                                    ins.firstOrNull { it.first == conn.inputSlotIndex }?.second ?: ins.lastOrNull()?.second ?: (ch * 0.28f)
                                }
                                Offset(tp.x, tp.y + inY)
                            }
                            distancePointToSegmentColor(p0, a, b) <= 8.dp.toPx()
                        }
                        if (hitConn != null) {
                            down.consume()
                            latestOnMutateGraph("Disconnected Pipe") { g ->
                                ColorGraphMutations.disconnectConnection(g, hitConn.id)
                            }
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.width <= 4f || size.height <= 4f) return@Canvas
                val step = 26.dp.toPx().coerceAtLeast(6f)
                var gx = 0f
                while (gx < size.width) {
                    drawLine(Color(0xFF28282E), Offset(gx, 0f), Offset(gx, size.height), 1f)
                    gx += step
                }
                var gy = 0f
                while (gy < size.height) {
                    drawLine(Color(0xFF28282E), Offset(0f, gy), Offset(size.width, gy), 1f)
                    gy += step
                }

                val cw = cardW.toPx()
                val ch = cardH.toPx()
                val srcAnchor = Offset(12.dp.toPx(), size.height * 0.50f)
                val outAnchor = Offset(size.width - 12.dp.toPx(), size.height * 0.50f)
                val alphaOutAnchor = Offset(size.width - 12.dp.toPx(), size.height * 0.76f)
                val termSq = 7.dp.toPx()
                val keyDash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)

                // Source Green Output Square + Right-wall Green RGB Output Triangle & Blue Alpha Output Triangle
                drawRect(
                    color = ResolveColors.ColorRgbPortGreen,
                    topLeft = Offset(srcAnchor.x - termSq * 0.5f, srcAnchor.y - termSq * 0.5f),
                    size = Size(termSq, termSq)
                )
                val outTri = Path().apply {
                    moveTo(outAnchor.x + termSq * 0.55f, outAnchor.y)
                    lineTo(outAnchor.x - termSq * 0.55f, outAnchor.y - termSq * 0.55f)
                    lineTo(outAnchor.x - termSq * 0.55f, outAnchor.y + termSq * 0.55f)
                    close()
                }
                drawPath(path = outTri, color = ResolveColors.ColorRgbPortGreen)
                val alphaTri = Path().apply {
                    moveTo(alphaOutAnchor.x + termSq * 0.55f, alphaOutAnchor.y)
                    lineTo(alphaOutAnchor.x - termSq * 0.55f, alphaOutAnchor.y - termSq * 0.55f)
                    lineTo(alphaOutAnchor.x - termSq * 0.55f, alphaOutAnchor.y + termSq * 0.55f)
                    close()
                }
                drawPath(
                    path = alphaTri,
                    color = if (graph.hasAlphaOutput) ResolveColors.ColorKeyPortBlue else ResolveColors.ColorKeyPortBlue.copy(alpha = 0.35f)
                )
                if (graph.hasAlphaOutput) {
                    drawCircle(
                        color = ResolveColors.ColorKeyPortBlue,
                        radius = 6.dp.toPx(),
                        center = alphaOutAnchor,
                        style = Stroke(width = 1.2f)
                    )
                }

                val maxCanvasGridX = (graph.nodes.maxOfOrNull { it.gridX } ?: 200f).coerceAtLeast(200f)
                fun nodeTopLeftPx(n: ColorNode): Offset {
                    val dx = if (draggingNodeId == n.id) dragDeltaDp.x else 0f
                    val dy = if (draggingNodeId == n.id) dragDeltaDp.y else 0f
                    val minX = 24.dp.toPx()
                    val minY = 10.dp.toPx()
                    val maxAllowedX = (size.width - cw - 26.dp.toPx()).coerceAtLeast(minX)
                    val maxAllowedY = (size.height - ch - 12.dp.toPx()).coerceAtLeast(minY)
                    val fitScaleX = if ((maxCanvasGridX * 0.65f).dp.toPx() > maxAllowedX) {
                        (maxAllowedX / maxCanvasGridX.dp.toPx()).coerceIn(0.18f, 0.65f)
                    } else 0.65f
                    val rawX = ((n.gridX + dx) * fitScaleX).dp.toPx()
                    val rawY = ((n.gridY + dy) * 0.65f).dp.toPx()
                    val px = (if (rawX.isFinite()) rawX else minX).coerceIn(minX, maxAllowedX)
                    val py = (if (rawY.isFinite()) rawY else minY).coerceIn(minY, maxAllowedY)
                    return Offset(px, py)
                }

                val nodesById = graph.nodes.associateBy { it.id }

                // Draw RGB (solid) & Key (dashed blue) connection lines
                graph.connections.forEach { conn ->
                    val startPt = if (conn.fromNodeId == "source") {
                        srcAnchor
                    } else {
                        val fn = nodesById[conn.fromNodeId] ?: return@forEach
                        val p = nodeTopLeftPx(fn)
                        val outY = if (conn.isKeyChannel) {
                            computeNodeKeyOutputYOffset(fn, ch)
                        } else {
                            val outs = computeNodeRgbOutputYOffsets(fn, ch)
                            outs.firstOrNull { it.first == conn.fromChannelSlot }?.second ?: outs.firstOrNull()?.second ?: (ch * 0.28f)
                        }
                        Offset(p.x + cw, p.y + outY)
                    }

                    val endPt = if (conn.toNodeId == "output") {
                        if (conn.isKeyChannel) alphaOutAnchor else outAnchor
                    } else {
                        val tn = nodesById[conn.toNodeId] ?: return@forEach
                        val p = nodeTopLeftPx(tn)
                        val inY = if (conn.isKeyChannel) {
                            val ins = computeNodeKeyInputYOffsets(graph, tn, ch)
                            ins.firstOrNull { it.first == conn.inputSlotIndex }?.second ?: ins.lastOrNull()?.second ?: (ch * 0.76f)
                        } else {
                            val ins = computeNodeRgbInputYOffsets(graph, tn, ch)
                            ins.firstOrNull { it.first == conn.inputSlotIndex }?.second ?: ins.lastOrNull()?.second ?: (ch * 0.28f)
                        }
                        Offset(p.x, p.y + inY)
                    }

                    drawLine(
                        color = if (conn.isKeyChannel) ResolveColors.ColorKeyPortBlue else Color(0xFF9EA0AA),
                        start = startPt,
                        end = endPt,
                        strokeWidth = 1.8f,
                        cap = StrokeCap.Round,
                        pathEffect = if (conn.isKeyChannel) keyDash else null
                    )
                }

                // Active interactive wire-drag preview line
                if (wireDragFromId != null) {
                    drawLine(
                        color = if (wireDragIsKey) ResolveColors.ColorKeyPortBlue else ResolveColors.ColorRgbPortGreen,
                        start = wireDragStartPx,
                        end = wireDragCurrentPx,
                        strokeWidth = 2.2f,
                        cap = StrokeCap.Round,
                        pathEffect = if (wireDragIsKey) keyDash else null
                    )
                }

                // Draw directional port shapes on every node:
                // - Triangles (▶) for ALL Left-side Input ports (Green RGB In, Blue Key In)
                // - Squares (■) for ALL Right-side Output ports (Green RGB Out, Blue Key Out)
                val portSz = 5.8.dp.toPx()
                fun drawInputTriangle(leftX: Float, centerY: Float, color: Color) {
                    val tri = Path().apply {
                        moveTo(leftX + 1f, centerY)
                        lineTo(leftX - portSz, centerY - portSz * 0.62f)
                        lineTo(leftX - portSz, centerY + portSz * 0.62f)
                        close()
                    }
                    drawPath(tri, color)
                }
                fun drawOutputSquare(rightX: Float, centerY: Float, color: Color) {
                    drawRect(
                        color = color,
                        topLeft = Offset(rightX, centerY - portSz * 0.5f),
                        size = Size(portSz, portSz)
                    )
                }

                graph.nodes.forEach { node ->
                    val p = nodeTopLeftPx(node)
                    computeNodeRgbInputYOffsets(graph, node, ch).forEach { (_, yOff) ->
                        drawInputTriangle(p.x, p.y + yOff, ResolveColors.ColorRgbPortGreen)
                    }
                    computeNodeKeyInputYOffsets(graph, node, ch).forEach { (_, yOff) ->
                        drawInputTriangle(p.x, p.y + yOff, ResolveColors.ColorKeyPortBlue)
                    }
                    computeNodeRgbOutputYOffsets(node, ch).forEach { (_, yOff) ->
                        drawOutputSquare(p.x + cw, p.y + yOff, ResolveColors.ColorRgbPortGreen)
                    }
                    drawOutputSquare(p.x + cw, p.y + computeNodeKeyOutputYOffset(node, ch), ResolveColors.ColorKeyPortBlue)
                }
            }

            // Node Thumbnail Cards (keyed by node.id, with pointerInput(Unit) + rememberUpdatedState!)
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val maxW = constraints.maxWidth.toFloat()
                val maxH = constraints.maxHeight.toFloat()
                val cwPx = with(density) { cardW.toPx() }
                val chPx = with(density) { cardH.toPx() }
                val maxCardGridX = (graph.nodes.maxOfOrNull { it.gridX } ?: 200f).coerceAtLeast(200f)

                graph.nodes.forEach { node ->
                    key(node.id) {
                        val latestNode by rememberUpdatedState(node)
                        val dx = if (draggingNodeId == node.id) dragDeltaDp.x else 0f
                        val dy = if (draggingNodeId == node.id) dragDeltaDp.y else 0f
                        val px = with(density) {
                            val minX = 24.dp.toPx()
                            val maxAllowedX = (maxW - cwPx - 26.dp.toPx()).coerceAtLeast(minX)
                            val fitScaleX = if ((maxCardGridX * 0.65f).dp.toPx() > maxAllowedX) {
                                (maxAllowedX / maxCardGridX.dp.toPx()).coerceIn(0.18f, 0.65f)
                            } else 0.65f
                            val rawX = ((node.gridX + dx) * fitScaleX).dp.toPx()
                            val clampedX = (if (rawX.isFinite()) rawX else minX).coerceIn(minX, maxAllowedX)
                            if (clampedX.isFinite()) clampedX.roundToInt() else 0
                        }
                        val py = with(density) {
                            val minY = 10.dp.toPx()
                            val maxAllowedY = (maxH - chPx - 12.dp.toPx()).coerceAtLeast(minY)
                            val rawY = ((node.gridY + dy) * 0.65f).dp.toPx()
                            val clampedY = (if (rawY.isFinite()) rawY else minY).coerceIn(minY, maxAllowedY)
                            if (clampedY.isFinite()) clampedY.roundToInt() else 0
                        }
                        val isSelected = node.id == graph.selectedNodeId
                        val isSpecialTile = node.type == ColorNodeType.PARALLEL_MIXER ||
                            node.type == ColorNodeType.LAYER_MIXER ||
                            node.type == ColorNodeType.SPLITTER_COMBINER ||
                            node.type == ColorNodeType.KEY_MIXER

                        val nodeCustomTint = resolveClipColorOrNull(node.nodeColor)
                        Column(
                            modifier = Modifier
                                .offset { IntOffset(px, py) }
                                .size(cardW, cardH)
                                .clip(RoundedCornerShape(if (node.type == ColorNodeType.PARALLEL_MIXER) 10.dp else 3.dp))
                                .background(ResolveColors.PanelHeaderBg)
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = when {
                                        isSelected -> ResolveColors.CoralRed
                                        nodeCustomTint != null -> nodeCustomTint
                                        node.sharedNodeId != null -> ResolveColors.ColorKeyPortBlue
                                        !node.enabled -> ResolveColors.TextDisabled
                                        else -> ResolveColors.SubtleBorder
                                    },
                                    shape = RoundedCornerShape(if (node.type == ColorNodeType.PARALLEL_MIXER) 10.dp else 3.dp)
                                )
                                .desktopContextMenu { tileLocalOffsetPx ->
                                    lastNodeRightClickNano = System.nanoTime()
                                    val curNode = latestNode
                                    latestOnMutateGraph(null) { it.copy(selectedNodeId = curNode.id) }
                                    contextMenuNodeId = curNode.id
                                    menuCursorOffset = Offset(px + tileLocalOffsetPx.x, py + tileLocalOffsetPx.y)
                                    contextMenuExpanded = true
                                }
                                .pointerInput(Unit) {
                                    var lastTapMs = 0L
                                    awaitEachGesture {
                                        val curNode = latestNode
                                        val firstEv = awaitPointerEvent()
                                        if (firstEv.buttons.isSecondaryPressed) {
                                            return@awaitEachGesture
                                        }
                                        val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                                        down.consume()
                                        val now = down.uptimeMillis
                                        if (now - lastTapMs in 1L..280L) {
                                            lastTapMs = 0L
                                            latestOnMutateGraph("Toggled Node ${curNode.nodeNumber}") { g ->
                                                g.copy(
                                                    selectedNodeId = curNode.id,
                                                    nodes = g.nodes.map { n -> if (n.id == curNode.id) n.copy(enabled = !n.enabled) else n }
                                                )
                                            }
                                            return@awaitEachGesture
                                        }
                                        lastTapMs = now
                                        latestOnMutateGraph(null) { it.copy(selectedNodeId = curNode.id) }
                                        var startedDrag = false
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val chEv = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                            if (!chEv.pressed) break
                                            val step = chEv.position - chEv.previousPosition
                                            if (!startedDrag && step.getDistance() > 1.5f) {
                                                startedDrag = true
                                                draggingNodeId = curNode.id
                                                dragDeltaDp = Offset.Zero
                                            }
                                            if (startedDrag && step.x.isFinite() && step.y.isFinite()) {
                                                chEv.consume()
                                                val ax = with(density) { (step.x / 0.65f).toDp().value }
                                                val ay = with(density) { (step.y / 0.65f).toDp().value }
                                                if (ax.isFinite() && ay.isFinite()) {
                                                    dragDeltaDp += Offset(ax, ay)
                                                }
                                            }
                                        }
                                        if (startedDrag) {
                                            val commit = dragDeltaDp
                                            draggingNodeId = null
                                            dragDeltaDp = Offset.Zero
                                            val newGridX = (curNode.gridX + commit.x).coerceIn(20f, 2400f)
                                            val newGridY = (curNode.gridY + commit.y).coerceIn(12f, 280f)
                                            latestOnMutateGraph(null) { g ->
                                                val moved = g.copy(
                                                    selectedNodeId = curNode.id,
                                                    nodes = g.nodes.map { n ->
                                                        if (n.id == curNode.id) n.copy(gridX = newGridX, gridY = newGridY) else n
                                                    }
                                                )
                                                // If dropped node was unhooked and lands onto an existing RGB pipe, auto-splice it!
                                                val hasIn = moved.connections.any { !it.isKeyChannel && it.toNodeId == curNode.id }
                                                val hasOut = moved.connections.any { !it.isKeyChannel && it.fromNodeId == curNode.id }
                                                if (!hasIn && !hasOut && curNode.type != ColorNodeType.KEY_MIXER) {
                                                    val dropCenter = with(density) {
                                                        Offset(((newGridX * 0.65f).dp.toPx()) + cwPx * 0.5f, ((newGridY * 0.65f).dp.toPx()) + chPx * 0.5f)
                                                    }
                                                    val nodesMap = moved.nodes.associateBy { it.id }
                                                    val srcPt = with(density) { Offset(12.dp.toPx(), maxH * 0.50f) }
                                                    val outPt = with(density) { Offset(maxW - 12.dp.toPx(), maxH * 0.50f) }
                                                    val hitPipe = moved.connections.firstOrNull { conn ->
                                                        if (conn.isKeyChannel) return@firstOrNull false
                                                        val a = if (conn.fromNodeId == "source") srcPt else {
                                                            val fn = nodesMap[conn.fromNodeId] ?: return@firstOrNull false
                                                            with(density) { Offset((fn.gridX * 0.65f).dp.toPx() + cwPx, (fn.gridY * 0.65f).dp.toPx() + chPx * 0.28f) }
                                                        }
                                                        val b = if (conn.toNodeId == "output") outPt else {
                                                            val tn = nodesMap[conn.toNodeId] ?: return@firstOrNull false
                                                            with(density) { Offset((tn.gridX * 0.65f).dp.toPx(), (tn.gridY * 0.65f).dp.toPx() + chPx * 0.28f) }
                                                        }
                                                        distancePointToSegmentColor(dropCenter, a, b) <= with(density) { 18.dp.toPx() }
                                                    }
                                                    if (hitPipe != null) {
                                                        ColorGraphMutations.spliceNodeOntoConnection(moved, curNode.id, hitPipe.id)
                                                    } else moved
                                                } else moved
                                            }
                                        }
                                    }
                                }
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .background(Color.Black),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isSpecialTile) {
                                    val tileLabel = when (node.type) {
                                        ColorNodeType.LAYER_MIXER -> "LAYER\n${node.layerCompositeMode.displayName.take(6)}"
                                        ColorNodeType.PARALLEL_MIXER -> "PARALLEL\nMIXER"
                                        ColorNodeType.SPLITTER_COMBINER -> "${node.label.ifEmpty { "SPLIT" }}\n${node.splitterMode.label}"
                                        ColorNodeType.KEY_MIXER -> "KEY MIX\n${node.keyMixerMode.label}"
                                        else -> node.label
                                    }
                                    Text(
                                        text = tileLabel,
                                        fontSize = 7.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (node.type == ColorNodeType.KEY_MIXER) ResolveColors.ColorKeyPortBlue else ResolveColors.ColorRgbPortGreen
                                    )
                                } else {
                                    Image(
                                        bitmap = nodeThumbBitmaps[node.id] ?: miniThumbBitmap,
                                        contentDescription = "Node ${node.nodeNumber}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                        alpha = if (node.enabled && !graph.bypassAllGrades) 1f else 0.3f
                                    )
                                }
                                if (node.label.isNotBlank() && !isSpecialTile) {
                                    Text(
                                        text = node.label,
                                        fontSize = 7.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .fillMaxWidth()
                                            .background(Color(0xAA101014))
                                            .padding(horizontal = 3.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(15.dp)
                                    .background(nodeCustomTint?.copy(alpha = 0.26f) ?: ResolveColors.SubToolbarBg)
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (node.isLocked) "🔒%02d".format(node.nodeNumber) else "%02d".format(node.nodeNumber),
                                    fontSize = 8.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (node.enabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled
                                )
                                val badge = when {
                                    node.sharedNodeId != null -> "SHR"
                                    node.nodeCacheMode == "On" -> "CCH"
                                    node.cst.enabled -> "CST"
                                    node.nodeEffects.any { it.enabled } -> "FX"
                                    node.nodeColorSpace != ResolveColorSpace.USE_TIMELINE -> node.nodeColorSpace.name.take(3)
                                    node.lutName.isNotEmpty() -> "LUT"
                                    node.powerWindow.enabled || node.extraPowerWindows.any { it.enabled } -> "WIN"
                                    node.qualifier.enabled -> node.qualifier.mode.label
                                    !node.enableChannel1 || !node.enableChannel2 || !node.enableChannel3 -> {
                                        buildString {
                                            if (node.enableChannel1) append("1")
                                            if (node.enableChannel2) append("2")
                                            if (node.enableChannel3) append("3")
                                        }
                                    }
                                    node.type == ColorNodeType.OUTSIDE_NODE -> "OUT"
                                    else -> node.label.take(3)
                                }
                                if (badge.isNotEmpty()) {
                                    Text(
                                        text = badge,
                                        fontSize = 8.sp,
                                        color = if (node.nodeCacheMode == "On") ResolveColors.CoralRed else ResolveColors.FairlightEqCyan,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Cursor-Anchored Context Menu (Canvas vs. Color Node Tile)
            val targetNode = contextMenuNodeId?.let { cid -> graph.nodes.firstOrNull { it.id == cid } }
            val allLutNames = remember(customLutNames) { (BuiltInLuts.catalog.keys + customLutNames).distinct() }
            val contextMenuEntries = buildColorNodeContextMenuEntries(
                graph = graph,
                targetNode = targetNode,
                allLutNames = allLutNames,
                sharedNodes = sharedNodes,
                onSaveSharedNode = onSaveSharedNode,
                onApplyClipsPrior = onApplyClipsPrior,
                onGenerateCubeLut = onGenerateCubeLut,
                onStartRenameNode = { n ->
                    renamingNode = n
                    renameLabelDraft = n.label
                },
                onMutateGraph = onMutateGraph
            )

            ResolveCursorContextMenu(
                expanded = contextMenuExpanded,
                cursorOffsetPx = menuCursorOffset,
                onDismissRequest = { contextMenuExpanded = false },
                items = contextMenuEntries
            )

            renamingNode?.let { nodeToRename ->
                AlertDialog(
                    onDismissRequest = { renamingNode = null },
                    containerColor = ResolveColors.ElevatedCardBg,
                    title = {
                        Text(
                            text = "Node Label (Node %02d)".format(nodeToRename.nodeNumber),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary
                        )
                    },
                    text = {
                        ResolveTextField(
                            value = renameLabelDraft,
                            onValueChange = { renameLabelDraft = it },
                            placeholder = "Label",
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val cleanLabel = renameLabelDraft.trim()
                                renamingNode = null
                                onMutateGraph(
                                    if (cleanLabel.isEmpty()) "Cleared Node ${nodeToRename.nodeNumber} Label"
                                    else "Labeled Node ${nodeToRename.nodeNumber}: $cleanLabel"
                                ) { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == nodeToRename.id) n.copy(label = cleanLabel) else n
                                    })
                                }
                            }
                        ) {
                            Text("Save", color = ResolveColors.CoralRed)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { renamingNode = null }) {
                            Text("Cancel", color = ResolveColors.TextSecondary)
                        }
                    }
                )
            }
        }
    }
}

@Composable
internal fun NodeToolbarChip(
    label: String,
    accent: Color = ResolveColors.TextSecondary,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .height(20.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(ResolveColors.SubToolbarBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, fontSize = 9.sp, fontWeight = FontWeight.Medium, color = accent, maxLines = 1)
    }
}

