/**
 * BookCut Studio — Individual Audio Track Header & Waveform Lane Row (`ui.fairlight`).
 *
 * Renders a single audio track row inside the multitrack timeline, combining the left track header
 * (track index, channel format badge `1.0`/`2.0`/`5.1`/`7.1`, inline track rename, `R`/`S`/`M`/`L`
 * toggles, Voice Isolation / Dialogue Leveler quick chips, automation disclosure toggle, live meter)
 * with the horizontal clip lane supporting range selection, blade splits, and clip cards.
 *
 * 日本語:
 * BookCut Studio の個別オーディオトラックヘッダー＆波形タイムラインレーン行（`ui.fairlight`）。
 * 左側のトラックヘッダー（トラック番号、チャンネル構成バッジ、`R`/`S`/`M`/`L` 切替、ボイスアイソレーション／
 * ダイアログレベラー即時切替、オートメーション展開ボタン、ライブメーター）と、レンジ選択やブレード分割・
 * 波形クリップカードを配置する右側のトラックレーンを統合描画します。
 */
package io.github.bookcut.studio.ui.fairlight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TrimOperation
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.*

/**
 * Full audio track header and horizontal clip/range/blade lane row inside the multitrack timeline.
 * 日本語: トラックヘッダー制御と波形クリップ配置・レンジ選択・ブレード分割レーンを備えたオーディオトラック行。
 */
