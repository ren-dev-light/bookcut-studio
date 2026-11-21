/**
 * BookCut Studio — Audio Top Toolbar, Loudness Monitoring Bridge & Reference Video Viewer (`ui.fairlight`).
 *
 * Renders the Audio Page upper toolbar (panel toggles, bus creation, bounce/export triggers), the
 * broadcast Control Room & Loudness Monitoring Bridge (`Integrated`, `Short-Term`, `Momentary` LUFS,
 * `True Peak` dBTP, loudness history trace, Control Room dim/mono/level), vertical dBFS peak/hold
 * meters, and the docked synchronized video reference viewer.
 *
 * 日本語:
 * BookCut Studio のオーディオ上部ツールバー・ラウドネス監視ブリッジ・参照ビデオビューア（`ui.fairlight`）。
 * パネル表示切替やバウンス操作を備える上部ツールバー、統合／短期／瞬間 LUFS・トゥルーピーク（dBTP）・
 * ラウドネス履歴グラフ・コントロールルーム減衰（Dim／Mono）を備えたモニタリングブリッジ、
 * 垂直 dBFS ピークメーター、およびタイムライン同期リファレンス映像ビューアを描画します。
 */
package io.github.bookcut.studio.ui.fairlight

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.util.Locale
import kotlin.math.*

/**
 * Top workspace toolbar for the Audio Page with panel visibility toggles, bus creation, and bounce/export actions.
 * 日本語: パネル表示切替・バス追加・バウンス／書き出し操作を備えたオーディオページ上部ツールバー。
 */
@Composable
internal fun FairlightTopToolbar(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    showGroupsPanel: Boolean,
    onToggleGroups: () -> Unit,
    showMetadataPanel: Boolean,
    onToggleMetadata: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ResolveToolbarToggle(
                label = "Media Pool",
                icon = Icons.Default.Folder,
                active = state.fairlightShowMediaPool,
                onClick = {
                    controller.updateUi {
                        it.copy(
                            fairlightShowMediaPool = !it.fairlightShowMediaPool,
                            fairlightShowIndex = false,
                            fairlightShowSoundLibrary = false
                        )
                    }
                }
            )
            ResolveToolbarToggle(
                label = "Effects",
                icon = Icons.Default.Build,
                active = state.fairlightShowEffects,
                onClick = {
                    controller.updateUi {
                        it.copy(
                            fairlightShowEffects = !it.fairlightShowEffects,
                            fairlightShowIndex = false,
                            fairlightShowSoundLibrary = false
                        )
                    }
                }
            )
            ResolveToolbarToggle(
                label = "Index",
                icon = Icons.Default.Menu,
                active = state.fairlightShowIndex,
                onClick = {
                    controller.updateUi {
                        val next = !it.fairlightShowIndex
                        it.copy(
                            fairlightShowIndex = next,
                            fairlightShowSoundLibrary = if (next) false else it.fairlightShowSoundLibrary,
                            fairlightShowMediaPool = if (next) false else it.fairlightShowMediaPool,
                            fairlightShowEffects = if (next) false else it.fairlightShowEffects
                        )
                    }
                }
            )
            ResolveToolbarToggle(
                label = "Groups",
                icon = Icons.Default.AccountTree,
                active = showGroupsPanel,
                onClick = onToggleGroups
            )
            ResolveToolbarToggle(
                label = "Sound Library",
                icon = Icons.Default.VolumeUp,
                active = state.fairlightShowSoundLibrary,
                onClick = {
                    controller.updateUi {
                        val next = !it.fairlightShowSoundLibrary
                        it.copy(
                            fairlightShowSoundLibrary = next,
                            fairlightShowIndex = if (next) false else it.fairlightShowIndex,
                            fairlightShowMediaPool = if (next) false else it.fairlightShowMediaPool,
                            fairlightShowEffects = if (next) false else it.fairlightShowEffects
                        )
                    }
                }
            )
            ResolveToolbarToggle(
                label = "ADR",
                icon = Icons.Default.Mic,
                active = state.fairlightShowAdr,
                onClick = {
                    controller.updateUi { it.copy(fairlightShowAdr = !it.fairlightShowAdr) }
                }
            )
        }

        Spacer(Modifier.weight(1f))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = state.activeProject.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (state.isEdited) {
                Text(text = "Edited", fontSize = 10.sp, color = ResolveColors.TextMuted)
            }
        }

        Spacer(Modifier.weight(1f))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ResolveToolbarToggle(
                label = "Viewer",
                icon = Icons.Default.PlayArrow,
                active = state.fairlightFloatingVideoViewer,
                tooltip = "Toggle Floating Audio Video Viewer",
                onClick = {
                    controller.updateUi { it.copy(fairlightFloatingVideoViewer = !it.fairlightFloatingVideoViewer) }
                }
            )
            ResolveToolbarToggle(
                label = "Mixer",
                icon = Icons.Default.Tune,
                active = state.fairlightShowMixer,
                onClick = {
                    controller.updateUi { it.copy(fairlightShowMixer = !it.fairlightShowMixer) }
                }
            )
            ResolveToolbarToggle(
                label = "Meters",
                icon = Icons.Default.Equalizer,
                active = state.fairlightShowMetersBridge,
                tooltip = "Toggle Upper Monitoring Bridge",
                onClick = {
                    controller.updateUi { it.copy(fairlightShowMetersBridge = !it.fairlightShowMetersBridge) }
                }
            )
            ResolveToolbarToggle(
                label = "Metadata",
                icon = Icons.Default.Info,
                active = showMetadataPanel,
                onClick = onToggleMetadata
            )
            ResolveToolbarToggle(
                label = "Inspector",
                icon = Icons.Default.Settings,
                active = state.fairlightShowInspector,
                onClick = {
                    controller.updateUi { it.copy(fairlightShowInspector = !it.fairlightShowInspector) }
                }
            )
        }
    }
}

