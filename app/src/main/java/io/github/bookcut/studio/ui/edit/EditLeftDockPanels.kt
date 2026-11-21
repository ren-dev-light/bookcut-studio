/**
 * BookCut Studio — Edit Page Upper-Left Media Pool Browser & Clip Tiles (`EditLeftDockPanels.kt`).
 *
 * Implements [EditMediaPoolPanel], [matchesEditSmartBin], and [MediaPoolItemRowOrCard] for the Edit Page:
 * - Hierarchical `Master` bins, rule-driven `Smart Bins`, and cross-project `Power Bins` (`__power_bins__`).
 * - Instant search filtering, Grid Thumbnail view (with live pointer hover-scrub preview & In/Out range bar)
 *   and compact List view.
 * - Full desktop right-click context menu (Insert/Overwrite/Append/Place on Top, Open in Timeline, New
 *   Multicam/Compound Clip, Scene Cut Detection, Auto-Sync Audio, Proxy/Relink, Clip Attributes, Flags &
 *   Clip Color) plus zero-delay immediate left-drag ([editImmediateDesktopDragSource]).
 *
 * 【日本語概要】
 * BookCut Studio — エディットページ左上・メディアプールブラウザ＆クリップカード (`EditLeftDockPanels.kt`)。
 * - `Master` ビン、条件ルールに基づく `Smart Bins`、プロジェクト横断 `Power Bins` の階層サイドバーナビゲーション。
 * - インクリメンタル検索、ホバースクラブプレビュー＆イン／アウトバー付きサムネイルグリッド表示／リスト表示切替。
 * - タイムライン挿入／上書き／末尾追加、マルチカム／複合クリップ作成、シーンカット検出、プロキシ／再リンク、フラグ・クリップカラー設定を備えた右クリックメニューと即時ドラッグ配置を提供します。
 */

package io.github.bookcut.studio.ui.edit

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val POWER_BIN_ID = "power_master"

/**
 * Edit Page Upper-Left Media Pool (`Master` / `Smart Bins` / `Power Bins` + Search + Thumbnail/List browser +
 * Context Menu + Immediate Desktop Mouse Drag-and-Drop).
 *
 * 【日本語】エディットページ左上のメディアプールパネル（マスター／スマートビン／パワービン階層、検索、サムネイル／リスト表示、コンテキストメニュー、即時マウスドラッグ＆ドロップ対応）。
 */
