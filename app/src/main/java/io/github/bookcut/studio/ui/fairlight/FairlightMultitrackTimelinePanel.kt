/**
 * BookCut Studio — Multitrack Audio Timeline, Automation Curve Lanes & Bus Rows (`ui.fairlight`).
 *
 * Renders the scrollable multitrack audio timeline ruler, In/Out range overlay, marker flags,
 * expandable per-track & per-bus automation curve lanes (`Fader`, `Pan`, `Mute`, `EQ`, `Plugin`
 * interactive keyframe drawing/dragging), Submix/Aux timeline strips, Main Bus timeline row, and
 * compact `M`/`S`/`R`/`L` track state buttons.
 *
 * 日本語:
 * BookCut Studio のマルチトラック・オーディオタイムライン、オートメーションレーン＆バストラック行（`ui.fairlight`）。
 * タイムラインルーラー、In/Out 範囲表示、マーカー、展開可能なトラック／バス別オートメーションカーブレーン
 * （フェーダー・パン・ミュート等のキーフレーム描画・ドラッグ編集）、Submix／Aux・Main バス行、
 * および小型トラック状態ボタン（`M`/`S`/`R`/`L`）を描画します。
 */
package io.github.bookcut.studio.ui.fairlight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import java.util.Locale
import kotlin.math.*

/**
 * Scrollable multitrack audio timeline with timecode ruler, markers, In/Out range bar, track rows, and bus lanes.
 * 日本語: タイムコードルーラー・マーカー・In/Out 範囲・各オーディオトラック行・バス行を統合描画するマルチトラックタイムライン。
 */
