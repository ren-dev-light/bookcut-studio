/**
 * BookCut Studio — Timecode/Waveform Auto-Sync Audio & Optical Scene Cut Detection Modals (`ui.media`).
 *
 * Provides `AutoSyncAudioModal` (synchronizing video and external production audio clips via SMPTE
 * Timecode or real PCM envelope cross-correlation) and `SceneCutDetectionModal` (optical frame-to-frame
 * luma-delta analysis, interactive 3-Up `N-1 / N / N+1` frame comparison, draggable magenta threshold
 * bar, manual cut add/remove/prune, and one-click subclip splitting into the Media Pool).
 *
 * 日本語:
 * BookCut Studio の音声自動同期（タイムコード／波形相関）＆シーンカット自動検出モーダル（`ui.media`）。
 * SMPTE タイムコードまたは実 PCM 音声エンベロープ相互相関によって映像と外部音声を同期する `AutoSyncAudioModal` と、
 * フレーム間輝度差分グラフ・3 画面（`N-1 / N / N+1`）比較・ドラッグ可能なマゼンタ閾値ラインを用いてカット点を検出し
 * サブクリップとしてメディアプールへ一括登録する `SceneCutDetectionModal` を提供します。
 */
package io.github.bookcut.studio.ui.media

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.media.SequentialVideoStreamDecoder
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
// AUTO SYNC AUDIO MODAL (Timecode & Real PCM Waveform Cross-Correlation)
// ============================================================================

/**
 * Modal dialog for linking video and external audio clips by SMPTE Timecode or PCM Waveform cross-correlation.
 * 日本語: タイムコード照合または実 PCM 波形相互相関を用いて映像クリップと外部音声を自動同期するモーダル。
 */
