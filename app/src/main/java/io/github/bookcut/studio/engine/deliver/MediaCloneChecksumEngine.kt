/**
 * BookCut Studio — Media Clone Checksum & ASC-MHL Verification Engine
 *
 * Provides deterministic, zero-JNI checksum calculation and ASC Media Hash List (`.mhl` v1.1)
 * XML manifest generation for camera-card offload and media backup verification. Supports
 * `CRC32`, `MD5`, `SHA-1`, `SHA-256`, `SHA-512`, and a bit-exact pure-Kotlin 4-lane 64-bit
 * `xxHash64` implementation in both single-buffer and bounded-memory streaming modes.
 *
 * 日本語概要:
 * BookCut Studio のメディアページ「クローンツール」向けチェックサム検証および ASC Media Hash List
 * (`.mhl` v1.1) マニフェスト生成エンジンです。カメラカードからのオフロードやバックアップ検証において、
 * `CRC32`、`MD5`、`SHA-1`、`SHA-256`、`SHA-512` に加え、JNI 非依存の純粋な Kotlin による 4 レーン
 * 64-bit `xxHash64`（一括計算および省メモリストリーミング計算の両対応）を提供します。
 */
package io.github.bookcut.studio.engine.deliver

import io.github.bookcut.studio.core.model.CloneChecksumType
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * Single verified file record written into an ASC Media Hash List (`.mhl` v1.1) manifest.
 *
 * 日本語: ASC Media Hash List (`.mhl` v1.1) マニフェストへ出力される単一ファイルの検証レコードです。
 *
 * @property relativeFileName Relative path of the cloned asset from the offload root / オフロード起点からの相対ファイルパス
 * @property fileSize Exact byte length of the verified file / 検証対象ファイルの正確なバイトサイズ
 * @property checksumType Selected digest algorithm / 使用されたチェックサムアルゴリズム種別
 * @property hashHex Lowercase hexadecimal digest string / 小文字16進数のハッシュ値文字列
 */
data class CloneMhlEntry(
    val relativeFileName: String,
    val fileSize: Long,
    val checksumType: CloneChecksumType,
    val hashHex: String
)

/**
 * Media Page Clone Tool Checksum & ASC Media Hash List (`.mhl`) Generator.
 *
 * 日本語: メディアページのクローンツールで使用されるチェックサム計算および `.mhl` XML 生成シングルトンです。
 */
object MediaCloneChecksumEngine {

    private const val HEX_DIGITS = "0123456789abcdef"

    // Official Yann Collet xxHash64 prime constants (64-bit unsigned odd primes for avalanche mixing)
    // 日本語: Yann Collet 氏仕様に基づく xxHash64 公式 64-bit 素数定数（アバランシェ撹拌用）
    private const val PRIME64_1: ULong = 0x9E3779B185EBCA87uL
    private const val PRIME64_2: ULong = 0xC2B2AE3D27D4EB4FuL
    private const val PRIME64_3: ULong = 0x165667B19E3779F9uL
    private const val PRIME64_4: ULong = 0x85EBCA77C2B2AE63uL
    private const val PRIME64_5: ULong = 0x27D4EB2F165667C5uL

    /**
     * Stateful streaming checksum accumulator supporting `NONE`, `CRC32`, `MD5`, `SHA1`, `SHA256`, `SHA512`,
     * and true 4-lane 64-bit streaming `XXHASH64` (bit-identical to [computeChecksum] on `ByteArray`
     * for both `<= 32B` and `> 32B` payloads across arbitrary chunk boundaries).
     *
     * 日本語: 任意のチャンク境界を跨いで逐次更新可能なストリーミング・ハッシュ計算器です。
     * `NONE`、`CRC32`、`MD5`、`SHA1`、`SHA256`、`SHA512`、および 32 バイト以下の短データ・長データの双方で
     * 一括版 [computeChecksum] とビット単位で完全一致する 4 レーン 64-bit ストリーミング `XXHASH64` をサポートします。
     */
    class StreamingHasher(val type: CloneChecksumType) {
        private val crc32: CRC32? = if (type == CloneChecksumType.CRC32) CRC32() else null
        private val digest: MessageDigest? = when (type) {
            CloneChecksumType.MD5 -> MessageDigest.getInstance("MD5")
            CloneChecksumType.SHA1 -> MessageDigest.getInstance("SHA-1")
            CloneChecksumType.SHA256 -> MessageDigest.getInstance("SHA-256")
            CloneChecksumType.SHA512 -> MessageDigest.getInstance("SHA-512")
            else -> null
        }
        private val xxh64: StreamingXxHash64? = if (type == CloneChecksumType.XXHASH64) StreamingXxHash64(0uL) else null

