/**
 * Left Secondary Grading Palettes — HDR Zones, RGB Mixer, Motion Effects, Color Match & Camera RAW (`ui.color`).
 *
 * Implements zone-based scene-referred HDR grading (`HdrZonesPaletteView` with `Black`, `Dark`,
 * `Shadow`, `Light`, `Highlight`, `Specular` wheels and zone falloff graph), 3x3 channel cross-talk
 * matrix `RgbMixerPaletteView` (with Monochrome & Preserve Luminance), temporal/spatial NR + motion blur
 * `MotionEffectsPaletteView`, 24-patch ColorChecker & Still Shot-Match `ColorMatchPaletteView`,
 * and non-destructive `CameraRawPaletteView` (ISO, Exposure, Kelvin Temp, Tint, Highlight Recovery).
 *
 * 日本語 (Japanese):
 * BookCut Studio 左セカンダリパレット群（HDRゾーン・RGBミキサー・モーションNR・カラーマッチ・Camera RAW） (`ui.color`)。
 * 6つの輝度帯域ホイールとフォールオフ曲線を持つ `HdrZonesPaletteView`、3x3チャンネルマトリクス `RgbMixerPaletteView`、
 * 時間軸／空間軸ノイズリダクションとモーションブラーを制御する `MotionEffectsPaletteView`、
 * 24パッチチャート合わせとスチルショットマッチを行う `ColorMatchPaletteView`、および `CameraRawPaletteView` を提供します。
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import kotlin.math.*

/**
 * Scene-referred HDR 6-zone grading palette (`Black`, `Dark`, `Shadow`, `Light`, `Highlight`, `Specular`) with exposure/saturation wheels and zone falloff curve.
 * 日本語: 6つの輝度ゾーン（`Black`〜`Specular`）ごとに露出・彩度・色相を精密制御し、ゾーン境界フォールオフ曲線を表示するHDRパレット。
 */
