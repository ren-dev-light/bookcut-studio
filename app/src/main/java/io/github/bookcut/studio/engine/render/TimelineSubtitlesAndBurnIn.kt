/**
 * Effective track/clip subtitle style resolution, multi-line subtitle cue layout with auto-fit scaling,
 * cropped premultiplied-alpha LRU strip blending, Data Burn-In HUD overlays, and headless 5x7 bitmap glyphs.
 *
 * Subtitle & Data Burn-In Details:
 * - Subtitle Opacity & Auto-Fit (`prepareSubtitleCueLayout`): Resolves track vs per-clip style overrides,
 *   auto-scales long lines to fit within `92%` frame width, positions cues by region (Top / Center / Bottom),
 *   and enforces the `textBackgroundOpacity <= 0.005f -> 0` gate so zero-opacity backgrounds never draw dark pills.
 * - Premultiplied Strip Blender (`rasterizeCroppedSubtitleEntry` / `blendSubtitleStripInPlace`): Rasterizes
 *   active subtitle cues once into a minimal horizontal/vertical strip cached in `subtitleOverlayLruCache`
 *   and composites in-place with fast integer premultiplied-over math.
 * - Data Burn-In (`burnInCombinedFrameOverlaysInPlace`): Renders record/source timecode, frame numbers,
 *   clip/reel metadata, custom burn-in text, and fallback 5x7 pixel-font glyphs.
 *
 * 日本語概要 (字幕レイアウト＆LRUストリップ合成・データバーンイン・5x7ビットマップフォント):
 * - トラック共通スタイルと個別クリップスタイルの優先解決、画面幅92%以内への自動フォント縮小、表示リージョン配置 (上/中/下)、
 *   および背景不透明度 `<= 0.005f` 時の完全透明ゲート処理 (`subBgAlpha = 0`) を行う字幕レイアウトエンジンです。
 * - アクティブな字幕キュー最小矩形ストリップを事前乗算済みアルファ (Premultiplied Alpha) 形式で LRU キャッシュし、
 *   高速な整数ブレンドでフレームへインプレース合成します。
 * - タイムコード・ソースTC・フレーム番号・クリップ名等を焼き込むデータバーンイン処理と、ヘッドレス環境用の 5x7 ピクセルフォントを備えています。
 */
package io.github.bookcut.studio.engine.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.ViewerAnnotationStroke
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor.SubtitleOverlayCacheEntry
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor.SubtitleOverlayCacheKey
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun TimelineFrameCompositor.resolveEffectiveSubtitleStyle(cue: TimelineClip, timeline: TimelineModel): TimelineClipProperties {
    val cProps = cue.properties
    val effectiveText = cProps.textContent.ifBlank { cue.name }
    if (!cProps.useTrackSubtitleStyle) {
        return if (effectiveText == cProps.textContent) cProps else cProps.copy(textContent = effectiveText)
    }
    val trk = timeline.subtitleTrackStyle
    return trk.copy(
        textContent = effectiveText,
        subtitleRegion = cProps.subtitleRegion,
        useTrackSubtitleStyle = true
    )
}

internal class PreparedSubtitleCueLayout(
    val lines: List<String>,
    val style: TimelineClipProperties,
    val align: Paint.Align,
    val textPaint: Paint,
    val strokePaint: Paint?,
    val padX: Float,
    val padY: Float,
    val lineH: Float,
    val pillLeft: Float,
    val pillTop: Float,
    val pillW: Float,
    val pillH: Float,
    val subBgAlpha: Int,
    val minBoundX: Float,
    val minBoundY: Float,
    val maxBoundX: Float,
    val maxBoundY: Float
)

/**
 * Computes multi-line subtitle typography metrics, auto-fitting lines within `92%` frame width, resolving
 * Top/Center/Bottom region placement, and gating `textBackgroundOpacity <= 0.005f` strictly to `subBgAlpha = 0`.
 *
 * 日本語: 複数行字幕のフォントメトリクス・画面幅92%以内への自動縮小・表示リージョン (上/中/下) を計算し、
 * `textBackgroundOpacity <= 0.005f` の場合は背景ピルを完全透明 (`subBgAlpha = 0`) に制御します。
 */
