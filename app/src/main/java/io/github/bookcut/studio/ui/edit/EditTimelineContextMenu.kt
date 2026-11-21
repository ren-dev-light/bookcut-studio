/**
 * BookCut Studio — Edit Page Cursor-Anchored Timeline Context Menu (`EditTimelineContextMenu.kt`).
 *
 * Implements [EditTimelineContextMenuHost], dispatching right-click editorial operations across three
 * context-sensitive branches:
 * 1. **Edit Point / Transition Menu**: Quick Cross Dissolve (`6f`/`12f`/`24f`/`48f`), Dip To Color,
 *    Smooth Cut AI Morph, Audio Crossfades (`0 dB` / `+3 dB` / `-3 dB`), Trim to Playhead, and
 *    Remove Transition / Heal Through-Edit.
 * 2. **Empty Timeline Gap Menu**: Ripple Delete Gap and direct Generator / Title insertion into the gap.
 * 3. **Timeline Clip Selection Menu**: Cut/Copy/Paste/Paste Insert/Paste Attributes/Remove Attributes,
 *    Open in VFX/Color, New Compound/VFX/Multicam Clip, Decompose/Flatten, Link/Enable, Retime (`Ctrl+R`),
 *    Freeze Frame, Curve/Keyframe drawers, Render Cache overrides, Split/Extend/Nudge, Clip Attributes,
 *    Normalize Audio, Clip Color, Flags, Find in Media Pool, Lift Delete, and Ripple Delete.
 *
 * 【日本語概要】
 * BookCut Studio — エディットページ・カーソル基準タイムラインコンテキストメニュー (`EditTimelineContextMenu.kt`)。
 * 右クリック対象に応じて以下の3系統の編集メニューを構築・実行する [EditTimelineContextMenuHost] を実装します：
 * 1. **編集点／トランジションメニュー**：クロスディゾルブ、ディップトゥカラー、スムーズカット、音声クロスフェード、スルー編集結合（ヒール）。
 * 2. **空きスペース（ギャップ）メニュー**：ギャップのリップル削除、およびジェネレーター／タイトルの直接挿入。
 * 3. **クリップ選択メニュー**：カット／コピー／属性ペースト、VFX／カラーページ連携、複合／マルチカム操作、リンク／有効化、
 *    リタイム・フリーズフレーム・カーブ表示、レンダーキャッシュ、分割・延長・ナッジ、音声正規化、カラー／フラグ、リフト削除・リップル削除。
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
 * Cursor-anchored context menu host for Edit Page timeline clips, empty gaps, and edit points.
 *
 * 【日本語】エディットページのタイムライン編集点・空きギャップ・選択クリップ向けカーソル位置基準コンテキストメニューホスト。
 */
