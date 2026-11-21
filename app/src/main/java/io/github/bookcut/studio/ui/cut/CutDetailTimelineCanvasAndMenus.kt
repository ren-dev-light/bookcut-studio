/**
 * BookCut Studio — Cut Page Detail Timeline `DrawScope` Renderer & Context Menu
 * (`CutDetailTimelineCanvasAndMenus.kt`).
 *
 * Houses the two extracted rendering and menu companions for [CutLowerFixedDetailTimeline]:
 * - [drawCutDetailTimelineCanvas]: Pure `DrawScope` rendering pass drawing lane backgrounds, 2-second major
 *   timecode ticks around the center-locked playhead, timeline markers, In/Out range bar, Red/Blue Render
 *   Cache bar, Subtitle lane pills, `Vn..V1` video clips with `88x50` time-varied filmstrip slices, badges
 *   & fade triangles, `A1..An` green/teal audio waveforms & dB gain lines, Transition overlap pills,
 *   U-shaped Roller Brackets (`]`, `][`, `[`), Smart Indicator (`▽`), drag preview ghost, and the
 *   stationary Coral-Red Playhead (`#E64B3D`).
 * - [CutDetailTimelineContextMenu]: Cursor-anchored right-click menu for Edit Points/Transitions, Empty
 *   Gaps (Ripple Delete Gap / Delete All Gaps), and Timeline Clips (Clip Color, Render Cache, Split,
 *   Transitions, Speed/Retime, Freeze Frame, New Compound Clip, Open in Timeline, Flatten Multicam,
 *   Decompose in Place, Normalize Audio, Enable, Lift & Ripple Delete) plus the `New Compound Clip` dialog.
 *
 * 【日本語概要】
 * BookCut Studio — カットページ詳細タイムライン `DrawScope` 描画＆コンテキストメニュー (`CutDetailTimelineCanvasAndMenus.kt`)。
 * [CutLowerFixedDetailTimeline] から分離された描画パスとコンテキストメニューを実装します：
 * - [drawCutDetailTimelineCanvas]：中央固定プレイヘッド基準のタイムコード目盛り、マーカー、イン／アウト範囲、赤／青レンダーキャッシュバー、
 *   字幕ピル、`Vn..V1` 映像クリップ（時系列フィルムストリップ・バッジ・フェード）、`A1..An` 緑／ティール音声波形＆ゲイン線、
 *   トランジションピル、U字ローラーブラケット、スマートインジケータ (`▽`)、ドラッグゴースト、中央固定コーラルレッド・プレイヘッドを一括描画。
 * - [CutDetailTimelineContextMenu]：編集点トランジション操作、空きギャップ削除、選択クリップ編集（分割・リタイム・フリーズフレーム・
 *   複合クリップ作成・マルチカム統合・分解・音声正規化・リフト／リップル削除）および複合クリップ名入力ダイアログを提供します。
 */

package io.github.bookcut.studio.ui.cut

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed as lazyListItemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import androidx.compose.ui.composed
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.gfx.ProceduralFrameGenerator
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
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TimelinePointerZoneKind
import io.github.bookcut.studio.engine.nle.TrackHoverHitResult
import io.github.bookcut.studio.engine.nle.TrimOperation
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.edit.ResolveCompactAudioMixer
import io.github.bookcut.studio.ui.edit.ResolveDockedKeyframesPanel
import io.github.bookcut.studio.ui.edit.ResolveNleInspectorPanel
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import java.util.Locale
import java.util.UUID
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density

/**
 * Pure [DrawScope] render pass for the Cut Page's center-anchored fixed-zoom detail timeline.
 *
 * 【日本語】カットページ下部の中央固定プレイヘッド・固定ズーム詳細タイムラインを描画する純粋 [DrawScope] 拡張関数。
 */
