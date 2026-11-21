/**
 * Color Page CPU Pixel Evaluation, HSL Qualifier Sampling & Reference Wipe Compositor (`ui.color`).
 *
 * Encapsulates `ColorEvaluatedBundle`, safe ARGB-to-`ImageBitmap` conversion, clean-input HSL
 * qualifier eyedropper range expansion/subtraction (`sampleQualifierFromArgb`), multi-mode
 * Reference Wipe pixel compositing (`Horizontal`, `Vertical`, `Diagonal`, `Box`, `Mix`, `Difference`),
 * Gallery/Timeline wipe source decoding, and the full multi-stack Color + VFX + multi-track timeline
 * frame evaluation pipeline (`buildColorPageBundle`).
 *
 * 日本語 (Japanese):
 * BookCut Studio カラーページのピクセル評価パイプライン・HSLクオリファイア抽出・リファレンスワイプ合成 (`ui.color`)。
 * `ColorEvaluatedBundle`、安全な `ImageBitmap` 変換、クリーン入力ピクセルからのHSLクオリファイア範囲拡張／減算
 * (`sampleQualifierFromArgb`)、6種のリファレンスワイプ合成 (`Horizontal` / `Vertical` / `Diagonal` / `Box` / `Mix` / `Difference`)、
 * ギャラリースチルおよびタイムラインクリップ比較ソースの評価、さらに `Unmix == false` 時のマルチトラック合成と
 * ビデオスコープ解析を統合したメイン評価パイプライン (`buildColorPageBundle`) を実装します。
 */
package io.github.bookcut.studio.ui.color

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ReferenceWipeMode
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.state.SplitScreenCompareMode
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.color.ScopeAnalysisResult
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Immutable frame evaluation result bundling raw, clean-node-input, graded, and Reference-Wipe-composited ARGB buffers plus live scopes.
 * 日本語: デコード生フレーム・クリーンノード入力・グレード済み・リファレンスワイプ合成済みの各ARGBバッファとスコープ解析結果を保持する評価バンドル。
 */
internal class ColorEvaluatedBundle(
    val rawPixels: IntArray,
    val alreadyInWorkingSpace: Boolean,
    val cleanNodeInputPixels: IntArray,
    val gradedPixels: IntArray,
    val wipedPixels: IntArray,
    val width: Int,
    val height: Int,
    val scopes: ScopeAnalysisResult,
    val inputScopes: ScopeAnalysisResult,
    val bitmap: ImageBitmap
)

internal fun createSafeColorBitmap(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val needed = safeW * safeH
    val safePixels = if (pixels.size >= needed) {
        pixels
    } else {
        IntArray(needed) { idx -> if (idx in pixels.indices) pixels[idx] else 0xFF000000.toInt() }
    }
    return Bitmap.createBitmap(safePixels, safeW, safeH, Bitmap.Config.ARGB_8888).asImageBitmap()
}

internal fun subtractRangeBoundary(v: Float, low: Float, high: Float, margin: Float = 3.5f, minSpan: Float = 2f): Pair<Float, Float> {
    if (v < low - margin || v > high + margin) return low to high
    return if (abs(v - low) <= abs(high - v)) {
        val nextLow = (v + margin).coerceAtMost((high - minSpan).coerceAtLeast(0f)).coerceIn(0f, 100f)
        nextLow to high
    } else {
        val nextHigh = (v - margin).coerceAtLeast((low + minSpan).coerceAtMost(100f)).coerceIn(0f, 100f)
        low to nextHigh
    }
}

/**
 * Samples an ARGB pixel in HSL space and initializes, expands (`+`), or narrows (`-`) the active [HslQualifierSpec] matte range.
 * 日本語: 指定ARGBピクセルをHSL色空間へ変換し、スポイトモード（新規選択・`+` 拡張・`-` 減算）に応じて [HslQualifierSpec] の抽出範囲を更新します。
 */
