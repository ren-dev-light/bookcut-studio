/**
 * BookCut Studio — Rich Broadcast Typography, Multi-Element Japanese Telop, OGraf Schema & Transition Controls
 * (`ResolveNleTypographyAndOgrafSections.kt`).
 *
 * Provides specialized Inspector sub-panels and reusable UI widgets:
 * - [TelopColorPaletteAndHexPicker]: Swatch strip + `#RRGGBB` hex input for broadcast telop colors.
 * - [RichTitleTypographySection]: Multi-layer Japanese Telop (`Element 1..5` stacked strokes, drop shadow,
 *   background plate, vertical `Tategaki` toggle, kerning/line-height, and one-click broadcast telop presets).
 * - [OgrafInspectorSections]: Dynamic JSON-Schema UI generator for HTML5/Canvas/Lottie OGraf templates.
 * - [TypographyStyleControlsBlock] & [TransitionSpecControlsBlock]: Shared subtitle/title styling and
 *   transition duration/alignment/ease/Dip-to-Color editors.
 * - [ResolveMultilineTitleTextField], [SmallToggleChip], [InspectorDropdownRow], [MetadataKvLine].
 *
 * 【日本語概要】
 * BookCut Studio — リッチタイトル組版・5層日本語テロップ・OGrafスキーマUI＆トランジション詳細制御
 * (`ResolveNleTypographyAndOgrafSections.kt`)。
 * - [TelopColorPaletteAndHexPicker]：放送用テロップカラースウォッチ＋`#RRGGBB` 16進カラーコード入力。
 * - [RichTitleTypographySection]：最大5エレメント重ね合わせの日本語テロップ組版（多重縁取り・ドロップシャドウ・背景座布団・縦書き切替・字間／行間・放送用プリセット）。
 * - [OgrafInspectorSections]：OGraf（HTML5/Canvas/Lottie）マニフェストのJSONスキーマから動的にインスペクタUIを生成。
 * - [TypographyStyleControlsBlock]・[TransitionSpecControlsBlock] および共通インスペクタUI部品群を提供します。
 */

package io.github.bookcut.studio.ui.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun formatRgbHex(colorHex: Long): String =
    String.format(Locale.US, "#%06X", (colorHex and 0xFFFFFFL).toInt())

internal fun parseRgbHexOrNull(raw: String): Long? {
    val clean = raw.trim().removePrefix("#")
    if (clean.length != 6 && clean.length != 8) return null
    val parsed = clean.toLongOrNull(16) ?: return null
    return if (clean.length == 6) (0xFF000000L or parsed) else parsed
}

/**
 * Color swatch selector paired with a validated `#RRGGBB` hex text field for Title and Telop styling.
 *
 * 【日本語】カラースウォッチ選択と `#RRGGBB` 16進コード直接入力を組み合わせたテロップ用カラーピッカー。
 */
@Composable
internal fun TelopColorPaletteAndHexPicker(
    label: String,
    colorHex: Long,
    onSelectColorHex: (Long) -> Unit
) {
    var hexDraft by remember(colorHex) { mutableStateOf(formatRgbHex(colorHex)) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, fontSize = 10.sp, color = ResolveColors.TextSecondary)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color((0xFF000000L or (colorHex and 0xFFFFFFL)).toInt()))
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                )
                ResolveTextField(
                    value = hexDraft,
                    onValueChange = { next ->
                        hexDraft = next
                        parseRgbHexOrNull(next)?.let(onSelectColorHex)
                    },
                    placeholder = "#FFFFFF",
                    monospace = true,
                    modifier = Modifier.width(86.dp)
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            JAPANESE_TELOP_COLOR_PALETTE.forEach { swatch ->
                val active = (colorHex and 0xFFFFFFL) == (swatch.hex and 0xFFFFFFL)
                Box(
                    modifier = Modifier
                        .size(17.dp)
                        .clip(CircleShape)
                        .background(swatch.color)
                        .border(
                            width = if (active) 2.dp else 0.5.dp,
                            color = if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                            shape = CircleShape
                        )
                        .clickable {
                            hexDraft = formatRgbHex(swatch.hex)
                            onSelectColorHex(swatch.hex)
                        }
                )
            }
        }
    }
}