        /**
         * Feeds a slice `[offset, offset + length)` of [bytes] into the active hash state.
         *
         * 日本語: バイト配列の指定範囲 `[offset, offset + length)` を現在のハッシュ状態へ追加入力します。
         */
        fun update(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
            if (length <= 0) return
            when {
                type == CloneChecksumType.NONE -> Unit
                crc32 != null -> crc32.update(bytes, offset, length)
                digest != null -> digest.update(bytes, offset, length)
                xxh64 != null -> xxh64.update(bytes, offset, length)
            }
        }

        /**
         * Finalizes the hash state and returns the zero-padded lowercase hexadecimal digest.
         *
         * 日本語: ハッシュ計算を完了し、ゼロ埋めされた小文字 16 進数ダイジェスト文字列を返します。
         */
        fun finishHex(): String {
            return when {
                type == CloneChecksumType.NONE -> ""
                crc32 != null -> crc32.value.toULong().toString(16).padStart(8, '0')
                digest != null -> bytesToHex(digest.digest())
                xxh64 != null -> xxh64.digestHex()
                else -> ""
            }
        }
    }

    /**
     * Computes an in-memory hexadecimal digest for [bytes] using [type]
     * (`NONE`, `CRC32`, `MD5`, `SHA1`, `SHA256`, `SHA512`, or pure-Kotlin `XXHASH64`).
     *
     * 日本語: メモリ上のバイト配列 [bytes] に対して指定アルゴリズム [type] の小文字 16 進数チェックサムを算出します。
     */
    fun computeChecksum(bytes: ByteArray, type: CloneChecksumType): String {
        return when (type) {
            CloneChecksumType.NONE -> ""
            CloneChecksumType.CRC32 -> {
                val crc = CRC32()
                crc.update(bytes)
                crc.value.toULong().toString(16).padStart(8, '0')
            }
            CloneChecksumType.MD5 -> digestHex("MD5", bytes)
            CloneChecksumType.SHA1 -> digestHex("SHA-1", bytes)
            CloneChecksumType.SHA256 -> digestHex("SHA-256", bytes)
            CloneChecksumType.SHA512 -> digestHex("SHA-512", bytes)
            CloneChecksumType.XXHASH64 -> computeXxHash64Hex(bytes, seed = 0uL)
        }
    }

    /**
     * Streaming [InputStream] checksum computation supporting `NONE`, `CRC32`, `MD5`, `SHA1`, `SHA256`, `SHA512`,
     * and true 4-lane 64-bit streaming `XXHASH64` without buffering the entire file in RAM.
     *
     * 日本語: 大容量メディアファイルを RAM 全体へ読み込むことなく、固定サイズバッファ（既定 64 KiB）で
     * [InputStream] から逐次チェックサムを計算します。進捗通知コールバック [onBytesRead] にも対応します。
     */
    @JvmOverloads
    fun computeChecksum(
        inputStream: InputStream,
        type: CloneChecksumType,
        bufferSize: Int = 65_536,
        onBytesRead: ((Long) -> Unit)? = null
    ): String {
        val hasher = StreamingHasher(type)
        val buf = ByteArray(bufferSize.coerceIn(1024, 1024 * 1024))
        while (true) {
            val n = inputStream.read(buf)
            if (n <= 0) break
            hasher.update(buf, 0, n)
            onBytesRead?.invoke(n.toLong())
        }
        return hasher.finishHex()
    }

    /**
     * Builds a single-file ASC Media Hash List (`.mhl` v1.1) verification XML manifest.
     *
     * 日本語: 単一ファイル用の ASC Media Hash List (`.mhl` v1.1) 検証 XML マニフェストを生成します。
     */
    fun buildMhlXml(
        fileName: String,
        fileSize: Long,
        checksumType: CloneChecksumType,
        hashHex: String
    ): String = buildMhlXml(
        listOf(
            CloneMhlEntry(
                relativeFileName = fileName,
                fileSize = fileSize,
                checksumType = checksumType,
                hashHex = hashHex
            )
        )
    )

