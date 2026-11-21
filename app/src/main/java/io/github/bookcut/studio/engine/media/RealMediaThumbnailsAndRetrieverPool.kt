package io.github.bookcut.studio.engine.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.exifinterface.media.ExifInterface
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.InputScalingPreset
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ProxyHandlingMode
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.media.RealMediaDecoder.PooledRetrieverHandle
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Non-blocking Compose thumbnail loader, Pixel Aspect Ratio / Input Scaling bilinear transformer,
 * scene-cut detector, pooled `MediaMetadataRetriever` video frame extractor, and EXIF-aware still/RAW decoder.
 *
 * Key subsystems:
 * - `@Composable rememberMediaThumbnailBitmapImpl`: Immediate LRU hit or dark placeholder followed by
 *   asynchronous `Dispatchers.IO` decode so Media Pool / Cut / Timeline scrolling never blocks UI frames.
 * - `transformAndScaleSourcePixelsImpl`: Applies video data-level expansion (`16..235` -> `0..255`),
 *   alpha mode (`Straight` / `Premultiplied` / `Invert` / `Ignore`), 90/180/270 rotation, H/V flip,
 *   anamorphic PAR (`1.33x`, `2.0x`, PAL/NTSC), and premultiplied-safe bilinear [InputScalingPreset] resampling.
 * - `computeSceneCutConfidenceScoreImpl`: Combines 16-bin RGB L1 histogram distance and 4x4 spatial luma grid
 *   deltas into a `0..100` cut confidence score.
 * - Reference-counted LRU pool of up to 6 open `MediaMetadataRetriever` handles with adaptive sync-vs-exact
 *   latency tracking and background `OPTION_CLOSEST` exact-frame backfill.
 *
 * Compose 非ブロッキングサムネイル読込・ピクセルアスペクト比/入力スケーリング変換・シーンカット検出・
 * プール済み `MediaMetadataRetriever` フレーム抽出・EXIF 対応静止画/RAW デコーダ。
 *
 * 主なサブシステム:
 * - `@Composable rememberMediaThumbnailBitmapImpl`: LRU ヒットまたはプレースホルダを即時返し、`Dispatchers.IO`
 *   で非同期デコードすることで UI スレッドのカクつきを完全に防止します。
 * - `transformAndScaleSourcePixelsImpl`: ビデオレベル伸張 (`16..235` → `0..255`)、アルファモード、回転・反転、
 *   アナモルフィック PAR、およびストレートアルファ保護付きバイリニアスケーリングを一括実行します。
 * - `computeSceneCutConfidenceScoreImpl`: 16 ビン RGB ヒストグラム L1 距離と 4x4 空間輝度グリッド差分を組み合わせ、
 *   `0..100` のシーンカット信頼度スコアを算出します。
 * - 参照カウント付き `MediaMetadataRetriever` プールによりファイル再オープン負荷を排除し、高速スクラブと
 *   バックグラウンドでのフレーム精度 (`OPTION_CLOSEST`) 補完を両立します。
 */

@Composable
internal fun RealMediaDecoder.rememberMediaThumbnailBitmapImpl(
    item: MediaPoolItem?,
    frameIndex: Long = 0L,
    width: Int = 160,
    height: Int = 90,
    preferProxy: Boolean = true,
    mediaPool: Collection<MediaPoolItem>? = null,
    proxyHandlingMode: ProxyHandlingMode = if (preferProxy) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.DISABLE_ALL_PROXIES,
    useOptimizedMedia: Boolean = false
): ImageBitmap {
    val context = LocalContext.current
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val activeUiState = ResolveViewModelImpl.activeController?.uiState?.collectAsState()?.value
    val resolvedUri = remember(item, preferProxy, proxyHandlingMode, useOptimizedMedia, mediaPool) {
        if (item == null) ""
        else resolveSubclipAndProxyTarget(
            item = item,
            requestedFrameIndex = frameIndex,
            preferProxy = preferProxy,
            mediaPool = mediaPool,
            proxyHandlingMode = proxyHandlingMode,
            useOptimizedMedia = useOptimizedMedia,
            context = context
        ).second
    }
    val containerChildTarget = remember(
        item,
        frameIndex,
        mediaPool,
        activeUiState?.activeProject?.timelines,
        activeUiState?.activeProject?.photoAlbums,
        activeUiState?.activeProject?.mediaPool
    ) {
        if (item != null && resolvedUri.isBlank()) {
            resolveContainerPosterTarget(item, frameIndex, mediaPool ?: activeUiState?.activeProject?.mediaPool)
        } else null
    }
    val containerPosterKey = containerChildTarget?.let { (child, cf) ->
        "${child.id}:${child.filePathOrUri}:$cf"
    }.orEmpty()
    val attrTag = sourceVideoAttrCacheTag(item)
    val cacheKey = "${item?.id.orEmpty()}|$resolvedUri|$containerPosterKey|${item?.subclipInFrame ?: 0L}|${item?.proceduralPatternId.orEmpty()}|${item?.type?.name.orEmpty()}|$frameIndex|$w|$h$attrTag"

    val hasRealUri = (resolvedUri.isNotBlank() && item?.type != MediaItemType.AUDIO) ||
        (containerChildTarget?.first?.filePathOrUri?.isNotBlank() == true)

    val initialBitmap = remember(cacheKey) {
        getCachedThumbBitmap(cacheKey) ?: if (!hasRealUri) {
            val bmp = decodeBitmap(
                context = context,
                item = item,
                frameIndex = frameIndex,
                width = w,
                height = h,
                precision = DecodePrecision.THUMBNAIL,
                preferProxy = preferProxy,
                mediaPool = mediaPool,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia
            ).asImageBitmap()
            putCachedThumbBitmap(cacheKey, bmp)
            bmp
        } else {
            getOrCreatePlaceholderImageBitmap(w, h)
        }
    }

    var currentThumb by remember(cacheKey) { mutableStateOf(initialBitmap) }

    if (hasRealUri) {
        LaunchedEffect(cacheKey) {
            val existing = getCachedThumbBitmap(cacheKey)
            if (existing != null) {
                currentThumb = existing
                return@LaunchedEffect
            }
            val appCtx = context.applicationContext ?: context
            val decoded = withContext(Dispatchers.IO) {
                runCatching {
                    decodeBitmap(
                        context = appCtx,
                        item = item,
                        frameIndex = frameIndex,
                        width = w,
                        height = h,
                        precision = DecodePrecision.THUMBNAIL,
                        preferProxy = preferProxy,
                        mediaPool = mediaPool,
                        proxyHandlingMode = proxyHandlingMode,
                        useOptimizedMedia = useOptimizedMedia
                    ).asImageBitmap()
                }.getOrNull()
            }
            if (decoded != null) {
                putCachedThumbBitmap(cacheKey, decoded)
                currentThumb = decoded
            }
        }
    }

    return currentThumb
}

