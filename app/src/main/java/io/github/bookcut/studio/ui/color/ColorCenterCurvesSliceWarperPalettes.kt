/**
 * Center Grading Palettes (Part 1) — Custom/HSL Curves, 6-Vector ColorSlice & 2D Color Warper (`ui.color`).
 *
 * Hosts `ColorCenterGradingPalette` (11-mode dispatcher), AI `MagicMaskPaletteView`,
 * `CustomCurvesPaletteView` (YRGB Custom splines with live input/output histogram backdrop plus
 * `Hue vs Hue`, `Hue vs Sat`, `Hue vs Lum`, `Lum vs Sat`, `Sat vs Sat`, `Sat vs Lum`, `Soft Clip`),
 * subtractive film-density `ColorSlicePaletteView` (`Red`, `Yellow`, `Green`, `Cyan`, `Blue`,
 * `Magenta`, `Skin` saturation/hue/density paddles), and interactive Hue-Chroma spiderweb / Chroma-Luma
 * grid `ColorWarperPaletteView` with pin locking.
 *
 * 日本語 (Japanese):
 * BookCut Studio 中央グレーディングパレット前半（カスタム／HSLカーブ・カラースライス・2Dカラーワーパー） (`ui.color`)。
 * 中央11モード切替ホスト `ColorCenterGradingPalette`、AIオブジェクトマスク `MagicMaskPaletteView`、
 * 入出力ヒストグラム背景付きのYRGBカスタムカーブおよび各種HSLカーブ (`CustomCurvesPaletteView`)、
 * 減法混色フィルム濃度モデルに基づく7系統 `ColorSlicePaletteView`、ならびに蜘蛛の巣状Hue-Chroma／Chroma-Lumaメッシュを
 * 直接ドラッグ変形できる `ColorWarperPaletteView` を実装します。
 */
package io.github.bookcut.studio.ui.color

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.SizingPaletteMode
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ScopeAnalysisResult
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import kotlin.math.*

/**
 * Center Grading Palette: 11 Modes:
 * Curves, Warper, ColorSlice, Qualifier, Window, Tracker, AI Object Mask, Blur, Key, Sizing, 3D.
 * 日本語: カーブ・カラーワーパー・カラースライス・クオリファイア・PowerWindow・トラッカー等11種類のセカンダリ調整タブを統合する中央グレーディングパレット。
 */
@Composable
fun ColorCenterGradingPalette(
    activeTab: String,
    onSelectTab: (String) -> Unit,
    node: ColorNode,
    scopeData: ScopeAnalysisResult,
    highlightMatte: Boolean,
    onToggleHighlightMatte: () -> Unit,
    onUpdateNode: (ColorNode) -> Unit,
    modifier: Modifier = Modifier,
    qualifierEyedropperActive: Boolean = false,
    onToggleQualifierEyedropper: () -> Unit = {},
    showPowerWindowOverlay: Boolean = true,
    onTogglePowerWindowOverlay: () -> Unit = {},
    activeClip: TimelineClip? = null,
    mediaItem: MediaPoolItem? = null,
    playheadFrame: Long = 0L,
    inputScalingPreset: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
    onSeekFrame: (Long) -> Unit = {},
    highlightMode: HighlightViewMode = HighlightViewMode.OFF,
    onCycleHighlightMode: (() -> Unit)? = null,
    qualifierPickerMode: String = "Select",
    onSelectQualifierPickerMode: (String) -> Unit = {},
    sizingMode: SizingPaletteMode = SizingPaletteMode.NODE,
    onSelectSizingMode: (SizingPaletteMode) -> Unit = {},
    editClipProps: TimelineClipProperties? = null,
    onUpdateEditClipProps: ((TimelineClipProperties) -> Unit)? = null,
    inputSizing: ColorSizingSpec = ColorSizingSpec(),
    onUpdateInputSizing: ((ColorSizingSpec) -> Unit)? = null,
    outputSizing: ColorSizingSpec = ColorSizingSpec(),
    outputBlankingRatio: Float = 0f,
    onUpdateOutputSizing: ((ColorSizingSpec, Float) -> Unit)? = null,
    referenceSizing: ColorSizingSpec = ColorSizingSpec(),
    onUpdateReferenceSizing: ((ColorSizingSpec) -> Unit)? = null,
    inputScopeData: ScopeAnalysisResult = scopeData,
    onStabilizeClip: ((ColorTrackerSpec) -> Unit)? = null
) {
    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        // 11 Center Palette tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CENTER_PALETTE_MODES_FREE.forEach { tab ->
                val selected = activeTab == tab || (tab == "MagicMask" && (activeTab == "AI Object Mask" || activeTab == "Magic Mask"))
                val displayLabel = if (tab == "MagicMask") "AI Object Mask" else tab
                Box(
                    modifier = Modifier
                        .height(22.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (selected) ResolveColors.ElevatedCardBg else Color.Transparent)
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = displayLabel,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextMuted
                    )
                }
            }
        }

        when (activeTab) {
            "Curves" -> CustomCurvesPaletteView(node = node, scopeData = scopeData, inputScopeData = inputScopeData, onUpdateNode = onUpdateNode)
            "Warper" -> ColorWarperPaletteView(node = node, onUpdateNode = onUpdateNode)
            "ColorSlice" -> ColorSlicePaletteView(node = node, onUpdateNode = onUpdateNode)
            "Qualifier" -> QualifierPaletteView(
                node = node,
                highlightMatte = highlightMatte,
                onToggleHighlightMatte = onToggleHighlightMatte,
                qualifierEyedropperActive = qualifierEyedropperActive,
                onToggleQualifierEyedropper = onToggleQualifierEyedropper,
                highlightMode = highlightMode,
                onCycleHighlightMode = onCycleHighlightMode,
                qualifierPickerMode = qualifierPickerMode,
                onSelectQualifierPickerMode = onSelectQualifierPickerMode,
                onUpdateNode = onUpdateNode
            )
            "Window" -> PowerWindowPaletteView(
                node = node,
                showPowerWindowOverlay = showPowerWindowOverlay,
                onTogglePowerWindowOverlay = onTogglePowerWindowOverlay,
                onUpdateNode = onUpdateNode
            )
            "Tracker" -> TrackerPaletteView(
                node = node,
                activeClip = activeClip,
                mediaItem = mediaItem,
                playheadFrame = playheadFrame,
                inputScalingPreset = inputScalingPreset,
                onUpdateNode = onUpdateNode,
                onSeekFrame = onSeekFrame,
                onStabilizeClip = onStabilizeClip
            )
            "MagicMask", "Magic Mask", "AI Object Mask" -> MagicMaskPaletteView()
            "Blur" -> BlurSharpenPaletteView(node = node, onUpdateNode = onUpdateNode)
            "Key" -> KeyOutputPaletteView(node = node, onUpdateNode = onUpdateNode)
            "Sizing" -> NodeSizingPaletteView(
                node = node,
                onUpdateNode = onUpdateNode,
                sizingMode = sizingMode,
                onSelectSizingMode = onSelectSizingMode,
                editClipProps = editClipProps,
                onUpdateEditClipProps = onUpdateEditClipProps,
                inputSizing = inputSizing,
                onUpdateInputSizing = onUpdateInputSizing,
                outputSizing = outputSizing,
                outputBlankingRatio = outputBlankingRatio,
                onUpdateOutputSizing = onUpdateOutputSizing,
                referenceSizing = referenceSizing,
                onUpdateReferenceSizing = onUpdateReferenceSizing
            )
            "3D" -> Stereo3DPaletteView()
            else -> CustomCurvesPaletteView(node = node, scopeData = scopeData, inputScopeData = inputScopeData, onUpdateNode = onUpdateNode)
        }
    }
}

/**
 * AI subject/person/feature segmentation matte controls with quality, radius, consistency, and feather refinement.
 * 日本語: AI被写体／人物セグメンテーションマスクの品質・半径・境界フェザーを調整するオブジェクトマスクパレット。
 */
@Composable
internal fun MagicMaskPaletteView() {
    var maskMode by remember { mutableStateOf("Person") }
    var qualityMode by remember { mutableStateOf("Faster") }
    Column(
        modifier = Modifier.fillMaxSize().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("AI Object Mask", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                listOf("Object", "Person").forEach { m ->
                    ResolvePillButton(m, isPrimaryAccent = maskMode == m, height = 18.dp, onClick = { maskMode = m })
                }
                listOf("Faster", "Better").forEach { q ->
                    ResolvePillButton(q, isPrimaryAccent = qualityMode == q, height = 18.dp, onClick = { qualityMode = q })
                }
            }
            Box(
                modifier = Modifier
                    .background(Color(0xFF422320), RoundedCornerShape(3.dp))
                    .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text("PRO AI MODULE", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = ResolveColors.CoralRed)
            }
        }
        Text(
            text = "On-device AI Object & Person rotoscoping unavailable on this clip; use Qualifier (3D / HSL) + Power Windows + Cloud Tracker.",
            fontSize = 9.sp,
            color = ResolveColors.TextSecondary
        )
        ResolveParameterSlider("Radius", 5f, 0f..50f, {}, 5f, enabled = false)
        ResolveParameterSlider("Consistency", 50f, 0f..100f, {}, 50f, enabled = false)
        ResolveParameterSlider("Clean Black", 0f, 0f..100f, {}, 0f, enabled = false)
        ResolveParameterSlider("Clean White", 0f, 0f..100f, {}, 0f, enabled = false)
    }
}

