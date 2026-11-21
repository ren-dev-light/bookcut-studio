/**
 * BookCut Studio — Audio FX Rack, 3D Surround Panner, Voice Isolation & Bounce/Export Modals (`ui.fairlight`).
 *
 * Contains the floating parameter editors for all 14 built-in Audio FX plugins (Reverb, Delay, Chorus,
 * Flanger, De-Esser, De-Hummer, Vocal Channel, Modulation, Distortion, Stereo Width, etc.), the 2D/3D
 * Surround & Binaural Panner room pad, Track Voice Isolation & Dialogue Leveler controls, Bounce Mix
 * to Track dialog, and Export Audio Files dialog.
 *
 * 日本語:
 * BookCut Studio の 14 種オーディオ FX・3D パンナー・音声分離・バウンス／書き出しモーダル群（`ui.fairlight`）。
 * 全 14 種内蔵オーディオ FX プラグインの専用パラメータ編集画面、2D/3D サラウンド＆バイノーラルパンナー、
 * トラック別ボイスアイソレーション＆ダイアログレベラー、トラックへのミックスバウンス設定、
 * およびオーディオファイル書き出しダイアログを収録しています。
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.model.AppliedEffectInstance
import io.github.bookcut.studio.core.model.FairlightChannelStrip
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dedicated Audio FX Plugin Parameter Modal (`state.activeFairlightFxModalKey`) for all 14 Audio FX plugins.
 * Clicking any inserted FX slot in the Audio Mixer opens this modal with plugin-specific DSP sliders,
 * mode switches, Bypass toggle, Factory Presets, and Remove button.
 *
 * 日本語: 全 14 種オーディオ FX プラグイン専用のパラメータ編集モーダル。ミキサーの FX スロットから起動し、
 * 各エフェクト固有の DSP スライダー、モード切替、バイパス、ファクトリープリセット、削除操作を提供します。
 */
