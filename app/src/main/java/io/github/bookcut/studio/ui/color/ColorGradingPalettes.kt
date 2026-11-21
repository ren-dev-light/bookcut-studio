/**
 * Left Primary Grading Palettes — Color Wheels, Primaries Bars, Log Wheels & Scrub Modifiers (`ui.color`).
 *
 * Implements high-precision pointer scrub modifiers (`resolveHorizontalScrub`, `resolveVerticalScrub`
 * with Shift fine-tuning and right/double-click reset), `ColorLeftGradingPalette` tab host,
 * `PrimariesColorWheelsView` (`Lift`, `Gamma`, `Gain`, `Offset` + Printer Lights hotkeys + master wheels),
 * `InteractiveColorWheelControl` polar vector puck `Canvas`, `PrimariesBarsView` YRGB vertical columns,
 * and `LogWheelsView` (`Shadow`, `Midtone`, `Highlight` + Pivot/Low/High Range controls).
 *
 * 日本語 (Japanese):
 * BookCut Studio 左プライマリ・グレーディングパレット（カラーホイール・プライマリバー・Logホイール） (`ui.color`)。
 * Shift微調整やダブルクリック／右クリックリセットを備えた高精度スクラブModifier、
 * `Lift` / `Gamma` / `Gain` / `Offset` とプリンターライト制御を備える `PrimariesColorWheelsView`、
 * 極座標カラーホイール `InteractiveColorWheelControl`、YRGB独立バー `PrimariesBarsView`、
 * および `Shadow` / `Midtone` / `Highlight` レンジ制御付き `LogWheelsView` を提供します。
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import kotlin.math.*

internal val LEFT_PALETTE_MODES = listOf("RAW", "Match", "Wheels", "Bars", "Log", "HDR", "RGBMixer", "Motion")

/**
 * 11 Center Palette tabs in icon bar order:
 * Curves, Warper, ColorSlice, Qualifier, Window, Tracker, AI Object Mask, Blur, Key, Sizing, 3D.
 * 日本語: 中央グレーディングパレットの11モード（カーブ・ワーパー・スライス・クオリファイア・ウィンドウ・トラッカー・AIマスク・ブラー・キー・サイジング・3D）定義。
 */
internal val CENTER_PALETTE_MODES_FREE = listOf(
    "Curves", "Warper", "ColorSlice", "Qualifier", "Window", "Tracker", "MagicMask", "Blur", "Key", "Sizing", "3D"
)

/**
 * Zero-cancellation, zero-stale-closure desktop mouse + touch horizontal scrubber:
 * - Instant drag scrubbing with zero touch-slop deadzone and zero mid-drag coroutine cancellation
 * - Double-click resets to [defaultValue]
 * - Mouse wheel / 2-finger scroll finely nudges value
 * 日本語: 水平ドラッグによる連続数値スクラブ（Shiftキー微調整・右クリック／ダブルクリックでのデフォルト値リセット対応）を付与するModifier。
 */
internal fun Modifier.resolveHorizontalScrub(
    value: Float,
    minVal: Float,
    maxVal: Float,
    defaultValue: Float,
    pixelsForFullSpan: Float = 170f,
    clickPositionsDirectly: Boolean = false,
    onValueChange: (Float) -> Unit
): Modifier = composed {
    val latestValue by rememberUpdatedState(value)
    val latestMin by rememberUpdatedState(minVal)
    val latestMax by rememberUpdatedState(maxVal)
    val latestDefault by rememberUpdatedState(defaultValue)
    val latestOnChange by rememberUpdatedState(onValueChange)

    this
        .pointerInput(Unit) {
            var lastDownMs = 0L
            awaitEachGesture {
                val firstEv = awaitPointerEvent()
                if (firstEv.buttons.isSecondaryPressed) {
                    firstEv.changes.forEach { it.consume() }
                    latestOnChange(latestDefault.coerceIn(latestMin, latestMax))
                    return@awaitEachGesture
                }
                val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                down.consume()
                val now = down.uptimeMillis
                if (now - lastDownMs in 1L..280L) {
                    lastDownMs = 0L
                    latestOnChange(latestDefault.coerceIn(latestMin, latestMax))
                    return@awaitEachGesture
                }
                lastDownMs = now
                val startVal = latestValue.coerceIn(latestMin, latestMax)
                val downX = down.position.x
                var moved = false
                if (clickPositionsDirectly && size.width > 4) {
                    val frac = (downX / size.width.toFloat()).coerceIn(0f, 1f)
                    val direct = (latestMin + frac * (latestMax - latestMin)).coerceIn(latestMin, latestMax)
                    if (direct.isFinite()) latestOnChange(direct)
                }
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                    if (!ch.pressed) break
                    val dx = ch.position.x - downX
                    if (abs(dx) > 0.5f && dx.isFinite()) {
                        moved = true
                        ch.consume()
                        val next = if (clickPositionsDirectly && size.width > 4) {
                            val frac = (ch.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            (latestMin + frac * (latestMax - latestMin)).coerceIn(latestMin, latestMax)
                        } else {
                            val span = (latestMax - latestMin).coerceAtLeast(0.0001f)
                            (startVal + (dx / pixelsForFullSpan.coerceAtLeast(20f)) * span).coerceIn(latestMin, latestMax)
                        }
                        if (next.isFinite()) latestOnChange(next)
                    }
                }
                if (!moved && clickPositionsDirectly && size.width > 4) {
                    val frac = (downX / size.width.toFloat()).coerceIn(0f, 1f)
                    val direct = (latestMin + frac * (latestMax - latestMin)).coerceIn(latestMin, latestMax)
                    if (direct.isFinite()) latestOnChange(direct)
                }
            }
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.type == PointerEventType.Scroll) {
                        val delta = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                        val s = if (abs(delta.x) > abs(delta.y)) delta.x else -delta.y
                        if (abs(s) > 0.01f && s.isFinite()) {
                            ev.changes.forEach { it.consume() }
                            val span = (latestMax - latestMin).coerceAtLeast(0.0001f)
                            val next = (latestValue + s * 0.015f * span).coerceIn(latestMin, latestMax)
                            if (next.isFinite()) latestOnChange(next)
                        }
                    }
                }
            }
        }
}