/**
 * Copies `Bitmap.Config.HARDWARE` or non-`ARGB_8888` bitmaps into CPU-readable `ARGB_8888` memory.
 * `HARDWARE` ビットマップ等を CPU から直接ピクセル読み出し可能な `ARGB_8888` ソフトウェアビットマップへ変換します。
 */
internal fun RealMediaDecoder.ensureSoftwareArgbBitmap(bmp: Bitmap?): Bitmap? {
    if (bmp == null) return null
    val cfg = bmp.config
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && cfg == Bitmap.Config.HARDWARE) {
        val sw = runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        if (sw !== bmp) runCatching { bmp.recycle() }
        return sw
    }
    if (cfg != null && cfg != Bitmap.Config.ARGB_8888) {
        val sw = runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        if (sw != null) {
            if (sw !== bmp) runCatching { bmp.recycle() }
            return sw
        }
    }
    return bmp
}

internal fun RealMediaDecoder.resolvePixelAspectRatioFactorImpl(par: String?): Float {
    val norm = par?.trim()?.lowercase(Locale.US).orEmpty()
    return when {
        norm.isEmpty() || norm == "square" || norm == "1.0" -> 1f
        norm.contains("1.33") -> 4f / 3f
        norm.contains("2x") || norm.contains("cinemascope") -> 2f
        norm == "pal 16:9" -> 1.4222f
        norm == "pal 4:3" -> 1.0667f
        norm == "ntsc 16:9" -> 1.1852f
        norm == "ntsc 4:3" -> 0.8889f
        else -> 1f
    }
}

internal fun RealMediaDecoder.hasNonDefaultSourceVideoAttributes(item: MediaPoolItem?): Boolean {
    if (item == null) return false
    val normRot = ((item.orientationDegrees % 360) + 360) % 360
    if (normRot != 0 || item.flipHorizontal || item.flipVertical) return true
    if (abs(resolvePixelAspectRatioFactor(item.pixelAspectRatio) - 1f) > 1e-4f) return true
    if (item.dataLevels.trim().equals("Video", ignoreCase = true)) return true
    val am = item.alphaMode.trim().lowercase(Locale.US)
    return am == "none" || am == "ignore" || am == "invert"
}

internal fun RealMediaDecoder.sourceVideoAttrCacheTag(item: MediaPoolItem?): String {
    if (item == null) return ""
    val normRot = ((item.orientationDegrees % 360) + 360) % 360
    val par = resolvePixelAspectRatioFactor(item.pixelAspectRatio)
    val dl = if (item.dataLevels.trim().equals("Video", ignoreCase = true)) "V" else "F"
    val am = item.alphaMode.trim().lowercase(Locale.US)
    if (normRot == 0 && !item.flipHorizontal && !item.flipVertical &&
        abs(par - 1f) < 1e-4f && dl == "F" && (am.isEmpty() || am == "premultiplied")
    ) {
        return ""
    }
    return "|rot=$normRot|fh=${item.flipHorizontal}|fv=${item.flipVertical}|par=$par|dl=$dl|am=$am"
}