@Composable
internal fun FairlightMultitrackTimeline(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    fps: Double,
    zoom: Float,
    activeTool: FairlightEditTool,
    showVideoScroller: Boolean,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val headerWidth = 172.dp
    val safeZoom = (zoom.takeIf { it.isFinite() } ?: 1.15f).coerceIn(0.5f, 3.0f)
    val pxPerFrameDp = (2.8f * safeZoom).coerceIn(1.2f, 9.0f)
    val totalFrames = timeline.durationFrames.coerceAtLeast(240L)

    val maxCanvasPx = 160_000f
    val densityScale = density.density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val maxLaneDp = (maxCanvasPx / densityScale).dp.coerceAtLeast(680.dp)
    val rawLaneDp = (totalFrames.toFloat() * pxPerFrameDp).let { if (it.isFinite()) it else 680f }.dp
    val laneWidthDp = rawLaneDp.coerceIn(680.dp, maxLaneDp)
    val laneWidthPx = with(density) { laneWidthDp.toPx() }.coerceAtLeast(1f)
    val pxPerFramePx = (laneWidthPx / totalFrames.toFloat()).coerceAtLeast(0.001f)

    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()
    val curTotalFrames by rememberUpdatedState(totalFrames)
    val audioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        // Timecode Ruler Row (`pointerInput(Unit)` + `rememberUpdatedState`)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(ResolveColors.SubToolbarBg)
        ) {
            Box(
                modifier = Modifier
                    .width(headerWidth)
                    .fillMaxHeight()
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("Tracks / Automation / Bus", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
            }
            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            var rulerMenuOpen by remember { mutableStateOf(false) }
            var rulerMenuOffset by remember { mutableStateOf(Offset.Zero) }
            var rulerClickedFrame by remember { mutableStateOf(timeline.playheadFrame) }
            val curLaneWidthPx by rememberUpdatedState(laneWidthPx)

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .desktopContextMenu { offsetPx ->
                        rulerMenuOffset = offsetPx
                        val scrolledX = (offsetPx.x + hScroll.value.toFloat()).coerceAtLeast(0f)
                        val rawF = (scrolledX / curLaneWidthPx.coerceAtLeast(1f)) * curTotalFrames.toFloat()
                        rulerClickedFrame = if (rawF.isFinite()) {
                            rawF.roundToLong().coerceIn(0L, curTotalFrames)
                        } else {
                            timeline.playheadFrame
                        }
                        rulerMenuOpen = true
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(hScroll)
                ) {
                    Canvas(
                        modifier = Modifier
                            .width(laneWidthDp)
                            .fillMaxHeight()
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    if (offset.x.isFinite() && size.width > 0) {
                                        val rawF = (offset.x / size.width.toFloat()) * curTotalFrames.toFloat()
                                        if (rawF.isFinite()) {
                                            controller.seekTimelineFrame(rawF.roundToLong().coerceIn(0L, curTotalFrames))
                                        }
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                detectDragGestures { change, _ ->
                                    change.consume()
                                    val px = change.position.x
                                    if (px.isFinite() && size.width > 0) {
                                        val rawF = (px / size.width.toFloat()) * curTotalFrames.toFloat()
                                        if (rawF.isFinite()) {
                                            controller.seekTimelineFrame(rawF.roundToLong().coerceIn(0L, curTotalFrames))
                                        }
                                    }
                                }
                            }
                    ) {
                        if (size.width <= 2f || size.height <= 2f) return@Canvas
                        val mIn = timeline.markInFrame
                        val mOut = timeline.markOutFrame
                        if (mIn != null || mOut != null) {
                            val inX = ((mIn ?: 0L).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                            val outX = ((mOut ?: totalFrames).toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                            if (outX > inX) {
                                drawRect(
                                    color = Color(0x337DD3FC),
                                    topLeft = Offset(inX, 0f),
                                    size = Size((outX - inX).coerceAtLeast(2f), size.height)
                                )
                            }
                            if (mIn != null) {
                                drawLine(Color(0xFF7DD3FC), Offset(inX, 0f), Offset(inX, size.height), strokeWidth = 1.6f)
                            }
                            if (mOut != null) {
                                drawLine(Color(0xFF7DD3FC), Offset(outX, 0f), Offset(outX, size.height), strokeWidth = 1.6f)
                            }
                        }
                        val minFramesPerTick = (totalFrames + 1499L) / 1500L
                        val stepFrames = maxOf(24L, ((minFramesPerTick + 23L) / 24L) * 24L)
                        var f = 0L
                        while (f <= totalFrames) {
                            val x = (f.toFloat() / totalFrames.toFloat()) * size.width
                            drawLine(
                                color = ResolveColors.TextMuted,
                                start = Offset(x, size.height * 0.55f),
                                end = Offset(x, size.height),
                                strokeWidth = 1f
                            )
                            f += stepFrames
                        }
                        timeline.markers.forEach { m ->
                            val mx = (m.frameId.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                            drawCircle(ResolveColors.FairlightEqCyan, radius = 3.5f, center = Offset(mx, 6f))
                        }
                        val phX = (timeline.playheadFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                        val cap = Path().apply {
                            moveTo(phX - 5.dp.toPx(), 2.dp.toPx())
                            lineTo(phX + 5.dp.toPx(), 2.dp.toPx())
                            lineTo(phX, 10.dp.toPx())
                            close()
                        }
                        drawPath(cap, ResolveColors.CoralRed)
                        drawLine(ResolveColors.CoralRed, Offset(phX, 8.dp.toPx()), Offset(phX, size.height), strokeWidth = 1.5f)
                    }
                }

                ResolveCursorContextMenu(
                    expanded = rulerMenuOpen,
                    cursorOffsetPx = rulerMenuOffset,
                    onDismissRequest = { rulerMenuOpen = false },
                    items = listOf(
                        ResolveContextMenuEntry(
                            label = "Add Marker",
                            shortcut = "M",
                            isDividerAfter = true,
                            onClick = {
                                val targetF = rulerClickedFrame.coerceIn(0L, totalFrames)
                                mutateTimeline(controller, "Added Marker at frame $targetF") { tl ->
                                    val nextNum = tl.markers.size + 1
                                    val filtered = tl.markers.filterNot { it.frameId == targetF }
                                    tl.copy(
                                        markers = (filtered + MarkerModel(
                                            frameId = targetF,
                                            color = "Blue",
                                            name = "Marker $nextNum"
                                        )).sortedBy { it.frameId }
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Mark In Here",
                            shortcut = "I",
                            onClick = {
                                val targetF = rulerClickedFrame.coerceIn(0L, totalFrames)
                                mutateTimeline(controller, "Marked In at ${TimecodeUtils.framesToTimecode(targetF, fps)}") { tl ->
                                    val clearedOut = tl.markOutFrame?.takeIf { it > targetF }
                                    tl.copy(markInFrame = targetF, markOutFrame = clearedOut)
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Mark Out Here",
                            shortcut = "O",
                            onClick = {
                                val targetF = rulerClickedFrame.coerceIn(0L, totalFrames)
                                val exclusiveOut = (targetF + 1L).coerceAtLeast(1L)
                                mutateTimeline(controller, "Marked Out at ${TimecodeUtils.framesToTimecode(targetF, fps)}") { tl ->
                                    val clearedIn = tl.markInFrame?.takeIf { it < exclusiveOut }
                                    tl.copy(markInFrame = clearedIn, markOutFrame = exclusiveOut)
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Clear In and Out",
                            shortcut = "Alt+X",
                            enabled = timeline.markInFrame != null || timeline.markOutFrame != null,
                            isDividerAfter = true,
                            onClick = { controller.clearMarkInOut() }
                        ),
                        ResolveContextMenuEntry(
                            label = "Go to Timecode...",
                            shortcut = "=",
                            onClick = { controller.updateUi { it.copy(showGoToTimecodeHud = true) } }
                        )
                    )
                )
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Optional Docked Video Track Scroller Row above Audio Tracks
        if (showVideoScroller) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(Color(0xFF1A1D26))
            ) {
                Box(
                    modifier = Modifier
                        .width(headerWidth)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text("V1 Video Scroller", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF7CA7E0))
                }
                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .horizontalScroll(hScroll)
                ) {
                    val vClips = timeline.clips.filter { it.trackType == TrackType.VIDEO }
                    Canvas(
                        modifier = Modifier
                            .width(laneWidthDp)
                            .fillMaxHeight()
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val f = ((offset.x / size.width.coerceAtLeast(1).toFloat()) * curTotalFrames.toFloat())
                                        .roundToLong().coerceIn(0L, curTotalFrames)
                                    controller.seekTimelineFrame(f)
                                }
                            }
                    ) {
                        vClips.forEach { vc ->
                            val x0 = (vc.recordStartFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                            val w = ((vc.durationFrames.toFloat() / totalFrames.toFloat()) * size.width).coerceAtLeast(6f)
                            drawRect(Color(0xFF2D4F7C), Offset(x0, 3f), Size(w.coerceAtMost(size.width - x0), size.height - 6f))
                        }
                        val phX = (timeline.playheadFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                        drawLine(ResolveColors.CoralRed, Offset(phX, 0f), Offset(phX, size.height), strokeWidth = 1.5f)
                    }
                }
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        }

        // Scrollable Audio Track Rows (with Folder / Submix containment collapse & Automation Lanes!) + Submix/Aux Rows + B1 Bus Row
        val submixAndAuxBuses = remember(strips) {
            strips.filter {
                it.isBus &&
                    !it.busType.equals("Main", ignoreCase = true) &&
                    !it.label.equals("Bus 1", ignoreCase = true)
            }
        }
        val collapsedFolderIds = remember(audioTracks) {
            audioTracks.filter { it.isCollapsed }.map { it.id }.toSet()
        }
        val collapsedSubmixBuses = remember(submixAndAuxBuses) {
            submixAndAuxBuses.filter { it.isCollapsedInTimeline }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(vScroll)
        ) {
            audioTracks.forEach { track ->
                val trackStrip = strips.firstOrNull { !it.isBus && it.targetTrackOrBusId == track.id }
                val hiddenByFolder = track.folderTrackId != null && track.folderTrackId in collapsedFolderIds
                val hiddenBySubmix = trackStrip != null && collapsedSubmixBuses.any { sub ->
                    trackStrip.busDestination.equals(sub.id, ignoreCase = true) ||
                        trackStrip.busDestination.equals(sub.targetTrackOrBusId, ignoreCase = true) ||
                        trackStrip.busDestination.equals(sub.label, ignoreCase = true)
                }
                if (!hiddenByFolder && !hiddenBySubmix) {
                    val trackClips = timeline.clips.filter { it.trackType == TrackType.AUDIO && it.trackIndex == track.index }
                    FairlightAudioTrackRow(
                        state = state,
                        project = project,
                        track = track,
                        strip = trackStrip,
                        strips = strips,
                        clips = trackClips,
                        selectedClipIds = state.selectedTimelineClipIds,
                        playheadFrame = timeline.playheadFrame,
                        totalFrames = totalFrames,
                        fps = fps,
                        headerWidth = headerWidth,
                        laneWidthDp = laneWidthDp,
                        pxPerFramePx = pxPerFramePx,
                        hScroll = hScroll,
                        activeTool = activeTool,
                        controller = controller,
                        timeline = timeline
                    )
                    if (trackStrip?.showAutomationLane == true) {
                        FairlightAutomationCurveLane(
                            strip = trackStrip,
                            strips = strips,
                            playheadFrame = timeline.playheadFrame,
                            totalFrames = totalFrames,
                            headerWidth = headerWidth,
                            laneWidthDp = laneWidthDp,
                            hScroll = hScroll,
                            controller = controller
                        )
                    }
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                }
            }

            // Submix & Aux FlexBus Timeline Rows (with Submix Containment Collapse & Expandable Bus Automation!)
            var submixOrdinal = 0
            var auxOrdinal = 0
            submixAndAuxBuses.forEach { subBus ->
                val isSubmix = subBus.busType.equals("Submix", ignoreCase = true)
                val badgeText = if (isSubmix) {
                    submixOrdinal++
                    "S$submixOrdinal"
                } else {
                    auxOrdinal++
                    "X$auxOrdinal"
                }
                val memberTrackIndices = audioTracks.filter { tr ->
                    val ts = strips.firstOrNull { !it.isBus && it.targetTrackOrBusId == tr.id }
                    ts != null && (
                        ts.busDestination.equals(subBus.id, ignoreCase = true) ||
                            ts.busDestination.equals(subBus.targetTrackOrBusId, ignoreCase = true) ||
                            ts.busDestination.equals(subBus.label, ignoreCase = true) ||
                            ts.auxSends.any {
                                it.busId.equals(subBus.id, ignoreCase = true) ||
                                    it.busId.equals(subBus.label, ignoreCase = true)
                            }
                        )
                }.map { it.index }.toSet()
                FairlightSubmixOrAuxTimelineRow(
                    busStrip = subBus,
                    badgeCode = badgeText,
                    memberTrackIndices = memberTrackIndices,
                    strips = strips,
                    timeline = timeline,
                    playheadFrame = timeline.playheadFrame,
                    totalFrames = totalFrames,
                    headerWidth = headerWidth,
                    laneWidthDp = laneWidthDp,
                    hScroll = hScroll,
                    controller = controller
                )
                if (subBus.showAutomationLane) {
                    FairlightAutomationCurveLane(
                        strip = subBus,
                        strips = strips,
                        playheadFrame = timeline.playheadFrame,
                        totalFrames = totalFrames,
                        headerWidth = headerWidth,
                        laneWidthDp = laneWidthDp,
                        hScroll = hScroll,
                        controller = controller
                    )
                }
                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }

            // B1 Bus 1 Master Track Row (with Real Recorded Loudness History + Expandable Bus Automation!)
            val busStrip = strips.firstOrNull { it.isBus && (it.busType == "Main" || it.label == "Bus 1") } ?: strips.firstOrNull { it.isBus }
            FairlightBusTrackRow(
                busStrip = busStrip,
                strips = strips,
                timeline = timeline,
                loudness = state.loudnessReading,
                targetLoudnessLufs = project.settings.targetLoudnessLufs.toFloat(),
                playheadFrame = timeline.playheadFrame,
                totalFrames = totalFrames,
                headerWidth = headerWidth,
                laneWidthDp = laneWidthDp,
                hScroll = hScroll,
                controller = controller
            )
            if (busStrip?.showAutomationLane == true) {
                FairlightAutomationCurveLane(
                    strip = busStrip,
                    strips = strips,
                    playheadFrame = timeline.playheadFrame,
                    totalFrames = totalFrames,
                    headerWidth = headerWidth,
                    laneWidthDp = laneWidthDp,
                    hScroll = hScroll,
                    controller = controller
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        }
    }
}

/**
 * Interactive automation curve lane drawn beneath a track or bus row for keyframe creation and Pencil/drag editing.
 * 日本語: トラックやバス行の下に展開されるオートメーションカーブ編集レーン（ペンシル描画・キーフレームドラッグ対応）。
 */
@Composable
internal fun FairlightAutomationCurveLane(
    strip: FairlightChannelStrip,
    strips: List<FairlightChannelStrip>,
    playheadFrame: Long,
    totalFrames: Long,
    headerWidth: Dp,
    laneWidthDp: Dp,
    hScroll: ScrollState,
    controller: ResolveController
) {
    val param = strip.activeAutomationParam.ifBlank { "faderDb" }
    val points = (strip.automationCurves[param]
        ?: if (param == "faderDb") strip.automationCurves["fader"] else null)
        .orEmpty()
        .sortedBy { it.frameOffset }

    val (minVal, maxVal, unit) = when (param) {
        "panX" -> Triple(-1f, 1f, "Pan")
        "mute" -> Triple(0f, 1f, "Mute")
        "eqGainDb" -> Triple(-20f, 20f, "EQ dB")
        "faderTrimDb" -> Triple(-40f, 40f, "Trim dB")
        else -> Triple(-60f, 10f, "dB")
    }

    val curStrip by rememberUpdatedState(strip)
    val curStrips by rememberUpdatedState(strips)
    val curPoints by rememberUpdatedState(points)
    val curParam by rememberUpdatedState(param)
    val curTotalFrames by rememberUpdatedState(totalFrames)
    val curMin by rememberUpdatedState(minVal)
    val curMax by rememberUpdatedState(maxVal)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .background(Color(0xFF171920))
    ) {
        // Automation Header: Parameter Selector (`Fader | Pan | Mute | EQ`) + Clear
        Column(
            modifier = Modifier
                .width(headerWidth)
                .fillMaxHeight()
                .background(Color(0xFF1D2028))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Auto: $unit", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.CoralRed)
                Text(
                    text = "Clear",
                    fontSize = 8.sp,
                    color = ResolveColors.TextMuted,
                    modifier = Modifier.clickable {
                        mutateStrip(controller, strips, strip.id, "Cleared $param automation on ${strip.label}") { s ->
                            val nextMap = LinkedHashMap(s.automationCurves)
                            nextMap.remove(param)
                            if (param == "faderDb") nextMap.remove("fader")
                            s.copy(automationCurves = nextMap)
                        }
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf(
                    "faderDb" to "Fader",
                    "faderTrimDb" to "Trim",
                    "panX" to "Pan",
                    "mute" to "Mute",
                    "eqGainDb" to "EQ"
                ).forEach { (key, lbl) ->
                    SmallTrackStateButton(
                        text = lbl,
                        active = param == key,
                        activeBg = ResolveColors.CoralRed,
                        onClick = {
                            mutateStrip(controller, strips, strip.id) { it.copy(activeAutomationParam = key) }
                        }
                    )
                }
            }
        }
        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .horizontalScroll(hScroll)
        ) {
            Canvas(
                modifier = Modifier
                    .width(laneWidthDp)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { tap ->
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                val f = ((tap.x / w) * curTotalFrames.toFloat()).roundToLong().coerceIn(0L, curTotalFrames)
                                val v = (curMin + (1f - (tap.y / h).coerceIn(0f, 1f)) * (curMax - curMin)).coerceIn(curMin, curMax)
                                mutateStrip(controller, curStrips, curStrip.id) { s ->
                                    s.copy(automationCurves = upsertAutomationPoint(s.automationCurves, curParam, f, v))
                                }
                            },
                            onDoubleTap = { tap ->
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val f = ((tap.x / w) * curTotalFrames.toFloat()).roundToLong()
                                mutateStrip(controller, curStrips, curStrip.id) { s ->
                                    val curList = s.automationCurves[curParam].orEmpty()
                                    val filtered = curList.filterNot { abs(it.frameOffset - f) <= max(4L, curTotalFrames / 80L) }
                                    val nextMap = LinkedHashMap(s.automationCurves)
                                    nextMap[curParam] = filtered
                                    if (curParam == "faderDb") nextMap["fader"] = filtered
                                    s.copy(automationCurves = nextMap)
                                }
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        var dragIndex = -1
                        detectDragGestures(
                            onDragStart = { start ->
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                var bestIdx = -1
                                var bestDist = 26f
                                curPoints.forEachIndexed { idx, pt ->
                                    val px = (pt.frameOffset.toFloat() / curTotalFrames.toFloat()) * w
                                    val py = (1f - ((pt.value - curMin) / (curMax - curMin)).coerceIn(0f, 1f)) * h
                                    val d = hypot(start.x - px, start.y - py)
                                    if (d < bestDist) {
                                        bestDist = d
                                        bestIdx = idx
                                    }
                                }
                                dragIndex = bestIdx
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                val f = ((change.position.x / w) * curTotalFrames.toFloat()).roundToLong().coerceIn(0L, curTotalFrames)
                                val v = (curMin + (1f - (change.position.y / h).coerceIn(0f, 1f)) * (curMax - curMin)).coerceIn(curMin, curMax)
                                mutateStrip(controller, curStrips, curStrip.id) { s ->
                                    val pts = (s.automationCurves[curParam].orEmpty().sortedBy { it.frameOffset }).toMutableList()
                                    if (dragIndex in pts.indices) {
                                        pts[dragIndex] = pts[dragIndex].copy(frameOffset = f, value = v)
                                        val sorted = pts.sortedBy { it.frameOffset }
                                        dragIndex = sorted.indexOfFirst { it.frameOffset == f && it.value == v }.coerceAtLeast(0)
                                        val nextMap = LinkedHashMap(s.automationCurves)
                                        nextMap[curParam] = sorted
                                        if (curParam == "faderDb") nextMap["fader"] = sorted
                                        s.copy(automationCurves = nextMap)
                                    } else {
                                        s.copy(automationCurves = upsertAutomationPoint(s.automationCurves, curParam, f, v))
                                    }
                                }
                            }
                        )
                    }
            ) {
                if (size.width <= 2f || size.height <= 2f) return@Canvas
                val span = (maxVal - minVal).coerceAtLeast(0.001f)
                val zeroNorm = ((0f - minVal) / span).coerceIn(0f, 1f)
                val zeroY = (1f - zeroNorm) * size.height
                drawLine(Color(0xFF2B3040), Offset(0f, zeroY), Offset(size.width, zeroY), 1f)

                val curvePath = Path()
                if (points.isEmpty()) {
                    val baseV = when (param) {
                        "panX" -> strip.panX
                        "mute" -> 0f
                        "eqGainDb" -> 0f
                        "faderTrimDb" -> 0f
                        else -> strip.faderDb.coerceIn(minVal, maxVal)
                    }
                    val y = (1f - ((baseV - minVal) / span).coerceIn(0f, 1f)) * size.height
                    drawLine(ResolveColors.CoralRed.copy(alpha = 0.65f), Offset(0f, y), Offset(size.width, y), 1.5f)
                } else {
                    val firstY = (1f - ((points.first().value - minVal) / span).coerceIn(0f, 1f)) * size.height
                    curvePath.moveTo(0f, firstY)
                    points.forEach { pt ->
                        val px = (pt.frameOffset.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                        val py = (1f - ((pt.value - minVal) / span).coerceIn(0f, 1f)) * size.height
                        curvePath.lineTo(px, py)
                    }
                    val lastY = (1f - ((points.last().value - minVal) / span).coerceIn(0f, 1f)) * size.height
                    curvePath.lineTo(size.width, lastY)
                    drawPath(curvePath, ResolveColors.CoralRed, style = Stroke(width = 1.8f))

                    points.forEach { pt ->
                        val px = (pt.frameOffset.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                        val py = (1f - ((pt.value - minVal) / span).coerceIn(0f, 1f)) * size.height
                        drawCircle(Color.White, radius = 4.5f, center = Offset(px, py))
                        drawCircle(ResolveColors.CoralRed, radius = 2.8f, center = Offset(px, py))
                    }
                }

                val phX = (playheadFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                drawLine(ResolveColors.CoralRed, Offset(phX, 0f), Offset(phX, size.height), strokeWidth = 1.4f)
            }
        }
    }
}
/**
 * Timeline row representation for a `Submix` or `Aux` bus strip with automation lane support.
 * 日本語: オートメーションレーン展開に対応した `Submix`／`Aux` バス用タイムライン行コンポーネント。
 */
@Composable
internal fun FairlightSubmixOrAuxTimelineRow(
    busStrip: FairlightChannelStrip,
    badgeCode: String,
    memberTrackIndices: Set<Int>,
    strips: List<FairlightChannelStrip>,
    timeline: TimelineModel,
    playheadFrame: Long,
    totalFrames: Long,
    headerWidth: Dp,
    laneWidthDp: Dp,
    hScroll: ScrollState,
    controller: ResolveController
) {
    val isSubmix = busStrip.busType.equals("Submix", ignoreCase = true)
    val accentColor = if (isSubmix) ResolveColors.FairlightFxAmber else ResolveColors.FairlightEqCyan
    val memberClips = remember(timeline.clips, memberTrackIndices) {
        if (memberTrackIndices.isEmpty()) emptyList()
        else timeline.clips.filter { it.trackType == TrackType.AUDIO && it.trackIndex in memberTrackIndices && it.enabled }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(ResolveColors.PanelBodyBg)
    ) {
        Row(
            modifier = Modifier
                .width(headerWidth)
                .fillMaxHeight()
                .background(ResolveColors.PanelHeaderBg)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(accentColor)
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 7.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (isSubmix || memberTrackIndices.isNotEmpty()) {
                            Text(
                                text = if (busStrip.isCollapsedInTimeline) "▶" else "▼",
                                fontSize = 9.sp,
                                color = accentColor,
                                modifier = Modifier.clickable {
                                    mutateStrip(
                                        controller,
                                        strips,
                                        busStrip.id,
                                        "${if (!busStrip.isCollapsedInTimeline) "Collapsed" else "Expanded"} '${busStrip.label}' Member Tracks"
                                    ) { it.copy(isCollapsedInTimeline = !it.isCollapsedInTimeline) }
                                }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(2.dp))
                                .background(accentColor)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(badgeCode, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                        }
                        Text(
                            text = busStrip.label,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "-> ${busStrip.busDestination}",
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextMuted,
                        maxLines = 1
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SmallTrackStateButton(
                        text = "S",
                        active = busStrip.isSolo || busStrip.isSoloSafe,
                        activeBg = if (busStrip.isSoloSafe && !busStrip.isSolo) ResolveColors.FairlightSoloSafeBlue else ResolveColors.FairlightSoloYellow,
                        activeTextColor = if (busStrip.isSoloSafe && !busStrip.isSolo) Color.White else Color.Black,
                        onClick = {
                            mutateStrip(controller, strips, busStrip.id, "${if (!busStrip.isSolo) "Soloed" else "Unsoloed"} '${busStrip.label}'") {
                                it.copy(isSolo = !it.isSolo)
                            }
                        }
                    )
                    SmallTrackStateButton(
                        text = "SS",
                        active = busStrip.isSoloSafe,
                        activeBg = ResolveColors.FairlightSoloSafeBlue,
                        onClick = {
                            mutateStrip(controller, strips, busStrip.id) { it.copy(isSoloSafe = !it.isSoloSafe) }
                        }
                    )
                    SmallTrackStateButton(
                        text = "M",
                        active = busStrip.isMuted,
                        activeBg = ResolveColors.FairlightMuteRed,
                        onClick = {
                            mutateStrip(controller, strips, busStrip.id) { it.copy(isMuted = !it.isMuted) }
                        }
                    )
                    SmallTrackStateButton(
                        text = "Auto",
                        active = busStrip.showAutomationLane,
                        activeBg = ResolveColors.CoralRed,
                        onClick = {
                            mutateStrip(controller, strips, busStrip.id) { it.copy(showAutomationLane = !it.showAutomationLane) }
                        }
                    )
                    if (memberTrackIndices.isNotEmpty()) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${memberTrackIndices.size} trk",
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            color = accentColor
                        )
                    }
                }
            }
        }

        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .horizontalScroll(hScroll)
        ) {
            Canvas(
                modifier = Modifier
                    .width(laneWidthDp)
                    .fillMaxHeight()
                    .background(Color(0xFF1C1F26))
            ) {
                if (size.width <= 2f || size.height <= 2f) return@Canvas
                val durF = totalFrames.coerceAtLeast(1L).toFloat()
                memberClips.forEach { mc ->
                    val x0 = (mc.recordStartFrame.toFloat() / durF).coerceIn(0f, 1f) * size.width
                    val w = ((mc.durationFrames.toFloat() / durF) * size.width).coerceAtLeast(4f)
                    drawRect(
                        color = accentColor.copy(alpha = if (busStrip.isCollapsedInTimeline) 0.34f else 0.16f),
                        topLeft = Offset(x0, size.height * 0.2f),
                        size = Size(w.coerceAtMost(size.width - x0), size.height * 0.6f)
                    )
                }
                val faderNorm = ((busStrip.faderDb.coerceIn(-60f, 10f) + 60f) / 70f).coerceIn(0f, 1f)
                val lineY = (1f - faderNorm) * size.height
                drawLine(accentColor.copy(alpha = 0.55f), Offset(0f, lineY), Offset(size.width, lineY), strokeWidth = 1.2f)
                val phX = (playheadFrame.toFloat() / durF).coerceIn(0f, 1f) * size.width
                drawLine(ResolveColors.CoralRed, Offset(phX, 0f), Offset(phX, size.height), strokeWidth = 1.5f)
            }
        }
    }
}

/**
 * Timeline row representation for a Main output bus strip with master automation curve access.
 * 日本語: メイン出力バス用のタイムライン行およびマスターオートメーション展開コンポーネント。
 */
@Composable
internal fun FairlightBusTrackRow(
    busStrip: FairlightChannelStrip?,
    strips: List<FairlightChannelStrip>,
    timeline: TimelineModel,
    loudness: LoudnessMeterReading,
    targetLoudnessLufs: Float,
    playheadFrame: Long,
    totalFrames: Long,
    headerWidth: Dp,
    laneWidthDp: Dp,
    hScroll: ScrollState,
    controller: ResolveController
) {
    val safeIntLufs = (loudness.integratedLufs.takeIf { it.isFinite() } ?: -60f).coerceIn(-70f, 6f)
    val historyEntries = remember(timeline.loudnessHistoryLufs) {
        timeline.loudnessHistoryLufs.entries.sortedBy { it.key }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp)
            .background(ResolveColors.PanelBodyBg)
    ) {
        Row(
            modifier = Modifier
                .width(headerWidth)
                .fillMaxHeight()
                .background(ResolveColors.PanelHeaderBg)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(ResolveColors.CoralRed)
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 7.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(2.dp))
                                .background(ResolveColors.CoralRed)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text("B1", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Text(busStrip?.label ?: "Bus 1", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                    }
                    if (busStrip != null) {
                        SmallTrackStateButton(
                            text = "Auto",
                            active = busStrip.showAutomationLane,
                            activeBg = ResolveColors.CoralRed,
                            onClick = {
                                mutateStrip(controller, strips, busStrip.id) {
                                    it.copy(showAutomationLane = !it.showAutomationLane)
                                }
                            }
                        )
                    }
                }
                Text(
                    text = "Int ${"%.1f".format(Locale.US, safeIntLufs)} LUFS",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.FairlightEqCyan
                )
            }
        }

        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Real Recorded `timeline.loudnessHistoryLufs` Curve Lane
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .horizontalScroll(hScroll)
        ) {
            Canvas(
                modifier = Modifier
                    .width(laneWidthDp)
                    .fillMaxHeight()
                    .background(Color(0xFF1F1C20))
            ) {
                if (size.width <= 2f || size.height <= 2f) return@Canvas
                val durF = totalFrames.coerceAtLeast(1L).toFloat()
                val targetY = (1f - ((targetLoudnessLufs.coerceIn(-60f, 0f) + 60f) / 60f)) * size.height
                drawLine(
                    color = ResolveColors.CoralRed.copy(alpha = 0.45f),
                    start = Offset(0f, targetY),
                    end = Offset(size.width, targetY),
                    strokeWidth = 1f
                )

                if (historyEntries.isNotEmpty()) {
                    val path = Path()
                    val fill = Path()
                    historyEntries.forEachIndexed { idx, (frameKey, lufsVal) ->
                        val x = (frameKey.toFloat() / durF).coerceIn(0f, 1f) * size.width
                        val y = (1f - ((lufsVal.coerceIn(-60f, 0f) + 60f) / 60f)) * size.height
                        if (idx == 0) {
                            path.moveTo(x, y)
                            fill.moveTo(x, size.height)
                            fill.lineTo(x, y)
                        } else {
                            path.lineTo(x, y)
                            fill.lineTo(x, y)
                        }
                        if (idx == historyEntries.lastIndex) {
                            fill.lineTo(x, size.height)
                            fill.close()
                        }
                    }
                    drawPath(fill, ResolveColors.FairlightEqCyan.copy(alpha = 0.18f))
                    drawPath(path, ResolveColors.FairlightEqCyan, style = Stroke(width = 1.7f))
                } else {
                    val curY = (1f - ((safeIntLufs.coerceIn(-60f, 0f) + 60f) / 60f)) * size.height
                    drawLine(
                        color = ResolveColors.FairlightEqCyan.copy(alpha = 0.45f),
                        start = Offset(0f, curY),
                        end = Offset(size.width, curY),
                        strokeWidth = 1.2f
                    )
                }

                val phX = (playheadFrame.toFloat() / durF).coerceIn(0f, 1f) * size.width
                drawLine(ResolveColors.CoralRed, Offset(phX, 0f), Offset(phX, size.height), strokeWidth = 1.5f)
            }
        }
    }
}

/**
 * Compact monospace toggle badge (`R`, `S`, `M`, `L`) shared across audio track headers and mixer strips.
 * 日本語: トラックヘッダーおよびミキサーストリップ共通の小型状態切替ボタン（`R`／`S`／`M`／`L`）。
 */
@Composable
internal fun SmallTrackStateButton(
    text: String,
    active: Boolean,
    activeBg: Color,
    activeTextColor: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .height(18.dp)
            .widthIn(min = 19.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(if (active) activeBg else ResolveColors.InputFieldBg)
            .border(0.5.dp, if (active) activeBg else ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = if (active) activeTextColor else ResolveColors.TextSecondary
        )
    }
}
