/**
 * BookCut Studio — Freehand Annotations, Power Window Overlay, Frame Prefetch & Stereo Meter (`ui.viewer`).
 *
 * Completes the `ui.viewer` package with freehand marker/review stroke drawing (`ViewerAnnotationsOverlay`),
 * interactive Color Power Window shape handles (`ViewerPowerWindowOverlay`), even-dimension aspect-preserving
 * viewport sizing (`computeAspectEvenDimensions`), reusable `Bitmap` pixel blitting & lookahead playback
 * frame prefetching (`renderViewerIntoReusableBitmap`, `prefetchUpcomingPlaybackFrames`, `renderSourceViewerPixels`),
 * and the vertical stereo dBFS peak meter (`ResolveStereoPeakMeter`).
 *
 * 日本語:
 * BookCut Studio の手描きアノテーション・パワーウィンドウ枠・先読みピクセル描画・ステレオメーター（`ui.viewer`）。
 * ビューア上のフリーハンド注釈描画、パワーウィンドウ形状オーバーレイ、偶数ピクセルアスペクト計算、
 * 再利用 Bitmap への高速ピクセル転送と再生時ルックアヘッド先読みデコード処理、
 * およびスリム垂直ステレオ dBFS ピークメーター（`ResolveStereoPeakMeter`）を提供します。
 */
package io.github.bookcut.studio.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.map

/**
 * Freehand grease-pencil annotation stroke renderer and pointer drawing surface over the video frame.
 * 日本語: 映像フレーム上にフリーハンドの手描き注釈ストロークを描画・入力するアノテーションオーバーレイ。
 */
@Composable
internal fun ViewerAnnotationsOverlay(
    strokes: List<ViewerAnnotationStroke>,
    interactive: Boolean,
    onAddStroke: ((ViewerAnnotationStroke) -> Unit)?,
    onClearStrokes: (() -> Unit)?
) {
    var activeColorHex by remember { mutableLongStateOf(0xFFEE5340L) }
    val livePoints = remember { mutableStateListOf<CurveControlPoint>() }
    val curAddStroke by rememberUpdatedState(onAddStroke)
    val curColorHex by rememberUpdatedState(activeColorHex)

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (interactive && onAddStroke != null) {
                        Modifier.pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    livePoints.clear()
                                    val w = size.width.coerceAtLeast(1).toFloat()
                                    val h = size.height.coerceAtLeast(1).toFloat()
                                    livePoints.add(
                                        CurveControlPoint(
                                            x = (start.x / w).coerceIn(0f, 1f),
                                            y = (start.y / h).coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val w = size.width.coerceAtLeast(1).toFloat()
                                    val h = size.height.coerceAtLeast(1).toFloat()
                                    livePoints.add(
                                        CurveControlPoint(
                                            x = (change.position.x / w).coerceIn(0f, 1f),
                                            y = (change.position.y / h).coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                onDragEnd = {
                                    if (livePoints.size >= 2) {
                                        curAddStroke?.invoke(
                                            ViewerAnnotationStroke(
                                                colorHex = curColorHex,
                                                strokeWidth = 3.5f,
                                                pointsNormalized = livePoints.toList()
                                            )
                                        )
                                    }
                                    livePoints.clear()
                                },
                                onDragCancel = {
                                    livePoints.clear()
                                }
                            )
                        }
                    } else Modifier
                )
        ) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas

            fun drawStrokePoints(pts: List<CurveControlPoint>, hex: Long, widthPx: Float) {
                if (pts.size < 2) return
                val path = Path().apply {
                    moveTo(pts.first().x * w, pts.first().y * h)
                    for (i in 1 until pts.size) {
                        lineTo(pts[i].x * w, pts[i].y * h)
                    }
                }
                drawPath(
                    path = path,
                    color = Color((hex.toInt() and 0x00FFFFFF) or (0xFF shl 24)),
                    style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            strokes.forEach { st ->
                drawStrokePoints(st.pointsNormalized, st.colorHex, st.strokeWidth)
            }
            if (livePoints.size >= 2) {
                drawStrokePoints(livePoints, activeColorHex, 3.5f)
            }
        }

        if (interactive) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xCC18191C))
                    .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(0xFFEE5340L, 0xFFFFD54FL, 0xFF27C956L, 0xFF4DD0E1L, 0xFFFFFFFFL).forEach { hex ->
                    val sel = activeColorHex == hex
                    Box(
                        modifier = Modifier
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(Color((hex.toInt() and 0x00FFFFFF) or (0xFF shl 24)))
                            .border(if (sel) 1.5.dp else 0.5.dp, if (sel) Color.White else Color.Black, CircleShape)
                            .clickable { activeColorHex = hex }
                    )
                }
                if (onClearStrokes != null) {
                    Text(
                        text = "Clear",
                        fontSize = 9.sp,
                        color = ResolveColors.CoralRed,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .clickable { onClearStrokes() }
                    )
                }
            }
        }
    }
}