/**
 * Interactive spline editor for YRGB Custom Curves (with live input/output histogram backdrop) and 6 HSL/Luma secondary curves plus Soft Clip.
 * 日本語: 入出力ヒストグラム背景付きYRGBカスタムスプラインおよび6種のHSL／輝度セカンダリカーブ・ソフトクリップを編集するカーブパレット。
 */
@Composable
internal fun CustomCurvesPaletteView(
    node: ColorNode,
    scopeData: ScopeAnalysisResult,
    onUpdateNode: (ColorNode) -> Unit,
    inputScopeData: ScopeAnalysisResult = scopeData
) {
    var activeCurveChannel by remember { mutableStateOf("Y") } // Y, R, G, B
    // Curves Histograms default to Node Input ("In"), with option for "Out" or "Off"
    var curveHistogramMode by remember { mutableStateOf("In") }
    val activeHistScope = if (curveHistogramMode == "Out") scopeData else inputScopeData
    val mode = node.curveMode

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Sub-mode selector across all 8 Curve modes
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CurvePaletteMode.entries.forEach { cm ->
                val sel = mode == cm
                val shortLabel = when (cm) {
                    CurvePaletteMode.CUSTOM -> "Custom"
                    CurvePaletteMode.HUE_VS_HUE -> "Hue v Hue"
                    CurvePaletteMode.HUE_VS_SAT -> "Hue v Sat"
                    CurvePaletteMode.HUE_VS_LUM -> "Hue v Lum"
                    CurvePaletteMode.LUM_VS_SAT -> "Lum v Sat"
                    CurvePaletteMode.SAT_VS_SAT -> "Sat v Sat"
                    CurvePaletteMode.SAT_VS_LUM -> "Sat v Lum"
                    CurvePaletteMode.SOFT_CLIP -> "Soft Clip"
                }
                Box(
                    modifier = Modifier
                        .height(19.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (sel) ResolveColors.CoralRedDim else ResolveColors.SubToolbarBg)
                        .border(0.5.dp, if (sel) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { onUpdateNode(node.copy(curveMode = cm)) }
                        .padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(shortLabel, fontSize = 8.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = ResolveColors.TextPrimary)
                }
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .height(19.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (node.editableSplines) ResolveColors.CoralRedDim else ResolveColors.SubToolbarBg)
                    .border(0.5.dp, if (node.editableSplines) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable { onUpdateNode(node.copy(editableSplines = !node.editableSplines)) }
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Editable Splines", fontSize = 8.sp, fontWeight = if (node.editableSplines) FontWeight.Bold else FontWeight.Normal, color = ResolveColors.TextPrimary)
            }
            Box(
                modifier = Modifier
                    .height(19.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.SubToolbarBg)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable {
                        if (mode == CurvePaletteMode.CUSTOM) {
                            val anchors = listOf(0f, 0.25f, 0.50f, 0.75f, 1f).map { ax -> CurveControlPoint(ax, ax) }
                            if (node.curveGangYrgb) {
                                onUpdateNode(node.copy(customCurveLuma = anchors))
                            } else {
                                when (activeCurveChannel) {
                                    "R" -> onUpdateNode(node.copy(customCurveR = anchors))
                                    "G" -> onUpdateNode(node.copy(customCurveG = anchors))
                                    "B" -> onUpdateNode(node.copy(customCurveB = anchors))
                                    else -> onUpdateNode(node.copy(customCurveLuma = anchors))
                                }
                            }
                        } else if (mode != CurvePaletteMode.SOFT_CLIP) {
                            val isHue = mode == CurvePaletteMode.HUE_VS_HUE || mode == CurvePaletteMode.HUE_VS_SAT || mode == CurvePaletteMode.HUE_VS_LUM
                            val anchors = if (isHue) {
                                listOf(0f, 1f / 6f, 2f / 6f, 3f / 6f, 4f / 6f, 5f / 6f).map { ax -> CurveControlPoint(ax, 0.5f) }
                            } else {
                                listOf(0f, 0.25f, 0.50f, 0.75f, 1f).map { ax -> CurveControlPoint(ax, 0.5f) }
                            }
                            onUpdateNode(
                                when (mode) {
                                    CurvePaletteMode.HUE_VS_HUE -> node.copy(hueVsHueCurve = anchors)
                                    CurvePaletteMode.HUE_VS_SAT -> node.copy(hueVsSatCurve = anchors)
                                    CurvePaletteMode.HUE_VS_LUM -> node.copy(hueVsLumCurve = anchors)
                                    CurvePaletteMode.LUM_VS_SAT -> node.copy(lumVsSatCurve = anchors)
                                    CurvePaletteMode.SAT_VS_SAT -> node.copy(satVsSatCurve = anchors)
                                    CurvePaletteMode.SAT_VS_LUM -> node.copy(satVsLumCurve = anchors)
                                    else -> node
                                }
                            )
                        }
                    }
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Default Anchors", fontSize = 8.sp, color = ResolveColors.TextSecondary)
            }
            Box(
                modifier = Modifier
                    .height(19.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.SubToolbarBg)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable {
                        curveHistogramMode = when (curveHistogramMode) {
                            "In" -> "Out"
                            "Out" -> "Off"
                            else -> "In"
                        }
                    }
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Hist: $curveHistogramMode", fontSize = 8.sp, color = ResolveColors.TextSecondary)
            }
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Reset Curves",
                tint = ResolveColors.TextMuted,
                modifier = Modifier.size(13.dp).clickable {
                    val diag = listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f))
                    val flat = listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f))
                    onUpdateNode(
                        node.copy(
                            customCurveLuma = diag, customCurveR = diag, customCurveG = diag, customCurveB = diag,
                            curveIntensityY = 100f, curveIntensityR = 100f, curveIntensityG = 100f, curveIntensityB = 100f,
                            hueVsHueCurve = flat, hueVsSatCurve = flat, hueVsLumCurve = flat,
                            lumVsSatCurve = flat, satVsSatCurve = flat, satVsLumCurve = flat,
                            hslCurveInputIntensity = 100f, hslCurveOutputIntensity = 100f,
                            softClipLow = 0f, softClipHigh = 0f, softClipLowSoft = 1f, softClipHighSoft = 1f,
                            softClipLowR = 0f, softClipLowG = 0f, softClipLowB = 0f,
                            softClipHighR = 0f, softClipHighG = 0f, softClipHighB = 0f
                        )
                    )
                }
            )
        }

        val latestCurveNode by rememberUpdatedState(node)
        val latestOnUpdateCurveNode by rememberUpdatedState(onUpdateNode)
        val latestActiveChannel by rememberUpdatedState(activeCurveChannel)
        val latestCurveMode by rememberUpdatedState(mode)

        when (mode) {
            CurvePaletteMode.CUSTOM -> {
                fun readActiveCustomPts(n: ColorNode, ch: String): List<CurveControlPoint> =
                    if (n.curveGangYrgb) {
                        n.customCurveLuma
                    } else {
                        when (ch) {
                            "R" -> n.customCurveR
                            "G" -> n.customCurveG
                            "B" -> n.customCurveB
                            else -> n.customCurveLuma
                        }
                    }
                fun commitCustomCurvePoints(pts: List<CurveControlPoint>) {
                    val curNode = latestCurveNode
                    val ch = latestActiveChannel
                    val sorted = pts.sortedBy { it.x }
                    if (curNode.curveGangYrgb) {
                        latestOnUpdateCurveNode(curNode.copy(customCurveLuma = sorted))
                    } else {
                        when (ch) {
                            "R" -> latestOnUpdateCurveNode(curNode.copy(customCurveR = sorted))
                            "G" -> latestOnUpdateCurveNode(curNode.copy(customCurveG = sorted))
                            "B" -> latestOnUpdateCurveNode(curNode.copy(customCurveB = sorted))
                            else -> latestOnUpdateCurveNode(curNode.copy(customCurveLuma = sorted))
                        }
                    }
                }
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1.75f)
                            .fillMaxHeight()
                            .background(Color(0xFF191A1E), RoundedCornerShape(3.dp))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                            .pointerInput(Unit) {
                                var lastDownMs = 0L
                                awaitEachGesture {
                                    val firstEv = awaitPointerEvent()
                                    if (size.width <= 4 || size.height <= 4) return@awaitEachGesture
                                    val curPts = readActiveCustomPts(latestCurveNode, latestActiveChannel).sortedBy { it.x }
                                        .ifEmpty { listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f)) }
                                    if (firstEv.buttons.isSecondaryPressed) {
                                        val p = firstEv.changes.firstOrNull()?.position ?: Offset.Zero
                                        firstEv.changes.forEach { it.consume() }
                                        val nx = (p.x / size.width).coerceIn(0f, 1f)
                                        val ny = (1f - p.y / size.height).coerceIn(0f, 1f)
                                        val hitIdx = curPts.indices.minByOrNull { i -> hypot(curPts[i].x - nx, curPts[i].y - ny) }
                                        if (hitIdx != null && hitIdx > 0 && hitIdx < curPts.lastIndex &&
                                            hypot(curPts[hitIdx].x - nx, curPts[hitIdx].y - ny) < 0.12f
                                        ) {
                                            commitCustomCurvePoints(curPts.filterIndexed { i, _ -> i != hitIdx })
                                        } else {
                                            commitCustomCurvePoints(listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f)))
                                        }
                                        return@awaitEachGesture
                                    }
                                    val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                                    down.consume()
                                    val nx0 = (down.position.x / size.width).coerceIn(0f, 1f)
                                    val ny0 = (1f - down.position.y / size.height).coerceIn(0f, 1f)
                                    val now = down.uptimeMillis
                                    if (now - lastDownMs in 1L..280L) {
                                        lastDownMs = 0L
                                        val hitIdx = curPts.indices.minByOrNull { i -> hypot(curPts[i].x - nx0, curPts[i].y - ny0) }
                                        if (hitIdx != null && hitIdx > 0 && hitIdx < curPts.lastIndex &&
                                            hypot(curPts[hitIdx].x - nx0, curPts[hitIdx].y - ny0) < 0.12f
                                        ) {
                                            commitCustomCurvePoints(curPts.filterIndexed { i, _ -> i != hitIdx })
                                        } else {
                                            commitCustomCurvePoints(listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f)))
                                        }
                                        return@awaitEachGesture
                                    }
                                    lastDownMs = now

                                    // Check Bezier tangent handle grab first when Editable Splines is active
                                    if (latestCurveNode.editableSplines) {
                                        var hitTanIdx = -1
                                        var hitOutTan = false
                                        for (i in curPts.indices) {
                                            val cp = curPts[i]
                                            val inTx = if (abs(cp.inTangentX) > 1e-4f || abs(cp.inTangentY) > 1e-4f) cp.inTangentX else -0.07f
                                            val inTy = if (abs(cp.inTangentX) > 1e-4f || abs(cp.inTangentY) > 1e-4f) cp.inTangentY else -0.07f
                                            val outTx = if (abs(cp.outTangentX) > 1e-4f || abs(cp.outTangentY) > 1e-4f) cp.outTangentX else 0.07f
                                            val outTy = if (abs(cp.outTangentX) > 1e-4f || abs(cp.outTangentY) > 1e-4f) cp.outTangentY else 0.07f
                                            if (i > 0 && hypot((cp.x + inTx) - nx0, (cp.y + inTy) - ny0) < 0.065f) {
                                                hitTanIdx = i; hitOutTan = false; break
                                            }
                                            if (i < curPts.lastIndex && hypot((cp.x + outTx) - nx0, (cp.y + outTy) - ny0) < 0.065f) {
                                                hitTanIdx = i; hitOutTan = true; break
                                            }
                                        }
                                        if (hitTanIdx >= 0) {
                                            val anchor = curPts[hitTanIdx]
                                            while (true) {
                                                val ev = awaitPointerEvent()
                                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                                if (!ch.pressed) break
                                                if (size.width > 4 && size.height > 4 && ch.position.x.isFinite() && ch.position.y.isFinite()) {
                                                    ch.consume()
                                                    val hx = (ch.position.x / size.width).coerceIn(0f, 1f)
                                                    val hy = (1f - ch.position.y / size.height).coerceIn(0f, 1f)
                                                    val dx = (hx - anchor.x).coerceIn(-0.35f, 0.35f)
                                                    val dy = (hy - anchor.y).coerceIn(-0.5f, 0.5f)
                                                    val updatedPt = if (hitOutTan) {
                                                        anchor.copy(outTangentX = dx.coerceAtLeast(0.01f), outTangentY = dy, inTangentX = -dx.coerceAtLeast(0.01f), inTangentY = -dy)
                                                    } else {
                                                        anchor.copy(inTangentX = dx.coerceAtMost(-0.01f), inTangentY = dy, outTangentX = -dx.coerceAtMost(-0.01f), outTangentY = -dy)
                                                    }
                                                    commitCustomCurvePoints(curPts.mapIndexed { idx, p -> if (idx == hitTanIdx) updatedPt else p })
                                                }
                                            }
                                            return@awaitEachGesture
                                        }
                                    }

                                    val nearestIdx = curPts.indices.minByOrNull { i -> hypot(curPts[i].x - nx0, curPts[i].y - ny0) }
                                    val grabbedExisting = nearestIdx != null && (
                                        hypot(curPts[nearestIdx].x - nx0, curPts[nearestIdx].y - ny0) < 0.085f ||
                                            abs(curPts[nearestIdx].x - nx0) < 0.035f
                                        )
                                    val grabbedOrig = if (grabbedExisting && nearestIdx != null) curPts[nearestIdx] else null
                                    val fixedOthers = if (grabbedExisting && nearestIdx != null) {
                                        curPts.filterIndexed { i, _ -> i != nearestIdx }
                                    } else {
                                        curPts
                                    }
                                    val minXBound = if (grabbedExisting && nearestIdx == 0) 0f
                                    else (fixedOthers.filter { it.x < nx0 }.maxOfOrNull { it.x }?.plus(0.01f) ?: 0f).coerceIn(0f, 1f)
                                    val maxXBound = if (grabbedExisting && nearestIdx == curPts.lastIndex) 1f
                                    else (fixedOthers.filter { it.x > nx0 }.minOfOrNull { it.x }?.minus(0.01f) ?: 1f).coerceIn(minXBound, 1f)

                                    fun makeMovedPoint(x: Float, y: Float): CurveControlPoint =
                                        grabbedOrig?.copy(x = x, y = y) ?: CurveControlPoint(x, y)

                                    commitCustomCurvePoints(fixedOthers + makeMovedPoint(nx0.coerceIn(minXBound, maxXBound), ny0))

                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                        if (!ch.pressed) break
                                        if (size.width > 4 && size.height > 4 && ch.position.x.isFinite() && ch.position.y.isFinite()) {
                                            ch.consume()
                                            val nx = (ch.position.x / size.width).coerceIn(minXBound, maxXBound)
                                            val ny = (1f - ch.position.y / size.height).coerceIn(0f, 1f)
                                            commitCustomCurvePoints(fixedOthers + makeMovedPoint(nx, ny))
                                        }
                                    }
                                }
                            }
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (size.width <= 4f || size.height <= 4f) return@Canvas
                            for (g in 1..7) {
                                val gx = (g / 8f) * size.width
                                val gy = (g / 8f) * size.height
                                drawLine(Color(0xFF282930), Offset(gx, 0f), Offset(gx, size.height), 1f)
                                drawLine(Color(0xFF282930), Offset(0f, gy), Offset(size.width, gy), 1f)
                            }
                            if (curveHistogramMode != "Off") {
                                val refPeak = VideoScopesEngine.computeHistogramReferencePeak(
                                    activeHistScope.histogramR,
                                    activeHistScope.histogramG,
                                    activeHistScope.histogramB,
                                    activeHistScope.histogramLuma
                                )
                                fun drawBgHist(arr: IntArray, col: Color, fillAlpha: Float, strokeAlpha: Float) {
                                    if (arr.isEmpty()) return
                                    val strokePath = Path()
                                    val fillPath = Path()
                                    val nBins = min(256, arr.size)
                                    fillPath.moveTo(0f, size.height)
                                    for (i in 0 until nBins) {
                                        val hx = (i / 255f) * size.width
                                        val normH = (arr[i].toFloat() / refPeak).coerceIn(0f, 1f)
                                        val hy = size.height - normH * (size.height - 1f)
                                        if (i == 0) strokePath.moveTo(hx, hy) else strokePath.lineTo(hx, hy)
                                        fillPath.lineTo(hx, hy)
                                    }
                                    fillPath.lineTo(size.width, size.height)
                                    fillPath.close()
                                    if (fillAlpha > 0f) {
                                        drawPath(fillPath, col.copy(alpha = fillAlpha))
                                    }
                                    drawPath(strokePath, col.copy(alpha = strokeAlpha), style = Stroke(1.15f))
                                }
                                drawBgHist(activeHistScope.histogramLuma, Color(0xFFD8D8DC), 0.06f, 0.52f)
                                drawBgHist(activeHistScope.histogramR, ResolveColors.ScopeRed, 0.13f, 0.78f)
                                drawBgHist(activeHistScope.histogramG, ResolveColors.ScopeGreen, 0.13f, 0.78f)
                                drawBgHist(activeHistScope.histogramB, ResolveColors.ScopeBlue, 0.13f, 0.78f)
                            }

                            fun drawSmoothSpline(pts: List<CurveControlPoint>, color: Color, thick: Float, drawHandles: Boolean) {
                                val ordered = pts.sortedBy { it.x }
                                if (ordered.isEmpty()) return
                                val path = Path()
                                val samples = 64
                                for (s in 0..samples) {
                                    val x = s / samples.toFloat()
                                    val y = ColorGradingEngine.evalCurveSpline(ordered, x, node.editableSplines).coerceIn(0f, 1f)
                                    val px = x * size.width
                                    val py = (1f - y) * size.height
                                    if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
                                }
                                drawPath(path, color, style = Stroke(width = thick))
                                if (drawHandles) {
                                    ordered.forEachIndexed { idx, cp ->
                                        val cx = cp.x * size.width
                                        val cy = (1f - cp.y) * size.height
                                        if (node.editableSplines) {
                                            val inTx = if (abs(cp.inTangentX) > 1e-4f || abs(cp.inTangentY) > 1e-4f) cp.inTangentX else -0.07f
                                            val inTy = if (abs(cp.inTangentX) > 1e-4f || abs(cp.inTangentY) > 1e-4f) cp.inTangentY else -0.07f
                                            val outTx = if (abs(cp.outTangentX) > 1e-4f || abs(cp.outTangentY) > 1e-4f) cp.outTangentX else 0.07f
                                            val outTy = if (abs(cp.outTangentX) > 1e-4f || abs(cp.outTangentY) > 1e-4f) cp.outTangentY else 0.07f
                                            if (idx > 0) {
                                                val hx = (cp.x + inTx).coerceIn(0f, 1f) * size.width
                                                val hy = (1f - (cp.y + inTy).coerceIn(0f, 1f)) * size.height
                                                drawLine(ResolveColors.FairlightEqCyan.copy(alpha = 0.8f), Offset(cx, cy), Offset(hx, hy), 1.1f)
                                                drawCircle(ResolveColors.FairlightEqCyan, radius = 2.4.dp.toPx(), center = Offset(hx, hy))
                                            }
                                            if (idx < ordered.lastIndex) {
                                                val hx = (cp.x + outTx).coerceIn(0f, 1f) * size.width
                                                val hy = (1f - (cp.y + outTy).coerceIn(0f, 1f)) * size.height
                                                drawLine(ResolveColors.FairlightEqCyan.copy(alpha = 0.8f), Offset(cx, cy), Offset(hx, hy), 1.1f)
                                                drawCircle(ResolveColors.FairlightEqCyan, radius = 2.4.dp.toPx(), center = Offset(hx, hy))
                                            }
                                        }
                                        drawCircle(Color.White, radius = 3.2.dp.toPx(), center = Offset(cx, cy))
                                    }
                                }
                            }
                            drawSmoothSpline(node.customCurveR, ResolveColors.ScopeRed, 1.3f, !node.curveGangYrgb && activeCurveChannel == "R")
                            drawSmoothSpline(node.customCurveG, ResolveColors.ScopeGreen, 1.3f, !node.curveGangYrgb && activeCurveChannel == "G")
                            drawSmoothSpline(node.customCurveB, ResolveColors.ScopeBlue, 1.3f, !node.curveGangYrgb && activeCurveChannel == "B")
                            drawSmoothSpline(node.customCurveLuma, Color.White, 1.8f, node.curveGangYrgb || activeCurveChannel == "Y")
                        }
                    }

                    // Right-hand Edit (YRGB Intensity) + Soft Clip stack
                    Column(
                        modifier = Modifier.weight(0.92f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Edit", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .height(17.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(if (node.curveGangYrgb) ResolveColors.ElevatedCardBg else ResolveColors.InputFieldBg)
                                        .border(0.5.dp, if (node.curveGangYrgb) ResolveColors.TextPrimary else ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                                        .clickable {
                                            val nextGang = !node.curveGangYrgb
                                            if (nextGang) {
                                                activeCurveChannel = "Y"
                                            }
                                            onUpdateNode(node.copy(curveGangYrgb = nextGang))
                                        }
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("⛓", fontSize = 8.sp, color = if (node.curveGangYrgb) Color.White else ResolveColors.TextMuted)
                                }
                                listOf(
                                    "Y" to Color.White,
                                    "R" to ResolveColors.ScopeRed,
                                    "G" to ResolveColors.ScopeGreen,
                                    "B" to ResolveColors.ScopeBlue
                                ).forEach { (ch, col) ->
                                    val sel = node.curveGangYrgb || activeCurveChannel == ch
                                    Box(
                                        modifier = Modifier
                                            .size(17.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(if (sel) col else ResolveColors.InputFieldBg)
                                            .border(0.5.dp, col, RoundedCornerShape(2.dp))
                                            .clickable {
                                                // Clicking an individual channel button ungangs for isolated channel editing
                                                activeCurveChannel = ch
                                                if (node.curveGangYrgb) {
                                                    onUpdateNode(node.copy(curveGangYrgb = false))
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(ch, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = if (sel && ch == "Y") Color.Black else Color.White)
                                    }
                                }
                            }
                        }
                        ResolveParameterSlider("Y", node.curveIntensityY, 0f..100f, { onUpdateNode(node.copy(curveIntensityY = it)) }, 100f, 0)
                        ResolveParameterSlider("R", node.curveIntensityR, 0f..100f, { onUpdateNode(node.copy(curveIntensityR = it)) }, 100f, 0)
                        ResolveParameterSlider("G", node.curveIntensityG, 0f..100f, { onUpdateNode(node.copy(curveIntensityG = it)) }, 100f, 0)
                        ResolveParameterSlider("B", node.curveIntensityB, 0f..100f, { onUpdateNode(node.copy(curveIntensityB = it)) }, 100f, 0)

                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 1.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Soft Clip", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                            Box(
                                modifier = Modifier
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (node.softClipGangRgb) ResolveColors.ElevatedCardBg else ResolveColors.InputFieldBg)
                                    .border(0.5.dp, if (node.softClipGangRgb) ResolveColors.TextPrimary else ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                                    .clickable { onUpdateNode(node.copy(softClipGangRgb = !node.softClipGangRgb)) }
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(if (node.softClipGangRgb) "⛓ RGB" else "RGB", fontSize = 7.sp, color = Color.White)
                            }
                        }
                        ResolveParameterSlider("Low", node.softClipLow, 0f..50f, { onUpdateNode(node.copy(softClipLow = it)) }, 0f, 1)
                        ResolveParameterSlider("Low Soft", node.softClipLowSoft, 0.1f..5f, { onUpdateNode(node.copy(softClipLowSoft = it)) }, 1f, 2)
                        ResolveParameterSlider("High", node.softClipHigh, 0f..50f, { onUpdateNode(node.copy(softClipHigh = it)) }, 0f, 1)
                        ResolveParameterSlider("High Soft", node.softClipHighSoft, 0.1f..5f, { onUpdateNode(node.copy(softClipHighSoft = it)) }, 1f, 2)
                    }
                }
            }

            CurvePaletteMode.SOFT_CLIP -> {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Soft Clip — Master & Per-Channel Knee/Toe", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                        ResolvePillButton(
                            text = if (node.softClipGangRgb) "Gang RGB" else "Per-Channel RGB",
                            isPrimaryAccent = node.softClipGangRgb,
                            height = 18.dp,
                            onClick = { onUpdateNode(node.copy(softClipGangRgb = !node.softClipGangRgb)) }
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ResolveParameterSlider("Low Clip", node.softClipLow, 0f..50f, { onUpdateNode(node.copy(softClipLow = it)) }, 0f, 1)
                            ResolveParameterSlider("Low Soft", node.softClipLowSoft, 0.1f..5f, { onUpdateNode(node.copy(softClipLowSoft = it)) }, 1f, 2)
                            if (!node.softClipGangRgb) {
                                ResolveParameterSlider("Low R", node.softClipLowR, 0f..50f, { onUpdateNode(node.copy(softClipLowR = it)) }, 0f, 1)
                                ResolveParameterSlider("Low G", node.softClipLowG, 0f..50f, { onUpdateNode(node.copy(softClipLowG = it)) }, 0f, 1)
                                ResolveParameterSlider("Low B", node.softClipLowB, 0f..50f, { onUpdateNode(node.copy(softClipLowB = it)) }, 0f, 1)
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ResolveParameterSlider("High Clip", node.softClipHigh, 0f..50f, { onUpdateNode(node.copy(softClipHigh = it)) }, 0f, 1)
                            ResolveParameterSlider("High Soft", node.softClipHighSoft, 0.1f..5f, { onUpdateNode(node.copy(softClipHighSoft = it)) }, 1f, 2)
                            if (!node.softClipGangRgb) {
                                ResolveParameterSlider("High R", node.softClipHighR, 0f..50f, { onUpdateNode(node.copy(softClipHighR = it)) }, 0f, 1)
                                ResolveParameterSlider("High G", node.softClipHighG, 0f..50f, { onUpdateNode(node.copy(softClipHighG = it)) }, 0f, 1)
                                ResolveParameterSlider("High B", node.softClipHighB, 0f..50f, { onUpdateNode(node.copy(softClipHighB = it)) }, 0f, 1)
                            }
                        }
                    }
                }
            }

            else -> {
                // 6 Secondary HSL / Luma / Sat Curves (y = 0.5f is unity; periodic wrap for Hue vs *)
                val isHueDomain = mode == CurvePaletteMode.HUE_VS_HUE ||
                    mode == CurvePaletteMode.HUE_VS_SAT ||
                    mode == CurvePaletteMode.HUE_VS_LUM
                val pts = when (mode) {
                    CurvePaletteMode.HUE_VS_HUE -> node.hueVsHueCurve
                    CurvePaletteMode.HUE_VS_SAT -> node.hueVsSatCurve
                    CurvePaletteMode.HUE_VS_LUM -> node.hueVsLumCurve
                    CurvePaletteMode.LUM_VS_SAT -> node.lumVsSatCurve
                    CurvePaletteMode.SAT_VS_SAT -> node.satVsSatCurve
                    CurvePaletteMode.SAT_VS_LUM -> node.satVsLumCurve
                    else -> node.hueVsSatCurve
                }
                fun readSecCurvePts(n: ColorNode, m: CurvePaletteMode): List<CurveControlPoint> = when (m) {
                    CurvePaletteMode.HUE_VS_HUE -> n.hueVsHueCurve
                    CurvePaletteMode.HUE_VS_SAT -> n.hueVsSatCurve
                    CurvePaletteMode.HUE_VS_LUM -> n.hueVsLumCurve
                    CurvePaletteMode.LUM_VS_SAT -> n.lumVsSatCurve
                    CurvePaletteMode.SAT_VS_SAT -> n.satVsSatCurve
                    CurvePaletteMode.SAT_VS_LUM -> n.satVsLumCurve
                    else -> n.hueVsSatCurve
                }
                fun commitSecCurve(newPts: List<CurveControlPoint>) {
                    val curNode = latestCurveNode
                    val curMode = latestCurveMode
                    val sorted = newPts.sortedBy { it.x }
                    val updated = when (curMode) {
                        CurvePaletteMode.HUE_VS_HUE -> curNode.copy(hueVsHueCurve = sorted)
                        CurvePaletteMode.HUE_VS_SAT -> curNode.copy(hueVsSatCurve = sorted)
                        CurvePaletteMode.HUE_VS_LUM -> curNode.copy(hueVsLumCurve = sorted)
                        CurvePaletteMode.LUM_VS_SAT -> curNode.copy(lumVsSatCurve = sorted)
                        CurvePaletteMode.SAT_VS_SAT -> curNode.copy(satVsSatCurve = sorted)
                        CurvePaletteMode.SAT_VS_LUM -> curNode.copy(satVsLumCurve = sorted)
                        else -> curNode
                    }
                    latestOnUpdateCurveNode(updated)
                }

                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1.55f)
                            .fillMaxHeight()
                            .background(Color(0xFF191A1E), RoundedCornerShape(3.dp))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                            .pointerInput(Unit) {
                                var lastDownMs = 0L
                                val flatDefault = listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f))
                                awaitEachGesture {
                                    val firstEv = awaitPointerEvent()
                                    if (size.width <= 4 || size.height <= 4) return@awaitEachGesture
                                    val curPts = readSecCurvePts(latestCurveNode, latestCurveMode).sortedBy { it.x }
                                        .ifEmpty { flatDefault }
                                    if (firstEv.buttons.isSecondaryPressed) {
                                        val p = firstEv.changes.firstOrNull()?.position ?: Offset.Zero
                                        firstEv.changes.forEach { it.consume() }
                                        val nx = (p.x / size.width).coerceIn(0f, 1f)
                                        val ny = (1f - p.y / size.height).coerceIn(0f, 1f)
                                        val hitIdx = curPts.indices.minByOrNull { i -> hypot(curPts[i].x - nx, curPts[i].y - ny) }
                                        if (hitIdx != null && curPts.size > 2 && hypot(curPts[hitIdx].x - nx, curPts[hitIdx].y - ny) < 0.12f) {
                                            commitSecCurve(curPts.filterIndexed { i, _ -> i != hitIdx })
                                        } else {
                                            commitSecCurve(flatDefault)
                                        }
                                        return@awaitEachGesture
                                    }
                                    val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                                    down.consume()
                                    val nx0 = (down.position.x / size.width).coerceIn(0f, 1f)
                                    val ny0 = (1f - down.position.y / size.height).coerceIn(0f, 1f)
                                    val now = down.uptimeMillis
                                    if (now - lastDownMs in 1L..280L) {
                                        lastDownMs = 0L
                                        val hitIdx = curPts.indices.minByOrNull { i -> hypot(curPts[i].x - nx0, curPts[i].y - ny0) }
                                        if (hitIdx != null && curPts.size > 2 && hypot(curPts[hitIdx].x - nx0, curPts[hitIdx].y - ny0) < 0.12f) {
                                            commitSecCurve(curPts.filterIndexed { i, _ -> i != hitIdx })
                                        } else {
                                            commitSecCurve(flatDefault)
                                        }
                                        return@awaitEachGesture
                                    }
                                    lastDownMs = now

                                    val nearestIdx = curPts.indices.minByOrNull { i -> hypot(curPts[i].x - nx0, curPts[i].y - ny0) }
                                    val grabbedExisting = nearestIdx != null && (
                                        hypot(curPts[nearestIdx].x - nx0, curPts[nearestIdx].y - ny0) < 0.085f ||
                                            abs(curPts[nearestIdx].x - nx0) < 0.035f
                                        )
                                    val fixedOthers = if (grabbedExisting && nearestIdx != null) {
                                        curPts.filterIndexed { i, _ -> i != nearestIdx }
                                    } else {
                                        curPts
                                    }
                                    commitSecCurve(fixedOthers + CurveControlPoint(nx0, ny0))

                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                        if (!ch.pressed) break
                                        if (size.width > 4 && size.height > 4 && ch.position.x.isFinite() && ch.position.y.isFinite()) {
                                            ch.consume()
                                            val nx = (ch.position.x / size.width).coerceIn(0f, 1f)
                                            val ny = (1f - ch.position.y / size.height).coerceIn(0f, 1f)
                                            val dedupOthers = fixedOthers.filterNot { abs(it.x - nx) < 0.015f }
                                            commitSecCurve(dedupOthers + CurveControlPoint(nx, ny))
                                        }
                                    }
                                }
                            }
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (size.width <= 4f || size.height <= 4f) return@Canvas
                            if (isHueDomain) {
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                                    ),
                                    alpha = 0.18f
                                )
                            } else {
                                drawRect(
                                    brush = Brush.horizontalGradient(listOf(Color.Black, Color.Gray, Color.White)),
                                    alpha = 0.15f
                                )
                            }
                            drawLine(Color(0xFF454754), Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), 1.2f)
                            if (curveHistogramMode != "Off") {
                                val secHist = when (mode) {
                                    CurvePaletteMode.HUE_VS_HUE,
                                    CurvePaletteMode.HUE_VS_SAT,
                                    CurvePaletteMode.HUE_VS_LUM -> activeHistScope.hueHist
                                    CurvePaletteMode.LUM_VS_SAT -> activeHistScope.histogramLuma
                                    else -> activeHistScope.satHist
                                }
                                if (secHist.isNotEmpty()) {
                                    var refMax = 1
                                    for (i in secHist.indices) {
                                        if (i > 0 && i < secHist.lastIndex) refMax = max(refMax, secHist[i])
                                    }
                                    val hp = Path()
                                    val n = secHist.size
                                    hp.moveTo(0f, size.height)
                                    for (i in 0 until n) {
                                        val hx = (i.toFloat() / (n - 1).coerceAtLeast(1)) * size.width
                                        val hy = size.height - (secHist[i].toFloat() / refMax).coerceIn(0f, 1f) * (size.height * 0.80f)
                                        hp.lineTo(hx, hy)
                                    }
                                    hp.lineTo(size.width, size.height)
                                    hp.close()
                                    drawPath(hp, Color.White.copy(alpha = 0.14f))
                                    drawPath(hp, Color.White.copy(alpha = 0.45f), style = Stroke(1f))
                                }
                            }
                            val splinePts = if (isHueDomain) ColorGradingEngine.buildPeriodicHueSpline(pts) else pts.sortedBy { it.x }
                            val path = Path()
                            val samples = 72
                            for (s in 0..samples) {
                                val x = s / samples.toFloat()
                                val y = ColorGradingEngine.evalCurveSpline(splinePts, x, node.editableSplines).coerceIn(0f, 1f)
                                val px = x * size.width
                                val py = (1f - y) * size.height
                                if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
                            }
                            drawPath(path, Color.White, style = Stroke(1.8f))
                            pts.forEach { cp ->
                                val cx = cp.x * size.width
                                val cy = (1f - cp.y) * size.height
                                if (node.editableSplines) {
                                    val inTx = if (abs(cp.inTangentX) > 1e-4f || abs(cp.inTangentY) > 1e-4f) cp.inTangentX else -0.06f
                                    val outTx = if (abs(cp.outTangentX) > 1e-4f || abs(cp.outTangentY) > 1e-4f) cp.outTangentX else 0.06f
                                    val hxIn = (cp.x + inTx).coerceIn(0f, 1f) * size.width
                                    val hyIn = (1f - (cp.y + cp.inTangentY).coerceIn(0f, 1f)) * size.height
                                    val hxOut = (cp.x + outTx).coerceIn(0f, 1f) * size.width
                                    val hyOut = (1f - (cp.y + cp.outTangentY).coerceIn(0f, 1f)) * size.height
                                    drawLine(ResolveColors.FairlightEqCyan.copy(alpha = 0.75f), Offset(cx, cy), Offset(hxIn, hyIn), 1f)
                                    drawLine(ResolveColors.FairlightEqCyan.copy(alpha = 0.75f), Offset(cx, cy), Offset(hxOut, hyOut), 1f)
                                    drawCircle(ResolveColors.FairlightEqCyan, radius = 2.2.dp.toPx(), center = Offset(hxIn, hyIn))
                                    drawCircle(ResolveColors.FairlightEqCyan, radius = 2.2.dp.toPx(), center = Offset(hxOut, hyOut))
                                }
                                drawCircle(ResolveColors.CoralRed, radius = 3.5.dp.toPx(), center = Offset(cx, cy))
                            }
                        }
                    }

                    // 6 Hue / Domain Anchor Quick-Target Buttons + Input/Output Intensity (R, Y, G, C, B, M)
                    Column(
                        modifier = Modifier.weight(0.85f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(mode.label, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                        if (isHueDomain) {
                            Text("6 Hue Anchors (Step-1 Input Hue):", fontSize = 8.sp, color = ResolveColors.TextMuted)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                listOf(
                                    Triple("R", 0f / 6f, Color.Red),
                                    Triple("Y", 1f / 6f, Color.Yellow),
                                    Triple("G", 2f / 6f, Color.Green),
                                    Triple("C", 3f / 6f, Color.Cyan),
                                    Triple("B", 4f / 6f, Color(0xFF4488FF)),
                                    Triple("M", 5f / 6f, Color.Magenta)
                                ).forEach { (lbl, hx, col) ->
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(col.copy(alpha = 0.8f))
                                            .clickable {
                                                val anchors = listOf(0f, 1f / 6f, 2f / 6f, 3f / 6f, 4f / 6f, 5f / 6f).map { ax ->
                                                    val existing = pts.firstOrNull { abs(it.x - ax) < 0.04f }
                                                    if (abs(ax - hx) < 0.02f) {
                                                        CurveControlPoint(ax, ((existing?.y ?: 0.5f) + 0.12f).coerceIn(0.05f, 0.95f))
                                                    } else {
                                                        existing ?: CurveControlPoint(ax, 0.5f)
                                                    }
                                                }
                                                commitSecCurve(anchors)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(lbl, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                                    }
                                }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ResolvePillButton("Shad +", height = 18.dp, onClick = {
                                    commitSecCurve(listOf(CurveControlPoint(0f, 0.72f), CurveControlPoint(0.5f, 0.5f), CurveControlPoint(1f, 0.5f)))
                                })
                                ResolvePillButton("High -", height = 18.dp, onClick = {
                                    commitSecCurve(listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(0.6f, 0.5f), CurveControlPoint(1f, 0.22f)))
                                })
                            }
                        }
                        ResolveParameterSlider("In Mix", node.hslCurveInputIntensity, 0f..100f, { onUpdateNode(node.copy(hslCurveInputIntensity = it)) }, 100f, 0)
                        ResolveParameterSlider("Out Mix", node.hslCurveOutputIntensity, 0f..100f, { onUpdateNode(node.copy(hslCurveOutputIntensity = it)) }, 100f, 0)
                        ResolvePillButton(
                            text = "Flat Reset (0.50)",
                            height = 18.dp,
                            onClick = { commitSecCurve(listOf(CurveControlPoint(0f, 0.5f), CurveControlPoint(1f, 0.5f))) }
                        )
                    }
                }
            }
        }
    }
}

