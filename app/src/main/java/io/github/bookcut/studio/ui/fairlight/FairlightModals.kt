/**
 * BookCut Studio — Channel Dynamics & 6-Band Parametric Equalizer Floating Modals (`ui.fairlight`).
 *
 * Implements the interactive floating DSP windows for per-strip Channel Dynamics (Expander/Gate,
 * Compressor with soft knee & parallel dry/wet mix, Sidechain Key send/listen, Limiter, and live
 * Gain Reduction metering) and 6-Band Parametric Equalizer (real-time 2048-pt FFT RTA spectrum,
 * interactive drag nodes, 5 EQ personalities, and 12 filter/slope shapes).
 *
 * 日本語:
 * BookCut Studio のチャンネルダイナミクス＆6 バンド・パラメトリック EQ フローティングモーダル（`ui.fairlight`）。
 * エキスパンダー／ゲート・コンプレッサー（ソフトニー／パラレルミックス／サイドチェイン対応）・リミッター・
 * リアルタイム GR メーターを備えたダイナミクス画面と、2048 点 FFT スペクトラムアナライザ（RTA）および
 * 5 種の EQ パーソナリティ・12 種のフィルター形状を備えた 6 バンド EQ 画面を提供します。
 */
package io.github.bookcut.studio.ui.fairlight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.model.EqFilterShape
import io.github.bookcut.studio.core.model.FairlightChannelStrip
import io.github.bookcut.studio.core.model.FairlightDynamicsSettings
import io.github.bookcut.studio.core.model.FairlightEqBand
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import java.util.Locale
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln

/**
 * Compact pill toggle button used across floating audio EQ, Dynamics, Panner, and FX plugin modals.
 * 日本語: EQ・ダイナミクス・パンナー・FX モーダル内で共通使用される小型トグルチップ。
 */
@Composable
internal fun ModalToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = ResolveColors.CoralRed
) {
    val bg = if (active) accentColor.copy(alpha = 0.22f) else ResolveColors.InputFieldBg
    val border = if (active) accentColor else ResolveColors.SubtleBorder
    val fg = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted
    Box(
        modifier = modifier
            .height(21.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 9.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            maxLines = 1
        )
    }
}

/**
 * Channel Dynamics Floating Window.
 *
 * Includes interactive threshold/ratio/knee curve drag (`pointerInput(Unit)` + `rememberUpdatedState`),
 * Expander vs Gate mode, Soft Knee (`0..24 dB`), Parallel Dry/Wet (`0..100%`), Sidechain Key Send/Listen/Bus,
 * Limiter Ceiling & Release, Make-Up Gain, and a downward orange/red real-time Gain Reduction (`GR`) meter.
 *
 * 日本語: チャンネルダイナミクスのフローティング編集ウィンドウ。スレッショルド／レシオ／ニー曲線ドラッグ操作、
 * エキスパンダー／ゲート切替、ソフトニー、パラレル Dry/Wet、サイドチェイン Key 送信／試聴、リミッター、リアルタイム GR メーターを備えます。
 */
