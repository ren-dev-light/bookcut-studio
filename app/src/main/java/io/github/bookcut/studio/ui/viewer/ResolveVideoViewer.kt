/**
 * BookCut Studio — Shared Cinema/Source/Program Frame Viewport & Decode Cache (`ui.viewer`).
 *
 * Provides the core video viewport (`ResolveFrameViewport`), zoom preset dropdown (`ResolveViewerZoomDropdown`),
 * trim HUD state model (`ViewerTrimHudInfo`), and crash-hardened LRU frame cache (`ResolveMediaFrameCache`)
 * shared across Cut, Edit, Media, Fairlight, and Deliver pages. Strictly enforces the Source Viewer
 * invariant (raw ungraded source decode) vs Program Viewer pipeline (VFX -> Color -> OpenFX -> Spatial
 * Transform -> Transitions -> crisp native-DPI Subtitle, Safe Area, Burn-In & interactive overlays).
 *
 * 日本語:
 * BookCut Studio 全ページ共通のソース／プログラム映像ビューポート＆フレームキャッシュ（`ui.viewer`）。
 * ズームプリセット選択、トリム HUD モデル、LRU フレームデコードキャッシュ（`ResolveMediaFrameCache`）、
 * および `ResolveFrameViewport` 本体を提供します。ソースビューア時は未加工ソース映像を表示し、
 * プログラムビューア時は VFX・カラー・OpenFX・空間変形・トランジション合成に加え、ネイティブ解像度の字幕
 * （背景不透明度 `<= 0.005f` 時の完全透過ゲート対応）・セーフエリア・データバーンインを高精細に重畳描画します。
 */
package io.github.bookcut.studio.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveContextMenuEntry
import io.github.bookcut.studio.core.ui.ResolveCursorContextMenu
import io.github.bookcut.studio.core.ui.desktopContextMenu
import io.github.bookcut.studio.core.ui.resolveViewportGestures
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val VIEWER_ZOOM_PRESETS = listOf("Fit", "25%", "50%", "100%", "200%", "400%")

/**
 * Minimal immutable snapshot of workspace viewer preferences used to avoid unnecessary recompositions.
 * 日本語: 不要な再コンポーズを抑止するためのビューア表示設定スライス（解像度・プロキシ・セーフエリア・バイパス状態）。
 */
internal data class ViewerWorkspaceSlice(
    val activeProjectId: String,
    val timelinePlaybackResolution: TimelinePlaybackResolution,
    val useOptimizedMediaIfAvailable: Boolean,
    val renderCacheRevision: Long,
    val safeAreaEnabled: Boolean,
    val bypassColorAndFusion: Boolean,
    val actionSafeAreaPercent: Float = 93f,
    val titleSafeAreaPercent: Float = 90f
)

/**
 * Multi-Frame Trim / Roll / Slip / Slide HUD payload rendered directly inside [ResolveFrameViewport]
 * during active trim gestures on the Edit / Cut timeline.
 *
 * 日本語: Edit／Cut タイムラインでトリム・ロール・スリップ・スライド操作中に [ResolveFrameViewport] 内へ表示されるマルチフレーム HUD 情報です。
 */
data class ViewerTrimHudInfo(
    val modeLabel: String, // "Roll Trim", "Slip Clip", "Slide Clip", "Ripple Trim"
    val deltaFrames: Long = 0L,
    val prevClipItem: MediaPoolItem? = null,
    val prevClipName: String? = null,
    val prevClipFrame: Long = 0L,
    val prevClipLabel: String = "Out A",
    val clipInItem: MediaPoolItem? = null,
    val clipInName: String? = null,
    val clipInFrame: Long = 0L,
    val clipInLabel: String = "Clip In",
    val clipOutItem: MediaPoolItem? = null,
    val clipOutName: String? = null,
    val clipOutFrame: Long = 0L,
    val clipOutLabel: String = "Clip Out",
    val nextClipItem: MediaPoolItem? = null,
    val nextClipName: String? = null,
    val nextClipFrame: Long = 0L,
    val nextClipLabel: String = "In B",
    val isFourUp: Boolean = true
)

/**
 * Reusable Viewer Zoom dropdown pill (`Fit`, `25%`, `50%`, `100%`, `200%`, `400%`).
 *
 * 日本語: ビューア共通のズーム倍率選択ドロップダウンピル（`Fit`、`25%`、`50%`、`100%`、`200%`、`400%`）です。
 */
