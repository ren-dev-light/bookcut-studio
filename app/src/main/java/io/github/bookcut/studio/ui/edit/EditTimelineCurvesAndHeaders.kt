/**
 * BookCut Studio — Retime Controls Strip, Inline Keyframe/Speed Curve Drawer, Track Headers & Rubber-Band Math
 * (`EditTimelineCurvesAndHeaders.kt`).
 *
 * Houses four tightly-related timeline lane chrome & curve subsystems:
 * - [EditRetimeControlsStrip]: Above-clip variable-speed segment controls (`Ctrl+R`), speed presets,
 *   Freeze Frame, Reverse Segment, and Add Speed Point.
 * - [EditInlineClipCurveDrawer]: Expandable `[∿]` under-clip curve editor supporting Transform/Crop/Opacity
 *   parameter curves AND variable `Retime Speed %` graphs with `Linear` / `Smooth` / `Hold` interpolation.
 * - [EditTrackHeaderCell] & [TrackAddMiniButton]: `196.dp` track header controls with Track Color bar,
 *   Source Patch (`[V1]`, `[A1]`), Destination Auto-Select (`[<>]`), Track Visibility/Enable, Sync Lock (`⇄`),
 *   Track Lock, Solo (`S`), Mute (`M`), inline track rename, and right-click track management menu.
 * - [ClipRubberBandSpec] & envelope math: Coordinate mapping and piecewise linear keyframe evaluation for
 *   on-clip Audio Volume (`-60..+12 dB`) and Video Opacity (`0..100%`) rubber-band lines.
 *
 * 【日本語概要】
 * BookCut Studio — リタイム制御ストリップ・インラインキーフレーム／速度カーブドロワー・トラックヘッダー＆ラバーバンド演算
 * (`EditTimelineCurvesAndHeaders.kt`)。
 * - [EditRetimeControlsStrip]：クリップ上部の可変速リタイム制御バー (`Ctrl+R`)、速度プリセット、フリーズフレーム、逆再生、速度ポイント追加。
 * - [EditInlineClipCurveDrawer]：クリップ直下に展開する `[∿]` インラインカーブエディタ（変形／不透明度キーフレーム曲線およびリタイム速度曲線、リニア／スムーズ／ホールド補間対応）。
 * - [EditTrackHeaderCell]：トラックカラー、ソースパッチ (`[V1]`/`[A1]`)、オートセレクト (`[<>]`)、表示有効化、シンクロック (`⇄`)、トラックロック、ソロ／ミュートを備えた196dpトラックヘッダー。
 * - [ClipRubberBandSpec]：クリップ上の音声ボリューム (`-60..+12 dB`) および映像不透明度 (`0..100%`) ラバーバンド座標変換・補間演算。
 */

package io.github.bookcut.studio.ui.edit

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TimelinePointerZoneKind
import io.github.bookcut.studio.engine.nle.TrackHoverHitResult
import io.github.bookcut.studio.engine.nle.TrimOperation
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import io.github.bookcut.studio.ui.viewer.ViewerTrimHudInfo
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Interactive retime control strip rendered above a selected clip when `showRetimeControls` (`Ctrl+R`) is active,
 * allowing per-segment speed percentage changes, Freeze Frame insertion, segment reversal, and reset.
 *
 * 【日本語】リタイム制御 (`Ctrl+R`) 有効時に選択クリップ上部へ表示される可変速セグメント操作ストリップ。
 */
