/**
 * BookCut Studio — Deliver Graded Program Viewer, Clip Strip & In/Out Range Timeline (`ui.deliver`).
 *
 * Renders the center column of the Deliver Page: `DeliverGradedViewerPane` (color-graded program preview,
 * inclusive `IN` / `OUT` / `DURATION` timecode header with `< 10s` `00:00:00:00`-anchored duration
 * accuracy, scrub transport), `DeliverClipsStrip` thumbnail strip with clip context menu, and
 * `DeliverRangeTimelinePane` (`Entire Timeline` vs `In/Out Range` draggable ruler handles, marker flags,
 * multi-track V/A/Subtitle lane overview, and synchronized playhead).
 *
 * 日本語:
 * BookCut Studio の Deliver カラー適用済みプログラムビューア・クリップストリップ・範囲指定タイムライン（`ui.deliver`）。
 * グレード反映済みプレビューと正確な `IN`／`OUT`／`DURATION` タイムコード表示を備えたビューアペイン、
 * クリップサムネイル一覧、および書き出し範囲（タイムライン全体／In-Out 範囲）をドラッグ調整できる
 * マルチトラック俯瞰タイムラインを描画します。
 */
package io.github.bookcut.studio.ui.deliver

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Graded program preview viewer for the Deliver Page with inclusive `IN` / `OUT` / `DURATION` timecode HUD and transport.
 * 日本語: グレード反映済みプレビューと `IN`／`OUT`／`DURATION` タイムコード表示・再生操作を備えた Deliver ビューア。
 */
