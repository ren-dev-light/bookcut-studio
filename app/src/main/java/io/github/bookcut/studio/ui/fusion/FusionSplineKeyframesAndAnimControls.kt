/**
 * VFX Cubic Bezier Spline Editor, Dope-Sheet Keyframes Timeline & Animated Inspector Controls (`ui.fusion`).
 *
 * Houses `FusionSplineEditorPanel` (multi-curve cubic Bezier spline graph with Zoom-to-Fit, Smooth/Linear/Step
 * tangents, draggable keyframe points & tangent handles), `FusionKeyframesPanel` dope-sheet track bars,
 * `FusionClipsStrip`, `FusionMetadataCard`, `CompositionLocal` animation bindings, `FusionAnimatedSlider`
 * with live keyframe diamonds and expression/modifier badges, procedural `FusionAnimCurvesModifierCard`,
 * and snapshot serialization helpers (`captureFullFusionNodeSnapshot` / `restoreFullFusionNodeSnapshot`) for
 * multi-version (`V1..V6`) node states.
 *
 * 日本語 (Japanese):
 * BookCut Studio VFX 3次ベジェ・スプラインエディタ、ドープシート・キーフレームパネル、およびアニメーションUI部品 (`ui.fusion`)。
 * 複数パラメータ曲線の同時表示・タンジェント補間切替（Smooth / Linear / Step）・制御点ドラッグ編集を行う
 * `FusionSplineEditorPanel`、ノード別キーフレーム帯を並べる `FusionKeyframesPanel`、アニメーション対応スライダー
 * `FusionAnimatedSlider`、プロシージャル波形モディファイア `FusionAnimCurvesModifierCard`、および `V1..V6` バージョン保存用の
 * ノード全状態スナップショット関数群を提供します。
 */
package io.github.bookcut.studio.ui.fusion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// =========================================================================
// INTERACTIVE SPLINE EDITOR & KEYFRAMES PANELS
// =========================================================================

/**
 * Multi-parameter cubic Bezier animation curve editor with Zoom-to-Fit, Smooth/Linear/Step tangents, and draggable control handles.
 * 日本語: 複数パラメータの3次ベジェ曲線を同時編集し、Smooth／Linear／Step補間切替やハンドル操作を行えるスプラインエディタ。
 */