@Composable
internal fun EditRetimeControlsStrip(
    clip: TimelineClip,
    timeline: TimelineModel,
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val sortedSpeedPts = remember(clip.speedPoints) {
        clip.speedPoints.filter { it.timelineOffsetFrames > 0L }.sortedBy { it.timelineOffsetFrames }
    }
    val segCount = sortedSpeedPts.size + 1
    var selectedSegIdx by remember(clip.id, sortedSpeedPts.size) {
        mutableIntStateOf(TimelineEditEngine.activeSpeedSegmentIndexAtFrame(clip, timeline.playheadFrame))
    }
    LaunchedEffect(clip.id, clip.recordStartFrame, clip.durationFrames, clip.speedPoints, timeline.playheadFrame) {
        if (timeline.playheadFrame in clip.recordStartFrame..clip.recordEndFrame) {
            selectedSegIdx = TimelineEditEngine.activeSpeedSegmentIndexAtFrame(clip, timeline.playheadFrame)
        }
    }
    val safeSelectedSeg = selectedSegIdx.coerceIn(0, sortedSpeedPts.size)
    val effectiveRetimeLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .background(Color(0xFF1E242E))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = "Retime (${clip.name}: ${clip.properties.speedPercent.roundToInt()}%${if (clip.properties.reverseSpeed) " REV" else ""})",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF5FC9F8)
        )
        if (segCount > 1) {
            for (sIdx in 0 until segCount) {
                val segSpd = if (sIdx == 0) {
                    clip.properties.speedPercent
                } else {
                    sortedSpeedPts.getOrNull(sIdx - 1)?.speedPercent ?: clip.properties.speedPercent
                }
                val isSegSelected = safeSelectedSeg == sIdx
                Box(
                    modifier = Modifier
                        .height(22.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (isSegSelected) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                        .border(
                            0.5.dp,
                            if (isSegSelected) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                            RoundedCornerShape(3.dp)
                        )
                        .clickable { selectedSegIdx = sIdx }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Seg ${sIdx + 1}: ${segSpd.roundToInt()}%",
                        fontSize = 9.5.sp,
                        fontWeight = if (isSegSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSegSelected) ResolveColors.CoralRed else ResolveColors.TextPrimary
                    )
                }
            }
        }
        listOf(25f, 50f, 100f, 200f, 400f, 800f).forEach { spd ->
            EditActionPill("${spd.roundToInt()}%") {
                val targetSeg = selectedSegIdx.coerceIn(0, clip.speedPoints.size)
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Retime ${spd.roundToInt()}%") { p ->
                    p.copy(timelines = p.timelines.map { tl ->
                        if (tl.id != timeline.id) tl else {
                            val liveC = tl.clips.firstOrNull { it.id == clip.id }
                            if (liveC != null && liveC.speedPoints.isNotEmpty()) {
                                TimelineEditEngine.retimeSpeedSegment(
                                    timeline = tl,
                                    clipId = clip.id,
                                    segmentIndex = targetSeg.coerceIn(0, liveC.speedPoints.size),
                                    newSpeedPercent = spd,
                                    rippleTimeline = (state.currentPage == ResolvePage.CUT && state.cutRippleOn) || state.editToolMode == EditToolMode.TRIM,
                                    retimeLinked = effectiveRetimeLinked
                                )
                            } else {
                                TimelineEditEngine.retimeClip(
                                    timeline = tl,
                                    clipId = clip.id,
                                    newSpeedPercent = spd,
                                    rippleTimeline = (state.currentPage == ResolvePage.CUT && state.cutRippleOn) || state.editToolMode == EditToolMode.TRIM,
                                    retimeLinked = effectiveRetimeLinked
                                )
                            }
                        }
                    })
                }
            }
        }
        EditActionPill(if (clip.properties.reverseSpeed) "Forward" else "Reverse") {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled Reverse Segment") { p ->
                p.copy(timelines = p.timelines.map { tl ->
                    if (tl.id != timeline.id) tl else TimelineEditEngine.retimeClip(
                        timeline = tl,
                        clipId = clip.id,
                        newSpeedPercent = clip.properties.speedPercent,
                        reverseSpeed = !clip.properties.reverseSpeed,
                        retimeLinked = effectiveRetimeLinked
                    )
                })
            }
        }
        EditActionPill("+ Speed Point") {
            val relOff = (timeline.playheadFrame - clip.recordStartFrame)
                .coerceIn(1L, (clip.durationFrames - 1L).coerceAtLeast(1L))
            val sampledSpeed = TimelineEditEngine.activeSegmentSpeedAtFrame(clip, timeline.playheadFrame)
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Speed Point") { p ->
                p.copy(timelines = p.timelines.map { tl ->
                    if (tl.id != timeline.id) tl else TimelineEditEngine.addOrUpdateSpeedPoint(
                        timeline = tl,
                        clipId = clip.id,
                        timelineOffsetFrames = relOff,
                        speedPercent = sampledSpeed
                    )
                })
            }
        }
        if (clip.speedPoints.isNotEmpty()) {
            EditActionPill("- Speed Point") {
                val removeIdx = (safeSelectedSeg - 1).coerceIn(0, clip.speedPoints.lastIndex)
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Removed Speed Point") { p ->
                    p.copy(timelines = p.timelines.map { tl ->
                        if (tl.id != timeline.id) tl else TimelineEditEngine.removeSpeedPoint(
                            timeline = tl,
                            clipId = clip.id,
                            speedPointIndex = removeIdx,
                            rippleTimeline = (state.currentPage == ResolvePage.CUT && state.cutRippleOn) || state.editToolMode == EditToolMode.TRIM,
                            retimeLinked = effectiveRetimeLinked
                        )
                    })
                }
            }
            val allSmooth = clip.speedPoints.all { it.smoothRamp }
            Box(
                modifier = Modifier
                    .height(22.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (allSmooth) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                    .border(
                        0.5.dp,
                        if (allSmooth) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                        RoundedCornerShape(3.dp)
                    )
                    .clickable {
                        val nextSmooth = !allSmooth
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, if (nextSmooth) "Smooth Speed Ramp" else "Linear Speed Ramp") { p ->
                            p.copy(timelines = p.timelines.map { tl ->
                                if (tl.id != timeline.id) tl else {
                                    val liveTarget = tl.clips.firstOrNull { it.id == clip.id } ?: return@map tl
                                    val origSpan = liveTarget.integrateSpeedOffsetFrames(liveTarget.durationFrames.toDouble()).coerceAtLeast(1.0)
                                    val toggledPts = liveTarget.speedPoints.map { it.copy(smoothRamp = nextSmooth) }
                                    val nextDur = if (toggledPts.isNotEmpty() && liveTarget.properties.speedPercent > 0.001f) {
                                        val tmp = liveTarget.copy(speedPoints = toggledPts)
                                        val lastPt = toggledPts.last()
                                        val srcBefore = tmp.integrateSpeedOffsetFrames(lastPt.timelineOffsetFrames.toDouble())
                                        val remSrc = (origSpan - srcBefore).coerceAtLeast(1.0)
                                        val tailFactor = ((lastPt.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceAtLeast(5f) / 100.0)
                                        (lastPt.timelineOffsetFrames + (remSrc / tailFactor).roundToLong()).coerceAtLeast(lastPt.timelineOffsetFrames + 1L)
                                    } else liveTarget.durationFrames
                                    val partnerId = if (effectiveRetimeLinked) liveTarget.linkedClipId else null
                                    tl.copy(
                                        clips = tl.clips.map { c ->
                                            when (c.id) {
                                                liveTarget.id -> c.copy(durationFrames = nextDur, speedPoints = toggledPts)
                                                partnerId -> c.copy(durationFrames = nextDur, speedPoints = toggledPts)
                                                else -> c
                                            }
                                        }
                                    )
                                }
                            })
                        }
                    }
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Smooth",
                    fontSize = 10.sp,
                    color = if (allSmooth) ResolveColors.CoralRed else ResolveColors.TextPrimary
                )
            }
        }
        EditActionPill("Retime Curve") {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Opened Retime Curve") { p ->
                p.copy(timelines = p.timelines.map { tl ->
                    if (tl.id != timeline.id) tl else tl.copy(
                        clips = tl.clips.map { c ->
                            if (c.id == clip.id) {
                                c.copy(showInlineCurves = true, activeInlineCurveParam = "retimeSpeed")
                            } else c
                        }
                    )
                })
            }
        }
        EditActionPill("Freeze Frame") {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Freeze Frame") { p ->
                p.copy(timelines = p.timelines.map { tl ->
                    if (tl.id != timeline.id) tl else TimelineEditEngine.insertFreezeFrameSegment(
                        timeline = tl,
                        clipId = clip.id,
                        timelineFrame = tl.playheadFrame
                    )
                })
            }
        }
        EditActionPill("Reset 100%") {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Reset Clip Speed") { p ->
                p.copy(timelines = p.timelines.map { tl ->
                    if (tl.id != timeline.id) tl else TimelineEditEngine.retimeClip(
                        timeline = tl,
                        clipId = clip.id,
                        newSpeedPercent = 100f,
                        reverseSpeed = false,
                        retimeLinked = effectiveRetimeLinked
                    ).let { rTl ->
                        val clearIds = TimelineEditEngine.expandWithLinkedIfEnabled(rTl, setOf(clip.id), effectiveRetimeLinked)
                        rTl.copy(clips = rTl.clips.map { if (it.id in clearIds) it.copy(speedPoints = emptyList()) else it })
                    }
                })
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = "✕",
            fontSize = 11.sp,
            color = ResolveColors.TextMuted,
            modifier = Modifier
                .clickable {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                        p.copy(timelines = p.timelines.map { tl ->
                            if (tl.id != timeline.id) tl else tl.copy(
                                clips = tl.clips.map { if (it.id == clip.id) it.copy(showRetimeControls = false) else it }
                            )
                        })
                    }
                }
                .padding(horizontal = 4.dp)
        )
    }
}

/**
 * Expandable under-track curve editor (`92.dp` height) for editing clip keyframe curves (`Position`,
 * `Zoom`, `Rotation`, `Opacity`, `Crop`, `Volume dB`) and variable `Retime Speed` graphs directly in the timeline.
 *
 * 【日本語】トラック直下に展開される高さ92dpのインラインキーフレーム曲線＆リタイム速度グラフエディタ。
 */
