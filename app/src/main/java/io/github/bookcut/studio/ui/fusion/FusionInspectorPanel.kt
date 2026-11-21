/**
 * VFX Multi-Tab Node Inspector (`Tools` | `Modifiers` | `Settings`) & Pixel Telemetry Footer (`ui.fusion`).
 *
 * Implements `FusionInspectorPanel` providing node-type-specific parameter controls across 30+ VFX tools
 * (Transform, Merge, Text+, Background, ColorCorrector, Blur, Glow, Defocus, ChromaKeyer, DeltaKeyer,
 * LumaKeyer, Polygon/Rectangle/Ellipse/MaskPaint mattes, Camera3D/Merge3D/Render3D, Particle system,
 * CornerPin, Displace, Duplicate, TimeSpeed, CustomTool expressions), `V1..V6` version slots, blend/mask
 * common settings, and `FusionTelemetryFooter` displaying live pixel coordinates and float32 RGBA values.
 *
 * 日本語 (Japanese):
 * BookCut Studio VFXマルチタブ・ノードインスペクタ (`Tools` | `Modifiers` | `Settings`) およびピクセルテレメトリ (`ui.fusion`)。
 * Transform・Merge・Text+・各種キーヤー・マスク・3D合成・パーティクル・CustomTool数式など30種以上のVFXノード専用パラメータUI、
 * モディファイア／エクスプレッション管理、`V1..V6` ノードバージョン切替、マスク反転・ブレンド共通設定を統合した
 * `FusionInspectorPanel` と、カーソル座標およびRGBA値を表示する `FusionTelemetryFooter` を提供します。
 */
package io.github.bookcut.studio.ui.fusion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel

/**
 * Multi-tab VFX node inspector (`Tools`, `Modifiers`, `Settings`) dynamically rendering controls for the selected [FusionNode] and `V1..V6` versions.
 * 日本語: 選択中の [FusionNode] に応じた専用ツール設定・モディファイア・共通マスク／ブレンド設定・`V1..V6` バージョン管理を提供するインスペクタ。
 */
