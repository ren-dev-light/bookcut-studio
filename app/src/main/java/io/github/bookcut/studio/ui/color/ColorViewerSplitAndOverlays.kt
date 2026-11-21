/**
 * N-Up Split-Screen Comparison Grid, PowerWindow/ColorChart Canvas Overlays & Viewer Menu (`ui.color`).
 *
 * Houses `SplitCompareCell`, nearest-neighbor ARGB resampling, reactive 2-Up / 4-Up split-screen
 * evaluation (`Ungraded`, `Selected Clips`, `Versions`, `Gallery Stills`), the fitted `Canvas`
 * overlay rendering Reference Wipe dividers, multi-PowerWindow wireframes (Circle, Linear, Polygon,
 * Catmull-Rom Curve, Gradient with feather/rotation handles), 24-patch Macbeth ColorChecker bilinear
 * target grids, live 8-bit/10-bit RGB readout badges, and the viewer right-click context menu.
 *
 * 日本語 (Japanese):
 * BookCut Studio カラービューアの分割比較グリッド・PowerWindow／カラーチャートオーバーレイ・右クリックメニュー (`ui.color`)。
 * 2分割／4分割のマルチセル比較 (`Ungraded` / `Selected Clips` / `Versions` / `Gallery Stills`) の評価と描画、
 * リファレンスワイプ境界線・複数PowerWindowワイヤーフレーム（円形・矩形・ポリゴン・Catmull-Rom曲線・グラデーション）・
 * 24パッチ標準カラーチャート双一次グリッド・8bit/10bit RGB数値HUDを描画するオーバーレイ `Canvas`、
 * およびビューアコンテキストメニューを提供します。
 */
package io.github.bookcut.studio.ui.color

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.isActive

/**
 * Single comparison tile model for 2-Up and 2x2 4-Up Split-Screen viewer modes.
 * 日本語: 2分割および2x2の4分割比較ビューアにおける単一セルの表示モデル。
 */
internal data class SplitCompareCell(
    val id: String,
    val label: String,
    val sublabel: String,
    val bitmap: ImageBitmap,
    val isActive: Boolean,
    val actionPill: String? = null,
    val onActionPill: (() -> Unit)? = null,
    val onClick: () -> Unit
)

internal fun resampleArgbNearest(src: IntArray, srcW: Int, srcH: Int, dstW: Int, dstH: Int): IntArray {
    if (src.isEmpty() || srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0) return IntArray((dstW * dstH).coerceAtLeast(1)) { 0xFF000000.toInt() }
    if (srcW == dstW && srcH == dstH && src.size >= dstW * dstH) return src
    return IntArray(dstW * dstH) { idx ->
        val dx = idx % dstW
        val dy = idx / dstW
        val sx = (dx * srcW / dstW).coerceIn(0, srcW - 1)
        val sy = (dy * srcH / dstH).coerceIn(0, srcH - 1)
        val sIdx = sy * srcW + sx
        if (sIdx in src.indices) src[sIdx] else 0xFF000000.toInt()
    }
}

/**
 * Memoizes evaluated [SplitCompareCell] bitmaps for `UNGRADED`, `SELECTED_CLIPS`, `VERSIONS`, and `GALLERY_STILLS` split-screen modes.
 * 日本語: 未補正比較・選択クリップ・グレードバージョン・ギャラリースチルの各分割比較モード向けに [SplitCompareCell] 一覧を評価・キャッシュします。
 */
