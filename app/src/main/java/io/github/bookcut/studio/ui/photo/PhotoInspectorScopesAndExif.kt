/**
 * Photo Lab Right Inspector — Live 10-Bit Scopes, RAW/Primary Grading, Studio FX, EXIF & `.cube` Export (`ui.photo`).
 *
 * Hosts `PhotoRightInspectorPanel` combining `PhotoEmbeddedScopeWidget` (live 0..1023 Histogram, Parade,
 * Waveform, and Vectorscope), `PhotoRawInspectorTab` (Kelvin White Balance, Tint, Exposure, Highlight Recovery),
 * `PhotoPrimaryGradingControls` (Contrast, Pivot, Shadows, Highlights, Clarity, Vibrance, Saturation synced to
 * `ColorNodeGraph`), `PhotoEffectsInspectorTab`, `PhotoFileExifTab` / `PhotoExifMetadataSplitPanel` camera telemetry
 * cards, and `GeneratedCubeLutDialog` for exporting photo looks as standard 33-point `.cube` 3D LUTs.
 *
 * 日本語 (Japanese):
 * BookCut Studio フォトラボ右インスペクタ（10bitライブスコープ・RAW／基本現像・FX・EXIF情報・`.cube` 書き出し） (`ui.photo`)。
 * 0..1023スケールのヒストグラム／パレード／波形／ベクトルスコープを描画する `PhotoEmbeddedScopeWidget`、
 * RAW現像タブ `PhotoRawInspectorTab`、ノードグラフと双方向同期する基本色調補正 `PhotoPrimaryGradingControls`、
 * エフェクト管理タブ `PhotoEffectsInspectorTab`、カメラ撮影情報カード `PhotoExifMetadataSplitPanel`、
 * および現像ルックを33点 `.cube` 3D LUTとして書き出す `GeneratedCubeLutDialog` を提供します。
 */
package io.github.bookcut.studio.ui.photo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.color.ScopeAnalysisResult
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import java.util.UUID
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// ============================================================================
// 6. RIGHT PHOTO INSPECTOR (`RAW | Photo | Effects | File` + Live 0..1023 Scope)
// ============================================================================

/**
 * Right Photo Lab inspector hosting the embedded live 10-bit scope and `RAW` | `Photo` | `Effects` | `File` tabs.
 * 日本語: 上部10bitライブスコープと `RAW` / `Photo` / `Effects` / `File` の4タブを備えるフォトラボ右インスペクタ。
 */
@Composable
internal fun PhotoRightInspectorPanel(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    selectedPhoto: MediaPoolItem?,
    activeVersion: PhotoGradeVersion,
    scopeAnalysis: ScopeAnalysisResult,
    onMutateVersion: (String?, (PhotoGradeVersion) -> PhotoGradeVersion) -> Unit,
    onGenerateCubeLut: () -> Unit,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val isRawStill = selectedPhoto?.isRawStill == true
    val activeTab = state.photoInspectorTab

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        ResolvePanelHeader(title = selectedPhoto?.name ?: "No Photo Selected")

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .background(ResolveColors.PanelHeaderBg),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val tabs = listOf(
                Triple("RAW", Icons.Default.Camera, isRawStill),
                Triple("Photo", Icons.Default.Image, true),
                Triple("Effects", Icons.Default.AutoFixHigh, true),
                Triple("File", Icons.Default.Description, true)
            )
            tabs.forEach { (tabName, tabIcon, tabEnabled) ->
                val isSelected = activeTab == tabName
                val fgColor = when {
                    !tabEnabled -> ResolveColors.TextDisabled
                    isSelected -> ResolveColors.TextPrimary
                    else -> ResolveColors.TextMuted
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .width(72.dp)
                        .fillMaxHeight()
                        .clickable(enabled = tabEnabled) {
                            controller.updateUi { it.copy(photoInspectorTab = tabName) }
                        }
                        .padding(top = 4.dp)
                ) {
                    Icon(imageVector = tabIcon, contentDescription = tabName, tint = fgColor, modifier = Modifier.size(14.dp))
                    Text(text = tabName, fontSize = 10.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal, color = fgColor)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(if (isSelected && tabEnabled) ResolveColors.CoralRed else Color.Transparent)
                    )
                }
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            when (activeTab) {
                "RAW" -> {
                    PhotoRawInspectorTab(
                        raw = activeVersion.rawSettings,
                        enabled = isRawStill,
                        onUpdateRaw = { newRaw ->
                            onMutateVersion(null) { it.copy(rawSettings = newRaw) }
                        }
                    )
                }
                "Effects" -> {
                    PhotoEffectsInspectorTab(
                        effects = activeVersion.appliedEffects,
                        onUpdateEffects = { nextEffects ->
                            onMutateVersion("Updated Photo Effects") { it.copy(appliedEffects = nextEffects) }
                        }
                    )
                }
                "File" -> {
                    PhotoFileExifTab(selectedPhoto = selectedPhoto, project = project)
                }
                else -> {
                    PhotoEmbeddedScopeWidget(
                        scopeType = state.photoScopeType,
                        analysis = scopeAnalysis,
                        onChangeScopeType = { nextType -> controller.updateUi { it.copy(photoScopeType = nextType) } }
                    )

                    PhotoPrimaryGradingControls(
                        version = activeVersion,
                        onMutateVersion = onMutateVersion,
                        onGenerateCubeLut = onGenerateCubeLut
                    )
                }
            }
        }
    }
}

/**
 * Compact 0..1023 10-bit live scope widget switching between YRGB Histogram, RGB Parade, Luma Waveform, and Vectorscope.
 * 日本語: YRGBヒストグラム・RGBパレード・輝度波形・ベクトルスコープを0..1023スケールでリアルタイム描画する埋め込みスコープ。
 */
