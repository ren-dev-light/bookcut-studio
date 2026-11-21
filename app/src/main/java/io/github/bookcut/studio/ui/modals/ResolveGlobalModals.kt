/**
 * Global modal dialog router and media/audio fallback confirmation modals for BookCut Studio.
 *
 * Orchestrates workspace-wide modal presentation from [ResolveWorkspaceState] flags—including
 * Project Manager, Project Settings, Quick Export, Preferences, Keyboard Customization, Clip Attributes,
 * Marker/Editorial dialogs, Motion Graphics Template Workshop, and AI/Audio tools—while hosting
 * Save Project As, Resolution/Frame-Rate mismatch prompts, and Fairlight bounce/export fallbacks.
 *
 * 【日本語】
 * BookCut Studio 全体で使用されるグローバルモーダルルーターおよびメディア・オーディオ確認ダイアログ群。
 * [ResolveWorkspaceState] の表示フラグに基づき、プロジェクトマネージャー、プロジェクト設定、クイック書き出し、
 * 環境設定、キーボードカスタマイズ、クリップ属性、マーカー・編集ダイアログ、モーショングラフィックス・ワークショップ、
 * AI・音声ツールを一元的にルーティングし、別名保存や解像度・フレームレート不一致確認、オーディオバウンス代替ダイアログを提供します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.*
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
import io.github.bookcut.studio.ui.chrome.FairlightNormalizeAudioDialog

/**
 * Central modal dispatcher mounted at the root of BookCut Studio.
 * Evaluates active dialog flags on [ResolveWorkspaceState] and renders the corresponding modal windows.
 *
 * 【日本語】
 * BookCut Studio ルートにマウントされる中央モーダルディスパッチャー。
 * [ResolveWorkspaceState] の各種ダイアログ表示フラグを監視し、対応するモーダルウィンドウを描画します。
 */
@Composable
fun ResolveModalHost(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    if (state.showProjectManager) {
        ProjectManagerModal(state = state, controller = controller)
    }
    if (state.showCreateProjectDialog) {
        CreateNewProjectDialog(state = state, controller = controller)
    }
    if (state.showProjectSettings) {
        ProjectSettingsDialog(state = state, controller = controller)
    }
    if (state.showQuickExportDialog) {
        QuickExportDialog(state = state, controller = controller)
    }
    if (state.showNewTimelineDialog) {
        NewTimelineDialog(state = state, controller = controller)
    }
    if (state.showNewPhotoAlbumDialog) {
        NewPhotoAlbumDialog(state = state, controller = controller)
    }
    if (state.showPreferencesDialog) {
        PreferencesModalDialog(state = state, controller = controller)
    }
    if (state.showKeyboardCustomizationDialog) {
        KeyboardCustomizationDialog(state = state, controller = controller)
    }
    if (state.showClipAttributesDialog) {
        ClipAttributesModalDialog(state = state, controller = controller)
    }
    if (state.showModifyMarkerDialog) {
        ModifyMarkerModalDialog(state = state, controller = controller)
    }
    if (state.showPasteAttributesDialog && state.currentPage != ResolvePage.PHOTO) {
        PasteAttributesModal(state = state, controller = controller)
    }
    if (state.showChangeClipSpeedModal) {
        ChangeClipSpeedModal(state = state, controller = controller)
    }
    if (state.showChangeClipDurationModal) {
        ChangeClipDurationModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showChangeClipDurationModal = false) } }
        )
    }
    if (state.showExtrasDownloadManagerDialog) {
        ExtrasDownloadManagerModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showExtrasDownloadManagerDialog = false) } }
        )
    }
    if (state.showSetupAiAssistantsDialog) {
        SetupAiAssistantsModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showSetupAiAssistantsDialog = false) } }
        )
    }
    if (state.showRippleDeleteSilenceModal) {
        RippleDeleteSilenceModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showRippleDeleteSilenceModal = false) } }
        )
    }
    if (state.showNormalizeAudioModalGlobal) {
        FairlightNormalizeAudioDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showNormalizeAudioModalGlobal = false) } }
        )
    }
    if (state.showCreateSubtitlesFromAudioModal) {
        CreateSubtitlesFromAudioModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showCreateSubtitlesFromAudioModal = false) } }
        )
    }
    if (state.showAudioTranscriptionModal) {
        AudioTranscriptionModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showAudioTranscriptionModal = false) } }
        )
    }
    if (state.showPackageManagerModal) {
        TemplatePackageManagerModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showPackageManagerModal = false) } }
        )
    }
    if (state.showMotionGraphicsWorkshopModal) {
        MotionGraphicsWorkshopModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showMotionGraphicsWorkshopModal = false) } }
        )
    }
    if (state.showCreateMacroModal) {
        CreateFusionMacroModalDialog(
            state = state,
            controller = controller,
            onDismiss = { controller.updateUi { it.copy(showCreateMacroModal = false) } }
        )
    }
    if (state.showNewMulticamDialog) {
        NewMulticamClipModal(state = state, controller = controller)
    }
    if (state.showNewCompoundClipDialog) {
        NewCompoundClipModal(state = state, controller = controller)
    }
    if (state.showSaveProjectAsDialog) {
        SaveProjectAsGlobalModal(state = state, controller = controller)
    }
    if (state.showSceneCutDetectorModal && state.currentPage != ResolvePage.MEDIA) {
        SceneCutDetectorGlobalModal(state = state, controller = controller)
    }
    if (state.showBounceMixModal && state.currentPage != ResolvePage.FAIRLIGHT) {
        GlobalBounceMixFallbackModal(state = state, controller = controller)
    }
    if (state.showExportAudioFilesModal && state.currentPage != ResolvePage.FAIRLIGHT) {
        GlobalExportAudioFilesFallbackModal(state = state, controller = controller)
    }
    if (state.pendingResolutionMismatchMediaId != null) {
        ResolutionMismatchGlobalModal(state = state, controller = controller)
    } else if (state.pendingFpsMismatchMediaId != null) {
        FpsMismatchGlobalModal(state = state, controller = controller)
    }
}