@Composable
fun FairlightFxPluginModalDialog(
    strip: FairlightChannelStrip,
    effect: AppliedEffectInstance,
    onUpdateEffect: (AppliedEffectInstance) -> Unit,
    onRemoveEffect: () -> Unit,
    onDismiss: () -> Unit
) {
    val pluginName = effect.displayName.ifBlank { effect.effectId }
    val specs = remember(pluginName) { FairlightDspEngine.getFxParameterSpecs(pluginName) }
    val normName = pluginName.trim().lowercase(Locale.US)

    fun setParam(key: String, value: Float) {
        val updatedMap = LinkedHashMap<String, Float>(effect.parameters)
        updatedMap[key] = value
        onUpdateEffect(effect.copy(enabled = true, parameters = updatedMap))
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (effect.enabled) ResolveColors.CoralRed else ResolveColors.TextMuted)
                            .clickable { onUpdateEffect(effect.copy(enabled = !effect.enabled)) }
                    )
                    Text(
                        text = "Audio FX — $pluginName (${strip.label})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModalToggleChip(
                        label = if (effect.enabled) "ACTIVE" else "BYPASSED",
                        active = effect.enabled,
                        onClick = { onUpdateEffect(effect.copy(enabled = !effect.enabled)) }
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close FX",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable(onClick = onDismiss)
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.SubToolbarBg)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Preset:", fontSize = 9.sp, color = ResolveColors.TextMuted)
                    listOf("Default" to 1.0f, "Subtle" to 0.55f, "Studio" to 1.25f).forEach { (presetLabel, scale) ->
                        ResolvePillButton(
                            text = presetLabel,
                            height = 20.dp,
                            onClick = {
                                val defaults = FairlightDspEngine.defaultParametersForFx(pluginName)
                                val scaled = specs.associate { spec ->
                                    val base = defaults[spec.key] ?: spec.defaultVal
                                    val v = if (presetLabel == "Default" || spec.key in setOf("baseHz", "mode", "shape", "listen", "learn", "swapLR", "invertL", "invertR", "monoBass")) {
                                        base
                                    } else {
                                        (base * scale).coerceIn(spec.minVal, spec.maxVal)
                                    }
                                    spec.key to v
                                }
                                onUpdateEffect(effect.copy(enabled = true, parameters = scaled))
                            }
                        )
                    }
                }
                ResolvePillButton(
                    text = "Remove FX",
                    height = 20.dp,
                    onClick = {
                        onRemoveEffect()
                        onDismiss()
                    }
                )
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (normName.contains("de-hummer") || normName.contains("dehummer")) {
                    val curBase = effect.parameters["baseHz"] ?: 60f
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AC Mains:", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        ModalToggleChip(
                            label = "50 Hz (+Harmonics)",
                            active = curBase < 55f,
                            onClick = { setParam("baseHz", 50f) }
                        )
                        ModalToggleChip(
                            label = "60 Hz (+Harmonics)",
                            active = curBase >= 55f,
                            onClick = { setParam("baseHz", 60f) }
                        )
                    }
                } else if (normName.contains("modulation")) {
                    val curMode = (effect.parameters["mode"] ?: 0f).toInt().coerceIn(0, 2)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Modulator:", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        listOf(0 to "Phaser", 1 to "Stereo Tremolo", 2 to "Ring Modulator").forEach { (mIdx, mName) ->
                            ModalToggleChip(
                                label = mName,
                                active = curMode == mIdx,
                                onClick = { setParam("mode", mIdx.toFloat()) }
                            )
                        }
                    }
                } else if (normName.contains("noise reduction")) {
                    val learning = (effect.parameters["learn"] ?: 0f) >= 0.5f
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModalToggleChip(
                            label = if (learning) "Learning Noise Profile..." else "Learn Noise Floor",
                            active = learning,
                            onClick = { setParam("learn", if (learning) 0f else 1f) }
                        )
                        Text(
                            text = "Play noise-only section with Learn active to capture spectral floor",
                            fontSize = 9.sp,
                            color = ResolveColors.TextMuted
                        )
                    }
                } else if (normName.contains("de-esser") || normName.contains("deesser")) {
                    val listening = (effect.parameters["listen"] ?: 0f) >= 0.5f
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModalToggleChip(
                            label = "Sibilance Band Listen (4-9 kHz)",
                            active = listening,
                            onClick = { setParam("listen", if (listening) 0f else 1f) }
                        )
                    }
                } else if (normName.contains("soft clipper") || normName.contains("clipper")) {
                    val isCubic = (effect.parameters["shape"] ?: 0f) >= 0.5f
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Curve:", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        ModalToggleChip(label = "Warm Tanh (4x OS)", active = !isCubic, onClick = { setParam("shape", 0f) })
                        ModalToggleChip(label = "Cubic Soft Clip (4x OS)", active = isCubic, onClick = { setParam("shape", 1f) })
                    }
                } else if (normName.contains("stereo fixer")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val monoB = (effect.parameters["monoBass"] ?: 0f) >= 0.5f
                        val swap = (effect.parameters["swapLR"] ?: 0f) >= 0.5f
                        val invL = (effect.parameters["invertL"] ?: 0f) >= 0.5f
                        val invR = (effect.parameters["invertR"] ?: 0f) >= 0.5f
                        ModalToggleChip("Mono Bass <120Hz", monoB, onClick = { setParam("monoBass", if (monoB) 0f else 1f) })
                        ModalToggleChip("Swap L/R", swap, onClick = { setParam("swapLR", if (swap) 0f else 1f) })
                        ModalToggleChip("Ø Left", invL, onClick = { setParam("invertL", if (invL) 0f else 1f) })
                        ModalToggleChip("Ø Right", invR, onClick = { setParam("invertR", if (invR) 0f else 1f) })
                    }
                }

                specs.filter { spec ->
                    spec.key !in setOf("mode", "learn", "listen", "shape", "swapLR", "invertL", "invertR", "monoBass")
                }.forEach { spec ->
                    val curVal = (effect.parameters[spec.key] ?: spec.defaultVal).coerceIn(spec.minVal, spec.maxVal)
                    val labelWithUnit = if (spec.unit.isNotBlank()) "${spec.label} (${spec.unit})" else spec.label
                    val dec = when (spec.unit) {
                        "%", "ms", "Hz", "x" -> 0
                        "dB" -> 1
                        else -> if ((spec.maxVal - spec.minVal) >= 20f) 1 else 2
                    }
                    ResolveParameterSlider(
                        label = labelWithUnit,
                        value = curVal,
                        valueRange = spec.minVal..spec.maxVal,
                        onValueChange = { next -> setParam(spec.key, next) },
                        defaultValue = spec.defaultVal,
                        decimals = dec
                    )
                }
            }
        }
    }
}

