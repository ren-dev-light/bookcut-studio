/**
 * Precision NLE clip operation modals: Paste Attributes (`Alt+V`), Change Clip Speed (`R`),
 * and Change Clip Duration (`Ctrl+D`).
 *
 * Enables selective copying of video transform/crop/composites, color grades, retime curves, and audio
 * volume/EQ across clips, plus ripple/freeze-frame speed retiming with pitch correction and exact
 * timecode/frame duration entry.
 *
 * 【日本語】
 * NLEクリップ編集アクション用モーダル群：属性ペースト（`Alt+V`）、クリップ速度変更（`R`）、クリップデュレーション変更（`Ctrl+D`）。
 * ビデオ変形・クロップ・合成、カラーグレード、リタイム、オーディオ音量・EQの選択的な属性ペーストに加え、
 * リップル伸縮・フリーズフレーム・ピッチ補正対応の速度変更、およびタイムコード／フレーム指定での長さ変更を提供します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ============================================================================
// 15. PASTE ATTRIBUTES MODAL / 属性ペーストモーダル (`Alt+V`)
// ============================================================================

/**
 * Selective Paste Attributes modal (`Alt+V`) transferring checked Video (zoom, position, rotation, crop, opacity),
 * Color grade, Retime, and Audio attributes from the copied donor clip onto selected target clips.
 *
 * 【日本語】
 * コピー元クリップから変形・クロップ・不透明度・カラーグレード・リタイム・オーディオ設定を選択的に転写する
 * 「属性をペースト」モーダル（`Alt+V`）。
 */
