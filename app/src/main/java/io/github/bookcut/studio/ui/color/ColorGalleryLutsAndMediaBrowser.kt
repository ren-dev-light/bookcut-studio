/**
 * Color Page Top Toolbar, Full-Screen Lightbox & Gallery/LUTs/MediaPool Left Browser (`ui.color`).
 *
 * Implements the Color workspace top bar (`Gallery`, `LUTs`, `Media Pool`, `Nodes`, `Effects`,
 * `Lightbox`, `Clips`, `Timeline` toggles), the full-screen `ColorLightboxFullScreen` shot-grid
 * inspection mode with rainbow grade badges, and `ColorUpperLeftBrowser` for managing Stills
 * albums, PowerGrade libraries, `.drx` import/export, built-in & custom 3D LUT previews, and media bins.
 *
 * 日本語 (Japanese):
 * BookCut Studio カラーページ上部ツールバー・フルスクリーンライトボックス・左ブラウザパネル (`ui.color`)。
 * 各種パネル表示切替を備える `ColorTopToolbar`、全タイムラインクリップのグレード状態を一覧比較できる
 * フルスクリーン `ColorLightboxFullScreen`、およびギャラリースチル／パワーグレード管理・`.drx` 入出力・
 * 内蔵／カスタム3D LUTプレビュー適用・メディアプール参照を行う `ColorUpperLeftBrowser` を提供します。
 */
package io.github.bookcut.studio.ui.color

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.state.SplitScreenCompareMode
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.max

/**
 * Top workspace bar for toggling Gallery, LUTs, Media Pool, Nodes, Effects, Lightbox, Clips, and Mini-Timeline panels.
 * 日本語: ギャラリー・LUT・メディアプール・ノード・エフェクト・ライトボックス・クリップ帯の表示を切り替える上部ツールバー。
 */
@Composable
internal fun ColorTopToolbar(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ResolveToolbarToggle(
            label = "Gallery",
            icon = Icons.Default.Palette,
            active = state.colorShowGallery,
            onClick = {
                controller.updateUi {
                    val next = !it.colorShowGallery
                    it.copy(
                        colorShowGallery = next,
                        colorShowLuts = if (next) false else it.colorShowLuts,
                        colorShowMediaPool = if (next) false else it.colorShowMediaPool
                    )
                }
            }
        )
        ResolveToolbarToggle(
            label = "LUTs",
            icon = Icons.Default.Layers,
            active = state.colorShowLuts,
            onClick = {
                controller.updateUi {
                    val next = !it.colorShowLuts
                    it.copy(
                        colorShowLuts = next,
                        colorShowGallery = if (next) false else it.colorShowGallery,
                        colorShowMediaPool = if (next) false else it.colorShowMediaPool
                    )
                }
            }
        )
        ResolveToolbarToggle(
            label = "Media Pool",
            icon = Icons.Default.Folder,
            active = state.colorShowMediaPool,
            onClick = {
                controller.updateUi {
                    val next = !it.colorShowMediaPool
                    it.copy(
                        colorShowMediaPool = next,
                        colorShowGallery = if (next) false else it.colorShowGallery,
                        colorShowLuts = if (next) false else it.colorShowLuts
                    )
                }
            }
        )
        ResolveToolbarToggle(
            label = "Clips",
            icon = Icons.Default.Movie,
            active = state.colorShowClips,
            onClick = { controller.updateUi { it.copy(colorShowClips = !it.colorShowClips) } }
        )

        Spacer(Modifier.weight(1f))
        Text(
            text = state.activeProject.name,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextPrimary
        )
        Spacer(Modifier.weight(1f))

        ResolveToolbarToggle(
            label = "Quick Export",
            icon = Icons.Default.Share,
            active = state.showQuickExportDialog,
            onClick = { controller.updateUi { it.copy(showQuickExportDialog = true) } }
        )
        ResolveToolbarToggle(
            label = "Timeline",
            icon = Icons.Default.Timeline,
            active = state.colorShowTimeline,
            onClick = { controller.updateUi { it.copy(colorShowTimeline = !it.colorShowTimeline) } }
        )
        ResolveToolbarToggle(
            label = "Nodes",
            icon = Icons.Default.AccountTree,
            active = state.colorShowNodes,
            onClick = { controller.updateUi { it.copy(colorShowNodes = !it.colorShowNodes) } }
        )
        ResolveToolbarToggle(
            label = "Effects",
            icon = Icons.Default.Build,
            active = state.colorShowEffects,
            onClick = { controller.updateUi { it.copy(colorShowEffects = !it.colorShowEffects) } }
        )
        ResolveToolbarToggle(
            label = "Lightbox",
            icon = Icons.Default.GridView,
            active = state.colorShowLightbox,
            onClick = { controller.updateUi { it.copy(colorShowLightbox = true) } }
        )
    }
}

/**
 * Full-Screen Lightbox Mode:
 * Mutates top bar to show ONLY `Color Controls` (left) | Project Name | `Lightbox` (right)
 * and renders a full-screen graded shot grid with rainbow grade badges!
 *
 * 日本語: 全タイムラインクリップのグレード適用状況をフルスクリーンのショットグリッドで一覧・選択できるライトボックス画面。
 */