@Composable
internal fun EditTimelineContextMenuHost(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel,
    fps: Double,
    contextMenuOpen: Boolean,
    contextMenuCursorOffset: Offset,
    contextMenuClickedFrame: Long,
    contextMenuClickedTrack: TimelineTrack?,
    primarySelectedClip: TimelineClip?,
    selectedCompoundOrTimelineMedia: MediaPoolItem?,
    selectedMulticamMedia: MediaPoolItem?,
    onDismissContextMenu: () -> Unit
) {
            // Cursor-Anchored Editorial, Gap, & Edit-Point Context Menu
            val activeEp = state.selectedEditPoint
            val activeGap = state.selectedTimelineGap
            val timelineContextItems: List<ResolveContextMenuEntry> = when {
                !contextMenuOpen -> emptyList()

                // Branch 1: Edit Point / Transition Right-Click Menu — 分岐1：編集点／トランジション右クリックメニュー
                activeEp != null && state.selectedTimelineClipIds.isEmpty() -> {
                    val isAudioEp = activeEp.trackType == TrackType.AUDIO
                    val epInClip = activeEp.incomingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
                    val epOutClip = activeEp.outgoingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
                    val hasExistingTr = epInClip?.startTransition != null || epOutClip?.endTransition != null
                    val isThrough = TimelineEditEngine.isThroughEditPair(epOutClip, epInClip)

                    fun applyEpTransition(typeName: String, durFrames: Long) {
                        controller.mutateProject(
                            UndoStackDomain.TIMELINE_EDITORIAL,
                            "Added $durFrames Frame $typeName"
                        ) { p ->
                            p.copy(
                                timelines = p.timelines.map { tl ->
                                    if (tl.id != timeline.id) tl else TimelineEditEngine.applyTransitionAtEditPoint(
                                        timeline = tl,
                                        editPoint = activeEp,
                                        transition = TransitionSpec(type = typeName, durationFrames = durFrames),
                                        applyLinkedAudioCrossfade = !isAudioEp && state.editLinkedSelection
                                    )
                                }
                            )
                        }
                        controller.updateUi {
                            it.copy(selectedEditPoint = activeEp.copy(isTransitionSelected = true))
                        }
                    }

                    buildList {
                        if (!isAudioEp) {
                            listOf(6L, 12L, 24L, 48L).forEach { frames ->
                                add(
                                    ResolveContextMenuEntry(
                                        label = "Add $frames Frame Cross Dissolve",
                                        onClick = { applyEpTransition("Cross Dissolve", frames) }
                                    )
                                )
                            }
                            add(
                                ResolveContextMenuEntry(
                                    label = "Add Dip To Color Dissolve (24f)",
                                    onClick = { applyEpTransition("Dip To Color Dissolve", 24L) }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Add Smooth Cut (6f AI Morph)",
                                    isDividerAfter = true,
                                    onClick = { applyEpTransition("Smooth Cut", 6L) }
                                )
                            )
                        } else {
                            val cfOptions = listOf(
                                "Cross Fade +3 dB" to 12L,
                                "Cross Fade +3 dB" to 24L,
                                "Cross Fade 0 dB" to 24L,
                                "Cross Fade -3 dB" to 24L
                            )
                            cfOptions.forEachIndexed { i, (cfType, frames) ->
                                add(
                                    ResolveContextMenuEntry(
                                        label = "Add $frames Frame $cfType",
                                        isDividerAfter = i == cfOptions.lastIndex,
                                        onClick = { applyEpTransition(cfType, frames) }
                                    )
                                )
                            }
                        }

                        EditPointSide.entries.forEach { candidateSide ->
                            val allowed = when (candidateSide) {
                                EditPointSide.OUTGOING -> activeEp.outgoingClipId != null
                                EditPointSide.INCOMING -> activeEp.incomingClipId != null
                                EditPointSide.ROLL -> activeEp.outgoingClipId != null && activeEp.incomingClipId != null
                            }
                            if (allowed) {
                                add(
                                    ResolveContextMenuEntry(
                                        label = "Edit Point: ${candidateSide.label} ${candidateSide.bracketGlyph}",
                                        shortcut = "U",
                                        isChecked = activeEp.side == candidateSide,
                                        onClick = {
                                            controller.updateUi {
                                                it.copy(selectedEditPoint = activeEp.copy(side = candidateSide))
                                            }
                                        }
                                    )
                                )
                            }
                        }

                        add(
                            ResolveContextMenuEntry(
                                label = "Extend Edit to Playhead",
                                shortcut = "E",
                                isDividerAfter = hasExistingTr || (isThrough && !hasExistingTr),
                                onClick = {
                                    var nextEp = activeEp
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Extended Edit Point to Playhead") { p ->
                                        p.copy(
                                            timelines = p.timelines.map { tl ->
                                                if (tl.id != timeline.id) tl else {
                                                    val (updTl, updPt) = TimelineEditEngine.extendSelectedEditPointToPlayhead(
                                                        timeline = tl,
                                                        editPoint = activeEp,
                                                        playheadFrame = tl.playheadFrame,
                                                        toolMode = state.editToolMode,
                                                        trimLinked = state.editLinkedSelection
                                                    )
                                                    nextEp = updPt
                                                    updTl
                                                }
                                            }
                                        )
                                    }
                                    controller.updateUi { it.copy(selectedEditPoint = nextEp) }
                                }
                            )
                        )

                        if (hasExistingTr) {
                            add(
                                ResolveContextMenuEntry(
                                    label = "Open in Transition Inspector",
                                    onClick = {
                                        controller.updateUi {
                                            it.copy(
                                                selectedEditPoint = activeEp.copy(isTransitionSelected = true),
                                                editShowInspector = true,
                                                editInspectorTab = "Transition"
                                            )
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Remove Transition",
                                    shortcut = "Delete",
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Removed Transition") { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else {
                                                        TimelineEditEngine.removeTransitionOrHealAtEditPoint(tl, activeEp).first
                                                    }
                                                }
                                            )
                                        }
                                        controller.updateUi {
                                            it.copy(selectedEditPoint = activeEp.copy(isTransitionSelected = false))
                                        }
                                    }
                                )
                            )
                        }

                        if (isThrough && !hasExistingTr) {
                            add(
                                ResolveContextMenuEntry(
                                    label = "Join Through Edit",
                                    shortcut = "Alt+\\",
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Joined Through Edit") { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else {
                                                        TimelineEditEngine.removeTransitionOrHealAtEditPoint(tl, activeEp).first
                                                    }
                                                }
                                            )
                                        }
                                        controller.updateUi { it.copy(selectedEditPoint = null) }
                                    }
                                )
                            )
                        }
                    }
                }

                // Branch 2: Empty Timeline Gap / Empty Space Right-Click Menu ONLY (No clip fallthrough!) — 分岐2：空きギャップ専用右クリックメニュー（クリップ処理へフォールスルーしない）
                state.selectedTimelineClipIds.isEmpty() -> {
                    listOf(
                        ResolveContextMenuEntry(
                            label = "Ripple Delete Gap",
                            shortcut = "Backspace",
                            enabled = activeGap != null && activeGap.durationFrames > 0L,
                            isDividerAfter = true,
                            onClick = {
                                val gap = activeGap ?: return@ResolveContextMenuEntry
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Ripple Deleted Gap") { p ->
                                    p.copy(
                                        timelines = p.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else TimelineEditEngine.rippleDeleteGap(tl, gap)
                                        }
                                    )
                                }
                                controller.updateUi { it.copy(selectedTimelineGap = null) }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Paste",
                            shortcut = "Ctrl+V",
                            enabled = state.clipboardTimelineClips.isNotEmpty(),
                            onClick = {
                                controller.seekTimelineFrame(contextMenuClickedFrame.coerceAtLeast(0L))
                                ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = false)
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Insert Adjustment Clip",
                            isDividerAfter = true,
                            onClick = {
                                val insertAt = contextMenuClickedFrame.coerceAtLeast(0L)
                                val durFrames = (5.0 * fps).roundToLong().coerceAtLeast(24L)
                                val targetV = contextMenuClickedTrack
                                    ?.takeIf { it.type == TrackType.VIDEO && !it.isLocked }
                                    ?.index
                                    ?: state.patchedVideoTrackIndex.takeIf { pIdx ->
                                        pIdx > 0 && timeline.tracks.any { it.type == TrackType.VIDEO && it.index == pIdx && !it.isLocked }
                                    }
                                    ?: timeline.tracks.filter { it.type == TrackType.VIDEO && !it.isLocked }.maxOfOrNull { it.index }
                                    ?: 1
                                val adjClip = TimelineClip(
                                    id = "tl_adj_${UUID.randomUUID().toString().take(6)}",
                                    mediaPoolItemId = null,
                                    name = "Adjustment Clip",
                                    trackType = TrackType.VIDEO,
                                    trackIndex = targetV,
                                    recordStartFrame = insertAt,
                                    durationFrames = durFrames,
                                    generatorType = "Adjustment Clip",
                                    clipColor = "Purple"
                                )
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Inserted Adjustment Clip on V$targetV") { p ->
                                    p.copy(
                                        timelines = p.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else {
                                                val hasV = tl.tracks.any { it.type == TrackType.VIDEO && it.index == targetV }
                                                val nextTracks = if (hasV) tl.tracks else {
                                                    tl.tracks + TimelineTrack(id = "v$targetV", type = TrackType.VIDEO, index = targetV, name = "Video $targetV")
                                                }
                                                val clearedClips = clearSingleTrackRangeForOverwrite(
                                                    clips = tl.clips,
                                                    trackType = TrackType.VIDEO,
                                                    trackIndex = targetV,
                                                    rangeStart = insertAt,
                                                    rangeEnd = insertAt + durFrames
                                                )
                                                tl.copy(tracks = nextTracks, clips = clearedClips + adjClip)
                                            }
                                        }
                                    )
                                }
                                controller.updateUi {
                                    it.copy(
                                        selectedTimelineClipIds = setOf(adjClip.id),
                                        selectedEditPoint = null,
                                        selectedTimelineGap = null
                                    )
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Delete All Gaps",
                            enabled = timeline.clips.isNotEmpty(),
                            onClick = {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted All Gaps") { p ->
                                    p.copy(
                                        timelines = p.timelines.map { tl ->
                                            if (tl.id != timeline.id) tl else TimelineEditEngine.deleteAllGaps(tl)
                                        }
                                    )
                                }
                                controller.updateUi { it.copy(selectedTimelineGap = null) }
                            }
                        )
                    )
                }

                // Branch 3: Selected Timeline Clip(s) Context Menu — 分岐3：選択タイムラインクリップ（単一／複数）右クリックメニュー
                else -> {
                    val selIds = state.selectedTimelineClipIds
                    val selectedClipsList = timeline.clips.filter { it.id in selIds }
                    val areSelectedClipsLinked = selectedClipsList.any { c ->
                        c.linkedClipId != null && (selectedClipsList.size == 1 || c.linkedClipId in selIds)
                    }
                    val selVideos = selectedClipsList.filter { it.trackType == TrackType.VIDEO }.sortedBy { it.recordStartFrame }
                    val selAudios = selectedClipsList.filter { it.trackType == TrackType.AUDIO }.sortedBy { it.recordStartFrame }
                    val canPairSelected = selVideos.isNotEmpty() && selAudios.isNotEmpty()
                    val singleMateCandidate = if (!areSelectedClipsLinked && selectedClipsList.size == 1) {
                        val single = selectedClipsList.first()
                        val wantType = if (single.trackType == TrackType.VIDEO) TrackType.AUDIO else if (single.trackType == TrackType.AUDIO) TrackType.VIDEO else null
                        wantType?.let { wt ->
                            timeline.clips.firstOrNull { cand ->
                                cand.trackType == wt &&
                                    cand.linkedClipId == null &&
                                    cand.recordStartFrame == single.recordStartFrame
                            }
                        }
                    } else null
                    val canToggleLinkClips = areSelectedClipsLinked || canPairSelected || singleMateCandidate != null

                    buildList {
                        // 1. Cut / Copy / Paste / Paste Insert / Paste Attributes / Remove Attributes
                        add(
                            ResolveContextMenuEntry(
                                label = "Cut",
                                shortcut = "Ctrl+X",
                                onClick = {
                                    ResolveEditorialActions.cutSelectedClips(state, controller, ripple = false)
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Copy",
                                shortcut = "Ctrl+C",
                                onClick = {
                                    ResolveEditorialActions.copySelectedClips(state, controller)
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Paste",
                                shortcut = "Ctrl+V",
                                enabled = state.clipboardTimelineClips.isNotEmpty(),
                                onClick = {
                                    ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = false)
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Paste Insert",
                                shortcut = "Ctrl+Shift+V",
                                enabled = state.clipboardTimelineClips.isNotEmpty(),
                                onClick = {
                                    ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = true)
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Paste Attributes...",
                                shortcut = "Alt+V",
                                enabled = state.clipboardTimelineClips.isNotEmpty(),
                                onClick = {
                                    controller.updateUi { it.copy(showPasteAttributesDialog = true) }
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Remove Attributes...",
                                isDividerAfter = true,
                                onClick = {
                                    val defProps = TimelineClipProperties()
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Removed Attributes from ${selIds.size} clip(s)") { p ->
                                        p.copy(
                                            timelines = p.timelines.map { tl ->
                                                if (tl.id != timeline.id) tl else tl.copy(
                                                    clips = tl.clips.map { c ->
                                                        if (c.id !in selIds) c else c.copy(
                                                            properties = c.properties.copy(
                                                                transformEnabled = true,
                                                                zoomX = defProps.zoomX,
                                                                zoomY = defProps.zoomY,
                                                                zoomGang = defProps.zoomGang,
                                                                positionX = defProps.positionX,
                                                                positionY = defProps.positionY,
                                                                rotationAngle = defProps.rotationAngle,
                                                                anchorX = defProps.anchorX,
                                                                anchorY = defProps.anchorY,
                                                                pitch = defProps.pitch,
                                                                yaw = defProps.yaw,
                                                                flipH = false,
                                                                flipV = false,
                                                                croppingEnabled = false,
                                                                cropLeft = 0f,
                                                                cropRight = 0f,
                                                                cropTop = 0f,
                                                                cropBottom = 0f,
                                                                cropSoftness = 0f,
                                                                retainImagePosition = false,
                                                                dynamicZoomEnabled = false,
                                                                compositeEnabled = true,
                                                                compositeMode = CompositeMode.NORMAL,
                                                                opacity = 100f,
                                                                stabilizationEnabled = false,
                                                                lensDistortion = 0f,
                                                                audioVolumeDb = 0f,
                                                                audioPan = 0f,
                                                                voiceIsolationEnabled = false,
                                                                dialogueLevelerEnabled = false
                                                            ),
                                                            effects = emptyList(),
                                                            keyframes = emptyMap(),
                                                            colorNodeGraph = ColorNodeGraph.defaultSingleNode(),
                                                            inputSizing = ColorSizingSpec(),
                                                            colorKeyframes = emptyList()
                                                        )
                                                    }
                                                )
                                            }
                                        )
                                    }
                                }
                            )
                        )

                        // 2. Open in VFX / Color & Compound / VFX / Multicam
                        if (primarySelectedClip != null) {
                            add(
                                ResolveContextMenuEntry(
                                    label = "Open in VFX Page",
                                    onClick = {
                                        val c = primarySelectedClip
                                        if (timeline.playheadFrame !in c.recordStartFrame until c.recordEndFrame) {
                                            controller.seekTimelineFrame(c.recordStartFrame)
                                        }
                                        controller.updateUi { it.copy(selectedTimelineClipIds = setOf(c.id), selectedEditPoint = null, selectedTimelineGap = null) }
                                        controller.switchPage(ResolvePage.FUSION)
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Open in Color Page",
                                    isDividerAfter = true,
                                    onClick = {
                                        val c = primarySelectedClip
                                        if (timeline.playheadFrame !in c.recordStartFrame until c.recordEndFrame) {
                                            controller.seekTimelineFrame(c.recordStartFrame)
                                        }
                                        controller.updateUi { it.copy(selectedTimelineClipIds = setOf(c.id), selectedEditPoint = null, selectedTimelineGap = null) }
                                        controller.switchPage(ResolvePage.COLOR)
                                    }
                                )
                            )
                        }

                        add(
                            ResolveContextMenuEntry(
                                label = "New Compound Clip...",
                                onClick = {
                                    controller.updateUi { it.copy(multicamUi = it.multicamUi.copy(showNewCompoundClipDialog = true)) }
                                }
                            )
                        )
                        val canOpenSelectedInTimeline = selectedCompoundOrTimelineMedia != null || selectedMulticamMedia != null
                        add(
                            ResolveContextMenuEntry(
                                label = "New VFX Clip...",
                                isDividerAfter = !canOpenSelectedInTimeline,
                                onClick = {
                                    ResolveEditorialActions.createCompoundClip(state, controller, isFusionClip = true)
                                }
                            )
                        )

                        if (canOpenSelectedInTimeline) {
                            val nestedContainerName = (selectedCompoundOrTimelineMedia ?: selectedMulticamMedia)?.name
                            add(
                                ResolveContextMenuEntry(
                                    label = if (!nestedContainerName.isNullOrBlank()) {
                                        "Open in Timeline ($nestedContainerName)"
                                    } else {
                                        "Open in Timeline"
                                    },
                                    isDividerAfter = selectedCompoundOrTimelineMedia == null && selectedMulticamMedia == null,
                                    onClick = {
                                        ResolveEditorialActions.openNestedContainerInTimeline(state, controller)
                                    }
                                )
                            )
                        }

                        if (selectedCompoundOrTimelineMedia?.linkedTimelineId != null) {
                            add(
                                ResolveContextMenuEntry(
                                    label = "Decompose in Place",
                                    isDividerAfter = selectedMulticamMedia == null,
                                    onClick = {
                                        val compId = primarySelectedClip?.id ?: return@ResolveContextMenuEntry
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Decomposed Compound Clip in Place") { p ->
                                            TimelineEditEngine.decomposeCompoundClip(
                                                project = p,
                                                timelineId = timeline.id,
                                                compoundClipId = compId
                                            )
                                        }
                                    }
                                )
                            )
                        }

                        if (selectedMulticamMedia != null && primarySelectedClip != null) {
                            val distinctAngles = selectedMulticamMedia.multicamAngles
                                .groupBy { it.angleIndex }
                                .toSortedMap()
                                .map { it.value.first() }
                            val angleCount = distinctAngles.size.coerceAtLeast(1)
                            val checkedAngleIdx = if (state.multicamSwitchMode == MediaDragInsertMode.AUDIO_ONLY || primarySelectedClip.trackType == TrackType.AUDIO) {
                                primarySelectedClip.activeMulticamAudioAngle
                            } else {
                                primarySelectedClip.activeMulticamVideoAngle
                            }
                            add(
                                ResolveContextMenuEntry(
                                    label = "Multicam Switch to Angle",
                                    children = (0 until angleCount).map { idx ->
                                        val angleObj = distinctAngles.getOrNull(idx)
                                        val angIdx = angleObj?.angleIndex ?: idx
                                        val angleName = angleObj?.angleName?.takeIf { it.isNotBlank() } ?: "Angle ${angIdx + 1}"
                                        ResolveContextMenuEntry(
                                            label = "Angle ${angIdx + 1} ($angleName)",
                                            isChecked = checkedAngleIdx == angIdx,
                                            onClick = {
                                                val targetMcIds = state.selectedTimelineClipIds + primarySelectedClip.id
                                                val swVideo = state.multicamSwitchMode != MediaDragInsertMode.AUDIO_ONLY
                                                val swAudio = state.multicamSwitchMode != MediaDragInsertMode.VIDEO_ONLY
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Multicam -> Angle ${angIdx + 1}") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else targetMcIds.fold(tl) { accTl, cid ->
                                                                TimelineEditEngine.cutOrSwitchMulticamAngle(
                                                                    timeline = accTl,
                                                                    clipId = cid,
                                                                    newAngleIndex = angIdx,
                                                                    cutAtPlayhead = false,
                                                                    switchVideo = swVideo,
                                                                    switchAudio = swAudio,
                                                                    maxAngleCount = angleCount
                                                                )
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        )
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Flatten Multicam Clip",
                                    isDividerAfter = true,
                                    onClick = {
                                        val targetClipIds = state.selectedTimelineClipIds + primarySelectedClip.id
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Flattened Multicam Clip(s)") { proj ->
                                            proj.copy(
                                                timelines = proj.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else {
                                                        TimelineEditEngine.flattenMulticamClips(
                                                            timeline = tl,
                                                            mediaPool = proj.mediaPool,
                                                            clipIds = targetClipIds,
                                                            projectTimelines = proj.timelines
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    }
                                )
                            )
                        }

                        // 3. Link Clips & Enable Clip
                        add(
                            ResolveContextMenuEntry(
                                label = "Link Clips",
                                shortcut = "Ctrl+Alt+L",
                                enabled = canToggleLinkClips,
                                isChecked = areSelectedClipsLinked,
                                onClick = {
                                    if (areSelectedClipsLinked) {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Unlinked Clips") { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else tl.copy(
                                                        clips = tl.clips.map { c ->
                                                            if (c.id in selIds || c.linkedClipId in selIds) c.copy(linkedClipId = null) else c
                                                        }
                                                    )
                                                }
                                            )
                                        }
                                    } else {
                                        val linkMap = mutableMapOf<String, String>()
                                        if (canPairSelected) {
                                            val pairCount = min(selVideos.size, selAudios.size)
                                            for (i in 0 until pairCount) {
                                                linkMap[selVideos[i].id] = selAudios[i].id
                                                linkMap[selAudios[i].id] = selVideos[i].id
                                            }
                                        } else if (singleMateCandidate != null && selectedClipsList.size == 1) {
                                            val s = selectedClipsList.first()
                                            linkMap[s.id] = singleMateCandidate.id
                                            linkMap[singleMateCandidate.id] = s.id
                                        }
                                        if (linkMap.isNotEmpty()) {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Linked Clips") { p ->
                                                p.copy(
                                                    timelines = p.timelines.map { tl ->
                                                        if (tl.id != timeline.id) tl else tl.copy(
                                                            clips = tl.clips.map { c ->
                                                                val mate = linkMap[c.id]
                                                                if (mate != null) c.copy(linkedClipId = mate) else c
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Enable Clip",
                                shortcut = "D",
                                isChecked = primarySelectedClip?.enabled != false,
                                isDividerAfter = true,
                                onClick = {
                                    ResolveEditorialActions.toggleSelectedClipsEnabled(state, controller)
                                }
                            )
                        )

                        // 4. Retime, Curves, Keyframes & Render Cache
                        if (primarySelectedClip != null) {
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Change Clip Speed..."),
                                    shortcut = "R",
                                    onClick = {
                                        controller.updateUi { it.copy(showChangeClipSpeedModal = true) }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Change Clip Duration..."),
                                    shortcut = "Ctrl+D",
                                    onClick = {
                                        controller.updateUi { it.copy(showChangeClipDurationModal = true) }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Retime Controls",
                                    shortcut = "Ctrl+R",
                                    isChecked = primarySelectedClip.showRetimeControls,
                                    onClick = {
                                        val nextVal = !primarySelectedClip.showRetimeControls
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else tl.copy(
                                                        clips = tl.clips.map { if (it.id == primarySelectedClip.id) it.copy(showRetimeControls = nextVal) else it }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Retime Curve",
                                    shortcut = "Shift+C",
                                    isChecked = primarySelectedClip.showInlineCurves,
                                    onClick = {
                                        val nextVal = !primarySelectedClip.showInlineCurves
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else tl.copy(
                                                        clips = tl.clips.map { if (it.id == primarySelectedClip.id) it.copy(showInlineCurves = nextVal) else it }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Show Inline Keyframes [◇]",
                                    isChecked = primarySelectedClip.showInlineKeyframes,
                                    onClick = {
                                        val nextVal = !primarySelectedClip.showInlineKeyframes
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else tl.copy(
                                                        clips = tl.clips.map { if (it.id == primarySelectedClip.id) it.copy(showInlineKeyframes = nextVal) else it }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Freeze Frame",
                                    shortcut = "Shift+R",
                                    onClick = {
                                        val cid = primarySelectedClip.id
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Freeze Frame") { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else TimelineEditEngine.insertFreezeFrameSegment(
                                                        timeline = tl,
                                                        clipId = cid,
                                                        timelineFrame = tl.playheadFrame
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Retime Speed",
                                    isDividerAfter = true,
                                    children = listOf(
                                        ResolveContextMenuEntry(
                                            label = "Add Speed Point at Playhead",
                                            isDividerAfter = true,
                                            onClick = {
                                                val cid = primarySelectedClip.id
                                                val relOff = (timeline.playheadFrame - primarySelectedClip.recordStartFrame)
                                                    .coerceIn(1L, (primarySelectedClip.durationFrames - 1L).coerceAtLeast(1L))
                                                val sampledSpeed = TimelineEditEngine.activeSegmentSpeedAtFrame(
                                                    primarySelectedClip,
                                                    timeline.playheadFrame
                                                )
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Speed Point") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else TimelineEditEngine.addOrUpdateSpeedPoint(
                                                                timeline = tl,
                                                                clipId = cid,
                                                                timelineOffsetFrames = relOff,
                                                                speedPercent = sampledSpeed
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = "50% (Slow-Mo)",
                                            onClick = {
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Retime Speed 50%") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else {
                                                                val visited = HashSet<String>()
                                                                selIds.fold(tl) { accTl, cid ->
                                                                    if (!visited.add(cid)) accTl else {
                                                                        if (state.editLinkedSelection) {
                                                                            accTl.clips.firstOrNull { it.id == cid }?.linkedClipId?.let { visited.add(it) }
                                                                        }
                                                                        TimelineEditEngine.retimeClip(accTl, cid, 50f, retimeLinked = state.editLinkedSelection)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = "200% (Fast)",
                                            onClick = {
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Retime Speed 200%") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else {
                                                                val visited = HashSet<String>()
                                                                selIds.fold(tl) { accTl, cid ->
                                                                    if (!visited.add(cid)) accTl else {
                                                                        if (state.editLinkedSelection) {
                                                                            accTl.clips.firstOrNull { it.id == cid }?.linkedClipId?.let { visited.add(it) }
                                                                        }
                                                                        TimelineEditEngine.retimeClip(accTl, cid, 200f, retimeLinked = state.editLinkedSelection)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = "Reset Speed 100%",
                                            onClick = {
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Reset Speed 100%") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else {
                                                                val visited = HashSet<String>()
                                                                val retimed = selIds.fold(tl) { accTl, cid ->
                                                                    if (!visited.add(cid)) accTl else {
                                                                        if (state.editLinkedSelection) {
                                                                            accTl.clips.firstOrNull { it.id == cid }?.linkedClipId?.let { visited.add(it) }
                                                                        }
                                                                        TimelineEditEngine.retimeClip(
                                                                            timeline = accTl,
                                                                            clipId = cid,
                                                                            newSpeedPercent = 100f,
                                                                            reverseSpeed = false,
                                                                            retimeLinked = state.editLinkedSelection
                                                                        )
                                                                    }
                                                                }
                                                                val clearPtsIds = TimelineEditEngine.expandWithLinkedIfEnabled(
                                                                    retimed,
                                                                    selIds,
                                                                    state.editLinkedSelection
                                                                )
                                                                retimed.copy(
                                                                    clips = retimed.clips.map { if (it.id in clearPtsIds) it.copy(speedPoints = emptyList()) else it }
                                                                )
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        )
                                    )
                                )
                            )
                        }

                        // Render Cache Color Output & Render Cache VFX Output
                        val curColorCache = primarySelectedClip?.renderCacheColorOutput ?: "Auto"
                        val curFusionCache = primarySelectedClip?.renderCacheFusionOutput ?: "Auto"
                        add(
                            ResolveContextMenuEntry(
                                label = "Render Cache Color Output",
                                children = listOf("Auto", "On", "Off").map { mode ->
                                    ResolveContextMenuEntry(
                                        label = mode,
                                        isChecked = curColorCache.equals(mode, ignoreCase = true),
                                        onClick = {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Render Cache Color Output: $mode") { p ->
                                                p.copy(
                                                    timelines = p.timelines.map { tl ->
                                                        if (tl.id != timeline.id) tl else tl.copy(
                                                            clips = tl.clips.map { c ->
                                                                if (c.id in selIds) c.copy(renderCacheColorOutput = mode) else c
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Render Cache VFX Output",
                                isDividerAfter = true,
                                children = listOf("Auto", "On", "Off").map { mode ->
                                    ResolveContextMenuEntry(
                                        label = mode,
                                        isChecked = curFusionCache.equals(mode, ignoreCase = true),
                                        onClick = {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Render Cache VFX Output: $mode") { p ->
                                                p.copy(
                                                    timelines = p.timelines.map { tl ->
                                                        if (tl.id != timeline.id) tl else tl.copy(
                                                            clips = tl.clips.map { c ->
                                                                if (c.id in selIds) c.copy(renderCacheFusionOutput = mode) else c
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            )
                        )

                        // 5. Split, Extend, Two Distinct Nudge Items (Bug Fix #2!), Add Cross Dissolve
                        add(
                            ResolveContextMenuEntry(
                                label = "Split Clip at Playhead",
                                shortcut = "Ctrl+\\",
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Split at Playhead") { p ->
                                        p.copy(
                                            timelines = p.timelines.map {
                                                if (it.id == timeline.id) {
                                                    TimelineEditEngine.bladeSplitAtFrame(
                                                        it,
                                                        it.playheadFrame,
                                                        selIds,
                                                        expandLinked = state.editLinkedSelection
                                                    )
                                                } else it
                                            }
                                        )
                                    }
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Extend Edit to Playhead",
                                shortcut = "E",
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Extended Edit to Playhead") { p ->
                                        p.copy(
                                            timelines = p.timelines.map {
                                                if (it.id == timeline.id) TimelineEditEngine.extendEditToPlayhead(it, selIds, state.editLinkedSelection) else it
                                            }
                                        )
                                    }
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Nudge 1 Frame Left",
                                shortcut = ",",
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Nudged Clip -1f") { p ->
                                        p.copy(
                                            timelines = p.timelines.map {
                                                if (it.id == timeline.id) TimelineEditEngine.nudgeSelectedClips(it, selIds, -1L, state.editLinkedSelection) else it
                                            }
                                        )
                                    }
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Nudge 1 Frame Right",
                                shortcut = ".",
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Nudged Clip +1f") { p ->
                                        p.copy(
                                            timelines = p.timelines.map {
                                                if (it.id == timeline.id) TimelineEditEngine.nudgeSelectedClips(it, selIds, 1L, state.editLinkedSelection) else it
                                            }
                                        )
                                    }
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Add 24f Cross Dissolve",
                                shortcut = "Ctrl+T",
                                isDividerAfter = true,
                                onClick = {
                                    val targetType = if (primarySelectedClip?.trackType == TrackType.AUDIO) TrackType.AUDIO else TrackType.VIDEO
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Cross Dissolve") { p ->
                                        p.copy(
                                            timelines = p.timelines.map { tl ->
                                                if (tl.id != timeline.id) tl else TimelineEditEngine.applyTransitionSmart(
                                                    timeline = tl,
                                                    transition = TransitionSpec("Cross Dissolve", 24L, "Center"),
                                                    targetTrackType = targetType,
                                                    selectedClipIds = selIds
                                                )
                                            }
                                        )
                                    }
                                }
                            )
                        )

                        // 6. Clip Attributes, Normalize Audio, Clip Color ▸, Flags ▸, Find in Media Pool
                        add(
                            ResolveContextMenuEntry(
                                label = "Clip Attributes...",
                                enabled = primarySelectedClip?.mediaPoolItemId != null,
                                onClick = {
                                    val mid = primarySelectedClip?.mediaPoolItemId ?: return@ResolveContextMenuEntry
                                    controller.updateUi {
                                        it.copy(
                                            showClipAttributesDialog = true,
                                            clipAttributesTargetIds = setOf(mid)
                                        )
                                    }
                                }
                            )
                        )
                        if (primarySelectedClip != null) {
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Audio Operations"),
                                    children = listOf(
                                        ResolveContextMenuEntry(
                                            label = rAuto("Ripple Delete Silence..."),
                                            isDividerAfter = true,
                                            onClick = {
                                                controller.updateUi { it.copy(showRippleDeleteSilenceModal = true) }
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = rAuto("Increase by 1 dB"),
                                            onClick = {
                                                val audioPartnerIds = timeline.clips.filter { it.id in selIds }.mapNotNull { it.linkedClipId }.toSet()
                                                val allTargetIds = selIds + audioPartnerIds
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "+1 dB Audio Level") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else tl.copy(
                                                                clips = tl.clips.map { c ->
                                                                    if (c.id in allTargetIds) {
                                                                        c.copy(properties = c.properties.copy(audioVolumeDb = (c.properties.audioVolumeDb + 1f).coerceIn(-100f, 30f)))
                                                                    } else c
                                                                }
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = rAuto("Decrease by 1 dB"),
                                            onClick = {
                                                val audioPartnerIds = timeline.clips.filter { it.id in selIds }.mapNotNull { it.linkedClipId }.toSet()
                                                val allTargetIds = selIds + audioPartnerIds
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "-1 dB Audio Level") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else tl.copy(
                                                                clips = tl.clips.map { c ->
                                                                    if (c.id in allTargetIds) {
                                                                        c.copy(properties = c.properties.copy(audioVolumeDb = (c.properties.audioVolumeDb - 1f).coerceIn(-100f, 30f)))
                                                                    } else c
                                                                }
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = rAuto("Increase by 3 dB"),
                                            onClick = {
                                                val audioPartnerIds = timeline.clips.filter { it.id in selIds }.mapNotNull { it.linkedClipId }.toSet()
                                                val allTargetIds = selIds + audioPartnerIds
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "+3 dB Audio Level") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else tl.copy(
                                                                clips = tl.clips.map { c ->
                                                                    if (c.id in allTargetIds) {
                                                                        c.copy(properties = c.properties.copy(audioVolumeDb = (c.properties.audioVolumeDb + 3f).coerceIn(-100f, 30f)))
                                                                    } else c
                                                                }
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        ),
                                        ResolveContextMenuEntry(
                                            label = rAuto("Decrease by 3 dB"),
                                            onClick = {
                                                val audioPartnerIds = timeline.clips.filter { it.id in selIds }.mapNotNull { it.linkedClipId }.toSet()
                                                val allTargetIds = selIds + audioPartnerIds
                                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "-3 dB Audio Level") { p ->
                                                    p.copy(
                                                        timelines = p.timelines.map { tl ->
                                                            if (tl.id != timeline.id) tl else tl.copy(
                                                                clips = tl.clips.map { c ->
                                                                    if (c.id in allTargetIds) {
                                                                        c.copy(properties = c.properties.copy(audioVolumeDb = (c.properties.audioVolumeDb - 3f).coerceIn(-100f, 30f)))
                                                                    } else c
                                                                }
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        )
                                    )
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Normalize Audio Levels..."),
                                    onClick = {
                                        controller.updateUi { it.copy(showNormalizeAudioModalGlobal = true) }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = rStr("Save Clip to Power Bins", "パワービンにクリップを保存"),
                                    isDividerAfter = true,
                                    onClick = {
                                        controller.saveTimelineClipToPowerBins(primarySelectedClip.id)
                                    }
                                )
                            )
                        }
                        add(
                            ResolveContextMenuEntry(
                                label = "Clip Color",
                                children = ResolveStandardClipColors.map { (colorName, swatch) ->
                                    ResolveContextMenuEntry(
                                        label = colorName,
                                        swatchColor = swatch,
                                        isChecked = primarySelectedClip?.clipColor?.equals(colorName, ignoreCase = true) == true,
                                        onClick = {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Clip Color: $colorName") { p ->
                                                p.copy(
                                                    timelines = p.timelines.map { tl ->
                                                        if (tl.id != timeline.id) tl else tl.copy(
                                                            clips = tl.clips.map { c ->
                                                                if (c.id in selIds) c.copy(clipColor = colorName) else c
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                } + ResolveContextMenuEntry(
                                    label = "Clear Clip Color",
                                    enabled = selectedClipsList.any { it.clipColor.isNotBlank() },
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Clip Color") { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else tl.copy(
                                                        clips = tl.clips.map { c ->
                                                            if (c.id in selIds) c.copy(clipColor = "") else c
                                                        }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Flags",
                                children = ResolveStandardFlagColors.map { (flagName, swatch) ->
                                    val hasFlag = primarySelectedClip?.flags?.any { it.equals(flagName, ignoreCase = true) } == true
                                    ResolveContextMenuEntry(
                                        label = flagName,
                                        swatchColor = swatch,
                                        isChecked = hasFlag,
                                        onClick = {
                                            controller.mutateProject(
                                                UndoStackDomain.TIMELINE_EDITORIAL,
                                                if (hasFlag) "Removed $flagName Flag" else "Added $flagName Flag"
                                            ) { p ->
                                                p.copy(
                                                    timelines = p.timelines.map { tl ->
                                                        if (tl.id != timeline.id) tl else tl.copy(
                                                            clips = tl.clips.map { c ->
                                                                if (c.id !in selIds) c else {
                                                                    val nextFlags = if (hasFlag) {
                                                                        c.flags.filterNot { it.equals(flagName, ignoreCase = true) }
                                                                    } else if (c.flags.any { it.equals(flagName, ignoreCase = true) }) {
                                                                        c.flags
                                                                    } else {
                                                                        c.flags + flagName
                                                                    }
                                                                    c.copy(flags = nextFlags)
                                                                }
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                } + ResolveContextMenuEntry(
                                    label = "Clear All Flags",
                                    enabled = selectedClipsList.any { it.flags.isNotEmpty() },
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Clip Flags") { p ->
                                            p.copy(
                                                timelines = p.timelines.map { tl ->
                                                    if (tl.id != timeline.id) tl else tl.copy(
                                                        clips = tl.clips.map { c ->
                                                            if (c.id in selIds) c.copy(flags = emptyList()) else c
                                                        }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Find in Media Pool",
                                enabled = primarySelectedClip?.mediaPoolItemId != null,
                                isDividerAfter = true,
                                onClick = {
                                    val mid = primarySelectedClip?.mediaPoolItemId ?: return@ResolveContextMenuEntry
                                    val poolItem = project.mediaPool.firstOrNull { it.id == mid }
                                    controller.updateUi { ui ->
                                        ui.copy(
                                            editShowMediaPool = true,
                                            selectedBinId = poolItem?.binId?.ifBlank { "master" } ?: ui.selectedBinId,
                                            selectedMediaPoolItemIds = setOf(mid),
                                            sourceViewerMediaId = mid,
                                            statusBannerMessage = "Found '${poolItem?.name ?: primarySelectedClip.name}' in Media Pool"
                                        )
                                    }
                                }
                            )
                        )

                        // 7. Delete (Lift) & Ripple Delete
                        add(
                            ResolveContextMenuEntry(
                                label = "Delete (Lift)",
                                shortcut = "Backspace",
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Lift Deleted Clip(s)") { p ->
                                        p.copy(
                                            timelines = p.timelines.map {
                                                if (it.id == timeline.id) {
                                                    TimelineEditEngine.deleteSelectedClips(
                                                        timeline = it,
                                                        clipIds = selIds,
                                                        rippleDelete = false,
                                                        expandLinked = state.editLinkedSelection
                                                    )
                                                } else it
                                            }
                                        )
                                    }
                                    controller.updateUi { it.copy(selectedTimelineClipIds = emptySet()) }
                                }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Ripple Delete",
                                shortcut = "Shift+Backspace",
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Ripple Deleted Clip(s)") { p ->
                                        p.copy(
                                            timelines = p.timelines.map {
                                                if (it.id == timeline.id) {
                                                    TimelineEditEngine.deleteSelectedClips(
                                                        timeline = it,
                                                        clipIds = selIds,
                                                        rippleDelete = true,
                                                        expandLinked = state.editLinkedSelection
                                                    )
                                                } else it
                                            }
                                        )
                                    }
                                    controller.updateUi { it.copy(selectedTimelineClipIds = emptySet()) }
                                }
                            )
                        )
                    }
                }
            }

            ResolveCursorContextMenu(
                expanded = contextMenuOpen,
                cursorOffsetPx = contextMenuCursorOffset,
                onDismissRequest = onDismissContextMenu,
                items = timelineContextItems
            )
}
