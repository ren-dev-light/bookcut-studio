/**
 * BookCut Studio — Viewer Stream Drag Handles, 7-Zone Drop Overlay, Scrubber Transport & Editorial Toolbar
 * (`EditViewerTransportAndActionBar.kt`).
 *
 * Provides the Source Viewer's Video-Only / Audio-Only immediate drag buttons, the semi-transparent
 * 7-Zone Timeline Viewer Drop Overlay (`Insert F9`, `Overwrite F10`, `Replace F11`, `Fit to Fill Shift+F11`,
 * `Place on Top F12`, `Ripple Overwrite Shift+F10`, `Append at End Shift+F12`), viewer scrubber & transport
 * controls, and the central Edit Mode Action Toolbar (`Selection A`, `Trim T`, `Dynamic Trim W`, `Blade B`,
 * 3-point/4-point edit triggers, Snapping, Linked Selection, Flags/Markers, Keyframes dock toggle, and Zoom).
 *
 * 【日本語概要】
 * BookCut Studio — ビューアストリームドラッグ・7ゾーンドロップオーバーレイ・トランスポート＆編集アクションバー (`EditViewerTransportAndActionBar.kt`)。
 * ソースビューアの映像のみ／音声のみドラッグハンドル、タイムラインビューア上の7ゾーン3点/4点編集ドロップオーバーレイ
 * （挿入 `F9`・上書き `F10`・置換 `F11`・フィットトゥフィル `Shift+F11`・最上位配置 `F12`・リップル上書き `Shift+F10`・末尾追加 `Shift+F12`）、
 * スクラブバー＆再生トランスポート、および4編集モード（選択 `A`・トリム `T`・ダイナミックトリム `W`・ブレード `B`）ツールバーを提供します。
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
 * Draggable Source Viewer overlay badge allowing video-only or audio-only stream extraction onto
 * the Timeline Viewer drop zones or directly onto timeline lanes.
 *
 * 【日本語】ソースビューアから「映像ストリームのみ」または「音声ストリームのみ」をタイムライン／ビューアへ直接ドラッグ配置するボタン。
 */
@Composable
internal fun SourceViewerStreamDragButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    sourceItemId: String,
    insertMode: MediaDragInsertMode,
    controller: ResolveController,
    onDragMoveInRoot: (Offset) -> Unit,
    onCommitDropPayload: (ResolveDragPayload, Offset) -> Unit,
    onClickQuickInsert: () -> Unit
) {
    val curController by rememberUpdatedState(controller)
    val curSourceId by rememberUpdatedState(sourceItemId)
    val curInsertMode by rememberUpdatedState(insertMode)
    val curOnDragMove by rememberUpdatedState(onDragMoveInRoot)
    val curOnCommit by rememberUpdatedState(onCommitDropPayload)
    val curOnClick by rememberUpdatedState(onClickQuickInsert)
    var originInRoot by remember { mutableStateOf(Offset.Zero) }

    Row(
        modifier = Modifier
            .height(20.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(if (enabled) ResolveColors.InputFieldBg else Color(0x55181A20))
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .onGloballyPositioned { coords -> originInRoot = coords.positionInRoot() }
            .then(
                if (enabled) {
                    Modifier
                        .clickable { curOnClick() }
                        .pointerInput(sourceItemId, insertMode) {
                            var activeDrag: ResolveDragPayload.MediaPoolClip? = null
                            var lastRoot = Offset.Zero
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    val payload = ResolveDragPayload.MediaPoolClip(
                                        mediaItemId = curSourceId,
                                        insertMode = curInsertMode
                                    )
                                    activeDrag = payload
                                    lastRoot = originInRoot + startOffset
                                    curOnDragMove(lastRoot)
                                    curController.updateUi {
                                        it.copy(activeEditViewer = "Source", activeDragPayload = payload)
                                    }
                                },
                                onDrag = { change, _ ->
                                    if (activeDrag == null) return@detectDragGestures
                                    change.consume()
                                    lastRoot = originInRoot + change.position
                                    curOnDragMove(lastRoot)
                                },
                                onDragEnd = {
                                    val payload = activeDrag
                                    activeDrag = null
                                    curController.updateUi { it.copy(activeDragPayload = null) }
                                    if (payload != null) {
                                        curOnCommit(payload, lastRoot)
                                    }
                                },
                                onDragCancel = {
                                    activeDrag = null
                                    curController.updateUi { it.copy(activeDragPayload = null) }
                                }
                            )
                        }
                } else Modifier
            )
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = label,
            fontSize = 8.5.sp,
            color = if (enabled) ResolveColors.TextSecondary else ResolveColors.TextDisabled
        )
    }
}