@Composable
internal fun rememberColorSplitCompareCells(
    context: Context,
    isMultiCellSplit: Boolean,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel?,
    videoClips: List<TimelineClip>,
    activeClip: TimelineClip?,
    activeMediaItem: MediaPoolItem?,
    allStills: List<GalleryStill>,
    rawPixels: IntArray,
    alreadyInWorkingSpace: Boolean,
    gradedPixels: IntArray,
    safeEvalW: Int,
    safeEvalH: Int,
    projW: Int,
    projH: Int,
    localFrame: Long,
    onApplyGalleryStill: (GalleryStill) -> Unit
): List<SplitCompareCell> {
    fun evalStillPipelinePixels(still: GalleryStill, fallbackRaw: IntArray, w: Int, h: Int): IntArray {
        val sMedia = still.sourceMediaId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
        val synthClip = TimelineClip(
            id = "still_eval_${still.id}",
            mediaPoolItemId = sMedia?.id,
            name = still.label,
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 1L,
            colorNodeGraph = still.nodeGraph
        )
        val applyRcmOdt = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
            sMedia?.bypassColorManagement != true
        return when {
            sMedia != null -> {
                var decodedRef = RealMediaDecoder.decodeFramePixels(
                    context = context,
                    item = sMedia,
                    frameIndex = still.sourceFrameOffset,
                    width = w,
                    height = h,
                    scalingPreset = project.settings.inputMismatchBehavior,
                    precision = DecodePrecision.FAST_SCRUB
                )
                if ((sMedia.type == MediaItemType.STILL_IMAGE || sMedia.type == MediaItemType.RAW_PHOTO) &&
                    sMedia.photoVersions.isNotEmpty()
                ) {
                    val pv = sMedia.photoVersions[sMedia.activePhotoVersionIndex.coerceIn(0, sMedia.photoVersions.lastIndex)]
                    decodedRef = ColorGradingEngine.evaluatePhotoVersion(
                        decodedRef,
                        w,
                        h,
                        sMedia.isRawStill || sMedia.type == MediaItemType.RAW_PHOTO,
                        pv,
                        customLuts = controller.customLuts,
                        sharedNodes = project.sharedNodes
                    )
                }
                ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                    sourcePixels = decodedRef,
                    width = w,
                    height = h,
                    project = project,
                    clip = synthClip,
                    mediaItem = sMedia,
                    customLuts = controller.customLuts,
                    applyRcmOutputTransform = applyRcmOdt,
                    localClipFrame = 0L
                )
            }
            still.previewArgbThumb.isNotEmpty() && still.thumbWidth > 0 && still.thumbHeight > 0 -> {
                resampleArgbNearest(
                    src = still.previewArgbThumb.toIntArray(),
                    srcW = still.thumbWidth,
                    srcH = still.thumbHeight,
                    dstW = w,
                    dstH = h
                )
            }
            else -> {
                ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                    sourcePixels = fallbackRaw,
                    width = w,
                    height = h,
                    project = project,
                    clip = synthClip,
                    mediaItem = activeMediaItem,
                    customLuts = controller.customLuts,
                    applyRcmOutputTransform = applyRcmOdt,
                    localClipFrame = 0L
                )
            }
        }
    }

    // Real 2-Up / 2x2 4-Up Split-Screen Comparison Grid (Ungraded 2-Up, Selected Clips, Versions, Gallery Stills)
    return remember(
        isMultiCellSplit,
        state.colorSplitScreenMode,
        state.selectedTimelineClipIds,
        videoClips,
        activeClip,
        activeMediaItem,
        timeline?.playheadFrame,
        timeline?.timelineNodeGraph,
        timeline?.outputSizing,
        timeline?.outputBlankingRatio,
        allStills,
        state.colorReferenceStillId,
        rawPixels,
        alreadyInWorkingSpace,
        gradedPixels,
        safeEvalW,
        safeEvalH,
        projW,
        projH,
        localFrame,
        project.colorGroups,
        project.sharedNodes,
        project.settings,
        state.customLutNames
    ) {
        if (!isMultiCellSplit) {
            emptyList()
        } else {
            val cellW = (safeEvalW / 2).coerceIn(96, 320)
            val cellH = (safeEvalH / 2).coerceIn(54, 180)
            val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings)
            val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings)
            val outSpace = ColorScienceEngine.resolveProjectOutputColorSpace(project.settings)
            val outGamma = ColorScienceEngine.resolveProjectOutputGamma(project.settings)

            fun buildDisplayUngradedCell(): IntArray {
                var base = resampleArgbNearest(rawPixels, safeEvalW, safeEvalH, cellW, cellH)
                if (project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
                    !(activeClip?.bypassColorManagement == true || activeMediaItem?.bypassColorManagement == true)
                ) {
                    val (inSp, inGm) = if (alreadyInWorkingSpace) {
                        tlSpace to tlGamma
                    } else {
                        (activeMediaItem?.inputColorSpace ?: ResolveColorSpace.REC_709) to
                            (activeMediaItem?.inputGamma ?: ResolveGammaCurve.GAMMA_2_4)
                    }
                    if (inSp != outSpace || inGm != outGamma) {
                        base = ColorGradingEngine.transformPixelBufferColorSpace(
                            pixels = base,
                            width = cellW,
                            height = cellH,
                            inSpace = inSp,
                            inGamma = inGm,
                            outSpace = outSpace,
                            outGamma = outGamma,
                            toneMapping = ToneMappingMethod.DAVINCI,
                            gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
                        )
                    }
                }
                return base
            }

            when (state.colorSplitScreenMode) {
                SplitScreenCompareMode.UNGRADED -> {
                    // 2-Up side-by-side Live Grade vs Original Ungraded with ContentScale.Fit (zero 2:1 horizontal squash!)
                    val livePx = resampleArgbNearest(gradedPixels, safeEvalW, safeEvalH, cellW, cellH)
                    val origPx = buildDisplayUngradedCell()
                    listOf(
                        SplitCompareCell(
                            id = "ungraded_live",
                            label = activeClip?.name ?: "Live Timeline",
                            sublabel = "Graded",
                            bitmap = createSafeColorBitmap(livePx, cellW, cellH),
                            isActive = true,
                            onClick = {}
                        ),
                        SplitCompareCell(
                            id = "ungraded_orig",
                            label = "Original (Ungraded)",
                            sublabel = "Bypass",
                            bitmap = createSafeColorBitmap(origPx, cellW, cellH),
                            isActive = false,
                            onClick = {}
                        )
                    )
                }

                SplitScreenCompareMode.SELECTED_CLIPS -> {
                    if (videoClips.isEmpty()) {
                        val black = IntArray(cellW * cellH) { 0xFF000000.toInt() }
                        listOf(
                            SplitCompareCell(
                                id = "empty_tl",
                                label = "No Clips",
                                sublabel = "Empty Timeline",
                                bitmap = createSafeColorBitmap(black, cellW, cellH),
                                isActive = true,
                                onClick = {}
                            )
                        )
                    } else {
                        val explicitSel = videoClips.filter { it.id in state.selectedTimelineClipIds }
                        val targetClips = if (explicitSel.size >= 2) explicitSel.take(4) else videoClips.take(4)
                        targetClips.mapIndexed { idx, clip ->
                            val item = project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
                            val evalTimelineFrame = if (clip.id == activeClip?.id && timeline != null) {
                                timeline.playheadFrame.coerceIn(clip.recordStartFrame, (clip.recordEndFrame - 1L).coerceAtLeast(clip.recordStartFrame))
                            } else {
                                clip.recordStartFrame
                            }
                            val localClipFrame = (evalTimelineFrame - clip.recordStartFrame).coerceAtLeast(0L)
                            val (srcPx, srcAlreadyWorking) = TimelineFrameCompositor.decodeColorPageClipSourcePixels(
                                context,
                                project,
                                timeline,
                                clip,
                                item,
                                evalTimelineFrame,
                                cellW,
                                cellH,
                                customLuts = controller.customLuts
                            )
                            var cellPx = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                                sourcePixels = srcPx,
                                width = cellW,
                                height = cellH,
                                project = project,
                                clip = clip,
                                mediaItem = item,
                                customLuts = controller.customLuts,
                                applyRcmOutputTransform = false,
                                localClipFrame = localClipFrame,
                                alreadyInTimelineWorkingSpace = srcAlreadyWorking
                            )
                            cellPx = TimelineFrameCompositor.applySpatialClipProperties(cellPx, cellW, cellH, clip, evalTimelineFrame, projW, projH)
                            if (timeline != null && ColorGradingEngine.hasActiveModifications(timeline.timelineNodeGraph)) {
                                cellPx = ColorGradingEngine.evaluateNodeGraph(
                                    sourcePixels = cellPx,
                                    width = cellW,
                                    height = cellH,
                                    graph = timeline.timelineNodeGraph,
                                    customLuts = controller.customLuts,
                                    timelineColorSpace = tlSpace,
                                    timelineGamma = tlGamma,
                                    sharedNodes = project.sharedNodes,
                                    lut3dInterpolation = project.settings.lut3dInterpolation
                                )
                            }
                            if (project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
                                !(clip.bypassColorManagement || item?.bypassColorManagement == true) &&
                                (tlSpace != outSpace || tlGamma != outGamma)
                            ) {
                                cellPx = ColorGradingEngine.transformPixelBufferColorSpace(
                                    pixels = cellPx,
                                    width = cellW,
                                    height = cellH,
                                    inSpace = tlSpace,
                                    inGamma = tlGamma,
                                    outSpace = outSpace,
                                    outGamma = outGamma,
                                    toneMapping = ToneMappingMethod.DAVINCI,
                                    gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
                                )
                            }
                            if (timeline != null && (!timeline.outputSizing.isIdentity() || timeline.outputBlankingRatio > 0.05f)) {
                                cellPx = ColorGradingEngine.applyColorSizingSpec(
                                    pixels = cellPx,
                                    width = cellW,
                                    height = cellH,
                                    spec = timeline.outputSizing,
                                    outputBlankingRatio = timeline.outputBlankingRatio
                                )
                            }
                            SplitCompareCell(
                                id = "clip_${clip.id}",
                                label = "%02d %s".format(idx + 1, clip.name),
                                sublabel = if (clip.useRemoteGrades) "Remote" else clip.activeGradeVersionName,
                                bitmap = createSafeColorBitmap(cellPx, cellW, cellH),
                                isActive = clip.id == activeClip?.id,
                                onClick = {
                                    controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                                    controller.seekTimelineFrame(clip.recordStartFrame)
                                }
                            )
                        }
                    }
                }

                SplitScreenCompareMode.VERSIONS -> {
                    val clip = activeClip
                    val smallRaw = resampleArgbNearest(rawPixels, safeEvalW, safeEvalH, cellW, cellH)
                    if (clip == null) {
                        listOf(
                            SplitCompareCell(
                                id = "ver_live",
                                label = "Version 1",
                                sublabel = "Live",
                                bitmap = createSafeColorBitmap(resampleArgbNearest(gradedPixels, safeEvalW, safeEvalH, cellW, cellH), cellW, cellH),
                                isActive = true,
                                onClick = {}
                            ),
                            SplitCompareCell(
                                id = "ver_orig",
                                label = "Original",
                                sublabel = "Ungraded",
                                bitmap = createSafeColorBitmap(buildDisplayUngradedCell(), cellW, cellH),
                                isActive = false,
                                onClick = {}
                            )
                        )
                    } else {
                        val verNames = clip.gradeVersionNames.ifEmpty { listOf("Version 1") }.take(4)
                        val savedMap = clip.extraGradeVersions + (clip.activeGradeVersionName to clip.colorNodeGraph)
                        val evalTlFrame = timeline?.playheadFrame ?: clip.recordStartFrame
                        val versionCells = verNames.map { verName ->
                            val verGraph = savedMap[verName] ?: clip.colorNodeGraph
                            val verClip = clip.copy(
                                useRemoteGrades = false,
                                colorNodeGraph = verGraph,
                                colorKeyframes = emptyList()
                            )
                            var verPx = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                                sourcePixels = smallRaw,
                                width = cellW,
                                height = cellH,
                                project = project,
                                clip = verClip,
                                mediaItem = activeMediaItem,
                                customLuts = controller.customLuts,
                                applyRcmOutputTransform = false,
                                localClipFrame = localFrame,
                                alreadyInTimelineWorkingSpace = alreadyInWorkingSpace
                            )
                            verPx = TimelineFrameCompositor.applySpatialClipProperties(verPx, cellW, cellH, verClip, evalTlFrame, projW, projH)
                            if (timeline != null && ColorGradingEngine.hasActiveModifications(timeline.timelineNodeGraph)) {
                                verPx = ColorGradingEngine.evaluateNodeGraph(
                                    sourcePixels = verPx,
                                    width = cellW,
                                    height = cellH,
                                    graph = timeline.timelineNodeGraph,
                                    customLuts = controller.customLuts,
                                    timelineColorSpace = tlSpace,
                                    timelineGamma = tlGamma,
                                    sharedNodes = project.sharedNodes,
                                    lut3dInterpolation = project.settings.lut3dInterpolation,
                                    localClipFrame = localFrame
                                )
                            }
                            if (project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
                                !(clip.bypassColorManagement || activeMediaItem?.bypassColorManagement == true) &&
                                (tlSpace != outSpace || tlGamma != outGamma)
                            ) {
                                verPx = ColorGradingEngine.transformPixelBufferColorSpace(
                                    pixels = verPx,
                                    width = cellW,
                                    height = cellH,
                                    inSpace = tlSpace,
                                    inGamma = tlGamma,
                                    outSpace = outSpace,
                                    outGamma = outGamma,
                                    toneMapping = ToneMappingMethod.DAVINCI,
                                    gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
                                )
                            }
                            if (timeline != null && (!timeline.outputSizing.isIdentity() || timeline.outputBlankingRatio > 0.05f)) {
                                verPx = ColorGradingEngine.applyColorSizingSpec(
                                    pixels = verPx,
                                    width = cellW,
                                    height = cellH,
                                    spec = timeline.outputSizing,
                                    outputBlankingRatio = timeline.outputBlankingRatio
                                )
                            }
                            SplitCompareCell(
                                id = "ver_$verName",
                                label = verName,
                                sublabel = "${verGraph.nodes.size}N",
                                bitmap = createSafeColorBitmap(verPx, cellW, cellH),
                                isActive = verName == clip.activeGradeVersionName && !clip.useRemoteGrades,
                                onClick = {
                                    val tid = timeline?.id ?: return@SplitCompareCell
                                    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Switched to $verName") { proj ->
                                        proj.copy(
                                            timelines = proj.timelines.map { tl ->
                                                if (tl.id != tid) tl
                                                else tl.copy(
                                                    clips = tl.clips.map { c ->
                                                        if (c.id != clip.id) c
                                                        else {
                                                            val mapNow = c.extraGradeVersions + (c.activeGradeVersionName to c.colorNodeGraph)
                                                            val loaded = mapNow[verName] ?: ColorNodeGraph.defaultSingleNode()
                                                            c.copy(
                                                                useRemoteGrades = false,
                                                                extraGradeVersions = mapNow,
                                                                activeGradeVersionName = verName,
                                                                colorNodeGraph = loaded
                                                            )
                                                        }
                                                    }
                                                )
                                            }
                                        )
                                    }
                                }
                            )
                        }
                        if (versionCells.size == 1) {
                            versionCells + SplitCompareCell(
                                id = "ver_ungraded_ref",
                                label = "Original (Ungraded)",
                                sublabel = "Bypass Ref",
                                bitmap = createSafeColorBitmap(buildDisplayUngradedCell(), cellW, cellH),
                                isActive = false,
                                onClick = {}
                            )
                        } else {
                            versionCells
                        }
                    }
                }

                SplitScreenCompareMode.GALLERY_STILLS -> {
                    val liveCell = SplitCompareCell(
                        id = "still_live",
                        label = activeClip?.name ?: "Live Timeline",
                        sublabel = "Live Grade",
                        bitmap = createSafeColorBitmap(resampleArgbNearest(gradedPixels, safeEvalW, safeEvalH, cellW, cellH), cellW, cellH),
                        isActive = true,
                        onClick = {}
                    )
                    val stillCells = allStills.take(3).map { still ->
                        val sPx = evalStillPipelinePixels(
                            still = still,
                            fallbackRaw = resampleArgbNearest(rawPixels, safeEvalW, safeEvalH, cellW, cellH),
                            w = cellW,
                            h = cellH
                        )
                        SplitCompareCell(
                            id = "still_${still.id}",
                            label = "${still.label} (${still.albumName})",
                            sublabel = still.timecode,
                            bitmap = createSafeColorBitmap(sPx, cellW, cellH),
                            isActive = state.colorReferenceStillId == still.id,
                            actionPill = "Apply",
                            onActionPill = {
                                onApplyGalleryStill(still)
                            },
                            onClick = {
                                controller.updateUi { it.copy(colorReferenceStillId = still.id) }
                            }
                        )
                    }
                    if (stillCells.isEmpty()) {
                        listOf(
                            liveCell,
                            SplitCompareCell(
                                id = "still_ungraded_fallback",
                                label = "Ungraded Input",
                                sublabel = "Grab Still to compare",
                                bitmap = createSafeColorBitmap(buildDisplayUngradedCell(), cellW, cellH),
                                isActive = false,
                                onClick = {}
                            )
                        )
                    } else {
                        listOf(liveCell) + stillCells
                    }
                }

                else -> emptyList()
            }
        }
    }
}