/**
 * ColorSlice (Center Palette):
 * 7 vertical subtractive filmic dye paddles + Global Density/Den.Depth/Sat/Sat.Balance/Sat.Depth/Hue + CenterShift + Skin Clean/Undertone/Tan + Solo!
 * 日本語: 減法混色のフィルム濃度モデルに基づき、6色相＋スキントーンの彩度・色相・濃度（Density）を独立制御するカラースライスパレット。
 */
@Composable
internal fun ColorSlicePaletteView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit
) {
    val cs = node.colorSlice

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Global ColorSlice + Skin Finesse Header
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("ColorSlice", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            if (cs.soloHighlightSlice.isNotEmpty()) {
                ResolvePillButton(
                    text = "Solo: ${cs.soloHighlightSlice} ×",
                    isPrimaryAccent = true,
                    height = 17.dp,
                    onClick = { onUpdateNode(node.copy(colorSlice = cs.copy(soloHighlightSlice = ""))) }
                )
            }
            CompactDragScrubber("Density", cs.globalDensity, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(globalDensity = it)))
            }
            CompactDragScrubber("Den.Dep", cs.denDepth, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(denDepth = it)))
            }
            CompactDragScrubber("Sat", cs.globalSat, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(globalSat = it)))
            }
            CompactDragScrubber("Sat.Bal", cs.satBalance, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(satBalance = it)))
            }
            CompactDragScrubber("Sat.Dep", cs.satDepth, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(satDepth = it)))
            }
            CompactDragScrubber("Hue", cs.globalHue, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(globalHue = it)))
            }
            CompactDragScrubber("Center", cs.center, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(center = it)))
            }
            Text("| Skin:", fontSize = 8.sp, color = Color(0xFFD99873), fontWeight = FontWeight.SemiBold)
            CompactDragScrubber("Clean", cs.skinClean, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(skinClean = it)))
            }
            CompactDragScrubber("Undertone", cs.skinUndertone, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(skinUndertone = it)))
            }
            CompactDragScrubber("Tan", cs.skinTan, -1f..1f, 0f, 2) {
                onUpdateNode(node.copy(colorSlice = cs.copy(skinTan = it)))
            }
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Reset ColorSlice",
                tint = ResolveColors.TextMuted,
                modifier = Modifier.size(13.dp).clickable {
                    onUpdateNode(node.copy(colorSlice = ColorSliceSpec()))
                }
            )
        }

        // 7 Vertical Slice Columns: Red, Skin, Yellow, Green, Cyan, Blue, Magenta
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ColorSliceColumn("Red", Color(0xFFE64B3D), cs.red, cs.soloHighlightSlice == "Red", { onUpdateNode(node.copy(colorSlice = cs.copy(soloHighlightSlice = if (cs.soloHighlightSlice == "Red") "" else "Red"))) }, { onUpdateNode(node.copy(colorSlice = cs.copy(red = it))) }, Modifier.weight(1f))
            ColorSliceColumn("Skin", Color(0xFFD99873), cs.skin, cs.soloHighlightSlice == "Skin", { onUpdateNode(node.copy(colorSlice = cs.copy(soloHighlightSlice = if (cs.soloHighlightSlice == "Skin") "" else "Skin"))) }, { onUpdateNode(node.copy(colorSlice = cs.copy(skin = it))) }, Modifier.weight(1f))
            ColorSliceColumn("Yellow", Color(0xFFF1C40F), cs.yellow, cs.soloHighlightSlice == "Yellow", { onUpdateNode(node.copy(colorSlice = cs.copy(soloHighlightSlice = if (cs.soloHighlightSlice == "Yellow") "" else "Yellow"))) }, { onUpdateNode(node.copy(colorSlice = cs.copy(yellow = it))) }, Modifier.weight(1f))
            ColorSliceColumn("Green", Color(0xFF43C667), cs.green, cs.soloHighlightSlice == "Green", { onUpdateNode(node.copy(colorSlice = cs.copy(soloHighlightSlice = if (cs.soloHighlightSlice == "Green") "" else "Green"))) }, { onUpdateNode(node.copy(colorSlice = cs.copy(green = it))) }, Modifier.weight(1f))
            ColorSliceColumn("Cyan", Color(0xFF00E4F9), cs.cyan, cs.soloHighlightSlice == "Cyan", { onUpdateNode(node.copy(colorSlice = cs.copy(soloHighlightSlice = if (cs.soloHighlightSlice == "Cyan") "" else "Cyan"))) }, { onUpdateNode(node.copy(colorSlice = cs.copy(cyan = it))) }, Modifier.weight(1f))
            ColorSliceColumn("Blue", Color(0xFF4098F4), cs.blue, cs.soloHighlightSlice == "Blue", { onUpdateNode(node.copy(colorSlice = cs.copy(soloHighlightSlice = if (cs.soloHighlightSlice == "Blue") "" else "Blue"))) }, { onUpdateNode(node.copy(colorSlice = cs.copy(blue = it))) }, Modifier.weight(1f))
            ColorSliceColumn("Magenta", Color(0xFFE968B0), cs.magenta, cs.soloHighlightSlice == "Magenta", { onUpdateNode(node.copy(colorSlice = cs.copy(soloHighlightSlice = if (cs.soloHighlightSlice == "Magenta") "" else "Magenta"))) }, { onUpdateNode(node.copy(colorSlice = cs.copy(magenta = it))) }, Modifier.weight(1f))
        }
    }
}