/**
 * Renders the 7 normalized NLE edit drop zones over the Timeline Viewer while dragging a Media Pool
 * or Source Viewer clip, highlighting the hovered target zone (`Insert`, `Overwrite`, `Replace`,
 * `Fit to Fill`, `Place on Top`, `Ripple Overwrite`, `Append at End`).
 *
 * 【日本語】クリップドラッグ中にタイムラインビューア全面へ7ゾーン編集ドロップオーバーレイを描画し、ホバー中の編集アクションを強調表示します。
 */
@Composable
internal fun TimelineViewerSevenZoneDropOverlay(
    viewerBounds: Rect?,
    dragPointerInRoot: Offset,
    insertMode: MediaDragInsertMode
) {
    val hoveredZone = remember(viewerBounds, dragPointerInRoot) {
        if (viewerBounds != null) resolveViewerDropZone(viewerBounds, dragPointerInRoot) else null
    }
    val streamTag = when (insertMode) {
        MediaDragInsertMode.VIDEO_ONLY -> " (Video Only)"
        MediaDragInsertMode.AUDIO_ONLY -> " (Audio Only)"
        MediaDragInsertMode.VIDEO_AND_AUDIO -> ""
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xAA0C0E13))
    ) {
        val fullW = maxWidth
        val fullH = maxHeight
        Text(
            text = "Drop on Timeline Viewer Action$streamTag",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextSecondary,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
        )

        VIEWER_EDIT_DROP_ZONES.forEach { zone ->
            val isHovered = hoveredZone?.action == zone.action
            val leftDp = fullW * zone.normalizedRect.left
            val topDp = fullH * zone.normalizedRect.top
            val zoneW = (fullW * zone.normalizedRect.width).coerceAtLeast(32.dp)
            val zoneH = (fullH * zone.normalizedRect.height).coerceAtLeast(24.dp)

            Box(
                modifier = Modifier
                    .offset(x = leftDp, y = topDp)
                    .size(width = zoneW, height = zoneH)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (isHovered) Color(0x55E64B3D) else Color(0xCC1B1E26))
                    .border(
                        width = if (isHovered) 1.5.dp else 0.8.dp,
                        color = if (isHovered) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                        shape = RoundedCornerShape(5.dp)
                    )
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = zone.title,
                        fontSize = 10.sp,
                        fontWeight = if (isHovered) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (isHovered) Color.White else ResolveColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = zone.shortcut,
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (isHovered) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Frame-accurate viewer scrub ruler with In/Out range bar, Marker ticks, and transport step/shuttle buttons.
 *
 * 【日本語】イン／アウト範囲バー・マーカー目盛り・フレーム送り／再生ボタンを備えた高精度ビューアスクラブ＆トランスポートバー。
 */
@Composable
internal fun ViewerScrubberAndTransport(
    currentFrame: Long,
    totalFrames: Long,
    markIn: Long?,
    markOut: Long?,
    isPlaying: Boolean,
    loopEnabled: Boolean,
    onSeek: (Long) -> Unit,
    onStepPrev: () -> Unit,
    onStepNext: () -> Unit,
    onPlayPause: () -> Unit,
    onMarkIn: () -> Unit,
    onMarkOut: () -> Unit,
    onToggleLoop: () -> Unit,
    tapeSegments: List<SourceTapeSegment> = emptyList(),
    activeTapeSegment: SourceTapeSegment? = null,
    leadingTransportContent: (@Composable RowScope.() -> Unit)? = null
) {
    val curTotal by rememberUpdatedState(totalFrames.coerceAtLeast(1L))
    val curOnSeek by rememberUpdatedState(onSeek)
    val effectiveMarkIn = activeTapeSegment?.item?.markInFrame ?: markIn
    val effectiveMarkOut = activeTapeSegment?.item?.markOutFrame ?: markOut

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ResolveColors.SubToolbarBg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        // Scrubber Bar with In/Out Highlight & Source Tape Segment Ticks (stable pointerInput(Unit) + rememberUpdatedState)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val ratio = (offset.x / size.width.coerceAtLeast(1).toFloat())
                            .takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                        curOnSeek((ratio * curTotal.toFloat()).roundToLong().coerceAtLeast(0L))
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val ratio = (change.position.x / size.width.coerceAtLeast(1).toFloat())
                            .takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                        curOnSeek((ratio * curTotal.toFloat()).roundToLong().coerceAtLeast(0L))
                    }
                }
        ) {
            if (size.width <= 2f || size.height <= 4f) return@Canvas
            val midY = size.height * 0.5f
            drawLine(ResolveColors.SubtleBorder, Offset(0f, midY), Offset(size.width, midY), 2f)

            if (tapeSegments.isNotEmpty()) {
                activeTapeSegment?.let { seg ->
                    val sx0 = (seg.tapeStartFrame.toFloat() / curTotal.toFloat()).coerceIn(0f, 1f) * size.width
                    val sx1 = (seg.tapeEndFrame.toFloat() / curTotal.toFloat()).coerceIn(0f, 1f) * size.width
                    drawRect(
                        color = Color(0x285FC9F8),
                        topLeft = Offset(sx0, 1f),
                        size = Size((sx1 - sx0).coerceAtLeast(2f), (size.height - 2f).coerceAtLeast(0f))
                    )
                    val segIn = seg.item.markInFrame
                    val segOut = seg.item.markOutFrame
                    if (segIn != null || segOut != null) {
                        val gIn = seg.tapeStartFrame + (segIn ?: 0L).coerceIn(0L, seg.clipDurationFrames)
                        val gOut = seg.tapeStartFrame + (segOut ?: seg.clipDurationFrames).coerceIn(0L, seg.clipDurationFrames)
                        if (gOut >= gIn) {
                            val xIn = (gIn.toFloat() / curTotal.toFloat()).coerceIn(0f, 1f) * size.width
                            val xOut = (gOut.toFloat() / curTotal.toFloat()).coerceIn(0f, 1f) * size.width
                            drawRect(
                                color = Color(0x885FC9F8),
                                topLeft = Offset(xIn, 1.5f),
                                size = Size((xOut - xIn).coerceAtLeast(2f), (size.height - 3f).coerceAtLeast(0f))
                            )
                            drawLine(Color(0xFFF4C430), Offset(xIn, 0f), Offset(xIn, size.height), 1.5f)
                            drawLine(Color(0xFFF4C430), Offset(xOut, 0f), Offset(xOut, size.height), 1.5f)
                        }
                    }
                }
                tapeSegments.drop(1).forEach { seg ->
                    val divX = (seg.tapeStartFrame.toFloat() / curTotal.toFloat()).coerceIn(0f, 1f) * size.width
                    drawLine(Color.White.copy(alpha = 0.55f), Offset(divX, 1f), Offset(divX, size.height - 1f), 1f)
                }
            } else if (markIn != null || markOut != null) {
                val xIn = ((markIn ?: 0L).toFloat() / curTotal.toFloat()).coerceIn(0f, 1f) * size.width
                val xOut = ((markOut ?: curTotal).toFloat() / curTotal.toFloat()).coerceIn(0f, 1f) * size.width
                if (xOut >= xIn) {
                    drawRect(
                        color = Color(0x55E64B3D),
                        topLeft = Offset(xIn, 1f),
                        size = Size((xOut - xIn).coerceAtLeast(2f), (size.height - 2f).coerceAtLeast(0f))
                    )
                }
            }
            val headX = (currentFrame.toFloat() / curTotal.toFloat()).coerceIn(0f, 1f) * size.width
            drawCircle(ResolveColors.CoralRed, radius = 4.5f, center = Offset(headX, midY))
        }

        // Transport Buttons (with optional Bottom-Left Overlay Selector slot)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingTransportContent != null) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    content = leadingTransportContent
                )
            } else {
                Spacer(Modifier.weight(1f))
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                IconButton(onClick = onToggleLoop, modifier = Modifier.size(22.dp)) {
                    Icon(
                        Icons.Default.Repeat,
                        contentDescription = "Loop",
                        tint = if (loopEnabled) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                }
                IconButton(onClick = onStepPrev, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Previous Edit", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = onPlayPause, modifier = Modifier.size(26.dp)) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Stop",
                        tint = if (isPlaying) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onStepNext, modifier = Modifier.size(22.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next Edit", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "[ I",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (effectiveMarkIn != null) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                    modifier = Modifier.clickable(onClick = onMarkIn).padding(horizontal = 4.dp, vertical = 2.dp)
                )
                Text(
                    text = "O ]",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (effectiveMarkOut != null) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                    modifier = Modifier.clickable(onClick = onMarkOut).padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterEnd
            ) {
                if (effectiveMarkIn != null || effectiveMarkOut != null) {
                    val boundTotal = activeTapeSegment?.clipDurationFrames ?: curTotal
                    val inStr = effectiveMarkIn?.let { "IN $it" }
                    val outStr = effectiveMarkOut?.let { "OUT ${(it - 1L).coerceAtLeast(0L)}" }
                    val markedDur = ((effectiveMarkOut ?: boundTotal) - (effectiveMarkIn ?: 0L)).coerceAtLeast(0L)
                    val hudText = listOfNotNull(inStr, outStr, "DUR ${markedDur}f").joinToString(" ")
                    Text(
                        text = hudText,
                        fontSize = 8.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Central Edit Page sub-toolbar between the Viewers and Multi-Track Timeline hosting tool modes,
 * 3-point/4-point edit buttons, Snapping (`N`), Linked Selection, Flags/Markers, and Zoom controls.
 *
 * 【日本語】ビューア領域とマルチトラックタイムラインの境界に位置する編集モード・3点/4点編集・スナップ・リンク選択・ズーム統合ツールバー。
 */
@Composable
internal fun EditModeActionToolbar(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    showKeyframesDock: Boolean,
    onToggleKeyframesDock: () -> Unit,
    dynamicTrimSubMode: String,
    onChangeDynamicTrimSubMode: (String) -> Unit
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val sourceMedia = remember(project.mediaPool, state.sourceViewerMediaId, state.selectedMediaPoolItemIds) {
        project.mediaPool.firstOrNull { it.id == state.sourceViewerMediaId }
            ?: project.mediaPool.firstOrNull { it.id in state.selectedMediaPoolItemIds && it.type != MediaItemType.TIMELINE }
            ?: project.mediaPool.firstOrNull {
                it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY ||
                    it.type == MediaItemType.AUDIO || it.type == MediaItemType.STILL_IMAGE ||
                    it.type == MediaItemType.SUBCLIP || it.type == MediaItemType.COMPOUND_CLIP ||
                    it.type == MediaItemType.MULTICAM_CLIP
            }
    }

    fun triggerEditAction(action: EditActionType, label: String) {
        val item = sourceMedia ?: return
        val ensuredTl = timeline ?: controller.ensureActiveTimelineForEdit(item)
        var didChangeTl = false
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
            val safeFps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            var changed = false
            val nextTimelines = proj.timelines.map { t ->
                if (t.id == ensuredTl.id) {
                    val updatedTl = TimelineEditEngine.executeEdit(
                        timeline = t,
                        mediaItem = item,
                        sourcePlayheadFrame = if (state.sourceViewerMediaId == item.id) state.sourceViewerFrame else (item.markInFrame ?: 0L),
                        action = action,
                        targetVideoTrack = state.patchedVideoTrackIndex,
                        targetAudioTrack = state.patchedAudioTrackIndex,
                        projectFps = safeFps,
                        mediaPool = proj.mediaPool
                    )
                    if (updatedTl != t) changed = true
                    updatedTl
                } else t
            }
            didChangeTl = changed
            if (!changed) proj else proj.copy(timelines = nextTimelines)
        }
        val banner = when {
            didChangeTl -> label
            action == EditActionType.REPLACE_F11 -> "Insufficient source media handles for Replace (F11)"
            else -> "No editable clip/range for $label"
        }
        controller.updateUi { it.copy(statusBannerMessage = banner) }
    }

    val safeEditZoom = state.editTimelineZoom.takeIf { it.isFinite() }?.coerceIn(0.25f, 6.0f) ?: 1.0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .background(ResolveColors.SubToolbarBg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // 4 Editorial Modes: Selection (A), Trim (T), Dynamic Trim (W), Blade (B) — 4つの基本編集モード切替（選択・トリム・ダイナミックトリム・ブレード）
        EditToolChip(
            label = "A",
            tooltip = "Selection",
            active = state.editToolMode == EditToolMode.SELECTION,
            onClick = { controller.updateUi { it.copy(editToolMode = EditToolMode.SELECTION) } }
        )
        EditToolChip(
            label = "T",
            tooltip = "Trim / Roll / Slip / Slide",
            active = state.editToolMode == EditToolMode.TRIM,
            onClick = { controller.updateUi { it.copy(editToolMode = EditToolMode.TRIM) } }
        )
        EditToolChip(
            label = "W",
            tooltip = "Dynamic Trim (J/K/L)",
            active = state.editToolMode == EditToolMode.DYNAMIC_TRIM,
            isYellowHighlight = state.editToolMode == EditToolMode.DYNAMIC_TRIM,
            onClick = { controller.updateUi { it.copy(editToolMode = EditToolMode.DYNAMIC_TRIM) } }
        )
        if (state.editToolMode == EditToolMode.DYNAMIC_TRIM) {
            Box(
                modifier = Modifier
                    .height(22.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0x33F4C430))
                    .border(0.8.dp, Color(0xFFF4C430), RoundedCornerShape(3.dp))
                    .clickable {
                        val modes = listOf("Roll", "Slip", "Slide")
                        onChangeDynamicTrimSubMode(modes[(modes.indexOf(dynamicTrimSubMode) + 1) % modes.size])
                    }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "DYN [$dynamicTrimSubMode] J/K/L",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF4C430)
                )
            }
        }
        EditToolChip(
            label = "B",
            tooltip = "Blade",
            active = state.editToolMode == EditToolMode.BLADE,
            onClick = { controller.updateUi { it.copy(editToolMode = EditToolMode.BLADE) } }
        )

        VerticalDivider(color = ResolveColors.SubtleBorder, modifier = Modifier.height(18.dp))

        // 7 Three/Four-Point Edit Operations routed to patchedVideoTrackIndex & patchedAudioTrackIndex — パッチ先トラックへルーティングされる7種の3点/4点編集アクション
        EditActionPill("Insert F9") { triggerEditAction(EditActionType.INSERT_F9, "Insert (F9)") }
        EditActionPill("Overwrite F10") { triggerEditAction(EditActionType.OVERWRITE_F10, "Overwrite (F10)") }
        EditActionPill("Append") { triggerEditAction(EditActionType.APPEND_AT_END_SHIFT_F12, "Append at End (Shift+F12)") }
        EditActionPill("Replace F11") { triggerEditAction(EditActionType.REPLACE_F11, "Replace (F11)") }
        EditActionPill("Fit to Fill") { triggerEditAction(EditActionType.FIT_TO_FILL_SHIFT_F11, "Fit to Fill (Shift+F11)") }
        EditActionPill("Place on Top F12") { triggerEditAction(EditActionType.PLACE_ON_TOP_F12, "Place on Top (F12)") }
        EditActionPill("Ripple Overwrite") { triggerEditAction(EditActionType.RIPPLE_OVERWRITE_SHIFT_F10, "Ripple Overwrite (Shift+F10)") }

        VerticalDivider(color = ResolveColors.SubtleBorder, modifier = Modifier.height(18.dp))

        // Snapping (N), Linked Selection, Position Lock, Selection Follows Playhead, Marker (M), Keyframes
        EditToolChip(
            label = "N Snap",
            tooltip = "Snapping",
            active = state.editSnappingEnabled,
            onClick = { controller.updateUi { it.copy(editSnappingEnabled = !it.editSnappingEnabled) } }
        )
        EditToolChip(
            label = "Link",
            tooltip = "Linked Selection",
            active = state.editLinkedSelection,
            onClick = { controller.updateUi { it.copy(editLinkedSelection = !it.editLinkedSelection) } }
        )
        EditToolChip(
            label = "Lock",
            tooltip = "Position Lock",
            active = state.editPositionLock,
            onClick = { controller.updateUi { it.copy(editPositionLock = !it.editPositionLock) } }
        )
        EditToolChip(
            label = "Follow",
            tooltip = "Selection Follows Playhead",
            active = state.selectionFollowsPlayhead,
            onClick = { controller.updateUi { it.copy(selectionFollowsPlayhead = !it.selectionFollowsPlayhead) } }
        )
        EditActionPill("+ Flag") {
            val selIds = state.selectedTimelineClipIds
            val tl = timeline ?: return@EditActionPill
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Blue Flag") { p ->
                p.copy(
                    timelines = p.timelines.map { t ->
                        if (t.id != tl.id) t else t.copy(
                            clips = t.clips.map { c ->
                                if (c.id in selIds && "Blue" !in c.flags) c.copy(flags = c.flags + "Blue") else c
                            }
                        )
                    }
                )
            }
        }
        EditActionPill("+ Marker (M)") {
            val tl = timeline ?: return@EditActionPill
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Marker") { p ->
                val mk = MarkerModel(
                    frameId = tl.playheadFrame,
                    color = "Blue",
                    name = "Marker ${tl.markers.size + 1}"
                )
                p.copy(
                    timelines = p.timelines.map {
                        if (it.id == tl.id) TimelineEditEngine.addOrUpdateMarker(it, mk) else it
                    }
                )
            }
        }
        EditToolChip(
            label = "Keyframes",
            tooltip = "Curve Editor",
            active = showKeyframesDock,
            onClick = onToggleKeyframesDock
        )

        Spacer(Modifier.width(6.dp))

        // Timeline Horizontal Zoom Controls (Full Extent | - Slider +) — タイムライン水平ズーム制御（全体表示・スライダー）
        EditActionPill("Fit") {
            controller.updateUi { it.copy(editTimelineZoom = 0.65f) }
        }
        Text(
            text = "−",
            fontSize = 13.sp,
            color = ResolveColors.TextSecondary,
            modifier = Modifier
                .clickable {
                    controller.updateUi { ui ->
                        val cur = ui.editTimelineZoom.takeIf { it.isFinite() } ?: 1.0f
                        ui.copy(editTimelineZoom = (cur / 1.25f).coerceIn(0.25f, 6.0f))
                    }
                }
                .padding(horizontal = 4.dp)
        )
        Slider(
            value = safeEditZoom,
            onValueChange = { z ->
                if (z.isFinite()) {
                    controller.updateUi { it.copy(editTimelineZoom = z.coerceIn(0.25f, 6.0f)) }
                }
            },
            valueRange = 0.25f..6.0f,
            modifier = Modifier.width(82.dp).height(20.dp),
            colors = SliderDefaults.colors(
                thumbColor = ResolveColors.TextPrimary,
                activeTrackColor = ResolveColors.CoralRed,
                inactiveTrackColor = ResolveColors.InputFieldBg
            )
        )
        Text(
            text = "+",
            fontSize = 13.sp,
            color = ResolveColors.TextSecondary,
            modifier = Modifier
                .clickable {
                    controller.updateUi { ui ->
                        val cur = ui.editTimelineZoom.takeIf { it.isFinite() } ?: 1.0f
                        ui.copy(editTimelineZoom = (cur * 1.25f).coerceIn(0.25f, 6.0f))
                    }
                }
                .padding(horizontal = 4.dp)
        )

        // Audio DIM Toggle
        EditToolChip(
            label = "DIM",
            tooltip = "Dim Monitoring -20dB",
            active = state.editDimAudio,
            onClick = { controller.updateUi { it.copy(editDimAudio = !it.editDimAudio) } }
        )
    }
}

/**
 * Selectable compact chip representing one of the primary editorial pointer modes (`A`, `T`, `W`, `B`).
 *
 * 【日本語】編集ポインタモード（選択 `A`・トリム `T`・ダイナミックトリム `W`・ブレード `B`）を切り替えるコンパクトチップ。
 */
@Composable
internal fun EditToolChip(
    label: String,
    tooltip: String,
    active: Boolean,
    isYellowHighlight: Boolean = false,
    onClick: () -> Unit
) {
    val activeBg = if (isYellowHighlight) Color(0x33F4C430) else ResolveColors.CoralRedDim
    val activeBorder = if (isYellowHighlight) Color(0xFFF4C430) else ResolveColors.CoralRed
    val activeText = if (isYellowHighlight) Color(0xFFF4C430) else ResolveColors.CoralRed
    Box(
        modifier = Modifier
            .height(22.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(if (active) activeBg else ResolveColors.InputFieldBg)
            .border(0.5.dp, if (active) activeBorder else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) activeText else ResolveColors.TextSecondary
        )
    }
}

/**
 * Compact pill button for triggering immediate three-point / four-point timeline edit operations.
 *
 * 【日本語】挿入・上書き・置換などの3点／4点編集コマンドを即時実行するピル型アクションボタン。
 */
@Composable
internal fun EditActionPill(
    label: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .height(22.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(ResolveColors.InputFieldBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, fontSize = 10.sp, color = ResolveColors.TextPrimary)
    }
}
