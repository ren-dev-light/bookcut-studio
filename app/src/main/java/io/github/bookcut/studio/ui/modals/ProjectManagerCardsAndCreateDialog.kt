/**
 * Project Manager tile cards (folders, starter tile, project preview cards) and New Project dialog.
 *
 * Renders interactive folder tiles, the "Untitled Project" quick-create card, live-thumbnail project
 * grid cards with hover/selection chrome and context menus, plus [CreateNewProjectDialog] for configuring
 * initial resolution and frame rate when creating a new BookCut Studio project.
 *
 * 【日本語】
 * プロジェクトマネージャー用の各種タイルカード（フォルダ、新規作成スターター、プロジェクトカード）および新規プロジェクト作成ダイアログ。
 * フォルダタイル、ワンクリック新規プロジェクトカード、プレビューサムネイル・右クリックメニューを備えたプロジェクトグリッドカード、
 * および初期解像度・フレームレートを指定して新規プロジェクトを生成する [CreateNewProjectDialog] を実装します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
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
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.core.ui.desktopContextMenu
import io.github.bookcut.studio.engine.media.RealMediaDecoder

/**
 * Interactive folder tile card rendered in the Project Manager grid, supporting double-click navigation and context actions.
 *
 * 【日本語】プロジェクトマネージャーのグリッド内に表示される、ダブルクリック展開および右クリック操作対応のフォルダタイル。
 */
@Composable
internal fun ProjectFolderTileCard(
    folderName: String,
    projectCount: Int,
    cardWidth: androidx.compose.ui.unit.Dp,
    cardHeight: androidx.compose.ui.unit.Dp,
    onOpenFolder: () -> Unit,
    onNewSubfolder: () -> Unit = {},
    onRenameFolder: () -> Unit = {},
    onDeleteFolder: () -> Unit = {}
) {
    var showMenu by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(Offset.Zero) }

    Box {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(cardWidth)
                .desktopContextMenu { offset ->
                    menuOffset = offset
                    showMenu = true
                }
                .clickable(onClick = onOpenFolder)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(cardHeight)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF25262C))
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = folderName,
                        tint = Color(0xFFD99B38),
                        modifier = Modifier.size(38.dp)
                    )
                    Text(
                        text = "$projectCount project(s)",
                        fontSize = 9.sp,
                        color = ResolveColors.TextMuted
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = folderName,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        ResolveCursorContextMenu(
            expanded = showMenu,
            cursorOffsetPx = menuOffset,
            onDismissRequest = { showMenu = false },
            items = listOf(
                ResolveContextMenuEntry(label = "Open Folder", onClick = onOpenFolder),
                ResolveContextMenuEntry(label = "New Folder", onClick = onNewSubfolder),
                ResolveContextMenuEntry(label = "Rename", isDividerAfter = true, onClick = onRenameFolder),
                ResolveContextMenuEntry(label = "Delete Folder", onClick = onDeleteFolder)
            )
        )
    }
}

/**
 * Quick-action starter card in the Project Manager grid that opens [CreateNewProjectDialog].
 *
 * 【日本語】クリックで新規プロジェクト作成ダイアログ [CreateNewProjectDialog] を開くスターターカード。
 */
@Composable
internal fun NewProjectStarterCard(
    cardWidth: androidx.compose.ui.unit.Dp,
    cardHeight: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(cardWidth)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(cardHeight)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF28292E))
                .border(1.5.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF35373E)),
                contentAlignment = Alignment.Center
            ) {
                ResolveLogoEmblem(modifier = Modifier.size(28.dp), monochrome = true)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF6B6D75)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = Color(0xFF1F2024),
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "New Project",
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextPrimary
        )
    }
}

/**
 * Visual project preview card displaying timeline count, resolution/FPS badge, open indicator, and context menu triggers.
 *
 * 【日本語】タイムライン数、解像度・FPSバッジ、編集中インジケーター、右クリックメニューを備えたプロジェクトプレビューカード。
 */
