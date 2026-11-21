/**
 * BookCut Studio — Audio Left Library Dock, VCA/Link Groups, Transport Bar & ADR Studio (`ui.fairlight`).
 *
 * Houses the collapsible left dock (`Media Pool`, `Effects Library` 14-plugin DSP rack, `Index`
 * tracks/markers/clips browser, and `Sound Library`), Link & VCA Group assignment matrix, Master
 * Timecode & Transport Deck (`< 10s` accurate `00:00:00:00`-based duration readout, loop, automation
 * global read/write), Edit Sub-Toolbar (tools, zoom, snapping, transient tab), and the ADR cue sheet
 * & voiceover recording panel.
 *
 * 日本語:
 * BookCut Studio のオーディオ左ドック・VCA／リンクグループ・トランスポートバー・ADR パネル（`ui.fairlight`）。
 * 左サイドドック（メディアプール、14 種 DSP エフェクトライブラリ、インデックス、サウンドライブラリ）、
 * リンク／VCA グループ管理パネル、タイムコード＆トランスポートバー（短尺タイムラインの正確なデュレーション表示対応）、
 * 編集サブツールバー、および ADR（アフレコ台本キュー管理・録音）パネルを提供します。
 */
package io.github.bookcut.studio.ui.fairlight

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Collapsible left sidebar hosting Media Pool, 14-plugin Audio FX Library, Index browser, and Sound Library.
 * 日本語: メディアプール・14 種オーディオ FX ライブラリ・インデックス・サウンドライブラリを切り替える左ドックパネル。
 */