@Composable
internal fun ColorSliceColumn(
    name: String,
    sliceColor: Color,
    vec: ColorSliceVector,
    isSolo: Boolean,
    onToggleSolo: () -> Unit,
    onChange: (ColorSliceVector) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(3.dp))
            .background(if (isSolo) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
            .border(if (isSolo) 1.dp else 0.dp, if (isSolo) sliceColor else Color.Transparent, RoundedCornerShape(3.dp))
            .padding(horizontal = 3.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Slice Header + Solo [S] Pill + Reset
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .height(12.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (isSolo) sliceColor else ResolveColors.InputFieldBg)
                    .border(0.5.dp, sliceColor, RoundedCornerShape(2.dp))
                    .clickable(onClick = onToggleSolo)
                    .padding(horizontal = 2.5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("S", fontSize = 7.sp, fontWeight = FontWeight.Bold, color = if (isSolo) Color.Black else sliceColor)
            }
            Text(name, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, maxLines = 1)
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Reset $name",
                tint = ResolveColors.TextMuted,
                modifier = Modifier.size(10.dp).clickable { onChange(ColorSliceVector()) }
            )
        }

        // Hue & Center Shift Horizontal Drag Bars
        val latestVec by rememberUpdatedState(vec)
        val latestSliceOnChange by rememberUpdatedState(onChange)
        val safeHueShift = (if (vec.hueShift.isFinite()) vec.hueShift else 0f).coerceIn(-1f, 1f)
        val safeCenterShift = (if (vec.centerShift.isFinite()) vec.centerShift else 0f).coerceIn(-1f, 1f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .background(ResolveColors.InputFieldBg, RoundedCornerShape(2.dp))
                .resolveHorizontalScrub(
                    value = safeHueShift,
                    minVal = -1f,
                    maxVal = 1f,
                    defaultValue = 0f,
                    pixelsForFullSpan = 120f,
                    onValueChange = { latestSliceOnChange(latestVec.copy(hueShift = it)) }
                ),
            contentAlignment = Alignment.Center
        ) {
            Text("H ${"%.2f".format(safeHueShift)}", fontSize = 7.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .background(ResolveColors.InputFieldBg, RoundedCornerShape(2.dp))
                .resolveHorizontalScrub(
                    value = safeCenterShift,
                    minVal = -1f,
                    maxVal = 1f,
                    defaultValue = 0f,
                    pixelsForFullSpan = 120f,
                    onValueChange = { latestSliceOnChange(latestVec.copy(centerShift = it)) }
                ),
            contentAlignment = Alignment.Center
        ) {
            Text("C ${"%.2f".format(safeCenterShift)}", fontSize = 7.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
        }

        // Dual Vertical Paddles: Density (Left) & Saturation (Right)
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            VerticalSlicePaddle(
                value = vec.density,
                color = sliceColor.copy(alpha = 0.85f),
                readout = "%.2f".format(vec.density),
                onChange = { latestSliceOnChange(latestVec.copy(density = it)) }
            )
            VerticalSlicePaddle(
                value = vec.saturation,
                color = sliceColor,
                readout = "%.2f".format(1f + vec.saturation),
                onChange = { latestSliceOnChange(latestVec.copy(saturation = it)) }
            )
        }
    }
}