/**
 * Convenience dialog wrapper presenting [ProjectManagerModal].
 *
 * 【日本語】[ProjectManagerModal] を表示するラッパーダイアログ。
 */
@Composable
fun ProjectManagerModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    ProjectManagerModal(state = state, controller = controller)
}

/**
 * Convenience dialog wrapper presenting [ProjectSettingsDialog].
 *
 * 【日本語】[ProjectSettingsDialog] を表示するラッパーダイアログ。
 */
@Composable
fun ProjectSettingsModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    ProjectSettingsDialog(state = state, controller = controller)
}

/**
 * Convenience dialog wrapper presenting [QuickExportDialog].
 *
 * 【日本語】[QuickExportDialog] を表示するラッパーダイアログ。
 */
@Composable
fun QuickExportModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    QuickExportDialog(state = state, controller = controller)
}

/**
 * Convenience dialog wrapper presenting [NewTimelineDialog].
 *
 * 【日本語】[NewTimelineDialog] を表示する新規タイムライン作成ラッパーダイアログ。
 */
@Composable
fun CreateNewTimelineDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    NewTimelineDialog(state = state, controller = controller)
}

/**
 * Global "Save Project As..." dialog allowing the user to clone the active project under a new name.
 *
 * 【日本語】現在のプロジェクトを新しい名前で複製保存するグローバル「別名でプロジェクトを保存」ダイアログ。
 */