internal fun sampleQualifierFromArgb(
    argb: Int,
    current: HslQualifierSpec,
    pickerMode: String = "Select",
    isInitialDown: Boolean = true
): HslQualifierSpec {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val effMode = if (pickerMode == "Select" && !isInitialDown) "Add" else pickerMode

    if (current.mode == QualifierMode.THREE_D) {
        val swatch = Qualifier3DSwatch(
            r = r,
            g = g,
            b = b,
            radius = 0.15f,
            softness = 0.08f,
            isSubtract = effMode == "Subtract"
        )
        val nextList = when (effMode) {
            "Add", "Subtract" -> {
                val duplicate = current.swatches3D.any {
                    it.isSubtract == swatch.isSubtract &&
                        hypot(it.r - r, hypot(it.g - g, it.b - b)) < 0.025f
                }
                if (duplicate) current.swatches3D else (current.swatches3D + swatch).takeLast(48)
            }
            else -> listOf(swatch)
        }
        return current.copy(enabled = true, swatches3D = nextList)
    }

    if (current.mode == QualifierMode.RGB) {
        val rPct = (r * 100f).coerceIn(0f, 100f)
        val gPct = (g * 100f).coerceIn(0f, 100f)
        val bPct = (b * 100f).coerceIn(0f, 100f)
        return when (effMode) {
            "Add" -> current.copy(
                enabled = true,
                redLow = min(current.redLow, (rPct - 8f).coerceAtLeast(0f)),
                redHigh = max(current.redHigh, (rPct + 8f).coerceAtMost(100f)),
                greenLow = min(current.greenLow, (gPct - 8f).coerceAtLeast(0f)),
                greenHigh = max(current.greenHigh, (gPct + 8f).coerceAtMost(100f)),
                blueLow = min(current.blueLow, (bPct - 8f).coerceAtLeast(0f)),
                blueHigh = max(current.blueHigh, (bPct + 8f).coerceAtMost(100f))
            )
            "Subtract" -> {
                val dR = min(abs(rPct - current.redLow), abs(current.redHigh - rPct)) / (current.redHigh - current.redLow).coerceAtLeast(4f)
                val dG = min(abs(gPct - current.greenLow), abs(current.greenHigh - gPct)) / (current.greenHigh - current.greenLow).coerceAtLeast(4f)
                val dB = min(abs(bPct - current.blueLow), abs(current.blueHigh - bPct)) / (current.blueHigh - current.blueLow).coerceAtLeast(4f)
                when {
                    dR <= dG && dR <= dB -> {
                        val (nl, nh) = subtractRangeBoundary(rPct, current.redLow, current.redHigh)
                        current.copy(enabled = true, redLow = nl, redHigh = nh)
                    }
                    dG <= dB -> {
                        val (nl, nh) = subtractRangeBoundary(gPct, current.greenLow, current.greenHigh)
                        current.copy(enabled = true, greenLow = nl, greenHigh = nh)
                    }
                    else -> {
                        val (nl, nh) = subtractRangeBoundary(bPct, current.blueLow, current.blueHigh)
                        current.copy(enabled = true, blueLow = nl, blueHigh = nh)
                    }
                }
            }
            else -> current.copy(
                enabled = true,
                redLow = (rPct - 12f).coerceIn(0f, 100f),
                redHigh = (rPct + 12f).coerceIn(0f, 100f),
                greenLow = (gPct - 12f).coerceIn(0f, 100f),
                greenHigh = (gPct + 12f).coerceIn(0f, 100f),
                blueLow = (bPct - 12f).coerceIn(0f, 100f),
                blueHigh = (bPct + 12f).coerceIn(0f, 100f)
            )
        }
    }

    // Match ColorGradingEngine.evalQualifierPixel 1:1: Rec.709 Luma + HSV Saturation (delta / maxC)!
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
    val sat = if (maxC > 1e-5f) (delta / maxC).coerceIn(0f, 1f) else 0f
    var hueDeg = when {
        delta < 1e-5f -> current.hueCenter
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    if (hueDeg < 0f) hueDeg += 360f
    val satPct = (sat * 100f).coerceIn(0f, 100f)
    val lumPct = (lum * 100f).coerceIn(0f, 100f)
    val cleanHue = (if (hueDeg.isFinite()) hueDeg else 20f).coerceIn(0f, 360f)

    if (current.mode == QualifierMode.LUM) {
        return when (effMode) {
            "Add" -> current.copy(
                enabled = true,
                hueEnabled = false,
                satEnabled = false,
                lumEnabled = true,
                lumLow = min(current.lumLow, (lumPct - 8f).coerceAtLeast(0f)),
                lumHigh = max(current.lumHigh, (lumPct + 8f).coerceAtMost(100f))
            )
            "Subtract" -> {
                val (nl, nh) = subtractRangeBoundary(lumPct, current.lumLow, current.lumHigh)
                current.copy(
                    enabled = true,
                    hueEnabled = false,
                    satEnabled = false,
                    lumEnabled = true,
                    lumLow = nl,
                    lumHigh = nh
                )
            }
            else -> current.copy(
                enabled = true,
                hueEnabled = false,
                satEnabled = false,
                lumEnabled = true,
                lumLow = (lumPct - 15f).coerceIn(0f, 100f),
                lumHigh = (lumPct + 15f).coerceIn(0f, 100f)
            )
        }
    }

    return when (effMode) {
        "Add" -> {
            // Circular shortest-arc midpoint & width expansion around [hueCenter - halfW, hueCenter + halfW]
            val halfW = current.hueWidth * 0.5f
            val signedDelta = ((cleanHue - current.hueCenter + 540f) % 360f) - 180f
            val padHue = 6f
            val newLeft = min(-halfW, signedDelta - padHue)
            val newRight = max(halfW, signedDelta + padHue)
            val newWidth = (newRight - newLeft).coerceIn(4f, 180f)
            val midShift = 0.5f * (newLeft + newRight)
            val newCenter = ((current.hueCenter + midShift) % 360f + 360f) % 360f
            current.copy(
                enabled = true,
                hueCenter = if (current.hueEnabled) newCenter else current.hueCenter,
                hueWidth = if (current.hueEnabled) newWidth else current.hueWidth,
                satLow = if (current.satEnabled) min(current.satLow, (satPct - 8f).coerceAtLeast(0f)) else current.satLow,
                satHigh = if (current.satEnabled) max(current.satHigh, (satPct + 8f).coerceAtMost(100f)) else current.satHigh,
                lumLow = if (current.lumEnabled) min(current.lumLow, (lumPct - 10f).coerceAtLeast(0f)) else current.lumLow,
                lumHigh = if (current.lumEnabled) max(current.lumHigh, (lumPct + 10f).coerceAtMost(100f)) else current.lumHigh
            )
        }
        "Subtract" -> {
            val halfW = current.hueWidth * 0.5f
            val signedDelta = ((cleanHue - current.hueCenter + 540f) % 360f) - 180f
            val hueInside = current.hueEnabled && abs(signedDelta) <= halfW + current.hueSoftness
            val satInside = current.satEnabled && satPct in (current.satLow - current.satSoftness)..(current.satHigh + current.satSoftness)
            val lumInside = current.lumEnabled && lumPct in (current.lumLow - current.lumSoftness)..(current.lumHigh + current.lumSoftness)

            val hueFrac = if (hueInside) {
                min(abs(signedDelta + halfW), abs(halfW - signedDelta)) / current.hueWidth.coerceAtLeast(4f)
            } else Float.MAX_VALUE
            val satFrac = if (satInside) {
                min(abs(satPct - current.satLow), abs(current.satHigh - satPct)) / (current.satHigh - current.satLow).coerceAtLeast(4f)
            } else Float.MAX_VALUE
            val lumFrac = if (lumInside) {
                min(abs(lumPct - current.lumLow), abs(current.lumHigh - lumPct)) / (current.lumHigh - current.lumLow).coerceAtLeast(4f)
            } else Float.MAX_VALUE

            when {
                hueFrac <= satFrac && hueFrac <= lumFrac && hueFrac < Float.MAX_VALUE * 0.5f -> {
                    val dLeft = signedDelta + halfW
                    val dRight = halfW - signedDelta
                    val (newLeft, newRight) = if (dLeft <= dRight) {
                        (signedDelta + 4f).coerceAtMost(halfW - 2f) to halfW
                    } else {
                        (-halfW) to (signedDelta - 4f).coerceAtLeast(-halfW + 2f)
                    }
                    val newWidth = (newRight - newLeft).coerceIn(4f, 180f)
                    val newCenter = ((current.hueCenter + 0.5f * (newLeft + newRight)) % 360f + 360f) % 360f
                    current.copy(enabled = true, hueCenter = newCenter, hueWidth = newWidth)
                }
                satFrac <= lumFrac && satFrac < Float.MAX_VALUE * 0.5f -> {
                    val (nl, nh) = subtractRangeBoundary(satPct, current.satLow, current.satHigh)
                    current.copy(enabled = true, satLow = nl, satHigh = nh)
                }
                lumFrac < Float.MAX_VALUE * 0.5f -> {
                    val (nl, nh) = subtractRangeBoundary(lumPct, current.lumLow, current.lumHigh)
                    current.copy(enabled = true, lumLow = nl, lumHigh = nh)
                }
                else -> current.copy(enabled = true)
            }
        }
        else -> current.copy(
            enabled = true,
            hueEnabled = true,
            satEnabled = true,
            lumEnabled = true,
            hueCenter = cleanHue,
            hueWidth = 24f,
            satLow = (satPct - 15f).coerceIn(0f, 100f),
            satHigh = (satPct + 15f).coerceIn(0f, 100f),
            lumLow = (lumPct - 18f).coerceIn(0f, 100f),
            lumHigh = (lumPct + 18f).coerceIn(0f, 100f)
        )
    }
}

internal fun ColorNodeGraph.isNonUnityGraded(): Boolean =
    ColorGradingEngine.hasActiveModifications(this)

/**
 * Composites reference still/timeline pixels against live graded pixels using Horizontal, Vertical, Diagonal, Box, Mix, or Difference wipe modes.
 * 日本語: リファレンス画像とライブグレード画像を、水平・垂直・対角・ボックス・ミックス・差分の各ワイプモードでピクセル合成します。
 */
internal fun compositeReferenceWipeBuffer(
    refPixels: IntArray,
    gradedPixels: IntArray,
    w: Int,
    h: Int,
    mode: ReferenceWipeMode,
    wipePos: Float,
    invert: Boolean
): IntArray {
    val safeW = w.coerceAtLeast(1)
    val safeH = h.coerceAtLeast(1)
    val safeWipe = (wipePos.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0.05f, 0.95f)
    val total = safeW * safeH
    return IntArray(total) { idx ->
        val x = idx % safeW
        val y = idx / safeW
        val nx = x.toFloat() / safeW
        val ny = y.toFloat() / safeH
        val aPx = if (idx in refPixels.indices) refPixels[idx] else 0xFF000000.toInt()
        val bPx = if (idx in gradedPixels.indices) gradedPixels[idx] else 0xFF000000.toInt()
        when (mode) {
            ReferenceWipeMode.HORIZONTAL -> {
                val showRef = if (!invert) nx >= safeWipe else nx < safeWipe
                if (showRef) aPx else bPx
            }
            ReferenceWipeMode.VERTICAL -> {
                val showRef = if (!invert) ny >= safeWipe else ny < safeWipe
                if (showRef) aPx else bPx
            }
            ReferenceWipeMode.DIAGONAL -> {
                val diag = 0.5f * (nx + ny)
                val showRef = if (!invert) diag >= safeWipe else diag < safeWipe
                if (showRef) aPx else bPx
            }
            ReferenceWipeMode.BOX -> {
                val halfSpan = (safeWipe * 0.45f).coerceIn(0.05f, 0.45f)
                val inside = abs(nx - 0.5f) <= halfSpan && abs(ny - 0.5f) <= halfSpan
                val showRef = if (!invert) inside else !inside
                if (showRef) aPx else bPx
            }
            ReferenceWipeMode.MIX -> {
                val t = if (!invert) safeWipe else (1f - safeWipe)
                val ar = (aPx ushr 16) and 0xFF
                val ag = (aPx ushr 8) and 0xFF
                val ab = aPx and 0xFF
                val br = (bPx ushr 16) and 0xFF
                val bg = (bPx ushr 8) and 0xFF
                val bb = bPx and 0xFF
                val mr = (ar * (1f - t) + br * t).roundToInt().coerceIn(0, 255)
                val mg = (ag * (1f - t) + bg * t).roundToInt().coerceIn(0, 255)
                val mb = (ab * (1f - t) + bb * t).roundToInt().coerceIn(0, 255)
                (0xFF shl 24) or (mr shl 16) or (mg shl 8) or mb
            }
            ReferenceWipeMode.DIFFERENCE -> {
                val ar = (aPx ushr 16) and 0xFF
                val ag = (aPx ushr 8) and 0xFF
                val ab = aPx and 0xFF
                val br = (bPx ushr 16) and 0xFF
                val bg = (bPx ushr 8) and 0xFF
                val bb = bPx and 0xFF
                val dr = (abs(ar - br) * 2).coerceIn(0, 255)
                val dg = (abs(ag - bg) * 2).coerceIn(0, 255)
                val db = (abs(ab - bb) * 2).coerceIn(0, 255)
                (0xFF shl 24) or (dr shl 16) or (dg shl 8) or db
            }
        }
    }
}

/**
 * Decodes and evaluates a [GalleryStill] at target dimensions `(w, h)` for Reference Wipe or Split-Screen gallery comparison.
 * 日本語: リファレンスワイプまたは分割比較表示用に、[GalleryStill] を指定解像度 `(w, h)` でデコードおよびグレード評価します。
 */
internal fun evalStillForWipeOrCompare(
    context: Context,
    project: ResolveProject,
    controller: ResolveController,
    mediaItem: MediaPoolItem?,
    still: GalleryStill,
    fallbackRaw: IntArray,
    w: Int,
    h: Int
): IntArray {
    val sMedia = still.sourceMediaId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
    val synthClip = TimelineClip(
        id = "still_eval_${still.id}",
        mediaPoolItemId = sMedia?.id,
        name = still.label,
        trackType = TrackType.VIDEO,
        trackIndex = 1,
        recordStartFrame = 0L,
        durationFrames = 1L,
        colorNodeGraph = still.nodeGraph
    )
    val applyRcmOdt = project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
        sMedia?.bypassColorManagement != true
    return when {
        sMedia != null -> {
            var decodedRef = RealMediaDecoder.decodeFramePixels(
                context = context,
                item = sMedia,
                frameIndex = still.sourceFrameOffset,
                width = w,
                height = h,
                scalingPreset = project.settings.inputMismatchBehavior,
                precision = DecodePrecision.FAST_SCRUB
            )
            if ((sMedia.type == MediaItemType.STILL_IMAGE || sMedia.type == MediaItemType.RAW_PHOTO) &&
                sMedia.photoVersions.isNotEmpty()
            ) {
                val pv = sMedia.photoVersions[sMedia.activePhotoVersionIndex.coerceIn(0, sMedia.photoVersions.lastIndex)]
                decodedRef = ColorGradingEngine.evaluatePhotoVersion(
                    decodedRef,
                    w,
                    h,
                    sMedia.isRawStill || sMedia.type == MediaItemType.RAW_PHOTO,
                    pv,
                    customLuts = controller.customLuts,
                    sharedNodes = project.sharedNodes
                )
            }
            ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                sourcePixels = decodedRef,
                width = w,
                height = h,
                project = project,
                clip = synthClip,
                mediaItem = sMedia,
                customLuts = controller.customLuts,
                applyRcmOutputTransform = applyRcmOdt,
                localClipFrame = 0L
            )
        }
        still.previewArgbThumb.isNotEmpty() && still.thumbWidth > 0 && still.thumbHeight > 0 -> {
            resampleArgbNearest(
                src = still.previewArgbThumb.toIntArray(),
                srcW = still.thumbWidth,
                srcH = still.thumbHeight,
                dstW = w,
                dstH = h
            )
        }
        else -> {
            ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                sourcePixels = fallbackRaw,
                width = w,
                height = h,
                project = project,
                clip = synthClip,
                mediaItem = mediaItem,
                customLuts = controller.customLuts,
                applyRcmOutputTransform = applyRcmOdt,
                localClipFrame = 0L
            )
        }
    }
}

