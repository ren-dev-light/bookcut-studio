/**
 * BookCut Studio — Track-Lane `DrawScope` Rendering & Roller Bracket Graphics (`EditTrackLaneDrawing.kt`).
 *
 * Contains the pure GPU/Canvas drawing pass [drawEditTrackLaneContent] and edit-point indicator renderers
 * ([drawResolveEditPointBracket], [drawResolveTrimCursorBadge]) for the Edit Page timeline:
 * - Highlighted Empty Gap blocks (`#55E05A47` coral tint + `1.5.dp` border).
 * - Viewport-culled Video clips (64x36 filmstrip slices), Audio clips (bipolar/rectified green-teal waveforms),
 *   Subtitle caption blocks, Adjustment/Compound/Multicam color coding, and disabled clip dimming.
 * - Clip header bars with Badges (`FX`, `VFX`, ` grade`, `⇄`), Flags, Markers, Fade-In/Out triangles,
 *   Audio Gain (`-60..+12 dB`) & Video Opacity (`0..100%`) rubber-band curves + keyframe diamonds,
 *   Retime variable-speed ramp dividers & `[100% ▾]` dropdown pill, and `[◇]` / `[∿]` drawer toggles.
 * - Transition overlap pills, translucent `Alt + Drag` duplication ghost, Through-Edit dotted seams,
 *   U-shaped Roller Brackets (`]`, `][`, `[` in Green `#2EE66B`, Dynamic-Trim Yellow `#F4C430`, or
 *   Media-Limit Red `#FF453A`), directional trim/slip/slide cursor pills, and floating rubber-band HUD badges.
 *
 * 【日本語概要】
 * BookCut Studio — トラックレーン `DrawScope` 描画パイプライン＆ローラーブラケット描画 (`EditTrackLaneDrawing.kt`)。
 * エディットページの各トラックレーンにおける高速Canvas描画処理 ([drawEditTrackLaneContent],
 * [drawResolveEditPointBracket], [drawResolveTrimCursorBadge]) を実装します：
 * - 選択された空きギャップ強調矩形、表示範囲カリング済みの映像フィルムストリップ・音声波形・字幕ブロック描画。
 * - クリップヘッダー、フラグ／マーカー、フェードイン／アウト三角形、音声ゲイン (`dB`) ＆映像不透明度 (`%`) ラバーバンド線、
 *   可変速リタイム境界と `[100% ▾]` バッジ、インラインキーフレーム `[◇]` ／カーブ `[∿]` トグルボタン。
 * - トランジションバッジ、`Alt+ドラッグ` 複製ゴースト、スルー編集点線、U字型編集点ローラーブラケット（通常緑・ダイナミックトリム黄・メディア上限赤）、
 *   方向付きトリム／スリップ／スライドカーソルバッジ、およびラバーバンド数値HUDピルを描画します。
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
 * Pure [DrawScope] rendering pass for an Edit Page timeline track lane, drawing gap highlights,
 * clips, filmstrips, waveforms, rubber-band envelopes, transitions, roller brackets, and HUD pills.
 *
 * 【日本語】エディットページの単一トラックレーンにおけるギャップ・クリップ・フィルムストリップ・波形・ラバーバンド・
 * トランジション・ローラーブラケット・HUDピルを一括描画する純粋 [DrawScope] 拡張関数。
 */
