/**
 * BookCut Studio — Hardware `MediaCodec` + `MediaMuxer` Video/Audio Encoder & Parallel YUV420 Pipeline
 *
 * Drives Android hardware video/audio encoding (`H.264/AVC`, `H.265/HEVC`, `VP9`, `AV1` + `AAC-LC` / `Opus`)
 * with strict color-science accuracy and muxer timing safety:
 * - Configures `MediaCodec` color metadata (`COLOR_STANDARD_BT709` / `BT2020` / `BT601_PAL` and
 *   `COLOR_RANGE_LIMITED` `16–235` vs `COLOR_RANGE_FULL` `0–255`) with progressive codec fallback
 * - Feeds exact 1024-sample AAC / 960-sample Opus audio frames from Fairlight's streaming mixer while
 *   clamping negative encoder priming PTS values to `0us` for strict `MediaMuxer` monotonicity
 * - Converts `ARGB_8888` composite frames into `Image` (`YUV_420_888`) and `ByteBuffer` (`NV12` / `I420`)
 *   layouts across parallel row slices using Q8 fixed-point `BT.709`, `BT.2020`, and `BT.601` matrices
 *
 * 日本語概要:
 * Android ハードウェア `MediaCodec` および `MediaMuxer` を用いた高速映像・音声エンコードおよび並列 YUV 変換モジュールです。
 * - `H.264` / `HEVC` / `VP9` / `AV1` エンコーダの色空間タグ（`BT.709` / `BT.2020` / `BT.601`）とデータレベル
 *   （ビデオレンジ `16–235` ／ フルレンジ `0–255`）を設定し、非対応プロファイル時は段階的に安全な設定へフォールバック
 * - Fairlight ミキサー出力を 1024 サンプル単位で AAC エンコードし、プライミング遅延による負の PTS を `0us` にクランプ
 * - Q8 固定小数点行列（`BT.709` / `BT.2020` / `BT.601`）と並列スライスワーカーにより、`ARGB_8888` フレームを
 *   `YUV_420_888` `Image` プレーンおよび `NV12` / `I420` `ByteBuffer` へ高速変換
 */
package io.github.bookcut.studio.engine.deliver

import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine.YuvPlaneScratchPool
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.Callable
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

// =========================================================================
// ANDROID HARDWARE MEDIACODEC + MEDIAMUXER PIPELINE & HEADLESS FALLBACK
// =========================================================================

internal class PendingPacket(val bytes: ByteArray, val flags: Int, val ptsUs: Long)

internal class ConfiguredVideoEncoder(
    val codec: MediaCodec,
    val mime: String,
    val colorStandard: Int
)

/**
 * Q8 fixed-point RGB-to-YCbCr matrix coefficients (`(coeffR * R + coeffG * G + coeffB * B + 128) >> 8 + offset`).
 *
 * 日本語: Q8 固定小数点（256倍スケール）による RGB → YCbCr 変換係数およびレンジクランプ定義です。
 */
internal class YuvMatrixCoeffs(
    val yR: Int,
    val yG: Int,
    val yB: Int,
    val yOffset: Int,
    val yMin: Int,
    val yMax: Int,
    val cbR: Int,
    val cbG: Int,
    val cbB: Int,
    val crR: Int,
    val crG: Int,
    val crB: Int,
    val cMin: Int,
    val cMax: Int
)

internal val BT709_STUDIO = YuvMatrixCoeffs(
    yR = 11966, yG = 40254, yB = 4064, yOffset = 16, yMin = 16, yMax = 235,
    cbR = -6447, cbG = -21691, cbB = 28138,
    crR = 28138, crG = -25541, crB = -2597,
    cMin = 16, cMax = 240
)
internal val BT709_FULL = YuvMatrixCoeffs(
    yR = 13933, yG = 46871, yB = 4732, yOffset = 0, yMin = 0, yMax = 255,
    cbR = -7509, cbG = -25259, cbB = 32768,
    crR = 32768, crG = -29763, crB = -3005,
    cMin = 0, cMax = 255
)
internal val BT2020_STUDIO = YuvMatrixCoeffs(
    yR = 14764, yG = 38179, yB = 3341, yOffset = 16, yMin = 16, yMax = 235,
    cbR = -7860, cbG = -20278, cbB = 28138,
    crR = 28138, crG = -25882, crB = -2256,
    cMin = 16, cMax = 240
)
internal val BT2020_FULL = YuvMatrixCoeffs(
    yR = 17190, yG = 44454, yB = 3892, yOffset = 0, yMin = 0, yMax = 255,
    cbR = -9153, cbG = -23615, cbB = 32768,
    crR = 32768, crG = -30160, crB = -2608,
    cMin = 0, cMax = 255
)
internal val BT601_STUDIO = YuvMatrixCoeffs(
    yR = 16829, yG = 33039, yB = 6416, yOffset = 16, yMin = 16, yMax = 235,
    cbR = -9714, cbG = -19071, cbB = 28785,
    crR = 28785, crG = -24103, crB = -4682,
    cMin = 16, cMax = 240
)
internal val BT601_FULL = YuvMatrixCoeffs(
    yR = 19595, yG = 38470, yB = 7471, yOffset = 0, yMin = 0, yMax = 255,
    cbR = -11058, cbG = -21710, cbB = 32768,
    crR = 32768, crG = -27439, crB = -5329,
    cMin = 0, cMax = 255
)

internal fun DeliverRenderEngine.resolveYuvMatrix(colorStandard: Int, isFullRange: Boolean): YuvMatrixCoeffs = when (colorStandard) {
    MediaFormat.COLOR_STANDARD_BT2020 -> if (isFullRange) BT2020_FULL else BT2020_STUDIO
    MediaFormat.COLOR_STANDARD_BT601_NTSC,
    MediaFormat.COLOR_STANDARD_BT601_PAL -> if (isFullRange) BT601_FULL else BT601_STUDIO
    else -> if (isFullRange) BT709_FULL else BT709_STUDIO
}

internal fun DeliverRenderEngine.resolveColorStandardFromTag(outputColorSpace: String): Int = when {
    outputColorSpace.contains("2020", ignoreCase = true) -> MediaFormat.COLOR_STANDARD_BT2020
    outputColorSpace.contains("601", ignoreCase = true) -> MediaFormat.COLOR_STANDARD_BT601_NTSC
    else -> MediaFormat.COLOR_STANDARD_BT709
}

/**
 * Opens and starts a hardware/platform [MediaCodec] video encoder matching the requested codec, resolution,
 * bitrate, frame rate, and Rec.709/2020/601 color tags, falling back gracefully when strict tags are rejected.
 *
 * 日本語: 指定コーデック・解像度・ビットレート・色空間メタデータに適合する [MediaCodec] エンコーダを構成・起動します。
 */
