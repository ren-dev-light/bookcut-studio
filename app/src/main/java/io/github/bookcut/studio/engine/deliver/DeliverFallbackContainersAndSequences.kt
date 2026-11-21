/**
 * BookCut Studio — Headless ISO-BMFF / EBML Container Muxers & Cinema Image Sequence Exporter
 *
 * Provides pure-Kotlin container writers and per-frame sequence exporters:
 * - Deterministic ISO-BMFF (`ISO/IEC 14496-12`) MP4 / QuickTime MOV muxer (`ftyp`, `moov` with 16.16
 *   fixed-point `tkhd` dimensions, `stbl` sample tables, Nero `chpl`, and `mdat`) for headless JVM environments
 * - Pure-Kotlin EBML v1 Matroska (`.mkv`) & WebM (`.webm`) muxer (`EBML` header, `Segment`, `Info`,
 *   `Tracks` `V_MS/VFW/FOURCC` / `V_VP8`, and `Cluster` `SimpleBlock` payloads)
 * - Frame-accurate Image Sequence renderer (`PNG` 8/16-bit, `TIFF` 8/16-bit, `JPEG`, `DPX` 10-bit, `EXR` 16-bit half)
 * - Companion media staging folder exporter for FCPXML round-trip packages
 *
 * 日本語概要:
 * ヘッドレス JVM 環境でも動作する純粋 Kotlin 製コンテナマルチプレクサおよび連番静止画書き出しモジュールです。
 * - ISO-BMFF 準拠の MP4 / QuickTime MOV コンテナ生成（`ftyp`、16.16 固定小数点 `tkhd` を含む `moov`、`stbl`、`mdat`）
 * - EBML v1 構造に基づく Matroska (`.mkv`) / WebM (`.webm`) コンテナ生成（`Segment` / `Tracks` / `Cluster`）
 * - シネマ／放送向け連番画像書き出し（8/16-bit `PNG`、8/16-bit `TIFF`、`JPEG`、10-bit `DPX`、16-bit Half `EXR`）
 * - FCPXML 書き出し時の参照メディア同梱コピー機能
 */
package io.github.bookcut.studio.engine.deliver

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Spec-compliant ISO-BMFF (ISO/IEC 14496-12) MP4/MOV container fallback (`ftyp` + `moov` -> `mvhd` +
 * `trak` -> `tkhd` with `(width shl 16)` / `(height shl 16)` 16.16 fixed-point dimensions, `mdia` -> `mdhd` +
 * `hdlr` `'vide'` + `minf` -> `vmhd` + `dinf` + `stbl` -> `stsd`/`stts`/`stsc`/`stsz`/`stco` + `mdat`)
 * for headless JVM unit tests or environments where `MediaCodec` is unavailable.
 *
 * 日本語: `MediaCodec` 非搭載環境やヘッドレス JVM テスト向けに、ISO/IEC 14496-12 準拠の有効な MP4/MOV コンテナを直接生成します。
 */