/**
 * 2D / 3D Surround & Binaural Audio Panner Modal (`state.activeFairlightPannerStripId`).
 * Interactive X/Y room pad + Z-Height bar + Spread, Divergence, LFE Level, and Binaural Headphone rendering.
 *
 * 日本語: 2D／3D サラウンド＆バイノーラル・オーディオパンナーモーダル。X/Y ルームパッド、Z 高さバー、スプレッド、
 * ダイバージェンス、LFE レベル、およびヘッドホン向けバイノーラルレンダリング設定を提供します。
 */
@Composable
fun Fairlight3DPannerModalDialog(
    strip: FairlightChannelStrip,
    onUpdateStrip: (FairlightChannelStrip) -> Unit,
    onDismiss: () -> Unit
) {
    val currentStrip by rememberUpdatedState(strip)
    val currentOnUpdate by rememberUpdatedState(onUpdateStrip)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "3D Audio Panner — ${strip.label}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                    ModalToggleChip(
                        label = "Binaural Headphone",
                        active = strip.binauralMonitoring,
                        onClick = { onUpdateStrip(strip.copy(binauralMonitoring = !strip.binauralMonitoring)) }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResolvePillButton(
                        text = "Center Reset",
                        height = 22.dp,
                        onClick = {
                            onUpdateStrip(
                                strip.copy(
                                    panX = 0f,
                                    panY = 0f,
                                    panZ = 0f,
                                    spread = 0f,
                                    divergence = 0f,
                                    lfeLevelDb = -100f
                                )
                            )
                        }
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Panner",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable(onClick = onDismiss)
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(290.dp)
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Interactive 2D X/Y Room Pad
                Box(
                    modifier = Modifier
                        .size(240.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF12141A))
                        .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                val nx = ((offset.x / w) * 2f - 1f).coerceIn(-1f, 1f)
                                val ny = (1f - (offset.y / h) * 2f).coerceIn(-1f, 1f)
                                currentOnUpdate(currentStrip.copy(panX = nx, panY = ny))
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                val nx = ((change.position.x / w) * 2f - 1f).coerceIn(-1f, 1f)
                                val ny = (1f - (change.position.y / h) * 2f).coerceIn(-1f, 1f)
                                currentOnUpdate(currentStrip.copy(panX = nx, panY = ny))
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        drawLine(Color(0xFF282C38), Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), 1f)
                        drawLine(Color(0xFF282C38), Offset(0f, h * 0.5f), Offset(w, h * 0.5f), 1f)
                        drawCircle(Color(0xFF232734), radius = w * 0.40f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(width = 1f))
                        drawRect(Color(0xFF2B3040), Offset(w * 0.12f, h * 0.12f), Size(w * 0.76f, h * 0.76f), style = Stroke(width = 1f))

                        val speakers = listOf(
                            Offset(w * 0.12f, h * 0.12f),
                            Offset(w * 0.50f, h * 0.08f),
                            Offset(w * 0.88f, h * 0.12f),
                            Offset(w * 0.12f, h * 0.88f),
                            Offset(w * 0.88f, h * 0.88f)
                        )
                        speakers.forEach { sp ->
                            drawCircle(Color(0xFF546E7A), radius = 4.5f, center = sp)
                        }

                        val px = ((strip.panX.coerceIn(-1f, 1f) + 1f) * 0.5f) * w
                        val py = ((1f - strip.panY.coerceIn(-1f, 1f)) * 0.5f) * h
                        val spreadRadius = 12f + strip.spread.coerceIn(0f, 1f) * w * 0.28f
                        drawCircle(Color(0x284FC3F7), radius = spreadRadius, center = Offset(px, py))
                        drawCircle(Color(0x664FC3F7), radius = spreadRadius, center = Offset(px, py), style = Stroke(width = 1.2f))
                        drawCircle(Color(0xFF4FC3F7), radius = 7.5f, center = Offset(px, py))
                        drawCircle(Color.White, radius = 2.8f, center = Offset(px, py))
                    }
                    Text("L", fontSize = 9.sp, color = ResolveColors.TextMuted, modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
                    Text("C", fontSize = 9.sp, color = ResolveColors.TextMuted, modifier = Modifier.align(Alignment.TopCenter).padding(4.dp))
                    Text("R", fontSize = 9.sp, color = ResolveColors.TextMuted, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                    Text("Ls", fontSize = 9.sp, color = ResolveColors.TextMuted, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
                    Text("Rs", fontSize = 9.sp, color = ResolveColors.TextMuted, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
                }

                // Interactive Z-Height Elevation Bar
                Column(
                    modifier = Modifier
                        .width(34.dp)
                        .height(240.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFF12141A))
                        .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .pointerInput(Unit) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                val h = size.height.coerceAtLeast(1).toFloat()
                                val nz = (1f - (change.position.y / h) * 2f).coerceIn(-1f, 1f)
                                currentOnUpdate(currentStrip.copy(panZ = nz))
                            }
                        }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Z", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextSecondary)
                    Canvas(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val cy = ((1f - strip.panZ.coerceIn(-1f, 1f)) * 0.5f) * size.height
                        drawLine(Color(0xFF2B3040), Offset(size.width * 0.5f, 0f), Offset(size.width * 0.5f, size.height), 2f)
                        drawCircle(ResolveColors.CoralRed, radius = 6f, center = Offset(size.width * 0.5f, cy))
                    }
                    Text(
                        text = "%+.1f".format(Locale.US, strip.panZ),
                        fontSize = 7.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextMuted
                    )
                }

                VerticalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

                // Numeric Spatial & Binaural Controls
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val panLabel = when {
                        abs(strip.panX) < 0.02f -> "Pan L/R (C)"
                        strip.panX < 0f -> "Pan L/R (L)"
                        else -> "Pan L/R (R)"
                    }
                    ResolveParameterSlider(
                        label = panLabel,
                        value = strip.panX * 100f,
                        valueRange = -100f..100f,
                        onValueChange = { onUpdateStrip(strip.copy(panX = (it / 100f).coerceIn(-1f, 1f))) },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Front/Boom",
                        value = strip.panY * 100f,
                        valueRange = -100f..100f,
                        onValueChange = { onUpdateStrip(strip.copy(panY = (it / 100f).coerceIn(-1f, 1f))) },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Height (Z)",
                        value = strip.panZ * 100f,
                        valueRange = -100f..100f,
                        onValueChange = { onUpdateStrip(strip.copy(panZ = (it / 100f).coerceIn(-1f, 1f))) },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Spread (%)",
                        value = strip.spread * 100f,
                        valueRange = 0f..100f,
                        onValueChange = { onUpdateStrip(strip.copy(spread = (it / 100f).coerceIn(0f, 1f))) },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Diverge (%)",
                        value = strip.divergence * 100f,
                        valueRange = 0f..100f,
                        onValueChange = { onUpdateStrip(strip.copy(divergence = (it / 100f).coerceIn(0f, 1f))) },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "LFE (dB)",
                        value = strip.lfeLevelDb.coerceIn(-100f, 6f),
                        valueRange = -100f..6f,
                        onValueChange = { onUpdateStrip(strip.copy(lfeLevelDb = it.coerceIn(-100f, 6f))) },
                        defaultValue = -100f,
                        decimals = 1
                    )
                }
            }
        }
    }
}

