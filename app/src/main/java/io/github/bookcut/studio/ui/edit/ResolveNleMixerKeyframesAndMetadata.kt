/**
 * BookCut Studio — Compact Audio Mixer, Docked Keyframe Curve Editor & Metadata Panel
 * (`ResolveNleMixerKeyframesAndMetadata.kt`).
 *
 * Houses three shared dockable utility panels used across the Edit Page and Cut Page:
 * - [ResolveCompactAudioMixer] & [CompactMixerStripColumn]: Multi-strip channel console (`A1..An` + `Bus 1`)
 *   with `FX`/`DY`/`EQ` status pills, stereo panner puck, Solo/Mute toggles, vertical dB fader, and real-time
 *   stereo dBFS peak meters.
 * - [ResolveDockedKeyframesPanel]: Interactive parameter curve graph (`Opacity`, `Zoom X/Y`, `Position X/Y`,
 *   `Rotation`, `Crop`, `Volume dB`) with `Linear` / `Smooth` / `Hold` interpolation modes.
 * - [ResolveCompactMetadataPanel]: Quick-access clip & media metadata card with editable `Scene`, `Shot`,
 *   `Take`, and `Angle` production fields.
 *
 * 【日本語概要】
 * BookCut Studio — コンパクトオーディオミキサー・ドック型キーフレームカーブエディタ＆メタデータパネル
 * (`ResolveNleMixerKeyframesAndMetadata.kt`)。
 * エディットページおよびカットページで共有される3種のドックパネルを実装します：
 * - [ResolveCompactAudioMixer] / [CompactMixerStripColumn]：`A1..An` トラックおよび `Bus 1` マスターの縦フェーダー、
 *   `FX`/`DY`/`EQ` インジケータ、パン操作、ソロ／ミュート、リアルタイムステレオdBFSピークメーター。
 * - [ResolveDockedKeyframesPanel]：映像・音声パラメータのキーフレーム追加・削除およびリニア／スムーズ／ホールド補間カーブ編集パネル。
 * - [ResolveCompactMetadataPanel]：選択クリップ／メディアの技術情報表示および `Scene`・`Shot`・`Take`・`Angle` 編集パネル。
 */

package io.github.bookcut.studio.ui.edit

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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Compact Audio Mixer dock (`A1..An` + `Bus 1` faders, `FX DY EQ` badges, pan puck, `S`/`M`, and live real-audio dBFS meters).
 *
 * 【日本語】`A1..An` 各音声トラックと `Bus 1` マスターのフェーダー、`FX/DY/EQ` バッジ、パン、ソロ／ミュート、リアルタイムdBFSメーターを備えたコンパクトミキサー。
 */
