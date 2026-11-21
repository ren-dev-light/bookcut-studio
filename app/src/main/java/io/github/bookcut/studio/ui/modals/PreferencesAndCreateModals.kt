/**
 * System/User Preferences modal (`Ctrl+,`), New Timeline dialog (`Ctrl+N`), New Photo Album dialog,
 * and shared draggable floating window header chrome.
 *
 * Provides dual-tab `System` and `User` application preferences (memory/GPU, media storage, audio I/O,
 * UI language, autosave/live save, editing defaults), custom-settings timeline creation, photo album
 * creation, and [DraggableFloatingHeader] for non-blocking utility HUDs.
 *
 * 【日本語】
 * 環境設定モーダル（`Ctrl+,`）、新規タイムライン作成ダイアログ（`Ctrl+N`）、新規フォトアルバム作成ダイアログ、
 * およびフローティングウィンドウ共通のドラッグ対応ヘッダーコンポーネント。
 * 「システム」「ユーザー」2系統の環境設定（メモリ・GPU、メディアストレージ、オーディオ入出力、UI言語、ライブ保存、編集初期値）、
 * カスタム設定対応の新規タイムライン作成、フォトアルバム作成、および [DraggableFloatingHeader] を提供します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.i18n.LocalResolveUiLang
import io.github.bookcut.studio.core.i18n.ResolveI18n
import io.github.bookcut.studio.core.i18n.ResolveUiLang
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.ui.ResolveDesktopDialog
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveLogoEmblem
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.UUID
import kotlin.math.roundToInt

// ============================================================================
// 5. CREATE NEW TIMELINE DIALOG / 新規タイムライン作成ダイアログ (`Ctrl+N`)
// ============================================================================

/**
 * Create New Timeline modal (`Ctrl+N`) supporting start timecode, track counts, audio track format,
 * and optional custom resolution/frame-rate overrides independent of project settings.
 *
 * 【日本語】
 * 開始タイムコード、ビデオ／オーディオトラック数、音声フォーマットに加え、プロジェクト設定とは独立したカスタム解像度・FPS指定に対応する
 * 新規タイムライン作成モーダル（`Ctrl+N`）。
 */
