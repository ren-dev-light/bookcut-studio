/**
 * Color Graded Interactive Viewport, Clean-Input Eyedropper & On-Canvas Gizmo Controller (`ui.color`).
 *
 * Renders the central color-accurate grading viewer with zoom presets, Reference Wipe controls,
 * Highlight matte modes (`Color`, `B/W`, `Difference`), `Unmix` clean-input toggle, non-consuming
 * scope hover pixel telemetry (`viewerHoveredRgb` / `viewerHoveredCoord`), clean-input White Balance /
 * Black Point / White Point / HSL Qualifier eyedropper sampling, inverse-rotated PowerWindow handle
 * dragging, and direct on-viewer Curves / ColorSlice / Color Warper pixel sculpting.
 *
 * 日本語 (Japanese):
 * BookCut Studio カラーページのメイングレーディングビューアおよびインタラクティブ操作コントローラ (`ui.color`)。
 * ズームプリセット、リファレンスワイプ切替、ハイライトマット表示、クリーンノード入力を表示する `Unmix` モード、
 * スコープ連動ホバーRGB計測、ホワイトバランス／黒点／白点／HSLクオリファイアのスポイト抽出、
 * 逆回転座標系でのパワーウィンドウハンドル操作、およびビューア上でのカーブ・カラースライス・カラーワーパー直接調整を担います。
 */
package io.github.bookcut.studio.ui.color

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ReferenceWipeMode
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.state.SplitScreenCompareMode
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Interactive Color Page viewer supporting zoom/pan, Reference Wipe dragging, clean-input eyedroppers, PowerWindow handles, and on-viewer sculpting.
 * 日本語: ズーム・リファレンスワイプ境界ドラッグ・スポイト抽出・PowerWindowギズモ操作・ビューア上での直接色調整を備えるメインカラービューア。
 */
