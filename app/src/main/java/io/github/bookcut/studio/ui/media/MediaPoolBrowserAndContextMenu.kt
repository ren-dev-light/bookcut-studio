/**
 * BookCut Studio — Master Media Pool Grid/List Browser & Clip Context Menu Actions (`ui.media`).
 *
 * Implements the lower-center Media Pool browser supporting Thumbnail Grid, Metadata List, and Filmstrip
 * views, search/filter/sort bars, live hover scrub thumbnails, proxy/usage/flag badges, clipboard
 * copy/paste across bins, cascading media removal across timelines, and the comprehensive right-click
 * Media Pool context menu (Create Timeline Using Selected Clips, Scene Cut Detection, Auto Sync Audio,
 * Proxy generation/linking, Clip Attributes, Poster Frame, and Color Tags).
 *
 * 日本語:
 * BookCut Studio のマスターメディアプール（グリッド／リスト表示）＆コンテキストメニュー（`ui.media`）。
 * サムネイルグリッド／メタデータリスト表示切替、検索・ソート、プロキシ／使用回数／フラグバッジ描画、
 * ビン間コピー＆ペースト、タイムライン連動削除、および選択クリップからの新規タイムライン作成・シーンカット検出・
 * 音声自動同期・プロキシ管理・クリップ属性変更等を備えた右クリックメニューを実装します。
 */
package io.github.bookcut.studio.ui.media

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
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
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ============================================================================
// LOWER-CENTER: MASTER MEDIA POOL + SCENE CUT & AUTO SYNC AUDIO ACTIONS
// ============================================================================

/**
 * Master Media Pool browser with Thumbnail Grid / Metadata List modes, search, sorting, and batch actions.
 * 日本語: サムネイルグリッド／メタデータリスト表示切替、検索・ソート・一括操作を備えたメディアプールブラウザ。
 */
