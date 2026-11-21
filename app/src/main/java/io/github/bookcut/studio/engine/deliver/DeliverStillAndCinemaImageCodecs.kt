/**
 * BookCut Studio — Pure-Kotlin Cinema & Broadcast Image Codecs (`DPX`, `OpenEXR`, `JPEG`, `TIFF`, `PNG`)
 *
 * Zero-JNI binary encoders and bilinear resampler for Cinema, VFX, and Photo deliverables:
 * - **SMPTE 268M v2.0 10-bit DPX**: Big-endian `"SDPX"` (`0x53445058`) 2048-byte header, BCD television
 *   timecode, BT.709 transfer/colorimetric tags, and Method-A 32-bit packed `R[31:22] G[21:12] B[11:2]` words
 * - **OpenEXR v2.0 16-bit Half-Float**: Magic `0x76 0x2F 0x31 0x01`, uncompressed scanline blocks,
 *   sRGB-to-Linear EOTF conversion, IEEE 754 binary16 (`HALF = 1`) rounding, and alphabetical `A, B, G, R` channels
 * - **Baseline DCT/Huffman JPEG**: Pure-Kotlin ITU-T T.81 encoder (`SOI`, `APP0`, quality-scaled `DQT`,
 *   4:4:4 `SOF0`, standard Annex K `DHT`, forward 8x8 DCT + `0xFF 0x00` byte-stuffed entropy scan, `EOI`)
 * - **TIFF 6.0 8/16-bit**: Little-endian (`49 49 2A 00`) uncompressed RGB/RGBA with ascending IFD0 tags & DPI
 * - **RFC 2083 PNG 8/16-bit**: Network-byte-order `IHDR` + zlib `Deflater` `IDAT` + IEEE 802.3 CRC-32 `IEND`
 *
 * 日本語概要:
 * JNI 非依存の純粋な Kotlin で実装されたシネマ・VFX・放送向け静止画バイナリエンコーダおよびバイリニアリサンプラです。
 * - **SMPTE 268M v2.0 10-bit DPX**: ビッグエンディアン `"SDPX"` ヘッダ、BCD タイムコード、Method-A 32-bit パック RGB
 * - **OpenEXR v2.0 16-bit Half-Float**: 非圧縮スキャンライン構造、sRGB→リニア変換、IEEE 754 半精度浮動小数点 (`B, G, R` / `A`)
 * - **Baseline JPEG**: ITU-T T.81 準拠の 8x8 順方向離散コサイン変換（FDCT）・量子化・ハフマン符号化エンコーダ
 * - **TIFF 6.0 (8/16-bit)**: リトルエンディアン非圧縮 RGB/RGBA・昇順 IFD0 タグ・RATIONAL 解像度タグ出力
 * - **RFC 2083 PNG (8/16-bit)**: ビッグエンディアン 16-bit サンプル・Deflate 圧縮 `IDAT`・CRC-32 チャンク検証付き出力
 */
package io.github.bookcut.studio.engine.deliver

import android.graphics.Bitmap
import android.media.Image
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

// =========================================================================
// IMAGE RESAMPLING, TIFF 8/16, PNG 8/16, DPX 10-BIT, EXR 16F & JPEG ENCODERS
// =========================================================================

/**
 * Genuine SMPTE 268M v2.0 Big-Endian 10-bit RGB Filled-Method-A DPX encoder (`"SDPX"` magic `0x53445058`).
 *
 * 日本語: SMPTE 268M v2.0 準拠のビッグエンディアン 10-bit RGB（Method-A 32-bit ワードパック）DPX エンコーダです。
 */