internal fun RealMediaDecoder.applySourceAlphaAndDataLevelsInPlace(
    pixels: IntArray,
    alphaMode: String?,
    dataLevels: String?
) {
    val am = alphaMode?.trim()?.lowercase(Locale.US).orEmpty()
    val expandVideo = dataLevels?.trim()?.equals("Video", ignoreCase = true) == true
    val isAlphaNone = am == "none" || am == "ignore"
    val isAlphaInvert = am == "invert"
    val isAlphaPremul = am == "premultiplied"
    if (!expandVideo && !isAlphaNone && !isAlphaInvert && !isAlphaPremul) return

    for (i in pixels.indices) {
        val argb = pixels[i]
        var a = (argb ushr 24) and 0xFF
        var r = (argb ushr 16) and 0xFF
        var g = (argb ushr 8) and 0xFF
        var b = argb and 0xFF

        when {
            isAlphaNone -> a = 0xFF
            isAlphaInvert -> a = 255 - a
            isAlphaPremul -> {
                if (a in 1..254) {
                    r = ((r * 255) / a).coerceIn(0, 255)
                    g = ((g * 255) / a).coerceIn(0, 255)
                    b = ((b * 255) / a).coerceIn(0, 255)
                }
            }
        }

        if (expandVideo) {
            r = (((r - 16) * 255 + 109) / 219).coerceIn(0, 255)
            g = (((g - 16) * 255 + 109) / 219).coerceIn(0, 255)
            b = (((b - 16) * 255 + 109) / 219).coerceIn(0, 255)
        }

        pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}

internal fun RealMediaDecoder.orientAndFlipSourcePixels(
    srcPixels: IntArray,
    srcW: Int,
    srcH: Int,
    orientationDegrees: Int,
    flipH: Boolean,
    flipV: Boolean
): Triple<IntArray, Int, Int> {
    val safeW = srcW.coerceAtLeast(1)
    val safeH = srcH.coerceAtLeast(1)
    val normRot = ((orientationDegrees % 360) + 360) % 360
    if (normRot == 0 && !flipH && !flipV) {
        return Triple(srcPixels, safeW, safeH)
    }
    val swapWH = normRot == 90 || normRot == 270
    val outW = if (swapWH) safeH else safeW
    val outH = if (swapWH) safeW else safeH
    val out = IntArray(outW * outH)

    for (oy in 0 until outH) {
        val effOy = if (flipV) (outH - 1 - oy) else oy
        val dstRow = oy * outW
        for (ox in 0 until outW) {
            val effOx = if (flipH) (outW - 1 - ox) else ox
            val sx: Int
            val sy: Int
            when (normRot) {
                90 -> {
                    sx = effOy
                    sy = safeH - 1 - effOx
                }
                180 -> {
                    sx = safeW - 1 - effOx
                    sy = safeH - 1 - effOy
                }
                270 -> {
                    sx = safeW - 1 - effOy
                    sy = effOx
                }
                else -> {
                    sx = effOx
                    sy = effOy
                }
            }
            val idx = (sy.coerceIn(0, safeH - 1) * safeW) + sx.coerceIn(0, safeW - 1)
            out[dstRow + ox] = if (idx in srcPixels.indices) srcPixels[idx] else 0
        }
    }
    return Triple(out, outW, outH)
}

internal fun RealMediaDecoder.applySourceAttributesToNativePixels(
    rawPixels: IntArray,
    rawW: Int,
    rawH: Int,
    item: MediaPoolItem?
): Triple<IntArray, Int, Int> {
    if (item == null || rawPixels.isEmpty()) return Triple(rawPixels, rawW, rawH)
    val working = rawPixels.copyOf()
    applySourceAlphaAndDataLevelsInPlace(working, item.alphaMode, item.dataLevels)
    return orientAndFlipSourcePixels(
        srcPixels = working,
        srcW = rawW,
        srcH = rawH,
        orientationDegrees = item.orientationDegrees,
        flipH = item.flipHorizontal,
        flipV = item.flipVertical
    )
}

/**
 * Applies source clip attributes (levels, alpha, rotation, flip, PAR) and resamples onto `dstW x dstH`
 * using premultiplied-weighted bilinear interpolation with transparent (`0x00000000`) letterbox/pillarbox margins.
 *
 * ソース属性（データレベル・アルファ・回転・反転・PAR）を適用した上で、透明マージン (`0x00000000`) と
 * アルファ重み付きバイリニア補間により `dstW x dstH` へ高品質リサンプリングします。
 */
internal fun RealMediaDecoder.transformAndScaleSourcePixelsImpl(
    srcPixels: IntArray,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    preset: InputScalingPreset,
    item: MediaPoolItem? = null
): IntArray {
    val w = dstW.coerceAtLeast(1)
    val h = dstH.coerceAtLeast(1)
    val safeSrcW = srcW.coerceAtLeast(1)
    val safeSrcH = srcH.coerceAtLeast(1)
    if (srcPixels.isEmpty()) return IntArray(w * h)

    val workingSrc = srcPixels.copyOf(safeSrcW * safeSrcH)
    if (item != null) {
        // Apply alphaMode & dataLevels strictly BEFORE aspect-ratio scaling adds 0x00000000 margins!
        applySourceAlphaAndDataLevelsInPlace(workingSrc, item.alphaMode, item.dataLevels)
    }
    val (orientedPx, orientedW, orientedH) = if (item != null) {
        orientAndFlipSourcePixels(
            srcPixels = workingSrc,
            srcW = safeSrcW,
            srcH = safeSrcH,
            orientationDegrees = item.orientationDegrees,
            flipH = item.flipHorizontal,
            flipV = item.flipVertical
        )
    } else {
        Triple(workingSrc, safeSrcW, safeSrcH)
    }

    val par = resolvePixelAspectRatioFactor(item?.pixelAspectRatio)
    if (orientedW == w && orientedH == h && abs(par - 1f) <= 1e-4f) {
        return orientedPx
    }

    val effectiveDisplayW = orientedW.toFloat() * par
    val effectiveDisplayH = orientedH.toFloat()
    val srcAspect = (effectiveDisplayW / effectiveDisplayH.coerceAtLeast(1f)).coerceAtLeast(1e-4f)
    val dstAspect = w.toFloat() / h.toFloat()

    val (drawW, drawH) = when (preset) {
        InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT -> {
            if (srcAspect > dstAspect) w.toFloat() to (w.toFloat() / srcAspect)
            else (h.toFloat() * srcAspect) to h.toFloat()
        }
        InputScalingPreset.SCALE_FULL_FRAME_WITH_CROP -> {
            if (srcAspect > dstAspect) (h.toFloat() * srcAspect) to h.toFloat()
            else w.toFloat() to (w.toFloat() / srcAspect)
        }
        InputScalingPreset.CENTER_CROP_NO_RESIZING -> effectiveDisplayW to effectiveDisplayH
        InputScalingPreset.STRETCH_FRAME_TO_ALL_CORNERS -> w.toFloat() to h.toFloat()
    }

    val leftF = (w.toFloat() - drawW) * 0.5f
    val topF = (h.toFloat() - drawH) * 0.5f
    val fitLeft = leftF.roundToInt().coerceIn(0, w)
    val fitRight = (leftF + drawW).roundToInt().coerceIn(fitLeft, w)
    val fitTop = topF.roundToInt().coerceIn(0, h)
    val fitBottom = (topF + drawH).roundToInt().coerceIn(fitTop, h)

    val out = IntArray(w * h) // Initialized to 0x00000000 transparent margins!
    if (fitLeft >= fitRight || fitTop >= fitBottom) {
        return out
    }

    val safeDrawW = drawW.coerceAtLeast(1e-4f)
    val safeDrawH = drawH.coerceAtLeast(1e-4f)
    val maxSrcX = orientedW - 1
    val maxSrcY = orientedH - 1

    val x0Arr = IntArray(w)
    val x1Arr = IntArray(w)
    val fxArr = FloatArray(w)
    for (dx in fitLeft until fitRight) {
        val u = (((dx + 0.5f - leftF) / safeDrawW) * orientedW.toFloat() - 0.5f)
            .coerceIn(0f, maxSrcX.toFloat())
        val ix = u.toInt().coerceIn(0, maxSrcX)
        x0Arr[dx] = ix
        x1Arr[dx] = (ix + 1).coerceAtMost(maxSrcX)
        fxArr[dx] = u - ix.toFloat()
    }

    for (dy in fitTop until fitBottom) {
        val v = (((dy + 0.5f - topF) / safeDrawH) * orientedH.toFloat() - 0.5f)
            .coerceIn(0f, maxSrcY.toFloat())
        val iy = v.toInt().coerceIn(0, maxSrcY)
        val iy1 = (iy + 1).coerceAtMost(maxSrcY)
        val fy = v - iy.toFloat()
        val invFy = 1f - fy
        val srcRow0 = iy * orientedW
        val srcRow1 = iy1 * orientedW
        val dstRow = dy * w

        for (dx in fitLeft until fitRight) {
            val ix0 = x0Arr[dx]
            val ix1 = x1Arr[dx]
            val p00 = orientedPx[srcRow0 + ix0]
            val p10 = orientedPx[srcRow0 + ix1]
            val p01 = orientedPx[srcRow1 + ix0]
            val p11 = orientedPx[srcRow1 + ix1]

            if (p00 == p10 && p00 == p01 && p00 == p11) {
                out[dstRow + dx] = p00
                continue
            }

            val fx = fxArr[dx]
            val invFx = 1f - fx
            val w00 = invFx * invFy
            val w10 = fx * invFy
            val w01 = invFx * fy
            val w11 = fx * fy

            val a00 = (p00 ushr 24) and 0xFF
            val a10 = (p10 ushr 24) and 0xFF
            val a01 = (p01 ushr 24) and 0xFF
            val a11 = (p11 ushr 24) and 0xFF

            if ((a00 and a10 and a01 and a11) == 0xFF) {
                val r = ((p00 ushr 16 and 0xFF) * w00 + (p10 ushr 16 and 0xFF) * w10 +
                    (p01 ushr 16 and 0xFF) * w01 + (p11 ushr 16 and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                val g = ((p00 ushr 8 and 0xFF) * w00 + (p10 ushr 8 and 0xFF) * w10 +
                    (p01 ushr 8 and 0xFF) * w01 + (p11 ushr 8 and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                val b = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                    (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                out[dstRow + dx] = -0x1000000 or (r shl 16) or (g shl 8) or b
            } else {
                val aw00 = a00 * w00
                val aw10 = a10 * w10
                val aw01 = a01 * w01
                val aw11 = a11 * w11
                val sumAW = aw00 + aw10 + aw01 + aw11
                val outA = sumAW.roundToInt().coerceIn(0, 255)
                val r: Int
                val g: Int
                val b: Int
                if (sumAW > 1e-4f) {
                    val invAW = 1f / sumAW
                    r = (((p00 ushr 16 and 0xFF) * aw00 + (p10 ushr 16 and 0xFF) * aw10 +
                        (p01 ushr 16 and 0xFF) * aw01 + (p11 ushr 16 and 0xFF) * aw11) * invAW).roundToInt().coerceIn(0, 255)
                    g = (((p00 ushr 8 and 0xFF) * aw00 + (p10 ushr 8 and 0xFF) * aw10 +
                        (p01 ushr 8 and 0xFF) * aw01 + (p11 ushr 8 and 0xFF) * aw11) * invAW).roundToInt().coerceIn(0, 255)
                    b = (((p00 and 0xFF) * aw00 + (p10 and 0xFF) * aw10 +
                        (p01 and 0xFF) * aw01 + (p11 and 0xFF) * aw11) * invAW).roundToInt().coerceIn(0, 255)
                } else {
                    r = ((p00 ushr 16 and 0xFF) * w00 + (p10 ushr 16 and 0xFF) * w10 +
                        (p01 ushr 16 and 0xFF) * w01 + (p11 ushr 16 and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                    g = ((p00 ushr 8 and 0xFF) * w00 + (p10 ushr 8 and 0xFF) * w10 +
                        (p01 ushr 8 and 0xFF) * w01 + (p11 ushr 8 and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                    b = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                        (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                }
                out[dstRow + dx] = (outA shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
    return out
}

internal fun RealMediaDecoder.generateProceduralWithSourceAttributes(
    patternId: String,
    dstW: Int,
    dstH: Int,
    frameIndex: Long,
    scalingPreset: InputScalingPreset,
    item: MediaPoolItem?
): IntArray {
    if (!hasNonDefaultSourceVideoAttributes(item)) {
        return generateSafeProceduralPixels(patternId, dstW, dstH, frameIndex)
    }
    val rawItemW = (item?.width?.takeIf { it > 0 } ?: dstW).coerceAtLeast(16)
    val rawItemH = (item?.height?.takeIf { it > 0 } ?: dstH).coerceAtLeast(16)
    val targetLong = max(dstW, dstH).coerceIn(32, 1920)
    val srcLong = max(rawItemW, rawItemH).coerceAtLeast(1)
    val scale = targetLong.toFloat() / srcLong.toFloat()
    val genW = (rawItemW * scale).roundToInt().coerceAtLeast(16)
    val genH = (rawItemH * scale).roundToInt().coerceAtLeast(16)
    val rawPx = generateSafeProceduralPixels(patternId, genW, genH, frameIndex)
    return transformAndScaleSourcePixels(rawPx, genW, genH, dstW, dstH, scalingPreset, item)
}

/**
 * Computes a clean 0..100 scene-cut confidence score between two consecutive `w x h` ARGB frames
 * combining normalized 16-bin RGB histogram L1 distance and 4x4 spatial grid luma delta.
 * Single-shot / smooth camera motion yields `< 20`, while genuine hard cuts spike `>= 45..95+`.
 */
internal fun RealMediaDecoder.computeSceneCutConfidenceScoreImpl(
    prevPixels: IntArray,
    curPixels: IntArray,
    width: Int,
    height: Int
): Float {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val total = min(w * h, min(prevPixels.size, curPixels.size))
    if (total <= 0) return 0f

    val prevHistR = FloatArray(16)
    val prevHistG = FloatArray(16)
    val prevHistB = FloatArray(16)
    val curHistR = FloatArray(16)
    val curHistG = FloatArray(16)
    val curHistB = FloatArray(16)

    val prevGridLuma = FloatArray(16)
    val curGridLuma = FloatArray(16)
    val gridCounts = IntArray(16)

    val invTotal = 1f / total.toFloat()
    val inv255 = 1f / 255f

    var idx = 0
    for (y in 0 until h) {
        val gy = ((y * 4) / h).coerceIn(0, 3)
        val rowGridBase = gy * 4
        for (x in 0 until w) {
            if (idx >= total) break
            val gx = ((x * 4) / w).coerceIn(0, 3)
            val cell = rowGridBase + gx
            gridCounts[cell]++

            val p = prevPixels[idx]
            val pr = (p ushr 16) and 0xFF
            val pg = (p ushr 8) and 0xFF
            val pb = p and 0xFF
            prevHistR[pr ushr 4] += invTotal
            prevHistG[pg ushr 4] += invTotal
            prevHistB[pb ushr 4] += invTotal
            prevGridLuma[cell] += (0.2126f * pr + 0.7152f * pg + 0.0722f * pb) * inv255

            val c = curPixels[idx]
            val cr = (c ushr 16) and 0xFF
            val cg = (c ushr 8) and 0xFF
            val cb = c and 0xFF
            curHistR[cr ushr 4] += invTotal
            curHistG[cg ushr 4] += invTotal
            curHistB[cb ushr 4] += invTotal
            curGridLuma[cell] += (0.2126f * cr + 0.7152f * cg + 0.0722f * cb) * inv255

            idx++
        }
    }

    var histL1Sum = 0f
    for (b in 0 until 16) {
        histL1Sum += abs(curHistR[b] - prevHistR[b]) +
            abs(curHistG[b] - prevHistG[b]) +
            abs(curHistB[b] - prevHistB[b])
    }
    // Each channel L1 is in [0..2], so dividing 3 channels by 6 normalizes to [0..1]
    val histNorm01 = (histL1Sum / 6f).coerceIn(0f, 1f)

    var gridDeltaSum = 0f
    var validCells = 0
    for (cell in 0 until 16) {
        val cnt = gridCounts[cell]
        if (cnt > 0) {
            val pMean = prevGridLuma[cell] / cnt.toFloat()
            val cMean = curGridLuma[cell] / cnt.toFloat()
            gridDeltaSum += abs(cMean - pMean)
            validCells++
        }
    }
    val gridDelta01 = if (validCells > 0) (gridDeltaSum / validCells.toFloat()).coerceIn(0f, 1f) else 0f

    val combined01 = (0.55f * histNorm01 + 0.45f * gridDelta01).coerceIn(0f, 1f)
    return (combined01 * 155f).coerceIn(0f, 100f)
}

internal fun RealMediaDecoder.applyInputScalingToPixelsImpl(
    srcBitmap: Bitmap,
    dstW: Int,
    dstH: Int,
    preset: InputScalingPreset,
    item: MediaPoolItem? = null
): IntArray {
    val w = dstW.coerceAtLeast(1)
    val h = dstH.coerceAtLeast(1)
    val softSrc = ensureSoftwareArgbBitmap(srcBitmap) ?: return IntArray(w * h)
    val srcW = softSrc.width.coerceAtLeast(1)
    val srcH = softSrc.height.coerceAtLeast(1)
    return try {
        val rawPx = IntArray(srcW * srcH)
        softSrc.getPixels(rawPx, 0, srcW, 0, 0, srcW, srcH)
        transformAndScaleSourcePixels(rawPx, srcW, srcH, w, h, preset, item)
    } catch (_: Throwable) {
        IntArray(w * h)
    } finally {
        if (softSrc !== srcBitmap) runCatching { softSrc.recycle() }
    }
}

internal fun RealMediaDecoder.clearFrameCachesImpl() {
    SequentialVideoStreamDecoder.releaseAll()
    mediaAvailabilityCache.clear()
    lastDecodedFrameByStreamKey.clear()
    inFlightExactDecodes.clear()
    synchronized(pixelCacheLock) {
        pixelFrameCache.clear()
        pixelCacheBytesUsed = 0L
    }
    synchronized(thumbCacheLock) {
        thumbBitmapCache.clear()
    }
}

/**
 * Releases active sequential `MediaCodec` stream sessions, idle `MediaMetadataRetriever` handles,
 * and trims `pixelFrameCache` to [RealMediaDecoder.EXPORT_TRIM_PIXEL_CACHE_BYTES] before/after Deliver jobs
 * without evicting active Compose UI thumbnail bitmaps.
 *
 * デリバー書き出し前後に `MediaCodec` ストリームセッションと未使用 `MediaMetadataRetriever` を解放し、
 * UI サムネイルを維持したままフレームキャッシュを縮小して連続書き出し時のヒープ圧迫を防止します。
 */
internal fun RealMediaDecoder.trimForDeliverExportImpl() {
    SequentialVideoStreamDecoder.releaseAll(waitForWorkerShutdownMs = 150L)
    lastDecodedFrameByStreamKey.clear()
    inFlightExactDecodes.clear()
    synchronized(pixelCacheLock) {
        val iterator = pixelFrameCache.entries.iterator()
        while (pixelCacheBytesUsed > RealMediaDecoder.EXPORT_TRIM_PIXEL_CACHE_BYTES && iterator.hasNext()) {
            val eldest = iterator.next()
            pixelCacheBytesUsed = (pixelCacheBytesUsed - eldest.value.size.toLong() * 4L).coerceAtLeast(0L)
            iterator.remove()
        }
    }
    val toClose = ArrayList<PooledRetrieverHandle>()
    synchronized(retrieverPoolLock) {
        val iterator = retrieverPool.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val handle = entry.value
            if (handle.refCount <= 0) {
                handle.evicted = true
                toClose.add(handle)
                iterator.remove()
            }
        }
    }
    toClose.forEach { it.closeQuietly() }
}

internal fun RealMediaDecoder.releaseAllImpl() {
    SequentialVideoStreamDecoder.releaseAll()
    clearFrameCaches()
    val toClose = ArrayList<PooledRetrieverHandle>()
    synchronized(retrieverPoolLock) {
        for (handle in retrieverPool.values) {
            handle.evicted = true
            if (handle.refCount <= 0) {
                toClose.add(handle)
            }
        }
        retrieverPool.clear()
    }
    toClose.forEach { it.closeQuietly() }
}

// =========================================================================
// INTERNAL POOLED VIDEO RETRIEVER & STILL / RAW HELPERS
// =========================================================================

/**
 * Extracts a video frame via the pooled `MediaMetadataRetriever`, adaptively balancing `OPTION_CLOSEST_SYNC`
 * scrub responsiveness against `OPTION_CLOSEST` frame accuracy with asynchronous exact backfill.
 *
 * プールされた `MediaMetadataRetriever` を用いて映像フレームを抽出し、スクラブ応答性 (`OPTION_CLOSEST_SYNC`)
 * とフレーム精度 (`OPTION_CLOSEST` + 非同期バックフィル) を適応的に制御します。
 */
internal fun RealMediaDecoder.decodeVideoFramePixelsInternal(
    ctx: Context?,
    item: MediaPoolItem,
    uriOrPath: String,
    frameIndex: Long,
    dstW: Int,
    dstH: Int,
    scalingPreset: InputScalingPreset,
    precision: DecodePrecision,
    exactKey: String,
    scrubKey: String
): IntArray? {
    val handle = acquireRetrieverHandle(ctx, uriOrPath) ?: return null
    try {
        handle.decodeLock.lock()
        try {
            val containerFps = item.nativeFps.takeIf { it.isFinite() && it > 0.0 } ?: item.fps
            val safeFps = sanitizeFps(containerFps, 24.0)
            val rawTimeUs = ((frameIndex.coerceAtLeast(0L).toDouble() * 1_000_000.0) / safeFps).roundToLong()
            val timeUs = if (handle.durationUs > 1_000L) {
                rawTimeUs.coerceIn(0L, handle.durationUs - 1_000L)
            } else {
                rawTimeUs.coerceAtLeast(0L)
            }
            val normOrient = ((item.orientationDegrees % 360) + 360) % 360
            val swapClipOrient = normOrient == 90 || normOrient == 270

            return when (precision) {
                DecodePrecision.FRAME_ACCURATE -> {
                    val t0 = System.nanoTime()
                    val bmp = extractScaledVideoBitmap(
                        retriever = handle.retriever,
                        timeUs = timeUs,
                        option = MediaMetadataRetriever.OPTION_CLOSEST,
                        srcW = handle.srcWidth,
                        srcH = handle.srcHeight,
                        dstW = dstW,
                        dstH = dstH,
                        scalingPreset = scalingPreset,
                        swapClipOrient = swapClipOrient
                    ) ?: extractScaledVideoBitmap(
                        retriever = handle.retriever,
                        timeUs = timeUs,
                        option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        srcW = handle.srcWidth,
                        srcH = handle.srcHeight,
                        dstW = dstW,
                        dstH = dstH,
                        scalingPreset = scalingPreset,
                        swapClipOrient = swapClipOrient
                    ) ?: return null

                    val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
                    handle.avgClosestDecodeMs = handle.avgClosestDecodeMs * 0.7 + elapsedMs * 0.3

                    val px = applyInputScalingToPixels(bmp, dstW, dstH, scalingPreset, item)
                    bmp.recycle()
                    putCachedPixels(exactKey, px)
                    px
                }

                DecodePrecision.THUMBNAIL -> {
                    val bmp = extractScaledVideoBitmap(
                        retriever = handle.retriever,
                        timeUs = timeUs,
                        option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        srcW = handle.srcWidth,
                        srcH = handle.srcHeight,
                        dstW = dstW,
                        dstH = dstH,
                        scalingPreset = scalingPreset,
                        swapClipOrient = swapClipOrient
                    ) ?: extractScaledVideoBitmap(
                        retriever = handle.retriever,
                        timeUs = timeUs,
                        option = MediaMetadataRetriever.OPTION_CLOSEST,
                        srcW = handle.srcWidth,
                        srcH = handle.srcHeight,
                        dstW = dstW,
                        dstH = dstH,
                        scalingPreset = scalingPreset,
                        swapClipOrient = swapClipOrient
                    ) ?: return null

                    val px = applyInputScalingToPixels(bmp, dstW, dstH, scalingPreset, item)
                    bmp.recycle()
                    putCachedPixels(scrubKey, px)
                    px
                }

                DecodePrecision.PLAYBACK_STREAM,
                DecodePrecision.FAST_SCRUB -> {
                    // Adaptive scrub: use exact OPTION_CLOSEST for BOTH file:// and content:// PFD sources
                    // whenever GOP decode is responsive (< 48ms), up to Full HD 1920x1080!
                    val useDirectClosest = dstW * dstH <= 1920 * 1080 &&
                        handle.avgClosestDecodeMs < 48.0

                    if (useDirectClosest) {
                        val t0 = System.nanoTime()
                        val exactBmp = extractScaledVideoBitmap(
                            retriever = handle.retriever,
                            timeUs = timeUs,
                            option = MediaMetadataRetriever.OPTION_CLOSEST,
                            srcW = handle.srcWidth,
                            srcH = handle.srcHeight,
                            dstW = dstW,
                            dstH = dstH,
                            scalingPreset = scalingPreset,
                            swapClipOrient = swapClipOrient
                        )
                        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
                        handle.avgClosestDecodeMs = handle.avgClosestDecodeMs * 0.7 + elapsedMs * 0.3
                        if (exactBmp != null) {
                            val px = applyInputScalingToPixels(exactBmp, dstW, dstH, scalingPreset, item)
                            exactBmp.recycle()
                            putCachedPixels(exactKey, px)
                            return px
                        }
                    }

                    val syncBmp = extractScaledVideoBitmap(
                        retriever = handle.retriever,
                        timeUs = timeUs,
                        option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        srcW = handle.srcWidth,
                        srcH = handle.srcHeight,
                        dstW = dstW,
                        dstH = dstH,
                        scalingPreset = scalingPreset,
                        swapClipOrient = swapClipOrient
                    ) ?: extractScaledVideoBitmap(
                        retriever = handle.retriever,
                        timeUs = timeUs,
                        option = MediaMetadataRetriever.OPTION_CLOSEST,
                        srcW = handle.srcWidth,
                        srcH = handle.srcHeight,
                        dstW = dstW,
                        dstH = dstH,
                        scalingPreset = scalingPreset,
                        swapClipOrient = swapClipOrient
                    ) ?: return null

                    val px = applyInputScalingToPixels(syncBmp, dstW, dstH, scalingPreset, item)
                    syncBmp.recycle()
                    putCachedPixels(scrubKey, px)
                    if (dstW.toLong() * dstH.toLong() * 4L <= MAX_SINGLE_CACHED_FRAME_BYTES) {
                        scheduleBackgroundExactFrameFill(ctx, item, frameIndex, dstW, dstH, scalingPreset, exactKey)
                    }
                    px
                }
            }
        } finally {
            handle.decodeLock.unlock()
        }
    } finally {
        releaseRetrieverHandleRef(handle)
    }
}

internal fun RealMediaDecoder.scheduleBackgroundExactFrameFill(
    ctx: Context?,
    item: MediaPoolItem,
    frameIndex: Long,
    w: Int,
    h: Int,
    scalingPreset: InputScalingPreset,
    exactKey: String
) {
    if (System.currentTimeMillis() - lastPlaybackStreamMs in 0L until 400L) return
    if (inFlightExactDecodes.size >= 12) return
    if (!inFlightExactDecodes.add(exactKey)) return
    val appCtx = ctx?.applicationContext ?: ctx
    backgroundScope.launch {
        try {
            if (System.currentTimeMillis() - lastPlaybackStreamMs in 0L until 400L) return@launch
            if (getCachedPixels(exactKey) == null) {
                decodeFramePixels(
                    context = appCtx,
                    item = item,
                    frameIndex = frameIndex,
                    width = w,
                    height = h,
                    scalingPreset = scalingPreset,
                    precision = DecodePrecision.FRAME_ACCURATE
                )
            }
        } catch (_: Throwable) {
        } finally {
            inFlightExactDecodes.remove(exactKey)
        }
    }
}

internal fun RealMediaDecoder.isBitmapEntirelyBlackSampled(bmp: Bitmap): Boolean {
    val soft = ensureSoftwareArgbBitmap(bmp) ?: return true
    return try {
        val bw = soft.width
        val bh = soft.height
        if (bw <= 0 || bh <= 0) return true
        val cols = min(8, bw)
        val rows = min(6, bh)
        var hasNonBlack = false
        for (ry in 0 until rows) {
            val py = (((ry + 0.5f) * bh) / rows.toFloat()).toInt().coerceIn(0, bh - 1)
            for (rx in 0 until cols) {
                val px = (((rx + 0.5f) * bw) / cols.toFloat()).toInt().coerceIn(0, bw - 1)
                if ((soft.getPixel(px, py) and 0x00FFFFFF) != 0) {
                    hasNonBlack = true
                    break
                }
            }
            if (hasNonBlack) break
        }
        !hasNonBlack
    } catch (_: Throwable) {
        true
    } finally {
        if (soft !== bmp) runCatching { soft.recycle() }
    }
}

internal fun RealMediaDecoder.extractFullResVideoBitmap(
    retriever: MediaMetadataRetriever,
    timeUs: Long,
    option: Int
): Bitmap? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val params = MediaMetadataRetriever.BitmapParams().apply {
            preferredConfig = Bitmap.Config.ARGB_8888
        }
        runCatching { retriever.getFrameAtTime(timeUs, option, params) }.getOrNull()?.let { bmp ->
            if (bmp.width > 0 && bmp.height > 0) return ensureSoftwareArgbBitmap(bmp)
        }
    }
    runCatching { retriever.getFrameAtTime(timeUs, option) }.getOrNull()?.let { bmp ->
        if (bmp.width > 0 && bmp.height > 0) return ensureSoftwareArgbBitmap(bmp)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val params = MediaMetadataRetriever.BitmapParams().apply {
            preferredConfig = Bitmap.Config.ARGB_8888
        }
        runCatching { retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, params) }.getOrNull()?.let { bmp ->
            if (bmp.width > 0 && bmp.height > 0) return ensureSoftwareArgbBitmap(bmp)
        }
    }
    return runCatching { retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }.getOrNull()
        ?.let { ensureSoftwareArgbBitmap(it) }
}

internal fun RealMediaDecoder.extractScaledVideoBitmap(
    retriever: MediaMetadataRetriever,
    timeUs: Long,
    option: Int,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
    scalingPreset: InputScalingPreset,
    swapClipOrient: Boolean = false
): Bitmap? {
    // Preserve native source aspect ratio during hardware downscale so applyInputScalingToPixels can letterbox/crop accurately.
    // Guard against Android 17 / desktop C2 colour-converter returning zeroed black buffers when reqW < srcW || reqH < srcH.
    if (!deviceScaledRetrieverBroken &&
        scalingPreset != InputScalingPreset.CENTER_CROP_NO_RESIZING &&
        srcW > 0 && srcH > 0
    ) {
        val effSrcW = if (swapClipOrient) srcH else srcW
        val effSrcH = if (swapClipOrient) srcW else srcH
        val scaleFactor = max(
            dstW.toFloat() / effSrcW.toFloat(),
            dstH.toFloat() / effSrcH.toFloat()
        ).coerceIn(0.05f, 1.0f)
        val reqW = (srcW * scaleFactor).roundToInt().coerceAtLeast(16)
        val reqH = (srcH * scaleFactor).roundToInt().coerceAtLeast(16)
        val isDownscaled = reqW < srcW || reqH < srcH
        val rawScaled: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val params = MediaMetadataRetriever.BitmapParams().apply {
                preferredConfig = Bitmap.Config.ARGB_8888
            }
            runCatching {
                retriever.getScaledFrameAtTime(timeUs, option, reqW, reqH, params)
            }.getOrNull() ?: runCatching {
                retriever.getScaledFrameAtTime(timeUs, option, reqW, reqH)
            }.getOrNull()
        } else {
            runCatching {
                retriever.getScaledFrameAtTime(timeUs, option, reqW, reqH)
            }.getOrNull()
        }
        val scaled = ensureSoftwareArgbBitmap(rawScaled)
        if (scaled != null && scaled.width > 0 && scaled.height > 0) {
            if (isDownscaled && isBitmapEntirelyBlackSampled(scaled)) {
                val fullRes = extractFullResVideoBitmap(retriever, timeUs, option)
                if (fullRes != null && fullRes.width > 0 && fullRes.height > 0) {
                    if (!isBitmapEntirelyBlackSampled(fullRes)) {
                        deviceScaledRetrieverBroken = true
                        runCatching { scaled.recycle() }
                        return fullRes
                    } else {
                        runCatching { fullRes.recycle() }
                    }
                }
            }
            return scaled
        }
    }

    return extractFullResVideoBitmap(retriever, timeUs, option)
}

internal fun RealMediaDecoder.acquireRetrieverHandle(ctx: Context?, uriOrPath: String): PooledRetrieverHandle? {
    synchronized(retrieverPoolLock) {
        retrieverPool[uriOrPath]?.let { existing ->
            if (!existing.evicted) {
                existing.refCount++
                return existing
            }
        }
    }

    var pfd: ParcelFileDescriptor? = null
    val retriever = MediaMetadataRetriever()
    val created = try {
        pfd = configureRetrieverDataSource(ctx, retriever, uriOrPath)
        val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (rawW <= 0 && rawH <= 0 && durMs <= 0L) {
            // Uninitialized or stub retriever in headless JVM unit tests
            runCatching { retriever.release() }
            runCatching { pfd?.close() }
            return null
        }
        val swap = ((rot % 360) + 360) % 360 in listOf(90, 270)
        PooledRetrieverHandle(
            key = uriOrPath,
            retriever = retriever,
            pfd = pfd,
            durationUs = (durMs * 1_000L).coerceAtLeast(0L),
            srcWidth = if (swap) rawH else rawW,
            srcHeight = if (swap) rawW else rawH,
            isLocalFile = !uriOrPath.startsWith("content://")
        )
    } catch (_: Throwable) {
        runCatching { retriever.release() }
        runCatching { pfd?.close() }
        null
    } ?: return null

    val evictedToClose = ArrayList<PooledRetrieverHandle>()
    val handleToReturn: PooledRetrieverHandle
    synchronized(retrieverPoolLock) {
        val raced = retrieverPool[uriOrPath]
        if (raced != null && !raced.evicted) {
            raced.refCount++
            handleToReturn = raced
            evictedToClose.add(created)
        } else {
            created.refCount = 1
            retrieverPool[uriOrPath] = created
            handleToReturn = created
            while (retrieverPool.size > MAX_POOLED_RETRIEVERS) {
                val eldestEntry = retrieverPool.entries.firstOrNull() ?: break
                retrieverPool.remove(eldestEntry.key)
                val eldest = eldestEntry.value
                eldest.evicted = true
                if (eldest.refCount <= 0) {
                    evictedToClose.add(eldest)
                }
            }
        }
    }
    evictedToClose.forEach { it.closeQuietly() }
    return handleToReturn
}

internal fun RealMediaDecoder.releaseRetrieverHandleRef(handle: PooledRetrieverHandle) {
    var closeNow = false
    synchronized(retrieverPoolLock) {
        handle.refCount = (handle.refCount - 1).coerceAtLeast(0)
        if (handle.evicted && handle.refCount == 0) {
            closeNow = true
        }
    }
    if (closeNow) {
        handle.closeQuietly()
    }
}

internal fun RealMediaDecoder.decodeStillImagePixelsImpl(
    context: Context?,
    item: MediaPoolItem,
    dstW: Int,
    dstH: Int,
    scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT
): IntArray? = decodeStillOrRawScaledPixels(
    ctx = context ?: ResolveApplication.instance,
    uriOrPath = item.filePathOrUri.trim(),
    dstW = dstW,
    dstH = dstH,
    scalingPreset = scalingPreset,
    item = item
)

internal fun RealMediaDecoder.decodeStillOrRawScaledPixels(
    ctx: Context?,
    uriOrPath: String,
    dstW: Int,
    dstH: Int,
    scalingPreset: InputScalingPreset,
    item: MediaPoolItem? = null
): IntArray? {
    val normOrient = (((item?.orientationDegrees ?: 0) % 360) + 360) % 360
    val swapClip = normOrient == 90 || normOrient == 270
    val reqW = if (swapClip) dstH else dstW
    val reqH = if (swapClip) dstW else dstH
    val bmp = decodeOrientedStillBitmap(ctx, uriOrPath, reqW = reqW, reqH = reqH) ?: return null
    return try {
        applyInputScalingToPixels(bmp, dstW, dstH, scalingPreset, item)
    } finally {
        runCatching { bmp.recycle() }
    }
}

/**
 * Decodes a still or camera RAW image with power-of-two subsampling and EXIF orientation matrix correction.
 * 2 のべき乗サブサンプリングとカメラ RAW フォールバック、および EXIF 回転行列補正を伴う静止画デコードを行います。
 */
internal fun RealMediaDecoder.decodeOrientedStillBitmap(
    ctx: Context?,
    uriOrPath: String,
    reqW: Int,
    reqH: Int
): Bitmap? {
    val targetW = reqW.coerceAtLeast(1)
    val targetH = reqH.coerceAtLeast(1)
    val exif = openExifInterface(ctx, uriOrPath)
    val orientation = exif?.getAttributeInt(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.ORIENTATION_NORMAL
    ) ?: ExifInterface.ORIENTATION_NORMAL

    // 1. Primary BitmapFactory sampled decode
    var decoded: Bitmap? = runCatching {
        val (boundsW, boundsH) = decodeBoundsOnly(ctx, uriOrPath)
        if (boundsW > 0 && boundsH > 0) {
            var sampleSize = 1
            while (boundsW / (sampleSize * 2) >= targetW && boundsH / (sampleSize * 2) >= targetH) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            openMediaInputStream(ctx, uriOrPath)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        } else {
            null
        }
    }.getOrNull()

    // 2. Camera RAW (.dng / .cr2 / .nef / .arw) fallback chain: exif thumbnail -> embeddedPicture -> frameAtIndex(0)
    if (decoded == null && exif != null) {
        decoded = runCatching { exif.thumbnailBitmap }.getOrNull()
    }

    if (decoded == null) {
        var pfd: ParcelFileDescriptor? = null
        var retriever: MediaMetadataRetriever? = null
        try {
            retriever = MediaMetadataRetriever()
            pfd = configureRetrieverDataSource(ctx, retriever, uriOrPath)
            decoded = retriever.embeddedPicture?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } ?: runCatching { retriever.getImageAtIndex(0) }.getOrNull()
                ?: runCatching { retriever.getFrameAtIndex(0) }.getOrNull()
                ?: runCatching { retriever.getFrameAtTime(0L) }.getOrNull()
        } catch (_: Throwable) {
        } finally {
            runCatching { retriever?.release() }
            runCatching { pfd?.close() }
        }
    }

    val rawBmp = ensureSoftwareArgbBitmap(decoded) ?: return null
    return ensureSoftwareArgbBitmap(applyExifOrientationMatrix(rawBmp, orientation))
}

internal fun RealMediaDecoder.applyExifOrientationMatrix(src: Bitmap, orientation: Int): Bitmap {
    val softSrc = ensureSoftwareArgbBitmap(src) ?: return src
    if (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED) {
        return softSrc
    }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
            matrix.setRotate(180f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return softSrc
    }
    return runCatching {
        val rotated = Bitmap.createBitmap(softSrc, 0, 0, softSrc.width.coerceAtLeast(1), softSrc.height.coerceAtLeast(1), matrix, true)
        if (rotated != null && rotated !== softSrc) {
            softSrc.recycle()
            ensureSoftwareArgbBitmap(rotated) ?: rotated
        } else {
            softSrc
        }
    }.getOrDefault(softSrc)
}

