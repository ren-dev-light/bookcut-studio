/**
 * VFX Node Macro Builder modal (`Create Macro...`) and shared compact workshop UI controls.
 *
 * Inspects nodes inside an active VFX composition so users can check/rename exposed parameters, assign
 * default ranges, preview macro metadata, and publish reusable `.setting` node macros into BookCut Studio,
 * alongside reusable color-swatch and compact dropdown widgets shared with the Template Workshop.
 *
 * 【日本語】
 * VFXノード構成から再利用可能なマクロを作成するノードマクロビルダーモーダル（`Create Macro...`）および共通コンパクトUI部品。
 * アクティブなVFXコンポジション内の各ノードから公開パラメータを選択・リネームし、`.setting` マクロとして保存・書き出す機能と、
 * テンプレートワークショップと共有されるカラースウォッチおよびコンパクトドロップダウン部品を提供します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.DrfxPackageEngine
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

// ============================================================================
// 3. NODE MACRO EDITOR MODAL / VFXノードマクロ作成モーダル (`Create Macro...`)
// ============================================================================

private data class CandidateMacroParam(
    val key: String,
    val defaultLabel: String,
    val currentVal: String,
    val minVal: Float,
    val maxVal: Float
)

private fun candidateParamsForNode(node: FusionNode): List<CandidateMacroParam> {
    val list = ArrayList<CandidateMacroParam>(6)
    when (node.type) {
        FusionNodeType.TEXT_PLUS -> {
            list.add(CandidateMacroParam("styledText", "${node.name} Text", node.styledText, 0f, 1f))
            list.add(CandidateMacroParam("textSize", "${node.name} Size", node.textSize.toString(), 0.015f, 0.4f))
            list.add(CandidateMacroParam("textWriteOnEnd", "${node.name} Write-On", node.textWriteOnEnd.toString(), 0f, 1f))
            list.add(CandidateMacroParam("textBackgroundOpacity", "${node.name} BG Box Opacity", node.textBackgroundOpacity.toString(), 0f, 1f))
            list.add(CandidateMacroParam("textOuterOutlineWidth", "${node.name} Double Outline", node.textOuterOutlineWidth.toString(), 0f, 24f))
        }
        FusionNodeType.BLUR, FusionNodeType.DIRECTIONAL_BLUR, FusionNodeType.DEFOCUS -> {
            list.add(CandidateMacroParam("blurSize", "${node.name} Blur Size", node.blurSize.toString(), 0f, 40f))
            list.add(CandidateMacroParam("blend", "${node.name} Blend", node.blend.toString(), 0f, 1f))
        }
        FusionNodeType.GLOW, FusionNodeType.SOFT_GLOW -> {
            list.add(CandidateMacroParam("glowStrength", "${node.name} Glow Strength", node.glowStrength.toString(), 0f, 2f))
            list.add(CandidateMacroParam("blend", "${node.name} Blend", node.blend.toString(), 0f, 1f))
        }
        FusionNodeType.COLOR_CORRECTOR, FusionNodeType.BRIGHTNESS_CONTRAST -> {
            list.add(CandidateMacroParam("ccBrightness", "${node.name} Brightness", node.ccBrightness.toString(), -0.5f, 0.5f))
            list.add(CandidateMacroParam("ccContrast", "${node.name} Contrast", node.ccContrast.toString(), 0f, 3f))
            list.add(CandidateMacroParam("ccSaturation", "${node.name} Saturation", node.ccSaturation.toString(), 0f, 3f))
        }
        else -> {
            list.add(CandidateMacroParam("size", "${node.name} Size", node.size.toString(), 0.05f, 4f))
            list.add(CandidateMacroParam("centerX", "${node.name} Center X", node.centerX.toString(), 0f, 1f))
            list.add(CandidateMacroParam("centerY", "${node.name} Center Y", node.centerY.toString(), 0f, 1f))
            list.add(CandidateMacroParam("angle", "${node.name} Angle", node.angle.toString(), -180f, 180f))
            list.add(CandidateMacroParam("blend", "${node.name} Blend", node.blend.toString(), 0f, 1f))
        }
    }
    return list
}

/**
 * VFX Node Macro Editor modal (`Create Macro...`) allowing users to select which node parameters are exposed,
 * customize control labels and default ranges, and save/export reusable `.setting` node macros.
 *
 * 【日本語】
 * VFXコンポジション内の各ノードからインスペクタへ公開するパラメータと表示名・範囲を選択し、
 * 再利用可能な `.setting` ノードマクロとして保存・書き出すマクロ作成モーダル。
 */