/**
 * Zero-cancellation, zero-stale-closure vertical bar/paddle scrubber:
 * - Click directly OR drag vertically smoothly with zero cancellation
 * - Double-click or right-click resets to [defaultValue]
 * - Mouse wheel finely nudges value
 * 日本語: 垂直ドラッグによる連続数値スクラブ（Shiftキー微調整・右クリック／ダブルクリックでのデフォルト値リセット対応）を付与するModifier。
 */
internal fun Modifier.resolveVerticalScrub(
    value: Float,
    minVal: Float,
    maxVal: Float,
    defaultValue: Float,
    pixelsForFullSpan: Float = 95f,
    onValueChange: (Float) -> Unit
): Modifier = composed {
    val latestValue by rememberUpdatedState(value)
    val latestMin by rememberUpdatedState(minVal)
    val latestMax by rememberUpdatedState(maxVal)
    val latestDefault by rememberUpdatedState(defaultValue)
    val latestOnChange by rememberUpdatedState(onValueChange)

    this
        .pointerInput(Unit) {
            var lastDownMs = 0L
            awaitEachGesture {
                val firstEv = awaitPointerEvent()
                if (firstEv.buttons.isSecondaryPressed) {
                    firstEv.changes.forEach { it.consume() }
                    latestOnChange(latestDefault.coerceIn(latestMin, latestMax))
                    return@awaitEachGesture
                }
                val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                down.consume()
                val now = down.uptimeMillis
                if (now - lastDownMs in 1L..280L) {
                    lastDownMs = 0L
                    latestOnChange(latestDefault.coerceIn(latestMin, latestMax))
                    return@awaitEachGesture
                }
                lastDownMs = now
                val startVal = latestValue.coerceIn(latestMin, latestMax)
                val downY = down.position.y
                var maxDy = 0f
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                    if (!ch.pressed) break
                    val dy = ch.position.y - downY
                    maxDy = max(maxDy, abs(dy))
                    if (abs(dy) > 0.5f && dy.isFinite()) {
                        ch.consume()
                        val span = (latestMax - latestMin).coerceAtLeast(0.0001f)
                        val effPixels = if (size.height > 24) size.height.toFloat() * 0.9f else pixelsForFullSpan
                        val next = (startVal - (dy / effPixels.coerceAtLeast(20f)) * span).coerceIn(latestMin, latestMax)
                        if (next.isFinite()) latestOnChange(next)
                    }
                }
                if (maxDy <= 2.5f && size.height > 6 && downY.isFinite()) {
                    val frac = (1f - (downY / size.height.toFloat())).coerceIn(0f, 1f)
                    val clickedVal = (latestMin + frac * (latestMax - latestMin)).coerceIn(latestMin, latestMax)
                    if (clickedVal.isFinite()) latestOnChange(clickedVal)
                }
            }
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.type == PointerEventType.Scroll) {
                        val delta = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                        val s = -delta.y
                        if (abs(s) > 0.01f && s.isFinite()) {
                            ev.changes.forEach { it.consume() }
                            val span = (latestMax - latestMin).coerceAtLeast(0.0001f)
                            val next = (latestValue + s * 0.015f * span).coerceIn(latestMin, latestMax)
                            if (next.isFinite()) latestOnChange(next)
                        }
                    }
                }
            }
        }
}

/**
 * Left grading palette container switching across `RAW`, `Match`, `Wheels`, `Bars`, `Log`, `HDR`, `RGBMixer`, and `Motion` views.
 * 日本語: `RAW` / `Match` / `Wheels` / `Bars` / `Log` / `HDR` / `RGBMixer` / `Motion` の8モードを切り替える左グレーディングパレット。
 */
@Composable
fun ColorLeftGradingPalette(
    activeTab: String,
    onSelectTab: (String) -> Unit,
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit,
    onResetNode: () -> Unit,
    modifier: Modifier = Modifier,
    onAutoColor: (() -> Unit)? = null,
    activePickerMode: String = "Select",
    onSelectPickerMode: (String) -> Unit = {},
    printerLightScale: Float = 1.0f,
    onChangePrinterLightScale: (Float) -> Unit = {},
    printerHotkeysOn: Boolean = false,
    onTogglePrinterHotkeys: () -> Unit = {},
    mediaItem: MediaPoolItem? = null,
    onUpdateMediaColorSpace: ((ResolveColorSpace, ResolveGammaCurve) -> Unit)? = null,
    galleryStills: List<GalleryStill> = emptyList(),
    onShotMatchStill: ((GalleryStill) -> Unit)? = null,
    isChartOverlayActive: Boolean = false,
    onToggleChartOverlay: (() -> Unit)? = null,
    onMatchColorChart: ((ResolveGammaCurve, ResolveColorSpace, ResolveGammaCurve, Float) -> Unit)? = null
) {
    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        // Palette Icon/Tab Bar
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
            LEFT_PALETTE_MODES.forEach { tab ->
                val selected = activeTab == tab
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
                        text = tab,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextMuted
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Reset Node",
                tint = ResolveColors.TextMuted,
                modifier = Modifier.size(14.dp).clickable(onClick = onResetNode)
            )
        }

        when (activeTab) {
            "Wheels" -> PrimariesColorWheelsView(
                node = node,
                onUpdateNode = onUpdateNode,
                onAutoColor = onAutoColor,
                activePickerMode = activePickerMode,
                onSelectPickerMode = onSelectPickerMode,
                printerLightScale = printerLightScale,
                onChangePrinterLightScale = onChangePrinterLightScale,
                printerHotkeysOn = printerHotkeysOn,
                onTogglePrinterHotkeys = onTogglePrinterHotkeys
            )
            "Bars" -> PrimariesBarsView(
                node = node,
                onUpdateNode = onUpdateNode,
                printerLightScale = printerLightScale,
                onChangePrinterLightScale = onChangePrinterLightScale,
                printerHotkeysOn = printerHotkeysOn,
                onTogglePrinterHotkeys = onTogglePrinterHotkeys
            )
            "Log" -> LogWheelsView(node = node, onUpdateNode = onUpdateNode)
            "HDR" -> HdrZonesPaletteView(node = node, onUpdateNode = onUpdateNode)
            "RGBMixer" -> RgbMixerPaletteView(node = node, onUpdateNode = onUpdateNode)
            "Motion" -> MotionEffectsPaletteView(node = node, onUpdateNode = onUpdateNode)
            "Match" -> ColorMatchPaletteView(
                node = node,
                onUpdateNode = onUpdateNode,
                galleryStills = galleryStills,
                onShotMatchStill = onShotMatchStill,
                isChartOverlayActive = isChartOverlayActive,
                onToggleChartOverlay = onToggleChartOverlay,
                onMatchColorChart = onMatchColorChart
            )
            "RAW" -> CameraRawPaletteView(
                node = node,
                onUpdateNode = onUpdateNode,
                mediaItem = mediaItem,
                onUpdateMediaColorSpace = onUpdateMediaColorSpace
            )
            else -> PrimariesColorWheelsView(
                node = node,
                onUpdateNode = onUpdateNode,
                onAutoColor = onAutoColor,
                activePickerMode = activePickerMode,
                onSelectPickerMode = onSelectPickerMode,
                printerLightScale = printerLightScale,
                onChangePrinterLightScale = onChangePrinterLightScale,
                printerHotkeysOn = printerHotkeysOn,
                onTogglePrinterHotkeys = onTogglePrinterHotkeys
            )
        }
    }
}