internal fun TimelineFrameCompositor.prepareSubtitleCueLayout(
    cue: TimelineClip,
    timeline: TimelineModel,
    w: Int,
    h: Int,
    resScale: Float
): PreparedSubtitleCueLayout? {
    val caption = cue.properties.textContent.ifBlank { cue.name }.trim()
    val lines = caption.split('\n').filter { it.isNotEmpty() }
    if (lines.isEmpty()) return null

    val style = resolveEffectiveSubtitleStyle(cue, timeline)
    val textSizePx = (style.fontSize.coerceAtLeast(8f) * resScale).coerceIn(4f, max(4f, h * 0.16f))
    val textColor = (style.textColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24)
    val tfStyle = resolveTypefaceStyle(style.fontWeight, style.fontItalic)
    val align = when (style.textAlignment.trim().lowercase(Locale.US)) {
        "left" -> Paint.Align.LEFT
        "right" -> Paint.Align.RIGHT
        else -> Paint.Align.CENTER
    }
    val shadowRadius = if (style.textDropShadow) (3f * resScale).coerceAtLeast(1f) else 0f
    val shadowDy = if (style.textDropShadow) (1.5f * resScale).coerceAtLeast(0.5f) else 0f
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = textSizePx
        textAlign = align
        typeface = Typeface.create(style.fontFamily, tfStyle)
        letterSpacing = (style.textTracking * 0.02f).coerceIn(-0.2f, 1f)
        if (style.textDropShadow) {
            setShadowLayer(shadowRadius, 0f, shadowDy, 0xCC000000.toInt())
        }
    }
    val strokeWidthPx = if (style.textStrokeWidth > 0.05f) {
        (style.textStrokeWidth * resScale).coerceAtLeast(0.8f)
    } else {
        0f
    }
    val strokePaint = if (strokeWidthPx > 0f) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (style.textStrokeColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24)
            this.style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            textSize = textSizePx
            textAlign = align
            typeface = textPaint.typeface
            letterSpacing = textPaint.letterSpacing
        }
    } else null

    val padX = 24f * resScale
    val padY = 12f * resScale
    val maxAllowedPillW = w * 0.92f
    var maxLineW = lines.maxOf { textPaint.measureText(it) }
    if (maxLineW + padX * 2f > maxAllowedPillW && maxLineW > 0.5f) {
        val availTextW = (maxAllowedPillW - padX * 2f).coerceAtLeast(w * 0.25f)
        val fitScale = (availTextW / maxLineW).coerceIn(0.1f, 1f)
        val fittedPx = (textPaint.textSize * fitScale).coerceAtLeast(4f)
        textPaint.textSize = fittedPx
        strokePaint?.textSize = fittedPx
        maxLineW = lines.maxOf { textPaint.measureText(it) }
        if (maxLineW + padX * 2f > maxAllowedPillW && maxLineW > 0.5f && textPaint.textSize > 4f) {
            val fitScale2 = ((availTextW * 0.98f) / maxLineW).coerceIn(0.1f, 1f)
            val fittedPx2 = (textPaint.textSize * fitScale2).coerceAtLeast(4f)
            textPaint.textSize = fittedPx2
            strokePaint?.textSize = fittedPx2
            maxLineW = lines.maxOf { textPaint.measureText(it) }
        }
    }

    val lineH = textPaint.textSize * 1.25f
    val pillW = (maxLineW + padX * 2f).coerceAtMost(maxAllowedPillW)
    val pillH = lines.size * lineH + padY * 1.6f
    val pillTop = when (cue.properties.subtitleRegion) {
        2 -> h * 0.06f
        3 -> (h - pillH) * 0.5f
        else -> (h * 0.93f - pillH).coerceAtLeast(0f)
    }
    val pillLeft = (w - pillW) * 0.5f
    val subBgOpacity = if (style.textBackgroundOpacity <= 0.005f) {
        0f
    } else {
        style.textBackgroundOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    }
    val subBgAlpha = (subBgOpacity * 255f).roundToInt().coerceIn(0, 255)

    val firstBaseline = pillTop + padY * 0.8f - textPaint.ascent()
    val lastBaseline = firstBaseline + (lines.size - 1) * lineH
    val margin = strokeWidthPx + shadowRadius * 2.2f + abs(shadowDy) + 6f * resScale + 4f
    val minBoundX = min(pillLeft, (w - maxLineW) * 0.5f) - margin
    val maxBoundX = max(pillLeft + pillW, (w + maxLineW) * 0.5f) + margin
    val minBoundY = min(pillTop, firstBaseline + textPaint.ascent()) - margin
    val maxBoundY = max(pillTop + pillH, lastBaseline + textPaint.descent()) + margin

    return PreparedSubtitleCueLayout(
        lines = lines,
        style = style,
        align = align,
        textPaint = textPaint,
        strokePaint = strokePaint,
        padX = padX,
        padY = padY,
        lineH = lineH,
        pillLeft = pillLeft,
        pillTop = pillTop,
        pillW = pillW,
        pillH = pillH,
        subBgAlpha = subBgAlpha,
        minBoundX = minBoundX,
        minBoundY = minBoundY,
        maxBoundX = maxBoundX,
        maxBoundY = maxBoundY
    )
}

