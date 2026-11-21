/**
 * Marker inspector dialog (`Ctrl+M`) and non-blocking draggable floating utility windows in BookCut Studio.
 *
 * Hosts [ModifyMarkerModalDialog] for editing marker color, name, notes, keywords, and duration, together
 * with four `BoxScope` floating HUDs: [GoToTimecodeFloatingHud] (`=`/`+`/`-` absolute & relative timecode entry),
 * [DataBurnInFloatingWindow], [FloatingTimecodeWindow], and [UndoHistoryFloatingWindow].
 *
 * 【日本語】
 * マーカー編集ダイアログ（`Ctrl+M`）および非ブロッキング型のドラッグ移動可能なフローティングユーティリティ群。
 * マーカーの色・名前・メモ・キーワード・デュレーションを編集する [ModifyMarkerModalDialog] と、
 * タイムコードジャンプHUD [GoToTimecodeFloatingHud]、データバーンイン [DataBurnInFloatingWindow]、
 * フローティングタイムコード [FloatingTimecodeWindow]、Undo履歴ウィンドウ [UndoHistoryFloatingWindow] を提供します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.LocalTextFieldFocusNotifier
import io.github.bookcut.studio.core.ui.LocalTextFieldTokenTracker
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.core.ui.trackResolveTextFieldFocus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ============================================================================
// 10. MODIFY MARKER MODAL DIALOG / マーカー編集モーダル (`Ctrl+M` / `Mark > Modify Marker...`)
// ============================================================================

/**
 * Marker inspector & editor modal (`Ctrl+M`) for modifying marker color swatches, title, notes, keywords,
 * frame duration, and deleting markers on the timeline or clip.
 *
 * 【日本語】マーカーの色スウォッチ、名前、ノート、キーワード、デュレーション編集および削除を行うマーカー編集モーダル（`Ctrl+M`）。
 */