@Composable
internal fun PhotoEmbeddedScopeWidget(
    scopeType: ScopeViewType,
    analysis: ScopeAnalysisResult,
    onChangeScopeType: (ScopeViewType) -> Unit
) {
    var scopeDropdownOpen by remember { mutableStateOf(false) }
    var scopeContextMenuOpen by remember { mutableStateOf(false) }
    var scopeContextMenuOffset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .desktopContextMenu { offset ->
                scopeContextMenuOffset = offset
                scopeContextMenuOpen = true
            }
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ResolveColors.PanelHeaderBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Scopes", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
            Box {
                Row(
                    modifier = Modifier.clickable { scopeDropdownOpen = true },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(scopeType.displayName, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                    Icon(Icons.Default.ExpandMore, contentDescription = "Scope Type", tint = ResolveColors.TextMuted, modifier = Modifier.size(14.dp))
                }
                DropdownMenu(
                    expanded = scopeDropdownOpen,
                    onDismissRequest = { scopeDropdownOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    ScopeViewType.entries.forEach { st ->
                        DropdownMenuItem(
                            text = { Text(st.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                scopeDropdownOpen = false
                                onChangeScopeType(st)
                            }
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.PureBlack)
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("0", "128", "256", "384", "512", "640", "768", "896", "1023").forEach { tick ->
                Text(tick, fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFB38E22))
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(128.dp)
                .background(ResolveColors.PureBlack)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas

            for (g in 0..8) {
                val gx = (g / 8f) * w
                drawLine(ResolveColors.ScopeGraticule, Offset(gx, 0f), Offset(gx, h), 1f)
            }

            when (scopeType) {
                ScopeViewType.HISTOGRAM -> {
                    val maxBin = maxOf(
                        analysis.histogramR.maxOrNull() ?: 1,
                        analysis.histogramG.maxOrNull() ?: 1,
                        analysis.histogramB.maxOrNull() ?: 1,
                        analysis.histogramLuma.maxOrNull() ?: 1
                    ).coerceAtLeast(1)

                    fun drawHistChannel(bins: IntArray, color: Color, yBandTop: Float, yBandBottom: Float) {
                        if (bins.isEmpty()) return
                        val bandH = (yBandBottom - yBandTop).coerceAtLeast(8f)
                        val path = Path()
                        for (i in 0..255) {
                            val x = (i / 255f) * w
                            val countVal = if (i in bins.indices) bins[i] else 0
                            val norm = (countVal.toFloat() / maxBin.toFloat()).coerceIn(0f, 1f)
                            val y = yBandBottom - (norm * bandH)
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(path, color = color, style = Stroke(width = 1.3f))
                    }

                    drawHistChannel(analysis.histogramLuma, ResolveColors.ScopeLuma.copy(alpha = 0.35f), 2f, h - 2f)
                    drawHistChannel(analysis.histogramR, ResolveColors.ScopeRed, 2f, h * 0.33f)
                    drawHistChannel(analysis.histogramG, ResolveColors.ScopeGreen, h * 0.34f, h * 0.66f)
                    drawHistChannel(analysis.histogramB, ResolveColors.ScopeBlue, h * 0.67f, h - 2f)
                }
                ScopeViewType.PARADE -> {
                    val cols = analysis.paradeCols.coerceAtLeast(1)
                    val bins = analysis.paradeBins.coerceAtLeast(1)
                    val thirdW = w / 3f
                    for (c in 0 until cols) {
                        for (b in 0 until bins) {
                            val idx = b * cols + c
                            val y = h - (b.toFloat() / (bins - 1).coerceAtLeast(1)) * h
                            if (idx in analysis.paradeR.indices && analysis.paradeR[idx] > 0) {
                                drawCircle(ResolveColors.ScopeRed.copy(alpha = 0.65f), 1.2f, Offset((c.toFloat() / cols) * thirdW, y))
                            }
                            if (idx in analysis.paradeG.indices && analysis.paradeG[idx] > 0) {
                                drawCircle(ResolveColors.ScopeGreen.copy(alpha = 0.65f), 1.2f, Offset(thirdW + (c.toFloat() / cols) * thirdW, y))
                            }
                            if (idx in analysis.paradeB.indices && analysis.paradeB[idx] > 0) {
                                drawCircle(ResolveColors.ScopeBlue.copy(alpha = 0.65f), 1.2f, Offset(2f * thirdW + (c.toFloat() / cols) * thirdW, y))
                            }
                        }
                    }
                }
                ScopeViewType.WAVEFORM -> {
                    val cols = analysis.paradeCols.coerceAtLeast(1)
                    val bins = analysis.paradeBins.coerceAtLeast(1)
                    for (c in 0 until cols) {
                        val x = (c.toFloat() / cols) * w
                        for (b in 0 until bins) {
                            val wfIdx = b * cols + c
                            if (wfIdx in analysis.waveformLuma.indices && analysis.waveformLuma[wfIdx] > 0) {
                                val y = h - (b.toFloat() / (bins - 1).coerceAtLeast(1)) * h
                                drawCircle(ResolveColors.ScopeLuma.copy(alpha = 0.65f), 1.2f, Offset(x, y))
                            }
                        }
                    }
                }
                ScopeViewType.VECTORSCOPE -> {
                    val cx = w * 0.5f
                    val cy = h * 0.5f
                    val rad = min(w, h) * 0.45f
                    drawCircle(ResolveColors.ScopeGraticule, radius = rad, center = Offset(cx, cy), style = Stroke(1f))
                    val iRad = Math.toRadians(VideoScopesEngine.SKIN_TONE_I_LINE_ANGLE_DEG.toDouble())
                    drawLine(Color(0x88E67E22), Offset(cx, cy), Offset(cx + (rad * cos(iRad)).toFloat(), cy - (rad * sin(iRad)).toFloat()), 1.2f)
                    val dim = analysis.vectorscopeDim.coerceAtLeast(2)
                    val halfDim = (dim / 2f).coerceAtLeast(1f)
                    for (vy in 0 until dim) {
                        for (vx in 0 until dim) {
                            val vsIdx = vy * dim + vx
                            if (vsIdx in analysis.vectorscopeBins.indices && analysis.vectorscopeBins[vsIdx] > 0) {
                                val px = cx + ((vx - halfDim) / halfDim) * rad
                                val py = cy + ((vy - halfDim) / halfDim) * rad
                                drawCircle(ResolveColors.ScopeGreen.copy(alpha = 0.65f), 1.3f, Offset(px, py))
                            }
                        }
                    }
                }
                ScopeViewType.CIE_CHROMATICITY -> {
                    val locus = VideoScopesEngine.SPECTRAL_LOCUS_XY
                    if (locus.size >= 4) {
                        val locusPath = Path()
                        for (k in locus.indices step 2) {
                            val lx = (locus[k] / VideoScopesEngine.CIE_MAX_X) * w
                            val ly = h - (locus[k + 1] / VideoScopesEngine.CIE_MAX_Y) * h
                            if (k == 0) locusPath.moveTo(lx, ly) else locusPath.lineTo(lx, ly)
                        }
                        locusPath.close()
                        drawPath(locusPath, ResolveColors.ScopeGraticule, style = Stroke(1.2f))
                    }
                    val tri = ColorScienceEngine.gamutTriangleChromaticities(ResolveColorSpace.REC_709)
                    val triPath = Path().apply {
                        moveTo((tri[0] / VideoScopesEngine.CIE_MAX_X) * w, h - (tri[1] / VideoScopesEngine.CIE_MAX_Y) * h)
                        lineTo((tri[2] / VideoScopesEngine.CIE_MAX_X) * w, h - (tri[3] / VideoScopesEngine.CIE_MAX_Y) * h)
                        lineTo((tri[4] / VideoScopesEngine.CIE_MAX_X) * w, h - (tri[5] / VideoScopesEngine.CIE_MAX_Y) * h)
                        close()
                    }
                    drawPath(triPath, Color(0xAA9A9BA6), style = Stroke(1f))
                    val cDim = analysis.cieDim.coerceAtLeast(2)
                    for (cyIdx in 0 until cDim) {
                        for (cxIdx in 0 until cDim) {
                            val cIdx = cyIdx * cDim + cxIdx
                            if (cIdx in analysis.cie1931Bins.indices && analysis.cie1931Bins[cIdx] > 0) {
                                val px = (cxIdx.toFloat() / (cDim - 1)) * w
                                val py = h - (cyIdx.toFloat() / (cDim - 1)) * h
                                drawCircle(ResolveColors.ScopeLuma.copy(alpha = 0.7f), 1.3f, Offset(px, py))
                            }
                        }
                    }
                }
                ScopeViewType.CIE_1976_UV -> {
                    val locusUv = VideoScopesEngine.SPECTRAL_LOCUS_UV
                    if (locusUv.size >= 4) {
                        val locusPath = Path()
                        for (k in locusUv.indices step 2) {
                            val lu = (locusUv[k] / VideoScopesEngine.CIE_MAX_U) * w
                            val lv = h - (locusUv[k + 1] / VideoScopesEngine.CIE_MAX_V) * h
                            if (k == 0) locusPath.moveTo(lu, lv) else locusPath.lineTo(lu, lv)
                        }
                        locusPath.close()
                        drawPath(locusPath, ResolveColors.ScopeGraticule, style = Stroke(1.2f))
                    }
                    val tri = ColorScienceEngine.gamutTriangleChromaticities(ResolveColorSpace.REC_709)
                    val (ru, rv) = VideoScopesEngine.xyToUvPrime(tri[0], tri[1])
                    val (gu, gv) = VideoScopesEngine.xyToUvPrime(tri[2], tri[3])
                    val (bu, bv) = VideoScopesEngine.xyToUvPrime(tri[4], tri[5])
                    val triPath = Path().apply {
                        moveTo((ru / VideoScopesEngine.CIE_MAX_U) * w, h - (rv / VideoScopesEngine.CIE_MAX_V) * h)
                        lineTo((gu / VideoScopesEngine.CIE_MAX_U) * w, h - (gv / VideoScopesEngine.CIE_MAX_V) * h)
                        lineTo((bu / VideoScopesEngine.CIE_MAX_U) * w, h - (bv / VideoScopesEngine.CIE_MAX_V) * h)
                        close()
                    }
                    drawPath(triPath, Color(0xAA9A9BA6), style = Stroke(1f))
                    val (d65u, d65v) = VideoScopesEngine.xyToUvPrime(0.3127f, 0.3290f)
                    val wx = (d65u / VideoScopesEngine.CIE_MAX_U) * w
                    val wy = h - (d65v / VideoScopesEngine.CIE_MAX_V) * h
                    drawLine(Color(0x88FFFFFF), Offset(wx - 3f, wy), Offset(wx + 3f, wy), 1f)
                    drawLine(Color(0x88FFFFFF), Offset(wx, wy - 3f), Offset(wx, wy + 3f), 1f)
                    val cDim = analysis.cieDim.coerceAtLeast(2)
                    for (cyIdx in 0 until cDim) {
                        for (cxIdx in 0 until cDim) {
                            val cIdx = cyIdx * cDim + cxIdx
                            if (cIdx in analysis.cie1976Bins.indices && analysis.cie1976Bins[cIdx] > 0) {
                                val px = (cxIdx.toFloat() / (cDim - 1)) * w
                                val py = h - (cyIdx.toFloat() / (cDim - 1)) * h
                                drawCircle(ResolveColors.ScopeLuma.copy(alpha = 0.7f), 1.3f, Offset(px, py))
                            }
                        }
                    }
                }
            }
        }
    }

    ResolveCursorContextMenu(
        expanded = scopeContextMenuOpen,
        cursorOffsetPx = scopeContextMenuOffset,
        onDismissRequest = { scopeContextMenuOpen = false },
        items = listOf(
            ResolveContextMenuEntry(
                label = "Histogram",
                isChecked = scopeType == ScopeViewType.HISTOGRAM,
                onClick = { onChangeScopeType(ScopeViewType.HISTOGRAM) }
            ),
            ResolveContextMenuEntry(
                label = "Parade",
                isChecked = scopeType == ScopeViewType.PARADE,
                onClick = { onChangeScopeType(ScopeViewType.PARADE) }
            ),
            ResolveContextMenuEntry(
                label = "Waveform",
                isChecked = scopeType == ScopeViewType.WAVEFORM,
                onClick = { onChangeScopeType(ScopeViewType.WAVEFORM) }
            ),
            ResolveContextMenuEntry(
                label = "Vectorscope",
                isChecked = scopeType == ScopeViewType.VECTORSCOPE,
                isDividerAfter = true,
                onClick = { onChangeScopeType(ScopeViewType.VECTORSCOPE) }
            ),
            ResolveContextMenuEntry(
                label = "CIE 1931 xy",
                isChecked = scopeType == ScopeViewType.CIE_CHROMATICITY,
                onClick = { onChangeScopeType(ScopeViewType.CIE_CHROMATICITY) }
            ),
            ResolveContextMenuEntry(
                label = "CIE 1976 u'v'",
                isChecked = scopeType == ScopeViewType.CIE_1976_UV,
                onClick = { onChangeScopeType(ScopeViewType.CIE_1976_UV) }
            )
        )
    )
    }
}

// ============================================================================
// EXPANDED RAW INSPECTOR TAB
// ============================================================================

/**
 * RAW development tab controlling Kelvin Color Temperature, Tint, Exposure EV, Highlight Recovery, and Shadow Detail.
 * 日本語: 色温度（ケルビン）・ティント・露出（EV）・ハイライト復元・シャドウディテールを調整するRAW現像タブ。
 */
@Composable
internal fun PhotoRawInspectorTab(
    raw: PhotoRawSettings,
    enabled: Boolean,
    onUpdateRaw: (PhotoRawSettings) -> Unit
) {
    var wbMenuOpen by remember { mutableStateOf(false) }

    ResolveInspectorSection(
        title = "Camera Raw (32-Bit Linear Sensor)",
        enabled = enabled,
        onReset = { onUpdateRaw(PhotoRawSettings()) }
    ) {
        // Decode Quality: Full / Half / Quarter
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Decode Quality", fontSize = 10.sp, color = if (enabled) ResolveColors.TextSecondary else ResolveColors.TextDisabled, modifier = Modifier.width(86.dp))
            listOf("Full", "Half", "Quarter").forEach { dq ->
                ResolvePillButton(
                    text = dq,
                    isPrimaryAccent = raw.decodeQuality == dq,
                    enabled = enabled,
                    height = 20.dp,
                    onClick = { onUpdateRaw(raw.copy(decodeQuality = dq)) }
                )
            }
        }

        // White Balance Preset
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("White Balance", fontSize = 10.sp, color = if (enabled) ResolveColors.TextSecondary else ResolveColors.TextDisabled, modifier = Modifier.width(86.dp))
            Box(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(23.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable(enabled = enabled) { wbMenuOpen = true }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(raw.whiteBalancePreset, fontSize = 10.sp, color = if (enabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled, modifier = Modifier.weight(1f))
                    Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                }
                DropdownMenu(
                    expanded = wbMenuOpen,
                    onDismissRequest = { wbMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf(
                        "As Shot" to 5600f,
                        "Daylight (5500K)" to 5500f,
                        "Cloudy (6500K)" to 6500f,
                        "Tungsten (3200K)" to 3200f,
                        "Fluorescent (4000K)" to 4000f,
                        "Custom" to raw.colorTempKelvin
                    ).forEach { (presetName, kelvin) ->
                        DropdownMenuItem(
                            text = { Text(presetName, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                wbMenuOpen = false
                                onUpdateRaw(raw.copy(whiteBalancePreset = presetName, colorTempKelvin = kelvin))
                            }
                        )
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable(enabled = enabled) {
                onUpdateRaw(raw.copy(highlightRecovery = !raw.highlightRecovery))
            }
        ) {
            Checkbox(
                checked = raw.highlightRecovery,
                onCheckedChange = { onUpdateRaw(raw.copy(highlightRecovery = it)) },
                enabled = enabled,
                modifier = Modifier.size(16.dp),
                colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
            )
            Spacer(Modifier.width(6.dp))
            Text("Highlight Recovery", fontSize = 11.sp, color = if (enabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled)
        }

        ResolveParameterSlider("Exposure (EV)", raw.exposureEv, -5f..5f, { onUpdateRaw(raw.copy(exposureEv = it)) }, 0f, decimals = 2, enabled = enabled)
        ResolveParameterSlider("Color Temp (K)", raw.colorTempKelvin, 2000f..12000f, { onUpdateRaw(raw.copy(colorTempKelvin = it, whiteBalancePreset = "Custom")) }, 5600f, decimals = 0, enabled = enabled)
        ResolveParameterSlider("Tint", raw.tint, -150f..150f, { onUpdateRaw(raw.copy(tint = it)) }, 0f, decimals = 1, enabled = enabled)

        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        ResolveParameterSlider("Highlights", raw.highlights, -100f..100f, { onUpdateRaw(raw.copy(highlights = it)) }, 0f, decimals = 1, enabled = enabled)
        ResolveParameterSlider("Shadows", raw.shadows, -100f..100f, { onUpdateRaw(raw.copy(shadows = it)) }, 0f, decimals = 1, enabled = enabled)
        ResolveParameterSlider("Whites", raw.gain, 0.2f..3.0f, { onUpdateRaw(raw.copy(gain = it)) }, 1.0f, decimals = 2, enabled = enabled)
        ResolveParameterSlider("Blacks", raw.lift, -0.5f..0.5f, { onUpdateRaw(raw.copy(lift = it)) }, 0.0f, decimals = 2, enabled = enabled)
        ResolveParameterSlider("Contrast", raw.contrast, 0.0f..2.0f, { onUpdateRaw(raw.copy(contrast = it)) }, 1.0f, decimals = 2, enabled = enabled)

        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        ResolveParameterSlider("Clarity", raw.midtoneDetail, -100f..100f, { onUpdateRaw(raw.copy(midtoneDetail = it)) }, 0f, decimals = 1, enabled = enabled)
        ResolveParameterSlider("Vibrance", raw.colorBoost, -100f..100f, { onUpdateRaw(raw.copy(colorBoost = it)) }, 0f, decimals = 1, enabled = enabled)
        ResolveParameterSlider("Saturation", raw.saturation, 0f..100f, { onUpdateRaw(raw.copy(saturation = it)) }, 50f, decimals = 1, enabled = enabled)

        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        // Sharpness = 10.0 is unity
        ResolveParameterSlider("Sharpness", raw.sharpness, 0f..30f, { onUpdateRaw(raw.copy(sharpness = it)) }, 10f, decimals = 1, enabled = enabled)
        ResolveParameterSlider("Luma NR", raw.noiseReductionLuma, 0f..100f, { onUpdateRaw(raw.copy(noiseReductionLuma = it)) }, 0f, decimals = 1, enabled = enabled)
        ResolveParameterSlider("Chroma NR", raw.noiseReductionChroma, 0f..100f, { onUpdateRaw(raw.copy(noiseReductionChroma = it)) }, 0f, decimals = 1, enabled = enabled)
    }
}

// ============================================================================
// EXPANDED PHOTO TAB (Anchor X/Y, Crop Softness, Look Intensity, Primaries, .cube LUT)
// ============================================================================

/**
 * Primary photo tone & color sliders (Contrast, Pivot, Highlights, Shadows, Whites, Blacks, Clarity, Vibrance, Saturation) synced to the underlying node graph.
 * 日本語: コントラスト・ハイライト・シャドウ・白レベル・黒レベル・明瞭度・自然な彩度・彩度をノードグラフと同期調整する基本補正パネル。
 */
@Composable
internal fun PhotoPrimaryGradingControls(
    version: PhotoGradeVersion,
    onMutateVersion: (String?, (PhotoGradeVersion) -> PhotoGradeVersion) -> Unit,
    onGenerateCubeLut: () -> Unit
) {
    var cropRatioMenuOpen by remember { mutableStateOf(false) }
    var lookMenuOpen by remember { mutableStateOf(false) }
    val xf = version.sourceTransform
    val crop = version.sourceCropping
    val adj = version.adjustments

    // 1. Source Transform (including Anchor X / Anchor Y)
    ResolveInspectorSection(
        title = "Source Transform",
        enabled = xf.enabled,
        onToggleEnabled = { en -> onMutateVersion(null) { it.copy(sourceTransform = xf.copy(enabled = en)) } },
        initiallyExpanded = false,
        onReset = { onMutateVersion("Reset Source Transform") { it.copy(sourceTransform = PhotoSourceTransform()) } }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Zoom Gang", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(86.dp))
            Icon(
                imageVector = if (xf.zoomGang) Icons.Default.Link else Icons.Default.LinkOff,
                contentDescription = "Zoom Gang",
                tint = if (xf.zoomGang) ResolveColors.CoralRed else ResolveColors.TextMuted,
                modifier = Modifier.size(15.dp).clickable {
                    onMutateVersion(null) { it.copy(sourceTransform = xf.copy(zoomGang = !xf.zoomGang)) }
                }
            )
        }
        ResolveParameterSlider("Zoom X", xf.zoomX, 0.25f..4.0f, { v ->
            onMutateVersion(null) { it.copy(sourceTransform = xf.copy(zoomX = v, zoomY = if (xf.zoomGang) v else xf.zoomY)) }
        }, 1f, decimals = 3)
        ResolveParameterSlider("Zoom Y", xf.zoomY, 0.25f..4.0f, { v ->
            onMutateVersion(null) { it.copy(sourceTransform = xf.copy(zoomY = v, zoomX = if (xf.zoomGang) v else xf.zoomX)) }
        }, 1f, decimals = 3)
        ResolveParameterSlider("Position X", xf.panX, -1f..1f, { v -> onMutateVersion(null) { it.copy(sourceTransform = xf.copy(panX = v)) } }, 0f, decimals = 3)
        ResolveParameterSlider("Position Y", xf.tiltY, -1f..1f, { v -> onMutateVersion(null) { it.copy(sourceTransform = xf.copy(tiltY = v)) } }, 0f, decimals = 3)
        ResolveParameterSlider("Rotation Angle", xf.rotationAngle, -180f..180f, { v -> onMutateVersion(null) { it.copy(sourceTransform = xf.copy(rotationAngle = v)) } }, 0f, decimals = 2)
        ResolveParameterSlider("Anchor X", xf.anchorX, -1f..1f, { v -> onMutateVersion(null) { it.copy(sourceTransform = xf.copy(anchorX = v)) } }, 0f, decimals = 3)
        ResolveParameterSlider("Anchor Y", xf.anchorY, -1f..1f, { v -> onMutateVersion(null) { it.copy(sourceTransform = xf.copy(anchorY = v)) } }, 0f, decimals = 3)
        ResolveParameterSlider("Pitch", xf.pitch, -45f..45f, { v -> onMutateVersion(null) { it.copy(sourceTransform = xf.copy(pitch = v)) } }, 0f, decimals = 2)
        ResolveParameterSlider("Yaw", xf.yaw, -45f..45f, { v -> onMutateVersion(null) { it.copy(sourceTransform = xf.copy(yaw = v)) } }, 0f, decimals = 2)

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Flip & Orient", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(86.dp))
            ResolvePillButton("Flip H", isPrimaryAccent = xf.flipH, height = 21.dp, onClick = {
                onMutateVersion(null) { it.copy(sourceTransform = xf.copy(flipH = !xf.flipH)) }
            })
            ResolvePillButton("Flip V", isPrimaryAccent = xf.flipV, height = 21.dp, onClick = {
                onMutateVersion(null) { it.copy(sourceTransform = xf.copy(flipV = !xf.flipV)) }
            })
            ResolvePillButton("90°L", isPrimaryAccent = xf.orientation == PhotoImageOrientation.DEG_90_CCW, height = 21.dp, onClick = {
                val next = if (xf.orientation == PhotoImageOrientation.DEG_90_CCW) PhotoImageOrientation.DEG_0 else PhotoImageOrientation.DEG_90_CCW
                onMutateVersion(null) { it.copy(sourceTransform = xf.copy(orientation = next)) }
            })
            ResolvePillButton("90°R", isPrimaryAccent = xf.orientation == PhotoImageOrientation.DEG_90_CW, height = 21.dp, onClick = {
                val next = if (xf.orientation == PhotoImageOrientation.DEG_90_CW) PhotoImageOrientation.DEG_0 else PhotoImageOrientation.DEG_90_CW
                onMutateVersion(null) { it.copy(sourceTransform = xf.copy(orientation = next)) }
            })
        }
    }

    // 2. Source Cropping (including Crop Softness)
    ResolveInspectorSection(
        title = "Source Cropping",
        enabled = crop.enabled,
        onToggleEnabled = { en -> onMutateVersion(null) { it.copy(sourceCropping = crop.copy(enabled = en)) } },
        initiallyExpanded = false,
        onReset = { onMutateVersion("Reset Source Cropping") { it.copy(sourceCropping = PhotoSourceCropping()) } }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ratio", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(86.dp))
            Box(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { cropRatioMenuOpen = true }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(crop.ratio.label, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                    Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(14.dp))
                }
                DropdownMenu(
                    expanded = cropRatioMenuOpen,
                    onDismissRequest = { cropRatioMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    PhotoCropRatio.entries.forEach { ratio ->
                        DropdownMenuItem(
                            text = { Text(ratio.label, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                cropRatioMenuOpen = false
                                onMutateVersion(null) { it.copy(sourceCropping = crop.copy(enabled = true, ratio = ratio)) }
                            }
                        )
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(86.dp))
            Checkbox(
                checked = crop.lockAspectRatio,
                onCheckedChange = { locked -> onMutateVersion(null) { it.copy(sourceCropping = crop.copy(lockAspectRatio = locked)) } },
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text("Lock Aspect Ratio", fontSize = 10.sp, color = ResolveColors.TextSecondary)
        }
        ResolveParameterSlider("Crop Left", crop.cropLeft, 0f..600f, { v -> onMutateVersion(null) { it.copy(sourceCropping = crop.copy(cropLeft = v)) } }, 0f, decimals = 0)
        ResolveParameterSlider("Crop Right", crop.cropRight, 0f..600f, { v -> onMutateVersion(null) { it.copy(sourceCropping = crop.copy(cropRight = v)) } }, 0f, decimals = 0)
        ResolveParameterSlider("Crop Top", crop.cropTop, 0f..600f, { v -> onMutateVersion(null) { it.copy(sourceCropping = crop.copy(cropTop = v)) } }, 0f, decimals = 0)
        ResolveParameterSlider("Crop Bottom", crop.cropBottom, 0f..600f, { v -> onMutateVersion(null) { it.copy(sourceCropping = crop.copy(cropBottom = v)) } }, 0f, decimals = 0)
        ResolveParameterSlider("Crop Softness", crop.cropSoftness, 0f..100f, { v -> onMutateVersion(null) { it.copy(sourceCropping = crop.copy(cropSoftness = v)) } }, 0f, decimals = 1)
    }

    // 3. Source Looks + Look Intensity Slider
    ResolveInspectorSection(
        title = "Source Looks",
        enabled = version.sourceLookEnabled,
        onToggleEnabled = { en -> onMutateVersion(null) { it.copy(sourceLookEnabled = en) } },
        initiallyExpanded = true,
        onReset = {
            onMutateVersion("Reset Source Look") {
                it.copy(sourceLook = PhotoLookType.DEFAULT, sourceLookIntensity = 100f, sourceLookEnabled = true)
            }
        }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Type", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(86.dp))
            Box(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { lookMenuOpen = true }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(version.sourceLook.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                    Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(14.dp))
                }
                DropdownMenu(
                    expanded = lookMenuOpen,
                    onDismissRequest = { lookMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    PhotoLookType.entries.forEach { look ->
                        DropdownMenuItem(
                            text = { Text(look.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                lookMenuOpen = false
                                onMutateVersion("Applied Look '${look.displayName}'") {
                                    it.copy(sourceLookEnabled = true, sourceLook = look)
                                }
                            }
                        )
                    }
                }
            }
        }
        ResolveParameterSlider(
            label = "Look Intensity",
            value = version.sourceLookIntensity,
            valueRange = 0f..100f,
            onValueChange = { v -> onMutateVersion(null) { it.copy(sourceLookIntensity = v) } },
            defaultValue = 100f,
            decimals = 1,
            enabled = version.sourceLookEnabled && version.sourceLook != PhotoLookType.DEFAULT
        )
    }

    // 4. Primary Adjustments (1:1 Bidirectional Sync with Color Node 1!)
    val updateAdj: ((PhotoPrimaryAdjustments) -> PhotoPrimaryAdjustments) -> Unit = { fn ->
        onMutateVersion(null) { ver ->
            val nextAdj = fn(ver.adjustments)
            syncVersionAdjustmentsToGraph(ver, nextAdj)
        }
    }

    ResolveInspectorSection(
        title = "Adjustments",
        enabled = adj.enabled,
        onToggleEnabled = { en -> updateAdj { it.copy(enabled = en) } },
        initiallyExpanded = true,
        onReset = {
            onMutateVersion("Reset Photo Primary Adjustments") { ver ->
                syncVersionAdjustmentsToGraph(ver, PhotoPrimaryAdjustments())
            }
        }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            ResolvePillButton(
                text = "Auto Balance",
                isPrimaryAccent = adj.autoBalanced,
                height = 23.dp,
                onClick = { updateAdj { it.copy(autoBalanced = !it.autoBalanced) } }
            )
        }

        ResolveParameterSlider("Temp", adj.temp, -4000f..4000f, { v -> updateAdj { it.copy(temp = v) } }, 0f, decimals = 1)
        ResolveParameterSlider("Tint", adj.tint, -150f..150f, { v -> updateAdj { it.copy(tint = v) } }, 0f, decimals = 2)
        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        ResolveParameterSlider("Lift", adj.lift, -0.5f..0.5f, { v -> updateAdj { it.copy(lift = v) } }, 0f, decimals = 2)
        ResolveParameterSlider("Gamma", adj.gamma, -0.5f..0.5f, { v -> updateAdj { it.copy(gamma = v) } }, 0f, decimals = 2)
        ResolveParameterSlider("Gain", adj.gain, 0.1f..3.0f, { v -> updateAdj { it.copy(gain = v) } }, 1f, decimals = 2)
        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        ResolveParameterSlider("Contrast", adj.contrast, 0f..2f, { v -> updateAdj { it.copy(contrast = v) } }, 1f, decimals = 3)
        ResolveParameterSlider("Pivot", adj.pivot, 0f..1f, { v -> updateAdj { it.copy(pivot = v) } }, 0.435f, decimals = 3)
        ResolveParameterSlider("Midtone Details", adj.midtoneDetails, -100f..100f, { v -> updateAdj { it.copy(midtoneDetails = v) } }, 0f, decimals = 2)
        ResolveParameterSlider("Color Boost", adj.colorBoost, -100f..100f, { v -> updateAdj { it.copy(colorBoost = v) } }, 0f, decimals = 1)
        ResolveParameterSlider("Shadows", adj.shadows, -100f..100f, { v -> updateAdj { it.copy(shadows = v) } }, 0f, decimals = 2)
        ResolveParameterSlider("Highlights", adj.highlights, -100f..100f, { v -> updateAdj { it.copy(highlights = v) } }, 0f, decimals = 2)
        ResolveParameterSlider("Saturation", adj.saturation, 0f..100f, { v -> updateAdj { it.copy(saturation = v) } }, 50f, decimals = 2)
        ResolveParameterSlider("Hue", adj.hue, 0f..100f, { v -> updateAdj { it.copy(hue = v) } }, 50f, decimals = 2)

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            ResolvePillButton(
                text = "Generate 33pt .cube LUT",
                isPrimaryAccent = true,
                height = 25.dp,
                onClick = onGenerateCubeLut
            )
        }
    }
}

internal fun syncVersionAdjustmentsToGraph(
    version: PhotoGradeVersion,
    nextAdjustments: PhotoPrimaryAdjustments
): PhotoGradeVersion {
    val baseGraph = version.nodeGraph.let {
        if (it.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else it
    }
    val syncedNode1 = ColorGradingEngine.syncPhotoAdjustmentsToNode1(
        adjustments = nextAdjustments,
        baseNode = baseGraph.nodes.first()
    )
    return version.copy(
        adjustments = nextAdjustments,
        nodeGraph = baseGraph.copy(nodes = listOf(syncedNode1) + baseGraph.nodes.drop(1))
    )
}

// ============================================================================
// EXPANDED EFFECTS INSPECTOR TAB
// ============================================================================

/**
 * Non-destructive Studio FX stack tab for adding, toggling, and tuning film grain, halation, glow, vignette, and creative border effects on stills.
 * 日本語: フィルムグレイン・ハレーション・グロー・ビネット・フレーム枠などの写真エフェクトを積層管理するFXタブ。
 */
@Composable
internal fun PhotoEffectsInspectorTab(
    effects: List<AppliedEffectInstance>,
    onUpdateEffects: (List<AppliedEffectInstance>) -> Unit
) {
    var addMenuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Applied Studio FX (${effects.size})",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary
            )
            Box {
                ResolvePillButton(
                    text = "+ Add Effect",
                    isPrimaryAccent = true,
                    height = 22.dp,
                    onClick = { addMenuOpen = true }
                )
                DropdownMenu(
                    expanded = addMenuOpen,
                    onDismissRequest = { addMenuOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    BuiltInPhotoEffectsCatalog.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text("${entry.displayName} (${entry.groupName})", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                addMenuOpen = false
                                onUpdateEffects(
                                    effects + AppliedEffectInstance(
                                        id = "pfx_${UUID.randomUUID().toString().take(6)}",
                                        effectId = entry.effectId,
                                        displayName = entry.displayName,
                                        category = entry.category,
                                        parameters = mapOf("amount" to 0.5f, "radius" to 0.35f, "blend" to 1.0f)
                                    )
                                )
                            }
                        )
                    }
                }
            }
        }

        if (effects.isEmpty()) {
            Text(
                text = "No Studio FX / Node Effects applied to this Photo Version. Click '+ Add Effect' above or pick below.",
                fontSize = 10.sp,
                color = ResolveColors.TextMuted
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BuiltInPhotoEffectsCatalog.take(5).forEach { entry ->
                    ResolvePillButton(
                        text = "+ ${entry.displayName}",
                        height = 21.dp,
                        onClick = {
                            onUpdateEffects(
                                effects + AppliedEffectInstance(
                                    id = "pfx_${UUID.randomUUID().toString().take(6)}",
                                    effectId = entry.effectId,
                                    displayName = entry.displayName,
                                    category = entry.category,
                                    parameters = mapOf("amount" to 0.5f, "radius" to 0.35f, "blend" to 1.0f)
                                )
                            )
                        }
                    )
                }
            }
        } else {
            effects.forEachIndexed { idx, fx ->
                val amount = fx.parameters["amount"] ?: 0.5f
                val radius = fx.parameters["radius"] ?: 0.35f
                val blend = fx.parameters["blend"] ?: 1.0f
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (fx.enabled) ResolveColors.CoralRed else ResolveColors.TextDisabled)
                                .clickable {
                                    val copy = effects.toMutableList()
                                    copy[idx] = fx.copy(enabled = !fx.enabled)
                                    onUpdateEffects(copy)
                                }
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(fx.displayName, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                        if (idx > 0) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowUp,
                                contentDescription = "Move Up",
                                tint = ResolveColors.TextMuted,
                                modifier = Modifier.size(15.dp).clickable {
                                    val copy = effects.toMutableList()
                                    val tmp = copy[idx - 1]
                                    copy[idx - 1] = copy[idx]
                                    copy[idx] = tmp
                                    onUpdateEffects(copy)
                                }
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Remove Effect",
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(15.dp).clickable {
                                onUpdateEffects(effects.filterIndexed { i, _ -> i != idx })
                            }
                        )
                    }
                    ResolveParameterSlider(
                        label = "Strength",
                        value = amount,
                        valueRange = 0f..1f,
                        onValueChange = { v ->
                            val copy = effects.toMutableList()
                            copy[idx] = fx.copy(parameters = fx.parameters + ("amount" to v))
                            onUpdateEffects(copy)
                        },
                        defaultValue = 0.5f,
                        decimals = 2,
                        enabled = fx.enabled
                    )
                    ResolveParameterSlider(
                        label = "Spread / Radius",
                        value = radius,
                        valueRange = 0f..1f,
                        onValueChange = { v ->
                            val copy = effects.toMutableList()
                            copy[idx] = fx.copy(parameters = fx.parameters + ("radius" to v))
                            onUpdateEffects(copy)
                        },
                        defaultValue = 0.35f,
                        decimals = 2,
                        enabled = fx.enabled
                    )
                    ResolveParameterSlider(
                        label = "Global Blend",
                        value = blend,
                        valueRange = 0f..1f,
                        onValueChange = { v ->
                            val copy = effects.toMutableList()
                            copy[idx] = fx.copy(parameters = fx.parameters + ("blend" to v))
                            onUpdateEffects(copy)
                        },
                        defaultValue = 1.0f,
                        decimals = 2,
                        enabled = fx.enabled
                    )
                }
            }
        }
    }
}

// ============================================================================
// 7. 4-COLUMN EXIF CAMERA HEADER (`ISO | Shutter Speed | Aperture | White Balance`)
// ============================================================================

@Composable
internal fun PhotoFileExifTab(
    selectedPhoto: MediaPoolItem?,
    project: ResolveProject
) {
    if (selectedPhoto == null) return
    val exif = selectedPhoto.exif

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ExifFourColumnCameraCard(exif = exif)

        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        ExifDetailRow("Camera", exif.cameraMakeModel)
        ExifDetailRow("Lens", "${exif.lensModel} (${exif.focalLengthMm}mm)")
        ExifDetailRow("Native Dimensions", "${selectedPhoto.width} × ${selectedPhoto.height} px")
        ExifDetailRow("Image Format", if (selectedPhoto.isRawStill) "RAW (${selectedPhoto.videoCodec})" else selectedPhoto.videoCodec)
        ExifDetailRow("Bit Depth", "${selectedPhoto.bitDepth}-bit")
        ExifDetailRow("Working Color Space", project.settings.timelineColorSpace)
    }
}

/**
 * Camera EXIF telemetry card displaying shutter speed, aperture f-stop, ISO, focal length, lens/body model, dimensions, and color profile.
 * 日本語: シャッター速度・絞り値・ISO感度・焦点距離・カメラ／レンズ名・画素数・色空間プロファイルを表示するEXIFメタデータパネル。
 */
@Composable
internal fun PhotoExifMetadataSplitPanel(
    selectedPhoto: MediaPoolItem?,
    project: ResolveProject,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        ResolvePanelHeader(title = "Metadata", subtitle = "Media Pool")
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        if (selectedPhoto == null) return@Column
        val exif = selectedPhoto.exif
        var keywordsText by remember(selectedPhoto.id, selectedPhoto.keywords) {
            mutableStateOf(selectedPhoto.keywords.joinToString(", "))
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(selectedPhoto.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                Text("${selectedPhoto.photoRatingStars}★", fontSize = 11.sp, color = Color(0xFFF8CD1C))
            }

            ExifFourColumnCameraCard(exif = exif)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ExifMetricItem("Image Format", if (selectedPhoto.isRawStill) "RAW" else selectedPhoto.videoCodec.ifBlank { "STILL" })
                ExifMetricItem("Resolution", "${selectedPhoto.width} x ${selectedPhoto.height}")
                ExifMetricItem("Color Space", project.settings.outputColorSpace)
            }

            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Keywords", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(72.dp))
                ResolveTextField(
                    value = keywordsText,
                    onValueChange = { txt ->
                        keywordsText = txt
                        val parsed = txt.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        updatePhotoItem(selectedPhoto.id, controller, null) { it.copy(keywords = parsed) }
                    },
                    placeholder = "Portrait, Sunset, ColorChecker",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun ExifFourColumnCameraCard(exif: ExifPhotoMetadata) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(ResolveColors.SubToolbarBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        ExifMetricItem("ISO", exif.iso.toString())
        ExifMetricItem("Shutter Speed", exif.shutterSpeed)
        ExifMetricItem("Aperture", exif.aperture)
        ExifMetricItem("White Balance", "${exif.whiteBalanceKelvin}K")
    }
}

@Composable
internal fun ExifMetricItem(title: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontSize = 9.sp, color = ResolveColors.TextMuted)
        Text(value, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
    }
}

@Composable
internal fun ExifDetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 10.sp, color = ResolveColors.TextMuted)
        Text(value, fontSize = 10.sp, color = ResolveColors.TextPrimary)
    }
}