@Composable
internal fun ProjectGridCard(
    project: ResolveProject,
    cardWidth: androidx.compose.ui.unit.Dp,
    cardHeight: androidx.compose.ui.unit.Dp,
    isSelected: Boolean,
    isCurrentlyOpen: Boolean,
    onSelect: () -> Unit,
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
) {
    var showMenu by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(Offset.Zero) }
    val previewItem = remember(project.mediaPool) {
        project.mediaPool.firstOrNull {
            it.type == MediaItemType.VIDEO ||
                it.type == MediaItemType.VIDEO_ONLY ||
                it.type == MediaItemType.STILL_IMAGE ||
                it.type == MediaItemType.RAW_PHOTO
        } ?: project.mediaPool.firstOrNull()
    }
    val bmp = RealMediaDecoder.rememberMediaThumbnailBitmap(
        item = previewItem,
        frameIndex = 0L,
        width = 200,
        height = 112
    )

    Box {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(cardWidth)
                .desktopContextMenu { offset ->
                    onSelect()
                    menuOffset = offset
                    showMenu = true
                }
                .clickable {
                    if (isSelected) onOpen() else onSelect()
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(cardHeight)
                    .clip(RoundedCornerShape(4.dp))
                    .background(ResolveColors.ViewerSurround)
                    .border(
                        width = if (isSelected || isCurrentlyOpen) 1.5.dp else 1.dp,
                        color = if (isSelected || isCurrentlyOpen) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                        shape = RoundedCornerShape(4.dp)
                    )
            ) {
                Image(
                    bitmap = bmp,
                    contentDescription = project.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (isCurrentlyOpen) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .background(ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Active Project",
                            tint = Color.White,
                            modifier = Modifier.size(10.dp)
                        )
                        Text(
                            text = "ACTIVE",
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }

                // Inline (i) Info trigger on card top-right
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color(0xAA000000))
                        .clickable(onClick = onOpenInfo),
                    contentAlignment = Alignment.Center
                ) {
                    Text("i", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, color = Color.White)
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(Color(0xAA000000), RoundedCornerShape(3.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${project.settings.timelineResolutionWidth}x${project.settings.timelineResolutionHeight} • ${formatFpsLabel(project.settings.timelineFrameRate)}p",
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextSecondary
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = project.name,
                fontSize = 11.sp,
                fontWeight = if (isCurrentlyOpen) FontWeight.SemiBold else FontWeight.Normal,
                color = ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        ResolveCursorContextMenu(
            expanded = showMenu,
            cursorOffsetPx = menuOffset,
            onDismissRequest = { showMenu = false },
            items = buildProjectContextMenuItems(
                project = project,
                isCurrentlyOpen = isCurrentlyOpen,
                onOpen = onOpen,
                onRename = onRename,
                onOpenInfo = onOpenInfo,
                onCloseActiveProject = onCloseActiveProject,
                onExportDrp = onExportDrp,
                onExportDra = onExportDra,
                onImportDrp = onImportDrp,
                onRestoreDra = onRestoreDra,
                onCreateBackup = onCreateBackup,
                onRestoreBackup = onRestoreBackup,
                onBlockedDeleteActive = onBlockedDeleteActive,
                onDelete = onDelete
            )
        )
    }
}

// ============================================================================
// 2. CREATE NEW PROJECT DIALOG / 新規プロジェクト作成ダイアログ
// ============================================================================

/**
 * Modal dialog for creating a new BookCut Studio project with a validated name, resolution preset, and frame rate.
 *
 * 【日本語】プロジェクト名、解像度プリセット、フレームレートを指定して新規プロジェクトを作成するモーダルダイアログ。
 */
@Composable
fun CreateNewProjectDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    var projectName by remember { mutableStateOf("New Project ${state.projects.size + 1}") }
    val presetLocations = remember {
        listOf(
            "/storage/emulated/0/Movies/BookCut Studio Media",
            "/storage/emulated/0/DCIM/Camera",
            "/storage/emulated/0/Documents/BookCut Cache"
        )
    }
    var mediaLocation by remember { mutableStateOf(state.activeProject.settings.projectMediaLocation) }
    var showLocationHelp by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showCreateProjectDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF232429))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "Create New Project",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Name",
                        fontSize = 12.sp,
                        color = ResolveColors.TextMuted,
                        modifier = Modifier.width(105.dp)
                    )
                    ResolveTextField(
                        value = projectName,
                        onValueChange = { projectName = it },
                        placeholder = "Untitled Project",
                        modifier = Modifier.width(240.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Media Location",
                        fontSize = 12.sp,
                        color = ResolveColors.TextMuted,
                        modifier = Modifier.width(95.dp)
                    )
                    ResolveTextField(
                        value = mediaLocation,
                        onValueChange = { mediaLocation = it },
                        modifier = Modifier.weight(1f)
                    )
                    ResolvePillButton(
                        text = "Change Location",
                        onClick = {
                            val nextIdx = (presetLocations.indexOf(mediaLocation) + 1) % presetLocations.size
                            mediaLocation = presetLocations[nextIdx]
                        }
                    )
                }

                if (showLocationHelp) {
                    Text(
                        text = "Media Location specifies where Render Cache, Gallery Stills, and Proxy Media are stored for this project.",
                        fontSize = 10.sp,
                        color = ResolveColors.TextSecondary
                    )
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .border(1.dp, ResolveColors.SubtleBorder, CircleShape)
                            .clickable { showLocationHelp = !showLocationHelp },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("?", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                    }
                    Spacer(Modifier.weight(1f))
                    ResolvePillButton(
                        text = "Cancel",
                        onClick = { controller.updateUi { it.copy(showCreateProjectDialog = false) } },
                        modifier = Modifier.width(110.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    ResolvePillButton(
                        text = "Create",
                        isPrimaryAccent = true,
                        enabled = projectName.isNotBlank(),
                        onClick = {
                            controller.createNewProject(
                                name = projectName.trim(),
                                mediaLocation = mediaLocation.trim()
                            )
                            controller.updateUi {
                                it.copy(
                                    showCreateProjectDialog = false,
                                    showProjectManager = false
                                )
                            }
                        },
                        modifier = Modifier.width(110.dp)
                    )
                }
            }
        }
    }
}