/**
 * Track-level Audio Voice Isolation & Dialogue Leveler Modal Dialog (`FairlightChannelStrip`).
 *
 * 日本語: トラック単位のボイスアイソレーション（声の分離・ノイズ抑制）およびダイアログレベラー（音量均一化）設定モーダルです。
 */
@Composable
fun FairlightTrackVoiceLevelerModalDialog(
    strip: FairlightChannelStrip,
    onUpdateStrip: (FairlightChannelStrip) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Modal Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${strip.label} — Track Voice Isolation & Dialogue Leveler",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResolvePillButton(
                        text = "Reset",
                        height = 22.dp,
                        onClick = {
                            onUpdateStrip(
                                strip.copy(
                                    voiceIsolationEnabled = false,
                                    voiceIsolationAmount = 50,
                                    dialogueLevelerEnabled = false,
                                    dialogueLevelerBgReduction = true,
                                    dialogueLevelerSoftness = 50f,
                                    dialogueLevelerOutputGainDb = 0f
                                )
                            )
                        }
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable(onClick = onDismiss)
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Independent Track Voice Isolation Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .border(
                            0.8.dp,
                            if (strip.voiceIsolationEnabled) ResolveColors.FairlightEqCyan else ResolveColors.SubtleBorder,
                            RoundedCornerShape(4.dp)
                        )
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Voice Isolation",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary
                        )
                        ModalToggleChip(
                            label = if (strip.voiceIsolationEnabled) "ON" else "OFF",
                            active = strip.voiceIsolationEnabled,
                            accentColor = ResolveColors.FairlightEqCyan,
                            onClick = {
                                onUpdateStrip(strip.copy(voiceIsolationEnabled = !strip.voiceIsolationEnabled))
                            }
                        )
                    }
                    ResolveParameterSlider(
                        label = "Amount (%)",
                        value = strip.voiceIsolationAmount.toFloat(),
                        valueRange = 0f..100f,
                        onValueChange = { v ->
                            if (v.isFinite()) {
                                onUpdateStrip(
                                    strip.copy(
                                        voiceIsolationAmount = v.roundToInt().coerceIn(0, 100)
                                    )
                                )
                            }
                        },
                        defaultValue = 50f,
                        decimals = 0
                    )
                }

                // 2. Independent Track Dialogue Leveler Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .border(
                            0.8.dp,
                            if (strip.dialogueLevelerEnabled) ResolveColors.FairlightDynGreen else ResolveColors.SubtleBorder,
                            RoundedCornerShape(4.dp)
                        )
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Dialogue Leveler",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary
                        )
                        ModalToggleChip(
                            label = if (strip.dialogueLevelerEnabled) "ON" else "OFF",
                            active = strip.dialogueLevelerEnabled,
                            accentColor = ResolveColors.FairlightDynGreen,
                            onClick = {
                                onUpdateStrip(strip.copy(dialogueLevelerEnabled = !strip.dialogueLevelerEnabled))
                            }
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.clickable {
                            onUpdateStrip(strip.copy(dialogueLevelerBgReduction = !strip.dialogueLevelerBgReduction))
                        }
                    ) {
                        Checkbox(
                            checked = strip.dialogueLevelerBgReduction,
                            onCheckedChange = { ch ->
                                onUpdateStrip(strip.copy(dialogueLevelerBgReduction = ch))
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Background Reduction (Protect Room Tone & Breaths)",
                            fontSize = 10.sp,
                            color = ResolveColors.TextSecondary
                        )
                    }
                    ResolveParameterSlider(
                        label = "Softness (%)",
                        value = strip.dialogueLevelerSoftness,
                        valueRange = 0f..100f,
                        onValueChange = { v ->
                            if (v.isFinite()) {
                                onUpdateStrip(strip.copy(dialogueLevelerSoftness = v.coerceIn(0f, 100f)))
                            }
                        },
                        defaultValue = 50f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Output Gain (dB)",
                        value = strip.dialogueLevelerOutputGainDb,
                        valueRange = -12f..12f,
                        onValueChange = { v ->
                            if (v.isFinite()) {
                                onUpdateStrip(strip.copy(dialogueLevelerOutputGainDb = v.coerceIn(-12f, 12f)))
                            }
                        },
                        defaultValue = 0f,
                        decimals = 1
                    )
                }
            }
        }
    }
}

