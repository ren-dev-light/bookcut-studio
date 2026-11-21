/**
 * Center Grading Palettes (Part 2) — HSL/RGB/3D Qualifier, PowerWindow, Tracker, Blur, Key & Sizing (`ui.color`).
 *
 * Provides `QualifierPaletteView` (HSL/RGB/Luma/3D keyers + Matte Finesse clean black/white/blur/in-out
 * ratio), multi-shape `PowerWindowPaletteView` (Circle, Linear, Polygon, Curve, Gradient + Inside/Outside
 * softness), template-matching `correlatePowerWindowPatch` & `TrackerPaletteView` (Forward/Reverse point
 * tracking + Pan/Tilt/Zoom/Rotate clip stabilizer), `BlurSharpenPaletteView` (Radius/Ratio/Coring/Mist),
 * `KeyOutputPaletteView`, 5-mode `NodeSizingPaletteView`, and `Stereo3DPaletteView`.
 *
 * 日本語 (Japanese):
 * BookCut Studio 中央グレーディングパレット後半（クオリファイア・ウィンドウ・トラッカー・ブラー・キー・サイジング） (`ui.color`)。
 * マット調整を備えた `QualifierPaletteView`、複数シェイプ追加・ソフトネス制御に対応する `PowerWindowPaletteView`、
 * 正規化相互相関パッチ追跡 (`correlatePowerWindowPatch`) とスタビライザーを統合した `TrackerPaletteView`、
 * ブラー／シャープ／ミスト調整 `BlurSharpenPaletteView`、キー入出力ゲイン `KeyOutputPaletteView`、
 * 5モード対応 `NodeSizingPaletteView`、およびステレオ3Dパレットを提供します。
 */
package io.github.bookcut.studio.ui.color

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.SizingPaletteMode
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Secondary HSL / RGB / Luminance / 3D qualifier keyer with Hue/Sat/Lum center-width-softness bars and Matte Finesse cleanup sliders.
 * 日本語: 色相・彩度・輝度の中心／幅／ソフトネス調整とマットクリーンアップ機能を備えるセカンダリ・クオリファイアパレット。
 */
@Composable
internal fun QualifierPaletteView(
    node: ColorNode,
    highlightMatte: Boolean,
    onToggleHighlightMatte: () -> Unit,
    qualifierEyedropperActive: Boolean,
    onToggleQualifierEyedropper: () -> Unit,
    highlightMode: HighlightViewMode = HighlightViewMode.OFF,
    onCycleHighlightMode: (() -> Unit)? = null,
    qualifierPickerMode: String = "Select",
    onSelectQualifierPickerMode: (String) -> Unit = {},
    onUpdateNode: (ColorNode) -> Unit
) {
    val q = node.qualifier
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Top Header: Enable + Qualifier Mode (HSL / RGB / LUM / 3D) + Picker (Select / +Add / -Sub) + Highlight + Invert
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Checkbox(
                checked = q.enabled,
                onCheckedChange = { onUpdateNode(node.copy(qualifier = q.copy(enabled = it))) },
                modifier = Modifier.size(15.dp),
                colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
            )
            QualifierMode.entries.forEach { m ->
                ResolvePillButton(
                    text = m.label,
                    isPrimaryAccent = q.mode == m,
                    height = 19.dp,
                    onClick = { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, mode = m))) }
                )
            }
            Row(
                modifier = Modifier
                    .height(19.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (qualifierEyedropperActive) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
                    .border(0.5.dp, if (qualifierEyedropperActive) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable(onClick = onToggleQualifierEyedropper)
                    .padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(Icons.Default.Colorize, contentDescription = "Qualifier Eyedropper", tint = Color.White, modifier = Modifier.size(10.dp))
                Text(if (qualifierEyedropperActive) "Picker ON" else "Picker", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
            listOf("Select" to "Sel", "Add" to "+Add", "Subtract" to "-Sub").forEach { (modeKey, lbl) ->
                ResolvePillButton(
                    text = lbl,
                    isPrimaryAccent = qualifierEyedropperActive && qualifierPickerMode == modeKey,
                    height = 19.dp,
                    onClick = {
                        onSelectQualifierPickerMode(modeKey)
                        if (!qualifierEyedropperActive) onToggleQualifierEyedropper()
                    }
                )
            }
            ResolvePillButton(
                text = if (highlightMatte) "Hi: ${if (highlightMode == HighlightViewMode.OFF) "Color" else highlightMode.label}" else "Highlight (H)",
                isPrimaryAccent = highlightMatte,
                height = 19.dp,
                onClick = {
                    if (onCycleHighlightMode != null) onCycleHighlightMode() else onToggleHighlightMatte()
                }
            )
            ResolvePillButton(
                text = if (q.invert) "Inverted" else "Invert",
                isPrimaryAccent = q.invert,
                height = 19.dp,
                onClick = { onUpdateNode(node.copy(qualifier = q.copy(invert = !q.invert))) }
            )
        }

        when (q.mode) {
            QualifierMode.HSL -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Brush.horizontalGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = q.hueEnabled, onCheckedChange = { onUpdateNode(node.copy(qualifier = q.copy(hueEnabled = it))) }, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Hue", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = q.satEnabled, onCheckedChange = { onUpdateNode(node.copy(qualifier = q.copy(satEnabled = it))) }, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Sat", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = q.lumEnabled, onCheckedChange = { onUpdateNode(node.copy(qualifier = q.copy(lumEnabled = it))) }, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Lum", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                    }
                }
                ResolveParameterSlider("Hue Center", q.hueCenter, 0f..360f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, hueCenter = it))) }, 20f, 1)
                ResolveParameterSlider("Hue Width", q.hueWidth, 2f..180f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, hueWidth = it))) }, 35f, 1)
                ResolveParameterSlider("Hue Soft", q.hueSoftness, 0f..90f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, hueSoftness = it))) }, 10f, 1)
                ResolveParameterSlider("Sat Low", q.satLow, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, satLow = it))) }, 15f, 1)
                ResolveParameterSlider("Sat High", q.satHigh, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, satHigh = it))) }, 100f, 1)
                ResolveParameterSlider("Lum Low", q.lumLow, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, lumLow = it))) }, 10f, 1)
                ResolveParameterSlider("Lum High", q.lumHigh, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, lumHigh = it))) }, 95f, 1)
            }
            QualifierMode.RGB -> {
                ResolveParameterSlider("Red Low", q.redLow, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, redLow = it))) }, 0f, 1)
                ResolveParameterSlider("Red High", q.redHigh, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, redHigh = it))) }, 100f, 1)
                ResolveParameterSlider("Green Low", q.greenLow, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, greenLow = it))) }, 0f, 1)
                ResolveParameterSlider("Green High", q.greenHigh, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, greenHigh = it))) }, 100f, 1)
                ResolveParameterSlider("Blue Low", q.blueLow, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, blueLow = it))) }, 0f, 1)
                ResolveParameterSlider("Blue High", q.blueHigh, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, blueHigh = it))) }, 100f, 1)
            }
            QualifierMode.LUM -> {
                ResolveParameterSlider("Lum Low", q.lumLow, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, lumLow = it))) }, 10f, 1)
                ResolveParameterSlider("Lum High", q.lumHigh, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, lumHigh = it))) }, 95f, 1)
                ResolveParameterSlider("Lum Soft", q.lumSoftness, 0f..50f, { onUpdateNode(node.copy(qualifier = q.copy(enabled = true, lumSoftness = it))) }, 10f, 1)
            }
            QualifierMode.THREE_D -> {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("3D Swatches (${q.swatches3D.size}):", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                    q.swatches3D.forEachIndexed { idx, sw ->
                        Box(
                            modifier = Modifier
                                .height(20.dp)
                                .background(Color(sw.r.coerceIn(0f, 1f), sw.g.coerceIn(0f, 1f), sw.b.coerceIn(0f, 1f)), RoundedCornerShape(3.dp))
                                .border(1.dp, if (sw.isSubtract) ResolveColors.CoralRed else Color.White, RoundedCornerShape(3.dp))
                                .clickable {
                                    val rem = q.swatches3D.filterIndexed { i, _ -> i != idx }
                                    onUpdateNode(node.copy(qualifier = q.copy(swatches3D = rem)))
                                }
                                .padding(horizontal = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (sw.isSubtract) "-#${idx + 1}" else "+#${idx + 1}", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                    ResolvePillButton("Clear 3D", height = 18.dp, onClick = {
                        onUpdateNode(node.copy(qualifier = q.copy(swatches3D = emptyList())))
                    })
                }
            }
        }

        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
        Text("Matte Finesse", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
        ResolveParameterSlider("Pre-Filter", q.preFilter, 0f..20f, { onUpdateNode(node.copy(qualifier = q.copy(preFilter = it))) }, 0f, 1)
        ResolveParameterSlider("Clean Black", q.cleanBlack, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(cleanBlack = it))) }, 0f, 1)
        ResolveParameterSlider("Clean White", q.cleanWhite, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(cleanWhite = it))) }, 0f, 1)
        ResolveParameterSlider("Matte Blur", q.blurRadius, 0f..50f, { onUpdateNode(node.copy(qualifier = q.copy(blurRadius = it))) }, 0f, 1)
        ResolveParameterSlider("In/Out Ratio", q.inOutRatio, -100f..100f, { onUpdateNode(node.copy(qualifier = q.copy(inOutRatio = it))) }, 0f, 1)
        ResolveParameterSlider("Denoise", q.denoise, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(denoise = it))) }, 0f, 1)
        ResolveParameterSlider("Black Clip", q.blackClip, 0f..95f, { onUpdateNode(node.copy(qualifier = q.copy(blackClip = it))) }, 0f, 1)
        ResolveParameterSlider("White Clip", q.whiteClip, 5f..100f, { onUpdateNode(node.copy(qualifier = q.copy(whiteClip = it))) }, 100f, 1)
        ResolveParameterSlider("Post-Filter", q.postFilter, 0f..20f, { onUpdateNode(node.copy(qualifier = q.copy(postFilter = it))) }, 0f, 1)
        ResolveParameterSlider("Despill", q.despill, 0f..100f, { onUpdateNode(node.copy(qualifier = q.copy(despill = it))) }, 0f, 1)
        ResolveParameterSlider("Qual Gain", node.qualifierKeyGain, 0f..2f, { onUpdateNode(node.copy(qualifierKeyGain = it)) }, 1f, 2)
        ResolveParameterSlider("Qual Offset", node.qualifierKeyOffset, -1f..1f, { onUpdateNode(node.copy(qualifierKeyOffset = it)) }, 0f, 2)
    }
}