/**
 * Renders the 2-Up or 2x2 4-Up multi-cell split-screen comparison grid inside the Color viewer.
 * 日本語: カラービューア内に2分割または2x2の4分割比較グリッドを描画します。
 */
@Composable
internal fun ColorSplitCompareGrid(
    state: ResolveWorkspaceState,
    splitCells: List<SplitCompareCell>,
    availW: Dp,
    availH: Dp,
    frameBoxW: Dp,
    frameBoxH: Dp,
    viewerZoomScale: Float
) {
    // Multi-Cell 2-Up / 2x2 4-Up Split-Screen Comparison Grid
    val gridW = if (state.colorSplitScreenMode == SplitScreenCompareMode.UNGRADED) availW else frameBoxW
    val gridH = if (state.colorSplitScreenMode == SplitScreenCompareMode.UNGRADED) availH else frameBoxH
    Column(
        modifier = Modifier
            .size(gridW, gridH)
            .graphicsLayer(
                scaleX = if (state.viewerZoomPreset == "Fit") 1f else viewerZoomScale,
                scaleY = if (state.viewerZoomPreset == "Fit") 1f else viewerZoomScale
            )
            .background(Color.Black),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val rows = if (splitCells.size <= 2) listOf(splitCells) else splitCells.chunked(2)
        rows.forEach { rowCells ->
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                rowCells.forEach { cell ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .border(
                                width = if (cell.isActive) 1.5.dp else 0.5.dp,
                                color = if (cell.isActive) ResolveColors.CoralRed else ResolveColors.SubtleBorder
                            )
                            .clickable { cell.onClick() }
                    ) {
                        Image(
                            bitmap = cell.bitmap,
                            contentDescription = cell.label,
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.fillMaxSize()
                        )
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(4.dp)
                                .background(Color(0xBB101014), RoundedCornerShape(3.dp))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = cell.label,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (cell.isActive) ResolveColors.CoralRed else Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = cell.sublabel,
                                fontSize = 7.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextSecondary,
                                maxLines = 1
                            )
                        }
                        if (cell.actionPill != null && cell.onActionPill != null) {
                            Text(
                                text = cell.actionPill,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(ResolveColors.CoralRed.copy(alpha = 0.85f))
                                    .clickable { cell.onActionPill.invoke() }
                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                if (rows.size > 1 && rowCells.size == 1) {
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().background(Color(0xFF0A0A0D)))
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.ColorViewerInteractiveOverlays(
    state: ResolveWorkspaceState,
    isAnyWipeActive: Boolean,
    safeWipe: Float,
    showWindowWireframe: Boolean,
    allNodeWindows: List<PowerWindowSpec>,
    trackDx: Float,
    trackDy: Float,
    isColorChartOverlay: Boolean,
    chartCorners: List<CurveControlPoint>,
    isEyedropperActive: Boolean,
    frameBoxW: Dp,
    frameBoxH: Dp,
    hasDisconnectedNode: Boolean
) {
    // Interactive Overlay Canvas: Reference Wipe Line, Multi-PowerWindow Gizmos (+ Rotate, Soft 1..4 & Catmull-Rom Curve!) & 24-Patch ColorChecker Chart
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (size.width <= 4f || size.height <= 4f) return@Canvas
        if (isAnyWipeActive) {
            when (state.colorReferenceWipeMode) {
                ReferenceWipeMode.HORIZONTAL -> {
                    val wx = safeWipe * size.width
                    drawLine(Color.White, Offset(wx, 0f), Offset(wx, size.height), 1.5f)
                    drawCircle(ResolveColors.CoralRed, radius = 4.5.dp.toPx(), center = Offset(wx, size.height * 0.5f))
                }
                ReferenceWipeMode.VERTICAL -> {
                    val wy = safeWipe * size.height
                    drawLine(Color.White, Offset(0f, wy), Offset(size.width, wy), 1.5f)
                    drawCircle(ResolveColors.CoralRed, radius = 4.5.dp.toPx(), center = Offset(size.width * 0.5f, wy))
                }
                ReferenceWipeMode.DIAGONAL -> {
                    val d = safeWipe * 2f
                    val p1 = Offset((d).coerceIn(0f, 1f) * size.width, (d - 1f).coerceIn(0f, 1f) * size.height)
                    val p2 = Offset((d - 1f).coerceIn(0f, 1f) * size.width, (d).coerceIn(0f, 1f) * size.height)
                    drawLine(Color.White, p1, p2, 1.5f)
                }
                ReferenceWipeMode.BOX -> {
                    val hs = (safeWipe * 0.45f).coerceIn(0.05f, 0.45f)
                    drawRect(
                        color = Color.White,
                        topLeft = Offset((0.5f - hs) * size.width, (0.5f - hs) * size.height),
                        size = Size(hs * 2f * size.width, hs * 2f * size.height),
                        style = Stroke(width = 1.5f)
                    )
                }
                ReferenceWipeMode.MIX, ReferenceWipeMode.DIFFERENCE -> Unit
            }
        }

        // Draw ALL enabled PowerWindows (Primary + Extra Windows) with 1:1 Engine Parity!
        if (showWindowWireframe) {
            val stemLen = 24.dp.toPx()
            val handleSz = 6.dp.toPx()
            val minSoftOffPx = 10.dp.toPx()
            allNodeWindows.forEachIndexed { wIdx, pw ->
                if (!pw.enabled) return@forEachIndexed
                val accentColor = if (wIdx == 0) ResolveColors.CoralRed else ResolveColors.FairlightFxAmber
                val panOff = pw.pan / 100f
                val tiltOff = -pw.tilt / 100f
                val aspectMod = (pw.aspect / 50f).coerceIn(0.1f, 4f)
                val cosPitch = cos(Math.toRadians(pw.pitch.toDouble())).toFloat().coerceAtLeast(0.15f)
                val cosYaw = cos(Math.toRadians(pw.yaw.toDouble())).toFloat().coerceAtLeast(0.15f)
                val baseCx0 = pw.centerX.takeIf { it.isFinite() } ?: 0.5f
                val baseCy0 = pw.centerY.takeIf { it.isFinite() } ?: 0.5f
                val safeCx = (baseCx0 + panOff + trackDx).coerceIn(-0.5f, 1.5f)
                val safeCy = (baseCy0 + tiltOff + trackDy).coerceIn(-0.5f, 1.5f)
                val safeSx = ((pw.sizeX.takeIf { it.isFinite() }?.coerceAtLeast(0.01f) ?: 0.35f) * aspectMod * cosYaw).coerceIn(0.01f, 2f)
                val safeSy = ((pw.sizeY.takeIf { it.isFinite() }?.coerceAtLeast(0.01f) ?: 0.35f) * cosPitch).coerceIn(0.01f, 2f)

                val baseOutSoftPct = (if (pw.outsideSoftness >= 0f) pw.outsideSoftness else pw.softness)
                    .takeIf { it.isFinite() }?.coerceIn(0f, 100f) ?: 12f
                val baseInSoftPct = (if (pw.insideSoftness >= 0f) pw.insideSoftness else pw.softness)
                    .takeIf { it.isFinite() }?.coerceIn(0f, 100f) ?: 12f
                val inSoftFrac = (baseInSoftPct / 100f).coerceAtLeast(0.002f)
                val outSoftFrac = (baseOutSoftPct / 100f).coerceAtLeast(0.002f)

                val cx = safeCx * size.width
                val cy = safeCy * size.height
                val rx = (safeSx * size.width).coerceAtLeast(2f)
                val ry = (safeSy * size.height).coerceAtLeast(2f)

                val sTop = ry * ((if (pw.softEdge1 >= 0f) pw.softEdge1 else baseOutSoftPct).coerceIn(0f, 100f) / 100f)
                val sBottom = ry * ((if (pw.softEdge2 >= 0f) pw.softEdge2 else baseOutSoftPct).coerceIn(0f, 100f) / 100f)
                val sLeft = rx * ((if (pw.softEdge3 >= 0f) pw.softEdge3 else baseOutSoftPct).coerceIn(0f, 100f) / 100f)
                val sRight = rx * ((if (pw.softEdge4 >= 0f) pw.softEdge4 else baseOutSoftPct).coerceIn(0f, 100f) / 100f)

                if ((pw.shape == PowerWindowShape.POLYGON || pw.shape == PowerWindowShape.CURVE) && pw.points.size >= 3) {
                    val rotPosRad = Math.toRadians((pw.rotate.takeIf { it.isFinite() } ?: 0f).toDouble())
                    val cosP = cos(rotPosRad).toFloat()
                    val sinP = sin(rotPosRad).toFloat()
                    val screenPts = pw.points.map { pt ->
                        val dxN = pt.x - baseCx0
                        val dyN = pt.y - baseCy0
                        Offset(
                            x = (safeCx + (dxN * cosP - dyN * sinP)) * size.width,
                            y = (safeCy + (dxN * sinP + dyN * cosP)) * size.height
                        )
                    }
                    val nPts = screenPts.size
                    val poly = Path().apply {
                        moveTo(screenPts[0].x, screenPts[0].y)
                        if (pw.shape == PowerWindowShape.CURVE) {
                            for (i in 0 until nPts) {
                                val p0 = screenPts[(i - 1 + nPts) % nPts]
                                val p1 = screenPts[i]
                                val p2 = screenPts[(i + 1) % nPts]
                                val p3 = screenPts[(i + 2) % nPts]
                                cubicTo(
                                    p1.x + (p2.x - p0.x) / 6f,
                                    p1.y + (p2.y - p0.y) / 6f,
                                    p2.x - (p3.x - p1.x) / 6f,
                                    p2.y - (p3.y - p1.y) / 6f,
                                    p2.x,
                                    p2.y
                                )
                            }
                        } else {
                            for (i in 1 until nPts) {
                                lineTo(screenPts[i].x, screenPts[i].y)
                            }
                        }
                        close()
                    }
                    drawPath(poly, Color.White, style = Stroke(width = 1.6f))
                    screenPts.forEach { sp ->
                        drawCircle(ResolveColors.FairlightEqCyan, radius = 4.dp.toPx(), center = sp)
                        drawCircle(Color.White, radius = 4.dp.toPx(), center = sp, style = Stroke(width = 1f))
                    }
                }

                withTransform({
                    rotate(degrees = pw.rotate.takeIf { it.isFinite() } ?: 0f, pivot = Offset(cx, cy))
                }) {
                    when (pw.shape) {
                        PowerWindowShape.CIRCLE -> {
                            drawOval(
                                color = Color.White,
                                topLeft = Offset(cx - rx, cy - ry),
                                size = Size(rx * 2f, ry * 2f),
                                style = Stroke(width = 1.6f)
                            )
                            drawOval(
                                color = accentColor.copy(alpha = 0.75f),
                                topLeft = Offset(cx - rx - sLeft, cy - ry - sTop),
                                size = Size(
                                    (rx * 2f + sLeft + sRight).coerceAtLeast(2f),
                                    (ry * 2f + sTop + sBottom).coerceAtLeast(2f)
                                ),
                                style = Stroke(
                                    width = 1.1f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
                                )
                            )
                        }
                        PowerWindowShape.GRADIENT -> {
                            val maxSpan = hypot(size.width, size.height)
                            // Vertical boundary line at cx (rotate = 0°)
                            drawLine(
                                color = Color.White,
                                start = Offset(cx, cy - maxSpan),
                                end = Offset(cx, cy + maxSpan),
                                strokeWidth = 1.6f
                            )
                            // Dashed insideSoftness and outsideSoftness vertical feather guides
                            val inSoftX = cx - rx * (inSoftFrac * 4f).coerceAtLeast(0.15f)
                            val outSoftX = cx + rx * (outSoftFrac * 4f).coerceAtLeast(0.15f)
                            drawLine(
                                color = accentColor.copy(alpha = 0.65f),
                                start = Offset(inSoftX, cy - maxSpan),
                                end = Offset(inSoftX, cy + maxSpan),
                                strokeWidth = 1.1f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
                            )
                            drawLine(
                                color = accentColor.copy(alpha = 0.85f),
                                start = Offset(outSoftX, cy - maxSpan),
                                end = Offset(outSoftX, cy + maxSpan),
                                strokeWidth = 1.2f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
                            )
                            // Horizontal gradient arrow from cx - rx to cx + rx
                            val arrowStart = Offset(cx - rx, cy)
                            val arrowEnd = Offset(cx + rx, cy)
                            drawLine(
                                color = ResolveColors.FairlightEqCyan,
                                start = arrowStart,
                                end = arrowEnd,
                                strokeWidth = 1.8f
                            )
                            val ah = 5.dp.toPx()
                            drawLine(ResolveColors.FairlightEqCyan, arrowEnd, Offset(arrowEnd.x - ah, arrowEnd.y - ah * 0.7f), 1.8f)
                            drawLine(ResolveColors.FairlightEqCyan, arrowEnd, Offset(arrowEnd.x - ah, arrowEnd.y + ah * 0.7f), 1.8f)
                            drawCircle(Color.White, radius = 3.2.dp.toPx(), center = arrowStart)
                            drawCircle(Color.White, radius = 3.2.dp.toPx(), center = arrowEnd)
                            drawCircle(accentColor, radius = 4.dp.toPx(), center = Offset(cx, cy))
                            val gradRotKnob = Offset(cx, cy - stemLen * 1.35f)
                            drawLine(Color.White.copy(alpha = 0.85f), Offset(cx, cy), gradRotKnob, strokeWidth = 1.4f)
                            drawCircle(ResolveColors.FairlightEqCyan, radius = 4.5.dp.toPx(), center = gradRotKnob)
                            drawCircle(Color.White, radius = 4.5.dp.toPx(), center = gradRotKnob, style = Stroke(width = 1f))
                        }
                        PowerWindowShape.POLYGON, PowerWindowShape.CURVE -> {
                            if (pw.points.size < 3) {
                                val poly = Path().apply {
                                    moveTo(cx, cy - ry)
                                    lineTo(cx + rx, cy - ry * 0.35f)
                                    lineTo(cx + rx * 0.72f, cy + ry)
                                    lineTo(cx - rx * 0.72f, cy + ry)
                                    lineTo(cx - rx, cy - ry * 0.35f)
                                    close()
                                }
                                drawPath(poly, Color.White, style = Stroke(width = 1.6f))
                            }
                            drawRect(
                                color = accentColor.copy(alpha = 0.65f),
                                topLeft = Offset(cx - rx - sLeft, cy - ry - sTop),
                                size = Size(
                                    (rx * 2f + sLeft + sRight).coerceAtLeast(2f),
                                    (ry * 2f + sTop + sBottom).coerceAtLeast(2f)
                                ),
                                style = Stroke(
                                    width = 1.1f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
                                )
                            )
                        }
                        PowerWindowShape.LINEAR -> {
                            drawRect(
                                color = Color.White,
                                topLeft = Offset(cx - rx, cy - ry),
                                size = Size(rx * 2f, ry * 2f),
                                style = Stroke(width = 1.6f)
                            )
                            drawRect(
                                color = accentColor.copy(alpha = 0.75f),
                                topLeft = Offset(cx - rx - sLeft, cy - ry - sTop),
                                size = Size(
                                    (rx * 2f + sLeft + sRight).coerceAtLeast(2f),
                                    (ry * 2f + sTop + sBottom).coerceAtLeast(2f)
                                ),
                                style = Stroke(
                                    width = 1.1f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
                                )
                            )
                        }
                    }

                    if (pw.shape != PowerWindowShape.GRADIENT) {
                        // Center pan dot + Top Rotation Stem & Knob + 4 Corner & 4 Edge-Midpoint Resize Handles + Soft 1..4 Handles
                        drawCircle(accentColor, radius = 4.dp.toPx(), center = Offset(cx, cy))
                        val rotKnobCenter = Offset(cx, cy - ry - stemLen)
                        drawLine(Color.White.copy(alpha = 0.85f), Offset(cx, cy - ry), rotKnobCenter, strokeWidth = 1.4f)
                        drawCircle(ResolveColors.FairlightEqCyan, radius = 4.5.dp.toPx(), center = rotKnobCenter)
                        drawCircle(Color.White, radius = 4.5.dp.toPx(), center = rotKnobCenter, style = Stroke(width = 1f))

                        listOf(
                            Offset(cx - rx, cy - ry),
                            Offset(cx + rx, cy - ry),
                            Offset(cx - rx, cy + ry),
                            Offset(cx + rx, cy + ry),
                            Offset(cx - rx, cy),
                            Offset(cx + rx, cy),
                            Offset(cx, cy - ry),
                            Offset(cx, cy + ry)
                        ).forEach { hPt ->
                            drawRect(
                                color = Color.White,
                                topLeft = Offset(hPt.x - handleSz * 0.5f, hPt.y - handleSz * 0.5f),
                                size = Size(handleSz, handleSz)
                            )
                            drawRect(
                                color = accentColor,
                                topLeft = Offset(hPt.x - handleSz * 0.5f, hPt.y - handleSz * 0.5f),
                                size = Size(handleSz, handleSz),
                                style = Stroke(width = 1f)
                            )
                        }

                        if (pw.shape == PowerWindowShape.CIRCLE || pw.shape == PowerWindowShape.LINEAR) {
                            val softHandles = listOf(
                                Offset(cx, cy - ry - max(sTop, minSoftOffPx)),
                                Offset(cx, cy + ry + max(sBottom, minSoftOffPx)),
                                Offset(cx - rx - max(sLeft, minSoftOffPx), cy),
                                Offset(cx + rx + max(sRight, minSoftOffPx), cy)
                            )
                            softHandles.forEach { sh ->
                                drawCircle(accentColor, radius = 3.4.dp.toPx(), center = sh)
                                drawCircle(Color.White, radius = 3.4.dp.toPx(), center = sh, style = Stroke(width = 0.9f))
                            }
                        }
                    }
                }
            }
        }

        // 24-Patch ColorChecker Target Grid Overlay (6 cols x 4 rows bilinear quad)
        if (isColorChartOverlay) {
            val cList = chartCorners.takeIf { it.size == 4 } ?: listOf(
                CurveControlPoint(0.20f, 0.22f),
                CurveControlPoint(0.80f, 0.22f),
                CurveControlPoint(0.80f, 0.78f),
                CurveControlPoint(0.20f, 0.78f)
            )
            val tl = cList[0]; val tr = cList[1]; val br = cList[2]; val bl = cList[3]
            fun bilerp(u: Float, v: Float): Offset {
                val tx = tl.x + (tr.x - tl.x) * u
                val ty = tl.y + (tr.y - tl.y) * u
                val bx = bl.x + (br.x - bl.x) * u
                val by = bl.y + (br.y - bl.y) * u
                return Offset((tx + (bx - tx) * v) * size.width, (ty + (by - ty) * v) * size.height)
            }
            val outer = Path().apply {
                val p0 = bilerp(0f, 0f); val p1 = bilerp(1f, 0f); val p2 = bilerp(1f, 1f); val p3 = bilerp(0f, 1f)
                moveTo(p0.x, p0.y); lineTo(p1.x, p1.y); lineTo(p2.x, p2.y); lineTo(p3.x, p3.y); close()
            }
            drawPath(outer, ResolveColors.FairlightEqCyan, style = Stroke(width = 1.8f))

            val macbeth = ColorGradingEngine.MACBETH_24_SRGB
            for (r in 0 until 4) {
                for (c in 0 until 6) {
                    val u0 = (c + 0.16f) / 6f
                    val u1 = (c + 0.84f) / 6f
                    val v0 = (r + 0.16f) / 4f
                    val v1 = (r + 0.84f) / 4f
                    val q0 = bilerp(u0, v0)
                    val q1 = bilerp(u1, v0)
                    val q2 = bilerp(u1, v1)
                    val q3 = bilerp(u0, v1)
                    val cellPath = Path().apply {
                        moveTo(q0.x, q0.y); lineTo(q1.x, q1.y); lineTo(q2.x, q2.y); lineTo(q3.x, q3.y); close()
                    }
                    drawPath(cellPath, Color.White.copy(alpha = 0.78f), style = Stroke(width = 1.1f))
                    val pIdx = (r * 6 + c) * 3
                    if (pIdx + 2 < macbeth.size) {
                        val refCol = Color(
                            red = macbeth[pIdx].coerceIn(0f, 1f),
                            green = macbeth[pIdx + 1].coerceIn(0f, 1f),
                            blue = macbeth[pIdx + 2].coerceIn(0f, 1f),
                            alpha = 0.95f
                        )
                        val sw = 7.dp.toPx()
                        drawRect(refCol, topLeft = q0, size = Size(sw, sw))
                        drawRect(Color.Black.copy(alpha = 0.7f), topLeft = q0, size = Size(sw, sw), style = Stroke(width = 0.8f))
                    }
                }
            }
            listOf(bilerp(0f, 0f), bilerp(1f, 0f), bilerp(1f, 1f), bilerp(0f, 1f)).forEach { pt ->
                drawCircle(ResolveColors.FairlightFxAmber, radius = 5.5.dp.toPx(), center = pt)
                drawCircle(Color.White, radius = 5.5.dp.toPx(), center = pt, style = Stroke(width = 1.2f))
            }
        }
    }

    // Live RGB Picker Readout HUD near hovered pixel
    val hovRgb = state.viewerHoveredRgb
    val hovCoord = state.viewerHoveredCoord
    if ((state.colorShowPickerRgbOverlay || isEyedropperActive) && hovRgb != null && hovCoord != null) {
        val r8 = (hovRgb.first * 255f).roundToInt().coerceIn(0, 255)
        val g8 = (hovRgb.second * 255f).roundToInt().coerceIn(0, 255)
        val b8 = (hovRgb.third * 255f).roundToInt().coerceIn(0, 255)
        val r10 = (hovRgb.first * 1023f).roundToInt().coerceIn(0, 1023)
        val g10 = (hovRgb.second * 1023f).roundToInt().coerceIn(0, 1023)
        val b10 = (hovRgb.third * 1023f).roundToInt().coerceIn(0, 1023)
        val hex = "#%02X%02X%02X".format(r8, g8, b8)
        val hudX = (frameBoxW * hovCoord.first + 12.dp).coerceIn(4.dp, (frameBoxW - 148.dp).coerceAtLeast(4.dp))
        val hudY = (frameBoxH * hovCoord.second + 12.dp).coerceIn(4.dp, (frameBoxH - 46.dp).coerceAtLeast(4.dp))

        Row(
            modifier = Modifier
                .offset(x = hudX, y = hudY)
                .background(Color(0xDD141418), RoundedCornerShape(4.dp))
                .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(r8, g8, b8))
                    .border(0.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(2.dp))
            )
            Column {
                Text(
                    text = "RGB $r8 $g8 $b8  $hex",
                    fontSize = 8.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Text(
                    text = "10b $r10 $g10 $b10",
                    fontSize = 7.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.FairlightEqCyan
                )
            }
        }
    }

    if (hasDisconnectedNode) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(6.dp)
                .background(Color(0xDD5A1D1B), RoundedCornerShape(4.dp))
                .border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = "Grade Disabled: Disconnected Node in Graph",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
        }
    }
}