/**
 * Audio "Bounce Mix to Track..." Dialog (Timeline > Bounce Mix to Track...).
 *
 * Allows selecting the Source Bus (`Bus 1` or any Submix/Aux bus), WAV bit depth (`16-bit PCM`,
 * `24-bit PCM`, `32-bit IEEE Float`), Destination Track (`New Track` or existing audio track), and
 * `+6 dB` double-mix protection (`Mute source tracks` or `Route bounced track to No Output`).
 *
 * 日本語: 「トラックへのミックスバウンス」設定ダイアログ。ソースバス選択、WAV ビット深度（16/24-bit PCM、32-bit Float）、
 * 出力先トラック指定、および二重ミックス（`+6 dB`）防止オプションを設定します。
 */
@Composable
fun FairlightBounceMixToTrackModalDialog(
    availableBuses: List<FairlightChannelStrip>,
    audioTracks: List<TimelineTrack> = emptyList(),
    onBounce: (
        sourceBusOrLabel: String,
        bitDepth: Int,
        muteSourceTracks: Boolean,
        routeBouncedToNoOutput: Boolean,
        destinationTrackName: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val busOptions = remember(availableBuses) {
        val list = mutableListOf("Bus 1")
        availableBuses.forEach { b ->
            val lbl = b.label.ifBlank { b.id }
            if (list.none { it.equals(lbl, ignoreCase = true) }) {
                list.add(lbl)
            }
        }
        list
    }
    var selectedSourceBus by remember(busOptions) { mutableStateOf(busOptions.firstOrNull() ?: "Bus 1") }
    var selectedBitDepth by remember { mutableIntStateOf(24) }
    var destinationTrackName by remember { mutableStateOf("Bounced Mix") }
    var muteSourceTracks by remember { mutableStateOf(true) }
    var routeBouncedToNoOutput by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(500.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Bounce Mix to Track",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close Bounce Mix",
                    tint = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable(onClick = onDismiss)
                )
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Mix Source Bus
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "Mix Source Bus",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        busOptions.forEach { busLabel ->
                            ModalToggleChip(
                                label = busLabel,
                                active = selectedSourceBus.equals(busLabel, ignoreCase = true),
                                onClick = { selectedSourceBus = busLabel }
                            )
                        }
                    }
                }

                // 2. Sample Format / Bit Depth
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "WAV Sample Format (48 kHz)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            16 to "16-bit PCM",
                            24 to "24-bit PCM",
                            32 to "32-bit IEEE Float"
                        ).forEach { (bits, label) ->
                            ModalToggleChip(
                                label = label,
                                active = selectedBitDepth == bits,
                                accentColor = ResolveColors.FairlightEqCyan,
                                onClick = { selectedBitDepth = bits }
                            )
                        }
                    }
                }

                // 3. Destination Track
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "Destination Track",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModalToggleChip(
                            label = "New Track (Bounced Mix)",
                            active = destinationTrackName.equals("Bounced Mix", ignoreCase = true),
                            onClick = { destinationTrackName = "Bounced Mix" }
                        )
                        audioTracks.forEach { tr ->
                            ModalToggleChip(
                                label = tr.name,
                                active = destinationTrackName.equals(tr.name, ignoreCase = true),
                                onClick = { destinationTrackName = tr.name }
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.InputFieldBg)
                            .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = destinationTrackName,
                            onValueChange = { destinationTrackName = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 11.sp,
                                color = ResolveColors.TextPrimary,
                                fontFamily = FontFamily.SansSerif
                            ),
                            cursorBrush = SolidColor(ResolveColors.CoralRed),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // 4. Double-Mix (+6 dB) Prevention Options
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { muteSourceTracks = !muteSourceTracks }
                    ) {
                        Checkbox(
                            checked = muteSourceTracks,
                            onCheckedChange = { muteSourceTracks = it },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Mute contributing source tracks after bounce (prevents +6 dB double-summing)",
                            fontSize = 10.sp,
                            color = ResolveColors.TextPrimary
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { routeBouncedToNoOutput = !routeBouncedToNoOutput }
                    ) {
                        Checkbox(
                            checked = routeBouncedToNoOutput,
                            onCheckedChange = { routeBouncedToNoOutput = it },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Route bounced track to No Output (keep live mix audible for archive print)",
                            fontSize = 10.sp,
                            color = ResolveColors.TextSecondary
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ResolvePillButton(
                        text = "Cancel",
                        height = 26.dp,
                        onClick = onDismiss
                    )
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Bounce Mix",
                        isPrimaryAccent = true,
                        height = 26.dp,
                        onClick = {
                            onBounce(
                                selectedSourceBus,
                                selectedBitDepth,
                                muteSourceTracks,
                                routeBouncedToNoOutput,
                                destinationTrackName.trim().ifBlank { "Bounced Mix" }
                            )
                        }
                    )
                }
            }
        }
    }
}