@Composable
internal fun EditInlineClipCurveDrawer(
    clip: TimelineClip,
    timeline: TimelineModel,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    pxPerFrame: Float,
    canvasWidthDp: Dp
) {
    val tlW = (if (timeline.useCustomSettings) timeline.customWidth else state.activeProject.settings.timelineResolutionWidth).coerceAtLeast(16)
    val tlH = (if (timeline.useCustomSettings) timeline.customHeight else state.activeProject.settings.timelineResolutionHeight).coerceAtLeast(16)
    val inlineSpecs = remember(tlW, tlH) { buildInlineCurveSpecs(tlW.toFloat(), tlH.toFloat()) }
    val initialParamKey = clip.activeInlineCurveParam.ifBlank {
        if (clip.trackType == TrackType.AUDIO) "audioVolumeDb" else "opacity"
    }
    var selectedParam by remember(clip.id, clip.activeInlineCurveParam) {
        mutableStateOf(initialParamKey)
    }
    val activeSpec = remember(inlineSpecs, selectedParam) {
        inlineSpecs.firstOrNull { it.key == selectedParam }
            ?: inlineSpecs.first { it.key == "opacity" }
    }
    var selectedRetimeSegIdx by remember(clip.id, clip.speedPoints.size) {
        mutableIntStateOf(TimelineEditEngine.activeSpeedSegmentIndexAtFrame(clip, timeline.playheadFrame))
    }
    LaunchedEffect(clip.id, clip.recordStartFrame, clip.durationFrames, clip.speedPoints, timeline.playheadFrame) {
        if (timeline.playheadFrame in clip.recordStartFrame..clip.recordEndFrame) {
            selectedRetimeSegIdx = TimelineEditEngine.activeSpeedSegmentIndexAtFrame(clip, timeline.playheadFrame)
        }
    }

    fun baseValForSpec(c: TimelineClip, spec: InlineCurveSpec): Float = when (spec.key) {
        "retimeSpeed" -> c.properties.speedPercent
        "opacity" -> c.properties.opacity
        "zoomX" -> c.properties.zoomX
        "zoomY" -> c.properties.zoomY
        "positionX" -> c.properties.positionX
        "positionY" -> c.properties.positionY
        "rotationAngle" -> c.properties.rotationAngle
        "anchorX" -> c.properties.anchorX
        "anchorY" -> c.properties.anchorY
        "pitch" -> c.properties.pitch
        "yaw" -> c.properties.yaw
        "cropLeft" -> c.properties.cropLeft
        "cropRight" -> c.properties.cropRight
        "cropTop" -> c.properties.cropTop
        "cropBottom" -> c.properties.cropBottom
        "audioVolumeDb" -> c.properties.audioVolumeDb
        else -> 0f
    }

    val curClip by rememberUpdatedState(clip)
    val curTimeline by rememberUpdatedState(timeline)
    val curState by rememberUpdatedState(state)
    val curController by rememberUpdatedState(controller)
    val curSpec by rememberUpdatedState(activeSpec)
    val curPx by rememberUpdatedState(pxPerFrame.coerceAtLeast(0.01f))
    val effectiveRetimeLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride

    Column(
        modifier = Modifier
            .width(canvasWidthDp)
            .height(92.dp)
            .background(Color(0xFF14161B))
    ) {
        // Inline parameter selector strip pinned near the clip's left edge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .background(Color(0xFF1C1F26))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            inlineSpecs.forEach { spec ->
                val hasKf = if (spec.key == "retimeSpeed") {
                    clip.speedPoints.isNotEmpty() || abs(clip.properties.speedPercent - 100f) >= 0.5f
                } else {
                    clip.keyframes[spec.key]?.isNotEmpty() == true
                }
                val sel = activeSpec.key == spec.key
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (sel) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                        .border(0.5.dp, if (sel) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                        .clickable { selectedParam = spec.key }
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = if (hasKf) "${spec.label} ◆" else spec.label,
                        fontSize = 8.sp,
                        color = if (sel) ResolveColors.CoralRed else ResolveColors.TextSecondary
                    )
                }
            }
            if (activeSpec.key == "retimeSpeed") {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                        .clickable {
                            val relOff = (timeline.playheadFrame - clip.recordStartFrame)
                                .coerceIn(1L, (clip.durationFrames - 1L).coerceAtLeast(1L))
                            val sampledSpd = TimelineEditEngine.activeSegmentSpeedAtFrame(clip, timeline.playheadFrame)
                            val useSmooth = clip.speedPoints.firstOrNull()?.smoothRamp ?: true
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Speed Point") { p ->
                                p.copy(timelines = p.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else TimelineEditEngine.addOrUpdateSpeedPoint(
                                        timeline = tl,
                                        clipId = clip.id,
                                        timelineOffsetFrames = relOff,
                                        speedPercent = sampledSpd,
                                        smoothRamp = useSmooth
                                    )
                                })
                            }
                        }
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text("+ Speed Point", fontSize = 8.sp, color = Color(0xFF5FC9F8))
                }
                if (clip.speedPoints.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(2.dp))
                            .background(ResolveColors.InputFieldBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                            .clickable {
                                val remIdx = (selectedRetimeSegIdx - 1).coerceIn(0, clip.speedPoints.lastIndex)
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Removed Speed Point") { p ->
                                    p.copy(timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else TimelineEditEngine.removeSpeedPoint(
                                            timeline = tl,
                                            clipId = clip.id,
                                            speedPointIndex = remIdx,
                                            rippleTimeline = (state.currentPage == ResolvePage.CUT && state.cutRippleOn) || state.editToolMode == EditToolMode.TRIM,
                                            retimeLinked = effectiveRetimeLinked
                                        )
                                    })
                                }
                            }
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text("- Point", fontSize = 8.sp, color = ResolveColors.TextPrimary)
                    }
                    val allSmooth = clip.speedPoints.all { it.smoothRamp }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (allSmooth) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                            .border(0.5.dp, if (allSmooth) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                            .clickable {
                                val nextSmooth = !allSmooth
                                controller.mutateProject(
                                    UndoStackDomain.TIMELINE_EDITORIAL,
                                    if (nextSmooth) "Smooth S-Curve Speed Ramp" else "Linear Speed Ramp"
                                ) { p ->
                                    p.copy(timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else {
                                            val liveTarget = tl.clips.firstOrNull { it.id == clip.id } ?: return@map tl
                                            val origSpan = liveTarget.integrateSpeedOffsetFrames(liveTarget.durationFrames.toDouble()).coerceAtLeast(1.0)
                                            val toggledPts = liveTarget.speedPoints.map { it.copy(smoothRamp = nextSmooth) }
                                            val nextDur = if (toggledPts.isNotEmpty() && liveTarget.properties.speedPercent > 0.001f) {
                                                val tmp = liveTarget.copy(speedPoints = toggledPts)
                                                val lastPt = toggledPts.last()
                                                val srcBefore = tmp.integrateSpeedOffsetFrames(lastPt.timelineOffsetFrames.toDouble())
                                                val remSrc = (origSpan - srcBefore).coerceAtLeast(1.0)
                                                val tailFactor = ((lastPt.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceAtLeast(5f) / 100.0)
                                                (lastPt.timelineOffsetFrames + (remSrc / tailFactor).roundToLong()).coerceAtLeast(lastPt.timelineOffsetFrames + 1L)
                                            } else liveTarget.durationFrames
                                            val partnerId = if (effectiveRetimeLinked) liveTarget.linkedClipId else null
                                            tl.copy(
                                                clips = tl.clips.map { c ->
                                                    when (c.id) {
                                                        liveTarget.id -> c.copy(durationFrames = nextDur, speedPoints = toggledPts)
                                                        partnerId -> c.copy(durationFrames = nextDur, speedPoints = toggledPts)
                                                        else -> c
                                                    }
                                                }
                                            )
                                        }
                                    })
                                }
                            }
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = if (allSmooth) "Smooth S-Curve" else "Linear",
                            fontSize = 8.sp,
                            color = if (allSmooth) ResolveColors.CoralRed else ResolveColors.TextPrimary
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(2.dp))
                        .clickable {
                            val rel = (timeline.playheadFrame - clip.recordStartFrame)
                                .coerceIn(0L, clip.durationFrames.coerceAtLeast(0L))
                            val curRaw = TimelineFrameCompositor.evaluateClipKeyframedValue(
                                clip = clip,
                                propKey = activeSpec.key,
                                baseValue = baseValForSpec(clip, activeSpec),
                                timelineFrame = timeline.playheadFrame
                            )
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Inline Keyframe") { p ->
                                p.copy(timelines = p.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else tl.copy(
                                        clips = tl.clips.map { c ->
                                            if (c.id != clip.id) c else {
                                                val list = c.keyframes[activeSpec.key].orEmpty().filterNot { it.frameOffset == rel }
                                                val next = (list + KeyframePoint(rel, curRaw, "Smooth")).sortedBy { it.frameOffset }
                                                c.copy(keyframes = c.keyframes + (activeSpec.key to next))
                                            }
                                        }
                                    )
                                })
                            }
                        }
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text("+ KF", fontSize = 8.sp, color = ResolveColors.TextPrimary)
                }
            }
        }

        var isAltCurveDown by remember { mutableStateOf(false) }

        fun applyStaticBaseForSpec(c: TimelineClip, key: String, newVal: Float): TimelineClip {
            val p = c.properties
            val nextProps = when (key) {
                "opacity" -> p.copy(opacity = newVal.coerceIn(0f, 100f))
                "zoomX" -> p.copy(transformEnabled = true, zoomX = newVal.coerceIn(0.1f, 4.0f), zoomY = if (p.zoomGang) newVal.coerceIn(0.1f, 4.0f) else p.zoomY)
                "zoomY" -> p.copy(transformEnabled = true, zoomY = newVal.coerceIn(0.1f, 4.0f), zoomX = if (p.zoomGang) newVal.coerceIn(0.1f, 4.0f) else p.zoomX)
                "positionX" -> p.copy(transformEnabled = true, positionX = newVal)
                "positionY" -> p.copy(transformEnabled = true, positionY = newVal)
                "rotationAngle" -> p.copy(transformEnabled = true, rotationAngle = newVal.coerceIn(-360f, 360f))
                "anchorX" -> p.copy(transformEnabled = true, anchorX = newVal)
                "anchorY" -> p.copy(transformEnabled = true, anchorY = newVal)
                "pitch" -> p.copy(transformEnabled = true, pitch = newVal.coerceIn(-1.5f, 1.5f))
                "yaw" -> p.copy(transformEnabled = true, yaw = newVal.coerceIn(-1.5f, 1.5f))
                "cropLeft" -> p.copy(croppingEnabled = true, cropLeft = newVal.coerceIn(0f, tlW.toFloat()))
                "cropRight" -> p.copy(croppingEnabled = true, cropRight = newVal.coerceIn(0f, tlW.toFloat()))
                "cropTop" -> p.copy(croppingEnabled = true, cropTop = newVal.coerceIn(0f, tlH.toFloat()))
                "cropBottom" -> p.copy(croppingEnabled = true, cropBottom = newVal.coerceIn(0f, tlH.toFloat()))
                "audioVolumeDb" -> p.copy(audioVolumeDb = newVal.coerceIn(-60f, 24f))
                else -> p
            }
            return c.copy(properties = nextProps)
        }

        fun insertCurvePointAtPos(pos: Offset, canvasHeight: Int) {
            val c = curClip
            val tl = curTimeline
            val clipX0 = c.recordStartFrame * curPx
            val clipW = (c.durationFrames * curPx).coerceAtLeast(4f)
            if (pos.x !in (clipX0 - 8f)..(clipX0 + clipW + 8f) || canvasHeight <= 4) return
            val relF = ((pos.x - clipX0) / curPx).roundToLong().coerceIn(0L, c.durationFrames.coerceAtLeast(1L))
            val key = curSpec.key
            if (key == "retimeSpeed") {
                val safeRel = relF.coerceIn(1L, (c.durationFrames - 1L).coerceAtLeast(1L))
                val sampled = TimelineEditEngine.activeSegmentSpeedAtFrame(c, c.recordStartFrame + safeRel)
                val smooth = c.speedPoints.firstOrNull()?.smoothRamp ?: true
                curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Speed Point") { p ->
                    p.copy(timelines = p.timelines.map { t ->
                        if (t.id != tl.id) t else TimelineEditEngine.addOrUpdateSpeedPoint(
                            timeline = t,
                            clipId = c.id,
                            timelineOffsetFrames = safeRel,
                            speedPercent = sampled,
                            smoothRamp = smooth
                        )
                    })
                }
                return
            }
            val normY = (1f - (pos.y / canvasHeight.toFloat())).coerceIn(0f, 1f)
            val newVal = curSpec.fromNormalized(normY)
            curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Curve Point") { p ->
                p.copy(timelines = p.timelines.map { t ->
                    if (t.id != tl.id) t else t.copy(
                        clips = t.clips.map { cl ->
                            if (cl.id != c.id) cl else {
                                val list = cl.keyframes[key].orEmpty().filterNot { abs(it.frameOffset - relF) <= 1L }
                                val next = (list + KeyframePoint(relF, newVal, "Smooth")).sortedBy { it.frameOffset }
                                cl.copy(keyframes = cl.keyframes + (key to next))
                            }
                        }
                    )
                })
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            isAltCurveDown = ev.keyboardModifiers.isAltPressed
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { pos ->
                            if (isAltCurveDown) {
                                insertCurvePointAtPos(pos, size.height)
                            } else if (curSpec.key == "retimeSpeed") {
                                val c = curClip
                                val clipX0 = c.recordStartFrame * curPx
                                val tlFrame = (c.recordStartFrame + ((pos.x - clipX0) / curPx).roundToLong())
                                    .coerceIn(c.recordStartFrame, c.recordEndFrame)
                                selectedRetimeSegIdx = TimelineEditEngine.activeSpeedSegmentIndexAtFrame(c, tlFrame)
                            }
                        },
                        onDoubleTap = { pos ->
                            insertCurvePointAtPos(pos, size.height)
                        }
                    )
                }
                .pointerInput(Unit) {
                    var dragOffset: Long? = null
                    var dragStaticBase = false
                    var dragRetimeSeg: Int? = null
                    var dragRetimeStartSpd = 100f
                    var dragStartPos = Offset.Zero
                    var curveGestureOpen = false

                    detectDragGestures(
                        onDragStart = { pos ->
                            dragOffset = null
                            dragStaticBase = false
                            dragRetimeSeg = null
                            dragStartPos = pos
                            val c = curClip
                            if (size.height <= 4) return@detectDragGestures
                            val clipX0 = c.recordStartFrame * curPx
                            val clipW = (c.durationFrames * curPx).coerceAtLeast(4f)
                            if (curSpec.key == "retimeSpeed") {
                                if (pos.x in (clipX0 - 8f)..(clipX0 + clipW + 8f)) {
                                    val tlFrame = (c.recordStartFrame + ((pos.x - clipX0) / curPx).roundToLong())
                                        .coerceIn(c.recordStartFrame, c.recordEndFrame)
                                    val sortedSp = c.speedPoints.filter { it.timelineOffsetFrames > 0L }.sortedBy { it.timelineOffsetFrames }
                                    val segIdx = TimelineEditEngine.activeSpeedSegmentIndexAtFrame(c, tlFrame)
                                        .coerceIn(0, sortedSp.size)
                                    dragRetimeSeg = segIdx
                                    selectedRetimeSegIdx = segIdx
                                    dragRetimeStartSpd = if (segIdx == 0) {
                                        c.properties.speedPercent
                                    } else {
                                        sortedSp.getOrNull(segIdx - 1)?.speedPercent ?: c.properties.speedPercent
                                    }
                                    curveGestureOpen = true
                                    curController.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                }
                                return@detectDragGestures
                            }
                            val list = c.keyframes[curSpec.key].orEmpty()
                            if (list.isEmpty()) {
                                if (pos.x in (clipX0 - 8f)..(clipX0 + clipW + 8f)) {
                                    dragStaticBase = true
                                    curveGestureOpen = true
                                    curController.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                }
                                return@detectDragGestures
                            }
                            val hit = list.minByOrNull { kp ->
                                val px = clipX0 + kp.frameOffset * curPx
                                val py = (1f - curSpec.toNormalized(kp.value)) * size.height
                                abs(px - pos.x) + abs(py - pos.y)
                            }
                            if (hit != null) {
                                val hx = clipX0 + hit.frameOffset * curPx
                                val hy = (1f - curSpec.toNormalized(hit.value)) * size.height
                                if (abs(hx - pos.x) <= 18f && abs(hy - pos.y) <= 18f) {
                                    dragOffset = hit.frameOffset
                                    curveGestureOpen = true
                                    curController.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                }
                            }
                        },
                        onDrag = { change, _ ->
                            val c = curClip
                            val tl = curTimeline
                            if (size.height <= 4) return@detectDragGestures
                            val retimeSeg = dragRetimeSeg
                            if (curSpec.key == "retimeSpeed" && retimeSeg != null) {
                                change.consume()
                                val totalDx = change.position.x - dragStartPos.x
                                val totalDy = change.position.y - dragStartPos.y
                                val newSpeed = if (abs(totalDy) >= 3f) {
                                    val normY = (1f - ((change.position.y - 4f) / (size.height - 8f).coerceAtLeast(1f))).coerceIn(0f, 1f)
                                    curSpec.fromNormalized(normY).coerceIn(25f, 800f)
                                } else {
                                    (dragRetimeStartSpd - totalDx * 2f).coerceIn(25f, 800f)
                                }
                                val linked = curState.editLinkedSelection && !curState.unlinkedSelectionOverride
                                val ripple = (curState.currentPage == ResolvePage.CUT && curState.cutRippleOn) || curState.editToolMode == EditToolMode.TRIM
                                curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(timelines = p.timelines.map { t ->
                                        if (t.id != tl.id) t else {
                                            val liveC = t.clips.firstOrNull { it.id == c.id } ?: return@map t
                                            if (liveC.speedPoints.isEmpty()) {
                                                TimelineEditEngine.retimeClip(
                                                    timeline = t,
                                                    clipId = c.id,
                                                    newSpeedPercent = newSpeed,
                                                    rippleTimeline = ripple,
                                                    retimeLinked = linked
                                                )
                                            } else {
                                                TimelineEditEngine.retimeSpeedSegment(
                                                    timeline = t,
                                                    clipId = c.id,
                                                    segmentIndex = retimeSeg.coerceIn(0, liveC.speedPoints.size),
                                                    newSpeedPercent = newSpeed,
                                                    rippleTimeline = ripple,
                                                    retimeLinked = linked
                                                )
                                            }
                                        }
                                    })
                                }
                                return@detectDragGestures
                            }
                            if (dragStaticBase) {
                                change.consume()
                                val normY = (1f - (change.position.y / size.height.toFloat())).coerceIn(0f, 1f)
                                val newVal = curSpec.fromNormalized(normY)
                                val key = curSpec.key
                                curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(timelines = p.timelines.map { t ->
                                        if (t.id != tl.id) t else t.copy(
                                            clips = t.clips.map { cl ->
                                                if (cl.id != c.id) cl else applyStaticBaseForSpec(cl, key, newVal)
                                            }
                                        )
                                    })
                                }
                                return@detectDragGestures
                            }
                            val oldOff = dragOffset ?: return@detectDragGestures
                            change.consume()
                            val clipX0 = c.recordStartFrame * curPx
                            val maxDur = c.durationFrames.coerceAtLeast(1L)
                            val newOff = ((change.position.x - clipX0) / curPx).roundToLong().coerceIn(0L, maxDur)
                            val normY = (1f - (change.position.y / size.height.toFloat())).coerceIn(0f, 1f)
                            val newVal = curSpec.fromNormalized(normY)
                            val key = curSpec.key
                            dragOffset = newOff
                            curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                p.copy(timelines = p.timelines.map { t ->
                                    if (t.id != tl.id) t else t.copy(
                                        clips = t.clips.map { cl ->
                                            if (cl.id != c.id) cl else {
                                                val prevInterp = cl.keyframes[key].orEmpty().firstOrNull { it.frameOffset == oldOff }?.interpolation ?: "Smooth"
                                                val list = cl.keyframes[key].orEmpty().filterNot { it.frameOffset == oldOff || it.frameOffset == newOff }
                                                val next = (list + KeyframePoint(newOff, newVal, prevInterp)).sortedBy { it.frameOffset }
                                                cl.copy(keyframes = cl.keyframes + (key to next))
                                            }
                                        }
                                    )
                                })
                            }
                        },
                        onDragEnd = {
                            if (curveGestureOpen) {
                                curveGestureOpen = false
                                curController.endContinuousProjectGesture(
                                    if (curSpec.key == "retimeSpeed") "Adjusted Retime Speed Curve" else "Adjusted Inline Curve"
                                )
                            }
                            dragOffset = null
                            dragStaticBase = false
                            dragRetimeSeg = null
                        },
                        onDragCancel = {
                            if (curveGestureOpen) {
                                curveGestureOpen = false
                                curController.endContinuousProjectGesture("Adjusted Inline Curve")
                            }
                            dragOffset = null
                            dragStaticBase = false
                            dragRetimeSeg = null
                        }
                    )
                }
        ) {
            val h = size.height
            if (h <= 4f) return@Canvas
            val clipX0 = clip.recordStartFrame * pxPerFrame
            val clipW = (clip.durationFrames * pxPerFrame).coerceAtLeast(4f)
            drawRect(Color(0xFF1E222B), Offset(clipX0, 0f), Size(clipW, h))

            if (activeSpec.key == "retimeSpeed") {
                fun speedToY(spd: Float): Float =
                    (1f - activeSpec.toNormalized(spd.coerceIn(0f, 800f))) * (h - 8f) + 4f

                // Subtle dashed 100% unity speed reference line
                val unityY = speedToY(100f)
                drawLine(
                    color = Color(0x775FC9F8),
                    start = Offset(clipX0, unityY),
                    end = Offset(clipX0 + clipW, unityY),
                    strokeWidth = 1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f), 0f)
                )

                val sortedSp = clip.speedPoints.filter { it.timelineOffsetFrames > 0L }.sortedBy { it.timelineOffsetFrames }
                val baseSpd = (clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(0f, 800f)
                val curvePath = Path()
                if (sortedSp.isEmpty()) {
                    val y0 = speedToY(baseSpd)
                    curvePath.moveTo(clipX0, y0)
                    curvePath.lineTo(clipX0 + clipW, y0)
                } else {
                    for (i in sortedSp.indices) {
                        val prevOff = if (i == 0) 0L else sortedSp[i - 1].timelineOffsetFrames
                        val curSpd = if (i == 0) baseSpd else sortedSp[i - 1].speedPercent.coerceIn(0f, 800f)
                        val pt = sortedSp[i]
                        val segEnd = pt.timelineOffsetFrames.coerceIn(prevOff, clip.durationFrames)
                        val nextSpd = pt.speedPercent.coerceIn(0f, 800f)
                        val xStart = clipX0 + prevOff * pxPerFrame
                        val xEnd = clipX0 + segEnd * pxPerFrame
                        val yStart = speedToY(curSpd)
                        val yEnd = speedToY(nextSpd)
                        if (i == 0) curvePath.moveTo(xStart, yStart) else curvePath.lineTo(xStart, yStart)
                        if (pt.smoothRamp && xEnd - xStart > 1f) {
                            val steps = 16
                            for (s in 1..steps) {
                                val u = s.toFloat() / steps.toFloat()
                                val hermite = 3f * u * u - 2f * u * u * u
                                val interpSpd = curSpd + (nextSpd - curSpd) * hermite
                                val sx = xStart + (xEnd - xStart) * u
                                curvePath.lineTo(sx, speedToY(interpSpd))
                            }
                        } else {
                            curvePath.lineTo(xEnd, yStart)
                            curvePath.lineTo(xEnd, yEnd)
                        }
                    }
                    val lastPt = sortedSp.last()
                    val lastX = clipX0 + lastPt.timelineOffsetFrames.coerceIn(0L, clip.durationFrames) * pxPerFrame
                    val tailY = speedToY(lastPt.speedPercent)
                    curvePath.lineTo(lastX, tailY)
                    curvePath.lineTo(clipX0 + clipW, tailY)
                }
                drawPath(curvePath, Color(0xFF5FC9F8), style = Stroke(width = 1.9f))

                // SpeedPoint dividers & circular/diamond handles
                sortedSp.forEach { sp ->
                    val sx = clipX0 + sp.timelineOffsetFrames * pxPerFrame
                    val sy = speedToY(sp.speedPercent)
                    if (sx in clipX0..(clipX0 + clipW)) {
                        drawLine(Color(0x555FC9F8), Offset(sx, 0f), Offset(sx, h), 1f)
                        if (sp.smoothRamp) {
                            drawCircle(Color.White, radius = 4.2f, center = Offset(sx, sy))
                            drawCircle(Color(0xFF5FC9F8), radius = 2.5f, center = Offset(sx, sy))
                        } else {
                            val dPath = Path().apply {
                                moveTo(sx, sy - 4.2f)
                                lineTo(sx + 4.2f, sy)
                                lineTo(sx, sy + 4.2f)
                                lineTo(sx - 4.2f, sy)
                                close()
                            }
                            drawPath(dPath, Color(0xFF5FC9F8))
                            drawPath(dPath, Color.White, style = Stroke(width = 1f))
                        }
                    }
                }
            } else {
                drawLine(ResolveColors.SubtleBorder, Offset(clipX0, h * 0.5f), Offset(clipX0 + clipW, h * 0.5f), 0.8f)

                val rawPts = clip.keyframes[activeSpec.key].orEmpty().sortedBy { it.frameOffset }
                val pts = if (rawPts.isNotEmpty()) {
                    rawPts
                } else {
                    val b = baseValForSpec(clip, activeSpec)
                    listOf(KeyframePoint(0L, b), KeyframePoint(clip.durationFrames.coerceAtLeast(1L), b))
                }
                val path = Path()
                pts.forEachIndexed { idx, kp ->
                    val px = clipX0 + kp.frameOffset * pxPerFrame
                    val py = (1f - activeSpec.toNormalized(kp.value)) * (h - 8f) + 4f
                    if (idx == 0) path.moveTo(px, py) else {
                        val prev = pts[idx - 1]
                        val prevX = clipX0 + prev.frameOffset * pxPerFrame
                        val prevY = (1f - activeSpec.toNormalized(prev.value)) * (h - 8f) + 4f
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
                drawPath(path, ResolveColors.CoralRed.copy(alpha = if (rawPts.isNotEmpty()) 0.95f else 0.45f), style = Stroke(width = 1.8f))
                rawPts.forEach { kp ->
                    val px = clipX0 + kp.frameOffset * pxPerFrame
                    val py = (1f - activeSpec.toNormalized(kp.value)) * (h - 8f) + 4f
                    drawCircle(Color.White, radius = 4f, center = Offset(px, py))
                    drawCircle(ResolveColors.CoralRed, radius = 2.2f, center = Offset(px, py))
                }
            }
        }
    }
}