@Composable
fun ResolveCompactAudioMixer(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val audioTracks = remember(timeline) {
        timeline?.tracks?.filter { it.type == TrackType.AUDIO }?.sortedBy { it.index }.orEmpty()
    }
    val dimOffset = if (state.editDimAudio) -20f else 0f

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(0.5.dp, ResolveColors.DockGutter)
    ) {
        ResolvePanelHeader(title = "Mixer")
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            audioTracks.forEach { track ->
                val stripId = "a${track.index}"
                val strip = project.fairlightStrips.firstOrNull { it.targetTrackOrBusId.equals(stripId, ignoreCase = true) }
                    ?: FairlightChannelStrip(id = "strip_$stripId", targetTrackOrBusId = stripId, label = track.name)

                val liveTrackPair = state.liveTrackPeaksDb[track.index]
                val rawL = liveTrackPair?.first?.takeIf { it.isFinite() } ?: -60f
                val rawR = liveTrackPair?.second?.takeIf { it.isFinite() } ?: -60f
                val meterL = if (track.isMuted || rawL <= -59.5f) -60f else (rawL + dimOffset).coerceIn(-60f, 0f)
                val meterR = if (track.isMuted || rawR <= -59.5f) -60f else (rawR + dimOffset).coerceIn(-60f, 0f)

                CompactMixerStripColumn(
                    shortCode = "A${track.index}",
                    title = track.name,
                    isBus = false,
                    faderDb = strip.faderDb,
                    panX = strip.panX,
                    isSolo = track.isSolo,
                    isMuted = track.isMuted,
                    fxOrder = strip.effectsOrder,
                    meterLeftDb = meterL,
                    meterRightDb = meterR,
                    onChangeFader = { newDb ->
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            val exists = proj.fairlightStrips.any { it.targetTrackOrBusId.equals(stripId, ignoreCase = true) }
                            val updatedStrips = if (exists) {
                                proj.fairlightStrips.map {
                                    if (it.targetTrackOrBusId.equals(stripId, ignoreCase = true)) it.copy(faderDb = newDb) else it
                                }
                            } else {
                                proj.fairlightStrips + strip.copy(faderDb = newDb)
                            }
                            proj.copy(fairlightStrips = updatedStrips)
                        }
                    },
                    onChangePan = { newPan ->
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            val exists = proj.fairlightStrips.any { it.targetTrackOrBusId.equals(stripId, ignoreCase = true) }
                            val updatedStrips = if (exists) {
                                proj.fairlightStrips.map {
                                    if (it.targetTrackOrBusId.equals(stripId, ignoreCase = true)) it.copy(panX = newPan) else it
                                }
                            } else {
                                proj.fairlightStrips + strip.copy(panX = newPan)
                            }
                            proj.copy(fairlightStrips = updatedStrips)
                        }
                    },
                    onToggleSolo = {
                        val tlId = timeline?.id ?: return@CompactMixerStripColumn
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != tlId) tl else tl.copy(
                                        tracks = tl.tracks.map { t -> if (t.id == track.id) t.copy(isSolo = !t.isSolo) else t }
                                    )
                                }
                            )
                        }
                    },
                    onToggleMute = {
                        val tlId = timeline?.id ?: return@CompactMixerStripColumn
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != tlId) tl else tl.copy(
                                        tracks = tl.tracks.map { t -> if (t.id == track.id) t.copy(isMuted = !t.isMuted) else t }
                                    )
                                }
                            )
                        }
                    },
                    onOpenFairlight = { controller.switchPage(ResolvePage.FAIRLIGHT) }
                )
            }

            // Master Bus 1 Strip (wired directly to live Master Stereo Peak telemetry!)
            val busStrip = project.fairlightStrips.firstOrNull { it.isBus || it.targetTrackOrBusId.equals("bus1", ignoreCase = true) }
                ?: FairlightChannelStrip(id = "strip_bus1", targetTrackOrBusId = "bus1", label = "Bus 1", isBus = true)
            val busMeterL = state.liveAudioLeftDb.takeIf { it.isFinite() }?.coerceIn(-60f, 0f) ?: -60f
            val busMeterR = state.liveAudioRightDb.takeIf { it.isFinite() }?.coerceIn(-60f, 0f) ?: -60f

            CompactMixerStripColumn(
                shortCode = "Bus1",
                title = "Bus 1",
                isBus = true,
                faderDb = busStrip.faderDb,
                panX = busStrip.panX,
                isSolo = false,
                isMuted = state.fairlightControlRoomMuted,
                fxOrder = busStrip.effectsOrder,
                meterLeftDb = busMeterL,
                meterRightDb = busMeterR,
                onChangeFader = { newDb ->
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                        val exists = proj.fairlightStrips.any { it.id == busStrip.id || it.isBus || it.targetTrackOrBusId.equals("bus1", ignoreCase = true) }
                        val nextStrips = if (exists) {
                            proj.fairlightStrips.map {
                                if (it.id == busStrip.id || it.isBus || it.targetTrackOrBusId.equals("bus1", ignoreCase = true)) {
                                    it.copy(faderDb = newDb)
                                } else it
                            }
                        } else {
                            proj.fairlightStrips + busStrip.copy(faderDb = newDb)
                        }
                        proj.copy(fairlightStrips = nextStrips)
                    }
                },
                onChangePan = { newPan ->
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                        val exists = proj.fairlightStrips.any { it.id == busStrip.id || it.isBus || it.targetTrackOrBusId.equals("bus1", ignoreCase = true) }
                        val nextStrips = if (exists) {
                            proj.fairlightStrips.map {
                                if (it.id == busStrip.id || it.isBus || it.targetTrackOrBusId.equals("bus1", ignoreCase = true)) {
                                    it.copy(panX = newPan)
                                } else it
                            }
                        } else {
                            proj.fairlightStrips + busStrip.copy(panX = newPan)
                        }
                        proj.copy(fairlightStrips = nextStrips)
                    }
                },
                onToggleSolo = {},
                onToggleMute = {
                    controller.updateUi { it.copy(fairlightControlRoomMuted = !it.fairlightControlRoomMuted) }
                },
                onOpenFairlight = { controller.switchPage(ResolvePage.FAIRLIGHT) }
            )
        }
    }
}