/**
 * Primary `Lift`, `Gamma`, `Gain`, and `Offset` 4-wheel grading view with master luma wheels, Temp/Tint/Contrast/Pivot/MD, and Printer Lights.
 * 日本語: `Lift` / `Gamma` / `Gain` / `Offset` の4ホイールとマスター輝度リング、色温度・ティント・コントラスト・プリンターライトを備えるプライマリホイール画面。
 */
@Composable
internal fun PrimariesColorWheelsView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit,
    onAutoColor: (() -> Unit)? = null,
    activePickerMode: String = "Select",
    onSelectPickerMode: (String) -> Unit = {},
    printerLightScale: Float = 1.0f,
    onChangePrinterLightScale: (Float) -> Unit = {},
    printerHotkeysOn: Boolean = false,
    onTogglePrinterHotkeys: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Header + Top Scrubber Row: [A] Auto Color + WB/Blk/Wht Pickers + Temp, Tint, Contrast 1.000, Pivot 0.435, Mid/Detail + Printer Lights
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // [A] Auto Color Pill
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(ResolveColors.InputFieldBg)
                    .border(1.dp, ResolveColors.SubtleBorder, CircleShape)
                    .clickable {
                        if (onAutoColor != null) {
                            onAutoColor()
                        } else {
                            onUpdateNode(
                                node.copy(
                                    contrast = 1.08f,
                                    pivot = 0.435f,
                                    colorBoost = 8f,
                                    shadows = 4f,
                                    highlights = -4f,
                                    temp = 120f
                                )
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("A", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
            }
            // White Balance / Black Point / White Point Eyedroppers
            listOf(
                "WB" to "WhiteBalance",
                "Blk" to "BlackPoint",
                "Wht" to "WhitePoint"
            ).forEach { (lbl, mode) ->
                val active = activePickerMode == mode
                Box(
                    modifier = Modifier
                        .height(18.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (active) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
                        .border(0.5.dp, if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { onSelectPickerMode(if (active) "Select" else mode) }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(lbl, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
            CompactDragScrubber("Temp", node.temp, -4000f..4000f, 0f, 1) { onUpdateNode(node.copy(temp = it)) }
            CompactDragScrubber("Tint", node.tint, -150f..150f, 0f, 2) { onUpdateNode(node.copy(tint = it)) }
            CompactDragScrubber("Contrast", node.contrast, 0f..2f, 1.000f, 3) { onUpdateNode(node.copy(contrast = it)) }
            CompactDragScrubber("Pivot", node.pivot, 0f..1f, 0.435f, 3) { onUpdateNode(node.copy(pivot = it)) }
            CompactDragScrubber("Mid/Det", node.midtoneDetail, -100f..100f, 0f, 2) { onUpdateNode(node.copy(midtoneDetail = it)) }

            // Compact Printer Lights calibration strip (Full / Half / Quarter + M/R/G/B/C/Mg/Y +/-)
            Text("| PL:", fontSize = 8.sp, color = ResolveColors.TextMuted)
            listOf("Full" to 1.0f, "Half" to 0.5f, "Qtr" to 0.25f).forEach { (lbl, sc) ->
                val sel = abs(printerLightScale - sc) < 0.05f
                Box(
                    modifier = Modifier
                        .height(16.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (sel) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                        .border(0.5.dp, if (sel) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                        .clickable { onChangePrinterLightScale(sc) }
                        .padding(horizontal = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(lbl, fontSize = 7.sp, color = ResolveColors.TextPrimary)
                }
            }
            Box(
                modifier = Modifier
                    .height(16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (printerHotkeysOn) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
                    .clickable(onClick = onTogglePrinterHotkeys)
                    .padding(horizontal = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Keys", fontSize = 7.sp, color = Color.White)
            }
            listOf(
                Triple("M", "Master", Color.White),
                Triple("R", "Red", ResolveColors.ScopeRed),
                Triple("G", "Green", ResolveColors.ScopeGreen),
                Triple("B", "Blue", ResolveColors.ScopeBlue),
                Triple("C", "Cyan", Color(0xFF00E4F9)),
                Triple("Mg", "Magenta", Color(0xFFE968B0)),
                Triple("Y", "Yellow", Color(0xFFF1C40F))
            ).forEach { (shortLbl, chName, col) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .height(16.dp)
                        .background(ResolveColors.SubToolbarBg, RoundedCornerShape(2.dp))
                        .border(0.5.dp, col.copy(alpha = 0.65f), RoundedCornerShape(2.dp))
                        .padding(horizontal = 2.dp)
                ) {
                    Text(
                        "-",
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = col,
                        modifier = Modifier
                            .clickable { onUpdateNode(ColorGradingEngine.applyPrinterLightStep(node, chName, -1f, printerLightScale)) }
                            .padding(horizontal = 2.dp)
                    )
                    Text(shortLbl, fontSize = 7.sp, color = ResolveColors.TextSecondary)
                    Text(
                        "+",
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = col,
                        modifier = Modifier
                            .clickable { onUpdateNode(ColorGradingEngine.applyPrinterLightStep(node, chName, +1f, printerLightScale)) }
                            .padding(horizontal = 2.dp)
                    )
                }
            }
        }

        // 4 Interactive Circular HSV/RGB Color Wheels: Lift, Gamma, Gain, Offset
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InteractiveColorWheelControl(
                title = "Lift",
                r = node.liftR,
                g = node.liftG,
                b = node.liftB,
                masterY = node.liftY,
                unityChannel = 0f,
                unityMaster = 0f,
                maxDelta = 0.5f,
                masterRange = -0.5f..0.5f,
                showMasterReadout = true,
                onRgbChange = { nr, ng, nb -> onUpdateNode(node.copy(liftR = nr, liftG = ng, liftB = nb)) },
                onMasterChange = { ny -> onUpdateNode(node.copy(liftY = ny)) },
                onReset = { onUpdateNode(node.copy(liftY = 0f, liftR = 0f, liftG = 0f, liftB = 0f)) },
                modifier = Modifier.weight(1f)
            )
            InteractiveColorWheelControl(
                title = "Gamma",
                r = node.gammaR,
                g = node.gammaG,
                b = node.gammaB,
                masterY = node.gammaY,
                unityChannel = 0f,
                unityMaster = 0f,
                maxDelta = 0.6f,
                masterRange = -0.6f..0.6f,
                showMasterReadout = true,
                onRgbChange = { nr, ng, nb -> onUpdateNode(node.copy(gammaR = nr, gammaG = ng, gammaB = nb)) },
                onMasterChange = { ny -> onUpdateNode(node.copy(gammaY = ny)) },
                onReset = { onUpdateNode(node.copy(gammaY = 0f, gammaR = 0f, gammaG = 0f, gammaB = 0f)) },
                modifier = Modifier.weight(1f)
            )
            InteractiveColorWheelControl(
                title = "Gain",
                r = node.gainR,
                g = node.gainG,
                b = node.gainB,
                masterY = node.gainY,
                unityChannel = 1f,
                unityMaster = 1f,
                maxDelta = 0.8f,
                masterRange = 0.2f..2.5f,
                minChannel = 0.05f,
                maxChannel = 3.0f,
                showMasterReadout = true,
                onRgbChange = { nr, ng, nb -> onUpdateNode(node.copy(gainR = nr.coerceAtLeast(0.05f), gainG = ng.coerceAtLeast(0.05f), gainB = nb.coerceAtLeast(0.05f))) },
                onMasterChange = { ny -> onUpdateNode(node.copy(gainY = ny.coerceIn(0.1f, 3f))) },
                onReset = { onUpdateNode(node.copy(gainY = 1f, gainR = 1f, gainG = 1f, gainB = 1f)) },
                modifier = Modifier.weight(1f)
            )
            val offsetAvg = (node.offsetR + node.offsetG + node.offsetB) / 3f
            InteractiveColorWheelControl(
                title = "Offset",
                r = node.offsetR,
                g = node.offsetG,
                b = node.offsetB,
                masterY = offsetAvg,
                unityChannel = 25f,
                unityMaster = 25f,
                maxDelta = 20f,
                masterRange = 0f..50f,
                minChannel = -25f,
                maxChannel = 75f,
                showMasterReadout = false,
                onRgbChange = { nr, ng, nb -> onUpdateNode(node.copy(offsetR = nr, offsetG = ng, offsetB = nb)) },
                onMasterChange = { newMaster ->
                    val diff = newMaster - offsetAvg
                    onUpdateNode(
                        node.copy(
                            offsetR = (node.offsetR + diff).coerceIn(-25f, 75f),
                            offsetG = (node.offsetG + diff).coerceIn(-25f, 75f),
                            offsetB = (node.offsetB + diff).coerceIn(-25f, 75f)
                        )
                    )
                },
                onReset = { onUpdateNode(node.copy(offsetR = 25f, offsetG = 25f, offsetB = 25f)) },
                modifier = Modifier.weight(1f)
            )
        }

        // Bottom Scrubber Row: Color Boost, Shadows, Highlights, Saturation 50.00, Hue 50.00, Lum Mix 100.00
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            CompactDragScrubber("Col Boost", node.colorBoost, -100f..100f, 0f, 1) { onUpdateNode(node.copy(colorBoost = it)) }
            CompactDragScrubber("Shadows", node.shadows, -100f..100f, 0f, 1) { onUpdateNode(node.copy(shadows = it)) }
            CompactDragScrubber("Highlights", node.highlights, -100f..100f, 0f, 1) { onUpdateNode(node.copy(highlights = it)) }
            CompactDragScrubber("Sat", node.saturation, 0f..100f, 50.0f, 2) { onUpdateNode(node.copy(saturation = it)) }
            CompactDragScrubber("Hue", node.hue, 0f..100f, 50.0f, 2) { onUpdateNode(node.copy(hue = it)) }
            CompactDragScrubber("Lum Mix", node.lumMix, 0f..100f, 100.0f, 1) { onUpdateNode(node.copy(lumMix = it)) }
        }
    }
}

/**
 * Interactive 2D polar color balance wheel `Canvas` with tint puck dragging, Shift fine-scrub, and horizontal master ringjogger.
 * 日本語: 2次元極座標カラーバランス円のドラッグ操作・Shift微調整・下部マスターホイール操作を提供するインタラクティブコントロール。
 */
@Composable
internal fun InteractiveColorWheelControl(
    title: String,
    r: Float,
    g: Float,
    b: Float,
    masterY: Float,
    unityChannel: Float,
    unityMaster: Float,
    maxDelta: Float,
    masterRange: ClosedFloatingPointRange<Float>,
    showMasterReadout: Boolean,
    onRgbChange: (Float, Float, Float) -> Unit,
    onMasterChange: (Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    minChannel: Float = min(unityChannel - maxDelta * 2f, masterRange.start),
    maxChannel: Float = max(unityChannel + maxDelta * 2f, masterRange.endInclusive)
) {
    val safeR = if (r.isFinite()) r else unityChannel
    val safeG = if (g.isFinite()) g else unityChannel
    val safeB = if (b.isFinite()) b else unityChannel
    val safeMasterY = if (masterY.isFinite()) masterY else unityMaster
    val safeRangeMin = min(
        if (masterRange.start.isFinite()) masterRange.start else -1f,
        if (masterRange.endInclusive.isFinite()) masterRange.endInclusive else 1f
    )
    val safeRangeMax = max(
        if (masterRange.start.isFinite()) masterRange.start else -1f,
        if (masterRange.endInclusive.isFinite()) masterRange.endInclusive else 1f
    )
    val safeMaxDelta = (if (maxDelta.isFinite()) maxDelta else 0.5f).coerceAtLeast(0.001f)
    val safeMinCh = min(if (minChannel.isFinite()) minChannel else safeRangeMin, if (maxChannel.isFinite()) maxChannel else safeRangeMax)
    val safeMaxCh = max(if (minChannel.isFinite()) minChannel else safeRangeMin, if (maxChannel.isFinite()) maxChannel else safeRangeMax)

    // Map RGB differential around mean to 2D wheel puck coordinates
    val mean = (safeR + safeG + safeB) / 3f
    val dr = (safeR - mean) / safeMaxDelta
    val dg = (safeG - mean) / safeMaxDelta
    val db = (safeB - mean) / safeMaxDelta
    // Angle: 0 deg = Red (+X), 120 deg = Green, 240 deg = Blue
    val rawPuckNx = dr - 0.5f * dg - 0.5f * db
    val rawPuckNy = (sqrt(3f) / 2f) * (dg - db)
    val puckNx = (if (rawPuckNx.isFinite()) rawPuckNx else 0f).coerceIn(-1f, 1f)
    val puckNy = (if (rawPuckNy.isFinite()) rawPuckNy else 0f).coerceIn(-1f, 1f)

    val latestR by rememberUpdatedState(safeR)
    val latestG by rememberUpdatedState(safeG)
    val latestB by rememberUpdatedState(safeB)
    val latestMinCh by rememberUpdatedState(safeMinCh)
    val latestMaxCh by rememberUpdatedState(safeMaxCh)
    val latestPuckNx by rememberUpdatedState(puckNx)
    val latestPuckNy by rememberUpdatedState(puckNy)
    val latestUnityChannel by rememberUpdatedState(unityChannel)
    val latestSafeMaxDelta by rememberUpdatedState(safeMaxDelta)
    val latestSafeMasterY by rememberUpdatedState(safeMasterY)
    val latestSafeRangeMin by rememberUpdatedState(safeRangeMin)
    val latestSafeRangeMax by rememberUpdatedState(safeRangeMax)
    val latestOnRgbChange by rememberUpdatedState(onRgbChange)
    val latestOnMasterChange by rememberUpdatedState(onMasterChange)
    val latestOnReset by rememberUpdatedState(onReset)

    fun updateFromWheelCoords(nx: Float, ny: Float) {
        if (!nx.isFinite() || !ny.isFinite()) return
        val len = hypot(nx, ny)
        val clampedScale = if (len > 1f) 1f / len else 1f
        val cx = nx * clampedScale
        val cy = ny * clampedScale
        // Inverse of 3-primary 120-deg basis (zero-sum so mean stays preserved)
        val newDr = (2f / 3f) * cx
        val newDg = (-1f / 3f) * cx + (1f / sqrt(3f)) * cy
        val newDb = (-1f / 3f) * cx - (1f / sqrt(3f)) * cy
        val curMean = ((latestR + latestG + latestB) / 3f).coerceIn(latestMinCh, latestMaxCh)
        latestOnRgbChange(
            (curMean + newDr * latestSafeMaxDelta).coerceIn(latestMinCh, latestMaxCh),
            (curMean + newDg * latestSafeMaxDelta).coerceIn(latestMinCh, latestMaxCh),
            (curMean + newDb * latestSafeMaxDelta).coerceIn(latestMinCh, latestMaxCh)
        )
    }

    val hueColors = remember {
        listOf(
            Color(0xFFFF4444),
            Color(0xFFF5D328),
            Color(0xFF44FF66),
            Color(0xFF28E7F5),
            Color(0xFF4466FF),
            Color(0xFFE844FF),
            Color(0xFFFF4444)
        )
    }

    Column(
        modifier = modifier.fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Wheel Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(Modifier.width(12.dp))
            Text(title, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Reset $title",
                tint = if (r != unityChannel || g != unityChannel || b != unityChannel || masterY != unityMaster) {
                    ResolveColors.TextPrimary
                } else ResolveColors.TextDisabled,
                modifier = Modifier.size(12.dp).clickable(onClick = onReset)
            )
        }

        // Circular HSV Ring + Balance Puck
        Box(
            modifier = Modifier
                .weight(1f)
                .aspectRatio(1f)
                .padding(2.dp)
                .pointerInput(Unit) {
                    var lastDownMs = 0L
                    awaitEachGesture {
                        val firstEv = awaitPointerEvent()
                        if (firstEv.buttons.isSecondaryPressed) {
                            firstEv.changes.forEach { it.consume() }
                            latestOnReset()
                            return@awaitEachGesture
                        }
                        val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                        down.consume()
                        val now = down.uptimeMillis
                        if (now - lastDownMs in 1L..280L) {
                            lastDownMs = 0L
                            latestOnReset()
                            return@awaitEachGesture
                        }
                        lastDownMs = now
                        val startNx = latestPuckNx
                        val startNy = latestPuckNy
                        val downPos = down.position
                        var maxMove = 0f
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                            if (!ch.pressed) break
                            val delta = ch.position - downPos
                            maxMove = max(maxMove, delta.getDistance())
                            val rad = min(size.width, size.height) / 2f
                            if (maxMove > 1.0f && rad > 4f && delta.x.isFinite() && delta.y.isFinite()) {
                                ch.consume()
                                val scale = rad * 0.85f
                                updateFromWheelCoords(startNx + delta.x / scale, startNy + delta.y / scale)
                            }
                        }
                        val rad = min(size.width, size.height) / 2f
                        if (maxMove <= 3.0f && rad > 4f && downPos.x.isFinite() && downPos.y.isFinite()) {
                            val nx = (downPos.x - size.width / 2f) / (rad * 0.85f)
                            val ny = (downPos.y - size.height / 2f) / (rad * 0.85f)
                            updateFromWheelCoords(nx, ny)
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Scroll) {
                                val d = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                                val s = if (abs(d.x) > abs(d.y)) d.x else -d.y
                                if (abs(s) > 0.01f && s.isFinite()) {
                                    ev.changes.forEach { it.consume() }
                                    val span = (latestSafeRangeMax - latestSafeRangeMin).coerceAtLeast(0.001f)
                                    val next = (latestSafeMasterY + s * 0.015f * span).coerceIn(latestSafeRangeMin, latestSafeRangeMax)
                                    if (next.isFinite()) latestOnMasterChange(next)
                                }
                            }
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.minDimension <= 8f) return@Canvas
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = (size.minDimension / 2f - 3f).coerceAtLeast(1f)
                // Dark inner trackball
                drawCircle(Color(0xFF1B1C20), radius = radius, center = center)
                // Sweep HSV ring
                drawCircle(
                    brush = Brush.sweepGradient(hueColors, center = center),
                    radius = radius,
                    center = center,
                    style = Stroke(width = 3.5.dp.toPx())
                )
                // Crosshair
                drawLine(Color(0xFF34353D), Offset(center.x - radius + 4f, center.y), Offset(center.x + radius - 4f, center.y), 1f)
                drawLine(Color(0xFF34353D), Offset(center.x, center.y - radius + 4f), Offset(center.x, center.y + radius - 4f), 1f)
                // Balance puck
                val px = center.x + puckNx * (radius * 0.82f)
                val py = center.y + puckNy * (radius * 0.82f)
                drawCircle(Color.White, radius = 3.5.dp.toPx(), center = Offset(px, py))
                drawCircle(Color.Black, radius = 3.5.dp.toPx(), center = Offset(px, py), style = Stroke(1f))
            }
        }

        // Numeric Readouts (Y / R / G / B)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            if (showMasterReadout) {
                WheelChannelValue("%.2f".format(safeMasterY), ResolveColors.TextSecondary)
            }
            WheelChannelValue("%.2f".format(safeR), ResolveColors.ScopeRed)
            WheelChannelValue("%.2f".format(safeG), ResolveColors.ScopeGreen)
            WheelChannelValue("%.2f".format(safeB), ResolveColors.ScopeBlue)
        }

        // Horizontal Master Jog Wheel Scrubber
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(15.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.InputFieldBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                .resolveHorizontalScrub(
                    value = safeMasterY,
                    minVal = safeRangeMin,
                    maxVal = safeRangeMax,
                    defaultValue = unityMaster,
                    pixelsForFullSpan = 150f,
                    onValueChange = onMasterChange
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.width <= 4f || size.height <= 4f) return@Canvas
                val ticks = 15
                for (i in 1 until ticks) {
                    val tx = (i.toFloat() / ticks) * size.width
                    drawLine(Color(0xFF474852), Offset(tx, 2f), Offset(tx, size.height - 2f), 1.2f)
                }
                val norm = ((safeMasterY - safeRangeMin) / (safeRangeMax - safeRangeMin).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
                drawCircle(ResolveColors.CoralRed, radius = 3f, center = Offset(norm * size.width, size.height / 2f))
            }
        }
    }
}

@Composable
internal fun WheelChannelValue(text: String, underlineColor: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextPrimary)
        Box(Modifier.width(18.dp).height(1.5.dp).background(underlineColor))
    }
}

@Composable
internal fun CompactDragScrubber(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    defaultValue: Float,
    decimals: Int,
    onValueChange: (Float) -> Unit
) {
    val safeMin = min(
        if (range.start.isFinite()) range.start else 0f,
        if (range.endInclusive.isFinite()) range.endInclusive else 1f
    )
    val safeMax = max(
        if (range.start.isFinite()) range.start else 0f,
        if (range.endInclusive.isFinite()) range.endInclusive else 1f
    )
    val safeDefault = (if (defaultValue.isFinite()) defaultValue else safeMin).coerceIn(safeMin, safeMax)
    val safeValue = (if (value.isFinite()) value else safeDefault).coerceIn(safeMin, safeMax)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.resolveHorizontalScrub(
            value = safeValue,
            minVal = safeMin,
            maxVal = safeMax,
            defaultValue = safeDefault,
            pixelsForFullSpan = 170f,
            onValueChange = onValueChange
        )
    ) {
        Text(label, fontSize = 9.sp, color = ResolveColors.TextMuted)
        Box(
            modifier = Modifier
                .background(ResolveColors.InputFieldBg, RoundedCornerShape(2.dp))
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp)
        ) {
            Text(
                text = "%.${decimals}f".format(safeValue),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = if (abs(safeValue - safeDefault) > 0.001f) ResolveColors.CoralRed else ResolveColors.TextPrimary
            )
        }
    }
}