internal fun DeliverRenderEngine.writeSmpte268mDpx10BitImpl(
    argb: IntArray,
    width: Int,
    height: Int,
    fps: Double = 24.0,
    timecode: String = "01:00:00:00",
    outFile: File
) {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val dataOffset = 2048
    val pixelBytesLen = safeW * safeH * 4
    val totalFileSize = dataOffset + pixelBytesLen

    val hdr = ByteBuffer.allocate(dataOffset).order(ByteOrder.BIG_ENDIAN)
    // File Information Header (offset 0..767)
    hdr.position(0)
    hdr.putInt(0x53445058) // "SDPX" big-endian magic
    hdr.putInt(dataOffset)
    hdr.put("V2.0\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII))
    hdr.putInt(totalFileSize)
    hdr.putInt(1)    // DittoKey = 1 (same as previous)
    hdr.putInt(1664) // Generic header length
    hdr.putInt(384)  // Industry header length
    hdr.putInt(0)    // User data length
    val nameBytes = outFile.name.take(99).toByteArray(Charsets.US_ASCII)
    hdr.position(36)
    hdr.put(nameBytes)
    hdr.position(160)
    hdr.put("BookCut Studio 1.0.0".toByteArray(Charsets.US_ASCII))
    hdr.position(660)
    hdr.putInt(-1) // EncryptionKey = 0xFFFFFFFF (unencrypted)

    // Image Information Header (offset 768..1407)
    hdr.position(768)
    hdr.putShort(0) // Orientation = 0 (left-to-right, top-to-bottom)
    hdr.putShort(1) // Number of image elements = 1
    hdr.putInt(safeW)
    hdr.putInt(safeH)

    // Image Element 0 (offset 780..851)
    hdr.position(780)
    hdr.putInt(0)       // DataSign = 0 (unsigned)
    hdr.putInt(0)       // Reference low data code = 0
    hdr.putFloat(0.0f)  // Reference low quantity
    hdr.putInt(1023)    // Reference high data code = 1023
    hdr.putFloat(1023f) // Reference high quantity
    hdr.put(50.toByte()) // Descriptor = 50 (RGB)
    hdr.put(6.toByte())  // Transfer = 6 (ITU-R BT.709)
    hdr.put(6.toByte())  // Colorimetric = 6 (ITU-R BT.709)
    hdr.put(10.toByte()) // BitSize = 10-bit
    hdr.putShort(1)      // Packing = 1 (Filled to 32-bit words, Method A)
    hdr.putShort(0)      // Encoding = 0 (Uncompressed)
    hdr.putInt(dataOffset)
    hdr.putInt(0)        // End-of-line padding = 0
    hdr.putInt(0)        // End-of-image padding = 0

    // Television Industry Header (offset 1920..2047)
    val tcDigits = timecode.filter { it.isDigit() }.padStart(8, '0').takeLast(8)
    var bcdTc = 0
    for (ch in tcDigits) {
        bcdTc = (bcdTc shl 4) or ((ch - '0').coerceIn(0, 9))
    }
    hdr.position(1920)
    hdr.putInt(bcdTc)
    hdr.putInt(0)
    hdr.position(1940)
    hdr.putFloat(sanitizeFps(fps).toFloat())

    outFile.parentFile?.mkdirs()
    val rowBuf = ByteArray(safeW * 4)
    val lastIdx = argb.lastIndex
    BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
        bos.write(hdr.array(), 0, dataOffset)
        for (y in 0 until safeH) {
            val rowOff = y * safeW
            var bIdx = 0
            for (x in 0 until safeW) {
                val px = if (lastIdx >= 0) argb[(rowOff + x).coerceIn(0, lastIdx)] else 0
                val r10 = (((px ushr 16) and 0xFF) * 1023 + 127) / 255
                val g10 = (((px ushr 8) and 0xFF) * 1023 + 127) / 255
                val b10 = ((px and 0xFF) * 1023 + 127) / 255
                // SMPTE 268M Method A: R[31:22], G[21:12], B[11:2], 2 LSBs = 0
                val word = (r10 shl 22) or (g10 shl 12) or (b10 shl 2)
                rowBuf[bIdx++] = ((word ushr 24) and 0xFF).toByte()
                rowBuf[bIdx++] = ((word ushr 16) and 0xFF).toByte()
                rowBuf[bIdx++] = ((word ushr 8) and 0xFF).toByte()
                rowBuf[bIdx++] = (word and 0xFF).toByte()
            }
            bos.write(rowBuf, 0, bIdx)
        }
        bos.flush()
    }
}

/**
 * Converts a 32-bit IEEE 754 `Float` to round-to-nearest-even 16-bit IEEE 754 binary16 (`Short` bits),
 * preserving signed zero, subnormals, infinities, and NaN payloads.
 *
 * 日本語: 32-bit 単精度浮動小数点数を最近接偶数丸めで 16-bit IEEE 754 半精度浮動小数点ビット列へ変換します。
 */
internal fun DeliverRenderEngine.floatToHalfBits(value: Float): Short {
    val fbits = java.lang.Float.floatToIntBits(value)
    val sign = (fbits ushr 16) and 0x8000
    var va = (fbits and 0x7FFF_FFFF) + 0x1000
    if (va >= 0x4780_0000) {
        if ((fbits and 0x7FFF_FFFF) >= 0x4780_0000) {
            return if (va < 0x7F80_0000) {
                (sign or 0x7C00).toShort()
            } else {
                (sign or 0x7C00 or ((fbits and 0x007F_FFFF) ushr 13)).toShort()
            }
        }
        return (sign or 0x7BFF).toShort()
    }
    if (va >= 0x3880_0000) {
        return (sign or ((va - 0x3800_0000) ushr 13)).toShort()
    }
    if (va < 0x3300_0000) {
        return sign.toShort()
    }
    va = (fbits and 0x7FFF_FFFF) ushr 23
    return (sign or ((((fbits and 0x7F_FFFF) or 0x80_0000) + (0x80_0000 ushr (va - 102))) ushr (126 - va))).toShort()
}

/**
 * Genuine OpenEXR v2.0 Uncompressed Scanline (`0x76 0x2F 0x31 0x01`) 16-bit IEEE Half-Float (`HALF = 1`)
 * encoder with alphabetical channel table (`A`, `B`, `G`, `R` or `B`, `G`, `R`) and sRGB-to-Linear conversion.
 *
 * 日本語: アルファベット順チャンネル定義（`B, G, R` / `A`）および sRGB→リニア変換を備えた OpenEXR v2.0 16-bit Half エンコーダです。
 */