@Composable
internal fun HdrZonesPaletteView(node: ColorNode, onUpdateNode: (ColorNode) -> Unit) {
    var showZoneFalloffGraph by remember { mutableStateOf(false) }
    val hdr = node.hdrPalette

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Header + Zones Graph Toggle + Reset
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("HDR — 6 Photometric EV Zones", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            ResolvePillButton(
                text = if (showZoneFalloffGraph) "Wheels" else "Zones Graph",
                isPrimaryAccent = showZoneFalloffGraph,
                height = 18.dp,
                onClick = { showZoneFalloffGraph = !showZoneFalloffGraph }
            )
            CompactDragScrubber("Temp", hdr.temp, -4000f..4000f, 0f, 0) {
                onUpdateNode(node.copy(hdrPalette = hdr.copy(temp = it)))
            }
            CompactDragScrubber("Tint", hdr.tint, -150f..150f, 0f, 1) {
                onUpdateNode(node.copy(hdrPalette = hdr.copy(tint = it)))
            }
            CompactDragScrubber("Contrast", hdr.contrast, 0f..2f, 1f, 2) {
                onUpdateNode(node.copy(hdrPalette = hdr.copy(contrast = it)))
            }
            CompactDragScrubber("Pivot EV", hdr.pivotEv, -6f..6f, 0f, 2) {
                onUpdateNode(node.copy(hdrPalette = hdr.copy(pivotEv = it)))
            }
            CompactDragScrubber("Blk Off", hdr.blackOffset, -0.25f..0.25f, 0f, 3) {
                onUpdateNode(node.copy(hdrPalette = hdr.copy(blackOffset = it)))
            }
            CompactDragScrubber("M/D", hdr.midtoneDetail, -100f..100f, 0f, 1) {
                onUpdateNode(node.copy(hdrPalette = hdr.copy(midtoneDetail = it)))
            }
            CompactDragScrubber("Hue", hdr.hue, -180f..180f, 0f, 1) {
                onUpdateNode(node.copy(hdrPalette = hdr.copy(hue = it)))
            }
        }

        if (showZoneFalloffGraph) {
            // Photometric EV Zone Falloff Graph (-8..+8 EV)
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 3.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF16171C), RoundedCornerShape(4.dp))
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                ) {
                    if (size.width <= 8f || size.height <= 8f) return@Canvas
                    fun evToX(ev: Float): Float = ((ev + 8f) / 16f).coerceIn(0f, 1f) * size.width
                    for (ev in -6..6 step 2) {
                        val x = evToX(ev.toFloat())
                        drawLine(Color(0xFF2B2D36), Offset(x, 0f), Offset(x, size.height), 1f)
                    }
                    val zones = listOf(
                        Triple(hdr.black.zoneBoundaryEv, Color(0xFF7B61FF), true),
                        Triple(hdr.dark.zoneBoundaryEv, Color(0xFF4098F4), true),
                        Triple(hdr.shadow.zoneBoundaryEv, Color(0xFF00E4F9), true),
                        Triple(hdr.light.zoneBoundaryEv, Color(0xFF43C667), false),
                        Triple(hdr.highlight.zoneBoundaryEv, Color(0xFFF1C40F), false),
                        Triple(hdr.specular.zoneBoundaryEv, Color(0xFFFF6B57), false)
                    )
                    zones.forEach { (boundEv, col, isLower) ->
                        val p = Path()
                        val steps = 48
                        for (s in 0..steps) {
                            val ev = -8f + (s / steps.toFloat()) * 16f
                            val w = if (isLower) {
                                1f - ((ev - (boundEv - 1.2f)) / 2.4f).coerceIn(0f, 1f)
                            } else {
                                ((ev - (boundEv - 1.2f)) / 2.4f).coerceIn(0f, 1f)
                            }
                            val px = evToX(ev)
                            val py = size.height * (1f - 0.82f * w)
                            if (s == 0) p.moveTo(px, py) else p.lineTo(px, py)
                        }
                        drawPath(p, col, style = Stroke(1.5f))
                        val bx = evToX(boundEv)
                        drawLine(col.copy(alpha = 0.7f), Offset(bx, 0f), Offset(bx, size.height), 1.2f)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactDragScrubber("Black EV", hdr.black.zoneBoundaryEv, -7f..2f, -4.0f, 1) {
                        onUpdateNode(node.copy(hdrPalette = hdr.copy(black = hdr.black.copy(zoneBoundaryEv = it))))
                    }
                    CompactDragScrubber("Dark EV", hdr.dark.zoneBoundaryEv, -6f..3f, -1.5f, 1) {
                        onUpdateNode(node.copy(hdrPalette = hdr.copy(dark = hdr.dark.copy(zoneBoundaryEv = it))))
                    }
                    CompactDragScrubber("Shad EV", hdr.shadow.zoneBoundaryEv, -4f..4f, 1.0f, 1) {
                        onUpdateNode(node.copy(hdrPalette = hdr.copy(shadow = hdr.shadow.copy(zoneBoundaryEv = it))))
                    }
                    CompactDragScrubber("Light EV", hdr.light.zoneBoundaryEv, -4f..4f, -1.0f, 1) {
                        onUpdateNode(node.copy(hdrPalette = hdr.copy(light = hdr.light.copy(zoneBoundaryEv = it))))
                    }
                    CompactDragScrubber("High EV", hdr.highlight.zoneBoundaryEv, -3f..6f, 1.5f, 1) {
                        onUpdateNode(node.copy(hdrPalette = hdr.copy(highlight = hdr.highlight.copy(zoneBoundaryEv = it))))
                    }
                    CompactDragScrubber("Spec EV", hdr.specular.zoneBoundaryEv, -2f..7f, 4.0f, 1) {
                        onUpdateNode(node.copy(hdrPalette = hdr.copy(specular = hdr.specular.copy(zoneBoundaryEv = it))))
                    }
                }
            }
        } else {
            // Scrollable 6 Photometric Zone Wheels + Pinned Global Wheel
            Row(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.weight(3.1f).fillMaxHeight().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HdrZoneWheelCard(
                        title = "Black",
                        zone = hdr.black.copy(exposure = if (abs(node.hdrBlackExp) > 1e-4f && abs(hdr.black.exposure) <= 1e-4f) node.hdrBlackExp else hdr.black.exposure),
                        onZoneChange = { z ->
                            onUpdateNode(node.copy(hdrBlackExp = z.exposure, hdrPalette = hdr.copy(black = z)))
                        }
                    )
                    HdrZoneWheelCard(
                        title = "Dark",
                        zone = hdr.dark.copy(exposure = if (abs(node.hdrDarkExp) > 1e-4f && abs(hdr.dark.exposure) <= 1e-4f) node.hdrDarkExp else hdr.dark.exposure),
                        onZoneChange = { z ->
                            onUpdateNode(node.copy(hdrDarkExp = z.exposure, hdrPalette = hdr.copy(dark = z)))
                        }
                    )
                    HdrZoneWheelCard(
                        title = "Shadow",
                        zone = hdr.shadow.copy(exposure = if (abs(node.hdrShadowExp) > 1e-4f && abs(hdr.shadow.exposure) <= 1e-4f) node.hdrShadowExp else hdr.shadow.exposure),
                        onZoneChange = { z ->
                            onUpdateNode(node.copy(hdrShadowExp = z.exposure, hdrPalette = hdr.copy(shadow = z)))
                        }
                    )
                    HdrZoneWheelCard(
                        title = "Light",
                        zone = hdr.light.copy(exposure = if (abs(node.hdrLightExp) > 1e-4f && abs(hdr.light.exposure) <= 1e-4f) node.hdrLightExp else hdr.light.exposure),
                        onZoneChange = { z ->
                            onUpdateNode(node.copy(hdrLightExp = z.exposure, hdrPalette = hdr.copy(light = z)))
                        }
                    )
                    HdrZoneWheelCard(
                        title = "Highlight",
                        zone = hdr.highlight.copy(exposure = if (abs(node.hdrHighlightExp) > 1e-4f && abs(hdr.highlight.exposure) <= 1e-4f) node.hdrHighlightExp else hdr.highlight.exposure),
                        onZoneChange = { z ->
                            onUpdateNode(node.copy(hdrHighlightExp = z.exposure, hdrPalette = hdr.copy(highlight = z)))
                        }
                    )
                    HdrZoneWheelCard(
                        title = "Specular",
                        zone = hdr.specular.copy(exposure = if (abs(node.hdrSpecularExp) > 1e-4f && abs(hdr.specular.exposure) <= 1e-4f) node.hdrSpecularExp else hdr.specular.exposure),
                        onZoneChange = { z ->
                            onUpdateNode(node.copy(hdrSpecularExp = z.exposure, hdrPalette = hdr.copy(specular = z)))
                        }
                    )
                }
                // Pinned Global HDR Wheel on Right
                HdrZoneWheelCard(
                    title = "Global",
                    zone = hdr.global.copy(exposure = if (abs(node.hdrGlobalExp) > 1e-4f && abs(hdr.global.exposure) <= 1e-4f) node.hdrGlobalExp else hdr.global.exposure),
                    onZoneChange = { z ->
                        onUpdateNode(node.copy(hdrGlobalExp = z.exposure, hdrPalette = hdr.copy(global = z)))
                    },
                    isPinnedGlobal = true
                )
            }
        }
    }
}

