/**
 * Inline File/Mark utility dialogs and Audio routing, normalization, link-group, and VCA dialogs
 * launched from the BookCut Studio top menu bar.
 *
 * Hosts [NewProjectFolderInlineDialog], [SaveProjectAsInlineDialog], [MediaManagementModalDialog],
 * [CreateSubclipInlineDialog], [FairlightPatchIoDialog], [FairlightNormalizeAudioDialog] (Peak / ITU-R BS.1770-4 /
 * EBU R128), [FairlightBusFormatDialog], [FairlightBusAssignDialog], [FairlightLinkGroupDialog], and [FairlightVcaGroupsDialog].
 *
 * 【日本語】
 * トップメニューバーから起動されるファイル／マーク系インラインダイアログおよびオーディオ（パッチ入出力、ラウドネス正規化、
 * バス構成・割り当て、リンクグループ、VCAグループ）設定ダイアログ群。
 * メディア管理（プロジェクト整理・トランスコード）、サブクリップ作成、オーディオI/Oルーティング、BS.1770-4／EBU R128準拠の正規化、
 * マルチバス構成、VCAフェーダーグループ管理を提供します。
 */
package io.github.bookcut.studio.ui.chrome

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveDesktopDialog
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.ui.fairlight.ensureChannelStripsForTracks
import java.util.UUID
import kotlin.math.roundToInt

// ============================================================================
// INLINE MENU & AUDIO UTILITY DIALOGS / ファイル・マーク・オーディオ設定ダイアログ群
// ============================================================================

/**
 * Inline modal prompt for creating a new folder inside the Project Manager hierarchy (`File > New Folder...`).
 *
 * 【日本語】プロジェクトマネージャー階層内に新規フォルダを作成するインラインダイアログ（`File > New Folder...`）。
 */
@Composable
internal fun NewProjectFolderInlineDialog(
    existingFolders: List<String>,
    onCreateFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var folderName by remember { mutableStateOf("Folder ${existingFolders.size + 1}") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("New Project Folder", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Folder Name in Project Manager", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                ResolveTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    placeholder = "Commercials / Episode 1",
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Cancel", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Create Folder",
                        isPrimaryAccent = true,
                        enabled = folderName.isNotBlank(),
                        onClick = { onCreateFolder(folderName) }
                    )
                }
            }
        }
    }
}

/**
 * Inline modal prompt for duplicating/saving the active project under a new title (`File > Save Project As...`).
 *
 * 【日本語】現在のプロジェクトに新しい名前を付けて複製保存するインラインダイアログ（`File > Save Project As...`）。
 */
@Composable
internal fun SaveProjectAsInlineDialog(
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("Save Project As", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Project Name", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                ResolveTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "Untitled Project Copy",
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Cancel", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Save",
                        isPrimaryAccent = true,
                        enabled = name.isNotBlank(),
                        onClick = { onConfirm(name.trim()) }
                    )
                }
            }
        }
    }
}

/**
 * Media Management modal (`File > Media Management...`) supporting Entire Project, Timelines, or Clips scope,
 * Copy vs Transcode operations, unused media trimming, handle frames, and storage size estimation.
 *
 * 【日本語】
 * プロジェクト全体・タイムライン・クリップ単位でのメディア収集コピー／トランスコードおよび未使用メディア整理を行う
 * メディア管理モーダル（`File > Media Management...`）。
 */
