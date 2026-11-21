/**
 * BookCut Studio — Cut Page Combined Single Viewer, Sync Bin Multiview & 9-Tool Quick HUD
 * (`CutViewerAndQuickHud.kt`).
 *
 * Implements the unified Cut Page monitor deck:
 * - [CutCombinedViewerPanel]: Switches seamlessly among `Source Clip`, virtual concatenated `Source Tape`
 *   (with bin breadcrumbs & clip boundary ticks), `Timeline` program output, and live `2x2` / `3x3`
 *   `Sync Bin` multiview camera angle tiles (click any tile `1..9` to select or trigger `Live Overwrite`
 *   onto `V2`), flanked by a slim `-50..0 dBFS` stereo peak meter, In/Out transport bar, and `Fast Review`.
 * - [CutViewerActiveToolQuickHud], [CutMiniSlider], [CutHudPill]: Compact overlay controls for all 9
 *   Cut Viewer Tools (`Transform`, `Crop`, `Dynamic Zoom`, `Composite`, `Audio`, `Speed`, `Stabilize`,
 *   `Studio FX`, `Color`).
 *
 * 【日本語概要】
 * BookCut Studio — カットページ統合シングルビューア・シンクビンマルチビュー＆9種クイックツールHUD (`CutViewerAndQuickHud.kt`)。
 * - [CutCombinedViewerPanel]：`Source Clip`・仮想連結リール `Source Tape`（パンくずリスト＆境界目盛り付き）・`Timeline` 本線出力・
 *   `2x2`／`3x3` シンクビンマルチビュー（アングル `1..9` クリックで選択＆`V2` ライブ上書き）を単一モニターでシームレスに切り替え、
 *   右端ステレオdBFSピークメーター、イン／アウト操作、ファストレビュー可変速再生を統合します。
 * - [CutViewerActiveToolQuickHud]：9種のクイックビューアツール（変形・クロップ・ダイナミックズーム・合成・音声・速度・スタビライズ・Studio FX・カラー）のオーバーレイHUD。
 */

package io.github.bookcut.studio.ui.cut

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed as lazyListItemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.gfx.ProceduralFrameGenerator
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
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TimelinePointerZoneKind
import io.github.bookcut.studio.engine.nle.TrackHoverHitResult
import io.github.bookcut.studio.engine.nle.TrimOperation
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.edit.ResolveCompactAudioMixer
import io.github.bookcut.studio.ui.edit.ResolveDockedKeyframesPanel
import io.github.bookcut.studio.ui.edit.ResolveNleInspectorPanel
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import java.util.Locale
import java.util.UUID
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density

/**
 * Ordered list of the 9 quick-access Cut Page Viewer Tools exposed in the viewer header bar.
 *
 * 【日本語】カットページのビューア上部に並ぶ9種類のクイック調整ツール一覧。
 */
internal val CUT_VIEWER_TOOLS = listOf(
    "Transform",
    "Crop",
    "Dynamic Zoom",
    "Composite",
    "Audio",
    "Speed",
    "Stabilize",
    "Studio FX",
    "Color"
)


/**
 * Unified Cut Page monitor hosting `Source Clip`, `Source Tape`, `Timeline`, and `Sync Bin` multiview
 * modes, interactive spatial overlays, stereo peak metering, In/Out scrubber, and `Fast Review` transport.
 *
 * 【日本語】ソースクリップ・ソーステープ・タイムライン・シンクビンマルチビューの4モードと、空間ギズモ・ステレオメーター・ファストレビュー再生を統合したカットページ専用モニター。
 */
