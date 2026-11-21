package io.github.bookcut.studio.engine.media

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.exifinterface.media.ExifInterface
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.ExifPhotoMetadata
import io.github.bookcut.studio.core.model.InputScalingPreset
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ProxyHandlingMode
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Primary media metadata prober, `MediaStore` scanner, and unified decoding facade for BookCut Studio.
 *
 * Responsibilities:
 * - Probes container, video/audio track, EXIF, RIFF WAVE, EBU OGraf, and Bodymovin Lottie metadata via
 *   `MediaMetadataRetriever`, `MediaExtractor`, `ExifInterface`, and direct binary header parsers.
 * - Enumerates accessible device video, photo, and audio assets across Android `MediaStore` collections
 *   and local project directories.
 * - Houses shared byte-budgeted LRU frame/thumbnail caches, pooled `MediaMetadataRetriever` handles,
 *   and 1-line public/internal forwarders delegating pixel, audio-sync, thumbnail, and SAF I/O operations
 *   to sibling feature files in `engine/media/`.
 *
 * BookCut Studio におけるメディアメタデータ解析・端末内メディアスキャン・統合デコードファサード。
 *
 * 主な役割:
 * - `MediaMetadataRetriever`、`MediaExtractor`、`ExifInterface`、およびバイナリヘッダ直接解析を組み合わせ、
 *   動画・音声・静止画・RAW・OGraf・Lottie アセットの解像度・FPS・コーデック・ビット深度・EXIF 情報を正確に取得します。
 * - Android `MediaStore` およびローカルディレクトリを走査してインポート可能なメディア一覧を構築します。
 * - LRU ピクセル/サムネイルキャッシュと `MediaMetadataRetriever` プールを一元管理し、同一パッケージ内の機能別ファイルへ
 *   1 行フォワーダ経由でゼロオーバーヘッド委譲を行います。
 */
enum class DecodePrecision {
    THUMBNAIL,
    PLAYBACK_STREAM,
    FAST_SCRUB,
    FRAME_ACCURATE
}

data class MediaProbeResult(
    val displayName: String,
    val type: MediaItemType,
    val width: Int,
    val height: Int,
    val fps: Double,
    val durationFrames: Long,
    val videoCodec: String,
    val audioCodec: String,
    val audioChannels: Int,
    val audioSampleRate: Int,
    val exif: ExifPhotoMetadata,
    val startTc: String = "01:00:00:00",
    val bitDepth: Int = 8
)

data class DeviceMediaEntry(
    val id: String,
    val displayName: String,
    val uriOrPath: String,
    val bucketName: String,
    val type: MediaItemType,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val mimeType: String = "",
    val dateModifiedSec: Long = 0L
) {
    val folderBucket: String
        get() = bucketName

    val itemType: MediaItemType
        get() = type
}


object RealMediaDecoder {

    internal const val MAX_PIXEL_CACHE_BYTES = 56L * 1024L * 1024L // <= 56 MB budget for HD/FHD still & scrub frames
    internal const val EXPORT_TRIM_PIXEL_CACHE_BYTES = 16L * 1024L * 1024L // <= 16 MB retained across Deliver exports
    internal const val MAX_SINGLE_CACHED_FRAME_BYTES = 16L * 1024L * 1024L // Skip 4K (33.2 MB) frames in pixelFrameCache
    internal const val MAX_POOLED_RETRIEVERS = 6
    internal const val MAX_THUMB_BITMAP_ENTRIES = 160