/**
 * Modal dialog previewing and copying/saving a generated 33-point `.cube` 3D LUT exported from the active photo grade.
 * 日本語: 現在の写真現像グレードから生成した33点 `.cube` 3D LUTのプレビュー確認・保存を行うダイアログ。
 */
@Composable
internal fun GeneratedCubeLutDialog(
    title: String,
    cubeText: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var copied by remember(cubeText) { mutableStateOf(false) }
    val previewLines = remember(cubeText) {
        cubeText.lineSequence().take(18).joinToString("\n") + "\n# ... (35,937 total 33×33×33 RGB lattice lines)"
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(540.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            ResolvePanelHeader(title = "Generated 33-Point 3D LUT — $title.cube")
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Exported 3D LUT from Photo Primary Adjustments (excluding RAW sensor settings & spatial effects).",
                    fontSize = 11.sp,
                    color = ResolveColors.TextSecondary
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.PureBlack)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = previewLines,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.ScopeGreen
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ResolvePillButton(
                        text = if (copied) "Copied .cube" else "Copy .cube",
                        onClick = {
                            runCatching {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("$title.cube", cubeText))
                            }
                            copied = true
                        }
                    )
                    ResolvePillButton(text = "Done", isPrimaryAccent = true, onClick = onDismiss)
                }
            }
        }
    }
}

