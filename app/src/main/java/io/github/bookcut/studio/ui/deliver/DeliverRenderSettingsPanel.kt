/**
 * BookCut Studio — Left Render Settings Drawer, Preset Ribbon & Photo/Video Export Config (`ui.deliver`).
 *
 * Renders the left-hand Render Settings panel on the Deliver Page, including the horizontal Preset
 * Ribbon (`1080p`/`2160p` UHD badges), Single Clip vs Individual Clips mode switch, Filename & `%Token`
 * builder, output Location picker & MediaStore toggle, Photo album export format/scale/watermark controls,
 * Video/Audio/File codec tab host, and the `Add to Render Queue` validation & job-creation button.
 *
 * 日本語:
 * BookCut Studio の左側レンダー設定パネル＆プリセットリボン（`ui.deliver`）。
 * 水平スクロール式プリセットリボン、単一クリップ／個別クリップ書き出し切替、トークン対応ファイル名＆出力先設定、
 * 写真アルバム書き出し設定（形式・スケール・透かし）、Video／Audio／File 詳細タブホスト、
 * および `Add to Render Queue`（レンダーキューへ追加）アクションを提供します。
 */
package io.github.bookcut.studio.ui.deliver

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Left-hand Render Settings drawer hosting the Preset Ribbon, output filename/location builder, Photo/Video tabs, and queue button.
 * 日本語: プリセットリボン・出力ファイル名／保存先設定・ビデオ／オーディオ／ファイル詳細タブ・キュー追加ボタンを備える左パネル。
 */