@Composable
fun ModifyMarkerModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val sourceMediaId = state.editingMarkerClipId?.takeIf { it.startsWith("media:") }?.removePrefix("media:")
    val sourceMedia = remember(project.mediaPool, sourceMediaId) {
        sourceMediaId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
    }
    val fps = (sourceMedia?.fps ?: timeline?.let { if (it.useCustomSettings) it.customFps else project.settings.timelineFrameRate })
        ?.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val playhead = timeline?.playheadFrame ?: 0L

    // Resolve whether we are editing a Source Media Marker, Timeline Clip Marker, or Timeline Marker
    val resolvedTarget = remember(
        sourceMedia,
        timeline,
        state.editingMarkerClipId,
        state.editingMarkerFrame,
        state.selectedTimelineClipIds,
        state.sourceViewerFrame,
        playhead
    ) {
        if (sourceMedia != null) {
            val localFrame = (state.editingMarkerFrame ?: state.sourceViewerFrame)
                .coerceIn(0L, sourceMedia.durationFrames.coerceAtLeast(1L))
            val existing = sourceMedia.markers.firstOrNull { it.frameId == localFrame }
                ?: sourceMedia.markers.minByOrNull { kotlin.math.abs(it.frameId - localFrame) }
                    ?.takeIf { kotlin.math.abs(it.frameId - localFrame) <= 2L }
            val resolvedFrame = existing?.frameId ?: localFrame
            Triple("media:${sourceMedia.id}", resolvedFrame, existing)
        } else if (timeline == null) {
            Triple<String?, Long, MarkerModel?>(null, 0L, null)
        } else {
            val explicitClip = state.editingMarkerClipId?.let { cid -> timeline.clips.firstOrNull { it.id == cid } }
            val intersectingSelectedClip = explicitClip ?: timeline.clips.firstOrNull { clip ->
                clip.id in state.selectedTimelineClipIds && playhead in clip.recordStartFrame until clip.recordEndFrame
            }

            if (intersectingSelectedClip != null) {
                val localFrame = state.editingMarkerFrame ?: (playhead - intersectingSelectedClip.recordStartFrame).coerceAtLeast(0L)
                val existing = intersectingSelectedClip.markers.firstOrNull { it.frameId == localFrame }
                    ?: intersectingSelectedClip.markers.minByOrNull { kotlin.math.abs(it.frameId - localFrame) }
                        ?.takeIf { kotlin.math.abs(it.frameId - localFrame) <= 2L }
                val targetFrame = existing?.frameId ?: localFrame
                Triple(intersectingSelectedClip.id, targetFrame, existing)
            } else {
                val targetTlFrame = state.editingMarkerFrame ?: playhead
                val existing = timeline.markers.firstOrNull { it.frameId == targetTlFrame }
                    ?: timeline.markers.minByOrNull { kotlin.math.abs(it.frameId - targetTlFrame) }
                        ?.takeIf { kotlin.math.abs(it.frameId - targetTlFrame) <= 2L }
                val resolvedFrame = existing?.frameId ?: targetTlFrame
                Triple(null, resolvedFrame, existing)
            }
        }
    }

    val targetClipId = resolvedTarget.first
    val targetFrame = resolvedTarget.second
    val existingMarker = resolvedTarget.third

    var markerColor by remember(targetClipId, targetFrame, existingMarker) {
        mutableStateOf(existingMarker?.color ?: "Blue")
    }
    var markerName by remember(targetClipId, targetFrame, existingMarker) {
        val nextNum = if (sourceMedia != null) {
            sourceMedia.markers.size + 1
        } else {
            (timeline?.markers?.size ?: 0) + 1
        }
        mutableStateOf(existingMarker?.name ?: "Marker $nextNum")
    }
    var markerNotes by remember(targetClipId, targetFrame, existingMarker) {
        mutableStateOf(existingMarker?.note ?: "")
    }
    var durationText by remember(targetClipId, targetFrame, existingMarker) {
        mutableStateOf((existingMarker?.durationFrames ?: 1L).toString())
    }
    var keywords by remember(targetClipId, targetFrame, existingMarker) {
        mutableStateOf(existingMarker?.keywords ?: emptyList())
    }
    var keywordInput by remember { mutableStateOf("") }

    val targetClipName = remember(sourceMedia, timeline, targetClipId) {
        sourceMedia?.name ?: timeline?.clips?.firstOrNull { it.id == targetClipId }?.name
    }
    val displayTc = remember(sourceMedia, timeline, targetClipId, targetFrame, fps) {
        if (sourceMedia != null) {
            TimecodeUtils.framesToTimecode(targetFrame, fps, sourceMedia.startTc.ifBlank { "01:00:00:00" })
        } else {
            val absFrame = if (targetClipId != null) {
                val clipStart = timeline?.clips?.firstOrNull { it.id == targetClipId }?.recordStartFrame ?: 0L
                clipStart + targetFrame
            } else targetFrame
            TimecodeUtils.framesToTimecode(absFrame, fps, timeline?.startTimecode ?: "01:00:00:00")
        }
    }

    Dialog(
        onDismissRequest = {
            controller.updateUi {
                it.copy(showModifyMarkerDialog = false, editingMarkerClipId = null, editingMarkerFrame = null)
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(480.dp)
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
                    imageVector = Icons.Default.Bookmark,
                    contentDescription = null,
                    tint = ResolveColors.MarkerColorPalette[markerColor] ?: ResolveColors.CoralRed,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        sourceMedia != null -> "Source Clip Marker (${sourceMedia.name}) @ $displayTc"
                        targetClipName != null -> "Clip Marker ($targetClipName) @ $displayTc"
                        else -> "Timeline Marker @ $displayTc"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f),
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
                // 16 Color Swatches
                Text("Marker Color", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResolveColors.MarkerColorPalette.entries.chunked(8).forEach { rowEntries ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            rowEntries.forEach { (colorName, swatch) ->
                                val selected = markerColor.equals(colorName, ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) Color.White else Color.Black.copy(alpha = 0.5f),
                                            shape = CircleShape
                                        )
                                        .clickable { markerColor = colorName },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = colorName,
                                            tint = Color.Black,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                SettingsLabeledRow("Name") {
                    ResolveTextField(
                        value = markerName,
                        onValueChange = { markerName = it },
                        placeholder = "Marker Name",
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                SettingsLabeledRow("Notes") {
                    ResolveTextField(
                        value = markerNotes,
                        onValueChange = { markerNotes = it },
                        placeholder = "Add review notes, VFX cue, or ADR instructions...",
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                SettingsLabeledRow("Duration (frames)") {
                    val durFrames = (durationText.toLongOrNull() ?: 1L).coerceAtLeast(1L)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ResolveTextField(
                            value = durationText,
                            onValueChange = { durationText = it.filter(Char::isDigit) },
                            monospace = true,
                            modifier = Modifier.width(90.dp)
                        )
                        Text(
                            text = "(${TimecodeUtils.framesToTimecode(durFrames, fps, "00:00:00:00")})",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextMuted
                        )
                    }
                }

                // Keywords chips + quick presets
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Keywords", fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ResolveTextField(
                            value = keywordInput,
                            onValueChange = { keywordInput = it },
                            placeholder = "Add keyword...",
                            modifier = Modifier.weight(1f)
                        )
                        ResolvePillButton(
                            text = "Add",
                            enabled = keywordInput.isNotBlank(),
                            onClick = {
                                val kw = keywordInput.trim()
                                if (kw.isNotEmpty() && kw !in keywords) {
                                    keywords = keywords + kw
                                }
                                keywordInput = ""
                            },
                            height = 24.dp
                        )
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("VFX", "ADR", "Color", "Client Note", "Approved").forEach { presetKw ->
                            val active = presetKw in keywords
                            ResolvePillButton(
                                text = if (active) "✓ $presetKw" else "+ $presetKw",
                                isPrimaryAccent = active,
                                onClick = {
                                    keywords = if (active) keywords - presetKw else keywords + presetKw
                                },
                                height = 20.dp
                            )
                        }
                    }
                    if (keywords.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            keywords.forEach { kw ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ResolveColors.TokenChipBg)
                                        .clickable { keywords = keywords - kw }
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(kw, fontSize = 10.sp, color = ResolveColors.TextPrimary)
                                    Text("×", fontSize = 10.sp, color = ResolveColors.CoralRed)
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Footer: Delete Marker | Cancel | Done
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ResolvePillButton(
                    text = "Delete Marker",
                    enabled = existingMarker != null,
                    onClick = {
                        controller.mutateProject(
                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                            bannerMessage = "Deleted marker at $displayTc"
                        ) { proj ->
                            if (sourceMedia != null) {
                                proj.copy(
                                    mediaPool = proj.mediaPool.map { item ->
                                        if (item.id == sourceMedia.id) {
                                            item.copy(markers = item.markers.filterNot { it.frameId == targetFrame })
                                        } else item
                                    }
                                )
                            } else {
                                val curTl = proj.activeTimeline ?: return@mutateProject proj
                                val updatedTl = if (targetClipId != null) {
                                    curTl.copy(
                                        clips = curTl.clips.map { clip ->
                                            if (clip.id == targetClipId) {
                                                clip.copy(markers = clip.markers.filterNot { it.frameId == targetFrame })
                                            } else clip
                                        }
                                    )
                                } else {
                                    curTl.copy(markers = curTl.markers.filterNot { it.frameId == targetFrame })
                                }
                                proj.copy(timelines = proj.timelines.map { if (it.id == updatedTl.id) updatedTl else it })
                            }
                        }
                        controller.updateUi {
                            it.copy(showModifyMarkerDialog = false, editingMarkerClipId = null, editingMarkerFrame = null)
                        }
                    }
                )
                Spacer(Modifier.weight(1f))
                ResolvePillButton(
                    text = "Cancel",
                    onClick = {
                        controller.updateUi {
                            it.copy(showModifyMarkerDialog = false, editingMarkerClipId = null, editingMarkerFrame = null)
                        }
                    },
                    modifier = Modifier.width(92.dp)
                )
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = "Done",
                    isPrimaryAccent = true,
                    onClick = {
                        val updatedMarker = MarkerModel(
                            frameId = targetFrame,
                            color = markerColor,
                            name = markerName.trim().ifBlank { "Marker" },
                            note = markerNotes.trim(),
                            durationFrames = (durationText.toLongOrNull() ?: 1L).coerceAtLeast(1L),
                            keywords = keywords,
                            annotations = existingMarker?.annotations ?: emptyList(),
                            customData = existingMarker?.customData.orEmpty()
                        )
                        controller.mutateProject(
                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                            bannerMessage = "Saved $markerColor marker '${updatedMarker.name}'"
                        ) { proj ->
                            if (sourceMedia != null) {
                                proj.copy(
                                    mediaPool = proj.mediaPool.map { item ->
                                        if (item.id == sourceMedia.id) {
                                            item.copy(
                                                markers = (item.markers.filterNot { it.frameId == targetFrame } + updatedMarker)
                                                    .sortedBy { it.frameId }
                                            )
                                        } else item
                                    }
                                )
                            } else {
                                val curTl = proj.activeTimeline ?: return@mutateProject proj
                                val updatedTl = if (targetClipId != null) {
                                    curTl.copy(
                                        clips = curTl.clips.map { clip ->
                                            if (clip.id == targetClipId) {
                                                clip.copy(
                                                    markers = (clip.markers.filterNot { it.frameId == targetFrame } + updatedMarker)
                                                        .sortedBy { it.frameId }
                                                )
                                            } else clip
                                        }
                                    )
                                } else {
                                    curTl.copy(
                                        markers = (curTl.markers.filterNot { it.frameId == targetFrame } + updatedMarker)
                                            .sortedBy { it.frameId }
                                    )
                                }
                                proj.copy(timelines = proj.timelines.map { if (it.id == updatedTl.id) updatedTl else it })
                            }
                        }
                        controller.updateUi {
                            it.copy(showModifyMarkerDialog = false, editingMarkerClipId = null, editingMarkerFrame = null)
                        }
                    },
                    modifier = Modifier.width(92.dp)
                )
            }
        }
    }
}

// ============================================================================
// 11. GO TO TIMECODE FLOATING HUD / タイムコード移動フローティングHUD (`=` / `+` / `-`)
// ============================================================================

/**
 * Non-blocking floating HUD (`=` / `+` / `-`) for jumping to an absolute timecode or offsetting the playhead
 * by relative frame/timecode deltas.
 *
 * 【日本語】絶対タイムコード指定または相対フレーム加減算（`=` / `+` / `-`）でプレイヘッドを即座にジャンプさせるフローティングHUD。
 */
@Composable
fun BoxScope.GoToTimecodeFloatingHud(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    if (!state.showGoToTimecodeHud) return

    val project = state.activeProject
    val timeline = project.activeTimeline
    val isSource = state.isSourceViewerFocused
    val sourceMedia = remember(project.mediaPool, state.sourceViewerMediaId, state.selectedMediaPoolItemIds) {
        val id = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull()
        project.mediaPool.firstOrNull { it.id == id }
    }

    val fps = when {
        isSource && sourceMedia != null -> sourceMedia.fps
        timeline?.useCustomSettings == true -> timeline.customFps
        else -> project.settings.timelineFrameRate
    }.takeIf { it.isFinite() && it > 0.0 } ?: 24.0

    val startTc = if (isSource) {
        sourceMedia?.startTc ?: "01:00:00:00"
    } else {
        timeline?.startTimecode ?: "01:00:00:00"
    }
    val currentFrame = if (isSource) state.sourceViewerFrame else (timeline?.playheadFrame ?: 0L)

    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val focusRequester = remember { FocusRequester() }
    val tokenTracker = LocalTextFieldTokenTracker.current
    val focusNotifier = LocalTextFieldFocusNotifier.current
    val hudFocusToken = remember { Any() }

    var tfValue by remember(state.goToTimecodeInitialBuffer) {
        val seed = state.goToTimecodeInitialBuffer
        mutableStateOf(TextFieldValue(text = seed, selection = TextRange(seed.length)))
    }

    fun releaseHudFocus() {
        if (tokenTracker != null) {
            tokenTracker(hudFocusToken, false)
        } else {
            focusNotifier(false)
        }
    }

    LaunchedEffect(hudFocusToken) {
        if (tokenTracker != null) {
            tokenTracker(hudFocusToken, true)
        } else {
            focusNotifier(true)
        }
        runCatching { focusRequester.requestFocus() }
    }
    DisposableEffect(hudFocusToken) {
        onDispose { releaseHudFocus() }
    }

    val rawEntry = tfValue.text
    val isRelative = rawEntry.trim().startsWith("+") || rawEntry.trim().startsWith("-")
    val resolvedFrame = remember(rawEntry, currentFrame, fps, startTc) {
        TimecodeUtils.resolveTimecodeEntry(
            rawEntry = rawEntry,
            currentPlayheadFrame = currentFrame,
            fps = fps,
            startTc = startTc
        )
    }
    val resolvedTc = remember(resolvedFrame, fps, startTc) {
        TimecodeUtils.framesToTimecode(resolvedFrame, fps, startTc)
    }

    fun closeGoToHud(banner: String? = null) {
        releaseHudFocus()
        controller.updateUi {
            it.copy(
                showGoToTimecodeHud = false,
                goToTimecodeInitialBuffer = "",
                statusBannerMessage = banner ?: it.statusBannerMessage
            )
        }
    }

    fun executeGoTo() {
        if (isSource) {
            controller.seekSourceFrame(resolvedFrame)
        } else {
            controller.seekTimelineFrame(resolvedFrame)
        }
        closeGoToHud("Jumped to $resolvedTc")
    }

    Column(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(top = 42.dp, end = 24.dp)
            .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
            .width(310.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF15161A))
            .border(1.5.dp, ResolveColors.CoralRed, RoundedCornerShape(6.dp))
    ) {
        DraggableFloatingHeader(
            title = if (isSource) "Go To Source Timecode" else "Go To Timeline Timecode",
            badgeText = if (isRelative) "OFFSET" else "TIMECODE",
            onDrag = { dx, dy ->
                dragOffsetX = (dragOffsetX + dx).coerceIn(-1200f, 300f)
                dragOffsetY = (dragOffsetY + dy).coerceIn(-40f, 800f)
            },
            onClose = { closeGoToHud() }
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BasicTextField(
                value = tfValue,
                onValueChange = { next ->
                    val filtered = next.text.filter { ch ->
                        ch.isDigit() || ch == ':' || ch == ';' || ch == '.' || ch == '+' || ch == '-'
                    }
                    tfValue = next.copy(text = filtered)
                },
                singleLine = true,
                textStyle = TextStyle(
                    fontSize = 18.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.CoralRed
                ),
                cursorBrush = SolidColor(ResolveColors.CoralRed),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF0B0C0E))
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    .focusRequester(focusRequester)
                    .trackResolveTextFieldFocus()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown) {
                            when (ev.key) {
                                Key.Enter, Key.NumPadEnter -> {
                                    executeGoTo()
                                    true
                                }
                                Key.Escape -> {
                                    closeGoToHud()
                                    true
                                }
                                else -> false
                            }
                        } else false
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                decorationBox = { inner ->
                    Box {
                        if (tfValue.text.isEmpty()) {
                            Text(
                                text = "01:00:00:00 or +15 / -1.00",
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextDisabled
                            )
                        }
                        inner()
                    }
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Target: $resolvedTc",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary
                    )
                    Text(
                        text = "Frame $resolvedFrame • Shorthand '.' = '00'",
                        fontSize = 9.sp,
                        color = ResolveColors.TextMuted
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ResolvePillButton(
                        text = "Cancel",
                        onClick = { closeGoToHud() },
                        height = 24.dp
                    )
                    ResolvePillButton(
                        text = "Go",
                        isPrimaryAccent = true,
                        onClick = { executeGoTo() },
                        height = 24.dp
                    )
                }
            }
        }
    }
}