@Composable
internal fun DeliverGradedViewerPane(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    settings: DeliverRenderSettings,
    fps: Double,
    dataBurnInTimecode: Boolean,
    controller: ResolveController,
    onEnableSubtitleExport: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val playhead = timeline.playheadFrame
    val dropFrame = project.settings.dropFrameTimecode
    val totalTimelineFrames = remember(timeline.clips, timeline.durationFrames) {
        val clipEnd = timeline.clips.maxOfOrNull { it.recordEndFrame } ?: 0L
        if (clipEnd > 0L) clipEnd else timeline.durationFrames.coerceAtLeast(1L)
    }
    val inFrame = if (!settings.renderEntireTimeline && timeline.markInFrame != null) {
        timeline.markInFrame.coerceIn(0L, (totalTimelineFrames - 1L).coerceAtLeast(0L))
    } else {
        0L
    }
    val outFrame = when {
        settings.renderEntireTimeline || timeline.markOutFrame == null -> maxOf(totalTimelineFrames, inFrame + 1L)
        timeline.markOutFrame >= inFrame -> maxOf(timeline.markOutFrame, inFrame + 1L)
        else -> maxOf(totalTimelineFrames, inFrame + 1L)
    }
    val durFrames = (outFrame - inFrame).coerceAtLeast(1L)
    // Inclusive OUT timecode display (`IN 01:00:00:00  OUT 01:00:10:23  DURATION 00:00:11:00` for 264f)
    val inclusiveOutFrame = (outFrame - 1L).coerceAtLeast(inFrame)

    val activeViewerMarker = remember(timeline.markers, playhead) {
        timeline.markers.firstOrNull { m ->
            val mDur = m.durationFrames.coerceAtLeast(1L)
            playhead >= m.frameId && playhead < m.frameId + mDur
        }
    }

    val hasActiveTimelineSubtitles = remember(timeline.tracks, timeline.clips) {
        val enabledSubTracks = timeline.tracks
            .filter { it.type == TrackType.SUBTITLE && it.isEnabled }
            .map { it.index }
            .toSet()
        val hasExplicitSubTracks = timeline.tracks.any { it.type == TrackType.SUBTITLE }
        timeline.clips.any { clip ->
            clip.trackType == TrackType.SUBTITLE &&
                clip.enabled &&
                (if (hasExplicitSubTracks) clip.trackIndex in enabledSubTracks else true) &&
                (clip.properties.textContent.isNotBlank() || clip.name.isNotBlank())
        }
    }

    val safeOutW = settings.width.coerceAtLeast(1)
    val safeOutH = settings.height.coerceAtLeast(1)
    val outAspect = (safeOutW.toFloat() / safeOutH.toFloat()).let {
        if (it.isFinite() && it > 0f) it.coerceIn(0.05f, 20f) else (16f / 9f)
    }
    val burnInSubtitles = settings.renderSingleClip &&
        settings.exportSubtitle &&
        settings.subtitleMode.contains("Burn", ignoreCase = true)
    val previewFlatPass = settings.flatPassMode.equals("Always On", ignoreCase = true)
    val isCustomBurnIn = settings.dataBurnInMode.equals("Custom", ignoreCase = true)
    val previewBurnData = when {
        settings.dataBurnInMode.equals("None", ignoreCase = true) -> false
        isCustomBurnIn -> settings.dataBurnInTimecode || settings.dataBurnInClipName
        else -> dataBurnInTimecode ||
            settings.dataBurnInTimecode ||
            settings.dataBurnInClipName ||
            project.settings.dataBurnInTimecode ||
            project.settings.dataBurnInClipName ||
            project.settings.dataBurnInConfig.hasAnyEnabled
    }
    val viewerProxyMode = if (settings.useProxyMedia) {
        ProxyHandlingMode.PREFER_PROXIES
    } else {
        ProxyHandlingMode.PREFER_CAMERA_ORIGINALS
    }

    val (evalW, evalH) = remember(safeOutW, safeOutH, outAspect) {
        if (safeOutH > safeOutW) {
            val h = 640
            val rawW = h.toFloat() * outAspect
            val w = (((if (rawW.isFinite()) rawW.roundToInt() else 360).coerceIn(64, 640)) and 0xFFFE).coerceAtLeast(64)
            w to h
        } else {
            val w = 640
            val rawH = w.toFloat() / outAspect
            val h = (((if (rawH.isFinite()) rawH.roundToInt() else 360).coerceIn(64, 640)) and 0xFFFE).coerceAtLeast(64)
            w to h
        }
    }

    val reusableBitmaps = remember { arrayOfNulls<Bitmap>(2) }
    var activeBufIdx by remember { mutableIntStateOf(0) }
    var frameSeq by remember { mutableIntStateOf(0) }
    var asyncViewerBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    val fallbackBlackBitmap = remember {
        Bitmap.createBitmap(IntArray(16 * 9) { 0xFF000000.toInt() }, 16, 9, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    LaunchedEffect(
        project.mediaPool,
        project.colorGroups,
        project.sharedNodes,
        project.settings,
        timeline.tracks,
        timeline.clips,
        timeline.subtitleTrackStyle,
        timeline.timelineNodeGraph,
        timeline.outputSizing,
        timeline.outputBlankingRatio,
        timeline.startTimecode,
        settings.outputColorSpaceTag,
        settings.outputGammaTag,
        settings.useProxyMedia,
        settings.useOptimizedMedia,
        settings.useRenderCachedImages,
        settings.forceSizingHighestQuality,
        settings.forceDebayerHighestQuality,
        settings.dataBurnInMode,
        settings.dataBurnInTimecode,
        settings.dataBurnInClipName,
        dataBurnInTimecode,
        playhead,
        evalW,
        evalH,
        burnInSubtitles,
        previewFlatPass,
        previewBurnData,
        state.bypassColorAndFusion,
        state.customLutNames
    ) {
        val nextIdx = 1 - activeBufIdx
        val renderedBmp: ImageBitmap? = withContext(Dispatchers.Default) {
            val baseProj = if (project.deliverSettings != settings) {
                project.copy(deliverSettings = settings)
            } else {
                project
            }
            val viewerProject = when {
                isCustomBurnIn -> baseProj.copy(
                    settings = baseProj.settings.copy(
                        dataBurnInTimecode = settings.dataBurnInTimecode,
                        dataBurnInClipName = settings.dataBurnInClipName,
                        dataBurnInConfig = DataBurnInConfig()
                    )
                )
                previewBurnData -> baseProj.copy(
                    settings = baseProj.settings.copy(
                        dataBurnInTimecode = dataBurnInTimecode || settings.dataBurnInTimecode || baseProj.settings.dataBurnInTimecode,
                        dataBurnInClipName = settings.dataBurnInClipName || baseProj.settings.dataBurnInClipName
                    )
                )
                else -> baseProj
            }
            val outPx = TimelineFrameCompositor.renderTimelinePixels(
                context = context,
                project = viewerProject,
                timeline = timeline,
                frameIndex = playhead,
                width = evalW,
                height = evalH,
                bypassColorAndFusion = state.bypassColorAndFusion || previewFlatPass,
                customLuts = controller.customLuts,
                precision = DecodePrecision.FAST_SCRUB,
                burnInSubtitles = burnInSubtitles,
                burnInData = previewBurnData,
                proxyHandlingMode = viewerProxyMode,
                useOptimizedMedia = settings.useOptimizedMedia,
                forDeliverExport = true
            )
            val existing = reusableBitmaps[nextIdx]
            val targetBmp: Bitmap? = if (
                existing != null &&
                !existing.isRecycled &&
                existing.isMutable &&
                existing.width == evalW &&
                existing.height == evalH
            ) {
                existing
            } else {
                runCatching { Bitmap.createBitmap(evalW, evalH, Bitmap.Config.ARGB_8888) }.getOrNull()?.also {
                    reusableBitmaps[nextIdx] = it
                }
            }
            if (targetBmp != null && targetBmp.width == evalW && targetBmp.height == evalH) {
                targetBmp.setPixels(outPx, 0, evalW, 0, 0, evalW, evalH)
                targetBmp.asImageBitmap()
            } else {
                Bitmap.createBitmap(outPx, evalW.coerceAtLeast(1), evalH.coerceAtLeast(1), Bitmap.Config.ARGB_8888)?.asImageBitmap()
            }
        }
        if (renderedBmp != null) {
            activeBufIdx = nextIdx
            asyncViewerBitmap = renderedBmp
            frameSeq++
        }
    }

    val viewerBitmap = asyncViewerBitmap ?: fallbackBlackBitmap

    Column(modifier = modifier.background(ResolveColors.ViewerSurround)) {
        // Viewer Header: IN / OUT (inclusive) / DURATION + Playhead TC
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${timeline.name} (${settings.width}×${settings.height})",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "IN ${TimecodeUtils.framesToTimecode(inFrame, fps, timeline.startTimecode, dropFrame)}",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted
                )
                Text(
                    text = "OUT ${TimecodeUtils.framesToTimecode(inclusiveOutFrame, fps, timeline.startTimecode, dropFrame)}",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted
                )
                Text(
                    text = "DURATION ${TimecodeUtils.framesToTimecode(durFrames, fps, "00:00:00:00", dropFrame)}",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextSecondary
                )
                Text(
                    text = TimecodeUtils.framesToTimecode(playhead, fps, timeline.startTimecode, dropFrame),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.CoralRed
                )
            }
        }

        // Graded Canvas Preview (exact WYSIWYG output frame)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(ResolveColors.ViewerSurround)
                .padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .aspectRatio(outAspect)
                    .fillMaxHeight()
                    .background(Color.Black)
                    .border(0.5.dp, ResolveColors.SubtleBorder),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = viewerBitmap,
                    contentDescription = "Deliver Output Preview",
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            if (frameSeq >= 0) {
                                drawContent()
                            }
                        }
                )

                // Viewer Marker HUD at top-left when playhead overlaps a timeline marker
                if (activeViewerMarker != null) {
                    val mColor = when (activeViewerMarker.color.lowercase(Locale.US)) {
                        "cyan" -> Color(0xFF18B5D8)
                        "green" -> Color(0xFF27AE60)
                        "yellow" -> Color(0xFFF1C40F)
                        "red" -> Color(0xFFE64B3D)
                        "pink" -> Color(0xFFFF5E9C)
                        "purple" -> Color(0xFF8E44AD)
                        else -> Color(0xFF3A82F6)
                    }
                    val markerTc = TimecodeUtils.framesToTimecode(
                        activeViewerMarker.frameId,
                        fps,
                        timeline.startTimecode,
                        dropFrame
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .widthIn(min = 148.dp, max = 260.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xD91A1B1F))
                            .border(0.8.dp, Color(0x55FFFFFF), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(mColor)
                            )
                            Text(
                                text = "Time: $markerTc",
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextSecondary
                            )
                        }
                        Text(
                            text = activeViewerMarker.name.ifBlank { "Marker" },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (activeViewerMarker.note.isNotBlank()) {
                            Text(
                                text = activeViewerMarker.note,
                                fontSize = 9.sp,
                                color = ResolveColors.TextSecondary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (hasActiveTimelineSubtitles && !settings.exportSubtitle) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp, start = 8.dp, end = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xE63B2504))
                            .border(1.dp, Color(0xFFF59E0B), RoundedCornerShape(12.dp))
                            .clickable {
                                if (onEnableSubtitleExport != null) {
                                    onEnableSubtitleExport.invoke()
                                } else {
                                    mutateDeliverSettings(controller, "Enabled Export Subtitle") {
                                        it.copy(exportSubtitle = true)
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = rStr(
                                "ST1 has subtitles — Export Subtitle is OFF (Click to Enable)",
                                "⚠ ST1に字幕がありますが「字幕を書き出し」がOFFです（クリックでON）"
                            ),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFFEF3C7),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Transport + Mark In / Mark Out Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            controller.markIn()
                            mutateDeliverSettings(controller) { it.copy(renderEntireTimeline = false) }
                        }
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text("Mark In [I]", fontSize = 9.sp, color = ResolveColors.TextPrimary)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            controller.markOut()
                            mutateDeliverSettings(controller) { it.copy(renderEntireTimeline = false) }
                        }
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text("Mark Out [O]", fontSize = 9.sp, color = ResolveColors.TextPrimary)
                }
                if (timeline.markInFrame != null || timeline.markOutFrame != null) {
                    Text(
                        text = "Clear [Opt+X]",
                        fontSize = 9.sp,
                        color = ResolveColors.TextMuted,
                        modifier = Modifier.clickable {
                            controller.clearMarkInOut()
                            mutateDeliverSettings(controller) { it.copy(renderEntireTimeline = true) }
                        }
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(onClick = { controller.jumpPrevEditPoint() }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Prev Edit", tint = ResolveColors.TextSecondary, modifier = Modifier.size(14.dp))
                }
                IconButton(onClick = { controller.stepFrames(-1L) }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Step Back", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { controller.shuttleStopK() }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop", tint = ResolveColors.TextSecondary, modifier = Modifier.size(14.dp))
                }
                IconButton(onClick = { controller.togglePlayPause() }, modifier = Modifier.size(26.dp)) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = if (state.isPlaying) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(onClick = { controller.stepFrames(1L) }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "Step Forward", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { controller.jumpNextEditPoint() }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next Edit", tint = ResolveColors.TextSecondary, modifier = Modifier.size(14.dp))
                }
            }

            Spacer(Modifier.width(36.dp))
        }
    }
}