@Composable
internal fun CutCombinedViewerPanel(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    tapeClips: List<MediaPoolItem>,
    tapeSegments: List<SourceTapeSegment>,
    tapeTotalFrames: Long,
    sourceTapeFrame: Long,
    onSeekSourceTape: (Long) -> Unit,
    syncAngles: List<SyncAngleEntry>,
    activeSyncAngleIndex: Int,
    liveOverwrite: Boolean,
    force3x3Grid: Boolean,
    onToggleForce3x3Grid: () -> Unit,
    onCutSyncAngle: (SyncAngleEntry) -> Unit,
    fastReviewActive: Boolean,
    onToggleFastReview: () -> Unit,
    showViewerTools: Boolean,
    onToggleViewerTools: () -> Unit,
    activeViewerTool: String,
    onSelectViewerTool: (String) -> Unit,
    tcDisplayMode: String,
    onCycleTcMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val fps = (if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate)
        .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val playheadFrame = timeline?.playheadFrame ?: 0L

    val activeSourceClip = remember(project.mediaPool, state.powerBinItems, state.sourceViewerMediaId, state.selectedMediaPoolItemIds) {
        (project.mediaPool + state.powerBinItems).firstOrNull { it.id == state.sourceViewerMediaId }
            ?: (project.mediaPool + state.powerBinItems).firstOrNull { it.id in state.selectedMediaPoolItemIds }
            ?: project.mediaPool.firstOrNull()
    }

    val activeTapeHit = remember(tapeSegments, sourceTapeFrame) {
        SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, sourceTapeFrame)
    }
    val currentTapeClip = remember(activeTapeHit, project.mediaPool, state.powerBinItems) {
        val id = activeTapeHit?.segment?.item?.id ?: return@remember null
        (project.mediaPool + state.powerBinItems).firstOrNull { it.id == id } ?: activeTapeHit.segment.item
    }
    val currentTapeLocalFrame = activeTapeHit?.localFrame ?: 0L
    val tapeBoundaryFractions = remember(tapeSegments, tapeTotalFrames) {
        if (tapeSegments.size <= 1 || tapeTotalFrames <= 0L) emptyList()
        else tapeSegments.dropLast(1).map { it.tapeEndFrame.toFloat() / tapeTotalFrames.toFloat() }
    }

    val isSyncMultiview = state.cutLeftDrawer == "Sync Bin"
    var showTimelineDropdown by remember { mutableStateOf(false) }

    // Target timeline clip for quick 9-Tool HUD adjustments:
    // Auto-targets the clip under playheadFrame FIRST, falling back to selectedTimelineClipIds only if playhead is over empty space!
    val targetToolClip: TimelineClip? = remember(timeline, state.selectedTimelineClipIds, playheadFrame) {
        if (timeline == null) return@remember null
        timeline.clips
            .filter { it.trackType == TrackType.VIDEO && it.enabled && playheadFrame in it.recordStartFrame until it.recordEndFrame }
            .maxByOrNull { it.trackIndex }
            ?: timeline.clips
                .filter { it.enabled && playheadFrame in it.recordStartFrame until it.recordEndFrame }
                .maxByOrNull { it.trackIndex }
            ?: timeline.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
            ?: timeline.clips.firstOrNull { it.id in state.selectedTimelineClipIds }
    }

    val targetAudioClip: TimelineClip? = remember(timeline, targetToolClip, playheadFrame) {
        if (timeline == null) return@remember null
        val linkedId = targetToolClip?.linkedClipId
        when {
            targetToolClip?.trackType == TrackType.AUDIO -> targetToolClip
            linkedId != null -> timeline.clips.firstOrNull { it.id == linkedId }
            else -> timeline.clips.firstOrNull {
                it.trackType == TrackType.AUDIO && it.enabled && playheadFrame in it.recordStartFrame until it.recordEndFrame
            }
        }
    }

    fun mutateTargetClip(label: String? = null, mutator: (TimelineClip) -> TimelineClip) {
        val clip = targetToolClip ?: return
        val tlId = timeline?.id ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, label) { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != tlId) tl else tl.copy(
                        clips = tl.clips.map { c -> if (c.id == clip.id) mutator(c) else c }
                    )
                }
            )
        }
    }

    fun mutateTargetAudioProps(label: String? = null, propMutator: (TimelineClipProperties) -> TimelineClipProperties) {
        val tlId = timeline?.id ?: return
        val idsToMutate = setOfNotNull(targetToolClip?.id, targetToolClip?.linkedClipId, targetAudioClip?.id)
        if (idsToMutate.isEmpty()) return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, label) { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != tlId) tl else tl.copy(
                        clips = tl.clips.map { c ->
                            if (c.id in idsToMutate) c.copy(properties = propMutator(c.properties)) else c
                        }
                    )
                }
            )
        }
    }

    Column(modifier = modifier.background(ResolveColors.SubToolbarBg)) {
        // Viewer Top Bar: Source Clip | Source Tape | Timeline + Zoom + Selector + Safe Area + Bypass
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf(
                Triple("Source Clip", Icons.Default.Movie, "Source Clip (Ungraded)"),
                Triple("Source Tape", Icons.Default.ViewCarousel, "Source Tape (Concatenated Bin Reel)"),
                Triple("Timeline", Icons.Default.ViewTimeline, "Timeline Program Output")
            ).forEach { (mode, icon, tip) ->
                val active = !isSyncMultiview && state.cutViewerMode == mode
                ResolvePlainTooltip(tip) {
                    Box(
                        modifier = Modifier
                            .height(22.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (active) ResolveColors.ElevatedCardBg else Color.Transparent)
                            .border(0.5.dp, if (active) ResolveColors.SubtleBorder else Color.Transparent, RoundedCornerShape(3.dp))
                            .clickable { controller.updateUi { it.copy(cutViewerMode = mode) } }
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Icon(icon, mode, tint = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                            Text(mode, fontSize = 9.sp, color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted)
                        }
                    }
                }
            }

            if (isSyncMultiview) {
                Box(
                    modifier = Modifier
                        .height(20.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable(onClick = onToggleForce3x3Grid)
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (force3x3Grid || syncAngles.size > 4) "3x3 Grid" else "2x2 Grid",
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.CoralRed
                    )
                }
            } else {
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
            }

            Spacer(Modifier.weight(1f))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (state.timelineStackBreadcrumbs.isNotEmpty() && state.cutViewerMode == "Timeline" && !isSyncMultiview) {
                    val parentTlId = state.timelineStackBreadcrumbs.lastOrNull()
                    val parentName = parentTlId?.let { pid -> project.timelines.firstOrNull { it.id == pid }?.name } ?: "Parent Timeline"
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.CoralRedDim)
                            .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                            .clickable {
                                ResolveEditorialActions.closeNestedTimelineToBreadcrumb(state, controller, parentTlId)
                            }
                            .padding(horizontal = 6.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = "← $parentName",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary,
                            maxLines = 1
                        )
                    }
                }

                Box {
                    val headerLabel = when {
                        isSyncMultiview -> if (liveOverwrite) "Sync Bin (Live Overwrite V2)" else "Sync Bin Multiview"
                        state.cutViewerMode == "Source Clip" -> activeSourceClip?.name ?: "No Clip"
                        state.cutViewerMode == "Source Tape" -> {
                            val binName = project.bins.firstOrNull { it.id == state.selectedBinId }?.name ?: "Master"
                            "$binName > ${currentTapeClip?.name ?: "Empty Tape"}"
                        }
                        else -> "${timeline?.name ?: "Timeline 1"} ▾"
                    }
                    Text(
                        text = headerLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = state.cutViewerMode == "Timeline" && !isSyncMultiview) {
                            showTimelineDropdown = true
                        }
                    )
                    DropdownMenu(
                        expanded = showTimelineDropdown,
                        onDismissRequest = { showTimelineDropdown = false },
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
                                    showTimelineDropdown = false
                                    controller.mutateProject(null) { it.copy(activeTimelineId = tl.id) }
                                }
                            )
                        }
                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                        DropdownMenuItem(
                            text = { Text("+ Create New Timeline...", fontSize = 11.sp, color = ResolveColors.TextSecondary) },
                            onClick = {
                                showTimelineDropdown = false
                                controller.updateUi { it.copy(showNewTimelineDialog = true) }
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            val durFrames = when (state.cutViewerMode) {
                "Source Clip" -> {
                    val inF = activeSourceClip?.markInFrame
                    val outF = activeSourceClip?.markOutFrame
                    if (inF != null || outF != null) {
                        ((outF ?: (activeSourceClip?.durationFrames ?: 0L)) - (inF ?: 0L)).coerceAtLeast(0L)
                    } else {
                        activeSourceClip?.durationFrames ?: 0L
                    }
                }
                "Source Tape" -> {
                    val tcClip = currentTapeClip
                    val inF = tcClip?.markInFrame
                    val outF = tcClip?.markOutFrame
                    if (tcClip != null && (inF != null || outF != null)) {
                        ((outF ?: tcClip.durationFrames) - (inF ?: 0L)).coerceAtLeast(0L)
                    } else {
                        tapeTotalFrames
                    }
                }
                else -> {
                    val inF = timeline?.markInFrame
                    val outF = timeline?.markOutFrame
                    if (inF != null || outF != null) {
                        ((outF ?: (timeline?.durationFrames ?: 0L)) - (inF ?: 0L)).coerceAtLeast(0L)
                    } else {
                        timeline?.durationFrames ?: 0L
                    }
                }
            }
            Text(
                text = TimecodeUtils.framesToTimecode(durFrames, fps, "00:00:00:00"),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextSecondary
            )

            ResolvePlainTooltip("Safe Area Guides") {
                Icon(
                    imageVector = Icons.Default.CropFree,
                    contentDescription = "Safe Guides",
                    tint = if (state.safeAreaEnabled) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable {
                            controller.updateUi { it.copy(safeAreaEnabled = !it.safeAreaEnabled) }
                        }
                )
            }

            ResolvePlainTooltip("Bypass Color & VFX Grades (Shift+D)") {
                Icon(
                    imageVector = Icons.Default.Palette,
                    contentDescription = "Bypass Color",
                    tint = if (state.bypassColorAndFusion) ResolveColors.CoralRed else ResolveColors.MeterSafeGreen,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable {
                            controller.updateUi { it.copy(bypassColorAndFusion = !it.bypassColorAndFusion) }
                        }
                )
            }
        }

        // Main Viewport + Right-Edge Slim Stereo Audio Meter (`-50..0 dBFS`)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                if (isSyncMultiview) {
                    // True 2x2 / 3x3 Multicam Angle Viewer Grid (Angles 1..9) with Live Overwrite onto V2! — アングル1..9を同時プレビューしV2へライブ上書きする2x2/3x3マルチビューグリッド
                    val gridDim = if (force3x3Grid || syncAngles.size > 4) 3 else 2
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(ResolveColors.ViewerSurround)
                            .padding(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (r in 0 until gridDim) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (c in 0 until gridDim) {
                                    val idx = r * gridDim + c
                                    val entry = syncAngles.getOrNull(idx)
                                    if (entry != null) {
                                        val camClip = entry.item
                                        val camDurCap = camClip.durationFrames.coerceAtLeast(1L)
                                        val camFrame = entry.currentCamFrame
                                        val isInSyncRange = camFrame in 0L until camDurCap
                                        val clampedCamFrame = camFrame.coerceIn(0L, (camDurCap - 1L).coerceAtLeast(0L))
                                        val isCurrent = idx == activeSyncAngleIndex
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .border(
                                                    width = if (isCurrent) 2.dp else 0.5.dp,
                                                    color = when {
                                                        isCurrent && isInSyncRange -> ResolveColors.CoralRed
                                                        isCurrent -> ResolveColors.CoralRedDim
                                                        else -> ResolveColors.SubtleBorder
                                                    }
                                                )
                                                .clickable { onCutSyncAngle(entry) }
                                        ) {
                                            ResolveFrameViewport(
                                                project = project,
                                                isSourceViewer = true,
                                                sourceMediaItem = camClip,
                                                frameIndex = clampedCamFrame,
                                                isPlaying = state.isPlaying && isInSyncRange,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            if (!isInSyncRange) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(Color(0x9A0A0B0E)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .background(Color(0xCC16181E), RoundedCornerShape(4.dp))
                                                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                                            .padding(horizontal = 7.dp, vertical = 2.5.dp)
                                                    ) {
                                                        Text(
                                                            text = "Out of Sync Range",
                                                            fontSize = 8.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = ResolveColors.TextMuted
                                                        )
                                                    }
                                                }
                                            }
                                            // Top-left camera number badge `1`, `2`, `3`
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .padding(5.dp)
                                                    .defaultMinSize(minWidth = 18.dp)
                                                    .background(
                                                        if (isCurrent && isInSyncRange) ResolveColors.CoralRed else Color(0xCC0E1014),
                                                        RoundedCornerShape(3.dp)
                                                    )
                                                    .border(
                                                        width = 0.5.dp,
                                                        color = if (isCurrent && isInSyncRange) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                                        shape = RoundedCornerShape(3.dp)
                                                    )
                                                    .padding(horizontal = 5.dp, vertical = 1.5.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "${idx + 1}",
                                                    fontSize = 9.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isInSyncRange) Color.White else ResolveColors.TextMuted
                                                )
                                            }
                                            // Bottom-center `Camera 1` pill
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomCenter)
                                                    .padding(bottom = 5.dp)
                                                    .background(Color(0xCC14161B), RoundedCornerShape(4.dp))
                                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = "Camera ${idx + 1}",
                                                    fontSize = 8.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (isInSyncRange) Color.White else ResolveColors.TextMuted,
                                                    maxLines = 1
                                                )
                                            }
                                            if (liveOverwrite && isCurrent && isInSyncRange) {
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomEnd)
                                                        .padding(4.dp)
                                                        .background(ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                                ) {
                                                    Text("LIVE V2", fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                }
                                            }
                                        }
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .background(Color(0xFF101012))
                                                .border(0.5.dp, ResolveColors.SubtleBorder),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "Angle ${idx + 1}",
                                                fontSize = 9.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = ResolveColors.TextDisabled
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val isSrcMode = state.cutViewerMode == "Source Clip" || state.cutViewerMode == "Source Tape"
                    val srcItem = if (state.cutViewerMode == "Source Tape") currentTapeClip else activeSourceClip
                    val fIdx = when (state.cutViewerMode) {
                        "Source Clip" -> state.sourceViewerFrame
                        "Source Tape" -> currentTapeLocalFrame
                        else -> playheadFrame
                    }
                    val selClipId = targetToolClip?.id ?: state.selectedTimelineClipIds.firstOrNull()

                    ResolveFrameViewport(
                        project = project,
                        isSourceViewer = isSrcMode,
                        sourceMediaItem = srcItem,
                        timeline = timeline,
                        frameIndex = fIdx,
                        bypassColorAndFusion = state.bypassColorAndFusion,
                        showTransformOverlay = !isSrcMode && showViewerTools && activeViewerTool == "Transform",
                        showCropOverlay = !isSrcMode && showViewerTools && activeViewerTool == "Crop",
                        showDynamicZoomOverlay = !isSrcMode && showViewerTools && activeViewerTool == "Dynamic Zoom",
                        showSafeAreaGuides = state.safeAreaEnabled,
                        selectedClipId = selClipId,
                        customLuts = controller.customLuts,
                        isPlaying = state.isPlaying,
                        viewerZoomPreset = state.viewerZoomPreset,
                        viewerZoomResetSignal = state.viewerZoomResetSignal,
                        showActionSafe = state.showActionSafe,
                        showTitleSafe = state.showTitleSafe,
                        showCenterCrosshair = state.showCenterCrosshair,
                        safeAreaAspectOverlay = state.safeAreaAspectOverlay,
                        onUpdateClipProperties = { clipId, transform ->
                            val tlId = timeline?.id ?: return@ResolveFrameViewport
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                proj.copy(
                                    timelines = proj.timelines.map { tl ->
                                        if (tl.id != tlId) tl else tl.copy(
                                            clips = tl.clips.map { c ->
                                                if (c.id != clipId) c else {
                                                    val oldP = c.properties
                                                    val newP = transform(oldP)
                                                    val localF = (tl.playheadFrame - c.recordStartFrame).coerceIn(0L, c.durationFrames)
                                                    var nextKf = c.keyframes
                                                    fun syncKf(key: String, oldVal: Float, newVal: Float) {
                                                        val existing = nextKf[key]
                                                        if (!existing.isNullOrEmpty() && abs(newVal - oldVal) > 1e-4f) {
                                                            val replaced = existing.filterNot { it.frameOffset == localF } +
                                                                KeyframePoint(frameOffset = localF, value = newVal)
                                                            nextKf = nextKf + (key to replaced.sortedBy { it.frameOffset })
                                                        }
                                                    }
                                                    syncKf("positionX", oldP.positionX, newP.positionX)
                                                    syncKf("positionY", oldP.positionY, newP.positionY)
                                                    syncKf("zoomX", oldP.zoomX, newP.zoomX)
                                                    syncKf("zoomY", oldP.zoomY, newP.zoomY)
                                                    syncKf("rotationAngle", oldP.rotationAngle, newP.rotationAngle)
                                                    syncKf("anchorX", oldP.anchorX, newP.anchorX)
                                                    syncKf("anchorY", oldP.anchorY, newP.anchorY)
                                                    syncKf("cropLeft", oldP.cropLeft, newP.cropLeft)
                                                    syncKf("cropRight", oldP.cropRight, newP.cropRight)
                                                    syncKf("cropTop", oldP.cropTop, newP.cropTop)
                                                    syncKf("cropBottom", oldP.cropBottom, newP.cropBottom)
                                                    c.copy(properties = newP, keyframes = nextKf)
                                                }
                                            }
                                        )
                                    }
                                )
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (state.cutViewerMode == "Source Tape") {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .background(Color(0xCC17181A), RoundedCornerShape(4.dp))
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("SOURCE TAPE:", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = ResolveColors.CoralRed)
                            project.bins.filter { !it.isPowerBin }.forEach { bin ->
                                Text(
                                    text = bin.name,
                                    fontSize = 9.sp,
                                    color = if (bin.id == state.selectedBinId) Color.White else ResolveColors.TextMuted,
                                    modifier = Modifier.clickable {
                                        controller.updateUi { it.copy(selectedBinId = bin.id) }
                                    }
                                )
                            }
                            Text("• ${tapeClips.size} clips", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                        }
                    }

                    // All 9 Cut Viewer Tools + Live Quick Parameter HUD
                    if (showViewerTools && !isSrcMode) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (targetToolClip != null || targetAudioClip != null) {
                                val primaryClip = targetToolClip ?: targetAudioClip!!
                                CutViewerActiveToolQuickHud(
                                    activeTool = activeViewerTool,
                                    clip = primaryClip,
                                    audioClip = targetAudioClip,
                                    playheadFrame = playheadFrame,
                                    onMutateClip = ::mutateTargetClip,
                                    onMutateAudioProps = ::mutateTargetAudioProps,
                                    onRetimeSpeed = { newSpeed, rev ->
                                        val tlId = timeline?.id ?: return@CutViewerActiveToolQuickHud
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Retime ${newSpeed.roundToInt()}%") { proj ->
                                            proj.copy(
                                                timelines = proj.timelines.map { tl ->
                                                    if (tl.id != tlId) tl else TimelineEditEngine.retimeClip(
                                                        timeline = tl,
                                                        clipId = primaryClip.id,
                                                        newSpeedPercent = newSpeed,
                                                        reverseSpeed = rev,
                                                        rippleTimeline = state.cutRippleOn,
                                                        retimeLinked = true
                                                    )
                                                }
                                            )
                                        }
                                    },
                                    onFreezeFrame = {
                                        val tlId = timeline?.id ?: return@CutViewerActiveToolQuickHud
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Freeze Frame") { proj ->
                                            proj.copy(
                                                timelines = proj.timelines.map { tl ->
                                                    if (tl.id != tlId) tl else TimelineEditEngine.insertFreezeFrameSegment(
                                                        timeline = tl,
                                                        clipId = primaryClip.id,
                                                        timelineFrame = playheadFrame
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .background(Color(0xEE18191D), RoundedCornerShape(16.dp))
                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(16.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CUT_VIEWER_TOOLS.forEach { tool ->
                                    val active = activeViewerTool == tool
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (active) ResolveColors.CoralRedDim else Color.Transparent)
                                            .clickable { onSelectViewerTool(tool) }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = tool,
                                            fontSize = 9.5.sp,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                            color = if (active) ResolveColors.CoralRed else ResolveColors.TextSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Right-edge slim Stereo Peak Meter (-50..0 dBFS)
            val activeAudioClip = timeline?.clips?.firstOrNull {
                it.trackType == TrackType.AUDIO && it.enabled && playheadFrame in it.recordStartFrame until it.recordEndFrame
            }
            val meterL = when {
                state.isPlaying -> state.liveAudioLeftDb
                activeAudioClip != null -> (state.liveAudioLeftDb.takeIf { it > -58f } ?: (-18f + activeAudioClip.properties.audioVolumeDb)).coerceIn(-60f, 0f)
                else -> -60f
            }
            val meterR = when {
                state.isPlaying -> state.liveAudioRightDb
                activeAudioClip != null -> (state.liveAudioRightDb.takeIf { it > -58f } ?: (-19f + activeAudioClip.properties.audioVolumeDb)).coerceIn(-60f, 0f)
                else -> -60f
            }

            ResolveStereoPeakMeter(
                leftDb = meterL,
                rightDb = meterR,
                showScaleLabels = true,
                modifier = Modifier
                    .width(30.dp)
                    .fillMaxHeight()
            )
        }

        // Source Tape Virtual Scrubber (`pointerInput(Unit)` + `rememberUpdatedState`!)
        if (state.cutViewerMode == "Source Tape") {
            val currentTapeTotal by rememberUpdatedState(tapeTotalFrames)
            val currentSeekTape by rememberUpdatedState(onSeekSourceTape)

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            if (size.width > 0 && offset.x.isFinite()) {
                                val f = ((offset.x / size.width).coerceIn(0f, 1f) * (currentTapeTotal - 1L).coerceAtLeast(0L)).roundToLong()
                                currentSeekTape(f)
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            if (size.width > 0 && change.position.x.isFinite()) {
                                val f = ((change.position.x / size.width).coerceIn(0f, 1f) * (currentTapeTotal - 1L).coerceAtLeast(0L)).roundToLong()
                                currentSeekTape(f)
                            }
                        }
                    }
            ) {
                if (size.width <= 2f || size.height <= 2f) return@Canvas
                drawLine(ResolveColors.SubtleBorder, Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), 2f)
                val totF = tapeTotalFrames.coerceAtLeast(1L).toFloat()
                // Active segment subtle highlight + Cyan/Yellow Mark In .. Mark Out bar!
                if (activeTapeHit != null && currentTapeClip != null) {
                    val seg = activeTapeHit.segment
                    val segX0 = (seg.tapeStartFrame.toFloat() / totF).coerceIn(0f, 1f) * size.width
                    val segX1 = (seg.tapeEndFrame.toFloat() / totF).coerceIn(segX0, 1f) * size.width
                    drawRect(
                        color = Color(0x28FFFFFF),
                        topLeft = Offset(segX0, 1f),
                        size = Size((segX1 - segX0).coerceAtLeast(2f), (size.height - 2f).coerceAtLeast(2f))
                    )
                    if (currentTapeClip.markInFrame != null || currentTapeClip.markOutFrame != null) {
                        val inLocal = (currentTapeClip.markInFrame ?: 0L).coerceIn(0L, seg.clipDurationFrames)
                        val outLocal = (currentTapeClip.markOutFrame ?: seg.clipDurationFrames).coerceIn(inLocal, seg.clipDurationFrames)
                        val globalIn = seg.tapeStartFrame + inLocal
                        val globalOut = seg.tapeStartFrame + outLocal
                        val inX = (globalIn.toFloat() / totF).coerceIn(0f, 1f) * size.width
                        val outX = (globalOut.toFloat() / totF).coerceIn(inX / size.width.coerceAtLeast(1f), 1f) * size.width
                        drawRect(
                            color = Color(0xAA38BDF8),
                            topLeft = Offset(inX, 1.5f),
                            size = Size((outX - inX).coerceAtLeast(2f), (size.height - 3f).coerceAtLeast(2f))
                        )
                        if (currentTapeClip.markInFrame != null) {
                            drawLine(Color(0xFFFACC15), Offset(inX, 0f), Offset(inX, size.height), 2f)
                        }
                        if (currentTapeClip.markOutFrame != null) {
                            drawLine(Color(0xFFFACC15), Offset(outX, 0f), Offset(outX, size.height), 2f)
                        }
                    }
                }
                tapeBoundaryFractions.forEach { frac ->
                    if (frac.isFinite()) {
                        val bx = size.width * frac.coerceIn(0f, 1f)
                        drawLine(Color.White, Offset(bx, 1f), Offset(bx, size.height - 1f), 1.5f)
                    }
                }
                val phX = (sourceTapeFrame.toFloat() / totF).coerceIn(0f, 1f) * size.width
                drawCircle(ResolveColors.CoralRed, radius = 4f, center = Offset(phX, size.height * 0.5f))
            }
        }

        // Viewer Transport Bar: Tools | Mark In/Out | Fast Review | Jog `< • >` | Transport | Timecode
        val currentViewerMode by rememberUpdatedState(state.cutViewerMode)
        val currentSrcViewerFrame by rememberUpdatedState(state.sourceViewerFrame)
        val currentTapeFrame by rememberUpdatedState(sourceTapeFrame)
        val currentSeekTape by rememberUpdatedState(onSeekSourceTape)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ResolvePlainTooltip("9 On-Screen Viewer Tools") {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (showViewerTools) ResolveColors.CoralRedDim else Color.Transparent)
                        .clickable(onClick = onToggleViewerTools)
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Viewer Tools",
                        tint = if (showViewerTools) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Tools",
                        fontSize = 9.sp,
                        fontWeight = if (showViewerTools) FontWeight.Bold else FontWeight.Normal,
                        color = if (showViewerTools) ResolveColors.CoralRed else ResolveColors.TextMuted
                    )
                }
            }
            ResolvePlainTooltip("Mark In (I)") {
                Text(
                    text = "[I",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextSecondary,
                    modifier = Modifier.clickable { controller.markIn() }
                )
            }
            ResolvePlainTooltip("Mark Out (O)") {
                Text(
                    text = "O]",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextSecondary,
                    modifier = Modifier.clickable { controller.markOut() }
                )
            }

            // Fast Review toggle bound to `state.cutFastReviewActive`
            ResolvePlainTooltip("Fast Review (Adaptive Clip-Length Speed)") {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (fastReviewActive) ResolveColors.CoralRedDim else Color.Transparent)
                        .border(
                            width = 0.5.dp,
                            color = if (fastReviewActive) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                            shape = RoundedCornerShape(3.dp)
                        )
                        .clickable(onClick = onToggleFastReview)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Speed,
                        contentDescription = "Fast Review",
                        tint = if (fastReviewActive) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Fast Review",
                        fontSize = 8.5.sp,
                        fontWeight = if (fastReviewActive) FontWeight.Bold else FontWeight.Normal,
                        color = if (fastReviewActive) ResolveColors.CoralRed else ResolveColors.TextSecondary
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            // Interactive Jog Bar `< • >` (`pointerInput(Unit)` + `rememberUpdatedState`!)
            Box(
                modifier = Modifier
                    .height(20.dp)
                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(10.dp))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(10.dp))
                    .pointerInput(Unit) {
                        var accumPx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { accumPx = 0f },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                accumPx += dragAmount
                                val steps = (accumPx / 8f).toInt()
                                if (steps != 0) {
                                    accumPx -= steps * 8f
                                    when (currentViewerMode) {
                                        "Source Clip" -> controller.seekSourceFrame((currentSrcViewerFrame + steps).coerceAtLeast(0L))
                                        "Source Tape" -> currentSeekTape(currentTapeFrame + steps)
                                        else -> controller.stepFrames(steps.toLong())
                                    }
                                }
                            }
                        )
                    }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("<  •  >", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
            }

            Icon(
                imageVector = Icons.Default.SkipPrevious,
                contentDescription = "Previous Edit",
                tint = ResolveColors.TextSecondary,
                modifier = Modifier
                    .size(16.dp)
                    .clickable { controller.jumpPrevEditPoint() }
            )
            Icon(
                imageVector = Icons.Default.FastRewind,
                contentDescription = "Reverse Shuttle (J)",
                tint = if (state.shuttleSpeed < 0f) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                modifier = Modifier
                    .size(16.dp)
                    .clickable { controller.shuttleReverseJ() }
            )
            Icon(
                imageVector = Icons.Default.Stop,
                contentDescription = "Stop (K)",
                tint = ResolveColors.TextSecondary,
                modifier = Modifier
                    .size(16.dp)
                    .clickable { controller.shuttleStopK() }
            )
            Icon(
                imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = "Play / Pause (Space)",
                tint = if (state.isPlaying) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                modifier = Modifier
                    .size(17.dp)
                    .clickable { controller.togglePlayPause() }
            )
            Icon(
                imageVector = Icons.Default.SkipNext,
                contentDescription = "Next Edit",
                tint = ResolveColors.TextSecondary,
                modifier = Modifier
                    .size(16.dp)
                    .clickable { controller.jumpNextEditPoint() }
            )
            Icon(
                imageVector = Icons.Default.Loop,
                contentDescription = "Loop Playback",
                tint = if (state.loopPlayback) ResolveColors.CoralRed else ResolveColors.TextMuted,
                modifier = Modifier
                    .size(15.dp)
                    .clickable { controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) } }
            )

            Spacer(Modifier.weight(1f))

            val activeMarkIn = when (state.cutViewerMode) {
                "Source Clip" -> activeSourceClip?.markInFrame
                "Source Tape" -> currentTapeClip?.markInFrame
                else -> timeline?.markInFrame
            }
            val activeMarkOut = when (state.cutViewerMode) {
                "Source Clip" -> activeSourceClip?.markOutFrame
                "Source Tape" -> currentTapeClip?.markOutFrame
                else -> timeline?.markOutFrame
            }
            if (activeMarkIn != null || activeMarkOut != null) {
                val markParts = buildList {
                    activeMarkIn?.let { add("IN $it") }
                    activeMarkOut?.let { add("OUT ${(it - 1L).coerceAtLeast(0L)}") }
                }
                Text(
                    text = markParts.joinToString(" "),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.CoralRed
                )
            }

            val dispFrame = when (state.cutViewerMode) {
                "Source Clip" -> state.sourceViewerFrame
                "Source Tape" -> sourceTapeFrame
                else -> playheadFrame
            }
            val startTc = if (state.cutViewerMode == "Timeline") (timeline?.startTimecode ?: "01:00:00:00") else "00:00:00:00"
            val formattedTc = when (tcDisplayMode) {
                "FCG", "FCR" -> "%06d".format(dispFrame)
                else -> TimecodeUtils.framesToTimecode(dispFrame, fps, startTc)
            }
            Text(
                text = "$tcDisplayMode $formattedTc ▾",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary,
                modifier = Modifier.clickable(onClick = onCycleTcMode)
            )
        }
    }
}