// ============================================================================
// 12. DATA BURN-IN FLOATING WINDOW / データバーンイン設定ウィンドウ (`Workspace > Data Burn-In...`)
// ============================================================================

/**
 * Draggable floating Data Burn-In configuration window (`Workspace > Data Burn-In...`) controlling source/record
 * timecode, clip name, reel, frame number, and custom text overlays with opacity/position styling.
 *
 * 【日本語】ソース／レコードTC、クリップ名、フレーム番号、カスタム文字列の焼き込み表示・位置・不透明度を設定するデータバーンインウィンドウ。
 */
@Composable
fun BoxScope.DataBurnInFloatingWindow(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    if (!state.showDataBurnInWindow) return

    val settings = state.activeProject.settings
    val cfg = settings.dataBurnInConfig
    var scopeTab by remember { mutableStateOf("Project") } // "Project" | "Clip"
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    fun updateBurnIn(transform: (DataBurnInConfig) -> DataBurnInConfig) {
        controller.mutateProject(domain = UndoStackDomain.COLOR_AND_PHOTO, bannerMessage = null) { proj ->
            val nextCfg = transform(proj.settings.dataBurnInConfig)
            proj.copy(
                settings = proj.settings.copy(
                    dataBurnInConfig = nextCfg,
                    dataBurnInTimecode = nextCfg.recordTimecode || nextCfg.sourceTimecode,
                    dataBurnInClipName = nextCfg.clipName || nextCfg.sourceClipName
                )
            )
        }
    }

    Column(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .padding(end = 28.dp)
            .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
            .width(380.dp)
            .heightIn(max = 520.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF1F2026))
            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
    ) {
        DraggableFloatingHeader(
            title = "Data Burn-In",
            badgeText = if (cfg.hasAnyEnabled) "ACTIVE" else null,
            onDrag = { dx, dy ->
                dragOffsetX = (dragOffsetX + dx).coerceIn(-1200f, 300f)
                dragOffsetY = (dragOffsetY + dy).coerceIn(-450f, 450f)
            },
            onClose = { controller.updateUi { it.copy(showDataBurnInWindow = false) } }
        )

        // Project | Clip Scope Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("Project", "Clip").forEach { tab ->
                ResolvePillButton(
                    text = tab,
                    isPrimaryAccent = scopeTab == tab,
                    onClick = { scopeTab = tab },
                    height = 22.dp
                )
            }
            Spacer(Modifier.weight(1f))
            ResolvePillButton(
                text = "Clear All",
                enabled = cfg.hasAnyEnabled,
                onClick = { updateBurnIn { DataBurnInConfig() } },
                height = 22.dp
            )
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (scopeTab == "Project") {
                PrefsCheckboxRow(
                    label = "Record Timecode",
                    checked = cfg.recordTimecode,
                    onCheckedChange = { v -> updateBurnIn { it.copy(recordTimecode = v) } }
                )
                PrefsCheckboxRow(
                    label = "Source Timecode",
                    checked = cfg.sourceTimecode,
                    onCheckedChange = { v -> updateBurnIn { it.copy(sourceTimecode = v) } }
                )
                PrefsCheckboxRow(
                    label = "Record Frame Number",
                    checked = cfg.recordFrameNumber,
                    onCheckedChange = { v -> updateBurnIn { it.copy(recordFrameNumber = v) } }
                )
                PrefsCheckboxRow(
                    label = "Source Clip Name",
                    checked = cfg.sourceClipName,
                    onCheckedChange = { v -> updateBurnIn { it.copy(sourceClipName = v) } }
                )
                PrefsCheckboxRow(
                    label = "Timeline Clip Name",
                    checked = cfg.clipName,
                    onCheckedChange = { v -> updateBurnIn { it.copy(clipName = v) } }
                )
                PrefsCheckboxRow(
                    label = "Reel Name",
                    checked = cfg.reelName,
                    onCheckedChange = { v -> updateBurnIn { it.copy(reelName = v) } }
                )
            } else {
                PrefsCheckboxRow(
                    label = "Source Frame Number",
                    checked = cfg.sourceFrameNumber,
                    onCheckedChange = { v -> updateBurnIn { it.copy(sourceFrameNumber = v) } }
                )
                PrefsCheckboxRow(
                    label = "Source Timecode",
                    checked = cfg.sourceTimecode,
                    onCheckedChange = { v -> updateBurnIn { it.copy(sourceTimecode = v) } }
                )
                PrefsCheckboxRow(
                    label = "Source Clip Name",
                    checked = cfg.sourceClipName,
                    onCheckedChange = { v -> updateBurnIn { it.copy(sourceClipName = v) } }
                )
            }

            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            SettingsLabeledRow("Custom Text 1") {
                ResolveTextField(
                    value = cfg.customText1,
                    onValueChange = { txt -> updateBurnIn { it.copy(customText1 = txt) } },
                    placeholder = "e.g. PROPERTY OF CLIENT • WIP",
                    modifier = Modifier.fillMaxWidth()
                )
            }
            SettingsLabeledRow("Custom Text 2") {
                ResolveTextField(
                    value = cfg.customText2,
                    onValueChange = { txt -> updateBurnIn { it.copy(customText2 = txt) } },
                    placeholder = "Optional lower watermark",
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            ResolveParameterSlider(
                label = "Font Size (pt)",
                value = cfg.fontSizePt.toFloat(),
                valueRange = 12f..72f,
                onValueChange = { sz -> updateBurnIn { it.copy(fontSizePt = sz.roundToInt()) } },
                defaultValue = 28f,
                decimals = 0
            )
            ResolveParameterSlider(
                label = "Position X",
                value = cfg.positionX,
                valueRange = 0.05f..0.95f,
                onValueChange = { px -> updateBurnIn { it.copy(positionX = px) } },
                defaultValue = 0.50f,
                decimals = 2
            )
            ResolveParameterSlider(
                label = "Position Y",
                value = cfg.positionY,
                valueRange = 0.05f..0.95f,
                onValueChange = { py -> updateBurnIn { it.copy(positionY = py) } },
                defaultValue = 0.92f,
                decimals = 2
            )
            ResolveParameterSlider(
                label = "Background Opacity",
                value = cfg.opacity,
                valueRange = 0f..1f,
                onValueChange = { op -> updateBurnIn { it.copy(opacity = op) } },
                defaultValue = 0.75f,
                decimals = 2
            )
        }
    }
}

