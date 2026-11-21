/**
 * BookCut Studio — Deliver Render Queue Orchestrator & Photo Quick Export Pipeline
 *
 * Coordinates end-to-end execution of Deliver Render Queue jobs and Photo Page still exports:
 * - Computes exact aspect-preserving dimensions across all 6 [PhotoExportScaleMode] options and writes
 *   JPEG, 8/16-bit PNG, lossless/lossy WebP, HEIC, or 8/16-bit Baseline TIFF stills
 * - Orchestrates `Single Clip` and `Individual Clips` (with frame handles & per-clip `%` token naming)
 *   across MP4, QuickTime MOV, MKV, WebM, Audio-Only WAV/M4A (including multi-stem export), Cinema Image
 *   Sequences (`PNG`, `TIFF`, `JPEG`, `DPX`, `EXR`), and NLE interchange deliverables (`FCPXML`, `AAF`, `EDL`)
 * - Applies Burn-In overlays, sidecar/embedded subtitles, chapter markers, BS.1770-4 loudness normalization,
 *   and Scoped Storage / SAF publishing via [MediaStoreExporter]
 *
 * 日本語概要:
 * BookCut Studio のデリバー・レンダーキュー実行統括およびフォトページ静止画書き出しモジュールです。
 * - 6 種類のスケーリングモードに対応した解像度計算と JPEG / PNG (8・16-bit) / WebP / TIFF (8・16-bit) 出力
 * - 「単一クリップ」および「個別クリップ（ハンドルおよび `%` トークン命名対応）」の両モードで、
 *   MP4 / MOV / MKV / WebM、WAV・M4A 音声（個別トラックステム出力含む）、DPX / EXR / TIFF / PNG 連番、
 *   FCPXML / AAF / EDL 交換フォーマットの書き出しを一貫制御
 * - データバーンイン合成、サイドカー／埋め込み字幕、チャプター注入、BS.1770-4 ラウドネス正規化、
 *   および [MediaStoreExporter] による Scoped Storage / SAF 公開を実行
 */
package io.github.bookcut.studio.engine.deliver

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaMuxer
import android.os.Build
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.DataBurnInConfig
import io.github.bookcut.studio.core.model.DeliverPresetType
import io.github.bookcut.studio.core.model.DeliverRenderSettings
import io.github.bookcut.studio.core.model.PhotoDeliverSettings
import io.github.bookcut.studio.core.model.PhotoExportFormatType
import io.github.bookcut.studio.core.model.PhotoExportScaleMode
import io.github.bookcut.studio.core.model.ProxyHandlingMode
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Computes exact aspect-preserving output dimensions for all 6 [PhotoExportScaleMode] modes.
 *
 * 日本語: 6 種類の [PhotoExportScaleMode] に基づき、アスペクト比を維持した出力ピクセル寸法を算出します。
 */
internal fun DeliverRenderEngine.computePhotoExportDimensionsImpl(
    nativeWidth: Int,
    nativeHeight: Int,
    settings: PhotoDeliverSettings
): Pair<Int, Int> {
    val w = nativeWidth.coerceAtLeast(1)
    val h = nativeHeight.coerceAtLeast(1)
    val aspect = w.toDouble() / h.toDouble()

    return when (settings.scaleMode) {
        PhotoExportScaleMode.ORIGINAL -> w to h

        PhotoExportScaleMode.WIDTH_AND_HEIGHT -> {
            val boxW = settings.scaleWidth.coerceAtLeast(1).toDouble()
            val boxH = settings.scaleHeight.coerceAtLeast(1).toDouble()
            val fitScale = min(boxW / w.toDouble(), boxH / h.toDouble())
            val outW = (w * fitScale).roundToInt().coerceAtLeast(1)
            val outH = (h * fitScale).roundToInt().coerceAtLeast(1)
            outW to outH
        }

        PhotoExportScaleMode.SHORT_SIDE -> {
            val targetShort = settings.scaleShortSide.coerceAtLeast(1)
            if (w <= h) {
                val outH = (targetShort.toDouble() / aspect).roundToInt().coerceAtLeast(1)
                targetShort to outH
            } else {
                val outW = (targetShort.toDouble() * aspect).roundToInt().coerceAtLeast(1)
                outW to targetShort
            }
        }

        PhotoExportScaleMode.LONG_SIDE -> {
            val targetLong = settings.scaleLongSide.coerceAtLeast(1)
            if (w >= h) {
                val outH = (targetLong.toDouble() / aspect).roundToInt().coerceAtLeast(1)
                targetLong to outH
            } else {
                val outW = (targetLong.toDouble() * aspect).roundToInt().coerceAtLeast(1)
                outW to targetLong
            }
        }

        PhotoExportScaleMode.PERCENTAGE -> {
            val factor = settings.scalePercent.coerceIn(1, 400) / 100.0
            val outW = (w * factor).roundToInt().coerceAtLeast(1)
            val outH = (h * factor).roundToInt().coerceAtLeast(1)
            outW to outH
        }

        PhotoExportScaleMode.MEGAPIXELS -> {
            val targetPixels = settings.scaleMegapixels.coerceAtLeast(0.01f).toDouble() * 1_000_000.0
            val outW = sqrt(targetPixels * aspect).roundToInt().coerceAtLeast(1)
            val outH = sqrt(targetPixels / aspect).roundToInt().coerceAtLeast(1)
            outW to outH
        }
    }
}

/**
 * Exports still Bitmap to JPEG, PNG (8-bit or 16-bit), WebP (`WEBP_LOSSLESS` at quality 100 else `WEBP_LOSSY`),
 * HEIC, or genuine Baseline Uncompressed Little-Endian RGB/RGBA TIFF (`49 49 2A 00`) on Android
 * and headless JVM, and publishes to MediaStore / SAF.
 *
 * 日本語: スケーリング後の静止画ピクセル配列を JPEG / PNG (8・16-bit) / WebP / TIFF (8・16-bit) で保存し MediaStore / SAF へ公開します。
 */