/**
 * Full broadcast title & multi-layer Japanese Telop (`Element 1..5`) typography inspector supporting
 * dual-outline strokes, drop shadows, background plates, vertical writing (`縦書き`), and presets.
 *
 * 【日本語】多重縁取り・シャドウ・背景プレート・縦書き・放送プリセットを備えたリッチタイトル／日本語5層テロップ組版セクション。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RichTitleTypographySection(
    styleProps: TimelineClipProperties,
    defaultSize: Float,
    onSaveTelopToPowerBins: () -> Unit,
    onMutate: ((TimelineClipProperties) -> TimelineClipProperties) -> Unit
) {
    var activeSubTab by remember { mutableStateOf("Text") } // "Text" | "Layout" | "Shading"
    var activeElement by remember { mutableIntStateOf(1) } // 1..5

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                "Text" to rStr("Text", "テキスト"),
                "Layout" to rStr("Layout", "レイアウト"),
                "Shading" to rStr("Shading", "シェーディング")
            ).forEach { (tabId, tabLabel) ->
                val selected = activeSubTab == tabId
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (selected) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                        .border(
                            0.5.dp,
                            if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                            RoundedCornerShape(3.dp)
                        )
                        .clickable { activeSubTab = tabId }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tabLabel,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }

    ResolvePillButton(
        text = rStr("Save Telop to Power Bins", "テロップをパワービンに保存"),
        height = 23.dp,
        modifier = Modifier.fillMaxWidth(),
        onClick = onSaveTelopToPowerBins
    )

    when (activeSubTab) {
        "Text" -> {
            Text(rStr("Text Content (Multi-line)", "テキスト内容 (複数行)"), fontSize = 10.sp, color = ResolveColors.TextSecondary)
            ResolveMultilineTitleTextField(
                value = styleProps.textContent,
                onValueChange = { txt -> onMutate { it.copy(textContent = txt) } },
                placeholder = rStr("Enter multi-line title or telop...", "タイトル・テロップを入力...")
            )
            InspectorDropdownRow(
                label = rStr("Font Family", "フォント"),
                selectedLabel = styleProps.fontFamily,
                options = TITLE_FONT_FAMILIES,
                onSelectIndex = { idx ->
                    val chosen = TITLE_FONT_FAMILIES.getOrElse(idx) { "Sans-Serif" }
                    onMutate { it.copy(fontFamily = chosen) }
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    InspectorDropdownRow(
                        label = rStr("Font Face", "スタイル"),
                        selectedLabel = styleProps.fontWeight,
                        options = TITLE_FONT_WEIGHTS,
                        onSelectIndex = { idx ->
                            val chosen = TITLE_FONT_WEIGHTS.getOrElse(idx) { "Regular" }
                            onMutate { it.copy(fontWeight = chosen) }
                        }
                    )
                }
                SmallToggleChip(
                    label = "Italic",
                    active = styleProps.fontItalic,
                    onClick = { onMutate { it.copy(fontItalic = !it.fontItalic) } }
                )
            }
            ResolveParameterSlider(
                label = rStr("Size", "サイズ"),
                value = styleProps.fontSize,
                valueRange = 16f..180f,
                onValueChange = { v -> onMutate { it.copy(fontSize = v) } },
                defaultValue = defaultSize,
                decimals = 0
            )
            ResolveParameterSlider(
                label = rStr("Tracking", "トラッキング"),
                value = styleProps.textTracking,
                valueRange = -10f..50f,
                onValueChange = { v -> onMutate { it.copy(textTracking = v) } },
                defaultValue = 0f,
                decimals = 1
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(rStr("Alignment", "行揃え"), fontSize = 10.sp, color = ResolveColors.TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Left", "Center", "Right").forEach { alignOpt ->
                        SmallToggleChip(
                            label = alignOpt,
                            active = styleProps.textAlignment.equals(alignOpt, ignoreCase = true),
                            onClick = { onMutate { it.copy(textAlignment = alignOpt) } }
                        )
                    }
                }
            }
        }

        "Layout" -> {
            ResolveParameterSlider(
                label = "Center X",
                value = styleProps.positionX,
                valueRange = -1920f..1920f,
                onValueChange = { v -> onMutate { it.copy(positionX = v) } },
                defaultValue = 0f,
                decimals = 1
            )
            ResolveParameterSlider(
                label = "Center Y",
                value = styleProps.positionY,
                valueRange = -1080f..1080f,
                onValueChange = { v -> onMutate { it.copy(positionY = v) } },
                defaultValue = 0f,
                decimals = 1
            )
            ResolveParameterSlider(
                label = "Size / Zoom",
                value = styleProps.zoomX,
                valueRange = 0.2f..4.0f,
                onValueChange = { v -> onMutate { it.copy(zoomX = v, zoomY = v) } },
                defaultValue = 1.0f,
                decimals = 2
            )
            ResolveParameterSlider(
                label = "Z Rotation",
                value = styleProps.rotationAngle,
                valueRange = -180f..180f,
                onValueChange = { v -> onMutate { it.copy(rotationAngle = v) } },
                defaultValue = 0f,
                decimals = 1
            )
        }

        "Shading" -> {
            Text(
                text = rStr("Select Element", "シェーディング要素を選択"),
                fontSize = 10.sp,
                color = ResolveColors.TextSecondary
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val elements = listOf(
                    1 to rStr("1 Fill", "1 塗り"),
                    2 to rStr("2 Outline", "2 縁取り"),
                    3 to rStr("3 Shadow", "3 ドロップシャドウ"),
                    4 to rStr("4 Background", "4 背景・座布団"),
                    5 to rStr("5 Outer Border", "5 二重縁取り")
                )
                elements.forEach { (elIdx, elLabel) ->
                    SmallToggleChip(
                        label = elLabel,
                        active = activeElement == elIdx,
                        onClick = { activeElement = elIdx }
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            when (activeElement) {
                1 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(rStr("Element 1: Fill", "要素 1: 塗り"), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                        SmallToggleChip(
                            label = if (styleProps.textFillEnabled) rStr("Enabled", "有効") else rStr("Disabled", "無効"),
                            active = styleProps.textFillEnabled,
                            onClick = { onMutate { it.copy(textFillEnabled = !it.textFillEnabled) } }
                        )
                    }
                    TelopColorPaletteAndHexPicker(
                        label = rStr("Fill Color", "塗りの色"),
                        colorHex = styleProps.textColorHex,
                        onSelectColorHex = { hex -> onMutate { it.copy(textColorHex = hex, textFillEnabled = true) } }
                    )
                    ResolveParameterSlider(
                        label = rStr("Opacity", "不透明度"),
                        value = styleProps.textFillOpacity,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onMutate { it.copy(textFillOpacity = v.coerceIn(0f, 1f)) } },
                        defaultValue = 1f,
                        decimals = 2
                    )
                }

                2 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(rStr("Element 2: Outline", "要素 2: 縁取り"), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                        SmallToggleChip(
                            label = if (styleProps.textStrokeEnabled && styleProps.textStrokeWidth > 0.05f) rStr("Enabled", "有効") else rStr("Disabled", "無効"),
                            active = styleProps.textStrokeEnabled && styleProps.textStrokeWidth > 0.05f,
                            onClick = {
                                onMutate {
                                    val turnOn = !(it.textStrokeEnabled && it.textStrokeWidth > 0.05f)
                                    it.copy(
                                        textStrokeEnabled = turnOn,
                                        textStrokeWidth = if (turnOn && it.textStrokeWidth <= 0.05f) 6f else it.textStrokeWidth
                                    )
                                }
                            }
                        )
                    }
                    TelopColorPaletteAndHexPicker(
                        label = rStr("Outline Color", "縁取りの色"),
                        colorHex = styleProps.textStrokeColorHex,
                        onSelectColorHex = { hex -> onMutate { it.copy(textStrokeColorHex = hex, textStrokeEnabled = true) } }
                    )
                    ResolveParameterSlider(
                        label = rStr("Thickness", "太さ"),
                        value = styleProps.textStrokeWidth,
                        valueRange = 0f..24f,
                        onValueChange = { v -> onMutate { it.copy(textStrokeWidth = v.coerceIn(0f, 24f), textStrokeEnabled = v > 0.05f) } },
                        defaultValue = 0f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = rStr("Opacity", "不透明度"),
                        value = styleProps.textStrokeOpacity,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onMutate { it.copy(textStrokeOpacity = v.coerceIn(0f, 1f)) } },
                        defaultValue = 1f,
                        decimals = 2
                    )
                    ResolveParameterSlider(
                        label = rStr("Softness", "ソフトネス"),
                        value = styleProps.textStrokeSoftness,
                        valueRange = 0f..20f,
                        onValueChange = { v -> onMutate { it.copy(textStrokeSoftness = v.coerceIn(0f, 20f)) } },
                        defaultValue = 0f,
                        decimals = 1
                    )
                }

                3 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(rStr("Element 3: Drop Shadow", "要素 3: ドロップシャドウ"), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                        SmallToggleChip(
                            label = if (styleProps.textDropShadow) rStr("Enabled", "有効") else rStr("Disabled", "無効"),
                            active = styleProps.textDropShadow,
                            onClick = { onMutate { it.copy(textDropShadow = !it.textDropShadow) } }
                        )
                    }
                    TelopColorPaletteAndHexPicker(
                        label = rStr("Shadow Color", "影の色"),
                        colorHex = styleProps.textShadowColorHex,
                        onSelectColorHex = { hex -> onMutate { it.copy(textShadowColorHex = hex, textDropShadow = true) } }
                    )
                    ResolveParameterSlider(
                        label = rStr("Opacity", "不透明度"),
                        value = styleProps.textShadowOpacity,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onMutate { it.copy(textShadowOpacity = v.coerceIn(0f, 1f), textDropShadow = true) } },
                        defaultValue = 0.75f,
                        decimals = 2
                    )
                    ResolveParameterSlider(
                        label = "Offset X",
                        value = styleProps.textShadowOffsetX,
                        valueRange = -40f..40f,
                        onValueChange = { v -> onMutate { it.copy(textShadowOffsetX = v, textDropShadow = true) } },
                        defaultValue = 4f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Offset Y",
                        value = styleProps.textShadowOffsetY,
                        valueRange = -40f..40f,
                        onValueChange = { v -> onMutate { it.copy(textShadowOffsetY = v, textDropShadow = true) } },
                        defaultValue = 4f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = rStr("Blur", "ぼかし"),
                        value = styleProps.textShadowBlur,
                        valueRange = 0f..32f,
                        onValueChange = { v -> onMutate { it.copy(textShadowBlur = v.coerceIn(0f, 32f), textDropShadow = true) } },
                        defaultValue = 6f,
                        decimals = 1
                    )
                }

                4 -> {
                    val bgActive = styleProps.textBackgroundEnabled || styleProps.textBackgroundOpacity > 0.005f
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(rStr("Element 4: Background Box", "要素 4: 背景・座布団"), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                        SmallToggleChip(
                            label = if (bgActive) rStr("Enabled", "有効") else rStr("Disabled", "無効"),
                            active = bgActive,
                            onClick = {
                                onMutate {
                                    val turnOn = !(it.textBackgroundEnabled || it.textBackgroundOpacity > 0.005f)
                                    it.copy(
                                        textBackgroundEnabled = turnOn,
                                        textBackgroundOpacity = if (turnOn) {
                                            if (it.textBackgroundOpacity <= 0.01f) 0.80f else it.textBackgroundOpacity
                                        } else 0f
                                    )
                                }
                            }
                        )
                    }
                    TelopColorPaletteAndHexPicker(
                        label = rStr("Box Color", "座布団の色"),
                        colorHex = styleProps.textBackgroundColorHex,
                        onSelectColorHex = { hex ->
                            onMutate {
                                it.copy(
                                    textBackgroundColorHex = hex,
                                    textBackgroundEnabled = true,
                                    textBackgroundOpacity = if (it.textBackgroundOpacity <= 0.01f) 0.80f else it.textBackgroundOpacity
                                )
                            }
                        }
                    )
                    ResolveParameterSlider(
                        label = rStr("Opacity", "不透明度"),
                        value = styleProps.textBackgroundOpacity,
                        valueRange = 0f..1f,
                        onValueChange = { v ->
                            val clamped = v.coerceIn(0f, 1f)
                            onMutate { it.copy(textBackgroundOpacity = clamped, textBackgroundEnabled = clamped > 0.005f) }
                        },
                        defaultValue = 0.80f,
                        decimals = 2
                    )
                    ResolveParameterSlider(
                        label = rStr("Corner Radius", "角丸半径"),
                        value = styleProps.textBackgroundCornerRadius,
                        valueRange = 0f..48f,
                        onValueChange = { v -> onMutate { it.copy(textBackgroundCornerRadius = v.coerceIn(0f, 48f)) } },
                        defaultValue = 12f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = rStr("Padding X", "余白 X"),
                        value = styleProps.textBackgroundPaddingX,
                        valueRange = 0f..80f,
                        onValueChange = { v -> onMutate { it.copy(textBackgroundPaddingX = v.coerceIn(0f, 80f)) } },
                        defaultValue = 22f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = rStr("Padding Y", "余白 Y"),
                        value = styleProps.textBackgroundPaddingY,
                        valueRange = 0f..60f,
                        onValueChange = { v -> onMutate { it.copy(textBackgroundPaddingY = v.coerceIn(0f, 60f)) } },
                        defaultValue = 12f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Offset X",
                        value = styleProps.textBackgroundOffsetX,
                        valueRange = -60f..60f,
                        onValueChange = { v -> onMutate { it.copy(textBackgroundOffsetX = v) } },
                        defaultValue = 0f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Offset Y",
                        value = styleProps.textBackgroundOffsetY,
                        valueRange = -60f..60f,
                        onValueChange = { v -> onMutate { it.copy(textBackgroundOffsetY = v) } },
                        defaultValue = 0f,
                        decimals = 1
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(rStr("Box Mode", "座布団モード"), fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            SmallToggleChip(
                                label = rStr("Block", "全体ブロック"),
                                active = !styleProps.textBackgroundPerLine,
                                onClick = { onMutate { it.copy(textBackgroundPerLine = false) } }
                            )
                            SmallToggleChip(
                                label = rStr("Per Line", "行ごと"),
                                active = styleProps.textBackgroundPerLine,
                                onClick = { onMutate { it.copy(textBackgroundPerLine = true) } }
                            )
                        }
                    }
                }

                5 -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(rStr("Element 5: Outer Border", "要素 5: 二重縁取り"), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                        SmallToggleChip(
                            label = if (styleProps.textOuterStrokeEnabled) rStr("Enabled", "有効") else rStr("Disabled", "無効"),
                            active = styleProps.textOuterStrokeEnabled,
                            onClick = {
                                onMutate {
                                    val turnOn = !it.textOuterStrokeEnabled
                                    it.copy(
                                        textOuterStrokeEnabled = turnOn,
                                        textOuterStrokeWidth = if (turnOn && it.textOuterStrokeWidth <= 0.05f) 6f else it.textOuterStrokeWidth
                                    )
                                }
                            }
                        )
                    }
                    TelopColorPaletteAndHexPicker(
                        label = rStr("Outer Color", "外側縁取りの色"),
                        colorHex = styleProps.textOuterStrokeColorHex,
                        onSelectColorHex = { hex -> onMutate { it.copy(textOuterStrokeColorHex = hex, textOuterStrokeEnabled = true) } }
                    )
                    ResolveParameterSlider(
                        label = rStr("Thickness", "太さ"),
                        value = styleProps.textOuterStrokeWidth,
                        valueRange = 0f..24f,
                        onValueChange = { v -> onMutate { it.copy(textOuterStrokeWidth = v.coerceIn(0f, 24f), textOuterStrokeEnabled = v > 0.05f) } },
                        defaultValue = 6f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = rStr("Opacity", "不透明度"),
                        value = styleProps.textOuterStrokeOpacity,
                        valueRange = 0f..1f,
                        onValueChange = { v -> onMutate { it.copy(textOuterStrokeOpacity = v.coerceIn(0f, 1f)) } },
                        defaultValue = 1f,
                        decimals = 2
                    )
                }
            }
        }
    }
}

/**
 * Dynamically renders typed Inspector controls (`number`, `boolean`, `string`, `color`, `enum`) from an
 * [OgrafManifest] schema for HTML5/Canvas and Lottie motion-graphics clips or effects.
 *
 * 【日本語】[OgrafManifest] のスキーマ定義に基づき、モーショングラフィックス用の型付き操作UIを動的生成します。
 */
