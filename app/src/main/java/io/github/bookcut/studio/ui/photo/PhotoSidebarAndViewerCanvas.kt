/**
 * Photo Lab Left Sidebar (Library/LUTs/Presets) & Zoomable Split/5-Up Comparison Viewer (`ui.photo`).
 *
 * Implements `PhotoLeftSidebar` (Albums, Smart Filters, Camera RAW profiles, 3D LUT browser, and one-click
 * Look Presets), `PhotoCenterViewerAndHud` (pan/zoom `graphicsLayer`, `Fit / 50% / 100% / 200%` zoom bar,
 * highlight/shadow clipping zebras, and tool mode pills), and `PhotoSplitCompareCanvas` supporting Before/After
 * wipe split, 2-Up side-by-side compare, and interactive 5-Up Candidate Culling / Version Comparison layouts.
 *
 * 日本語 (Japanese):
 * BookCut Studio フォトラボ左サイドバー（アルバム／LUT／プリセット）および分割・5画面比較ビューア (`ui.photo`)。
 * アルバム・スマートフィルタ・3D LUT・ルックプリセットを備える `PhotoLeftSidebar`、ホイールズームやパン移動・
 * 白飛び／黒潰れクリッピング警告表示を備えた `PhotoCenterViewerAndHud`、ならびにBefore/Afterワイプ分割・2画面比較・
 * 5画面候補セレクト比較 (`5-Up Compare`) を描画する `PhotoSplitCompareCanvas` を提供します。
 */
package io.github.bookcut.studio.ui.photo

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Photo Lab left drawer browsing Photo Albums, Smart Culling collections, 3D LUTs, and one-click Look Presets.
 * 日本語: フォトアルバム・スマートコレクション・3D LUT・ワンクリック現像プリセットを管理する左サイドバー。
 */
