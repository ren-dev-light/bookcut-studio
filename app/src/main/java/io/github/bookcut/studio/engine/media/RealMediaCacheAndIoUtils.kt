package io.github.bookcut.studio.engine.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.webkit.MimeTypeMap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.exifinterface.media.ExifInterface
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.gfx.ProceduralFrameGenerator
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Byte-budgeted pixel & thumbnail LRU caches, procedural/offline fallback slates, SAF seekable file-descriptor
 * staging, direct RIFF WAVE header probing, and URI/MIME/codec naming utilities for [RealMediaDecoder].
 *
 * Highlights:
 * - Enforces a strict `96 MB` RAM ceiling on cached `IntArray` frames (skipping single 4K buffers > `16 MB`)
 *   and `160` entries on Compose `ImageBitmap` thumbnails.
 * - Synthesizes crisp headless-safe slates (`MEDIA OFFLINE` 5x7 bitmap banner, animated audio waveform slate,
 *   empty timeline slate) without requiring Android `Canvas` fonts.
 * - Stages non-seekable SAF pipe `content://` descriptors into `cacheDir` via `Os.lseek` detection so
 *   `MediaExtractor`, `MediaMetadataRetriever`, and `MediaCodec` can perform random keyframe seeks reliably.
 *
 * [RealMediaDecoder] 向けのバイト予算管理型ピクセル/サムネイル LRU キャッシュ・プロシージャル/オフラインスレート生成・
 * SAF シーク可能ファイルディスクリプタ変換・RIFF WAVE 直接ヘッダ解析・URI/MIME ユーティリティ群。
 *
 * 主な特徴:
 * - フレームキャッシュ上限 `96 MB`（単一 `16 MB` 超の 4K フレームはスキップ）およびサムネイル上限 `160` 件を厳密に維持します。
 * - ヘッドレス JVM テストでも決定論的に描画可能な `MEDIA OFFLINE`（5x7 ビットマップフォント）および音声スレートを生成します。
 * - `Os.lseek` により非シークパイプ型の SAF `content://` URI を検知し、一時キャッシュへステージングすることで
 *   `MediaExtractor` / `MediaCodec` による高速なキーフレームランダムシークを保証します。
 */

// =========================================================================
// CACHE, IO & PROCEDURAL FALLBACK UTILITIES
// =========================================================================

internal fun RealMediaDecoder.getCachedPixels(key: String): IntArray? = synchronized(pixelCacheLock) {
    pixelFrameCache[key]
}

internal fun RealMediaDecoder.findAnyCachedPixelsForUriAndSize(uriOrPath: String, w: Int, h: Int, attrTag: String = ""): IntArray? {
    val prefix = "$uriOrPath|$w|$h|"
    synchronized(pixelCacheLock) {
        for ((k, v) in pixelFrameCache) {
            if (k.startsWith(prefix) && (attrTag.isEmpty() || k.contains(attrTag)) && v.size == w * h) {
                return v.copyOf()
            }
        }
    }
    return null
}

internal fun RealMediaDecoder.generateEmptyTimelineSlatePixels(w: Int, h: Int): IntArray {
    val safeW = w.coerceAtLeast(1)
    val safeH = h.coerceAtLeast(1)
    val out = IntArray(safeW * safeH) { 0xFF0E1014.toInt() }
    if (safeW >= 24 && safeH >= 16) {
        val v1Y0 = (safeH * 0.42f).toInt().coerceIn(0, safeH - 1)
        val v1Y1 = (safeH * 0.56f).toInt().coerceIn(v1Y0, safeH - 1)
        val a1Y0 = (safeH * 0.62f).toInt().coerceIn(0, safeH - 1)
        val a1Y1 = (safeH * 0.74f).toInt().coerceIn(a1Y0, safeH - 1)
        val padX = (safeW * 0.08f).toInt()
        for (y in v1Y0..v1Y1) {
            val off = y * safeW
            for (x in padX until (safeW - padX)) {
                out[off + x] = 0xFF1D2633.toInt()
            }
        }
        for (y in a1Y0..a1Y1) {
            val off = y * safeW
            for (x in padX until (safeW - padX)) {
                out[off + x] = 0xFF162924.toInt()
            }
        }
    }
    return out
}