@Composable
fun EditMediaPoolPanel(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    modifier: Modifier = Modifier,
    onDragMoveInRoot: ((Offset) -> Unit)? = null,
    onCommitDropPayload: ((ResolveDragPayload, Offset) -> Unit)? = null
) {
    val project = state.activeProject
    var searchQuery by remember { mutableStateOf("") }
    var isListView by remember { mutableStateOf(false) }
    var showBinsSidebar by remember { mutableStateOf(true) }

    val activeSmartBin = remember(project.smartBins, state.selectedBinId) {
        SourceTapeHelper.resolveSmartBin(state.selectedBinId, project.smartBins)
    }

    val filteredItems = remember(
        project.mediaPool,
        project.bins,
        state.powerBinItems,
        state.selectedBinId,
        activeSmartBin,
        searchQuery
    ) {
        val selectedBinObj = project.bins.firstOrNull { it.id == state.selectedBinId }
        val isPowerSelected = SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) || selectedBinObj?.isPowerBin == true
        val baseItems: List<MediaPoolItem> = when {
            isPowerSelected -> {
                val fromPool = if (selectedBinObj != null) {
                    project.mediaPool.filter { it.binId == selectedBinObj.id }
                } else {
                    project.mediaPool.filter { SourceTapeHelper.isVirtualPowerBinId(it.binId) }
                }
                (state.powerBinItems + fromPool).distinctBy { it.id }
            }
            activeSmartBin != null -> {
                project.mediaPool.filter { matchesEditSmartBin(it, activeSmartBin) }
            }
            state.selectedBinId == "master" -> project.mediaPool
            else -> project.mediaPool.filter { it.binId == state.selectedBinId }
        }
        baseItems.filter { item ->
            if (item.type == MediaItemType.PHOTO_ALBUM) return@filter false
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
        }.distinctBy { it.id }
    }

    val headerSubtitle = when {
        SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) -> "Power Bins"
        activeSmartBin != null -> activeSmartBin.name
        else -> project.bins.firstOrNull { it.id == state.selectedBinId }?.name ?: "Master"
    }

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(0.5.dp, ResolveColors.DockGutter)
    ) {
        ResolvePanelHeader(
            title = "Media Pool",
            subtitle = headerSubtitle,
            trailing = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { showBinsSidebar = !showBinsSidebar },
                        modifier = Modifier.size(20.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = "Toggle Bins",
                            tint = if (showBinsSidebar) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    IconButton(
                        onClick = { isListView = !isListView },
                        modifier = Modifier.size(20.dp)
                    ) {
                        Icon(
                            imageVector = if (isListView) Icons.Default.GridView else Icons.Default.ViewList,
                            contentDescription = "Toggle View Mode",
                            tint = ResolveColors.TextSecondary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    ResolvePillButton(
                        text = "+ Import",
                        height = 20.dp,
                        onClick = { controller.requestImportMediaFromSystem() }
                    )
                    ResolvePillButton(
                        text = "+ Timeline",
                        height = 20.dp,
                        onClick = {
                            controller.updateUi { it.copy(showNewTimelineDialog = true) }
                        }
                    )
                }
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Search, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
            ResolveTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search Media Pool...",
                modifier = Modifier.weight(1f)
            )
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        var renamingBinId by remember { mutableStateOf<String?>(null) }
        var renameBinDraft by remember { mutableStateOf("") }
        var emptyBinsMenuOpen by remember { mutableStateOf(false) }
        var emptyBinsMenuOffset by remember { mutableStateOf(Offset.Zero) }
        var emptyPoolMenuOpen by remember { mutableStateOf(false) }
        var emptyPoolMenuOffset by remember { mutableStateOf(Offset.Zero) }

        val targetPasteBinId = remember(state.selectedBinId, project.bins) {
            SourceTapeHelper.writableTargetBinId(state.selectedBinId, project.bins)
        }

        fun createNewBinInDock(parentId: String? = null) {
            val nextIdx = project.bins.count { !it.isPowerBin } + 1
            val newBin = MediaBin(
                id = "bin_${UUID.randomUUID().toString().take(8)}",
                name = "Bin $nextIdx",
                parentBinId = parentId
            )
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created '${newBin.name}'") { proj ->
                proj.copy(bins = proj.bins + newBin)
            }
            controller.updateUi { it.copy(selectedBinId = newBin.id) }
        }

        fun pasteClipboardToMediaPool(destBinId: String) {
            val clips = state.clipboardMediaPoolItems
            if (clips.isEmpty()) return
            val cloned = clips.map { src ->
                src.copy(
                    id = "media_${UUID.randomUUID().toString().take(8)}",
                    binId = destBinId
                )
            }
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Pasted ${cloned.size} clip(s) into Media Pool") { proj ->
                proj.copy(mediaPool = proj.mediaPool + cloned)
            }
            controller.updateUi { it.copy(selectedMediaPoolItemIds = cloned.map { c -> c.id }.toSet()) }
        }

        if (renamingBinId != null) {
            val targetId = renamingBinId!!
            AlertDialog(
                onDismissRequest = { renamingBinId = null },
                containerColor = ResolveColors.ElevatedCardBg,
                title = { Text("Rename Bin", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary) },
                text = {
                    ResolveTextField(
                        value = renameBinDraft,
                        onValueChange = { renameBinDraft = it },
                        placeholder = "Bin Name",
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    ResolvePillButton(
                        text = "Rename",
                        isPrimaryAccent = true,
                        onClick = {
                            val trimmed = renameBinDraft.trim()
                            if (trimmed.isNotEmpty()) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Renamed bin to '$trimmed'") { proj ->
                                    val matchedSb = SourceTapeHelper.resolveSmartBin(targetId, proj.smartBins)
                                    if (matchedSb != null) {
                                        proj.copy(smartBins = proj.smartBins.map { if (it.id == matchedSb.id) it.copy(name = trimmed) else it })
                                    } else {
                                        proj.copy(bins = proj.bins.map { if (it.id == targetId) it.copy(name = trimmed) else it })
                                    }
                                }
                            }
                            renamingBinId = null
                        }
                    )
                },
                dismissButton = {
                    ResolvePillButton(text = "Cancel", onClick = { renamingBinId = null })
                }
            )
        }

        Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (showBinsSidebar) {
                Box(
                    modifier = Modifier
                        .width(110.dp)
                        .fillMaxHeight()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Main)
                                    if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                        val ch = ev.changes.firstOrNull()
                                        if (ch != null && !ch.isConsumed) {
                                            ch.consume()
                                            emptyBinsMenuOffset = ch.position
                                            emptyBinsMenuOpen = true
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(ResolveColors.SubToolbarBg)
                            .verticalScroll(rememberScrollState())
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("BINS", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextMuted)
                        val displayBins = remember(project.bins) {
                            val nonPower = project.bins.filter { !it.isPowerBin }
                            if (nonPower.any { it.id == "master" }) nonPower
                            else listOf(MediaBin(id = "master", name = "Master")) + nonPower
                        }
                        displayBins.forEach { bin ->
                            val selected = state.selectedBinId == bin.id
                            var binMenuOpen by remember { mutableStateOf(false) }
                            var binMenuOffset by remember { mutableStateOf(Offset.Zero) }
                            val binTint = resolveClipColorOrNull(bin.binColor)
                                ?: if (selected) ResolveColors.CoralRed else ResolveColors.TextMuted

                            Box(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (selected) ResolveColors.ElevatedCardBg else Color.Transparent)
                                        .desktopContextMenu { offset ->
                                            controller.updateUi { it.copy(selectedBinId = bin.id) }
                                            binMenuOffset = offset
                                            binMenuOpen = true
                                        }
                                        .clickable { controller.updateUi { it.copy(selectedBinId = bin.id) } }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Folder,
                                        contentDescription = null,
                                        tint = binTint,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = bin.name,
                                        fontSize = 10.sp,
                                        color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                ResolveCursorContextMenu(
                                    expanded = binMenuOpen,
                                    cursorOffsetPx = binMenuOffset,
                                    onDismissRequest = { binMenuOpen = false },
                                    items = listOf(
                                        ResolveContextMenuEntry(
                                            label = "New Bin",
                                            shortcut = "Ctrl+Shift+N",
                                            onClick = { createNewBinInDock(parentId = bin.id.takeIf { it != "master" }) }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = "Rename Bin",
                                            enabled = bin.id != "master",
                                            onClick = {
                                                renameBinDraft = bin.name
                                                renamingBinId = bin.id
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = "Bin Color",
                                            children = ResolveStandardClipColors.map { (cName, cSwatch) ->
                                                ResolveContextMenuEntry(
                                                    label = cName,
                                                    swatchColor = cSwatch,
                                                    isChecked = bin.binColor.equals(cName, ignoreCase = true),
                                                    onClick = {
                                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Bin Color to $cName") { proj ->
                                                            val hasEntry = proj.bins.any { it.id == bin.id }
                                                            val nextBins = if (hasEntry) {
                                                                proj.bins.map { if (it.id == bin.id) it.copy(binColor = cName) else it }
                                                            } else {
                                                                proj.bins + bin.copy(binColor = cName)
                                                            }
                                                            proj.copy(bins = nextBins)
                                                        }
                                                    }
                                                )
                                            } + ResolveContextMenuEntry(
                                                label = "Clear Bin Color",
                                                enabled = bin.binColor.isNotBlank(),
                                                onClick = {
                                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Bin Color") { proj ->
                                                        proj.copy(bins = proj.bins.map { if (it.id == bin.id) it.copy(binColor = "") else it })
                                                    }
                                                }
                                            )
                                        ),
                                        ResolveContextMenuEntry(
                                            label = "Export Bin (.drb)...",
                                            isDividerAfter = true,
                                            onClick = {
                                                controller.updateUi { it.copy(selectedBinId = bin.id) }
                                                controller.exportActiveBinDrb()
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = "Delete Bin",
                                            enabled = bin.id != "master",
                                            onClick = {
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Bin '${bin.name}'") { proj ->
                                                    proj.copy(
                                                        bins = proj.bins.filterNot { it.id == bin.id },
                                                        mediaPool = proj.mediaPool.map { mp ->
                                                            if (mp.binId == bin.id) mp.copy(binId = "master") else mp
                                                        }
                                                    )
                                                }
                                                if (state.selectedBinId == bin.id) {
                                                    controller.updateUi { it.copy(selectedBinId = "master") }
                                                }
                                            }
                                        )
                                    )
                                )
                            }
                        }

                        if (project.smartBins.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("SMART BINS", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextMuted)
                            project.smartBins.forEach { sb ->
                                val sbKey = sb.id
                                val selected = activeSmartBin?.id == sb.id
                                var sbMenuOpen by remember { mutableStateOf(false) }
                                var sbMenuOffset by remember { mutableStateOf(Offset.Zero) }
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(if (selected) ResolveColors.ElevatedCardBg else Color.Transparent)
                                            .desktopContextMenu { offset ->
                                                controller.updateUi { it.copy(selectedBinId = sbKey) }
                                                sbMenuOffset = offset
                                                sbMenuOpen = true
                                            }
                                            .clickable { controller.updateUi { it.copy(selectedBinId = sbKey) } }
                                            .padding(horizontal = 6.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = if (selected) ResolveColors.CoralRed else Color(0xFFA855F7),
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Text(
                                            text = sb.name,
                                            fontSize = 9.5.sp,
                                            color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    ResolveCursorContextMenu(
                                        expanded = sbMenuOpen,
                                        cursorOffsetPx = sbMenuOffset,
                                        onDismissRequest = { sbMenuOpen = false },
                                        items = listOf(
                                            ResolveContextMenuEntry("New Bin", onClick = { createNewBinInDock() }),
                                            ResolveContextMenuEntry(
                                                label = "Rename Bin",
                                                isDividerAfter = true,
                                                onClick = {
                                                    renameBinDraft = sb.name
                                                    renamingBinId = sbKey
                                                }
                                            ),
                                            ResolveContextMenuEntry(
                                                label = "Delete Bin",
                                                onClick = {
                                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Smart Bin '${sb.name}'") { proj ->
                                                        proj.copy(smartBins = proj.smartBins.filterNot { it.id == sb.id })
                                                    }
                                                    if (SourceTapeHelper.resolveSmartBin(state.selectedBinId, listOf(sb)) != null) {
                                                        controller.updateUi { it.copy(selectedBinId = "master") }
                                                    }
                                                }
                                            )
                                        )
                                    )
                                }
                            }
                        }

                        if (state.showPowerBins) {
                            Spacer(Modifier.height(4.dp))
                            Text("POWER BINS", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextMuted)
                            val selectedPower = SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId)
                            var pbMenuOpen by remember { mutableStateOf(false) }
                            var pbMenuOffset by remember { mutableStateOf(Offset.Zero) }
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (selectedPower) ResolveColors.ElevatedCardBg else Color.Transparent)
                                        .desktopContextMenu { offset ->
                                            controller.updateUi { it.copy(selectedBinId = POWER_BIN_ID) }
                                            pbMenuOffset = offset
                                            pbMenuOpen = true
                                        }
                                        .clickable { controller.updateUi { it.copy(selectedBinId = POWER_BIN_ID) } }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Bolt,
                                        contentDescription = null,
                                        tint = if (selectedPower) ResolveColors.CoralRed else Color(0xFFF59E0B),
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "Master (${state.powerBinItems.size})",
                                        fontSize = 9.5.sp,
                                        color = if (selectedPower) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                ResolveCursorContextMenu(
                                    expanded = pbMenuOpen,
                                    cursorOffsetPx = pbMenuOffset,
                                    onDismissRequest = { pbMenuOpen = false },
                                    items = listOf(
                                        ResolveContextMenuEntry("New Bin", onClick = { createNewBinInDock() }),
                                        ResolveContextMenuEntry("Export Bin (.drb)...", onClick = { controller.exportActiveBinDrb() })
                                    )
                                )
                            }
                        }
                    }

                    ResolveCursorContextMenu(
                        expanded = emptyBinsMenuOpen,
                        cursorOffsetPx = emptyBinsMenuOffset,
                        onDismissRequest = { emptyBinsMenuOpen = false },
                        items = listOf(
                            ResolveContextMenuEntry("New Bin", shortcut = "Ctrl+Shift+N", onClick = { createNewBinInDock() }),
                            ResolveContextMenuEntry("Import Bin (.drb)...", onClick = { controller.requestImportInterchange("drb") })
                        )
                    )
                }
                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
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
                    }
            ) {
                if (filteredItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .desktopContextMenu { offset ->
                                emptyPoolMenuOffset = offset
                                emptyPoolMenuOpen = true
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("No clips in bin", fontSize = 11.sp, color = ResolveColors.TextMuted)
                            ResolvePillButton(
                                text = "+ Import Media",
                                height = 22.dp,
                                onClick = { controller.requestImportMediaFromSystem() }
                            )
                        }
                    }
                } else if (isListView) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        itemsIndexed(
                            items = filteredItems,
                            key = { idx, it -> "${idx}_${it.id}" }
                        ) { _, item ->
                            MediaPoolItemRowOrCard(
                                item = item,
                                isSelected = item.id in state.selectedMediaPoolItemIds,
                                isListMode = true,
                                state = state,
                                controller = controller,
                                onDragMoveInRoot = onDragMoveInRoot,
                                onCommitDropPayload = onCommitDropPayload
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 108.dp),
                        modifier = Modifier.fillMaxSize().padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(
                            items = filteredItems,
                            key = { idx, it -> "${idx}_${it.id}" }
                        ) { _, item ->
                            MediaPoolItemRowOrCard(
                                item = item,
                                isSelected = item.id in state.selectedMediaPoolItemIds,
                                isListMode = false,
                                state = state,
                                controller = controller,
                                onDragMoveInRoot = onDragMoveInRoot,
                                onCommitDropPayload = onCommitDropPayload
                            )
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
                            onClick = { createNewBinInDock() }
                        ),
                        ResolveContextMenuEntry(
                            label = "Create New Timeline...",
                            shortcut = "Ctrl+N",
                            isDividerAfter = true,
                            onClick = {
                                controller.updateUi {
                                    it.copy(newTimelineUseSelectedClips = false, showNewTimelineDialog = true)
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Paste",
                            shortcut = "Ctrl+V",
                            enabled = state.clipboardMediaPoolItems.isNotEmpty(),
                            onClick = { pasteClipboardToMediaPool(targetPasteBinId) }
                        )
                    )
                )
            }
        }
    }
}