/**
 * Builds right-click context menu entries (`Render This Clip`, `Mark Clip In/Out`, etc.) for a Deliver clip tile.
 * 日本語: Deliver クリップサムネイル用の右クリックメニュー項目（このクリップのみ書き出し等）を構築します。
 */
internal fun buildDeliverClipContextMenuItems(
    clip: TimelineClip,
    timeline: TimelineModel,
    controller: ResolveController
): List<ResolveContextMenuEntry> {
    val tlId = timeline.id
    return listOf(
        ResolveContextMenuEntry(
            label = "Render This Clip",
            onClick = {
                controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                controller.mutateProject(null, "Set Render Range to '${clip.name}'") { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id == tlId) {
                                tl.copy(
                                    markInFrame = clip.recordStartFrame,
                                    markOutFrame = clip.recordEndFrame,
                                    playheadFrame = clip.recordStartFrame
                                )
                            } else tl
                        },
                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                    )
                }
            }
        ),
        ResolveContextMenuEntry(
            label = "Mark Clip",
            shortcut = "X",
            onClick = {
                controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                controller.mutateProject(null, "Marked Clip '${clip.name}'") { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id == tlId) {
                                tl.copy(
                                    markInFrame = clip.recordStartFrame,
                                    markOutFrame = clip.recordEndFrame,
                                    playheadFrame = clip.recordStartFrame
                                )
                            } else tl
                        },
                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                    )
                }
            }
        ),
        ResolveContextMenuEntry(
            label = "Mark In",
            shortcut = "I",
            onClick = {
                controller.mutateProject(null, "Mark In at '${clip.name}'") { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id == tlId) {
                                val safeOut = tl.markOutFrame?.takeIf { it > clip.recordStartFrame }
                                tl.copy(
                                    markInFrame = clip.recordStartFrame,
                                    markOutFrame = safeOut,
                                    playheadFrame = clip.recordStartFrame
                                )
                            } else tl
                        },
                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                    )
                }
            }
        ),
        ResolveContextMenuEntry(
            label = "Mark Out",
            shortcut = "O",
            isDividerAfter = true,
            onClick = {
                controller.mutateProject(null, "Mark Out at '${clip.name}'") { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id == tlId) {
                                val safeIn = tl.markInFrame?.takeIf { it < clip.recordEndFrame } ?: 0L
                                tl.copy(
                                    markInFrame = safeIn,
                                    markOutFrame = clip.recordEndFrame
                                )
                            } else tl
                        },
                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                    )
                }
            }
        ),
        ResolveContextMenuEntry(
            label = "Reset In/Out",
            shortcut = "Alt+X",
            onClick = {
                controller.mutateProject(null, "Reset Deliver Range to Entire Timeline") { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { tl ->
                            if (tl.id == tlId) tl.copy(markInFrame = null, markOutFrame = null) else tl
                        },
                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = true)
                    )
                }
            }
        )
    )
}