internal fun RealMediaDecoder.putCachedPixels(key: String, pixels: IntArray) {
    val byteSize = (pixels.size.toLong() * 4L).coerceAtLeast(4L)
    if (byteSize > MAX_SINGLE_CACHED_FRAME_BYTES) return
    val copy = pixels.copyOf()
    synchronized(pixelCacheLock) {
        pixelFrameCache.remove(key)?.let { old ->
            pixelCacheBytesUsed = (pixelCacheBytesUsed - old.size.toLong() * 4L).coerceAtLeast(0L)
        }
        pixelFrameCache[key] = copy
        pixelCacheBytesUsed += byteSize
        val iterator = pixelFrameCache.entries.iterator()
        while (pixelCacheBytesUsed > MAX_PIXEL_CACHE_BYTES && iterator.hasNext()) {
            val eldest = iterator.next()
            pixelCacheBytesUsed = (pixelCacheBytesUsed - eldest.value.size.toLong() * 4L).coerceAtLeast(0L)
            iterator.remove()
        }
    }
}

internal fun RealMediaDecoder.getCachedThumbBitmap(key: String): ImageBitmap? = synchronized(thumbCacheLock) {
    thumbBitmapCache[key]
}

internal fun RealMediaDecoder.putCachedThumbBitmap(key: String, bitmap: ImageBitmap) {
    synchronized(thumbCacheLock) {
        thumbBitmapCache[key] = bitmap
        val iterator = thumbBitmapCache.entries.iterator()
        while (thumbBitmapCache.size > MAX_THUMB_BITMAP_ENTRIES && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }
}

internal fun RealMediaDecoder.getOrCreatePlaceholderImageBitmap(w: Int, h: Int): ImageBitmap {
    val safeW = w.coerceIn(1, 512)
    val safeH = h.coerceIn(1, 512)
    val dimKey = (safeW.toLong() shl 32) or (safeH.toLong() and 0xFFFFFFFFL)
    return placeholderCache.getOrPut(dimKey) {
        val px = IntArray(safeW * safeH) { 0xFF1A1D22.toInt() }
        Bitmap.createBitmap(px, safeW, safeH, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

internal fun RealMediaDecoder.generateSafeProceduralPixels(
    patternId: String,
    w: Int,
    h: Int,
    frameIndex: Long
): IntArray {
    val safeW = w.coerceAtLeast(1)
    val safeH = h.coerceAtLeast(1)
    if (safeW >= 16 && safeH >= 16) {
        return ProceduralFrameGenerator.generatePixels(patternId, safeW, safeH, frameIndex)
    }
    val genW = max(16, safeW)
    val genH = max(16, safeH)
    val src = ProceduralFrameGenerator.generatePixels(patternId, genW, genH, frameIndex)
    val out = IntArray(safeW * safeH)
    for (y in 0 until safeH) {
        val sy = ((y * genH) / safeH).coerceIn(0, genH - 1)
        for (x in 0 until safeW) {
            val sx = ((x * genW) / safeW).coerceIn(0, genW - 1)
            out[y * safeW + x] = src[sy * genW + sx]
        }
    }
    return out
}

internal fun RealMediaDecoder.generateAudioSlatePixels(w: Int, h: Int, frameIndex: Long): IntArray {
    val safeW = w.coerceAtLeast(1)
    val safeH = h.coerceAtLeast(1)
    val out = IntArray(safeW * safeH) { 0xFF14181D.toInt() }
    val midY = safeH / 2
    for (x in 0 until safeW) {
        val phase = (x * 0.14f) + frameIndex * 0.25f
        val amp = (abs(sin(phase) * cos(phase * 0.37f)) * (safeH * 0.34f)).toInt()
        val y0 = (midY - amp).coerceIn(0, safeH - 1)
        val y1 = (midY + amp).coerceIn(y0, safeH - 1)
        for (y in y0..y1) {
            out[y * safeW + x] = 0xFF448F64.toInt()
        }
    }
    return out
}

/**
 * Renders a broadcast-style dark-red `MEDIA OFFLINE` diagnostic frame using pure-Kotlin 5x7 bitmap glyphs.
 * 純 Kotlin の 5x7 ビットマップフォントを用いて赤帯の `MEDIA OFFLINE` スレートフレームを描画します。
 */
internal fun RealMediaDecoder.generateMediaOfflinePixels(w: Int, h: Int): IntArray {
    val safeW = w.coerceAtLeast(1)
    val safeH = h.coerceAtLeast(1)
    val bgDarkRed = 0xFF541014.toInt()
    val bannerRed = 0xFFB81D24.toInt()
    val ruleWhite = 0xFFF5F5F7.toInt()
    val out = IntArray(safeW * safeH) { bgDarkRed }

    val bannerH = (safeH * 0.22f).roundToInt().coerceIn(min(4, safeH), safeH)
    val bannerY0 = ((safeH - bannerH) / 2).coerceIn(0, safeH - 1)
    val bannerY1 = (bannerY0 + bannerH - 1).coerceIn(bannerY0, safeH - 1)
    val ruleThickness = (safeH / 160).coerceIn(1, 3)

    for (y in bannerY0..bannerY1) {
        val isBorderRule = (y - bannerY0) < ruleThickness || (bannerY1 - y) < ruleThickness
        val rowColor = if (isBorderRule && bannerH >= 6) ruleWhite else bannerRed
        val rowOffset = y * safeW
        for (x in 0 until safeW) {
            out[rowOffset + x] = rowColor
        }
    }

    // Crisp 5x7 bitmap glyphs for "MEDIA OFFLINE" centered inside the banner strip
    val label = "MEDIA OFFLINE"
    val colsTotal = label.length * 6 - 1 // 77 base columns
    val rowsTotal = 7
    if (safeW >= colsTotal + 4 && bannerH >= rowsTotal + 4) {
        val scale = min((safeW * 0.72f / colsTotal.toFloat()).toInt(), ((bannerH - 2 * ruleThickness) * 0.62f / rowsTotal.toFloat()).toInt())
            .coerceAtLeast(1)
        val textW = colsTotal * scale
        val textH = rowsTotal * scale
        val startX = ((safeW - textW) / 2).coerceAtLeast(0)
        val startY = (bannerY0 + (bannerH - textH) / 2).coerceAtLeast(0)

        for (chIdx in label.indices) {
            val glyph = mediaOfflineGlyph5x7(label[chIdx])
            val charOriginX = startX + chIdx * 6 * scale
            for (gr in 0 until rowsTotal) {
                val rowBits = glyph[gr]
                if (rowBits == 0) continue
                for (gc in 0 until 5) {
                    if (((rowBits ushr (4 - gc)) and 1) != 0) {
                        val px0 = charOriginX + gc * scale
                        val py0 = startY + gr * scale
                        val pxEnd = (px0 + scale).coerceAtMost(safeW)
                        val pyEnd = (py0 + scale).coerceAtMost(safeH)
                        for (py in py0 until pyEnd) {
                            val rOff = py * safeW
                            for (px in px0 until pxEnd) {
                                out[rOff + px] = ruleWhite
                            }
                        }
                    }
                }
            }
        }
    }
    return out
}

internal fun RealMediaDecoder.mediaOfflineGlyph5x7(ch: Char): IntArray = when (ch) {
    'M' -> intArrayOf(0b10001, 0b11011, 0b10101, 0b10001, 0b10001, 0b10001, 0b10001)
    'E' -> intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111)
    'D' -> intArrayOf(0b11110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b11110)
    'I' -> intArrayOf(0b01110, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110)
    'A' -> intArrayOf(0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001)
    'O' -> intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110)
    'F' -> intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b10000)
    'L' -> intArrayOf(0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b11111)
    'N' -> intArrayOf(0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001)
    else -> intArrayOf(0, 0, 0, 0, 0, 0, 0)
}

/**
 * Opens a seekable [ParcelFileDescriptor] for a `content://` URI, staging pipe-backed providers to `cacheDir`.
 * `content://` URI に対しシーク可能な [ParcelFileDescriptor] を開き、パイプ型 URI の場合は一時ファイルへステージングします。
 */
internal fun RealMediaDecoder.openSeekableOrStagedPfdImpl(
    ctx: Context?,
    uriStr: String
): ParcelFileDescriptor {
    val appCtx = ctx ?: ResolveApplication.instance
        ?: throw IllegalStateException("No Context available for $uriStr")
    val resolver = appCtx.contentResolver
        ?: throw IllegalStateException("No ContentResolver available for $uriStr")
    val parsedUri = Uri.parse(uriStr)

    val directPfd = runCatching { resolver.openFileDescriptor(parsedUri, "r") }.getOrNull()
    if (directPfd != null) {
        val isSeekable = try {
            Os.lseek(directPfd.fileDescriptor, 0L, OsConstants.SEEK_CUR)
            true
        } catch (_: ErrnoException) {
            false
        } catch (_: Throwable) {
            true
        }
        if (isSeekable) {
            return directPfd
        }
        runCatching { directPfd.close() }
    }

    val hashHex = uriStr.hashCode().toUInt().toString(16)
    val stagedTmp = File(appCtx.cacheDir, "saf_pipe_$hashHex.tmp")
    val usableCacheBytes = runCatching { appCtx.cacheDir.usableSpace }.getOrDefault(0L)
    val maxPipeBytes = if (usableCacheBytes > (2.5 * 1024.0 * 1024.0 * 1024.0).toLong()) {
        2048L * 1024L * 1024L
    } else {
        512L * 1024L * 1024L
    }

    synchronized(pipeStageLock) {
        if (!stagedTmp.exists() || stagedTmp.length() <= 0L) {
            val partFile = File(appCtx.cacheDir, "saf_pipe_${hashHex}_${System.nanoTime()}.part")
            try {
                val copied = resolver.openInputStream(parsedUri)?.use { input ->
                    partFile.outputStream().use { output ->
                        val buf = ByteArray(65_536)
                        var total = 0L
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            total += r
                            if (total > maxPipeBytes) {
                                val capMb = maxPipeBytes / (1024L * 1024L)
                                throw IllegalStateException("SAF pipe stream exceeds $capMb MB staging cap")
                            }
                            output.write(buf, 0, r)
                        }
                        output.flush()
                        total
                    }
                } ?: -1L
                if (copied > 0L && partFile.exists() && partFile.length() > 0L) {
                    if (stagedTmp.exists()) runCatching { stagedTmp.delete() }
                    if (!partFile.renameTo(stagedTmp)) {
                        partFile.copyTo(stagedTmp, overwrite = true)
                        runCatching { partFile.delete() }
                    }
                } else {
                    runCatching { partFile.delete() }
                }
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                throw t
            }
        }
    }

    if (!stagedTmp.exists() || stagedTmp.length() <= 0L) {
        throw IllegalStateException("Unable to stage seekable ParcelFileDescriptor for $uriStr")
    }
    return ParcelFileDescriptor.open(stagedTmp, ParcelFileDescriptor.MODE_READ_ONLY)
        ?: throw IllegalStateException("Unable to open staged ParcelFileDescriptor for $uriStr")
}