@Composable
internal fun ColorLightboxFullScreen(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    clips: List<TimelineClip>,
    activeClip: TimelineClip? = null,
    activeClipId: String?,
    timelineId: String? = null,
    controller: ResolveController
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.PanelBodyBg)
    ) {
        // Mutated Top Bar: Color Controls | Project Name | Lightbox
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .background(ResolveColors.GlobalBarBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ResolveToolbarToggle(
                label = "Color Controls",
                icon = Icons.Default.Palette,
                active = false,
                onClick = { controller.updateUi { it.copy(colorShowLightbox = false) } }
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = project.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary
            )
            Spacer(Modifier.weight(1f))
            ResolveToolbarToggle(
                label = "Lightbox",
                icon = Icons.Default.GridView,
                active = true,
                onClick = { controller.updateUi { it.copy(colorShowLightbox = false) } }
            )
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        val context = LocalContext.current
        val activeTimeline = remember(project.timelines, timelineId, project.activeTimelineId) {
            project.timelines.firstOrNull { it.id == timelineId } ?: project.activeTimeline
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 190.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            itemsIndexed(clips, key = { idx, c -> "${idx}_${c.id}" }) { idx, clip ->
                val isSelected = clip.id == activeClipId
                val item = project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
                val srcFrame = clip.computeSourceFrameAt(clip.recordStartFrame)
                val effectiveGraph = remember(
                    clip.colorNodeGraph,
                    clip.useRemoteGrades,
                    item?.remoteColorNodeGraph,
                    clip.colorKeyframes,
                    project.sharedNodes
                ) {
                    resolveGraphSharedNodes(
                        ColorGradingEngine.resolveEffectiveClipGrade(clip, item, 0L).first,
                        project.sharedNodes
                    )
                }
                val gradedThumb = remember(
                    clip.id,
                    clip.colorGroupId,
                    clip.inputSizing,
                    item?.id,
                    item?.filePathOrUri,
                    item?.proceduralPatternId,
                    item?.photoVersions,
                    item?.activePhotoVersionIndex,
                    srcFrame,
                    effectiveGraph,
                    project.colorGroups,
                    project.sharedNodes,
                    project.settings,
                    state.customLutNames
                ) {
                    val (src, alreadyWorking) = TimelineFrameCompositor.decodeColorPageClipSourcePixels(
                        context,
                        project,
                        activeTimeline,
                        clip,
                        item,
                        clip.recordStartFrame,
                        192,
                        108,
                        customLuts = controller.customLuts
                    )
                    val out = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                        sourcePixels = src,
                        width = 192,
                        height = 108,
                        project = project,
                        clip = clip,
                        mediaItem = item,
                        customLuts = controller.customLuts,
                        applyRcmOutputTransform = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
                            !(clip.bypassColorManagement || item?.bypassColorManagement == true),
                        localClipFrame = 0L,
                        alreadyInTimelineWorkingSpace = alreadyWorking
                    )
                    createSafeColorBitmap(out, 192, 108)
                }
                val isGraded = effectiveGraph.isNonUnityGraded()
                var contextMenuOpen by remember(clip.id) { mutableStateOf(false) }
                var contextMenuOffset by remember(clip.id) { mutableStateOf(Offset.Zero) }

                Box {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.SubToolbarBg)
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                shape = RoundedCornerShape(4.dp)
                            )
                            .middleClickCopyClipGrade(
                                donorClip = clip,
                                activeClip = activeClip,
                                timelineId = timelineId,
                                project = project,
                                controller = controller
                            )
                            .desktopContextMenu { off ->
                                contextMenuOffset = off
                                contextMenuOpen = true
                            }
                            .clickable {
                                controller.updateUi {
                                    it.copy(selectedTimelineClipIds = setOf(clip.id), colorShowLightbox = false)
                                }
                                controller.seekTimelineFrame(clip.recordStartFrame)
                            }
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(108.dp)) {
                            Image(
                                bitmap = gradedThumb,
                                contentDescription = clip.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            if (clip.clipColor.isNotBlank()) {
                                resolveClipColorOrNull(clip.clipColor)?.let { cc ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(3.dp)
                                            .align(Alignment.TopCenter)
                                            .background(cc)
                                    )
                                }
                            }
                            if (isGraded) {
                                RainbowGradeBadge(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(6.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "%02d  %s%s".format(idx + 1, if (clip.isNodeGraphLocked) "🔒 " else "", clip.name),
                                fontSize = 10.sp,
                                color = ResolveColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (clip.useRemoteGrades) "R·${effectiveGraph.nodes.size}N" else "${effectiveGraph.nodes.size}N",
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (clip.useRemoteGrades) ResolveColors.FairlightFxAmber else ResolveColors.ColorRgbPortGreen
                            )
                        }
                    }
                    ClipThumbnailGradeContextMenu(
                        expanded = contextMenuOpen,
                        cursorOffsetPx = contextMenuOffset,
                        onDismiss = { contextMenuOpen = false },
                        clickedClip = clip,
                        activeClip = activeClip,
                        timelineId = timelineId,
                        project = project,
                        state = state,
                        controller = controller
                    )
                }
            }
        }
    }
}

