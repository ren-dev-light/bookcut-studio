/**
 * BookCut Studio Non-Destructive Photo Lab Workspace, Decode Cache & Batch Attribute Paste (`ui.photo`).
 *
 * Coordinates `PhotoPageScreen`: manages native LRU still-frame decoding (`NativeStillDecodeCache`),
 * virtual `PhotoGradeVersion` stacks, real-time RAW + Primary + Node Graph + Studio FX evaluation,
 * keyboard culling shortcuts (`1..5` star ratings, `P` Pick, `X` Reject, `U` Unrate, `[`/`]` navigation),
 * selective attribute copy/paste (`PhotoPasteAttributesModal`), timeline insertion (`appendPhotosToActiveTimeline`),
 * `PhotoPageTopToolbar`, and thumbnail context menus (`buildPhotoThumbnailContextMenuEntries`).
 *
 * 日本語 (Japanese):
 * BookCut Studio 非破壊フォトラボ・メインワークスペース、LRU現像デコードキャッシュ、および属性一括ペースト (`ui.photo`)。
 * 高解像度スチルのLRUキャッシュ (`NativeStillDecodeCache`)、仮想コピー (`PhotoGradeVersion`) 管理、
 * RAW現像＋プライマリ色調補正＋ノードグラフ＋エフェクトのリアルタイム評価、キーボード高速セレクト操作
 * （`1..5` レーティング・`P` 採用・`X` 除外・矢印移動）、項目選択式ペーストモーダル `PhotoPasteAttributesModal`、
 * タイムラインへの写真追加、および上部ツールバーを統括します。
 */
package io.github.bookcut.studio.ui.photo

import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.CubeLutEngine
import io.github.bookcut.studio.engine.color.ScopeAnalysisResult
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cached ARGB still-image buffer decoded at preview/master resolution for responsive Photo Lab grading.
 * 日本語: フォトラボでの高速プレビュー現像用にデコードされたARGBスチルフレームキャッシュ構造体。
 */
internal data class DecodedStillFrame(
    val pixels: IntArray,
    val width: Int,
    val height: Int
)

internal val NativeStillDecodeCache = object : LruCache<String, DecodedStillFrame>(6) {}

/**
 * Deep-clones a photo [ColorNodeGraph] with newly minted node and connection IDs so pasted/copied photo grades never alias donor IDs.
 * 日本語: ペーストや複製時に元写真のノードIDと衝突しないよう、新規ノードID／接続IDを採番して [ColorNodeGraph] をディープクローンします。
 */