/**
 * Geometric mask palette supporting Circle, Linear, Polygon, Curve, and Gradient PowerWindows with multi-window stacking and inside/outside softness.
 * 日本語: 円形・線形・ポリゴン・曲線・グラデーションの各種PowerWindowの追加・3D回転・内外ソフトネス調整を行うウィンドウパレット。
 */
@Composable
internal fun PowerWindowPaletteView(
    node: ColorNode,
    showPowerWindowOverlay: Boolean,
    onTogglePowerWindowOverlay: () -> Unit,
    onUpdateNode: (ColorNode) -> Unit
) {
    var activeWinIdx by remember { mutableIntStateOf(0) }
    val allWins = listOf(node.powerWindow) + node.extraPowerWindows
    val safeIdx = activeWinIdx.coerceIn(0, allWins.lastIndex)
    val pw = allWins[safeIdx]

    fun updateActiveWindow(updated: PowerWindowSpec) {
        if (safeIdx == 0) {
            onUpdateNode(node.copy(powerWindow = updated))
        } else {
            val extras = node.extraPowerWindows.toMutableList()
            if (safeIdx - 1 in extras.indices) {
                extras[safeIdx - 1] = updated
                onUpdateNode(node.copy(extraPowerWindows = extras))
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Multi-Window Stack Selector (Win 1, Win 2..., + Add Window, Convert to Bezier)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            allWins.forEachIndexed { idx, w ->
                ResolvePillButton(
                    text = "Win ${idx + 1}${if (w.isSubtractMask) " (Mask)" else ""}",
                    isPrimaryAccent = safeIdx == idx,
                    height = 19.dp,
                    onClick = { activeWinIdx = idx }
                )
            }
            ResolvePillButton(
                text = "+ Add Win",
                height = 19.dp,
                onClick = {
                    val newWin = PowerWindowSpec(
                        id = "win_${allWins.size + 1}",
                        enabled = true,
                        shape = PowerWindowShape.CIRCLE,
                        centerX = 0.5f,
                        centerY = 0.5f
                    )
                    onUpdateNode(node.copy(extraPowerWindows = node.extraPowerWindows + newWin))
                    activeWinIdx = allWins.size
                }
            )
            if (pw.shape != PowerWindowShape.CURVE) {
                ResolvePillButton(
                    text = "Convert to Bezier",
                    height = 19.dp,
                    onClick = {
                        val panOff = pw.pan / 100f
                        val tiltOff = -pw.tilt / 100f
                        val winCx = pw.centerX + panOff
                        val winCy = pw.centerY + tiltOff
                        val rad = (pw.rotate * PI.toFloat()) / 180f
                        val cosA = cos(rad)
                        val sinA = sin(rad)
                        val aspectMod = (pw.aspect / 50f).coerceIn(0.1f, 4f)
                        val cosPitch = cos((pw.pitch * PI.toFloat()) / 180f).coerceAtLeast(0.15f)
                        val cosYaw = cos((pw.yaw * PI.toFloat()) / 180f).coerceAtLeast(0.15f)
                        val rx = (pw.sizeX * aspectMod * cosYaw).coerceIn(0.03f, 0.95f)
                        val ry = (pw.sizeY * cosPitch).coerceIn(0.03f, 0.95f)
                        val convertedPts = if (pw.shape == PowerWindowShape.CIRCLE) {
                            (0 until 8).map { k ->
                                val ang = (k * 2.0 * PI / 8.0).toFloat()
                                val lx = cos(ang) * rx
                                val ly = sin(ang) * ry
                                val gx = (winCx + lx * cosA - ly * sinA).coerceIn(0.02f, 0.98f)
                                val gy = (winCy + lx * sinA + ly * cosA).coerceIn(0.02f, 0.98f)
                                CurveControlPoint(gx, gy)
                            }
                        } else if (pw.points.size >= 3) {
                            pw.points
                        } else {
                            listOf(-rx to -ry, rx to -ry, rx to ry, -rx to ry).map { (lx, ly) ->
                                val gx = (winCx + lx * cosA - ly * sinA).coerceIn(0.02f, 0.98f)
                                val gy = (winCy + lx * sinA + ly * cosA).coerceIn(0.02f, 0.98f)
                                CurveControlPoint(gx, gy)
                            }
                        }
                        updateActiveWindow(
                            pw.copy(
                                enabled = true,
                                shape = PowerWindowShape.CURVE,
                                centerX = winCx.coerceIn(0f, 1f),
                                centerY = winCy.coerceIn(0f, 1f),
                                pan = 0f,
                                tilt = 0f,
                                pitch = 0f,
                                yaw = 0f,
                                points = convertedPts,
                                rotate = 0f
                            )
                        )
                    }
                )
            }
            if (safeIdx > 0) {
                ResolvePillButton(
                    text = "- Del",
                    height = 19.dp,
                    onClick = {
                        val extras = node.extraPowerWindows.filterIndexed { i, _ -> i != safeIdx - 1 }
                        activeWinIdx = (safeIdx - 1).coerceAtLeast(0)
                        onUpdateNode(node.copy(extraPowerWindows = extras))
                    }
                )
            }
        }

        // 5 Power Window Shape Cards: Linear, Circle, Polygon, Curve, Gradient
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PowerWindowShape.entries.forEach { shape ->
                val selected = pw.enabled && pw.shape == shape
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(23.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (selected) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                        .border(1.dp, if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            val nextEnabled = if (pw.shape == shape) !pw.enabled else true
                            val defaultPoly = if ((shape == PowerWindowShape.POLYGON || shape == PowerWindowShape.CURVE) && pw.points.isEmpty()) {
                                listOf(
                                    CurveControlPoint(0.35f, 0.30f),
                                    CurveControlPoint(0.65f, 0.30f),
                                    CurveControlPoint(0.65f, 0.70f),
                                    CurveControlPoint(0.35f, 0.70f)
                                )
                            } else pw.points
                            updateActiveWindow(pw.copy(enabled = nextEnabled, shape = shape, points = defaultPoly))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(shape.label, fontSize = 10.sp, color = ResolveColors.TextPrimary)
                }
            }
        }

        ResolveParameterSlider("Center X", pw.centerX, 0f..1f, { updateActiveWindow(pw.copy(enabled = true, centerX = it)) }, 0.5f)
        ResolveParameterSlider("Center Y", pw.centerY, 0f..1f, { updateActiveWindow(pw.copy(enabled = true, centerY = it)) }, 0.5f)
        ResolveParameterSlider("Pan", pw.pan, -50f..50f, { updateActiveWindow(pw.copy(enabled = true, pan = it)) }, 0f, 1)
        ResolveParameterSlider("Tilt", pw.tilt, -50f..50f, { updateActiveWindow(pw.copy(enabled = true, tilt = it)) }, 0f, 1)
        ResolveParameterSlider("Size X", pw.sizeX, 0.05f..1f, { updateActiveWindow(pw.copy(enabled = true, sizeX = it)) }, 0.35f)
        ResolveParameterSlider("Size Y", pw.sizeY, 0.05f..1f, { updateActiveWindow(pw.copy(enabled = true, sizeY = it)) }, 0.35f)
        ResolveParameterSlider("Aspect", pw.aspect, 10f..90f, { updateActiveWindow(pw.copy(aspect = it)) }, 50f, 1)
        ResolveParameterSlider("Pitch", pw.pitch, -75f..75f, { updateActiveWindow(pw.copy(enabled = true, pitch = it)) }, 0f, 1)
        ResolveParameterSlider("Yaw", pw.yaw, -75f..75f, { updateActiveWindow(pw.copy(enabled = true, yaw = it)) }, 0f, 1)
        ResolveParameterSlider("Softness", pw.softness, 0f..50f, { updateActiveWindow(pw.copy(softness = it)) }, 12f, 1)
        ResolveParameterSlider(
            "Inside Soft",
            if (pw.insideSoftness >= 0f) pw.insideSoftness else pw.softness,
            0f..50f,
            { updateActiveWindow(pw.copy(insideSoftness = it)) },
            12f,
            1
        )
        ResolveParameterSlider(
            "Outside Soft",
            if (pw.outsideSoftness >= 0f) pw.outsideSoftness else pw.softness,
            0f..50f,
            { updateActiveWindow(pw.copy(outsideSoftness = it)) },
            12f,
            1
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ResolveParameterSlider(
                    "Soft 1",
                    if (pw.softEdge1 >= 0f) pw.softEdge1 else pw.softness,
                    0f..50f,
                    { updateActiveWindow(pw.copy(softEdge1 = it)) },
                    12f,
                    1
                )
                ResolveParameterSlider(
                    "Soft 2",
                    if (pw.softEdge2 >= 0f) pw.softEdge2 else pw.softness,
                    0f..50f,
                    { updateActiveWindow(pw.copy(softEdge2 = it)) },
                    12f,
                    1
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ResolveParameterSlider(
                    "Soft 3",
                    if (pw.softEdge3 >= 0f) pw.softEdge3 else pw.softness,
                    0f..50f,
                    { updateActiveWindow(pw.copy(softEdge3 = it)) },
                    12f,
                    1
                )
                ResolveParameterSlider(
                    "Soft 4",
                    if (pw.softEdge4 >= 0f) pw.softEdge4 else pw.softness,
                    0f..50f,
                    { updateActiveWindow(pw.copy(softEdge4 = it)) },
                    12f,
                    1
                )
            }
        }
        ResolveParameterSlider("Rotate", pw.rotate, -180f..180f, { updateActiveWindow(pw.copy(rotate = it)) }, 0f, 1)
        ResolveParameterSlider("Opacity", pw.opacity, 0f..100f, { updateActiveWindow(pw.copy(opacity = it)) }, 100f, 0)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = pw.invert,
                    onCheckedChange = { updateActiveWindow(pw.copy(invert = it)) },
                    modifier = Modifier.size(16.dp),
                    colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                )
                Spacer(Modifier.width(4.dp))
                Text("Invert", fontSize = 10.sp, color = ResolveColors.TextSecondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = pw.isSubtractMask,
                    onCheckedChange = { updateActiveWindow(pw.copy(isSubtractMask = it)) },
                    modifier = Modifier.size(16.dp),
                    colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                )
                Spacer(Modifier.width(4.dp))
                Text("Holdout Mask", fontSize = 10.sp, color = ResolveColors.TextSecondary)
            }
            ResolvePillButton(
                text = if (showPowerWindowOverlay) "Wireframe ON" else "Wireframe OFF",
                isPrimaryAccent = showPowerWindowOverlay,
                height = 20.dp,
                onClick = onTogglePowerWindowOverlay
            )
        }
    }
}