/**
 * Upper-left browser hosting Gallery Stills / PowerGrades (with `.drx` import/export), 3D LUT catalog, and Media Pool view.
 * 日本語: ギャラリースチル／パワーグレード（`.drx` 入出力対応）、3D LUTカタログ、メディアプールを切り替えて表示する左上ブラウザパネル。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ColorUpperLeftBrowser(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    project: ResolveProject,
    activeMediaItem: MediaPoolItem?,
    sourceFrame: Long,
    activeGalleryAlbum: String = "Stills 1",
    onSelectGalleryAlbum: (String) -> Unit = {},
    onGrabStill: () -> Unit,
    onGrabOneStillPerScene: () -> Unit = {},
    onRenameStill: (String, String) -> Unit = { _, _ -> },
    onApplyStill: (GalleryStill) -> Unit,
    onAppendStill: (GalleryStill) -> Unit,
    onShotMatchStill: (GalleryStill) -> Unit = {},
    onDeleteStill: (String) -> Unit,
    onApplyBuiltInLut: (String, String) -> Unit,
    onApplyLutToNewSerialNode: (String, String) -> Unit = { _, _ -> },
    onExportCubeLut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selectedStillId by remember { mutableStateOf<String?>(null) }
    var lastStillCardRightClickNano by remember { mutableLongStateOf(0L) }
    var galleryBgMenuOpen by remember { mutableStateOf(false) }
    var galleryBgMenuOffset by remember { mutableStateOf(Offset.Zero) }
    var renamingStill by remember { mutableStateOf<GalleryStill?>(null) }
    var renameStillBuffer by remember { mutableStateOf("") }
    var previewingStillNodeGraph by remember { mutableStateOf<GalleryStill?>(null) }

    fun exportStillDrxAndPng(still: GalleryStill) {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val exportDir = java.io.File(baseDir, "GalleryStills").apply { mkdirs() }
        val safeLabel = still.label.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { still.id }
        val drxFile = java.io.File(exportDir, "$safeLabel.drx")
        val pngFile = java.io.File(exportDir, "$safeLabel.png")
        runCatching {
            val serialized = colorDrxJson.encodeToString(GalleryStill.serializer(), still)
            drxFile.writeText(serialized)

            val (pw, ph, argbArr) = if (still.previewArgbThumb.isNotEmpty() && still.thumbWidth > 0 && still.thumbHeight > 0) {
                Triple(still.thumbWidth, still.thumbHeight, still.previewArgbThumb.toIntArray())
            } else {
                val stillMedia = still.sourceMediaId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } } ?: activeMediaItem
                val effFrame = if (still.sourceMediaId != null) still.sourceFrameOffset else sourceFrame
                val w = 160
                val h = 90
                val raw = RealMediaDecoder.decodeFramePixels(
                    context = context,
                    item = stillMedia,
                    frameIndex = effFrame,
                    width = w,
                    height = h,
                    scalingPreset = project.settings.inputMismatchBehavior,
                    precision = DecodePrecision.FAST_SCRUB
                )
                val graded = ColorGradingEngine.evaluateNodeGraph(
                    sourcePixels = raw,
                    width = w,
                    height = h,
                    graph = still.nodeGraph,
                    customLuts = controller.customLuts,
                    sharedNodes = project.sharedNodes,
                    lut3dInterpolation = project.settings.lut3dInterpolation
                )
                Triple(w, h, graded)
            }
            val safeSize = pw * ph
            val safePx = if (argbArr.size >= safeSize) argbArr else IntArray(safeSize) { i -> argbArr.getOrElse(i) { 0xFF000000.toInt() } }
            val bmp = Bitmap.createBitmap(safePx, pw, ph, Bitmap.Config.ARGB_8888)
            pngFile.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            controller.updateUi {
                it.copy(statusBannerMessage = "Exported Still ${still.label} to ${drxFile.absolutePath}")
            }
        }.onFailure { err ->
            controller.updateUi {
                it.copy(statusBannerMessage = "Failed to export .drx: ${err.message ?: "I/O error"}")
            }
        }
    }

    fun importStillsDrx() {
        val candidateDirs = listOfNotNull(
            context.getExternalFilesDir(null)?.let { java.io.File(it, "GalleryStills") },
            java.io.File(context.filesDir, "GalleryStills"),
            context.getExternalFilesDir(null),
            context.filesDir
        ).distinctBy { it.absolutePath }

        val drxFiles = candidateDirs
            .flatMap { dir -> dir.listFiles()?.filter { f -> f.isFile && f.extension.equals("drx", ignoreCase = true) }.orEmpty() }
            .distinctBy { it.absolutePath }
            .sortedBy { it.name }

        if (drxFiles.isEmpty()) {
            val primaryDir = java.io.File(context.getExternalFilesDir(null) ?: context.filesDir, "GalleryStills")
            controller.updateUi {
                it.copy(statusBannerMessage = "No .drx files found in ${primaryDir.absolutePath}")
            }
            return
        }

        val isPg = activeGalleryAlbum == "Gallery Grade 1"
        val imported = drxFiles.mapIndexedNotNull { idx, file ->
            runCatching {
                val text = file.readText()
                val parsed = runCatching {
                    colorDrxJson.decodeFromString(GalleryStill.serializer(), text)
                }.getOrElse {
                    val graphOnly = colorDrxJson.decodeFromString(ColorNodeGraph.serializer(), text)
                    GalleryStill(
                        id = "still_drx_${System.nanoTime()}_$idx",
                        label = file.nameWithoutExtension.ifBlank { "1.1.${idx + 1}" },
                        timecode = "01:00:00:00",
                        albumName = activeGalleryAlbum,
                        isPowerGrade = isPg,
                        nodeGraph = graphOnly
                    )
                }
                val pngCompanion = java.io.File(file.parentFile, "${file.nameWithoutExtension}.png")
                val (tw, th, thumbList) = if (parsed.previewArgbThumb.isNotEmpty() && parsed.thumbWidth > 0 && parsed.thumbHeight > 0) {
                    Triple(parsed.thumbWidth, parsed.thumbHeight, parsed.previewArgbThumb)
                } else if (pngCompanion.exists()) {
                    val decoded = android.graphics.BitmapFactory.decodeFile(pngCompanion.absolutePath)
                    if (decoded != null && decoded.width > 0 && decoded.height > 0) {
                        val scaled = Bitmap.createScaledBitmap(decoded, 160, 90, true)
                        val arr = IntArray(160 * 90)
                        scaled.getPixels(arr, 0, 160, 0, 0, 160, 90)
                        Triple(160, 90, arr.toList())
                    } else Triple(0, 0, emptyList())
                } else Triple(0, 0, emptyList())

                parsed.copy(
                    id = "still_drx_${System.nanoTime()}_$idx",
                    albumName = activeGalleryAlbum,
                    isPowerGrade = isPg,
                    nodeGraph = cloneColorNodeGraphFreshIds(parsed.nodeGraph),
                    thumbWidth = tw,
                    thumbHeight = th,
                    previewArgbThumb = thumbList
                )
            }.getOrNull()
        }

        if (imported.isEmpty()) {
            controller.updateUi {
                it.copy(statusBannerMessage = "Could not parse .drx still files")
            }
            return
        }

        if (isPg) {
            controller.updateUi {
                it.copy(
                    powerGradeStills = it.powerGradeStills + imported,
                    statusBannerMessage = "Imported ${imported.size} Gallery Still(s) (.drx)"
                )
            }
        } else {
            controller.mutateProject(
                domain = UndoStackDomain.COLOR_AND_PHOTO,
                bannerMessage = "Imported ${imported.size} Gallery Still(s) (.drx)"
            ) { proj ->
                proj.copy(galleryStills = proj.galleryStills + imported)
            }
        }
        selectedStillId = imported.last().id
    }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        when {
            state.colorShowGallery -> {
                ResolvePanelHeader(title = "Gallery", subtitle = activeGalleryAlbum) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ResolvePillButton(
                            text = "Import .drx",
                            height = 20.dp,
                            onClick = ::importStillsDrx
                        )
                        ResolvePillButton(
                            text = "Grab Still",
                            isPrimaryAccent = true,
                            height = 20.dp,
                            onClick = onGrabStill
                        )
                    }
                }
                // Album Switcher Bar: Stills 1 (Project-local) vs Gallery Grade 1 (Cross-project persistent)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        "Stills 1" to project.galleryStills.size,
                        "Gallery Grade 1" to state.powerGradeStills.size
                    ).forEach { (albumName, count) ->
                        val selected = activeGalleryAlbum == albumName
                        Text(
                            text = "$albumName ($count)",
                            fontSize = 9.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) Color.White else ResolveColors.TextSecondary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (selected) ResolveColors.CoralRed.copy(alpha = 0.85f)
                                    else ResolveColors.ElevatedCardBg
                                )
                                .clickable { onSelectGalleryAlbum(albumName) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                val displayedStills = if (activeGalleryAlbum == "Gallery Grade 1") {
                    state.powerGradeStills
                } else {
                    project.galleryStills
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .desktopContextMenu { off ->
                            if (System.nanoTime() - lastStillCardRightClickNano < 80_000_000L) return@desktopContextMenu
                            galleryBgMenuOffset = off
                            galleryBgMenuOpen = true
                        }
                ) {
                    if (displayedStills.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("No stills in $activeGalleryAlbum", fontSize = 13.sp, color = ResolveColors.TextDisabled)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ResolvePillButton(text = "Grab Still from Viewer", isPrimaryAccent = true, onClick = onGrabStill)
                                    ResolvePillButton(text = "Import .drx", onClick = ::importStillsDrx)
                                }
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 120.dp),
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(displayedStills, key = { idx, s -> "${idx}_${s.id}" }) { _, still ->
                                val isRefSelected = (state.colorReferenceWipeActive || state.colorSplitScreenWipe) &&
                                    state.colorWipeSourceMode != "Timeline" &&
                                    state.colorReferenceStillId == still.id
                                val isStillSelected = selectedStillId == still.id
                                var stillMenuOpen by remember(still.id) { mutableStateOf(false) }
                                var stillMenuOffset by remember(still.id) { mutableStateOf(Offset.Zero) }
                                val stillMedia = remember(still.sourceMediaId, project.mediaPool, activeMediaItem) {
                                    still.sourceMediaId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
                                        ?: activeMediaItem
                                }
                                val effectiveStillFrame = if (still.sourceMediaId != null) still.sourceFrameOffset else sourceFrame
                                val stillBmp = remember(
                                    still.id,
                                    still.previewArgbThumb,
                                    still.sourceMediaId,
                                    effectiveStillFrame,
                                    stillMedia?.id,
                                    stillMedia?.filePathOrUri,
                                    stillMedia?.photoVersions,
                                    stillMedia?.activePhotoVersionIndex,
                                    still.nodeGraph,
                                    project.sharedNodes,
                                    project.settings.lut3dInterpolation,
                                    state.customLutNames
                                ) {
                                    if (still.previewArgbThumb.isNotEmpty() && still.thumbWidth > 0 && still.thumbHeight > 0) {
                                        createSafeColorBitmap(still.previewArgbThumb.toIntArray(), still.thumbWidth, still.thumbHeight)
                                    } else {
                                        var basePx = RealMediaDecoder.decodeFramePixels(
                                            context = context,
                                            item = stillMedia,
                                            frameIndex = effectiveStillFrame,
                                            width = 160,
                                            height = 90,
                                            scalingPreset = project.settings.inputMismatchBehavior,
                                            precision = DecodePrecision.FAST_SCRUB
                                        )
                                        if (stillMedia != null &&
                                            (stillMedia.type == MediaItemType.STILL_IMAGE || stillMedia.type == MediaItemType.RAW_PHOTO) &&
                                            stillMedia.photoVersions.isNotEmpty()
                                        ) {
                                            val pv = stillMedia.photoVersions[
                                                stillMedia.activePhotoVersionIndex.coerceIn(0, stillMedia.photoVersions.lastIndex)
                                            ]
                                            basePx = ColorGradingEngine.evaluatePhotoVersion(
                                                basePx,
                                                160,
                                                90,
                                                stillMedia.isRawStill || stillMedia.type == MediaItemType.RAW_PHOTO,
                                                pv,
                                                customLuts = controller.customLuts,
                                                sharedNodes = project.sharedNodes
                                            )
                                        }
                                        val graded = ColorGradingEngine.evaluateNodeGraph(
                                            sourcePixels = basePx,
                                            width = 160,
                                            height = 90,
                                            graph = still.nodeGraph,
                                            customLuts = controller.customLuts,
                                            sharedNodes = project.sharedNodes,
                                            lut3dInterpolation = project.settings.lut3dInterpolation
                                        )
                                        createSafeColorBitmap(graded, 160, 90)
                                    }
                                }
                                val latestStill by rememberUpdatedState(still)
                                val latestOnApplyStill by rememberUpdatedState(onApplyStill)
                                Box {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(ResolveColors.SubToolbarBg)
                                            .border(
                                                width = when {
                                                    isStillSelected -> 1.8.dp
                                                    isRefSelected -> 1.5.dp
                                                    else -> 1.dp
                                                },
                                                color = when {
                                                    isStillSelected -> ResolveColors.CoralRed
                                                    isRefSelected -> ResolveColors.FairlightEqCyan
                                                    else -> ResolveColors.SubtleBorder
                                                },
                                                shape = RoundedCornerShape(4.dp)
                                            )
                                            .pointerInput(still.id) {
                                                awaitPointerEventScope {
                                                    while (true) {
                                                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                                                        if (ev.type == PointerEventType.Press && ev.buttons.isTertiaryPressed) {
                                                            ev.changes.forEach { it.consume() }
                                                            val curStill = latestStill
                                                            selectedStillId = curStill.id
                                                            latestOnApplyStill(curStill)
                                                        }
                                                    }
                                                }
                                            }
                                            .desktopContextMenu { offsetPx ->
                                                lastStillCardRightClickNano = System.nanoTime()
                                                selectedStillId = still.id
                                                stillMenuOffset = offsetPx
                                                stillMenuOpen = true
                                            }
                                            .combinedClickable(
                                                onClick = {
                                                    selectedStillId = still.id
                                                    controller.updateUi {
                                                        it.copy(
                                                            colorReferenceStillId = still.id,
                                                            colorPhotoUi = it.colorPhotoUi.copy(wipeSourceMode = "Gallery")
                                                        )
                                                    }
                                                },
                                                onDoubleClick = {
                                                    selectedStillId = still.id
                                                    controller.updateUi {
                                                        val curActive = it.colorReferenceWipeActive || it.colorSplitScreenWipe
                                                        val next = if (it.colorReferenceStillId == still.id && it.colorWipeSourceMode != "Timeline") !curActive else true
                                                        it.copy(
                                                            colorReferenceStillId = still.id,
                                                            colorPhotoUi = it.colorPhotoUi.copy(wipeSourceMode = "Gallery"),
                                                            colorReferenceWipeActive = next,
                                                            colorSplitScreenWipe = next,
                                                            colorSplitScreenMode = if (next) SplitScreenCompareMode.OFF else it.colorSplitScreenMode
                                                        )
                                                    }
                                                }
                                            )
                                            .padding(4.dp)
                                    ) {
                                        Image(
                                            bitmap = stillBmp,
                                            contentDescription = still.label,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(2.dp))
                                        )
                                        Spacer(Modifier.height(3.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = still.label,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = ResolveColors.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Delete Still",
                                                tint = ResolveColors.TextMuted,
                                                modifier = Modifier.size(11.dp).clickable { onDeleteStill(still.id) }
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Apply",
                                                fontSize = 8.sp,
                                                color = ResolveColors.CoralRed,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(ResolveColors.ElevatedCardBg)
                                                    .clickable {
                                                        selectedStillId = still.id
                                                        onApplyStill(still)
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                            Text(
                                                text = "+Append",
                                                fontSize = 8.sp,
                                                color = ResolveColors.ColorRgbPortGreen,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(ResolveColors.ElevatedCardBg)
                                                    .clickable {
                                                        selectedStillId = still.id
                                                        onAppendStill(still)
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                            Text(
                                                text = "Ref",
                                                fontSize = 8.sp,
                                                color = if (isRefSelected) Color.White else ResolveColors.FairlightEqCyan,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(if (isRefSelected) ResolveColors.FairlightEqCyan.copy(alpha = 0.55f) else ResolveColors.ElevatedCardBg)
                                                    .clickable {
                                                        controller.updateUi {
                                                            val curActive = it.colorReferenceWipeActive || it.colorSplitScreenWipe
                                                            val next = if (it.colorReferenceStillId == still.id && it.colorWipeSourceMode != "Timeline") !curActive else true
                                                            it.copy(
                                                                colorReferenceStillId = still.id,
                                                                colorPhotoUi = it.colorPhotoUi.copy(wipeSourceMode = "Gallery"),
                                                                colorReferenceWipeActive = next,
                                                                colorSplitScreenWipe = next,
                                                                colorSplitScreenMode = if (next) SplitScreenCompareMode.OFF else it.colorSplitScreenMode
                                                            )
                                                        }
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                        Text(still.timecode, fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                                    }

                                    ResolveCursorContextMenu(
                                        expanded = stillMenuOpen,
                                        cursorOffsetPx = stillMenuOffset,
                                        onDismissRequest = { stillMenuOpen = false },
                                        items = listOf(
                                            ResolveContextMenuEntry(
                                                label = "Apply Grade",
                                                onClick = {
                                                    selectedStillId = still.id
                                                    onApplyStill(still)
                                                }
                                            ),
                                            ResolveContextMenuEntry(
                                                label = "Append Node Graph",
                                                onClick = {
                                                    selectedStillId = still.id
                                                    onAppendStill(still)
                                                }
                                            ),
                                            ResolveContextMenuEntry(
                                                label = if (state.userPreferences.uiLanguage.startsWith("ja", ignoreCase = true)) {
                                                    "このクリップにショットマッチ"
                                                } else {
                                                    "Shot Match to This Clip"
                                                },
                                                onClick = {
                                                    selectedStillId = still.id
                                                    onShotMatchStill(still)
                                                }
                                            ),
                                            ResolveContextMenuEntry(
                                                label = "Set as Reference Wipe Still",
                                                isDividerAfter = true,
                                                onClick = {
                                                    selectedStillId = still.id
                                                    controller.updateUi {
                                                        it.copy(
                                                            colorReferenceStillId = still.id,
                                                            colorPhotoUi = it.colorPhotoUi.copy(wipeSourceMode = "Gallery"),
                                                            colorReferenceWipeActive = true,
                                                            colorSplitScreenWipe = true,
                                                            colorSplitScreenMode = SplitScreenCompareMode.OFF,
                                                            statusBannerMessage = "Reference Wipe Still: ${still.label}"
                                                        )
                                                    }
                                                }
                                            ),
                                            ResolveContextMenuEntry(
                                                label = "Change Label...",
                                                onClick = {
                                                    renameStillBuffer = still.label
                                                    renamingStill = still
                                                }
                                            ),
                                            ResolveContextMenuEntry(
                                                label = "Display Node Graph",
                                                isDividerAfter = true,
                                                onClick = {
                                                    previewingStillNodeGraph = still
                                                }
                                            ),
                                            ResolveContextMenuEntry(
                                                label = "Export Still (.drx + .png)",
                                                onClick = { exportStillDrxAndPng(still) }
                                            ),
                                            ResolveContextMenuEntry(
                                                label = "Import Still (.drx)",
                                                isDividerAfter = true,
                                                onClick = ::importStillsDrx
                                            ),
                                            ResolveContextMenuEntry(
                                                label = "Delete Still",
                                                onClick = { onDeleteStill(still.id) }
                                            )
                                        )
                                    )
                                }
                            }
                        }
                    }

                    ResolveCursorContextMenu(
                        expanded = galleryBgMenuOpen,
                        cursorOffsetPx = galleryBgMenuOffset,
                        onDismissRequest = { galleryBgMenuOpen = false },
                        items = listOf(
                            ResolveContextMenuEntry(
                                label = "Grab Still",
                                shortcut = "Ctrl+Alt+G",
                                onClick = onGrabStill
                            ),
                            ResolveContextMenuEntry(
                                label = "One Still Per Scene",
                                onClick = onGrabOneStillPerScene
                            ),
                            ResolveContextMenuEntry(
                                label = "Import Still (.drx)...",
                                isDividerAfter = true,
                                onClick = ::importStillsDrx
                            ),
                            ResolveContextMenuEntry(
                                label = "Clear Reference Wipe",
                                enabled = state.colorReferenceWipeActive || state.colorSplitScreenWipe,
                                onClick = {
                                    controller.updateUi {
                                        it.copy(
                                            colorReferenceWipeActive = false,
                                            colorSplitScreenWipe = false,
                                            statusBannerMessage = "Cleared Reference Wipe"
                                        )
                                    }
                                }
                            )
                        )
                    )
                }
            }

            state.colorShowLuts -> {
                val catalogEntries = remember { BuiltInLuts.catalog.entries.toList() }
                val lutBasePixels = remember(
                    activeMediaItem?.id,
                    activeMediaItem?.filePathOrUri,
                    activeMediaItem?.proceduralPatternId,
                    sourceFrame
                ) {
                    RealMediaDecoder.decodeFramePixels(
                        context = context,
                        item = activeMediaItem,
                        frameIndex = sourceFrame,
                        width = 112,
                        height = 64,
                        scalingPreset = project.settings.inputMismatchBehavior,
                        precision = DecodePrecision.FAST_SCRUB
                    )
                }
                ResolvePanelHeader(
                    title = "LUTs",
                    subtitle = "${state.customLutNames.size + catalogEntries.size} 3D"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ResolvePillButton(
                            text = "+ Import .cube",
                            isPrimaryAccent = true,
                            height = 20.dp,
                            onClick = { controller.requestImportCubeLut() }
                        )
                        ResolvePillButton(
                            text = "Export 33pt .cube",
                            height = 20.dp,
                            onClick = onExportCubeLut
                        )
                        ResolvePillButton(
                            text = "Clear",
                            height = 20.dp,
                            onClick = { onApplyBuiltInLut("", "") }
                        )
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 114.dp),
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.customLutNames.isNotEmpty()) {
                        item(key = "header_custom_luts", span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                text = "Custom / Generated LUTs (${state.customLutNames.size})",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.FairlightEqCyan
                            )
                        }
                        itemsIndexed(
                            state.customLutNames,
                            key = { idx, lutName -> "custom_${idx}_$lutName" }
                        ) { _, lutName ->
                            var customLutMenuOpen by remember(lutName) { mutableStateOf(false) }
                            var customLutMenuOffset by remember(lutName) { mutableStateOf(Offset.Zero) }
                            val previewBmp = remember(lutBasePixels, lutName, state.customLutNames, project.settings.lut3dInterpolation) {
                                val lutGraph = ColorNodeGraph(
                                    nodes = listOf(ColorNode(id = "n1", lutName = lutName, lutPathOrBuiltInId = lutName)),
                                    connections = listOf(
                                        ColorGraphConnection("ci", "source", "n1"),
                                        ColorGraphConnection("co", "n1", "output")
                                    )
                                )
                                val graded = ColorGradingEngine.evaluateNodeGraph(
                                    sourcePixels = lutBasePixels,
                                    width = 112,
                                    height = 64,
                                    graph = lutGraph,
                                    customLuts = controller.customLuts,
                                    lut3dInterpolation = project.settings.lut3dInterpolation
                                )
                                createSafeColorBitmap(graded, 112, 64)
                            }
                            Box {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(ResolveColors.SubToolbarBg)
                                        .border(1.dp, ResolveColors.FairlightEqCyan.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                                        .desktopContextMenu { offsetPx ->
                                            customLutMenuOffset = offsetPx
                                            customLutMenuOpen = true
                                        }
                                        .clickable { onApplyBuiltInLut(lutName, lutName) }
                                        .padding(4.dp)
                                ) {
                                    Image(
                                        bitmap = previewBmp,
                                        contentDescription = lutName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(2.dp))
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = lutName,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.TextPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                ResolveCursorContextMenu(
                                    expanded = customLutMenuOpen,
                                    cursorOffsetPx = customLutMenuOffset,
                                    onDismissRequest = { customLutMenuOpen = false },
                                    items = listOf(
                                        ResolveContextMenuEntry(
                                            label = "Apply LUT to Current Node",
                                            onClick = { onApplyBuiltInLut(lutName, lutName) }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = "Apply LUT to New Serial Node",
                                            onClick = { onApplyLutToNewSerialNode(lutName, lutName) }
                                        )
                                    )
                                )
                            }
                        }
                    }

                    item(key = "header_builtin_luts", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = "Built-In Studio 3D LUTs",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextMuted
                        )
                    }
                    itemsIndexed(catalogEntries, key = { idx, e -> "builtin_${idx}_${e.key}" }) { _, (lutKey, cube) ->
                        var builtinLutMenuOpen by remember(lutKey) { mutableStateOf(false) }
                        var builtinLutMenuOffset by remember(lutKey) { mutableStateOf(Offset.Zero) }
                        val previewBmp = remember(lutBasePixels, lutKey, project.settings.lut3dInterpolation) {
                            val lutGraph = ColorNodeGraph(
                                nodes = listOf(ColorNode(id = "n1", lutName = cube.title, lutPathOrBuiltInId = lutKey)),
                                connections = listOf(
                                    ColorGraphConnection("ci", "source", "n1"),
                                    ColorGraphConnection("co", "n1", "output")
                                )
                            )
                            val graded = ColorGradingEngine.evaluateNodeGraph(
                                sourcePixels = lutBasePixels,
                                width = 112,
                                height = 64,
                                graph = lutGraph,
                                lut3dInterpolation = project.settings.lut3dInterpolation
                            )
                            createSafeColorBitmap(graded, 112, 64)
                        }
                        Box {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(ResolveColors.SubToolbarBg)
                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                    .desktopContextMenu { offsetPx ->
                                        builtinLutMenuOffset = offsetPx
                                        builtinLutMenuOpen = true
                                    }
                                    .clickable { onApplyBuiltInLut(lutKey, cube.title) }
                                    .padding(4.dp)
                            ) {
                                Image(
                                    bitmap = previewBmp,
                                    contentDescription = cube.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(2.dp))
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = cube.title,
                                    fontSize = 9.sp,
                                    color = ResolveColors.TextPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            ResolveCursorContextMenu(
                                expanded = builtinLutMenuOpen,
                                cursorOffsetPx = builtinLutMenuOffset,
                                onDismissRequest = { builtinLutMenuOpen = false },
                                items = listOf(
                                    ResolveContextMenuEntry(
                                        label = "Apply LUT to Current Node",
                                        onClick = { onApplyBuiltInLut(lutKey, cube.title) }
                                    ),
                                    ResolveContextMenuEntry(
                                        label = "Apply LUT to New Serial Node",
                                        onClick = { onApplyLutToNewSerialNode(lutKey, cube.title) }
                                    )
                                )
                            )
                        }
                    }
                }
            }

            else -> {
                ResolvePanelHeader(title = "Media Pool", subtitle = "Master")
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(project.mediaPool, key = { idx, item -> "${idx}_${item.id}" }) { _, item ->
                        val isPoolSelected = item.id in state.selectedMediaPoolItemIds
                        val thumbBmp = RealMediaDecoder.rememberMediaThumbnailBitmap(item, width = 56, height = 32)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (isPoolSelected) ResolveColors.CoralRed.copy(alpha = 0.22f) else ResolveColors.SubToolbarBg,
                                    RoundedCornerShape(3.dp)
                                )
                                .border(
                                    width = if (isPoolSelected) 1.dp else 0.dp,
                                    color = if (isPoolSelected) ResolveColors.CoralRed else Color.Transparent,
                                    shape = RoundedCornerShape(3.dp)
                                )
                                .clickable {
                                    controller.updateUi {
                                        it.copy(
                                            selectedMediaPoolItemIds = setOf(item.id),
                                            sourceViewerMediaId = item.id
                                        )
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Image(
                                bitmap = thumbBmp,
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(42.dp, 24.dp).clip(RoundedCornerShape(2.dp))
                            )
                            Text(
                                text = item.name,
                                fontSize = 10.sp,
                                color = ResolveColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text("${item.width}x${item.height}", fontSize = 9.sp, color = ResolveColors.TextMuted)
                        }
                    }
                }
            }
        }
    }

    val stillBeingRenamed = renamingStill
    if (stillBeingRenamed != null) {
        AlertDialog(
            onDismissRequest = {
                renamingStill = null
                controller.updateUi { it.copy(isTextFieldFocused = false) }
            },
            containerColor = ResolveColors.ElevatedCardBg,
            title = {
                Text("Change Still Label", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            },
            text = {
                ResolveTextField(
                    value = renameStillBuffer,
                    onValueChange = { renameStillBuffer = it },
                    placeholder = "Still Label",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRenameStill(stillBeingRenamed.id, renameStillBuffer)
                        renamingStill = null
                        controller.updateUi { it.copy(isTextFieldFocused = false) }
                    }
                ) {
                    Text("OK", color = ResolveColors.CoralRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        renamingStill = null
                        controller.updateUi { it.copy(isTextFieldFocused = false) }
                    }
                ) {
                    Text("Cancel", color = ResolveColors.TextSecondary)
                }
            }
        )
    }

    val previewStill = previewingStillNodeGraph
    if (previewStill != null) {
        AlertDialog(
            onDismissRequest = { previewingStillNodeGraph = null },
            containerColor = ResolveColors.ElevatedCardBg,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Node Graph — ${previewStill.label}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                    Text(
                        text = "${previewStill.nodeGraph.nodes.size} Node(s) · ${previewStill.timecode}",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.FairlightEqCyan
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    previewStill.nodeGraph.nodes.sortedBy { it.nodeNumber }.forEach { node ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "#%02d  %s%s".format(
                                        node.nodeNumber,
                                        node.type.label,
                                        if (node.label.isNotBlank()) " — \"${node.label}\"" else ""
                                    ),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (!node.enabled) ResolveColors.TextMuted else ResolveColors.TextPrimary
                                )
                                Text(
                                    text = if (!node.enabled) "BYPASSED" else "ACTIVE",
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (!node.enabled) ResolveColors.CoralRed else ResolveColors.ColorRgbPortGreen
                                )
                            }
                            Text(
                                text = "Lift %.2f  Gamma %.2f  Gain %.2f  Sat %.1f  Temp %.0f  Tint %.0f".format(
                                    node.liftY, node.gammaY, node.gainY, node.saturation, node.temp, node.tint
                                ),
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextSecondary
                            )
                            val extras = buildList {
                                if (node.lutName.isNotBlank()) add("LUT: ${node.lutName}")
                                if (node.cst.enabled) add("CST: ${node.cst.inputColorSpace.displayName} → ${node.cst.outputColorSpace.displayName}")
                                if (node.powerWindow.enabled) add("Window: ${node.powerWindow.shape.label}")
                                if (node.qualifier.enabled) add("HSL Qualifier")
                                if (node.spatialNrLuma > 0f || node.spatialNrChroma > 0f) add("NR")
                            }
                            if (extras.isNotEmpty()) {
                                Text(
                                    text = extras.joinToString("  |  "),
                                    fontSize = 9.sp,
                                    color = ResolveColors.FairlightFxAmber
                                )
                            }
                        }
                    }
                    if (previewStill.nodeGraph.connections.isNotEmpty()) {
                        Text(
                            text = "Pipes: " + previewStill.nodeGraph.connections.joinToString(", ") { "${it.fromNodeId} → ${it.toNodeId}" },
                            fontSize = 8.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextMuted
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onApplyStill(previewStill)
                        previewingStillNodeGraph = null
                    }
                ) {
                    Text("Apply Grade", color = ResolveColors.CoralRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { previewingStillNodeGraph = null }) {
                    Text("Close", color = ResolveColors.TextSecondary)
                }
            }
        )
    }
}

