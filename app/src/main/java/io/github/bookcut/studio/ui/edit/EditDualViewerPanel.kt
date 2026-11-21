/**
 * BookCut Studio — Edit Page Dual & Single NLE Monitor Panel (`EditDualViewerPanel.kt`).
 *
 * Hosts the side-by-side **Source Viewer** (ungraded source media, audio waveform overlay, Source Tape,
 * 2x2 / 3x3 Multicam angle grid, video-only / audio-only stream drag handles, In/Out three-point marks)
 * and **Timeline Viewer** (composited VFX + Color + Studio FX output, `Shift+D` grade bypass, live 2-Up / 4-Up
 * Trim HUD, interactive Transform / Crop / Dynamic Zoom canvas gizmos, and 7-Zone Edit Drop Overlay).
 *
 * 【日本語概要】
 * BookCut Studio — エディットページ・デュアル／シングルNLEモニターパネル (`EditDualViewerPanel.kt`)。
 * 左側の**ソースビューア**（原画プレビュー、音声波形オーバーレイ、ソーステープ、2x2/3x3マルチカムアングル切替、
 * 映像のみ／音声のみのストリームドラッグ、イン／アウト点マーキング）と、右側の**タイムラインビューア**
 * （VFX・カラー・Studio FX合成出力、グレードバイパス、2-Up/4-UpトリムHUD、変形／クロップ／ダイナミックズーム操作ギズモ、
 * 7ゾーン編集ドロップオーバーレイ）を描画・制御します。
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
import io.github.bookcut.studio.ui.media.evaluateSmartBinDefinition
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
 * Dual-monitor (`Source` + `Timeline`) or collapsible single-monitor NLE viewport deck with
 * Gang Viewers synchronization, Multicam angle cut/switch controls, and stereo dBFS metering.
 *
 * 【日本語】ギャング同期・マルチカムアングル切替・ステレオピークメーターを備えたデュアル（ソース＋タイムライン）／シングル切替式ビューアデッキ。
 */