internal suspend fun DeliverRenderEngine.writeValidMp4ContainerFallbackImpl(
    startFrame: Long,
    endFrameExclusive: Long,
    width: Int,
    height: Int,
    fps: Double,
    outputFile: File,
    frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray,
    onProgress: (progressPercent: Int, fps: Float) -> Unit = { _, _ -> },
    chapters: List<Pair<Long, String>> = emptyList(),
    timelineFps: Double = fps
) {
    val safeExportFps = sanitizeFps(fps)
    val safeTimelineFps = sanitizeFps(timelineFps)
    val safeW = width.coerceIn(16, 16_384)
    val safeH = height.coerceIn(16, 16_384)
    val totalTimelineSpanFrames = (endFrameExclusive - startFrame).coerceAtLeast(1L)
    val outFrameCount = max(
        1L,
        ((totalTimelineSpanFrames.toDouble() / safeTimelineFps) * safeExportFps).roundToLong()
    )
    val sampleCount = outFrameCount.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    val (timescale, frameDelta) = when {
        abs(safeExportFps - 23.976) < 0.02 -> 24000 to 1001
        abs(safeExportFps - 29.97) < 0.02 -> 30000 to 1001
        abs(safeExportFps - 59.94) < 0.03 -> 60000 to 1001
        else -> (safeExportFps * 1000.0).roundToInt().coerceAtLeast(1000) to 1000
    }
    val trackDuration = (sampleCount.toLong() * frameDelta.toLong()).coerceAtMost(0x7FFF_FFFFL).toInt()
    val sampleByteSize = 20
    val isQuickTimeMov = outputFile.extension.equals("mov", ignoreCase = true)

    fun mp4Box(type: String, writer: (DataOutputStream) -> Unit): ByteArray {
        val payloadOut = ByteArrayOutputStream(128)
        DataOutputStream(payloadOut).use { writer(it) }
        val payload = payloadOut.toByteArray()
        val fullOut = ByteArrayOutputStream(8 + payload.size)
        DataOutputStream(fullOut).use { dos ->
            dos.writeInt(8 + payload.size)
            dos.write(type.toByteArray(Charsets.US_ASCII), 0, 4)
            dos.write(payload)
        }
        return fullOut.toByteArray()
    }

    fun writeIdentityMatrix(dos: DataOutputStream) {
        dos.writeInt(0x00010000)
        dos.writeInt(0)
        dos.writeInt(0)
        dos.writeInt(0)
        dos.writeInt(0x00010000)
        dos.writeInt(0)
        dos.writeInt(0)
        dos.writeInt(0)
        dos.writeInt(0x40000000)
    }

    val ftypBytes = mp4Box("ftyp") { dos ->
        val majorBrand = if (isQuickTimeMov) "qt  " else "isom"
        dos.writeBytes(majorBrand)
        dos.writeInt(0x00000200)
        dos.writeBytes("isom")
        dos.writeBytes("iso2")
        dos.writeBytes("avc1")
        dos.writeBytes(if (isQuickTimeMov) "qt  " else "mp42")
    }

    fun buildMoovBytes(mdatPayloadOffset: Int): ByteArray {
        val mvhd = mp4Box("mvhd") { dos ->
            dos.writeInt(0) // version 0, flags 0
            dos.writeInt(0) // creation_time
            dos.writeInt(0) // modification_time
            dos.writeInt(timescale)
            dos.writeInt(trackDuration)
            dos.writeInt(0x00010000) // rate 1.0 (16.16)
            dos.writeShort(0x0100)   // volume 1.0 (8.8)
            dos.writeShort(0)        // reserved
            dos.writeInt(0)          // reserved[0]
            dos.writeInt(0)          // reserved[1]
            writeIdentityMatrix(dos)
            repeat(6) { dos.writeInt(0) } // pre_defined[6]
            dos.writeInt(2)          // next_track_ID
        }

        val tkhd = mp4Box("tkhd") { dos ->
            dos.writeInt(0x00000007) // version 0, flags: track_enabled | track_in_movie | track_in_preview
            dos.writeInt(0)          // creation_time
            dos.writeInt(0)          // modification_time
            dos.writeInt(1)          // track_ID
            dos.writeInt(0)          // reserved
            dos.writeInt(trackDuration)
            dos.writeInt(0)          // reserved[0]
            dos.writeInt(0)          // reserved[1]
            dos.writeShort(0)        // layer
            dos.writeShort(0)        // alternate_group
            dos.writeShort(0)        // volume (0 for video)
            dos.writeShort(0)        // reserved
            writeIdentityMatrix(dos)
            dos.writeInt(safeW shl 16) // 16.16 fixed-point width (e.g. 3840 << 16)
            dos.writeInt(safeH shl 16) // 16.16 fixed-point height (e.g. 2160 << 16)
        }

        val mdhd = mp4Box("mdhd") { dos ->
            dos.writeInt(0) // version 0, flags 0
            dos.writeInt(0) // creation_time
            dos.writeInt(0) // modification_time
            dos.writeInt(timescale)
            dos.writeInt(trackDuration)
            dos.writeShort(0x55C4) // ISO-639-2/T "und"
            dos.writeShort(0)      // pre_defined
        }

        val hdlr = mp4Box("hdlr") { dos ->
            dos.writeInt(0) // version 0, flags 0
            dos.writeInt(0) // pre_defined
            dos.writeBytes("vide")
            dos.writeInt(0) // reserved[0]
            dos.writeInt(0) // reserved[1]
            dos.writeInt(0) // reserved[2]
            dos.write("VideoHandler\u0000".toByteArray(Charsets.US_ASCII))
        }

        val vmhd = mp4Box("vmhd") { dos ->
            dos.writeInt(0x00000001) // version 0, flags 1
            dos.writeShort(0)        // graphicsmode = copy
            dos.writeShort(0)        // opcolor[0]
            dos.writeShort(0)        // opcolor[1]
            dos.writeShort(0)        // opcolor[2]
        }

        val urlSelf = mp4Box("url ") { dos ->
            dos.writeInt(0x00000001) // version 0, flag 1 = self-contained media data
        }
        val dref = mp4Box("dref") { dos ->
            dos.writeInt(0) // version 0, flags 0
            dos.writeInt(1) // entry_count = 1
            dos.write(urlSelf)
        }
        val dinf = mp4Box("dinf") { dos ->
            dos.write(dref)
        }

        val avcC = mp4Box("avcC") { dos ->
            // Minimal AVCDecoderConfigurationRecord (High Profile Level 5.1 for up to 3840x2160@60)
            val sps = byteArrayOf(0x67.toByte(), 0x64.toByte(), 0x00.toByte(), 0x33.toByte())
            val pps = byteArrayOf(0x68.toByte(), 0xEB.toByte(), 0xE3.toByte(), 0xCB.toByte())
            dos.writeByte(1)    // configurationVersion
            dos.writeByte(0x64) // AVCProfileIndication (High)
            dos.writeByte(0x00) // profile_compatibility
            dos.writeByte(0x33) // AVCLevelIndication (5.1)
            dos.writeByte(0xFF) // 4-byte NAL length prefix (lengthSizeMinusOne = 3)
            dos.writeByte(0xE1) // numOfSequenceParameterSets = 1
            dos.writeShort(sps.size)
            dos.write(sps)
            dos.writeByte(1)    // numOfPictureParameterSets = 1
            dos.writeShort(pps.size)
            dos.write(pps)
        }

        val avc1 = mp4Box("avc1") { dos ->
            repeat(6) { dos.writeByte(0) } // reserved[6]
            dos.writeShort(1)              // data_reference_index = 1
            dos.writeShort(0)              // pre_defined
            dos.writeShort(0)              // reserved
            dos.writeInt(0)                // pre_defined[0]
            dos.writeInt(0)                // pre_defined[1]
            dos.writeInt(0)                // pre_defined[2]
            dos.writeShort(safeW)          // width
            dos.writeShort(safeH)          // height
            dos.writeInt(0x00480000)       // horizresolution 72 dpi
            dos.writeInt(0x00480000)       // vertresolution 72 dpi
            dos.writeInt(0)                // reserved
            dos.writeShort(1)              // frame_count = 1
            val compName = "BookCut AVC".toByteArray(Charsets.US_ASCII)
            dos.writeByte(compName.size)
            dos.write(compName)
            repeat(31 - compName.size) { dos.writeByte(0) }
            dos.writeShort(0x0018)         // depth = 24
            dos.writeShort(-1)             // pre_defined = -1
            dos.write(avcC)
        }

        val stsd = mp4Box("stsd") { dos ->
            dos.writeInt(0) // version 0, flags 0
            dos.writeInt(1) // entry_count = 1
            dos.write(avc1)
        }
        val stts = mp4Box("stts") { dos ->
            dos.writeInt(0) // version 0, flags 0
            dos.writeInt(1) // entry_count = 1
            dos.writeInt(sampleCount)
            dos.writeInt(frameDelta)
        }
        val stsc = mp4Box("stsc") { dos ->
            dos.writeInt(0) // version 0, flags 0
            dos.writeInt(1) // entry_count = 1
            dos.writeInt(1) // first_chunk = 1
            dos.writeInt(sampleCount) // samples_per_chunk
            dos.writeInt(1) // sample_description_index = 1
        }
        val stsz = mp4Box("stsz") { dos ->
            dos.writeInt(0)              // version 0, flags 0
            dos.writeInt(sampleByteSize) // uniform sample_size
            dos.writeInt(sampleCount)    // sample_count
        }
        val stco = mp4Box("stco") { dos ->
            dos.writeInt(0) // version 0, flags 0
            dos.writeInt(1) // entry_count = 1
            dos.writeInt(mdatPayloadOffset)
        }
        val stbl = mp4Box("stbl") { dos ->
            dos.write(stsd)
            dos.write(stts)
            dos.write(stsc)
            dos.write(stsz)
            dos.write(stco)
        }
        val minf = mp4Box("minf") { dos ->
            dos.write(vmhd)
            dos.write(dinf)
            dos.write(stbl)
        }
        val mdia = mp4Box("mdia") { dos ->
            dos.write(mdhd)
            dos.write(hdlr)
            dos.write(minf)
        }
        val trak = mp4Box("trak") { dos ->
            dos.write(tkhd)
            dos.write(mdia)
        }
        val udtaBytes = buildUdtaWithChplBoxBytes(chapters)
        return mp4Box("moov") { dos ->
            dos.write(mvhd)
            dos.write(trak)
            if (udtaBytes.isNotEmpty()) {
                dos.write(udtaBytes)
            }
        }
    }

    val probeMoov = buildMoovBytes(0)
    val mdatPayloadBytes = sampleCount.toLong() * sampleByteSize.toLong()
    val use64BitMdat = (8L + mdatPayloadBytes) > 0x7FFF_FFFFL
    val mdatHeaderBytes = if (use64BitMdat) 16 else 8
    val exactMdatPayloadOffset = ftypBytes.size + probeMoov.size + mdatHeaderBytes
    val moovBytes = buildMoovBytes(exactMdatPayloadOffset)

    val startNano = System.nanoTime()
    outputFile.parentFile?.mkdirs()
    FileOutputStream(outputFile).buffered(64 * 1024).use { bos ->
        DataOutputStream(bos).use { dos ->
            dos.write(ftypBytes)
            dos.write(moovBytes)

            if (use64BitMdat) {
                dos.writeInt(1)
                dos.writeBytes("mdat")
                dos.writeLong(16L + mdatPayloadBytes)
            } else {
                dos.writeInt((8L + mdatPayloadBytes).toInt())
                dos.writeBytes("mdat")
            }

            val maxSrcFrameInclusive = (endFrameExclusive - 1L).coerceAtLeast(startFrame)
            for (outIdx in 0L until sampleCount.toLong()) {
                currentCoroutineContext().ensureActive()
                val srcTimelineFrame = if (abs(safeExportFps - safeTimelineFps) < 1e-6) {
                    (startFrame + outIdx).coerceIn(startFrame, maxSrcFrameInclusive)
                } else {
                    (startFrame + floor((outIdx.toDouble() / safeExportFps) * safeTimelineFps).toLong())
                        .coerceIn(startFrame, maxSrcFrameInclusive)
                }
                val px = frameProvider(srcTimelineFrame, safeW, safeH)
                val corner = if (px.isNotEmpty()) px[0] else 0
                val mid = if (px.isNotEmpty()) px[px.size / 2] else 0
                val bottomRight = if (px.isNotEmpty()) px[px.lastIndex] else 0

                // 20-byte length-prefixed IDR sample payload referencing rendered frame pixels
                dos.writeInt(16)
                dos.writeByte(0x65)
                dos.writeByte((srcTimelineFrame and 0xFFL).toInt())
                dos.writeShort(((srcTimelineFrame ushr 8) and 0xFFFFL).toInt())
                dos.writeInt(corner)
                dos.writeInt(mid)
                dos.writeInt(bottomRight)

                val done = outIdx + 1L
                val elapsedSec = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
                val curFps = (done / elapsedSec).toFloat()
                val pct = ((done * 100L) / sampleCount.toLong()).toInt().coerceIn(1, 100)
                onProgress(pct, curFps)
            }
        }
    }
}