internal fun DrawScope.drawEditTrackLaneContent(
    track: TimelineTrack,
    clips: List<TimelineClip>,
    timeline: TimelineModel,
    state: ResolveWorkspaceState,
    pxPerFrame: Float,
    scrollLeftPx: Float,
    viewportWidthPx: Float,
    textMeasurer: TextMeasurer,
    mediaById: Map<String, MediaPoolItem>,
    clipThumbMap: Map<String, ImageBitmap>,
    duplicateGhost: DuplicateClipGhost?,
    hoverPos: Offset?,
    hoveredHit: TrackHoverHitResult?,
    isAltModifierDown: Boolean,
    activeRubberBandHud: RubberBandHudBadge?
) {
        if (size.width <= 2f || size.height <= 4f) return
        val h = size.height
        val bodyH = (h - 4f).coerceAtLeast(0f)
        val visLeft = scrollLeftPx - 96f
        val visRight = scrollLeftPx + viewportWidthPx + 96f

        // 0. Highlighted Empty Space (Gap) Selection (`Color(0x55E05A47)` fill + `1.5.dp` coral border) — 選択中の空きギャップ強調描画
        val selGap = state.selectedTimelineGap
        if (selGap != null && selGap.trackType == track.type && selGap.trackIndex == track.index) {
            val gx0 = (selGap.startFrame * pxPerFrame).coerceAtLeast(0f)
            val gw = ((selGap.endFrame - selGap.startFrame).coerceAtLeast(1L) * pxPerFrame).coerceAtLeast(4f)
            if (gx0 + gw >= visLeft && gx0 <= visRight) {
                drawRoundRect(
                    color = Color(0x55E05A47),
                    topLeft = Offset(gx0, 2f),
                    size = Size(gw, bodyH),
                    cornerRadius = CornerRadius(2f, 2f)
                )
                drawRoundRect(
                    color = ResolveColors.CoralRed,
                    topLeft = Offset(gx0, 2f),
                    size = Size(gw, bodyH),
                    cornerRadius = CornerRadius(2f, 2f),
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }
        }

        clips.forEach { clip ->
            val x0 = clip.recordStartFrame * pxPerFrame
            val w = (clip.durationFrames * pxPerFrame).coerceAtLeast(4f)
            if (x0 + w < visLeft || x0 > visRight) return@forEach

            val isSelected = clip.id in state.selectedTimelineClipIds
            val mediaItem = clip.mediaPoolItemId?.let { mediaById[it] }
            val isAdjustment = clip.generatorType?.equals("Adjustment Clip", ignoreCase = true) == true
            val baseColor = resolveClipColorOrNull(clip.clipColor)
                ?: ResolveColors.ClipColorPalette[clip.clipColor]
                ?: when {
                    isAdjustment -> Color(0xFF7B4B94)
                    mediaItem?.type == MediaItemType.COMPOUND_CLIP -> Color(0xFF3E5B7A)
                    mediaItem?.type == MediaItemType.MULTICAM_CLIP -> Color(0xFF3A6B7C)
                    track.type == TrackType.SUBTITLE -> ResolveColors.SubtitleTrackBar
                    track.type == TrackType.VIDEO -> ResolveColors.VideoTrackBar
                    TrackType.AUDIO == track.type -> ResolveColors.AudioClipFill
                    else -> ResolveColors.VideoTrackBar
                }
            val bodyAlpha = if (clip.enabled && track.isEnabled) 0.88f else 0.35f

            // Clip Body
            drawRoundRect(
                color = baseColor.copy(alpha = bodyAlpha),
                topLeft = Offset(x0, 2f),
                size = Size(w, bodyH),
                cornerRadius = CornerRadius(3f, 3f)
            )

            // Top Header Strip on Clips (tinted blue-steel when Retime Controls `Ctrl+R` active!)
            val headerH = min(14f, h * 0.34f).coerceAtLeast(0f)
            drawRect(
                color = if (clip.showRetimeControls) Color(0xAA163854) else Color(0x45000000),
                topLeft = Offset(x0, 2f),
                size = Size(w, headerH)
            )

            // Time-Varied Filmstrip Thumbnails on Video Clips honoring `state.timelineThumbnailMode` ("Film", "HeadTail", "Head", "Off")
            var thumbReservedW = 0f
            val thumbMode = state.timelineThumbnailMode
            if (thumbMode != "Off" && track.type == TrackType.VIDEO && clip.mediaPoolItemId != null && w >= 44f && h >= 28f) {
                val dur = clip.durationFrames.coerceAtLeast(1L)
                val startSrcF = clip.sourceStartFrame.coerceAtLeast(0L)
                val startBmp = clipThumbMap["${clip.mediaPoolItemId}_${clip.activeMulticamVideoAngle}_$startSrcF"]
                if (startBmp != null) {
                    val dstH = (h - headerH - 6f).roundToInt().coerceAtLeast(12)
                    val singleW = ((dstH * 16f / 9f).roundToInt()).coerceIn(16, (w - 8f).roundToInt().coerceAtLeast(16))
                    val dstY = (headerH + 3f).roundToInt()

                    when (thumbMode) {
                        "Head" -> {
                            drawImage(
                                image = startBmp,
                                dstOffset = IntOffset((x0 + 3f).roundToInt(), dstY),
                                dstSize = IntSize(singleW, dstH),
                                alpha = bodyAlpha
                            )
                            thumbReservedW = singleW.toFloat() + 4f
                        }
                        "HeadTail" -> {
                            drawImage(
                                image = startBmp,
                                dstOffset = IntOffset((x0 + 3f).roundToInt(), dstY),
                                dstSize = IntSize(singleW, dstH),
                                alpha = bodyAlpha
                            )
                            thumbReservedW = singleW.toFloat() + 4f
                            if (w >= singleW * 2.15f) {
                                val endFrame = clip.computeSourceFrameAt((clip.recordEndFrame - 1L).coerceAtLeast(clip.recordStartFrame))
                                val endBmp = clipThumbMap["${clip.mediaPoolItemId}_${clip.activeMulticamVideoAngle}_$endFrame"] ?: startBmp
                                drawImage(
                                    image = endBmp,
                                    dstOffset = IntOffset((x0 + w - singleW - 3f).roundToInt(), dstY),
                                    dstSize = IntSize(singleW, dstH),
                                    alpha = bodyAlpha * 0.88f
                                )
                            }
                        }
                        else -> {
                            // "Film": continuous viewport-culled filmstrip tiles across the clip width
                            val sampleCandidates = listOf(
                                startSrcF,
                                clip.computeSourceFrameAt(clip.recordStartFrame + dur / 4L),
                                clip.computeSourceFrameAt(clip.recordStartFrame + dur / 2L),
                                clip.computeSourceFrameAt(clip.recordStartFrame + (dur * 3L) / 4L),
                                clip.computeSourceFrameAt((clip.recordEndFrame - 1L).coerceAtLeast(clip.recordStartFrame))
                            )
                            val tileStep = singleW.toFloat().coerceAtLeast(16f)
                            val clipInnerStart = x0 + 3f
                            val clipInnerEnd = (x0 + w - 3f).coerceAtLeast(clipInnerStart + 2f)
                            val firstTileIdx = if (clipInnerStart < visLeft) {
                                floor((visLeft - clipInnerStart) / tileStep).toInt().coerceAtLeast(0)
                            } else 0
                            var tx = clipInnerStart + firstTileIdx * tileStep
                            while (tx < clipInnerEnd && tx <= visRight) {
                                val drawTileW = min(tileStep, clipInnerEnd - tx).roundToInt().coerceAtLeast(1)
                                if (drawTileW >= 4) {
                                    val frac = ((tx - x0) / w.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    val tlSampleF = clip.recordStartFrame + (frac * dur.toFloat()).roundToLong()
                                    val targetSrcF = clip.computeSourceFrameAt(tlSampleF)
                                    val bestSampleF = sampleCandidates.minByOrNull { abs(it - targetSrcF) } ?: startSrcF
                                    val tileBmp = clipThumbMap["${clip.mediaPoolItemId}_${clip.activeMulticamVideoAngle}_$bestSampleF"] ?: startBmp
                                    drawImage(
                                        image = tileBmp,
                                        srcOffset = IntOffset.Zero,
                                        srcSize = IntSize(
                                            ((drawTileW.toFloat() / tileStep) * tileBmp.width).roundToInt().coerceIn(1, tileBmp.width),
                                            tileBmp.height
                                        ),
                                        dstOffset = IntOffset(tx.roundToInt(), dstY),
                                        dstSize = IntSize(drawTileW, dstH),
                                        alpha = bodyAlpha * 0.86f,
                                        filterQuality = FilterQuality.Low
                                    )
                                }
                                tx += tileStep
                            }
                            thumbReservedW = singleW.toFloat() + 4f
                        }
                    }
                }
            }

            // Real Decoded Audio Waveform on Audio Clips (viewport-culled & honoring `state.showAudioWaveforms`!)
            if (state.showAudioWaveforms && track.type == TrackType.AUDIO && w > 10f) {
                val envelope = AudioWaveformCache.getCachedEnvelope(mediaItem)
                val barStep = 3.5f
                val totalBars = ((w - 4f) / barStep).toInt().coerceAtLeast(1)
                val startBar = if (x0 + 2f < visLeft) {
                    floor((visLeft - (x0 + 2f)) / barStep).toInt().coerceAtLeast(0)
                } else 0
                val endBar = min(
                    totalBars - 1,
                    floor((min(x0 + w - 2f, visRight) - (x0 + 2f)) / barStep).toInt()
                )
                val midY = 2f + headerH + (bodyH - headerH) * 0.52f
                val maxAmp = ((bodyH - headerH) * 0.44f).coerceAtLeast(1.5f)

                for (bIdx in startBar..endBar) {
                    val wx = x0 + 2f + bIdx * barStep
                    val normAmp = AudioWaveformCache.sampleClipBarHeight(
                        envelope = envelope,
                        clip = clip,
                        mediaItem = mediaItem,
                        barIndex = bIdx,
                        totalBars = totalBars
                    )
                    val amp = (normAmp * maxAmp).coerceIn(1f, maxAmp)
                    drawLine(
                        color = ResolveColors.AudioWaveform.copy(alpha = if (clip.enabled && track.isEnabled) 0.85f else 0.35f),
                        start = Offset(wx, midY - amp),
                        end = Offset(wx, midY + amp),
                        strokeWidth = 1.6f
                    )
                }
            }

            // Fade In / Fade Out Envelopes & Top-Corner Handles
            if (clip.properties.fadeInFrames > 0L) {
                val fw = (clip.properties.fadeInFrames * pxPerFrame).coerceIn(0f, w)
                val fPath = Path().apply {
                    moveTo(x0, 2f)
                    lineTo(x0 + fw, 2f)
                    lineTo(x0, h - 2f)
                    close()
                }
                drawPath(fPath, Color(0x55000000))
                drawLine(Color.White.copy(alpha = 0.8f), Offset(x0, h - 2f), Offset(x0 + fw, 2f), 1.2f)
            }
            if (clip.properties.fadeOutFrames > 0L) {
                val fw = (clip.properties.fadeOutFrames * pxPerFrame).coerceIn(0f, w)
                val fPath = Path().apply {
                    moveTo(x0 + w - fw, 2f)
                    lineTo(x0 + w, 2f)
                    lineTo(x0 + w, h - 2f)
                    close()
                }
                drawPath(fPath, Color(0x55000000))
                drawLine(Color.White.copy(alpha = 0.8f), Offset(x0 + w - fw, 2f), Offset(x0 + w, h - 2f), 1.2f)
            }
            val isClipHovered = hoveredHit?.primaryClipId == clip.id ||
                hoveredHit?.outgoingClipId == clip.id ||
                hoveredHit?.incomingClipId == clip.id
            if ((isSelected || isClipHovered || clip.properties.fadeInFrames > 0L || clip.properties.fadeOutFrames > 0L) &&
                w >= 36f && track.type != TrackType.SUBTITLE
            ) {
                val maxInPx = ((clip.durationFrames - clip.properties.fadeOutFrames).coerceAtLeast(0L) * pxPerFrame).coerceAtMost(w)
                val maxOutPx = ((clip.durationFrames - clip.properties.fadeInFrames).coerceAtLeast(0L) * pxPerFrame).coerceAtMost(w)
                val fInX = x0 + (clip.properties.fadeInFrames * pxPerFrame).coerceIn(0f, maxInPx)
                val fOutX = x0 + w - (clip.properties.fadeOutFrames * pxPerFrame).coerceIn(0f, maxOutPx)
                val isHoverFadeIn = hoveredHit?.primaryClipId == clip.id &&
                    hoveredHit.kind == TimelinePointerZoneKind.FADE_IN_HANDLE
                val isHoverFadeOut = hoveredHit?.primaryClipId == clip.id &&
                    hoveredHit.kind == TimelinePointerZoneKind.FADE_OUT_HANDLE
                drawRect(
                    color = if (isHoverFadeIn) Color(0xFF5FC9F8) else Color.White,
                    topLeft = Offset(fInX - if (isHoverFadeIn) 3f else 2f, 2.5f),
                    size = Size(if (isHoverFadeIn) 6f else 4.5f, if (isHoverFadeIn) 8f else 6.5f)
                )
                drawRect(
                    color = if (isHoverFadeOut) Color(0xFF5FC9F8) else Color.White,
                    topLeft = Offset(fOutX - if (isHoverFadeOut) 3f else 2.5f, 2.5f),
                    size = Size(if (isHoverFadeOut) 6f else 4.5f, if (isHoverFadeOut) 8f else 6.5f)
                )
            }

            // On-Clip Audio Volume Line (`-60..+12 dB`) & Video Opacity Line (`0..100%`) + Keyframe Diamonds — クリップ上の音量(dB)／不透明度(%)ラバーバンド線＆キーフレームひし形描画
            if (w >= 12f && (track.type == TrackType.AUDIO || track.type == TrackType.VIDEO)) {
                val rbSpec = resolveClipRubberBandSpec(clip, track.type, h)
                if (rbSpec != null) {
                    val lineColor = if (track.type == TrackType.AUDIO) {
                        Color(0xFFEAF6FF).copy(
                            alpha = if (isSelected || isClipHovered || rbSpec.points.isNotEmpty()) 0.92f else 0.72f
                        )
                    } else {
                        Color(0xFFD8EEFF).copy(
                            alpha = if (isSelected || isClipHovered || rbSpec.points.isNotEmpty() || clip.properties.opacity < 99.9f) 0.85f else 0.42f
                        )
                    }
                    val strokeW = if (track.type == TrackType.AUDIO) 1.5f else 1.25f
                    if (rbSpec.points.isEmpty()) {
                        val yLine = rubberBandValueToY(rbSpec, rbSpec.staticVal)
                        drawLine(
                            color = lineColor,
                            start = Offset(x0 + 2f, yLine),
                            end = Offset(x0 + w - 2f, yLine),
                            strokeWidth = strokeW
                        )
                    } else {
                        val cPath = Path().apply {
                            val firstY = rubberBandValueToY(rbSpec, rbSpec.points.first().value)
                            moveTo(x0 + 2f, firstY)
                            rbSpec.points.forEach { kp ->
                                val kx = (x0 + kp.frameOffset * pxPerFrame).coerceIn(x0 + 2f, x0 + w - 2f)
                                val ky = rubberBandValueToY(rbSpec, kp.value)
                                lineTo(kx, ky)
                            }
                            val lastY = rubberBandValueToY(rbSpec, rbSpec.points.last().value)
                            lineTo(x0 + w - 2f, lastY)
                        }
                        drawPath(cPath, color = lineColor, style = Stroke(width = strokeW))
                        rbSpec.points.forEach { kp ->
                            val kx = x0 + kp.frameOffset * pxPerFrame
                            if (kx in (x0 + 2f)..(x0 + w - 2f)) {
                                val ky = rubberBandValueToY(rbSpec, kp.value)
                                val dPath = Path().apply {
                                    moveTo(kx, ky - 3.6f)
                                    lineTo(kx + 3.6f, ky)
                                    lineTo(kx, ky + 3.6f)
                                    lineTo(kx - 3.6f, ky)
                                    close()
                                }
                                drawPath(dPath, Color(0xFF5FC9F8))
                                drawPath(dPath, Color.White, style = Stroke(width = 0.9f))
                            }
                        }
                    }
                }
            }

            // Retime SpeedPoint Variable-Speed Ramp Dividers & Per-Segment Speed Labels (`Ctrl+R`)
            val safeSpeed = clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f
            val interiorSp = clip.speedPoints.filter { it.timelineOffsetFrames > 0L }.sortedBy { it.timelineOffsetFrames }
            if (interiorSp.isNotEmpty()) {
                interiorSp.forEach { sp ->
                    val sx = x0 + sp.timelineOffsetFrames * pxPerFrame
                    if (sx in (x0 + 2f)..(x0 + w - 2f)) {
                        drawLine(Color(0xFF5FC9F8), Offset(sx, 2f), Offset(sx, h - 2f), 1.6f)
                        drawCircle(Color(0xFF5FC9F8), radius = 3.2f, center = Offset(sx, 8f))
                    }
                }
                val segCount = interiorSp.size + 1
                val segPillY = (headerH + 2.5f).coerceAtMost((h - 13f).coerceAtLeast(2.5f))
                for (sIdx in 0 until segCount) {
                    val segStartOff = if (sIdx == 0) 0L else interiorSp[sIdx - 1].timelineOffsetFrames
                    val segEndOff = if (sIdx < interiorSp.size) interiorSp[sIdx].timelineOffsetFrames else clip.durationFrames
                    val segSpd = if (sIdx == 0) {
                        safeSpeed
                    } else {
                        interiorSp[sIdx - 1].speedPercent.takeIf { it.isFinite() } ?: 100f
                    }
                    val segX0 = (x0 + segStartOff * pxPerFrame).coerceIn(x0, x0 + w)
                    val segX1 = (x0 + segEndOff * pxPerFrame).coerceIn(segX0, x0 + w)
                    val segW = segX1 - segX0
                    if (segW >= 22f) {
                        val segText = "${segSpd.roundToInt()}%"
                        val pillW = min(segW - 4f, max(20f, segText.length * 5.6f + 6f))
                        val pillX = segX0 + (segW - pillW) * 0.5f
                        drawRoundRect(
                            color = Color(0xCC132B40),
                            topLeft = Offset(pillX, segPillY),
                            size = Size(pillW, 11f),
                            cornerRadius = CornerRadius(2f, 2f)
                        )
                        drawRoundRect(
                            color = Color(0x995FC9F8),
                            topLeft = Offset(pillX, segPillY),
                            size = Size(pillW, 11f),
                            cornerRadius = CornerRadius(2f, 2f),
                            style = Stroke(width = 0.7f)
                        )
                        safeDrawText(
                            textMeasurer = textMeasurer,
                            text = segText,
                            topLeft = Offset(pillX + 3f, segPillY - 0.5f),
                            style = TextStyle(
                                color = Color(0xFF9BE0FF),
                                fontSize = 7.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            maxWidthPx = (pillW - 4f).coerceAtLeast(8f)
                        )
                    }
                }
            }

            // Clickable `[100% ▾]` Retime Dropdown Badge on Header (`when showRetimeControls == true`)
            var retimeBadgeReservedW = 0f
            if (clip.showRetimeControls && w >= 38f) {
                val headerActiveSpd = if (clip.speedPoints.isNotEmpty()) {
                    TimelineEditEngine.activeSegmentSpeedAtFrame(clip, timeline.playheadFrame)
                } else {
                    safeSpeed
                }
                val badgeText = "${headerActiveSpd.roundToInt()}%${if (clip.properties.reverseSpeed) " REV" else ""} ▾"
                val badgeW = min(56f, w * 0.5f).coerceAtLeast(32f)
                val badgeX1 = x0 + w - 3f
                val badgeX0 = (badgeX1 - badgeW).coerceAtLeast(x0 + 2f)
                val badgeH = (headerH - 2f).coerceAtLeast(11f)
                drawRoundRect(
                    color = Color(0xDD1A4A6E),
                    topLeft = Offset(badgeX0, 2.5f),
                    size = Size(badgeX1 - badgeX0, badgeH),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )
                drawRoundRect(
                    color = Color(0xFF5FC9F8),
                    topLeft = Offset(badgeX0, 2.5f),
                    size = Size(badgeX1 - badgeX0, badgeH),
                    cornerRadius = CornerRadius(2.5f, 2.5f),
                    style = Stroke(width = 0.8f)
                )
                safeDrawText(
                    textMeasurer = textMeasurer,
                    text = badgeText,
                    topLeft = Offset(badgeX0 + 3f, 2f),
                    style = TextStyle(
                        color = Color(0xFF9BE0FF),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxWidthPx = (badgeX1 - badgeX0 - 4f).coerceAtLeast(10f)
                )
                retimeBadgeReservedW = (badgeX1 - badgeX0) + 6f
            }

            // `PRX` / `PRX OFF` / `PRX…` / `OPT` Badge Pill on Edit Timeline Clip Blocks
            val flagsReservedW = if (clip.flags.isNotEmpty()) (clip.flags.take(3).size * 7f + 4f) else 0f
            var proxyBadgeReservedW = 0f
            if (mediaItem != null && track.type != TrackType.SUBTITLE && w >= 52f) {
                val proxiesDisabledGlobally = state.activeProject.settings.proxyHandlingModeEnum == ProxyHandlingMode.DISABLE_ALL_PROXIES
                val hasProxy = !mediaItem.proxyFilePath.isNullOrBlank() || mediaItem.proxyStatus.equals("Available", ignoreCase = true)
                val isGenProxy = mediaItem.proxyStatus.equals("Generating", ignoreCase = true)
                val hasOpt = !mediaItem.optimizedMediaFilePath.isNullOrBlank() || mediaItem.optimizedMediaStatus.equals("Available", ignoreCase = true)
                if (hasProxy || isGenProxy || hasOpt) {
                    val prxText = when {
                        isGenProxy -> "PRX…"
                        hasProxy && proxiesDisabledGlobally -> "PRX OFF"
                        hasProxy -> "PRX"
                        else -> "OPT"
                    }
                    val prxBg = when {
                        isGenProxy -> Color(0xFFD97706)
                        hasProxy && proxiesDisabledGlobally -> Color(0xCC383B42)
                        hasProxy -> Color(0xCC6D28D9)
                        else -> Color(0xCC0284C7)
                    }
                    val prxPillW = if (prxText.length > 4) 38f else 24f
                    val prxPillH = (headerH - 2f).coerceAtLeast(10.5f)
                    val prxX1 = x0 + w - 4f - retimeBadgeReservedW - flagsReservedW
                    val prxX0 = prxX1 - prxPillW
                    if (prxX0 >= x0 + 18f) {
                        drawRoundRect(
                            color = prxBg,
                            topLeft = Offset(prxX0, 2.5f),
                            size = Size(prxPillW, prxPillH),
                            cornerRadius = CornerRadius(2f, 2f)
                        )
                        safeDrawText(
                            textMeasurer = textMeasurer,
                            text = prxText,
                            topLeft = Offset(prxX0 + 3f, 2f),
                            style = TextStyle(
                                color = if (proxiesDisabledGlobally && !isGenProxy) ResolveColors.TextMuted else Color.White,
                                fontSize = 7.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            ),
                            maxWidthPx = prxPillW - 2f
                        )
                        proxyBadgeReservedW = prxPillW + 4f
                    }
                }
            }

            // Clip Title / Subtitle Text / Multicam / Compound / Speed Badge
            if (w >= 20f) {
                val typePrefix = when {
                    mediaItem?.type == MediaItemType.COMPOUND_CLIP -> "[CMP] "
                    mediaItem?.type == MediaItemType.MULTICAM_CLIP -> {
                        val dispAngle = if (track.type == TrackType.AUDIO) {
                            clip.activeMulticamAudioAngle
                        } else {
                            clip.activeMulticamVideoAngle
                        }
                        "[MC A${dispAngle + 1}] "
                    }
                    isAdjustment -> "[ADJ] "
                    else -> ""
                }
                val speedSuffix = if (!clip.showRetimeControls && (abs(safeSpeed - 100f) >= 0.5f || clip.properties.reverseSpeed)) {
                    " [${safeSpeed.roundToInt()}%${if (clip.properties.reverseSpeed) " REV" else ""}]"
                } else ""
                val displayLabel = typePrefix + when {
                    track.type == TrackType.SUBTITLE -> clip.properties.textContent.ifBlank { clip.name }
                    clip.generatorType != null && clip.properties.textContent.isNotBlank() ->
                        "${clip.name}: ${clip.properties.textContent.replace('\n', ' ')}"
                    else -> clip.name
                } + speedSuffix

                val pinnedX = max(x0 + 4f, scrollLeftPx + 4f)
                val availW = (x0 + w - pinnedX - 4f - retimeBadgeReservedW - flagsReservedW - proxyBadgeReservedW)
                if (availW >= 12f) {
                    safeDrawText(
                        textMeasurer = textMeasurer,
                        text = displayLabel,
                        topLeft = Offset(pinnedX, 2f),
                        style = TextStyle(
                            color = Color.White.copy(alpha = if (clip.enabled && track.isEnabled) 0.95f else 0.5f),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxWidthPx = availW
                    )
                }
                if (thumbReservedW > 0f && w - thumbReservedW > 36f && clip.effects.isNotEmpty()) {
                    val fxX = x0 + thumbReservedW + 5f
                    val fxY = headerH + 4f
                    drawRoundRect(
                        color = Color(0xBB101216),
                        topLeft = Offset(fxX - 2f, fxY),
                        size = Size(30f, 11f),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                    safeDrawText(
                        textMeasurer = textMeasurer,
                        text = "FX(${clip.effects.size})",
                        topLeft = Offset(fxX, fxY - 0.5f),
                        style = TextStyle(
                            color = ResolveColors.CoralRed,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxWidthPx = (w - thumbReservedW - 8f)
                    )
                }
            }

            // Clip Flags & Clip Markers
            clip.flags.take(3).forEachIndexed { fIdx, flagColor ->
                val fc = resolveClipColorOrNull(flagColor)
                    ?: ResolveColors.MarkerColorPalette[flagColor]
                    ?: Color(0xFF4FC3F7)
                drawRect(fc, Offset(x0 + w - retimeBadgeReservedW - 10f - fIdx * 7f, 4f), Size(5f, 6f))
            }
            clip.markers.forEach { cm ->
                val mx = x0 + cm.frameId * pxPerFrame
                if (mx in x0..(x0 + w)) {
                    val mc = ResolveColors.MarkerColorPalette[cm.color] ?: Color(0xFF4FC3F7)
                    drawCircle(mc, radius = 3.5f, center = Offset(mx, headerH * 0.6f))
                }
            }

            // Inline Keyframe Diamonds Track (`[◇]`) & Bottom-Right `[◇][∿]` Quick Toggles
            val hasAnyKfs = clip.keyframes.values.any { it.isNotEmpty() }
            if (clip.showInlineKeyframes || hasAnyKfs) {
                val kfBarY = h - 9f
                drawRect(Color(0x88101216), Offset(x0, kfBarY - 4f), Size(w, 10f))
                clip.keyframes.values.flatten().forEach { kp ->
                    val kx = x0 + kp.frameOffset * pxPerFrame
                    if (kx in (x0 + 2f)..(x0 + w - 2f)) {
                        val dPath = Path().apply {
                            moveTo(kx, kfBarY - 3.5f)
                            lineTo(kx + 3.5f, kfBarY)
                            lineTo(kx, kfBarY + 3.5f)
                            lineTo(kx - 3.5f, kfBarY)
                            close()
                        }
                        drawPath(dPath, Color.White)
                    }
                }
            }

            if ((isSelected || hasAnyKfs || clip.showInlineCurves) && w >= 56f && track.type != TrackType.SUBTITLE) {
                val badgeY = h - 14f
                drawRoundRect(
                    color = if (clip.showInlineKeyframes) ResolveColors.CoralRed else Color(0xAA181A20),
                    topLeft = Offset(x0 + w - 33f, badgeY),
                    size = Size(14f, 11f),
                    cornerRadius = CornerRadius(2f, 2f)
                )
                safeDrawText(
                    textMeasurer = textMeasurer,
                    text = "◇",
                    topLeft = Offset(x0 + w - 30f, badgeY - 1f),
                    style = TextStyle(color = Color.White, fontSize = 8.sp),
                    maxWidthPx = 12f
                )
                drawRoundRect(
                    color = if (clip.showInlineCurves) ResolveColors.CoralRed else Color(0xAA181A20),
                    topLeft = Offset(x0 + w - 17f, badgeY),
                    size = Size(14f, 11f),
                    cornerRadius = CornerRadius(2f, 2f)
                )
                safeDrawText(
                    textMeasurer = textMeasurer,
                    text = "∿",
                    topLeft = Offset(x0 + w - 14f, badgeY - 1f),
                    style = TextStyle(color = Color.White, fontSize = 8.sp),
                    maxWidthPx = 12f
                )
            }

            // Selection Border (#E64B3D Coral Red; Yellow when in Dynamic Trim; Blue in Trim!)
            val selStrokeColor = when {
                !isSelected -> Color(0x88101014)
                state.editToolMode == EditToolMode.DYNAMIC_TRIM -> Color(0xFFF4C430)
                state.editToolMode == EditToolMode.TRIM -> Color(0xFF5FC9F8)
                else -> ResolveColors.CoralRed
            }
            drawRoundRect(
                color = selStrokeColor,
                topLeft = Offset(x0, 2f),
                size = Size(w, bodyH),
                cornerRadius = CornerRadius(3f, 3f),
                style = Stroke(width = if (isSelected) 2f else 1f)
            )
        }

        // 1.25. Dedicated Transition Badge Pass (drawn AFTER all clips and borders on this lane!) — 全クリップ枠線の上層に描画するトランジションバッジ専用パス
        if (clips.isNotEmpty()) {
            val sortedTrClips = clips.sortedBy { it.recordStartFrame }
            val badgeH = (bodyH * 0.52f).coerceIn(14f, 24f).coerceAtMost((bodyH - 2f).coerceAtLeast(10f))
            val badgeY = 2f + (bodyH - badgeH) * 0.5f
            fun drawEditTransitionBadge(
                tr: TransitionSpec,
                cutFrame: Long,
                standaloneEnd: Boolean,
                hasPartner: Boolean,
                ownerId: String
            ) {
                val cutX = cutFrame * pxPerFrame
                val trW = (tr.durationFrames * pxPerFrame).coerceAtLeast(20f)
                val alignLower = tr.alignment.trim().lowercase(Locale.US)
                val badgeX = when {
                    standaloneEnd && !hasPartner -> cutX - trW
                    !hasPartner && cutFrame == 0L -> cutX
                    alignLower == "left" || alignLower.startsWith("start") -> cutX
                    alignLower == "right" || alignLower.startsWith("end") -> cutX - trW
                    else -> cutX - trW * 0.5f
                }
                if (badgeX + trW < visLeft || badgeX > visRight) return
                val isEpActive = state.selectedEditPoint?.let { ep ->
                    ep.trackType == track.type &&
                        ep.trackIndex == track.index &&
                        abs(ep.cutFrame - cutFrame) <= 2L
                } == true
                val isActiveTr = isEpActive || ownerId in state.selectedTimelineClipIds
                val borderColor = if (isActiveTr) ResolveColors.CoralRed else Color(0xEEFFFFFF)
                drawRoundRect(
                    color = Color(0xD8262932),
                    topLeft = Offset(badgeX, badgeY),
                    size = Size(trW, badgeH),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                drawLine(
                    color = Color(0xAAFFFFFF),
                    start = Offset(badgeX + 2f, badgeY + 2f),
                    end = Offset(badgeX + trW - 2f, badgeY + badgeH - 2f),
                    strokeWidth = 1.1f
                )
                drawLine(
                    color = Color(0xAAFFFFFF),
                    start = Offset(badgeX + 2f, badgeY + badgeH - 2f),
                    end = Offset(badgeX + trW - 2f, badgeY + 2f),
                    strokeWidth = 1.1f
                )
                drawRoundRect(
                    color = borderColor,
                    topLeft = Offset(badgeX, badgeY),
                    size = Size(trW, badgeH),
                    cornerRadius = CornerRadius(4f, 4f),
                    style = Stroke(width = 1.5f)
                )
                if (trW >= 36f && tr.type.isNotBlank()) {
                    val trStyle = TextStyle(color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    val maxTextW = (trW - 6f).roundToInt().coerceAtLeast(1)
                    val measured = textMeasurer.measure(
                        text = tr.type,
                        style = trStyle,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = maxTextW)
                    )
                    val tx = badgeX + ((trW - measured.size.width) * 0.5f).coerceAtLeast(3f)
                    val ty = badgeY + ((badgeH - measured.size.height) * 0.5f).coerceAtLeast(0.5f)
                    safeDrawText(
                        textMeasurer = textMeasurer,
                        text = tr.type,
                        topLeft = Offset(tx, ty),
                        style = trStyle,
                        maxWidthPx = (trW - 6f).coerceAtLeast(4f)
                    )
                }
            }
            for (i in sortedTrClips.indices) {
                val c = sortedTrClips[i]
                val prevC = sortedTrClips.getOrNull(i - 1)
                val nextC = sortedTrClips.getOrNull(i + 1)
                val abutsPrev = prevC != null && abs(c.recordStartFrame - prevC.recordEndFrame) <= 1L
                val abutsNext = nextC != null && abs(nextC.recordStartFrame - c.recordEndFrame) <= 1L
                c.startTransition?.let { tr ->
                    drawEditTransitionBadge(tr, c.recordStartFrame, standaloneEnd = false, hasPartner = abutsPrev, ownerId = c.id)
                }
                c.endTransition?.let { tr ->
                    if (!abutsNext || nextC?.startTransition == null) {
                        drawEditTransitionBadge(tr, c.recordEndFrame, standaloneEnd = true, hasPartner = abutsNext, ownerId = c.id)
                    }
                }
            }
        }

        // 1.5. Translucent `Alt + Drag` Clip Duplication Ghost Preview
        if (duplicateGhost != null &&
            duplicateGhost.trackType == track.type &&
            duplicateGhost.targetTrackIndex == track.index
        ) {
            val gx0 = (duplicateGhost.targetStartFrame * pxPerFrame).coerceAtLeast(0f)
            val gw = (duplicateGhost.durationFrames.coerceAtLeast(1L) * pxPerFrame).coerceAtLeast(6f)
            val ghostFill = when (track.type) {
                TrackType.AUDIO -> ResolveColors.AudioClipFill.copy(alpha = 0.45f)
                TrackType.SUBTITLE -> ResolveColors.SubtitleTrackBar.copy(alpha = 0.45f)
                else -> ResolveColors.VideoTrackBar.copy(alpha = 0.45f)
            }
            drawRoundRect(
                color = ghostFill,
                topLeft = Offset(gx0, 2f),
                size = Size(gw, bodyH),
                cornerRadius = CornerRadius(3f, 3f)
            )
            drawRoundRect(
                color = Color(0xFF5FC9F8),
                topLeft = Offset(gx0, 2f),
                size = Size(gw, bodyH),
                cornerRadius = CornerRadius(3f, 3f),
                style = Stroke(
                    width = 1.6f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 3f), 0f)
                )
            )
            if (gw >= 24f) {
                safeDrawText(
                    textMeasurer = textMeasurer,
                    text = "+ ${duplicateGhost.clipName}",
                    topLeft = Offset(gx0 + 5f, 3f),
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxWidthPx = gw - 8f
                )
            }
        }

        // 2. Through-Edit Dotted Seam Indicator (continuous source frames across split clips)
        if (clips.size >= 2) {
            val sortedLaneClips = clips.sortedBy { it.recordStartFrame }
            for (idx in 0 until sortedLaneClips.size - 1) {
                val prevC = sortedLaneClips[idx]
                val nextC = sortedLaneClips[idx + 1]
                if (TimelineEditEngine.isThroughEditPair(prevC, nextC)) {
                    val seamX = prevC.recordEndFrame * pxPerFrame
                    if (seamX in visLeft..visRight) {
                        drawLine(
                            color = Color.White.copy(alpha = 0.65f),
                            start = Offset(seamX, 4f),
                            end = Offset(seamX, h - 4f),
                            strokeWidth = 1.4f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f), 0f)
                        )
                    }
                }
            }
        }

        // 3. Selected Edit Point Roller Bracket (`Green #2EE66B` / `Dynamic-Trim Yellow #F4C430` / `Media-Limit Red #FF453A`) — 選択編集点のU字ローラーブラケット描画
        val selEp = state.selectedEditPoint
        if (selEp != null) {
            val isDirectTrack = selEp.trackType == track.type && selEp.trackIndex == track.index
            val isLinkedSyncTrack = !isDirectTrack &&
                state.editLinkedSelection &&
                !isAltModifierDown &&
                !selEp.unlinkedOverride &&
                clips.any { c ->
                    val linked = c.linkedClipId
                    linked != null &&
                        (linked == selEp.outgoingClipId && c.recordEndFrame == selEp.cutFrame ||
                            linked == selEp.incomingClipId && c.recordStartFrame == selEp.cutFrame)
                }
            if (isDirectTrack || isLinkedSyncTrack) {
                val cutX = selEp.cutFrame * pxPerFrame
                if (cutX in (visLeft - 16f)..(visRight + 16f)) {
                    val outClipHere = clips.firstOrNull { it.recordEndFrame == selEp.cutFrame }
                    val inClipHere = clips.firstOrNull { it.recordStartFrame == selEp.cutFrame }
                    val atLimit = TimelineEditEngine.isEditPointAtMediaLimit(outClipHere, inClipHere, selEp.side)
                    val rollerColor = when {
                        atLimit -> Color(0xFFFF453A)
                        state.editToolMode == EditToolMode.DYNAMIC_TRIM -> Color(0xFFF4C430)
                        else -> Color(0xFF2EE66B)
                    }
                    drawResolveEditPointBracket(
                        cutX = cutX,
                        laneHeight = h,
                        side = selEp.side,
                        color = if (isDirectTrack) rollerColor else rollerColor.copy(alpha = 0.72f),
                        isTransitionSelected = selEp.isTransitionSelected && isDirectTrack
                    )
                }
            }
        }

        // 4. Hovered Edit Point Roller Bracket & Directional Trim / Slip / Slide / Razor Cursor Overlay — ホバー中の編集点ローラーブラケット＆方向カーソルバッジ描画
        val activeHover = hoveredHit
        val pointer = hoverPos
        if (activeHover != null && pointer != null) {
            val hoverSide = activeHover.editPointSide
            if (hoverSide != null) {
                val cutX = activeHover.cutFrame * pxPerFrame
                val hoverColor = when {
                    activeHover.atMediaHandleLimit -> Color(0xFFFF453A)
                    state.editToolMode == EditToolMode.DYNAMIC_TRIM -> Color(0xFFF4C430)
                    else -> Color(0xFF2EE66B)
                }
                drawResolveEditPointBracket(
                    cutX = cutX,
                    laneHeight = h,
                    side = hoverSide,
                    color = hoverColor,
                    isTransitionSelected = activeHover.kind == TimelinePointerZoneKind.TRANSITION_BADGE
                )
                drawResolveTrimCursorBadge(
                    anchorX = cutX,
                    anchorY = pointer.y.coerceIn(11f, (h - 11f).coerceAtLeast(11f)),
                    zoneKind = activeHover.kind,
                    accentColor = hoverColor,
                    isAltSplitOverride = isAltModifierDown,
                    textMeasurer = textMeasurer
                )
            } else when (activeHover.kind) {
                TimelinePointerZoneKind.SLIP_UPPER,
                TimelinePointerZoneKind.SLIDE_LOWER -> {
                    val targetClip = clips.firstOrNull { it.id == activeHover.primaryClipId }
                    if (targetClip != null) {
                        val cx0 = targetClip.recordStartFrame * pxPerFrame
                        val cx1 = targetClip.recordEndFrame * pxPerFrame
                        val accent = Color(0xFF5FC9F8)
                        drawResolveEditPointBracket(cx0, h, EditPointSide.INCOMING, accent, false)
                        drawResolveEditPointBracket(cx1, h, EditPointSide.OUTGOING, accent, false)
                    }
                    drawResolveTrimCursorBadge(
                        anchorX = pointer.x,
                        anchorY = pointer.y.coerceIn(11f, (h - 11f).coerceAtLeast(11f)),
                        zoneKind = activeHover.kind,
                        accentColor = Color(0xFF5FC9F8),
                        isAltSplitOverride = isAltModifierDown,
                        textMeasurer = textMeasurer
                    )
                }
                TimelinePointerZoneKind.BLADE_SPLIT -> {
                    drawLine(
                        color = ResolveColors.CoralRed,
                        start = Offset(pointer.x, 2f),
                        end = Offset(pointer.x, h - 2f),
                        strokeWidth = 1.8f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f), 0f)
                    )
                }
                else -> Unit
            }
        }

        // 5. Floating Rubber-Band Level Badge (`+1.8 dB` / `82%`)
        val rbHud = activeRubberBandHud
        if (rbHud != null) {
            val pillW = 54f
            val pillH = 16f
            val px0 = (rbHud.xPx - pillW * 0.5f).coerceIn(2f, (size.width - pillW - 2f).coerceAtLeast(2f))
            val py0 = (rbHud.yPx - pillH - 6f).coerceIn(1f, (h - pillH - 1f).coerceAtLeast(1f))
            drawRoundRect(
                color = Color(0xEE14161C),
                topLeft = Offset(px0, py0),
                size = Size(pillW, pillH),
                cornerRadius = CornerRadius(3f, 3f)
            )
            drawRoundRect(
                color = Color(0xFF5FC9F8),
                topLeft = Offset(px0, py0),
                size = Size(pillW, pillH),
                cornerRadius = CornerRadius(3f, 3f),
                style = Stroke(width = 1f)
            )
            safeDrawText(
                textMeasurer = textMeasurer,
                text = rbHud.label,
                topLeft = Offset(px0 + 5f, py0 + 2f),
                style = TextStyle(
                    color = Color.White,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                maxWidthPx = pillW - 8f
            )
        }

}

/**
 * Renders U-shaped Edit-Point Roller Brackets (`]`, `][`, `[`):
 * - Green (`#2EE66B`) for normal Trim / Roll / Ripple
 * - Yellow (`#F4C430`) in Dynamic Trim Mode (`W`)
 * - Red (`#FF453A`) when outgoing tail handle or incoming head handle reaches media limit (`0` frames)
 *
 * 【日本語】編集点のU字型ローラーブラケット（`]`・`][`・`[`）を描画します（通常トリム：緑 `#2EE66B`、ダイナミックトリム：黄 `#F4C430`、メディアハンドル上限到達：赤 `#FF453A`）。
 */
internal fun DrawScope.drawResolveEditPointBracket(
    cutX: Float,
    laneHeight: Float,
    side: EditPointSide,
    color: Color,
    isTransitionSelected: Boolean
) {
    val topY = 2.5f
    val botY = (laneHeight - 2.5f).coerceAtLeast(topY + 4f)
    val strokeW = 2.6f
    val serifLen = 5.5f

    if (isTransitionSelected) {
        drawRoundRect(
            color = color.copy(alpha = 0.25f),
            topLeft = Offset(cutX - 10f, topY),
            size = Size(20f, botY - topY),
            cornerRadius = CornerRadius(3f, 3f)
        )
    }

    // Outgoing roller `]` on the left of the edit point
    if (side == EditPointSide.OUTGOING || side == EditPointSide.ROLL) {
        val bx = if (side == EditPointSide.ROLL) cutX - 2f else cutX - 1.2f
        drawLine(color, Offset(bx, topY), Offset(bx, botY), strokeWidth = strokeW)
        drawLine(color, Offset(bx - serifLen, topY), Offset(bx + 0.8f, topY), strokeWidth = strokeW)
        drawLine(color, Offset(bx - serifLen, botY), Offset(bx + 0.8f, botY), strokeWidth = strokeW)
    }

    // Incoming roller `[` on the right of the edit point
    if (side == EditPointSide.INCOMING || side == EditPointSide.ROLL) {
        val bx = if (side == EditPointSide.ROLL) cutX + 2f else cutX + 1.2f
        drawLine(color, Offset(bx, topY), Offset(bx, botY), strokeWidth = strokeW)
        drawLine(color, Offset(bx - 0.8f, topY), Offset(bx + serifLen, topY), strokeWidth = strokeW)
        drawLine(color, Offset(bx - 0.8f, botY), Offset(bx + serifLen, botY), strokeWidth = strokeW)
    }
}

/**
 * Renders directional left/right arrow trim cursor indicator directly on the edit point:
 * - `◀║▶` for Center Roll Trim (`][`)
 * - `◀┫▶` for Outgoing Trim / Ripple (`]`)
 * - `◀┣▶` for Incoming Trim / Ripple (`[`)
 * - `◄║►` for Slip (top half in `T` mode) / `┃◄►┃` for Slide (bottom half in `T` mode)
 *
 * 【日本語】編集点やクリップ上にロール・リップル・リサイズ・スリップ（上半分）・スライド（下半分）の方向インジケータピルを描画します（`Alt` 押下時は `L/J` スプリット表記を付加）。
 */
internal fun DrawScope.drawResolveTrimCursorBadge(
    anchorX: Float,
    anchorY: Float,
    zoneKind: TimelinePointerZoneKind,
    accentColor: Color,
    isAltSplitOverride: Boolean,
    textMeasurer: TextMeasurer
) {
    val glyph = when (zoneKind) {
        TimelinePointerZoneKind.CENTER_ROLL -> "◀║▶"
        TimelinePointerZoneKind.OUTGOING_RIPPLE -> "◀┫▶"
        TimelinePointerZoneKind.OUTGOING_RESIZE -> "◀┫"
        TimelinePointerZoneKind.INCOMING_RIPPLE -> "◀┣▶"
        TimelinePointerZoneKind.INCOMING_RESIZE -> "┣▶"
        TimelinePointerZoneKind.SLIP_UPPER -> "◄║►"
        TimelinePointerZoneKind.SLIDE_LOWER -> "┃◄►┃"
        TimelinePointerZoneKind.TRANSITION_BADGE -> "⧗"
        else -> return
    }
    val label = if (isAltSplitOverride) "$glyph L/J" else glyph
    val pillW = if (isAltSplitOverride) 46f else 30f
    val pillH = 15f
    val px = (anchorX - pillW * 0.5f).coerceIn(2f, (size.width - pillW - 2f).coerceAtLeast(2f))
    val py = (anchorY - pillH * 0.5f).coerceIn(2f, (size.height - pillH - 2f).coerceAtLeast(2f))

    drawRoundRect(
        color = Color(0xE6101218),
        topLeft = Offset(px, py),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(4f, 4f)
    )
    drawRoundRect(
        color = accentColor,
        topLeft = Offset(px, py),
        size = Size(pillW, pillH),
        cornerRadius = CornerRadius(4f, 4f),
        style = Stroke(width = 1.2f)
    )
    safeDrawText(
        textMeasurer = textMeasurer,
        text = label,
        topLeft = Offset(px + 4f, py + 1.5f),
        style = TextStyle(
            color = accentColor,
            fontSize = 8.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        ),
        maxWidthPx = pillW - 6f
    )
}
