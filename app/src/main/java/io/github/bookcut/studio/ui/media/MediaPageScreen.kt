/**
 * BookCut Studio — Media Ingest, Organization & Inspection Page Shell (`ui.media`).
 *
 * Orchestrates Page 1 (Media Page) workspace regions: Media Storage browser, Checksum Clone Tool,
 * Source Media Viewer with live embedded audio metering, Bins/Smart Bins/Power Bins sidebar, Master
 * Media Pool grid/list browser, right-hand Clip Inspector & Metadata editors, desktop drag-and-drop
 * bin/timeline tracking, and top workspace toolbar toggles.
 *
 * 日本語:
 * BookCut Studio のメディア取り込み・整理・検収ページシェル（`ui.media`）。
 * メディアストレージ階層ブラウザ、チェックサム検証付きクローンツール、ソースメディアビューア、
 * ビン／スマートビン／パワービンサイドバー、メディアプール一覧、クリップインスペクタ＆メタデータパネル、
 * ならびにビン間ドラッグ＆ドロップ追跡と上部ツールバーを統括します。
 */
package io.github.bookcut.studio.ui.media

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Page 1: BookCut Studio Media Page.
 *
 * Core media management capabilities:
 * - Hierarchical `Media Storage` volume/folder tree + `Frame Sequence` / `Show Individual Frames` sequence grouper
 * - Optional Center `Clone Tool` backup queue (`XXHash64`, `MD5`, `SHA256`, `CRC32`, `SHA1`, `SHA512`) wired to
 *   `controller.executeCloneJobAsync(jobId)` + custom Source/Destination inputs + `.mhl` verification badge
 * - Source `Media Viewer` with `pointerInput(Unit)` + `rememberUpdatedState` scrub bar (zero drag cancellation),
 *   Viewer Zoom dropdown, In/Out brackets, and J/K/L transport
 * - Smart Bins (Auto Smart Bins `Video`, `Audio`, `Stills`, `Timelines`, `Subclips`, `Multicam` + Multi-rule
 *   `Create/Edit Smart Bin` modal matching `All`/`Any` rules) & cross-project `Power Bins` (`state.showPowerBins` & `state.powerBinItems`)
 * - `SceneCutDetectionModal` (`state.showSceneCutDetectorModal`) with 3-Up Frame Comparison (`Frame N-1`, `Cut Frame N`, `Frame N+1`),
 *   real frame-to-frame luma-difference graph, draggable horizontal Magenta Threshold Line, `Add Cut` / `Remove` / `Prune`,
 *   and `Split and Add to Media Pool` creating real `MediaItemType.SUBCLIP` items
 * - `Auto Sync Audio` supporting `Sync by Timecode` AND `Sync by Waveform` (real PCM envelope cross-correlation via `RealMediaDecoder`)
 * - Live 6-Tab Media Inspector (`Video`, `Audio`, `Effects`, `Transition`, `Image`, `File`) + Metadata category dropdown
 *   (`All Groups`, `Shot & Scene`, `Camera`, `Audio`, `Clip Details`) & editable Scene/Shot/Take/Angle/Good Take/Keywords/Comments.
 *
 * 日本語: メディアページのビン領域座標とドラッグ中ポインター座標を追跡し、ドロップ対象ビンを判定するヘルパークラスです。
 */
internal class MediaBinDropTracker {
    val binBoundsInRoot = mutableStateMapOf<String, Rect>()
    var dragPointerInRoot by mutableStateOf<Offset?>(null)

    fun findHoveredBinId(): String? {
        val pt = dragPointerInRoot ?: return null
        return binBoundsInRoot.entries.firstOrNull { (_, rect) -> rect.contains(pt) }?.key
    }
}

/**
 * Top-level Media Page composable coordinating Storage, Clone Tool, Source Viewer, Bins/Smart Bins,
 * Media Pool browser, Embedded Audio meters, Inspector/Metadata panels, and Sync/Scene-Cut modals.
 * 日本語: メディアストレージ・クローンツール・ソースビューア・ビン／スマートビン・メディアプール・インスペクタを統合するメディアページ本体。
 */