internal fun DeliverRenderEngine.writeOpenExrHalfFloatImpl(
    argb: IntArray,
    width: Int,
    height: Int,
    includeAlpha: Boolean = false,
    outFile: File
) {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val channelNames = if (includeAlpha) listOf("A", "B", "G", "R") else listOf("B", "G", "R")
    val numChannels = channelNames.size

    val srgbToLinearHalf = ShortArray(256) { v ->
        val s = v / 255.0f
        val lin = if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        floatToHalfBits(lin)
    }
    val alphaLinearHalf = ShortArray(256) { v -> floatToHalfBits(v / 255.0f) }

    val hdrOut = ByteArrayOutputStream(512)
    fun writeLeInt(v: Int) {
        hdrOut.write(v and 0xFF)
        hdrOut.write((v ushr 8) and 0xFF)
        hdrOut.write((v ushr 16) and 0xFF)
        hdrOut.write((v ushr 24) and 0xFF)
    }
    fun writeLeFloat(v: Float) = writeLeInt(java.lang.Float.floatToRawIntBits(v))
    fun writeAttr(name: String, type: String, valueBytes: ByteArray) {
        hdrOut.write(name.toByteArray(Charsets.US_ASCII))
        hdrOut.write(0)
        hdrOut.write(type.toByteArray(Charsets.US_ASCII))
        hdrOut.write(0)
        writeLeInt(valueBytes.size)
        hdrOut.write(valueBytes)
    }

    // OpenEXR magic (20000630 LE) + version 2 (single-part scanline = 0x00000002 LE)
    writeLeInt(20000630)
    writeLeInt(2)

    val chlistBytes = ByteArrayOutputStream().apply {
        for (ch in channelNames) {
            write(ch.toByteArray(Charsets.US_ASCII))
            write(0)
            val entry = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
                putInt(1) // pixelType = 1 (HALF)
                put(0)    // pLinear = 0
                put(0); put(0); put(0)
                putInt(1) // xSampling = 1
                putInt(1) // ySampling = 1
            }.array()
            write(entry)
        }
        write(0) // end of chlist
    }.toByteArray()
    writeAttr("channels", "chlist", chlistBytes)
    writeAttr("compression", "compression", byteArrayOf(0)) // NO_COMPRESSION = 0

    val boxBytes = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(0)
        putInt(0)
        putInt(safeW - 1)
        putInt(safeH - 1)
    }.array()
    writeAttr("dataWindow", "box2i", boxBytes)
    writeAttr("displayWindow", "box2i", boxBytes)
    writeAttr("lineOrder", "lineOrder", byteArrayOf(0)) // INCREASING_Y = 0
    writeAttr(
        "pixelAspectRatio",
        "float",
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(1.0f).array()
    )
    writeAttr(
        "screenWindowCenter",
        "v2f",
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.0f).putFloat(0.0f).array()
    )
    writeAttr(
        "screenWindowWidth",
        "float",
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(1.0f).array()
    )
    hdrOut.write(0) // End of OpenEXR header

    val headerBytes = hdrOut.toByteArray()
    val lineOffsetTableBytes = safeH.toLong() * 8L
    val firstScanlineOffset = headerBytes.size.toLong() + lineOffsetTableBytes
    val scanlineDataBytes = safeW * numChannels * 2
    val scanlineBlockSize = 8L + scanlineDataBytes.toLong()

    val offsetTableBuf = ByteBuffer.allocate(safeH * 8).order(ByteOrder.LITTLE_ENDIAN)
    for (y in 0 until safeH) {
        offsetTableBuf.putLong(firstScanlineOffset + y.toLong() * scanlineBlockSize)
    }

    outFile.parentFile?.mkdirs()
    val scanlineBuf = ByteBuffer.allocate(8 + scanlineDataBytes).order(ByteOrder.LITTLE_ENDIAN)
    val lastIdx = argb.lastIndex
    BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
        bos.write(headerBytes)
        bos.write(offsetTableBuf.array())
        for (y in 0 until safeH) {
            scanlineBuf.clear()
            scanlineBuf.putInt(y)
            scanlineBuf.putInt(scanlineDataBytes)
            val rowOff = y * safeW
            if (includeAlpha) {
                for (x in 0 until safeW) {
                    val px = if (lastIdx >= 0) argb[(rowOff + x).coerceIn(0, lastIdx)] else 0
                    scanlineBuf.putShort(alphaLinearHalf[(px ushr 24) and 0xFF])
                }
            }
            for (x in 0 until safeW) {
                val px = if (lastIdx >= 0) argb[(rowOff + x).coerceIn(0, lastIdx)] else 0
                scanlineBuf.putShort(srgbToLinearHalf[px and 0xFF]) // B
            }
            for (x in 0 until safeW) {
                val px = if (lastIdx >= 0) argb[(rowOff + x).coerceIn(0, lastIdx)] else 0
                scanlineBuf.putShort(srgbToLinearHalf[(px ushr 8) and 0xFF]) // G
            }
            for (x in 0 until safeW) {
                val px = if (lastIdx >= 0) argb[(rowOff + x).coerceIn(0, lastIdx)] else 0
                scanlineBuf.putShort(srgbToLinearHalf[(px ushr 16) and 0xFF]) // R
            }
            bos.write(scanlineBuf.array(), 0, 8 + scanlineDataBytes)
        }
        bos.flush()
    }
}

/**
 * Pure-Kotlin Baseline DCT JFIF JPEG encoder (`FF D8 FF E0 ... FF D9`) used as a zero-dependency
 * fallback in headless JVM tests when Android `Bitmap.compress(JPEG)` is unavailable.
 */
/**
 * Pure-Kotlin ITU-T T.81 Baseline Sequential JPEG encoder (8x8 FDCT, quality-scaled quantization tables,
 * Annex K DC/AC Huffman coding, and `0xFF 0x00` byte stuffing) used when `Bitmap.compress` is unavailable.
 *
 * 日本語: ヘッドレス JVM 環境向けに 8x8 FDCT・量子化・ハフマン符号化を実行する純粋 Kotlin 製 Baseline JPEG エンコーダです。
 */