@Composable
private fun SaveProjectAsGlobalModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    var draftName by remember(state.activeProject.id) { mutableStateOf("${state.activeProject.name} Copy") }
    ResolveDesktopDialog(onDismissRequest = { controller.updateUi { it.copy(showSaveProjectAsDialog = false) } }) {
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
                Text(rStr("Save Project As", "プロジェクトを別名で保存"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(rStr("Project Name", "プロジェクト名"), fontSize = 11.sp, color = ResolveColors.TextSecondary)
                ResolveTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    placeholder = "Untitled Project Copy",
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(
                        text = rStr("Cancel", "キャンセル"),
                        onClick = { controller.updateUi { it.copy(showSaveProjectAsDialog = false) } }
                    )
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = rStr("Save", "保存"),
                        isPrimaryAccent = true,
                        enabled = draftName.isNotBlank(),
                        onClick = {
                            val clean = draftName.trim()
                            controller.updateUi { it.copy(showSaveProjectAsDialog = false) }
                            controller.saveProjectAs(clean)
                        }
                    )
                }
            }
        }
    }
}


// ============================================================================
// RESOLUTION, FPS MISMATCH & AUDIO FALLBACK MODALS / 解像度・FPS不一致確認＆音声書き出し代替モーダル
//     (`state.pendingResolutionMismatchMediaId`, `state.pendingFpsMismatchMediaId`)
// ============================================================================

/**
 * Prompts the user when imported/inserted media resolution differs from the current project timeline settings.
 *
 * 【日本語】読み込んだメディアの解像度が現在のタイムライン設定と異なる際に設定変更を確認するモーダル。
 */
@Composable
fun ResolutionMismatchGlobalModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val pendingId = state.pendingResolutionMismatchMediaId ?: return
    val mediaItem = remember(project.mediaPool, pendingId) {
        project.mediaPool.firstOrNull { it.id == pendingId }
    }

    if (mediaItem == null || mediaItem.width <= 0 || mediaItem.height <= 0) {
        LaunchedEffect(pendingId) {
            controller.updateUi { it.copy(pendingResolutionMismatchMediaId = null) }
        }
        return
    }

    val alsoUpdateFps = state.pendingFpsMismatchMediaId == pendingId && !project.settings.isTimelineFrameRateLocked
    val candidateFps = (state.pendingFpsMismatchValue ?: mediaItem.fps).takeIf { it.isFinite() && it > 0.0 }
    val clampedSettings = remember(project.settings, mediaItem.width, mediaItem.height, alsoUpdateFps, candidateFps) {
        project.settings.copy(
            timelineResolutionWidth = mediaItem.width,
            timelineResolutionHeight = mediaItem.height,
            timelineFrameRate = if (alsoUpdateFps && candidateFps != null) candidateFps else project.settings.timelineFrameRate,
            playbackFrameRate = if (alsoUpdateFps && candidateFps != null) candidateFps else project.settings.playbackFrameRate
        ).clampedForFreeEdition()
    }

    fun dismissDontChange() {
        controller.updateUi {
            it.copy(
                pendingResolutionMismatchMediaId = null,
                pendingFpsMismatchMediaId = if (it.pendingFpsMismatchMediaId == pendingId) null else it.pendingFpsMismatchMediaId,
                pendingFpsMismatchValue = if (it.pendingFpsMismatchMediaId == pendingId) null else it.pendingFpsMismatchValue
            )
        }
    }

    Dialog(onDismissRequest = ::dismissDontChange) {
        Column(
            modifier = Modifier
                .width(460.dp)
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
                    text = "Change Project & Timeline Resolution?",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "The clip '${mediaItem.name}' (${mediaItem.width} x ${mediaItem.height}" +
                        (if (alsoUpdateFps && candidateFps != null) " @ ${formatFpsLabel(candidateFps)} fps" else "") +
                        ") has a different format than the current project settings " +
                        "(${project.settings.timelineResolutionWidth} x ${project.settings.timelineResolutionHeight}).\n\n" +
                        "Would you like to update your project and timeline resolution to " +
                        "${clampedSettings.timelineResolutionWidth} x ${clampedSettings.timelineResolutionHeight}?",
                    fontSize = 11.sp,
                    color = ResolveColors.TextSecondary,
                    lineHeight = 16.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    ResolvePillButton(
                        text = "Don't Change",
                        onClick = ::dismissDontChange
                    )
                    Spacer(Modifier.width(10.dp))
                    ResolvePillButton(
                        text = "Change",
                        isPrimaryAccent = true,
                        onClick = {
                            val targetW = clampedSettings.timelineResolutionWidth
                            val targetH = clampedSettings.timelineResolutionHeight
                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Project resolution updated to ${targetW}x${targetH}"
                            ) { proj ->
                                val nextSettings = proj.settings.copy(
                                    timelineResolutionWidth = targetW,
                                    timelineResolutionHeight = targetH,
                                    timelineFrameRate = clampedSettings.timelineFrameRate,
                                    playbackFrameRate = clampedSettings.playbackFrameRate
                                ).clampedForFreeEdition()
                                val activeTlId = proj.activeTimelineId
                                proj.copy(
                                    settings = nextSettings,
                                    timelines = proj.timelines.map { tl ->
                                        if (tl.id == activeTlId && tl.useCustomSettings) {
                                            tl.copy(
                                                customWidth = targetW,
                                                customHeight = targetH,
                                                customFps = if (alsoUpdateFps) nextSettings.timelineFrameRate else tl.customFps
                                            ).clampedForFreeEdition()
                                        } else tl
                                    }
                                )
                            }
                            dismissDontChange()
                        }
                    )
                }
            }
        }
    }
}