@Composable
internal fun FusionSplineEditorPanel(
    composition: FusionComposition,
    currentFrame: Long,
    durationFrames: Long,
    onUpdateNode: (FusionNode) -> Unit,
    onSeekLocalFrame: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedNode = composition.nodes.firstOrNull { it.id == composition.selectedNodeId }
        ?: composition.nodes.firstOrNull { it.keyframes.isNotEmpty() }

    val animatedParams = remember(selectedNode?.keyframes) {
        selectedNode?.keyframes?.filter { it.value.isNotEmpty() }?.keys?.toList().orEmpty()
    }
    var activeParam by remember(selectedNode?.id, animatedParams) {
        mutableStateOf(animatedParams.firstOrNull() ?: "blend")
    }
    val keyframes = selectedNode?.keyframes?.get(activeParam).orEmpty().sortedBy { it.frameOffset }
    val isLoop = (selectedNode?.extraParams?.get("splineLoop") ?: 0f) > 0.5f

    val minVal = remember(keyframes) { (keyframes.minOfOrNull { it.value } ?: 0f) - 0.15f }
    val maxVal = remember(keyframes) { (keyframes.maxOfOrNull { it.value } ?: 1f) + 0.15f }
    var zoomFitRange by remember(minVal, maxVal) { mutableStateOf(minVal to max(minVal + 0.2f, maxVal)) }

    val latestNode by rememberUpdatedState(selectedNode)
    val latestParam by rememberUpdatedState(activeParam)
    val latestKfs by rememberUpdatedState(keyframes)
    val latestRange by rememberUpdatedState(zoomFitRange)
    val latestDur by rememberUpdatedState(durationFrames)
    val latestOnUpdate by rememberUpdatedState(onUpdateNode)
    val latestOnSeek by rememberUpdatedState(onSeekLocalFrame)

    var splineMenuOpen by remember { mutableStateOf(false) }
    var splineMenuOffset by remember { mutableStateOf(Offset.Zero) }

    fun setAllInterpolation(mode: String) {
        val n = latestNode ?: return
        val cur = n.keyframes[latestParam]?.takeIf { it.isNotEmpty() } ?: return
        val next = cur.map {
            if (mode == "Smooth") it.copy(interpolation = "Smooth")
            else it.copy(interpolation = mode, handleInX = -4f, handleInY = 0f, handleOutX = 4f, handleOutY = 0f)
        }
        val m = n.keyframes.toMutableMap()
        m[latestParam] = next
        latestOnUpdate(n.copy(keyframes = m))
    }

    Column(modifier = modifier.background(ResolveColors.SubToolbarBg)) {
        ResolvePanelHeader(
            title = "Spline",
            subtitle = selectedNode?.let { "${it.name}.$activeParam" } ?: "Click ◆ on any Inspector slider to animate"
        ) {
            Text(
                text = "Zoom Fit",
                fontSize = 9.5.sp,
                color = ResolveColors.TextSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.ElevatedCardBg)
                    .clickable { zoomFitRange = minVal to max(minVal + 0.2f, maxVal) }
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }

        if (animatedParams.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                animatedParams.forEach { p ->
                    ViewerTinyToggleChip(p, p == activeParam) { activeParam = p }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF1C1C20))
                .desktopContextMenu { offsetPx ->
                    splineMenuOffset = offsetPx
                    splineMenuOpen = true
                }
                .padding(8.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val maxF = (latestDur - 1L).coerceAtLeast(1L).toFloat()
                        val (vLo, vHi) = latestRange
                        val vSpan = (vHi - vLo).coerceAtLeast(0.001f)

                        fun kfToOffset(kf: KeyframePoint): Offset = Offset(
                            x = (kf.frameOffset.toFloat() / maxF) * w,
                            y = (1f - (kf.value - vLo) / vSpan) * h
                        )
                        fun handleOutOffset(kf: KeyframePoint): Offset {
                            val base = kfToOffset(kf)
                            return Offset(
                                x = base.x + (kf.handleOutX / maxF) * w * 2f,
                                y = base.y - (kf.handleOutY / vSpan) * h
                            )
                        }
                        fun handleInOffset(kf: KeyframePoint): Offset {
                            val base = kfToOffset(kf)
                            return Offset(
                                x = base.x + (kf.handleInX / maxF) * w * 2f,
                                y = base.y - (kf.handleInY / vSpan) * h
                            )
                        }

                        val hitR = 12.dp.toPx()
                        val kfs = latestKfs
                        var dragKfIdx = -1
                        var dragKind = 0 // 0=point, 1=handleOut, 2=handleIn
                        for ((i, kf) in kfs.withIndex()) {
                            if ((kfToOffset(kf) - down.position).getDistance() <= hitR) {
                                dragKfIdx = i; dragKind = 0; break
                            }
                            if (kf.interpolation.equals("Smooth", ignoreCase = true)) {
                                if ((handleOutOffset(kf) - down.position).getDistance() <= hitR) {
                                    dragKfIdx = i; dragKind = 1; break
                                }
                                if ((handleInOffset(kf) - down.position).getDistance() <= hitR) {
                                    dragKfIdx = i; dragKind = 2; break
                                }
                            }
                        }

                        down.consume()
                        if (dragKfIdx < 0) {
                            val f = ((down.position.x / w).coerceIn(0f, 1f) * maxF).roundToInt().toLong()
                            latestOnSeek(f)
                        }

                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            ch.consume()
                            val n = latestNode
                            if (dragKfIdx >= 0 && n != null && dragKfIdx in latestKfs.indices) {
                                val list = latestKfs.toMutableList()
                                val target = list[dragKfIdx]
                                val (curLo, curHi) = latestRange
                                val curSpan = (curHi - curLo).coerceAtLeast(0.001f)
                                val newV = curLo + (1f - (ch.position.y / h).coerceIn(0f, 1f)) * curSpan
                                val newF = ((ch.position.x / w).coerceIn(0f, 1f) * maxF).roundToInt().toLong()
                                val baseX = (target.frameOffset.toFloat() / maxF) * w
                                val rawHandleDxFrames = ((ch.position.x - baseX) / (w * 2f).coerceAtLeast(1f)) * maxF
                                list[dragKfIdx] = when (dragKind) {
                                    1 -> target.copy(
                                        interpolation = "Smooth",
                                        handleOutX = rawHandleDxFrames.coerceIn(0.25f, maxF),
                                        handleOutY = newV - target.value
                                    )
                                    2 -> target.copy(
                                        interpolation = "Smooth",
                                        handleInX = rawHandleDxFrames.coerceIn(-maxF, -0.25f),
                                        handleInY = newV - target.value
                                    )
                                    else -> target.copy(frameOffset = newF, value = newV)
                                }
                                val m = n.keyframes.toMutableMap()
                                m[latestParam] = list.sortedBy { it.frameOffset }
                                latestOnUpdate(n.copy(keyframes = m))
                            } else {
                                val f = ((ch.position.x / w).coerceIn(0f, 1f) * maxF).roundToInt().toLong()
                                latestOnSeek(f)
                            }
                        }
                    }
                }
        ) {
            val textMeasurer = rememberTextMeasurer()
            Canvas(modifier = Modifier.fillMaxSize()) {
                val (vLo, vHi) = zoomFitRange
                val vSpan = (vHi - vLo).coerceAtLeast(0.001f)
                val maxF = (durationFrames - 1L).coerceAtLeast(1L).toFloat()

                for (r in 0..4) {
                    val y = (r / 4f) * size.height
                    drawLine(Color(0xFF292A30), Offset(0f, y), Offset(size.width, y), 1f)
                    val labelV = vHi - (r / 4f) * vSpan
                    safeDrawText(
                        textMeasurer = textMeasurer,
                        text = String.format(Locale.US, "%.2f", labelV),
                        topLeft = Offset(2f, (y - 10f).coerceAtLeast(0f)),
                        style = TextStyle(fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                    )
                }
                for (c in 0..6) {
                    val x = (c / 6f) * size.width
                    drawLine(Color(0xFF292A30), Offset(x, 0f), Offset(x, size.height), 1f)
                }

                if (keyframes.isNotEmpty()) {
                    val path = Path()
                    val steps = max(48, size.width.toInt() / 3)
                    for (s in 0..steps) {
                        val frac = s.toFloat() / steps
                        val f = (frac * maxF).roundToInt().toLong()
                        val v = FusionFlowEngine.evaluateKeyframeList(keyframes, f, loop = isLoop)
                        val px = frac * size.width
                        val py = ((1f - (v - vLo) / vSpan) * size.height).coerceIn(0f, size.height)
                        if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, ResolveColors.CoralRed, style = Stroke(width = 2f))

                    keyframes.forEach { kf ->
                        val kx = (kf.frameOffset.toFloat() / maxF) * size.width
                        val ky = ((1f - (kf.value - vLo) / vSpan) * size.height).coerceIn(0f, size.height)
                        val kp = Offset(kx, ky)
                        if (kf.interpolation.equals("Smooth", ignoreCase = true)) {
                            val hOut = Offset(kx + (kf.handleOutX / maxF) * size.width * 2f, ky - (kf.handleOutY / vSpan) * size.height)
                            val hIn = Offset(kx + (kf.handleInX / maxF) * size.width * 2f, ky - (kf.handleInY / vSpan) * size.height)
                            drawLine(ResolveColors.FusionPipeYellowBg.copy(alpha = 0.7f), hIn, hOut, 1.2f)
                            drawCircle(ResolveColors.FusionPipeYellowBg, 3.5.dp.toPx(), hOut)
                            drawCircle(ResolveColors.FusionPipeYellowBg, 3.5.dp.toPx(), hIn)
                        }
                        drawRect(Color.White, Offset(kp.x - 4f, kp.y - 4f), Size(8f, 8f))
                    }
                } else {
                    safeDrawText(
                        textMeasurer = textMeasurer,
                        text = "No Keyframes on ${selectedNode?.name ?: "Node"} — click ◆ in Inspector to record",
                        topLeft = Offset(24f, size.height * 0.45f),
                        style = TextStyle(fontSize = 10.sp, color = ResolveColors.TextMuted)
                    )
                }

                val px = (currentFrame.toFloat() / maxF) * size.width
                drawLine(ResolveColors.CoralRed.copy(alpha = 0.75f), Offset(px, 0f), Offset(px, size.height), 1.5f)
            }

            val curInterp = keyframes.firstOrNull()?.interpolation
            ResolveCursorContextMenu(
                expanded = splineMenuOpen,
                cursorOffsetPx = splineMenuOffset,
                onDismissRequest = { splineMenuOpen = false },
                items = listOf(
                    ResolveContextMenuEntry(
                        label = "Smooth",
                        shortcut = "Shift+S",
                        enabled = keyframes.isNotEmpty(),
                        isChecked = curInterp?.equals("Smooth", ignoreCase = true) == true,
                        onClick = { setAllInterpolation("Smooth") }
                    ),
                    ResolveContextMenuEntry(
                        label = "Linear",
                        shortcut = "Shift+L",
                        enabled = keyframes.isNotEmpty(),
                        isChecked = curInterp?.equals("Linear", ignoreCase = true) == true,
                        onClick = { setAllInterpolation("Linear") }
                    ),
                    ResolveContextMenuEntry(
                        label = "Step In",
                        shortcut = "Shift+I",
                        enabled = keyframes.isNotEmpty(),
                        isChecked = curInterp?.equals("StepIn", ignoreCase = true) == true,
                        onClick = { setAllInterpolation("StepIn") }
                    ),
                    ResolveContextMenuEntry(
                        label = "Step Out",
                        shortcut = "Shift+O",
                        enabled = keyframes.isNotEmpty(),
                        isChecked = curInterp?.equals("StepOut", ignoreCase = true) == true ||
                            curInterp?.equals("Step", ignoreCase = true) == true,
                        isDividerAfter = true,
                        onClick = { setAllInterpolation("StepOut") }
                    ),
                    ResolveContextMenuEntry(
                        label = "Frame All",
                        shortcut = "Ctrl+F",
                        onClick = { zoomFitRange = minVal to max(minVal + 0.2f, maxVal) }
                    )
                )
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("Smooth", "Linear", "Step").forEach { m ->
                val active = keyframes.firstOrNull()?.interpolation?.equals(m, ignoreCase = true) == true
                Text(
                    text = m,
                    fontSize = 10.sp,
                    color = if (active) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                    modifier = Modifier.clickable { setAllInterpolation(m) }
                )
            }
            Text(
                text = "Loop",
                fontSize = 10.sp,
                color = if (isLoop) ResolveColors.FusionPipeYellowBg else ResolveColors.TextMuted,
                modifier = Modifier.clickable {
                    selectedNode?.let { n ->
                        val nextExtra = n.extraParams.toMutableMap()
                        nextExtra["splineLoop"] = if (isLoop) 0f else 1f
                        onUpdateNode(n.copy(extraParams = nextExtra))
                    }
                }
            )
            Spacer(Modifier.weight(1f))
            Text("Time: $currentFrame", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary)
        }
    }
}