/**
 * Individual channel strip column inside [ResolveCompactAudioMixer] rendering insert badges, pan slider,
 * Solo/Mute buttons, vertical dB gain fader (click numeric readout to reset to `0.0 dB`), and stereo meter.
 *
 * 【日本語】コンパクトミキサー内の単一チャンネルストリップ列（インサートバッジ・パン・ソロ／ミュート・0dBリセット対応フェーダー・ステレオメーター）。
 */
@Composable
internal fun CompactMixerStripColumn(
    shortCode: String,
    title: String,
    isBus: Boolean,
    faderDb: Float,
    panX: Float,
    isSolo: Boolean,
    isMuted: Boolean,
    fxOrder: List<FairlightStageBlock>,
    meterLeftDb: Float,
    meterRightDb: Float,
    onChangeFader: (Float) -> Unit,
    onChangePan: (Float) -> Unit,
    onToggleSolo: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenFairlight: () -> Unit = {}
) {
    val safeFader = faderDb.takeIf { it.isFinite() }?.coerceIn(-60f, 10f) ?: 0f
    val safePan = panX.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    val curPan by rememberUpdatedState(safePan)
    val curOnChangePan by rememberUpdatedState(onChangePan)
    val curFader by rememberUpdatedState(safeFader)
    val curOnChangeFader by rememberUpdatedState(onChangeFader)
    var stripMenuOpen by remember { mutableStateOf(false) }
    var stripMenuCursorOffset by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .width(64.dp)
            .fillMaxHeight()
            .desktopContextMenu { offset ->
                stripMenuCursorOffset = offset
                stripMenuOpen = true
            }
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.SubToolbarBg, RoundedCornerShape(3.dp))
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = shortCode,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextPrimary
        )

        // FX DY EQ Signal-Flow Badges
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            fxOrder.forEach { stage ->
                val tint = when (stage) {
                    FairlightStageBlock.INSERT_FX -> ResolveColors.FairlightFxAmber
                    FairlightStageBlock.DYNAMICS -> ResolveColors.FairlightDynGreen
                    FairlightStageBlock.EQ -> ResolveColors.FairlightEqCyan
                }
                Text(
                    text = stage.shortCode,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = tint
                )
            }
        }

        // Miniature Interactive XY Pan Box (stable pointerInput(Unit) + rememberUpdatedState)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .background(ResolveColors.InputFieldBg, RoundedCornerShape(2.dp))
                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { curOnChangePan(0f) }
                    )
                }
                .pointerInput(Unit) {
                    var startPan = 0f
                    var accumDx = 0f
                    detectDragGestures(
                        onDragStart = {
                            startPan = curPan
                            accumDx = 0f
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (dragAmount.x.isFinite()) {
                                accumDx += dragAmount.x
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val delta = (accumDx / w) * 2f
                                curOnChangePan((startPan + delta).coerceIn(-1f, 1f))
                            }
                        }
                    )
                }
        ) {
            if (size.width <= 6f || size.height <= 4f) return@Canvas
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            drawLine(ResolveColors.SubtleBorder, Offset(cx, 0f), Offset(cx, size.height), 1f)
            drawLine(ResolveColors.SubtleBorder, Offset(0f, cy), Offset(size.width, cy), 1f)
            val maxPx = (size.width - 3f).coerceAtLeast(3f)
            val px = ((safePan + 1f) * 0.5f * size.width).coerceIn(3f, maxPx)
            drawCircle(ResolveColors.FairlightEqCyan, radius = 2.5f, center = Offset(px, cy))
        }

        // Strip Label Pill
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (isBus) ResolveColors.CoralRedDim else Color(0xFF3A3528), RoundedCornerShape(2.dp))
                .padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = title,
                fontSize = 9.sp,
                fontWeight = FontWeight.Medium,
                color = if (isBus) ResolveColors.CoralRed else Color(0xFFE5BA56),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // S / M Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            if (!isBus) {
                Box(
                    modifier = Modifier
                        .size(18.dp, 15.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (isSolo) ResolveColors.FairlightSoloYellow else ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                        .clickable(onClick = onToggleSolo),
                    contentAlignment = Alignment.Center
                ) {
                    Text("S", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = if (isSolo) Color.Black else ResolveColors.TextMuted)
                }
            }
            Box(
                modifier = Modifier
                    .size(18.dp, 15.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (isMuted) ResolveColors.FairlightMuteRed else ResolveColors.InputFieldBg)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                    .clickable(onClick = onToggleMute),
                contentAlignment = Alignment.Center
            ) {
                Text("M", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = if (isMuted) Color.White else ResolveColors.TextMuted)
            }
        }

        // Numeric dB value (click resets to 0.0 dB unity)
        Text(
            text = String.format(Locale.US, "%.1f", safeFader),
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            color = ResolveColors.TextSecondary,
            modifier = Modifier.clickable { curOnChangeFader(0f) }
        )

        // Vertical Motorized Fader + Stereo Meter side-by-side
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Canvas(
                modifier = Modifier
                    .width(18.dp)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = { curOnChangeFader(0f) }
                        )
                    }
                    .pointerInput(Unit) {
                        var startFader = 0f
                        var accumDy = 0f
                        detectDragGestures(
                            onDragStart = {
                                startFader = curFader
                                accumDy = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                if (dragAmount.y.isFinite()) {
                                    accumDy += dragAmount.y
                                    val h = size.height.coerceAtLeast(1).toFloat()
                                    val dbDelta = -(accumDy / h) * 70f
                                    curOnChangeFader((startFader + dbDelta).coerceIn(-60f, 10f))
                                }
                            }
                        )
                    }
            ) {
                if (size.width <= 4f || size.height <= 12f) return@Canvas
                val cx = size.width * 0.5f
                drawLine(Color(0xFF141518), Offset(cx, 4f), Offset(cx, size.height - 4f), 3f)
                val zeroY = size.height * (1f - (60f / 70f))
                drawLine(ResolveColors.SubtleBorder, Offset(2f, zeroY), Offset(size.width - 2f, zeroY), 1f)
                val norm = ((safeFader + 60f) / 70f).coerceIn(0f, 1f)
                val capY = (size.height - 6f) - norm * (size.height - 12f).coerceAtLeast(1f)
                drawRect(
                    color = Color(0xFFD0D2D8),
                    topLeft = Offset(2f, capY - 5f),
                    size = Size((size.width - 4f).coerceAtLeast(1f), 10f)
                )
                drawLine(Color.Black, Offset(3f, capY), Offset(size.width - 3f, capY), 1.5f)
            }

            ResolveStereoPeakMeter(
                leftDb = meterLeftDb,
                rightDb = meterRightDb,
                showScaleLabels = false,
                modifier = Modifier
                    .width(18.dp)
                    .fillMaxHeight()
            )
        }
    }

    ResolveCursorContextMenu(
        expanded = stripMenuOpen,
        cursorOffsetPx = stripMenuCursorOffset,
        onDismissRequest = { stripMenuOpen = false },
        items = listOf(
            ResolveContextMenuEntry(
                label = "Reset Fader (0.0 dB)",
                onClick = { curOnChangeFader(0f) }
            ),
            ResolveContextMenuEntry(
                label = "Reset Pan",
                isDividerAfter = true,
                onClick = { curOnChangePan(0f) }
            ),
            ResolveContextMenuEntry(
                label = "Mute",
                isChecked = isMuted,
                onClick = onToggleMute
            ),
            ResolveContextMenuEntry(
                label = "Solo",
                enabled = !isBus,
                isChecked = if (isBus) false else isSolo,
                isDividerAfter = true,
                onClick = onToggleSolo
            ),
            ResolveContextMenuEntry(
                label = "Open in Audio Page",
                onClick = onOpenFairlight
            )
        )
    )
    }
}