@Composable
fun FairlightDynamicsModalDialog(
    strip: FairlightChannelStrip,
    onUpdateDynamics: (FairlightDynamicsSettings) -> Unit,
    onDismiss: () -> Unit,
    gainReductionDb: Float = 0f,
    availableBusLabels: List<String> = listOf("SC Key 1", "Bus 1", "Submix 1")
) {
    val dyn = strip.dynamics
    val currentDyn by rememberUpdatedState(dyn)
    val currentOnUpdate by rememberUpdatedState(onUpdateDynamics)
    val safeGrDb = gainReductionDb.takeIf { it.isFinite() }?.coerceIn(0f, 36f) ?: 0f
    val keySourceOptions = remember(availableBusLabels, strip.id, strip.label) {
        buildList {
            add("None")
            add("Any Sidechain")
            availableBusLabels.forEach { candidate ->
                if (!candidate.equals("None", ignoreCase = true) &&
                    !candidate.equals("Any Sidechain", ignoreCase = true) &&
                    !candidate.equals(strip.label, ignoreCase = true) &&
                    !candidate.equals(strip.id, ignoreCase = true)
                ) {
                    add(candidate)
                }
            }
        }.distinct()
    }
    var keySourceMenuOpen by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(800.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Window Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (dyn.enabled) ResolveColors.CoralRed else ResolveColors.TextMuted)
                            .clickable { onUpdateDynamics(dyn.copy(enabled = !dyn.enabled)) }
                    )
                    Text(
                        text = "Dynamics — ${strip.label}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                    ModalToggleChip(
                        label = if (dyn.enabled) "ON" else "BYPASS",
                        active = dyn.enabled,
                        onClick = { onUpdateDynamics(dyn.copy(enabled = !dyn.enabled)) }
                    )
                    ModalToggleChip(
                        label = "SC Send",
                        active = dyn.sidechainSend,
                        onClick = {
                            val nextSend = !dyn.sidechainSend
                            onUpdateDynamics(
                                dyn.copy(
                                    sidechainSend = nextSend,
                                    sidechainListen = if (nextSend) false else dyn.sidechainListen,
                                    sidechainKeySource = if (nextSend) "None" else dyn.sidechainKeySource,
                                    enabled = true
                                )
                            )
                        }
                    )
                    ModalToggleChip(
                        label = "SC Listen",
                        active = dyn.sidechainListen,
                        onClick = {
                            val nextListen = !dyn.sidechainListen
                            onUpdateDynamics(
                                dyn.copy(
                                    sidechainListen = nextListen,
                                    sidechainSend = if (nextListen) false else dyn.sidechainSend,
                                    enabled = true
                                )
                            )
                        }
                    )
                    Box {
                        val activeKeySource = dyn.sidechainKeySource.ifBlank { "None" }
                        ModalToggleChip(
                            label = "Key: $activeKeySource",
                            active = !activeKeySource.equals("None", ignoreCase = true) || dyn.sidechainListen,
                            onClick = { keySourceMenuOpen = true }
                        )
                        DropdownMenu(
                            expanded = keySourceMenuOpen,
                            onDismissRequest = { keySourceMenuOpen = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            keySourceOptions.forEach { srcOption ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = srcOption,
                                            fontSize = 11.sp,
                                            fontWeight = if (srcOption.equals(activeKeySource, ignoreCase = true)) FontWeight.Bold else FontWeight.Normal,
                                            color = if (srcOption.equals(activeKeySource, ignoreCase = true)) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                        )
                                    },
                                    onClick = {
                                        keySourceMenuOpen = false
                                        onUpdateDynamics(
                                            dyn.copy(
                                                sidechainKeySource = srcOption,
                                                sidechainSend = if (!srcOption.equals("None", ignoreCase = true)) false else dyn.sidechainSend,
                                                enabled = true
                                            )
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResolvePillButton(
                        text = "Reset",
                        height = 22.dp,
                        onClick = { onUpdateDynamics(FairlightDynamicsSettings(enabled = true)) }
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Dynamics",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable(onClick = onDismiss)
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

            // Main Body: Interactive Transfer Curve + Live GR Meter + 3 Processor Columns
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(350.dp)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Interactive Input/Output Transfer Curve + Downward Orange/Red GR Bar
                Row(
                    modifier = Modifier
                        .width(250.dp)
                        .fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF121318))
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .pointerInput(Unit) {
                                var dragTarget = 0 // 0=compThresh/Ratio, 1=gateThresh, 2=slope/knee
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        val w = size.width.coerceAtLeast(1).toFloat()
                                        val h = size.height.coerceAtLeast(1).toFloat()
                                        val d = currentDyn
                                        val compX = ((d.compThresholdDb + 60f) / 60f).coerceIn(0f, 1f) * w
                                        val compY = (1f - ((d.compThresholdDb + 60f) / 60f)).coerceIn(0f, 1f) * h
                                        val gateX = ((d.gateThresholdDb + 60f) / 60f).coerceIn(0f, 1f) * w
                                        val gateY = (1f - ((d.gateThresholdDb + 60f) / 60f)).coerceIn(0f, 1f) * h
                                        val distComp = hypot(startOffset.x - compX, startOffset.y - compY)
                                        val distGate = hypot(startOffset.x - gateX, startOffset.y - gateY)
                                        dragTarget = when {
                                            d.gateEnabled && distGate < 24f && distGate < distComp -> 1
                                            startOffset.x > compX + 26f && d.compressorEnabled -> 2
                                            else -> 0
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        val w = size.width.coerceAtLeast(1).toFloat()
                                        val h = size.height.coerceAtLeast(1).toFloat()
                                        val d = currentDyn
                                        when (dragTarget) {
                                            1 -> {
                                                val dbX = ((change.position.x / w) * 60f - 60f).coerceIn(-60f, -5f)
                                                currentOnUpdate(d.copy(enabled = true, gateEnabled = true, gateThresholdDb = dbX))
                                            }
                                            2 -> {
                                                val nextRatio = (d.compRatio + (dragAmount.y / h) * 16f).coerceIn(1.0f, 20.0f)
                                                val nextKnee = (d.compKnee + (dragAmount.x / w) * 18f).coerceIn(0.0f, 24.0f)
                                                currentOnUpdate(
                                                    d.copy(
                                                        enabled = true,
                                                        compressorEnabled = true,
                                                        compRatio = nextRatio,
                                                        compKnee = nextKnee
                                                    )
                                                )
                                            }
                                            else -> {
                                                val dbX = ((change.position.x / w) * 60f - 60f).coerceIn(-50f, 0f)
                                                val nextRatio = (d.compRatio + (dragAmount.y / h) * 8f).coerceIn(1.0f, 20.0f)
                                                currentOnUpdate(
                                                    d.copy(
                                                        enabled = true,
                                                        compressorEnabled = true,
                                                        compThresholdDb = dbX,
                                                        compRatio = nextRatio
                                                    )
                                                )
                                            }
                                        }
                                    }
                                )
                            }
                            .padding(6.dp)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            for (step in 1..5) {
                                val pos = step / 6f
                                drawLine(Color(0xFF232630), Offset(w * pos, 0f), Offset(w * pos, h), 1f)
                                drawLine(Color(0xFF232630), Offset(0f, h * pos), Offset(w, h * pos), 1f)
                            }
                            drawLine(Color(0xFF343844), Offset(0f, h), Offset(w, 0f), 1f)

                            if (dyn.compressorEnabled && dyn.compKnee > 0.2f) {
                                val k0 = ((dyn.compThresholdDb - dyn.compKnee * 0.5f + 60f) / 60f).coerceIn(0f, 1f) * w
                                val k1 = ((dyn.compThresholdDb + dyn.compKnee * 0.5f + 60f) / 60f).coerceIn(0f, 1f) * w
                                drawRect(
                                    color = Color(0x224FC3F7),
                                    topLeft = Offset(k0, 0f),
                                    size = Size((k1 - k0).coerceAtLeast(2f), h)
                                )
                            }

                            val activeSettings = dyn.copy(enabled = true)
                            val path = Path()
                            val samples = 96
                            for (i in 0..samples) {
                                val normIn = i.toFloat() / samples.toFloat()
                                val inDb = -60f + normIn * 60f
                                val outDb = FairlightDspEngine.computeDynamicsOutputDb(activeSettings, inDb).coerceIn(-60f, 6f)
                                val x = normIn * w
                                val y = (1f - ((outDb + 60f) / 60f)).coerceIn(0f, 1f) * h
                                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(
                                path = path,
                                color = if (dyn.enabled) Color(0xFF4FC3F7) else ResolveColors.TextMuted,
                                style = Stroke(width = 2.2f)
                            )

                            if (dyn.gateEnabled) {
                                val gx = ((dyn.gateThresholdDb + 60f) / 60f).coerceIn(0f, 1f) * w
                                val gy = (1f - ((dyn.gateThresholdDb + 60f) / 60f)).coerceIn(0f, 1f) * h
                                drawCircle(Color(0xFF81C784), radius = 5.5f, center = Offset(gx, gy))
                            }
                            if (dyn.compressorEnabled) {
                                val cx = ((dyn.compThresholdDb + 60f) / 60f).coerceIn(0f, 1f) * w
                                val cy = (1f - ((dyn.compThresholdDb + 60f) / 60f)).coerceIn(0f, 1f) * h
                                drawCircle(ResolveColors.CoralRed, radius = 6f, center = Offset(cx, cy))
                            }
                        }
                        Text(
                            text = "Drag Thresh / Ratio / Knee",
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextMuted,
                            modifier = Modifier.align(Alignment.TopStart)
                        )
                    }

                    // Downward Orange/Red Gain Reduction Meter Bar
                    Column(
                        modifier = Modifier
                            .width(26.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF121318))
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(vertical = 4.dp, horizontal = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("GR", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF9800))
                        Spacer(Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .width(12.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color(0xFF1A1C22))
                        ) {
                            val grFrac = (safeGrDb / 30f).coerceIn(0f, 1f)
                            if (grFrac > 0.005f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(grFrac)
                                        .align(Alignment.TopCenter)
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(Color(0xFFFF9800), Color(0xFFE53935))
                                            )
                                        )
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = if (safeGrDb < 0.1f) "0.0" else "-${"%.1f".format(Locale.US, safeGrDb)}",
                            fontSize = 7.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (safeGrDb >= 6f) Color(0xFFFF7043) else ResolveColors.TextMuted
                        )
                    }
                }

                // Column 1: Expander / Gate
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Expander / Gate", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                        ModalToggleChip(
                            label = if (dyn.gateEnabled) "ON" else "OFF",
                            active = dyn.gateEnabled,
                            onClick = { onUpdateDynamics(dyn.copy(gateEnabled = !dyn.gateEnabled, enabled = true)) }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ModalToggleChip(
                            label = "Expander",
                            active = dyn.gateIsExpander,
                            onClick = { onUpdateDynamics(dyn.copy(gateIsExpander = true, gateEnabled = true, enabled = true)) }
                        )
                        ModalToggleChip(
                            label = "Gate",
                            active = !dyn.gateIsExpander,
                            onClick = { onUpdateDynamics(dyn.copy(gateIsExpander = false, gateEnabled = true, enabled = true)) }
                        )
                    }
                    ResolveParameterSlider(
                        label = "Thresh (dB)",
                        value = dyn.gateThresholdDb,
                        valueRange = -60f..0f,
                        onValueChange = { onUpdateDynamics(dyn.copy(gateThresholdDb = it, gateEnabled = true, enabled = true)) },
                        defaultValue = -45f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Range (dB)",
                        value = dyn.gateRangeDb,
                        valueRange = 0f..60f,
                        onValueChange = { onUpdateDynamics(dyn.copy(gateRangeDb = it, gateEnabled = true, enabled = true)) },
                        defaultValue = 24f,
                        decimals = 1
                    )
                    if (dyn.gateIsExpander) {
                        ResolveParameterSlider(
                            label = "Ratio (:1)",
                            value = dyn.gateRatio,
                            valueRange = 1.0f..10.0f,
                            onValueChange = { onUpdateDynamics(dyn.copy(gateRatio = it, gateEnabled = true, enabled = true)) },
                            defaultValue = 3.0f,
                            decimals = 1
                        )
                    }
                }

                // Column 2: Compressor (Threshold, Ratio, Knee 0..24dB, Dry/Wet, Attack, Hold, Release)
                Column(
                    modifier = Modifier
                        .weight(1.25f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Compressor", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                        ModalToggleChip(
                            label = if (dyn.compressorEnabled) "ON" else "OFF",
                            active = dyn.compressorEnabled,
                            onClick = { onUpdateDynamics(dyn.copy(compressorEnabled = !dyn.compressorEnabled, enabled = true)) }
                        )
                    }
                    ResolveParameterSlider(
                        label = "Thresh (dB)",
                        value = dyn.compThresholdDb,
                        valueRange = -50f..0f,
                        onValueChange = { onUpdateDynamics(dyn.copy(compThresholdDb = it, compressorEnabled = true, enabled = true)) },
                        defaultValue = -18f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Ratio (:1)",
                        value = dyn.compRatio,
                        valueRange = 1.0f..20.0f,
                        onValueChange = { onUpdateDynamics(dyn.copy(compRatio = it, compressorEnabled = true, enabled = true)) },
                        defaultValue = 3.0f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Knee (dB)",
                        value = dyn.compKnee.coerceIn(0f, 24f),
                        valueRange = 0.0f..24.0f,
                        onValueChange = { onUpdateDynamics(dyn.copy(compKnee = it, compressorEnabled = true, enabled = true)) },
                        defaultValue = 0.5f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Dry/Wet (%)",
                        value = dyn.compDryWet.coerceIn(0f, 100f),
                        valueRange = 0f..100f,
                        onValueChange = { onUpdateDynamics(dyn.copy(compDryWet = it, compressorEnabled = true, enabled = true)) },
                        defaultValue = 100f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Attack (ms)",
                        value = dyn.compAttackMs,
                        valueRange = 0.5f..100f,
                        onValueChange = { onUpdateDynamics(dyn.copy(compAttackMs = it, enabled = true)) },
                        defaultValue = 15f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Hold (ms)",
                        value = dyn.compHoldMs,
                        valueRange = 0f..500f,
                        onValueChange = { onUpdateDynamics(dyn.copy(compHoldMs = it, enabled = true)) },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Release (ms)",
                        value = dyn.compReleaseMs,
                        valueRange = 10f..1000f,
                        onValueChange = { onUpdateDynamics(dyn.copy(compReleaseMs = it, enabled = true)) },
                        defaultValue = 120f,
                        decimals = 0
                    )
                }

                // Column 3: Limiter + Make-Up Gain
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Limiter", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                        ModalToggleChip(
                            label = if (dyn.limiterEnabled) "ON" else "OFF",
                            active = dyn.limiterEnabled,
                            onClick = { onUpdateDynamics(dyn.copy(limiterEnabled = !dyn.limiterEnabled, enabled = true)) }
                        )
                    }
                    ResolveParameterSlider(
                        label = "Ceiling (dB)",
                        value = dyn.limiterThresholdDb,
                        valueRange = -24f..0f,
                        onValueChange = { onUpdateDynamics(dyn.copy(limiterThresholdDb = it, limiterEnabled = true, enabled = true)) },
                        defaultValue = -1.0f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Release (ms)",
                        value = dyn.limiterReleaseMs,
                        valueRange = 10f..500f,
                        onValueChange = { onUpdateDynamics(dyn.copy(limiterReleaseMs = it, limiterEnabled = true, enabled = true)) },
                        defaultValue = 80f,
                        decimals = 0
                    )
                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                    Text("Make-Up Gain", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                    ResolveParameterSlider(
                        label = "Gain (dB)",
                        value = dyn.makeUpGainDb,
                        valueRange = -12f..24f,
                        onValueChange = { onUpdateDynamics(dyn.copy(makeUpGainDb = it, enabled = true)) },
                        defaultValue = 0f,
                        decimals = 1
                    )
                }
            }
        }
    }
}

