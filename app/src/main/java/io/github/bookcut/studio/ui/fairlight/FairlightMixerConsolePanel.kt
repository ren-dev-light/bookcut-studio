/**
 * BookCut Studio — Full Mixing Console & Channel Strip Rack (`ui.fairlight`).
 *
 * Renders the scrollable multi-strip audio mixing console across Audio Tracks, Submixes, Aux Buses,
 * and Main Buses, featuring Input Gain trim, Phase Invert, Voice Isolation / Dialogue Leveler, 6-slot
 * reorderable FX insert rack, miniature live Dynamics & 6-Band EQ curve previews, Aux Send levels/pre-fader
 * toggles, Bus Output routing selector, 2D/3D Pan preview pad, VCA/Link group pills, Automation mode
 * selector (`Off`/`Read`/`Touch`/`Latch`/`Trim`), calibrated dB fader, and stereo peak/GR meters.
 *
 * 日本語:
 * BookCut Studio のフルミキシングコンソール＆チャンネルストリップラック（`ui.fairlight`）。
 * 各オーディオトラック・Submix・Aux・Main バスのチャンネルストリップを一覧表示し、入力ゲイン、位相反転、
 * 6 スロット FX インサート、ダイナミクス／6 バンド EQ ミニカーブプレビュー、Aux センド、バス出力先選択、
 * 2D/3D パンパッド、VCA／リンクグループ、オートメーションモード切替、dB フェーダー、ピーク／GR メーターを描画します。
 */
package io.github.bookcut.studio.ui.fairlight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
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
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import java.util.Locale
import java.util.UUID
import kotlin.math.*

/**
 * Horizontally scrollable multi-channel audio mixer console hosting Track, Submix, Aux, and Main bus strips.
 * 日本語: トラック・Submix・Aux・Main バスの各チャンネルストリップを横並びで表示するミキサーコンソール。
 */
@Composable
internal fun FairlightMixerConsole(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    onOpenDynamics: (String) -> Unit,
    onOpenEq: (String) -> Unit,
    onOpenVoiceLeveler: (String) -> Unit,
    controller: ResolveController
) {
    Column(
        modifier = Modifier
            .widthIn(min = 256.dp, max = 420.dp)
            .fillMaxHeight()
            .background(ResolveColors.PanelBodyBg)
    ) {
        ResolvePanelHeader(
            title = "Mixer",
            subtitle = "FlexBus",
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallTrackStateButton(
                        text = "+Submix",
                        active = false,
                        activeBg = ResolveColors.CoralRed,
                        onClick = { addFairlightBus(controller, strips, "Submix") }
                    )
                    SmallTrackStateButton(
                        text = "+Aux",
                        active = false,
                        activeBg = ResolveColors.FairlightEqCyan,
                        onClick = { addFairlightBus(controller, strips, "Aux") }
                    )
                }
            }
        )
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            strips.forEach { strip ->
                key(strip.id) {
                    val matchingTrack = timeline.tracks.firstOrNull { !strip.isBus && it.id == strip.targetTrackOrBusId }
                    FairlightMixerStripColumn(
                        state = state,
                        project = project,
                        strip = strip,
                        track = matchingTrack,
                        strips = strips,
                        timeline = timeline,
                        onOpenDynamics = { onOpenDynamics(strip.id) },
                        onOpenEq = { onOpenEq(strip.id) },
                        onOpenVoiceLeveler = { onOpenVoiceLeveler(strip.id) },
                        controller = controller
                    )
                }
            }
        }
    }
}

/**
 * Complete vertical channel strip with input gain, FX slots, mini Dynamics/EQ curves, Aux sends, panner, and fader.
 * 日本語: 入力ゲイン・FX スロット・ミニ EQ/ダイナミクス曲線・Aux センド・パン・フェーダー・メーターを備えた垂直チャンネルストリップ。
 */