@Composable
internal fun HdrZoneWheelCard(
    title: String,
    zone: HdrZoneSpec,
    onZoneChange: (HdrZoneSpec) -> Unit,
    isPinnedGlobal: Boolean = false
) {
    val latestZone by rememberUpdatedState(zone)
    val latestOnZoneChange by rememberUpdatedState(onZoneChange)
    val hueColors = remember {
        listOf(
            Color(0xFFFF4444), Color(0xFFF5D328), Color(0xFF44FF66),
            Color(0xFF28E7F5), Color(0xFF4466FF), Color(0xFFE844FF), Color(0xFFFF4444)
        )
    }
    Column(
        modifier = Modifier
            .width(if (isPinnedGlobal) 96.dp else 88.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(4.dp))
            .background(if (isPinnedGlobal) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = "Reset HDR $title",
                tint = ResolveColors.TextMuted,
                modifier = Modifier.size(10.dp).clickable {
                    onZoneChange(zone.copy(exposure = 0f, saturation = 1f, colorX = 0f, colorY = 0f))
                }
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .aspectRatio(1f)
                .pointerInput(Unit) {
                    var lastDownMs = 0L
                    awaitEachGesture {
                        val firstEv = awaitPointerEvent()
                        if (firstEv.buttons.isSecondaryPressed) {
                            firstEv.changes.forEach { it.consume() }
                            latestOnZoneChange(latestZone.copy(exposure = 0f, saturation = 1f, colorX = 0f, colorY = 0f))
                            return@awaitEachGesture
                        }
                        val down = firstEv.changes.firstOrNull { it.pressed } ?: return@awaitEachGesture
                        down.consume()
                        val now = down.uptimeMillis
                        if (now - lastDownMs in 1L..280L) {
                            lastDownMs = 0L
                            latestOnZoneChange(latestZone.copy(exposure = 0f, saturation = 1f, colorX = 0f, colorY = 0f))
                            return@awaitEachGesture
                        }
                        lastDownMs = now
                        val startX = latestZone.colorX.coerceIn(-1f, 1f)
                        val startY = latestZone.colorY.coerceIn(-1f, 1f)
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
                                val nx = (startX + delta.x / scale).coerceIn(-1f, 1f)
                                val ny = (startY + delta.y / scale).coerceIn(-1f, 1f)
                                latestOnZoneChange(latestZone.copy(colorX = nx, colorY = ny))
                            }
                        }
                        val rad = min(size.width, size.height) / 2f
                        if (maxMove <= 3.0f && rad > 4f && downPos.x.isFinite() && downPos.y.isFinite()) {
                            val nx = ((downPos.x - size.width / 2f) / (rad * 0.85f)).coerceIn(-1f, 1f)
                            val ny = ((downPos.y - size.height / 2f) / (rad * 0.85f)).coerceIn(-1f, 1f)
                            latestOnZoneChange(latestZone.copy(colorX = nx, colorY = ny))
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
                                    val nextExp = (latestZone.exposure + s * 0.12f).coerceIn(-4f, 4f)
                                    if (nextExp.isFinite()) latestOnZoneChange(latestZone.copy(exposure = nextExp))
                                }
                            }
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.minDimension <= 8f) return@Canvas
                val c = Offset(size.width / 2f, size.height / 2f)
                val r = (size.minDimension / 2f - 2f).coerceAtLeast(1f)
                drawCircle(Color(0xFF191A1F), radius = r, center = c)
                drawCircle(Brush.sweepGradient(hueColors, center = c), radius = r, center = c, style = Stroke(2.5.dp.toPx()))
                val px = c.x + zone.colorX.coerceIn(-1f, 1f) * (r * 0.8f)
                val py = c.y + zone.colorY.coerceIn(-1f, 1f) * (r * 0.8f)
                drawCircle(Color.White, radius = 3.dp.toPx(), center = Offset(px, py))
            }
        }
        CompactDragScrubber("Exp", zone.exposure, -4f..4f, 0f, 2) { onZoneChange(zone.copy(exposure = it)) }
        CompactDragScrubber("Sat", zone.saturation, 0f..2f, 1f, 2) { onZoneChange(zone.copy(saturation = it)) }
    }
}

