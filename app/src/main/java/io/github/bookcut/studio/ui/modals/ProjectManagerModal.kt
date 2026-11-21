/**
 * Full-featured Project Manager modal window for BookCut Studio.
 *
 * Provides Local, Network, and Cloud library tabs, hierarchical folder navigation with breadcrumbs,
 * grid and list project views, live search/sorting, `.drp` / `.dra` archive import & export,
 * inline project rename, metadata inspection, and right-click context menus.
 *
 * 【日本語】
 * BookCut Studio のプロジェクトマネージャーモーダルウィンドウ。
 * ローカル・ネットワーク・クラウドのライブラリ切り替え、パンくずリスト付きの階層フォルダ管理、
 * サムネイルグリッド／リスト表示切り替え、検索・並び替え、`.drp` / `.dra` プロジェクトアーカイブの書き出し・読み込み、
 * プロジェクト名の変更、詳細メタデータ表示、右クリックコンテキストメニューを提供します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveContextMenuEntry
import io.github.bookcut.studio.core.ui.ResolveCursorContextMenu
import io.github.bookcut.studio.core.ui.ResolveLogoEmblem
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolvePlainTooltip
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.core.ui.desktopContextMenu
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

// ============================================================================
// 1. PROJECT MANAGER MODAL / プロジェクトマネージャーモーダル
// ============================================================================

private fun normalizeProjectFolder(rawPath: String): String {
    val cleaned = rawPath.trim().trim('/').replace("//", "/")
    if (
        cleaned.isEmpty() ||
        cleaned.equals("Root", ignoreCase = true) ||
        cleaned.equals("Projects", ignoreCase = true)
    ) {
        return "Projects"
    }
    return if (cleaned.startsWith("Projects/", ignoreCase = true)) {
        "Projects/" + cleaned.substringAfter('/')
    } else {
        "Projects/$cleaned"
    }
}

private fun toStoredManagerFolderLabel(normalizedPath: String): String {
    val norm = normalizeProjectFolder(normalizedPath)
    return if (norm == "Projects") "Projects" else norm.removePrefix("Projects/")
}

/**
 * Primary Project Manager window supporting Local/Network/Cloud project libraries, folder trees,
 * thumbnail/list toggle, live search, sorting, `.drp`/`.dra` import-export, and project lifecycle actions.
 *
 * 【日本語】
 * ローカル／ネットワーク／クラウドのプロジェクトライブラリ切り替え、階層フォルダ移動、グリッド／リスト表示、
 * インクリメンタル検索・ソート、`.drp`/`.dra` インポート・エクスポート、プロジェクト操作を備えたプロジェクトマネージャー本体。
 */