@Composable
fun NewTimelineDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    var startTc by remember { mutableStateOf("01:00:00:00") }
    var timelineName by remember(project.timelines.size) { mutableStateOf("Timeline ${project.timelines.size + 1}") }
    var videoTrackCount by remember { mutableStateOf("1") }
    var audioTrackCount by remember { mutableStateOf("1") }
    var audioTrackType by remember { mutableStateOf("Stereo") }
    var adaptiveChannels by remember { mutableStateOf("16") }
    var emptyTimeline by remember(state.newTimelineUseSelectedClips) {
        mutableStateOf(!state.newTimelineUseSelectedClips)
    }
    var useSelectedMarkInOut by remember { mutableStateOf(true) }
    var useProjectSettings by remember { mutableStateOf(true) }
    var customWidth by remember { mutableStateOf(project.settings.timelineResolutionWidth.toString()) }
    var customHeight by remember { mutableStateOf(project.settings.timelineResolutionHeight.toString()) }
    var customFps by remember { mutableDoubleStateOf(project.settings.timelineFrameRate) }
    var audioTypeMenuOpen by remember { mutableStateOf(false) }
    var fpsMenuOpen by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = {
            controller.updateUi {
                it.copy(
                    showNewTimelineDialog = false,
                    newTimelineUseSelectedClips = false
                )
            }
        },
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
                    .height(36.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text("Create New Timeline", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SettingsLabeledRow("Start timecode") {
                    ResolveTextField(
                        value = startTc,
                        onValueChange = { startTc = it },
                        monospace = true,
                        modifier = Modifier.width(120.dp)
                    )
                }
                SettingsLabeledRow("Timeline name") {
                    ResolveTextField(
                        value = timelineName,
                        onValueChange = { timelineName = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SettingsLabeledRow("No. of video tracks") {
                    ResolveTextField(
                        value = videoTrackCount,
                        onValueChange = { videoTrackCount = it.filter(Char::isDigit) },
                        monospace = true,
                        modifier = Modifier.width(56.dp)
                    )
                }
                SettingsLabeledRow("No. of audio tracks") {
                    ResolveTextField(
                        value = audioTrackCount,
                        onValueChange = { audioTrackCount = it.filter(Char::isDigit) },
                        monospace = true,
                        modifier = Modifier.width(56.dp)
                    )
                }
                SettingsLabeledRow("Audio track type") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            SettingsDropdownTrigger(
                                text = audioTrackType,
                                enabled = true,
                                onClick = { audioTypeMenuOpen = true },
                                modifier = Modifier.width(185.dp)
                            )
                            DropdownMenu(
                                expanded = audioTypeMenuOpen,
                                onDismissRequest = { audioTypeMenuOpen = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                listOf("Stereo", "Mono", "5.1", "7.1", "Adaptive (1..36 ch)").forEach { kind ->
                                    DropdownMenuItem(
                                        text = { Text(kind, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                        onClick = {
                                            audioTypeMenuOpen = false
                                            audioTrackType = kind
                                        }
                                    )
                                }
                            }
                        }
                        if (audioTrackType.startsWith("Adaptive")) {
                            ResolveTextField(
                                value = adaptiveChannels,
                                onValueChange = { adaptiveChannels = it.filter(Char::isDigit) },
                                monospace = true,
                                modifier = Modifier.width(46.dp)
                            )
                            Text("ch", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        }
                    }
                }
                SettingsLabeledRow("") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { emptyTimeline = !emptyTimeline }
                        ) {
                            Checkbox(
                                checked = emptyTimeline,
                                onCheckedChange = { emptyTimeline = it },
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Empty Timeline", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { useSelectedMarkInOut = !useSelectedMarkInOut }
                        ) {
                            Checkbox(
                                checked = useSelectedMarkInOut,
                                onCheckedChange = { useSelectedMarkInOut = it },
                                enabled = !emptyTimeline,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Use Selected Mark In/Out",
                                fontSize = 11.sp,
                                color = if (!emptyTimeline) ResolveColors.TextSecondary else ResolveColors.TextDisabled
                            )
                        }
                    }
                }

                if (!useProjectSettings) {
                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                    Text(
                        text = "Custom Timeline Format (Independent of locked Project FPS)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.CoralRed
                    )
                    SettingsLabeledRow("Custom resolution") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ResolveTextField(
                                value = customWidth,
                                onValueChange = { customWidth = it.filter(Char::isDigit) },
                                monospace = true,
                                modifier = Modifier.width(72.dp)
                            )
                            Text("x", fontSize = 11.sp, color = ResolveColors.TextMuted)
                            ResolveTextField(
                                value = customHeight,
                                onValueChange = { customHeight = it.filter(Char::isDigit) },
                                monospace = true,
                                modifier = Modifier.width(72.dp)
                            )
                        }
                    }
                    SettingsLabeledRow("Custom frame rate") {
                        Box {
                            SettingsDropdownTrigger(
                                text = "${formatFpsLabel(customFps)} fps",
                                enabled = true,
                                onClick = { fpsMenuOpen = true },
                                modifier = Modifier.width(140.dp)
                            )
                            DropdownMenu(
                                expanded = fpsMenuOpen,
                                onDismissRequest = { fpsMenuOpen = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                listOf(23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 59.94, 60.0).forEach { fps ->
                                    DropdownMenuItem(
                                        text = { Text("${formatFpsLabel(fps)} fps", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                        onClick = {
                                            fpsMenuOpen = false
                                            customFps = fps
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { useProjectSettings = !useProjectSettings }
                    ) {
                        Checkbox(
                            checked = useProjectSettings,
                            onCheckedChange = { useProjectSettings = it },
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Use project settings", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    }
                    Spacer(Modifier.weight(1f))
                    ResolvePillButton(
                        text = "Cancel",
                        onClick = {
                            controller.updateUi {
                                it.copy(
                                    showNewTimelineDialog = false,
                                    newTimelineUseSelectedClips = false
                                )
                            }
                        },
                        modifier = Modifier.width(100.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    ResolvePillButton(
                        text = "Create",
                        isPrimaryAccent = true,
                        enabled = timelineName.isNotBlank(),
                        onClick = {
                            val vCount = (videoTrackCount.toIntOrNull() ?: 1).coerceIn(1, 16)
                            val aCount = (audioTrackCount.toIntOrNull() ?: 1).coerceIn(1, 16)
                            val adaptCh = (adaptiveChannels.toIntOrNull() ?: 16).coerceIn(1, 36)
                            val aFmt = when {
                                audioTrackType == "Mono" -> "1.0"
                                audioTrackType == "5.1" -> "5.1"
                                audioTrackType == "7.1" -> "7.1"
                                audioTrackType.startsWith("Adaptive") -> "Adaptive($adaptCh)"
                                else -> "2.0"
                            }
                            val w = (customWidth.toIntOrNull() ?: project.settings.timelineResolutionWidth).coerceIn(256, 3840)
                            val h = (customHeight.toIntOrNull() ?: project.settings.timelineResolutionHeight).coerceIn(256, 3840)
                            val safeProjFps = project.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                            val fps = if (useProjectSettings) safeProjFps else (customFps.takeIf { it.isFinite() && it > 0.0 } ?: safeProjFps).coerceIn(16.0, 60.0)
                            val tlId = "timeline_${UUID.randomUUID().toString().take(8)}"

                            val tracks = buildList {
                                for (i in 1..vCount) add(TimelineTrack(id = "v$i", type = TrackType.VIDEO, index = i, name = "Video $i"))
                                for (i in 1..aCount) add(TimelineTrack(id = "a$i", type = TrackType.AUDIO, index = i, name = "Audio $i", audioFormat = aFmt))
                                add(TimelineTrack(id = "st1", type = TrackType.SUBTITLE, index = 1, name = "Subtitle 1", isEnabled = true))
                            }

                            var newTimeline = TimelineModel(
                                id = tlId,
                                name = timelineName.trim(),
                                startTimecode = startTc.trim(),
                                useCustomSettings = !useProjectSettings,
                                customWidth = w,
                                customHeight = h,
                                customFps = fps,
                                tracks = tracks,
                                clips = emptyList()
                            ).clampedForFreeEdition()

                            val effTimelineFps = if (newTimeline.useCustomSettings) newTimeline.customFps else safeProjFps

                            if (!emptyTimeline) {
                                val selectedMedia = project.mediaPool.filter {
                                    it.id in state.selectedMediaPoolItemIds &&
                                        it.type != MediaItemType.TIMELINE &&
                                        it.type != MediaItemType.PHOTO_ALBUM
                                }
                                val mediaToAppend = if (selectedMedia.isNotEmpty()) {
                                    selectedMedia
                                } else {
                                    project.mediaPool.filter {
                                        it.type != MediaItemType.TIMELINE &&
                                            it.type != MediaItemType.PHOTO_ALBUM
                                    }
                                }
                                for (rawMedia in mediaToAppend) {
                                    val effectiveMedia = if (useSelectedMarkInOut) {
                                        rawMedia
                                    } else {
                                        rawMedia.copy(markInFrame = null, markOutFrame = null)
                                    }
                                    newTimeline = TimelineEditEngine.executeEdit(
                                        timeline = newTimeline,
                                        mediaItem = effectiveMedia,
                                        sourcePlayheadFrame = effectiveMedia.markInFrame ?: 0L,
                                        action = EditActionType.APPEND_AT_END_SHIFT_F12,
                                        targetVideoTrack = 1,
                                        targetAudioTrack = 1,
                                        projectFps = effTimelineFps
                                    )
                                }
                                newTimeline = newTimeline.copy(playheadFrame = 0L).clampedForFreeEdition()
                            }

                            val tlMediaItem = MediaPoolItem(
                                id = "media_tl_${UUID.randomUUID().toString().take(6)}",
                                binId = state.selectedBinId,
                                name = newTimeline.name,
                                type = MediaItemType.TIMELINE,
                                width = if (useProjectSettings) project.settings.timelineResolutionWidth else newTimeline.customWidth,
                                height = if (useProjectSettings) project.settings.timelineResolutionHeight else newTimeline.customHeight,
                                fps = effTimelineFps,
                                durationFrames = newTimeline.durationFrames,
                                videoCodec = "Timeline",
                                linkedTimelineId = tlId
                            )

                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Created timeline '${newTimeline.name}'"
                            ) { proj ->
                                proj.copy(
                                    settings = proj.settings.copy(isTimelineFrameRateLocked = true),
                                    mediaPool = proj.mediaPool + tlMediaItem,
                                    timelines = proj.timelines + newTimeline,
                                    activeTimelineId = tlId
                                )
                            }
                            controller.updateUi {
                                it.copy(
                                    showNewTimelineDialog = false,
                                    newTimelineUseSelectedClips = false,
                                    selectedTimelineClipIds = emptySet()
                                )
                            }
                        },
                        modifier = Modifier.width(100.dp)
                    )
                }
            }
        }
    }
}

// ============================================================================
// 6. NEW PHOTO ALBUM DIALOG / 新規フォトアルバム作成ダイアログ
// ============================================================================

/**
 * Modal dialog for creating a named Photo Album collection on the Photo page.
 *
 * 【日本語】Photo ページで写真を整理する新規フォトアルバム作成モーダルダイアログ。
 */
@Composable
fun NewPhotoAlbumDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    var albumName by remember(project.photoAlbums.size) {
        mutableStateOf("Photo Album ${project.photoAlbums.size + 1}")
    }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showNewPhotoAlbumDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(385.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF232429))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "New Photo Album",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ResolveTextField(
                    value = albumName,
                    onValueChange = { albumName = it },
                    placeholder = "Photo Album 1",
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    ResolvePillButton(
                        text = "Cancel",
                        onClick = { controller.updateUi { it.copy(showNewPhotoAlbumDialog = false) } },
                        modifier = Modifier.width(105.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    ResolvePillButton(
                        text = "Create",
                        isPrimaryAccent = true,
                        enabled = albumName.isNotBlank(),
                        onClick = {
                            val albumId = "album_${UUID.randomUUID().toString().take(8)}"
                            val selectedStills = project.mediaPool.filter {
                                it.id in state.selectedMediaPoolItemIds &&
                                    (it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO)
                            }
                            val allStills = project.mediaPool.filter {
                                it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
                            }
                            val seedIds = (if (selectedStills.isNotEmpty()) selectedStills else allStills)
                                .map { it.id }
                                .distinct()

                            val newAlbum = PhotoAlbum(
                                id = albumId,
                                name = albumName.trim(),
                                photoMediaIds = seedIds,
                                selectedPhotoMediaId = seedIds.firstOrNull()
                            )
                            val albumContainerItem = MediaPoolItem(
                                id = "media_album_${UUID.randomUUID().toString().take(6)}",
                                binId = state.selectedBinId,
                                name = newAlbum.name,
                                type = MediaItemType.PHOTO_ALBUM,
                                width = 3840,
                                height = 2560,
                                durationFrames = seedIds.size.toLong().coerceAtLeast(1L),
                                videoCodec = "Photo Album",
                                linkedPhotoAlbumId = albumId
                            )

                            controller.mutateProject(
                                domain = UndoStackDomain.COLOR_AND_PHOTO,
                                bannerMessage = "Created Photo Album '${newAlbum.name}' (${seedIds.size} photos)"
                            ) { proj ->
                                proj.copy(
                                    mediaPool = proj.mediaPool + albumContainerItem,
                                    photoAlbums = proj.photoAlbums + newAlbum,
                                    activePhotoAlbumId = albumId,
                                    photoDeliverSettings = proj.photoDeliverSettings.copy(fileNamePrefix = newAlbum.name)
                                )
                            }
                            controller.updateUi { it.copy(showNewPhotoAlbumDialog = false) }
                        },
                        modifier = Modifier.width(105.dp)
                    )
                }
            }
        }
    }
}


// ============================================================================
// SHARED FLOATING WINDOW HEADER / フローティングウィンドウ共通ドラッグヘッダー
// ============================================================================

/**
 * Drag-safe header bar (`rememberUpdatedState`) shared by non-blocking floating HUDs and utility windows.
 *
 * 【日本語】非ブロッキング型のフローティングHUD・ユーティリティウィンドウで共有されるドラッグ移動対応タイトルバー。
 */
@Composable
internal fun DraggableFloatingHeader(
    title: String,
    badgeText: String? = null,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onClose: () -> Unit
) {
    val currentOnDrag by rememberUpdatedState(onDrag)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.GlobalBarBg)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    if (dragAmount.x.isFinite() && dragAmount.y.isFinite()) {
                        currentOnDrag(dragAmount.x, dragAmount.y)
                    }
                }
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.DragIndicator,
            contentDescription = "Drag Window",
            tint = ResolveColors.TextMuted,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = ResolveColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!badgeText.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .background(ResolveColors.CoralRedDim, RoundedCornerShape(3.dp))
                    .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    text = badgeText,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(3.dp))
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close $title",
                tint = ResolveColors.TextSecondary,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

/**
 * Compact labeled checkbox row used throughout Preferences, Clip Attributes, Marker, and Editorial modals.
 *
 * 【日本語】環境設定やクリップ属性、編集モーダル全般で共通使用されるラベル付きチェックボックス行。
 */
@Composable
internal fun PrefsCheckboxRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(3.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                fontSize = 11.sp,
                color = ResolveColors.TextPrimary
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                fontSize = 10.sp,
                color = ResolveColors.TextMuted,
                modifier = Modifier.padding(start = 26.dp, top = 2.dp)
            )
        }
    }
}

// ============================================================================
// 7. PREFERENCES MODAL DIALOG / 環境設定モーダル (`BookCut Studio > Preferences...`, `Ctrl+,`)
// ============================================================================

private val SystemPrefsCategories = listOf(
    "General",
    "Memory and GPU",
    "Media Storage",
    "Video and Audio I/O",
    "Decode Options"
)

private val UserPrefsCategories = listOf(
    "UI Settings",
    "Project Save and Load",
    "Editing",
    "Color",
    "Audio"
)

private fun prefsCategoryDisplay(category: String, isJa: Boolean): String {
    if (!isJa) return category
    return when (category) {
        "General" -> "一般"
        "Memory and GPU" -> "メモリとGPU"
        "Media Storage" -> "メディアストレージ"
        "Video and Audio I/O" -> "ビデオ＆オーディオI/O"
        "Decode Options" -> "デコードオプション"
        "UI Settings" -> "UI設定"
        "Project Save and Load" -> "プロジェクトの保存と読み込み"
        "Editing" -> "編集"
        "Color" -> "カラー"
        "Audio", "Fairlight" -> "オーディオ"
        else -> ResolveI18n.tr(category, true)
    }
}

/**
 * System & User Preferences modal (`BookCut Studio > Preferences...`, `Ctrl+,`) covering hardware acceleration,
 * scratch locations, audio monitoring, UI language (`Auto` / `English` / `日本語`), Live Save, and editing defaults.
 *
 * 【日本語】
 * 「システム」「ユーザー」タブを備えた環境設定モーダル（`Ctrl+,`）。メモリ・GPU設定、メディア保存先、オーディオI/O、
 * UI表示言語（自動／英語／日本語）、ライブ保存・自動バックアップ、タイムライン編集の初期動作を設定します。
 */
@Composable
fun PreferencesModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    var isSystemTab by remember { mutableStateOf(false) } // Default opens User or System cleanly; both switchable at top!
    var selectedSystemCategory by remember { mutableStateOf(SystemPrefsCategories.first()) }
    var selectedUserCategory by remember { mutableStateOf("Project Save and Load") }
    var sysDraft by remember(state.systemPreferences) { mutableStateOf(state.systemPreferences) }
    var userDraft by remember(state.userPreferences) { mutableStateOf(state.userPreferences) }
    var mcpPortText by remember(state.systemPreferences.mcpServerPort) {
        mutableStateOf(state.systemPreferences.mcpServerPort.toString())
    }
    var defaultScopesLayout by remember(state.colorScopesLayoutCount) { mutableIntStateOf(state.colorScopesLayoutCount) }
    var defaultLutInterp by remember(state.activeProject.settings.lut3dInterpolation) {
        mutableStateOf(state.activeProject.settings.lut3dInterpolation)
    }

    val previewLang = ResolveUiLang.fromPreference(userDraft.uiLanguage)
    val isJa = previewLang.isJa || LocalResolveUiLang.current.isJa
    val activeCategories = if (isSystemTab) SystemPrefsCategories else UserPrefsCategories
    val activeCategory = if (isSystemTab) selectedSystemCategory else selectedUserCategory

    CompositionLocalProvider(LocalResolveUiLang provides if (isJa) ResolveUiLang.JA else ResolveUiLang.EN) {
    ResolveDesktopDialog(
        onDismissRequest = { controller.updateUi { it.copy(showPreferencesDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(820.dp)
                .height(570.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1E1F24))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Top Title + System | User Segmented Toggle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp)
            ) {
                Row(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ResolveLogoEmblem(modifier = Modifier.size(15.dp))
                    Text(
                        text = rStr("Preferences", "環境設定"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.TextPrimary
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    listOf(true to rStr("System", "システム"), false to rStr("User", "ユーザー")).forEach { (sysFlag, tabTitle) ->
                        val selected = isSystemTab == sysFlag
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (selected) ResolveColors.ElevatedCardBg else Color.Transparent)
                                .border(
                                    width = if (selected) 1.dp else 0.dp,
                                    color = if (selected) ResolveColors.CoralRed else Color.Transparent,
                                    shape = RoundedCornerShape(3.dp)
                                )
                                .clickable { isSystemTab = sysFlag }
                                .padding(horizontal = 22.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tabTitle,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextMuted
                            )
                        }
                    }
                }

                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close Preferences",
                    tint = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(18.dp)
                        .clickable { controller.updateUi { it.copy(showPreferencesDialog = false) } }
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Main Body: Left Category Tree + Right Settings Inspector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    modifier = Modifier
                        .width(210.dp)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(vertical = 8.dp)
                ) {
                    activeCategories.forEach { cat ->
                        val selected = cat == activeCategory
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .background(if (selected) ResolveColors.ElevatedCardBg else Color.Transparent)
                                .clickable {
                                    if (isSystemTab) selectedSystemCategory = cat else selectedUserCategory = cat
                                }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(16.dp)
                                    .background(if (selected) ResolveColors.CoralRed else Color.Transparent)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = prefsCategoryDisplay(cat, isJa),
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextSecondary
                            )
                        }
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (isSystemTab) {
                        when (selectedSystemCategory) {
                            "General" -> {
                                SettingsGroupCard(title = rStr("General & External Scripting (MCP)", "一般・外部スクリプトとAI連携 (MCP)")) {
                                    SettingsLabeledRow(rStr("External scripting using", "外部スクリプトの使用")) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("None", "Local", "Network").forEach { mode ->
                                                ResolvePillButton(
                                                    text = mode,
                                                    isPrimaryAccent = sysDraft.externalScriptingMode.equals(mode, ignoreCase = true),
                                                    onClick = { sysDraft = sysDraft.copy(externalScriptingMode = mode) },
                                                    height = 24.dp
                                                )
                                            }
                                        }
                                    }
                                    SettingsLabeledRow(rStr("Automatic scripted actions", "自動スクリプト実行")) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("Allow safe", "Allow all").forEach { policy ->
                                                ResolvePillButton(
                                                    text = policy,
                                                    isPrimaryAccent = sysDraft.automaticScriptedActions.equals(policy, ignoreCase = true),
                                                    onClick = { sysDraft = sysDraft.copy(automaticScriptedActions = policy) },
                                                    height = 24.dp
                                                )
                                            }
                                        }
                                    }
                                    SettingsLabeledRow(rStr("Local MCP Port", "ローカルMCPポート")) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            ResolveTextField(
                                                value = mcpPortText,
                                                onValueChange = { raw ->
                                                    val digits = raw.filter(Char::isDigit).take(5)
                                                    mcpPortText = digits
                                                    digits.toIntOrNull()?.let { parsed ->
                                                        if (parsed in 1024..65535) {
                                                            sysDraft = sysDraft.copy(mcpServerPort = parsed)
                                                        }
                                                    }
                                                },
                                                monospace = true,
                                                modifier = Modifier.width(92.dp)
                                            )
                                            val isLiveActive = state.mcpServerRunning && !sysDraft.externalScriptingMode.equals("None", ignoreCase = true)
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier
                                                    .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(
                                                            if (isLiveActive) ResolveColors.MeterSafeGreen
                                                            else if (sysDraft.externalScriptingMode.equals("None", ignoreCase = true)) ResolveColors.TextMuted
                                                            else ResolveColors.FairlightFxAmber
                                                        )
                                                )
                                                Text(
                                                    text = when {
                                                        sysDraft.externalScriptingMode.equals("None", ignoreCase = true) ->
                                                            rStr("Disabled", "無効")
                                                        isLiveActive -> state.mcpServerEndpoint
                                                        else -> "http://127.0.0.1:${sysDraft.mcpServerPort}/mcp"
                                                    },
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = ResolveColors.TextSecondary
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = rStr(
                                            "Exposes BookCut Studio JSON-RPC 2.0 MCP tools on Save so Claude, Antigravity, and external Python/Lua scripts can automate timelines.",
                                            "保存時に BookCut Studio のローカル MCP サーバーを起動し、Claude・Antigravity・Python/Lua スクリプトから自動編集を実行できます。"
                                        ),
                                        fontSize = 10.sp,
                                        color = ResolveColors.TextMuted,
                                        lineHeight = 14.sp
                                    )
                                }
                            }

                            "Memory and GPU" -> {
                                SettingsGroupCard(title = "Memory Configuration") {
                                    ResolveParameterSlider(
                                        label = "Application Memory Limit (%)",
                                        value = sysDraft.maxRamPercent.toFloat(),
                                        valueRange = 25f..95f,
                                        onValueChange = { pct ->
                                            val clamped = pct.roundToInt().coerceIn(25, 95)
                                            sysDraft = sysDraft.copy(
                                                maxRamPercent = clamped,
                                                fusionRamPercent = sysDraft.fusionRamPercent.coerceAtMost((clamped - 5).coerceAtLeast(20))
                                            )
                                        },
                                        defaultValue = 70f,
                                        decimals = 0
                                    )
                                    ResolveParameterSlider(
                                        label = "Node Compositor Cache Limit (%)",
                                        value = sysDraft.fusionRamPercent.toFloat(),
                                        valueRange = 20f..80f,
                                        onValueChange = { pct ->
                                            sysDraft = sysDraft.copy(fusionRamPercent = pct.roundToInt().coerceIn(20, 80))
                                        },
                                        defaultValue = 50f,
                                        decimals = 0
                                    )
                                }
                                SettingsGroupCard(title = "GPU Configuration") {
                                    SettingsLabeledRow("GPU processing mode") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("Auto", "Metal / Vulkan", "OpenCL").forEach { mode ->
                                                ResolvePillButton(
                                                    text = mode,
                                                    isPrimaryAccent = sysDraft.gpuProcessingMode == mode,
                                                    onClick = { sysDraft = sysDraft.copy(gpuProcessingMode = mode) },
                                                    height = 24.dp
                                                )
                                            }
                                        }
                                    }
                                    PrefsCheckboxRow(
                                        label = "Use On-Device Neural Engine optimization for AI Object Mask, Speed Warp & Scene Cut Detection",
                                        checked = sysDraft.useNeuralEngine,
                                        onCheckedChange = { sysDraft = sysDraft.copy(useNeuralEngine = it) }
                                    )
                                }
                            }

                            "Media Storage" -> {
                                SettingsGroupCard(title = "Media Storage Locations") {
                                    SettingsLabeledRow("Primary scratch disk") {
                                        ResolveTextField(
                                            value = sysDraft.primaryScratchLocation,
                                            onValueChange = { sysDraft = sysDraft.copy(primaryScratchLocation = it) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ResolvePillButton(
                                            text = "Browse System Folder...",
                                            onClick = { controller.requestAddMediaStorageFolder() },
                                            height = 24.dp
                                        )
                                        ResolvePillButton(
                                            text = "Reset Default Movies Path",
                                            onClick = {
                                                sysDraft = sysDraft.copy(
                                                    primaryScratchLocation = "/storage/emulated/0/Movies/BookCut Studio Media"
                                                )
                                            },
                                            height = 24.dp
                                        )
                                    }
                                    if (state.customStorageFolders.isNotEmpty()) {
                                        Text(
                                            text = "Mounted Storage Volumes (${state.customStorageFolders.size}):",
                                            fontSize = 10.sp,
                                            color = ResolveColors.TextMuted
                                        )
                                        state.customStorageFolders.forEach { folder ->
                                            Text(
                                                text = "• $folder",
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = ResolveColors.TextSecondary
                                            )
                                        }
                                    }
                                }
                                SettingsGroupCard(title = "Proxy & Smart Cache") {
                                    SettingsLabeledRow("Proxy generation location") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf("Ask When Creating", "Project Media Folder", "Subfolder Next to Media").forEach { loc ->
                                                ResolvePillButton(
                                                    text = loc,
                                                    isPrimaryAccent = sysDraft.proxyGenerationLocation == loc,
                                                    onClick = { sysDraft = sysDraft.copy(proxyGenerationLocation = loc) },
                                                    height = 24.dp
                                                )
                                            }
                                        }
                                    }
                                    ResolveParameterSlider(
                                        label = "Background Smart Cache Idle Timeout (sec)",
                                        value = sysDraft.smartCacheIdleTimeoutSec.toFloat(),
                                        valueRange = 1f..30f,
                                        onValueChange = { sysDraft = sysDraft.copy(smartCacheIdleTimeoutSec = it.roundToInt()) },
                                        defaultValue = 5f,
                                        decimals = 0
                                    )
                                }
                            }

                            "Video and Audio I/O" -> {
                                SettingsGroupCard(title = "Video Monitoring & Audio Engine") {
                                    PrefsCheckboxRow(
                                        label = "Use 10-bit precision in Viewers where available",
                                        subtitle = "Enables wide-gamut Display-P3 / Rec.2020 surface composition on Google Book OS.",
                                        checked = sysDraft.use10BitPrecisionViewers,
                                        onCheckedChange = { sysDraft = sysDraft.copy(use10BitPrecisionViewers = it) }
                                    )
                                    ResolveParameterSlider(
                                        label = "Control Room Dim Level (dB)",
                                        value = sysDraft.monitorDimLevelDb,
                                        valueRange = -40f..-6f,
                                        onValueChange = { sysDraft = sysDraft.copy(monitorDimLevelDb = it) },
                                        defaultValue = -20f,
                                        decimals = 1
                                    )
                                }
                            }

                            else -> {
                                SettingsGroupCard(title = "Hardware Decode & Codec Acceleration") {
                                    PrefsCheckboxRow(
                                        label = "Decode H.264 and H.265 using hardware acceleration",
                                        subtitle = "Uses Android MediaCodec zero-copy hardware decoders when supported by clip profile.",
                                        checked = sysDraft.decodeH264H265Hardware,
                                        onCheckedChange = { sysDraft = sysDraft.copy(decodeH264H265Hardware = it) }
                                    )
                                }
                            }
                        }
                    } else {
                        when (selectedUserCategory) {
                            "UI Settings" -> {
                                var langMenuOpen by remember { mutableStateOf(false) }
                                val languages = listOf(
                                    "English", "日本語 (Japanese)", "Español", "Français",
                                    "Deutsch", "한국어 (Korean)", "简体中文", "Português"
                                )
                                SettingsGroupCard(title = "Workspace Appearance & Language") {
                                    SettingsLabeledRow("Language") {
                                        Box {
                                            SettingsDropdownTrigger(
                                                text = userDraft.uiLanguage,
                                                enabled = true,
                                                onClick = { langMenuOpen = true },
                                                modifier = Modifier.width(210.dp)
                                            )
                                            DropdownMenu(
                                                expanded = langMenuOpen,
                                                onDismissRequest = { langMenuOpen = false },
                                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                            ) {
                                                languages.forEach { lang ->
                                                    DropdownMenuItem(
                                                        text = { Text(lang, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                                        onClick = {
                                                            langMenuOpen = false
                                                            userDraft = userDraft.copy(uiLanguage = lang)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    PrefsCheckboxRow(
                                        label = "Use gray background in Viewers",
                                        checked = userDraft.useGrayBackgroundInViewers,
                                        onCheckedChange = { userDraft = userDraft.copy(useGrayBackgroundInViewers = it) }
                                    )
                                    PrefsCheckboxRow(
                                        label = "Show red focus indicators on active panels",
                                        checked = userDraft.showFocusIndicators,
                                        onCheckedChange = { userDraft = userDraft.copy(showFocusIndicators = it) }
                                    )
                                    SettingsLabeledRow("Performance Mode") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("Auto", "Disabled", "Manual").forEach { pm ->
                                                ResolvePillButton(
                                                    text = pm,
                                                    isPrimaryAccent = userDraft.performanceMode == pm,
                                                    onClick = { userDraft = userDraft.copy(performanceMode = pm) },
                                                    height = 24.dp
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            "Project Save and Load" -> {
                                SettingsGroupCard(title = rStr("Save Settings", "保存設定")) {
                                    PrefsCheckboxRow(
                                        label = rStr("Live Save", "ライブ保存"),
                                        subtitle = rStr(
                                            "Automatically saves every editorial, color, and mixer action immediately and replaces the Edited warning badge.",
                                            "すべての編集・カラー・ミキサー操作を即座に自動保存します。"
                                        ),
                                        checked = userDraft.liveSaveEnabled,
                                        onCheckedChange = { userDraft = userDraft.copy(liveSaveEnabled = it) }
                                    )
                                    PrefsCheckboxRow(
                                        label = "Project Backups",
                                        subtitle = "Periodically snapshots full project database revisions for instant recovery.",
                                        checked = userDraft.projectBackupsEnabled,
                                        onCheckedChange = { userDraft = userDraft.copy(projectBackupsEnabled = it) }
                                    )
                                    if (userDraft.projectBackupsEnabled) {
                                        ResolveParameterSlider(
                                            label = "Backup Interval (minutes)",
                                            value = userDraft.projectBackupIntervalMin.toFloat(),
                                            valueRange = 1f..60f,
                                            onValueChange = { userDraft = userDraft.copy(projectBackupIntervalMin = it.roundToInt()) },
                                            defaultValue = 10f,
                                            decimals = 0
                                        )
                                    }
                                    PrefsCheckboxRow(
                                        label = "Timeline Backups",
                                        subtitle = "Retains independent per-timeline edit snapshots restorable in Project Manager.",
                                        checked = userDraft.timelineBackupsEnabled,
                                        onCheckedChange = { userDraft = userDraft.copy(timelineBackupsEnabled = it) }
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ResolvePillButton(
                                            text = "Create Timeline Backup Now",
                                            onClick = { controller.createTimelineBackup() },
                                            height = 24.dp
                                        )
                                        Text(
                                            text = "${state.activeProject.timelineBackups.size} backup(s) stored in active project",
                                            fontSize = 10.sp,
                                            color = ResolveColors.TextMuted,
                                            modifier = Modifier.align(Alignment.CenterVertically)
                                        )
                                    }
                                }
                            }

                            "Editing" -> {
                                SettingsGroupCard(title = "General Editing Defaults") {
                                    ResolveParameterSlider(
                                        label = "Standard Transition Duration (sec)",
                                        value = userDraft.standardTransitionDurationSec,
                                        valueRange = 0.25f..10f,
                                        onValueChange = { userDraft = userDraft.copy(standardTransitionDurationSec = it) },
                                        defaultValue = 1f,
                                        decimals = 2
                                    )
                                    ResolveParameterSlider(
                                        label = "Standard Generator Duration (sec)",
                                        value = userDraft.standardGeneratorDurationSec,
                                        valueRange = 1f..60f,
                                        onValueChange = { userDraft = userDraft.copy(standardGeneratorDurationSec = it) },
                                        defaultValue = 5f,
                                        decimals = 1
                                    )
                                    ResolveParameterSlider(
                                        label = "Standard Still Duration (sec)",
                                        value = userDraft.standardStillDurationSec,
                                        valueRange = 0.1f..60f,
                                        onValueChange = { userDraft = userDraft.copy(standardStillDurationSec = it) },
                                        defaultValue = 5f,
                                        decimals = 2
                                    )
                                    ResolveParameterSlider(
                                        label = "Default Handles Length (sec)",
                                        value = userDraft.defaultHandlesLengthSec,
                                        valueRange = 0f..10f,
                                        onValueChange = { userDraft = userDraft.copy(defaultHandlesLengthSec = it) },
                                        defaultValue = 1f,
                                        decimals = 1
                                    )
                                    ResolveParameterSlider(
                                        label = "Multiframe Fast Nudge (frames)",
                                        value = userDraft.defaultFastNudgeFrames.toFloat(),
                                        valueRange = 2f..30f,
                                        onValueChange = { userDraft = userDraft.copy(defaultFastNudgeFrames = it.roundToInt()) },
                                        defaultValue = 5f,
                                        decimals = 0
                                    )
                                }
                            }

                            "Color" -> {
                                SettingsGroupCard(title = "LUT, Safe Area & Scopes Defaults") {
                                    SettingsLabeledRow("Default 3D LUT Interpolation") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("Tetrahedral", "Trilinear").forEach { mode ->
                                                ResolvePillButton(
                                                    text = mode,
                                                    isPrimaryAccent = defaultLutInterp == mode,
                                                    onClick = { defaultLutInterp = mode },
                                                    height = 24.dp
                                                )
                                            }
                                        }
                                    }
                                    SettingsLabeledRow("Default Video Scopes Layout") {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(1 to "1-Up", 2 to "2-Up", 4 to "4-Up").forEach { (cnt, lbl) ->
                                                ResolvePillButton(
                                                    text = lbl,
                                                    isPrimaryAccent = defaultScopesLayout == cnt,
                                                    onClick = { defaultScopesLayout = cnt },
                                                    height = 24.dp
                                                )
                                            }
                                        }
                                    }
                                    ResolveParameterSlider(
                                        label = "Action Safe Area (%)",
                                        value = userDraft.actionSafeAreaPercent,
                                        valueRange = 80f..98f,
                                        onValueChange = { userDraft = userDraft.copy(actionSafeAreaPercent = it) },
                                        defaultValue = 93f,
                                        decimals = 0
                                    )
                                    ResolveParameterSlider(
                                        label = "Title Safe Area (%)",
                                        value = userDraft.titleSafeAreaPercent,
                                        valueRange = 70f..95f,
                                        onValueChange = { userDraft = userDraft.copy(titleSafeAreaPercent = it) },
                                        defaultValue = 90f,
                                        decimals = 0
                                    )
                                }
                            }

                            else -> {
                                SettingsGroupCard(title = "Audio Editing & Mixer Undo") {
                                    PrefsCheckboxRow(
                                        label = "Align audio edits to video frame boundaries by default",
                                        subtitle = "When unchecked, Audio supports sub-frame sample-accurate slip and trim.",
                                        checked = userDraft.alignAudioEditsToFrameBoundaries,
                                        onCheckedChange = { userDraft = userDraft.copy(alignAudioEditsToFrameBoundaries = it) }
                                    )
                                    PrefsCheckboxRow(
                                        label = "Include Audio Mixer fader/pan events in Editorial Undo stack",
                                        checked = userDraft.includeMixerEventsInUndo,
                                        onCheckedChange = { userDraft = userDraft.copy(includeMixerEventsInUndo = it) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Footer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                ResolvePillButton(
                    text = rStr("Cancel", "キャンセル"),
                    onClick = { controller.updateUi { it.copy(showPreferencesDialog = false) } },
                    modifier = Modifier.width(105.dp)
                )
                Spacer(Modifier.width(10.dp))
                ResolvePillButton(
                    text = rStr("Save", "保存"),
                    isPrimaryAccent = true,
                    onClick = {
                        val parsedPort = mcpPortText.toIntOrNull()?.coerceIn(1024, 65535) ?: sysDraft.mcpServerPort
                        val finalSysDraft = sysDraft.copy(mcpServerPort = parsedPort)
                        if (defaultLutInterp != state.activeProject.settings.lut3dInterpolation) {
                            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, null) { proj ->
                                proj.copy(settings = proj.settings.copy(lut3dInterpolation = defaultLutInterp))
                            }
                        }
                        controller.updateUi {
                            it.copy(
                                systemPreferences = finalSysDraft,
                                userPreferences = userDraft,
                                colorScopesLayoutCount = defaultScopesLayout,
                                showPreferencesDialog = false,
                                statusBannerMessage = if (userDraft.liveSaveEnabled) {
                                    "Preferences saved (Live Save Active)"
                                } else {
                                    "Preferences saved"
                                }
                            )
                        }
                        if (userDraft.liveSaveEnabled) {
                            controller.saveCurrentProject()
                        }
                    },
                    modifier = Modifier.width(105.dp)
                )
            }
        }
    }
    }
}