/**
 * Resolves the active Reference Wipe comparison buffer from either a Timeline clip or a Gallery/PowerGrade still, including Reference Sizing.
 * 日本語: タイムラインクリップまたはギャラリースチルからリファレンスワイプ比較元ピクセルを生成し、リファレンスサイジングを適用します。
 */
internal fun evalReferenceWipeSourcePixels(
    context: Context,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel?,
    videoClips: List<TimelineClip>,
    activeClip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    allReferenceStills: List<GalleryStill>,
    projW: Int,
    projH: Int,
    w: Int,
    h: Int,
    fallbackRaw: IntArray
): IntArray {
    val baseRef = if (state.colorWipeSourceMode == "Timeline") {
        val wipeClip = videoClips.firstOrNull { it.id == state.colorWipeTimelineClipId }
            ?: videoClips.firstOrNull { it.id != activeClip?.id }
            ?: activeClip
        if (wipeClip != null) {
            val wipeMedia = project.mediaPool.firstOrNull { it.id == wipeClip.mediaPoolItemId }
            val wipeTlFrame = wipeClip.recordStartFrame
            val (wipeSrc, wipeAlreadyWorking) = TimelineFrameCompositor.decodeColorPageClipSourcePixels(
                context,
                project,
                timeline,
                wipeClip,
                wipeMedia,
                wipeTlFrame,
                w,
                h,
                customLuts = controller.customLuts
            )
            val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings)
            val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings)
            var px = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                sourcePixels = wipeSrc,
                width = w,
                height = h,
                project = project,
                clip = wipeClip,
                mediaItem = wipeMedia,
                customLuts = controller.customLuts,
                applyRcmOutputTransform = false,
                localClipFrame = 0L,
                alreadyInTimelineWorkingSpace = wipeAlreadyWorking
            )
            px = TimelineFrameCompositor.applySpatialClipProperties(px, w, h, wipeClip, wipeTlFrame, projW, projH)
            val tlGraph = timeline?.timelineNodeGraph
            if (tlGraph != null && tlGraph.isNonUnityGraded()) {
                px = ColorGradingEngine.evaluateNodeGraph(
                    sourcePixels = px,
                    width = w,
                    height = h,
                    graph = tlGraph,
                    customLuts = controller.customLuts,
                    timelineColorSpace = tlSpace,
                    timelineGamma = tlGamma,
                    sharedNodes = project.sharedNodes,
                    lut3dInterpolation = project.settings.lut3dInterpolation,
                    localClipFrame = 0L
                )
            }
            if (project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB &&
                !(wipeClip.bypassColorManagement || wipeMedia?.bypassColorManagement == true)
            ) {
                val outSpace = ColorScienceEngine.resolveProjectOutputColorSpace(project.settings)
                val outGamma = ColorScienceEngine.resolveProjectOutputGamma(project.settings)
                if (tlSpace != outSpace || tlGamma != outGamma) {
                    px = ColorGradingEngine.transformPixelBufferColorSpace(
                        pixels = px,
                        width = w,
                        height = h,
                        inSpace = tlSpace,
                        inGamma = tlGamma,
                        outSpace = outSpace,
                        outGamma = outGamma,
                        toneMapping = ToneMappingMethod.DAVINCI,
                        gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
                    )
                }
            }
            if (timeline != null && (!timeline.outputSizing.isIdentity() || timeline.outputBlankingRatio > 0.05f)) {
                px = ColorGradingEngine.applyColorSizingSpec(
                    pixels = px,
                    width = w,
                    height = h,
                    spec = timeline.outputSizing,
                    outputBlankingRatio = timeline.outputBlankingRatio
                )
            }
            px
        } else {
            fallbackRaw
        }
    } else {
        val still = allReferenceStills.firstOrNull { it.id == state.colorReferenceStillId }
            ?: project.galleryStills.firstOrNull()
            ?: state.powerGradeStills.firstOrNull()
        if (still != null) {
            evalStillForWipeOrCompare(context, project, controller, mediaItem, still, fallbackRaw, w, h)
        } else {
            fallbackRaw
        }
    }
    return if (!state.colorReferenceSizing.isIdentity()) {
        ColorGradingEngine.applyColorSizingSpec(baseRef, w, h, state.colorReferenceSizing, 0f)
    } else {
        baseRef
    }
}

