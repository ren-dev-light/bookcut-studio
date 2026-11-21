/**
 * BookCut Studio — Media Source Viewer, Smart Bin Rule Engine & Bins/Power Bins Sidebar (`ui.media`).
 *
 * Renders the upper-center Source Media Viewer (continuous scrub bar, In/Out subclip marking, J/K/L
 * shuttle transport, zoom presets), `createSubclipFromInOut`, the `evaluateSmartBinDefinition` multi-rule
 * filter engine (`All`/`Any` predicates across metadata & technical specs), `SmartBinEditorModal`, and
 * the left-lower hierarchical Master Bins, Auto Smart Bins, User Smart Bins, and cross-project Power Bins tree.
 *
 * 日本語:
 * BookCut Studio のメディアソースビューア・スマートビン評価エンジン・ビン／パワービンサイドバー（`ui.media`）。
 * スクラブバー・In/Out サブクリップ作成・J/K/L トランスポートを備えたソースビューア、複数条件（`All`/`Any`）対応の
 * スマートビン判定エンジン（`evaluateSmartBinDefinition`）と編集モーダル、およびマスタービン・スマートビン・
 * プロジェクト横断パワービンの階層サイドバーを提供します。
 */
package io.github.bookcut.studio.ui.media

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

// ============================================================================
// UPPER-CENTER/RIGHT: SOURCE MEDIA VIEWER + `pointerInput(Unit)` SCRUB BAR
// ============================================================================

/**
 * Media Page Source Viewer with continuous scrub bar, In/Out subclip markers, zoom selector, and J/K/L transport.
 * 日本語: 連続スクラブバー・In/Out マーカー・ズーム選択・J/K/L トランスポートを備えたソースメディアビューア。
 */
