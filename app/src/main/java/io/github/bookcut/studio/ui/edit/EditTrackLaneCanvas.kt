/**
 * BookCut Studio — Interactive Track-Lane Pointer, Selection & Trim Gesture Engine (`EditTrackLaneCanvas.kt`).
 *
 * Implements the pointer hit-testing and editorial gesture state machine for each timeline track lane while
 * delegating pure `DrawScope` rendering to [drawEditTrackLaneContent]:
 * - Non-consuming `PointerEventPass.Initial` hover & modifier-key (`Alt`, `Shift/Ctrl/Cmd`) tracking so dynamic
 *   trim/slip/slide/blade cursors and hover roller brackets update with zero interference to taps or drags.
 * - Priority tap handling: `[100% ▾]` Retime badge menu -> `Blade (B)` split -> Direct Edit-Point (`[ Out | Roll | In ]`)
 *   & Transition badge selection -> `Alt + Click` rubber-band keyframe toggle -> Clip selection (`Shift/Ctrl/Cmd`
 *   multi-select, `Alt+Click` temporary unlinked override, double-click Compound Clip step-in) -> Empty Gap selection.
 * - Multi-mode drag engine: Fade-In/Out handles, Audio Gain / Video Opacity rubber-band lines & keyframe diamonds,
 *   Retime speed-point dividers, Inline keyframe diamonds, Empty-space Marquee selection, `Alt + Drag` clip
 *   duplication, Cross-track move with Snapping (`N`), and Asymmetric / Roll / Ripple / Resize / Slip / Slide
 *   trimming with `Alt` J/L split-edit override and live 2-Up / 4-Up Viewer Trim HUD updates.
 *
 * 【日本語概要】
 * BookCut Studio — トラックレーン・ポインタヒットテスト＆トリムジェスチャーエンジン (`EditTrackLaneCanvas.kt`)。
 * 描画パスを [drawEditTrackLaneContent] へ委譲しつつ、各トラックレーンの高度なポインタ操作と編集ジェスチャーを制御します：
 * - `PointerEventPass.Initial` による非消費ホバー＆修飾キー (`Alt`, `Shift/Ctrl/Cmd`) 追跡と動的トリム／スリップ／スライド／ブレードカーソル切替。
 * - 優先順位付きクリック判定（`[100% ▾]` リタイムバッジ → ブレード分割 `B` → 編集点 `[Out|Roll|In]` ＆トランジション選択 →
 *   `Alt+クリック` ラバーバンドキーフレーム追加／削除 → 複数選択・`Alt` リンク解除選択・複合クリップ展開 → 空きギャップ選択）。
 * - マルチモードドラッグ制御（フェードハンドル、音量／不透明度ラバーバンド、速度ポイント境界、マーキー矩形選択、`Alt+ドラッグ` 複製、
 *   スナップ対応トラック間移動、および非対称／ロール／リップル／リサイズ／スリップ／スライドトリム＋2-Up/4-UpトリムHUD連動）。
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
 * Interactive single-track NLE lane composable handling pointer hover hit-testing, selection/blade/menu taps,
 * envelope/keyframe manipulation, cross-track clip dragging, and precision roll/ripple/slip/slide trimming.
 *
 * 【日本語】単一トラックレーンのホバーゾーン判定、クリック選択／ブレード分割、ラバーバンド・キーフレーム編集、
 * トラック間移動、およびロール／リップル／スリップ／スライドトリム操作を担うインタラクティブレーンコンポーネント。
 */