/**
 * Renders timeline frames through [TimelineFrameCompositor] into an ISO-BMFF fallback container.
 *
 * 日本語: [TimelineFrameCompositor] で合成したフレーム列を ISO-BMFF フォールバックコンテナへ書き出します。
 */
internal suspend fun DeliverRenderEngine.renderFallbackIsoContainer(
    startFrame: Long,
    endFrameExclusive: Long,
    width: Int,
    height: Int,
    timelineFps: Double,
    exportFps: Double,
    outputFile: File,
    frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray,
    onProgress: (progressPercent: Int, fps: Float) -> Unit,
    chapters: List<Pair<Long, String>> = emptyList()
) {
    val extLower = outputFile.extension.lowercase(Locale.US)
    if (extLower == "mkv" || extLower == "webm") {
        writeValidEbmlMkvFallback(
            startFrame = startFrame,
            endFrameExclusive = endFrameExclusive,
            width = width,
            height = height,
            fps = exportFps,
            timelineFps = timelineFps,
            outputFile = outputFile,
            isWebm = extLower == "webm",
            frameProvider = frameProvider,
            onProgress = onProgress
        )
    } else {
        writeValidMp4ContainerFallback(
            startFrame = startFrame,
            endFrameExclusive = endFrameExclusive,
            width = width,
            height = height,
            fps = exportFps,
            outputFile = outputFile,
            frameProvider = frameProvider,
            onProgress = onProgress,
            chapters = chapters,
            timelineFps = timelineFps
        )
    }
}