/**
 * Broadcast Control Room & ITU-R BS.1770-4 Loudness Monitoring Bridge (`LUFS`, `dBTP`, loudness graph, Dim/Mono).
 * 日本語: BS.1770-4 ラウドネス計測（統合／短期／瞬間 LUFS・True Peak）・履歴グラフ・Dim／Mono 制御を備えたモニタリングブリッジ。
 */
@Composable
internal fun FairlightMonitoringBridge(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    fps: Double,
    useRelativeLuUnits: Boolean,
    onToggleLuUnits: () -> Unit,
    showVideoScroller: Boolean,
    onToggleVideoScroller: () -> Unit,
    controller: ResolveController
) {
    val dimPenaltyDb = if (state.editDimAudio) -20f else 0f
    val crVolDb = state.fairlightControlRoomVolumeDb.takeIf { it.isFinite() }?.coerceIn(-40f, 12f) ?: 0f
    val busLeftDb = (state.liveAudioLeftDb.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 12f)
    val busRightDb = (state.liveAudioRightDb.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 12f)
    val monoFolddownBusDb = run {
        val linL = if (busLeftDb <= -59.9f) 0f else FairlightDspEngine.dbToLinear(busLeftDb)
        val linR = if (busRightDb <= -59.9f) 0f else FairlightDspEngine.dbToLinear(busRightDb)
        val monoLin = 0.5f * (linL + linR)
        if (monoLin <= 1e-3f) -60f else (20f * log10(monoLin)).coerceIn(-60f, 12f)
    }
    val ctrlLeftDb = if (state.fairlightControlRoomMuted) {
        -60f
    } else if (state.fairlightMonoFolddown) {
        (monoFolddownBusDb + dimPenaltyDb + crVolDb).coerceIn(-60f, 6f)
    } else {
        (busLeftDb + dimPenaltyDb + crVolDb).coerceIn(-60f, 6f)
    }
    val ctrlRightDb = if (state.fairlightControlRoomMuted) {
        -60f
    } else if (state.fairlightMonoFolddown) {
        ctrlLeftDb
    } else {
        (busRightDb + dimPenaltyDb + crVolDb).coerceIn(-60f, 6f)
    }

    val loudness = state.loudnessReading
    val activeStdSpec = FAIRLIGHT_LOUDNESS_STANDARDS.firstOrNull {
        it.id.equals(project.settings.loudnessScaleName, ignoreCase = true) ||
            it.id.equals(loudness.standard, ignoreCase = true) ||
            (it.id == "BS.1770-4" && (
                project.settings.loudnessScaleName.contains("1770", ignoreCase = true) ||
                    loudness.standard.contains("1770", ignoreCase = true)
                ))
    } ?: FAIRLIGHT_LOUDNESS_STANDARDS.first()
    val targetLufs = project.settings.targetLoudnessLufs.takeIf { it.isFinite() }?.toFloat() ?: activeStdSpec.targetLufs.toFloat()

    val safeMomentary = (loudness.momentaryLufs.takeIf { it.isFinite() } ?: -60f).coerceIn(-70f, 6f)
    val safeShort = (loudness.shortTermLufs.takeIf { it.isFinite() } ?: -60f).coerceIn(-70f, 6f)
    val safeShortMax = (loudness.shortTermMaxLufs.takeIf { it.isFinite() } ?: -60f).coerceIn(-70f, 6f)
    val safeRange = (loudness.loudnessRangeLu.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 60f)
    val safeIntegrated = (loudness.integratedLufs.takeIf { it.isFinite() } ?: -60f).coerceIn(-70f, 6f)
    val safeTruePeak = (loudness.truePeakDbtp.takeIf { it.isFinite() } ?: -60f).coerceIn(-70f, 12f)
    val isPlus18Scale = loudness.scaleMode.contains("18")

    fun formatLoudnessValue(absLufs: Float): String {
        return if (useRelativeLuUnits) {
            "%+.1f".format(Locale.US, absLufs - targetLufs)
        } else {
            "%.1f".format(Locale.US, absLufs)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(174.dp)
            .background(Color(0xFF131418))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 1. Multi-Track Peak Meters (1..16)
        Column(
            modifier = Modifier
                .weight(1.05f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(4.dp))
                .background(ResolveColors.GlobalBarBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Tracks 1–16 (dBFS)", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextSecondary)
                Text("0 .. -50", fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                for (ch in 1..16) {
                    val trackObj = timeline.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == ch }
                    val trackExists = trackObj != null
                    val livePair = state.liveTrackPeaksDb[ch]
                    val chLeftDb = if (!trackExists || trackObj?.isMuted == true) {
                        -60f
                    } else {
                        (livePair?.first?.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                    }
                    val chRightDb = if (!trackExists || trackObj?.isMuted == true) {
                        -60f
                    } else {
                        (livePair?.second?.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        VerticalDbMeterBar(
                            levelDb = chLeftDb,
                            secondChannelDb = if (trackExists) chRightDb else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "$ch",
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (trackExists) ResolveColors.AudioTrackBar else ResolveColors.TextDisabled
                        )
                    }
                }
            }
        }

        // 2. Bus 1 + Control Room Section (Speaker Volume dB, DIM -20dB, MUTE, MONO Folddown, True Peak dBTP)
        Row(
            modifier = Modifier
                .width(196.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(4.dp))
                .background(ResolveColors.GlobalBarBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .padding(horizontal = 7.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Column(
                modifier = Modifier
                    .width(42.dp)
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Bus 1", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.CoralRed)
                Spacer(Modifier.height(4.dp))
                VerticalDbMeterBar(
                    levelDb = busLeftDb,
                    secondChannelDb = busRightDb,
                    modifier = Modifier
                        .width(22.dp)
                        .weight(1f)
                )
                Spacer(Modifier.height(2.dp))
                Text("2.0", fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary)
            }

            VerticalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            val curCrVol by rememberUpdatedState(crVolDb)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Control Room", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .padding(vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val tpVal = if (loudness.isPaused) safeTruePeak else max(safeTruePeak, max(busLeftDb, busRightDb))
                    Text(
                        text = "TP %.1f dBTP".format(Locale.US, tpVal),
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (tpVal > -1.0f) ResolveColors.MeterClipRed else ResolveColors.MeterWarnYellow
                    )
                }

                // Interactive Speaker Volume Bar (-40 .. +12 dB)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    controller.updateUi { it.copy(fairlightControlRoomVolumeDb = 0f) }
                                }
                            )
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val next = (curCrVol + (dragAmount.x / w) * 52f).coerceIn(-40f, 12f)
                                controller.updateUi { it.copy(fairlightControlRoomVolumeDb = next) }
                            }
                        }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    val volNorm = ((crVolDb + 40f) / 52f).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(volNorm)
                            .height(10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(ResolveColors.AudioTrackBar.copy(alpha = 0.4f))
                    )
                    Text(
                        text = "Spkr %+.1f dB".format(Locale.US, crVolDb),
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextPrimary
                    )
                }

                VerticalDbMeterBar(
                    levelDb = ctrlLeftDb,
                    secondChannelDb = ctrlRightDb,
                    modifier = Modifier
                        .width(30.dp)
                        .weight(1f)
                        .padding(vertical = 2.dp)
                )

                // DIM (-20 dB) | MUTE | MONO Folddown Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    SmallTrackStateButton(
                        text = "DIM",
                        active = state.editDimAudio,
                        activeBg = ResolveColors.FairlightFxAmber,
                        activeTextColor = Color.Black,
                        onClick = {
                            controller.updateUi { it.copy(editDimAudio = !it.editDimAudio) }
                        }
                    )
                    SmallTrackStateButton(
                        text = "MUTE",
                        active = state.fairlightControlRoomMuted,
                        activeBg = ResolveColors.FairlightMuteRed,
                        onClick = {
                            controller.updateUi { it.copy(fairlightControlRoomMuted = !it.fairlightControlRoomMuted) }
                        }
                    )
                    SmallTrackStateButton(
                        text = "MONO",
                        active = state.fairlightMonoFolddown,
                        activeBg = ResolveColors.FairlightEqCyan,
                        activeTextColor = Color.Black,
                        onClick = {
                            controller.updateUi { it.copy(fairlightMonoFolddown = !it.fairlightMonoFolddown) }
                        }
                    )
                }
            }
        }

        // 3. ITU-R BS.1770-4 Loudness + 9 Standards + LU/LUFS (+9/+18) + Recorded History Graph
        Column(
            modifier = Modifier
                .width(342.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(4.dp))
                .background(ResolveColors.GlobalBarBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                var stdMenuOpen by remember { mutableStateOf(false) }
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.SubToolbarBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                            .clickable { stdMenuOpen = true }
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(activeStdSpec.displayLabel, fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.FairlightEqCyan, maxLines = 1)
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = ResolveColors.TextSecondary, modifier = Modifier.size(12.dp))
                    }
                    DropdownMenu(
                        expanded = stdMenuOpen,
                        onDismissRequest = { stdMenuOpen = false },
                        containerColor = ResolveColors.PanelHeaderBg
                    ) {
                        FAIRLIGHT_LOUDNESS_STANDARDS.forEach { spec ->
                            DropdownMenuItem(
                                text = { Text(spec.displayLabel, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                onClick = {
                                    controller.mutateProject(
                                        domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                        bannerMessage = "Loudness Standard: ${spec.displayLabel}"
                                    ) { proj ->
                                        proj.copy(
                                            settings = proj.settings.copy(
                                                targetLoudnessLufs = spec.targetLufs,
                                                loudnessScaleName = spec.id
                                            )
                                        )
                                    }
                                    controller.updateUi {
                                        it.copy(loudnessReading = it.loudnessReading.copy(standard = spec.id))
                                    }
                                    stdMenuOpen = false
                                }
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallTrackStateButton(
                        text = if (useRelativeLuUnits) "LU" else "LUFS",
                        active = useRelativeLuUnits,
                        activeBg = ResolveColors.FairlightEqCyan,
                        activeTextColor = Color.Black,
                        onClick = onToggleLuUnits
                    )
                    SmallTrackStateButton(
                        text = if (isPlus18Scale) "+18" else "+9",
                        active = isPlus18Scale,
                        activeBg = ResolveColors.AudioTrackBar,
                        activeTextColor = Color.Black,
                        onClick = {
                            val nextScale = if (isPlus18Scale) "EBU +9" else "EBU +18"
                            controller.updateUi {
                                it.copy(loudnessReading = it.loudnessReading.copy(scaleMode = nextScale))
                            }
                        }
                    )
                }
            }

            val unitSuffix = if (useRelativeLuUnits) "LU" else "LUFS"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Momentary [M] Bar scaled to +9 (`target-18..target+9`) or +18 (`target-36..target+18`)
                val spanLu = if (isPlus18Scale) 54f else 27f
                val floorLufs = targetLufs - (if (isPlus18Scale) 36f else 18f)
                val fillFrac = (((safeMomentary - floorLufs) / spanLu).takeIf { it.isFinite() } ?: 0.04f).coerceIn(0.04f, 1f)
                Column(
                    modifier = Modifier
                        .width(20.dp)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .weight(1f)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFF0E1014))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp)),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(fillFrac)
                                .background(
                                    if (safeMomentary > targetLufs + 1f) ResolveColors.FairlightFxAmber else ResolveColors.FairlightEqCyan
                                )
                        )
                    }
                    Text("M", fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.FairlightEqCyan)
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        LoudnessReadoutCell(
                            label = "Momentary ($unitSuffix)",
                            value = formatLoudnessValue(safeMomentary),
                            accent = ResolveColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        LoudnessReadoutCell(
                            label = "Short ($unitSuffix)",
                            value = formatLoudnessValue(safeShort),
                            accent = ResolveColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        LoudnessReadoutCell(
                            label = "LRA (LU)",
                            value = "%.1f".format(Locale.US, safeRange),
                            accent = ResolveColors.TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        LoudnessReadoutCell(
                            label = "Integrated ($unitSuffix)",
                            value = formatLoudnessValue(safeIntegrated),
                            accent = ResolveColors.FairlightEqCyan,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Live Recorded `timeline.loudnessHistoryLufs` Time-Series Sparkline Graph!
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFF0D0F14))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    ) {
                        val historyEntries = remember(timeline.loudnessHistoryLufs) {
                            timeline.loudnessHistoryLufs.entries.sortedBy { it.key }
                        }
                        val durFrames = timeline.durationFrames.coerceAtLeast(1L).toFloat()
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (size.width <= 4f || size.height <= 4f) return@Canvas
                            val targetY = (1f - ((targetLufs + 60f) / 60f).coerceIn(0.08f, 0.92f)) * size.height
                            drawLine(
                                color = ResolveColors.CoralRed.copy(alpha = 0.55f),
                                start = Offset(0f, targetY),
                                end = Offset(size.width, targetY),
                                strokeWidth = 1f
                            )
                            if (historyEntries.isNotEmpty()) {
                                val path = Path()
                                val fill = Path()
                                historyEntries.forEachIndexed { i, (frameKey, lufsVal) ->
                                    val x = ((frameKey.toFloat() / durFrames)).coerceIn(0f, 1f) * size.width
                                    val y = (1f - ((lufsVal.coerceIn(-60f, 0f) + 60f) / 60f)) * size.height
                                    if (i == 0) {
                                        path.moveTo(x, y)
                                        fill.moveTo(x, size.height)
                                        fill.lineTo(x, y)
                                    } else {
                                        path.lineTo(x, y)
                                        fill.lineTo(x, y)
                                    }
                                    if (i == historyEntries.lastIndex) {
                                        fill.lineTo(x, size.height)
                                        fill.close()
                                    }
                                }
                                drawPath(fill, ResolveColors.FairlightEqCyan.copy(alpha = 0.20f))
                                drawPath(path, ResolveColors.FairlightEqCyan, style = Stroke(width = 1.6f))
                            }
                            val phX = (timeline.playheadFrame.toFloat() / durFrames).coerceIn(0f, 1f) * size.width
                            drawLine(ResolveColors.CoralRed, Offset(phX, 0f), Offset(phX, size.height), strokeWidth = 1.2f)
                        }
                    }
                }
            }

            // [Pause] / [Reset] Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(19.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (loudness.isPaused) ResolveColors.CoralRedDim else ResolveColors.SubToolbarBg)
                        .border(0.5.dp, if (loudness.isPaused) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            controller.updateUi {
                                val nextPaused = !it.loudnessReading.isPaused
                                it.copy(
                                    loudnessReading = it.loudnessReading.copy(isPaused = nextPaused),
                                    adrSessionUi = it.adrSessionUi.copy(userPausedLoudness = nextPaused)
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (loudness.isPaused) "Resume" else "Pause",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = ResolveColors.TextPrimary
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(19.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            FairlightDspEngine.resetRealtimeLoudness()
                            mutateTimeline(controller) { tl ->
                                tl.copy(loudnessHistoryLufs = emptyMap())
                            }
                            controller.updateUi {
                                it.copy(
                                    loudnessReading = LoudnessMeterReading(
                                        momentaryLufs = -70.0f,
                                        shortTermLufs = -70.0f,
                                        shortTermMaxLufs = -70.0f,
                                        loudnessRangeLu = 0.0f,
                                        integratedLufs = -70.0f,
                                        truePeakDbtp = -70.0f,
                                        standard = activeStdSpec.id,
                                        scaleMode = it.loudnessReading.scaleMode,
                                        isPaused = false
                                    ),
                                    statusBannerMessage = "Reset BS.1770-4 Loudness History & True Peak Meters"
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("Reset", fontSize = 9.sp, fontWeight = FontWeight.Medium, color = ResolveColors.TextPrimary)
                }
            }
        }

        // 4. Docked Video Viewer (when not popped out into Floating Video Viewer)
        if (!state.fairlightFloatingVideoViewer) {
            FairlightBridgeVideoViewer(
                state = state,
                project = project,
                timeline = timeline,
                fps = fps,
                isFloating = false,
                showVideoScroller = showVideoScroller,
                onToggleVideoScroller = onToggleVideoScroller,
                controller = controller,
                modifier = Modifier
                    .width(242.dp)
                    .fillMaxHeight()
            )
        }
    }
}

/**
 * Compact numeric readout cell used inside the Loudness Monitoring Bridge.
 * 日本語: ラウドネス監視ブリッジ内の数値メトリクス表示セル。
 */
@Composable
internal fun LoudnessReadoutCell(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(ResolveColors.InputFieldBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(label, fontSize = 7.sp, color = ResolveColors.TextMuted, maxLines = 1)
        Text(
            text = value,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1
        )
    }
}

/**
 * Calibrated vertical dBFS bar meter with green/yellow/red zones and peak-hold indicator.
 * 日本語: 緑・黄・赤のレベル帯域とピークホールド表示を備えた垂直 dBFS メーターバー。
 */
@Composable
internal fun VerticalDbMeterBar(
    levelDb: Float,
    secondChannelDb: Float? = null,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (size.width <= 2f || size.height <= 2f) return@Canvas
        val chCount = if (secondChannelDb != null) 2 else 1
        val gap = if (chCount == 2) 2.dp.toPx() else 0f
        val barW = ((size.width - gap) / chCount).coerceAtLeast(1f)

        val levels = if (secondChannelDb != null) listOf(levelDb, secondChannelDb) else listOf(levelDb)
        levels.forEachIndexed { idx, rawDb ->
            val db = (rawDb.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
            val x0 = idx * (barW + gap)
            drawRect(color = Color(0xFF0D0E12), topLeft = Offset(x0, 0f), size = Size(barW, size.height))

            val norm = (((db + 54f) / 57f).takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 1f)
            if (norm > 0.01f) {
                val greenTopNorm = min(norm, 0.72f)
                val yellowTopNorm = min(norm, 0.90f)
                val greenH = greenTopNorm * size.height
                drawRect(
                    color = ResolveColors.MeterSafeGreen,
                    topLeft = Offset(x0, size.height - greenH),
                    size = Size(barW, greenH)
                )
                if (norm > 0.72f) {
                    val yH = (yellowTopNorm - 0.72f) * size.height
                    drawRect(
                        color = ResolveColors.MeterWarnYellow,
                        topLeft = Offset(x0, size.height - yellowTopNorm * size.height),
                        size = Size(barW, yH)
                    )
                }
                if (norm > 0.90f) {
                    val rH = (norm - 0.90f) * size.height
                    drawRect(
                        color = ResolveColors.MeterClipRed,
                        topLeft = Offset(x0, size.height - norm * size.height),
                        size = Size(barW, rH)
                    )
                }
            }
        }
    }
}

/**
 * Compact synchronized reference video viewer docked inside the Audio Monitoring Bridge.
 * 日本語: オーディオ監視ブリッジ内にドッキング表示されるタイムライン同期リファレンス映像ビューア。
 */
@Composable
internal fun FairlightBridgeVideoViewer(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    fps: Double,
    isFloating: Boolean,
    showVideoScroller: Boolean,
    onToggleVideoScroller: () -> Unit,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val playhead = timeline.playheadFrame
    val activeAdrCue = project.adrCues.firstOrNull { playhead in it.inFrame..it.outFrame }
    val tlW = (if (timeline.useCustomSettings) timeline.customWidth else project.settings.timelineResolutionWidth).coerceAtLeast(1)
    val tlH = (if (timeline.useCustomSettings) timeline.customHeight else project.settings.timelineResolutionHeight).coerceAtLeast(1)

    val frameBitmap = remember(
        project.id,
        project.mediaPool,
        timeline.id,
        timeline.clips,
        timeline.tracks,
        timeline.timelineNodeGraph,
        playhead,
        state.bypassColorAndFusion,
        controller.customLuts.size,
        tlW,
        tlH
    ) {
        val w = 224
        val ratio = (tlH.toFloat() / tlW.toFloat()).takeIf { it.isFinite() }?.coerceIn(0.05f, 20f) ?: (9f / 16f)
        val h = (w.toFloat() * ratio).let { if (it.isFinite()) it.roundToInt() else 126 }.coerceIn(64, 240)
        val pixels = TimelineFrameCompositor.renderTimelinePixels(
            context = context,
            project = project,
            timeline = timeline,
            frameIndex = playhead,
            width = w,
            height = h,
            bypassColorAndFusion = state.bypassColorAndFusion,
            customLuts = controller.customLuts,
            precision = DecodePrecision.FAST_SCRUB
        )
        Bitmap.createBitmap(pixels, w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(ResolveColors.ViewerSurround)
            .border(if (isFloating) 1.5.dp else 0.5.dp, if (isFloating) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(5.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (isFloating) "Floating Viewer — ${timeline.name}" else timeline.name,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = TimecodeUtils.framesToTimecode(playhead, fps, timeline.startTimecode),
                    fontSize = 8.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.CoralRed
                )
                SmallTrackStateButton(
                    text = "V1",
                    active = showVideoScroller,
                    activeBg = ResolveColors.FairlightEqCyan,
                    activeTextColor = Color.Black,
                    onClick = onToggleVideoScroller
                )
                SmallTrackStateButton(
                    text = if (isFloating) "Dock" else "Float",
                    active = isFloating,
                    activeBg = ResolveColors.CoralRed,
                    onClick = {
                        controller.updateUi { it.copy(fairlightFloatingVideoViewer = !it.fairlightFloatingVideoViewer) }
                    }
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = frameBitmap,
                contentDescription = "Audio Video Monitor",
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.Medium,
                modifier = Modifier.fillMaxSize()
            )

            // ADR Cue Streamer Wipe Bar & 3-2-1 Countdown Overlay (`adrStreamerProgress` & `adrCountdownStep`)
            val streamerProg = state.adrStreamerProgress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
            val countdown = state.adrCountdownStep
            if (streamerProg > 0.005f || countdown > 0) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val wipeX = streamerProg * size.width
                    drawLine(
                        color = if (streamerProg >= 0.92f) Color(0xFF66BB6A) else Color.White,
                        start = Offset(wipeX, 0f),
                        end = Offset(wipeX, size.height),
                        strokeWidth = 5f
                    )
                    drawRect(
                        color = Color(0x28FFFFFF),
                        topLeft = Offset(0f, 0f),
                        size = Size(wipeX, size.height)
                    )
                }
            }
            if (countdown > 0) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC111216))
                        .border(2.dp, ResolveColors.CoralRed, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$countdown",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White
                    )
                }
            }

            if (activeAdrCue != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(5.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(3.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${activeAdrCue.characterName}: ${activeAdrCue.dialogueText}",
                        fontSize = 9.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Optional Compact Video Track Scroller Strip beneath viewer
        if (showVideoScroller) {
            val videoClips = remember(timeline.clips) {
                timeline.clips.filter { it.trackType == TrackType.VIDEO }.sortedBy { it.recordStartFrame }
            }
            val totalF = timeline.durationFrames.coerceAtLeast(1L)
            val curTotalF by rememberUpdatedState(totalF)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .background(Color(0xFF171A22))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val f = ((offset.x / size.width.coerceAtLeast(1).toFloat()) * curTotalF.toFloat())
                                .roundToLong()
                                .coerceIn(0L, curTotalF)
                            controller.seekTimelineFrame(f)
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    videoClips.forEach { vc ->
                        val x0 = (vc.recordStartFrame.toFloat() / totalF.toFloat()).coerceIn(0f, 1f) * size.width
                        val w = ((vc.durationFrames.toFloat() / totalF.toFloat()) * size.width).coerceAtLeast(4f)
                        drawRect(
                            color = Color(0xFF355C8C),
                            topLeft = Offset(x0, 3f),
                            size = Size(w.coerceAtMost(size.width - x0), size.height - 6f)
                        )
                    }
                    val phX = (playhead.toFloat() / totalF.toFloat()).coerceIn(0f, 1f) * size.width
                    drawLine(ResolveColors.CoralRed, Offset(phX, 0f), Offset(phX, size.height), strokeWidth = 2f)
                }
            }
        }
    }
}