@Composable
internal fun FusionInspectorPanel(
    composition: FusionComposition,
    clipName: String,
    localFrame: Long,
    clipDuration: Long = 120L,
    probeArgb: Int = 0xFF00FF00.toInt(),
    installedTemplatePackages: List<InstalledTemplatePackage> = emptyList(),
    mediaPool: List<MediaPoolItem> = emptyList(),
    onUpdateSelectedNode: (FusionNode) -> Unit,
    onSwapMergeInputs: (String) -> Unit,
    onRunTracker: (Boolean) -> Unit,
    onDeleteNode: (String) -> Unit,
    onRenderSaver: (String) -> Unit = {},
    onOpenCreateMacro: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var activeTopTab by remember { mutableStateOf("Tools") }
    val selectedNode = composition.nodes.firstOrNull { it.id == composition.selectedNodeId } ?: composition.nodes.firstOrNull()

    CompositionLocalProvider(
        LocalFusionClipDuration provides clipDuration,
        LocalFusionOpenModifiersTab provides { _ -> activeTopTab = "Modifiers" }
    ) {
    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        ResolvePanelHeader(title = rStr("Inspector", "インスペクタ")) {
            Text(
                text = rStr("Macro...", "マクロ..."),
                fontSize = 9.5.sp,
                color = ResolveColors.CoralRed,
                modifier = Modifier
                    .clickable(onClick = onOpenCreateMacro)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.PanelHeaderBg)
        ) {
            listOf("Tools", "Modifiers").forEach { tab ->
                val active = activeTopTab == tab
                val modBadgeCount = if (tab == "Modifiers" && selectedNode != null) {
                    selectedNode.animCurves.size + selectedNode.expressions.size
                } else 0
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(if (active) ResolveColors.PanelBodyBg else ResolveColors.PanelHeaderBg)
                        .clickable { activeTopTab = tab },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (modBadgeCount > 0) "$tab ($modBadgeCount)" else tab,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted
                    )
                }
            }
        }

        if (selectedNode == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Select a node in Flow", fontSize = 11.sp, color = ResolveColors.TextMuted)
            }
            return@Column
        }

        if (activeTopTab == "Modifiers") {
            val quickAttachTargets = remember(selectedNode.type) {
                when (selectedNode.type) {
                    FusionNodeType.TEXT_PLUS -> listOf("textWriteOnEnd", "textSize", "centerY", "size", "blend")
                    FusionNodeType.BLUR, FusionNodeType.DIRECTIONAL_BLUR -> listOf("blurSize", "blend")
                    FusionNodeType.GLOW, FusionNodeType.SOFT_GLOW -> listOf("glowStrength", "blend")
                    FusionNodeType.COLOR_CORRECTOR, FusionNodeType.BRIGHTNESS_CONTRAST -> listOf("ccBrightness", "ccContrast", "ccSaturation", "blend")
                    else -> listOf("size", "centerX", "centerY", "angle", "blend")
                }
            }
            var attachParamChoice by remember(selectedNode.id) { mutableStateOf(quickAttachTargets.first()) }

            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = rStr("Anim Curves & Modifiers — ${selectedNode.name}", "Anim Curves・モディファイア — ${selectedNode.name}"),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )

                // Quick Attach Anim Curves Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(Modifier.weight(1f)) {
                        FusionDropdownSelector(
                            label = rStr("Parameter", "対象"),
                            selected = attachParamChoice,
                            options = quickAttachTargets
                        ) { attachParamChoice = it }
                    }
                    ResolvePillButton(
                        text = rStr("+ Anim Curves", "+ Anim Curves"),
                        isPrimaryAccent = true,
                        height = 22.dp,
                        onClick = {
                            val next = selectedNode.animCurves.toMutableMap()
                            if (!next.containsKey(attachParamChoice)) {
                                next[attachParamChoice] = defaultAnimCurveSpecForParam(attachParamChoice, 1f, 0f..1f)
                                onUpdateSelectedNode(selectedNode.copy(animCurves = next))
                            }
                        }
                    )
                }

                // Active Anim Curves Modifier Editors
                selectedNode.animCurves.entries.forEach { (paramName, spec) ->
                    key("ac_${selectedNode.id}_$paramName") {
                        FusionAnimCurvesModifierCard(
                            node = selectedNode,
                            paramName = paramName,
                            spec = spec,
                            localFrame = localFrame,
                            clipDuration = clipDuration,
                            onUpdateSpec = { updatedSpec ->
                                val next = selectedNode.animCurves.toMutableMap()
                                next[paramName] = updatedSpec
                                onUpdateSelectedNode(selectedNode.copy(animCurves = next))
                            },
                            onRemove = {
                                val next = selectedNode.animCurves.toMutableMap()
                                next.remove(paramName)
                                onUpdateSelectedNode(selectedNode.copy(animCurves = next))
                            }
                        )
                    }
                }

                if (selectedNode.animCurves.isEmpty() && selectedNode.expressions.isEmpty() && selectedNode.keyframes.isEmpty()) {
                    Text(
                        text = rStr(
                            "Click 'AC' or right-click any parameter slider in Tools -> Modify With -> Anim Curves for resolution/trim-adaptive easing, '=' for expressions, or ◆ for Bezier keyframes.",
                            "ツールの各スライダー横の「AC」（または右クリック ▸ Anim Curves）でクリップ長自動追従イージング、「=」でエクスプレッション、「◆」でキーフレームを追加できます。"
                        ),
                        fontSize = 10.5.sp,
                        color = ResolveColors.TextSecondary
                    )
                }

                selectedNode.expressions.forEach { (param, expr) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().background(ResolveColors.ElevatedCardBg, RoundedCornerShape(4.dp)).padding(8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(param, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.FusionPortGreenFg)
                            Text("= $expr", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextPrimary)
                        }
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remove Expression",
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(14.dp).clickable {
                                val m = selectedNode.expressions.toMutableMap()
                                m.remove(param)
                                onUpdateSelectedNode(selectedNode.copy(expressions = m))
                            }
                        )
                    }
                }

                selectedNode.keyframes.forEach { (param, pts) ->
                    Text("Spline: $param (${pts.size} keyframes)", fontSize = 10.sp, color = ResolveColors.FusionPipeYellowBg)
                }
            }
            return@Column
        }

        // Node Title Bar + Enable Dot + V1..V6 Version Slots + Delete
        val linkedMediaItem = selectedNode.mediaPoolItemId?.let { mid -> mediaPool.firstOrNull { it.id == mid } }
        val resolvedMediaLabel = when {
            linkedMediaItem != null -> linkedMediaItem.name
            selectedNode.layerTrackIndex != null -> "Layer V${selectedNode.layerTrackIndex + 1}"
            else -> clipName
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (selectedNode.enabled) ResolveColors.CoralRed else ResolveColors.TextDisabled)
                    .clickable {
                        if (selectedNode.type != FusionNodeType.MEDIA_OUT) {
                            onUpdateSelectedNode(selectedNode.copy(enabled = !selectedNode.enabled))
                        }
                    }
            )
            Text(
                text = if (selectedNode.type == FusionNodeType.MEDIA_IN) "${selectedNode.name}: $resolvedMediaLabel" else selectedNode.name,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            (1..6).forEach { v ->
                val activeV = selectedNode.activeVersion == v
                Text(
                    text = "$v",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (activeV) ResolveColors.FusionPipeYellowBg else ResolveColors.TextMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (activeV) ResolveColors.ElevatedCardBg else Color.Transparent)
                        .clickable {
                            if (selectedNode.activeVersion == v) return@clickable
                            val curSnap = captureFullFusionNodeSnapshot(selectedNode)
                            val snaps = selectedNode.versionSnapshots.toMutableMap()
                            snaps[selectedNode.activeVersion] = curSnap
                            val load = snaps.remove(v)
                            val switched = if (load != null) {
                                restoreFullFusionNodeSnapshot(selectedNode, v, snaps, load)
                            } else {
                                selectedNode.copy(activeVersion = v, versionSnapshots = snaps)
                            }
                            onUpdateSelectedNode(switched)
                        }
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                )
            }
            if (selectedNode.id != "mediain1" && selectedNode.type != FusionNodeType.MEDIA_OUT) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete Node",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier.size(14.dp).clickable { onDeleteNode(selectedNode.id) }
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            val subTool = (selectedNode.extraParams["subTool"] ?: 0f).roundToInt()

            if (!selectedNode.ografTemplateId.isNullOrBlank()) {
                val manifest = OgrafAndLottieEngine.findTemplateManifest(
                    templateId = selectedNode.ografTemplateId,
                    installedPackages = installedTemplatePackages,
                    mediaItem = linkedMediaItem
                )
                ResolveInspectorSection(
                    title = "OGraf Graphic — ${manifest?.name ?: selectedNode.ografTemplateId}",
                    onReset = if (manifest != null) {
                        { onUpdateSelectedNode(selectedNode.copy(ografValues = manifest.defaultValuesMap())) }
                    } else null
                ) {
                    if (manifest == null) {
                        Text(
                            text = "Template ID: ${selectedNode.ografTemplateId}",
                            fontSize = 10.sp,
                            color = ResolveColors.TextSecondary
                        )
                    } else {
                        val mergedValues = remember(manifest.id, selectedNode.ografValues) {
                            manifest.defaultValuesMap() + selectedNode.ografValues
                        }
                        manifest.properties.forEach { prop ->
                            val curVal = mergedValues[prop.key] ?: prop.defaultValue
                            val updateProp: (String) -> Unit = { nextVal ->
                                onUpdateSelectedNode(
                                    selectedNode.copy(ografValues = mergedValues + (prop.key to nextVal))
                                )
                            }
                            when {
                                prop.enumValues.isNotEmpty() || prop.gddType.equals("select", ignoreCase = true) -> {
                                    val opts = prop.enumValues.ifEmpty { listOf(curVal) }
                                    FusionDropdownSelector(
                                        label = prop.title,
                                        selected = curVal.takeIf { it in opts } ?: opts.first(),
                                        options = opts,
                                        onSelect = updateProp
                                    )
                                }
                                prop.type.equals("boolean", ignoreCase = true) || prop.gddType.equals("boolean", ignoreCase = true) -> {
                                    FusionCheckboxRow(
                                        label = prop.title,
                                        checked = curVal.equals("true", ignoreCase = true) || curVal == "1",
                                        onCheckedChange = { updateProp(if (it) "true" else "false") }
                                    )
                                }
                                prop.gddType.startsWith("color", ignoreCase = true) -> {
                                    val parsedHex = curVal.trim().removePrefix("#").take(6).toLongOrNull(16) ?: 0xFFFFFFL
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = prop.title,
                                            fontSize = 10.sp,
                                            color = ResolveColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.width(96.dp)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(Color((0xFF000000L or parsedHex).toInt()))
                                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                        )
                                        ResolveTextField(
                                            value = if (curVal.startsWith("#")) curVal else "#$curVal",
                                            onValueChange = updateProp,
                                            placeholder = "#FFFFFF",
                                            monospace = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                prop.type.equals("number", ignoreCase = true) || prop.type.equals("integer", ignoreCase = true) -> {
                                    val isInt = prop.type.equals("integer", ignoreCase = true)
                                    val defNum = prop.defaultValue.toFloatOrNull() ?: 0f
                                    val numVal = curVal.toFloatOrNull() ?: defNum
                                    val minV = prop.minimum ?: min(0f, defNum)
                                    val maxV = prop.maximum ?: max(if (isInt) 100f else 2f, defNum * 2f)
                                    ResolveParameterSlider(
                                        label = prop.title,
                                        value = numVal,
                                        valueRange = minV..max(minV + 0.01f, maxV),
                                        onValueChange = { v ->
                                            updateProp(if (isInt) v.roundToInt().toString() else String.format(Locale.US, "%.2f", v))
                                        },
                                        defaultValue = defNum,
                                        decimals = if (isInt) 0 else 2
                                    )
                                }
                                prop.gddType.equals("multi-line", ignoreCase = true) -> {
                                    Text(prop.title, fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    FusionMultiLineTextEditor(
                                        value = curVal,
                                        onValueChange = updateProp,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                else -> {
                                    Text(prop.title, fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    ResolveTextField(
                                        value = curVal,
                                        onValueChange = updateProp,
                                        placeholder = prop.defaultValue,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                    FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                }
            }

            when (selectedNode.type) {
                FusionNodeType.MEDIA_IN -> {
                    ResolveInspectorSection(title = "Image & Global In/Out") {
                        Text("Clip Name: $resolvedMediaLabel", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                        Text("Process Mode: Full Frames (float32)", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        ResolveParameterSlider(
                            label = "Trim In",
                            value = selectedNode.inFrameOffset.toFloat(),
                            valueRange = 0f..60f,
                            onValueChange = { onUpdateSelectedNode(selectedNode.copy(inFrameOffset = it.roundToInt().toLong())) },
                            defaultValue = 0f,
                            decimals = 0
                        )
                    }
                }

                FusionNodeType.MEDIA_OUT, FusionNodeType.SAVER -> {
                    ResolveInspectorSection(title = "${selectedNode.type.label} Output") {
                        Text("Outputs composited 32-bit float RGBA downstream to Color & Deliver.", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        if (selectedNode.type == FusionNodeType.SAVER) {
                            Text("Filename", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                            ResolveTextField(
                                value = selectedNode.saverPath,
                                onValueChange = { onUpdateSelectedNode(selectedNode.copy(saverPath = it)) },
                                placeholder = "${selectedNode.name}.${selectedNode.saverFormat.lowercase(Locale.US)}",
                                monospace = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            FusionDropdownSelector(
                                label = "Format",
                                selected = selectedNode.saverFormat.uppercase(Locale.US),
                                options = listOf("PNG", "JPG", "WEBP"),
                                onSelect = { onUpdateSelectedNode(selectedNode.copy(saverFormat = it)) }
                            )
                            FusionCheckboxRow(
                                label = "Legal Video Range Clip [0..1]",
                                checked = (selectedNode.extraParams["legalRange"] ?: 0f) > 0.5f,
                                onCheckedChange = {
                                    val m = selectedNode.extraParams.toMutableMap()
                                    m["legalRange"] = if (it) 1f else 0f
                                    onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                                }
                            )
                            ResolvePillButton(
                                text = "Render Current Frame",
                                onClick = { onRenderSaver(selectedNode.id) },
                                modifier = Modifier.fillMaxWidth(),
                                isPrimaryAccent = true
                            )
                        }
                    }
                }

                FusionNodeType.LOADER -> {
                    ResolveInspectorSection(title = "Loader Source Plate") {
                        val styles = listOf("SMPTE Test Bars", "Cinema Horizon", "UV Calibration Grid")
                        val curIdx = (selectedNode.extraParams["loaderStyle"] ?: 0f).roundToInt().coerceIn(0, 2)
                        FusionDropdownSelector("Plate Style", styles[curIdx], styles) { chosen ->
                            val m = selectedNode.extraParams.toMutableMap()
                            m["loaderStyle"] = styles.indexOf(chosen).coerceAtLeast(0).toFloat()
                            onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                        }
                        FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                    }
                }

                FusionNodeType.TEXT_PLUS -> {
                    ResolveInspectorSection(title = "Text+ Typography & Write-On") {
                        val effectiveStyledText = FusionFlowEngine.evaluateStyledTextAt(selectedNode, localFrame)
                        val isTextKeyframed = selectedNode.styledTextKeyframes.isNotEmpty()
                        val isTextAtKf = selectedNode.styledTextKeyframes.containsKey(localFrame)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(rStr("Styled Text (Multi-line)", "スタイルテキスト (複数行)"), fontSize = 10.sp, color = ResolveColors.TextSecondary)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .clickable {
                                        val nextKfs = selectedNode.styledTextKeyframes.toMutableMap()
                                        if (isTextAtKf) {
                                            nextKfs.remove(localFrame)
                                        } else {
                                            nextKfs[localFrame] = effectiveStyledText
                                        }
                                        onUpdateSelectedNode(
                                            selectedNode.copy(
                                                styledText = effectiveStyledText,
                                                styledTextKeyframes = nextKfs
                                            )
                                        )
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "◆",
                                    fontSize = 11.sp,
                                    color = when {
                                        isTextAtKf -> ResolveColors.CoralRed
                                        isTextKeyframed -> ResolveColors.FusionPipeYellowBg
                                        else -> ResolveColors.TextMuted
                                    }
                                )
                            }
                        }
                        FusionMultiLineTextEditor(
                            value = effectiveStyledText,
                            onValueChange = { newText ->
                                val nextKfs = if (selectedNode.styledTextKeyframes.isNotEmpty()) {
                                    selectedNode.styledTextKeyframes + (localFrame to newText)
                                } else {
                                    selectedNode.styledTextKeyframes
                                }
                                onUpdateSelectedNode(
                                    selectedNode.copy(
                                        styledText = newText,
                                        styledTextKeyframes = nextKfs
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        FusionDropdownSelector(
                            label = "Font",
                            selected = selectedNode.textFontFamily,
                            options = listOf("Sans-Serif", "Serif", "Monospace"),
                            onSelect = { onUpdateSelectedNode(selectedNode.copy(textFontFamily = it)) }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.weight(1f)) {
                                FusionCheckboxRow("Bold", selectedNode.textBold) {
                                    onUpdateSelectedNode(selectedNode.copy(textBold = it))
                                }
                            }
                            Box(Modifier.weight(1f)) {
                                FusionCheckboxRow("Italic", (selectedNode.extraParams["textItalic"] ?: 0f) > 0.5f) {
                                    val m = selectedNode.extraParams.toMutableMap()
                                    m["textItalic"] = if (it) 1f else 0f
                                    onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                                }
                            }
                        }
                        FusionAnimatedSlider(selectedNode, "textSize", "Size", selectedNode.textSize, 0.015f..0.40f, 0.08f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(textSize = v) }
                        FusionAnimatedSlider(selectedNode, "textTracking", "Tracking", selectedNode.textTracking, 0.6f..2.5f, 1.0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(textTracking = v) }
                        FusionExtraParamSlider(selectedNode, "textLineSpacing", "Line Space", 1.2f, 0.7f..2.5f, localFrame, 2, onUpdateSelectedNode)

                        val hAligns = listOf("Left", "Center", "Right")
                        val curH = (selectedNode.extraParams["textAlignH"] ?: 1f).roundToInt().coerceIn(0, 2)
                        FusionDropdownSelector("H Align", hAligns[curH], hAligns) { ch ->
                            val m = selectedNode.extraParams.toMutableMap()
                            m["textAlignH"] = hAligns.indexOf(ch).toFloat()
                            onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                        }

                        FusionAnimatedSlider(selectedNode, "textWriteOnStart", "Write Start", selectedNode.textWriteOnStart, 0f..1f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(textWriteOnStart = v) }
                        FusionAnimatedSlider(selectedNode, "textWriteOnEnd", "Write End", selectedNode.textWriteOnEnd, 0f..1f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(textWriteOnEnd = v) }
                        FusionAnimatedSlider(selectedNode, "textOutlineWidth", "Outline W", selectedNode.textOutlineWidth, 0f..0.25f, 0f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(textOutlineWidth = v) }
                        if (selectedNode.textOutlineWidth > 0.001f) {
                            ResolveTextField(
                                value = "#%06X".format(selectedNode.textOutlineColorHex and 0xFFFFFFL),
                                onValueChange = { hex ->
                                    val parsed = hex.trim().removePrefix("#").toLongOrNull(16) ?: 0L
                                    onUpdateSelectedNode(selectedNode.copy(textOutlineColorHex = 0xFF000000L or (parsed and 0xFFFFFFL)))
                                },
                                placeholder = "#000000",
                                monospace = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // Shading Element 5: Outer Outline (Double Border / 二重縁取り)
                        FusionCheckboxRow(
                            label = rStr("Outer Outline (Double Border)", "外側アウトライン (二重縁取り)"),
                            checked = selectedNode.textOuterOutlineEnabled
                        ) {
                            onUpdateSelectedNode(selectedNode.copy(textOuterOutlineEnabled = it))
                        }
                        if (selectedNode.textOuterOutlineEnabled || selectedNode.textOuterOutlineWidth > 0f) {
                            FusionAnimatedSlider(
                                node = selectedNode,
                                paramName = "textOuterOutlineWidth",
                                label = rStr("Outer W", "外側幅"),
                                baseValue = selectedNode.textOuterOutlineWidth,
                                valueRange = 0f..24f,
                                defaultValue = 5f,
                                localFrame = localFrame,
                                decimals = 1,
                                onUpdateNode = onUpdateSelectedNode
                            ) { n, v -> n.copy(textOuterOutlineWidth = v) }
                            val outerRgb = selectedNode.textOuterOutlineColorHex and 0xFFFFFFL
                            val outerR = ((outerRgb ushr 16) and 0xFFL).toFloat() / 255f
                            val outerG = ((outerRgb ushr 8) and 0xFFL).toFloat() / 255f
                            val outerB = (outerRgb and 0xFFL).toFloat() / 255f
                            val packOuterHex: (Float, Float, Float) -> Long = { r, g, b ->
                                val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt().toLong() and 0xFFL
                                val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt().toLong() and 0xFFL
                                val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt().toLong() and 0xFFL
                                0xFF000000L or (ri shl 16) or (gi shl 8) or bi
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color((0xFF000000L or outerRgb).toInt()))
                                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                )
                                listOf(0xFFFFFFL, 0x000000L, 0xF5A623L, 0xEE5340L, 0x00E4F9L, 0x1E62D0L).forEach { presetHex ->
                                    Box(
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(Color((0xFF000000L or presetHex).toInt()))
                                            .border(0.5.dp, ResolveColors.SubtleBorder, CircleShape)
                                            .clickable {
                                                onUpdateSelectedNode(selectedNode.copy(textOuterOutlineColorHex = 0xFF000000L or presetHex))
                                            }
                                    )
                                }
                                ResolveTextField(
                                    value = "#%06X".format(outerRgb),
                                    onValueChange = { hex ->
                                        val parsed = hex.trim().removePrefix("#").toLongOrNull(16) ?: 0xFFFFFFL
                                        onUpdateSelectedNode(selectedNode.copy(textOuterOutlineColorHex = 0xFF000000L or (parsed and 0xFFFFFFL)))
                                    },
                                    placeholder = "#FFFFFF",
                                    monospace = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            ResolveParameterSlider(
                                label = "Outer Stroke R",
                                value = outerR,
                                valueRange = 0f..1f,
                                onValueChange = { onUpdateSelectedNode(selectedNode.copy(textOuterOutlineColorHex = packOuterHex(it, outerG, outerB))) },
                                defaultValue = 1f,
                                decimals = 2
                            )
                            ResolveParameterSlider(
                                label = "Outer Stroke G",
                                value = outerG,
                                valueRange = 0f..1f,
                                onValueChange = { onUpdateSelectedNode(selectedNode.copy(textOuterOutlineColorHex = packOuterHex(outerR, it, outerB))) },
                                defaultValue = 1f,
                                decimals = 2
                            )
                            ResolveParameterSlider(
                                label = "Outer Stroke B",
                                value = outerB,
                                valueRange = 0f..1f,
                                onValueChange = { onUpdateSelectedNode(selectedNode.copy(textOuterOutlineColorHex = packOuterHex(outerR, outerG, it))) },
                                defaultValue = 1f,
                                decimals = 2
                            )
                        }

                        // Shading Element 4: Rounded Background Box (座布団)
                        FusionCheckboxRow(
                            label = rStr("Background Box (Shading 4)", "背景ボックス (座布団)"),
                            checked = selectedNode.textBackgroundEnabled
                        ) {
                            onUpdateSelectedNode(selectedNode.copy(textBackgroundEnabled = it))
                        }
                        if (selectedNode.textBackgroundEnabled) {
                            ResolveTextField(
                                value = "#%06X".format(selectedNode.textBackgroundColorHex and 0xFFFFFFL),
                                onValueChange = { hex ->
                                    val parsed = hex.trim().removePrefix("#").toLongOrNull(16) ?: 0L
                                    onUpdateSelectedNode(selectedNode.copy(textBackgroundColorHex = 0xFF000000L or (parsed and 0xFFFFFFL)))
                                },
                                placeholder = "#000000",
                                monospace = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            FusionAnimatedSlider(
                                node = selectedNode,
                                paramName = "textBackgroundOpacity",
                                label = rStr("BG Opacity", "背景不透明度"),
                                baseValue = selectedNode.textBackgroundOpacity,
                                valueRange = 0f..1f,
                                defaultValue = 0.7f,
                                localFrame = localFrame,
                                decimals = 2,
                                onUpdateNode = onUpdateSelectedNode
                            ) { n, v -> n.copy(textBackgroundOpacity = v) }
                            FusionAnimatedSlider(
                                node = selectedNode,
                                paramName = "textBackgroundCornerRadius",
                                label = rStr("Corner Rad", "角丸半径"),
                                baseValue = selectedNode.textBackgroundCornerRadius,
                                valueRange = 0f..48f,
                                defaultValue = 12f,
                                localFrame = localFrame,
                                decimals = 1,
                                onUpdateNode = onUpdateSelectedNode
                            ) { n, v -> n.copy(textBackgroundCornerRadius = v) }
                            FusionAnimatedSlider(
                                node = selectedNode,
                                paramName = "textBackgroundPaddingX",
                                label = rStr("Padding X", "余白 X"),
                                baseValue = selectedNode.textBackgroundPaddingX,
                                valueRange = 0f..80f,
                                defaultValue = 20f,
                                localFrame = localFrame,
                                decimals = 1,
                                onUpdateNode = onUpdateSelectedNode
                            ) { n, v -> n.copy(textBackgroundPaddingX = v) }
                            FusionAnimatedSlider(
                                node = selectedNode,
                                paramName = "textBackgroundPaddingY",
                                label = rStr("Padding Y", "余白 Y"),
                                baseValue = selectedNode.textBackgroundPaddingY,
                                valueRange = 0f..60f,
                                defaultValue = 10f,
                                localFrame = localFrame,
                                decimals = 1,
                                onUpdateNode = onUpdateSelectedNode
                            ) { n, v -> n.copy(textBackgroundPaddingY = v) }
                        }

                        FusionCheckboxRow("Drop Shadow", selectedNode.textDropShadow) {
                            onUpdateSelectedNode(selectedNode.copy(textDropShadow = it))
                        }
                        FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                    }
                }

                FusionNodeType.BACKGROUND -> {
                    if (selectedNode.ografTemplateId.isNullOrBlank()) {
                    val secTitle = when (subTool) {
                        1 -> "Plasma Interference"
                        2 -> "Mandelbrot Fractal"
                        3 -> "DaySky Atmosphere"
                        else -> "Background Generator"
                    }
                    ResolveInspectorSection(title = secTitle) {
                        when (subTool) {
                            1 -> {
                                FusionAnimatedSlider(selectedNode, "size", "Scale", selectedNode.size, 0.1f..6f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(size = v) }
                                FusionAnimatedSlider(selectedNode, "noiseSeetheRate", "Phase Rate", selectedNode.noiseSeetheRate, 0f..0.4f, 0.05f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(noiseSeetheRate = v) }
                            }
                            2 -> {
                                FusionAnimatedSlider(selectedNode, "centerX", "Center X", selectedNode.centerX, 0f..1f, 0.5f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(centerX = v) }
                                FusionAnimatedSlider(selectedNode, "centerY", "Center Y", selectedNode.centerY, 0f..1f, 0.5f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                                FusionExtraParamSlider(selectedNode, "zoom", "Fractal Zoom", 1f, 0.25f..40f, localFrame, 2, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "maxIter", "Iterations", 56f, 16f..160f, localFrame, 0, onUpdateSelectedNode)
                            }
                            3 -> {
                                FusionAnimatedSlider(selectedNode, "centerX", "Sun Azimuth", selectedNode.centerX, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerX = v) }
                                FusionAnimatedSlider(selectedNode, "centerY", "Sun Elev", selectedNode.centerY, 0.05f..0.95f, 0.66f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                                FusionAnimatedSlider(selectedNode, "glowStrength", "Turbidity", selectedNode.glowStrength, 0.1f..2f, 0.6f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(glowStrength = v) }
                                FusionAnimatedSlider(selectedNode, "size", "Sun Size", selectedNode.size, 0.2f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(size = v) }
                            }
                            else -> {
                                FusionDropdownSelector("Type", selectedNode.bgType, FUSION_BG_TYPES) {
                                    onUpdateSelectedNode(selectedNode.copy(bgType = it))
                                }
                                if (!selectedNode.bgType.equals("Solid Color", ignoreCase = true)) {
                                    ResolveTextField(
                                        value = "#%06X".format(selectedNode.bgSecondaryColorHex and 0xFFFFFFL),
                                        onValueChange = { hex ->
                                            val parsed = hex.trim().removePrefix("#").toLongOrNull(16) ?: 0x152548L
                                            onUpdateSelectedNode(selectedNode.copy(bgSecondaryColorHex = 0xFF000000L or (parsed and 0xFFFFFFL)))
                                        },
                                        placeholder = "#152548 Secondary Hex",
                                        monospace = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    FusionAnimatedSlider(selectedNode, "centerX", "Center X", selectedNode.centerX, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerX = v) }
                                    FusionAnimatedSlider(selectedNode, "centerY", "Center Y", selectedNode.centerY, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                                }
                            }
                        }
                        FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                    }
                    }
                }

                FusionNodeType.FAST_NOISE -> {
                    ResolveInspectorSection(title = "FastNoise Procedural") {
                        FusionAnimatedSlider(selectedNode, "noiseDetail", "Detail", selectedNode.noiseDetail, 1f..8f, 4f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(noiseDetail = v) }
                        FusionAnimatedSlider(selectedNode, "noiseContrast", "Contrast", selectedNode.noiseContrast, 0f..5f, 2f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(noiseContrast = v) }
                        FusionExtraParamSlider(selectedNode, "noiseBrightness", "Brightness", 0f, -1f..1f, localFrame, 2, onUpdateSelectedNode)
                        FusionAnimatedSlider(selectedNode, "size", "Scale", selectedNode.size, 0.1f..8f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(size = v) }
                        FusionAnimatedSlider(selectedNode, "noiseSeetheRate", "Seethe Rate", selectedNode.noiseSeetheRate, 0f..0.5f, 0.05f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(noiseSeetheRate = v) }
                        FusionAnimatedSlider(selectedNode, "angle", "Angle", selectedNode.angle, -180f..180f, 0f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(angle = v) }
                        FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                    }
                }

                FusionNodeType.PAINT -> {
                    ResolveInspectorSection(title = "Paint / Clone / Wire Removal") {
                        val modes = listOf("Brush Stroke", "Clone Stamp", "Wire Removal")
                        val cur = (selectedNode.extraParams["paintMode"] ?: 0f).roundToInt().coerceIn(0, 2)
                        FusionDropdownSelector("Tool Mode", modes[cur], modes) { ch ->
                            val m = selectedNode.extraParams.toMutableMap()
                            m["paintMode"] = modes.indexOf(ch).toFloat()
                            onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                        }
                        FusionAnimatedSlider(selectedNode, "blurSize", "Brush Size", selectedNode.blurSize, 1f..30f, 5f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(blurSize = v) }
                        FusionAnimatedSlider(selectedNode, "maskSoftEdge", "Softness", selectedNode.maskSoftEdge, 0.002f..0.15f, 0.02f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(maskSoftEdge = v) }
                        FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                    }
                }

                FusionNodeType.COLOR_CORRECTOR -> {
                    var ccRange by remember { mutableStateOf("Master") }
                    ResolveInspectorSection(
                        title = "ColorCorrector [CC]",
                        onReset = {
                            onUpdateSelectedNode(
                                selectedNode.copy(
                                    ccHueShift = 0f, ccSaturation = 1f, ccLift = 0f, ccGamma = 1f,
                                    ccContrast = 1f, ccBrightness = 0f, colorR = 1f, colorG = 1f, colorB = 1f,
                                    extraParams = selectedNode.extraParams - setOf(
                                        "ccGain", "ccTintAngle", "ccTintStrength",
                                        "ccShadowLift", "ccShadowGain", "ccMidGamma", "ccHighGain",
                                        "ccSatShadows", "ccSatMidtones", "ccSatHighlights"
                                    )
                                )
                            )
                        }
                    ) {
                        FusionDropdownSelector("Range", ccRange, listOf("Master", "Shadows", "Midtones", "Highlights")) {
                            ccRange = it
                        }
                        when (ccRange) {
                            "Shadows" -> {
                                FusionExtraParamSlider(selectedNode, "ccShadowLift", "Shadow Lift", 0f, -0.5f..0.5f, localFrame, 3, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "ccShadowGain", "Shadow Gain", 1f, 0f..2.5f, localFrame, 2, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "ccSatShadows", "Shadow Sat", 1f, 0f..2.5f, localFrame, 2, onUpdateSelectedNode)
                            }
                            "Midtones" -> {
                                FusionExtraParamSlider(selectedNode, "ccMidGamma", "Mid Gamma", 1f, 0.2f..3f, localFrame, 2, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "ccSatMidtones", "Mid Sat", 1f, 0f..2.5f, localFrame, 2, onUpdateSelectedNode)
                            }
                            "Highlights" -> {
                                FusionExtraParamSlider(selectedNode, "ccHighGain", "High Gain", 1f, 0f..3f, localFrame, 2, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "ccSatHighlights", "High Sat", 1f, 0f..2.5f, localFrame, 2, onUpdateSelectedNode)
                            }
                            else -> {
                                FusionAnimatedSlider(selectedNode, "ccHueShift", "Hue Shift", selectedNode.ccHueShift, -180f..180f, 0f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(ccHueShift = v) }
                                FusionAnimatedSlider(selectedNode, "ccSaturation", "Saturation", selectedNode.ccSaturation, 0f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccSaturation = v) }
                                FusionExtraParamSlider(selectedNode, "ccTintAngle", "Tint Angle", 0f, -180f..180f, localFrame, 1, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "ccTintStrength", "Tint Strength", 0f, 0f..1f, localFrame, 2, onUpdateSelectedNode)
                                FusionAnimatedSlider(selectedNode, "ccLift", "Lift", selectedNode.ccLift, -0.5f..0.5f, 0f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(ccLift = v) }
                                FusionAnimatedSlider(selectedNode, "ccGamma", "Gamma", selectedNode.ccGamma, 0.2f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccGamma = v) }
                                FusionExtraParamSlider(selectedNode, "ccGain", "Master Gain", 1f, 0f..3f, localFrame, 2, onUpdateSelectedNode)
                                FusionAnimatedSlider(selectedNode, "ccContrast", "Contrast", selectedNode.ccContrast, 0f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccContrast = v) }
                                FusionAnimatedSlider(selectedNode, "ccBrightness", "Brightness", selectedNode.ccBrightness, -0.5f..0.5f, 0f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(ccBrightness = v) }
                                FusionAnimatedSlider(selectedNode, "colorR", "Red Gain", selectedNode.colorR, 0f..2f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(colorR = v) }
                                FusionAnimatedSlider(selectedNode, "colorG", "Green Gain", selectedNode.colorG, 0f..2f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(colorG = v) }
                                FusionAnimatedSlider(selectedNode, "colorB", "Blue Gain", selectedNode.colorB, 0f..2f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(colorB = v) }
                            }
                        }
                        FusionCheckboxRow("Pre-Divide / Post-Multiply", selectedNode.preDividePostMultiply) {
                            onUpdateSelectedNode(selectedNode.copy(preDividePostMultiply = it))
                        }
                    }
                }

                FusionNodeType.BRIGHTNESS_CONTRAST -> {
                    val title = when (subTool) {
                        1 -> "ColorGain [CGn]"
                        2 -> "Gamut Space Transform"
                        3 -> "OCIOColorSpace"
                        4 -> "WhiteBalance [WB]"
                        else -> "Brightness / Contrast"
                    }
                    ResolveInspectorSection(title = title) {
                        when (subTool) {
                            2 -> {
                                val spaces = listOf("No Change", "sRGB", "Rec.709", "Linear")
                                val sIdx = (selectedNode.extraParams["gamutSrc"] ?: 1f).roundToInt().coerceIn(0, 3)
                                val dIdx = (selectedNode.extraParams["gamutDst"] ?: 3f).roundToInt().coerceIn(0, 3)
                                FusionDropdownSelector("Source Space", spaces[sIdx], spaces) { ch ->
                                    val m = selectedNode.extraParams.toMutableMap()
                                    m["gamutSrc"] = spaces.indexOf(ch).toFloat()
                                    onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                                }
                                FusionDropdownSelector("Output Space", spaces[dIdx], spaces) { ch ->
                                    val m = selectedNode.extraParams.toMutableMap()
                                    m["gamutDst"] = spaces.indexOf(ch).toFloat()
                                    onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                                }
                            }
                            3 -> {
                                val modes = listOf("Linear -> ACES Filmic", "ACEScct -> Rec.709", "AgX Punchy")
                                val mIdx = ((selectedNode.extraParams["ocioMode"] ?: 1f).roundToInt() - 1).coerceIn(0, 2)
                                FusionDropdownSelector("OCIO Role", modes[mIdx], modes) { ch ->
                                    val m = selectedNode.extraParams.toMutableMap()
                                    m["ocioMode"] = (modes.indexOf(ch) + 1).toFloat()
                                    onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                                }
                                FusionExtraParamSlider(selectedNode, "bcGain", "Exposure Gain", 1f, 0.1f..4f, localFrame, 2, onUpdateSelectedNode)
                            }
                            4 -> {
                                FusionExtraParamSlider(selectedNode, "wbTemp", "Temp (K)", 6500f, 2000f..11000f, localFrame, 0, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "wbTint", "Tint", 0f, -100f..100f, localFrame, 1, onUpdateSelectedNode)
                            }
                            else -> {
                                FusionExtraParamSlider(selectedNode, "bcGain", "Gain", 1f, 0f..4f, localFrame, 2, onUpdateSelectedNode)
                                FusionAnimatedSlider(selectedNode, "ccLift", "Lift", selectedNode.ccLift, -0.5f..0.5f, 0f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(ccLift = v) }
                                FusionAnimatedSlider(selectedNode, "ccGamma", "Gamma", selectedNode.ccGamma, 0.2f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccGamma = v) }
                                FusionAnimatedSlider(selectedNode, "ccContrast", "Contrast", selectedNode.ccContrast, 0f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccContrast = v) }
                                FusionAnimatedSlider(selectedNode, "ccBrightness", "Brightness", selectedNode.ccBrightness, -0.5f..0.5f, 0f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(ccBrightness = v) }
                                FusionAnimatedSlider(selectedNode, "ccSaturation", "Saturation", selectedNode.ccSaturation, 0f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccSaturation = v) }
                                FusionCheckboxRow("Clip Black", (selectedNode.extraParams["clipBlack"] ?: 0f) > 0.5f) {
                                    val m = selectedNode.extraParams.toMutableMap()
                                    m["clipBlack"] = if (it) 1f else 0f
                                    onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                                }
                                FusionCheckboxRow("Clip White", (selectedNode.extraParams["clipWhite"] ?: 0f) > 0.5f) {
                                    val m = selectedNode.extraParams.toMutableMap()
                                    m["clipWhite"] = if (it) 1f else 0f
                                    onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                                }
                            }
                        }
                    }
                }

                FusionNodeType.COLOR_CURVES, FusionNodeType.HUE_CURVES -> {
                    ResolveInspectorSection(title = selectedNode.type.label) {
                        if (selectedNode.type == FusionNodeType.COLOR_CURVES) {
                            FusionExtraParamSlider(selectedNode, "curveShadow", "Shadows (25%)", 0.25f, 0f..1f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "curveMid", "Midtones (50%)", 0.50f, 0f..1f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "curveHigh", "Highlights (75%)", 0.75f, 0f..1f, localFrame, 2, onUpdateSelectedNode)
                            FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        } else {
                            FusionAnimatedSlider(selectedNode, "ccHueShift", "Hue Rotate", selectedNode.ccHueShift, -180f..180f, 0f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(ccHueShift = v) }
                            FusionExtraParamSlider(selectedNode, "hueRedSat", "Red Sat", 1f, 0f..2.5f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "hueGreenSat", "Green Sat", 1f, 0f..2.5f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "hueBlueSat", "Blue Sat", 1f, 0f..2.5f, localFrame, 2, onUpdateSelectedNode)
                        }
                    }
                }

                FusionNodeType.MERGE -> {
                    ResolveInspectorSection(
                        title = "Merge Controls",
                        onReset = {
                            onUpdateSelectedNode(
                                selectedNode.copy(
                                    mergeApplyMode = "Normal", mergeOperator = "Over",
                                    mergeSubtractiveAdditive = 1f, mergeAlphaGain = 1f, mergeBurnIn = 0f,
                                    centerX = 0.5f, centerY = 0.5f, useSizeAndAspect = true,
                                    size = 1f, sizeY = 1f, angle = 0f
                                )
                            )
                        }
                    ) {
                        FusionDropdownSelector("Apply Mode", selectedNode.mergeApplyMode, FUSION_MERGE_APPLY_MODES) {
                            onUpdateSelectedNode(selectedNode.copy(mergeApplyMode = it))
                        }
                        FusionDropdownSelector("Operator", selectedNode.mergeOperator, FUSION_MERGE_OPERATORS) {
                            onUpdateSelectedNode(selectedNode.copy(mergeOperator = it))
                        }
                        FusionAnimatedSlider(selectedNode, "mergeSubtractiveAdditive", "Subtractive / Additive", selectedNode.mergeSubtractiveAdditive, 0f..1f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(mergeSubtractiveAdditive = v) }
                        FusionAnimatedSlider(selectedNode, "mergeAlphaGain", "Alpha Gain", selectedNode.mergeAlphaGain, 0f..1f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(mergeAlphaGain = v) }
                        FusionAnimatedSlider(selectedNode, "mergeBurnIn", "Burn In", selectedNode.mergeBurnIn, 0f..1f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(mergeBurnIn = v) }
                        FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        FusionCheckboxRow("Use Size and Aspect", selectedNode.useSizeAndAspect) {
                            onUpdateSelectedNode(selectedNode.copy(useSizeAndAspect = it))
                        }
                        if (!selectedNode.useSizeAndAspect) {
                            FusionAnimatedSlider(selectedNode, "sizeY", "Y Size", selectedNode.sizeY, 0.05f..4f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(sizeY = v) }
                        }
                        Spacer(Modifier.height(4.dp))
                        ResolvePillButton("Swap BG / FG Inputs (Ctrl+T)", { onSwapMergeInputs(selectedNode.id) }, Modifier.fillMaxWidth())
                    }
                }

                FusionNodeType.DISSOLVE -> {
                    ResolveInspectorSection(title = "Dissolve [DX]") {
                        FusionExtraParamSlider(selectedNode, "mix", "BG / FG Mix", 0.5f, 0f..1f, localFrame, 2, onUpdateSelectedNode)
                    }
                }

                FusionNodeType.CHANNEL_BOOLEANS -> {
                    ResolveInspectorSection(title = "ChannelBooleans [Bol]") {
                        val ops = listOf("Copy FG", "Add", "Subtract", "Multiply", "Divide", "Max", "Min", "Invert BG", "Luma To Alpha")
                        val cur = (selectedNode.extraParams["boolOp"] ?: 0f).roundToInt().coerceIn(0, ops.lastIndex)
                        FusionDropdownSelector("Operation", ops[cur], ops) { ch ->
                            val m = selectedNode.extraParams.toMutableMap()
                            m["boolOp"] = ops.indexOf(ch).toFloat()
                            onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                        }
                    }
                }

                FusionNodeType.TRANSFORM -> {
                    ResolveInspectorSection(
                        title = "Transform [XF]",
                        onReset = {
                            onUpdateSelectedNode(
                                selectedNode.copy(
                                    centerX = 0.5f, centerY = 0.5f, pivotX = 0.5f, pivotY = 0.5f,
                                    useSizeAndAspect = true, size = 1f, sizeY = 1f, angle = 0f,
                                    flipH = false, flipV = false,
                                    edgesMode = "Canvas", flattenTransform = false
                                )
                            )
                        }
                    ) {
                        FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        FusionAnimatedSlider(selectedNode, "pivotX", "Pivot X", selectedNode.pivotX, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(pivotX = v) }
                        FusionAnimatedSlider(selectedNode, "pivotY", "Pivot Y", selectedNode.pivotY, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(pivotY = v) }
                        FusionCheckboxRow("Use Size and Aspect", selectedNode.useSizeAndAspect) {
                            onUpdateSelectedNode(selectedNode.copy(useSizeAndAspect = it))
                        }
                        if (!selectedNode.useSizeAndAspect) {
                            FusionAnimatedSlider(selectedNode, "sizeY", "Y Size", selectedNode.sizeY, 0.05f..4f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(sizeY = v) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f)) {
                                FusionCheckboxRow("Flip H", selectedNode.flipH) { onUpdateSelectedNode(selectedNode.copy(flipH = it)) }
                            }
                            Box(Modifier.weight(1f)) {
                                FusionCheckboxRow("Flip V", selectedNode.flipV) { onUpdateSelectedNode(selectedNode.copy(flipV = it)) }
                            }
                        }
                        FusionDropdownSelector("Edges", selectedNode.edgesMode, FUSION_EDGES_MODES) {
                            onUpdateSelectedNode(selectedNode.copy(edgesMode = it))
                        }
                        FusionCheckboxRow("Flatten Transform", selectedNode.flattenTransform) {
                            onUpdateSelectedNode(selectedNode.copy(flattenTransform = it))
                        }
                    }
                }

                FusionNodeType.CROP, FusionNodeType.LETTERBOX -> {
                    ResolveInspectorSection(title = selectedNode.type.label) {
                        if (selectedNode.type == FusionNodeType.LETTERBOX) {
                            FusionExtraParamSlider(selectedNode, "aspect", "Target Aspect", 2.39f, 1.0f..3.0f, localFrame, 2, onUpdateSelectedNode)
                            FusionAnimatedSlider(selectedNode, "centerY", "Pan V", selectedNode.centerY, 0.1f..0.9f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                        } else {
                            FusionAnimatedSlider(selectedNode, "centerX", "Center X", selectedNode.centerX, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerX = v) }
                            FusionAnimatedSlider(selectedNode, "centerY", "Center Y", selectedNode.centerY, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                            FusionAnimatedSlider(selectedNode, "maskWidth", "Width", selectedNode.maskWidth, 0.05f..1f, 0.8f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(maskWidth = v) }
                            FusionAnimatedSlider(selectedNode, "maskHeight", "Height", selectedNode.maskHeight, 0.05f..1f, 0.8f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(maskHeight = v) }
                        }
                    }
                }

                FusionNodeType.CORNER_PIN -> {
                    ResolveInspectorSection(
                        title = "CornerPin [CPn]",
                        onReset = {
                            onUpdateSelectedNode(
                                selectedNode.copy(
                                    cornerTopLeftX = 0f, cornerTopLeftY = 1f,
                                    cornerTopRightX = 1f, cornerTopRightY = 1f,
                                    cornerBottomLeftX = 0f, cornerBottomLeftY = 0f,
                                    cornerBottomRightX = 1f, cornerBottomRightY = 0f
                                )
                            )
                        }
                    ) {
                        FusionAnimatedSlider(selectedNode, "cornerTopLeftX", "TL X", selectedNode.cornerTopLeftX, -0.25f..1.25f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(cornerTopLeftX = v) }
                        FusionAnimatedSlider(selectedNode, "cornerTopLeftY", "TL Y", selectedNode.cornerTopLeftY, -0.25f..1.25f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(cornerTopLeftY = v) }
                        FusionAnimatedSlider(selectedNode, "cornerTopRightX", "TR X", selectedNode.cornerTopRightX, -0.25f..1.25f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(cornerTopRightX = v) }
                        FusionAnimatedSlider(selectedNode, "cornerTopRightY", "TR Y", selectedNode.cornerTopRightY, -0.25f..1.25f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(cornerTopRightY = v) }
                        FusionAnimatedSlider(selectedNode, "cornerBottomRightX", "BR X", selectedNode.cornerBottomRightX, -0.25f..1.25f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(cornerBottomRightX = v) }
                        FusionAnimatedSlider(selectedNode, "cornerBottomRightY", "BR Y", selectedNode.cornerBottomRightY, -0.25f..1.25f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(cornerBottomRightY = v) }
                        FusionAnimatedSlider(selectedNode, "cornerBottomLeftX", "BL X", selectedNode.cornerBottomLeftX, -0.25f..1.25f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(cornerBottomLeftX = v) }
                        FusionAnimatedSlider(selectedNode, "cornerBottomLeftY", "BL Y", selectedNode.cornerBottomLeftY, -0.25f..1.25f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(cornerBottomLeftY = v) }
                    }
                }

                FusionNodeType.DVE -> {
                    ResolveInspectorSection(title = "DVE 3D Perspective Card") {
                        FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        FusionExtraParamSlider(selectedNode, "dveRotX", "Pitch X", 0f, -85f..85f, localFrame, 1, onUpdateSelectedNode)
                        FusionExtraParamSlider(selectedNode, "dveRotY", "Yaw Y", 18f, -85f..85f, localFrame, 1, onUpdateSelectedNode)
                        FusionExtraParamSlider(selectedNode, "dveZ", "Z Distance", 1f, 0.2f..4f, localFrame, 2, onUpdateSelectedNode)
                    }
                }

                FusionNodeType.GRID_WARP, FusionNodeType.DISPLACE, FusionNodeType.DUPLICATE -> {
                    ResolveInspectorSection(title = selectedNode.type.label) {
                        when (selectedNode.type) {
                            FusionNodeType.DISPLACE -> {
                                FusionExtraParamSlider(selectedNode, "refractX", "X Refraction", 0.06f, -0.4f..0.4f, localFrame, 3, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "refractY", "Y Refraction", 0.06f, -0.4f..0.4f, localFrame, 3, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "dispOffset", "Center Bias", 0.5f, 0f..1f, localFrame, 2, onUpdateSelectedNode)
                            }
                            FusionNodeType.DUPLICATE -> {
                                FusionExtraParamSlider(selectedNode, "copies", "Copies", 4f, 1f..20f, localFrame, 0, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "gainNest", "Blend Decay", 0.85f, 0.1f..1.1f, localFrame, 2, onUpdateSelectedNode)
                                FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                            }
                            else -> {
                                FusionExtraParamSlider(selectedNode, "warpX", "Warp X", 0.08f, -0.4f..0.4f, localFrame, 3, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "warpY", "Warp Y", 0.04f, -0.4f..0.4f, localFrame, 3, onUpdateSelectedNode)
                                FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                            }
                        }
                    }
                }

                FusionNodeType.BLUR, FusionNodeType.DIRECTIONAL_BLUR, FusionNodeType.DEFOCUS, FusionNodeType.SHARPEN -> {
                    ResolveInspectorSection(title = if (subTool == 1 && selectedNode.type == FusionNodeType.SHARPEN) "UnsharpMask" else selectedNode.type.label) {
                        FusionAnimatedSlider(selectedNode, "blurSize", "Radius / Len", selectedNode.blurSize, 0f..36f, 5f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(blurSize = v) }
                        if (selectedNode.type == FusionNodeType.DIRECTIONAL_BLUR) {
                            FusionAnimatedSlider(selectedNode, "angle", "Motion Angle", selectedNode.angle, -180f..180f, 0f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(angle = v) }
                        }
                        if (selectedNode.type == FusionNodeType.DEFOCUS || selectedNode.type == FusionNodeType.SHARPEN) {
                            FusionAnimatedSlider(selectedNode, "glowStrength", if (selectedNode.type == FusionNodeType.DEFOCUS) "Bokeh Bloom" else "Amount", selectedNode.glowStrength, 0f..3f, 0.6f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(glowStrength = v) }
                        }
                        if (selectedNode.type == FusionNodeType.SHARPEN) {
                            FusionExtraParamSlider(selectedNode, "threshold", "Threshold", 0.02f, 0f..0.25f, localFrame, 3, onUpdateSelectedNode)
                        }
                    }
                }

                FusionNodeType.GLOW, FusionNodeType.SOFT_GLOW, FusionNodeType.SHADOW, FusionNodeType.VIGNETTE, FusionNodeType.FILM_GRAIN, FusionNodeType.TRAILS -> {
                    val secLabel = if (selectedNode.type == FusionNodeType.GLOW && subTool == 1) "LightRays" else selectedNode.type.label
                    ResolveInspectorSection(title = secLabel) {
                        FusionAnimatedSlider(selectedNode, "glowStrength", "Strength", selectedNode.glowStrength, 0f..2.5f, 0.6f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(glowStrength = v) }
                        FusionAnimatedSlider(selectedNode, "blurSize", "Size / Softness", selectedNode.blurSize, 0f..36f, 5f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(blurSize = v) }
                        if (selectedNode.type in setOf(FusionNodeType.SHADOW, FusionNodeType.VIGNETTE, FusionNodeType.TRAILS) || subTool == 1) {
                            FusionAnimatedSlider(selectedNode, "centerX", "Center X", selectedNode.centerX, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerX = v) }
                            FusionAnimatedSlider(selectedNode, "centerY", "Center Y", selectedNode.centerY, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                        }
                        if (selectedNode.type in setOf(FusionNodeType.GLOW, FusionNodeType.SOFT_GLOW, FusionNodeType.SHADOW)) {
                            FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        }
                    }
                }

                FusionNodeType.DELTA_KEYER, FusionNodeType.CHROMA_KEYER, FusionNodeType.ULTRA_KEYER, FusionNodeType.LUMA_KEYER, FusionNodeType.MATTE_CONTROL -> {
                    ResolveInspectorSection(title = selectedNode.type.label) {
                        if (selectedNode.type == FusionNodeType.LUMA_KEYER) {
                            FusionExtraParamSlider(selectedNode, "lumaLow", "Low Clip", 0.15f, 0f..0.95f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "lumaHigh", "High Clip", 0.85f, 0.05f..1f, localFrame, 2, onUpdateSelectedNode)
                            FusionCheckboxRow("Invert Luma Matte", selectedNode.maskInvert) { onUpdateSelectedNode(selectedNode.copy(maskInvert = it)) }
                        } else if (selectedNode.type == FusionNodeType.MATTE_CONTROL) {
                            FusionExtraParamSlider(selectedNode, "erodeDilate", "Contract/Expand", 0f, -0.8f..0.8f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "cleanBlack", "Clean Black", 0f, 0f..0.8f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "cleanWhite", "Clean White", 1f, 0.2f..1f, localFrame, 2, onUpdateSelectedNode)
                            FusionAnimatedSlider(selectedNode, "keySoftness", "Blur Matte", selectedNode.keySoftness, 0f..0.6f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(keySoftness = v) }
                            FusionAnimatedSlider(selectedNode, "keySpillSuppression", "Spill Suppress", selectedNode.keySpillSuppression, 0f..1f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(keySpillSuppression = v) }
                            FusionCheckboxRow("Invert Matte", selectedNode.maskInvert) { onUpdateSelectedNode(selectedNode.copy(maskInvert = it)) }
                            FusionCheckboxRow("Post-Multiply RGB", selectedNode.preDividePostMultiply) { onUpdateSelectedNode(selectedNode.copy(preDividePostMultiply = it)) }
                        } else {
                            val swatchColor = Color(
                                red = selectedNode.keyColorR.coerceIn(0f, 1f),
                                green = selectedNode.keyColorG.coerceIn(0f, 1f),
                                blue = selectedNode.keyColorB.coerceIn(0f, 1f),
                                alpha = 1f
                            )
                            val probeColor = Color(
                                red = ((probeArgb ushr 16) and 0xFF) / 255f,
                                green = ((probeArgb ushr 8) and 0xFF) / 255f,
                                blue = (probeArgb and 0xFF) / 255f,
                                alpha = 1f
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(swatchColor)
                                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                )
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(probeColor)
                                        .border(0.5.dp, ResolveColors.SubtleBorder, CircleShape)
                                )
                                ResolvePillButton(
                                    text = "Pick Screen Color (Probe)",
                                    onClick = {
                                        val pr = ((probeArgb ushr 16) and 0xFF) / 255f
                                        val pg = ((probeArgb ushr 8) and 0xFF) / 255f
                                        val pb = (probeArgb and 0xFF) / 255f
                                        onUpdateSelectedNode(
                                            selectedNode.copy(
                                                keyColorR = pr,
                                                keyColorG = pg,
                                                keyColorB = pb
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            FusionAnimatedSlider(selectedNode, "keyColorR", "Screen Red", selectedNode.keyColorR, 0f..1f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(keyColorR = v) }
                            FusionAnimatedSlider(selectedNode, "keyColorG", "Screen Green", selectedNode.keyColorG, 0f..1f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(keyColorG = v) }
                            FusionAnimatedSlider(selectedNode, "keyColorB", "Screen Blue", selectedNode.keyColorB, 0f..1f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(keyColorB = v) }
                            FusionExtraParamSlider(selectedNode, "keyGain", "Key Gain", 1.25f, 0.3f..6f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "keyBalance", "Balance", 0.5f, 0f..1f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "cleanBlack", "Clean Black", 0.08f, 0f..0.8f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "cleanWhite", "Clean White", 0.92f, 0.2f..1f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "matteErode", "Erode / Dilate", 0f, -5f..5f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "matteBlur", "Matte Blur", 0f, 0f..16f, localFrame, 1, onUpdateSelectedNode)
                            FusionAnimatedSlider(selectedNode, "keySoftness", "Softness", selectedNode.keySoftness, 0f..0.5f, 0.1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(keySoftness = v) }
                            FusionAnimatedSlider(selectedNode, "keySpillSuppression", "Spill Suppress", selectedNode.keySpillSuppression, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(keySpillSuppression = v) }
                        }
                    }
                }

                FusionNodeType.RECTANGLE_MASK, FusionNodeType.ELLIPSE_MASK, FusionNodeType.POLYGON_MASK,
                FusionNodeType.BSPLINE_MASK, FusionNodeType.BITMAP_MASK -> {
                    ResolveInspectorSection(title = "${selectedNode.type.label} Controls") {
                        if (selectedNode.type == FusionNodeType.BITMAP_MASK) {
                            val chs = listOf("Alpha", "Luminance", "Red", "Green", "Blue")
                            val cur = (selectedNode.extraParams["bitmapChannel"] ?: 0f).roundToInt().coerceIn(0, 4)
                            FusionDropdownSelector("Channel", chs[cur], chs) { ch ->
                                val m = selectedNode.extraParams.toMutableMap()
                                m["bitmapChannel"] = chs.indexOf(ch).toFloat()
                                onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                            }
                            FusionExtraParamSlider(selectedNode, "clipLow", "Low", 0f, 0f..0.95f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "clipHigh", "High", 1f, 0.05f..1f, localFrame, 2, onUpdateSelectedNode)
                        } else {
                            FusionDropdownSelector("Paint Mode", selectedNode.maskPaintMode, FUSION_MASK_PAINT_MODES) {
                                onUpdateSelectedNode(selectedNode.copy(maskPaintMode = it))
                            }
                            FusionAnimatedSlider(selectedNode, "centerX", "Center X", selectedNode.centerX, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerX = v) }
                            FusionAnimatedSlider(selectedNode, "centerY", "Center Y", selectedNode.centerY, 0f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                            if (selectedNode.type == FusionNodeType.RECTANGLE_MASK || selectedNode.type == FusionNodeType.ELLIPSE_MASK) {
                                FusionAnimatedSlider(selectedNode, "maskWidth", "Width", selectedNode.maskWidth, 0.02f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(maskWidth = v) }
                                FusionAnimatedSlider(selectedNode, "maskHeight", "Height", selectedNode.maskHeight, 0.02f..1f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(maskHeight = v) }
                                if (selectedNode.type == FusionNodeType.RECTANGLE_MASK) {
                                    FusionAnimatedSlider(selectedNode, "maskCornerRadius", "Corner Rad", selectedNode.maskCornerRadius, 0f..1f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(maskCornerRadius = v) }
                                }
                            } else {
                                FusionAnimatedSlider(selectedNode, "size", "Scale", selectedNode.size, 0.1f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(size = v) }
                                ResolvePillButton(
                                    text = "Reset Control Vertices (6 pts)",
                                    onClick = { onUpdateSelectedNode(selectedNode.copy(polygonVertices = FusionFlowEngine.defaultPolygonVertices())) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            FusionAnimatedSlider(selectedNode, "angle", "Angle", selectedNode.angle, -180f..180f, 0f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(angle = v) }
                            FusionAnimatedSlider(selectedNode, "maskBorderWidth", "Border Width", selectedNode.maskBorderWidth, -0.2f..0.2f, 0f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(maskBorderWidth = v) }
                            FusionCheckboxRow("Solid Fill", selectedNode.maskSolid) { onUpdateSelectedNode(selectedNode.copy(maskSolid = it)) }
                        }
                        FusionAnimatedSlider(selectedNode, "maskSoftEdge", "Soft Edge", selectedNode.maskSoftEdge, 0f..0.25f, 0.02f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(maskSoftEdge = v) }
                        FusionCheckboxRow("Invert Mask", selectedNode.maskInvert) { onUpdateSelectedNode(selectedNode.copy(maskInvert = it)) }
                    }
                }

                FusionNodeType.TRACKER, FusionNodeType.PLANAR_TRACKER -> {
                    ResolveInspectorSection(title = selectedNode.type.label) {
                        val ops = listOf("Match Move FG over BG", "Match Move FG Only", "Stabilize BG")
                        val cur = (selectedNode.extraParams["trackerOp"] ?: 0f).roundToInt().coerceIn(0, 2)
                        FusionDropdownSelector("Operation", ops[cur], ops) { ch ->
                            val m = selectedNode.extraParams.toMutableMap()
                            m["trackerOp"] = ops.indexOf(ch).toFloat()
                            onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                        }
                        FusionAnimatedSlider(selectedNode, "centerX", "Track X", selectedNode.centerX, 0f..1f, 0.5f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(centerX = v) }
                        FusionAnimatedSlider(selectedNode, "centerY", "Track Y", selectedNode.centerY, 0f..1f, 0.5f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                        if (selectedNode.type == FusionNodeType.PLANAR_TRACKER) {
                            FusionAnimatedSlider(selectedNode, "cornerTopLeftX", "TL X", selectedNode.cornerTopLeftX, -0.25f..1.25f, 0.2f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(cornerTopLeftX = v) }
                            FusionAnimatedSlider(selectedNode, "cornerTopLeftY", "TL Y", selectedNode.cornerTopLeftY, -0.25f..1.25f, 0.8f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(cornerTopLeftY = v) }
                            FusionAnimatedSlider(selectedNode, "cornerTopRightX", "TR X", selectedNode.cornerTopRightX, -0.25f..1.25f, 0.8f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(cornerTopRightX = v) }
                            FusionAnimatedSlider(selectedNode, "cornerTopRightY", "TR Y", selectedNode.cornerTopRightY, -0.25f..1.25f, 0.8f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(cornerTopRightY = v) }
                            FusionAnimatedSlider(selectedNode, "cornerBottomRightX", "BR X", selectedNode.cornerBottomRightX, -0.25f..1.25f, 0.8f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(cornerBottomRightX = v) }
                            FusionAnimatedSlider(selectedNode, "cornerBottomRightY", "BR Y", selectedNode.cornerBottomRightY, -0.25f..1.25f, 0.2f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(cornerBottomRightY = v) }
                            FusionAnimatedSlider(selectedNode, "cornerBottomLeftX", "BL X", selectedNode.cornerBottomLeftX, -0.25f..1.25f, 0.2f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(cornerBottomLeftX = v) }
                            FusionAnimatedSlider(selectedNode, "cornerBottomLeftY", "BL Y", selectedNode.cornerBottomLeftY, -0.25f..1.25f, 0.2f, localFrame, 3, onUpdateSelectedNode) { n, v -> n.copy(cornerBottomLeftY = v) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ResolvePillButton("<< Track Rev", { onRunTracker(false) }, Modifier.weight(1f))
                            ResolvePillButton("Track Fwd >>", { onRunTracker(true) }, Modifier.weight(1f), isPrimaryAccent = true)
                        }
                    }
                }

                FusionNodeType.TIME_SPEED, FusionNodeType.TIME_STRETCHER -> {
                    ResolveInspectorSection(title = selectedNode.type.label) {
                        if (selectedNode.type == FusionNodeType.TIME_SPEED) {
                            FusionAnimatedSlider(selectedNode, "speedFactor", "Speed", selectedNode.speedFactor, 0.1f..4f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(speedFactor = v) }
                            FusionExtraParamSlider(selectedNode, "timeDelay", "Delay (Frames)", 0f, -60f..60f, localFrame, 1, onUpdateSelectedNode)
                        } else {
                            FusionExtraParamSlider(
                                node = selectedNode,
                                key = "sourceTime",
                                label = "Source Time",
                                defaultVal = localFrame.toFloat(),
                                range = 0f..clipDuration.coerceAtLeast(1L).toFloat(),
                                localFrame = localFrame,
                                decimals = 1,
                                onUpdateNode = onUpdateSelectedNode
                            )
                            FusionAnimatedSlider(selectedNode, "speedFactor", "Speed", selectedNode.speedFactor, 0.1f..4f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(speedFactor = v) }
                        }
                        FusionCheckboxRow("Frame Motion Blur", selectedNode.motionBlur) { onUpdateSelectedNode(selectedNode.copy(motionBlur = it)) }
                    }
                }

                FusionNodeType.GROUP_MACRO -> {
                    ResolveInspectorSection(title = "${selectedNode.name} (Macro / Group)") {
                        Text(
                            text = rStr(
                                "Sub-Graph: ${selectedNode.macroSubNodes.size} node(s), ${selectedNode.macroExposedInputs.size} exposed input(s)",
                                "サブグラフ: ${selectedNode.macroSubNodes.size} ノード, ${selectedNode.macroExposedInputs.size} 公開パラメータ"
                            ),
                            fontSize = 10.sp,
                            color = ResolveColors.TextSecondary
                        )
                        selectedNode.macroExposedInputs.forEach { exp ->
                            if (exp.sourceParamKey.equals("styledText", ignoreCase = true)) {
                                Text(exp.label, fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                ResolveTextField(
                                    value = selectedNode.styledText,
                                    onValueChange = { onUpdateSelectedNode(selectedNode.copy(styledText = it)) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                val defNum = exp.defaultValue.toFloatOrNull() ?: 1f
                                FusionExtraParamSlider(
                                    node = selectedNode,
                                    key = exp.inputId,
                                    label = exp.label,
                                    defaultVal = defNum,
                                    range = exp.minVal..max(exp.minVal + 0.01f, exp.maxVal),
                                    localFrame = localFrame,
                                    decimals = 2,
                                    onUpdateNode = onUpdateSelectedNode
                                )
                            }
                        }
                        if (selectedNode.macroExposedInputs.isEmpty()) {
                            FusionAnimatedSlider(selectedNode, "ccBrightness", "Brightness", selectedNode.ccBrightness, -0.5f..0.5f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccBrightness = v) }
                            FusionAnimatedSlider(selectedNode, "ccContrast", "Contrast", selectedNode.ccContrast, 0f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccContrast = v) }
                            FusionAnimatedSlider(selectedNode, "ccSaturation", "Saturation", selectedNode.ccSaturation, 0f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(ccSaturation = v) }
                        }
                        Spacer(Modifier.height(4.dp))
                        ResolvePillButton(
                            text = rStr("Create / Edit Macro...", "マクロを作成 / 編集..."),
                            onClick = onOpenCreateMacro,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                FusionNodeType.OPEN_PBR -> {
                    ResolveInspectorSection(title = "OpenPBR Surface Shader") {
                        FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        FusionAnimatedSlider(selectedNode, "glowStrength", "Roughness", selectedNode.glowStrength, 0.04f..1f, 0.35f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(glowStrength = v) }
                        FusionAnimatedSlider(selectedNode, "mergeBurnIn", "Metallic", selectedNode.mergeBurnIn, 0f..1f, 0f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(mergeBurnIn = v) }
                    }
                }

                FusionNodeType.SHAPE_3D, FusionNodeType.IMAGE_PLANE_3D, FusionNodeType.MERGE_3D,
                FusionNodeType.CAMERA_3D, FusionNodeType.POINT_LIGHT_3D, FusionNodeType.RENDERER_3D -> {
                    ResolveInspectorSection(title = if (subTool == 10) "Text3D Extrusion" else selectedNode.type.label) {
                        if (selectedNode.type == FusionNodeType.SHAPE_3D && subTool == 10) {
                            ResolveTextField(
                                value = selectedNode.styledText,
                                onValueChange = { onUpdateSelectedNode(selectedNode.copy(styledText = it)) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else if (selectedNode.type == FusionNodeType.SHAPE_3D) {
                            val shapes = listOf("Sphere", "Cube", "Cylinder", "Torus", "Plane")
                            val cur = (selectedNode.extraParams["shapeType"] ?: 0f).roundToInt().coerceIn(0, 4)
                            FusionDropdownSelector("Shape", shapes[cur], shapes) { ch ->
                                val m = selectedNode.extraParams.toMutableMap()
                                m["shapeType"] = shapes.indexOf(ch).toFloat()
                                onUpdateSelectedNode(selectedNode.copy(extraParams = m))
                            }
                        }
                        if (selectedNode.type == FusionNodeType.CAMERA_3D) {
                            FusionExtraParamSlider(selectedNode, "camFov", "Angle of View", 45f, 15f..110f, localFrame, 1, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "camZ", "Camera Z", 3.2f, 0.8f..10f, localFrame, 2, onUpdateSelectedNode)
                        } else if (selectedNode.type != FusionNodeType.RENDERER_3D && selectedNode.type != FusionNodeType.MERGE_3D) {
                            FusionAnimatedSlider(selectedNode, "centerX", "Translate X", selectedNode.centerX, -0.5f..1.5f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerX = v) }
                            FusionAnimatedSlider(selectedNode, "centerY", "Translate Y", selectedNode.centerY, -0.5f..1.5f, 0.5f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                            FusionExtraParamSlider(selectedNode, "posZ", "Translate Z", 0f, -4f..4f, localFrame, 2, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "rotX", "Rotate X", 18f, -180f..180f, localFrame, 1, onUpdateSelectedNode)
                            FusionExtraParamSlider(selectedNode, "rotY", "Rotate Y", 25f, -180f..180f, localFrame, 1, onUpdateSelectedNode)
                            FusionAnimatedSlider(selectedNode, "size", "Scale", selectedNode.size, 0.1f..3f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(size = v) }
                            FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                        }
                    }
                }

                FusionNodeType.P_EMITTER, FusionNodeType.P_DIRECTIONAL_FORCE, FusionNodeType.P_TURBULENCE, FusionNodeType.P_RENDER -> {
                    ResolveInspectorSection(title = selectedNode.type.label) {
                        when (selectedNode.type) {
                            FusionNodeType.P_EMITTER -> {
                                FusionExtraParamSlider(selectedNode, "pRate", "Number / Fr", 18f, 2f..36f, localFrame, 0, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "pLife", "Lifespan", 60f, 10f..180f, localFrame, 0, onUpdateSelectedNode)
                                FusionExtraParamSlider(selectedNode, "pVel", "Velocity", 0.012f, 0f..0.04f, localFrame, 3, onUpdateSelectedNode)
                                FusionTransformSliders(selectedNode, localFrame, onUpdateSelectedNode)
                                FusionRgbaSliders(selectedNode, localFrame, onUpdateSelectedNode)
                            }
                            FusionNodeType.P_DIRECTIONAL_FORCE -> {
                                FusionExtraParamSlider(selectedNode, "pForce", "Strength", 0.00045f, 0f..0.003f, localFrame, 4, onUpdateSelectedNode)
                                FusionAnimatedSlider(selectedNode, "angle", "Direction", selectedNode.angle, -180f..180f, -90f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(angle = v) }
                            }
                            FusionNodeType.P_TURBULENCE -> {
                                if (subTool == 20) {
                                    FusionAnimatedSlider(selectedNode, "centerY", "Floor Y", selectedNode.centerY, 0.02f..0.9f, 0.18f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(centerY = v) }
                                    FusionExtraParamSlider(selectedNode, "pRestitution", "Elasticity", 0.72f, 0f..1f, localFrame, 2, onUpdateSelectedNode)
                                } else if (subTool == 21) {
                                    FusionExtraParamSlider(selectedNode, "pKillRadius", "Kill Radius", 0.45f, 0.05f..1f, localFrame, 2, onUpdateSelectedNode)
                                } else {
                                    FusionExtraParamSlider(selectedNode, "pTurb", "Strength", 0.0035f, 0f..0.02f, localFrame, 4, onUpdateSelectedNode)
                                    FusionAnimatedSlider(selectedNode, "noiseDetail", "Density", selectedNode.noiseDetail, 1f..8f, 4f, localFrame, 1, onUpdateSelectedNode) { n, v -> n.copy(noiseDetail = v) }
                                }
                            }
                            else -> {
                                Text("Renders simulated upstream particles to 2D float32 RGBA.", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                            }
                        }
                    }
                }
            }

            // Common Settings ("Gear" tab on every VFX node)
            ResolveInspectorSection(
                title = "Common Settings",
                initiallyExpanded = true,
                onReset = { onUpdateSelectedNode(selectedNode.copy(blend = 1f, multiplyByMask = true, applyMaskInverted = false)) }
            ) {
                FusionAnimatedSlider(selectedNode, "blend", "Blend", selectedNode.blend, 0f..1f, 1f, localFrame, 2, onUpdateSelectedNode) { n, v -> n.copy(blend = v) }
                FusionCheckboxRow("Multiply by Mask", selectedNode.multiplyByMask) {
                    onUpdateSelectedNode(selectedNode.copy(multiplyByMask = it))
                }
                FusionCheckboxRow("Apply Mask Inverted", selectedNode.applyMaskInverted) {
                    onUpdateSelectedNode(selectedNode.copy(applyMaskInverted = it))
                }
                FusionCheckboxRow("Motion Blur", selectedNode.motionBlur) {
                    onUpdateSelectedNode(selectedNode.copy(motionBlur = it))
                }
            }
        }
    }
    }
}

/**
 * Bottom status strip reporting normalized/pixel cursor coordinates and live sampled RGBA values.
 * 日本語: ビューア上の正規化座標／ピクセル座標およびサンプルRGBA値をリアルタイム表示する下部テレメトリバー。
 */
@Composable
internal fun FusionTelemetryFooter(
    normX: Float,
    normY: Float,
    projW: Int,
    projH: Int,
    argb: Int,
    nodeCount: Int
) {
    val safeNormX = normX.takeIf { it.isFinite() } ?: 0.5f
    val safeNormY = normY.takeIf { it.isFinite() } ?: 0.5f
    val rawPxX = safeNormX * projW.coerceAtLeast(1)
    val rawPxY = safeNormY * projH.coerceAtLeast(1)
    val pxX = if (rawPxX.isFinite()) rawPxX.roundToInt() else 0
    val pxY = if (rawPxY.isFinite()) rawPxY.roundToInt() else 0
    val rf = ((argb ushr 16) and 0xFF) / 255f
    val gf = ((argb ushr 8) and 0xFF) / 255f
    val bf = (argb and 0xFF) / 255f
    val af = ((argb ushr 24) and 0xFF) / 255f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(20.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "Position  X ${"%.5f".format(safeNormX)}   $pxX   Y ${"%.5f".format(safeNormY)}   $pxY     Color  R ${"%.5f".format(rf)}   G ${"%.5f".format(gf)}   B ${"%.5f".format(bf)}   A ${"%.1f".format(af)}",
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            color = ResolveColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "${(12 + nodeCount * 2).coerceAtMost(85)}% - ${2180 + nodeCount * 34} MB",
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            color = ResolveColors.TextMuted
        )
    }
}