/**
 * Evaluates whether [item] satisfies all filter rules of [smartBin] inside the Edit Page Media Pool.
 *
 * 【日本語】メディアプールアイテム [item] が指定スマートビン [smartBin] の抽出条件を満たすか判定します。
 */
internal fun matchesEditSmartBin(item: MediaPoolItem, smartBin: SmartBinDefinition): Boolean =
    io.github.bookcut.studio.ui.media.evaluateSmartBinDefinition(smartBin, item)

/**
 * Renders a Media Pool asset as either a hover-scrubbable thumbnail tile or a compact metadata list row,
 * wired with single-click selection, double-click Source Viewer load, immediate drag source, and context menu.
 *
 * 【日本語】ホバースクラブ対応サムネイルカードまたはリスト行としてメディアアイテムを描画し、選択・ダブルクリック読込・即時ドラッグ・右クリックメニューを提供します。
 */
@Composable
internal fun MediaPoolItemRowOrCard(
    item: MediaPoolItem,
    isSelected: Boolean,
    isListMode: Boolean,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDragMoveInRoot: ((Offset) -> Unit)? = null,
    onCommitDropPayload: ((ResolveDragPayload, Offset) -> Unit)? = null
) {
    var contextMenuOpen by remember { mutableStateOf(false) }
    var contextMenuCursorOffset by remember { mutableStateOf(Offset.Zero) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val swatch = resolveClipColorOrNull(item.clipColor) ?: ResolveColors.ClipColorPalette[item.clipColor] ?: when (item.type) {
        MediaItemType.VIDEO, MediaItemType.VIDEO_ONLY, MediaItemType.SUBCLIP -> ResolveColors.VideoTrackBar
        MediaItemType.AUDIO -> ResolveColors.AudioTrackBar
        MediaItemType.TIMELINE, MediaItemType.COMPOUND_CLIP -> ResolveColors.CoralRed
        MediaItemType.MULTICAM_CLIP -> Color(0xFF10B981)
        MediaItemType.OGRAF -> Color(0xFFF59E0B)
        MediaItemType.LOTTIE -> Color(0xFF8B5CF6)
        else -> ResolveColors.SubtitleTrackBar
    }
    val safeFps = item.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val payload = remember(item.id) { ResolveDragPayload.MediaPoolClip(item.id) }
    val proxiesDisabledGlobally = state.activeProject.settings.proxyHandlingModeEnum == ProxyHandlingMode.DISABLE_ALL_PROXIES
    val hasProxy = !item.proxyFilePath.isNullOrBlank()
    val hasOptimized = !item.optimizedMediaFilePath.isNullOrBlank()

    val linkedTlId = item.linkedTimelineId ?: item.timelineRefId
    var lastTapUptimeMs by remember(item.id) { mutableLongStateOf(0L) }
    var lastClickWallMs by remember(item.id) { mutableLongStateOf(0L) }
    var latestPointerUptimeMs by remember(item.id) { mutableLongStateOf(0L) }

    fun selectAndLoadInSource() {
        // Single-click & double-click on Compound/Multicam ALWAYS selects & loads into Source Viewer
        val nextMode = when {
            item.type == MediaItemType.MULTICAM_CLIP -> "Multicam"
            state.editSourceViewerMode == "Multicam" -> "Clip"
            else -> state.editSourceViewerMode
        }
        controller.updateUi {
            it.copy(
                selectedMediaPoolItemIds = setOf(item.id),
                sourceViewerMediaId = item.id,
                sourceViewerFrame = item.markInFrame ?: item.posterFrame ?: 0L,
                activeEditViewer = if (nextMode == "Multicam") it.activeEditViewer else "Source",
                editSourceViewerMode = nextMode,
                multicamUi = if (item.type == MediaItemType.MULTICAM_CLIP) {
                    it.multicamUi.copy(gridPage = 0)
                } else it.multicamUi
            )
        }
    }

    fun openNestedTimeline() {
        val childTlId = linkedTlId ?: return
        val curTlId = state.activeProject.activeTimelineId
        val verb = if (item.type == MediaItemType.TIMELINE) "Switched to" else "Opened"
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "$verb ${item.name}") { proj ->
            proj.copy(activeTimelineId = childTlId)
        }
        controller.updateUi { ui ->
            val nextCrumbs = when {
                item.type == MediaItemType.TIMELINE -> emptyList()
                curTlId != null && curTlId != childTlId && !ui.timelineStackBreadcrumbs.contains(curTlId) ->
                    ui.timelineStackBreadcrumbs + curTlId
                else -> ui.timelineStackBreadcrumbs
            }
            ui.copy(
                selectedMediaPoolItemIds = setOf(item.id),
                activeEditViewer = "Timeline",
                timelineStackBreadcrumbs = nextCrumbs
            )
        }
    }

    fun performEditAction(action: EditActionType, label: String) {
        val ensuredTl = state.activeProject.activeTimeline ?: controller.ensureActiveTimelineForEdit(item)
        val srcPlayhead = if (state.sourceViewerMediaId == item.id) state.sourceViewerFrame else (item.markInFrame ?: 0L)
        var didChangeTimeline = false
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
            val withMedia = if (proj.mediaPool.none { it.id == item.id }) {
                proj.copy(mediaPool = proj.mediaPool + item)
            } else proj
            val rawProjFps = withMedia.settings.timelineFrameRate
            val safeProjFps = rawProjFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            var nextTimelinesChanged = false
            val updatedTimelines = withMedia.timelines.map { t ->
                if (t.id == ensuredTl.id) {
                    val updatedTl = TimelineEditEngine.executeEdit(
                        timeline = t,
                        mediaItem = item,
                        sourcePlayheadFrame = srcPlayhead,
                        action = action,
                        targetVideoTrack = state.patchedVideoTrackIndex,
                        targetAudioTrack = state.patchedAudioTrackIndex,
                        projectFps = safeProjFps,
                        mediaPool = withMedia.mediaPool
                    )
                    if (updatedTl != t) {
                        nextTimelinesChanged = true
                    }
                    updatedTl
                } else t
            }
            didChangeTimeline = nextTimelinesChanged
            if (!nextTimelinesChanged && withMedia == proj) {
                proj
            } else {
                withMedia.copy(timelines = updatedTimelines)
            }
        }
        val banner = when {
            didChangeTimeline -> "$label: ${item.name}"
            action == EditActionType.REPLACE_F11 -> "Insufficient source media handles for Replace (F11)"
            else -> "No editable clip/range for $label"
        }
        controller.updateUi { it.copy(statusBannerMessage = banner) }
    }

    val dragModifier = Modifier.editImmediateDesktopDragSource(
        payload = payload,
        controller = controller,
        onDragMoveInRoot = onDragMoveInRoot,
        onCommitDropPayload = onCommitDropPayload
    )

    val typeBadge = when (item.type) {
        MediaItemType.SUBCLIP -> "SUB"
        MediaItemType.COMPOUND_CLIP -> "CMP"
        MediaItemType.MULTICAM_CLIP -> "MC"
        MediaItemType.TIMELINE -> "TL"
        MediaItemType.OGRAF -> "OGF"
        MediaItemType.LOTTIE -> "LOT"
        else -> null
    }

    val targetIds = if (item.id in state.selectedMediaPoolItemIds) state.selectedMediaPoolItemIds else setOf(item.id)

    Box(
        modifier = Modifier
            .then(dragModifier)
            .pointerInput(item.id) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.type == PointerEventType.Press) {
                            ev.changes.firstOrNull()?.let { latestPointerUptimeMs = it.uptimeMillis }
                        }
                    }
                }
            }
            .desktopContextMenu { offset ->
                if (item.id !in state.selectedMediaPoolItemIds) {
                    controller.updateUi { it.copy(selectedMediaPoolItemIds = setOf(item.id)) }
                }
                contextMenuCursorOffset = offset
                contextMenuOpen = true
            }
            .clickable {
                val upNow = latestPointerUptimeMs
                val wallNow = System.currentTimeMillis()
                val isDoubleByUptime = upNow > 0L && lastTapUptimeMs > 0L && (upNow - lastTapUptimeMs) in 1L..360L
                val isDoubleByWall = lastClickWallMs > 0L && (wallNow - lastClickWallMs) in 1L..360L
                if ((isDoubleByUptime || isDoubleByWall) && item.type == MediaItemType.TIMELINE && linkedTlId != null) {
                    lastTapUptimeMs = 0L
                    lastClickWallMs = 0L
                    openNestedTimeline()
                } else {
                    lastTapUptimeMs = upNow
                    lastClickWallMs = wallNow
                    selectAndLoadInSource()
                }
            }
    ) {
        if (isListMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isSelected) ResolveColors.ElevatedCardBg else ResolveColors.InputFieldBg,
                        RoundedCornerShape(3.dp)
                    )
                    .border(
                        width = if (isSelected) 1.dp else 0.5.dp,
                        color = if (isSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                        shape = RoundedCornerShape(3.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DragGripIcon(
                    payload = payload,
                    controller = controller,
                    onDragMoveInRoot = onDragMoveInRoot,
                    onCommitDropPayload = onCommitDropPayload
                )
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(swatch))
                if (typeBadge != null) {
                    Text(
                        text = typeBadge,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.CoralRed
                    )
                }
                ResolveProxyBadgePill(
                    hasProxy = hasProxy,
                    proxyStatus = item.proxyStatus,
                    proxiesDisabledGlobally = proxiesDisabledGlobally,
                    hasOptimized = hasOptimized
                )
                Text(
                    text = item.name,
                    fontSize = 10.sp,
                    color = ResolveColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (item.flags.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        item.flags.take(3).forEach { fl ->
                            val flColor = resolveClipColorOrNull(fl) ?: ResolveColors.CoralRed
                            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(flColor))
                        }
                    }
                }
                Text(
                    text = "${item.durationFrames}f",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted
                )
            }
        } else {
            val canShowThumb = item.type == MediaItemType.VIDEO ||
                item.type == MediaItemType.VIDEO_ONLY ||
                item.type == MediaItemType.SUBCLIP ||
                item.type == MediaItemType.MULTICAM_CLIP ||
                item.type == MediaItemType.STILL_IMAGE ||
                item.type == MediaItemType.RAW_PHOTO ||
                item.type == MediaItemType.OGRAF ||
                item.type == MediaItemType.LOTTIE
            val thumbBitmap = if (canShowThumb) {
                RealMediaDecoder.rememberMediaThumbnailBitmap(
                    item = item,
                    frameIndex = item.posterFrame ?: item.markInFrame ?: 0L,
                    width = 128,
                    height = 72,
                    mediaPool = state.activeProject.mediaPool
                )
            } else {
                null
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isSelected) ResolveColors.ElevatedCardBg else ResolveColors.InputFieldBg,
                        RoundedCornerShape(4.dp)
                    )
                    .border(
                        width = if (isSelected) 1.dp else 0.5.dp,
                        color = if (isSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                        shape = RoundedCornerShape(4.dp)
                    )
                    .padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(swatch.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumbBitmap != null) {
                        Image(
                            bitmap = thumbBitmap,
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = when (item.type) {
                                MediaItemType.AUDIO -> Icons.Default.GraphicEq
                                MediaItemType.TIMELINE, MediaItemType.COMPOUND_CLIP -> Icons.Default.ViewTimeline
                                MediaItemType.RAW_PHOTO, MediaItemType.STILL_IMAGE -> Icons.Default.Image
                                MediaItemType.OGRAF -> Icons.Default.AutoAwesome
                                MediaItemType.LOTTIE -> Icons.Default.Animation
                                else -> Icons.Default.Movie
                            },
                            contentDescription = null,
                            tint = swatch,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(2.dp)
                            .background(Color(0x88000000), RoundedCornerShape(2.dp))
                            .padding(2.dp)
                    ) {
                        DragGripIcon(
                            payload = payload,
                            controller = controller,
                            onDragMoveInRoot = onDragMoveInRoot,
                            onCommitDropPayload = onCommitDropPayload
                        )
                    }
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (item.flags.isNotEmpty()) {
                            item.flags.take(2).forEach { fl ->
                                val flColor = resolveClipColorOrNull(fl) ?: ResolveColors.CoralRed
                                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(flColor))
                            }
                        }
                        if (typeBadge != null) {
                            Text(
                                text = typeBadge,
                                fontSize = 7.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .background(ResolveColors.CoralRed, RoundedCornerShape(2.dp))
                                    .padding(horizontal = 3.dp, vertical = 1.dp)
                            )
                        }
                    }
                    ResolveProxyBadgePill(
                        hasProxy = hasProxy,
                        proxyStatus = item.proxyStatus,
                        proxiesDisabledGlobally = proxiesDisabledGlobally,
                        hasOptimized = hasOptimized,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(2.dp)
                    )
                    Text(
                        text = TimecodeUtils.framesToTimecode(item.durationFrames, safeFps),
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .background(Color(0xAA000000), RoundedCornerShape(2.dp))
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = item.name,
                    fontSize = 10.sp,
                    color = ResolveColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        val candidateBins = buildList {
            if (state.activeProject.bins.none { it.id == "master" }) {
                add(MediaBin(id = "master", name = "Master"))
            }
            addAll(state.activeProject.bins.filter { !it.isPowerBin && !it.isSmartBin })
        }.filter { it.id != item.binId }

        val targetClipsInPool = state.activeProject.mediaPool.filter { it.id in targetIds }
        val anyTargetHasProxy = targetClipsInPool.any { !it.proxyFilePath.isNullOrBlank() || it.proxyStatus != "None" } || hasProxy
        val vLabel = if (state.patchedVideoTrackIndex > 0) "V${state.patchedVideoTrackIndex}" else "V-Off"
        val aLabel = if (state.patchedAudioTrackIndex > 0) "A${state.patchedAudioTrackIndex}" else "A-Off"

        val clipMenuItems = buildList {
            add(ResolveContextMenuEntry("Open in Source Viewer", onClick = { selectAndLoadInSource() }))
            if (item.type == MediaItemType.TIMELINE && linkedTlId != null) {
                add(ResolveContextMenuEntry("Open Timeline", onClick = { openNestedTimeline() }))
            } else if (item.type == MediaItemType.COMPOUND_CLIP || item.type == MediaItemType.MULTICAM_CLIP) {
                add(
                    ResolveContextMenuEntry(
                        label = "Open in Timeline",
                        onClick = {
                            ResolveEditorialActions.openNestedContainerInTimeline(state, controller, item.id)
                        }
                    )
                )
            }
            add(
                ResolveContextMenuEntry(
                    label = "Create New Timeline Using Selected Clips...",
                    isDividerAfter = true,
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
            val canThreePointEdit = item.type != MediaItemType.TIMELINE ||
                (linkedTlId != null && linkedTlId != state.activeProject.activeTimelineId)
            if (canThreePointEdit) {
                add(ResolveContextMenuEntry("Insert -> $vLabel/$aLabel", shortcut = "F9", onClick = { performEditAction(EditActionType.INSERT_F9, "Insert") }))
                add(ResolveContextMenuEntry("Overwrite -> $vLabel/$aLabel", shortcut = "F10", onClick = { performEditAction(EditActionType.OVERWRITE_F10, "Overwrite") }))
                add(ResolveContextMenuEntry("Replace", shortcut = "F11", onClick = { performEditAction(EditActionType.REPLACE_F11, "Replace") }))
                add(ResolveContextMenuEntry("Fit to Fill", shortcut = "Shift+F11", onClick = { performEditAction(EditActionType.FIT_TO_FILL_SHIFT_F11, "Fit to Fill") }))
                add(ResolveContextMenuEntry("Place on Top", shortcut = "F12", onClick = { performEditAction(EditActionType.PLACE_ON_TOP_F12, "Place on Top") }))
                add(ResolveContextMenuEntry("Ripple Overwrite", shortcut = "Shift+F10", onClick = { performEditAction(EditActionType.RIPPLE_OVERWRITE_SHIFT_F10, "Ripple Overwrite") }))
                add(ResolveContextMenuEntry("Append at End", shortcut = "Shift+F12", isDividerAfter = item.type != MediaItemType.TIMELINE, onClick = { performEditAction(EditActionType.APPEND_AT_END_SHIFT_F12, "Append") }))
            }
            if (item.type != MediaItemType.TIMELINE) {
                add(ResolveContextMenuEntry("Generate Proxy Media", onClick = { controller.generateProxyMediaForClips(targetIds) }))
                add(ResolveContextMenuEntry("Link Proxy Media...", onClick = { controller.requestLinkProxyMedia(item.id) }))
                add(ResolveContextMenuEntry("Unlink Proxy Media", enabled = anyTargetHasProxy, onClick = { controller.unlinkProxyMedia(targetIds) }))
                add(ResolveContextMenuEntry("Generate Optimized Media", onClick = { controller.generateOptimizedMediaAsync(targetIds) }))
                add(ResolveContextMenuEntry("Replace Selected Clip...", onClick = { controller.requestReplaceMediaClip(item.id) }))
                val syncState = if (item.id in state.selectedMediaPoolItemIds) {
                    state
                } else {
                    state.copy(selectedMediaPoolItemIds = targetIds)
                }
                add(
                    ResolveContextMenuEntry(
                        label = "Auto Sync Audio",
                        isDividerAfter = true,
                        children = listOf(
                            ResolveContextMenuEntry(
                                label = "Auto Sync Audio (By Timecode)",
                                onClick = {
                                    ResolveEditorialActions.autoSyncSelectedMediaAudio(
                                        state = syncState,
                                        controller = controller,
                                        byWaveform = false,
                                        appendTracks = false,
                                        context = context
                                    )
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Auto Sync Audio (Timecode + Append Tracks)",
                                isDividerAfter = true,
                                onClick = {
                                    ResolveEditorialActions.autoSyncSelectedMediaAudio(
                                        state = syncState,
                                        controller = controller,
                                        byWaveform = false,
                                        appendTracks = true,
                                        context = context
                                    )
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Auto Sync Audio (By Waveform)",
                                onClick = {
                                    ResolveEditorialActions.autoSyncSelectedMediaAudio(
                                        state = syncState,
                                        controller = controller,
                                        byWaveform = true,
                                        appendTracks = false,
                                        context = context
                                    )
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Auto Sync Audio (Waveform + Append Tracks)",
                                onClick = {
                                    ResolveEditorialActions.autoSyncSelectedMediaAudio(
                                        state = syncState,
                                        controller = controller,
                                        byWaveform = true,
                                        appendTracks = true,
                                        context = context
                                    )
                                }
                            )
                        )
                    )
                )

                add(
                    ResolveContextMenuEntry(
                        label = "Create Subclip",
                        shortcut = "Alt+B",
                        onClick = {
                            val inF = item.markInFrame ?: 0L
                            val outF = (item.markOutFrame ?: item.durationFrames).coerceAtLeast(inF + 1L)
                            val sub = item.copy(
                                id = "sub_${UUID.randomUUID().toString().take(8)}",
                                name = "${item.name} (Subclip)",
                                type = MediaItemType.SUBCLIP,
                                parentMediaId = item.parentMediaId ?: item.id,
                                subclipInFrame = item.subclipInFrame + inF,
                                subclipOutFrame = item.subclipInFrame + outF,
                                durationFrames = outF - inF,
                                markInFrame = null,
                                markOutFrame = null
                            )
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created Subclip '${sub.name}'") { proj ->
                                proj.copy(mediaPool = proj.mediaPool + sub)
                            }
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Scene Cut Detection...",
                        onClick = {
                            controller.updateUi { it.copy(showSceneCutDetectorModal = true, sceneCutTargetMediaId = item.id) }
                        }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "New Multicam Clip...",
                        onClick = { controller.updateUi { it.copy(showNewMulticamDialog = true) } }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Clip Attributes...",
                        isDividerAfter = true,
                        onClick = {
                            controller.updateUi { it.copy(showClipAttributesDialog = true, clipAttributesTargetIds = targetIds) }
                        }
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
                            val clamped = targetPoster.coerceIn(0L, (item.durationFrames - 1L).coerceAtLeast(0L))
                            if (state.powerBinItems.any { it.id == item.id } && state.activeProject.mediaPool.none { it.id == item.id }) {
                                controller.updateUi { ui ->
                                    ui.copy(
                                        powerBinItems = ui.powerBinItems.map { if (it.id == item.id) it.copy(posterFrame = clamped) else it },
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
                                if (state.powerBinItems.any { it.id == item.id } && state.activeProject.mediaPool.none { it.id == item.id }) {
                                    controller.updateUi { ui ->
                                        ui.copy(
                                            powerBinItems = ui.powerBinItems.map { if (it.id == item.id) it.copy(posterFrame = null) else it },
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
                if (candidateBins.isNotEmpty() && state.activeProject.mediaPool.any { it.id == item.id }) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Move to Bin",
                            children = candidateBins.map { targetBin ->
                                ResolveContextMenuEntry(
                                    label = targetBin.name,
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Moved ${targetIds.size} clip(s) to '${targetBin.name}'") { proj ->
                                            proj.copy(mediaPool = proj.mediaPool.map { mp -> if (mp.id in targetIds) mp.copy(binId = targetBin.id) else mp })
                                        }
                                    }
                                )
                            }
                        )
                    )
                }
                add(
                    ResolveContextMenuEntry(
                        label = "Add to Power Bins",
                        onClick = {
                            controller.updateUi { ui ->
                                if (ui.powerBinItems.any { it.id == item.id }) ui
                                else ui.copy(powerBinItems = ui.powerBinItems + item, statusBannerMessage = "Added '${item.name}' to Power Bins")
                            }
                        }
                    )
                )
            }

            add(
                ResolveContextMenuEntry(
                    label = "Clip Color",
                    children = ResolveStandardClipColors.map { (cName, cSwatch) ->
                        ResolveContextMenuEntry(
                            label = cName,
                            swatchColor = cSwatch,
                            isChecked = item.clipColor.equals(cName, ignoreCase = true),
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Clip Color to $cName") { proj ->
                                    proj.copy(
                                        mediaPool = proj.mediaPool.map { mp ->
                                            if (mp.id in targetIds) mp.copy(clipColor = cName) else mp
                                        }
                                    )
                                }
                            }
                        )
                    } + ResolveContextMenuEntry(
                        label = "Clear Clip Color",
                        enabled = item.clipColor.isNotBlank() || targetClipsInPool.any { it.clipColor.isNotBlank() },
                        onClick = {
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Clip Color") { proj ->
                                proj.copy(
                                    mediaPool = proj.mediaPool.map { mp ->
                                        if (mp.id in targetIds) mp.copy(clipColor = "") else mp
                                    }
                                )
                            }
                        }
                    )
                )
            )

            add(
                ResolveContextMenuEntry(
                    label = "Flags",
                    isDividerAfter = true,
                    children = ResolveStandardFlagColors.map { (fName, fSwatch) ->
                        val hasFlag = item.flags.any { it.equals(fName, ignoreCase = true) }
                        ResolveContextMenuEntry(
                            label = fName,
                            swatchColor = fSwatch,
                            isChecked = hasFlag,
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled $fName Flag") { proj ->
                                    proj.copy(
                                        mediaPool = proj.mediaPool.map { mp ->
                                            if (mp.id !in targetIds) mp else {
                                                val nextFlags = if (hasFlag) {
                                                    mp.flags.filterNot { it.equals(fName, ignoreCase = true) }
                                                } else {
                                                    (mp.flags + fName).distinct()
                                                }
                                                mp.copy(flags = nextFlags)
                                            }
                                        }
                                    )
                                }
                            }
                        )
                    } + ResolveContextMenuEntry(
                        label = "Clear All Flags",
                        enabled = item.flags.isNotEmpty() || targetClipsInPool.any { it.flags.isNotEmpty() },
                        onClick = {
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Flags") { proj ->
                                proj.copy(
                                    mediaPool = proj.mediaPool.map { mp ->
                                        if (mp.id in targetIds) mp.copy(flags = emptyList()) else mp
                                    }
                                )
                            }
                        }
                    )
                )
            )

            add(
                ResolveContextMenuEntry(
                    label = "Cut",
                    shortcut = "Ctrl+X",
                    onClick = {
                        var removedTlClipIds: Set<String> = emptySet()
                        val toCopy = state.activeProject.mediaPool.filter { it.id in targetIds }.ifEmpty { listOf(item) }
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cut ${toCopy.size} clip(s) from Media Pool") { proj ->
                            val (updatedProj, purgedIds) = TimelineEditEngine.purgeMediaPoolItemsFromProject(proj, targetIds)
                            removedTlClipIds = purgedIds
                            updatedProj
                        }
                        controller.updateUi { ui ->
                            val clearEp = ui.selectedEditPoint?.let {
                                it.outgoingClipId in removedTlClipIds || it.incomingClipId in removedTlClipIds
                            } ?: false
                            ui.copy(
                                clipboardMediaPoolItems = toCopy,
                                selectedMediaPoolItemIds = emptySet(),
                                selectedTimelineClipIds = ui.selectedTimelineClipIds - removedTlClipIds,
                                selectedEditPoint = if (clearEp) null else ui.selectedEditPoint,
                                sourceViewerMediaId = if (ui.sourceViewerMediaId in targetIds) null else ui.sourceViewerMediaId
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
                        val toCopy = state.activeProject.mediaPool.filter { it.id in targetIds }.ifEmpty { listOf(item) }
                        controller.updateUi {
                            it.copy(
                                clipboardMediaPoolItems = toCopy,
                                statusBannerMessage = "Copied ${toCopy.size} Media Pool clip(s)"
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
                    onClick = {
                        val destBin = SourceTapeHelper.writableTargetBinId(item.binId, state.activeProject.bins)
                        val cloned = state.clipboardMediaPoolItems.map { src ->
                            src.copy(id = "media_${UUID.randomUUID().toString().take(8)}", binId = destBin)
                        }
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Pasted ${cloned.size} clip(s)") { proj ->
                            proj.copy(mediaPool = proj.mediaPool + cloned)
                        }
                        controller.updateUi { it.copy(selectedMediaPoolItemIds = cloned.map { c -> c.id }.toSet()) }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Remove Selected Clips",
                    shortcut = "Backspace",
                    onClick = {
                        var removedTlClipIds: Set<String> = emptySet()
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Removed ${targetIds.size} clip(s) from Media Pool") { proj ->
                            val (updatedProj, purgedIds) = TimelineEditEngine.purgeMediaPoolItemsFromProject(proj, targetIds)
                            removedTlClipIds = purgedIds
                            updatedProj
                        }
                        controller.updateUi { ui ->
                            val clearEp = ui.selectedEditPoint?.let {
                                it.outgoingClipId in removedTlClipIds || it.incomingClipId in removedTlClipIds
                            } ?: false
                            ui.copy(
                                selectedMediaPoolItemIds = ui.selectedMediaPoolItemIds - targetIds,
                                selectedTimelineClipIds = ui.selectedTimelineClipIds - removedTlClipIds,
                                selectedEditPoint = if (clearEp) null else ui.selectedEditPoint,
                                sourceViewerMediaId = if (ui.sourceViewerMediaId in targetIds) null else ui.sourceViewerMediaId
                            )
                        }
                    }
                )
            )
        }

        ResolveCursorContextMenu(
            expanded = contextMenuOpen,
            cursorOffsetPx = contextMenuCursorOffset,
            onDismissRequest = { contextMenuOpen = false },
            items = clipMenuItems
        )
    }
}