/**
 * Docked Keyframes & Curve Editor panel shared by Cut (`Keyframes` top-left drawer) and Edit (`Keyframes` toggle).
 * Uses canonical `TimelineFrameCompositor` / `TimelineAudioMixer` parameter keys (`opacity`, `zoomX`, `zoomY`,
 * `positionX`, `positionY`, `rotationAngle`, `audioVolumeDb`) so curves directly drive real-time video & audio!
 *
 * 【日本語】カットページおよびエディットページ共通のドック型キーフレーム＆カーブエディタ。変形・クロップ・不透明度・音量の補間カーブをリアルタイム映像／音声合成へ直接反映します。
 */
@Composable
fun ResolveDockedKeyframesPanel(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val tlW = (if (timeline?.useCustomSettings == true) timeline.customWidth else project.settings.timelineResolutionWidth).coerceAtLeast(16)
    val tlH = (if (timeline?.useCustomSettings == true) timeline.customHeight else project.settings.timelineResolutionHeight).coerceAtLeast(16)
    val curveSpecs = remember(tlW, tlH) { buildKeyframeCurveSpecs(tlW.toFloat(), tlH.toFloat()) }
    var activeSpecKey by remember { mutableStateOf(KEYFRAME_CURVE_SPECS.first().key) }
    val activeSpec = remember(curveSpecs, activeSpecKey) {
        curveSpecs.firstOrNull { it.key == activeSpecKey } ?: curveSpecs.first()
    }
    var activeInterp by remember { mutableStateOf("Smooth") }
    val interpModes = listOf("Linear", "Smooth", "StepIn", "StepOut")

    val baseSelectedClip = remember(timeline, state.selectedTimelineClipIds) {
        timeline?.clips?.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
            ?: timeline?.clips?.firstOrNull { it.id in state.selectedTimelineClipIds }
            ?: timeline?.clips?.firstOrNull { it.trackType == TrackType.VIDEO }
    }

    val targetClip: TimelineClip? = remember(timeline, baseSelectedClip, activeSpec) {
        if (baseSelectedClip == null) null
        else if (!activeSpec.isAudio || baseSelectedClip.trackType == TrackType.AUDIO) baseSelectedClip
        else baseSelectedClip.linkedClipId?.let { lid ->
            timeline?.clips?.firstOrNull { it.id == lid && it.trackType == TrackType.AUDIO }
        } ?: baseSelectedClip
    }

    fun readBaseRawValue(clip: TimelineClip, spec: CurveParamSpec): Float {
        val p = clip.properties
        return when (spec.key) {
            "opacity" -> p.opacity
            "zoomX" -> p.zoomX
            "zoomY" -> p.zoomY
            "positionX" -> p.positionX
            "positionY" -> p.positionY
            "rotationAngle" -> p.rotationAngle
            "anchorX" -> p.anchorX
            "anchorY" -> p.anchorY
            "pitch" -> p.pitch
            "yaw" -> p.yaw
            "cropLeft" -> p.cropLeft
            "cropRight" -> p.cropRight
            "cropTop" -> p.cropTop
            "cropBottom" -> p.cropBottom
            "audioVolumeDb" -> p.audioVolumeDb
            else -> 0f
        }
    }

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(0.5.dp, ResolveColors.DockGutter)
    ) {
        ResolvePanelHeader(
            title = "Keyframes & Curve Editor",
            subtitle = targetClip?.name ?: "No Clip",
            trailing = {
                if (targetClip != null && timeline != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ResolvePillButton(
                            text = "+ Keyframe",
                            height = 20.dp,
                            onClick = {
                                val maxDur = targetClip.durationFrames.coerceAtLeast(0L)
                                val relFrame = (timeline.playheadFrame - targetClip.recordStartFrame).coerceIn(0L, maxDur)
                                val curRaw = TimelineFrameCompositor.evaluateClipKeyframedValue(
                                    clip = targetClip,
                                    propKey = activeSpec.key,
                                    baseValue = readBaseRawValue(targetClip, activeSpec),
                                    timelineFrame = timeline.playheadFrame
                                )
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added ${activeSpec.label} keyframe") { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else tl.copy(
                                                clips = tl.clips.map { c ->
                                                    if (c.id != targetClip.id) c else {
                                                        val existing = c.keyframes[activeSpec.key].orEmpty()
                                                            .filterNot { it.frameOffset == relFrame }
                                                        val next = (existing + KeyframePoint(relFrame, curRaw, activeInterp))
                                                            .sortedBy { it.frameOffset }
                                                        c.copy(keyframes = c.keyframes + (activeSpec.key to next))
                                                    }
                                                }
                                            )
                                        }
                                    )
                                }
                            }
                        )
                        if (targetClip.keyframes[activeSpec.key]?.isNotEmpty() == true) {
                            ResolvePillButton(
                                text = "Clear",
                                height = 20.dp,
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared ${activeSpec.label} keyframes") { proj ->
                                        proj.copy(
                                            timelines = proj.timelines.map { tl ->
                                                if (tl.id != timeline.id) tl else tl.copy(
                                                    clips = tl.clips.map { c ->
                                                        if (c.id == targetClip.id) c.copy(keyframes = c.keyframes - activeSpec.key) else c
                                                    }
                                                )
                                            }
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            curveSpecs.forEach { spec ->
                val hasKfs = targetClip?.keyframes?.get(spec.key)?.isNotEmpty() == true
                SmallToggleChip(
                    label = if (hasKfs) "${spec.label} ◆" else spec.label,
                    active = activeSpec.key == spec.key,
                    onClick = { activeSpecKey = spec.key }
                )
            }
            Spacer(Modifier.width(12.dp))
            interpModes.forEach { m ->
                SmallToggleChip(label = m, active = activeInterp == m, onClick = { activeInterp = m })
            }
        }

        val clipDur = (targetClip?.durationFrames ?: 120L).coerceAtLeast(1L)
        val rawPoints = targetClip?.keyframes?.get(activeSpec.key).orEmpty()
        val displayPoints = remember(rawPoints, targetClip, activeSpec, activeInterp) {
            if (rawPoints.isNotEmpty()) {
                rawPoints.sortedBy { it.frameOffset }
            } else if (targetClip != null) {
                val baseRaw = readBaseRawValue(targetClip, activeSpec)
                listOf(
                    KeyframePoint(0L, baseRaw, activeInterp),
                    KeyframePoint(clipDur, baseRaw, activeInterp)
                )
            } else {
                emptyList()
            }
        }

        val curTargetClip by rememberUpdatedState(targetClip)
        val curTimeline by rememberUpdatedState(timeline)
        val curSpec by rememberUpdatedState(activeSpec)
        val curInterp by rememberUpdatedState(activeInterp)
        val curController by rememberUpdatedState(controller)

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(ResolveColors.ViewerSurround)
                .padding(12.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { tapPos ->
                            val c = curTargetClip ?: return@detectTapGestures
                            val tl = curTimeline ?: return@detectTapGestures
                            if (size.width <= 4 || size.height <= 4) return@detectTapGestures
                            val maxDur = c.durationFrames.coerceAtLeast(1L)
                            val nx = (tapPos.x / size.width.toFloat()).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return@detectTapGestures
                            val ny = (1f - (tapPos.y / size.height.toFloat())).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return@detectTapGestures
                            val frameOff = (nx * maxDur.toFloat()).roundToLong().coerceIn(0L, maxDur)
                            val newVal = curSpec.fromNormalized(ny)
                            val specKey = curSpec.key
                            val interp = curInterp
                            curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added ${curSpec.label} keyframe") { proj ->
                                proj.copy(
                                    timelines = proj.timelines.map { t ->
                                        if (t.id != tl.id) t else t.copy(
                                            clips = t.clips.map { cl ->
                                                if (cl.id != c.id) cl else {
                                                    val existing = cl.keyframes[specKey].orEmpty()
                                                        .filterNot { abs(it.frameOffset - frameOff) <= 1L }
                                                    val next = (existing + KeyframePoint(frameOff, newVal, interp))
                                                        .sortedBy { it.frameOffset }
                                                    cl.copy(keyframes = cl.keyframes + (specKey to next))
                                                }
                                            }
                                        )
                                    }
                                )
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    var dragKfFrameOffset: Long? = null
                    detectDragGestures(
                        onDragStart = { startPos ->
                            val c = curTargetClip ?: return@detectDragGestures
                            val existing = c.keyframes[curSpec.key].orEmpty()
                            if (existing.isEmpty() || size.width <= 4 || size.height <= 4) return@detectDragGestures
                            val dur = c.durationFrames.coerceAtLeast(1L).toFloat()
                            val hit = existing.minByOrNull { kp ->
                                val px = (kp.frameOffset.toFloat() / dur).coerceIn(0f, 1f) * size.width
                                val py = (1f - curSpec.toNormalized(kp.value)) * size.height
                                abs(px - startPos.x) + abs(py - startPos.y)
                            }
                            if (hit != null) {
                                val hx = (hit.frameOffset.toFloat() / dur).coerceIn(0f, 1f) * size.width
                                val hy = (1f - curSpec.toNormalized(hit.value)) * size.height
                                if (abs(hx - startPos.x) <= 24f && abs(hy - startPos.y) <= 24f) {
                                    dragKfFrameOffset = hit.frameOffset
                                }
                            }
                        },
                        onDrag = { change, _ ->
                            val oldOffset = dragKfFrameOffset ?: return@detectDragGestures
                            val c = curTargetClip ?: return@detectDragGestures
                            val tl = curTimeline ?: return@detectDragGestures
                            if (size.width <= 4 || size.height <= 4) return@detectDragGestures
                            change.consume()
                            val maxDur = c.durationFrames.coerceAtLeast(1L)
                            val nx = (change.position.x / size.width.toFloat()).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return@detectDragGestures
                            val ny = (1f - (change.position.y / size.height.toFloat())).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: return@detectDragGestures
                            val newOffset = (nx * maxDur.toFloat()).roundToLong().coerceIn(0L, maxDur)
                            val newVal = curSpec.fromNormalized(ny)
                            val specKey = curSpec.key
                            val interp = curInterp
                            dragKfFrameOffset = newOffset
                            curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                proj.copy(
                                    timelines = proj.timelines.map { t ->
                                        if (t.id != tl.id) t else t.copy(
                                            clips = t.clips.map { cl ->
                                                if (cl.id != c.id) cl else {
                                                    val list = cl.keyframes[specKey].orEmpty()
                                                        .filterNot { it.frameOffset == oldOffset || it.frameOffset == newOffset }
                                                    val next = (list + KeyframePoint(newOffset, newVal, interp)).sortedBy { it.frameOffset }
                                                    cl.copy(keyframes = cl.keyframes + (specKey to next))
                                                }
                                            }
                                        )
                                    }
                                )
                            }
                        },
                        onDragEnd = { dragKfFrameOffset = null },
                        onDragCancel = { dragKfFrameOffset = null }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas

            for (i in 1..3) {
                val gy = h * (i / 4f)
                drawLine(ResolveColors.SubtleBorder, Offset(0f, gy), Offset(w, gy), 0.8f)
            }

            if (displayPoints.isNotEmpty()) {
                val path = Path()
                displayPoints.forEachIndexed { idx, kp ->
                    val px = (kp.frameOffset.toFloat() / clipDur.toFloat()).coerceIn(0f, 1f) * w
                    val py = (1f - activeSpec.toNormalized(kp.value)) * h
                    if (idx == 0) {
                        path.moveTo(px, py)
                    } else {
                        val prev = displayPoints[idx - 1]
                        val prevX = (prev.frameOffset.toFloat() / clipDur.toFloat()).coerceIn(0f, 1f) * w
                        val prevY = (1f - activeSpec.toNormalized(prev.value)) * h
                        when (prev.interpolation) {
                            "StepIn" -> {
                                path.lineTo(prevX, py)
                                path.lineTo(px, py)
                            }
                            "StepOut" -> {
                                path.lineTo(px, prevY)
                                path.lineTo(px, py)
                            }
                            "Smooth" -> {
                                val midX = (prevX + px) * 0.5f
                                path.cubicTo(midX, prevY, midX, py, px, py)
                            }
                            else -> path.lineTo(px, py)
                        }
                    }
                }
                val curveAlpha = if (rawPoints.isNotEmpty()) 1f else 0.45f
                drawPath(path, ResolveColors.CoralRed.copy(alpha = curveAlpha), style = Stroke(width = 2f))
                if (rawPoints.isNotEmpty()) {
                    displayPoints.forEach { kp ->
                        val px = (kp.frameOffset.toFloat() / clipDur.toFloat()).coerceIn(0f, 1f) * w
                        val py = (1f - activeSpec.toNormalized(kp.value)) * h
                        drawCircle(Color.White, radius = 4.5f, center = Offset(px, py))
                        drawCircle(ResolveColors.CoralRed, radius = 2.5f, center = Offset(px, py))
                    }
                }
            }

            // Playhead vertical line across the curve canvas
            if (timeline != null && targetClip != null) {
                val rel = (timeline.playheadFrame - targetClip.recordStartFrame).toFloat() / clipDur.toFloat()
                if (rel in 0f..1f) {
                    val phX = rel * w
                    drawLine(
                        color = ResolveColors.CoralRed.copy(alpha = 0.75f),
                        start = Offset(phX, 0f),
                        end = Offset(phX, h),
                        strokeWidth = 1.2f
                    )
                }
            }
        }
    }
}

/**
 * Compact Metadata card for Edit Page's `Metadata` right-side toggle.
 *
 * 【日本語】エディットページ右ドックの「メタデータ」トグルで表示されるコンパクトクリップ／メディア情報＆撮影タグ編集パネル。
 */
@Composable
fun ResolveCompactMetadataPanel(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val project = state.activeProject
    val item = remember(project.mediaPool, state.selectedMediaPoolItemIds, state.sourceViewerMediaId) {
        project.mediaPool.firstOrNull { it.id in state.selectedMediaPoolItemIds }
            ?: project.mediaPool.firstOrNull { it.id == state.sourceViewerMediaId }
            ?: project.mediaPool.firstOrNull()
    }

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(0.5.dp, ResolveColors.DockGutter)
    ) {
        ResolvePanelHeader(title = "Metadata", subtitle = "Clip Details")
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        if (item == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No Clip Selected", fontSize = 11.sp, color = ResolveColors.TextMuted)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(item.name, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                MetadataKvLine("Type", item.type.label)
                MetadataKvLine("Resolution", "${item.width} x ${item.height}")
                MetadataKvLine("FPS", "${item.fps}")
                MetadataKvLine("Codec", item.videoCodec)
                MetadataKvLine("Bit Depth", "${item.bitDepth}-bit")
                MetadataKvLine("Start TC", item.startTc)
                Spacer(Modifier.height(4.dp))
                Text("Reel Name", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                ResolveTextField(
                    value = item.reelName,
                    onValueChange = { reel ->
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            proj.copy(mediaPool = proj.mediaPool.map { if (it.id == item.id) it.copy(reelName = reel) else it })
                        }
                    },
                    placeholder = "CAM_A_001",
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Scene", fontSize = 9.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(
                            value = item.scene,
                            onValueChange = { v ->
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(mediaPool = proj.mediaPool.map { if (it.id == item.id) it.copy(scene = v) else it })
                                }
                            },
                            placeholder = "12A",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Take", fontSize = 9.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(
                            value = item.take,
                            onValueChange = { v ->
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(mediaPool = proj.mediaPool.map { if (it.id == item.id) it.copy(take = v) else it })
                                }
                            },
                            placeholder = "01",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