internal fun clonePhotoNodeGraphFreshIds(src: ColorNodeGraph): ColorNodeGraph {
    if (src.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
    val stamp = UUID.randomUUID().toString().take(8)
    val idMap = HashMap<String, String>(src.nodes.size)
    val clonedNodes = src.nodes.mapIndexed { idx, node ->
        val freshId = "pnode_%02d_${stamp}_$idx".format(Locale.US, node.nodeNumber)
        idMap[node.id] = freshId
        node.copy(id = freshId)
    }
    val clonedConnections = src.connections.mapIndexed { idx, conn ->
        val mappedFrom = if (conn.fromNodeId == "source") "source" else idMap[conn.fromNodeId] ?: conn.fromNodeId
        val mappedTo = if (conn.toNodeId == "output") "output" else idMap[conn.toNodeId] ?: conn.toNodeId
        conn.copy(
            id = "pconn_${stamp}_$idx",
            fromNodeId = mappedFrom,
            toNodeId = mappedTo
        )
    }
    val mappedSel = idMap[src.selectedNodeId] ?: clonedNodes.first().id
    return src.copy(
        nodes = clonedNodes,
        connections = clonedConnections,
        selectedNodeId = mappedSel
    )
}

internal data class PhotoEffectCatalogEntry(
    val effectId: String,
    val displayName: String,
    val groupName: String,
    val category: String
)

internal val BuiltInPhotoEffectsCatalog = listOf(
    PhotoEffectCatalogEntry("cine_focus", "CineFocus", "Studio FX Blur", "Studio FX"),
    PhotoEffectCatalogEntry("film_look_creator", "Film Look Creator", "Studio FX Color", "Studio FX"),
    PhotoEffectCatalogEntry("vignette", "Vignette", "Studio FX Stylize", "Studio FX"),
    PhotoEffectCatalogEntry("glow", "Glow", "Studio FX Light", "Studio FX"),
    PhotoEffectCatalogEntry("halation", "Halation", "Studio FX Light", "Studio FX"),
    PhotoEffectCatalogEntry("film_grain", "Film Grain", "Studio FX Texture", "Studio FX"),
    PhotoEffectCatalogEntry("gaussian_blur", "Gaussian Blur", "Studio FX Blur", "Studio FX"),
    PhotoEffectCatalogEntry("sharpen", "Sharpen", "Studio FX Sharpen", "Studio FX"),
    PhotoEffectCatalogEntry("contrast_pop", "Contrast Pop", "Studio FX Stylize", "Studio FX"),
    PhotoEffectCatalogEntry("colored_border", "Colored Border", "Node Effects", "VFX"),
    PhotoEffectCatalogEntry("comic_book", "Comic Book", "Node Effects", "VFX")
)

/**
 * Page 2: BookCut Studio Photo Page.
 *
 * Core photo workspace capabilities:
 * 1. True Photo Viewer Zoom/Pan (`state.photoViewerZoom`, `state.photoViewerPanX`, `state.photoViewerPanY` applied via `graphicsLayer`)
 *    + top Viewer Zoom pills (`Fit`, `50%`, `100%`, `200%`) + Scroll-wheel zoom & Middle-mouse / Space-drag pan!
 * 2. Interactive Crop Tool overlay on Photo canvas (shaded surround, rule-of-thirds grid, 4 draggable corner/edge handles,
 *    tilt angle handle, Aspect Ratio preset pills `Original`, `1:1`, `4:5`, `3:2`, `16:9` updating `PhotoSourceCropping` & tilt)
 *    + `pointerInput(Unit)` + `rememberUpdatedState(activeVersion)` & `rememberUpdatedState(onMutateVersion)` on Tone/Crop/Mask/Transform HUD!
 * 3. Native sensor aspect ratio (`width.toFloat() / height.toFloat()`) preserved inside Contact Sheet & Filmstrip letterboxed frames.
 * 4. Multi-select (`Shift+Click` range, `Ctrl/Cmd+Click` toggle) in Filmstrip & Contact Sheet + Copy Grade (`Ctrl+C`) /
 *    Paste Attributes (`Alt+V` -> `showPasteAttributesDialog`) / Middle-Click Thumbnail Grade Copy across all selected photos!
 * 5. 2-Up `SplitCompare` View (`photoViewerMode == "SplitCompare"`): side-by-side Reference Photo vs Active Photo + interactive
 *    Before/After wipe + EXIF HUD (`I` toggle showing Camera, Lens, Focal Length, Aperture, Shutter, ISO, Dimensions).
 * 6. Expanded `RAW` tab (`Decode Quality` Full/Half/Quarter, `Highlight Recovery`, `Exposure`, `Color Temp`, `Tint`, `Highlights`,
 *    `Shadows`, `Whites`, `Blacks`, `Clarity`, `Vibrance`, `Saturation`, `Sharpness`), `Photo` tab (`Source Look` + `Look Intensity`,
 *    `Anchor X/Y`, `Crop Softness`), and `Effects` tab.
 *
 * 日本語: BookCut Studio 非破壊フォトラボ画面。ズーム／パン対応ビューア、インタラクティブクロップ／トーン／マスク操作、
 * 5画面比較セレクト、RAW＋プライマリ＋ノードグラフ現像、10bitライブスコープ、および33点 `.cube` LUT書き出しを統合します。
 */
@Composable
fun PhotoPageScreen(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val context = LocalContext.current
    val project = state.activeProject
    val mediaById = remember(project.mediaPool) { project.mediaPool.associateBy { it.id } }

    val photoMediaPoolItems = remember(project.mediaPool) {
        project.mediaPool.filter { it.isStillOrPhotoContainer }.distinctBy { it.id }
    }

    val activeAlbum: PhotoAlbum? = project.activePhotoAlbum

    val filteredSortedAlbumPhotos: List<MediaPoolItem> = remember(project.mediaPool, activeAlbum) {
        val basePhotos = (if (activeAlbum != null && activeAlbum.photoMediaIds.isNotEmpty()) {
            activeAlbum.photoMediaIds.mapNotNull { mediaById[it] }.filter {
                it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
            }
        } else {
            project.mediaPool.filter {
                it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
            }
        }).distinctBy { it.id }

        val criteria = activeAlbum?.filterCriteria ?: PhotoFilterCriteria()
        val afterFilter = if (!criteria.enabled) {
            basePhotos
        } else {
            basePhotos.filter { photo ->
                (!criteria.picksOnly || photo.photoCullState == PhotoCullState.PICK) &&
                    (!criteria.hideRejected || photo.photoCullState != PhotoCullState.REJECT) &&
                    (photo.photoRatingStars >= criteria.minStars) &&
                    (criteria.requiredClipColor == null || photo.clipColor == criteria.requiredClipColor) &&
                    (criteria.requiredFlagColor == null || criteria.requiredFlagColor in photo.flags)
            }
        }

        val sortOrder = activeAlbum?.sortOrder ?: PhotoSortOrder.FILE_NAME
        val sorted = when (sortOrder) {
            PhotoSortOrder.FILE_NAME -> afterFilter.sortedBy { it.name.lowercase(Locale.US) }
            PhotoSortOrder.DATE_ADDED -> afterFilter
            PhotoSortOrder.RATING -> afterFilter.sortedWith(
                compareByDescending<MediaPoolItem> { it.photoRatingStars }
                    .thenBy { it.name.lowercase(Locale.US) }
            )
            PhotoSortOrder.COLOR_TAG -> afterFilter.sortedBy { it.clipColor }
        }
        if (activeAlbum?.ascending == false) sorted.reversed() else sorted
    }

    val selectedPhoto: MediaPoolItem? = remember(filteredSortedAlbumPhotos, activeAlbum, state.selectedMediaPoolItemIds, photoMediaPoolItems) {
        val albumSelId = activeAlbum?.selectedPhotoMediaId
        filteredSortedAlbumPhotos.firstOrNull { it.id == albumSelId }
            ?: filteredSortedAlbumPhotos.firstOrNull { it.id in state.selectedMediaPoolItemIds }
            ?: filteredSortedAlbumPhotos.firstOrNull()
            ?: photoMediaPoolItems.firstOrNull { it.type == MediaItemType.RAW_PHOTO || it.type == MediaItemType.STILL_IMAGE }
    }

    LaunchedEffect(selectedPhoto?.id, selectedPhoto?.isRawStill, state.photoInspectorTab) {
        if (selectedPhoto != null && !selectedPhoto.isRawStill && state.photoInspectorTab == "RAW") {
            controller.updateUi { it.copy(photoInspectorTab = "Photo") }
        }
    }

    val activeVersion: PhotoGradeVersion = remember(selectedPhoto) {
        if (selectedPhoto == null || selectedPhoto.photoVersions.isEmpty()) {
            PhotoGradeVersion(name = "Version 1")
        } else {
            selectedPhoto.photoVersions[selectedPhoto.activePhotoVersionIndex.coerceIn(0, selectedPhoto.photoVersions.lastIndex)]
        }
    }

    val showExifHud = state.photoShowExifHud
    val toggleExifHud: () -> Unit = {
        controller.updateUi {
            it.copy(colorPhotoUi = it.colorPhotoUi.copy(photoShowExifHud = !it.photoShowExifHud))
        }
    }
    var isSpacePressed by remember { mutableStateOf(false) }

    val (fastEvalW, fastEvalH) = remember(selectedPhoto?.width, selectedPhoto?.height) {
        val srcW = (selectedPhoto?.width ?: 1920).coerceAtLeast(64)
        val srcH = (selectedPhoto?.height ?: 1280).coerceAtLeast(64)
        val maxEdge = 420
        if (srcW >= srcH) {
            val w = maxEdge
            val ratio = (maxEdge.toFloat() / srcW.toFloat()) * srcH.toFloat()
            val h = (if (ratio.isFinite()) ratio.roundToInt() else 280).coerceAtLeast(48)
            (w and 0xFFFE).coerceAtLeast(2) to (h and 0xFFFE).coerceAtLeast(2)
        } else {
            val h = maxEdge
            val ratio = (maxEdge.toFloat() / srcH.toFloat()) * srcW.toFloat()
            val w = (if (ratio.isFinite()) ratio.roundToInt() else 280).coerceAtLeast(48)
            (w and 0xFFFE).coerceAtLeast(2) to (h and 0xFFFE).coerceAtLeast(2)
        }
    }

    val fastUngradedPixels = remember(selectedPhoto?.id, selectedPhoto?.filePathOrUri, selectedPhoto?.proceduralPatternId, fastEvalW, fastEvalH) {
        if (selectedPhoto == null) {
            IntArray(fastEvalW * fastEvalH) { 0xFF000000.toInt() }
        } else {
            RealMediaDecoder.decodeFramePixels(
                context = context,
                item = selectedPhoto,
                frameIndex = 0L,
                width = fastEvalW,
                height = fastEvalH,
                scalingPreset = InputScalingPreset.STRETCH_FRAME_TO_ALL_CORNERS,
                precision = DecodePrecision.FAST_SCRUB
            )
        }
    }

    val fastGradedPixels = remember(
        fastUngradedPixels,
        fastEvalW,
        fastEvalH,
        selectedPhoto?.isRawStill,
        activeVersion,
        state.bypassColorAndFusion,
        state.customLutNames,
        project.sharedNodes
    ) {
        if (selectedPhoto == null || state.bypassColorAndFusion) {
            fastUngradedPixels
        } else {
            ColorGradingEngine.evaluatePhotoVersion(
                fastUngradedPixels,
                fastEvalW,
                fastEvalH,
                selectedPhoto.isRawStill,
                activeVersion,
                customLuts = controller.customLuts,
                sharedNodes = project.sharedNodes
            )
        }
    }

    val decodeCap = when (activeVersion.rawSettings.decodeQuality) {
        "Quarter" -> 768
        "Half" -> 1280
        else -> 2048
    }
    var highResUngraded by remember(
        selectedPhoto?.id,
        selectedPhoto?.filePathOrUri,
        selectedPhoto?.proceduralPatternId,
        decodeCap
    ) {
        val cacheKey = if (selectedPhoto != null) {
            "${selectedPhoto.id}|${selectedPhoto.filePathOrUri}|${selectedPhoto.proceduralPatternId}|$decodeCap"
        } else {
            ""
        }
        mutableStateOf(if (cacheKey.isNotEmpty()) NativeStillDecodeCache.get(cacheKey) else null)
    }

    LaunchedEffect(selectedPhoto?.id, selectedPhoto?.filePathOrUri, selectedPhoto?.proceduralPatternId, decodeCap) {
        val item = selectedPhoto ?: return@LaunchedEffect
        val cacheKey = "${item.id}|${item.filePathOrUri}|${item.proceduralPatternId}|$decodeCap"
        val cached = NativeStillDecodeCache.get(cacheKey)
        if (cached != null) {
            highResUngraded = cached
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.Default) {
            val (px, dw, dh) = RealMediaDecoder.decodeStillNativeOrMaxPixels(
                context = context,
                item = item,
                maxDimension = decodeCap
            )
            DecodedStillFrame(
                pixels = px,
                width = dw.coerceAtLeast(2),
                height = dh.coerceAtLeast(2)
            )
        }
        NativeStillDecodeCache.put(cacheKey, decoded)
        highResUngraded = decoded
    }

    var highResGradedState by remember(selectedPhoto?.id, selectedPhoto?.filePathOrUri) {
        mutableStateOf<Triple<IntArray, Int, Int>?>(null)
    }

    LaunchedEffect(
        highResUngraded,
        selectedPhoto?.isRawStill,
        activeVersion,
        state.bypassColorAndFusion,
        state.customLutNames,
        project.sharedNodes
    ) {
        val src = highResUngraded ?: run {
            highResGradedState = null
            return@LaunchedEffect
        }
        val isRaw = selectedPhoto?.isRawStill == true
        val bypass = selectedPhoto == null || state.bypassColorAndFusion
        val graded = withContext(Dispatchers.Default) {
            if (bypass) {
                src.pixels
            } else {
                ColorGradingEngine.evaluatePhotoVersion(
                    src.pixels,
                    src.width,
                    src.height,
                    isRaw,
                    activeVersion,
                    customLuts = controller.customLuts,
                    sharedNodes = project.sharedNodes
                )
            }
        }
        highResGradedState = Triple(graded, src.width, src.height)
    }

    val (evalW, evalH) = remember(highResGradedState, fastEvalW, fastEvalH) {
        val hi = highResGradedState
        if (hi != null) hi.second to hi.third else fastEvalW to fastEvalH
    }
    val ungradedPixels = remember(highResGradedState, highResUngraded, fastUngradedPixels) {
        val hi = highResGradedState
        val src = highResUngraded
        if (hi != null && src != null && src.width == hi.second && src.height == hi.third) {
            src.pixels
        } else {
            fastUngradedPixels
        }
    }
    val gradedPixels = remember(highResGradedState, fastGradedPixels) {
        highResGradedState?.first ?: fastGradedPixels
    }

    val scopeAnalysis: ScopeAnalysisResult = remember(gradedPixels, evalW, evalH) {
        VideoScopesEngine.analyzeFrame(gradedPixels, evalW, evalH)
    }

    var generatedCubeLutDialogContent by remember { mutableStateOf<Pair<String, String>?>(null) }

    // Multi-select aware photo selection helper (Single click, Shift+Click range, Ctrl/Cmd+Click toggle)
    val handlePhotoSelection: (MediaPoolItem, Boolean, Boolean) -> Unit = { photo, shiftHeld, ctrlOrMetaHeld ->
        val nextIds: Set<String> = when {
            shiftHeld && filteredSortedAlbumPhotos.isNotEmpty() -> {
                val anchorId = selectedPhoto?.id ?: state.selectedMediaPoolItemIds.firstOrNull()
                val anchorIdx = filteredSortedAlbumPhotos.indexOfFirst { it.id == anchorId }.takeIf { it >= 0 } ?: 0
                val clickedIdx = filteredSortedAlbumPhotos.indexOfFirst { it.id == photo.id }.takeIf { it >= 0 } ?: anchorIdx
                val lo = min(anchorIdx, clickedIdx)
                val hi = max(anchorIdx, clickedIdx)
                state.selectedMediaPoolItemIds + filteredSortedAlbumPhotos.subList(lo, hi + 1).map { it.id }.toSet()
            }
            ctrlOrMetaHeld -> {
                if (photo.id in state.selectedMediaPoolItemIds && state.selectedMediaPoolItemIds.size > 1) {
                    state.selectedMediaPoolItemIds - photo.id
                } else {
                    state.selectedMediaPoolItemIds + photo.id
                }
            }
            else -> setOf(photo.id)
        }
        controller.updateUi { it.copy(selectedMediaPoolItemIds = nextIds, sourceViewerMediaId = photo.id) }
        if (activeAlbum != null) {
            controller.mutateProject { proj ->
                proj.copy(
                    photoAlbums = proj.photoAlbums.map { alb ->
                        if (alb.id == activeAlbum.id) alb.copy(selectedPhotoMediaId = photo.id) else alb
                    }
                )
            }
        }
    }

    val selectPhotoAction: (MediaPoolItem) -> Unit = { photo ->
        handlePhotoSelection(photo, false, false)
    }

    // Middle-Click Thumbnail Grade Copy: copies donor photo's active PhotoGradeVersion onto all selected photos!
    val copyGradeFromThumbnailToSelected: (MediaPoolItem) -> Unit = { donorPhoto ->
        val donorVer = donorPhoto.photoVersions.getOrNull(donorPhoto.activePhotoVersionIndex)
            ?: donorPhoto.photoVersions.firstOrNull()
            ?: PhotoGradeVersion()
        val targetIds = state.selectedMediaPoolItemIds.filter { id ->
            val p = mediaById[id]
            p != null && (p.type == MediaItemType.STILL_IMAGE || p.type == MediaItemType.RAW_PHOTO)
        }.toSet().ifEmpty { setOfNotNull(selectedPhoto?.id) }

        if (targetIds.isNotEmpty()) {
            controller.mutateProject(
                domain = UndoStackDomain.COLOR_AND_PHOTO,
                bannerMessage = "Middle-Click Grade Copied from '${donorPhoto.name}' to ${targetIds.size} photo(s)"
            ) { proj ->
                proj.copy(
                    mediaPool = proj.mediaPool.map { item ->
                        if (item.id !in targetIds) item else {
                            val versions = item.photoVersions.ifEmpty { listOf(PhotoGradeVersion(name = "Version 1")) }.toMutableList()
                            val idx = item.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
                            val curVer = versions[idx]
                            val applied = syncVersionAdjustmentsToGraph(
                                curVer.copy(
                                    rawSettings = if (item.isRawStill) donorVer.rawSettings else curVer.rawSettings,
                                    sourceLookEnabled = donorVer.sourceLookEnabled,
                                    sourceLook = donorVer.sourceLook,
                                    sourceLookIntensity = donorVer.sourceLookIntensity,
                                    appliedEffects = donorVer.appliedEffects,
                                    nodeGraph = clonePhotoNodeGraphFreshIds(donorVer.nodeGraph)
                                ),
                                donorVer.adjustments
                            )
                            versions[idx] = applied
                            item.copy(photoVersions = versions, activePhotoVersionIndex = idx)
                        }
                    }
                )
            }
        }
    }

    val copyActivePhotoGradeToClipboard: () -> Unit = {
        if (selectedPhoto != null) {
            controller.updateUi {
                it.copy(
                    clipboardPhotoVersion = activeVersion,
                    clipboardPhotoRawExt = if (selectedPhoto.isRawStill) "RAW" else "RGB",
                    statusBannerMessage = "Copied Grade '${activeVersion.name}' from '${selectedPhoto.name}'"
                )
            }
        }
    }

    val mutateActivePhotoVersion: (String?, (PhotoGradeVersion) -> PhotoGradeVersion) -> Unit = { banner, transform ->
        val photoId = selectedPhoto?.id
        if (photoId != null) {
            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, banner) { proj ->
                proj.copy(
                    mediaPool = proj.mediaPool.map { item ->
                        if (item.id != photoId) return@map item
                        val versions = item.photoVersions.ifEmpty { listOf(PhotoGradeVersion(name = "Version 1")) }
                        val idx = item.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
                        val updatedVersion = transform(versions[idx])
                        val mutable = versions.toMutableList()
                        mutable[idx] = updatedVersion
                        item.copy(photoVersions = mutable, activePhotoVersionIndex = idx)
                    }
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.PanelBodyBg)
            .focusable()
            .onPreviewKeyEvent { kev ->
                if (state.isTextFieldFocused) return@onPreviewKeyEvent false
                if (kev.key == Key.Spacebar) {
                    isSpacePressed = kev.type == KeyEventType.KeyDown
                }
                if (kev.type == KeyEventType.KeyDown) {
                    when {
                        (kev.isCtrlPressed || kev.isMetaPressed) && kev.key == Key.C -> {
                            copyActivePhotoGradeToClipboard()
                            true
                        }
                        kev.isAltPressed && kev.key == Key.V -> {
                            controller.updateUi { it.copy(showPasteAttributesDialog = true) }
                            true
                        }
                        !kev.isCtrlPressed && !kev.isMetaPressed && !kev.isAltPressed && kev.key == Key.I -> {
                            toggleExifHud()
                            true
                        }
                        else -> false
                    }
                } else false
            }
    ) {
        PhotoPageTopToolbar(
            state = state,
            project = project,
            activeAlbum = activeAlbum,
            selectedPhoto = selectedPhoto,
            filteredPhotos = filteredSortedAlbumPhotos,
            controller = controller
        )
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (state.photoLeftDrawer == "Media Pool" || state.photoLeftDrawer == "Effects") {
                PhotoLeftSidebar(
                    state = state,
                    project = project,
                    drawerMode = state.photoLeftDrawer,
                    photoMediaItems = photoMediaPoolItems,
                    selectedPhotoIds = state.selectedMediaPoolItemIds,
                    primarySelectedPhotoId = selectedPhoto?.id,
                    activeAlbum = activeAlbum,
                    onSelectPhotoWithMods = handlePhotoSelection,
                    onMiddleClickGradeCopy = copyGradeFromThumbnailToSelected,
                    onApplyPhotoEffect = { entry ->
                        mutateActivePhotoVersion("Applied '${entry.displayName}' to ${selectedPhoto?.name.orEmpty()}") { ver ->
                            val instance = AppliedEffectInstance(
                                id = "pfx_${UUID.randomUUID().toString().take(6)}",
                                effectId = entry.effectId,
                                displayName = entry.displayName,
                                category = entry.category,
                                enabled = true,
                                parameters = mapOf("amount" to 0.5f, "radius" to 0.35f, "blend" to 1.0f)
                            )
                            ver.copy(appliedEffects = ver.appliedEffects + instance)
                        }
                    },
                    controller = controller,
                    modifier = Modifier
                        .width(292.dp)
                        .fillMaxHeight()
                )
                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(ResolveColors.ViewerSurround)
            ) {
                PhotoCenterViewerAndHud(
                    state = state,
                    project = project,
                    activeAlbum = activeAlbum,
                    selectedPhoto = selectedPhoto,
                    activeVersion = activeVersion,
                    filteredPhotos = filteredSortedAlbumPhotos,
                    ungradedPixels = ungradedPixels,
                    gradedPixels = gradedPixels,
                    evalW = evalW,
                    evalH = evalH,
                    showExifHud = showExifHud,
                    onToggleExifHud = toggleExifHud,
                    isSpacePressed = isSpacePressed,
                    onSelectPhotoWithMods = handlePhotoSelection,
                    onMiddleClickGradeCopy = copyGradeFromThumbnailToSelected,
                    onMutateVersion = mutateActivePhotoVersion,
                    controller = controller,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )

                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                PhotoCullingAndVersioningBar(
                    state = state,
                    selectedPhoto = selectedPhoto,
                    activeVersion = activeVersion,
                    filteredPhotos = filteredSortedAlbumPhotos,
                    onSelectPhoto = selectPhotoAction,
                    onCopyGrade = copyActivePhotoGradeToClipboard,
                    onOpenPasteAttributes = { controller.updateUi { it.copy(showPasteAttributesDialog = true) } },
                    controller = controller
                )

                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                PhotoBottomFilmstripAndFilters(
                    state = state,
                    activeAlbum = activeAlbum,
                    filteredPhotos = filteredSortedAlbumPhotos,
                    selectedPhotoIds = state.selectedMediaPoolItemIds,
                    primarySelectedPhotoId = selectedPhoto?.id,
                    onSelectPhotoWithMods = handlePhotoSelection,
                    onMiddleClickGradeCopy = copyGradeFromThumbnailToSelected,
                    controller = controller,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                )
            }

            if (state.photoShowInspector || state.photoShowMetadata) {
                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                Column(
                    modifier = Modifier
                        .width(356.dp)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelBodyBg)
                ) {
                    if (state.photoShowInspector) {
                        PhotoRightInspectorPanel(
                            state = state,
                            project = project,
                            selectedPhoto = selectedPhoto,
                            activeVersion = activeVersion,
                            scopeAnalysis = scopeAnalysis,
                            onMutateVersion = mutateActivePhotoVersion,
                            onGenerateCubeLut = {
                                if (selectedPhoto != null) {
                                    val lutTitle = "${selectedPhoto.name.substringBeforeLast('.')}_${activeVersion.name.replace(' ', '_')}"
                                    val cubeString = CubeLutEngine.generate33PointCubeFromPhotoPrimaries(
                                        adjustments = activeVersion.adjustments,
                                        title = lutTitle
                                    )
                                    runCatching {
                                        val dir = java.io.File(context.filesDir, "luts").apply { mkdirs() }
                                        java.io.File(dir, "$lutTitle.cube").writeText(cubeString, Charsets.UTF_8)
                                    }
                                    controller.importCubeLutText(lutTitle, cubeString, applyToActiveNode = false)
                                    generatedCubeLutDialogContent = lutTitle to cubeString
                                    controller.updateUi {
                                        it.copy(statusBannerMessage = "Generated & registered 33-point .cube LUT '$lutTitle.cube' (35,937 vertices)")
                                    }
                                }
                            },
                            controller = controller,
                            modifier = Modifier
                                .weight(if (state.photoShowMetadata) 0.62f else 1f)
                                .fillMaxWidth()
                        )
                    }

                    if (state.photoShowInspector && state.photoShowMetadata) {
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    if (state.photoShowMetadata) {
                        PhotoExifMetadataSplitPanel(
                            selectedPhoto = selectedPhoto,
                            project = project,
                            controller = controller,
                            modifier = Modifier
                                .weight(if (state.photoShowInspector) 0.38f else 1f)
                                .fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    // Paste Photo Attributes Modal (`Alt+V` / `state.showPasteAttributesDialog`)
    if (state.showPasteAttributesDialog) {
        PhotoPasteAttributesModal(
            state = state,
            project = project,
            fallbackClipboardVersion = activeVersion,
            primarySelectedPhoto = selectedPhoto,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showPasteAttributesDialog = false) } }
        )
    }

    generatedCubeLutDialogContent?.let { (title, cubeText) ->
        GeneratedCubeLutDialog(
            title = title,
            cubeText = cubeText,
            onDismiss = { generatedCubeLutDialogContent = null }
        )
    }
}

// ============================================================================
// PASTE PHOTO ATTRIBUTES MODAL (`Alt+V` Batch Grade Application)
// ============================================================================

/**
 * Selective attribute paste modal allowing photographers to copy RAW, Exposure, Tone, Color, Effects, or Crop settings onto target stills.
 * 日本語: RAW設定・露出・トーン・カラー・エフェクト・クロップ等の指定項目を選択写真へ一括ペーストするモーダルダイアログ。
 */
@Composable
internal fun PhotoPasteAttributesModal(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    fallbackClipboardVersion: PhotoGradeVersion,
    primarySelectedPhoto: MediaPoolItem?,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val donorVersion = state.clipboardPhotoVersion ?: fallbackClipboardVersion
    val targetIds = remember(project.mediaPool, state.selectedMediaPoolItemIds, primarySelectedPhoto?.id) {
        val fromSel = state.selectedMediaPoolItemIds.filter { id ->
            val p = project.mediaPool.firstOrNull { it.id == id }
            p != null && (p.type == MediaItemType.STILL_IMAGE || p.type == MediaItemType.RAW_PHOTO)
        }.toSet()
        fromSel.ifEmpty { setOfNotNull(primarySelectedPhoto?.id) }
    }

    var pasteRaw by remember { mutableStateOf(true) }
    var pasteTransform by remember { mutableStateOf(false) }
    var pasteCropping by remember { mutableStateOf(false) }
    var pasteLook by remember { mutableStateOf(true) }
    var pasteAdjustments by remember { mutableStateOf(true) }
    var pasteEffects by remember { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, tint = ResolveColors.CoralRed, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Paste Photo Attributes", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                Text("${targetIds.size} photo(s)", fontSize = 11.sp, color = ResolveColors.MeterSafeGreen)
            }
            Text(
                text = "Clipboard Source: ${donorVersion.name}" + (if (state.clipboardPhotoVersion == null) " (Active Photo)" else ""),
                fontSize = 10.sp,
                color = ResolveColors.TextSecondary
            )
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            listOf(
                Triple("Camera RAW Settings (RAW stills only)", pasteRaw) { v: Boolean -> pasteRaw = v },
                Triple("Primary Adjustments (Color Node 1)", pasteAdjustments) { v: Boolean -> pasteAdjustments = v },
                Triple("Source Look & Intensity", pasteLook) { v: Boolean -> pasteLook = v },
                Triple("Source Transform (Zoom / Pan / Tilt)", pasteTransform) { v: Boolean -> pasteTransform = v },
                Triple("Source Cropping & Aspect Ratio", pasteCropping) { v: Boolean -> pasteCropping = v },
                Triple("Studio FX / Applied Effects", pasteEffects) { v: Boolean -> pasteEffects = v }
            ).forEach { (label, checked, setter) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { setter(!checked) }
                        .padding(vertical = 2.dp)
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = setter,
                        modifier = Modifier.size(18.dp),
                        colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(label, fontSize = 11.sp, color = ResolveColors.TextPrimary)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ResolvePillButton(text = "Cancel", onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = "Apply to ${targetIds.size} Selected",
                    isPrimaryAccent = true,
                    enabled = targetIds.isNotEmpty(),
                    onClick = {
                        controller.mutateProject(
                            domain = UndoStackDomain.COLOR_AND_PHOTO,
                            bannerMessage = "Pasted Photo Attributes to ${targetIds.size} photo(s)"
                        ) { proj ->
                            proj.copy(
                                mediaPool = proj.mediaPool.map { item ->
                                    if (item.id !in targetIds) item else {
                                        val versions = item.photoVersions.ifEmpty { listOf(PhotoGradeVersion(name = "Version 1")) }.toMutableList()
                                        val idx = item.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
                                        var updated = versions[idx]
                                        if (pasteRaw && item.isRawStill) updated = updated.copy(rawSettings = donorVersion.rawSettings)
                                        if (pasteTransform) updated = updated.copy(sourceTransform = donorVersion.sourceTransform)
                                        if (pasteCropping) updated = updated.copy(sourceCropping = donorVersion.sourceCropping)
                                        if (pasteLook) {
                                            updated = updated.copy(
                                                sourceLookEnabled = donorVersion.sourceLookEnabled,
                                                sourceLook = donorVersion.sourceLook,
                                                sourceLookIntensity = donorVersion.sourceLookIntensity
                                            )
                                        }
                                        if (pasteEffects) updated = updated.copy(appliedEffects = donorVersion.appliedEffects)
                                        if (pasteAdjustments) {
                                            updated = syncVersionAdjustmentsToGraph(
                                                updated.copy(nodeGraph = clonePhotoNodeGraphFreshIds(donorVersion.nodeGraph)),
                                                donorVersion.adjustments
                                            )
                                        }
                                        versions[idx] = updated
                                        item.copy(photoVersions = versions, activePhotoVersionIndex = idx)
                                    }
                                }
                            )
                        }
                        onDismiss()
                    }
                )
            }
        }
    }
}

// ============================================================================
// POINTER GESTURE HELPER FOR PHOTO THUMBNAILS (Shift/Ctrl Multi-Select + Middle-Click Grade Copy)
// ============================================================================

internal fun Modifier.photoThumbnailGestures(
    photo: MediaPoolItem,
    onSelectWithMods: (MediaPoolItem, Boolean, Boolean) -> Unit,
    onMiddleClickCopy: (MediaPoolItem) -> Unit,
    onDoubleClick: (() -> Unit)? = null
): Modifier = composed {
    val latestPhoto by rememberUpdatedState(photo)
    val latestSelect by rememberUpdatedState(onSelectWithMods)
    val latestMidCopy by rememberUpdatedState(onMiddleClickCopy)
    val latestDouble by rememberUpdatedState(onDoubleClick)

    this.pointerInput(Unit) {
        var lastTapMs = 0L
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Main, requireUnconsumed = false)
            val initButtons = currentEvent.buttons
            val mods = currentEvent.keyboardModifiers
            if (initButtons.isTertiaryPressed) {
                down.consume()
                latestMidCopy(latestPhoto)
                return@awaitEachGesture
            }
            if (initButtons.isSecondaryPressed) return@awaitEachGesture

            val startPos = down.position
            var moved = false
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Main)
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                if ((ch.position - startPos).getDistance() > viewConfiguration.touchSlop) {
                    moved = true
                    break
                }
                if (!ch.pressed) {
                    if (!moved) {
                        ch.consume()
                        val now = down.uptimeMillis
                        val isDouble = now - lastTapMs in 1L..320L
                        lastTapMs = if (isDouble) 0L else now
                        latestSelect(
                            latestPhoto,
                            mods.isShiftPressed,
                            mods.isCtrlPressed || mods.isMetaPressed
                        )
                        if (isDouble) {
                            latestDouble?.invoke()
                        }
                    }
                    break
                }
            }
        }
    }
}

