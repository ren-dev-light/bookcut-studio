/**
 * Interactive Motion Graphics Template Workshop & Visual Designer modal for BookCut Studio.
 *
 * Lets creators design broadcast lower thirds, Japanese telop styles, callouts, and kinetic titles with
 * live canvas preview, drag-positioned layers, intro/hold/outro motion presets, easing curves, typography
 * & plate styling, published inspector controls, and direct save/export to `.drfx` or `.ograf` packages.
 *
 * 【日本語】
 * BookCut Studio のモーショングラフィックス・テンプレートワークショップ＆ビジュアルデザイナーモーダル。
 * ライブキャンバスプレビュー上でレイヤー配置、イントロ／ホールド／アウトロのモーションとイージング曲線、
 * 日本語テロップやローワーサードのタイポグラフィ・座布団プレート装飾、公開インスペクタ項目を編集し、
 * テンプレートライブラリへの保存や `.drfx` / `.ograf` パッケージとしての書き出しを行えます。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import io.github.bookcut.studio.core.ui.ResolvePanelHeader
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.DrfxPackageEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import java.io.File
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// ============================================================================
// 2. MOTION GRAPHICS WORKSHOP & DESIGNER MODAL / モーショングラフィックス・テンプレートワークショップ
// ============================================================================

private data class WorkshopStarterPresetDef(
    val id: String,
    val labelEn: String,
    val labelJa: String,
    val templateIdInStarter: String
)

private val WORKSHOP_STARTER_PRESETS = listOf(
    WorkshopStarterPresetDef("preset_title", "Kinetic Title", "キネティックタイトル", "mw-kinetic-pop-title"),
    WorkshopStarterPresetDef("preset_lt", "Broadcast Lower Third", "放送ローワーサード", "mw-creator-lower-third"),
    WorkshopStarterPresetDef("preset_callout", "Callout Pointer", "コールアウトポインター", "mw-callout-pointer"),
    WorkshopStarterPresetDef("preset_graph", "Score / Data Bar Graph", "スコア・データグラフ", "mw-metric-bar-graph"),
    WorkshopStarterPresetDef("preset_effect", "Clip Zoom/Glow Effect", "ズーム＆グロー効果", "mw-clip-effect-punch")
)

/**
 * Visual Motion Graphics Workshop & Template Designer modal.
 * Combines starter presets, live composited frame preview with interactive drag handles, intro/hold/outro
 * animation choreography, easing curves, typography/plate styling, published controls, and `.drfx`/`.ograf` export.
 *
 * 【日本語】
 * スタータープリセット、ドラッグ配置対応のライブプレビューキャンバス、イントロ／ホールド／アウトロのアニメーションとイージング、
 * 文字装飾・背景プレート編集、インスペクタ公開パラメータ定義、`.drfx`/`.ograf` 書き出しを備えたテンプレートデザイナーモーダル。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MotionGraphicsWorkshopModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showMotionGraphicsWorkshopModal = false) } }
) {
    val context = LocalContext.current
    val initialManifest = remember(state.editingWorkshopTemplateId) {
        OgrafAndLottieEngine.findTemplateManifest(
            templateId = state.editingWorkshopTemplateId,
            installedPackages = state.installedTemplatePackages
        ) ?: OgrafAndLottieEngine.builtInStarterPackages()
            .flatMap { it.templates }
            .first { it.id == "mw-kinetic-pop-title" }
    }

    var workingManifest by remember(initialManifest.id) {
        mutableStateOf(
            if (initialManifest.id.startsWith("mw-") && state.editingWorkshopTemplateId == null) {
                initialManifest.copy(
                    id = "workshop-custom-${System.currentTimeMillis() % 10000L}",
                    name = "Custom Kinetic Title"
                )
            } else {
                initialManifest
            }
        )
    }
    var targetPackageName by remember { mutableStateOf("Template Workshop Custom") }
    var selectedLayerId by remember(workingManifest.id) {
        mutableStateOf(workingManifest.workshopLayers.firstOrNull()?.id ?: "")
    }
    var rightInspectorTab by remember { mutableStateOf("Motion") } // "Motion" | "QuickEdit"
    var previewAspectMode by remember { mutableStateOf("16:9") } // "16:9" | "9:16" | "1:1"
    var showVideoBackdrop by remember { mutableStateOf(true) }
    var isPlayingPreview by remember { mutableStateOf(false) }

    val previewFps = 24.0
    val totalFrames = remember(workingManifest.durationSeconds, workingManifest.actionDurations) {
        ceil(workingManifest.defaultClipDurationSeconds() * previewFps).toLong().coerceIn(24L, 600L)
    }
    var previewFrame by remember(workingManifest.id) {
        mutableLongStateOf((totalFrames / 3L).coerceIn(0L, totalFrames - 1L))
    }
    var quickEditValues by remember(workingManifest.id) {
        mutableStateOf(workingManifest.defaultValuesMap())
    }
    var customActionsTriggered by remember { mutableStateOf<List<OgrafScheduledAction>>(emptyList()) }

    LaunchedEffect(isPlayingPreview, totalFrames) {
        if (!isPlayingPreview) return@LaunchedEffect
        while (isActive && isPlayingPreview) {
            delay(42L)
            previewFrame = (previewFrame + 1L) % totalFrames.coerceAtLeast(1L)
        }
    }

    val (stageW, stageH) = when (previewAspectMode) {
        "9:16" -> 540 to 960
        "1:1" -> 720 to 720
        else -> 960 to 540
    }

    val activeSchedule = remember(workingManifest.actionDurations, totalFrames, customActionsTriggered) {
        workingManifest.buildInitialSchedule(totalFrames, previewFps) + customActionsTriggered
    }

    var renderedStageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(workingManifest, quickEditValues, activeSchedule, previewFrame, totalFrames, stageW, stageH, showVideoBackdrop) {
        val bmp = withContext(Dispatchers.Default) {
            val bg = buildPreviewPlateBackdrop(stageW, stageH, showVideoBackdrop)
            val px = OgrafAndLottieEngine.renderOgrafFrame(
                manifest = workingManifest,
                values = quickEditValues,
                scheduledActions = activeSchedule,
                localFrame = previewFrame.coerceIn(0L, totalFrames - 1L),
                clipDurationFrames = totalFrames,
                fps = previewFps,
                width = stageW,
                height = stageH,
                backgroundArgb = bg
            )
            createSafeImageBitmap(px, stageW, stageH)
        }
        renderedStageBitmap = bmp
    }

    val selectedLayer = workingManifest.workshopLayers.firstOrNull { it.id == selectedLayerId }
        ?: workingManifest.workshopLayers.firstOrNull()

    fun updateSelectedLayer(transform: (WorkshopLayerElement) -> WorkshopLayerElement) {
        val target = selectedLayer ?: return
        val updatedLayer = transform(target)
        val nextLayers = workingManifest.workshopLayers.map { if (it.id == target.id) updatedLayer else it }
        workingManifest = workingManifest.copy(
            builtInRendererStyle = if (workingManifest.builtInRendererStyle == "ClipEffectPunch") "ClipEffectPunch" else "WorkshopLayers",
            workshopLayers = nextLayers
        )
    }

    fun loadStarterPreset(preset: WorkshopStarterPresetDef) {
        val tpl = OgrafAndLottieEngine.builtInStarterPackages()
            .flatMap { it.templates }
            .firstOrNull { it.id == preset.templateIdInStarter } ?: return
        val cloned = tpl.copy(
            id = "${tpl.id}-custom-${System.currentTimeMillis() % 1000L}",
            name = "${tpl.name} Custom"
        )
        workingManifest = cloned
        selectedLayerId = cloned.workshopLayers.firstOrNull()?.id ?: ""
        quickEditValues = cloned.defaultValuesMap()
        customActionsTriggered = emptyList()
        previewFrame = (ceil(cloned.defaultClipDurationSeconds() * previewFps).toLong() / 3L).coerceAtLeast(0L)
    }

    fun addWorkshopLayer(layerType: String) {
        val idx = workingManifest.workshopLayers.size + 1
        val newId = "layer_${layerType.lowercase(Locale.US)}_${System.currentTimeMillis() % 10000L}"
        val newLayer = when (layerType) {
            "PillBox" -> WorkshopLayerElement(
                id = newId,
                layerType = "PillBox",
                name = "Pill Box $idx",
                textValue = "BADGE $idx",
                xNorm = 0.50f,
                yNorm = 0.35f,
                widthNorm = 0.28f,
                heightNorm = 0.07f,
                fontSizeSp = 26f,
                fillColorHex = "#FFFFFF",
                bgColorHex = "#EE5340",
                bgOpacity = 0.92f,
                cornerRadius = 16f,
                introMotion = "PopScale",
                outroMotion = "PopOut"
            )
            "AccentBar" -> WorkshopLayerElement(
                id = newId,
                layerType = "AccentBar",
                name = "Accent Bar $idx",
                textValue = "",
                xNorm = 0.50f,
                yNorm = 0.60f,
                widthNorm = 0.42f,
                heightNorm = 0.012f,
                fillColorHex = "#3AD29F",
                secondaryColorHex = "#3DA5F5",
                useGradient = true,
                cornerRadius = 6f,
                introMotion = "WipeReveal",
                outroMotion = "WipeHide"
            )
            "CalloutPointer" -> WorkshopLayerElement(
                id = newId,
                layerType = "CalloutPointer",
                name = "Callout $idx",
                textValue = "FEATURE CALLOUT",
                xNorm = 0.44f,
                yNorm = 0.54f,
                widthNorm = 0.34f,
                heightNorm = 0.16f,
                fontSizeSp = 26f,
                fillColorHex = "#00E4F9",
                bgColorHex = "#101622",
                bgOpacity = 0.88f,
                introMotion = "WipeReveal",
                outroMotion = "WipeHide"
            )
            "ProgressGraph" -> WorkshopLayerElement(
                id = newId,
                layerType = "ProgressGraph",
                name = "Metric $idx",
                textValue = "Metric $idx",
                xNorm = 0.50f,
                yNorm = 0.72f,
                widthNorm = 0.54f,
                heightNorm = 0.07f,
                fontSizeSp = 22f,
                fillColorHex = "#3DA5F5",
                secondaryColorHex = "#3AD29F",
                useGradient = true,
                numericValue = 82f,
                numericMax = 100f,
                introMotion = "WipeReveal",
                outroMotion = "WipeHide"
            )
            else -> WorkshopLayerElement(
                id = newId,
                layerType = "Text",
                name = "Text Layer $idx",
                textValue = "NEW MOTION TEXT",
                xNorm = 0.50f,
                yNorm = 0.50f,
                widthNorm = 0.62f,
                heightNorm = 0.11f,
                fontSizeSp = 48f,
                bold = true,
                fillColorHex = "#FFFFFF",
                bgOpacity = 0f,
                shadowOpacity = 0.65f,
                introMotion = "SlideUp",
                outroMotion = "SlideDown"
            )
        }
        workingManifest = workingManifest.copy(
            builtInRendererStyle = "WorkshopLayers",
            workshopLayers = workingManifest.workshopLayers + newLayer
        )
        selectedLayerId = newId
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(8.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
        ) {
            // 1. Top Workshop Header + Starter Presets Bar
            ResolvePanelHeader(
                title = rStr("Motion Graphics Workshop", "モーショングラフィックス・ワークショップ"),
                subtitle = rStr("EBU OGraf v1.0 & DRFX Visual Authoring Studio", "EBU OGraf v1.0 ＆ DRFX ビジュアルオーサリング")
            ) {
                ResolvePillButton(
                    text = rStr("Package Manager...", "パッケージ管理..."),
                    onClick = {
                        controller.updateUi {
                            it.copy(showMotionGraphicsWorkshopModal = false, showPackageManagerModal = true)
                        }
                    },
                    height = 22.dp
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier.size(16.dp).clickable(onClick = onDismiss)
                )
            }

            // Starter Presets + Template Name & Category Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.SubToolbarBg)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = rStr("Presets:", "プリセット:"),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextMuted
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    WORKSHOP_STARTER_PRESETS.forEach { preset ->
                        Box(
                            modifier = Modifier
                                .height(23.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(ResolveColors.ElevatedCardBg)
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                .clickable { loadStarterPreset(preset) }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = rStr(preset.labelEn, preset.labelJa),
                                fontSize = 10.sp,
                                color = ResolveColors.TextPrimary
                            )
                        }
                    }
                }
                ResolveTextField(
                    value = workingManifest.name,
                    onValueChange = { workingManifest = workingManifest.copy(name = it) },
                    placeholder = rStr("Template Name", "テンプレート名"),
                    modifier = Modifier.width(180.dp)
                )
                WorkshopCompactDropdown(
                    selected = workingManifest.category,
                    options = listOf("Titles", "Lower Thirds", "Callouts", "Graphs", "Effects", "Generators"),
                    onSelect = { workingManifest = workingManifest.copy(category = it) },
                    widthDp = 118
                )
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // 2. Main 3-Column Studio Body: Left Layers & Styles | Center Live Stage & Scrubber | Right Motion, Easing & Quick Edit
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // LEFT COLUMN: Layers & Styles Stack
                Column(
                    modifier = Modifier
                        .width(292.dp)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelHeaderBg)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = rStr("Layers & Styles", "レイヤー＆スタイル"),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )

                    // Quick + Add Layer Buttons
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            "Text" to rStr("+ Add Text", "+ テキスト"),
                            "PillBox" to rStr("+ Pill Box", "+ ピルボックス"),
                            "AccentBar" to rStr("+ Accent Bar", "+ アクセントバー"),
                            "CalloutPointer" to rStr("+ Callout", "+ コールアウト"),
                            "ProgressGraph" to rStr("+ Progress Graph", "+ グラフ")
                        ).forEach { (typeKey, btnLabel) ->
                            Box(
                                modifier = Modifier
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(ResolveColors.CoralRedDim)
                                    .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                                    .clickable { addWorkshopLayer(typeKey) }
                                    .padding(horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(btnLabel, fontSize = 9.5.sp, color = ResolveColors.TextPrimary)
                            }
                        }
                    }

                    // Layer Stack List
                    LazyColumn(
                        modifier = Modifier
                            .heightIn(min = 90.dp, max = 148.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.SubToolbarBg)
                            .padding(4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        itemsIndexed(workingManifest.workshopLayers, key = { _, l -> l.id }) { idx, layer ->
                            val isSel = layer.id == selectedLayer?.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(26.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isSel) ResolveColors.CoralRed.copy(alpha = 0.25f) else ResolveColors.ElevatedCardBg)
                                    .border(
                                        0.5.dp,
                                        if (isSel) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                        RoundedCornerShape(3.dp)
                                    )
                                    .clickable { selectedLayerId = layer.id }
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${idx + 1}. ${layer.name} [${layer.layerType}]",
                                    fontSize = 10.sp,
                                    color = ResolveColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (workingManifest.workshopLayers.size > 1) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Delete Layer",
                                        tint = ResolveColors.TextMuted,
                                        modifier = Modifier.size(13.dp).clickable {
                                            val rem = workingManifest.workshopLayers.filterNot { it.id == layer.id }
                                            workingManifest = workingManifest.copy(workshopLayers = rem)
                                            if (selectedLayerId == layer.id) {
                                                selectedLayerId = rem.firstOrNull()?.id ?: ""
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                    // Style Controls for Selected Layer
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (selectedLayer == null) {
                            Text(
                                text = rStr(
                                    "Built-in procedural renderer active. Click '+ Add Text' or pick a layer preset to customize layers.",
                                    "ビルトインレンダラー有効。「+ テキスト」等でカスタムレイヤーを追加できます。"
                                ),
                                fontSize = 10.sp,
                                color = ResolveColors.TextSecondary
                            )
                        } else {
                            Text(
                                text = rStr("Style — ${selectedLayer.name}", "スタイル — ${selectedLayer.name}"),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.FusionPipeYellowBg
                            )
                            ResolveTextField(
                                value = selectedLayer.name,
                                onValueChange = { v -> updateSelectedLayer { it.copy(name = v) } },
                                placeholder = rStr("Layer Name", "レイヤー名"),
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (selectedLayer.layerType != "AccentBar") {
                                ResolveTextField(
                                    value = selectedLayer.textValue,
                                    onValueChange = { v ->
                                        updateSelectedLayer { it.copy(textValue = v) }
                                        if (selectedLayer.boundPropertyKey.isNotBlank()) {
                                            quickEditValues = quickEditValues + (selectedLayer.boundPropertyKey to v)
                                        }
                                    },
                                    placeholder = rStr("Display Text", "表示テキスト"),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (selectedLayer.layerType == "ProgressGraph" || selectedLayer.layerType == "ScoreBar") {
                                ResolveParameterSlider(
                                    label = rStr("Bar Value", "グラフ値"),
                                    value = selectedLayer.numericValue,
                                    valueRange = 0f..selectedLayer.numericMax.coerceAtLeast(10f),
                                    onValueChange = { v ->
                                        updateSelectedLayer { it.copy(numericValue = v) }
                                        if (selectedLayer.boundPropertyKey.isNotBlank()) {
                                            quickEditValues = quickEditValues + (selectedLayer.boundPropertyKey to v.roundToInt().toString())
                                        }
                                    },
                                    defaultValue = 75f,
                                    decimals = 0
                                )
                            }

                            ResolveParameterSlider(
                                label = "Pos X",
                                value = selectedLayer.xNorm,
                                valueRange = 0.05f..0.95f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(xNorm = v) } },
                                defaultValue = 0.50f
                            )
                            ResolveParameterSlider(
                                label = "Pos Y",
                                value = selectedLayer.yNorm,
                                valueRange = 0.05f..0.95f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(yNorm = v) } },
                                defaultValue = 0.50f
                            )
                            ResolveParameterSlider(
                                label = "Width",
                                value = selectedLayer.widthNorm,
                                valueRange = 0.01f..0.95f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(widthNorm = v) } },
                                defaultValue = 0.50f
                            )
                            ResolveParameterSlider(
                                label = "Height",
                                value = selectedLayer.heightNorm,
                                valueRange = 0.006f..0.60f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(heightNorm = v) } },
                                defaultValue = 0.10f
                            )
                            ResolveParameterSlider(
                                label = rStr("Font Sp", "文字サイズ"),
                                value = selectedLayer.fontSizeSp,
                                valueRange = 12f..120f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(fontSizeSp = v) } },
                                defaultValue = 42f,
                                decimals = 0
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                WorkshopCompactDropdown(
                                    selected = selectedLayer.fontFamily,
                                    options = listOf("Sans-Serif", "Serif", "Monospace"),
                                    onSelect = { f -> updateSelectedLayer { it.copy(fontFamily = f) } },
                                    widthDp = 128
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { updateSelectedLayer { it.copy(bold = !it.bold) } }
                                ) {
                                    Checkbox(
                                        checked = selectedLayer.bold,
                                        onCheckedChange = { b -> updateSelectedLayer { it.copy(bold = b) } },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Bold", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                }
                            }

                            // Primary Fill Color + Swatches
                            Text(rStr("Fill Color", "塗りカラー"), fontSize = 9.5.sp, color = ResolveColors.TextMuted)
                            WorkshopColorSwatchStrip(
                                currentHex = selectedLayer.fillColorHex,
                                onPickHex = { hex ->
                                    updateSelectedLayer { it.copy(fillColorHex = hex) }
                                    if (selectedLayer.boundPropertyKey.isNotBlank() && quickEditValues[selectedLayer.boundPropertyKey]?.startsWith("#") == true) {
                                        quickEditValues = quickEditValues + (selectedLayer.boundPropertyKey to hex)
                                    }
                                }
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable { updateSelectedLayer { it.copy(useGradient = !it.useGradient) } }
                            ) {
                                Checkbox(
                                    checked = selectedLayer.useGradient,
                                    onCheckedChange = { g -> updateSelectedLayer { it.copy(useGradient = g) } },
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(rStr("Linear Gradient Fill", "グラデーション塗り"), fontSize = 10.sp, color = ResolveColors.TextSecondary)
                            }
                            if (selectedLayer.useGradient) {
                                WorkshopColorSwatchStrip(
                                    currentHex = selectedLayer.secondaryColorHex,
                                    onPickHex = { hex -> updateSelectedLayer { it.copy(secondaryColorHex = hex) } }
                                )
                            }

                            ResolveParameterSlider(
                                label = rStr("Stroke W", "縁取り幅"),
                                value = selectedLayer.strokeWidth,
                                valueRange = 0f..12f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(strokeWidth = v) } },
                                defaultValue = 0f,
                                decimals = 1
                            )
                            ResolveParameterSlider(
                                label = rStr("BG Opacity", "背景不透明度"),
                                value = selectedLayer.bgOpacity,
                                valueRange = 0f..1f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(bgOpacity = v) } },
                                defaultValue = 0.85f
                            )
                            ResolveParameterSlider(
                                label = rStr("Corner Rad", "角丸半径"),
                                value = selectedLayer.cornerRadius,
                                valueRange = 0f..40f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(cornerRadius = v) } },
                                defaultValue = 10f,
                                decimals = 0
                            )
                            ResolveParameterSlider(
                                label = rStr("Shadow", "ドロップシャドウ"),
                                value = selectedLayer.shadowOpacity,
                                valueRange = 0f..1f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(shadowOpacity = v) } },
                                defaultValue = 0.55f
                            )
                            ResolveParameterSlider(
                                label = rStr("Glow", "グロー強度"),
                                value = selectedLayer.glowStrength,
                                valueRange = 0f..1f,
                                onValueChange = { v -> updateSelectedLayer { it.copy(glowStrength = v) } },
                                defaultValue = 0f
                            )
                        }
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // CENTER COLUMN: Live Stage Preview + Aspect Switcher + Intro/Hold/Outro Timeline Scrubber
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(ResolveColors.ViewerSurround)
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Stage Aspect & Backdrop Toolbar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("16:9", "9:16", "1:1").forEach { ratio ->
                                val active = previewAspectMode == ratio
                                Box(
                                    modifier = Modifier
                                        .height(22.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (active) ResolveColors.CoralRed else ResolveColors.ElevatedCardBg)
                                        .clickable { previewAspectMode = ratio }
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = ratio,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.TextPrimary
                                    )
                                }
                            }
                        }

                        Text(
                            text = "${workingManifest.name}  (${stageW * 2}x${stageH * 2})",
                            fontSize = 10.5.sp,
                            color = ResolveColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Box(
                            modifier = Modifier
                                .height(22.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(ResolveColors.ElevatedCardBg)
                                .clickable { showVideoBackdrop = !showVideoBackdrop }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (showVideoBackdrop) rStr("Backdrop: Video", "背景: 映像") else rStr("Backdrop: Alpha Grid", "背景: 透過グリッド"),
                                fontSize = 9.5.sp,
                                color = ResolveColors.TextSecondary
                            )
                        }
                    }

                    // Live Interactive Stage Viewport (supports drag-to-position selected layer!)
                    val latestSelLayer by rememberUpdatedState(selectedLayer)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        val aspectFloat = when (previewAspectMode) {
                            "9:16" -> 9f / 16f
                            "1:1" -> 1f
                            else -> 16f / 9f
                        }
                        Box(
                            modifier = Modifier
                                .aspectRatio(aspectFloat, matchHeightConstraintsFirst = previewAspectMode != "16:9")
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF101216))
                                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                                .pointerInput(previewAspectMode) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val cur = latestSelLayer ?: return@detectDragGestures
                                        val nx = (cur.xNorm + dragAmount.x / size.width.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
                                        val ny = (cur.yNorm + dragAmount.y / size.height.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
                                        updateSelectedLayer { it.copy(xNorm = nx, yNorm = ny) }
                                    }
                                }
                        ) {
                            val bmp = renderedStageBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "Live OGraf Stage Preview",
                                    contentScale = ContentScale.FillBounds,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }

                    // Transport + Intro (Play) -> Hold -> Outro (Stop) Timeline Scrubber
                    val playMs = workingManifest.actionDurations.firstOrNull { it.type == "playAction" }?.durationMs ?: 800L
                    val stopMs = workingManifest.actionDurations.firstOrNull { it.type == "stopAction" }?.durationMs ?: 500L
                    val playFrames = ceil((playMs / 1000.0) * previewFps).toLong().coerceIn(1L, totalFrames)
                    val stopFrames = ceil((stopMs / 1000.0) * previewFps).toLong().coerceIn(1L, totalFrames)
                    val stopStartFrame = (totalFrames - stopFrames).coerceAtLeast(playFrames)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(ResolveColors.PanelHeaderBg)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ResolvePillButton(
                                    text = if (isPlayingPreview) rStr("❚❚ Pause", "❚❚ 一時停止") else rStr("▶ Play Preview", "▶ プレビュー再生"),
                                    isPrimaryAccent = isPlayingPreview,
                                    onClick = { isPlayingPreview = !isPlayingPreview },
                                    height = 24.dp
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Frame %03d / %03d  (%.2fs)",
                                        previewFrame,
                                        totalFrames - 1L,
                                        previewFrame / previewFps
                                    ),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextPrimary
                                )
                            }
                            ResolvePillButton(
                                text = rStr("⚡ Trigger Custom Action", "⚡ カスタムアクション発火"),
                                onClick = {
                                    customActionsTriggered = customActionsTriggered + OgrafScheduledAction(
                                        id = "act_custom_${customActionsTriggered.size}",
                                        type = "customAction",
                                        name = "Custom Pulse",
                                        frameOffset = previewFrame,
                                        durationMs = 600L
                                    )
                                },
                                height = 22.dp
                            )
                        }

                        // Segmented Scrubber Canvas: Intro (Green) | Hold (Blue) | Outro (Coral)
                        val latestTotalFrames by rememberUpdatedState(totalFrames)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(26.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFF14151A))
                                .pointerInput(Unit) {
                                    detectTapGestures { pos ->
                                        isPlayingPreview = false
                                        val frac = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        previewFrame = (frac * (latestTotalFrames - 1L)).roundToInt().toLong()
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectDragGestures { change, _ ->
                                        change.consume()
                                        isPlayingPreview = false
                                        val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        previewFrame = (frac * (latestTotalFrames - 1L)).roundToInt().toLong()
                                    }
                                }
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val tf = totalFrames.coerceAtLeast(1L).toFloat()
                                val introEndPx = (playFrames / tf) * size.width
                                val outroStartPx = (stopStartFrame / tf) * size.width

                                drawRect(
                                    color = ResolveColors.FusionPortGreenFg.copy(alpha = 0.30f),
                                    topLeft = Offset.Zero,
                                    size = Size(introEndPx, size.height)
                                )
                                drawRect(
                                    color = ResolveColors.VideoTrackBar.copy(alpha = 0.25f),
                                    topLeft = Offset(introEndPx, 0f),
                                    size = Size((outroStartPx - introEndPx).coerceAtLeast(0f), size.height)
                                )
                                drawRect(
                                    color = ResolveColors.CoralRed.copy(alpha = 0.30f),
                                    topLeft = Offset(outroStartPx, 0f),
                                    size = Size((size.width - outroStartPx).coerceAtLeast(0f), size.height)
                                )

                                val playX = (previewFrame.toFloat() / (totalFrames - 1L).coerceAtLeast(1L)) * size.width
                                drawLine(
                                    color = Color.White,
                                    start = Offset(playX, 0f),
                                    end = Offset(playX, size.height),
                                    strokeWidth = 2.5f
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(rStr("Intro (${playMs}ms)", "イン (${playMs}ms)"), fontSize = 9.sp, color = ResolveColors.FusionPortGreenFg)
                                Text(rStr("Hold (Adaptive)", "ホールド (伸縮追従)"), fontSize = 9.sp, color = ResolveColors.TextSecondary)
                                Text(rStr("Outro (${stopMs}ms)", "アウト (${stopMs}ms)"), fontSize = 9.sp, color = ResolveColors.CoralRed)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.weight(1f)) {
                                ResolveParameterSlider(
                                    label = rStr("Intro (ms)", "イン時間"),
                                    value = playMs.toFloat(),
                                    valueRange = 150f..2500f,
                                    onValueChange = { ms ->
                                        val nextActs = workingManifest.actionDurations.map {
                                            if (it.type == "playAction") it.copy(durationMs = ms.roundToInt().toLong()) else it
                                        }
                                        workingManifest = workingManifest.copy(actionDurations = nextActs)
                                    },
                                    defaultValue = 800f,
                                    decimals = 0
                                )
                            }
                            Box(Modifier.weight(1f)) {
                                ResolveParameterSlider(
                                    label = rStr("Outro (ms)", "アウト時間"),
                                    value = stopMs.toFloat(),
                                    valueRange = 150f..2000f,
                                    onValueChange = { ms ->
                                        val nextActs = workingManifest.actionDurations.map {
                                            if (it.type == "stopAction") it.copy(durationMs = ms.roundToInt().toLong()) else it
                                        }
                                        workingManifest = workingManifest.copy(actionDurations = nextActs)
                                    },
                                    defaultValue = 500f,
                                    decimals = 0
                                )
                            }
                        }
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // RIGHT COLUMN: Motion & Easing Curve Canvas | Quick Edit GDD Schema Inspector
                Column(
                    modifier = Modifier
                        .width(306.dp)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelHeaderBg)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(30.dp)
                            .background(ResolveColors.SubToolbarBg)
                    ) {
                        listOf(
                            "Motion" to rStr("Motion & Easing", "モーション＆イージング"),
                            "QuickEdit" to rStr("Quick Edit (${workingManifest.properties.size})", "クイック編集 (${workingManifest.properties.size})")
                        ).forEach { (tabKey, tabLabel) ->
                            val active = rightInspectorTab == tabKey
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(if (active) ResolveColors.PanelHeaderBg else ResolveColors.SubToolbarBg)
                                    .clickable { rightInspectorTab = tabKey },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tabLabel,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (rightInspectorTab == "Motion") {
                            if (selectedLayer == null) {
                                Text(
                                    text = rStr(
                                        "Select or add a Workshop layer on the left to customize independent Intro / Hold / Outro animations and Easing Curves.",
                                        "左のレイヤーを選択または追加すると、イン / ホールド / アウトの個別アニメーションとイージングカーブを編集できます。"
                                    ),
                                    fontSize = 10.5.sp,
                                    color = ResolveColors.TextSecondary
                                )
                            } else {
                                Text(
                                    text = rStr("Layer Motion — ${selectedLayer.name}", "レイヤーモーション — ${selectedLayer.name}"),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ResolveColors.TextPrimary
                                )
                                WorkshopLabeledDropdown(
                                    label = rStr("Intro (Play)", "イン (Play)"),
                                    selected = selectedLayer.introMotion,
                                    options = WORKSHOP_INTRO_MOTIONS,
                                    onSelect = { m -> updateSelectedLayer { it.copy(introMotion = m) } }
                                )
                                WorkshopLabeledDropdown(
                                    label = rStr("Hold Pose", "ホールド動作"),
                                    selected = selectedLayer.holdMotion,
                                    options = WORKSHOP_HOLD_MOTIONS,
                                    onSelect = { m -> updateSelectedLayer { it.copy(holdMotion = m) } }
                                )
                                WorkshopLabeledDropdown(
                                    label = rStr("Outro (Stop)", "アウト (Stop)"),
                                    selected = selectedLayer.outroMotion,
                                    options = WORKSHOP_OUTRO_MOTIONS,
                                    onSelect = { m -> updateSelectedLayer { it.copy(outroMotion = m) } }
                                )
                                ResolveParameterSlider(
                                    label = rStr("Stagger (ms)", "遅延 (ms)"),
                                    value = selectedLayer.staggerDelayMs.toFloat(),
                                    valueRange = 0f..800f,
                                    onValueChange = { ms -> updateSelectedLayer { it.copy(staggerDelayMs = ms.roundToInt().toLong()) } },
                                    defaultValue = 0f,
                                    decimals = 0
                                )

                                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                                // Interactive Easing Curve Canvas (`Linear`, `Sine`, `Cubic`, `Expo`, `Back`, `Elastic`, `Bounce`)
                                var editingOutroEase by remember { mutableStateOf(false) }
                                val currentEase = if (editingOutroEase) selectedLayer.outroEase else selectedLayer.introEase

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = rStr("Easing Curve Graph", "イージングカーブ"),
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.FairlightEqCyan
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        listOf(false to "Intro", true to "Outro").forEach { (isOut, lbl) ->
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(if (editingOutroEase == isOut) ResolveColors.ElevatedCardBg else Color.Transparent)
                                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                                    .clickable { editingOutroEase = isOut }
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text(lbl, fontSize = 9.sp, color = if (editingOutroEase == isOut) ResolveColors.CoralRed else ResolveColors.TextMuted)
                                            }
                                        }
                                    }
                                }

                                // Easing Preset Chips
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    WORKSHOP_EASE_CHOICES.forEach { (presetEnum, label) ->
                                        val active = currentEase == presetEnum
                                        Box(
                                            modifier = Modifier
                                                .height(22.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(if (active) ResolveColors.FairlightEqCyan.copy(alpha = 0.24f) else ResolveColors.SubToolbarBg)
                                                .border(
                                                    0.5.dp,
                                                    if (active) ResolveColors.FairlightEqCyan else ResolveColors.SubtleBorder,
                                                    RoundedCornerShape(3.dp)
                                                )
                                                .clickable {
                                                    if (editingOutroEase) {
                                                        updateSelectedLayer { it.copy(outroEase = presetEnum) }
                                                    } else {
                                                        updateSelectedLayer { it.copy(introEase = presetEnum) }
                                                    }
                                                }
                                                .padding(horizontal = 7.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = label,
                                                fontSize = 9.5.sp,
                                                color = if (active) ResolveColors.TextPrimary else ResolveColors.TextSecondary
                                            )
                                        }
                                    }
                                }

                                // Live Easing Curve Canvas
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(116.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(Color(0xFF14161C))
                                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(5.dp))
                                        .padding(10.dp)
                                ) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val spec = AnimCurveModifierSpec(
                                            curveType = if (currentEase == AnimEasePreset.NONE) AnimCurveType.LINEAR else AnimCurveType.EASING,
                                            easeIn = AnimEasePreset.NONE,
                                            easeOut = currentEase
                                        )
                                        val steps = 64
                                        val ys = FloatArray(steps + 1) { i ->
                                            FusionFlowEngine.evaluateAnimCurveValue(spec, i.toFloat() / steps)
                                        }
                                        val lo = min(-0.15f, ys.minOrNull() ?: 0f)
                                        val hi = max(1.25f, ys.maxOrNull() ?: 1f)
                                        val span = (hi - lo).coerceAtLeast(0.1f)

                                        val yZero = (1f - (0f - lo) / span) * size.height
                                        val yOne = (1f - (1f - lo) / span) * size.height
                                        drawLine(Color(0xFF282B34), Offset(0f, yZero), Offset(size.width, yZero), 1f)
                                        drawLine(Color(0xFF282B34), Offset(0f, yOne), Offset(size.width, yOne), 1f)

                                        val curvePath = Path()
                                        for (i in 0..steps) {
                                            val px = (i.toFloat() / steps) * size.width
                                            val py = (1f - (ys[i] - lo) / span) * size.height
                                            if (i == 0) curvePath.moveTo(px, py) else curvePath.lineTo(px, py)
                                        }
                                        drawPath(curvePath, ResolveColors.FairlightEqCyan, style = Stroke(width = 2.4f, cap = StrokeCap.Round))
                                    }
                                }

                                // Expose Layer to GDD Quick Edit Schema
                                val isBound = selectedLayer.boundPropertyKey.isNotBlank() &&
                                    workingManifest.properties.any { it.key == selectedLayer.boundPropertyKey }
                                ResolvePillButton(
                                    text = if (isBound) {
                                        rStr("✓ Exposed in Quick Edit ('${selectedLayer.boundPropertyKey}')", "✓ クイック編集に公開中 ('${selectedLayer.boundPropertyKey}')")
                                    } else {
                                        rStr("+ Expose Layer to Quick Edit Schema", "+ クイック編集スキーマに公開")
                                    },
                                    onClick = {
                                        if (!isBound && workingManifest.properties.size < 20) {
                                            val newKey = "prop_${selectedLayer.id.takeLast(6)}"
                                            val isGraph = selectedLayer.layerType == "ProgressGraph" || selectedLayer.layerType == "ScoreBar"
                                            val newProp = OgrafPropertySpec(
                                                key = newKey,
                                                title = selectedLayer.name,
                                                type = if (isGraph) "number" else "string",
                                                gddType = if (isGraph) "percentage" else if (selectedLayer.layerType == "AccentBar") "color-rrggbb" else "single-line",
                                                defaultValue = when {
                                                    isGraph -> selectedLayer.numericValue.roundToInt().toString()
                                                    selectedLayer.layerType == "AccentBar" -> selectedLayer.fillColorHex
                                                    else -> selectedLayer.textValue
                                                },
                                                minimum = if (isGraph) 0f else null,
                                                maximum = if (isGraph) selectedLayer.numericMax else null
                                            )
                                            updateSelectedLayer { it.copy(boundPropertyKey = newKey) }
                                            workingManifest = workingManifest.copy(properties = workingManifest.properties + newProp)
                                            quickEditValues = quickEditValues + (newKey to newProp.defaultValue)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    height = 24.dp
                                )
                            }
                        } else {
                            // QUICK EDIT (AUTO-GENERATED GDD INSPECTOR SCHEMA PREVIEW)
                            Text(
                                text = rStr("Auto-Generated GDD Inspector", "自動生成 GDD インスペクタ"),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary
                            )
                            Text(
                                text = rStr(
                                    "These controls appear directly in BookCut Studio's Edit & Cut Inspector when this OGraf template is placed on the timeline.",
                                    "タイムライン配置時、エディット/カットページのインスペクタにそのまま表示されるGDDコントロールです。"
                                ),
                                fontSize = 9.5.sp,
                                color = ResolveColors.TextSecondary
                            )

                            workingManifest.properties.forEach { prop ->
                                val curVal = quickEditValues[prop.key] ?: prop.defaultValue
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(ResolveColors.SubToolbarBg)
                                        .padding(7.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(prop.title, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = ResolveColors.TextPrimary)
                                    when {
                                        prop.gddType == "select" && prop.enumValues.isNotEmpty() -> {
                                            WorkshopCompactDropdown(
                                                selected = curVal,
                                                options = prop.enumValues,
                                                onSelect = { chosen ->
                                                    quickEditValues = quickEditValues + (prop.key to chosen)
                                                },
                                                widthDp = 240
                                            )
                                        }
                                        prop.type == "boolean" || prop.gddType == "boolean" -> {
                                            val checked = curVal.equals("true", ignoreCase = true)
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.clickable {
                                                    quickEditValues = quickEditValues + (prop.key to (!checked).toString())
                                                }
                                            ) {
                                                Checkbox(
                                                    checked = checked,
                                                    onCheckedChange = { b ->
                                                        quickEditValues = quickEditValues + (prop.key to b.toString())
                                                    },
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(if (checked) "Enabled" else "Hidden", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                            }
                                        }
                                        prop.gddType.startsWith("color") -> {
                                            WorkshopColorSwatchStrip(
                                                currentHex = curVal,
                                                onPickHex = { hex ->
                                                    quickEditValues = quickEditValues + (prop.key to hex)
                                                }
                                            )
                                        }
                                        prop.type == "number" || prop.type == "integer" -> {
                                            val minV = prop.minimum ?: 0f
                                            val maxV = prop.maximum ?: 100f
                                            val num = curVal.toFloatOrNull() ?: minV
                                            ResolveParameterSlider(
                                                label = prop.key,
                                                value = num,
                                                valueRange = minV..max(minV + 0.1f, maxV),
                                                onValueChange = { nv ->
                                                    val formatted = if (prop.type == "integer") {
                                                        nv.roundToInt().toString()
                                                    } else {
                                                        String.format(Locale.US, "%.2f", nv)
                                                    }
                                                    quickEditValues = quickEditValues + (prop.key to formatted)
                                                },
                                                defaultValue = prop.defaultValue.toFloatOrNull() ?: minV,
                                                decimals = if (prop.type == "integer") 0 else 2
                                            )
                                        }
                                        else -> {
                                            ResolveTextField(
                                                value = curVal,
                                                onValueChange = { txt ->
                                                    quickEditValues = quickEditValues + (prop.key to txt)
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Bottom Action Footer: Package Name + Export .ograf / .drfx + Publish to Timeline Library + Publish & Insert on Timeline
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(rStr("Target Package:", "保存先パッケージ:"), fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    ResolveTextField(
                        value = targetPackageName,
                        onValueChange = { targetPackageName = it },
                        placeholder = "Template Workshop Custom",
                        modifier = Modifier.width(176.dp)
                    )
                }

                fun bakedManifestWithCurrentDefaults(): OgrafManifest {
                    val syncedProps = workingManifest.properties.map { p ->
                        val v = quickEditValues[p.key]
                        if (v != null) p.copy(defaultValue = v) else p
                    }
                    return workingManifest.copy(properties = syncedProps)
                }

                val effectivePkgName = targetPackageName.trim().ifBlank { "Template Workshop Custom" }
                val publishedPkgId = "workshop_pkg_${effectivePkgName.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_")}"

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ResolvePillButton(
                        text = rStr("Export .ograf", ".ograf書き出し"),
                        height = 26.dp,
                        onClick = {
                            val finalManifest = bakedManifestWithCurrentDefaults()
                            val outDir = File(context.cacheDir, "exported_templates").apply { mkdirs() }
                            val outFile = File(outDir, "${finalManifest.id}.ograf")
                            DrfxPackageEngine.exportAsOgrafArchive(finalManifest, outFile)
                            controller.publishWorkshopTemplate(finalManifest, effectivePkgName, insertOnTimeline = false)
                            controller.requestExportTemplateBundle(
                                packageId = publishedPkgId,
                                asDrfx = false
                            )
                        }
                    )
                    ResolvePillButton(
                        text = rStr("Export .drfx", ".drfx書き出し"),
                        height = 26.dp,
                        onClick = {
                            val finalManifest = bakedManifestWithCurrentDefaults()
                            val pkg = InstalledTemplatePackage(
                                packageId = publishedPkgId,
                                packageName = effectivePkgName,
                                sourceFormat = "DRFX",
                                templates = listOf(finalManifest)
                            )
                            val outDir = File(context.cacheDir, "exported_templates").apply { mkdirs() }
                            DrfxPackageEngine.exportAsDrfxBundle(pkg, File(outDir, "${finalManifest.id}.drfx"))
                            controller.publishWorkshopTemplate(finalManifest, effectivePkgName, insertOnTimeline = false)
                            controller.requestExportTemplateBundle(publishedPkgId, asDrfx = true)
                        }
                    )
                    ResolvePillButton(
                        text = rStr("Publish to Timeline Library", "ライブラリに公開"),
                        height = 26.dp,
                        onClick = {
                            val finalManifest = bakedManifestWithCurrentDefaults()
                            controller.publishWorkshopTemplate(
                                manifest = finalManifest,
                                packageName = effectivePkgName,
                                insertOnTimeline = false
                            )
                        }
                    )
                    ResolvePillButton(
                        text = rStr("Publish & Insert on Timeline", "公開してタイムラインに配置"),
                        isPrimaryAccent = true,
                        height = 26.dp,
                        onClick = {
                            val finalManifest = bakedManifestWithCurrentDefaults()
                            controller.publishWorkshopTemplate(
                                manifest = finalManifest,
                                packageName = effectivePkgName,
                                insertOnTimeline = true
                            )
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}