@Composable
internal fun EditTrackLaneCanvas(
    track: TimelineTrack,
    clips: List<TimelineClip>,
    timeline: TimelineModel,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    pxPerFrame: Float,
    scrollLeftPx: Float,
    viewportWidthPx: Float,
    textMeasurer: TextMeasurer,
    mediaById: Map<String, MediaPoolItem>,
    clipThumbMap: Map<String, ImageBitmap>,
    onUpdateTrimHud: (ViewerTrimHudInfo?) -> Unit,
    onOpenContextMenu: (Offset, Long) -> Unit = { _, _ -> },
    laneTopYInStackPx: Float = 0f,
    trackVerticalBands: List<Pair<TimelineTrack, ClosedFloatingPointRange<Float>>> = emptyList(),
    duplicateGhost: DuplicateClipGhost? = null,
    onUpdateDuplicateGhost: (DuplicateClipGhost?) -> Unit = {},
    onUpdateMarqueeRect: (TimelineMarqueeRect?) -> Unit = {},
    onOpenRetimeBadgeMenu: (String, Offset) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val curDensity by rememberUpdatedState(density)
    val curTrack by rememberUpdatedState(track)
    val curClips by rememberUpdatedState(clips)
    val curTimeline by rememberUpdatedState(timeline)
    val curState by rememberUpdatedState(state)
    val curController by rememberUpdatedState(controller)
    val curPx by rememberUpdatedState(pxPerFrame.coerceAtLeast(0.01f))
    val curMediaById by rememberUpdatedState(mediaById)
    val curOnUpdateTrimHud by rememberUpdatedState(onUpdateTrimHud)
    val curOnOpenContextMenu by rememberUpdatedState(onOpenContextMenu)
    val curLaneTopY by rememberUpdatedState(laneTopYInStackPx)
    val curTrackVerticalBands by rememberUpdatedState(trackVerticalBands)
    val curOnUpdateDuplicateGhost by rememberUpdatedState(onUpdateDuplicateGhost)
    val curOnUpdateMarqueeRect by rememberUpdatedState(onUpdateMarqueeRect)
    val curOnOpenRetimeBadgeMenu by rememberUpdatedState(onOpenRetimeBadgeMenu)

    var hoverPos by remember { mutableStateOf<Offset?>(null) }
    var lastCanvasHeightPx by remember { mutableStateOf(54f) }
    var isAltModifierDown by remember { mutableStateOf(false) }
    var isMultiSelectModifierDown by remember { mutableStateOf(false) }
    var activeRubberBandHud by remember { mutableStateOf<RubberBandHudBadge?>(null) }

    val hoveredHit: TrackHoverHitResult? = remember(hoverPos, clips, track.type, track.index, pxPerFrame, state.editToolMode, lastCanvasHeightPx, track.isLocked) {
        val pos = hoverPos ?: return@remember null
        if (track.isLocked) return@remember null
        TimelineEditEngine.hitTestTrackPointerZone(
            clipsOnTrack = clips,
            trackType = track.type,
            trackIndex = track.index,
            pointerX = pos.x,
            pointerY = pos.y,
            laneHeightPx = lastCanvasHeightPx,
            pxPerFrame = pxPerFrame,
            toolMode = state.editToolMode
        )
    }

    val horizontalTrimPointerIcon = remember { PointerIcon(android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW) }
    val slipSlidePointerIcon = remember { PointerIcon(android.view.PointerIcon.TYPE_ALL_SCROLL) }
    val activePointerIcon: PointerIcon = when (hoveredHit?.kind) {
        TimelinePointerZoneKind.OUTGOING_RESIZE,
        TimelinePointerZoneKind.OUTGOING_RIPPLE,
        TimelinePointerZoneKind.CENTER_ROLL,
        TimelinePointerZoneKind.INCOMING_RESIZE,
        TimelinePointerZoneKind.INCOMING_RIPPLE,
        TimelinePointerZoneKind.FADE_IN_HANDLE,
        TimelinePointerZoneKind.FADE_OUT_HANDLE,
        TimelinePointerZoneKind.INLINE_KEYFRAME,
        TimelinePointerZoneKind.SPEED_POINT -> horizontalTrimPointerIcon
        TimelinePointerZoneKind.SLIP_UPPER,
        TimelinePointerZoneKind.SLIDE_LOWER -> slipSlidePointerIcon
        TimelinePointerZoneKind.BLADE_SPLIT -> PointerIcon.Crosshair
        TimelinePointerZoneKind.TRANSITION_BADGE -> PointerIcon.Hand
        else -> PointerIcon.Default
    }

    Canvas(
        modifier = modifier
            .background(if (track.isEnabled) ResolveColors.PanelBodyBg else Color(0xFF1C1C20))
            .clipToBounds()
            .pointerHoverIcon(activePointerIcon)
            // Non-consuming Initial-pass pointer hover & modifier-key tracker (zero interference with taps/drags/menus!) — タップやドラッグを妨げないInitialパス非消費ホバー＆修飾キー追跡
            .pointerInput(track.id) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        isAltModifierDown = event.keyboardModifiers.isAltPressed
                        isMultiSelectModifierDown = event.keyboardModifiers.isShiftPressed ||
                            event.keyboardModifiers.isCtrlPressed ||
                            event.keyboardModifiers.isMetaPressed
                        when (event.type) {
                            PointerEventType.Exit -> hoverPos = null
                            PointerEventType.Move,
                            PointerEventType.Enter,
                            PointerEventType.Press -> {
                                val ch = event.changes.firstOrNull()
                                if (ch != null && ch.position.x.isFinite() && ch.position.y.isFinite()) {
                                    lastCanvasHeightPx = size.height.coerceAtLeast(24).toFloat()
                                    hoverPos = ch.position
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
            // Right-Click (`desktopContextMenu`) directly targets Edit Points, Transitions, Clips, or Empty Gaps!
            .desktopContextMenu { clickPos ->
                val laneH = lastCanvasHeightPx.coerceAtLeast(24f)
                val zoneHit = if (!curTrack.isLocked) {
                    TimelineEditEngine.hitTestTrackPointerZone(
                        clipsOnTrack = curClips,
                        trackType = curTrack.type,
                        trackIndex = curTrack.index,
                        pointerX = clickPos.x,
                        pointerY = clickPos.y,
                        laneHeightPx = laneH,
                        pxPerFrame = curPx,
                        toolMode = curState.editToolMode
                    )
                } else null
                val ep = zoneHit?.toSelectedEditPoint()
                if (zoneHit?.isEditPointZone == true && ep != null) {
                    curController.updateUi {
                        it.copy(
                            selectedTimelineClipIds = emptySet(),
                            selectedEditPoint = ep,
                            selectedTimelineGap = null
                        )
                    }
                    curOnOpenContextMenu(clickPos, ep.cutFrame)
                } else {
                    val rawF = clickPos.x / curPx
                    val clickedFrame = (if (rawF.isFinite()) rawF.roundToLong() else 0L).coerceAtLeast(0L)
                    val hit = curClips.firstOrNull { clickedFrame in it.recordStartFrame until it.recordEndFrame }
                    if (hit != null) {
                        if (hit.id in curState.selectedTimelineClipIds) {
                            curController.updateUi {
                                it.copy(selectedEditPoint = null, selectedTimelineGap = null)
                            }
                        } else {
                            val effectiveLinked = curState.editLinkedSelection && !isAltModifierDown
                            val sel = if (effectiveLinked && hit.linkedClipId != null) {
                                setOf(hit.id, hit.linkedClipId)
                            } else {
                                setOf(hit.id)
                            }
                            curController.updateUi {
                                it.copy(
                                    selectedTimelineClipIds = sel,
                                    selectedEditPoint = null,
                                    selectedTimelineGap = null
                                )
                            }
                        }
                    } else {
                        val gap = if (!curTrack.isLocked) {
                            TimelineEditEngine.findGapAtFrame(curTimeline, curTrack.type, curTrack.index, clickedFrame)
                        } else null
                        curController.updateUi {
                            it.copy(
                                selectedTimelineClipIds = emptySet(),
                                selectedEditPoint = null,
                                selectedTimelineGap = gap
                            )
                        }
                    }
                    curOnOpenContextMenu(clickPos, clickedFrame)
                }
            }
            .pointerInput(track.id) {
                detectTapGestures(
                    onTap = { pos ->
                        val rawF = pos.x / curPx
                        val clickedFrame = (if (rawF.isFinite()) rawF.roundToLong() else 0L).coerceAtLeast(0L)
                        val laneH = size.height.toFloat().coerceAtLeast(24f)
                        val hit = curClips.firstOrNull { clickedFrame in it.recordStartFrame until it.recordEndFrame }

                        // 1a. Clickable `[100% ▾]` Retime dropdown badge on clip header (`when showRetimeControls == true`)
                        if (hit != null && hit.showRetimeControls) {
                            val clipX0 = hit.recordStartFrame * curPx
                            val clipW = (hit.durationFrames * curPx).coerceAtLeast(4f)
                            val headerH = min(14f, laneH * 0.34f).coerceAtLeast(13f)
                            if (clipW >= 38f) {
                                val badgeW = min(56f, clipW * 0.5f).coerceAtLeast(32f)
                                val badgeX1 = clipX0 + clipW - 3f
                                val badgeX0 = (badgeX1 - badgeW).coerceAtLeast(clipX0 + 2f)
                                if (pos.x in badgeX0..badgeX1 && pos.y in 0f..(headerH + 5f)) {
                                    val sel = if (curState.editLinkedSelection && !isAltModifierDown && hit.linkedClipId != null) {
                                        setOf(hit.id, hit.linkedClipId)
                                    } else setOf(hit.id)
                                    curController.updateUi {
                                        it.copy(
                                            selectedTimelineClipIds = sel,
                                            selectedEditPoint = null,
                                            selectedTimelineGap = null
                                        )
                                    }
                                    curOnOpenRetimeBadgeMenu(hit.id, pos)
                                    return@detectTapGestures
                                }
                            }
                        }

                        // 1b. Bottom-right inline Curve (`[∿]`) and Inline Keyframe (`[◇]`) icon badges on clip
                        if (hit != null) {
                            val x1 = hit.recordEndFrame * curPx
                            if ((x1 - hit.recordStartFrame * curPx) >= 56f && pos.y >= laneH - 18f && pos.x >= x1 - 34f) {
                                val toggleCurve = pos.x >= x1 - 17f
                                val tlId = curTimeline.id
                                curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id != tlId) tl else tl.copy(
                                                clips = tl.clips.map { c ->
                                                    if (c.id != hit.id) c else if (toggleCurve) {
                                                        c.copy(showInlineCurves = !c.showInlineCurves)
                                                    } else {
                                                        c.copy(showInlineKeyframes = !c.showInlineKeyframes)
                                                    }
                                                }
                                            )
                                        }
                                    )
                                }
                                return@detectTapGestures
                            }
                        }

                        // 2. Blade Mode (`B`) razor split — ブレードモード(B)でのレーザー分割
                        if (curState.editToolMode == EditToolMode.BLADE && !curTrack.isLocked && hit != null) {
                            val effectiveLinked = curState.editLinkedSelection && !isAltModifierDown
                            val targets = if (effectiveLinked && hit.linkedClipId != null) {
                                setOf(hit.id, hit.linkedClipId)
                            } else {
                                setOf(hit.id)
                            }
                            val tlId = curTimeline.id
                            curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Blade Split '${hit.name}'") { proj ->
                                proj.copy(
                                    timelines = proj.timelines.map { tl ->
                                        if (tl.id == tlId) {
                                            TimelineEditEngine.bladeSplitAtFrame(
                                                timeline = tl,
                                                frame = clickedFrame,
                                                selectedClipIds = targets,
                                                expandLinked = effectiveLinked
                                            )
                                        } else tl
                                    }
                                )
                            }
                            return@detectTapGestures
                        }

                        // 3. Direct Edit-Point (`[ Out | Roll | In ]`) & Transition Badge click selection — 編集点（アウト・ロール・イン）およびトランジションバッジの直接選択
                        if (!curTrack.isLocked) {
                            val zoneHit = TimelineEditEngine.hitTestTrackPointerZone(
                                clipsOnTrack = curClips,
                                trackType = curTrack.type,
                                trackIndex = curTrack.index,
                                pointerX = pos.x,
                                pointerY = pos.y,
                                laneHeightPx = laneH,
                                pxPerFrame = curPx,
                                toolMode = curState.editToolMode
                            )
                            val rawEp = zoneHit.toSelectedEditPoint()
                            if (zoneHit.isEditPointZone && rawEp != null) {
                                val ep = rawEp.copy(unlinkedOverride = isAltModifierDown)
                                val openTrInspector = zoneHit.kind == TimelinePointerZoneKind.TRANSITION_BADGE
                                curController.updateUi { ui ->
                                    ui.copy(
                                        selectedTimelineClipIds = emptySet(),
                                        selectedEditPoint = ep,
                                        selectedTimelineGap = null,
                                        unlinkedSelectionOverride = isAltModifierDown,
                                        editShowInspector = if (openTrInspector) true else ui.editShowInspector,
                                        editInspectorTab = if (openTrInspector) "Transition" else ui.editInspectorTab,
                                        statusBannerMessage = "Selected ${ep.side.label} ${ep.side.bracketGlyph} at frame ${ep.cutFrame}"
                                    )
                                }
                                return@detectTapGestures
                            }
                        }

                        // 3b. `Alt + Click` on Audio Volume Line (`-60..+12 dB`) or Video Opacity Line (`0..100%`) inserts/toggles KeyframePoint
                        // ONLY runs when `hit.id in curState.selectedTimelineClipIds` AND pointer is within `3.5.dp` of `yLine`!
                        if (hit != null &&
                            hit.id in curState.selectedTimelineClipIds &&
                            isAltModifierDown &&
                            !curTrack.isLocked &&
                            (curTrack.type == TrackType.AUDIO || curTrack.type == TrackType.VIDEO)
                        ) {
                            val rbSpec = resolveClipRubberBandSpec(hit, curTrack.type, laneH)
                            if (rbSpec != null) {
                                val localOff = ((pos.x - hit.recordStartFrame * curPx) / curPx)
                                    .takeIf { it.isFinite() }?.roundToLong()
                                    ?.coerceIn(0L, hit.durationFrames.coerceAtLeast(1L)) ?: 0L
                                val evalVal = evaluateRubberBandAtOffset(rbSpec, localOff)
                                val yLine = rubberBandValueToY(rbSpec, evalVal)
                                val lineTolPx = with(curDensity) { 3.5.dp.toPx() }
                                if (abs(pos.y - yLine) <= lineTolPx) {
                                    val diamondTolPx = with(curDensity) { 8.dp.toPx() }
                                    val hitExisting = rbSpec.points.minByOrNull { kp ->
                                        val kx = (hit.recordStartFrame + kp.frameOffset) * curPx
                                        val ky = rubberBandValueToY(rbSpec, kp.value)
                                        val dx = pos.x - kx
                                        val dy = pos.y - ky
                                        dx * dx + dy * dy
                                    }?.takeIf { kp ->
                                        val kx = (hit.recordStartFrame + kp.frameOffset) * curPx
                                        val ky = rubberBandValueToY(rbSpec, kp.value)
                                        val dx = pos.x - kx
                                        val dy = pos.y - ky
                                        dx * dx + dy * dy <= diamondTolPx * diamondTolPx
                                    }
                                    val tlId = curTimeline.id
                                    val pKey = rbSpec.paramKey
                                    curController.mutateProject(
                                        UndoStackDomain.TIMELINE_EDITORIAL,
                                        if (hitExisting != null) "Removed Keyframe on '${hit.name}'" else "Added Keyframe on '${hit.name}'"
                                    ) { proj ->
                                        proj.copy(timelines = proj.timelines.map { tl ->
                                            if (tl.id != tlId) tl else tl.copy(
                                                clips = tl.clips.map { c ->
                                                    if (c.id != hit.id) c else {
                                                        val curList = c.keyframes[pKey].orEmpty()
                                                        val nextList = if (hitExisting != null) {
                                                            curList.filterNot { it.frameOffset == hitExisting.frameOffset }
                                                        } else {
                                                            val frameTol = max(1L, (4f / curPx).roundToLong())
                                                            (curList.filterNot { abs(it.frameOffset - localOff) <= frameTol } +
                                                                KeyframePoint(localOff, evalVal, "Linear"))
                                                                .sortedBy { it.frameOffset }
                                                        }
                                                        val nextMap = if (nextList.isEmpty()) {
                                                            c.keyframes - pKey
                                                        } else {
                                                            c.keyframes + (pKey to nextList)
                                                        }
                                                        c.copy(keyframes = nextMap)
                                                    }
                                                }
                                            )
                                        })
                                    }
                                    return@detectTapGestures
                                }
                            }
                        }

                        // 4. Clip Body selection (`Shift/Ctrl/Cmd + Click` multi-select; `Alt+Click` overrides Linked Selection!) — クリップ本体選択（複数選択およびAltクリック一時リンク解除対応）
                        if (hit != null) {
                            val altUnlink = isAltModifierDown && curState.editLinkedSelection
                            val effectiveLinked = curState.editLinkedSelection && !isAltModifierDown
                            val sel = if (effectiveLinked && hit.linkedClipId != null) {
                                setOf(hit.id, hit.linkedClipId)
                            } else {
                                setOf(hit.id)
                            }
                            if (isMultiSelectModifierDown) {
                                val existing = curState.selectedTimelineClipIds
                                val nextSel = if (hit.id in existing) existing - sel else existing + sel
                                curController.updateUi {
                                    it.copy(
                                        selectedTimelineClipIds = nextSel,
                                        unlinkedSelectionOverride = altUnlink,
                                        selectedEditPoint = null,
                                        selectedTimelineGap = null
                                    )
                                }
                            } else {
                                curController.updateUi {
                                    it.copy(
                                        selectedTimelineClipIds = sel,
                                        unlinkedSelectionOverride = altUnlink,
                                        selectedEditPoint = null,
                                        selectedTimelineGap = null
                                    )
                                }
                            }
                        } else {
                            // 5. Empty Space (Gap) click highlights gap & seeks playhead — 空きスペース（ギャップ）クリックによるギャップ強調選択＆プレイヘッド移動
                            val gap = if (!curTrack.isLocked) {
                                TimelineEditEngine.findGapAtFrame(curTimeline, curTrack.type, curTrack.index, clickedFrame)
                            } else null
                            curController.updateUi {
                                it.copy(
                                    selectedTimelineClipIds = emptySet(),
                                    unlinkedSelectionOverride = false,
                                    selectedEditPoint = null,
                                    selectedTimelineGap = gap
                                )
                            }
                            curController.seekTimelineFrame(clickedFrame)
                        }
                    },
                    onDoubleTap = { pos ->
                        val laneH = size.height.toFloat().coerceAtLeast(24f)
                        val zoneHit = TimelineEditEngine.hitTestTrackPointerZone(
                            clipsOnTrack = curClips,
                            trackType = curTrack.type,
                            trackIndex = curTrack.index,
                            pointerX = pos.x,
                            pointerY = pos.y,
                            laneHeightPx = laneH,
                            pxPerFrame = curPx,
                            toolMode = curState.editToolMode
                        )
                        val ep = zoneHit.toSelectedEditPoint()
                        if (zoneHit.isEditPointZone && ep != null) {
                            curController.seekTimelineFrame(ep.cutFrame)
                            curController.updateUi {
                                it.copy(
                                    selectedTimelineClipIds = emptySet(),
                                    selectedEditPoint = ep.copy(isTransitionSelected = true),
                                    selectedTimelineGap = null,
                                    editShowInspector = true,
                                    editInspectorTab = "Transition"
                                )
                            }
                            return@detectTapGestures
                        }

                        val rawF = pos.x / curPx
                        val clickedFrame = (if (rawF.isFinite()) rawF.roundToLong() else 0L).coerceAtLeast(0L)
                        val hit = curClips.firstOrNull { clickedFrame in it.recordStartFrame until it.recordEndFrame }
                            ?: return@detectTapGestures
                        val mItem = hit.mediaPoolItemId?.let { curMediaById[it] }
                        val childTlId = mItem?.linkedTimelineId
                        if (childTlId != null && (mItem.type == MediaItemType.COMPOUND_CLIP || mItem.type == MediaItemType.TIMELINE)) {
                            val parentId = curTimeline.id
                            curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Opened '${hit.name}' in Timeline") { proj ->
                                proj.copy(activeTimelineId = childTlId)
                            }
                            curController.updateUi { ui ->
                                ui.copy(timelineStackBreadcrumbs = ui.timelineStackBreadcrumbs + parentId)
                            }
                        } else if (hit.trackType == TrackType.SUBTITLE || hit.generatorType != null) {
                            curController.updateUi {
                                it.copy(
                                    selectedTimelineClipIds = setOf(hit.id),
                                    selectedEditPoint = null,
                                    selectedTimelineGap = null,
                                    editShowInspector = true,
                                    editInspectorTab = "Video"
                                )
                            }
                        }
                    }
                )
            }
            .pointerInput(track.id) {
                var dragClipId: String? = null
                // Modes: "LEFT_RESIZE", "RIGHT_RESIZE", "LEFT_RIPPLE", "RIGHT_RIPPLE", "LEFT_ROLL", "RIGHT_ROLL",
                //        "SLIP", "SLIDE", "MOVE", "DUPLICATE", "MARQUEE", "RUBBER_BAND", "FADE_IN", "FADE_OUT",
                //        "INLINE_KF", "SPEED_PT", "TRANSITION_RESIZE"
                var dragMode = "MOVE"
                var dragEditPoint: SelectedEditPoint? = null
                var dragLinkedOverride = true
                var startRecordFrame = 0L
                var startTrackIndex = 1
                var startFadeFrames = 0L
                var startTransitionDurFrames = 24L
                var startTransitionSpec: TransitionSpec? = null
                var transitionDragSign = 1L
                var continuousEditDragOpen = false
                var dragKfKey: String? = null
                var dragKfOffset: Long = 0L
                var dragSpeedPtIdx: Int = -1
                var accumStepPx = 0f
                var totalDeltaPx = 0f
                var totalDeltaY = 0f
                var dupPreviewStartFrame = 0L
                var dupPreviewTrackIndex = 1
                var marqueeStartPos = Offset.Zero
                var marqueeBaseIds: Set<String> = emptySet()
                var rbParamKey = "audioVolumeDb"
                var rbDraggingDiamond = false
                var rbDiamondOffset = 0L
                var dragMoveGroupIds = emptySet<String>()

                detectDragGestures(
                    onDragStart = { startPos ->
                        continuousEditDragOpen = false
                        val laneH = size.height.coerceAtLeast(24).toFloat()
                        val zoneHit = if (!curTrack.isLocked) {
                            TimelineEditEngine.hitTestTrackPointerZone(
                                clipsOnTrack = curClips,
                                trackType = curTrack.type,
                                trackIndex = curTrack.index,
                                pointerX = startPos.x,
                                pointerY = startPos.y,
                                laneHeightPx = laneH,
                                pxPerFrame = curPx,
                                toolMode = curState.editToolMode
                            )
                        } else null

                        val hit = zoneHit?.primaryClipId?.let { id -> curClips.firstOrNull { it.id == id } }
                            ?: curClips.firstOrNull { c ->
                                val x0 = c.recordStartFrame * curPx
                                val x1 = c.recordEndFrame * curPx
                                val margin = if (curTrack.isLocked) 0f else 6f
                                startPos.x in (x0 - margin)..(x1 + margin)
                            }

                        // Empty Space Drag -> Marquee / Lasso Box Selection across frames & tracks
                        if (hit == null && zoneHit?.isEditPointZone != true) {
                            dragMode = "MARQUEE"
                            dragClipId = null
                            marqueeStartPos = startPos
                            marqueeBaseIds = if (isMultiSelectModifierDown) curState.selectedTimelineClipIds else emptySet()
                            val startYStack = curLaneTopY + startPos.y
                            curOnUpdateMarqueeRect(TimelineMarqueeRect(startPos.x, startYStack, startPos.x, startYStack))
                            curController.updateUi {
                                it.copy(
                                    selectedTimelineClipIds = marqueeBaseIds,
                                    selectedEditPoint = null,
                                    selectedTimelineGap = null
                                )
                            }
                            return@detectDragGestures
                        }

                        if (curTrack.isLocked || zoneHit == null || hit == null) {
                            dragClipId = null
                            return@detectDragGestures
                        }

                        // Check On-Clip Audio Volume / Video Opacity Rubber-Band Line or Keyframe Diamond hit
                        if (curState.editToolMode == EditToolMode.SELECTION &&
                            !isAltModifierDown &&
                            !zoneHit.isEditPointZone &&
                            zoneHit.kind != TimelinePointerZoneKind.FADE_IN_HANDLE &&
                            zoneHit.kind != TimelinePointerZoneKind.FADE_OUT_HANDLE &&
                            zoneHit.kind != TimelinePointerZoneKind.INLINE_KEYFRAME &&
                            zoneHit.kind != TimelinePointerZoneKind.SPEED_POINT
                        ) {
                            val rbSpec = resolveClipRubberBandSpec(hit, curTrack.type, laneH)
                            if (rbSpec != null) {
                                val hitX0 = hit.recordStartFrame * curPx
                                val hitX1 = hit.recordEndFrame * curPx
                                val diamondTolPx = 8.dp.toPx()
                                val lineTolPx = 6.dp.toPx()
                                val hitDiamond = rbSpec.points.minByOrNull { kp ->
                                    val kx = (hit.recordStartFrame + kp.frameOffset) * curPx
                                    val ky = rubberBandValueToY(rbSpec, kp.value)
                                    val dx = startPos.x - kx
                                    val dy = startPos.y - ky
                                    dx * dx + dy * dy
                                }?.takeIf { kp ->
                                    val kx = (hit.recordStartFrame + kp.frameOffset) * curPx
                                    val ky = rubberBandValueToY(rbSpec, kp.value)
                                    val dx = startPos.x - kx
                                    val dy = startPos.y - ky
                                    dx * dx + dy * dy <= diamondTolPx * diamondTolPx
                                }
                                val localOffStart = ((startPos.x - hitX0) / curPx)
                                    .takeIf { it.isFinite() }?.roundToLong()
                                    ?.coerceIn(0L, hit.durationFrames.coerceAtLeast(1L)) ?: 0L
                                val startVal = evaluateRubberBandAtOffset(rbSpec, localOffStart)
                                val lineYStart = rubberBandValueToY(rbSpec, startVal)
                                val nearLine = (hitX1 - hitX0) >= 20f &&
                                    startPos.x in (hitX0 + 8f)..(hitX1 - 8f) &&
                                    abs(startPos.y - lineYStart) <= lineTolPx

                                if (hitDiamond != null || nearLine) {
                                    dragClipId = hit.id
                                    dragMode = "RUBBER_BAND"
                                    rbParamKey = rbSpec.paramKey
                                    rbDraggingDiamond = hitDiamond != null
                                    rbDiamondOffset = hitDiamond?.frameOffset ?: localOffStart
                                    accumStepPx = 0f
                                    totalDeltaPx = 0f
                                    totalDeltaY = 0f
                                    val hudVal = hitDiamond?.value ?: startVal
                                    val hudText = if (curTrack.type == TrackType.AUDIO) {
                                        String.format(Locale.US, "%+.1f dB", hudVal)
                                    } else {
                                        "${hudVal.roundToInt()}%"
                                    }
                                    activeRubberBandHud = RubberBandHudBadge(startPos.x, rubberBandValueToY(rbSpec, hudVal), hudText)
                                    val rbUnlinked = curState.unlinkedSelectionOverride && hit.id in curState.selectedTimelineClipIds
                                    val sel = if (curState.editLinkedSelection && !rbUnlinked && hit.linkedClipId != null) {
                                        setOf(hit.id, hit.linkedClipId)
                                    } else setOf(hit.id)
                                    curController.updateUi {
                                        it.copy(
                                            selectedTimelineClipIds = sel,
                                            unlinkedSelectionOverride = curState.unlinkedSelectionOverride && rbUnlinked,
                                            selectedEditPoint = null,
                                            selectedTimelineGap = null
                                        )
                                    }
                                    continuousEditDragOpen = true
                                    curController.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                                    return@detectDragGestures
                                }
                            }
                        }

                        if (curState.editPositionLock) {
                            dragClipId = null
                            return@detectDragGestures
                        }

                        dragClipId = hit.id
                        val singleUnlinkedSelected = curState.unlinkedSelectionOverride && hit.id in curState.selectedTimelineClipIds
                        dragLinkedOverride = curState.editLinkedSelection && !isAltModifierDown && !singleUnlinkedSelected
                        dragEditPoint = zoneHit.toSelectedEditPoint()?.copy(
                            unlinkedOverride = isAltModifierDown || singleUnlinkedSelected
                        )
                        startRecordFrame = hit.recordStartFrame
                        startTrackIndex = hit.trackIndex
                        dupPreviewStartFrame = hit.recordStartFrame
                        dupPreviewTrackIndex = hit.trackIndex
                        accumStepPx = 0f
                        totalDeltaPx = 0f
                        totalDeltaY = 0f
                        dragKfKey = null
                        dragSpeedPtIdx = -1

                        when (zoneHit.kind) {
                            TimelinePointerZoneKind.BLADE_SPLIT -> {
                                dragClipId = null
                                return@detectDragGestures
                            }
                            TimelinePointerZoneKind.INLINE_KEYFRAME -> {
                                dragMode = "INLINE_KF"
                                dragKfKey = zoneHit.keyframeParamKey
                                dragKfOffset = zoneHit.keyframeFrameOffset
                            }
                            TimelinePointerZoneKind.SPEED_POINT -> {
                                dragMode = "SPEED_PT"
                                dragSpeedPtIdx = zoneHit.speedPointIndex
                            }
                            TimelinePointerZoneKind.FADE_IN_HANDLE -> {
                                dragMode = "FADE_IN"
                                startFadeFrames = hit.properties.fadeInFrames
                            }
                            TimelinePointerZoneKind.FADE_OUT_HANDLE -> {
                                dragMode = "FADE_OUT"
                                startFadeFrames = hit.properties.fadeOutFrames
                            }
                            TimelinePointerZoneKind.TRANSITION_BADGE -> {
                                dragMode = "TRANSITION_RESIZE"
                                val inC = zoneHit.incomingClipId?.let { id -> curClips.firstOrNull { it.id == id } }
                                val outC = zoneHit.outgoingClipId?.let { id -> curClips.firstOrNull { it.id == id } }
                                val trSpec = inC?.startTransition ?: outC?.endTransition ?: hit.startTransition ?: hit.endTransition
                                    ?: TransitionSpec(durationFrames = 24L)
                                startTransitionSpec = trSpec
                                startTransitionDurFrames = trSpec.durationFrames
                                val cutX = zoneHit.cutFrame * curPx
                                transitionDragSign = when {
                                    inC != null && outC == null -> 1L
                                    outC != null && inC == null -> -1L
                                    startPos.x >= cutX -> 2L
                                    else -> -2L
                                }
                            }
                            TimelinePointerZoneKind.CENTER_ROLL -> {
                                // Works in BOTH Selection Mode (`A`) AND Trim Edit Mode (`T`)
                                if (zoneHit.outgoingClipId != null) {
                                    dragClipId = zoneHit.outgoingClipId
                                    dragMode = "RIGHT_ROLL"
                                } else {
                                    dragClipId = zoneHit.incomingClipId ?: hit.id
                                    dragMode = "LEFT_ROLL"
                                }
                            }
                            TimelinePointerZoneKind.OUTGOING_RIPPLE -> {
                                dragClipId = zoneHit.outgoingClipId ?: hit.id
                                dragMode = "RIGHT_RIPPLE"
                            }
                            TimelinePointerZoneKind.OUTGOING_RESIZE -> {
                                dragClipId = zoneHit.outgoingClipId ?: hit.id
                                dragMode = "RIGHT_RESIZE"
                            }
                            TimelinePointerZoneKind.INCOMING_RIPPLE -> {
                                dragClipId = zoneHit.incomingClipId ?: hit.id
                                dragMode = "LEFT_RIPPLE"
                            }
                            TimelinePointerZoneKind.INCOMING_RESIZE -> {
                                dragClipId = zoneHit.incomingClipId ?: hit.id
                                dragMode = "LEFT_RESIZE"
                            }
                            TimelinePointerZoneKind.SLIP_UPPER -> dragMode = "SLIP"
                            TimelinePointerZoneKind.SLIDE_LOWER -> dragMode = "SLIDE"
                            else -> {
                                if (isAltModifierDown) {
                                    dragMode = "DUPLICATE"
                                    dragLinkedOverride = curState.editLinkedSelection
                                    curOnUpdateDuplicateGhost(
                                        DuplicateClipGhost(
                                            sourceClipId = hit.id,
                                            clipName = hit.name,
                                            trackType = hit.trackType,
                                            targetTrackIndex = hit.trackIndex,
                                            targetStartFrame = hit.recordStartFrame,
                                            durationFrames = hit.durationFrames
                                        )
                                    )
                                } else {
                                    dragMode = "MOVE"
                                }
                            }
                        }

                        if (dragMode != "DUPLICATE") {
                            continuousEditDragOpen = true
                            curController.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                        }

                        val epSel = dragEditPoint
                        if (epSel != null && zoneHit.isEditPointZone) {
                            dragMoveGroupIds = emptySet()
                            curController.updateUi {
                                it.copy(
                                    selectedTimelineClipIds = emptySet(),
                                    selectedEditPoint = epSel,
                                    selectedTimelineGap = null
                                )
                            }
                        } else {
                            // Preserve multi-clip selection when starting a drag on an already-selected clip!
                            val preserveMultiSelection = dragMode == "MOVE" &&
                                hit.id in curState.selectedTimelineClipIds &&
                                curState.selectedTimelineClipIds.size > 1
                            val sel = if (preserveMultiSelection) {
                                TimelineEditEngine.expandWithLinkedIfEnabled(
                                    curTimeline,
                                    curState.selectedTimelineClipIds,
                                    dragLinkedOverride
                                )
                            } else if (dragLinkedOverride && hit.linkedClipId != null) {
                                setOf(hit.id, hit.linkedClipId)
                            } else {
                                setOf(hit.id)
                            }
                            dragMoveGroupIds = sel
                            curController.updateUi {
                                it.copy(
                                    selectedTimelineClipIds = sel,
                                    unlinkedSelectionOverride = curState.unlinkedSelectionOverride && !dragLinkedOverride,
                                    selectedEditPoint = null,
                                    selectedTimelineGap = null
                                )
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        if (dragMode == "MARQUEE") {
                            change.consume()
                            val startYStack = curLaneTopY + marqueeStartPos.y
                            val curYStack = curLaneTopY + change.position.y
                            curOnUpdateMarqueeRect(
                                TimelineMarqueeRect(
                                    startX = marqueeStartPos.x,
                                    startYInStack = startYStack,
                                    currentX = change.position.x,
                                    currentYInStack = curYStack
                                )
                            )
                            val minX = min(marqueeStartPos.x, change.position.x).coerceAtLeast(0f)
                            val maxX = max(marqueeStartPos.x, change.position.x).coerceAtLeast(minX)
                            val minFrame = floor(minX / curPx).toLong().coerceAtLeast(0L)
                            val maxFrame = ceil(maxX / curPx).toLong().coerceAtLeast(minFrame)
                            val minYStack = min(startYStack, curYStack)
                            val maxYStack = max(startYStack, curYStack)

                            val bands = curTrackVerticalBands
                            val hitTrackKeys: Set<Pair<TrackType, Int>> = if (bands.isNotEmpty()) {
                                bands.filter { (_, range) -> range.endInclusive >= minYStack && range.start <= maxYStack }
                                    .map { (tr, _) -> tr.type to tr.index }
                                    .toSet()
                                    .ifEmpty { setOf(curTrack.type to curTrack.index) }
                            } else {
                                setOf(curTrack.type to curTrack.index)
                            }

                            val tl = curTimeline
                            val effectiveLinked = curState.editLinkedSelection && !isAltModifierDown
                            val boxIds = buildSet {
                                tl.clips.forEach { c ->
                                    if ((c.trackType to c.trackIndex) in hitTrackKeys &&
                                        c.recordEndFrame > minFrame && c.recordStartFrame <= maxFrame
                                    ) {
                                        add(c.id)
                                        if (effectiveLinked && c.linkedClipId != null) {
                                            add(c.linkedClipId)
                                        }
                                    }
                                }
                            }
                            val combined = marqueeBaseIds + boxIds
                            if (combined != curState.selectedTimelineClipIds) {
                                curController.updateUi {
                                    it.copy(
                                        selectedTimelineClipIds = combined,
                                        selectedEditPoint = null,
                                        selectedTimelineGap = null
                                    )
                                }
                            }
                            return@detectDragGestures
                        }

                        val activeId = dragClipId ?: return@detectDragGestures
                        change.consume()
                        if (dragAmount.x.isFinite()) {
                            accumStepPx += dragAmount.x
                            totalDeltaPx += dragAmount.x
                        }
                        if (dragAmount.y.isFinite()) {
                            totalDeltaY += dragAmount.y
                        }
                        if (change.position.x.isFinite() && change.position.y.isFinite()) {
                            hoverPos = change.position
                        }

                        val tl = curTimeline
                        val liveClip = tl.clips.firstOrNull { it.id == activeId } ?: return@detectDragGestures
                        val linkedOn = dragLinkedOverride
                        val totalFrameDelta = (totalDeltaPx / curPx).takeIf { it.isFinite() }?.roundToLong() ?: 0L

                        when (dragMode) {
                            "RUBBER_BAND" -> {
                                val laneHeightPx = size.height.coerceAtLeast(24).toFloat()
                                val liveSpec = resolveClipRubberBandSpec(liveClip, curTrack.type, laneHeightPx)
                                    ?: return@detectDragGestures
                                val clampedY = change.position.y.coerceIn(liveSpec.topY, liveSpec.botY)
                                val newVal = rubberBandYToValue(liveSpec, clampedY)
                                val isAudio = curTrack.type == TrackType.AUDIO

                                if (rbDraggingDiamond) {
                                    val nextOff = ((change.position.x - liveClip.recordStartFrame * curPx) / curPx)
                                        .takeIf { it.isFinite() }?.roundToLong()
                                        ?.coerceIn(0L, liveClip.durationFrames.coerceAtLeast(1L)) ?: rbDiamondOffset
                                    val oldOff = rbDiamondOffset
                                    rbDiamondOffset = nextOff
                                    curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                        proj.copy(timelines = proj.timelines.map { t ->
                                            if (t.id != tl.id) t else t.copy(
                                                clips = t.clips.map { c ->
                                                    if (c.id != activeId) c else {
                                                        val list = c.keyframes[rbParamKey].orEmpty()
                                                        val updated = (list.filterNot { it.frameOffset == oldOff || it.frameOffset == nextOff } +
                                                            KeyframePoint(nextOff, newVal, "Linear")).sortedBy { it.frameOffset }
                                                        val nextProps = if (updated.size == 1) {
                                                            if (isAudio) c.properties.copy(audioVolumeDb = newVal)
                                                            else c.properties.copy(opacity = newVal)
                                                        } else c.properties
                                                        c.copy(properties = nextProps, keyframes = c.keyframes + (rbParamKey to updated))
                                                    }
                                                }
                                            )
                                        })
                                    }
                                } else {
                                    val curList = liveClip.keyframes[rbParamKey].orEmpty().sortedBy { it.frameOffset }
                                    if (curList.isEmpty()) {
                                        curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                            proj.copy(timelines = proj.timelines.map { t ->
                                                if (t.id != tl.id) t else t.copy(
                                                    clips = t.clips.map { c ->
                                                        if (c.id != activeId) c else {
                                                            val nextProps = if (isAudio) {
                                                                c.properties.copy(audioVolumeDb = newVal)
                                                            } else {
                                                                c.properties.copy(opacity = newVal)
                                                            }
                                                            c.copy(properties = nextProps)
                                                        }
                                                    }
                                                )
                                            })
                                        }
                                    } else {
                                        val curEval = evaluateRubberBandAtOffset(liveSpec, rbDiamondOffset)
                                        val deltaVal = newVal - curEval
                                        val prevKf = curList.lastOrNull { it.frameOffset <= rbDiamondOffset }
                                        val nextKf = curList.firstOrNull { it.frameOffset >= rbDiamondOffset }
                                        val targetOffsets = setOfNotNull(prevKf?.frameOffset, nextKf?.frameOffset)
                                        curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                            proj.copy(timelines = proj.timelines.map { t ->
                                                if (t.id != tl.id) t else t.copy(
                                                    clips = t.clips.map { c ->
                                                        if (c.id != activeId) c else {
                                                            val list = c.keyframes[rbParamKey].orEmpty()
                                                            val updated = list.map { kp ->
                                                                if (kp.frameOffset in targetOffsets) {
                                                                    kp.copy(value = (kp.value + deltaVal).coerceIn(liveSpec.minVal, liveSpec.maxVal))
                                                                } else kp
                                                            }
                                                            c.copy(keyframes = c.keyframes + (rbParamKey to updated))
                                                        }
                                                    }
                                                )
                                            })
                                        }
                                    }
                                }
                                val hudText = if (isAudio) {
                                    String.format(Locale.US, "%+.1f dB", newVal)
                                } else {
                                    "${newVal.roundToInt()}%"
                                }
                                activeRubberBandHud = RubberBandHudBadge(change.position.x, clampedY, hudText)
                                return@detectDragGestures
                            }

                            "FADE_IN", "FADE_OUT" -> {
                                val nextFade = if (dragMode == "FADE_IN") {
                                    val maxIn = (liveClip.durationFrames - liveClip.properties.fadeOutFrames).coerceAtLeast(0L)
                                    (startFadeFrames + totalFrameDelta).coerceIn(0L, maxIn)
                                } else {
                                    val maxOut = (liveClip.durationFrames - liveClip.properties.fadeInFrames).coerceAtLeast(0L)
                                    (startFadeFrames - totalFrameDelta).coerceIn(0L, maxOut)
                                }
                                curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(timelines = proj.timelines.map { t ->
                                        if (t.id != tl.id) t else t.copy(
                                            clips = t.clips.map { c ->
                                                if (c.id != activeId) c else if (dragMode == "FADE_IN") {
                                                    c.copy(properties = c.properties.copy(fadeInFrames = nextFade))
                                                } else {
                                                    c.copy(properties = c.properties.copy(fadeOutFrames = nextFade))
                                                }
                                            }
                                        )
                                    })
                                }
                                return@detectDragGestures
                            }

                            "INLINE_KF" -> {
                                val kKey = dragKfKey ?: return@detectDragGestures
                                val stepFrames = (accumStepPx / curPx).takeIf { it.isFinite() }?.roundToLong() ?: 0L
                                if (stepFrames == 0L) return@detectDragGestures
                                accumStepPx -= stepFrames * curPx
                                val nextOff = (dragKfOffset + stepFrames).coerceIn(0L, liveClip.durationFrames.coerceAtLeast(1L))
                                val oldOff = dragKfOffset
                                dragKfOffset = nextOff
                                curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(timelines = proj.timelines.map { t ->
                                        if (t.id != tl.id) t else t.copy(
                                            clips = t.clips.map { c ->
                                                if (c.id != activeId) c else {
                                                    val list = c.keyframes[kKey].orEmpty()
                                                    val targetPt = list.firstOrNull { it.frameOffset == oldOff } ?: return@map c
                                                    val updated = (list.filterNot { it.frameOffset == oldOff || it.frameOffset == nextOff } +
                                                        targetPt.copy(frameOffset = nextOff)).sortedBy { it.frameOffset }
                                                    c.copy(keyframes = c.keyframes + (kKey to updated))
                                                }
                                            }
                                        )
                                    })
                                }
                                return@detectDragGestures
                            }

                            "SPEED_PT" -> {
                                val pt = liveClip.speedPoints.getOrNull(dragSpeedPtIdx) ?: return@detectDragGestures
                                val stepFrames = (accumStepPx / curPx).takeIf { it.isFinite() }?.roundToLong() ?: 0L
                                if (stepFrames == 0L) return@detectDragGestures
                                accumStepPx -= stepFrames * curPx
                                val nextOff = (pt.timelineOffsetFrames + stepFrames)
                                    .coerceIn(1L, (liveClip.durationFrames - 1L).coerceAtLeast(1L))
                                curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(timelines = proj.timelines.map { t ->
                                        if (t.id != tl.id) t else TimelineEditEngine.moveSpeedPoint(
                                            timeline = t,
                                            clipId = activeId,
                                            speedPointIndex = dragSpeedPtIdx,
                                            newTimelineOffsetFrames = nextOff,
                                            adjustSegmentSpeed = false,
                                            retimeLinked = dragLinkedOverride
                                        )
                                    })
                                }
                                return@detectDragGestures
                            }

                            "TRANSITION_RESIZE" -> {
                                val ep = dragEditPoint ?: return@detectDragGestures
                                val baseTr = startTransitionSpec ?: TransitionSpec(durationFrames = startTransitionDurFrames)
                                val nextDur = (startTransitionDurFrames + totalFrameDelta * transitionDragSign).coerceAtLeast(2L)
                                curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(timelines = proj.timelines.map { t ->
                                        if (t.id != tl.id) t else TimelineEditEngine.applyTransitionAtEditPoint(
                                            timeline = t,
                                            editPoint = ep,
                                            transition = baseTr.copy(durationFrames = nextDur),
                                            applyLinkedAudioCrossfade = curTrack.type == TrackType.VIDEO && linkedOn
                                        )
                                    })
                                }
                                return@detectDragGestures
                            }

                            "DUPLICATE" -> {
                                val laneHeightPx = size.height.coerceAtLeast(24).toFloat()
                                val trackStep = if (curTrack.type != TrackType.SUBTITLE) {
                                    (totalDeltaY / (laneHeightPx * 0.9f)).roundToInt()
                                } else 0

                                var candidateStart = (startRecordFrame + totalFrameDelta).coerceAtLeast(0L)
                                if (curState.editSnappingEnabled) {
                                    val snapThresh = (8f / curPx).roundToLong().coerceAtLeast(1L)
                                    val snapTargets = buildList {
                                        add(0L)
                                        add(tl.playheadFrame)
                                        tl.markers.forEach { add(it.frameId) }
                                        tl.clips.forEach { other ->
                                            add(other.recordStartFrame)
                                            add(other.recordEndFrame)
                                        }
                                    }
                                    val nearHead = snapTargets.minByOrNull { abs(it - candidateStart) }
                                    val nearTail = snapTargets.minByOrNull { abs(it - (candidateStart + liveClip.durationFrames)) }
                                    if (nearHead != null && abs(nearHead - candidateStart) <= snapThresh) {
                                        candidateStart = nearHead
                                    } else if (nearTail != null && abs(nearTail - (candidateStart + liveClip.durationFrames)) <= snapThresh) {
                                        candidateStart = (nearTail - liveClip.durationFrames).coerceAtLeast(0L)
                                    }
                                }

                                val nextTrackIdx = when {
                                    trackStep == 0 -> startTrackIndex
                                    liveClip.trackType == TrackType.VIDEO -> (startTrackIndex - trackStep).coerceAtLeast(1)
                                    liveClip.trackType == TrackType.AUDIO -> (startTrackIndex + trackStep).coerceAtLeast(1)
                                    else -> startTrackIndex
                                }
                                dupPreviewStartFrame = candidateStart
                                dupPreviewTrackIndex = nextTrackIdx
                                curOnUpdateDuplicateGhost(
                                    DuplicateClipGhost(
                                        sourceClipId = liveClip.id,
                                        clipName = liveClip.name,
                                        trackType = liveClip.trackType,
                                        targetTrackIndex = nextTrackIdx,
                                        targetStartFrame = candidateStart,
                                        durationFrames = liveClip.durationFrames
                                    )
                                )
                                return@detectDragGestures
                            }

                            "MOVE" -> {
                                // Absolute start-frame calculation from captured `startRecordFrame` prevents any stale-closure drift!
                                val laneHeightPx = size.height.coerceAtLeast(24).toFloat()
                                val trackStep = if (curTrack.type != TrackType.SUBTITLE) {
                                    (totalDeltaY / (laneHeightPx * 0.9f)).roundToInt()
                                } else 0

                                var candidateStart = (startRecordFrame + totalFrameDelta).coerceAtLeast(0L)
                                if (curState.editSnappingEnabled) {
                                    val snapThresh = (8f / curPx).roundToLong().coerceAtLeast(1L)
                                    val snapTargets = buildList {
                                        add(0L)
                                        add(tl.playheadFrame)
                                        tl.markers.forEach { add(it.frameId) }
                                        tl.clips.forEach { other ->
                                            if (other.id != activeId && other.id != liveClip.linkedClipId && other.id !in dragMoveGroupIds) {
                                                add(other.recordStartFrame)
                                                add(other.recordEndFrame)
                                            }
                                        }
                                    }
                                    val nearHead = snapTargets.minByOrNull { abs(it - candidateStart) }
                                    val nearTail = snapTargets.minByOrNull { abs(it - (candidateStart + liveClip.durationFrames)) }
                                    if (nearHead != null && abs(nearHead - candidateStart) <= snapThresh) {
                                        candidateStart = nearHead
                                    } else if (nearTail != null && abs(nearTail - (candidateStart + liveClip.durationFrames)) <= snapThresh) {
                                        candidateStart = (nearTail - liveClip.durationFrames).coerceAtLeast(0L)
                                    }
                                }

                                val nextTrackIdx = when {
                                    trackStep == 0 -> startTrackIndex
                                    liveClip.trackType == TrackType.VIDEO -> (startTrackIndex - trackStep).coerceAtLeast(1)
                                    liveClip.trackType == TrackType.AUDIO -> (startTrackIndex + trackStep).coerceAtLeast(1)
                                    else -> startTrackIndex
                                }
                                if (candidateStart == liveClip.recordStartFrame && nextTrackIdx == liveClip.trackIndex) {
                                    return@detectDragGestures
                                }

                                curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(timelines = proj.timelines.map { t ->
                                        if (t.id != tl.id) t else {
                                            TimelineEditEngine.moveClips(
                                                timeline = t,
                                                clipIds = dragMoveGroupIds,
                                                leadClipId = activeId,
                                                newLeadStartFrame = candidateStart,
                                                newLeadTrackIndex = nextTrackIdx,
                                                moveLinked = linkedOn
                                            )
                                        }
                                    })
                                }
                                return@detectDragGestures
                            }

                            else -> {
                                // Step-based Trim / Roll / Slip / Slide with live 2-Up / 4-Up Viewer Trim HUD (including Audio J/L-cuts)! — フレーム単位のトリム／ロール／スリップ／スライド実行と2-Up/4-UpビューアHUD更新（J/Lカット対応）
                                val stepDelta = (accumStepPx / curPx).takeIf { it.isFinite() }?.roundToLong() ?: 0L
                                if (stepDelta == 0L) return@detectDragGestures
                                accumStepPx -= stepDelta * curPx

                                var updatedCutFrame: Long? = null
                                var updatedOutId: String? = dragEditPoint?.outgoingClipId
                                var updatedInId: String? = dragEditPoint?.incomingClipId
                                var nextHud: ViewerTrimHudInfo? = null

                                curController.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(timelines = proj.timelines.map { t ->
                                        if (t.id != tl.id) t else {
                                            val updatedTl = when (dragMode) {
                                                "LEFT_ROLL" -> TimelineEditEngine.rollTrim(t, activeId, stepDelta, rollIncomingEdge = true, trimLinked = linkedOn)
                                                "RIGHT_ROLL" -> TimelineEditEngine.rollTrim(t, activeId, stepDelta, rollIncomingEdge = false, trimLinked = linkedOn)
                                                "LEFT_RIPPLE" -> TimelineEditEngine.trimClip(t, activeId, TrimOperation.RIPPLE_START, stepDelta, trimLinked = linkedOn)
                                                "RIGHT_RIPPLE" -> TimelineEditEngine.trimClip(t, activeId, TrimOperation.RIPPLE_END, stepDelta, trimLinked = linkedOn)
                                                "LEFT_RESIZE" -> TimelineEditEngine.trimClip(t, activeId, TrimOperation.RESIZE_START, stepDelta, trimLinked = linkedOn)
                                                "RIGHT_RESIZE" -> TimelineEditEngine.trimClip(t, activeId, TrimOperation.RESIZE_END, stepDelta, trimLinked = linkedOn)
                                                "SLIP" -> TimelineEditEngine.slipClip(t, activeId, stepDelta, trimLinked = linkedOn)
                                                "SLIDE" -> TimelineEditEngine.slideClip(t, activeId, stepDelta, trimLinked = linkedOn)
                                                else -> t
                                            }
                                            // Track live edit-point cut position so roller brackets move in real time
                                            val postClip = updatedTl.clips.firstOrNull { it.id == activeId }
                                            if (postClip != null && dragEditPoint != null) {
                                                updatedCutFrame = when (dragMode) {
                                                    "LEFT_ROLL", "LEFT_RIPPLE", "LEFT_RESIZE" -> postClip.recordStartFrame
                                                    "RIGHT_ROLL", "RIGHT_RIPPLE", "RIGHT_RESIZE" -> postClip.recordEndFrame
                                                    else -> dragEditPoint?.cutFrame
                                                }
                                                val sameTrack = updatedTl.clips
                                                    .filter { it.trackType == postClip.trackType && it.trackIndex == postClip.trackIndex }
                                                val cf = updatedCutFrame
                                                if (cf != null) {
                                                    updatedOutId = sameTrack.firstOrNull { it.recordEndFrame == cf }?.id
                                                    updatedInId = sameTrack.firstOrNull { it.recordStartFrame == cf }?.id
                                                }
                                            }
                                            if (postClip != null) {
                                                nextHud = buildLiveTrimHudForClip(
                                                    timeline = updatedTl,
                                                    postClip = postClip,
                                                    dragMode = dragMode,
                                                    deltaFrames = totalFrameDelta,
                                                    mediaById = curMediaById
                                                )
                                            }
                                            updatedTl
                                        }
                                    })
                                }
                                nextHud?.let { curOnUpdateTrimHud(it) }
                                val nextCf = updatedCutFrame
                                val baseEp = dragEditPoint
                                if (nextCf != null && baseEp != null) {
                                    val movedEp = baseEp.copy(
                                        cutFrame = nextCf,
                                        outgoingClipId = updatedOutId ?: baseEp.outgoingClipId,
                                        incomingClipId = updatedInId ?: baseEp.incomingClipId
                                    )
                                    dragEditPoint = movedEp
                                    curController.updateUi { s ->
                                        if (s.selectedEditPoint != null) s.copy(selectedEditPoint = movedEp) else s
                                    }
                                }
                            }
                        }
                    },
                    onDragEnd = {
                        val finishedMode = dragMode
                        val activeId = dragClipId
                        if (continuousEditDragOpen) {
                            continuousEditDragOpen = false
                            curController.endContinuousProjectGesture("Timeline Drag Edit")
                        }
                        dragClipId = null
                        accumStepPx = 0f
                        totalDeltaPx = 0f
                        totalDeltaY = 0f
                        activeRubberBandHud = null
                        curOnUpdateTrimHud(null)
                        curOnUpdateMarqueeRect(null)
                        curOnUpdateDuplicateGhost(null)

                        if (finishedMode == "DUPLICATE" && activeId != null) {
                            val tlId = curTimeline.id
                            val targetStart = dupPreviewStartFrame
                            val targetTrack = dupPreviewTrackIndex
                            val dupLinked = curState.editLinkedSelection
                            var createdIds: Set<String> = emptySet()
                            curController.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Duplicated Clip") { proj ->
                                proj.copy(timelines = proj.timelines.map { t ->
                                    if (t.id != tlId) t else {
                                        val srcClip = t.clips.firstOrNull { it.id == activeId } ?: return@map t
                                        val beforeIds = t.clips.map { it.id }.toSet()
                                        var tlWithTrack = t
                                        var guard = 0
                                        while (guard < 8 && tlWithTrack.tracks.none { it.type == srcClip.trackType && it.index == targetTrack }) {
                                            tlWithTrack = TimelineEditEngine.addTrack(tlWithTrack, srcClip.trackType)
                                            guard++
                                        }
                                        val nextTl = TimelineEditEngine.duplicateClipToTrackAndFrame(
                                            timeline = tlWithTrack,
                                            clipId = activeId,
                                            newRecordStartFrame = targetStart,
                                            newTrackIndex = targetTrack,
                                            duplicateLinked = dupLinked
                                        )
                                        createdIds = nextTl.clips.map { it.id }.toSet() - beforeIds
                                        nextTl
                                    }
                                })
                            }
                            if (createdIds.isNotEmpty()) {
                                curController.updateUi {
                                    it.copy(
                                        selectedTimelineClipIds = createdIds,
                                        selectedEditPoint = null,
                                        selectedTimelineGap = null,
                                        statusBannerMessage = "Duplicated clip to frame $targetStart"
                                    )
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        if (continuousEditDragOpen) {
                            continuousEditDragOpen = false
                            curController.endContinuousProjectGesture("Timeline Drag Edit")
                        }
                        dragClipId = null
                        accumStepPx = 0f
                        totalDeltaPx = 0f
                        totalDeltaY = 0f
                        activeRubberBandHud = null
                        curOnUpdateTrimHud(null)
                        curOnUpdateMarqueeRect(null)
                        curOnUpdateDuplicateGhost(null)
                    }
                )
            }
    ) {
        // Delegate pure track-lane Canvas rendering to EditTrackLaneDrawing.kt — 純粋なCanvas描画パスを drawEditTrackLaneContent へ委譲
        drawEditTrackLaneContent(
            track = track,
            clips = clips,
            timeline = timeline,
            state = state,
            pxPerFrame = pxPerFrame,
            scrollLeftPx = scrollLeftPx,
            viewportWidthPx = viewportWidthPx,
            textMeasurer = textMeasurer,
            mediaById = mediaById,
            clipThumbMap = clipThumbMap,
            duplicateGhost = duplicateGhost,
            hoverPos = hoverPos,
            hoveredHit = hoveredHit,
            isAltModifierDown = isAltModifierDown,
            activeRubberBandHud = activeRubberBandHud
        )
    }
}