/**
 * Interactive Color Power Window wireframe overlay (`Linear`, `Circle`, `Polygon`, `Curve`, `Gradient`) with feather handles.
 * 日本語: カラーページのパワーウィンドウ形状（円形・線形・ポリゴン・グラデーション）とフェザー幅を操作するオーバーレイ。
 */
@Composable
internal fun ViewerPowerWindowOverlay(
    spec: PowerWindowSpec,
    onUpdatePowerWindow: ((PowerWindowSpec) -> Unit)?
) {
    val currentSpec by rememberUpdatedState(spec)
    val currentUpdater by rememberUpdatedState(onUpdatePowerWindow)
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    val upd = currentUpdater ?: return@detectDragGestures
                    change.consume()
                    val w = size.width.coerceAtLeast(1).toFloat()
                    val h = size.height.coerceAtLeast(1).toFloat()
                    val dx = (dragAmount.x.takeIf { it.isFinite() } ?: 0f) / w
                    val dy = (dragAmount.y.takeIf { it.isFinite() } ?: 0f) / h
                    val baseCx = currentSpec.centerX.takeIf { it.isFinite() } ?: 0.5f
                    val baseCy = currentSpec.centerY.takeIf { it.isFinite() } ?: 0.5f
                    val nextCx = (baseCx + dx).coerceIn(-0.5f, 1.5f)
                    val nextCy = (baseCy + dy).coerceIn(-0.5f, 1.5f)
                    val deltaCx = nextCx - baseCx
                    val deltaCy = nextCy - baseCy
                    val updatedPts = if ((currentSpec.shape == PowerWindowShape.POLYGON || currentSpec.shape == PowerWindowShape.CURVE) &&
                        currentSpec.points.size >= 3
                    ) {
                        currentSpec.points.map { p -> p.copy(x = p.x + deltaCx, y = p.y + deltaCy) }
                    } else {
                        currentSpec.points
                    }
                    upd(
                        currentSpec.copy(
                            centerX = nextCx,
                            centerY = nextCy,
                            points = updatedPts
                        )
                    )
                }
            }
    ) {
        if (size.width <= 4f || size.height <= 4f) return@Canvas
        val panOff = (spec.pan.takeIf { it.isFinite() } ?: 0f) / 100f
        val tiltOff = -(spec.tilt.takeIf { it.isFinite() } ?: 0f) / 100f
        val aspectMod = ((spec.aspect.takeIf { it.isFinite() } ?: 50f) / 50f).coerceIn(0.1f, 4f)
        val cosPitch = cos(Math.toRadians((spec.pitch.takeIf { it.isFinite() } ?: 0f).toDouble())).toFloat().coerceAtLeast(0.15f)
        val cosYaw = cos(Math.toRadians((spec.yaw.takeIf { it.isFinite() } ?: 0f).toDouble())).toFloat().coerceAtLeast(0.15f)
        val baseCenterX = spec.centerX.takeIf { it.isFinite() } ?: 0.5f
        val baseCenterY = spec.centerY.takeIf { it.isFinite() } ?: 0.5f
        val safeCx = (baseCenterX + panOff).coerceIn(-0.5f, 1.5f)
        val safeCy = (baseCenterY + tiltOff).coerceIn(-0.5f, 1.5f)
        val safeSx = ((spec.sizeX.takeIf { it.isFinite() }?.coerceAtLeast(0.01f) ?: 0.35f) * aspectMod * cosYaw).coerceIn(0.01f, 2f)
        val safeSy = ((spec.sizeY.takeIf { it.isFinite() }?.coerceAtLeast(0.01f) ?: 0.35f) * cosPitch).coerceIn(0.01f, 2f)
        val effOutSoft = if (spec.outsideSoftness >= 0f) spec.outsideSoftness else spec.softness
        val effInSoft = if (spec.insideSoftness >= 0f) spec.insideSoftness else spec.softness
        val baseOutSoftFrac = (effOutSoft.takeIf { it.isFinite() }?.coerceIn(0f, 100f) ?: 10f) / 100f
        val baseInSoftFrac = (effInSoft.takeIf { it.isFinite() }?.coerceIn(0f, 100f) ?: 10f) / 100f

        val cx = size.width * safeCx
        val cy = size.height * safeCy
        val rx = (size.width * safeSx).coerceAtLeast(2f)
        val ry = (size.height * safeSy).coerceAtLeast(2f)
        val sTop = ry * ((if (spec.softEdge1 >= 0f) spec.softEdge1 else effOutSoft).coerceIn(0f, 100f) / 100f)
        val sBottom = ry * ((if (spec.softEdge2 >= 0f) spec.softEdge2 else effOutSoft).coerceIn(0f, 100f) / 100f)
        val sLeft = rx * ((if (spec.softEdge3 >= 0f) spec.softEdge3 else effOutSoft).coerceIn(0f, 100f) / 100f)
        val sRight = rx * ((if (spec.softEdge4 >= 0f) spec.softEdge4 else effOutSoft).coerceIn(0f, 100f) / 100f)
        val rotDeg = spec.rotate.takeIf { it.isFinite() } ?: 0f

        if ((spec.shape == PowerWindowShape.POLYGON || spec.shape == PowerWindowShape.CURVE) && spec.points.size >= 3) {
            val radPos = Math.toRadians(rotDeg.toDouble())
            val cosR = cos(radPos).toFloat()
            val sinR = sin(radPos).toFloat()
            val screenPts = spec.points.map { pt ->
                val lx = pt.x - baseCenterX
                val ly = pt.y - baseCenterY
                val nx = safeCx + (lx * cosR - ly * sinR)
                val ny = safeCy + (lx * sinR + ly * cosR)
                Offset(nx * size.width, ny * size.height)
            }
            val polyPath = Path().apply {
                if (spec.shape == PowerWindowShape.CURVE) {
                    val n = screenPts.size
                    moveTo(screenPts[0].x, screenPts[0].y)
                    for (i in 0 until n) {
                        val pPrev = screenPts[(i - 1 + n) % n]
                        val p0 = screenPts[i]
                        val p1 = screenPts[(i + 1) % n]
                        val pNext = screenPts[(i + 2) % n]
                        val cp1x = p0.x + (p1.x - pPrev.x) / 6f
                        val cp1y = p0.y + (p1.y - pPrev.y) / 6f
                        val cp2x = p1.x - (pNext.x - p0.x) / 6f
                        val cp2y = p1.y - (pNext.y - p0.y) / 6f
                        cubicTo(cp1x, cp1y, cp2x, cp2y, p1.x, p1.y)
                    }
                    close()
                } else {
                    screenPts.forEachIndexed { idx, pt ->
                        if (idx == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
                    }
                    close()
                }
            }
            drawPath(polyPath, Color.White, style = Stroke(width = 1.5f))
            screenPts.forEach { pt ->
                drawCircle(color = ResolveColors.FairlightEqCyan, radius = 3.5f, center = pt)
            }
        } else {
            withTransform({
                rotate(degrees = rotDeg, pivot = Offset(cx, cy))
            }) {
                when (spec.shape) {
                    PowerWindowShape.CIRCLE -> {
                        drawOval(
                            color = Color.White,
                            topLeft = Offset(cx - rx, cy - ry),
                            size = Size(rx * 2f, ry * 2f),
                            style = Stroke(width = 1.5f)
                        )
                        drawOval(
                            color = ResolveColors.CoralRed.copy(alpha = 0.75f),
                            topLeft = Offset(cx - rx - sLeft, cy - ry - sTop),
                            size = Size((rx * 2f + sLeft + sRight).coerceAtLeast(2f), (ry * 2f + sTop + sBottom).coerceAtLeast(2f)),
                            style = Stroke(
                                width = 1f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f)
                            )
                        )
                    }
                    PowerWindowShape.GRADIENT -> {
                        val span = hypot(size.width, size.height) * 1.5f
                        drawLine(
                            color = Color.White,
                            start = Offset(cx, cy - span),
                            end = Offset(cx, cy + span),
                            strokeWidth = 1.5f
                        )
                        val inX = cx - rx * (baseInSoftFrac * 4f).coerceIn(0.02f, 2f)
                        val outX = cx + rx * (baseOutSoftFrac * 4f).coerceIn(0.02f, 2f)
                        drawLine(
                            color = ResolveColors.CoralRed.copy(alpha = 0.65f),
                            start = Offset(inX, cy - span),
                            end = Offset(inX, cy + span),
                            strokeWidth = 1f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f)
                        )
                        drawLine(
                            color = ResolveColors.CoralRed.copy(alpha = 0.8f),
                            start = Offset(outX, cy - span),
                            end = Offset(outX, cy + span),
                            strokeWidth = 1f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f)
                        )
                        drawLine(
                            color = ResolveColors.FairlightEqCyan,
                            start = Offset(cx - rx, cy),
                            end = Offset(cx + rx, cy),
                            strokeWidth = 1.6f
                        )
                        val aw = 6f
                        drawLine(ResolveColors.FairlightEqCyan, Offset(cx + rx, cy), Offset(cx + rx - aw, cy - aw * 0.7f), 1.6f)
                        drawLine(ResolveColors.FairlightEqCyan, Offset(cx + rx, cy), Offset(cx + rx - aw, cy + aw * 0.7f), 1.6f)
                    }
                    else -> {
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(cx - rx, cy - ry),
                            size = Size(rx * 2f, ry * 2f),
                            style = Stroke(width = 1.5f)
                        )
                        drawRect(
                            color = ResolveColors.CoralRed.copy(alpha = 0.75f),
                            topLeft = Offset(cx - rx - sLeft, cy - ry - sTop),
                            size = Size((rx * 2f + sLeft + sRight).coerceAtLeast(2f), (ry * 2f + sTop + sBottom).coerceAtLeast(2f)),
                            style = Stroke(
                                width = 1f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f)
                            )
                        )
                    }
                }
            }
        }
        drawCircle(color = ResolveColors.CoralRed, radius = 4f, center = Offset(cx, cy))
    }
}

