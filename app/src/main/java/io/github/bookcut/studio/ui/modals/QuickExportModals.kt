/**
 * Context-aware Quick Export modals for Video timelines and Photo albums in BookCut Studio.
 *
 * Routes `File > Quick Export...` to [PhotoQuickExportModal] when the Photo page is active (supporting
 * JPEG/PNG/TIFF/WebP batch or single-still export with sizing and naming controls) and to
 * [VideoQuickExportModal] on editorial/grading pages (H.264, H.265, ProRes, Presentations, social presets).
 *
 * 【日本語】
 * BookCut Studio のページ文脈に応じたビデオ／フォト対応クイック書き出しモーダル群。
 * Photo ページ表示中は [PhotoQuickExportModal]（JPEG/PNG/TIFF/WebP の単枚・一括現像書き出し、リサイズ・命名設定）、
 * 編集・グレーディング各ページでは [VideoQuickExportModal]（H.264、H.265、ProRes、プレゼンテーション、SNS向けプリセット）を表示します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import java.util.UUID
import kotlin.math.roundToInt

// ============================================================================
// 4. QUICK EXPORT DIALOG / クイック書き出しダイアログ（Photo ページ／ビデオ書き出し自動切替）
// ============================================================================

/**
 * Dispatches `File > Quick Export...` to [PhotoQuickExportModal] on the Photo page or [VideoQuickExportModal] elsewhere.
 *
 * 【日本語】現在のページに応じて写真用 [PhotoQuickExportModal] または動画用 [VideoQuickExportModal] を切り替えて表示します。
 */
@Composable
fun QuickExportDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    if (state.currentPage == ResolvePage.PHOTO) {
        PhotoQuickExportModal(state = state, controller = controller)
    } else {
        VideoQuickExportModal(state = state, controller = controller)
    }
}

/**
 * Photo Quick Export modal supporting format selection (JPEG/PNG/TIFF/WebP), quality slider, long-edge resize,
 * naming pattern, destination picker, and single/batch still rendering.
 *
 * 【日本語】
 * JPEG/PNG/TIFF/WebP 形式選択、画質スライダー、長辺リサイズ、ファイル命名規則、保存先指定、
 * 単枚／一括現像書き出しに対応するフォト・クイック書き出しモーダル。
 */