/**
 * Vertical YRGB primary bar columns (`Lift`, `Gamma`, `Gain`, `Offset`) with luminance gang toggle and numeric readouts.
 * 日本語: `Lift` / `Gamma` / `Gain` / `Offset` の各YRGBチャンネルを垂直バーで個別調整するプライマリバー画面。
 */
@Composable
internal fun PrimariesBarsView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit,
    printerLightScale: Float = 1.0f,
    onChangePrinterLightScale: (Float) -> Unit = {},
    printerHotkeysOn: Boolean = false,
    onTogglePrinterHotkeys: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top strip: Printer Lights calibration (Full 1.0 / Half 0.5 / Quarter 0.25 + Hotkeys + M/R/G/B/C/M/Y +/-)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Printer Lights", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
            listOf("Full" to 1.0f, "Half" to 0.5f, "Qtr" to 0.25f).forEach { (lbl, sc) ->
                val sel = abs(printerLightScale - sc) < 0.05f
                Box(
                    modifier = Modifier
                        .height(17.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (sel) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                        .border(0.5.dp, if (sel) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { onChangePrinterLightScale(sc) }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(lbl, fontSize = 8.sp, color = ResolveColors.TextPrimary)
                }
            }
            Box(
                modifier = Modifier
                    .height(17.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (printerHotkeysOn) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
                    .clickable(onClick = onTogglePrinterHotkeys)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Hotkeys", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
            listOf(
                Triple("M", "Master", Color.White),
                Triple("R", "Red", ResolveColors.ScopeRed),
                Triple("G", "Green", ResolveColors.ScopeGreen),
                Triple("B", "Blue", ResolveColors.ScopeBlue),
                Triple("C", "Cyan", Color(0xFF00E4F9)),
                Triple("Mg", "Magenta", Color(0xFFE968B0)),
                Triple("Y", "Yellow", Color(0xFFF1C40F))
            ).forEach { (shortLbl, chName, col) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .height(17.dp)
                        .background(ResolveColors.SubToolbarBg, RoundedCornerShape(3.dp))
                        .border(0.5.dp, col.copy(alpha = 0.65f), RoundedCornerShape(3.dp))
                        .padding(horizontal = 2.dp)
                ) {
                    Text(
                        "-",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = col,
                        modifier = Modifier
                            .clickable {
                                onUpdateNode(ColorGradingEngine.applyPrinterLightStep(node, chName, -1f, printerLightScale))
                            }
                            .padding(horizontal = 3.dp)
                    )
                    Text(shortLbl, fontSize = 7.sp, color = ResolveColors.TextSecondary)
                    Text(
                        "+",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = col,
                        modifier = Modifier
                            .clickable {
                                onUpdateNode(ColorGradingEngine.applyPrinterLightStep(node, chName, +1f, printerLightScale))
                            }
                            .padding(horizontal = 3.dp)
                    )
                }
            }
            CompactDragScrubber("Lum Mix", node.lumMix, 0f..100f, 100f, 1) { onUpdateNode(node.copy(lumMix = it)) }
        }

        // 4x4 YRGB Vertical Bars Columns: Lift, Gamma, Gain, Offset
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            YrgbBarGroupColumn(
                title = "Lift",
                yVal = node.liftY, rVal = node.liftR, gVal = node.liftG, bVal = node.liftB,
                range = -0.5f..0.5f, unity = 0f,
                onChange = { ny, nr, ng, nb -> onUpdateNode(node.copy(liftY = ny, liftR = nr, liftG = ng, liftB = nb)) },
                onReset = { onUpdateNode(node.copy(liftY = 0f, liftR = 0f, liftG = 0f, liftB = 0f)) },
                modifier = Modifier.weight(1f)
            )
            YrgbBarGroupColumn(
                title = "Gamma",
                yVal = node.gammaY, rVal = node.gammaR, gVal = node.gammaG, bVal = node.gammaB,
                range = -0.6f..0.6f, unity = 0f,
                onChange = { ny, nr, ng, nb -> onUpdateNode(node.copy(gammaY = ny, gammaR = nr, gammaG = ng, gammaB = nb)) },
                onReset = { onUpdateNode(node.copy(gammaY = 0f, gammaR = 0f, gammaG = 0f, gammaB = 0f)) },
                modifier = Modifier.weight(1f)
            )
            YrgbBarGroupColumn(
                title = "Gain",
                yVal = node.gainY, rVal = node.gainR, gVal = node.gainG, bVal = node.gainB,
                range = 0.2f..2.5f, unity = 1f,
                onChange = { ny, nr, ng, nb -> onUpdateNode(node.copy(gainY = ny, gainR = nr, gainG = ng, gainB = nb)) },
                onReset = { onUpdateNode(node.copy(gainY = 1f, gainR = 1f, gainG = 1f, gainB = 1f)) },
                modifier = Modifier.weight(1f)
            )
            val offAvg = (node.offsetR + node.offsetG + node.offsetB) / 3f
            YrgbBarGroupColumn(
                title = "Offset",
                yVal = offAvg, rVal = node.offsetR, gVal = node.offsetG, bVal = node.offsetB,
                range = 0f..50f, unity = 25f,
                onChange = { ny, nr, ng, nb ->
                    if (abs(ny - offAvg) > 1e-4f) {
                        val d = ny - offAvg
                        onUpdateNode(node.copy(offsetR = (node.offsetR + d).coerceIn(-25f, 75f), offsetG = (node.offsetG + d).coerceIn(-25f, 75f), offsetB = (node.offsetB + d).coerceIn(-25f, 75f)))
                    } else {
                        onUpdateNode(node.copy(offsetR = nr, offsetG = ng, offsetB = nb))
                    }
                },
                onReset = { onUpdateNode(node.copy(offsetR = 25f, offsetG = 25f, offsetB = 25f)) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun YrgbBarGroupColumn(
    title: String,
    yVal: Float,
    rVal: Float,
    gVal: Float,
    bVal: Float,
    range: ClosedFloatingPointRange<Float>,
    unity: Float,
    onChange: (Float, Float, Float, Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(3.dp))
            .background(ResolveColors.SubToolbarBg)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Reset $title Bars",
                tint = ResolveColors.TextMuted,
                modifier = Modifier.size(10.dp).clickable(onClick = onReset)
            )
        }
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            SingleVerticalYrgbBar("Y", yVal, range, unity, Color.White) { onChange(it, rVal, gVal, bVal) }
            SingleVerticalYrgbBar("R", rVal, range, unity, ResolveColors.ScopeRed) { onChange(yVal, it, gVal, bVal) }
            SingleVerticalYrgbBar("G", gVal, range, unity, ResolveColors.ScopeGreen) { onChange(yVal, rVal, it, bVal) }
            SingleVerticalYrgbBar("B", bVal, range, unity, ResolveColors.ScopeBlue) { onChange(yVal, rVal, gVal, it) }
        }
    }
}