internal fun TimelineFrameCompositor.drawPreparedSubtitleCue(canvas: Canvas, cueLayout: PreparedSubtitleCueLayout, w: Int, resScale: Float) {
    if (cueLayout.subBgAlpha > 0) {
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (cueLayout.subBgAlpha shl 24) or (cueLayout.style.textBackgroundColorHex.toInt() and 0x00FFFFFF)
        }
        val corner = (10f * resScale).coerceAtLeast(3f)
        canvas.drawRoundRect(
            RectF(cueLayout.pillLeft, cueLayout.pillTop, cueLayout.pillLeft + cueLayout.pillW, cueLayout.pillTop + cueLayout.pillH),
            corner,
            corner,
            pillPaint
        )
    }

    var baseline = cueLayout.pillTop + cueLayout.padY * 0.8f - cueLayout.textPaint.ascent()
    val textAnchorX = when (cueLayout.align) {
        Paint.Align.LEFT -> cueLayout.pillLeft + cueLayout.padX
        Paint.Align.RIGHT -> cueLayout.pillLeft + cueLayout.pillW - cueLayout.padX
        else -> w * 0.5f
    }
    for (line in cueLayout.lines) {
        if (cueLayout.strokePaint != null) {
            canvas.drawText(line, textAnchorX, baseline, cueLayout.strokePaint)
        }
        canvas.drawText(line, textAnchorX, baseline, cueLayout.textPaint)
        baseline += cueLayout.lineH
    }
}