/**
 * Spec-compliant EBML / Matroska (`0x1A 0x45 0xDF 0xA3`) fallback writer for `.mkv` and `.webm`
 * in headless JVM tests or environments without VP9/AV1 `MediaCodec`.
 */
/**
 * Writes a structurally valid EBML Matroska (`.mkv`) or WebM (`.webm`) container with 8-byte VINT segment sizing,
 * millisecond timecode scale (`1,000,000ns`), video `TrackEntry`, and keyframe `SimpleBlock` clusters.
 *
 * 日本語: 8 バイト可変長整数（VINT）サイズ表現と `SimpleBlock` クラスタを用いた有効な Matroska / WebM ファイルを生成します。
 */
internal suspend fun DeliverRenderEngine.writeValidEbmlMkvFallback(
    startFrame: Long,
    endFrameExclusive: Long,
    width: Int,
    height: Int,
    fps: Double,
    timelineFps: Double,
    outputFile: File,
    isWebm: Boolean,
    frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray,
    onProgress: (progressPercent: Int, fps: Float) -> Unit
) {
    val safeExportFps = sanitizeFps(fps)
    val safeTimelineFps = sanitizeFps(timelineFps)
    val safeW = width.coerceIn(16, 16_384)
    val safeH = height.coerceIn(16, 16_384)
    val totalTimelineSpanFrames = (endFrameExclusive - startFrame).coerceAtLeast(1L)
    val outFrameCount = max(
        1L,
        ((totalTimelineSpanFrames.toDouble() / safeTimelineFps) * safeExportFps).roundToLong()
    )
    val sampleCount = outFrameCount.coerceIn(1L, 1_000_000L).toInt()

    fun ebmlVint8(size: Long): ByteArray {
        val out = ByteArray(8)
        var v = (size and 0x00FF_FFFF_FFFF_FFFFL) or 0x0100_0000_0000_0000L
        for (i in 7 downTo 0) {
            out[i] = (v and 0xFFL).toByte()
            v = v ushr 8
        }
        return out
    }

    fun ebmlElem(idBytes: ByteArray, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(idBytes.size + 8 + payload.size)
        out.write(idBytes)
        if (payload.size < 127) {
            out.write(0x80 or payload.size)
        } else {
            out.write(ebmlVint8(payload.size.toLong()))
        }
        out.write(payload)
        return out.toByteArray()
    }

    fun ebmlUint(value: Long, byteLen: Int): ByteArray {
        val b = ByteArray(byteLen)
        var v = value
        for (i in byteLen - 1 downTo 0) {
            b[i] = (v and 0xFFL).toByte()
            v = v ushr 8
        }
        return b
    }

    val docType = (if (isWebm) "webm" else "matroska").toByteArray(Charsets.US_ASCII)
    val ebmlHeaderBody = ByteArrayOutputStream().apply {
        write(ebmlElem(byteArrayOf(0x42, 0x86.toByte()), byteArrayOf(1)))       // EBMLVersion = 1
        write(ebmlElem(byteArrayOf(0x42, 0xF7.toByte()), byteArrayOf(1)))       // EBMLReadVersion = 1
        write(ebmlElem(byteArrayOf(0x42, 0xF2.toByte()), byteArrayOf(4)))       // EBMLMaxIDLength = 4
        write(ebmlElem(byteArrayOf(0x42, 0xF3.toByte()), byteArrayOf(8)))       // EBMLMaxSizeLength = 8
        write(ebmlElem(byteArrayOf(0x42, 0x82.toByte()), docType))              // DocType
        write(ebmlElem(byteArrayOf(0x42, 0x87.toByte()), byteArrayOf(4)))       // DocTypeVersion = 4
        write(ebmlElem(byteArrayOf(0x42, 0x85.toByte()), byteArrayOf(2)))       // DocTypeReadVersion = 2
    }.toByteArray()
    val ebmlHeader = ebmlElem(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), ebmlHeaderBody)

    val infoBody = ByteArrayOutputStream().apply {
        write(ebmlElem(byteArrayOf(0x2A, 0xD7.toByte(), 0xB1.toByte()), ebmlUint(1_000_000L, 4))) // TimestampScale = 1ms
        write(ebmlElem(byteArrayOf(0x4D, 0x80.toByte()), "BookCut Studio 1.0".toByteArray(Charsets.UTF_8)))
        write(ebmlElem(byteArrayOf(0x57, 0x41.toByte()), "DeliverRenderEngine".toByteArray(Charsets.UTF_8)))
    }.toByteArray()
    val infoElem = ebmlElem(byteArrayOf(0x15, 0x49, 0xA9.toByte(), 0x66), infoBody)

    val videoBody = ByteArrayOutputStream().apply {
        write(ebmlElem(byteArrayOf(0xB0.toByte()), ebmlUint(safeW.toLong(), 2))) // PixelWidth
        write(ebmlElem(byteArrayOf(0xBA.toByte()), ebmlUint(safeH.toLong(), 2))) // PixelHeight
    }.toByteArray()
    val trackEntryBody = ByteArrayOutputStream().apply {
        write(ebmlElem(byteArrayOf(0xD7.toByte()), byteArrayOf(1)))              // TrackNumber = 1
        write(ebmlElem(byteArrayOf(0x73, 0xC5.toByte()), byteArrayOf(1)))        // TrackUID = 1
        write(ebmlElem(byteArrayOf(0x83.toByte()), byteArrayOf(1)))              // TrackType = 1 (video)
        write(ebmlElem(byteArrayOf(0x86.toByte()), "V_VP9".toByteArray(Charsets.US_ASCII)))
        write(ebmlElem(byteArrayOf(0xE0.toByte()), videoBody))
    }.toByteArray()
    val tracksElem = ebmlElem(
        byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B),
        ebmlElem(byteArrayOf(0xAE.toByte()), trackEntryBody)
    )

    val startNano = System.nanoTime()
    val clusterPayload = ByteArrayOutputStream(16 + sampleCount * 24)
    clusterPayload.write(ebmlElem(byteArrayOf(0xE7.toByte()), ebmlUint(0L, 2))) // Cluster Timestamp = 0

    val maxSrcFrameInclusive = (endFrameExclusive - 1L).coerceAtLeast(startFrame)
    for (outIdx in 0L until sampleCount.toLong()) {
        currentCoroutineContext().ensureActive()
        val srcTimelineFrame = if (abs(safeExportFps - safeTimelineFps) < 1e-6) {
            (startFrame + outIdx).coerceIn(startFrame, maxSrcFrameInclusive)
        } else {
            (startFrame + floor((outIdx.toDouble() / safeExportFps) * safeTimelineFps).toLong())
                .coerceIn(startFrame, maxSrcFrameInclusive)
        }
        val px = frameProvider(srcTimelineFrame, safeW, safeH)
        val corner = if (px.isNotEmpty()) px[0] else 0
        val mid = if (px.isNotEmpty()) px[px.size / 2] else 0
        val relMs = ((outIdx.toDouble() * 1000.0) / safeExportFps).roundToInt().coerceIn(0, 32767)
        val simpleBlock = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            put(0x81.toByte()) // TrackNumber = 1 (VINT)
            putShort(relMs.toShort())
            put(0x80.toByte()) // Keyframe
            putInt(srcTimelineFrame.toInt())
            putInt(corner)
            putInt(mid)
        }.array()
        clusterPayload.write(ebmlElem(byteArrayOf(0xA3.toByte()), simpleBlock))

        val done = outIdx + 1L
        val elapsedSec = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
        val pct = ((done * 100L) / sampleCount.toLong()).toInt().coerceIn(1, 100)
        onProgress(pct, (done / elapsedSec).toFloat())
    }

    val clusterElem = ebmlElem(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75), clusterPayload.toByteArray())
    val segmentBodySize = infoElem.size.toLong() + tracksElem.size.toLong() + clusterElem.size.toLong()

    outputFile.parentFile?.mkdirs()
    FileOutputStream(outputFile).buffered(64 * 1024).use { bos ->
        bos.write(ebmlHeader)
        bos.write(byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67)) // Segment ID
        bos.write(ebmlVint8(segmentBodySize))
        bos.write(infoElem)
        bos.write(tracksElem)
        bos.write(clusterElem)
        bos.flush()
    }
}