/**
 * Horizontal timeline clip filmstrip on the Deliver Page supporting per-clip render range selection and context actions.
 * 日本語: 個別クリップ範囲選択およびコンテキストメニュー操作に対応した Deliver クリップサムネイルストリップ。
 */
@Composable
internal fun DeliverClipsStrip(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    fps: Double,
    controller: ResolveController
) {
    val videoClips = remember(timeline.clips) {
        timeline.clips.filter { it.trackType == TrackType.VIDEO }.sortedBy { it.recordStartFrame }
    }
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .height(82.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        itemsIndexed(videoClips, key = { idx, clip -> "${idx}_${clip.id}" }) { idx, clip ->
            var clipMenuOpen by remember { mutableStateOf(false) }
            var clipMenuOffset by remember { mutableStateOf(Offset.Zero) }
            val selected = clip.id in state.selectedTimelineClipIds
            val media = project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
            val thumbBmp = RealMediaDecoder.rememberMediaThumbnailBitmap(media, width = 96, height = 54)
            Box {
                Column(
                    modifier = Modifier
                        .width(104.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .border(1.5.dp, if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .desktopContextMenu { offsetPx ->
                            controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                            clipMenuOffset = offsetPx
                            clipMenuOpen = true
                        }
                        .clickable {
                            controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                            controller.seekTimelineFrame(clip.recordStartFrame)
                        }
                ) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        Image(bitmap = thumbBmp, contentDescription = clip.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(3.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta)))
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("%02d".format(idx + 1), fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextPrimary)
                        Text(
                            text = TimecodeUtils.framesToTimecode(clip.recordStartFrame, fps, timeline.startTimecode),
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextMuted
                        )
                    }
                }

                ResolveCursorContextMenu(
                    expanded = clipMenuOpen,
                    cursorOffsetPx = clipMenuOffset,
                    onDismissRequest = { clipMenuOpen = false },
                    items = buildDeliverClipContextMenuItems(clip, timeline, controller)
                )
            }
        }
    }
}

/**
 * Active pointer drag target on the Deliver range timeline ruler (`PLAYHEAD`, `MARK_IN`, `MARK_OUT`).
 * 日本語: Deliver 範囲タイムラインルーラー上のドラッグ操作対象（再生ヘッド／In 点／Out 点）。
 */
internal enum class DeliverRulerDragMode {
    SCRUB_PLAYHEAD,
    DRAG_MARK_IN,
    DRAG_MARK_OUT
}

/**
 * Deliver range timeline with `Entire Timeline` / `In/Out Range` mode switch, draggable In/Out handles, and track overview.
 * 日本語: タイムライン全体／In-Out 範囲切替とドラッグ可能な In/Out ハンドルを備えた書き出し範囲指定タイムライン。
 */