/**
 * Prompts the user when imported first-clip frame rate differs from the current timeline frame rate,
 * offering to match project/timeline FPS before locking timeline timing.
 *
 * 【日本語】タイムラインへの初回クリップ追加時にフレームレートが異なる場合、プロジェクトFPSを一致させるか確認するモーダル。
 */
@Composable
fun FpsMismatchGlobalModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val pendingId = state.pendingFpsMismatchMediaId ?: return
    val mediaItem = remember(project.mediaPool, pendingId) {
        project.mediaPool.firstOrNull { it.id == pendingId }
    }
    val rawTargetFps = state.pendingFpsMismatchValue ?: mediaItem?.fps

    if (rawTargetFps == null || !rawTargetFps.isFinite() || rawTargetFps <= 0.0 || project.settings.isTimelineFrameRateLocked) {
        LaunchedEffect(pendingId) {
            controller.updateUi {
                it.copy(
                    pendingFpsMismatchMediaId = null,
                    pendingFpsMismatchValue = null
                )
            }
        }
        return
    }

    val clampedSettings = remember(project.settings, rawTargetFps) {
        project.settings.copy(
            timelineFrameRate = rawTargetFps,
            playbackFrameRate = rawTargetFps
        ).clampedForFreeEdition()
    }

    fun dismissFpsPrompt() {
        controller.updateUi {
            it.copy(
                pendingFpsMismatchMediaId = null,
                pendingFpsMismatchValue = null
            )
        }
    }

    Dialog(onDismissRequest = ::dismissFpsPrompt) {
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
                Text(
                    text = "Change Project Frame Rate?",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "The selected clips have a different frame rate (${formatFpsLabel(clampedSettings.timelineFrameRate)} fps) " +
                        "than the current project settings (${formatFpsLabel(project.settings.timelineFrameRate)} fps). " +
                        "Would you like to change your timeline frame rate to match?",
                    fontSize = 11.sp,
                    color = ResolveColors.TextSecondary,
                    lineHeight = 16.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    ResolvePillButton(text = "Don't Change", onClick = ::dismissFpsPrompt)
                    Spacer(Modifier.width(10.dp))
                    ResolvePillButton(
                        text = "Change",
                        isPrimaryAccent = true,
                        onClick = {
                            val fps = clampedSettings.timelineFrameRate
                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Project frame rate updated to ${formatFpsLabel(fps)} fps"
                            ) { proj ->
                                proj.copy(
                                    settings = proj.settings.copy(
                                        timelineFrameRate = fps,
                                        playbackFrameRate = fps
                                    ).clampedForFreeEdition()
                                )
                            }
                            dismissFpsPrompt()
                        }
                    )
                }
            }
        }
    }
}