internal fun RealMediaDecoder.configureRetrieverDataSource(
    ctx: Context?,
    retriever: MediaMetadataRetriever,
    uriOrPath: String
): ParcelFileDescriptor? {
    if (uriOrPath.startsWith("content://", ignoreCase = true)) {
        val pfd = openSeekableOrStagedPfd(ctx, uriOrPath)
        retriever.setDataSource(pfd.fileDescriptor)
        return pfd
    }
    val localPath = resolveLocalPath(uriOrPath)
    val file = File(localPath)
    if (file.exists()) {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        if (pfd != null) {
            retriever.setDataSource(pfd.fileDescriptor)
            return pfd
        }
    }
    retriever.setDataSource(localPath)
    return null
}

internal fun RealMediaDecoder.configureExtractorDataSource(
    ctx: Context?,
    extractor: MediaExtractor,
    uriOrPath: String
): ParcelFileDescriptor? {
    if (uriOrPath.startsWith("content://", ignoreCase = true)) {
        val pfd = openSeekableOrStagedPfd(ctx, uriOrPath)
        extractor.setDataSource(pfd.fileDescriptor)
        return pfd
    }
    val localPath = resolveLocalPath(uriOrPath)
    val file = File(localPath)
    if (file.exists()) {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        if (pfd != null) {
            extractor.setDataSource(pfd.fileDescriptor)
            return pfd
        }
    }
    extractor.setDataSource(localPath)
    return null
}