@Composable
internal fun FairlightLeftDock(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    fps: Double,
    showGroupsPanel: Boolean,
    controller: ResolveController
) {
    val context = LocalContext.current
    val previewScope = rememberCoroutineScope()
    var playingPreviewSfx by remember { mutableStateOf<String?>(null) }
    var activeAudioTrackRef by remember { mutableStateOf<AudioTrack?>(null) }
    var activePreviewJob by remember { mutableStateOf<Job?>(null) }

    fun stopSfxPreview() {
        activePreviewJob?.cancel()
        activePreviewJob = null
        runCatching {
            activeAudioTrackRef?.pause()
            activeAudioTrackRef?.flush()
            activeAudioTrackRef?.release()
        }
        activeAudioTrackRef = null
        playingPreviewSfx = null
    }

    DisposableEffect(Unit) {
        onDispose { stopSfxPreview() }
    }

    Column(
        modifier = Modifier
            .width(262.dp)
            .fillMaxHeight()
            .background(ResolveColors.PanelBodyBg)
    ) {
        when {
            // 1. 3-Tab Audio Index (`Tracks | Markers | Edit Index`)
            state.fairlightShowIndex -> {
                var indexTab by remember { mutableStateOf("Tracks") }
                ResolvePanelHeader(title = "Audio Index", subtitle = indexTab)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.SubToolbarBg)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("Tracks", "Markers", "Edit Index").forEach { tab ->
                        val active = indexTab == tab
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(22.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (active) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                                .border(0.5.dp, if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                .clickable { indexTab = tab },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(tab, fontSize = 9.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, color = ResolveColors.TextPrimary)
                        }
                    }
                }
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                when (indexTab) {
                    "Tracks" -> {
                        val audioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f).padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            itemsIndexed(audioTracks, key = { idx, tr -> "idx_tr_${idx}_${tr.id}" }) { _, tr ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(ResolveColors.SubToolbarBg)
                                        .padding(horizontal = 6.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("A${tr.index} ${tr.name} (${tr.audioFormat})", fontSize = 10.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f))
                                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        SmallTrackStateButton("S", tr.isSolo, ResolveColors.FairlightSoloYellow, Color.Black) {
                                            toggleTrackMuteOrSoloLinked(controller, project, tr, toggleSolo = true)
                                        }
                                        SmallTrackStateButton("M", tr.isMuted, ResolveColors.FairlightMuteRed) {
                                            toggleTrackMuteOrSoloLinked(controller, project, tr, toggleSolo = false)
                                        }
                                        SmallTrackStateButton("L", tr.isLocked, ResolveColors.CoralRed) {
                                            mutateTimeline(controller) { tl ->
                                                tl.copy(tracks = tl.tracks.map { if (it.id == tr.id) it.copy(isLocked = !it.isLocked) else it })
                                            }
                                        }
                                    }
                                }
                            }
                            itemsIndexed(strips.filter { it.isBus }, key = { idx, b -> "idx_bus_${idx}_${b.id}" }) { _, bus ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(ResolveColors.SubToolbarBg)
                                        .padding(horizontal = 6.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${bus.label} (${bus.busType})", fontSize = 10.sp, color = ResolveColors.CoralRed)
                                    Text("%+.1f dB".format(Locale.US, bus.faderDb), fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary)
                                }
                            }
                        }
                    }
                    "Markers" -> {
                        Column(modifier = Modifier.fillMaxWidth().weight(1f).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ResolvePillButton(
                                text = "+ Add Marker at Playhead",
                                height = 22.dp,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val nextM = MarkerModel(
                                        frameId = timeline.playheadFrame,
                                        color = "Cyan",
                                        name = "Audio Cue ${timeline.markers.size + 1}",
                                        note = "Audio Sync Cue"
                                    )
                                    mutateTimeline(controller, "Added Audio Marker '${nextM.name}'") { tl ->
                                        tl.copy(markers = (tl.markers + nextM).sortedBy { it.frameId })
                                    }
                                }
                            )
                            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                itemsIndexed(timeline.markers, key = { idx, m -> "${idx}_${m.frameId}_${m.name}" }) { _, marker ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(ResolveColors.SubToolbarBg)
                                            .clickable { controller.seekTimelineFrame(marker.frameId) }
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(ResolveColors.FairlightEqCyan))
                                            Column {
                                                Text(marker.name, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1)
                                                if (marker.note.isNotBlank()) {
                                                    Text(marker.note, fontSize = 8.sp, color = ResolveColors.TextMuted, maxLines = 1)
                                                }
                                            }
                                        }
                                        Text(
                                            text = TimecodeUtils.framesToTimecode(marker.frameId, fps, timeline.startTimecode),
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = ResolveColors.TextSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val indexAudioClips = timeline.clips.filter { it.trackType == TrackType.AUDIO }.sortedBy { it.recordStartFrame }
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f).padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            itemsIndexed(indexAudioClips, key = { idx, clip -> "${idx}_${clip.id}" }) { _, clip ->
                                val isSel = clip.id in state.selectedTimelineClipIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (isSel) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                                        .border(0.5.dp, if (isSel) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                        .clickable {
                                            controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                                            controller.seekTimelineFrame(clip.recordStartFrame)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("A${clip.trackIndex}  ${clip.name}", fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1)
                                        Text(
                                            text = "${TimecodeUtils.framesToTimecode(clip.recordStartFrame, fps, timeline.startTimecode)} -> ${TimecodeUtils.framesToTimecode(clip.recordEndFrame, fps, timeline.startTimecode)}",
                                            fontSize = 8.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = ResolveColors.TextMuted
                                        )
                                    }
                                    Text(
                                        text = "%+.1fdB".format(Locale.US, clip.properties.audioVolumeDb),
                                        fontSize = 8.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.AudioTrackBar
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Playable Sound Library (Real Synthesized 48kHz Stereo Preview + WAV Media Insertion)
            state.fairlightShowSoundLibrary -> {
                var sfxQuery by remember { mutableStateOf("") }
                val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                val targetAudioIdx = timeline.tracks
                    .filter { it.type == TrackType.AUDIO && !it.isLocked }
                    .firstOrNull { it.index == state.patchedAudioTrackIndex }?.index ?: 1

                fun startOrTogglePreview(preset: SoundLibraryPreset) {
                    if (playingPreviewSfx == preset.fileName) {
                        stopSfxPreview()
                        return
                    }
                    stopSfxPreview()
                    playingPreviewSfx = preset.fileName
                    activePreviewJob = previewScope.launch(Dispatchers.IO) {
                        runCatching {
                            val pcmFloat = FairlightDspEngine.synthesizeSoundLibrarySfxStereo48k(
                                sfxNameOrId = preset.fileName,
                                durationSec = min(preset.durationSec, 3.0f),
                                sampleRate = 48_000
                            )
                            val pcm16 = ShortArray(pcmFloat.size) { idx ->
                                (pcmFloat[idx].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
                            }
                            val minBuf = AudioTrack.getMinBufferSize(
                                48_000,
                                AudioFormat.CHANNEL_OUT_STEREO,
                                AudioFormat.ENCODING_PCM_16BIT
                            ).coerceAtLeast(4096)
                            val track = AudioTrack.Builder()
                                .setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_MEDIA)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                        .build()
                                )
                                .setAudioFormat(
                                    AudioFormat.Builder()
                                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                        .setSampleRate(48_000)
                                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                        .build()
                                )
                                .setBufferSizeInBytes(minBuf)
                                .setTransferMode(AudioTrack.MODE_STREAM)
                                .build()
                            activeAudioTrackRef = track
                            track.play()
                            var offset = 0
                            val chunk = 2048
                            while (offset < pcm16.size && isActive) {
                                val count = min(chunk, pcm16.size - offset)
                                val written = track.write(pcm16, offset, count)
                                if (written <= 0) break
                                offset += written
                            }
                            runCatching {
                                track.stop()
                                track.release()
                            }
                        }
                        if (playingPreviewSfx == preset.fileName) {
                            playingPreviewSfx = null
                        }
                    }
                }

                fun insertSfxPresetAtPlayhead(preset: SoundLibraryPreset) {
                    val sfxDir = File(context.filesDir, "fairlight_sfx").apply { mkdirs() }
                    val wavFile = File(sfxDir, preset.fileName)
                    if (!wavFile.exists() || wavFile.length() < 128L) {
                        val pcm = FairlightDspEngine.synthesizeSoundLibrarySfxStereo48k(
                            sfxNameOrId = preset.fileName,
                            durationSec = preset.durationSec,
                            sampleRate = 48_000
                        )
                        FairlightDspEngine.writeStereoFloatToWav16File(pcm, 48_000, wavFile)
                    }
                    val durFrames = (preset.durationSec * safeFps).roundToLong().coerceAtLeast(24L)
                    controller.mutateProject(
                        domain = UndoStackDomain.TIMELINE_EDITORIAL,
                        bannerMessage = "Inserted '${preset.fileName}' onto Audio $targetAudioIdx at playhead"
                    ) { proj ->
                        val existingMedia = proj.mediaPool.firstOrNull { it.filePathOrUri == wavFile.absolutePath }
                        val mediaItem = existingMedia ?: MediaPoolItem(
                            id = "media_sfx_${UUID.randomUUID().toString().take(6)}",
                            binId = "master",
                            name = preset.fileName,
                            filePathOrUri = wavFile.absolutePath,
                            type = MediaItemType.AUDIO,
                            width = 0,
                            height = 0,
                            fps = safeFps,
                            durationFrames = durFrames,
                            audioCodec = "Linear PCM",
                            audioChannels = 2,
                            audioSampleRate = 48000,
                            bitDepth = 16
                        )
                        val activeId = proj.activeTimeline?.id
                        val clip = TimelineClip(
                            id = "tl_sfx_${UUID.randomUUID().toString().take(6)}",
                            mediaPoolItemId = mediaItem.id,
                            name = preset.fileName,
                            trackType = TrackType.AUDIO,
                            trackIndex = targetAudioIdx,
                            recordStartFrame = timeline.playheadFrame,
                            durationFrames = durFrames,
                            sourceStartFrame = 0L,
                            sourceMaxFrames = durFrames
                        )
                        proj.copy(
                            mediaPool = if (existingMedia != null) proj.mediaPool else proj.mediaPool + mediaItem,
                            timelines = proj.timelines.map { tl ->
                                if (tl.id == activeId) tl.copy(clips = tl.clips + clip) else tl
                            }
                        )
                    }
                }

                ResolvePanelHeader(title = "Sound Library", subtitle = "Playable Foley & SFX")
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ResolveTextField(
                        value = sfxQuery,
                        onValueChange = { sfxQuery = it },
                        placeholder = "Search Foley & SFX (*** = all)...",
                        modifier = Modifier.fillMaxWidth()
                    )
                    val filteredSfx = FAIRLIGHT_SOUND_LIBRARY.filter {
                        sfxQuery.isBlank() || sfxQuery == "***" ||
                            it.fileName.contains(sfxQuery, ignoreCase = true) ||
                            it.category.contains(sfxQuery, ignoreCase = true)
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        itemsIndexed(filteredSfx, key = { idx, sfx -> "${idx}_${sfx.fileName}" }) { _, preset ->
                            val isPlayingThis = playingPreviewSfx == preset.fileName
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(if (isPlayingThis) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                                    .border(
                                        0.5.dp,
                                        if (isPlayingThis) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                        RoundedCornerShape(4.dp)
                                    )
                                    .padding(horizontal = 7.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Play / Stop Real Audio Preview Button
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(if (isPlayingThis) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
                                        .clickable { startOrTogglePreview(preset) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isPlayingThis) Icons.Default.Stop else Icons.Default.PlayArrow,
                                        contentDescription = "Preview SFX",
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { insertSfxPresetAtPlayhead(preset) }
                                ) {
                                    Text(preset.fileName, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${preset.category} • ${preset.durationTc}", fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(ResolveColors.AudioTrackBar.copy(alpha = 0.22f))
                                        .border(0.5.dp, ResolveColors.AudioTrackBar, RoundedCornerShape(3.dp))
                                        .clickable { insertSfxPresetAtPlayhead(preset) }
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                ) {
                                    Text("+A$targetAudioIdx", fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.AudioWaveform)
                                }
                            }
                        }
                    }
                }
            }

            // 3. Additive Vertical Split: Media Pool + All 14 Audio FX + Interactive Link & VCA Groups
            else -> {
                if (state.fairlightShowMediaPool) {
                    val audioCapableMedia = project.mediaPool.filter {
                        it.type == MediaItemType.VIDEO || it.type == MediaItemType.AUDIO
                    }
                    val selectedMedia = audioCapableMedia.firstOrNull { it.id in state.selectedMediaPoolItemIds }
                        ?: audioCapableMedia.firstOrNull()
                    val unlockedAudioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO && !it.isLocked }
                    val targetAudioIdx = unlockedAudioTracks.firstOrNull { it.index == state.patchedAudioTrackIndex }?.index
                        ?: unlockedAudioTracks.firstOrNull()?.index
                        ?: 1
                    val targetVideoIdx = state.patchedVideoTrackIndex.coerceAtLeast(1)
                    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0

                    fun placeMediaItemAtPlayhead(item: MediaPoolItem) {
                        val ensuredTl = controller.ensureActiveTimelineForEdit(item)
                        controller.mutateProject(
                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                            bannerMessage = "Placed '${item.name}' onto Audio $targetAudioIdx at playhead"
                        ) { proj ->
                            val activeId = proj.activeTimeline?.id ?: ensuredTl.id
                            val updatedTimelines = if (proj.timelines.any { it.id == activeId }) {
                                proj.timelines.map { tl ->
                                    if (tl.id == activeId) {
                                        TimelineEditEngine.executeEdit(
                                            timeline = tl,
                                            mediaItem = item,
                                            sourcePlayheadFrame = item.markInFrame ?: 0L,
                                            action = EditActionType.OVERWRITE_F10,
                                            targetVideoTrack = targetVideoIdx,
                                            targetAudioTrack = targetAudioIdx,
                                            projectFps = safeFps
                                        )
                                    } else tl
                                }
                            } else {
                                listOf(
                                    TimelineEditEngine.executeEdit(
                                        timeline = ensuredTl,
                                        mediaItem = item,
                                        sourcePlayheadFrame = item.markInFrame ?: 0L,
                                        action = EditActionType.OVERWRITE_F10,
                                        targetVideoTrack = targetVideoIdx,
                                        targetAudioTrack = targetAudioIdx,
                                        projectFps = safeFps
                                    )
                                )
                            }
                            proj.copy(timelines = updatedTimelines, activeTimelineId = activeId)
                        }
                    }

                    Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        ResolvePanelHeader(title = "Media Pool", subtitle = "Master")
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(62.dp)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFF141519))
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = selectedMedia?.name ?: "Clip Audition Preview",
                                        fontSize = 9.sp,
                                        color = ResolveColors.AudioTrackBar,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (selectedMedia != null) "${selectedMedia.audioSampleRate / 1000} kHz • ${selectedMedia.audioChannels}ch" else "48 kHz • 24-bit",
                                        fontSize = 8.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextMuted
                                    )
                                }
                                if (selectedMedia != null) {
                                    ResolvePillButton(
                                        text = "+ A$targetAudioIdx",
                                        height = 20.dp,
                                        onClick = { placeMediaItemAtPlayhead(selectedMedia) }
                                    )
                                }
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            itemsIndexed(audioCapableMedia, key = { idx, item -> "${idx}_${item.id}" }) { _, item ->
                                val isSelected = item.id == selectedMedia?.id
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (isSelected) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                                        .border(0.5.dp, if (isSelected) ResolveColors.AudioTrackBar else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                        .clickable { controller.updateUi { it.copy(selectedMediaPoolItemIds = setOf(item.id)) } }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${item.audioChannels}ch • ${TimecodeUtils.framesToTimecode(item.durationFrames, safeFps, "00:00:00:00")}", fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(ResolveColors.AudioTrackBar.copy(alpha = 0.22f))
                                            .clickable { placeMediaItemAtPlayhead(item) }
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("+A$targetAudioIdx", fontSize = 8.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.AudioWaveform)
                                    }
                                }
                            }
                        }
                    }
                    if (state.fairlightShowEffects || showGroupsPanel) {
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }
                }

                // All 14 Audio FX Processors
                if (state.fairlightShowEffects) {
                    var targetStripIdx by remember { mutableIntStateOf(0) }
                    val safeIdx = targetStripIdx.coerceIn(0, (strips.size - 1).coerceAtLeast(0))
                    val targetStrip = strips.getOrNull(safeIdx)
                    Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        ResolvePanelHeader(
                            title = "Audio FX (14)",
                            trailing = {
                                if (targetStrip != null) {
                                    Text(
                                        text = "-> ${targetStrip.label}",
                                        fontSize = 9.sp,
                                        color = ResolveColors.FairlightFxAmber,
                                        modifier = Modifier.clickable {
                                            targetStripIdx = (safeIdx + 1) % strips.size.coerceAtLeast(1)
                                        }
                                    )
                                }
                            }
                        )
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f).padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            itemsIndexed(FairlightDspEngine.FAIRLIGHT_FX_CATALOG, key = { idx, fxName -> "${idx}_$fxName" }) { _, fxName ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(ResolveColors.SubToolbarBg)
                                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                        .clickable {
                                            if (targetStrip != null && targetStrip.inserts.size < 6) {
                                                val fxId = "flfx_${UUID.randomUUID().toString().take(6)}"
                                                val fx = AppliedEffectInstance(
                                                    id = fxId,
                                                    effectId = fxName.lowercase(Locale.US).replace(" ", "_"),
                                                    displayName = fxName,
                                                    category = "Audio FX",
                                                    enabled = true,
                                                    parameters = FairlightDspEngine.defaultParametersForFx(fxName)
                                                )
                                                mutateStrip(controller, strips, targetStrip.id, "Inserted Audio FX '$fxName' on ${targetStrip.label}") {
                                                    it.copy(inserts = it.inserts + fx)
                                                }
                                                controller.updateUi { it.copy(activeFairlightFxModalKey = "${targetStrip.id}::$fxId") }
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(fxName, fontSize = 10.sp, color = ResolveColors.TextPrimary)
                                    Icon(Icons.Default.Add, contentDescription = "Add FX", tint = ResolveColors.FairlightFxAmber, modifier = Modifier.size(13.dp))
                                }
                            }
                        }
                    }
                    if (showGroupsPanel) {
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }
                }

                // Interactive Link Groups & VCA Groups Panel
                if (showGroupsPanel) {
                    FairlightGroupsPanel(
                        project = project,
                        timeline = timeline,
                        strips = strips,
                        controller = controller,
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    )
                }
            }
        }
    }
}