/**
 * Normalized Zero-Mean SAD/SSD Patch Correlation helper for Cloud Tracker.
 * Searches +/- [searchRadius] around `(refCx, refCy)` in a `96x54` decoded thumbnail frame.
 * 日本語: 正規化相互相関（SAD探索＋パラボラサブピクセル補間）によりフレーム間のPowerWindowパッチ移動量を算出するトラッキング関数。
 */
internal fun correlatePowerWindowPatch(
    refPixels: IntArray,
    targetPixels: IntArray,
    width: Int,
    height: Int,
    normCx: Float,
    normCy: Float,
    patchRadius: Int = 4,
    searchRadius: Int = 10
): Triple<Float, Float, Float> {
    if (width <= 8 || height <= 8 || refPixels.size < width * height || targetPixels.size < width * height) {
        return Triple(normCx.coerceIn(0.05f, 0.95f), normCy.coerceIn(0.05f, 0.95f), 1f)
    }
    val cxPx = ((if (normCx.isFinite()) normCx else 0.5f) * (width - 1)).roundToInt().coerceIn(patchRadius, width - 1 - patchRadius)
    val cyPx = ((if (normCy.isFinite()) normCy else 0.5f) * (height - 1)).roundToInt().coerceIn(patchRadius, height - 1 - patchRadius)

    val side = patchRadius * 2 + 1
    val patchCount = side * side
    val refLuma = FloatArray(patchCount)
    val refR = FloatArray(patchCount)
    val refG = FloatArray(patchCount)
    val refB = FloatArray(patchCount)
    var refMean = 0f
    var idx = 0
    for (py in -patchRadius..patchRadius) {
        val y = (cyPx + py).coerceIn(0, height - 1)
        for (px in -patchRadius..patchRadius) {
            val x = (cxPx + px).coerceIn(0, width - 1)
            val argb = refPixels[y * width + x]
            val r = ((argb ushr 16) and 0xFF) / 255f
            val g = ((argb ushr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f
            val yVal = 0.2126f * r + 0.7152f * g + 0.0722f * b
            refR[idx] = r
            refG[idx] = g
            refB[idx] = b
            refLuma[idx] = yVal
            refMean += yVal
            idx++
        }
    }
    refMean /= patchCount.toFloat()
    var refVariance = 0f
    for (i in 0 until patchCount) {
        val d = refLuma[i] - refMean
        refVariance += d * d
    }

    // Flat/textureless patch fallback: hold steady with high stability
    if (refVariance < 1e-5f) {
        return Triple(normCx.coerceIn(0.05f, 0.95f), normCy.coerceIn(0.05f, 0.95f), 0.92f)
    }

    val candScores = FloatArray((searchRadius * 2 + 1) * (searchRadius * 2 + 1)) { Float.MAX_VALUE }
    val searchSide = searchRadius * 2 + 1
    var bestScore = Float.MAX_VALUE
    var bestDx = 0
    var bestDy = 0

    for (dy in -searchRadius..searchRadius) {
        val candCy = cyPx + dy
        if (candCy < patchRadius || candCy >= height - patchRadius) continue
        for (dx in -searchRadius..searchRadius) {
            val candCx = cxPx + dx
            if (candCx < patchRadius || candCx >= width - patchRadius) continue

            var candMean = 0f
            for (py in -patchRadius..patchRadius) {
                val rowOff = (candCy + py) * width
                for (px in -patchRadius..patchRadius) {
                    val argb = targetPixels[rowOff + candCx + px]
                    val r = ((argb ushr 16) and 0xFF) / 255f
                    val g = ((argb ushr 8) and 0xFF) / 255f
                    val b = (argb and 0xFF) / 255f
                    candMean += 0.2126f * r + 0.7152f * g + 0.0722f * b
                }
            }
            candMean /= patchCount.toFloat()

            var ssd = 0f
            var k = 0
            for (py in -patchRadius..patchRadius) {
                val rowOff = (candCy + py) * width
                for (px in -patchRadius..patchRadius) {
                    val argb = targetPixels[rowOff + candCx + px]
                    val r = ((argb ushr 16) and 0xFF) / 255f
                    val g = ((argb ushr 8) and 0xFF) / 255f
                    val b = (argb and 0xFF) / 255f
                    val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                    val dl = (luma - candMean) - (refLuma[k] - refMean)
                    val dc = abs(r - refR[k]) + abs(g - refG[k]) + abs(b - refB[k])
                    ssd += dl * dl + 0.12f * dc * dc
                    k++
                }
            }
            // Tiny tie-breaker bias toward zero motion so static shots never jitter
            val regScore = (ssd / patchCount.toFloat()) + 0.00015f * (dx * dx + dy * dy)
            candScores[(dy + searchRadius) * searchSide + (dx + searchRadius)] = regScore
            if (regScore < bestScore) {
                bestScore = regScore
                bestDx = dx
                bestDy = dy
            }
        }
    }

    // Parabolic sub-pixel refinement
    var subDx = bestDx.toFloat()
    var subDy = bestDy.toFloat()
    if (abs(bestDx) < searchRadius) {
        val sL = candScores[(bestDy + searchRadius) * searchSide + (bestDx - 1 + searchRadius)]
        val sC = bestScore
        val sR = candScores[(bestDy + searchRadius) * searchSide + (bestDx + 1 + searchRadius)]
        val denom = 2f * (sL - 2f * sC + sR)
        if (sL < Float.MAX_VALUE * 0.5f && sR < Float.MAX_VALUE * 0.5f && abs(denom) > 1e-6f) {
            subDx += ((sL - sR) / denom).coerceIn(-0.5f, 0.5f)
        }
    }
    if (abs(bestDy) < searchRadius) {
        val sU = candScores[(bestDy - 1 + searchRadius) * searchSide + (bestDx + searchRadius)]
        val sC = bestScore
        val sD = candScores[(bestDy + 1 + searchRadius) * searchSide + (bestDx + searchRadius)]
        val denom = 2f * (sU - 2f * sC + sD)
        if (sU < Float.MAX_VALUE * 0.5f && sD < Float.MAX_VALUE * 0.5f && abs(denom) > 1e-6f) {
            subDy += ((sU - sD) / denom).coerceIn(-0.5f, 0.5f)
        }
    }

    val newCx = ((cxPx + subDx) / (width - 1).toFloat()).coerceIn(0.05f, 0.95f)
    val newCy = ((cyPx + subDy) / (height - 1).toFloat()).coerceIn(0.05f, 0.95f)
    val confidence = (1f - sqrt(bestScore.coerceAtLeast(0f)) * 2.5f).coerceIn(0.15f, 0.99f)
    return Triple(newCx, newCy, confidence)
}

/**
 * Point-correlation window tracker (`Forward` / `Reverse` / `Stop`), Track vs. Clip frame offset curve, and multi-mode Clip Stabilizer.
 * 日本語: パッチ相関による順方向／逆方向モーショントラッキング、軌跡カーブ表示、およびクリップスタビライザーを提供するトラッカーパレット。
 */
@Composable
internal fun TrackerPaletteView(
    node: ColorNode,
    activeClip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    playheadFrame: Long,
    inputScalingPreset: InputScalingPreset,
    onUpdateNode: (ColorNode) -> Unit,
    onSeekFrame: (Long) -> Unit,
    onStabilizeClip: ((ColorTrackerSpec) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tr = node.tracker
    val mode = tr.mode
    val clipMode = !tr.frameMode
    var isTracking by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Ready — ZSSD 9×9 Patch Correlation") }
    var stabModeMenu by remember { mutableStateOf(false) }

    val latestNode by rememberUpdatedState(node)
    val latestClipId by rememberUpdatedState(activeClip?.id)
    val latestOnUpdateNode by rememberUpdatedState(onUpdateNode)
    val latestOnStabilize by rememberUpdatedState(onStabilizeClip)
    val latestOnSeek by rememberUpdatedState(onSeekFrame)

    fun runPatchTracker(forward: Boolean, forStabilizer: Boolean = false) {
        if (isTracking) return
        val clip = activeClip
        if (clip == null) {
            val pw = node.powerWindow
            onUpdateNode(node.copy(powerWindow = pw.copy(enabled = true)))
            statusText = "Enabled Power Window (no active clip)"
            return
        }

        isTracking = true
        val startClipId = clip.id
        val startNodeId = node.id
        val startPw = node.powerWindow
        val startTlFrame = if (forStabilizer) {
            clip.recordStartFrame
        } else {
            playheadFrame.coerceIn(
                clip.recordStartFrame,
                (clip.recordEndFrame - 1L).coerceAtLeast(clip.recordStartFrame)
            )
        }
        val startLocal = (startTlFrame - clip.recordStartFrame).coerceAtLeast(0L)
        val existingAtStart = tr.trackedCenterOffsets[startLocal]
        val initCx = (existingAtStart?.x ?: if (forStabilizer) 0.5f else if (startPw.centerX.isFinite()) startPw.centerX else 0.5f).coerceIn(0.05f, 0.95f)
        val initCy = (existingAtStart?.y ?: if (forStabilizer) 0.5f else if (startPw.centerY.isFinite()) startPw.centerY else 0.5f).coerceIn(0.05f, 0.95f)
        val maxSteps = if (forStabilizer || clipMode) clip.durationFrames.coerceIn(1L, 600L).toInt() else 1

        scope.launch(Dispatchers.Default) {
            try {
                val tw = 96
                val th = 54
                var curCx = initCx
                var curCy = initCy
                var curFrame = startTlFrame
                var lastConf = 0.98f
                var stepsTracked = 0
                val updatedMap = tr.trackedCenterOffsets.toMutableMap()
                updatedMap[startLocal] = CurveControlPoint(initCx, initCy)

                var refPixels = RealMediaDecoder.decodeFramePixels(
                    context = context,
                    item = mediaItem,
                    frameIndex = clip.computeSourceFrameAt(curFrame),
                    width = tw,
                    height = th,
                    scalingPreset = inputScalingPreset,
                    precision = DecodePrecision.FAST_SCRUB
                )

                for (step in 1..maxSteps) {
                    val nextFrame = if (forward) curFrame + 1L else curFrame - 1L
                    if (nextFrame < clip.recordStartFrame || nextFrame >= clip.recordEndFrame) break
                    val nextPixels = RealMediaDecoder.decodeFramePixels(
                        context = context,
                        item = mediaItem,
                        frameIndex = clip.computeSourceFrameAt(nextFrame),
                        width = tw,
                        height = th,
                        scalingPreset = inputScalingPreset,
                        precision = DecodePrecision.FAST_SCRUB
                    )
                    val (rawCx, rawCy, conf) = correlatePowerWindowPatch(
                        refPixels = refPixels,
                        targetPixels = nextPixels,
                        width = tw,
                        height = th,
                        normCx = curCx,
                        normCy = curCy
                    )
                    val trackedCx = if (tr.panEnabled) rawCx else curCx
                    val trackedCy = if (tr.tiltEnabled) rawCy else curCy
                    curCx = trackedCx
                    curCy = trackedCy
                    curFrame = nextFrame
                    lastConf = conf
                    refPixels = nextPixels
                    updatedMap[(curFrame - clip.recordStartFrame).coerceAtLeast(0L)] = CurveControlPoint(curCx, curCy)
                    stepsTracked++
                }

                val updatedTracker = tr.copy(trackedCenterOffsets = updatedMap.toSortedMap())
                withContext(Dispatchers.Main) {
                    if (latestClipId != startClipId || latestNode.id != startNodeId) {
                        statusText = "Tracking cancelled (clip or node changed)"
                        return@withContext
                    }
                    val curNode = latestNode
                    val curPw = curNode.powerWindow
                    if (forStabilizer && latestOnStabilize != null) {
                        latestOnStabilize?.invoke(updatedTracker)
                        statusText = "Stabilized ${updatedMap.size} frames (${tr.stabilizerMode}, Smooth ${"%.2f".format(tr.smooth)})"
                    } else {
                        latestOnUpdateNode(
                            curNode.copy(
                                tracker = updatedTracker,
                                powerWindow = curPw.copy(
                                    enabled = true,
                                    centerX = if (curPw.centerX.isFinite()) curPw.centerX else initCx,
                                    centerY = if (curPw.centerY.isFinite()) curPw.centerY else initCy
                                )
                            )
                        )
                        if (stepsTracked > 0 && !forStabilizer) {
                            latestOnSeek(curFrame)
                            statusText = "Tracked $stepsTracked fr (${updatedMap.size} pts) -> (${"%.3f".format(curCx)}, ${"%.3f".format(curCy)}) • ${(lastConf * 100f).roundToInt()}%"
                        } else {
                            statusText = "At clip boundary (${"%.3f".format(curCx)}, ${"%.3f".format(curCy)})"
                        }
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    isTracking = false
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("Window", "Stabilizer", "FX").forEach { m ->
                    ResolvePillButton(
                        text = m,
                        isPrimaryAccent = mode == m,
                        height = 19.dp,
                        onClick = { onUpdateNode(node.copy(tracker = tr.copy(mode = m))) }
                    )
                }
            }
            if (mode != "Stabilizer") {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ResolvePillButton("Clip", isPrimaryAccent = clipMode, height = 19.dp, onClick = { onUpdateNode(node.copy(tracker = tr.copy(frameMode = false))) })
                    ResolvePillButton("Frame", isPrimaryAccent = !clipMode, height = 19.dp, onClick = { onUpdateNode(node.copy(tracker = tr.copy(frameMode = true))) })
                }
            } else {
                Box {
                    ResolvePillButton("Mode: ${tr.stabilizerMode} v", isPrimaryAccent = true, height = 19.dp, onClick = { stabModeMenu = true })
                    DropdownMenu(expanded = stabModeMenu, onDismissRequest = { stabModeMenu = false }, containerColor = ResolveColors.PanelHeaderBg) {
                        listOf("Perspective", "Similarity", "Translation").forEach { sm ->
                            DropdownMenuItem(
                                text = { Text(sm, fontSize = 11.sp) },
                                onClick = {
                                    stabModeMenu = false
                                    onUpdateNode(node.copy(tracker = tr.copy(stabilizerMode = sm)))
                                }
                            )
                        }
                    }
                }
            }
        }

        if (mode == "Stabilizer") {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = tr.cameraLock,
                        onCheckedChange = { onUpdateNode(node.copy(tracker = tr.copy(cameraLock = it))) },
                        modifier = Modifier.size(15.dp),
                        colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("Camera Lock", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = tr.stabilizeZoom,
                        onCheckedChange = { onUpdateNode(node.copy(tracker = tr.copy(stabilizeZoom = it))) },
                        modifier = Modifier.size(15.dp),
                        colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                    )
                    Spacer(Modifier.width(3.dp))
                    Text("Zoom", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                }
                Text("Track Pts: ${tr.trackedCenterOffsets.size}", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.FairlightEqCyan)
            }
            ResolveParameterSlider(
                label = "Smooth",
                value = tr.smooth,
                valueRange = 0f..1f,
                onValueChange = { onUpdateNode(node.copy(tracker = tr.copy(smooth = it))) },
                defaultValue = 0.25f,
                decimals = 2,
                enabled = !tr.cameraLock
            )
            ResolveParameterSlider(
                label = "Strength",
                value = tr.strength,
                valueRange = -1f..1f,
                onValueChange = { onUpdateNode(node.copy(tracker = tr.copy(strength = it))) },
                defaultValue = 1.0f,
                decimals = 2
            )
            Text(statusText, fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.FairlightEqCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ResolvePillButton(
                    text = if (isTracking) "Analyzing..." else "Stabilize",
                    isPrimaryAccent = true,
                    height = 20.dp,
                    onClick = {
                        if (tr.trackedCenterOffsets.size >= 2) {
                            onStabilizeClip?.invoke(tr)
                            statusText = "Applied Stabilizer (${tr.stabilizerMode}, ${tr.trackedCenterOffsets.size} frames)"
                        } else {
                            runPatchTracker(forward = true, forStabilizer = true)
                        }
                    }
                )
                ResolvePillButton(
                    text = "Re-Track & Stabilize",
                    height = 20.dp,
                    onClick = { runPatchTracker(forward = true, forStabilizer = true) }
                )
            }
        } else {
            // Window / FX Cloud Tracker: Interactive Pan / Tilt / Zoom / Rotate / 3D Checkboxes
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    Triple("Pan", tr.panEnabled) { v: Boolean -> tr.copy(panEnabled = v) },
                    Triple("Tilt", tr.tiltEnabled) { v: Boolean -> tr.copy(tiltEnabled = v) },
                    Triple("Zoom", tr.zoomEnabled) { v: Boolean -> tr.copy(zoomEnabled = v) },
                    Triple("Rotate", tr.rotateEnabled) { v: Boolean -> tr.copy(rotateEnabled = v) },
                    Triple("3D", tr.perspective3D) { v: Boolean -> tr.copy(perspective3D = v) }
                ).forEach { (lbl, checked, mut) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onUpdateNode(node.copy(tracker = mut(it))) },
                            modifier = Modifier.size(14.dp),
                            colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(lbl, fontSize = 9.sp, color = ResolveColors.TextSecondary)
                    }
                }
            }
            Text(
                text = "$statusText • Keyframes: ${tr.trackedCenterOffsets.size}",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.FairlightEqCyan,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ResolvePillButton(
                    text = if (isTracking) "Tracking..." else "<< Track Reverse",
                    height = 20.dp,
                    onClick = { runPatchTracker(forward = false) }
                )
                ResolvePillButton(
                    text = if (isTracking) "Tracking..." else "Track Forward >>",
                    isPrimaryAccent = true,
                    height = 20.dp,
                    onClick = { runPatchTracker(forward = true) }
                )
                if (tr.trackedCenterOffsets.isNotEmpty()) {
                    ResolvePillButton(
                        text = "Clear Track",
                        height = 20.dp,
                        onClick = {
                            onUpdateNode(node.copy(tracker = tr.copy(trackedCenterOffsets = emptyMap())))
                            statusText = "Cleared motion track"
                        }
                    )
                }
            }
        }
    }
}

