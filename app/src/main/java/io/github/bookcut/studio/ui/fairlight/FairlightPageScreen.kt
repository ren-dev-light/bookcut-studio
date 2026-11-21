/**
 * BookCut Studio — Audio Console & Multitrack DAW Page Shell (`ui.fairlight`).
 *
 * Coordinates the top-level Audio Page layout, loudness standard presets (`BS.1770-4`, `EBU R128`,
 * `ATSC A/85`, `ARIB TR-B32`, streaming targets), built-in Foley/Ambience sound library presets,
 * active edit tool selection (`Pointer`, `Range`, `Edit`, `Pencil`, `Blade`), real-time playback
 * metering loops, and modal hosts for EQ, Dynamics, FX plugins, 3D Panner, Voice Leveler, and Bounce.
 *
 * 日本語:
 * BookCut Studio のオーディオコンソール＆マルチトラック DAW ページシェル（`ui.fairlight`）。
 * ラウドネス規格プリセット（`BS.1770-4`、`EBU R128`、`ARIB TR-B32`、配信向けターゲット等）、
 * 内蔵サウンドライブラリ、編集ツール切替（ポインター／レンジ／編集／ペンシル／ブレード）、
 * リアルタイムメーター更新ループ、および EQ・ダイナミクス・FX・3D パンナー・バウンス等の各モーダルを統括します。
 */
package io.github.bookcut.studio.ui.fairlight

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import kotlin.math.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

internal val fairlightBounceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Broadcast or streaming loudness target specification (`LUFS` / `LKFS`).
 * 日本語: 放送・配信向けラウドネス基準値仕様（ターゲット `LUFS` 定義）。
 */
internal data class LoudnessStandardSpec(
    val id: String,
    val displayLabel: String,
    val targetLufs: Double
)

internal val FAIRLIGHT_LOUDNESS_STANDARDS = listOf(
    LoudnessStandardSpec("BS.1770-4", "ITU-R BS.1770-4 (-24)", -24.0),
    LoudnessStandardSpec("EBU R128", "EBU R128 (-23)", -23.0),
    LoudnessStandardSpec("ATSC A/85", "ATSC A/85 (-24)", -24.0),
    LoudnessStandardSpec("ARIB TR-B32", "ARIB TR-B32 (-24)", -24.0),
    LoudnessStandardSpec("OP-59", "OP-59 (-24)", -24.0),
    LoudnessStandardSpec("AGCOM 219/09/CSP", "AGCOM 219/09/CSP (-24)", -24.0),
    LoudnessStandardSpec("Streaming Cinema", "Streaming Cinema (-27)", -27.0),
    LoudnessStandardSpec("YouTube", "YouTube (-14)", -14.0),
    LoudnessStandardSpec("Spotify", "Spotify (-14)", -14.0)
)

/**
 * Built-in Foley and ambience sound library entry metadata.
 * 日本語: 内蔵フォーリー／アンビエンス用サウンドライブラリプリセット項目。
 */
internal data class SoundLibraryPreset(
    val fileName: String,
    val category: String,
    val durationSec: Float,
    val durationTc: String
)

internal val FAIRLIGHT_SOUND_LIBRARY = listOf(
    SoundLibraryPreset("Room_Tone_Studio_24bit.wav", "Ambience", 4.0f, "00:00:04:00"),
    SoundLibraryPreset("Footsteps_Foley_Wood.wav", "Foley", 3.5f, "00:00:03:12"),
    SoundLibraryPreset("Whoosh_Cinematic_Sub.wav", "Transitions", 2.0f, "00:00:02:00"),
    SoundLibraryPreset("Ambience_City_Night_Stereo.wav", "Ambience", 5.0f, "00:00:05:00"),
    SoundLibraryPreset("Impact_Sub_Boom_Hit.wav", "Cinematic", 2.5f, "00:00:02:12"),
    SoundLibraryPreset("SciFi_Telemetry_Beep.wav", "UI / Sci-Fi", 2.0f, "00:00:02:00"),
    SoundLibraryPreset("Weather_Rain_Window_Stereo.wav", "Nature", 5.0f, "00:00:05:00"),
    SoundLibraryPreset("Foley_Cloth_Rustle.wav", "Foley", 2.5f, "00:00:02:12")
)

