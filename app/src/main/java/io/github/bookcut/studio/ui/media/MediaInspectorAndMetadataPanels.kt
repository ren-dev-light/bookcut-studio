/**
 * BookCut Studio — 16-Channel Embedded Audio Meters, Media Inspector & Metadata Editor (`ui.media`).
 *
 * Renders the upper-right panels of the Media Page: real-time 16-channel embedded source audio peak
 * meters & scrubbable waveform preview (`MediaEmbeddedAudioPanel`), technical clip summary & quick
 * transform/audio inspector (`MediaClipInspectorPanel`), and grouped production metadata editor
 * (`MediaMetadataPanel` covering Shot & Scene, Camera, Audio, Keywords, Good Take, and Clip Details).
 *
 * 日本語:
 * BookCut Studio の 16ch エンベデッド音声メーター・メディアインスペクタ・メタデータ編集パネル（`ui.media`）。
 * 16 チャンネル対応のソース音声ピークメーター＆波形プレビュー、クリップ仕様サマリー＆クイックインスペクタ、
 * およびグループ別メタデータ編集パネル（ショット＆シーン、カメラ、オーディオ、キーワード、グッドテイク等）を描画します。
 */
package io.github.bookcut.studio.ui.media

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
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
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import java.io.File
import java.util.Locale
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ============================================================================
// UPPER-RIGHT: 16-CHANNEL EMBEDDED AUDIO METERS & WAVEFORM (`pointerInput(Unit)`)
// ============================================================================

/**
 * Live 16-channel embedded audio meter bridge and scrubbable source waveform panel on the Media Page.
 * 日本語: 16 チャンネル対応のソース音声ピークメーターおよびスクラブ対応波形プレビューパネル。
 */
