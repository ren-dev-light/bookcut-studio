/**
 * BookCut Studio — Multicam N×N Angle Grid, Source Waveform, Trim HUD & Spatial Gizmos (`ui.viewer`).
 *
 * Implements interactive on-viewer overlays inside `ResolveFrameViewport`: live Multicam `2×2` / `3×3` / `4×4`
 * angle switcher (`ViewerMulticamAngleGrid` with Video+Audio, Video-Only, and Audio-Only cut modes),
 * Source Audio Waveform overlay (`ViewerSourceAudioWaveformView`), 2-Up / 4-Up Multi-Frame Trim/Roll/Slip/Slide
 * HUD (`ViewerMultiFrameTrimHud`), and direct on-screen Transform, Crop, and Dynamic Zoom start/end
 * spatial gizmo handles (`ViewerClipSpatialOverlay`).
 *
 * 日本語:
 * BookCut Studio ビューア上のマルチカム分割グリッド・ソース波形・トリム HUD・空間変形ギズモ群（`ui.viewer`）。
 * ライブカット切り替え対応のマルチカムアングルグリッド（映像＋音声／映像のみ／音声のみ）、ソース音声波形オーバーレイ、
 * ロール／スリップ／スライド編集時の 2 画面・4 画面マルチフレームトリム HUD、および画面上で直接ドラッグ操作できる
 * トランスフォーム・クロップ・ダイナミックズーム（開始／終了枠）ギズモを描画します。
 */
package io.github.bookcut.studio.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive

/**
 * Live `2×2` / `3×3` / `4×4` Multicam angle monitor grid supporting click-to-cut (`V+A`, `Video Only`, `Audio Only`).
 * 日本語: `2×2`／`3×3`／`4×4` 分割表示とクリックによるライブアングル切替（映像＋音声／映像のみ／音声のみ）を備えたマルチカムグリッド。
 */