internal fun DeliverRenderEngine.writePureKotlinBaselineJpeg(
    argb: IntArray,
    width: Int,
    height: Int,
    outFile: File,
    quality: Int = 92
) {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val qClamped = quality.coerceIn(1, 100)
    val scale = if (qClamped < 50) 5000 / qClamped else 200 - qClamped * 2

    val stdLumQ = intArrayOf(
        16, 11, 10, 16, 24, 40, 51, 61,
        12, 12, 14, 19, 26, 58, 60, 55,
        14, 13, 16, 24, 40, 57, 69, 56,
        14, 17, 22, 29, 51, 87, 80, 62,
        18, 22, 37, 56, 68, 109, 103, 77,
        24, 35, 55, 64, 81, 104, 113, 92,
        49, 64, 78, 87, 103, 121, 120, 101,
        72, 92, 95, 98, 112, 100, 103, 99
    )
    val stdChrQ = intArrayOf(
        17, 18, 24, 47, 99, 99, 99, 99,
        18, 21, 26, 66, 99, 99, 99, 99,
        24, 26, 56, 99, 99, 99, 99, 99,
        47, 66, 99, 99, 99, 99, 99, 99,
        99, 99, 99, 99, 99, 99, 99, 99,
        99, 99, 99, 99, 99, 99, 99, 99,
        99, 99, 99, 99, 99, 99, 99, 99,
        99, 99, 99, 99, 99, 99, 99, 99
    )
    val zigzag = intArrayOf(
        0, 1, 8, 16, 9, 2, 3, 10,
        17, 24, 32, 25, 18, 11, 4, 5,
        12, 19, 26, 33, 40, 48, 41, 34,
        27, 20, 13, 6, 7, 14, 21, 28,
        35, 42, 49, 56, 57, 50, 43, 36,
        29, 22, 15, 23, 30, 37, 44, 51,
        58, 59, 52, 45, 38, 31, 39, 46,
        53, 60, 61, 54, 47, 55, 62, 63
    )
    val lumQ = IntArray(64) { i -> ((stdLumQ[i] * scale + 50) / 100).coerceIn(1, 255) }
    val chrQ = IntArray(64) { i -> ((stdChrQ[i] * scale + 50) / 100).coerceIn(1, 255) }

    val dcLumBits = byteArrayOf(0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0)
    val dcLumVals = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)
    val dcChrBits = byteArrayOf(0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0)
    val dcChrVals = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)
    val acLumBits = byteArrayOf(0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7D.toByte())
    val acLumVals = intArrayOf(
        0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
        0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xA1, 0x08, 0x23, 0x42, 0xB1, 0xC1, 0x15, 0x52, 0xD1, 0xF0,
        0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0A, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x25, 0x26, 0x27, 0x28,
        0x29, 0x2A, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x43, 0x44, 0x45, 0x46, 0x47, 0x48, 0x49,
        0x4A, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5A, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69,
        0x6A, 0x73, 0x74, 0x75, 0x76, 0x77, 0x78, 0x79, 0x7A, 0x83, 0x84, 0x85, 0x86, 0x87, 0x88, 0x89,
        0x8A, 0x92, 0x93, 0x94, 0x95, 0x96, 0x97, 0x98, 0x99, 0x9A, 0xA2, 0xA3, 0xA4, 0xA5, 0xA6, 0xA7,
        0xA8, 0xA9, 0xAA, 0xB2, 0xB3, 0xB4, 0xB5, 0xB6, 0xB7, 0xB8, 0xB9, 0xBA, 0xC2, 0xC3, 0xC4, 0xC5,
        0xC6, 0xC7, 0xC8, 0xC9, 0xCA, 0xD2, 0xD3, 0xD4, 0xD5, 0xD6, 0xD7, 0xD8, 0xD9, 0xDA, 0xE1, 0xE2,
        0xE3, 0xE4, 0xE5, 0xE6, 0xE7, 0xE8, 0xE9, 0xEA, 0xF1, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xF8,
        0xF9, 0xFA
    ).map { it.toByte() }.toByteArray()

    fun buildHuffTable(bits: ByteArray, vals: ByteArray): Pair<IntArray, IntArray> {
        val codes = IntArray(256)
        val sizes = IntArray(256)
        var code = 0
        var k = 0
        for (len in 1..16) {
            val count = bits[len - 1].toInt() and 0xFF
            repeat(count) {
                val sym = vals[k++].toInt() and 0xFF
                codes[sym] = code
                sizes[sym] = len
                code++
            }
            code = code shl 1
        }
        return codes to sizes
    }

    val (dcLumCodes, dcLumSizes) = buildHuffTable(dcLumBits, dcLumVals)
    val (dcChrCodes, dcChrSizes) = buildHuffTable(dcChrBits, dcChrVals)
    val (acCodes, acSizes) = buildHuffTable(acLumBits, acLumVals)

    val cosTbl = Array(8) { u ->
        DoubleArray(8) { x -> cos(((2 * x + 1) * u * PI) / 16.0) }
    }
    val invSqrt2 = 1.0 / sqrt(2.0)

    outFile.parentFile?.mkdirs()
    BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
        DataOutputStream(bos).use { out ->
            // SOI + APP0 JFIF
            out.writeShort(0xFFD8)
            out.writeShort(0xFFE0)
            out.writeShort(16)
            out.writeBytes("JFIF\u0000")
            out.writeByte(1); out.writeByte(1)
            out.writeByte(1) // DPI
            out.writeShort(72); out.writeShort(72)
            out.writeByte(0); out.writeByte(0)

            // DQT (Luminance = 0, Chrominance = 1)
            for ((tId, qTbl) in listOf(0 to lumQ, 1 to chrQ)) {
                out.writeShort(0xFFDB)
                out.writeShort(67)
                out.writeByte(tId)
                for (z in 0 until 64) out.writeByte(qTbl[zigzag[z]])
            }

            // SOF0 (Baseline DCT, 4:4:4 YCbCr)
            out.writeShort(0xFFC0)
            out.writeShort(17)
            out.writeByte(8)
            out.writeShort(safeH)
            out.writeShort(safeW)
            out.writeByte(3)
            out.writeByte(1); out.writeByte(0x11); out.writeByte(0)
            out.writeByte(2); out.writeByte(0x11); out.writeByte(1)
            out.writeByte(3); out.writeByte(0x11); out.writeByte(1)

            // DHT (DC0, AC0, DC1, AC1)
            fun writeDht(htClassAndId: Int, bits: ByteArray, vals: ByteArray) {
                out.writeShort(0xFFC4)
                out.writeShort(2 + 1 + 16 + vals.size)
                out.writeByte(htClassAndId)
                out.write(bits)
                out.write(vals)
            }
            writeDht(0x00, dcLumBits, dcLumVals)
            writeDht(0x10, acLumBits, acLumVals)
            writeDht(0x01, dcChrBits, dcChrVals)
            writeDht(0x11, acLumBits, acLumVals)

            // SOS
            out.writeShort(0xFFDA)
            out.writeShort(12)
            out.writeByte(3)
            out.writeByte(1); out.writeByte(0x00)
            out.writeByte(2); out.writeByte(0x11)
            out.writeByte(3); out.writeByte(0x11)
            out.writeByte(0); out.writeByte(63); out.writeByte(0)

            var bitBuf = 0
            var bitCount = 0
            fun putBits(bitsVal: Int, nBits: Int) {
                if (nBits <= 0) return
                bitBuf = (bitBuf shl nBits) or (bitsVal and ((1 shl nBits) - 1))
                bitCount += nBits
                while (bitCount >= 8) {
                    bitCount -= 8
                    val b = (bitBuf ushr bitCount) and 0xFF
                    out.writeByte(b)
                    if (b == 0xFF) out.writeByte(0x00)
                }
            }

            fun bitLength(v: Int): Int {
                var a = abs(v)
                var n = 0
                while (a > 0) {
                    n++
                    a = a ushr 1
                }
                return n
            }

            val block = DoubleArray(64)
            val tmp = DoubleArray(64)
            val zzQuant = IntArray(64)

            fun encodeBlock(
                samples: DoubleArray,
                qTbl: IntArray,
                prevDc: Int,
                dcCodes: IntArray,
                dcSizes: IntArray
            ): Int {
                for (y in 0 until 8) {
                    for (u in 0 until 8) {
                        var s = 0.0
                        for (x in 0 until 8) s += samples[y * 8 + x] * cosTbl[u][x]
                        tmp[y * 8 + u] = s * (if (u == 0) invSqrt2 else 1.0) * 0.5
                    }
                }
                for (v in 0 until 8) {
                    val cv = if (v == 0) invSqrt2 else 1.0
                    for (u in 0 until 8) {
                        var s = 0.0
                        for (y in 0 until 8) s += tmp[y * 8 + u] * cosTbl[v][y]
                        val dct = s * cv * 0.5
                        block[v * 8 + u] = dct
                    }
                }
                for (z in 0 until 64) {
                    val idx = zigzag[z]
                    zzQuant[z] = (block[idx] / qTbl[idx].toDouble()).roundToInt()
                }

                val dc = zzQuant[0]
                val diff = dc - prevDc
                val dcCat = bitLength(diff)
                putBits(dcCodes[dcCat], dcSizes[dcCat])
                if (dcCat > 0) {
                    val mag = if (diff >= 0) diff else diff + (1 shl dcCat) - 1
                    putBits(mag, dcCat)
                }

                var zeroRun = 0
                for (k in 1 until 64) {
                    val ac = zzQuant[k]
                    if (ac == 0) {
                        zeroRun++
                    } else {
                        while (zeroRun >= 16) {
                            putBits(acCodes[0xF0], acSizes[0xF0])
                            zeroRun -= 16
                        }
                        val acCat = bitLength(ac)
                        val sym = (zeroRun shl 4) or acCat
                        putBits(acCodes[sym], acSizes[sym])
                        val mag = if (ac >= 0) ac else ac + (1 shl acCat) - 1
                        putBits(mag, acCat)
                        zeroRun = 0
                    }
                }
                if (zeroRun > 0) {
                    putBits(acCodes[0x00], acSizes[0x00]) // EOB
                }
                return dc
            }

            val yBlk = DoubleArray(64)
            val cbBlk = DoubleArray(64)
            val crBlk = DoubleArray(64)
            var prevDcY = 0
            var prevDcCb = 0
            var prevDcCr = 0
            val lastIdx = argb.lastIndex

            var by = 0
            while (by < safeH) {
                var bx = 0
                while (bx < safeW) {
                    for (dy in 0 until 8) {
                        val sy = min(by + dy, safeH - 1)
                        val rowOff = sy * safeW
                        for (dx in 0 until 8) {
                            val sx = min(bx + dx, safeW - 1)
                            val px = if (lastIdx >= 0) argb[(rowOff + sx).coerceIn(0, lastIdx)] else 0
                            val r = ((px ushr 16) and 0xFF).toDouble()
                            val g = ((px ushr 8) and 0xFF).toDouble()
                            val b = (px and 0xFF).toDouble()
                            val k = dy * 8 + dx
                            yBlk[k] = (0.299 * r + 0.587 * g + 0.114 * b) - 128.0
                            cbBlk[k] = (-0.168736 * r - 0.331264 * g + 0.5 * b)
                            crBlk[k] = (0.5 * r - 0.418688 * g - 0.081312 * b)
                        }
                    }
                    prevDcY = encodeBlock(yBlk, lumQ, prevDcY, dcLumCodes, dcLumSizes)
                    prevDcCb = encodeBlock(cbBlk, chrQ, prevDcCb, dcChrCodes, dcChrSizes)
                    prevDcCr = encodeBlock(crBlk, chrQ, prevDcCr, dcChrCodes, dcChrSizes)
                    bx += 8
                }
                by += 8
            }

            if (bitCount > 0) {
                val padBits = 8 - bitCount
                putBits((1 shl padBits) - 1, padBits)
            }
            out.writeShort(0xFFD9) // EOI
            out.flush()
        }
    }
}

