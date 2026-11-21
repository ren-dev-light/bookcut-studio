/**
 * BookCut Studio — Cut Page Lower Fixed-Zoom Center-Anchored Detail Timeline (`CutDetailTimelinePanel.kt`).
 *
 * Implements [CutTimelineLaneSpec] and [CutLowerFixedDetailTimeline], the signature Cut Page precision
 * timeline workspace:
 * - **Fixed horizontal scale** (`4.4.dp` per frame — zero zoom slider) with a **center-locked Coral-Red
 *   playhead** (`#E64B3D`) so clips scroll smoothly beneath the stationary playhead.
 * - Asynchronous `88x50` filmstrip slice decoding (`12`-frame source buckets) while paused, plus procedural
 *   generator slice caching so wide clips display rich time-varied frame progression.
 * - Dynamic multi-track vertical layout (`Vn..V1` video tracks above `A1..An` green/teal waveform lanes)
 *   paired with a pixel-aligned `96.dp` Left Track Control Strip (Ripple toggle, Blade split, Marker add,
 *   `+V`/`+A` track creation, Track Enable/Lock/Solo/Mute, and right-click track management).
 * - Stable `pointerInput(Unit)` + `rememberUpdatedState` gesture engine handling timeline pull-scrubbing,
 *   edit-point Ripple/Resize/Roll trimming (`V1` honors `cutRippleOn`), audio/video fade handles, and
 *   cross-track clip dragging, delegating `DrawScope` rendering & menus to `CutDetailTimelineCanvasAndMenus.kt`.
 *
 * 【日本語概要】
 * BookCut Studio — カットページ下部・固定ズーム＆中央固定プレイヘッド詳細タイムライン (`CutDetailTimelinePanel.kt`)。
 * - **水平ズーム固定**（ズームスライダーなし、`4.4.dp`/フレーム）かつ**画面中央固定のコーラルレッド・プレイヘッド**を採用し、再生・スクラブ時はクリップ列がプレイヘッド下を滑らかに移動します。
 * - 一時停止中に12フレーム単位の `88x50` 時系列フィルムストリップを非同期デコードし、長尺クリップの内容変化を視覚化。
 * - `Vn..V1` 映像レーンと `A1..An` 音声波形レーンの動的縦割り計算、および各レーンとピクセル単位で整列した左端 `96.dp` トラックコントロールストリップ（リップル切替・分割・マーカー・`+V`/`+A`・ロック／ミュート／ソロ）。
 * - `pointerInput(Unit)`＋`rememberUpdatedState` による安定したタイムライン牽引スクラブ、リップル／ロール／リサイズトリム、フェード操作、トラック間ドラッグを制御します（描画とメニューは `CutDetailTimelineCanvasAndMenus.kt` へ委譲）。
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
 * Pixel-aligned vertical band descriptor for a dynamic `Vn..V1` video or `A1..An` audio lane inside
 * the Cut Page Lower Fixed-Zoom Detail Timeline.
 *
 * 【日本語】カットページ下部詳細タイムラインにおける各映像 (`Vn..V1`)・音声 (`A1..An`) レーンの上端Y座標と高さを保持するレイアウト仕様。
 */
internal data class CutTimelineLaneSpec(
    val trackType: TrackType,
    val trackIndex: Int,
    val topPx: Float,
    val heightPx: Float
)

/**
 * Cut Lower Fixed-Zoom Detail Timeline:
 * - Fixed horizontal zoom (**NO zoom slider**)!
 * - Center-anchored `#E64B3D` playhead.
 * - Dynamically renders ALL existing `Vn..V1` Video tracks AND `A1..An` Audio lanes below `V1` with real green/teal waveforms!
 * - Renders time-varied filmstrip slice thumbnails (`clip.sourceStartFrame + sliceOffset`) across wide video clips!
 * - Uses `pointerInput(Unit)` + `rememberUpdatedState` so mouse drags never cancel mid-drag!
 *
 * 【日本語】水平ズーム固定・中央固定プレイヘッド（`#E64B3D`）方式のカットページ下部詳細タイムライン。
 * 全映像トラック (`Vn..V1`) の時系列フィルムストリップと全音声トラック (`A1..An`) のリアル波形を動的描画し、
 * `pointerInput(Unit)`＋`rememberUpdatedState` により途切れないトリム・スクラブ・クリップ移動を実現します。
 */