/**
 * Interactive multitrack audio editing tool modes and single-key shortcuts.
 * 日本語: マルチトラック音声編集ツール種別とショートカットキー定義。
 */
internal enum class FairlightEditTool(val label: String, val shortcut: String) {
    POINTER("Pointer", "A"),
    RANGE("Range", "R"),
    EDIT("Edit", "W"),
    PENCIL("Pencil", "P"),
    BLADE("Blade", "B")
}

/**
 * Maps workspace tool name string to the corresponding [FairlightEditTool] enum value.
 * 日本語: ワークスペースのツール名文字列を対応する [FairlightEditTool] 列挙値へ変換します。
 */
internal fun fairlightToolFromState(toolName: String): FairlightEditTool = when {
    toolName.equals("Range", ignoreCase = true) -> FairlightEditTool.RANGE
    toolName.equals("Edit", ignoreCase = true) || toolName.equals("Trim", ignoreCase = true) -> FairlightEditTool.EDIT
    toolName.equals("Pencil", ignoreCase = true) || toolName.equals("Draw", ignoreCase = true) -> FairlightEditTool.PENCIL
    toolName.equals("Blade", ignoreCase = true) || toolName.equals("Razor", ignoreCase = true) -> FairlightEditTool.BLADE
    else -> FairlightEditTool.POINTER
}

/**
 * Main Audio Page composable hosting the Monitoring Bridge, Left Dock, Multitrack Timeline,
 * Mixing Console, Right Inspector, real-time meter loops, and floating audio DSP modals.
 * 日本語: モニタリングブリッジ・左ドック・マルチトラックタイムライン・ミキサーコンソール・右インスペクタ・各種 DSP モーダルを統合するオーディオページ本体。
 */