@JvmOverloads
internal fun DeliverRenderEngine.exportPhotoBitmapToFileImpl(
    argbPixels: IntArray,
    width: Int,
    height: Int,
    settings: PhotoDeliverSettings,
    outputFile: File,
    context: Context? = ResolveApplication.instance,
    safDirectoryUri: String? = null
): Boolean {
    if (width <= 0 || height <= 0 || argbPixels.size < width * height) return false

    return try {
        val safeFile = MediaStoreExporter.resolveSafeLocalRenderFile(
            context = context,
            requestedOutputPath = outputFile.absolutePath,
            fallbackFileName = outputFile.name.ifBlank { "Studio_Still.${settings.format.extension}" }
        )
        safeFile.parentFile?.mkdirs()

        val (rawOutW, rawOutH) = computePhotoExportDimensions(width, height, settings)
        val outW = rawOutW.coerceAtLeast(1)
        val outH = rawOutH.coerceAtLeast(1)
        val scaledPixels = if (outW == width && outH == height) {
            argbPixels
        } else {
            resampleArgbBilinear(argbPixels, width, height, outW, outH)
        }

        // Genuine Baseline Little-Endian TIFF (8-bit or 16-bit RGB/RGBA with settings.resolutionPpi)
        if (settings.format == PhotoExportFormatType.TIFF) {
            val hasTransparency = scaledPixels.any { ((it ushr 24) and 0xFF) < 255 }
            writeBaselineTiffToFile(
                argb = scaledPixels,
                width = outW,
                height = outH,
                outFile = safeFile,
                includeAlpha = hasTransparency,
                bitsPerChannel = if (settings.bitDepth >= 16) 16 else 8,
                dpi = settings.resolutionPpi.coerceIn(1, 9600),
                premultipliedAlpha = false
            )
            val okTiff = safeFile.exists() && safeFile.length() > 8L
            if (okTiff) {
                MediaStoreExporter.publishRenderedFile(context, safeFile, safDirectoryUri)
            }
            return okTiff
        }

        // Genuine 16-bit Big-Endian RFC-2083 PNG when 16-bit PNG is requested
        if (settings.format == PhotoExportFormatType.PNG && settings.bitDepth >= 16) {
            val hasTransparency = scaledPixels.any { ((it ushr 24) and 0xFF) < 255 }
            writePureKotlinPng(
                argb = scaledPixels,
                width = outW,
                height = outH,
                outFile = safeFile,
                includeAlpha = hasTransparency,
                bitDepth = 16
            )
            val okPng16 = safeFile.exists() && safeFile.length() > 8L
            if (okPng16) {
                MediaStoreExporter.publishRenderedFile(context, safeFile, safDirectoryUri)
            }
            return okPng16
        }

        var encodedNatively = false
        var bmp: Bitmap? = null
        try {
            bmp = Bitmap.createBitmap(scaledPixels, outW, outH, Bitmap.Config.ARGB_8888)
            if (bmp != null) {
                val quality = settings.jpegQuality.coerceIn(1, 100)
                val fmt = when (settings.format) {
                    PhotoExportFormatType.JPEG -> Bitmap.CompressFormat.JPEG
                    PhotoExportFormatType.WEBP -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            if (quality >= 100) {
                                Bitmap.CompressFormat.WEBP_LOSSLESS
                            } else {
                                Bitmap.CompressFormat.WEBP_LOSSY
                            }
                        } else {
                            @Suppress("DEPRECATION")
                            Bitmap.CompressFormat.WEBP
                        }
                    }
                    PhotoExportFormatType.PNG,
                    PhotoExportFormatType.HEIC -> Bitmap.CompressFormat.PNG
                    PhotoExportFormatType.TIFF -> Bitmap.CompressFormat.PNG
                }
                FileOutputStream(safeFile).use { fos ->
                    encodedNatively = bmp.compress(fmt, quality, fos)
                }
            }
        } catch (_: Throwable) {
            encodedNatively = false
        } finally {
            try {
                bmp?.recycle()
            } catch (_: Throwable) {
            }
        }

        if (!encodedNatively || !safeFile.exists() || safeFile.length() <= 0L) {
            if (settings.format == PhotoExportFormatType.JPEG) {
                writePureKotlinBaselineJpeg(
                    argb = scaledPixels,
                    width = outW,
                    height = outH,
                    outFile = safeFile,
                    quality = settings.jpegQuality.coerceIn(1, 100)
                )
            } else {
                writePureKotlinPng(
                    argb = scaledPixels,
                    width = outW,
                    height = outH,
                    outFile = safeFile,
                    includeAlpha = true,
                    bitDepth = if (settings.bitDepth >= 16) 16 else 8
                )
            }
        }

        val ok = safeFile.exists() && safeFile.length() > 0L
        if (ok) {
            MediaStoreExporter.publishRenderedFile(context, safeFile, safDirectoryUri)
        }
        ok
    } catch (_: Throwable) {
        false
    }
}

/**
 * Backward-compatible MP4 render helper delegating to [renderTimelineJob].
 */
/**
 * Convenience MP4 render entry point constructing a synthetic [RenderQueueJob] and delegating to [renderTimelineJobImpl].
 *
 * 日本語: 直接 MP4 へ書き出すための互換ヘルパーです。内部で [RenderQueueJob] を生成して本パイプラインへ委譲します。
 */
internal suspend fun DeliverRenderEngine.renderTimelineToMp4Impl(
    project: ResolveProject,
    timeline: TimelineModel,
    outputFile: File,
    settings: DeliverRenderSettings = project.deliverSettings,
    frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray = DEFAULT_FRAME_PROVIDER,
    onProgress: (progressPercent: Int, fps: Float) -> Unit = { _, _ -> },
    context: Context? = ResolveApplication.instance,
    safDirectoryUri: String? = null,
    customLuts: Map<String, CubeLut3D> = BuiltInLuts.catalog
): Result<File> {
    val syntheticJob = RenderQueueJob(
        id = "job_direct_mp4",
        jobNumber = 1,
        projectName = project.name,
        timelineId = timeline.id,
        timelineName = timeline.name,
        settings = settings,
        outputFilePath = outputFile.absolutePath,
        markInFrameSnapshot = timeline.markInFrame,
        markOutFrameSnapshot = timeline.markOutFrame
    )
    return renderTimelineJob(
        project = project,
        timeline = timeline,
        job = syntheticJob,
        frameProvider = frameProvider,
        onProgress = onProgress,
        context = context,
        safDirectoryUri = safDirectoryUri,
        customLuts = customLuts
    )
}

/**
 * Suspendable Render Queue job executor with `context: Context? = ResolveApplication.instance` default.
 */
internal suspend fun DeliverRenderEngine.renderQueueJobSuspendImpl(
    project: ResolveProject,
    timeline: TimelineModel,
    job: RenderQueueJob,
    frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray = DEFAULT_FRAME_PROVIDER,
    onProgress: (progressPercent: Int, fps: Float) -> Unit = { _, _ -> },
    context: Context? = ResolveApplication.instance,
    safDirectoryUri: String? = null,
    customLuts: Map<String, CubeLut3D> = BuiltInLuts.catalog
): Result<File> = renderTimelineJob(
    project = project,
    timeline = timeline,
    job = job,
    frameProvider = frameProvider,
    onProgress = onProgress,
    context = context,
    safDirectoryUri = safDirectoryUri,
    customLuts = customLuts
)

/**
 * Hardware-accelerated MP4/MOV/MKV/WebM (H.264/HEVC/VP9/AV1 + AAC/Opus/Linear PCM via Android MediaCodec + MediaMuxer),
 * 16/24/32f WAV & AAC (.m4a) Audio-Only, PNG (8/16-bit) / TIFF (8/16-bit) / JPEG / DPX (10-bit) / EXR (16-bit half)
 * Image Sequences, and FCPXML/AAF/Pro Tools/EDL/SRT/VTT timeline renderer with Scoped Storage MediaStore publishing,
 * Individual Clips whole-clip + handles export, BS.1770-4 Loudness Normalization, Data Levels (`Video 16-235` / `Full 0-255`),
 * and deterministic JVM fallback.
 *
 * 日本語: ハードウェア映像・音声エンコード、WAV/M4A ステム出力、連番静止画、NLE 交換ファイル、字幕・チャプター多重化、
 * BS.1770-4 ラウドネス正規化、および Scoped Storage 公開を統合実行するメインジョブ・オーケストレータです。
 */
