/**
 * BookCut Studio — ISO-BMFF / QuickTime Binary Atom Post-Muxing (`chpl`, `tx3g`, `.mov` Linear PCM)
 *
 * Performs spec-compliant binary ISO Base Media File Format (`ISO/IEC 14496-12`) & QuickTime atom
 * transformations after hardware `MediaMuxer` completion:
 * - Marker-based chapter filtering, YouTube timestamp list generation, and Nero `moov > udta > chpl`
 *   FullBox v1 (`100ns` big-endian timestamps + UTF-8 Japanese/English chapter titles)
 * - 3GPP TS 26.245 UTF-8 Timed Text (`'sbtl'` handler, `'nmhd'`, `'tx3g'` + `'ftab'` font table)
 *   embedded subtitle track muxing via an appended EOF `'mdat'` and 64-bit `'co64'` chunk table
 * - QuickTime `.mov` uncompressed 16-bit (`'sowt'`) & 24-bit (`'in24'`) Linear PCM audio track injection
 * - Automatic recursive `stco` (32-bit) / `co64` (64-bit) chunk-offset adjustment whenever `moov`
 *   grows ahead of an existing `mdat` payload
 *
 * 日本語概要:
 * BookCut Studio における ISO-BMFF（MP4）および QuickTime（MOV）バイナリアトム後処理モジュールです。
 * - タイムラインマーカーからのチャプター抽出、YouTube 用チャプター文字列生成、および Nero 形式
 *   `moov > udta > chpl` アトム（100ns 単位ビッグエンディアン時刻＋UTF-8 日本語／英語タイトル）の注入
 * - 3GPP TS 26.245 準拠の埋め込み字幕トラック（`'sbtl'` ハンドラ、`'tx3g'` サンプル記述、`'co64'` オフセット）追加
 * - QuickTime `.mov` コンテナへの非圧縮 16-bit (`'sowt'`) / 24-bit (`'in24'`) リニア PCM 音声トラック注入
 * - `moov` サイズ変更時に後続 `mdat` を参照する全トラックの `stco` / `co64` チャンクオフセットを自動補正
 */
package io.github.bookcut.studio.engine.deliver

import android.content.Context
import android.media.MediaMuxer
import io.github.bookcut.studio.core.model.MarkerModel
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Returns timeline markers within `[startFrame, endFrameExclusive)` matching [markerColorFilter]
 * (`"All"` or empty matches all colors; otherwise case-insensitive match on [MarkerModel.color]),
 * sorted monotonically by `frameId`.
 *
 * 日本語: 指定フレーム範囲内で [markerColorFilter] に一致するチャプター用タイムラインマーカーを昇順で抽出します。
 */
internal fun DeliverRenderEngine.filterChapterMarkersImpl(
    timeline: TimelineModel,
    startFrame: Long,
    endFrameExclusive: Long,
    markerColorFilter: String
): List<MarkerModel> {
    val safeEnd = max(startFrame + 1L, endFrameExclusive)
    val normFilter = markerColorFilter.trim()
    val matchAll = normFilter.isEmpty() || normFilter.equals("All", ignoreCase = true)
    return timeline.markers
        .filter { m ->
            m.frameId in startFrame until safeEnd &&
                (matchAll || m.color.trim().equals(normFilter, ignoreCase = true))
        }
        .sortedBy { it.frameId }
}

/**
 * Formats matching timeline markers within `[startFrame, endFrameExclusive)` as YouTube description
 * chapter lines (`MM:SS Title`, or `H:MM:SS Title` when >= 1 hour) relative to [startFrame].
 *
 * 日本語: タイムラインマーカーを YouTube 概要欄準拠のチャプターリスト文字列（`00:00 Intro` 補完対応）へ変換します。
 */
internal fun DeliverRenderEngine.formatYouTubeChaptersTextImpl(
    timeline: TimelineModel,
    startFrame: Long,
    endFrameExclusive: Long,
    fps: Double,
    markerColorFilter: String
): String {
    val safeFps = sanitizeFps(fps)
    val matching = filterChapterMarkers(timeline, startFrame, endFrameExclusive, markerColorFilter)
    if (matching.isEmpty()) return ""

    val lastRelFrames = (matching.last().frameId - startFrame).coerceAtLeast(0L)
    val useHoursColumn = floor(lastRelFrames.toDouble() / safeFps + 1e-6).toLong() >= 3600L
    val firstRelFrames = (matching.first().frameId - startFrame).coerceAtLeast(0L)
    val firstRelSec = floor(firstRelFrames.toDouble() / safeFps + 1e-6).toLong()

    val formattedLines = ArrayList<String>(matching.size + 1)
    if (firstRelSec > 0L) {
        formattedLines.add(if (useHoursColumn) "0:00:00 Intro" else "00:00 Intro")
    }

    matching.forEachIndexed { idx, marker ->
        val relFrames = (marker.frameId - startFrame).coerceAtLeast(0L)
        val totalSec = floor(relFrames.toDouble() / safeFps + 1e-6).toLong().coerceAtLeast(0L)
        val hh = totalSec / 3600L
        val mm = (totalSec % 3600L) / 60L
        val ss = totalSec % 60L
        val tsStr = if (useHoursColumn || hh > 0L) {
            "%d:%02d:%02d".format(Locale.US, hh, mm, ss)
        } else {
            "%02d:%02d".format(Locale.US, mm, ss)
        }
        val title = marker.name.trim()
            .ifBlank { marker.note.trim() }
            .ifBlank { "Chapter ${idx + 1}" }
        formattedLines.add("$tsStr $title")
    }
    return formattedLines.joinToString("\n")
}

internal fun DeliverRenderEngine.collectTimelineChapters100ns(
    timeline: TimelineModel,
    startFrame: Long,
    endFrameExclusive: Long,
    fps: Double,
    markerColorFilter: String
): List<Pair<Long, String>> {
    val safeFps = sanitizeFps(fps)
    val matching = filterChapterMarkers(timeline, startFrame, endFrameExclusive, markerColorFilter)
    if (matching.isEmpty()) return emptyList()
    val firstRelFrames = (matching.first().frameId - startFrame).coerceAtLeast(0L)
    val firstRelSec = floor(firstRelFrames.toDouble() / safeFps + 1e-6).toLong()
    val result = ArrayList<Pair<Long, String>>(matching.size + 1)
    if (firstRelSec > 0L) {
        result.add(0L to "Intro")
    }
    matching.forEachIndexed { idx, marker ->
        val relFrames = (marker.frameId - startFrame).coerceAtLeast(0L)
        val ts100ns = ((relFrames.toDouble() / safeFps) * 10_000_000.0).roundToLong().coerceAtLeast(0L)
        val title = marker.name.trim()
            .ifBlank { marker.note.trim() }
            .ifBlank { "Chapter ${idx + 1}" }
        result.add(ts100ns to title)
    }
    return result
}

internal fun DeliverRenderEngine.truncateUtf8BytesCleanly(text: String, maxBytes: Int = 255): ByteArray {
    val raw = text.toByteArray(Charsets.UTF_8)
    if (raw.size <= maxBytes) return raw
    var len = maxBytes.coerceAtLeast(0)
    while (len > 0 && (raw[len].toInt() and 0xC0) == 0x80) {
        len--
    }
    return raw.copyOf(len)
}