/**
 * Conflated render request payload dispatched from the UI playhead/state observer to the frame compositor worker.
 * 日本語: UI の再生ヘッド・状態監視からバックグラウンド合成ワーカーへ送られるフレーム描画リクエストモデル。
 */
internal data class ViewerRenderRequest(
    val project: ResolveProject,
    val isSourceViewer: Boolean,
    val sourceMediaItem: MediaPoolItem?,
    val timeline: TimelineModel?,
    val frameIndex: Long,
    val isPlaying: Boolean,
    val bypassColorAndFusion: Boolean,
    val splitScreenWipe: Boolean,
    val safeSplitPos: Float,
    val highlightMatteNodeId: String?,
    val customLuts: Map<String, CubeLut3D>,
    val liveW: Int,
    val liveH: Int,
    val pausedW: Int,
    val pausedH: Int,
    val proxyHandlingMode: ProxyHandlingMode = ProxyHandlingMode.PREFER_PROXIES,
    val useOptimizedMedia: Boolean = true,
    val renderCacheRevision: Long = 0L,
    val suppressDynamicZoom: Boolean = false
)

/**
 * Computes aspect-ratio-preserving even `(width, height)` pixel dimensions bounded by [maxEdge] for codec/bitmap safety.
 * 日本語: アスペクト比を維持しつつ最大辺 [maxEdge] 以下かつ偶数ピクセルに揃えた `(width, height)` 解像度を算出します。
 */