internal fun TimelineFrameCompositor.blendSubtitleStripInPlace(
    canvasPixels: IntArray,
    w: Int,
    h: Int,
    entry: SubtitleOverlayCacheEntry
) {
    if (entry.stripW <= 0 || entry.stripH <= 0 || entry.premulPixels.isEmpty()) return
    val sx0 = entry.stripX.coerceIn(0, w)
    val sy0 = entry.stripY.coerceIn(0, h)
    val copyW = min(entry.stripW, w - sx0)
    val copyH = min(entry.stripH, h - sy0)
    if (copyW <= 0 || copyH <= 0) return

    val src = entry.premulPixels
    val srcStride = entry.stripW
    for (row in 0 until copyH) {
        var srcIdx = row * srcStride
        var dstIdx = (sy0 + row) * w + sx0
        for (col in 0 until copyW) {
            val spx = src[srcIdx++]
            val srcA = spx ushr 24
            if (srcA != 0) {
                if (srcA == 255) {
                    canvasPixels[dstIdx] = spx
                } else {
                    val dpx = canvasPixels[dstIdx]
                    val invA = 255 - srcA
                    val pr = (spx ushr 16) and 0xFF
                    val pg = (spx ushr 8) and 0xFF
                    val pb = spx and 0xFF
                    val dr = (dpx ushr 16) and 0xFF
                    val dg = (dpx ushr 8) and 0xFF
                    val db = dpx and 0xFF
                    val tr = dr * invA + 128
                    val tg = dg * invA + 128
                    val tb = db * invA + 128
                    val outR = (pr + ((tr + (tr ushr 8)) ushr 8)).coerceAtMost(255)
                    val outG = (pg + ((tg + (tg ushr 8)) ushr 8)).coerceAtMost(255)
                    val outB = (pb + ((tb + (tb ushr 8)) ushr 8)).coerceAtMost(255)
                    val dstA = dpx ushr 24
                    val outA = if (dstA == 255) {
                        255
                    } else {
                        val ta = dstA * invA + 128
                        (srcA + ((ta + (ta ushr 8)) ushr 8)).coerceAtMost(255)
                    }
                    canvasPixels[dstIdx] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
            dstIdx++
        }
    }
}

internal fun TimelineFrameCompositor.rasterizeCroppedSubtitleEntry(
    cacheKey: SubtitleOverlayCacheKey,
    activeSubCues: List<TimelineClip>,
    timeline: TimelineModel,
    w: Int,
    h: Int,
    resScale: Float
): SubtitleOverlayCacheEntry? {
    try {
        val prepared = activeSubCues.mapNotNull { prepareSubtitleCueLayout(it, timeline, w, h, resScale) }
        if (prepared.isEmpty()) {
            return SubtitleOverlayCacheEntry(cacheKey, 0, 0, 0, 0, IntArray(0))
        }

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (p in prepared) {
            if (p.minBoundX < minX) minX = p.minBoundX
            if (p.minBoundY < minY) minY = p.minBoundY
            if (p.maxBoundX > maxX) maxX = p.maxBoundX
            if (p.maxBoundY > maxY) maxY = p.maxBoundY
        }

        val stripX = floor(minX).toInt().coerceIn(0, (w - 1).coerceAtLeast(0))
        val stripY = floor(minY).toInt().coerceIn(0, (h - 1).coerceAtLeast(0))
        val stripRight = ceil(maxX.toDouble()).toInt().coerceIn(stripX + 1, w.coerceAtLeast(1))
        val stripBottom = ceil(maxY.toDouble()).toInt().coerceIn(stripY + 1, h.coerceAtLeast(1))
        val stripW = (stripRight - stripX).coerceAtLeast(1)
        val stripH = (stripBottom - stripY).coerceAtLeast(1)

        val stripBmp: Bitmap? = Bitmap.createBitmap(stripW, stripH, Bitmap.Config.ARGB_8888)
        if (stripBmp != null) {
            try {
                stripBmp.eraseColor(0x00000000)
                val canvas = Canvas(stripBmp)
                canvas.translate(-stripX.toFloat(), -stripY.toFloat())
                for (cueLayout in prepared) {
                    drawPreparedSubtitleCue(canvas, cueLayout, w, resScale)
                }
                val stripPixels = IntArray(stripW * stripH)
                stripBmp.getPixels(stripPixels, 0, stripW, 0, 0, stripW, stripH)
                var anyNonZero = false
                for (i in stripPixels.indices) {
                    val px = stripPixels[i]
                    val a = px ushr 24
                    if (a == 0) {
                        stripPixels[i] = 0
                    } else {
                        anyNonZero = true
                        if (a < 255) {
                            val sr = (px ushr 16) and 0xFF
                            val sg = (px ushr 8) and 0xFF
                            val sb = px and 0xFF
                            val tr = sr * a + 128
                            val tg = sg * a + 128
                            val tb = sb * a + 128
                            val pr = (tr + (tr ushr 8)) ushr 8
                            val pg = (tg + (tg ushr 8)) ushr 8
                            val pb = (tb + (tb ushr 8)) ushr 8
                            stripPixels[i] = (a shl 24) or (pr shl 16) or (pg shl 8) or pb
                        }
                    }
                }
                if (anyNonZero) {
                    return SubtitleOverlayCacheEntry(cacheKey, stripX, stripY, stripW, stripH, stripPixels)
                }
            } finally {
                runCatching { stripBmp.recycle() }
            }
        }
    } catch (_: Throwable) {
    }
    return null
}

/**
 * Renders Data Burn-In HUD badges (Timeline Timecode, Source Timecode, Frame Number, Clip/Reel Name,
 * Custom Text) and subtitle fallback overlays directly into [pixels] using `Canvas` or 5x7 pixel glyphs.
 *
 * 日本語: タイムラインTC・ソースTC・フレーム番号・クリップ名・カスタムテキスト等のデータバーンイン情報および
 * フォールバック字幕をフレームピクセル配列 ([pixels]) へ直接焼き込みます。
 */
internal fun TimelineFrameCompositor.burnInCombinedFrameOverlaysInPlace(
    canvasPixels: IntArray,
    w: Int,
    h: Int,
    project: ResolveProject,
    timeline: TimelineModel,
    frameIndex: Long,
    safeFps: Double,
    burnInSubtitles: Boolean,
    burnInAnnotations: Boolean,
    burnInDataOverlay: Boolean,
    burnInDataFlag: Boolean
) {
    val activeSubCues = if (burnInSubtitles) {
        val enabledSubTrack = timeline.tracks.firstOrNull { it.type == TrackType.SUBTITLE && it.isEnabled }
        if (enabledSubTrack != null) {
            timeline.clips.filter { clip ->
                clip.trackType == TrackType.SUBTITLE &&
                    clip.trackIndex == enabledSubTrack.index &&
                    clip.enabled &&
                    frameIndex in clip.recordStartFrame until clip.recordEndFrame &&
                    (clip.properties.textContent.isNotBlank() || clip.name.isNotBlank())
            }
        } else {
            emptyList()
        }
    } else {
        emptyList()
    }

    val strokes = ArrayList<ViewerAnnotationStroke>()
    if (burnInAnnotations) {
        for (m in timeline.markers) {
            if (frameIndex in m.frameId until (m.frameId + m.durationFrames.coerceAtLeast(1L))) {
                strokes.addAll(m.annotations)
            }
        }
        for (c in timeline.clips) {
            if (!c.enabled || frameIndex !in c.recordStartFrame until c.recordEndFrame) continue
            val local = frameIndex - c.recordStartFrame
            for (m in c.markers) {
                if (local in m.frameId until (m.frameId + m.durationFrames.coerceAtLeast(1L))) {
                    strokes.addAll(m.annotations)
                }
            }
        }
    }

    var dataTopLine: String? = null
    var dataBottomLine: String? = null
    val cfg = project.settings.dataBurnInConfig
    if (burnInDataOverlay) {
        val showRecTc = project.settings.dataBurnInTimecode ||
            (burnInDataFlag && project.deliverSettings.dataBurnInTimecode) ||
            cfg.recordTimecode
        val showClip = project.settings.dataBurnInClipName ||
            (burnInDataFlag && project.deliverSettings.dataBurnInClipName) ||
            cfg.clipName

        val activeClip = timeline.clips
            .filter { it.trackType == TrackType.VIDEO && it.enabled && frameIndex in it.recordStartFrame until it.recordEndFrame }
            .maxByOrNull { it.trackIndex }
        val activeMedia = activeClip?.mediaPoolItemId?.let { id -> project.mediaPool.firstOrNull { it.id == id } }
        val srcFrame = if (activeClip != null) {
            computeClipSourceFrameExact(activeClip, activeMedia, frameIndex).roundToLong().coerceAtLeast(0L)
        } else 0L

        val topEntries = ArrayList<String>()
        val bottomEntries = ArrayList<String>()
        if (showRecTc) {
            topEntries.add(
                "REC TC  ${TimecodeUtils.framesToTimecode(frameIndex, safeFps, timeline.startTimecode, project.settings.dropFrameTimecode)}"
            )
        }
        if (cfg.recordFrameNumber) {
            topEntries.add("REC FRM  $frameIndex")
        }
        if (cfg.sourceTimecode && activeClip != null) {
            val srcStartTc = activeMedia?.startTc ?: "01:00:00:00"
            val srcFps = activeMedia?.fps?.takeIf { it.isFinite() && it > 0.0 } ?: safeFps
            topEntries.add(
                "SRC TC  ${TimecodeUtils.framesToTimecode(srcFrame, srcFps, srcStartTc, project.settings.dropFrameTimecode)}"
            )
        }
        if (cfg.sourceFrameNumber && activeClip != null) {
            topEntries.add("SRC FRM  $srcFrame")
        }
        if (showClip && activeClip != null && activeClip.name.isNotBlank()) {
            bottomEntries.add("CLIP  ${activeClip.name}")
        }
        if (cfg.sourceClipName && activeMedia != null && activeMedia.name.isNotBlank()) {
            bottomEntries.add("SRC  ${activeMedia.name}")
        }
        if (cfg.reelName && activeMedia != null && activeMedia.reelName.isNotBlank()) {
            bottomEntries.add("REEL  ${activeMedia.reelName}")
        }
        if (cfg.customText1.isNotBlank()) {
            bottomEntries.add(cfg.customText1.trim())
        }
        if (cfg.customText2.isNotBlank()) {
            bottomEntries.add(cfg.customText2.trim())
        }
        dataTopLine = topEntries.joinToString("   |   ").ifBlank { null }
        dataBottomLine = bottomEntries.joinToString("   |   ").ifBlank { null }
    }

    val hasDataLines = dataTopLine != null || dataBottomLine != null
    if (activeSubCues.isEmpty() && strokes.isEmpty() && !hasDataLines) return

    val resScale = (h.toFloat() / 1080f).coerceAtLeast(0.08f)

    // Fast Path (99% subtitle case): Cropped Subtitle Strip LRU Cache + integer alpha blend
    if (strokes.isEmpty() && !hasDataLines && activeSubCues.isNotEmpty()) {
        val cacheKey = SubtitleOverlayCacheKey(
            width = w,
            height = h,
            cues = activeSubCues.map { cue ->
                Triple(cue.id, cue.properties, resolveEffectiveSubtitleStyle(cue, timeline))
            }
        )
        val cachedEntry = synchronized(subtitleOverlayCacheLock) {
            subtitleOverlayLruCache[cacheKey]
        }
        if (cachedEntry != null) {
            blendSubtitleStripInPlace(canvasPixels, w, h, cachedEntry)
            return
        }
        val builtEntry = rasterizeCroppedSubtitleEntry(cacheKey, activeSubCues, timeline, w, h, resScale)
        if (builtEntry != null) {
            synchronized(subtitleOverlayCacheLock) {
                subtitleOverlayLruCache[cacheKey] = builtEntry
            }
            blendSubtitleStripInPlace(canvasPixels, w, h, builtEntry)
            return
        }
    }

    val textArgb = (0xFF shl 24) or (cfg.textColorHex.toInt() and 0x00FFFFFF)
    val bgAlphaCfg = (cfg.opacity.coerceIn(0.1f, 1f) * 255f).roundToInt().coerceIn(25, 255)
    val bgArgb = (bgAlphaCfg shl 24) or (cfg.backgroundColorHex.toInt() and 0x00FFFFFF)

    // Single mutable Bitmap allocation (zero `.copy()` duplication!) shared across all active overlays
    try {
        val bmp: Bitmap? = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (bmp != null) {
            try {
                bmp.setPixels(canvasPixels, 0, w, 0, 0, w, h)
                val canvas = Canvas(bmp)

                // 1. Subtitles
                for (cue in activeSubCues) {
                    val cueLayout = prepareSubtitleCueLayout(cue, timeline, w, h, resScale) ?: continue
                    drawPreparedSubtitleCue(canvas, cueLayout, w, resScale)
                }

                // 2. Marker Annotations
                if (strokes.isNotEmpty()) {
                    val annScale = (h.toFloat() / 1080f).coerceAtLeast(0.2f)
                    for (st in strokes) {
                        if (st.pointsNormalized.size < 2) continue
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = (st.colorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24)
                            style = Paint.Style.STROKE
                            strokeWidth = (st.strokeWidth * annScale).coerceAtLeast(1.5f)
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }
                        val path = Path()
                        val first = st.pointsNormalized.first()
                        path.moveTo(first.x * w, first.y * h)
                        for (i in 1 until st.pointsNormalized.size) {
                            val pt = st.pointsNormalized[i]
                            path.lineTo(pt.x * w, pt.y * h)
                        }
                        canvas.drawPath(path, paint)
                    }
                }

                // 3. Data Burn-In
                if (hasDataLines) {
                    val fontSizePx = (cfg.fontSizePt.coerceIn(12, 72).toFloat() * resScale).coerceIn(9f, h * 0.09f)
                    val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = textArgb
                        textSize = fontSizePx
                        typeface = Typeface.MONOSPACE
                    }
                    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgArgb }
                    val padX = 14f * resScale
                    val padY = 8f * resScale
                    val corner = (6f * resScale).coerceAtLeast(2f)
                    val marginX = w * 0.03f

                    if (dataTopLine != null) {
                        val tw = txtPaint.measureText(dataTopLine)
                        val top = h * 0.04f
                        val boxH = fontSizePx + padY * 2f
                        canvas.drawRoundRect(RectF(marginX, top, (marginX + tw + padX * 2f).coerceAtMost(w * 0.97f), top + boxH), corner, corner, bgPaint)
                        canvas.drawText(dataTopLine, marginX + padX, top + padY - txtPaint.ascent() * 0.9f, txtPaint)
                    }
                    if (dataBottomLine != null) {
                        val tw = txtPaint.measureText(dataBottomLine)
                        val boxH = fontSizePx + padY * 2f
                        val posYNorm = cfg.positionY.coerceIn(0.10f, 0.96f)
                        val top = (h * posYNorm - boxH * 0.5f).coerceIn(0f, (h - boxH).coerceAtLeast(0f))
                        val boxW = (tw + padX * 2f).coerceAtMost(w * 0.97f)
                        val left = if (abs(cfg.positionX - 0.5f) > 0.02f) {
                            (w * cfg.positionX - boxW * 0.5f).coerceIn(marginX, (w - boxW - marginX).coerceAtLeast(marginX))
                        } else {
                            marginX
                        }
                        canvas.drawRoundRect(RectF(left, top, left + boxW, top + boxH), corner, corner, bgPaint)
                        canvas.drawText(dataBottomLine, left + padX, top + padY - txtPaint.ascent() * 0.9f, txtPaint)
                    }
                }

                val savedP0 = if (canvasPixels.isNotEmpty()) canvasPixels[0] else 0
                if (canvasPixels.isNotEmpty() && savedP0 != 0) {
                    canvasPixels[0] = 0
                }
                bmp.getPixels(canvasPixels, 0, w, 0, 0, w, h)
                val renderedByCanvas = if (canvasPixels.isNotEmpty() && savedP0 != 0) {
                    canvasPixels[0] != 0
                } else {
                    canvasPixels.any { it != 0 }
                }
                if (renderedByCanvas) {
                    return
                }
                if (canvasPixels.isNotEmpty() && savedP0 != 0) {
                    canvasPixels[0] = savedP0
                }
            } finally {
                runCatching { bmp.recycle() }
            }
        }
    } catch (_: Throwable) {
    }

    // Pure-Kotlin fallback for headless JVM unit tests
    for (cue in activeSubCues) {
        val caption = cue.properties.textContent.ifBlank { cue.name }.trim()
        val lines = caption.split('\n').filter { it.isNotEmpty() }
        if (lines.isEmpty()) continue
        val style = resolveEffectiveSubtitleStyle(cue, timeline)
        val centerY = when (cue.properties.subtitleRegion) {
            2 -> (h * 0.12f).roundToInt()
            3 -> h / 2
            else -> (h * 0.86f).roundToInt()
        }
        val glyphH = (style.fontSize.coerceAtLeast(8f) * 0.8f * resScale).roundToInt().coerceIn(4, max(4, h / 6))
        val textColor = (style.textColorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24)
        val subBgOpacity = if (style.textBackgroundOpacity <= 0.005f) {
            0f
        } else {
            style.textBackgroundOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        }
        val subBgAlpha = (subBgOpacity * 255f).roundToInt().coerceIn(0, 255)
        val pillColor = if (subBgAlpha > 0) {
            (subBgAlpha shl 24) or (style.textBackgroundColorHex.toInt() and 0x00FFFFFF)
        } else {
            0
        }
        drawPureKotlinLinesCentered(canvasPixels, w, h, lines, centerY, glyphH, textColor, pillColor = pillColor)
    }

    for (st in strokes) {
        if (st.pointsNormalized.size < 2) continue
        val col = (st.colorHex.toInt() and 0x00FFFFFF) or (0xFF shl 24)
        for (i in 0 until st.pointsNormalized.size - 1) {
            val p0 = st.pointsNormalized[i]
            val p1 = st.pointsNormalized[i + 1]
            val x0 = (p0.x * (w - 1)).roundToInt()
            val y0 = (p0.y * (h - 1)).roundToInt()
            val x1 = (p1.x * (w - 1)).roundToInt()
            val y1 = (p1.y * (h - 1)).roundToInt()
            val steps = max(abs(x1 - x0), abs(y1 - y0)).coerceAtLeast(1)
            for (s in 0..steps) {
                val px = (x0 + (x1 - x0) * s / steps).coerceIn(0, w - 1)
                val py = (y0 + (y1 - y0) * s / steps).coerceIn(0, h - 1)
                canvasPixels[py * w + px] = col
            }
        }
    }

    val glyphH = (24f * resScale).roundToInt().coerceIn(7, max(7, h / 8))
    if (dataTopLine != null) {
        drawPureKotlinLinesCentered(
            canvasPixels, w, h, listOf(dataTopLine),
            centerY = (h * 0.08f).roundToInt(),
            glyphH = glyphH,
            textColor = textArgb,
            pillColor = bgArgb
        )
    }
    if (dataBottomLine != null) {
        drawPureKotlinLinesCentered(
            canvasPixels, w, h, listOf(dataBottomLine),
            centerY = (h * cfg.positionY.coerceIn(0.15f, 0.92f)).roundToInt(),
            glyphH = glyphH,
            textColor = textArgb,
            pillColor = bgArgb
        )
    }
}