/**
 * Dope-sheet keyframe timeline displaying per-node duration bars and draggable keyframe diamonds synchronized with the composition playhead.
 * 日本語: ノードごとの有効区間バーとキーフレームダイヤモンドをタイムライン形式で一覧・移動できるドープシートパネル。
 */
@Composable
internal fun FusionKeyframesPanel(
    composition: FusionComposition,
    clipName: String,
    currentFrame: Long,
    durationFrames: Long,
    onSelectNode: (String) -> Unit,
    onUpdateNode: (FusionNode) -> Unit,
    onSeekLocalFrame: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestDur by rememberUpdatedState(durationFrames)
    val latestOnSeek by rememberUpdatedState(onSeekLocalFrame)
    val latestOnUpdate by rememberUpdatedState(onUpdateNode)

    Column(modifier = modifier.background(ResolveColors.SubToolbarBg)) {
        ResolvePanelHeader(title = "Keyframes", subtitle = "0 .. ${durationFrames - 1} (Drag bars or ◆)")
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(composition.nodes, key = { idx, node -> "${idx}_${node.id}" }) { _, node ->
                val latestNode by rememberUpdatedState(node)
                val selected = node.id == composition.selectedNodeId
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .clickable { onSelectNode(node.id) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = node.name,
                            fontSize = 10.sp,
                            color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(86.dp)
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color(0xFF1A1B1F))
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val maxF = (latestDur - 1L).coerceAtLeast(1L).toFloat()
                                        val allKfs = latestNode.keyframes.entries.flatMap { (p, list) ->
                                            list.map { p to it }
                                        }
                                        val hitKf = allKfs.firstOrNull { (_, kf) ->
                                            val kx = (kf.frameOffset.toFloat() / maxF) * w
                                            abs(kx - down.position.x) <= 10.dp.toPx()
                                        }
                                        down.consume()
                                        val startX = down.position.x
                                        val startOffset = latestNode.inFrameOffset
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!ch.pressed) break
                                            ch.consume()
                                            if (hitKf != null) {
                                                val newF = ((ch.position.x / w).coerceIn(0f, 1f) * maxF).roundToInt().toLong()
                                                val (pName, origKf) = hitKf
                                                val curList = latestNode.keyframes[pName].orEmpty().map {
                                                    if (it.frameOffset == origKf.frameOffset && abs(it.value - origKf.value) < 1e-5f) it.copy(frameOffset = newF) else it
                                                }.sortedBy { it.frameOffset }
                                                val m = latestNode.keyframes.toMutableMap()
                                                m[pName] = curList
                                                latestOnUpdate(latestNode.copy(keyframes = m))
                                            } else {
                                                val dFrames = (((ch.position.x - startX) / w) * maxF).roundToInt().toLong()
                                                if (abs(dFrames) > 0L) {
                                                    val nextIn = (startOffset + dFrames).coerceIn(0L, (latestDur - 2L).coerceAtLeast(0L))
                                                    latestOnUpdate(latestNode.copy(inFrameOffset = nextIn))
                                                } else {
                                                    val f = ((ch.position.x / w).coerceIn(0f, 1f) * maxF).roundToInt().toLong()
                                                    latestOnSeek(f)
                                                }
                                            }
                                        }
                                    }
                                }
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val maxF = (durationFrames - 1L).coerceAtLeast(1L).toFloat()
                                val barStartX = (node.inFrameOffset.toFloat() / maxF) * size.width
                                val barEndX = ((durationFrames - 1L - (node.outFrameOffset ?: 0L)).coerceAtLeast(1L).toFloat() / maxF) * size.width
                                drawRect(
                                    color = ResolveColors.VideoTrackBar.copy(alpha = if (selected) 0.88f else 0.55f),
                                    topLeft = Offset(barStartX, 2f),
                                    size = Size((barEndX - barStartX).coerceAtLeast(8f), size.height - 4f)
                                )
                                node.keyframes.values.flatten().forEach { kf ->
                                    val kx = (kf.frameOffset.coerceIn(0L, durationFrames - 1L).toFloat() / maxF) * size.width
                                    val cy = size.height * 0.5f
                                    val p = Path().apply {
                                        moveTo(kx, cy - 5f); lineTo(kx + 5f, cy); lineTo(kx, cy + 5f); lineTo(kx - 5f, cy); close()
                                    }
                                    drawPath(p, Color.White)
                                }
                                val playX = (currentFrame.toFloat() / maxF) * size.width
                                drawLine(ResolveColors.CoralRed, Offset(playX, 0f), Offset(playX, size.height), 1.5f)
                            }
                            if (node.type == FusionNodeType.MEDIA_IN) {
                                Text(
                                    text = clipName,
                                    fontSize = 9.sp,
                                    color = Color.White,
                                    maxLines = 1,
                                    modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            Text("Frame $currentFrame", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
        }
    }
}