/**
 * Link Group & VCA Master Group creation, membership assignment, and parameter-link matrix panel.
 * 日本語: リンクグループおよび VCA グループの作成・トラック割り当て・連動項目設定パネル。
 */
@Composable
internal fun FairlightGroupsPanel(
    project: ResolveProject,
    timeline: TimelineModel,
    strips: List<FairlightChannelStrip>,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val audioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }
    Column(modifier = modifier) {
        ResolvePanelHeader(title = "Groups", subtitle = "Link & VCA")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ResolvePillButton(
                    text = "+ Link Group",
                    height = 22.dp,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val nextN = project.linkGroups.size + 1
                        val allIds = audioTracks.map { it.id }
                        val grp = FairlightLinkGroup(
                            id = "link_$nextN",
                            name = "Link Group $nextN",
                            trackIds = allIds,
                            linkFader = true,
                            linkMute = true,
                            linkSolo = true,
                            linkEq = true
                        )
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created ${grp.name}") { p ->
                            val base = ensureChannelStripsForTracks(
                                if (p.fairlightStrips.isEmpty()) strips else p.fairlightStrips,
                                p.activeTimeline?.tracks ?: timeline.tracks
                            )
                            p.copy(
                                linkGroups = p.linkGroups + grp,
                                fairlightStrips = base.map { s ->
                                    if (!s.isBus && s.targetTrackOrBusId in allIds) s.copy(linkGroupId = grp.id) else s
                                }
                            )
                        }
                    }
                )
                ResolvePillButton(
                    text = "+ VCA Group",
                    height = 22.dp,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val nextN = project.vcaGroups.size + 1
                        val vca = FairlightVcaGroup(
                            id = "vca_$nextN",
                            name = "VCA $nextN"
                        )
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created ${vca.name}") { p ->
                            val base = ensureChannelStripsForTracks(
                                if (p.fairlightStrips.isEmpty()) strips else p.fairlightStrips,
                                p.activeTimeline?.tracks ?: timeline.tracks
                            )
                            p.copy(
                                vcaGroups = p.vcaGroups + vca,
                                fairlightStrips = base.map { s ->
                                    if (!s.isBus && s.vcaGroupId == null) s.copy(vcaGroupId = vca.id) else s
                                }
                            )
                        }
                    }
                )
            }

            if (project.vcaGroups.isNotEmpty()) {
                Text("VCA Masters (Proportional Offset)", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.CoralRed)
                project.vcaGroups.forEach { vca ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.SubToolbarBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(vca.name, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                SmallTrackStateButton("S", vca.isSolo, ResolveColors.FairlightSoloYellow, Color.Black) {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                        p.copy(vcaGroups = p.vcaGroups.map { if (it.id == vca.id) it.copy(isSolo = !it.isSolo) else it })
                                    }
                                }
                                SmallTrackStateButton("M", vca.isMuted, ResolveColors.FairlightMuteRed) {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                        p.copy(vcaGroups = p.vcaGroups.map { if (it.id == vca.id) it.copy(isMuted = !it.isMuted) else it })
                                    }
                                }
                            }
                        }
                        ResolveParameterSlider(
                            label = "VCA (dB)",
                            value = vca.faderDb,
                            valueRange = -48f..10f,
                            onValueChange = { nextDb ->
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(vcaGroups = p.vcaGroups.map { if (it.id == vca.id) it.copy(faderDb = nextDb) else it })
                                }
                            },
                            defaultValue = 0f,
                            decimals = 1
                        )
                    }
                }
            }

            if (project.linkGroups.isNotEmpty()) {
                Text("Link Groups", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.AudioTrackBar)
                project.linkGroups.forEach { lg ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(ResolveColors.SubToolbarBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(lg.name, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Delete Link Group",
                                tint = ResolveColors.TextMuted,
                                modifier = Modifier.size(12.dp).clickable {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                        p.copy(linkGroups = p.linkGroups.filterNot { it.id == lg.id })
                                    }
                                }
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            SmallTrackStateButton("Fader", lg.linkFader, ResolveColors.AudioTrackBar, Color.Black) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(linkGroups = p.linkGroups.map { if (it.id == lg.id) it.copy(linkFader = !it.linkFader) else it })
                                }
                            }
                            SmallTrackStateButton("Mute", lg.linkMute, ResolveColors.AudioTrackBar, Color.Black) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(linkGroups = p.linkGroups.map { if (it.id == lg.id) it.copy(linkMute = !it.linkMute) else it })
                                }
                            }
                            SmallTrackStateButton("Solo", lg.linkSolo, ResolveColors.FairlightSoloYellow, Color.Black) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(linkGroups = p.linkGroups.map { if (it.id == lg.id) it.copy(linkSolo = !it.linkSolo) else it })
                                }
                            }
                            SmallTrackStateButton("Pan", lg.linkPan, ResolveColors.CoralRed, Color.White) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(linkGroups = p.linkGroups.map { if (it.id == lg.id) it.copy(linkPan = !it.linkPan) else it })
                                }
                            }
                            SmallTrackStateButton("EQ", lg.linkEq, ResolveColors.FairlightEqCyan, Color.Black) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(linkGroups = p.linkGroups.map { if (it.id == lg.id) it.copy(linkEq = !it.linkEq) else it })
                                }
                            }
                            SmallTrackStateButton("Dyn", lg.linkDynamics, ResolveColors.FairlightDynGreen, Color.Black) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                    p.copy(linkGroups = p.linkGroups.map { if (it.id == lg.id) it.copy(linkDynamics = !it.linkDynamics) else it })
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            audioTracks.forEach { tr ->
                                val member = tr.id in lg.trackIds
                                SmallTrackStateButton("A${tr.index}", member, ResolveColors.CoralRed) {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                                        val nextIds = if (member) lg.trackIds - tr.id else lg.trackIds + tr.id
                                        p.copy(linkGroups = p.linkGroups.map { if (it.id == lg.id) it.copy(trackIds = nextIds) else it })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Center transport deck, master playhead/duration timecode LED display, loop toggle, and global automation bar.
 * 日本語: トランスポート操作・再生ヘッド／デュレーション LED タイムコード表示・ループ・全体オートメーション制御バー。
 */
@Composable
internal fun FairlightTransportAndTimecodeBar(
    state: ResolveWorkspaceState,
    timeline: TimelineModel,
    fps: Double,
    showVideoScroller: Boolean,
    onToggleVideoScroller: () -> Unit,
    controller: ResolveController
) {
    val playheadTc = TimecodeUtils.framesToTimecode(timeline.playheadFrame, fps, timeline.startTimecode)
    val actualDurFrames = timeline.clips.maxOfOrNull { it.recordEndFrame }?.takeIf { it > 0L } ?: 0L
    val durTc = TimecodeUtils.framesToTimecode(actualDurFrames, fps, "00:00:00:00")
    val autoModes = listOf("Off", "Read", "Touch", "Latch", "Trim")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(ResolveColors.SubToolbarBg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Transport Controls + Full Audio Automation Toolbar (`state.fairlightAutomationEnabled` + `fairlightAutomationMode`)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            IconButton(onClick = { controller.jumpPrevEditPoint() }, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.SkipPrevious, contentDescription = "Previous Edit", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = { controller.shuttleReverseJ() }, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.ChevronLeft, contentDescription = "Reverse J", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = { controller.shuttleStopK() }, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.Stop, contentDescription = "Stop K", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = { controller.togglePlayPause() }, modifier = Modifier.size(26.dp)) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = if (state.isPlaying) ResolveColors.CoralRed else ResolveColors.TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = { controller.shuttleForwardL() }, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.ChevronRight, contentDescription = "Forward L", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = { controller.jumpNextEditPoint() }, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.SkipNext, contentDescription = "Next Edit", tint = ResolveColors.TextSecondary, modifier = Modifier.size(15.dp))
            }
            IconButton(
                onClick = { controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) } },
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Loop,
                    contentDescription = "Loop",
                    tint = if (state.loopPlayback) ResolveColors.CoralRed else ResolveColors.TextMuted,
                    modifier = Modifier.size(14.dp)
                )
            }

            Spacer(Modifier.width(6.dp))

            // Automation Master Power Button
            Box(
                modifier = Modifier
                    .height(22.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (state.fairlightAutomationEnabled) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
                    .border(0.5.dp, if (state.fairlightAutomationEnabled) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable {
                        controller.updateUi {
                            val nextOn = !it.fairlightAutomationEnabled
                            val nextMode = if (nextOn && it.fairlightAutomationMode == "Off") "Read" else if (!nextOn) "Off" else it.fairlightAutomationMode
                            it.copy(
                                fairlightAutomationEnabled = nextOn,
                                fairlightAutomationMode = nextMode,
                                statusBannerMessage = "Audio Automation: $nextMode"
                            )
                        }
                    }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "AUTO",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (state.fairlightAutomationEnabled) Color.White else ResolveColors.TextMuted
                )
            }

            // Automation Mode Selector Chips (`Off | Read | Touch | Latch | Trim`)
            autoModes.forEach { mode ->
                val isSelected = state.fairlightAutomationMode.equals(mode, ignoreCase = true)
                val modeColor = when (mode) {
                    "Read" -> ResolveColors.MeterSafeGreen
                    "Touch", "Latch" -> ResolveColors.CoralRed
                    "Trim" -> ResolveColors.FairlightFxAmber
                    else -> ResolveColors.TextMuted
                }
                Box(
                    modifier = Modifier
                        .height(21.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (isSelected) modeColor.copy(alpha = 0.24f) else ResolveColors.InputFieldBg)
                        .border(0.5.dp, if (isSelected) modeColor else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable {
                            controller.updateUi {
                                it.copy(
                                    fairlightAutomationEnabled = mode != "Off",
                                    fairlightAutomationMode = mode,
                                    statusBannerMessage = "Audio Automation Mode: $mode"
                                )
                            }
                        }
                        .padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = mode,
                        fontSize = 8.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) ResolveColors.TextPrimary else ResolveColors.TextMuted
                    )
                }
            }
        }

        // Sub-Frame LCD Timecode Counter
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .height(26.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF111215))
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$playheadTc.00",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.CoralRed
                )
            }
            Box(
                modifier = Modifier
                    .height(24.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF141518))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "DUR $durTc",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextSecondary
                )
            }
        }

        // Right Control Room Quick Toggles: [Video Track] [MONO] [DIM -20dB]
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            SmallTrackStateButton(
                text = "V-Track",
                active = showVideoScroller,
                activeBg = ResolveColors.FairlightEqCyan,
                activeTextColor = Color.Black,
                onClick = onToggleVideoScroller
            )
            SmallTrackStateButton(
                text = "MONO",
                active = state.fairlightMonoFolddown,
                activeBg = ResolveColors.FairlightEqCyan,
                activeTextColor = Color.Black,
                onClick = {
                    controller.updateUi { it.copy(fairlightMonoFolddown = !it.fairlightMonoFolddown) }
                }
            )
            Box(
                modifier = Modifier
                    .height(23.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (state.editDimAudio) ResolveColors.FairlightFxAmber.copy(alpha = 0.25f) else ResolveColors.InputFieldBg)
                    .border(1.dp, if (state.editDimAudio) ResolveColors.FairlightFxAmber else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable {
                        controller.updateUi {
                            it.copy(
                                editDimAudio = !it.editDimAudio,
                                statusBannerMessage = if (!it.editDimAudio) "Control Room DIM ON (-20 dB)" else "Control Room DIM OFF (0 dB)"
                            )
                        }
                    }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "DIM",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (state.editDimAudio) ResolveColors.FairlightFxAmber else ResolveColors.TextSecondary
                )
            }
        }
    }
}

