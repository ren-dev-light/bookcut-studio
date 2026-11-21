/**
 * Multi-category Project Settings modal dialog (`File > Project Settings...`, `Shift+9`).
 *
 * Hosts searchable left-hand category navigation and detailed configuration panels for Master Settings
 * (timeline resolution, frame rate, playback/proxy media), Color Management, Image Scaling, Audio,
 * Camera RAW, Subtitles & Transcription, Path Mapping, and General Options, plus shared settings row primitives.
 *
 * 【日本語】
 * マルチカテゴリ対応のプロジェクト設定モーダルダイアログ（`File > Project Settings...` / `Shift+9`）。
 * キーワード検索対応の左サイドバーと、マスター設定（タイムライン解像度、フレームレート、プロキシ・最適化メディア）、
 * カラーマネジメント、イメージスケーリング、オーディオ設定、カメラRAW、字幕・文字起こし、パスマッピング、
 * 一般オプションの各設定セクションおよび共通UI行コンポーネントを提供します。
 */
package io.github.bookcut.studio.ui.modals

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.i18n.LocalResolveUiLang
import io.github.bookcut.studio.core.i18n.ResolveI18n
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveDesktopDialog
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ============================================================================
// 3. PROJECT SETTINGS DIALOG / プロジェクト設定ダイアログ (`Shift+9`)
// ============================================================================

private val ProjectSettingsCategories = listOf(
    "Master Settings",
    "Cloud Library",
    "Image Scaling",
    "Color Management",
    "General Options",
    "Camera Raw",
    "Capture and Playback",
    "Subtitles and Transcription",
    "VFX",
    "Audio",
    "Path Mapping"
)

private fun projectSettingsCategoryDisplay(category: String, isJa: Boolean): String {
    if (!isJa) return category
    return when (category) {
        "Master Settings" -> "マスター設定"
        "Cloud Library" -> "クラウドライブラリ"
        "Image Scaling" -> "イメージスケーリング"
        "Color Management" -> "カラーマネジメント"
        "General Options" -> "一般オプション"
        "Camera Raw" -> "Camera Raw"
        "Capture and Playback" -> "キャプチャー・再生"
        "Subtitles and Transcription" -> "字幕と文字起こし"
        "VFX" -> "VFX"
        "Audio" -> "オーディオ"
        "Path Mapping" -> "パスマッピング"
        else -> ResolveI18n.tr(category, true)
    }
}

/**
 * Comprehensive Project Settings modal (`Shift+9`) with live keyword filtering across Master Settings,
 * Color Management, Image Scaling, Audio, Camera RAW, Subtitles, Path Mapping, and General Options.
 *
 * 【日本語】
 * マスター設定、カラーマネジメント、イメージスケーリング、オーディオ、カメラRAW、字幕、パスマッピング、一般設定を横断検索・編集できる
 * プロジェクト設定モーダルダイアログ（`Shift+9`）。
 */