/**
 * Global modal dialog for bouncing the active timeline audio mix to a new WAV file and track from any workspace page.
 *
 * 【日本語】任意のページからアクティブタイムラインのオーディオミックスをWAVへバウンスして新規トラックに配置するモーダル。
 */
@Composable
private fun GlobalBounceMixFallbackModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    var sourceBus by remember { mutableStateOf("Bus 1") }
    var bitDepth by remember { mutableIntStateOf(24) }
    var muteSourceTracks by remember { mutableStateOf(false) }
    var trackName by remember { mutableStateOf("Bounced Mix") }

    val onDismiss = {
        controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(showBounceMixModal = false)) }
    }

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
                Text("Bounce Mix to Track", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Destination Track Name", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                ResolveTextField(
                    value = trackName,
                    onValueChange = { trackName = it },
                    placeholder = "Bounced Mix",
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Bit Depth:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    listOf(16, 24, 32).forEach { bd ->
                        ResolvePillButton(
                            text = if (bd == 32) "32-bit Float" else "$bd-bit",
                            isPrimaryAccent = bitDepth == bd,
                            height = 22.dp,
                            onClick = { bitDepth = bd }
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable { muteSourceTracks = !muteSourceTracks }
                ) {
                    Checkbox(
                        checked = muteSourceTracks,
                        onCheckedChange = { muteSourceTracks = it },
                        modifier = Modifier.size(18.dp)
                    )
                    Text("Mute source tracks after bounce", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Cancel", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Bounce",
                        isPrimaryAccent = true,
                        onClick = {
                            onDismiss()
                            controller.bounceMixToTrack(
                                sourceBusOrLabel = sourceBus,
                                bitDepth = bitDepth,
                                muteSourceTracks = muteSourceTracks,
                                destinationTrackName = trackName.ifBlank { "Bounced Mix" }
                            )
                        }
                    )
                }
            }
        }
    }
}

/**
 * Global modal dialog for exporting individual or stem audio files from selected clips/tracks across pages.
 *
 * 【日本語】選択クリップやトラックの音声ファイルを個別またはステム単位で書き出すグローバルモーダル。
 */
@Composable
private fun GlobalExportAudioFilesFallbackModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    var bitDepth by remember { mutableIntStateOf(24) }
    var includeClipGain by remember { mutableStateOf(true) }
    var includeTrackFx by remember { mutableStateOf(false) }
    var exportStems by remember { mutableStateOf(false) }

    val onDismiss = {
        controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(showExportAudioFilesModal = false)) }
    }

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
                Text("Export Audio Files", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Bit Depth:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    listOf(16, 24, 32).forEach { bd ->
                        ResolvePillButton(
                            text = if (bd == 32) "32-bit Float" else "$bd-bit",
                            isPrimaryAccent = bitDepth == bd,
                            height = 22.dp,
                            onClick = { bitDepth = bd }
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable { includeClipGain = !includeClipGain }
                ) {
                    Checkbox(checked = includeClipGain, onCheckedChange = { includeClipGain = it }, modifier = Modifier.size(18.dp))
                    Text("Include Clip Gain & Fades", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable { includeTrackFx = !includeTrackFx }
                ) {
                    Checkbox(checked = includeTrackFx, onCheckedChange = { includeTrackFx = it }, modifier = Modifier.size(18.dp))
                    Text("Include Track EQ & Dynamics", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable { exportStems = !exportStems }
                ) {
                    Checkbox(checked = exportStems, onCheckedChange = { exportStems = it }, modifier = Modifier.size(18.dp))
                    Text("Export Track Stems", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ResolvePillButton(text = "Cancel", onClick = onDismiss)
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Export",
                        isPrimaryAccent = true,
                        onClick = {
                            onDismiss()
                            controller.exportAudioFiles(
                                targetDirectory = state.activeProject.deliverSettings.targetDirectory,
                                bitDepth = bitDepth,
                                includeClipGain = includeClipGain,
                                includeTrackFx = includeTrackFx,
                                exportStems = exportStems
                            )
                        }
                    )
                }
            }
        }
    }
}