@Composable
internal fun VerticalSlicePaddle(
    value: Float, // -1f..+1f
    color: Color,
    readout: String,
    onChange: (Float) -> Unit
) {
    val safeValue = (if (value.isFinite()) value else 0f).coerceIn(-1f, 1f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxHeight()
    ) {
        Box(
            modifier = Modifier
                .width(16.dp)
                .weight(1f)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF141518))
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                .resolveVerticalScrub(
                    value = safeValue,
                    minVal = -1f,
                    maxVal = 1f,
                    defaultValue = 0f,
                    pixelsForFullSpan = 75f,
                    onValueChange = onChange
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.width <= 4f || size.height <= 4f) return@Canvas
                val midY = size.height * 0.5f
                val maxTargetY = (size.height - 2f).coerceAtLeast(2f)
                val targetY = ((1f - safeValue) * 0.5f * size.height).coerceIn(2f, maxTargetY)
                val top = min(midY, targetY)
                val h = abs(targetY - midY).coerceAtLeast(3f)
                drawRect(color, topLeft = Offset(2f, top), size = Size((size.width - 4f).coerceAtLeast(1f), h))
                drawCircle(Color.White, radius = 3.5f, center = Offset(size.width / 2f, targetY))
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(readout, fontSize = 7.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary)
    }
}