internal fun DrawScope.drawCutDetailTimelineCanvas(
    state: ResolveWorkspaceState,
    timeline: TimelineModel?,
    playhead: Long,
    fps: Double,
    smartIndicatorFrame: Long,
    fixedPxPerFrame: Float,
    density: Density,
    textMeasurer: TextMeasurer,
    mediaMap: Map<String, MediaPoolItem>,
    proxiesDisabledGlobally: Boolean,
    renderCacheMode: String,
    cutHoverPos: Offset?,
    cutHoveredPair: Pair<CutTimelineLaneSpec, TrackHoverHitResult>?,
    dragPreviewClipId: String?,
    dragDeltaFrames: Long,
    dragTargetTrackType: TrackType,
    dragTargetTrackIndex: Int,
    computeTrackLanes: (Float, Float) -> List<CutTimelineLaneSpec>,
    getSliceThumbForClip: (TimelineClip, Long) -> ImageBitmap
) {
                    val w = size.width
                    val h = size.height
                    val rulerH = 24.dp.toPx()
                    if (w <= 4f || h <= rulerH + 8f) return

                    val centerX = w * 0.5f
                    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                    val startTc = timeline?.startTimecode ?: "01:00:00:00"
                    val lanes = computeTrackLanes(h, rulerH)

                    // Background bands & lane separators
                    drawRect(ResolveColors.SubToolbarBg, Offset.Zero, Size(w, rulerH))
                    drawRect(Color(0xFF1A1B20), Offset(0f, rulerH), Size(w, (h - rulerH).coerceAtLeast(0f)))
                    lanes.forEach { lane ->
                        val bg = if (lane.trackType == TrackType.VIDEO) Color(0xFF202127) else Color(0xFF192222)
                        drawRect(bg, Offset(0f, lane.topPx), Size(w, lane.heightPx))
                    }

                    // Visible frame window around center-anchored playhead
                    val halfVisibleFrames = ceil((w * 0.5f) / fixedPxPerFrame).toLong() + 24L
                    val minVisibleFrame = (playhead - halfVisibleFrames).coerceAtLeast(0L)
                    val maxVisibleFrame = playhead + halfVisibleFrames
                    val nominalFps = safeFps.roundToInt().coerceAtLeast(1)
                    val majorStepFrames = (nominalFps * 2L).coerceAtLeast(1L)

                    val firstTick = (minVisibleFrame / majorStepFrames) * majorStepFrames
                    var tickF = firstTick
                    while (tickF <= maxVisibleFrame) {
                        val tx = centerX + (tickF - playhead) * fixedPxPerFrame
                        if (tx in -40f..(w + 40f)) {
                            drawLine(Color(0xFF2C2D34), Offset(tx, rulerH), Offset(tx, h), 1f)
                            drawLine(ResolveColors.TextMuted, Offset(tx, 0f), Offset(tx, 8f), 1f)
                            if (tx >= 0f && tx + 24f < w) {
                                val tcLabel = TimecodeUtils.framesToTimecode(tickF, safeFps, startTc)
                                safeDrawText(
                                    textMeasurer = textMeasurer,
                                    text = tcLabel,
                                    topLeft = Offset(tx + 4f, 6f),
                                    style = TextStyle(
                                        color = ResolveColors.TextMuted,
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    maxWidthPx = (w - tx - 6f)
                                )
                            }
                        }
                        tickF += majorStepFrames
                    }

                    // Timeline Markers on ruler
                    timeline?.markers?.forEach { marker ->
                        val mx = centerX + (marker.frameId - playhead) * fixedPxPerFrame
                        if (mx in 0f..w) {
                            val mColor = ResolveColors.MarkerColorPalette[marker.color] ?: Color(0xFF3B82F6)
                            drawCircle(mColor, radius = 4.5f, center = Offset(mx, rulerH - 5f))
                        }
                    }

                    val visibleClips = timeline?.clips?.filter {
                        it.recordEndFrame >= minVisibleFrame && it.recordStartFrame <= maxVisibleFrame
                    }.orEmpty()

                    // Red / Blue Render Cache Bar (`3.dp` along bottom edge of timeline ruler)
                    if (renderCacheMode != "None") {
                        val cacheBarH = 3.dp.toPx()
                        val cacheBarY = (rulerH - cacheBarH).coerceAtLeast(0f)
                        val cachedColor = Color(0xFF3DA5F5)
                        val uncachedColor = Color(0xFFEE5340)
                        visibleClips
                            .filter { it.trackType == TrackType.VIDEO && it.enabled }
                            .sortedBy { it.trackIndex }
                            .forEach { vClip ->
                                val needsCache = when (renderCacheMode) {
                                    "User" -> vClip.renderCacheColorOutput == "On" || vClip.renderCacheFusionOutput == "On"
                                    "Smart" -> !(vClip.renderCacheColorOutput == "Off" && vClip.renderCacheFusionOutput == "Off") && (
                                        vClip.renderCacheColorOutput == "On" ||
                                            vClip.renderCacheFusionOutput == "On" ||
                                            vClip.effects.any { fx -> fx.enabled } ||
                                            abs(vClip.properties.speedPercent - 100f) > 0.05f ||
                                            vClip.properties.reverseSpeed ||
                                            vClip.speedPoints.isNotEmpty() ||
                                            vClip.properties.stabilizationEnabled ||
                                            !TimelineFrameCompositor.isFusionPassthrough(vClip.fusionComposition) ||
                                            TimelineFrameCompositor.isColorGraphModified(vClip.colorNodeGraph) ||
                                            !vClip.inputSizing.isIdentity() ||
                                            vClip.colorKeyframes.isNotEmpty()
                                        )
                                    else -> false
                                }
                                if (needsCache) {
                                    val cx0 = centerX + (vClip.recordStartFrame - playhead) * fixedPxPerFrame
                                    val ccw = (vClip.durationFrames * fixedPxPerFrame).coerceAtLeast(4f)
                                    val barStart = max(0f, cx0)
                                    val barEnd = min(w, cx0 + ccw)
                                    if (barEnd > barStart) {
                                        val cachedFrames = state.renderedCacheFramesByClipId[vClip.id]
                                        if (cachedFrames.isNullOrEmpty()) {
                                            drawRect(uncachedColor, Offset(barStart, cacheBarY), Size(barEnd - barStart, cacheBarH))
                                        } else if (cachedFrames.size >= vClip.durationFrames) {
                                            drawRect(cachedColor, Offset(barStart, cacheBarY), Size(barEnd - barStart, cacheBarH))
                                        } else {
                                            val segStep = max(fixedPxPerFrame, 3f)
                                            var sx = barStart
                                            while (sx < barEnd) {
                                                val nextSx = min(barEnd, sx + segStep)
                                                val sampleFrame = (playhead + ((sx - centerX) / fixedPxPerFrame)).roundToLong()
                                                val localFrame = (sampleFrame - vClip.recordStartFrame).coerceAtLeast(0L)
                                                val isSegCached = sampleFrame in cachedFrames || localFrame in cachedFrames
                                                drawRect(
                                                    color = if (isSegCached) cachedColor else uncachedColor,
                                                    topLeft = Offset(sx, cacheBarY),
                                                    size = Size((nextSx - sx).coerceAtLeast(1f), cacheBarH)
                                                )
                                                sx = nextSx
                                            }
                                        }
                                    }
                                }
                            }
                    }

                    // Subtitle clips at top if present
                    visibleClips.filter { it.trackType == TrackType.SUBTITLE && it.enabled }.forEach { stClip ->
                        val x0 = centerX + (stClip.recordStartFrame - playhead) * fixedPxPerFrame
                        val cw = (stClip.durationFrames * fixedPxPerFrame).coerceAtLeast(8f)
                        if (x0 + cw > 0f && x0 < w) {
                            drawRoundRect(
                                color = ResolveColors.SubtitleClipFill,
                                topLeft = Offset(x0, rulerH + 3f),
                                size = Size(cw, 18.dp.toPx()),
                                cornerRadius = CornerRadius(3f, 3f)
                            )
                            val pinnedX = x0.coerceAtLeast(2f)
                            safeDrawText(
                                textMeasurer = textMeasurer,
                                text = stClip.properties.textContent.ifBlank { stClip.name },
                                topLeft = Offset(pinnedX + 5f, rulerH + 5f),
                                style = TextStyle(color = Color.White, fontSize = 8.5.sp),
                                maxWidthPx = (x0 + cw - pinnedX - 6f)
                            )
                        }
                    }

                    val laneByKey = lanes.associateBy { it.trackType to it.trackIndex }

                    // 1. Render ALL Dynamic Video Tracks (Vn..V1) with Time-Varied Filmstrip Slices! — 全映像トラック(Vn..V1)と時系列フィルムストリップスライスの描画
                    visibleClips.filter { it.trackType == TrackType.VIDEO }.forEach { clip ->
                        val lane = laneByKey[TrackType.VIDEO to clip.trackIndex] ?: return@forEach
                        val x0 = centerX + (clip.recordStartFrame - playhead) * fixedPxPerFrame
                        val cw = (clip.durationFrames * fixedPxPerFrame).coerceAtLeast(6f)
                        if (x0 + cw <= 0f || x0 >= w) return@forEach

                        val topY = lane.topPx
                        val filmstripH = lane.heightPx.coerceAtLeast(10f)
                        val visX0 = max(0f, x0)
                        val visW = (min(w, x0 + cw) - visX0).coerceAtLeast(1f)
                        val customClipColor = resolveClipColorOrNull(clip.clipColor)
                        drawRect(customClipColor?.copy(alpha = 0.45f) ?: ResolveColors.VideoClipFill, Offset(visX0, topY), Size(visW, filmstripH))

                        // Time-varied filmstrip tiles (`clip.sourceStartFrame + sliceOffset`)
                        val safeTileW = (filmstripH * 1.65f).coerceAtLeast(28f)
                        val startTileIdx = if (x0 < 0f) floor((-x0) / safeTileW).toInt().coerceAtLeast(0) else 0
                        var tileIdx = startTileIdx
                        var tx = x0 + startTileIdx * safeTileW
                        val endX = minOf(w, x0 + cw - 1f)
                        while (tx < endX) {
                            val drawW = min(safeTileW, (x0 + cw) - tx)
                            if (drawW >= 2f && tx + drawW > 0f && tx < w) {
                                val sliceOffsetFrames = ((tileIdx * safeTileW) / fixedPxPerFrame).roundToLong()
                                val sliceThumb = getSliceThumbForClip(clip, sliceOffsetFrames)
                                drawImage(
                                    image = sliceThumb,
                                    dstOffset = IntOffset(tx.roundToInt(), topY.roundToInt()),
                                    dstSize = IntSize(drawW.roundToInt().coerceAtLeast(1), filmstripH.roundToInt().coerceAtLeast(1)),
                                    filterQuality = FilterQuality.Low
                                )
                            }
                            tx += safeTileW
                            tileIdx++
                        }

                        if (customClipColor != null) {
                            drawRect(
                                color = customClipColor.copy(alpha = 0.85f),
                                topLeft = Offset(visX0, topY),
                                size = Size(visW, min(4f, filmstripH * 0.16f))
                            )
                        }

                        // Pinned Clip Title & Duration Pill
                        val pinnedX = x0.coerceAtLeast(2f)
                        val availW = x0 + cw - pinnedX - 6f
                        if (availW >= 18f) {
                            val titleLabel = if (!clip.generatorType.isNullOrBlank() && clip.properties.textContent.isNotBlank()) {
                                clip.properties.textContent.replace("\n", " ")
                            } else {
                                clip.name
                            }
                            safeDrawText(
                                textMeasurer = textMeasurer,
                                text = titleLabel,
                                topLeft = Offset(pinnedX + 4f, topY + 2f),
                                style = TextStyle(color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.SemiBold),
                                maxWidthPx = availW
                            )
                        }

                        // PRX / OPT Badge Pill on Cut Timeline Video Clip Block
                        val clipMedia = clip.mediaPoolItemId?.let { mediaMap[it] }
                        if (clipMedia != null && cw >= 36f) {
                            val hasProxy = !clipMedia.proxyFilePath.isNullOrBlank() || clipMedia.proxyStatus == "Ready" || clipMedia.proxyStatus == "Linked"
                            val isGen = clipMedia.proxyStatus.equals("Generating", ignoreCase = true)
                            val hasOpt = !clipMedia.optimizedMediaFilePath.isNullOrBlank()
                            if (hasProxy || isGen || hasOpt) {
                                val badgeTxt = when {
                                    isGen -> "PRX…"
                                    hasProxy && proxiesDisabledGlobally -> "PRX OFF"
                                    hasProxy -> "PRX"
                                    else -> "OPT"
                                }
                                val badgeBg = when {
                                    isGen -> Color(0xFFD97706)
                                    hasProxy && proxiesDisabledGlobally -> Color(0xCC383B42)
                                    hasProxy -> Color(0xDD6D28D9)
                                    else -> Color(0xDD0284C7)
                                }
                                val badgeW = if (badgeTxt.length > 4) 38f else 24f
                                val badgeX = (min(w, x0 + cw) - badgeW - 4f).coerceAtLeast(pinnedX + 4f)
                                if (badgeX + badgeW <= min(w, x0 + cw)) {
                                    drawRoundRect(
                                        color = badgeBg,
                                        topLeft = Offset(badgeX, topY + 3f),
                                        size = Size(badgeW, 11f),
                                        cornerRadius = CornerRadius(2f, 2f)
                                    )
                                    safeDrawText(
                                        textMeasurer = textMeasurer,
                                        text = badgeTxt,
                                        topLeft = Offset(badgeX + 3f, topY + 3.5f),
                                        style = TextStyle(
                                            color = if (proxiesDisabledGlobally && !isGen) ResolveColors.TextMuted else Color.White,
                                            fontSize = 6.8.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        maxWidthPx = badgeW
                                    )
                                }
                            }
                        }

                        if (availW >= 36f && filmstripH >= 26f) {
                            val sec = clip.durationFrames / nominalFps
                            val remF = clip.durationFrames % nominalFps
                            val durLabel = "%02d:%02d".format(sec, remF)
                            drawRoundRect(
                                color = Color(0xBB141518),
                                topLeft = Offset(pinnedX + 3f, topY + filmstripH - 14f),
                                size = Size(minOf(38f, availW), 12f),
                                cornerRadius = CornerRadius(2f, 2f)
                            )
                            safeDrawText(
                                textMeasurer = textMeasurer,
                                text = durLabel,
                                topLeft = Offset(pinnedX + 6f, topY + filmstripH - 13f),
                                style = TextStyle(color = Color.White, fontSize = 7.5.sp, fontFamily = FontFamily.Monospace),
                                maxWidthPx = availW
                            )
                        }

                        if (clip.showRetimeControls || abs(clip.properties.speedPercent - 100f) > 0.05f || clip.speedPoints.isNotEmpty()) {
                            val speedLabel = if (clip.properties.reverseSpeed) "-${clip.properties.speedPercent.roundToInt()}%" else "${clip.properties.speedPercent.roundToInt()}%"
                            val spX = (min(w, x0 + cw) - 34f).coerceAtLeast(pinnedX + 42f)
                            if (spX + 30f <= min(w, x0 + cw) && filmstripH >= 26f) {
                                drawRoundRect(
                                    color = Color(0xCC1E3A5F),
                                    topLeft = Offset(spX, topY + filmstripH - 14f),
                                    size = Size(30f, 12f),
                                    cornerRadius = CornerRadius(2f, 2f)
                                )
                                safeDrawText(
                                    textMeasurer = textMeasurer,
                                    text = speedLabel,
                                    topLeft = Offset(spX + 3f, topY + filmstripH - 13f),
                                    style = TextStyle(color = Color(0xFF93C5FD), fontSize = 7.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
                                    maxWidthPx = 28f
                                )
                            }
                        }

                        if (clip.properties.fadeInFrames > 0L) {
                            val fw = (clip.properties.fadeInFrames * fixedPxPerFrame).coerceIn(0f, cw)
                            val fPath = Path().apply {
                                moveTo(x0, topY + 1f)
                                lineTo(x0 + fw, topY + 1f)
                                lineTo(x0, topY + filmstripH - 1f)
                                close()
                            }
                            drawPath(fPath, Color(0x55000000))
                            drawLine(Color.White.copy(alpha = 0.8f), Offset(x0, topY + filmstripH - 1f), Offset(x0 + fw, topY + 1f), 1.2f)
                        }
                        if (clip.properties.fadeOutFrames > 0L) {
                            val fw = (clip.properties.fadeOutFrames * fixedPxPerFrame).coerceIn(0f, cw)
                            val fPath = Path().apply {
                                moveTo(x0 + cw - fw, topY + 1f)
                                lineTo(x0 + cw, topY + 1f)
                                lineTo(x0 + cw, topY + filmstripH - 1f)
                                close()
                            }
                            drawPath(fPath, Color(0x55000000))
                            drawLine(Color.White.copy(alpha = 0.8f), Offset(x0 + cw - fw, topY + 1f), Offset(x0 + cw, topY + filmstripH - 1f), 1.2f)
                        }

                        if (!clip.enabled) {
                            drawRect(Color(0xA6101116), Offset(visX0, topY), Size(visW, filmstripH))
                        }

                        val isSelected = clip.id in state.selectedTimelineClipIds
                        val isClipHovered = cutHoveredPair?.second?.primaryClipId == clip.id
                        if ((isSelected || isClipHovered || clip.properties.fadeInFrames > 0L || clip.properties.fadeOutFrames > 0L) && cw >= 36f) {
                            val maxInPx = ((clip.durationFrames - clip.properties.fadeOutFrames).coerceAtLeast(0L) * fixedPxPerFrame).coerceAtMost(cw)
                            val maxOutPx = ((clip.durationFrames - clip.properties.fadeInFrames).coerceAtLeast(0L) * fixedPxPerFrame).coerceAtMost(cw)
                            val fInX = x0 + (clip.properties.fadeInFrames * fixedPxPerFrame).coerceIn(0f, maxInPx)
                            val fOutX = x0 + cw - (clip.properties.fadeOutFrames * fixedPxPerFrame).coerceIn(0f, maxOutPx)
                            val hIn = isClipHovered && cutHoveredPair?.second?.kind == TimelinePointerZoneKind.FADE_IN_HANDLE
                            val hOut = isClipHovered && cutHoveredPair?.second?.kind == TimelinePointerZoneKind.FADE_OUT_HANDLE
                            drawRect(
                                color = if (hIn) Color(0xFF5FC9F8) else Color.White,
                                topLeft = Offset(fInX - if (hIn) 3f else 2f, topY + 1.5f),
                                size = Size(if (hIn) 6f else 4.5f, if (hIn) 8f else 6.5f)
                            )
                            drawRect(
                                color = if (hOut) Color(0xFF5FC9F8) else Color.White,
                                topLeft = Offset(fOutX - if (hOut) 3f else 2.5f, topY + 1.5f),
                                size = Size(if (hOut) 6f else 4.5f, if (hOut) 8f else 6.5f)
                            )
                        }
                        drawRect(
                            color = if (isSelected) ResolveColors.CoralRed else (customClipColor ?: Color(0xFF141518)),
                            topLeft = Offset(x0, topY),
                            size = Size(cw, filmstripH),
                            style = Stroke(width = if (isSelected) 2f else 1f)
                        )
                    }

                    // 2. Render TrackType.AUDIO Clips (A1..An) Below V1 with Real Green/Teal Audio Waveforms! — V1下方の全音声トラック(A1..An)とリアル緑／ティール波形の描画
                    visibleClips.filter { it.trackType == TrackType.AUDIO }.forEach { aClip ->
                        val lane = laneByKey[TrackType.AUDIO to aClip.trackIndex] ?: return@forEach
                        val x0 = centerX + (aClip.recordStartFrame - playhead) * fixedPxPerFrame
                        val cw = (aClip.durationFrames * fixedPxPerFrame).coerceAtLeast(6f)
                        if (x0 + cw <= 0f || x0 >= w) return@forEach

                        val topY = lane.topPx
                        val laneH = lane.heightPx.coerceAtLeast(12f)
                        val visX0 = max(0f, x0)
                        val visW = (min(w, x0 + cw) - visX0).coerceAtLeast(1f)
                        val customAudioColor = resolveClipColorOrNull(aClip.clipColor)

                        // Teal/Green Audio Track Body
                        drawRect(customAudioColor?.copy(alpha = 0.45f) ?: Color(0xFF1D443E), Offset(visX0, topY), Size(visW, laneH))
                        drawRect(customAudioColor?.copy(alpha = 0.72f) ?: Color(0xFF286258), Offset(visX0, topY), Size(visW, min(11f, laneH * 0.32f)))

                        val mediaItem = aClip.mediaPoolItemId?.let { mediaMap[it] }
                        val envelope = mediaItem?.let { AudioWaveformCache.getCachedEnvelope(it) }
                        val stepPx = 2.5f
                        val totalBars = (cw / stepPx).toInt().coerceAtLeast(1)
                        val startBar = if (x0 < 0f) floor((-x0) / stepPx).toInt().coerceAtLeast(0) else 0
                        var barIdx = startBar
                        var wx = x0 + startBar * stepPx
                        val wxEnd = min(w, x0 + cw)
                        val gainFactor = 10f.pow(aClip.properties.audioVolumeDb / 20f).coerceIn(0.05f, 2.5f)
                        val midY = topY + laneH * 0.62f
                        val maxWaveHalfH = (laneH * 0.36f).coerceAtLeast(2f)

                        while (wx < wxEnd) {
                            val normAmp = AudioWaveformCache.sampleClipBarHeight(
                                envelope = envelope,
                                clip = aClip,
                                mediaItem = mediaItem,
                                barIndex = barIdx,
                                totalBars = totalBars
                            )
                            val ampPx = (normAmp * gainFactor * maxWaveHalfH * 1.65f).coerceIn(1f, laneH * 0.72f)
                            drawLine(
                                color = Color(0xFF5EEAD4), // Crisp green/teal audio waveform
                                start = Offset(wx, (topY + laneH - 1f)),
                                end = Offset(wx, (topY + laneH - 1f - ampPx).coerceAtLeast(topY + 2f)),
                                strokeWidth = 1.8f
                            )
                            wx += stepPx
                            barIdx++
                        }

                        // Audio Volume dB line across clip
                        val volY = (midY - (aClip.properties.audioVolumeDb / 24f) * (laneH * 0.3f)).coerceIn(topY + 2f, topY + laneH - 2f)
                        drawLine(Color(0xAAFFFFFF), Offset(visX0, volY), Offset(visX0 + visW, volY), 1f)

                        if (aClip.properties.fadeInFrames > 0L) {
                            val fw = (aClip.properties.fadeInFrames * fixedPxPerFrame).coerceIn(0f, cw)
                            val fPath = Path().apply {
                                moveTo(x0, topY + 1f)
                                lineTo(x0 + fw, topY + 1f)
                                lineTo(x0, topY + laneH - 1f)
                                close()
                            }
                            drawPath(fPath, Color(0x55000000))
                            drawLine(Color.White.copy(alpha = 0.8f), Offset(x0, topY + laneH - 1f), Offset(x0 + fw, topY + 1f), 1.2f)
                        }
                        if (aClip.properties.fadeOutFrames > 0L) {
                            val fw = (aClip.properties.fadeOutFrames * fixedPxPerFrame).coerceIn(0f, cw)
                            val fPath = Path().apply {
                                moveTo(x0 + cw - fw, topY + 1f)
                                lineTo(x0 + cw, topY + 1f)
                                lineTo(x0 + cw, topY + laneH - 1f)
                                close()
                            }
                            drawPath(fPath, Color(0x55000000))
                            drawLine(Color.White.copy(alpha = 0.8f), Offset(x0 + cw - fw, topY + 1f), Offset(x0 + cw, topY + laneH - 1f), 1.2f)
                        }

                        val pinnedX = x0.coerceAtLeast(2f)
                        val availW = x0 + cw - pinnedX - 6f
                        if (availW >= 24f) {
                            safeDrawText(
                                textMeasurer = textMeasurer,
                                text = aClip.name,
                                topLeft = Offset(pinnedX + 4f, topY + 1f),
                                style = TextStyle(color = Color(0xFFD1FAE5), fontSize = 7.5.sp, fontWeight = FontWeight.Medium),
                                maxWidthPx = availW
                            )
                        }

                        if (!aClip.enabled) {
                            drawRect(Color(0xA6101116), Offset(visX0, topY), Size(visW, laneH))
                        }

                        val isSelected = aClip.id in state.selectedTimelineClipIds
                        val isAudioHovered = cutHoveredPair?.second?.primaryClipId == aClip.id
                        if ((isSelected || isAudioHovered || aClip.properties.fadeInFrames > 0L || aClip.properties.fadeOutFrames > 0L) && cw >= 36f) {
                            val maxInPx = ((aClip.durationFrames - aClip.properties.fadeOutFrames).coerceAtLeast(0L) * fixedPxPerFrame).coerceAtMost(cw)
                            val maxOutPx = ((aClip.durationFrames - aClip.properties.fadeInFrames).coerceAtLeast(0L) * fixedPxPerFrame).coerceAtMost(cw)
                            val fInX = x0 + (aClip.properties.fadeInFrames * fixedPxPerFrame).coerceIn(0f, maxInPx)
                            val fOutX = x0 + cw - (aClip.properties.fadeOutFrames * fixedPxPerFrame).coerceIn(0f, maxOutPx)
                            val hIn = isAudioHovered && cutHoveredPair?.second?.kind == TimelinePointerZoneKind.FADE_IN_HANDLE
                            val hOut = isAudioHovered && cutHoveredPair?.second?.kind == TimelinePointerZoneKind.FADE_OUT_HANDLE
                            drawRect(
                                color = if (hIn) Color(0xFF5FC9F8) else Color.White,
                                topLeft = Offset(fInX - if (hIn) 3f else 2f, topY + 1.5f),
                                size = Size(if (hIn) 6f else 4.5f, if (hIn) 8f else 6.5f)
                            )
                            drawRect(
                                color = if (hOut) Color(0xFF5FC9F8) else Color.White,
                                topLeft = Offset(fOutX - if (hOut) 3f else 2.5f, topY + 1.5f),
                                size = Size(if (hOut) 6f else 4.5f, if (hOut) 8f else 6.5f)
                            )
                        }
                        drawRect(
                            color = if (isSelected) ResolveColors.CoralRed else (customAudioColor ?: Color(0xFF0F2622)),
                            topLeft = Offset(x0, topY),
                            size = Size(cw, laneH),
                            style = Stroke(width = if (isSelected) 2f else 1f)
                        )
                    }

                    // 3. Dedicated Transition Badge Pass (drawn AFTER all clips and clip borders!) — 全クリップおよび枠線の上層に重ねるトランジションバッジ描画パス
                    val minBadgeH = with(density) { 16.dp.toPx() }
                    fun drawCutTransitionBadge(
                        tr: TransitionSpec,
                        cutFrame: Long,
                        standaloneEnd: Boolean,
                        hasAbuttingPartner: Boolean,
                        ownerClipId: String,
                        lane: CutTimelineLaneSpec
                    ) {
                        val x0 = centerX + (cutFrame - playhead) * fixedPxPerFrame
                        val trW = (tr.durationFrames * fixedPxPerFrame).coerceAtLeast(22f)
                        val alignLower = tr.alignment.trim().lowercase(Locale.US)
                        val badgeX = when {
                            standaloneEnd && !hasAbuttingPartner -> x0 - trW
                            !hasAbuttingPartner && cutFrame == 0L -> x0
                            alignLower == "left" || alignLower.startsWith("start") -> x0
                            alignLower == "right" || alignLower.startsWith("end") -> x0 - trW
                            else -> x0 - trW * 0.5f
                        }
                        if (badgeX + trW <= 0f || badgeX >= w) return
                        val badgeH = max(minBadgeH, lane.heightPx * 0.52f).coerceAtMost((lane.heightPx - 4f).coerceAtLeast(12f))
                        val badgeY = lane.topPx + (lane.heightPx - badgeH) * 0.5f
                        val isEpActive = state.selectedEditPoint?.let { ep ->
                            ep.trackType == lane.trackType &&
                                ep.trackIndex == lane.trackIndex &&
                                abs(ep.cutFrame - cutFrame) <= 2L
                        } == true
                        val isActiveTr = isEpActive || ownerClipId in state.selectedTimelineClipIds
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
                            val labelStyle = TextStyle(
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            val maxTextW = (trW - 6f).roundToInt().coerceAtLeast(1)
                            val measured = textMeasurer.measure(
                                text = tr.type,
                                style = labelStyle,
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
                                style = labelStyle,
                                maxWidthPx = (trW - 6f).coerceAtLeast(4f)
                            )
                        }
                    }

                    val enabledClipsByTrack = timeline?.clips
                        .orEmpty()
                        .filter { it.enabled && (it.trackType == TrackType.VIDEO || it.trackType == TrackType.AUDIO) }
                        .groupBy { it.trackType to it.trackIndex }
                    for ((trackKey, trkClips) in enabledClipsByTrack) {
                        val lane = laneByKey[trackKey] ?: continue
                        val sortedTrk = trkClips.sortedBy { it.recordStartFrame }
                        for (i in sortedTrk.indices) {
                            val c = sortedTrk[i]
                            val prevC = sortedTrk.getOrNull(i - 1)
                            val nextC = sortedTrk.getOrNull(i + 1)
                            val abutsPrev = prevC != null && abs(c.recordStartFrame - prevC.recordEndFrame) <= 1L
                            val abutsNext = nextC != null && abs(nextC.recordStartFrame - c.recordEndFrame) <= 1L
                            c.startTransition?.let { tr ->
                                drawCutTransitionBadge(
                                    tr = tr,
                                    cutFrame = c.recordStartFrame,
                                    standaloneEnd = false,
                                    hasAbuttingPartner = abutsPrev,
                                    ownerClipId = c.id,
                                    lane = lane
                                )
                            }
                            c.endTransition?.let { tr ->
                                if (!abutsNext || nextC?.startTransition == null) {
                                    drawCutTransitionBadge(
                                        tr = tr,
                                        cutFrame = c.recordEndFrame,
                                        standaloneEnd = true,
                                        hasAbuttingPartner = abutsNext,
                                        ownerClipId = c.id,
                                        lane = lane
                                    )
                                }
                            }
                        }
                    }

                    // Selected & Hovered Edit-Point Roller Brackets (`]`, `][`, `[`) + Directional Trim Arrow Badge — 選択／ホバー編集点のU字ローラーブラケット＆方向矢印バッジ描画
                    fun drawCutRollerBracket(
                        cutX: Float,
                        topY: Float,
                        laneH: Float,
                        side: EditPointSide,
                        color: Color
                    ) {
                        val y0 = topY + 2f
                        val y1 = (topY + laneH - 2f).coerceAtLeast(y0 + 4f)
                        val sw = 2.5f
                        val serif = 5.2f
                        if (side == EditPointSide.OUTGOING || side == EditPointSide.ROLL) {
                            val bx = if (side == EditPointSide.ROLL) cutX - 2f else cutX - 1.2f
                            drawLine(color, Offset(bx, y0), Offset(bx, y1), sw)
                            drawLine(color, Offset(bx - serif, y0), Offset(bx + 0.8f, y0), sw)
                            drawLine(color, Offset(bx - serif, y1), Offset(bx + 0.8f, y1), sw)
                        }
                        if (side == EditPointSide.INCOMING || side == EditPointSide.ROLL) {
                            val bx = if (side == EditPointSide.ROLL) cutX + 2f else cutX + 1.2f
                            drawLine(color, Offset(bx, y0), Offset(bx, y1), sw)
                            drawLine(color, Offset(bx - 0.8f, y0), Offset(bx + serif, y0), sw)
                            drawLine(color, Offset(bx - 0.8f, y1), Offset(bx + serif, y1), sw)
                        }
                    }

                    state.selectedEditPoint?.let { selEp ->
                        val lane = laneByKey[selEp.trackType to selEp.trackIndex]
                        if (lane != null) {
                            val cutX = centerX + (selEp.cutFrame - playhead) * fixedPxPerFrame
                            if (cutX in -16f..(w + 16f)) {
                                val laneClips = visibleClips.filter { it.trackType == lane.trackType && it.trackIndex == lane.trackIndex }
                                val outC = laneClips.firstOrNull { it.recordEndFrame == selEp.cutFrame }
                                val inC = laneClips.firstOrNull { it.recordStartFrame == selEp.cutFrame }
                                val atLim = TimelineEditEngine.isEditPointAtMediaLimit(outC, inC, selEp.side)
                                drawCutRollerBracket(
                                    cutX = cutX,
                                    topY = lane.topPx,
                                    laneH = lane.heightPx,
                                    side = selEp.side,
                                    color = if (atLim) Color(0xFFFF453A) else Color(0xFF2EE66B)
                                )
                            }
                        }
                    }

                    val hoverPair = cutHoveredPair
                    val hPos = cutHoverPos
                    if (hoverPair != null && hPos != null) {
                        val hLane = hoverPair.first
                        val hZone = hoverPair.second
                        val hSide = hZone.editPointSide
                        if (hSide != null) {
                            val cutX = centerX + (hZone.cutFrame - playhead) * fixedPxPerFrame
                            val hColor = if (hZone.atMediaHandleLimit) Color(0xFFFF453A) else Color(0xFF2EE66B)
                            drawCutRollerBracket(
                                cutX = cutX,
                                topY = hLane.topPx,
                                laneH = hLane.heightPx,
                                side = hSide,
                                color = hColor
                            )
                            val arrowGlyph = when (hZone.kind) {
                                TimelinePointerZoneKind.CENTER_ROLL -> "◀║▶"
                                TimelinePointerZoneKind.OUTGOING_RIPPLE -> "◀┫▶"
                                TimelinePointerZoneKind.OUTGOING_RESIZE -> "◀┫"
                                TimelinePointerZoneKind.INCOMING_RIPPLE -> "◀┣▶"
                                TimelinePointerZoneKind.INCOMING_RESIZE -> "┣▶"
                                else -> "↔"
                            }
                            val pillW = 30f
                            val pillH = 14f
                            val px = (cutX - pillW * 0.5f).coerceIn(2f, (w - pillW - 2f).coerceAtLeast(2f))
                            val py = (hPos.y - pillH * 0.5f).coerceIn(hLane.topPx + 2f, (hLane.topPx + hLane.heightPx - pillH - 2f).coerceAtLeast(hLane.topPx + 2f))
                            drawRoundRect(Color(0xE6101218), Offset(px, py), Size(pillW, pillH), CornerRadius(4f, 4f))
                            drawRoundRect(hColor, Offset(px, py), Size(pillW, pillH), CornerRadius(4f, 4f), style = Stroke(width = 1.2f))
                            safeDrawText(
                                textMeasurer = textMeasurer,
                                text = arrowGlyph,
                                topLeft = Offset(px + 4f, py + 1f),
                                style = TextStyle(color = hColor, fontSize = 8.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
                                maxWidthPx = pillW - 6f
                            )
                        }
                    }

                    // SMART INDICATOR (`▽`) highlighting the nearest edit point on V1
                    val previewLowerClip = dragPreviewClipId?.let { pid -> timeline?.clips?.firstOrNull { it.id == pid } }
                    if (previewLowerClip != null) {
                        val previewStart = (previewLowerClip.recordStartFrame + dragDeltaFrames).coerceAtLeast(0L)
                        val gx0 = centerX + (previewStart - playhead) * fixedPxPerFrame
                        val gcw = (previewLowerClip.durationFrames * fixedPxPerFrame).coerceAtLeast(8f)
                        val targetLane = laneByKey[dragTargetTrackType to dragTargetTrackIndex]
                            ?: laneByKey[previewLowerClip.trackType to previewLowerClip.trackIndex]
                        val gy = targetLane?.topPx ?: (rulerH + 4f)
                        val gh = targetLane?.heightPx ?: 28f
                        drawRoundRect(
                            color = ResolveColors.CoralRed.copy(alpha = 0.32f),
                            topLeft = Offset(gx0, gy),
                            size = Size(gcw, gh),
                            cornerRadius = CornerRadius(3f, 3f)
                        )
                        drawRoundRect(
                            color = ResolveColors.CoralRed,
                            topLeft = Offset(gx0, gy),
                            size = Size(gcw, gh),
                            cornerRadius = CornerRadius(3f, 3f),
                            style = Stroke(width = 2f)
                        )
                        drawLine(
                            color = ResolveColors.CoralRed,
                            start = Offset(gx0, rulerH),
                            end = Offset(gx0, h),
                            strokeWidth = 1.5f
                        )
                    }

                    val smartX = centerX + (smartIndicatorFrame - playhead) * fixedPxPerFrame
                    if (smartX in 0f..w) {
                        val triPath = Path().apply {
                            moveTo(smartX - 6f, rulerH - 9f)
                            lineTo(smartX + 6f, rulerH - 9f)
                            lineTo(smartX, rulerH - 1f)
                            close()
                        }
                        drawPath(triPath, Color(0xFFFF9852))
                        drawLine(
                            color = Color(0x66FF9852),
                            start = Offset(smartX, rulerH),
                            end = Offset(smartX, h),
                            strokeWidth = 1.2f
                        )
                    }

                    // CENTER-ANCHORED CORAL-RED PLAYHEAD (`#E64B3D`) — 画面水平中央に固定されたコーラルレッド・プレイヘッド描画
                    drawLine(
                        color = ResolveColors.CoralRed,
                        start = Offset(centerX, 6f),
                        end = Offset(centerX, h),
                        strokeWidth = 2f
                    )
                    val playheadCap = Path().apply {
                        moveTo(centerX - 6f, 1f)
                        lineTo(centerX + 6f, 1f)
                        lineTo(centerX + 6f, 6f)
                        lineTo(centerX, 12f)
                        lineTo(centerX - 6f, 6f)
                        close()
                    }
                    drawPath(playheadCap, ResolveColors.CoralRed)
}

/**
 * Cursor-anchored context menu and `New Compound Clip` modal dialog for the Cut Page Detail Timeline.
 *
 * 【日本語】カットページ下部詳細タイムライン用の右クリックコンテキストメニュー（編集点・ギャップ・クリップ操作）および新規複合クリップ作成ダイアログ。
 */
@Composable
internal fun CutDetailTimelineContextMenu(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    timeline: TimelineModel?,
    playhead: Long,
    fps: Double,
    mediaMap: Map<String, MediaPoolItem>,
    contextMenuExpanded: Boolean,
    contextMenuCursorOffset: Offset,
    contextMenuClipId: String?,
    contextMenuGap: SelectedTimelineGap?,
    contextMenuClickFrame: Long,
    showNewCompoundDialog: Boolean,
    compoundClipNameDraft: String,
    onDismissContextMenu: () -> Unit,
    onShowNewCompoundDialogChange: (Boolean) -> Unit,
    onCompoundClipNameDraftChange: (String) -> Unit
) {
                val activeEp = state.selectedEditPoint
                val targetClip = remember(contextMenuClipId, timeline?.clips) {
                    contextMenuClipId?.let { cid -> timeline?.clips?.firstOrNull { it.id == cid } }
                }
                val targetClipIds = remember(contextMenuClipId, state.selectedTimelineClipIds) {
                    state.selectedTimelineClipIds.ifEmpty { setOfNotNull(contextMenuClipId) }
                }
                val targetMediaItem = remember(targetClip?.mediaPoolItemId, mediaMap) {
                    targetClip?.mediaPoolItemId?.let { mediaMap[it] }
                }
                val nestedContainerMedia = remember(targetMediaItem, targetClipIds, timeline?.clips, mediaMap) {
                    if (targetMediaItem?.type == MediaItemType.COMPOUND_CLIP || targetMediaItem?.type == MediaItemType.MULTICAM_CLIP) {
                        targetMediaItem
                    } else {
                        timeline?.clips
                            ?.filter { it.id in targetClipIds }
                            ?.firstNotNullOfOrNull { c ->
                                c.mediaPoolItemId?.let { mediaMap[it] }?.takeIf {
                                    it.type == MediaItemType.COMPOUND_CLIP || it.type == MediaItemType.MULTICAM_CLIP
                                }
                            }
                    }
                }
                val canOpenNestedInTimeline = nestedContainerMedia != null
                val canFlattenMulticam = remember(targetMediaItem, targetClipIds, timeline?.clips, mediaMap) {
                    targetMediaItem?.type == MediaItemType.MULTICAM_CLIP ||
                        timeline?.clips?.any { c ->
                            c.id in targetClipIds && c.mediaPoolItemId?.let { mediaMap[it]?.type } == MediaItemType.MULTICAM_CLIP
                        } == true
                }
                val canDecompose = targetMediaItem?.linkedTimelineId != null && targetMediaItem.type != MediaItemType.MULTICAM_CLIP

                val cutTimelineMenuEntries: List<ResolveContextMenuEntry> = when {
                    activeEp != null && contextMenuClipId == null && contextMenuGap == null -> {
                        val safeDefaultFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                        val defaultFrames = (state.userPreferences.standardTransitionDurationSec * safeDefaultFps)
                            .roundToLong()
                            .coerceIn(2L, 120L)
                        buildList {
                            add(
                                ResolveContextMenuEntry(
                                    label = "Add $defaultFrames Frame Cross Dissolve",
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Cross Dissolve") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val updated = TimelineEditEngine.applyTransitionAtEditPoint(
                                                timeline = tl,
                                                editPoint = activeEp,
                                                transition = TransitionSpec(type = "Cross Dissolve", durationFrames = defaultFrames),
                                                applyLinkedAudioCrossfade = state.editLinkedSelection
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                        controller.updateUi { it.copy(selectedEditPoint = activeEp.copy(isTransitionSelected = true)) }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Add Dip To Color Dissolve (24f)",
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Dip To Color Dissolve") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val updated = TimelineEditEngine.applyTransitionAtEditPoint(
                                                timeline = tl,
                                                editPoint = activeEp,
                                                transition = TransitionSpec(type = "Dip To Color Dissolve", durationFrames = 24L),
                                                applyLinkedAudioCrossfade = state.editLinkedSelection
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                        controller.updateUi { it.copy(selectedEditPoint = activeEp.copy(isTransitionSelected = true)) }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Add Smooth Cut (6f)",
                                    isDividerAfter = true,
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Smooth Cut") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val updated = TimelineEditEngine.applyTransitionAtEditPoint(
                                                timeline = tl,
                                                editPoint = activeEp,
                                                transition = TransitionSpec(type = "Smooth Cut", durationFrames = 6L),
                                                applyLinkedAudioCrossfade = state.editLinkedSelection
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                        controller.updateUi { it.copy(selectedEditPoint = activeEp.copy(isTransitionSelected = true)) }
                                    }
                                )
                            )
                            listOf(
                                EditPointSide.OUTGOING to "Edit Point: Outgoing  ]",
                                EditPointSide.ROLL to "Edit Point: Centered (Roll)  ][",
                                EditPointSide.INCOMING to "Edit Point: Incoming  ["
                            ).forEachIndexed { idx, (sideOpt, lbl) ->
                                add(
                                    ResolveContextMenuEntry(
                                        label = lbl,
                                        isChecked = activeEp.side == sideOpt,
                                        isDividerAfter = idx == 2,
                                        onClick = {
                                            controller.updateUi { it.copy(selectedEditPoint = activeEp.copy(side = sideOpt)) }
                                        }
                                    )
                                )
                            }
                            add(
                                ResolveContextMenuEntry(
                                    label = "Remove Transition / Join Through Edit",
                                    onClick = {
                                        var banner: String? = null
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Removed Transition / Healed Cut") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val (updated, msg) = TimelineEditEngine.removeTransitionOrHealAtEditPoint(tl, activeEp)
                                            banner = msg
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                        controller.updateUi {
                                            it.copy(selectedEditPoint = null, statusBannerMessage = banner ?: it.statusBannerMessage)
                                        }
                                    }
                                )
                            )
                        }
                    }

                    contextMenuGap != null && contextMenuClipId == null -> {
                        val gap = contextMenuGap!!
                        listOf(
                            ResolveContextMenuEntry(
                                label = "Ripple Delete Gap",
                                shortcut = "Backspace",
                                enabled = gap.durationFrames > 0L,
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Ripple Deleted Gap") { proj ->
                                        val tl = proj.activeTimeline ?: return@mutateProject proj
                                        val closed = TimelineEditEngine.rippleDeleteGap(tl, gap)
                                        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) closed else it })
                                    }
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Paste",
                                shortcut = "Ctrl+V",
                                enabled = state.clipboardTimelineClips.isNotEmpty(),
                                isDividerAfter = true,
                                onClick = {
                                    controller.seekTimelineFrame(contextMenuClickFrame)
                                    ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = false)
                                }
                            ),
                            ResolveContextMenuEntry(
                                label = "Delete All Gaps",
                                enabled = timeline?.clips?.isNotEmpty() == true,
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted All Gaps") { proj ->
                                        val tl = proj.activeTimeline ?: return@mutateProject proj
                                        val closed = TimelineEditEngine.deleteAllGaps(tl)
                                        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) closed else it })
                                    }
                                }
                            )
                        )
                    }

                    else -> {
                        val clipColorSubmenu = buildList {
                            ResolveStandardClipColors.forEach { (colorName, swatch) ->
                                add(
                                    ResolveContextMenuEntry(
                                        label = colorName,
                                        swatchColor = swatch,
                                        isChecked = targetClip?.clipColor?.equals(colorName, ignoreCase = true) == true,
                                        onClick = {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Clip Color: $colorName") { proj ->
                                                val tl = proj.activeTimeline ?: return@mutateProject proj
                                                val updated = tl.copy(
                                                    clips = tl.clips.map { c ->
                                                        if (c.id in targetClipIds) c.copy(clipColor = colorName) else c
                                                    }
                                                )
                                                proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                            }
                                        }
                                    )
                                )
                            }
                            add(
                                ResolveContextMenuEntry(
                                    label = "Clear Clip Color",
                                    enabled = targetClip?.clipColor?.isNotBlank() == true,
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Clip Color") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val updated = tl.copy(
                                                clips = tl.clips.map { c ->
                                                    if (c.id in targetClipIds) c.copy(clipColor = "") else c
                                                }
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                    }
                                )
                            )
                        }

                        val renderCacheSubmenu = listOf("Auto", "On", "Off").map { cacheOpt ->
                            ResolveContextMenuEntry(
                                label = cacheOpt,
                                isChecked = (targetClip?.renderCacheColorOutput ?: "Auto") == cacheOpt,
                                onClick = {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Render Cache Color Output: $cacheOpt") { proj ->
                                        val tl = proj.activeTimeline ?: return@mutateProject proj
                                        val updated = tl.copy(
                                            clips = tl.clips.map { c ->
                                                if (c.id in targetClipIds) c.copy(renderCacheColorOutput = cacheOpt) else c
                                            }
                                        )
                                        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                    }
                                }
                            )
                        }

                        buildList {
                            add(
                                ResolveContextMenuEntry(
                                    label = "Cut",
                                    shortcut = "Ctrl+X",
                                    onClick = { ResolveEditorialActions.cutSelectedClips(state, controller, ripple = state.cutRippleOn) }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Copy",
                                    shortcut = "Ctrl+C",
                                    onClick = { ResolveEditorialActions.copySelectedClips(state, controller) }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Paste",
                                    shortcut = "Ctrl+V",
                                    enabled = state.clipboardTimelineClips.isNotEmpty(),
                                    isDividerAfter = true,
                                    onClick = { ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = false) }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Split Clip at Playhead",
                                    shortcut = "Ctrl+\\",
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Split clip") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val split = TimelineEditEngine.bladeSplitAtFrame(
                                                timeline = tl,
                                                frame = tl.playheadFrame,
                                                selectedClipIds = targetClipIds,
                                                expandLinked = state.editLinkedSelection
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) split else it })
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Add Cross Dissolve (24f)",
                                    onClick = {
                                        val targetId = contextMenuClipId ?: return@ResolveContextMenuEntry
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Cross Dissolve") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val trkType = tl.clips.firstOrNull { it.id == targetId }?.trackType ?: TrackType.VIDEO
                                            val updated = TimelineEditEngine.applyTransitionSmart(
                                                timeline = tl,
                                                transition = TransitionSpec("Cross Dissolve", 24L, "Center"),
                                                targetTrackType = trkType,
                                                selectedClipIds = setOf(targetId),
                                                trimIfInsufficientHandles = true,
                                                linkedSelection = state.editLinkedSelection && !state.unlinkedSelectionOverride
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Add Smooth Cut (6f)",
                                    isDividerAfter = true,
                                    onClick = {
                                        val targetId = contextMenuClipId ?: return@ResolveContextMenuEntry
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Smooth Cut") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val trkType = tl.clips.firstOrNull { it.id == targetId }?.trackType ?: TrackType.VIDEO
                                            val updated = TimelineEditEngine.applyTransitionSmart(
                                                timeline = tl,
                                                transition = TransitionSpec("Smooth Cut", 6L, "Center"),
                                                targetTrackType = trkType,
                                                selectedClipIds = setOf(targetId),
                                                trimIfInsufficientHandles = true,
                                                linkedSelection = state.editLinkedSelection && !state.unlinkedSelectionOverride
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Change Clip Speed..."),
                                    shortcut = "R",
                                    onClick = { controller.updateUi { it.copy(showChangeClipSpeedModal = true) } }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Change Clip Duration..."),
                                    shortcut = "Ctrl+D",
                                    onClick = { controller.updateUi { it.copy(showChangeClipDurationModal = true) } }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Ripple Delete Silence..."),
                                    onClick = { controller.updateUi { it.copy(showRippleDeleteSilenceModal = true) } }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Create Subtitles from Audio..."),
                                    onClick = { controller.updateUi { it.copy(showCreateSubtitlesFromAudioModal = true) } }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = rAuto("Normalize Audio Levels..."),
                                    onClick = { controller.updateUi { it.copy(showNormalizeAudioModalGlobal = true) } }
                                )
                            )
                            if (contextMenuClipId != null) {
                                add(
                                    ResolveContextMenuEntry(
                                        label = rStr("Save Clip to Power Bins", "パワービンにクリップを保存"),
                                        onClick = {
                                            contextMenuClipId?.let { controller.saveTimelineClipToPowerBins(it) }
                                        }
                                    )
                                )
                            }
                            add(
                                ResolveContextMenuEntry(
                                    label = "Retime Controls",
                                    shortcut = "Ctrl+R",
                                    isChecked = targetClip?.showRetimeControls == true,
                                    onClick = {
                                        val nextVal = !(targetClip?.showRetimeControls ?: false)
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled Retime Controls") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val updated = tl.copy(
                                                clips = tl.clips.map { c ->
                                                    if (c.id in targetClipIds) c.copy(showRetimeControls = nextVal) else c
                                                }
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Freeze Frame",
                                    shortcut = "Shift+R",
                                    onClick = {
                                        val cid = contextMenuClipId ?: return@ResolveContextMenuEntry
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created Freeze Frame") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val clip = tl.clips.firstOrNull { it.id == cid } ?: return@mutateProject proj
                                            val frzAt = if (tl.playheadFrame in clip.recordStartFrame..clip.recordEndFrame) {
                                                tl.playheadFrame
                                            } else {
                                                clip.recordStartFrame + (clip.durationFrames / 2L).coerceAtLeast(1L)
                                            }
                                            val updated = TimelineEditEngine.insertFreezeFrameSegment(tl, cid, frzAt)
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Render Cache Color Output",
                                    children = renderCacheSubmenu,
                                    isDividerAfter = true
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "New Compound Clip...",
                                    onClick = {
                                        val nextNum = state.activeProject.mediaPool.count { it.type == MediaItemType.COMPOUND_CLIP } + 1
                                        onCompoundClipNameDraftChange("Compound Clip $nextNum")
                                        onShowNewCompoundDialogChange(true)
                                    }
                                )
                            )
                            if (canOpenNestedInTimeline) {
                                add(
                                    ResolveContextMenuEntry(
                                        label = "Open in Timeline",
                                        onClick = {
                                            controller.updateUi {
                                                it.copy(
                                                    selectedTimelineClipIds = targetClipIds,
                                                    cutViewerMode = "Timeline"
                                                )
                                            }
                                            ResolveEditorialActions.openNestedContainerInTimeline(
                                                state.copy(selectedTimelineClipIds = targetClipIds),
                                                controller,
                                                nestedContainerMedia?.id
                                            )
                                        }
                                    )
                                )
                            }
                            if (canFlattenMulticam) {
                                add(
                                    ResolveContextMenuEntry(
                                        label = "Flatten Multicam Clip",
                                        onClick = {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Flattened Multicam Clip") { proj ->
                                                val tl = proj.activeTimeline ?: return@mutateProject proj
                                                val expandedIds = TimelineEditEngine.expandWithLinkedIfEnabled(
                                                    tl,
                                                    targetClipIds,
                                                    state.editLinkedSelection && !state.unlinkedSelectionOverride
                                                )
                                                val flattened = TimelineEditEngine.flattenMulticamClips(
                                                    timeline = tl,
                                                    mediaPool = proj.mediaPool,
                                                    clipIds = expandedIds,
                                                    projectTimelines = proj.timelines
                                                )
                                                proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) flattened else it })
                                            }
                                        }
                                    )
                                )
                            }
                            add(
                                ResolveContextMenuEntry(
                                    label = "Decompose in Place",
                                    enabled = canDecompose,
                                    isDividerAfter = true,
                                    onClick = {
                                        val cid = contextMenuClipId ?: return@ResolveContextMenuEntry
                                        val tlId = timeline?.id ?: return@ResolveContextMenuEntry
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Decomposed Compound Clip in Place") { proj ->
                                            TimelineEditEngine.decomposeCompoundClip(proj, tlId, cid)
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Open in VFX Page",
                                    onClick = {
                                        val clip = targetClip ?: return@ResolveContextMenuEntry
                                        controller.updateUi {
                                            it.copy(
                                                selectedTimelineClipIds = setOf(clip.id),
                                                selectedEditPoint = null,
                                                selectedTimelineGap = null
                                            )
                                        }
                                        if (playhead !in clip.recordStartFrame until clip.recordEndFrame) {
                                            controller.seekTimelineFrame(clip.recordStartFrame)
                                        }
                                        controller.switchPage(ResolvePage.FUSION)
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Open in Color Page",
                                    isDividerAfter = true,
                                    onClick = {
                                        val clip = targetClip ?: return@ResolveContextMenuEntry
                                        controller.updateUi {
                                            it.copy(
                                                selectedTimelineClipIds = setOf(clip.id),
                                                selectedEditPoint = null,
                                                selectedTimelineGap = null
                                            )
                                        }
                                        if (playhead !in clip.recordStartFrame until clip.recordEndFrame) {
                                            controller.seekTimelineFrame(clip.recordStartFrame)
                                        }
                                        controller.switchPage(ResolvePage.COLOR)
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Clip Attributes...",
                                    enabled = targetClip?.mediaPoolItemId != null,
                                    onClick = {
                                        val mpId = targetClip?.mediaPoolItemId ?: return@ResolveContextMenuEntry
                                        controller.updateUi {
                                            it.copy(
                                                showClipAttributesDialog = true,
                                                clipAttributesTargetIds = setOf(mpId)
                                            )
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Enable Clip",
                                    shortcut = "D",
                                    isChecked = targetClip?.enabled != false,
                                    onClick = {
                                        val nextEnabled = !(targetClip?.enabled ?: true)
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, if (nextEnabled) "Enabled Clip" else "Disabled Clip") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val expandedIds = TimelineEditEngine.expandWithLinkedIfEnabled(
                                                tl,
                                                targetClipIds,
                                                state.editLinkedSelection && !state.unlinkedSelectionOverride
                                            )
                                            val updated = tl.copy(
                                                clips = tl.clips.map { c ->
                                                    if (c.id in expandedIds) c.copy(enabled = nextEnabled) else c
                                                }
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updated else it })
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Clip Color",
                                    children = clipColorSubmenu
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Find in Media Pool",
                                    enabled = targetClip?.mediaPoolItemId != null,
                                    isDividerAfter = true,
                                    onClick = {
                                        val mpId = targetClip?.mediaPoolItemId ?: return@ResolveContextMenuEntry
                                        val mpBinId = mediaMap[mpId]?.binId ?: "master"
                                        controller.updateUi {
                                            it.copy(
                                                cutLeftDrawer = "Media Pool",
                                                selectedBinId = mpBinId,
                                                selectedMediaPoolItemIds = setOf(mpId),
                                                sourceViewerMediaId = mpId,
                                                sourceViewerFrame = targetClip?.sourceStartFrame ?: 0L,
                                                statusBannerMessage = "Located '${mediaMap[mpId]?.name ?: mpId}' in Media Pool"
                                            )
                                        }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Ripple Delete",
                                    shortcut = "Shift+Backspace",
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Ripple Deleted Clip") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val deleted = TimelineEditEngine.deleteSelectedClips(
                                                timeline = tl,
                                                clipIds = targetClipIds,
                                                rippleDelete = true,
                                                isCutPagePrimaryTrack = true,
                                                expandLinked = state.editLinkedSelection
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) deleted else it })
                                        }
                                        controller.updateUi { it.copy(selectedTimelineClipIds = emptySet()) }
                                    }
                                )
                            )
                            add(
                                ResolveContextMenuEntry(
                                    label = "Lift Delete (Leave Gap)",
                                    shortcut = "Backspace",
                                    onClick = {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Lift Deleted Clip") { proj ->
                                            val tl = proj.activeTimeline ?: return@mutateProject proj
                                            val deleted = TimelineEditEngine.deleteSelectedClips(
                                                timeline = tl,
                                                clipIds = targetClipIds,
                                                rippleDelete = false,
                                                isCutPagePrimaryTrack = false,
                                                expandLinked = state.editLinkedSelection
                                            )
                                            proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) deleted else it })
                                        }
                                        controller.updateUi { it.copy(selectedTimelineClipIds = emptySet()) }
                                    }
                                )
                            )
                        }
                    }
                }

                ResolveCursorContextMenu(
                    expanded = contextMenuExpanded,
                    cursorOffsetPx = contextMenuCursorOffset,
                    onDismissRequest = onDismissContextMenu,
                    items = cutTimelineMenuEntries
                )

                if (showNewCompoundDialog) {
                    AlertDialog(
                        onDismissRequest = { onShowNewCompoundDialogChange(false) },
                        containerColor = ResolveColors.ElevatedCardBg,
                        titleContentColor = ResolveColors.TextPrimary,
                        textContentColor = ResolveColors.TextSecondary,
                        title = { Text("New Compound Clip", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
                        text = {
                            ResolveTextField(
                                value = compoundClipNameDraft,
                                onValueChange = onCompoundClipNameDraftChange,
                                placeholder = "Compound Clip Name",
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        confirmButton = {
                            ResolvePillButton(
                                text = "Create",
                                isPrimaryAccent = true,
                                onClick = {
                                    val cleanName = compoundClipNameDraft.trim().ifBlank { "Compound Clip 1" }
                                    val tlId = timeline?.id
                                    if (tlId != null && targetClipIds.isNotEmpty()) {
                                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created '$cleanName'") { proj ->
                                            TimelineEditEngine.createCompoundClip(
                                                project = proj,
                                                timelineId = tlId,
                                                selectedClipIds = targetClipIds,
                                                compoundName = cleanName,
                                                binId = SourceTapeHelper.writableTargetBinId(state.selectedBinId, proj.bins)
                                            )
                                        }
                                    }
                                    onShowNewCompoundDialogChange(false)
                                }
                            )
                        },
                        dismissButton = {
                            ResolvePillButton(text = "Cancel", onClick = { onShowNewCompoundDialogChange(false) })
                        }
                    )
                }
}