@Composable
fun CreateFusionMacroModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showCreateMacroModal = false) } }
) {
    val context = LocalContext.current
    val timeline = state.activeProject.activeTimeline
    val activeClip = remember(timeline, state.selectedTimelineClipIds) {
        FusionFlowEngine.resolveActiveFusionClip(timeline, state.selectedTimelineClipIds)
    }
    val composition = activeClip?.fusionComposition ?: FusionComposition.defaultPassthrough()
    val editableNodes = remember(composition.nodes) {
        composition.nodes.filter { it.type != FusionNodeType.MEDIA_IN && it.type != FusionNodeType.MEDIA_OUT }
            .ifEmpty { composition.nodes }
    }

    var macroName by remember { mutableStateOf("CustomMacro1") }
    var targetCategory by remember {
        mutableStateOf(
            if (editableNodes.any { it.type == FusionNodeType.TEXT_PLUS }) "Titles" else "Effects"
        )
    }
    var saveAsGroup by remember { mutableStateOf(true) }
    var showSettingPreview by remember { mutableStateOf(false) }

    // Map of "nodeId::paramKey" -> custom exposed label
    var checkedExposedMap by remember(composition.nodes) {
        val initial = LinkedHashMap<String, String>()
        editableNodes.firstOrNull()?.let { firstNode ->
            candidateParamsForNode(firstNode).take(2).forEach { cand ->
                initial["${firstNode.id}::${cand.key}"] = cand.defaultLabel
            }
        }
        mutableStateOf<Map<String, String>>(initial)
    }

    val exposedInputsList = remember(checkedExposedMap, editableNodes) {
        val out = ArrayList<MacroExposedInput>()
        editableNodes.forEach { node ->
            candidateParamsForNode(node).forEach { cand ->
                val mapKey = "${node.id}::${cand.key}"
                val customLbl = checkedExposedMap[mapKey]
                if (customLbl != null) {
                    out.add(
                        MacroExposedInput(
                            inputId = "${node.id}__${cand.key}",
                            label = customLbl.ifBlank { cand.defaultLabel },
                            sourceNodeId = node.id,
                            sourceParamKey = cand.key,
                            defaultValue = cand.currentVal,
                            minVal = cand.minVal,
                            maxVal = cand.maxVal
                        )
                    )
                }
            }
        }
        out
    }

    val serializedSettingText = remember(macroName, composition.nodes, composition.pipes, exposedInputsList, saveAsGroup) {
        DrfxPackageEngine.serializeFusionMacroSetting(
            macroName = macroName.ifBlank { "CustomMacro1" },
            nodes = composition.nodes,
            pipes = composition.pipes,
            exposedInputs = exposedInputsList,
            asGroup = saveAsGroup
        )
    }

    fun persistMacroPackage(exportSettingFile: Boolean) {
        val cleanName = macroName.trim().ifBlank { "CustomMacro1" }
        val rawParsed = DrfxPackageEngine.parseFusionSettingFile(serializedSettingText, cleanName)
        val keyedProps = if (exposedInputsList.isNotEmpty() && rawParsed.properties.size == exposedInputsList.size) {
            rawParsed.properties.mapIndexed { idx, p ->
                val exp = exposedInputsList[idx]
                p.copy(key = "${exp.sourceNodeId}__${exp.sourceParamKey}")
            }
        } else {
            rawParsed.properties
        }
        val parsedManifest = rawParsed.copy(
            category = targetCategory,
            properties = keyedProps
        )
        val outDir = File(context.filesDir, "templates/macros").apply { mkdirs() }
        val settingFile = File(outDir, "${cleanName.replace(Regex("[^A-Za-z0-9_-]+"), "_")}.setting")
        runCatching { settingFile.writeText(serializedSettingText, Charsets.UTF_8) }

        controller.publishWorkshopTemplate(
            manifest = parsedManifest,
            packageName = "Node Macros",
            insertOnTimeline = false,
            fusionMacroComposition = composition,
            sourceFormat = "Setting"
        )
        controller.updateUi { st ->
            st.copy(
                showCreateMacroModal = false,
                statusBannerMessage = if (exportSettingFile) {
                    "Exported '$cleanName.setting' (${exposedInputsList.size} exposed inputs)"
                } else {
                    "Saved Macro '$cleanName' to Effects Library ($targetCategory)"
                }
            )
        }
        if (exportSettingFile) {
            controller.openOrShareExportedFile(settingFile.absolutePath)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 560.dp, max = 760.dp)
                .fillMaxWidth(0.76f)
                .fillMaxHeight(0.84f)
                .clip(RoundedCornerShape(8.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
        ) {
            ResolvePanelHeader(
                title = rStr("Macro Editor — Create Macro", "マクロエディター — マクロを作成"),
                subtitle = rStr("${composition.nodes.size} Node(s) in Active Flow", "アクティブフロー内 ${composition.nodes.size} ノード")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier.size(16.dp).clickable(onClick = onDismiss)
                )
            }

            // Macro Name, Target Category & Save as Group Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.SubToolbarBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(rStr("Macro Name:", "マクロ名:"), fontSize = 10.5.sp, color = ResolveColors.TextSecondary)
                ResolveTextField(
                    value = macroName,
                    onValueChange = { macroName = it },
                    placeholder = "CustomMacro1",
                    modifier = Modifier.weight(1f)
                )
                Text(rStr("Category:", "カテゴリ:"), fontSize = 10.5.sp, color = ResolveColors.TextSecondary)
                WorkshopCompactDropdown(
                    selected = targetCategory,
                    options = listOf("Titles", "Effects", "Generators", "Transitions"),
                    onSelect = { targetCategory = it },
                    widthDp = 124
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { saveAsGroup = !saveAsGroup }
                ) {
                    Checkbox(
                        checked = saveAsGroup,
                        onCheckedChange = { saveAsGroup = it },
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = rStr("Save as Group", "グループとして保存"),
                        fontSize = 10.5.sp,
                        color = ResolveColors.TextPrimary
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Node & Exposed Input Checklist
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(editableNodes, key = { it.id }) { node ->
                    val candidates = remember(node) { candidateParamsForNode(node) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(ResolveColors.ElevatedCardBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(5.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${node.name}  [${node.type.label}]",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.FusionPipeYellowBg
                            )
                            if (node.animCurves.isNotEmpty()) {
                                WorkshopBadgePill("AnimCurves (${node.animCurves.size})", ResolveColors.FairlightEqCyan)
                            }
                        }

                        candidates.forEach { cand ->
                            val mapKey = "${node.id}::${cand.key}"
                            val isChecked = checkedExposedMap.containsKey(mapKey)
                            val labelValue = checkedExposedMap[mapKey] ?: cand.defaultLabel

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        val next = LinkedHashMap(checkedExposedMap)
                                        if (checked) next[mapKey] = cand.defaultLabel else next.remove(mapKey)
                                        checkedExposedMap = next
                                    },
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = cand.key,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (isChecked) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                                    modifier = Modifier.width(142.dp)
                                )
                                ResolveTextField(
                                    value = labelValue,
                                    onValueChange = { newLbl ->
                                        val next = LinkedHashMap(checkedExposedMap)
                                        next[mapKey] = newLbl
                                        checkedExposedMap = next
                                    },
                                    enabled = isChecked,
                                    placeholder = cand.defaultLabel,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "= ${cand.currentVal.take(14)}",
                                    fontSize = 9.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextMuted,
                                    modifier = Modifier.width(96.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (showSettingPreview) {
                    item(key = "setting_preview") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color(0xFF14151A))
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(5.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = "${macroName.ifBlank { "CustomMacro1" }}.setting (${if (saveAsGroup) "GroupOperator" else "MacroOperator"})",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.FairlightEqCyan
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = serializedSettingText,
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextSecondary
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ResolvePillButton(
                    text = if (showSettingPreview) rStr("Hide .setting Code", ".settingコードを隠す") else rStr("Preview .setting Code", ".settingコードを表示"),
                    onClick = { showSettingPreview = !showSettingPreview },
                    height = 24.dp
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResolvePillButton(text = rStr("Cancel", "キャンセル"), onClick = onDismiss, height = 25.dp)
                    ResolvePillButton(
                        text = rStr("Export .setting", ".setting書き出し"),
                        onClick = { persistMacroPackage(exportSettingFile = true) },
                        height = 25.dp
                    )
                    ResolvePillButton(
                        text = rStr("Save to Effects Library", "エフェクトライブラリに保存"),
                        isPrimaryAccent = true,
                        onClick = { persistMacroPackage(exportSettingFile = false) },
                        height = 25.dp
                    )
                }
            }
        }
    }
}

// ============================================================================
// SHARED COMPACT WORKSHOP WIDGETS / ワークショップ共通コンパクトUI部品
// ============================================================================

/**
 * Quick-pick hex color swatch strip shared between the Motion Graphics Workshop and VFX Macro Editor.
 *
 * 【日本語】テンプレートワークショップおよびマクロエディタで共有される16進カラースウォッチ選択ストリップ。
 */
@Composable
internal fun WorkshopColorSwatchStrip(
    currentHex: String,
    onPickHex: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            WORKSHOP_SWATCHES.forEach { swatchHex ->
                val selected = currentHex.equals(swatchHex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(parseHexToComposeColor(swatchHex))
                        .border(
                            if (selected) 2.dp else 0.5.dp,
                            if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                            CircleShape
                        )
                        .clickable { onPickHex(swatchHex) }
                )
            }
        }
        ResolveTextField(
            value = currentHex,
            onValueChange = onPickHex,
            placeholder = "#FFFFFF",
            monospace = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Compact dropdown selector widget used inside dense Motion Graphics Workshop inspector rows.
 *
 * 【日本語】ワークショップの高密度インスペクタ内で使用されるコンパクトなドロップダウン選択ウィジェット。
 */
@Composable
internal fun WorkshopCompactDropdown(
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    widthDp: Int
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.width(widthDp.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(ResolveColors.InputFieldBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                .clickable { expanded = true }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(selected, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(14.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = ResolveColors.PanelHeaderBg
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = opt,
                            fontSize = 11.sp,
                            color = if (opt == selected) ResolveColors.CoralRed else ResolveColors.TextPrimary
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(opt)
                    }
                )
            }
        }
    }
}

/**
 * Labeled column wrapper around [WorkshopCompactDropdown] for Motion Graphics Workshop forms.
 *
 * 【日本語】ラベル見出し付きの [WorkshopCompactDropdown] フォーム部品。
 */
@Composable
internal fun WorkshopLabeledDropdown(
    label: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(88.dp))
        WorkshopCompactDropdown(
            selected = selected,
            options = options,
            onSelect = onSelect,
            widthDp = 188
        )
    }
}