@Composable
fun ProjectSettingsDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val isJa = LocalResolveUiLang.current.isJa || ResolveI18n.isJapanese(state.userPreferences.uiLanguage)
    var draft by remember(project.id, project.settings) { mutableStateOf(project.settings) }
    var searchFilter by remember { mutableStateOf("") }
    var activeCategory by remember { mutableStateOf("Master Settings") }
    var presetMenuOpen by remember { mutableStateOf(false) }

    val builtInSettingsPresets = remember {
        linkedMapOf(
            "HD 1080p 24fps Rec.709" to ProjectSettings(),
            "HD 1080p 29.97fps Rec.709" to ProjectSettings(
                timelineResolutionWidth = 1920,
                timelineResolutionHeight = 1080,
                timelineFrameRate = 29.97,
                playbackFrameRate = 29.97
            ),
            "Ultra HD 2160p 24fps Studio WG" to ProjectSettings(
                timelineResolutionWidth = 3840,
                timelineResolutionHeight = 2160,
                colorScienceMode = ColorScienceMode.DAVINCI_YRGB_COLOR_MANAGED,
                timelineColorSpace = "Studio Wide Gamut",
                lut3dInterpolation = "Tetrahedral"
            )
        )
    }
    val savedSettingsPresets = remember(state.userPreferences.savedProjectSettingsPresets) {
        LinkedHashMap<String, ProjectSettings>(builtInSettingsPresets).apply {
            putAll(state.userPreferences.savedProjectSettingsPresets)
        }
    }

    // Timeline frame rate permanently locks once any timeline exists
    val isFpsLocked = project.settings.isTimelineFrameRateLocked ||
        project.timelines.isNotEmpty() ||
        draft.isTimelineFrameRateLocked

    val visibleCategories = remember(searchFilter) {
        if (searchFilter.isBlank()) {
            ProjectSettingsCategories
        } else {
            ProjectSettingsCategories.filter { cat ->
                cat.contains(searchFilter, ignoreCase = true) ||
                    categoryKeywords(cat).any { kw -> kw.contains(searchFilter, ignoreCase = true) }
            }
        }
    }

    LaunchedEffect(visibleCategories) {
        if (visibleCategories.isNotEmpty() && activeCategory !in visibleCategories) {
            activeCategory = visibleCategories.first()
        }
    }

    fun commitSettings(applyToActiveTimelineToo: Boolean) {
        val sanitized = draft.clampedForFreeEdition()
        val msg = if (applyToActiveTimelineToo) {
            "Saved Project Settings & Applied ${sanitized.timelineResolutionWidth}x${sanitized.timelineResolutionHeight} to Active Timeline"
        } else {
            "Updated Project Settings (${sanitized.timelineResolutionWidth}x${sanitized.timelineResolutionHeight})"
        }
        controller.mutateProject(
            domain = UndoStackDomain.TIMELINE_EDITORIAL,
            bannerMessage = msg
        ) { proj ->
            val activeTlId = proj.activeTimeline?.id
            val updatedTimelines = if (applyToActiveTimelineToo && activeTlId != null) {
                proj.timelines.map { tl ->
                    if (tl.id == activeTlId) {
                        tl.copy(
                            useCustomSettings = true,
                            customWidth = sanitized.timelineResolutionWidth,
                            customHeight = sanitized.timelineResolutionHeight,
                            customFps = sanitized.timelineFrameRate
                        )
                    } else tl
                }
            } else {
                proj.timelines
            }
            proj.copy(settings = sanitized, timelines = updatedTimelines)
        }
        controller.updateUi { it.copy(showProjectSettings = false) }
    }

    ResolveDesktopDialog(
        onDismissRequest = { controller.updateUi { it.copy(showProjectSettings = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .fillMaxHeight(0.88f)
                .widthIn(min = 740.dp, max = 1080.dp)
                .heightIn(min = 500.dp, max = 840.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF212226))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Header with 3-dot Preset Saver Menu
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = rStr("Project Settings: ${project.name}", "プロジェクト設定: ${project.name}"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (state.userPreferences.defaultProjectSettingsPreset != null) {
                    val defPreset = state.userPreferences.defaultProjectSettingsPreset
                    Text(
                        text = rStr(
                            "Default: ${defPreset.timelineResolutionWidth}x${defPreset.timelineResolutionHeight} @ ${formatFpsLabel(defPreset.timelineFrameRate)} fps",
                            "デフォルト: ${defPreset.timelineResolutionWidth}x${defPreset.timelineResolutionHeight} @ ${formatFpsLabel(defPreset.timelineFrameRate)} fps"
                        ),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.CoralRed
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    text = rStr(
                        "Free Edition Cap: Ultra HD (3840 × 2160) 60 fps",
                        "無償版上限: Ultra HD (3840 × 2160) 60 fps"
                    ),
                    fontSize = 10.sp,
                    color = ResolveColors.TextMuted
                )
                Spacer(Modifier.width(10.dp))

                Box {
                    IconButton(
                        onClick = { presetMenuOpen = true },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreHoriz,
                            contentDescription = "Project Settings Presets",
                            tint = ResolveColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = presetMenuOpen,
                        onDismissRequest = { presetMenuOpen = false },
                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = rStr(
                                        "Save Current Settings as Default Preset",
                                        "現在の設定をデフォルトプリセットとして保存"
                                    ),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ResolveColors.TextPrimary
                                )
                            },
                            onClick = {
                                presetMenuOpen = false
                                val defaultPreset = draft.clampedForFreeEdition().copy(isTimelineFrameRateLocked = false)
                                controller.updateUi { ui ->
                                    ui.copy(
                                        userPreferences = ui.userPreferences.copy(defaultProjectSettingsPreset = defaultPreset),
                                        statusBannerMessage = "Saved Default Project Preset (${defaultPreset.timelineResolutionWidth}x${defaultPreset.timelineResolutionHeight} @ ${formatFpsLabel(defaultPreset.timelineFrameRate)} fps)"
                                    )
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = rStr("Reset Default Preset", "デフォルトプリセットをリセット"),
                                    fontSize = 11.sp,
                                    color = if (state.userPreferences.defaultProjectSettingsPreset != null) ResolveColors.CoralRed else ResolveColors.TextMuted
                                )
                            },
                            enabled = state.userPreferences.defaultProjectSettingsPreset != null,
                            onClick = {
                                presetMenuOpen = false
                                controller.updateUi { ui ->
                                    ui.copy(
                                        userPreferences = ui.userPreferences.copy(defaultProjectSettingsPreset = null),
                                        statusBannerMessage = "Reset Default Project Settings Preset"
                                    )
                                }
                            }
                        )
                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = rStr("Save Current Settings as Preset", "現在の設定をプリセットとして保存"),
                                    fontSize = 11.sp,
                                    color = ResolveColors.TextPrimary
                                )
                            },
                            onClick = {
                                presetMenuOpen = false
                                val userCount = state.userPreferences.savedProjectSettingsPresets.size + 1
                                val name = "Custom ${draft.timelineResolutionWidth}x${draft.timelineResolutionHeight} @ ${formatFpsLabel(draft.timelineFrameRate)}fps ($userCount)"
                                val sanitizedPreset = draft.clampedForFreeEdition().copy(isTimelineFrameRateLocked = false)
                                controller.updateUi { ui ->
                                    val nextMap = LinkedHashMap(ui.userPreferences.savedProjectSettingsPresets).apply {
                                        put(name, sanitizedPreset)
                                    }
                                    ui.copy(
                                        userPreferences = ui.userPreferences.copy(savedProjectSettingsPresets = nextMap),
                                        statusBannerMessage = "Saved Project Settings Preset '$name'"
                                    )
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = rStr("Reset to System Default", "システムデフォルトにリセット"),
                                    fontSize = 11.sp,
                                    color = ResolveColors.CoralRed
                                )
                            },
                            onClick = {
                                presetMenuOpen = false
                                draft = ProjectSettings(
                                    timelineFrameRate = if (isFpsLocked) draft.timelineFrameRate else 24.0,
                                    isTimelineFrameRateLocked = isFpsLocked,
                                    rawProfile = "Camera RAW"
                                )
                            }
                        )
                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                        savedSettingsPresets.forEach { (presetName, presetVal) ->
                            DropdownMenuItem(
                                text = { Text("Load: $presetName", fontSize = 11.sp, color = ResolveColors.TextSecondary) },
                                onClick = {
                                    presetMenuOpen = false
                                    draft = if (isFpsLocked) {
                                        presetVal.copy(
                                            timelineFrameRate = draft.timelineFrameRate,
                                            isTimelineFrameRateLocked = true
                                        )
                                    } else presetVal
                                }
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Body: Left 11-Category Sidebar + Q Search | Right Settings Cards
            Row(modifier = Modifier.weight(1f)) {
                Column(
                    modifier = Modifier
                        .width(214.dp)
                        .fillMaxHeight()
                        .background(Color(0xFF212226))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ResolveTextField(
                            value = searchFilter,
                            onValueChange = { searchFilter = it },
                            placeholder = "Q Search",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    visibleCategories.forEach { category ->
                        val isSelected = activeCategory == category
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(30.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (isSelected) Color(0xFF141517) else Color.Transparent)
                                .clickable { activeCategory = category }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            Text(
                                text = projectSettingsCategoryDisplay(category, isJa),
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // Right Category Details
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (activeCategory) {
                        "Master Settings" -> MasterSettingsSection(
                            draft = draft,
                            isFpsLocked = isFpsLocked,
                            onUpdate = { draft = it.clampedForFreeEdition() }
                        )
                        "Color Management" -> ColorManagementSection(
                            draft = draft,
                            onUpdate = { draft = it }
                        )
                        "Image Scaling" -> ImageScalingSection(
                            draft = draft,
                            onUpdate = { draft = it }
                        )
                        "Audio", "Fairlight" -> FairlightSettingsSection(
                            draft = draft,
                            onUpdate = { draft = it }
                        )
                        "Camera Raw" -> CameraRawSettingsSection(
                            draft = draft,
                            onUpdate = { draft = it }
                        )
                        "Subtitles and Transcription" -> SubtitlesTranscriptionSettingsSection(
                            draft = draft,
                            onUpdate = { draft = it }
                        )
                        "Path Mapping" -> PathMappingSettingsSection(
                            draft = draft,
                            onUpdate = { draft = it }
                        )
                        "General Options" -> GeneralOptionsSettingsSection(
                            draft = draft,
                            onUpdate = { draft = it }
                        )
                        else -> AuxiliaryProjectCategorySection(
                            category = activeCategory,
                            draft = draft,
                            onUpdate = { draft = it }
                        )
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Footer: [Save & Apply to Active Timeline (Alt+Save)] ... [Cancel] [Save]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(Color(0xFF1D1E22))
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ResolvePillButton(
                    text = rStr("Save & Apply to Active Timeline", "保存してアクティブなタイムラインに適用"),
                    onClick = { commitSettings(applyToActiveTimelineToo = true) }
                )
                Spacer(Modifier.weight(1f))
                ResolvePillButton(
                    text = rStr("Cancel", "キャンセル"),
                    onClick = { controller.updateUi { it.copy(showProjectSettings = false) } },
                    modifier = Modifier.width(105.dp)
                )
                Spacer(Modifier.width(12.dp))
                ResolvePillButton(
                    text = rStr("Save", "保存"),
                    isPrimaryAccent = true,
                    onClick = { commitSettings(applyToActiveTimelineToo = false) },
                    modifier = Modifier.width(105.dp)
                )
            }
        }
    }
}

private fun categoryKeywords(category: String): List<String> = when (category) {
    "Master Settings" -> listOf("resolution", "frame rate", "fps", "aspect", "cache", "proxy", "vertical", "ultra hd")
    "Cloud Library" -> listOf("cloud", "sync", "presentations", "proxy")
    "Image Scaling" -> listOf("mismatch", "crop", "fit", "stretch", "resize", "sharper", "bicubic", "optical flow", "retime")
    "Color Management" -> listOf("yrgb", "aces", "rec.709", "gamma", "hdr", "nits", "lut", "tetrahedral", "trilinear", "broadcast safe")
    "General Options" -> listOf("burn-in", "timecode", "undo", "auto save")
    "Camera Raw" -> listOf("braw", "dng", "arri", "red", "sony", "exposure", "iso", "temp")
    "Capture and Playback" -> listOf("external_sdi", "sdi", "monitoring")
    "Subtitles and Transcription" -> listOf("caption", "cea", "characters", "cps", "srt")
    "VFX" -> listOf("ram cache", "float32", "openpbr")
    "Audio" -> listOf("lufs", "loudness", "ebu", "sample rate", "48000")
    "Path Mapping" -> listOf("media location", "mount", "path", "remote", "local")
    else -> emptyList()
}

/**
 * Styled container card grouping related settings rows under a section title across BookCut Studio modals.
 *
 * 【日本語】設定モーダル内で関連する設定行をセクション見出し付きでグループ化する共通カードコンテナ。
 */
@Composable
internal fun SettingsGroupCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextPrimary
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun MasterSettingsSection(
    draft: ProjectSettings,
    isFpsLocked: Boolean,
    onUpdate: (ProjectSettings) -> Unit
) {
    val resolutionPresets = listOf(
        "1280 x 720 HD 720p" to (1280 to 720),
        "1920 x 1080 HD" to (1920 to 1080),
        "2560 x 1440 QHD" to (2560 to 1440),
        "3840 x 2160 Ultra HD" to (3840 to 2160)
    )
    val fpsChoices = listOf(16.0, 23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 59.94, 60.0)
    var resMenuOpen by remember { mutableStateOf(false) }
    var fpsMenuOpen by remember { mutableStateOf(false) }

    SettingsGroupCard(title = rStr("Timeline Format", "タイムラインフォーマット")) {
        SettingsLabeledRow(rStr("Timeline resolution", "タイムライン解像度")) {
            Box {
                SettingsDropdownTrigger(
                    text = "${draft.timelineResolutionWidth} x ${draft.timelineResolutionHeight}" +
                        if (draft.timelineResolutionWidth == 3840 || draft.timelineResolutionHeight == 3840) " Ultra HD" else " HD",
                    enabled = true,
                    onClick = { resMenuOpen = true },
                    modifier = Modifier.width(220.dp)
                )
                DropdownMenu(
                    expanded = resMenuOpen,
                    onDismissRequest = { resMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    resolutionPresets.forEach { (label, wh) ->
                        DropdownMenuItem(
                            text = { Text(label, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                resMenuOpen = false
                                val (w, h) = if (draft.isVerticalAspect) (wh.second to wh.first) else wh
                                onUpdate(draft.copy(timelineResolutionWidth = w, timelineResolutionHeight = h))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow(rStr("Processing dimensions", "処理サイズ")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ResolveTextField(
                    value = draft.timelineResolutionWidth.toString(),
                    onValueChange = { txt ->
                        txt.toIntOrNull()?.let { w -> onUpdate(draft.copy(timelineResolutionWidth = w)) }
                    },
                    monospace = true,
                    modifier = Modifier.width(72.dp)
                )
                Text("x", fontSize = 11.sp, color = ResolveColors.TextMuted)
                ResolveTextField(
                    value = draft.timelineResolutionHeight.toString(),
                    onValueChange = { txt ->
                        txt.toIntOrNull()?.let { h -> onUpdate(draft.copy(timelineResolutionHeight = h)) }
                    },
                    monospace = true,
                    modifier = Modifier.width(72.dp)
                )
                Text("(Max 3840 × 2160 UHD)", fontSize = 10.sp, color = ResolveColors.TextMuted)
            }
        }

        SettingsLabeledRow("") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable {
                    onUpdate(
                        draft.copy(
                            timelineResolutionWidth = draft.timelineResolutionHeight,
                            timelineResolutionHeight = draft.timelineResolutionWidth
                        )
                    )
                }
            ) {
                Checkbox(
                    checked = draft.isVerticalAspect,
                    onCheckedChange = {
                        onUpdate(
                            draft.copy(
                                timelineResolutionWidth = draft.timelineResolutionHeight,
                                timelineResolutionHeight = draft.timelineResolutionWidth
                            )
                        )
                    },
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(rStr("Use vertical resolution", "縦向き解像度を使用"), fontSize = 11.sp, color = ResolveColors.TextSecondary)
            }
        }

        SettingsLabeledRow(rStr("Pixel aspect ratio", "ピクセルアスペクト比")) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("Square", "Cinemascope").forEach { aspect ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { onUpdate(draft.copy(timelinePixelAspectRatio = aspect)) }
                    ) {
                        RadioButton(
                            selected = draft.timelinePixelAspectRatio == aspect,
                            onClick = { onUpdate(draft.copy(timelinePixelAspectRatio = aspect)) },
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(aspect, fontSize = 11.sp, color = ResolveColors.TextPrimary)
                    }
                }
            }
        }

        SettingsLabeledRow(rStr("Timeline frame rate", "タイムラインフレームレート")) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        SettingsDropdownTrigger(
                            text = formatFpsLabel(draft.timelineFrameRate),
                            enabled = !isFpsLocked,
                            onClick = { if (!isFpsLocked) fpsMenuOpen = true },
                            modifier = Modifier.width(120.dp)
                        )
                        DropdownMenu(
                            expanded = fpsMenuOpen && !isFpsLocked,
                            onDismissRequest = { fpsMenuOpen = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            fpsChoices.forEach { fps ->
                                DropdownMenuItem(
                                    text = { Text("${formatFpsLabel(fps)} fps", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                    onClick = {
                                        fpsMenuOpen = false
                                        onUpdate(draft.copy(timelineFrameRate = fps, playbackFrameRate = fps))
                                    }
                                )
                            }
                        }
                    }
                    Text(
                        text = "frames per second",
                        fontSize = 11.sp,
                        color = if (isFpsLocked) ResolveColors.TextDisabled else ResolveColors.TextSecondary
                    )
                    if (isFpsLocked) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Timeline FPS Locked",
                            tint = ResolveColors.CoralRed,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                if (isFpsLocked) {
                    Text(
                        text = "Locked: Project timeline frame rate cannot be modified after a timeline has been created. Use File > New Timeline with 'Use Project Settings' unchecked for mixed frame rates.",
                        fontSize = 10.sp,
                        color = ResolveColors.TextMuted
                    )
                }
            }
        }

        SettingsLabeledRow(rStr("Playback frame rate", "再生フレームレート")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ResolveTextField(
                    value = formatFpsLabel(draft.playbackFrameRate),
                    onValueChange = { txt ->
                        txt.toDoubleOrNull()?.let { v -> onUpdate(draft.copy(playbackFrameRate = v.coerceIn(16.0, 60.0))) }
                    },
                    monospace = true,
                    modifier = Modifier.width(90.dp)
                )
                Text("frames per second", fontSize = 11.sp, color = ResolveColors.TextSecondary)
            }
        }
    }

    SettingsGroupCard(title = rStr("Optimized Media and Render Cache", "最適化メディアとレンダーキャッシュ")) {
        var proxyResOpen by remember { mutableStateOf(false) }
        var proxyFmtOpen by remember { mutableStateOf(false) }
        var optResOpen by remember { mutableStateOf(false) }
        var optFmtOpen by remember { mutableStateOf(false) }
        var cacheFmtOpen by remember { mutableStateOf(false) }

        SettingsLabeledRow("Proxy media resolution") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.proxyMediaResolution,
                    enabled = true,
                    onClick = { proxyResOpen = true },
                    modifier = Modifier.width(220.dp)
                )
                DropdownMenu(
                    expanded = proxyResOpen,
                    onDismissRequest = { proxyResOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf("Choose automatically", "Original", "Half", "Quarter").forEach { res ->
                        DropdownMenuItem(
                            text = { Text(res, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                proxyResOpen = false
                                onUpdate(draft.copy(proxyMediaResolution = res))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("Proxy media format") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.proxyMediaFormat,
                    enabled = true,
                    onClick = { proxyFmtOpen = true },
                    modifier = Modifier.width(220.dp)
                )
                DropdownMenu(
                    expanded = proxyFmtOpen,
                    onDismissRequest = { proxyFmtOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf("H.264", "H.265", "ProRes 422 Proxy", "DNxHR LB").forEach { fmt ->
                        DropdownMenuItem(
                            text = { Text(fmt, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                proxyFmtOpen = false
                                onUpdate(draft.copy(proxyMediaFormat = fmt))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("Optimized media resolution") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.optimizedMediaResolution,
                    enabled = true,
                    onClick = { optResOpen = true },
                    modifier = Modifier.width(220.dp)
                )
                DropdownMenu(
                    expanded = optResOpen,
                    onDismissRequest = { optResOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf("Choose automatically", "Original", "Half", "Quarter", "One-Eighth").forEach { res ->
                        DropdownMenuItem(
                            text = { Text(res, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                optResOpen = false
                                onUpdate(draft.copy(optimizedMediaResolution = res))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("Optimized media format") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.optimizedMediaFormat,
                    enabled = true,
                    onClick = { optFmtOpen = true },
                    modifier = Modifier.width(220.dp)
                )
                DropdownMenu(
                    expanded = optFmtOpen,
                    onDismissRequest = { optFmtOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf("DNxHR HQX", "DNxHR SQ", "DNxHR LB", "Apple ProRes 422 HQ", "H.264").forEach { fmt ->
                        DropdownMenuItem(
                            text = { Text(fmt, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                optFmtOpen = false
                                onUpdate(draft.copy(optimizedMediaFormat = fmt))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("Render cache format") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.renderCacheFormat,
                    enabled = true,
                    onClick = { cacheFmtOpen = true },
                    modifier = Modifier.width(220.dp)
                )
                DropdownMenu(
                    expanded = cacheFmtOpen,
                    onDismissRequest = { cacheFmtOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf("DNxHR HQX", "DNxHR SQ", "DNxHR LB", "Apple ProRes 422 HQ", "Uncompressed 10-bit").forEach { fmt ->
                        DropdownMenuItem(
                            text = { Text(fmt, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                cacheFmtOpen = false
                                onUpdate(draft.copy(renderCacheFormat = fmt))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("Render cache mode") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("None", "Smart", "User").forEach { mode ->
                    ResolvePillButton(
                        text = mode,
                        isPrimaryAccent = draft.renderCacheMode == mode,
                        onClick = { onUpdate(draft.copy(renderCacheMode = mode)) },
                        height = 24.dp
                    )
                }
            }
        }

        SettingsLabeledRow("Proxy media mode") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Disable All Proxies", "Prefer Proxies", "Prefer Camera Originals").forEach { mode ->
                    ResolvePillButton(
                        text = mode,
                        isPrimaryAccent = draft.proxyMediaMode == mode,
                        onClick = { onUpdate(draft.copy(proxyMediaMode = mode)) },
                        height = 24.dp
                    )
                }
            }
        }
    }

    SettingsGroupCard(title = "Working Folders") {
        SettingsLabeledRow("Proxy generation location") {
            ResolveTextField(
                value = draft.proxyGenerationLocationPath,
                onValueChange = { onUpdate(draft.copy(proxyGenerationLocationPath = it)) },
                placeholder = "${draft.projectMediaLocation}/ProxyMedia",
                modifier = Modifier.fillMaxWidth()
            )
        }
        SettingsLabeledRow("Cache files location") {
            ResolveTextField(
                value = draft.cacheFilesLocationPath,
                onValueChange = { onUpdate(draft.copy(cacheFilesLocationPath = it)) },
                placeholder = "${draft.projectMediaLocation}/CacheClip",
                modifier = Modifier.fillMaxWidth()
            )
        }
        SettingsLabeledRow("Gallery stills location") {
            ResolveTextField(
                value = draft.galleryStillsLocationPath,
                onValueChange = { onUpdate(draft.copy(galleryStillsLocationPath = it)) },
                placeholder = "${draft.projectMediaLocation}/.gallery",
                modifier = Modifier.fillMaxWidth()
            )
        }
        SettingsLabeledRow("Project media location") {
            ResolveTextField(
                value = draft.projectMediaLocation,
                onValueChange = { onUpdate(draft.copy(projectMediaLocation = it)) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ColorManagementSection(
    draft: ProjectSettings,
    onUpdate: (ProjectSettings) -> Unit
) {
    var scienceOpen by remember { mutableStateOf(false) }
    val colorSpaces = listOf("Rec.709 (Scene)", "Rec.709 Gamma 2.4", "Studio Wide Gamut", "sRGB", "P3-D65", "Rec.2020 HLG", "Camera IDT: Gen 5 Film")
    var inCsOpen by remember { mutableStateOf(false) }
    var tlCsOpen by remember { mutableStateOf(false) }
    var outCsOpen by remember { mutableStateOf(false) }

    SettingsGroupCard(title = "Color Space & Transforms") {
        SettingsLabeledRow("Color science") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.colorScienceMode.displayName,
                    enabled = true,
                    onClick = { scienceOpen = true },
                    modifier = Modifier.width(260.dp)
                )
                DropdownMenu(
                    expanded = scienceOpen,
                    onDismissRequest = { scienceOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    ColorScienceMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                scienceOpen = false
                                onUpdate(draft.copy(colorScienceMode = mode))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("Input color space") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.inputColorSpace,
                    enabled = draft.colorScienceMode != ColorScienceMode.DAVINCI_YRGB,
                    onClick = { inCsOpen = true },
                    modifier = Modifier.width(260.dp)
                )
                DropdownMenu(
                    expanded = inCsOpen,
                    onDismissRequest = { inCsOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    colorSpaces.forEach { cs ->
                        DropdownMenuItem(
                            text = { Text(cs, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                inCsOpen = false
                                onUpdate(draft.copy(inputColorSpace = cs))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("Timeline color space") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.timelineColorSpace,
                    enabled = true,
                    onClick = { tlCsOpen = true },
                    modifier = Modifier.width(260.dp)
                )
                DropdownMenu(
                    expanded = tlCsOpen,
                    onDismissRequest = { tlCsOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    colorSpaces.forEach { cs ->
                        DropdownMenuItem(
                            text = { Text(cs, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                tlCsOpen = false
                                onUpdate(draft.copy(timelineColorSpace = cs))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("Output color space") {
            Box {
                SettingsDropdownTrigger(
                    text = draft.outputColorSpace,
                    enabled = true,
                    onClick = { outCsOpen = true },
                    modifier = Modifier.width(260.dp)
                )
                DropdownMenu(
                    expanded = outCsOpen,
                    onDismissRequest = { outCsOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    colorSpaces.forEach { cs ->
                        DropdownMenuItem(
                            text = { Text(cs, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                outCsOpen = false
                                onUpdate(draft.copy(outputColorSpace = cs))
                            }
                        )
                    }
                }
            }
        }

        SettingsLabeledRow("HDR mastering nits") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(100, 400, 1000).forEach { nits ->
                    ResolvePillButton(
                        text = "$nits nits",
                        isPrimaryAccent = draft.workingLuminanceNits == nits,
                        onClick = { onUpdate(draft.copy(workingLuminanceNits = nits)) },
                        height = 24.dp
                    )
                }
            }
        }
    }

    SettingsGroupCard(title = "Lookup Tables & Broadcast Safe") {
        SettingsLabeledRow("3D lookup table interpolation") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Trilinear", "Tetrahedral").forEach { interp ->
                    ResolvePillButton(
                        text = interp,
                        isPrimaryAccent = draft.lut3dInterpolation == interp,
                        onClick = { onUpdate(draft.copy(lut3dInterpolation = interp)) },
                        height = 24.dp
                    )
                }
            }
        }

        SettingsLabeledRow("Make broadcast safe") {
            val activeLevel = if (!draft.makeBroadcastSafe) "Off" else draft.broadcastSafeLevel
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Off", "-20 - 120", "0 - 100").forEach { lvl ->
                    ResolvePillButton(
                        text = if (lvl == "Off") "Off" else "$lvl IRE",
                        isPrimaryAccent = activeLevel == lvl,
                        onClick = {
                            if (lvl == "Off") {
                                onUpdate(draft.copy(makeBroadcastSafe = false))
                            } else {
                                onUpdate(draft.copy(makeBroadcastSafe = true, broadcastSafeLevel = lvl))
                            }
                        },
                        height = 24.dp
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageScalingSection(
    draft: ProjectSettings,
    onUpdate: (ProjectSettings) -> Unit
) {
    SettingsGroupCard(title = "Resize Filter & Frame Interpolation") {
        SettingsLabeledRow("Resize filter") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Sharper", "Smoother", "Bilinear", "Bicubic").forEach { rf ->
                    ResolvePillButton(
                        text = rf,
                        isPrimaryAccent = draft.resizeFilter == rf,
                        onClick = { onUpdate(draft.copy(resizeFilter = rf)) },
                        height = 24.dp
                    )
                }
            }
        }

        SettingsLabeledRow("Retime process") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Nearest", "Frame Blend", "Optical Flow").forEach { rp ->
                    ResolvePillButton(
                        text = rp,
                        isPrimaryAccent = draft.retimeProcess == rp,
                        onClick = { onUpdate(draft.copy(retimeProcess = rp)) },
                        height = 24.dp
                    )
                }
            }
        }

        SettingsLabeledRow("Motion estimation") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Standard Faster", "Standard Better", "Enhanced Better").forEach { me ->
                    ResolvePillButton(
                        text = me,
                        isPrimaryAccent = draft.motionEstimationMode == me,
                        onClick = { onUpdate(draft.copy(motionEstimationMode = me)) },
                        height = 24.dp
                    )
                }
            }
        }
    }

    SettingsGroupCard(title = "Input & Output Scaling") {
        Text("Mismatched resolution files (Input Scaling):", fontSize = 11.sp, color = ResolveColors.TextSecondary)
        InputScalingPreset.entries.forEach { preset ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onUpdate(draft.copy(inputMismatchBehavior = preset)) }
            ) {
                RadioButton(
                    selected = draft.inputMismatchBehavior == preset,
                    onClick = { onUpdate(draft.copy(inputMismatchBehavior = preset)) },
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(preset.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary)
            }
        }

        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        Text("Output Scaling Preset:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
        InputScalingPreset.entries.forEach { preset ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onUpdate(draft.copy(outputMismatchBehavior = preset)) }
            ) {
                RadioButton(
                    selected = draft.outputMismatchBehavior == preset,
                    onClick = { onUpdate(draft.copy(outputMismatchBehavior = preset)) },
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(preset.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary)
            }
        }
    }
}

@Composable
private fun FairlightSettingsSection(
    draft: ProjectSettings,
    onUpdate: (ProjectSettings) -> Unit
) {
    SettingsGroupCard(title = "Audio Metering & Target Loudness") {
        SettingsLabeledRow("Audio sample rate") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Sample Rate Fixed",
                        tint = ResolveColors.CoralRed,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "${draft.audioSampleRateHz} Hz — Fixed after creation",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextPrimary
                    )
                }
                Text(
                    text = "Project audio sample rate (48000 Hz) is locked once initialized.",
                    fontSize = 10.sp,
                    color = ResolveColors.TextMuted
                )
            }
        }
        SettingsLabeledRow("Loudness standard") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ResolvePillButton(
                    text = "BS.1770-4 (-14 LUFS)",
                    isPrimaryAccent = draft.loudnessScaleName == "BS.1770-4",
                    onClick = { onUpdate(draft.copy(loudnessScaleName = "BS.1770-4", targetLoudnessLufs = -14.0)) },
                    height = 24.dp
                )
                ResolvePillButton(
                    text = "EBU R128 (-23 LUFS)",
                    isPrimaryAccent = draft.loudnessScaleName == "EBU R128",
                    onClick = { onUpdate(draft.copy(loudnessScaleName = "EBU R128", targetLoudnessLufs = -23.0)) },
                    height = 24.dp
                )
            }
        }
    }
}

@Composable
private fun CameraRawSettingsSection(
    draft: ProjectSettings,
    onUpdate: (ProjectSettings) -> Unit
) {
    var defaultIso by remember { mutableIntStateOf(800) }
    var defaultTempK by remember { mutableFloatStateOf(5600f) }
    var defaultExposureEv by remember { mutableFloatStateOf(0f) }

    SettingsGroupCard(title = "RAW Profile & Sensor Pipeline") {
        SettingsLabeledRow("RAW profile") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Camera RAW", "ARRI", "RED", "Sony").forEach { prof ->
                    ResolvePillButton(
                        text = prof,
                        isPrimaryAccent = draft.rawProfile == prof ||
                            (prof == "Camera RAW" && draft.rawProfile.contains("Camera RAW", ignoreCase = true)),
                        onClick = { onUpdate(draft.copy(rawProfile = prof)) },
                        height = 24.dp
                    )
                }
            }
        }

        SettingsLabeledRow("Decode quality") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Full Res.", "Half Res.", "Quarter Res.").forEach { dq ->
                    ResolvePillButton(
                        text = dq,
                        isPrimaryAccent = draft.rawDecodeQuality == dq,
                        onClick = { onUpdate(draft.copy(rawDecodeQuality = dq)) },
                        height = 24.dp
                    )
                }
            }
        }

        SettingsLabeledRow("Color science") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Gen 5", "Gen 4").forEach { gen ->
                    ResolvePillButton(
                        text = gen,
                        isPrimaryAccent = draft.rawColorScience == gen,
                        onClick = { onUpdate(draft.copy(rawColorScience = gen)) },
                        height = 24.dp
                    )
                }
            }
        }

        SettingsLabeledRow("Default ISO") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(100, 400, 800, 1600, 3200).forEach { iso ->
                    ResolvePillButton(
                        text = "$iso",
                        isPrimaryAccent = defaultIso == iso,
                        onClick = { defaultIso = iso },
                        height = 22.dp
                    )
                }
            }
        }

        ResolveParameterSlider(
            label = "Color Temp (K)",
            value = defaultTempK,
            valueRange = 2500f..10000f,
            onValueChange = { defaultTempK = it },
            defaultValue = 5600f,
            decimals = 0
        )

        ResolveParameterSlider(
            label = "Exposure (EV)",
            value = defaultExposureEv,
            valueRange = -5.0f..5.0f,
            onValueChange = { defaultExposureEv = it },
            defaultValue = 0f,
            decimals = 2
        )
    }
}

@Composable
private fun SubtitlesTranscriptionSettingsSection(
    draft: ProjectSettings,
    onUpdate: (ProjectSettings) -> Unit
) {
    SettingsGroupCard(title = "Subtitle Track Formatting") {
        ResolveParameterSlider(
            label = "Max Characters / Line",
            value = draft.subtitleMaxCharsPerLine.toFloat(),
            valueRange = 20f..68f,
            onValueChange = { onUpdate(draft.copy(subtitleMaxCharsPerLine = it.roundToInt())) },
            defaultValue = 42f,
            decimals = 0
        )
        ResolveParameterSlider(
            label = "Characters / Second (CPS)",
            value = draft.subtitleCharsPerSecond.toFloat(),
            valueRange = 8f..30f,
            onValueChange = { onUpdate(draft.copy(subtitleCharsPerSecond = it.roundToInt())) },
            defaultValue = 15f,
            decimals = 0
        )
    }
}

@Composable
private fun PathMappingSettingsSection(
    draft: ProjectSettings,
    onUpdate: (ProjectSettings) -> Unit
) {
    var remoteMountInput by remember { mutableStateOf("/Volumes/SharedSAN/Media") }
    var localPathInput by remember { mutableStateOf("/storage/emulated/0/Movies/BookCut Studio Media") }

    SettingsGroupCard(title = "Cross-Platform Path Mapping") {
        Text(
            text = "Translate macOS / Windows / Linux SAN paths to local Google Book OS directories:",
            fontSize = 11.sp,
            color = ResolveColors.TextSecondary
        )

        draft.pathMappings.entries.forEach { (remote, local) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(remote, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                Text("→", fontSize = 11.sp, color = ResolveColors.CoralRed)
                Text(local, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary, modifier = Modifier.weight(1f))
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove Mapping",
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable {
                            onUpdate(draft.copy(pathMappings = draft.pathMappings - remote))
                        }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ResolveTextField(
                value = remoteMountInput,
                onValueChange = { remoteMountInput = it },
                placeholder = "Remote Mount Path",
                modifier = Modifier.weight(1f)
            )
            ResolveTextField(
                value = localPathInput,
                onValueChange = { localPathInput = it },
                placeholder = "Local Android Path",
                modifier = Modifier.weight(1f)
            )
            ResolvePillButton(
                text = "Add",
                isPrimaryAccent = true,
                enabled = remoteMountInput.isNotBlank() && localPathInput.isNotBlank(),
                onClick = {
                    val updated = draft.pathMappings + (remoteMountInput.trim() to localPathInput.trim())
                    onUpdate(draft.copy(pathMappings = updated))
                }
            )
        }
    }
}

@Composable
private fun GeneralOptionsSettingsSection(
    draft: ProjectSettings,
    onUpdate: (ProjectSettings) -> Unit
) {
    SettingsGroupCard(title = "Data Burn-In & Frame Alignment") {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onUpdate(draft.copy(alignClipsToFrameBoundaries = !draft.alignClipsToFrameBoundaries)) }
        ) {
            Checkbox(
                checked = draft.alignClipsToFrameBoundaries,
                onCheckedChange = { onUpdate(draft.copy(alignClipsToFrameBoundaries = it)) },
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text("Automatically cue / align clips to frame boundaries", fontSize = 11.sp, color = ResolveColors.TextPrimary)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onUpdate(draft.copy(dataBurnInTimecode = !draft.dataBurnInTimecode)) }
        ) {
            Checkbox(
                checked = draft.dataBurnInTimecode,
                onCheckedChange = { onUpdate(draft.copy(dataBurnInTimecode = it)) },
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text("Burn-in Source/Record Timecode Overlay", fontSize = 11.sp, color = ResolveColors.TextPrimary)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onUpdate(draft.copy(dataBurnInClipName = !draft.dataBurnInClipName)) }
        ) {
            Checkbox(
                checked = draft.dataBurnInClipName,
                onCheckedChange = { onUpdate(draft.copy(dataBurnInClipName = it)) },
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text("Burn-in Clip Name Watermark", fontSize = 11.sp, color = ResolveColors.TextPrimary)
        }
    }
}

@Composable
private fun AuxiliaryProjectCategorySection(
    category: String,
    draft: ProjectSettings,
    onUpdate: (ProjectSettings) -> Unit
) {
    SettingsGroupCard(title = projectSettingsCategoryDisplay(category, LocalResolveUiLang.current.isJa)) {
        when (category) {
            "Cloud Library" -> {
                Text("Cloud Sync Mode: Proxies & Stills Only", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                Text("Presentations Review Link integration ready for Deliver & Quick Export.", fontSize = 10.sp, color = ResolveColors.TextMuted)
            }
            "Capture and Playback" -> {
                Text("Video Monitoring: Google Book OS Display Surface (10-bit sRGB / Display-P3)", fontSize = 11.sp, color = ResolveColors.TextPrimary)
            }
            "VFX", "Fusion" -> {
                Text("32-Bit Float Frame Format • Concatenated Transform Matrix • OpenPBR Material Support Enabled", fontSize = 11.sp, color = ResolveColors.TextPrimary)
            }
            else -> {
                SettingsLabeledRow("Working Media Location") {
                    ResolveTextField(
                        value = draft.projectMediaLocation,
                        onValueChange = { onUpdate(draft.copy(projectMediaLocation = it)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * Two-column aligned settings row pairing a descriptive label on the left with a Compose control on the right.
 *
 * 【日本語】左側にラベル、右側に操作コントロールを整列配置する2カラム形式の共通設定行。
 */
@Composable
internal fun SettingsLabeledRow(
    label: String,
    content: @Composable () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = ResolveColors.TextSecondary,
            modifier = Modifier.width(175.dp)
        )
        Box(modifier = Modifier.weight(1f)) {
            content()
        }
    }
}

/**
 * Compact studio-styled dropdown trigger button used across Project Settings, Quick Export, and Clip modals.
 *
 * 【日本語】プロジェクト設定、クイック書き出し、クリップ設定モーダルで共通利用されるドロップダウントリガーボタン。
 */
@Composable
internal fun SettingsDropdownTrigger(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .height(26.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(ResolveColors.InputFieldBg)
            .border(1.dp, if (enabled) ResolveColors.SubtleBorder else ResolveColors.TextDisabled, RoundedCornerShape(3.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            color = if (enabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.Default.ExpandMore,
            contentDescription = null,
            tint = if (enabled) ResolveColors.TextMuted else ResolveColors.TextDisabled,
            modifier = Modifier.size(15.dp)
        )
    }
}

internal fun formatFpsLabel(fps: Double): String {
    val safeFps = if (fps.isFinite() && fps > 0.0) fps else 24.0
    return if (safeFps % 1.0 == 0.0) {
        safeFps.roundToInt().toString()
    } else {
        "%.3f".format(Locale.US, safeFps).trimEnd('0').trimEnd('.')
    }
}

internal fun formatExportDestinationLabel(targetDirectory: String, defaultMediaStoreLabel: String): String {
    val trimmed = targetDirectory.trim()
    if (trimmed.isEmpty()) return defaultMediaStoreLabel
    return if (trimmed.startsWith("content://")) {
        runCatching {
            val decoded = Uri.decode(trimmed)
            val tail = decoded.substringAfterLast(':', decoded.substringAfterLast('/'))
            if (tail.isNotBlank()) "$tail (SAF)" else decoded
        }.getOrDefault(trimmed)
    } else {
        trimmed
    }
}