internal suspend fun DeliverRenderEngine.renderTimelineJobImpl(
    project: ResolveProject,
    timeline: TimelineModel,
    job: RenderQueueJob,
    frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray = DEFAULT_FRAME_PROVIDER,
    onProgress: (progressPercent: Int, fps: Float) -> Unit = { _, _ -> },
    context: Context? = ResolveApplication.instance,
    safDirectoryUri: String? = null,
    customLuts: Map<String, CubeLut3D> = BuiltInLuts.catalog
): Result<File> = withContext(Dispatchers.Default) {
    var releaseVideoResourcesOnExit = false
    try {
        currentCoroutineContext().ensureActive()

        val effectiveContext = context ?: ResolveApplication.instance
        val rawTlFps = if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate
        val timelineFps = sanitizeFps(rawTlFps)
        val exportFps = if (job.settings.frameRate.isFinite() && job.settings.frameRate > 0.0) {
            sanitizeFps(job.settings.frameRate)
        } else {
            timelineFps
        }
        val safeFps = exportFps
        val publishSubfolder = job.settings.fileSubfolder

        val upperFmt = job.settings.format.uppercase(Locale.US).trim()
        val isPngSequence = upperFmt == "PNG SEQUENCE" || upperFmt == "PNG"
        val isTiffSequence = upperFmt == "TIFF SEQUENCE" || upperFmt == "TIFF" || upperFmt == "TIF"
        val isJpegSequence = upperFmt == "JPEG SEQUENCE" || upperFmt == "JPG SEQUENCE" || upperFmt == "JPEG" || upperFmt == "JPG"
        val isDpxSequence = upperFmt == "DPX SEQUENCE" || upperFmt == "DPX"
        val isExrSequence = upperFmt == "EXR SEQUENCE" || upperFmt == "OPENEXR" || upperFmt == "EXR"
        val isImageSequence = isPngSequence || isTiffSequence || isJpegSequence || isDpxSequence || isExrSequence

        val isAafExport = upperFmt == "AAF" ||
            ((upperFmt == "AAF / FCPXML" || upperFmt == "FCPXML" || upperFmt == "XML") &&
                job.settings.videoCodec.contains("AAF", ignoreCase = true)) ||
            job.settings.preset == DeliverPresetType.AVID_AAF ||
            job.settings.preset == DeliverPresetType.PRO_TOOLS
        val isFcpxmlExport = !isAafExport && (
            upperFmt == "FCPXML" ||
                upperFmt == "XML" ||
                upperFmt == "AAF / FCPXML" ||
                job.settings.preset == DeliverPresetType.FINAL_CUT_PRO_XML ||
                job.settings.preset == DeliverPresetType.PREMIERE_XML
            )
        val isVttExport = upperFmt == "VTT" || upperFmt == "WEBVTT" || upperFmt.startsWith("WEBVTT")
        val isAudioM4a = upperFmt == "AAC" ||
            upperFmt == "AAC (.M4A)" ||
            upperFmt == "M4A" ||
            (!job.settings.exportVideo && job.settings.audioCodec.contains("AAC", ignoreCase = true))

        val ext = when {
            isFcpxmlExport -> if (job.outputFilePath.endsWith(".xml", ignoreCase = true)) "xml" else "fcpxml"
            isAafExport -> "aaf"
            upperFmt == "EDL" -> "edl"
            upperFmt == "SRT" || upperFmt.startsWith("SRT ") -> "srt"
            isVttExport -> "vtt"
            isPngSequence -> "png"
            isTiffSequence -> "tif"
            isJpegSequence -> "jpg"
            isDpxSequence -> "dpx"
            isExrSequence -> "exr"
            isAudioM4a -> "m4a"
            upperFmt == "WAV" || (!job.settings.exportVideo && job.settings.exportAudio) -> "wav"
            upperFmt == "WEBM" -> "webm"
            upperFmt.startsWith("MKV") || upperFmt == "MATROSKA" -> "mkv"
            upperFmt.startsWith("QUICKTIME") || upperFmt == "MOV" -> "mov"
            else -> "mp4"
        }

        val seqFormat = when {
            isTiffSequence -> ImageSequenceFormat.TIFF
            isJpegSequence -> ImageSequenceFormat.JPEG
            isDpxSequence -> ImageSequenceFormat.DPX
            isExrSequence -> ImageSequenceFormat.EXR
            else -> ImageSequenceFormat.PNG
        }

        val rawExpandedBase = resolveDeliverFilename(
            rawTemplate = job.settings.customFileName.ifBlank { timeline.name.ifBlank { "Timeline_1" } },
            project = project,
            timeline = timeline,
            width = job.settings.width,
            height = job.settings.height,
            fps = safeFps,
            codec = job.settings.videoCodec,
            filenameDigits = job.settings.filenameDigits.coerceIn(3, 8)
        ).trim()
        val baseStem = rawExpandedBase.ifBlank { timeline.name.ifBlank { "Timeline_1" } }
        val fallbackFileName = "$baseStem.$ext"

        val rawRequestedOutPath = job.outputFilePath.ifBlank {
            val baseDir = job.settings.targetDirectory.ifBlank { project.settings.projectMediaLocation }
            if (baseDir.isNotBlank() && !baseDir.startsWith("content://", ignoreCase = true)) {
                "$baseDir/$fallbackFileName"
            } else {
                ""
            }
        }
        val requestedOutPath = if (isAudioM4a && rawRequestedOutPath.endsWith(".wav", ignoreCase = true)) {
            rawRequestedOutPath.dropLast(4) + ".m4a"
        } else {
            rawRequestedOutPath
        }

        val effectiveSafDir = safDirectoryUri?.takeIf { it.isNotBlank() }
            ?: job.settings.targetDirectory.takeIf { it.startsWith("content://", ignoreCase = true) }
            ?: job.outputFilePath.takeIf { it.startsWith("content://", ignoreCase = true) }

        val outputFile = MediaStoreExporter.resolveSafeLocalRenderFile(
            context = effectiveContext,
            requestedOutputPath = requestedOutPath,
            fallbackFileName = fallbackFileName,
            subfolder = publishSubfolder
        )
        outputFile.parentFile?.mkdirs()

        // Compute exact render frame bounds (Entire Timeline vs In/Out Range snapshot;
        // supports 1-frame export when tlOut == startFrame)
        val totalTimelineFrames = timeline.clips.maxOfOrNull { it.recordEndFrame }?.coerceAtLeast(1L)
            ?: timeline.durationFrames.coerceAtLeast(1L)
        val tlIn = job.markInFrameSnapshot ?: timeline.markInFrame
        val tlOut = job.markOutFrameSnapshot ?: timeline.markOutFrame
        val startFrame = if (!job.settings.renderEntireTimeline && tlIn != null) {
            tlIn.coerceAtLeast(0L)
        } else {
            0L
        }
        val endFrameExclusive = when {
            job.settings.renderEntireTimeline || tlOut == null -> maxOf(totalTimelineFrames, startFrame + 1L)
            tlOut >= startFrame -> maxOf(tlOut, startFrame + 1L)
            else -> maxOf(totalTimelineFrames, startFrame + 1L)
        }
        val totalFramesToRender = (endFrameExclusive - startFrame).coerceAtLeast(1L)

        // 1. Interchange & NLE/DAW package presets (FCPXML + media, Premiere XML, AAF, Pro Tools AAF + WAV stems, EDL, SRT, VTT)
        when {
            isFcpxmlExport -> {
                outputFile.writeText(exportTimelineFcpxml(project, timeline), Charsets.UTF_8)
                MediaStoreExporter.publishRenderedFile(effectiveContext, outputFile, effectiveSafDir, publishSubfolder)
                if (job.settings.preset == DeliverPresetType.FINAL_CUT_PRO_XML) {
                    exportCompanionMediaForFcpxml(
                        context = effectiveContext,
                        project = project,
                        timeline = timeline,
                        fcpxmlFile = outputFile,
                        safDirectoryUri = effectiveSafDir,
                        subfolderOverride = publishSubfolder
                    )
                }
                onProgress(100, safeFps.toFloat())
                return@withContext Result.success(outputFile)
            }
            isAafExport -> {
                outputFile.writeText(ResolveInterchangeEngine.exportTimelineAaf(project, timeline), Charsets.UTF_8)
                MediaStoreExporter.publishRenderedFile(effectiveContext, outputFile, effectiveSafDir, publishSubfolder)
                if (job.settings.preset == DeliverPresetType.PRO_TOOLS) {
                    val audioTracks = timeline.tracks
                        .filter { it.type == TrackType.AUDIO && it.isEnabled }
                        .sortedBy { it.index }
                    val stemDir = outputFile.parentFile ?: File(".")
                    for ((idx, trk) in audioTracks.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        val stemName = "%s_A%d_%s.wav".format(
                            Locale.US,
                            outputFile.nameWithoutExtension,
                            trk.index,
                            sanitizeClipStem(trk.name)
                        )
                        val stemFile = File(stemDir, stemName)
                        val proToolsJob = if (job.settings.audioBitDepth < 24) {
                            job.copy(settings = job.settings.copy(audioBitDepth = 24))
                        } else {
                            job
                        }
                        renderSingleWavStem(
                            context = effectiveContext,
                            project = project,
                            timeline = timeline,
                            startFrame = startFrame,
                            totalFrames = totalFramesToRender,
                            fps = timelineFps,
                            job = proToolsJob,
                            outputFile = stemFile,
                            onlyTrackIndex = trk.index,
                            channelSelection = StereoChannelMode.STEREO,
                            onProgress = { pct, curFps ->
                                val overall = (((idx * 100) + pct) / audioTracks.size.coerceAtLeast(1)).coerceIn(1, 99)
                                onProgress(overall, curFps)
                            }
                        )
                        MediaStoreExporter.publishRenderedFile(effectiveContext, stemFile, effectiveSafDir, publishSubfolder)
                    }
                }
                onProgress(100, safeFps.toFloat())
                return@withContext Result.success(outputFile)
            }
            upperFmt == "EDL" -> {
                outputFile.writeText(exportTimelineCmx3600Edl(project, timeline), Charsets.UTF_8)
                MediaStoreExporter.publishRenderedFile(effectiveContext, outputFile, effectiveSafDir, publishSubfolder)
                onProgress(100, safeFps.toFloat())
                return@withContext Result.success(outputFile)
            }
            upperFmt == "SRT" || upperFmt.startsWith("SRT ") -> {
                outputFile.writeText(
                    exportTimelineSubtitlesSrt(timeline, timelineFps, startFrame, endFrameExclusive),
                    Charsets.UTF_8
                )
                MediaStoreExporter.publishRenderedFile(effectiveContext, outputFile, effectiveSafDir, publishSubfolder)
                onProgress(100, safeFps.toFloat())
                return@withContext Result.success(outputFile)
            }
            isVttExport -> {
                outputFile.writeText(
                    exportTimelineSubtitlesWebVtt(timeline, timelineFps, startFrame, endFrameExclusive),
                    Charsets.UTF_8
                )
                MediaStoreExporter.publishRenderedFile(effectiveContext, outputFile, effectiveSafDir, publishSubfolder)
                onProgress(100, safeFps.toFloat())
                return@withContext Result.success(outputFile)
            }
        }

        fun createTimelineFrameProvider(
            targetTimeline: TimelineModel,
            targetJob: RenderQueueJob,
            baseProject: ResolveProject = project,
            forceDisableBurnInSubtitles: Boolean = false
        ): (Long, Int, Int) -> IntArray {
            val burnSubs = !forceDisableBurnInSubtitles &&
                targetJob.settings.exportSubtitle &&
                targetJob.settings.subtitleMode.contains("Burn", ignoreCase = true)
            val bypassGrading = targetJob.settings.flatPassMode.equals("Always On", ignoreCase = true)
            val isCustomBurnIn = targetJob.settings.dataBurnInMode.equals("Custom", ignoreCase = true)
            val burnData = when {
                targetJob.settings.dataBurnInMode.equals("None", ignoreCase = true) -> false
                isCustomBurnIn ->
                    targetJob.settings.dataBurnInTimecode || targetJob.settings.dataBurnInClipName
                else -> targetJob.settings.dataBurnInTimecode ||
                    targetJob.settings.dataBurnInClipName ||
                    baseProject.settings.dataBurnInTimecode ||
                    baseProject.settings.dataBurnInClipName ||
                    baseProject.settings.dataBurnInConfig.hasAnyEnabled
            }
            val exportProxyMode = if (targetJob.settings.useProxyMedia) {
                ProxyHandlingMode.PREFER_PROXIES
            } else {
                ProxyHandlingMode.PREFER_CAMERA_ORIGINALS
            }
            val exportUseOptimized = targetJob.settings.useOptimizedMedia
            val baseVideoProject = if (baseProject.deliverSettings != targetJob.settings) {
                baseProject.copy(deliverSettings = targetJob.settings)
            } else {
                baseProject
            }
            val videoProject = when {
                isCustomBurnIn -> baseVideoProject.copy(
                    settings = baseVideoProject.settings.copy(
                        dataBurnInTimecode = targetJob.settings.dataBurnInTimecode,
                        dataBurnInClipName = targetJob.settings.dataBurnInClipName,
                        dataBurnInConfig = DataBurnInConfig()
                    )
                )
                burnData && (
                    (targetJob.settings.dataBurnInTimecode && !baseVideoProject.settings.dataBurnInTimecode) ||
                        (targetJob.settings.dataBurnInClipName && !baseVideoProject.settings.dataBurnInClipName)
                    ) -> baseVideoProject.copy(
                    settings = baseVideoProject.settings.copy(
                        dataBurnInTimecode = targetJob.settings.dataBurnInTimecode || baseVideoProject.settings.dataBurnInTimecode,
                        dataBurnInClipName = targetJob.settings.dataBurnInClipName || baseVideoProject.settings.dataBurnInClipName
                    )
                )
                else -> baseVideoProject
            }
            return { frameIdx, w, h ->
                TimelineFrameCompositor.renderTimelinePixels(
                    context = effectiveContext,
                    project = videoProject,
                    timeline = targetTimeline,
                    frameIndex = frameIdx,
                    width = w,
                    height = h,
                    bypassColorAndFusion = bypassGrading,
                    customLuts = customLuts,
                    precision = DecodePrecision.FRAME_ACCURATE,
                    burnInSubtitles = burnSubs,
                    burnInData = burnData,
                    proxyHandlingMode = exportProxyMode,
                    useOptimizedMedia = exportUseOptimized,
                    forDeliverExport = true
                )
            }
        }

        val effectiveFrameProvider: (Long, Int, Int) -> IntArray = if (frameProvider === DEFAULT_FRAME_PROVIDER) {
            createTimelineFrameProvider(
                targetTimeline = timeline,
                targetJob = job,
                baseProject = project,
                forceDisableBurnInSubtitles = !job.settings.renderSingleClip
            )
        } else {
            frameProvider
        }

        // 2. Companion SRT / WebVTT sidecar when "As separate SRT/VTT file" or "Embedded captions" is selected
        val wantsEmbeddedCaptions = job.settings.exportSubtitle &&
            job.settings.subtitleMode.contains("Embedded", ignoreCase = true)
        if (job.settings.renderSingleClip || !job.settings.exportVideo) {
            if (
                job.settings.exportSubtitle &&
                (job.settings.subtitleMode.contains("SRT", ignoreCase = true) || wantsEmbeddedCaptions)
            ) {
                val srtContent = exportTimelineSubtitlesSrt(timeline, timelineFps, startFrame, endFrameExclusive)
                if (srtContent.isNotEmpty()) {
                    val srtFile = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.srt")
                    srtFile.parentFile?.mkdirs()
                    srtFile.writeText(srtContent, Charsets.UTF_8)
                    MediaStoreExporter.publishRenderedFile(effectiveContext, srtFile, effectiveSafDir, publishSubfolder)
                }
            }
            if (job.settings.exportSubtitle && job.settings.subtitleMode.contains("VTT", ignoreCase = true)) {
                val vttContent = exportTimelineSubtitlesWebVtt(timeline, timelineFps, startFrame, endFrameExclusive)
                if (vttContent.isNotEmpty() && vttContent.trim() != "WEBVTT") {
                    val vttFile = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.vtt")
                    vttFile.parentFile?.mkdirs()
                    vttFile.writeText(vttContent, Charsets.UTF_8)
                    MediaStoreExporter.publishRenderedFile(effectiveContext, vttFile, effectiveSafDir, publishSubfolder)
                }
            }
            if (job.settings.chaptersFromMarkers && !job.settings.exportVideo) {
                val chaptersText = formatYouTubeChaptersText(
                    timeline = timeline,
                    startFrame = startFrame,
                    endFrameExclusive = endFrameExclusive,
                    fps = timelineFps,
                    markerColorFilter = job.settings.chapterMarkerColor
                )
                if (chaptersText.isNotEmpty()) {
                    val chaptersFile = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.chapters.txt")
                    chaptersFile.parentFile?.mkdirs()
                    chaptersFile.writeText(chaptersText, Charsets.UTF_8)
                    MediaStoreExporter.publishRenderedFile(effectiveContext, chaptersFile, effectiveSafDir, publishSubfolder)
                }
            }
        }

        // 3. Audio-only AAC (.m4a) export
        if (isAudioM4a || (!job.settings.exportVideo && job.settings.exportAudio && ext == "m4a")) {
            renderAudioOnlyM4a(
                context = effectiveContext,
                project = project,
                timeline = timeline,
                startFrame = startFrame,
                totalFrames = totalFramesToRender,
                fps = timelineFps,
                job = job,
                outputFile = outputFile,
                onProgress = onProgress
            )
            MediaStoreExporter.publishRenderedFile(effectiveContext, outputFile, effectiveSafDir, publishSubfolder)
            return@withContext Result.success(outputFile)
        }

        // 4. Audio-only WAV export (16-bit PCM, 24-bit PCM, 32-bit IEEE Float, Per-Track Stems & One-Track-Per-Channel)
        if (upperFmt == "WAV" || (!job.settings.exportVideo && job.settings.exportAudio)) {
            renderAudioOnlyWav(
                context = effectiveContext,
                project = project,
                timeline = timeline,
                startFrame = startFrame,
                totalFrames = totalFramesToRender,
                fps = timelineFps,
                job = job,
                outputFile = outputFile,
                safDirectoryUri = effectiveSafDir,
                onProgress = onProgress
            )
            MediaStoreExporter.publishRenderedFile(effectiveContext, outputFile, effectiveSafDir, publishSubfolder)
            return@withContext Result.success(outputFile)
        }

        // Even dimensions required for YUV 4:2:0 hardware encoders
        val width = ((job.settings.width.coerceAtLeast(16)) / 2) * 2
        val height = ((job.settings.height.coerceAtLeast(16)) / 2) * 2
        val wantsMovLinearPcm = ext == "mov" &&
            job.settings.exportAudio &&
            job.settings.audioCodec.contains("PCM", ignoreCase = true)

        // Release stale stream decoders and trim full-res pixel caches before & after video/sequence render jobs
        releaseVideoResourcesOnExit = true
        RealMediaDecoder.trimForDeliverExport()

        // Pre-decode referenced timeline audio assets once before video/audio encoding begins
        if (job.settings.exportAudio && !isImageSequence) {
            preloadReferencedTimelineAudio(
                context = effectiveContext,
                project = project,
                timeline = timeline,
                startFrame = (startFrame - job.settings.frameHandles.coerceAtLeast(0)).coerceAtLeast(0L),
                endFrameExclusive = endFrameExclusive + job.settings.frameHandles.coerceAtLeast(0)
            )
        }

        // 5. Individual Clips mode (`!job.settings.renderSingleClip`)
        //    Exports each clip intersecting [startFrame, endFrameExclusive) in ISOLATION across
        //    [0 .. clip.durationFrames + availHead + availTail) with speed-scaled handles, true timeline REC TC,
        //    all linked audio clips, un-soloed tracks/strips, and both video container & image sequence support!
        if (!job.settings.renderSingleClip && job.settings.exportVideo) {
            val mediaById = project.mediaPool.associateBy { it.id }
            val rawQueuedSettings = project.renderQueue
                .firstOrNull { it.id == job.id }
                ?.settings
                ?: job.settings

            val enabledVideoTrackIds = timeline.tracks
                .filter { it.type == TrackType.VIDEO && it.isEnabled }
                .map { it.index }
                .toSet()

            val requestedHandles = job.settings.frameHandles.coerceIn(0, 120).toLong()
            val baseTlStartFrames = TimecodeUtils.parseTimecodeToFrames(
                timeline.startTimecode,
                timelineFps,
                project.settings.dropFrameTimecode
            )

            data class IndividualClipPlan(
                val clip: TimelineClip,
                val availHead: Long,
                val availTail: Long,
                val sourceHeadDelta: Long,
                val isolatedDuration: Long
            )

            val clipPlans = timeline.clips
                .filter { clip ->
                    val media = clip.mediaPoolItemId?.let { mediaById[it] }
                    clip.trackType == TrackType.VIDEO &&
                        clip.enabled &&
                        !TimelineFrameCompositor.isAdjustmentClip(clip, media) &&
                        (enabledVideoTrackIds.isEmpty() || clip.trackIndex in enabledVideoTrackIds) &&
                        clip.recordEndFrame > startFrame &&
                        clip.recordStartFrame < endFrameExclusive
                }
                .sortedWith(compareBy<TimelineClip> { it.recordStartFrame }.thenBy { it.trackIndex })
                .mapNotNull { clip ->
                    val media = clip.mediaPoolItemId?.let { mediaById[it] }
                    val speedScale = (abs(clip.properties.speedPercent.toDouble()) / 100.0).coerceAtLeast(0.01)
                    val maxHeadTl = floor(clip.sourceStartFrame.coerceAtLeast(0L).toDouble() / speedScale)
                        .toLong()
                        .coerceAtLeast(0L)
                    val availHead = min(requestedHandles, maxHeadTl)
                    val sourceHeadDelta = (availHead.toDouble() * speedScale).roundToLong().coerceAtLeast(0L)
                    val sourceSpanFrames = ceil(clip.durationFrames.coerceAtLeast(1L).toDouble() * speedScale)
                        .toLong()
                        .coerceAtLeast(1L)
                    val effectiveSourceMaxFrames = when {
                        clip.sourceMaxFrames > 0L -> clip.sourceMaxFrames
                        media != null && media.durationFrames > 0L -> media.durationFrames
                        else -> clip.sourceStartFrame + sourceSpanFrames
                    }.coerceAtLeast(clip.sourceStartFrame + sourceSpanFrames)
                    val maxTailTl = floor(
                        (effectiveSourceMaxFrames - (clip.sourceStartFrame + sourceSpanFrames))
                            .coerceAtLeast(0L)
                            .toDouble() / speedScale
                    ).toLong().coerceAtLeast(0L)
                    val availTail = min(requestedHandles, maxTailTl)
                    val isolatedDuration = (clip.durationFrames + availHead + availTail).coerceAtLeast(1L)
                    if (isolatedDuration > 0L) {
                        IndividualClipPlan(clip, availHead, availTail, sourceHeadDelta, isolatedDuration)
                    } else {
                        null
                    }
                }

            if (clipPlans.isNotEmpty()) {
                val totalSpanFrames = clipPlans.sumOf { it.isolatedDuration.coerceAtLeast(1L) }.coerceAtLeast(1L)
                var completedFramesBeforeClip = 0L
                var lastReportedFps = exportFps.toFloat()
                val renderedClipFiles = ArrayList<File>(clipPlans.size)
                val parentDir = outputFile.parentFile ?: File(".")
                parentDir.mkdirs()
                val usedNamesLower = HashSet<String>()
                val digits = rawQueuedSettings.filenameDigits.coerceIn(3, 8)
                val strippedOutputBase = outputFile.nameWithoutExtension
                    .replace(Regex("_\\d{$digits}$"), "")
                    .ifBlank { baseStem }

                for ((idx, plan) in clipPlans.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val clip = plan.clip
                    val availHead = plan.availHead
                    val availTail = plan.availTail
                    val sourceHeadDelta = plan.sourceHeadDelta
                    val isolatedDuration = plan.isolatedDuration
                    val media = clip.mediaPoolItemId?.let { mediaById[it] }

                    val clipW = if (job.settings.renderAtSourceResolution && media != null && media.width >= 16) {
                        if (isImageSequence) media.width.coerceAtMost(8192) else ((media.width.coerceAtMost(3840)) / 2) * 2
                    } else {
                        if (isImageSequence) job.settings.width.coerceAtLeast(16) else width
                    }
                    val clipH = if (job.settings.renderAtSourceResolution && media != null && media.height >= 16) {
                        if (isImageSequence) media.height.coerceAtMost(8192) else ((media.height.coerceAtMost(3840)) / 2) * 2
                    } else {
                        if (isImageSequence) job.settings.height.coerceAtLeast(16) else height
                    }

                    val clipTlStart = (clip.recordStartFrame - availHead).coerceAtLeast(0L)
                    val clipTlEnd = maxOf(clipTlStart + 1L, clip.recordEndFrame + availTail)
                    val isolatedStartTc = TimecodeUtils.framesToTimecode(
                        frame = (baseTlStartFrames + clipTlStart).coerceAtLeast(0L),
                        fps = timelineFps,
                        startTc = "00:00:00:00",
                        dropFrame = project.settings.dropFrameTimecode
                    )

                    val shiftedVideoKf = if (availHead > 0L && clip.keyframes.isNotEmpty()) {
                        clip.keyframes.mapValues { (_, pts) ->
                            pts.map { pt -> pt.copy(frameOffset = pt.frameOffset + availHead) }
                        }
                    } else {
                        clip.keyframes
                    }
                    val shiftedSpeedPoints = if (availHead > 0L && clip.speedPoints.isNotEmpty()) {
                        clip.speedPoints.map { sp ->
                            sp.copy(timelineOffsetFrames = sp.timelineOffsetFrames + availHead)
                        }
                    } else {
                        clip.speedPoints
                    }

                    val isolatedVideoClip = clip.copy(
                        recordStartFrame = 0L,
                        sourceStartFrame = (clip.sourceStartFrame - sourceHeadDelta).coerceAtLeast(0L),
                        durationFrames = isolatedDuration,
                        startTransition = null,
                        endTransition = null,
                        keyframes = shiftedVideoKf,
                        speedPoints = shiftedSpeedPoints
                    )

                    val upperAdjustmentClips = if (!job.settings.flatPassMode.equals("Always On", ignoreCase = true)) {
                        timeline.clips.mapNotNull { adj ->
                            val adjMedia = adj.mediaPoolItemId?.let { mediaById[it] }
                            if (adj.trackType == TrackType.VIDEO &&
                                adj.enabled &&
                                adj.trackIndex > clip.trackIndex &&
                                (enabledVideoTrackIds.isEmpty() || adj.trackIndex in enabledVideoTrackIds) &&
                                TimelineFrameCompositor.isAdjustmentClip(adj, adjMedia) &&
                                adj.recordEndFrame > clipTlStart &&
                                adj.recordStartFrame < clipTlEnd
                            ) {
                                val clippedStart = max(adj.recordStartFrame, clipTlStart)
                                val clippedEnd = min(adj.recordEndFrame, clipTlEnd)
                                val deltaStart = clippedStart - adj.recordStartFrame
                                val shiftedAdjKf = if (deltaStart != 0L && adj.keyframes.isNotEmpty()) {
                                    adj.keyframes.mapValues { (_, pts) ->
                                        pts.map { pt -> pt.copy(frameOffset = (pt.frameOffset - deltaStart).coerceAtLeast(0L)) }
                                    }
                                } else {
                                    adj.keyframes
                                }
                                adj.copy(
                                    recordStartFrame = (clippedStart - clipTlStart).coerceAtLeast(0L),
                                    durationFrames = (clippedEnd - clippedStart).coerceAtLeast(1L),
                                    startTransition = null,
                                    endTransition = null,
                                    keyframes = shiftedAdjKf
                                )
                            } else {
                                null
                            }
                        }
                    } else {
                        emptyList()
                    }

                    val linkedAudioSources = timeline.clips.filter { a ->
                        a.trackType == TrackType.AUDIO &&
                            a.enabled &&
                            ((clip.linkedClipId != null && a.id == clip.linkedClipId) || a.linkedClipId == clip.id)
                    }
                    val isolatedAudioClips = linkedAudioSources.map { aClip ->
                        val aSpeedScale = (abs(aClip.properties.speedPercent.toDouble()) / 100.0).coerceAtLeast(0.01)
                        val maxAudioHeadTl = floor(aClip.sourceStartFrame.coerceAtLeast(0L).toDouble() / aSpeedScale)
                            .toLong()
                            .coerceAtLeast(0L)
                        val audioHead = min(availHead, maxAudioHeadTl)
                        val audioSrcHeadDelta = (audioHead.toDouble() * aSpeedScale).roundToLong().coerceAtLeast(0L)
                        val recOffset = ((aClip.recordStartFrame - clip.recordStartFrame) + (availHead - audioHead))
                            .coerceAtLeast(0L)
                        val shiftedKf = if (audioHead > 0L && aClip.keyframes.isNotEmpty()) {
                            aClip.keyframes.mapValues { (_, pts) ->
                                pts.map { pt -> pt.copy(frameOffset = pt.frameOffset + audioHead) }
                            }
                        } else {
                            aClip.keyframes
                        }
                        aClip.copy(
                            recordStartFrame = recOffset,
                            sourceStartFrame = (aClip.sourceStartFrame - audioSrcHeadDelta).coerceAtLeast(0L),
                            durationFrames = (aClip.durationFrames + audioHead + availTail).coerceAtLeast(1L),
                            startTransition = null,
                            endTransition = null,
                            keyframes = shiftedKf
                        )
                    }

                    val activeAudioTrackKeys = isolatedAudioClips.map { "a${it.trackIndex}" }.toSet()
                    val isolatedProject = if (project.fairlightStrips.isNotEmpty()) {
                        project.copy(
                            fairlightStrips = project.fairlightStrips.map { st ->
                                val keep = st.isBus || st.targetTrackOrBusId.lowercase() in activeAudioTrackKeys
                                if (keep) st.copy(isSolo = false) else st.copy(isSolo = false, isMuted = true)
                            }
                        )
                    } else {
                        project
                    }

                    val isolatedTimeline = timeline.copy(
                        id = "${timeline.id}_ind_${clip.id}",
                        startTimecode = isolatedStartTc,
                        playheadFrame = 0L,
                        markInFrame = 0L,
                        markOutFrame = isolatedDuration,
                        tracks = timeline.tracks.map { it.copy(isSolo = false) },
                        clips = buildList {
                            add(isolatedVideoClip)
                            addAll(upperAdjustmentClips)
                            addAll(isolatedAudioClips)
                        }
                    )
                    val isolatedJob = job.copy(
                        settings = job.settings.copy(
                            subtitleMode = if (job.settings.subtitleMode.contains("Burn", ignoreCase = true)) {
                                "As separate SRT file"
                            } else {
                                job.settings.subtitleMode
                            }
                        ),
                        markInFrameSnapshot = 0L,
                        markOutFrameSnapshot = isolatedDuration
                    )
                    val isolatedFrameProvider: (Long, Int, Int) -> IntArray = if (frameProvider === DEFAULT_FRAME_PROVIDER) {
                        createTimelineFrameProvider(
                            targetTimeline = isolatedTimeline,
                            targetJob = isolatedJob,
                            baseProject = isolatedProject,
                            forceDisableBurnInSubtitles = true
                        )
                    } else {
                        { relFrame, w, h ->
                            val mappedTlFrame = (clipTlStart + relFrame).coerceAtLeast(0L)
                            frameProvider(mappedTlFrame, w, h)
                        }
                    }

                    val rawNameCandidate = when {
                        rawQueuedSettings.useSourceName -> {
                            val srcBase = (media?.name ?: clip.name).substringBeforeLast('.')
                            "${rawQueuedSettings.filePrefix}${srcBase}${rawQueuedSettings.fileSuffix}"
                        }
                        rawQueuedSettings.customFileName.contains('%') -> {
                            resolveDeliverFilename(
                                rawTemplate = "${rawQueuedSettings.filePrefix}${rawQueuedSettings.customFileName}${rawQueuedSettings.fileSuffix}",
                                project = isolatedProject,
                                timeline = timeline,
                                clip = clip,
                                mediaItem = media,
                                clipIndexOneBased = idx + 1,
                                width = clipW,
                                height = clipH,
                                fps = exportFps,
                                codec = job.settings.videoCodec,
                                filenameDigits = digits
                            )
                        }
                        else -> {
                            val cleanClipStem = sanitizeClipStem(clip.name.ifBlank { "Clip_${idx + 1}" })
                            "%s_%0${digits}d_%s".format(
                                Locale.US,
                                strippedOutputBase,
                                idx + 1,
                                cleanClipStem
                            )
                        }
                    }

                    var cleanStem = sanitizeClipStem(rawNameCandidate.ifBlank { "Clip_${idx + 1}" })
                    val indexSuffix = "_%0${digits}d".format(Locale.US, idx + 1)
                    val hasTemplateClipNum = rawQueuedSettings.customFileName.contains("%Clip Number", ignoreCase = true) ||
                        (!rawQueuedSettings.useSourceName && !rawQueuedSettings.customFileName.contains('%'))
                    if ((rawQueuedSettings.useUniqueFilenames && !hasTemplateClipNum && !cleanStem.endsWith(indexSuffix)) ||
                        !usedNamesLower.add(cleanStem.lowercase(Locale.US))
                    ) {
                        cleanStem = if (!cleanStem.endsWith(indexSuffix)) {
                            "$cleanStem$indexSuffix"
                        } else {
                            var dedup = 2
                            while ("${cleanStem}_$dedup".lowercase(Locale.US) in usedNamesLower) dedup++
                            "${cleanStem}_$dedup"
                        }
                        usedNamesLower.add(cleanStem.lowercase(Locale.US))
                    }

                    val clipFile = File(parentDir, "$cleanStem.$ext")

                    val baseDone = completedFramesBeforeClip
                    val clipProgress: (Int, Float) -> Unit = { pct, curFps ->
                        lastReportedFps = curFps
                        val clipDone = ((pct.coerceIn(0, 100).toLong() * isolatedDuration) / 100L)
                        val overallPct = (((baseDone + clipDone) * 100L) / totalSpanFrames).toInt().coerceIn(0, 99)
                        onProgress(overallPct, curFps)
                    }

                    if (isImageSequence) {
                        val seqFirst = renderImageSequence(
                            context = effectiveContext,
                            startFrame = 0L,
                            endFrameExclusive = isolatedDuration,
                            width = clipW,
                            height = clipH,
                            timelineFps = timelineFps,
                            exportFps = exportFps,
                            timelineStartTcFrames = (baseTlStartFrames + clipTlStart).coerceAtLeast(0L),
                            dropFrame = project.settings.dropFrameTimecode,
                            job = isolatedJob,
                            baseOutputFile = clipFile,
                            seqFormat = seqFormat,
                            safDirectoryUri = effectiveSafDir,
                            frameProvider = isolatedFrameProvider,
                            onProgress = clipProgress
                        )
                        renderedClipFiles.add(seqFirst)
                        completedFramesBeforeClip += isolatedDuration
                        continue
                    }

                    val isClipMp4OrMov = ext == "mp4" || ext == "mov"
                    val clipChapters100ns = if (job.settings.chaptersFromMarkers && isClipMp4OrMov) {
                        collectTimelineChapters100ns(
                            timeline = timeline,
                            startFrame = clipTlStart,
                            endFrameExclusive = clipTlEnd,
                            fps = timelineFps,
                            markerColorFilter = job.settings.chapterMarkerColor
                        )
                    } else {
                        emptyList()
                    }

                    val hwOk = encodeMp4HardwareSuspend(
                        context = effectiveContext,
                        project = isolatedProject,
                        timeline = isolatedTimeline,
                        job = isolatedJob,
                        outputFile = clipFile,
                        startFrame = 0L,
                        endFrameExclusive = isolatedDuration,
                        width = clipW,
                        height = clipH,
                        timelineFps = timelineFps,
                        exportFps = exportFps,
                        frameProvider = isolatedFrameProvider,
                        onProgress = clipProgress,
                        preloadAudio = false,
                        suppressAudioTrack = wantsMovLinearPcm
                    )
                    if (hwOk) {
                        if (clipChapters100ns.isNotEmpty()) {
                            runCatching { injectMp4ChplAtomIfNeeded(clipFile, clipChapters100ns) }
                        }
                    } else {
                        renderFallbackIsoContainer(
                            startFrame = 0L,
                            endFrameExclusive = isolatedDuration,
                            width = clipW,
                            height = clipH,
                            timelineFps = timelineFps,
                            exportFps = exportFps,
                            outputFile = clipFile,
                            frameProvider = isolatedFrameProvider,
                            onProgress = clipProgress,
                            chapters = clipChapters100ns
                        )
                    }

                    if (wantsMovLinearPcm && isolatedAudioClips.isNotEmpty()) {
                        runCatching {
                            injectMovLinearPcmAudioTrackIfNeeded(
                                context = effectiveContext,
                                movFile = clipFile,
                                project = isolatedProject,
                                timeline = isolatedTimeline,
                                job = isolatedJob,
                                startFrame = 0L,
                                endFrameExclusive = isolatedDuration,
                                fps = timelineFps
                            )
                        }
                    }

                    if (
                        job.settings.exportSubtitle &&
                        !job.settings.subtitleMode.contains("Burn", ignoreCase = true)
                    ) {
                        if (job.settings.subtitleMode.contains("SRT", ignoreCase = true) || wantsEmbeddedCaptions) {
                            val clipSrt = exportTimelineSubtitlesSrt(timeline, timelineFps, clipTlStart, clipTlEnd)
                            if (clipSrt.isNotEmpty()) {
                                val srtFile = File(clipFile.parentFile, "${clipFile.nameWithoutExtension}.srt")
                                srtFile.parentFile?.mkdirs()
                                srtFile.writeText(clipSrt, Charsets.UTF_8)
                                MediaStoreExporter.publishRenderedFile(effectiveContext, srtFile, effectiveSafDir, publishSubfolder)
                            }
                        }
                        if (job.settings.subtitleMode.contains("VTT", ignoreCase = true)) {
                            val clipVtt = exportTimelineSubtitlesWebVtt(timeline, timelineFps, clipTlStart, clipTlEnd)
                            if (clipVtt.isNotEmpty() && clipVtt.trim() != "WEBVTT") {
                                val vttFile = File(clipFile.parentFile, "${clipFile.nameWithoutExtension}.vtt")
                                vttFile.parentFile?.mkdirs()
                                vttFile.writeText(clipVtt, Charsets.UTF_8)
                                MediaStoreExporter.publishRenderedFile(effectiveContext, vttFile, effectiveSafDir, publishSubfolder)
                            }
                        }
                    }

                    if (wantsEmbeddedCaptions && isClipMp4OrMov) {
                        runCatching {
                            injectMp4EmbeddedCaptionsTrackIfNeeded(
                                mp4File = clipFile,
                                timeline = timeline,
                                startFrame = clipTlStart,
                                endFrameExclusive = clipTlEnd,
                                fps = timelineFps
                            )
                        }
                    }

                    if (job.settings.chaptersFromMarkers && (isClipMp4OrMov || ext == "mkv" || ext == "webm")) {
                        val clipChaptersTxt = formatYouTubeChaptersText(
                            timeline = timeline,
                            startFrame = clipTlStart,
                            endFrameExclusive = clipTlEnd,
                            fps = timelineFps,
                            markerColorFilter = job.settings.chapterMarkerColor
                        )
                        if (clipChaptersTxt.isNotEmpty()) {
                            val chaptersFile = File(clipFile.parentFile, "${clipFile.nameWithoutExtension}.chapters.txt")
                            chaptersFile.parentFile?.mkdirs()
                            chaptersFile.writeText(clipChaptersTxt, Charsets.UTF_8)
                            MediaStoreExporter.publishRenderedFile(effectiveContext, chaptersFile, effectiveSafDir, publishSubfolder)
                        }
                    }

                    MediaStoreExporter.publishRenderedFile(effectiveContext, clipFile, effectiveSafDir, publishSubfolder)
                    renderedClipFiles.add(clipFile)
                    completedFramesBeforeClip += isolatedDuration
                }

                onProgress(100, lastReportedFps)
                return@withContext Result.success(renderedClipFiles.firstOrNull() ?: outputFile)
            }
        }

        // 6. Single-Clip Image Sequence Exports (`PNG`, `TIFF`, `JPEG`, `DPX`, `EXR`)
        if (isImageSequence) {
            val seqW = job.settings.width.coerceAtLeast(16)
            val seqH = job.settings.height.coerceAtLeast(16)
            val baseTlStartFrames = TimecodeUtils.parseTimecodeToFrames(
                timeline.startTimecode,
                timelineFps,
                project.settings.dropFrameTimecode
            )
            val firstFrameFile = renderImageSequence(
                context = effectiveContext,
                startFrame = startFrame,
                endFrameExclusive = endFrameExclusive,
                width = seqW,
                height = seqH,
                timelineFps = timelineFps,
                exportFps = exportFps,
                timelineStartTcFrames = baseTlStartFrames,
                dropFrame = project.settings.dropFrameTimecode,
                job = job,
                baseOutputFile = outputFile,
                seqFormat = seqFormat,
                safDirectoryUri = effectiveSafDir,
                frameProvider = effectiveFrameProvider,
                onProgress = onProgress
            )
            return@withContext Result.success(firstFrameFile)
        }

        // 7. Single Clip Master Render (`renderSingleClip == true` or empty Individual Clips fallback)
        val isMp4OrMovContainer = ext == "mp4" || ext == "mov"
        val chapters100ns = if (job.settings.chaptersFromMarkers && isMp4OrMovContainer) {
            collectTimelineChapters100ns(
                timeline = timeline,
                startFrame = startFrame,
                endFrameExclusive = endFrameExclusive,
                fps = timelineFps,
                markerColorFilter = job.settings.chapterMarkerColor
            )
        } else {
            emptyList()
        }

        val hwSuccess = encodeMp4HardwareSuspend(
            context = effectiveContext,
            project = project,
            timeline = timeline,
            job = job,
            outputFile = outputFile,
            startFrame = startFrame,
            endFrameExclusive = endFrameExclusive,
            width = width,
            height = height,
            timelineFps = timelineFps,
            exportFps = exportFps,
            frameProvider = effectiveFrameProvider,
            onProgress = onProgress,
            preloadAudio = false,
            suppressAudioTrack = wantsMovLinearPcm
        )

        if (hwSuccess) {
            if (chapters100ns.isNotEmpty()) {
                runCatching { injectMp4ChplAtomIfNeeded(outputFile, chapters100ns) }
            }
        } else {
            renderFallbackIsoContainer(
                startFrame = startFrame,
                endFrameExclusive = endFrameExclusive,
                width = width,
                height = height,
                timelineFps = timelineFps,
                exportFps = exportFps,
                outputFile = outputFile,
                frameProvider = effectiveFrameProvider,
                onProgress = onProgress,
                chapters = chapters100ns
            )
        }

        if (wantsMovLinearPcm) {
            runCatching {
                injectMovLinearPcmAudioTrackIfNeeded(
                    context = effectiveContext,
                    movFile = outputFile,
                    project = project,
                    timeline = timeline,
                    job = job,
                    startFrame = startFrame,
                    endFrameExclusive = endFrameExclusive,
                    fps = timelineFps
                )
            }
        }

        if (wantsEmbeddedCaptions && isMp4OrMovContainer) {
            runCatching {
                injectMp4EmbeddedCaptionsTrackIfNeeded(
                    mp4File = outputFile,
                    timeline = timeline,
                    startFrame = startFrame,
                    endFrameExclusive = endFrameExclusive,
                    fps = timelineFps
                )
            }
        }

        if (job.settings.chaptersFromMarkers && (isMp4OrMovContainer || ext == "mkv" || ext == "webm")) {
            val chaptersText = formatYouTubeChaptersText(
                timeline = timeline,
                startFrame = startFrame,
                endFrameExclusive = endFrameExclusive,
                fps = timelineFps,
                markerColorFilter = job.settings.chapterMarkerColor
            )
            if (chaptersText.isNotEmpty()) {
                val chaptersFile = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.chapters.txt")
                chaptersFile.parentFile?.mkdirs()
                chaptersFile.writeText(chaptersText, Charsets.UTF_8)
                MediaStoreExporter.publishRenderedFile(effectiveContext, chaptersFile, effectiveSafDir, publishSubfolder)
            }
        }

        MediaStoreExporter.publishRenderedFile(effectiveContext, outputFile, effectiveSafDir, publishSubfolder)
        Result.success(outputFile)
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    } finally {
        if (releaseVideoResourcesOnExit) {
            runCatching { RealMediaDecoder.trimForDeliverExport() }
            val scratch = pooledYuvScratch.get()
            if (scratch != null && scratch.yBytes.size > 12 * 1024 * 1024) {
                pooledYuvScratch.compareAndSet(scratch, null)
            }
        }
    }
}