@Composable
internal fun MediaEmbeddedAudioPanel(
    isPlaying: Boolean,
    frameIndex: Long,
    liveLeftDb: Float,
    liveRightDb: Float,
    sourceMedia: MediaPoolItem?,
    onScrubToFrame: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var subTab by remember { mutableStateOf("Meters") }
    val activeChannels = if (sourceMedia == null ||
        sourceMedia.type == MediaItemType.STILL_IMAGE ||
        sourceMedia.type == MediaItemType.RAW_PHOTO ||
        sourceMedia.type == MediaItemType.PHOTO_ALBUM
    ) {
        0
    } else {
        sourceMedia.audioChannels.coerceIn(0, 16)
    }

    val waveformEnvelope = AudioWaveformCache.rememberClipWaveform(sourceMedia)

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        ResolvePanelHeader(title = "Embedded Audio")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .background(ResolveColors.PanelHeaderBg),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("Meters", "Waveform").forEach { tab ->
                val active = subTab == tab
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(76.dp)
                        .fillMaxHeight()
                        .clickable { subTab = tab },
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = tab,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(if (active) ResolveColors.CoralRed else Color.Transparent)
                    )
                }
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        val maxF = (sourceMedia?.durationFrames ?: 120L).coerceAtLeast(1L)
        val normPos = (frameIndex.toFloat() / maxF.toFloat()).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

        val mutedChannels = sourceMedia?.mutedAudioChannels?.toSet().orEmpty()
        val allActiveChannelsMuted = activeChannels > 0 && (1..activeChannels).all { it in mutedChannels }

        if (subTab == "Meters") {
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (size.width <= 8f || size.height <= 24f) return@Canvas
                val totalCols = 17
                val colW = size.width / totalCols
                val meterTop = 16f
                val meterBottom = size.height - 6f
                val meterH = (meterBottom - meterTop).coerceAtLeast(10f)

                val safeL = liveLeftDb.takeIf { it.isFinite() } ?: -60f
                val safeR = liveRightDb.takeIf { it.isFinite() } ?: -60f

                val envDb = if (!isPlaying && safeL <= -59.5f && waveformEnvelope != null && waveformEnvelope.peaks.isNotEmpty()) {
                    val idx = (normPos * waveformEnvelope.peaks.lastIndex).roundToInt().coerceIn(0, waveformEnvelope.peaks.lastIndex)
                    val pk = waveformEnvelope.peaks[idx].coerceIn(0f, 1f)
                    if (pk > 0.001f) (20.0 * log10(pk.toDouble())).toFloat().coerceIn(-60f, 0f) else -60f
                } else -60f

                val rawLeftDb = max(safeL, envDb)
                val rawRightDb = max(safeR, envDb)
                var maxUnmutedDb = -60f

                for (ch in 1..16) {
                    val x = (ch - 0.5f) * colW
                    val barW = (colW * 0.48f).coerceAtLeast(4f)
                    drawRect(
                        color = Color(0xFF16171A),
                        topLeft = Offset(x - barW * 0.5f, meterTop),
                        size = Size(barW, meterH)
                    )
                    if (ch <= activeChannels && ch !in mutedChannels) {
                        val chDb = if (ch % 2 == 1) rawLeftDb else rawRightDb
                        if (chDb > maxUnmutedDb) maxUnmutedDb = chDb
                        val levelNorm = ((chDb.coerceIn(-60f, 0f) + 60f) / 60f).coerceIn(0f, 1f)
                        val fillH = (meterH * levelNorm).coerceIn(0f, meterH)
                        if (fillH > 0.5f) {
                            val barColor = when {
                                chDb > -3f -> ResolveColors.MeterClipRed
                                chDb > -10f -> ResolveColors.MeterWarnYellow
                                else -> ResolveColors.MeterSafeGreen
                            }
                            drawRect(
                                color = barColor,
                                topLeft = Offset(x - barW * 0.5f, meterBottom - fillH),
                                size = Size(barW, fillH)
                            )
                        }
                    }
                }
                val monX = 16.5f * colW
                drawRect(
                    color = Color(0xFF16171A),
                    topLeft = Offset(monX - 5f, meterTop),
                    size = Size(10f, meterH)
                )
                if (activeChannels > 0 && !allActiveChannelsMuted) {
                    val monDb = maxUnmutedDb
                    val monNorm = ((monDb.coerceIn(-60f, 0f) + 60f) / 60f).coerceIn(0f, 1f)
                    val monFill = (meterH * monNorm).coerceIn(0f, meterH)
                    if (monFill > 0.5f) {
                        drawRect(
                            color = if (monDb > -3f) ResolveColors.MeterClipRed else ResolveColors.MeterSafeGreen,
                            topLeft = Offset(monX - 5f, meterBottom - monFill),
                            size = Size(10f, monFill)
                        )
                    }
                }
            }
        } else {
            val latestMaxF by rememberUpdatedState(maxF)
            val latestOnScrub by rememberUpdatedState(onScrubToFrame)
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF191A1E))
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            fun seekAt(x: Float) {
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val f = ((x / w).coerceIn(0f, 1f) * (latestMaxF - 1L).coerceAtLeast(0L)).roundToLong()
                                latestOnScrub(f)
                            }
                            seekAt(down.position.x)
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                                if (!ch.pressed) break
                                ch.consume()
                                seekAt(ch.position.x)
                            }
                        }
                    }
                    .padding(12.dp)
            ) {
                if (size.width <= 8f || size.height <= 8f) return@Canvas
                val midY = size.height * 0.5f
                drawLine(ResolveColors.SubtleBorder, Offset(0f, midY), Offset(size.width, midY), 1f)

                val samples = 112
                val stepX = size.width / samples
                val peaks = waveformEnvelope?.peaks
                for (i in 0 until samples) {
                    val ampFrac = if (activeChannels > 0 && !allActiveChannelsMuted && peaks != null && peaks.isNotEmpty()) {
                        val idx = ((i.toFloat() / (samples - 1).coerceAtLeast(1)) * peaks.lastIndex)
                            .roundToInt()
                            .coerceIn(0, peaks.lastIndex)
                        peaks[idx].coerceIn(0.02f, 1f)
                    } else 0.02f
                    val amp = ampFrac * (size.height * 0.44f)
                    val x = i * stepX + stepX * 0.5f
                    drawLine(
                        color = if (activeChannels > 0 && !allActiveChannelsMuted) ResolveColors.AudioWaveform else ResolveColors.SubtleBorder,
                        start = Offset(x, midY - amp),
                        end = Offset(x, midY + amp),
                        strokeWidth = max(1.5f, stepX * 0.65f)
                    )
                }

                sourceMedia?.markInFrame?.let { inF ->
                    val inX = (inF.toFloat() / maxF.toFloat()).coerceIn(0f, 1f) * size.width
                    drawLine(ResolveColors.CoralRed.copy(alpha = 0.7f), Offset(inX, 0f), Offset(inX, size.height), 1f)
                }
                sourceMedia?.markOutFrame?.let { outF ->
                    val outX = (outF.toFloat() / maxF.toFloat()).coerceIn(0f, 1f) * size.width
                    drawLine(ResolveColors.CoralRed.copy(alpha = 0.7f), Offset(outX, 0f), Offset(outX, size.height), 1f)
                }

                val playX = normPos * size.width
                drawLine(ResolveColors.CoralRed, Offset(playX, 0f), Offset(playX, size.height), 2f)
            }
        }
    }
}