@Composable
internal fun MediaPoolBrowserPanel(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    activeSmartFilter: String?,
    viewMode: String,
    onViewModeChange: (String) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    sortBy: String,
    onSortChange: (String) -> Unit,
    thumbZoom: Float,
    onThumbZoomChange: (Float) -> Unit,
    onOpenAutoSyncModal: () -> Unit,
    onRevealInMediaStorage: (MediaPoolItem) -> Unit = {},
    binDropTracker: MediaBinDropTracker,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    var showSearch by remember { mutableStateOf(false) }
    var sortDropdownOpen by remember { mutableStateOf(false) }
    var emptyPoolMenuOpen by remember { mutableStateOf(false) }
    var emptyPoolMenuOffset by remember { mutableStateOf(Offset.Zero) }
    val safeThumbZoom = thumbZoom.takeIf { it.isFinite() }?.coerceIn(0.7f, 1.8f) ?: 1.0f
    val proxiesDisabledGlobally = project.settings.proxyHandlingModeEnum == ProxyHandlingMode.DISABLE_ALL_PROXIES

    val isViewingPowerBin = remember(project.bins, state.selectedBinId, activeSmartFilter) {
        activeSmartFilter == null && (
            SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) ||
                project.bins.any { it.id == state.selectedBinId && it.isPowerBin }
            )
    }

    val resolvedSelectedSmartBin = remember(project.smartBins, state.selectedBinId, activeSmartFilter) {
        if (activeSmartFilter == null) SourceTapeHelper.resolveSmartBin(state.selectedBinId, project.smartBins) else null
    }

    val displayedItems = remember(project.mediaPool, project.bins, project.smartBins, state.powerBinItems, state.selectedBinId, activeSmartFilter, resolvedSelectedSmartBin, searchQuery, sortBy, isViewingPowerBin) {
        val base = when {
            activeSmartFilter != null && activeSmartFilter.startsWith("custom:") -> {
                val sbId = activeSmartFilter.removePrefix("custom:")
                val def = SourceTapeHelper.resolveSmartBin(sbId, project.smartBins)
                if (def != null) project.mediaPool.filter { evaluateSmartBinDefinition(def, it) } else project.mediaPool
            }
            activeSmartFilter == "video" -> project.mediaPool.filter { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY }
            activeSmartFilter == "audio" -> project.mediaPool.filter { it.type == MediaItemType.AUDIO }
            activeSmartFilter == "stills" -> project.mediaPool.filter { it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO }
            activeSmartFilter == "timelines" -> project.mediaPool.filter { it.type == MediaItemType.TIMELINE || it.type == MediaItemType.PHOTO_ALBUM }
            activeSmartFilter == "subclips" -> project.mediaPool.filter { it.type == MediaItemType.SUBCLIP }
            activeSmartFilter == "multicam" -> project.mediaPool.filter { it.type == MediaItemType.MULTICAM_CLIP || it.multicamAngles.isNotEmpty() }
            activeSmartFilter == "flagged" -> project.mediaPool.filter { it.flags.isNotEmpty() }
            activeSmartFilter == "picks" -> project.mediaPool.filter { it.photoCullState == PhotoCullState.PICK }
            resolvedSelectedSmartBin != null -> {
                project.mediaPool.filter { evaluateSmartBinDefinition(resolvedSelectedSmartBin, it) }
            }
            isViewingPowerBin -> {
                val localInPbin = project.mediaPool.filter {
                    it.binId == state.selectedBinId ||
                        (SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) && SourceTapeHelper.isVirtualPowerBinId(it.binId))
                }
                val localIds = localInPbin.map { it.id }.toHashSet()
                localInPbin + state.powerBinItems.filter { it.id !in localIds }
            }
            else -> {
                if (state.selectedBinId == "master") {
                    if (searchQuery.isNotBlank()) {
                        val powerBinIds = project.bins.filter { it.isPowerBin }.map { it.id }.toHashSet()
                        project.mediaPool.filter { it.binId !in powerBinIds && !SourceTapeHelper.isVirtualPowerBinId(it.binId) }
                    } else {
                        project.mediaPool.filter { it.binId == "master" }
                    }
                } else {
                    project.mediaPool.filter { it.binId == state.selectedBinId }
                }
            }
        }.filter { item ->
            val trimmed = searchQuery.trim()
            if (trimmed.isEmpty()) {
                true
            } else {
                val tokens = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
                tokens.all { token ->
                    item.name.lowercase().contains(token) ||
                        item.scene.lowercase().contains(token) ||
                        item.shot.lowercase().contains(token) ||
                        item.take.lowercase().contains(token) ||
                        item.cameraAngle.lowercase().contains(token) ||
                        item.description.lowercase().contains(token) ||
                        item.comments.lowercase().contains(token) ||
                        item.people.lowercase().contains(token) ||
                        item.reelName.lowercase().contains(token) ||
                        item.clipColor.lowercase().contains(token) ||
                        item.keywords.any { kw -> kw.lowercase().contains(token) } ||
                        item.flags.any { fl -> fl.lowercase().contains(token) } ||
                        item.markers.any { mk ->
                            mk.name.lowercase().contains(token) ||
                                mk.note.lowercase().contains(token) ||
                                mk.color.lowercase().contains(token) ||
                                mk.keywords.any { kw -> kw.lowercase().contains(token) }
                        } ||
                        (item.transcription?.segments?.any { seg ->
                            seg.text.lowercase().contains(token) ||
                                seg.speaker.lowercase().contains(token) ||
                                seg.words.any { w -> w.text.lowercase().contains(token) }
                        } == true)
                }
            }
        }

        when (sortBy) {
            "Type" -> base.sortedBy { it.type.label }
            "FPS" -> base.sortedByDescending { it.fps }
            "Duration" -> base.sortedByDescending { it.durationFrames }
            "Scene" -> base.sortedBy { it.scene }
            else -> base.sortedBy { it.name.lowercase(Locale.US) }
        }
    }

    val activeBinTitle = remember(project.bins, project.smartBins, state.selectedBinId, activeSmartFilter, resolvedSelectedSmartBin, isViewingPowerBin) {
        when {
            activeSmartFilter != null && activeSmartFilter.startsWith("custom:") -> {
                val sbId = activeSmartFilter.removePrefix("custom:")
                SourceTapeHelper.resolveSmartBin(sbId, project.smartBins)?.name ?: "Smart Bin"
            }
            activeSmartFilter != null -> activeSmartFilter.replaceFirstChar { it.uppercase() }
            resolvedSelectedSmartBin != null -> resolvedSelectedSmartBin.name
            isViewingPowerBin -> "Power Bin: ${project.bins.firstOrNull { it.id == state.selectedBinId }?.name ?: "Master"}"
            else -> project.bins.firstOrNull { it.id == state.selectedBinId }?.name ?: "Master"
        }
    }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        // Media Pool Header (`28dp`)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = activeBinTitle,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isViewingPowerBin) Color(0xFFF8CD1C) else ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "(${displayedItems.size})",
                fontSize = 10.sp,
                color = ResolveColors.TextMuted
            )

            // Quick Action Pills: Scene Cut Detector & Auto Sync Audio
            ResolvePillButton(
                text = "Scene Cut",
                height = 20.dp,
                onClick = {
                    val targetId = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull()
                    controller.updateUi {
                        it.copy(
                            showSceneCutDetectorModal = true,
                            sceneCutTargetMediaId = targetId
                        )
                    }
                }
            )
            ResolvePillButton(
                text = "Auto Sync Audio",
                height = 20.dp,
                onClick = onOpenAutoSyncModal
            )

            Spacer(Modifier.weight(1f))

            if (showSearch) {
                ResolveTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = "Filter Media Pool...",
                    modifier = Modifier.width(136.dp)
                )
            }

            if (viewMode == "Thumbnails") {
                Slider(
                    value = safeThumbZoom,
                    onValueChange = { z -> if (z.isFinite()) onThumbZoomChange(z) },
                    valueRange = 0.7f..1.8f,
                    modifier = Modifier.width(64.dp).height(16.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = ResolveColors.TextSecondary,
                        activeTrackColor = ResolveColors.TextMuted,
                        inactiveTrackColor = ResolveColors.InputFieldBg
                    )
                )
            }

            Icon(
                imageVector = Icons.Default.GridView,
                contentDescription = "Thumbnail View",
                tint = if (viewMode == "Thumbnails") ResolveColors.TextPrimary else ResolveColors.TextMuted,
                modifier = Modifier.size(15.dp).clickable { onViewModeChange("Thumbnails") }
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ViewList,
                contentDescription = "List View",
                tint = if (viewMode == "List") ResolveColors.TextPrimary else ResolveColors.TextMuted,
                modifier = Modifier.size(15.dp).clickable { onViewModeChange("List") }
            )
            Icon(
                imageVector = Icons.Default.Dns,
                contentDescription = "Metadata Slate View",
                tint = if (viewMode == "Metadata") ResolveColors.TextPrimary else ResolveColors.TextMuted,
                modifier = Modifier.size(15.dp).clickable { onViewModeChange("Metadata") }
            )
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Search Media Pool",
                tint = if (showSearch) ResolveColors.CoralRed else ResolveColors.TextMuted,
                modifier = Modifier.size(15.dp).clickable {
                    showSearch = !showSearch
                    if (!showSearch) onSearchChange("")
                }
            )

            Box {
                Icon(
                    imageVector = Icons.Default.Sort,
                    contentDescription = "Sort Media Pool",
                    tint = ResolveColors.TextSecondary,
                    modifier = Modifier.size(15.dp).clickable { sortDropdownOpen = true }
                )
                DropdownMenu(
                    expanded = sortDropdownOpen,
                    onDismissRequest = { sortDropdownOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf("Name", "Type", "FPS", "Duration", "Scene").forEach { mode ->
                        DropdownMenuItem(
                            text = { Text("Sort by $mode", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                sortDropdownOpen = false
                                onSortChange(mode)
                            }
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Media Pool Body (+ Empty Area Cursor-Anchored Context Menu)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                            val ch = ev.changes.firstOrNull()
                            if (ch != null && !ch.isConsumed) {
                                ch.consume()
                                emptyPoolMenuOffset = ch.position
                                emptyPoolMenuOpen = true
                            }
                        }
                    }
                }
                .padding(10.dp)
        ) {
            when (viewMode) {
                "Thumbnails" -> {
                    val cellMinW = (112f * safeThumbZoom).dp.coerceIn(78.dp, 210.dp)
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = cellMinW),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(displayedItems, key = { idx, it -> "${idx}_${it.id}" }) { index, item ->
                            MediaPoolThumbnailTile(
                                item = item,
                                displayedItems = displayedItems,
                                indexInDisplayed = index,
                                isSelected = item.id in state.selectedMediaPoolItemIds,
                                isPowerBinView = isViewingPowerBin,
                                tileScale = safeThumbZoom,
                                state = state,
                                onOpenAutoSyncModal = onOpenAutoSyncModal,
                                onRevealInMediaStorage = onRevealInMediaStorage,
                                binDropTracker = binDropTracker,
                                controller = controller
                            )
                        }
                    }
                }
                "List" -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(24.dp)
                                .background(ResolveColors.SubToolbarBg)
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Clip Name", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.weight(1.8f))
                            Text("Type", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.weight(1f))
                            Text("FPS", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(54.dp))
                            Text("Resolution", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(88.dp))
                            Text("Duration", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(80.dp))
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            itemsIndexed(displayedItems, key = { idx, it -> "${idx}_${it.id}" }) { _, item ->
                                val selected = item.id in state.selectedMediaPoolItemIds
                                val safeFps = item.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                                MediaPoolContextMenuWrapper(
                                    item = item,
                                    isPowerBinView = isViewingPowerBin,
                                    state = state,
                                    onOpenAutoSyncModal = onOpenAutoSyncModal,
                                    onRevealInMediaStorage = onRevealInMediaStorage,
                                    controller = controller
                                ) { openMenu ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(26.dp)
                                            .background(if (selected) ResolveColors.CoralRedDim else Color.Transparent)
                                            .mediaPoolDesktopDragSource(item, state, binDropTracker, controller)
                                            .desktopContextMenu { offset -> openMenu(offset) }
                                            .clickable { selectMediaPoolItem(item, state, controller) }
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        resolveClipColorOrNull(item.clipColor)?.let { swatch ->
                                            Box(Modifier.size(8.dp).clip(CircleShape).background(swatch))
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Row(
                                            modifier = Modifier.weight(1.8f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = item.name,
                                                fontSize = 11.sp,
                                                color = ResolveColors.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            ResolveProxyBadgePill(
                                                hasProxy = !item.proxyFilePath.isNullOrBlank(),
                                                proxyStatus = item.proxyStatus,
                                                proxiesDisabledGlobally = proxiesDisabledGlobally,
                                                hasOptimized = !item.optimizedMediaFilePath.isNullOrBlank()
                                            )
                                            item.flags.take(2).forEach { flagName ->
                                                val fc = ResolveColors.MarkerColorPalette[flagName] ?: resolveClipColorOrNull(flagName) ?: ResolveColors.CoralRed
                                                Box(Modifier.size(6.dp).clip(CircleShape).background(fc))
                                            }
                                        }
                                        Text(item.type.label, fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.weight(1f))
                                        Text("${safeFps.roundToInt()}", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary, modifier = Modifier.width(54.dp))
                                        Text("${item.width}x${item.height}", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary, modifier = Modifier.width(88.dp))
                                        Text(
                                            TimecodeUtils.framesToTimecode(item.durationFrames, safeFps),
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = ResolveColors.TextMuted,
                                            modifier = Modifier.width(80.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 240.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        itemsIndexed(displayedItems, key = { idx, it -> "${idx}_${it.id}" }) { _, item ->
                            val selected = item.id in state.selectedMediaPoolItemIds
                            val thumb = RealMediaDecoder.rememberMediaThumbnailBitmap(
                                item = item,
                                frameIndex = item.posterFrame ?: item.markInFrame ?: 0L,
                                width = 128,
                                height = 72,
                                mediaPool = project.mediaPool
                            )
                            MediaPoolContextMenuWrapper(
                                item = item,
                                isPowerBinView = isViewingPowerBin,
                                state = state,
                                onOpenAutoSyncModal = onOpenAutoSyncModal,
                                onRevealInMediaStorage = onRevealInMediaStorage,
                                controller = controller
                            ) { openMenu ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(68.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(ResolveColors.SubToolbarBg)
                                        .border(
                                            width = if (selected) 1.5.dp else 0.5.dp,
                                            color = if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                            shape = RoundedCornerShape(4.dp)
                                        )
                                        .mediaPoolDesktopDragSource(item, state, binDropTracker, controller)
                                        .desktopContextMenu { offset -> openMenu(offset) }
                                        .clickable { selectMediaPoolItem(item, state, controller) }
                                        .padding(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(modifier = Modifier.width(88.dp).fillMaxHeight().clip(RoundedCornerShape(3.dp))) {
                                        Image(
                                            bitmap = thumb,
                                            contentDescription = item.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(2.dp)
                                        ) {
                                            ResolveProxyBadgePill(
                                                hasProxy = !item.proxyFilePath.isNullOrBlank(),
                                                proxyStatus = item.proxyStatus,
                                                proxiesDisabledGlobally = proxiesDisabledGlobally,
                                                hasOptimized = !item.optimizedMediaFilePath.isNullOrBlank()
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(item.name, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${item.videoCodec} • ${item.width}x${item.height}", fontSize = 9.sp, color = ResolveColors.TextSecondary, maxLines = 1)
                                        Text("TC ${item.startTc} • ${item.durationFrames}f", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            ResolveCursorContextMenu(
                expanded = emptyPoolMenuOpen,
                cursorOffsetPx = emptyPoolMenuOffset,
                onDismissRequest = { emptyPoolMenuOpen = false },
                items = listOf(
                    ResolveContextMenuEntry(
                        label = "Import Media...",
                        shortcut = "Ctrl+I",
                        onClick = { controller.requestImportMediaFromSystem() }
                    ),
                    ResolveContextMenuEntry(
                        label = "New Bin",
                        shortcut = "Ctrl+Shift+N",
                        onClick = {
                            val newBinId = "bin_${UUID.randomUUID().toString().take(6)}"
                            val nextIdx = (project.bins.count { !it.isPowerBin && !it.isSmartBin }).coerceAtLeast(1)
                            val parentBin = state.selectedBinId.takeIf { it.isNotBlank() && !isViewingPowerBin } ?: "master"
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created Bin $nextIdx") { proj ->
                                proj.copy(bins = proj.bins + MediaBin(id = newBinId, name = "Bin $nextIdx", parentBinId = parentBin))
                            }
                            controller.updateUi { it.copy(selectedBinId = newBinId) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Create New Timeline...",
                        shortcut = "Ctrl+N",
                        isDividerAfter = true,
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    newTimelineUseSelectedClips = false,
                                    showNewTimelineDialog = true
                                )
                            }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Paste",
                        shortcut = "Ctrl+V",
                        enabled = state.clipboardMediaPoolItems.isNotEmpty(),
                        onClick = {
                            pasteClipboardMediaItemsToActiveBin(state, isViewingPowerBin, controller)
                        }
                    )
                )
            )
        }
    }
}

/**
 * Thumbnail card for a Media Pool item with hover-scrub preview, audio/video/proxy badges, flags, and color tag.
 * 日本語: ホバースクラブ・映像／音声／プロキシバッジ・フラグ・カラータグを表示するメディアプールサムネイルカード。
 */
@Composable
internal fun MediaPoolThumbnailTile(
    item: MediaPoolItem,
    displayedItems: List<MediaPoolItem>,
    indexInDisplayed: Int,
    isSelected: Boolean,
    isPowerBinView: Boolean,
    tileScale: Float,
    state: ResolveWorkspaceState,
    onOpenAutoSyncModal: () -> Unit,
    onRevealInMediaStorage: (MediaPoolItem) -> Unit = {},
    binDropTracker: MediaBinDropTracker,
    controller: ResolveController
) {
    val thumb = RealMediaDecoder.rememberMediaThumbnailBitmap(
        item = item,
        frameIndex = item.posterFrame ?: item.markInFrame ?: 0L,
        width = 160,
        height = 96,
        mediaPool = state.activeProject.mediaPool
    )
    val thumbH = (64f * tileScale).dp.coerceIn(48.dp, 118.dp)
    val proxiesDisabledGlobally = state.activeProject.settings.proxyHandlingModeEnum == ProxyHandlingMode.DISABLE_ALL_PROXIES
    val latestItem by rememberUpdatedState(item)
    val latestDisplayed by rememberUpdatedState(displayedItems)
    val latestIndex by rememberUpdatedState(indexInDisplayed)
    val latestState by rememberUpdatedState(state)
    val latestSelected by rememberUpdatedState(isSelected)

    MediaPoolContextMenuWrapper(
        item = item,
        isPowerBinView = isPowerBinView,
        state = state,
        onOpenAutoSyncModal = onOpenAutoSyncModal,
        onRevealInMediaStorage = onRevealInMediaStorage,
        controller = controller
    ) { openMenu ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .mediaPoolDesktopDragSource(item, state, binDropTracker, controller)
                .desktopContextMenu { offset -> openMenu(offset) }
                .pointerInput(Unit) {
                    var lastClickMs = 0L
                    awaitEachGesture {
                        val down = awaitFirstDown(pass = PointerEventPass.Main, requireUnconsumed = false)
                        val mods = currentEvent.keyboardModifiers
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
                                if (!moved && !ev.buttons.isSecondaryPressed) {
                                    val now = down.uptimeMillis
                                    val isDouble = now - lastClickMs in 1L..320L
                                    lastClickMs = if (isDouble) 0L else now
                                    val curItem = latestItem
                                    val curSt = latestState
                                    when {
                                        mods.isShiftPressed -> {
                                            val anchorId = curSt.sourceViewerMediaId ?: curSt.selectedMediaPoolItemIds.firstOrNull()
                                            val anchorIdx = latestDisplayed.indexOfFirst { it.id == anchorId }.takeIf { it >= 0 } ?: latestIndex
                                            val lo = min(anchorIdx, latestIndex)
                                            val hi = max(anchorIdx, latestIndex)
                                            val rangeIds = latestDisplayed.subList(lo, (hi + 1).coerceAtMost(latestDisplayed.size)).map { it.id }.toSet()
                                            controller.updateUi {
                                                it.copy(
                                                    selectedMediaPoolItemIds = it.selectedMediaPoolItemIds + rangeIds,
                                                    sourceViewerMediaId = curItem.id,
                                                    sourceViewerFrame = curItem.markInFrame ?: curItem.posterFrame ?: 0L
                                                )
                                            }
                                        }
                                        mods.isCtrlPressed || mods.isMetaPressed -> {
                                            val nextSet = if (curItem.id in curSt.selectedMediaPoolItemIds && curSt.selectedMediaPoolItemIds.size > 1) {
                                                curSt.selectedMediaPoolItemIds - curItem.id
                                            } else {
                                                curSt.selectedMediaPoolItemIds + curItem.id
                                            }
                                            controller.updateUi {
                                                it.copy(
                                                    selectedMediaPoolItemIds = nextSet,
                                                    sourceViewerMediaId = curItem.id,
                                                    sourceViewerFrame = curItem.markInFrame ?: curItem.posterFrame ?: 0L
                                                )
                                            }
                                        }
                                        isDouble || latestSelected -> {
                                            when (curItem.type) {
                                                MediaItemType.TIMELINE -> {
                                                    (curItem.linkedTimelineId ?: curItem.timelineRefId)?.let { tlId ->
                                                        controller.mutateProject { it.copy(activeTimelineId = tlId) }
                                                        controller.switchPage(ResolvePage.EDIT)
                                                    }
                                                }
                                                MediaItemType.PHOTO_ALBUM, MediaItemType.RAW_PHOTO, MediaItemType.STILL_IMAGE -> {
                                                    curItem.linkedPhotoAlbumId?.let { albId ->
                                                        controller.mutateProject { it.copy(activePhotoAlbumId = albId) }
                                                    }
                                                    controller.switchPage(ResolvePage.PHOTO)
                                                }
                                                else -> selectMediaPoolItem(curItem, curSt, controller)
                                            }
                                        }
                                        else -> selectMediaPoolItem(curItem, curSt, controller)
                                    }
                                }
                                break
                            }
                        }
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(thumbH)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.Black)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                        shape = RoundedCornerShape(3.dp)
                    )
            ) {
                Image(
                    bitmap = thumb,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!item.syncedAudioMediaId.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .background(Color(0xAA103A28), RoundedCornerShape(2.dp))
                                .padding(horizontal = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("SYNC", fontSize = 7.sp, fontWeight = FontWeight.Bold, color = ResolveColors.MeterSafeGreen)
                        }
                    }
                    item.flags.take(2).forEach { flagName ->
                        val fc = ResolveColors.MarkerColorPalette[flagName] ?: resolveClipColorOrNull(flagName) ?: ResolveColors.CoralRed
                        Box(Modifier.size(6.dp).clip(CircleShape).background(fc))
                    }
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(Color(0x99000000))
                            .clickable { openMenu(Offset(80f, 16f)) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Clip Menu", tint = Color.White, modifier = Modifier.size(10.dp))
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xAA000000), RoundedCornerShape(2.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        val badgeText = when (item.type) {
                            MediaItemType.RAW_PHOTO -> "RAW"
                            MediaItemType.STILL_IMAGE -> "STILL"
                            MediaItemType.PHOTO_ALBUM -> "ALBUM"
                            MediaItemType.TIMELINE -> "TL"
                            MediaItemType.AUDIO -> "WAV"
                            MediaItemType.SUBCLIP -> "SUB"
                            MediaItemType.MULTICAM_CLIP -> "MCAM"
                            MediaItemType.COMPOUND_CLIP -> "CMP"
                            else -> if (item.audioChannels > 0) "♪ V+A" else "VIDEO"
                        }
                        Text(badgeText, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                    ResolveProxyBadgePill(
                        hasProxy = !item.proxyFilePath.isNullOrBlank(),
                        proxyStatus = item.proxyStatus,
                        proxiesDisabledGlobally = proxiesDisabledGlobally,
                        hasOptimized = !item.optimizedMediaFilePath.isNullOrBlank()
                    )
                }

                resolveClipColorOrNull(item.clipColor)?.let { clipSwatch ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(clipSwatch)
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = item.name,
                fontSize = 10.sp,
                color = if (isSelected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Duplicates clipboard Media Pool items into the currently selected Master Bin.
 * 日本語: クリップボード内のメディアプール項目を現在選択中のビンへ複製ペーストします。
 */
internal fun pasteClipboardMediaItemsToActiveBin(
    state: ResolveWorkspaceState,
    isPowerBinView: Boolean,
    controller: ResolveController
) {
    val clipItems = state.clipboardMediaPoolItems
    if (clipItems.isEmpty()) return
    val targetBin = if (isPowerBinView) {
        state.selectedBinId.takeIf { id -> state.activeProject.bins.any { it.id == id && it.isPowerBin } } ?: "power_master"
    } else {
        SourceTapeHelper.writableTargetBinId(state.selectedBinId, state.activeProject.bins)
    }
    val duplicated = clipItems.map { src ->
        val freshId = "media_${UUID.randomUUID().toString().take(8)}"
        src.copy(
            id = freshId,
            binId = targetBin,
            name = if (state.activeProject.mediaPool.any { it.name == src.name && it.binId == targetBin }) "${src.name} Copy" else src.name
        )
    }
    if (isPowerBinView) {
        controller.updateUi { st ->
            st.copy(
                powerBinItems = st.powerBinItems + duplicated,
                selectedMediaPoolItemIds = duplicated.map { it.id }.toSet(),
                statusBannerMessage = "Pasted ${duplicated.size} clip(s) into Power Bin"
            )
        }
    } else {
        controller.mutateProject(
            domain = UndoStackDomain.TIMELINE_EDITORIAL,
            bannerMessage = "Pasted ${duplicated.size} clip(s) into Media Pool"
        ) { proj ->
            proj.copy(mediaPool = proj.mediaPool + duplicated)
        }
        controller.updateUi {
            it.copy(
                selectedMediaPoolItemIds = duplicated.map { d -> d.id }.toSet(),
                sourceViewerMediaId = duplicated.first().id
            )
        }
    }
}

/**
 * Selects a Media Pool item (supporting Shift/Ctrl multi-select) and loads it into the Source Viewer.
 * 日本語: メディアプール項目を選択（複数選択対応）し、ソースビューアへ読み込みます。
 */
internal fun selectMediaPoolItem(
    item: MediaPoolItem,
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    controller.updateUi {
        it.copy(
            selectedMediaPoolItemIds = setOf(item.id),
            sourceViewerMediaId = item.id,
            sourceViewerFrame = item.markInFrame ?: item.posterFrame ?: 0L
        )
    }
}

/**
 * Right-click / long-press context menu host for Media Pool items (Create Timeline, Scene Cut, Sync Audio, Proxy, Attributes).
 * 日本語: メディアプール項目の右クリックメニュー（新規タイムライン作成・シーンカット検出・音声同期・プロキシ・属性設定等）。
 */
@Composable
internal fun MediaPoolContextMenuWrapper(
    item: MediaPoolItem,
    isPowerBinView: Boolean,
    state: ResolveWorkspaceState,
    onOpenAutoSyncModal: () -> Unit,
    onRevealInMediaStorage: (MediaPoolItem) -> Unit = {},
    controller: ResolveController,
    content: @Composable (openMenu: (Offset) -> Unit) -> Unit
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }
    var menuCursorOffset by remember { mutableStateOf(Offset.Zero) }

    val targetIds = remember(state.selectedMediaPoolItemIds, item.id) {
        if (item.id in state.selectedMediaPoolItemIds && state.selectedMediaPoolItemIds.isNotEmpty()) {
            state.selectedMediaPoolItemIds
        } else {
            setOf(item.id)
        }
    }
    val nestedContainerTarget = remember(item, targetIds, state.activeProject.mediaPool) {
        if (item.type == MediaItemType.COMPOUND_CLIP || item.type == MediaItemType.MULTICAM_CLIP) {
            item
        } else {
            state.activeProject.mediaPool.firstOrNull {
                it.id in targetIds && (it.type == MediaItemType.COMPOUND_CLIP || it.type == MediaItemType.MULTICAM_CLIP)
            }
        }
    }
    val isNonTimelineClip = item.type != MediaItemType.TIMELINE && item.type != MediaItemType.PHOTO_ALBUM

    val candidateBins = remember(state.activeProject.bins, item.binId, isPowerBinView) {
        if (isPowerBinView) emptyList()
        else buildList {
            if (state.activeProject.bins.none { it.id == "master" }) {
                add(MediaBin(id = "master", name = "Master"))
            }
            addAll(state.activeProject.bins.filter { !it.isPowerBin && !it.isSmartBin })
        }.filter { it.id != item.binId }
    }

    val clipColorEntries = remember(item.clipColor, targetIds) {
        ResolveStandardClipColors.map { (cName, cColor) ->
            ResolveContextMenuEntry(
                label = cName,
                swatchColor = cColor,
                isChecked = item.clipColor.equals(cName, ignoreCase = true),
                onClick = {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Clip Color to $cName (${targetIds.size} clip(s))") { proj ->
                        proj.copy(mediaPool = proj.mediaPool.map { if (it.id in targetIds) it.copy(clipColor = cName) else it })
                    }
                }
            )
        } + ResolveContextMenuEntry(
            label = "Clear Clip Color",
            enabled = item.clipColor.isNotBlank(),
            onClick = {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Clip Color") { proj ->
                    proj.copy(mediaPool = proj.mediaPool.map { if (it.id in targetIds) it.copy(clipColor = "") else it })
                }
            }
        )
    }

    val flagEntries = remember(item.flags, targetIds) {
        ResolveStandardFlagColors.map { (fName, fColor) ->
            val hasFlag = item.flags.any { it.equals(fName, ignoreCase = true) }
            ResolveContextMenuEntry(
                label = fName,
                swatchColor = fColor,
                isChecked = hasFlag,
                onClick = {
                    controller.mutateProject(
                        UndoStackDomain.TIMELINE_EDITORIAL,
                        if (hasFlag) "Removed $fName Flag" else "Added $fName Flag"
                    ) { proj ->
                        proj.copy(
                            mediaPool = proj.mediaPool.map { mp ->
                                if (mp.id !in targetIds) mp
                                else {
                                    val nextFlags = if (hasFlag) {
                                        mp.flags.filterNot { it.equals(fName, ignoreCase = true) }
                                    } else if (mp.flags.none { it.equals(fName, ignoreCase = true) }) {
                                        mp.flags + fName
                                    } else mp.flags
                                    mp.copy(flags = nextFlags)
                                }
                            }
                        )
                    }
                }
            )
        } + ResolveContextMenuEntry(
            label = "Clear All Flags",
            enabled = item.flags.isNotEmpty(),
            onClick = {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared All Flags") { proj ->
                    proj.copy(mediaPool = proj.mediaPool.map { if (it.id in targetIds) it.copy(flags = emptyList()) else it })
                }
            }
        )
    }

    Box {
        content { offsetPx ->
            if (item.id !in state.selectedMediaPoolItemIds) {
                selectMediaPoolItem(item, state, controller)
            }
            menuCursorOffset = offsetPx
            menuExpanded = true
        }

        ResolveCursorContextMenu(
            expanded = menuExpanded,
            cursorOffsetPx = menuCursorOffset,
            onDismissRequest = { menuExpanded = false },
            items = buildList {
                add(
                    ResolveContextMenuEntry(
                        label = "Create New Timeline Using Selected Clips...",
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    selectedMediaPoolItemIds = targetIds,
                                    newTimelineUseSelectedClips = true,
                                    showNewTimelineDialog = true
                                )
                            }
                        }
                    )
                )
                if (!isPowerBinView && isNonTimelineClip) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Create New Multicam Clip…",
                            onClick = {
                                controller.updateUi {
                                    it.copy(
                                        selectedMediaPoolItemIds = targetIds,
                                        showNewMulticamDialog = true
                                    )
                                }
                            }
                        )
                    )
                }
                if (nestedContainerTarget != null) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Open in Timeline",
                            onClick = {
                                controller.updateUi { it.copy(selectedMediaPoolItemIds = targetIds) }
                                controller.switchPage(ResolvePage.EDIT)
                                ResolveEditorialActions.openNestedContainerInTimeline(
                                    state.copy(
                                        currentPage = ResolvePage.EDIT,
                                        selectedMediaPoolItemIds = targetIds
                                    ),
                                    controller,
                                    nestedContainerTarget.id
                                )
                            }
                        )
                    )
                }
                if (isNonTimelineClip) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Append to Active Timeline",
                            shortcut = "Shift+F12",
                            onClick = { appendMediaItemToActiveTimeline(item, state, controller) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Create Subclip (Mark In to Out)",
                            shortcut = "Alt+B",
                            isDividerAfter = true,
                            onClick = { createSubclipFromInOut(item, state, controller) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Generate Proxy Media",
                            onClick = { controller.generateProxyMediaForClips(targetIds) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Link Proxy Media...",
                            onClick = { controller.requestLinkProxyMedia(item.id) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Unlink Proxy Media",
                            enabled = (state.activeProject.mediaPool + state.powerBinItems).any {
                                it.id in targetIds && !it.proxyFilePath.isNullOrBlank()
                            },
                            onClick = { controller.unlinkProxyMedia(targetIds) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Generate Optimized Media",
                            isDividerAfter = true,
                            onClick = { controller.generateOptimizedMediaAsync(targetIds) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Replace Selected Clip...",
                            onClick = { controller.requestReplaceMediaClip(item.id) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Reveal in Media Storage",
                            isDividerAfter = true,
                            onClick = { onRevealInMediaStorage(item) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Set Poster Frame",
                            shortcut = "Ctrl+P",
                            onClick = {
                                val targetPoster = state.sourceViewerFrame
                                    .takeIf { state.sourceViewerMediaId == item.id }
                                    ?: (item.markInFrame ?: 0L)
                                val clamped = targetPoster.coerceIn(0L, max(0L, item.durationFrames - 1L))
                                if (isPowerBinView && state.powerBinItems.any { it.id == item.id }) {
                                    controller.updateUi { st ->
                                        st.copy(
                                            powerBinItems = st.powerBinItems.map { if (it.id == item.id) it.copy(posterFrame = clamped) else it },
                                            statusBannerMessage = "Set Poster Frame on '${item.name}' at ${clamped}f"
                                        )
                                    }
                                } else {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Poster Frame on '${item.name}' at ${clamped}f") { proj ->
                                        proj.copy(mediaPool = proj.mediaPool.map { if (it.id == item.id) it.copy(posterFrame = clamped) else it })
                                    }
                                }
                            }
                        )
                    )
                    if (item.posterFrame != null) {
                        add(
                            ResolveContextMenuEntry(
                                label = "Clear Poster Frame",
                                onClick = {
                                    if (isPowerBinView && state.powerBinItems.any { it.id == item.id }) {
                                        controller.updateUi { st ->
                                            st.copy(
                                                powerBinItems = st.powerBinItems.map { if (it.id == item.id) it.copy(posterFrame = null) else it },
                                                statusBannerMessage = "Cleared Poster Frame on '${item.name}'"
                                            )
                                        }
                                    } else {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Poster Frame on '${item.name}'") { proj ->
                                            proj.copy(mediaPool = proj.mediaPool.map { if (it.id == item.id) it.copy(posterFrame = null) else it })
                                        }
                                    }
                                }
                            )
                        )
                    }
                }

                if (item.type == MediaItemType.VIDEO || item.type == MediaItemType.VIDEO_ONLY || item.type == MediaItemType.SUBCLIP) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Scene Cut Detection...",
                            onClick = {
                                controller.updateUi {
                                    it.copy(
                                        showSceneCutDetectorModal = true,
                                        sceneCutTargetMediaId = item.id
                                    )
                                }
                            }
                        )
                    )
                }

                add(
                    ResolveContextMenuEntry(
                        label = "Auto Sync Audio…",
                        onClick = {
                            controller.updateUi { it.copy(selectedMediaPoolItemIds = targetIds) }
                            onOpenAutoSyncModal()
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Auto Sync Audio (By Waveform)",
                        onClick = {
                            controller.updateUi { it.copy(selectedMediaPoolItemIds = targetIds) }
                            ResolveEditorialActions.autoSyncSelectedMediaAudio(
                                state = state.copy(selectedMediaPoolItemIds = targetIds),
                                controller = controller,
                                byWaveform = true,
                                appendTracks = false,
                                context = context
                            )
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Auto Sync Audio (By Timecode)",
                        onClick = {
                            controller.updateUi { it.copy(selectedMediaPoolItemIds = targetIds) }
                            ResolveEditorialActions.autoSyncSelectedMediaAudio(
                                state = state.copy(selectedMediaPoolItemIds = targetIds),
                                controller = controller,
                                byWaveform = false,
                                appendTracks = false,
                                context = context
                            )
                        }
                    )
                )

                if (isNonTimelineClip) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Clip Attributes...",
                            isDividerAfter = true,
                            onClick = {
                                controller.updateUi {
                                    it.copy(
                                        showClipAttributesDialog = true,
                                        clipAttributesTargetIds = targetIds
                                    )
                                }
                            }
                        )
                    )
                }

                add(
                    ResolveContextMenuEntry(
                        label = "Clip Color",
                        swatchColor = resolveClipColorOrNull(item.clipColor),
                        children = clipColorEntries
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Flags",
                        isDividerAfter = true,
                        children = flagEntries
                    )
                )

                if (candidateBins.isNotEmpty()) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Move to Bin",
                            children = candidateBins.map { targetBin ->
                                ResolveContextMenuEntry(
                                    label = targetBin.name,
                                    swatchColor = resolveClipColorOrNull(targetBin.binColor),
                                    onClick = {
                                        controller.mutateProject(
                                            UndoStackDomain.TIMELINE_EDITORIAL,
                                            "Moved ${targetIds.size} clip(s) to '${targetBin.name}'"
                                        ) { proj ->
                                            proj.copy(
                                                mediaPool = proj.mediaPool.map { mp ->
                                                    if (mp.id in targetIds) mp.copy(binId = targetBin.id) else mp
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        )
                    )
                }

                if (isPowerBinView) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Copy Power Bin Clip to Project Master",
                            onClick = {
                                val copyId = "media_${UUID.randomUUID().toString().take(8)}"
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Imported '${item.name}' from Power Bin") { proj ->
                                    proj.copy(mediaPool = proj.mediaPool + item.copy(id = copyId, binId = "master"))
                                }
                            }
                        )
                    )
                } else {
                    add(
                        ResolveContextMenuEntry(
                            label = "Copy to Cross-Project Power Bin",
                            onClick = {
                                controller.updateUi { st ->
                                    val exists = st.powerBinItems.any { it.id == item.id || it.name == item.name }
                                    if (exists) st.copy(statusBannerMessage = "'${item.name}' is already in Power Bins")
                                    else st.copy(
                                        showPowerBins = true,
                                        powerBinItems = st.powerBinItems + item.copy(binId = "power_master"),
                                        statusBannerMessage = "Copied '${item.name}' to Cross-Project Power Bins"
                                    )
                                }
                            }
                        )
                    )
                }

                add(
                    ResolveContextMenuEntry(
                        label = "Queue in Clone Tool",
                        isDividerAfter = true,
                        onClick = {
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Queued '${item.name}' in Clone Tool") { proj ->
                                val job = CloneJob(
                                    id = "clone_${UUID.randomUUID().toString().take(8)}",
                                    sourcePath = item.filePathOrUri,
                                    destinationPath = "${proj.settings.projectMediaLocation.trimEnd('/', '\\')}/Backups"
                                )
                                proj.copy(cloneJobs = proj.cloneJobs + job)
                            }
                            controller.updateUi { it.copy(mediaShowCloneTool = true) }
                        }
                    )
                )

                add(
                    ResolveContextMenuEntry(
                        label = "Cut",
                        shortcut = "Ctrl+X",
                        onClick = {
                            val selectedClips = if (isPowerBinView) {
                                state.powerBinItems.filter { it.id in targetIds }
                            } else {
                                state.activeProject.mediaPool.filter { it.id in targetIds }
                            }.ifEmpty { listOf(item) }
                            var removedTimelineClipIds = emptySet<String>()
                            if (!isPowerBinView) {
                                controller.mutateProject(
                                    UndoStackDomain.TIMELINE_EDITORIAL,
                                    "Cut ${selectedClips.size} clip(s) from Media Pool"
                                ) { proj ->
                                    val (updatedProj, purgedIds) = removeMediaPoolItemsCascadingTimelines(proj, targetIds)
                                    removedTimelineClipIds = purgedIds
                                    updatedProj
                                }
                            }
                            controller.updateUi {
                                it.copy(
                                    clipboardMediaPoolItems = selectedClips,
                                    selectedMediaPoolItemIds = it.selectedMediaPoolItemIds - targetIds,
                                    sourceViewerMediaId = if (!isPowerBinView) {
                                        it.sourceViewerMediaId?.takeUnless { sid -> sid in targetIds }
                                    } else it.sourceViewerMediaId,
                                    selectedTimelineClipIds = it.selectedTimelineClipIds - removedTimelineClipIds,
                                    selectedEditPoint = it.selectedEditPoint?.takeUnless { ep ->
                                        ep.outgoingClipId in removedTimelineClipIds || ep.incomingClipId in removedTimelineClipIds
                                    },
                                    powerBinItems = if (isPowerBinView) it.powerBinItems.filterNot { p -> p.id in targetIds } else it.powerBinItems,
                                    statusBannerMessage = "Cut ${selectedClips.size} clip(s) from Media Pool"
                                )
                            }
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Copy",
                        shortcut = "Ctrl+C",
                        onClick = {
                            val selectedClips = if (isPowerBinView) {
                                state.powerBinItems.filter { it.id in targetIds }
                            } else {
                                state.activeProject.mediaPool.filter { it.id in targetIds }
                            }.ifEmpty { listOf(item) }
                            controller.updateUi {
                                it.copy(
                                    clipboardMediaPoolItems = selectedClips,
                                    statusBannerMessage = "Copied ${selectedClips.size} clip(s) to clipboard"
                                )
                            }
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Paste",
                        shortcut = "Ctrl+V",
                        enabled = state.clipboardMediaPoolItems.isNotEmpty(),
                        isDividerAfter = true,
                        onClick = { pasteClipboardMediaItemsToActiveBin(state, isPowerBinView, controller) }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Remove Selected Clips",
                        shortcut = "Backspace",
                        onClick = {
                            if (isPowerBinView) {
                                controller.updateUi {
                                    it.copy(
                                        powerBinItems = it.powerBinItems.filterNot { p -> p.id in targetIds },
                                        selectedMediaPoolItemIds = it.selectedMediaPoolItemIds - targetIds,
                                        statusBannerMessage = "Removed ${targetIds.size} clip(s) from Power Bin"
                                    )
                                }
                            } else {
                                var removedTimelineClipIds = emptySet<String>()
                                controller.mutateProject(
                                    UndoStackDomain.TIMELINE_EDITORIAL,
                                    "Removed ${targetIds.size} clip(s) from Media Pool"
                                ) { proj ->
                                    val (updatedProj, purgedIds) = removeMediaPoolItemsCascadingTimelines(proj, targetIds)
                                    removedTimelineClipIds = purgedIds
                                    updatedProj
                                }
                                controller.updateUi {
                                    it.copy(
                                        selectedMediaPoolItemIds = it.selectedMediaPoolItemIds - targetIds,
                                        sourceViewerMediaId = it.sourceViewerMediaId?.takeUnless { sid -> sid in targetIds },
                                        selectedTimelineClipIds = it.selectedTimelineClipIds - removedTimelineClipIds,
                                        selectedEditPoint = it.selectedEditPoint?.takeUnless { ep ->
                                            ep.outgoingClipId in removedTimelineClipIds || ep.incomingClipId in removedTimelineClipIds
                                        }
                                    )
                                }
                            }
                        }
                    )
                )
            }
        )
    }
}

/**
 * Deletes Media Pool items and cleanly removes any dependent timeline clips across project timelines.
 * 日本語: メディアプール項目を削除し、全タイムライン上の参照クリップも整合性を保って連動削除します。
 */
internal fun removeMediaPoolItemsCascadingTimelines(
    proj: ResolveProject,
    targetIds: Set<String>
): Pair<ResolveProject, Set<String>> {
    if (targetIds.isEmpty()) return proj to emptySet()
    val deletedItems = proj.mediaPool.filter { it.id in targetIds }
    val deletedTimelineIds = deletedItems.mapNotNull { item ->
        item.linkedTimelineId?.takeIf { item.type == MediaItemType.TIMELINE && it.isNotBlank() }
    }.toSet()

    val removedClipIds = LinkedHashSet<String>()
    for (tl in proj.timelines) {
        if (tl.id in deletedTimelineIds) {
            tl.clips.forEach { removedClipIds.add(it.id) }
        }
    }

    val updatedTimelinesRaw = proj.timelines
        .filterNot { it.id in deletedTimelineIds }
        .map { tl ->
            val deadIds = tl.clips
                .filter { it.mediaPoolItemId in targetIds }
                .flatMap { listOfNotNull(it.id, it.linkedClipId) }
                .toSet()
            if (deadIds.isEmpty()) {
                tl
            } else {
                removedClipIds.addAll(deadIds)
                tl.copy(clips = tl.clips.filterNot { it.id in deadIds })
            }
        }

    val finalTimelines = if (updatedTimelinesRaw.isEmpty() && proj.timelines.isNotEmpty()) {
        listOf(TimelineModel(id = "tl_${UUID.randomUUID().toString().take(8)}", name = "Timeline 1"))
    } else {
        updatedTimelinesRaw
    }
    val nextActiveTimelineId = proj.activeTimelineId?.takeIf { activeId ->
        finalTimelines.any { it.id == activeId }
    } ?: finalTimelines.firstOrNull()?.id

    val updatedProj = proj.copy(
        mediaPool = proj.mediaPool.filterNot { it.id in targetIds },
        timelines = finalTimelines,
        activeTimelineId = nextActiveTimelineId
    )
    return updatedProj to removedClipIds
}

/**
 * Appends a Media Pool item to the end of the active timeline (creating a timeline automatically if none exists).
 * 日本語: メディアプール項目をアクティブタイムライン末尾へ追加します（未作成時は自動生成）。
 */
internal fun appendMediaItemToActiveTimeline(
    item: MediaPoolItem,
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val ensuredTl = controller.ensureActiveTimelineForEdit(item)
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Appended '${item.name}' to '${ensuredTl.name}'"
    ) { proj ->
        val safeFps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        proj.copy(
            timelines = proj.timelines.map { tl ->
                if (tl.id != ensuredTl.id) tl else {
                    TimelineEditEngine.executeEdit(
                        timeline = tl,
                        mediaItem = item,
                        sourcePlayheadFrame = if (state.sourceViewerMediaId == item.id) state.sourceViewerFrame else (item.markInFrame ?: 0L),
                        action = EditActionType.APPEND_AT_END_SHIFT_F12,
                        targetVideoTrack = state.patchedVideoTrackIndex,
                        targetAudioTrack = state.patchedAudioTrackIndex,
                        projectFps = safeFps,
                        mediaPool = proj.mediaPool
                    )
                }
            }
        )
    }
}