internal fun computeAspectEvenDimensions(resW: Int, resH: Int, maxEdge: Int): Pair<Int, Int> {
    val safeMax = maxEdge.coerceIn(32, 3840)
    return if (resW >= resH) {
        val w = safeMax
        val rawH = (safeMax.toFloat() / resW.coerceAtLeast(1).toFloat()) * resH.toFloat()
        val h = (if (rawH.isFinite()) rawH.roundToInt() else 180).coerceAtLeast(32)
        (w and 0xFFFE).coerceAtLeast(16) to (h and 0xFFFE).coerceAtLeast(16)
    } else {
        val h = safeMax
        val rawW = (safeMax.toFloat() / resH.coerceAtLeast(1).toFloat()) * resW.toFloat()
        val w = (if (rawW.isFinite()) rawW.roundToInt() else 180).coerceAtLeast(32)
        (w and 0xFFFE).coerceAtLeast(16) to (h and 0xFFFE).coerceAtLeast(16)
    }
}

/**
 * Evaluates a timeline frame into raw `ARGB_8888` integer pixels via `TimelineFrameCompositor`.
 * 日本語: `TimelineFrameCompositor` を介して指定フレームの `ARGB_8888` ピクセル配列を合成します。
 */
internal fun renderViewerPixels(
    context: Context,
    req: ViewerRenderRequest,
    safeW: Int,
    safeH: Int,
    precision: DecodePrecision
): IntArray {
    return if (req.isSourceViewer) {
        renderSourceViewerPixels(
            context = context,
            project = req.project,
            sourceMediaItem = req.sourceMediaItem,
            frameIndex = req.frameIndex,
            w = safeW,
            h = safeH,
            precision = precision,
            proxyHandlingMode = req.proxyHandlingMode,
            useOptimizedMedia = req.useOptimizedMedia
        )
    } else if (req.timeline != null) {
        TimelineFrameCompositor.renderTimelineFrame(
            context = context,
            project = req.project,
            timeline = req.timeline,
            frameIndex = req.frameIndex,
            width = safeW,
            height = safeH,
            bypassColorAndFusion = req.bypassColorAndFusion,
            splitScreenWipe = req.splitScreenWipe,
            splitScreenPosition = req.safeSplitPos,
            highlightMatteNodeId = req.highlightMatteNodeId,
            customLuts = req.customLuts,
            precision = precision,
            burnInSubtitles = false,
            burnInData = false,
            proxyHandlingMode = req.proxyHandlingMode,
            useOptimizedMedia = req.useOptimizedMedia,
            suppressDynamicZoomForOverlay = req.suppressDynamicZoom
        ).gradedPixels
    } else {
        IntArray(safeW * safeH) { 0xFF000000.toInt() }
    }
}