/**
 * Compact header button (`+V`, `+A`, `+ST`, `CMP`) in the top-left timeline ruler corner.
 *
 * 【日本語】タイムライン左上ヘッダーに配置されるトラック追加 (`+V`, `+A`, `+ST`) および複合クリップ化 (`CMP`) ミニボタン。
 */
@Composable
internal fun TrackAddMiniButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(19.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(ResolveColors.InputFieldBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary)
    }
}

/**
 * Fixed-width (`196.dp`) NLE track header cell exposing Source Patching, Auto-Select, Track Enable,
 * Sync Lock (`⇄`), Track Lock, Solo/Mute, inline double-click rename, and track context menu actions.
 *
 * 【日本語】ソースパッチ、オートセレクト、トラック有効化、シンクロック (`⇄`)、ロック、ソロ／ミュート、右クリック管理メニューを備えた196dpトラックヘッダーセル。
 */
@Composable
internal fun EditTrackHeaderCell(
    track: TimelineTrack,
    height: Dp,
    timeline: TimelineModel,
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    var trackMenuOpen by remember { mutableStateOf(false) }
    var trackMenuOffset by remember { mutableStateOf(Offset.Zero) }

    val trackAccentColor = resolveClipColorOrNull(track.trackColor)
    val sameTypeOrdered = remember(timeline.tracks, track.type) {
        when (track.type) {
            TrackType.VIDEO, TrackType.SUBTITLE ->
                timeline.tracks.filter { it.type == track.type }.sortedByDescending { it.index }
            TrackType.AUDIO ->
                timeline.tracks.filter { it.type == track.type }.sortedBy { it.index }
        }
    }
    val visualPos = sameTypeOrdered.indexOfFirst { it.id == track.id }
    val neighborUp = if (visualPos > 0) sameTypeOrdered[visualPos - 1] else null
    val neighborDown = if (visualPos >= 0 && visualPos + 1 < sameTypeOrdered.size) sameTypeOrdered[visualPos + 1] else null

    fun defaultTrackNameFor(type: TrackType, index: Int, audioFmt: String): String = when (type) {
        TrackType.VIDEO -> "Video $index"
        TrackType.SUBTITLE -> "Subtitle $index"
        TrackType.AUDIO -> when (audioFmt) {
            "1.0" -> "Audio $index (Mono)"
            "5.1" -> "Audio $index (5.1)"
            else -> "Audio $index"
        }
    }

    fun isDefaultNamedTrack(tr: TimelineTrack): Boolean {
        val basePrefix = when (tr.type) {
            TrackType.VIDEO -> "Video ${tr.index}"
            TrackType.SUBTITLE -> "Subtitle ${tr.index}"
            TrackType.AUDIO -> "Audio ${tr.index}"
        }
        return tr.name == basePrefix ||
            tr.name == "$basePrefix (Mono)" ||
            tr.name == "$basePrefix (5.1)" ||
            tr.name == "$basePrefix (Adaptive)"
    }

    fun swapWithNeighbor(neighbor: TimelineTrack) {
        val idxA = track.index
        val idxB = neighbor.index
        if (idxA == idxB) return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Moved ${track.name}") { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != timeline.id) tl else tl.copy(
                        tracks = tl.tracks.map { tr ->
                            when (tr.id) {
                                track.id -> tr.copy(
                                    index = idxB,
                                    name = if (isDefaultNamedTrack(tr)) defaultTrackNameFor(tr.type, idxB, tr.audioFormat) else tr.name
                                )
                                neighbor.id -> tr.copy(
                                    index = idxA,
                                    name = if (isDefaultNamedTrack(tr)) defaultTrackNameFor(tr.type, idxA, tr.audioFormat) else tr.name
                                )
                                else -> tr
                            }
                        },
                        clips = tl.clips.map { c ->
                            if (c.trackType != track.type) c
                            else when (c.trackIndex) {
                                idxA -> c.copy(trackIndex = idxB)
                                idxB -> c.copy(trackIndex = idxA)
                                else -> c
                            }
                        }
                    )
                }
            )
        }
        controller.updateUi { ui ->
            when (track.type) {
                TrackType.VIDEO -> when (ui.patchedVideoTrackIndex) {
                    idxA -> ui.copy(patchedVideoTrackIndex = idxB)
                    idxB -> ui.copy(patchedVideoTrackIndex = idxA)
                    else -> ui
                }
                TrackType.AUDIO -> when (ui.patchedAudioTrackIndex) {
                    idxA -> ui.copy(patchedAudioTrackIndex = idxB)
                    idxB -> ui.copy(patchedAudioTrackIndex = idxA)
                    else -> ui
                }
                TrackType.SUBTITLE -> ui
            }
        }
    }

    fun addAudioTrackWithFormat(format: String, labelSuffix: String) {
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Audio Track ($labelSuffix)") { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != timeline.id) tl else {
                        val addedTl = TimelineEditEngine.addTrack(tl, TrackType.AUDIO)
                        val newAudioTrack = addedTl.tracks
                            .filter { it.type == TrackType.AUDIO }
                            .maxByOrNull { it.index }
                        if (newAudioTrack == null) addedTl else {
                            addedTl.copy(
                                tracks = addedTl.tracks.map { tr ->
                                    if (tr.id != newAudioTrack.id) tr else tr.copy(
                                        audioFormat = format,
                                        name = defaultTrackNameFor(TrackType.AUDIO, tr.index, format)
                                    )
                                }
                            )
                        }
                    }
                }
            )
        }
    }

    val shortPatch = when (track.type) {
        TrackType.SUBTITLE -> "ST${track.index}"
        TrackType.VIDEO -> "V${track.index}"
        TrackType.AUDIO -> "A${track.index}"
    }
    val isSourcePatched = when (track.type) {
        TrackType.VIDEO -> state.patchedVideoTrackIndex == track.index
        TrackType.AUDIO -> state.patchedAudioTrackIndex == track.index
        TrackType.SUBTITLE -> track.isEnabled
    }
    val isStreamTotallyUnpatched = when (track.type) {
        TrackType.VIDEO -> state.patchedVideoTrackIndex <= 0
        TrackType.AUDIO -> state.patchedAudioTrackIndex <= 0
        TrackType.SUBTITLE -> false
    }
    val patchFillColor = when {
        isStreamTotallyUnpatched -> Color.Transparent
        !isSourcePatched -> ResolveColors.InputFieldBg
        track.type == TrackType.VIDEO -> ResolveColors.CoralRed
        track.type == TrackType.AUDIO -> Color(0xFF2E7A56)
        else -> Color(0xFF7D6B4A)
    }
    val patchBorderColor = when {
        isSourcePatched && track.type == TrackType.AUDIO -> Color(0xFF3FA073)
        isSourcePatched -> ResolveColors.CoralRed
        isStreamTotallyUnpatched && track.type == TrackType.VIDEO -> ResolveColors.CoralRed.copy(alpha = 0.45f)
        isStreamTotallyUnpatched && track.type == TrackType.AUDIO -> Color(0xFF2E7A56).copy(alpha = 0.55f)
        else -> ResolveColors.SubtleBorder
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(ResolveColors.PanelHeaderBg)
            .then(
                if (trackAccentColor != null) Modifier.background(trackAccentColor.copy(alpha = 0.14f))
                else Modifier
            )
            .desktopContextMenu { offset ->
                trackMenuOffset = offset
                trackMenuOpen = true
            }
    ) {
        // Subtle 3.dp Track Color Accent Strip on Left Edge (`Change Track Color ▸`)
        if (trackAccentColor != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(trackAccentColor)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = if (trackAccentColor != null) 6.dp else 5.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            // Source Patch Pill ([V1] / [A1] toggles OFF (`0`) when clicked while active; [ST1] toggles single active ST)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(2.dp))
                    .background(patchFillColor)
                    .border(0.75.dp, patchBorderColor, RoundedCornerShape(2.dp))
                    .clickable {
                        when (track.type) {
                            TrackType.VIDEO -> controller.updateUi {
                                it.copy(patchedVideoTrackIndex = if (it.patchedVideoTrackIndex == track.index) 0 else track.index)
                            }
                            TrackType.AUDIO -> controller.updateUi {
                                it.copy(patchedAudioTrackIndex = if (it.patchedAudioTrackIndex == track.index) 0 else track.index)
                            }
                            TrackType.SUBTITLE -> {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id == timeline.id) TimelineEditEngine.toggleTrackEnabled(tl, track.id) else tl
                                        }
                                    )
                                }
                            }
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(
                    text = shortPatch,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        isSourcePatched -> Color.White
                        isStreamTotallyUnpatched -> ResolveColors.TextDisabled
                        else -> ResolveColors.TextMuted
                    }
                )
            }

            // Dedicated Track Enable / Visibility Icon (separate from Source Patch!) — ソースパッチとは独立したトラック有効／表示切替アイコン
            if (track.type != TrackType.AUDIO) {
                Icon(
                    imageVector = if (track.isEnabled) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = "Toggle Track Visibility",
                    tint = if (track.isEnabled) ResolveColors.TextSecondary else ResolveColors.CoralRed,
                    modifier = Modifier
                        .size(12.dp)
                        .clickable {
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                proj.copy(
                                    timelines = proj.timelines.map { tl ->
                                        if (tl.id == timeline.id) TimelineEditEngine.toggleTrackEnabled(tl, track.id) else tl
                                    }
                                )
                            }
                        }
                )
            }

            Text(
                text = track.name,
                fontSize = 10.sp,
                color = if (track.isEnabled) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            // Sync Lock `⇄` (`track.isSyncLocked` — keeps downstream clips in sync during Ripple Trim / Insert / Ripple Delete!) — シンクロック(⇄)：リップル編集時に後続クリップの同期を維持
            Text(
                text = "⇄",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = if (track.isSyncLocked) ResolveColors.TextPrimary else ResolveColors.TextDisabled,
                modifier = Modifier.clickable {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                        proj.copy(
                            timelines = proj.timelines.map { tl ->
                                if (tl.id != timeline.id) tl else tl.copy(
                                    tracks = tl.tracks.map { if (it.id == track.id) it.copy(isSyncLocked = !it.isSyncLocked) else it }
                                )
                            }
                        )
                    }
                }
            )

            // Auto-Select `[<>]` (`track.isAutoSelect`)
            Text(
                text = "<>",
                fontSize = 8.sp,
                fontFamily = FontFamily.Monospace,
                color = if (track.isAutoSelect) ResolveColors.TextPrimary else ResolveColors.TextDisabled,
                modifier = Modifier.clickable {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                        proj.copy(
                            timelines = proj.timelines.map { tl ->
                                if (tl.id != timeline.id) tl else tl.copy(
                                    tracks = tl.tracks.map { if (it.id == track.id) it.copy(isAutoSelect = !it.isAutoSelect) else it }
                                )
                            }
                        )
                    }
                }
            )

            // Track Lock
            Icon(
                imageVector = if (track.isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                contentDescription = "Lock Track",
                tint = if (track.isLocked) ResolveColors.CoralRed else ResolveColors.TextMuted,
                modifier = Modifier
                    .size(12.dp)
                    .clickable {
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else tl.copy(
                                        tracks = tl.tracks.map { if (it.id == track.id) it.copy(isLocked = !it.isLocked) else it }
                                    )
                                }
                            )
                        }
                    }
            )

            // Audio Solo (S) / Mute (M)
            if (track.type == TrackType.AUDIO) {
                Text(
                    text = "S",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (track.isSolo) ResolveColors.FairlightSoloYellow else ResolveColors.TextMuted,
                    modifier = Modifier.clickable {
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else tl.copy(
                                        tracks = tl.tracks.map { if (it.id == track.id) it.copy(isSolo = !it.isSolo) else it }
                                    )
                                }
                            )
                        }
                    }
                )
                Text(
                    text = "M",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (track.isMuted) ResolveColors.FairlightMuteRed else ResolveColors.TextMuted,
                    modifier = Modifier.clickable {
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else tl.copy(
                                        tracks = tl.tracks.map { if (it.id == track.id) it.copy(isMuted = !it.isMuted) else it }
                                    )
                                }
                            )
                        }
                    }
                )
            }
        }

        val canDeleteTrack = sameTypeOrdered.size > 1 || track.type == TrackType.SUBTITLE
        ResolveCursorContextMenu(
            expanded = trackMenuOpen,
            cursorOffsetPx = trackMenuOffset,
            onDismissRequest = { trackMenuOpen = false },
            items = listOf(
                ResolveContextMenuEntry(
                    label = "Add Track",
                    isDividerAfter = true,
                    children = listOf(
                        ResolveContextMenuEntry(
                            label = "Add Video Track",
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Video Track") { p ->
                                    p.copy(timelines = p.timelines.map { if (it.id == timeline.id) TimelineEditEngine.addTrack(it, TrackType.VIDEO) else it })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Add Audio Track (Stereo)",
                            onClick = { addAudioTrackWithFormat("2.0", "Stereo") }
                        ),
                        ResolveContextMenuEntry(
                            label = "Add Audio Track (Mono)",
                            onClick = { addAudioTrackWithFormat("1.0", "Mono") }
                        ),
                        ResolveContextMenuEntry(
                            label = "Add Audio Track (5.1)",
                            isDividerAfter = true,
                            onClick = { addAudioTrackWithFormat("5.1", "5.1") }
                        ),
                        ResolveContextMenuEntry(
                            label = "Add Subtitle Track",
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Subtitle Track") { p ->
                                    p.copy(timelines = p.timelines.map { if (it.id == timeline.id) TimelineEditEngine.addTrack(it, TrackType.SUBTITLE) else it })
                                }
                            }
                        )
                    )
                ),
                ResolveContextMenuEntry(
                    label = "Move Track Up",
                    enabled = neighborUp != null,
                    onClick = {
                        neighborUp?.let { swapWithNeighbor(it) }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Move Track Down",
                    enabled = neighborDown != null,
                    isDividerAfter = true,
                    onClick = {
                        neighborDown?.let { swapWithNeighbor(it) }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Delete Track",
                    enabled = canDeleteTrack,
                    onClick = {
                        val delType = track.type
                        val delIdx = track.index
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted ${track.name}") { p ->
                            p.copy(
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else {
                                        val remainingTracks = tl.tracks
                                            .filterNot { it.id == track.id }
                                            .map { tr ->
                                                if (tr.type == delType && tr.index > delIdx) {
                                                    val nextIdx = tr.index - 1
                                                    val nextId = when (delType) {
                                                        TrackType.VIDEO -> "v$nextIdx"
                                                        TrackType.AUDIO -> "a$nextIdx"
                                                        TrackType.SUBTITLE -> "st$nextIdx"
                                                    }
                                                    tr.copy(
                                                        id = nextId,
                                                        index = nextIdx,
                                                        name = if (isDefaultNamedTrack(tr)) defaultTrackNameFor(delType, nextIdx, tr.audioFormat) else tr.name
                                                    )
                                                } else tr
                                            }
                                        val remainingClips = tl.clips
                                            .filterNot { it.trackType == delType && it.trackIndex == delIdx }
                                            .map { c ->
                                                if (c.trackType == delType && c.trackIndex > delIdx) {
                                                    c.copy(trackIndex = c.trackIndex - 1)
                                                } else c
                                            }
                                        tl.copy(tracks = remainingTracks, clips = remainingClips)
                                    }
                                }
                            )
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Delete Empty Tracks",
                    isDividerAfter = true,
                    onClick = {
                        ResolveEditorialActions.deleteEmptyTracks(state, controller)
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Change Track Color",
                    isDividerAfter = true,
                    children = ResolveStandardClipColors.map { (colorName, swatch) ->
                        ResolveContextMenuEntry(
                            label = colorName,
                            swatchColor = swatch,
                            isChecked = track.trackColor.equals(colorName, ignoreCase = true),
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Track Color: $colorName") { p ->
                                    p.copy(
                                        timelines = p.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else tl.copy(
                                                tracks = tl.tracks.map { if (it.id == track.id) it.copy(trackColor = colorName) else it }
                                            )
                                        }
                                    )
                                }
                            }
                        )
                    } + ResolveContextMenuEntry(
                        label = "Default",
                        isChecked = track.trackColor.isBlank(),
                        onClick = {
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Reset Track Color") { p ->
                                p.copy(
                                    timelines = p.timelines.map { tl ->
                                        if (tl.id != timeline.id) tl else tl.copy(
                                            tracks = tl.tracks.map { if (it.id == track.id) it.copy(trackColor = "") else it }
                                        )
                                    }
                                )
                            }
                        }
                    )
                ),
                ResolveContextMenuEntry(
                    label = "Auto-Track Selector",
                    isChecked = track.isAutoSelect,
                    onClick = {
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                            p.copy(
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else tl.copy(
                                        tracks = tl.tracks.map { if (it.id == track.id) it.copy(isAutoSelect = !it.isAutoSelect) else it }
                                    )
                                }
                            )
                        }
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Lock Track",
                    isChecked = track.isLocked,
                    onClick = {
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                            p.copy(
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else tl.copy(
                                        tracks = tl.tracks.map { if (it.id == track.id) it.copy(isLocked = !it.isLocked) else it }
                                    )
                                }
                            )
                        }
                    }
                )
            )
        )
    }
}