@Composable
internal fun AutoSyncAudioModal(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    controller: ResolveController,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val videoClips = remember(project.mediaPool) {
        project.mediaPool.filter { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY || it.type == MediaItemType.SUBCLIP }
    }
    val audioClips = remember(project.mediaPool) {
        project.mediaPool.filter { it.type == MediaItemType.AUDIO || (it.audioChannels > 0 && it.type == MediaItemType.VIDEO) }
    }

    var selectedVideoId by remember(videoClips, state.selectedMediaPoolItemIds) {
        mutableStateOf(
            videoClips.firstOrNull { it.id in state.selectedMediaPoolItemIds }?.id
                ?: videoClips.firstOrNull()?.id.orEmpty()
        )
    }
    var selectedAudioId by remember(audioClips, state.selectedMediaPoolItemIds) {
        mutableStateOf(
            audioClips.firstOrNull { it.id in state.selectedMediaPoolItemIds && it.id != selectedVideoId }?.id
                ?: audioClips.firstOrNull { it.type == MediaItemType.AUDIO }?.id
                ?: audioClips.firstOrNull { it.id != selectedVideoId }?.id.orEmpty()
        )
    }
    var userPickedExplicitPair by remember(state.selectedMediaPoolItemIds) { mutableStateOf(false) }
    var syncMethod by remember { mutableStateOf("Waveform") } // "Waveform" or "Timecode"
    var appendTracks by remember { mutableStateOf(true) }
    var isSyncing by remember { mutableStateOf(false) }

    val selectedVideosInPool = remember(videoClips, state.selectedMediaPoolItemIds) {
        videoClips.filter { it.id in state.selectedMediaPoolItemIds }
    }
    val selectedAudiosInPool = remember(audioClips, state.selectedMediaPoolItemIds) {
        audioClips.filter { it.id in state.selectedMediaPoolItemIds }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(480.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = ResolveColors.MeterSafeGreen, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Auto Sync Audio", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ResolveColors.TextPrimary)
            }

            // Sync Method Toggle: Sync by Waveform vs Sync by Timecode
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(ResolveColors.InputFieldBg)
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("Waveform" to "Sync based on Waveform", "Timecode" to "Sync based on Timecode").forEach { (key, label) ->
                    val sel = syncMethod == key
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(if (sel) ResolveColors.CoralRed else Color.Transparent)
                            .clickable { syncMethod = key }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }

            Text("Target Video Clip:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(4.dp))
                    .padding(4.dp)
            ) {
                itemsIndexed(videoClips, key = { i, c -> "v_${i}_${c.id}" }) { _, clip ->
                    val sel = clip.id == selectedVideoId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (sel) ResolveColors.CoralRedDim else Color.Transparent, RoundedCornerShape(3.dp))
                            .clickable {
                                selectedVideoId = clip.id
                                userPickedExplicitPair = true
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(clip.name, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f), maxLines = 1)
                        Text("TC ${clip.startTc}", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                    }
                }
            }

            Text("External Audio Clip:", fontSize = 11.sp, color = ResolveColors.TextSecondary)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(4.dp))
                    .padding(4.dp)
            ) {
                itemsIndexed(audioClips, key = { i, c -> "a_${i}_${c.id}" }) { _, clip ->
                    val sel = clip.id == selectedAudioId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (sel) ResolveColors.CoralRedDim else Color.Transparent, RoundedCornerShape(3.dp))
                            .clickable {
                                selectedAudioId = clip.id
                                userPickedExplicitPair = true
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(clip.name, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f), maxLines = 1)
                        Text("TC ${clip.startTc} • ${clip.audioChannels}ch", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted)
                    }
                }
            }

            // Track Handling Mode: Replace Tracks vs Append Tracks (4-mode combination with Waveform/Timecode)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { appendTracks = !appendTracks }
            ) {
                Checkbox(
                    checked = appendTracks,
                    onCheckedChange = { appendTracks = it },
                    modifier = Modifier.size(18.dp),
                    colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (appendTracks) {
                        "Append Tracks (retain camera scratch audio)"
                    } else {
                        "Append Tracks (unchecked = Replace camera audio tracks)"
                    },
                    fontSize = 11.sp,
                    color = ResolveColors.TextSecondary
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ResolvePillButton(text = "Cancel", enabled = !isSyncing, onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                ResolvePillButton(
                    text = if (isSyncing) "Analyzing PCM..." else "Sync Audio",
                    isPrimaryAccent = true,
                    enabled = !isSyncing && selectedVideoId.isNotBlank() && selectedAudioId.isNotBlank(),
                    onClick = {
                        if (selectedVideosInPool.size > 1 && selectedAudiosInPool.isNotEmpty() && !userPickedExplicitPair) {
                            ResolveEditorialActions.autoSyncSelectedMediaAudio(
                                state = state,
                                controller = controller,
                                byWaveform = syncMethod == "Waveform",
                                appendTracks = appendTracks,
                                context = context
                            )
                            onDismiss()
                            return@ResolvePillButton
                        }

                        val vClip = project.mediaPool.firstOrNull { it.id == selectedVideoId } ?: return@ResolvePillButton
                        val aClip = project.mediaPool.firstOrNull { it.id == selectedAudioId } ?: return@ResolvePillButton
                        isSyncing = true
                        coroutineScope.launch {
                            val fps = vClip.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                            val offsetFrames = withContext(Dispatchers.Default) {
                                if (syncMethod == "Waveform") {
                                    RealMediaDecoder.computeWaveformSyncOffsetFrames(
                                        context = context,
                                        videoItem = vClip,
                                        audioItem = aClip,
                                        fps = fps,
                                        mediaPool = project.mediaPool
                                    )
                                } else {
                                    val aFps = aClip.fps.takeIf { it.isFinite() && it > 0.0 } ?: fps
                                    val vTcF = TimecodeUtils.parseTimecodeToFrames(vClip.startTc, fps)
                                    val aTcF = TimecodeUtils.parseTimecodeToFrames(aClip.startTc, aFps)
                                    vTcF - aTcF
                                }
                            }
                            val trackModeLabel = if (appendTracks) "Append Tracks" else "Replace Tracks"
                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Synced '${vClip.name}' with '${aClip.name}' by $syncMethod ($trackModeLabel, offset ${offsetFrames}f)"
                            ) { proj ->
                                proj.copy(
                                    mediaPool = proj.mediaPool.map { item ->
                                        if (item.id != vClip.id) item else {
                                            val upgradedType = if (item.type == MediaItemType.VIDEO_ONLY) {
                                                MediaItemType.VIDEO
                                            } else {
                                                item.type
                                            }
                                            val mergedCh = if (appendTracks) {
                                                (item.audioChannels + aClip.audioChannels.coerceAtLeast(2)).coerceAtMost(16)
                                            } else {
                                                aClip.audioChannels.coerceAtLeast(2)
                                            }
                                            item.copy(
                                                type = upgradedType,
                                                syncedAudioMediaId = aClip.id,
                                                syncedAudioOffsetFrames = offsetFrames,
                                                syncedAudioAppendTracks = appendTracks,
                                                audioChannels = mergedCh,
                                                audioCodec = aClip.audioCodec.ifBlank { item.audioCodec.ifBlank { "PCM" } },
                                                audioSampleRate = aClip.audioSampleRate.coerceAtLeast(48_000)
                                            )
                                        }
                                    }
                                )
                            }
                            isSyncing = false
                            onDismiss()
                        }
                    }
                )
            }
        }
    }
}