// ============================================================================
// 1. PHOTO PAGE TOP TOOLBAR
// ============================================================================

internal fun appendPhotosToActiveTimeline(
    photosToAppend: List<MediaPoolItem>,
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    if (photosToAppend.isEmpty()) return
    val ensuredTl = controller.ensureActiveTimelineForEdit(photosToAppend.first())
    var createdIds: Set<String> = emptySet()

    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Appended ${photosToAppend.size} graded photo(s) to '${ensuredTl.name}'"
    ) { proj ->
        val curTl = proj.activeTimeline
            ?: proj.timelines.firstOrNull { it.id == ensuredTl.id }
            ?: return@mutateProject proj
        val targetTrackIdx = state.patchedVideoTrackIndex.coerceAtLeast(1)
        val workingTl = TimelineEditEngine.ensureTrackExists(curTl, TrackType.VIDEO, targetTrackIdx)
        val fps = (if (workingTl.useCustomSettings) workingTl.customFps else proj.settings.timelineFrameRate)
            .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val stillDurFrames = (state.userPreferences.standardStillDurationSec.coerceIn(0.2f, 300f) * fps)
            .roundToLong()
            .coerceAtLeast(12L)

        var cursorFrame = workingTl.clips.maxOfOrNull { it.recordEndFrame } ?: 0L
        val appendedClips = ArrayList<TimelineClip>(photosToAppend.size)

        for (photo in photosToAppend) {
            // Photo grades, adjustments, FX, source transform, and source cropping are bound
            // non-destructively to MediaPoolItem.photoVersions[activePhotoVersionIndex] and evaluated
            // directly by TimelineFrameCompositor — never bake them onto TimelineClip!
            val newClip = TimelineClip(
                id = "tl_photo_${UUID.randomUUID().toString().take(8)}",
                mediaPoolItemId = photo.id,
                name = photo.name,
                trackType = TrackType.VIDEO,
                trackIndex = targetTrackIdx,
                recordStartFrame = cursorFrame,
                durationFrames = stillDurFrames,
                sourceStartFrame = 0L,
                sourceMaxFrames = max(stillDurFrames * 8L, 2400L),
                clipColor = photo.clipColor.ifBlank { "Teal" },
                flags = photo.flags,
                properties = TimelineClipProperties(),
                colorNodeGraph = ColorNodeGraph.defaultSingleNode()
            )
            appendedClips.add(newClip)
            cursorFrame += stillDurFrames
        }

        createdIds = appendedClips.map { it.id }.toSet()
        val updatedTl = workingTl.copy(
            clips = workingTl.clips + appendedClips,
            playheadFrame = cursorFrame
        )
        proj.copy(
            timelines = proj.timelines.map { if (it.id == workingTl.id) updatedTl else it },
            activeTimelineId = workingTl.id
        )
    }

    if (createdIds.isNotEmpty()) {
        controller.updateUi { it.copy(selectedTimelineClipIds = createdIds) }
    }
}