/**
 * Blur / Sharpen / Mist Palette:
 * Radius = 0.50 is UNITY! (< 0.50 sharpens, > 0.50 blurs!)
 * 日本語: YRGBチャンネル別のブラー半径・縦横比・シャープネス（スケーリング／コアリング）・ミスト効果を調整するブラー／シャープパレット。
 */
@Composable
internal fun BlurSharpenPaletteView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BlurPaletteMode.entries.forEach { bm ->
                ResolvePillButton(
                    text = bm.label,
                    isPrimaryAccent = node.blurMode == bm,
                    height = 19.dp,
                    onClick = { onUpdateNode(node.copy(blurMode = bm)) }
                )
            }
            ResolvePillButton(
                text = if (node.blurGangRgb) "Gang RGB" else "Per-Ch RGB",
                isPrimaryAccent = node.blurGangRgb,
                height = 19.dp,
                onClick = { onUpdateNode(node.copy(blurGangRgb = !node.blurGangRgb)) }
            )
            Text(
                text = when {
                    abs(node.blurRadius - 0.50f) < 0.005f && node.blurGangRgb -> "Unity (0.50)"
                    node.blurRadius < 0.50f -> "Sharpening (<0.50)"
                    else -> "Blurring (>0.50)"
                },
                fontSize = 9.sp,
                color = ResolveColors.CoralRed
            )
        }

        val radiusLabel = if (node.blurMode == BlurPaletteMode.SHARPEN) "Radius (<0.50)" else "Radius"
        if (node.blurGangRgb) {
            ResolveParameterSlider(
                label = radiusLabel,
                value = node.blurRadius.coerceIn(0.05f, 1.50f),
                valueRange = 0.05f..1.50f,
                onValueChange = { onUpdateNode(node.copy(blurRadius = it, blurRadiusR = it, blurRadiusG = it, blurRadiusB = it)) },
                defaultValue = 0.50f,
                decimals = 2
            )
        } else {
            ResolveParameterSlider("Radius R", node.blurRadiusR.coerceIn(0.05f, 1.50f), 0.05f..1.50f, { onUpdateNode(node.copy(blurRadiusR = it)) }, 0.50f, 2)
            ResolveParameterSlider("Radius G", node.blurRadiusG.coerceIn(0.05f, 1.50f), 0.05f..1.50f, { onUpdateNode(node.copy(blurRadiusG = it)) }, 0.50f, 2)
            ResolveParameterSlider("Radius B", node.blurRadiusB.coerceIn(0.05f, 1.50f), 0.05f..1.50f, { onUpdateNode(node.copy(blurRadiusB = it)) }, 0.50f, 2)
        }
        ResolveParameterSlider("H/V Ratio", node.blurHvRatio, 0f..1f, { onUpdateNode(node.copy(blurHvRatio = it)) }, 0.50f, 2)
        ResolveParameterSlider("Scaling", node.blurScaling, 0f..1f, { onUpdateNode(node.copy(blurScaling = it)) }, 0.25f, 2)
        if (node.blurMode == BlurPaletteMode.SHARPEN) {
            ResolveParameterSlider("Level", node.sharpenLevel, 0f..1f, { onUpdateNode(node.copy(sharpenLevel = it)) }, 0f, 2)
            ResolveParameterSlider("Coring Soft", node.sharpenCoringSoftness, 0f..1f, { onUpdateNode(node.copy(sharpenCoringSoftness = it)) }, 0f, 2)
        } else if (node.blurMode == BlurPaletteMode.MIST) {
            ResolveParameterSlider("Mist Mix", node.blurMix, 0f..100f, { onUpdateNode(node.copy(blurMix = it)) }, 100f, 0)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ResolvePillButton("Sharpen (0.25)", height = 19.dp, onClick = { onUpdateNode(node.copy(blurRadius = 0.25f, blurRadiusR = 0.25f, blurRadiusG = 0.25f, blurRadiusB = 0.25f)) })
            ResolvePillButton("Unity (0.50)", isPrimaryAccent = abs(node.blurRadius - 0.50f) < 0.005f, height = 19.dp, onClick = { onUpdateNode(node.copy(blurRadius = 0.50f, blurRadiusR = 0.50f, blurRadiusG = 0.50f, blurRadiusB = 0.50f)) })
            ResolvePillButton("Soft Blur (0.85)", height = 19.dp, onClick = { onUpdateNode(node.copy(blurRadius = 0.85f, blurRadiusR = 0.85f, blurRadiusG = 0.85f, blurRadiusB = 0.85f)) })
        }
    }
}