@Composable
internal fun OgrafInspectorSections(
    selectedClip: TimelineClip,
    manifest: OgrafManifest,
    localOffset: Long,
    onOpenWorkshop: () -> Unit,
    onSaveToPowerBins: () -> Unit,
    onMutateClip: (String?, (TimelineClip) -> TimelineClip) -> Unit
) {
    val currentValues = remember(selectedClip.ografValues, manifest) {
        manifest.defaultValuesMap() + selectedClip.ografValues
    }
    var selectedCustomActionIdx by remember(manifest.id) { mutableIntStateOf(0) }

    ResolveInspectorSection(
        title = "OGraf — ${manifest.name}",
        initiallyExpanded = true,
        onReset = {
            onMutateClip("Reset OGraf Parameters") { c ->
                c.copy(ografValues = manifest.defaultValuesMap())
            }
        }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ResolvePillButton(
                text = rStr("Open in Motion Graphics Workshop", "ワークショップで開く"),
                isPrimaryAccent = true,
                height = 24.dp,
                modifier = Modifier.weight(1f),
                onClick = onOpenWorkshop
            )
            ResolvePillButton(
                text = rStr("Power Bins", "パワービン"),
                height = 24.dp,
                onClick = onSaveToPowerBins
            )
        }

        if (manifest.description.isNotBlank()) {
            Text(
                text = manifest.description,
                fontSize = 9.sp,
                color = ResolveColors.TextMuted
            )
        }

        // Dynamic GDD Schema Controls in exact manifest.properties order
        manifest.properties.forEach { prop ->
            val rawVal = currentValues[prop.key] ?: prop.defaultValue
            val gddLower = prop.gddType.lowercase(Locale.US)
            val typeLower = prop.type.lowercase(Locale.US)

            when {
                gddLower == "select" || prop.enumValues.isNotEmpty() -> {
                    val values = prop.enumValues.ifEmpty { listOf(rawVal) }
                    val labels = if (prop.enumLabels.size == values.size) prop.enumLabels else values
                    val activeIdx = values.indexOf(rawVal).coerceAtLeast(0)
                    InspectorDropdownRow(
                        label = prop.title,
                        selectedLabel = labels.getOrElse(activeIdx) { rawVal },
                        options = labels,
                        onSelectIndex = { idx ->
                            val nextVal = values.getOrElse(idx) { rawVal }
                            onMutateClip(null) { c ->
                                c.copy(ografValues = (manifest.defaultValuesMap() + c.ografValues) + (prop.key to nextVal))
                            }
                        }
                    )
                }

                gddLower.startsWith("color") -> {
                    val parsedColor = parseRgbHexOrNull(rawVal) ?: 0xFFFFFFFFL
                    TelopColorPaletteAndHexPicker(
                        label = prop.title,
                        colorHex = parsedColor,
                        onSelectColorHex = { hex ->
                            val hexStr = formatRgbHex(hex)
                            onMutateClip(null) { c ->
                                c.copy(ografValues = (manifest.defaultValuesMap() + c.ografValues) + (prop.key to hexStr))
                            }
                        }
                    )
                }

                typeLower == "boolean" -> {
                    val checked = rawVal.equals("true", ignoreCase = true) || rawVal == "1"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(prop.title, fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { next ->
                                onMutateClip(null) { c ->
                                    c.copy(ografValues = (manifest.defaultValuesMap() + c.ografValues) + (prop.key to next.toString()))
                                }
                            },
                            modifier = Modifier.size(20.dp),
                            colors = CheckboxDefaults.colors(
                                checkedColor = ResolveColors.CoralRed,
                                uncheckedColor = ResolveColors.SubtleBorder
                            )
                        )
                    }
                }

                typeLower == "number" || typeLower == "integer" -> {
                    val defFloat = prop.defaultValue.toFloatOrNull() ?: 0f
                    val curFloat = rawVal.toFloatOrNull() ?: defFloat
                    val minF = prop.minimum ?: if (gddLower == "percentage") 0f else 0f
                    val maxF = prop.maximum ?: when {
                        gddLower == "percentage" -> 100f
                        gddLower == "duration-ms" -> 5000f
                        else -> maxOf(100f, defFloat * 2f)
                    }
                    val isInt = typeLower == "integer"
                    ResolveParameterSlider(
                        label = prop.title,
                        value = curFloat.coerceIn(minF, maxF.coerceAtLeast(minF + 1f)),
                        valueRange = minF..maxF.coerceAtLeast(minF + 1f),
                        onValueChange = { v ->
                            val formatted = if (isInt) v.roundToInt().toString() else String.format(Locale.US, "%.2f", v)
                            onMutateClip(null) { c ->
                                c.copy(ografValues = (manifest.defaultValuesMap() + c.ografValues) + (prop.key to formatted))
                            }
                        },
                        defaultValue = defFloat,
                        decimals = if (isInt) 0 else 2
                    )
                }

                gddLower == "multi-line" -> {
                    Text(prop.title, fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    ResolveMultilineTitleTextField(
                        value = rawVal,
                        onValueChange = { txt ->
                            onMutateClip(null) { c ->
                                c.copy(ografValues = (manifest.defaultValuesMap() + c.ografValues) + (prop.key to txt))
                            }
                        },
                        placeholder = prop.defaultValue
                    )
                }

                else -> {
                    Text(prop.title, fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    ResolveTextField(
                        value = rawVal,
                        onValueChange = { txt ->
                            onMutateClip(null) { c ->
                                c.copy(ografValues = (manifest.defaultValuesMap() + c.ografValues) + (prop.key to txt))
                            }
                        },
                        placeholder = prop.defaultValue,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    // Scheduled Actions Section (スケジュールアクション)
    ResolveInspectorSection(
        title = "Scheduled Actions",
        initiallyExpanded = true,
        onReset = {
            onMutateClip("Reset OGraf Schedule") { c ->
                c.copy(
                    isLoopingGraphic = false,
                    ografScheduledActions = manifest.buildInitialSchedule(c.durationFrames, 24.0)
                )
            }
        }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(rStr("Loop Graphic", "グラフィックをループ"), fontSize = 10.sp, color = ResolveColors.TextSecondary)
            Checkbox(
                checked = selectedClip.isLoopingGraphic,
                onCheckedChange = { loop ->
                    onMutateClip("OGraf Loop: $loop") { c -> c.copy(isLoopingGraphic = loop) }
                },
                modifier = Modifier.size(20.dp),
                colors = CheckboxDefaults.colors(
                    checkedColor = ResolveColors.CoralRed,
                    uncheckedColor = ResolveColors.SubtleBorder
                )
            )
        }

        val maxFrameOffset = (selectedClip.durationFrames - 1L).coerceAtLeast(0L)
        val actions = selectedClip.ografScheduledActions
        if (actions.isEmpty()) {
            Text(
                text = rStr("No scheduled actions", "スケジュールアクションなし"),
                fontSize = 10.sp,
                color = ResolveColors.TextMuted
            )
        } else {
            actions.forEach { act ->
                val displayName = when (act.type) {
                    "playAction" -> rStr("Play From", "再生開始 (Play From)")
                    "stopAction" -> rStr("Stop From", "終了開始 (Stop From)")
                    else -> act.name.ifBlank { rStr("Custom Action", "カスタムアクション") }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = displayName,
                        fontSize = 10.sp,
                        color = ResolveColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (act.type == "stopAction" && act.isAutoStop) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0x333DA5F5))
                                .border(0.5.dp, Color(0xFF3DA5F5), RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text("Auto", fontSize = 8.sp, color = Color(0xFF8EC9FF))
                        }
                    }
                    SmallToggleChip(
                        label = "-1f",
                        active = false,
                        onClick = {
                            onMutateClip(null) { c ->
                                c.copy(
                                    ografScheduledActions = c.ografScheduledActions.map { item ->
                                        if (item.id == act.id) {
                                            item.copy(
                                                frameOffset = (item.frameOffset - 1L).coerceIn(0L, maxFrameOffset),
                                                isAutoStop = false
                                            )
                                        } else item
                                    }.sortedBy { it.frameOffset }
                                )
                            }
                        }
                    )
                    Text(
                        text = "${act.frameOffset}f",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextSecondary
                    )
                    SmallToggleChip(
                        label = "+1f",
                        active = false,
                        onClick = {
                            onMutateClip(null) { c ->
                                c.copy(
                                    ografScheduledActions = c.ografScheduledActions.map { item ->
                                        if (item.id == act.id) {
                                            item.copy(
                                                frameOffset = (item.frameOffset + 1L).coerceIn(0L, maxFrameOffset),
                                                isAutoStop = false
                                            )
                                        } else item
                                    }.sortedBy { it.frameOffset }
                                )
                            }
                        }
                    )
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = rStr("Delete Action", "アクションを削除"),
                        tint = ResolveColors.CoralRed,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable {
                                onMutateClip("Deleted Scheduled Action") { c ->
                                    c.copy(ografScheduledActions = c.ografScheduledActions.filterNot { it.id == act.id })
                                }
                            }
                    )
                }
            }
        }

        val playDurMs = manifest.actionDurations.firstOrNull { it.type == "playAction" }?.durationMs ?: 800L
        val stopDurMs = manifest.actionDurations.firstOrNull { it.type == "stopAction" }?.durationMs ?: 500L

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ResolvePillButton(
                text = "+ Play",
                height = 22.dp,
                modifier = Modifier.weight(1f),
                onClick = {
                    val newAct = OgrafScheduledAction(
                        id = "act_${UUID.randomUUID().toString().take(8)}",
                        type = "playAction",
                        name = "Play From",
                        frameOffset = localOffset.coerceIn(0L, maxFrameOffset),
                        durationMs = playDurMs,
                        isAutoStop = false
                    )
                    onMutateClip("Added Play Action") { c ->
                        c.copy(ografScheduledActions = (c.ografScheduledActions + newAct).sortedBy { it.frameOffset })
                    }
                }
            )
            ResolvePillButton(
                text = "+ Stop",
                height = 22.dp,
                modifier = Modifier.weight(1f),
                onClick = {
                    val newAct = OgrafScheduledAction(
                        id = "act_${UUID.randomUUID().toString().take(8)}",
                        type = "stopAction",
                        name = "Stop From",
                        frameOffset = localOffset.coerceIn(0L, maxFrameOffset),
                        durationMs = stopDurMs,
                        isAutoStop = false
                    )
                    onMutateClip("Added Stop Action") { c ->
                        c.copy(ografScheduledActions = (c.ografScheduledActions + newAct).sortedBy { it.frameOffset })
                    }
                }
            )
        }

        val customSpecs = manifest.customActions
        if (customSpecs.isNotEmpty()) {
            val safeIdx = selectedCustomActionIdx.coerceIn(0, customSpecs.lastIndex)
            val chosenSpec = customSpecs[safeIdx]
            InspectorDropdownRow(
                label = rStr("Custom Action", "カスタム"),
                selectedLabel = chosenSpec.name,
                options = customSpecs.map { it.name },
                onSelectIndex = { idx -> selectedCustomActionIdx = idx }
            )
            ResolvePillButton(
                text = rStr("+ Add at Playhead (${localOffset}f)", "+ 再生ヘッド位置に追加 (${localOffset}f)"),
                height = 22.dp,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val newAct = OgrafScheduledAction(
                        id = "act_${UUID.randomUUID().toString().take(8)}",
                        type = "customAction",
                        customActionId = chosenSpec.id,
                        name = chosenSpec.name,
                        frameOffset = localOffset.coerceIn(0L, maxFrameOffset),
                        durationMs = chosenSpec.durationMs,
                        isAutoStop = false
                    )
                    onMutateClip("Added ${chosenSpec.name}") { c ->
                        c.copy(ografScheduledActions = (c.ografScheduledActions + newAct).sortedBy { it.frameOffset })
                    }
                }
            )
        } else {
            ResolvePillButton(
                text = rStr("+ Custom Action at Playhead", "+ カスタムアクションを追加"),
                height = 22.dp,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val newAct = OgrafScheduledAction(
                        id = "act_${UUID.randomUUID().toString().take(8)}",
                        type = "customAction",
                        customActionId = "pulse_emphasis",
                        name = "Emphasis Pulse",
                        frameOffset = localOffset.coerceIn(0L, maxFrameOffset),
                        durationMs = 450L,
                        isAutoStop = false
                    )
                    onMutateClip("Added Custom Action") { c ->
                        c.copy(ografScheduledActions = (c.ografScheduledActions + newAct).sortedBy { it.frameOffset })
                    }
                }
            )
        }
    }
}

