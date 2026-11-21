/**
 * Color Page Right Dock — Video Scopes Multi-Grid, Color Keyframes Timeline & Clip Info (`ui.color`).
 *
 * Implements `ColorRightScopesPanel` hosting three tabs:
 * 1. `Scopes`: Single, 2-Up, or 2x2 4-Up quadrant grid (`ScopesMultiGridBody`, `SingleScopeCell`)
 *    supporting Parade, Waveform, Vectorscope, Histogram, CIE 1931 xy, and CIE 1976 u'v' with
 *    Extents, Low-Pass Filter, Colorize, 2x Zoom, Gamut triangle selector, and Floating Scopes launch.
 * 2. `Keyframes`: Dynamic/Static `ColorKeyframeSnapshot` diamond timeline & per-parameter tracks.
 * 3. `Info`: Resolution, codec, working/output color science, and active node telemetry.
 *
 * 日本語 (Japanese):
 * BookCut Studio カラーページ右パネル（ビデオスコープ・カラーキーフレーム・クリップ情報） (`ui.color`)。
 * 1/2/4分割レイアウト (`ScopesMultiGridBody` / `SingleScopeCell`) で6種類のスコープ（パレード・波形・
 * ベクトルスコープ・ヒストグラム・CIE 1931 xy・CIE 1976 u'v'）を表示する `Scopes` タブ、
 * ダイナミック／スタティックのグレードスナップショットを編集する `Keyframes` タブ、および色空間・コーデック情報を表示する
 * `Info` タブを統合した `ColorRightScopesPanel` を提供します。
 */
package io.github.bookcut.studio.ui.color

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ScopeAnalysisResult
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Right Lower Panel on Color Page: Keyframes | Scopes | Info
 * Supports all 6 Video Scopes:
 * - Parade (`RGB` side-by-side spatial columns + `Extents` envelopes)
 * - Waveform (`Y` or Colorized `RGB` spatial waveform + `Extents` envelopes)
 * - Vectorscope (with `[R][Mg][B][Cy][G][Yl]` targets, `Skin Tone I-Line`, and `2x Zoom`)
 * - Histogram (`YRGB`)
 * - CIE 1931 xy Chromaticity (spectral horseshoe locus, D65 white target, and selectable `Rec.709 / P3-D65 / Rec.2020 / Studio WG` gamut triangle!)
 * - CIE 1976 u'v' UCS Chromaticity (`u'v'` locus, gamut triangle, D65 crosshair, and live scatter)
 * Plus `1 / 2 / 4`-Up Scope Layouts, `Low Pass Filter`, `Display Qualifier Focus` target rings,
 * `Floating Scopes` launcher, `Use Remote Grades`, and Dynamic/Static Color Keyframes!
 *
 * 日本語: 6種ビデオスコープ（1/2/4分割・Extents・ローパスフィルタ対応）、カラーキーフレーム編集、クリップ情報表示を切り替える右パネル。
 */