@Composable
fun ResolveViewerZoomDropdown(
    currentPreset: String,
    onSelectPreset: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .height(20.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ResolveColors.InputFieldBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                .clickable { expanded = true }
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = currentPreset,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextPrimary
            )
            Icon(
                imageVector = Icons.Default.ArrowDropDown,
                contentDescription = "Viewer Zoom",
                tint = ResolveColors.TextMuted,
                modifier = Modifier.size(12.dp)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
        ) {
            VIEWER_ZOOM_PRESETS.forEach { preset ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = preset,
                            fontSize = 11.sp,
                            color = if (preset == currentPreset) ResolveColors.CoralRed else ResolveColors.TextPrimary
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelectPreset(preset)
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * Shared frame decoding facade delegating to [RealMediaDecoder] so all pages share a single
 * crash-hardened LRU cache and zero-copy ContentResolver / MediaCodec decoder.
 *
 * 日本語: 全ページで単一の LRU キャッシュおよび [RealMediaDecoder] を共有するフレームデコードファサードです。
 */
object ResolveMediaFrameCache {
    fun decodeOrProcedural(
        context: Context,
        filePathOrUri: String,
        mediaType: MediaItemType,
        patternId: String,
        width: Int,
        height: Int,
        frameIndex: Long,
        fps: Double,
        scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
        precision: DecodePrecision = DecodePrecision.FAST_SCRUB
    ): IntArray {
        val w = width.coerceAtLeast(16)
        val h = height.coerceAtLeast(16)
        val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val tempItem = MediaPoolItem(
            id = filePathOrUri.ifBlank { patternId.ifBlank { "proc_item" } },
            name = filePathOrUri.substringAfterLast('/'),
            filePathOrUri = filePathOrUri,
            type = mediaType,
            width = w,
            height = h,
            fps = safeFps,
            proceduralPatternId = if (filePathOrUri.isBlank()) patternId else ""
        )
        return RealMediaDecoder.decodeFramePixels(
            context = context,
            item = tempItem,
            frameIndex = frameIndex.coerceAtLeast(0L),
            width = w,
            height = h,
            scalingPreset = scalingPreset,
            precision = precision
        )
    }
}

/**
 * Shared Video/Source/Program Frame Viewport (`#1A1A1A` surround).
 *
 * Strictly enforces **Source Viewer Invariant**:
 * - When [isSourceViewer] is `true`, NEVER evaluates VFX compositions or Color grades!
 * - When [isSourceViewer] is `false`, delegates to [TimelineFrameCompositor] (`FusionFlowEngine` ->
 *   `ColorGradingEngine` -> OpenFX -> spatial Transform / Dynamic Zoom / Cropping / 32-mode Composite / Transitions
 *   + Timeline Post-Clip Grade + Split-Screen Wipe), plus crisp native-DPI Subtitle, Safe Area, Annotation & Data Burn-In overlays!
 *
 * 日本語: 全ページ共通のソース／プログラム映像フレームビューポート（`#1A1A1A` サラウンド背景）。
 * [isSourceViewer] が `true` の場合は VFX やカラーグレードを一切適用せず未加工ソースを描画し、`false` の場合は
 * [TimelineFrameCompositor] による合成映像と字幕・セーフエリア・アノテーション・データバーンインを高精細に表示します。
 */
@Composable
fun ResolveFrameViewport(
    project: ResolveProject,
    modifier: Modifier = Modifier,
    isSourceViewer: Boolean = false,
    sourceMediaItem: MediaPoolItem? = null,
    timeline: TimelineModel? = project.activeTimeline,
    frameIndex: Long = if (isSourceViewer) 0L else (timeline?.playheadFrame ?: 0L),
    bypassColorAndFusion: Boolean = false,
    splitScreenWipe: Boolean = false,
    splitScreenPosition: Float = 0.5f,
    highlightMatteNodeId: String? = null,
    showTransformOverlay: Boolean = false,
    showCropOverlay: Boolean = false,
    showDynamicZoomOverlay: Boolean = false,
    showPowerWindowOverlay: Boolean = false,
    showSafeAreaGuides: Boolean = false,
    selectedClipId: String? = null,
    activePowerWindow: PowerWindowSpec? = null,
    onUpdateClipProperties: ((clipId: String, (TimelineClipProperties) -> TimelineClipProperties) -> Unit)? = null,
    onUpdatePowerWindow: ((PowerWindowSpec) -> Unit)? = null,
    onSplitWipeChanged: ((Float) -> Unit)? = null,
    customLuts: Map<String, CubeLut3D> = BuiltInLuts.catalog,
    isPlaying: Boolean = false,
    // Extended Viewer Zoom, Trim 4-Up HUD, Multicam Grid, Safe Area & Annotation Overlays
    viewerZoomPreset: String = "Fit",
    viewerZoomResetSignal: Long = 0L,
    onSelectZoomPreset: ((String) -> Unit)? = null,
    showZoomDropdownBadge: Boolean = false,
    trimHudInfo: ViewerTrimHudInfo? = null,
    editSourceViewerMode: String = "Clip",
    activeMulticamAngle: Int = 0,
    multicamGridLayout: String = "Default",
    multicamGridPage: Int = 0,
    onSelectMulticamAngle: ((Int) -> Unit)? = null,
    onSelectMulticamAngleWithMode: ((angleIndex: Int, switchOnlyWithoutCut: Boolean) -> Unit)? = null,
    showActionSafe: Boolean = true,
    showTitleSafe: Boolean = true,
    showCenterCrosshair: Boolean = true,
    safeAreaAspectOverlay: Float = 0f,
    showAnnotationOverlay: Boolean = false,
    annotations: List<ViewerAnnotationStroke> = emptyList(),
    onAddAnnotationStroke: ((ViewerAnnotationStroke) -> Unit)? = null,
    onClearAnnotations: (() -> Unit)? = null,
    controller: ResolveController? = ResolveViewModelImpl.activeController,
    playbackResolutionOverride: TimelinePlaybackResolution? = null,
    useOptimizedMediaOverride: Boolean? = null
) {
    val context = LocalContext.current
    val settings = project.settings
    val safeSplitPos = splitScreenPosition.takeIf { it.isFinite() }?.coerceIn(0.05f, 0.95f) ?: 0.5f

    val wsSlice: ViewerWorkspaceSlice? = if (controller != null) {
        val sliceFlow = remember(controller) {
            controller.uiState.map { s ->
                ViewerWorkspaceSlice(
                    activeProjectId = s.activeProject.id,
                    timelinePlaybackResolution = s.timelinePlaybackResolution,
                    useOptimizedMediaIfAvailable = s.useOptimizedMediaIfAvailable,
                    renderCacheRevision = s.renderCacheRevision,
                    safeAreaEnabled = s.safeAreaEnabled,
                    bypassColorAndFusion = s.bypassColorAndFusion,
                    actionSafeAreaPercent = s.userPreferences.actionSafeAreaPercent,
                    titleSafeAreaPercent = s.userPreferences.titleSafeAreaPercent
                )
            }.distinctUntilChanged()
        }
        val initialSlice = remember(controller) {
            val s = controller.uiState.value
            ViewerWorkspaceSlice(
                activeProjectId = s.activeProject.id,
                timelinePlaybackResolution = s.timelinePlaybackResolution,
                useOptimizedMediaIfAvailable = s.useOptimizedMediaIfAvailable,
                renderCacheRevision = s.renderCacheRevision,
                safeAreaEnabled = s.safeAreaEnabled,
                bypassColorAndFusion = s.bypassColorAndFusion,
                actionSafeAreaPercent = s.userPreferences.actionSafeAreaPercent,
                titleSafeAreaPercent = s.userPreferences.titleSafeAreaPercent
            )
        }
        sliceFlow.collectAsState(initial = initialSlice).value.takeIf { it.activeProjectId == project.id }
    } else null
    val boundController: ResolveController? = if (wsSlice != null) controller else null
    val effectivePlaybackResolution: TimelinePlaybackResolution = playbackResolutionOverride
        ?: wsSlice?.timelinePlaybackResolution
        ?: TimelinePlaybackResolution.FULL
    val effectiveProxyHandlingMode: ProxyHandlingMode = settings.proxyHandlingModeEnum
    val effectiveUseOptimizedMedia: Boolean = useOptimizedMediaOverride
        ?: wsSlice?.useOptimizedMediaIfAvailable
        ?: true
    val effectiveRenderCacheRevision: Long = wsSlice?.renderCacheRevision ?: 0L

    var localSafeAreaOverride by remember { mutableStateOf<Boolean?>(null) }
    var localBypassOverride by remember { mutableStateOf<Boolean?>(null) }
    val effectiveShowSafeArea: Boolean = localSafeAreaOverride
        ?: (showSafeAreaGuides || wsSlice?.safeAreaEnabled == true)
    val effectiveBypassColorAndFusion: Boolean = if (isSourceViewer) {
        false
    } else {
        localBypassOverride ?: (bypassColorAndFusion || wsSlice?.bypassColorAndFusion == true)
    }

    var contextMenuExpanded by remember { mutableStateOf(false) }
    var contextMenuOffsetPx by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(project.mediaPool) {
        RealMediaDecoder.registerMediaPoolItems(project.mediaPool)
    }

    val resW = remember(isSourceViewer, sourceMediaItem, timeline?.useCustomSettings, timeline?.customWidth, settings.timelineResolutionWidth) {
        when {
            isSourceViewer && sourceMediaItem != null && sourceMediaItem.width > 0 -> sourceMediaItem.width
            timeline?.useCustomSettings == true -> timeline.customWidth
            else -> settings.timelineResolutionWidth
        }.coerceAtLeast(64)
    }
    val resH = remember(isSourceViewer, sourceMediaItem, timeline?.useCustomSettings, timeline?.customHeight, settings.timelineResolutionHeight) {
        when {
            isSourceViewer && sourceMediaItem != null && sourceMediaItem.height > 0 -> sourceMediaItem.height
            timeline?.useCustomSettings == true -> timeline.customHeight
            else -> settings.timelineResolutionHeight
        }.coerceAtLeast(64)
    }
    val targetAspect = remember(resW, resH) {
        (resW.toFloat() / resH.coerceAtLeast(1).toFloat()).takeIf { it.isFinite() && it > 0.01f } ?: 1.777f
    }
    val density = LocalDensity.current

    val activeSubtitleClips: List<TimelineClip> = remember(isSourceViewer, timeline?.tracks, timeline?.clips, frameIndex) {
        if (isSourceViewer || timeline == null) return@remember emptyList()
        val subtitleTracks = timeline.tracks.filter { it.type == TrackType.SUBTITLE }
        val enabledStIndices = subtitleTracks.filter { it.isEnabled }.map { it.index }.toSet()
        if (subtitleTracks.isNotEmpty() && enabledStIndices.isEmpty()) return@remember emptyList()
        timeline.clips.filter { clip ->
            clip.trackType == TrackType.SUBTITLE &&
                (subtitleTracks.isEmpty() || clip.trackIndex in enabledStIndices) &&
                clip.enabled &&
                frameIndex in clip.recordStartFrame until clip.recordEndFrame &&
                (clip.properties.textContent.isNotBlank() || clip.name.isNotBlank())
        }.sortedBy { it.trackIndex }
    }

    val visiblePlayheadClip: TimelineClip? = remember(isSourceViewer, timeline?.tracks, timeline?.clips, frameIndex) {
        if (isSourceViewer || timeline == null) return@remember null
        val disabledVTracks = timeline.tracks
            .filter { it.type == TrackType.VIDEO && !it.isEnabled }
            .map { it.index }
            .toSet()
        timeline.clips
            .filter {
                it.trackType == TrackType.VIDEO &&
                    it.enabled &&
                    it.trackIndex !in disabledVTracks &&
                    frameIndex in it.recordStartFrame until it.recordEndFrame
            }
            .maxByOrNull { it.trackIndex }
    }

    val activeOverlayClip: TimelineClip? = remember(
        isSourceViewer,
        timeline?.tracks,
        timeline?.clips,
        frameIndex,
        selectedClipId,
        visiblePlayheadClip
    ) {
        if (isSourceViewer || timeline == null) return@remember null
        val disabledVTracks = timeline.tracks
            .filter { it.type == TrackType.VIDEO && !it.isEnabled }
            .map { it.index }
            .toSet()
        val selectedAtPlayhead = if (selectedClipId != null) {
            timeline.clips.firstOrNull {
                it.id == selectedClipId &&
                    it.trackType == TrackType.VIDEO &&
                    it.enabled &&
                    it.trackIndex !in disabledVTracks &&
                    frameIndex in it.recordStartFrame until it.recordEndFrame
            }
        } else null
        selectedAtPlayhead ?: visiblePlayheadClip
    }

    val hasAnyClipMarkers = remember(timeline?.clips) {
        timeline?.clips?.any { it.markers.isNotEmpty() } == true
    }

    // Collect active timeline + clip marker annotations at frameIndex
    val markerAnnotations: List<ViewerAnnotationStroke> = remember(
        isSourceViewer,
        timeline?.markers,
        timeline?.clips,
        hasAnyClipMarkers,
        frameIndex,
        annotations
    ) {
        if (isSourceViewer) {
            annotations
        } else if (annotations.isEmpty() && timeline?.markers.isNullOrEmpty() && !hasAnyClipMarkers) {
            emptyList()
        } else {
            val out = ArrayList<ViewerAnnotationStroke>(annotations)
            timeline?.markers?.forEach { m ->
                if (frameIndex in m.frameId until (m.frameId + m.durationFrames.coerceAtLeast(1L))) {
                    out.addAll(m.annotations)
                }
            }
            if (hasAnyClipMarkers) {
                timeline?.clips?.forEach { c ->
                    if (c.enabled && c.markers.isNotEmpty() && frameIndex in c.recordStartFrame until c.recordEndFrame) {
                        val local = frameIndex - c.recordStartFrame
                        c.markers.forEach { m ->
                            if (local in m.frameId until (m.frameId + m.durationFrames.coerceAtLeast(1L))) {
                                out.addAll(m.annotations)
                            }
                        }
                    }
                }
            }
            out
        }
    }

    var viewportZoom by remember { mutableFloatStateOf(1f) }
    var viewportPanX by remember { mutableFloatStateOf(0f) }
    var viewportPanY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(viewerZoomPreset, viewerZoomResetSignal) {
        val presetScale = when (viewerZoomPreset.trim()) {
            "25%" -> 0.25f
            "50%" -> 0.50f
            "100%" -> 1.00f
            "200%" -> 2.00f
            "400%" -> 4.00f
            else -> 1.00f
        }
        viewportZoom = presetScale
        if (viewerZoomPreset == "Fit" || abs(presetScale - 1f) < 0.01f) {
            viewportPanX = 0f
            viewportPanY = 0f
        }
    }

    val interactiveOverlayActive = (!isSourceViewer && activeOverlayClip != null &&
        (showTransformOverlay || showCropOverlay || showDynamicZoomOverlay)) ||
        (!isSourceViewer && showPowerWindowOverlay && activePowerWindow?.enabled == true) ||
        (!isSourceViewer && splitScreenWipe && onSplitWipeChanged != null) ||
        showAnnotationOverlay

    fun applyZoomPreset(preset: String, scale: Float) {
        viewportZoom = scale
        if (preset == "Fit" || abs(scale - 1f) < 0.02f) {
            viewportPanX = 0f
            viewportPanY = 0f
        }
        if (onSelectZoomPreset != null) {
            onSelectZoomPreset.invoke(preset)
        } else {
            boundController?.updateUi {
                it.copy(
                    viewerZoomPreset = preset,
                    viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                )
            }
        }
    }

    fun ensureViewerFocusForContextAction() {
        val st = boundController?.uiState?.value?.takeIf { it.activeProject.id == project.id } ?: return
        if (st.currentPage == ResolvePage.EDIT) {
            val desired = if (isSourceViewer) "Source" else "Timeline"
            if (st.activeEditViewer != desired) {
                boundController.updateUi { it.copy(activeEditViewer = desired) }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .background(ResolveColors.ViewerSurround)
            .clipToBounds()
            .desktopContextMenu { offsetPx ->
                contextMenuOffsetPx = offsetPx
                contextMenuExpanded = true
            }
            .then(
                if (!interactiveOverlayActive) {
                    Modifier.resolveViewportGestures(
                        onCursorAnchoredZoom = { factor, _ ->
                            val safeFactor = factor.takeIf { it.isFinite() && it > 0f } ?: 1f
                            val nextZoom = (viewportZoom * safeFactor).coerceIn(0.25f, 8.0f)
                            viewportZoom = nextZoom
                            if (abs(nextZoom - 1f) < 0.03f) {
                                viewportPanX = 0f
                                viewportPanY = 0f
                            }
                        },
                        onPanPx = { dx, dy ->
                            if (viewportZoom > 1.01f || viewportZoom < 0.99f) {
                                val safeDx = dx.takeIf { it.isFinite() } ?: 0f
                                val safeDy = dy.takeIf { it.isFinite() } ?: 0f
                                viewportPanX = (viewportPanX + safeDx).coerceIn(-2400f, 2400f)
                                viewportPanY = (viewportPanY + safeDy).coerceIn(-2400f, 2400f)
                            }
                        }
                    )
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        if (maxWidth <= 2.dp || maxHeight <= 2.dp || !maxWidth.value.isFinite() || !maxHeight.value.isFinite()) {
            return@BoxWithConstraints
        }

        // Source Viewer Multicam 1x2 / 2x2 / 3x3 / 4x4 Angle Grid Mode
        if (isSourceViewer && editSourceViewerMode.equals("Multicam", ignoreCase = true)) {
            ViewerMulticamAngleGrid(
                project = project,
                sourceMediaItem = sourceMediaItem,
                frameIndex = frameIndex,
                activeAngleIndex = activeMulticamAngle,
                isPlaying = isPlaying,
                multicamGridLayout = multicamGridLayout,
                multicamGridPage = multicamGridPage,
                onSelectAngle = onSelectMulticamAngle,
                onSelectAngleWithMode = onSelectMulticamAngleWithMode
            )
            return@BoxWithConstraints
        }

        // Source Viewer Audio Waveform Mode
        if (isSourceViewer && editSourceViewerMode.equals("Audio", ignoreCase = true)) {
            ViewerSourceAudioWaveformView(
                sourceMediaItem = sourceMediaItem,
                frameIndex = frameIndex
            )
            return@BoxWithConstraints
        }

        // Active 4-Up / 2-Up Trim, Roll, Slip & Slide HUD Mode
        if (!isSourceViewer && trimHudInfo != null) {
            ViewerMultiFrameTrimHud(
                project = project,
                timeline = timeline,
                hud = trimHudInfo
            )
            return@BoxWithConstraints
        }

        val availW = maxWidth
        val availH = maxHeight
        val containerAspect = if (availH > 0.dp) (availW / availH).takeIf { it.isFinite() && it > 0f } ?: 1.777f else 1.777f
        val (frameBoxW, frameBoxH) = if (containerAspect > targetAspect) {
            (availH * targetAspect) to availH
        } else {
            availW to (availW / targetAspect)
        }

        val rawVpMaxPx = with(density) { max(frameBoxW.roundToPx(), frameBoxH.roundToPx()) }.coerceIn(320, 3840)
        val quantizedVpMaxPx = (((rawVpMaxPx + 127) / 128) * 128).coerceIn(640, 1920)
        val nativeMaxEdge = max(resW, resH).coerceIn(128, 3840)

        val isZoomedAtLeast100 = viewerZoomPreset in setOf("100%", "200%", "400%") || viewportZoom >= 1.01f
        val pbScale = effectivePlaybackResolution.scaleFactor.coerceIn(0.25f, 1.0f)
        val playbackEdge = when (effectivePlaybackResolution) {
            TimelinePlaybackResolution.FULL -> 960
            TimelinePlaybackResolution.HALF -> 640
            TimelinePlaybackResolution.QUARTER -> 426
        }
        val fullLiveMaxEdge = min(nativeMaxEdge, playbackEdge)
        val fullPausedMaxEdge = if (isZoomedAtLeast100) {
            min(nativeMaxEdge, 3840)
        } else {
            min(nativeMaxEdge, max(quantizedVpMaxPx, 1920))
        }

        val (liveW, liveH) = remember(resW, resH, fullLiveMaxEdge) {
            computeAspectEvenDimensions(resW, resH, fullLiveMaxEdge)
        }
        val (pausedW, pausedH) = remember(resW, resH, fullPausedMaxEdge, pbScale) {
            val (bw, bh) = computeAspectEvenDimensions(resW, resH, fullPausedMaxEdge)
            if (pbScale >= 0.99f) {
                bw to bh
            } else {
                (((bw * pbScale).roundToInt().coerceAtLeast(64)) and 0xFFFE) to
                    (((bh * pbScale).roundToInt().coerceAtLeast(36)) and 0xFFFE)
            }
        }

        val hasRealMediaFile = remember(isSourceViewer, sourceMediaItem, timeline?.clips, frameIndex, project.mediaPool) {
            if (isSourceViewer) {
                sourceMediaItem != null && (sourceMediaItem.filePathOrUri.isNotBlank() || sourceMediaItem.parentMediaId != null)
            } else {
                timeline?.clips?.any { c ->
                    if (c.trackType != TrackType.VIDEO || !c.enabled || frameIndex !in c.recordStartFrame until c.recordEndFrame) {
                        false
                    } else {
                        val m = c.mediaPoolItemId?.let { id -> project.mediaPool.firstOrNull { it.id == id } }
                        m != null && (m.filePathOrUri.isNotBlank() || m.parentMediaId != null)
                    }
                } == true
            }
        }

        val reusableBitmaps = remember(isSourceViewer) { arrayOfNulls<Bitmap>(2) }
        val reusablePausedHolder = remember(isSourceViewer) { arrayOfNulls<Bitmap>(1) }
        var frameSeq by remember(isSourceViewer) { mutableIntStateOf(0) }
        var displayedBitmap by remember(isSourceViewer) { mutableStateOf<ImageBitmap?>(null) }
        val suppressDynamicZoom = !isSourceViewer && showDynamicZoomOverlay && !isPlaying

        val latestReqState = rememberUpdatedState(
            ViewerRenderRequest(
                project = project,
                isSourceViewer = isSourceViewer,
                sourceMediaItem = sourceMediaItem,
                timeline = timeline,
                frameIndex = frameIndex,
                isPlaying = isPlaying,
                bypassColorAndFusion = effectiveBypassColorAndFusion,
                splitScreenWipe = splitScreenWipe,
                safeSplitPos = safeSplitPos,
                highlightMatteNodeId = highlightMatteNodeId,
                customLuts = customLuts,
                liveW = liveW,
                liveH = liveH,
                pausedW = pausedW,
                pausedH = pausedH,
                proxyHandlingMode = effectiveProxyHandlingMode,
                useOptimizedMedia = effectiveUseOptimizedMedia,
                renderCacheRevision = effectiveRenderCacheRevision,
                suppressDynamicZoom = suppressDynamicZoom
            )
        )

        val renderSignal = remember(isSourceViewer) { Channel<Unit>(Channel.CONFLATED) }

        LaunchedEffect(
            if (isSourceViewer) project.mediaPool else project,
            if (isSourceViewer) project.photoAlbums else null,
            if (isSourceViewer) project.settings else null,
            isSourceViewer,
            sourceMediaItem,
            if (isSourceViewer) null else timeline,
            frameIndex,
            isPlaying,
            effectiveBypassColorAndFusion,
            splitScreenWipe,
            safeSplitPos,
            highlightMatteNodeId,
            customLuts,
            liveW,
            liveH,
            pausedW,
            pausedH,
            effectiveProxyHandlingMode,
            effectiveUseOptimizedMedia,
            effectiveRenderCacheRevision,
            suppressDynamicZoom
        ) {
            renderSignal.trySend(Unit)
        }

        LaunchedEffect(isSourceViewer) {
            var lastRenderedSignature: Any? = null
            var frontBufIdx = 0
            val prefetchChannel = Channel<ViewerRenderRequest>(Channel.CONFLATED)
            val prefetchWorker = launch(Dispatchers.IO) {
                var lastPrewarmedCutClipId: String? = null
                for (preReq in prefetchChannel) {
                    if (!isActive) break
                    lastPrewarmedCutClipId = prefetchUpcomingPlaybackFrames(
                        context = context,
                        req = preReq,
                        lastPrewarmedCutClipId = lastPrewarmedCutClipId
                    )
                }
            }
            try {
                for (sig in renderSignal) {
                    if (!isActive) break
                    val req = latestReqState.value
                    val fastSig = listOf(
                        req.project.modifiedAtEpochMs,
                        req.isSourceViewer,
                        req.sourceMediaItem?.id,
                        req.timeline?.id,
                        req.timeline?.clips,
                        req.timeline?.tracks,
                        req.frameIndex,
                        req.isPlaying,
                        req.bypassColorAndFusion,
                        req.splitScreenWipe,
                        req.safeSplitPos,
                        req.highlightMatteNodeId,
                        req.customLuts.size,
                        req.liveW,
                        req.liveH,
                        req.pausedW,
                        req.pausedH,
                        req.proxyHandlingMode,
                        req.useOptimizedMedia,
                        req.renderCacheRevision,
                        req.suppressDynamicZoom
                    )
                    if (fastSig != lastRenderedSignature || displayedBitmap == null) {
                        val livePrecision = if (req.isPlaying) {
                            DecodePrecision.PLAYBACK_STREAM
                        } else {
                            DecodePrecision.FAST_SCRUB
                        }
                        val backBufIdx = 1 - frontBufIdx
                        val bmp = withContext(Dispatchers.Default) {
                            renderViewerIntoReusableBitmap(
                                context = context,
                                req = req,
                                targetW = req.liveW,
                                targetH = req.liveH,
                                precision = livePrecision,
                                slotArray = reusableBitmaps,
                                slotIndex = backBufIdx
                            )
                        }
                        frontBufIdx = backBufIdx
                        displayedBitmap = bmp
                        frameSeq++
                        lastRenderedSignature = fastSig
                        if (req.isPlaying && !req.isSourceViewer && req.timeline != null) {
                            prefetchChannel.trySend(req)
                        } else if (!req.isPlaying && !req.isSourceViewer && !req.bypassColorAndFusion) {
                            (boundController as? ResolveViewModelImpl)?.recordRenderedTimelineCacheFrame(
                                project = req.project,
                                timeline = req.timeline,
                                frameIndex = req.frameIndex
                            )
                        }
                    }

                    if (!req.isPlaying && renderSignal.isEmpty) {
                        delay(50L)
                        if (renderSignal.isEmpty && !latestReqState.value.isPlaying && latestReqState.value.frameIndex == req.frameIndex) {
                            val pausedReq = latestReqState.value
                            val fullBmp = withContext(Dispatchers.Default) {
                                renderViewerIntoReusableBitmap(
                                    context = context,
                                    req = pausedReq,
                                    targetW = pausedReq.pausedW,
                                    targetH = pausedReq.pausedH,
                                    precision = DecodePrecision.FRAME_ACCURATE,
                                    slotArray = reusablePausedHolder,
                                    slotIndex = 0
                                )
                            }
                            if (renderSignal.isEmpty && latestReqState.value.frameIndex == pausedReq.frameIndex) {
                                displayedBitmap = fullBmp
                                frameSeq++
                                if (!pausedReq.isSourceViewer && !pausedReq.bypassColorAndFusion) {
                                    (boundController as? ResolveViewModelImpl)?.recordRenderedTimelineCacheFrame(
                                        project = pausedReq.project,
                                        timeline = pausedReq.timeline,
                                        frameIndex = pausedReq.frameIndex
                                    )
                                }
                            }
                        }
                    }
                }
            } finally {
                prefetchChannel.close()
                prefetchWorker.cancel()
            }
        }

        val renderedBitmap: ImageBitmap = displayedBitmap ?: remember(
            isSourceViewer,
            hasRealMediaFile,
            resW,
            resH,
            effectiveProxyHandlingMode,
            effectiveUseOptimizedMedia,
            suppressDynamicZoom
        ) {
            if (!hasRealMediaFile) {
                val (initW, initH) = computeAspectEvenDimensions(resW, resH, 320)
                val px = if (isSourceViewer) {
                    renderSourceViewerPixels(
                        context = context,
                        project = project,
                        sourceMediaItem = sourceMediaItem,
                        frameIndex = frameIndex,
                        w = initW,
                        h = initH,
                        precision = DecodePrecision.FAST_SCRUB,
                        proxyHandlingMode = effectiveProxyHandlingMode,
                        useOptimizedMedia = effectiveUseOptimizedMedia
                    )
                } else if (timeline != null) {
                    TimelineFrameCompositor.renderTimelinePixels(
                        context = context,
                        project = project,
                        timeline = timeline,
                        frameIndex = frameIndex,
                        width = initW,
                        height = initH,
                        bypassColorAndFusion = effectiveBypassColorAndFusion,
                        splitScreenWipe = splitScreenWipe,
                        splitScreenPosition = safeSplitPos,
                        highlightMatteNodeId = highlightMatteNodeId,
                        customLuts = customLuts,
                        precision = DecodePrecision.FAST_SCRUB,
                        burnInSubtitles = false,
                        burnInData = false,
                        proxyHandlingMode = effectiveProxyHandlingMode,
                        useOptimizedMedia = effectiveUseOptimizedMedia,
                        suppressDynamicZoomForOverlay = suppressDynamicZoom
                    )
                } else {
                    IntArray(initW * initH) { 0xFF000000.toInt() }
                }
                Bitmap.createBitmap(px, initW.coerceAtLeast(1), initH.coerceAtLeast(1), Bitmap.Config.ARGB_8888).asImageBitmap()
            } else {
                val (initW, initH) = computeAspectEvenDimensions(resW, resH, 64)
                Bitmap.createBitmap(IntArray(initW * initH) { 0xFF000000.toInt() }, initW, initH, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        }

        Box(
            modifier = Modifier
                .size(frameBoxW.coerceAtLeast(16.dp), frameBoxH.coerceAtLeast(16.dp))
                .graphicsLayer {
                    scaleX = viewportZoom.takeIf { it.isFinite() }?.coerceIn(0.25f, 8f) ?: 1f
                    scaleY = viewportZoom.takeIf { it.isFinite() }?.coerceIn(0.25f, 8f) ?: 1f
                    translationX = viewportPanX.takeIf { it.isFinite() } ?: 0f
                    translationY = viewportPanY.takeIf { it.isFinite() } ?: 0f
                }
                .background(Color.Black)
                .clipToBounds()
        ) {
            Image(
                bitmap = renderedBitmap,
                contentDescription = if (isSourceViewer) "Source Viewer Frame" else "Timeline Viewer Frame",
                contentScale = ContentScale.FillBounds,
                filterQuality = if (isPlaying) FilterQuality.Low else FilterQuality.High,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        if (frameSeq >= 0) {
                            drawContent()
                        }
                    }
            )

            // Active Subtitle Track Overlays (scaled to fitted viewport height `videoFitHeightPx / 1080f` matching MP4 burn-in)
            if (!isSourceViewer && activeSubtitleClips.isNotEmpty() && timeline != null) {
                val videoFitHeightPx = with(density) { frameBoxH.coerceAtLeast(16.dp).toPx() }.coerceAtLeast(16f)
                val subScale = (videoFitHeightPx / 1080f).coerceIn(0.05f, 4f)
                val horizPadDp = with(density) { (videoFitHeightPx * 0.04f).coerceAtLeast(4f).toDp() }
                val topRegionPadDp = with(density) { (videoFitHeightPx * 0.06f).coerceAtLeast(2f).toDp() }
                val bottomRegionPadDp = with(density) { (videoFitHeightPx * 0.07f).coerceAtLeast(2f).toDp() }
                val cueGapDp = with(density) { (6f * subScale).coerceAtLeast(1.5f).toDp() }
                val groupedByRegion = activeSubtitleClips.groupBy { it.properties.subtitleRegion }
                for ((regionCode, regionCues) in groupedByRegion) {
                    val regionAlign = when (regionCode) {
                        2 -> Alignment.TopCenter
                        3 -> Alignment.Center
                        else -> Alignment.BottomCenter
                    }
                    val regionTopPad = if (regionCode == 2) topRegionPadDp else 0.dp
                    val regionBottomPad = if (regionCode != 2 && regionCode != 3) bottomRegionPadDp else 0.dp
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = horizPadDp,
                                end = horizPadDp,
                                top = regionTopPad,
                                bottom = regionBottomPad
                            ),
                        contentAlignment = regionAlign
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(cueGapDp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            for (subClip in regionCues) {
                                val cProps = subClip.properties
                                val effStyle = if (cProps.useTrackSubtitleStyle) timeline.subtitleTrackStyle else cProps
                                val captionText = cProps.textContent.ifBlank { subClip.name }
                                val fillAlpha = if (effStyle.textFillEnabled) {
                                    (effStyle.textFillOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f)
                                } else 0f
                                val txtColor = Color((effStyle.textColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24))
                                    .copy(alpha = fillAlpha)
                                val rawBgOpacity = effStyle.textBackgroundOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                                val bgAlpha = if (rawBgOpacity <= 0.005f) 0f else rawBgOpacity
                                val bgColor = Color((effStyle.textBackgroundColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24))
                                    .copy(alpha = bgAlpha)
                                val fontFam = when (effStyle.fontFamily.lowercase()) {
                                    "serif" -> FontFamily.Serif
                                    "monospace" -> FontFamily.Monospace
                                    "cursive" -> FontFamily.Cursive
                                    else -> FontFamily.SansSerif
                                }
                                val fontWt = if (effStyle.fontWeight.contains("bold", ignoreCase = true) ||
                                    effStyle.fontWeight.contains("black", ignoreCase = true)
                                ) FontWeight.Bold else FontWeight.Medium
                                val fontSt = if (effStyle.fontItalic) {
                                    androidx.compose.ui.text.font.FontStyle.Italic
                                } else {
                                    androidx.compose.ui.text.font.FontStyle.Normal
                                }
                                val txtAlign = when (effStyle.textAlignment.lowercase()) {
                                    "left" -> TextAlign.Start
                                    "right" -> TextAlign.End
                                    else -> TextAlign.Center
                                }
                                val textSizePx = (effStyle.fontSize.coerceAtLeast(8f) * subScale)
                                    .coerceIn(4f, max(4f, videoFitHeightPx * 0.16f))
                                val fontSizeSp = with(density) { textSizePx.toSp() }
                                val lineHeightSp = with(density) { (textSizePx * 1.25f).toSp() }
                                val pillPadXDp = with(density) { (24f * subScale).coerceAtLeast(3f).toDp() }
                                val pillPadYDp = with(density) { (8f * subScale).coerceAtLeast(1.5f).toDp() }
                                val pillCornerDp = with(density) {
                                    (effStyle.textBackgroundCornerRadius.coerceAtLeast(0f) * subScale).coerceAtLeast(2f).toDp()
                                }
                                val txtShadow = if (effStyle.textDropShadow) {
                                    val shadowAlpha = effStyle.textShadowOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.80f
                                    val shadowColor = Color((effStyle.textShadowColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24))
                                        .copy(alpha = shadowAlpha.coerceAtLeast(0.75f))
                                    Shadow(
                                        color = shadowColor,
                                        offset = Offset(0f, (1.5f * subScale).coerceAtLeast(0.5f)),
                                        blurRadius = (3f * subScale).coerceAtLeast(1f)
                                    )
                                } else null
                                Box(
                                    modifier = Modifier
                                        .then(
                                            if (bgAlpha > 0.005f) {
                                                Modifier.background(bgColor, RoundedCornerShape(pillCornerDp))
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .padding(horizontal = pillPadXDp, vertical = pillPadYDp)
                                ) {
                                    if (effStyle.textStrokeEnabled && effStyle.textStrokeWidth > 0.05f) {
                                        val strokeAlpha = effStyle.textStrokeOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
                                        val strokeColor = Color((effStyle.textStrokeColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24))
                                            .copy(alpha = strokeAlpha)
                                        val strokeWidthPx = (effStyle.textStrokeWidth.coerceIn(0.25f, 24f) * subScale).coerceAtLeast(0.8f)
                                        Text(
                                            text = captionText,
                                            color = strokeColor,
                                            fontFamily = fontFam,
                                            fontSize = fontSizeSp,
                                            lineHeight = lineHeightSp,
                                            fontWeight = fontWt,
                                            fontStyle = fontSt,
                                            textAlign = txtAlign,
                                            style = TextStyle(
                                                shadow = txtShadow,
                                                drawStyle = Stroke(
                                                    width = strokeWidthPx,
                                                    join = StrokeJoin.Round,
                                                    cap = StrokeCap.Round
                                                )
                                            )
                                        )
                                    }
                                    Text(
                                        text = captionText,
                                        color = txtColor,
                                        fontFamily = fontFam,
                                        fontSize = fontSizeSp,
                                        lineHeight = lineHeightSp,
                                        fontWeight = fontWt,
                                        fontStyle = fontSt,
                                        textAlign = txtAlign,
                                        style = TextStyle(shadow = if (effStyle.textStrokeEnabled && effStyle.textStrokeWidth > 0.05f) null else txtShadow)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Safe Area Guides (User Preferences Action Safe & Title Safe %, Center +, Aspect Ratio Letterbox Bars)
            if (effectiveShowSafeArea) {
                val actionSafePct = (wsSlice?.actionSafeAreaPercent ?: 93f).takeIf { it.isFinite() }?.coerceIn(10f, 100f) ?: 93f
                val titleSafePct = (wsSlice?.titleSafeAreaPercent ?: 90f).takeIf { it.isFinite() }?.coerceIn(10f, 100f) ?: 90f
                val actionInsetFrac = ((100f - actionSafePct) * 0.005f).coerceIn(0f, 0.45f)
                val titleInsetFrac = ((100f - titleSafePct) * 0.005f).coerceIn(0f, 0.45f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.width <= 4f || size.height <= 4f) return@Canvas

                    // Optional Aspect Ratio Letterbox Overlay (e.g. 2.39:1, 1.85:1)
                    if (safeAreaAspectOverlay > 0.1f) {
                        val curAspect = size.width / size.height.coerceAtLeast(1f)
                        if (safeAreaAspectOverlay > curAspect) {
                            val activeH = size.width / safeAreaAspectOverlay
                            val barH = ((size.height - activeH) * 0.5f).coerceAtLeast(0f)
                            drawRect(Color(0xAA000000), Offset(0f, 0f), Size(size.width, barH))
                            drawRect(Color(0xAA000000), Offset(0f, size.height - barH), Size(size.width, barH))
                            drawLine(Color(0x88FFFFFF), Offset(0f, barH), Offset(size.width, barH), 1f)
                            drawLine(Color(0x88FFFFFF), Offset(0f, size.height - barH), Offset(size.width, size.height - barH), 1f)
                        } else {
                            val activeW = size.height * safeAreaAspectOverlay
                            val barW = ((size.width - activeW) * 0.5f).coerceAtLeast(0f)
                            drawRect(Color(0xAA000000), Offset(0f, 0f), Size(barW, size.height))
                            drawRect(Color(0xAA000000), Offset(size.width - barW, 0f), Size(barW, size.height))
                            drawLine(Color(0x88FFFFFF), Offset(barW, 0f), Offset(barW, size.height), 1f)
                            drawLine(Color(0x88FFFFFF), Offset(size.width - barW, 0f), Offset(size.width - barW, size.height), 1f)
                        }
                    }

                    if (showActionSafe) {
                        val actionInsetX = size.width * actionInsetFrac
                        val actionInsetY = size.height * actionInsetFrac
                        drawRect(
                            color = Color(0x77FFFFFF),
                            topLeft = Offset(actionInsetX, actionInsetY),
                            size = Size(
                                (size.width - actionInsetX * 2f).coerceAtLeast(1f),
                                (size.height - actionInsetY * 2f).coerceAtLeast(1f)
                            ),
                            style = Stroke(width = 1f)
                        )
                    }
                    if (showTitleSafe) {
                        val titleInsetX = size.width * titleInsetFrac
                        val titleInsetY = size.height * titleInsetFrac
                        drawRect(
                            color = Color(0x66FFFFFF),
                            topLeft = Offset(titleInsetX, titleInsetY),
                            size = Size(
                                (size.width - titleInsetX * 2f).coerceAtLeast(1f),
                                (size.height - titleInsetY * 2f).coerceAtLeast(1f)
                            ),
                            style = Stroke(
                                width = 1f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)
                            )
                        )
                    }
                    if (showCenterCrosshair) {
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        drawLine(Color(0x99FFFFFF), Offset(cx - 10f, cy), Offset(cx + 10f, cy), 1.2f)
                        drawLine(Color(0x99FFFFFF), Offset(cx, cy - 10f), Offset(cx, cy + 10f), 1.2f)
                    }
                }
            }

            // Split-Screen Wipe Line & Handle (pointerInput(Unit) + rememberUpdatedState)
            if (!isSourceViewer && splitScreenWipe) {
                val curOnSplit by rememberUpdatedState(onSplitWipeChanged)
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (onSplitWipeChanged != null) {
                                Modifier.pointerInput(Unit) {
                                    detectDragGestures { change, _ ->
                                        change.consume()
                                        if (size.width > 0 && change.position.x.isFinite()) {
                                            curOnSplit?.invoke((change.position.x / size.width).coerceIn(0.05f, 0.95f))
                                        }
                                    }
                                }
                            } else Modifier
                        )
                ) {
                    if (size.width <= 2f || size.height <= 2f) return@Canvas
                    val x = size.width * safeSplitPos
                    drawLine(
                        color = Color.White,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1.5f
                    )
                    drawCircle(
                        color = ResolveColors.CoralRed,
                        radius = 5.dp.toPx(),
                        center = Offset(x, size.height * 0.5f)
                    )
                }
            }

            // Interactive On-Screen Transform / Crop / Dynamic Zoom Overlay (Cut & Edit Viewers)
            if (!isSourceViewer && activeOverlayClip != null &&
                (showTransformOverlay || showCropOverlay || showDynamicZoomOverlay)
            ) {
                ViewerClipSpatialOverlay(
                    clip = activeOverlayClip,
                    timelineFrame = frameIndex,
                    timelineWidth = resW,
                    timelineHeight = resH,
                    showTransform = showTransformOverlay,
                    showCrop = showCropOverlay,
                    showDynamicZoom = showDynamicZoomOverlay,
                    onUpdateClipProperties = onUpdateClipProperties
                )
            }

            // Interactive On-Screen Power Window Overlay (Color Page reuse)
            if (!isSourceViewer && showPowerWindowOverlay && activePowerWindow != null && activePowerWindow.enabled) {
                ViewerPowerWindowOverlay(
                    spec = activePowerWindow,
                    onUpdatePowerWindow = onUpdatePowerWindow
                )
            }

            // Marker Annotations & Interactive Freehand Marker Pen Overlay
            if (markerAnnotations.isNotEmpty() || showAnnotationOverlay) {
                ViewerAnnotationsOverlay(
                    strokes = markerAnnotations,
                    interactive = showAnnotationOverlay,
                    onAddStroke = onAddAnnotationStroke,
                    onClearStrokes = onClearAnnotations
                )
            }

            // Data Burn-In Overlays (strictly bound to visiblePlayheadClip, honoring DataBurnInConfig opacity & fontSizePt)
            if (!isSourceViewer && (settings.dataBurnInTimecode || settings.dataBurnInClipName || settings.dataBurnInConfig.hasAnyEnabled)) {
                val cfg = settings.dataBurnInConfig
                val rawFps = if (timeline?.useCustomSettings == true) timeline.customFps else settings.timelineFrameRate
                val safeFps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                val tcText = TimecodeUtils.framesToTimecode(
                    frame = frameIndex,
                    fps = safeFps,
                    startTc = timeline?.startTimecode ?: "01:00:00:00"
                )
                val burnClip = visiblePlayheadClip
                val activeMedia = burnClip?.mediaPoolItemId?.let { id -> project.mediaPool.firstOrNull { it.id == id } }
                val srcFrame = burnClip?.computeSourceFrameAt(frameIndex) ?: 0L
                val safeOpacity = cfg.opacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.75f
                val bgColor = Color((cfg.backgroundColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24))
                    .copy(alpha = safeOpacity)
                val fgAlpha = if (safeOpacity >= 0.5f) 1f else (safeOpacity * 2f).coerceIn(0.1f, 1f)
                val fgColor = Color((cfg.textColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24))
                    .copy(alpha = fgAlpha)
                val badgeFontSp = (cfg.fontSizePt.coerceIn(10, 72) * 0.36f).coerceIn(7f, 24f).sp

                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (settings.dataBurnInTimecode || cfg.recordTimecode) {
                        BurnInBadge(text = "REC TC $tcText", bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                    if (cfg.recordFrameNumber) {
                        BurnInBadge(text = "REC FRM $frameIndex", bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                    if (cfg.sourceTimecode && burnClip != null) {
                        val srcTc = TimecodeUtils.framesToTimecode(
                            frame = srcFrame,
                            fps = activeMedia?.fps?.takeIf { it.isFinite() && it > 0.0 } ?: safeFps,
                            startTc = activeMedia?.startTc ?: "01:00:00:00"
                        )
                        BurnInBadge(text = "SRC TC $srcTc", bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                    if (cfg.sourceFrameNumber && burnClip != null) {
                        BurnInBadge(text = "SRC FRM $srcFrame", bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (settings.dataBurnInClipName || cfg.clipName) {
                        BurnInBadge(text = burnClip?.name ?: "No Clip", bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                    if (cfg.sourceClipName && activeMedia != null) {
                        BurnInBadge(text = "SRC ${activeMedia.name}", bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                    if (cfg.reelName && activeMedia != null && activeMedia.reelName.isNotBlank()) {
                        BurnInBadge(text = "REEL ${activeMedia.reelName}", bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                    if (cfg.customText1.isNotBlank()) {
                        BurnInBadge(text = cfg.customText1, bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                    if (cfg.customText2.isNotBlank()) {
                        BurnInBadge(text = cfg.customText2, bg = bgColor, fg = fgColor, fontSizeSp = badgeFontSp)
                    }
                }
            }
        }

        // Optional Top-Left Zoom Dropdown Badge inside viewport surround
        if (showZoomDropdownBadge && onSelectZoomPreset != null) {
            ResolveViewerZoomDropdown(
                currentPreset = viewerZoomPreset,
                onSelectPreset = onSelectZoomPreset,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
            )
        }

        // Right-Click Desktop / Long-Press Viewer Context Menu
        val viewerContextMenuItems = remember(
            viewerZoomPreset,
            viewportZoom,
            effectivePlaybackResolution,
            effectiveProxyHandlingMode,
            effectiveShowSafeArea,
            effectiveBypassColorAndFusion,
            isSourceViewer,
            boundController
        ) {
            listOf(
                ResolveContextMenuEntry(
                    label = "Zoom to Fit",
                    shortcut = "Shift+Z",
                    isChecked = viewerZoomPreset == "Fit" && abs(viewportZoom - 1f) < 0.02f,
                    onClick = { applyZoomPreset("Fit", 1f) }
                ),
                ResolveContextMenuEntry(
                    label = "Zoom 50%",
                    isChecked = viewerZoomPreset == "50%",
                    onClick = { applyZoomPreset("50%", 0.5f) }
                ),
                ResolveContextMenuEntry(
                    label = "Actual Size 100%",
                    isChecked = viewerZoomPreset == "100%",
                    onClick = { applyZoomPreset("100%", 1f) }
                ),
                ResolveContextMenuEntry(
                    label = "Zoom 200%",
                    isChecked = viewerZoomPreset == "200%",
                    isDividerAfter = true,
                    onClick = { applyZoomPreset("200%", 2f) }
                ),
                ResolveContextMenuEntry(
                    label = "Timeline Playback Resolution",
                    enabled = boundController != null,
                    children = TimelinePlaybackResolution.entries.map { res ->
                        ResolveContextMenuEntry(
                            label = res.displayName,
                            isChecked = effectivePlaybackResolution == res,
                            onClick = { boundController?.setTimelinePlaybackResolution(res) }
                        )
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Proxy Handling",
                    enabled = boundController != null,
                    isDividerAfter = true,
                    children = ProxyHandlingMode.entries.map { mode ->
                        ResolveContextMenuEntry(
                            label = mode.displayName,
                            isChecked = effectiveProxyHandlingMode == mode,
                            onClick = { boundController?.setProxyHandlingMode(mode) }
                        )
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Show Safe Area",
                    isChecked = effectiveShowSafeArea,
                    onClick = {
                        val next = !effectiveShowSafeArea
                        if (boundController != null) {
                            localSafeAreaOverride = null
                            boundController.updateUi { it.copy(safeAreaEnabled = next) }
                        } else {
                            localSafeAreaOverride = next
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Bypass Color and VFX",
                    shortcut = "Shift+D",
                    enabled = !isSourceViewer,
                    isChecked = !isSourceViewer && effectiveBypassColorAndFusion,
                    isDividerAfter = true,
                    onClick = {
                        val next = !effectiveBypassColorAndFusion
                        if (boundController != null) {
                            localBypassOverride = null
                            boundController.updateUi { it.copy(bypassColorAndFusion = next) }
                        } else {
                            localBypassOverride = next
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Grab Still",
                    enabled = boundController != null && !isSourceViewer,
                    onClick = {
                        val c = boundController
                        val st = c?.uiState?.value?.takeIf { it.activeProject.id == project.id }
                        if (c != null && st != null) {
                            ResolveEditorialActions.grabColorStill(st, c)
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Match Frame",
                    shortcut = "F",
                    enabled = boundController != null && !isSourceViewer,
                    isDividerAfter = true,
                    onClick = {
                        val c = boundController
                        val st = c?.uiState?.value?.takeIf { it.activeProject.id == project.id }
                        if (c != null && st != null) {
                            ResolveEditorialActions.matchFrameAtPlayhead(st, c)
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Mark In",
                    shortcut = "I",
                    enabled = boundController != null,
                    onClick = {
                        ensureViewerFocusForContextAction()
                        boundController?.markIn()
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Mark Out",
                    shortcut = "O",
                    enabled = boundController != null,
                    onClick = {
                        ensureViewerFocusForContextAction()
                        boundController?.markOut()
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Clear In and Out",
                    shortcut = "Alt+X",
                    enabled = boundController != null,
                    onClick = {
                        ensureViewerFocusForContextAction()
                        boundController?.clearMarkInOut()
                    }
                )
            )
        }
        ResolveCursorContextMenu(
            expanded = contextMenuExpanded,
            cursorOffsetPx = contextMenuOffsetPx,
            onDismissRequest = { contextMenuExpanded = false },
            items = viewerContextMenuItems
        )
    }
}

/**
 * Translucent monospace telemetry badge rendered inside the viewer Data Burn-In overlay.
 * 日本語: ビューアのデータバーンイン表示で使用される半透明モノスペースバッジ。
 */
@Composable
internal fun BurnInBadge(
    text: String,
    bg: Color = Color(0xAA000000),
    fg: Color = Color.White,
    fontSizeSp: androidx.compose.ui.unit.TextUnit = 10.sp
) {
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(3.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            fontSize = fontSizeSp,
            fontFamily = FontFamily.Monospace,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