/**
 * Shared font family, weight, size, tracking, alignment, stroke, shadow, and background controls for
 * Subtitle captions and Subtitle Track styles.
 *
 * 【日本語】字幕キャプション個別スタイルおよび字幕トラック共通スタイル用のフォント・サイズ・縁取り・背景設定ブロック。
 */
@Composable
internal fun TypographyStyleControlsBlock(
    styleProps: TimelineClipProperties,
    defaultSize: Float,
    onMutate: ((TimelineClipProperties) -> TimelineClipProperties) -> Unit
) {
    InspectorDropdownRow(
        label = "Font Family",
        selectedLabel = styleProps.fontFamily,
        options = TITLE_FONT_FAMILIES,
        onSelectIndex = { idx ->
            val chosen = TITLE_FONT_FAMILIES.getOrElse(idx) { "Sans-Serif" }
            onMutate { it.copy(fontFamily = chosen) }
        }
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.weight(1f)) {
            InspectorDropdownRow(
                label = "Font Face",
                selectedLabel = styleProps.fontWeight,
                options = TITLE_FONT_WEIGHTS,
                onSelectIndex = { idx ->
                    val chosen = TITLE_FONT_WEIGHTS.getOrElse(idx) { "Regular" }
                    onMutate { it.copy(fontWeight = chosen) }
                }
            )
        }
        SmallToggleChip(
            label = "Italic",
            active = styleProps.fontItalic,
            onClick = { onMutate { it.copy(fontItalic = !it.fontItalic) } }
        )
    }

    ResolveParameterSlider(
        label = "Size",
        value = styleProps.fontSize,
        valueRange = 16f..180f,
        onValueChange = { v -> onMutate { it.copy(fontSize = v) } },
        defaultValue = defaultSize,
        decimals = 0
    )

    ResolveParameterSlider(
        label = "Tracking",
        value = styleProps.textTracking,
        valueRange = -10f..50f,
        onValueChange = { v -> onMutate { it.copy(textTracking = v) } },
        defaultValue = 0f,
        decimals = 1
    )

    // Alignment Row (Left / Center / Right)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Alignment", fontSize = 10.sp, color = ResolveColors.TextSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Left", "Center", "Right").forEach { alignOpt ->
                SmallToggleChip(
                    label = alignOpt,
                    active = styleProps.textAlignment.equals(alignOpt, ignoreCase = true),
                    onClick = { onMutate { it.copy(textAlignment = alignOpt) } }
                )
            }
        }
    }

    // Text Fill Color Swatches
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Font Color", fontSize = 10.sp, color = ResolveColors.TextSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            TITLE_TEXT_COLOR_SWATCHES.forEach { (hex, col) ->
                val active = (styleProps.textColorHex and 0xFFFFFFL) == (hex and 0xFFFFFFL)
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(col)
                        .border(
                            width = if (active) 2.dp else 0.5.dp,
                            color = if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                            shape = CircleShape
                        )
                        .clickable { onMutate { it.copy(textColorHex = hex) } }
                )
            }
        }
    }

    // Stroke Outline Controls
    ResolveParameterSlider(
        label = "Stroke Width",
        value = styleProps.textStrokeWidth,
        valueRange = 0f..12f,
        onValueChange = { v -> onMutate { it.copy(textStrokeWidth = v) } },
        defaultValue = 0f,
        decimals = 1
    )
    if (styleProps.textStrokeWidth > 0.05f) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Stroke Color", fontSize = 10.sp, color = ResolveColors.TextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                TITLE_STROKE_BG_SWATCHES.forEach { (hex, col) ->
                    val active = (styleProps.textStrokeColorHex and 0xFFFFFFL) == (hex and 0xFFFFFFL)
                    Box(
                        modifier = Modifier
                            .size(15.dp)
                            .clip(CircleShape)
                            .background(col)
                            .border(
                                width = if (active) 2.dp else 0.5.dp,
                                color = if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                shape = CircleShape
                            )
                            .clickable { onMutate { it.copy(textStrokeColorHex = hex) } }
                    )
                }
            }
        }
    }

    // Background Box & Drop Shadow Controls
    ResolveParameterSlider(
        label = "BG Opacity",
        value = styleProps.textBackgroundOpacity,
        valueRange = 0f..1f,
        onValueChange = { v -> onMutate { it.copy(textBackgroundOpacity = v) } },
        defaultValue = 0f,
        decimals = 2
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        SmallToggleChip(
            label = "Drop Shadow",
            active = styleProps.textDropShadow,
            onClick = { onMutate { it.copy(textDropShadow = !it.textDropShadow) } }
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text("BG", fontSize = 9.sp, color = ResolveColors.TextMuted)
            TITLE_STROKE_BG_SWATCHES.forEach { (hex, col) ->
                val active = (styleProps.textBackgroundColorHex and 0xFFFFFFL) == (hex and 0xFFFFFFL)
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(col)
                        .border(
                            width = if (active) 1.5.dp else 0.5.dp,
                            color = if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                            shape = RoundedCornerShape(2.dp)
                        )
                        .clickable { onMutate { it.copy(textBackgroundColorHex = hex) } }
                )
            }
        }
    }
}