@Composable
internal fun DeliverRangeTimelinePane(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    settings: DeliverRenderSettings,
    fps: Double,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    var rangeDropdownOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val headerWidth = 110.dp
    val safeZoom = (zoom.takeIf { it.isFinite() } ?: 1.1f).coerceIn(0.5f, 2.5f)
    val contentMaxFrame = timeline.clips.maxOfOrNull { it.recordEndFrame } ?: 0L
    val totalFrames = maxOf(timeline.durationFrames, contentMaxFrame, 240L)
    val maxCanvasPx = 160_000f
    val densityScale = density.density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val maxLaneDp = (maxCanvasPx / densityScale).dp.coerceAtLeast(580.dp)
    val rawLaneDp = (totalFrames.toFloat() * 2.6f * safeZoom).let { if (it.isFinite()) it else 580f }.dp
    val laneWidthDp = rawLaneDp.coerceIn(580.dp, maxLaneDp)
    val hScroll = rememberScrollState()

    val inFrame = if (settings.renderEntireTimeline) 0L else (timeline.markInFrame ?: 0L).coerceIn(0L, totalFrames)
    val outFrame = if (settings.renderEntireTimeline) totalFrames else (timeline.markOutFrame ?: totalFrames).coerceIn(inFrame, totalFrames)

    // Updated-state references for zero-stale-closure `.pointerInput(Unit)` desktop mouse dragging!
    val latestTimeline by rememberUpdatedState(timeline)
    val latestSettings by rememberUpdatedState(settings)
    val latestTotalFrames by rememberUpdatedState(totalFrames)
    val latestController by rememberUpdatedState(controller)

    var activeDragMode by remember { mutableStateOf(DeliverRulerDragMode.SCRUB_PLAYHEAD) }
    var rulerContextMenuOpen by remember { mutableStateOf(false) }
    var rulerContextMenuOffset by remember { mutableStateOf(Offset.Zero) }
    var rulerContextFrame by remember { mutableStateOf<Long?>(null) }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        // Sub-Header: `Render: [Entire Timeline v]` + Clip Mode Badge + Zoom Slider
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Render:", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                Box {
                    Row(
                        modifier = Modifier
                            .height(22.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.InputFieldBg)
                            .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                            .clickable { rangeDropdownOpen = true }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (settings.renderEntireTimeline) "Entire Timeline" else "In/Out Range",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = ResolveColors.TextPrimary
                        )
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = ResolveColors.TextSecondary, modifier = Modifier.size(14.dp))
                    }
                    DropdownMenu(
                        expanded = rangeDropdownOpen,
                        onDismissRequest = { rangeDropdownOpen = false },
                        containerColor = ResolveColors.PanelHeaderBg
                    ) {
                        DropdownMenuItem(
                            text = { Text("Entire Timeline", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                mutateDeliverSettings(controller) { it.copy(renderEntireTimeline = true) }
                                rangeDropdownOpen = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("In/Out Range", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                controller.mutateProject(null) { proj ->
                                    val tl = proj.activeTimeline
                                    val nextTimelines = if (tl != null && tl.markInFrame == null && tl.markOutFrame == null) {
                                        proj.timelines.map {
                                            if (it.id == tl.id) it.copy(markInFrame = 0L, markOutFrame = totalFrames) else it
                                        }
                                    } else {
                                        proj.timelines
                                    }
                                    proj.copy(
                                        timelines = nextTimelines,
                                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                                    )
                                }
                                rangeDropdownOpen = false
                            }
                        )
                    }
                }

                Text(
                    text = if (settings.renderSingleClip) {
                        "Single Clip"
                    } else {
                        "Individual Clips (+${settings.frameHandles}f handles)"
                    },
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (settings.renderSingleClip) ResolveColors.TextMuted else ResolveColors.FairlightEqCyan
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Drag [ / ] handles for In/Out", fontSize = 8.sp, color = ResolveColors.TextMuted)
                Text("Zoom", fontSize = 9.sp, color = ResolveColors.TextMuted)
                Slider(
                    value = safeZoom,
                    onValueChange = { v ->
                        if (v.isFinite()) {
                            onZoomChange(v.coerceIn(0.5f, 2.5f))
                        }
                    },
                    valueRange = 0.5f..2.5f,
                    modifier = Modifier.width(90.dp).height(16.dp)
                )
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Ruler + Draggable Mark In `[` / Mark Out `]` Render Range Bar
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
                Text("In / Out Ruler", fontSize = 9.sp, color = ResolveColors.TextMuted)
            }
            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(hScroll)
                ) {
                    val laneWidthPx = with(density) { laneWidthDp.toPx() }.coerceAtLeast(1f)
                    Canvas(
                        modifier = Modifier
                            .width(laneWidthDp)
                            .fillMaxHeight()
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                        val pos = ev.changes.firstOrNull()?.position
                                        val wPx = size.width.coerceAtLeast(1).toFloat()
                                        val tot = latestTotalFrames.coerceAtLeast(1L)
                                        if (pos != null && pos.x.isFinite() && wPx > 0f) {
                                            val rawF = (pos.x / wPx) * tot.toFloat()
                                            if (rawF.isFinite()) {
                                                rulerContextFrame = rawF.roundToLong().coerceIn(0L, tot)
                                            }
                                        }
                                    }
                                }
                            }
                            .desktopContextMenu { canvasOffset ->
                                val tot = latestTotalFrames.coerceAtLeast(1L)
                                if (canvasOffset.x.isFinite() && laneWidthPx > 0f) {
                                    val rawF = (canvasOffset.x / laneWidthPx) * tot.toFloat()
                                    if (rawF.isFinite()) {
                                        rulerContextFrame = rawF.roundToLong().coerceIn(0L, tot)
                                    }
                                }
                                rulerContextMenuOffset = Offset(
                                    x = (canvasOffset.x - hScroll.value.toFloat()).coerceAtLeast(0f),
                                    y = canvasOffset.y.coerceAtLeast(0f)
                                )
                                rulerContextMenuOpen = true
                            }
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val wPx = size.width.coerceAtLeast(1).toFloat()
                                    val tot = latestTotalFrames.coerceAtLeast(1L)
                                    if (offset.x.isFinite() && wPx > 0f) {
                                        val rawF = (offset.x / wPx) * tot.toFloat()
                                        val f = (if (rawF.isFinite()) rawF.roundToLong() else 0L).coerceIn(0L, tot)
                                        latestController.seekTimelineFrame(f)
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        val wPx = size.width.coerceAtLeast(1).toFloat()
                                        val tot = latestTotalFrames.coerceAtLeast(1L)
                                        val tl = latestTimeline
                                        val st = latestSettings
                                        val curIn = if (st.renderEntireTimeline) 0L else (tl.markInFrame ?: 0L).coerceIn(0L, tot)
                                        val curOut = if (st.renderEntireTimeline) tot else (tl.markOutFrame ?: tot).coerceIn(curIn, tot)
                                        val inX = (curIn.toFloat() / tot.toFloat()).coerceIn(0f, 1f) * wPx
                                        val outX = (curOut.toFloat() / tot.toFloat()).coerceIn(0f, 1f) * wPx
                                        val hitRadiusPx = 12.dp.toPx()

                                        val distIn = abs(startOffset.x - inX)
                                        val distOut = abs(startOffset.x - outX)
                                        activeDragMode = when {
                                            distIn <= hitRadiusPx && distIn <= distOut -> DeliverRulerDragMode.DRAG_MARK_IN
                                            distOut <= hitRadiusPx -> DeliverRulerDragMode.DRAG_MARK_OUT
                                            else -> DeliverRulerDragMode.SCRUB_PLAYHEAD
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val wPx = size.width.coerceAtLeast(1).toFloat()
                                        val tot = latestTotalFrames.coerceAtLeast(1L)
                                        if (!change.position.x.isFinite() || wPx <= 0f) return@detectDragGestures
                                        val rawF = (change.position.x / wPx) * tot.toFloat()
                                        val targetFrame = (if (rawF.isFinite()) rawF.roundToLong() else 0L).coerceIn(0L, tot)

                                        when (activeDragMode) {
                                            DeliverRulerDragMode.DRAG_MARK_IN -> {
                                                val curOut = (latestTimeline.markOutFrame ?: tot).coerceIn(1L, tot)
                                                val clampedIn = targetFrame.coerceIn(0L, (curOut - 1L).coerceAtLeast(0L))
                                                val tlId = latestTimeline.id
                                                latestController.mutateProject(null) { proj ->
                                                    proj.copy(
                                                        timelines = proj.timelines.map { tl ->
                                                            if (tl.id == tlId) {
                                                                tl.copy(
                                                                    markInFrame = clampedIn,
                                                                    markOutFrame = tl.markOutFrame ?: curOut,
                                                                    playheadFrame = clampedIn
                                                                )
                                                            } else tl
                                                        },
                                                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                                                    )
                                                }
                                            }
                                            DeliverRulerDragMode.DRAG_MARK_OUT -> {
                                                val curIn = (latestTimeline.markInFrame ?: 0L).coerceIn(0L, (tot - 1L).coerceAtLeast(0L))
                                                val clampedOut = targetFrame.coerceIn((curIn + 1L).coerceAtMost(tot), tot)
                                                val tlId = latestTimeline.id
                                                latestController.mutateProject(null) { proj ->
                                                    proj.copy(
                                                        timelines = proj.timelines.map { tl ->
                                                            if (tl.id == tlId) {
                                                                tl.copy(
                                                                    markInFrame = tl.markInFrame ?: curIn,
                                                                    markOutFrame = clampedOut,
                                                                    playheadFrame = (clampedOut - 1L).coerceAtLeast(0L)
                                                                )
                                                            } else tl
                                                        },
                                                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                                                    )
                                                }
                                            }
                                            DeliverRulerDragMode.SCRUB_PLAYHEAD -> {
                                                latestController.seekTimelineFrame(targetFrame)
                                            }
                                        }
                                    }
                                )
                            }
                    ) {
                        if (size.width <= 2f || size.height <= 2f) return@Canvas

                        val rx0 = (inFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                        val rx1 = (outFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width

                        // Dimmed outside-range regions when In/Out Range is active
                        if (!settings.renderEntireTimeline) {
                            if (rx0 > 0f) {
                                drawRect(Color(0x66000000), Offset.Zero, Size(rx0, size.height))
                            }
                            if (rx1 < size.width) {
                                drawRect(Color(0x66000000), Offset(rx1, 0f), Size(size.width - rx1, size.height))
                            }
                        }

                        // Active Render Range Top Highlight Bar
                        val rangeColor = if (settings.renderEntireTimeline) Color(0xFF6B7080) else ResolveColors.FairlightEqCyan
                        drawRect(
                            color = rangeColor.copy(alpha = 0.85f),
                            topLeft = Offset(rx0, 0f),
                            size = Size((rx1 - rx0).coerceAtLeast(4f), 6.dp.toPx())
                        )

                        // Draggable Mark In `[` Bracket Handle
                        val handleW = 5.dp.toPx()
                        val handleH = 15.dp.toPx()
                        drawRect(
                            color = rangeColor,
                            topLeft = Offset(rx0.coerceIn(0f, (size.width - 2f).coerceAtLeast(0f)), 0f),
                            size = Size(2.dp.toPx(), handleH)
                        )
                        drawRect(
                            color = rangeColor,
                            topLeft = Offset(rx0.coerceIn(0f, (size.width - handleW).coerceAtLeast(0f)), 0f),
                            size = Size(handleW, 3.dp.toPx())
                        )
                        drawRect(
                            color = rangeColor,
                            topLeft = Offset(rx0.coerceIn(0f, (size.width - handleW).coerceAtLeast(0f)), handleH - 2.dp.toPx()),
                            size = Size(handleW, 2.dp.toPx())
                        )

                        // Draggable Mark Out `]` Bracket Handle
                        val outBarX = (rx1 - 2.dp.toPx()).coerceIn(0f, (size.width - 2f).coerceAtLeast(0f))
                        val outWingX = (rx1 - handleW).coerceIn(0f, (size.width - handleW).coerceAtLeast(0f))
                        drawRect(
                            color = rangeColor,
                            topLeft = Offset(outBarX, 0f),
                            size = Size(2.dp.toPx(), handleH)
                        )
                        drawRect(
                            color = rangeColor,
                            topLeft = Offset(outWingX, 0f),
                            size = Size(handleW, 3.dp.toPx())
                        )
                        drawRect(
                            color = rangeColor,
                            topLeft = Offset(outWingX, handleH - 2.dp.toPx()),
                            size = Size(handleW, 2.dp.toPx())
                        )

                        val minFramesPerTick = (totalFrames + 1499L) / 1500L
                        val stepFrames = maxOf(24L, ((minFramesPerTick + 23L) / 24L) * 24L)
                        var f = 0L
                        while (f <= totalFrames) {
                            val x = (f.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                            drawLine(ResolveColors.TextMuted, Offset(x, size.height * 0.58f), Offset(x, size.height), 1f)
                            f += stepFrames
                        }

                        val phX = (timeline.playheadFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                        val cap = Path().apply {
                            moveTo(phX - 5.dp.toPx(), 2.dp.toPx())
                            lineTo(phX + 5.dp.toPx(), 2.dp.toPx())
                            lineTo(phX, 10.dp.toPx())
                            close()
                        }
                        drawPath(cap, ResolveColors.CoralRed)
                    }
                }

                ResolveCursorContextMenu(
                    expanded = rulerContextMenuOpen,
                    cursorOffsetPx = rulerContextMenuOffset,
                    onDismissRequest = { rulerContextMenuOpen = false },
                    items = listOf(
                        ResolveContextMenuEntry(
                            label = "Mark In Here",
                            shortcut = "I",
                            onClick = {
                                val targetIn = (rulerContextFrame ?: timeline.playheadFrame).coerceIn(0L, (totalFrames - 1L).coerceAtLeast(0L))
                                val tlId = timeline.id
                                controller.mutateProject(null, "Marked Deliver In at frame $targetIn") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id == tlId) {
                                                val curOut = (tl.markOutFrame ?: totalFrames).let { if (it <= targetIn) totalFrames else it }
                                                tl.copy(
                                                    markInFrame = targetIn,
                                                    markOutFrame = curOut.coerceAtLeast(targetIn + 1L),
                                                    playheadFrame = targetIn
                                                )
                                            } else tl
                                        },
                                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Mark Out Here",
                            shortcut = "O",
                            isDividerAfter = true,
                            onClick = {
                                val targetPlayhead = (rulerContextFrame ?: timeline.playheadFrame)
                                    .coerceIn(0L, (totalFrames - 1L).coerceAtLeast(0L))
                                val exclusiveOut = (targetPlayhead + 1L).coerceAtLeast(1L).coerceAtMost(maxOf(totalFrames, 1L))
                                val tlId = timeline.id
                                controller.mutateProject(null, "Marked Deliver Out at frame $targetPlayhead") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id == tlId) {
                                                val curIn = tl.markInFrame?.takeIf { it < exclusiveOut } ?: 0L
                                                tl.copy(
                                                    markInFrame = curIn.coerceIn(0L, (exclusiveOut - 1L).coerceAtLeast(0L)),
                                                    markOutFrame = exclusiveOut,
                                                    playheadFrame = targetPlayhead
                                                )
                                            } else tl
                                        },
                                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = false)
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Clear In and Out",
                            shortcut = "Alt+X",
                            onClick = {
                                val tlId = timeline.id
                                controller.mutateProject(null, "Cleared Deliver In and Out") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id == tlId) tl.copy(markInFrame = null, markOutFrame = null) else tl
                                        },
                                        deliverSettings = proj.deliverSettings.copy(renderEntireTimeline = true)
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Render Entire Timeline",
                            isChecked = settings.renderEntireTimeline,
                            onClick = {
                                mutateDeliverSettings(controller, "Render Entire Timeline") { it.copy(renderEntireTimeline = true) }
                            }
                        )
                    )
                )
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // All Active Timeline Tracks (Subtitles, Video descending, Audio ascending)
        val subtitleTracks = timeline.tracks.filter { it.type == TrackType.SUBTITLE }.sortedBy { it.index }
            .ifEmpty { listOf(TimelineTrack(id = "st1", type = TrackType.SUBTITLE, index = 1, name = "Subtitle 1")) }
        val videoTracks = timeline.tracks.filter { it.type == TrackType.VIDEO }.sortedByDescending { it.index }
            .ifEmpty { listOf(TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "Video 1")) }
        val audioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }.sortedBy { it.index }
            .ifEmpty { listOf(TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1")) }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            subtitleTracks.forEach { trk ->
                val stClips = timeline.clips.filter { it.trackType == TrackType.SUBTITLE && it.trackIndex == trk.index }
                DeliverTrackLaneRow(
                    badge = "ST${trk.index}",
                    trackName = trk.name,
                    stripeColor = ResolveColors.SubtitleTrackBar,
                    clipColor = ResolveColors.SubtitleClipFill,
                    project = project,
                    timeline = timeline,
                    controller = controller,
                    clips = stClips,
                    selectedIds = state.selectedTimelineClipIds,
                    playheadFrame = timeline.playheadFrame,
                    inFrame = inFrame,
                    outFrame = outFrame,
                    showRangeDim = !settings.renderEntireTimeline,
                    totalFrames = totalFrames,
                    headerWidth = headerWidth,
                    laneWidthDp = laneWidthDp,
                    rowHeight = 32.dp,
                    isAudio = false,
                    hScroll = hScroll,
                    onSelectClip = { c ->
                        controller.updateUi { it.copy(selectedTimelineClipIds = setOf(c.id)) }
                        controller.seekTimelineFrame(c.recordStartFrame)
                    }
                )
                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }

            videoTracks.forEach { trk ->
                val vClips = timeline.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == trk.index }
                DeliverTrackLaneRow(
                    badge = "V${trk.index}",
                    trackName = trk.name,
                    stripeColor = ResolveColors.VideoTrackBar,
                    clipColor = ResolveColors.VideoClipFill,
                    project = project,
                    timeline = timeline,
                    controller = controller,
                    clips = vClips,
                    selectedIds = state.selectedTimelineClipIds,
                    playheadFrame = timeline.playheadFrame,
                    inFrame = inFrame,
                    outFrame = outFrame,
                    showRangeDim = !settings.renderEntireTimeline,
                    totalFrames = totalFrames,
                    headerWidth = headerWidth,
                    laneWidthDp = laneWidthDp,
                    rowHeight = 44.dp,
                    isAudio = false,
                    hScroll = hScroll,
                    onSelectClip = { c ->
                        controller.updateUi { it.copy(selectedTimelineClipIds = setOf(c.id)) }
                        controller.seekTimelineFrame(c.recordStartFrame)
                    }
                )
                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }

            audioTracks.forEach { trk ->
                val aClips = timeline.clips.filter { it.trackType == TrackType.AUDIO && it.trackIndex == trk.index }
                DeliverTrackLaneRow(
                    badge = "A${trk.index}",
                    trackName = trk.name,
                    stripeColor = ResolveColors.AudioTrackBar,
                    clipColor = ResolveColors.AudioClipFill,
                    project = project,
                    timeline = timeline,
                    controller = controller,
                    clips = aClips,
                    selectedIds = state.selectedTimelineClipIds,
                    playheadFrame = timeline.playheadFrame,
                    inFrame = inFrame,
                    outFrame = outFrame,
                    showRangeDim = !settings.renderEntireTimeline,
                    totalFrames = totalFrames,
                    headerWidth = headerWidth,
                    laneWidthDp = laneWidthDp,
                    rowHeight = 46.dp,
                    isAudio = true,
                    hScroll = hScroll,
                    onSelectClip = { c ->
                        controller.updateUi { it.copy(selectedTimelineClipIds = setOf(c.id)) }
                        controller.seekTimelineFrame(c.recordStartFrame)
                    }
                )
                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }
        }
    }
}