@Composable
internal fun FairlightAudioTrackRow(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    track: TimelineTrack,
    strip: FairlightChannelStrip?,
    strips: List<FairlightChannelStrip>,
    clips: List<TimelineClip>,
    selectedClipIds: Set<String>,
    playheadFrame: Long,
    totalFrames: Long,
    fps: Double,
    headerWidth: Dp,
    laneWidthDp: Dp,
    pxPerFramePx: Float,
    hScroll: ScrollState,
    activeTool: FairlightEditTool,
    controller: ResolveController,
    timeline: TimelineModel
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val laneWidthPx = with(density) { laneWidthDp.toPx() }.coerceAtLeast(1f)
    val curLaneWidthPx by rememberUpdatedState(laneWidthPx)
    val curState by rememberUpdatedState(state)
    val curTimeline by rememberUpdatedState(timeline)
    val curProject by rememberUpdatedState(project)
    val curTrack by rememberUpdatedState(track)
    val curActiveTool by rememberUpdatedState(activeTool)
    val curTotalFrames by rememberUpdatedState(totalFrames)

    val lastClipRightClickNano = remember { AtomicLong(0L) }

    var trackHeaderMenuOpen by remember { mutableStateOf(false) }
    var trackHeaderMenuOffset by remember { mutableStateOf(Offset.Zero) }

    var trackContextMenuOpen by remember { mutableStateOf(false) }
    var trackContextMenuOffset by remember { mutableStateOf(Offset.Zero) }
    var trackClickedFrame by remember { mutableStateOf(playheadFrame) }

    val activeRangeForTrack = state.fairlightRangeSelection?.takeIf {
        it.endFrame > it.startFrame && it.matchesTrackIndex(track.index)
    }

    val headerStripeColor = resolveClipColorOrNull(track.trackColor) ?: ResolveColors.AudioTrackBar
    val allAudioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }
    val audioTrackCount = allAudioTracks.size
    val folderChildren = allAudioTracks.filter { it.folderTrackId == track.id }
    val parentFolderTrack = track.folderTrackId?.let { fid -> allAudioTracks.firstOrNull { it.id == fid } }
    val activeLinkGroup = project.linkGroups.firstOrNull { g ->
        track.id in g.trackIds || (strip?.linkGroupId != null && g.id == strip.linkGroupId)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(94.dp)
            .background(ResolveColors.PanelBodyBg)
    ) {
        // Track Header (A1 sage-green or custom track color stripe + R / S / SS / M / Auto Lane / Lock)
        Box(
            modifier = Modifier
                .width(headerWidth)
                .fillMaxHeight()
                .background(ResolveColors.PanelHeaderBg)
                .desktopContextMenu { offsetPx ->
                    trackHeaderMenuOffset = offsetPx
                    trackHeaderMenuOpen = true
                }
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight()
                        .background(headerStripeColor)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 7.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (parentFolderTrack != null) {
                                Spacer(Modifier.width(6.dp))
                            }
                            if (folderChildren.isNotEmpty()) {
                                Text(
                                    text = if (track.isCollapsed) "▶" else "▼",
                                    fontSize = 9.sp,
                                    color = ResolveColors.FairlightFxAmber,
                                    modifier = Modifier.clickable {
                                        mutateTimeline(controller, "${if (!track.isCollapsed) "Collapsed" else "Expanded"} Folder '${track.name}'") { tl ->
                                            tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(isCollapsed = !it.isCollapsed) else it })
                                        }
                                    }
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(
                                        if (state.patchedAudioTrackIndex == track.index) ResolveColors.CoralRed else headerStripeColor
                                    )
                                    .clickable {
                                        controller.updateUi { it.copy(patchedAudioTrackIndex = track.index) }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "A${track.index}",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (state.patchedAudioTrackIndex == track.index) Color.White else Color.Black
                                )
                            }
                            Text(track.name, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary, maxLines = 1)
                        }
                        Text(track.audioFormat, fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SmallTrackStateButton(
                            text = "R",
                            active = track.isRecordArmed,
                            activeBg = ResolveColors.FairlightMuteRed,
                            onClick = {
                                mutateTimeline(controller) { tl ->
                                    tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(isRecordArmed = !it.isRecordArmed) else it })
                                }
                            }
                        )
                        SmallTrackStateButton(
                            text = "S",
                            active = track.isSolo || track.isSoloSafe,
                            activeBg = if (track.isSoloSafe) ResolveColors.FairlightSoloSafeBlue else ResolveColors.FairlightSoloYellow,
                            activeTextColor = if (track.isSoloSafe) Color.White else Color.Black,
                            onClick = {
                                toggleTrackMuteOrSoloLinked(controller, curProject, track, toggleSolo = true)
                            }
                        )
                        SmallTrackStateButton(
                            text = "SS",
                            active = track.isSoloSafe,
                            activeBg = ResolveColors.FairlightSoloSafeBlue,
                            onClick = {
                                val nextSs = !track.isSoloSafe
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Toggled Solo-Safe on ${track.name}"
                                ) { proj ->
                                    val activeId = proj.activeTimeline?.id
                                    val nextTimelines = proj.timelines.map { tl ->
                                        if (tl.id != activeId) tl
                                        else tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(isSoloSafe = nextSs) else it })
                                    }
                                    val activeTracks = nextTimelines.firstOrNull { it.id == activeId }?.tracks ?: timeline.tracks
                                    val baseStrips = ensureChannelStripsForTracks(proj.fairlightStrips, activeTracks)
                                    proj.copy(
                                        timelines = nextTimelines,
                                        fairlightStrips = baseStrips.map { s ->
                                            if (!s.isBus && s.targetTrackOrBusId == track.id) s.copy(isSoloSafe = nextSs) else s
                                        }
                                    )
                                }
                            }
                        )
                        SmallTrackStateButton(
                            text = "M",
                            active = track.isMuted,
                            activeBg = ResolveColors.FairlightMuteRed,
                            onClick = {
                                toggleTrackMuteOrSoloLinked(controller, curProject, track, toggleSolo = false)
                            }
                        )
                        if (strip != null) {
                            SmallTrackStateButton(
                                text = "Auto",
                                active = strip.showAutomationLane,
                                activeBg = ResolveColors.CoralRed,
                                onClick = {
                                    mutateStrip(controller, strips, strip.id) {
                                        it.copy(showAutomationLane = !it.showAutomationLane)
                                    }
                                }
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Icon(
                            imageVector = if (track.isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = "Lock Track",
                            tint = if (track.isLocked) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier
                                .size(13.dp)
                                .clickable {
                                    mutateTimeline(controller) { tl ->
                                        tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(isLocked = !it.isLocked) else it })
                                    }
                                }
                        )
                    }
                }
            }

            ResolveCursorContextMenu(
                expanded = trackHeaderMenuOpen,
                cursorOffsetPx = trackHeaderMenuOffset,
                onDismissRequest = { trackHeaderMenuOpen = false },
                items = buildList {
                    add(
                        ResolveContextMenuEntry(
                            label = "Add Track",
                            children = listOf(
                                ResolveContextMenuEntry(
                                    label = "Mono",
                                    onClick = { addFairlightAudioTrack(controller, timeline, strips, "1.0", "Mono") }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Stereo",
                                    onClick = { addFairlightAudioTrack(controller, timeline, strips, "2.0", "Stereo") }
                                ),
                                ResolveContextMenuEntry(
                                    label = "5.1 Surround",
                                    onClick = { addFairlightAudioTrack(controller, timeline, strips, "5.1", "5.1 Surround") }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Adaptive",
                                    onClick = { addFairlightAudioTrack(controller, timeline, strips, "Adaptive", "Adaptive") }
                                )
                            )
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Duplicate Track",
                            onClick = { duplicateFairlightAudioTrack(controller, timeline, strips, track, strip) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Delete Track",
                            enabled = audioTrackCount > 1,
                            onClick = { deleteFairlightAudioTrack(controller, timeline, strips, track) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Delete Empty Tracks",
                            isDividerAfter = true,
                            onClick = { deleteEmptyFairlightAudioTracks(controller, timeline, strips) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Lock Track",
                            isChecked = track.isLocked,
                            onClick = {
                                mutateTimeline(controller, "${if (!track.isLocked) "Locked" else "Unlocked"} ${track.name}") { tl ->
                                    tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(isLocked = !it.isLocked) else it })
                                }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Mute Track",
                            isChecked = track.isMuted,
                            onClick = { toggleTrackMuteOrSoloLinked(controller, project, track, toggleSolo = false) }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Solo Track",
                            isChecked = track.isSolo,
                            isDividerAfter = true,
                            onClick = { toggleTrackMuteOrSoloLinked(controller, project, track, toggleSolo = true) }
                        )
                    )
                    if (activeLinkGroup == null) {
                        add(
                            ResolveContextMenuEntry(
                                label = "Convert to Linked Group",
                                isDividerAfter = true,
                                onClick = {
                                    val selectedAudioTrackIndices = timeline.clips
                                        .filter { it.trackType == TrackType.AUDIO && it.id in selectedClipIds }
                                        .map { it.trackIndex }
                                        .toSet()
                                    val candidateTracks = timeline.tracks
                                        .filter { it.type == TrackType.AUDIO && (it.id == track.id || it.index in selectedAudioTrackIndices) }
                                        .map { it.id }
                                        .distinct()
                                    val memberIds = if (candidateTracks.size >= 2) {
                                        candidateTracks
                                    } else {
                                        val neighbor = timeline.tracks
                                            .firstOrNull { it.type == TrackType.AUDIO && it.id != track.id }
                                        listOfNotNull(track.id, neighbor?.id).distinct()
                                    }
                                    val grpId = "link_${UUID.randomUUID().toString().take(6)}"
                                    val grpName = "Link Group ${project.linkGroups.size + 1}"
                                    controller.mutateProject(
                                        domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                        bannerMessage = "Converted ${memberIds.size} track(s) to Linked Group '$grpName'"
                                    ) { proj ->
                                        val newGroup = FairlightLinkGroup(
                                            id = grpId,
                                            name = grpName,
                                            trackIds = memberIds
                                        )
                                        val baseStrips = ensureChannelStripsForTracks(
                                            if (proj.fairlightStrips.isEmpty()) strips else proj.fairlightStrips,
                                            proj.activeTimeline?.tracks ?: timeline.tracks
                                        ).map { s ->
                                            if (!s.isBus && s.targetTrackOrBusId in memberIds) {
                                                s.copy(linkGroupId = grpId)
                                            } else s
                                        }
                                        proj.copy(
                                            linkGroups = proj.linkGroups + newGroup,
                                            fairlightStrips = baseStrips
                                        )
                                    }
                                }
                            )
                        )
                    } else {
                        add(
                            ResolveContextMenuEntry(
                                label = "Unlink Group",
                                isDividerAfter = true,
                                onClick = {
                                    val grpToRemove = activeLinkGroup.id
                                    controller.mutateProject(
                                        domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                        bannerMessage = "Unlinked '${activeLinkGroup.name}'"
                                    ) { proj ->
                                        proj.copy(
                                            linkGroups = proj.linkGroups.filterNot { it.id == grpToRemove },
                                            fairlightStrips = proj.fairlightStrips.map { s ->
                                                if (s.linkGroupId == grpToRemove) s.copy(linkGroupId = null) else s
                                            }
                                        )
                                    }
                                }
                            )
                        )
                    }
                    add(
                        ResolveContextMenuEntry(
                            label = "Audio Track Folder",
                            children = buildList {
                                if (folderChildren.isNotEmpty()) {
                                    add(
                                        ResolveContextMenuEntry(
                                            label = if (track.isCollapsed) "Expand Folder (${folderChildren.size} tracks)" else "Collapse Folder (${folderChildren.size} tracks)",
                                            onClick = {
                                                mutateTimeline(controller, "${if (!track.isCollapsed) "Collapsed" else "Expanded"} Folder '${track.name}'") { tl ->
                                                    tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(isCollapsed = !it.isCollapsed) else it })
                                                }
                                            }
                                        )
                                    )
                                }
                                if (track.folderTrackId != null) {
                                    add(
                                        ResolveContextMenuEntry(
                                            label = "Remove from Folder",
                                            onClick = {
                                                mutateTimeline(controller, "Removed '${track.name}' from Audio Track Folder") { tl ->
                                                    tl.copy(tracks = tl.tracks.map { if (it.id == track.id) it.copy(folderTrackId = null) else it })
                                                }
                                            }
                                        )
                                    )
                                }
                                allAudioTracks
                                    .filter { candidate -> candidate.id != track.id && candidate.folderTrackId != track.id }
                                    .forEach { candidate ->
                                        add(
                                            ResolveContextMenuEntry(
                                                label = "Move into A${candidate.index}: ${candidate.name}",
                                                isChecked = track.folderTrackId == candidate.id,
                                                onClick = {
                                                    mutateTimeline(controller, "Moved '${track.name}' into Folder '${candidate.name}'") { tl ->
                                                        tl.copy(
                                                            tracks = tl.tracks.map { t ->
                                                                if (t.id == track.id) t.copy(folderTrackId = candidate.id) else t
                                                            }
                                                        )
                                                    }
                                                }
                                            )
                                        )
                                    }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Change Track Type",
                            children = listOf(
                                "1.0 Mono" to "1.0",
                                "2.0 Stereo" to "2.0",
                                "5.1" to "5.1",
                                "Adaptive" to "Adaptive"
                            ).map { (typeLabel, code) ->
                                ResolveContextMenuEntry(
                                    label = typeLabel,
                                    isChecked = track.audioFormat.equals(code, ignoreCase = true),
                                    onClick = {
                                        controller.mutateProject(
                                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                            bannerMessage = "Changed ${track.name} Track Type to $typeLabel"
                                        ) { proj ->
                                            val activeId = proj.activeTimeline?.id
                                            val baseStrips = ensureChannelStripsForTracks(
                                                if (proj.fairlightStrips.isEmpty()) strips else proj.fairlightStrips,
                                                proj.activeTimeline?.tracks ?: timeline.tracks
                                            ).map { s ->
                                                if (!s.isBus && s.targetTrackOrBusId == track.id) s.copy(busFormat = code) else s
                                            }
                                            proj.copy(
                                                timelines = proj.timelines.map { tl ->
                                                    if (tl.id == activeId) {
                                                        tl.copy(tracks = tl.tracks.map { t ->
                                                            if (t.id == track.id) t.copy(audioFormat = code) else t
                                                        })
                                                    } else tl
                                                },
                                                fairlightStrips = baseStrips
                                            )
                                        }
                                    }
                                )
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Change Track Color",
                            children = ResolveStandardClipColors.map { (colorName, swatch) ->
                                ResolveContextMenuEntry(
                                    label = colorName,
                                    swatchColor = swatch,
                                    isChecked = track.trackColor.equals(colorName, ignoreCase = true),
                                    onClick = {
                                        mutateTimeline(controller, "Track '${track.name}' Color: $colorName") { tl ->
                                            tl.copy(tracks = tl.tracks.map { t ->
                                                if (t.id == track.id) t.copy(trackColor = colorName) else t
                                            })
                                        }
                                    }
                                )
                            } + ResolveContextMenuEntry(
                                label = "Default",
                                isChecked = track.trackColor.isBlank(),
                                onClick = {
                                    mutateTimeline(controller, "Reset '${track.name}' Track Color") { tl ->
                                        tl.copy(tracks = tl.tracks.map { t ->
                                            if (t.id == track.id) t.copy(trackColor = "") else t
                                        })
                                    }
                                }
                            )
                        )
                    )
                }
            )
        }

        VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Waveform Clip Lane (wrapped in viewport Box so empty-timeline cursor menu anchors cleanly!)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .desktopContextMenu { offsetPx ->
                    if (System.nanoTime() - lastClipRightClickNano.get() < 80_000_000L) {
                        return@desktopContextMenu
                    }
                    trackContextMenuOffset = offsetPx
                    val scrolledX = (offsetPx.x + hScroll.value.toFloat()).coerceAtLeast(0f)
                    val rawF = (scrolledX / curLaneWidthPx.coerceAtLeast(1f)) * curTotalFrames.toFloat()
                    trackClickedFrame = if (rawF.isFinite()) {
                        rawF.roundToLong().coerceIn(0L, curTotalFrames)
                    } else {
                        playheadFrame
                    }
                    trackContextMenuOpen = true
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(hScroll)
            ) {
                Box(
                    modifier = Modifier
                        .width(laneWidthDp)
                        .fillMaxHeight()
                        .background(Color(0xFF23242A))
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                if (size.width > 0 && offset.x.isFinite()) {
                                    val f = ((offset.x / size.width.toFloat()) * curTotalFrames.toFloat())
                                        .roundToLong().coerceIn(0L, curTotalFrames)
                                    controller.seekTimelineFrame(f)
                                    if (curActiveTool != FairlightEditTool.RANGE && curState.fairlightRangeSelection != null) {
                                        controller.updateUi { it.copy(fairlightRangeSelection = null) }
                                    }
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            var sweepAnchorFrame = 0L
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    if (size.width > 0 && startOffset.x.isFinite()) {
                                        sweepAnchorFrame = ((startOffset.x / size.width.toFloat()) * curTotalFrames.toFloat())
                                            .roundToLong().coerceIn(0L, curTotalFrames)
                                    }
                                },
                                onDrag = { change, _ ->
                                    if (curActiveTool != FairlightEditTool.RANGE) return@detectDragGestures
                                    change.consume()
                                    if (size.width > 0 && change.position.x.isFinite()) {
                                        val curF = ((change.position.x / size.width.toFloat()) * curTotalFrames.toFloat())
                                            .roundToLong().coerceIn(0L, curTotalFrames)
                                        val lo = min(sweepAnchorFrame, curF)
                                        val hi = max(lo + 1L, max(sweepAnchorFrame, curF)).coerceAtMost(curTotalFrames)
                                        controller.updateUi {
                                            it.copy(
                                                fairlightRangeSelection = FairlightTimeRange(
                                                    trackIndex = curTrack.index,
                                                    startFrame = lo,
                                                    endFrame = hi
                                                )
                                            )
                                        }
                                    }
                                }
                            )
                        }
                ) {
                    clips.forEach { clip ->
                        key(clip.id) {
                            val mediaItem = project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
                            val startFrac = (clip.recordStartFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)
                            val widthFrac = (clip.durationFrames.toFloat() / totalFrames.toFloat()).coerceIn(0.004f, 1f)
                            FairlightWaveformClipCard(
                                clip = clip,
                                mediaItem = mediaItem,
                                project = project,
                                fps = fps,
                                isSelected = clip.id in selectedClipIds,
                                trackLocked = track.isLocked || state.editPositionLock,
                                activeTool = activeTool,
                                rangeSelection = state.fairlightRangeSelection,
                                totalTimelineFrames = totalFrames,
                                playheadFrame = playheadFrame,
                                pxPerFramePx = pxPerFramePx,
                                targetLoudnessLufs = project.settings.targetLoudnessLufs,
                                canPasteClipboard = state.clipboardTimelineClips.isNotEmpty(),
                                onNotifyRightClick = { lastClipRightClickNano.set(System.nanoTime()) },
                                onSelect = {
                                    val sel = if (curState.editLinkedSelection && clip.linkedClipId != null) {
                                        setOf(clip.id, clip.linkedClipId)
                                    } else {
                                        setOf(clip.id)
                                    }
                                    controller.updateUi { it.copy(selectedTimelineClipIds = sel) }
                                },
                                onBladeAtClipFraction = { frac ->
                                    val rawCut = (clip.recordStartFrame.toDouble() +
                                        frac.coerceIn(0f, 1f).toDouble() * clip.durationFrames.toDouble()).roundToLong()
                                    splitAudioClipAtFrame(
                                        controller = controller,
                                        state = curState,
                                        timeline = curTimeline,
                                        clip = clip,
                                        rawCutFrame = rawCut,
                                        snapEnabled = curState.editSnappingEnabled,
                                        pxPerFramePx = pxPerFramePx
                                    )
                                },
                                onSweepRange = { f0, f1 ->
                                    val lo = min(f0, f1).coerceIn(0L, curTotalFrames)
                                    val hi = max(lo + 1L, max(f0, f1)).coerceIn(lo + 1L, curTotalFrames.coerceAtLeast(1L))
                                    controller.updateUi {
                                        it.copy(
                                            fairlightRangeSelection = FairlightTimeRange(
                                                trackIndex = curTrack.index,
                                                startFrame = lo,
                                                endFrame = hi
                                            )
                                        )
                                    }
                                },
                                onDeleteRange = { ripple ->
                                    curState.fairlightRangeSelection?.let { r ->
                                        deleteActiveFairlightRange(controller, r, ripple)
                                    }
                                },
                                onMoveClipDelta = { deltaFrames ->
                                    if (deltaFrames != 0L && curActiveTool != FairlightEditTool.RANGE) {
                                        mutateTimeline(controller) { tl ->
                                            val latest = tl.clips.firstOrNull { it.id == clip.id } ?: return@mutateTimeline tl
                                            TimelineEditEngine.moveClip(
                                                timeline = tl,
                                                clipId = clip.id,
                                                newStartFrame = (latest.recordStartFrame + deltaFrames).coerceAtLeast(0L),
                                                newTrackIndex = latest.trackIndex,
                                                moveLinked = curState.editLinkedSelection
                                            )
                                        }
                                    }
                                },
                                onTrimLeftDelta = { deltaFrames ->
                                    if (deltaFrames != 0L) {
                                        val op = if (activeTool == FairlightEditTool.EDIT) TrimOperation.RIPPLE_START else TrimOperation.RESIZE_START
                                        mutateTimeline(controller) { tl ->
                                            TimelineEditEngine.trimClip(
                                                timeline = tl,
                                                clipId = clip.id,
                                                operation = op,
                                                deltaFrames = deltaFrames,
                                                trimLinked = curState.editLinkedSelection
                                            )
                                        }
                                    }
                                },
                                onTrimRightDelta = { deltaFrames ->
                                    if (deltaFrames != 0L) {
                                        val op = if (activeTool == FairlightEditTool.EDIT) TrimOperation.RIPPLE_END else TrimOperation.RESIZE_END
                                        mutateTimeline(controller) { tl ->
                                            TimelineEditEngine.trimClip(
                                                timeline = tl,
                                                clipId = clip.id,
                                                operation = op,
                                                deltaFrames = deltaFrames,
                                                trimLinked = curState.editLinkedSelection
                                            )
                                        }
                                    }
                                },
                                onMutateClip = { banner, mutator ->
                                    mutateTimeline(controller, banner) { tl ->
                                        tl.copy(clips = tl.clips.map { c -> if (c.id == clip.id) mutator(c) else c })
                                    }
                                },
                                onSplitAtPlayhead = { splitAudioClipAtPlayhead(controller, curState, curTimeline, clip) },
                                onNormalize = {
                                    val curSel = curState.selectedTimelineClipIds
                                    val nextSel = if (clip.id in curSel) curSel else setOf(clip.id)
                                    controller.updateUi {
                                        it.copy(
                                            selectedTimelineClipIds = nextSel,
                                            showNormalizeAudioModalGlobal = true
                                        )
                                    }
                                },
                                onDelete = {
                                    mutateTimeline(controller, "Deleted audio clip '${clip.name}'") { tl ->
                                        TimelineEditEngine.deleteSelectedClips(
                                            timeline = tl,
                                            clipIds = setOf(clip.id),
                                            rippleDelete = false
                                        )
                                    }
                                },
                                onRippleDelete = {
                                    mutateTimeline(controller, "Ripple deleted audio clip '${clip.name}'") { tl ->
                                        TimelineEditEngine.deleteSelectedClips(
                                            timeline = tl,
                                            clipIds = setOf(clip.id),
                                            rippleDelete = true
                                        )
                                    }
                                },
                                onCutClip = {
                                    controller.updateUi {
                                        it.copy(
                                            clipboardTimelineClips = listOf(clip),
                                            statusBannerMessage = "Cut '${clip.name}'"
                                        )
                                    }
                                    mutateTimeline(controller, "Cut audio clip '${clip.name}'") { tl ->
                                        TimelineEditEngine.deleteSelectedClips(
                                            timeline = tl,
                                            clipIds = setOf(clip.id),
                                            rippleDelete = false
                                        )
                                    }
                                },
                                onCopyClip = {
                                    controller.updateUi {
                                        it.copy(
                                            clipboardTimelineClips = listOf(clip),
                                            statusBannerMessage = "Copied '${clip.name}'"
                                        )
                                    }
                                },
                                onPasteAtPlayhead = {
                                    pasteClipboardAudioClipsAtFrame(
                                        controller = controller,
                                        clipboardClips = curState.clipboardTimelineClips,
                                        targetTrackIndex = curTrack.index,
                                        insertFrame = curTimeline.playheadFrame
                                    )
                                },
                                onOpenClipAttributes = {
                                    val targetId = clip.mediaPoolItemId ?: clip.id
                                    controller.updateUi {
                                        it.copy(
                                            selectedTimelineClipIds = setOf(clip.id),
                                            clipAttributesTargetIds = setOf(targetId),
                                            showClipAttributesDialog = true
                                        )
                                    }
                                },
                                onOpenChangeClipSpeed = {
                                    controller.updateUi {
                                        it.copy(
                                            selectedTimelineClipIds = setOf(clip.id),
                                            showChangeClipSpeedModal = true
                                        )
                                    }
                                },
                                onBounceClipToFiles = {
                                    bounceFairlightAudioClipToFile(
                                        context = context,
                                        controller = controller,
                                        project = curProject,
                                        timeline = curTimeline,
                                        strips = strips,
                                        track = curTrack,
                                        clip = clip,
                                        fps = fps
                                    )
                                },
                                onFindInMediaPool = {
                                    val mid = clip.mediaPoolItemId
                                    if (mid != null) {
                                        val targetBin = curProject.mediaPool.firstOrNull { it.id == mid }?.binId
                                        controller.updateUi {
                                            it.copy(
                                                fairlightShowMediaPool = true,
                                                selectedBinId = targetBin ?: it.selectedBinId,
                                                selectedMediaPoolItemIds = setOf(mid),
                                                sourceViewerMediaId = mid,
                                                statusBannerMessage = "Located '${clip.name}' in Media Pool"
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .offset(x = laneWidthDp * startFrac)
                                    .width((laneWidthDp * widthFrac).coerceAtLeast(18.dp))
                                    .fillMaxHeight()
                                    .padding(vertical = 3.dp)
                            )
                        }
                    }

                    // Translucent Cyan/Blue Range Selection Overlay + Boundary Bars + Playhead
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        if (size.width <= 1f || size.height <= 1f) return@Canvas
                        if (activeRangeForTrack != null) {
                            val r0 = activeRangeForTrack.startFrame.coerceIn(0L, totalFrames)
                            val r1 = activeRangeForTrack.endFrame.coerceIn(r0, totalFrames)
                            val rx0 = (r0.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                            val rx1 = (r1.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                            val rw = (rx1 - rx0).coerceAtLeast(2f)
                            val barStroke = 1.5.dp.toPx()
                            drawRect(
                                color = Color(0x3838BDF8),
                                topLeft = Offset(rx0, 0f),
                                size = Size(rw, size.height)
                            )
                            drawLine(Color(0xFF38BDF8), Offset(rx0, 0f), Offset(rx0, size.height), strokeWidth = barStroke)
                            drawLine(Color(0xFF38BDF8), Offset(rx1, 0f), Offset(rx1, size.height), strokeWidth = barStroke)
                            drawLine(Color(0xAA38BDF8), Offset(rx0, 0.5f), Offset(rx1, 0.5f), strokeWidth = 1f)
                            drawLine(Color(0xAA38BDF8), Offset(rx0, size.height - 0.5f), Offset(rx1, size.height - 0.5f), strokeWidth = 1f)
                        }
                        val phX = (playheadFrame.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f) * size.width
                        drawLine(ResolveColors.CoralRed, Offset(phX, 0f), Offset(phX, size.height), strokeWidth = 1.5f)
                    }

                    if (activeRangeForTrack != null) {
                        val r0 = activeRangeForTrack.startFrame.coerceIn(0L, totalFrames)
                        val durFrames = (activeRangeForTrack.endFrame - activeRangeForTrack.startFrame).coerceAtLeast(0L)
                        val startFrac = (r0.toFloat() / totalFrames.toFloat()).coerceIn(0f, 0.96f)
                        val durTc = TimecodeUtils.framesToTimecode(durFrames, fps)
                        val inTc = TimecodeUtils.framesToTimecode(r0, fps)
                        Box(
                            modifier = Modifier
                                .offset(x = laneWidthDp * startFrac + 4.dp, y = 4.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0xDC0B1826))
                                .border(0.75.dp, Color(0xFF38BDF8), RoundedCornerShape(3.dp))
                                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = "$inTc • $durTc (${durFrames}f)",
                                fontSize = 8.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF7DD3FC)
                            )
                        }
                    }
                }
            }

            ResolveCursorContextMenu(
                expanded = trackContextMenuOpen,
                cursorOffsetPx = trackContextMenuOffset,
                onDismissRequest = { trackContextMenuOpen = false },
                items = buildList {
                    val r = state.fairlightRangeSelection
                    if (r != null && r.endFrame > r.startFrame) {
                        add(
                            ResolveContextMenuEntry(
                                label = "Delete Range",
                                shortcut = "Backspace",
                                onClick = { deleteActiveFairlightRange(controller, r, ripple = false) }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Ripple Delete Range",
                                shortcut = "Shift+Backspace",
                                onClick = { deleteActiveFairlightRange(controller, r, ripple = true) }
                            )
                        )
                        add(
                            ResolveContextMenuEntry(
                                label = "Clear Range Selection",
                                isDividerAfter = true,
                                onClick = { controller.updateUi { it.copy(fairlightRangeSelection = null) } }
                            )
                        )
                    }
                    add(
                        ResolveContextMenuEntry(
                            label = "Paste",
                            shortcut = "Ctrl+V",
                            enabled = state.clipboardTimelineClips.isNotEmpty() && !track.isLocked,
                            isDividerAfter = true,
                            onClick = {
                                pasteClipboardAudioClipsAtFrame(
                                    controller = controller,
                                    clipboardClips = state.clipboardTimelineClips,
                                    targetTrackIndex = track.index,
                                    insertFrame = trackClickedFrame
                                )
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Add Marker",
                            shortcut = "M",
                            onClick = {
                                val targetF = trackClickedFrame.coerceIn(0L, totalFrames)
                                mutateTimeline(controller, "Added Marker at frame $targetF") { tl ->
                                    val nextNum = tl.markers.size + 1
                                    val filtered = tl.markers.filterNot { it.frameId == targetF }
                                    tl.copy(
                                        markers = (filtered + MarkerModel(
                                            frameId = targetF,
                                            color = "Blue",
                                            name = "Marker $nextNum"
                                        )).sortedBy { it.frameId }
                                    )
                                }
                            }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Clear In and Out",
                            shortcut = "Alt+X",
                            enabled = timeline.markInFrame != null || timeline.markOutFrame != null,
                            onClick = { controller.clearMarkInOut() }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Go to Timecode...",
                            shortcut = "=",
                            isDividerAfter = true,
                            onClick = { controller.updateUi { it.copy(showGoToTimecodeHud = true) } }
                        )
                    )
                    add(
                        ResolveContextMenuEntry(
                            label = "Bounce Mix to Track...",
                            onClick = {
                                controller.updateUi { ui ->
                                    ui.copy(adrSessionUi = ui.adrSessionUi.copy(showBounceMixModal = true))
                                }
                            }
                        )
                    )
                }
            )
        }
    }
}