/**
 * 3x3 RGB channel matrix mixer with Red/Green/Blue output sliders, Swap Channels, Monochrome mode, and Preserve Luminance.
 * 日本語: 赤・緑・青の出力チャンネルに対する3x3マトリクスミキシング、モノクロ化、輝度保持を行うRGBミキサーパレット。
 */
@Composable
internal fun RgbMixerPaletteView(node: ColorNode, onUpdateNode: (ColorNode) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("RGB Mixer (3×3)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            ResolvePillButton(
                text = "Swap R/G",
                height = 18.dp,
                onClick = {
                    onUpdateNode(
                        node.copy(
                            rgbOutRR = node.rgbOutGR, rgbOutRG = node.rgbOutGG, rgbOutRB = node.rgbOutGB,
                            rgbOutGR = node.rgbOutRR, rgbOutGG = node.rgbOutRG, rgbOutGB = node.rgbOutRB
                        )
                    )
                }
            )
            ResolvePillButton(
                text = "Swap G/B",
                height = 18.dp,
                onClick = {
                    onUpdateNode(
                        node.copy(
                            rgbOutGR = node.rgbOutBR, rgbOutGG = node.rgbOutBG, rgbOutGB = node.rgbOutBB,
                            rgbOutBR = node.rgbOutGR, rgbOutBG = node.rgbOutGG, rgbOutBB = node.rgbOutGB
                        )
                    )
                }
            )
            ResolvePillButton(
                text = "Swap R/B",
                height = 18.dp,
                onClick = {
                    onUpdateNode(
                        node.copy(
                            rgbOutRR = node.rgbOutBR, rgbOutRG = node.rgbOutBG, rgbOutRB = node.rgbOutBB,
                            rgbOutBR = node.rgbOutRR, rgbOutBG = node.rgbOutRG, rgbOutBB = node.rgbOutRB
                        )
                    )
                }
            )
        }
        // Full 3x3 Red / Green / Blue Output Matrix
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Red Output", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.ScopeRed)
                ResolveParameterSlider("R", node.rgbOutRR, -2f..2f, { onUpdateNode(node.copy(rgbOutRR = it)) }, 1f)
                ResolveParameterSlider("G", node.rgbOutRG, -2f..2f, { onUpdateNode(node.copy(rgbOutRG = it)) }, 0f)
                ResolveParameterSlider("B", node.rgbOutRB, -2f..2f, { onUpdateNode(node.copy(rgbOutRB = it)) }, 0f)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Green Output", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.ScopeGreen)
                ResolveParameterSlider("R", node.rgbOutGR, -2f..2f, { onUpdateNode(node.copy(rgbOutGR = it)) }, 0f)
                ResolveParameterSlider("G", node.rgbOutGG, -2f..2f, { onUpdateNode(node.copy(rgbOutGG = it)) }, 1f)
                ResolveParameterSlider("B", node.rgbOutGB, -2f..2f, { onUpdateNode(node.copy(rgbOutGB = it)) }, 0f)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Blue Output", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.ScopeBlue)
                ResolveParameterSlider("R", node.rgbOutBR, -2f..2f, { onUpdateNode(node.copy(rgbOutBR = it)) }, 0f)
                ResolveParameterSlider("G", node.rgbOutBG, -2f..2f, { onUpdateNode(node.copy(rgbOutBG = it)) }, 0f)
                ResolveParameterSlider("B", node.rgbOutBB, -2f..2f, { onUpdateNode(node.copy(rgbOutBB = it)) }, 1f)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = node.rgbMonochrome,
                    onCheckedChange = { onUpdateNode(node.copy(rgbMonochrome = it)) },
                    modifier = Modifier.size(16.dp),
                    colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                )
                Spacer(Modifier.width(4.dp))
                Text("Monochrome", fontSize = 10.sp, color = ResolveColors.TextSecondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = node.rgbPreserveLuminance,
                    onCheckedChange = { onUpdateNode(node.copy(rgbPreserveLuminance = it)) },
                    modifier = Modifier.size(16.dp),
                    colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                )
                Spacer(Modifier.width(4.dp))
                Text("Preserve Luminance", fontSize = 10.sp, color = ResolveColors.TextSecondary)
            }
        }
    }
}