/**
 * Descriptor for an on-clip rubber-band envelope (`audioVolumeDb` on audio clips or `opacity` on video clips),
 * holding vertical lane bounds, parameter domain, static value, and sorted keyframe points.
 *
 * 【日本語】クリップ上のラバーバンド線（音声ボリュームdB／映像不透明度%）の上下座標範囲・値域・キーフレーム列を保持する仕様モデル。
 */
internal data class ClipRubberBandSpec(
    val paramKey: String,
    val minVal: Float,
    val maxVal: Float,
    val topY: Float,
    val botY: Float,
    val staticVal: Float,
    val points: List<KeyframePoint>
)

/**
 * Builds the [ClipRubberBandSpec] for [clip] on [trackType] given total lane height [h] and header height [headerH].
 *
 * 【日本語】トラック種別とレーン高から対象クリップのラバーバンド座標・値域仕様 [ClipRubberBandSpec] を算出します。
 */
internal fun resolveClipRubberBandSpec(
    clip: TimelineClip,
    trackType: TrackType,
    laneHeightPx: Float
): ClipRubberBandSpec? {
    if (laneHeightPx < 22f) return null
    val headerH = min(14f, laneHeightPx * 0.34f).coerceAtLeast(0f)
    return when (trackType) {
        TrackType.AUDIO -> {
            val key = when {
                !clip.keyframes["audioVolumeDb"].isNullOrEmpty() -> "audioVolumeDb"
                !clip.keyframes["volumeDb"].isNullOrEmpty() -> "volumeDb"
                else -> "audioVolumeDb"
            }
            val topY = (headerH + 4f).coerceAtMost(laneHeightPx - 8f)
            val botY = (laneHeightPx - 5f).coerceAtLeast(topY + 4f)
            ClipRubberBandSpec(
                paramKey = key,
                minVal = -60f,
                maxVal = 12f,
                topY = topY,
                botY = botY,
                staticVal = clip.properties.audioVolumeDb.coerceIn(-60f, 12f),
                points = clip.keyframes[key].orEmpty().sortedBy { it.frameOffset }
            )
        }
        TrackType.VIDEO -> {
            val topY = (headerH + 3.5f).coerceAtMost(laneHeightPx - 8f)
            val botY = (laneHeightPx - 5f).coerceAtLeast(topY + 4f)
            ClipRubberBandSpec(
                paramKey = "opacity",
                minVal = 0f,
                maxVal = 100f,
                topY = topY,
                botY = botY,
                staticVal = clip.properties.opacity.coerceIn(0f, 100f),
                points = clip.keyframes["opacity"].orEmpty().sortedBy { it.frameOffset }
            )
        }
        else -> null
    }
}