/**
 * Composites a timeline frame into a reusable `ARGB_8888` [Bitmap] buffer to minimize GC pressure during playback.
 * 日本語: 再生中の GC 負荷を抑えるため、再利用可能な `ARGB_8888` [Bitmap] バッファへタイムライン合成フレームを描画します。
 */
internal fun renderViewerIntoReusableBitmap(
    context: Context,
    req: ViewerRenderRequest,
    targetW: Int,
    targetH: Int,
    precision: DecodePrecision,
    slotArray: Array<Bitmap?>,
    slotIndex: Int
): ImageBitmap {
    val safeW = targetW.coerceAtLeast(16)
    val safeH = targetH.coerceAtLeast(16)
    val pixels = renderViewerPixels(
        context = context,
        req = req,
        safeW = safeW,
        safeH = safeH,
        precision = precision
    )
    val existing = slotArray.getOrNull(slotIndex)
    val mutableBmp: Bitmap? = if (
        existing != null &&
        !existing.isRecycled &&
        existing.isMutable &&
        existing.width == safeW &&
        existing.height == safeH
    ) {
        existing
    } else {
        runCatching { Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888) }.getOrNull()?.also { created ->
            if (slotIndex in slotArray.indices) {
                slotArray[slotIndex] = created
            }
        }
    }
    if (mutableBmp != null && mutableBmp.width == safeW && mutableBmp.height == safeH) {
        mutableBmp.setPixels(pixels, 0, safeW, 0, 0, safeW, safeH)
        return mutableBmp.asImageBitmap()
    }
    return Bitmap.createBitmap(pixels, safeW, safeH, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * Warms the media decode cache ahead of the playhead during active forward or reverse shuttle playback.
 * 日本語: 再生中に再生ヘッド先のフレームをバックグラウンドで先読みデコードし、キャッシュをウォームアップします。
 */
internal fun prefetchUpcomingPlaybackFrames(
    context: Context,
    req: ViewerRenderRequest,
    lastPrewarmedCutClipId: String?
): String? {
    val tl = req.timeline ?: return lastPrewarmedCutClipId
    val safeW = req.liveW.coerceAtLeast(16)
    val safeH = req.liveH.coerceAtLeast(16)
    val preferProxy = req.proxyHandlingMode != ProxyHandlingMode.DISABLE_ALL_PROXIES
    val enabledVTrackIndices = tl.tracks
        .filter { it.type == TrackType.VIDEO && it.isEnabled }
        .map { it.index }
        .toSet()

    fun findActiveVideoClipAt(tlFrame: Long): TimelineClip? {
        val v1 = tl.clips.firstOrNull { c ->
            c.trackType == TrackType.VIDEO &&
                c.enabled &&
                c.trackIndex == 1 &&
                (enabledVTrackIndices.isEmpty() || 1 in enabledVTrackIndices) &&
                tlFrame in c.recordStartFrame until c.recordEndFrame
        }
        if (v1 != null) return v1
        return tl.clips
            .filter { c ->
                c.trackType == TrackType.VIDEO &&
                    c.enabled &&
                    (enabledVTrackIndices.isEmpty() || c.trackIndex in enabledVTrackIndices) &&
                    tlFrame in c.recordStartFrame until c.recordEndFrame
            }
            .maxByOrNull { it.trackIndex }
    }

    fun resolvePlayableMedia(clip: TimelineClip, mcRefFrame: Long): Triple<MediaPoolItem, Long, Long>? {
        val mediaId = clip.mediaPoolItemId ?: return null
        val item = req.project.mediaPool.firstOrNull { it.id == mediaId } ?: return null
        if (item.type == MediaItemType.MULTICAM_CLIP && item.multicamAngles.isNotEmpty()) {
            val angleIdx = clip.activeMulticamVideoAngle
            val matching = item.multicamAngles
                .filter { it.angleIndex == angleIdx }
                .sortedBy { it.timelineStartOffsetFrames }
            val activeAngle = if (matching.size > 1) {
                matching.lastOrNull { mcRefFrame >= it.timelineStartOffsetFrames } ?: matching.first()
            } else {
                matching.firstOrNull()
                    ?: item.multicamAngles.getOrElse(angleIdx.coerceAtLeast(0)) { item.multicamAngles.first() }
            }
            val angleMedia = req.project.mediaPool.firstOrNull { it.id == activeAngle.mediaItemId } ?: return null
            if ((angleMedia.filePathOrUri.isBlank() && angleMedia.parentMediaId == null) || angleMedia.type == MediaItemType.AUDIO) {
                return null
            }
            return Triple(angleMedia, activeAngle.syncOffsetFrames, activeAngle.timelineStartOffsetFrames)
        }
        if ((item.filePathOrUri.isBlank() && item.parentMediaId == null) || item.type == MediaItemType.AUDIO) {
            return null
        }
        return Triple(item, 0L, 0L)
    }

    fun decodeClipPrefetch(clip: TimelineClip, tlFrame: Long): Boolean {
        val rawClipFrame = if (tlFrame >= clip.recordStartFrame) {
            clip.computeSourceFrameAt(tlFrame)
        } else {
            val preCutDelta = tlFrame - clip.recordStartFrame
            val speedScale = ((clip.properties.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(1f, 10000f)) / 100.0
            val baseSrc = clip.computeSourceFrameAt(clip.recordStartFrame)
            if (clip.properties.reverseSpeed) {
                baseSrc - kotlin.math.round(preCutDelta * speedScale).toLong()
            } else {
                baseSrc + kotlin.math.round(preCutDelta * speedScale).toLong()
            }
        }
        val (resolvedItem, angleOffset, angleStartOffset) = resolvePlayableMedia(clip, rawClipFrame) ?: return false
        val maxValidFrame = (resolvedItem.durationFrames - 1L).coerceAtLeast(0L)
        val srcFrame = (rawClipFrame + angleOffset - angleStartOffset).coerceIn(0L, maxValidFrame)
        runCatching {
            RealMediaDecoder.decodeFramePixels(
                context = context,
                item = resolvedItem,
                frameIndex = srcFrame,
                width = safeW,
                height = safeH,
                scalingPreset = req.project.settings.inputMismatchBehavior,
                precision = DecodePrecision.PLAYBACK_STREAM,
                preferProxy = preferProxy,
                mediaPool = req.project.mediaPool,
                proxyHandlingMode = req.proxyHandlingMode,
                useOptimizedMedia = req.useOptimizedMedia
            )
        }
        return true
    }

    fun resolveTransitionBounds(cutFrame: Long, tr: TransitionSpec): Pair<Long, Long> {
        val d = tr.durationFrames.coerceAtLeast(2L)
        val alignLower = tr.alignment.trim().lowercase(java.util.Locale.US)
        val winStart = when {
            alignLower == "left" || alignLower.startsWith("start") -> cutFrame
            alignLower == "right" || alignLower.startsWith("end") -> cutFrame - d
            else -> cutFrame - d / 2L
        }
        return winStart to (winStart + d)
    }

    // 1. 2-frame lookahead warm-up at F + 2 (including both overlapping clips inside an active transition!)
    val lookaheadTlFrame = req.frameIndex + 2L
    val clipPlus2 = findActiveVideoClipAt(lookaheadTlFrame)
    if (clipPlus2 != null) {
        decodeClipPrefetch(clipPlus2, lookaheadTlFrame)
        val sameTrackClips = tl.clips.filter { c ->
            c.id != clipPlus2.id &&
                c.trackType == TrackType.VIDEO &&
                c.enabled &&
                c.trackIndex == clipPlus2.trackIndex
        }
        val prevPartner = sameTrackClips.firstOrNull { abs(clipPlus2.recordStartFrame - it.recordEndFrame) <= 1L }
        val prevTr = clipPlus2.startTransition ?: prevPartner?.endTransition
        if (prevPartner != null && prevTr != null) {
            val (wStart, wEnd) = resolveTransitionBounds(clipPlus2.recordStartFrame, prevTr)
            if (lookaheadTlFrame in wStart until wEnd) {
                decodeClipPrefetch(prevPartner, lookaheadTlFrame)
            }
        }
        val nextPartner = sameTrackClips.firstOrNull { abs(it.recordStartFrame - clipPlus2.recordEndFrame) <= 1L }
        val nextTr = nextPartner?.startTransition ?: clipPlus2.endTransition
        if (nextPartner != null && nextTr != null) {
            val (wStart, wEnd) = resolveTransitionBounds(nextPartner.recordStartFrame, nextTr)
            if (lookaheadTlFrame in wStart until wEnd) {
                decodeClipPrefetch(nextPartner, lookaheadTlFrame)
            }
        }
    }

    // 2. Cut & transition boundary pre-warm when within 30 frames of cut or incoming transition start
    var updatedPrewarmedId = lastPrewarmedCutClipId
    val curClip = findActiveVideoClipAt(req.frameIndex)
    if (curClip != null) {
        val nextClip = tl.clips
            .filter { c ->
                c.id != curClip.id &&
                    c.trackType == TrackType.VIDEO &&
                    c.enabled &&
                    (enabledVTrackIndices.isEmpty() || c.trackIndex in enabledVTrackIndices) &&
                    c.recordStartFrame in (curClip.recordEndFrame - 1L)..(curClip.recordEndFrame + 2L)
            }
            .sortedBy { if (it.trackIndex == curClip.trackIndex) 0 else 1 }
            .firstOrNull()
        if (nextClip != null) {
            val upcomingTr = nextClip.startTransition ?: curClip.endTransition
            val (incomingStartFrame, incomingEndFrame) = if (upcomingTr != null) {
                resolveTransitionBounds(nextClip.recordStartFrame, upcomingTr)
            } else {
                nextClip.recordStartFrame to nextClip.recordStartFrame
            }
            val framesRemaining = curClip.recordEndFrame - req.frameIndex
            val framesUntilTransition = incomingStartFrame - req.frameIndex
            val shouldPrewarm = framesRemaining in 1L..30L ||
                (upcomingTr != null && framesUntilTransition <= 30L && req.frameIndex < incomingEndFrame)
            if (shouldPrewarm && nextClip.id != updatedPrewarmedId) {
                val prewarmTlFrame = maxOf(req.frameIndex, incomingStartFrame)
                if (decodeClipPrefetch(nextClip, prewarmTlFrame)) {
                    updatedPrewarmedId = nextClip.id
                }
            }
        }
    }
    return updatedPrewarmedId
}

/**
 * Decodes raw ungraded source media pixels for the Source Viewer (strictly bypassing Color and Fusion pipelines).
 * 日本語: ソースビューア向けにカラーおよび VFX パイプラインをバイパスした未加工ソースフレームをデコードします。
 */
internal fun renderSourceViewerPixels(
    context: Context,
    project: ResolveProject,
    sourceMediaItem: MediaPoolItem?,
    frameIndex: Long,
    w: Int,
    h: Int,
    precision: DecodePrecision,
    proxyHandlingMode: ProxyHandlingMode = project.settings.proxyHandlingModeEnum,
    useOptimizedMedia: Boolean = true
): IntArray {
    val safeW = w.coerceAtLeast(1)
    val safeH = h.coerceAtLeast(1)
    if (sourceMediaItem == null) {
        return IntArray(safeW * safeH) { 0xFF000000.toInt() }
    }
    if (sourceMediaItem.type == MediaItemType.PHOTO_ALBUM) {
        val album = project.photoAlbums.firstOrNull { it.id == sourceMediaItem.linkedPhotoAlbumId }
        val photoIds = album?.photoMediaIds.orEmpty()
        if (photoIds.isEmpty()) return IntArray(safeW * safeH) { 0xFF000000.toInt() }
        val safeIdx = ((frameIndex.coerceAtLeast(0L) / 120L).toInt()).coerceIn(0, photoIds.lastIndex)
        val chosenId = album?.selectedPhotoMediaId ?: photoIds[safeIdx]
        val stillItem = project.mediaPool.firstOrNull { it.id == chosenId }
            ?: return IntArray(safeW * safeH) { 0xFF000000.toInt() }
        return RealMediaDecoder.decodeFramePixels(
            context = context,
            item = stillItem,
            frameIndex = 0L,
            width = safeW,
            height = safeH,
            scalingPreset = project.settings.inputMismatchBehavior,
            precision = precision,
            preferProxy = proxyHandlingMode != ProxyHandlingMode.DISABLE_ALL_PROXIES,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia,
            mediaPool = project.mediaPool
        )
    }
    if (sourceMediaItem.type == MediaItemType.TIMELINE || sourceMediaItem.type == MediaItemType.COMPOUND_CLIP) {
        val refId = sourceMediaItem.linkedTimelineId ?: sourceMediaItem.timelineRefId
        val linkedTl = project.timelines.firstOrNull { it.id == refId }
            ?: return IntArray(safeW * safeH) { 0xFF000000.toInt() }
        return TimelineFrameCompositor.renderTimelinePixels(
            context = context,
            project = project,
            timeline = linkedTl,
            frameIndex = frameIndex,
            width = safeW,
            height = safeH,
            bypassColorAndFusion = true,
            precision = precision,
            burnInSubtitles = false,
            burnInData = false,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia
        )
    }
    return TimelineFrameCompositor.renderSingleClipSourcePixels(
        context = context,
        project = project,
        clip = null,
        mediaItem = sourceMediaItem,
        localFrame = frameIndex.coerceAtLeast(0L),
        width = safeW,
        height = safeH,
        precision = precision,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia
    )
}

/**
 * Slim vertical stereo dBFS audio meter (`-60..0 dBFS`)
 * along the right edge of the Cut Viewer and Edit/Cut Mixer strips.
 *
 * 日本語: Cut ビューア右端やコンパクトミキサー横に配置されるスリム垂直ステレオ dBFS ピークメーター（`-60..0 dBFS`）です。
 */
@Composable
fun ResolveStereoPeakMeter(
    leftDb: Float,
    rightDb: Float,
    modifier: Modifier = Modifier,
    showScaleLabels: Boolean = true
) {
    Row(
        modifier = modifier
            .background(ResolveColors.GlobalBarBg)
            .border(0.5.dp, ResolveColors.DockGutter)
            .padding(horizontal = 3.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showScaleLabels) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                listOf("0", "-5", "-10", "-15", "-20", "-30", "-40", "-50").forEach { mark ->
                    Text(
                        text = mark,
                        fontSize = 7.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextMuted,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.width(2.dp))
        }

        Canvas(
            modifier = Modifier
                .width(10.dp)
                .fillMaxHeight()
        ) {
            if (size.width <= 2f || size.height <= 4f) return@Canvas
            val barW = ((size.width - 2f) * 0.5f).coerceAtLeast(1f)
            val h = size.height
            drawRect(Color(0xFF0E0E10), Offset(0f, 0f), Size(barW, h))
            drawRect(Color(0xFF0E0E10), Offset(barW + 2f, 0f), Size(barW, h))

            fun drawChannel(x: Float, rawDb: Float) {
                val safeDb = rawDb.takeIf { it.isFinite() } ?: -60f
                val norm = ((safeDb.coerceIn(-60f, 0f) + 60f) / 60f).coerceIn(0f, 1f)
                val fillH = (h * norm).coerceIn(0f, h)
                val topY = h - fillH
                val warnY = h * (1f - (50f / 60f)) // -10 dB
                val clipY = h * (1f - (57f / 60f)) // -3 dB

                val greenTop = max(topY, warnY)
                if (greenTop < h) {
                    drawRect(ResolveColors.MeterSafeGreen, Offset(x, greenTop), Size(barW, (h - greenTop).coerceAtLeast(0f)))
                }
                if (topY < warnY) {
                    val yellowTop = max(topY, clipY)
                    drawRect(ResolveColors.MeterWarnYellow, Offset(x, yellowTop), Size(barW, (warnY - yellowTop).coerceAtLeast(0f)))
                }
                if (topY < clipY) {
                    drawRect(ResolveColors.MeterClipRed, Offset(x, topY), Size(barW, (clipY - topY).coerceAtLeast(0f)))
                }
                val peakY = (topY - 3f).coerceIn(2f, (h - 2f).coerceAtLeast(2f))
                drawLine(ResolveColors.CoralRed, Offset(x, peakY), Offset(x + barW, peakY), 1.5f)
            }

            drawChannel(0f, leftDb)
            drawChannel(barW + 2f, rightDb)
        }
    }
}