/**
 * Live Quick Controls HUD for all 9 Cut Page Viewer Tools (`Transform`, `Crop`, `Dynamic Zoom`,
 * `Composite`, `Audio`, `Speed`, `Stabilize`, `Studio FX`, `Color`).
 *
 * 【日本語】カットページの全9種ビューアツールに対応するライブ数値スライダー＆プリセット操作HUD。
 */
@Composable
internal fun CutViewerActiveToolQuickHud(
    activeTool: String,
    clip: TimelineClip,
    audioClip: TimelineClip?,
    playheadFrame: Long,
    onMutateClip: (String?, (TimelineClip) -> TimelineClip) -> Unit,
    onMutateAudioProps: (String?, (TimelineClipProperties) -> TimelineClipProperties) -> Unit,
    onRetimeSpeed: (Float, Boolean?) -> Unit,
    onFreezeFrame: () -> Unit
) {
    val props = clip.properties
    val audioProps = (audioClip ?: clip).properties
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .background(Color(0xE816171B), RoundedCornerShape(8.dp))
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = activeTool.uppercase(Locale.US),
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            color = ResolveColors.CoralRed
        )
        when (activeTool) {
            "Transform" -> {
                CutMiniSlider("Zoom", props.zoomX, 0.2f..4f, "%.2fx") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(zoomX = v, zoomY = if (c.properties.zoomGang) v else c.properties.zoomY)) }
                }
                CutMiniSlider("Pos X", props.positionX, -960f..960f, "%.0f") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(positionX = v)) }
                }
                CutMiniSlider("Pos Y", props.positionY, -540f..540f, "%.0f") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(positionY = v)) }
                }
                CutMiniSlider("Rot", props.rotationAngle, -180f..180f, "%.1f°") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(rotationAngle = v)) }
                }
                CutHudPill("Reset") {
                    onMutateClip("Reset Transform") { c ->
                        c.copy(properties = c.properties.copy(zoomX = 1f, zoomY = 1f, positionX = 0f, positionY = 0f, rotationAngle = 0f, pitch = 0f, yaw = 0f))
                    }
                }
            }
            "Crop" -> {
                CutMiniSlider("Left", props.cropLeft, 0f..500f, "%.0f") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(croppingEnabled = true, cropLeft = v)) }
                }
                CutMiniSlider("Right", props.cropRight, 0f..500f, "%.0f") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(croppingEnabled = true, cropRight = v)) }
                }
                CutMiniSlider("Top", props.cropTop, 0f..350f, "%.0f") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(croppingEnabled = true, cropTop = v)) }
                }
                CutMiniSlider("Bottom", props.cropBottom, 0f..350f, "%.0f") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(croppingEnabled = true, cropBottom = v)) }
                }
                CutMiniSlider("Soft", props.cropSoftness, -100f..100f, "%.0f") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(croppingEnabled = true, cropSoftness = v)) }
                }
                CutHudPill("Reset") {
                    onMutateClip("Reset Crop") { c ->
                        c.copy(properties = c.properties.copy(croppingEnabled = false, cropLeft = 0f, cropRight = 0f, cropTop = 0f, cropBottom = 0f, cropSoftness = 0f))
                    }
                }
            }
            "Dynamic Zoom" -> {
                CutHudPill(if (props.dynamicZoomEnabled) "ON" else "OFF", active = props.dynamicZoomEnabled) {
                    onMutateClip("Toggle Dynamic Zoom") { c -> c.copy(properties = c.properties.copy(dynamicZoomEnabled = !c.properties.dynamicZoomEnabled)) }
                }
                DynamicZoomEase.entries.forEach { ease ->
                    CutHudPill(ease.name.replace("_", " "), active = props.dynamicZoomEase == ease) {
                        onMutateClip("Dynamic Zoom Ease") { c -> c.copy(properties = c.properties.copy(dynamicZoomEnabled = true, dynamicZoomEase = ease)) }
                    }
                }
                CutHudPill("Swap") {
                    onMutateClip("Swap Dynamic Zoom") { c ->
                        val p = c.properties
                        c.copy(
                            properties = p.copy(
                                dynamicZoomEnabled = true,
                                dynamicZoomStartLeft = p.dynamicZoomEndLeft,
                                dynamicZoomStartTop = p.dynamicZoomEndTop,
                                dynamicZoomStartRight = p.dynamicZoomEndRight,
                                dynamicZoomStartBottom = p.dynamicZoomEndBottom,
                                dynamicZoomEndLeft = p.dynamicZoomStartLeft,
                                dynamicZoomEndTop = p.dynamicZoomStartTop,
                                dynamicZoomEndRight = p.dynamicZoomStartRight,
                                dynamicZoomEndBottom = p.dynamicZoomStartBottom
                            )
                        )
                    }
                }
            }
            "Composite" -> {
                listOf(
                    CompositeMode.NORMAL,
                    CompositeMode.ADD,
                    CompositeMode.SCREEN,
                    CompositeMode.MULTIPLY,
                    CompositeMode.OVERLAY,
                    CompositeMode.DIFFERENCE
                ).forEach { mode ->
                    CutHudPill(mode.name.lowercase(Locale.US).replaceFirstChar { it.uppercase() }, active = props.compositeMode == mode) {
                        onMutateClip("Composite ${mode.name}") { c -> c.copy(properties = c.properties.copy(compositeMode = mode)) }
                    }
                }
                CutMiniSlider("Opacity", props.opacity, 0f..100f, "%.0f%%") { v ->
                    onMutateClip(null) { c -> c.copy(properties = c.properties.copy(opacity = v)) }
                }
            }
            "Audio" -> {
                CutMiniSlider("Vol", audioProps.audioVolumeDb, -48f..18f, "%+.1fdB") { v ->
                    onMutateAudioProps(null) { p -> p.copy(audioVolumeDb = v) }
                }
                CutMiniSlider("Pan", audioProps.audioPan, -100f..100f, "%.0f") { v ->
                    onMutateAudioProps(null) { p -> p.copy(audioPan = v) }
                }
                CutHudPill("Voice Iso", active = audioProps.voiceIsolationEnabled) {
                    val next = !audioProps.voiceIsolationEnabled
                    onMutateAudioProps("Toggle Voice Isolation") { p ->
                        p.copy(voiceIsolationEnabled = next)
                    }
                }
                CutHudPill("Leveler", active = audioProps.dialogueLevelerEnabled) {
                    val next = !audioProps.dialogueLevelerEnabled
                    onMutateAudioProps("Toggle Dialogue Leveler") { p ->
                        p.copy(dialogueLevelerEnabled = next)
                    }
                }
            }
            "Speed" -> {
                CutMiniSlider("Speed", props.speedPercent, 10f..400f, "%.0f%%") { sp ->
                    onRetimeSpeed(sp, null)
                }
                listOf(50f, 100f, 150f, 200f, 400f).forEach { sp ->
                    CutHudPill("${sp.toInt()}%", active = abs(props.speedPercent - sp) < 1f) {
                        onRetimeSpeed(sp, null)
                    }
                }
                CutHudPill("Reverse", active = props.reverseSpeed) {
                    onRetimeSpeed(props.speedPercent, !props.reverseSpeed)
                }
                CutHudPill("Freeze Frame") {
                    onFreezeFrame()
                }
            }
            "Stabilize" -> {
                CutHudPill(if (props.stabilizationEnabled) "Stabilized" else "Enable", active = props.stabilizationEnabled) {
                    onMutateClip("Toggle Stabilization") { c ->
                        c.copy(properties = c.properties.copy(stabilizationEnabled = !c.properties.stabilizationEnabled))
                    }
                }
                listOf("Perspective", "Similarity", "Translation").forEach { mode ->
                    CutHudPill(mode, active = props.stabilizationMode == mode) {
                        onMutateClip("Stabilize: $mode") { c ->
                            c.copy(properties = c.properties.copy(stabilizationEnabled = true, stabilizationMode = mode))
                        }
                    }
                }
                CutHudPill("Stabilize Now") {
                    onMutateClip("Stabilized Clip (${props.stabilizationMode})") { c ->
                        c.copy(properties = c.properties.copy(stabilizationEnabled = true))
                    }
                }
            }
            "Studio FX" -> {
                val quickFx = listOf("Gaussian Blur", "Glow", "Vignette", "Film Grain", "Camera Shake", "Sharpen")
                quickFx.forEach { fxName ->
                    val hasFx = clip.effects.any { it.displayName == fxName && it.enabled }
                    CutHudPill(fxName, active = hasFx) {
                        onMutateClip("Toggled Studio FX $fxName") { c ->
                            if (c.effects.any { it.displayName == fxName }) {
                                c.copy(effects = c.effects.filterNot { it.displayName == fxName })
                            } else {
                                c.copy(
                                    effects = c.effects + AppliedEffectInstance(
                                        id = "fx_${UUID.randomUUID().toString().take(8)}",
                                        effectId = fxName.lowercase(Locale.US).replace(" ", "_"),
                                        displayName = fxName,
                                        category = "Studio FX",
                                        enabled = true,
                                        parameters = mapOf("Amount" to 0.55f)
                                    )
                                )
                            }
                        }
                    }
                }
                if (clip.effects.isNotEmpty()) {
                    val amt = clip.effects.last().parameters["Amount"] ?: 0.5f
                    CutMiniSlider("Amt", amt, 0f..1f, "%.2f") { v ->
                        onMutateClip(null) { c ->
                            val lastId = c.effects.lastOrNull()?.id ?: return@onMutateClip c
                            c.copy(
                                effects = c.effects.map { fx ->
                                    if (fx.id == lastId) fx.copy(parameters = fx.parameters + ("Amount" to v)) else fx
                                }
                            )
                        }
                    }
                }
            }
            "Color" -> {
                val node1 = clip.colorNodeGraph.nodes.firstOrNull() ?: ColorNode(id = "node_1")
                CutHudPill("Auto Grade", active = abs(node1.contrast - 1.12f) < 0.02f) {
                    onMutateClip("Auto Color Balance") { c ->
                        val updatedNodes = c.colorNodeGraph.nodes.mapIndexed { idx, n ->
                            if (idx == 0) n.copy(contrast = 1.12f, saturation = 56f, colorBoost = 12f, temp = 60f, liftY = -0.015f, gainY = 1.04f) else n
                        }
                        c.copy(colorNodeGraph = c.colorNodeGraph.copy(nodes = updatedNodes))
                    }
                }
                CutMiniSlider("Temp", node1.temp, -1000f..1000f, "%+.0f") { v ->
                    onMutateClip(null) { c ->
                        c.copy(colorNodeGraph = c.colorNodeGraph.copy(nodes = c.colorNodeGraph.nodes.mapIndexed { i, n -> if (i == 0) n.copy(temp = v) else n }))
                    }
                }
                CutMiniSlider("Tint", node1.tint, -100f..100f, "%+.0f") { v ->
                    onMutateClip(null) { c ->
                        c.copy(colorNodeGraph = c.colorNodeGraph.copy(nodes = c.colorNodeGraph.nodes.mapIndexed { i, n -> if (i == 0) n.copy(tint = v) else n }))
                    }
                }
                CutMiniSlider("Cont", node1.contrast, 0.5f..1.8f, "%.2f") { v ->
                    onMutateClip(null) { c ->
                        c.copy(colorNodeGraph = c.colorNodeGraph.copy(nodes = c.colorNodeGraph.nodes.mapIndexed { i, n -> if (i == 0) n.copy(contrast = v) else n }))
                    }
                }
                CutMiniSlider("Sat", node1.saturation, 0f..100f, "%.0f") { v ->
                    onMutateClip(null) { c ->
                        c.copy(colorNodeGraph = c.colorNodeGraph.copy(nodes = c.colorNodeGraph.nodes.mapIndexed { i, n -> if (i == 0) n.copy(saturation = v) else n }))
                    }
                }
                CutHudPill("Reset") {
                    onMutateClip("Reset Clip Color") { c ->
                        c.copy(colorNodeGraph = ColorNodeGraph.defaultSingleNode())
                    }
                }
            }
        }
    }
}