@Composable
fun FairlightPageScreen(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val context = LocalContext.current
    val project = state.activeProject
    val timeline = project.activeTimeline ?: TimelineModel(id = "tl_fallback")
    val fps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
    val projectSampleRate = project.settings.audioSampleRateHz.coerceIn(8000, 192000)

    var showGroupsPanel by remember { mutableStateOf(false) }
    var showMetadataPanel by remember { mutableStateOf(false) }
    var showVideoScroller by remember { mutableStateOf(false) }
    val activeTool = fairlightToolFromState(state.fairlightActiveTool)
    val horizontalZoom = state.fairlightTimelineZoom.coerceIn(0.15f, 8.0f)
    var useRelativeLuUnits by remember { mutableStateOf(false) }

    // Modal editors launched from Mixer Dynamics, EQ, Insert FX, Track Voice/Leveler, & 3D Panner
    var dynamicsModalStripId by remember { mutableStateOf<String?>(null) }
    var eqModalStripId by remember { mutableStateOf<String?>(null) }
    var voiceLevelerModalStripId by remember { mutableStateOf<String?>(null) }
    var floatingViewerOffsetX by remember { mutableFloatStateOf(0f) }
    var floatingViewerOffsetY by remember { mutableFloatStateOf(0f) }

    val effectiveDynStripId = state.activeFairlightDynamicsStripId ?: dynamicsModalStripId
    val effectiveEqStripId = state.activeFairlightEqStripId ?: eqModalStripId
    val effectiveVoiceLevelerStripId = state.activeFairlightVoiceLevelerStripId ?: voiceLevelerModalStripId

    fun setDynamicsModalStrip(stripId: String?) {
        dynamicsModalStripId = stripId
        controller.updateUi { ui ->
            ui.copy(adrSessionUi = ui.adrSessionUi.copy(activeFairlightDynamicsStripId = stripId))
        }
    }

    fun setEqModalStrip(stripId: String?) {
        eqModalStripId = stripId
        controller.updateUi { ui ->
            ui.copy(adrSessionUi = ui.adrSessionUi.copy(activeFairlightEqStripId = stripId))
        }
    }

    fun setVoiceLevelerModalStrip(stripId: String?) {
        voiceLevelerModalStripId = stripId
        controller.updateUi { ui ->
            ui.copy(adrSessionUi = ui.adrSessionUi.copy(activeFairlightVoiceLevelerStripId = stripId))
        }
    }

    val strips = remember(project.fairlightStrips, timeline.tracks) {
        ensureChannelStripsForTracks(project.fairlightStrips, timeline.tracks)
    }

    // Keep TimelineAudioMixer synced with live Audio Automation & active EQ RTA strip
    SideEffect {
        TimelineAudioMixer.syncAutomationFromWorkspace(
            enabled = state.fairlightAutomationEnabled,
            mode = state.fairlightAutomationMode
        )
        TimelineAudioMixer.activeSpectrumStripId = effectiveEqStripId
    }

    // Latch Automation: hold & write latched parameters as playhead advances during playback; clear when stopped
    LaunchedEffect(
        state.isPlaying,
        timeline.playheadFrame,
        state.fairlightAutomationEnabled,
        state.fairlightAutomationMode,
        state.adrSessionUi.latchedAutomationParams
    ) {
        val isLatchActive = state.isPlaying &&
            state.fairlightAutomationEnabled &&
            state.fairlightAutomationMode.equals("Latch", ignoreCase = true)
        val latched = state.adrSessionUi.latchedAutomationParams
        if (!isLatchActive) {
            if (!state.isPlaying && (latched.isNotEmpty() || state.adrSessionUi.touchedAutomationParams.isNotEmpty())) {
                controller.updateUi { ui ->
                    ui.copy(
                        adrSessionUi = ui.adrSessionUi.copy(
                            touchedAutomationParams = emptySet(),
                            latchedAutomationParams = emptySet()
                        )
                    )
                }
            }
        } else if (latched.isNotEmpty()) {
            val ph = timeline.playheadFrame
            controller.mutateProject(domain = UndoStackDomain.TIMELINE_EDITORIAL, bannerMessage = null) { proj ->
                val base = ensureChannelStripsForTracks(
                    if (proj.fairlightStrips.isEmpty()) strips else proj.fairlightStrips,
                    proj.activeTimeline?.tracks ?: timeline.tracks
                )
                var changed = false
                val updatedStrips = base.map { s ->
                    var curCurves = s.automationCurves
                    for (token in latched) {
                        val sep = token.indexOf("::")
                        if (sep <= 0) continue
                        val sid = token.substring(0, sep)
                        val param = token.substring(sep + 2)
                        if (sid != s.id) continue
                        val holdVal = when (param) {
                            "faderDb" -> s.faderDb
                            "panX" -> s.panX
                            "mute" -> if (s.isMuted) 1f else 0f
                            "faderTrimDb" -> evaluateAutomationPointsAtFrame(curCurves["faderTrimDb"], ph) ?: 0f
                            else -> continue
                        }
                        val existingAtPh = curCurves[param]?.firstOrNull { abs(it.frameOffset - ph) <= 0L }
                        if (existingAtPh == null || abs(existingAtPh.value - holdVal) > 1e-4f) {
                            curCurves = upsertAutomationPoint(curCurves, param, ph, holdVal)
                            changed = true
                        }
                    }
                    if (curCurves !== s.automationCurves) s.copy(automationCurves = curCurves) else s
                }
                if (changed) proj.copy(fairlightStrips = updatedStrips) else proj
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            TimelineAudioMixer.activeSpectrumStripId = null
        }
    }

    val selectedAudioClip = remember(timeline.clips, state.selectedTimelineClipIds) {
        timeline.clips.firstOrNull { it.trackType == TrackType.AUDIO && it.id in state.selectedTimelineClipIds }
    }

    val availableBusNames = remember(strips) {
        (listOf("SC Key 1") + strips.map { it.label }).distinct()
    }

    // 1. Open Dynamics modal if active
    val activeDynStrip = strips.firstOrNull { it.id == effectiveDynStripId }
    if (activeDynStrip != null) {
        FairlightDynamicsModalDialog(
            strip = activeDynStrip,
            onUpdateDynamics = { updatedDyn ->
                mutateStripWithLinking(
                    controller = controller,
                    project = project,
                    currentStrips = strips,
                    stripId = activeDynStrip.id,
                    bannerMessage = "Channel Dynamics (${activeDynStrip.label})"
                ) { it.copy(dynamics = updatedDyn) }
            },
            onDismiss = { setDynamicsModalStrip(null) },
            gainReductionDb = state.liveGainReductionDb[activeDynStrip.id] ?: 0f,
            availableBusLabels = availableBusNames
        )
    }

    // 2. Open 6-Band Parametric EQ modal if active (with live 64-bin FFT RTA spectrum!)
    val activeEqStrip = strips.firstOrNull { it.id == effectiveEqStripId }
    if (activeEqStrip != null) {
        FairlightParametricEqModalDialog(
            strip = activeEqStrip,
            onUpdateStrip = { updatedStrip ->
                mutateStripWithLinking(
                    controller = controller,
                    project = project,
                    currentStrips = strips,
                    stripId = activeEqStrip.id,
                    bannerMessage = "6-Band EQ (${activeEqStrip.label})"
                ) { updatedStrip }
            },
            onDismiss = { setEqModalStrip(null) },
            spectrumBinsDb = state.liveEqSpectrumBinsDb,
            sampleRate = projectSampleRate
        )
    }

    // 3. Open Dedicated Audio FX Plugin Parameter Modal (`state.activeFairlightFxModalKey`)
    val fxModalKey = state.activeFairlightFxModalKey
    if (!fxModalKey.isNullOrBlank()) {
        val parts = fxModalKey.split("::")
        val fxStrip = strips.firstOrNull { it.id == parts.getOrNull(0) }
        val fxInst = fxStrip?.inserts?.firstOrNull { it.id == parts.getOrNull(1) }
        if (fxStrip != null && fxInst != null) {
            FairlightFxPluginModalDialog(
                strip = fxStrip,
                effect = fxInst,
                onUpdateEffect = { updatedFx ->
                    mutateStrip(controller, strips, fxStrip.id) { s ->
                        s.copy(inserts = s.inserts.map { if (it.id == fxInst.id) updatedFx else it })
                    }
                },
                onRemoveEffect = {
                    mutateStrip(controller, strips, fxStrip.id, "Removed ${fxInst.displayName} from ${fxStrip.label}") { s ->
                        s.copy(inserts = s.inserts.filterNot { it.id == fxInst.id })
                    }
                },
                onDismiss = {
                    controller.updateUi { it.copy(activeFairlightFxModalKey = null) }
                }
            )
        }
    }

    // 4. Open 2D / 3D Surround & Binaural Audio Panner Modal (`state.activeFairlightPannerStripId`)
    val pannerStripId = state.activeFairlightPannerStripId
    val activePannerStrip = strips.firstOrNull { it.id == pannerStripId }
    if (activePannerStrip != null) {
        Fairlight3DPannerModalDialog(
            strip = activePannerStrip,
            onUpdateStrip = { updatedStrip ->
                mutateStripWithAutomation(
                    controller = controller,
                    state = state,
                    timeline = timeline,
                    currentStrips = strips,
                    stripId = activePannerStrip.id,
                    autoParam = "panX",
                    autoValue = updatedStrip.panX
                ) { updatedStrip }
            },
            onDismiss = {
                controller.updateUi { it.copy(activeFairlightPannerStripId = null) }
            }
        )
    }

    // 5. Open Track-level Voice Isolation & Dialogue Leveler Modal
    val activeVoiceLevelerStrip = strips.firstOrNull { it.id == effectiveVoiceLevelerStripId }
    if (activeVoiceLevelerStrip != null) {
        FairlightTrackVoiceLevelerModalDialog(
            strip = activeVoiceLevelerStrip,
            onUpdateStrip = { updatedStrip ->
                mutateStripWithLinking(
                    controller = controller,
                    project = project,
                    currentStrips = strips,
                    stripId = activeVoiceLevelerStrip.id,
                    bannerMessage = "Updated Track Voice/Leveler (${activeVoiceLevelerStrip.label})"
                ) { updatedStrip }
            },
            onDismiss = { setVoiceLevelerModalStrip(null) }
        )
    }

    // 6. Open Bounce Mix to Track Modal (`state.showBounceMixModal`)
    if (state.showBounceMixModal) {
        FairlightBounceMixToTrackModalDialog(
            availableBuses = strips.filter { it.isBus },
            audioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO },
            onBounce = { sourceBusOrLabel, bitDepth, muteSourceTracks, routeBouncedToNoOutput, destinationTrackName ->
                controller.updateUi { ui ->
                    ui.copy(adrSessionUi = ui.adrSessionUi.copy(showBounceMixModal = false))
                }
                bounceFairlightMixToTrack(
                    context = context,
                    controller = controller,
                    state = state,
                    project = project,
                    timeline = timeline,
                    strips = strips,
                    fps = fps,
                    sourceBusOrLabel = sourceBusOrLabel,
                    bitDepth = bitDepth,
                    muteSourceTracks = muteSourceTracks,
                    routeBouncedToNoOutput = routeBouncedToNoOutput,
                    destinationTrackName = destinationTrackName
                )
            },
            onDismiss = {
                controller.updateUi { ui ->
                    ui.copy(adrSessionUi = ui.adrSessionUi.copy(showBounceMixModal = false))
                }
            }
        )
    }

    // 7. Open Export Audio Files Modal (`state.showExportAudioFilesModal`)
    if (state.showExportAudioFilesModal) {
        FairlightExportAudioFilesModalDialog(
            defaultDirectory = "",
            onExport = { targetDir, bitDepth, includeClipGain, includeTrackFx, exportStems ->
                controller.updateUi { ui ->
                    ui.copy(adrSessionUi = ui.adrSessionUi.copy(showExportAudioFilesModal = false))
                }
                exportFairlightAudioFilesFallback(
                    context = context,
                    controller = controller,
                    project = project,
                    timeline = timeline,
                    strips = strips,
                    fps = fps,
                    targetDirectory = targetDir,
                    bitDepth = bitDepth,
                    includeClipGain = includeClipGain,
                    includeTrackFx = includeTrackFx,
                    exportStems = exportStems
                )
            },
            onDismiss = {
                controller.updateUi { ui ->
                    ui.copy(adrSessionUi = ui.adrSessionUi.copy(showExportAudioFilesModal = false))
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.PanelBodyBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Top Toolbar (30dp)
            FairlightTopToolbar(
                state = state,
                controller = controller,
                showGroupsPanel = showGroupsPanel,
                onToggleGroups = { showGroupsPanel = !showGroupsPanel },
                showMetadataPanel = showMetadataPanel,
                onToggleMetadata = { showMetadataPanel = !showMetadataPanel }
            )
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // 2. Collapsible Top Monitoring Bridge
            if (state.fairlightShowMetersBridge) {
                FairlightMonitoringBridge(
                    state = state,
                    project = project,
                    timeline = timeline,
                    strips = strips,
                    fps = fps,
                    useRelativeLuUnits = useRelativeLuUnits,
                    onToggleLuUnits = { useRelativeLuUnits = !useRelativeLuUnits },
                    showVideoScroller = showVideoScroller,
                    onToggleVideoScroller = { showVideoScroller = !showVideoScroller },
                    controller = controller
                )
                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            }

            // 3. Lower Workspace: Optional Left Dock | Multitrack DAW Timeline | Full Audio Mixer | Optional Inspector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val hasLeftDock = state.fairlightShowMediaPool ||
                    state.fairlightShowEffects ||
                    state.fairlightShowIndex ||
                    state.fairlightShowSoundLibrary ||
                    showGroupsPanel

                if (hasLeftDock) {
                    FairlightLeftDock(
                        state = state,
                        project = project,
                        timeline = timeline,
                        strips = strips,
                        fps = fps,
                        showGroupsPanel = showGroupsPanel,
                        controller = controller
                    )
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                }

                // Center Multitrack DAW Area
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelBodyBg)
                ) {
                    // Transport + Automation (`Off/Read/Touch/Latch/Trim`) + Sub-frame Timecode LCD + Control Room Quick Bar
                    FairlightTransportAndTimecodeBar(
                        state = state,
                        timeline = timeline,
                        fps = fps,
                        showVideoScroller = showVideoScroller,
                        onToggleVideoScroller = { showVideoScroller = !showVideoScroller },
                        controller = controller
                    )
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    // DAW Edit Sub-Toolbar
                    FairlightEditSubToolbar(
                        activeTool = activeTool,
                        onSelectTool = { tool ->
                            controller.updateUi { ui ->
                                ui.copy(
                                    fairlightActiveTool = tool.label,
                                    fairlightRangeSelection = if (tool == FairlightEditTool.RANGE) ui.fairlightRangeSelection else null
                                )
                            }
                        },
                        snappingEnabled = state.editSnappingEnabled,
                        onToggleSnapping = {
                            controller.updateUi { it.copy(editSnappingEnabled = !it.editSnappingEnabled) }
                        },
                        zoom = horizontalZoom,
                        onZoomChange = { nextZoom ->
                            if (nextZoom.isFinite()) {
                                controller.updateUi { it.copy(fairlightTimelineZoom = nextZoom.coerceIn(0.15f, 8.0f)) }
                            }
                        },
                        targetLoudnessLufs = project.settings.targetLoudnessLufs,
                        onNormalizeSelected = {
                            val selectedAudioIds = timeline.clips
                                .filter { it.trackType == TrackType.AUDIO && it.id in state.selectedTimelineClipIds }
                                .map { it.id }
                                .toSet()
                            if (selectedAudioIds.isNotEmpty()) {
                                controller.updateUi { it.copy(showNormalizeAudioModalGlobal = true) }
                            } else {
                                val fallbackClip = timeline.clips.firstOrNull {
                                    it.trackType == TrackType.AUDIO &&
                                        timeline.playheadFrame in it.recordStartFrame until it.recordEndFrame
                                } ?: timeline.clips.firstOrNull { it.trackType == TrackType.AUDIO }
                                if (fallbackClip != null) {
                                    controller.updateUi {
                                        it.copy(
                                            selectedTimelineClipIds = setOf(fallbackClip.id),
                                            showNormalizeAudioModalGlobal = true
                                        )
                                    }
                                } else {
                                    controller.updateUi {
                                        it.copy(statusBannerMessage = "Select an audio clip on the timeline to normalize")
                                    }
                                }
                            }
                        },
                        onAddAudioTrack = {
                            addFairlightAudioTrack(controller, timeline, strips)
                        }
                    )
                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    // Optional ADR 3-Tab Panel (Setup | List | Record + Multi-Take & 1-5 Star Ratings)
                    if (state.fairlightShowAdr) {
                        FairlightAdrPanel(
                            state = state,
                            project = project,
                            timeline = timeline,
                            fps = fps,
                            controller = controller
                        )
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }

                    // Multitrack DAW Lanes (+ Docked Video Track Scroller, Automation Curve Lanes, Submix/Aux & B1 Bus)
                    FairlightMultitrackTimeline(
                        state = state,
                        project = project,
                        timeline = timeline,
                        strips = strips,
                        fps = fps,
                        zoom = horizontalZoom,
                        activeTool = activeTool,
                        showVideoScroller = showVideoScroller,
                        controller = controller,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }

                // Right Full Audio Mixer Console
                if (state.fairlightShowMixer) {
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    FairlightMixerConsole(
                        state = state,
                        project = project,
                        timeline = timeline,
                        strips = strips,
                        onOpenDynamics = { stripId -> setDynamicsModalStrip(stripId) },
                        onOpenEq = { stripId -> setEqModalStrip(stripId) },
                        onOpenVoiceLeveler = { stripId -> setVoiceLevelerModalStrip(stripId) },
                        controller = controller
                    )
                }

                // Optional Right Metadata / Inspector Panel
                if (showMetadataPanel || state.fairlightShowInspector) {
                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    FairlightRightInspectorOrMetadata(
                        state = state,
                        showInspector = state.fairlightShowInspector,
                        showMetadata = showMetadataPanel,
                        project = project,
                        timeline = timeline,
                        strips = strips,
                        selectedClip = selectedAudioClip,
                        onOpenTrackVoiceModal = { stripId -> setVoiceLevelerModalStrip(stripId) },
                        controller = controller
                    )
                }
            }
        }

        // Floating Audio Video Viewer (`state.fairlightFloatingVideoViewer`)
        if (state.fairlightFloatingVideoViewer) {
            val curOffsetX by rememberUpdatedState(floatingViewerOffsetX)
            val curOffsetY by rememberUpdatedState(floatingViewerOffsetY)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 42.dp, end = 18.dp)
                    .offset { IntOffset(floatingViewerOffsetX.roundToInt(), floatingViewerOffsetY.roundToInt()) }
                    .width(336.dp)
                    .height(if (showVideoScroller) 232.dp else 202.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            floatingViewerOffsetX = (curOffsetX + dragAmount.x).coerceIn(-900f, 120f)
                            floatingViewerOffsetY = (curOffsetY + dragAmount.y).coerceIn(-30f, 620f)
                        }
                    }
            ) {
                FairlightBridgeVideoViewer(
                    state = state,
                    project = project,
                    timeline = timeline,
                    fps = fps,
                    isFloating = true,
                    showVideoScroller = showVideoScroller,
                    onToggleVideoScroller = { showVideoScroller = !showVideoScroller },
                    controller = controller,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}