    internal val rawExtensions = setOf(
        "dng", "braw", "cr2", "cr3", "nef", "arw", "raf", "rw2", "orf", "pef"
    )
    internal val stillExtensions = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "tif", "tiff", "bmp"
    )
    internal val audioOnlyExtensions = setOf(
        "wav", "mp3", "flac", "ogg", "m4a", "aac", "opus", "aiff", "aif"
    )
    internal val videoExtensions = setOf(
        "mp4", "mov", "mkv", "webm", "avi", "mxf", "mts", "m2ts", "ts", "3gp", "m4v"
    )

    internal val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Byte-budgeted pure-JDK LRU cache so both Android hardware and pure JVM unit tests behave deterministically
    internal val pixelCacheLock = Any()
    internal var pixelCacheBytesUsed: Long = 0L
    internal val pixelFrameCache = object : LinkedHashMap<String, IntArray>(64, 0.75f, true) {}

    // Non-blocking Compose ImageBitmap thumbnail cache
    internal val thumbCacheLock = Any()
    internal val thumbBitmapCache = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {}
    internal val placeholderCache = ConcurrentHashMap<Long, ImageBitmap>()
    internal val inFlightExactDecodes = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    internal class PooledRetrieverHandle(
        val key: String,
        val retriever: MediaMetadataRetriever,
        val pfd: ParcelFileDescriptor?,
        val durationUs: Long,
        val srcWidth: Int,
        val srcHeight: Int,
        val isLocalFile: Boolean
    ) {
        val decodeLock = ReentrantLock()
        var refCount: Int = 0
        var evicted: Boolean = false
        @Volatile
        var avgClosestDecodeMs: Double = 12.0

        fun closeQuietly() {
            runCatching { retriever.release() }
            runCatching { pfd?.close() }
        }
    }

    internal val retrieverPoolLock = Any()
    internal val retrieverPool = object : LinkedHashMap<String, PooledRetrieverHandle>(8, 0.75f, true) {}


    internal val knownMediaItemsById = ConcurrentHashMap<String, MediaPoolItem>()
    internal val lastDecodedFrameByStreamKey = ConcurrentHashMap<String, Long>()
    internal val mediaAvailabilityCache = ConcurrentHashMap<String, Pair<Long, Boolean>>()
    internal val pipeStageLock = Any()
    internal const val MEDIA_AVAILABILITY_TTL_MS = 10_000L
    internal const val MEDIA_UNAVAILABLE_TTL_MS = 1_500L
    @Volatile
    internal var lastPlaybackStreamMs: Long = 0L
    @Volatile
    internal var deviceScaledRetrieverBroken: Boolean = false
    internal val activeSceneCutBatchCount = AtomicInteger(0)

    // =========================================================================
    // 1. REAL MEDIA METADATA PROBER / メディアメタデータ解析 (URI・パス・EXIF・WAV)
    // =========================================================================

    /**
     * Probes media container, stream tracks (`MediaExtractor`), `MediaMetadataRetriever` keys,
     * camera RAW/still EXIF tags, direct WAV PCM chunks, or OGraf/Lottie JSON manifests.
     *
     * コンテナ・映像/音声トラック (`MediaExtractor` / `MediaMetadataRetriever`)・静止画 EXIF・
     * WAV ヘッダ・OGraf/Lottie マニフェストを統合解析し、[MediaProbeResult] を返します。
     */

    fun probeMedia(
        context: Context?,
        uriOrPath: String,
        fallbackName: String = "",
        defaultFps: Double = 24.0
    ): MediaProbeResult {
        val ctx = context ?: ResolveApplication.instance
        val safeDefaultFps = sanitizeFps(defaultFps, 24.0)
        val trimmed = uriOrPath.trim()
        val displayName = resolveDisplayName(ctx, trimmed, fallbackName)
        val ext = extractExtension(displayName).ifBlank { extractExtension(trimmed) }

        if (trimmed.isBlank()) {
            return MediaProbeResult(
                displayName = displayName,
                type = MediaItemType.VIDEO,
                width = 1920,
                height = 1080,
                fps = safeDefaultFps,
                durationFrames = (safeDefaultFps * 5.0).roundToLong().coerceAtLeast(1L),
                videoCodec = "H.264",
                audioCodec = "AAC",
                audioChannels = 2,
                audioSampleRate = 48000,
                exif = ExifPhotoMetadata()
            )
        }

        // 0. Native EBU OGraf (.ograf / .ograf.json) & Lottie (.lottie / Bodymovin .json) Graphics
        val isExplicitOgraf = ext == "ograf" ||
            displayName.endsWith(".ograf.json", ignoreCase = true) ||
            trimmed.endsWith(".ograf.json", ignoreCase = true)
        if (isExplicitOgraf) {
            val rawJson = readMediaTextUtf8(ctx, trimmed)
            val cleanBaseName = displayName.removeSuffix(".ograf.json").removeSuffix(".ograf")
            val manifest = rawJson?.let { OgrafAndLottieEngine.parseOgrafManifestJson(it, cleanBaseName) }
            val durSec = manifest?.defaultClipDurationSeconds() ?: 5.0
            return MediaProbeResult(
                displayName = manifest?.name?.takeIf { it.isNotBlank() } ?: displayName,
                type = MediaItemType.OGRAF,
                width = 1920,
                height = 1080,
                fps = safeDefaultFps,
                durationFrames = (durSec * safeDefaultFps).roundToLong().coerceAtLeast(1L),
                videoCodec = "OGraf HTML5/Canvas",
                audioCodec = "None",
                audioChannels = 0,
                audioSampleRate = 0,
                exif = ExifPhotoMetadata()
            )
        }
        if (ext == "lottie" || ext == "json") {
            val rawJson = readMediaTextUtf8(ctx, trimmed)
            if (!rawJson.isNullOrBlank()) {
                if (ext == "lottie" || OgrafAndLottieEngine.isLottieJson(rawJson)) {
                    val lottieProbe = OgrafAndLottieEngine.parseLottieDimensionsAndDuration(rawJson, safeDefaultFps)
                    val lottieFps = sanitizeFps(lottieProbe?.fps ?: safeDefaultFps, safeDefaultFps)
                    return MediaProbeResult(
                        displayName = displayName,
                        type = MediaItemType.LOTTIE,
                        width = (lottieProbe?.width ?: 1920).coerceAtLeast(16),
                        height = (lottieProbe?.height ?: 1080).coerceAtLeast(16),
                        fps = lottieFps,
                        durationFrames = (lottieProbe?.durationFrames ?: (lottieFps * 5.0).roundToLong()).coerceAtLeast(1L),
                        videoCodec = "Lottie Vector",
                        audioCodec = "None",
                        audioChannels = 0,
                        audioSampleRate = 0,
                        exif = ExifPhotoMetadata()
                    )
                }
                val maybeOgraf = OgrafAndLottieEngine.parseOgrafManifestJson(rawJson, displayName.removeSuffix(".json"))
                if (maybeOgraf != null) {
                    val durSec = maybeOgraf.defaultClipDurationSeconds()
                    return MediaProbeResult(
                        displayName = maybeOgraf.name.ifBlank { displayName },
                        type = MediaItemType.OGRAF,
                        width = 1920,
                        height = 1080,
                        fps = safeDefaultFps,
                        durationFrames = (durSec * safeDefaultFps).roundToLong().coerceAtLeast(1L),
                        videoCodec = "OGraf HTML5/Canvas",
                        audioCodec = "None",
                        audioChannels = 0,
                        audioSampleRate = 0,
                        exif = ExifPhotoMetadata()
                    )
                }
            } else if (ext == "lottie" || ext == "json") {
                return MediaProbeResult(
                    displayName = displayName,
                    type = MediaItemType.LOTTIE,
                    width = 1920,
                    height = 1080,
                    fps = safeDefaultFps,
                    durationFrames = (safeDefaultFps * 5.0).roundToLong().coerceAtLeast(1L),
                    videoCodec = "Lottie Vector",
                    audioCodec = "None",
                    audioChannels = 0,
                    audioSampleRate = 0,
                    exif = ExifPhotoMetadata()
                )
            }
        }

        // 1. Still Image / Camera RAW path
        if (ext in rawExtensions || ext in stillExtensions) {
            return probeStillOrRawMedia(ctx, trimmed, displayName, ext, safeDefaultFps)
        }

        // 2. Direct RIFF/WAVE header check for .wav (100% accurate even in headless JVM tests)
        if (ext == "wav") {
            probeWavHeaderDirectly(ctx, trimmed)?.let { wavInfo ->
                val durFrames = ((wavInfo.durationSeconds * safeDefaultFps).roundToLong()).coerceAtLeast(1L)
                return MediaProbeResult(
                    displayName = displayName,
                    type = MediaItemType.AUDIO,
                    width = 0,
                    height = 0,
                    fps = safeDefaultFps,
                    durationFrames = durFrames,
                    videoCodec = "None",
                    audioCodec = wavInfo.codecLabel,
                    audioChannels = wavInfo.channels.coerceAtLeast(1),
                    audioSampleRate = wavInfo.sampleRate.coerceAtLeast(8000),
                    exif = ExifPhotoMetadata(),
                    bitDepth = wavInfo.bitsPerSample.coerceIn(8, 32)
                )
            }
        }

        // 3. Video / Compressed Audio via MediaMetadataRetriever + MediaExtractor (ParcelFileDescriptor = NO 128 MB cap!)
        var rawW = 0
        var rawH = 0
        var rotation = 0
        var durationMs = 0L
        var frameCountMeta = 0L
        var captureFps = 0.0
        var hasVideoMeta = false
        var hasAudioMeta = false
        var containerMime = ""
        var probedBitDepth = 8

        var retrieverPfd: ParcelFileDescriptor? = null
        var retriever: MediaMetadataRetriever? = null
        try {
            retriever = MediaMetadataRetriever()
            retrieverPfd = configureRetrieverDataSource(ctx, retriever, trimmed)
            rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            frameCountMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull() ?: 0L
            captureFps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toDoubleOrNull() ?: 0.0
            hasVideoMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                ?.let { it.equals("yes", true) || it == "1" || it.equals("true", true) } ?: (rawW > 0 && rawH > 0)
            hasAudioMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
                ?.let { it.equals("yes", true) || it == "1" || it.equals("true", true) } ?: false
            containerMime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
            val bitsMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull() ?: 0
            val colorTransferMeta = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull() ?: 0
            if (bitsMeta in 10..32) {
                probedBitDepth = bitsMeta
            } else if (colorTransferMeta == MediaFormat.COLOR_TRANSFER_ST2084 || colorTransferMeta == MediaFormat.COLOR_TRANSFER_HLG) {
                probedBitDepth = 10
            }
        } catch (_: Throwable) {
            // Fall through cleanly to MediaExtractor / extension heuristics
        } finally {
            runCatching { retriever?.release() }
            runCatching { retrieverPfd?.close() }
        }

        if (containerMime.startsWith("image/", ignoreCase = true)) {
            return probeStillOrRawMedia(ctx, trimmed, displayName, ext, safeDefaultFps)
        }

        var trackVideoFps = 0.0
        var videoCodecName = ""
        var audioCodecName = ""
        var audioChannels = 0
        var audioSampleRate = 48000
        var hasVideoTrack = false
        var hasAudioTrack = false

        var extractorPfd: ParcelFileDescriptor? = null
        var extractor: MediaExtractor? = null
        try {
            extractor = MediaExtractor()
            extractorPfd = configureExtractorDataSource(ctx, extractor, trimmed)
            val trackCount = extractor.trackCount
            for (t in 0 until trackCount) {
                val fmt = runCatching { extractor.getTrackFormat(t) }.getOrNull() ?: continue
                val mime = runCatching { fmt.getString(MediaFormat.KEY_MIME) }.getOrNull().orEmpty()
                if (mime.startsWith("video/", ignoreCase = true) && !hasVideoTrack) {
                    hasVideoTrack = true
                    videoCodecName = friendlyCodecName(mime)
                    if (rawW <= 0 && fmt.containsKey(MediaFormat.KEY_WIDTH)) {
                        rawW = runCatching { fmt.getInteger(MediaFormat.KEY_WIDTH) }.getOrDefault(0)
                    }
                    if (rawH <= 0 && fmt.containsKey(MediaFormat.KEY_HEIGHT)) {
                        rawH = runCatching { fmt.getInteger(MediaFormat.KEY_HEIGHT) }.getOrDefault(0)
                    }
                    if (rotation == 0 && fmt.containsKey(MediaFormat.KEY_ROTATION)) {
                        rotation = runCatching { fmt.getInteger(MediaFormat.KEY_ROTATION) }.getOrDefault(0)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        trackVideoFps = try {
                            fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble()
                        } catch (_: Throwable) {
                            runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrDefault(0.0)
                        }
                    }
                    if (durationMs <= 0L && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = (runCatching { fmt.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L) / 1000L)
                            .coerceAtLeast(0L)
                    }
                } else if (mime.startsWith("audio/", ignoreCase = true) && !hasAudioTrack) {
                    hasAudioTrack = true
                    audioCodecName = friendlyCodecName(mime)
                    audioChannels = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        runCatching { fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2).coerceAtLeast(1)
                    } else {
                        2
                    }
                    audioSampleRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        runCatching { fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(48000).coerceAtLeast(8000)
                    } else {
                        48000
                    }
                    if (durationMs <= 0L && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = (runCatching { fmt.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L) / 1000L)
                            .coerceAtLeast(0L)
                    }
                }
            }
        } catch (_: Throwable) {
            // Safe fallback below
        } finally {
            runCatching { extractor?.release() }
            runCatching { extractorPfd?.close() }
        }

        val hasVideo = hasVideoTrack || hasVideoMeta || (rawW > 0 && rawH > 0)
        var effectiveAudioChannels = when {
            hasAudioTrack -> audioChannels.coerceAtLeast(1)
            hasAudioMeta -> 2
            else -> 0
        }
        val hasAudio = hasAudioTrack || hasAudioMeta || effectiveAudioChannels > 0

        // Fallback when running in headless unit tests where retriever/extractor return stub 0s
        val resolvedType: MediaItemType = when {
            hasVideo && effectiveAudioChannels > 0 -> MediaItemType.VIDEO
            hasVideo && effectiveAudioChannels == 0 -> MediaItemType.VIDEO_ONLY
            !hasVideo && hasAudio -> MediaItemType.AUDIO
            ext in audioOnlyExtensions -> {
                effectiveAudioChannels = 2
                MediaItemType.AUDIO
            }
            ext in rawExtensions -> MediaItemType.RAW_PHOTO
            ext in stillExtensions -> MediaItemType.STILL_IMAGE
            else -> {
                effectiveAudioChannels = 2
                MediaItemType.VIDEO
            }
        }

        val normalizedRot = ((rotation % 360) + 360) % 360
        val swapDimensions = normalizedRot == 90 || normalizedRot == 270
        val baseW = if (resolvedType == MediaItemType.AUDIO) 0 else (if (rawW > 0) rawW else 1920)
        val baseH = if (resolvedType == MediaItemType.AUDIO) 0 else (if (rawH > 0) rawH else 1080)
        val finalW = if (swapDimensions) baseH else baseW
        val finalH = if (swapDimensions) baseW else baseH

        val inferredFpsFromCount = if (frameCountMeta > 0L && durationMs > 0L) {
            (frameCountMeta.toDouble() * 1000.0) / durationMs.toDouble()
        } else {
            0.0
        }
        val finalFps = when {
            trackVideoFps.isFinite() && trackVideoFps in 1.0..240.0 -> trackVideoFps
            inferredFpsFromCount.isFinite() && inferredFpsFromCount in 1.0..240.0 -> inferredFpsFromCount
            captureFps.isFinite() && captureFps in 1.0..240.0 -> captureFps
            else -> safeDefaultFps
        }

        val durationFrames = when {
            frameCountMeta > 0L && hasVideo -> frameCountMeta.coerceAtLeast(1L)
            durationMs > 0L -> ((durationMs.toDouble() / 1000.0) * finalFps).roundToLong().coerceAtLeast(1L)
            else -> (finalFps * 5.0).roundToLong().coerceAtLeast(1L)
        }

        val finalVideoCodec = when {
            resolvedType == MediaItemType.AUDIO -> "None"
            videoCodecName.isNotBlank() -> videoCodecName
            containerMime.isNotBlank() -> friendlyCodecName(containerMime)
            else -> "H.264"
        }
        val finalAudioCodec = when {
            effectiveAudioChannels <= 0 -> "None"
            audioCodecName.isNotBlank() -> audioCodecName
            ext == "mp3" -> "MP3"
            ext == "flac" -> "FLAC"
            ext == "wav" -> "Linear PCM"
            else -> "AAC"
        }

        return MediaProbeResult(
            displayName = displayName,
            type = resolvedType,
            width = finalW,
            height = finalH,
            fps = finalFps,
            durationFrames = durationFrames,
            videoCodec = finalVideoCodec,
            audioCodec = finalAudioCodec,
            audioChannels = effectiveAudioChannels,
            audioSampleRate = if (effectiveAudioChannels > 0) audioSampleRate.coerceAtLeast(8000) else 0,
            exif = ExifPhotoMetadata(),
            bitDepth = probedBitDepth.coerceIn(8, 32)
        )
    }

    /**
     * Extracts dimensions, orientation, and camera exposure metadata from still images and RAW photos.
     * 静止画およびカメラ RAW ファイルから解像度・回転方向・撮影 EXIF 情報を抽出します。
     */
    internal fun probeStillOrRawMedia(
        ctx: Context?,
        uriOrPath: String,
        displayName: String,
        ext: String,
        defaultFps: Double
    ): MediaProbeResult {
        val isRaw = ext in rawExtensions
        var imgW = 0
        var imgH = 0
        var exifOrientation = ExifInterface.ORIENTATION_NORMAL
        var exifMeta = ExifPhotoMetadata(
            cameraMakeModel = if (isRaw) "Camera RAW Sensor" else "Digital Still Camera",
            lensModel = "Standard Lens",
            iso = 100,
            shutterSpeed = "1/125s",
            aperture = "f/2.8",
            whiteBalanceKelvin = 5600,
            focalLengthMm = 35
        )

        openExifInterface(ctx, uriOrPath)?.let { exif ->
            exifOrientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            imgW = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
                .takeIf { it > 0 }
                ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
            imgH = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
                .takeIf { it > 0 }
                ?: exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)

            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
            val makeModel = when {
                make.isNotEmpty() && model.isNotEmpty() -> {
                    if (model.startsWith(make, ignoreCase = true)) model else "$make $model"
                }
                model.isNotEmpty() -> model
                make.isNotEmpty() -> make
                isRaw -> "Camera RAW Sensor"
                else -> "Digital Still Camera"
            }
            val lens = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Prime Lens"
            val iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
                .takeIf { it > 0 }
                ?: exif.getAttributeInt(ExifInterface.TAG_ISO_SPEED, 0).takeIf { it > 0 }
                ?: 100
            val expTime = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
            val shutterStr = when {
                expTime > 0.0 && expTime < 1.0 -> "1/${(1.0 / expTime).roundToInt().coerceAtLeast(1)}s"
                expTime >= 1.0 -> "%.1fs".format(Locale.US, expTime).removeSuffix(".0s") +
                    (if ("%.1fs".format(Locale.US, expTime).endsWith(".0s")) "s" else "")
                else -> "1/125s"
            }
            val fNum = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
            val apertureStr = if (fNum > 0.0) {
                val formatted = "%.1f".format(Locale.US, fNum).removeSuffix(".0")
                "f/$formatted"
            } else {
                "f/2.8"
            }
            val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0.0)
                .takeIf { it > 0.0 }
                ?: exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
            val focalMm = if (focal > 0.0) focal.roundToInt().coerceAtLeast(1) else 35
            val wbMode = exif.getAttributeInt(
                ExifInterface.TAG_WHITE_BALANCE,
                ExifInterface.WHITE_BALANCE_AUTO.toInt()
            )
            val wbKelvin = if (wbMode == ExifInterface.WHITE_BALANCE_MANUAL.toInt()) 5200 else 5600

            exifMeta = ExifPhotoMetadata(
                cameraMakeModel = makeModel,
                lensModel = lens,
                iso = iso,
                shutterSpeed = shutterStr,
                aperture = apertureStr,
                whiteBalanceKelvin = wbKelvin,
                focalLengthMm = focalMm
            )
        }

        if (imgW <= 0 || imgH <= 0) {
            val bounds = decodeBoundsOnly(ctx, uriOrPath)
            if (bounds.first > 0 && bounds.second > 0) {
                imgW = bounds.first
                imgH = bounds.second
            }
        }

        if (imgW <= 0 || imgH <= 0) {
            var pfd: ParcelFileDescriptor? = null
            var retriever: MediaMetadataRetriever? = null
            try {
                retriever = MediaMetadataRetriever()
                pfd = configureRetrieverDataSource(ctx, retriever, uriOrPath)
                imgW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_IMAGE_WIDTH)?.toIntOrNull()
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                    ?: 0
                imgH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_IMAGE_HEIGHT)?.toIntOrNull()
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                    ?: 0
            } catch (_: Throwable) {
            } finally {
                runCatching { retriever?.release() }
                runCatching { pfd?.close() }
            }
        }

        val baseW = if (imgW > 0) imgW else 1920
        val baseH = if (imgH > 0) imgH else 1080
        val swapWH = exifOrientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            exifOrientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            exifOrientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            exifOrientation == ExifInterface.ORIENTATION_TRANSVERSE

        val finalW = if (swapWH) baseH else baseW
        val finalH = if (swapWH) baseW else baseH
        val codecLabel = if (isRaw) "${ext.uppercase(Locale.US)} RAW" else ext.uppercase(Locale.US).ifBlank { "Still" }

        return MediaProbeResult(
            displayName = displayName,
            type = if (isRaw) MediaItemType.RAW_PHOTO else MediaItemType.STILL_IMAGE,
            width = finalW,
            height = finalH,
            fps = defaultFps,
            durationFrames = (defaultFps * 5.0).roundToLong().coerceAtLeast(1L),
            videoCodec = codecLabel,
            audioCodec = "None",
            audioChannels = 0,
            audioSampleRate = 0,
            exif = exifMeta
        )
    }

    // =========================================================================
    // 2. ACCESSIBLE DEVICE MEDIA SCANNER / 端末内メディアスキャナ (MediaStore + ローカル)
    // =========================================================================

    /**
     * Queries `MediaStore` (video, images, audio) and accessible app/shared folders for importable media.
     * `MediaStore`（動画・静止画・音声）および共有フォルダを走査し、利用可能なメディア一覧を取得します。
     */

    fun queryAccessibleDeviceMedia(context: Context?): List<DeviceMediaEntry> {
        val ctx = context ?: ResolveApplication.instance
        val results = LinkedHashMap<String, DeviceMediaEntry>()
        val seenCanonicalPaths = HashSet<String>()

        if (ctx != null) {
            queryMediaStoreCollection(
                ctx = ctx,
                collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                category = "video",
                results = results,
                seenCanonicalPaths = seenCanonicalPaths
            )
            queryMediaStoreCollection(
                ctx = ctx,
                collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                category = "audio",
                results = results,
                seenCanonicalPaths = seenCanonicalPaths
            )
            queryMediaStoreCollection(
                ctx = ctx,
                collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                category = "image",
                results = results,
                seenCanonicalPaths = seenCanonicalPaths
            )
        }

        val scanDirs = buildList {
            ctx?.filesDir?.let { add(File(it, "BookCutExports") to "Studio Exports") }
            ctx?.filesDir?.let { add(File(it, "exports") to "Studio Exports") }
            runCatching { android.os.Environment.getExternalStorageDirectory() }.getOrNull()?.let { extRoot ->
                add(File(extRoot, "Movies") to "Movies")
                add(File(extRoot, "DCIM") to "Camera")
                add(File(extRoot, "Pictures") to "Pictures")
                add(File(extRoot, "Music") to "Music")
                add(File(extRoot, "Download") to "Download")
            }
            add(File("/sdcard/Movies") to "Movies")
            add(File("/sdcard/Pictures") to "Pictures")
            add(File("/sdcard/Music") to "Music")
            add(File("/sdcard/Download") to "Download")
            add(File("/storage/emulated/0/Movies") to "Movies")
            add(File("/storage/emulated/0/Pictures") to "Pictures")
            add(File("/storage/emulated/0/Music") to "Music")
            add(File("/storage/emulated/0/Download") to "Download")
        }

        for ((dir, defaultBucket) in scanDirs) {
            try {
                if (!dir.exists() || !dir.canRead()) continue
                dir.walkTopDown().maxDepth(3).forEach { file ->
                    try {
                        if (!file.isFile || !file.canRead() || file.name.startsWith(".")) return@forEach
                        val size = file.length()
                        if (size <= 0L) return@forEach
                        val ext = file.extension.lowercase(Locale.US)
                        val lowerName = file.name.lowercase(Locale.US)
                        val itemType = when {
                            ext in videoExtensions -> MediaItemType.VIDEO
                            ext in audioOnlyExtensions -> MediaItemType.AUDIO
                            ext in rawExtensions -> MediaItemType.RAW_PHOTO
                            ext in stillExtensions -> MediaItemType.STILL_IMAGE
                            ext == "ograf" || lowerName.endsWith(".ograf.json") -> MediaItemType.OGRAF
                            ext == "lottie" -> MediaItemType.LOTTIE
                            ext == "json" && size <= 8L * 1024L * 1024L -> {
                                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
                                when {
                                    OgrafAndLottieEngine.isLottieJson(text) -> MediaItemType.LOTTIE
                                    OgrafAndLottieEngine.parseOgrafManifestJson(text, file.nameWithoutExtension) != null -> MediaItemType.OGRAF
                                    else -> return@forEach
                                }
                            }
                            else -> return@forEach
                        }
                        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                        if (!seenCanonicalPaths.add(canonical)) return@forEach
                        val dedupKey = "file:$canonical"
                        if (results.containsKey(dedupKey)) return@forEach
                        val bucket = file.parentFile?.name?.takeIf { it.isNotBlank() } ?: defaultBucket
                        results[dedupKey] = DeviceMediaEntry(
                            id = "fs_${canonical.hashCode().toUInt().toString(16)}",
                            displayName = file.name,
                            uriOrPath = file.absolutePath,
                            bucketName = bucket,
                            type = itemType,
                            sizeBytes = size,
                            width = 0,
                            height = 0,
                            durationMs = 0L
                        )
                    } catch (_: SecurityException) {
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: SecurityException) {
                // Permissions not granted yet — skip cleanly
            } catch (_: Throwable) {
            }
        }

        return results.values.toList()
    }

    @Suppress("DEPRECATION")
    internal fun queryMediaStoreCollection(
        ctx: Context,
        collectionUri: Uri,
        category: String,
        results: LinkedHashMap<String, DeviceMediaEntry>,
        seenCanonicalPaths: MutableSet<String>
    ) {
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATA)
            if (category == "video" || category == "image") {
                add(MediaStore.MediaColumns.WIDTH)
                add(MediaStore.MediaColumns.HEIGHT)
                add(MediaStore.MediaColumns.ORIENTATION)
            }
            if (category == "video" || category == "audio") {
                add(MediaStore.MediaColumns.DURATION)
            }
        }.toTypedArray()

        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        try {
            ctx.contentResolver.query(collectionUri, projection, null, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val bucketCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val widthCol = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val orientCol = cursor.getColumnIndex(MediaStore.MediaColumns.ORIENTATION)
                val durCol = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)

                var count = 0
                while (cursor.moveToNext() && count < 500) {
                    val id = if (idCol >= 0) cursor.getLong(idCol) else continue
                    val name = (if (nameCol >= 0) cursor.getString(nameCol) else null)
                        ?.takeIf { it.isNotBlank() } ?: "${category}_$id"
                    if (name.startsWith(".pending-", ignoreCase = true)) continue
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L
                    val bucket = (if (bucketCol >= 0) cursor.getString(bucketCol) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: category.replaceFirstChar { it.titlecase(Locale.US) }
                    val rawPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                    if (!rawPath.isNullOrBlank()) {
                        val canon = runCatching { File(rawPath).canonicalPath }.getOrDefault(rawPath)
                        seenCanonicalPaths.add(canon)
                    }

                    val rawW = if (widthCol >= 0) cursor.getInt(widthCol).coerceAtLeast(0) else 0
                    val rawH = if (heightCol >= 0) cursor.getInt(heightCol).coerceAtLeast(0) else 0
                    val orient = if (orientCol >= 0) cursor.getInt(orientCol) else 0
                    val swap = orient == 90 || orient == 270
                    val w = if (swap) rawH else rawW
                    val h = if (swap) rawW else rawH
                    val durMs = if (durCol >= 0) cursor.getLong(durCol).coerceAtLeast(0L) else 0L

                    val ext = extractExtension(name)
                    val type = when (category) {
                        "video" -> MediaItemType.VIDEO
                        "audio" -> MediaItemType.AUDIO
                        else -> if (ext in rawExtensions) MediaItemType.RAW_PHOTO else MediaItemType.STILL_IMAGE
                    }

                    val contentUriStr = ContentUris.withAppendedId(collectionUri, id).toString()
                    results[contentUriStr] = DeviceMediaEntry(
                        id = "${category}_$id",
                        displayName = name,
                        uriOrPath = contentUriStr,
                        bucketName = bucket,
                        type = type,
                        sizeBytes = size,
                        width = w,
                        height = h,
                        durationMs = durMs
                    )
                    count++
                }
            }
        } catch (_: SecurityException) {
            // Cleanly ignore missing READ_MEDIA_* permissions
        } catch (_: Throwable) {
        }
    }


    fun beginSceneCutAnalysis() {
        activeSceneCutBatchCount.incrementAndGet()
    }

    fun endSceneCutAnalysis() {
        if (activeSceneCutBatchCount.decrementAndGet() <= 0) {
            activeSceneCutBatchCount.set(0)
            SequentialVideoStreamDecoder.releaseStreamOwner("scenecut_")
        }
    }

    fun registerMediaPoolItems(items: Collection<MediaPoolItem>) {
        for (it in items) {
            if (it.id.isNotBlank()) {
                knownMediaItemsById[it.id] = it
            }
        }
    }

    // =========================================================================
    // 3. PUBLIC & INTERNAL MEMBER FORWARDERS / 機能別ファイルへの公開・内部委譲メソッド
    // =========================================================================

    fun resolveSubclipAndProxyTarget(
        item: MediaPoolItem,
        requestedFrameIndex: Long,
        preferProxy: Boolean = true,
        mediaPool: Collection<MediaPoolItem>? = null,
        proxyHandlingMode: ProxyHandlingMode = if (preferProxy) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.DISABLE_ALL_PROXIES,
        useOptimizedMedia: Boolean = false,
        context: Context? = null
    ): Triple<MediaPoolItem, String, Long> = resolveSubclipAndProxyTargetImpl(
        item = item,
        requestedFrameIndex = requestedFrameIndex,
        preferProxy = preferProxy,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        context = context
    )

    internal fun resolveContainerRepresentativeTarget(
        item: MediaPoolItem,
        requestedFrameIndex: Long,
        mediaPool: Collection<MediaPoolItem>?,
        timelines: Collection<TimelineModel>? = null,
        multicamAngleIndex: Int = 0
    ): Pair<MediaPoolItem, Long>? = resolveContainerPosterTarget(
        item = item,
        requestedFrameIndex = requestedFrameIndex,
        mediaPool = mediaPool,
        timelines = timelines,
        multicamAngleIndex = multicamAngleIndex,
        depth = 0
    )

    @JvmOverloads
    fun decodeFilmstripThumbnailOrNull(
        context: Context?,
        item: MediaPoolItem?,
        frameIndex: Long,
        width: Int,
        height: Int,
        scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_FULL_FRAME_WITH_CROP,
        mediaPool: Collection<MediaPoolItem>? = null,
        multicamAngleIndex: Int = 0,
        timelines: Collection<TimelineModel>? = null,
        proxyHandlingMode: ProxyHandlingMode = ResolveViewModelImpl.activeController?.uiState?.value?.activeProject?.settings?.proxyHandlingModeEnum
            ?: ProxyHandlingMode.PREFER_PROXIES,
        useOptimizedMedia: Boolean = true
    ): IntArray? = decodeFilmstripThumbnailOrNullImpl(
        context = context,
        item = item,
        frameIndex = frameIndex,
        width = width,
        height = height,
        scalingPreset = scalingPreset,
        mediaPool = mediaPool,
        multicamAngleIndex = multicamAngleIndex,
        timelines = timelines,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia
    )

    fun decodeFramePixels(
        context: Context?,
        item: MediaPoolItem?,
        frameIndex: Long,
        width: Int,
        height: Int,
        scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
        precision: DecodePrecision = DecodePrecision.FAST_SCRUB,
        preferProxy: Boolean = true,
        mediaPool: Collection<MediaPoolItem>? = null,
        proxyHandlingMode: ProxyHandlingMode = if (preferProxy) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.DISABLE_ALL_PROXIES,
        useOptimizedMedia: Boolean = false,
        streamOwnerKey: String? = null
    ): IntArray = decodeFramePixelsImpl(
        context = context,
        item = item,
        frameIndex = frameIndex,
        width = width,
        height = height,
        scalingPreset = scalingPreset,
        precision = precision,
        preferProxy = preferProxy,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        streamOwnerKey = streamOwnerKey
    )

    fun decodeAudioPcmChunk(
        context: Context?,
        item: MediaPoolItem?,
        sampleRateHz: Int = 400,
        maxDurationSec: Float = 30f,
        mediaPool: Collection<MediaPoolItem>? = null
    ): FloatArray = decodeAudioPcmChunkImpl(
        context = context,
        item = item,
        sampleRateHz = sampleRateHz,
        maxDurationSec = maxDurationSec,
        mediaPool = mediaPool
    )

    fun computeWaveformSyncOffsetFrames(
        context: Context?,
        videoItem: MediaPoolItem,
        audioItem: MediaPoolItem,
        fps: Double = videoItem.fps,
        mediaPool: Collection<MediaPoolItem>? = null
    ): Long = computeWaveformSyncOffsetFramesImpl(
        context = context,
        videoItem = videoItem,
        audioItem = audioItem,
        fps = fps,
        mediaPool = mediaPool
    )

    fun computeWaveformSyncOffsetFrames(
        context: Any?,
        referenceItem: MediaPoolItem,
        candidateItem: MediaPoolItem,
        fps: Double = referenceItem.fps,
        mediaPool: Collection<MediaPoolItem>? = null
    ): Long = computeWaveformSyncOffsetFrames(
        context = context as? Context,
        videoItem = referenceItem,
        audioItem = candidateItem,
        fps = fps,
        mediaPool = mediaPool
    )

    fun decodeStillNativeOrMaxPixels(
        context: Context?,
        item: MediaPoolItem,
        maxDimension: Int = 4096
    ): Triple<IntArray, Int, Int> = decodeStillNativeOrMaxPixelsImpl(
        context = context,
        item = item,
        maxDimension = maxDimension
    )

    @JvmOverloads
    fun decodeStillNativeAspectPixels(
        context: Context?,
        item: MediaPoolItem,
        maxDim: Int,
        mediaPool: Collection<MediaPoolItem>? = null,
        proxyHandlingMode: ProxyHandlingMode = ProxyHandlingMode.PREFER_PROXIES,
        useOptimizedMedia: Boolean = false
    ): Triple<IntArray, Int, Int>? = decodeStillNativeAspectPixelsImpl(
        context = context,
        item = item,
        maxDim = maxDim,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia
    )

    fun decodeBitmap(
        context: Context?,
        item: MediaPoolItem?,
        frameIndex: Long,
        width: Int,
        height: Int,
        scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
        precision: DecodePrecision = DecodePrecision.THUMBNAIL,
        preferProxy: Boolean = true,
        mediaPool: Collection<MediaPoolItem>? = null,
        proxyHandlingMode: ProxyHandlingMode = if (preferProxy) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.DISABLE_ALL_PROXIES,
        useOptimizedMedia: Boolean = false
    ): Bitmap = decodeBitmapImpl(
        context = context,
        item = item,
        frameIndex = frameIndex,
        width = width,
        height = height,
        scalingPreset = scalingPreset,
        precision = precision,
        preferProxy = preferProxy,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia
    )

    @Composable
    fun rememberMediaThumbnailBitmap(
        item: MediaPoolItem?,
        frameIndex: Long = 0L,
        width: Int = 160,
        height: Int = 90,
        preferProxy: Boolean = true,
        mediaPool: Collection<MediaPoolItem>? = null,
        proxyHandlingMode: ProxyHandlingMode = if (preferProxy) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.DISABLE_ALL_PROXIES,
        useOptimizedMedia: Boolean = false
    ): ImageBitmap = rememberMediaThumbnailBitmapImpl(
        item = item,
        frameIndex = frameIndex,
        width = width,
        height = height,
        preferProxy = preferProxy,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia
    )

    fun resolvePixelAspectRatioFactor(par: String?): Float =
        resolvePixelAspectRatioFactorImpl(par)

    internal fun transformAndScaleSourcePixels(
        srcPixels: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        preset: InputScalingPreset,
        item: MediaPoolItem? = null
    ): IntArray = transformAndScaleSourcePixelsImpl(
        srcPixels = srcPixels,
        srcW = srcW,
        srcH = srcH,
        dstW = dstW,
        dstH = dstH,
        preset = preset,
        item = item
    )

    fun computeSceneCutConfidenceScore(
        prevPixels: IntArray,
        curPixels: IntArray,
        width: Int,
        height: Int
    ): Float = computeSceneCutConfidenceScoreImpl(
        prevPixels = prevPixels,
        curPixels = curPixels,
        width = width,
        height = height
    )

    @JvmOverloads
    fun applyInputScalingToPixels(
        srcBitmap: Bitmap,
        dstW: Int,
        dstH: Int,
        preset: InputScalingPreset,
        item: MediaPoolItem? = null
    ): IntArray = applyInputScalingToPixelsImpl(
        srcBitmap = srcBitmap,
        dstW = dstW,
        dstH = dstH,
        preset = preset,
        item = item
    )

    fun clearFrameCaches() = clearFrameCachesImpl()

    fun trimForDeliverExport() = trimForDeliverExportImpl()

    fun releaseAll() = releaseAllImpl()

    @JvmOverloads
    fun decodeStillImagePixels(
        context: Context?,
        item: MediaPoolItem,
        dstW: Int,
        dstH: Int,
        scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT
    ): IntArray? = decodeStillImagePixelsImpl(
        context = context,
        item = item,
        dstW = dstW,
        dstH = dstH,
        scalingPreset = scalingPreset
    )

    internal fun openSeekableOrStagedPfd(
        ctx: Context?,
        uriStr: String
    ): ParcelFileDescriptor = openSeekableOrStagedPfdImpl(ctx, uriStr)
}