/**
 * Cursor-anchored right-click context menu for the Color viewer (Grab Still, Wipe Source/Mode, Split Screen, Highlight, Unmix, Zoom, Bypass).
 * 日本語: スチル取得・ワイプ設定・分割比較・ハイライト・Unmix・ズーム・バイパスを切り替えるカラービューア右クリックメニュー。
 */
@Composable
internal fun ColorViewerContextMenuHost(
    expanded: Boolean,
    cursorOffsetPx: Offset,
    onDismissRequest: () -> Unit,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    videoClips: List<TimelineClip>,
    activeClip: TimelineClip?,
    isAnyWipeActive: Boolean,
    onGrabStill: () -> Unit
) {
    ResolveCursorContextMenu(
        expanded = expanded,
        cursorOffsetPx = cursorOffsetPx,
        onDismissRequest = onDismissRequest,
        items = listOf(
            ResolveContextMenuEntry(
                label = "Grab Still",
                shortcut = "Ctrl+Alt+G",
                isDividerAfter = true,
                onClick = onGrabStill
            ),
            ResolveContextMenuEntry(
                label = "Play Still / Reference Wipe",
                shortcut = "Ctrl+W",
                isChecked = isAnyWipeActive,
                onClick = {
                    controller.updateUi {
                        val next = !(it.colorReferenceWipeActive || it.colorSplitScreenWipe)
                        it.copy(
                            colorReferenceWipeActive = next,
                            colorSplitScreenWipe = next,
                            colorSplitScreenMode = if (next) SplitScreenCompareMode.OFF else it.colorSplitScreenMode
                        )
                    }
                }
            ),
            ResolveContextMenuEntry(
                label = "Reference Wipe Source",
                children = listOf(
                    ResolveContextMenuEntry(
                        label = "Gallery Still",
                        isChecked = state.colorWipeSourceMode != "Timeline",
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    colorPhotoUi = it.colorPhotoUi.copy(wipeSourceMode = "Gallery"),
                                    colorReferenceWipeActive = true,
                                    colorSplitScreenWipe = true,
                                    colorSplitScreenMode = SplitScreenCompareMode.OFF
                                )
                            }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Timeline Clip",
                        isChecked = state.colorWipeSourceMode == "Timeline",
                        isDividerAfter = videoClips.isNotEmpty(),
                        onClick = {
                            controller.updateUi {
                                val fallbackTlId = it.colorWipeTimelineClipId
                                    ?: videoClips.firstOrNull { c -> c.id != activeClip?.id }?.id
                                    ?: activeClip?.id
                                it.copy(
                                    colorPhotoUi = it.colorPhotoUi.copy(
                                        wipeSourceMode = "Timeline",
                                        wipeTimelineClipId = fallbackTlId
                                    ),
                                    colorReferenceWipeActive = true,
                                    colorSplitScreenWipe = true,
                                    colorSplitScreenMode = SplitScreenCompareMode.OFF
                                )
                            }
                        }
                    )
                ) + videoClips.take(8).mapIndexed { idx, c ->
                    ResolveContextMenuEntry(
                        label = "#%02d %s".format(idx + 1, c.name),
                        isChecked = state.colorWipeSourceMode == "Timeline" && state.colorWipeTimelineClipId == c.id,
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    colorPhotoUi = it.colorPhotoUi.copy(
                                        wipeSourceMode = "Timeline",
                                        wipeTimelineClipId = c.id
                                    ),
                                    colorReferenceWipeActive = true,
                                    colorSplitScreenWipe = true,
                                    colorSplitScreenMode = SplitScreenCompareMode.OFF,
                                    statusBannerMessage = "Timeline Wipe Reference: ${c.name}"
                                )
                            }
                        }
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = "Reference Wipe Mode",
                children = listOf(
                    ReferenceWipeMode.HORIZONTAL to "Horizontal",
                    ReferenceWipeMode.VERTICAL to "Vertical",
                    ReferenceWipeMode.DIAGONAL to "Diagonal",
                    ReferenceWipeMode.BOX to "Box",
                    ReferenceWipeMode.MIX to "Mix",
                    ReferenceWipeMode.DIFFERENCE to "Difference"
                ).mapIndexed { idx, (mode, lbl) ->
                    ResolveContextMenuEntry(
                        label = lbl,
                        isChecked = state.colorReferenceWipeMode == mode,
                        isDividerAfter = idx == 5,
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    colorReferenceWipeMode = mode,
                                    colorReferenceWipeActive = true,
                                    colorSplitScreenWipe = true,
                                    colorSplitScreenMode = SplitScreenCompareMode.OFF
                                )
                            }
                        }
                    )
                } + ResolveContextMenuEntry(
                    label = "Invert Wipe",
                    isChecked = state.colorReferenceWipeInvert,
                    onClick = {
                        controller.updateUi { it.copy(colorReferenceWipeInvert = !it.colorReferenceWipeInvert) }
                    }
                )
            ),
            ResolveContextMenuEntry(
                label = "Split Screen",
                children = listOf(
                    SplitScreenCompareMode.OFF to "Off",
                    SplitScreenCompareMode.SELECTED_CLIPS to "Selected Clips",
                    SplitScreenCompareMode.VERSIONS to "Versions",
                    SplitScreenCompareMode.GALLERY_STILLS to "Gallery Stills",
                    SplitScreenCompareMode.UNGRADED to "Selected Clip vs Original"
                ).map { (mode, lbl) ->
                    ResolveContextMenuEntry(
                        label = lbl,
                        isChecked = state.colorSplitScreenMode == mode,
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    colorSplitScreenMode = mode,
                                    colorReferenceWipeActive = if (mode != SplitScreenCompareMode.OFF) false else it.colorReferenceWipeActive,
                                    colorSplitScreenWipe = if (mode != SplitScreenCompareMode.OFF) false else it.colorSplitScreenWipe
                                )
                            }
                        }
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = "Highlight",
                children = listOf(
                    HighlightViewMode.OFF to "Off",
                    HighlightViewMode.COLOR to "Highlight",
                    HighlightViewMode.BW_MATTE to "Highlight B/W",
                    HighlightViewMode.DIFFERENCE to "Difference"
                ).map { (mode, lbl) ->
                    ResolveContextMenuEntry(
                        label = lbl,
                        isChecked = state.colorHighlightMode == mode,
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    colorHighlightMode = mode,
                                    colorHighlightMattePreview = mode != HighlightViewMode.OFF
                                )
                            }
                        }
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = "Unmix (Clean Node Input)",
                isChecked = state.colorUnmixActive,
                onClick = {
                    controller.updateUi {
                        val next = !it.colorUnmixActive
                        it.copy(
                            colorPhotoUi = it.colorPhotoUi.copy(unmixActive = next),
                            statusBannerMessage = if (next) "Unmix ON (Clean Node Input)" else "Unmix OFF"
                        )
                    }
                }
            ),
            ResolveContextMenuEntry(
                label = "Show Picker RGB Value",
                isChecked = state.colorShowPickerRgbOverlay,
                isDividerAfter = true,
                onClick = {
                    controller.updateUi { it.copy(colorShowPickerRgbOverlay = !it.colorShowPickerRgbOverlay) }
                }
            ),
            ResolveContextMenuEntry(
                label = "Zoom",
                isDividerAfter = true,
                children = listOf(
                    "Fit" to "Zoom to Fit",
                    "50%" to "50%",
                    "100%" to "100%",
                    "200%" to "200%"
                ).map { (preset, lbl) ->
                    ResolveContextMenuEntry(
                        label = lbl,
                        isChecked = state.viewerZoomPreset == preset,
                        onClick = {
                            controller.updateUi { it.copy(viewerZoomPreset = preset) }
                        }
                    )
                }
            ),
            ResolveContextMenuEntry(
                label = "Bypass Color and VFX",
                shortcut = "Shift+D",
                isChecked = state.bypassColorAndFusion,
                onClick = {
                    controller.updateUi {
                        val nextBypass = !it.bypassColorAndFusion
                        it.copy(
                            bypassColorAndFusion = nextBypass,
                            statusBannerMessage = if (nextBypass) "Bypass Color & VFX ON (Shift+D)" else "Bypass Color & VFX OFF (Shift+D)"
                        )
                    }
                }
            )
        )
    )
}