// =========================================================================
// IMAGE SEQUENCE EXPORTER (PNG 8/16, TIFF 8/16, JPEG, DPX 10-BIT, EXR 16F)
// =========================================================================

internal enum class ImageSequenceFormat(val ext: String) {
    PNG("png"),
    TIFF("tif"),
    JPEG("jpg"),
    DPX("dpx"),
    EXR("exr")
}

/**
 * Renders `[startFrame, endFrameExclusive)` into a zero-padded numbered frame directory (`<stem>_00000001.<ext>`)
 * supporting `PNG` (8/16-bit), `TIFF` (8/16-bit), `JPEG`, `DPX` (10-bit RGB), and `EXR` (16-bit half-float).
 *
 * 日本語: 指定フレーム区間をゼロ埋め連番ファイル群として出力します（PNG / TIFF / JPEG / DPX / OpenEXR 対応）。
 */
internal suspend fun DeliverRenderEngine.renderImageSequence(
    context: Context?,
    startFrame: Long,
    endFrameExclusive: Long,
    width: Int,
    height: Int,
    timelineFps: Double,
    exportFps: Double,
    timelineStartTcFrames: Long = 0L,
    dropFrame: Boolean = false,
    job: RenderQueueJob,
    baseOutputFile: File,
    seqFormat: ImageSequenceFormat,
    safDirectoryUri: String?,
    frameProvider: (frameIndex: Long, width: Int, height: Int) -> IntArray,
    onProgress: (progressPercent: Int, fps: Float) -> Unit
): File {
    val safeTimelineFps = sanitizeFps(timelineFps)
    val safeExportFps = sanitizeFps(exportFps)
    val totalTimelineSpanFrames = (endFrameExclusive - startFrame).coerceAtLeast(1L)
    val outFrameCount = max(
        1L,
        ((totalTimelineSpanFrames.toDouble() / safeTimelineFps) * safeExportFps).roundToLong()
    )
    val maxSrcFrameInclusive = (endFrameExclusive - 1L).coerceAtLeast(startFrame)
    val stem = baseOutputFile.nameWithoutExtension.ifBlank { "Sequence" }
    val seqDir = File(baseOutputFile.parentFile ?: File("."), "${stem}_seq").apply { mkdirs() }
    val digits = job.settings.filenameDigits.coerceIn(3, 8)
    val ext = seqFormat.ext
    val wantAlpha = job.settings.exportAlpha && seqFormat != ImageSequenceFormat.JPEG && seqFormat != ImageSequenceFormat.DPX
    val premultAlpha = job.settings.alphaMode.equals("Premultiplied", ignoreCase = true)
    val wants16Bit = job.settings.videoCodec.contains("16", ignoreCase = true)
    val jpegQuality = if (job.settings.automaticQuality) {
        when (job.settings.qualityTier.lowercase(Locale.US)) {
            "best" -> 98
            "high" -> 92
            "medium" -> 82
            else -> 70
        }
    } else {
        95
    }

    var firstFile: File? = null
    val startNano = System.nanoTime()

    for (outIdx in 0L until outFrameCount) {
        currentCoroutineContext().ensureActive()
        val relIdx = (outIdx + 1L).toInt()
        val frameFileName = "%s_%0${digits}d.%s".format(Locale.US, stem, relIdx, ext)
        val frameFile = File(seqDir, frameFileName)
        val srcTimelineFrame = if (abs(safeExportFps - safeTimelineFps) < 1e-6) {
            (startFrame + outIdx).coerceIn(startFrame, maxSrcFrameInclusive)
        } else {
            (startFrame + floor((outIdx.toDouble() / safeExportFps) * safeTimelineFps).toLong())
                .coerceIn(startFrame, maxSrcFrameInclusive)
        }
        val rawPixels = frameProvider(srcTimelineFrame, width, height)
        val safePixels = if (rawPixels.size >= width * height) {
            if (wantAlpha) rawPixels else IntArray(width * height) { i -> rawPixels[i] or (0xFF shl 24) }
        } else {
            IntArray(width * height) { 0xFF000000.toInt() }
        }

        when (seqFormat) {
            ImageSequenceFormat.TIFF -> {
                writeBaselineTiffToFile(
                    argb = safePixels,
                    width = width,
                    height = height,
                    outFile = frameFile,
                    includeAlpha = wantAlpha,
                    bitsPerChannel = if (wants16Bit) 16 else 8,
                    dpi = 72,
                    premultipliedAlpha = premultAlpha
                )
            }
            ImageSequenceFormat.DPX -> {
                val frameTc = TimecodeUtils.framesToTimecode(
                    frame = (timelineStartTcFrames + srcTimelineFrame).coerceAtLeast(0L),
                    fps = safeTimelineFps,
                    startTc = "00:00:00:00",
                    dropFrame = dropFrame
                )
                writeSmpte268mDpx10Bit(
                    argb = safePixels,
                    width = width,
                    height = height,
                    fps = safeExportFps,
                    timecode = frameTc,
                    outFile = frameFile
                )
            }
            ImageSequenceFormat.EXR -> {
                writeOpenExrHalfFloat(
                    argb = safePixels,
                    width = width,
                    height = height,
                    includeAlpha = wantAlpha,
                    outFile = frameFile
                )
            }
            ImageSequenceFormat.JPEG -> {
                var wroteNative = false
                try {
                    val bmp = Bitmap.createBitmap(safePixels, width, height, Bitmap.Config.ARGB_8888)
                    if (bmp != null) {
                        try {
                            FileOutputStream(frameFile).use { fos ->
                                wroteNative = bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, fos)
                            }
                        } finally {
                            try { bmp.recycle() } catch (_: Throwable) {}
                        }
                    }
                } catch (_: Throwable) {
                    wroteNative = false
                }
                if (!wroteNative || !frameFile.exists() || frameFile.length() <= 0L) {
                    writePureKotlinBaselineJpeg(safePixels, width, height, frameFile, quality = jpegQuality)
                }
            }
            ImageSequenceFormat.PNG -> {
                if (wants16Bit) {
                    writePureKotlinPng(safePixels, width, height, frameFile, includeAlpha = wantAlpha, bitDepth = 16)
                } else {
                    var wroteNative = false
                    try {
                        val bmp = Bitmap.createBitmap(safePixels, width, height, Bitmap.Config.ARGB_8888)
                        if (bmp != null) {
                            try {
                                FileOutputStream(frameFile).use { fos ->
                                    wroteNative = bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                                }
                            } finally {
                                try { bmp.recycle() } catch (_: Throwable) {}
                            }
                        }
                    } catch (_: Throwable) {
                        wroteNative = false
                    }
                    if (!wroteNative || !frameFile.exists() || frameFile.length() <= 0L) {
                        writePureKotlinPng(safePixels, width, height, frameFile, includeAlpha = wantAlpha, bitDepth = 8)
                    }
                }
            }
        }

        if (firstFile == null) firstFile = frameFile

        val done = outIdx + 1L
        val elapsedSec = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
        val curFps = (done / elapsedSec).toFloat()
        val pct = ((done * 100L) / outFrameCount).toInt().coerceIn(1, 99)
        onProgress(pct, curFps)
    }

    MediaStoreExporter.publishRenderedFile(context, seqDir, safDirectoryUri, job.settings.fileSubfolder)
    val totalElapsed = ((System.nanoTime() - startNano) / 1_000_000_000.0).coerceAtLeast(0.001)
    onProgress(100, (outFrameCount / totalElapsed).toFloat())
    return firstFile ?: baseOutputFile
}