// ============================================================================
// UPPER-RIGHT: LIVE 6-TAB MEDIA INSPECTOR (`state.mediaShowInspector == true`)
// ============================================================================

/**
 * Technical clip properties summary and quick video/audio parameter inspector on the Media Page.
 * 日本語: 選択メディアの技術仕様確認および映像・音声基本パラメータを編集するメディアクリップインスペクタ。
 */
@Composable
internal fun MediaClipInspectorPanel(
    state: ResolveWorkspaceState,
    sourceMedia: MediaPoolItem?,
    project: ResolveProject,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableStateOf("Video") }
    val tabs = listOf("Video", "Audio", "Effects", "Transition", "Image", "File")

    fun mutateActiveMedia(label: String? = null, mutator: (MediaPoolItem) -> MediaPoolItem) {
        val target = sourceMedia ?: return
        val inProjectPool = project.mediaPool.any { it.id == target.id }
        if (inProjectPool) {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, label) { proj ->
                proj.copy(mediaPool = proj.mediaPool.map { if (it.id == target.id) mutator(it) else it })
            }
        }
        if (state.powerBinItems.any { it.id == target.id }) {
            controller.updateUi { st ->
                st.copy(
                    powerBinItems = st.powerBinItems.map { if (it.id == target.id) mutator(it) else it },
                    statusBannerMessage = if (!inProjectPool && label != null) label else st.statusBannerMessage
                )
            }
        }
    }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        ResolvePanelHeader(title = "Inspector", subtitle = sourceMedia?.name ?: "No Selection")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.PanelHeaderBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { tab ->
                val selected = activeTab == tab
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { activeTab = tab }
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = tab,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextMuted
                    )
                    if (selected) {
                        Box(Modifier.width(24.dp).height(2.dp).background(ResolveColors.CoralRed))
                    }
                }
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        if (sourceMedia == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Select a Media Pool clip to inspect", fontSize = 11.sp, color = ResolveColors.TextMuted)
            }
            return
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            when (activeTab) {
                "Video" -> {
                    val tf = sourceMedia.sourceTransform
                    val cr = sourceMedia.sourceCropping
                    ResolveInspectorSection(
                        title = "Transform",
                        enabled = tf.enabled,
                        onToggleEnabled = { en -> mutateActiveMedia { it.copy(sourceTransform = tf.copy(enabled = en)) } },
                        onReset = { mutateActiveMedia("Reset Source Transform") { it.copy(sourceTransform = PhotoSourceTransform()) } }
                    ) {
                        ResolveParameterSlider("Zoom X", tf.zoomX, 0.1f..8.0f, { v ->
                            mutateActiveMedia { it.copy(sourceTransform = tf.copy(zoomX = v, zoomY = if (tf.zoomGang) v else tf.zoomY)) }
                        }, 1.0f, decimals = 3)
                        ResolveParameterSlider("Zoom Y", tf.zoomY, 0.1f..8.0f, { v ->
                            mutateActiveMedia { it.copy(sourceTransform = tf.copy(zoomY = v, zoomX = if (tf.zoomGang) v else tf.zoomX)) }
                        }, 1.0f, decimals = 3)
                        ResolveParameterSlider("Position X", tf.panX, -1920f..1920f, { v ->
                            mutateActiveMedia { it.copy(sourceTransform = tf.copy(panX = v)) }
                        }, 0f, decimals = 1)
                        ResolveParameterSlider("Position Y", tf.tiltY, -1080f..1080f, { v ->
                            mutateActiveMedia { it.copy(sourceTransform = tf.copy(tiltY = v)) }
                        }, 0f, decimals = 1)
                        ResolveParameterSlider("Rotation Angle", tf.rotationAngle, -180f..180f, { v ->
                            mutateActiveMedia { it.copy(sourceTransform = tf.copy(rotationAngle = v)) }
                        }, 0f, decimals = 2)
                        ResolveParameterSlider("Pitch", tf.pitch, -90f..90f, { v ->
                            mutateActiveMedia { it.copy(sourceTransform = tf.copy(pitch = v)) }
                        }, 0f, decimals = 2)
                        ResolveParameterSlider("Yaw", tf.yaw, -90f..90f, { v ->
                            mutateActiveMedia { it.copy(sourceTransform = tf.copy(yaw = v)) }
                        }, 0f, decimals = 2)
                    }
                    ResolveInspectorSection(
                        title = "Cropping",
                        enabled = cr.enabled,
                        onToggleEnabled = { en -> mutateActiveMedia { it.copy(sourceCropping = cr.copy(enabled = en)) } },
                        onReset = { mutateActiveMedia("Reset Source Cropping") { it.copy(sourceCropping = PhotoSourceCropping()) } }
                    ) {
                        ResolveParameterSlider("Crop Left", cr.cropLeft, 0f..960f, { v ->
                            mutateActiveMedia { it.copy(sourceCropping = cr.copy(cropLeft = v)) }
                        }, 0f, decimals = 1)
                        ResolveParameterSlider("Crop Right", cr.cropRight, 0f..960f, { v ->
                            mutateActiveMedia { it.copy(sourceCropping = cr.copy(cropRight = v)) }
                        }, 0f, decimals = 1)
                        ResolveParameterSlider("Crop Top", cr.cropTop, 0f..540f, { v ->
                            mutateActiveMedia { it.copy(sourceCropping = cr.copy(cropTop = v)) }
                        }, 0f, decimals = 1)
                        ResolveParameterSlider("Crop Bottom", cr.cropBottom, 0f..540f, { v ->
                            mutateActiveMedia { it.copy(sourceCropping = cr.copy(cropBottom = v)) }
                        }, 0f, decimals = 1)
                        ResolveParameterSlider("Softness", cr.cropSoftness, 0f..100f, { v ->
                            mutateActiveMedia { it.copy(sourceCropping = cr.copy(cropSoftness = v)) }
                        }, 0f, decimals = 1)
                    }
                    ResolveInspectorSection(title = "Super Scale & Deinterlace") {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("None", "2x", "2x Enhanced", "4x").forEach { mode ->
                                ResolvePillButton(
                                    text = mode,
                                    isPrimaryAccent = sourceMedia.superScaleMode == mode,
                                    height = 20.dp,
                                    onClick = { mutateActiveMedia("Super Scale: $mode") { it.copy(superScaleMode = mode) } }
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable {
                                mutateActiveMedia { it.copy(enableDeinterlacing = !sourceMedia.enableDeinterlacing) }
                            }
                        ) {
                            Checkbox(
                                checked = sourceMedia.enableDeinterlacing,
                                onCheckedChange = { ch -> mutateActiveMedia { it.copy(enableDeinterlacing = ch) } },
                                modifier = Modifier.size(18.dp),
                                colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Enable Deinterlacing", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        }
                    }
                }
                "Audio" -> {
                    ResolveInspectorSection(title = "Channel Configuration") {
                        Text("Codec: ${sourceMedia.audioCodec} • ${sourceMedia.audioSampleRate} Hz", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("Mono", "Stereo", "5.1", "Adaptive").forEach { fmt ->
                                ResolvePillButton(
                                    text = fmt,
                                    isPrimaryAccent = sourceMedia.audioTrackChannelFormat == fmt,
                                    height = 20.dp,
                                    onClick = { mutateActiveMedia { it.copy(audioTrackChannelFormat = fmt) } }
                                )
                            }
                        }
                    }
                    ResolveInspectorSection(title = "Synced External Audio") {
                        val syncedName = project.mediaPool.firstOrNull { it.id == sourceMedia.syncedAudioMediaId }?.name ?: "None (Embedded Only)"
                        Text("Linked Clip: $syncedName", fontSize = 10.sp, color = if (sourceMedia.syncedAudioMediaId != null) ResolveColors.MeterSafeGreen else ResolveColors.TextMuted)
                        ResolveParameterSlider(
                            label = "Sync Offset (f)",
                            value = sourceMedia.syncedAudioOffsetFrames.toFloat(),
                            valueRange = -240f..240f,
                            onValueChange = { v -> mutateActiveMedia { it.copy(syncedAudioOffsetFrames = v.roundToLong()) } },
                            defaultValue = 0f,
                            decimals = 0,
                            enabled = sourceMedia.syncedAudioMediaId != null
                        )
                    }
                }
                "Effects" -> {
                    val activeVer = sourceMedia.photoVersions.getOrNull(sourceMedia.activePhotoVersionIndex)
                        ?: sourceMedia.photoVersions.firstOrNull()
                        ?: PhotoGradeVersion()
                    ResolveInspectorSection(title = "Source Noise Reduction & Sharpening") {
                        ResolveParameterSlider("Luma NR", activeVer.rawSettings.noiseReductionLuma, 0f..100f, { v ->
                            mutateActiveMedia { item ->
                                val nextVers = item.photoVersions.ifEmpty { listOf(activeVer) }.mapIndexed { idx, ver ->
                                    if (idx == item.activePhotoVersionIndex.coerceIn(0, (item.photoVersions.size - 1).coerceAtLeast(0))) {
                                        ver.copy(rawSettings = ver.rawSettings.copy(noiseReductionLuma = v))
                                    } else ver
                                }
                                item.copy(photoVersions = nextVers)
                            }
                        }, 0f, decimals = 1)
                        ResolveParameterSlider("Chroma NR", activeVer.rawSettings.noiseReductionChroma, 0f..100f, { v ->
                            mutateActiveMedia { item ->
                                val nextVers = item.photoVersions.ifEmpty { listOf(activeVer) }.mapIndexed { idx, ver ->
                                    if (idx == item.activePhotoVersionIndex.coerceIn(0, (item.photoVersions.size - 1).coerceAtLeast(0))) {
                                        ver.copy(rawSettings = ver.rawSettings.copy(noiseReductionChroma = v))
                                    } else ver
                                }
                                item.copy(photoVersions = nextVers)
                            }
                        }, 0f, decimals = 1)
                        ResolveParameterSlider("Sharpness", activeVer.rawSettings.sharpness, 0f..50f, { v ->
                            mutateActiveMedia { item ->
                                val nextVers = item.photoVersions.ifEmpty { listOf(activeVer) }.mapIndexed { idx, ver ->
                                    if (idx == item.activePhotoVersionIndex.coerceIn(0, (item.photoVersions.size - 1).coerceAtLeast(0))) {
                                        ver.copy(rawSettings = ver.rawSettings.copy(sharpness = v))
                                    } else ver
                                }
                                item.copy(photoVersions = nextVers)
                            }
                        }, 10f, decimals = 1)
                    }
                }
                "Transition" -> {
                    ResolveInspectorSection(title = "Media Pool Default Handles") {
                        Text("Standard Transition: ${state.userPreferences.standardTransitionDurationSec}s", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                        Text("Default Handle Length: ${state.userPreferences.defaultHandlesLengthSec}s", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        Text(
                            text = "Mark In: ${sourceMedia.markInFrame ?: 0L}f • Mark Out: ${sourceMedia.markOutFrame ?: sourceMedia.durationFrames}f",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = ResolveColors.TextMuted
                        )
                    }
                }
                "Image" -> {
                    ResolveInspectorSection(title = "Color Management & Levels") {
                        Text("Input Color Space: ${sourceMedia.inputColorSpace.displayName}", fontSize = 10.sp, color = ResolveColors.TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(
                                ResolveColorSpace.REC_709 to "Rec.709",
                                ResolveColorSpace.REC_2020 to "Rec.2020",
                                ResolveColorSpace.DAVINCI_WIDE_GAMUT to "SWG"
                            ).forEach { (cs, lbl) ->
                                ResolvePillButton(
                                    text = lbl,
                                    isPrimaryAccent = sourceMedia.inputColorSpace == cs,
                                    height = 20.dp,
                                    onClick = { mutateActiveMedia { it.copy(inputColorSpace = cs) } }
                                )
                            }
                        }
                        Text("Data Levels", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("Auto", "Video", "Full").forEach { lvl ->
                                ResolvePillButton(
                                    text = lvl,
                                    isPrimaryAccent = sourceMedia.dataLevels == lvl,
                                    height = 20.dp,
                                    onClick = { mutateActiveMedia { it.copy(dataLevels = lvl) } }
                                )
                            }
                        }
                        Text("Alpha Mode", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("None", "Premultiplied", "Straight").forEach { alp ->
                                ResolvePillButton(
                                    text = alp,
                                    isPrimaryAccent = sourceMedia.alphaMode == alp,
                                    height = 20.dp,
                                    onClick = { mutateActiveMedia { it.copy(alphaMode = alp) } }
                                )
                            }
                        }
                    }
                }
                else -> {
                    ResolveInspectorSection(title = "Source File & Proxy") {
                        Text("Name: ${sourceMedia.name}", fontSize = 11.sp, color = ResolveColors.TextPrimary)
                        Text("Codec: ${sourceMedia.videoCodec}", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        Text("Resolution: ${sourceMedia.width} × ${sourceMedia.height} (${sourceMedia.pixelAspectRatio})", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                        if (sourceMedia.type == MediaItemType.SUBCLIP) {
                            Text(
                                text = "Subclip Range: ${sourceMedia.subclipInFrame}f .. ${sourceMedia.subclipOutFrame ?: (sourceMedia.subclipInFrame + sourceMedia.durationFrames)}f",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF6AB0E8)
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "Proxy: ${if (!sourceMedia.proxyFilePath.isNullOrBlank()) "Available" else sourceMedia.proxyStatus}",
                                fontSize = 10.sp,
                                color = if (!sourceMedia.proxyFilePath.isNullOrBlank()) ResolveColors.MeterSafeGreen else ResolveColors.TextMuted
                            )
                            ResolvePillButton(
                                text = "Generate Proxy",
                                height = 20.dp,
                                onClick = { controller.generateProxyMediaAsync(sourceMedia.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// LOWER-RIGHT: METADATA (`All Groups`, `Shot & Scene`, `Camera`, `Audio`, `Clip Details`)
// ============================================================================

/**
 * Category-filtered production metadata editor (Scene, Shot, Take, Angle, Good Take, Keywords, Camera, Comments).
 * 日本語: カテゴリー別にシーン・ショット・テイク・アングル・グッドテイク・キーワード等を編集するメタデータパネル。
 */
@Composable
internal fun MediaMetadataPanel(
    sourceMedia: MediaPoolItem?,
    controller: ResolveController,
    state: ResolveWorkspaceState? = null,
    project: ResolveProject? = null,
    modifier: Modifier = Modifier
) {
    var selectedCategory by remember { mutableStateOf("All Groups") }
    var categoryDropdownOpen by remember { mutableStateOf(false) }
    val categories = listOf("All Groups", "Shot & Scene", "Camera", "Audio", "Clip Details")

    var sceneDraft by remember(sourceMedia?.id, sourceMedia?.scene) { mutableStateOf(sourceMedia?.scene.orEmpty()) }
    var shotDraft by remember(sourceMedia?.id, sourceMedia?.shot) { mutableStateOf(sourceMedia?.shot.orEmpty()) }
    var takeDraft by remember(sourceMedia?.id, sourceMedia?.take) { mutableStateOf(sourceMedia?.take.orEmpty()) }
    var angleDraft by remember(sourceMedia?.id, sourceMedia?.cameraAngle) { mutableStateOf(sourceMedia?.cameraAngle.orEmpty()) }
    var goodTakeDraft by remember(sourceMedia?.id, sourceMedia?.goodTake) { mutableStateOf(sourceMedia?.goodTake ?: false) }
    var reelDraft by remember(sourceMedia?.id, sourceMedia?.reelName) { mutableStateOf(sourceMedia?.reelName.orEmpty()) }
    var keywordsDraft by remember(sourceMedia?.id, sourceMedia?.keywords) {
        mutableStateOf(sourceMedia?.keywords?.joinToString(", ").orEmpty())
    }
    var commentsDraft by remember(sourceMedia?.id, sourceMedia?.comments) { mutableStateOf(sourceMedia?.comments.orEmpty()) }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        ResolvePanelHeader(title = "Metadata") {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { categoryDropdownOpen = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(selectedCategory, fontSize = 10.sp, color = ResolveColors.TextPrimary)
                    Icon(Icons.Default.ExpandMore, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
                }
                DropdownMenu(
                    expanded = categoryDropdownOpen,
                    onDismissRequest = { categoryDropdownOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    categories.forEach { cat ->
                        DropdownMenuItem(
                            text = { Text(cat, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                categoryDropdownOpen = false
                                selectedCategory = cat
                            }
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        if (sourceMedia == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No Media Selected", fontSize = 11.sp, color = ResolveColors.TextMuted)
            }
            return
        }

        val safeFps = sourceMedia.fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val showShotScene = selectedCategory == "All Groups" || selectedCategory == "Shot & Scene"
        val showCamera = selectedCategory == "All Groups" || selectedCategory == "Camera"
        val showAudio = selectedCategory == "All Groups" || selectedCategory == "Audio"
        val showClipDetails = selectedCategory == "All Groups" || selectedCategory == "Clip Details"

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = sourceMedia.name,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = TimecodeUtils.framesToTimecode(sourceMedia.durationFrames, safeFps),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.TextPrimary
                )
            }

            if (showShotScene) {
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                Text("Shot & Scene", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.CoralRed)

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Scene", fontSize = 9.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(value = sceneDraft, onValueChange = { sceneDraft = it }, placeholder = "1A", modifier = Modifier.fillMaxWidth())
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Shot", fontSize = 9.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(value = shotDraft, onValueChange = { shotDraft = it }, placeholder = "01", modifier = Modifier.fillMaxWidth())
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Take", fontSize = 9.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(value = takeDraft, onValueChange = { takeDraft = it }, placeholder = "1", modifier = Modifier.fillMaxWidth())
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Angle", fontSize = 9.sp, color = ResolveColors.TextMuted)
                        ResolveTextField(value = angleDraft, onValueChange = { angleDraft = it }, placeholder = "A", modifier = Modifier.fillMaxWidth())
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { goodTakeDraft = !goodTakeDraft }
                ) {
                    Checkbox(
                        checked = goodTakeDraft,
                        onCheckedChange = { goodTakeDraft = it },
                        modifier = Modifier.size(18.dp),
                        colors = CheckboxDefaults.colors(checkedColor = ResolveColors.CoralRed)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Good Take", fontSize = 10.sp, color = ResolveColors.TextPrimary)
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Keywords", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(74.dp))
                    ResolveTextField(
                        value = keywordsDraft,
                        onValueChange = { keywordsDraft = it },
                        placeholder = "Interview, B-Roll, Exterior",
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Comments", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(74.dp))
                    ResolveTextField(
                        value = commentsDraft,
                        onValueChange = { commentsDraft = it },
                        placeholder = "Director notes...",
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (showCamera) {
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                Text("Camera", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.CoralRed)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Reel Name", fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(74.dp))
                    ResolveTextField(value = reelDraft, onValueChange = { reelDraft = it }, placeholder = "A001", modifier = Modifier.weight(1f))
                }
                MetadataReadOnlyRow("Camera", sourceMedia.exif.cameraMakeModel)
                MetadataReadOnlyRow("Lens", "${sourceMedia.exif.lensModel} (${sourceMedia.exif.focalLengthMm}mm)")
                MetadataReadOnlyRow("ISO / Shutter", "ISO ${sourceMedia.exif.iso} • ${sourceMedia.exif.shutterSpeed} • ${sourceMedia.exif.aperture}")
            }

            if (showAudio) {
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                Text("Audio", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.CoralRed)
                MetadataReadOnlyRow("Audio Codec", sourceMedia.audioCodec)
                MetadataReadOnlyRow("Channels", "${sourceMedia.audioChannels} (${sourceMedia.audioTrackChannelFormat})")
                MetadataReadOnlyRow("Sample Rate", "${sourceMedia.audioSampleRate} Hz")
            }

            if (showClipDetails) {
                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                Text("Clip Details", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.CoralRed)
                MetadataReadOnlyRow("Start TC", sourceMedia.startTc)
                MetadataReadOnlyRow("End TC", TimecodeUtils.framesToTimecode(sourceMedia.durationFrames, safeFps, sourceMedia.startTc))
                MetadataReadOnlyRow("Frames", "${sourceMedia.durationFrames} @ ${"%.3f".format(Locale.US, safeFps)} fps")
                MetadataReadOnlyRow("Resolution", "${sourceMedia.width} × ${sourceMedia.height} (${sourceMedia.bitDepth}-bit)")
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ResolvePillButton(
                    text = "Save Metadata",
                    isPrimaryAccent = true,
                    height = 22.dp,
                    onClick = {
                        val parsedKeywords = keywordsDraft.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val applyMetadata: (MediaPoolItem) -> MediaPoolItem = { item ->
                            item.copy(
                                scene = sceneDraft.trim(),
                                shot = shotDraft.trim(),
                                take = takeDraft.trim(),
                                cameraAngle = angleDraft.trim(),
                                goodTake = goodTakeDraft,
                                reelName = reelDraft.trim(),
                                keywords = parsedKeywords,
                                comments = commentsDraft.trim()
                            )
                        }
                        val inProjectPool = project?.mediaPool?.any { it.id == sourceMedia.id } ?: true
                        if (inProjectPool) {
                            controller.mutateProject(
                                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                                bannerMessage = "Saved Metadata for '${sourceMedia.name}'"
                            ) { proj ->
                                proj.copy(
                                    mediaPool = proj.mediaPool.map {
                                        if (it.id == sourceMedia.id) applyMetadata(it) else it
                                    }
                                )
                            }
                        }
                        controller.updateUi { st ->
                            if (st.powerBinItems.any { it.id == sourceMedia.id }) {
                                st.copy(
                                    powerBinItems = st.powerBinItems.map { if (it.id == sourceMedia.id) applyMetadata(it) else it },
                                    statusBannerMessage = if (!inProjectPool) "Saved Metadata for '${sourceMedia.name}'" else st.statusBannerMessage
                                )
                            } else {
                                st
                            }
                        }
                    }
                )
            }
        }
    }
}

/**
 * Read-only key/value technical metadata row displayed inside the Media Metadata panel.
 * 日本語: メディアメタデータパネル内の読み取り専用キー／値表示行。
 */
@Composable
internal fun MetadataReadOnlyRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().height(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 10.sp, color = ResolveColors.TextMuted, modifier = Modifier.width(74.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(ResolveColors.InputFieldBg, RoundedCornerShape(2.dp))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(value, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