/**
 * Transition inspector editor for switching transition type, frame/second duration, cut alignment
 * (`Start at Cut`, `Center on Cut`, `End at Cut`), easing curve, and Dip-to-Color tint.
 *
 * 【日本語】トランジション種別、継続フレーム／秒数、カット位置揃え、イージング曲線、ディップカラーを編集するコントロールブロック。
 */
@Composable
internal fun TransitionSpecControlsBlock(
    spec: TransitionSpec,
    onUpdate: (TransitionSpec) -> Unit
) {
    InspectorDropdownRow(
        label = "Transition Type",
        selectedLabel = spec.type,
        options = BUILT_IN_TRANSITION_TYPES,
        onSelectIndex = { idx ->
            val tName = BUILT_IN_TRANSITION_TYPES.getOrElse(idx) { "Cross Dissolve" }
            onUpdate(spec.copy(type = tName))
        }
    )
    ResolveParameterSlider(
        label = "Duration (f)",
        value = spec.durationFrames.toFloat(),
        valueRange = 2f..120f,
        onValueChange = { v ->
            val d = v.takeIf { it.isFinite() }?.roundToLong()?.coerceIn(2L, 120L) ?: 24L
            onUpdate(spec.copy(durationFrames = d))
        },
        defaultValue = 24f,
        decimals = 0
    )
    val aligns = listOf("Left", "Center", "Right")
    InspectorDropdownRow(
        label = "Alignment",
        selectedLabel = spec.alignment,
        options = aligns,
        onSelectIndex = { idx ->
            val al = aligns.getOrElse(idx) { "Center" }
            onUpdate(spec.copy(alignment = al))
        }
    )

    val easeOptions = listOf("None", "In", "Out", "In & Out")
    InspectorDropdownRow(
        label = "Ease",
        selectedLabel = spec.ease,
        options = easeOptions,
        onSelectIndex = { idx ->
            val chosen = easeOptions.getOrElse(idx) { "None" }
            onUpdate(spec.copy(ease = chosen))
        }
    )

    val isDirectionalTransition = spec.type in setOf("Push", "Slide", "Barn Door", "Split") ||
        spec.type.contains("Wipe", ignoreCase = true)
    if (isDirectionalTransition) {
        val directions = listOf("Left", "Right", "Up", "Down")
        InspectorDropdownRow(
            label = "Direction",
            selectedLabel = spec.direction,
            options = directions,
            onSelectIndex = { idx ->
                val dir = directions.getOrElse(idx) { "Left" }
                onUpdate(spec.copy(direction = dir))
            }
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Reverse", fontSize = 10.sp, color = ResolveColors.TextSecondary)
        Checkbox(
            checked = spec.reverse,
            onCheckedChange = { rev -> onUpdate(spec.copy(reverse = rev)) },
            modifier = Modifier.size(20.dp),
            colors = CheckboxDefaults.colors(
                checkedColor = ResolveColors.CoralRed,
                uncheckedColor = ResolveColors.SubtleBorder
            )
        )
    }

    if (spec.type.equals("Dip To Color Dissolve", ignoreCase = true)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Dip Color", fontSize = 10.sp, color = ResolveColors.TextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DIP_TO_COLOR_SWATCHES.forEach { (hex, col) ->
                    val active = (spec.dipColorHex and 0xFFFFFFL) == (hex and 0xFFFFFFL)
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(col)
                            .border(
                                width = if (active) 2.dp else 0.5.dp,
                                color = if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                shape = CircleShape
                            )
                            .clickable { onUpdate(spec.copy(dipColorHex = hex)) }
                    )
                }
            }
        }
    }

    if (spec.type in setOf("Barn Door", "Push", "Slide", "Split", "Oval Iris", "Diamond Iris") ||
        spec.type.contains("Wipe", ignoreCase = true)
    ) {
        ResolveParameterSlider(
            label = "Border Width",
            value = spec.borderWidth,
            valueRange = 0f..16f,
            onValueChange = { v -> onUpdate(spec.copy(borderWidth = v)) },
            defaultValue = 0f,
            decimals = 1
        )
        ResolveParameterSlider(
            label = "Border Feather",
            value = spec.borderFeather,
            valueRange = 0f..24f,
            onValueChange = { v -> onUpdate(spec.copy(borderFeather = v)) },
            defaultValue = 0f,
            decimals = 1
        )
    }

    val fadeShapes = listOf("Equal Power", "Linear", "Logarithmic")
    InspectorDropdownRow(
        label = "Audio Shape",
        selectedLabel = spec.audioFadeShape,
        options = fadeShapes,
        onSelectIndex = { idx ->
            val sh = fadeShapes.getOrElse(idx) { "Equal Power" }
            onUpdate(spec.copy(audioFadeShape = sh))
        }
    )
}