internal fun DeliverRenderEngine.openConfiguredVideoEncoder(
    videoCodec: String,
    wantsWebmOrMkv: Boolean,
    width: Int,
    height: Int,
    bitrateBps: Int,
    frameRateInt: Int,
    keyframeIntervalFrames: Int,
    isFullRange: Boolean,
    outputColorSpace: String,
    outputGamma: String
): ConfiguredVideoEncoder? {
    val wantsVp9 = videoCodec.contains("VP9", ignoreCase = true)
    val wantsAv1 = videoCodec.contains("AV1", ignoreCase = true) || videoCodec.contains("AV01", ignoreCase = true)
    val wantsHevc = videoCodec.contains("265", ignoreCase = true) || videoCodec.contains("HEVC", ignoreCase = true)

    val candidateMimes = when {
        wantsVp9 -> listOf(MediaFormat.MIMETYPE_VIDEO_VP9, MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
        wantsAv1 -> listOf("video/av01", MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
        wantsWebmOrMkv && !wantsHevc && !videoCodec.contains("264", ignoreCase = true) && !videoCodec.contains("AVC", ignoreCase = true) ->
            listOf(MediaFormat.MIMETYPE_VIDEO_VP9, MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
        wantsHevc -> listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
        else -> listOf(MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC)
    }
    val iFrameSec = max(
        1,
        (keyframeIntervalFrames.coerceAtLeast(1).toDouble() / frameRateInt.coerceAtLeast(1).toDouble()).roundToInt()
    )
    val targetColorStd = resolveColorStandardFromTag(outputColorSpace)

    val allInfos: Array<MediaCodecInfo> = try {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos ?: emptyArray()
    } catch (_: Throwable) {
        emptyArray()
    }

    fun buildEncoderFormat(mime: String, targetBitrate: Int, includeColorTags: Boolean): MediaFormat? {
        val fmt = MediaFormat.createVideoFormat(mime, width, height) ?: return null
        fmt.setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
        )
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, targetBitrate)
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, frameRateInt)
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameSec)

        if (includeColorTags) {
            try {
                val colorTrc = when {
                    outputGamma.contains("2084", ignoreCase = true) || outputGamma.contains("PQ", ignoreCase = true) ->
                        MediaFormat.COLOR_TRANSFER_ST2084
                    outputGamma.contains("HLG", ignoreCase = true) ->
                        MediaFormat.COLOR_TRANSFER_HLG
                    outputGamma.contains("Linear", ignoreCase = true) ->
                        MediaFormat.COLOR_TRANSFER_LINEAR
                    else ->
                        MediaFormat.COLOR_TRANSFER_SDR_VIDEO
                }
                val colorRange = if (isFullRange) {
                    MediaFormat.COLOR_RANGE_FULL
                } else {
                    MediaFormat.COLOR_RANGE_LIMITED
                }
                fmt.setInteger(MediaFormat.KEY_COLOR_STANDARD, targetColorStd)
                fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER, colorTrc)
                fmt.setInteger(MediaFormat.KEY_COLOR_RANGE, colorRange)
            } catch (_: Throwable) {
            }
        }
        return fmt
    }

    fun tryStartCodec(created: MediaCodec, mime: String, clampedBitrate: Int): ConfiguredVideoEncoder? {
        for (includeColor in booleanArrayOf(true, false)) {
            try {
                val fmt = buildEncoderFormat(mime, clampedBitrate, includeColor) ?: continue
                created.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                created.start()
                return ConfiguredVideoEncoder(created, mime, targetColorStd)
            } catch (_: Throwable) {
                try { created.reset() } catch (_: Throwable) { break }
            }
        }
        try { created.stop() } catch (_: Throwable) {}
        try { created.release() } catch (_: Throwable) {}
        return null
    }

    for (mime in candidateMimes) {
        data class RankedEncoder(
            val name: String,
            val isSoftware: Boolean,
            val clampedBitrate: Int
        )

        val matchingEncoders = ArrayList<RankedEncoder>()
        for (info in allInfos) {
            try {
                if (!info.isEncoder) continue
                val supportsMime = info.supportedTypes?.any { it.equals(mime, ignoreCase = true) } == true
                if (!supportsMime) continue
                val caps = try { info.getCapabilitiesForType(mime) } catch (_: Throwable) { null }
                val vidCaps = caps?.videoCapabilities
                if (vidCaps != null && !vidCaps.isSizeSupported(width, height)) {
                    continue
                }
                val clampedBitrate = try {
                    vidCaps?.bitrateRange?.clamp(bitrateBps) ?: bitrateBps
                } catch (_: Throwable) {
                    bitrateBps
                }
                val lower = info.name.lowercase(Locale.US)
                val isSw = lower.startsWith("c2.android.") ||
                    lower.startsWith("omx.google.") ||
                    lower.contains(".sw.") ||
                    (Build.VERSION.SDK_INT >= 29 && try { info.isSoftwareOnly } catch (_: Throwable) { false })
                matchingEncoders.add(RankedEncoder(info.name, isSw, clampedBitrate))
            } catch (_: Throwable) {
            }
        }

        matchingEncoders.sortBy { it.isSoftware }

        for (candidate in matchingEncoders) {
            var codec: MediaCodec? = null
            try {
                val created = MediaCodec.createByCodecName(candidate.name) ?: continue
                codec = created
                val started = tryStartCodec(created, mime, candidate.clampedBitrate)
                if (started != null) return started
            } catch (_: Throwable) {
                try { codec?.stop() } catch (_: Throwable) {}
                try { codec?.release() } catch (_: Throwable) {}
            }
        }

        if (allInfos.isEmpty()) {
            var codec: MediaCodec? = null
            try {
                val created = MediaCodec.createEncoderByType(mime) ?: continue
                codec = created
                val sizeOk = try {
                    created.codecInfo?.getCapabilitiesForType(mime)?.videoCapabilities?.isSizeSupported(width, height) != false
                } catch (_: Throwable) {
                    true
                }
                if (!sizeOk) {
                    try { created.release() } catch (_: Throwable) {}
                    continue
                }
                val started = tryStartCodec(created, mime, bitrateBps)
                if (started != null) return started
            } catch (_: Throwable) {
                try { codec?.stop() } catch (_: Throwable) {}
                try { codec?.release() } catch (_: Throwable) {}
            }
        }
    }
    return null
}

/**
 * Full hardware `MediaCodec` + `MediaMuxer` interleaved video + audio encoding loop supporting `.mp4`, `.mov`, and `.webm`.
 * Buffers early compressed packets in [PendingPacket] queues until all tracks emit `INFO_OUTPUT_FORMAT_CHANGED`
 * so `MediaMuxer.start()` never drops leading keyframes or audio priming packets.
 *
 * 日本語: 映像・音声全トラックの `INFO_OUTPUT_FORMAT_CHANGED` 確定まで初期パケットを保留キューに蓄えてから
 * `MediaMuxer` を開始し、キーフレーム欠落や PTS 逆転を防ぎながらインターリーブ書き出しを行います。
 */
