/**
 * BookCut Studio — Audio Page Right Clip Inspector & Track Metadata Panel (`ui.fairlight`).
 *
 * Provides the right-hand dockable Audio Inspector & Metadata sidebar for selected audio clips and
 * tracks, exposing clip volume (dB), pan, pitch shift (semitones/cents) with formant preservation,
 * speed/duration controls, Fade-In/Out frame sliders, 4-band clip EQ, and editable BWF/scene/shot/take
 * production audio metadata.
 *
 * 日本語:
 * BookCut Studio のオーディオページ右側クリップインスペクタ＆メタデータパネル（`ui.fairlight`）。
 * 選択中のオーディオクリップおよびトラックに対し、クリップ音量（dB）、パン、フォルマント保持対応ピッチシフト、
 * 速度変更、フェードイン／アウト、クリップ EQ、およびシーン／ショット／テイク等の音声メタデータ編集を提供します。
 */
package io.github.bookcut.studio.ui.fairlight

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import kotlin.math.*

/**
 * Right-hand dockable Audio Clip Inspector (gain, pan, pitch, speed, fades, clip EQ) and BWF/Scene Metadata panel.
 * 日本語: 選択音声クリップの音量・パン・ピッチ・速度・フェード・EQ およびメタデータを編集する右側インスペクタパネル。
 */