@Composable
internal fun FusionClipsStrip(
    clips: List<TimelineClip>,
    project: ResolveProject,
    activeClipId: String?,
    onSelectClip: (TimelineClip) -> Unit
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .height(82.dp)
            .background(ResolveColors.SubToolbarBg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(clips, key = { idx, c -> "${idx}_${c.id}" }) { idx, clip ->
            val selected = clip.id == activeClipId
            val clipMedia = project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
            val thumb = RealMediaDecoder.rememberMediaThumbnailBitmap(
                item = clipMedia,
                frameIndex = clip.sourceStartFrame,
                width = 96,
                height = 54
            )
            Column(
                modifier = Modifier
                    .width(104.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.PanelBodyBg)
                    .border(if (selected) 1.5.dp else 0.5.dp, if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable { onSelectClip(clip) }
                    .padding(3.dp)
            ) {
                Text(
                    text = "%02d  V%d".format(idx + 1, clip.trackIndex),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextSecondary
                )
                Image(
                    bitmap = thumb,
                    contentDescription = clip.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

@Composable
internal fun FusionMetadataCard(
    clip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    projW: Int,
    projH: Int,
    nodeCount: Int
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ResolveColors.PanelBodyBg)
            .padding(bottom = 8.dp)
    ) {
        ResolvePanelHeader(title = "Metadata", subtitle = "Node float32")
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text("Clip: ${clip?.name ?: "None"}", fontSize = 11.sp, color = ResolveColors.TextPrimary)
            Text("Resolution: ${projW}x${projH} (32-bit float RGBA)", fontSize = 10.sp, color = ResolveColors.TextSecondary)
            Text("Codec: ${mediaItem?.videoCodec ?: "H.264 High L4.0"}", fontSize = 10.sp, color = ResolveColors.TextMuted)
            Text("Active Flow Nodes: $nodeCount", fontSize = 10.sp, color = ResolveColors.TextMuted)
        }
    }
}

// =========================================================================
// DYNAMIC NODE INSPECTOR WITH KEYFRAME DIAMONDS, `=` EXPRESSIONS & V1..V6
// =========================================================================

internal fun applyAnimatedParamEdit(
    node: FusionNode,
    paramName: String,
    newValue: Float,
    localFrame: Long,
    setter: (FusionNode, Float) -> FusionNode
): FusionNode {
    val baseUpdated = setter(node, newValue)
    val existing = baseUpdated.keyframes[paramName]
    if (existing.isNullOrEmpty()) return baseUpdated
    val replaced = if (existing.any { it.frameOffset == localFrame }) {
        existing.map { if (it.frameOffset == localFrame) it.copy(value = newValue) else it }
    } else {
        (existing + KeyframePoint(frameOffset = localFrame, value = newValue, interpolation = "Smooth")).sortedBy { it.frameOffset }
    }
    val nextMap = baseUpdated.keyframes.toMutableMap()
    nextMap[paramName] = replaced
    return baseUpdated.copy(keyframes = nextMap)
}

internal val LocalFusionClipDuration = compositionLocalOf { 120L }
internal val LocalFusionOpenModifiersTab = compositionLocalOf<((String) -> Unit)?> { null }

internal fun defaultAnimCurveSpecForParam(
    paramName: String,
    defaultValue: Float,
    valueRange: ClosedFloatingPointRange<Float>
): AnimCurveModifierSpec {
    return when (paramName) {
        "size", "sizeY" -> AnimCurveModifierSpec(
            source = AnimCurveSource.DURATION,
            curveType = AnimCurveType.EASING,
            easeIn = AnimEasePreset.NONE,
            easeOut = AnimEasePreset.BACK,
            offset = 0.0f,
            scale = defaultValue.coerceAtLeast(1f)
        )
        "textWriteOnEnd", "blend" -> AnimCurveModifierSpec(
            source = AnimCurveSource.DURATION,
            curveType = AnimCurveType.EASING,
            easeIn = AnimEasePreset.NONE,
            easeOut = AnimEasePreset.CUBIC,
            offset = 0f,
            scale = 1f,
            clipLow = true,
            clipHigh = true
        )
        else -> {
            val lo = valueRange.start.takeIf { it.isFinite() } ?: 0f
            val hi = valueRange.endInclusive.takeIf { it.isFinite() } ?: 1f
            val sc = if (abs(defaultValue) > 0.001f) defaultValue else (hi - lo).coerceIn(0.1f, 10f)
            AnimCurveModifierSpec(
                source = AnimCurveSource.DURATION,
                curveType = AnimCurveType.EASING,
                easeIn = AnimEasePreset.NONE,
                easeOut = AnimEasePreset.CUBIC,
                offset = lo.coerceIn(-1f, 0f),
                scale = sc
            )
        }
    }
}

/**
 * Keyframe-aware parameter slider with diamond keyframe toggle, prev/next keyframe jump, expression input, and procedural modifier attachment.
 * 日本語: キーフレーム追加／削除ダイヤモンド・前後キーフレーム移動・エクスプレッション入力・モディファイア接続を備えたアニメーション対応スライダー。
 */
@Composable
internal fun FusionAnimatedSlider(
    node: FusionNode,
    paramName: String,
    label: String,
    baseValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    defaultValue: Float,
    localFrame: Long,
    decimals: Int = 2,
    onUpdateNode: (FusionNode) -> Unit,
    setter: (FusionNode, Float) -> FusionNode
) {
    val clipDuration = LocalFusionClipDuration.current
    val openModifiersTab = LocalFusionOpenModifiersTab.current
    val kfs = node.keyframes[paramName]
    val isKeyframed = !kfs.isNullOrEmpty()
    val isAtKf = kfs?.any { it.frameOffset == localFrame } == true
    val expr = node.expressions[paramName]
    val hasAnimCurve = node.animCurves.containsKey(paramName)
    var showExprBox by remember(node.id, paramName, !expr.isNullOrBlank()) {
        mutableStateOf(!expr.isNullOrBlank())
    }
    var sliderContextOpen by remember { mutableStateOf(false) }
    var sliderContextOffset by remember { mutableStateOf(Offset.Zero) }

    val effectiveVal = FusionFlowEngine.evaluateAnimatedParam(
        node = node,
        paramName = paramName,
        baseValue = baseValue,
        frameIndex = localFrame,
        totalDurationFrames = clipDuration
    )

    fun toggleOrAttachAnimCurves(openEditor: Boolean) {
        val nextMap = node.animCurves.toMutableMap()
        if (hasAnimCurve && !openEditor) {
            nextMap.remove(paramName)
            onUpdateNode(node.copy(animCurves = nextMap))
        } else {
            if (!hasAnimCurve) {
                nextMap[paramName] = defaultAnimCurveSpecForParam(paramName, defaultValue, valueRange)
                onUpdateNode(node.copy(animCurves = nextMap))
            }
            openModifiersTab?.invoke(paramName)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .desktopContextMenu { offsetPx ->
                    sliderContextOffset = offsetPx
                    sliderContextOpen = true
                }
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    ResolveParameterSlider(
                        label = label,
                        value = effectiveVal,
                        valueRange = valueRange,
                        onValueChange = { next ->
                            onUpdateNode(applyAnimatedParamEdit(node, paramName, next, localFrame, setter))
                        },
                        defaultValue = defaultValue,
                        decimals = decimals,
                        isKeyframed = isKeyframed || hasAnimCurve,
                        isAtKeyframe = isAtKf,
                        onToggleKeyframe = {
                            val m = node.keyframes.toMutableMap()
                            val list = m[paramName].orEmpty()
                            val baseUpdated = if (isAtKf) {
                                val filtered = list.filterNot { it.frameOffset == localFrame }
                                if (filtered.isEmpty()) m.remove(paramName) else m[paramName] = filtered
                                node
                            } else {
                                m[paramName] = (list + KeyframePoint(localFrame, effectiveVal, "Smooth")).sortedBy { it.frameOffset }
                                setter(node, effectiveVal)
                            }
                            onUpdateNode(baseUpdated.copy(keyframes = m))
                        }
                    )
                }
                Spacer(Modifier.width(2.dp))
                ResolvePlainTooltip(
                    tooltip = if (hasAnimCurve) {
                        rStr("Anim Curves active (Click to edit in Modifiers)", "Anim Curves有効 (クリックでモディファイア編集)")
                    } else {
                        rStr("Modify With: Anim Curves", "モディファイア追加: Anim Curves")
                    }
                ) {
                    Text(
                        text = "AC",
                        fontSize = 8.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = if (hasAnimCurve) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (hasAnimCurve) ResolveColors.FairlightEqCyan.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable {
                                if (hasAnimCurve) {
                                    openModifiersTab?.invoke(paramName)
                                } else {
                                    toggleOrAttachAnimCurves(openEditor = true)
                                }
                            }
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    )
                }
                Spacer(Modifier.width(2.dp))
                Text(
                    text = "=",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = if (!expr.isNullOrBlank()) ResolveColors.FusionPortGreenFg else ResolveColors.TextMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (showExprBox) ResolveColors.ElevatedCardBg else Color.Transparent)
                        .clickable {
                            if (showExprBox && !expr.isNullOrBlank()) {
                                val nextExprs = node.expressions.toMutableMap()
                                nextExprs.remove(paramName)
                                onUpdateNode(node.copy(expressions = nextExprs))
                                showExprBox = false
                            } else {
                                showExprBox = !showExprBox
                            }
                        }
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                )
            }

            ResolveCursorContextMenu(
                expanded = sliderContextOpen,
                cursorOffsetPx = sliderContextOffset,
                onDismissRequest = { sliderContextOpen = false },
                items = buildList {
                    add(
                        ResolveContextMenuEntry(
                            label = rStr("Modify With", "モディファイアで変更"),
                            children = listOf(
                                ResolveContextMenuEntry(
                                    label = "Anim Curves",
                                    isChecked = hasAnimCurve,
                                    onClick = { toggleOrAttachAnimCurves(openEditor = true) }
                                ),
                                ResolveContextMenuEntry(
                                    label = rStr("Expression (=)", "エクスプレッション (=)"),
                                    isChecked = !expr.isNullOrBlank(),
                                    onClick = { showExprBox = true }
                                )
                            )
                        )
                    )
                    if (hasAnimCurve) {
                        add(
                            ResolveContextMenuEntry(
                                label = rStr("Remove Anim Curves", "Anim Curvesを削除"),
                                onClick = { toggleOrAttachAnimCurves(openEditor = false) }
                            )
                        )
                    }
                    add(
                        ResolveContextMenuEntry(
                            label = rStr("Reset to Default", "デフォルトにリセット"),
                            onClick = { onUpdateNode(setter(node, defaultValue)) }
                        )
                    )
                }
            )
        }
        if (showExprBox) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("=", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.FusionPortGreenFg)
                ResolveTextField(
                    value = expr ?: "",
                    onValueChange = { txt ->
                        val nextExprs = node.expressions.toMutableMap()
                        if (txt.isBlank()) nextExprs.remove(paramName) else nextExprs[paramName] = txt
                        onUpdateNode(node.copy(expressions = nextExprs))
                    },
                    placeholder = "sin(time*0.1)*0.2 + 0.5  |  Shake(-0.05,0.05)  |  Perturb(1.0)",
                    monospace = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun FusionExtraParamSlider(
    node: FusionNode,
    key: String,
    label: String,
    defaultVal: Float,
    range: ClosedFloatingPointRange<Float>,
    localFrame: Long,
    decimals: Int = 2,
    onUpdateNode: (FusionNode) -> Unit
) {
    FusionAnimatedSlider(
        node = node,
        paramName = key,
        label = label,
        baseValue = node.extraParams[key] ?: defaultVal,
        valueRange = range,
        defaultValue = defaultVal,
        localFrame = localFrame,
        decimals = decimals,
        onUpdateNode = onUpdateNode
    ) { n, v ->
        val m = n.extraParams.toMutableMap()
        m[key] = v
        n.copy(extraParams = m)
    }
}

/**
 * Procedural animation modifier card (`Linear`, `EaseIn`, `EaseOut`, `EaseInOut`, `Sine`, `Bounce`, `Elastic`) driving node parameters over time.
 * 日本語: イージングや正弦波・バウンス等のプロシージャル関数でパラメータを自動駆動する `AnimCurves` モディファイアカード。
 */
@Composable
internal fun FusionAnimCurvesModifierCard(
    node: FusionNode,
    paramName: String,
    spec: AnimCurveModifierSpec,
    localFrame: Long,
    clipDuration: Long,
    onUpdateSpec: (AnimCurveModifierSpec) -> Unit,
    onRemove: () -> Unit
) {
    val normProg = remember(localFrame, clipDuration) {
        (localFrame.toFloat() / (clipDuration - 1L).coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
    }
    val liveOutVal = remember(spec, normProg) {
        FusionFlowEngine.evaluateAnimCurveValue(spec, normProg)
    }
    val latestSpec by rememberUpdatedState(spec)
    val latestOnUpdate by rememberUpdatedState(onUpdateSpec)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(ResolveColors.ElevatedCardBg)
            .border(1.dp, ResolveColors.FairlightEqCyan.copy(alpha = 0.45f), RoundedCornerShape(5.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "AnimCurves — ${node.name}.$paramName",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.FairlightEqCyan
                )
                Text(
                    text = String.format(Locale.US, "Progress %.0f%%  →  Value %.3f", normProg * 100f, liveOutVal),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextSecondary
                )
            }
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Remove Anim Curves",
                tint = ResolveColors.TextMuted,
                modifier = Modifier.size(14.dp).clickable(onClick = onRemove)
            )
        }

        // Live Interactive Mini Curve Graph
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF16171C))
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .pointerInput(paramName) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (latestSpec.curveType != AnimCurveType.CUSTOM) return@awaitEachGesture
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val pad = 10.dp.toPx()
                        val gw = (w - pad * 2f).coerceAtLeast(1f)
                        val gh = (h - pad * 2f).coerceAtLeast(1f)
                        val pts = latestSpec.customPoints.ifEmpty {
                            listOf(CurveControlPoint(0f, 0f), CurveControlPoint(0.5f, 0.5f), CurveControlPoint(1f, 1f))
                        }
                        var hitIdx = -1
                        var bestD = 18.dp.toPx()
                        pts.forEachIndexed { idx, p ->
                            val px = pad + p.x * gw
                            val py = pad + (1f - p.y) * gh
                            val d = hypot(down.position.x - px, down.position.y - py)
                            if (d < bestD) {
                                bestD = d
                                hitIdx = idx
                            }
                        }
                        if (hitIdx < 0) return@awaitEachGesture
                        down.consume()
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            ch.consume()
                            val curPts = latestSpec.customPoints.toMutableList()
                            if (hitIdx in curPts.indices) {
                                val nx = when (hitIdx) {
                                    0 -> 0f
                                    curPts.lastIndex -> 1f
                                    else -> ((ch.position.x - pad) / gw).coerceIn(0.02f, 0.98f)
                                }
                                val ny = (1f - (ch.position.y - pad) / gh).coerceIn(-0.35f, 1.35f)
                                curPts[hitIdx] = CurveControlPoint(nx, ny)
                                latestOnUpdate(latestSpec.copy(customPoints = curPts.sortedBy { it.x }))
                            }
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val pad = 10.dp.toPx()
                val gw = (size.width - pad * 2f).coerceAtLeast(1f)
                val gh = (size.height - pad * 2f).coerceAtLeast(1f)

                val samples = 64
                val vals = FloatArray(samples + 1) { i ->
                    FusionFlowEngine.evaluateAnimCurveValue(spec, i.toFloat() / samples)
                }
                val minV = min(vals.minOrNull() ?: 0f, min(spec.offset, spec.offset + spec.scale)) - 0.08f
                val maxV = max(vals.maxOrNull() ?: 1f, max(spec.offset, spec.offset + spec.scale)) + 0.08f
                val spanV = (maxV - minV).coerceAtLeast(0.05f)

                for (g in 0..4) {
                    val gy = pad + (g / 4f) * gh
                    drawLine(Color(0xFF262830), Offset(pad, gy), Offset(pad + gw, gy), 1f)
                    val gx = pad + (g / 4f) * gw
                    drawLine(Color(0xFF262830), Offset(gx, pad), Offset(gx, pad + gh), 1f)
                }

                val path = Path()
                for (i in 0..samples) {
                    val fx = pad + (i.toFloat() / samples) * gw
                    val fy = pad + (1f - (vals[i] - minV) / spanV) * gh
                    if (i == 0) path.moveTo(fx, fy) else path.lineTo(fx, fy)
                }
                drawPath(path, ResolveColors.FairlightEqCyan, style = Stroke(width = 2.2f, cap = StrokeCap.Round))

                // Current timeline frame dot
                val playX = pad + normProg * gw
                val playY = pad + (1f - (liveOutVal - minV) / spanV) * gh
                drawLine(ResolveColors.CoralRed.copy(alpha = 0.65f), Offset(playX, pad), Offset(playX, pad + gh), 1.2f)
                drawCircle(ResolveColors.CoralRed, 4.dp.toPx(), Offset(playX, playY.coerceIn(pad, pad + gh)))

                if (spec.curveType == AnimCurveType.CUSTOM) {
                    spec.customPoints.forEach { pt ->
                        val cx = pad + pt.x * gw
                        val cy = pad + (1f - pt.y.coerceIn(-0.4f, 1.4f)) * gh
                        drawCircle(ResolveColors.FusionPipeYellowBg, 4.2.dp.toPx(), Offset(cx, cy.coerceIn(2f, size.height - 2f)))
                    }
                }
            }
        }

        val sources = AnimCurveSource.entries.map { it.label }
        FusionDropdownSelector("Source", spec.source.label, sources) { ch ->
            val next = AnimCurveSource.entries.firstOrNull { it.label == ch } ?: AnimCurveSource.DURATION
            onUpdateSpec(spec.copy(source = next))
        }

        val curveTypes = AnimCurveType.entries.map { it.label }
        FusionDropdownSelector("Curve", spec.curveType.label, curveTypes) { ch ->
            val next = AnimCurveType.entries.firstOrNull { it.label == ch } ?: AnimCurveType.EASING
            onUpdateSpec(spec.copy(curveType = next))
        }

        if (spec.curveType == AnimCurveType.EASING) {
            val easeLabels = AnimEasePreset.entries.map { it.label }
            FusionDropdownSelector("Ease In", spec.easeIn.label, easeLabels) { ch ->
                val next = AnimEasePreset.entries.firstOrNull { it.label == ch } ?: AnimEasePreset.NONE
                onUpdateSpec(spec.copy(easeIn = next))
            }
            FusionDropdownSelector("Ease Out", spec.easeOut.label, easeLabels) { ch ->
                val next = AnimEasePreset.entries.firstOrNull { it.label == ch } ?: AnimEasePreset.CUBIC
                onUpdateSpec(spec.copy(easeOut = next))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                FusionCheckboxRow("Mirror", spec.mirror) { onUpdateSpec(spec.copy(mirror = it)) }
            }
            Box(Modifier.weight(1f)) {
                FusionCheckboxRow("Invert", spec.invert) { onUpdateSpec(spec.copy(invert = it)) }
            }
        }

        ResolveParameterSlider(
            label = "Scale",
            value = spec.scale,
            valueRange = -5f..5f,
            onValueChange = { onUpdateSpec(spec.copy(scale = it)) },
            defaultValue = 1f,
            decimals = 2
        )
        ResolveParameterSlider(
            label = "Offset",
            value = spec.offset,
            valueRange = -2f..2f,
            onValueChange = { onUpdateSpec(spec.copy(offset = it)) },
            defaultValue = 0f,
            decimals = 2
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                FusionCheckboxRow("Clip Low", spec.clipLow) { onUpdateSpec(spec.copy(clipLow = it)) }
            }
            Box(Modifier.weight(1f)) {
                FusionCheckboxRow("Clip High", spec.clipHigh) { onUpdateSpec(spec.copy(clipHigh = it)) }
            }
        }

        ResolveParameterSlider(
            label = "Time Scale",
            value = spec.timeScale,
            valueRange = 0.1f..10f,
            onValueChange = { onUpdateSpec(spec.copy(timeScale = it)) },
            defaultValue = 1f,
            decimals = 2
        )
        ResolveParameterSlider(
            label = "Time Offset",
            value = spec.timeOffset,
            valueRange = -1f..1f,
            onValueChange = { onUpdateSpec(spec.copy(timeOffset = it)) },
            defaultValue = 0f,
            decimals = 2
        )
    }
}