/**
 * Compact read-only video/audio/subtitle track lane row rendered inside the Deliver range timeline.
 * 日本語: Deliver 範囲タイムライン内に描画されるビデオ／オーディオ／字幕トラック俯瞰レーン行。
 */
@Composable
internal fun DeliverTrackLaneRow(
    badge: String,
    trackName: String,
    stripeColor: Color,
    clipColor: Color,
    project: ResolveProject,
    timeline: TimelineModel,
    controller: ResolveController,
    clips: List<TimelineClip>,
    selectedIds: Set<String>,
    playheadFrame: Long,
    inFrame: Long,
    outFrame: Long,
    showRangeDim: Boolean,
    totalFrames: Long,
    headerWidth: androidx.compose.ui.unit.Dp,
    laneWidthDp: androidx.compose.ui.unit.Dp,
    rowHeight: androidx.compose.ui.unit.Dp,
    isAudio: Boolean,
    hScroll: androidx.compose.foundation.ScrollState,
    onSelectClip: (TimelineClip) -> Unit
) {
    val safeTotalFrames = totalFrames.coerceAtLeast(1L).toFloat()
    val density = LocalDensity.current
    val laneWidthPx = with(density) { laneWidthDp.toPx() }.coerceAtLeast(1f)
    var contextClip by remember { mutableStateOf<TimelineClip?>(null) }
    var contextClipOffset by remember { mutableStateOf(Offset.Zero) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .background(ResolveColors.PanelBodyBg)
    ) {
        Row(
            modifier = Modifier
                .width(headerWidth)
                .fillMaxHeight()
                .background(ResolveColors.PanelHeaderBg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(stripeColor))
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(2.dp))
                    .background(stripeColor)
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(badge, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.Black)
            }
            Spacer(Modifier.width(5.dp))
            Text(trackName, fontSize = 10.sp, color = ResolveColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(hScroll)
            ) {
                Box(
                    modifier = Modifier
                        .width(laneWidthDp)
                        .fillMaxHeight()
                        .background(Color(0xFF23242A))
                ) {
                    clips.forEach { clip ->
                        val startFrac = (clip.recordStartFrame.toFloat() / safeTotalFrames).coerceIn(0f, 1f)
                        val widthFrac = (clip.durationFrames.toFloat() / safeTotalFrames).coerceIn(0.01f, 1f)
                        val isSel = clip.id in selectedIds
                        val mediaItem = if (isAudio) project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId } else null
                        val waveformEnvelope = if (isAudio) AudioWaveformCache.rememberClipWaveform(mediaItem) else null

                        Box(
                            modifier = Modifier
                                .offset(x = laneWidthDp * startFrac)
                                .width(laneWidthDp * widthFrac)
                                .fillMaxHeight()
                                .padding(vertical = 2.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(clipColor)
                                .border(if (isSel) 1.5.dp else 0.5.dp, if (isSel) ResolveColors.CoralRed else Color(0x44000000), RoundedCornerShape(3.dp))
                                .desktopContextMenu { offsetPx ->
                                    onSelectClip(clip)
                                    val clipStartPx = laneWidthPx * startFrac
                                    contextClipOffset = Offset(
                                        x = (clipStartPx - hScroll.value.toFloat() + offsetPx.x).coerceAtLeast(0f),
                                        y = offsetPx.y.coerceAtLeast(0f)
                                    )
                                    contextClip = clip
                                }
                                .clickable { onSelectClip(clip) }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (isAudio) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    if (size.width <= 2f || size.height <= 2f) return@Canvas
                                    val mid = size.height * 0.5f
                                    val count = (size.width / 4f).let { if (it.isFinite()) it.toInt() else 16 }.coerceIn(8, 1200)
                                    for (i in 0 until count) {
                                        val x = ((i.toFloat() + 0.5f) / count.toFloat()) * size.width
                                        val normAmp = AudioWaveformCache.sampleClipBarHeight(
                                            envelope = waveformEnvelope,
                                            clip = clip,
                                            mediaItem = mediaItem,
                                            barIndex = i,
                                            totalBars = count
                                        ).let { if (it.isFinite()) it.coerceIn(0.04f, 1f) else 0.1f }
                                        val amp = normAmp * size.height * 0.44f
                                        drawLine(ResolveColors.AudioWaveform.copy(alpha = 0.78f), Offset(x, mid - amp), Offset(x, mid + amp), 1.5f)
                                    }
                                }
                            }
                            Text(
                                text = if (clip.trackType == TrackType.SUBTITLE && clip.properties.textContent.isNotBlank()) clip.properties.textContent else clip.name,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        if (size.width <= 2f || size.height <= 2f) return@Canvas
                        if (showRangeDim) {
                            val rx0 = (inFrame.toFloat() / safeTotalFrames).coerceIn(0f, 1f) * size.width
                            val rx1 = (outFrame.toFloat() / safeTotalFrames).coerceIn(0f, 1f) * size.width
                            if (rx0 > 0f) drawRect(Color(0x55000000), Offset.Zero, Size(rx0, size.height))
                            if (rx1 < size.width) drawRect(Color(0x55000000), Offset(rx1, 0f), Size(size.width - rx1, size.height))
                            drawLine(ResolveColors.FairlightEqCyan.copy(alpha = 0.7f), Offset(rx0, 0f), Offset(rx0, size.height), 1f)
                            drawLine(ResolveColors.FairlightEqCyan.copy(alpha = 0.7f), Offset(rx1, 0f), Offset(rx1, size.height), 1f)
                        }
                        val phX = (playheadFrame.toFloat() / safeTotalFrames).coerceIn(0f, 1f) * size.width
                        drawLine(ResolveColors.CoralRed, Offset(phX, 0f), Offset(phX, size.height), 1.5f)
                    }
                }
            }

            val activeContextClip = contextClip
            ResolveCursorContextMenu(
                expanded = activeContextClip != null,
                cursorOffsetPx = contextClipOffset,
                onDismissRequest = { contextClip = null },
                items = if (activeContextClip != null) {
                    buildDeliverClipContextMenuItems(activeContextClip, timeline, controller)
                } else {
                    emptyList()
                }
            )
        }
    }
}