/**
 * Node alpha/key input-output gain, offset, blur, and inversion controls.
 * 日本語: ノードのキー入力／キー出力のゲイン・オフセット・反転・ブラーを制御するキーパレット。
 */
@Composable
internal fun KeyOutputPaletteView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit
) {
    var compExpanded by remember { mutableStateOf(false) }
    var keyMixExpanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("Key Palette — Key Input / Qualifier / Key Output", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Key Input", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                ResolveParameterSlider("In Gain", node.keyInputGain, 0f..2f, { onUpdateNode(node.copy(keyInputGain = it)) }, 1.00f)
                ResolveParameterSlider("In Offset", node.keyInputOffset, -1f..1f, { onUpdateNode(node.copy(keyInputOffset = it)) }, 0.00f)
                ResolveParameterSlider("In Blur", node.keyInputBlur, 0f..40f, { onUpdateNode(node.copy(keyInputBlur = it)) }, 0.00f, 1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = node.keyInputInvert, onCheckedChange = { onUpdateNode(node.copy(keyInputInvert = it)) }, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Invert Key In", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Qualifier & Key Output", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                ResolveParameterSlider("Qual Gain", node.qualifierKeyGain, 0f..2f, { onUpdateNode(node.copy(qualifierKeyGain = it)) }, 1.00f)
                ResolveParameterSlider("Qual Offset", node.qualifierKeyOffset, -1f..1f, { onUpdateNode(node.copy(qualifierKeyOffset = it)) }, 0.00f)
                ResolveParameterSlider("Out Gain", node.keyOutputGain, 0f..2f, { onUpdateNode(node.copy(keyOutputGain = it)) }, 1.00f)
                ResolveParameterSlider("Key Offset", node.keyOutputOffset, -1f..1f, { onUpdateNode(node.copy(keyOutputOffset = it)) }, 0.00f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = node.keyOutputInvert, onCheckedChange = { onUpdateNode(node.copy(keyOutputInvert = it)) }, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Invert Key Out", fontSize = 9.sp, color = ResolveColors.TextSecondary)
                }
            }
        }
        if (node.type == ColorNodeType.LAYER_MIXER) {
            Box {
                ResolvePillButton(
                    text = "Layer Composite Mode: ${node.layerCompositeMode.displayName} v",
                    isPrimaryAccent = true,
                    onClick = { compExpanded = true }
                )
                DropdownMenu(
                    expanded = compExpanded,
                    onDismissRequest = { compExpanded = false },
                    containerColor = ResolveColors.PanelHeaderBg
                ) {
                    CompositeMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.displayName, fontSize = 11.sp) },
                            onClick = {
                                compExpanded = false
                                onUpdateNode(node.copy(layerCompositeMode = mode))
                            }
                        )
                    }
                }
            }
        }
        if (node.type == ColorNodeType.KEY_MIXER) {
            Box {
                ResolvePillButton(
                    text = "Key Mixer Mode: ${node.keyMixerMode.label} v",
                    isPrimaryAccent = true,
                    onClick = { keyMixExpanded = true }
                )
                DropdownMenu(
                    expanded = keyMixExpanded,
                    onDismissRequest = { keyMixExpanded = false },
                    containerColor = ResolveColors.PanelHeaderBg
                ) {
                    KeyMixerMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.label, fontSize = 11.sp) },
                            onClick = {
                                keyMixExpanded = false
                                onUpdateNode(node.copy(keyMixerMode = mode))
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * 5-mode Sizing palette (`Input`, `Node`, `Output`, `Edit`, `Reference`) controlling Pan, Tilt, Zoom, Rotate, Pitch, Yaw, Flip, and Output Blanking.
 * 日本語: 5つのサイジング階層（`Input` / `Node` / `Output` / `Edit` / `Reference`）と出力ブランキングを制御するサイジングパレット。
 */
@Composable
internal fun NodeSizingPaletteView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit,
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
    onUpdateReferenceSizing: ((ColorSizingSpec) -> Unit)? = null
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // 5 Sizing Sub-Modes: Edit, Input, Output, Node, Reference
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SizingPaletteMode.entries.forEach { sm ->
                val shortName = when (sm) {
                    SizingPaletteMode.EDIT -> "Edit"
                    SizingPaletteMode.INPUT -> "Input"
                    SizingPaletteMode.OUTPUT -> "Output"
                    SizingPaletteMode.NODE -> "Node"
                    SizingPaletteMode.REFERENCE -> "Reference"
                }
                ResolvePillButton(
                    text = shortName,
                    isPrimaryAccent = sizingMode == sm,
                    height = 19.dp,
                    onClick = { onSelectSizingMode(sm) }
                )
            }
        }

        when (sizingMode) {
            SizingPaletteMode.EDIT -> {
                val p = editClipProps ?: TimelineClipProperties()
                Text("Edit Sizing (Synced with Edit Inspector)", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                ResolveParameterSlider("Zoom", p.zoomX, 0.25f..4f, { z -> onUpdateEditClipProps?.invoke(p.copy(zoomX = z, zoomY = if (p.zoomGang) z else p.zoomY)) }, 1f)
                ResolveParameterSlider("Pan", p.positionX, -960f..960f, { onUpdateEditClipProps?.invoke(p.copy(positionX = it)) }, 0f, 1)
                ResolveParameterSlider("Tilt", p.positionY, -540f..540f, { onUpdateEditClipProps?.invoke(p.copy(positionY = it)) }, 0f, 1)
                ResolveParameterSlider("Rotate", p.rotationAngle, -180f..180f, { onUpdateEditClipProps?.invoke(p.copy(rotationAngle = it)) }, 0f, 1)
                ResolveParameterSlider("Pitch", p.pitch, -80f..80f, { onUpdateEditClipProps?.invoke(p.copy(pitch = it)) }, 0f, 1)
                ResolveParameterSlider("Yaw", p.yaw, -80f..80f, { onUpdateEditClipProps?.invoke(p.copy(yaw = it)) }, 0f, 1)
            }
            SizingPaletteMode.NODE -> {
                Text("Node Sizing (Step #25)", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                ResolveParameterSlider("Zoom", node.nodeZoom, 0.25f..4f, { onUpdateNode(node.copy(nodeZoom = it)) }, 1f)
                ResolveParameterSlider("Pan", node.nodePan, -500f..500f, { onUpdateNode(node.copy(nodePan = it)) }, 0f, 1)
                ResolveParameterSlider("Tilt", node.nodeTilt, -500f..500f, { onUpdateNode(node.copy(nodeTilt = it)) }, 0f, 1)
                ResolveParameterSlider("Rotate", node.nodeRotate, -180f..180f, { onUpdateNode(node.copy(nodeRotate = it)) }, 0f, 1)
                ResolveParameterSlider("Width", node.nodeWidthScale, 0.25f..4f, { onUpdateNode(node.copy(nodeWidthScale = it)) }, 1f)
                ResolveParameterSlider("Height", node.nodeHeightScale, 0.25f..4f, { onUpdateNode(node.copy(nodeHeightScale = it)) }, 1f)
                ResolveParameterSlider("Pitch", node.nodePitch, -80f..80f, { onUpdateNode(node.copy(nodePitch = it)) }, 0f, 1)
                ResolveParameterSlider("Yaw", node.nodeYaw, -80f..80f, { onUpdateNode(node.copy(nodeYaw = it)) }, 0f, 1)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ResolvePillButton("Flip H", isPrimaryAccent = node.nodeFlipH, height = 18.dp, onClick = { onUpdateNode(node.copy(nodeFlipH = !node.nodeFlipH)) })
                    ResolvePillButton("Flip V", isPrimaryAccent = node.nodeFlipV, height = 18.dp, onClick = { onUpdateNode(node.copy(nodeFlipV = !node.nodeFlipV)) })
                }
            }
            else -> {
                val curSpec = when (sizingMode) {
                    SizingPaletteMode.INPUT -> inputSizing
                    SizingPaletteMode.OUTPUT -> outputSizing
                    else -> referenceSizing
                }
                fun emitSpec(next: ColorSizingSpec) {
                    when (sizingMode) {
                        SizingPaletteMode.INPUT -> onUpdateInputSizing?.invoke(next)
                        SizingPaletteMode.OUTPUT -> onUpdateOutputSizing?.invoke(next, outputBlankingRatio)
                        else -> onUpdateReferenceSizing?.invoke(next)
                    }
                }
                Text(sizingMode.label, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                if (sizingMode == SizingPaletteMode.OUTPUT) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Blanking:", fontSize = 8.sp, color = ResolveColors.TextMuted)
                        listOf(0f to "Off", 1.33f to "1.33", 1.66f to "1.66", 1.77f to "1.77", 1.85f to "1.85", 2.00f to "2.00", 2.35f to "2.35", 2.39f to "2.39", 2.40f to "2.40").forEach { (ratio, lbl) ->
                            ResolvePillButton(
                                text = lbl,
                                isPrimaryAccent = abs(outputBlankingRatio - ratio) < 0.008f,
                                height = 17.dp,
                                onClick = { onUpdateOutputSizing?.invoke(curSpec, ratio) }
                            )
                        }
                    }
                }
                ResolveParameterSlider("Zoom", curSpec.zoom, 0.25f..4f, { emitSpec(curSpec.copy(zoom = it)) }, 1f)
                ResolveParameterSlider("Pan", curSpec.pan, -500f..500f, { emitSpec(curSpec.copy(pan = it)) }, 0f, 1)
                ResolveParameterSlider("Tilt", curSpec.tilt, -500f..500f, { emitSpec(curSpec.copy(tilt = it)) }, 0f, 1)
                ResolveParameterSlider("Rotate", curSpec.rotate, -180f..180f, { emitSpec(curSpec.copy(rotate = it)) }, 0f, 1)
                ResolveParameterSlider("Width", curSpec.widthScale, 0.25f..4f, { emitSpec(curSpec.copy(widthScale = it)) }, 1f)
                ResolveParameterSlider("Height", curSpec.heightScale, 0.25f..4f, { emitSpec(curSpec.copy(heightScale = it)) }, 1f)
                ResolveParameterSlider("Pitch", curSpec.pitch, -80f..80f, { emitSpec(curSpec.copy(pitch = it)) }, 0f, 1)
                ResolveParameterSlider("Yaw", curSpec.yaw, -80f..80f, { emitSpec(curSpec.copy(yaw = it)) }, 0f, 1)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResolvePillButton("Flip H", isPrimaryAccent = curSpec.flipH, height = 18.dp, onClick = { emitSpec(curSpec.copy(flipH = !curSpec.flipH)) })
                    ResolvePillButton("Flip V", isPrimaryAccent = curSpec.flipV, height = 18.dp, onClick = { emitSpec(curSpec.copy(flipV = !curSpec.flipV)) })
                    ResolvePillButton("Reset", height = 18.dp, onClick = {
                        if (sizingMode == SizingPaletteMode.OUTPUT) onUpdateOutputSizing?.invoke(ColorSizingSpec(), 0f) else emitSpec(ColorSizingSpec())
                    })
                }
            }
        }
    }
}

@Composable
internal fun Stereo3DPaletteView() {
    Box(modifier = Modifier.fillMaxSize().padding(14.dp), contentAlignment = Alignment.Center) {
        Text("Stereoscopic 3D controls are inactive on 2D Mono timelines.", fontSize = 11.sp, color = ResolveColors.TextDisabled)
    }
}