/**
 * Backward-compatible overload delegating `(eqOn, updatedBands)` to full `FairlightChannelStrip` updates.
 *
 * 日本語: `(eqOn, updatedBands)` コールバックを `FairlightChannelStrip` 全体の更新へ委譲する後方互換オーバーロードです。
 */
@Composable
fun FairlightParametricEqModalDialog(
    strip: FairlightChannelStrip,
    onUpdateEq: (Boolean, List<FairlightEqBand>) -> Unit,
    onDismiss: () -> Unit,
    sampleRate: Int = 48000
) {
    FairlightParametricEqModalDialog(
        strip = strip,
        onUpdateStrip = { updated -> onUpdateEq(updated.eqEnabled, updated.eqBands) },
        onDismiss = onDismiss,
        spectrumBinsDb = null,
        sampleRate = sampleRate
    )
}

/**
 * 6-Band Parametric Equalizer Floating Window.
 *
 * Features:
 * - Real-time 2048-pt Hann-windowed 64-bin FFT RTA Spectrum drawn behind the 6-band response curve.
 * - Zero-stale-closure `pointerInput(Unit)` + `rememberUpdatedState` interactive node dragging.
 * - All 5 EQ Personalities (`Clean`, `Earth`, `Air`, `Ice`, `Fire`) persisted to `strip.eqPersonality`.
 * - Full 12-shape cascaded slope selector (`HPF_6/12/18/24`, `LPF_6/12/18/24`, `LOW_SHELF`, `BELL`, `NOTCH`, `HIGH_SHELF`).
 *
 * 日本語: 6 バンド・パラメトリック EQ のフローティング編集ウィンドウ。2048 点 FFT による 64 ビンリアルタイム RTA スペクトラム表示、
 * バンドノードの直接ドラッグ操作、5 種の EQ パーソナリティ切替、全 12 種のフィルター／スロープ形状選択に対応します。
 */