/**
 * Temporal multi-frame and spatial luma/chroma noise reduction plus motion blur palette.
 * 日本語: 時間軸（フレーム間）および空間軸（輝度／色差）ノイズリダクションとモーションブラーを制御するモーションエフェクトパレット。
 */
@Composable
internal fun MotionEffectsPaletteView(node: ColorNode, onUpdateNode: (ColorNode) -> Unit) {
    Row(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Left: Temporal NR
        Column(
            modifier = Modifier
                .weight(0.95f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(4.dp))
                .background(ResolveColors.SubToolbarBg.copy(alpha = 0.55f))
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Temporal NR", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextDisabled)
                Box(
                    modifier = Modifier
                        .background(Color(0xFF422320), RoundedCornerShape(3.dp))
                        .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text("STUDIO ONLY", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = ResolveColors.CoralRed)
                }
            }
            Text("Frames: 0 (Temporal NR)", fontSize = 9.sp, color = ResolveColors.TextDisabled)
            ResolveParameterSlider("Luma", 0f, 0f..100f, {}, 0f, enabled = false)
            ResolveParameterSlider("Chroma", 0f, 0f..100f, {}, 0f, enabled = false)
        }

        // Right: Spatial NR
        Column(
            modifier = Modifier.weight(1.05f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Spatial NR (Active)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("Faster", "Better", "Enhanced").forEach { m ->
                    ResolvePillButton(
                        text = m,
                        isPrimaryAccent = node.spatialNrMode == m,
                        height = 17.dp,
                        onClick = { onUpdateNode(node.copy(spatialNrMode = m)) }
                    )
                }
                Text("|", fontSize = 8.sp, color = ResolveColors.TextMuted)
                listOf("Small", "Medium", "Large").forEach { rad ->
                    ResolvePillButton(
                        text = rad.take(3),
                        isPrimaryAccent = node.spatialNrRadius == rad,
                        height = 17.dp,
                        onClick = { onUpdateNode(node.copy(spatialNrRadius = rad)) }
                    )
                }
            }
            ResolveParameterSlider(
                label = "Luma",
                value = node.spatialNrLuma,
                valueRange = 0f..100f,
                onValueChange = { onUpdateNode(node.copy(spatialNrLuma = it)) },
                defaultValue = 0f,
                decimals = 1
            )
            ResolveParameterSlider(
                label = "Chroma",
                value = node.spatialNrChroma,
                valueRange = 0f..100f,
                onValueChange = { onUpdateNode(node.copy(spatialNrChroma = it)) },
                defaultValue = 0f,
                decimals = 1
            )
        }
    }
}