// ============================================================================
// 13. FLOATING TIMECODE WINDOW / フローティングタイムコードウィンドウ (`Workspace > Timecode Window`)
// ============================================================================

/**
 * High-contrast resizable/draggable Floating Timecode readout window (`Workspace > Timecode Window`).
 *
 * 【日本語】現在のタイムコードやフレーム番号を大きく高コントラストで常時表示するドラッグ可能なタイムコードウィンドウ。
 */
@Composable
fun BoxScope.FloatingTimecodeWindow(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    if (!state.showFloatingTimecodeWindow) return

    val project = state.activeProject
    val timeline = project.activeTimeline
    val fps = (if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate)
        .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val tlFrame = timeline?.playheadFrame ?: 0L
    val tlStartTc = timeline?.startTimecode ?: "01:00:00:00"

    // Resolve active clip under playhead for TCG / FCG source readout
    val activeClip = remember(timeline, tlFrame) {
        timeline?.clips
            ?.filter { it.trackType == TrackType.VIDEO && it.enabled && tlFrame in it.recordStartFrame until it.recordEndFrame }
            ?.maxByOrNull { it.trackIndex }
    }
    val activeSourceMedia = remember(project.mediaPool, activeClip, state.sourceViewerMediaId) {
        val id = activeClip?.mediaPoolItemId ?: state.sourceViewerMediaId
        project.mediaPool.firstOrNull { it.id == id }
    }
    val srcFrame = remember(state.isSourceViewerFocused, state.sourceViewerFrame, activeClip, tlFrame) {
        when {
            state.isSourceViewerFocused -> state.sourceViewerFrame
            activeClip != null -> activeClip.computeSourceFrameAt(tlFrame)
            else -> tlFrame
        }
    }
    val srcStartTc = activeSourceMedia?.startTc ?: "01:00:00:00"

    val readoutText = when (state.timecodeWindowMode) {
        "FCR" -> "%08d".format(Locale.US, tlFrame)
        "TCG" -> TimecodeUtils.framesToTimecode(srcFrame, activeSourceMedia?.fps ?: fps, srcStartTc)
        "FCG" -> "%08d".format(Locale.US, srcFrame)
        else -> TimecodeUtils.framesToTimecode(tlFrame, fps, tlStartTc) // "TCR"
    }

    val readoutTint = when (state.timecodeWindowMode) {
        "FCR" -> Color(0xFF66D9EF)
        "TCG" -> Color(0xFF4ADE80)
        "FCG" -> Color(0xFFFBBF24)
        else -> Color.White
    }

    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = 48.dp)
            .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
            .width(420.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF07080A))
            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
    ) {
        DraggableFloatingHeader(
            title = "Timecode",
            badgeText = state.timecodeWindowMode,
            onDrag = { dx, dy ->
                dragOffsetX = (dragOffsetX + dx).coerceIn(-900f, 900f)
                dragOffsetY = (dragOffsetY + dy).coerceIn(-40f, 800f)
            },
            onClose = { controller.updateUi { it.copy(showFloatingTimecodeWindow = false) } }
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = readoutText,
                fontSize = 36.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = readoutTint,
                letterSpacing = 1.5.sp
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.GlobalBarBg)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("TCR", "FCR", "TCG", "FCG").forEach { mode ->
                    ResolvePillButton(
                        text = mode,
                        isPrimaryAccent = state.timecodeWindowMode == mode,
                        onClick = { controller.updateUi { it.copy(timecodeWindowMode = mode) } },
                        height = 20.dp
                    )
                }
            }
            Text(
                text = "${timeline?.name ?: "No Timeline"} • ${formatFpsLabel(fps)} fps",
                fontSize = 10.sp,
                color = ResolveColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// ============================================================================
// 14. UNDO HISTORY FLOATING WINDOW / Undo操作履歴フローティングウィンドウ
// ============================================================================

/**
 * Draggable Undo/Redo History browser window (`Edit > History > Open History Window...`) supporting one-click
 * non-linear state jumping across the active undo domain.
 *
 * 【日本語】操作履歴スタックを一覧表示し、任意の履歴ステップへワンクリックで遡れるフローティングUndo履歴ウィンドウ。
 */
@Composable
fun BoxScope.UndoHistoryFloatingWindow(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    if (!state.showHistoryWindow) return

    val (entries, activeCursor) = remember(
        state.undoRevision,
        state.currentPage,
        state.activeProjectId,
        state.selectedTimelineClipIds,
        state.selectedMediaPoolItemIds
    ) {
        controller.getActiveHistory()
    }

    val domainBadge = when (state.currentPage.undoDomain) {
        UndoStackDomain.TIMELINE_EDITORIAL -> "Editorial"
        UndoStackDomain.FUSION_COMPOSITING -> "VFX"
        UndoStackDomain.COLOR_AND_PHOTO -> "Color / Photo"
    }

    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(top = 44.dp, start = 24.dp)
            .offset { IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt()) }
            .width(340.dp)
            .heightIn(min = 250.dp, max = 440.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF1E1F24))
            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
    ) {
        DraggableFloatingHeader(
            title = "Undo History",
            badgeText = domainBadge,
            onDrag = { dx, dy ->
                dragOffsetX = (dragOffsetX + dx).coerceIn(-40f, 1200f)
                dragOffsetY = (dragOffsetY + dy).coerceIn(-40f, 750f)
            },
            onClose = { controller.updateUi { it.copy(showHistoryWindow = false) } }
        )

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Chronological order — OLDEST AT TOP (index 0), MOST RECENT AT BOTTOM
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (entries.isEmpty()) {
                Text(
                    text = "No actions recorded in $domainBadge stack yet.",
                    fontSize = 11.sp,
                    color = ResolveColors.TextMuted,
                    modifier = Modifier.padding(12.dp)
                )
            } else {
                entries.forEach { item ->
                    val isCurrent = item.index == activeCursor
                    val isUndone = item.index > activeCursor
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                when {
                                    isCurrent -> ResolveColors.CoralRedDim
                                    else -> Color.Transparent
                                }
                            )
                            .border(
                                width = if (isCurrent) 1.dp else 0.dp,
                                color = if (isCurrent) ResolveColors.CoralRed else Color.Transparent,
                                shape = RoundedCornerShape(4.dp)
                            )
                            .clickable { controller.jumpToHistoryIndex(item.index) }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isCurrent) "●" else "${item.index}.",
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (isCurrent) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.width(24.dp)
                        )
                        Text(
                            text = item.actionLabel,
                            fontSize = 11.sp,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                            color = when {
                                isCurrent -> Color.White
                                isUndone -> ResolveColors.TextMuted.copy(alpha = 0.52f)
                                else -> ResolveColors.TextPrimary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (item.timestampMs > 0L) {
                            Text(
                                text = timeFormatter.format(Date(item.timestampMs)),
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (isUndone) ResolveColors.TextDisabled else ResolveColors.TextMuted
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.GlobalBarBg)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "State $activeCursor / ${(entries.size - 1).coerceAtLeast(0)}",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextMuted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ResolvePillButton(
                    text = "Undo",
                    enabled = controller.canUndo(),
                    onClick = { controller.undo() },
                    height = 22.dp
                )
                ResolvePillButton(
                    text = "Redo",
                    enabled = controller.canRedo(),
                    onClick = { controller.redo() },
                    height = 22.dp
                )
            }
        }
    }
}