@Composable
private fun PhotoQuickExportModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val activeAlbumName = project.activePhotoAlbum?.name ?: "Photo Album 1"
    var draft by remember(project.id, activeAlbumName) {
        mutableStateOf(
            project.photoDeliverSettings.let {
                val withPrefix = if (it.fileNamePrefix.isBlank()) it.copy(fileNamePrefix = activeAlbumName) else it
                if (withPrefix.jpegQuality in 1..100) withPrefix else withPrefix.copy(jpegQuality = 90)
            }
        )
    }
    LaunchedEffect(project.photoDeliverSettings.targetDirectory) {
        if (project.photoDeliverSettings.targetDirectory != draft.targetDirectory) {
            draft = draft.copy(targetDirectory = project.photoDeliverSettings.targetDirectory)
        }
    }
    var scaleMenuOpen by remember { mutableStateOf(false) }
    var bitDepthMenuOpen by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showQuickExportDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(749.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1F2024))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.GlobalBarBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Quick Export",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Row(modifier = Modifier.height(430.dp)) {
                Column(
                    modifier = Modifier
                        .weight(1.15f)
                        .fillMaxHeight()
                        .background(Color(0xFF1D1E22))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(32.dp)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Export Settings",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.GridView,
                            contentDescription = null,
                            tint = ResolveColors.TextPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(
                            items = PhotoExportFormatType.entries,
                            key = { idx, format -> "${idx}_${format.name}" }
                        ) { _, format ->
                            val isSelected = draft.format == format
                            val badgeColor = when (format) {
                                PhotoExportFormatType.JPEG -> Color(0xFF287556)
                                PhotoExportFormatType.PNG -> Color(0xFF1D5D78)
                                PhotoExportFormatType.HEIC -> Color(0xFF7B2B2A)
                                PhotoExportFormatType.TIFF -> Color(0xFF7A5B1E)
                                PhotoExportFormatType.WEBP -> Color(0xFF4A4E8C)
                            }
                            val badgeLabel = if (format == PhotoExportFormatType.HEIC) "HEIF" else format.label

                            Column(
                                modifier = Modifier
                                    .height(86.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF28292F))
                                    .border(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) ResolveColors.CoralRed else Color.Transparent,
                                        shape = RoundedCornerShape(6.dp)
                                    )
                                    .clickable {
                                        val isLossyFormat = format == PhotoExportFormatType.JPEG ||
                                            format == PhotoExportFormatType.WEBP ||
                                            format == PhotoExportFormatType.HEIC
                                        val validBitDepth = if (isLossyFormat) 8 else draft.bitDepth
                                        val validQuality = if (draft.jpegQuality in 1..100) draft.jpegQuality else 90
                                        draft = draft.copy(
                                            format = format,
                                            bitDepth = validBitDepth,
                                            jpegQuality = validQuality
                                        )
                                    }
                                    .padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Box(modifier = Modifier.height(34.dp).width(44.dp)) {
                                    Icon(
                                        imageVector = Icons.Default.Image,
                                        contentDescription = format.label,
                                        tint = Color(0xFF7BB3E0),
                                        modifier = Modifier.size(30.dp).align(Alignment.TopCenter)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .background(badgeColor, RoundedCornerShape(2.dp))
                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = badgeLabel,
                                            fontSize = 8.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = format.label,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ResolveColors.TextPrimary
                                )
                            }
                        }
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color(0xFF1F2024))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(32.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = draft.format.label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary
                        )
                    }
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Filename", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        val previewPrefix = draft.fileNamePrefix.ifBlank { activeAlbumName }
                        Text(
                            text = "$previewPrefix - 01.${draft.format.extension}",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = ResolveColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            SummaryMetricCell("Image Size", draft.scaleMode.label)
                            SummaryMetricCell("Image Format", draft.format.label)
                            SummaryMetricCell(
                                "Quality",
                                if (draft.format == PhotoExportFormatType.JPEG ||
                                    draft.format == PhotoExportFormatType.WEBP ||
                                    draft.format == PhotoExportFormatType.HEIC
                                ) "${draft.jpegQuality.takeIf { it in 1..100 } ?: 90}%"
                                else "${draft.bitDepth} Bits"
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                            SummaryMetricCell("Resolution", "${draft.resolutionPpi} ppi")
                            SummaryMetricCell("Color Space", project.settings.outputColorSpace)
                        }

                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                        QuickExportControlRow("Export") {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { draft = draft.copy(exportEntireAlbum = true) }
                                ) {
                                    RadioButton(
                                        selected = draft.exportEntireAlbum,
                                        onClick = { draft = draft.copy(exportEntireAlbum = true) },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Entire Album", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { draft = draft.copy(exportEntireAlbum = false) }
                                ) {
                                    RadioButton(
                                        selected = !draft.exportEntireAlbum,
                                        onClick = { draft = draft.copy(exportEntireAlbum = false) },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Selected", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                                }
                            }
                        }

                        QuickExportControlRow("File Name") {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ResolveTextField(
                                    value = draft.fileNamePrefix,
                                    onValueChange = { draft = draft.copy(fileNamePrefix = it) },
                                    placeholder = activeAlbumName,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(ResolveColors.InputFieldBg)
                                        .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                        .clickable { draft = draft.copy(fileNamePrefix = activeAlbumName) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("+", fontSize = 13.sp, color = ResolveColors.TextSecondary)
                                }
                            }
                        }

                        QuickExportControlRow("Scale") {
                            Box {
                                SettingsDropdownTrigger(
                                    text = draft.scaleMode.label,
                                    enabled = true,
                                    onClick = { scaleMenuOpen = true },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                DropdownMenu(
                                    expanded = scaleMenuOpen,
                                    onDismissRequest = { scaleMenuOpen = false },
                                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                ) {
                                    PhotoExportScaleMode.entries.forEach { sm ->
                                        DropdownMenuItem(
                                            text = { Text(sm.label, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                            onClick = {
                                                scaleMenuOpen = false
                                                draft = draft.copy(scaleMode = sm)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (draft.scaleMode != PhotoExportScaleMode.ORIGINAL) {
                            QuickExportControlRow("Target") {
                                when (draft.scaleMode) {
                                    PhotoExportScaleMode.WIDTH_AND_HEIGHT -> {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            ResolveTextField(
                                                value = draft.scaleWidth.toString(),
                                                onValueChange = { it.toIntOrNull()?.let { w -> draft = draft.copy(scaleWidth = w.coerceIn(64, 8192)) } },
                                                monospace = true,
                                                modifier = Modifier.width(68.dp)
                                            )
                                            Text("x", fontSize = 11.sp, color = ResolveColors.TextMuted)
                                            ResolveTextField(
                                                value = draft.scaleHeight.toString(),
                                                onValueChange = { it.toIntOrNull()?.let { h -> draft = draft.copy(scaleHeight = h.coerceIn(64, 8192)) } },
                                                monospace = true,
                                                modifier = Modifier.width(68.dp)
                                            )
                                            Text("px", fontSize = 10.sp, color = ResolveColors.TextMuted)
                                        }
                                    }
                                    PhotoExportScaleMode.PERCENTAGE -> {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            ResolveTextField(
                                                value = draft.scalePercent.toString(),
                                                onValueChange = { it.toIntOrNull()?.let { p -> draft = draft.copy(scalePercent = p.coerceIn(10, 200)) } },
                                                monospace = true,
                                                modifier = Modifier.width(68.dp)
                                            )
                                            Text("%", fontSize = 10.sp, color = ResolveColors.TextMuted)
                                        }
                                    }
                                    else -> {
                                        val curVal = when (draft.scaleMode) {
                                            PhotoExportScaleMode.SHORT_SIDE -> draft.scaleShortSide.toString()
                                            PhotoExportScaleMode.LONG_SIDE -> draft.scaleLongSide.toString()
                                            else -> draft.scaleMegapixels.toString()
                                        }
                                        ResolveTextField(
                                            value = curVal,
                                            onValueChange = { txt ->
                                                when (draft.scaleMode) {
                                                    PhotoExportScaleMode.SHORT_SIDE -> txt.toIntOrNull()?.let { v -> draft = draft.copy(scaleShortSide = v.coerceAtLeast(64)) }
                                                    PhotoExportScaleMode.LONG_SIDE -> txt.toIntOrNull()?.let { v -> draft = draft.copy(scaleLongSide = v.coerceAtLeast(64)) }
                                                    else -> txt.toFloatOrNull()?.let { v -> draft = draft.copy(scaleMegapixels = v.coerceAtLeast(0.5f)) }
                                                }
                                            },
                                            monospace = true,
                                            modifier = Modifier.width(90.dp)
                                        )
                                    }
                                }
                            }
                        }

                        QuickExportControlRow("Resolution") {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ResolveTextField(
                                    value = draft.resolutionPpi.toString(),
                                    onValueChange = { txt ->
                                        txt.toIntOrNull()?.let { ppi -> draft = draft.copy(resolutionPpi = ppi.coerceIn(72, 1200)) }
                                    },
                                    monospace = true,
                                    modifier = Modifier.width(56.dp)
                                )
                                Text("ppi", fontSize = 11.sp, color = ResolveColors.TextMuted)
                            }
                        }

                        val supportsQualitySlider = draft.format == PhotoExportFormatType.JPEG ||
                            draft.format == PhotoExportFormatType.WEBP ||
                            draft.format == PhotoExportFormatType.HEIC
                        val safeQuality = draft.jpegQuality.takeIf { it in 1..100 } ?: 90

                        QuickExportControlRow(if (supportsQualitySlider) "Quality" else "Compression") {
                            if (supportsQualitySlider) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Slider(
                                        value = safeQuality.toFloat(),
                                        onValueChange = { v ->
                                            draft = draft.copy(jpegQuality = v.roundToInt().coerceIn(1, 100))
                                        },
                                        valueRange = 1f..100f,
                                        modifier = Modifier.weight(1f).height(24.dp),
                                        colors = SliderDefaults.colors(
                                            thumbColor = ResolveColors.CoralRed,
                                            activeTrackColor = ResolveColors.CoralRed,
                                            inactiveTrackColor = ResolveColors.SubtleBorder
                                        )
                                    )
                                    ResolveTextField(
                                        value = safeQuality.toString(),
                                        onValueChange = { txt ->
                                            txt.toIntOrNull()?.let { q ->
                                                draft = draft.copy(jpegQuality = q.coerceIn(1, 100))
                                            }
                                        },
                                        monospace = true,
                                        modifier = Modifier.width(48.dp)
                                    )
                                    Text("%", fontSize = 11.sp, color = ResolveColors.TextMuted)
                                }
                            } else {
                                Text(
                                    text = "Lossless",
                                    fontSize = 11.sp,
                                    color = ResolveColors.TextSecondary
                                )
                            }
                        }

                        QuickExportControlRow("Bit Depth") {
                            val allow16 = draft.format == PhotoExportFormatType.PNG || draft.format == PhotoExportFormatType.TIFF
                            Box {
                                SettingsDropdownTrigger(
                                    text = "${draft.bitDepth} bits",
                                    enabled = allow16,
                                    onClick = { if (allow16) bitDepthMenuOpen = true },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                DropdownMenu(
                                    expanded = bitDepthMenuOpen,
                                    onDismissRequest = { bitDepthMenuOpen = false },
                                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                ) {
                                    listOf(8, 16).forEach { bits ->
                                        DropdownMenuItem(
                                            text = { Text("$bits bits", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                            onClick = {
                                                bitDepthMenuOpen = false
                                                draft = draft.copy(bitDepth = bits)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        QuickExportControlRow("Location") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = formatExportDestinationLabel(
                                        targetDirectory = draft.targetDirectory,
                                        defaultMediaStoreLabel = "Pictures/BookCut Studio"
                                    ),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                ResolvePillButton(
                                    text = "Browse...",
                                    onClick = { controller.requestBrowseExportDirectory(forPhotoExport = true) }
                                )
                            }
                        }

                        QuickExportControlRow("") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable { draft = draft.copy(includeMetadata = !draft.includeMetadata) }
                            ) {
                                Checkbox(
                                    checked = draft.includeMetadata,
                                    onCheckedChange = { draft = draft.copy(includeMetadata = it) },
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Include Metadata", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!state.lastExportedUriOrPath.isNullOrBlank()) {
                            ResolvePillButton(
                                text = "Open / Share Last Export",
                                onClick = { controller.openOrShareExportedFile(state.lastExportedUriOrPath) }
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        ResolvePillButton(
                            text = "Cancel",
                            onClick = { controller.updateUi { it.copy(showQuickExportDialog = false) } },
                            modifier = Modifier.width(96.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        ResolvePillButton(
                            text = "Export",
                            isPrimaryAccent = true,
                            onClick = {
                                controller.mutateProject(
                                    domain = UndoStackDomain.COLOR_AND_PHOTO,
                                    bannerMessage = "Exporting Photo Album (${draft.format.label})..."
                                ) { proj ->
                                    proj.copy(photoDeliverSettings = draft)
                                }
                                controller.updateUi { it.copy(showQuickExportDialog = false) }
                                controller.exportCurrentPhotoAlbumQuickExport()
                            },
                            modifier = Modifier.width(96.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Video Quick Export modal with H.264, H.265, ProRes, Presentations, and social presets, Grid/List preset view toggle,
 * resolution/bitrate summary metrics, and direct render execution.
 *
 * 【日本語】
 * H.264、H.265、ProRes、プレゼンテーション、SNS向けプリセットのグリッド／リスト切り替え、
 * 解像度・デュレーション・推定サイズの概要表示、即時レンダリング実行を備えたビデオ・クイック書き出しモーダル。
 */
@Composable
private fun VideoQuickExportModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val presets = remember {
        listOf(
            DeliverPresetType.H264_MASTER,
            DeliverPresetType.HYPERDECK,
            DeliverPresetType.H265_MASTER,
            DeliverPresetType.PRORES_422_HQ,
            DeliverPresetType.YOUTUBE_1080P,
            DeliverPresetType.VIMEO_1080P,
            DeliverPresetType.TIKTOK_1080P,
            DeliverPresetType.PRESENTATIONS,
            DeliverPresetType.AUDIO_ONLY,
            DeliverPresetType.DROPBOX_1080P
        )
    }
    var selectedPreset by remember { mutableStateOf(DeliverPresetType.H264_MASTER) }
    var isGridLayout by remember { mutableStateOf(true) }
    var limitBitrate by remember { mutableStateOf(false) }
    var bitrateKbps by remember { mutableStateOf("80000") }
    var chaptersFromMarkers by remember(project.deliverSettings.chaptersFromMarkers) {
        mutableStateOf(project.deliverSettings.chaptersFromMarkers)
    }
    var chapterMarkerColor by remember(project.deliverSettings.chapterMarkerColor) {
        mutableStateOf(project.deliverSettings.chapterMarkerColor.ifBlank { "Blue" })
    }
    val hasTimelineSubtitles = remember(timeline?.clips) {
        timeline?.clips?.any { it.trackType == TrackType.SUBTITLE } == true
    }
    var exportSubtitle by remember(hasTimelineSubtitles, timeline?.id) {
        mutableStateOf(if (hasTimelineSubtitles) true else project.deliverSettings.exportSubtitle)
    }
    var subtitleMode by remember(timeline?.id) {
        mutableStateOf(
            if (project.deliverSettings.subtitleMode.equals("As separate SRT file", ignoreCase = true)) {
                "As separate SRT file"
            } else {
                "Burn into video"
            }
        )
    }
    val isYouTubePreset = selectedPreset == DeliverPresetType.YOUTUBE_1080P ||
        selectedPreset == DeliverPresetType.YOUTUBE_2160P

    val baseTlWidth = (if (timeline?.useCustomSettings == true) timeline.customWidth else project.settings.timelineResolutionWidth).coerceAtLeast(16)
    val baseTlHeight = (if (timeline?.useCustomSettings == true) timeline.customHeight else project.settings.timelineResolutionHeight).coerceAtLeast(16)
    val outWidth = if (selectedPreset == DeliverPresetType.TIKTOK_1080P) 1080 else baseTlWidth
    val outHeight = if (selectedPreset == DeliverPresetType.TIKTOK_1080P) 1920 else baseTlHeight
    val rawTlFps = if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate
    val safeFps = rawTlFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val exportSpanFrames = remember(timeline, project.deliverSettings.renderEntireTimeline) {
        if (timeline == null) 240L
        else if (!project.deliverSettings.renderEntireTimeline && (timeline.markInFrame != null || timeline.markOutFrame != null)) {
            val s = (timeline.markInFrame ?: 0L).coerceAtLeast(0L)
            val e = (timeline.markOutFrame ?: timeline.durationFrames).coerceAtLeast(s + 1L)
            (e - s).coerceAtLeast(1L)
        } else {
            timeline.durationFrames.coerceAtLeast(1L)
        }
    }
    val rawDurSec = exportSpanFrames.toDouble() / safeFps
    val durationSec = (if (rawDurSec.isFinite()) rawDurSec.roundToInt() else 10).coerceAtLeast(1)

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showQuickExportDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(756.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1F2024))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.GlobalBarBg),
                contentAlignment = Alignment.Center
            ) {
                Text("Quick Export", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Row(modifier = Modifier.height(412.dp)) {
                // Left Preset Grid / List
                Column(
                    modifier = Modifier
                        .weight(1.18f)
                        .fillMaxHeight()
                        .background(Color(0xFF1D1E22))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(32.dp)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Export Settings",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.GridView,
                            contentDescription = "Grid Layout",
                            tint = if (isGridLayout) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                            modifier = Modifier
                                .size(15.dp)
                                .clickable { isGridLayout = true }
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ViewList,
                            contentDescription = "List Layout",
                            tint = if (!isGridLayout) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                            modifier = Modifier
                                .size(15.dp)
                                .clickable { isGridLayout = false }
                        )
                    }
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    if (isGridLayout) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(
                                items = presets,
                                key = { idx, preset -> "${idx}_${preset.name}" }
                            ) { _, preset ->
                                val isSelected = selectedPreset == preset
                                val accent = quickExportPresetAccent(preset)
                                Column(
                                    modifier = Modifier
                                        .height(86.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Color(0xFF28292F))
                                        .border(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = if (isSelected) ResolveColors.CoralRed else Color.Transparent,
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .clickable { selectedPreset = preset }
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(accent),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = when (preset) {
                                                DeliverPresetType.AUDIO_ONLY -> Icons.Default.Audiotrack
                                                DeliverPresetType.PRESENTATIONS -> Icons.Default.CloudUpload
                                                else -> Icons.Default.PlayArrow
                                            },
                                            contentDescription = preset.displayName,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = preset.displayName.removeSuffix(" 1080p"),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            presets.forEach { preset ->
                                val isSelected = selectedPreset == preset
                                val accent = quickExportPresetAccent(preset)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(Color(0xFF28292F))
                                        .border(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = if (isSelected) ResolveColors.CoralRed else Color.Transparent,
                                            shape = RoundedCornerShape(5.dp)
                                        )
                                        .clickable { selectedPreset = preset }
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(accent),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (preset == DeliverPresetType.AUDIO_ONLY) Icons.Default.Audiotrack else Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    Text(
                                        text = preset.displayName,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${preset.defaultFormat} • ${preset.defaultVideoCodec}",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextMuted
                                    )
                                }
                            }
                        }
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // Right Summary & Export Button
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color(0xFF1F2024))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(32.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedPreset.displayName,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary
                        )
                    }
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Filename", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        Text(
                            text = timeline?.name ?: project.name,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = ResolveColors.TextPrimary
                        )

                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            SummaryMetricCell(
                                "Resolution",
                                if (selectedPreset.exportVideo) "$outWidth x $outHeight" else "Audio Only"
                            )
                            SummaryMetricCell("Video Codec", if (selectedPreset.exportVideo) selectedPreset.defaultVideoCodec else "None")
                            SummaryMetricCell("Frame Rate", "${formatFpsLabel(safeFps)} fps")
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val isPcmQuickPreset = selectedPreset == DeliverPresetType.AUDIO_ONLY ||
                                selectedPreset == DeliverPresetType.PRORES_422_HQ ||
                                selectedPreset == DeliverPresetType.DNXHR_MASTER
                            SummaryMetricCell("Audio", "Stereo")
                            SummaryMetricCell("Audio Codec", if (isPcmQuickPreset) "Linear PCM" else "AAC")
                            SummaryMetricCell("Duration", "${durationSec}s")
                        }

                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Destination", fontSize = 10.sp, color = ResolveColors.TextMuted)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = formatExportDestinationLabel(
                                        targetDirectory = project.deliverSettings.targetDirectory,
                                        defaultMediaStoreLabel = "Movies/BookCut Studio"
                                    ),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                ResolvePillButton(
                                    text = "Browse...",
                                    onClick = { controller.requestBrowseExportDirectory(forPhotoExport = false) }
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Checkbox(
                                checked = limitBitrate,
                                onCheckedChange = { limitBitrate = it },
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = rStr("Limit data rate to", "データレートを制限:"),
                                fontSize = 11.sp,
                                color = if (limitBitrate) ResolveColors.TextPrimary else ResolveColors.TextMuted
                            )
                            ResolveTextField(
                                value = bitrateKbps,
                                onValueChange = { bitrateKbps = it.filter(Char::isDigit) },
                                enabled = limitBitrate,
                                monospace = true,
                                modifier = Modifier.width(76.dp)
                            )
                            Text("Kb/s", fontSize = 11.sp, color = ResolveColors.TextMuted)
                        }

                        if (hasTimelineSubtitles) {
                            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.clickable { exportSubtitle = !exportSubtitle }
                                ) {
                                    Checkbox(
                                        checked = exportSubtitle,
                                        onCheckedChange = { exportSubtitle = it },
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = rStr("Export Subtitle", "字幕を書き出し"),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (exportSubtitle) ResolveColors.TextPrimary else ResolveColors.TextSecondary
                                    )
                                }
                                if (exportSubtitle) {
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        listOf(
                                            "Burn into video" to rStr("Burn into video", "映像に焼き込み"),
                                            "As separate SRT file" to rStr("As separate SRT file", "個別SRTファイル")
                                        ).forEach { (modeVal, modeLabel) ->
                                            ResolvePillButton(
                                                text = modeLabel,
                                                isPrimaryAccent = subtitleMode.equals(modeVal, ignoreCase = true),
                                                height = 22.dp,
                                                onClick = { subtitleMode = modeVal }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (isYouTubePreset) {
                            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.clickable {
                                        val next = !chaptersFromMarkers
                                        chaptersFromMarkers = next
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, null) { p ->
                                            p.copy(deliverSettings = p.deliverSettings.copy(chaptersFromMarkers = next))
                                        }
                                    }
                                ) {
                                    Checkbox(
                                        checked = chaptersFromMarkers,
                                        onCheckedChange = { next ->
                                            chaptersFromMarkers = next
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, null) { p ->
                                                p.copy(deliverSettings = p.deliverSettings.copy(chaptersFromMarkers = next))
                                            }
                                        },
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = rStr("Chapters from Markers", "マーカーからチャプターを作成"),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (chaptersFromMarkers) ResolveColors.TextPrimary else ResolveColors.TextSecondary
                                    )
                                }
                                if (chaptersFromMarkers) {
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        listOf("Blue", "Cyan", "Green", "Yellow", "Red", "All").forEach { mColor ->
                                            ResolvePillButton(
                                                text = mColor,
                                                isPrimaryAccent = chapterMarkerColor.equals(mColor, ignoreCase = true),
                                                height = 20.dp,
                                                onClick = {
                                                    chapterMarkerColor = mColor
                                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, null) { p ->
                                                        p.copy(deliverSettings = p.deliverSettings.copy(chapterMarkerColor = mColor))
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!state.lastExportedUriOrPath.isNullOrBlank()) {
                            ResolvePillButton(
                                text = "Open / Share Last Export",
                                onClick = { controller.openOrShareExportedFile(state.lastExportedUriOrPath) }
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        ResolvePillButton(
                            text = "Cancel",
                            onClick = { controller.updateUi { it.copy(showQuickExportDialog = false) } },
                            modifier = Modifier.width(96.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        ResolvePillButton(
                            text = "Export",
                            isPrimaryAccent = true,
                            onClick = {
                                val tlName = timeline?.name ?: "Timeline 1"
                                val ext = when (selectedPreset.defaultFormat) {
                                    "WAV" -> "wav"
                                    "QuickTime" -> "mov"
                                    else -> "mp4"
                                }
                                val isPcmPreset = selectedPreset == DeliverPresetType.AUDIO_ONLY ||
                                    selectedPreset == DeliverPresetType.PRORES_422_HQ ||
                                    selectedPreset == DeliverPresetType.DNXHR_MASTER
                                val autoQuality = !limitBitrate
                                val targetBitrateKbps = if (limitBitrate) {
                                    bitrateKbps.toIntOrNull() ?: 16_000
                                } else if (outWidth >= 3840 || outHeight >= 3840) {
                                    45_000
                                } else {
                                    20_000
                                }
                                val jobSettings = project.deliverSettings.copy(
                                    preset = selectedPreset,
                                    customFileName = tlName,
                                    renderSingleClip = true,
                                    exportVideo = selectedPreset.exportVideo,
                                    exportAudio = selectedPreset.exportAudio,
                                    format = selectedPreset.defaultFormat,
                                    videoCodec = selectedPreset.defaultVideoCodec,
                                    width = outWidth,
                                    height = outHeight,
                                    frameRate = safeFps,
                                    automaticQuality = autoQuality,
                                    qualityBitrateKbps = targetBitrateKbps,
                                    audioCodec = if (isPcmPreset) "Linear PCM" else "AAC",
                                    audioBitDepth = if (isPcmPreset) 24 else 16,
                                    exportSubtitle = if (hasTimelineSubtitles) exportSubtitle else project.deliverSettings.exportSubtitle,
                                    subtitleMode = if (hasTimelineSubtitles) subtitleMode else project.deliverSettings.subtitleMode,
                                    chaptersFromMarkers = if (isYouTubePreset) chaptersFromMarkers else project.deliverSettings.chaptersFromMarkers,
                                    chapterMarkerColor = chapterMarkerColor
                                )
                                val newJobId = "job_${UUID.randomUUID().toString().take(8)}"
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Queued & started Quick Export (${selectedPreset.displayName})"
                                ) { proj ->
                                    val nextJobNum = proj.renderQueue.size + 1
                                    val targetDir = jobSettings.targetDirectory.ifBlank { proj.settings.projectMediaLocation }
                                    val job = RenderQueueJob(
                                        id = newJobId,
                                        jobNumber = nextJobNum,
                                        projectName = proj.name,
                                        timelineId = timeline?.id.orEmpty(),
                                        timelineName = tlName,
                                        settings = jobSettings,
                                        markInFrameSnapshot = timeline?.markInFrame,
                                        markOutFrameSnapshot = timeline?.markOutFrame,
                                        outputFilePath = "$targetDir/$tlName.$ext"
                                    )
                                    proj.copy(
                                        deliverSettings = jobSettings,
                                        renderQueue = proj.renderQueue + job
                                    )
                                }
                                controller.updateUi { it.copy(showQuickExportDialog = false) }
                                controller.startDeliverRenderJobs(setOf(newJobId))
                            },
                            modifier = Modifier.width(96.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun quickExportPresetAccent(preset: DeliverPresetType): Color = when (preset) {
    DeliverPresetType.YOUTUBE_1080P -> Color(0xFFE53935)
    DeliverPresetType.VIMEO_1080P -> Color(0xFF1EB8EB)
    DeliverPresetType.TIKTOK_1080P -> Color(0xFF000000)
    DeliverPresetType.PRESENTATIONS -> Color(0xFF8E44AD)
    DeliverPresetType.H265_MASTER -> Color(0xFF7B2138)
    DeliverPresetType.AUDIO_ONLY -> Color(0xFF2E7D32)
    DeliverPresetType.DROPBOX_1080P -> Color(0xFF0061FF)
    else -> Color(0xFF215E6E)
}

@Composable
private fun SummaryMetricCell(title: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = title, fontSize = 10.sp, color = ResolveColors.TextMuted)
        Text(text = value, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
    }
}

@Composable
private fun QuickExportControlRow(label: String, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = ResolveColors.TextSecondary,
            modifier = Modifier.width(86.dp)
        )
        Box(modifier = Modifier.weight(1f)) {
            content()
        }
    }
}