@Composable
internal fun ColorGradedViewerPane(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel?,
    activeClip: TimelineClip?,
    videoClips: List<TimelineClip> = emptyList(),
    activeMediaItem: MediaPoolItem? = null,
    rawPixels: IntArray,
    alreadyInWorkingSpace: Boolean = false,
    cleanNodeInputPixels: IntArray = rawPixels,
    gradedPixels: IntArray,
    wipedPixels: IntArray = gradedPixels,
    evalW: Int,
    evalH: Int,
    projW: Int,
    projH: Int,
    activeNode: ColorNode,
    bypassAllGrades: Boolean = false,
    localFrame: Long = 0L,
    hasDisconnectedNode: Boolean,
    chartCorners: List<CurveControlPoint> = emptyList(),
    onUpdateChartCorners: (List<CurveControlPoint>) -> Unit = {},
    onCycleHighlightMode: () -> Unit,
    onGrabStill: () -> Unit = {},
    onApplyGalleryStill: (GalleryStill) -> Unit = {},
    onUpdateNode: (ColorNode) -> Unit,
    onUpdatePowerWindow: (PowerWindowSpec) -> Unit,
    onUpdateQualifier: (HslQualifierSpec) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var viewerMenuOpen by remember { mutableStateOf(false) }
    var viewerMenuOffset by remember { mutableStateOf(Offset.Zero) }
    val viewerZoomScale = when (state.viewerZoomPreset) {
        "25%" -> 0.25f
        "50%" -> 0.5f
        "100%" -> 1.0f
        "200%" -> 2.0f
        "400%" -> 4.0f
        else -> 1.0f
    }
    val safeEvalW = evalW.coerceAtLeast(1)
    val safeEvalH = evalH.coerceAtLeast(1)
    val isAnyWipeActive = state.colorReferenceWipeActive || state.colorSplitScreenWipe
    val safeWipe = (state.colorReferenceWipePosition.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0.05f, 0.95f)
    val allStills = remember(project.galleryStills, state.powerGradeStills) {
        project.galleryStills + state.powerGradeStills
    }

    val isMultiCellSplit = state.colorSplitScreenMode in setOf(
        SplitScreenCompareMode.UNGRADED,
        SplitScreenCompareMode.SELECTED_CLIPS,
        SplitScreenCompareMode.VERSIONS,
        SplitScreenCompareMode.GALLERY_STILLS
    )
    val splitCells = rememberColorSplitCompareCells(
        context = context,
        isMultiCellSplit = isMultiCellSplit,
        state = state,
        controller = controller,
        project = project,
        timeline = timeline,
        videoClips = videoClips,
        activeClip = activeClip,
        activeMediaItem = activeMediaItem,
        allStills = allStills,
        rawPixels = rawPixels,
        alreadyInWorkingSpace = alreadyInWorkingSpace,
        gradedPixels = gradedPixels,
        safeEvalW = safeEvalW,
        safeEvalH = safeEvalH,
        projW = projW,
        projH = projH,
        localFrame = localFrame,
        onApplyGalleryStill = onApplyGalleryStill
    )
    // wipedPixels from buildColorBundle already contains the exact Reference Wipe composite (Gallery or Timeline)
    // BEFORE the 1px white wipe line, matching the exact buffer fed to VideoScopesEngine.analyzeFrame!
    val compositedViewerPixels = if (isMultiCellSplit) gradedPixels else wipedPixels
    val viewerBitmap = remember(compositedViewerPixels, safeEvalW, safeEvalH) {
        createSafeColorBitmap(compositedViewerPixels, safeEvalW, safeEvalH)
    }

    val playhead = timeline?.playheadFrame ?: 0L
    val fps = resolveEffectiveTimelineFps(project, timeline)
    val tc = TimecodeUtils.framesToTimecode(playhead, fps, timeline?.startTimecode ?: "01:00:00:00")
    // Allow Picker to work simultaneously with Reference Wipe, and let Picker toggle OFF while staying on Qualifier tab!
    val isEyedropperActive = !isMultiCellSplit && (
        state.colorQualifierEyedropperActive ||
            state.colorQualifierPickerMode in setOf("WhiteBalance", "BlackPoint", "WhitePoint")
        )
    val allNodeWindows = remember(activeNode.powerWindow, activeNode.extraPowerWindows) {
        listOf(activeNode.powerWindow) + activeNode.extraPowerWindows
    }
    val anyWindowEnabled = allNodeWindows.any { it.enabled }
    val showWindowWireframe = state.colorShowPowerWindowOverlay &&
        anyWindowEnabled &&
        state.colorViewerOverlayMode != "ColorChart"
    val isColorChartOverlay = state.colorViewerOverlayMode == "ColorChart" && !isMultiCellSplit

    val latestEvalWState by rememberUpdatedState(safeEvalW)
    val latestEvalHState by rememberUpdatedState(safeEvalH)
    val latestOnUpdateNodeState by rememberUpdatedState(onUpdateNode)
    val latestOnUpdatePowerWindowState by rememberUpdatedState(onUpdatePowerWindow)
    val latestOnUpdateQualifierState by rememberUpdatedState(onUpdateQualifier)
    val latestChartCornersState by rememberUpdatedState(chartCorners)
    val latestOnUpdateChartCornersState by rememberUpdatedState(onUpdateChartCorners)

    fun handlePixelEyedropper(
        normX: Float,
        normY: Float,
        pixels: IntArray,
        nodeSnapshot: ColorNode,
        modeSnapshot: String,
        isInitialDown: Boolean = true
    ) {
        val curW = latestEvalWState.coerceAtLeast(1)
        val curH = latestEvalHState.coerceAtLeast(1)
        if (!normX.isFinite() || !normY.isFinite() || pixels.isEmpty()) return
        val sx = (normX.coerceIn(0f, 1f) * (curW - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, curW - 1)
        val sy = (normY.coerceIn(0f, 1f) * (curH - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, curH - 1)
        val idx = sy * curW + sx
        if (idx !in pixels.indices) return
        val px = pixels[idx]
        val r = ((px ushr 16) and 0xFF) / 255f
        val g = ((px ushr 8) and 0xFF) / 255f
        val b = (px and 0xFF) / 255f
        when (modeSnapshot) {
            "WhiteBalance" -> {
                latestOnUpdateNodeState(ColorGradingEngine.applyWhiteBalanceEyedropper(r, g, b, nodeSnapshot))
                controller.updateUi { it.copy(colorQualifierPickerMode = "Select", colorQualifierEyedropperActive = false) }
            }
            "BlackPoint" -> {
                latestOnUpdateNodeState(ColorGradingEngine.applyBlackPointPicker(r, g, b, nodeSnapshot))
                controller.updateUi { it.copy(colorQualifierPickerMode = "Select", colorQualifierEyedropperActive = false) }
            }
            "WhitePoint" -> {
                latestOnUpdateNodeState(ColorGradingEngine.applyWhitePointPicker(r, g, b, nodeSnapshot))
                controller.updateUi { it.copy(colorQualifierPickerMode = "Select", colorQualifierEyedropperActive = false) }
            }
            else -> {
                latestOnUpdateQualifierState(
                    sampleQualifierFromArgb(
                        argb = px,
                        current = nodeSnapshot.qualifier,
                        pickerMode = modeSnapshot,
                        isInitialDown = isInitialDown
                    )
                )
            }
        }
    }

    val effectiveHighlightOn = state.colorHighlightMode != HighlightViewMode.OFF || state.colorHighlightMattePreview
    val isGradesBypassed = state.bypassColorAndFusion || bypassAllGrades
    val trackedWindowDelta = remember(activeNode.tracker, localFrame) {
        ColorGradingEngine.computeTrackedWindowDelta(activeNode, localFrame)
    }
    val (trackDx, trackDy) = trackedWindowDelta
    val scienceLabel = when {
        isGradesBypassed -> "BYPASSED"
        project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB -> "RCM"
        else -> "YRGB"
    }

    Column(modifier = modifier.background(ResolveColors.ViewerSurround)) {
        // Viewer Top Bar: Fit | Ref Wipe + Src + Mode + Inv | Split | Highlight [H] | Unmix | Picker | RGB | Chart | Timeline | Science/Bypass
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(ResolveColors.SubToolbarBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = state.viewerZoomPreset,
                fontSize = 10.sp,
                color = if (state.viewerZoomPreset == "Fit") ResolveColors.TextSecondary else ResolveColors.FairlightEqCyan,
                modifier = Modifier.clickable {
                    controller.updateUi { it.copy(viewerZoomPreset = "Fit") }
                }
            )

            // Reference Image Wipe Toggle
            Text(
                text = "Ref Wipe",
                fontSize = 9.sp,
                fontWeight = if (isAnyWipeActive) FontWeight.Bold else FontWeight.Normal,
                color = if (isAnyWipeActive) ResolveColors.CoralRed else ResolveColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (isAnyWipeActive) ResolveColors.ElevatedCardBg else Color.Transparent)
                    .clickable {
                        controller.updateUi {
                            val next = !(it.colorReferenceWipeActive || it.colorSplitScreenWipe)
                            it.copy(
                                colorReferenceWipeActive = next,
                                colorSplitScreenWipe = next,
                                colorSplitScreenMode = if (next) SplitScreenCompareMode.OFF else it.colorSplitScreenMode
                            )
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )

            if (isAnyWipeActive) {
                val isTimelineWipe = state.colorWipeSourceMode == "Timeline"
                Text(
                    text = if (isTimelineWipe) "Src:TL" else "Src:Gal",
                    fontSize = 9.sp,
                    color = ResolveColors.ColorRgbPortGreen,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.ElevatedCardBg)
                        .clickable {
                            controller.updateUi {
                                val nextSrc = if (it.colorWipeSourceMode == "Timeline") "Gallery" else "Timeline"
                                val fallbackTlClipId = it.colorWipeTimelineClipId
                                    ?: videoClips.firstOrNull { c -> c.id != activeClip?.id }?.id
                                    ?: activeClip?.id
                                it.copy(
                                    colorPhotoUi = it.colorPhotoUi.copy(
                                        wipeSourceMode = nextSrc,
                                        wipeTimelineClipId = fallbackTlClipId
                                    )
                                )
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
                if (isTimelineWipe && videoClips.isNotEmpty()) {
                    val refIdx = videoClips.indexOfFirst { it.id == state.colorWipeTimelineClipId }.let { idx ->
                        if (idx >= 0) idx else videoClips.indexOfFirst { it.id != activeClip?.id }.coerceAtLeast(0)
                    }
                    Text(
                        text = "#%02d".format(refIdx + 1),
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.FairlightEqCyan,
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.ElevatedCardBg)
                            .clickable {
                                val nextClip = videoClips[(refIdx + 1) % videoClips.size]
                                controller.updateUi {
                                    it.copy(
                                        colorPhotoUi = it.colorPhotoUi.copy(wipeTimelineClipId = nextClip.id),
                                        statusBannerMessage = "Timeline Wipe Reference: ${nextClip.name}"
                                    )
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = state.colorReferenceWipeMode.label.take(4),
                    fontSize = 9.sp,
                    color = ResolveColors.FairlightEqCyan,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.ElevatedCardBg)
                        .clickable {
                            val modes = ReferenceWipeMode.entries
                            val nextMode = modes[(modes.indexOf(state.colorReferenceWipeMode) + 1) % modes.size]
                            controller.updateUi { it.copy(colorReferenceWipeMode = nextMode) }
                        }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
                Text(
                    text = "Inv",
                    fontSize = 9.sp,
                    color = if (state.colorReferenceWipeInvert) ResolveColors.FairlightFxAmber else ResolveColors.TextMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (state.colorReferenceWipeInvert) ResolveColors.ElevatedCardBg else Color.Transparent)
                        .clickable { controller.updateUi { it.copy(colorReferenceWipeInvert = !it.colorReferenceWipeInvert) } }
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                )
            }

            // Split Screen Compare Cycle (Off -> Ungraded -> Selected Clips -> Versions -> Gallery Stills)
            val splitActive = state.colorSplitScreenMode != SplitScreenCompareMode.OFF
            Text(
                text = if (splitActive) "Split:${state.colorSplitScreenMode.name.take(5)}" else "Split",
                fontSize = 9.sp,
                fontWeight = if (splitActive) FontWeight.Bold else FontWeight.Normal,
                color = if (splitActive) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (splitActive) ResolveColors.ElevatedCardBg else Color.Transparent)
                    .clickable {
                        val modes = SplitScreenCompareMode.entries
                        val nextSplit = modes[(modes.indexOf(state.colorSplitScreenMode) + 1) % modes.size]
                        controller.updateUi {
                            it.copy(
                                colorSplitScreenMode = nextSplit,
                                colorReferenceWipeActive = if (nextSplit != SplitScreenCompareMode.OFF) false else it.colorReferenceWipeActive,
                                colorSplitScreenWipe = if (nextSplit != SplitScreenCompareMode.OFF) false else it.colorSplitScreenWipe
                            )
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )

            // Highlight Matte Preview [H] Mode Cycle (Off -> Color -> B/W Matte -> Difference)
            val hlLabel = when (state.colorHighlightMode) {
                HighlightViewMode.OFF -> if (state.colorHighlightMattePreview) "Highlight [H]" else "Highlight"
                HighlightViewMode.COLOR -> "HL:Color"
                HighlightViewMode.BW_MATTE -> "HL:B/W"
                HighlightViewMode.DIFFERENCE -> "HL:Diff"
            }
            Text(
                text = hlLabel,
                fontSize = 9.sp,
                fontWeight = if (effectiveHighlightOn) FontWeight.Bold else FontWeight.Normal,
                color = if (effectiveHighlightOn) ResolveColors.FairlightFxAmber else ResolveColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (effectiveHighlightOn) ResolveColors.ElevatedCardBg else Color.Transparent)
                    .clickable { onCycleHighlightMode() }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )

            // Unmix Toggle (inspect clean unmixed input to the active node)
            Text(
                text = "Unmix",
                fontSize = 9.sp,
                fontWeight = if (state.colorUnmixActive) FontWeight.Bold else FontWeight.Normal,
                color = if (state.colorUnmixActive) ResolveColors.FairlightFxAmber else ResolveColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (state.colorUnmixActive) ResolveColors.ElevatedCardBg else Color.Transparent)
                    .clickable {
                        controller.updateUi {
                            val next = !it.colorUnmixActive
                            it.copy(
                                colorPhotoUi = it.colorPhotoUi.copy(unmixActive = next),
                                statusBannerMessage = if (next) "Unmix ON (Clean Node Input)" else "Unmix OFF"
                            )
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )

            // Eyedropper Picker Toggle
            Text(
                text = if (state.colorQualifierPickerMode != "Select" && isEyedropperActive) "Pick:${state.colorQualifierPickerMode.take(3)}" else "Picker",
                fontSize = 9.sp,
                fontWeight = if (isEyedropperActive) FontWeight.Bold else FontWeight.Normal,
                color = if (isEyedropperActive) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (isEyedropperActive) ResolveColors.ElevatedCardBg else Color.Transparent)
                    .clickable {
                        controller.updateUi {
                            val next = !it.colorQualifierEyedropperActive
                            it.copy(
                                colorQualifierEyedropperActive = next,
                                colorQualifierPickerMode = if (!next) "Select" else it.colorQualifierPickerMode,
                                colorCenterPaletteTab = if (next && it.colorQualifierPickerMode in setOf("Select", "Add", "Subtract")) "Qualifier" else it.colorCenterPaletteTab
                            )
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )

            // Show Picker RGB Value Overlay Toggle
            Text(
                text = "RGB",
                fontSize = 9.sp,
                fontWeight = if (state.colorShowPickerRgbOverlay) FontWeight.Bold else FontWeight.Normal,
                color = if (state.colorShowPickerRgbOverlay) ResolveColors.ColorRgbPortGreen else ResolveColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (state.colorShowPickerRgbOverlay) ResolveColors.ElevatedCardBg else Color.Transparent)
                    .clickable {
                        controller.updateUi { it.copy(colorShowPickerRgbOverlay = !it.colorShowPickerRgbOverlay) }
                    }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )

            // 24-Patch ColorChecker Chart Overlay Toggle
            Text(
                text = "Chart",
                fontSize = 9.sp,
                fontWeight = if (state.colorViewerOverlayMode == "ColorChart") FontWeight.Bold else FontWeight.Normal,
                color = if (state.colorViewerOverlayMode == "ColorChart") ResolveColors.FairlightFxAmber else ResolveColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (state.colorViewerOverlayMode == "ColorChart") ResolveColors.ElevatedCardBg else Color.Transparent)
                    .clickable {
                        controller.updateUi {
                            val turnOn = it.colorViewerOverlayMode != "ColorChart"
                            it.copy(
                                colorViewerOverlayMode = if (turnOn) "ColorChart" else "Window",
                                colorLeftPaletteTab = if (turnOn) "Match" else it.colorLeftPaletteTab
                            )
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )

            Spacer(Modifier.width(8.dp))
            Text(timeline?.name ?: "Timeline 1", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, maxLines = 1)
            Spacer(Modifier.width(8.dp))

            val rainbowSweep = remember {
                Brush.sweepGradient(
                    listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                )
            }
            val bypassPillBorderMod = if (isGradesBypassed) {
                Modifier.border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
            } else {
                Modifier.border(1.dp, rainbowSweep, RoundedCornerShape(4.dp))
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (isGradesBypassed) ResolveColors.CoralRed.copy(alpha = 0.16f) else ResolveColors.ElevatedCardBg)
                    .then(bypassPillBorderMod)
                    .clickable {
                        controller.updateUi {
                            val nextBypass = !it.bypassColorAndFusion
                            it.copy(
                                bypassColorAndFusion = nextBypass,
                                statusBannerMessage = if (nextBypass) "Bypass Color & VFX ON (Shift+D)" else "Bypass Color & VFX OFF (Shift+D)"
                            )
                        }
                    }
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Canvas(modifier = Modifier.size(11.dp)) {
                    val r = size.minDimension * 0.5f
                    drawCircle(
                        brush = rainbowSweep,
                        radius = r,
                        alpha = if (isGradesBypassed) 0.35f else 1f
                    )
                    drawCircle(
                        color = Color(0xFF16161B),
                        radius = r * 0.42f
                    )
                    if (isGradesBypassed) {
                        drawLine(
                            color = ResolveColors.CoralRed,
                            start = Offset(1f, size.height - 1f),
                            end = Offset(size.width - 1f, 1f),
                            strokeWidth = 2.2f
                        )
                    }
                }
                Text(
                    text = scienceLabel,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isGradesBypassed) ResolveColors.CoralRed else ResolveColors.ColorRgbPortGreen
                )
            }
        }

        // Graded Frame Viewport + N-Up Split Grid, Reference Wipe, Hover Qualifier Focus, Curve/ColorSlice/Warper Pick & Multi-Window Gizmos
        val safeAspect = (projW.coerceAtLeast(1).toFloat() / projH.coerceAtLeast(1).toFloat()).coerceIn(0.05f, 20f)
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(ResolveColors.ViewerSurround)
                .desktopContextMenu { offsetPx ->
                    viewerMenuOffset = offsetPx
                    viewerMenuOpen = true
                }
                .padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            val availW = maxWidth.coerceAtLeast(1.dp)
            val availH = maxHeight.coerceAtLeast(1.dp)
            val availRatio = availW.value / availH.value.coerceAtLeast(0.001f)
            val (frameBoxW, frameBoxH) = if (availRatio > safeAspect) {
                (availH * safeAspect) to availH
            } else {
                availW to (availW / safeAspect)
            }

            if (isMultiCellSplit && splitCells.isNotEmpty()) {
                ColorSplitCompareGrid(
                    state = state,
                    splitCells = splitCells,
                    availW = availW,
                    availH = availH,
                    frameBoxW = frameBoxW,
                    frameBoxH = frameBoxH,
                    viewerZoomScale = viewerZoomScale
                )
            } else {
                val latestCleanNodeInputPixels by rememberUpdatedState(cleanNodeInputPixels)
                val latestCompositedPixels by rememberUpdatedState(compositedViewerPixels)
                val latestActiveNode by rememberUpdatedState(activeNode)
                val latestWipeActive by rememberUpdatedState(isAnyWipeActive)
                val latestWipeMode by rememberUpdatedState(state.colorReferenceWipeMode)
                val latestWipePos by rememberUpdatedState(safeWipe)
                val latestPickerActive by rememberUpdatedState(isEyedropperActive)
                val latestPickerMode by rememberUpdatedState(state.colorQualifierPickerMode)
                val latestShowWireframe by rememberUpdatedState(showWindowWireframe)
                val latestIsChartOverlay by rememberUpdatedState(isColorChartOverlay)
                val latestCenterTab by rememberUpdatedState(state.colorCenterPaletteTab)
                val latestTrackedDelta by rememberUpdatedState(trackedWindowDelta)

                // Exact fitted inner Box(frameBoxW, frameBoxH): Image(FillBounds) + pointerInput + Canvas share 1:1 bounds with zero letterbox drift!
                Box(
                    modifier = Modifier
                        .size(frameBoxW, frameBoxH)
                        .graphicsLayer(
                            scaleX = if (state.viewerZoomPreset == "Fit") 1f else viewerZoomScale,
                            scaleY = if (state.viewerZoomPreset == "Fit") 1f else viewerZoomScale
                        )
                        // Non-consuming hover sampler: samples wipedPixels (the exact buffer fed to VideoScopesEngine.analyzeFrame!)
                        .pointerInput(Unit) {
                            var lastHx = -1f
                            var lastHy = -1f
                            awaitPointerEventScope {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    if (ev.type == PointerEventType.Exit) {
                                        lastHx = -1f
                                        lastHy = -1f
                                        controller.updateUi {
                                            if (it.viewerHoveredRgb == null && it.viewerHoveredCoord == null) it
                                            else it.copy(viewerHoveredRgb = null, viewerHoveredCoord = null)
                                        }
                                        continue
                                    }
                                    if (ev.buttons.isSecondaryPressed) continue
                                    val ch = ev.changes.firstOrNull() ?: continue
                                    if (size.width <= 4 || size.height <= 4 || !ch.position.x.isFinite() || !ch.position.y.isFinite()) continue
                                    val nx = (ch.position.x / size.width).coerceIn(0f, 1f)
                                    val ny = (ch.position.y / size.height).coerceIn(0f, 1f)
                                    if (abs(nx - lastHx) >= 0.0025f || abs(ny - lastHy) >= 0.0025f || ev.type == PointerEventType.Press) {
                                        lastHx = nx
                                        lastHy = ny
                                        val pxBuf = latestCompositedPixels
                                        val curW = latestEvalWState.coerceAtLeast(1)
                                        val curH = latestEvalHState.coerceAtLeast(1)
                                        if (pxBuf.isNotEmpty()) {
                                            val sx = (nx * (curW - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, curW - 1)
                                            val sy = (ny * (curH - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, curH - 1)
                                            val idx = (sy * curW + sx).coerceIn(0, pxBuf.lastIndex)
                                            val argb = pxBuf[idx]
                                            val r01 = ((argb ushr 16) and 0xFF) / 255f
                                            val g01 = ((argb ushr 8) and 0xFF) / 255f
                                            val b01 = (argb and 0xFF) / 255f
                                            controller.updateUi {
                                                it.copy(
                                                    viewerHoveredRgb = Triple(r01, g01, b01),
                                                    viewerHoveredCoord = nx to ny
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        // Interactive Drag Handler: ColorChart quad, Non-blocking 14.dp Wipe Line, Clean-Input Picker, Multi-Window Gizmos (+ Soft 1..4 & Edge Resize!), & On-Viewer Curves/ColorSlice/Warper
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (currentEvent.buttons.isSecondaryPressed) {
                                    return@awaitEachGesture
                                }
                                if (size.width <= 4 || size.height <= 4 || !down.position.x.isFinite() || !down.position.y.isFinite()) {
                                    return@awaitEachGesture
                                }
                                down.consume()
                                val hitDist = 16.dp.toPx()
                                val wipeBandPx = 14.dp.toPx()
                                val rotStemPx = 24.dp.toPx()
                                val minSoftHandleOffPx = 10.dp.toPx()
                                val downNx = (down.position.x / size.width).coerceIn(0f, 1f)
                                val downNy = (down.position.y / size.height).coerceIn(0f, 1f)

                                // 1. Hit-test ColorChart 4 corners or interior quad pan
                                var chartCornerIdx = -1
                                var chartPanStartCorners: List<CurveControlPoint>? = null
                                if (latestIsChartOverlay) {
                                    val curCorners = latestChartCornersState.takeIf { it.size == 4 } ?: listOf(
                                        CurveControlPoint(0.20f, 0.22f),
                                        CurveControlPoint(0.80f, 0.22f),
                                        CurveControlPoint(0.80f, 0.78f),
                                        CurveControlPoint(0.20f, 0.78f)
                                    )
                                    chartCornerIdx = curCorners.indexOfFirst { c ->
                                        hypot(down.position.x - c.x * size.width, down.position.y - c.y * size.height) <= hitDist
                                    }
                                    if (chartCornerIdx < 0) {
                                        chartPanStartCorners = curCorners
                                    }
                                }

                                // 2. Non-blocking Reference Wipe Line hit-test: ONLY intercept within 14.dp of the active wipe boundary!
                                var wipeLineDragging = false
                                if (!latestIsChartOverlay && latestWipeActive) {
                                    val curWipe = (latestWipePos.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0.05f, 0.95f)
                                    wipeLineDragging = when (latestWipeMode) {
                                        ReferenceWipeMode.HORIZONTAL -> {
                                            abs(down.position.x - curWipe * size.width) <= wipeBandPx
                                        }
                                        ReferenceWipeMode.VERTICAL -> {
                                            abs(down.position.y - curWipe * size.height) <= wipeBandPx
                                        }
                                        ReferenceWipeMode.DIAGONAL -> {
                                            val d = curWipe * 2f
                                            val p1 = Offset(d.coerceIn(0f, 1f) * size.width, (d - 1f).coerceIn(0f, 1f) * size.height)
                                            val p2 = Offset((d - 1f).coerceIn(0f, 1f) * size.width, d.coerceIn(0f, 1f) * size.height)
                                            val segDx = p2.x - p1.x
                                            val segDy = p2.y - p1.y
                                            val segLenSq = segDx * segDx + segDy * segDy
                                            val distPx = if (segLenSq <= 1f) {
                                                hypot(down.position.x - p1.x, down.position.y - p1.y)
                                            } else {
                                                val t = (((down.position.x - p1.x) * segDx + (down.position.y - p1.y) * segDy) / segLenSq).coerceIn(0f, 1f)
                                                hypot(down.position.x - (p1.x + t * segDx), down.position.y - (p1.y + t * segDy))
                                            }
                                            distPx <= wipeBandPx
                                        }
                                        ReferenceWipeMode.BOX -> {
                                            val hs = (curWipe * 0.45f).coerceIn(0.05f, 0.45f)
                                            val leftX = (0.5f - hs) * size.width
                                            val rightX = (0.5f + hs) * size.width
                                            val topY = (0.5f - hs) * size.height
                                            val botY = (0.5f + hs) * size.height
                                            val nearVertEdge = (abs(down.position.x - leftX) <= wipeBandPx || abs(down.position.x - rightX) <= wipeBandPx) &&
                                                down.position.y in (topY - wipeBandPx)..(botY + wipeBandPx)
                                            val nearHorizEdge = (abs(down.position.y - topY) <= wipeBandPx || abs(down.position.y - botY) <= wipeBandPx) &&
                                                down.position.x in (leftX - wipeBandPx)..(rightX + wipeBandPx)
                                            nearVertEdge || nearHorizEdge
                                        }
                                        ReferenceWipeMode.MIX, ReferenceWipeMode.DIFFERENCE -> false
                                    }
                                }

                                // 3. Hit-test ALL enabled PowerWindows (primary + extraPowerWindows) in inverse-rotated space!
                                var activeWinListIdx = -1
                                var winAction = "" // "poly", "rotate", "resize_xy", "resize_x", "resize_y", "soft_1".."soft_4", "pan"
                                var draggingPolyIdx = -1
                                var winPanOffsetX = 0f
                                var winPanOffsetY = 0f

                                if (!latestIsChartOverlay && !wipeLineDragging && !latestPickerActive && latestShowWireframe) {
                                    val (tdx, tdy) = latestTrackedDelta
                                    val wins = listOf(latestActiveNode.powerWindow) + latestActiveNode.extraPowerWindows
                                    for (wIdx in wins.indices.reversed()) {
                                        val pw = wins[wIdx]
                                        if (!pw.enabled) continue
                                        val panOff = pw.pan / 100f
                                        val tiltOff = -pw.tilt / 100f
                                        val baseCx0 = pw.centerX.takeIf { it.isFinite() } ?: 0.5f
                                        val baseCy0 = pw.centerY.takeIf { it.isFinite() } ?: 0.5f
                                        val effCenterX = baseCx0 + panOff + tdx
                                        val effCenterY = baseCy0 + tiltOff + tdy

                                        if ((pw.shape == PowerWindowShape.POLYGON || pw.shape == PowerWindowShape.CURVE) && pw.points.size >= 3) {
                                            val rotPosRad = Math.toRadians((pw.rotate.takeIf { it.isFinite() } ?: 0f).toDouble())
                                            val cosP = cos(rotPosRad).toFloat()
                                            val sinP = sin(rotPosRad).toFloat()
                                            val pIdx = pw.points.indexOfFirst { pt ->
                                                val dxN = pt.x - baseCx0
                                                val dyN = pt.y - baseCy0
                                                val vx = (effCenterX + (dxN * cosP - dyN * sinP)) * size.width
                                                val vy = (effCenterY + (dxN * sinP + dyN * cosP)) * size.height
                                                hypot(down.position.x - vx, down.position.y - vy) <= hitDist
                                            }
                                            if (pIdx >= 0) {
                                                activeWinListIdx = wIdx
                                                winAction = "poly"
                                                draggingPolyIdx = pIdx
                                                break
                                            }
                                        }

                                        val aspectMod = (pw.aspect / 50f).coerceIn(0.1f, 4f)
                                        val cosPitch = cos(Math.toRadians(pw.pitch.toDouble())).toFloat().coerceAtLeast(0.15f)
                                        val cosYaw = cos(Math.toRadians(pw.yaw.toDouble())).toFloat().coerceAtLeast(0.15f)
                                        val cx = effCenterX * size.width
                                        val cy = effCenterY * size.height
                                        val rx = (((pw.sizeX.takeIf { it.isFinite() }?.coerceAtLeast(0.01f) ?: 0.35f) * aspectMod * cosYaw) * size.width).coerceAtLeast(2f)
                                        val ry = (((pw.sizeY.takeIf { it.isFinite() }?.coerceAtLeast(0.01f) ?: 0.35f) * cosPitch) * size.height).coerceAtLeast(2f)
                                        val rad = Math.toRadians((-pw.rotate).toDouble())
                                        val cosR = cos(rad).toFloat()
                                        val sinR = sin(rad).toFloat()
                                        val dx = down.position.x - cx
                                        val dy = down.position.y - cy
                                        val lx = dx * cosR - dy * sinR
                                        val ly = dx * sinR + dy * cosR

                                        if (pw.shape == PowerWindowShape.GRADIENT) {
                                            val gradRotY = -rotStemPx * 1.35f
                                            if (hypot(lx, ly - gradRotY) <= hitDist) {
                                                activeWinListIdx = wIdx
                                                winAction = "rotate"
                                                break
                                            }
                                            if (hypot(lx - (-rx), ly) <= hitDist || hypot(lx - rx, ly) <= hitDist) {
                                                activeWinListIdx = wIdx
                                                winAction = "resize_x"
                                                break
                                            }
                                            if (abs(lx) <= hitDist || (abs(ly) <= hitDist && abs(lx) <= rx + hitDist)) {
                                                activeWinListIdx = wIdx
                                                winAction = "pan"
                                                winPanOffsetX = effCenterX - downNx
                                                winPanOffsetY = effCenterY - downNy
                                                break
                                            }
                                            continue
                                        }

                                        // Rotation knob above top edge at (0, -ry - rotStemPx)
                                        if (hypot(lx, ly - (-ry - rotStemPx)) <= hitDist * 0.85f) {
                                            activeWinListIdx = wIdx
                                            winAction = "rotate"
                                            break
                                        }

                                        // 4 Corner handles -> update BOTH sizeX & sizeY
                                        val cornerHandles = listOf(
                                            Offset(-rx, -ry), Offset(rx, -ry),
                                            Offset(-rx, ry), Offset(rx, ry)
                                        )
                                        if (cornerHandles.any { h -> hypot(lx - h.x, ly - h.y) <= hitDist * 0.85f }) {
                                            activeWinListIdx = wIdx
                                            winAction = "resize_xy"
                                            break
                                        }

                                        // Left/Right edge midpoints -> update ONLY sizeX
                                        if (hypot(lx - (-rx), ly) <= hitDist * 0.85f || hypot(lx - rx, ly) <= hitDist * 0.85f) {
                                            activeWinListIdx = wIdx
                                            winAction = "resize_x"
                                            break
                                        }

                                        // Top/Bottom edge midpoints -> update ONLY sizeY
                                        if (hypot(lx, ly - (-ry)) <= hitDist * 0.85f || hypot(lx, ly - ry) <= hitDist * 0.85f) {
                                            activeWinListIdx = wIdx
                                            winAction = "resize_y"
                                            break
                                        }

                                        // Soft 1..4 handles on CIRCLE / LINEAR
                                        if (pw.shape == PowerWindowShape.CIRCLE || pw.shape == PowerWindowShape.LINEAR) {
                                            val baseOutSoftPct = (if (pw.outsideSoftness >= 0f) pw.outsideSoftness else pw.softness)
                                                .takeIf { it.isFinite() }?.coerceIn(0f, 100f) ?: 12f
                                            val sTopPx = max(ry * ((if (pw.softEdge1 >= 0f) pw.softEdge1 else baseOutSoftPct).coerceIn(0f, 100f) / 100f), minSoftHandleOffPx)
                                            val sBotPx = max(ry * ((if (pw.softEdge2 >= 0f) pw.softEdge2 else baseOutSoftPct).coerceIn(0f, 100f) / 100f), minSoftHandleOffPx)
                                            val sLeftPx = max(rx * ((if (pw.softEdge3 >= 0f) pw.softEdge3 else baseOutSoftPct).coerceIn(0f, 100f) / 100f), minSoftHandleOffPx)
                                            val sRightPx = max(rx * ((if (pw.softEdge4 >= 0f) pw.softEdge4 else baseOutSoftPct).coerceIn(0f, 100f) / 100f), minSoftHandleOffPx)
                                            when {
                                                hypot(lx, ly - (-(ry + sTopPx))) <= hitDist * 0.85f -> {
                                                    activeWinListIdx = wIdx
                                                    winAction = "soft_1"
                                                    break
                                                }
                                                hypot(lx, ly - (ry + sBotPx)) <= hitDist * 0.85f -> {
                                                    activeWinListIdx = wIdx
                                                    winAction = "soft_2"
                                                    break
                                                }
                                                hypot(lx - (-(rx + sLeftPx)), ly) <= hitDist * 0.85f -> {
                                                    activeWinListIdx = wIdx
                                                    winAction = "soft_3"
                                                    break
                                                }
                                                hypot(lx - (rx + sRightPx), ly) <= hitDist * 0.85f -> {
                                                    activeWinListIdx = wIdx
                                                    winAction = "soft_4"
                                                    break
                                                }
                                            }
                                        }

                                        val insideBody = abs(lx) <= rx + hitDist * 0.5f && abs(ly) <= ry + hitDist * 0.5f
                                        if (insideBody) {
                                            activeWinListIdx = wIdx
                                            winAction = "pan"
                                            winPanOffsetX = effCenterX - downNx
                                            winPanOffsetY = effCenterY - downNy
                                            break
                                        }
                                    }
                                    // Fallback: if Window palette is active and no handle hit, pan primary enabled window
                                    if (activeWinListIdx < 0 && latestCenterTab == "Window" && latestActiveNode.powerWindow.enabled) {
                                        val pw0 = latestActiveNode.powerWindow
                                        val effCx0 = (pw0.centerX.takeIf { it.isFinite() } ?: 0.5f) + pw0.pan / 100f + tdx
                                        val effCy0 = (pw0.centerY.takeIf { it.isFinite() } ?: 0.5f) - pw0.tilt / 100f + tdy
                                        activeWinListIdx = 0
                                        winAction = "pan"
                                        winPanOffsetX = effCx0 - downNx
                                        winPanOffsetY = effCy0 - downNy
                                    }
                                }

                                // 4. On-Viewer Clean-Input Pick & Sculpt for Curves, ColorSlice, and Color Warper!
                                var curveSculptActive = false
                                var curveAnchorX = 0.5f
                                var curveStartY = 0.5f
                                var colorSliceDragKey = ""
                                var sliceStartSat = 0f
                                var sliceStartHue = 0f
                                var warperDragActive = false
                                var warperSpokeOrCol = 0
                                var warperRingOrRow = 1
                                var warperStartXDelta = 0f
                                var warperStartYDelta = 0f

                                if (!latestIsChartOverlay && !wipeLineDragging && !latestPickerActive && activeWinListIdx < 0) {
                                    val pxBuf = latestCleanNodeInputPixels
                                    val curW = latestEvalWState.coerceAtLeast(1)
                                    val curH = latestEvalHState.coerceAtLeast(1)
                                    if (pxBuf.isNotEmpty()) {
                                        val sx = (downNx * (curW - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, curW - 1)
                                        val sy = (downNy * (curH - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, curH - 1)
                                        val argb = pxBuf[(sy * curW + sx).coerceIn(0, pxBuf.lastIndex)]
                                        val r = ((argb ushr 16) and 0xFF) / 255f
                                        val g = ((argb ushr 8) and 0xFF) / 255f
                                        val b = (argb and 0xFF) / 255f
                                        val hsl = ColorGradingEngine.rgbToHslDeg(r, g, b)
                                        val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)

                                        when (latestCenterTab) {
                                            "Curves" -> if (latestActiveNode.curveMode != CurvePaletteMode.SOFT_CLIP) {
                                                val cMode = latestActiveNode.curveMode
                                                curveAnchorX = when (cMode) {
                                                    CurvePaletteMode.CUSTOM, CurvePaletteMode.LUM_VS_SAT -> luma.coerceIn(0.03f, 0.97f)
                                                    CurvePaletteMode.HUE_VS_HUE, CurvePaletteMode.HUE_VS_SAT, CurvePaletteMode.HUE_VS_LUM ->
                                                        (hsl[0] / 360f).coerceIn(0.02f, 0.98f)
                                                    CurvePaletteMode.SAT_VS_SAT, CurvePaletteMode.SAT_VS_LUM ->
                                                        hsl[1].coerceIn(0.03f, 0.97f)
                                                    CurvePaletteMode.SOFT_CLIP -> 0.5f
                                                }
                                                val activePts = when (cMode) {
                                                    CurvePaletteMode.CUSTOM -> latestActiveNode.customCurveLuma
                                                    CurvePaletteMode.HUE_VS_HUE -> latestActiveNode.hueVsHueCurve
                                                    CurvePaletteMode.HUE_VS_SAT -> latestActiveNode.hueVsSatCurve
                                                    CurvePaletteMode.HUE_VS_LUM -> latestActiveNode.hueVsLumCurve
                                                    CurvePaletteMode.LUM_VS_SAT -> latestActiveNode.lumVsSatCurve
                                                    CurvePaletteMode.SAT_VS_SAT -> latestActiveNode.satVsSatCurve
                                                    CurvePaletteMode.SAT_VS_LUM -> latestActiveNode.satVsLumCurve
                                                    CurvePaletteMode.SOFT_CLIP -> latestActiveNode.customCurveLuma
                                                }
                                                val existing = activePts.firstOrNull { abs(it.x - curveAnchorX) <= 0.04f }
                                                curveStartY = existing?.y ?: if (cMode == CurvePaletteMode.CUSTOM) curveAnchorX else 0.5f
                                                curveSculptActive = true
                                            }
                                            "ColorSlice" -> {
                                                val hDeg = hsl[0]
                                                fun angDist(a: Float, bDeg: Float): Float {
                                                    val d = abs(a - bDeg) % 360f
                                                    return if (d > 180f) 360f - d else d
                                                }
                                                val cs = latestActiveNode.colorSlice
                                                colorSliceDragKey = if (angDist(hDeg, 24f) <= 22f) {
                                                    "Skin"
                                                } else {
                                                    listOf(
                                                        "Red" to 0f,
                                                        "Yellow" to 60f,
                                                        "Green" to 120f,
                                                        "Cyan" to 180f,
                                                        "Blue" to 240f,
                                                        "Magenta" to 300f
                                                    ).minByOrNull { (_, cDeg) -> angDist(hDeg, cDeg) }?.first ?: "Red"
                                                }
                                                val curVec = when (colorSliceDragKey) {
                                                    "Skin" -> cs.skin
                                                    "Yellow" -> cs.yellow
                                                    "Green" -> cs.green
                                                    "Cyan" -> cs.cyan
                                                    "Blue" -> cs.blue
                                                    "Magenta" -> cs.magenta
                                                    else -> cs.red
                                                }
                                                sliceStartSat = curVec.saturation
                                                sliceStartHue = curVec.hueShift
                                            }
                                            "Warper" -> {
                                                val wSpec = latestActiveNode.colorWarper
                                                if (wSpec.mode == ColorWarperMode.HUE_SAT) {
                                                    val spokes = wSpec.gridSpokes.coerceIn(6, 24)
                                                    val rings = wSpec.gridRings.coerceIn(3, 12)
                                                    val maxC = maxOf(r, g, b)
                                                    val minC = minOf(r, g, b)
                                                    val sat01 = if (maxC <= 1e-5f) 0f else ((maxC - minC) / maxC.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
                                                    warperSpokeOrCol = (((hsl[0] / 360f) * spokes).roundToInt() % spokes + spokes) % spokes
                                                    warperRingOrRow = (sat01 * rings).roundToInt().coerceIn(1, (rings - 1).coerceAtLeast(1))
                                                    val existing = wSpec.points.firstOrNull { it.spoke == warperSpokeOrCol && it.ring == warperRingOrRow }
                                                    if (existing?.pinned != true) {
                                                        warperStartXDelta = existing?.dAngleOrChroma ?: 0f
                                                        warperStartYDelta = existing?.dRadiusOrLuma ?: 0f
                                                        warperDragActive = true
                                                    }
                                                } else {
                                                    val cols = wSpec.chromaColumns.coerceIn(3, 17)
                                                    val rows = wSpec.lumaRows.coerceIn(3, 11)
                                                    val cb = (b - luma) / 1.8556f
                                                    val cr = (r - luma) / 1.5748f
                                                    val axisRad = Math.toRadians(wSpec.chromaAxisAngleDeg.toDouble())
                                                    val cAlong = (cb * cos(axisRad) + cr * sin(axisRad)).toFloat()
                                                    val normChroma = (cAlong + 0.5f).coerceIn(0f, 1f)
                                                    warperSpokeOrCol = (normChroma * (cols - 1)).roundToInt().coerceIn(0, cols - 1)
                                                    warperRingOrRow = (luma * (rows - 1)).roundToInt().coerceIn(0, rows - 1)
                                                    val existing = wSpec.chromaLumaPoints.firstOrNull { it.spoke == warperSpokeOrCol && it.ring == warperRingOrRow }
                                                    if (existing?.pinned != true) {
                                                        warperStartXDelta = existing?.dAngleOrChroma ?: 0f
                                                        warperStartYDelta = existing?.dRadiusOrLuma ?: 0f
                                                        warperDragActive = true
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                fun upsertCurvePoint(points: List<CurveControlPoint>, ax: Float, nyVal: Float): List<CurveControlPoint> {
                                    val idx = points.indexOfFirst { abs(it.x - ax) <= 0.04f && it.x > 0.005f && it.x < 0.995f }
                                    return if (idx >= 0) {
                                        points.mapIndexed { i, p -> if (i == idx) p.copy(y = nyVal) else p }
                                    } else {
                                        (points + CurveControlPoint(x = ax, y = nyVal)).sortedBy { it.x }
                                    }
                                }

                                fun updateWindowAtIndex(node: ColorNode, wIdx: Int, transform: (PowerWindowSpec) -> PowerWindowSpec) {
                                    if (wIdx == 0) {
                                        val newPw = transform(node.powerWindow)
                                        latestOnUpdatePowerWindowState(newPw)
                                    } else {
                                        val extraIdx = wIdx - 1
                                        if (extraIdx in node.extraPowerWindows.indices) {
                                            val newExtras = node.extraPowerWindows.mapIndexed { i, w ->
                                                if (i == extraIdx) transform(w) else w
                                            }
                                            latestOnUpdateNodeState(node.copy(extraPowerWindows = newExtras))
                                        }
                                    }
                                }

                                fun applyViewerPointer(pos: Offset, isInitialDown: Boolean) {
                                    if (size.width <= 4 || size.height <= 4 || !pos.x.isFinite() || !pos.y.isFinite()) return
                                    val nx = (pos.x / size.width).coerceIn(0f, 1f)
                                    val ny = (pos.y / size.height).coerceIn(0f, 1f)
                                    when {
                                        latestIsChartOverlay -> {
                                            val curCorners = latestChartCornersState.takeIf { it.size == 4 } ?: listOf(
                                                CurveControlPoint(0.20f, 0.22f),
                                                CurveControlPoint(0.80f, 0.22f),
                                                CurveControlPoint(0.80f, 0.78f),
                                                CurveControlPoint(0.20f, 0.78f)
                                            )
                                            if (chartCornerIdx in 0..3) {
                                                latestOnUpdateChartCornersState(
                                                    curCorners.mapIndexed { i, c ->
                                                        if (i == chartCornerIdx) CurveControlPoint(nx.coerceIn(0.02f, 0.98f), ny.coerceIn(0.02f, 0.98f)) else c
                                                    }
                                                )
                                            } else if (!isInitialDown && chartPanStartCorners != null) {
                                                val start = chartPanStartCorners!!
                                                val ddx = nx - downNx
                                                val ddy = ny - downNy
                                                latestOnUpdateChartCornersState(
                                                    start.map { c ->
                                                        CurveControlPoint(
                                                            x = (c.x + ddx).coerceIn(0.02f, 0.98f),
                                                            y = (c.y + ddy).coerceIn(0.02f, 0.98f)
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                        wipeLineDragging -> {
                                            val newPos = when (latestWipeMode) {
                                                ReferenceWipeMode.VERTICAL -> ny
                                                ReferenceWipeMode.DIAGONAL -> 0.5f * (nx + ny)
                                                ReferenceWipeMode.BOX -> (max(abs(nx - 0.5f), abs(ny - 0.5f)) / 0.45f)
                                                else -> nx
                                            }
                                            controller.updateUi { it.copy(colorReferenceWipePosition = newPos.coerceIn(0.05f, 0.95f)) }
                                        }
                                        latestPickerActive -> {
                                            if (isInitialDown || latestPickerMode in setOf("Select", "Add", "Subtract")) {
                                                handlePixelEyedropper(
                                                    normX = nx,
                                                    normY = ny,
                                                    pixels = latestCleanNodeInputPixels,
                                                    nodeSnapshot = latestActiveNode,
                                                    modeSnapshot = latestPickerMode,
                                                    isInitialDown = isInitialDown
                                                )
                                            }
                                        }
                                        curveSculptActive -> {
                                            val deltaY = (downNy - ny) * 0.85f
                                            val newY = (curveStartY + deltaY).coerceIn(0f, 1f)
                                            val curNode = latestActiveNode
                                            val updatedNode = when (curNode.curveMode) {
                                                CurvePaletteMode.CUSTOM -> {
                                                    // Edit customCurveLuma without clobbering unganged customCurveR/G/B offsets!
                                                    curNode.copy(customCurveLuma = upsertCurvePoint(curNode.customCurveLuma, curveAnchorX, newY))
                                                }
                                                CurvePaletteMode.HUE_VS_HUE -> curNode.copy(hueVsHueCurve = upsertCurvePoint(curNode.hueVsHueCurve, curveAnchorX, newY))
                                                CurvePaletteMode.HUE_VS_SAT -> curNode.copy(hueVsSatCurve = upsertCurvePoint(curNode.hueVsSatCurve, curveAnchorX, newY))
                                                CurvePaletteMode.HUE_VS_LUM -> curNode.copy(hueVsLumCurve = upsertCurvePoint(curNode.hueVsLumCurve, curveAnchorX, newY))
                                                CurvePaletteMode.LUM_VS_SAT -> curNode.copy(lumVsSatCurve = upsertCurvePoint(curNode.lumVsSatCurve, curveAnchorX, newY))
                                                CurvePaletteMode.SAT_VS_SAT -> curNode.copy(satVsSatCurve = upsertCurvePoint(curNode.satVsSatCurve, curveAnchorX, newY))
                                                CurvePaletteMode.SAT_VS_LUM -> curNode.copy(satVsLumCurve = upsertCurvePoint(curNode.satVsLumCurve, curveAnchorX, newY))
                                                CurvePaletteMode.SOFT_CLIP -> curNode
                                            }
                                            latestOnUpdateNodeState(updatedNode)
                                        }
                                        colorSliceDragKey.isNotEmpty() -> {
                                            if (!isInitialDown) {
                                                val curNode = latestActiveNode
                                                val cs = curNode.colorSlice
                                                val nextSat = (sliceStartSat + (downNy - ny) * 1.4f).coerceIn(-1f, 1f)
                                                val nextHue = (sliceStartHue + (nx - downNx) * 1.4f).coerceIn(-1f, 1f)
                                                val nextCs = when (colorSliceDragKey) {
                                                    "Skin" -> cs.copy(skin = cs.skin.copy(saturation = nextSat, hueShift = nextHue))
                                                    "Yellow" -> cs.copy(yellow = cs.yellow.copy(saturation = nextSat, hueShift = nextHue))
                                                    "Green" -> cs.copy(green = cs.green.copy(saturation = nextSat, hueShift = nextHue))
                                                    "Cyan" -> cs.copy(cyan = cs.cyan.copy(saturation = nextSat, hueShift = nextHue))
                                                    "Blue" -> cs.copy(blue = cs.blue.copy(saturation = nextSat, hueShift = nextHue))
                                                    "Magenta" -> cs.copy(magenta = cs.magenta.copy(saturation = nextSat, hueShift = nextHue))
                                                    else -> cs.copy(red = cs.red.copy(saturation = nextSat, hueShift = nextHue))
                                                }
                                                latestOnUpdateNodeState(curNode.copy(colorSlice = nextCs))
                                            }
                                        }
                                        warperDragActive -> {
                                            if (!isInitialDown) {
                                                val curNode = latestActiveNode
                                                val wSpec = curNode.colorWarper
                                                if (wSpec.mode == ColorWarperMode.HUE_SAT) {
                                                    val dDeg = (warperStartXDelta + (nx - downNx) * 90f).coerceIn(-60f, 60f)
                                                    val dRad = (warperStartYDelta + (downNy - ny) * 0.7f).coerceIn(-0.45f, 0.45f)
                                                    val nextPts = wSpec.points.filterNot { it.spoke == warperSpokeOrCol && it.ring == warperRingOrRow } +
                                                        WarperMeshPoint(ring = warperRingOrRow, spoke = warperSpokeOrCol, dAngleOrChroma = dDeg, dRadiusOrLuma = dRad, pinned = false)
                                                    latestOnUpdateNodeState(curNode.copy(colorWarper = wSpec.copy(points = nextPts)))
                                                } else {
                                                    val dCh = (warperStartXDelta + (nx - downNx) * 0.6f).coerceIn(-0.35f, 0.35f)
                                                    val dLm = (warperStartYDelta + (downNy - ny) * 0.6f).coerceIn(-0.35f, 0.35f)
                                                    val nextPts = wSpec.chromaLumaPoints.filterNot { it.spoke == warperSpokeOrCol && it.ring == warperRingOrRow } +
                                                        WarperMeshPoint(ring = warperRingOrRow, spoke = warperSpokeOrCol, dAngleOrChroma = dCh, dRadiusOrLuma = dLm, pinned = false)
                                                    latestOnUpdateNodeState(curNode.copy(colorWarper = wSpec.copy(chromaLumaPoints = nextPts)))
                                                }
                                            }
                                        }
                                        activeWinListIdx >= 0 && latestShowWireframe -> {
                                            val curNode = latestActiveNode
                                            val (tdx, tdy) = latestTrackedDelta
                                            val hasTrackDelta = abs(tdx) > 1e-5f || abs(tdy) > 1e-5f
                                            val wins = listOf(curNode.powerWindow) + curNode.extraPowerWindows
                                            val pw = wins.getOrNull(activeWinListIdx) ?: return
                                            val panOff = pw.pan / 100f
                                            val tiltOff = -pw.tilt / 100f
                                            val baseCx0 = pw.centerX.takeIf { it.isFinite() } ?: 0.5f
                                            val baseCy0 = pw.centerY.takeIf { it.isFinite() } ?: 0.5f
                                            val aspectMod = (pw.aspect / 50f).coerceIn(0.1f, 4f)
                                            val cosPitch = cos(Math.toRadians(pw.pitch.toDouble())).toFloat().coerceAtLeast(0.15f)
                                            val cosYaw = cos(Math.toRadians(pw.yaw.toDouble())).toFloat().coerceAtLeast(0.15f)
                                            val cx = (baseCx0 + panOff + tdx) * size.width
                                            val cy = (baseCy0 + tiltOff + tdy) * size.height
                                            val rx = (((pw.sizeX.takeIf { it.isFinite() }?.coerceAtLeast(0.01f) ?: 0.35f) * aspectMod * cosYaw) * size.width).coerceAtLeast(2f)
                                            val ry = (((pw.sizeY.takeIf { it.isFinite() }?.coerceAtLeast(0.01f) ?: 0.35f) * cosPitch) * size.height).coerceAtLeast(2f)
                                            val invRad = Math.toRadians((-pw.rotate).toDouble())
                                            val cosI = cos(invRad).toFloat()
                                            val sinI = sin(invRad).toFloat()
                                            val dx = pos.x - cx
                                            val dy = pos.y - cy
                                            val lx = dx * cosI - dy * sinI
                                            val ly = dx * sinI + dy * cosI

                                            when (winAction) {
                                                "poly" -> {
                                                    if (draggingPolyIdx in pw.points.indices) {
                                                        val effCx = baseCx0 + panOff + (if (hasTrackDelta) tdx else 0f)
                                                        val effCy = baseCy0 + tiltOff + (if (hasTrackDelta) tdy else 0f)
                                                        val relX = nx - effCx
                                                        val relY = ny - effCy
                                                        val baseX = (baseCx0 + (relX * cosI - relY * sinI)).coerceIn(-0.5f, 1.5f)
                                                        val baseY = (baseCy0 + (relX * sinI + relY * cosI)).coerceIn(-0.5f, 1.5f)
                                                        updateWindowAtIndex(curNode, activeWinListIdx) { w ->
                                                            w.copy(
                                                                points = w.points.mapIndexed { idx, p ->
                                                                    if (idx == draggingPolyIdx) p.copy(x = baseX, y = baseY) else p
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                                "rotate" -> {
                                                    val deg = Math.toDegrees(atan2((pos.y - cy).toDouble(), (pos.x - cx).toDouble())).toFloat() + 90f
                                                    val wrapped = ((deg + 540f) % 360f) - 180f
                                                    updateWindowAtIndex(curNode, activeWinListIdx) { w -> w.copy(rotate = wrapped) }
                                                }
                                                "resize_xy" -> {
                                                    val newSx = (abs(lx) / (size.width * aspectMod * cosYaw).coerceAtLeast(1f)).coerceIn(0.04f, 1.5f)
                                                    val newSy = (abs(ly) / (size.height * cosPitch).coerceAtLeast(1f)).coerceIn(0.04f, 1.5f)
                                                    updateWindowAtIndex(curNode, activeWinListIdx) { w -> w.copy(sizeX = newSx, sizeY = newSy) }
                                                }
                                                "resize_x" -> {
                                                    val newSx = (abs(lx) / (size.width * aspectMod * cosYaw).coerceAtLeast(1f)).coerceIn(0.04f, 1.5f)
                                                    updateWindowAtIndex(curNode, activeWinListIdx) { w -> w.copy(sizeX = newSx) }
                                                }
                                                "resize_y" -> {
                                                    val newSy = (abs(ly) / (size.height * cosPitch).coerceAtLeast(1f)).coerceIn(0.04f, 1.5f)
                                                    updateWindowAtIndex(curNode, activeWinListIdx) { w -> w.copy(sizeY = newSy) }
                                                }
                                                "soft_1" -> {
                                                    val pct = (((-ly - ry) / ry) * 100f).coerceIn(0f, 100f)
                                                    updateWindowAtIndex(curNode, activeWinListIdx) { w -> w.copy(softEdge1 = pct) }
                                                }
                                                "soft_2" -> {
                                                    val pct = (((ly - ry) / ry) * 100f).coerceIn(0f, 100f)
                                                    updateWindowAtIndex(curNode, activeWinListIdx) { w -> w.copy(softEdge2 = pct) }
                                                }
                                                "soft_3" -> {
                                                    val pct = (((-lx - rx) / rx) * 100f).coerceIn(0f, 100f)
                                                    updateWindowAtIndex(curNode, activeWinListIdx) { w -> w.copy(softEdge3 = pct) }
                                                }
                                                "soft_4" -> {
                                                    val pct = (((lx - rx) / rx) * 100f).coerceIn(0f, 100f)
                                                    updateWindowAtIndex(curNode, activeWinListIdx) { w -> w.copy(softEdge4 = pct) }
                                                }
                                                "pan" -> {
                                                    if (!isInitialDown) {
                                                        val visualX = (nx + winPanOffsetX).coerceIn(0f, 1f)
                                                        val visualY = (ny + winPanOffsetY).coerceIn(0f, 1f)
                                                        val baseCx = (visualX - panOff - if (hasTrackDelta) tdx else 0f).coerceIn(-0.5f, 1.5f)
                                                        val baseCy = (visualY - tiltOff - if (hasTrackDelta) tdy else 0f).coerceIn(-0.5f, 1.5f)
                                                        updateWindowAtIndex(curNode, activeWinListIdx) { w ->
                                                            val dCx = baseCx - w.centerX
                                                            val dCy = baseCy - w.centerY
                                                            w.copy(
                                                                centerX = baseCx,
                                                                centerY = baseCy,
                                                                points = if (w.points.isNotEmpty()) {
                                                                    w.points.map { p ->
                                                                        p.copy(
                                                                            x = (p.x + dCx).coerceIn(-0.5f, 1.5f),
                                                                            y = (p.y + dCy).coerceIn(-0.5f, 1.5f)
                                                                        )
                                                                    }
                                                                } else w.points
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                applyViewerPointer(down.position, isInitialDown = true)
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                    if (!ch.pressed) break
                                    ch.consume()
                                    applyViewerPointer(ch.position, isInitialDown = false)
                                }
                            }
                        }
                ) {
                    Image(
                        bitmap = viewerBitmap,
                        contentDescription = "Color Graded Viewer",
                        contentScale = ContentScale.FillBounds,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize()
                    )

                    ColorViewerInteractiveOverlays(
                        state = state,
                        isAnyWipeActive = isAnyWipeActive,
                        safeWipe = safeWipe,
                        showWindowWireframe = showWindowWireframe,
                        allNodeWindows = allNodeWindows,
                        trackDx = trackDx,
                        trackDy = trackDy,
                        isColorChartOverlay = isColorChartOverlay,
                        chartCorners = chartCorners,
                        isEyedropperActive = isEyedropperActive,
                        frameBoxW = frameBoxW,
                        frameBoxH = frameBoxH,
                        hasDisconnectedNode = hasDisconnectedNode
                    )
                }
            }

            ColorViewerContextMenuHost(
                expanded = viewerMenuOpen,
                cursorOffsetPx = viewerMenuOffset,
                onDismissRequest = { viewerMenuOpen = false },
                state = state,
                controller = controller,
                videoClips = videoClips,
                activeClip = activeClip,
                isAnyWipeActive = isAnyWipeActive,
                onGrabStill = onGrabStill
            )
        }

        // Viewer Transport Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.CropFree,
                    contentDescription = "Window Wireframe Overlay Toggle",
                    tint = if (anyWindowEnabled && state.colorShowPowerWindowOverlay && !isColorChartOverlay) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable {
                            if (state.colorViewerOverlayMode == "ColorChart") {
                                controller.updateUi { it.copy(colorViewerOverlayMode = "Window", colorShowPowerWindowOverlay = true) }
                            } else if (!anyWindowEnabled) {
                                onUpdatePowerWindow(activeNode.powerWindow.copy(enabled = true))
                                controller.updateUi { it.copy(colorShowPowerWindowOverlay = true, colorCenterPaletteTab = "Window") }
                            } else {
                                controller.updateUi { it.copy(colorShowPowerWindowOverlay = !it.colorShowPowerWindowOverlay) }
                            }
                        }
                )
                Icon(
                    imageVector = Icons.Default.Colorize,
                    contentDescription = "Qualifier Eyedropper Toggle",
                    tint = if (isEyedropperActive) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable {
                            controller.updateUi {
                                val next = !it.colorQualifierEyedropperActive
                                it.copy(
                                    colorQualifierEyedropperActive = next,
                                    colorCenterPaletteTab = if (next) "Qualifier" else it.colorCenterPaletteTab
                                )
                            }
                        }
                )
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.SkipPrevious, "Prev", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp).clickable { controller.jumpPrevEditPoint() })
                Icon(Icons.Default.ChevronLeft, "-1", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp).clickable { controller.stepFrames(-1L) })
                Icon(Icons.Default.Stop, "Stop", tint = ResolveColors.TextSecondary, modifier = Modifier.size(14.dp).clickable { controller.shuttleStopK() })
                Icon(
                    imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play",
                    tint = if (state.isPlaying) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                    modifier = Modifier.size(17.dp).clickable { controller.togglePlayPause() }
                )
                Icon(Icons.Default.ChevronRight, "+1", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp).clickable { controller.stepFrames(1L) })
                Icon(Icons.Default.SkipNext, "Next", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp).clickable { controller.jumpNextEditPoint() })
            }
            Spacer(Modifier.weight(1f))
            Text(tc, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
        }
    }
}