@Composable
internal fun FairlightRightInspectorOrMetadata(
    state: ResolveWorkspaceState,
    showInspector: Boolean,
    showMetadata: Boolean,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    selectedClip: TimelineClip?,
    onOpenTrackVoiceModal: (String) -> Unit,
    controller: ResolveController
) {
    val audioTracks = remember(timeline.tracks) {
        timeline.tracks.filter { it.type == TrackType.AUDIO }
    }
    val activeTrackIndex = selectedClip?.trackIndex
        ?: state.patchedAudioTrackIndex.takeIf { idx -> audioTracks.any { it.index == idx } }
        ?: audioTracks.firstOrNull()?.index
        ?: 1
    val activeTrack = audioTracks.firstOrNull { it.index == activeTrackIndex }
    val activeTrackStrip = activeTrack?.let { tr ->
        strips.firstOrNull { !it.isBus && it.targetTrackOrBusId == tr.id }
    }

    Column(
        modifier = Modifier
            .width(262.dp)
            .fillMaxHeight()
            .background(ResolveColors.PanelBodyBg)
            .verticalScroll(rememberScrollState())
    ) {
        if (showInspector) {
            ResolvePanelHeader(
                title = "Inspector",
                subtitle = selectedClip?.name ?: activeTrack?.let { "Track A${it.index}: ${it.name}" } ?: "Audio"
            )
            if (selectedClip != null) {
                val p = selectedClip.properties
                ResolveInspectorSection(
                    title = "Clip Audio & Pitch",
                    onReset = {
                        mutateTimeline(controller) { tl ->
                            tl.copy(
                                clips = tl.clips.map {
                                    if (it.id == selectedClip.id) {
                                        it.copy(
                                            properties = it.properties.copy(
                                                audioVolumeDb = 0f,
                                                audioPan = 0f,
                                                pitchSemitones = 0f
                                            )
                                        )
                                    } else it
                                }
                            )
                        }
                    }
                ) {
                    ResolveParameterSlider(
                        label = "Volume (dB)",
                        value = p.audioVolumeDb,
                        valueRange = -60f..24f,
                        onValueChange = { v ->
                            if (v.isFinite()) {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(clips = tl.clips.map { if (it.id == selectedClip.id) it.copy(properties = it.properties.copy(audioVolumeDb = v.coerceIn(-60f, 24f))) else it })
                                }
                            }
                        },
                        defaultValue = 0f,
                        decimals = 1
                    )
                    ResolveParameterSlider(
                        label = "Pan (L/R)",
                        value = p.audioPan,
                        valueRange = -100f..100f,
                        onValueChange = { v ->
                            if (v.isFinite()) {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(clips = tl.clips.map { if (it.id == selectedClip.id) it.copy(properties = it.properties.copy(audioPan = v.coerceIn(-100f, 100f))) else it })
                                }
                            }
                        },
                        defaultValue = 0f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Pitch (Semi)",
                        value = p.pitchSemitones,
                        valueRange = -12f..12f,
                        onValueChange = { v ->
                            if (v.isFinite()) {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(clips = tl.clips.map { if (it.id == selectedClip.id) it.copy(properties = it.properties.copy(pitchSemitones = v.coerceIn(-12f, 12f))) else it })
                                }
                            }
                        },
                        defaultValue = 0f,
                        decimals = 1
                    )
                }

                // Fade Curves (`LINEAR` / `EQUAL_POWER` / `S_CURVE`) & Elastic Wave WSOLA Time-Stretching
                ResolveInspectorSection(
                    title = "Fade Curves & Elastic Wave",
                    enabled = p.elasticWaveEnabled || p.fadeInFrames > 0L || p.fadeOutFrames > 0L,
                    onToggleEnabled = { en ->
                        mutateTimeline(controller) { tl ->
                            tl.copy(clips = tl.clips.map { if (it.id == selectedClip.id) it.copy(properties = it.properties.copy(elasticWaveEnabled = en)) else it })
                        }
                    }
                ) {
                    Text("Fade In Curve:", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Linear" to 0f, "Equal Power" to 1f, "S-Curve" to -1f).forEach { (lbl, curveVal) ->
                            val active = abs(p.fadeInCurve - curveVal) < 0.25f
                            SmallTrackStateButton(lbl, active, ResolveColors.CoralRed) {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(
                                        clips = tl.clips.map {
                                            if (it.id == selectedClip.id) {
                                                it.copy(properties = it.properties.copy(fadeInCurve = curveVal))
                                            } else it
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text("Fade Out Curve:", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Linear" to 0f, "Equal Power" to 1f, "S-Curve" to -1f).forEach { (lbl, curveVal) ->
                            val active = abs(p.fadeOutCurve - curveVal) < 0.25f
                            SmallTrackStateButton(lbl, active, ResolveColors.CoralRed) {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(
                                        clips = tl.clips.map {
                                            if (it.id == selectedClip.id) {
                                                it.copy(properties = it.properties.copy(fadeOutCurve = curveVal))
                                            } else it
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("Elastic Wave Mode:", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Off", "General Purpose", "Voice").forEach { mode ->
                            val active = if (mode == "Off") !p.elasticWaveEnabled else (p.elasticWaveEnabled && p.elasticWaveMode == mode)
                            SmallTrackStateButton(mode, active, ResolveColors.FairlightEqCyan, Color.Black) {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(
                                        clips = tl.clips.map {
                                            if (it.id == selectedClip.id) {
                                                it.copy(
                                                    properties = it.properties.copy(
                                                        elasticWaveEnabled = mode != "Off",
                                                        elasticWaveMode = if (mode == "Off") it.properties.elasticWaveMode else mode
                                                    )
                                                )
                                            } else it
                                        }
                                    )
                                }
                            }
                        }
                    }
                    ResolveParameterSlider(
                        label = "Speed (%)",
                        value = p.speedPercent,
                        valueRange = 25f..400f,
                        onValueChange = { spd ->
                            if (spd.isFinite()) {
                                mutateTimeline(controller) { tl ->
                                    TimelineEditEngine.retimeClip(
                                        timeline = tl,
                                        clipId = selectedClip.id,
                                        newSpeedPercent = spd.coerceIn(25f, 400f),
                                        rippleTimeline = false,
                                        retimeLinked = state.editLinkedSelection
                                    )
                                }
                            }
                        },
                        defaultValue = 100f,
                        decimals = 0
                    )
                }

                // Independent Clip Voice Isolation Section
                ResolveInspectorSection(
                    title = "Voice Isolation (Clip)",
                    enabled = p.voiceIsolationEnabled,
                    onToggleEnabled = { en ->
                        mutateTimeline(controller) { tl ->
                            tl.copy(clips = tl.clips.map { if (it.id == selectedClip.id) it.copy(properties = it.properties.copy(voiceIsolationEnabled = en)) else it })
                        }
                    },
                    onReset = {
                        mutateTimeline(controller) { tl ->
                            tl.copy(
                                clips = tl.clips.map {
                                    if (it.id == selectedClip.id) {
                                        it.copy(properties = it.properties.copy(voiceIsolationEnabled = false, voiceIsolationAmount = 50))
                                    } else it
                                }
                            )
                        }
                    }
                ) {
                    ResolveParameterSlider(
                        label = "Amount (%)",
                        value = p.voiceIsolationAmount.toFloat(),
                        valueRange = 0f..100f,
                        onValueChange = { amt ->
                            val safeAmt = if (amt.isFinite()) amt.roundToInt().coerceIn(0, 100) else 50
                            mutateTimeline(controller) { tl ->
                                tl.copy(
                                    clips = tl.clips.map {
                                        if (it.id == selectedClip.id) {
                                            it.copy(properties = it.properties.copy(voiceIsolationEnabled = true, voiceIsolationAmount = safeAmt))
                                        } else it
                                    }
                                )
                            }
                        },
                        defaultValue = 50f,
                        decimals = 0
                    )
                }

                // Independent Clip Dialogue Leveler Section
                ResolveInspectorSection(
                    title = "Dialogue Leveler (Clip)",
                    enabled = p.dialogueLevelerEnabled,
                    onToggleEnabled = { en ->
                        mutateTimeline(controller) { tl ->
                            tl.copy(clips = tl.clips.map { if (it.id == selectedClip.id) it.copy(properties = it.properties.copy(dialogueLevelerEnabled = en)) else it })
                        }
                    },
                    onReset = {
                        mutateTimeline(controller) { tl ->
                            tl.copy(
                                clips = tl.clips.map {
                                    if (it.id == selectedClip.id) {
                                        it.copy(
                                            properties = it.properties.copy(
                                                dialogueLevelerEnabled = false,
                                                dialogueLevelerBgReduction = true,
                                                dialogueLevelerSoftness = 50f,
                                                dialogueLevelerOutputGainDb = 0f
                                            )
                                        )
                                    } else it
                                }
                            )
                        }
                    }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Checkbox(
                            checked = p.dialogueLevelerBgReduction,
                            onCheckedChange = { bg ->
                                mutateTimeline(controller) { tl ->
                                    tl.copy(
                                        clips = tl.clips.map {
                                            if (it.id == selectedClip.id) {
                                                it.copy(properties = it.properties.copy(dialogueLevelerBgReduction = bg))
                                            } else it
                                        }
                                    )
                                }
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Text("Reduce Background", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                    }
                    ResolveParameterSlider(
                        label = "Softness (%)",
                        value = p.dialogueLevelerSoftness,
                        valueRange = 0f..100f,
                        onValueChange = { soft ->
                            if (soft.isFinite()) {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(
                                        clips = tl.clips.map {
                                            if (it.id == selectedClip.id) {
                                                it.copy(properties = it.properties.copy(dialogueLevelerEnabled = true, dialogueLevelerSoftness = soft.coerceIn(0f, 100f)))
                                            } else it
                                        }
                                    )
                                }
                            }
                        },
                        defaultValue = 50f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Output Gain (dB)",
                        value = p.dialogueLevelerOutputGainDb,
                        valueRange = -12f..12f,
                        onValueChange = { g ->
                            if (g.isFinite()) {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(
                                        clips = tl.clips.map {
                                            if (it.id == selectedClip.id) {
                                                it.copy(properties = it.properties.copy(dialogueLevelerEnabled = true, dialogueLevelerOutputGainDb = g.coerceIn(-12f, 12f)))
                                            } else it
                                        }
                                    )
                                }
                            }
                        },
                        defaultValue = 0f,
                        decimals = 1
                    )
                }
            }

            // Track-Level Voice Isolation & Dialogue Leveler (exposed when no clip is selected AND under Track FX)
            if (activeTrackStrip != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Track FX • ${activeTrackStrip.label}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.AudioTrackBar
                        )
                        SmallTrackStateButton(
                            text = "Popup",
                            active = false,
                            activeBg = ResolveColors.FairlightEqCyan
                        ) {
                            onOpenTrackVoiceModal(activeTrackStrip.id)
                        }
                    }
                    if (selectedClip == null && audioTracks.size > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            audioTracks.forEach { tr ->
                                SmallTrackStateButton(
                                    text = "A${tr.index}",
                                    active = tr.index == activeTrackIndex,
                                    activeBg = ResolveColors.CoralRed
                                ) {
                                    controller.updateUi { it.copy(patchedAudioTrackIndex = tr.index) }
                                }
                            }
                        }
                    }
                }

                ResolveInspectorSection(
                    title = "Track Voice Isolation",
                    enabled = activeTrackStrip.voiceIsolationEnabled,
                    onToggleEnabled = { en ->
                        mutateStripWithLinking(
                            controller = controller,
                            project = project,
                            currentStrips = strips,
                            stripId = activeTrackStrip.id,
                            bannerMessage = "Track Voice Isolation (${activeTrackStrip.label})"
                        ) { it.copy(voiceIsolationEnabled = en) }
                    },
                    onReset = {
                        mutateStripWithLinking(
                            controller = controller,
                            project = project,
                            currentStrips = strips,
                            stripId = activeTrackStrip.id
                        ) { it.copy(voiceIsolationEnabled = false, voiceIsolationAmount = 50) }
                    }
                ) {
                    ResolveParameterSlider(
                        label = "Amount (%)",
                        value = activeTrackStrip.voiceIsolationAmount.toFloat(),
                        valueRange = 0f..100f,
                        onValueChange = { amt ->
                            val safeAmt = if (amt.isFinite()) amt.roundToInt().coerceIn(0, 100) else 50
                            mutateStripWithLinking(
                                controller = controller,
                                project = project,
                                currentStrips = strips,
                                stripId = activeTrackStrip.id
                            ) { it.copy(voiceIsolationEnabled = true, voiceIsolationAmount = safeAmt) }
                        },
                        defaultValue = 50f,
                        decimals = 0
                    )
                }

                ResolveInspectorSection(
                    title = "Track Dialogue Leveler",
                    enabled = activeTrackStrip.dialogueLevelerEnabled,
                    onToggleEnabled = { en ->
                        mutateStripWithLinking(
                            controller = controller,
                            project = project,
                            currentStrips = strips,
                            stripId = activeTrackStrip.id,
                            bannerMessage = "Track Dialogue Leveler (${activeTrackStrip.label})"
                        ) { it.copy(dialogueLevelerEnabled = en) }
                    },
                    onReset = {
                        mutateStripWithLinking(
                            controller = controller,
                            project = project,
                            currentStrips = strips,
                            stripId = activeTrackStrip.id
                        ) {
                            it.copy(
                                dialogueLevelerEnabled = false,
                                dialogueLevelerBgReduction = true,
                                dialogueLevelerSoftness = 50f,
                                dialogueLevelerOutputGainDb = 0f
                            )
                        }
                    }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Checkbox(
                            checked = activeTrackStrip.dialogueLevelerBgReduction,
                            onCheckedChange = { bg ->
                                mutateStripWithLinking(
                                    controller = controller,
                                    project = project,
                                    currentStrips = strips,
                                    stripId = activeTrackStrip.id
                                ) { it.copy(dialogueLevelerBgReduction = bg) }
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Text("Reduce Background", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                    }
                    ResolveParameterSlider(
                        label = "Softness (%)",
                        value = activeTrackStrip.dialogueLevelerSoftness,
                        valueRange = 0f..100f,
                        onValueChange = { soft ->
                            if (soft.isFinite()) {
                                mutateStripWithLinking(
                                    controller = controller,
                                    project = project,
                                    currentStrips = strips,
                                    stripId = activeTrackStrip.id
                                ) { it.copy(dialogueLevelerEnabled = true, dialogueLevelerSoftness = soft.coerceIn(0f, 100f)) }
                            }
                        },
                        defaultValue = 50f,
                        decimals = 0
                    )
                    ResolveParameterSlider(
                        label = "Output Gain (dB)",
                        value = activeTrackStrip.dialogueLevelerOutputGainDb,
                        valueRange = -12f..12f,
                        onValueChange = { g ->
                            if (g.isFinite()) {
                                mutateStripWithLinking(
                                    controller = controller,
                                    project = project,
                                    currentStrips = strips,
                                    stripId = activeTrackStrip.id
                                ) { it.copy(dialogueLevelerEnabled = true, dialogueLevelerOutputGainDb = g.coerceIn(-12f, 12f)) }
                            }
                        },
                        defaultValue = 0f,
                        decimals = 1
                    )
                }
            }
        }

        if (showMetadata) {
            ResolvePanelHeader(title = "Metadata", subtitle = "BWF / iXML")
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Project: ${project.name}", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                Text("Timeline: ${timeline.name}", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                Text("Sample Rate: ${project.settings.audioSampleRateHz} Hz (64-bit Float Bus)", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.AudioTrackBar)
                Text("Loudness Standard: ${project.settings.loudnessScaleName} (${project.settings.targetLoudnessLufs} LUFS)", fontSize = 11.sp, color = ResolveColors.FairlightEqCyan)
                Text("FlexBus Architecture: Tracks + Aux/Submix -> Bus 1", fontSize = 11.sp, color = ResolveColors.TextMuted)
            }
        }
    }
}