internal fun DeliverRenderEngine.buildNeroChplBoxBytes(chapters: List<Pair<Long, String>>): ByteArray {
    val sorted = chapters.sortedBy { it.first.coerceAtLeast(0L) }.take(255)
    if (sorted.isEmpty()) return ByteArray(0)
    val encodedTitles = sorted.map { (ts, title) ->
        ts.coerceAtLeast(0L) to truncateUtf8BytesCleanly(title, 255)
    }
    val payloadBytes = 9 + encodedTitles.sumOf { (_, bytes) -> 9 + bytes.size }
    val boxSize = 8 + payloadBytes
    val out = ByteArrayOutputStream(boxSize)
    DataOutputStream(out).use { dos ->
        dos.writeInt(boxSize)
        dos.writeBytes("chpl")
        dos.writeByte(1) // FullBox version = 1 (64-bit 100ns timestamps)
        dos.writeByte(0) // flags[0]
        dos.writeByte(0) // flags[1]
        dos.writeByte(0) // flags[2]
        dos.writeByte(0) // reserved = 0
        dos.writeInt(encodedTitles.size) // big-endian chapter count (00 00 00 <count> for 1..255)
        for ((ts100ns, titleUtf8) in encodedTitles) {
            dos.writeLong(ts100ns)
            dos.writeByte(titleUtf8.size)
            if (titleUtf8.isNotEmpty()) {
                dos.write(titleUtf8)
            }
        }
    }
    return out.toByteArray()
}

internal fun DeliverRenderEngine.buildUdtaWithChplBoxBytes(chapters: List<Pair<Long, String>>): ByteArray {
    val chpl = buildNeroChplBoxBytes(chapters)
    if (chpl.isEmpty()) return ByteArray(0)
    val out = ByteArrayOutputStream(8 + chpl.size)
    DataOutputStream(out).use { dos ->
        dos.writeInt(8 + chpl.size)
        dos.writeBytes("udta")
        dos.write(chpl)
    }
    return out.toByteArray()
}

internal data class IsoBoxSlice(
    val offset: Int,
    val headerLen: Int,
    val size: Int,
    val type: String
)

internal fun DeliverRenderEngine.readUint32Be(buf: ByteArray, offset: Int): Long =
    ((buf[offset].toLong() and 0xFFL) shl 24) or
        ((buf[offset + 1].toLong() and 0xFFL) shl 16) or
        ((buf[offset + 2].toLong() and 0xFFL) shl 8) or
        (buf[offset + 3].toLong() and 0xFFL)

internal fun DeliverRenderEngine.readInt64Be(buf: ByteArray, offset: Int): Long =
    (readUint32Be(buf, offset) shl 32) or readUint32Be(buf, offset + 4)

internal fun DeliverRenderEngine.writeInt32Be(buf: ByteArray, offset: Int, value: Int) {
    buf[offset] = ((value ushr 24) and 0xFF).toByte()
    buf[offset + 1] = ((value ushr 16) and 0xFF).toByte()
    buf[offset + 2] = ((value ushr 8) and 0xFF).toByte()
    buf[offset + 3] = (value and 0xFF).toByte()
}

internal fun DeliverRenderEngine.writeInt64Be(buf: ByteArray, offset: Int, value: Long) {
    writeInt32Be(buf, offset, (value ushr 32).toInt())
    writeInt32Be(buf, offset + 4, value.toInt())
}

internal fun DeliverRenderEngine.parseChildBoxes(buf: ByteArray, start: Int = 0, end: Int = buf.size): List<IsoBoxSlice> {
    val boxes = ArrayList<IsoBoxSlice>()
    var pos = start
    while (pos + 8 <= end) {
        val size32 = readUint32Be(buf, pos)
        val type = String(buf, pos + 4, 4, Charsets.ISO_8859_1)
        val hdrAndLen: Pair<Int, Int> = when {
            size32 == 1L -> {
                if (pos + 16 > end) break
                val size64 = readInt64Be(buf, pos + 8)
                if (size64 < 16L || pos.toLong() + size64 > end.toLong()) break
                16 to size64.toInt()
            }
            size32 == 0L -> 8 to (end - pos)
            size32 >= 8L && pos.toLong() + size32 <= end.toLong() -> 8 to size32.toInt()
            else -> break
        }
        boxes.add(IsoBoxSlice(pos, hdrAndLen.first, hdrAndLen.second, type))
        pos += hdrAndLen.second
    }
    return boxes
}