@Composable
internal fun SingleVerticalYrgbBar(
    ch: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unity: Float,
    color: Color,
    onValueChange: (Float) -> Unit
) {
    val minV = min(range.start, range.endInclusive)
    val maxV = max(range.start, range.endInclusive)
    val span = (maxV - minV).coerceAtLeast(0.001f)
    val safe = (if (value.isFinite()) value else unity).coerceIn(minV, maxV)
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxHeight()) {
        Box(
            modifier = Modifier
                .width(16.dp)
                .weight(1f)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF141518))
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .resolveVerticalScrub(
                    value = safe,
                    minVal = minV,
                    maxVal = maxV,
                    defaultValue = unity,
                    onValueChange = onValueChange
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.width <= 3f || size.height <= 4f) return@Canvas
                val unityY = (1f - (unity - minV) / span).coerceIn(0f, 1f) * size.height
                val valY = (1f - (safe - minV) / span).coerceIn(0f, 1f) * size.height
                val top = min(unityY, valY)
                val h = abs(valY - unityY).coerceAtLeast(2f)
                drawRect(color.copy(alpha = 0.80f), topLeft = Offset(2f, top), size = Size((size.width - 4f).coerceAtLeast(1f), h))
                drawLine(Color.White, Offset(1f, valY), Offset(size.width - 1f, valY), 1.6f)
            }
        }
        Text("%.2f".format(safe), fontSize = 7.sp, fontFamily = FontFamily.Monospace, color = if (abs(safe - unity) > 0.005f) color else ResolveColors.TextMuted)
        Text(ch, fontSize = 7.sp, color = ResolveColors.TextSecondary)
    }
}

