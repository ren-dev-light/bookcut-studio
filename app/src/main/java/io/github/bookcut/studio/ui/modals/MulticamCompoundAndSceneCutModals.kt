/**
 * Multicam Clip sync builder, Compound Clip nesting dialog, and Global Scene Cut Detector modal.
 *
 * Provides [NewMulticamClipModal] (syncing camera angles by timecode, audio waveform, or In/Out marks),
 * [NewCompoundClipModal] for collapsing timeline selections into nested compositions, and
 * [SceneCutDetectorGlobalModal] with interactive sensitivity threshold graph and cut-list pruning.
 *
 * 【日本語】
 * マルチカムクリップ作成、複合クリップ化ダイアログ、およびグローバルシーンカット検出モーダル。
 * タイムコード・音声波形・イン／アウト点によるマルチアングル同期を行う [NewMulticamClipModal]、
 * 選択クリップをネスト化する [NewCompoundClipModal]、感度グラフとカット候補リスト操作を備えた [SceneCutDetectorGlobalModal] を提供します。
 */
package io.github.bookcut.studio.ui.modals

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveParameterSlider
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.media.SequentialVideoStreamDecoder
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ============================================================================
// 17. NEW MULTICAM CLIP MODAL / 新規マルチカムクリップ作成モーダル
// ============================================================================

/**
 * Multicam Clip creation modal syncing selected Media Pool clips into multi-angle tracks by Timecode,
 * Sound waveform correlation, or In/Out points, with angle naming and camera-metadata grouping.
 *
 * 【日本語】
 * 選択メディアをタイムコード、音声波形相関、またはイン／アウト点基準でマルチアングル同期し、
 * マルチカムクリップを生成するモーダルダイアログ。
 */