/**
 * Evaluates the complete Color Page frame pipeline (Decode -> VFX -> 4-Stack Color Nodes -> Multi-Track Composite when `Unmix == false` -> Wipe -> Scopes).
 * 日本語: カラーページのフレーム評価パイプライン全体（デコード→VFX→4階層カラーノード→`Unmix == false` 時のマルチトラック合成→ワイプ→スコープ解析）を実行します。
 */
internal fun buildColorPageBundle(
    context: Context,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    project: ResolveProject,
    timeline: TimelineModel?,
    videoClips: List<TimelineClip>,
    activeClip: TimelineClip?,
    mediaItem: MediaPoolItem?,
    allReferenceStills: List<GalleryStill>,
    playheadFrame: Long,
    sourceFrame: Long,
    localFrame: Long,
    projW: Int,
    projH: Int,
    effectiveStackLevel: ColorNodeStackLevel,
    isTimelineGraphLevel: Boolean,
    activeNode: ColorNode,
    effectiveHighlightMode: HighlightViewMode,
    isHighlightOn: Boolean,
    scopeColorSpace: ResolveColorSpace,
    scopeGamma: ResolveGammaCurve,
    w: Int,
    h: Int,
    precision: DecodePrecision
): ColorEvaluatedBundle {
    val (src, alreadyWorkingFromDecode) = if (activeClip == null) {
        IntArray(w * h) { 0xFF000000.toInt() } to false
    } else {
        val (decodedPx, isWorking) = TimelineFrameCompositor.decodeColorPageClipSourcePixels(
            context,
            project,
            timeline,
            activeClip,
            mediaItem,
            playheadFrame,
            w,
            h,
            customLuts = controller.customLuts
        )
        if (state.bypassColorAndFusion &&
            mediaItem != null &&
            (mediaItem.type == MediaItemType.STILL_IMAGE || mediaItem.type == MediaItemType.RAW_PHOTO) &&
            mediaItem.photoVersions.isNotEmpty()
        ) {
            RealMediaDecoder.decodeFramePixels(
                context = context,
                item = mediaItem,
                frameIndex = sourceFrame,
                width = w,
                height = h,
                scalingPreset = activeClip.properties.inputScalingOverride ?: project.settings.inputMismatchBehavior,
                precision = precision
            ) to false
        } else {
            decodedPx to isWorking
        }
    }
    val comp = activeClip?.fusionComposition
    val raw = if (!state.bypassColorAndFusion && comp != null && !FusionFlowEngine.isCompositionUnmodifiedPassthrough(comp, localFrame)) {
        FusionFlowEngine.evaluateComposition(
            mediaInPixels = src,
            width = w,
            height = h,
            composition = comp,
            targetNodeId = null,
            frameIndex = localFrame,
            totalDurationFrames = (activeClip?.durationFrames ?: 120L).coerceAtLeast(1L)
        )
    } else {
        src
    }

    val capturedCleanInputs = HashMap<String, IntArray>(2)
    val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(project.settings)
    val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(project.settings)
    val outSpace = ColorScienceEngine.resolveProjectOutputColorSpace(project.settings)
    val outGamma = ColorScienceEngine.resolveProjectOutputGamma(project.settings)
    val clipBypassRcm = activeClip?.bypassColorManagement == true || mediaItem?.bypassColorManagement == true
    var timelineStackEntryFallback: IntArray? = null

    val graded = if (state.bypassColorAndFusion) {
        if (activeClip != null) {
            TimelineFrameCompositor.applySpatialClipProperties(raw.copyOf(), w, h, activeClip, playheadFrame, projW, projH)
        } else {
            raw.copyOf()
        }
    } else {
        val lutInterp = project.settings.lut3dInterpolation
        var px = if (activeClip != null) {
            val clipGraded = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                sourcePixels = raw,
                width = w,
                height = h,
                project = project,
                clip = activeClip,
                mediaItem = mediaItem,
                customLuts = controller.customLuts,
                highlightMatteNodeId = if (isHighlightOn && !isTimelineGraphLevel) activeNode.id else null,
                highlightMode = effectiveHighlightMode,
                applyRcmOutputTransform = false,
                localClipFrame = localFrame,
                highlightStackLevel = effectiveStackLevel,
                alreadyInTimelineWorkingSpace = alreadyWorkingFromDecode,
                captureActiveStackCleanNodeInputId = if (!isTimelineGraphLevel) activeNode.id else null,
                capturedCleanNodeInputOut = if (!isTimelineGraphLevel) capturedCleanInputs else null
            )
            TimelineFrameCompositor.applySpatialClipProperties(clipGraded, w, h, activeClip, playheadFrame, projW, projH)
        } else {
            raw.copyOf()
        }

        timelineStackEntryFallback = px
        val tlGraph = timeline?.timelineNodeGraph
        // Skip timeline.timelineNodeGraph when Highlight is active on GROUP_PRE_CLIP / CLIP / GROUP_POST_CLIP!
        if (!(isHighlightOn && !isTimelineGraphLevel) &&
            tlGraph != null &&
            (tlGraph.isNonUnityGraded() || isTimelineGraphLevel)
        ) {
            px = ColorGradingEngine.evaluateNodeGraph(
                sourcePixels = px,
                width = w,
                height = h,
                graph = tlGraph,
                customLuts = controller.customLuts,
                highlightMatteNodeId = if (isHighlightOn && isTimelineGraphLevel) activeNode.id else null,
                highlightMode = effectiveHighlightMode,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                sharedNodes = project.sharedNodes,
                lut3dInterpolation = lutInterp,
                localClipFrame = localFrame,
                captureCleanNodeInputId = if (isTimelineGraphLevel) activeNode.id else null,
                capturedCleanNodeInputOut = if (isTimelineGraphLevel) capturedCleanInputs else null
            )
        }

        // Skip RCM Output ODT when Highlight is active so #808080 surround and [m,m,m] B/W matte stay pure!
        if (!isHighlightOn && project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB && !clipBypassRcm) {
            if (tlSpace != outSpace || tlGamma != outGamma) {
                px = ColorGradingEngine.transformPixelBufferColorSpace(
                    pixels = px,
                    width = w,
                    height = h,
                    inSpace = tlSpace,
                    inGamma = tlGamma,
                    outSpace = outSpace,
                    outGamma = outGamma,
                    toneMapping = ToneMappingMethod.DAVINCI,
                    gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
                )
            }
        }

        if (!isHighlightOn && timeline != null && (!timeline.outputSizing.isIdentity() || timeline.outputBlankingRatio > 0.05f)) {
            px = ColorGradingEngine.applyColorSizingSpec(
                pixels = px,
                width = w,
                height = h,
                spec = timeline.outputSizing,
                outputBlankingRatio = timeline.outputBlankingRatio
            )
        }
        px
    }

    val cleanNodeInput = capturedCleanInputs[activeNode.id]
        ?: (if (isTimelineGraphLevel) timelineStackEntryFallback else null)
        ?: raw

    // Unmix mode: display clean input to the active node (with RCM ODT if color-managed)
    val displayGraded = if (state.colorUnmixActive && !isHighlightOn && !state.bypassColorAndFusion) {
        var unmixPx = cleanNodeInput.copyOf()
        if (!isTimelineGraphLevel && activeClip != null) {
            unmixPx = TimelineFrameCompositor.applySpatialClipProperties(unmixPx, w, h, activeClip, playheadFrame, projW, projH)
        }
        if (project.settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB && !clipBypassRcm) {
            if (tlSpace != outSpace || tlGamma != outGamma) {
                unmixPx = ColorGradingEngine.transformPixelBufferColorSpace(
                    pixels = unmixPx,
                    width = w,
                    height = h,
                    inSpace = tlSpace,
                    inGamma = tlGamma,
                    outSpace = outSpace,
                    outGamma = outGamma,
                    toneMapping = ToneMappingMethod.DAVINCI,
                    gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
                )
            }
        }
        if (timeline != null && (!timeline.outputSizing.isIdentity() || timeline.outputBlankingRatio > 0.05f)) {
            unmixPx = ColorGradingEngine.applyColorSizingSpec(
                pixels = unmixPx,
                width = w,
                height = h,
                spec = timeline.outputSizing,
                outputBlankingRatio = timeline.outputBlankingRatio
            )
        }
        unmixPx
    } else if (
        !state.colorUnmixActive &&
        !isHighlightOn &&
        timeline != null &&
        timeline.clips.count { c ->
            c.trackType == TrackType.VIDEO &&
                c.enabled &&
                playheadFrame in c.recordStartFrame until c.recordEndFrame &&
                (timeline.tracks.firstOrNull { t -> t.type == TrackType.VIDEO && t.index == c.trackIndex }?.isEnabled != false)
        } > 1
    ) {
        TimelineFrameCompositor.renderTimelineFrame(
            context = context,
            project = project,
            timeline = timeline,
            frameIndex = playheadFrame,
            width = w,
            height = h,
            bypassColorAndFusion = state.bypassColorAndFusion,
            customLuts = controller.customLuts,
            precision = precision
        ).gradedPixels
    } else {
        graded
    }

    // When Reference Wipe is active, composite wipedPixels
    // BEFORE drawing the 1px white wipe separator line, and feed wipedPixels directly into VideoScopesEngine!
    val wipeCompositeActive = (state.colorReferenceWipeActive || state.colorSplitScreenWipe) &&
        state.colorSplitScreenMode == SplitScreenCompareMode.OFF
    val safeWipePos = (state.colorReferenceWipePosition.takeIf { it.isFinite() } ?: 0.5f).coerceIn(0.05f, 0.95f)
    val wipedPixels = if (wipeCompositeActive) {
        val refPx = evalReferenceWipeSourcePixels(context, state, controller, project, timeline, videoClips, activeClip, mediaItem, allReferenceStills, projW, projH, w, h, raw)
        compositeReferenceWipeBuffer(
            refPixels = refPx,
            gradedPixels = displayGraded,
            w = w,
            h = h,
            mode = state.colorReferenceWipeMode,
            wipePos = safeWipePos,
            invert = state.colorReferenceWipeInvert
        )
    } else {
        displayGraded
    }

    val inputScopes = VideoScopesEngine.analyzeHistogramOnly(cleanNodeInput, w, h)
    val scopes = VideoScopesEngine.analyzeFrame(
        argbPixels = wipedPixels,
        width = w,
        height = h,
        lowPassFilter = state.colorScopeLowPassFilter,
        computeExtents = state.colorScopeExtents,
        colorSpace = scopeColorSpace,
        gamma = scopeGamma
    )
    val bmp = createSafeColorBitmap(wipedPixels, w, h)
    return ColorEvaluatedBundle(
        rawPixels = raw,
        alreadyInWorkingSpace = alreadyWorkingFromDecode,
        cleanNodeInputPixels = cleanNodeInput,
        gradedPixels = displayGraded,
        wipedPixels = wipedPixels,
        width = w,
        height = h,
        scopes = scopes,
        inputScopes = inputScopes,
        bitmap = bmp
    )
}