internal fun DeliverRenderEngine.adjustChunkOffsetsInBoxRange(
    moovBuf: ByteArray,
    start: Int,
    end: Int,
    moovEndOriginal: Long,
    deltaBytes: Long
) {
    for (box in parseChildBoxes(moovBuf, start, end)) {
        val pStart = box.offset + box.headerLen
        val pEnd = box.offset + box.size
        when (box.type) {
            "trak", "mdia", "minf", "stbl" -> {
                adjustChunkOffsetsInBoxRange(moovBuf, pStart, pEnd, moovEndOriginal, deltaBytes)
            }
            "stco" -> {
                if (pStart + 8 <= pEnd) {
                    val maxEntries = (pEnd - (pStart + 8)) / 4
                    val count = readUint32Be(moovBuf, pStart + 4).coerceIn(0L, maxEntries.toLong()).toInt()
                    for (i in 0 until count) {
                        val entryOff = pStart + 8 + i * 4
                        val orig = readUint32Be(moovBuf, entryOff)
                        if (orig >= moovEndOriginal) {
                            writeInt32Be(moovBuf, entryOff, (orig + deltaBytes).toInt())
                        }
                    }
                }
            }
            "co64" -> {
                if (pStart + 8 <= pEnd) {
                    val maxEntries = (pEnd - (pStart + 8)) / 8
                    val count = readUint32Be(moovBuf, pStart + 4).coerceIn(0L, maxEntries.toLong()).toInt()
                    for (i in 0 until count) {
                        val entryOff = pStart + 8 + i * 8
                        val orig = readInt64Be(moovBuf, entryOff)
                        if (orig >= moovEndOriginal) {
                            writeInt64Be(moovBuf, entryOff, orig + deltaBytes)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Injects an ISO-BMFF `moov > udta > chpl` (Nero UTF-8 Chapter List FullBox v1, `100ns` big-endian
 * timestamps + UTF-8 Japanese/English titles) into an existing `.mp4` or `.mov` file, automatically
 * shifting `stco` / `co64` chunk offsets whenever `mdat` appears after `moov`.
 *
 * 日本語: 既存の `.mp4` / `.mov` コンテナへ Nero 形式 `moov > udta > chpl` チャプターアトムを注入し、
 * `moov` 拡張に伴い後続 `mdat` を指す `stco` / `co64` チャンクオフセットを自動補正します。
 */
internal fun DeliverRenderEngine.injectMp4ChplAtomIfNeededImpl(
    mp4File: File,
    chapters: List<Pair<Long, String>>
) {
    if (chapters.isEmpty() || !mp4File.exists()) return
    val fileLen = mp4File.length()
    if (fileLen < 16L) return

    val chplBox = buildNeroChplBoxBytes(chapters)
    if (chplBox.isEmpty()) return

    var moovOffset = -1L
    var moovHeaderLen = 8
    var moovOrigSize = 0L

    RandomAccessFile(mp4File, "r").use { raf ->
        var pos = 0L
        val hdr8 = ByteArray(8)
        while (pos + 8L <= fileLen) {
            raf.seek(pos)
            raf.readFully(hdr8)
            val size32 = readUint32Be(hdr8, 0)
            val type = String(hdr8, 4, 4, Charsets.ISO_8859_1)
            val hdrLen: Int
            val boxSize: Long
            when {
                size32 == 1L -> {
                    if (pos + 16L > fileLen) break
                    hdrLen = 16
                    boxSize = raf.readLong()
                }
                size32 == 0L -> {
                    hdrLen = 8
                    boxSize = fileLen - pos
                }
                size32 >= 8L -> {
                    hdrLen = 8
                    boxSize = size32
                }
                else -> break
            }
            if (boxSize < hdrLen.toLong() || pos + boxSize > fileLen) break
            if (type == "moov") {
                moovOffset = pos
                moovHeaderLen = hdrLen
                moovOrigSize = boxSize
                break
            }
            pos += boxSize
        }

        if (moovOffset < 0L || moovOrigSize - moovHeaderLen > 128L * 1024L * 1024L) return

        val moovPayloadLen = (moovOrigSize - moovHeaderLen).toInt().coerceAtLeast(0)
        val moovPayload = ByteArray(moovPayloadLen)
        if (moovPayloadLen > 0) {
            raf.seek(moovOffset + moovHeaderLen)
            raf.readFully(moovPayload)
        }

        val moovChildren = parseChildBoxes(moovPayload)
        val rebuiltMoovBody = ByteArrayOutputStream(moovPayload.size + chplBox.size + 16)
        var handledUdta = false
        for (child in moovChildren) {
            if (child.type == "udta" && !handledUdta) {
                handledUdta = true
                val udtaChildren = parseChildBoxes(
                    moovPayload,
                    child.offset + child.headerLen,
                    child.offset + child.size
                )
                val udtaBody = ByteArrayOutputStream(child.size + chplBox.size)
                for (uChild in udtaChildren) {
                    if (uChild.type != "chpl") {
                        udtaBody.write(moovPayload, uChild.offset, uChild.size)
                    }
                }
                udtaBody.write(chplBox)
                val udtaBytes = udtaBody.toByteArray()
                DataOutputStream(rebuiltMoovBody).let { dos ->
                    dos.writeInt(8 + udtaBytes.size)
                    dos.writeBytes("udta")
                    dos.write(udtaBytes)
                    dos.flush()
                }
            } else {
                rebuiltMoovBody.write(moovPayload, child.offset, child.size)
            }
        }
        if (!handledUdta) {
            DataOutputStream(rebuiltMoovBody).let { dos ->
                dos.writeInt(8 + chplBox.size)
                dos.writeBytes("udta")
                dos.write(chplBox)
                dos.flush()
            }
        }

        val newMoovBodyBytes = rebuiltMoovBody.toByteArray()
        val newMoovOut = ByteArrayOutputStream(8 + newMoovBodyBytes.size)
        DataOutputStream(newMoovOut).use { dos ->
            dos.writeInt(8 + newMoovBodyBytes.size)
            dos.writeBytes("moov")
            dos.write(newMoovBodyBytes)
        }
        val newMoovBytes = newMoovOut.toByteArray()
        val moovEndOriginal = moovOffset + moovOrigSize
        val deltaBytes = newMoovBytes.size.toLong() - moovOrigSize
        if (deltaBytes != 0L) {
            adjustChunkOffsetsInBoxRange(
                moovBuf = newMoovBytes,
                start = 8,
                end = newMoovBytes.size,
                moovEndOriginal = moovEndOriginal,
                deltaBytes = deltaBytes
            )
        }

        val tmpFile = File(mp4File.parentFile ?: File("."), "${mp4File.name}.chpl_tmp")
        try {
            FileOutputStream(tmpFile).buffered(64 * 1024).use { bos ->
                val copyBuf = ByteArray(64 * 1024)
                // 1. Bytes before moov
                var remBefore = moovOffset
                raf.seek(0L)
                while (remBefore > 0L) {
                    val n = raf.read(copyBuf, 0, min(copyBuf.size.toLong(), remBefore).toInt())
                    if (n <= 0) break
                    bos.write(copyBuf, 0, n)
                    remBefore -= n.toLong()
                }
                // 2. Updated moov with udta > chpl
                bos.write(newMoovBytes)
                // 3. Bytes after original moov (e.g., mdat)
                var remAfter = fileLen - moovEndOriginal
                if (remAfter > 0L) {
                    raf.seek(moovEndOriginal)
                    while (remAfter > 0L) {
                        val n = raf.read(copyBuf, 0, min(copyBuf.size.toLong(), remAfter).toInt())
                        if (n <= 0) break
                        bos.write(copyBuf, 0, n)
                        remAfter -= n.toLong()
                    }
                }
                bos.flush()
            }
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
    }

    val tmpFile = File(mp4File.parentFile ?: File("."), "${mp4File.name}.chpl_tmp")
    if (tmpFile.exists() && tmpFile.length() > 0L) {
        if (!tmpFile.renameTo(mp4File)) {
            tmpFile.copyTo(mp4File, overwrite = true)
            runCatching { tmpFile.delete() }
        }
    }
}

internal class Tx3gTimedSample(
    val durationTicks: Int,
    val payload: ByteArray
)

internal fun DeliverRenderEngine.isSubtitleHandlerTrack(buf: ByteArray, trakBox: IsoBoxSlice): Boolean {
    val trakChildren = parseChildBoxes(buf, trakBox.offset + trakBox.headerLen, trakBox.offset + trakBox.size)
    for (c1 in trakChildren) {
        if (c1.type == "mdia") {
            val mdiaChildren = parseChildBoxes(buf, c1.offset + c1.headerLen, c1.offset + c1.size)
            for (c2 in mdiaChildren) {
                if (c2.type == "hdlr") {
                    val pStart = c2.offset + c2.headerLen
                    val pEnd = c2.offset + c2.size
                    if (pStart + 12 <= pEnd) {
                        val handler = String(buf, pStart + 8, 4, Charsets.ISO_8859_1)
                        if (handler == "sbtl") return true
                    }
                }
            }
        }
    }
    return false
}

/**
 * Injects a spec-compliant ISO-BMFF / 3GPP TS 26.245 UTF-8 Timed Text track (`trak` with `'sbtl'`
 * handler, `'nmhd'`, `'tx3g'` sample description + `'ftab'` font table, and `'co64'` absolute file
 * offset pointing into an appended EOF `'mdat'` box) into an existing `.mp4` or `.mov` container.
 *
 * - When `moov` follows the primary `mdat` (`MediaMuxer` layout `[ftyp][mdat][moov]`), all existing
 *   `avc1`/`hvc1`/`mp4a` chunk offsets remain 100% untouched.
 * - When `moov` precedes the primary `mdat` (`[ftyp][moov][mdat]`), existing `stco`/`co64` offsets
 *   after `moov` are shifted cleanly by `deltaBytes` while the secondary `tx3g` `mdat` is appended at EOF.
 *
 * 日本語: 3GPP TS 26.245 準拠の UTF-8 字幕トラック (`'sbtl'` / `'tx3g'`) を EOF 追記 `'mdat'` と `'co64'` で多重化します。
 */
internal fun DeliverRenderEngine.injectMp4EmbeddedCaptionsTrackIfNeededImpl(
    mp4File: File,
    timeline: TimelineModel,
    startFrame: Long,
    endFrameExclusive: Long,
    fps: Double
) {
    if (!mp4File.exists()) return
    val origFileLen = mp4File.length()
    if (origFileLen < 16L) return

    val safeFps = sanitizeFps(fps)
    val safeEnd = max(startFrame + 1L, endFrameExclusive)

    val explicitSubTracks = timeline.tracks.filter { it.type == TrackType.SUBTITLE }
    val activeStTrack = if (explicitSubTracks.isNotEmpty()) {
        explicitSubTracks.firstOrNull { it.isEnabled } ?: return
    } else {
        null
    }

    val overlappingCues = timeline.clips
        .filter {
            it.trackType == TrackType.SUBTITLE &&
                (activeStTrack == null || it.trackIndex == activeStTrack.index) &&
                it.enabled &&
                it.recordEndFrame > startFrame &&
                it.recordStartFrame < safeEnd &&
                it.properties.textContent.ifBlank { it.name }.trim().isNotEmpty()
        }
        .sortedWith(compareBy<TimelineClip> { it.recordStartFrame }.thenBy { it.properties.subtitleRegion })

    if (overlappingCues.isEmpty()) return

    // Partition [startFrame, safeEnd) into contiguous timed-text segments (empty 0x0000 samples clear gaps!)
    val boundarySet = java.util.TreeSet<Long>()
    boundarySet.add(startFrame)
    boundarySet.add(safeEnd)
    for (cue in overlappingCues) {
        boundarySet.add(cue.recordStartFrame.coerceIn(startFrame, safeEnd))
        boundarySet.add(cue.recordEndFrame.coerceIn(startFrame, safeEnd))
    }
    val boundaries = boundarySet.toList()
    if (boundaries.size < 2) return

    val mergedSegments = ArrayList<Pair<Long, String>>()
    for (i in 0 until boundaries.size - 1) {
        val segStart = boundaries[i]
        val segEnd = boundaries[i + 1]
        val durFrames = segEnd - segStart
        if (durFrames <= 0L) continue
        val activeInSeg = overlappingCues.filter { c ->
            c.recordStartFrame <= segStart && c.recordEndFrame >= segEnd
        }
        val text = if (activeInSeg.isEmpty()) {
            ""
        } else {
            activeInSeg
                .sortedBy { it.properties.subtitleRegion }
                .joinToString("\n") { it.properties.textContent.ifBlank { it.name }.trim() }
        }
        val prev = mergedSegments.lastOrNull()
        if (prev != null && prev.second == text) {
            mergedSegments[mergedSegments.lastIndex] = (prev.first + durFrames) to text
        } else {
            mergedSegments.add(durFrames to text)
        }
    }
    if (mergedSegments.isEmpty()) return

    val subTimescale = (safeFps * 1000.0).roundToInt().coerceAtLeast(1000)
    val timedSamples = mergedSegments.map { (durFrames, captionText) ->
        val utf8 = if (captionText.isEmpty()) ByteArray(0) else truncateUtf8BytesCleanly(captionText, 65_535)
        val samplePayload = ByteArray(2 + utf8.size)
        samplePayload[0] = ((utf8.size ushr 8) and 0xFF).toByte()
        samplePayload[1] = (utf8.size and 0xFF).toByte()
        if (utf8.isNotEmpty()) {
            System.arraycopy(utf8, 0, samplePayload, 2, utf8.size)
        }
        val durTicks = (durFrames * 1000L).coerceIn(1L, 0x7FFF_FFFFL).toInt()
        Tx3gTimedSample(durationTicks = durTicks, payload = samplePayload)
    }
    val totalSubDurationTicks = timedSamples.sumOf { it.durationTicks.toLong() }.coerceIn(1L, 0x7FFF_FFFFL).toInt()

    val tx3gPayloadBytesLen = timedSamples.sumOf { it.payload.size }
    val tx3gMdatBoxOut = ByteArrayOutputStream(8 + tx3gPayloadBytesLen)
    DataOutputStream(tx3gMdatBoxOut).use { dos ->
        dos.writeInt(8 + tx3gPayloadBytesLen)
        dos.writeBytes("mdat")
        for (s in timedSamples) {
            dos.write(s.payload)
        }
    }
    val tx3gMdatBoxBytes = tx3gMdatBoxOut.toByteArray()

    fun mp4BoxLocal(type: String, writer: (DataOutputStream) -> Unit): ByteArray {
        val bodyOut = ByteArrayOutputStream(128)
        DataOutputStream(bodyOut).use { writer(it) }
        val body = bodyOut.toByteArray()
        val fullOut = ByteArrayOutputStream(8 + body.size)
        DataOutputStream(fullOut).use { dos ->
            dos.writeInt(8 + body.size)
            dos.write(type.toByteArray(Charsets.US_ASCII), 0, 4)
            dos.write(body)
        }
        return fullOut.toByteArray()
    }

    var moovOffset = -1L
    var moovHeaderLen = 8
    var moovOrigSize = 0L

    RandomAccessFile(mp4File, "r").use { raf ->
        var pos = 0L
        val hdr8 = ByteArray(8)
        while (pos + 8L <= origFileLen) {
            raf.seek(pos)
            raf.readFully(hdr8)
            val size32 = readUint32Be(hdr8, 0)
            val type = String(hdr8, 4, 4, Charsets.ISO_8859_1)
            val hdrLen: Int
            val boxSize: Long
            when {
                size32 == 1L -> {
                    if (pos + 16L > origFileLen) break
                    hdrLen = 16
                    boxSize = raf.readLong()
                }
                size32 == 0L -> {
                    hdrLen = 8
                    boxSize = origFileLen - pos
                }
                size32 >= 8L -> {
                    hdrLen = 8
                    boxSize = size32
                }
                else -> break
            }
            if (boxSize < hdrLen.toLong() || pos + boxSize > origFileLen) break
            if (type == "moov") {
                moovOffset = pos
                moovHeaderLen = hdrLen
                moovOrigSize = boxSize
                break
            }
            pos += boxSize
        }

        if (moovOffset < 0L || moovOrigSize - moovHeaderLen > 128L * 1024L * 1024L) return

        val moovPayloadLen = (moovOrigSize - moovHeaderLen).toInt().coerceAtLeast(0)
        val workingMoov = ByteArray(moovPayloadLen)
        if (moovPayloadLen > 0) {
            raf.seek(moovOffset + moovHeaderLen)
            raf.readFully(workingMoov)
        }

        val allMoovChildren = parseChildBoxes(workingMoov)
        val retainedChildren = allMoovChildren.filterNot { it.type == "trak" && isSubtitleHandlerTrack(workingMoov, it) }

        var movieTimescale = subTimescale.toLong()
        var movieDuration = 0L
        var mvhdNextTrackPos = -1
        var existingNextTrackId = 2
        var maxExistingTrackId = 1
        var videoWidth16 = 1920 shl 16
        var videoHeight16 = 1080 shl 16

        for (child in retainedChildren) {
            val pStart = child.offset + child.headerLen
            val pEnd = child.offset + child.size
            if (child.type == "mvhd" && pStart + 4 <= pEnd) {
                val ver = workingMoov[pStart].toInt() and 0xFF
                if (ver == 1 && pStart + 112 <= pEnd) {
                    movieTimescale = readUint32Be(workingMoov, pStart + 20).coerceAtLeast(1L)
                    movieDuration = readInt64Be(workingMoov, pStart + 24).coerceAtLeast(0L)
                    mvhdNextTrackPos = pStart + 108
                    existingNextTrackId = readUint32Be(workingMoov, mvhdNextTrackPos).toInt()
                } else if (ver == 0 && pStart + 100 <= pEnd) {
                    movieTimescale = readUint32Be(workingMoov, pStart + 12).coerceAtLeast(1L)
                    movieDuration = readUint32Be(workingMoov, pStart + 16).coerceAtLeast(0L)
                    mvhdNextTrackPos = pStart + 96
                    existingNextTrackId = readUint32Be(workingMoov, mvhdNextTrackPos).toInt()
                }
            } else if (child.type == "trak") {
                for (tChild in parseChildBoxes(workingMoov, pStart, pEnd)) {
                    if (tChild.type == "tkhd") {
                        val tpStart = tChild.offset + tChild.headerLen
                        val tpEnd = tChild.offset + tChild.size
                        if (tpStart + 4 <= tpEnd) {
                            val tVer = workingMoov[tpStart].toInt() and 0xFF
                            if (tVer == 1 && tpStart + 96 <= tpEnd) {
                                val tid = readUint32Be(workingMoov, tpStart + 20).toInt()
                                if (tid > maxExistingTrackId) maxExistingTrackId = tid
                                val w16 = readUint32Be(workingMoov, tpStart + 88).toInt()
                                val h16 = readUint32Be(workingMoov, tpStart + 92).toInt()
                                if (w16 > 0 && h16 > 0) {
                                    videoWidth16 = w16
                                    videoHeight16 = h16
                                }
                            } else if (tVer == 0 && tpStart + 84 <= tpEnd) {
                                val tid = readUint32Be(workingMoov, tpStart + 12).toInt()
                                if (tid > maxExistingTrackId) maxExistingTrackId = tid
                                val w16 = readUint32Be(workingMoov, tpStart + 76).toInt()
                                val h16 = readUint32Be(workingMoov, tpStart + 80).toInt()
                                if (w16 > 0 && h16 > 0) {
                                    videoWidth16 = w16
                                    videoHeight16 = h16
                                }
                            }
                        }
                    }
                }
            }
        }

        val sbtlTrackId = max(maxExistingTrackId + 1, existingNextTrackId).coerceAtLeast(2)
        if (mvhdNextTrackPos >= 0) {
            writeInt32Be(workingMoov, mvhdNextTrackPos, sbtlTrackId + 1)
        }

        val spanFrames = (safeEnd - startFrame).coerceAtLeast(1L)
        val tkhdDuration = if (movieDuration > 0L) {
            movieDuration.coerceAtMost(0x7FFF_FFFFL).toInt()
        } else {
            ((spanFrames.toDouble() / safeFps) * movieTimescale.toDouble())
                .roundToLong()
                .coerceIn(1L, 0x7FFF_FFFFL)
                .toInt()
        }
        val subBoxHeightPx = (((videoHeight16 ushr 16).coerceAtLeast(180)) / 6).coerceIn(30, 1080)
        val subBoxWidthPx = (videoWidth16 ushr 16).coerceIn(160, 7680)

        fun buildSbtlTrakBytes(tx3gChunkOffset: Long): ByteArray {
            val tkhd = mp4BoxLocal("tkhd") { dos ->
                dos.writeInt(0x00000007) // version 0, flags: track_enabled | in_movie | in_preview
                dos.writeInt(0)          // creation_time
                dos.writeInt(0)          // modification_time
                dos.writeInt(sbtlTrackId)
                dos.writeInt(0)          // reserved
                dos.writeInt(tkhdDuration)
                dos.writeInt(0)          // reserved[0]
                dos.writeInt(0)          // reserved[1]
                dos.writeShort(-1)       // layer (-1 = above video)
                dos.writeShort(2)        // alternate_group (2 = subtitle group)
                dos.writeShort(0)        // volume = 0
                dos.writeShort(0)        // reserved
                dos.writeInt(0x00010000)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0x00010000)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0x40000000)
                dos.writeInt(subBoxWidthPx shl 16)
                dos.writeInt(subBoxHeightPx shl 16)
            }

            val mdhd = mp4BoxLocal("mdhd") { dos ->
                dos.writeInt(0) // version 0, flags 0
                dos.writeInt(0) // creation_time
                dos.writeInt(0) // modification_time
                dos.writeInt(subTimescale)
                dos.writeInt(totalSubDurationTicks)
                dos.writeShort(0x55C4) // ISO-639-2/T "und"
                dos.writeShort(0)
            }

            val hdlr = mp4BoxLocal("hdlr") { dos ->
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeBytes("sbtl")
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.write("SubtitleHandler\u0000".toByteArray(Charsets.US_ASCII))
            }

            val nmhd = mp4BoxLocal("nmhd") { dos ->
                dos.writeInt(0) // version 0, flags 0
            }

            val urlSelf = mp4BoxLocal("url ") { dos ->
                dos.writeInt(0x00000001)
            }
            val dref = mp4BoxLocal("dref") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.write(urlSelf)
            }
            val dinf = mp4BoxLocal("dinf") { dos ->
                dos.write(dref)
            }

            val fontNameUtf8 = "Sans-Serif".toByteArray(Charsets.UTF_8)
            val ftab = mp4BoxLocal("ftab") { dos ->
                dos.writeShort(1) // entry-count = 1
                dos.writeShort(1) // font-ID = 1
                dos.writeByte(fontNameUtf8.size)
                dos.write(fontNameUtf8)
            }

            val tx3gEntry = mp4BoxLocal("tx3g") { dos ->
                repeat(6) { dos.writeByte(0) } // reserved[6]
                dos.writeShort(1)              // data_reference_index = 1
                dos.writeInt(0)                // displayFlags = 0
                dos.writeByte(1)               // horizontal-justification = 1 (center)
                dos.writeByte(-1)              // vertical-justification = -1 (bottom)
                dos.writeInt(0x00000000)       // background-color-rgba (transparent by default)
                // BoxRecord (top, left, bottom, right)
                dos.writeShort(0)
                dos.writeShort(0)
                dos.writeShort(subBoxHeightPx)
                dos.writeShort(subBoxWidthPx)
                // StyleRecord (startChar, endChar, font-ID, face-style-flags, font-size, text-color-rgba)
                dos.writeShort(0)
                dos.writeShort(0)
                dos.writeShort(1)
                dos.writeByte(0)
                dos.writeByte(24)
                dos.writeInt(0xFFFFFFFF.toInt())
                dos.write(ftab)
            }

            val stsd = mp4BoxLocal("stsd") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.write(tx3gEntry)
            }
            val stts = mp4BoxLocal("stts") { dos ->
                dos.writeInt(0)
                dos.writeInt(timedSamples.size)
                for (s in timedSamples) {
                    dos.writeInt(1)
                    dos.writeInt(s.durationTicks)
                }
            }
            val stsc = mp4BoxLocal("stsc") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.writeInt(1)                 // first_chunk = 1
                dos.writeInt(timedSamples.size) // samples_per_chunk = all timed samples in 1 contiguous chunk
                dos.writeInt(1)                 // sample_description_index = 1
            }
            val stsz = mp4BoxLocal("stsz") { dos ->
                dos.writeInt(0)
                dos.writeInt(0) // variable sample_size = 0
                dos.writeInt(timedSamples.size)
                for (s in timedSamples) {
                    dos.writeInt(s.payload.size)
                }
            }
            val co64 = mp4BoxLocal("co64") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.writeLong(tx3gChunkOffset)
            }
            val stbl = mp4BoxLocal("stbl") { dos ->
                dos.write(stsd)
                dos.write(stts)
                dos.write(stsc)
                dos.write(stsz)
                dos.write(co64)
            }
            val minf = mp4BoxLocal("minf") { dos ->
                dos.write(nmhd)
                dos.write(dinf)
                dos.write(stbl)
            }
            val mdia = mp4BoxLocal("mdia") { dos ->
                dos.write(mdhd)
                dos.write(hdlr)
                dos.write(minf)
            }
            return mp4BoxLocal("trak") { dos ->
                dos.write(tkhd)
                dos.write(mdia)
            }
        }

        val probeSbtlTrak = buildSbtlTrakBytes(0L)
        val newMoovBodySize = retainedChildren.sumOf { it.size } + probeSbtlTrak.size
        val newMoovTotalSize = 8 + newMoovBodySize
        val moovEndOriginal = moovOffset + moovOrigSize
        val deltaBytes = newMoovTotalSize.toLong() - moovOrigSize

        if (deltaBytes != 0L) {
            for (child in retainedChildren) {
                if (child.type == "trak") {
                    adjustChunkOffsetsInBoxRange(
                        moovBuf = workingMoov,
                        start = child.offset + child.headerLen,
                        end = child.offset + child.size,
                        moovEndOriginal = moovEndOriginal,
                        deltaBytes = deltaBytes
                    )
                }
            }
        }

        // Secondary tx3g mdat is written at EOF (`origFileLen + deltaBytes`), with 8-byte header
        val tx3gMdatPayloadOffset = origFileLen + deltaBytes + 8L
        val finalSbtlTrak = buildSbtlTrakBytes(tx3gMdatPayloadOffset)

        val rebuiltMoovBody = ByteArrayOutputStream(newMoovBodySize)
        var insertedSbtl = false
        for (child in retainedChildren) {
            if (!insertedSbtl && child.type == "udta") {
                rebuiltMoovBody.write(finalSbtlTrak)
                insertedSbtl = true
            }
            rebuiltMoovBody.write(workingMoov, child.offset, child.size)
        }
        if (!insertedSbtl) {
            rebuiltMoovBody.write(finalSbtlTrak)
        }

        val newMoovBodyBytes = rebuiltMoovBody.toByteArray()
        val newMoovOut = ByteArrayOutputStream(8 + newMoovBodyBytes.size)
        DataOutputStream(newMoovOut).use { dos ->
            dos.writeInt(8 + newMoovBodyBytes.size)
            dos.writeBytes("moov")
            dos.write(newMoovBodyBytes)
        }
        val newMoovBytes = newMoovOut.toByteArray()

        val tmpFile = File(mp4File.parentFile ?: File("."), "${mp4File.name}.sbtl_tmp")
        try {
            FileOutputStream(tmpFile).buffered(64 * 1024).use { bos ->
                val copyBuf = ByteArray(64 * 1024)
                // 1. Bytes before moov (e.g. ftyp + primary mdat when moov is at EOF — untouched!)
                var remBefore = moovOffset
                raf.seek(0L)
                while (remBefore > 0L) {
                    val n = raf.read(copyBuf, 0, min(copyBuf.size.toLong(), remBefore).toInt())
                    if (n <= 0) break
                    bos.write(copyBuf, 0, n)
                    remBefore -= n.toLong()
                }
                // 2. Updated moov with new sbtl/tx3g trak
                bos.write(newMoovBytes)
                // 3. Bytes after original moov (e.g. primary mdat when moov preceded mdat)
                var remAfter = origFileLen - moovEndOriginal
                if (remAfter > 0L) {
                    raf.seek(moovEndOriginal)
                    while (remAfter > 0L) {
                        val n = raf.read(copyBuf, 0, min(copyBuf.size.toLong(), remAfter).toInt())
                        if (n <= 0) break
                        bos.write(copyBuf, 0, n)
                        remAfter -= n.toLong()
                    }
                }
                // 4. Secondary mdat containing tx3g UTF-8 timed-text samples at EOF
                bos.write(tx3gMdatBoxBytes)
                bos.flush()
            }
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
    }

    val tmpFile = File(mp4File.parentFile ?: File("."), "${mp4File.name}.sbtl_tmp")
    if (tmpFile.exists() && tmpFile.length() > 0L) {
        if (!tmpFile.renameTo(mp4File)) {
            tmpFile.copyTo(mp4File, overwrite = true)
            runCatching { tmpFile.delete() }
        }
    }
}

internal fun DeliverRenderEngine.isAudioHandlerTrack(buf: ByteArray, trakBox: IsoBoxSlice): Boolean {
    val trakChildren = parseChildBoxes(buf, trakBox.offset + trakBox.headerLen, trakBox.offset + trakBox.size)
    for (c1 in trakChildren) {
        if (c1.type == "mdia") {
            val mdiaChildren = parseChildBoxes(buf, c1.offset + c1.headerLen, c1.offset + c1.size)
            for (c2 in mdiaChildren) {
                if (c2.type == "hdlr") {
                    val pStart = c2.offset + c2.headerLen
                    val pEnd = c2.offset + c2.size
                    if (pStart + 12 <= pEnd) {
                        val handler = String(buf, pStart + 8, 4, Charsets.ISO_8859_1)
                        if (handler == "soun") return true
                    }
                }
            }
        }
    }
    return false
}

/**
 * Injects a genuine QuickTime Linear PCM audio track (`'sowt'` 16-bit LE or `'in24'` 24-bit LE with
 * `'wave'` -> `'frma'` + `'enda'` little-endian atom) and streaming PCM `'mdat'` payload into a `.mov` master.
 */
/**
 * Replaces compressed AAC audio inside a QuickTime `.mov` master with true uncompressed 16-bit (`sowt`)
 * or 24-bit (`in24`) Little-Endian Linear PCM (`lpcm`) streamed directly from the Fairlight mix engine,
 * appending a dedicated PCM `mdat` at EOF and updating `moov` track/chunk tables atomically.
 *
 * 日本語: QuickTime `.mov` マスターに対して、Fairlight ミキサーからストリーミング出力された非圧縮 16-bit (`sowt`)
 * または 24-bit (`in24`) リニア PCM 音声トラックを EOF `mdat` として追記し、`moov` アトムを再構築します。
 */
internal suspend fun DeliverRenderEngine.injectMovLinearPcmAudioTrackIfNeeded(
    context: Context?,
    movFile: File,
    project: ResolveProject,
    timeline: TimelineModel,
    job: RenderQueueJob,
    startFrame: Long,
    endFrameExclusive: Long,
    fps: Double
) {
    if (!movFile.exists()) return
    val origFileLen = movFile.length()
    if (origFileLen < 16L) return

    val safeFps = sanitizeFps(fps)
    val totalTimelineFrames = (endFrameExclusive - startFrame).coerceAtLeast(1L)
    val sampleRate = job.settings.audioSampleRate.coerceIn(8000, 96_000)
    val pcmBits = if (job.settings.audioBitDepth >= 24) 24 else 16
    val bytesPerSample = pcmBits / 8
    val numChannels = 2
    val bytesPerFrame = numChannels * bytesPerSample
    val onlyTrackIdx = parseSelectedAudioTrackIndex(job.settings.outputAudioSource)
    val skipMasterBus = shouldSkipMasterBusForOutputSource(job.settings.outputAudioSource)

    val gainScale = if (job.settings.normalizeAudioOnExport) {
        measureExportNormalizationGainLinear(
            context = context,
            project = project,
            timeline = timeline,
            startFrame = startFrame,
            totalFrames = totalTimelineFrames,
            fps = safeFps,
            targetLufs = job.settings.normalizeTargetLufs,
            onlyTrackIndex = onlyTrackIdx,
            skipMasterBus = skipMasterBus
        )
    } else {
        1.0f
    }

    val maxPcmFrames = ((Int.MAX_VALUE - 64) / bytesPerFrame).toLong()
    val totalAudioFrames = (((totalTimelineFrames.toDouble() / safeFps) * sampleRate.toDouble()).roundToLong())
        .coerceIn(256L, maxPcmFrames)
    val pcmPayloadBytesLen = totalAudioFrames * bytesPerFrame.toLong()
    val use64BitPcmMdat = (8L + pcmPayloadBytesLen) > 0x7FFF_FFFFL
    val pcmMdatHeaderLen = if (use64BitPcmMdat) 16L else 8L

    fun mp4BoxLocal(type: String, writer: (DataOutputStream) -> Unit): ByteArray {
        val bodyOut = ByteArrayOutputStream(128)
        DataOutputStream(bodyOut).use { writer(it) }
        val body = bodyOut.toByteArray()
        val fullOut = ByteArrayOutputStream(8 + body.size)
        DataOutputStream(fullOut).use { dos ->
            dos.writeInt(8 + body.size)
            dos.write(type.toByteArray(Charsets.US_ASCII), 0, 4)
            dos.write(body)
        }
        return fullOut.toByteArray()
    }

    var moovOffset = -1L
    var moovHeaderLen = 8
    var moovOrigSize = 0L

    RandomAccessFile(movFile, "r").use { raf ->
        var pos = 0L
        val hdr8 = ByteArray(8)
        while (pos + 8L <= origFileLen) {
            raf.seek(pos)
            raf.readFully(hdr8)
            val size32 = readUint32Be(hdr8, 0)
            val type = String(hdr8, 4, 4, Charsets.ISO_8859_1)
            val hdrLen: Int
            val boxSize: Long
            when {
                size32 == 1L -> {
                    if (pos + 16L > origFileLen) break
                    hdrLen = 16
                    boxSize = raf.readLong()
                }
                size32 == 0L -> {
                    hdrLen = 8
                    boxSize = origFileLen - pos
                }
                size32 >= 8L -> {
                    hdrLen = 8
                    boxSize = size32
                }
                else -> break
            }
            if (boxSize < hdrLen.toLong() || pos + boxSize > origFileLen) break
            if (type == "moov") {
                moovOffset = pos
                moovHeaderLen = hdrLen
                moovOrigSize = boxSize
                break
            }
            pos += boxSize
        }

        if (moovOffset < 0L || moovOrigSize - moovHeaderLen > 128L * 1024L * 1024L) return

        val moovPayloadLen = (moovOrigSize - moovHeaderLen).toInt().coerceAtLeast(0)
        val workingMoov = ByteArray(moovPayloadLen)
        if (moovPayloadLen > 0) {
            raf.seek(moovOffset + moovHeaderLen)
            raf.readFully(workingMoov)
        }

        val allMoovChildren = parseChildBoxes(workingMoov)
        val retainedChildren = allMoovChildren.filterNot { it.type == "trak" && isAudioHandlerTrack(workingMoov, it) }

        var movieTimescale = sampleRate.toLong()
        var movieDuration = 0L
        var mvhdNextTrackPos = -1
        var existingNextTrackId = 2
        var maxExistingTrackId = 1

        for (child in retainedChildren) {
            val pStart = child.offset + child.headerLen
            val pEnd = child.offset + child.size
            if (child.type == "mvhd" && pStart + 4 <= pEnd) {
                val ver = workingMoov[pStart].toInt() and 0xFF
                if (ver == 1 && pStart + 112 <= pEnd) {
                    movieTimescale = readUint32Be(workingMoov, pStart + 20).coerceAtLeast(1L)
                    movieDuration = readInt64Be(workingMoov, pStart + 24).coerceAtLeast(0L)
                    mvhdNextTrackPos = pStart + 108
                    existingNextTrackId = readUint32Be(workingMoov, mvhdNextTrackPos).toInt()
                } else if (ver == 0 && pStart + 100 <= pEnd) {
                    movieTimescale = readUint32Be(workingMoov, pStart + 12).coerceAtLeast(1L)
                    movieDuration = readUint32Be(workingMoov, pStart + 16).coerceAtLeast(0L)
                    mvhdNextTrackPos = pStart + 96
                    existingNextTrackId = readUint32Be(workingMoov, mvhdNextTrackPos).toInt()
                }
            } else if (child.type == "trak") {
                for (tChild in parseChildBoxes(workingMoov, pStart, pEnd)) {
                    if (tChild.type == "tkhd") {
                        val tpStart = tChild.offset + tChild.headerLen
                        val tpEnd = tChild.offset + tChild.size
                        if (tpStart + 4 <= tpEnd) {
                            val tVer = workingMoov[tpStart].toInt() and 0xFF
                            val tid = if (tVer == 1 && tpStart + 24 <= tpEnd) {
                                readUint32Be(workingMoov, tpStart + 20).toInt()
                            } else if (tVer == 0 && tpStart + 16 <= tpEnd) {
                                readUint32Be(workingMoov, tpStart + 12).toInt()
                            } else {
                                1
                            }
                            if (tid > maxExistingTrackId) maxExistingTrackId = tid
                        }
                    }
                }
            }
        }

        val audioTrackId = max(maxExistingTrackId + 1, existingNextTrackId).coerceAtLeast(2)
        if (mvhdNextTrackPos >= 0) {
            writeInt32Be(workingMoov, mvhdNextTrackPos, audioTrackId + 1)
        }

        val tkhdDuration = if (movieDuration > 0L) {
            movieDuration.coerceAtMost(0x7FFF_FFFFL).toInt()
        } else {
            ((totalTimelineFrames.toDouble() / safeFps) * movieTimescale.toDouble())
                .roundToLong()
                .coerceIn(1L, 0x7FFF_FFFFL)
                .toInt()
        }

        fun buildPcmTrakBytes(pcmChunkOffset: Long): ByteArray {
            val tkhd = mp4BoxLocal("tkhd") { dos ->
                dos.writeInt(0x00000007) // version 0, enabled | in_movie | in_preview
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(audioTrackId)
                dos.writeInt(0)
                dos.writeInt(tkhdDuration)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeShort(0)        // layer
                dos.writeShort(1)        // alternate_group
                dos.writeShort(0x0100)   // volume = 1.0 (8.8 fixed-point)
                dos.writeShort(0)
                dos.writeInt(0x00010000)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0x00010000)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0x40000000)
                dos.writeInt(0)
                dos.writeInt(0)
            }

            val mdhd = mp4BoxLocal("mdhd") { dos ->
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(sampleRate)
                dos.writeInt(totalAudioFrames.coerceAtMost(0x7FFF_FFFFL).toInt())
                dos.writeShort(0x55C4)
                dos.writeShort(0)
            }

            val hdlr = mp4BoxLocal("hdlr") { dos ->
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeBytes("soun")
                dos.writeInt(0)
                dos.writeInt(0)
                dos.writeInt(0)
                dos.write("SoundHandler\u0000".toByteArray(Charsets.US_ASCII))
            }

            val smhd = mp4BoxLocal("smhd") { dos ->
                dos.writeInt(0)   // version 0, flags 0
                dos.writeShort(0) // balance = 0.0
                dos.writeShort(0) // reserved
            }

            val urlSelf = mp4BoxLocal("url ") { dos ->
                dos.writeInt(0x00000001)
            }
            val dref = mp4BoxLocal("dref") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.write(urlSelf)
            }
            val dinf = mp4BoxLocal("dinf") { dos ->
                dos.write(dref)
            }

            val fixedSampleRate1616 = (sampleRate.coerceAtMost(65535)) shl 16
            val pcmSampleEntry = if (pcmBits == 24) {
                val frma = mp4BoxLocal("frma") { dos ->
                    dos.writeBytes("in24")
                }
                val enda = mp4BoxLocal("enda") { dos ->
                    dos.writeShort(1) // 1 = little-endian 24-bit PCM
                }
                val wave = mp4BoxLocal("wave") { dos ->
                    dos.write(frma)
                    dos.write(enda)
                    dos.writeInt(8)
                    dos.writeInt(0)
                }
                mp4BoxLocal("in24") { dos ->
                    repeat(6) { dos.writeByte(0) }
                    dos.writeShort(1) // data_reference_index = 1
                    dos.writeShort(1) // QuickTime Sound Sample Description v1
                    dos.writeShort(0)
                    dos.writeInt(0)
                    dos.writeShort(numChannels)
                    dos.writeShort(24)
                    dos.writeShort(0)
                    dos.writeShort(0)
                    dos.writeInt(fixedSampleRate1616)
                    dos.writeInt(1)               // samplesPerPacket
                    dos.writeInt(bytesPerSample)  // bytesPerPacket
                    dos.writeInt(bytesPerFrame)   // bytesPerFrame
                    dos.writeInt(bytesPerSample)  // bytesPerSample
                    dos.write(wave)
                }
            } else {
                mp4BoxLocal("sowt") { dos ->
                    repeat(6) { dos.writeByte(0) }
                    dos.writeShort(1) // data_reference_index = 1
                    dos.writeShort(0) // QuickTime Sound Sample Description v0
                    dos.writeShort(0)
                    dos.writeInt(0)
                    dos.writeShort(numChannels)
                    dos.writeShort(16)
                    dos.writeShort(0)
                    dos.writeShort(0)
                    dos.writeInt(fixedSampleRate1616)
                }
            }

            val stsd = mp4BoxLocal("stsd") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.write(pcmSampleEntry)
            }
            val sampleCountInt = totalAudioFrames.coerceAtMost(0x7FFF_FFFFL).toInt()
            val stts = mp4BoxLocal("stts") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.writeInt(sampleCountInt)
                dos.writeInt(1)
            }
            val stsc = mp4BoxLocal("stsc") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.writeInt(1)
                dos.writeInt(sampleCountInt)
                dos.writeInt(1)
            }
            val stsz = mp4BoxLocal("stsz") { dos ->
                dos.writeInt(0)
                dos.writeInt(bytesPerFrame)
                dos.writeInt(sampleCountInt)
            }
            val co64 = mp4BoxLocal("co64") { dos ->
                dos.writeInt(0)
                dos.writeInt(1)
                dos.writeLong(pcmChunkOffset)
            }
            val stbl = mp4BoxLocal("stbl") { dos ->
                dos.write(stsd)
                dos.write(stts)
                dos.write(stsc)
                dos.write(stsz)
                dos.write(co64)
            }
            val minf = mp4BoxLocal("minf") { dos ->
                dos.write(smhd)
                dos.write(dinf)
                dos.write(stbl)
            }
            val mdia = mp4BoxLocal("mdia") { dos ->
                dos.write(mdhd)
                dos.write(hdlr)
                dos.write(minf)
            }
            return mp4BoxLocal("trak") { dos ->
                dos.write(tkhd)
                dos.write(mdia)
            }
        }

        val probePcmTrak = buildPcmTrakBytes(0L)
        val newMoovBodySize = retainedChildren.sumOf { it.size } + probePcmTrak.size
        val newMoovTotalSize = 8 + newMoovBodySize
        val moovEndOriginal = moovOffset + moovOrigSize
        val deltaBytes = newMoovTotalSize.toLong() - moovOrigSize

        if (deltaBytes != 0L) {
            for (child in retainedChildren) {
                if (child.type == "trak") {
                    adjustChunkOffsetsInBoxRange(
                        moovBuf = workingMoov,
                        start = child.offset + child.headerLen,
                        end = child.offset + child.size,
                        moovEndOriginal = moovEndOriginal,
                        deltaBytes = deltaBytes
                    )
                }
            }
        }

        val pcmMdatPayloadOffset = origFileLen + deltaBytes + pcmMdatHeaderLen
        val finalPcmTrak = buildPcmTrakBytes(pcmMdatPayloadOffset)

        val rebuiltMoovBody = ByteArrayOutputStream(newMoovBodySize)
        var insertedAudio = false
        for (child in retainedChildren) {
            if (!insertedAudio && child.type == "udta") {
                rebuiltMoovBody.write(finalPcmTrak)
                insertedAudio = true
            }
            rebuiltMoovBody.write(workingMoov, child.offset, child.size)
        }
        if (!insertedAudio) {
            rebuiltMoovBody.write(finalPcmTrak)
        }

        val newMoovBodyBytes = rebuiltMoovBody.toByteArray()
        val newMoovOut = ByteArrayOutputStream(8 + newMoovBodyBytes.size)
        DataOutputStream(newMoovOut).use { dos ->
            dos.writeInt(8 + newMoovBodyBytes.size)
            dos.writeBytes("moov")
            dos.write(newMoovBodyBytes)
        }
        val newMoovBytes = newMoovOut.toByteArray()

        val tmpFile = File(movFile.parentFile ?: File("."), "${movFile.name}.lpcm_tmp")
        val dspSession = FairlightDspEngine.DspRenderSession()
        val chunkBytes = ByteArray(AUDIO_STREAM_CHUNK_FRAMES * bytesPerFrame)
        try {
            FileOutputStream(tmpFile).buffered(64 * 1024).use { bos ->
                val copyBuf = ByteArray(64 * 1024)
                var remBefore = moovOffset
                raf.seek(0L)
                while (remBefore > 0L) {
                    val n = raf.read(copyBuf, 0, min(copyBuf.size.toLong(), remBefore).toInt())
                    if (n <= 0) break
                    bos.write(copyBuf, 0, n)
                    remBefore -= n.toLong()
                }
                bos.write(newMoovBytes)
                var remAfter = origFileLen - moovEndOriginal
                if (remAfter > 0L) {
                    raf.seek(moovEndOriginal)
                    while (remAfter > 0L) {
                        val n = raf.read(copyBuf, 0, min(copyBuf.size.toLong(), remAfter).toInt())
                        if (n <= 0) break
                        bos.write(copyBuf, 0, n)
                        remAfter -= n.toLong()
                    }
                }

                val mdatHdrOut = ByteArrayOutputStream(16)
                DataOutputStream(mdatHdrOut).use { dos ->
                    if (use64BitPcmMdat) {
                        dos.writeInt(1)
                        dos.writeBytes("mdat")
                        dos.writeLong(16L + pcmPayloadBytesLen)
                    } else {
                        dos.writeInt((8L + pcmPayloadBytesLen).toInt())
                        dos.writeBytes("mdat")
                    }
                }
                bos.write(mdatHdrOut.toByteArray())

                var writtenFrames = 0L
                while (writtenFrames < totalAudioFrames) {
                    currentCoroutineContext().ensureActive()
                    val chunkFrames = min(
                        AUDIO_STREAM_CHUNK_FRAMES.toLong(),
                        totalAudioFrames - writtenFrames
                    ).toInt().coerceAtLeast(1)
                    val stereoFloats = mixTimelineChunkStereoFloat(
                        context = context,
                        project = project,
                        timeline = timeline,
                        timelineStartFrame = startFrame,
                        outSampleOffset = writtenFrames,
                        outStereoFrames = chunkFrames,
                        outSampleRate = sampleRate,
                        fps = safeFps,
                        onlyTrackIndex = onlyTrackIdx,
                        skipMasterBus = skipMasterBus,
                        gainScale = gainScale,
                        dspSession = dspSession,
                        clampToUnitRange = true
                    )
                    val validBytes = encodeFloatChunkToWavBytes(
                        stereoFloats = stereoFloats,
                        frameCount = chunkFrames,
                        bitDepth = pcmBits,
                        channelMode = StereoChannelMode.STEREO,
                        dest = chunkBytes
                    )
                    if (validBytes > 0) {
                        bos.write(chunkBytes, 0, validBytes)
                    }
                    writtenFrames += chunkFrames.toLong()
                }
                bos.flush()
            }
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
    }

    val tmpFile = File(movFile.parentFile ?: File("."), "${movFile.name}.lpcm_tmp")
    if (tmpFile.exists() && tmpFile.length() > 0L) {
        if (!tmpFile.renameTo(movFile)) {
            tmpFile.copyTo(movFile, overwrite = true)
            runCatching { tmpFile.delete() }
        }
    }
}