/**
 * Automatic 24-patch ColorChecker chart matching and Gallery Still Shot-Match palette with source/target gamma & color space selectors.
 * 日本語: 24パッチ標準カラーチャート自動補正およびギャラリースチルへのショットマッチを行うカラーマッチパレット。
 */
@Composable
internal fun ColorMatchPaletteView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit,
    galleryStills: List<GalleryStill> = emptyList(),
    onShotMatchStill: ((GalleryStill) -> Unit)? = null,
    isChartOverlayActive: Boolean = false,
    onToggleChartOverlay: (() -> Unit)? = null,
    onMatchColorChart: ((ResolveGammaCurve, ResolveColorSpace, ResolveGammaCurve, Float) -> Unit)? = null
) {
    val swatches = remember {
        listOf(
            0xFF735244, 0xFFC29682, 0xFF627A9D, 0xFF576C43, 0xFF8580B1, 0xFF67BDAA,
            0xFFD67E2C, 0xFF505BA6, 0xFFC15A63, 0xFF5E3C6C, 0xFF9DBC40, 0xFFE0A32E,
            0xFF383D96, 0xFF469449, 0xFFAF363C, 0xFFE7C71F, 0xFFBB5695, 0xFF0885A1,
            0xFFF3F3F2, 0xFFC8C8C8, 0xFFA0A0A0, 0xFF7A7A79, 0xFF555555, 0xFF343434
        )
    }
    var stillMenuOpen by remember { mutableStateOf(false) }
    var srcGammaMenu by remember { mutableStateOf(false) }
    var tgtSpaceMenu by remember { mutableStateOf(false) }
    var tgtGammaMenu by remember { mutableStateOf(false) }
    var tempMenu by remember { mutableStateOf(false) }

    var sourceGamma by remember { mutableStateOf(ResolveGammaCurve.GAMMA_2_4) }
    var targetSpace by remember { mutableStateOf(ResolveColorSpace.REC_709) }
    var targetGamma by remember { mutableStateOf(ResolveGammaCurve.GAMMA_2_4) }
    var targetTempK by remember { mutableFloatStateOf(6500f) }

    val gammaChoices = remember {
        listOf(
            ResolveGammaCurve.GAMMA_2_4,
            ResolveGammaCurve.SRGB,
            ResolveGammaCurve.DAVINCI_INTERMEDIATE,
            ResolveGammaCurve.BMD_FILM_GEN5,
            ResolveGammaCurve.SONY_SLOG3,
            ResolveGammaCurve.ARRI_LOGC3,
            ResolveGammaCurve.ARRI_LOGC4,
            ResolveGammaCurve.ACES_CCT
        )
    }
    val spaceChoices = remember {
        listOf(
            ResolveColorSpace.REC_709,
            ResolveColorSpace.DAVINCI_WIDE_GAMUT,
            ResolveColorSpace.BMD_WIDE_GAMUT_GEN5,
            ResolveColorSpace.SONY_SGAMUT3_CINE,
            ResolveColorSpace.ARRI_WIDE_GAMUT_3,
            ResolveColorSpace.ARRI_WIDE_GAMUT_4,
            ResolveColorSpace.ACES_AP1,
            ResolveColorSpace.REC_2020
        )
    }

    Row(
        modifier = Modifier.fillMaxSize().padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1.05f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (r in 0 until 4) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                    for (c in 0 until 6) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(19.dp)
                                .background(Color(swatches[r * 6 + c]), RoundedCornerShape(2.dp))
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier.weight(1.25f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("ColorChecker Classic (24-Patch)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                if (onToggleChartOverlay != null) {
                    ResolvePillButton(
                        text = if (isChartOverlayActive) "Chart Grid ON" else "Chart Grid",
                        isPrimaryAccent = isChartOverlayActive,
                        height = 18.dp,
                        onClick = onToggleChartOverlay
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Box {
                    ResolvePillButton("Src: ${sourceGamma.displayName} v", height = 18.dp, onClick = { srcGammaMenu = true })
                    DropdownMenu(expanded = srcGammaMenu, onDismissRequest = { srcGammaMenu = false }, containerColor = ResolveColors.PanelHeaderBg) {
                        gammaChoices.forEach { gm ->
                            DropdownMenuItem(
                                text = { Text(gm.displayName, fontSize = 11.sp) },
                                onClick = { srcGammaMenu = false; sourceGamma = gm }
                            )
                        }
                    }
                }
                Box {
                    ResolvePillButton("Tgt CS: ${targetSpace.displayName} v", height = 18.dp, onClick = { tgtSpaceMenu = true })
                    DropdownMenu(expanded = tgtSpaceMenu, onDismissRequest = { tgtSpaceMenu = false }, containerColor = ResolveColors.PanelHeaderBg) {
                        spaceChoices.forEach { sp ->
                            DropdownMenuItem(
                                text = { Text(sp.displayName, fontSize = 11.sp) },
                                onClick = { tgtSpaceMenu = false; targetSpace = sp }
                            )
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Box {
                    ResolvePillButton("Tgt γ: ${targetGamma.displayName} v", height = 18.dp, onClick = { tgtGammaMenu = true })
                    DropdownMenu(expanded = tgtGammaMenu, onDismissRequest = { tgtGammaMenu = false }, containerColor = ResolveColors.PanelHeaderBg) {
                        gammaChoices.forEach { gm ->
                            DropdownMenuItem(
                                text = { Text(gm.displayName, fontSize = 11.sp) },
                                onClick = { tgtGammaMenu = false; targetGamma = gm }
                            )
                        }
                    }
                }
                Box {
                    ResolvePillButton("${targetTempK.roundToInt()}K v", height = 18.dp, onClick = { tempMenu = true })
                    DropdownMenu(expanded = tempMenu, onDismissRequest = { tempMenu = false }, containerColor = ResolveColors.PanelHeaderBg) {
                        listOf(5000f, 5500f, 5600f, 6500f, 7500f).forEach { tk ->
                            DropdownMenuItem(
                                text = { Text("${tk.roundToInt()} K", fontSize = 11.sp) },
                                onClick = { tempMenu = false; targetTempK = tk }
                            )
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                ResolvePillButton(
                    text = "Match",
                    isPrimaryAccent = true,
                    height = 20.dp,
                    onClick = {
                        if (onMatchColorChart != null) {
                            onMatchColorChart(sourceGamma, targetSpace, targetGamma, targetTempK)
                        } else {
                            onUpdateNode(node.copy(contrast = 1.05f, saturation = 53f, temp = 80f))
                        }
                    }
                )
                if (galleryStills.isNotEmpty() && onShotMatchStill != null) {
                    Box {
                        ResolvePillButton(
                            text = "Shot Match Still v",
                            height = 20.dp,
                            onClick = { stillMenuOpen = true }
                        )
                        DropdownMenu(
                            expanded = stillMenuOpen,
                            onDismissRequest = { stillMenuOpen = false },
                            containerColor = ResolveColors.PanelHeaderBg
                        ) {
                            galleryStills.forEach { st ->
                                DropdownMenuItem(
                                    text = { Text("${st.label} (${st.timecode})", fontSize = 11.sp) },
                                    onClick = {
                                        stillMenuOpen = false
                                        onShotMatchStill(st)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Non-destructive Camera RAW decode overrides (ISO, Exposure EV, Color Temp Kelvin, Tint, Contrast, Highlight Recovery).
 * 日本語: ISO感度・露出補正・色温度・ティント・ハイライトリカバリを非破壊調整するCamera RAWパレット。
 */
@Composable
internal fun CameraRawPaletteView(
    node: ColorNode,
    onUpdateNode: (ColorNode) -> Unit,
    mediaItem: MediaPoolItem? = null,
    onUpdateMediaColorSpace: ((ResolveColorSpace, ResolveGammaCurve) -> Unit)? = null
) {
    var profileMenu by remember { mutableStateOf(false) }
    val curSpace = mediaItem?.inputColorSpace ?: ResolveColorSpace.REC_709
    val curGamma = mediaItem?.inputGamma ?: ResolveGammaCurve.GAMMA_2_4

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Camera RAW / Input Color Science (Gen 5)",
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary
            )
            if (mediaItem != null && onUpdateMediaColorSpace != null) {
                val presets = listOf(
                    Triple("Rec.709 / Gamma 2.4", ResolveColorSpace.REC_709, ResolveGammaCurve.GAMMA_2_4),
                    Triple("Studio WG / Intermediate", ResolveColorSpace.DAVINCI_WIDE_GAMUT, ResolveGammaCurve.DAVINCI_INTERMEDIATE),
                    Triple("Sony S-Gamut3.Cine / S-Log3", ResolveColorSpace.SONY_SGAMUT3_CINE, ResolveGammaCurve.SONY_SLOG3),
                    Triple("ARRI Wide Gamut 3 / LogC3", ResolveColorSpace.ARRI_WIDE_GAMUT_3, ResolveGammaCurve.ARRI_LOGC3),
                    Triple("ARRI Wide Gamut 4 / LogC4", ResolveColorSpace.ARRI_WIDE_GAMUT_4, ResolveGammaCurve.ARRI_LOGC4),
                    Triple("Camera Input: Gen 5 Film", ResolveColorSpace.BMD_WIDE_GAMUT_GEN5, ResolveGammaCurve.BMD_FILM_GEN5),
                    Triple("ACES AP1 / ACEScct", ResolveColorSpace.ACES_AP1, ResolveGammaCurve.ACES_CCT),
                    Triple("Rec.2020 / ST2084 PQ (HDR)", ResolveColorSpace.REC_2020, ResolveGammaCurve.ST2084_PQ)
                )
                Box {
                    ResolvePillButton(
                        text = "${curSpace.displayName} / ${curGamma.displayName} v",
                        isPrimaryAccent = curSpace != ResolveColorSpace.REC_709 || curGamma != ResolveGammaCurve.GAMMA_2_4,
                        height = 18.dp,
                        onClick = { profileMenu = true }
                    )
                    DropdownMenu(
                        expanded = profileMenu,
                        onDismissRequest = { profileMenu = false },
                        containerColor = ResolveColors.PanelHeaderBg
                    ) {
                        presets.forEach { (lbl, sp, gm) ->
                            DropdownMenuItem(
                                text = { Text(lbl, fontSize = 11.sp) },
                                onClick = {
                                    profileMenu = false
                                    onUpdateMediaColorSpace(sp, gm)
                                }
                            )
                        }
                    }
                }
            }
        }
        ResolveParameterSlider("Exposure (EV)", node.rawExposureEv, -5f..5f, { onUpdateNode(node.copy(rawExposureEv = it)) }, 0f, 2)
        ResolveParameterSlider("Color Temp (K)", node.rawColorTemp, 2000f..12000f, { onUpdateNode(node.copy(rawColorTemp = it)) }, 5600f, 0)
        ResolveParameterSlider("Tint", node.rawTint, -150f..150f, { onUpdateNode(node.copy(rawTint = it)) }, 0f, 1)
        // Unity default: RAW Sharpness = 10.0
        ResolveParameterSlider("Sharpness", node.rawSharpness, 0f..100f, { onUpdateNode(node.copy(rawSharpness = it)) }, 10.0f, 1)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Checkbox(
                checked = node.rawHighlightRecovery,
                onCheckedChange = { onUpdateNode(node.copy(rawHighlightRecovery = it)) },
                modifier = Modifier.size(15.dp),
                colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
            )
            Text("Highlight Recovery", fontSize = 9.sp, color = ResolveColors.TextSecondary)
            Spacer(Modifier.weight(1f))
            ResolvePillButton("Reset RAW", height = 18.dp, onClick = {
                onUpdateNode(
                    node.copy(
                        rawExposureEv = 0f,
                        rawColorTemp = 5600f,
                        rawTint = 0f,
                        rawSharpness = 10f,
                        rawHighlightRecovery = false
                    )
                )
            })
        }
    }
}