@Composable
internal fun MediaSourceViewerPanel(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    sourceMedia: MediaPoolItem?,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val maxFrames = (sourceMedia?.durationFrames ?: 120L).coerceAtLeast(1L)
    val currentFrame = state.sourceViewerFrame.coerceIn(0L, (maxFrames - 1L).coerceAtLeast(0L))
    val rawFps = sourceMedia?.fps ?: project.settings.timelineFrameRate
    val safeFps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val currentTc = TimecodeUtils.framesToTimecode(currentFrame, safeFps, sourceMedia?.startTc ?: "00:00:00:00")

    Column(modifier = modifier.background(ResolveColors.ViewerSurround)) {
        // Viewer Top Bar (`28dp`, `#212126`)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ResolveViewerZoomDropdown(
                currentPreset = state.viewerZoomPreset,
                onSelectPreset = { preset ->
                    controller.updateUi {
                        it.copy(
                            viewerZoomPreset = preset,
                            viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                        )
                    }
                }
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = sourceMedia?.name ?: "No Clip Selected",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (sourceMedia?.type == MediaItemType.SUBCLIP) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "SUBCLIP",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF6AB0E8)
                )
            }
            if (!sourceMedia?.syncedAudioMediaId.isNullOrBlank()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "SYNC ♪",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.MeterSafeGreen
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = currentTc,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary
            )
            Spacer(Modifier.width(6.dp))
            if (sourceMedia != null) {
                ResolveProxyBadgePill(
                    hasProxy = !sourceMedia.proxyFilePath.isNullOrBlank(),
                    proxyStatus = sourceMedia.proxyStatus,
                    proxiesDisabledGlobally = project.settings.proxyHandlingModeEnum == ProxyHandlingMode.DISABLE_ALL_PROXIES,
                    hasOptimized = !sourceMedia.optimizedMediaFilePath.isNullOrBlank()
                )
                Spacer(Modifier.width(4.dp))
            }
            Box(
                modifier = Modifier
                    .background(ResolveColors.ElevatedCardBg, RoundedCornerShape(2.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                val badge = when {
                    sourceMedia?.isRawStill == true -> "RAW"
                    (sourceMedia?.width ?: 0) >= 3840 -> "UHD"
                    else -> "HD"
                }
                Text(
                    text = badge,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextSecondary
                )
            }
        }

        // Source Viewport (ungraded raw source preview) + Cursor-Anchored Right-Click Menu
        var viewerMenuOpen by remember { mutableStateOf(false) }
        var viewerMenuOffset by remember { mutableStateOf(Offset.Zero) }
        val isPoolClip = sourceMedia != null && (project.mediaPool.any { it.id == sourceMedia.id } || state.powerBinItems.any { it.id == sourceMedia.id })

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .desktopContextMenu { offset ->
                    viewerMenuOffset = offset
                    viewerMenuOpen = true
                }
        ) {
            ResolveFrameViewport(
                project = project,
                isSourceViewer = true,
                sourceMediaItem = sourceMedia,
                frameIndex = currentFrame,
                customLuts = controller.customLuts,
                isPlaying = state.isPlaying,
                viewerZoomPreset = state.viewerZoomPreset,
                viewerZoomResetSignal = state.viewerZoomResetSignal,
                showSafeAreaGuides = state.safeAreaEnabled,
                showActionSafe = state.showActionSafe,
                showTitleSafe = state.showTitleSafe,
                showCenterCrosshair = state.showCenterCrosshair,
                safeAreaAspectOverlay = state.safeAreaAspectOverlay,
                modifier = Modifier.fillMaxSize()
            )

            ResolveCursorContextMenu(
                expanded = viewerMenuOpen,
                cursorOffsetPx = viewerMenuOffset,
                onDismissRequest = { viewerMenuOpen = false },
                items = listOf(
                    ResolveContextMenuEntry(
                        label = "Set Poster Frame",
                        shortcut = "Ctrl+P",
                        enabled = sourceMedia != null && isPoolClip && sourceMedia.type != MediaItemType.TIMELINE && sourceMedia.type != MediaItemType.PHOTO_ALBUM,
                        onClick = {
                            val targetMedia = sourceMedia ?: return@ResolveContextMenuEntry
                            val clamped = currentFrame.coerceIn(0L, max(0L, targetMedia.durationFrames - 1L))
                            if (state.powerBinItems.any { it.id == targetMedia.id } && project.mediaPool.none { it.id == targetMedia.id }) {
                                controller.updateUi { st ->
                                    st.copy(
                                        powerBinItems = st.powerBinItems.map { if (it.id == targetMedia.id) it.copy(posterFrame = clamped) else it },
                                        statusBannerMessage = "Set Poster Frame on '${targetMedia.name}' at ${clamped}f"
                                    )
                                }
                            } else {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Poster Frame on '${targetMedia.name}' at ${clamped}f") { proj ->
                                    proj.copy(mediaPool = proj.mediaPool.map { if (it.id == targetMedia.id) it.copy(posterFrame = clamped) else it })
                                }
                            }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Clear Poster Frame",
                        enabled = sourceMedia?.posterFrame != null && isPoolClip,
                        isDividerAfter = true,
                        onClick = {
                            val targetMedia = sourceMedia ?: return@ResolveContextMenuEntry
                            if (state.powerBinItems.any { it.id == targetMedia.id } && project.mediaPool.none { it.id == targetMedia.id }) {
                                controller.updateUi { st ->
                                    st.copy(
                                        powerBinItems = st.powerBinItems.map { if (it.id == targetMedia.id) it.copy(posterFrame = null) else it },
                                        statusBannerMessage = "Cleared Poster Frame on '${targetMedia.name}'"
                                    )
                                }
                            } else {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Poster Frame on '${targetMedia.name}'") { proj ->
                                    proj.copy(mediaPool = proj.mediaPool.map { if (it.id == targetMedia.id) it.copy(posterFrame = null) else it })
                                }
                            }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Zoom to Fit",
                        shortcut = "Z",
                        isChecked = state.viewerZoomPreset == "Fit",
                        onClick = {
                            controller.updateUi { it.copy(viewerZoomPreset = "Fit", viewerZoomResetSignal = it.viewerZoomResetSignal + 1L) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Zoom 50%",
                        isChecked = state.viewerZoomPreset == "50%",
                        onClick = {
                            controller.updateUi { it.copy(viewerZoomPreset = "50%", viewerZoomResetSignal = it.viewerZoomResetSignal + 1L) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Zoom 100%",
                        isChecked = state.viewerZoomPreset == "100%",
                        onClick = {
                            controller.updateUi { it.copy(viewerZoomPreset = "100%", viewerZoomResetSignal = it.viewerZoomResetSignal + 1L) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Zoom 200%",
                        isChecked = state.viewerZoomPreset == "200%",
                        isDividerAfter = true,
                        onClick = {
                            controller.updateUi { it.copy(viewerZoomPreset = "200%", viewerZoomResetSignal = it.viewerZoomResetSignal + 1L) }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Mark In",
                        shortcut = "I",
                        enabled = sourceMedia != null,
                        onClick = { controller.markIn() }
                    ),
                    ResolveContextMenuEntry(
                        label = "Mark Out",
                        shortcut = "O",
                        enabled = sourceMedia != null,
                        onClick = { controller.markOut() }
                    ),
                    ResolveContextMenuEntry(
                        label = "Clear In and Out",
                        shortcut = "Alt+X",
                        enabled = sourceMedia?.markInFrame != null || sourceMedia?.markOutFrame != null,
                        isDividerAfter = true,
                        onClick = { controller.clearMarkInOut() }
                    ),
                    ResolveContextMenuEntry(
                        label = "Create Subclip",
                        shortcut = "Alt+B",
                        enabled = sourceMedia != null && isPoolClip && sourceMedia.type != MediaItemType.TIMELINE && sourceMedia.type != MediaItemType.PHOTO_ALBUM,
                        onClick = {
                            sourceMedia?.let { createSubclipFromInOut(it, state, controller) }
                        }
                    )
                )
            )
        }

        // Precision Desktop Mouse Scrub Bar (`pointerInput(Unit)` + `rememberUpdatedState`) + Transport Controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            val latestMaxFrames by rememberUpdatedState(maxFrames)
            val latestController by rememberUpdatedState(controller)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sourceMedia?.markInFrame?.let { inF ->
                    Text("IN $inF", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.CoralRed)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(18.dp)
                        .pointerInput(Unit) {
                            fun xToFrame(px: Float): Long {
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val frac = (px / w).coerceIn(0f, 1f)
                                return (frac * (latestMaxFrames - 1L).coerceAtLeast(0L)).roundToLong()
                            }
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                down.consume()
                                latestController.seekSourceFrame(xToFrame(down.position.x))
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                    if (!ch.pressed) break
                                    ch.consume()
                                    latestController.seekSourceFrame(xToFrame(ch.position.x))
                                }
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        if (size.width <= 4f || size.height <= 4f) return@Canvas
                        val cy = size.height * 0.5f
                        val denom = (maxFrames - 1L).coerceAtLeast(1L).toFloat()
                        val playFrac = (currentFrame.toFloat() / denom).coerceIn(0f, 1f)
                        val playX = playFrac * size.width

                        // Track background
                        drawLine(
                            color = ResolveColors.InputFieldBg,
                            start = Offset(0f, cy),
                            end = Offset(size.width, cy),
                            strokeWidth = 4.dp.toPx()
                        )

                        // Mark In..Out range highlight
                        val inF = sourceMedia?.markInFrame
                        val outF = sourceMedia?.markOutFrame
                        if (inF != null || outF != null) {
                            val inclOut = outF?.let { (it - 1L).coerceAtLeast(0L) } ?: (maxFrames - 1L).coerceAtLeast(0L)
                            val x0 = ((inF ?: 0L).toFloat() / denom).coerceIn(0f, 1f) * size.width
                            val x1 = (inclOut.toFloat() / denom).coerceIn(0f, 1f) * size.width
                            drawLine(
                                color = ResolveColors.TextSecondary.copy(alpha = 0.65f),
                                start = Offset(min(x0, x1), cy),
                                end = Offset(max(x0, x1), cy),
                                strokeWidth = 5.dp.toPx()
                            )
                            if (inF != null) {
                                drawLine(ResolveColors.CoralRed, Offset(x0, 2f), Offset(x0, size.height - 2f), 2f)
                            }
                            if (outF != null) {
                                drawLine(ResolveColors.CoralRed, Offset(x1, 2f), Offset(x1, size.height - 2f), 2f)
                            }
                        }

                        // Played progress
                        drawLine(
                            color = ResolveColors.CoralRed,
                            start = Offset(0f, cy),
                            end = Offset(playX, cy),
                            strokeWidth = 3.dp.toPx()
                        )

                        // Clip markers
                        sourceMedia?.markers?.forEach { mk ->
                            val mx = (mk.frameId.toFloat() / denom).coerceIn(0f, 1f) * size.width
                            val mc = ResolveColors.MarkerColorPalette[mk.color] ?: Color(0xFF42A5F5)
                            drawCircle(mc, radius = 3.dp.toPx(), center = Offset(mx, 3.dp.toPx()))
                        }

                        // Playhead handle
                        drawCircle(
                            color = ResolveColors.TextPrimary,
                            radius = 5.5.dp.toPx(),
                            center = Offset(playX, cy)
                        )
                    }
                }
                sourceMedia?.markOutFrame?.let { outF ->
                    val inclOut = (outF - 1L).coerceAtLeast(0L)
                    val markedDur = (outF - (sourceMedia.markInFrame ?: 0L)).coerceAtLeast(0L)
                    Text("OUT $inclOut (${markedDur}f)", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.CoralRed)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (state.editDimAudio) Icons.Default.VolumeDown else Icons.Default.VolumeUp,
                    contentDescription = "Audio Preview",
                    tint = if (state.editDimAudio) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable { controller.updateUi { it.copy(editDimAudio = !it.editDimAudio) } }
                )
                Spacer(Modifier.weight(1f))

                // J/K/L & Frame Step Transport
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Go to Start",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(17.dp).clickable { controller.seekSourceFrame(0L) }
                    )
                    Icon(
                        imageVector = Icons.Default.FastRewind,
                        contentDescription = "Reverse J",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(17.dp).clickable { controller.shuttleReverseJ() }
                    )
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "Stop K",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(17.dp).clickable { controller.shuttleStopK() }
                    )
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = if (state.isPlaying) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                        modifier = Modifier.size(19.dp).clickable { controller.togglePlayPause() }
                    )
                    Icon(
                        imageVector = Icons.Default.FastForward,
                        contentDescription = "Forward L",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(17.dp).clickable { controller.shuttleForwardL() }
                    )
                    Icon(
                        imageVector = Icons.Default.Loop,
                        contentDescription = "Loop Playback",
                        tint = if (state.loopPlayback) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        modifier = Modifier.size(16.dp).clickable {
                            controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) }
                        }
                    )
                }

                Spacer(Modifier.weight(1f))

                // Mark In [I] / Mark Out [O] / Create Subclip
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "[ In",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (sourceMedia?.markInFrame != null) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                        modifier = Modifier.clickable { controller.markIn() }
                    )
                    Text(
                        text = "Out ]",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (sourceMedia?.markOutFrame != null) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                        modifier = Modifier.clickable { controller.markOut() }
                    )
                    if (sourceMedia != null && (sourceMedia.markInFrame != null || sourceMedia.markOutFrame != null)) {
                        Text(
                            text = "+Subclip",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF6AB0E8),
                            modifier = Modifier.clickable {
                                createSubclipFromInOut(sourceMedia, state, controller)
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Creates a bounded `SUBCLIP` Media Pool item from the active Source Viewer `[markIn, markOut]` range.
 * 日本語: ソースビューア上の `[markIn, markOut]` 範囲から新しいサブクリップを生成してメディアプールへ追加します。
 */
internal fun createSubclipFromInOut(
    sourceMedia: MediaPoolItem,
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val inF = (sourceMedia.markInFrame ?: 0L).coerceAtLeast(0L)
    val outF = (sourceMedia.markOutFrame ?: sourceMedia.durationFrames).coerceAtLeast(inF + 1L)
    val safeFps = sourceMedia.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val subId = "subclip_${UUID.randomUUID().toString().take(8)}"
    val baseName = sourceMedia.name.substringBeforeLast('.')
    val subItem = sourceMedia.copy(
        id = subId,
        binId = SourceTapeHelper.writableTargetBinId(state.selectedBinId, state.activeProject.bins),
        name = "${baseName}_Subclip_${inF}_${outF}",
        type = MediaItemType.SUBCLIP,
        parentMediaId = sourceMedia.parentMediaId ?: sourceMedia.id,
        subclipInFrame = sourceMedia.subclipInFrame + inF,
        subclipOutFrame = sourceMedia.subclipInFrame + outF,
        durationFrames = (outF - inF).coerceAtLeast(1L),
        startTc = TimecodeUtils.framesToTimecode(inF, safeFps, sourceMedia.startTc),
        markInFrame = null,
        markOutFrame = null
    )
    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Created Subclip '${subItem.name}'"
    ) { proj ->
        proj.copy(mediaPool = proj.mediaPool + subItem)
    }
    controller.updateUi {
        it.copy(
            selectedMediaPoolItemIds = setOf(subId),
            sourceViewerMediaId = subId,
            sourceViewerFrame = 0L
        )
    }
}

// ============================================================================
// SMART BIN EVALUATOR & MULTI-RULE MODAL
// ============================================================================

/**
 * Evaluates whether [item] satisfies [def]'s multi-rule (`All` / `Any`) Smart Bin filter predicates.
 * 日本語: 指定されたメディアプール項目がスマートビン定義の条件ルール（すべて一致／いずれか一致）を満たすか判定します。
 */
internal fun evaluateSmartBinDefinition(def: SmartBinDefinition, item: MediaPoolItem): Boolean {
    if (def.rules.isEmpty()) return true
    val safeFps = item.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val evalRule: (SmartBinRule) -> Boolean = { rule ->
        val needle = rule.value.trim()
        val fieldLower = rule.field.lowercase(Locale.US)
        val opLower = rule.operator.lowercase(Locale.US)
        val fieldValStr: String = when (fieldLower) {
            "clip name", "name" -> item.name
            "type", "clip type" -> "${item.type.name} ${item.type.label}"
            "codec", "video codec" -> "${item.videoCodec} ${item.audioCodec}"
            "resolution" -> "${item.width}x${item.height}"
            "fps", "frame rate" -> item.fps.toString()
            "duration" -> TimecodeUtils.framesToTimecode(item.durationFrames, safeFps)
            "keywords" -> item.keywords.joinToString(",")
            "flag", "flags" -> item.flags.joinToString(",")
            "rating" -> item.photoRatingStars.toString()
            "scene" -> item.scene
            "shot" -> item.shot
            "take" -> item.take
            else -> item.name
        }
        val isTypeField = fieldLower == "type" || fieldLower == "clip type"
        val isFpsField = fieldLower == "fps" || fieldLower == "frame rate"
        when (opLower) {
            "is", "equals" -> when {
                isTypeField -> item.type.name.equals(needle, ignoreCase = true) ||
                    item.type.label.equals(needle, ignoreCase = true)
                isFpsField -> fieldValStr.equals(needle, ignoreCase = true) ||
                    (needle.toDoubleOrNull()?.let { abs(item.fps - it) < 0.01 } == true)
                else -> fieldValStr.equals(needle, ignoreCase = true)
            }
            "is not" -> when {
                isTypeField -> !item.type.name.equals(needle, ignoreCase = true) &&
                    !item.type.label.equals(needle, ignoreCase = true)
                isFpsField -> !fieldValStr.equals(needle, ignoreCase = true) &&
                    (needle.toDoubleOrNull()?.let { abs(item.fps - it) < 0.01 } != true)
                else -> !fieldValStr.equals(needle, ignoreCase = true)
            }
            "starts with" -> fieldValStr.startsWith(needle, ignoreCase = true)
            ">" -> {
                val lhs = extractComparableMetric(rule.field, item, fieldValStr)
                val rhs = needle.toDoubleOrNull()
                    ?: Regex("\\d+(\\.\\d+)?").find(needle)?.value?.toDoubleOrNull()
                    ?: 0.0
                lhs > rhs
            }
            "<" -> {
                val lhs = extractComparableMetric(rule.field, item, fieldValStr)
                val rhs = needle.toDoubleOrNull()
                    ?: Regex("\\d+(\\.\\d+)?").find(needle)?.value?.toDoubleOrNull()
                    ?: 0.0
                lhs < rhs
            }
            else -> fieldValStr.contains(needle, ignoreCase = true)
        }
    }
    return if (def.matchAll) def.rules.all(evalRule) else def.rules.any(evalRule)
}

/**
 * Extracts a numeric metric (`FPS`, `Resolution`, `Duration`, `Usage`, `Audio Channels`) for Smart Bin comparisons.
 * 日本語: スマートビン条件比較用にメディア項目から数値メトリクス（FPS・尺・使用回数等）を抽出します。
 */
internal fun extractComparableMetric(field: String, item: MediaPoolItem, fallbackStr: String): Double =
    when (field.lowercase(Locale.US)) {
        "rating" -> item.photoRatingStars.toDouble()
        "resolution" -> item.width.toDouble()
        "fps", "frame rate" -> item.fps
        "duration" -> {
            val safeFps = item.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            item.durationFrames.toDouble() / safeFps
        }
        else -> fallbackStr.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: 0.0
    }

/**
 * Interactive modal dialog for creating and editing multi-rule Smart Bin definitions with live match count preview.
 * 日本語: 複数ルール条件と一致件数プレビューを備えるスマートビン新規作成・編集モーダルダイアログ。
 */
@Composable
internal fun SmartBinEditorModal(
    project: ResolveProject,
    initialSmartBin: SmartBinDefinition?,
    onDismiss: () -> Unit,
    onSave: (SmartBinDefinition) -> Unit
) {
    var nameDraft by remember(initialSmartBin?.id) {
        mutableStateOf(initialSmartBin?.name ?: "Smart Bin ${project.smartBins.size + 1}")
    }
    var matchAll by remember(initialSmartBin?.id) {
        mutableStateOf(initialSmartBin?.matchAll ?: true)
    }
    var rules by remember(initialSmartBin?.id) {
        mutableStateOf(
            initialSmartBin?.rules?.takeIf { it.isNotEmpty() }
                ?: listOf(SmartBinRule(field = "Clip Name", operator = "contains", value = ""))
        )
    }

    val previewDef = remember(nameDraft, matchAll, rules) {
        SmartBinDefinition(
            id = initialSmartBin?.id ?: "smart_${UUID.randomUUID().toString().take(8)}",
            name = nameDraft.ifBlank { "Smart Bin" },
            matchAll = matchAll,
            rules = rules
        )
    }
    val matchCount = remember(project.mediaPool, previewDef) {
        project.mediaPool.count { evaluateSmartBinDefinition(previewDef, it) }
    }

    val fieldChoices = listOf("Clip Name", "Type", "Codec", "Resolution", "FPS", "Duration", "Keywords", "Flag", "Rating", "Scene", "Shot", "Take")
    val operatorChoices = listOf("contains", "is", "is not", "starts with", ">", "<")

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(620.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoAwesomeMotion, contentDescription = null, tint = ResolveColors.CoralRed, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (initialSmartBin == null) "Create Smart Bin" else "Edit Smart Bin",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Matches $matchCount of ${project.mediaPool.size} clips",
                    fontSize = 11.sp,
                    color = ResolveColors.MeterSafeGreen
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Name:", fontSize = 11.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(56.dp))
                ResolveTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    placeholder = "Smart Bin Name",
                    modifier = Modifier.weight(1f)
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(true to "Match All", false to "Match Any").forEach { (isAll, lbl) ->
                        val sel = matchAll == isAll
                        Box(
                            modifier = Modifier
                                .background(if (sel) ResolveColors.CoralRed else Color.Transparent)
                                .clickable { matchAll = isAll }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(lbl, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 260.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rules.forEachIndexed { idx, rule ->
                    var fieldMenuOpen by remember { mutableStateOf(false) }
                    var opMenuOpen by remember { mutableStateOf(false) }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Field Dropdown
                        Box {
                            Row(
                                modifier = Modifier
                                    .width(124.dp)
                                    .height(26.dp)
                                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                    .clickable { fieldMenuOpen = true }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(rule.field, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                                Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                            }
                            DropdownMenu(
                                expanded = fieldMenuOpen,
                                onDismissRequest = { fieldMenuOpen = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                fieldChoices.forEach { fc ->
                                    DropdownMenuItem(
                                        text = { Text(fc, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                        onClick = {
                                            fieldMenuOpen = false
                                            rules = rules.mapIndexed { i, r -> if (i == idx) r.copy(field = fc) else r }
                                        }
                                    )
                                }
                            }
                        }

                        // Operator Dropdown
                        Box {
                            Row(
                                modifier = Modifier
                                    .width(102.dp)
                                    .height(26.dp)
                                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                    .clickable { opMenuOpen = true }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(rule.operator, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                                Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                            }
                            DropdownMenu(
                                expanded = opMenuOpen,
                                onDismissRequest = { opMenuOpen = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                operatorChoices.forEach { op ->
                                    DropdownMenuItem(
                                        text = { Text(op, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                        onClick = {
                                            opMenuOpen = false
                                            rules = rules.mapIndexed { i, r -> if (i == idx) r.copy(operator = op) else r }
                                        }
                                    )
                                }
                            }
                        }

                        ResolveTextField(
                            value = rule.value,
                            onValueChange = { v ->
                                rules = rules.mapIndexed { i, r -> if (i == idx) r.copy(value = v) else r }
                            },
                            placeholder = "Criteria value...",
                            modifier = Modifier.weight(1f)
                        )

                        IconButton(
                            onClick = {
                                if (rules.size > 1) {
                                    rules = rules.filterIndexed { i, _ -> i != idx }
                                }
                            },
                            enabled = rules.size > 1,
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(Icons.Default.RemoveCircleOutline, contentDescription = "Remove Rule", tint = ResolveColors.TextMuted, modifier = Modifier.size(15.dp))
                        }
                        IconButton(
                            onClick = {
                                rules = rules + SmartBinRule(field = "Keywords", operator = "contains", value = "")
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(Icons.Default.AddCircleOutline, contentDescription = "Add Rule", tint = ResolveColors.CoralRed, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ResolvePillButton(text = "Cancel", onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = "Save Smart Bin",
                    isPrimaryAccent = true,
                    onClick = { onSave(previewDef) }
                )
            }
        }
    }
}

// ============================================================================
// LOWER-LEFT: BINS + SMART BINS (Auto + Multi-Rule) + POWER BINS
// ============================================================================

/**
 * Left-lower sidebar tree displaying Master Bins, Auto Smart Bins, User Smart Bins, and cross-project Power Bins.
 * 日本語: マスタービン・自動スマートビン・カスタムスマートビン・プロジェクト横断パワービンを表示する階層サイドバー。
 */
@Composable
internal fun MediaBinsSidebar(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    selectedBinId: String,
    activeSmartFilter: String?,
    binDropTracker: MediaBinDropTracker,
    onSelectBin: (String) -> Unit,
    onSelectSmartFilter: (String) -> Unit,
    onOpenSmartBinModal: (SmartBinDefinition?) -> Unit,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val rawNormalBins = project.bins.filter { !it.isPowerBin && !it.isSmartBin }
    val normalBins = remember(rawNormalBins) {
        if (rawNormalBins.none { it.id == "master" }) {
            listOf(MediaBin(id = "master", name = "Master")) + rawNormalBins
        } else {
            rawNormalBins
        }
    }
    val hierarchicalBins = remember(normalBins) {
        val byId = normalBins.associateBy { it.id }
        val childrenMap = normalBins.groupBy { bin ->
            val pid = bin.parentBinId
            if (pid != null && pid != bin.id && byId.containsKey(pid)) pid else null
        }
        val ordered = ArrayList<Pair<MediaBin, Int>>(normalBins.size)
        val visited = HashSet<String>()
        fun visit(bin: MediaBin, depth: Int) {
            if (!visited.add(bin.id)) return
            ordered.add(bin to depth)
            childrenMap[bin.id].orEmpty().forEach { child -> visit(child, depth + 1) }
        }
        childrenMap[null].orEmpty().forEach { root -> visit(root, 0) }
        normalBins.forEach { leftover -> if (leftover.id !in visited) visit(leftover, 0) }
        ordered
    }
    val powerBins = project.bins.filter { it.isPowerBin }.ifEmpty {
        listOf(MediaBin(id = "power_master", name = "Master", isPowerBin = true))
    }
    val autoSmartFilters = listOf(
        "video" to "Video",
        "audio" to "Audio",
        "stills" to "Stills",
        "timelines" to "Timelines",
        "subclips" to "Subclips",
        "multicam" to "Multicam",
        "flagged" to "Flagged Clips",
        "picks" to "Photo Picks (♥)"
    )

    var renamingBin by remember { mutableStateOf<MediaBin?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var emptySidebarMenuOpen by remember { mutableStateOf(false) }
    var emptySidebarMenuOffset by remember { mutableStateOf(Offset.Zero) }

    val isDraggingClip = state.activeDragPayload is ResolveDragPayload.MediaPoolClip
    val hoveredDropBinId = if (isDraggingClip) binDropTracker.findHoveredBinId() else null

    fun createNewBin(parentBinId: String, isPowerBin: Boolean = false) {
        val newBinId = "bin_${UUID.randomUUID().toString().take(6)}"
        val nextIdx = (if (isPowerBin) powerBins.size else normalBins.size).coerceAtLeast(1)
        val label = if (isPowerBin) "Power Bin $nextIdx" else "Bin $nextIdx"
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created $label") { proj ->
            proj.copy(
                bins = proj.bins + MediaBin(
                    id = newBinId,
                    name = label,
                    parentBinId = parentBinId,
                    isPowerBin = isPowerBin
                )
            )
        }
        if (isPowerBin) {
            controller.updateUi { it.copy(showPowerBins = true) }
        }
        onSelectBin(newBinId)
    }

    fun createTimelineUsingClipIds(clipIds: Set<String>) {
        controller.updateUi {
            it.copy(
                selectedMediaPoolItemIds = clipIds,
                newTimelineUseSelectedClips = clipIds.isNotEmpty(),
                showNewTimelineDialog = true
            )
        }
    }

    fun setBinColorOnProject(targetBin: MediaBin, colorName: String) {
        val actionLabel = if (colorName.isBlank()) "Cleared Bin Color on '${targetBin.name}'" else "Set Bin Color on '${targetBin.name}' to $colorName"
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, actionLabel) { proj ->
            val exists = proj.bins.any { it.id == targetBin.id }
            val nextBins = if (exists) {
                proj.bins.map { b -> if (b.id == targetBin.id) b.copy(binColor = colorName) else b }
            } else {
                proj.bins + targetBin.copy(binColor = colorName)
            }
            proj.copy(bins = nextBins)
        }
    }

    fun buildBinColorSubmenu(targetBin: MediaBin): List<ResolveContextMenuEntry> {
        return ResolveStandardClipColors.map { (cName, cColor) ->
            ResolveContextMenuEntry(
                label = cName,
                swatchColor = cColor,
                isChecked = targetBin.binColor.equals(cName, ignoreCase = true),
                onClick = { setBinColorOnProject(targetBin, cName) }
            )
        } + ResolveContextMenuEntry(
            label = "Clear Bin Color",
            enabled = targetBin.binColor.isNotBlank(),
            onClick = { setBinColorOnProject(targetBin, "") }
        )
    }

    Box(
        modifier = modifier
            .background(Color(0xFF1F2024))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val ev = awaitPointerEvent(PointerEventPass.Main)
                    if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                        val ch = ev.changes.firstOrNull()
                        if (ch != null && !ch.isConsumed) {
                            ch.consume()
                            emptySidebarMenuOffset = ch.position
                            emptySidebarMenuOpen = true
                        }
                    }
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Folder, contentDescription = null, tint = ResolveColors.TextSecondary, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(6.dp))
                Text("Bins", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                ResolvePlainTooltip(tooltip = if (state.showPowerBins) "Hide Power Bins" else "Show Power Bins") {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = "Toggle Power Bins",
                        tint = if (state.showPowerBins) Color(0xFFF8CD1C) else ResolveColors.TextDisabled,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { controller.updateUi { it.copy(showPowerBins = !it.showPowerBins) } }
                    )
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "New Bin",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable {
                            val parentId = if (activeSmartFilter == null && normalBins.any { it.id == selectedBinId }) {
                                selectedBinId
                            } else {
                                "master"
                            }
                            createNewBin(parentId)
                        }
                )
            }

            hierarchicalBins.forEach { (bin, depth) ->
                val selected = activeSmartFilter == null && selectedBinId == bin.id
                val isDropHovered = hoveredDropBinId == bin.id
                val isUserBin = bin.id != "master" && !SourceTapeHelper.isVirtualPowerBinId(bin.id)
                val binTint = resolveClipColorOrNull(bin.binColor)
                var binMenuOpen by remember { mutableStateOf(false) }
                var binMenuOffset by remember { mutableStateOf(Offset.Zero) }

                DisposableEffect(bin.id) {
                    onDispose { binDropTracker.binBoundsInRoot.remove(bin.id) }
                }

                Box {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                binDropTracker.binBoundsInRoot[bin.id] = coords.boundsInRoot()
                            }
                            .background(
                                when {
                                    isDropHovered -> ResolveColors.CoralRedDim
                                    selected -> Color(0xFF141517)
                                    else -> Color.Transparent
                                }
                            )
                            .border(
                                width = if (isDropHovered) 1.dp else 0.dp,
                                color = if (isDropHovered) ResolveColors.CoralRed else Color.Transparent
                            )
                            .desktopContextMenu { offset ->
                                onSelectBin(bin.id)
                                binMenuOffset = offset
                                binMenuOpen = true
                            }
                            .clickable { onSelectBin(bin.id) }
                            .padding(
                                start = (10 + depth * 14).dp,
                                end = 10.dp,
                                top = 5.dp,
                                bottom = 5.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = binTint ?: if (selected || isDropHovered) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = bin.name,
                            fontSize = 11.sp,
                            fontWeight = if (selected || isDropHovered) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected || isDropHovered) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    ResolveCursorContextMenu(
                        expanded = binMenuOpen,
                        cursorOffsetPx = binMenuOffset,
                        onDismissRequest = { binMenuOpen = false },
                        items = listOf(
                            ResolveContextMenuEntry(
                                label = "New Bin",
                                shortcut = "Ctrl+Shift+N",
                                onClick = { createNewBin(bin.parentBinId ?: "master") }
                            ),
                            ResolveContextMenuEntry(
                                label = "New Sub-Bin",
                                onClick = { createNewBin(bin.id) }
                            ),
                            ResolveContextMenuEntry(
                                label = "Create Timeline Using Bin...",
                                isDividerAfter = true,
                                onClick = {
                                    val binClipIds = project.mediaPool
                                        .filter { it.binId == bin.id && it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
                                        .map { it.id }
                                        .toSet()
                                    createTimelineUsingClipIds(binClipIds)
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Rename Bin",
                                enabled = isUserBin,
                                onClick = {
                                    renameDraft = bin.name
                                    renamingBin = bin
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Bin Color",
                                swatchColor = binTint,
                                isDividerAfter = true,
                                children = buildBinColorSubmenu(bin)
                            ),
                            ResolveContextMenuEntry(
                                label = "Export Bin (.drb)...",
                                onClick = {
                                    onSelectBin(bin.id)
                                    controller.exportActiveBinDrb()
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Import Bin (.drb)...",
                                isDividerAfter = true,
                                onClick = { controller.requestImportInterchange("drb") }
                            ),
                            ResolveContextMenuEntry(
                                label = "Delete Bin",
                                enabled = isUserBin,
                                onClick = {
                                    val fallbackParent = bin.parentBinId ?: "master"
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Bin '${bin.name}'") { proj ->
                                        proj.copy(
                                            bins = proj.bins
                                                .filterNot { it.id == bin.id }
                                                .map { b -> if (b.parentBinId == bin.id) b.copy(parentBinId = fallbackParent) else b },
                                            mediaPool = proj.mediaPool.map { mp ->
                                                if (mp.binId == bin.id) mp.copy(binId = fallbackParent) else mp
                                            }
                                        )
                                    }
                                    if (selectedBinId == bin.id) {
                                        onSelectBin(fallbackParent)
                                    }
                                }
                            )
                        )
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

            // Smart Bins Section (Auto + User Multi-Rule SmartBins)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.AutoAwesomeMotion, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(6.dp))
                Text("Smart Bins", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Create Smart Bin",
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable { onOpenSmartBinModal(null) }
                )
            }

            // User-Defined Smart Bins (`project.smartBins`)
            val resolvedSelectedSmartBin = SourceTapeHelper.resolveSmartBin(selectedBinId, project.smartBins)
            project.smartBins.forEach { sBin ->
                val filterKey = "custom:${sBin.id}"
                val active = activeSmartFilter == filterKey || (activeSmartFilter == null && resolvedSelectedSmartBin?.id == sBin.id)
                var sbMenuOpen by remember { mutableStateOf(false) }
                var sbMenuOffset by remember { mutableStateOf(Offset.Zero) }
                Box {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (active) Color(0xFF141517) else Color.Transparent)
                            .desktopContextMenu { offset ->
                                if (!active) onSelectSmartFilter(filterKey)
                                sbMenuOffset = offset
                                sbMenuOpen = true
                            }
                            .clickable { onSelectSmartFilter(filterKey) }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.FilterAlt, contentDescription = null, tint = if (active) ResolveColors.CoralRed else Color(0xFFCE93D8), modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = sBin.name,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (active) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Edit Smart Bin",
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(11.dp).clickable { onOpenSmartBinModal(sBin) }
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Delete Smart Bin",
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(11.dp).clickable {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Smart Bin '${sBin.name}'") { proj ->
                                    proj.copy(smartBins = proj.smartBins.filterNot { it.id == sBin.id })
                                }
                            }
                        )
                    }

                    ResolveCursorContextMenu(
                        expanded = sbMenuOpen,
                        cursorOffsetPx = sbMenuOffset,
                        onDismissRequest = { sbMenuOpen = false },
                        items = listOf(
                            ResolveContextMenuEntry(
                                label = "New Bin",
                                onClick = { createNewBin("master") }
                            ),
                            ResolveContextMenuEntry(
                                label = "New Smart Bin...",
                                onClick = { onOpenSmartBinModal(null) }
                            ),
                            ResolveContextMenuEntry(
                                label = "Create Timeline Using Bin...",
                                isDividerAfter = true,
                                onClick = {
                                    val matchingIds = project.mediaPool
                                        .filter { evaluateSmartBinDefinition(sBin, it) && it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
                                        .map { it.id }
                                        .toSet()
                                    createTimelineUsingClipIds(matchingIds)
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Rename / Edit Smart Bin...",
                                isDividerAfter = true,
                                onClick = { onOpenSmartBinModal(sBin) }
                            ),
                            ResolveContextMenuEntry(
                                label = "Export Bin (.drb)...",
                                onClick = { controller.exportActiveBinDrb() }
                            ),
                            ResolveContextMenuEntry(
                                label = "Import Bin (.drb)...",
                                isDividerAfter = true,
                                onClick = { controller.requestImportInterchange("drb") }
                            ),
                            ResolveContextMenuEntry(
                                label = "Delete Bin",
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Smart Bin '${sBin.name}'") { proj ->
                                        proj.copy(smartBins = proj.smartBins.filterNot { it.id == sBin.id })
                                    }
                                    if (active) onSelectSmartFilter(filterKey)
                                }
                            )
                        )
                    )
                }
            }

            // Built-In Auto Smart Bins (`Video`, `Audio`, `Stills`, `Timelines`, `Subclips`, `Multicam`)
            autoSmartFilters.forEach { (key, title) ->
                val active = activeSmartFilter == key
                var autoSbMenuOpen by remember { mutableStateOf(false) }
                var autoSbMenuOffset by remember { mutableStateOf(Offset.Zero) }
                Box {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (active) Color(0xFF141517) else Color.Transparent)
                            .desktopContextMenu { offset ->
                                if (!active) onSelectSmartFilter(key)
                                autoSbMenuOffset = offset
                                autoSbMenuOpen = true
                            }
                            .clickable { onSelectSmartFilter(key) }
                            .padding(horizontal = 16.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = title,
                            fontSize = 10.sp,
                            color = if (active) ResolveColors.CoralRed else ResolveColors.TextSecondary
                        )
                    }

                    ResolveCursorContextMenu(
                        expanded = autoSbMenuOpen,
                        cursorOffsetPx = autoSbMenuOffset,
                        onDismissRequest = { autoSbMenuOpen = false },
                        items = listOf(
                            ResolveContextMenuEntry(
                                label = "New Bin",
                                onClick = { createNewBin("master") }
                            ),
                            ResolveContextMenuEntry(
                                label = "New Smart Bin...",
                                onClick = { onOpenSmartBinModal(null) }
                            ),
                            ResolveContextMenuEntry(
                                label = "Create Timeline Using Bin...",
                                isDividerAfter = true,
                                onClick = {
                                    val matchingIds = project.mediaPool.filter { item ->
                                        when (key) {
                                            "video" -> item.type == MediaItemType.VIDEO || item.type == MediaItemType.VIDEO_ONLY
                                            "audio" -> item.type == MediaItemType.AUDIO
                                            "stills" -> item.type == MediaItemType.STILL_IMAGE || item.type == MediaItemType.RAW_PHOTO
                                            "subclips" -> item.type == MediaItemType.SUBCLIP
                                            "multicam" -> item.type == MediaItemType.MULTICAM_CLIP || item.multicamAngles.isNotEmpty()
                                            "flagged" -> item.flags.isNotEmpty()
                                            "picks" -> item.photoCullState == PhotoCullState.PICK
                                            else -> false
                                        }
                                    }.map { it.id }.toSet()
                                    createTimelineUsingClipIds(matchingIds)
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Rename Bin",
                                enabled = false
                            ),
                            ResolveContextMenuEntry(
                                label = "Export Bin (.drb)...",
                                onClick = { controller.exportActiveBinDrb() }
                            ),
                            ResolveContextMenuEntry(
                                label = "Import Bin (.drb)...",
                                isDividerAfter = true,
                                onClick = { controller.requestImportInterchange("drb") }
                            ),
                            ResolveContextMenuEntry(
                                label = "Delete Bin",
                                enabled = false
                            )
                        )
                    )
                }
            }

            if (state.showPowerBins) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                // Cross-Project Power Bins (`state.showPowerBins` & `state.powerBinItems`)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Bolt, contentDescription = null, tint = Color(0xFFF8CD1C), modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Power Bins (${state.powerBinItems.size})",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ResolveColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }

                powerBins.forEach { pBin ->
                    val selected = activeSmartFilter == null && (
                        selectedBinId == pBin.id ||
                            (pBin.id == "power_master" && SourceTapeHelper.isVirtualPowerBinId(selectedBinId))
                        )
                    val isDropHovered = hoveredDropBinId == pBin.id
                    val isUserPowerBin = !SourceTapeHelper.isVirtualPowerBinId(pBin.id)
                    val pBinTint = resolveClipColorOrNull(pBin.binColor)
                    var pbMenuOpen by remember { mutableStateOf(false) }
                    var pbMenuOffset by remember { mutableStateOf(Offset.Zero) }
                    DisposableEffect(pBin.id) {
                        onDispose { binDropTracker.binBoundsInRoot.remove(pBin.id) }
                    }
                    Box {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coords ->
                                    binDropTracker.binBoundsInRoot[pBin.id] = coords.boundsInRoot()
                                }
                                .background(
                                    when {
                                        isDropHovered -> ResolveColors.CoralRedDim
                                        selected -> Color(0xFF141517)
                                        else -> Color.Transparent
                                    }
                                )
                                .border(
                                    width = if (isDropHovered) 1.dp else 0.dp,
                                    color = if (isDropHovered) Color(0xFFF8CD1C) else Color.Transparent
                                )
                                .desktopContextMenu { offset ->
                                    onSelectBin(pBin.id)
                                    pbMenuOffset = offset
                                    pbMenuOpen = true
                                }
                                .clickable { onSelectBin(pBin.id) }
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = pBinTint ?: Color(0xFFF8CD1C),
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "${pBin.name} (Cross-Project)",
                                fontSize = 10.sp,
                                color = if (selected || isDropHovered) Color(0xFFF8CD1C) else ResolveColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        ResolveCursorContextMenu(
                            expanded = pbMenuOpen,
                            cursorOffsetPx = pbMenuOffset,
                            onDismissRequest = { pbMenuOpen = false },
                            items = listOf(
                                ResolveContextMenuEntry(
                                    label = "New Bin",
                                    onClick = { createNewBin("power_master", isPowerBin = true) }
                                ),
                                ResolveContextMenuEntry(
                                    label = "New Sub-Bin",
                                    onClick = { createNewBin(pBin.id, isPowerBin = true) }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Create Timeline Using Bin...",
                                    isDividerAfter = true,
                                    onClick = {
                                        val pbIds = (project.mediaPool.filter { it.binId == pBin.id } + state.powerBinItems)
                                            .filter { it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
                                            .map { it.id }
                                            .toSet()
                                        createTimelineUsingClipIds(pbIds)
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Rename Bin",
                                    enabled = isUserPowerBin,
                                    onClick = {
                                        renameDraft = pBin.name
                                        renamingBin = pBin
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Bin Color",
                                    swatchColor = pBinTint,
                                    isDividerAfter = true,
                                    children = buildBinColorSubmenu(pBin)
                                ),
                                ResolveContextMenuEntry(
                                    label = "Export Bin (.drb)...",
                                    onClick = { controller.exportActiveBinDrb() }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Import Bin (.drb)...",
                                    isDividerAfter = true,
                                    onClick = { controller.requestImportInterchange("drb") }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Delete Bin",
                                    enabled = isUserPowerBin,
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Power Bin '${pBin.name}'") { proj ->
                                            proj.copy(bins = proj.bins.filterNot { it.id == pBin.id })
                                        }
                                        if (selectedBinId == pBin.id) {
                                            onSelectBin("power_master")
                                        }
                                    }
                                )
                            )
                        )
                    }
                }
            }
        }

        // Empty Bin Sidebar Area Cursor-Anchored Context Menu
        ResolveCursorContextMenu(
            expanded = emptySidebarMenuOpen,
            cursorOffsetPx = emptySidebarMenuOffset,
            onDismissRequest = { emptySidebarMenuOpen = false },
            items = listOf(
                ResolveContextMenuEntry(
                    label = "New Bin",
                    shortcut = "Ctrl+Shift+N",
                    onClick = { createNewBin("master") }
                ),
                ResolveContextMenuEntry(
                    label = "New Sub-Bin",
                    onClick = {
                        val parentId = if (activeSmartFilter == null && normalBins.any { it.id == selectedBinId }) selectedBinId else "master"
                        createNewBin(parentId)
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Create Timeline Using Bin...",
                    isDividerAfter = true,
                    onClick = {
                        val effectiveBinId = SourceTapeHelper.writableTargetBinId(selectedBinId, project.bins)
                        val activeBinClips = project.mediaPool
                            .filter { it.binId == effectiveBinId && it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
                            .map { it.id }
                            .toSet()
                        createTimelineUsingClipIds(activeBinClips)
                    }
                ),
                ResolveContextMenuEntry(
                    label = "Export Bin (.drb)...",
                    onClick = { controller.exportActiveBinDrb() }
                ),
                ResolveContextMenuEntry(
                    label = "Import Bin (.drb)...",
                    onClick = { controller.requestImportInterchange("drb") }
                )
            )
        )
    }

    val targetRename = renamingBin
    if (targetRename != null) {
        Dialog(onDismissRequest = { renamingBin = null }) {
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(ResolveColors.PanelHeaderBg)
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Rename Bin",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
                ResolveTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    placeholder = "Bin Name",
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    ResolvePillButton(
                        text = "Cancel",
                        onClick = { renamingBin = null }
                    )
                    Spacer(Modifier.width(8.dp))
                    ResolvePillButton(
                        text = "Rename",
                        isPrimaryAccent = true,
                        onClick = {
                            val trimmed = renameDraft.trim()
                            if (trimmed.isNotEmpty()) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Renamed Bin to '$trimmed'") { proj ->
                                    proj.copy(
                                        bins = proj.bins.map { b -> if (b.id == targetRename.id) b.copy(name = trimmed) else b }
                                    )
                                }
                            }
                            renamingBin = null
                        }
                    )
                }
            }
        }
    }
}