@Composable
internal fun ResolveMultilineTitleTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp, max = 92.dp)
            .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
            .border(1.dp, if (isFocused) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.TopStart
    ) {
        if (value.isEmpty() && placeholder.isNotEmpty()) {
            Text(
                text = placeholder,
                fontSize = 11.sp,
                color = ResolveColors.TextMuted
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = false,
            maxLines = 4,
            cursorBrush = SolidColor(ResolveColors.CoralRed),
            textStyle = TextStyle(
                color = ResolveColors.TextPrimary,
                fontSize = 11.sp
            ),
            modifier = Modifier
                .fillMaxWidth()
                .trackResolveTextFieldFocus()
                .onFocusChanged { fs ->
                    isFocused = fs.isFocused
                }
        )
    }
}

@Composable
internal fun SmallToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(if (active) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
            .border(0.5.dp, if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = if (active) ResolveColors.TextPrimary else ResolveColors.TextSecondary
        )
    }
}

@Composable
internal fun InspectorDropdownRow(
    label: String,
    selectedLabel: String,
    options: List<String>,
    onSelectIndex: (Int) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = ResolveColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(86.dp)
        )
        Box(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable { expanded = true }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = selectedLabel,
                    fontSize = 10.sp,
                    color = ResolveColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier.size(14.dp)
                )
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier
                    .heightIn(max = 280.dp)
                    .background(ResolveColors.PanelHeaderBg)
            ) {
                options.forEachIndexed { idx, opt ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = opt,
                                fontSize = 11.sp,
                                color = if (opt == selectedLabel) ResolveColors.CoralRed else ResolveColors.TextPrimary
                            )
                        },
                        onClick = {
                            expanded = false
                            onSelectIndex(idx)
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun MetadataKvLine(key: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(key, fontSize = 10.sp, color = ResolveColors.TextMuted)
        Text(value, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary)
    }
}