/**
 * Logarithmic `Shadow`, `Midtone`, and `Highlight` grading wheels with `Low Range` and `High Range` crossover controls.
 * 日本語: `Low Range` / `High Range` のクロスオーバー帯域制御を備えた `Shadow` / `Midtone` / `Highlight` ログホイール画面。
 */
@Composable
internal fun LogWheelsView(node: ColorNode, onUpdateNode: (ColorNode) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Primaries - Log Wheels", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            CompactDragScrubber("Low Range", node.logLowRange, 0f..1f, 0.330f, 3) { onUpdateNode(node.copy(logLowRange = it)) }
            CompactDragScrubber("High Range", node.logHighRange, 0f..1f, 0.550f, 3) { onUpdateNode(node.copy(logHighRange = it)) }
        }
        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val logShadAvg = (node.logShadowR + node.logShadowG + node.logShadowB) / 3f
            InteractiveColorWheelControl(
                title = "Shadow",
                r = node.logShadowR, g = node.logShadowG, b = node.logShadowB,
                masterY = logShadAvg,
                unityChannel = 0f, unityMaster = 0f, maxDelta = 0.5f, masterRange = -0.5f..0.5f, minChannel = -1f, maxChannel = 1f, showMasterReadout = false,
                onRgbChange = { r, g, b -> onUpdateNode(node.copy(logShadowR = r, logShadowG = g, logShadowB = b)) },
                onMasterChange = { m ->
                    val diff = m - logShadAvg
                    onUpdateNode(
                        node.copy(
                            logShadowR = (node.logShadowR + diff).coerceIn(-1f, 1f),
                            logShadowG = (node.logShadowG + diff).coerceIn(-1f, 1f),
                            logShadowB = (node.logShadowB + diff).coerceIn(-1f, 1f)
                        )
                    )
                },
                onReset = { onUpdateNode(node.copy(logShadowR = 0f, logShadowG = 0f, logShadowB = 0f)) },
                modifier = Modifier.weight(1f)
            )
            val logMidAvg = (node.logMidtoneR + node.logMidtoneG + node.logMidtoneB) / 3f
            InteractiveColorWheelControl(
                title = "Midtone",
                r = node.logMidtoneR, g = node.logMidtoneG, b = node.logMidtoneB,
                masterY = logMidAvg,
                unityChannel = 0f, unityMaster = 0f, maxDelta = 0.5f, masterRange = -0.5f..0.5f, minChannel = -1f, maxChannel = 1f, showMasterReadout = false,
                onRgbChange = { r, g, b -> onUpdateNode(node.copy(logMidtoneR = r, logMidtoneG = g, logMidtoneB = b)) },
                onMasterChange = { m ->
                    val diff = m - logMidAvg
                    onUpdateNode(
                        node.copy(
                            logMidtoneR = (node.logMidtoneR + diff).coerceIn(-1f, 1f),
                            logMidtoneG = (node.logMidtoneG + diff).coerceIn(-1f, 1f),
                            logMidtoneB = (node.logMidtoneB + diff).coerceIn(-1f, 1f)
                        )
                    )
                },
                onReset = { onUpdateNode(node.copy(logMidtoneR = 0f, logMidtoneG = 0f, logMidtoneB = 0f)) },
                modifier = Modifier.weight(1f)
            )
            val logHighAvg = (node.logHighlightR + node.logHighlightG + node.logHighlightB) / 3f
            InteractiveColorWheelControl(
                title = "Highlight",
                r = node.logHighlightR, g = node.logHighlightG, b = node.logHighlightB,
                masterY = logHighAvg,
                unityChannel = 0f, unityMaster = 0f, maxDelta = 0.5f, masterRange = -0.5f..0.5f, minChannel = -1f, maxChannel = 1f, showMasterReadout = false,
                onRgbChange = { r, g, b -> onUpdateNode(node.copy(logHighlightR = r, logHighlightG = g, logHighlightB = b)) },
                onMasterChange = { m ->
                    val diff = m - logHighAvg
                    onUpdateNode(
                        node.copy(
                            logHighlightR = (node.logHighlightR + diff).coerceIn(-1f, 1f),
                            logHighlightG = (node.logHighlightG + diff).coerceIn(-1f, 1f),
                            logHighlightB = (node.logHighlightB + diff).coerceIn(-1f, 1f)
                        )
                    )
                },
                onReset = { onUpdateNode(node.copy(logHighlightR = 0f, logHighlightG = 0f, logHighlightB = 0f)) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