// ============================================================================
// SCENE CUT DETECTION MODAL (`state.showSceneCutDetectorModal`)
// ============================================================================

/**
 * Optical Scene Cut Detector modal with luma-difference graph, draggable threshold line, 3-Up viewer, and subclip split.
 * 日本語: フレーム間輝度差分グラフ・マゼンタ閾値バー・前後 3 画面比較・サブクリップ一括分割を備えたシーンカット検出モーダル。
 */
@Composable
fun SceneCutDetectionModal(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val context = LocalContext.current
    val project = state.activeProject
    val targetMedia = remember(project.mediaPool, state.sceneCutTargetMediaId, state.sourceViewerMediaId) {
        project.mediaPool.firstOrNull { it.id == state.sceneCutTargetMediaId }
            ?: project.mediaPool.firstOrNull { it.id == state.sourceViewerMediaId }
            ?: project.mediaPool.firstOrNull { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY }
            ?: project.mediaPool.firstOrNull()
    }

    if (targetMedia == null) {
        LaunchedEffect(Unit) {
            controller.updateUi { it.copy(showSceneCutDetectorModal = false) }
        }
        return
    }

    val totalFrames = targetMedia.durationFrames.coerceAtLeast(2L)
    val safeFps = targetMedia.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val sampleStride = max(1L, totalFrames / 360L)
    val initialBins = remember(targetMedia.id, totalFrames, sampleStride) {
        val frames = ArrayList<Long>(362)
        var f = 0L
        while (f < totalFrames) {
            frames.add(f)
            f += sampleStride
        }
        if (frames.isEmpty() || frames.last() != totalFrames - 1L) {
            frames.add(totalFrames - 1L)
        }
        frames.toLongArray()
    }

    var sampledFrames by remember(targetMedia.id, totalFrames) { mutableStateOf(initialBins) }
    var lumaDiffs by remember(targetMedia.id, totalFrames) { mutableStateOf(FloatArray(initialBins.size) { 0f }) }
    var isAnalyzing by remember(targetMedia.id, totalFrames) { mutableStateOf(true) }
    var thresholdPercent by remember { mutableFloatStateOf(46f) }
    var manualAddedFrames by remember(targetMedia.id) { mutableStateOf(setOf<Long>()) }
    var manualRemovedFrames by remember(targetMedia.id) { mutableStateOf(setOf<Long>()) }
    var inspectedFrame by remember(targetMedia.id) { mutableLongStateOf((totalFrames / 3L).coerceIn(0L, (totalFrames - 1L).coerceAtLeast(0L))) }

    DisposableEffect(targetMedia.id) {
        onDispose {
            SequentialVideoStreamDecoder.releaseStreamOwner("scenecut_${targetMedia.id}")
        }
    }

    // Sequentially decode frames at 160x90 via PLAYBACK_STREAM and score 16-bin RGB histogram L1 + 4x4 grid luma delta
    LaunchedEffect(targetMedia.id, totalFrames) {
        isAnalyzing = true
        val ownerKey = "scenecut_${targetMedia.id}"
        val (computedFrames, computedScores) = withContext(Dispatchers.Default) {
            val w = 160
            val h = 90
            val frameIndices = initialBins.copyOf()
            val diffs = FloatArray(frameIndices.size)
            try {
                var prevPx: IntArray? = null
                for (i in frameIndices.indices) {
                    val fIdx = frameIndices[i]
                    val px = RealMediaDecoder.decodeFramePixels(
                        context = context,
                        item = targetMedia,
                        frameIndex = fIdx,
                        width = w,
                        height = h,
                        precision = DecodePrecision.PLAYBACK_STREAM,
                        mediaPool = project.mediaPool,
                        streamOwnerKey = ownerKey
                    )
                    val prev = prevPx
                    if (prev != null && i > 0) {
                        var bestScore = RealMediaDecoder.computeSceneCutConfidenceScore(prev, px, w, h)
                        var bestFrame = fIdx
                        val prevF = frameIndices[i - 1]
                        if (sampleStride > 1L && bestScore >= 28f && fIdx - prevF > 1L) {
                            var subPrev: IntArray = prev
                            var maxStepScore = 0f
                            var maxStepFrame = fIdx
                            for (subF in (prevF + 1L)..fIdx) {
                                val subPx = if (subF == fIdx) px else RealMediaDecoder.decodeFramePixels(
                                    context = context,
                                    item = targetMedia,
                                    frameIndex = subF,
                                    width = w,
                                    height = h,
                                    precision = DecodePrecision.PLAYBACK_STREAM,
                                    mediaPool = project.mediaPool,
                                    streamOwnerKey = ownerKey
                                )
                                val stepScore = RealMediaDecoder.computeSceneCutConfidenceScore(subPrev, subPx, w, h)
                                if (stepScore > maxStepScore) {
                                    maxStepScore = stepScore
                                    maxStepFrame = subF
                                }
                                subPrev = subPx
                            }
                            bestScore = maxStepScore
                            bestFrame = maxStepFrame
                        }
                        frameIndices[i] = bestFrame
                        diffs[i] = bestScore.coerceIn(0f, 100f)
                    } else {
                        diffs[i] = 0f
                    }
                    prevPx = px
                }
            } finally {
                SequentialVideoStreamDecoder.releaseStreamOwner(ownerKey)
            }
            frameIndices to diffs
        }
        sampledFrames = computedFrames
        lumaDiffs = computedScores
        isAnalyzing = false
    }

    // Auto-populated detected cut frames based on threshold + manual overrides (zero fake cuts!)
    val detectedCuts: List<Pair<Long, Float>> = remember(sampledFrames, lumaDiffs, thresholdPercent, manualAddedFrames, manualRemovedFrames, totalFrames) {
        val map = LinkedHashMap<Long, Float>()
        val count = min(sampledFrames.size, lumaDiffs.size)
        for (i in 1 until count) {
            val score = lumaDiffs[i]
            if (score >= thresholdPercent) {
                val frame = sampledFrames[i].coerceIn(1L, (totalFrames - 1L).coerceAtLeast(1L))
                if (frame !in manualRemovedFrames) {
                    map[frame] = max(map[frame] ?: 0f, score)
                }
            }
        }
        manualAddedFrames.forEach { mf ->
            val clamped = mf.coerceIn(1L, (totalFrames - 1L).coerceAtLeast(1L))
            if (clamped !in map && lumaDiffs.isNotEmpty()) {
                val nearestIdx = sampledFrames.indices.minByOrNull { abs(sampledFrames[it] - clamped) } ?: 0
                map[clamped] = lumaDiffs[nearestIdx.coerceIn(0, lumaDiffs.lastIndex)]
            }
        }
        map.entries.sortedBy { it.key }.map { it.key to it.value }
    }

    LaunchedEffect(detectedCuts) {
        if (detectedCuts.isNotEmpty() && detectedCuts.none { it.first == inspectedFrame }) {
            inspectedFrame = detectedCuts.first().first
        }
    }

    val prevFrame = (inspectedFrame - 1L).coerceAtLeast(0L)
    val nextFrame = (inspectedFrame + 1L).coerceAtMost((totalFrames - 1L).coerceAtLeast(0L))

    val thumbPrev = RealMediaDecoder.rememberMediaThumbnailBitmap(targetMedia, prevFrame, 256, 144, mediaPool = project.mediaPool)
    val thumbCut = RealMediaDecoder.rememberMediaThumbnailBitmap(targetMedia, inspectedFrame, 256, 144, mediaPool = project.mediaPool)
    val thumbNext = RealMediaDecoder.rememberMediaThumbnailBitmap(targetMedia, nextFrame, 256, 144, mediaPool = project.mediaPool)

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showSceneCutDetectorModal = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(920.dp)
                .height(620.dp)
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
                Icon(Icons.Default.ContentCut, contentDescription = null, tint = Color(0xFFE040FB), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Detect Scene Cuts — ${targetMedia.name}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (isAnalyzing) {
                    Text("Sampling frames...", fontSize = 10.sp, color = Color(0xFFE040FB))
                    Spacer(Modifier.width(10.dp))
                }
                IconButton(
                    onClick = { controller.updateUi { it.copy(showSceneCutDetectorModal = false) } },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = ResolveColors.TextSecondary, modifier = Modifier.size(16.dp))
                }
            }
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Left/Center: 3-Up Frame Comparison + Luma Difference Graph with Draggable Magenta Threshold Line
                Column(
                    modifier = Modifier
                        .weight(0.70f)
                        .fillMaxHeight()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 3-Up Frame Comparison: [Frame N-1] | [Cut Frame N] | [Frame N+1]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            Triple("Outgoing Frame (N-1)", prevFrame, thumbPrev),
                            Triple("Cut Frame (N)", inspectedFrame, thumbCut),
                            Triple("Next Frame (N+1)", nextFrame, thumbNext)
                        ).forEachIndexed { idx, (title, fNum, bmp) ->
                            val isCutCenter = idx == 1
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black)
                                    .border(
                                        width = if (isCutCenter) 1.5.dp else 0.5.dp,
                                        color = if (isCutCenter) Color(0xFFE040FB) else ResolveColors.SubtleBorder,
                                        shape = RoundedCornerShape(4.dp)
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(22.dp)
                                        .background(ResolveColors.SubToolbarBg)
                                        .padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = title,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isCutCenter) Color(0xFFE040FB) else ResolveColors.TextSecondary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = TimecodeUtils.framesToTimecode(fNum, safeFps, targetMedia.startTc),
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextPrimary
                                    )
                                }
                                Image(
                                    bitmap = bmp,
                                    contentDescription = title,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.weight(1f).fillMaxWidth()
                                )
                            }
                        }
                    }

                    // Interactive Luma-Difference Graph + Draggable Horizontal Magenta Threshold Line
                    val latestThreshold by rememberUpdatedState(thresholdPercent)
                    val latestTotalFrames by rememberUpdatedState(totalFrames)

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF141518))
                            .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Frame-to-Frame Luma Difference Graph",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Magenta Threshold: ${"%.1f".format(Locale.US, thresholdPercent)}% (drag horizontal line)",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFE040FB)
                            )
                        }
                        Spacer(Modifier.height(6.dp))

                        Canvas(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val threshY = h * (1f - (latestThreshold / 100f).coerceIn(0.05f, 0.95f))
                                        val draggingThreshold = abs(down.position.y - threshY) <= 18.dp.toPx()

                                        fun applyPointer(pos: Offset) {
                                            if (draggingThreshold) {
                                                val pct = ((1f - (pos.y / h)) * 100f).coerceIn(5f, 95f)
                                                thresholdPercent = pct
                                                manualRemovedFrames = emptySet()
                                            } else {
                                                val frac = (pos.x / w).coerceIn(0f, 1f)
                                                inspectedFrame = (frac * (latestTotalFrames - 1L).coerceAtLeast(1L)).roundToLong()
                                                    .coerceIn(1L, (latestTotalFrames - 1L).coerceAtLeast(1L))
                                            }
                                        }

                                        applyPointer(down.position)
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                            if (!ch.pressed) break
                                            ch.consume()
                                            applyPointer(ch.position)
                                        }
                                    }
                                }
                        ) {
                            if (size.width <= 8f || size.height <= 8f) return@Canvas
                            val bins = lumaDiffs.size.coerceAtLeast(1)
                            val barStep = size.width / bins

                            // Grid lines
                            for (g in listOf(0.25f, 0.50f, 0.75f)) {
                                val gy = size.height * g
                                drawLine(Color(0x22FFFFFF), Offset(0f, gy), Offset(size.width, gy), 1f)
                            }

                            // Luma Difference vertical bars
                            for (i in lumaDiffs.indices) {
                                val diffVal = lumaDiffs[i].coerceIn(0f, 100f)
                                val barH = (diffVal / 100f) * size.height
                                val x = i * barStep + barStep * 0.5f
                                val above = diffVal >= thresholdPercent
                                drawLine(
                                    color = if (above) Color(0xFFE040FB) else ResolveColors.MeterSafeGreen.copy(alpha = 0.72f),
                                    start = Offset(x, size.height),
                                    end = Offset(x, size.height - barH),
                                    strokeWidth = max(2f, barStep * 0.62f)
                                )
                            }

                            // Playhead vertical line
                            val playX = (inspectedFrame.toFloat() / (totalFrames - 1L).coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f) * size.width
                            drawLine(Color.White, Offset(playX, 0f), Offset(playX, size.height), 2f)

                            // Draggable Horizontal Magenta Threshold Line
                            val threshY = size.height * (1f - (thresholdPercent / 100f).coerceIn(0.05f, 0.95f))
                            drawLine(
                                color = Color(0xFFE040FB),
                                start = Offset(0f, threshY),
                                end = Offset(size.width, threshY),
                                strokeWidth = 2.5.dp.toPx()
                            )
                            drawCircle(
                                color = Color(0xFFE040FB),
                                radius = 5.dp.toPx(),
                                center = Offset(12.dp.toPx(), threshY)
                            )
                            drawCircle(
                                color = Color(0xFFE040FB),
                                radius = 5.dp.toPx(),
                                center = Offset(size.width - 12.dp.toPx(), threshY)
                            )
                        }
                    }

                    // Cut Transport & Manual Edit Strip (`+ Add Cut`, `Remove`, `Prune`)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ResolvePillButton(
                            text = "◀ Prev Cut",
                            height = 24.dp,
                            onClick = {
                                val prev = detectedCuts.lastOrNull { it.first < inspectedFrame }?.first
                                if (prev != null) inspectedFrame = prev
                            }
                        )
                        ResolvePillButton(
                            text = "Next Cut ▶",
                            height = 24.dp,
                            onClick = {
                                val nxt = detectedCuts.firstOrNull { it.first > inspectedFrame }?.first
                                if (nxt != null) inspectedFrame = nxt
                            }
                        )
                        Spacer(Modifier.weight(1f))
                        ResolvePillButton(
                            text = "+ Add Cut",
                            height = 24.dp,
                            onClick = {
                                manualRemovedFrames = manualRemovedFrames - inspectedFrame
                                manualAddedFrames = manualAddedFrames + inspectedFrame
                            }
                        )
                        ResolvePillButton(
                            text = "- Remove",
                            height = 24.dp,
                            onClick = {
                                manualAddedFrames = manualAddedFrames - inspectedFrame
                                manualRemovedFrames = manualRemovedFrames + inspectedFrame
                            }
                        )
                        ResolvePillButton(
                            text = "Prune",
                            height = 24.dp,
                            onClick = {
                                // Prune removes manual cuts whose cut-confidence score falls below the current Magenta Threshold
                                manualAddedFrames = manualAddedFrames.filter { mf ->
                                    if (lumaDiffs.isEmpty() || sampledFrames.isEmpty()) false
                                    else {
                                        val nearestIdx = sampledFrames.indices.minByOrNull { abs(sampledFrames[it] - mf) } ?: 0
                                        lumaDiffs[nearestIdx.coerceIn(0, lumaDiffs.lastIndex)] >= thresholdPercent
                                    }
                                }.toSet()
                            }
                        )
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // Right Sidebar: Cut List + [Split and Add to Media Pool]
                Column(
                    modifier = Modifier
                        .weight(0.30f)
                        .fillMaxHeight()
                        .background(Color(0xFF1A1B1E))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Detected Cuts (${detectedCuts.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.TextPrimary
                    )
                    Text(
                        text = "Will create ${detectedCuts.size + 1} Subclips in Media Pool",
                        fontSize = 10.sp,
                        color = ResolveColors.TextMuted
                    )

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(ResolveColors.PanelBodyBg, RoundedCornerShape(4.dp))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(detectedCuts, key = { i, p -> "${i}_${p.first}" }) { idx, (cutF, score) ->
                            val selected = cutF == inspectedFrame
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (selected) Color(0x33E040FB) else ResolveColors.SubToolbarBg)
                                    .clickable { inspectedFrame = cutF }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "#${idx + 1}",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFE040FB),
                                    modifier = Modifier.width(28.dp)
                                )
                                Text(
                                    text = TimecodeUtils.framesToTimecode(cutF, safeFps, targetMedia.startTc),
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

                    ResolvePillButton(
                        text = "Split and Add to Media Pool",
                        isPrimaryAccent = true,
                        height = 28.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val sortedCutFrames = detectedCuts.map { it.first }
                                .filter { it in 1L until totalFrames }
                                .distinct()
                                .sorted()
                            val boundaries = listOf(0L) + sortedCutFrames + listOf(totalFrames)
                            val baseName = targetMedia.name.substringBeforeLast('.')
                            val targetBin = SourceTapeHelper.writableTargetBinId(state.selectedBinId, project.bins)
                            val createdSubclips = boundaries.zipWithNext().mapIndexedNotNull { segIdx, (segStart, segEnd) ->
                                val dur = segEnd - segStart
                                if (dur <= 0L) null else {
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
                                        startTc = TimecodeUtils.framesToTimecode(segStart, safeFps, targetMedia.startTc),
                                        videoCodec = targetMedia.videoCodec,
                                        audioCodec = targetMedia.audioCodec,
                                        audioChannels = targetMedia.audioChannels,
                                        audioSampleRate = targetMedia.audioSampleRate,
                                        bitDepth = targetMedia.bitDepth,
                                        proceduralPatternId = targetMedia.proceduralPatternId,
                                        parentMediaId = targetMedia.parentMediaId ?: targetMedia.id,
                                        subclipInFrame = targetMedia.subclipInFrame + segStart,
                                        subclipOutFrame = targetMedia.subclipInFrame + segEnd,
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
                                    selectedMediaPoolItemIds = createdSubclips.map { it.id }.toSet().ifEmpty { st.selectedMediaPoolItemIds },
                                    sourceViewerMediaId = createdSubclips.firstOrNull()?.id ?: st.sourceViewerMediaId,
                                    sourceViewerFrame = 0L
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}