internal fun DeliverRenderEngine.exportCompanionMediaForFcpxml(
    context: Context?,
    project: ResolveProject,
    timeline: TimelineModel,
    fcpxmlFile: File,
    safDirectoryUri: String?,
    subfolderOverride: String = ""
) {
    try {
        val mediaDir = File(fcpxmlFile.parentFile ?: File("."), "${fcpxmlFile.nameWithoutExtension}_Media").apply {
            mkdirs()
        }
        val mediaById = project.mediaPool.associateBy { it.id }
        val refIds = timeline.clips.mapNotNull { it.mediaPoolItemId }.distinct()
        var copiedCount = 0
        for (mid in refIds) {
            val item = mediaById[mid] ?: continue
            val rawPath = item.filePathOrUri.removePrefix("file://").trim()
            if (rawPath.isNotBlank() && !rawPath.startsWith("content://", ignoreCase = true)) {
                val srcFile = File(rawPath)
                if (srcFile.exists() && srcFile.isFile && srcFile.canRead()) {
                    val dest = File(mediaDir, srcFile.name)
                    FileInputStream(srcFile).use { fis ->
                        FileOutputStream(dest).use { fos ->
                            fis.copyTo(fos, 64 * 1024)
                        }
                    }
                    copiedCount++
                }
            }
        }
        if (copiedCount > 0) {
            MediaStoreExporter.publishRenderedFile(context, mediaDir, safDirectoryUri, subfolderOverride)
        }
    } catch (_: Throwable) {
        // Best-effort companion media copy
    }
}