@Composable
internal fun CutLowerFixedDetailTimeline(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    smartIndicatorFrame: Long,
    fps: Double,
    onReportHalfVisibleFrames: (Long) -> Unit,
    onReportDropLayout: (Rect, List<CutTimelineLaneSpec>, Float) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val timeline = state.activeProject.activeTimeline
    val playhead = timeline?.playheadFrame ?: 0L
    val density = LocalDensity.current
    val fixedPxPerFrame = with(density) { 4.4.dp.toPx() }.coerceAtLeast(0.5f)
    val textMeasurer = rememberTextMeasurer()

    val mediaMap = remember(state.activeProject.mediaPool) {
        state.activeProject.mediaPool.associateBy { it.id }
    }

    // Ensure waveforms are decoded for audio-bearing media items
    state.activeProject.mediaPool.take(12).forEach { item ->
        AudioWaveformCache.rememberClipWaveform(item)
    }

    // Dynamic Video tracks (Vn down to V1) and Audio tracks (A1 up to Am)
    val videoTrackIndices: List<Int> = remember(timeline?.tracks, timeline?.clips) {
        val fromTracks = timeline?.tracks?.filter { it.type == TrackType.VIDEO }?.map { it.index }.orEmpty()
        val fromClips = timeline?.clips?.filter { it.trackType == TrackType.VIDEO }?.map { it.trackIndex }.orEmpty()
        (fromTracks + fromClips + listOf(1)).distinct().sortedDescending()
    }
    val audioTrackIndices: List<Int> = remember(timeline?.tracks, timeline?.clips) {
        val fromTracks = timeline?.tracks?.filter { it.type == TrackType.AUDIO }?.map { it.index }.orEmpty()
        val fromClips = timeline?.clips?.filter { it.trackType == TrackType.AUDIO }?.map { it.trackIndex }.orEmpty()
        (fromTracks + fromClips + listOf(1)).distinct().sorted()
    }

    // Time-varied filmstrip slice thumbnail cache keyed by `"mediaOrPatternId@bucketFrame"`
    val sliceThumbCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    val requestedSliceKeys = remember { HashSet<String>() }

    // Pre-decode visible filmstrip slices asynchronously when paused (skip during playback to avoid decoder contention)
    LaunchedEffect(timeline?.clips, playhead, state.isPlaying, state.activeProject.mediaPool) {
        if (state.isPlaying) return@LaunchedEffect
        val tl = timeline ?: return@LaunchedEffect
        val visMin = (playhead - 180L).coerceAtLeast(0L)
        val visMax = playhead + 180L
        val visVideoClips = tl.clips.filter {
            it.trackType == TrackType.VIDEO && it.enabled && it.recordEndFrame >= visMin && it.recordStartFrame <= visMax
        }
        for (clip in visVideoClips) {
            val item = clip.mediaPoolItemId?.let { mediaMap[it] } ?: continue
            if (item.filePathOrUri.isBlank() || item.type == MediaItemType.AUDIO) continue
            val stepFrames = 18L
            var rel = 0L
            var count = 0
            while (rel < clip.durationFrames && count < 16) {
                val srcFrame = clip.computeSourceFrameAt(clip.recordStartFrame + rel)
                val bucket = (srcFrame / 12L) * 12L
                val cacheKey = "${item.id}@$bucket"
                if (cacheKey !in sliceThumbCache && requestedSliceKeys.add(cacheKey)) {
                    val decodedBmp = withContext(Dispatchers.IO) {
                        RealMediaDecoder.decodeFilmstripThumbnailOrNull(
                            context = context,
                            item = item,
                            frameIndex = bucket,
                            width = 88,
                            height = 50,
                            scalingPreset = InputScalingPreset.SCALE_FULL_FRAME_WITH_CROP,
                            mediaPool = state.activeProject.mediaPool
                        )?.let { px ->
                            Bitmap.createBitmap(px, 88, 50, Bitmap.Config.ARGB_8888).asImageBitmap()
                        }
                    }
                    if (decodedBmp != null) {
                        if (sliceThumbCache.size > 240) {
                            sliceThumbCache.keys.take(48).forEach { sliceThumbCache.remove(it) }
                        }
                        sliceThumbCache[cacheKey] = decodedBmp
                    } else {
                        requestedSliceKeys.remove(cacheKey)
                    }
                }
                rel += stepFrames
                count++
            }
        }
    }

    val neutralDarkSliceBitmap = remember {
        Bitmap.createBitmap(IntArray(88 * 50) { 0xFF161A20.toInt() }, 88, 50, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    val proceduralSliceCache = remember { HashMap<String, ImageBitmap>() }
    fun getSliceThumbForClip(clip: TimelineClip, sliceTimelineOffsetFrames: Long): ImageBitmap {
        val srcFrame = clip.computeSourceFrameAt(clip.recordStartFrame + sliceTimelineOffsetFrames.coerceAtLeast(0L))
        val bucketFrame = (srcFrame / 12L) * 12L
        val item = clip.mediaPoolItemId?.let { mediaMap[it] }
        if (item != null && item.filePathOrUri.isNotBlank()) {
            sliceThumbCache["${item.id}@$bucketFrame"]?.let { return it }
            sliceThumbCache["${item.id}@0"]?.let { return it }
            sliceThumbCache.entries.firstOrNull { it.key.startsWith("${item.id}@") }?.value?.let { return it }
            return neutralDarkSliceBitmap
        }
        val patternId = item?.proceduralPatternId?.takeIf { it.isNotBlank() && it != "color_bars" }
            ?: clip.generatorType?.takeIf { it.isNotBlank() }
            ?: return neutralDarkSliceBitmap
        val procKey = "$patternId@$bucketFrame"
        return proceduralSliceCache.getOrPut(procKey) {
            if (proceduralSliceCache.size > 160) proceduralSliceCache.clear()
            ProceduralFrameGenerator.generateBitmap(patternId, 88, 50, bucketFrame).asImageBitmap()
        }
    }

    fun computeTrackLanes(canvasHeightPx: Float, rulerHeightPx: Float): List<CutTimelineLaneSpec> {
        val hasSubtitles = timeline?.clips?.any { it.trackType == TrackType.SUBTITLE && it.enabled } == true
        val topCursorStart = rulerHeightPx + (if (hasSubtitles) with(density) { 22.dp.toPx() } else 4f)
        val availH = (canvasHeightPx - topCursorStart - 4f).coerceAtLeast(48f)

        val vWeights = videoTrackIndices.map { idx -> if (idx == 1) 1.45f else 1.0f }
        val aWeights = audioTrackIndices.map { 0.95f }
        val totalWeight = (vWeights.sum() + aWeights.sum()).coerceAtLeast(1f)
        val gapPx = 3f
        val totalGaps = ((videoTrackIndices.size + audioTrackIndices.size - 1).coerceAtLeast(0)) * gapPx
        val usableH = (availH - totalGaps).coerceAtLeast(32f)

        val out = ArrayList<CutTimelineLaneSpec>(videoTrackIndices.size + audioTrackIndices.size)
        var y = topCursorStart
        videoTrackIndices.forEachIndexed { i, vIdx ->
            val h = (usableH * (vWeights[i] / totalWeight)).coerceIn(22f, with(density) { 64.dp.toPx() })
            out.add(CutTimelineLaneSpec(TrackType.VIDEO, vIdx, y, h))
            y += h + gapPx
        }
        audioTrackIndices.forEachIndexed { i, aIdx ->
            val h = (usableH * (aWeights[i] / totalWeight)).coerceIn(20f, with(density) { 46.dp.toPx() })
            out.add(CutTimelineLaneSpec(TrackType.AUDIO, aIdx, y, h))
            y += h + gapPx
        }
        return out
    }

    var contextMenuExpanded by remember { mutableStateOf(false) }
    var contextMenuCursorOffset by remember { mutableStateOf(Offset.Zero) }
    var contextMenuClipId by remember { mutableStateOf<String?>(null) }
    var contextMenuGap by remember { mutableStateOf<SelectedTimelineGap?>(null) }
    var contextMenuClickFrame by remember { mutableLongStateOf(0L) }
    var showNewCompoundDialog by remember { mutableStateOf(false) }
    var compoundClipNameDraft by remember { mutableStateOf("Compound Clip 1") }
    val proxiesDisabledGlobally = state.activeProject.settings.proxyHandlingModeEnum == ProxyHandlingMode.DISABLE_ALL_PROXIES
    val renderCacheMode = state.activeProject.settings.renderCacheMode

    fun deleteSingleTrackInTimeline(tl: TimelineModel, targetType: TrackType, targetIndex: Int): TimelineModel {
        val sameTypeCount = tl.tracks.count { it.type == targetType }
        if (sameTypeCount <= 1) return tl
        val prefix = when (targetType) {
            TrackType.VIDEO -> "Video"
            TrackType.AUDIO -> "Audio"
            TrackType.SUBTITLE -> "Subtitle"
        }
        val idPrefix = when (targetType) {
            TrackType.VIDEO -> "v"
            TrackType.AUDIO -> "a"
            TrackType.SUBTITLE -> "st"
        }
        val nextTracks = tl.tracks
            .filterNot { it.type == targetType && it.index == targetIndex }
            .map { tr ->
                if (tr.type == targetType && tr.index > targetIndex) {
                    val newIdx = tr.index - 1
                    val defaultOldName = "$prefix ${tr.index}"
                    tr.copy(
                        id = if (tr.id == "$idPrefix${tr.index}") "$idPrefix$newIdx" else tr.id,
                        index = newIdx,
                        name = if (tr.name == defaultOldName) "$prefix $newIdx" else tr.name
                    )
                } else tr
            }
        val removedClipIds = tl.clips
            .filter { it.trackType == targetType && it.trackIndex == targetIndex }
            .map { it.id }
            .toSet()
        val nextClips = tl.clips
            .filterNot { it.id in removedClipIds }
            .map { c ->
                val adjTrack = if (c.trackType == targetType && c.trackIndex > targetIndex) c.trackIndex - 1 else c.trackIndex
                val adjLinked = c.linkedClipId?.takeIf { it !in removedClipIds }
                c.copy(trackIndex = adjTrack, linkedClipId = adjLinked)
            }
        return tl.copy(tracks = nextTracks, clips = nextClips)
    }

    fun deleteEmptyTracksInTimeline(tl: TimelineModel): TimelineModel {
        var working = tl
        for (tType in listOf(TrackType.VIDEO, TrackType.AUDIO)) {
            val occupiedIndices = working.clips.filter { it.trackType == tType }.map { it.trackIndex }.toSet()
            val emptyDesc = working.tracks
                .filter { it.type == tType && it.index !in occupiedIndices }
                .sortedByDescending { it.index }
            for (emptyTr in emptyDesc) {
                if (working.tracks.count { it.type == tType } <= 1) break
                working = deleteSingleTrackInTimeline(working, tType, emptyTr.index)
            }
        }
        return working
    }

    BoxWithConstraints(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        val totalH = maxHeight
        val rulerHDp = 24.dp
        val laneSpecsForHeaders = remember(totalH, videoTrackIndices, audioTrackIndices, timeline?.clips) {
            val hPx = with(density) { totalH.toPx() }
            val rPx = with(density) { rulerHDp.toPx() }
            if (hPx > rPx + 12f) computeTrackLanes(hPx, rPx) else emptyList()
        }

        Row(modifier = Modifier.fillMaxSize()) {
            // Left Track Control Strip (`96.dp` wide, dynamically aligned with Vn..V1 and A1..Am!) — 各レーン高とピクセル同期された左端96dpトラック操作ストリップ
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .fillMaxHeight()
                    .background(ResolveColors.PanelHeaderBg)
            ) {
                // Top Utility Row inside ruler height: Ripple | Split | Marker | +V | +A
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rulerHDp)
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ResolvePlainTooltip("Ripple On/Off (Track 1 Storyline Ripple)") {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (state.cutRippleOn) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                                .border(0.5.dp, if (state.cutRippleOn) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                .clickable { controller.updateUi { it.copy(cutRippleOn = !it.cutRippleOn) } },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapHoriz,
                                contentDescription = "Ripple On",
                                tint = if (state.cutRippleOn) ResolveColors.CoralRed else ResolveColors.TextMuted,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }

                    ResolvePlainTooltip("Split Clip at Playhead") {
                        Icon(
                            imageVector = Icons.Default.ContentCut,
                            contentDescription = "Blade Split",
                            tint = ResolveColors.TextSecondary,
                            modifier = Modifier
                                .size(13.dp)
                                .clickable {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Split clip at Playhead") { proj ->
                                        val tl = proj.activeTimeline ?: return@mutateProject proj
                                        val splitTl = TimelineEditEngine.bladeSplitAtFrame(
                                            timeline = tl,
                                            frame = tl.playheadFrame,
                                            selectedClipIds = state.selectedTimelineClipIds,
                                            expandLinked = state.editLinkedSelection
                                        )
                                        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) splitTl else it })
                                    }
                                }
                        )
                    }

                    ResolvePlainTooltip("Add Marker at Playhead (M)") {
                        Icon(
                            imageVector = Icons.Default.Bookmark,
                            contentDescription = "Add Marker",
                            tint = Color(0xFF3B82F6),
                            modifier = Modifier
                                .size(13.dp)
                                .clickable {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Marker") { proj ->
                                        val tl = proj.activeTimeline ?: return@mutateProject proj
                                        val m = MarkerModel(frameId = tl.playheadFrame, color = "Blue", name = "Marker ${tl.markers.size + 1}")
                                        proj.copy(
                                            timelines = proj.timelines.map {
                                                if (it.id == tl.id) TimelineEditEngine.addOrUpdateMarker(it, m) else it
                                            }
                                        )
                                    }
                                }
                        )
                    }

                    ResolvePlainTooltip("Add Video Superimpose Track (+V)") {
                        Text(
                            text = "+V",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = ResolveColors.VideoTrackBar,
                            modifier = Modifier.clickable {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Video Track") { proj ->
                                    val tl = proj.activeTimeline ?: return@mutateProject proj
                                    val added = TimelineEditEngine.addTrack(tl, TrackType.VIDEO)
                                    proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) added else it })
                                }
                            }
                        )
                    }

                    ResolvePlainTooltip("Add Audio Track (+A)") {
                        Text(
                            text = "+A",
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = ResolveColors.AudioTrackBar,
                            modifier = Modifier.clickable {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Audio Track") { proj ->
                                    val tl = proj.activeTimeline ?: return@mutateProject proj
                                    val added = TimelineEditEngine.addTrack(tl, TrackType.AUDIO)
                                    proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) added else it })
                                }
                            }
                        )
                    }
                }

                // Pixel-aligned Track Headers for Vn..V1 and A1..Am
                laneSpecsForHeaders.forEach { lane ->
                    val topDp = with(density) { lane.topPx.toDp() }
                    val hDp = with(density) { lane.heightPx.toDp() }
                    val trackModel = timeline?.tracks?.firstOrNull { it.type == lane.trackType && it.index == lane.trackIndex }
                    val isVideo = lane.trackType == TrackType.VIDEO
                    val label = if (isVideo) "V${lane.trackIndex}" else "A${lane.trackIndex}"
                    val badgeColor = when {
                        isVideo && lane.trackIndex == 1 -> ResolveColors.CoralRed
                        isVideo -> ResolveColors.VideoTrackBar
                        else -> ResolveColors.AudioTrackBar
                    }
                    var trackMenuOpen by remember(lane.trackType, lane.trackIndex) { mutableStateOf(false) }
                    var trackMenuOffset by remember(lane.trackType, lane.trackIndex) { mutableStateOf(Offset.Zero) }
                    val sameTypeTrackCount = timeline?.tracks?.count { it.type == lane.trackType } ?: 1

                    Box(
                        modifier = Modifier
                            .offset(y = topDp)
                            .fillMaxWidth()
                            .height(hDp)
                            .desktopContextMenu { off ->
                                trackMenuOffset = off
                                trackMenuOpen = true
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .border(0.5.dp, ResolveColors.SubtleBorder.copy(alpha = 0.4f))
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Icon(
                                imageVector = if (trackModel?.isLocked == true) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = "Lock $label",
                                tint = if (trackModel?.isLocked == true) ResolveColors.CoralRed else ResolveColors.TextMuted,
                                modifier = Modifier
                                    .size(11.dp)
                                    .clickable {
                                        val tl = timeline ?: return@clickable
                                        val trId = trackModel?.id ?: return@clickable
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                            proj.copy(
                                                timelines = proj.timelines.map { t ->
                                                    if (t.id != tl.id) t else t.copy(
                                                        tracks = t.tracks.map { tr -> if (tr.id == trId) tr.copy(isLocked = !tr.isLocked) else tr }
                                                    )
                                                }
                                            )
                                        }
                                    }
                            )

                            if (isVideo) {
                                Icon(
                                    imageVector = if (trackModel?.isEnabled != false) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle $label",
                                    tint = if (trackModel?.isEnabled != false) ResolveColors.TextSecondary else ResolveColors.TextDisabled,
                                    modifier = Modifier
                                        .size(11.dp)
                                        .clickable {
                                            val tl = timeline ?: return@clickable
                                            val trId = trackModel?.id ?: return@clickable
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                                proj.copy(
                                                    timelines = proj.timelines.map { t ->
                                                        if (t.id != tl.id) t else TimelineEditEngine.toggleTrackEnabled(t, trId)
                                                    }
                                                )
                                            }
                                        }
                                )
                            } else {
                                Text(
                                    text = "M",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (trackModel?.isMuted == true) ResolveColors.CoralRed else ResolveColors.TextMuted,
                                    modifier = Modifier.clickable {
                                        val tl = timeline ?: return@clickable
                                        val trId = trackModel?.id ?: return@clickable
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                            proj.copy(
                                                timelines = proj.timelines.map { t ->
                                                    if (t.id != tl.id) t else t.copy(
                                                        tracks = t.tracks.map { tr -> if (tr.id == trId) tr.copy(isMuted = !tr.isMuted) else tr }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            }

                            Text(
                                text = label,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = badgeColor
                            )
                        }

                        ResolveCursorContextMenu(
                            expanded = trackMenuOpen,
                            cursorOffsetPx = trackMenuOffset,
                            onDismissRequest = { trackMenuOpen = false },
                            items = listOf(
                                ResolveContextMenuEntry(
                                    label = "Add Video Track",
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Video Track") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val added = TimelineEditEngine.addTrack(tl, TrackType.VIDEO)
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) added else it })
                                        }
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Add Audio Track",
                                    isDividerAfter = true,
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Audio Track") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val added = TimelineEditEngine.addTrack(tl, TrackType.AUDIO)
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) added else it })
                                        }
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Delete Track",
                                    enabled = sameTypeTrackCount > 1,
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Track $label") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val updated = deleteSingleTrackInTimeline(tl, lane.trackType, lane.trackIndex)
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Delete Empty Tracks",
                                    isDividerAfter = true,
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Empty Tracks") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val updated = deleteEmptyTracksInTimeline(tl)
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = if (trackModel?.isLocked == true) "Unlock Track" else "Lock Track",
                                    isChecked = trackModel?.isLocked == true,
                                    onClick = {
                                        val tl = timeline ?: return@ResolveContextMenuEntry
                                        val trId = trackModel?.id ?: return@ResolveContextMenuEntry
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled Lock on $label") { proj ->
                                            proj.copy(
                                                timelines = proj.timelines.map { t ->
                                                    if (t.id != tl.id) t else t.copy(
                                                        tracks = t.tracks.map { tr -> if (tr.id == trId) tr.copy(isLocked = !tr.isLocked) else tr }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                ),
                                if (isVideo) {
                                    ResolveContextMenuEntry(
                                        label = "Enable Track",
                                        isChecked = trackModel?.isEnabled != false,
                                        onClick = {
                                            val tl = timeline ?: return@ResolveContextMenuEntry
                                            val trId = trackModel?.id ?: return@ResolveContextMenuEntry
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled Video Track $label") { proj ->
                                                proj.copy(
                                                    timelines = proj.timelines.map { t ->
                                                        if (t.id != tl.id) t else TimelineEditEngine.toggleTrackEnabled(t, trId)
                                                    }
                                                )
                                            }
                                        }
                                    )
                                } else {
                                    ResolveContextMenuEntry(
                                        label = "Mute Track",
                                        isChecked = trackModel?.isMuted == true,
                                        onClick = {
                                            val tl = timeline ?: return@ResolveContextMenuEntry
                                            val trId = trackModel?.id ?: return@ResolveContextMenuEntry
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled Mute on $label") { proj ->
                                                proj.copy(
                                                    timelines = proj.timelines.map { t ->
                                                        if (t.id != tl.id) t else t.copy(
                                                            tracks = t.tracks.map { tr -> if (tr.id == trId) tr.copy(isMuted = !tr.isMuted) else tr }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            )
                        )
                    }
                }
            }

            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Center-Anchored Playhead Scrolling Canvas (`pointerInput(Unit)` + `rememberUpdatedState`!) — 中央固定プレイヘッド基準のスクロール／トリム操作キャンバス
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                if (maxWidth <= 2.dp || maxHeight <= 2.dp || !maxWidth.value.isFinite() || !maxHeight.value.isFinite()) {
                    return@BoxWithConstraints
                }
                val canvasWidthPx = with(density) { maxWidth.toPx() }
                val halfVisFrames = ceil((canvasWidthPx * 0.5f) / fixedPxPerFrame).toLong() + 4L
                LaunchedEffect(halfVisFrames) {
                    onReportHalfVisibleFrames(halfVisFrames)
                }

                val currentCenterPx by rememberUpdatedState(canvasWidthPx * 0.5f)
                val currentPlayhead by rememberUpdatedState(playhead)
                val currentTimeline by rememberUpdatedState(timeline)
                val currentFixedPx by rememberUpdatedState(fixedPxPerFrame)
                val currentCutRipple by rememberUpdatedState(state.cutRippleOn)
                val currentLinkedSel by rememberUpdatedState(state.editLinkedSelection)
                val currentState by rememberUpdatedState(state)
                val currentLanes by rememberUpdatedState(laneSpecsForHeaders)

                var cutHoverPos by remember { mutableStateOf<Offset?>(null) }
                var cutAltDown by remember { mutableStateOf(false) }
                var lowerCanvasBounds by remember { mutableStateOf<Rect?>(null) }
                var dragPreviewClipId by remember { mutableStateOf<String?>(null) }
                var dragDeltaFrames by remember { mutableLongStateOf(0L) }
                var dragTargetTrackType by remember { mutableStateOf(TrackType.VIDEO) }
                var dragTargetTrackIndex by remember { mutableIntStateOf(1) }
                val currentReportDropLayout by rememberUpdatedState(onReportDropLayout)

                LaunchedEffect(lowerCanvasBounds, laneSpecsForHeaders, fixedPxPerFrame) {
                    val b = lowerCanvasBounds ?: return@LaunchedEffect
                    currentReportDropLayout(b, laneSpecsForHeaders, fixedPxPerFrame)
                }

                fun hitTestCutLane(pos: Offset, centerX: Float): Pair<CutTimelineLaneSpec, TrackHoverHitResult>? {
                    val tl = currentTimeline ?: return null
                    val lane = currentLanes.firstOrNull { pos.y in it.topPx..(it.topPx + it.heightPx) } ?: return null
                    val trackLocked = tl.tracks.firstOrNull { it.type == lane.trackType && it.index == lane.trackIndex }?.isLocked == true
                    if (trackLocked) return null
                    val laneClips = tl.clips.filter {
                        it.enabled && it.trackType == lane.trackType && it.trackIndex == lane.trackIndex
                    }
                    val timelineLocalX = currentPlayhead * currentFixedPx + (pos.x - centerX)
                    val laneLocalY = pos.y - lane.topPx
                    val rawHit = TimelineEditEngine.hitTestTrackPointerZone(
                        clipsOnTrack = laneClips,
                        trackType = lane.trackType,
                        trackIndex = lane.trackIndex,
                        pointerX = timelineLocalX,
                        pointerY = laneLocalY,
                        laneHeightPx = lane.heightPx,
                        pxPerFrame = currentFixedPx,
                        toolMode = EditToolMode.SELECTION
                    )
                    val useRipple = currentCutRipple && lane.trackType == TrackType.VIDEO && lane.trackIndex == 1
                    val mappedKind = when {
                        useRipple && rawHit.kind == TimelinePointerZoneKind.OUTGOING_RESIZE -> TimelinePointerZoneKind.OUTGOING_RIPPLE
                        useRipple && rawHit.kind == TimelinePointerZoneKind.INCOMING_RESIZE -> TimelinePointerZoneKind.INCOMING_RIPPLE
                        else -> rawHit.kind
                    }
                    return lane to rawHit.copy(kind = mappedKind)
                }

                val cutHoveredPair: Pair<CutTimelineLaneSpec, TrackHoverHitResult>? = remember(
                    cutHoverPos, timeline?.clips, playhead, fixedPxPerFrame, state.cutRippleOn, laneSpecsForHeaders, canvasWidthPx
                ) {
                    val pos = cutHoverPos ?: return@remember null
                    hitTestCutLane(pos, canvasWidthPx * 0.5f)
                }
                val cutHorizontalPointer = remember { PointerIcon(android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW) }
                val cutPointerIcon = when (cutHoveredPair?.second?.kind) {
                    TimelinePointerZoneKind.OUTGOING_RESIZE,
                    TimelinePointerZoneKind.OUTGOING_RIPPLE,
                    TimelinePointerZoneKind.CENTER_ROLL,
                    TimelinePointerZoneKind.INCOMING_RESIZE,
                    TimelinePointerZoneKind.INCOMING_RIPPLE,
                    TimelinePointerZoneKind.FADE_IN_HANDLE,
                    TimelinePointerZoneKind.FADE_OUT_HANDLE -> cutHorizontalPointer
                    TimelinePointerZoneKind.TRANSITION_BADGE -> PointerIcon.Hand
                    else -> PointerIcon.Default
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .onGloballyPositioned { coords ->
                            val b = coords.boundsInRoot()
                            lowerCanvasBounds = b
                            currentReportDropLayout(b, currentLanes, currentFixedPx)
                        }
                        .pointerHoverIcon(cutPointerIcon)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    cutAltDown = ev.keyboardModifiers.isAltPressed
                                    when (ev.type) {
                                        PointerEventType.Exit -> cutHoverPos = null
                                        PointerEventType.Move,
                                        PointerEventType.Enter,
                                        PointerEventType.Press -> {
                                            val ch = ev.changes.firstOrNull()
                                            if (ch != null && ch.position.x.isFinite() && ch.position.y.isFinite()) {
                                                cutHoverPos = ch.position
                                            }
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                        }
                        .desktopContextMenu { clickOffset ->
                            val tl = currentTimeline ?: return@desktopContextMenu
                            if (!clickOffset.x.isFinite() || !clickOffset.y.isFinite()) return@desktopContextMenu
                            contextMenuCursorOffset = clickOffset
                            val laneHit = hitTestCutLane(clickOffset, currentCenterPx)
                            if (laneHit != null && laneHit.second.isEditPointZone) {
                                val ep = laneHit.second.toSelectedEditPoint()
                                if (ep != null) {
                                    controller.updateUi {
                                        it.copy(selectedTimelineClipIds = emptySet(), selectedEditPoint = ep)
                                    }
                                    contextMenuClipId = null
                                    contextMenuGap = null
                                    contextMenuExpanded = true
                                    return@desktopContextMenu
                                }
                            }
                            val clickedFrame = (currentPlayhead + ((clickOffset.x - currentCenterPx) / currentFixedPx)).roundToLong()
                            val safeClickedFrame = clickedFrame.coerceAtLeast(0L)
                            contextMenuClickFrame = safeClickedFrame
                            val hitLane = currentLanes.firstOrNull { clickOffset.y in it.topPx..(it.topPx + it.heightPx) }
                            val hit = if (hitLane != null) {
                                tl.clips.firstOrNull {
                                    it.trackType == hitLane.trackType &&
                                        it.trackIndex == hitLane.trackIndex &&
                                        clickedFrame in it.recordStartFrame until it.recordEndFrame
                                }
                            } else {
                                tl.clips.firstOrNull { clickedFrame in it.recordStartFrame until it.recordEndFrame }
                            }
                            if (hit != null) {
                                val nextSel = if (hit.id in state.selectedTimelineClipIds && state.selectedTimelineClipIds.isNotEmpty()) {
                                    state.selectedTimelineClipIds
                                } else if (currentLinkedSel) {
                                    setOfNotNull(hit.id, hit.linkedClipId)
                                } else {
                                    setOf(hit.id)
                                }
                                controller.updateUi {
                                    it.copy(
                                        selectedTimelineClipIds = nextSel,
                                        selectedEditPoint = null
                                    )
                                }
                                contextMenuClipId = hit.id
                                contextMenuGap = null
                                contextMenuExpanded = true
                            } else {
                                val gapTrackType = hitLane?.trackType ?: TrackType.VIDEO
                                val gapTrackIndex = hitLane?.trackIndex ?: 1
                                val foundGap = TimelineEditEngine.findGapAtFrame(
                                    timeline = tl,
                                    trackType = gapTrackType,
                                    trackIndex = gapTrackIndex,
                                    frame = safeClickedFrame
                                ) ?: SelectedTimelineGap(
                                    trackType = gapTrackType,
                                    trackIndex = gapTrackIndex,
                                    startFrame = safeClickedFrame,
                                    endFrame = safeClickedFrame
                                )
                                controller.updateUi { it.copy(selectedEditPoint = null) }
                                contextMenuClipId = null
                                contextMenuGap = foundGap
                                contextMenuExpanded = true
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val tl = currentTimeline ?: return@detectTapGestures
                                if (!offset.x.isFinite() || !offset.y.isFinite()) return@detectTapGestures
                                val centerX = size.width * 0.5f
                                val laneHit = hitTestCutLane(offset, centerX)
                                if (laneHit != null && laneHit.second.isEditPointZone) {
                                    val rawEp = laneHit.second.toSelectedEditPoint()
                                    if (rawEp != null) {
                                        val ep = rawEp.copy(unlinkedOverride = cutAltDown)
                                        controller.updateUi {
                                            it.copy(
                                                selectedTimelineClipIds = emptySet(),
                                                selectedEditPoint = ep,
                                                unlinkedSelectionOverride = cutAltDown
                                            )
                                        }
                                        return@detectTapGestures
                                    }
                                }
                                val pxPerF = currentFixedPx
                                val clickedFrame = (currentPlayhead + ((offset.x - centerX) / pxPerF)).roundToLong().coerceAtLeast(0L)
                                val hitLane = currentLanes.firstOrNull { offset.y in it.topPx..(it.topPx + it.heightPx) }
                                if (hitLane != null) {
                                    val hitClip = tl.clips.firstOrNull {
                                        it.trackType == hitLane.trackType &&
                                            it.trackIndex == hitLane.trackIndex &&
                                            clickedFrame in it.recordStartFrame until it.recordEndFrame
                                    }
                                    if (hitClip != null) {
                                        val altUnlink = cutAltDown && currentLinkedSel
                                        val sel = if (currentLinkedSel && !cutAltDown) {
                                            setOfNotNull(hitClip.id, hitClip.linkedClipId)
                                        } else setOf(hitClip.id)
                                        controller.updateUi {
                                            it.copy(
                                                selectedTimelineClipIds = sel,
                                                unlinkedSelectionOverride = altUnlink,
                                                selectedEditPoint = null,
                                                selectedTimelineGap = null
                                            )
                                        }
                                        return@detectTapGestures
                                    }
                                    val hitGap = TimelineEditEngine.findGapAtFrame(
                                        timeline = tl,
                                        trackType = hitLane.trackType,
                                        trackIndex = hitLane.trackIndex,
                                        frame = clickedFrame
                                    )
                                    if (hitGap != null) {
                                        controller.updateUi {
                                            it.copy(
                                                selectedTimelineClipIds = emptySet(),
                                                selectedTimelineGap = hitGap,
                                                selectedEditPoint = null,
                                                unlinkedSelectionOverride = false
                                            )
                                        }
                                        controller.seekTimelineFrame(clickedFrame)
                                        return@detectTapGestures
                                    }
                                }
                                controller.updateUi {
                                    it.copy(
                                        selectedTimelineClipIds = emptySet(),
                                        selectedTimelineGap = null,
                                        selectedEditPoint = null,
                                        unlinkedSelectionOverride = false
                                    )
                                }
                                controller.seekTimelineFrame(clickedFrame)
                            }
                        }
                        .pointerInput(Unit) {
                            var gestureMode = 0 // 0 = scrub, 1 = trim/ripple, 2 = move clip, 3 = roll trim, 4 = fade in, 5 = fade out
                            var activeClipId: String? = null
                            var rollIncoming = true
                            var trimOp: TrimOperation? = null
                            var dragEditPoint: SelectedEditPoint? = null
                            var dragLinkedOn = true
                            var startFadeFrames = 0L
                            var totalFadeDxPx = 0f
                            var continuousCutGestureOpen = false
                            var moveInitialStartFrame = 0L
                            var moveInitialTrackType = TrackType.VIDEO
                            var moveInitialTrackIndex = 1
                            var accumDxPx = 0f
                            var dragStartPosY = 0f

                            detectDragGestures(
                                onDragStart = { startPos ->
                                    val tl = currentTimeline
                                    gestureMode = 0
                                    activeClipId = null
                                    trimOp = null
                                    dragEditPoint = null
                                    dragLinkedOn = currentLinkedSel && !cutAltDown
                                    startFadeFrames = 0L
                                    totalFadeDxPx = 0f
                                    continuousCutGestureOpen = false
                                    accumDxPx = 0f
                                    dragStartPosY = startPos.y

                                    if (tl == null || !startPos.x.isFinite() || !startPos.y.isFinite()) return@detectDragGestures
                                    val centerX = size.width * 0.5f
                                    val pxPerF = currentFixedPx
                                    val frameAtCursor = currentPlayhead + ((startPos.x - centerX) / pxPerF)
                                    val laneHit = hitTestCutLane(startPos, centerX)

                                    if (laneHit != null) {
                                        val hitLane = laneHit.first
                                        val zone = laneHit.second
                                        val laneClips = tl.clips.filter {
                                            it.enabled && it.trackType == hitLane.trackType && it.trackIndex == hitLane.trackIndex
                                        }
                                        val hitId = zone.outgoingClipId
                                            ?: zone.incomingClipId
                                            ?: zone.primaryClipId
                                            ?: laneClips.firstOrNull { c ->
                                                frameAtCursor >= c.recordStartFrame && frameAtCursor < c.recordEndFrame
                                            }?.id
                                        val singleUnlinkedSelected = currentState.unlinkedSelectionOverride &&
                                            hitId != null &&
                                            hitId in currentState.selectedTimelineClipIds
                                        dragLinkedOn = currentLinkedSel && !cutAltDown && !singleUnlinkedSelected
                                        dragEditPoint = zone.toSelectedEditPoint()?.copy(
                                            unlinkedOverride = cutAltDown || singleUnlinkedSelected
                                        )
                                        when (zone.kind) {
                                            TimelinePointerZoneKind.FADE_IN_HANDLE,
                                            TimelinePointerZoneKind.FADE_OUT_HANDLE -> {
                                                val fadeClip = zone.primaryClipId?.let { cid -> tl.clips.firstOrNull { it.id == cid } }
                                                    ?: return@detectDragGestures
                                                val fadeUnlinked = currentState.unlinkedSelectionOverride &&
                                                    fadeClip.id in currentState.selectedTimelineClipIds
                                                dragLinkedOn = currentLinkedSel && !cutAltDown && !fadeUnlinked
                                                gestureMode = if (zone.kind == TimelinePointerZoneKind.FADE_IN_HANDLE) 4 else 5
                                                activeClipId = fadeClip.id
                                                startFadeFrames = if (gestureMode == 4) {
                                                    fadeClip.properties.fadeInFrames
                                                } else {
                                                    fadeClip.properties.fadeOutFrames
                                                }
                                                totalFadeDxPx = 0f
                                                val sel = if (dragLinkedOn) {
                                                    setOfNotNull(fadeClip.id, fadeClip.linkedClipId)
                                                } else {
                                                    setOf(fadeClip.id)
                                                }
                                                controller.updateUi {
                                                    it.copy(
                                                        selectedTimelineClipIds = sel,
                                                        unlinkedSelectionOverride = currentState.unlinkedSelectionOverride && !dragLinkedOn,
                                                        selectedEditPoint = null
                                                    )
                                                }
                                                continuousCutGestureOpen = true
                                                controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                                return@detectDragGestures
                                            }
                                            TimelinePointerZoneKind.CENTER_ROLL -> {
                                                gestureMode = 3
                                                if (zone.outgoingClipId != null) {
                                                    activeClipId = zone.outgoingClipId
                                                    rollIncoming = false
                                                } else {
                                                    activeClipId = zone.incomingClipId
                                                    rollIncoming = true
                                                }
                                                dragEditPoint?.let { ep ->
                                                    controller.updateUi { it.copy(selectedTimelineClipIds = emptySet(), selectedEditPoint = ep) }
                                                }
                                                continuousCutGestureOpen = true
                                                controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                                return@detectDragGestures
                                            }
                                            TimelinePointerZoneKind.OUTGOING_RIPPLE -> {
                                                gestureMode = 1
                                                activeClipId = zone.outgoingClipId ?: zone.primaryClipId
                                                trimOp = TrimOperation.RIPPLE_END
                                                dragEditPoint?.let { ep ->
                                                    controller.updateUi { it.copy(selectedTimelineClipIds = emptySet(), selectedEditPoint = ep) }
                                                }
                                                continuousCutGestureOpen = true
                                                controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                                return@detectDragGestures
                                            }
                                            TimelinePointerZoneKind.OUTGOING_RESIZE -> {
                                                gestureMode = 1
                                                activeClipId = zone.outgoingClipId ?: zone.primaryClipId
                                                trimOp = TrimOperation.RESIZE_END
                                                dragEditPoint?.let { ep ->
                                                    controller.updateUi { it.copy(selectedTimelineClipIds = emptySet(), selectedEditPoint = ep) }
                                                }
                                                continuousCutGestureOpen = true
                                                controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                                return@detectDragGestures
                                            }
                                            TimelinePointerZoneKind.INCOMING_RIPPLE -> {
                                                gestureMode = 1
                                                activeClipId = zone.incomingClipId ?: zone.primaryClipId
                                                trimOp = TrimOperation.RIPPLE_START
                                                dragEditPoint?.let { ep ->
                                                    controller.updateUi { it.copy(selectedTimelineClipIds = emptySet(), selectedEditPoint = ep) }
                                                }
                                                continuousCutGestureOpen = true
                                                controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                                return@detectDragGestures
                                            }
                                            TimelinePointerZoneKind.INCOMING_RESIZE -> {
                                                gestureMode = 1
                                                activeClipId = zone.incomingClipId ?: zone.primaryClipId
                                                trimOp = TrimOperation.RESIZE_START
                                                dragEditPoint?.let { ep ->
                                                    controller.updateUi { it.copy(selectedTimelineClipIds = emptySet(), selectedEditPoint = ep) }
                                                }
                                                continuousCutGestureOpen = true
                                                controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                                return@detectDragGestures
                                            }
                                            else -> {
                                                val bodyClip = laneClips.firstOrNull { c ->
                                                    frameAtCursor >= c.recordStartFrame && frameAtCursor < c.recordEndFrame
                                                }
                                                if (bodyClip != null && !bodyClip.positionLocked) {
                                                    val bodyUnlinked = currentState.unlinkedSelectionOverride &&
                                                        bodyClip.id in currentState.selectedTimelineClipIds
                                                    dragLinkedOn = currentLinkedSel && !cutAltDown && !bodyUnlinked
                                                    val sel = if (dragLinkedOn) {
                                                        setOfNotNull(bodyClip.id, bodyClip.linkedClipId)
                                                    } else {
                                                        setOf(bodyClip.id)
                                                    }
                                                    controller.updateUi {
                                                        it.copy(
                                                            selectedTimelineClipIds = sel,
                                                            unlinkedSelectionOverride = currentState.unlinkedSelectionOverride && !dragLinkedOn,
                                                            selectedEditPoint = null
                                                        )
                                                    }
                                                    gestureMode = 2
                                                    activeClipId = bodyClip.id
                                                    moveInitialStartFrame = bodyClip.recordStartFrame
                                                    moveInitialTrackType = bodyClip.trackType
                                                    moveInitialTrackIndex = bodyClip.trackIndex
                                                    dragPreviewClipId = bodyClip.id
                                                    dragDeltaFrames = 0L
                                                    dragTargetTrackType = bodyClip.trackType
                                                    dragTargetTrackIndex = bodyClip.trackIndex
                                                    return@detectDragGestures
                                                }
                                            }
                                        }
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    if (change.position.x.isFinite() && change.position.y.isFinite()) {
                                        cutHoverPos = change.position
                                    }
                                    if (!dragAmount.x.isFinite()) return@detectDragGestures
                                    val pxPerF = currentFixedPx
                                    when (gestureMode) {
                                        4, 5 -> {
                                            val cid = activeClipId ?: return@detectDragGestures
                                            totalFadeDxPx += dragAmount.x
                                            val frameDelta = (totalFadeDxPx / pxPerF).takeIf { it.isFinite() }?.roundToLong() ?: 0L
                                            val isFadeIn = gestureMode == 4
                                            controller.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                                val tl = proj.activeTimeline ?: return@mutateProjectLive proj
                                                val targetClip = tl.clips.firstOrNull { it.id == cid } ?: return@mutateProjectLive proj
                                                val nextFade = if (isFadeIn) {
                                                    val maxIn = (targetClip.durationFrames - targetClip.properties.fadeOutFrames).coerceAtLeast(0L)
                                                    (startFadeFrames + frameDelta).coerceIn(0L, maxIn)
                                                } else {
                                                    val maxOut = (targetClip.durationFrames - targetClip.properties.fadeInFrames).coerceAtLeast(0L)
                                                    (startFadeFrames - frameDelta).coerceIn(0L, maxOut)
                                                }
                                                val updatedTl = tl.copy(
                                                    clips = tl.clips.map { c ->
                                                        if (c.id == cid) {
                                                            val clamped = if (isFadeIn) {
                                                                nextFade.coerceIn(0L, (c.durationFrames - c.properties.fadeOutFrames).coerceAtLeast(0L))
                                                            } else {
                                                                nextFade.coerceIn(0L, (c.durationFrames - c.properties.fadeInFrames).coerceAtLeast(0L))
                                                            }
                                                            c.copy(
                                                                properties = if (isFadeIn) {
                                                                    c.properties.copy(fadeInFrames = clamped)
                                                                } else {
                                                                    c.properties.copy(fadeOutFrames = clamped)
                                                                }
                                                            )
                                                        } else c
                                                    }
                                                )
                                                proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it })
                                            }
                                        }
                                        1, 3 -> {
                                            accumDxPx += dragAmount.x
                                            val wholeFrames = (accumDxPx / pxPerF).toInt()
                                            if (wholeFrames != 0) {
                                                accumDxPx -= wholeFrames * pxPerF
                                                val cid = activeClipId ?: return@detectDragGestures
                                                var movedCut: Long? = null
                                                controller.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                                    val tl = proj.activeTimeline ?: return@mutateProjectLive proj
                                                    val trimmed = if (gestureMode == 3) {
                                                        TimelineEditEngine.rollTrim(
                                                            timeline = tl,
                                                            clipId = cid,
                                                            deltaFrames = wholeFrames.toLong(),
                                                            rollIncomingEdge = rollIncoming,
                                                            trimLinked = dragLinkedOn
                                                        )
                                                    } else {
                                                        val op = trimOp ?: return@mutateProjectLive proj
                                                        TimelineEditEngine.trimClip(
                                                            timeline = tl,
                                                            clipId = cid,
                                                            operation = op,
                                                            deltaFrames = wholeFrames.toLong(),
                                                            trimLinked = dragLinkedOn
                                                        )
                                                    }
                                                    val postClip = trimmed.clips.firstOrNull { it.id == cid }
                                                    if (postClip != null) {
                                                        movedCut = when {
                                                            gestureMode == 3 && rollIncoming -> postClip.recordStartFrame
                                                            gestureMode == 3 && !rollIncoming -> postClip.recordEndFrame
                                                            trimOp == TrimOperation.RIPPLE_START || trimOp == TrimOperation.RESIZE_START -> postClip.recordStartFrame
                                                            else -> postClip.recordEndFrame
                                                        }
                                                    }
                                                    proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) trimmed else it })
                                                }
                                                val cf = movedCut
                                                val ep = dragEditPoint
                                                if (cf != null && ep != null) {
                                                    val nextEp = ep.copy(cutFrame = cf)
                                                    dragEditPoint = nextEp
                                                    controller.updateUi { s ->
                                                        if (s.selectedEditPoint != null) s.copy(selectedEditPoint = nextEp) else s
                                                    }
                                                }
                                            }
                                        }
                                        2 -> {
                                            accumDxPx += dragAmount.x
                                            dragDeltaFrames = (accumDxPx / pxPerF).roundToLong()
                                            val pointerY = change.position.y.takeIf { it.isFinite() } ?: dragStartPosY
                                            val hoveredLane = currentLanes.firstOrNull {
                                                it.trackType == moveInitialTrackType && pointerY in it.topPx..(it.topPx + it.heightPx)
                                            }
                                            val topVideoLane = currentLanes.firstOrNull { it.trackType == TrackType.VIDEO }
                                            dragTargetTrackIndex = when {
                                                hoveredLane != null -> hoveredLane.trackIndex
                                                moveInitialTrackType == TrackType.VIDEO && topVideoLane != null && pointerY < topVideoLane.topPx ->
                                                    max(2, topVideoLane.trackIndex)
                                                else -> moveInitialTrackIndex
                                            }
                                        }
                                        else -> {
                                            accumDxPx += dragAmount.x
                                            val wholeFrames = (accumDxPx / pxPerF).toInt()
                                            if (wholeFrames != 0) {
                                                accumDxPx -= wholeFrames * pxPerF
                                                val nextF = (currentPlayhead - wholeFrames).coerceAtLeast(0L)
                                                controller.seekTimelineFrame(nextF)
                                            }
                                        }
                                    }
                                },
                                onDragEnd = {
                                    if (continuousCutGestureOpen) {
                                        continuousCutGestureOpen = false
                                        val endLabel = when (gestureMode) {
                                            4, 5 -> "Adjusted Clip Fade"
                                            3 -> "Roll Trim on Cut Timeline"
                                            else -> "Trimmed Clip on Cut Timeline"
                                        }
                                        controller.endContinuousProjectGesture(endLabel)
                                    } else if (gestureMode == 2) {
                                        val cid = activeClipId
                                        val deltaF = dragDeltaFrames
                                        val targetTrackIdx = dragTargetTrackIndex
                                        val targetStart = (moveInitialStartFrame + deltaF).coerceAtLeast(0L)
                                        if (cid != null && (deltaF != 0L || targetTrackIdx != moveInitialTrackIndex)) {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Reordered clip on Cut Timeline") { proj ->
                                                val tl = proj.activeTimeline ?: return@mutateProject proj
                                                val dragged = tl.clips.firstOrNull { it.id == cid }
                                                val linkedVideo = if (moveInitialTrackType == TrackType.AUDIO && dragLinkedOn) {
                                                    dragged?.linkedClipId?.let { lid -> tl.clips.firstOrNull { it.id == lid && it.trackType == TrackType.VIDEO } }
                                                } else null
                                                val usePrimaryRippleReorder = currentCutRipple &&
                                                    dragLinkedOn &&
                                                    targetTrackIdx == 1 &&
                                                    moveInitialTrackIndex == 1
                                                val updated = when {
                                                    usePrimaryRippleReorder && moveInitialTrackType == TrackType.VIDEO ->
                                                        TimelineEditEngine.reorderClipRippleOnCutTimeline(
                                                            timeline = tl,
                                                            clipId = cid,
                                                            targetRecordFrame = targetStart,
                                                            targetVideoTrackIndex = 1
                                                        )
                                                    usePrimaryRippleReorder && linkedVideo != null && linkedVideo.trackIndex == 1 ->
                                                        TimelineEditEngine.reorderClipRippleOnCutTimeline(
                                                            timeline = tl,
                                                            clipId = linkedVideo.id,
                                                            targetRecordFrame = targetStart,
                                                            targetVideoTrackIndex = 1
                                                        )
                                                    else -> TimelineEditEngine.moveClip(
                                                        timeline = tl,
                                                        clipId = cid,
                                                        newStartFrame = targetStart,
                                                        newTrackIndex = targetTrackIdx,
                                                        moveLinked = dragLinkedOn
                                                    )
                                                }
                                                proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                            }
                                        }
                                    }
                                    gestureMode = 0
                                    activeClipId = null
                                    dragPreviewClipId = null
                                    dragDeltaFrames = 0L
                                },
                                onDragCancel = {
                                    if (continuousCutGestureOpen) {
                                        continuousCutGestureOpen = false
                                        controller.endContinuousProjectGesture("Trimmed Clip on Cut Timeline")
                                    }
                                    gestureMode = 0
                                    activeClipId = null
                                    dragPreviewClipId = null
                                    dragDeltaFrames = 0L
                                }
                            )
                        }
                ) {
                    // Delegate pure DrawScope rendering to CutDetailTimelineCanvasAndMenus.kt — Canvas描画パスを drawCutDetailTimelineCanvas へ委譲
                    drawCutDetailTimelineCanvas(
                        state = state,
                        timeline = timeline,
                        playhead = playhead,
                        fps = fps,
                        smartIndicatorFrame = smartIndicatorFrame,
                        fixedPxPerFrame = fixedPxPerFrame,
                        density = density,
                        textMeasurer = textMeasurer,
                        mediaMap = mediaMap,
                        proxiesDisabledGlobally = proxiesDisabledGlobally,
                        renderCacheMode = renderCacheMode,
                        cutHoverPos = cutHoverPos,
                        cutHoveredPair = cutHoveredPair,
                        dragPreviewClipId = dragPreviewClipId,
                        dragDeltaFrames = dragDeltaFrames,
                        dragTargetTrackType = dragTargetTrackType,
                        dragTargetTrackIndex = dragTargetTrackIndex,
                        computeTrackLanes = ::computeTrackLanes,
                        getSliceThumbForClip = ::getSliceThumbForClip
                    )
                }

                // Cursor-anchored Detail Timeline Context Menu & New Compound Clip modal — 詳細タイムライン右クリックメニュー＆複合クリップ作成ダイアログ
                CutDetailTimelineContextMenu(
                    state = state,
                    controller = controller,
                    timeline = timeline,
                    playhead = playhead,
                    fps = fps,
                    mediaMap = mediaMap,
                    contextMenuExpanded = contextMenuExpanded,
                    contextMenuCursorOffset = contextMenuCursorOffset,
                    contextMenuClipId = contextMenuClipId,
                    contextMenuGap = contextMenuGap,
                    contextMenuClickFrame = contextMenuClickFrame,
                    showNewCompoundDialog = showNewCompoundDialog,
                    compoundClipNameDraft = compoundClipNameDraft,
                    onDismissContextMenu = { contextMenuExpanded = false },
                    onShowNewCompoundDialogChange = { showNewCompoundDialog = it },
                    onCompoundClipNameDraftChange = { compoundClipNameDraft = it }
                )
            }
        }
    }
}