@Composable
fun MediaPageScreen(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val context = LocalContext.current
    val project = state.activeProject
    var expandLeftStorageFullHeight by remember { mutableStateOf(false) }
    var activeSmartFilter by remember { mutableStateOf<String?>(null) }
    var mediaPoolViewMode by remember { mutableStateOf("Thumbnails") } // "Thumbnails", "List", "Metadata"
    var mediaPoolSearch by remember { mutableStateOf("") }
    var mediaPoolSort by remember { mutableStateOf("Name") }
    var thumbZoom by remember { mutableFloatStateOf(1.0f) }
    var transientStoragePreview by remember { mutableStateOf<MediaPoolItem?>(null) }
    var revealStorageSignal by remember { mutableStateOf<Pair<Long, MediaPoolItem>?>(null) }
    val binDropTracker = remember { MediaBinDropTracker() }
    var rootOriginInWindow by remember { mutableStateOf(Offset.Zero) }

    // Modal triggers local to Media Page
    var editingSmartBin by remember { mutableStateOf<SmartBinDefinition?>(null) }
    var showSmartBinModal by remember { mutableStateOf(false) }
    var showAutoSyncAudioModal by remember { mutableStateOf(false) }

    // Register all project + power bin media items so Subclip parent resolution always succeeds
    LaunchedEffect(project.mediaPool, state.powerBinItems) {
        RealMediaDecoder.registerMediaPoolItems(project.mediaPool + state.powerBinItems)
    }

    val combinedPool = remember(project.mediaPool, state.powerBinItems) {
        val existingIds = project.mediaPool.map { it.id }.toHashSet()
        project.mediaPool + state.powerBinItems.filter { it.id !in existingIds }
    }

    val activePoolMedia: MediaPoolItem? = remember(combinedPool, state.sourceViewerMediaId, state.selectedMediaPoolItemIds) {
        combinedPool.firstOrNull { it.id == state.sourceViewerMediaId }
            ?: combinedPool.firstOrNull { it.id in state.selectedMediaPoolItemIds }
            ?: project.mediaPool.firstOrNull()
    }
    val activeSourceMedia: MediaPoolItem? = transientStoragePreview ?: activePoolMedia

    // Clear transient storage preview whenever user selects a Media Pool item
    LaunchedEffect(state.sourceViewerMediaId, state.selectedMediaPoolItemIds) {
        transientStoragePreview = null
    }

    // Probe unimported storage entry asynchronously on Dispatchers.IO for accurate rotated dimensions, FPS, duration & audio channels
    LaunchedEffect(transientStoragePreview?.id) {
        val snapshot = transientStoragePreview ?: return@LaunchedEffect
        val uriOrPath = snapshot.filePathOrUri.trim()
        if (uriOrPath.isEmpty()) return@LaunchedEffect
        val defaultFps = project.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val probe = withContext(Dispatchers.IO) {
            runCatching {
                RealMediaDecoder.probeMedia(
                    context = context,
                    uriOrPath = uriOrPath,
                    fallbackName = snapshot.name,
                    defaultFps = defaultFps
                )
            }.getOrNull()
        } ?: return@LaunchedEffect

        if (transientStoragePreview?.id == snapshot.id) {
            val isSeq = snapshot.videoCodec == "Image Sequence"
            val resolvedType = if (isSeq) MediaItemType.VIDEO_ONLY else probe.type
            val safeFps = probe.fps.takeIf { it.isFinite() && it > 0.0 } ?: defaultFps
            val nativeProbedFps = probe.fps.takeIf { it.isFinite() && it > 0.0 } ?: safeFps
            val effAudioChannels = if (isSeq) 0 else probe.audioChannels.coerceAtLeast(0)
            val effAudioSampleRate = if (effAudioChannels > 0) probe.audioSampleRate.coerceAtLeast(8_000) else 0
            val effDurationFrames = if (isSeq) snapshot.durationFrames else probe.durationFrames.coerceAtLeast(1L)
            transientStoragePreview = snapshot.copy(
                type = resolvedType,
                width = if (resolvedType == MediaItemType.AUDIO) 0 else probe.width.coerceAtLeast(1),
                height = if (resolvedType == MediaItemType.AUDIO) 0 else probe.height.coerceAtLeast(1),
                fps = safeFps,
                nativeFps = nativeProbedFps,
                durationFrames = effDurationFrames,
                startTc = probe.startTc.ifBlank { snapshot.startTc },
                videoCodec = if (isSeq) "Image Sequence" else probe.videoCodec,
                audioCodec = probe.audioCodec,
                audioChannels = effAudioChannels,
                audioSampleRate = effAudioSampleRate,
                bitDepth = probe.bitDepth.coerceIn(8, 32),
                exif = probe.exif
            )
        }
    }

    val showRightDock = state.mediaShowAudioMeters || state.mediaShowInspector || state.mediaShowMetadata

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.PanelBodyBg)
            .onGloballyPositioned { coords -> rootOriginInWindow = coords.positionInRoot() }
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.PanelBodyBg)
    ) {
        // 1. Top Workspace Toolbar (`30dp`, `#17181A`)
        MediaPageTopToolbar(
            state = state,
            controller = controller,
            expandLeftFull = expandLeftStorageFullHeight,
            onToggleExpandLeft = { expandLeftStorageFullHeight = !expandLeftStorageFullHeight }
        )
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // 2. Main 4-Quadrant + Right-Dock Workspace Body
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // Left + Center Workspace Column (Upper Storage/Clone/Viewer + Lower Media Pool)
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Upper Band: Media Storage | Clone Tool | Source Media Viewer
                Row(
                    modifier = Modifier
                        .weight(if (expandLeftStorageFullHeight) 0.56f else 0.52f)
                        .fillMaxWidth()
                ) {
                    if (state.mediaShowStorage) {
                        MediaStoragePanel(
                            state = state,
                            project = project,
                            selectedBinId = state.selectedBinId,
                            controller = controller,
                            revealStorageSignal = revealStorageSignal,
                            onPreviewStorageEntry = { previewItem ->
                                transientStoragePreview = previewItem
                                controller.seekSourceFrame(0L)
                            },
                            onImportedItem = {
                                transientStoragePreview = null
                            },
                            modifier = Modifier
                                .weight(0.38f)
                                .fillMaxHeight()
                        )
                        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    if (state.mediaShowCloneTool) {
                        MediaCloneToolPanel(
                            project = project,
                            activeSourceMedia = activeSourceMedia,
                            controller = controller,
                            modifier = Modifier
                                .width(296.dp)
                                .fillMaxHeight()
                        )
                        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    MediaSourceViewerPanel(
                        state = state,
                        project = project,
                        sourceMedia = activeSourceMedia,
                        controller = controller,
                        modifier = Modifier
                            .weight(0.62f)
                            .fillMaxHeight()
                    )
                }

                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // Lower Band: Bins + Smart Bins + Power Bins | Master Media Pool
                Row(
                    modifier = Modifier
                        .weight(if (expandLeftStorageFullHeight) 0.44f else 0.48f)
                        .fillMaxWidth()
                ) {
                    MediaBinsSidebar(
                        state = state,
                        project = project,
                        selectedBinId = state.selectedBinId,
                        activeSmartFilter = activeSmartFilter,
                        binDropTracker = binDropTracker,
                        onSelectBin = { binId ->
                            activeSmartFilter = null
                            controller.updateUi { it.copy(selectedBinId = binId) }
                        },
                        onSelectSmartFilter = { filterKey ->
                            val nextFilter = if (activeSmartFilter == filterKey) null else filterKey
                            activeSmartFilter = nextFilter
                            if (nextFilter != null && nextFilter.startsWith("custom:")) {
                                val sbId = nextFilter.removePrefix("custom:")
                                controller.updateUi { it.copy(selectedBinId = sbId) }
                            } else if (nextFilter == null && SourceTapeHelper.resolveSmartBin(state.selectedBinId, project.smartBins) != null) {
                                controller.updateUi { it.copy(selectedBinId = "master") }
                            }
                        },
                        onOpenSmartBinModal = { existing ->
                            editingSmartBin = existing
                            showSmartBinModal = true
                        },
                        controller = controller,
                        modifier = Modifier
                            .width(204.dp)
                            .fillMaxHeight()
                    )

                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    MediaPoolBrowserPanel(
                        state = state,
                        project = project,
                        activeSmartFilter = activeSmartFilter,
                        viewMode = mediaPoolViewMode,
                        onViewModeChange = { mediaPoolViewMode = it },
                        searchQuery = mediaPoolSearch,
                        onSearchChange = { mediaPoolSearch = it },
                        sortBy = mediaPoolSort,
                        onSortChange = { mediaPoolSort = it },
                        thumbZoom = thumbZoom,
                        onThumbZoomChange = { z ->
                            if (z.isFinite()) thumbZoom = z.coerceIn(0.7f, 1.8f)
                        },
                        onOpenAutoSyncModal = { showAutoSyncAudioModal = true },
                        onRevealInMediaStorage = { targetItem ->
                            controller.updateUi {
                                it.copy(
                                    mediaShowStorage = true,
                                    statusBannerMessage = "Revealed '${targetItem.name}' in Media Storage"
                                )
                            }
                            revealStorageSignal = ((revealStorageSignal?.first ?: 0L) + 1L) to targetItem
                        },
                        binDropTracker = binDropTracker,
                        controller = controller,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }

            // Right Column: Upper (Embedded Audio OR 6-Tab Inspector) + Lower (Metadata)
            if (showRightDock) {
                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                Column(
                    modifier = Modifier
                        .width(344.dp)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelBodyBg)
                ) {
                    if (state.mediaShowInspector) {
                        MediaClipInspectorPanel(
                            state = state,
                            sourceMedia = activeSourceMedia,
                            project = project,
                            controller = controller,
                            modifier = Modifier
                                .weight(if (state.mediaShowMetadata) 0.55f else 1f)
                                .fillMaxWidth()
                        )
                    } else if (state.mediaShowAudioMeters) {
                        MediaEmbeddedAudioPanel(
                            isPlaying = state.isPlaying,
                            frameIndex = state.sourceViewerFrame,
                            liveLeftDb = state.liveAudioLeftDb,
                            liveRightDb = state.liveAudioRightDb,
                            sourceMedia = activeSourceMedia,
                            onScrubToFrame = { targetF -> controller.seekSourceFrame(targetF) },
                            modifier = Modifier
                                .weight(if (state.mediaShowMetadata) 0.50f else 1f)
                                .fillMaxWidth()
                        )
                    }

                    if ((state.mediaShowAudioMeters || state.mediaShowInspector) && state.mediaShowMetadata) {
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    if (state.mediaShowMetadata) {
                        MediaMetadataPanel(
                            sourceMedia = activeSourceMedia,
                            controller = controller,
                            state = state,
                            project = project,
                            modifier = Modifier
                                .weight(if (state.mediaShowAudioMeters || state.mediaShowInspector) 0.45f else 1f)
                                .fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    // Floating Drag Ghost Pill while dragging Media Pool clips onto Bins
    val activeDrag = state.activeDragPayload as? ResolveDragPayload.MediaPoolClip
    val ptrInRoot = binDropTracker.dragPointerInRoot
    if (activeDrag != null && ptrInRoot != null) {
        val hoveredId = binDropTracker.findHoveredBinId()
        val hoveredName = hoveredId?.let { bid -> project.bins.firstOrNull { it.id == bid }?.name }
        val clipCount = (state.selectedMediaPoolItemIds + activeDrag.mediaItemId).size
        val ghostLabel = if (hoveredName != null) {
            "Move $clipCount clip(s) → $hoveredName"
        } else {
            val cName = combinedPool.firstOrNull { it.id == activeDrag.mediaItemId }?.name ?: "Clip"
            "Drag Clip: $cName"
        }
        val relX = (ptrInRoot.x - rootOriginInWindow.x + 12f).takeIf { it.isFinite() } ?: 40f
        val relY = (ptrInRoot.y - rootOriginInWindow.y - 18f).takeIf { it.isFinite() } ?: 40f
        Box(
            modifier = Modifier
                .offset { IntOffset(relX.roundToInt().coerceAtLeast(0), relY.roundToInt().coerceAtLeast(0)) }
                .background(ResolveColors.ElevatedCardBg, RoundedCornerShape(4.dp))
                .border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(
                text = ghostLabel,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary
            )
        }
    }
    }

    // Scene Cut Detection Modal (`state.showSceneCutDetectorModal`)
    if (state.showSceneCutDetectorModal) {
        SceneCutDetectionModal(
            state = state,
            controller = controller
        )
    }

    // Create / Edit Smart Bin Modal
    if (showSmartBinModal) {
        SmartBinEditorModal(
            project = project,
            initialSmartBin = editingSmartBin,
            onDismiss = {
                showSmartBinModal = false
                editingSmartBin = null
            },
            onSave = { savedDef ->
                controller.mutateProject(
                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                    bannerMessage = "Saved Smart Bin '${savedDef.name}'"
                ) { proj ->
                    val exists = proj.smartBins.any { it.id == savedDef.id }
                    val updatedList = if (exists) {
                        proj.smartBins.map { if (it.id == savedDef.id) savedDef else it }
                    } else {
                        proj.smartBins + savedDef
                    }
                    proj.copy(smartBins = updatedList)
                }
                activeSmartFilter = "custom:${savedDef.id}"
                controller.updateUi { it.copy(selectedBinId = savedDef.id) }
                showSmartBinModal = false
                editingSmartBin = null
            }
        )
    }

    // Auto Sync Audio Modal (Timecode & Waveform Cross-Correlation)
    if (showAutoSyncAudioModal) {
        AutoSyncAudioModal(
            state = state,
            project = project,
            controller = controller,
            onDismiss = { showAutoSyncAudioModal = false }
        )
    }
}

// ============================================================================
// IMMEDIATE DESKTOP DRAG SOURCE MODIFIER FOR MEDIA POOL ITEMS (`pointerInput(Unit)`)
// ============================================================================

/**
 * Pointer-input modifier enabling drag-and-drop of Media Pool clips into Bins or onto timelines.
 * 日本語: メディアプール内のクリップをビンやタイムラインへドラッグ＆ドロップ可能にする Modifier 拡張。
 */
internal fun Modifier.mediaPoolDesktopDragSource(
    item: MediaPoolItem,
    state: ResolveWorkspaceState,
    binDropTracker: MediaBinDropTracker,
    controller: ResolveController
): Modifier = composed {
    val latestItem by rememberUpdatedState(item)
    val latestState by rememberUpdatedState(state)
    val latestTracker by rememberUpdatedState(binDropTracker)
    val latestController by rememberUpdatedState(controller)
    var originInRoot by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { coords -> originInRoot = coords.positionInRoot() }
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { startOffset ->
                    val payload = ResolveDragPayload.MediaPoolClip(latestItem.id)
                    latestTracker.dragPointerInRoot = originInRoot + startOffset
                    latestController.updateUi {
                        it.copy(activeDragPayload = payload)
                    }
                },
                onDragEnd = {
                    val targetBinId = latestTracker.findHoveredBinId()
                    val snapState = latestState
                    val dragPayload = snapState.activeDragPayload as? ResolveDragPayload.MediaPoolClip
                        ?: ResolveDragPayload.MediaPoolClip(latestItem.id)
                    if (targetBinId != null) {
                        val moveIds = snapState.selectedMediaPoolItemIds + dragPayload.mediaItemId
                        val targetBin = snapState.activeProject.bins.firstOrNull { it.id == targetBinId }
                        if (SourceTapeHelper.isVirtualPowerBinId(targetBinId) || targetBin?.isPowerBin == true) {
                            val clipsToCopy = snapState.activeProject.mediaPool.filter { it.id in moveIds }
                            if (clipsToCopy.isNotEmpty()) {
                                val pBinDest = if (targetBin?.isPowerBin == true) targetBinId else "power_master"
                                latestController.updateUi { st ->
                                    val existingNames = st.powerBinItems.map { it.name }.toHashSet()
                                    val additions = clipsToCopy.filter { it.name !in existingNames }.map { it.copy(binId = pBinDest) }
                                    st.copy(
                                        showPowerBins = true,
                                        powerBinItems = st.powerBinItems + additions,
                                        statusBannerMessage = "Copied ${clipsToCopy.size} clip(s) to Power Bin"
                                    )
                                }
                            }
                        } else {
                            val binLabel = targetBin?.name ?: "Master"
                            latestController.mutateProject(
                                UndoStackDomain.TIMELINE_EDITORIAL,
                                "Moved ${moveIds.size} clip(s) to '$binLabel'"
                            ) { proj ->
                                val safeDestBin = SourceTapeHelper.writableTargetBinId(targetBinId, proj.bins)
                                proj.copy(
                                    mediaPool = proj.mediaPool.map { mp ->
                                        if (mp.id in moveIds) mp.copy(binId = safeDestBin) else mp
                                    }
                                )
                            }
                        }
                    }
                    latestTracker.dragPointerInRoot = null
                    latestController.updateUi { it.copy(activeDragPayload = null) }
                },
                onDragCancel = {
                    latestTracker.dragPointerInRoot = null
                    latestController.updateUi { it.copy(activeDragPayload = null) }
                },
                onDrag = { change, _ ->
                    change.consume()
                    latestTracker.dragPointerInRoot = originInRoot + change.position
                }
            )
        }
}

// ============================================================================
// TOP BAR
// ============================================================================

/**
 * Upper toolbar of the Media Page with panel visibility toggles, Clone Tool switch, and import/sync shortcuts.
 * 日本語: パネル表示切替・クローンツール起動・メディア読み込み操作を備えたメディアページ上部ツールバー。
 */
@Composable
internal fun MediaPageTopToolbar(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    expandLeftFull: Boolean,
    onToggleExpandLeft: () -> Unit
) {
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
            IconButton(
                onClick = onToggleExpandLeft,
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.VerticalSplit,
                    contentDescription = "Expand Left Layout",
                    tint = if (expandLeftFull) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                    modifier = Modifier.size(14.dp)
                )
            }
            ResolveToolbarToggle(
                label = "Media Storage",
                icon = Icons.Default.Folder,
                active = state.mediaShowStorage,
                onClick = { controller.updateUi { it.copy(mediaShowStorage = !it.mediaShowStorage) } }
            )
            ResolveToolbarToggle(
                label = "Clone Tool",
                icon = Icons.Default.ContentCopy,
                active = state.mediaShowCloneTool,
                onClick = { controller.updateUi { it.copy(mediaShowCloneTool = !it.mediaShowCloneTool) } }
            )
        }

        Text(
            text = state.activeProject.name,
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
                label = "Audio",
                icon = Icons.Default.MusicNote,
                active = state.mediaShowAudioMeters && !state.mediaShowInspector,
                onClick = {
                    controller.updateUi {
                        val turnOn = !(it.mediaShowAudioMeters && !it.mediaShowInspector)
                        it.copy(
                            mediaShowAudioMeters = turnOn,
                            mediaShowInspector = if (turnOn) false else it.mediaShowInspector
                        )
                    }
                }
            )
            ResolveToolbarToggle(
                label = "Metadata",
                icon = Icons.Default.LocalOffer,
                active = state.mediaShowMetadata,
                onClick = { controller.updateUi { it.copy(mediaShowMetadata = !it.mediaShowMetadata) } }
            )
            ResolveToolbarToggle(
                label = "Inspector",
                icon = Icons.Default.Tune,
                active = state.mediaShowInspector,
                onClick = {
                    controller.updateUi {
                        val turnOn = !it.mediaShowInspector
                        it.copy(
                            mediaShowInspector = turnOn,
                            mediaShowAudioMeters = if (turnOn) false else it.mediaShowAudioMeters
                        )
                    }
                }
            )
            Text(
                text = "Capture",
                fontSize = 11.sp,
                color = ResolveColors.TextDisabled,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
    }
}