/**
 * Secondary editorial toolbar for tool selection (`Pointer`/`Range`/`Edit`/`Pencil`/`Blade`), snapping, and zoom.
 * 日本語: 編集ツール選択・スナップ切替・タイムライン縦横ズーム調整を行う編集サブツールバー。
 */
@Composable
internal fun FairlightEditSubToolbar(
    activeTool: FairlightEditTool,
    onSelectTool: (FairlightEditTool) -> Unit,
    snappingEnabled: Boolean,
    onToggleSnapping: () -> Unit,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    targetLoudnessLufs: Double = -14.0,
    onNormalizeSelected: () -> Unit,
    onAddAudioTrack: () -> Unit
) {
    val safeTargetLufs = (targetLoudnessLufs.takeIf { it.isFinite() } ?: -14.0).coerceIn(-60.0, 0.0)
    val safeZoom = (zoom.takeIf { it.isFinite() } ?: 1.15f).coerceIn(0.5f, 3.0f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.PanelHeaderBg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FairlightEditTool.entries.forEach { tool ->
                val selected = activeTool == tool
                Box(
                    modifier = Modifier
                        .height(22.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (selected) ResolveColors.ElevatedCardBg else Color.Transparent)
                        .border(0.5.dp, if (selected) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { onSelectTool(tool) }
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${tool.label} [${tool.shortcut}]",
                        fontSize = 9.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextSecondary
                    )
                }
            }

            Spacer(Modifier.width(4.dp))

            Box(
                modifier = Modifier
                    .height(22.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (snappingEnabled) ResolveColors.ElevatedCardBg else Color.Transparent)
                    .border(0.5.dp, if (snappingEnabled) ResolveColors.AutoTrackActive else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable(onClick = onToggleSnapping)
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Snap [N]", fontSize = 9.sp, color = if (snappingEnabled) ResolveColors.TextPrimary else ResolveColors.TextMuted)
            }

            Box(
                modifier = Modifier
                    .height(22.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.SubToolbarBg)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable(onClick = onNormalizeSelected)
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Normalize (${"%.0f".format(Locale.US, safeTargetLufs)} LUFS)", fontSize = 9.sp, color = ResolveColors.AudioTrackBar)
            }

            Box(
                modifier = Modifier
                    .height(22.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(ResolveColors.SubToolbarBg)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                    .clickable(onClick = onAddAudioTrack)
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("+ Track", fontSize = 9.sp, color = ResolveColors.TextPrimary)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Zoom", fontSize = 9.sp, color = ResolveColors.TextMuted)
            Slider(
                value = safeZoom,
                onValueChange = { v -> if (v.isFinite()) onZoomChange(v.coerceIn(0.5f, 3.0f)) },
                valueRange = 0.5f..3.0f,
                modifier = Modifier.width(100.dp).height(16.dp),
                colors = SliderDefaults.colors(
                    thumbColor = ResolveColors.TextSecondary,
                    activeTrackColor = ResolveColors.AudioTrackBar,
                    inactiveTrackColor = ResolveColors.InputFieldBg
                )
            )
        }
    }
}

/**
 * Automated Dialogue Replacement (ADR) cue sheet manager, preroll countdown, and voiceover take recorder.
 * 日本語: ADR（アフレコ）キューリスト管理・プリロールカウントダウン・テイク録音を行う ADR パネル。
 */
@Composable
internal fun FairlightAdrPanel(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    fps: Double,
    controller: ResolveController
) {
    var adrTab by remember { mutableStateOf("List") } // Setup | List | Record
    var newCharacter by remember { mutableStateOf("Narrator") }
    var newLineText by remember { mutableStateOf("New ADR dialogue line") }
    var targetTrackIdx by remember { mutableIntStateOf(1) }
    var selectedCueId by remember(project.adrCues.size) { mutableStateOf(project.adrCues.firstOrNull()?.id) }
    val activeCue = project.adrCues.firstOrNull { it.id == selectedCueId } ?: project.adrCues.firstOrNull()
    val isRecording = state.isAdrRecording
    val prerollSeconds = state.adrPrerollSeconds.coerceIn(1, 10)
    val audioTracks = timeline.tracks.filter { it.type == TrackType.AUDIO }
    val adrScope = rememberCoroutineScope()
    var localRehearseJob by remember { mutableStateOf<Job?>(null) }

    fun updateCue(cueId: String, transform: (AdrCueItem) -> AdrCueItem) {
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
            p.copy(adrCues = p.adrCues.map { if (it.id == cueId) transform(it) else it })
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(154.dp)
            .background(ResolveColors.SubToolbarBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ADR — Automatic Dialogue Replacement", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
                if (isRecording || state.adrCountdownStep > 0) {
                    Text(
                        text = if (state.adrCountdownStep > 0) "CUE IN ${state.adrCountdownStep}..." else "● REC",
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.MeterClipRed
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("Setup", "List", "Record").forEach { tab ->
                    Text(
                        text = tab,
                        fontSize = 10.sp,
                        fontWeight = if (adrTab == tab) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (adrTab == tab) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        modifier = Modifier.clickable { adrTab = tab }
                    )
                }
                ResolvePillButton(
                    text = if (isRecording) "■ Stop" else "● Record",
                    height = 20.dp,
                    isPrimaryAccent = true,
                    onClick = { controller.startOrStopAdrVoiceoverRecording(activeCue?.id) }
                )
            }
        }

        when (adrTab) {
            "Setup" -> {
                Row(
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Target Track:", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        audioTracks.forEach { tr ->
                            SmallTrackStateButton("A${tr.index}", targetTrackIdx == tr.index, ResolveColors.AudioTrackBar, Color.Black) {
                                targetTrackIdx = tr.index
                                if (activeCue != null) updateCue(activeCue.id) { it.copy(targetTrackIndex = tr.index) }
                            }
                        }
                    }
                    Box(modifier = Modifier.width(190.dp)) {
                        ResolveParameterSlider(
                            label = "Pre-Roll (s)",
                            value = prerollSeconds.toFloat(),
                            valueRange = 1f..10f,
                            onValueChange = { nextSec ->
                                if (nextSec.isFinite()) {
                                    val secInt = nextSec.roundToInt().coerceIn(1, 10)
                                    controller.updateUi { ui ->
                                        ui.copy(adrSessionUi = ui.adrSessionUi.copy(prerollSeconds = secInt))
                                    }
                                }
                            },
                            defaultValue = 3f,
                            decimals = 0
                        )
                    }
                    Text("3-2-1 Beep & Video Streamer: Active", fontSize = 10.sp, color = ResolveColors.FairlightEqCyan)
                }
            }
            "List" -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ResolveTextField(
                            value = newCharacter,
                            onValueChange = { newCharacter = it },
                            placeholder = "Character",
                            modifier = Modifier.width(105.dp)
                        )
                        ResolveTextField(
                            value = newLineText,
                            onValueChange = { newLineText = it },
                            placeholder = "Dialogue Cue Text",
                            modifier = Modifier.weight(1f)
                        )
                        ResolvePillButton(
                            text = "+ Add Cue",
                            height = 24.dp,
                            onClick = {
                                val nextNum = (project.adrCues.maxOfOrNull { it.cueNumber } ?: 0) + 1
                                val cue = AdrCueItem(
                                    id = "adr_${UUID.randomUUID().toString().take(6)}",
                                    cueNumber = nextNum,
                                    characterName = newCharacter.ifBlank { "Actor" },
                                    inFrame = timeline.playheadFrame,
                                    outFrame = timeline.playheadFrame + 72L,
                                    dialogueText = newLineText.ifBlank { "ADR Line $nextNum" },
                                    targetTrackIndex = targetTrackIdx
                                )
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added ADR Cue #$nextNum") {
                                    it.copy(adrCues = it.adrCues + cue)
                                }
                                selectedCueId = cue.id
                            }
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        itemsIndexed(project.adrCues, key = { idx, cue -> "${idx}_${cue.id}" }) { _, cue ->
                            val isSel = cue.id == activeCue?.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (isSel) ResolveColors.ElevatedCardBg else ResolveColors.InputFieldBg)
                                    .border(0.5.dp, if (isSel) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                    .clickable {
                                        selectedCueId = cue.id
                                        controller.seekTimelineFrame(cue.inFrame)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "#${cue.cueNumber} [${TimecodeUtils.framesToTimecode(cue.inFrame, fps, timeline.startTimecode)}] ${cue.characterName}: ${cue.dialogueText}",
                                    fontSize = 10.sp,
                                    color = ResolveColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Takes: ${cue.takesCount}",
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextSecondary
                                    )
                                    // Interactive 1-5 Star Rating!
                                    Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                                        for (star in 1..5) {
                                            Text(
                                                text = if (star <= cue.ratingStars) "★" else "☆",
                                                fontSize = 11.sp,
                                                color = if (star <= cue.ratingStars) ResolveColors.FairlightFxAmber else ResolveColors.TextMuted,
                                                modifier = Modifier.clickable {
                                                    val nextStars = if (cue.ratingStars == star) 0 else star
                                                    updateCue(cue.id) { it.copy(ratingStars = nextStars) }
                                                }
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (cue.isRecorded || cue.takesCount > 0) "DONE ✓" else "PEND",
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (cue.isRecorded || cue.takesCount > 0) ResolveColors.MeterSafeGreen else ResolveColors.FairlightFxAmber
                                    )
                                }
                            }
                        }
                    }
                }
            }
            "Record" -> {
                Row(
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (activeCue != null) "Cue #${activeCue.cueNumber} (${activeCue.characterName}) -> A${activeCue.targetTrackIndex}" else "Live Voiceover at Playhead",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary
                            )
                            if (activeCue != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    for (star in 1..5) {
                                        Text(
                                            text = if (star <= activeCue.ratingStars) "★" else "☆",
                                            fontSize = 12.sp,
                                            color = if (star <= activeCue.ratingStars) ResolveColors.FairlightFxAmber else ResolveColors.TextMuted,
                                            modifier = Modifier.clickable {
                                                updateCue(activeCue.id) { it.copy(ratingStars = star) }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = activeCue?.dialogueText ?: "Record directly onto timeline at playhead or add an ADR cue in List tab.",
                            fontSize = 10.sp,
                            color = ResolveColors.FairlightEqCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // Multi-Take Selector Chips (`Take 1..N`)
                        if (activeCue != null) {
                            val totalTakes = max(activeCue.takesCount, activeCue.takeMediaIds.size)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Takes:", fontSize = 9.sp, color = ResolveColors.TextMuted)
                                if (totalTakes == 0) {
                                    Text("No takes recorded yet", fontSize = 9.sp, color = ResolveColors.TextDisabled)
                                } else {
                                    for (tIdx in 0 until totalTakes) {
                                        SmallTrackStateButton(
                                            text = "Take ${tIdx + 1}",
                                            active = activeCue.selectedTakeIndex == tIdx,
                                            activeBg = ResolveColors.AudioTrackBar,
                                            activeTextColor = Color.Black,
                                            onClick = {
                                                val hasControllerTakeImpl = runCatching {
                                                    controller.javaClass.getDeclaredMethod(
                                                        "selectAdrCueTake",
                                                        String::class.java,
                                                        Int::class.javaPrimitiveType
                                                    )
                                                }.isSuccess
                                                if (hasControllerTakeImpl) {
                                                    controller.selectAdrCueTake(activeCue.id, tIdx)
                                                } else {
                                                    updateCue(activeCue.id) { it.copy(selectedTakeIndex = tIdx) }
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ResolvePillButton(
                            text = if (state.isAdrRehearsing) "Rehearsing..." else "Rehearse (3-2-1)",
                            enabled = activeCue != null && !isRecording,
                            onClick = {
                                if (activeCue != null) {
                                    val hasControllerRehearseImpl = runCatching {
                                        controller.javaClass.getDeclaredMethod(
                                            "rehearseAdrCue",
                                            String::class.java,
                                            Int::class.javaPrimitiveType
                                        )
                                    }.isSuccess
                                    if (hasControllerRehearseImpl) {
                                        controller.rehearseAdrCue(activeCue.id, prerollSeconds)
                                    } else {
                                        localRehearseJob?.cancel()
                                        localRehearseJob = adrScope.launch {
                                            val safeFps = (fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0)
                                            val prerollFrames = (prerollSeconds * safeFps).roundToLong()
                                            val startFrame = (activeCue.inFrame - prerollFrames).coerceAtLeast(0L)
                                            controller.seekTimelineFrame(startFrame)
                                            val stepMs = ((prerollSeconds * 1000L) / 3L).coerceAtLeast(250L)
                                            for (step in 3 downTo 1) {
                                                val prog = ((4 - step).toFloat() / 3f).coerceIn(0f, 1f)
                                                controller.updateUi { ui ->
                                                    ui.copy(
                                                        adrSessionUi = ui.adrSessionUi.copy(
                                                            isRehearsing = true,
                                                            countdownStep = step,
                                                            streamerProgress = prog
                                                        ),
                                                        statusBannerMessage = "ADR Rehearsing Cue #${activeCue.cueNumber} ($step...)"
                                                    )
                                                }
                                                delay(stepMs)
                                            }
                                            controller.seekTimelineFrame(activeCue.inFrame)
                                            controller.updateUi { ui ->
                                                ui.copy(
                                                    adrSessionUi = ui.adrSessionUi.copy(
                                                        isRehearsing = false,
                                                        countdownStep = 0,
                                                        streamerProgress = 0f
                                                    ),
                                                    statusBannerMessage = "ADR Cue #${activeCue.cueNumber} In-Point Reached"
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        )
                        ResolvePillButton(
                            text = if (isRecording) "■ Stop Recording" else "● Record Take",
                            isPrimaryAccent = true,
                            onClick = {
                                localRehearseJob?.cancel()
                                controller.updateUi {
                                    it.copy(
                                        adrSessionUi = it.adrSessionUi.copy(
                                            isRehearsing = false,
                                            countdownStep = 0,
                                            streamerProgress = 0f
                                        )
                                    )
                                }
                                controller.startOrStopAdrVoiceoverRecording(activeCue?.id)
                            }
                        )
                    }
                }
            }
        }
    }
}