// =========================================================================
// HEADLESS JVM 5x7 GLYPH & PILL RASTERIZER FALLBACK / ヘッドレス環境用 5x7 ピクセルフォント描画
// =========================================================================

internal fun TimelineFrameCompositor.drawPureKotlinLinesCentered(
    pixels: IntArray,
    w: Int,
    h: Int,
    lines: List<String>,
    centerY: Int,
    glyphH: Int,
    textColor: Int,
    pillColor: Int
) {
    if (w <= 0 || h <= 0 || lines.isEmpty()) return
    val maxChars = lines.maxOf { it.length }.coerceAtLeast(1)
    val maxAllowedW = (w * 0.90f).roundToInt().coerceAtLeast(6)
    var scaleY = max(1, glyphH / 7)
    var scaleX = max(1, (glyphH * 5) / 35)
    while (scaleX > 1 && maxChars * (5 * scaleX + max(1, scaleX)) - max(1, scaleX) > maxAllowedW) {
        scaleX--
        scaleY = max(1, scaleY - 1)
    }
    val charW = 5 * scaleX
    val charH = 7 * scaleY
    val gapX = max(1, scaleX)
    val lineStepY = charH + max(2, scaleY * 2)

    val blockW = maxChars * (charW + gapX) - gapX
    val blockH = lines.size * lineStepY - (lineStepY - charH)

    val topY = centerY - blockH / 2

    if ((pillColor ushr 24) > 0) {
        val padX = charW
        val padY = max(2, scaleY * 2)
        val x0 = ((w - blockW) / 2 - padX).coerceIn(0, w - 1)
        val x1 = ((w + blockW) / 2 + padX).coerceIn(x0, w - 1)
        val y0 = (topY - padY).coerceIn(0, h - 1)
        val y1 = (topY + blockH + padY).coerceIn(y0, h - 1)
        val pillAlpha = ((pillColor ushr 24) and 0xFF) / 255f
        val pr = (pillColor ushr 16) and 0xFF
        val pg = (pillColor ushr 8) and 0xFF
        val pb = pillColor and 0xFF
        for (py in y0..y1) {
            val row = py * w
            for (px in x0..x1) {
                val dst = pixels[row + px]
                val da = (dst ushr 24) and 0xFF
                val dr = (dst ushr 16) and 0xFF
                val dg = (dst ushr 8) and 0xFF
                val db = dst and 0xFF
                val outA = max(da, (pillAlpha * 255f).roundToInt()).coerceIn(0, 255)
                val outR = (dr * (1f - pillAlpha) + pr * pillAlpha).roundToInt().coerceIn(0, 255)
                val outG = (dg * (1f - pillAlpha) + pg * pillAlpha).roundToInt().coerceIn(0, 255)
                val outB = (db * (1f - pillAlpha) + pb * pillAlpha).roundToInt().coerceIn(0, 255)
                pixels[row + px] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    for ((lineIdx, line) in lines.withIndex()) {
        val lineW = line.length * (charW + gapX) - gapX
        var curX = (w - lineW) / 2
        val curY = topY + lineIdx * lineStepY
        for (ch in line) {
            val bitmap5x7 = miniFont5x7(ch)
            for (gy in 0 until 7) {
                val rowBits = bitmap5x7[gy]
                for (gx in 0 until 5) {
                    if (((rowBits shr (4 - gx)) and 1) != 0) {
                        for (sy in 0 until scaleY) {
                            val py = curY + gy * scaleY + sy
                            if (py !in 0 until h) continue
                            val dstRow = py * w
                            for (sx in 0 until scaleX) {
                                val px = curX + gx * scaleX + sx
                                if (px in 0 until w) {
                                    pixels[dstRow + px] = textColor
                                }
                            }
                        }
                    }
                }
            }
            curX += charW + gapX
        }
    }
}

internal fun TimelineFrameCompositor.miniFont5x7(ch: Char): IntArray = when (ch.uppercaseChar()) {
    'A' -> intArrayOf(0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001)
    'B' -> intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10001, 0b10001, 0b11110)
    'C' -> intArrayOf(0b01111, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b01111)
    'D' -> intArrayOf(0b11110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b11110)
    'E' -> intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111)
    'F' -> intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b10000)
    'G' -> intArrayOf(0b01111, 0b10000, 0b10000, 0b10011, 0b10001, 0b10001, 0b01111)
    'H' -> intArrayOf(0b10001, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001)
    'I' -> intArrayOf(0b01110, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110)
    'J' -> intArrayOf(0b00111, 0b00010, 0b00010, 0b00010, 0b10010, 0b10010, 0b01100)
    'K' -> intArrayOf(0b10001, 0b10010, 0b10100, 0b11000, 0b10100, 0b10010, 0b10001)
    'L' -> intArrayOf(0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b11111)
    'M' -> intArrayOf(0b10001, 0b11011, 0b10101, 0b10101, 0b10001, 0b10001, 0b10001)
    'N' -> intArrayOf(0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001)
    'O' -> intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110)
    'P' -> intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10000, 0b10000, 0b10000)
    'Q' -> intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10101, 0b10010, 0b01101)
    'R' -> intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10100, 0b10010, 0b10001)
    'S' -> intArrayOf(0b01111, 0b10000, 0b10000, 0b01110, 0b00001, 0b00001, 0b11110)
    'T' -> intArrayOf(0b11111, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100)
    'U' -> intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110)
    'V' -> intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01010, 0b00100)
    'W' -> intArrayOf(0b10001, 0b10001, 0b10001, 0b10101, 0b10101, 0b11011, 0b10001)
    'X' -> intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b01010, 0b10001, 0b10001)
    'Y' -> intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b00100, 0b00100, 0b00100)
    'Z' -> intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b10000, 0b11111)
    '0' -> intArrayOf(0b01110, 0b10011, 0b10101, 0b10101, 0b11001, 0b10001, 0b01110)
    '1' -> intArrayOf(0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110)
    '2' -> intArrayOf(0b01110, 0b10001, 0b00001, 0b00110, 0b01000, 0b10000, 0b11111)
    '3' -> intArrayOf(0b11110, 0b00001, 0b00001, 0b01110, 0b00001, 0b00001, 0b11110)
    '4' -> intArrayOf(0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010)
    '5' -> intArrayOf(0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110)
    '6' -> intArrayOf(0b01110, 0b10000, 0b11110, 0b10001, 0b10001, 0b10001, 0b01110)
    '7' -> intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000)
    '8' -> intArrayOf(0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110)
    '9' -> intArrayOf(0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00001, 0b01110)
    ':' -> intArrayOf(0b00000, 0b00100, 0b00100, 0b00000, 0b00100, 0b00100, 0b00000)
    '-', '—' -> intArrayOf(0b00000, 0b00000, 0b00000, 0b11111, 0b00000, 0b00000, 0b00000)
    '+' -> intArrayOf(0b00000, 0b00100, 0b00100, 0b11111, 0b00100, 0b00100, 0b00000)
    '.' -> intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00100, 0b00100)
    ',' -> intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00100, 0b00100, 0b01000)
    '_' -> intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b11111)
    '/' -> intArrayOf(0b00001, 0b00010, 0b00100, 0b00100, 0b01000, 0b10000, 0b00000)
    '|' -> intArrayOf(0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100)
    ' ' -> intArrayOf(0, 0, 0, 0, 0, 0, 0)
    else -> intArrayOf(0b01110, 0b10001, 0b00010, 0b00100, 0b00100, 0b00000, 0b00100)
}