@Composable
fun PasteAttributesModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val videoDonor = state.clipboardTimelineClips.firstOrNull { it.trackType == TrackType.VIDEO }
        ?: state.clipboardTimelineClips.firstOrNull()
    val audioDonor = state.clipboardTimelineClips.firstOrNull { it.trackType == TrackType.AUDIO }
        ?: videoDonor
    val donorClip = videoDonor ?: audioDonor
    val activeTimeline = state.activeProject.activeTimeline
    val targetClipIds = remember(state.selectedTimelineClipIds, activeTimeline, state.editLinkedSelection) {
        val baseIds = state.selectedTimelineClipIds.ifEmpty {
            activeTimeline?.let { tl ->
                tl.clips
                    .filter { it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                    .map { it.id }
                    .toSet()
            } ?: emptySet()
        }
        if (state.editLinkedSelection && activeTimeline != null) {
            buildSet {
                addAll(baseIds)
                activeTimeline.clips.forEach { c ->
                    if (c.id in baseIds) c.linkedClipId?.let { add(it) }
                }
            }
        } else {
            baseIds
        }
    }

    var selection by remember { mutableStateOf(PasteAttributesSelection()) }

    fun setAllVideo(checked: Boolean) {
        selection = selection.copy(
            zoom = checked,
            position = checked,
            rotationAngle = checked,
            pitchYaw = checked,
            flip = checked,
            crop = checked,
            dynamicZoom = checked,
            composite = checked,
            retimeEffects = checked,
            stabilization = checked,
            colorCorrection = checked,
            fusionEffects = checked,
            plugins = checked
        )
    }

    fun setAllAudio(checked: Boolean) {
        selection = selection.copy(
            audioVolume = checked,
            audioPan = checked,
            voiceIsolationAndLeveler = checked,
            audioPlugins = checked
        )
    }

    val allVideoChecked = selection.zoom && selection.position && selection.rotationAngle &&
        selection.pitchYaw && selection.flip && selection.crop && selection.dynamicZoom &&
        selection.composite && selection.retimeEffects && selection.stabilization &&
        selection.colorCorrection && selection.fusionEffects && selection.plugins
    val allAudioChecked = selection.audioVolume && selection.audioPan &&
        selection.voiceIsolationAndLeveler && selection.audioPlugins

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showPasteAttributesDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(640.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF212228))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.ContentPaste,
                    contentDescription = null,
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Paste Attributes",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (donorClip != null) {
                        "Source: ${donorClip.name} → ${targetClipIds.size} target clip(s)"
                    } else {
                        "Clipboard Empty (Copy a clip with Ctrl+C first)"
                    },
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (donorClip != null) ResolveColors.TextSecondary else ResolveColors.CoralRed,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Left Column: Video Attributes
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SettingsGroupCard(title = "Video Attributes") {
                        PrefsCheckboxRow(
                            label = "Video Attributes (All)",
                            checked = allVideoChecked,
                            onCheckedChange = { setAllVideo(it) }
                        )
                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                        PrefsCheckboxRow(
                            label = "Zoom",
                            checked = selection.zoom,
                            onCheckedChange = { selection = selection.copy(zoom = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Position",
                            checked = selection.position,
                            onCheckedChange = { selection = selection.copy(position = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Rotation Angle",
                            checked = selection.rotationAngle,
                            onCheckedChange = { selection = selection.copy(rotationAngle = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Pitch & Yaw",
                            checked = selection.pitchYaw,
                            onCheckedChange = { selection = selection.copy(pitchYaw = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Flip",
                            checked = selection.flip,
                            onCheckedChange = { selection = selection.copy(flip = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Crop",
                            checked = selection.crop,
                            onCheckedChange = { selection = selection.copy(crop = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Dynamic Zoom",
                            checked = selection.dynamicZoom,
                            onCheckedChange = { selection = selection.copy(dynamicZoom = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Composite",
                            checked = selection.composite,
                            onCheckedChange = { selection = selection.copy(composite = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Retime Effects",
                            checked = selection.retimeEffects,
                            onCheckedChange = { selection = selection.copy(retimeEffects = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Stabilization",
                            checked = selection.stabilization,
                            onCheckedChange = { selection = selection.copy(stabilization = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Color Correction",
                            checked = selection.colorCorrection,
                            onCheckedChange = { selection = selection.copy(colorCorrection = it) }
                        )
                        PrefsCheckboxRow(
                            label = "VFX Effects",
                            checked = selection.fusionEffects,
                            onCheckedChange = { selection = selection.copy(fusionEffects = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Plugins",
                            checked = selection.plugins,
                            onCheckedChange = { selection = selection.copy(plugins = it) }
                        )
                    }
                }

                // Right Column: Audio Attributes + Keyframes
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingsGroupCard(title = "Audio Attributes") {
                        PrefsCheckboxRow(
                            label = "Audio Attributes (All)",
                            checked = allAudioChecked,
                            onCheckedChange = { setAllAudio(it) }
                        )
                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                        PrefsCheckboxRow(
                            label = "Volume",
                            checked = selection.audioVolume,
                            onCheckedChange = { selection = selection.copy(audioVolume = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Pan",
                            checked = selection.audioPan,
                            onCheckedChange = { selection = selection.copy(audioPan = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Voice Isolation & Dialogue Leveler",
                            checked = selection.voiceIsolationAndLeveler,
                            onCheckedChange = { selection = selection.copy(voiceIsolationAndLeveler = it) }
                        )
                        PrefsCheckboxRow(
                            label = "Plugins",
                            checked = selection.audioPlugins,
                            onCheckedChange = { selection = selection.copy(audioPlugins = it) }
                        )
                    }

                    SettingsGroupCard(title = "Keyframes") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selection = selection.copy(maintainTiming = false) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = !selection.maintainTiming,
                                onClick = { selection = selection.copy(maintainTiming = false) },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = ResolveColors.CoralRed,
                                    unselectedColor = ResolveColors.TextMuted
                                ),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Stretch to Fit",
                                fontSize = 11.sp,
                                color = ResolveColors.TextPrimary
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selection = selection.copy(maintainTiming = true) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selection.maintainTiming,
                                onClick = { selection = selection.copy(maintainTiming = true) },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = ResolveColors.CoralRed,
                                    unselectedColor = ResolveColors.TextMuted
                                ),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Maintain Timing",
                                fontSize = 11.sp,
                                color = ResolveColors.TextPrimary
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Footer: Select All | Deselect All | Cancel | Apply
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ResolvePillButton(
                    text = "Select All",
                    onClick = {
                        setAllVideo(true)
                        setAllAudio(true)
                    }
                )
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = "Deselect All",
                    onClick = {
                        setAllVideo(false)
                        setAllAudio(false)
                    }
                )
                Spacer(Modifier.weight(1f))
                ResolvePillButton(
                    text = "Cancel",
                    onClick = { controller.updateUi { it.copy(showPasteAttributesDialog = false) } },
                    modifier = Modifier.width(88.dp)
                )
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = "Apply",
                    isPrimaryAccent = true,
                    enabled = donorClip != null && targetClipIds.isNotEmpty(),
                    onClick = {
                        val donor = donorClip
                        if (donor != null && targetClipIds.isNotEmpty()) {
                            val vDonor = videoDonor
                            val aDonor = audioDonor
                            val effectiveSelection = selection.copy(
                                zoom = vDonor != null && selection.zoom,
                                position = vDonor != null && selection.position,
                                rotationAngle = vDonor != null && selection.rotationAngle,
                                pitchYaw = vDonor != null && selection.pitchYaw,
                                flip = vDonor != null && selection.flip,
                                crop = vDonor != null && selection.crop,
                                dynamicZoom = vDonor != null && selection.dynamicZoom,
                                composite = vDonor != null && selection.composite,
                                retimeEffects = vDonor != null && selection.retimeEffects,
                                stabilization = vDonor != null && selection.stabilization,
                                colorCorrection = vDonor != null && selection.colorCorrection,
                                fusionEffects = vDonor != null && selection.fusionEffects,
                                plugins = vDonor != null && selection.plugins,
                                audioVolume = aDonor != null && selection.audioVolume,
                                audioPan = aDonor != null && selection.audioPan,
                                voiceIsolationAndLeveler = aDonor != null && selection.voiceIsolationAndLeveler,
                                audioPlugins = aDonor != null && selection.audioPlugins
                            )
                            val hasAnyFlags = effectiveSelection.zoom || effectiveSelection.position ||
                                effectiveSelection.rotationAngle || effectiveSelection.pitchYaw ||
                                effectiveSelection.flip || effectiveSelection.crop ||
                                effectiveSelection.dynamicZoom || effectiveSelection.composite ||
                                effectiveSelection.retimeEffects || effectiveSelection.stabilization ||
                                effectiveSelection.colorCorrection || effectiveSelection.fusionEffects ||
                                effectiveSelection.plugins || effectiveSelection.audioVolume ||
                                effectiveSelection.audioPan || effectiveSelection.voiceIsolationAndLeveler ||
                                effectiveSelection.audioPlugins
                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Pasted attributes from '${donor.name}' to ${targetClipIds.size} clip(s)"
                            ) { proj ->
                                val curTl = proj.activeTimeline ?: return@mutateProject proj
                                val primaryDonor = vDonor ?: aDonor ?: donor
                                val updatedTl = if (hasAnyFlags) {
                                    TimelineEditEngine.applyPasteAttributes(
                                        timeline = curTl,
                                        donorClip = primaryDonor,
                                        targetClipIds = targetClipIds,
                                        selection = effectiveSelection,
                                        audioDonorClip = aDonor
                                    )
                                } else curTl
                                proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
                            }
                        }
                        controller.updateUi { it.copy(showPasteAttributesDialog = false) }
                    },
                    modifier = Modifier.width(88.dp)
                )
            }
        }
    }
}

// ============================================================================
// 16. CHANGE CLIP SPEED MODAL / クリップ速度変更モーダル (`R`)
// ============================================================================

/**
 * Change Clip Speed modal (`R`) with linked speed percentage, FPS, and duration fields, reverse playback,
 * freeze-frame hold creation, pitch correction, ripple sequence shifting, and optical-flow/frame-blend motion estimation.
 *
 * 【日本語】
 * 速度（%）・FPS・デュレーション連動入力、逆再生、フリーズフレーム生成、ピッチ補正、タイムラインのリップル伸縮、
 * オプティカルフロー等のフレーム補間方式を設定するクリップ速度変更モーダル（`R`）。
 */
@Composable
fun ChangeClipSpeedModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val fps = timeline?.let { if (it.useCustomSettings) it.customFps else project.settings.timelineFrameRate }
        ?.takeIf { it.isFinite() && it > 0.0 } ?: 24.0

    val targetClip = remember(timeline, state.selectedTimelineClipIds) {
        timeline?.let { tl ->
            tl.clips
                .filter { it.id in state.selectedTimelineClipIds }
                .sortedWith(
                    compareBy<TimelineClip> { if (it.trackType == TrackType.VIDEO) 0 else 1 }
                        .thenByDescending { it.trackIndex }
                )
                .firstOrNull()
                ?: tl.clips
                    .filter { it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                    .sortedWith(
                        compareBy<TimelineClip> { if (it.trackType == TrackType.VIDEO) 0 else 1 }
                            .thenByDescending { it.trackIndex }
                    )
                    .firstOrNull()
                ?: tl.clips.firstOrNull()
        }
    }

    val initialSpeed = targetClip?.properties?.speedPercent ?: 100f
    val initialDurFrames = (targetClip?.durationFrames ?: (5.0 * fps).roundToLong()).coerceAtLeast(1L)
    val baseUnscaledFrames = remember(targetClip?.id, targetClip?.durationFrames, targetClip?.speedPoints, targetClip?.properties?.speedPercent) {
        val activeClip = targetClip
        if (activeClip != null && (activeClip.properties.speedPercent > 0.01f || activeClip.speedPoints.isNotEmpty())) {
            activeClip.integrateSpeedOffsetFrames(activeClip.durationFrames.toDouble())
                .roundToLong()
                .coerceAtLeast(1L)
        } else {
            initialDurFrames
        }
    }

    var speedText by remember(targetClip?.id) {
        val formatted = if (initialSpeed % 1f == 0f) {
            initialSpeed.roundToInt().toString()
        } else {
            "%.2f".format(Locale.US, initialSpeed)
        }
        mutableStateOf(formatted)
    }
    var durationTcText by remember(targetClip?.id) {
        mutableStateOf(TimecodeUtils.framesToTimecode(initialDurFrames, fps, "00:00:00:00"))
    }
    var reverseSpeed by remember(targetClip?.id) {
        mutableStateOf(targetClip?.properties?.reverseSpeed ?: false)
    }
    var freezeFrame by remember(targetClip?.id) {
        mutableStateOf(false)
    }
    var pitchCorrection by remember(targetClip?.id) {
        mutableStateOf(targetClip?.properties?.pitchCorrection ?: true)
    }
    var retimeProcess by remember(targetClip?.id) {
        mutableStateOf(targetClip?.properties?.retimeProcess?.ifBlank { "Project Settings" } ?: "Project Settings")
    }
    var rippleTimeline by remember(targetClip?.id) {
        mutableStateOf(state.currentPage == ResolvePage.CUT)
    }
    var retimeMenuOpen by remember { mutableStateOf(false) }

    fun syncDurationFromSpeed(rawSpeed: String) {
        val pct = rawSpeed.toFloatOrNull() ?: return
        if (pct > 0.01f) {
            val clamped = pct.coerceIn(0.01f, 10000f)
            val estFrames = (baseUnscaledFrames.toDouble() * 100.0 / clamped.toDouble())
                .roundToLong()
                .coerceAtLeast(1L)
            durationTcText = TimecodeUtils.framesToTimecode(estFrames, fps, "00:00:00:00")
        }
    }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showChangeClipSpeedModal = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF212228))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = null,
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Change Clip Speed",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = targetClip?.name ?: "No Clip Selected",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsLabeledRow("Speed (%)") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ResolveTextField(
                                value = speedText,
                                onValueChange = { next ->
                                    val cleaned = next.filter { ch -> ch.isDigit() || ch == '.' }
                                    speedText = cleaned
                                    if (!freezeFrame) {
                                        syncDurationFromSpeed(cleaned)
                                    }
                                },
                                monospace = true,
                                modifier = Modifier.width(105.dp)
                            )
                            Text(
                                text = "0.0 – 10000.0 %",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextMuted
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(25, 50, 100, 200, 400).forEach { preset ->
                                ResolvePillButton(
                                    text = "$preset%",
                                    isPrimaryAccent = !freezeFrame && (speedText.toFloatOrNull()?.roundToInt() == preset),
                                    onClick = {
                                        freezeFrame = false
                                        speedText = preset.toString()
                                        syncDurationFromSpeed(speedText)
                                    },
                                    height = 20.dp
                                )
                            }
                        }
                    }
                }

                SettingsLabeledRow("Duration") {
                    ResolveTextField(
                        value = durationTcText,
                        onValueChange = { tcInput ->
                            durationTcText = tcInput
                            val parsedFrames = TimecodeUtils.resolveTimecodeEntry(
                                rawEntry = tcInput,
                                currentPlayheadFrame = 0L,
                                fps = fps,
                                startTc = "00:00:00:00"
                            )
                            if (parsedFrames > 0L && !freezeFrame) {
                                val computedSpeed = (baseUnscaledFrames.toDouble() / parsedFrames.toDouble() * 100.0)
                                    .coerceIn(0.0, 10000.0)
                                speedText = if (computedSpeed % 1.0 == 0.0) {
                                    computedSpeed.roundToInt().toString()
                                } else {
                                    "%.2f".format(Locale.US, computedSpeed)
                                }
                            }
                        },
                        monospace = true,
                        modifier = Modifier.width(135.dp)
                    )
                }

                SettingsGroupCard(title = "Retime Options") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            PrefsCheckboxRow(
                                label = "Reverse Speed",
                                checked = reverseSpeed,
                                onCheckedChange = { reverseSpeed = it }
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            PrefsCheckboxRow(
                                label = "Freeze Frame",
                                checked = freezeFrame,
                                onCheckedChange = { checked ->
                                    freezeFrame = checked
                                    if (checked) {
                                        speedText = "0.00"
                                        val freezeFrames = (2.0 * fps).roundToLong().coerceAtLeast(1L)
                                        durationTcText = TimecodeUtils.framesToTimecode(freezeFrames, fps, "00:00:00:00")
                                    } else {
                                        speedText = if (initialSpeed <= 0.01f) "100" else initialSpeed.roundToInt().toString()
                                        syncDurationFromSpeed(speedText)
                                    }
                                }
                            )
                        }
                    }

                    PrefsCheckboxRow(
                        label = "Pitch Correction",
                        checked = pitchCorrection,
                        onCheckedChange = { pitchCorrection = it }
                    )

                    SettingsLabeledRow("Retime Scaling / Process") {
                        Box {
                            SettingsDropdownTrigger(
                                text = retimeProcess,
                                enabled = true,
                                onClick = { retimeMenuOpen = true },
                                modifier = Modifier.fillMaxWidth()
                            )
                            DropdownMenu(
                                expanded = retimeMenuOpen,
                                onDismissRequest = { retimeMenuOpen = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                listOf("Project Settings", "Nearest", "Frame Blend", "Optical Flow").forEach { mode ->
                                    DropdownMenuItem(
                                        text = { Text(mode, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                        onClick = {
                                            retimeMenuOpen = false
                                            retimeProcess = mode
                                        }
                                    )
                                }
                            }
                        }
                    }

                    PrefsCheckboxRow(
                        label = "Ripple Timeline",
                        checked = rippleTimeline,
                        onCheckedChange = { rippleTimeline = it }
                    )
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Footer: Cancel | Change
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                ResolvePillButton(
                    text = "Cancel",
                    onClick = { controller.updateUi { it.copy(showChangeClipSpeedModal = false) } },
                    modifier = Modifier.width(88.dp)
                )
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = "Change",
                    isPrimaryAccent = true,
                    enabled = targetClip != null,
                    onClick = {
                        val clip = targetClip
                        if (clip != null) {
                            if (freezeFrame) {
                                val parsedFreezeFrames = TimecodeUtils.resolveTimecodeEntry(
                                    rawEntry = durationTcText,
                                    currentPlayheadFrame = 0L,
                                    fps = fps,
                                    startTc = "00:00:00:00"
                                )
                                val freezeFrames = if (parsedFreezeFrames > 0L) {
                                    parsedFreezeFrames
                                } else {
                                    (2.0 * fps).roundToLong().coerceAtLeast(1L)
                                }
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Inserted Freeze Frame on '${clip.name}'"
                                ) { proj ->
                                    val curTl = proj.activeTimeline ?: return@mutateProject proj
                                    val updatedTl = TimelineEditEngine.insertFreezeFrameSegment(
                                        timeline = curTl,
                                        clipId = clip.id,
                                        timelineFrame = curTl.playheadFrame,
                                        freezeDurationFrames = freezeFrames
                                    )
                                    proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
                                }
                            } else {
                                val parsedSpeed = (speedText.toFloatOrNull() ?: 100f).coerceIn(0f, 10000f)
                                val speedLabel = if (parsedSpeed % 1f == 0f) {
                                    "${parsedSpeed.roundToInt()}%"
                                } else {
                                    "%.2f%%".format(Locale.US, parsedSpeed)
                                }
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Changed speed of '${clip.name}' to $speedLabel"
                                ) { proj ->
                                    val curTl = proj.activeTimeline ?: return@mutateProject proj
                                    val shouldRetimeLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
                                    val retimedTl = TimelineEditEngine.retimeClip(
                                        timeline = curTl,
                                        clipId = clip.id,
                                        newSpeedPercent = parsedSpeed,
                                        rippleTimeline = rippleTimeline,
                                        retimeLinked = shouldRetimeLinked,
                                        reverseSpeed = reverseSpeed
                                    )
                                    val linkedIds = if (shouldRetimeLinked) {
                                        setOfNotNull(clip.id, clip.linkedClipId)
                                    } else {
                                        setOf(clip.id)
                                    }
                                    val finalTl = retimedTl.copy(
                                        clips = retimedTl.clips.map { c ->
                                            if (c.id in linkedIds) {
                                                c.copy(
                                                    properties = c.properties.copy(
                                                        pitchCorrection = pitchCorrection,
                                                        retimeProcess = retimeProcess
                                                    )
                                                )
                                            } else c
                                        }
                                    )
                                    proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) finalTl else it })
                                }
                            }
                        }
                        controller.updateUi { it.copy(showChangeClipSpeedModal = false) }
                    },
                    modifier = Modifier.width(88.dp)
                )
            }
        }
    }
}

/**
 * Exact Clip Duration modal (`Ctrl+D`) supporting timecode, frames, or seconds input with optional ripple trim.
 *
 * 【日本語】タイムコード・フレーム数・秒数指定およびリップルトリム連動で選択クリップの長さを正確に変更するモーダル（`Ctrl+D`）。
 */
@Composable
fun ChangeClipDurationModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onDismiss: () -> Unit = { controller.updateUi { it.copy(showChangeClipDurationModal = false) } }
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val fps = timeline?.let { if (it.useCustomSettings) it.customFps else project.settings.timelineFrameRate }
        ?.takeIf { it.isFinite() && it > 0.0 } ?: 24.0

    val targetClips = remember(timeline, state.selectedTimelineClipIds) {
        val tl = timeline ?: return@remember emptyList()
        val selected = tl.clips.filter { it.id in state.selectedTimelineClipIds }
        if (selected.isNotEmpty()) {
            selected
        } else {
            val atPh = tl.clips
                .filter { it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                .sortedWith(
                    compareBy<TimelineClip> { if (it.trackType == TrackType.VIDEO) 0 else 1 }
                        .thenByDescending { it.trackIndex }
                )
                .firstOrNull()
            listOfNotNull(atPh ?: tl.clips.firstOrNull())
        }
    }
    val primaryClip = targetClips.firstOrNull()
    val initialFrames = (primaryClip?.durationFrames ?: (5.0 * fps).roundToLong()).coerceAtLeast(1L)

    var entryMode by remember { mutableStateOf("Timecode") } // Timecode, Frames, Seconds
    var currentFrames by remember(primaryClip?.id) { mutableLongStateOf(initialFrames) }
    var timecodeText by remember(primaryClip?.id) {
        mutableStateOf(TimecodeUtils.framesToTimecode(initialFrames, fps, "00:00:00:00"))
    }
    var framesText by remember(primaryClip?.id) {
        mutableStateOf(initialFrames.toString())
    }
    var secondsText by remember(primaryClip?.id) {
        mutableStateOf("%.2f".format(Locale.US, initialFrames.toDouble() / fps))
    }
    var rippleTimeline by remember(primaryClip?.id) {
        mutableStateOf(state.currentPage == ResolvePage.CUT)
    }

    fun syncFromFrames(frames: Long, updateTc: Boolean = true, updateF: Boolean = true, updateSec: Boolean = true) {
        val safe = frames.coerceAtLeast(1L)
        currentFrames = safe
        if (updateTc) timecodeText = TimecodeUtils.framesToTimecode(safe, fps, "00:00:00:00")
        if (updateF) framesText = safe.toString()
        if (updateSec) secondsText = "%.2f".format(Locale.US, safe.toDouble() / fps)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF212228))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = null,
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = rStr("Change Clip Duration", "クリップの長さを変更"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (targetClips.size > 1) "${targetClips.size} clips" else (primaryClip?.name ?: "No Clip"),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Mode Selector: Timecode | Frames | Seconds
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(
                        "Timecode" to rStr("Timecode", "タイムコード"),
                        "Frames" to rStr("Frames", "フレーム"),
                        "Seconds" to rStr("Seconds", "秒")
                    ).forEach { (key, label) ->
                        ResolvePillButton(
                            text = label,
                            isPrimaryAccent = entryMode == key,
                            height = 24.dp,
                            onClick = { entryMode = key }
                        )
                    }
                }

                when (entryMode) {
                    "Timecode" -> {
                        SettingsLabeledRow(rStr("New Duration (TC)", "新しい長さ (TC)")) {
                            ResolveTextField(
                                value = timecodeText,
                                onValueChange = { raw ->
                                    timecodeText = raw
                                    val parsed = TimecodeUtils.resolveTimecodeEntry(
                                        rawEntry = raw,
                                        currentPlayheadFrame = 0L,
                                        fps = fps,
                                        startTc = "00:00:00:00"
                                    )
                                    if (parsed > 0L) {
                                        syncFromFrames(parsed, updateTc = false)
                                    }
                                },
                                monospace = true,
                                modifier = Modifier.width(150.dp)
                            )
                        }
                    }
                    "Frames" -> {
                        SettingsLabeledRow(rStr("New Duration (Frames)", "新しい長さ (フレーム)")) {
                            ResolveTextField(
                                value = framesText,
                                onValueChange = { raw ->
                                    val digits = raw.filter(Char::isDigit)
                                    framesText = digits
                                    digits.toLongOrNull()?.takeIf { it > 0L }?.let { parsed ->
                                        syncFromFrames(parsed, updateF = false)
                                    }
                                },
                                monospace = true,
                                modifier = Modifier.width(150.dp)
                            )
                        }
                    }
                    else -> {
                        SettingsLabeledRow(rStr("New Duration (Seconds)", "新しい長さ (秒)")) {
                            ResolveTextField(
                                value = secondsText,
                                onValueChange = { raw ->
                                    val cleaned = raw.filter { it.isDigit() || it == '.' }
                                    secondsText = cleaned
                                    cleaned.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { sec ->
                                        val parsed = (sec * fps).roundToLong().coerceAtLeast(1L)
                                        syncFromFrames(parsed, updateSec = false)
                                    }
                                },
                                monospace = true,
                                modifier = Modifier.width(150.dp)
                            )
                        }
                    }
                }

                // Quick duration presets (1s, 3s, 5s, 10s, 15s)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(rStr("Presets:", "プリセット:"), fontSize = 10.sp, color = ResolveColors.TextMuted)
                    listOf(1, 3, 5, 10, 15).forEach { sec ->
                        val presetFrames = (sec.toDouble() * fps).roundToLong().coerceAtLeast(1L)
                        ResolvePillButton(
                            text = "${sec}s",
                            isPrimaryAccent = currentFrames == presetFrames,
                            height = 20.dp,
                            onClick = { syncFromFrames(presetFrames) }
                        )
                    }
                }

                Text(
                    text = "${TimecodeUtils.framesToTimecode(currentFrames, fps, "00:00:00:00")}  •  ${currentFrames}f  •  ${"%.2f".format(Locale.US, currentFrames.toDouble() / fps)}s",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextSecondary
                )

                PrefsCheckboxRow(
                    label = rStr("Ripple Timeline", "リップルタイムライン"),
                    subtitle = rStr(
                        "Shifts downstream clips automatically when clip duration changes.",
                        "クリップの長さ変更に合わせて後続のクリップを自動シフトします。"
                    ),
                    checked = rippleTimeline,
                    onCheckedChange = { rippleTimeline = it }
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                ResolvePillButton(
                    text = rStr("Cancel", "キャンセル"),
                    onClick = onDismiss,
                    modifier = Modifier.width(88.dp)
                )
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = rStr("Change", "変更"),
                    isPrimaryAccent = true,
                    enabled = targetClips.isNotEmpty() && currentFrames >= 1L,
                    onClick = {
                        val ids = targetClips.map { it.id }.toSet()
                        val targetDur = currentFrames.coerceAtLeast(1L)
                        val effExpandLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
                        val tcSummary = TimecodeUtils.framesToTimecode(targetDur, fps, "00:00:00:00")
                        onDismiss()
                        controller.mutateProject(
                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                            bannerMessage = "Changed Clip Duration to $tcSummary (${targetDur}f)"
                        ) { proj ->
                            val curTl = proj.activeTimeline ?: return@mutateProject proj
                            val updatedTl = TimelineEditEngine.changeClipsDuration(
                                timeline = curTl,
                                clipIds = ids,
                                newDurationFrames = targetDur,
                                fps = fps,
                                ripple = rippleTimeline,
                                expandLinked = effExpandLinked,
                                mediaPool = proj.mediaPool
                            )
                            proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
                        }
                    },
                    modifier = Modifier.width(88.dp)
                )
            }
        }
    }
}