internal suspend fun DeliverRenderEngine.encodeMp4HardwareSuspend(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    job: RenderQueueJob,
    outputFile: File,
    startFrame: Long,
    endFrameExclusive: Long,
    width: Int,
    height: Int,
    timelineFps: Double,
    exportFps: Double,
    frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray,
    onProgress: (progressPercent: Int, fps: Float) -> Unit,
    preloadAudio: Boolean = true,
    suppressAudioTrack: Boolean = false
): Boolean {
    var videoEncoder: MediaCodec? = null
    var audioEncoder: MediaCodec? = null
    var muxer: MediaMuxer? = null
    var muxerStarted = false

    return try {
        val safeTimelineFps = sanitizeFps(timelineFps)
        val safeExportFps = sanitizeFps(exportFps)
        val safeW = ((width.coerceAtLeast(16)) / 2) * 2
        val safeH = ((height.coerceAtLeast(16)) / 2) * 2
        val outExtLower = outputFile.extension.lowercase(Locale.US)
        val wantsWebmOrMkv = outExtLower == "webm" || outExtLower == "mkv"

        val effectiveKbps = if (job.settings.automaticQuality) {
            when (job.settings.qualityTier.lowercase(Locale.US)) {
                "best" -> if (safeW >= 3840) 60_000 else 24_000
                "high" -> if (safeW >= 3840) 40_000 else 16_000
                "medium" -> if (safeW >= 3840) 20_000 else 10_000
                else -> 6_000
            }
        } else {
            job.settings.qualityBitrateKbps
        }
        val bitrateBps = (effectiveKbps.coerceIn(500, 200_000)) * 1000
        val frameRateInt = safeExportFps.roundToInt().coerceAtLeast(1)
        val isFullRange = job.settings.dataLevels.startsWith("Full", ignoreCase = true)

        val effectiveColorSpace = job.settings.outputColorSpaceTag
            .takeIf { it.isNotBlank() && !it.equals("Same as Project", ignoreCase = true) }
            ?: project.settings.outputColorSpace
        val effectiveGamma = job.settings.outputGammaTag
            .takeIf { it.isNotBlank() && !it.equals("Same as Project", ignoreCase = true) }
            ?: project.settings.timelineGamma

        val configuredVideo = openConfiguredVideoEncoder(
            videoCodec = job.settings.videoCodec,
            wantsWebmOrMkv = wantsWebmOrMkv,
            width = safeW,
            height = safeH,
            bitrateBps = bitrateBps,
            frameRateInt = frameRateInt,
            keyframeIntervalFrames = job.settings.keyframeIntervalFrames,
            isFullRange = isFullRange,
            outputColorSpace = effectiveColorSpace,
            outputGamma = effectiveGamma
        ) ?: return false
        val vEncoder = configuredVideo.codec
        val activeVideoMime = configuredVideo.mime
        val activeColorStandard = configuredVideo.colorStandard
        videoEncoder = vEncoder

        val useWebmMuxer = wantsWebmOrMkv && (
            activeVideoMime.equals(MediaFormat.MIMETYPE_VIDEO_VP9, ignoreCase = true) ||
                (Build.VERSION.SDK_INT >= 34 && activeVideoMime.equals("video/av01", ignoreCase = true))
            )

        val sampleRate = if (useWebmMuxer) {
            48_000
        } else {
            job.settings.audioSampleRate.coerceIn(8000, 96_000)
        }
        val onlyTrackIdx = parseSelectedAudioTrackIndex(job.settings.outputAudioSource)
        val skipMasterBus = shouldSkipMasterBusForOutputSource(job.settings.outputAudioSource)
        var useAudio = job.settings.exportAudio && !suppressAudioTrack
        if (useAudio && preloadAudio) {
            preloadReferencedTimelineAudio(context, project, timeline, startFrame, endFrameExclusive)
        }

        val totalTimelineSpanFrames = (endFrameExclusive - startFrame).coerceAtLeast(1L)
        val outFrameCount = max(
            1L,
            ((totalTimelineSpanFrames.toDouble() / safeTimelineFps) * safeExportFps).roundToLong()
        )
        val audioGainScale = if (useAudio && job.settings.normalizeAudioOnExport) {
            measureExportNormalizationGainLinear(
                context = context,
                project = project,
                timeline = timeline,
                startFrame = startFrame,
                totalFrames = totalTimelineSpanFrames,
                fps = safeTimelineFps,
                targetLufs = job.settings.normalizeTargetLufs,
                onlyTrackIndex = onlyTrackIdx,
                skipMasterBus = skipMasterBus
            )
        } else {
            1.0f
        }
        val renderDspSession = FairlightDspEngine.DspRenderSession()

        var activeAudioEnc: MediaCodec? = null
        if (useAudio) {
            try {
                val audioMime = if (useWebmMuxer) MediaFormat.MIMETYPE_AUDIO_OPUS else MediaFormat.MIMETYPE_AUDIO_AAC
                val aEnc = MediaCodec.createEncoderByType(audioMime)
                val aFmt = MediaFormat.createAudioFormat(audioMime, sampleRate, 2)
                if (aEnc != null && aFmt != null) {
                    if (!useWebmMuxer) {
                        aFmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    }
                    aFmt.setInteger(MediaFormat.KEY_BIT_RATE, if (useWebmMuxer) 192_000 else 256_000)
                    aFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32_768)
                    aEnc.configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    aEnc.start()
                    audioEncoder = aEnc
                    activeAudioEnc = aEnc
                } else {
                    try { aEnc?.release() } catch (_: Throwable) {}
                    useAudio = false
                }
            } catch (_: Throwable) {
                useAudio = false
            }
        }
        val aEncoder: MediaCodec? = activeAudioEnc

        outputFile.parentFile?.mkdirs()
        val muxerOutputFormat = if (useWebmMuxer) {
            MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
        } else {
            MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        }
        val mediaMuxer = MediaMuxer(outputFile.absolutePath, muxerOutputFormat)
        muxer = mediaMuxer

        var muxVideoTrack = -1
        var muxAudioTrack = -1
        val pendingVideo = ArrayList<PendingPacket>()
        val pendingAudio = ArrayList<PendingPacket>()
        val vBufInfo = MediaCodec.BufferInfo()
        val aBufInfo = MediaCodec.BufferInfo()

        fun maybeStartMuxer() {
            if (muxerStarted) return
            val videoReady = muxVideoTrack >= 0
            val audioReady = !useAudio || muxAudioTrack >= 0
            if (videoReady && audioReady) {
                mediaMuxer.start()
                muxerStarted = true
                val tmpInfo = MediaCodec.BufferInfo()
                for (pkt in pendingVideo) {
                    tmpInfo.set(0, pkt.bytes.size, pkt.ptsUs, pkt.flags)
                    mediaMuxer.writeSampleData(muxVideoTrack, ByteBuffer.wrap(pkt.bytes), tmpInfo)
                }
                pendingVideo.clear()
                if (useAudio && muxAudioTrack >= 0) {
                    for (pkt in pendingAudio) {
                        tmpInfo.set(0, pkt.bytes.size, pkt.ptsUs, pkt.flags)
                        mediaMuxer.writeSampleData(muxAudioTrack, ByteBuffer.wrap(pkt.bytes), tmpInfo)
                    }
                    pendingAudio.clear()
                }
            }
        }

        val exactAudioSamples = (((totalTimelineSpanFrames.toDouble() / safeTimelineFps) * sampleRate.toDouble()).roundToLong())
            .coerceAtLeast(1L)
        val paddedAudioSamples = ((exactAudioSamples + 1023L) / 1024L) * 1024L
        val exactEndAudioPtsUs = ((exactAudioSamples.toDouble() * 1_000_000.0) / sampleRate.toDouble()).roundToLong()
        var lastAudioPtsUs = -1L

        fun drainCodec(codec: MediaCodec, info: MediaCodec.BufferInfo, isVideo: Boolean, awaitEos: Boolean) {
            var spin = 0
            while (true) {
                val outIdx = codec.dequeueOutputBuffer(info, if (awaitEos) 10_000L else 0L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!awaitEos || ++spin > 300) break
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        spin = 0
                        val newFmt = codec.outputFormat
                        if (isVideo) {
                            if (muxVideoTrack < 0) muxVideoTrack = mediaMuxer.addTrack(newFmt)
                        } else {
                            if (muxAudioTrack < 0) muxAudioTrack = mediaMuxer.addTrack(newFmt)
                        }
                        maybeStartMuxer()
                    }
                    outIdx >= 0 -> {
                        spin = 0
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                            outBuf.clear()
                            val end = (info.offset + info.size).coerceIn(0, outBuf.capacity())
                            val start = info.offset.coerceIn(0, end)
                            val sliceLen = end - start
                            if (sliceLen > 0) {
                                var ptsUs = info.presentationTimeUs
                                var shouldWrite = true
                                if (!isVideo) {
                                    ptsUs = max(0L, ptsUs)
                                    if (ptsUs > exactEndAudioPtsUs + 21_334L) {
                                        shouldWrite = false
                                    } else {
                                        if (lastAudioPtsUs >= 0L && ptsUs <= lastAudioPtsUs) {
                                            ptsUs = lastAudioPtsUs + 1L
                                        }
                                        lastAudioPtsUs = ptsUs
                                    }
                                }
                                if (shouldWrite) {
                                    outBuf.position(start)
                                    outBuf.limit(end)
                                    if (muxerStarted) {
                                        val trk = if (isVideo) muxVideoTrack else muxAudioTrack
                                        if (trk >= 0) {
                                            val safeInfo = MediaCodec.BufferInfo().apply {
                                                set(start, sliceLen, ptsUs, info.flags)
                                            }
                                            mediaMuxer.writeSampleData(trk, outBuf, safeInfo)
                                        }
                                    } else {
                                        val copy = ByteArray(sliceLen)
                                        outBuf.get(copy)
                                        val pkt = PendingPacket(copy, info.flags, ptsUs)
                                        if (isVideo) pendingVideo.add(pkt) else pendingAudio.add(pkt)
                                    }
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                    else -> break
                }
            }
        }

        val aacChunkFrames = 1024
        val pcmChunkBuf = ByteArray(aacChunkFrames * 4)
        var audioSamplesMixed = 0L
        var audioSamplesSent = 0L

        suspend fun feedAudioUpToSample(targetSampleExclusive: Long) {
            val enc = aEncoder ?: return
            if (!useAudio) return
            val clampedTarget = targetSampleExclusive.coerceIn(0L, paddedAudioSamples)
            while (audioSamplesMixed < clampedTarget) {
                currentCoroutineContext().ensureActive()
                val chunkFrames = min(
                    aacChunkFrames.toLong(),
                    paddedAudioSamples - audioSamplesMixed
                ).toInt().coerceAtLeast(1)
                val realFrames = (exactAudioSamples - audioSamplesMixed)
                    .coerceIn(0L, chunkFrames.toLong())
                    .toInt()
                if (realFrames > 0) {
                    mixTimelineChunkPcm16le(
                        context = context,
                        project = project,
                        timeline = timeline,
                        timelineStartFrame = startFrame,
                        outSampleOffset = audioSamplesMixed,
                        outStereoFrames = realFrames,
                        outSampleRate = sampleRate,
                        fps = safeTimelineFps,
                        destBytes = pcmChunkBuf,
                        onlyTrackIndex = onlyTrackIdx,
                        skipMasterBus = skipMasterBus,
                        gainScale = audioGainScale,
                        dspSession = renderDspSession
                    )
                }
                val chunkByteCount = chunkFrames * 4
                val realBytes = realFrames * 4
                if (realBytes < chunkByteCount) {
                    java.util.Arrays.fill(pcmChunkBuf, realBytes, chunkByteCount, 0.toByte())
                }
                audioSamplesMixed += chunkFrames.toLong()

                var offsetInChunk = 0
                var retryCount = 0
                while (offsetInChunk < chunkByteCount) {
                    currentCoroutineContext().ensureActive()
                    val aInIdx = enc.dequeueInputBuffer(10_000L)
                    if (aInIdx >= 0) {
                        val inBuf = enc.getInputBuffer(aInIdx) ?: break
                        inBuf.clear()
                        val maxAligned = (inBuf.remaining() / 4) * 4
                        if (maxAligned <= 0) break
                        val toCopy = min(maxAligned, chunkByteCount - offsetInChunk)
                        inBuf.put(pcmChunkBuf, offsetInChunk, toCopy)
                        val aPtsUs = ((audioSamplesSent.toDouble() * 1_000_000.0) / sampleRate.toDouble()).roundToLong()
                        enc.queueInputBuffer(aInIdx, 0, toCopy, aPtsUs, 0)
                        offsetInChunk += toCopy
                        audioSamplesSent += (toCopy / 4).toLong()
                        retryCount = 0
                    } else {
                        retryCount++
                        if (retryCount > 300) break
                    }
                    drainCodec(enc, aBufInfo, isVideo = false, awaitEos = false)
                }
            }
        }

        val inputFmt: MediaFormat? = try { vEncoder.inputFormat } catch (_: Throwable) { null }
        val fmtStride = try {
            inputFmt?.takeIf { it.containsKey(MediaFormat.KEY_STRIDE) }
                ?.getInteger(MediaFormat.KEY_STRIDE)
                ?.takeIf { it >= safeW }
                ?: safeW
        } catch (_: Throwable) {
            safeW
        }
        val fmtSliceHeight = try {
            inputFmt?.takeIf { it.containsKey(MediaFormat.KEY_SLICE_HEIGHT) }
                ?.getInteger(MediaFormat.KEY_SLICE_HEIGHT)
                ?.takeIf { it >= safeH }
                ?: safeH
        } catch (_: Throwable) {
            safeH
        }
        var nv12Scratch = ByteArray(0)

        val startNano = System.nanoTime()
        val maxSrcFrameInclusive = (endFrameExclusive - 1L).coerceAtLeast(startFrame)

        for (outIdx in 0L until outFrameCount) {
            currentCoroutineContext().ensureActive()
            val srcTimelineFrame = if (abs(safeExportFps - safeTimelineFps) < 1e-6) {
                (startFrame + outIdx).coerceIn(startFrame, maxSrcFrameInclusive)
            } else {
                (startFrame + floor((outIdx.toDouble() / safeExportFps) * safeTimelineFps).toLong())
                    .coerceIn(startFrame, maxSrcFrameInclusive)
            }
            val argb = frameProvider(srcTimelineFrame, safeW, safeH)
            val ptsUs = ((outIdx.toDouble() * 1_000_000.0) / safeExportFps).roundToLong()

            var queuedFrame = false
            var vRetry = 0
            while (!queuedFrame && vRetry < 300) {
                currentCoroutineContext().ensureActive()
                val inIdx = vEncoder.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    nv12Scratch = queueVideoFrame(
                        encoder = vEncoder,
                        inputIndex = inIdx,
                        argb = argb,
                        width = safeW,
                        height = safeH,
                        ptsUs = ptsUs,
                        isFullRange = isFullRange,
                        colorStandard = activeColorStandard,
                        fmtStride = fmtStride,
                        fmtSliceHeight = fmtSliceHeight,
                        nv12Scratch = nv12Scratch
                    )
                    queuedFrame = true
                } else {
                    vRetry++
                    drainCodec(vEncoder, vBufInfo, isVideo = true, awaitEos = false)
                }
            }
            if (!queuedFrame) return false
            drainCodec(vEncoder, vBufInfo, isVideo = true, awaitEos = false)

            if (useAudio && aEncoder != null) {
                val audioTarget = (((outIdx + 1L).toDouble() / safeExportFps) * sampleRate.toDouble()).roundToLong()
                feedAudioUpToSample(max(audioTarget, min(aacChunkFrames.toLong(), paddedAudioSamples)))
            }

            val doneCount = outIdx + 1L
            val elapsedSec = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
            val renderFps = (doneCount / elapsedSec).toFloat()
            val pct = ((doneCount * 100L) / outFrameCount).toInt().coerceIn(0, 99)
            onProgress(pct, renderFps)

            val speedPct = job.settings.renderSpeedLimitPercent
            if (speedPct in 1..99) {
                val targetFps = (safeExportFps * (speedPct / 100.0)).coerceAtLeast(1.0)
                val expectedSec = doneCount.toDouble() / targetFps
                val aheadMs = ((expectedSec - elapsedSec) * 1000.0).roundToLong()
                if (aheadMs > 1L) {
                    delay(aheadMs.coerceAtMost(40L))
                }
            }
        }

        // Signal Video EOS — loop dequeueInputBuffer interleaved with drainCodec until guaranteed queued!
        val endPtsUs = ((outFrameCount.toDouble() * 1_000_000.0) / safeExportFps).roundToLong()
        var vEosAttempt = 0
        while (vEosAttempt < 300) {
            currentCoroutineContext().ensureActive()
            val eosVIdx = vEncoder.dequeueInputBuffer(10_000L)
            if (eosVIdx >= 0) {
                vEncoder.queueInputBuffer(eosVIdx, 0, 0, endPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            vEosAttempt++
            drainCodec(vEncoder, vBufInfo, isVideo = true, awaitEos = false)
        }

        // Flush remaining tail audio chunks & signal Audio EOS — loop until guaranteed queued!
        if (useAudio && aEncoder != null) {
            feedAudioUpToSample(paddedAudioSamples)
            val endAPts = ((audioSamplesSent.toDouble() * 1_000_000.0) / sampleRate.toDouble()).roundToLong()
            var aEosAttempt = 0
            while (aEosAttempt < 300) {
                currentCoroutineContext().ensureActive()
                val aEosIdx = aEncoder.dequeueInputBuffer(10_000L)
                if (aEosIdx >= 0) {
                    aEncoder.queueInputBuffer(aEosIdx, 0, 0, endAPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                aEosAttempt++
                drainCodec(aEncoder, aBufInfo, isVideo = false, awaitEos = false)
            }
            drainCodec(aEncoder, aBufInfo, isVideo = false, awaitEos = true)
        }

        drainCodec(vEncoder, vBufInfo, isVideo = true, awaitEos = true)

        val totalElapsed = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
        val finalFps = (outFrameCount / totalElapsed).toFloat()

        val hadStartedMuxer = muxerStarted
        if (muxerStarted) {
            mediaMuxer.stop()
            muxerStarted = false
        }
        val hasValidContainerHeader = if (hadStartedMuxer && outputFile.exists() && outputFile.length() >= 8L) {
            java.io.FileInputStream(outputFile).use { fis ->
                val hdr = ByteArray(8)
                val readCount = fis.read(hdr)
                val isIsoFtyp = readCount == 8 &&
                    hdr[4] == 'f'.code.toByte() &&
                    hdr[5] == 't'.code.toByte() &&
                    hdr[6] == 'y'.code.toByte() &&
                    hdr[7] == 'p'.code.toByte()
                val isEbmlWebm = readCount >= 4 &&
                    hdr[0] == 0x1A.toByte() &&
                    hdr[1] == 0x45.toByte() &&
                    hdr[2] == 0xDF.toByte() &&
                    hdr[3] == 0xA3.toByte()
                isIsoFtyp || isEbmlWebm
            }
        } else {
            false
        }
        if (hasValidContainerHeader) {
            onProgress(100, finalFps)
        }
        hasValidContainerHeader
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        false
    } finally {
        try { videoEncoder?.stop() } catch (_: Throwable) {}
        try { videoEncoder?.release() } catch (_: Throwable) {}
        try { audioEncoder?.stop() } catch (_: Throwable) {}
        try { audioEncoder?.release() } catch (_: Throwable) {}
        try {
            if (muxerStarted) muxer?.stop()
            muxer?.release()
        } catch (_: Throwable) {}
    }
}

internal fun DeliverRenderEngine.queueVideoFrame(
    encoder: MediaCodec,
    inputIndex: Int,
    argb: IntArray,
    width: Int,
    height: Int,
    ptsUs: Long,
    isFullRange: Boolean,
    colorStandard: Int = MediaFormat.COLOR_STANDARD_BT709,
    fmtStride: Int = width,
    fmtSliceHeight: Int = height,
    nv12Scratch: ByteArray = ByteArray(0)
): ByteArray {
    val tightYuvBytes = (width * height * 3) / 2
    val paddedFmtBytes = fmtStride.coerceAtLeast(width) * fmtSliceHeight.coerceAtLeast(height) +
        fmtStride.coerceAtLeast(width) * ((height + 1) shr 1)

    val img: Image? = try { encoder.getInputImage(inputIndex) } catch (_: Throwable) { null }
    if (img != null) {
        var writtenPlaneBytes = 0
        try {
            val planes = img.planes
            if (planes != null && planes.size >= 3) {
                writtenPlaneBytes = encodeArgbToYuv420Frame(
                    image = img,
                    argb = argb,
                    width = width,
                    height = height,
                    isFullRange = isFullRange,
                    fmtSliceHeight = fmtSliceHeight,
                    colorStandard = colorStandard
                )
            }
        } finally {
            try { img.close() } catch (_: Throwable) {}
        }
        if (writtenPlaneBytes > 0) {
            val inBufCap = try { encoder.getInputBuffer(inputIndex)?.capacity() ?: 0 } catch (_: Throwable) { 0 }
            val desiredSpan = max(tightYuvBytes, max(writtenPlaneBytes, paddedFmtBytes))
            val queuedSize = if (inBufCap > 0) {
                val fullAligned = if (inBufCap in desiredSpan..(desiredSpan * 2)) inBufCap else desiredSpan
                fullAligned.coerceIn(1, inBufCap)
            } else {
                desiredSpan
            }
            encoder.queueInputBuffer(inputIndex, 0, queuedSize, ptsUs, 0)
            return nv12Scratch
        }
    }

    val buf = encoder.getInputBuffer(inputIndex) ?: throw IllegalStateException("Null MediaCodec input buffer")
    buf.clear()
    val effectiveStride = if (buf.remaining() >= paddedFmtBytes) fmtStride.coerceAtLeast(width) else width
    val effectiveSliceH = if (buf.remaining() >= paddedFmtBytes) fmtSliceHeight.coerceAtLeast(height) else height
    val requiredBytes = effectiveStride * effectiveSliceH + effectiveStride * ((height + 1) shr 1)
    val scratch = if (nv12Scratch.size >= requiredBytes) nv12Scratch else ByteArray(requiredBytes)
    val yuvBytesWritten = convertArgbToNv12Into(
        argb = argb,
        width = width,
        height = height,
        isFullRange = isFullRange,
        dest = scratch,
        rowStride = effectiveStride,
        sliceHeight = effectiveSliceH,
        colorStandard = colorStandard
    )
    val count = min(buf.remaining(), yuvBytesWritten)
    if (count > 0) {
        buf.put(scratch, 0, count)
    }
    encoder.queueInputBuffer(inputIndex, 0, count.coerceAtLeast(0), ptsUs, 0)
    return scratch
}

internal fun DeliverRenderEngine.runParallelUvRowSlices(
    uvH: Int,
    enableParallel: Boolean,
    worker: (uvStart: Int, uvEndExclusive: Int) -> Unit
) {
    val pool = yuvWorkerPool
    if (pool == null || !enableParallel || uvH < 4) {
        worker(0, uvH)
        return
    }
    val taskCount = min(yuvWorkerCount, uvH)
    val rowsPerTask = (uvH + taskCount - 1) / taskCount
    val futures = ArrayList<java.util.concurrent.Future<*>>(taskCount - 1)
    for (t in 1 until taskCount) {
        val s = t * rowsPerTask
        if (s >= uvH) break
        val e = min(uvH, s + rowsPerTask)
        futures.add(pool.submit(Callable { worker(s, e) }))
    }
    val firstEnd = min(uvH, rowsPerTask)
    if (firstEnd > 0) {
        worker(0, firstEnd)
    }
    for (f in futures) {
        f.get()
    }
}

@JvmOverloads
internal fun DeliverRenderEngine.convertArgbSliceToPlanes(
    argb: IntArray,
    width: Int,
    height: Int,
    uvStart: Int,
    uvEndExclusive: Int,
    isFullRange: Boolean,
    yDest: ByteArray,
    yBaseOffset: Int,
    yRowStride: Int,
    uDest: ByteArray,
    uBaseOffset: Int,
    uRowStride: Int,
    vDest: ByteArray?,
    vRowStride: Int,
    chromaMode: Int, // 0 = NV12 (Cb,Cr), 1 = NV21 (Cr,Cb), 2 = Planar I420 (U,V)
    colorStandard: Int = MediaFormat.COLOR_STANDARD_BT709
) {
    val m = resolveYuvMatrix(colorStandard, isFullRange)
    val yR = m.yR
    val yG = m.yG
    val yB = m.yB
    val yOff = m.yOffset
    val yMin = m.yMin
    val yMax = m.yMax
    val cbR = m.cbR
    val cbG = m.cbG
    val cbB = m.cbB
    val crR = m.crR
    val crG = m.crG
    val crB = m.crB
    val cMin = m.cMin
    val cMax = m.cMax

    val fastBounds = argb.size >= width * height
    val lastArgb = argb.lastIndex
    val yLen = yDest.size
    val uLen = uDest.size
    val vLen = vDest?.size ?: 0

    for (uvY in uvStart until uvEndExclusive) {
        val y0 = uvY shl 1
        if (y0 >= height) break
        val y1 = y0 + 1
        val hasRow1 = y1 < height
        val srcRow0 = y0 * width
        val srcRow1 = if (hasRow1) y1 * width else srcRow0
        val dstYRow0 = yBaseOffset + y0 * yRowStride
        val dstYRow1 = yBaseOffset + y1 * yRowStride
        val dstURow = uBaseOffset + uvY * uRowStride
        val dstVRow = uvY * vRowStride

        var x = 0
        while (x < width) {
            val px00 = if (fastBounds) argb[srcRow0 + x] else argb[(srcRow0 + x).coerceIn(0, lastArgb)]
            val r00 = (px00 ushr 16) and 0xFF
            val g00 = (px00 ushr 8) and 0xFF
            val b00 = px00 and 0xFF

            val luma00 = (((yR * r00 + yG * g00 + yB * b00 + 32768) shr 16) + yOff).coerceIn(yMin, yMax)
            val yIdx00 = dstYRow0 + x
            if (yIdx00 < yLen) {
                yDest[yIdx00] = luma00.toByte()
            }

            val x1 = x + 1
            val hasCol1 = x1 < width
            val r01: Int
            val g01: Int
            val b01: Int
            if (hasCol1) {
                val px01 = if (fastBounds) argb[srcRow0 + x1] else argb[(srcRow0 + x1).coerceIn(0, lastArgb)]
                r01 = (px01 ushr 16) and 0xFF
                g01 = (px01 ushr 8) and 0xFF
                b01 = px01 and 0xFF
                val luma01 = (((yR * r01 + yG * g01 + yB * b01 + 32768) shr 16) + yOff).coerceIn(yMin, yMax)
                val yIdx01 = dstYRow0 + x1
                if (yIdx01 < yLen) {
                    yDest[yIdx01] = luma01.toByte()
                }
            } else {
                r01 = r00
                g01 = g00
                b01 = b00
            }

            val r10: Int
            val g10: Int
            val b10: Int
            val r11: Int
            val g11: Int
            val b11: Int
            if (hasRow1) {
                val px10 = if (fastBounds) argb[srcRow1 + x] else argb[(srcRow1 + x).coerceIn(0, lastArgb)]
                r10 = (px10 ushr 16) and 0xFF
                g10 = (px10 ushr 8) and 0xFF
                b10 = px10 and 0xFF
                val luma10 = (((yR * r10 + yG * g10 + yB * b10 + 32768) shr 16) + yOff).coerceIn(yMin, yMax)
                val yIdx10 = dstYRow1 + x
                if (yIdx10 < yLen) {
                    yDest[yIdx10] = luma10.toByte()
                }

                if (hasCol1) {
                    val px11 = if (fastBounds) argb[srcRow1 + x1] else argb[(srcRow1 + x1).coerceIn(0, lastArgb)]
                    r11 = (px11 ushr 16) and 0xFF
                    g11 = (px11 ushr 8) and 0xFF
                    b11 = px11 and 0xFF
                    val luma11 = (((yR * r11 + yG * g11 + yB * b11 + 32768) shr 16) + yOff).coerceIn(yMin, yMax)
                    val yIdx11 = dstYRow1 + x1
                    if (yIdx11 < yLen) {
                        yDest[yIdx11] = luma11.toByte()
                    }
                } else {
                    r11 = r10
                    g11 = g10
                    b11 = b10
                }
            } else {
                r10 = r00
                g10 = g00
                b10 = b00
                r11 = r01
                g11 = g01
                b11 = b01
            }

            // 2x2 box-filtered chroma across (x, x+1) x (y0, y1) with exact zero-sum 16-bit matrix
            val rAvg = (r00 + r01 + r10 + r11 + 2) shr 2
            val gAvg = (g00 + g01 + g10 + g11 + 2) shr 2
            val bAvg = (b00 + b01 + b10 + b11 + 2) shr 2
            val cb = (((cbR * rAvg + cbG * gAvg + cbB * bAvg + 32768) shr 16) + 128).coerceIn(cMin, cMax)
            val cr = (((crR * rAvg + crG * gAvg + crB * bAvg + 32768) shr 16) + 128).coerceIn(cMin, cMax)

            when (chromaMode) {
                0 -> {
                    val uvOut = dstURow + x
                    if (uvOut + 1 < uLen) {
                        uDest[uvOut] = cb.toByte()
                        uDest[uvOut + 1] = cr.toByte()
                    } else if (uvOut < uLen) {
                        uDest[uvOut] = cb.toByte()
                    }
                }
                1 -> {
                    val uvOut = dstURow + x
                    if (uvOut + 1 < uLen) {
                        uDest[uvOut] = cr.toByte()
                        uDest[uvOut + 1] = cb.toByte()
                    } else if (uvOut < uLen) {
                        uDest[uvOut] = cr.toByte()
                    }
                }
                else -> {
                    val uvX = x shr 1
                    val uIdx = dstURow + uvX
                    val vIdx = dstVRow + uvX
                    if (uIdx < uLen) uDest[uIdx] = cb.toByte()
                    if (vDest != null && vIdx < vLen) vDest[vIdx] = cr.toByte()
                }
            }

            x += 2
        }
    }
}

internal fun DeliverRenderEngine.bulkPutByteArray(buf: ByteBuffer, src: ByteArray, length: Int) {
    if (length <= 0) return
    val count = min(length, min(src.size, buf.limit()))
    if (count <= 0) return
    val savedPos = buf.position()
    buf.position(0)
    buf.put(src, 0, count)
    buf.position(savedPos.coerceIn(0, buf.limit()))
}

@JvmOverloads
internal fun DeliverRenderEngine.encodeArgbToYuv420Frame(
    image: Image,
    argb: IntArray,
    width: Int,
    height: Int,
    isFullRange: Boolean,
    fmtSliceHeight: Int = height,
    colorStandard: Int = MediaFormat.COLOR_STANDARD_BT709
): Int {
    if (argb.isEmpty() || width <= 0 || height <= 0) return 0
    val planes = image.planes ?: return 0
    if (planes.size < 3) return 0

    val yPlane = planes[0]
    val uPlane = planes[1]
    val vPlane = planes[2]

    val yBuf = yPlane.buffer ?: return 0
    val uBuf = uPlane.buffer ?: return 0
    val vBuf = vPlane.buffer ?: return 0

    val yLimit = yBuf.limit()
    val uLimit = uBuf.limit()
    val vLimit = vBuf.limit()

    val yRowStride = yPlane.rowStride
    val yPixStride = yPlane.pixelStride
    val uRowStride = uPlane.rowStride
    val uPixStride = uPlane.pixelStride
    val vRowStride = vPlane.rowStride
    val vPixStride = vPlane.pixelStride

    // Fast multi-threaded pooled ByteArray + bulk ByteBuffer.put() path for standard pixelStride 1 / 2 planes
    if (
        yPixStride == 1 &&
        yRowStride >= width &&
        ((uPixStride == 2 && vPixStride == 2 && uRowStride == vRowStride && uRowStride >= ((width + 1) shr 1) * 2) ||
            (uPixStride == 1 && vPixStride == 1 && uRowStride >= ((width + 1) shr 1) && vRowStride >= ((width + 1) shr 1)))
    ) {
        val uvW = (width + 1) shr 1
        val uvH = (height + 1) shr 1
        val ySpanBytes = yRowStride * (height - 1) + width
        val enableParallel = width * height >= 320 * 180

        val scratch = pooledYuvScratch.getAndSet(null) ?: YuvPlaneScratchPool()
        try {
            if (uPixStride == 1 && vPixStride == 1) {
                // Planar I420 / YV12
                val uSpanBytes = uRowStride * (uvH - 1) + uvW
                val vSpanBytes = vRowStride * (uvH - 1) + uvW
                scratch.ensureCapacities(ySpanBytes, uSpanBytes, vSpanBytes)
                runParallelUvRowSlices(uvH, enableParallel) { s, e ->
                    convertArgbSliceToPlanes(
                        argb = argb,
                        width = width,
                        height = height,
                        uvStart = s,
                        uvEndExclusive = e,
                        isFullRange = isFullRange,
                        yDest = scratch.yBytes,
                        yBaseOffset = 0,
                        yRowStride = yRowStride,
                        uDest = scratch.uBytes,
                        uBaseOffset = 0,
                        uRowStride = uRowStride,
                        vDest = scratch.vBytes,
                        vRowStride = vRowStride,
                        chromaMode = 2,
                        colorStandard = colorStandard
                    )
                }
                val maxYIdx = min(yLimit, ySpanBytes)
                val maxUIdx = min(uLimit, uSpanBytes)
                val maxVIdx = min(vLimit, vSpanBytes)
                bulkPutByteArray(yBuf, scratch.yBytes, maxYIdx)
                bulkPutByteArray(uBuf, scratch.uBytes, maxUIdx)
                bulkPutByteArray(vBuf, scratch.vBytes, maxVIdx)

                val yPlaneSpan = max(maxYIdx, yRowStride * max(height, fmtSliceHeight))
                val uvPlanesSpan = maxUIdx + maxVIdx
                return max((width * height * 3) / 2, yPlaneSpan + uvPlanesSpan)
            } else {
                // Semi-planar NV12 / NV21 (`pixelStride == 2`)
                var nv12Aliased = false
                var nv21Aliased = false
                if (uLimit >= 2 && vLimit >= 2) {
                    runCatching {
                        uBuf.put(0, 0x2A.toByte())
                        vBuf.put(0, 0x55.toByte())
                        nv12Aliased = (uBuf.get(0) == 0x2A.toByte() && uBuf.get(1) == 0x55.toByte())
                        nv21Aliased = (!nv12Aliased && vBuf.get(0) == 0x55.toByte() && vBuf.get(1) == 0x2A.toByte())
                    }
                }

                if (nv12Aliased || nv21Aliased) {
                    val fullInterleavedBytes = uRowStride * (uvH - 1) + uvW * 2
                    scratch.ensureCapacities(ySpanBytes, fullInterleavedBytes, 0)
                    val mode = if (nv12Aliased) 0 else 1
                    runParallelUvRowSlices(uvH, enableParallel) { s, e ->
                        convertArgbSliceToPlanes(
                            argb = argb,
                            width = width,
                            height = height,
                            uvStart = s,
                            uvEndExclusive = e,
                            isFullRange = isFullRange,
                            yDest = scratch.yBytes,
                            yBaseOffset = 0,
                            yRowStride = yRowStride,
                            uDest = scratch.uBytes,
                            uBaseOffset = 0,
                            uRowStride = uRowStride,
                            vDest = null,
                            vRowStride = 0,
                            chromaMode = mode,
                            colorStandard = colorStandard
                        )
                    }
                    val maxYIdx = min(yLimit, ySpanBytes)
                    bulkPutByteArray(yBuf, scratch.yBytes, maxYIdx)

                    val lastChromaOffset = (uvH - 1) * uRowStride + (uvW - 1) * 2
                    if (nv12Aliased) {
                        val uBulk = min(uLimit, fullInterleavedBytes)
                        bulkPutByteArray(uBuf, scratch.uBytes, uBulk)
                        if (fullInterleavedBytes > uBulk && lastChromaOffset in 0 until vLimit) {
                            vBuf.put(lastChromaOffset, scratch.uBytes[fullInterleavedBytes - 1])
                        }
                    } else {
                        val vBulk = min(vLimit, fullInterleavedBytes)
                        bulkPutByteArray(vBuf, scratch.uBytes, vBulk)
                        if (fullInterleavedBytes > vBulk && lastChromaOffset in 0 until uLimit) {
                            uBuf.put(lastChromaOffset, scratch.uBytes[fullInterleavedBytes - 1])
                        }
                    }

                    val maxUIdx = min(uLimit, lastChromaOffset + 1)
                    val maxVIdx = min(vLimit, lastChromaOffset + 1)
                    val yPlaneSpan = max(maxYIdx, yRowStride * max(height, fmtSliceHeight))
                    val uvPlanesSpan = max(maxUIdx, maxVIdx) + 1
                    return max((width * height * 3) / 2, yPlaneSpan + uvPlanesSpan)
                } else {
                    // Unaliased semi-planar buffers: parallel compute planar U/V + bulk Y + strided UV scatter
                    val tightChroma = uvW * uvH
                    scratch.ensureCapacities(ySpanBytes, tightChroma, tightChroma)
                    runParallelUvRowSlices(uvH, enableParallel) { s, e ->
                        convertArgbSliceToPlanes(
                            argb = argb,
                            width = width,
                            height = height,
                            uvStart = s,
                            uvEndExclusive = e,
                            isFullRange = isFullRange,
                            yDest = scratch.yBytes,
                            yBaseOffset = 0,
                            yRowStride = yRowStride,
                            uDest = scratch.uBytes,
                            uBaseOffset = 0,
                            uRowStride = uvW,
                            vDest = scratch.vBytes,
                            vRowStride = uvW,
                            chromaMode = 2,
                            colorStandard = colorStandard
                        )
                    }
                    val maxYIdx = min(yLimit, ySpanBytes)
                    bulkPutByteArray(yBuf, scratch.yBytes, maxYIdx)
                    var maxUIdx = 0
                    var maxVIdx = 0
                    for (uvY in 0 until uvH) {
                        val srcRow = uvY * uvW
                        val uRow = uvY * uRowStride
                        val vRow = uvY * vRowStride
                        for (uvX in 0 until uvW) {
                            val uIdx = uRow + uvX * 2
                            val vIdx = vRow + uvX * 2
                            if (uIdx in 0 until uLimit) {
                                uBuf.put(uIdx, scratch.uBytes[srcRow + uvX])
                                if (uIdx + 1 > maxUIdx) maxUIdx = uIdx + 1
                            }
                            if (vIdx in 0 until vLimit) {
                                vBuf.put(vIdx, scratch.vBytes[srcRow + uvX])
                                if (vIdx + 1 > maxVIdx) maxVIdx = vIdx + 1
                            }
                        }
                    }
                    val yPlaneSpan = max(maxYIdx, yRowStride * max(height, fmtSliceHeight))
                    val uvPlanesSpan = max(maxUIdx, maxVIdx) + 1
                    return max((width * height * 3) / 2, yPlaneSpan + uvPlanesSpan)
                }
            }
        } finally {
            pooledYuvScratch.set(scratch)
        }
    }

    val m = resolveYuvMatrix(colorStandard, isFullRange)
    val lastArgb = argb.lastIndex
    var maxYIdx = 0
    var maxUIdx = 0
    var maxVIdx = 0

    for (y in 0 until height) {
        val rowOff = y * width
        val nextRowOff = min(y + 1, height - 1) * width
        for (x in 0 until width) {
            val px00 = argb[(rowOff + x).coerceIn(0, lastArgb)]
            val r00 = (px00 ushr 16) and 0xFF
            val g00 = (px00 ushr 8) and 0xFF
            val b00 = px00 and 0xFF

            val luma = (((m.yR * r00 + m.yG * g00 + m.yB * b00 + 32768) shr 16) + m.yOffset).coerceIn(m.yMin, m.yMax)
            val yIdx = y * yRowStride + x * yPixStride
            if (yIdx in 0 until yLimit) {
                yBuf.put(yIdx, luma.toByte())
                if (yIdx + 1 > maxYIdx) maxYIdx = yIdx + 1
            }

            if ((y and 1) == 0 && (x and 1) == 0) {
                val x1 = min(x + 1, width - 1)
                val px01 = argb[(rowOff + x1).coerceIn(0, lastArgb)]
                val px10 = argb[(nextRowOff + x).coerceIn(0, lastArgb)]
                val px11 = argb[(nextRowOff + x1).coerceIn(0, lastArgb)]
                val rAvg = (r00 + ((px01 ushr 16) and 0xFF) + ((px10 ushr 16) and 0xFF) + ((px11 ushr 16) and 0xFF) + 2) shr 2
                val gAvg = (g00 + ((px01 ushr 8) and 0xFF) + ((px10 ushr 8) and 0xFF) + ((px11 ushr 8) and 0xFF) + 2) shr 2
                val bAvg = (b00 + (px01 and 0xFF) + (px10 and 0xFF) + (px11 and 0xFF) + 2) shr 2

                val cb = (((m.cbR * rAvg + m.cbG * gAvg + m.cbB * bAvg + 32768) shr 16) + 128).coerceIn(m.cMin, m.cMax)
                val cr = (((m.crR * rAvg + m.crG * gAvg + m.crB * bAvg + 32768) shr 16) + 128).coerceIn(m.cMin, m.cMax)
                val uvX = x shr 1
                val uvY = y shr 1
                val uIdx = uvY * uRowStride + uvX * uPixStride
                val vIdx = uvY * vRowStride + uvX * vPixStride
                if (uIdx in 0 until uLimit) {
                    uBuf.put(uIdx, cb.toByte())
                    if (uIdx + 1 > maxUIdx) maxUIdx = uIdx + 1
                }
                if (vIdx in 0 until vLimit) {
                    vBuf.put(vIdx, cr.toByte())
                    if (vIdx + 1 > maxVIdx) maxVIdx = vIdx + 1
                }
            }
        }
    }

    val yPlaneSpan = max(maxYIdx, yRowStride * max(height, fmtSliceHeight))
    val uvPlanesSpan = if (uPixStride >= 2 || vPixStride >= 2) {
        max(maxUIdx, maxVIdx) + 1
    } else {
        maxUIdx + maxVIdx
    }
    return max((width * height * 3) / 2, yPlaneSpan + uvPlanesSpan)
}

@JvmOverloads
internal fun DeliverRenderEngine.convertArgbToNv12(
    argb: IntArray,
    width: Int,
    height: Int,
    isFullRange: Boolean = false,
    colorStandard: Int = MediaFormat.COLOR_STANDARD_BT709
): ByteArray {
    if (argb.isEmpty() || width <= 0 || height <= 0) return ByteArray(0)
    val ySize = width * height
    val yuv = ByteArray(ySize + ((width + 1) shr 1) * 2 * ((height + 1) shr 1))
    convertArgbToNv12Into(
        argb = argb,
        width = width,
        height = height,
        isFullRange = isFullRange,
        dest = yuv,
        rowStride = width,
        sliceHeight = height,
        colorStandard = colorStandard
    )
    return yuv
}

@JvmOverloads
internal fun DeliverRenderEngine.convertArgbToNv12Into(
    argb: IntArray,
    width: Int,
    height: Int,
    isFullRange: Boolean,
    dest: ByteArray,
    rowStride: Int = width,
    sliceHeight: Int = height,
    colorStandard: Int = MediaFormat.COLOR_STANDARD_BT709
): Int {
    if (argb.isEmpty() || width <= 0 || height <= 0 || dest.isEmpty()) return 0
    val safeStride = rowStride.coerceAtLeast(width)
    val safeSliceH = sliceHeight.coerceAtLeast(height)
    val uvPlaneOffset = safeStride * safeSliceH
    val uvH = (height + 1) shr 1
    val expectedSpan = uvPlaneOffset + safeStride * uvH

    if (dest.size >= expectedSpan) {
        val enableParallel = width * height >= 320 * 180
        runParallelUvRowSlices(uvH, enableParallel) { s, e ->
            convertArgbSliceToPlanes(
                argb = argb,
                width = width,
                height = height,
                uvStart = s,
                uvEndExclusive = e,
                isFullRange = isFullRange,
                yDest = dest,
                yBaseOffset = 0,
                yRowStride = safeStride,
                uDest = dest,
                uBaseOffset = uvPlaneOffset,
                uRowStride = safeStride,
                vDest = null,
                vRowStride = 0,
                chromaMode = 0,
                colorStandard = colorStandard
            )
        }
        return expectedSpan.coerceAtMost(dest.size)
    }

    val m = resolveYuvMatrix(colorStandard, isFullRange)
    val lastArgb = argb.lastIndex
    var maxWritten = 0

    for (y in 0 until height) {
        val srcRowOff = y * width
        val nextSrcRowOff = min(y + 1, height - 1) * width
        val dstYRowOff = y * safeStride
        val dstUvRowOff = uvPlaneOffset + (y shr 1) * safeStride
        for (x in 0 until width) {
            val px00 = argb[(srcRowOff + x).coerceIn(0, lastArgb)]
            val r00 = (px00 ushr 16) and 0xFF
            val g00 = (px00 ushr 8) and 0xFF
            val b00 = px00 and 0xFF

            val luma = (((m.yR * r00 + m.yG * g00 + m.yB * b00 + 32768) shr 16) + m.yOffset).coerceIn(m.yMin, m.yMax)
            val yOutIdx = dstYRowOff + x
            if (yOutIdx in dest.indices) {
                dest[yOutIdx] = luma.toByte()
                if (yOutIdx + 1 > maxWritten) maxWritten = yOutIdx + 1
            }

            if ((y and 1) == 0 && (x and 1) == 0) {
                val x1 = min(x + 1, width - 1)
                val px01 = argb[(srcRowOff + x1).coerceIn(0, lastArgb)]
                val px10 = argb[(nextSrcRowOff + x).coerceIn(0, lastArgb)]
                val px11 = argb[(nextSrcRowOff + x1).coerceIn(0, lastArgb)]
                val rAvg = (r00 + ((px01 ushr 16) and 0xFF) + ((px10 ushr 16) and 0xFF) + ((px11 ushr 16) and 0xFF) + 2) shr 2
                val gAvg = (g00 + ((px01 ushr 8) and 0xFF) + ((px10 ushr 8) and 0xFF) + ((px11 ushr 8) and 0xFF) + 2) shr 2
                val bAvg = (b00 + (px01 and 0xFF) + (px10 and 0xFF) + (px11 and 0xFF) + 2) shr 2

                val cb = (((m.cbR * rAvg + m.cbG * gAvg + m.cbB * bAvg + 32768) shr 16) + 128).coerceIn(m.cMin, m.cMax)
                val cr = (((m.crR * rAvg + m.crG * gAvg + m.crB * bAvg + 32768) shr 16) + 128).coerceIn(m.cMin, m.cMax)
                val uvOutIdx = dstUvRowOff + x
                if (uvOutIdx + 1 < dest.size) {
                    dest[uvOutIdx] = cb.toByte()
                    dest[uvOutIdx + 1] = cr.toByte()
                    if (uvOutIdx + 2 > maxWritten) maxWritten = uvOutIdx + 2
                }
            }
        }
    }
    return max(maxWritten, uvPlaneOffset + safeStride * ((height + 1) shr 1)).coerceAtMost(dest.size)
}