/**
 * Compact horizontal parameter slider with double-click reset inside [CutViewerActiveToolQuickHud].
 *
 * 【日本語】クイックツールHUD内で使用されるダブルクリック初期値リセット対応のミニスライダー。
 */
@Composable
internal fun CutMiniSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: String,
    onChange: (Float) -> Unit
) {
    val currentRange by rememberUpdatedState(range)
    val currentOnChange by rememberUpdatedState(onChange)
    val frac = ((value - range.start) / (range.endInclusive - range.start).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, fontSize = 8.5.sp, color = ResolveColors.TextMuted)
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ResolveColors.InputFieldBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        if (size.width > 0 && pos.x.isFinite()) {
                            val r = currentRange
                            val f = (pos.x / size.width).coerceIn(0f, 1f)
                            currentOnChange(r.start + f * (r.endInclusive - r.start))
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        if (size.width > 0 && change.position.x.isFinite()) {
                            val r = currentRange
                            val f = (change.position.x / size.width).coerceIn(0f, 1f)
                            currentOnChange(r.start + f * (r.endInclusive - r.start))
                        }
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(frac)
                    .background(ResolveColors.CoralRed.copy(alpha = 0.65f))
            )
        }
        Text(
            text = format.format(Locale.US, value),
            fontSize = 8.5.sp,
            fontFamily = FontFamily.Monospace,
            color = ResolveColors.TextPrimary
        )
    }
}

/**
 * Selectable mode/preset pill button inside [CutViewerActiveToolQuickHud].
 *
 * 【日本語】クイックツールHUD内のモード／プリセット選択ピルボタン。
 */
@Composable
internal fun CutHudPill(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (active) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
            .border(0.5.dp, if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            fontSize = 8.5.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) Color.White else ResolveColors.TextSecondary
        )
    }
}