@Composable
internal fun FairlightMixerStripColumn(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    strip: FairlightChannelStrip,
    track: TimelineTrack?,
    strips: List<FairlightChannelStrip>,
    timeline: TimelineModel,
    onOpenDynamics: () -> Unit,
    onOpenEq: () -> Unit,
    onOpenVoiceLeveler: () -> Unit,
    controller: ResolveController
) {
    var fxMenuOpen by remember { mutableStateOf(false) }
    var inputMenuOpen by remember { mutableStateOf(false) }
    var sendMenuOpen by remember { mutableStateOf(false) }
    var destMenuOpen by remember { mutableStateOf(false) }
    var vcaMenuOpen by remember { mutableStateOf(false) }
    var stripContextMenuOpen by remember { mutableStateOf(false) }
    var stripContextMenuOffset by remember { mutableStateOf(Offset.Zero) }

    val curState by rememberUpdatedState(state)
    val curProject by rememberUpdatedState(project)
    val curStrip by rememberUpdatedState(strip)
    val curStrips by rememberUpdatedState(strips)
    val curTimeline by rememberUpdatedState(timeline)

    val safeGrDb = (state.liveGainReductionDb[strip.id] ?: 0f).takeIf { it.isFinite() }?.coerceIn(0f, 36f) ?: 0f
    val safeSampleRate = project.settings.audioSampleRateHz.coerceIn(8000, 192000)
    val liveAuto = evaluateStripLiveAutomatedState(
        strip = strip,
        playheadFrame = timeline.playheadFrame,
        automationEnabled = state.fairlightAutomationEnabled,
        automationMode = state.fairlightAutomationMode
    )

    Box(
        modifier = Modifier
            .width(120.dp)
            .fillMaxHeight()
            .desktopContextMenu { offsetPx ->
                stripContextMenuOffset = offsetPx
                stripContextMenuOpen = true
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(4.dp))
                .background(ResolveColors.SubToolbarBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                .verticalScroll(rememberScrollState())
                .padding(5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        // Strip Header Badge — Drag Horizontally to Reorder Mixer Strips (`pointerInput(Unit)` + `rememberUpdatedState`)
        val headerBg = when {
            strip.isBus && strip.busType == "Aux" -> ResolveColors.FairlightEqCyan
            strip.isBus && strip.busType == "Submix" -> ResolveColors.FairlightFxAmber
            strip.isBus -> ResolveColors.CoralRed
            else -> resolveClipColorOrNull(track?.trackColor) ?: ResolveColors.AudioTrackBar
        }
        val headerFg = if (strip.isBus && strip.busType == "Main") Color.White else Color.Black
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(3.dp))
                .background(headerBg)
                .pointerInput(Unit) {
                    var accumDx = 0f
                    detectDragGestures(
                        onDragStart = { accumDx = 0f },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            accumDx += dragAmount.x
                            val thresholdPx = 112.dp.toPx()
                            if (abs(accumDx) >= thresholdPx) {
                                val stepDir = if (accumDx > 0f) 1 else -1
                                accumDx = 0f
                                val list = curStrips.toMutableList()
                                val fromIdx = list.indexOfFirst { it.id == curStrip.id }
                                val toIdx = (fromIdx + stepDir).coerceIn(0, list.lastIndex)
                                if (fromIdx >= 0 && fromIdx != toIdx) {
                                    val moved = list.removeAt(fromIdx)
                                    list.add(toIdx, moved)
                                    controller.mutateProject(
                                        domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                        bannerMessage = "Reordered Mixer Strip '${moved.label}'"
                                    ) { p -> p.copy(fairlightStrips = list) }
                                }
                            }
                        }
                    )
                }
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strip.label,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = headerFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (strip.isBus) strip.busType.take(3).uppercase(Locale.US) else (track?.audioFormat ?: strip.busFormat),
                fontSize = 7.sp,
                fontFamily = FontFamily.Monospace,
                color = headerFg
            )
        }

        // 1. Input + Polarity Ø
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                        .clickable { inputMenuOpen = true }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(strip.inputSource, fontSize = 8.sp, color = ResolveColors.TextSecondary, maxLines = 1)
                }
                DropdownMenu(
                    expanded = inputMenuOpen,
                    onDismissRequest = { inputMenuOpen = false },
                    containerColor = ResolveColors.PanelHeaderBg
                ) {
                    listOf("No Input", "Mic 1 (Mono)", "In 1-2 (Stereo)", "AES/EBU 1-2").forEach { src ->
                        DropdownMenuItem(
                            text = { Text(src, fontSize = 10.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                mutateStrip(controller, strips, strip.id) { it.copy(inputSource = src) }
                                inputMenuOpen = false
                            }
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (strip.polarityInverted) ResolveColors.FairlightFxAmber else ResolveColors.InputFieldBg)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                    .clickable {
                        mutateStrip(controller, strips, strip.id, "Toggled 180° Polarity on ${strip.label}") {
                            it.copy(polarityInverted = !it.polarityInverted)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Ø", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (strip.polarityInverted) Color.Black else ResolveColors.TextMuted)
            }
        }

        // 2. Input Trim Knob / Scrub Bar (`trimGainDb` -24..+24 dB)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(ResolveColors.InputFieldBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            mutateStrip(controller, curStrips, curStrip.id) { it.copy(trimGainDb = 0f) }
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val nextTrim = (curStrip.trimGainDb + (dragAmount.x / w) * 48f).coerceIn(-24f, 24f)
                        mutateStrip(controller, curStrips, curStrip.id) { it.copy(trimGainDb = nextTrim) }
                    }
                }
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterBetween()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Trim", fontSize = 8.sp, color = ResolveColors.TextMuted)
                Text(
                    text = "%+.1f dB".format(Locale.US, strip.trimGainDb),
                    fontSize = 8.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (abs(strip.trimGainDb) > 0.05f) ResolveColors.FairlightFxAmber else ResolveColors.TextSecondary
                )
            }
        }

        // 2b. Track FX (`[Dial Lev]` / `[Voice Iso]`) — Positioned above `Order: FX DY EQ`
        if (!strip.isBus) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF111419))
                    .border(
                        0.8.dp,
                        when {
                            strip.dialogueLevelerEnabled && strip.voiceIsolationEnabled -> ResolveColors.FairlightEqCyan
                            strip.dialogueLevelerEnabled -> ResolveColors.FairlightDynGreen
                            strip.voiceIsolationEnabled -> ResolveColors.FairlightFxAmber
                            else -> ResolveColors.SubtleBorder
                        },
                        RoundedCornerShape(3.dp)
                    )
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenVoiceLeveler),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Track FX",
                        fontSize = 7.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextMuted
                    )
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Open Track FX Voice & Dialogue Leveler",
                        tint = ResolveColors.FairlightEqCyan,
                        modifier = Modifier.size(10.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    // [Dial Lev] pill: LED dot toggles bypass; label opens Voice & Dialogue Leveler modal
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(17.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (strip.dialogueLevelerEnabled) ResolveColors.FairlightDynGreen.copy(alpha = 0.22f) else ResolveColors.InputFieldBg)
                            .border(
                                0.6.dp,
                                if (strip.dialogueLevelerEnabled) ResolveColors.FairlightDynGreen else ResolveColors.SubtleBorder,
                                RoundedCornerShape(2.dp)
                            )
                            .padding(horizontal = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (strip.dialogueLevelerEnabled) ResolveColors.FairlightDynGreen else ResolveColors.TextDisabled)
                                .clickable {
                                    mutateStripWithLinking(
                                        controller = controller,
                                        project = curProject,
                                        currentStrips = curStrips,
                                        stripId = strip.id,
                                        bannerMessage = "Track Dialogue Leveler (${strip.label})"
                                    ) { it.copy(dialogueLevelerEnabled = !it.dialogueLevelerEnabled) }
                                }
                        )
                        Text(
                            text = "Dial Lev",
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (strip.dialogueLevelerEnabled) ResolveColors.FairlightDynGreen else ResolveColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = onOpenVoiceLeveler)
                        )
                    }
                    // [Voice Iso] pill: LED dot toggles bypass; label opens Voice & Dialogue Leveler modal
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(17.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (strip.voiceIsolationEnabled) ResolveColors.FairlightFxAmber.copy(alpha = 0.22f) else ResolveColors.InputFieldBg)
                            .border(
                                0.6.dp,
                                if (strip.voiceIsolationEnabled) ResolveColors.FairlightFxAmber else ResolveColors.SubtleBorder,
                                RoundedCornerShape(2.dp)
                            )
                            .padding(horizontal = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (strip.voiceIsolationEnabled) ResolveColors.FairlightFxAmber else ResolveColors.TextDisabled)
                                .clickable {
                                    mutateStripWithLinking(
                                        controller = controller,
                                        project = curProject,
                                        currentStrips = curStrips,
                                        stripId = strip.id,
                                        bannerMessage = "Track Voice Isolation (${strip.label})"
                                    ) { it.copy(voiceIsolationEnabled = !it.voiceIsolationEnabled) }
                                }
                        )
                        Text(
                            text = "Voice Iso",
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (strip.voiceIsolationEnabled) ResolveColors.FairlightFxAmber else ResolveColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = onOpenVoiceLeveler)
                        )
                    }
                }
            }
        }

        // 3. Clickable Reorderable `Order: FX DY EQ`
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(3.dp))
                .background(ResolveColors.PanelHeaderBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                .padding(horizontal = 4.dp, vertical = 3.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text("Order (Click to Move)", fontSize = 7.sp, color = ResolveColors.TextMuted)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                val stages = strip.effectsOrder.ifEmpty {
                    listOf(FairlightStageBlock.INSERT_FX, FairlightStageBlock.DYNAMICS, FairlightStageBlock.EQ)
                }
                stages.forEachIndexed { idx, block ->
                    val blockColor = when (block) {
                        FairlightStageBlock.INSERT_FX -> ResolveColors.FairlightFxAmber
                        FairlightStageBlock.DYNAMICS -> ResolveColors.FairlightDynGreen
                        FairlightStageBlock.EQ -> ResolveColors.FairlightEqCyan
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(17.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(blockColor.copy(alpha = 0.22f))
                            .border(0.8.dp, blockColor, RoundedCornerShape(2.dp))
                            .clickable {
                                if (stages.isNotEmpty()) {
                                    val nextIdx = (idx + 1) % stages.size
                                    val reordered = FairlightDspEngine.reorderStageBlock(strip.copy(effectsOrder = stages), idx, nextIdx)
                                    mutateStrip(
                                        controller,
                                        strips,
                                        strip.id,
                                        "Effects Order (${strip.label}): ${reordered.effectsOrder.joinToString(" -> ") { it.shortCode }}"
                                    ) { reordered }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(block.shortCode, fontSize = 8.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = blockColor)
                    }
                }
            }
        }

        // 4. Effects [+] Rack (All 14 Audio FX; Clicking FX Name Opens FairlightFxPluginModalDialog!)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(3.dp))
                .background(ResolveColors.InputFieldBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Effects", fontSize = 8.sp, color = ResolveColors.FairlightFxAmber, fontWeight = FontWeight.SemiBold)
                Box {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add Insert FX",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(13.dp).clickable { fxMenuOpen = true }
                    )
                    DropdownMenu(
                        expanded = fxMenuOpen,
                        onDismissRequest = { fxMenuOpen = false },
                        containerColor = ResolveColors.PanelHeaderBg
                    ) {
                        FairlightDspEngine.FAIRLIGHT_FX_CATALOG.forEach { fxName ->
                            DropdownMenuItem(
                                text = { Text(fxName, fontSize = 10.sp, color = ResolveColors.TextPrimary) },
                                onClick = {
                                    if (strip.inserts.size < 6) {
                                        val fxId = "flfx_${UUID.randomUUID().toString().take(6)}"
                                        val fx = AppliedEffectInstance(
                                            id = fxId,
                                            effectId = fxName.lowercase(Locale.US).replace(" ", "_"),
                                            displayName = fxName,
                                            category = "Audio FX",
                                            enabled = true,
                                            parameters = FairlightDspEngine.defaultParametersForFx(fxName)
                                        )
                                        mutateStrip(controller, strips, strip.id, "Added $fxName to ${strip.label}") {
                                            it.copy(inserts = it.inserts + fx)
                                        }
                                        controller.updateUi { it.copy(activeFairlightFxModalKey = "${strip.id}::$fxId") }
                                    }
                                    fxMenuOpen = false
                                }
                            )
                        }
                    }
                }
            }
            strip.inserts.forEach { inst ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(2.dp))
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 3.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (inst.enabled) ResolveColors.FairlightFxAmber else ResolveColors.TextDisabled)
                            .clickable {
                                mutateStrip(controller, strips, strip.id) { s ->
                                    s.copy(inserts = s.inserts.map { if (it.id == inst.id) it.copy(enabled = !it.enabled) else it })
                                }
                            }
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = inst.displayName,
                        fontSize = 8.sp,
                        color = if (inst.enabled) ResolveColors.FairlightFxAmber else ResolveColors.TextDisabled,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                controller.updateUi { it.copy(activeFairlightFxModalKey = "${strip.id}::${inst.id}") }
                            }
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove FX",
                        tint = ResolveColors.TextMuted,
                        modifier = Modifier
                            .size(10.dp)
                            .clickable {
                                mutateStrip(controller, strips, strip.id) { s ->
                                    s.copy(inserts = s.inserts.filterNot { it.id == inst.id })
                                }
                            }
                    )
                }
            }
        }

        // 5. Aux Sends (`strip.auxSends` Pre/Post Fader Level to Aux/Submix Buses — with cycle protection!)
        if (!strip.isBus || !strip.busType.equals("Main", ignoreCase = true)) {
            val auxTargets = strips.filter {
                it.isBus &&
                    !it.busType.equals("Main", ignoreCase = true) &&
                    !it.label.equals("Bus 1", ignoreCase = true) &&
                    it.id != strip.id &&
                    !wouldCreateBusCycle(strips, strip.id, it.label)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.InputFieldBg)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Aux Sends", fontSize = 8.sp, color = ResolveColors.FairlightEqCyan, fontWeight = FontWeight.SemiBold)
                    Box {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add Aux Send",
                            tint = ResolveColors.TextSecondary,
                            modifier = Modifier.size(13.dp).clickable {
                                if (auxTargets.isEmpty()) {
                                    // Auto-create a new Aux bus and route a send to it immediately!
                                    val nextAuxNum = strips.count { it.isBus && it.busType.equals("Aux", ignoreCase = true) } + 1
                                    val newBus = FairlightChannelStrip(
                                        id = "strip_aux_$nextAuxNum",
                                        targetTrackOrBusId = "aux$nextAuxNum",
                                        label = "Aux $nextAuxNum",
                                        isBus = true,
                                        busType = "Aux"
                                    )
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created ${newBus.label} & Send from ${strip.label}") { p ->
                                        val base = ensureChannelStripsForTracks(
                                            if (p.fairlightStrips.isEmpty()) strips else p.fairlightStrips,
                                            p.activeTimeline?.tracks ?: timeline.tracks
                                        ).toMutableList()
                                        val mainIdx = base.indexOfLast { it.isBus && it.busType == "Main" }.let { if (it >= 0) it else base.size }
                                        base.add(mainIdx, newBus)
                                        p.copy(
                                            fairlightStrips = base.map { s ->
                                                if (s.id == strip.id) s.copy(auxSends = s.auxSends + AuxSendSpec(busId = newBus.id, levelDb = -6f)) else s
                                            }
                                        )
                                    }
                                } else {
                                    sendMenuOpen = true
                                }
                            }
                        )
                        DropdownMenu(
                            expanded = sendMenuOpen,
                            onDismissRequest = { sendMenuOpen = false },
                            containerColor = ResolveColors.PanelHeaderBg
                        ) {
                            auxTargets.forEach { targetBus ->
                                DropdownMenuItem(
                                    text = { Text("Send -> ${targetBus.label}", fontSize = 10.sp, color = ResolveColors.TextPrimary) },
                                    onClick = {
                                        if (strip.auxSends.none { it.busId == targetBus.id }) {
                                            mutateStrip(controller, strips, strip.id, "Added Send -> ${targetBus.label}") {
                                                it.copy(auxSends = it.auxSends + AuxSendSpec(busId = targetBus.id, levelDb = -6f))
                                            }
                                        }
                                        sendMenuOpen = false
                                    }
                                )
                            }
                        }
                    }
                }
                strip.auxSends.forEachIndexed { sIdx, send ->
                    val targetLabel = strips.firstOrNull { it.id == send.busId }?.label ?: send.busId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(2.dp))
                            .background(ResolveColors.SubToolbarBg)
                            .pointerInput(Unit) {
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    val s = curStrip
                                    if (sIdx in s.auxSends.indices) {
                                        val curSend = s.auxSends[sIdx]
                                        val nextLvl = (curSend.levelDb + (drag.x / 80f) * 36f).coerceIn(-60f, 6f)
                                        mutateStrip(controller, curStrips, s.id) { st ->
                                            st.copy(auxSends = st.auxSends.mapIndexed { i, x -> if (i == sIdx) x.copy(levelDb = nextLvl) else x })
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 3.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (send.preFader) "PRE" else "PST",
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (send.preFader) ResolveColors.FairlightFxAmber else ResolveColors.FairlightEqCyan,
                            modifier = Modifier.clickable {
                                mutateStrip(controller, strips, strip.id) { st ->
                                    st.copy(auxSends = st.auxSends.mapIndexed { i, x -> if (i == sIdx) x.copy(preFader = !x.preFader) else x })
                                }
                            }
                        )
                        Text(
                            text = "$targetLabel ${"%+.0f".format(Locale.US, send.levelDb)}",
                            fontSize = 7.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextPrimary,
                            maxLines = 1
                        )
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remove Send",
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(9.dp).clickable {
                                mutateStrip(controller, strips, strip.id) { st ->
                                    st.copy(auxSends = st.auxSends.filterIndexed { i, _ -> i != sIdx })
                                }
                            }
                        )
                    }
                }
            }
        }

        // 6. Dynamics Thumbnail
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0xFF101315))
                .border(0.8.dp, if (strip.dynamics.enabled) ResolveColors.FairlightDynGreen else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                .clickable(onClick = onOpenDynamics)
                .padding(4.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Dynamics", fontSize = 8.sp, color = ResolveColors.FairlightDynGreen, fontWeight = FontWeight.SemiBold)
                if (safeGrDb >= 0.2f) {
                    Text("-${"%.1f".format(Locale.US, safeGrDb)}", fontSize = 7.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFFF9800))
                } else {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(if (strip.dynamics.enabled) ResolveColors.FairlightDynGreen else ResolveColors.TextDisabled))
                }
            }
            Canvas(modifier = Modifier.fillMaxWidth().height(30.dp)) {
                if (size.width <= 2f || size.height <= 2f) return@Canvas
                drawLine(Color(0xFF2A2E35), Offset(0f, size.height), Offset(size.width, 0f), 1f)
                val path = Path()
                val activeSettings = strip.dynamics.copy(enabled = true)
                for (i in 0..24) {
                    val inDb = -60f + (i / 24f) * 60f
                    val rawOut = FairlightDspEngine.computeDynamicsOutputDb(activeSettings, inDb)
                    val outDb = (rawOut.takeIf { it.isFinite() } ?: inDb).coerceIn(-60f, 6f)
                    val x = (i / 24f) * size.width
                    val y = size.height - ((outDb + 60f) / 60f).coerceIn(0f, 1f) * size.height
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, ResolveColors.FairlightDynGreen, style = Stroke(width = 1.7f))
            }
        }

        // 7. EQ 6-Band Thumbnail
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0xFF101318))
                .border(0.8.dp, if (strip.eqEnabled) ResolveColors.FairlightEqCyan else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                .clickable(onClick = onOpenEq)
                .padding(4.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("EQ (${strip.eqPersonality})", fontSize = 7.sp, color = ResolveColors.FairlightEqCyan, fontWeight = FontWeight.SemiBold)
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(if (strip.eqEnabled) ResolveColors.FairlightEqCyan else ResolveColors.TextDisabled))
            }
            Canvas(modifier = Modifier.fillMaxWidth().height(30.dp)) {
                if (size.width <= 2f || size.height <= 2f) return@Canvas
                drawLine(Color(0xFF282D38), Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), 1f)
                val path = Path()
                for (i in 0..32) {
                    val frac = i / 32f
                    val freq = 20f * (1000f.pow(frac))
                    val rawDb = if (strip.eqEnabled) {
                        FairlightDspEngine.computeEqCurveDb(strip.eqBands, freq, safeSampleRate, strip.eqPersonality)
                    } else 0f
                    val db = (rawDb.takeIf { it.isFinite() } ?: 0f).coerceIn(-20f, 20f)
                    val x = frac * size.width
                    val y = size.height * 0.5f - (db / 22f) * (size.height * 0.45f)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, ResolveColors.FairlightEqCyan, style = Stroke(width = 1.7f))
            }
        }

        // 8. 2D/3D Mini Panner (`pointerInput(Unit)` + `rememberUpdatedState` + `[3D]` Modal Trigger!)
        val safePanX = liveAuto.panX
        val safePanY = (strip.panY.takeIf { it.isFinite() } ?: 0f).coerceIn(-1f, 1f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0xFF121318))
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            mutateStripWithAutomation(
                                controller = controller,
                                state = curState,
                                timeline = curTimeline,
                                currentStrips = curStrips,
                                stripId = curStrip.id,
                                autoParam = "panX",
                                autoValue = 0f
                            ) { it.copy(panX = 0f, panY = 0f) }
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        if (change.position.x.isFinite() && change.position.y.isFinite() && size.width > 0 && size.height > 0) {
                            val nx = ((change.position.x / size.width.toFloat()) * 2f - 1f).coerceIn(-1f, 1f)
                            val ny = (1f - (change.position.y / size.height.toFloat()) * 2f).coerceIn(-1f, 1f)
                            mutateStripWithAutomation(
                                controller = controller,
                                state = curState,
                                timeline = curTimeline,
                                currentStrips = curStrips,
                                stripId = curStrip.id,
                                autoParam = "panX",
                                autoValue = nx
                            ) { it.copy(panX = nx, panY = ny) }
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.width <= 2f || size.height <= 2f) return@Canvas
                drawLine(Color(0xFF2B2E36), Offset(size.width * 0.5f, 0f), Offset(size.width * 0.5f, size.height), 1f)
                drawLine(Color(0xFF2B2E36), Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), 1f)
                val px = ((safePanX + 1f) * 0.5f) * size.width
                val py = ((1f - safePanY) * 0.5f) * size.height
                drawCircle(ResolveColors.FairlightEqCyan, radius = 4.dp.toPx(), center = Offset(px, py))
            }
            Text(
                text = "Pan %.0f".format(Locale.US, safePanX * 100f),
                fontSize = 7.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextMuted,
                modifier = Modifier.align(Alignment.TopStart).padding(2.dp)
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (strip.binauralMonitoring) ResolveColors.CoralRed else Color(0x991E222B))
                    .clickable {
                        controller.updateUi { it.copy(activeFairlightPannerStripId = strip.id) }
                    }
                    .padding(horizontal = 3.dp, vertical = 1.dp)
            ) {
                Text("3D", fontSize = 7.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }

        // 9. Bus Destination Routing Pill + VCA Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color(0xFF0A2A36))
                        .border(0.8.dp, ResolveColors.FairlightEqCyan, RoundedCornerShape(9.dp))
                        .clickable(enabled = !strip.isBus || strip.busType != "Main") { destMenuOpen = true },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (strip.isBus && strip.busType == "Main") "Main Out" else strip.busDestination,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.FairlightEqCyan,
                        maxLines = 1
                    )
                }
                DropdownMenu(
                    expanded = destMenuOpen,
                    onDismissRequest = { destMenuOpen = false },
                    containerColor = ResolveColors.PanelHeaderBg
                ) {
                    val busChoices = listOf("Bus 1") +
                        strips.filter {
                            it.isBus &&
                                it.id != strip.id &&
                                !it.busType.equals("Main", ignoreCase = true) &&
                                !it.label.equals("Bus 1", ignoreCase = true) &&
                                !wouldCreateBusCycle(strips, strip.id, it.label)
                        }.map { it.label } +
                        listOf("No Output")
                    busChoices.distinct().forEach { dest ->
                        DropdownMenuItem(
                            text = { Text("Out -> $dest", fontSize = 10.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                mutateStrip(controller, strips, strip.id, "Routed ${strip.label} -> $dest") {
                                    it.copy(busDestination = dest)
                                }
                                destMenuOpen = false
                            }
                        )
                    }
                }
            }
            if (project.vcaGroups.isNotEmpty() && (!strip.isBus || !strip.busType.equals("Main", ignoreCase = true))) {
                val assignedVca = project.vcaGroups.firstOrNull { it.id == strip.vcaGroupId }
                Box {
                    SmallTrackStateButton(
                        text = assignedVca?.name?.replace(" ", "") ?: "VCA",
                        active = assignedVca != null,
                        activeBg = ResolveColors.CoralRed,
                        onClick = { vcaMenuOpen = true }
                    )
                    DropdownMenu(
                        expanded = vcaMenuOpen,
                        onDismissRequest = { vcaMenuOpen = false },
                        containerColor = ResolveColors.PanelHeaderBg
                    ) {
                        DropdownMenuItem(
                            text = { Text("No VCA", fontSize = 10.sp, color = ResolveColors.TextMuted) },
                            onClick = {
                                mutateStrip(controller, strips, strip.id) { it.copy(vcaGroupId = null) }
                                vcaMenuOpen = false
                            }
                        )
                        project.vcaGroups.forEach { vca ->
                            DropdownMenuItem(
                                text = { Text(vca.name, fontSize = 10.sp, color = ResolveColors.TextPrimary) },
                                onClick = {
                                    mutateStrip(controller, strips, strip.id, "Assigned ${strip.label} -> ${vca.name}") {
                                        it.copy(vcaGroupId = vca.id)
                                    }
                                    vcaMenuOpen = false
                                }
                            )
                        }
                    }
                }
            }
        }

        // 10. R / S / Solo-Safe / M Row (supports both Audio Track strips and Submix/Aux/Main Bus strips!)
        val effectiveSolo = if (strip.isBus) strip.isSolo else (track?.isSolo == true || strip.isSolo)
        val effectiveSoloSafe = if (strip.isBus) strip.isSoloSafe else (track?.isSoloSafe == true || strip.isSoloSafe)
        val baseMuted = if (strip.isBus) strip.isMuted else (track?.isMuted == true || strip.isMuted)
        val effectiveMuted = liveAuto.autoMute ?: baseMuted
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SmallTrackStateButton(
                text = "R",
                active = track?.isRecordArmed == true,
                activeBg = ResolveColors.FairlightMuteRed,
                onClick = {
                    if (track != null) {
                        mutateTimeline(controller) { tl ->
                            tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(isRecordArmed = !it.isRecordArmed) else it })
                        }
                    }
                }
            )
            SmallTrackStateButton(
                text = "S",
                active = effectiveSolo || effectiveSoloSafe,
                activeBg = if (effectiveSoloSafe && !effectiveSolo) ResolveColors.FairlightSoloSafeBlue else ResolveColors.FairlightSoloYellow,
                activeTextColor = if (effectiveSoloSafe && !effectiveSolo) Color.White else Color.Black,
                onClick = {
                    if (strip.isBus) {
                        mutateStrip(controller, strips, strip.id, "${if (!strip.isSolo) "Soloed" else "Unsoloed"} '${strip.label}'") {
                            it.copy(isSolo = !it.isSolo)
                        }
                    } else if (track != null) {
                        toggleTrackMuteOrSoloLinked(controller, curProject, track, toggleSolo = true)
                    } else {
                        mutateStrip(controller, strips, strip.id) { it.copy(isSolo = !it.isSolo) }
                    }
                }
            )
            SmallTrackStateButton(
                text = "SS",
                active = effectiveSoloSafe,
                activeBg = ResolveColors.FairlightSoloSafeBlue,
                onClick = {
                    if (strip.isBus) {
                        mutateStrip(controller, strips, strip.id, "${if (!strip.isSoloSafe) "Enabled" else "Disabled"} Solo Safe on '${strip.label}'") {
                            it.copy(isSoloSafe = !it.isSoloSafe)
                        }
                    } else if (track != null) {
                        val nextSs = !effectiveSoloSafe
                        controller.mutateProject(domain = UndoStackDomain.TIMELINE_EDITORIAL, bannerMessage = null) { proj ->
                            val activeId = proj.activeTimeline?.id
                            val nextTimelines = proj.timelines.map { tl ->
                                if (tl.id != activeId) tl
                                else tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(isSoloSafe = nextSs) else it })
                            }
                            val activeTracks = nextTimelines.firstOrNull { it.id == activeId }?.tracks ?: timeline.tracks
                            val baseStrips = ensureChannelStripsForTracks(proj.fairlightStrips, activeTracks)
                            proj.copy(
                                timelines = nextTimelines,
                                fairlightStrips = baseStrips.map {
                                    if (it.id == strip.id) it.copy(isSoloSafe = nextSs) else it
                                }
                            )
                        }
                    } else {
                        mutateStrip(controller, strips, strip.id) { it.copy(isSoloSafe = !it.isSoloSafe) }
                    }
                }
            )
            SmallTrackStateButton(
                text = "M",
                active = effectiveMuted,
                activeBg = ResolveColors.FairlightMuteRed,
                onClick = {
                    val nextMute = !effectiveMuted
                    val writeAuto = curState.fairlightAutomationEnabled && (
                        curState.fairlightAutomationMode.equals("Touch", ignoreCase = true) ||
                            curState.fairlightAutomationMode.equals("Latch", ignoreCase = true) ||
                            curState.fairlightAutomationMode.equals("Trim", ignoreCase = true)
                        )
                    if (writeAuto) {
                        mutateStripWithAutomation(
                            controller = controller,
                            state = curState,
                            timeline = curTimeline,
                            currentStrips = curStrips,
                            stripId = curStrip.id,
                            autoParam = "mute",
                            autoValue = if (nextMute) 1f else 0f
                        ) { it.copy(isMuted = nextMute) }
                    } else if (strip.isBus) {
                        mutateStrip(controller, strips, strip.id, "${if (nextMute) "Muted" else "Unmuted"} '${strip.label}'") {
                            it.copy(isMuted = nextMute)
                        }
                    } else if (track != null) {
                        toggleTrackMuteOrSoloLinked(controller, curProject, track, toggleSolo = false)
                    } else {
                        mutateStrip(controller, strips, strip.id) { it.copy(isMuted = nextMute) }
                    }
                }
            )
        }

        // Numeric dB Readout (Motorized in Read / Trim / Touch / Latch Automation!)
        val safeFaderDb = liveAuto.faderDb
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(ResolveColors.InputFieldBg)
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                .clickable {
                    mutateStripWithAutomation(
                        controller = controller,
                        state = curState,
                        timeline = curTimeline,
                        currentStrips = curStrips,
                        stripId = curStrip.id,
                        autoParam = "faderDb",
                        autoValue = 0f,
                        faderDeltaDb = -curStrip.faderDb
                    ) { it.copy(faderDb = 0f) }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (safeFaderDb <= -95f) "-inf dB" else "%+.1f dB".format(Locale.US, safeFaderDb),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextPrimary
            )
        }

        // 11. Motorized dB Fader (-100..+10 dB) + Dual Stereo Meters + Downward Orange/Red GR Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(128.dp)
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                mutateStripWithAutomation(
                                    controller = controller,
                                    state = curState,
                                    timeline = curTimeline,
                                    currentStrips = curStrips,
                                    stripId = curStrip.id,
                                    autoParam = "faderDb",
                                    autoValue = 0f,
                                    faderDeltaDb = -curStrip.faderDb
                                ) { it.copy(faderDb = 0f) }
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            if (change.position.y.isFinite() && size.height > 0) {
                                val norm = (1f - (change.position.y / size.height.toFloat())).coerceIn(0f, 1f)
                                val db = (-100f + norm * 110f).coerceIn(-100f, 10f)
                                val prevDb = curStrip.faderDb
                                mutateStripWithAutomation(
                                    controller = controller,
                                    state = curState,
                                    timeline = curTimeline,
                                    currentStrips = curStrips,
                                    stripId = curStrip.id,
                                    autoParam = "faderDb",
                                    autoValue = db,
                                    faderDeltaDb = db - prevDb
                                ) { it.copy(faderDb = db) }
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val capW = 24.dp.toPx()
                    val capH = 12.dp.toPx()
                    if (size.width <= 4f || size.height <= capH + 2f) return@Canvas
                    val cx = size.width * 0.5f
                    val padY = 6.dp.toPx().coerceAtMost(size.height * 0.25f)
                    drawLine(
                        color = Color(0xFF101114),
                        start = Offset(cx, padY),
                        end = Offset(cx, (size.height - padY).coerceAtLeast(padY)),
                        strokeWidth = 4.dp.toPx()
                    )
                    val unityY = size.height * (1f - (100f / 110f))
                    drawLine(ResolveColors.CoralRed, Offset(4f, unityY), Offset((size.width - 4f).coerceAtLeast(4f), unityY), strokeWidth = 1.2f)

                    val faderNorm = ((safeFaderDb + 100f) / 110f).coerceIn(0f, 1f)
                    val capY = (size.height - 8.dp.toPx()).coerceAtLeast(0f) * (1f - faderNorm) + 4.dp.toPx()
                    val maxCapTop = (size.height - capH).coerceAtLeast(0f)
                    val maxLineY = (size.height - 2f).coerceAtLeast(2f)
                    drawRect(
                        color = Color(0xFFD2D4DC),
                        topLeft = Offset((cx - capW / 2f).coerceAtLeast(0f), (capY - capH / 2f).coerceIn(0f, maxCapTop)),
                        size = Size(capW.coerceAtMost(size.width), capH)
                    )
                    drawLine(
                        color = Color.Black,
                        start = Offset((cx - capW / 2f + 2f).coerceAtLeast(0f), capY.coerceIn(2f, maxLineY)),
                        end = Offset((cx + capW / 2f - 2f).coerceAtMost(size.width), capY.coerceIn(2f, maxLineY)),
                        strokeWidth = 1.5f
                    )
                }
            }

            val (meterLeftDb, meterRightDb) = when {
                effectiveMuted -> -60f to -60f
                strip.isBus && strip.busType == "Main" -> {
                    val busPair = state.liveTrackPeaksDb[TimelineAudioMixer.busMeterKey(strip.id)]
                    if (busPair != null) {
                        (busPair.first.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f) to
                            (busPair.second.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                    } else {
                        val l = (state.liveAudioLeftDb.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                        val r = (state.liveAudioRightDb.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                        l to r
                    }
                }
                strip.isBus -> {
                    val busPair = state.liveTrackPeaksDb[TimelineAudioMixer.busMeterKey(strip.id)]
                    val l = (busPair?.first?.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                    val r = (busPair?.second?.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                    l to r
                }
                else -> {
                    val trackIdx = track?.index ?: strip.targetTrackOrBusId.removePrefix("a").toIntOrNull() ?: 1
                    val livePair = state.liveTrackPeaksDb[trackIdx]
                    val l = (livePair?.first?.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                    val r = (livePair?.second?.takeIf { it.isFinite() } ?: -60f).coerceIn(-60f, 6f)
                    l to r
                }
            }
            VerticalDbMeterBar(
                levelDb = meterLeftDb,
                secondChannelDb = meterRightDb,
                modifier = Modifier
                    .width(20.dp)
                    .fillMaxHeight()
            )

            // Downward Orange/Red Gain Reduction (`GR`) Bar
            Box(
                modifier = Modifier
                    .width(7.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(Color(0xFF0E1014))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(1.5.dp))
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
        }
        }

        val busAssignChoices = remember(strips, strip.id) {
            (listOf("Bus 1") +
                strips.filter {
                    it.isBus &&
                        it.id != strip.id &&
                        !it.busType.equals("Main", ignoreCase = true) &&
                        !it.label.equals("Bus 1", ignoreCase = true) &&
                        !wouldCreateBusCycle(strips, strip.id, it.label)
                }.map { it.label } +
                listOf("No Output")).distinct()
        }
        val canAssignBus = !strip.isBus || strip.busType != "Main"
        val clipboardStrip = state.clipboardFairlightStrip

        ResolveCursorContextMenu(
            expanded = stripContextMenuOpen,
            cursorOffsetPx = stripContextMenuOffset,
            onDismissRequest = { stripContextMenuOpen = false },
            items = listOf(
                ResolveContextMenuEntry(
                    label = "Reset Channel Strip",
                    isDividerAfter = true,
                    onClick = {
                        mutateStrip(controller, strips, strip.id, "Reset Channel Strip '${strip.label}'") { s ->
                            s.copy(
                                polarityInverted = false,
                                trimGainDb = 0f,
                                effectsMasterBypass = false,
                                inserts = emptyList(),
                                dynamics = FairlightDynamicsSettings(
                                    enabled = false,
                                    gateEnabled = false,
                                    compressorEnabled = false,
                                    limiterEnabled = false,
                                    makeUpGainDb = 0f
                                ),
                                eqEnabled = true,
                                eqPersonality = "Earth",
                                eqBands = FairlightChannelStrip.defaultSixBands(),
                                panX = 0f,
                                panY = 0f,
                                panZ = 0f,
                                spread = 0f,
                                divergence = 0f,
                                lfeLevelDb = -100f,
                                faderDb = 0f
                            )
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Copy Strip Settings",
                    onClick = {
                        controller.updateUi {
                            it.copy(
                                clipboardFairlightStrip = strip,
                                statusBannerMessage = "Copied Strip Settings from '${strip.label}'"
                            )
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Paste Strip Settings",
                    enabled = clipboardStrip != null,
                    isDividerAfter = true,
                    onClick = {
                        val src = state.clipboardFairlightStrip ?: return@ResolveContextMenuEntry
                        mutateStrip(
                            controller = controller,
                            currentStrips = strips,
                            stripId = strip.id,
                            bannerMessage = "Pasted Strip Settings onto '${strip.label}'"
                        ) { s ->
                            s.copy(
                                polarityInverted = src.polarityInverted,
                                trimGainDb = src.trimGainDb,
                                effectsMasterBypass = src.effectsMasterBypass,
                                effectsOrder = src.effectsOrder,
                                inserts = src.inserts.map { fx ->
                                    fx.copy(id = "flfx_${UUID.randomUUID().toString().take(6)}")
                                },
                                dynamics = src.dynamics,
                                eqEnabled = src.eqEnabled,
                                eqPersonality = src.eqPersonality,
                                eqBands = src.eqBands,
                                panX = src.panX,
                                panY = src.panY,
                                panZ = src.panZ,
                                spread = src.spread,
                                divergence = src.divergence,
                                lfeLevelDb = src.lfeLevelDb,
                                binauralMonitoring = src.binauralMonitoring,
                                faderDb = src.faderDb
                            )
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Bus Assign",
                    enabled = canAssignBus,
                    children = busAssignChoices.map { destBus ->
                        ResolveContextMenuEntry(
                            label = destBus,
                            isChecked = canAssignBus && strip.busDestination == destBus,
                            onClick = {
                                mutateStrip(controller, strips, strip.id, "Routed '${strip.label}' -> $destBus") {
                                    it.copy(busDestination = destBus)
                                }
                            }
                        )
                    }
                ),
                ResolveContextMenuEntry(
                    label = "VCA Assign",
                    enabled = !strip.isBus || !strip.busType.equals("Main", ignoreCase = true),
                    isDividerAfter = true,
                    children = listOf(
                        ResolveContextMenuEntry(
                            label = "None",
                            isChecked = strip.vcaGroupId == null,
                            onClick = {
                                mutateStrip(controller, strips, strip.id, "Cleared VCA on '${strip.label}'") {
                                    it.copy(vcaGroupId = null)
                                }
                            }
                        )
                    ) + project.vcaGroups.map { vca ->
                        ResolveContextMenuEntry(
                            label = vca.name,
                            isChecked = strip.vcaGroupId == vca.id,
                            onClick = {
                                mutateStrip(controller, strips, strip.id, "Assigned '${strip.label}' -> ${vca.name}") {
                                    it.copy(vcaGroupId = vca.id)
                                }
                            }
                        )
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Open 6-Band EQ...",
                    onClick = onOpenEq
                ),
                ResolveContextMenuEntry(
                    label = "Open Dynamics...",
                    onClick = onOpenDynamics
                ),
                ResolveContextMenuEntry(
                    label = "Open 3D Panner...",
                    onClick = {
                        controller.updateUi { it.copy(activeFairlightPannerStripId = strip.id) }
                    }
                )
            )
        )
    }
}

internal fun Alignment.Companion.CenterBetween(): Alignment = Alignment.CenterStart