@Composable
internal fun DeliverRenderSettingsPanel(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    settings: DeliverRenderSettings,
    fps: Double,
    defaultExportDir: String,
    editingJobId: String?,
    onClearEditingJob: () -> Unit,
    dataBurnInTimecode: Boolean,
    onToggleBurnIn: (Boolean) -> Unit,
    controller: ResolveController
) {
    val context = LocalContext.current
    var presetDropdownOpen by remember { mutableStateOf(false) }
    var activeCustomPresetId by remember(project.id) { mutableStateOf<String?>(null) }
    var showSavePresetRow by remember { mutableStateOf(false) }
    var newCustomPresetName by remember { mutableStateOf("") }
    var showSaveAsNewPresetModal by remember { mutableStateOf(false) }
    var saveAsNewPresetModalName by remember { mutableStateOf("") }
    var saveAsNewPresetModalSource by remember { mutableStateOf<DeliverRenderSettings?>(null) }

    val tlW = remember(timeline.useCustomSettings, timeline.customWidth, project.settings.timelineResolutionWidth) {
        val raw = if (timeline.useCustomSettings) timeline.customWidth else project.settings.timelineResolutionWidth
        raw.coerceIn(256, 3840)
    }
    val tlH = remember(timeline.useCustomSettings, timeline.customHeight, project.settings.timelineResolutionHeight) {
        val raw = if (timeline.useCustomSettings) timeline.customHeight else project.settings.timelineResolutionHeight
        raw.coerceIn(256, 3840)
    }

    if (showSaveAsNewPresetModal) {
        AlertDialog(
            onDismissRequest = { showSaveAsNewPresetModal = false },
            containerColor = ResolveColors.PanelHeaderBg,
            title = {
                Text("Save As New Preset", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Preset Name:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    ResolveTextField(
                        value = saveAsNewPresetModalName,
                        onValueChange = { saveAsNewPresetModalName = it },
                        placeholder = "Custom Deliver Preset",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                ResolvePillButton(
                    text = "Save Preset",
                    isPrimaryAccent = true,
                    onClick = {
                        val trimmed = saveAsNewPresetModalName.trim().ifBlank {
                            "Custom Preset ${project.customDeliverPresets.size + 1}"
                        }
                        val srcSettings = (saveAsNewPresetModalSource ?: settings).copy(
                            preset = DeliverPresetType.CUSTOM_EXPORT
                        )
                        val created = CustomDeliverPreset(
                            id = "cpreset_${UUID.randomUUID().toString().take(8)}",
                            name = trimmed,
                            settings = srcSettings
                        )
                        activeCustomPresetId = created.id
                        showSaveAsNewPresetModal = false
                        saveAsNewPresetModalName = ""
                        saveAsNewPresetModalSource = null
                        controller.mutateProject(null, "Saved Custom Deliver Preset '$trimmed'") { proj ->
                            proj.copy(
                                customDeliverPresets = proj.customDeliverPresets + created,
                                deliverSettings = srcSettings
                            )
                        }
                    }
                )
            },
            dismissButton = {
                ResolvePillButton(
                    text = "Cancel",
                    onClick = { showSaveAsNewPresetModal = false }
                )
            }
        )
    }

    val rangeFrames = remember(
        timeline.durationFrames,
        timeline.clips,
        timeline.markInFrame,
        timeline.markOutFrame,
        settings.renderEntireTimeline
    ) {
        val totalTlFrames = maxOf(
            timeline.clips.maxOfOrNull { it.recordEndFrame } ?: 0L,
            timeline.durationFrames,
            1L
        )
        if (settings.renderEntireTimeline || (timeline.markInFrame == null && timeline.markOutFrame == null)) {
            totalTlFrames
        } else {
            val inF = (timeline.markInFrame ?: 0L).coerceAtLeast(0L)
            val outF = when {
                timeline.markOutFrame == null -> maxOf(totalTlFrames, inF + 1L)
                timeline.markOutFrame >= inF -> maxOf(timeline.markOutFrame, inF + 1L)
                else -> maxOf(totalTlFrames, inF + 1L)
            }
            (outF - inF).coerceAtLeast(1L)
        }
    }
    val stemCount = remember(
        timeline.tracks,
        settings.preset,
        settings.exportVideo,
        settings.exportAudio,
        settings.outputAudioSource,
        settings.renderOneTrackPerChannel
    ) {
        val enabledAudioTracks = timeline.tracks.count { it.type == TrackType.AUDIO && it.isEnabled }.coerceAtLeast(1)
        when {
            settings.preset == DeliverPresetType.PRO_TOOLS -> enabledAudioTracks
            !settings.exportVideo && settings.exportAudio && settings.format.equals("WAV", ignoreCase = true) -> {
                val perStemFiles = if (settings.renderOneTrackPerChannel) 2 else 1
                val extraAllTracks = if (settings.outputAudioSource.equals("All Timeline Tracks", ignoreCase = true)) {
                    enabledAudioTracks * perStemFiles
                } else {
                    0
                }
                (if (settings.renderOneTrackPerChannel) 3 else 1) + extraAllTracks
            }
            else -> 1
        }
    }
    val durationSeconds = rangeFrames.toDouble() / fps.coerceAtLeast(1.0)
    val estimatedMb = settings.estimatedSizeMegabytes(durationSeconds, stemCount)

    val previewClip = remember(timeline.clips, state.selectedTimelineClipIds) {
        timeline.clips.firstOrNull { it.id in state.selectedTimelineClipIds }
            ?: timeline.clips.firstOrNull { it.trackType == TrackType.VIDEO }
            ?: timeline.clips.firstOrNull()
    }
    val previewMedia = remember(project.mediaPool, previewClip) {
        previewClip?.mediaPoolItemId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
    }

    val activeCustomPreset = project.customDeliverPresets.firstOrNull { it.id == activeCustomPresetId }

    Column(
        modifier = Modifier
            .width(362.dp)
            .fillMaxHeight()
            .background(ResolveColors.PanelBodyBg)
    ) {
        // Panel Header + Save / Delete Custom Preset Controls
        ResolvePanelHeader(
            title = rStr("Render Settings", "レンダー設定"),
            subtitle = activeCustomPreset?.name ?: settings.preset.displayName
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (activeCustomPreset != null) {
                    Text(
                        text = rStr("Delete Preset", "プリセット削除"),
                        fontSize = 9.sp,
                        color = ResolveColors.CoralRed,
                        modifier = Modifier.clickable {
                            val delId = activeCustomPreset.id
                            val delName = activeCustomPreset.name
                            activeCustomPresetId = null
                            controller.mutateProject(null, "Deleted Custom Preset '$delName'") { proj ->
                                proj.copy(customDeliverPresets = proj.customDeliverPresets.filterNot { it.id == delId })
                            }
                        }
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.ElevatedCardBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            showSavePresetRow = !showSavePresetRow
                            if (newCustomPresetName.isBlank()) {
                                newCustomPresetName = "${settings.format} ${settings.width}x${settings.height}"
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(rStr("+ Save Preset", "+ プリセット保存"), fontSize = 9.sp, color = ResolveColors.TextPrimary)
                }
            }
        }

        // Inline Save As New Preset Creator Bar
        if (showSavePresetRow) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.SubToolbarBg)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ResolveTextField(
                    value = newCustomPresetName,
                    onValueChange = { newCustomPresetName = it },
                    placeholder = "Custom Preset Name",
                    modifier = Modifier.weight(1f)
                )
                ResolvePillButton(
                    text = "Save",
                    isPrimaryAccent = true,
                    height = 24.dp,
                    onClick = {
                        val trimmed = newCustomPresetName.trim().ifBlank {
                            "Custom Preset ${project.customDeliverPresets.size + 1}"
                        }
                        val created = CustomDeliverPreset(
                            id = "cpreset_${UUID.randomUUID().toString().take(8)}",
                            name = trimmed,
                            settings = settings.copy(preset = DeliverPresetType.CUSTOM_EXPORT)
                        )
                        activeCustomPresetId = created.id
                        showSavePresetRow = false
                        newCustomPresetName = ""
                        controller.mutateProject(null, "Saved Custom Deliver Preset '$trimmed'") { proj ->
                            proj.copy(customDeliverPresets = proj.customDeliverPresets + created)
                        }
                    }
                )
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Cancel Save Preset",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable { showSavePresetRow = false }
                )
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
        }

        // Top Deliver Preset Ribbon (Built-In + User Custom Presets)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.GlobalBarBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // User-saved custom presets first when present
            project.customDeliverPresets.forEach { customPreset ->
                val selected = activeCustomPresetId == customPreset.id
                var customCardMenuOpen by remember(customPreset.id) { mutableStateOf(false) }
                var customCardMenuOffset by remember(customPreset.id) { mutableStateOf(Offset.Zero) }
                Box(
                    modifier = Modifier.desktopContextMenu { offsetPx ->
                        customCardMenuOffset = offsetPx
                        customCardMenuOpen = true
                    }
                ) {
                    Column(
                        modifier = Modifier
                            .width(96.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (selected) ResolveColors.CoralRedDim else ResolveColors.SubToolbarBg)
                            .border(
                                width = if (selected) 1.2.dp else 0.6.dp,
                                color = if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                shape = RoundedCornerShape(4.dp)
                            )
                            .clickable {
                                activeCustomPresetId = customPreset.id
                                mutateDeliverSettings(controller, "Loaded Custom Preset: ${customPreset.name}") {
                                    customPreset.settings
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = customPreset.name,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Delete Custom Preset",
                                tint = ResolveColors.TextMuted,
                                modifier = Modifier
                                    .size(11.dp)
                                    .clickable {
                                        if (activeCustomPresetId == customPreset.id) {
                                            activeCustomPresetId = null
                                        }
                                        controller.mutateProject(null, "Deleted Custom Preset '${customPreset.name}'") { proj ->
                                            proj.copy(
                                                customDeliverPresets = proj.customDeliverPresets.filterNot { it.id == customPreset.id }
                                            )
                                        }
                                    }
                            )
                        }
                        Text(
                            text = "User • ${customPreset.settings.format}",
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.FairlightEqCyan,
                            maxLines = 1
                        )
                    }

                    ResolveCursorContextMenu(
                        expanded = customCardMenuOpen,
                        cursorOffsetPx = customCardMenuOffset,
                        onDismissRequest = { customCardMenuOpen = false },
                        items = listOf(
                            ResolveContextMenuEntry(
                                label = "Load Preset",
                                isDividerAfter = true,
                                onClick = {
                                    activeCustomPresetId = customPreset.id
                                    mutateDeliverSettings(controller, "Loaded Custom Preset: ${customPreset.name}") {
                                        customPreset.settings
                                    }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Save As New Preset...",
                                onClick = {
                                    saveAsNewPresetModalName = "${customPreset.name} Copy"
                                    saveAsNewPresetModalSource = customPreset.settings
                                    showSaveAsNewPresetModal = true
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Update Current Preset",
                                onClick = {
                                    val updatedSettings = settings.copy(preset = DeliverPresetType.CUSTOM_EXPORT)
                                    activeCustomPresetId = customPreset.id
                                    controller.mutateProject(null, "Updated Custom Preset '${customPreset.name}'") { proj ->
                                        proj.copy(
                                            customDeliverPresets = proj.customDeliverPresets.map { cp ->
                                                if (cp.id == customPreset.id) cp.copy(settings = updatedSettings) else cp
                                            }
                                        )
                                    }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Export Preset (.drpreset)...",
                                isDividerAfter = true,
                                onClick = {
                                    exportDeliverPresetDrpresetFile(
                                        defaultExportDir = defaultExportDir,
                                        targetDirSetting = settings.targetDirectory,
                                        presetName = customPreset.name,
                                        presetSettings = customPreset.settings,
                                        controller = controller,
                                        context = context
                                    )
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Delete Preset",
                                onClick = {
                                    if (activeCustomPresetId == customPreset.id) {
                                        activeCustomPresetId = null
                                    }
                                    controller.mutateProject(null, "Deleted Custom Preset '${customPreset.name}'") { proj ->
                                        proj.copy(
                                            customDeliverPresets = proj.customDeliverPresets.filterNot { it.id == customPreset.id }
                                        )
                                    }
                                }
                            )
                        )
                    )
                }
            }

            // Built-in Deliver Ribbon Presets (including 4K UHD 2160p)
            DELIVER_RIBBON_PRESETS.forEach { item ->
                val selected = activeCustomPresetId == null && settings.preset == item.presetType
                var builtInMenuOpen by remember(item.presetType) { mutableStateOf(false) }
                var builtInMenuOffset by remember(item.presetType) { mutableStateOf(Offset.Zero) }
                Box(
                    modifier = Modifier.desktopContextMenu { offsetPx ->
                        builtInMenuOffset = offsetPx
                        builtInMenuOpen = true
                    }
                ) {
                    Column(
                        modifier = Modifier
                            .width(if (item.is4kUhd) 104.dp else 92.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (selected) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                            .border(
                                width = if (selected) 1.2.dp else 0.6.dp,
                                color = if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                shape = RoundedCornerShape(4.dp)
                            )
                            .clickable {
                                activeCustomPresetId = null
                                mutateDeliverSettings(
                                    controller,
                                    "Deliver Preset: ${item.label}"
                                ) { cur -> applyBuiltInPreset(cur, item.presetType, tlW, tlH, fps) }
                            }
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.label,
                                fontSize = 9.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (item.is4kUhd) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color(0xFF0E3A4A))
                                        .border(0.5.dp, ResolveColors.FairlightEqCyan, RoundedCornerShape(2.dp))
                                        .padding(horizontal = 3.dp, vertical = 0.5.dp)
                                ) {
                                    Text(
                                        text = "4K UHD",
                                        fontSize = 6.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = ResolveColors.FairlightEqCyan
                                    )
                                }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            if (item.is4kUhd) {
                                Icon(
                                    imageVector = Icons.Default.Videocam,
                                    contentDescription = "4K UHD",
                                    tint = ResolveColors.FairlightEqCyan,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                            Text(
                                text = item.subtitle,
                                fontSize = 8.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (item.is4kUhd) ResolveColors.FairlightEqCyan else ResolveColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    ResolveCursorContextMenu(
                        expanded = builtInMenuOpen,
                        cursorOffsetPx = builtInMenuOffset,
                        onDismissRequest = { builtInMenuOpen = false },
                        items = listOf(
                            ResolveContextMenuEntry(
                                label = "Load Preset",
                                isDividerAfter = true,
                                onClick = {
                                    activeCustomPresetId = null
                                    mutateDeliverSettings(
                                        controller,
                                        "Deliver Preset: ${item.label}"
                                    ) { cur -> applyBuiltInPreset(cur, item.presetType, tlW, tlH, fps) }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Save As New Preset...",
                                onClick = {
                                    val resolvedSettings = applyBuiltInPreset(settings, item.presetType, tlW, tlH, fps)
                                    saveAsNewPresetModalName = "${item.label} Custom"
                                    saveAsNewPresetModalSource = resolvedSettings
                                    showSaveAsNewPresetModal = true
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Export Preset (.drpreset)...",
                                onClick = {
                                    val resolvedSettings = applyBuiltInPreset(settings, item.presetType, tlW, tlH, fps)
                                    exportDeliverPresetDrpresetFile(
                                        defaultExportDir = defaultExportDir,
                                        targetDirSetting = settings.targetDirectory,
                                        presetName = item.label,
                                        presetSettings = resolvedSettings,
                                        controller = controller,
                                        context = context
                                    )
                                }
                            )
                        )
                    )
                }
            }
        }
        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        // Scrollable Body
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Full Preset Selector Dropdown (All 18 Built-in Presets + Custom Presets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Preset", fontSize = 11.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(74.dp))
                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(27.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.InputFieldBg)
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .clickable { presetDropdownOpen = true }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = activeCustomPreset?.let { "${it.name} (Custom)" } ?: settings.preset.displayName,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = ResolveColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Select Export Preset",
                            tint = ResolveColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = presetDropdownOpen,
                        onDismissRequest = { presetDropdownOpen = false },
                        containerColor = ResolveColors.PanelHeaderBg,
                        modifier = Modifier.heightIn(max = 380.dp)
                    ) {
                        if (project.customDeliverPresets.isNotEmpty()) {
                            project.customDeliverPresets.forEach { cp ->
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "★ ${cp.name}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = ResolveColors.FairlightEqCyan
                                            )
                                            Text(
                                                text = cp.settings.format,
                                                fontSize = 9.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = ResolveColors.TextMuted
                                            )
                                        }
                                    },
                                    onClick = {
                                        activeCustomPresetId = cp.id
                                        mutateDeliverSettings(controller, "Loaded Custom Preset: ${cp.name}") { cp.settings }
                                        presetDropdownOpen = false
                                    }
                                )
                            }
                            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                        }
                        DeliverPresetType.entries.forEach { preset ->
                            val isSelected = activeCustomPresetId == null && settings.preset == preset
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = preset.displayName,
                                            fontSize = 11.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (isSelected) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                        )
                                        Text(
                                            text = when (preset) {
                                                DeliverPresetType.TIKTOK_1080P -> "1080×1920"
                                                DeliverPresetType.YOUTUBE_2160P, DeliverPresetType.VIMEO_2160P -> "3840×2160 UHD"
                                                else -> preset.defaultFormat
                                            },
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (preset == DeliverPresetType.YOUTUBE_2160P || preset == DeliverPresetType.VIMEO_2160P) {
                                                ResolveColors.FairlightEqCyan
                                            } else ResolveColors.TextMuted
                                        )
                                    }
                                },
                                onClick = {
                                    activeCustomPresetId = null
                                    val previewed = applyBuiltInPreset(settings, preset, tlW, tlH, fps)
                                    mutateDeliverSettings(
                                        controller,
                                        "Deliver Preset: ${preset.displayName} (${previewed.width}×${previewed.height})"
                                    ) { cur -> applyBuiltInPreset(cur, preset, tlW, tlH, fps) }
                                    presetDropdownOpen = false
                                }
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            // 2. Global Output Target Fields: File Name, Location + Browse, Single vs Individual Clips
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("File Name", fontSize = 11.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(68.dp))
                if (settings.useSourceName) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.InputFieldBg)
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(ResolveColors.TokenChipBg)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Source Name", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = ResolveColors.TextPrimary)
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Switch to Custom Filename",
                                tint = ResolveColors.TextSecondary,
                                modifier = Modifier
                                    .size(11.dp)
                                    .clickable {
                                        mutateDeliverSettings(controller) {
                                            it.copy(useSourceName = false, useTimelineNameToken = false)
                                        }
                                    }
                            )
                        }
                    }
                } else if (settings.useTimelineNameToken) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.InputFieldBg)
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(ResolveColors.TokenChipBg)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Timeline Name", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = ResolveColors.TextPrimary)
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Switch to Custom Filename",
                                tint = ResolveColors.TextSecondary,
                                modifier = Modifier
                                    .size(11.dp)
                                    .clickable {
                                        mutateDeliverSettings(controller) {
                                            it.copy(useTimelineNameToken = false, customFileName = timeline.name)
                                        }
                                    }
                            )
                        }
                        Text(
                            text = "(${timeline.name})",
                            fontSize = 9.sp,
                            color = ResolveColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    ResolveTextField(
                        value = settings.customFileName,
                        onValueChange = { name -> mutateDeliverSettings(controller) { it.copy(customFileName = name) } },
                        placeholder = "%TimelineName",
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .height(26.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.TokenChipBg)
                            .clickable {
                                controller.updateUi { it.copy(deliverActiveTab = "File") }
                            }
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("%", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                    }
                }
            }

            // Location + [Browse]
            val locationDisplay = formatDeliverLocationDisplay(settings.targetDirectory, defaultExportDir)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Location", fontSize = 11.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(68.dp))
                ResolveTextField(
                    value = locationDisplay,
                    onValueChange = { dir ->
                        val nextDir = if (dir.trim() == DEFAULT_MEDIASTORE_LOCATION_LABEL) "" else dir
                        mutateDeliverSettings(controller) { it.copy(targetDirectory = nextDir) }
                    },
                    monospace = true,
                    modifier = Modifier.weight(1f)
                )
                ResolvePillButton(
                    text = "Browse",
                    height = 25.dp,
                    onClick = {
                        controller.requestBrowseExportDirectory(forPhotoExport = false)
                    }
                )
            }

            // Render Mode: (•) Single clip  ( ) Individual clips
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Render", fontSize = 11.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(64.dp))
                DeliverRadioOption(
                    label = "Single clip",
                    selected = settings.renderSingleClip,
                    onClick = { mutateDeliverSettings(controller) { it.copy(renderSingleClip = true) } }
                )
                DeliverRadioOption(
                    label = "Individual clips",
                    selected = !settings.renderSingleClip,
                    onClick = {
                        mutateDeliverSettings(controller) {
                            it.copy(
                                renderSingleClip = false,
                                useSourceName = if (!it.customFileName.contains('%')) true else it.useSourceName,
                                subtitleMode = if (it.subtitleMode.contains("Burn", ignoreCase = true)) {
                                    "As separate SRT file"
                                } else {
                                    it.subtitleMode
                                }
                            )
                        }
                    }
                )
            }

            if (!settings.renderSingleClip) {
                ResolveParameterSlider(
                    label = "Frame Handles",
                    value = settings.frameHandles.coerceIn(0, 120).toFloat(),
                    valueRange = 0f..120f,
                    onValueChange = { v ->
                        mutateDeliverSettings(controller) { it.copy(frameHandles = v.roundToInt().coerceIn(0, 120)) }
                    },
                    defaultValue = 0f,
                    decimals = 0
                )
            }

            // 3. Sub-Tabs: Video | Audio | File (`state.deliverActiveTab`)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(ResolveColors.PanelHeaderBg),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    "Video" to rStr("Video", "ビデオ"),
                    "Audio" to rStr("Audio", "オーディオ"),
                    "File" to rStr("File", "ファイル")
                ).forEach { (tab, tabLabel) ->
                    val active = state.deliverActiveTab == tab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(if (active) ResolveColors.ElevatedCardBg else Color.Transparent)
                            .clickable { controller.updateUi { it.copy(deliverActiveTab = tab) } },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tabLabel,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted
                        )
                        if (active) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth(0.6f)
                                    .height(2.dp)
                                    .background(ResolveColors.CoralRed)
                            )
                        }
                    }
                }
            }

            // Active Tab Controls
            when (state.deliverActiveTab) {
                "Video" -> DeliverVideoSettingsTab(
                    project = project,
                    timeline = timeline,
                    fps = fps,
                    settings = settings,
                    dataBurnInTimecode = dataBurnInTimecode,
                    onToggleBurnIn = onToggleBurnIn,
                    controller = controller
                )
                "Audio" -> DeliverAudioSettingsTab(
                    timeline = timeline,
                    settings = settings,
                    controller = controller
                )
                "File" -> DeliverFileSettingsTab(
                    project = project,
                    timeline = timeline,
                    previewClip = previewClip,
                    previewMedia = previewMedia,
                    settings = settings,
                    fps = fps,
                    controller = controller
                )
            }
        }

        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

        // Sticky Footer: `Estimated File Size XX.X MB` + `[Add to Render Queue]`
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(rStr("Estimated File Size", "推定ファイルサイズ"), fontSize = 9.sp, color = ResolveColors.TextMuted)
                Text(
                    text = if (settings.preset.isTimelineMetadataExport && settings.preset != DeliverPresetType.PRO_TOOLS) {
                        "< 0.1 MB (XML/EDL)"
                    } else {
                        "$estimatedMb MB"
                    },
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (editingJobId != null) {
                    Text(
                        text = rStr("Cancel", "キャンセル"),
                        fontSize = 10.sp,
                        color = ResolveColors.TextMuted,
                        modifier = Modifier.clickable(onClick = onClearEditingJob)
                    )
                }
                ResolvePillButton(
                    text = if (editingJobId != null) {
                        rStr("Update Job", "ジョブを更新")
                    } else {
                        rStr("Add to Render Queue", "レンダーキューに追加")
                    },
                    isPrimaryAccent = true,
                    onClick = {
                        val rawDir = settings.targetDirectory.trim()
                        val isSafDir = rawDir.startsWith("content://", ignoreCase = true)
                        val localOutDir = if (rawDir.isBlank() || isSafDir) defaultExportDir else rawDir
                        val editingJob = editingJobId?.let { id -> project.renderQueue.firstOrNull { it.id == id } }
                        val targetTl = editingJob?.let { ej ->
                            project.timelines.firstOrNull { ej.timelineId.isNotBlank() && it.id == ej.timelineId }
                                ?: project.timelines.firstOrNull { it.name == ej.timelineName }
                        } ?: (project.activeTimeline ?: timeline)
                        val targetClip = if (targetTl.id == timeline.id) {
                            previewClip
                        } else {
                            targetTl.clips.firstOrNull { it.trackType == TrackType.VIDEO } ?: targetTl.clips.firstOrNull()
                        }
                        val targetMedia = targetClip?.mediaPoolItemId?.let { mid ->
                            project.mediaPool.firstOrNull { it.id == mid }
                        }
                        val rawTemplate = when {
                            settings.useSourceName -> targetMedia?.name?.substringBeforeLast('.') ?: targetClip?.name ?: targetTl.name
                            settings.useTimelineNameToken -> targetTl.name
                            else -> settings.customFileName.ifBlank { targetTl.name }
                        }
                        val digits = settings.filenameDigits.coerceIn(3, 8)
                        val expandedStem = DeliverRenderEngine.resolveDeliverFilename(
                            rawTemplate = "${settings.filePrefix}${rawTemplate}${settings.fileSuffix}",
                            project = project,
                            timeline = targetTl,
                            clip = targetClip,
                            mediaItem = targetMedia,
                            width = settings.width,
                            height = settings.height,
                            fps = settings.frameRate,
                            codec = settings.videoCodec,
                            filenameDigits = digits
                        )
                        val baseName = expandedStem.ifBlank { "Untitled" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val ext = extensionForFormat(
                            format = settings.format,
                            preset = settings.preset,
                            videoCodec = settings.videoCodec,
                            exportVideo = settings.exportVideo,
                            audioCodec = settings.audioCodec
                        )
                        val preservedCustomName = if (!settings.useTimelineNameToken && !settings.useSourceName) {
                            settings.customFileName
                                .replace("%TimelineName", "%Timeline Name", ignoreCase = true)
                                .replace("%ClipName", "%Clip Name", ignoreCase = true)
                                .replace("%FPS", "%Frame Rate", ignoreCase = true)
                                .replace("%ReelName", "%Reel Name", ignoreCase = true)
                                .replace(Regex("(?i)%Version(?!\\s*Name)"), "%Version Name")
                        } else {
                            rawTemplate
                        }
                        val resolvedSettings = settings.copy(
                            targetDirectory = if (isSafDir || rawDir.isBlank()) rawDir else localOutDir,
                            customFileName = preservedCustomName
                        )
                        val displayDir = formatDeliverLocationDisplay(rawDir, defaultExportDir)
                        val subPrefix = if (settings.fileSubfolder.isNotBlank()) "${settings.fileSubfolder.trim('/')}/" else ""
                        val activeTl = project.activeTimeline ?: timeline

                        if (editingJobId != null) {
                            val outPath = "$localOutDir/$subPrefix$baseName.$ext"
                            controller.mutateProject(null, "Updated Render Queue Job") { proj ->
                                val snapTl = proj.activeTimeline ?: activeTl
                                proj.copy(
                                    deliverSettings = resolvedSettings,
                                    renderQueue = proj.renderQueue.map { j ->
                                        if (j.id == editingJobId) {
                                            val jobTlInProj = proj.timelines.firstOrNull { j.timelineId.isNotBlank() && it.id == j.timelineId }
                                                ?: proj.timelines.firstOrNull { it.name == j.timelineName }
                                            val sameTimeline = (jobTlInProj != null && jobTlInProj.id == snapTl.id) ||
                                                (j.timelineId.isNotBlank() && j.timelineId == snapTl.id) ||
                                                (j.timelineId.isBlank() && j.timelineName == snapTl.name)
                                            val nextMarkIn = when {
                                                resolvedSettings.renderEntireTimeline -> null
                                                sameTimeline -> snapTl.markInFrame
                                                else -> j.markInFrameSnapshot
                                            }
                                            val nextMarkOut = when {
                                                resolvedSettings.renderEntireTimeline -> null
                                                sameTimeline -> snapTl.markOutFrame
                                                else -> j.markOutFrameSnapshot
                                            }
                                            j.copy(
                                                timelineId = j.timelineId.ifBlank { jobTlInProj?.id ?: if (sameTimeline) snapTl.id else "" },
                                                timelineName = jobTlInProj?.name ?: j.timelineName,
                                                settings = resolvedSettings,
                                                outputFilePath = outPath,
                                                publishedUri = "",
                                                state = RenderJobState.READY,
                                                progressPercent = 0,
                                                errorMessage = null,
                                                markInFrameSnapshot = nextMarkIn,
                                                markOutFrameSnapshot = nextMarkOut
                                            )
                                        } else j
                                    }
                                )
                            }
                            onClearEditingJob()
                        } else {
                            val nextJobNum = (project.renderQueue.maxOfOrNull { it.jobNumber } ?: 0) + 1
                            val needsUnique = settings.useUniqueFilenames ||
                                project.renderQueue.any { it.outputFilePath.endsWith("/$baseName.$ext") }
                            val suffix = if (needsUnique) "_%0${digits}d".format(Locale.US, nextJobNum) else ""
                            val fileName = "${baseName}${suffix}.$ext"
                            val outPath = "$localOutDir/$subPrefix$fileName"
                            val newJob = RenderQueueJob(
                                id = "job_${UUID.randomUUID().toString().take(8)}",
                                jobNumber = nextJobNum,
                                projectName = project.name,
                                timelineId = activeTl.id,
                                timelineName = activeTl.name,
                                settings = resolvedSettings,
                                outputFilePath = outPath,
                                state = RenderJobState.READY,
                                markInFrameSnapshot = if (resolvedSettings.renderEntireTimeline) null else activeTl.markInFrame,
                                markOutFrameSnapshot = if (resolvedSettings.renderEntireTimeline) null else activeTl.markOutFrame
                            )
                            controller.mutateProject(null, "Added Job $nextJobNum to Render Queue -> $displayDir/$subPrefix$fileName") { proj ->
                                val snapTl = proj.activeTimeline ?: activeTl
                                proj.copy(
                                    deliverSettings = resolvedSettings,
                                    renderQueue = proj.renderQueue + newJob.copy(
                                        timelineId = snapTl.id,
                                        timelineName = snapTl.name,
                                        markInFrameSnapshot = if (resolvedSettings.renderEntireTimeline) null else snapTl.markInFrame,
                                        markOutFrameSnapshot = if (resolvedSettings.renderEntireTimeline) null else snapTl.markOutFrame
                                    )
                                )
                            }
                            controller.updateUi { it.copy(deliverShowRenderQueue = true) }
                        }
                    }
                )
            }
        }
    }
}