/**
 * Audio "Export Audio Files..." Dialog (File > Export Audio Files...).
 *
 * 日本語: トラック別ステムやクリップ音声を一括ファイル出力する「オーディオファイルの書き出し」設定ダイアログです。
 */
@Composable
fun FairlightExportAudioFilesModalDialog(
    defaultDirectory: String = "",
    onExport: (
        targetDirectory: String,
        bitDepth: Int,
        includeClipGain: Boolean,
        includeTrackFx: Boolean,
        exportStems: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var targetDirectory by remember(defaultDirectory) { mutableStateOf(defaultDirectory) }
    var selectedBitDepth by remember { mutableIntStateOf(24) }
    var includeClipGain by remember { mutableStateOf(true) }
    var includeTrackFx by remember { mutableStateOf(false) }
    var exportStems by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(480.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Export Audio Files",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close Export Audio Files",
                    tint = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable(onClick = onDismiss)
                )
            }
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "Destination Folder (blank = Project Audio Exports)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextSecondary
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.InputFieldBg)
                            .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = targetDirectory,
                            onValueChange = { targetDirectory = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 10.sp,
                                color = ResolveColors.TextPrimary,
                                fontFamily = FontFamily.Monospace
                            ),
                            cursorBrush = SolidColor(ResolveColors.CoralRed),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (targetDirectory.isEmpty()) {
                            Text(
                                text = "Default AudioExports folder",
                                fontSize = 10.sp,
                                color = ResolveColors.TextMuted
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "WAV Bit Depth (48 kHz)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            16 to "16-bit PCM",
                            24 to "24-bit PCM",
                            32 to "32-bit IEEE Float"
                        ).forEach { (bits, label) ->
                            ModalToggleChip(
                                label = label,
                                active = selectedBitDepth == bits,
                                accentColor = ResolveColors.FairlightEqCyan,
                                onClick = { selectedBitDepth = bits }
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { includeClipGain = !includeClipGain }
                    ) {
                        Checkbox(
                            checked = includeClipGain,
                            onCheckedChange = { includeClipGain = it },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Render Clip Volume, Keyframes, Fades & Elastic Wave Speed",
                            fontSize = 10.sp,
                            color = ResolveColors.TextPrimary
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { includeTrackFx = !includeTrackFx }
                    ) {
                        Checkbox(
                            checked = includeTrackFx,
                            onCheckedChange = { includeTrackFx = it },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Include Track EQ, Dynamics, Voice Isolation & Audio FX",
                            fontSize = 10.sp,
                            color = ResolveColors.TextPrimary
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.clickable { exportStems = !exportStems }
                    ) {
                        Checkbox(
                            checked = exportStems,
                            onCheckedChange = { exportStems = it },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Also Export Full-Length Track Stems (preserving Sidechain Ducking)",
                            fontSize = 10.sp,
                            color = ResolveColors.TextSecondary
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ResolvePillButton(
                        text = "Cancel",
                        height = 26.dp,
                        onClick = onDismiss
                    )
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Export Audio",
                        isPrimaryAccent = true,
                        height = 26.dp,
                        onClick = {
                            onExport(
                                targetDirectory.trim(),
                                selectedBitDepth,
                                includeClipGain,
                                includeTrackFx,
                                exportStems
                            )
                        }
                    )
                }
            }
        }
    }
}