@Composable
internal fun EditDualOrSingleViewerArea(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    singleViewerMode: Boolean,
    onToggleSingleViewer: () -> Unit,
    viewerOverlayMode: String,
    onChangeOverlayMode: (String) -> Unit,
    activeTrimHud: ViewerTrimHudInfo?,
    dropHitState: TimelineDropHitState,
    dragPointerInRoot: Offset,
    onDragMoveInRoot: (Offset) -> Unit,
    onCommitDropPayload: (ResolveDragPayload, Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val rawFps = timeline?.let { if (it.useCustomSettings) it.customFps else project.settings.timelineFrameRate } ?: project.settings.timelineFrameRate
    val fps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0

    val sourceItem = remember(project.mediaPool, state.powerBinItems, state.sourceViewerMediaId) {
        project.mediaPool.firstOrNull { it.id == state.sourceViewerMediaId }
            ?: state.powerBinItems.firstOrNull { it.id == state.sourceViewerMediaId }
            ?: project.mediaPool.firstOrNull {
                it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY ||
                    it.type == MediaItemType.AUDIO || it.type == MediaItemType.STILL_IMAGE ||
                    it.type == MediaItemType.MULTICAM_CLIP
            }
    }

    val isSourceTapeMode = state.editSourceViewerMode == "SourceTape"
    val tapeClips = remember(project.mediaPool, project.bins, project.smartBins, state.selectedBinId, state.powerBinItems) {
        SourceTapeHelper.collectSourceTapeClips(
            project = project,
            selectedBinId = state.selectedBinId,
            powerBinItems = state.powerBinItems,
            smartBinFilter = ::evaluateSmartBinDefinition
        )
    }
    val tapeSegments = remember(tapeClips) {
        SourceTapeHelper.buildSegments(tapeClips)
    }
    val tapeHit = remember(tapeSegments, state.cutSourceTapeFrame) {
        SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, state.cutSourceTapeFrame)
    }
    val tapeTotalFrames = remember(tapeSegments) {
        tapeSegments.lastOrNull()?.tapeEndFrame?.coerceAtLeast(1L) ?: 1L
    }

    LaunchedEffect(isSourceTapeMode, tapeSegments) {
        if (!isSourceTapeMode || tapeSegments.isEmpty()) return@LaunchedEffect
        val hit = SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, state.cutSourceTapeFrame) ?: return@LaunchedEffect
        if (state.sourceViewerMediaId != hit.segment.item.id || state.sourceViewerFrame != hit.localFrame) {
            controller.updateUi { ui ->
                ui.copy(
                    cutSourceTapeFrame = state.cutSourceTapeFrame.coerceIn(0L, (tapeTotalFrames - 1L).coerceAtLeast(0L)),
                    sourceViewerMediaId = hit.segment.item.id,
                    sourceViewerFrame = hit.localFrame
                )
            }
        }
    }

    fun seekEditSourceTape(targetGlobal: Long) {
        val clamped = targetGlobal.coerceIn(0L, (tapeTotalFrames - 1L).coerceAtLeast(0L))
        val hit = SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, clamped)
        controller.updateUi { ui ->
            ui.copy(
                activeEditViewer = "Source",
                cutSourceTapeFrame = clamped,
                sourceViewerMediaId = hit?.segment?.item?.id ?: ui.sourceViewerMediaId,
                sourceViewerFrame = hit?.localFrame ?: 0L
            )
        }
    }

    val effectiveSourceItem: MediaPoolItem? = when {
        isSourceTapeMode -> tapeHit?.segment?.item ?: sourceItem
        else -> sourceItem
    }

    val selectedVideoClipId = remember(timeline?.clips, state.selectedTimelineClipIds) {
        timeline?.clips?.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }?.id
    }

    val multicamMediaIds = remember(project.mediaPool) {
        project.mediaPool.filter { it.type == MediaItemType.MULTICAM_CLIP }.map { it.id }.toSet()
    }

    // Resolve active Multicam clip on timeline (under playhead or selected, with Audio-track fallback if V1 was unlinked/deleted)
    val activeTimelineMulticamClip: TimelineClip? = remember(
        multicamMediaIds,
        timeline?.clips,
        if (multicamMediaIds.isNotEmpty()) timeline?.playheadFrame else 0L,
        state.selectedTimelineClipIds
    ) {
        if (timeline == null || multicamMediaIds.isEmpty()) return@remember null
        val ph = timeline.playheadFrame
        val byVideoPlayhead = timeline.clips
            .filter { c ->
                c.trackType == TrackType.VIDEO && c.enabled && ph in c.recordStartFrame until c.recordEndFrame &&
                    c.mediaPoolItemId in multicamMediaIds
            }
            .maxByOrNull { it.trackIndex }
        val byAudioPlayhead = if (byVideoPlayhead == null) {
            timeline.clips
                .filter { c ->
                    c.trackType == TrackType.AUDIO && c.enabled && ph in c.recordStartFrame until c.recordEndFrame &&
                        c.mediaPoolItemId in multicamMediaIds
                }
                .minByOrNull { it.trackIndex }
        } else null
        byVideoPlayhead ?: byAudioPlayhead ?: timeline.clips.firstOrNull { c ->
            c.id in state.selectedTimelineClipIds && c.mediaPoolItemId in multicamMediaIds
        }
    }

    val multicamPreviewMediaItem: MediaPoolItem? = remember(sourceItem, activeTimelineMulticamClip, project.mediaPool) {
        if (sourceItem?.type == MediaItemType.MULTICAM_CLIP) {
            sourceItem
        } else {
            activeTimelineMulticamClip?.mediaPoolItemId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
                ?: sourceItem
        }
    }

    val multicamDistinctAngleCount: Int = remember(multicamPreviewMediaItem, project.mediaPool) {
        if (multicamPreviewMediaItem?.type == MediaItemType.MULTICAM_CLIP && multicamPreviewMediaItem.multicamAngles.isNotEmpty()) {
            multicamPreviewMediaItem.multicamAngles.map { it.angleIndex }.distinct().size.coerceAtLeast(1)
        } else {
            project.mediaPool.count {
                it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY || it.type == MediaItemType.SUBCLIP
            }.coerceIn(1, 16)
        }
    }

    val (mcCols, mcRows) = when (state.multicamGridLayout) {
        "1x2" -> 2 to 1
        "2x2" -> 2 to 2
        "3x3" -> 3 to 3
        "4x4" -> 4 to 4
        else -> when {
            multicamDistinctAngleCount <= 4 -> 2 to 2
            multicamDistinctAngleCount <= 9 -> 3 to 3
            else -> 4 to 4
        }
    }
    val mcCellsPerPage = (mcCols * mcRows).coerceAtLeast(1)
    val mcMaxPage = ((multicamDistinctAngleCount - 1).coerceAtLeast(0)) / mcCellsPerPage
    val mcSafePage = state.multicamGridPage.coerceIn(0, mcMaxPage)

    val sourceFocused = !singleViewerMode && state.isSourceViewerFocused
    val timelineFocused = singleViewerMode || !state.isSourceViewerFocused

    val curController by rememberUpdatedState(controller)
    val curState by rememberUpdatedState(state)
    val curSingleViewer by rememberUpdatedState(singleViewerMode)
    val curOnDragMoveInRoot by rememberUpdatedState(onDragMoveInRoot)
    val curOnCommitDropPayload by rememberUpdatedState(onCommitDropPayload)
    val curEffectiveSourceItem by rememberUpdatedState(effectiveSourceItem)

    fun quickInsertSourceStream(videoOnly: Boolean) {
        val item = curEffectiveSourceItem ?: return
        val snap = curState
        val proj = snap.activeProject
        val hadTimeline = proj.activeTimeline != null
        val ensuredTl = proj.activeTimeline ?: curController.ensureActiveTimelineForEdit(item)
        val targetV = if (videoOnly) (snap.patchedVideoTrackIndex.takeIf { it > 0 } ?: 1) else 0
        val targetA = if (!videoOnly) (snap.patchedAudioTrackIndex.takeIf { it > 0 } ?: 1) else 0
        curController.mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            if (videoOnly) "Placed Video Only '${item.name}'" else "Placed Audio Only '${item.name}'"
        ) { p ->
            val withItem = if (p.mediaPool.any { it.id == item.id }) p else p.copy(mediaPool = p.mediaPool + item)
            val safeFps = withItem.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            withItem.copy(
                timelines = withItem.timelines.map { tl ->
                    if (tl.id != ensuredTl.id) tl else TimelineEditEngine.executeEdit(
                        timeline = tl,
                        mediaItem = item,
                        sourcePlayheadFrame = if (snap.sourceViewerMediaId == item.id) snap.sourceViewerFrame else (item.markInFrame ?: 0L),
                        action = if (hadTimeline) EditActionType.OVERWRITE_F10 else EditActionType.APPEND_AT_END_SHIFT_F12,
                        targetVideoTrack = targetV,
                        targetAudioTrack = targetA,
                        projectFps = safeFps,
                        mediaPool = withItem.mediaPool
                    )
                }
            )
        }
    }

    Row(modifier = modifier.background(ResolveColors.ViewerSurround)) {
        // Left: Source Viewer (ungraded source preview + Clip / Audio / Multicam / SourceTape modes) — 左側：ソースビューア（原画・音声波形・マルチカム・ソーステープ切替）
        if (!singleViewerMode) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(ResolveColors.SubToolbarBg)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                if (ev.changes.any { it.pressed }) {
                                    curController.updateUi { ui ->
                                        if (ui.editSourceViewerMode != "Multicam" && ui.activeEditViewer != "Source") {
                                            ui.copy(activeEditViewer = "Source")
                                        } else ui
                                    }
                                }
                            }
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(if (sourceFocused) ResolveColors.CoralRed else Color.Transparent)
                )
                // Source Viewer Header: [Zoom] [Mode: Clip | Audio | Multicam | SourceTape] | [Clip Dropdown] | [Source TC]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ResolveViewerZoomDropdown(
                            currentPreset = state.viewerZoomPreset,
                            onSelectPreset = { preset ->
                                controller.updateUi {
                                    it.copy(
                                        viewerZoomPreset = preset,
                                        viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                                    )
                                }
                            }
                        )
                        var srcModeMenu by remember { mutableStateOf(false) }
                        Box {
                            Row(
                                modifier = Modifier
                                    .height(20.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (state.editSourceViewerMode != "Clip") ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                                    .border(
                                        0.5.dp,
                                        if (state.editSourceViewerMode != "Clip") ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                        RoundedCornerShape(3.dp)
                                    )
                                    .clickable { srcModeMenu = true }
                                    .padding(horizontal = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isSourceTapeMode) "Source Tape" else state.editSourceViewerMode,
                                    fontSize = 9.sp,
                                    color = if (state.editSourceViewerMode != "Clip") ResolveColors.CoralRed else ResolveColors.TextSecondary
                                )
                                Icon(
                                    Icons.Default.ArrowDropDown,
                                    contentDescription = "Source Viewer Mode",
                                    tint = ResolveColors.TextMuted,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = srcModeMenu,
                                onDismissRequest = { srcModeMenu = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                listOf(
                                    "Clip" to "Clip",
                                    "Audio" to "Audio Waveform",
                                    "Multicam" to "Multicam (Angles 1..9)",
                                    "SourceTape" to "Source Tape"
                                ).forEach { (modeId, label) ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = label,
                                                fontSize = 11.sp,
                                                color = if (state.editSourceViewerMode == modeId) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                            )
                                        },
                                        onClick = {
                                            srcModeMenu = false
                                            if (modeId == "SourceTape" && tapeSegments.isNotEmpty()) {
                                                val matchSeg = tapeSegments.firstOrNull { it.item.id == state.sourceViewerMediaId }
                                                    ?: tapeSegments.first()
                                                val globalF = (matchSeg.tapeStartFrame + state.sourceViewerFrame.coerceIn(0L, (matchSeg.clipDurationFrames - 1L).coerceAtLeast(0L)))
                                                    .coerceIn(0L, (tapeTotalFrames - 1L).coerceAtLeast(0L))
                                                val hit = SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, globalF)
                                                controller.updateUi {
                                                    it.copy(
                                                        editSourceViewerMode = modeId,
                                                        activeEditViewer = "Source",
                                                        cutSourceTapeFrame = globalF,
                                                        sourceViewerMediaId = hit?.segment?.item?.id ?: it.sourceViewerMediaId,
                                                        sourceViewerFrame = hit?.localFrame ?: 0L
                                                    )
                                                }
                                            } else {
                                                controller.updateUi {
                                                    it.copy(
                                                        editSourceViewerMode = modeId,
                                                        activeEditViewer = if (modeId == "Multicam") "Timeline" else "Source"
                                                    )
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    var srcDropExpanded by remember { mutableStateOf(false) }
                    Box(modifier = Modifier.weight(1f, fill = false).padding(horizontal = 4.dp)) {
                        Row(
                            modifier = Modifier.clickable { srcDropExpanded = true },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val headerClipLabel = when {
                                state.editSourceViewerMode == "Multicam" -> multicamPreviewMediaItem?.name
                                isSourceTapeMode -> tapeHit?.segment?.item?.name?.let { "Tape: $it" } ?: "Source Tape (Empty)"
                                else -> sourceItem?.name
                            } ?: "No Source Clip"
                            Text(
                                text = headerClipLabel,
                                fontSize = 11.sp,
                                fontWeight = if (sourceFocused) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (sourceFocused) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = if (sourceFocused) ResolveColors.CoralRed else ResolveColors.TextMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = srcDropExpanded,
                            onDismissRequest = { srcDropExpanded = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            project.mediaPool.filter { it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
                                .forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text(item.name, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                        onClick = {
                                            srcDropExpanded = false
                                            val initialFrame = item.markInFrame ?: item.posterFrame ?: 0L
                                            val seg = tapeSegments.firstOrNull { it.item.id == item.id }
                                            controller.updateUi {
                                                it.copy(
                                                    sourceViewerMediaId = item.id,
                                                    selectedMediaPoolItemIds = setOf(item.id),
                                                    sourceViewerFrame = initialFrame,
                                                    cutSourceTapeFrame = if (it.editSourceViewerMode == "SourceTape" && seg != null) {
                                                        seg.tapeStartFrame + initialFrame.coerceIn(0L, (seg.clipDurationFrames - 1L).coerceAtLeast(0L))
                                                    } else it.cutSourceTapeFrame,
                                                    editSourceViewerMode = if (item.type == MediaItemType.MULTICAM_CLIP) "Multicam" else it.editSourceViewerMode,
                                                    activeEditViewer = "Source"
                                                )
                                            }
                                        }
                                    )
                                }
                        }
                    }

                    val srcFps = effectiveSourceItem?.fps?.takeIf { it.isFinite() && it > 0.0 } ?: fps
                    val headerFrame = if (isSourceTapeMode) (tapeHit?.localFrame ?: 0L) else state.sourceViewerFrame
                    Text(
                        text = TimecodeUtils.framesToTimecode(headerFrame, srcFps, effectiveSourceItem?.startTc ?: "00:00:00:00"),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (sourceFocused) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sourceFocused) ResolveColors.CoralRed else ResolveColors.TextSecondary
                    )
                }

                // Source Frame Viewport + Direct Drag + Bottom-Center Video-Only / Audio-Only Stream Pills — ソース映像表示＋直接ドラッグ＋映像のみ／音声のみ抽出ストリームピル
                val sourceViewportFrame = when {
                    state.editSourceViewerMode == "Multicam" && activeTimelineMulticamClip != null && timeline != null ->
                        activeTimelineMulticamClip.computeSourceFrameAt(timeline.playheadFrame)
                    isSourceTapeMode -> tapeHit?.localFrame ?: 0L
                    else -> state.sourceViewerFrame
                }
                var srcViewportOriginInRoot by remember { mutableStateOf(Offset.Zero) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .onGloballyPositioned { coords -> srcViewportOriginInRoot = coords.positionInRoot() }
                        .then(
                            if (effectiveSourceItem != null && state.editSourceViewerMode != "Multicam") {
                                Modifier.pointerInput(effectiveSourceItem.id) {
                                    var activeDrag: ResolveDragPayload.MediaPoolClip? = null
                                    var lastRootPos = Offset.Zero
                                    detectDragGestures(
                                        onDragStart = { startPos ->
                                            val src = curEffectiveSourceItem ?: return@detectDragGestures
                                            val payload = ResolveDragPayload.MediaPoolClip(
                                                mediaItemId = src.id,
                                                insertMode = MediaDragInsertMode.VIDEO_AND_AUDIO
                                            )
                                            activeDrag = payload
                                            lastRootPos = srcViewportOriginInRoot + startPos
                                            curOnDragMoveInRoot(lastRootPos)
                                            curController.updateUi {
                                                it.copy(
                                                    activeEditViewer = "Source",
                                                    activeDragPayload = payload
                                                )
                                            }
                                        },
                                        onDrag = { change, _ ->
                                            if (activeDrag == null) return@detectDragGestures
                                            change.consume()
                                            lastRootPos = srcViewportOriginInRoot + change.position
                                            curOnDragMoveInRoot(lastRootPos)
                                        },
                                        onDragEnd = {
                                            val payload = activeDrag
                                            activeDrag = null
                                            curController.updateUi { it.copy(activeDragPayload = null) }
                                            if (payload != null) {
                                                curOnCommitDropPayload(payload, lastRootPos)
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
                ) {
                    fun dispatchMulticamTileAction(angleIdx: Int, switchOnly: Boolean) {
                        val snap = curState
                        val tlSnap = snap.activeProject.activeTimeline
                        if (tlSnap != null && (activeTimelineMulticamClip != null || multicamMediaIds.isNotEmpty())) {
                            val switchVideo = snap.multicamSwitchMode != MediaDragInsertMode.AUDIO_ONLY
                            val switchAudio = snap.multicamSwitchMode != MediaDragInsertMode.VIDEO_ONLY
                            val actionLabel = if (switchOnly) {
                                "Switched Multicam to Angle ${angleIdx + 1}"
                            } else {
                                "Multicam Cut to Angle ${angleIdx + 1}"
                            }
                            curController.mutateProject(
                                UndoStackDomain.TIMELINE_EDITORIAL,
                                actionLabel
                            ) { proj ->
                                val mcIds = proj.mediaPool.filter { it.type == MediaItemType.MULTICAM_CLIP }.map { it.id }.toSet()
                                proj.copy(
                                    timelines = proj.timelines.map { t ->
                                        if (t.id != tlSnap.id) t else {
                                            val ph = t.playheadFrame
                                            val liveClip = t.clips
                                                .filter { c ->
                                                    c.trackType == TrackType.VIDEO && c.enabled &&
                                                        ph in c.recordStartFrame until c.recordEndFrame &&
                                                        c.mediaPoolItemId in mcIds
                                                }
                                                .maxByOrNull { it.trackIndex }
                                                ?: t.clips
                                                    .filter { c ->
                                                        c.trackType == TrackType.AUDIO && c.enabled &&
                                                            ph in c.recordStartFrame until c.recordEndFrame &&
                                                            c.mediaPoolItemId in mcIds
                                                    }
                                                    .minByOrNull { it.trackIndex }
                                                ?: activeTimelineMulticamClip?.let { fb -> t.clips.firstOrNull { it.id == fb.id } }
                                            if (liveClip == null) {
                                                t
                                            } else {
                                                val clipMcItem = liveClip.mediaPoolItemId?.let { mid ->
                                                    proj.mediaPool.firstOrNull { it.id == mid }
                                                }
                                                val maxAngles = clipMcItem?.multicamAngles
                                                    ?.map { it.angleIndex }
                                                    ?.distinct()
                                                    ?.size
                                                    ?.takeIf { it > 0 }
                                                    ?: multicamDistinctAngleCount
                                                TimelineEditEngine.cutOrSwitchMulticamAngle(
                                                    timeline = t,
                                                    clipId = liveClip.id,
                                                    newAngleIndex = angleIdx,
                                                    atFrame = ph,
                                                    cutAtPlayhead = !switchOnly,
                                                    switchVideo = switchVideo,
                                                    switchAudio = switchAudio,
                                                    maxAngleCount = maxAngles
                                                )
                                            }
                                        }
                                    }
                                )
                            }
                        } else if (multicamPreviewMediaItem?.type != MediaItemType.MULTICAM_CLIP) {
                            val angleItem = project.mediaPool
                                .filter { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY || it.type == MediaItemType.SUBCLIP }
                                .getOrNull(angleIdx)?.id
                            if (angleItem != null) {
                                curController.updateUi { it.copy(sourceViewerMediaId = angleItem) }
                            }
                        }
                    }

                    ResolveFrameViewport(
                        project = project,
                        isSourceViewer = true,
                        sourceMediaItem = if (state.editSourceViewerMode == "Multicam") multicamPreviewMediaItem else effectiveSourceItem,
                        frameIndex = sourceViewportFrame,
                        customLuts = controller.customLuts,
                        isPlaying = state.isPlaying && (sourceFocused || state.editSourceViewerMode == "Multicam"),
                        viewerZoomPreset = state.viewerZoomPreset,
                        viewerZoomResetSignal = state.viewerZoomResetSignal,
                        editSourceViewerMode = if (isSourceTapeMode) "Clip" else state.editSourceViewerMode,
                        activeMulticamAngle = if (state.multicamSwitchMode == MediaDragInsertMode.AUDIO_ONLY) {
                            val partner = activeTimelineMulticamClip?.linkedClipId?.let { lid ->
                                timeline?.clips?.firstOrNull { it.id == lid }
                            }
                            (activeTimelineMulticamClip?.takeIf { it.trackType == TrackType.AUDIO } ?: partner ?: activeTimelineMulticamClip)
                                ?.activeMulticamAudioAngle ?: 0
                        } else {
                            val partner = activeTimelineMulticamClip?.linkedClipId?.let { lid ->
                                timeline?.clips?.firstOrNull { it.id == lid }
                            }
                            (activeTimelineMulticamClip?.takeIf { it.trackType == TrackType.VIDEO } ?: partner ?: activeTimelineMulticamClip)
                                ?.activeMulticamVideoAngle ?: 0
                        },
                        multicamGridLayout = state.multicamGridLayout,
                        multicamGridPage = mcSafePage,
                        onSelectMulticamAngle = { angleIdx ->
                            dispatchMulticamTileAction(angleIdx, switchOnly = false)
                        },
                        onSelectMulticamAngleWithMode = { angleIdx, switchOnly ->
                            dispatchMulticamTileAction(angleIdx, switchOnly = switchOnly)
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Filmstrip (`Video Only`) & Waveform (`Audio Only`) Hover/Transport Stream Pills
                    if (effectiveSourceItem != null && state.editSourceViewerMode != "Multicam") {
                        val hasVideoStream = effectiveSourceItem.type != MediaItemType.AUDIO
                        val hasAudioStream = effectiveSourceItem.type != MediaItemType.STILL_IMAGE &&
                            effectiveSourceItem.type != MediaItemType.RAW_PHOTO &&
                            effectiveSourceItem.type != MediaItemType.VIDEO_ONLY
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 6.dp)
                                .background(Color(0xCC12141A), RoundedCornerShape(4.dp))
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SourceViewerStreamDragButton(
                                icon = Icons.Default.Movie,
                                label = "Video Only",
                                enabled = hasVideoStream,
                                sourceItemId = effectiveSourceItem.id,
                                insertMode = MediaDragInsertMode.VIDEO_ONLY,
                                controller = controller,
                                onDragMoveInRoot = onDragMoveInRoot,
                                onCommitDropPayload = onCommitDropPayload,
                                onClickQuickInsert = { quickInsertSourceStream(videoOnly = true) }
                            )
                            SourceViewerStreamDragButton(
                                icon = Icons.Default.GraphicEq,
                                label = "Audio Only",
                                enabled = hasAudioStream,
                                sourceItemId = effectiveSourceItem.id,
                                insertMode = MediaDragInsertMode.AUDIO_ONLY,
                                controller = controller,
                                onDragMoveInRoot = onDragMoveInRoot,
                                onCommitDropPayload = onCommitDropPayload,
                                onClickQuickInsert = { quickInsertSourceStream(videoOnly = false) }
                            )
                        }
                    }
                }

                // Multicam Left Source Viewer Footer (`[V+A | Video | Audio]` + Grid Layout `Default/1x2/2x2/3x3/4x4` + `< Page >`)
                if (state.editSourceViewerMode == "Multicam") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                            .background(ResolveColors.SubToolbarBg)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            listOf(
                                "V+A" to MediaDragInsertMode.VIDEO_AND_AUDIO,
                                "Video" to MediaDragInsertMode.VIDEO_ONLY,
                                "Audio" to MediaDragInsertMode.AUDIO_ONLY
                            ).forEach { (pillLabel, swMode) ->
                                val selectedSw = state.multicamSwitchMode == swMode
                                Box(
                                    modifier = Modifier
                                        .height(19.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (selectedSw) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                                        .border(
                                            0.5.dp,
                                            if (selectedSw) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                            RoundedCornerShape(3.dp)
                                        )
                                        .clickable { controller.updateUi { it.copy(multicamSwitchMode = swMode) } }
                                        .padding(horizontal = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = pillLabel,
                                        fontSize = 8.5.sp,
                                        fontWeight = if (selectedSw) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selectedSw) ResolveColors.CoralRed else ResolveColors.TextSecondary
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            var mcGridMenuOpen by remember { mutableStateOf(false) }
                            Box {
                                Row(
                                    modifier = Modifier
                                        .height(19.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(ResolveColors.InputFieldBg)
                                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                        .clickable { mcGridMenuOpen = true }
                                        .padding(horizontal = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.GridView,
                                        contentDescription = "Multicam Grid Layout",
                                        tint = ResolveColors.TextSecondary,
                                        modifier = Modifier.size(10.dp)
                                    )
                                    Text(
                                        text = state.multicamGridLayout,
                                        fontSize = 8.5.sp,
                                        color = ResolveColors.TextPrimary
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = null,
                                        tint = ResolveColors.TextMuted,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = mcGridMenuOpen,
                                    onDismissRequest = { mcGridMenuOpen = false },
                                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                ) {
                                    listOf("Default", "1x2", "2x2", "3x3", "4x4").forEach { layoutOpt ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = layoutOpt,
                                                    fontSize = 11.sp,
                                                    color = if (state.multicamGridLayout == layoutOpt) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                                )
                                            },
                                            onClick = {
                                                mcGridMenuOpen = false
                                                controller.updateUi {
                                                    it.copy(
                                                        multicamUi = it.multicamUi.copy(
                                                            gridLayout = layoutOpt,
                                                            gridPage = 0
                                                        )
                                                    )
                                                }
                                            }
                                        )
                                    }
                                }
                            }

                            if (multicamDistinctAngleCount > mcCellsPerPage) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .height(19.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(ResolveColors.InputFieldBg)
                                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                            .clickable(enabled = mcSafePage > 0) {
                                                controller.updateUi {
                                                    it.copy(
                                                        multicamUi = it.multicamUi.copy(
                                                            gridPage = (mcSafePage - 1).coerceAtLeast(0)
                                                        )
                                                    )
                                                }
                                            }
                                            .padding(horizontal = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "<",
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (mcSafePage > 0) ResolveColors.TextPrimary else ResolveColors.TextDisabled
                                        )
                                    }
                                    Text(
                                        text = "${mcSafePage + 1}/${mcMaxPage + 1}",
                                        fontSize = 8.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextMuted
                                    )
                                    Box(
                                        modifier = Modifier
                                            .height(19.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(ResolveColors.InputFieldBg)
                                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                            .clickable(enabled = mcSafePage < mcMaxPage) {
                                                controller.updateUi {
                                                    it.copy(
                                                        multicamUi = it.multicamUi.copy(
                                                            gridPage = (mcSafePage + 1).coerceAtMost(mcMaxPage)
                                                        )
                                                    )
                                                }
                                            }
                                            .padding(horizontal = 4.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = ">",
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (mcSafePage < mcMaxPage) ResolveColors.TextPrimary else ResolveColors.TextDisabled
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Source Scrubber + Transport (drives Timeline playback without interrupting transport when in Multicam mode!)
                val isMulticamLiveMode = state.editSourceViewerMode == "Multicam" && timeline != null
                ViewerScrubberAndTransport(
                    currentFrame = when {
                        isMulticamLiveMode -> timeline?.playheadFrame ?: 0L
                        isSourceTapeMode -> state.cutSourceTapeFrame.coerceIn(0L, (tapeTotalFrames - 1L).coerceAtLeast(0L))
                        else -> state.sourceViewerFrame
                    },
                    totalFrames = when {
                        isMulticamLiveMode -> (timeline?.durationFrames ?: 240L).coerceAtLeast(1L)
                        isSourceTapeMode -> tapeTotalFrames
                        else -> (effectiveSourceItem?.durationFrames ?: 120L).coerceAtLeast(1L)
                    },
                    markIn = if (isMulticamLiveMode) timeline?.markInFrame else if (isSourceTapeMode) null else effectiveSourceItem?.markInFrame,
                    markOut = if (isMulticamLiveMode) timeline?.markOutFrame else if (isSourceTapeMode) null else effectiveSourceItem?.markOutFrame,
                    tapeSegments = if (isSourceTapeMode) tapeSegments else emptyList(),
                    activeTapeSegment = if (isSourceTapeMode) tapeHit?.segment else null,
                    isPlaying = state.isPlaying && (sourceFocused || isMulticamLiveMode),
                    loopEnabled = state.loopPlayback,
                    onSeek = { f ->
                        when {
                            isMulticamLiveMode -> controller.seekTimelineFrame(f)
                            isSourceTapeMode -> seekEditSourceTape(f)
                            else -> {
                                controller.updateUi { if (it.activeEditViewer != "Source") it.copy(activeEditViewer = "Source") else it }
                                controller.seekSourceFrame(f)
                            }
                        }
                    },
                    onStepPrev = {
                        when {
                            isMulticamLiveMode -> controller.jumpPrevEditPoint()
                            isSourceTapeMode -> {
                                val curHit = tapeHit
                                if (curHit != null && curHit.localFrame > 2L) {
                                    seekEditSourceTape(curHit.segment.tapeStartFrame)
                                } else if (curHit != null && curHit.segmentIndex > 0) {
                                    seekEditSourceTape(tapeSegments[curHit.segmentIndex - 1].tapeStartFrame)
                                } else {
                                    seekEditSourceTape(state.cutSourceTapeFrame - 1L)
                                }
                            }
                            else -> {
                                controller.updateUi { if (it.activeEditViewer != "Source") it.copy(activeEditViewer = "Source") else it }
                                controller.seekSourceFrame(state.sourceViewerFrame - 1L)
                            }
                        }
                    },
                    onStepNext = {
                        when {
                            isMulticamLiveMode -> controller.jumpNextEditPoint()
                            isSourceTapeMode -> {
                                val curHit = tapeHit
                                if (curHit != null && curHit.segmentIndex + 1 < tapeSegments.size) {
                                    seekEditSourceTape(tapeSegments[curHit.segmentIndex + 1].tapeStartFrame)
                                } else {
                                    seekEditSourceTape(state.cutSourceTapeFrame + 1L)
                                }
                            }
                            else -> {
                                controller.updateUi { if (it.activeEditViewer != "Source") it.copy(activeEditViewer = "Source") else it }
                                controller.seekSourceFrame(state.sourceViewerFrame + 1L)
                            }
                        }
                    },
                    onPlayPause = {
                        if (!sourceFocused && !isMulticamLiveMode && state.editSourceViewerMode != "Multicam") {
                            controller.updateUi { it.copy(activeEditViewer = "Source") }
                        }
                        controller.togglePlayPause()
                    },
                    onMarkIn = {
                        val targetViewer = if (isMulticamLiveMode) "Timeline" else "Source"
                        controller.updateUi { ui ->
                            ui.copy(
                                activeEditViewer = targetViewer,
                                sourceViewerMediaId = if (targetViewer == "Source" && !isSourceTapeMode) {
                                    ui.sourceViewerMediaId ?: effectiveSourceItem?.id
                                } else ui.sourceViewerMediaId
                            )
                        }
                        controller.markIn()
                    },
                    onMarkOut = {
                        val targetViewer = if (isMulticamLiveMode) "Timeline" else "Source"
                        controller.updateUi { ui ->
                            ui.copy(
                                activeEditViewer = targetViewer,
                                sourceViewerMediaId = if (targetViewer == "Source" && !isSourceTapeMode) {
                                    ui.sourceViewerMediaId ?: effectiveSourceItem?.id
                                } else ui.sourceViewerMediaId
                            )
                        }
                        controller.markOut()
                    },
                    onToggleLoop = { controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) } }
                )
            }

            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        }

        // Right: Timeline Program Viewer (Graded unless Shift+D bypass is active!) — 右側：タイムラインプログラムビューア（Shift+Dバイパス対応）
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(ResolveColors.SubToolbarBg)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (!curSingleViewer && ev.changes.any { it.pressed }) {
                                curController.updateUi { ui ->
                                    if (ui.activeEditViewer != "Timeline") ui.copy(activeEditViewer = "Timeline") else ui
                                }
                            }
                        }
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(if (timelineFocused) ResolveColors.CoralRed else Color.Transparent)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(ResolveColors.SubToolbarBg)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    // Viewer Zoom Preset Dropdown (`Fit`, `25%`, `50%`, `100%`, `200%`, `400%`)
                    ResolveViewerZoomDropdown(
                        currentPreset = state.viewerZoomPreset,
                        onSelectPreset = { preset ->
                            controller.updateUi {
                                it.copy(
                                    viewerZoomPreset = preset,
                                    viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                                )
                            }
                        }
                    )

                    // On-Screen Overlay Mode Dropdown (`Off`, `Transform`, `Crop`, `DynamicZoom`, `Annotations`)
                    var overlayMenu by remember { mutableStateOf(false) }
                    Box {
                        Text(
                            text = when (viewerOverlayMode) {
                                "Off" -> "Overlay ▾"
                                "DynamicZoom" -> "DynZoom ▾"
                                "Annotations" -> "Annotate ▾"
                                "VFXOverlay", "FusionOverlay" -> "VFX Overlay ▾"
                                "PowerWindow" -> "Power Window ▾"
                                else -> "$viewerOverlayMode ▾"
                            },
                            fontSize = 10.sp,
                            color = if (viewerOverlayMode != "Off") ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.clickable { overlayMenu = true }
                        )
                        DropdownMenu(
                            expanded = overlayMenu,
                            onDismissRequest = { overlayMenu = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            listOf(
                                "Off" to "Off",
                                "Transform" to "Transform",
                                "Crop" to "Crop",
                                "DynamicZoom" to "Dynamic Zoom",
                                "VFXOverlay" to "VFX Overlay",
                                "PowerWindow" to "Power Window",
                                "Annotations" to "Annotations (Marker Pen)"
                            ).forEach { (modeKey, modeLbl) ->
                                val isActiveMode = viewerOverlayMode == modeKey ||
                                    (modeKey == "VFXOverlay" && viewerOverlayMode == "FusionOverlay")
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = modeLbl,
                                            fontSize = 11.sp,
                                            color = if (isActiveMode) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                        )
                                    },
                                    onClick = {
                                        overlayMenu = false
                                        onChangeOverlayMode(modeKey)
                                    }
                                )
                            }
                        }
                    }

                    // Safe Area Guides & Aspect Blanking Menu
                    var safeMenu by remember { mutableStateOf(false) }
                    Box {
                        Text(
                            text = "Safe ▾",
                            fontSize = 10.sp,
                            color = if (state.safeAreaEnabled) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.clickable { safeMenu = true }
                        )
                        DropdownMenu(
                            expanded = safeMenu,
                            onDismissRequest = { safeMenu = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (state.safeAreaEnabled) "✓ Safe Area Guides On" else "Enable Safe Area Guides",
                                        fontSize = 11.sp,
                                        color = if (state.safeAreaEnabled) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                    )
                                },
                                onClick = {
                                    controller.updateUi { it.copy(safeAreaEnabled = !it.safeAreaEnabled) }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("${if (state.showActionSafe) "✓ " else ""}Action Safe (90%)", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                onClick = { controller.updateUi { it.copy(safeAreaEnabled = true, showActionSafe = !it.showActionSafe) } }
                            )
                            DropdownMenuItem(
                                text = { Text("${if (state.showTitleSafe) "✓ " else ""}Title Safe (80%)", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                onClick = { controller.updateUi { it.copy(safeAreaEnabled = true, showTitleSafe = !it.showTitleSafe) } }
                            )
                            DropdownMenuItem(
                                text = { Text("${if (state.showCenterCrosshair) "✓ " else ""}Center Crosshair", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                onClick = { controller.updateUi { it.copy(safeAreaEnabled = true, showCenterCrosshair = !it.showCenterCrosshair) } }
                            )
                            HorizontalDivider(color = ResolveColors.SubtleBorder)
                            listOf(
                                0f to "Aspect Overlay: Off",
                                2.39f to "Aspect: 2.39:1 Scope",
                                1.85f to "Aspect: 1.85:1 Flat",
                                1.0f to "Aspect: 1:1 Square",
                                0.5625f to "Aspect: 9:16 Social"
                            ).forEach { (ratio, lbl) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = lbl,
                                            fontSize = 11.sp,
                                            color = if (abs(state.safeAreaAspectOverlay - ratio) < 0.02f && (ratio == 0f || state.safeAreaEnabled)) {
                                                ResolveColors.CoralRed
                                            } else ResolveColors.TextPrimary
                                        )
                                    },
                                    onClick = {
                                        safeMenu = false
                                        controller.updateUi {
                                            it.copy(
                                                safeAreaEnabled = if (ratio > 0f) true else it.safeAreaEnabled,
                                                safeAreaAspectOverlay = ratio
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // Shift+D Color/VFX Grade Bypass Toggle
                    Text(
                        text = if (state.bypassColorAndFusion) "Bypass" else "Grade",
                        fontSize = 10.sp,
                        color = if (state.bypassColorAndFusion) ResolveColors.CoralRed else ResolveColors.MeterSafeGreen,
                        modifier = Modifier.clickable {
                            controller.updateUi { it.copy(bypassColorAndFusion = !it.bypassColorAndFusion) }
                        }
                    )
                }

                // Active Timeline Selector in Coral-Red (#E64B3D) when Timeline Viewer is focused
                var tlDropdown by remember { mutableStateOf(false) }
                Box(modifier = Modifier.weight(1f, fill = false).padding(horizontal = 4.dp)) {
                    Row(
                        modifier = Modifier.clickable { tlDropdown = true },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = timeline?.name ?: "No Timeline",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (timelineFocused) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            Icons.Default.ArrowDropDown,
                            contentDescription = null,
                            tint = if (timelineFocused) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = tlDropdown,
                        onDismissRequest = { tlDropdown = false },
                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                    ) {
                        project.timelines.forEach { tl ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        tl.name,
                                        fontSize = 11.sp,
                                        color = if (tl.id == timeline?.id) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                    )
                                },
                                onClick = {
                                    tlDropdown = false
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                        p.copy(activeTimelineId = tl.id)
                                    }
                                    controller.updateUi { it.copy(activeEditViewer = "Timeline", timelineStackBreadcrumbs = emptyList()) }
                                }
                            )
                        }
                        HorizontalDivider(color = ResolveColors.SubtleBorder)
                        DropdownMenuItem(
                            text = { Text("Data Burn-In...", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                tlDropdown = false
                                controller.updateUi { it.copy(showDataBurnInWindow = true) }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("+ Create New Timeline...", fontSize = 11.sp, color = ResolveColors.CoralRed) },
                            onClick = {
                                tlDropdown = false
                                controller.updateUi { it.copy(showNewTimelineDialog = true) }
                            }
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    ResolveStereoPeakMeter(
                        leftDb = state.liveAudioLeftDb,
                        rightDb = state.liveAudioRightDb,
                        showScaleLabels = false,
                        modifier = Modifier.width(10.dp).height(18.dp)
                    )
                    val tcDisplay = TimecodeUtils.framesToTimecode(
                        frame = timeline?.playheadFrame ?: 0L,
                        fps = fps,
                        startTc = timeline?.startTimecode ?: "01:00:00:00"
                    )
                    Text(
                        text = tcDisplay,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = if (timelineFocused) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                        modifier = Modifier.clickable {
                            controller.updateUi { it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "") }
                        }
                    )
                    IconButton(onClick = onToggleSingleViewer, modifier = Modifier.size(18.dp)) {
                        Icon(
                            imageVector = if (singleViewerMode) Icons.Default.ViewColumn else Icons.Default.CropSquare,
                            contentDescription = "Single / Dual Viewer Mode",
                            tint = ResolveColors.TextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            var localTlViewerBounds by remember { mutableStateOf<Rect?>(null) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onGloballyPositioned { coords ->
                        val pos = coords.positionInRoot()
                        val sz = coords.size
                        val r = Rect(pos.x, pos.y, pos.x + sz.width, pos.y + sz.height)
                        localTlViewerBounds = r
                        dropHitState.timelineViewerBoundsInRoot = r
                    }
            ) {
                ResolveFrameViewport(
                    project = project,
                    isSourceViewer = false,
                    timeline = timeline,
                    frameIndex = timeline?.playheadFrame ?: 0L,
                    bypassColorAndFusion = state.bypassColorAndFusion,
                    showTransformOverlay = viewerOverlayMode == "Transform",
                    showCropOverlay = viewerOverlayMode == "Crop",
                    showDynamicZoomOverlay = viewerOverlayMode == "DynamicZoom",
                    showSafeAreaGuides = state.safeAreaEnabled,
                    showActionSafe = state.showActionSafe,
                    showTitleSafe = state.showTitleSafe,
                    showCenterCrosshair = state.showCenterCrosshair,
                    safeAreaAspectOverlay = state.safeAreaAspectOverlay,
                    showAnnotationOverlay = viewerOverlayMode == "Annotations",
                    viewerZoomPreset = state.viewerZoomPreset,
                    viewerZoomResetSignal = state.viewerZoomResetSignal,
                    trimHudInfo = activeTrimHud,
                    selectedClipId = selectedVideoClipId,
                    customLuts = controller.customLuts,
                    isPlaying = state.isPlaying && timelineFocused,
                    onUpdateClipProperties = { clipId, propTransform ->
                        val tlId = timeline?.id ?: return@ResolveFrameViewport
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                            p.copy(
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != tlId) tl else tl.copy(
                                        clips = tl.clips.map { c ->
                                            if (c.id != clipId) c else {
                                                val ph = tl.playheadFrame
                                                val rawOld = c.properties
                                                val evalOld = rawOld.copy(
                                                    positionX = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "positionX", rawOld.positionX, ph),
                                                    positionY = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "positionY", rawOld.positionY, ph),
                                                    zoomX = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "zoomX", rawOld.zoomX, ph),
                                                    zoomY = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "zoomY", rawOld.zoomY, ph),
                                                    rotationAngle = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "rotationAngle", rawOld.rotationAngle, ph),
                                                    anchorX = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "anchorX", rawOld.anchorX, ph),
                                                    anchorY = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "anchorY", rawOld.anchorY, ph),
                                                    cropLeft = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "cropLeft", rawOld.cropLeft, ph),
                                                    cropRight = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "cropRight", rawOld.cropRight, ph),
                                                    cropTop = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "cropTop", rawOld.cropTop, ph),
                                                    cropBottom = TimelineFrameCompositor.evaluateClipKeyframedValue(c, "cropBottom", rawOld.cropBottom, ph)
                                                )
                                                val newProps = propTransform(evalOld)
                                                val localOff = (ph - c.recordStartFrame).coerceIn(0L, c.durationFrames.coerceAtLeast(0L))
                                                var nextKfs = c.keyframes
                                                fun syncAnimatedKey(key: String, before: Float, after: Float) {
                                                    if (abs(after - before) > 1e-4f && nextKfs[key]?.isNotEmpty() == true) {
                                                        val list = nextKfs[key].orEmpty().filterNot { it.frameOffset == localOff }
                                                        nextKfs = nextKfs + (key to (list + KeyframePoint(localOff, after, "Smooth")).sortedBy { it.frameOffset })
                                                    }
                                                }
                                                syncAnimatedKey("positionX", evalOld.positionX, newProps.positionX)
                                                syncAnimatedKey("positionY", evalOld.positionY, newProps.positionY)
                                                syncAnimatedKey("zoomX", evalOld.zoomX, newProps.zoomX)
                                                syncAnimatedKey("zoomY", evalOld.zoomY, newProps.zoomY)
                                                syncAnimatedKey("rotationAngle", evalOld.rotationAngle, newProps.rotationAngle)
                                                syncAnimatedKey("anchorX", evalOld.anchorX, newProps.anchorX)
                                                syncAnimatedKey("anchorY", evalOld.anchorY, newProps.anchorY)
                                                syncAnimatedKey("cropLeft", evalOld.cropLeft, newProps.cropLeft)
                                                syncAnimatedKey("cropRight", evalOld.cropRight, newProps.cropRight)
                                                syncAnimatedKey("cropTop", evalOld.cropTop, newProps.cropTop)
                                                syncAnimatedKey("cropBottom", evalOld.cropBottom, newProps.cropBottom)
                                                c.copy(properties = newProps, keyframes = nextKfs)
                                            }
                                        }
                                    )
                                }
                            )
                        }
                    },
                    onAddAnnotationStroke = { stroke ->
                        val tl = timeline ?: return@ResolveFrameViewport
                        val ph = tl.playheadFrame
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Marker Annotation") { p ->
                            p.copy(
                                timelines = p.timelines.map { t ->
                                    if (t.id != tl.id) t else {
                                        val existingMk = t.markers.firstOrNull { ph in it.frameId until (it.frameId + it.durationFrames.coerceAtLeast(1L)) }
                                        val updatedMk = if (existingMk != null) {
                                            existingMk.copy(annotations = existingMk.annotations + stroke)
                                        } else {
                                            MarkerModel(
                                                frameId = ph,
                                                color = "Blue",
                                                name = "Annotated Marker",
                                                annotations = listOf(stroke)
                                            )
                                        }
                                        TimelineEditEngine.addOrUpdateMarker(t, updatedMk)
                                    }
                                }
                            )
                        }
                    },
                    onClearAnnotations = {
                        val tl = timeline ?: return@ResolveFrameViewport
                        val ph = tl.playheadFrame
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Marker Annotations") { p ->
                            p.copy(
                                timelines = p.timelines.map { t ->
                                    if (t.id != tl.id) t else t.copy(
                                        markers = t.markers.map { m ->
                                            if (ph in m.frameId until (m.frameId + m.durationFrames.coerceAtLeast(1L))) {
                                                m.copy(annotations = emptyList())
                                            } else m
                                        },
                                        clips = t.clips.map { c ->
                                            if (ph in c.recordStartFrame until c.recordEndFrame) {
                                                val loc = ph - c.recordStartFrame
                                                c.copy(
                                                    markers = c.markers.map { cm ->
                                                        if (loc in cm.frameId until (cm.frameId + cm.durationFrames.coerceAtLeast(1L))) {
                                                            cm.copy(annotations = emptyList())
                                                        } else cm
                                                    }
                                                )
                                            } else c
                                        }
                                    )
                                }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // 7-Action Edit Drop Overlay when dragging a MediaPoolClip — クリップドラッグ時に展開される7ゾーン3点/4点編集ドロップオーバーレイ
                val activeClipDrag = state.activeDragPayload as? ResolveDragPayload.MediaPoolClip
                if (activeClipDrag != null) {
                    TimelineViewerSevenZoneDropOverlay(
                        viewerBounds = localTlViewerBounds,
                        dragPointerInRoot = dragPointerInRoot,
                        insertMode = activeClipDrag.insertMode
                    )
                }
            }

            ViewerScrubberAndTransport(
                currentFrame = timeline?.playheadFrame ?: 0L,
                totalFrames = (timeline?.durationFrames ?: 240L).coerceAtLeast(1L),
                markIn = timeline?.markInFrame,
                markOut = timeline?.markOutFrame,
                isPlaying = state.isPlaying && timelineFocused,
                loopEnabled = state.loopPlayback,
                onSeek = { f ->
                    controller.updateUi { if (it.activeEditViewer != "Timeline") it.copy(activeEditViewer = "Timeline") else it }
                    controller.seekTimelineFrame(f)
                },
                onStepPrev = {
                    controller.updateUi { if (it.activeEditViewer != "Timeline") it.copy(activeEditViewer = "Timeline") else it }
                    controller.jumpPrevEditPoint()
                },
                onStepNext = {
                    controller.updateUi { if (it.activeEditViewer != "Timeline") it.copy(activeEditViewer = "Timeline") else it }
                    controller.jumpNextEditPoint()
                },
                onPlayPause = {
                    if (!timelineFocused) {
                        controller.updateUi { it.copy(activeEditViewer = "Timeline") }
                    }
                    controller.togglePlayPause()
                },
                onMarkIn = {
                    if (!timelineFocused) controller.updateUi { it.copy(activeEditViewer = "Timeline") }
                    controller.markIn()
                },
                onMarkOut = {
                    if (!timelineFocused) controller.updateUi { it.copy(activeEditViewer = "Timeline") }
                    controller.markOut()
                },
                onToggleLoop = { controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) } },
                leadingTransportContent = {
                    // Bottom-Left On-Screen Overlay Selector (`Off`, `Transform`, `Crop`, `Dynamic Zoom`) — 左下オンスクリーン空間ギズモ切替（オフ・変形・クロップ・ダイナミックズーム）
                    var btmOverlayMenu by remember { mutableStateOf(false) }
                    Box {
                        Row(
                            modifier = Modifier
                                .height(20.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (viewerOverlayMode != "Off") ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                                .border(
                                    0.5.dp,
                                    if (viewerOverlayMode != "Off") ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                    RoundedCornerShape(3.dp)
                                )
                                .clickable { btmOverlayMenu = true }
                                .padding(horizontal = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = when (viewerOverlayMode) {
                                    "Crop" -> Icons.Default.Crop
                                    "DynamicZoom" -> Icons.Default.ZoomOutMap
                                    "VFXOverlay", "FusionOverlay" -> Icons.Default.AutoAwesome
                                    "PowerWindow" -> Icons.Default.CenterFocusStrong
                                    "Annotations" -> Icons.Default.Edit
                                    else -> Icons.Default.OpenWith
                                },
                                contentDescription = "On-Screen Overlay Mode",
                                tint = if (viewerOverlayMode != "Off") ResolveColors.CoralRed else ResolveColors.TextSecondary,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = when (viewerOverlayMode) {
                                    "DynamicZoom" -> "Dynamic Zoom"
                                    "Annotations" -> "Annotations"
                                    "VFXOverlay", "FusionOverlay" -> "VFX Overlay"
                                    "PowerWindow" -> "Power Window"
                                    else -> viewerOverlayMode
                                },
                                fontSize = 8.5.sp,
                                color = if (viewerOverlayMode != "Off") ResolveColors.CoralRed else ResolveColors.TextSecondary,
                                maxLines = 1
                            )
                            Icon(
                                Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = ResolveColors.TextMuted,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = btmOverlayMenu,
                            onDismissRequest = { btmOverlayMenu = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            listOf(
                                "Off" to "Off",
                                "Transform" to "Transform",
                                "Crop" to "Crop",
                                "DynamicZoom" to "Dynamic Zoom",
                                "VFXOverlay" to "VFX Overlay",
                                "PowerWindow" to "Power Window",
                                "Annotations" to "Annotations"
                            ).forEach { (modeKey, modeLabel) ->
                                val isActiveMode = viewerOverlayMode == modeKey ||
                                    (modeKey == "VFXOverlay" && viewerOverlayMode == "FusionOverlay")
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = modeLabel,
                                            fontSize = 11.sp,
                                            color = if (isActiveMode) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                        )
                                    },
                                    onClick = {
                                        btmOverlayMenu = false
                                        onChangeOverlayMode(modeKey)
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    }
}