@Composable
fun NewMulticamClipModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val project = state.activeProject
    val targetBinId = state.selectedBinId.ifBlank { "master" }

    val candidateClips = remember(project.mediaPool, state.selectedMediaPoolItemIds, targetBinId) {
        val isEligible: (MediaPoolItem) -> Boolean = { item ->
            item.type == MediaItemType.VIDEO ||
                item.type == MediaItemType.VIDEO_ONLY ||
                item.type == MediaItemType.AUDIO ||
                item.type == MediaItemType.SUBCLIP
        }
        val selected = project.mediaPool.filter { it.id in state.selectedMediaPoolItemIds && isEligible(it) }
        if (selected.isNotEmpty()) {
            selected
        } else {
            val inBin = project.mediaPool.filter { it.binId == targetBinId && isEligible(it) }
            inBin.ifEmpty { project.mediaPool.filter(isEligible) }
        }
    }

    val nextMulticamNumber = remember(project.mediaPool) {
        project.mediaPool.count { it.type == MediaItemType.MULTICAM_CLIP } + 1
    }
    var multicamName by remember(nextMulticamNumber) {
        mutableStateOf("Multicam Clip $nextMulticamNumber")
    }
    var angleSyncMode by remember { mutableStateOf("Timecode") }
    var angleNameMode by remember { mutableStateOf("Sequential") }
    var detectSameCamera by remember { mutableStateOf(false) }
    var detectCameraMethod by remember { mutableStateOf("Camera #") }
    var moveSourceClips by remember { mutableStateOf(false) }
    var isSyncingWaveform by remember { mutableStateOf(false) }
    var computedWaveformOffsets by remember(candidateClips) { mutableStateOf<Map<String, Long>?>(null) }

    var syncMenuOpen by remember { mutableStateOf(false) }
    var angleNameMenuOpen by remember { mutableStateOf(false) }
    var detectMethodMenuOpen by remember { mutableStateOf(false) }

    val mcFps = remember(candidateClips, project.settings.timelineFrameRate) {
        (candidateClips.firstOrNull { it.type != MediaItemType.AUDIO }?.fps
            ?: candidateClips.firstOrNull()?.fps
            ?: project.settings.timelineFrameRate)
            .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    }

    suspend fun computeWaveformOffsetsMap(): Map<String, Long> = withContext(Dispatchers.Default) {
        if (candidateClips.size <= 1) {
            candidateClips.associate { it.id to 0L }
        } else {
            val anchor = candidateClips.first()
            val rawLags = LongArray(candidateClips.size)
            rawLags[0] = 0L
            for (idx in 1 until candidateClips.size) {
                val item = candidateClips[idx]
                rawLags[idx] = RealMediaDecoder.computeWaveformSyncOffsetFrames(
                    context = context,
                    videoItem = anchor,
                    audioItem = item,
                    fps = mcFps,
                    mediaPool = project.mediaPool
                )
            }
            val minLag = rawLags.minOrNull() ?: 0L
            buildMap {
                candidateClips.forEachIndexed { idx, item ->
                    val maxValid = (item.durationFrames - 1L).coerceAtLeast(0L)
                    put(item.id, (rawLags[idx] - minLag).coerceIn(0L, maxValid))
                }
            }
        }
    }

    LaunchedEffect(candidateClips, angleSyncMode, mcFps) {
        if (angleSyncMode == "Sound (Waveform)" && candidateClips.isNotEmpty() && computedWaveformOffsets == null) {
            isSyncingWaveform = true
            computedWaveformOffsets = runCatching { computeWaveformOffsetsMap() }.getOrNull()
            isSyncingWaveform = false
        }
    }

    fun extractCameraGroupKey(item: MediaPoolItem, method: String): String? {
        return when (method) {
            "Camera #", "Angle" -> item.cameraAngle.trim().takeIf { it.isNotEmpty() }
            "Reel Name" -> item.reelName.trim().takeIf { it.isNotEmpty() }
            "Clip Name" -> {
                val stem = item.name.trim().substringBeforeLast('.')
                val prefix = stem
                    .replace(Regex("(?i)[_\\-\\s]*take[_\\-\\s]*\\d+.*$"), "")
                    .substringBefore('-')
                    .trim()
                prefix.takeIf { it.isNotEmpty() }
            }
            else -> null
        }
    }

    val previewEntries: List<Pair<MediaPoolItem, MulticamAngle>> = remember(
        candidateClips,
        angleSyncMode,
        angleNameMode,
        detectSameCamera,
        detectCameraMethod,
        mcFps,
        computedWaveformOffsets
    ) {
        if (candidateClips.isEmpty()) {
            emptyList()
        } else {
            val startTcFrames = candidateClips.map { item ->
                TimecodeUtils.resolveTimecodeEntry(
                    rawEntry = item.startTc.ifBlank { "01:00:00:00" },
                    currentPlayheadFrame = 0L,
                    fps = mcFps,
                    startTc = "00:00:00:00"
                )
            }
            val minTc = startTcFrames.minOrNull() ?: 0L
            val maxTc = startTcFrames.maxOrNull() ?: 0L
            val allOverlapAtCommonStart = candidateClips.indices.all { idx ->
                maxTc < startTcFrames[idx] + candidateClips[idx].durationFrames.coerceAtLeast(1L)
            }
            val minOutTail = candidateClips.minOf { item ->
                (item.markOutFrame ?: item.durationFrames).coerceIn(1L, item.durationFrames.coerceAtLeast(1L))
            }
            val markerFrames = candidateClips.map { item ->
                (item.markers.minByOrNull { it.frameId }?.frameId ?: item.markInFrame ?: 0L).coerceAtLeast(0L)
            }
            val minMarker = markerFrames.minOrNull() ?: 0L
            val anchorMarker = markerFrames.maxOrNull() ?: 0L
            val allOverlapAtMarker = candidateClips.indices.all { idx ->
                (markerFrames[idx] - minMarker) < candidateClips[idx].durationFrames.coerceAtLeast(1L)
            }

            val groupKeyToAngleIdx = LinkedHashMap<String, Int>()
            val assignedAngleIndices = IntArray(candidateClips.size) { idx ->
                if (!detectSameCamera) {
                    idx
                } else {
                    val rawKey = extractCameraGroupKey(candidateClips[idx], detectCameraMethod)
                    val groupKey = rawKey?.lowercase(Locale.US) ?: "__unique_${candidateClips[idx].id}"
                    groupKeyToAngleIdx.getOrPut(groupKey) { groupKeyToAngleIdx.size }
                }
            }
            val hasMultiClipSameAngle = assignedAngleIndices.distinct().size < candidateClips.size

            val orderedIndices = if (hasMultiClipSameAngle && angleSyncMode == "Timecode") {
                candidateClips.indices.sortedWith(
                    compareBy<Int> { assignedAngleIndices[it] }.thenBy { startTcFrames[it] }
                )
            } else {
                candidateClips.indices.toList()
            }

            val runningEndByAngle = HashMap<Int, Long>()
            orderedIndices.map { idx ->
                val item = candidateClips[idx]
                val angIdx = assignedAngleIndices[idx]
                val maxValidOffset = (item.durationFrames - 1L).coerceAtLeast(0L)

                val (rawSyncOffset, rawTlStartOffset) = when (angleSyncMode) {
                    "Timecode" -> {
                        if (allOverlapAtCommonStart && !hasMultiClipSameAngle) {
                            (maxTc - startTcFrames[idx]).coerceIn(0L, maxValidOffset) to 0L
                        } else {
                            0L to (startTcFrames[idx] - minTc).coerceAtLeast(0L)
                        }
                    }
                    "Sound (Waveform)" -> {
                        val wfOffset = computedWaveformOffsets?.get(item.id)
                        val resolved = when {
                            wfOffset != null -> wfOffset.coerceIn(0L, maxValidOffset)
                            item.syncedAudioOffsetFrames != 0L -> item.syncedAudioOffsetFrames.coerceIn(0L, maxValidOffset)
                            allOverlapAtCommonStart -> (maxTc - startTcFrames[idx]).coerceIn(0L, maxValidOffset)
                            else -> 0L
                        }
                        resolved to 0L
                    }
                    "In Point" -> (item.markInFrame ?: item.subclipInFrame).coerceIn(0L, maxValidOffset) to 0L
                    "Out Point" -> {
                        val effOut = (item.markOutFrame ?: item.durationFrames)
                            .coerceIn(1L, item.durationFrames.coerceAtLeast(1L))
                        (effOut - minOutTail).coerceIn(0L, maxValidOffset) to 0L
                    }
                    "Marker" -> {
                        if (allOverlapAtMarker && !hasMultiClipSameAngle) {
                            (markerFrames[idx] - minMarker).coerceIn(0L, maxValidOffset) to 0L
                        } else {
                            0L to (anchorMarker - markerFrames[idx]).coerceAtLeast(0L)
                        }
                    }
                    else -> 0L to 0L
                }

                val prevEnd = runningEndByAngle[angIdx] ?: 0L
                val effectiveTlStart = if (detectSameCamera && prevEnd > 0L) {
                    max(rawTlStartOffset, prevEnd)
                } else {
                    rawTlStartOffset
                }
                val playableLen = (item.durationFrames - rawSyncOffset).coerceAtLeast(1L)
                runningEndByAngle[angIdx] = max(prevEnd, effectiveTlStart + playableLen)

                val computedName = when (angleNameMode) {
                    "Clip Name" -> item.name
                    "Camera Metadata" -> {
                        extractCameraGroupKey(item, detectCameraMethod)
                            ?: item.cameraAngle.ifBlank {
                                item.reelName.ifBlank { "Cam ${('A' + (angIdx % 26))}" }
                            }
                    }
                    else -> "Angle ${angIdx + 1}"
                }

                item to MulticamAngle(
                    angleIndex = angIdx,
                    mediaItemId = item.id,
                    angleName = computedName,
                    syncOffsetFrames = rawSyncOffset,
                    timelineStartOffsetFrames = effectiveTlStart
                )
            }
        }
    }
    val previewAngles = remember(previewEntries) { previewEntries.map { it.second } }
    val distinctPreviewAngleCount = remember(previewAngles) { previewAngles.map { it.angleIndex }.distinct().size }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showNewMulticamDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(500.dp)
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
                    imageVector = Icons.Default.GridView,
                    contentDescription = null,
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "New Multicam Clip",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "$distinctPreviewAngleCount Angle(s) • ${"%.2f".format(Locale.US, mcFps)} fps",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsLabeledRow("Multicam Clip Name") {
                    ResolveTextField(
                        value = multicamName,
                        onValueChange = { multicamName = it },
                        placeholder = "Multicam Clip 1",
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                SettingsLabeledRow("Angle Sync") {
                    Box {
                        SettingsDropdownTrigger(
                            text = angleSyncMode,
                            enabled = true,
                            onClick = { syncMenuOpen = true },
                            modifier = Modifier.fillMaxWidth()
                        )
                        DropdownMenu(
                            expanded = syncMenuOpen,
                            onDismissRequest = { syncMenuOpen = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            listOf("Timecode", "Sound (Waveform)", "In Point", "Out Point", "Marker").forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(mode, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                    onClick = {
                                        syncMenuOpen = false
                                        angleSyncMode = mode
                                    }
                                )
                            }
                        }
                    }
                }

                SettingsLabeledRow("Angle Name") {
                    Box {
                        SettingsDropdownTrigger(
                            text = angleNameMode,
                            enabled = true,
                            onClick = { angleNameMenuOpen = true },
                            modifier = Modifier.fillMaxWidth()
                        )
                        DropdownMenu(
                            expanded = angleNameMenuOpen,
                            onDismissRequest = { angleNameMenuOpen = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            listOf("Sequential", "Clip Name", "Camera Metadata").forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(mode, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                    onClick = {
                                        angleNameMenuOpen = false
                                        angleNameMode = mode
                                    }
                                )
                            }
                        }
                    }
                }

                PrefsCheckboxRow(
                    label = "Detect clips from same camera",
                    checked = detectSameCamera,
                    onCheckedChange = { detectSameCamera = it }
                )

                if (detectSameCamera) {
                    SettingsLabeledRow("Detect using") {
                        Box {
                            SettingsDropdownTrigger(
                                text = detectCameraMethod,
                                enabled = true,
                                onClick = { detectMethodMenuOpen = true },
                                modifier = Modifier.fillMaxWidth()
                            )
                            DropdownMenu(
                                expanded = detectMethodMenuOpen,
                                onDismissRequest = { detectMethodMenuOpen = false },
                                modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                            ) {
                                listOf("Camera #", "Angle", "Reel Name", "Clip Name").forEach { method ->
                                    DropdownMenuItem(
                                        text = { Text(method, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                        onClick = {
                                            detectMethodMenuOpen = false
                                            detectCameraMethod = method
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                PrefsCheckboxRow(
                    label = "Move Source Clips to \"Original Clips\" Bin",
                    checked = moveSourceClips,
                    onCheckedChange = { moveSourceClips = it }
                )

                SettingsGroupCard(title = "Synced Angles Preview ($distinctPreviewAngleCount angle(s), ${previewEntries.size} clip(s))") {
                    if (previewEntries.isEmpty()) {
                        Text(
                            text = "No eligible video/audio clips in Media Pool.",
                            fontSize = 11.sp,
                            color = ResolveColors.TextMuted
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 150.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            previewEntries.forEach { (srcItem, angle) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${angle.angleIndex + 1}. ${angle.angleName}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.TextPrimary,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val offsetReadout = if (angle.timelineStartOffsetFrames > 0L) {
                                        "${srcItem.name} (@${angle.timelineStartOffsetFrames}f, +${angle.syncOffsetFrames}f)"
                                    } else {
                                        "${srcItem.name} (+${angle.syncOffsetFrames}f)"
                                    }
                                    Text(
                                        text = offsetReadout,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Footer: Cancel | Create
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                ResolvePillButton(
                    text = "Cancel",
                    onClick = { controller.updateUi { it.copy(showNewMulticamDialog = false) } },
                    modifier = Modifier.width(88.dp)
                )
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = if (isSyncingWaveform) "Syncing..." else "Create",
                    isPrimaryAccent = true,
                    enabled = previewEntries.isNotEmpty() && multicamName.isNotBlank() && !isSyncingWaveform,
                    onClick = {
                        scope.launch {
                            val finalEntries = if (angleSyncMode == "Sound (Waveform)") {
                                isSyncingWaveform = true
                                val wfMap = computedWaveformOffsets
                                    ?: runCatching { computeWaveformOffsetsMap() }.getOrDefault(emptyMap())
                                computedWaveformOffsets = wfMap
                                isSyncingWaveform = false
                                previewEntries.map { (item, ang) ->
                                    val maxValid = (item.durationFrames - 1L).coerceAtLeast(0L)
                                    val resolvedOffset = wfMap[item.id]?.coerceIn(0L, maxValid) ?: ang.syncOffsetFrames
                                    item to ang.copy(syncOffsetFrames = resolvedOffset)
                                }
                            } else {
                                previewEntries
                            }
                            val finalAngles = finalEntries.map { it.second }
                            val finalDistinctAngleCount = finalAngles.map { it.angleIndex }.distinct().size

                            val newMcId = "media_mc_${UUID.randomUUID().toString().take(8)}"
                            val finalName = multicamName.trim().ifBlank { "Multicam Clip $nextMulticamNumber" }
                            val refVideo = candidateClips.firstOrNull { it.type != MediaItemType.AUDIO }
                                ?: candidateClips.first()
                            val mcDuration = finalEntries.maxOfOrNull { (item, ang) ->
                                ang.timelineStartOffsetFrames + (item.durationFrames - ang.syncOffsetFrames).coerceAtLeast(1L)
                            }?.coerceAtLeast(1L) ?: 120L
                            val maxAudioCh = candidateClips.maxOfOrNull { it.audioChannels }?.coerceAtLeast(2) ?: 2

                            val multicamItem = MediaPoolItem(
                                id = newMcId,
                                binId = targetBinId,
                                name = finalName,
                                type = MediaItemType.MULTICAM_CLIP,
                                width = refVideo.width.takeIf { it > 0 } ?: project.settings.timelineResolutionWidth,
                                height = refVideo.height.takeIf { it > 0 } ?: project.settings.timelineResolutionHeight,
                                fps = mcFps,
                                durationFrames = mcDuration,
                                startTc = refVideo.startTc.ifBlank { "01:00:00:00" },
                                audioChannels = maxAudioCh,
                                proceduralPatternId = refVideo.proceduralPatternId,
                                multicamAngles = finalAngles
                            )

                            val sourceIdSet = candidateClips.map { it.id }.toSet()
                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Created Multicam Clip '$finalName' ($finalDistinctAngleCount angles, synced by $angleSyncMode)"
                            ) { proj ->
                                var nextBins = proj.bins
                                var nextPool = proj.mediaPool
                                if (moveSourceClips) {
                                    val existingOrigBin = nextBins.firstOrNull {
                                        it.parentBinId == targetBinId && it.name == "Original Clips"
                                    }
                                    val origBinId = existingOrigBin?.id ?: "bin_orig_${UUID.randomUUID().toString().take(8)}"
                                    if (existingOrigBin == null) {
                                        nextBins = nextBins + MediaBin(
                                            id = origBinId,
                                            name = "Original Clips",
                                            parentBinId = targetBinId
                                        )
                                    }
                                    nextPool = nextPool.map { item ->
                                        if (item.id in sourceIdSet) item.copy(binId = origBinId) else item
                                    }
                                }
                                val projWithMc = proj.copy(
                                    bins = nextBins,
                                    mediaPool = nextPool + multicamItem
                                )
                                TimelineEditEngine.ensureMulticamAngleTimeline(projWithMc, newMcId)?.first ?: projWithMc
                            }

                            controller.updateUi {
                                it.copy(
                                    showNewMulticamDialog = false,
                                    selectedMediaPoolItemIds = setOf(newMcId),
                                    sourceViewerMediaId = newMcId,
                                    sourceViewerFrame = 0L,
                                    editSourceViewerMode = if (it.currentPage == ResolvePage.EDIT) "Multicam" else it.editSourceViewerMode,
                                    multicamUi = it.multicamUi.copy(gridPage = 0)
                                )
                            }
                        }
                    },
                    modifier = Modifier.width(88.dp)
                )
            }
        }
    }
}

// ============================================================================
// 17b. NEW COMPOUND CLIP MODAL (`Clip > New Compound Clip...`)
// ============================================================================

/**
 * Compound Clip creation modal collapsing selected timeline clips into a reusable nested timeline container.
 *
 * 【日本語】選択中のタイムラインクリップ群を単一のネスト化された複合クリップにまとめる作成モーダル。
 */
@Composable
fun NewCompoundClipModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val activeTimeline = project.activeTimeline
    val existingCount = remember(project.mediaPool) {
        project.mediaPool.count { it.type == MediaItemType.COMPOUND_CLIP }
    }
    var compoundName by remember(existingCount) {
        mutableStateOf("Compound Clip ${existingCount + 1}")
    }
    var startTimecode by remember {
        mutableStateOf("01:00:00:00")
    }

    val effectiveSelectedClipIds = remember(activeTimeline, state.selectedTimelineClipIds) {
        if (state.selectedTimelineClipIds.isNotEmpty()) {
            state.selectedTimelineClipIds
        } else {
            val tl = activeTimeline ?: return@remember emptySet()
            tl.clips
                .filter { it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                .map { it.id }
                .toSet()
        }
    }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(multicamUi = it.multicamUi.copy(showNewCompoundClipDialog = false)) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF212228))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Layers,
                    contentDescription = null,
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = rStr("New Compound Clip", "新規複合クリップ"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${effectiveSelectedClipIds.size} clip(s)",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextMuted
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsLabeledRow(rStr("Name", "名前")) {
                    ResolveTextField(
                        value = compoundName,
                        onValueChange = { compoundName = it },
                        placeholder = "Compound Clip ${existingCount + 1}",
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                SettingsLabeledRow(rStr("Start Timecode", "開始タイムコード")) {
                    ResolveTextField(
                        value = startTimecode,
                        onValueChange = { startTimecode = it },
                        placeholder = "01:00:00:00",
                        monospace = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                ResolvePillButton(
                    text = rStr("Cancel", "キャンセル"),
                    onClick = { controller.updateUi { it.copy(multicamUi = it.multicamUi.copy(showNewCompoundClipDialog = false)) } },
                    modifier = Modifier.width(88.dp)
                )
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = rStr("Create", "作成"),
                    isPrimaryAccent = true,
                    enabled = compoundName.isNotBlank() && effectiveSelectedClipIds.isNotEmpty(),
                    onClick = {
                        val name = compoundName.trim().ifBlank { "Compound Clip ${existingCount + 1}" }
                        val startTc = startTimecode.trim().ifBlank { "01:00:00:00" }
                        val binId = state.selectedBinId.ifBlank { "master" }
                        val effExpand = state.editLinkedSelection && !state.unlinkedSelectionOverride
                        val clipIds = effectiveSelectedClipIds
                        controller.updateUi { it.copy(multicamUi = it.multicamUi.copy(showNewCompoundClipDialog = false)) }
                        var createdIds: Set<String> = emptySet()
                        controller.mutateProject(
                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                            bannerMessage = "New Compound Clip"
                        ) { curProj ->
                            val beforeIds = curProj.activeTimeline?.clips?.map { it.id }?.toSet().orEmpty()
                            val updated = TimelineEditEngine.createCompoundClip(
                                project = curProj,
                                timelineId = curProj.activeTimelineId ?: "",
                                selectedClipIds = clipIds,
                                compoundName = name,
                                binId = binId,
                                startTimecode = startTc,
                                expandLinked = effExpand
                            )
                            val afterIds = updated.activeTimeline?.clips?.map { it.id }?.toSet().orEmpty()
                            createdIds = afterIds - beforeIds
                            updated
                        }
                        if (createdIds.isNotEmpty()) {
                            controller.updateUi {
                                it.copy(
                                    selectedTimelineClipIds = createdIds,
                                    selectedEditPoint = null,
                                    selectedTimelineGap = null
                                )
                            }
                        }
                    },
                    modifier = Modifier.width(88.dp)
                )
            }
        }
    }
}

// ============================================================================
// 18. GLOBAL SCENE CUT DETECTOR MODAL / グローバルシーンカット検出モーダル (`Timeline > Scene Cut Detection...`)
//     Active on Edit / Cut / Color / VFX / Audio / Deliver / Photo pages
//     (Media page renders its dedicated `SceneCutDetectionModal`).
// ============================================================================

/**
 * Automated Scene Cut Detection modal analyzing optical frame differences, rendering an interactive threshold
 * confidence graph, previewing adjacent cut frames, and splitting/adding cut clips to the Media Pool or Timeline.
 *
 * 【日本語】
 * フレーム間差分から編集点を自動検出し、しきい値グラフ上でカット候補のプレビュー・追加・除外を行って
 * タイムライン分割やビン登録を実行するシーンカット検出モーダル。
 */
@Composable
fun SceneCutDetectorGlobalModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val context = LocalContext.current
    val project = state.activeProject
    val activeTimeline = project.activeTimeline

    val hasActiveTimelineVideos = remember(activeTimeline) {
        activeTimeline != null && activeTimeline.clips.any { it.trackType == TrackType.VIDEO && it.enabled }
    }
    val explicitUneditedMedia = remember(project.mediaPool, activeTimeline, state.sceneCutTargetMediaId) {
        val reqId = state.sceneCutTargetMediaId ?: return@remember null
        val m = project.mediaPool.firstOrNull { it.id == reqId } ?: return@remember null
        val onActiveTl = activeTimeline?.clips?.any {
            it.mediaPoolItemId == reqId && it.trackType == TrackType.VIDEO && it.enabled
        } == true
        if (onActiveTl) null else m
    }
    val isTimelineCompositeMode = hasActiveTimelineVideos && explicitUneditedMedia == null

    val targetMedia = remember(
        project.mediaPool,
        state.sceneCutTargetMediaId,
        explicitUneditedMedia,
        state.selectedMediaPoolItemIds,
        state.sourceViewerMediaId
    ) {
        explicitUneditedMedia
            ?: project.mediaPool.firstOrNull { it.id == state.sceneCutTargetMediaId }
            ?: project.mediaPool.firstOrNull {
                it.id in state.selectedMediaPoolItemIds &&
                    (it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY)
            }
            ?: project.mediaPool.firstOrNull { it.id == state.sourceViewerMediaId }
            ?: project.mediaPool.firstOrNull { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY }
            ?: project.mediaPool.firstOrNull()
    }

    if (!isTimelineCompositeMode && targetMedia == null) {
        LaunchedEffect(Unit) {
            controller.updateUi {
                it.copy(
                    showSceneCutDetectorModal = false,
                    sceneCutTargetMediaId = null,
                    statusBannerMessage = "No video clip available for Scene Cut Detection"
                )
            }
        }
        return
    }

    val (rangeStartFrame, rangeEndExclusive) = remember(isTimelineCompositeMode, activeTimeline, targetMedia) {
        if (isTimelineCompositeMode && activeTimeline != null) {
            val enabledVideos = activeTimeline.clips.filter { it.trackType == TrackType.VIDEO && it.enabled }
            val minRec = enabledVideos.minOfOrNull { it.recordStartFrame }?.coerceAtLeast(0L) ?: 0L
            val maxRec = enabledVideos.maxOfOrNull { it.recordEndFrame }?.coerceAtLeast(minRec + 2L)
                ?: activeTimeline.durationFrames.coerceAtLeast(2L)
            if (activeTimeline.markInFrame != null || activeTimeline.markOutFrame != null) {
                val inF = (activeTimeline.markInFrame ?: minRec).coerceIn(0L, (maxRec - 1L).coerceAtLeast(0L))
                val outF = (activeTimeline.markOutFrame ?: maxRec).coerceAtLeast(inF + 2L)
                inF to outF
            } else {
                minRec to maxRec
            }
        } else {
            0L to (targetMedia?.durationFrames ?: 96L).coerceAtLeast(2L)
        }
    }

    val spanDurationFrames = (rangeEndExclusive - rangeStartFrame).coerceAtLeast(2L)
    val safeFps = (
        if (isTimelineCompositeMode) {
            if (activeTimeline?.useCustomSettings == true) activeTimeline.customFps else project.settings.timelineFrameRate
        } else {
            targetMedia?.fps?.takeIf { it.isFinite() && it > 0.0 } ?: project.settings.timelineFrameRate
        }
    ).takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val startTcRef = if (isTimelineCompositeMode) {
        activeTimeline?.startTimecode?.ifBlank { "01:00:00:00" } ?: "01:00:00:00"
    } else {
        targetMedia?.startTc?.ifBlank { "01:00:00:00" } ?: "01:00:00:00"
    }

    val sampleStride = max(1L, spanDurationFrames / 360L)
    val initialOffsets = remember(isTimelineCompositeMode, activeTimeline?.id, targetMedia?.id, rangeStartFrame, spanDurationFrames, sampleStride) {
        val list = ArrayList<Long>(362)
        var off = 0L
        while (off < spanDurationFrames) {
            list.add(off)
            off += sampleStride
        }
        if (list.isEmpty() || list.last() != spanDurationFrames - 1L) {
            list.add(spanDurationFrames - 1L)
        }
        list.toLongArray()
    }
    val analysisKey = "${if (isTimelineCompositeMode) "tl_${activeTimeline?.id}_${activeTimeline?.clips?.hashCode()}" else "media_${targetMedia?.id}"}_${rangeStartFrame}_$spanDurationFrames"

    var sampledOffsets by remember(analysisKey) { mutableStateOf(initialOffsets) }
    var lumaDiffs by remember(analysisKey) { mutableStateOf(FloatArray(initialOffsets.size) { 0f }) }
    var isAnalyzing by remember(analysisKey) { mutableStateOf(true) }
    var thresholdPercent by remember { mutableFloatStateOf(46f) }
    var manualAddedOffsets by remember(analysisKey) { mutableStateOf(setOf<Long>()) }
    var manualRemovedOffsets by remember(analysisKey) { mutableStateOf(setOf<Long>()) }
    var inspectedOffset by remember(analysisKey) { mutableLongStateOf((spanDurationFrames / 3L).coerceIn(1L, (spanDurationFrames - 1L).coerceAtLeast(1L))) }

    DisposableEffect(analysisKey) {
        onDispose {
            SequentialVideoStreamDecoder.releaseStreamOwner("scenecut_")
        }
    }

    LaunchedEffect(analysisKey) {
        isAnalyzing = true
        val (computedOffsets, computedScores) = withContext(Dispatchers.Default) {
            val w = 160
            val h = 90
            val offsets = initialOffsets.copyOf()
            val diffs = FloatArray(offsets.size)
            val mediaOwnerKey = "scenecut_${targetMedia?.id ?: "clip"}"

            fun decodeAtOffset(relOffset: Long): IntArray {
                val absFrame = (rangeStartFrame + relOffset).coerceAtLeast(0L)
                return if (isTimelineCompositeMode && activeTimeline != null) {
                    TimelineFrameCompositor.renderTimelinePixels(
                        context = context,
                        project = project,
                        timeline = activeTimeline,
                        frameIndex = absFrame,
                        width = w,
                        height = h,
                        customLuts = controller.customLuts,
                        precision = DecodePrecision.PLAYBACK_STREAM
                    )
                } else if (targetMedia != null) {
                    RealMediaDecoder.decodeFramePixels(
                        context = context,
                        item = targetMedia,
                        frameIndex = absFrame,
                        width = w,
                        height = h,
                        precision = DecodePrecision.PLAYBACK_STREAM,
                        mediaPool = project.mediaPool,
                        streamOwnerKey = mediaOwnerKey
                    )
                } else {
                    IntArray(w * h)
                }
            }

            RealMediaDecoder.beginSceneCutAnalysis()
            try {
                var prevPx: IntArray? = null
                for (i in offsets.indices) {
                    val curOff = offsets[i]
                    val px = decodeAtOffset(curOff)
                    val prev = prevPx
                    if (prev != null && i > 0) {
                        var bestScore = RealMediaDecoder.computeSceneCutConfidenceScore(prev, px, w, h)
                        var bestOff = curOff
                        val prevOff = offsets[i - 1]
                        if (sampleStride > 1L && bestScore >= 28f && curOff - prevOff > 1L) {
                            var subPrev: IntArray = prev
                            var maxStepScore = 0f
                            var maxStepOff = curOff
                            for (subOff in (prevOff + 1L)..curOff) {
                                val subPx = if (subOff == curOff) px else decodeAtOffset(subOff)
                                val stepScore = RealMediaDecoder.computeSceneCutConfidenceScore(subPrev, subPx, w, h)
                                if (stepScore > maxStepScore) {
                                    maxStepScore = stepScore
                                    maxStepOff = subOff
                                }
                                subPrev = subPx
                            }
                            bestScore = maxStepScore
                            bestOff = maxStepOff
                        }
                        offsets[i] = bestOff
                        diffs[i] = bestScore.coerceIn(0f, 100f)
                    } else {
                        diffs[i] = 0f
                    }
                    prevPx = px
                }
            } finally {
                RealMediaDecoder.endSceneCutAnalysis()
                SequentialVideoStreamDecoder.releaseStreamOwner(mediaOwnerKey)
            }
            offsets to diffs
        }
        sampledOffsets = computedOffsets
        lumaDiffs = computedScores
        isAnalyzing = false
    }

    val detectedCuts: List<Pair<Long, Float>> = remember(
        sampledOffsets,
        lumaDiffs,
        thresholdPercent,
        manualAddedOffsets,
        manualRemovedOffsets,
        spanDurationFrames
    ) {
        val map = LinkedHashMap<Long, Float>()
        val count = min(sampledOffsets.size, lumaDiffs.size)
        for (i in 1 until count) {
            val score = lumaDiffs[i]
            if (score >= thresholdPercent) {
                val relFrame = sampledOffsets[i].coerceIn(1L, (spanDurationFrames - 1L).coerceAtLeast(1L))
                if (relFrame !in manualRemovedOffsets) {
                    map[relFrame] = max(map[relFrame] ?: 0f, score)
                }
            }
        }
        manualAddedOffsets.forEach { mf ->
            val clamped = mf.coerceIn(1L, (spanDurationFrames - 1L).coerceAtLeast(1L))
            if (clamped !in map && lumaDiffs.isNotEmpty()) {
                val nearestIdx = sampledOffsets.indices.minByOrNull { abs(sampledOffsets[it] - clamped) } ?: 0
                map[clamped] = lumaDiffs[nearestIdx.coerceIn(0, lumaDiffs.lastIndex)]
            }
        }
        map.entries.sortedBy { it.key }.map { it.key to it.value }
    }

    LaunchedEffect(detectedCuts) {
        if (detectedCuts.isNotEmpty() && detectedCuts.none { it.first == inspectedOffset }) {
            inspectedOffset = detectedCuts.first().first
        }
    }

    val absInspected = (rangeStartFrame + inspectedOffset).coerceAtLeast(0L)
    val absPrev = (absInspected - 1L).coerceAtLeast(0L)
    val absNext = (absInspected + 1L).coerceAtMost((rangeEndExclusive - 1L).coerceAtLeast(0L))

    val mediaThumbPrev = RealMediaDecoder.rememberMediaThumbnailBitmap(targetMedia, absPrev, 224, 126, mediaPool = project.mediaPool)
    val mediaThumbCut = RealMediaDecoder.rememberMediaThumbnailBitmap(targetMedia, absInspected, 224, 126, mediaPool = project.mediaPool)
    val mediaThumbNext = RealMediaDecoder.rememberMediaThumbnailBitmap(targetMedia, absNext, 224, 126, mediaPool = project.mediaPool)

    var tlCompositeThumbs by remember(analysisKey) {
        mutableStateOf<Triple<ImageBitmap, ImageBitmap, ImageBitmap>?>(null)
    }
    if (isTimelineCompositeMode && activeTimeline != null) {
        LaunchedEffect(activeTimeline, absInspected) {
            val rendered = withContext(Dispatchers.Default) {
                runCatching {
                    val pw = 224
                    val ph = 126
                    val p0 = TimelineFrameCompositor.renderTimelinePixels(
                        context = context, project = project, timeline = activeTimeline,
                        frameIndex = absPrev, width = pw, height = ph,
                        customLuts = controller.customLuts, precision = DecodePrecision.FAST_SCRUB
                    )
                    val p1 = TimelineFrameCompositor.renderTimelinePixels(
                        context = context, project = project, timeline = activeTimeline,
                        frameIndex = absInspected, width = pw, height = ph,
                        customLuts = controller.customLuts, precision = DecodePrecision.FAST_SCRUB
                    )
                    val p2 = TimelineFrameCompositor.renderTimelinePixels(
                        context = context, project = project, timeline = activeTimeline,
                        frameIndex = absNext, width = pw, height = ph,
                        customLuts = controller.customLuts, precision = DecodePrecision.FAST_SCRUB
                    )
                    Triple(
                        Bitmap.createBitmap(p0, pw, ph, Bitmap.Config.ARGB_8888).asImageBitmap(),
                        Bitmap.createBitmap(p1, pw, ph, Bitmap.Config.ARGB_8888).asImageBitmap(),
                        Bitmap.createBitmap(p2, pw, ph, Bitmap.Config.ARGB_8888).asImageBitmap()
                    )
                }.getOrNull()
            }
            if (rendered != null) {
                tlCompositeThumbs = rendered
            }
        }
    }

    val thumbPrev = tlCompositeThumbs?.first ?: mediaThumbPrev
    val thumbCut = tlCompositeThumbs?.second ?: mediaThumbCut
    val thumbNext = tlCompositeThumbs?.third ?: mediaThumbNext

    fun dismissSceneCutModal() {
        controller.updateUi {
            it.copy(
                showSceneCutDetectorModal = false,
                sceneCutTargetMediaId = null
            )
        }
    }

    Dialog(
        onDismissRequest = ::dismissSceneCutModal,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(860.dp)
                .heightIn(min = 480.dp, max = 610.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val modalSubject = if (isTimelineCompositeMode) {
                    activeTimeline?.name ?: "Active Timeline"
                } else {
                    targetMedia?.name ?: "Active Clip"
                }
                Text(
                    text = "Scene Cut Detection — $modalSubject",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isAnalyzing) {
                    Text(
                        text = "Analyzing sequential frames...",
                        fontSize = 10.sp,
                        color = ResolveColors.CoralRed
                    )
                    Spacer(Modifier.width(10.dp))
                }
                IconButton(onClick = ::dismissSceneCutModal, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Scene Cut Detection",
                        tint = ResolveColors.TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Left: 3-Up Frame Comparison + Threshold Slider + Manual Add/Prune
                Column(
                    modifier = Modifier
                        .weight(1.55f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            Triple("Outgoing (N-1)", thumbPrev, absPrev),
                            Triple("Cut Frame (N)", thumbCut, absInspected),
                            Triple("Incoming (N+1)", thumbNext, absNext)
                        ).forEachIndexed { idx, (caption, bmp, dispFrame) ->
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(112.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(ResolveColors.ViewerSurround)
                                        .border(
                                            width = if (idx == 1) 1.5.dp else 1.dp,
                                            color = if (idx == 1) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                            shape = RoundedCornerShape(4.dp)
                                        )
                                ) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = caption,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(caption, fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                Text(
                                    text = TimecodeUtils.framesToTimecode(dispFrame, safeFps, startTcRef),
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextMuted
                                )
                            }
                        }
                    }

                    ResolveParameterSlider(
                        label = "Detection Threshold (%)",
                        value = thresholdPercent,
                        valueRange = 10f..90f,
                        decimals = 0,
                        defaultValue = 46f,
                        onValueChange = { thresholdPercent = it }
                    )

                    ResolveParameterSlider(
                        label = "Inspect Frame Offset (/ $spanDurationFrames)",
                        value = inspectedOffset.toFloat(),
                        valueRange = 1f..(spanDurationFrames - 1L).coerceAtLeast(2L).toFloat(),
                        decimals = 0,
                        defaultValue = (spanDurationFrames / 3L).coerceAtLeast(1L).toFloat(),
                        onValueChange = { inspectedOffset = it.roundToLong().coerceIn(1L, (spanDurationFrames - 1L).coerceAtLeast(1L)) }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isAtCut = detectedCuts.any { it.first == inspectedOffset }
                        ResolvePillButton(
                            text = "+ Add Cut at Frame",
                            enabled = !isAtCut,
                            onClick = {
                                manualRemovedOffsets = manualRemovedOffsets - inspectedOffset
                                manualAddedOffsets = manualAddedOffsets + inspectedOffset
                            }
                        )
                        ResolvePillButton(
                            text = "- Prune Selected Cut",
                            enabled = isAtCut,
                            onClick = {
                                manualAddedOffsets = manualAddedOffsets - inspectedOffset
                                manualRemovedOffsets = manualRemovedOffsets + inspectedOffset
                            }
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${detectedCuts.size} scene cut(s)",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextSecondary
                        )
                    }
                }

                // Right: Cut List + Actions (Split Clips on Timeline & Create Subclips in Media Pool)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Detected Cuts (${detectedCuts.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.TextPrimary
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(ResolveColors.GlobalBarBg, RoundedCornerShape(4.dp))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (detectedCuts.isEmpty()) {
                            Text(
                                text = "No scene cuts above threshold.",
                                fontSize = 10.sp,
                                color = ResolveColors.TextMuted,
                                modifier = Modifier.padding(6.dp)
                            )
                        } else {
                            detectedCuts.forEachIndexed { idx, (cutOffset, score) ->
                                val selected = cutOffset == inspectedOffset
                                val displayFrame = rangeStartFrame + cutOffset
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (selected) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                                        .border(
                                            width = if (selected) 1.dp else 0.dp,
                                            color = if (selected) ResolveColors.CoralRed else Color.Transparent,
                                            shape = RoundedCornerShape(3.dp)
                                        )
                                        .clickable { inspectedOffset = cutOffset }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "#${idx + 1}",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.CoralRed,
                                        modifier = Modifier.width(28.dp)
                                    )
                                    Text(
                                        text = TimecodeUtils.framesToTimecode(displayFrame, safeFps, startTcRef),
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${score.roundToInt()}%",
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    if (isTimelineCompositeMode && activeTimeline != null) {
                        ResolvePillButton(
                            text = "Split Clips (${detectedCuts.size})",
                            isPrimaryAccent = true,
                            enabled = detectedCuts.isNotEmpty(),
                            height = 28.dp,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val tlId = activeTimeline.id
                                val cutRecordFramesDesc = detectedCuts
                                    .map { rangeStartFrame + it.first }
                                    .filter { it in (rangeStartFrame + 1L) until rangeEndExclusive }
                                    .distinct()
                                    .sortedDescending()

                                if (cutRecordFramesDesc.isNotEmpty()) {
                                    controller.mutateProject(
                                        domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                        bannerMessage = "Split timeline clips at ${cutRecordFramesDesc.size} detected scene cut(s)"
                                    ) { proj ->
                                        proj.copy(
                                            timelines = proj.timelines.map { tl ->
                                                if (tl.id != tlId) tl else {
                                                    var working = tl
                                                    val explicitVideoIndices = working.tracks
                                                        .filter { it.type == TrackType.VIDEO }
                                                        .map { it.index }
                                                        .toSet()
                                                    val unlockedEnabledVideoIndices = working.tracks
                                                        .filter { it.type == TrackType.VIDEO && !it.isLocked && it.isEnabled }
                                                        .map { it.index }
                                                        .toSet()

                                                    for (cutRecordFrame in cutRecordFramesDesc) {
                                                        val intersectingIds = working.clips.filter { c ->
                                                            c.trackType == TrackType.VIDEO &&
                                                                c.enabled &&
                                                                (c.trackIndex !in explicitVideoIndices || c.trackIndex in unlockedEnabledVideoIndices) &&
                                                                cutRecordFrame in (c.recordStartFrame + 1L) until c.recordEndFrame
                                                        }.map { it.id }.toSet()

                                                        if (intersectingIds.isNotEmpty()) {
                                                            working = TimelineEditEngine.bladeSplitAtFrame(
                                                                timeline = working,
                                                                frame = cutRecordFrame,
                                                                selectedClipIds = intersectingIds,
                                                                expandLinked = state.editLinkedSelection
                                                            )
                                                        }
                                                    }
                                                    working
                                                }
                                            }
                                        )
                                    }
                                }
                                dismissSceneCutModal()
                            }
                        )
                    }

                    if (targetMedia != null && !isTimelineCompositeMode) {
                        ResolvePillButton(
                            text = "Create Subclips in Media Pool",
                            isPrimaryAccent = true,
                            enabled = detectedCuts.isNotEmpty(),
                            height = 28.dp,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val sortedOffsets = detectedCuts.map { it.first }
                                    .filter { it in 1L until spanDurationFrames }
                                    .distinct()
                                    .sorted()
                                val boundaries = listOf(0L) + sortedOffsets + listOf(spanDurationFrames)
                                val baseName = targetMedia.name.substringBeforeLast('.')
                                val targetBin = state.selectedBinId.ifBlank { "master" }
                                val createdSubclips = boundaries.zipWithNext().mapIndexedNotNull { segIdx, (segStart, segEnd) ->
                                    val dur = segEnd - segStart
                                    if (dur <= 0L) null else {
                                        val absStart = rangeStartFrame + segStart
                                        val absEnd = rangeStartFrame + segEnd
                                        MediaPoolItem(
                                            id = "subclip_${UUID.randomUUID().toString().take(8)}",
                                            binId = targetBin,
                                            name = "%s_Scene_%02d".format(Locale.US, baseName, segIdx + 1),
                                            filePathOrUri = targetMedia.filePathOrUri,
                                            type = MediaItemType.SUBCLIP,
                                            width = targetMedia.width,
                                            height = targetMedia.height,
                                            fps = safeFps,
                                            nativeFps = targetMedia.nativeFps.takeIf { it.isFinite() && it > 0.0 } ?: safeFps,
                                            durationFrames = dur,
                                            startTc = TimecodeUtils.framesToTimecode(absStart, safeFps, startTcRef),
                                            videoCodec = targetMedia.videoCodec,
                                            audioCodec = targetMedia.audioCodec,
                                            audioChannels = targetMedia.audioChannels,
                                            audioSampleRate = targetMedia.audioSampleRate,
                                            bitDepth = targetMedia.bitDepth,
                                            proceduralPatternId = targetMedia.proceduralPatternId,
                                            parentMediaId = targetMedia.parentMediaId ?: targetMedia.id,
                                            subclipInFrame = targetMedia.subclipInFrame + absStart,
                                            subclipOutFrame = targetMedia.subclipInFrame + absEnd,
                                            proxyFilePath = targetMedia.proxyFilePath,
                                            inputLutName = targetMedia.inputLutName,
                                            scene = "${segIdx + 1}"
                                        )
                                    }
                                }
                                controller.mutateProject(
                                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                    bannerMessage = "Added ${createdSubclips.size} Scene Cut Subclips to Media Pool"
                                ) { proj ->
                                    proj.copy(mediaPool = proj.mediaPool + createdSubclips)
                                }
                                controller.updateUi { st ->
                                    st.copy(
                                        showSceneCutDetectorModal = false,
                                        sceneCutTargetMediaId = null,
                                        selectedMediaPoolItemIds = createdSubclips.map { it.id }.toSet().ifEmpty { st.selectedMediaPoolItemIds },
                                        sourceViewerMediaId = createdSubclips.firstOrNull()?.id ?: st.sourceViewerMediaId,
                                        sourceViewerFrame = 0L
                                    )
                                }
                            }
                        )
                    }

                    ResolvePillButton(
                        text = "Cancel",
                        height = 26.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = ::dismissSceneCutModal
                    )
                }
            }
        }
    }
}