internal fun RealMediaDecoder.openExifInterface(ctx: Context?, uriOrPath: String): ExifInterface? = runCatching {
    if (uriOrPath.startsWith("content://", ignoreCase = true)) {
        openSeekableOrStagedPfd(ctx, uriOrPath).use { pfd ->
            ExifInterface(pfd.fileDescriptor)
        }
    } else {
        val file = File(resolveLocalPath(uriOrPath))
        if (file.exists() && file.canRead()) ExifInterface(file) else null
    }
}.getOrNull()

internal fun RealMediaDecoder.decodeBoundsOnly(ctx: Context?, uriOrPath: String): Pair<Int, Int> = runCatching {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openMediaInputStream(ctx, uriOrPath)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, opts)
    }
    opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
}.getOrDefault(0 to 0)

internal fun RealMediaDecoder.openMediaInputStream(ctx: Context?, uriOrPath: String): InputStream? = runCatching {
    if (uriOrPath.startsWith("content://")) {
        ctx?.contentResolver?.openInputStream(Uri.parse(uriOrPath))
    } else {
        val file = File(resolveLocalPath(uriOrPath))
        if (file.exists() && file.canRead()) BufferedInputStream(FileInputStream(file)) else null
    }
}.getOrNull()

internal fun RealMediaDecoder.readMediaTextUtf8(ctx: Context?, uriOrPath: String, maxBytes: Int = 8 * 1024 * 1024): String? = runCatching {
    openMediaInputStream(ctx, uriOrPath)?.use { stream ->
        val buf = ByteArray(min(maxBytes, 65536))
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (total < maxBytes) {
            val n = stream.read(buf, 0, min(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        out.toString(Charsets.UTF_8.name())
    }
}.getOrNull()

internal data class DirectWavProbe(
    val channels: Int,
    val sampleRate: Int,
    val durationSeconds: Double,
    val codecLabel: String,
    val bitsPerSample: Int = 16
)

/**
 * Parses RIFF/WAVE `fmt ` and `data` chunks directly from an input stream for exact PCM sample rate, bit depth, and duration.
 * RIFF/WAVE の `fmt ` / `data` チャンクをストリームから直接解析し、正確なサンプルレート・ビット深度・尺を取得します。
 */
internal fun RealMediaDecoder.probeWavHeaderDirectly(ctx: Context?, uriOrPath: String): DirectWavProbe? = runCatching {
    openMediaInputStream(ctx, uriOrPath)?.use { rawIn ->
        val header = ByteArray(12)
        if (readFullyCount(rawIn, header, 12) < 12) return null
        val riff = String(header, 0, 4, Charsets.US_ASCII)
        val wave = String(header, 8, 4, Charsets.US_ASCII)
        if (riff != "RIFF" || wave != "WAVE") return null

        var channels = 2
        var sampleRate = 48000
        var bitsPerSample = 16
        var audioFormat = 1
        var dataBytes = 0L

        val chunkHdr = ByteArray(8)
        var safetyChunks = 0
        while (safetyChunks++ < 32 && readFullyCount(rawIn, chunkHdr, 8) == 8) {
            val chunkId = String(chunkHdr, 0, 4, Charsets.US_ASCII)
            val chunkSize = ByteBuffer.wrap(chunkHdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            when (chunkId) {
                "fmt " -> {
                    val toRead = min(chunkSize, 64L).toInt()
                    val fmtBuf = ByteArray(toRead)
                    if (readFullyCount(rawIn, fmtBuf, toRead) >= 16) {
                        val le = ByteBuffer.wrap(fmtBuf).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = le.short.toInt() and 0xFFFF
                        channels = (le.short.toInt() and 0xFFFF).coerceIn(1, 32)
                        sampleRate = le.int.coerceIn(8000, 384000)
                        le.int // byteRate
                        le.short // blockAlign
                        bitsPerSample = (le.short.toInt() and 0xFFFF).coerceIn(8, 64)
                    }
                    val rem = chunkSize - toRead + (chunkSize and 1L)
                    skipFullySafe(rawIn, rem)
                }
                "data" -> {
                    dataBytes = chunkSize
                    break
                }
                else -> {
                    skipFullySafe(rawIn, chunkSize + (chunkSize and 1L))
                }
            }
        }
        val bytesPerFrame = (channels * (bitsPerSample / 8).coerceAtLeast(1)).coerceAtLeast(1)
        val totalFrames = (dataBytes / bytesPerFrame.toLong()).coerceAtLeast(1L)
        val durSec = totalFrames.toDouble() / sampleRate.toDouble()
        val label = if (audioFormat == 3) "IEEE Float ${bitsPerSample}-bit" else "Linear PCM ${bitsPerSample}-bit"
        DirectWavProbe(channels, sampleRate, durSec, label, bitsPerSample)
    }
}.getOrNull()

internal fun RealMediaDecoder.readFullyCount(stream: InputStream, dst: ByteArray, length: Int): Int {
    var total = 0
    while (total < length) {
        val n = stream.read(dst, total, length - total)
        if (n <= 0) break
        total += n
    }
    return total
}

internal fun RealMediaDecoder.skipFullySafe(stream: InputStream, bytesToSkip: Long) {
    var rem = bytesToSkip
    val scratch = ByteArray(1024)
    while (rem > 0L) {
        val skipped = stream.skip(rem)
        if (skipped > 0L) {
            rem -= skipped
        } else {
            val r = stream.read(scratch, 0, min(rem, scratch.size.toLong()).toInt())
            if (r <= 0) break
            rem -= r.toLong()
        }
    }
}

internal fun RealMediaDecoder.resolveDisplayName(ctx: Context?, uriOrPath: String, fallbackName: String): String {
    val isContentUri = uriOrPath.startsWith("content://", ignoreCase = true)
    if (isContentUri && ctx != null) {
        val queried = runCatching {
            ctx.contentResolver.query(
                Uri.parse(uriOrPath),
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.trim()
        if (!queried.isNullOrEmpty() && !isObfuscatedSegment(queried)) {
            if (extractExtension(queried).isNotEmpty()) return queried
            val extFromMime = resolveExtensionFromContentMime(ctx, uriOrPath)
            return if (extFromMime != null) "${queried.trimEnd('.')}.$extFromMime" else queried
        }
    }
    if (fallbackName.isNotBlank() && !isObfuscatedSegment(fallbackName)) return fallbackName
    val decoded = runCatching { Uri.decode(uriOrPath) }.getOrDefault(uriOrPath)
    val rawSeg = decoded
        .substringBefore('?')
        .substringAfterLast('/')
        .trim()
    if (isContentUri && (rawSeg.isEmpty() || isObfuscatedSegment(rawSeg) || extractExtension(rawSeg).isEmpty())) {
        val extFromMime = if (ctx != null) resolveExtensionFromContentMime(ctx, uriOrPath) else null
        return if (rawSeg.isNotEmpty() && !isObfuscatedSegment(rawSeg)) {
            "${rawSeg.trimEnd('.')}.${extFromMime ?: "mp4"}"
        } else {
            "Imported_Clip.${extFromMime ?: "mp4"}"
        }
    }
    return rawSeg.ifBlank { "Untitled Media" }
}

internal fun RealMediaDecoder.isObfuscatedSegment(segment: String): Boolean {
    val s = segment.trim()
    if (s.isEmpty()) return true
    return s.contains("acc=", ignoreCase = true) ||
        s.contains(";doc=", ignoreCase = true) ||
        s.contains("acc%3D", ignoreCase = true) ||
        s.startsWith("msf:", ignoreCase = true) ||
        s.startsWith("raw:", ignoreCase = true) ||
        s.startsWith("document:", ignoreCase = true) ||
        s.startsWith("image:", ignoreCase = true) ||
        s.startsWith("video:", ignoreCase = true) ||
        s.startsWith("audio:", ignoreCase = true) ||
        s.all { it.isDigit() }
}

internal fun RealMediaDecoder.resolveExtensionFromContentMime(ctx: Context, uriStr: String): String? {
    val mime = runCatching { ctx.contentResolver.getType(Uri.parse(uriStr)) }.getOrNull()?.trim()?.lowercase(Locale.US)
        ?: return null
    if (mime.isEmpty() || mime == "*/*" || mime == "application/octet-stream") return null
    val mapped = runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) }
        .getOrNull()
        ?.lowercase(Locale.US)
        ?.takeIf { it.isNotBlank() }
    if (mapped != null) return mapped
    return when {
        mime == "video/mp4" -> "mp4"
        mime == "video/quicktime" -> "mov"
        mime == "video/x-matroska" -> "mkv"
        mime == "video/webm" -> "webm"
        mime == "video/3gpp" -> "3gp"
        mime == "video/mp2t" -> "mts"
        mime == "audio/wav" || mime == "audio/x-wav" || mime == "audio/wave" -> "wav"
        mime == "audio/mpeg" || mime == "audio/mp3" -> "mp3"
        mime == "audio/flac" || mime == "audio/x-flac" -> "flac"
        mime == "audio/mp4" || mime == "audio/x-m4a" -> "m4a"
        mime == "audio/aac" -> "aac"
        mime == "audio/ogg" || mime == "application/ogg" -> "ogg"
        mime == "audio/opus" -> "opus"
        mime == "audio/aiff" || mime == "audio/x-aiff" -> "aiff"
        mime == "image/jpeg" || mime == "image/jpg" -> "jpg"
        mime == "image/png" -> "png"
        mime == "image/webp" -> "webp"
        mime == "image/heic" -> "heic"
        mime == "image/heif" -> "heif"
        mime.contains("dng") -> "dng"
        mime == "application/json" -> "json"
        mime.startsWith("video/") -> "mp4"
        mime.startsWith("audio/") -> "wav"
        mime.startsWith("image/") -> "png"
        else -> null
    }
}

internal fun RealMediaDecoder.resolveLocalPath(uriOrPath: String): String {
    return if (uriOrPath.startsWith("file://")) {
        runCatching { Uri.parse(uriOrPath).path ?: uriOrPath.removePrefix("file://") }
            .getOrDefault(uriOrPath.removePrefix("file://"))
    } else {
        uriOrPath
    }
}

internal fun RealMediaDecoder.extractExtension(nameOrPath: String): String {
    val clean = nameOrPath.substringBefore('?').substringAfterLast('/')
    val dot = clean.lastIndexOf('.')
    return if (dot >= 0 && dot < clean.lastIndex) {
        clean.substring(dot + 1).lowercase(Locale.US)
    } else {
        ""
    }
}

internal fun RealMediaDecoder.hasStillOrRawExtension(uriOrPath: String): Boolean {
    val ext = extractExtension(uriOrPath)
    return ext in rawExtensions || ext in stillExtensions
}

internal fun RealMediaDecoder.sanitizeFps(fps: Double, fallback: Double): Double =
    if (fps.isFinite() && fps > 0.0) fps else fallback

internal fun RealMediaDecoder.friendlyCodecName(mime: String): String {
    val lower = mime.lowercase(Locale.US)
    return when {
        lower.contains("avc") || lower.contains("h264") -> "H.264"
        lower.contains("hevc") || lower.contains("h265") || lower.contains("dolby-vision") -> "H.265 / HEVC"
        lower.contains("av01") || lower.contains("av1") -> "AV1"
        lower.contains("vp9") -> "VP9"
        lower.contains("vp8") -> "VP8"
        lower.contains("prores") || lower.contains("ap4h") || lower.contains("apch") -> "Apple ProRes"
        lower.contains("mp4a") || lower.contains("aac") -> "AAC"
        lower.contains("mpeg") && lower.startsWith("audio/") -> "MP3"
        lower.contains("flac") -> "FLAC"
        lower.contains("opus") -> "Opus"
        lower.contains("vorbis") -> "Vorbis"
        lower.contains("raw") || lower.contains("pcm") -> "Linear PCM"
        else -> mime.substringAfter('/').uppercase(Locale.US).ifBlank { "Unknown" }
    }
}