@Composable
fun ColorRightScopesPanel(
    activeRightTab: String,
    onSelectRightTab: (String) -> Unit,
    scopeType: ScopeViewType,
    onSelectScopeType: (ScopeViewType) -> Unit,
    scopeData: ScopeAnalysisResult,
    clip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    graph: ColorNodeGraph,
    projectSettings: ProjectSettings,
    modifier: Modifier = Modifier,
    currentLocalFrame: Long = 0L,
    onAddClipKeyframe: ((String, Float, String) -> Unit)? = null,
    onClearClipKeyframes: ((String) -> Unit)? = null,
    scopesLayoutCount: Int = 1,
    onChangeScopesLayoutCount: (Int) -> Unit = {},
    quadrantTypes: List<ScopeViewType> = listOf(
        ScopeViewType.PARADE,
        ScopeViewType.WAVEFORM,
        ScopeViewType.VECTORSCOPE,
        ScopeViewType.HISTOGRAM
    ),
    onChangeQuadrantType: (Int, ScopeViewType) -> Unit = { _, _ -> },
    showExtents: Boolean = false,
    onToggleExtents: () -> Unit = {},
    lowPassFilter: Boolean = false,
    onToggleLowPassFilter: () -> Unit = {},
    onOpenFloatingScopes: (() -> Unit)? = null,
    viewerHoveredRgb: Triple<Float, Float, Float>? = null,
    viewerHoveredCoord: Pair<Float, Float>? = null,
    onToggleRemoteGrades: ((Boolean) -> Unit)? = null,
    onAddColorKeyframeSnapshot: ((Boolean) -> Unit)? = null,
    onDeleteColorKeyframeSnapshot: ((Long) -> Unit)? = null,
    onMoveColorKeyframeSnapshot: ((Long, Long) -> Unit)? = null,
    onSeekLocalFrame: ((Long) -> Unit)? = null,
    colorizeWaveformParam: Boolean? = null,
    onToggleColorizeWaveformParam: (() -> Unit)? = null,
    vectorscope2xZoomParam: Boolean? = null,
    onToggleVectorscope2xParam: (() -> Unit)? = null,
    cieGamutSpaceParam: ResolveColorSpace? = null,
    onSelectCieGamutSpaceParam: ((ResolveColorSpace) -> Unit)? = null,
    displayQualifierFocusParam: Boolean? = null,
    onToggleDisplayQualifierFocusParam: (() -> Unit)? = null,
    scopeColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    scopeGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
    timelineResolutionOverride: Pair<Int, Int>? = null
) {
    var localColorizeWaveform by remember { mutableStateOf(false) }
    var localVectorscope2xZoom by remember { mutableStateOf(false) }
    var localCieGamutSpace by remember { mutableStateOf(ResolveColorSpace.REC_709) }
    var localDisplayQualifierFocus by remember { mutableStateOf(true) }

    val colorizeWaveform = colorizeWaveformParam ?: localColorizeWaveform
    val toggleColorizeWaveform: () -> Unit = {
        if (onToggleColorizeWaveformParam != null) onToggleColorizeWaveformParam()
        else localColorizeWaveform = !localColorizeWaveform
    }
    val vectorscope2xZoom = vectorscope2xZoomParam ?: localVectorscope2xZoom
    val toggleVectorscope2x: () -> Unit = {
        if (onToggleVectorscope2xParam != null) onToggleVectorscope2xParam()
        else localVectorscope2xZoom = !localVectorscope2xZoom
    }
    val cieGamutSpace = cieGamutSpaceParam ?: localCieGamutSpace
    val selectCieGamutSpace: (ResolveColorSpace) -> Unit = { cs ->
        if (onSelectCieGamutSpaceParam != null) onSelectCieGamutSpaceParam(cs)
        else localCieGamutSpace = cs
    }
    val displayQualifierFocus = displayQualifierFocusParam ?: localDisplayQualifierFocus
    val toggleDisplayQualifierFocus: () -> Unit = {
        if (onToggleDisplayQualifierFocusParam != null) onToggleDisplayQualifierFocusParam()
        else localDisplayQualifierFocus = !localDisplayQualifierFocus
    }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        // Mode switcher: Keyframes | Scopes | Info
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Keyframes", "Scopes", "Info").forEach { tab ->
                    val active = activeRightTab == tab
                    Text(
                        text = tab,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                        modifier = Modifier.clickable { onSelectRightTab(tab) }
                    )
                }
            }
            if (activeRightTab == "Scopes") {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 1 / 2 / 4-Up Layout Switcher
                    listOf(1, 2, 4).forEach { count ->
                        val activeLayout = scopesLayoutCount == count
                        Text(
                            text = "${count}x",
                            fontSize = 9.sp,
                            fontWeight = if (activeLayout) FontWeight.Bold else FontWeight.Normal,
                            color = if (activeLayout) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (activeLayout) ResolveColors.PanelHeaderBg else Color.Transparent)
                                .clickable { onChangeScopesLayoutCount(count) }
                                .padding(horizontal = 3.dp, vertical = 1.dp)
                        )
                    }
                    Text("|", fontSize = 8.sp, color = ResolveColors.SubtleBorder)
                    // Extents & Low Pass Filter Toggles
                    Text(
                        text = "Ext",
                        fontSize = 8.5.sp,
                        fontWeight = if (showExtents) FontWeight.Bold else FontWeight.Normal,
                        color = if (showExtents) ResolveColors.FairlightFxAmber else ResolveColors.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (showExtents) ResolveColors.PanelHeaderBg else Color.Transparent)
                            .clickable { onToggleExtents() }
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    )
                    Text(
                        text = "LPF",
                        fontSize = 8.5.sp,
                        fontWeight = if (lowPassFilter) FontWeight.Bold else FontWeight.Normal,
                        color = if (lowPassFilter) ResolveColors.ColorRgbPortGreen else ResolveColors.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (lowPassFilter) ResolveColors.PanelHeaderBg else Color.Transparent)
                            .clickable { onToggleLowPassFilter() }
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    )
                    if (onOpenFloatingScopes != null) {
                        Text(
                            text = "⧉",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = ResolveColors.TextSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(ResolveColors.PanelHeaderBg)
                                .clickable { onOpenFloatingScopes() }
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                    if (scopesLayoutCount <= 1) {
                        Text("|", fontSize = 8.sp, color = ResolveColors.SubtleBorder)
                        ScopeViewType.entries.forEach { st ->
                            val active = st == scopeType
                            val shortLabel = when (st) {
                                ScopeViewType.CIE_CHROMATICITY -> "CIE 31"
                                ScopeViewType.CIE_1976_UV -> "CIE 76"
                                else -> st.displayName.take(6)
                            }
                            Text(
                                text = shortLabel,
                                fontSize = 9.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (active) ResolveColors.PanelHeaderBg else Color.Transparent)
                                    .clickable { onSelectScopeType(st) }
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }

        when (activeRightTab) {
            "Scopes" -> {
                ScopesMultiGridBody(
                    scopesLayoutCount = scopesLayoutCount,
                    onChangeScopesLayoutCount = onChangeScopesLayoutCount,
                    primaryScopeType = scopeType,
                    onSelectPrimaryScopeType = onSelectScopeType,
                    quadrantTypes = quadrantTypes,
                    onChangeQuadrantType = onChangeQuadrantType,
                    scopeData = scopeData,
                    colorizeWaveform = colorizeWaveform,
                    onToggleColorizeWaveform = toggleColorizeWaveform,
                    vectorscope2xZoom = vectorscope2xZoom,
                    onToggleVectorscope2x = toggleVectorscope2x,
                    cieGamutSpace = cieGamutSpace,
                    onSelectCieGamutSpace = selectCieGamutSpace,
                    showExtents = showExtents,
                    onToggleExtents = onToggleExtents,
                    lowPassFilter = lowPassFilter,
                    onToggleLowPassFilter = onToggleLowPassFilter,
                    displayQualifierFocus = displayQualifierFocus,
                    onToggleDisplayQualifierFocus = toggleDisplayQualifierFocus,
                    viewerHoveredRgb = viewerHoveredRgb,
                    viewerHoveredCoord = viewerHoveredCoord,
                    scopeColorSpace = scopeColorSpace,
                    scopeGamma = scopeGamma,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            }

            "Keyframes" -> {
                val clipDuration = (clip?.durationFrames ?: 120L).coerceAtLeast(1L)
                val colorSnapshots = clip?.colorKeyframes.orEmpty().sortedBy { it.localFrameOffset }
                val isRemote = clip?.useRemoteGrades == true
                val hasSnapshotHere = colorSnapshots.any { it.localFrameOffset == currentLocalFrame }

                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    // Header row: Remote Grades Toggle + Dynamic/Static Keyframe Actions
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Frame +$currentLocalFrame",
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextSecondary
                            )
                            if (clip != null && onToggleRemoteGrades != null) {
                                NodeToolbarChip(
                                    label = if (isRemote) "Remote Grades: ON" else "Local Grades",
                                    accent = if (isRemote) ResolveColors.FairlightFxAmber else ResolveColors.TextSecondary
                                ) {
                                    onToggleRemoteGrades(!isRemote)
                                }
                            }
                        }
                        if (clip != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                NodeToolbarChip("◆ +Dynamic", accent = ResolveColors.FairlightEqCyan) {
                                    if (onAddColorKeyframeSnapshot != null) {
                                        onAddColorKeyframeSnapshot(true)
                                    } else if (onAddClipKeyframe != null) {
                                        val selNode = graph.nodes.firstOrNull { it.id == graph.selectedNodeId }
                                        onAddClipKeyframe("color_node_${selNode?.nodeNumber ?: 1}", selNode?.gainY ?: 1f, "Smooth")
                                    }
                                }
                                NodeToolbarChip("● +Static", accent = ResolveColors.ColorRgbPortGreen) {
                                    if (onAddColorKeyframeSnapshot != null) {
                                        onAddColorKeyframeSnapshot(false)
                                    } else if (onAddClipKeyframe != null) {
                                        val selNode = graph.nodes.firstOrNull { it.id == graph.selectedNodeId }
                                        onAddClipKeyframe("color_node_${selNode?.nodeNumber ?: 1}", selNode?.gainY ?: 1f, "StepOut")
                                    }
                                }
                                if (hasSnapshotHere && onDeleteColorKeyframeSnapshot != null) {
                                    NodeToolbarChip("× Delete", accent = ResolveColors.CoralRed) {
                                        onDeleteColorKeyframeSnapshot(currentLocalFrame)
                                    }
                                }
                            }
                        }
                    }

                    // Interactive Color & Sizing Keyframe Tracks
                    val latestDuration by rememberUpdatedState(clipDuration)
                    val latestSnapshots by rememberUpdatedState(colorSnapshots)
                    val latestOnMove by rememberUpdatedState(onMoveColorKeyframeSnapshot)
                    val latestOnSeek by rememberUpdatedState(onSeekLocalFrame)

                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(graph.nodes, key = { idx, n -> "${idx}_${n.id}" }) { _, n ->
                            val propKey = "color_node_${n.nodeNumber}"
                            val legacyKfs = clip?.keyframes?.get(propKey).orEmpty()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(26.dp)
                                    .background(ResolveColors.SubToolbarBg, RoundedCornerShape(3.dp))
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Corrector ${n.nodeNumber}${if (n.label.isNotBlank()) " (${n.label})" else ""}",
                                    fontSize = 9.5.sp,
                                    color = if (n.id == graph.selectedNodeId) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                                    maxLines = 1,
                                    modifier = Modifier.width(96.dp)
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color(0xFF151519))
                                        .pointerInput(Unit) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                if (size.width <= 4) return@awaitEachGesture
                                                down.consume()
                                                val dur = latestDuration.coerceAtLeast(1L)
                                                val snaps = latestSnapshots
                                                var grabbedOrigFrame: Long? = snaps.firstOrNull { snap ->
                                                    val sx = (snap.localFrameOffset.toFloat() / dur.toFloat()).coerceIn(0f, 1f) * size.width
                                                    abs(down.position.x - sx) <= 10.dp.toPx()
                                                }?.localFrameOffset
                                                var curDraggedFrame = grabbedOrigFrame

                                                fun frameAtX(px: Float): Long =
                                                    ((px / size.width.toFloat()).coerceIn(0f, 1f) * dur.toFloat()).roundToInt().toLong().coerceIn(0L, dur)

                                                if (grabbedOrigFrame == null) {
                                                    latestOnSeek?.invoke(frameAtX(down.position.x))
                                                } else {
                                                    latestOnSeek?.invoke(grabbedOrigFrame)
                                                }

                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                                    if (!ch.pressed) break
                                                    ch.consume()
                                                    val targetF = frameAtX(ch.position.x)
                                                    val dragFrom = curDraggedFrame
                                                    if (dragFrom != null && latestOnMove != null) {
                                                        if (targetF != dragFrom) {
                                                            latestOnMove?.invoke(dragFrom, targetF)
                                                            curDraggedFrame = targetF
                                                        }
                                                    } else {
                                                        latestOnSeek?.invoke(targetF)
                                                    }
                                                }
                                            }
                                        }
                                ) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val w = size.width.coerceAtLeast(1f)
                                        val h = size.height.coerceAtLeast(1f)
                                        val cy = h * 0.5f
                                        drawLine(ResolveColors.SubtleBorder, Offset(0f, cy), Offset(w, cy), 1f)

                                        // Tween spans between Dynamic keyframes
                                        for (i in 0 until colorSnapshots.size - 1) {
                                            val a = colorSnapshots[i]
                                            val b = colorSnapshots[i + 1]
                                            val x0 = (a.localFrameOffset.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                            val x1 = (b.localFrameOffset.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                            drawLine(
                                                color = if (a.isDynamic) ResolveColors.FairlightEqCyan.copy(alpha = 0.65f) else ResolveColors.ColorRgbPortGreen.copy(alpha = 0.5f),
                                                start = Offset(x0, cy),
                                                end = Offset(x1, cy),
                                                strokeWidth = if (a.isDynamic) 2.2f else 1.2f
                                            )
                                        }

                                        // Snapshot diamonds / dots
                                        colorSnapshots.forEach { snap ->
                                            val kx = (snap.localFrameOffset.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                            if (snap.isDynamic) {
                                                val r = 4.dp.toPx()
                                                val dPath = Path().apply {
                                                    moveTo(kx, cy - r)
                                                    lineTo(kx + r, cy)
                                                    lineTo(kx, cy + r)
                                                    lineTo(kx - r, cy)
                                                    close()
                                                }
                                                drawPath(dPath, ResolveColors.FairlightEqCyan)
                                            } else {
                                                drawCircle(ResolveColors.ColorRgbPortGreen, radius = 3.5.dp.toPx(), center = Offset(kx, cy))
                                            }
                                        }

                                        // Legacy per-param keyframes fallback display
                                        legacyKfs.forEach { kf ->
                                            val kx = (kf.frameOffset.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                            drawCircle(ResolveColors.FairlightFxAmber, radius = 2.8.dp.toPx(), center = Offset(kx, cy))
                                        }

                                        // Playhead indicator
                                        val px = (currentLocalFrame.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                        drawLine(ResolveColors.CoralRed, Offset(px, 0f), Offset(px, h), 1.6f)
                                    }
                                }
                                if ((legacyKfs.isNotEmpty() || colorSnapshots.isNotEmpty()) && (onClearClipKeyframes != null || onDeleteColorKeyframeSnapshot != null)) {
                                    Text(
                                        text = "×",
                                        fontSize = 11.sp,
                                        color = ResolveColors.CoralRed,
                                        modifier = Modifier.clickable {
                                            if (colorSnapshots.isNotEmpty() && onDeleteColorKeyframeSnapshot != null) {
                                                val target = colorSnapshots.firstOrNull { it.localFrameOffset == currentLocalFrame } ?: colorSnapshots.last()
                                                onDeleteColorKeyframeSnapshot(target.localFrameOffset)
                                            } else {
                                                onClearClipKeyframes?.invoke(propKey)
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        // Input Sizing Interactive Keyframe Scrubber Track Row
                        item(key = "sizing_kf_track") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(26.dp)
                                    .background(ResolveColors.SubToolbarBg, RoundedCornerShape(3.dp))
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("Sizing (Input)", fontSize = 9.5.sp, color = ResolveColors.TextSecondary, maxLines = 1, modifier = Modifier.width(96.dp))
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color(0xFF151519))
                                        .pointerInput(Unit) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                if (size.width <= 4) return@awaitEachGesture
                                                down.consume()
                                                val dur = latestDuration.coerceAtLeast(1L)
                                                val snaps = latestSnapshots
                                                val grabbedOrigFrame: Long? = snaps.firstOrNull { snap ->
                                                    val sx = (snap.localFrameOffset.toFloat() / dur.toFloat()).coerceIn(0f, 1f) * size.width
                                                    abs(down.position.x - sx) <= 10.dp.toPx()
                                                }?.localFrameOffset
                                                var curDraggedFrame = grabbedOrigFrame

                                                fun frameAtX(px: Float): Long =
                                                    ((px / size.width.toFloat()).coerceIn(0f, 1f) * dur.toFloat()).roundToInt().toLong().coerceIn(0L, dur)

                                                if (grabbedOrigFrame == null) {
                                                    latestOnSeek?.invoke(frameAtX(down.position.x))
                                                } else {
                                                    latestOnSeek?.invoke(grabbedOrigFrame)
                                                }

                                                while (true) {
                                                    val ev = awaitPointerEvent()
                                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                                    if (!ch.pressed) break
                                                    ch.consume()
                                                    val targetF = frameAtX(ch.position.x)
                                                    val dragFrom = curDraggedFrame
                                                    if (dragFrom != null && latestOnMove != null) {
                                                        if (targetF != dragFrom) {
                                                            latestOnMove?.invoke(dragFrom, targetF)
                                                            curDraggedFrame = targetF
                                                        }
                                                    } else {
                                                        latestOnSeek?.invoke(targetF)
                                                    }
                                                }
                                            }
                                        }
                                ) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val w = size.width.coerceAtLeast(1f)
                                        val h = size.height.coerceAtLeast(1f)
                                        val cy = h * 0.5f
                                        drawLine(ResolveColors.SubtleBorder, Offset(0f, cy), Offset(w, cy), 1f)

                                        for (i in 0 until colorSnapshots.size - 1) {
                                            val a = colorSnapshots[i]
                                            val b = colorSnapshots[i + 1]
                                            val x0 = (a.localFrameOffset.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                            val x1 = (b.localFrameOffset.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                            drawLine(
                                                color = if (a.isDynamic) ResolveColors.FairlightEqCyan.copy(alpha = 0.65f) else ResolveColors.ColorRgbPortGreen.copy(alpha = 0.5f),
                                                start = Offset(x0, cy),
                                                end = Offset(x1, cy),
                                                strokeWidth = if (a.isDynamic) 2.2f else 1.2f
                                            )
                                        }

                                        colorSnapshots.forEach { snap ->
                                            val kx = (snap.localFrameOffset.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                            if (snap.isDynamic) {
                                                val r = 4.dp.toPx()
                                                val dPath = Path().apply {
                                                    moveTo(kx, cy - r)
                                                    lineTo(kx + r, cy)
                                                    lineTo(kx, cy + r)
                                                    lineTo(kx - r, cy)
                                                    close()
                                                }
                                                drawPath(dPath, ResolveColors.FairlightEqCyan)
                                            } else {
                                                drawCircle(ResolveColors.ColorRgbPortGreen, radius = 3.5.dp.toPx(), center = Offset(kx, cy))
                                            }
                                        }

                                        val px = (currentLocalFrame.toFloat() / clipDuration.toFloat()).coerceIn(0f, 1f) * w
                                        drawLine(ResolveColors.CoralRed, Offset(px, 0f), Offset(px, h), 1.6f)
                                    }
                                }
                                if (colorSnapshots.isNotEmpty() && onDeleteColorKeyframeSnapshot != null) {
                                    Text(
                                        text = "×",
                                        fontSize = 11.sp,
                                        color = ResolveColors.CoralRed,
                                        modifier = Modifier.clickable {
                                            val target = colorSnapshots.firstOrNull { it.localFrameOffset == currentLocalFrame } ?: colorSnapshots.last()
                                            onDeleteColorKeyframeSnapshot(target.localFrameOffset)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                val (dispResW, dispResH) = timelineResolutionOverride
                    ?: (projectSettings.timelineResolutionWidth to projectSettings.timelineResolutionHeight)
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Clip Info", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                    Text("Name: ${clip?.name ?: "None"}  (${if (clip?.useRemoteGrades == true) "Remote Grade" else clip?.activeGradeVersionName ?: "Version 1"})", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Text("Codec: ${mediaItem?.videoCodec ?: "H.264 High L4.0"}", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Text("Input CS: ${mediaItem?.inputColorSpace?.displayName ?: "Rec.709"} / ${mediaItem?.inputGamma?.displayName ?: "Gamma 2.4"}", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Text("Resolution: ${dispResW}x${dispResH}", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Text("Pipeline: ${mediaItem?.bitDepth ?: 8}-bit -> 32-bit float YRGB  (3D LUT: ${projectSettings.lut3dInterpolation})", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Text("Color Science: ${projectSettings.colorScienceMode.displayName}", fontSize = 10.sp, color = ResolveColors.TextMuted)
                }
            }
        }
    }
}

/**
 * Responsive 1-Up, 2-Up, or 2x2 4-Up video scopes grid layout.
 * 日本語: 1画面・2分割・2x2の4分割レイアウトを切り替えてスコープセルを配置するマルチグリッドコンテナ。
 */
@Composable
internal fun ScopesMultiGridBody(
    scopesLayoutCount: Int,
    onChangeScopesLayoutCount: (Int) -> Unit = {},
    primaryScopeType: ScopeViewType,
    onSelectPrimaryScopeType: (ScopeViewType) -> Unit,
    quadrantTypes: List<ScopeViewType>,
    onChangeQuadrantType: (Int, ScopeViewType) -> Unit,
    scopeData: ScopeAnalysisResult,
    colorizeWaveform: Boolean,
    onToggleColorizeWaveform: () -> Unit,
    vectorscope2xZoom: Boolean,
    onToggleVectorscope2x: () -> Unit,
    cieGamutSpace: ResolveColorSpace,
    onSelectCieGamutSpace: (ResolveColorSpace) -> Unit,
    showExtents: Boolean,
    onToggleExtents: () -> Unit = {},
    lowPassFilter: Boolean = false,
    onToggleLowPassFilter: () -> Unit = {},
    displayQualifierFocus: Boolean = true,
    onToggleDisplayQualifierFocus: () -> Unit = {},
    viewerHoveredRgb: Triple<Float, Float, Float>?,
    viewerHoveredCoord: Pair<Float, Float>?,
    scopeColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    scopeGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
    modifier: Modifier = Modifier
) {
    var scopesMenuOpen by remember { mutableStateOf(false) }
    var scopesMenuOffset by remember { mutableStateOf(Offset.Zero) }

    val effectiveHoveredRgb = if (displayQualifierFocus) viewerHoveredRgb else null
    val effectiveHoveredCoord = if (displayQualifierFocus) viewerHoveredCoord else null

    val q0 = quadrantTypes.getOrElse(0) { ScopeViewType.PARADE }
    val q1 = quadrantTypes.getOrElse(1) { ScopeViewType.WAVEFORM }
    val q2 = quadrantTypes.getOrElse(2) { ScopeViewType.VECTORSCOPE }
    val q3 = quadrantTypes.getOrElse(3) { ScopeViewType.HISTOGRAM }

    Box(
        modifier = modifier.desktopContextMenu { offsetPx ->
            scopesMenuOffset = offsetPx
            scopesMenuOpen = true
        }
    ) {
        when (scopesLayoutCount) {
            4 -> {
                Column(
                    modifier = Modifier.fillMaxSize().background(ResolveColors.PureBlack).padding(3.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        SingleScopeCell(
                            scopeType = q0,
                            showCellSelector = true,
                            onSelectScopeType = { onChangeQuadrantType(0, it) },
                            scopeData = scopeData,
                            colorizeWaveform = colorizeWaveform,
                            onToggleColorizeWaveform = onToggleColorizeWaveform,
                            vectorscope2xZoom = vectorscope2xZoom,
                            onToggleVectorscope2x = onToggleVectorscope2x,
                            cieGamutSpace = cieGamutSpace,
                            onSelectCieGamutSpace = onSelectCieGamutSpace,
                            showExtents = showExtents,
                            viewerHoveredRgb = effectiveHoveredRgb,
                            viewerHoveredCoord = effectiveHoveredCoord,
                            scopeColorSpace = scopeColorSpace,
                            scopeGamma = scopeGamma,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        SingleScopeCell(
                            scopeType = q1,
                            showCellSelector = true,
                            onSelectScopeType = { onChangeQuadrantType(1, it) },
                            scopeData = scopeData,
                            colorizeWaveform = colorizeWaveform,
                            onToggleColorizeWaveform = onToggleColorizeWaveform,
                            vectorscope2xZoom = vectorscope2xZoom,
                            onToggleVectorscope2x = onToggleVectorscope2x,
                            cieGamutSpace = cieGamutSpace,
                            onSelectCieGamutSpace = onSelectCieGamutSpace,
                            showExtents = showExtents,
                            viewerHoveredRgb = effectiveHoveredRgb,
                            viewerHoveredCoord = effectiveHoveredCoord,
                            scopeColorSpace = scopeColorSpace,
                            scopeGamma = scopeGamma,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        SingleScopeCell(
                            scopeType = q2,
                            showCellSelector = true,
                            onSelectScopeType = { onChangeQuadrantType(2, it) },
                            scopeData = scopeData,
                            colorizeWaveform = colorizeWaveform,
                            onToggleColorizeWaveform = onToggleColorizeWaveform,
                            vectorscope2xZoom = vectorscope2xZoom,
                            onToggleVectorscope2x = onToggleVectorscope2x,
                            cieGamutSpace = cieGamutSpace,
                            onSelectCieGamutSpace = onSelectCieGamutSpace,
                            showExtents = showExtents,
                            viewerHoveredRgb = effectiveHoveredRgb,
                            viewerHoveredCoord = effectiveHoveredCoord,
                            scopeColorSpace = scopeColorSpace,
                            scopeGamma = scopeGamma,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        SingleScopeCell(
                            scopeType = q3,
                            showCellSelector = true,
                            onSelectScopeType = { onChangeQuadrantType(3, it) },
                            scopeData = scopeData,
                            colorizeWaveform = colorizeWaveform,
                            onToggleColorizeWaveform = onToggleColorizeWaveform,
                            vectorscope2xZoom = vectorscope2xZoom,
                            onToggleVectorscope2x = onToggleVectorscope2x,
                            cieGamutSpace = cieGamutSpace,
                            onSelectCieGamutSpace = onSelectCieGamutSpace,
                            showExtents = showExtents,
                            viewerHoveredRgb = effectiveHoveredRgb,
                            viewerHoveredCoord = effectiveHoveredCoord,
                            scopeColorSpace = scopeColorSpace,
                            scopeGamma = scopeGamma,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                }
            }
            2 -> {
                Row(
                    modifier = Modifier.fillMaxSize().background(ResolveColors.PureBlack).padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    SingleScopeCell(
                        scopeType = q0,
                        showCellSelector = true,
                        onSelectScopeType = { onChangeQuadrantType(0, it) },
                        scopeData = scopeData,
                        colorizeWaveform = colorizeWaveform,
                        onToggleColorizeWaveform = onToggleColorizeWaveform,
                        vectorscope2xZoom = vectorscope2xZoom,
                        onToggleVectorscope2x = onToggleVectorscope2x,
                        cieGamutSpace = cieGamutSpace,
                        onSelectCieGamutSpace = onSelectCieGamutSpace,
                        showExtents = showExtents,
                        viewerHoveredRgb = effectiveHoveredRgb,
                        viewerHoveredCoord = effectiveHoveredCoord,
                        scopeColorSpace = scopeColorSpace,
                        scopeGamma = scopeGamma,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    SingleScopeCell(
                        scopeType = q1,
                        showCellSelector = true,
                        onSelectScopeType = { onChangeQuadrantType(1, it) },
                        scopeData = scopeData,
                        colorizeWaveform = colorizeWaveform,
                        onToggleColorizeWaveform = onToggleColorizeWaveform,
                        vectorscope2xZoom = vectorscope2xZoom,
                        onToggleVectorscope2x = onToggleVectorscope2x,
                        cieGamutSpace = cieGamutSpace,
                        onSelectCieGamutSpace = onSelectCieGamutSpace,
                        showExtents = showExtents,
                        viewerHoveredRgb = effectiveHoveredRgb,
                        viewerHoveredCoord = effectiveHoveredCoord,
                        scopeColorSpace = scopeColorSpace,
                        scopeGamma = scopeGamma,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            }
            else -> {
                SingleScopeCell(
                    scopeType = primaryScopeType,
                    showCellSelector = false,
                    onSelectScopeType = onSelectPrimaryScopeType,
                    scopeData = scopeData,
                    colorizeWaveform = colorizeWaveform,
                    onToggleColorizeWaveform = onToggleColorizeWaveform,
                    vectorscope2xZoom = vectorscope2xZoom,
                    onToggleVectorscope2x = onToggleVectorscope2x,
                    cieGamutSpace = cieGamutSpace,
                    onSelectCieGamutSpace = onSelectCieGamutSpace,
                    showExtents = showExtents,
                    viewerHoveredRgb = effectiveHoveredRgb,
                    viewerHoveredCoord = effectiveHoveredCoord,
                    scopeColorSpace = scopeColorSpace,
                    scopeGamma = scopeGamma,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        val activeScopeForCheck = if (scopesLayoutCount <= 1) primaryScopeType else q0
        ResolveCursorContextMenu(
            expanded = scopesMenuOpen,
            cursorOffsetPx = scopesMenuOffset,
            onDismissRequest = { scopesMenuOpen = false },
            items = listOf(
                ResolveContextMenuEntry(
                    label = "Layout: 1-Up",
                    isChecked = scopesLayoutCount == 1,
                    onClick = { onChangeScopesLayoutCount(1) }
                ),
                ResolveContextMenuEntry(
                    label = "Layout: 2-Up",
                    isChecked = scopesLayoutCount == 2,
                    onClick = { onChangeScopesLayoutCount(2) }
                ),
                ResolveContextMenuEntry(
                    label = "Layout: 4-Up",
                    isChecked = scopesLayoutCount == 4,
                    isDividerAfter = true,
                    onClick = { onChangeScopesLayoutCount(4) }
                ),
                ResolveContextMenuEntry(
                    label = "Scope Type",
                    isDividerAfter = true,
                    children = listOf(
                        ScopeViewType.PARADE to "Parade",
                        ScopeViewType.WAVEFORM to "Waveform",
                        ScopeViewType.VECTORSCOPE to "Vectorscope",
                        ScopeViewType.HISTOGRAM to "Histogram",
                        ScopeViewType.CIE_CHROMATICITY to "CIE 1931",
                        ScopeViewType.CIE_1976_UV to "CIE 1976 u'v'"
                    ).map { (st, lbl) ->
                        ResolveContextMenuEntry(
                            label = lbl,
                            isChecked = activeScopeForCheck == st,
                            onClick = {
                                onSelectPrimaryScopeType(st)
                                if (scopesLayoutCount > 1) onChangeQuadrantType(0, st)
                            }
                        )
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Display Qualifier Focus",
                    isChecked = displayQualifierFocus,
                    onClick = onToggleDisplayQualifierFocus
                ),
                ResolveContextMenuEntry(
                    label = "Extents",
                    isChecked = showExtents,
                    onClick = onToggleExtents
                ),
                ResolveContextMenuEntry(
                    label = "Low Pass Filter",
                    isChecked = lowPassFilter,
                    isDividerAfter = true,
                    onClick = onToggleLowPassFilter
                ),
                ResolveContextMenuEntry(
                    label = "Colorize Waveform",
                    isChecked = colorizeWaveform,
                    onClick = onToggleColorizeWaveform
                ),
                ResolveContextMenuEntry(
                    label = "Vectorscope 2x Zoom",
                    isChecked = vectorscope2xZoom,
                    onClick = onToggleVectorscope2x
                )
            )
        )
    }
}

/**
 * Individual scope quadrant cell with per-cell [ScopeViewType] selector header and [LiveVideoScopeCanvas] viewport.
 * 日本語: 個別のスコープ種別セレクタヘッダと [LiveVideoScopeCanvas] を備える単一スコープセル。
 */
@Composable
internal fun SingleScopeCell(
    scopeType: ScopeViewType,
    showCellSelector: Boolean,
    onSelectScopeType: (ScopeViewType) -> Unit,
    scopeData: ScopeAnalysisResult,
    colorizeWaveform: Boolean,
    onToggleColorizeWaveform: () -> Unit,
    vectorscope2xZoom: Boolean,
    onToggleVectorscope2x: () -> Unit,
    cieGamutSpace: ResolveColorSpace,
    onSelectCieGamutSpace: (ResolveColorSpace) -> Unit,
    showExtents: Boolean,
    viewerHoveredRgb: Triple<Float, Float, Float>?,
    viewerHoveredCoord: Pair<Float, Float>?,
    scopeColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    scopeGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(ResolveColors.PureBlack)
            .border(0.5.dp, ResolveColors.SubtleBorder)
    ) {
        if (showCellSelector) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp)
                    .background(Color(0xFF141418))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ScopeViewType.entries.forEach { st ->
                    val active = st == scopeType
                    val lbl = when (st) {
                        ScopeViewType.PARADE -> "Parade"
                        ScopeViewType.WAVEFORM -> "Wave"
                        ScopeViewType.VECTORSCOPE -> "Vector"
                        ScopeViewType.HISTOGRAM -> "Hist"
                        ScopeViewType.CIE_CHROMATICITY -> "CIE31"
                        ScopeViewType.CIE_1976_UV -> "CIE76"
                    }
                    Text(
                        text = lbl,
                        fontSize = 8.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        modifier = Modifier.clickable { onSelectScopeType(st) }
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(if (showCellSelector) 3.dp else 6.dp)
        ) {
            LiveVideoScopeCanvas(
                scopeType = scopeType,
                data = scopeData,
                colorizeWaveform = colorizeWaveform,
                vectorscope2xZoom = vectorscope2xZoom,
                cieGamutSpace = cieGamutSpace,
                showExtents = showExtents,
                viewerHoveredRgb = viewerHoveredRgb,
                viewerHoveredCoord = viewerHoveredCoord,
                scopeColorSpace = scopeColorSpace,
                scopeGamma = scopeGamma
            )
            when (scopeType) {
                ScopeViewType.VECTORSCOPE -> {
                    Row(
                        modifier = Modifier.align(Alignment.TopStart),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!showCellSelector) {
                            Text(
                                text = "Skin Tone I-Line",
                                fontSize = 8.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFD9A679)
                            )
                        }
                        NodeToolbarChip(
                            label = if (vectorscope2xZoom) "2x ON" else "2x",
                            accent = if (vectorscope2xZoom) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                            onClick = onToggleVectorscope2x
                        )
                    }
                }
                ScopeViewType.CIE_CHROMATICITY,
                ScopeViewType.CIE_1976_UV -> {
                    Row(
                        modifier = Modifier.align(Alignment.TopEnd),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        listOf(
                            ResolveColorSpace.REC_709 to "709",
                            ResolveColorSpace.DCI_P3_D65 to "P3",
                            ResolveColorSpace.REC_2020 to "2020",
                            ResolveColorSpace.DAVINCI_WIDE_GAMUT to "SWG"
                        ).forEach { (cs, lbl) ->
                            NodeToolbarChip(
                                label = lbl,
                                accent = if (cieGamutSpace == cs) ResolveColors.CoralRed else ResolveColors.TextSecondary
                            ) { onSelectCieGamutSpace(cs) }
                        }
                    }
                }
                else -> {
                    if (!showCellSelector) {
                        Column(
                            modifier = Modifier.fillMaxHeight(),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            listOf("1023", "896", "768", "640", "512", "384", "256", "128", "0").forEach { code ->
                                Text(
                                    text = code,
                                    fontSize = 8.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFA8892C)
                                )
                            }
                        }
                    }
                    if (scopeType == ScopeViewType.WAVEFORM) {
                        Box(modifier = Modifier.align(Alignment.TopEnd)) {
                            NodeToolbarChip(
                                label = if (colorizeWaveform) "RGB" else "Y",
                                accent = if (colorizeWaveform) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                                onClick = onToggleColorizeWaveform
                            )
                        }
                    }
                }
            }
        }
    }
}