@Composable
internal fun ViewerMulticamAngleGrid(
    project: ResolveProject,
    sourceMediaItem: MediaPoolItem?,
    frameIndex: Long,
    activeAngleIndex: Int,
    isPlaying: Boolean = false,
    multicamGridLayout: String = "Default",
    multicamGridPage: Int = 0,
    onSelectAngle: ((Int) -> Unit)? = null,
    onSelectAngleWithMode: ((angleIndex: Int, switchOnlyWithoutCut: Boolean) -> Unit)? = null
) {
    val rawAngles: List<MulticamAngle> = remember(project.mediaPool, sourceMediaItem) {
        if (sourceMediaItem?.type == MediaItemType.MULTICAM_CLIP && sourceMediaItem.multicamAngles.isNotEmpty()) {
            sourceMediaItem.multicamAngles
        } else {
            project.mediaPool
                .filter { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY || it.type == MediaItemType.SUBCLIP }
                .take(16)
                .mapIndexed { idx, item ->
                    MulticamAngle(
                        angleIndex = idx,
                        mediaItemId = item.id,
                        angleName = "Cam ${idx + 1} - ${item.name}",
                        syncOffsetFrames = 0L
                    )
                }
        }
    }

    val distinctAngles: List<MulticamAngle> = remember(rawAngles, frameIndex, project.mediaPool) {
        if (rawAngles.isEmpty()) {
            emptyList()
        } else {
            rawAngles
                .groupBy { it.angleIndex }
                .toSortedMap()
                .map { (_, group) ->
                    if (group.size <= 1) {
                        group.first()
                    } else {
                        val sorted = group.sortedBy { it.timelineStartOffsetFrames }
                        sorted.lastOrNull { cand ->
                            val dur = project.mediaPool.firstOrNull { it.id == cand.mediaItemId }?.durationFrames ?: Long.MAX_VALUE
                            val playLen = (dur - cand.syncOffsetFrames).coerceAtLeast(1L)
                            frameIndex in cand.timelineStartOffsetFrames until (cand.timelineStartOffsetFrames + playLen)
                        } ?: sorted.lastOrNull { frameIndex >= it.timelineStartOffsetFrames }
                            ?: sorted.first()
                    }
                }
        }
    }

    if (distinctAngles.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No Multicam Angles Available", fontSize = 12.sp, color = ResolveColors.TextMuted)
        }
        return
    }

    val (cols, rows) = when (multicamGridLayout) {
        "1x2" -> 2 to 1
        "2x2" -> 2 to 2
        "3x3" -> 3 to 3
        "4x4" -> 4 to 4
        else -> when {
            distinctAngles.size <= 4 -> 2 to 2
            distinctAngles.size <= 9 -> 3 to 3
            else -> 4 to 4
        }
    }
    val cellsPerPage = (cols * rows).coerceAtLeast(1)
    val maxPage = ((distinctAngles.size - 1).coerceAtLeast(0)) / cellsPerPage
    val safePage = multicamGridPage.coerceIn(0, maxPage)
    val pageStartIdx = safePage * cellsPerPage

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121316))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (r in 0 until rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                for (c in 0 until cols) {
                    val localIdx = r * cols + c
                    val globalIdx = pageStartIdx + localIdx
                    val angle = distinctAngles.getOrNull(globalIdx)
                    if (angle == null || localIdx >= cellsPerPage) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(Color(0xFF0A0A0C), RoundedCornerShape(3.dp))
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Angle ${globalIdx + 1}", fontSize = 9.sp, color = ResolveColors.TextDisabled)
                        }
                    } else {
                        val angleMedia = project.mediaPool.firstOrNull { it.id == angle.mediaItemId }
                        val rawAngleFrame = frameIndex - angle.timelineStartOffsetFrames + angle.syncOffsetFrames
                        val angleDurCap = angleMedia?.durationFrames?.coerceAtLeast(1L) ?: 1L
                        val isAngleInRange = angleMedia == null || angleMedia.durationFrames <= 0L || rawAngleFrame in 0L until angleDurCap
                        val angleFrame = if (angleMedia != null && angleMedia.durationFrames > 0L) {
                            rawAngleFrame.coerceIn(0L, (angleDurCap - 1L).coerceAtLeast(0L))
                        } else {
                            rawAngleFrame.coerceAtLeast(0L)
                        }
                        val useLiveViewport = angleMedia != null &&
                            angleMedia.type != MediaItemType.AUDIO &&
                            cellsPerPage <= 9
                        val thumb = if (!useLiveViewport && angleMedia != null) {
                            RealMediaDecoder.rememberMediaThumbnailBitmap(
                                item = angleMedia,
                                frameIndex = angleFrame,
                                width = 320,
                                height = 180,
                                proxyHandlingMode = project.settings.proxyHandlingModeEnum
                            )
                        } else null
                        val isActive = angle.angleIndex == activeAngleIndex
                        var isTileHovered by remember(angle.angleIndex, safePage) { mutableStateOf(false) }
                        var isAltHeld by remember(angle.angleIndex, safePage) { mutableStateOf(false) }
                        var lastPressAlt by remember(angle.angleIndex, safePage) { mutableStateOf(false) }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.Black)
                                .border(
                                    width = if (isActive) 2.dp else 0.5.dp,
                                    color = if (isActive) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                    shape = RoundedCornerShape(3.dp)
                                )
                                .pointerInput(angle.angleIndex, safePage) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                                            val altNow = ev.keyboardModifiers.isAltPressed
                                            isAltHeld = altNow
                                            when (ev.type) {
                                                PointerEventType.Enter, PointerEventType.Move -> {
                                                    isTileHovered = true
                                                }
                                                PointerEventType.Exit -> {
                                                    isTileHovered = false
                                                }
                                                PointerEventType.Press -> {
                                                    isTileHovered = true
                                                    lastPressAlt = altNow
                                                }
                                                PointerEventType.Release -> {
                                                    lastPressAlt = lastPressAlt || altNow
                                                }
                                                else -> Unit
                                            }
                                        }
                                    }
                                }
                                .clickable {
                                    val switchOnly = lastPressAlt || isAltHeld
                                    lastPressAlt = false
                                    if (onSelectAngleWithMode != null) {
                                        onSelectAngleWithMode.invoke(angle.angleIndex, switchOnly)
                                    } else {
                                        onSelectAngle?.invoke(angle.angleIndex)
                                    }
                                }
                        ) {
                            if (useLiveViewport && angleMedia != null) {
                                ResolveFrameViewport(
                                    project = project,
                                    isSourceViewer = true,
                                    sourceMediaItem = angleMedia,
                                    frameIndex = angleFrame,
                                    isPlaying = isPlaying && isAngleInRange,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else if (thumb != null) {
                                Image(
                                    bitmap = thumb,
                                    contentDescription = angle.angleName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            if (!isAngleInRange) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color(0x900A0B0E)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Out of Sync Range",
                                        fontSize = 8.5.sp,
                                        color = ResolveColors.TextMuted,
                                        modifier = Modifier
                                            .background(Color(0xCC16181E), RoundedCornerShape(3.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (isTileHovered) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .background(
                                            if (isAltHeld) Color(0xDD1E3A5F) else Color(0xDDE64B3D),
                                            RoundedCornerShape(3.dp)
                                        )
                                        .border(
                                            0.5.dp,
                                            if (isAltHeld) Color(0xFF5FC9F8) else Color(0xFFFF8A80),
                                            RoundedCornerShape(3.dp)
                                        )
                                        .padding(horizontal = 5.dp, vertical = 1.5.dp)
                                ) {
                                    Text(
                                        text = if (isAltHeld) "⇄ Switch" else "✂ Cut",
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .background(Color(0xB0000000))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${angle.angleIndex + 1}: ${angle.angleName}",
                                    fontSize = 9.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isActive) ResolveColors.CoralRed else Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isActive) {
                                    Text(
                                        text = "PGM",
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ResolveColors.CoralRed
                                    )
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
 * Scrubbable stereo/mono PCM waveform view displayed in the Source Viewer for audio-only media clips.
 * 日本語: 音声のみのメディアをソースビューアで開いた際に表示されるスクラブ対応 PCM 波形ビュー。
 */
@Composable
internal fun ViewerSourceAudioWaveformView(
    sourceMediaItem: MediaPoolItem?,
    frameIndex: Long
) {
    val envelope = AudioWaveformCache.rememberClipWaveform(sourceMediaItem)
    val peaks = remember(sourceMediaItem?.id, envelope) {
        if (sourceMediaItem == null) {
            FloatArray(0)
        } else if (envelope != null && envelope.bucketCount > 0) {
            FloatArray(240) { idx ->
                envelope.samplePeakMono(idx / 240f, (idx + 1) / 240f).coerceIn(0.03f, 1f)
            }
        } else {
            val seed = (sourceMediaItem.id.hashCode() and 0x7FFF) * 0.017f
            FloatArray(240) { idx ->
                val t = idx / 240f
                (0.08f + 0.36f * abs(sin(t * 42f + seed) * cos(t * 15f + seed * 0.5f))).coerceIn(0.04f, 0.85f)
            }
        }
    }
    val totalFrames = (sourceMediaItem?.durationFrames ?: 120L).coerceAtLeast(1L)
    val playheadNorm = (frameIndex.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101514))
            .padding(12.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val midY = h * 0.5f
            drawLine(Color(0x334DD0E1), Offset(0f, midY), Offset(w, midY), 1f)
            if (peaks.isNotEmpty()) {
                val stepX = w / peaks.size.toFloat()
                for (i in peaks.indices) {
                    val amp = (peaks[i].coerceIn(0.02f, 1f)) * (h * 0.42f)
                    val x = i * stepX + stepX * 0.5f
                    drawLine(
                        color = Color(0xFF3FB984),
                        start = Offset(x, midY - amp),
                        end = Offset(x, midY + amp),
                        strokeWidth = max(1.5f, stepX * 0.7f)
                    )
                }
            }
            val px = w * playheadNorm
            drawLine(ResolveColors.CoralRed, Offset(px, 0f), Offset(px, h), 2f)
        }
        Text(
            text = sourceMediaItem?.let { "${it.name}  •  ${it.audioChannels}ch ${it.audioSampleRate}Hz" } ?: "No Audio Source",
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = ResolveColors.TextSecondary,
            modifier = Modifier.align(Alignment.TopStart)
        )
    }
}

/**
 * 2-Up / 4-Up live adjacent-frame HUD (`Out A`, `Clip In`, `Clip Out`, `In B`) displayed during Trim/Roll/Slip/Slide edits.
 * 日本語: トリム・ロール・スリップ・スライド編集時に前後カット境界フレームを 2 画面／4 画面で同時表示するライブ HUD。
 */
@Composable
internal fun ViewerMultiFrameTrimHud(
    project: ResolveProject,
    timeline: TimelineModel?,
    hud: ViewerTrimHudInfo
) {
    val rawFps = if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate
    val fps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val deltaSign = if (hud.deltaFrames >= 0) "+${hud.deltaFrames}f" else "${hud.deltaFrames}f"

    @Composable
    fun TrimCell(
        item: MediaPoolItem?,
        clipName: String?,
        frame: Long,
        label: String,
        accent: Color,
        modifier: Modifier = Modifier
    ) {
        val bmp = if (item != null) {
            RealMediaDecoder.rememberMediaThumbnailBitmap(
                item = item,
                frameIndex = frame.coerceAtLeast(0L),
                width = 320,
                height = 180,
                proxyHandlingMode = project.settings.proxyHandlingModeEnum
            )
        } else null
        val nonGapClipName = (item?.name ?: clipName)?.takeIf { name ->
            name.isNotBlank() &&
                !name.equals("Gap", ignoreCase = true) &&
                !name.equals("Gap / Black", ignoreCase = true)
        }
        val tc = TimecodeUtils.framesToTimecode(frame.coerceAtLeast(0L), fps, item?.startTc ?: "01:00:00:00")
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(4.dp))
                .background(if (bmp == null && nonGapClipName != null) Color(0xFF1A1E26) else Color.Black)
                .border(1.dp, accent, RoundedCornerShape(4.dp))
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (nonGapClipName != null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xFF252B36), RoundedCornerShape(4.dp))
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = nonGapClipName,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Gap / Black", fontSize = 10.sp, color = ResolveColors.TextDisabled)
                }
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Color(0xCC000000))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$label  ${item?.name ?: ""}".trim(),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = tc,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color.White
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF141518))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = hud.modeLabel.uppercase(),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = ResolveColors.CoralRed
            )
            Box(
                modifier = Modifier
                    .background(ResolveColors.ElevatedCardBg, RoundedCornerShape(3.dp))
                    .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = deltaSign,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        if (!hud.isFourUp) {
            // 2-Up Roll / Ripple Trim Display (Out A | In B)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrimCell(
                    item = hud.prevClipItem,
                    clipName = hud.prevClipName,
                    frame = hud.prevClipFrame,
                    label = hud.prevClipLabel,
                    accent = Color(0xFF4FC3F7),
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                TrimCell(
                    item = hud.nextClipItem,
                    clipName = hud.nextClipName,
                    frame = hud.nextClipFrame,
                    label = hud.nextClipLabel,
                    accent = Color(0xFF81C784),
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        } else {
            // 4-Up Slip / Slide Multi-Frame Display (In | Out | PrevEnd | NextStart)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.25f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrimCell(
                    item = hud.clipInItem,
                    clipName = hud.clipInName,
                    frame = hud.clipInFrame,
                    label = hud.clipInLabel,
                    accent = Color(0xFF27C956),
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                TrimCell(
                    item = hud.clipOutItem,
                    clipName = hud.clipOutName,
                    frame = hud.clipOutFrame,
                    label = hud.clipOutLabel,
                    accent = ResolveColors.CoralRed,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.85f),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TrimCell(
                    item = hud.prevClipItem,
                    clipName = hud.prevClipName,
                    frame = hud.prevClipFrame,
                    label = hud.prevClipLabel,
                    accent = ResolveColors.TextSecondary,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                TrimCell(
                    item = hud.nextClipItem,
                    clipName = hud.nextClipName,
                    frame = hud.nextClipFrame,
                    label = hud.nextClipLabel,
                    accent = ResolveColors.TextSecondary,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        }
    }
}

/**
 * Interactive drag handle targets for on-viewer Transform, Crop, and Dynamic Zoom overlays.
 * 日本語: ビューア上のトランスフォーム・クロップ・ダイナミックズーム枠におけるドラッグハンドル種別。
 */
internal enum class ViewerDragHandle {
    NONE,
    TRANSFORM_MOVE,
    TRANSFORM_SCALE_TL,
    TRANSFORM_SCALE_TR,
    TRANSFORM_SCALE_BL,
    TRANSFORM_SCALE_BR,
    TRANSFORM_SCALE_TM,
    TRANSFORM_SCALE_BM,
    TRANSFORM_SCALE_LM,
    TRANSFORM_SCALE_RM,
    TRANSFORM_ROTATE,
    TRANSFORM_ANCHOR,
    CROP_LEFT,
    CROP_RIGHT,
    CROP_TOP,
    CROP_BOTTOM,
    CROP_TL,
    CROP_TR,
    CROP_BL,
    CROP_BR,
    DZ_START_MOVE,
    DZ_START_TL,
    DZ_START_TR,
    DZ_START_BL,
    DZ_START_BR,
    DZ_END_MOVE,
    DZ_END_TL,
    DZ_END_TR,
    DZ_END_BL,
    DZ_END_BR
}

internal typealias SpatialDragTarget = ViewerDragHandle

/**
 * Interactive on-viewer gizmo overlay for Transform (position/scale/rotation/anchor), Crop, and Dynamic Zoom boxes.
 * 日本語: ビューア上でクリップの位置・スケール・回転・アンカー・クロップ・ダイナミックズーム枠を直接操作する空間ギズモオーバーレイ。
 */
@Composable
internal fun ViewerClipSpatialOverlay(
    clip: TimelineClip,
    timelineFrame: Long,
    timelineWidth: Int,
    timelineHeight: Int,
    showTransform: Boolean,
    showCrop: Boolean,
    showDynamicZoom: Boolean,
    onUpdateClipProperties: ((clipId: String, (TimelineClipProperties) -> TimelineClipProperties) -> Unit)?
) {
    val rawProps = clip.properties
    val props = remember(clip, timelineFrame) {
        if (clip.keyframes.isEmpty()) {
            rawProps
        } else {
            rawProps.copy(
                positionX = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "positionX", rawProps.positionX, timelineFrame),
                positionY = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "positionY", rawProps.positionY, timelineFrame),
                zoomX = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "zoomX", rawProps.zoomX, timelineFrame),
                zoomY = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "zoomY", rawProps.zoomY, timelineFrame),
                rotationAngle = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "rotationAngle", rawProps.rotationAngle, timelineFrame),
                anchorX = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "anchorX", rawProps.anchorX, timelineFrame),
                anchorY = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "anchorY", rawProps.anchorY, timelineFrame),
                cropLeft = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "cropLeft", rawProps.cropLeft, timelineFrame),
                cropRight = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "cropRight", rawProps.cropRight, timelineFrame),
                cropTop = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "cropTop", rawProps.cropTop, timelineFrame),
                cropBottom = TimelineFrameCompositor.evaluateClipKeyframedValue(clip, "cropBottom", rawProps.cropBottom, timelineFrame)
            )
        }
    }
    val curClipId by rememberUpdatedState(clip.id)
    val curProps by rememberUpdatedState(props)
    val curTlW by rememberUpdatedState(timelineWidth.coerceAtLeast(1))
    val curTlH by rememberUpdatedState(timelineHeight.coerceAtLeast(1))
    val curShowTransform by rememberUpdatedState(showTransform)
    val curShowCrop by rememberUpdatedState(showCrop)
    val curShowDz by rememberUpdatedState(showDynamicZoom)
    val curUpdater by rememberUpdatedState(onUpdateClipProperties)

    fun computeCropScreenBounds(
        p: TimelineClipProperties,
        w: Float,
        h: Float,
        tlW: Float,
        tlH: Float
    ): FloatArray {
        val rawL = ((p.cropLeft.takeIf { it.isFinite() } ?: 0f) / tlW) * w
        val rawR = ((p.cropRight.takeIf { it.isFinite() } ?: 0f) / tlW) * w
        val rawT = ((p.cropTop.takeIf { it.isFinite() } ?: 0f) / tlH) * h
        val rawB = ((p.cropBottom.takeIf { it.isFinite() } ?: 0f) / tlH) * h
        if (p.retainImagePosition || !p.transformEnabled) {
            val cl = rawL
            val cr = (w - rawR).coerceAtLeast(cl + 8f)
            val ct = rawT
            val cb = (h - rawB).coerceAtLeast(ct + 8f)
            return floatArrayOf(cl, ct, cr, cb, 1f, 1f)
        }
        val stabScale = if (p.stabilizationEnabled) 1.04f else 1f
        val zx = ((p.zoomX.takeIf { it.isFinite() } ?: 1f) * stabScale).coerceIn(0.05f, 20f)
        val zy = ((p.zoomY.takeIf { it.isFinite() } ?: 1f) * stabScale).coerceIn(0.05f, 20f)
        val posX = ((p.positionX.takeIf { it.isFinite() } ?: 0f) / tlW) * w
        val posY = -((p.positionY.takeIf { it.isFinite() } ?: 0f) / tlH) * h
        val pivX = w * 0.5f + ((p.anchorX.takeIf { it.isFinite() } ?: 0f) / tlW) * w
        val pivY = h * 0.5f - ((p.anchorY.takeIf { it.isFinite() } ?: 0f) / tlH) * h
        val srcL = if (p.flipH) rawR else rawL
        val srcR = w - (if (p.flipH) rawL else rawR)
        val srcT = if (p.flipV) rawB else rawT
        val srcB = h - (if (p.flipV) rawT else rawB)
        val mappedL = w * 0.5f + posX + (srcL - pivX) * zx
        val mappedR = w * 0.5f + posX + (srcR - pivX) * zx
        val mappedT = h * 0.5f + posY + (srcT - pivY) * zy
        val mappedB = h * 0.5f + posY + (srcB - pivY) * zy
        val cl = min(mappedL, mappedR)
        val cr = max(mappedL, mappedR).coerceAtLeast(cl + 4f)
        val ct = min(mappedT, mappedB)
        val cb = max(mappedT, mappedB).coerceAtLeast(ct + 4f)
        return floatArrayOf(cl, ct, cr, cb, zx, zy)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    var target = SpatialDragTarget.NONE
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            target = SpatialDragTarget.NONE
                            if (curUpdater == null) return@detectDragGestures
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val p = curProps

                            if (curShowDz) {
                                val sL = p.dynamicZoomStartLeft * w
                                val sT = p.dynamicZoomStartTop * h
                                val sR = p.dynamicZoomStartRight * w
                                val sB = p.dynamicZoomStartBottom * h

                                val eL = p.dynamicZoomEndLeft * w
                                val eT = p.dynamicZoomEndTop * h
                                val eR = p.dynamicZoomEndRight * w
                                val eB = p.dynamicZoomEndBottom * h

                                val nearEndTl = hypot(startOffset.x - eL, startOffset.y - eT) < 22f
                                val nearEndTr = hypot(startOffset.x - eR, startOffset.y - eT) < 22f
                                val nearEndBl = hypot(startOffset.x - eL, startOffset.y - eB) < 22f
                                val nearEndBr = hypot(startOffset.x - eR, startOffset.y - eB) < 22f
                                val nearStartTl = hypot(startOffset.x - sL, startOffset.y - sT) < 22f
                                val nearStartTr = hypot(startOffset.x - sR, startOffset.y - sT) < 22f
                                val nearStartBl = hypot(startOffset.x - sL, startOffset.y - sB) < 22f
                                val nearStartBr = hypot(startOffset.x - sR, startOffset.y - sB) < 22f
                                val inEnd = startOffset.x in eL..eR && startOffset.y in eT..eB
                                val inStart = startOffset.x in sL..sR && startOffset.y in sT..sB

                                target = when {
                                    nearEndTl -> ViewerDragHandle.DZ_END_TL
                                    nearEndTr -> ViewerDragHandle.DZ_END_TR
                                    nearEndBl -> ViewerDragHandle.DZ_END_BL
                                    nearEndBr -> ViewerDragHandle.DZ_END_BR
                                    nearStartTl -> ViewerDragHandle.DZ_START_TL
                                    nearStartTr -> ViewerDragHandle.DZ_START_TR
                                    nearStartBl -> ViewerDragHandle.DZ_START_BL
                                    nearStartBr -> ViewerDragHandle.DZ_START_BR
                                    inEnd -> ViewerDragHandle.DZ_END_MOVE
                                    inStart -> ViewerDragHandle.DZ_START_MOVE
                                    else -> ViewerDragHandle.NONE
                                }
                                return@detectDragGestures
                            }

                            if (curShowCrop) {
                                val cropBounds = computeCropScreenBounds(p, w, h, curTlW.toFloat(), curTlH.toFloat())
                                val cl = cropBounds[0]
                                val ct = cropBounds[1]
                                val cr = cropBounds[2]
                                val cb = cropBounds[3]
                                val nearL = abs(startOffset.x - cl) < 20f && startOffset.y in (ct - 20f)..(cb + 20f)
                                val nearR = abs(startOffset.x - cr) < 20f && startOffset.y in (ct - 20f)..(cb + 20f)
                                val nearT = abs(startOffset.y - ct) < 20f && startOffset.x in (cl - 20f)..(cr + 20f)
                                val nearB = abs(startOffset.y - cb) < 20f && startOffset.x in (cl - 20f)..(cr + 20f)
                                target = when {
                                    nearL && nearT -> SpatialDragTarget.CROP_TL
                                    nearR && nearT -> SpatialDragTarget.CROP_TR
                                    nearL && nearB -> SpatialDragTarget.CROP_BL
                                    nearR && nearB -> SpatialDragTarget.CROP_BR
                                    nearL -> SpatialDragTarget.CROP_LEFT
                                    nearR -> SpatialDragTarget.CROP_RIGHT
                                    nearT -> SpatialDragTarget.CROP_TOP
                                    nearB -> SpatialDragTarget.CROP_BOTTOM
                                    else -> SpatialDragTarget.NONE
                                }
                                return@detectDragGestures
                            }

                            if (curShowTransform) {
                                val safePosX = p.positionX.takeIf { it.isFinite() } ?: 0f
                                val safePosY = p.positionY.takeIf { it.isFinite() } ?: 0f
                                val safeAnchX = p.anchorX.takeIf { it.isFinite() } ?: 0f
                                val safeAnchY = p.anchorY.takeIf { it.isFinite() } ?: 0f
                                val safeZx = p.zoomX.takeIf { it.isFinite() }?.coerceIn(0.05f, 20f) ?: 1f
                                val safeZy = p.zoomY.takeIf { it.isFinite() }?.coerceIn(0.05f, 20f) ?: 1f
                                val posPxX = (safePosX / curTlW) * w
                                val posPxY = -(safePosY / curTlH) * h
                                val pivX = w * 0.5f + (safeAnchX / curTlW) * w
                                val pivY = h * 0.5f - (safeAnchY / curTlH) * h
                                val pivScreenX = w * 0.5f + posPxX
                                val pivScreenY = h * 0.5f + posPxY
                                val rotRad = Math.toRadians((p.rotationAngle.takeIf { it.isFinite() } ?: 0f).toDouble()).toFloat()
                                val cosR = cos(rotRad)
                                val sinR = sin(rotRad)
                                fun mapSrcPt(sx: Float, sy: Float): Offset {
                                    val lx = (sx - pivX) * safeZx
                                    val ly = (sy - pivY) * safeZy
                                    return Offset(
                                        pivScreenX + lx * cosR - ly * sinR,
                                        pivScreenY + lx * sinR + ly * cosR
                                    )
                                }

                                val tlPt = mapSrcPt(0f, 0f)
                                val trPt = mapSrcPt(w, 0f)
                                val blPt = mapSrcPt(0f, h)
                                val brPt = mapSrcPt(w, h)
                                val tmPt = mapSrcPt(w * 0.5f, 0f)
                                val bmPt = mapSrcPt(w * 0.5f, h)
                                val lmPt = mapSrcPt(0f, h * 0.5f)
                                val rmPt = mapSrcPt(w, h * 0.5f)
                                val stemPt = Offset(tmPt.x + 22f * sinR, tmPt.y - 22f * cosR)

                                val nearRot = hypot(startOffset.x - stemPt.x, startOffset.y - stemPt.y) < 22f
                                val nearAnchor = hypot(startOffset.x - pivScreenX, startOffset.y - pivScreenY) < 16f
                                val nearTl = hypot(startOffset.x - tlPt.x, startOffset.y - tlPt.y) < 22f
                                val nearTr = hypot(startOffset.x - trPt.x, startOffset.y - trPt.y) < 22f
                                val nearBl = hypot(startOffset.x - blPt.x, startOffset.y - blPt.y) < 22f
                                val nearBr = hypot(startOffset.x - brPt.x, startOffset.y - brPt.y) < 22f
                                val nearTm = hypot(startOffset.x - tmPt.x, startOffset.y - tmPt.y) < 20f
                                val nearBm = hypot(startOffset.x - bmPt.x, startOffset.y - bmPt.y) < 20f
                                val nearLm = hypot(startOffset.x - lmPt.x, startOffset.y - lmPt.y) < 20f
                                val nearRm = hypot(startOffset.x - rmPt.x, startOffset.y - rmPt.y) < 20f

                                target = when {
                                    nearRot -> SpatialDragTarget.TRANSFORM_ROTATE
                                    nearAnchor -> SpatialDragTarget.TRANSFORM_ANCHOR
                                    nearTl -> SpatialDragTarget.TRANSFORM_SCALE_TL
                                    nearTr -> SpatialDragTarget.TRANSFORM_SCALE_TR
                                    nearBl -> SpatialDragTarget.TRANSFORM_SCALE_BL
                                    nearBr -> SpatialDragTarget.TRANSFORM_SCALE_BR
                                    nearTm -> SpatialDragTarget.TRANSFORM_SCALE_TM
                                    nearBm -> SpatialDragTarget.TRANSFORM_SCALE_BM
                                    nearLm -> SpatialDragTarget.TRANSFORM_SCALE_LM
                                    nearRm -> SpatialDragTarget.TRANSFORM_SCALE_RM
                                    else -> SpatialDragTarget.TRANSFORM_MOVE
                                }
                            }
                        },
                        onDrag = { change, dragAmount ->
                            val upd = curUpdater ?: return@detectDragGestures
                            change.consume()
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val dx = dragAmount.x.takeIf { it.isFinite() } ?: 0f
                            val dy = dragAmount.y.takeIf { it.isFinite() } ?: 0f
                            val tlW = curTlW.toFloat()
                            val tlH = curTlH.toFloat()

                            when (target) {
                                SpatialDragTarget.TRANSFORM_SCALE_TL,
                                SpatialDragTarget.TRANSFORM_SCALE_TR,
                                SpatialDragTarget.TRANSFORM_SCALE_BL,
                                SpatialDragTarget.TRANSFORM_SCALE_BR -> {
                                    val p = curProps
                                    val rotRad = Math.toRadians((p.rotationAngle.takeIf { it.isFinite() } ?: 0f).toDouble()).toFloat()
                                    val cosR = cos(rotRad)
                                    val sinR = sin(rotRad)
                                    val ldx = dx * cosR + dy * sinR
                                    val ldy = -dx * sinR + dy * cosR
                                    val signX = if (target == SpatialDragTarget.TRANSFORM_SCALE_TL || target == SpatialDragTarget.TRANSFORM_SCALE_BL) -1f else 1f
                                    val signY = if (target == SpatialDragTarget.TRANSFORM_SCALE_TL || target == SpatialDragTarget.TRANSFORM_SCALE_TR) -1f else 1f
                                    val scaleDx = (signX * ldx / w) * 2.0f
                                    val scaleDy = (signY * ldy / h) * 2.0f
                                    val gangedDelta = if (abs(scaleDx) >= abs(scaleDy)) scaleDx else scaleDy
                                    upd(curClipId) { old ->
                                        if (old.zoomGang) {
                                            val nz = (old.zoomX + gangedDelta).coerceIn(0.1f, 6.0f)
                                            old.copy(transformEnabled = true, zoomX = nz, zoomY = nz)
                                        } else {
                                            val nx = (old.zoomX + scaleDx).coerceIn(0.1f, 6.0f)
                                            val ny = (old.zoomY + scaleDy).coerceIn(0.1f, 6.0f)
                                            old.copy(transformEnabled = true, zoomX = nx, zoomY = ny)
                                        }
                                    }
                                }
                                SpatialDragTarget.TRANSFORM_SCALE_TM,
                                SpatialDragTarget.TRANSFORM_SCALE_BM -> {
                                    val p = curProps
                                    val rotRad = Math.toRadians((p.rotationAngle.takeIf { it.isFinite() } ?: 0f).toDouble()).toFloat()
                                    val cosR = cos(rotRad)
                                    val sinR = sin(rotRad)
                                    val ldy = -dx * sinR + dy * cosR
                                    val signY = if (target == SpatialDragTarget.TRANSFORM_SCALE_TM) -1f else 1f
                                    val scaleDy = (signY * ldy / h) * 2.0f
                                    upd(curClipId) { old ->
                                        val ny = (old.zoomY + scaleDy).coerceIn(0.1f, 6.0f)
                                        old.copy(transformEnabled = true, zoomGang = false, zoomY = ny)
                                    }
                                }
                                SpatialDragTarget.TRANSFORM_SCALE_LM,
                                SpatialDragTarget.TRANSFORM_SCALE_RM -> {
                                    val p = curProps
                                    val rotRad = Math.toRadians((p.rotationAngle.takeIf { it.isFinite() } ?: 0f).toDouble()).toFloat()
                                    val cosR = cos(rotRad)
                                    val sinR = sin(rotRad)
                                    val ldx = dx * cosR + dy * sinR
                                    val signX = if (target == SpatialDragTarget.TRANSFORM_SCALE_LM) -1f else 1f
                                    val scaleDx = (signX * ldx / w) * 2.0f
                                    upd(curClipId) { old ->
                                        val nx = (old.zoomX + scaleDx).coerceIn(0.1f, 6.0f)
                                        old.copy(transformEnabled = true, zoomGang = false, zoomX = nx)
                                    }
                                }
                                SpatialDragTarget.TRANSFORM_ROTATE -> {
                                    val p = curProps
                                    val pivX = w * 0.5f + ((p.anchorX.takeIf { it.isFinite() } ?: 0f) / tlW) * w
                                    val pivY = h * 0.5f - ((p.anchorY.takeIf { it.isFinite() } ?: 0f) / tlH) * h
                                    val pivScreenX = w * 0.5f + ((p.positionX.takeIf { it.isFinite() } ?: 0f) / tlW) * w
                                    val pivScreenY = h * 0.5f - ((p.positionY.takeIf { it.isFinite() } ?: 0f) / tlH) * h
                                    val safeZx = p.zoomX.takeIf { it.isFinite() }?.coerceIn(0.05f, 20f) ?: 1f
                                    val safeZy = p.zoomY.takeIf { it.isFinite() }?.coerceIn(0.05f, 20f) ?: 1f
                                    val baseVecX = (w * 0.5f - pivX) * safeZx
                                    val baseVecY = (0f - pivY) * safeZy - 22f
                                    val restAng = atan2(baseVecX.toDouble(), (-baseVecY).toDouble())
                                    val curAng = atan2((change.position.x - pivScreenX).toDouble(), (pivScreenY - change.position.y).toDouble())
                                    var angDeg = Math.toDegrees(curAng - restAng).toFloat()
                                    while (angDeg > 180f) angDeg -= 360f
                                    while (angDeg < -180f) angDeg += 360f
                                    upd(curClipId) { old ->
                                        old.copy(transformEnabled = true, rotationAngle = angDeg.coerceIn(-360f, 360f))
                                    }
                                }
                                SpatialDragTarget.TRANSFORM_ANCHOR -> {
                                    upd(curClipId) { old ->
                                        val safeZx = (old.zoomX.takeIf { it.isFinite() } ?: 1f).coerceIn(0.05f, 20f)
                                        val safeZy = (old.zoomY.takeIf { it.isFinite() } ?: 1f).coerceIn(0.05f, 20f)
                                        val rotRad = Math.toRadians((old.rotationAngle.takeIf { it.isFinite() } ?: 0f).toDouble()).toFloat()
                                        val cosR = cos(rotRad)
                                        val sinR = sin(rotRad)
                                        val dAnchorPxX = (dx * cosR + dy * sinR) / safeZx
                                        val dAnchorPxY = (-dx * sinR + dy * cosR) / safeZy
                                        val dAx = (dAnchorPxX / w) * tlW
                                        val dAy = -(dAnchorPxY / h) * tlH
                                        val nextAx = (old.anchorX + dAx).coerceIn(-tlW, tlW)
                                        val nextAy = (old.anchorY + dAy).coerceIn(-tlH, tlH)
                                        val appliedDAxPx = ((nextAx - old.anchorX) / tlW) * w
                                        val appliedDAyPx = -((nextAy - old.anchorY) / tlH) * h
                                        val compDPosPxX = (appliedDAxPx * safeZx) * cosR - (appliedDAyPx * safeZy) * sinR
                                        val compDPosPxY = (appliedDAxPx * safeZx) * sinR + (appliedDAyPx * safeZy) * cosR
                                        val nextPosX = (old.positionX + (compDPosPxX / w) * tlW).coerceIn(-tlW * 2f, tlW * 2f)
                                        val nextPosY = (old.positionY - (compDPosPxY / h) * tlH).coerceIn(-tlH * 2f, tlH * 2f)
                                        old.copy(
                                            transformEnabled = true,
                                            anchorX = nextAx,
                                            anchorY = nextAy,
                                            positionX = nextPosX,
                                            positionY = nextPosY
                                        )
                                    }
                                }
                                SpatialDragTarget.TRANSFORM_MOVE -> {
                                    val dxTl = (dx / w) * tlW
                                    val dyTl = -(dy / h) * tlH
                                    upd(curClipId) { old ->
                                        old.copy(
                                            transformEnabled = true,
                                            positionX = (old.positionX + dxTl).coerceIn(-tlW * 1.5f, tlW * 1.5f),
                                            positionY = (old.positionY + dyTl).coerceIn(-tlH * 1.5f, tlH * 1.5f)
                                        )
                                    }
                                }
                                SpatialDragTarget.CROP_LEFT, SpatialDragTarget.CROP_TL, SpatialDragTarget.CROP_BL -> {
                                    val cropBounds = computeCropScreenBounds(curProps, w, h, tlW, tlH)
                                    val cScaleX = cropBounds[4].coerceAtLeast(0.05f)
                                    val cScaleY = cropBounds[5].coerceAtLeast(0.05f)
                                    val dL = (dx / (w * cScaleX)) * tlW
                                    val dY = (dy / (h * cScaleY)) * tlH
                                    upd(curClipId) { old ->
                                        val maxX = (tlW - old.cropRight - 16f).coerceAtLeast(0f)
                                        val maxT = (tlH - old.cropBottom - 16f).coerceAtLeast(0f)
                                        val maxB = (tlH - old.cropTop - 16f).coerceAtLeast(0f)
                                        old.copy(
                                            croppingEnabled = true,
                                            cropLeft = (old.cropLeft + dL).coerceIn(0f, maxX),
                                            cropTop = if (target == SpatialDragTarget.CROP_TL) (old.cropTop + dY).coerceIn(0f, maxT) else old.cropTop,
                                            cropBottom = if (target == SpatialDragTarget.CROP_BL) (old.cropBottom - dY).coerceIn(0f, maxB) else old.cropBottom
                                        )
                                    }
                                }
                                SpatialDragTarget.CROP_RIGHT, SpatialDragTarget.CROP_TR, SpatialDragTarget.CROP_BR -> {
                                    val cropBounds = computeCropScreenBounds(curProps, w, h, tlW, tlH)
                                    val cScaleX = cropBounds[4].coerceAtLeast(0.05f)
                                    val cScaleY = cropBounds[5].coerceAtLeast(0.05f)
                                    val dR = -(dx / (w * cScaleX)) * tlW
                                    val dY = (dy / (h * cScaleY)) * tlH
                                    upd(curClipId) { old ->
                                        val maxX = (tlW - old.cropLeft - 16f).coerceAtLeast(0f)
                                        val maxT = (tlH - old.cropBottom - 16f).coerceAtLeast(0f)
                                        val maxB = (tlH - old.cropTop - 16f).coerceAtLeast(0f)
                                        old.copy(
                                            croppingEnabled = true,
                                            cropRight = (old.cropRight + dR).coerceIn(0f, maxX),
                                            cropTop = if (target == SpatialDragTarget.CROP_TR) (old.cropTop + dY).coerceIn(0f, maxT) else old.cropTop,
                                            cropBottom = if (target == SpatialDragTarget.CROP_BR) (old.cropBottom - dY).coerceIn(0f, maxB) else old.cropBottom
                                        )
                                    }
                                }
                                SpatialDragTarget.CROP_TOP -> {
                                    val cropBounds = computeCropScreenBounds(curProps, w, h, tlW, tlH)
                                    val cScaleY = cropBounds[5].coerceAtLeast(0.05f)
                                    val dT = (dy / (h * cScaleY)) * tlH
                                    upd(curClipId) { old ->
                                        val maxT = (tlH - old.cropBottom - 16f).coerceAtLeast(0f)
                                        old.copy(croppingEnabled = true, cropTop = (old.cropTop + dT).coerceIn(0f, maxT))
                                    }
                                }
                                SpatialDragTarget.CROP_BOTTOM -> {
                                    val cropBounds = computeCropScreenBounds(curProps, w, h, tlW, tlH)
                                    val cScaleY = cropBounds[5].coerceAtLeast(0.05f)
                                    val dB = -(dy / (h * cScaleY)) * tlH
                                    upd(curClipId) { old ->
                                        val maxB = (tlH - old.cropTop - 16f).coerceAtLeast(0f)
                                        old.copy(croppingEnabled = true, cropBottom = (old.cropBottom + dB).coerceIn(0f, maxB))
                                    }
                                }
                                SpatialDragTarget.DZ_START_MOVE -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    upd(curClipId) { old ->
                                        val span = min(
                                            old.dynamicZoomStartRight - old.dynamicZoomStartLeft,
                                            old.dynamicZoomStartBottom - old.dynamicZoomStartTop
                                        ).coerceIn(0.08f, 1f)
                                        val nl = (old.dynamicZoomStartLeft + ndx).coerceIn(0f, 1f - span)
                                        val nt = (old.dynamicZoomStartTop + ndy).coerceIn(0f, 1f - span)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomStartLeft = nl,
                                            dynamicZoomStartTop = nt,
                                            dynamicZoomStartRight = nl + span,
                                            dynamicZoomStartBottom = nt + span
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_START_TL -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    val delta = if (abs(ndx) >= abs(ndy)) -ndx else -ndy
                                    upd(curClipId) { old ->
                                        val anchorR = old.dynamicZoomStartRight.coerceIn(0.08f, 1f)
                                        val anchorB = old.dynamicZoomStartBottom.coerceIn(0.08f, 1f)
                                        val maxSpan = min(anchorR, anchorB).coerceAtLeast(0.08f)
                                        val curSpan = min(anchorR - old.dynamicZoomStartLeft, anchorB - old.dynamicZoomStartTop).coerceIn(0.08f, maxSpan)
                                        val nextSpan = (curSpan + delta).coerceIn(0.08f, maxSpan)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomStartLeft = anchorR - nextSpan,
                                            dynamicZoomStartTop = anchorB - nextSpan,
                                            dynamicZoomStartRight = anchorR,
                                            dynamicZoomStartBottom = anchorB
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_START_TR -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    val delta = if (abs(ndx) >= abs(ndy)) ndx else -ndy
                                    upd(curClipId) { old ->
                                        val anchorL = old.dynamicZoomStartLeft.coerceIn(0f, 0.92f)
                                        val anchorB = old.dynamicZoomStartBottom.coerceIn(0.08f, 1f)
                                        val maxSpan = min(1f - anchorL, anchorB).coerceAtLeast(0.08f)
                                        val curSpan = min(old.dynamicZoomStartRight - anchorL, anchorB - old.dynamicZoomStartTop).coerceIn(0.08f, maxSpan)
                                        val nextSpan = (curSpan + delta).coerceIn(0.08f, maxSpan)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomStartLeft = anchorL,
                                            dynamicZoomStartTop = anchorB - nextSpan,
                                            dynamicZoomStartRight = anchorL + nextSpan,
                                            dynamicZoomStartBottom = anchorB
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_START_BL -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    val delta = if (abs(ndx) >= abs(ndy)) -ndx else ndy
                                    upd(curClipId) { old ->
                                        val anchorR = old.dynamicZoomStartRight.coerceIn(0.08f, 1f)
                                        val anchorT = old.dynamicZoomStartTop.coerceIn(0f, 0.92f)
                                        val maxSpan = min(anchorR, 1f - anchorT).coerceAtLeast(0.08f)
                                        val curSpan = min(anchorR - old.dynamicZoomStartLeft, old.dynamicZoomStartBottom - anchorT).coerceIn(0.08f, maxSpan)
                                        val nextSpan = (curSpan + delta).coerceIn(0.08f, maxSpan)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomStartLeft = anchorR - nextSpan,
                                            dynamicZoomStartTop = anchorT,
                                            dynamicZoomStartRight = anchorR,
                                            dynamicZoomStartBottom = anchorT + nextSpan
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_START_BR -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    val delta = if (abs(ndx) >= abs(ndy)) ndx else ndy
                                    upd(curClipId) { old ->
                                        val anchorL = old.dynamicZoomStartLeft.coerceIn(0f, 0.92f)
                                        val anchorT = old.dynamicZoomStartTop.coerceIn(0f, 0.92f)
                                        val maxSpan = min(1f - anchorL, 1f - anchorT).coerceAtLeast(0.08f)
                                        val curSpan = min(old.dynamicZoomStartRight - anchorL, old.dynamicZoomStartBottom - anchorT).coerceIn(0.08f, maxSpan)
                                        val nextSpan = (curSpan + delta).coerceIn(0.08f, maxSpan)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomStartLeft = anchorL,
                                            dynamicZoomStartTop = anchorT,
                                            dynamicZoomStartRight = anchorL + nextSpan,
                                            dynamicZoomStartBottom = anchorT + nextSpan
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_END_MOVE -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    upd(curClipId) { old ->
                                        val span = min(
                                            old.dynamicZoomEndRight - old.dynamicZoomEndLeft,
                                            old.dynamicZoomEndBottom - old.dynamicZoomEndTop
                                        ).coerceIn(0.08f, 1f)
                                        val nl = (old.dynamicZoomEndLeft + ndx).coerceIn(0f, 1f - span)
                                        val nt = (old.dynamicZoomEndTop + ndy).coerceIn(0f, 1f - span)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomEndLeft = nl,
                                            dynamicZoomEndTop = nt,
                                            dynamicZoomEndRight = nl + span,
                                            dynamicZoomEndBottom = nt + span
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_END_TL -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    val delta = if (abs(ndx) >= abs(ndy)) -ndx else -ndy
                                    upd(curClipId) { old ->
                                        val anchorR = old.dynamicZoomEndRight.coerceIn(0.08f, 1f)
                                        val anchorB = old.dynamicZoomEndBottom.coerceIn(0.08f, 1f)
                                        val maxSpan = min(anchorR, anchorB).coerceAtLeast(0.08f)
                                        val curSpan = min(anchorR - old.dynamicZoomEndLeft, anchorB - old.dynamicZoomEndTop).coerceIn(0.08f, maxSpan)
                                        val nextSpan = (curSpan + delta).coerceIn(0.08f, maxSpan)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomEndLeft = anchorR - nextSpan,
                                            dynamicZoomEndTop = anchorB - nextSpan,
                                            dynamicZoomEndRight = anchorR,
                                            dynamicZoomEndBottom = anchorB
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_END_TR -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    val delta = if (abs(ndx) >= abs(ndy)) ndx else -ndy
                                    upd(curClipId) { old ->
                                        val anchorL = old.dynamicZoomEndLeft.coerceIn(0f, 0.92f)
                                        val anchorB = old.dynamicZoomEndBottom.coerceIn(0.08f, 1f)
                                        val maxSpan = min(1f - anchorL, anchorB).coerceAtLeast(0.08f)
                                        val curSpan = min(old.dynamicZoomEndRight - anchorL, anchorB - old.dynamicZoomEndTop).coerceIn(0.08f, maxSpan)
                                        val nextSpan = (curSpan + delta).coerceIn(0.08f, maxSpan)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomEndLeft = anchorL,
                                            dynamicZoomEndTop = anchorB - nextSpan,
                                            dynamicZoomEndRight = anchorL + nextSpan,
                                            dynamicZoomEndBottom = anchorB
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_END_BL -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    val delta = if (abs(ndx) >= abs(ndy)) -ndx else ndy
                                    upd(curClipId) { old ->
                                        val anchorR = old.dynamicZoomEndRight.coerceIn(0.08f, 1f)
                                        val anchorT = old.dynamicZoomEndTop.coerceIn(0f, 0.92f)
                                        val maxSpan = min(anchorR, 1f - anchorT).coerceAtLeast(0.08f)
                                        val curSpan = min(anchorR - old.dynamicZoomEndLeft, old.dynamicZoomEndBottom - anchorT).coerceIn(0.08f, maxSpan)
                                        val nextSpan = (curSpan + delta).coerceIn(0.08f, maxSpan)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomEndLeft = anchorR - nextSpan,
                                            dynamicZoomEndTop = anchorT,
                                            dynamicZoomEndRight = anchorR,
                                            dynamicZoomEndBottom = anchorT + nextSpan
                                        )
                                    }
                                }
                                ViewerDragHandle.DZ_END_BR -> {
                                    val ndx = dx / w
                                    val ndy = dy / h
                                    val delta = if (abs(ndx) >= abs(ndy)) ndx else ndy
                                    upd(curClipId) { old ->
                                        val anchorL = old.dynamicZoomEndLeft.coerceIn(0f, 0.92f)
                                        val anchorT = old.dynamicZoomEndTop.coerceIn(0f, 0.92f)
                                        val maxSpan = min(1f - anchorL, 1f - anchorT).coerceAtLeast(0.08f)
                                        val curSpan = min(old.dynamicZoomEndRight - anchorL, old.dynamicZoomEndBottom - anchorT).coerceIn(0.08f, maxSpan)
                                        val nextSpan = (curSpan + delta).coerceIn(0.08f, maxSpan)
                                        old.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomEndLeft = anchorL,
                                            dynamicZoomEndTop = anchorT,
                                            dynamicZoomEndRight = anchorL + nextSpan,
                                            dynamicZoomEndBottom = anchorT + nextSpan
                                        )
                                    }
                                }
                                SpatialDragTarget.NONE -> Unit
                            }
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas

            if (showTransform) {
                val tlWF = timelineWidth.coerceAtLeast(1).toFloat()
                val tlHF = timelineHeight.coerceAtLeast(1).toFloat()
                val safePosX = props.positionX.takeIf { it.isFinite() } ?: 0f
                val safePosY = props.positionY.takeIf { it.isFinite() } ?: 0f
                val safeAnchX = props.anchorX.takeIf { it.isFinite() } ?: 0f
                val safeAnchY = props.anchorY.takeIf { it.isFinite() } ?: 0f
                val safeZx = props.zoomX.takeIf { it.isFinite() }?.coerceIn(0.05f, 20f) ?: 1f
                val safeZy = props.zoomY.takeIf { it.isFinite() }?.coerceIn(0.05f, 20f) ?: 1f
                val pivX = w * 0.5f + (safeAnchX / tlWF) * w
                val pivY = h * 0.5f - (safeAnchY / tlHF) * h
                val pivScreenX = w * 0.5f + (safePosX / tlWF) * w
                val pivScreenY = h * 0.5f - (safePosY / tlHF) * h
                val rotRad = Math.toRadians((props.rotationAngle.takeIf { it.isFinite() } ?: 0f).toDouble()).toFloat()
                val cosR = cos(rotRad)
                val sinR = sin(rotRad)
                fun mapSrcPt(sx: Float, sy: Float): Offset {
                    val lx = (sx - pivX) * safeZx
                    val ly = (sy - pivY) * safeZy
                    return Offset(
                        pivScreenX + lx * cosR - ly * sinR,
                        pivScreenY + lx * sinR + ly * cosR
                    )
                }

                val tlPt = mapSrcPt(0f, 0f)
                val trPt = mapSrcPt(w, 0f)
                val brPt = mapSrcPt(w, h)
                val blPt = mapSrcPt(0f, h)
                val tmPt = mapSrcPt(w * 0.5f, 0f)
                val rmPt = mapSrcPt(w, h * 0.5f)
                val bmPt = mapSrcPt(w * 0.5f, h)
                val lmPt = mapSrcPt(0f, h * 0.5f)

                val boxPath = Path().apply {
                    moveTo(tlPt.x, tlPt.y)
                    lineTo(trPt.x, trPt.y)
                    lineTo(brPt.x, brPt.y)
                    lineTo(blPt.x, blPt.y)
                    close()
                }
                drawPath(path = boxPath, color = Color.White, style = Stroke(width = 1.5f))

                drawLine(Color(0x44FFFFFF), mapSrcPt(w / 3f, 0f), mapSrcPt(w / 3f, h), 1f)
                drawLine(Color(0x44FFFFFF), mapSrcPt(2f * w / 3f, 0f), mapSrcPt(2f * w / 3f, h), 1f)
                drawLine(Color(0x44FFFFFF), mapSrcPt(0f, h / 3f), mapSrcPt(w, h / 3f), 1f)
                drawLine(Color(0x44FFFFFF), mapSrcPt(0f, 2f * h / 3f), mapSrcPt(w, 2f * h / 3f), 1f)

                val hs = 8f
                val handlePts = listOf(tlPt, tmPt, trPt, lmPt, rmPt, blPt, bmPt, brPt)
                handlePts.forEach { pt ->
                    drawRect(
                        color = Color.White,
                        topLeft = Offset(pt.x - hs * 0.5f, pt.y - hs * 0.5f),
                        size = Size(hs, hs)
                    )
                }

                // Anchor Pivot Crosshair (draggable)
                drawCircle(Color(0xFF4DD0E1), radius = 6f, center = Offset(pivScreenX, pivScreenY), style = Stroke(1.5f))
                drawLine(Color(0xFF4DD0E1), Offset(pivScreenX - 9f, pivScreenY), Offset(pivScreenX + 9f, pivScreenY), 1.4f)
                drawLine(Color(0xFF4DD0E1), Offset(pivScreenX, pivScreenY - 9f), Offset(pivScreenX, pivScreenY + 9f), 1.4f)

                // Top Rotation Stem Handle (rotates with props.rotationAngle around anchor pivot)
                val stemPt = Offset(tmPt.x + 22f * sinR, tmPt.y - 22f * cosR)
                drawLine(Color.White, tmPt, stemPt, 1.6f)
                drawCircle(ResolveColors.CoralRed, radius = 5.5f, center = stemPt)
                drawCircle(Color.White, radius = 5.5f, center = stemPt, style = Stroke(1.2f))
            }

            if (showCrop) {
                val cropBounds = computeCropScreenBounds(
                    p = props,
                    w = w,
                    h = h,
                    tlW = timelineWidth.coerceAtLeast(1).toFloat(),
                    tlH = timelineHeight.coerceAtLeast(1).toFloat()
                )
                val cl = cropBounds[0]
                val ct = cropBounds[1]
                val crBound = cropBounds[2]
                val cbBound = cropBounds[3]
                val cw = (crBound - cl).coerceAtLeast(4f)
                val ch = (cbBound - ct).coerceAtLeast(4f)

                // Dimmed cropped regions clamped cleanly to viewport bounds
                val clampT = ct.coerceIn(0f, h)
                val clampB = cbBound.coerceIn(clampT, h)
                val clampL = cl.coerceIn(0f, w)
                val clampR = crBound.coerceIn(clampL, w)
                if (clampT > 0f) drawRect(Color(0x77000000), Offset(0f, 0f), Size(w, clampT))
                if (clampB < h) drawRect(Color(0x77000000), Offset(0f, clampB), Size(w, h - clampB))
                if (clampL > 0f && clampB > clampT) drawRect(Color(0x77000000), Offset(0f, clampT), Size(clampL, clampB - clampT))
                if (clampR < w && clampB > clampT) drawRect(Color(0x77000000), Offset(clampR, clampT), Size(w - clampR, clampB - clampT))

                drawRect(
                    color = ResolveColors.CoralRed,
                    topLeft = Offset(cl, ct),
                    size = Size(cw, ch),
                    style = Stroke(width = 1.8f)
                )
                val barLen = min(18f, min(cw, ch) * 0.45f).coerceAtLeast(6f)
                val mx = cl + cw * 0.5f
                val my = ct + ch * 0.5f
                // 4 edge bars + 4 corner handles
                drawLine(Color.White, Offset(cl, my - barLen * 0.5f), Offset(cl, my + barLen * 0.5f), 3.5f)
                drawLine(Color.White, Offset(cl + cw, my - barLen * 0.5f), Offset(cl + cw, my + barLen * 0.5f), 3.5f)
                drawLine(Color.White, Offset(mx - barLen * 0.5f, ct), Offset(mx + barLen * 0.5f, ct), 3.5f)
                drawLine(Color.White, Offset(mx - barLen * 0.5f, ct + ch), Offset(mx + barLen * 0.5f, ct + ch), 3.5f)
                listOf(
                    Offset(cl, ct),
                    Offset(cl + cw, ct),
                    Offset(cl, ct + ch),
                    Offset(cl + cw, ct + ch)
                ).forEach { pt ->
                    drawRect(Color.White, Offset(pt.x - 4f, pt.y - 4f), Size(8f, 8f))
                }
            }

            if (showDynamicZoom) {
                val sL = props.dynamicZoomStartLeft * w
                val sT = props.dynamicZoomStartTop * h
                val sW = ((props.dynamicZoomStartRight - props.dynamicZoomStartLeft) * w).coerceAtLeast(12f)
                val sH = ((props.dynamicZoomStartBottom - props.dynamicZoomStartTop) * h).coerceAtLeast(12f)

                val eL = props.dynamicZoomEndLeft * w
                val eT = props.dynamicZoomEndTop * h
                val eW = ((props.dynamicZoomEndRight - props.dynamicZoomEndLeft) * w).coerceAtLeast(12f)
                val eH = ((props.dynamicZoomEndBottom - props.dynamicZoomEndTop) * h).coerceAtLeast(12f)

                val green = Color(0xFF27C956)
                val red = ResolveColors.CoralRed

                drawRect(color = green, topLeft = Offset(sL, sT), size = Size(sW, sH), style = Stroke(width = 2f))
                drawRect(color = green, topLeft = Offset(sL - 5f, sT - 5f), size = Size(10f, 10f))
                drawRect(color = green, topLeft = Offset(sL + sW - 5f, sT - 5f), size = Size(10f, 10f))
                drawRect(color = green, topLeft = Offset(sL - 5f, sT + sH - 5f), size = Size(10f, 10f))
                drawRect(color = green, topLeft = Offset(sL + sW - 5f, sT + sH - 5f), size = Size(10f, 10f))

                drawRect(color = red, topLeft = Offset(eL, eT), size = Size(eW, eH), style = Stroke(width = 2f))
                drawRect(color = red, topLeft = Offset(eL - 5f, eT - 5f), size = Size(10f, 10f))
                drawRect(color = red, topLeft = Offset(eL + eW - 5f, eT - 5f), size = Size(10f, 10f))
                drawRect(color = red, topLeft = Offset(eL - 5f, eT + eH - 5f), size = Size(10f, 10f))
                drawRect(color = red, topLeft = Offset(eL + eW - 5f, eT + eH - 5f), size = Size(10f, 10f))

                // Motion vector line from Start center to End center
                val sCenter = Offset(sL + sW * 0.5f, sT + sH * 0.5f)
                val eCenter = Offset(eL + eW * 0.5f, eT + eH * 0.5f)
                drawLine(Color(0xBBFFFFFF), sCenter, eCenter, 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))
                drawCircle(green, 4f, sCenter)
                drawCircle(red, 4f, eCenter)
            }
        }

        // Floating Dynamic Zoom Swap Button
        if (showDynamicZoom && onUpdateClipProperties != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xCC1A1B1E))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    .clickable {
                        onUpdateClipProperties(clip.id) { old ->
                            old.copy(
                                dynamicZoomEnabled = true,
                                dynamicZoomStartLeft = old.dynamicZoomEndLeft,
                                dynamicZoomStartTop = old.dynamicZoomEndTop,
                                dynamicZoomStartRight = old.dynamicZoomEndRight,
                                dynamicZoomStartBottom = old.dynamicZoomEndBottom,
                                dynamicZoomEndLeft = old.dynamicZoomStartLeft,
                                dynamicZoomEndTop = old.dynamicZoomStartTop,
                                dynamicZoomEndRight = old.dynamicZoomStartRight,
                                dynamicZoomEndBottom = old.dynamicZoomStartBottom
                            )
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Default.SwapHoriz, contentDescription = "Swap Dynamic Zoom", tint = Color.White, modifier = Modifier.size(13.dp))
                Text("Swap Start/End", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }
    }
}