/**
 * Evaluates the piecewise-interpolated (`Hold` or linear) rubber-band parameter value at [localFrameOffset].
 *
 * 【日本語】クリップ内ローカルフレーム位置におけるラバーバンド補間値（ホールドまたは線形補間）を評価します。
 */
internal fun evaluateRubberBandAtOffset(spec: ClipRubberBandSpec, localFrameOffset: Long): Float {
    val pts = spec.points
    if (pts.isEmpty()) return spec.staticVal
    if (pts.size == 1 || localFrameOffset <= pts.first().frameOffset) {
        return pts.first().value.coerceIn(spec.minVal, spec.maxVal)
    }
    if (localFrameOffset >= pts.last().frameOffset) {
        return pts.last().value.coerceIn(spec.minVal, spec.maxVal)
    }
    for (i in 0 until pts.size - 1) {
        val a = pts[i]
        val b = pts[i + 1]
        if (localFrameOffset in a.frameOffset..b.frameOffset) {
            val span = (b.frameOffset - a.frameOffset).coerceAtLeast(1L).toFloat()
            val t = ((localFrameOffset - a.frameOffset).toFloat() / span).coerceIn(0f, 1f)
            return (a.value + (b.value - a.value) * t).coerceIn(spec.minVal, spec.maxVal)
        }
    }
    return spec.staticVal
}

internal fun rubberBandValueToY(spec: ClipRubberBandSpec, value: Float): Float {
    val norm = ((value - spec.minVal) / (spec.maxVal - spec.minVal).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
    return spec.botY - norm * (spec.botY - spec.topY)
}

internal fun rubberBandYToValue(spec: ClipRubberBandSpec, yPx: Float): Float {
    val norm = ((spec.botY - yPx) / (spec.botY - spec.topY).coerceAtLeast(1f)).coerceIn(0f, 1f)
    return (spec.minVal + norm * (spec.maxVal - spec.minVal)).coerceIn(spec.minVal, spec.maxVal)
}
