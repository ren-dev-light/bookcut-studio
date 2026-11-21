/**
 * BookCut Studio — Multi-Track NLE Timeline Container, Ruler & Track Stack (`EditMultiTrackTimelineArea.kt`).
 *
 * Coordinates the scrollable multi-track timeline workspace (`STn..ST1` Subtitle tracks, `Vn..V1` Video
 * tracks, `A1..An` Audio tracks), asynchronous 64x36 video/multicam filmstrip thumbnail decoding,
 * `160,000px` GPU/Layout constraint safety clamping, nested Compound Clip breadcrumb navigation,
 * scrollable Timecode Ruler with Red/Blue Render Cache status bar, height-synchronized Track Headers and
 * Inline Curve Drawers, continuous Coral-Red Playhead, live cross-track Marquee selection box, and
 * cursor-anchored Retime / Editorial context menus.
 *
 * 【日本語概要】
 * BookCut Studio — マルチトラックNLEタイムラインコンテナ・ルーラー＆トラックスタック (`EditMultiTrackTimelineArea.kt`)。
 * 字幕 (`STn..ST1`)・映像 (`Vn..V1`)・音声 (`A1..An`) の3層トラック構成、非同期64x36フィルムストリップサムネイルデコード
 * （マルチカムアングル対応）、160,000pxキャンバス幅安全上限、ネストされた複合クリップのパンくずナビゲーション、
 * 赤／青レンダーキャッシュバー付きタイムコードルーラー、インラインカーブドロワーと高さ同期されたトラックヘッダー列、
 * 連続プレイヘッド線、トラック横断マーキー選択矩形、およびリタイム／コンテキストメニューを統合管理します。
 */

package io.github.bookcut.studio.ui.edit

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TimelinePointerZoneKind
import io.github.bookcut.studio.engine.nle.TrackHoverHitResult
import io.github.bookcut.studio.engine.nle.TrimOperation
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import io.github.bookcut.studio.ui.viewer.ViewerTrimHudInfo
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Multi-track NLE timeline workspace panel handling empty-timeline drop creation, async thumbnail
 * caching, cursor-anchored zoom/pan gestures, ruler scrubbing, track header synchronization, and
 * per-lane [EditTrackLaneCanvas] + [EditInlineClipCurveDrawer] composition.
 *
 * 【日本語】空タイムラインへのドロップ新規作成、非同期サムネイルキャッシュ、カーソル基準ズーム／パン、ルーラースクラブ、
 * トラックヘッダーと各レーンキャンバス／インラインカーブドロワーの同期描画を担うマルチトラックタイムライン本体。
 */