/**
 * Top Photo Lab toolbar controlling Library/LUTs drawer, Single / Split / 2-Up / 5-Up Compare modes, Contact Sheet toggle, and Quick Export.
 * 日本語: サイドバー切替、単一／分割／2画面／5画面比較モード、コンタクトシート表示、クイック書き出しを制御するフォトラボ上部ツールバー。
 */
@Composable
internal fun PhotoPageTopToolbar(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    activeAlbum: PhotoAlbum?,
    selectedPhoto: MediaPoolItem?,
    filteredPhotos: List<MediaPoolItem>,
    controller: ResolveController
) {
    var albumMenuOpen by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 10.dp)
    ) {
        Row(
            modifier = Modifier.align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ResolveToolbarToggle(
                label = "Media Pool",
                icon = Icons.Default.PhotoLibrary,
                active = state.photoLeftDrawer == "Media Pool",
                onClick = {
                    controller.updateUi {
                        it.copy(photoLeftDrawer = if (it.photoLeftDrawer == "Media Pool") "" else "Media Pool")
                    }
                }
            )
            ResolveToolbarToggle(
                label = "Effects",
                icon = Icons.Default.AutoFixHigh,
                active = state.photoLeftDrawer == "Effects",
                onClick = {
                    controller.updateUi {
                        it.copy(photoLeftDrawer = if (it.photoLeftDrawer == "Effects") "" else "Effects")
                    }
                }
            )

            Box {
                ResolveToolbarToggle(
                    label = activeAlbum?.name ?: "Photo Album",
                    icon = Icons.Default.Collections,
                    active = true,
                    onClick = { albumMenuOpen = true }
                )
                DropdownMenu(
                    expanded = albumMenuOpen,
                    onDismissRequest = { albumMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    project.photoAlbums.forEach { album ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "${album.name} (${album.photoMediaIds.size} stills)",
                                    fontSize = 11.sp,
                                    color = if (album.id == activeAlbum?.id) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                )
                            },
                            onClick = {
                                albumMenuOpen = false
                                controller.mutateProject {
                                    it.copy(
                                        activePhotoAlbumId = album.id,
                                        photoDeliverSettings = it.photoDeliverSettings.copy(fileNamePrefix = album.name)
                                    )
                                }
                            }
                        )
                    }
                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                    DropdownMenuItem(
                        text = { Text("+ Create New Photo Album...", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                        onClick = {
                            albumMenuOpen = false
                            controller.updateUi { it.copy(showNewPhotoAlbumDialog = true) }
                        }
                    )
                }
            }
        }

        Text(
            text = project.name,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextPrimary,
            modifier = Modifier.align(Alignment.Center)
        )

        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ResolveToolbarToggle(
                label = "Append to Timeline",
                icon = Icons.Default.PlaylistAdd,
                active = false,
                onClick = {
                    val selectedVisible = filteredPhotos.filter { it.id in state.selectedMediaPoolItemIds }
                        .ifEmpty { listOfNotNull(selectedPhoto) }
                    appendPhotosToActiveTimeline(selectedVisible, state, controller)
                }
            )
            ResolveToolbarToggle(
                label = "Quick Export",
                icon = Icons.Default.IosShare,
                active = state.showQuickExportDialog,
                onClick = { controller.updateUi { it.copy(showQuickExportDialog = true) } }
            )
            ResolveToolbarToggle(
                label = "Metadata",
                icon = Icons.Default.LocalOffer,
                active = state.photoShowMetadata,
                onClick = { controller.updateUi { it.copy(photoShowMetadata = !it.photoShowMetadata) } }
            )
            ResolveToolbarToggle(
                label = "Inspector",
                icon = Icons.Default.Tune,
                active = state.photoShowInspector,
                onClick = { controller.updateUi { it.copy(photoShowInspector = !it.photoShowInspector) } }
            )
        }
    }
}