@Composable
fun FairlightParametricEqModalDialog(
    strip: FairlightChannelStrip,
    onUpdateStrip: (FairlightChannelStrip) -> Unit,
    onDismiss: () -> Unit,
    spectrumBinsDb: FloatArray? = null,
    sampleRate: Int = 48000
) {
    val safeSampleRate = sampleRate.coerceIn(8000, 192000)
    val bands = strip.eqBands.ifEmpty { FairlightChannelStrip.defaultSixBands() }
    val currentStrip by rememberUpdatedState(strip)
    val currentBands by rememberUpdatedState(bands)
    val currentOnUpdateStrip by rememberUpdatedState(onUpdateStrip)
    var activeDragBandIdx by remember { mutableIntStateOf(-1) }
    var selectedBandTab by remember { mutableIntStateOf(0) }
    var showRtaSpectrum by remember { mutableStateOf(true) }

    val bandColors = listOf(
        Color(0xFFEF5350), // Band 1 Red
        Color(0xFFFFA726), // Band 2 Orange
        Color(0xFFFFEE58), // Band 3 Yellow
        Color(0xFF66BB6A), // Band 4 Green
        Color(0xFF42A5F5), // Band 5 Blue
        Color(0xFFAB47BC)  // Band 6 Purple
    )

    val minLog = ln(20f)
    val maxLog = ln(20000f)

    fun freqToXNorm(freqHz: Float): Float =
        ((ln(freqHz.coerceIn(20f, 20000f)) - minLog) / (maxLog - minLog)).coerceIn(0f, 1f)

    fun xNormToFreq(xNorm: Float): Float =
        exp(minLog + xNorm.coerceIn(0f, 1f) * (maxLog - minLog)).coerceIn(20f, 20000f)

    fun gainToYNorm(gainDb: Float): Float =
        (0.5f - (gainDb.coerceIn(-20f, 20f) / 40f)).coerceIn(0f, 1f)

    fun yNormToGain(yNorm: Float): Float =
        ((0.5f - yNorm.coerceIn(0f, 1f)) * 40f).coerceIn(-20f, 20f)

    fun isQControlledShape(shape: EqFilterShape): Boolean =
        shape.name.startsWith("HPF") || shape.name.startsWith("LPF") || shape == EqFilterShape.NOTCH

    fun qToYNorm(qFactor: Float): Float =
        (1f - ((qFactor.coerceIn(0.3f, 10.3f) - 0.3f) / 10.0f)).coerceIn(0f, 1f)

    fun yNormToQ(yNorm: Float): Float =
        (0.3f + (1f - yNorm.coerceIn(0f, 1f)) * 10.0f).coerceIn(0.3f, 10.3f)

    fun bandNodeYNorm(band: FairlightEqBand): Float =
        if (isQControlledShape(band.shape)) qToYNorm(band.qFactor) else gainToYNorm(band.gainDb)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(860.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Header: Bypass + EQ Personality (`Clean`, `Earth`, `Air`, `Ice`, `Fire`) + RTA Toggle + Reset
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModalToggleChip(
                        label = if (strip.eqEnabled) "EQ ON" else "BYPASS",
                        active = strip.eqEnabled,
                        onClick = { onUpdateStrip(strip.copy(eqEnabled = !strip.eqEnabled)) }
                    )
                    Text(
                        text = "Equalizer — ${strip.label}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                    Spacer(Modifier.width(4.dp))
                    FairlightDspEngine.EQ_PERSONALITIES.forEach { pName ->
                        ModalToggleChip(
                            label = pName,
                            active = strip.eqPersonality.equals(pName, ignoreCase = true),
                            onClick = { onUpdateStrip(strip.copy(eqPersonality = pName, eqEnabled = true)) }
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModalToggleChip(
                        label = "RTA",
                        active = showRtaSpectrum,
                        accentColor = Color(0xFF26C6DA),
                        onClick = { showRtaSpectrum = !showRtaSpectrum }
                    )
                    ResolvePillButton(
                        text = "Reset",
                        height = 22.dp,
                        onClick = {
                            onUpdateStrip(
                                strip.copy(
                                    eqEnabled = true,
                                    eqPersonality = "Clean",
                                    eqBands = FairlightChannelStrip.defaultSixBands()
                                )
                            )
                        }
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close EQ",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable(onClick = onDismiss)
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

            // Interactive 20 Hz .. 20 kHz Log-Frequency Response Graph + Real-Time 64-Bin FFT RTA Spectrum
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(215.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF111318))
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { tapOffset ->
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val bList = currentBands
                            var bestIdx = -1
                            var bestDist = 36f
                            bList.forEachIndexed { idx, band ->
                                val bx = freqToXNorm(band.frequencyHz) * w
                                val by = bandNodeYNorm(band) * h
                                val d = hypot(tapOffset.x - bx, tapOffset.y - by)
                                if (d < bestDist) {
                                    bestDist = d
                                    bestIdx = idx
                                }
                            }
                            if (bestIdx in bList.indices) {
                                selectedBandTab = bestIdx
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                val bList = currentBands
                                var bestIdx = -1
                                var bestDist = 38f
                                bList.forEachIndexed { idx, band ->
                                    val bx = freqToXNorm(band.frequencyHz) * w
                                    val by = bandNodeYNorm(band) * h
                                    val d = hypot(startOffset.x - bx, startOffset.y - by)
                                    if (d < bestDist) {
                                        bestDist = d
                                        bestIdx = idx
                                    }
                                }
                                activeDragBandIdx = bestIdx
                                if (bestIdx >= 0) selectedBandTab = bestIdx
                            },
                            onDragEnd = { activeDragBandIdx = -1 },
                            onDragCancel = { activeDragBandIdx = -1 },
                            onDrag = { change, _ ->
                                val idx = activeDragBandIdx
                                val s = currentStrip
                                val bList = currentBands
                                if (idx in bList.indices) {
                                    change.consume()
                                    val w = size.width.coerceAtLeast(1).toFloat()
                                    val h = size.height.coerceAtLeast(1).toFloat()
                                    val newFreq = xNormToFreq(change.position.x / w)
                                    val target = bList[idx]
                                    val updatedBand = if (isQControlledShape(target.shape)) {
                                        val newQ = yNormToQ(change.position.y / h)
                                        target.copy(enabled = true, frequencyHz = newFreq, qFactor = newQ)
                                    } else {
                                        val newGain = yNormToGain(change.position.y / h)
                                        target.copy(enabled = true, frequencyHz = newFreq, gainDb = newGain)
                                    }
                                    val updatedBands = bList.mapIndexed { i, b -> if (i == idx) updatedBand else b }
                                    currentOnUpdateStrip(s.copy(eqEnabled = true, eqBands = updatedBands))
                                }
                            }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height

                    val gridFreqs = floatArrayOf(50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f)
                    for (gf in gridFreqs) {
                        val x = freqToXNorm(gf) * w
                        drawLine(Color(0xFF22252F), Offset(x, 0f), Offset(x, h), 1f)
                    }

                    for (gDb in listOf(-15f, -10f, -5f, 0f, 5f, 10f, 15f)) {
                        val y = gainToYNorm(gDb) * h
                        val isZero = gDb == 0f
                        drawLine(
                            color = if (isZero) Color(0xFF3E4454) else Color(0xFF20232C),
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = if (isZero) 1.5f else 1f
                        )
                    }

                    // Live 2048-pt Hann-Windowed 64-Bin FFT RTA Spectrum Polygon (drawn behind EQ curve)
                    val rta = spectrumBinsDb
                    if (showRtaSpectrum && rta != null && rta.size >= 8) {
                        val rtaFill = Path()
                        val rtaStroke = Path()
                        rtaFill.moveTo(0f, h)
                        val count = rta.size
                        for (i in 0 until count) {
                            val x = (i.toFloat() / (count - 1).coerceAtLeast(1).toFloat()) * w
                            val dbNorm = ((rta[i].coerceIn(-90f, 0f) + 90f) / 90f).coerceIn(0f, 1f)
                            val y = (1f - dbNorm * 0.92f) * h
                            rtaFill.lineTo(x, y)
                            if (i == 0) rtaStroke.moveTo(x, y) else rtaStroke.lineTo(x, y)
                        }
                        rtaFill.lineTo(w, h)
                        rtaFill.close()
                        drawPath(
                            path = rtaFill,
                            brush = Brush.verticalGradient(
                                colors = listOf(Color(0x5526C6DA), Color(0x1426C6DA), Color(0x04000000))
                            )
                        )
                        drawPath(
                            path = rtaStroke,
                            color = Color(0x994DD0E1),
                            style = Stroke(width = 1.3f)
                        )
                    }

                    // Analytical Biquad Magnitude Curve via FairlightDspEngine.computeEqCurveDb (including Personality & Slopes)
                    val curvePath = Path()
                    val fillPath = Path()
                    val zeroY = gainToYNorm(0f) * h
                    fillPath.moveTo(0f, zeroY)
                    val steps = 200
                    for (i in 0..steps) {
                        val xn = i.toFloat() / steps.toFloat()
                        val freq = xNormToFreq(xn)
                        val db = if (strip.eqEnabled) {
                            FairlightDspEngine.computeEqCurveDb(bands, freq, safeSampleRate, strip.eqPersonality).coerceIn(-24f, 24f)
                        } else 0f
                        val x = xn * w
                        val y = gainToYNorm(db) * h
                        if (i == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    fillPath.lineTo(w, zeroY)
                    fillPath.close()

                    drawPath(fillPath, Color(0x2242A5F5))
                    drawPath(
                        path = curvePath,
                        color = if (strip.eqEnabled) Color(0xFF90CAF9) else ResolveColors.TextMuted,
                        style = Stroke(width = 2.2f)
                    )

                    bands.forEachIndexed { idx, band ->
                        val bx = freqToXNorm(band.frequencyHz) * w
                        val by = bandNodeYNorm(band) * h
                        val c = bandColors[idx % bandColors.size]
                        val isSel = idx == selectedBandTab
                        if (band.enabled) {
                            if (isSel) {
                                drawCircle(c.copy(alpha = 0.25f), radius = 12f, center = Offset(bx, by))
                            }
                            drawCircle(c, radius = 6.5f, center = Offset(bx, by))
                            drawCircle(Color.Black, radius = 2.5f, center = Offset(bx, by))
                        } else {
                            drawCircle(c.copy(alpha = 0.45f), radius = 5.5f, center = Offset(bx, by), style = Stroke(width = 1.5f))
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf("20 Hz", "100 Hz", "500 Hz", "1 kHz", "5 kHz", "20 kHz").forEach { lbl ->
                        Text(lbl, fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                    }
                }
            }

            // Slope Selector Bar for Currently Focused Band (`HPF 6/12/18/24`, `LPF 6/12/18/24`, Bell, Shelf, Notch)
            val focusedBandIdx = selectedBandTab.coerceIn(0, bands.lastIndex)
            val focusedBand = bands[focusedBandIdx]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.SubToolbarBg)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "Band ${focusedBand.bandNumber} Filter Slope:",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = bandColors[focusedBandIdx % bandColors.size]
                )
                EqFilterShape.entries.forEach { shape ->
                    val shortName = when (shape) {
                        EqFilterShape.HPF_6 -> "HPF 6dB"
                        EqFilterShape.HPF_12 -> "HPF 12dB"
                        EqFilterShape.HPF_18 -> "HPF 18dB"
                        EqFilterShape.HPF_24 -> "HPF 24dB"
                        EqFilterShape.LOW_SHELF -> "Lo-Shelf"
                        EqFilterShape.BELL -> "Bell"
                        EqFilterShape.NOTCH -> "Notch"
                        EqFilterShape.HIGH_SHELF -> "Hi-Shelf"
                        EqFilterShape.LPF_6 -> "LPF 6dB"
                        EqFilterShape.LPF_12 -> "LPF 12dB"
                        EqFilterShape.LPF_18 -> "LPF 18dB"
                        EqFilterShape.LPF_24 -> "LPF 24dB"
                    }
                    ModalToggleChip(
                        label = shortName,
                        active = focusedBand.shape == shape,
                        accentColor = bandColors[focusedBandIdx % bandColors.size],
                        onClick = {
                            val nextBands = bands.mapIndexed { i, b ->
                                if (i == focusedBandIdx) b.copy(shape = shape, enabled = true) else b
                            }
                            onUpdateStrip(strip.copy(eqEnabled = true, eqBands = nextBands))
                        }
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            // 6 Band Columns (Enable, Shape Cycle, Frequency, Gain, Q-Factor)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                bands.forEachIndexed { idx, band ->
                    val color = bandColors[idx % bandColors.size]
                    val isSelectedCol = idx == focusedBandIdx
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.SubToolbarBg)
                            .border(
                                width = if (isSelectedCol) 1.2.dp else 0.5.dp,
                                color = if (isSelectedCol) color else ResolveColors.SubtleBorder,
                                shape = RoundedCornerShape(4.dp)
                            )
                            .clickable { selectedBandTab = idx }
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
                                Text("Band ${band.bandNumber}", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                            }
                            ModalToggleChip(
                                label = if (band.enabled) "ON" else "OFF",
                                active = band.enabled,
                                accentColor = color,
                                onClick = {
                                    selectedBandTab = idx
                                    val next = bands.mapIndexed { i, b -> if (i == idx) b.copy(enabled = !b.enabled) else b }
                                    onUpdateStrip(strip.copy(eqBands = next))
                                }
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(20.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(ResolveColors.InputFieldBg)
                                .clickable {
                                    selectedBandTab = idx
                                    val shapes = EqFilterShape.entries
                                    val nextShape = shapes[(shapes.indexOf(band.shape) + 1) % shapes.size]
                                    val next = bands.mapIndexed { i, b -> if (i == idx) b.copy(shape = nextShape, enabled = true) else b }
                                    onUpdateStrip(strip.copy(eqEnabled = true, eqBands = next))
                                }
                                .padding(horizontal = 5.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(band.shape.label, fontSize = 8.sp, color = ResolveColors.TextSecondary, maxLines = 1)
                        }

                        ResolveParameterSlider(
                            label = "Freq (Hz)",
                            value = band.frequencyHz.coerceIn(20f, 20000f),
                            valueRange = 20f..20000f,
                            onValueChange = { hz ->
                                selectedBandTab = idx
                                val next = bands.mapIndexed { i, b -> if (i == idx) b.copy(frequencyHz = hz.coerceIn(20f, 20000f), enabled = true) else b }
                                onUpdateStrip(strip.copy(eqEnabled = true, eqBands = next))
                            },
                            defaultValue = 1000f,
                            decimals = 0
                        )

                        ResolveParameterSlider(
                            label = "Gain (dB)",
                            value = band.gainDb,
                            valueRange = -20f..20f,
                            onValueChange = { g ->
                                selectedBandTab = idx
                                val next = bands.mapIndexed { i, b -> if (i == idx) b.copy(gainDb = g, enabled = true) else b }
                                onUpdateStrip(strip.copy(eqEnabled = true, eqBands = next))
                            },
                            defaultValue = 0f,
                            decimals = 1
                        )

                        ResolveParameterSlider(
                            label = "Q",
                            value = band.qFactor,
                            valueRange = 0.3f..10.3f,
                            onValueChange = { q ->
                                selectedBandTab = idx
                                val next = bands.mapIndexed { i, b -> if (i == idx) b.copy(qFactor = q, enabled = true) else b }
                                onUpdateStrip(strip.copy(eqEnabled = true, eqBands = next))
                            },
                            defaultValue = 1.4f,
                            decimals = 2
                        )
                    }
                }
            }
        }
    }
}