@Composable
internal fun EditMultiTrackTimelineArea(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    timeline: TimelineModel?,
    dropHitState: TimelineDropHitState,
    onUpdateTrimHud: (ViewerTrimHudInfo?) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDragActive = state.activeDragPayload != null

    if (timeline == null) {
        Box(
            modifier = modifier
                .background(ResolveColors.PanelBodyBg)
                .border(
                    width = if (isDragActive) 1.5.dp else 0.dp,
                    color = if (isDragActive) ResolveColors.CoralRed else Color.Transparent
                )
                .onGloballyPositioned { coords ->
                    val pos = coords.positionInRoot()
                    val sz = coords.size
                    dropHitState.timelineBoundsInRoot = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                    dropHitState.lanesOriginInRoot = Offset.Zero
                    dropHitState.orderedTracks = emptyList()
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isDragActive) "Release to Create Timeline 1 & Place Clip" else "No Timeline Open",
                    fontSize = 13.sp,
                    color = if (isDragActive) ResolveColors.CoralRed else ResolveColors.TextSecondary
                )
                Text(
                    text = "Drag any clip from Media Pool here, click Insert / Append above, or create an empty timeline.",
                    fontSize = 10.sp,
                    color = ResolveColors.TextMuted
                )
                ResolvePillButton(
                    text = "Create New Timeline",
                    isPrimaryAccent = true,
                    onClick = { controller.updateUi { it.copy(showNewTimelineDialog = true) } }
                )
            }
        }
        return
    }

    val context = LocalContext.current
    val project = state.activeProject
    val rawFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
    val fps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val mediaById = remember(project.mediaPool) { project.mediaPool.associateBy { it.id } }
    val textMeasurer = rememberTextMeasurer()

    // Async decode filmstrip thumbnails for timeline video clips (64x36) honoring state.timelineThumbnailMode — サムネイル表示モードに応じた64x36フィルムストリップ非同期デコード
    val clipThumbMap = remember { mutableStateMapOf<String, ImageBitmap>() }
    val videoClipSignatures = remember(timeline.clips) {
        timeline.clips
            .filter { it.trackType == TrackType.VIDEO && it.mediaPoolItemId != null }
            .map { "${it.id}:${it.mediaPoolItemId}:${it.sourceStartFrame}:${it.durationFrames}:${it.activeMulticamVideoAngle}" }
    }
    LaunchedEffect(videoClipSignatures, project.mediaPool.size, state.timelineThumbnailMode) {
        if (state.timelineThumbnailMode == "Off") return@LaunchedEffect
        val videoClips = timeline.clips.filter { it.trackType == TrackType.VIDEO && it.mediaPoolItemId != null }
        for (vc in videoClips) {
            val mItem = vc.mediaPoolItemId?.let { mediaById[it] } ?: continue
            val dur = vc.durationFrames.coerceAtLeast(1L)
            val startF = vc.sourceStartFrame.coerceAtLeast(0L)
            val endF = vc.computeSourceFrameAt((vc.recordEndFrame - 1L).coerceAtLeast(vc.recordStartFrame))
            val sampleFrames = when (state.timelineThumbnailMode) {
                "Head" -> listOf(startF)
                "HeadTail" -> listOf(startF, endF).distinct()
                else -> listOf(
                    startF,
                    vc.computeSourceFrameAt(vc.recordStartFrame + dur / 4L),
                    vc.computeSourceFrameAt(vc.recordStartFrame + dur / 2L),
                    vc.computeSourceFrameAt(vc.recordStartFrame + (dur * 3L) / 4L),
                    endF
                ).distinct()
            }
            for (sf in sampleFrames) {
                val key = "${vc.mediaPoolItemId}_${vc.activeMulticamVideoAngle}_$sf"
                if (clipThumbMap.containsKey(key)) continue
                val (decodeItem, decodeFrame) = if (mItem.type == MediaItemType.MULTICAM_CLIP && mItem.multicamAngles.isNotEmpty()) {
                    val matchingAngles = mItem.multicamAngles
                        .filter { it.angleIndex == vc.activeMulticamVideoAngle }
                        .sortedBy { it.timelineStartOffsetFrames }
                    val resolvedAngle = if (matchingAngles.size > 1) {
                        matchingAngles.lastOrNull { sf >= it.timelineStartOffsetFrames } ?: matchingAngles.first()
                    } else {
                        matchingAngles.firstOrNull()
                            ?: mItem.multicamAngles.getOrElse(vc.activeMulticamVideoAngle.coerceAtLeast(0)) { mItem.multicamAngles.first() }
                    }
                    val angMedia = mediaById[resolvedAngle.mediaItemId] ?: mItem
                    val angFrame = (sf - resolvedAngle.timelineStartOffsetFrames + resolvedAngle.syncOffsetFrames)
                        .coerceIn(0L, (angMedia.durationFrames - 1L).coerceAtLeast(0L))
                    angMedia to angFrame
                } else {
                    mItem to sf
                }
                val bmp = withContext(Dispatchers.IO) {
                    val px = RealMediaDecoder.decodeFramePixels(
                        context = context,
                        item = decodeItem,
                        frameIndex = decodeFrame,
                        width = 64,
                        height = 36,
                        scalingPreset = project.settings.inputMismatchBehavior,
                        precision = DecodePrecision.THUMBNAIL,
                        mediaPool = project.mediaPool
                    )
                    Bitmap.createBitmap(px, 64, 36, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                clipThumbMap[key] = bmp
            }
        }
    }

    // Visual track ordering:
    // Top: Subtitle tracks (STn..ST1), Middle: Video tracks descending (Vn..V1), Bottom: Audio tracks ascending (A1..An) — 上段：字幕(STn..ST1)、中段：映像(Vn..V1)、下段：音声(A1..An)
    val orderedTracks = remember(timeline.tracks) {
        val subs = timeline.tracks.filter { it.type == TrackType.SUBTITLE }.sortedByDescending { it.index }
        val vids = timeline.tracks.filter { it.type == TrackType.VIDEO }.sortedByDescending { it.index }
        val auds = timeline.tracks.filter { it.type == TrackType.AUDIO }.sortedBy { it.index }
        subs + vids + auds
    }

    // CRITICAL Constraints > 262,142px crash guard: cap canvas width to 160,000px!
    val safeEditZoom = state.editTimelineZoom.takeIf { it.isFinite() }?.coerceIn(0.25f, 6.0f) ?: 1.0f
    val rawPxPerFrame = (3.2f * safeEditZoom).coerceIn(0.6f, 24f)
    val totalFrames = max(timeline.durationFrames + 96L, 300L)
    val maxCanvasPx = 160_000f
    val pxPerFrame = if (totalFrames.toFloat() * rawPxPerFrame > maxCanvasPx) {
        (maxCanvasPx / totalFrames.coerceAtLeast(1L).toFloat()).coerceAtLeast(0.01f)
    } else {
        rawPxPerFrame
    }
    val canvasWidthPx = (totalFrames.toFloat() * pxPerFrame).coerceIn(900f, maxCanvasPx)
    val density = LocalDensity.current
    val canvasWidthDp = with(density) { canvasWidthPx.toDp() }

    val hScroll = rememberScrollState()
    val vScroll = rememberScrollState()
    var lanesViewportWidthPx by remember { mutableFloatStateOf(1200f) }
    var contextMenuOpen by remember { mutableStateOf(false) }
    var contextMenuCursorOffset by remember { mutableStateOf(Offset.Zero) }
    var contextMenuClickedFrame by remember { mutableLongStateOf(0L) }
    var contextMenuClickedTrack by remember { mutableStateOf<TimelineTrack?>(null) }
    var duplicateGhost by remember { mutableStateOf<DuplicateClipGhost?>(null) }
    var marqueeRect by remember { mutableStateOf<TimelineMarqueeRect?>(null) }
    var retimeBadgeMenuClipId by remember { mutableStateOf<String?>(null) }
    var retimeBadgeMenuOffset by remember { mutableStateOf(Offset.Zero) }
    var rulerMenuOpen by remember { mutableStateOf(false) }
    var rulerMenuOffset by remember { mutableStateOf(Offset.Zero) }
    var rulerClickedFrame by remember { mutableLongStateOf(0L) }

    val subHeightPx = with(density) { 34.dp.toPx() }
    val regHeightPx = with(density) { 54.dp.toPx() }
    val curveHeightPx = with(density) { 92.dp.toPx() }
    val dividerHeightPx = with(density) { 1.dp.toPx() }
    SideEffect {
        dropHitState.hScrollPx = hScroll.value
        dropHitState.vScrollPx = vScroll.value
        dropHitState.pxPerFrame = pxPerFrame
        dropHitState.orderedTracks = orderedTracks
        dropHitState.subtitleLaneHeightPx = subHeightPx
        dropHitState.regularLaneHeightPx = regHeightPx
        dropHitState.inlineCurveHeightPx = curveHeightPx
    }

    val trackVerticalBands: List<Pair<TimelineTrack, ClosedFloatingPointRange<Float>>> = remember(
        orderedTracks,
        timeline.clips,
        subHeightPx,
        regHeightPx,
        curveHeightPx,
        dividerHeightPx
    ) {
        var cursorY = 0f
        orderedTracks.map { tr ->
            val hPx = if (tr.type == TrackType.SUBTITLE) subHeightPx else regHeightPx
            val hasCurve = timeline.clips.any { it.trackType == tr.type && it.trackIndex == tr.index && it.showInlineCurves }
            val band = cursorY..(cursorY + hPx)
            cursorY += hPx + (if (hasCurve) curveHeightPx else 0f) + dividerHeightPx
            tr to band
        }
    }

    val primarySelectedClip: TimelineClip? = remember(timeline.clips, state.selectedTimelineClipIds) {
        timeline.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
            ?: timeline.clips.firstOrNull { it.id in state.selectedTimelineClipIds }
    }
    val selectedCompoundOrTimelineMedia: MediaPoolItem? = remember(primarySelectedClip, mediaById) {
        primarySelectedClip?.mediaPoolItemId?.let { mediaById[it] }?.takeIf {
            it.linkedTimelineId != null && (it.type == MediaItemType.COMPOUND_CLIP || it.type == MediaItemType.TIMELINE)
        }
    }
    val selectedMulticamMedia: MediaPoolItem? = remember(primarySelectedClip, mediaById) {
        primarySelectedClip?.mediaPoolItemId?.let { mediaById[it] }?.takeIf { it.type == MediaItemType.MULTICAM_CLIP }
    }

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(
                width = if (isDragActive) 1.5.dp else 0.dp,
                color = if (isDragActive) ResolveColors.CoralRed else Color.Transparent
            )
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                val sz = coords.size
                dropHitState.timelineBoundsInRoot = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
            }
            .resolveViewportGestures(
                onCursorAnchoredZoom = { factor, _ ->
                    val safeFactor = factor.takeIf { it.isFinite() && it > 0f } ?: 1f
                    controller.updateUi { ui ->
                        val cur = ui.editTimelineZoom.takeIf { it.isFinite() } ?: 1f
                        ui.copy(editTimelineZoom = (cur * safeFactor).coerceIn(0.25f, 6.0f))
                    }
                },
                onPanPx = { dx, _ ->
                    if (dx.isFinite()) {
                        val next = (hScroll.value + dx.roundToInt()).coerceIn(0, hScroll.maxValue)
                        hScroll.dispatchRawDelta((next - hScroll.value).toFloat())
                    }
                }
            )
    ) {
        // Compound Clip / Nested Timeline Breadcrumb Navigation Bar (`Timeline 1 > Compound Clip 1`)
        if (state.timelineStackBreadcrumbs.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .background(Color(0xFF1F222A))
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Layers,
                    contentDescription = "Timeline Stack",
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier.size(13.dp)
                )
                state.timelineStackBreadcrumbs.forEach { parentTlId ->
                    val parentName = project.timelines.firstOrNull { it.id == parentTlId }?.name ?: "Parent Timeline"
                    Text(
                        text = parentName,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = ResolveColors.TextSecondary,
                        modifier = Modifier.clickable {
                            ResolveEditorialActions.closeNestedTimelineToBreadcrumb(state, controller, parentTlId)
                        }
                    )
                    Text("›", fontSize = 11.sp, color = ResolveColors.TextMuted)
                }
                Text(
                    text = timeline.name,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.CoralRed
                )
                Spacer(Modifier.weight(1f))
                ResolvePillButton(
                    text = "← Close Nested Timeline",
                    height = 18.dp,
                    onClick = {
                        ResolveEditorialActions.closeNestedTimelineToBreadcrumb(
                            state,
                            controller,
                            state.timelineStackBreadcrumbs.lastOrNull()
                        )
                    }
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        }

        // Inline Retime Controls Bar (`Ctrl+R`) when a selected clip has `showRetimeControls == true`
        if (primarySelectedClip?.showRetimeControls == true) {
            EditRetimeControlsStrip(
                clip = primarySelectedClip,
                timeline = timeline,
                state = state,
                controller = controller
            )
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        }

        // Top Header + Timecode Ruler Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
        ) {
            // Left Track Creation Header (196dp)
            Row(
                modifier = Modifier
                    .width(196.dp)
                    .fillMaxHeight()
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TrackAddMiniButton("+V") {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Video Track") { p ->
                        p.copy(timelines = p.timelines.map { if (it.id == timeline.id) TimelineEditEngine.addTrack(it, TrackType.VIDEO) else it })
                    }
                }
                TrackAddMiniButton("+A") {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Audio Track") { p ->
                        p.copy(timelines = p.timelines.map { if (it.id == timeline.id) TimelineEditEngine.addTrack(it, TrackType.AUDIO) else it })
                    }
                }
                TrackAddMiniButton("+ST") {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Subtitle Track") { p ->
                        p.copy(timelines = p.timelines.map { if (it.id == timeline.id) TimelineEditEngine.addTrack(it, TrackType.SUBTITLE) else it })
                    }
                }
                Spacer(Modifier.weight(1f))
                if (state.selectedTimelineClipIds.size >= 1) {
                    TrackAddMiniButton("CMP") {
                        val selIds = state.selectedTimelineClipIds
                        val compNum = project.mediaPool.count { it.type == MediaItemType.COMPOUND_CLIP } + 1
                        val effExpand = state.editLinkedSelection && !state.unlinkedSelectionOverride
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created Compound Clip $compNum") { p ->
                            TimelineEditEngine.createCompoundClip(
                                project = p,
                                timelineId = timeline.id,
                                selectedClipIds = selIds,
                                compoundName = "Compound Clip $compNum",
                                binId = SourceTapeHelper.writableTargetBinId(state.selectedBinId, p.bins),
                                expandLinked = effExpand
                            )
                        }
                    }
                }
            }

            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Scrollable Timecode Ruler (stable pointerInput(Unit) + rememberUpdatedState + cursor-anchored Ruler Context Menu + 3.dp Render Cache Bar)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                val curPxPerFrame by rememberUpdatedState(pxPerFrame.coerceAtLeast(0.01f))
                val curSnap by rememberUpdatedState(state.editSnappingEnabled)
                val curTimeline by rememberUpdatedState(timeline)
                val curController by rememberUpdatedState(controller)
                val curHScroll by rememberUpdatedState(hScroll.value)

                fun snapFrameIfEnabled(rawFrame: Long): Long {
                    if (!curSnap) return rawFrame.coerceAtLeast(0L)
                    val snapPts = buildList {
                        add(0L)
                        curTimeline.clips.forEach {
                            add(it.recordStartFrame)
                            add(it.recordEndFrame)
                        }
                        curTimeline.markers.forEach { add(it.frameId) }
                    }
                    val rawThresh = 8f / curPxPerFrame
                    val thresholdFrames = (if (rawThresh.isFinite()) rawThresh.roundToLong() else 1L).coerceAtLeast(1L)
                    val nearest = snapPts.minByOrNull { abs(it - rawFrame) }
                    return if (nearest != null && abs(nearest - rawFrame) <= thresholdFrames) nearest else rawFrame.coerceAtLeast(0L)
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(hScroll)
                ) {
                    Canvas(
                        modifier = Modifier
                            .width(canvasWidthDp)
                            .fillMaxHeight()
                            .desktopContextMenu { clickPos ->
                                val rawF = clickPos.x / curPxPerFrame
                                val f = (if (rawF.isFinite()) rawF.roundToLong() else 0L).coerceAtLeast(0L)
                                rulerClickedFrame = f
                                rulerMenuOffset = Offset(
                                    x = (clickPos.x - curHScroll.toFloat()).coerceAtLeast(0f),
                                    y = clickPos.y.coerceAtLeast(0f)
                                )
                                rulerMenuOpen = true
                            }
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = { pos ->
                                        val rawF = pos.x / curPxPerFrame
                                        val raw = if (rawF.isFinite()) rawF.roundToLong() else 0L
                                        curController.seekTimelineFrame(snapFrameIfEnabled(raw))
                                    },
                                    onDoubleTap = { pos ->
                                        val rawF = pos.x / curPxPerFrame
                                        val raw = if (rawF.isFinite()) rawF.roundToLong() else 0L
                                        val tol = (10f / curPxPerFrame).roundToLong().coerceAtLeast(1L)
                                        val hitMk = curTimeline.markers.minByOrNull { abs(it.frameId - raw) }
                                            ?.takeIf { abs(it.frameId - raw) <= tol }
                                        if (hitMk != null) {
                                            curController.updateUi {
                                                it.copy(
                                                    showModifyMarkerDialog = true,
                                                    editingMarkerFrame = hitMk.frameId,
                                                    editingMarkerClipId = null
                                                )
                                            }
                                        }
                                    }
                                )
                            }
                            .pointerInput(Unit) {
                                detectDragGestures { change, _ ->
                                    change.consume()
                                    val rawF = change.position.x / curPxPerFrame
                                    val raw = if (rawF.isFinite()) rawF.roundToLong() else 0L
                                    curController.seekTimelineFrame(snapFrameIfEnabled(raw))
                                }
                            }
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 4f || h <= 4f) return@Canvas

                        // Mark In / Out Range Band
                        if (timeline.markInFrame != null || timeline.markOutFrame != null) {
                            val xIn = (timeline.markInFrame ?: 0L) * pxPerFrame
                            val xOut = (timeline.markOutFrame ?: timeline.durationFrames) * pxPerFrame
                            if (xOut >= xIn) {
                                drawRect(Color(0x44E64B3D), Offset(xIn, 0f), Size((xOut - xIn).coerceAtLeast(2f), h))
                            }
                        }

                        // Dynamic tick scaling so totalFrames / minorStepFrames <= 1500
                        val minAllowedStep = ((totalFrames / 1400L) + 1L).coerceAtLeast(1L)
                        val baseMajor = when {
                            pxPerFrame >= 8f -> 12L
                            pxPerFrame >= 3f -> 24L
                            pxPerFrame >= 1.2f -> 48L
                            pxPerFrame >= 0.4f -> 120L
                            else -> 300L
                        }
                        val minorStepFrames = maxOf((baseMajor / 4L).coerceAtLeast(1L), minAllowedStep)
                        val majorStepFrames = minorStepFrames * 4L

                        val visLeft = hScroll.value.toFloat() - 120f
                        val visRight = hScroll.value.toFloat() + lanesViewportWidthPx + 120f
                        val startStepIdx = if (visLeft > 0f) floor(visLeft / (minorStepFrames * pxPerFrame)).toLong().coerceAtLeast(0L) else 0L
                        var f = startStepIdx * minorStepFrames

                        while (f <= totalFrames) {
                            val x = f * pxPerFrame
                            if (x > visRight) break
                            val isMajor = f % majorStepFrames == 0L
                            drawLine(
                                color = if (isMajor) ResolveColors.TextMuted else ResolveColors.SubtleBorder,
                                start = Offset(x, if (isMajor) h * 0.48f else h * 0.72f),
                                end = Offset(x, h),
                                strokeWidth = 1f
                            )
                            if (isMajor && x >= 0f && x + 42f < w) {
                                val tc = TimecodeUtils.framesToTimecode(f, fps, timeline.startTimecode)
                                safeDrawText(
                                    textMeasurer = textMeasurer,
                                    text = tc,
                                    topLeft = Offset(x + 3f, 1f),
                                    style = TextStyle(
                                        color = ResolveColors.TextMuted,
                                        fontSize = 8.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    maxWidthPx = (w - x - 4f)
                                )
                            }
                            f += minorStepFrames
                        }

                        // Red / Blue Render Cache Bar (`3.dp` along bottom edge of timeline ruler) — ルーラー下端の赤（未キャッシュ）／青（キャッシュ済）レンダーキャッシュバー
                        val renderCacheMode = project.settings.renderCacheMode
                        if (renderCacheMode != "None") {
                            val cacheBarH = 3.dp.toPx()
                            val cacheBarY = (h - cacheBarH).coerceAtLeast(0f)
                            val cachedColor = Color(0xFF3DA5F5)
                            val uncachedColor = Color(0xFFEE5340)
                            val enabledVideoTrackSet = timeline.tracks
                                .filter { it.type == TrackType.VIDEO && it.isEnabled }
                                .map { it.index }
                                .toSet()
                            timeline.clips
                                .filter { it.trackType == TrackType.VIDEO && it.enabled && it.trackIndex in enabledVideoTrackSet }
                                .sortedBy { it.trackIndex }
                                .forEach { vClip ->
                                    val cx0 = vClip.recordStartFrame * pxPerFrame
                                    val ccw = (vClip.durationFrames * pxPerFrame).coerceAtLeast(2f)
                                    if (cx0 + ccw < visLeft || cx0 > visRight) return@forEach

                                    val needsCache = when (renderCacheMode) {
                                        "User" -> vClip.renderCacheColorOutput == "On" || vClip.renderCacheFusionOutput == "On"
                                        "Smart" -> !(vClip.renderCacheColorOutput == "Off" && vClip.renderCacheFusionOutput == "Off") && (
                                            vClip.renderCacheColorOutput == "On" ||
                                                vClip.renderCacheFusionOutput == "On" ||
                                                vClip.effects.any { fx -> fx.enabled } ||
                                                abs(vClip.properties.speedPercent - 100f) > 0.05f ||
                                                vClip.properties.reverseSpeed ||
                                                vClip.speedPoints.isNotEmpty() ||
                                                vClip.properties.stabilizationEnabled ||
                                                !TimelineFrameCompositor.isFusionPassthrough(vClip.fusionComposition) ||
                                                TimelineFrameCompositor.isColorGraphModified(vClip.colorNodeGraph) ||
                                                !vClip.inputSizing.isIdentity() ||
                                                vClip.colorKeyframes.isNotEmpty()
                                            )
                                        else -> false
                                    }
                                    if (needsCache) {
                                        val barStart = max(max(0f, visLeft), cx0)
                                        val barEnd = min(min(w, visRight), cx0 + ccw)
                                        if (barEnd > barStart) {
                                            val cachedFrames = state.renderedCacheFramesByClipId[vClip.id]
                                            if (cachedFrames.isNullOrEmpty()) {
                                                drawRect(uncachedColor, Offset(barStart, cacheBarY), Size(barEnd - barStart, cacheBarH))
                                            } else if (cachedFrames.size >= vClip.durationFrames) {
                                                drawRect(cachedColor, Offset(barStart, cacheBarY), Size(barEnd - barStart, cacheBarH))
                                            } else {
                                                val segStep = max(pxPerFrame, 3f)
                                                var sx = barStart
                                                while (sx < barEnd) {
                                                    val nextSx = min(barEnd, sx + segStep)
                                                    val sampleFrame = (sx / pxPerFrame).roundToLong()
                                                    val localFrame = (sampleFrame - vClip.recordStartFrame).coerceAtLeast(0L)
                                                    val isSegCached = sampleFrame in cachedFrames || localFrame in cachedFrames
                                                    drawRect(
                                                        color = if (isSegCached) cachedColor else uncachedColor,
                                                        topLeft = Offset(sx, cacheBarY),
                                                        size = Size((nextSx - sx).coerceAtLeast(1f), cacheBarH)
                                                    )
                                                    sx = nextSx
                                                }
                                            }
                                        }
                                    }
                                }
                        }

                        // Timeline Markers (including duration span + annotation indicator)
                        timeline.markers.forEach { mk ->
                            val mx = mk.frameId * pxPerFrame
                            if (mx in -16f..(w + 16f)) {
                                val mc = ResolveColors.MarkerColorPalette[mk.color] ?: ResolveColors.VideoTrackBar
                                if (mk.durationFrames > 1L) {
                                    val spanW = (mk.durationFrames * pxPerFrame).coerceAtLeast(6f)
                                    drawRoundRect(mc.copy(alpha = 0.55f), Offset(mx, h * 0.2f), Size(spanW, 7f), CornerRadius(2f, 2f))
                                }
                                drawCircle(mc, radius = 4.5f, center = Offset(mx, h * 0.35f))
                                if (mk.annotations.isNotEmpty()) {
                                    drawCircle(Color.White, radius = 1.8f, center = Offset(mx, h * 0.35f))
                                }
                            }
                        }

                        // Playhead Cap (#E64B3D)
                        val px = timeline.playheadFrame * pxPerFrame
                        if (px in -8f..(w + 8f)) {
                            val headPath = Path().apply {
                                moveTo(px - 6f, 2f)
                                lineTo(px + 6f, 2f)
                                lineTo(px + 6f, 11f)
                                lineTo(px, 17f)
                                lineTo(px - 6f, 11f)
                                close()
                            }
                            drawPath(headPath, ResolveColors.CoralRed)
                            drawLine(ResolveColors.CoralRed, Offset(px, 16f), Offset(px, h), 1.5f)
                        }
                    }
                }

                // Edit Timeline Ruler Right-Click Menu (cursor-anchored)
                val rulerMarkerTol = (10f / pxPerFrame.coerceAtLeast(0.01f)).roundToLong().coerceAtLeast(2L)
                val targetRulerMarker = timeline.markers.firstOrNull { abs(it.frameId - timeline.playheadFrame) <= 1L }
                    ?: timeline.markers.minByOrNull { abs(it.frameId - rulerClickedFrame) }
                        ?.takeIf { abs(it.frameId - rulerClickedFrame) <= rulerMarkerTol }

                ResolveCursorContextMenu(
                    expanded = rulerMenuOpen,
                    cursorOffsetPx = rulerMenuOffset,
                    onDismissRequest = { rulerMenuOpen = false },
                    items = listOf(
                        ResolveContextMenuEntry(
                            label = "Add Marker",
                            shortcut = "M",
                            onClick = {
                                val ph = timeline.playheadFrame
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Timeline Marker at frame $ph") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else {
                                                val marker = MarkerModel(
                                                    frameId = ph,
                                                    color = "Blue",
                                                    name = "Marker ${tl.markers.size + 1}"
                                                )
                                                TimelineEditEngine.addOrUpdateMarker(tl, marker)
                                            }
                                        }
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Modify Marker at Playhead...",
                            shortcut = "Ctrl+M",
                            enabled = targetRulerMarker != null,
                            onClick = {
                                val mk = targetRulerMarker ?: return@ResolveContextMenuEntry
                                controller.updateUi {
                                    it.copy(
                                        showModifyMarkerDialog = true,
                                        editingMarkerFrame = mk.frameId,
                                        editingMarkerClipId = null
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Delete Marker at Playhead",
                            shortcut = "Alt+M",
                            enabled = targetRulerMarker != null,
                            isDividerAfter = true,
                            onClick = {
                                val mk = targetRulerMarker ?: return@ResolveContextMenuEntry
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Timeline Marker") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else tl.copy(
                                                markers = tl.markers.filterNot { it.frameId == mk.frameId }
                                            )
                                        }
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Mark In Here",
                            shortcut = "I",
                            onClick = {
                                val markF = rulerClickedFrame.coerceAtLeast(0L)
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked In at frame $markF") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else {
                                                val nextOut = if (tl.markOutFrame != null && markF >= tl.markOutFrame) null else tl.markOutFrame
                                                tl.copy(markInFrame = markF, markOutFrame = nextOut)
                                            }
                                        }
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Mark Out Here",
                            shortcut = "O",
                            onClick = {
                                val markF = rulerClickedFrame.coerceAtLeast(0L)
                                val exclusiveOut = (markF + 1L).coerceAtLeast(1L)
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Marked Out at frame $markF") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else {
                                                val nextIn = if (tl.markInFrame != null && exclusiveOut <= tl.markInFrame) null else tl.markInFrame
                                                tl.copy(markOutFrame = exclusiveOut, markInFrame = nextIn)
                                            }
                                        }
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Clear In and Out",
                            shortcut = "Alt+X",
                            enabled = timeline.markInFrame != null || timeline.markOutFrame != null,
                            isDividerAfter = true,
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Timeline In and Out") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else tl.copy(markInFrame = null, markOutFrame = null)
                                        }
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Go to Timecode...",
                            shortcut = "=",
                            onClick = {
                                controller.updateUi {
                                    it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "")
                                }
                            }
                        )
                    )
                )
            }
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Track Headers + Scrollable Track Lanes
        val headerPlusDivPx = with(density) { 197.dp.toPx() }
        val curOuterPxPerFrame by rememberUpdatedState(pxPerFrame.coerceAtLeast(0.01f))
        val curOuterHScroll by rememberUpdatedState(hScroll.value)
        val curOuterController by rememberUpdatedState(controller)
        val curHeaderPlusDivPx by rememberUpdatedState(headerPlusDivPx)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val ch = ev.changes.firstOrNull() ?: continue
                                if (!ch.isConsumed && ch.position.x >= curHeaderPlusDivPx) {
                                    ch.consume()
                                    val rawF = (ch.position.x - curHeaderPlusDivPx + curOuterHScroll.toFloat()) / curOuterPxPerFrame
                                    val clickedF = (if (rawF.isFinite()) rawF.roundToLong() else 0L).coerceAtLeast(0L)
                                    curOuterController.updateUi {
                                        it.copy(
                                            selectedTimelineClipIds = emptySet(),
                                            selectedEditPoint = null,
                                            selectedTimelineGap = null
                                        )
                                    }
                                    contextMenuClickedFrame = clickedF
                                    contextMenuClickedTrack = null
                                    contextMenuCursorOffset = ch.position
                                    contextMenuOpen = true
                                }
                            }
                        }
                    }
                }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(vScroll)
            ) {
                // Left Fixed Track Headers Column (196dp) — synchronized height with inline curve drawers! / インラインカーブドロワー展開高と完全同期された左固定トラックヘッダー列(196dp)
                Column(
                    modifier = Modifier
                        .width(196.dp)
                        .background(ResolveColors.PanelHeaderBg)
                ) {
                    orderedTracks.forEach { track ->
                        val laneHeight = if (track.type == TrackType.SUBTITLE) 34.dp else 54.dp
                        val trackClips = remember(timeline.clips, track.type, track.index) {
                            timeline.clips.filter { it.trackType == track.type && it.trackIndex == track.index }
                        }
                        val expandedCurveClip = trackClips.firstOrNull { it.showInlineCurves }
                        EditTrackHeaderCell(
                            track = track,
                            height = laneHeight,
                            timeline = timeline,
                            state = state,
                            controller = controller
                        )
                        if (expandedCurveClip != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(92.dp)
                                    .background(Color(0xFF181A20))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "Curve: ${expandedCurveClip.name}",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.CoralRed,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Drag points or double-click curve",
                                        fontSize = 8.sp,
                                        color = ResolveColors.TextMuted
                                    )
                                    ResolvePillButton(
                                        text = "Close Curve",
                                        height = 18.dp,
                                        onClick = {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                                proj.copy(
                                                    timelines = proj.timelines.map { tl ->
                                                        if (tl.id != timeline.id) tl else tl.copy(
                                                            clips = tl.clips.map { c ->
                                                                if (c.id == expandedCurveClip.id) c.copy(showInlineCurves = false) else c
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // Right Horizontally Scrollable Clip Lanes + Inline Curve Drawers + Full-Height Playhead Stem
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .onGloballyPositioned { coords ->
                            dropHitState.lanesOriginInRoot = coords.positionInRoot()
                            lanesViewportWidthPx = coords.size.width.coerceAtLeast(1).toFloat()
                        }
                        .horizontalScroll(hScroll)
                ) {
                    var totalStackDp = 0
                    Column(modifier = Modifier.width(canvasWidthDp)) {
                        orderedTracks.forEachIndexed { idx, track ->
                            val laneHeight = if (track.type == TrackType.SUBTITLE) 34.dp else 54.dp
                            val trackClips = remember(timeline.clips, track.type, track.index) {
                                timeline.clips.filter { it.trackType == track.type && it.trackIndex == track.index }
                                    .sortedBy { it.recordStartFrame }
                            }
                            val expandedCurveClip = trackClips.firstOrNull { it.showInlineCurves }
                            val laneTopYInStackPx = trackVerticalBands.getOrNull(idx)?.second?.start ?: 0f
                            totalStackDp += (if (track.type == TrackType.SUBTITLE) 35 else 55) + (if (expandedCurveClip != null) 92 else 0)

                            EditTrackLaneCanvas(
                                track = track,
                                clips = trackClips,
                                timeline = timeline,
                                state = state,
                                controller = controller,
                                pxPerFrame = pxPerFrame,
                                scrollLeftPx = hScroll.value.toFloat(),
                                viewportWidthPx = lanesViewportWidthPx,
                                textMeasurer = textMeasurer,
                                mediaById = mediaById,
                                clipThumbMap = clipThumbMap,
                                onUpdateTrimHud = onUpdateTrimHud,
                                onOpenContextMenu = { localOffset, clickedFrame ->
                                    contextMenuClickedFrame = clickedFrame
                                    contextMenuClickedTrack = track
                                    contextMenuCursorOffset = Offset(
                                        x = (headerPlusDivPx + localOffset.x - hScroll.value.toFloat()).coerceAtLeast(headerPlusDivPx),
                                        y = (laneTopYInStackPx + localOffset.y - vScroll.value.toFloat()).coerceAtLeast(0f)
                                    )
                                    contextMenuOpen = true
                                },
                                laneTopYInStackPx = laneTopYInStackPx,
                                trackVerticalBands = trackVerticalBands,
                                duplicateGhost = duplicateGhost,
                                onUpdateDuplicateGhost = { duplicateGhost = it },
                                onUpdateMarqueeRect = { marqueeRect = it },
                                onOpenRetimeBadgeMenu = { cid, localOffset ->
                                    retimeBadgeMenuOffset = Offset(
                                        x = (headerPlusDivPx + localOffset.x - hScroll.value.toFloat()).coerceAtLeast(headerPlusDivPx),
                                        y = (laneTopYInStackPx + localOffset.y - vScroll.value.toFloat()).coerceAtLeast(0f)
                                    )
                                    retimeBadgeMenuClipId = cid
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(laneHeight)
                            )

                            if (expandedCurveClip != null) {
                                EditInlineClipCurveDrawer(
                                    clip = expandedCurveClip,
                                    timeline = timeline,
                                    state = state,
                                    controller = controller,
                                    pxPerFrame = pxPerFrame,
                                    canvasWidthDp = canvasWidthDp
                                )
                            }

                            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                        }
                    }

                    // Continuous Vertical Playhead Line + Live Cross-Track Marquee Selection Box across all lanes — 全レーン貫通プレイヘッド線＆トラック横断マーキー選択オーバーレイ
                    Canvas(
                        modifier = Modifier
                            .width(canvasWidthDp)
                            .height(totalStackDp.coerceAtLeast(55).dp)
                    ) {
                        if (size.width <= 2f || size.height <= 2f) return@Canvas
                        val activeMarquee = marqueeRect
                        if (activeMarquee != null) {
                            val mx0 = min(activeMarquee.startX, activeMarquee.currentX).coerceAtLeast(0f)
                            val mx1 = max(activeMarquee.startX, activeMarquee.currentX).coerceAtLeast(mx0 + 2f)
                            val my0 = min(activeMarquee.startYInStack, activeMarquee.currentYInStack).coerceAtLeast(0f)
                            val my1 = max(activeMarquee.startYInStack, activeMarquee.currentYInStack).coerceAtLeast(my0 + 2f)
                            drawRect(
                                color = Color(0x285FC9F8),
                                topLeft = Offset(mx0, my0),
                                size = Size(mx1 - mx0, my1 - my0)
                            )
                            drawRect(
                                color = Color(0xFF5FC9F8),
                                topLeft = Offset(mx0, my0),
                                size = Size(mx1 - mx0, my1 - my0),
                                style = Stroke(width = 1.3f)
                            )
                        }
                        val px = timeline.playheadFrame * pxPerFrame
                        if (px in 0f..size.width) {
                            drawLine(
                                color = ResolveColors.CoralRed,
                                start = Offset(px, 0f),
                                end = Offset(px, size.height),
                                strokeWidth = 1.5f
                            )
                        }
                    }
                }
            }

            // Compact `[100% ▾]` On-Clip Retime Dropdown Menu (cursor-anchored)
            val retimeMenuClip = retimeBadgeMenuClipId?.let { rcid -> timeline.clips.firstOrNull { it.id == rcid } }
            ResolveCursorContextMenu(
                expanded = retimeMenuClip != null,
                cursorOffsetPx = retimeBadgeMenuOffset,
                onDismissRequest = { retimeBadgeMenuClipId = null },
                items = if (retimeMenuClip == null) emptyList() else {
                    val rcid = retimeMenuClip.id
                    listOf(
                        ResolveContextMenuEntry(
                            label = "Change Speed...",
                            shortcut = "R",
                            onClick = {
                                controller.updateUi {
                                    it.copy(
                                        selectedTimelineClipIds = setOf(rcid),
                                        selectedEditPoint = null,
                                        selectedTimelineGap = null,
                                        showChangeClipSpeedModal = true
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Add Speed Point",
                            onClick = {
                                val relOff = (timeline.playheadFrame - retimeMenuClip.recordStartFrame)
                                    .coerceIn(1L, (retimeMenuClip.durationFrames - 1L).coerceAtLeast(1L))
                                val sampledSpeed = TimelineEditEngine.activeSegmentSpeedAtFrame(
                                    retimeMenuClip,
                                    timeline.playheadFrame
                                )
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Speed Point") { p ->
                                    p.copy(timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else TimelineEditEngine.addOrUpdateSpeedPoint(
                                            timeline = tl,
                                            clipId = rcid,
                                            timelineOffsetFrames = relOff,
                                            speedPercent = sampledSpeed
                                        )
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Freeze Frame",
                            shortcut = "Shift+R",
                            isDividerAfter = true,
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Freeze Frame") { p ->
                                    p.copy(timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else TimelineEditEngine.insertFreezeFrameSegment(
                                            timeline = tl,
                                            clipId = rcid,
                                            timelineFrame = tl.playheadFrame
                                        )
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "50%",
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Retime 50%") { p ->
                                    p.copy(timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else TimelineEditEngine.retimeClip(
                                            timeline = tl,
                                            clipId = rcid,
                                            newSpeedPercent = 50f,
                                            retimeLinked = state.editLinkedSelection
                                        )
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "200%",
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Retime 200%") { p ->
                                    p.copy(timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else TimelineEditEngine.retimeClip(
                                            timeline = tl,
                                            clipId = rcid,
                                            newSpeedPercent = 200f,
                                            retimeLinked = state.editLinkedSelection
                                        )
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Reverse Segment",
                            isChecked = retimeMenuClip.properties.reverseSpeed,
                            isDividerAfter = true,
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Reverse Segment") { p ->
                                    p.copy(timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else TimelineEditEngine.retimeClip(
                                            timeline = tl,
                                            clipId = rcid,
                                            newSpeedPercent = retimeMenuClip.properties.speedPercent,
                                            reverseSpeed = !retimeMenuClip.properties.reverseSpeed,
                                            retimeLinked = state.editLinkedSelection
                                        )
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Reset to 100%",
                            onClick = {
                                val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Reset Speed to 100%") { p ->
                                    p.copy(timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else {
                                            val linkedId = if (effLinked) {
                                                tl.clips.firstOrNull { it.id == rcid }?.linkedClipId
                                                    ?: tl.clips.firstOrNull { it.linkedClipId == rcid }?.id
                                            } else null
                                            TimelineEditEngine.retimeClip(
                                                timeline = tl,
                                                clipId = rcid,
                                                newSpeedPercent = 100f,
                                                reverseSpeed = false,
                                                retimeLinked = effLinked
                                            ).let { rTl ->
                                                rTl.copy(
                                                    clips = rTl.clips.map { c ->
                                                        if (c.id == rcid || (linkedId != null && c.id == linkedId)) {
                                                            c.copy(speedPoints = emptyList())
                                                        } else c
                                                    }
                                                )
                                            }
                                        }
                                    })
                                }
                            }
                        )
                    )
                }
            )

            // Cursor-Anchored Editorial, Gap, & Edit-Point Context Menu — カーソル位置基準の編集点・ギャップ・クリップコンテキストメニュー
            EditTimelineContextMenuHost(
                state = state,
                controller = controller,
                project = project,
                timeline = timeline,
                fps = fps,
                contextMenuOpen = contextMenuOpen,
                contextMenuCursorOffset = contextMenuCursorOffset,
                contextMenuClickedFrame = contextMenuClickedFrame,
                contextMenuClickedTrack = contextMenuClickedTrack,
                primarySelectedClip = primarySelectedClip,
                selectedCompoundOrTimelineMedia = selectedCompoundOrTimelineMedia,
                selectedMulticamMedia = selectedMulticamMedia,
                onDismissContextMenu = { contextMenuOpen = false }
            )
        }
    }
}