// ============================================================================
// 2. LEFT DRAWER: STILL-FILTERED MEDIA POOL & PHOTO EFFECTS LIBRARY
// ============================================================================

internal fun buildPhotoThumbnailContextMenuEntries(
    photo: MediaPoolItem,
    state: ResolveWorkspaceState,
    activeAlbum: PhotoAlbum?,
    onMiddleClickGradeCopy: ((MediaPoolItem) -> Unit)? = null,
    controller: ResolveController
): List<ResolveContextMenuEntry> {
    val targetIds = if (photo.id in state.selectedMediaPoolItemIds && state.selectedMediaPoolItemIds.isNotEmpty()) {
        state.selectedMediaPoolItemIds
    } else {
        setOf(photo.id)
    }
    val photoVer = photo.photoVersions.getOrNull(photo.activePhotoVersionIndex)
        ?: photo.photoVersions.firstOrNull()
        ?: PhotoGradeVersion(name = "Version 1")

    val ratingSubmenu = (0..5).map { stars ->
        val starLabel = when (stars) {
            0 -> "0 Stars (Unrated)"
            1 -> "1 Star (★)"
            else -> "$stars Stars (${"★".repeat(stars)})"
        }
        ResolveContextMenuEntry(
            label = starLabel,
            shortcut = "$stars",
            isChecked = photo.photoRatingStars == stars,
            onClick = {
                updatePhotoItems(targetIds, controller, "Rated ${targetIds.size} photo(s) $stars★") {
                    it.copy(photoRatingStars = stars)
                }
            }
        )
    }

    val clipColorSubmenu = ResolveStandardClipColors.map { (cName, cColor) ->
        ResolveContextMenuEntry(
            label = cName,
            swatchColor = cColor,
            isChecked = photo.clipColor.equals(cName, ignoreCase = true),
            onClick = {
                updatePhotoItems(targetIds, controller, "Set Clip Color to $cName") {
                    it.copy(clipColor = cName)
                }
            }
        )
    } + ResolveContextMenuEntry(
        label = "Clear Clip Color",
        enabled = photo.clipColor.isNotBlank(),
        onClick = {
            updatePhotoItems(targetIds, controller, "Cleared Clip Color") {
                it.copy(clipColor = "")
            }
        }
    )

    val inActiveAlbum = activeAlbum != null && photo.id in activeAlbum.photoMediaIds

    return buildList {
        add(
            ResolveContextMenuEntry(
                label = "Pick",
                shortcut = "P",
                isChecked = photo.photoCullState == PhotoCullState.PICK,
                onClick = {
                    updatePhotoItems(targetIds, controller, "Marked ${targetIds.size} photo(s) as Pick") {
                        it.copy(photoCullState = PhotoCullState.PICK)
                    }
                }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Unpick",
                shortcut = "U",
                isChecked = photo.photoCullState == PhotoCullState.NEUTRAL,
                onClick = {
                    updatePhotoItems(targetIds, controller, "Cleared Pick/Reject on ${targetIds.size} photo(s)") {
                        it.copy(photoCullState = PhotoCullState.NEUTRAL)
                    }
                }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Reject",
                shortcut = "X",
                isChecked = photo.photoCullState == PhotoCullState.REJECT,
                isDividerAfter = true,
                onClick = {
                    updatePhotoItems(targetIds, controller, "Marked ${targetIds.size} photo(s) as Rejected") {
                        it.copy(photoCullState = PhotoCullState.REJECT)
                    }
                }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Rating",
                isDividerAfter = true,
                children = ratingSubmenu
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Copy Adjustments",
                shortcut = "Ctrl+C",
                onClick = {
                    controller.updateUi {
                        it.copy(
                            clipboardPhotoVersion = photoVer,
                            clipboardPhotoRawExt = if (photo.isRawStill) "RAW" else "RGB",
                            statusBannerMessage = "Copied Adjustments '${photoVer.name}' from '${photo.name}'"
                        )
                    }
                }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Paste Adjustments",
                shortcut = "Ctrl+V",
                enabled = state.clipboardPhotoVersion != null,
                onClick = {
                    val donorVer = state.clipboardPhotoVersion ?: return@ResolveContextMenuEntry
                    updatePhotoItems(targetIds, controller, "Pasted Adjustments onto ${targetIds.size} photo(s)") { item ->
                        val versions = item.photoVersions.ifEmpty { listOf(PhotoGradeVersion(name = "Version 1")) }.toMutableList()
                        val idx = item.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
                        val curVer = versions[idx]
                        val pasted = syncVersionAdjustmentsToGraph(
                            curVer.copy(
                                rawSettings = if (item.isRawStill) donorVer.rawSettings else curVer.rawSettings,
                                sourceLookEnabled = donorVer.sourceLookEnabled,
                                sourceLook = donorVer.sourceLook,
                                sourceLookIntensity = donorVer.sourceLookIntensity,
                                appliedEffects = donorVer.appliedEffects,
                                nodeGraph = clonePhotoNodeGraphFreshIds(donorVer.nodeGraph)
                            ),
                            donorVer.adjustments
                        )
                        versions[idx] = pasted
                        item.copy(photoVersions = versions, activePhotoVersionIndex = idx)
                    }
                }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Paste Attributes...",
                shortcut = "Alt+V",
                enabled = state.clipboardPhotoVersion != null,
                onClick = { controller.updateUi { it.copy(showPasteAttributesDialog = true) } }
            )
        )
        if (onMiddleClickGradeCopy != null && state.selectedMediaPoolItemIds.size > 1) {
            add(
                ResolveContextMenuEntry(
                    label = "Copy Grade From This Photo to Selected",
                    onClick = { onMiddleClickGradeCopy(photo) }
                )
            )
        }
        add(
            ResolveContextMenuEntry(
                label = "Reset All Adjustments",
                onClick = {
                    updatePhotoItems(targetIds, controller, "Reset All Adjustments on ${targetIds.size} photo(s)") { item ->
                        val versions = item.photoVersions.ifEmpty { listOf(PhotoGradeVersion(name = "Version 1")) }.toMutableList()
                        val idx = item.activePhotoVersionIndex.coerceIn(0, versions.lastIndex)
                        versions[idx] = PhotoGradeVersion(name = versions[idx].name)
                        item.copy(photoVersions = versions, activePhotoVersionIndex = idx)
                    }
                }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Create New Version",
                onClick = {
                    updatePhotoItem(photo.id, controller, "Created New Photo Version on '${photo.name}'") { item ->
                        val baseVersions = item.photoVersions.ifEmpty { listOf(PhotoGradeVersion(name = "Version 1")) }
                        val curIdx = item.activePhotoVersionIndex.coerceIn(0, baseVersions.lastIndex)
                        val nextNum = baseVersions.size + 1
                        val nextList = baseVersions + baseVersions[curIdx].copy(name = "Version $nextNum")
                        item.copy(photoVersions = nextList, activePhotoVersionIndex = nextList.lastIndex)
                    }
                }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Append Selected Photos to Active Timeline",
                isDividerAfter = true,
                onClick = {
                    val proj = state.activeProject
                    val targetPhotos = proj.mediaPool.filter {
                        it.id in targetIds && (it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO)
                    }.ifEmpty { listOf(photo) }
                    appendPhotosToActiveTimeline(targetPhotos, state, controller)
                }
            )
        )
        if (activeAlbum != null) {
            if (!inActiveAlbum) {
                add(
                    ResolveContextMenuEntry(
                        label = "Add to '${activeAlbum.name}'",
                        onClick = {
                            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Added ${targetIds.size} photo(s) to '${activeAlbum.name}'") { proj ->
                                proj.copy(
                                    photoAlbums = proj.photoAlbums.map { alb ->
                                        if (alb.id == activeAlbum.id) {
                                            alb.copy(photoMediaIds = (alb.photoMediaIds + targetIds).distinct())
                                        } else alb
                                    }
                                )
                            }
                        }
                    )
                )
            } else {
                add(
                    ResolveContextMenuEntry(
                        label = "Remove from Album",
                        onClick = {
                            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Removed ${targetIds.size} photo(s) from '${activeAlbum.name}'") { proj ->
                                proj.copy(
                                    photoAlbums = proj.photoAlbums.map { alb ->
                                        if (alb.id == activeAlbum.id) {
                                            alb.copy(photoMediaIds = alb.photoMediaIds.filterNot { it in targetIds })
                                        } else alb
                                    }
                                )
                            }
                        }
                    )
                )
            }
        }
        add(
            ResolveContextMenuEntry(
                label = "Create New Photo Album...",
                isDividerAfter = true,
                onClick = { controller.updateUi { it.copy(showNewPhotoAlbumDialog = true) } }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Clip Color",
                swatchColor = resolveClipColorOrNull(photo.clipColor),
                isDividerAfter = true,
                children = clipColorSubmenu
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Quick Export...",
                onClick = { controller.updateUi { it.copy(showQuickExportDialog = true) } }
            )
        )
    }
}