    /**
     * Builds a multi-entry ASC Media Hash List (`.mhl` v1.1) XML manifest with `<creatorinfo>` metadata
     * and per-asset `<hash>` blocks (`<crc32>`, `<md5>`, `<sha1>`, `<sha256>`, `<sha512>`, `<xxhash64>`).
     *
     * 日本語: 複数アセット分の `<hash>` 要素と `<creatorinfo>` ヘッダを含む ASC-MHL v1.1 準拠の XML 文字列を構築します。
     */
    fun buildMhlXml(entries: List<CloneMhlEntry>): String {
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<hashlist version="1.1">""")
            appendLine("""  <creatorinfo>""")
            appendLine("""    <name>BookCut Studio</name>""")
            appendLine("""    <version>1.0.0</version>""")
            appendLine("""    <tool>Clone Tool</tool>""")
            appendLine("""  </creatorinfo>""")
            for (entry in entries) {
                val safeFile = escapeXml(entry.relativeFileName)
                val safeHash = escapeXml(entry.hashHex.trim().lowercase())
                val hashTag = when (entry.checksumType) {
                    CloneChecksumType.NONE -> null
                    CloneChecksumType.CRC32 -> "crc32"
                    CloneChecksumType.MD5 -> "md5"
                    CloneChecksumType.SHA1 -> "sha1"
                    CloneChecksumType.SHA256 -> "sha256"
                    CloneChecksumType.SHA512 -> "sha512"
                    CloneChecksumType.XXHASH64 -> "xxhash64"
                }
                appendLine("""  <hash>""")
                appendLine("""    <file>$safeFile</file>""")
                appendLine("""    <size>${entry.fileSize.coerceAtLeast(0L)}</size>""")
                if (hashTag != null && safeHash.isNotEmpty()) {
                    appendLine("""    <$hashTag>$safeHash</$hashTag>""")
                }
                appendLine("""  </hash>""")
            }
            append("""</hashlist>""")
        }
    }

    private fun bytesToHex(digest: ByteArray): String {
        val chars = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = HEX_DIGITS[v ushr 4]
            chars[i * 2 + 1] = HEX_DIGITS[v and 0x0F]
        }
        return String(chars)
    }

    private fun digestHex(algorithm: String, bytes: ByteArray): String =
        bytesToHex(MessageDigest.getInstance(algorithm).digest(bytes))

    /**
     * Stateful 4-lane 64-bit `xxHash64` accumulator with a 32-byte ring staging buffer (`mem64`).
     *
     * Mathematical Pipeline / アルゴリズム構造:
     * 1. Four independent 64-bit state lanes (`v1..v4`) are seeded orthogonally using `PRIME64_1` & `PRIME64_2`.
     *    4 本の独立した 64-bit アキュムレータ (`v1..v4`) を `PRIME64_1` と `PRIME64_2` で直交初期化します。
     * 2. Every full 32-byte stripe updates `v1..v4` via `xxh64Round(v_i, lane_u64_le)` (multiply -> rotl 31 -> multiply).
     *    32 バイト単位のストライプごとにリトルエンディアン 64-bit 整数を 4 レーン並列で `xxh64Round` 撹拌します。
     * 3. On finalization, if `totalLen >= 32`, `v1..v4` converge via `rotl64` (1, 7, 12, 18) + `xxh64MergeRound`;
     *    otherwise `h64` starts from `seed + PRIME64_5`. Remaining `8B` / `4B` / `1B` tail bytes are folded in,
     *    followed by the 3-step final avalanche (`xor shr 33`, `* PRIME64_2`, `xor shr 29`, `* PRIME64_3`, `xor shr 32`).
     *    完了時は総バイト長が 32 以上なら 4 レーンを回転合成・マージし、未満なら `seed + PRIME64_5` から開始して
     *    末尾の端数バイト（8B / 4B / 1B）を畳み込んだ後、3 段階の最終アバランシェ混合で 16 桁 16 進数へ確定します。
     */
    private class StreamingXxHash64(private val seed: ULong = 0uL) {
        private var totalLen: ULong = 0uL
        private var v1: ULong = seed + PRIME64_1 + PRIME64_2
        private var v2: ULong = seed + PRIME64_2
        private var v3: ULong = seed
        private var v4: ULong = seed - PRIME64_1
        private val mem64 = ByteArray(32)
        private var memSize: Int = 0

        fun update(input: ByteArray, offset: Int, length: Int) {
            if (length <= 0) return
            totalLen += length.toULong()
            var p = offset
            val bEnd = offset + length

            // Buffer partial data when fewer than 32 bytes are accumulated / 32バイト未満の端数は一時バッファへ保持
            if (memSize + length < 32) {
                System.arraycopy(input, p, mem64, memSize, length)
                memSize += length
                return
            }

            // Complete pending 32-byte stripe carried across chunk boundary / チャンク境界を跨ぐ保留ストライプを消化
            if (memSize > 0) {
                val fill = 32 - memSize
                System.arraycopy(input, p, mem64, memSize, fill)
                v1 = xxh64Round(v1, readLittleEndianU64(mem64, 0))
                v2 = xxh64Round(v2, readLittleEndianU64(mem64, 8))
                v3 = xxh64Round(v3, readLittleEndianU64(mem64, 16))
                v4 = xxh64Round(v4, readLittleEndianU64(mem64, 24))
                p += fill
                memSize = 0
            }

            // Fast-path 4-lane stripe loop directly over caller buffer / 入力配列上を直接走査する高速4レーンループ
            if (p <= bEnd - 32) {
                val limit = bEnd - 32
                while (p <= limit) {
                    v1 = xxh64Round(v1, readLittleEndianU64(input, p)); p += 8
                    v2 = xxh64Round(v2, readLittleEndianU64(input, p)); p += 8
                    v3 = xxh64Round(v3, readLittleEndianU64(input, p)); p += 8
                    v4 = xxh64Round(v4, readLittleEndianU64(input, p)); p += 8
                }
            }

            // Save trailing <32-byte remainder for subsequent update or digestHex / 残りの32バイト未満の末尾を退避
            if (p < bEnd) {
                val rem = bEnd - p
                System.arraycopy(input, p, mem64, 0, rem)
                memSize = rem
            }
        }

        fun digestHex(): String {
            var h64: ULong = if (totalLen >= 32uL) {
                var h = rotl64(v1, 1) + rotl64(v2, 7) + rotl64(v3, 12) + rotl64(v4, 18)
                h = xxh64MergeRound(h, v1)
                h = xxh64MergeRound(h, v2)
                h = xxh64MergeRound(h, v3)
                h = xxh64MergeRound(h, v4)
                h
            } else {
                seed + PRIME64_5
            }

            h64 += totalLen

            // Fold remaining 8-byte, 4-byte, and 1-byte tail chunks / 残余8バイト・4バイト・1バイト端数の畳み込み
            var idx = 0
            while (idx <= memSize - 8) {
                val k1 = xxh64Round(0uL, readLittleEndianU64(mem64, idx))
                h64 = h64 xor k1
                h64 = rotl64(h64, 27) * PRIME64_1 + PRIME64_4
                idx += 8
            }

            if (idx <= memSize - 4) {
                val k32 = readLittleEndianU32(mem64, idx)
                h64 = h64 xor (k32 * PRIME64_1)
                h64 = rotl64(h64, 23) * PRIME64_2 + PRIME64_3
                idx += 4
            }

            while (idx < memSize) {
                val b = (mem64[idx].toInt() and 0xFF).toULong()
                h64 = h64 xor (b * PRIME64_5)
                h64 = rotl64(h64, 11) * PRIME64_1
                idx++
            }

            // Final xxHash64 avalanche mix / 最終ビット拡散（アバランシェ）処理
            h64 = h64 xor (h64 shr 33)
            h64 *= PRIME64_2
            h64 = h64 xor (h64 shr 29)
            h64 *= PRIME64_3
            h64 = h64 xor (h64 shr 32)

            return h64.toString(16).padStart(16, '0')
        }
    }

    /**
     * Bit-exact pure-Kotlin implementation of the official `xxHash64` algorithm (`seed = 0`).
     *
     * 日本語: 単一 `ByteArray` に対して公式仕様どおりの 64-bit `xxHash64` (`seed = 0`) を一括計算します。
     */
    private fun computeXxHash64Hex(bytes: ByteArray, seed: ULong = 0uL): String {
        val len = bytes.size
        var offset = 0
        var h64: ULong

        if (len >= 32) {
            var v1 = seed + PRIME64_1 + PRIME64_2
            var v2 = seed + PRIME64_2
            var v3 = seed
            var v4 = seed - PRIME64_1

            val limit = len - 32
            while (offset <= limit) {
                v1 = xxh64Round(v1, readLittleEndianU64(bytes, offset)); offset += 8
                v2 = xxh64Round(v2, readLittleEndianU64(bytes, offset)); offset += 8
                v3 = xxh64Round(v3, readLittleEndianU64(bytes, offset)); offset += 8
                v4 = xxh64Round(v4, readLittleEndianU64(bytes, offset)); offset += 8
            }

            h64 = rotl64(v1, 1) + rotl64(v2, 7) + rotl64(v3, 12) + rotl64(v4, 18)
            h64 = xxh64MergeRound(h64, v1)
            h64 = xxh64MergeRound(h64, v2)
            h64 = xxh64MergeRound(h64, v3)
            h64 = xxh64MergeRound(h64, v4)
        } else {
            h64 = seed + PRIME64_5
        }

        h64 += len.toULong()

        while (offset <= len - 8) {
            val k1 = xxh64Round(0uL, readLittleEndianU64(bytes, offset))
            h64 = h64 xor k1
            h64 = rotl64(h64, 27) * PRIME64_1 + PRIME64_4
            offset += 8
        }

        if (offset <= len - 4) {
            val k32 = readLittleEndianU32(bytes, offset)
            h64 = h64 xor (k32 * PRIME64_1)
            h64 = rotl64(h64, 23) * PRIME64_2 + PRIME64_3
            offset += 4
        }

        while (offset < len) {
            val b = (bytes[offset].toInt() and 0xFF).toULong()
            h64 = h64 xor (b * PRIME64_5)
            h64 = rotl64(h64, 11) * PRIME64_1
            offset++
        }

        // Final avalanche mix / 最終アバランシェ撹拌
        h64 = h64 xor (h64 shr 33)
        h64 *= PRIME64_2
        h64 = h64 xor (h64 shr 29)
        h64 *= PRIME64_3
        h64 = h64 xor (h64 shr 32)

        return h64.toString(16).padStart(16, '0')
    }

    /** Single lane round: `rotl64(acc + input * PRIME64_2, 31) * PRIME64_1` / 単一レーン更新ステップ */
    private fun xxh64Round(acc: ULong, input: ULong): ULong {
        val added = acc + (input * PRIME64_2)
        return rotl64(added, 31) * PRIME64_1
    }

    /** Lane convergence merge step / 4レーン統合時のマージステップ */
    private fun xxh64MergeRound(acc: ULong, value: ULong): ULong {
        val mixed = acc xor xxh64Round(0uL, value)
        return (mixed * PRIME64_1) + PRIME64_4
    }

    /** 64-bit left bitwise rotation / 64-bit 左循環シフト */
    private fun rotl64(x: ULong, r: Int): ULong = (x shl r) or (x shr (64 - r))

    /** Decodes an unaligned 64-bit unsigned little-endian integer / リトルエンディアン 64-bit 符号なし整数読み取り */
    private fun readLittleEndianU64(b: ByteArray, idx: Int): ULong {
        return ((b[idx].toLong() and 0xFFL).toULong()) or
            (((b[idx + 1].toLong() and 0xFFL) shl 8).toULong()) or
            (((b[idx + 2].toLong() and 0xFFL) shl 16).toULong()) or
            (((b[idx + 3].toLong() and 0xFFL) shl 24).toULong()) or
            (((b[idx + 4].toLong() and 0xFFL) shl 32).toULong()) or
            (((b[idx + 5].toLong() and 0xFFL) shl 40).toULong()) or
            (((b[idx + 6].toLong() and 0xFFL) shl 48).toULong()) or
            (((b[idx + 7].toLong() and 0xFFL) shl 56).toULong())
    }

    /** Decodes an unaligned 32-bit unsigned little-endian integer / リトルエンディアン 32-bit 符号なし整数読み取り */
    private fun readLittleEndianU32(b: ByteArray, idx: Int): ULong {
        return ((b[idx].toLong() and 0xFFL).toULong()) or
            (((b[idx + 1].toLong() and 0xFFL) shl 8).toULong()) or
            (((b[idx + 2].toLong() and 0xFFL) shl 16).toULong()) or
            (((b[idx + 3].toLong() and 0xFFL) shl 24).toULong())
    }

    private fun escapeXml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