/**
 * Genuine Baseline Uncompressed Little-Endian RGB/RGBA TIFF 6.0 encoder (`49 49 2A 00`).
 * Writes strictly ascending IFD tags (`ImageWidth`, `ImageLength`, `BitsPerSample` 8/16-bit,
 * `Compression = 1`, `PhotometricInterpretation = 2 RGB`, `StripOffsets`, `SamplesPerPixel`,
 * `RowsPerStrip`, `StripByteCounts`, `XResolution`, `YResolution`, `PlanarConfiguration = 1`,
 * `ResolutionUnit = 2 Inch`, and `ExtraSamples` when [includeAlpha] is `true`).
 *
 * 日本語: 昇順 IFD0 タグと RATIONAL 解像度タグを備えたリトルエンディアン非圧縮 8/16-bit RGB/RGBA TIFF 6.0 エンコーダです。
 */
internal fun DeliverRenderEngine.writeBaselineTiffToFileImpl(
    argb: IntArray,
    width: Int,
    height: Int,
    outFile: File,
    includeAlpha: Boolean = false,
    bitsPerChannel: Int = 8,
    dpi: Int = 72,
    premultipliedAlpha: Boolean = false
) {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val safeBps = if (bitsPerChannel >= 16) 16 else 8
    val bytesPerSample = safeBps / 8
    val samplesPerPixel = if (includeAlpha) 4 else 3
    val safeDpi = dpi.coerceIn(1, 9600)

    val entryCount = if (includeAlpha) 14 else 13
    val ifdOffset = 8
    val ifdByteLen = 2 + (entryCount * 12) + 4
    val bpsArrayOffset = ifdOffset + ifdByteLen
    val bpsArrayPaddedBytes = ((samplesPerPixel * 2) + 3) and -4 // 4-byte aligned (8 bytes for both 3ch & 4ch)
    val xResOffset = bpsArrayOffset + bpsArrayPaddedBytes
    val yResOffset = xResOffset + 8
    val pixelDataOffset = yResOffset + 8
    val stripByteCount = safeW * safeH * samplesPerPixel * bytesPerSample

    val headerBuf = ByteBuffer.allocate(pixelDataOffset).order(ByteOrder.LITTLE_ENDIAN)
    // 1. 8-byte Little-Endian TIFF magic header: 'I', 'I', 42, IFD0 offset (8)
    headerBuf.put(0x49.toByte())
    headerBuf.put(0x49.toByte())
    headerBuf.putShort(42.toShort())
    headerBuf.putInt(ifdOffset)

    // 2. IFD0 entry count
    headerBuf.putShort(entryCount.toShort())

    fun putIfdShort(tag: Int, value: Int) {
        headerBuf.putShort(tag.toShort())
        headerBuf.putShort(3.toShort()) // TYPE_SHORT
        headerBuf.putInt(1)
        headerBuf.putShort(value.toShort())
        headerBuf.putShort(0.toShort())
    }

    fun putIfdLong(tag: Int, value: Int) {
        headerBuf.putShort(tag.toShort())
        headerBuf.putShort(4.toShort()) // TYPE_LONG
        headerBuf.putInt(1)
        headerBuf.putInt(value)
    }

    fun putIfdOffset(tag: Int, fieldType: Int, count: Int, offset: Int) {
        headerBuf.putShort(tag.toShort())
        headerBuf.putShort(fieldType.toShort())
        headerBuf.putInt(count)
        headerBuf.putInt(offset)
    }

    // Strictly ascending TIFF 6.0 Tag IDs:
    putIfdLong(256, safeW)                                      // ImageWidth
    putIfdLong(257, safeH)                                      // ImageLength
    putIfdOffset(258, 3, samplesPerPixel, bpsArrayOffset)       // BitsPerSample (3 or 4 SHORTs > 4 bytes -> offset)
    putIfdShort(259, 1)                                         // Compression = 1 (Uncompressed)
    putIfdShort(262, 2)                                         // PhotometricInterpretation = 2 (RGB)
    putIfdLong(273, pixelDataOffset)                            // StripOffsets
    putIfdShort(277, samplesPerPixel)                           // SamplesPerPixel (3 = RGB, 4 = RGBA)
    putIfdLong(278, safeH)                                      // RowsPerStrip
    putIfdLong(279, stripByteCount)                             // StripByteCounts
    putIfdOffset(282, 5, 1, xResOffset)                         // XResolution (RATIONAL)
    putIfdOffset(283, 5, 1, yResOffset)                         // YResolution (RATIONAL)
    putIfdShort(284, 1)                                         // PlanarConfiguration = 1 (Chunky)
    putIfdShort(296, 2)                                         // ResolutionUnit = 2 (Inch)
    if (includeAlpha) {
        putIfdShort(338, if (premultipliedAlpha) 1 else 2)      // ExtraSamples (1 = Assoc/Premult, 2 = Unassoc/Straight)
    }

    // Next IFD offset = 0 (single-image TIFF)
    headerBuf.putInt(0)

    // BitsPerSample array (padded to 4-byte boundary)
    val startBpsPos = headerBuf.position()
    repeat(samplesPerPixel) {
        headerBuf.putShort(safeBps.toShort())
    }
    while (headerBuf.position() - startBpsPos < bpsArrayPaddedBytes) {
        headerBuf.put(0.toByte())
    }

    // XResolution & YResolution RATIONAL values ([safeDpi, 1])
    headerBuf.putInt(safeDpi)
    headerBuf.putInt(1)
    headerBuf.putInt(safeDpi)
    headerBuf.putInt(1)

    outFile.parentFile?.mkdirs()
    val rowBytes = ByteArray(safeW * samplesPerPixel * bytesPerSample)
    val lastIdx = argb.lastIndex

    BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
        bos.write(headerBuf.array(), 0, pixelDataOffset)
        for (y in 0 until safeH) {
            val rowOff = y * safeW
            var bIdx = 0
            for (x in 0 until safeW) {
                val px = if (lastIdx >= 0) argb[(rowOff + x).coerceIn(0, lastIdx)] else 0
                val a8 = (px ushr 24) and 0xFF
                var r8 = (px ushr 16) and 0xFF
                var g8 = (px ushr 8) and 0xFF
                var b8 = px and 0xFF
                if (includeAlpha && premultipliedAlpha && a8 < 255) {
                    r8 = (r8 * a8 + 127) / 255
                    g8 = (g8 * a8 + 127) / 255
                    b8 = (b8 * a8 + 127) / 255
                }
                if (safeBps == 16) {
                    val r16 = r8 * 257
                    val g16 = g8 * 257
                    val b16 = b8 * 257
                    rowBytes[bIdx++] = (r16 and 0xFF).toByte()
                    rowBytes[bIdx++] = ((r16 ushr 8) and 0xFF).toByte()
                    rowBytes[bIdx++] = (g16 and 0xFF).toByte()
                    rowBytes[bIdx++] = ((g16 ushr 8) and 0xFF).toByte()
                    rowBytes[bIdx++] = (b16 and 0xFF).toByte()
                    rowBytes[bIdx++] = ((b16 ushr 8) and 0xFF).toByte()
                    if (includeAlpha) {
                        val a16 = a8 * 257
                        rowBytes[bIdx++] = (a16 and 0xFF).toByte()
                        rowBytes[bIdx++] = ((a16 ushr 8) and 0xFF).toByte()
                    }
                } else {
                    rowBytes[bIdx++] = r8.toByte()
                    rowBytes[bIdx++] = g8.toByte()
                    rowBytes[bIdx++] = b8.toByte()
                    if (includeAlpha) {
                        rowBytes[bIdx++] = a8.toByte()
                    }
                }
            }
            bos.write(rowBytes, 0, bIdx)
        }
        bos.flush()
    }
}