@Composable
internal fun MediaManagementModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val project = state.activeProject
    var scopeTab by remember { mutableStateOf("Entire Project") } // Entire Project, Timelines, Clips
    var operationMode by remember { mutableStateOf("Copy") } // Copy, Transcode
    var usedMediaOnly by remember { mutableStateOf(true) }
    var trimHandlesFrames by remember { mutableStateOf("24") }
    var destination by remember { mutableStateOf("${project.settings.projectMediaLocation}/Managed_${project.name.replace(' ', '_')}") }

    val clipCount = when (scopeTab) {
        "Timelines" -> project.activeTimeline?.clips?.mapNotNull { it.mediaPoolItemId }?.distinct()?.size ?: 0
        "Clips" -> state.selectedMediaPoolItemIds.size.coerceAtLeast(1)
        else -> project.mediaPool.size
    }
    val estMb = (clipCount * (if (operationMode == "Transcode") 48 else 85) * (if (usedMediaOnly) 0.55f else 1.0f)).roundToInt()

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("Media Management — ${project.name}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Entire Project", "Timelines", "Clips").forEach { tab ->
                        ResolvePillButton(
                            text = tab,
                            isPrimaryAccent = scopeTab == tab,
                            onClick = { scopeTab = tab }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Operation:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    listOf("Copy", "Transcode").forEach { op ->
                        ResolvePillButton(
                            text = op,
                            isPrimaryAccent = operationMode == op,
                            onClick = { operationMode = op },
                            height = 24.dp
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { usedMediaOnly = !usedMediaOnly }
                ) {
                    Checkbox(checked = usedMediaOnly, onCheckedChange = { usedMediaOnly = it }, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Copy/Transcode only used media and trim keeping", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                    Spacer(Modifier.width(6.dp))
                    ResolveTextField(
                        value = trimHandlesFrames,
                        onValueChange = { trimHandlesFrames = it.filter(Char::isDigit) },
                        monospace = true,
                        modifier = Modifier.width(48.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("frame handles", fontSize = 11.sp, color = ResolveColors.TextMuted)
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Destination Folder", fontSize = 10.sp, color = ResolveColors.TextMuted)
                    ResolveTextField(value = destination, onValueChange = { destination = it }, modifier = Modifier.fillMaxWidth())
                }

                Text(
                    text = "Summary: $clipCount media item(s) • Est. Output Size: ~$estMb MB",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextSecondary
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Close", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Start",
                        isPrimaryAccent = true,
                        enabled = destination.isNotBlank(),
                        onClick = {
                            val handles = if (usedMediaOnly) (trimHandlesFrames.toIntOrNull() ?: 24) else 0
                            val destTrimmed = destination.trim()
                            onDismiss()
                            controller.executeMediaManagementJob(
                                scope = scopeTab,
                                mode = operationMode,
                                destinationDir = destTrimmed,
                                trimHandlesFrames = handles
                            )
                        }
                    )
                }
            }
        }
    }
}

/**
 * Create Subclip dialog (`Mark > Create Subclip...`, `Alt+B`) extracting the active Source Viewer In/Out range
 * into an independent Media Pool subclip item.
 *
 * 【日本語】ソースビューアのイン／アウト範囲から独立したサブクリップをメディアプールに生成するダイアログ（`Alt+B`）。
 */
@Composable
internal fun CreateSubclipInlineDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val project = state.activeProject
    val srcItem = remember(project.mediaPool, state.sourceViewerMediaId, state.selectedMediaPoolItemIds) {
        val srcId = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull()
        project.mediaPool.firstOrNull { it.id == srcId }
            ?: project.mediaPool.firstOrNull { it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
    }
    val initialIn = srcItem?.markInFrame ?: 0L
    val initialOut = srcItem?.markOutFrame ?: srcItem?.durationFrames ?: 120L

    var subclipName by remember(srcItem?.id) {
        val count = project.mediaPool.count { it.type == MediaItemType.SUBCLIP } + 1
        mutableStateOf("${srcItem?.name ?: "Clip"} Subclip $count")
    }
    var startFrameText by remember(srcItem?.id) { mutableStateOf(initialIn.toString()) }
    var endFrameText by remember(srcItem?.id) { mutableStateOf(initialOut.toString()) }
    var useFullExtents by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("New Subclip (Alt+B)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Source Clip: ${srcItem?.name ?: "None"}", fontSize = 11.sp, color = ResolveColors.TextMuted)
                Text("Subclip Name", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                ResolveTextField(value = subclipName, onValueChange = { subclipName = it }, modifier = Modifier.fillMaxWidth())

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Mark In (Frame)", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(
                            value = startFrameText,
                            onValueChange = { startFrameText = it.filter(Char::isDigit) },
                            enabled = !useFullExtents,
                            monospace = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Mark Out (Frame)", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(
                            value = endFrameText,
                            onValueChange = { endFrameText = it.filter(Char::isDigit) },
                            enabled = !useFullExtents,
                            monospace = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { useFullExtents = !useFullExtents }
                ) {
                    Checkbox(checked = useFullExtents, onCheckedChange = { useFullExtents = it }, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Use full clip media extents", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Cancel", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Create",
                        isPrimaryAccent = true,
                        enabled = srcItem != null && subclipName.isNotBlank(),
                        onClick = {
                            val src = srcItem ?: return@ResolvePillButton
                            val maxDur = src.durationFrames.coerceAtLeast(1L)
                            val inF = if (useFullExtents) 0L else (startFrameText.toLongOrNull() ?: 0L).coerceIn(0L, maxDur - 1L)
                            val outF = if (useFullExtents) maxDur else (endFrameText.toLongOrNull() ?: maxDur).coerceIn(inF + 1L, maxDur)
                            val subId = "sub_${UUID.randomUUID().toString().take(8)}"
                            val targetBin = state.selectedBinId.takeIf { id ->
                                id.isNotBlank() && project.bins.any { b -> b.id == id && !b.isSmartBin && !b.isPowerBin }
                            } ?: src.binId
                            val cleanName = subclipName.trim()
                            onDismiss()
                            controller.mutateProject(
                                UndoStackDomain.TIMELINE_EDITORIAL,
                                "Created Subclip '$cleanName' (${outF - inF}f)"
                            ) { proj ->
                                val subItem = src.copy(
                                    id = subId,
                                    binId = targetBin,
                                    name = cleanName,
                                    type = MediaItemType.SUBCLIP,
                                    durationFrames = (outF - inF).coerceAtLeast(1L),
                                    parentMediaId = src.parentMediaId ?: src.id,
                                    subclipInFrame = src.subclipInFrame + inF,
                                    subclipOutFrame = src.subclipInFrame + outF,
                                    markInFrame = null,
                                    markOutFrame = null
                                )
                                proj.copy(mediaPool = proj.mediaPool + subItem)
                            }
                            controller.updateUi { it.copy(selectedMediaPoolItemIds = setOf(subId), sourceViewerMediaId = subId) }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Audio Patch Input/Output matrix dialog (`Audio > Patch Input/Output...`) routing physical/system audio inputs,
 * track sends, and monitor outputs with one-click patch/unpatch controls.
 *
 * 【日本語】物理・システム音声入力、トラック入出力、モニター出力の結線を管理するオーディオパッチI/Oダイアログ。
 */
@Composable
internal fun FairlightPatchIoDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val project = state.activeProject
    val syncedStrips = remember(project.fairlightStrips, project.activeTimeline?.tracks) {
        ensureChannelStripsForTracks(project.fairlightStrips, project.activeTimeline?.tracks.orEmpty())
    }
    val audioStrips = syncedStrips.filter { !it.isBus }
    val busStrips = syncedStrips.filter { it.isBus }
    var routeTab by remember { mutableStateOf("Audio Inputs -> Track In") }

    val physicalInputs = listOf(
        "No Input",
        "Mic/Line In 1 (Built-in)",
        "Mic/Line In 2 (Built-in)",
        "USB Audio In 1-2",
        "Loopback System Audio 1-2"
    )
    val physicalOutputs = listOf(
        "Monitor Out 1-2 (Speakers)",
        "Headphones Out 3-4",
        "HDMI / DisplayPort Audio Out"
    )
    val availableBuses = (busStrips.map { it.label }.ifEmpty { listOf("Bus 1") } + "No Output").distinct()

    val draftInputByStripId = remember(syncedStrips) {
        mutableStateMapOf<String, String>().apply {
            audioStrips.forEach { put(it.id, it.inputSource) }
        }
    }
    val draftBusOutByStripId = remember(syncedStrips) {
        mutableStateMapOf<String, String>().apply {
            syncedStrips.forEach { put(it.id, it.busDestination) }
        }
    }

    var selectedSource by remember(routeTab) {
        mutableStateOf(
            when (routeTab) {
                "Audio Inputs -> Track In" -> physicalInputs[1]
                "Track Out -> Bus In" -> audioStrips.firstOrNull()?.id.orEmpty()
                else -> busStrips.firstOrNull()?.id.orEmpty()
            }
        )
    }
    var selectedDest by remember(routeTab) {
        mutableStateOf(
            when (routeTab) {
                "Audio Inputs -> Track In" -> audioStrips.firstOrNull()?.id.orEmpty()
                "Track Out -> Bus In" -> availableBuses.first()
                else -> physicalOutputs.first()
            }
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(600.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("Patch Input/Output", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Audio Inputs -> Track In", "Track Out -> Bus In", "Bus Out -> Monitor").forEach { tab ->
                        ResolvePillButton(
                            text = tab,
                            isPrimaryAccent = routeTab == tab,
                            onClick = { routeTab = tab },
                            height = 24.dp
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Source Column
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(8.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("SOURCE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextMuted)
                        when (routeTab) {
                            "Audio Inputs -> Track In" -> physicalInputs.forEach { src ->
                                val active = selectedSource == src
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.25f) else Color.Transparent)
                                        .clickable { selectedSource = src }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text(src, fontSize = 11.sp, color = ResolveColors.TextPrimary)
                                }
                            }
                            "Track Out -> Bus In" -> audioStrips.forEach { strip ->
                                val active = selectedSource == strip.id
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.25f) else Color.Transparent)
                                        .clickable { selectedSource = strip.id }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        "${strip.label}  ->  ${draftBusOutByStripId[strip.id] ?: strip.busDestination}",
                                        fontSize = 11.sp,
                                        color = ResolveColors.TextPrimary
                                    )
                                }
                            }
                            else -> busStrips.forEach { bus ->
                                val active = selectedSource == bus.id
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.25f) else Color.Transparent)
                                        .clickable { selectedSource = bus.id }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        "${bus.label} (${bus.busFormat})  ->  ${draftBusOutByStripId[bus.id] ?: bus.busDestination}",
                                        fontSize = 11.sp,
                                        color = ResolveColors.TextPrimary
                                    )
                                }
                            }
                        }
                    }

                    // Destination Column
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(8.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("DESTINATION", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextMuted)
                        when (routeTab) {
                            "Audio Inputs -> Track In" -> audioStrips.forEach { strip ->
                                val active = selectedDest == strip.id
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.25f) else Color.Transparent)
                                        .clickable { selectedDest = strip.id }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        "${strip.label}  [In: ${draftInputByStripId[strip.id] ?: strip.inputSource}]",
                                        fontSize = 11.sp,
                                        color = ResolveColors.TextPrimary
                                    )
                                }
                            }
                            "Track Out -> Bus In" -> availableBuses.forEach { busName ->
                                val active = selectedDest == busName
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.25f) else Color.Transparent)
                                        .clickable { selectedDest = busName }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text(busName, fontSize = 11.sp, color = ResolveColors.TextPrimary)
                                }
                            }
                            else -> physicalOutputs.forEach { outName ->
                                val active = selectedDest == outName
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (active) ResolveColors.CoralRed.copy(alpha = 0.25f) else Color.Transparent)
                                        .clickable { selectedDest = outName }
                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                ) {
                                    Text(outName, fontSize = 11.sp, color = ResolveColors.TextPrimary)
                                }
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ResolvePillButton(
                            text = "Patch",
                            onClick = {
                                when (routeTab) {
                                    "Audio Inputs -> Track In" -> {
                                        if (selectedDest.isNotBlank() && selectedSource.isNotBlank()) {
                                            draftInputByStripId[selectedDest] = selectedSource
                                        }
                                    }
                                    "Track Out -> Bus In", "Bus Out -> Monitor" -> {
                                        if (selectedSource.isNotBlank() && selectedDest.isNotBlank()) {
                                            draftBusOutByStripId[selectedSource] = selectedDest
                                        }
                                    }
                                }
                            }
                        )
                        ResolvePillButton(
                            text = "Unpatch",
                            onClick = {
                                when (routeTab) {
                                    "Audio Inputs -> Track In" -> {
                                        if (selectedDest.isNotBlank()) draftInputByStripId[selectedDest] = "No Input"
                                    }
                                    else -> {
                                        if (selectedSource.isNotBlank()) draftBusOutByStripId[selectedSource] = "No Output"
                                    }
                                }
                            }
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ResolvePillButton(text = "Cancel", onClick = onDismiss)
                        ResolvePillButton(
                            text = "Save Patch",
                            isPrimaryAccent = true,
                            onClick = {
                                val inSnapshot = draftInputByStripId.toMap()
                                val outSnapshot = draftBusOutByStripId.toMap()
                                onDismiss()
                                controller.mutateProject(
                                    UndoStackDomain.TIMELINE_EDITORIAL,
                                    "Updated Audio Patch Input/Output routing"
                                ) { proj ->
                                    val baseStrips = ensureChannelStripsForTracks(
                                        proj.fairlightStrips,
                                        proj.activeTimeline?.tracks.orEmpty()
                                    )
                                    proj.copy(
                                        fairlightStrips = baseStrips.map { strip ->
                                            strip.copy(
                                                inputSource = inSnapshot[strip.id] ?: strip.inputSource,
                                                busDestination = outSnapshot[strip.id] ?: strip.busDestination
                                            )
                                        }
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Audio Loudness & Peak Normalization dialog (`Audio > Normalize Audio Levels...`) supporting Sample Peak,
 * True Peak, ITU-R BS.1770-4, and EBU R128 modes in independent or relative-linked clip normalization.
 *
 * 【日本語】
 * サンプルピーク、トゥルーピーク、ITU-R BS.1770-4、EBU R128 基準および個別／相対モードに対応する
 * オーディオレベル正規化ダイアログ。
 */
@Composable
internal fun FairlightNormalizeAudioDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val activeTimeline = state.activeProject.activeTimeline
    val targetAudioClips = remember(activeTimeline, state.selectedTimelineClipIds) {
        val tl = activeTimeline ?: return@remember emptyList()
        val selectedAudio = tl.clips.filter { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.AUDIO }
        if (selectedAudio.isNotEmpty()) selectedAudio
        else {
            val linkedAudio = tl.clips.filter { clip ->
                clip.trackType == TrackType.AUDIO &&
                    tl.clips.any { v -> v.id in state.selectedTimelineClipIds && (v.linkedClipId == clip.id || clip.linkedClipId == v.id) }
            }
            if (linkedAudio.isNotEmpty()) linkedAudio
            else tl.clips.filter { it.trackType == TrackType.AUDIO && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                .ifEmpty { tl.clips.filter { it.trackType == TrackType.AUDIO } }
        }
    }

    var normalizationMode by remember { mutableStateOf("ITU-R BS.1770-4") } // ITU-R BS.1770-4, Sample Peak, True Peak
    var targetLevelText by remember { mutableStateOf("-14.0") }
    var relativeMode by remember { mutableStateOf(false) }

    ResolveDesktopDialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(512.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = rStr("Normalize Audio Levels", "オーディオレベルをノーマライズ"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = rStr("Normalization Mode", "ノーマライズモード"),
                    fontSize = 11.sp,
                    color = ResolveColors.TextSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "ITU-R BS.1770-4" to "-14.0",
                        "Sample Peak" to "-1.0",
                        "True Peak" to "-1.0"
                    ).forEach { (mode, defaultLvl) ->
                        ResolvePillButton(
                            text = mode,
                            isPrimaryAccent = normalizationMode == mode,
                            height = 24.dp,
                            onClick = {
                                normalizationMode = mode
                                targetLevelText = defaultLvl
                            }
                        )
                    }
                }

                // Quick standard presets for Web / Broadcast / Peak normalization workflows
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (normalizationMode) {
                        "Sample Peak" -> {
                            listOf("-1.0 dBFS" to "-1.0", "-2.0 dBFS" to "-2.0").forEach { (chipLabel, valStr) ->
                                ResolvePillButton(
                                    text = chipLabel,
                                    isPrimaryAccent = targetLevelText.trim() == valStr,
                                    height = 22.dp,
                                    onClick = { targetLevelText = valStr }
                                )
                            }
                        }
                        "True Peak" -> {
                            listOf("-1.0 dBTP" to "-1.0", "-2.0 dBTP" to "-2.0").forEach { (chipLabel, valStr) ->
                                ResolvePillButton(
                                    text = chipLabel,
                                    isPrimaryAccent = targetLevelText.trim() == valStr,
                                    height = 22.dp,
                                    onClick = { targetLevelText = valStr }
                                )
                            }
                        }
                        else -> {
                            listOf(
                                "-14.0 LUFS (YouTube)" to "-14.0",
                                "-23.0 LUFS (Broadcast)" to "-23.0"
                            ).forEach { (chipLabel, valStr) ->
                                ResolvePillButton(
                                    text = chipLabel,
                                    isPrimaryAccent = targetLevelText.trim() == valStr,
                                    height = 22.dp,
                                    onClick = { targetLevelText = valStr }
                                )
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(rStr("Target Level:", "ターゲットレベル:"), fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    ResolveTextField(
                        value = targetLevelText,
                        onValueChange = { targetLevelText = it },
                        monospace = true,
                        modifier = Modifier.width(90.dp)
                    )
                    Text(
                        text = when (normalizationMode) {
                            "Sample Peak" -> "dBFS"
                            "True Peak" -> "dBTP"
                            else -> "LKFS / LUFS"
                        },
                        fontSize = 11.sp,
                        color = ResolveColors.TextMuted
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(rStr("Set Level:", "レベル設定:"), fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    ResolvePillButton(
                        text = rStr("Independent", "個別 (Independent)"),
                        isPrimaryAccent = !relativeMode,
                        height = 24.dp,
                        onClick = { relativeMode = false }
                    )
                    ResolvePillButton(
                        text = rStr("Relative", "相対 (Relative)"),
                        isPrimaryAccent = relativeMode,
                        height = 24.dp,
                        onClick = { relativeMode = true }
                    )
                }

                Text(
                    text = rStr(
                        "Target Clips: ${targetAudioClips.size} audio clip(s) • True-Peak ceiling -1.0 dBTP",
                        "対象クリップ: ${targetAudioClips.size} 件 • トゥルーピーク上限 -1.0 dBTP"
                    ),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = rStr("Cancel", "キャンセル"), onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = rStr("Normalize", "ノーマライズ"),
                        isPrimaryAccent = true,
                        enabled = targetAudioClips.isNotEmpty(),
                        onClick = {
                            val defaultVal = if (normalizationMode == "ITU-R BS.1770-4") -14.0 else -1.0
                            val parsedTarget = targetLevelText.toDoubleOrNull() ?: defaultVal
                            val selectedIds = targetAudioClips.map { it.id }.toSet()
                            onDismiss()
                            controller.normalizeSelectedAudioClips(
                                clipIds = selectedIds,
                                mode = normalizationMode,
                                targetLevel = parsedTarget,
                                relativeMode = relativeMode
                            )
                        }
                    )
                }
            }
        }
    }
}

/**
 * Audio Bus Format configuration dialog (`Audio > Bus Format...`) managing Main, Submix, and Aux buses
 * along with channel width (`Mono`, `Stereo`, `5.1`, `7.1`, `Atmos`).
 *
 * 【日本語】メイン・サブミックス・Auxバスの追加およびチャンネルフォーマット（モノラル〜サラウンド）を設定するバス構成ダイアログ。
 */
@Composable
internal fun FairlightBusFormatDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val project = state.activeProject
    val syncedStrips = remember(project.fairlightStrips, project.activeTimeline?.tracks) {
        ensureChannelStripsForTracks(project.fairlightStrips, project.activeTimeline?.tracks.orEmpty())
    }
    val buses = syncedStrips.filter { it.isBus }
    var newBusType by remember { mutableStateOf("Submix") } // Main, Submix, Aux
    var newBusFormat by remember { mutableStateOf("2.0") }  // 1.0, 2.0, 5.1, 7.1.4
    var newBusName by remember(buses.size) { mutableStateOf("Sub ${buses.size + 1}") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(480.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("Audio Bus Format", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Existing Project Buses (${buses.size})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                buses.forEach { bus ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(bus.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                        Text("${bus.busType} • ${bus.busFormat}", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                    }
                }

                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                Text("Add Bus Strip", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                ResolveTextField(value = newBusName, onValueChange = { newBusName = it }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Submix", "Aux", "Main").forEach { bt ->
                        ResolvePillButton(text = bt, isPrimaryAccent = newBusType == bt, onClick = { newBusType = bt }, height = 24.dp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("1.0", "2.0", "5.1", "7.1.4").forEach { fmt ->
                        ResolvePillButton(text = fmt, isPrimaryAccent = newBusFormat == fmt, onClick = { newBusFormat = fmt }, height = 24.dp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Close", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Add Bus & Save",
                        isPrimaryAccent = true,
                        enabled = newBusName.isNotBlank(),
                        onClick = {
                            val busId = "bus_${UUID.randomUUID().toString().take(6)}"
                            val label = newBusName.trim()
                            onDismiss()
                            controller.mutateProject(
                                UndoStackDomain.TIMELINE_EDITORIAL,
                                "Added Audio $newBusType Bus '$label' ($newBusFormat)"
                            ) { proj ->
                                val baseStrips = ensureChannelStripsForTracks(
                                    proj.fairlightStrips,
                                    proj.activeTimeline?.tracks.orEmpty()
                                )
                                val strip = FairlightChannelStrip(
                                    id = "strip_$busId",
                                    targetTrackOrBusId = busId,
                                    label = label,
                                    isBus = true,
                                    busType = newBusType,
                                    busFormat = newBusFormat
                                )
                                proj.copy(fairlightStrips = baseStrips + strip)
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Audio Bus Assign routing dialog (`Audio > Bus Assign...`) mapping audio tracks to Main, Submix, and Aux destinations.
 *
 * 【日本語】各オーディオトラックの出力先やセンド先を対象バスへ割り当てるバスアサインダイアログ。
 */
@Composable
internal fun FairlightBusAssignDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val project = state.activeProject
    val syncedStrips = remember(project.fairlightStrips, project.activeTimeline?.tracks) {
        ensureChannelStripsForTracks(project.fairlightStrips, project.activeTimeline?.tracks.orEmpty())
    }
    val trackStrips = syncedStrips.filter { !it.isBus }
    val buses = syncedStrips.filter { it.isBus }
    val busNames = (buses.map { it.label }.ifEmpty { listOf("Bus 1") } + "No Output").distinct()
    val auxBuses = buses.filter { it.busType == "Aux" || it.busType == "Submix" }

    val selectedStripIds = remember(trackStrips) {
        mutableStateMapOf<String, Boolean>().apply {
            trackStrips.forEach { put(it.id, true) }
        }
    }
    var primaryBusOut by remember(busNames) { mutableStateOf(busNames.first()) }
    val selectedAuxBusIds = remember(auxBuses, trackStrips) {
        mutableStateMapOf<String, Boolean>().apply {
            auxBuses.forEach { bus ->
                put(
                    bus.id,
                    trackStrips.any { s ->
                        s.auxSends.any { a ->
                            (a.busId == bus.id || a.busId == bus.targetTrackOrBusId) && a.enabled
                        }
                    }
                )
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(500.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("Bus Assign", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Audio Tracks to Assign", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 140.dp)
                        .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    trackStrips.forEach { strip ->
                        val checked = selectedStripIds[strip.id] == true
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedStripIds[strip.id] = !checked }
                                .padding(vertical = 2.dp)
                        ) {
                            Checkbox(checked = checked, onCheckedChange = { selectedStripIds[strip.id] = it }, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strip.label, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                            Text("Out: ${strip.busDestination}", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                        }
                    }
                }

                Text("Primary Bus Output", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    busNames.forEach { bName ->
                        ResolvePillButton(
                            text = bName,
                            isPrimaryAccent = primaryBusOut == bName,
                            onClick = { primaryBusOut = bName },
                            height = 24.dp
                        )
                    }
                }

                if (auxBuses.isNotEmpty()) {
                    Text("Aux / Submix Sends", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        auxBuses.forEach { aux ->
                            val enabled = selectedAuxBusIds[aux.id] == true
                            ResolvePillButton(
                                text = "Send -> ${aux.label}",
                                isPrimaryAccent = enabled,
                                onClick = { selectedAuxBusIds[aux.id] = !enabled },
                                height = 24.dp
                            )
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Cancel", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Save Assignment",
                        isPrimaryAccent = true,
                        enabled = selectedStripIds.values.any { it },
                        onClick = {
                            val chosenIds = selectedStripIds.filterValues { it }.keys.toSet()
                            val chosenAuxBuses = auxBuses.filter { selectedAuxBusIds[it.id] == true }
                            onDismiss()
                            controller.mutateProject(
                                UndoStackDomain.TIMELINE_EDITORIAL,
                                "Assigned ${chosenIds.size} track(s) -> $primaryBusOut"
                            ) { proj ->
                                val baseStrips = ensureChannelStripsForTracks(
                                    proj.fairlightStrips,
                                    proj.activeTimeline?.tracks.orEmpty()
                                )
                                proj.copy(
                                    fairlightStrips = baseStrips.map { strip ->
                                        if (strip.id !in chosenIds) strip
                                        else {
                                            val updatedAux = chosenAuxBuses.map { aux ->
                                                val existing = strip.auxSends.firstOrNull {
                                                    it.busId == aux.id || it.busId == aux.targetTrackOrBusId
                                                }
                                                existing?.copy(busId = aux.id, enabled = true)
                                                    ?: AuxSendSpec(busId = aux.id, levelDb = -6f, enabled = true)
                                            }
                                            strip.copy(
                                                busDestination = primaryBusOut,
                                                auxSends = if (auxBuses.isNotEmpty()) updatedAux else strip.auxSends
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Audio Link Group manager dialog (`Audio > Link Group...`) linking multi-channel tracks for synchronized
 * gain, mute, solo, pan, and editorial trimming.
 *
 * 【日本語】複数オーディオトラックのフェーダー・ミュート・ソロ・編集操作を連動させるリンクグループ管理ダイアログ。
 */
@Composable
internal fun FairlightLinkGroupDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val project = state.activeProject
    val audioTracks = project.activeTimeline?.tracks?.filter { it.type == TrackType.AUDIO }.orEmpty()
    var groupName by remember(project.linkGroups.size) { mutableStateOf("Link Group ${project.linkGroups.size + 1}") }
    val selectedTrackIds = remember(audioTracks) {
        mutableStateMapOf<String, Boolean>().apply {
            audioTracks.forEach { put(it.id, true) }
        }
    }
    var linkGain by remember { mutableStateOf(true) }
    var linkPan by remember { mutableStateOf(true) }
    var linkEq by remember { mutableStateOf(false) }
    var linkDynamics by remember { mutableStateOf(false) }
    var linkMute by remember { mutableStateOf(true) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("Audio Link Groups", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (project.linkGroups.isNotEmpty()) {
                    Text("Existing Link Groups", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                    project.linkGroups.forEach { lg ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(lg.name, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                                Text("Tracks: ${lg.trackIds.joinToString(", ")}", fontSize = 10.sp, color = ResolveColors.TextMuted)
                            }
                            IconButton(
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Link Group '${lg.name}'") { proj ->
                                        proj.copy(
                                            linkGroups = proj.linkGroups.filterNot { it.id == lg.id },
                                            fairlightStrips = proj.fairlightStrips.map { s ->
                                                if (s.linkGroupId == lg.id) s.copy(linkGroupId = null) else s
                                            }
                                        )
                                    }
                                },
                                modifier = Modifier.size(22.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Delete Link Group", tint = ResolveColors.CoralRed, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                }

                Text("Create Link Group", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                ResolveTextField(value = groupName, onValueChange = { groupName = it }, modifier = Modifier.fillMaxWidth())

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    audioTracks.forEach { track ->
                        val active = selectedTrackIds[track.id] == true
                        ResolvePillButton(
                            text = track.name,
                            isPrimaryAccent = active,
                            height = 24.dp,
                            onClick = { selectedTrackIds[track.id] = !active }
                        )
                    }
                }

                Text("Linked Parameters", fontSize = 10.sp, color = ResolveColors.TextMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ResolvePillButton(text = "Gain", isPrimaryAccent = linkGain, height = 24.dp, onClick = { linkGain = !linkGain })
                    ResolvePillButton(text = "Pan", isPrimaryAccent = linkPan, height = 24.dp, onClick = { linkPan = !linkPan })
                    ResolvePillButton(text = "EQ", isPrimaryAccent = linkEq, height = 24.dp, onClick = { linkEq = !linkEq })
                    ResolvePillButton(text = "Dynamics", isPrimaryAccent = linkDynamics, height = 24.dp, onClick = { linkDynamics = !linkDynamics })
                    ResolvePillButton(text = "Mute/Solo", isPrimaryAccent = linkMute, height = 24.dp, onClick = { linkMute = !linkMute })
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Close", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Link",
                        isPrimaryAccent = true,
                        enabled = groupName.isNotBlank() && selectedTrackIds.values.any { it },
                        onClick = {
                            val chosenTracks = selectedTrackIds.filterValues { it }.keys.toList().ifEmpty { listOf("a1") }
                            val cleanName = groupName.trim()
                            val lgId = "lg_${UUID.randomUUID().toString().take(6)}"
                            onDismiss()
                            controller.mutateProject(
                                UndoStackDomain.TIMELINE_EDITORIAL,
                                "Created Audio Link Group '$cleanName'"
                            ) { proj ->
                                val baseStrips = ensureChannelStripsForTracks(
                                    proj.fairlightStrips,
                                    proj.activeTimeline?.tracks.orEmpty()
                                )
                                val newGroup = FairlightLinkGroup(
                                    id = lgId,
                                    name = cleanName,
                                    trackIds = chosenTracks,
                                    linkFader = linkGain,
                                    linkPan = linkPan,
                                    linkMute = linkMute,
                                    linkSolo = linkMute,
                                    linkEq = linkEq,
                                    linkDynamics = linkDynamics
                                )
                                proj.copy(
                                    linkGroups = proj.linkGroups + newGroup,
                                    fairlightStrips = baseStrips.map { strip ->
                                        if (!strip.isBus && strip.targetTrackOrBusId in chosenTracks) {
                                            strip.copy(linkGroupId = lgId)
                                        } else strip
                                    }
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * VCA Fader Groups dialog (`Audio > VCA Groups...`) creating VCA master controllers and assigning channel strips.
 *
 * 【日本語】VCAマスターフェーダーの作成・削除および対象チャンネルストリップの割り当てを行うVCAグループダイアログ。
 */
@Composable
internal fun FairlightVcaGroupsDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val project = state.activeProject
    val syncedStrips = remember(project.fairlightStrips, project.activeTimeline?.tracks) {
        ensureChannelStripsForTracks(project.fairlightStrips, project.activeTimeline?.tracks.orEmpty())
    }
    val trackStrips = syncedStrips.filter { !it.isBus }
    var newVcaName by remember(project.vcaGroups.size) { mutableStateOf("VCA ${project.vcaGroups.size + 1}") }
    var selectedVcaId by remember(project.vcaGroups) { mutableStateOf(project.vcaGroups.firstOrNull()?.id) }
    var renameText by remember(selectedVcaId) {
        mutableStateOf(project.vcaGroups.firstOrNull { it.id == selectedVcaId }?.name.orEmpty())
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("VCA Groups", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ResolveTextField(
                        value = newVcaName,
                        onValueChange = { newVcaName = it },
                        placeholder = "VCA Group Name",
                        modifier = Modifier.weight(1f)
                    )
                    ResolvePillButton(
                        text = "Add VCA",
                        isPrimaryAccent = true,
                        enabled = newVcaName.isNotBlank(),
                        onClick = {
                            val vcaId = "vca_${UUID.randomUUID().toString().take(6)}"
                            val clean = newVcaName.trim()
                            selectedVcaId = vcaId
                            renameText = clean
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added VCA Group '$clean'") { proj ->
                                proj.copy(vcaGroups = proj.vcaGroups + FairlightVcaGroup(id = vcaId, name = clean))
                            }
                        }
                    )
                }

                if (project.vcaGroups.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        project.vcaGroups.forEach { vca ->
                            ResolvePillButton(
                                text = vca.name,
                                isPrimaryAccent = selectedVcaId == vca.id,
                                height = 24.dp,
                                onClick = {
                                    selectedVcaId = vca.id
                                    renameText = vca.name
                                }
                            )
                        }
                    }

                    val activeVca = project.vcaGroups.firstOrNull { it.id == selectedVcaId }
                    if (activeVca != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            ResolveTextField(
                                value = renameText,
                                onValueChange = { renameText = it },
                                modifier = Modifier.weight(1f)
                            )
                            ResolvePillButton(
                                text = "Rename",
                                enabled = renameText.isNotBlank() && renameText.trim() != activeVca.name,
                                height = 24.dp,
                                onClick = {
                                    val clean = renameText.trim()
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Renamed VCA to '$clean'") { proj ->
                                        proj.copy(
                                            vcaGroups = proj.vcaGroups.map { if (it.id == activeVca.id) it.copy(name = clean) else it }
                                        )
                                    }
                                }
                            )
                            ResolvePillButton(
                                text = "Delete VCA",
                                height = 24.dp,
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted VCA '${activeVca.name}'") { proj ->
                                        proj.copy(
                                            vcaGroups = proj.vcaGroups.filterNot { it.id == activeVca.id },
                                            fairlightStrips = proj.fairlightStrips.map { s ->
                                                if (s.vcaGroupId == activeVca.id) s.copy(vcaGroupId = null) else s
                                            }
                                        )
                                    }
                                }
                            )
                        }

                        Text("Assign Channel Strips to ${activeVca.name}", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 140.dp)
                                .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                                .padding(8.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            trackStrips.forEach { strip ->
                                val assigned = strip.vcaGroupId == activeVca.id
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            controller.mutateProject(
                                                UndoStackDomain.TIMELINE_EDITORIAL,
                                                "Updated VCA assignment for ${strip.label}"
                                            ) { proj ->
                                                val baseStrips = ensureChannelStripsForTracks(
                                                    proj.fairlightStrips,
                                                    proj.activeTimeline?.tracks.orEmpty()
                                                )
                                                proj.copy(
                                                    fairlightStrips = baseStrips.map { s ->
                                                        if (s.id == strip.id) s.copy(vcaGroupId = if (assigned) null else activeVca.id) else s
                                                    }
                                                )
                                            }
                                        }
                                        .padding(vertical = 2.dp)
                                ) {
                                    Checkbox(
                                        checked = assigned,
                                        onCheckedChange = { next ->
                                            controller.mutateProject(
                                                UndoStackDomain.TIMELINE_EDITORIAL,
                                                "Updated VCA assignment for ${strip.label}"
                                            ) { proj ->
                                                val baseStrips = ensureChannelStripsForTracks(
                                                    proj.fairlightStrips,
                                                    proj.activeTimeline?.tracks.orEmpty()
                                                )
                                                proj.copy(
                                                    fairlightStrips = baseStrips.map { s ->
                                                        if (s.id == strip.id) s.copy(vcaGroupId = if (next) activeVca.id else null) else s
                                                    }
                                                )
                                            }
                                        },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(strip.label, fontSize = 11.sp, color = ResolveColors.TextPrimary)
                                }
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Done", isPrimaryAccent = true, onClick = onDismiss)
                }
            }
        }
    }
}