@Composable
internal fun PhotoLeftSidebar(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    drawerMode: String,
    photoMediaItems: List<MediaPoolItem>,
    selectedPhotoIds: Set<String>,
    primarySelectedPhotoId: String?,
    activeAlbum: PhotoAlbum?,
    onSelectPhotoWithMods: (MediaPoolItem, Boolean, Boolean) -> Unit,
    onMiddleClickGradeCopy: (MediaPoolItem) -> Unit,
    onApplyPhotoEffect: (PhotoEffectCatalogEntry) -> Unit,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var effectsTab by remember { mutableStateOf("Photos") }
    var favoritesSet by remember { mutableStateOf(setOf("cine_focus", "film_look_creator", "halation", "vignette")) }
    var renamingAlbum by remember { mutableStateOf<PhotoAlbum?>(null) }
    var renameAlbumDraft by remember { mutableStateOf("") }
    var emptyAlbumsMenuOpen by remember { mutableStateOf(false) }
    var emptyAlbumsMenuOffset by remember { mutableStateOf(Offset.Zero) }

    fun buildAlbumContextMenuEntries(album: PhotoAlbum): List<ResolveContextMenuEntry> {
        return listOf(
            ResolveContextMenuEntry(
                label = "Create New Photo Album...",
                isDividerAfter = true,
                onClick = { controller.updateUi { it.copy(showNewPhotoAlbumDialog = true) } }
            ),
            ResolveContextMenuEntry(
                label = "Rename Album...",
                onClick = {
                    renameAlbumDraft = album.name
                    renamingAlbum = album
                }
            ),
            ResolveContextMenuEntry(
                label = "Delete Album",
                enabled = project.photoAlbums.size > 1,
                isDividerAfter = true,
                onClick = {
                    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Deleted Photo Album '${album.name}'") { proj ->
                        val remaining = proj.photoAlbums.filterNot { it.id == album.id }
                        val nextActive = if (proj.activePhotoAlbumId == album.id) remaining.firstOrNull()?.id else proj.activePhotoAlbumId
                        proj.copy(
                            photoAlbums = remaining,
                            activePhotoAlbumId = nextActive,
                            mediaPool = proj.mediaPool.filterNot { it.type == MediaItemType.PHOTO_ALBUM && it.linkedPhotoAlbumId == album.id }
                        )
                    }
                }
            ),
            ResolveContextMenuEntry(
                label = "Quick Export Album...",
                onClick = {
                    controller.mutateProject {
                        it.copy(
                            activePhotoAlbumId = album.id,
                            photoDeliverSettings = it.photoDeliverSettings.copy(fileNamePrefix = album.name)
                        )
                    }
                    controller.updateUi { it.copy(showQuickExportDialog = true) }
                }
            )
        )
    }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        if (drawerMode == "Media Pool") {
            ResolvePanelHeader(
                title = "Master",
                subtitle = "Stills & Albums (${photoMediaItems.size})"
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.AddPhotoAlternate,
                        contentDescription = "Import Photos",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier
                            .size(15.dp)
                            .clickable { controller.requestImportMediaFromSystem() }
                    )
                    Icon(
                        imageVector = Icons.Default.CreateNewFolder,
                        contentDescription = "New Photo Album",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier
                            .size(15.dp)
                            .clickable { controller.updateUi { it.copy(showNewPhotoAlbumDialog = true) } }
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Photo Albums Sidebar Section (`project.photoAlbums`) with Cursor-Anchored Right-Click
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1A1B1F))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                val ch = ev.changes.firstOrNull()
                                if (ch != null && !ch.isConsumed) {
                                    ch.consume()
                                    emptyAlbumsMenuOffset = ch.position
                                    emptyAlbumsMenuOpen = true
                                }
                            }
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Collections, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Photo Albums (${project.photoAlbums.size})",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Create New Photo Album",
                            tint = ResolveColors.CoralRed,
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { controller.updateUi { it.copy(showNewPhotoAlbumDialog = true) } }
                        )
                    }
                    project.photoAlbums.forEach { album ->
                        val isActiveAlb = album.id == activeAlbum?.id
                        var albMenuOpen by remember { mutableStateOf(false) }
                        var albMenuOffset by remember { mutableStateOf(Offset.Zero) }
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isActiveAlb) ResolveColors.ElevatedCardBg else Color.Transparent)
                                    .desktopContextMenu { offset ->
                                        albMenuOffset = offset
                                        albMenuOpen = true
                                    }
                                    .clickable {
                                        controller.mutateProject {
                                            it.copy(
                                                activePhotoAlbumId = album.id,
                                                photoDeliverSettings = it.photoDeliverSettings.copy(fileNamePrefix = album.name)
                                            )
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PhotoAlbum,
                                    contentDescription = null,
                                    tint = if (isActiveAlb) ResolveColors.CoralRed else ResolveColors.TextMuted,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = album.name,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (isActiveAlb) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isActiveAlb) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${album.photoMediaIds.size}",
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextMuted
                                )
                            }

                            ResolveCursorContextMenu(
                                expanded = albMenuOpen,
                                cursorOffsetPx = albMenuOffset,
                                onDismissRequest = { albMenuOpen = false },
                                items = buildAlbumContextMenuEntries(album)
                            )
                        }
                    }
                }

                ResolveCursorContextMenu(
                    expanded = emptyAlbumsMenuOpen,
                    cursorOffsetPx = emptyAlbumsMenuOffset,
                    onDismissRequest = { emptyAlbumsMenuOpen = false },
                    items = listOf(
                        ResolveContextMenuEntry(
                            label = "Create New Photo Album...",
                            onClick = { controller.updateUi { it.copy(showNewPhotoAlbumDialog = true) } }
                        ),
                        ResolveContextMenuEntry(
                            label = "Quick Export Album...",
                            enabled = activeAlbum != null,
                            onClick = { controller.updateUi { it.copy(showQuickExportDialog = true) } }
                        )
                    )
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(photoMediaItems, key = { idx, p -> "${idx}_${p.id}" }) { _, item ->
                    val isSelected = item.id in selectedPhotoIds || item.id == primarySelectedPhotoId ||
                        (item.type == MediaItemType.PHOTO_ALBUM && item.linkedPhotoAlbumId == activeAlbum?.id)
                    val nativeAspect = (item.width.coerceAtLeast(1).toFloat() / item.height.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 2.8f)
                    val thumbW = if (nativeAspect >= 1f) 160 else (160f * nativeAspect).roundToInt().coerceAtLeast(48)
                    val thumbH = if (nativeAspect >= 1f) (160f / nativeAspect).roundToInt().coerceAtLeast(48) else 160
                    val thumb = RealMediaDecoder.rememberMediaThumbnailBitmap(
                        item = item,
                        frameIndex = 0L,
                        width = thumbW,
                        height = thumbH
                    )
                    var itemMenuOpen by remember { mutableStateOf(false) }
                    var itemMenuOffset by remember { mutableStateOf(Offset.Zero) }

                    Box {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .desktopContextMenu { offset ->
                                    if (item.type != MediaItemType.PHOTO_ALBUM && item.id !in selectedPhotoIds) {
                                        onSelectPhotoWithMods(item, false, false)
                                    }
                                    itemMenuOffset = offset
                                    itemMenuOpen = true
                                }
                                .then(
                                    if (item.type == MediaItemType.PHOTO_ALBUM) {
                                        Modifier.clickable {
                                            item.linkedPhotoAlbumId?.let { albId ->
                                                controller.mutateProject {
                                                    it.copy(
                                                        activePhotoAlbumId = albId,
                                                        photoDeliverSettings = it.photoDeliverSettings.copy(fileNamePrefix = item.name)
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        Modifier.photoThumbnailGestures(
                                            photo = item,
                                            onSelectWithMods = onSelectPhotoWithMods,
                                            onMiddleClickCopy = onMiddleClickGradeCopy
                                        )
                                    }
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(78.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color(0xFF101114))
                                    .border(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                        shape = RoundedCornerShape(3.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = item.name,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (item.type == MediaItemType.PHOTO_ALBUM && item.linkedPhotoAlbumId == activeAlbum?.id) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .size(16.dp)
                                            .background(ResolveColors.CoralRed),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(10.dp))
                                    }
                                }
                                if (item.type != MediaItemType.PHOTO_ALBUM) {
                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(3.dp),
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (item.photoCullState == PhotoCullState.PICK) {
                                            Icon(Icons.Default.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(10.dp))
                                        } else if (item.photoCullState == PhotoCullState.REJECT) {
                                            Icon(Icons.Default.Cancel, contentDescription = null, tint = ResolveColors.CoralRed, modifier = Modifier.size(10.dp))
                                        }
                                        if (item.photoRatingStars > 0) {
                                            Text("${item.photoRatingStars}★", fontSize = 8.sp, color = Color(0xFFF8CD1C))
                                        }
                                    }
                                    resolveClipColorOrNull(item.clipColor)?.let { swatch ->
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(4.dp)
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(swatch)
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(3.dp)
                                        .background(Color(0xBB000000), RoundedCornerShape(2.dp))
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = when (item.type) {
                                            MediaItemType.PHOTO_ALBUM -> "ALBUM"
                                            MediaItemType.RAW_PHOTO -> "RAW"
                                            else -> "STILL"
                                        },
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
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

                        val linkedAlbum = if (item.type == MediaItemType.PHOTO_ALBUM) {
                            project.photoAlbums.firstOrNull { it.id == item.linkedPhotoAlbumId }
                        } else null
                        ResolveCursorContextMenu(
                            expanded = itemMenuOpen,
                            cursorOffsetPx = itemMenuOffset,
                            onDismissRequest = { itemMenuOpen = false },
                            items = if (linkedAlbum != null) {
                                buildAlbumContextMenuEntries(linkedAlbum)
                            } else {
                                buildPhotoThumbnailContextMenuEntries(
                                    photo = item,
                                    state = state,
                                    activeAlbum = activeAlbum,
                                    onMiddleClickGradeCopy = onMiddleClickGradeCopy,
                                    controller = controller
                                )
                            }
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                listOf("Photos", "Favorites").forEach { tab ->
                    val selected = effectsTab == tab
                    Text(
                        text = tab,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                        modifier = Modifier.clickable { effectsTab = tab }
                    )
                }
                Spacer(Modifier.weight(1f))
                ResolveTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search",
                    modifier = Modifier.width(105.dp)
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            val visibleEffects = BuiltInPhotoEffectsCatalog.filter { fx ->
                (effectsTab == "Photos" || fx.effectId in favoritesSet) &&
                    (searchQuery.isBlank() || fx.displayName.contains(searchQuery, ignoreCase = true))
            }.groupBy { it.groupName }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                visibleEffects.forEach { (groupTitle, itemsInGroup) ->
                    item(key = "hdr_$groupTitle") {
                        Text(
                            text = groupTitle,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextSecondary,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                    }
                    itemsIndexed(itemsInGroup, key = { idx, p -> "${groupTitle}_${idx}_${p.effectId}" }) { _, entry ->
                        val isFav = entry.effectId in favoritesSet
                        var fxMenuOpen by remember { mutableStateOf(false) }
                        var fxMenuOffset by remember { mutableStateOf(Offset.Zero) }
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(ResolveColors.SubToolbarBg)
                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                    .desktopContextMenu { offset ->
                                        fxMenuOffset = offset
                                        fxMenuOpen = true
                                    }
                                    .clickable { onApplyPhotoEffect(entry) }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.BlurOn, contentDescription = null, tint = ResolveColors.TextSecondary, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(entry.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                                Icon(
                                    imageVector = if (isFav) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = "Favorite Effect",
                                    tint = if (isFav) Color(0xFFF8CD1C) else ResolveColors.TextMuted,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clickable {
                                            favoritesSet = if (isFav) favoritesSet - entry.effectId else favoritesSet + entry.effectId
                                        }
                                )
                            }
                            ResolveCursorContextMenu(
                                expanded = fxMenuOpen,
                                cursorOffsetPx = fxMenuOffset,
                                onDismissRequest = { fxMenuOpen = false },
                                items = listOf(
                                    ResolveContextMenuEntry(
                                        label = "Apply to Selected Photo",
                                        onClick = { onApplyPhotoEffect(entry) }
                                    ),
                                    ResolveContextMenuEntry(
                                        label = if (isFav) "Remove from Favorites" else "Add to Favorites",
                                        onClick = {
                                            favoritesSet = if (isFav) favoritesSet - entry.effectId else favoritesSet + entry.effectId
                                        }
                                    )
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    val targetAlbumRename = renamingAlbum
    if (targetAlbumRename != null) {
        Dialog(onDismissRequest = { renamingAlbum = null }) {
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(ResolveColors.PanelHeaderBg)
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Rename Photo Album",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
                ResolveTextField(
                    value = renameAlbumDraft,
                    onValueChange = { renameAlbumDraft = it },
                    placeholder = "Album Name",
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    ResolvePillButton(
                        text = "Cancel",
                        onClick = { renamingAlbum = null }
                    )
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Rename",
                        isPrimaryAccent = true,
                        onClick = {
                            val trimmed = renameAlbumDraft.trim()
                            if (trimmed.isNotEmpty()) {
                                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Renamed Album to '$trimmed'") { proj ->
                                    proj.copy(
                                        photoAlbums = proj.photoAlbums.map { a ->
                                            if (a.id == targetAlbumRename.id) a.copy(name = trimmed) else a
                                        },
                                        mediaPool = proj.mediaPool.map { mp ->
                                            if (mp.type == MediaItemType.PHOTO_ALBUM && mp.linkedPhotoAlbumId == targetAlbumRename.id) {
                                                mp.copy(name = trimmed)
                                            } else mp
                                        }
                                    )
                                }
                            }
                            renamingAlbum = null
                        }
                    )
                }
            }
        }
    }
}

// ============================================================================
// 3. CENTER PHOTO VIEWER (Zoom/Pan graphicsLayer, Interactive Crop/Tone/Mask, 2-Up SplitCompare, EXIF HUD)
// ============================================================================

/**
 * Zoomable/pannable central photo canvas hosting Single, Split-Wipe, 2-Up, and 5-Up Compare views plus highlight/shadow clipping indicators.
 * 日本語: ズーム／パン操作、白飛び／黒潰れ警告、単一・ワイプ分割・2画面・5画面比較表示を統合した中央フォトビューア。
 */
@Composable
internal fun PhotoCenterViewerAndHud(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    activeAlbum: PhotoAlbum?,
    selectedPhoto: MediaPoolItem?,
    activeVersion: PhotoGradeVersion,
    filteredPhotos: List<MediaPoolItem>,
    ungradedPixels: IntArray,
    gradedPixels: IntArray,
    evalW: Int,
    evalH: Int,
    showExifHud: Boolean,
    onToggleExifHud: () -> Unit,
    isSpacePressed: Boolean,
    onSelectPhotoWithMods: (MediaPoolItem, Boolean, Boolean) -> Unit,
    onMiddleClickGradeCopy: (MediaPoolItem) -> Unit,
    onMutateVersion: (String?, (PhotoGradeVersion) -> PhotoGradeVersion) -> Unit,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var splitWipeFraction by remember { mutableFloatStateOf(0.5f) }
    var splitTwoUpSideBySide by remember { mutableStateOf(true) }
    var splitBeforeAfterWipeOnActive by remember { mutableStateOf(true) }
    var referencePhotoId by remember(filteredPhotos, selectedPhoto?.id) {
        mutableStateOf(
            filteredPhotos.firstOrNull { it.id != selectedPhoto?.id }?.id
                ?: selectedPhoto?.id.orEmpty()
        )
    }
    var refDropdownOpen by remember { mutableStateOf(false) }
    var albumDropdownOpen by remember { mutableStateOf(false) }

    val safeZoom = state.photoViewerZoom.takeIf { it.isFinite() && it > 0.05f }?.coerceIn(0.20f, 8.0f) ?: 1.0f
    val safePanX = state.photoViewerPanX.takeIf { it.isFinite() }?.coerceIn(-2500f, 2500f) ?: 0f
    val safePanY = state.photoViewerPanY.takeIf { it.isFinite() }?.coerceIn(-2500f, 2500f) ?: 0f

    Column(modifier = modifier) {
        // Viewer Top Header: Zoom Preset Pills (`Fit`, `50%`, `100%`, `200%`) | Album Selector | SplitCompare / EXIF `I` / Bypass
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                "Fit" to 1.0f,
                "50%" to 0.5f,
                "100%" to 1.0f,
                "200%" to 2.0f
            ).forEach { (label, zVal) ->
                val isFitSelected = label == "Fit" && abs(safeZoom - 1.0f) < 0.03f && abs(safePanX) < 1f && abs(safePanY) < 1f
                val isPctSelected = label != "Fit" && abs(safeZoom - zVal) < 0.03f && (label != "100%" || abs(safePanX) >= 1f || abs(safePanY) >= 1f)
                val activePill = isFitSelected || isPctSelected
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (activePill) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                        .border(0.5.dp, if (activePill) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            if (label == "Fit") {
                                controller.updateUi { it.copy(photoViewerZoom = 1.0f, photoViewerPanX = 0f, photoViewerPanY = 0f) }
                            } else {
                                val nudge = if (label == "100%") 1.001f else 0f
                                controller.updateUi { it.copy(photoViewerZoom = zVal, photoViewerPanX = nudge, photoViewerPanY = 0f) }
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(label, fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = if (activePill) ResolveColors.CoralRed else ResolveColors.TextSecondary)
                }
            }

            if (selectedPhoto != null) {
                Text(
                    text = "${selectedPhoto.width}×${selectedPhoto.height} (${(safeZoom * 100f).roundToInt()}%)",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted
                )
            }

            Spacer(Modifier.weight(1f))

            // Center Active Album Selector
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .clickable { albumDropdownOpen = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = activeAlbum?.name ?: "All Photos",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                    Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(14.dp))
                }
                DropdownMenu(
                    expanded = albumDropdownOpen,
                    onDismissRequest = { albumDropdownOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    project.photoAlbums.forEach { album ->
                        DropdownMenuItem(
                            text = { Text(album.name, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                albumDropdownOpen = false
                                controller.mutateProject { it.copy(activePhotoAlbumId = album.id) }
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("+ New Photo Album...", fontSize = 11.sp, color = ResolveColors.CoralRed) },
                        onClick = {
                            albumDropdownOpen = false
                            controller.updateUi { it.copy(showNewPhotoAlbumDialog = true) }
                        }
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            // SplitCompare Reference & Wipe Sub-Controls
            if (state.photoViewerMode == "SplitCompare") {
                Box {
                    ResolvePillButton(
                        text = "Ref: ${(filteredPhotos.firstOrNull { it.id == referencePhotoId }?.name ?: "Original").take(12)}",
                        height = 20.dp,
                        onClick = { refDropdownOpen = true }
                    )
                    DropdownMenu(
                        expanded = refDropdownOpen,
                        onDismissRequest = { refDropdownOpen = false },
                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Ungraded Original (Same Photo)", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                refDropdownOpen = false
                                referencePhotoId = ""
                            }
                        )
                        filteredPhotos.forEach { ph ->
                            DropdownMenuItem(
                                text = { Text(ph.name, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                onClick = {
                                    refDropdownOpen = false
                                    referencePhotoId = ph.id
                                }
                            )
                        }
                    }
                }
                ResolvePillButton(
                    text = if (splitTwoUpSideBySide) "2-Up" else "1-Up Wipe",
                    isPrimaryAccent = splitTwoUpSideBySide,
                    height = 20.dp,
                    onClick = { splitTwoUpSideBySide = !splitTwoUpSideBySide }
                )
            }

            // EXIF Info HUD (`I`) Toggle + Single | ContactSheet | SplitCompare + Color Bypass
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ResolvePlainTooltip(tooltip = "EXIF Camera HUD (I)") {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(if (showExifHud) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
                            .clickable(onClick = onToggleExifHud),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("i", fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
                Icon(
                    imageVector = Icons.Default.CropOriginal,
                    contentDescription = "Single Image View",
                    tint = if (state.photoViewerMode == "Single") ResolveColors.TextPrimary else ResolveColors.TextMuted,
                    modifier = Modifier.size(16.dp).clickable {
                        controller.updateUi { it.copy(photoViewerMode = "Single") }
                    }
                )
                Icon(
                    imageVector = Icons.Default.GridView,
                    contentDescription = "Contact Sheet Grid View",
                    tint = if (state.photoViewerMode == "ContactSheet") ResolveColors.TextPrimary else ResolveColors.TextMuted,
                    modifier = Modifier.size(16.dp).clickable {
                        controller.updateUi { it.copy(photoViewerMode = "ContactSheet") }
                    }
                )
                Icon(
                    imageVector = Icons.Default.Compare,
                    contentDescription = "2-Up Split Compare & Before/After Wipe",
                    tint = if (state.photoViewerMode == "SplitCompare") ResolveColors.TextPrimary else ResolveColors.TextMuted,
                    modifier = Modifier.size(16.dp).clickable {
                        controller.updateUi { it.copy(photoViewerMode = "SplitCompare") }
                    }
                )
                Icon(
                    imageVector = Icons.Default.InvertColorsOff,
                    contentDescription = "Bypass Photo Grade (Shift+D)",
                    tint = if (state.bypassColorAndFusion) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier.size(16.dp).clickable {
                        controller.updateUi { it.copy(bypassColorAndFusion = !it.bypassColorAndFusion) }
                    }
                )
            }
        }

        // Main Canvas Body (+ Photo Center Viewer Cursor-Anchored Right-Click Menu)
        var centerViewerMenuOpen by remember { mutableStateOf(false) }
        var centerViewerMenuOffset by remember { mutableStateOf(Offset.Zero) }
        val isZoomFit = abs(safeZoom - 1.0f) < 0.03f && abs(safePanX) < 1f && abs(safePanY) < 1f
        val isZoom100 = abs(safeZoom - 1.0f) < 0.03f && !isZoomFit
        val isZoom200 = abs(safeZoom - 2.0f) < 0.03f

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(ResolveColors.ViewerSurround)
                .clipToBounds()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                            val ch = ev.changes.firstOrNull()
                            if (ch != null && !ch.isConsumed) {
                                ch.consume()
                                centerViewerMenuOffset = ch.position
                                centerViewerMenuOpen = true
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            when (state.photoViewerMode) {
                "ContactSheet" -> {
                    PhotoContactSheetGrid(
                        state = state,
                        activeAlbum = activeAlbum,
                        photos = filteredPhotos,
                        selectedPhotoIds = state.selectedMediaPoolItemIds,
                        primarySelectedPhotoId = selectedPhoto?.id,
                        onSelectPhotoWithMods = onSelectPhotoWithMods,
                        onMiddleClickGradeCopy = onMiddleClickGradeCopy,
                        onDoubleClickOpenSingle = { photo ->
                            onSelectPhotoWithMods(photo, false, false)
                            controller.updateUi { s -> s.copy(photoViewerMode = "Single") }
                        },
                        controller = controller
                    )
                }
                "SplitCompare" -> {
                    PhotoSplitCompareCanvas(
                        selectedPhoto = selectedPhoto,
                        referencePhoto = filteredPhotos.firstOrNull { it.id == referencePhotoId },
                        ungradedPixels = ungradedPixels,
                        gradedPixels = gradedPixels,
                        evalW = evalW,
                        evalH = evalH,
                        twoUpMode = splitTwoUpSideBySide,
                        beforeAfterWipeActive = splitBeforeAfterWipeOnActive,
                        onToggleWipe = { splitBeforeAfterWipeOnActive = !splitBeforeAfterWipeOnActive },
                        splitWipeFraction = splitWipeFraction,
                        onUpdateWipeFraction = { splitWipeFraction = it },
                        zoom = safeZoom,
                        panX = safePanX,
                        panY = safePanY,
                        customLuts = controller.customLuts,
                        customLutNames = state.customLutNames,
                        sharedNodes = project.sharedNodes
                    )
                }
                else -> {
                    val safeW = evalW.coerceAtLeast(1)
                    val safeH = evalH.coerceAtLeast(1)
                    val bmp = remember(gradedPixels, safeW, safeH) {
                        val expectedSize = safeW * safeH
                        val safeBuf = if (gradedPixels.size >= expectedSize) {
                            gradedPixels
                        } else {
                            IntArray(expectedSize) { idx -> if (idx in gradedPixels.indices) gradedPixels[idx] else 0xFF000000.toInt() }
                        }
                        Bitmap.createBitmap(safeBuf, safeW, safeH, Bitmap.Config.ARGB_8888).asImageBitmap()
                    }
                    val targetAspect = (safeW.toFloat() / safeH.toFloat()).takeIf { it.isFinite() && it > 0f } ?: 1.5f

                    val latestZoom by rememberUpdatedState(safeZoom)
                    val latestPanX by rememberUpdatedState(safePanX)
                    val latestPanY by rememberUpdatedState(safePanY)
                    val latestSpace by rememberUpdatedState(isSpacePressed)
                    val latestController by rememberUpdatedState(controller)

                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp)
                            // Scroll-wheel zoom & Middle-mouse pan -> updates state.photoViewerZoom/PanX/PanY!
                            .resolveViewportGestures(
                                onCursorAnchoredZoom = { zoomFactor, _ ->
                                    val nextZ = (latestZoom * zoomFactor).takeIf { it.isFinite() }?.coerceIn(0.20f, 8.0f) ?: 1f
                                    latestController.updateUi { it.copy(photoViewerZoom = nextZ) }
                                },
                                onPanPx = { dx, dy ->
                                    val nx = (latestPanX - dx).takeIf { it.isFinite() }?.coerceIn(-2500f, 2500f) ?: 0f
                                    val ny = (latestPanY - dy).takeIf { it.isFinite() }?.coerceIn(-2500f, 2500f) ?: 0f
                                    latestController.updateUi { it.copy(photoViewerPanX = nx, photoViewerPanY = ny) }
                                }
                            )
                            // Space+Left-Drag or Drag when zoomed without HUD
                            .pointerInput(Unit) {
                                detectDragGestures { change, drag ->
                                    if (latestSpace || (!state.photoShowOnCanvasHud && latestZoom > 1.02f)) {
                                        change.consume()
                                        val nx = (latestPanX + drag.x).coerceIn(-2500f, 2500f)
                                        val ny = (latestPanY + drag.y).coerceIn(-2500f, 2500f)
                                        latestController.updateUi { it.copy(photoViewerPanX = nx, photoViewerPanY = ny) }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (maxWidth <= 2.dp || maxHeight <= 2.dp || !maxWidth.value.isFinite() || !maxHeight.value.isFinite()) {
                            return@BoxWithConstraints
                        }
                        val containerAspect = (maxWidth / maxHeight).takeIf { it.isFinite() && it > 0f } ?: 1.5f
                        val (boxW, boxH) = if (containerAspect > targetAspect) {
                            (maxHeight * targetAspect) to maxHeight
                        } else {
                            maxWidth to (maxWidth / targetAspect)
                        }

                        Box(
                            modifier = Modifier
                                .size(boxW.coerceAtLeast(32.dp), boxH.coerceAtLeast(32.dp))
                                .graphicsLayer {
                                    scaleX = safeZoom
                                    scaleY = safeZoom
                                    translationX = safePanX
                                    translationY = safePanY
                                }
                                .background(Color.Black)
                        ) {
                            Image(
                                bitmap = bmp,
                                contentDescription = selectedPhoto?.name ?: "Photo Canvas",
                                contentScale = ContentScale.FillBounds,
                                filterQuality = FilterQuality.Medium,
                                modifier = Modifier.fillMaxSize()
                            )

                            // Interactive On-Canvas Overlays (`Transform`, `Crop`, `Tone`, `Mask`) using `pointerInput(Unit)` + `rememberUpdatedState`!
                            if (state.photoShowOnCanvasHud) {
                                PhotoInteractiveCanvasOverlay(
                                    activeTool = state.photoActiveCanvasTool,
                                    selectedPhoto = selectedPhoto,
                                    activeVersion = activeVersion,
                                    onMutateVersion = onMutateVersion
                                )
                            }
                        }
                    }

                    // Floating 2-Tier HUD (`Transform | Crop | Tone | Mask`)
                    if (state.photoShowOnCanvasHud) {
                        PhotoFloatingTwoTierHud(
                            activeTool = state.photoActiveCanvasTool,
                            selectedPhoto = selectedPhoto,
                            version = activeVersion,
                            onSelectTool = { tool -> controller.updateUi { it.copy(photoActiveCanvasTool = tool) } },
                            onMutateVersion = onMutateVersion,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp)
                        )
                    }
                }
            }

            // EXIF Camera HUD Overlay (`I` toggle)
            if (showExifHud && selectedPhoto != null) {
                val exif = selectedPhoto.exif
                val starsLabel = if (selectedPhoto.photoRatingStars > 0) {
                    "★".repeat(selectedPhoto.photoRatingStars) + "☆".repeat((5 - selectedPhoto.photoRatingStars).coerceAtLeast(0))
                } else {
                    "Unrated"
                }
                val flagSummary = buildList {
                    when (selectedPhoto.photoCullState) {
                        PhotoCullState.PICK -> add("PICK")
                        PhotoCullState.REJECT -> add("REJECT")
                        PhotoCullState.NEUTRAL -> Unit
                    }
                    if (selectedPhoto.flags.isNotEmpty()) {
                        add(selectedPhoto.flags.joinToString(", "))
                    }
                }.joinToString(" • ").ifBlank { "No Flag" }

                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xE0141519))
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(selectedPhoto.name, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                        Text(starsLabel, fontSize = 10.sp, color = Color(0xFFF8CD1C))
                        Text("[$flagSummary]", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary)
                    }
                    Text("${exif.cameraMakeModel} • ${exif.lensModel}", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Text(
                        text = "${exif.focalLengthMm}mm  •  ${exif.aperture}  •  ${exif.shutterSpeed}  •  ISO ${exif.iso}  •  ${exif.whiteBalanceKelvin}K",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.CoralRed
                    )
                    Text(
                        text = "Resolution: ${selectedPhoto.width} × ${selectedPhoto.height} px  •  Color Space: ${selectedPhoto.inputColorSpace.displayName} (${if (selectedPhoto.isRawStill) "RAW" else "RGB"} ${selectedPhoto.bitDepth}-bit)",
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextMuted
                    )
                }
            }

            ResolveCursorContextMenu(
                expanded = centerViewerMenuOpen,
                cursorOffsetPx = centerViewerMenuOffset,
                onDismissRequest = { centerViewerMenuOpen = false },
                items = listOf(
                    ResolveContextMenuEntry(
                        label = "Zoom to Fit",
                        shortcut = "Z",
                        isChecked = isZoomFit,
                        onClick = {
                            controller.updateUi { it.copy(photoViewerZoom = 1.0f, photoViewerPanX = 0f, photoViewerPanY = 0f) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "100%",
                        isChecked = isZoom100,
                        onClick = {
                            controller.updateUi { it.copy(photoViewerZoom = 1.0f, photoViewerPanX = 1.001f, photoViewerPanY = 0f) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "200%",
                        isChecked = isZoom200,
                        isDividerAfter = true,
                        onClick = {
                            controller.updateUi { it.copy(photoViewerZoom = 2.0f, photoViewerPanX = 0f, photoViewerPanY = 0f) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Show EXIF Overlay",
                        shortcut = "I",
                        isChecked = showExifHud,
                        isDividerAfter = true,
                        onClick = onToggleExifHud
                    ),
                    ResolveContextMenuEntry(
                        label = "Single",
                        isChecked = state.photoViewerMode == "Single",
                        onClick = { controller.updateUi { it.copy(photoViewerMode = "Single") } }
                    ),
                    ResolveContextMenuEntry(
                        label = "Contact Sheet",
                        isChecked = state.photoViewerMode == "ContactSheet",
                        onClick = { controller.updateUi { it.copy(photoViewerMode = "ContactSheet") } }
                    ),
                    ResolveContextMenuEntry(
                        label = "Split Compare",
                        isChecked = state.photoViewerMode == "SplitCompare",
                        isDividerAfter = true,
                        onClick = { controller.updateUi { it.copy(photoViewerMode = "SplitCompare") } }
                    ),
                    ResolveContextMenuEntry(
                        label = "Grab Still",
                        shortcut = "Ctrl+Alt+G",
                        enabled = selectedPhoto != null,
                        onClick = {
                            controller.grabColorStillFromActiveViewer()
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Append Selected Photos to Active Timeline",
                        enabled = selectedPhoto != null,
                        onClick = {
                            val selectedVisible = filteredPhotos.filter { it.id in state.selectedMediaPoolItemIds }
                                .ifEmpty { listOfNotNull(selectedPhoto) }
                            appendPhotosToActiveTimeline(selectedVisible, state, controller)
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Reset Adjustments",
                        enabled = selectedPhoto != null,
                        onClick = {
                            val targetPhoto = selectedPhoto ?: return@ResolveContextMenuEntry
                            onMutateVersion("Reset All Adjustments on '${targetPhoto.name}'") { cur ->
                                PhotoGradeVersion(name = cur.name)
                            }
                        }
                    )
                )
            )
        }
    }
}

// ============================================================================
// 2-UP `SplitCompare` VIEW (Side-by-Side Reference vs Active + Before/After Wipe)
// ============================================================================

/**
 * Renders Before/After interactive split-wipe, 2-Up side-by-side compare, and 5-Up candidate culling comparison layouts.
 * 日本語: 現像前後のインタラクティブ・ワイプ分割、2画面並列比較、および5画面候補セレクト比較 (`5-Up`) を描画する比較キャンバス。
 */
@Composable
internal fun PhotoSplitCompareCanvas(
    selectedPhoto: MediaPoolItem?,
    referencePhoto: MediaPoolItem?,
    ungradedPixels: IntArray,
    gradedPixels: IntArray,
    evalW: Int,
    evalH: Int,
    twoUpMode: Boolean,
    beforeAfterWipeActive: Boolean,
    onToggleWipe: () -> Unit,
    splitWipeFraction: Float,
    onUpdateWipeFraction: (Float) -> Unit,
    zoom: Float,
    panX: Float,
    panY: Float,
    customLuts: Map<String, CubeLut3D> = emptyMap(),
    customLutNames: List<String> = emptyList(),
    sharedNodes: Map<String, ColorNode> = emptyMap()
) {
    val context = LocalContext.current
    val safeW = evalW.coerceAtLeast(1)
    val safeH = evalH.coerceAtLeast(1)
    val safeWipe = splitWipeFraction.takeIf { it.isFinite() }?.coerceIn(0.05f, 0.95f) ?: 0.5f

    var refBitmap by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(
        referencePhoto?.id,
        referencePhoto?.activePhotoVersionIndex,
        referencePhoto?.photoVersions,
        customLutNames,
        sharedNodes
    ) {
        val refItem = referencePhoto
        refBitmap = if (refItem == null) {
            null
        } else {
            withContext(Dispatchers.Default) {
                val rw = 360
                val rh = ((360f / (refItem.width.coerceAtLeast(1).toFloat() / refItem.height.coerceAtLeast(1).toFloat())).roundToInt()).coerceIn(64, 540)
                val raw = RealMediaDecoder.decodeFramePixels(
                    context = context,
                    item = refItem,
                    frameIndex = 0L,
                    width = rw,
                    height = rh,
                    scalingPreset = InputScalingPreset.STRETCH_FRAME_TO_ALL_CORNERS,
                    precision = DecodePrecision.FAST_SCRUB
                )
                val refVer = refItem.photoVersions.getOrNull(refItem.activePhotoVersionIndex) ?: PhotoGradeVersion()
                val graded = ColorGradingEngine.evaluatePhotoVersion(
                    raw,
                    rw,
                    rh,
                    refItem.isRawStill,
                    refVer,
                    customLuts = customLuts,
                    sharedNodes = sharedNodes
                )
                Bitmap.createBitmap(graded, rw, rh, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        }
    }

    val ungradedBmp = remember(ungradedPixels, safeW, safeH) {
        val expected = safeW * safeH
        val buf = if (ungradedPixels.size >= expected) ungradedPixels else IntArray(expected) { 0xFF000000.toInt() }
        Bitmap.createBitmap(buf, safeW, safeH, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    val activeDisplayPixels = remember(beforeAfterWipeActive, twoUpMode, safeWipe, ungradedPixels, gradedPixels, safeW, safeH) {
        if (!twoUpMode || beforeAfterWipeActive) {
            val out = gradedPixels.copyOf()
            val splitX = (safeW * safeWipe).roundToInt().coerceIn(0, safeW)
            for (y in 0 until safeH) {
                val row = y * safeW
                for (x in 0 until splitX) {
                    val pxIdx = row + x
                    if (pxIdx in out.indices && pxIdx in ungradedPixels.indices) {
                        out[pxIdx] = ungradedPixels[pxIdx]
                    }
                }
            }
            out
        } else gradedPixels
    }
    val activeBmp = remember(activeDisplayPixels, safeW, safeH) {
        val expected = safeW * safeH
        val buf = if (activeDisplayPixels.size >= expected) activeDisplayPixels else IntArray(expected) { 0xFF000000.toInt() }
        Bitmap.createBitmap(buf, safeW, safeH, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    val latestOnWipe by rememberUpdatedState(onUpdateWipeFraction)

    if (twoUpMode) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Left Pane: Reference Photo (or Original Ungraded)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black)
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "REFERENCE: ${referencePhoto?.name ?: "Original Ungraded"}",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = refBitmap ?: ungradedBmp,
                        contentDescription = "Reference Photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = panX
                                translationY = panY
                            }
                    )
                }
            }

            // Right Pane: Active Photo (with interactive Before/After Wipe toggle)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black)
                    .border(1.5.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "ACTIVE: ${selectedPhoto?.name ?: "None"}",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (beforeAfterWipeActive) "Before|After Wipe: ON" else "Wipe: OFF",
                        fontSize = 9.sp,
                        color = if (beforeAfterWipeActive) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        modifier = Modifier.clickable(onClick = onToggleWipe)
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = activeBmp,
                        contentDescription = "Active Photo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = panX
                                translationY = panY
                            }
                    )
                    if (beforeAfterWipeActive) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        latestOnWipe((down.position.x / w).coerceIn(0.05f, 0.95f))
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                            if (!ch.pressed) break
                                            ch.consume()
                                            latestOnWipe((ch.position.x / w).coerceIn(0.05f, 0.95f))
                                        }
                                    }
                                }
                        ) {
                            val x = size.width * safeWipe
                            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2f)
                            drawCircle(ResolveColors.CoralRed, radius = 6.dp.toPx(), center = Offset(x, size.height * 0.5f))
                        }
                    }
                }
            }
        }
    } else {
        // Full-Canvas Before/After Interactive Wipe
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = activeBmp,
                contentDescription = "Split Wipe",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = panX
                        translationY = panY
                    }
            )
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            latestOnWipe((down.position.x / w).coerceIn(0.05f, 0.95f))
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                if (!ch.pressed) break
                                ch.consume()
                                latestOnWipe((ch.position.x / w).coerceIn(0.05f, 0.95f))
                            }
                        }
                    }
            ) {
                val x = size.width * safeWipe
                drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2f)
                drawCircle(ResolveColors.CoralRed, radius = 6.5.dp.toPx(), center = Offset(x, size.height * 0.5f))
            }
        }
    }
}