@Composable
internal fun FusionMultiLineTextEditor(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .heightIn(min = 56.dp, max = 110.dp)
            .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
            .border(1.dp, if (isFocused) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        if (value.isEmpty()) {
            Text(
                text = rStr("Enter multi-line title text...", "複数行テキストを入力..."),
                fontSize = 11.sp,
                color = ResolveColors.TextMuted
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = false,
            minLines = 2,
            maxLines = 5,
            cursorBrush = SolidColor(ResolveColors.CoralRed),
            textStyle = TextStyle(
                color = ResolveColors.TextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.SansSerif
            ),
            modifier = Modifier
                .fillMaxWidth()
                .trackResolveTextFieldFocus()
                .onFocusChanged { st ->
                    isFocused = st.isFocused
                }
        )
    }
}

/**
 * Serializes all scalar, color, transform, and extra parameters of a [FusionNode] into a map for `V1..V6` inspector version slots.
 * 日本語: `V1..V6` バージョンスロット保存用に、[FusionNode] の全パラメータ状態をマップへシリアライズします。
 */
internal fun captureFullFusionNodeSnapshot(node: FusionNode): Map<String, Float> {
    val m = LinkedHashMap<String, Float>(64 + node.extraParams.size)
    m["blend"] = node.blend
    m["multiplyByMask"] = if (node.multiplyByMask) 1f else 0f
    m["applyMaskInverted"] = if (node.applyMaskInverted) 1f else 0f
    m["motionBlur"] = if (node.motionBlur) 1f else 0f
    m["motionBlurQuality"] = node.motionBlurQuality.toFloat()
    m["shutterAngle"] = node.shutterAngle
    m["mergeApplyModeIdx"] = FUSION_MERGE_APPLY_MODES.indexOf(node.mergeApplyMode).takeIf { it >= 0 }?.toFloat() ?: 0f
    m["mergeOperatorIdx"] = FUSION_MERGE_OPERATORS.indexOf(node.mergeOperator).takeIf { it >= 0 }?.toFloat() ?: 0f
    m["mergeSubtractiveAdditive"] = node.mergeSubtractiveAdditive
    m["mergeAlphaGain"] = node.mergeAlphaGain
    m["mergeBurnIn"] = node.mergeBurnIn
    m["flattenTransform"] = if (node.flattenTransform) 1f else 0f
    m["centerX"] = node.centerX
    m["centerY"] = node.centerY
    m["pivotX"] = node.pivotX
    m["pivotY"] = node.pivotY
    m["useSizeAndAspect"] = if (node.useSizeAndAspect) 1f else 0f
    m["size"] = node.size
    m["sizeY"] = node.sizeY
    m["angle"] = node.angle
    m["flipH"] = if (node.flipH) 1f else 0f
    m["flipV"] = if (node.flipV) 1f else 0f
    m["edgesModeIdx"] = FUSION_EDGES_MODES.indexOf(node.edgesMode).takeIf { it >= 0 }?.toFloat() ?: 0f
    m["cornerTopLeftX"] = node.cornerTopLeftX
    m["cornerTopLeftY"] = node.cornerTopLeftY
    m["cornerTopRightX"] = node.cornerTopRightX
    m["cornerTopRightY"] = node.cornerTopRightY
    m["cornerBottomLeftX"] = node.cornerBottomLeftX
    m["cornerBottomLeftY"] = node.cornerBottomLeftY
    m["cornerBottomRightX"] = node.cornerBottomRightX
    m["cornerBottomRightY"] = node.cornerBottomRightY
    m["ccLift"] = node.ccLift
    m["ccGamma"] = node.ccGamma
    m["ccContrast"] = node.ccContrast
    m["ccBrightness"] = node.ccBrightness
    m["ccSaturation"] = node.ccSaturation
    m["ccHueShift"] = node.ccHueShift
    m["preDividePostMultiply"] = if (node.preDividePostMultiply) 1f else 0f
    m["textSize"] = node.textSize
    m["textBold"] = if (node.textBold) 1f else 0f
    m["textTracking"] = node.textTracking
    m["textWriteOnStart"] = node.textWriteOnStart
    m["textWriteOnEnd"] = node.textWriteOnEnd
    m["textOutlineWidth"] = node.textOutlineWidth
    m["textDropShadow"] = if (node.textDropShadow) 1f else 0f
    m["colorR"] = node.colorR
    m["colorG"] = node.colorG
    m["colorB"] = node.colorB
    m["colorA"] = node.colorA
    m["bgTypeIdx"] = FUSION_BG_TYPES.indexOf(node.bgType).takeIf { it >= 0 }?.toFloat() ?: 0f
    m["blurSize"] = node.blurSize
    m["glowStrength"] = node.glowStrength
    m["noiseDetail"] = node.noiseDetail
    m["noiseContrast"] = node.noiseContrast
    m["noiseSeetheRate"] = node.noiseSeetheRate
    m["keyColorR"] = node.keyColorR
    m["keyColorG"] = node.keyColorG
    m["keyColorB"] = node.keyColorB
    m["keyTolerance"] = node.keyTolerance
    m["keySoftness"] = node.keySoftness
    m["keySpillSuppression"] = node.keySpillSuppression
    m["maskWidth"] = node.maskWidth
    m["maskHeight"] = node.maskHeight
    m["maskCornerRadius"] = node.maskCornerRadius
    m["maskBorderWidth"] = node.maskBorderWidth
    m["maskSolid"] = if (node.maskSolid) 1f else 0f
    m["maskSoftEdge"] = node.maskSoftEdge
    m["maskInvert"] = if (node.maskInvert) 1f else 0f
    m["maskPaintModeIdx"] = FUSION_MASK_PAINT_MODES.indexOf(node.maskPaintMode).takeIf { it >= 0 }?.toFloat() ?: 0f
    m["speedFactor"] = node.speedFactor
    node.extraParams.forEach { (k, v) -> m["extra.$k"] = v }
    return m
}

internal fun restoreFullFusionNodeSnapshot(
    node: FusionNode,
    targetVersion: Int,
    snaps: Map<Int, Map<String, Float>>,
    load: Map<String, Float>
): FusionNode {
    fun b(key: String, fallback: Boolean): Boolean = load[key]?.let { it >= 0.5f } ?: fallback
    val restoredExtra = LinkedHashMap<String, Float>()
    load.forEach { (k, v) ->
        if (k.startsWith("extra.")) {
            restoredExtra[k.removePrefix("extra.")] = v
        }
    }
    return node.copy(
        activeVersion = targetVersion,
        versionSnapshots = snaps,
        blend = load["blend"] ?: node.blend,
        multiplyByMask = b("multiplyByMask", node.multiplyByMask),
        applyMaskInverted = b("applyMaskInverted", node.applyMaskInverted),
        motionBlur = b("motionBlur", node.motionBlur),
        motionBlurQuality = load["motionBlurQuality"]?.roundToInt() ?: node.motionBlurQuality,
        shutterAngle = load["shutterAngle"] ?: node.shutterAngle,
        mergeApplyMode = load["mergeApplyModeIdx"]?.roundToInt()?.let { FUSION_MERGE_APPLY_MODES.getOrNull(it) } ?: node.mergeApplyMode,
        mergeOperator = load["mergeOperatorIdx"]?.roundToInt()?.let { FUSION_MERGE_OPERATORS.getOrNull(it) } ?: node.mergeOperator,
        mergeSubtractiveAdditive = load["mergeSubtractiveAdditive"] ?: node.mergeSubtractiveAdditive,
        mergeAlphaGain = load["mergeAlphaGain"] ?: node.mergeAlphaGain,
        mergeBurnIn = load["mergeBurnIn"] ?: node.mergeBurnIn,
        flattenTransform = b("flattenTransform", node.flattenTransform),
        centerX = load["centerX"] ?: node.centerX,
        centerY = load["centerY"] ?: node.centerY,
        pivotX = load["pivotX"] ?: node.pivotX,
        pivotY = load["pivotY"] ?: node.pivotY,
        useSizeAndAspect = b("useSizeAndAspect", node.useSizeAndAspect),
        size = load["size"] ?: node.size,
        sizeY = load["sizeY"] ?: node.sizeY,
        angle = load["angle"] ?: node.angle,
        flipH = b("flipH", node.flipH),
        flipV = b("flipV", node.flipV),
        edgesMode = load["edgesModeIdx"]?.roundToInt()?.let { FUSION_EDGES_MODES.getOrNull(it) } ?: node.edgesMode,
        cornerTopLeftX = load["cornerTopLeftX"] ?: node.cornerTopLeftX,
        cornerTopLeftY = load["cornerTopLeftY"] ?: node.cornerTopLeftY,
        cornerTopRightX = load["cornerTopRightX"] ?: node.cornerTopRightX,
        cornerTopRightY = load["cornerTopRightY"] ?: node.cornerTopRightY,
        cornerBottomLeftX = load["cornerBottomLeftX"] ?: node.cornerBottomLeftX,
        cornerBottomLeftY = load["cornerBottomLeftY"] ?: node.cornerBottomLeftY,
        cornerBottomRightX = load["cornerBottomRightX"] ?: node.cornerBottomRightX,
        cornerBottomRightY = load["cornerBottomRightY"] ?: node.cornerBottomRightY,
        ccLift = load["ccLift"] ?: node.ccLift,
        ccGamma = load["ccGamma"] ?: node.ccGamma,
        ccContrast = load["ccContrast"] ?: node.ccContrast,
        ccBrightness = load["ccBrightness"] ?: node.ccBrightness,
        ccSaturation = load["ccSaturation"] ?: node.ccSaturation,
        ccHueShift = load["ccHueShift"] ?: node.ccHueShift,
        preDividePostMultiply = b("preDividePostMultiply", node.preDividePostMultiply),
        textSize = load["textSize"] ?: node.textSize,
        textBold = b("textBold", node.textBold),
        textTracking = load["textTracking"] ?: node.textTracking,
        textWriteOnStart = load["textWriteOnStart"] ?: node.textWriteOnStart,
        textWriteOnEnd = load["textWriteOnEnd"] ?: node.textWriteOnEnd,
        textOutlineWidth = load["textOutlineWidth"] ?: node.textOutlineWidth,
        textDropShadow = b("textDropShadow", node.textDropShadow),
        colorR = load["colorR"] ?: node.colorR,
        colorG = load["colorG"] ?: node.colorG,
        colorB = load["colorB"] ?: node.colorB,
        colorA = load["colorA"] ?: node.colorA,
        bgType = load["bgTypeIdx"]?.roundToInt()?.let { FUSION_BG_TYPES.getOrNull(it) } ?: node.bgType,
        blurSize = load["blurSize"] ?: node.blurSize,
        glowStrength = load["glowStrength"] ?: node.glowStrength,
        noiseDetail = load["noiseDetail"] ?: node.noiseDetail,
        noiseContrast = load["noiseContrast"] ?: node.noiseContrast,
        noiseSeetheRate = load["noiseSeetheRate"] ?: node.noiseSeetheRate,
        keyColorR = load["keyColorR"] ?: node.keyColorR,
        keyColorG = load["keyColorG"] ?: node.keyColorG,
        keyColorB = load["keyColorB"] ?: node.keyColorB,
        keyTolerance = load["keyTolerance"] ?: node.keyTolerance,
        keySoftness = load["keySoftness"] ?: node.keySoftness,
        keySpillSuppression = load["keySpillSuppression"] ?: node.keySpillSuppression,
        maskWidth = load["maskWidth"] ?: node.maskWidth,
        maskHeight = load["maskHeight"] ?: node.maskHeight,
        maskCornerRadius = load["maskCornerRadius"] ?: node.maskCornerRadius,
        maskBorderWidth = load["maskBorderWidth"] ?: node.maskBorderWidth,
        maskSolid = b("maskSolid", node.maskSolid),
        maskSoftEdge = load["maskSoftEdge"] ?: node.maskSoftEdge,
        maskInvert = b("maskInvert", node.maskInvert),
        maskPaintMode = load["maskPaintModeIdx"]?.roundToInt()?.let { FUSION_MASK_PAINT_MODES.getOrNull(it) } ?: node.maskPaintMode,
        speedFactor = load["speedFactor"] ?: node.speedFactor,
        extraParams = if (load.keys.any { it.startsWith("extra.") }) restoredExtra else node.extraParams
    )
}

@Composable
internal fun FusionTransformSliders(
    node: FusionNode,
    localFrame: Long,
    onUpdate: (FusionNode) -> Unit
) {
    FusionAnimatedSlider(node, "centerX", "Center X", node.centerX, -0.5f..1.5f, 0.5f, localFrame, 2, onUpdate) { n, v -> n.copy(centerX = v) }
    FusionAnimatedSlider(node, "centerY", "Center Y", node.centerY, -0.5f..1.5f, 0.5f, localFrame, 2, onUpdate) { n, v -> n.copy(centerY = v) }
    FusionAnimatedSlider(node, "size", "Size", node.size, 0.05f..4f, 1f, localFrame, 2, onUpdate) { n, v -> n.copy(size = v) }
    FusionAnimatedSlider(node, "angle", "Angle", node.angle, -180f..180f, 0f, localFrame, 1, onUpdate) { n, v -> n.copy(angle = v) }
}

@Composable
internal fun FusionRgbaSliders(
    node: FusionNode,
    localFrame: Long,
    onUpdate: (FusionNode) -> Unit
) {
    FusionAnimatedSlider(node, "colorR", "Red", node.colorR, 0f..1f, 1f, localFrame, 2, onUpdate) { n, v -> n.copy(colorR = v) }
    FusionAnimatedSlider(node, "colorG", "Green", node.colorG, 0f..1f, 1f, localFrame, 2, onUpdate) { n, v -> n.copy(colorG = v) }
    FusionAnimatedSlider(node, "colorB", "Blue", node.colorB, 0f..1f, 1f, localFrame, 2, onUpdate) { n, v -> n.copy(colorB = v) }
    FusionAnimatedSlider(node, "colorA", "Alpha", node.colorA, 0f..1f, 1f, localFrame, 2, onUpdate) { n, v -> n.copy(colorA = v) }
}

@Composable
internal fun FusionDropdownSelector(
    label: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().height(26.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = ResolveColors.TextSecondary,
            modifier = Modifier.width(86.dp)
        )
        Box(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable { expanded = true }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(selected, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Default.ArrowDropDown, null, tint = ResolveColors.TextMuted, modifier = Modifier.size(14.dp))
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = ResolveColors.PanelHeaderBg,
                modifier = Modifier.heightIn(max = 280.dp)
            ) {
                options.forEach { opt ->
                    DropdownMenuItem(
                        text = { Text(opt, fontSize = 11.sp, color = if (opt == selected) ResolveColors.CoralRed else ResolveColors.TextPrimary) },
                        onClick = {
                            expanded = false
                            onSelect(opt)
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun FusionCheckboxRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.size(16.dp),
            colors = CheckboxDefaults.colors(
                checkedColor = ResolveColors.CoralRed,
                uncheckedColor = ResolveColors.SubtleBorder
            )
        )
        Text(label, fontSize = 10.sp, color = ResolveColors.TextSecondary)
    }
}