/**
 * Bilinearly resamples an `ARGB_8888` pixel buffer from `srcW x srcH` to `dstW x dstH` per channel.
 *
 * 日本語: `ARGB_8888` ピクセル配列をチャンネル独立の双一次補間（バイリニア法）で目標解像度へリサンプリングします。
 */
internal fun DeliverRenderEngine.resampleArgbBilinear(
    src: IntArray,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int
): IntArray {
    val safeDstW = dstW.coerceAtLeast(1)
    val safeDstH = dstH.coerceAtLeast(1)
    if (src.isEmpty() || srcW <= 0 || srcH <= 0) {
        return IntArray(safeDstW * safeDstH)
    }

    val dst = IntArray(safeDstW * safeDstH)
    val xRatio = if (safeDstW > 1) (srcW - 1).toFloat() / (safeDstW - 1).toFloat() else 0.0f
    val yRatio = if (safeDstH > 1) (srcH - 1).toFloat() / (safeDstH - 1).toFloat() else 0.0f
    val lastIdx = src.lastIndex

    for (y in 0 until safeDstH) {
        val gy = y * yRatio
        val y0 = gy.toInt().coerceIn(0, srcH - 1)
        val y1 = (y0 + 1).coerceIn(0, srcH - 1)
        val wy = gy - y0

        for (x in 0 until safeDstW) {
            val gx = x * xRatio
            val x0 = gx.toInt().coerceIn(0, srcW - 1)
            val x1 = (x0 + 1).coerceIn(0, srcW - 1)
            val wx = gx - x0

            val c00 = src[(y0 * srcW + x0).coerceIn(0, lastIdx)]
            val c10 = src[(y0 * srcW + x1).coerceIn(0, lastIdx)]
            val c01 = src[(y1 * srcW + x0).coerceIn(0, lastIdx)]
            val c11 = src[(y1 * srcW + x1).coerceIn(0, lastIdx)]

            val a = bilerpChannel((c00 ushr 24) and 0xFF, (c10 ushr 24) and 0xFF, (c01 ushr 24) and 0xFF, (c11 ushr 24) and 0xFF, wx, wy)
            val r = bilerpChannel((c00 ushr 16) and 0xFF, (c10 ushr 16) and 0xFF, (c01 ushr 16) and 0xFF, (c11 ushr 16) and 0xFF, wx, wy)
            val g = bilerpChannel((c00 ushr 8) and 0xFF, (c10 ushr 8) and 0xFF, (c01 ushr 8) and 0xFF, (c11 ushr 8) and 0xFF, wx, wy)
            val b = bilerpChannel(c00 and 0xFF, c10 and 0xFF, c01 and 0xFF, c11 and 0xFF, wx, wy)

            dst[y * safeDstW + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return dst
}

internal fun DeliverRenderEngine.bilerpChannel(v00: Int, v10: Int, v01: Int, v11: Int, wx: Float, wy: Float): Int {
    val top = v00 + (v10 - v00) * wx
    val bot = v01 + (v11 - v01) * wx
    return (top + (bot - top) * wy).roundToInt().coerceIn(0, 255)
}

@JvmOverloads
internal fun DeliverRenderEngine.writePureKotlinPng(
    argb: IntArray,
    width: Int,
    height: Int,
    outFile: File,
    includeAlpha: Boolean = true,
    bitDepth: Int = 8
) {
    val safeW = width.coerceAtLeast(1)
    val safeH = height.coerceAtLeast(1)
    val safeBps = if (bitDepth >= 16) 16 else 8
    val bytesPerSample = safeBps / 8
    val lastIdx = argb.lastIndex
    val channels = if (includeAlpha) 4 else 3
    val colorType = if (includeAlpha) 6 else 2

    val rawScanlines = ByteArrayOutputStream(safeH * (1 + safeW * channels * bytesPerSample))
    for (y in 0 until safeH) {
        rawScanlines.write(0) // Filter type 0 (None)
        val rowOff = y * safeW
        for (x in 0 until safeW) {
            val px = if (lastIdx >= 0) argb[(rowOff + x).coerceIn(0, lastIdx)] else 0
            val r8 = (px ushr 16) and 0xFF
            val g8 = (px ushr 8) and 0xFF
            val b8 = px and 0xFF
            val a8 = (px ushr 24) and 0xFF
            if (safeBps == 16) {
                // RFC 2083 16-bit PNG samples are big-endian (network byte order)
                val r16 = r8 * 257
                val g16 = g8 * 257
                val b16 = b8 * 257
                rawScanlines.write((r16 ushr 8) and 0xFF)
                rawScanlines.write(r16 and 0xFF)
                rawScanlines.write((g16 ushr 8) and 0xFF)
                rawScanlines.write(g16 and 0xFF)
                rawScanlines.write((b16 ushr 8) and 0xFF)
                rawScanlines.write(b16 and 0xFF)
                if (includeAlpha) {
                    val a16 = a8 * 257
                    rawScanlines.write((a16 ushr 8) and 0xFF)
                    rawScanlines.write(a16 and 0xFF)
                }
            } else {
                rawScanlines.write(r8)
                rawScanlines.write(g8)
                rawScanlines.write(b8)
                if (includeAlpha) {
                    rawScanlines.write(a8)
                }
            }
        }
    }

    val compressedIdat = ByteArrayOutputStream()
    DeflaterOutputStream(compressedIdat, Deflater(Deflater.BEST_SPEED)).use { dos ->
        rawScanlines.writeTo(dos)
    }

    outFile.parentFile?.mkdirs()
    FileOutputStream(outFile).buffered().use { fos ->
        DataOutputStream(fos).use { out ->
            out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

            val ihdr = ByteBuffer.allocate(13).apply {
                putInt(safeW)
                putInt(safeH)
                put(safeBps.toByte())
                put(colorType.toByte())
                put(0.toByte())
                put(0.toByte())
                put(0.toByte())
            }.array()
            writePngChunk(out, "IHDR", ihdr)
            writePngChunk(out, "IDAT", compressedIdat.toByteArray())
            writePngChunk(out, "IEND", ByteArray(0))
        }
    }
}

internal fun DeliverRenderEngine.writePngChunk(out: DataOutputStream, chunkType: String, data: ByteArray) {
    val typeBytes = chunkType.toByteArray(Charsets.US_ASCII)
    out.writeInt(data.size)
    out.write(typeBytes)
    if (data.isNotEmpty()) out.write(data)
    val crc = CRC32()
    crc.update(typeBytes)
    if (data.isNotEmpty()) crc.update(data)
    out.writeInt(crc.value.toInt())
}