/**
 * Color Warper:
 * Interactive Hue-Saturation Spiderweb (with vertex drag, pin/unpin & implicit neighboring spoke isolation)
 * AND Chroma-Luma 2D Mesh!
 * 日本語: Hue-Chroma蜘蛛の巣グリッドおよびChroma-Lumaメッシュの交点ピンをドラッグ／固定して直感的に色相・彩度・輝度を変形するカラーワーパーパレット。
 */
@Composable
internal fun ColorWarperPaletteView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit
) {
    val spec = node.colorWarper
    val isHueSat = spec.mode == ColorWarperMode.HUE_SAT
    val spokes = spec.gridSpokes.coerceIn(6, 24)
    val rings = spec.gridRings.coerceIn(3, 12)
    val latestWarperNode by rememberUpdatedState(node)
    val latestOnUpdateWarperNode by rememberUpdatedState(onUpdateNode)

    Row(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isHueSat) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(1f)
                    .pointerInput(Unit) {
                        var lastDownMs = 0L
                        awaitEachGesture {
                            val firstEv = awaitPointerEvent()
                            if (size.width <= 8 || size.height <= 8) return@awaitEachGesture
                            val curNode = latestWarperNode
                            val curSpec = curNode.colorWarper
                            val curSpokes = curSpec.gridSpokes.coerceIn(6, 24)
                            val curRings = curSpec.gridRings.coerceIn(3, 12)
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val maxR = (min(size.width, size.height) * 0.45f).coerceAtLeast(4f)

                            fun togglePinAt(pos: Offset) {
                                val dx = pos.x - cx
                                val dy = pos.y - cy
                                var ang = atan2(dy, dx)
                                if (ang < 0f) ang += (2f * PI.toFloat())
                                val sp = (((ang / (2f * PI.toFloat())) * curSpokes).roundToInt() % curSpokes + curSpokes) % curSpokes
                                val rg = ((hypot(dx, dy) / maxR) * curRings).roundToInt().coerceIn(1, curRings)
                                val existing = curSpec.points.firstOrNull { it.spoke == sp && it.ring == rg }
                                val nextPt = if (existing != null) existing.copy(pinned = !existing.pinned) else WarperMeshPoint(ring = rg, spoke = sp, pinned = true)
                                val updatedPts = curSpec.points.filterNot { it.spoke == sp && it.ring == rg } + nextPt
                                latestOnUpdateWarperNode(curNode.copy(colorWarper = curSpec.copy(points = updatedPts)))
                            }

                            if (firstEv.buttons.isSecondaryPressed) {
                                val p = firstEv.changes.firstOrNull()?.position ?: Offset.Zero
                                firstEv.changes.forEach { it.consume() }
                                togglePinAt(p)
                                return@awaitEachGesture
                            }

                            val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                            down.consume()
                            val now = down.uptimeMillis
                            if (now - lastDownMs in 1L..280L) {
                                lastDownMs = 0L
                                togglePinAt(down.position)
                                return@awaitEachGesture
                            }
                            lastDownMs = now

                            val dx0 = down.position.x - cx
                            val dy0 = down.position.y - cy
                            var ang0 = atan2(dy0, dx0)
                            if (ang0 < 0f) ang0 += (2f * PI.toFloat())
                            val activeSpoke = (((ang0 / (2f * PI.toFloat())) * curSpokes).roundToInt() % curSpokes + curSpokes) % curSpokes
                            val activeRing = ((hypot(dx0, dy0) / maxR) * curRings).roundToInt().coerceIn(1, (curRings - 1).coerceAtLeast(1))

                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                if (!ch.pressed) break
                                if (ch.position.x.isFinite() && ch.position.y.isFinite()) {
                                    ch.consume()
                                    val liveNode = latestWarperNode
                                    val liveSpec = liveNode.colorWarper
                                    val existing = liveSpec.points.firstOrNull { it.spoke == activeSpoke && it.ring == activeRing }
                                    if (existing?.pinned == true) continue
                                    val tx = ch.position.x - cx
                                    val ty = ch.position.y - cy
                                    val baseAng = (activeSpoke.toFloat() / curSpokes) * 2f * PI.toFloat()
                                    val baseRad = (activeRing.toFloat() / curRings) * maxR
                                    val curAng = atan2(ty, tx)
                                    var dDeg = Math.toDegrees((curAng - baseAng).toDouble()).toFloat()
                                    while (dDeg > 180f) dDeg -= 360f
                                    while (dDeg < -180f) dDeg += 360f
                                    val dRad = ((hypot(tx, ty) - baseRad) / maxR).coerceIn(-0.45f, 0.45f)
                                    val updatedPts = liveSpec.points.filterNot { it.spoke == activeSpoke && it.ring == activeRing } +
                                        WarperMeshPoint(ring = activeRing, spoke = activeSpoke, dAngleOrChroma = dDeg.coerceIn(-60f, 60f), dRadiusOrLuma = dRad, pinned = false)
                                    latestOnUpdateWarperNode(liveNode.copy(colorWarper = liveSpec.copy(points = updatedPts)))
                                }
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.minDimension <= 8f) return@Canvas
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val maxR = (size.minDimension * 0.45f).coerceAtLeast(2f)
                    val safeHueDeg = if (node.warperHueShift.isFinite()) node.warperHueShift else 0f
                    val safeChroma = if (node.warperChromaScale.isFinite()) node.warperChromaScale else 1f
                    val hueRadShift = Math.toRadians(safeHueDeg.toDouble()).toFloat()

                    for (ring in 1..rings) {
                        val frac = ring.toFloat() / rings
                        val warpedFrac = if (ring == rings) 1f else (frac * safeChroma).coerceIn(0.05f, 0.98f)
                        drawCircle(Color(0xFF4E505C), radius = maxR * warpedFrac, center = Offset(cx, cy), style = Stroke(1f))
                    }

                    for (s in 0 until spokes) {
                        val hueDeg = (s.toFloat() / spokes) * 360f
                        val spokeCol = Color.hsv(hueDeg, 0.75f, 0.95f)
                        val baseAngle = (s.toFloat() / spokes) * 2f * PI.toFloat()
                        val path = Path()
                        path.moveTo(cx, cy)
                        for (ring in 1..rings) {
                            val frac = ring.toFloat() / rings
                            val pt = spec.points.firstOrNull { it.spoke == s && it.ring == ring }
                            val localRadShift = Math.toRadians((pt?.dAngleOrChroma ?: 0f).toDouble()).toFloat()
                            val localRDelta = pt?.dRadiusOrLuma ?: 0f
                            val twist = (if (ring == rings) 0f else hueRadShift * sin(frac * PI.toFloat())) + localRadShift
                            val r = maxR * ((if (ring == rings) 1f else (frac * safeChroma)) + localRDelta).coerceIn(0.04f, 1.0f)
                            val px = cx + r * cos(baseAngle + twist)
                            val py = cy + r * sin(baseAngle + twist)
                            path.lineTo(px, py)
                            if (pt?.pinned == true) {
                                drawRect(Color.White, topLeft = Offset(px - 3f, py - 3f), size = Size(6f, 6f))
                            } else {
                                drawCircle(spokeCol, radius = if (pt != null) 3.2f else 2.2f, center = Offset(px, py))
                            }
                        }
                        drawPath(path, spokeCol.copy(alpha = 0.65f), style = Stroke(1.1f))
                    }
                }
            }
        } else {
            // Chroma - Luma Rectangular 2D Mesh
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(1.25f)
                    .background(Color(0xFF16171C), RoundedCornerShape(4.dp))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    .pointerInput(Unit) {
                        var lastDownMs = 0L
                        awaitEachGesture {
                            val firstEv = awaitPointerEvent()
                            if (size.width <= 8 || size.height <= 8) return@awaitEachGesture
                            val curNode = latestWarperNode
                            val curSpec = curNode.colorWarper
                            val cols = curSpec.chromaColumns.coerceIn(3, 17)
                            val rows = curSpec.lumaRows.coerceIn(3, 11)

                            if (firstEv.buttons.isSecondaryPressed) {
                                firstEv.changes.forEach { it.consume() }
                                latestOnUpdateWarperNode(curNode.copy(colorWarper = curSpec.copy(chromaLumaPoints = emptyList())))
                                return@awaitEachGesture
                            }

                            val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                            down.consume()
                            val now = down.uptimeMillis
                            if (now - lastDownMs in 1L..280L) {
                                lastDownMs = 0L
                                val col = ((down.position.x / size.width) * (cols - 1)).roundToInt().coerceIn(0, cols - 1)
                                val row = ((1f - down.position.y / size.height) * (rows - 1)).roundToInt().coerceIn(0, rows - 1)
                                val existing = curSpec.chromaLumaPoints.firstOrNull { it.spoke == col && it.ring == row }
                                val nextPt = if (existing != null) existing.copy(pinned = !existing.pinned) else WarperMeshPoint(ring = row, spoke = col, pinned = true)
                                val nextPts = curSpec.chromaLumaPoints.filterNot { it.spoke == col && it.ring == row } + nextPt
                                latestOnUpdateWarperNode(curNode.copy(colorWarper = curSpec.copy(chromaLumaPoints = nextPts)))
                                return@awaitEachGesture
                            }
                            lastDownMs = now

                            val activeCol = ((down.position.x / size.width) * (cols - 1)).roundToInt().coerceIn(0, cols - 1)
                            val activeRow = ((1f - down.position.y / size.height) * (rows - 1)).roundToInt().coerceIn(0, rows - 1)

                            fun applyMeshDrag(pos: Offset) {
                                val liveNode = latestWarperNode
                                val liveSpec = liveNode.colorWarper
                                val existing = liveSpec.chromaLumaPoints.firstOrNull { it.spoke == activeCol && it.ring == activeRow }
                                if (existing?.pinned == true) return
                                val dc = (pos.x / size.width) - (activeCol.toFloat() / (cols - 1))
                                val dl = (1f - pos.y / size.height) - (activeRow.toFloat() / (rows - 1))
                                val nextPts = liveSpec.chromaLumaPoints.filterNot { it.spoke == activeCol && it.ring == activeRow } +
                                    WarperMeshPoint(ring = activeRow, spoke = activeCol, dAngleOrChroma = dc.coerceIn(-0.35f, 0.35f), dRadiusOrLuma = dl.coerceIn(-0.35f, 0.35f))
                                latestOnUpdateWarperNode(liveNode.copy(colorWarper = liveSpec.copy(chromaLumaPoints = nextPts)))
                            }

                            applyMeshDrag(down.position)

                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                if (!ch.pressed) break
                                if (size.width > 8 && size.height > 8 && ch.position.x.isFinite() && ch.position.y.isFinite()) {
                                    ch.consume()
                                    applyMeshDrag(ch.position)
                                }
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                    if (size.width <= 8f || size.height <= 8f) return@Canvas
                    val cols = spec.chromaColumns.coerceIn(3, 17)
                    val rows = spec.lumaRows.coerceIn(3, 11)
                    for (r in 0 until rows) {
                        val p = Path()
                        for (c in 0 until cols) {
                            val pt = spec.chromaLumaPoints.firstOrNull { it.spoke == c && it.ring == r }
                            val nx = (c.toFloat() / (cols - 1) + (pt?.dAngleOrChroma ?: 0f)).coerceIn(0f, 1f)
                            val ny = (r.toFloat() / (rows - 1) + (pt?.dRadiusOrLuma ?: 0f)).coerceIn(0f, 1f)
                            val px = nx * size.width
                            val py = (1f - ny) * size.height
                            if (c == 0) p.moveTo(px, py) else p.lineTo(px, py)
                            drawCircle(if (pt != null) ResolveColors.CoralRed else Color(0xFF8892A6), radius = 2.6f, center = Offset(px, py))
                        }
                        drawPath(p, Color(0xFF474A57), style = Stroke(1f))
                    }
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ColorWarperMode.entries.forEach { m ->
                    ResolvePillButton(
                        text = if (m == ColorWarperMode.HUE_SAT) "Hue - Sat" else "Chroma - Luma",
                        isPrimaryAccent = spec.mode == m,
                        height = 19.dp,
                        onClick = { onUpdateNode(node.copy(colorWarper = spec.copy(mode = m))) }
                    )
                }
            }
            if (isHueSat) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Grid:", fontSize = 9.sp, color = ResolveColors.TextMuted)
                    listOf(6, 8, 12, 16).forEach { sp ->
                        ResolvePillButton(
                            text = "$sp",
                            isPrimaryAccent = spokes == sp,
                            height = 18.dp,
                            onClick = { onUpdateNode(node.copy(colorWarper = spec.copy(gridSpokes = sp))) }
                        )
                    }
                }
                ResolveParameterSlider("Hue Warp (°)", node.warperHueShift, -90f..90f, { onUpdateNode(node.copy(warperHueShift = it)) }, 0f, 1)
                ResolveParameterSlider("Chroma Scale", node.warperChromaScale, 0.2f..2.0f, { onUpdateNode(node.copy(warperChromaScale = it)) }, 1f)
            } else {
                ResolveParameterSlider("Axis Angle (°)", spec.chromaAxisAngleDeg, 0f..180f, { onUpdateNode(node.copy(colorWarper = spec.copy(chromaAxisAngleDeg = it))) }, 0f, 1)
            }
            ResolveParameterSlider("Low Range", spec.lowRange, 0f..100f, { onUpdateNode(node.copy(colorWarper = spec.copy(lowRange = it))) }, 0f, 1)
            ResolveParameterSlider("High Range", spec.highRange, 0f..100f, { onUpdateNode(node.copy(colorWarper = spec.copy(highRange = it))) }, 100f, 1)
            ResolvePillButton(
                text = "Reset Web",
                height = 20.dp,
                onClick = {
                    onUpdateNode(node.copy(warperHueShift = 0f, warperChromaScale = 1f, colorWarper = ColorWarperSpec(mode = spec.mode)))
                }
            )
        }
    }
}