@Composable
fun ProjectManagerModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    var activeDbTab by remember { mutableStateOf(state.activeProject.databaseTab) }
    var showSidebar by remember { mutableStateOf(true) }
    var isGridView by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearchBar by remember { mutableStateOf(false) }
    var sortField by remember { mutableStateOf("Name") } // Name, Date Modified, Frame Rate, Format
    var sortAscending by remember { mutableStateOf(true) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var thumbScale by remember { mutableFloatStateOf(1.0f) } // 0.75f .. 1.55f
    var selectedProjectId by remember(state.activeProjectId) { mutableStateOf(state.activeProjectId) }

    // Folders & Breadcrumbs state bound to `state.projectManagerFolders`
    var currentFolderPath by remember { mutableStateOf("Projects") }
    var showNewFolderInline by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    // Inline Rename state (for either a Project or a Folder)
    var renameProjectId by remember { mutableStateOf<String?>(null) }
    var renameFolderPath by remember { mutableStateOf<String?>(null) }
    var renameDraftName by remember { mutableStateOf("") }

    // Background Context Menu state
    var bgMenuOpen by remember { mutableStateOf(false) }
    var bgMenuOffset by remember { mutableStateOf(Offset.Zero) }

    // Inline Info (i) Metadata Editor state
    var infoTargetProjectId by remember { mutableStateOf<String?>(null) }

    var libraries by remember {
        mutableStateOf(
            mapOf(
                ProjectDatabaseTab.LOCAL to listOf("Local Database"),
                ProjectDatabaseTab.NETWORK to listOf("PostgreSQL Studio Server"),
                ProjectDatabaseTab.CLOUD to listOf("Cloud Library")
            )
        )
    }
    var selectedLibraryName by remember(activeDbTab) {
        mutableStateOf(libraries[activeDbTab]?.firstOrNull() ?: "Local Database")
    }

    val allKnownFolders = remember(state.projects, state.projectManagerFolders, activeDbTab) {
        val fromStateFolders = state.projectManagerFolders.flatMap { raw ->
            val norm = normalizeProjectFolder(raw)
            val segs = norm.split('/')
            segs.indices.map { idx -> segs.take(idx + 1).joinToString("/") }
        }
        val fromProjects = state.projects
            .filter { it.databaseTab == activeDbTab }
            .flatMap { proj ->
                val norm = normalizeProjectFolder(proj.folderPath)
                val segs = norm.split('/')
                segs.indices.map { idx -> segs.take(idx + 1).joinToString("/") }
            }
        (fromStateFolders + fromProjects + "Projects").toSet()
    }

    val childSubfolders = remember(allKnownFolders, currentFolderPath, searchQuery) {
        val prefix = "$currentFolderPath/"
        allKnownFolders
            .filter { it.startsWith(prefix) && !it.removePrefix(prefix).contains('/') }
            .filter { searchQuery.isBlank() || it.substringAfterLast('/').contains(searchQuery, ignoreCase = true) }
            .sorted()
    }

    val filteredProjects = remember(
        state.projects,
        activeDbTab,
        currentFolderPath,
        searchQuery,
        sortField,
        sortAscending
    ) {
        val base = state.projects.filter { proj ->
            val normFolder = normalizeProjectFolder(proj.folderPath)
            val matchesFolder = if (searchQuery.isNotBlank()) true else normFolder == currentFolderPath
            proj.databaseTab == activeDbTab &&
                matchesFolder &&
                (searchQuery.isBlank() ||
                    proj.name.contains(searchQuery, ignoreCase = true) ||
                    proj.notes.contains(searchQuery, ignoreCase = true))
        }
        val sorted = when (sortField) {
            "Date Modified" -> base.sortedBy { it.modifiedAtEpochMs }
            "Frame Rate" -> base.sortedBy { it.settings.timelineFrameRate }
            "Format" -> base.sortedBy { it.settings.timelineResolutionWidth * it.settings.timelineResolutionHeight }
            else -> base.sortedBy { it.name.lowercase(Locale.US) }
        }
        if (sortAscending) sorted else sorted.reversed()
    }

    val breadcrumbSegments = remember(currentFolderPath) {
        val rawParts = normalizeProjectFolder(currentFolderPath).split('/')
        rawParts.indices.map { idx ->
            val fullPath = rawParts.take(idx + 1).joinToString("/")
            val display = if (idx == 0 && rawParts[0] == "Projects") "Root" else rawParts[idx]
            display to fullPath
        }
    }

    val infoProject = remember(state.projects, infoTargetProjectId) {
        infoTargetProjectId?.let { id -> state.projects.firstOrNull { it.id == id } }
    }

    fun persistFolderAdded(fullFolderPath: String) {
        val normalized = normalizeProjectFolder(fullFolderPath)
        val storedLabel = toStoredManagerFolderLabel(normalized)
        controller.updateUi { cur ->
            val existingNorms = cur.projectManagerFolders.map { normalizeProjectFolder(it) }.toSet()
            val nextFolders = if (normalized in existingNorms) {
                cur.projectManagerFolders
            } else {
                cur.projectManagerFolders + storedLabel
            }
            cur.copy(projectManagerFolders = nextFolders)
        }
    }

    fun renameProjectById(projectId: String, newNameRaw: String) {
        val cleanName = newNameRaw.trim()
        if (cleanName.isEmpty()) return
        if (projectId == state.activeProjectId) {
            controller.mutateProject(
                UndoStackDomain.TIMELINE_EDITORIAL,
                "Renamed project to '$cleanName'"
            ) { proj ->
                proj.copy(name = cleanName, modifiedAtEpochMs = System.currentTimeMillis())
            }
        } else {
            controller.updateUi { cur ->
                cur.copy(
                    projects = cur.projects.map { p ->
                        if (p.id == projectId) {
                            p.copy(name = cleanName, modifiedAtEpochMs = System.currentTimeMillis())
                        } else p
                    },
                    statusBannerMessage = "Renamed project to '$cleanName'"
                )
            }
        }
    }

    fun renameFolderByPath(oldPathRaw: String, newLeafNameRaw: String) {
        val oldNorm = normalizeProjectFolder(oldPathRaw)
        if (oldNorm == "Projects") return
        val cleanLeaf = newLeafNameRaw.trim().replace('/', '_')
        if (cleanLeaf.isEmpty()) return
        val parentPrefix = oldNorm.substringBeforeLast('/', "Projects")
        val newNorm = normalizeProjectFolder("$parentPrefix/$cleanLeaf")
        if (newNorm == oldNorm) return

        controller.updateUi { cur ->
            val updatedFolders = cur.projectManagerFolders.map { raw ->
                val n = normalizeProjectFolder(raw)
                when {
                    n == oldNorm -> toStoredManagerFolderLabel(newNorm)
                    n.startsWith("$oldNorm/") -> toStoredManagerFolderLabel(newNorm + n.removePrefix(oldNorm))
                    else -> raw
                }
            }.distinct()
            val updatedProjects = cur.projects.map { p ->
                val pNorm = normalizeProjectFolder(p.folderPath)
                when {
                    pNorm == oldNorm -> p.copy(folderPath = newNorm)
                    pNorm.startsWith("$oldNorm/") -> p.copy(folderPath = newNorm + pNorm.removePrefix(oldNorm))
                    else -> p
                }
            }
            cur.copy(
                projectManagerFolders = if (updatedFolders.any { normalizeProjectFolder(it) == newNorm }) {
                    updatedFolders
                } else {
                    updatedFolders + toStoredManagerFolderLabel(newNorm)
                },
                projects = updatedProjects,
                statusBannerMessage = "Renamed folder to '$cleanLeaf'"
            )
        }
        if (currentFolderPath == oldNorm) {
            currentFolderPath = newNorm
        } else if (currentFolderPath.startsWith("$oldNorm/")) {
            currentFolderPath = newNorm + currentFolderPath.removePrefix(oldNorm)
        }
    }

    fun deleteFolderByPath(targetPathRaw: String) {
        val targetNorm = normalizeProjectFolder(targetPathRaw)
        if (targetNorm == "Projects") return
        val parentNorm = targetNorm.substringBeforeLast('/', "Projects")
        controller.updateUi { cur ->
            val remainingFolders = cur.projectManagerFolders.filterNot { raw ->
                val n = normalizeProjectFolder(raw)
                n == targetNorm || n.startsWith("$targetNorm/")
            }
            val relocatedProjects = cur.projects.map { p ->
                val pNorm = normalizeProjectFolder(p.folderPath)
                if (pNorm == targetNorm || pNorm.startsWith("$targetNorm/")) {
                    p.copy(folderPath = parentNorm)
                } else p
            }
            cur.copy(
                projectManagerFolders = remainingFolders.ifEmpty { listOf("Projects") },
                projects = relocatedProjects,
                statusBannerMessage = "Deleted folder '${targetNorm.substringAfterLast('/')}'"
            )
        }
        if (currentFolderPath == targetNorm || currentFolderPath.startsWith("$targetNorm/")) {
            currentFolderPath = parentNorm
        }
    }

    fun closeActiveProjectAction(proj: ResolveProject) {
        val other = state.projects.firstOrNull { it.id != proj.id }
        if (other != null) {
            controller.openProject(other.id)
            controller.updateUi {
                it.copy(statusBannerMessage = "Closed '${proj.name}' — switched to '${other.name}'")
            }
        } else {
            controller.createNewProject("Untitled Project", proj.settings.projectMediaLocation)
            controller.updateUi {
                it.copy(
                    showProjectManager = true,
                    statusBannerMessage = "Closed '${proj.name}' — opened clean Untitled Project"
                )
            }
        }
    }

    fun deleteProjectAction(proj: ResolveProject) {
        if (proj.id != state.activeProjectId && state.projects.size > 1) {
            controller.deleteProject(proj.id)
        } else {
            controller.updateUi {
                it.copy(statusBannerMessage = "Cannot delete currently open project")
            }
        }
    }

    fun updateProjectMetadata(projectId: String, newNotes: String, newFolder: String) {
        val normalizedFolder = normalizeProjectFolder(newFolder)
        persistFolderAdded(normalizedFolder)
        if (projectId == state.activeProjectId) {
            controller.mutateProject(
                UndoStackDomain.TIMELINE_EDITORIAL,
                "Updated project metadata"
            ) { proj ->
                proj.copy(notes = newNotes, folderPath = normalizedFolder)
            }
        } else {
            controller.updateUi { cur ->
                cur.copy(
                    projects = cur.projects.map { p ->
                        if (p.id == projectId) p.copy(notes = newNotes, folderPath = normalizedFolder) else p
                    },
                    statusBannerMessage = "Updated metadata for project"
                )
            }
        }
    }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showProjectManager = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .fillMaxHeight(0.86f)
                .widthIn(min = 780.dp, max = 1320.dp)
                .heightIn(min = 500.dp, max = 800.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1F2024))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Top Chrome Bar: Close + Local / Network / Cloud tabs + BookCut Studio centered logo
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { controller.updateUi { it.copy(showProjectManager = false) } },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Project Manager",
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))

                    ProjectDatabaseTab.entries.forEach { tab ->
                        val active = activeDbTab == tab
                        val tabIcon = when (tab) {
                            ProjectDatabaseTab.LOCAL -> Icons.Default.Storage
                            ProjectDatabaseTab.NETWORK -> Icons.Default.AccountTree
                            ProjectDatabaseTab.CLOUD -> Icons.Default.CloudQueue
                        }
                        Box(
                            modifier = Modifier
                                .width(92.dp)
                                .fillMaxHeight()
                                .clickable {
                                    activeDbTab = tab
                                    selectedLibraryName = libraries[tab]?.firstOrNull().orEmpty()
                                }
                        ) {
                            Row(
                                modifier = Modifier.align(Alignment.Center),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = tabIcon,
                                    contentDescription = tab.label,
                                    tint = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = tab.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted
                                )
                            }
                            if (active) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(2.dp)
                                        .background(ResolveColors.CoralRed)
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ResolveLogoEmblem(modifier = Modifier.size(16.dp), monochrome = true)
                    Text(
                        text = "BookCut Studio",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Main Split: Collapsible Project Libraries Sidebar | Projects Grid/List | Optional Info Metadata Drawer
            Row(modifier = Modifier.weight(1f)) {
                if (showSidebar) {
                    Column(
                        modifier = Modifier
                            .width(224.dp)
                            .fillMaxHeight()
                            .background(Color(0xFF1A1B1E))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Project Libraries",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.SortByAlpha,
                                contentDescription = "Sort Libraries",
                                tint = ResolveColors.TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = activeDbTab.label,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary
                            )
                            libraries[activeDbTab].orEmpty().forEach { libName ->
                                val isLibSelected = selectedLibraryName == libName
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF232429))
                                        .border(
                                            width = 1.dp,
                                            color = if (isLibSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                            shape = RoundedCornerShape(4.dp)
                                        )
                                        .clickable { selectedLibraryName = libName }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = libName,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.TextPrimary,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = "Library Details",
                                        tint = ResolveColors.TextMuted,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            ResolvePillButton(
                                text = "Add Project Library",
                                onClick = {
                                    val cur = libraries[activeDbTab].orEmpty()
                                    val newLib = "${activeDbTab.label} Library ${cur.size + 1}"
                                    libraries = libraries + (activeDbTab to (cur + newLib))
                                    selectedLibraryName = newLib
                                }
                            )
                        }
                    }

                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                }

                // Center/Right Projects Workspace
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color(0xFF1F2024))
                ) {
                    // Projects Sub-Toolbar: Sidebar toggle + Breadcrumb trail + Thumbnail Size slider + Sort dropdown + View toggles + Info + Search
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ViewSidebar,
                            contentDescription = "Toggle Project Libraries Sidebar",
                            tint = if (showSidebar) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { showSidebar = !showSidebar }
                        )

                        // Clickable Breadcrumb Trail (Root > ClientFolder)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            breadcrumbSegments.forEachIndexed { idx, (label, path) ->
                                val isLeaf = idx == breadcrumbSegments.lastIndex
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    fontWeight = if (isLeaf) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isLeaf) ResolveColors.TextPrimary else ResolveColors.CoralRed,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(3.dp))
                                        .clickable { currentFolderPath = path }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                                if (!isLeaf) {
                                    Text(">", fontSize = 11.sp, color = ResolveColors.TextMuted)
                                }
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        if (showSearchBar) {
                            ResolveTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = "Search projects...",
                                modifier = Modifier.width(155.dp)
                            )
                        }

                        // Thumbnail Size Slider (active in Grid View)
                        if (isGridView) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PhotoSizeSelectSmall,
                                    contentDescription = "Thumbnail Scale",
                                    tint = ResolveColors.TextMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                                Slider(
                                    value = thumbScale,
                                    onValueChange = { thumbScale = it.coerceIn(0.75f, 1.55f) },
                                    valueRange = 0.75f..1.55f,
                                    modifier = Modifier.width(78.dp).height(20.dp),
                                    colors = SliderDefaults.colors(
                                        thumbColor = ResolveColors.TextPrimary,
                                        activeTrackColor = ResolveColors.CoralRed,
                                        inactiveTrackColor = ResolveColors.SubtleBorder
                                    )
                                )
                            }
                        }

                        // Sort Dropdown (Name, Date Modified, Frame Rate, Format)
                        Box {
                            Row(
                                modifier = Modifier
                                    .height(24.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(ResolveColors.SubToolbarBg)
                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                    .clickable { sortMenuOpen = true }
                                    .padding(horizontal = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Sort: $sortField ${if (sortAscending) "↑" else "↓"}",
                                    fontSize = 10.sp,
                                    color = ResolveColors.TextSecondary
                                )
                                Icon(
                                    imageVector = Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = ResolveColors.TextMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                listOf("Name", "Date Modified", "Frame Rate", "Format").forEach { field ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (sortField == field) "✓ $field" else "   $field",
                                                fontSize = 11.sp,
                                                color = ResolveColors.TextPrimary
                                            )
                                        },
                                        onClick = {
                                            sortMenuOpen = false
                                            if (sortField == field) {
                                                sortAscending = !sortAscending
                                            } else {
                                                sortField = field
                                                sortAscending = field == "Name"
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        // Info (i) Metadata Drawer Toggle
                        ResolvePlainTooltip(tooltip = "Project Info & Metadata (i)") {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "Project Metadata Info",
                                tint = if (infoTargetProjectId != null) ResolveColors.CoralRed else ResolveColors.TextMuted,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable {
                                        infoTargetProjectId = if (infoTargetProjectId != null) null else selectedProjectId
                                    }
                            )
                        }

                        Icon(
                            imageVector = Icons.Default.GridView,
                            contentDescription = "Thumbnail Grid View",
                            tint = if (isGridView) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { isGridView = true }
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ViewList,
                            contentDescription = "List View",
                            tint = if (!isGridView) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { isGridView = false }
                        )
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search Projects",
                            tint = if (showSearchBar) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable {
                                    showSearchBar = !showSearchBar
                                    if (!showSearchBar) searchQuery = ""
                                }
                        )
                    }
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    // Inline New Folder Creation Bar
                    if (showNewFolderInline) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ResolveColors.SubToolbarBg)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = null, tint = ResolveColors.CoralRed, modifier = Modifier.size(16.dp))
                            Text("New Folder Name:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                            ResolveTextField(
                                value = newFolderName,
                                onValueChange = { newFolderName = it },
                                placeholder = "Client Commercials",
                                modifier = Modifier.width(220.dp)
                            )
                            ResolvePillButton(
                                text = "Create Folder",
                                isPrimaryAccent = true,
                                enabled = newFolderName.isNotBlank(),
                                onClick = {
                                    val clean = newFolderName.trim().replace('/', '_')
                                    val full = "$currentFolderPath/$clean"
                                    persistFolderAdded(full)
                                    newFolderName = ""
                                    showNewFolderInline = false
                                }
                            )
                            ResolvePillButton(
                                text = "Cancel",
                                onClick = {
                                    newFolderName = ""
                                    showNewFolderInline = false
                                }
                            )
                        }
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    // Inline Rename Project / Folder Bar
                    if (renameProjectId != null || renameFolderPath != null) {
                        val isRenamingFolder = renameFolderPath != null
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ResolveColors.SubToolbarBg)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                tint = ResolveColors.CoralRed,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isRenamingFolder) "Rename Folder:" else "Rename Project:",
                                fontSize = 11.sp,
                                color = ResolveColors.TextSecondary
                            )
                            ResolveTextField(
                                value = renameDraftName,
                                onValueChange = { renameDraftName = it },
                                placeholder = if (isRenamingFolder) "Folder Name" else "Project Name",
                                modifier = Modifier.width(240.dp)
                            )
                            ResolvePillButton(
                                text = "Rename",
                                isPrimaryAccent = true,
                                enabled = renameDraftName.isNotBlank(),
                                onClick = {
                                    val projId = renameProjectId
                                    val folderP = renameFolderPath
                                    if (projId != null) {
                                        renameProjectById(projId, renameDraftName)
                                    } else if (folderP != null) {
                                        renameFolderByPath(folderP, renameDraftName)
                                    }
                                    renameProjectId = null
                                    renameFolderPath = null
                                    renameDraftName = ""
                                }
                            )
                            ResolvePillButton(
                                text = "Cancel",
                                onClick = {
                                    renameProjectId = null
                                    renameFolderPath = null
                                    renameDraftName = ""
                                }
                            )
                        }
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    // Projects Grid or List Content
                    val cardWidth = (186f * thumbScale).dp
                    val cardHeight = (106f * thumbScale).dp
                    val selectedProjForBgMenu = state.projects.firstOrNull { it.id == selectedProjectId }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (
                                            event.type == PointerEventType.Press &&
                                            event.buttons.isSecondaryPressed &&
                                            event.changes.none { it.isConsumed }
                                        ) {
                                            val ch = event.changes.firstOrNull() ?: continue
                                            ch.consume()
                                            bgMenuOffset = ch.position
                                            bgMenuOpen = true
                                        }
                                    }
                                }
                            }
                            .padding(18.dp)
                    ) {
                        if (isGridView) {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = cardWidth),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                item(key = "__new_project_card__") {
                                    NewProjectStarterCard(
                                        cardWidth = cardWidth,
                                        cardHeight = cardHeight,
                                        onClick = {
                                            controller.updateUi { it.copy(showCreateProjectDialog = true) }
                                        }
                                    )
                                }

                                itemsIndexed(
                                    items = childSubfolders,
                                    key = { idx, folderPath -> "folder_${idx}_$folderPath" }
                                ) { _, folderPath ->
                                    val folderTitle = folderPath.substringAfterLast('/')
                                    val countInFolder = state.projects.count {
                                        it.databaseTab == activeDbTab &&
                                            (normalizeProjectFolder(it.folderPath) == folderPath ||
                                                normalizeProjectFolder(it.folderPath).startsWith("$folderPath/"))
                                    }
                                    ProjectFolderTileCard(
                                        folderName = folderTitle,
                                        projectCount = countInFolder,
                                        cardWidth = cardWidth,
                                        cardHeight = cardHeight,
                                        onOpenFolder = { currentFolderPath = folderPath },
                                        onNewSubfolder = {
                                            currentFolderPath = folderPath
                                            showNewFolderInline = true
                                        },
                                        onRenameFolder = {
                                            renameProjectId = null
                                            renameFolderPath = folderPath
                                            renameDraftName = folderTitle
                                        },
                                        onDeleteFolder = { deleteFolderByPath(folderPath) }
                                    )
                                }

                                itemsIndexed(
                                    items = filteredProjects,
                                    key = { idx, proj -> "${idx}_${proj.id}" }
                                ) { _, proj ->
                                    ProjectGridCard(
                                        project = proj,
                                        cardWidth = cardWidth,
                                        cardHeight = cardHeight,
                                        isSelected = selectedProjectId == proj.id,
                                        isCurrentlyOpen = state.activeProjectId == proj.id,
                                        onSelect = { selectedProjectId = proj.id },
                                        onOpen = {
                                            controller.openProject(proj.id)
                                            controller.updateUi { it.copy(showProjectManager = false) }
                                        },
                                        onRename = {
                                            renameFolderPath = null
                                            renameProjectId = proj.id
                                            renameDraftName = proj.name
                                        },
                                        onOpenInfo = { infoTargetProjectId = proj.id },
                                        onCloseActiveProject = { closeActiveProjectAction(proj) },
                                        onExportDrp = { controller.requestExportDrpProject(proj.id) },
                                        onExportDra = { controller.requestExportProjectArchiveDra(proj.id) },
                                        onImportDrp = { controller.requestImportDrpProject() },
                                        onRestoreDra = { controller.requestImportInterchange("dra") },
                                        onCreateBackup = { controller.createTimelineBackup() },
                                        onRestoreBackup = { backupId -> controller.restoreTimelineBackup(backupId) },
                                        onBlockedDeleteActive = {
                                            controller.updateUi {
                                                it.copy(statusBannerMessage = "Cannot delete currently open project")
                                            }
                                        },
                                        onDelete = { deleteProjectAction(proj) }
                                    )
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(26.dp)
                                        .background(ResolveColors.PanelHeaderBg, RoundedCornerShape(3.dp))
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Name", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.weight(1.6f))
                                    Text("Format", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.weight(1f))
                                    Text("FPS", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(64.dp))
                                    Text("Timelines", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(68.dp))
                                    Text("Modified", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(116.dp))
                                    Spacer(Modifier.width(24.dp))
                                }

                                childSubfolders.forEach { folderPath ->
                                    val folderTitle = folderPath.substringAfterLast('/')
                                    var folderRowMenuOpen by remember(folderPath) { mutableStateOf(false) }
                                    var folderRowMenuOffset by remember(folderPath) { mutableStateOf(Offset.Zero) }
                                    Box {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(30.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(ResolveColors.SubToolbarBg)
                                                .desktopContextMenu { offset ->
                                                    folderRowMenuOffset = offset
                                                    folderRowMenuOpen = true
                                                }
                                                .clickable { currentFolderPath = folderPath }
                                                .padding(horizontal = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Default.Folder, contentDescription = null, tint = ResolveColors.CoralRed, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(folderTitle, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                                        }
                                        ResolveCursorContextMenu(
                                            expanded = folderRowMenuOpen,
                                            cursorOffsetPx = folderRowMenuOffset,
                                            onDismissRequest = { folderRowMenuOpen = false },
                                            items = listOf(
                                                ResolveContextMenuEntry(
                                                    label = "Open Folder",
                                                    onClick = { currentFolderPath = folderPath }
                                                ),
                                                ResolveContextMenuEntry(
                                                    label = "New Folder",
                                                    onClick = {
                                                        currentFolderPath = folderPath
                                                        showNewFolderInline = true
                                                    }
                                                ),
                                                ResolveContextMenuEntry(
                                                    label = "Rename",
                                                    isDividerAfter = true,
                                                    onClick = {
                                                        renameProjectId = null
                                                        renameFolderPath = folderPath
                                                        renameDraftName = folderTitle
                                                    }
                                                ),
                                                ResolveContextMenuEntry(
                                                    label = "Delete Folder",
                                                    onClick = { deleteFolderByPath(folderPath) }
                                                )
                                            )
                                        )
                                    }
                                }

                                filteredProjects.forEach { proj ->
                                    val selected = selectedProjectId == proj.id
                                    val isOpen = proj.id == state.activeProjectId
                                    val dateText = remember(proj.modifiedAtEpochMs) {
                                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(proj.modifiedAtEpochMs))
                                    }
                                    var rowMenuOpen by remember(proj.id) { mutableStateOf(false) }
                                    var rowMenuOffset by remember(proj.id) { mutableStateOf(Offset.Zero) }
                                    Box {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(32.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (selected) ResolveColors.ElevatedCardBg else ResolveColors.PanelBodyBg)
                                                .border(
                                                    width = if (selected || isOpen) 1.dp else 0.dp,
                                                    color = if (selected || isOpen) ResolveColors.CoralRed else Color.Transparent,
                                                    shape = RoundedCornerShape(4.dp)
                                                )
                                                .desktopContextMenu { offset ->
                                                    selectedProjectId = proj.id
                                                    rowMenuOffset = offset
                                                    rowMenuOpen = true
                                                }
                                                .clickable {
                                                    if (selected) {
                                                        controller.openProject(proj.id)
                                                        controller.updateUi { it.copy(showProjectManager = false) }
                                                    } else {
                                                        selectedProjectId = proj.id
                                                    }
                                                }
                                                .padding(horizontal = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1.6f),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = proj.name,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = ResolveColors.TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (isOpen) {
                                                    Box(
                                                        modifier = Modifier
                                                            .background(ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                                    ) {
                                                        Text("ACTIVE", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                    }
                                                }
                                            }
                                            Text(
                                                text = "${proj.settings.timelineResolutionWidth}x${proj.settings.timelineResolutionHeight}",
                                                fontSize = 11.sp,
                                                color = ResolveColors.TextSecondary,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = "${formatFpsLabel(proj.settings.timelineFrameRate)}p",
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = ResolveColors.TextSecondary,
                                                modifier = Modifier.width(64.dp)
                                            )
                                            Text(
                                                text = "${proj.timelines.size}",
                                                fontSize = 11.sp,
                                                color = ResolveColors.TextSecondary,
                                                modifier = Modifier.width(68.dp)
                                            )
                                            Text(
                                                text = dateText,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = ResolveColors.TextMuted,
                                                modifier = Modifier.width(116.dp)
                                            )
                                            Icon(
                                                imageVector = Icons.Default.Info,
                                                contentDescription = "Info",
                                                tint = ResolveColors.TextMuted,
                                                modifier = Modifier
                                                    .size(15.dp)
                                                    .clickable { infoTargetProjectId = proj.id }
                                            )
                                        }
                                        ResolveCursorContextMenu(
                                            expanded = rowMenuOpen,
                                            cursorOffsetPx = rowMenuOffset,
                                            onDismissRequest = { rowMenuOpen = false },
                                            items = buildProjectContextMenuItems(
                                                project = proj,
                                                isCurrentlyOpen = isOpen,
                                                onOpen = {
                                                    controller.openProject(proj.id)
                                                    controller.updateUi { it.copy(showProjectManager = false) }
                                                },
                                                onRename = {
                                                    renameFolderPath = null
                                                    renameProjectId = proj.id
                                                    renameDraftName = proj.name
                                                },
                                                onOpenInfo = { infoTargetProjectId = proj.id },
                                                onCloseActiveProject = { closeActiveProjectAction(proj) },
                                                onExportDrp = { controller.requestExportDrpProject(proj.id) },
                                                onExportDra = { controller.requestExportProjectArchiveDra(proj.id) },
                                                onImportDrp = { controller.requestImportDrpProject() },
                                                onRestoreDra = { controller.requestImportInterchange("dra") },
                                                onCreateBackup = { controller.createTimelineBackup() },
                                                onRestoreBackup = { backupId -> controller.restoreTimelineBackup(backupId) },
                                                onBlockedDeleteActive = {
                                                    controller.updateUi {
                                                        it.copy(statusBannerMessage = "Cannot delete currently open project")
                                                    }
                                                },
                                                onDelete = { deleteProjectAction(proj) }
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        // Cursor-anchored Background Context Menu (`New Project`, `New Folder`, `Rename`, `Import Project (.drp)...`, `Restore Project Archive (.dra)...`)
                        ResolveCursorContextMenu(
                            expanded = bgMenuOpen,
                            cursorOffsetPx = bgMenuOffset,
                            onDismissRequest = { bgMenuOpen = false },
                            items = listOf(
                                ResolveContextMenuEntry(
                                    label = "New Project",
                                    onClick = { controller.updateUi { it.copy(showCreateProjectDialog = true) } }
                                ),
                                ResolveContextMenuEntry(
                                    label = "New Folder",
                                    onClick = { showNewFolderInline = true }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Rename",
                                    enabled = selectedProjForBgMenu != null,
                                    isDividerAfter = true,
                                    onClick = {
                                        selectedProjForBgMenu?.let { sel ->
                                            renameFolderPath = null
                                            renameProjectId = sel.id
                                            renameDraftName = sel.name
                                        }
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Import Project (.drp)...",
                                    onClick = { controller.requestImportDrpProject() }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Restore Project Archive (.dra)...",
                                    onClick = { controller.requestImportInterchange("dra") }
                                )
                            )
                        )
                    }

                    // Bottom Action Bar: [Export .drp] [Export .dra] [Import] [Backup] | [New Folder] [New Project] [Open]
                    val activeSelectedProj = state.projects.firstOrNull { it.id == selectedProjectId } ?: state.activeProject
                    val isActiveSelected = selectedProjectId == state.activeProjectId
                    var restoreMenuOpen by remember { mutableStateOf(false) }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ResolvePillButton(
                            text = "Export .drp",
                            onClick = { controller.requestExportDrpProject(selectedProjectId) }
                        )
                        ResolvePillButton(
                            text = "Export .dra Archive",
                            onClick = { controller.requestExportProjectArchiveDra(selectedProjectId) }
                        )
                        ResolvePillButton(
                            text = "Import",
                            onClick = { controller.requestImportDrpProject() }
                        )
                        ResolvePillButton(
                            text = "Create Backup",
                            enabled = isActiveSelected,
                            onClick = { if (isActiveSelected) controller.createTimelineBackup() }
                        )
                        Box {
                            ResolvePillButton(
                                text = "Restore Backup (${activeSelectedProj.timelineBackups.size})",
                                enabled = isActiveSelected && activeSelectedProj.timelineBackups.isNotEmpty(),
                                onClick = { if (isActiveSelected) restoreMenuOpen = true }
                            )
                            DropdownMenu(
                                expanded = restoreMenuOpen && isActiveSelected,
                                onDismissRequest = { restoreMenuOpen = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                activeSelectedProj.timelineBackups.reversed().forEach { b ->
                                    val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(b.createdAtEpochMs))
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "${b.timeline.name} @ $stamp",
                                                fontSize = 11.sp,
                                                color = ResolveColors.TextPrimary
                                            )
                                        },
                                        onClick = {
                                            restoreMenuOpen = false
                                            if (isActiveSelected) {
                                                controller.restoreTimelineBackup(b.id)
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        ResolvePillButton(
                            text = "New Folder",
                            onClick = { showNewFolderInline = !showNewFolderInline }
                        )
                        ResolvePillButton(
                            text = "New Project",
                            onClick = { controller.updateUi { it.copy(showCreateProjectDialog = true) } }
                        )
                        ResolvePillButton(
                            text = "Open",
                            isPrimaryAccent = true,
                            onClick = {
                                controller.openProject(selectedProjectId)
                                controller.updateUi { it.copy(showProjectManager = false) }
                            }
                        )
                    }
                }

                // Inline Metadata Inspector Drawer `(i)`
                if (infoProject != null) {
                    var draftNotes by remember(infoProject.id) { mutableStateOf(infoProject.notes) }
                    var draftFolder by remember(infoProject.id) { mutableStateOf(normalizeProjectFolder(infoProject.folderPath)) }

                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    Column(
                        modifier = Modifier
                            .width(260.dp)
                            .fillMaxHeight()
                            .background(Color(0xFF1A1B1E))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Project Metadata",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Info",
                                tint = ResolveColors.TextMuted,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable { infoTargetProjectId = null }
                            )
                        }
                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                        Text(infoProject.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ResolveColors.CoralRed)
                        Text(
                            text = "Format: ${infoProject.settings.timelineResolutionWidth}x${infoProject.settings.timelineResolutionHeight} @ ${formatFpsLabel(infoProject.settings.timelineFrameRate)} fps",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextSecondary
                        )
                        Text(
                            text = "Media: ${infoProject.mediaPool.size} clips • Timelines: ${infoProject.timelines.size} • Backups: ${infoProject.timelineBackups.size}",
                            fontSize = 10.sp,
                            color = ResolveColors.TextMuted
                        )

                        Text("Folder Path", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(
                            value = draftFolder,
                            onValueChange = { draftFolder = it },
                            placeholder = "Projects/Client",
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text("Project Notes", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(
                            value = draftNotes,
                            onValueChange = { draftNotes = it },
                            placeholder = "Add editorial / colorists notes...",
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.weight(1f))
                        ResolvePillButton(
                            text = "Save Metadata",
                            isPrimaryAccent = true,
                            onClick = {
                                updateProjectMetadata(infoProject.id, draftNotes, draftFolder)
                                infoTargetProjectId = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

/**
 * Builds right-click / overflow context menu entries for a project tile or row in the Project Manager.
 *
 * 【日本語】プロジェクトマネージャー内のプロジェクトカード／行に対する右クリックメニュー項目を構築します。
 */
internal fun buildProjectContextMenuItems(
    project: ResolveProject,
    isCurrentlyOpen: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onOpenInfo: () -> Unit,
    onCloseActiveProject: () -> Unit,
    onExportDrp: () -> Unit,
    onExportDra: () -> Unit,
    onImportDrp: () -> Unit,
    onRestoreDra: () -> Unit,
    onCreateBackup: () -> Unit,
    onRestoreBackup: (String) -> Unit,
    onBlockedDeleteActive: () -> Unit,
    onDelete: () -> Unit
): List<ResolveContextMenuEntry> = buildList {
    add(ResolveContextMenuEntry(label = "Open Project", onClick = onOpen))
    add(ResolveContextMenuEntry(label = "Rename", onClick = onRename))
    add(
        ResolveContextMenuEntry(
            label = "Project Info & Notes...",
            isDividerAfter = !isCurrentlyOpen,
            onClick = onOpenInfo
        )
    )
    if (isCurrentlyOpen) {
        add(
            ResolveContextMenuEntry(
                label = "Close Project",
                isDividerAfter = true,
                onClick = onCloseActiveProject
            )
        )
    }
    add(ResolveContextMenuEntry(label = "Export Project (.drp)...", onClick = onExportDrp))
    add(ResolveContextMenuEntry(label = "Export Project Archive (.dra)...", onClick = onExportDra))
    add(ResolveContextMenuEntry(label = "Import Project (.drp)...", onClick = onImportDrp))
    add(
        ResolveContextMenuEntry(
            label = "Restore Project Archive (.dra)...",
            isDividerAfter = true,
            onClick = onRestoreDra
        )
    )
    if (isCurrentlyOpen) {
        val latestBackup = project.timelineBackups.lastOrNull()
        add(
            ResolveContextMenuEntry(
                label = "Create Backup",
                isDividerAfter = latestBackup == null,
                onClick = onCreateBackup
            )
        )
        if (latestBackup != null) {
            add(
                ResolveContextMenuEntry(
                    label = "Restore Latest Backup (${latestBackup.timeline.name})",
                    isDividerAfter = true,
                    onClick = { onRestoreBackup(latestBackup.id) }
                )
            )
        }
    }
    add(
        ResolveContextMenuEntry(
            label = if (isCurrentlyOpen) "Delete Project (Cannot delete currently open project)" else "Delete Project",
            enabled = !isCurrentlyOpen,
            onClick = {
                if (isCurrentlyOpen) onBlockedDeleteActive() else onDelete()
            }
        )
    )
}
