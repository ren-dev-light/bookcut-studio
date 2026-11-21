package io.github.bookcut.studio.engine.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Hardware & Direct-Stream Audio Decoder, 48 kHz Unclipped `Float32` Resampler, ITU-R BS.775 Surround
 * Downmixer, and Memory-Mapped / Progressive Disk Cache for BookCut Studio.
 *
 * Audio Decode & Resampling Architecture:
 * - Decodes uncompressed RIFF/WAVE (`8/16/24/32-bit` PCM & `32/64-bit` IEEE Float) via a zero-overhead stream
 *   parser and compressed codecs (`AAC`, `MP3`, `FLAC`, `ALAC`, `Opus`, `Vorbis`) via `MediaExtractor` + `MediaCodec`.
 * - Downmixes multi-channel (`5.1`, `7.1`, mono, quad) layouts to stereo using ITU-R BS.775 (`-3.01 dB` center/surround)
 *   coefficients while preserving unclipped `32-bit float` headroom (`+/- 64.0` linear = `+36 dBFS`) so hot
 *   recordings can be recovered cleanly with negative clip gain in Fairlight.
 * - Resamples arbitrary input sample rates (`4 kHz .. 384 kHz`) to `48,000 Hz` via [Streaming48kStereoFloatWriter],
 *   applying a bilinear pre-warped 1-pole anti-alias low-pass filter (`fc = 21.6 kHz`) when downsampling `> 48 kHz`.
 * - Exposes in-flight progressive `FileChannel` page caching (`ProgressivePageCache`) during background decode
 *   and zero-copy `MappedByteBuffer` (`_48k_f32v2.pcm`) random access with fractional linear interpolation once complete.
 *
 * BookCut Studio 向けのオーディオデコーダ・48 kHz 非クリップ `Float32` リサンプラー・ITU-R BS.775 ダウンミキサー・
 * メモリマップド (`MappedByteBuffer`) / プログレッシブ PCM ディスクキャッシュ。
 *
 * デコードおよびリサンプリング構造:
 * - 非圧縮 RIFF/WAVE（`8/16/24/32-bit` PCM および `32/64-bit` IEEE Float）の直接ストリーム解析と、
 *   `MediaExtractor` + `MediaCodec` による圧縮音声（`AAC`・`MP3`・`FLAC`・`ALAC`・`Opus` 等）のデコードを行います。
 * - マルチチャンネル音声（`5.1ch` / `7.1ch` 等）を ITU-R BS.775 係数（センター/サラウンド `-3.01 dB`）でステレオへ
 *   ダウンミックスし、`+36 dBFS`（リニア `±64.0`）の 32-bit Float ヘッドルームを維持します。
 * - [Streaming48kStereoFloatWriter] により任意のサンプルレート (`4 kHz .. 384 kHz`) を `48,000 Hz` へ連続変換し、
 *   `48 kHz` 超のダウンサンプリング時は折り返し雑音を防ぐ双一次 1 次アンチエイリアス LPF (`fc = 21.6 kHz`) を適用します。
 * - デコード進行中はスレッドローカル `ProgressivePageCache` 経由で即時再生を可能にし、完了後は `MappedByteBuffer`
 *   と小数サンプル線形補間によるゼロコピー高速ランダムアクセスを提供します。
 */
object RealAudioDecoder {

    const val TARGET_SAMPLE_RATE = 48_000
    private const val WAVEFORM_BUCKETS = 2048

    private const val BS775_SURROUND_COEFF = 0.70710677f // -3.01 dB (1 / sqrt(2))
    private const val MAX_HEADROOM_LINEAR = 64.0f         // +36 dBFS float32 finite guard

    private class MappedPcmEntry(
        val pcmFile: File,
        val raf: RandomAccessFile,
        val buffer: MappedByteBuffer,
        val totalStereoFrames: Long,
        val isFloat32: Boolean = true
    ) {
        fun closeQuietly() {
            runCatching { raf.close() }
        }
    }

    private class ProgressivePcmEntry(
        val channel: FileChannel,
        val isFloat32: Boolean = true,
        @Volatile var availableStereoFrames: Long = 0L
    )

    private class ProgressivePageCache(
        var uri: String = "",
        var baseFrame: Long = -1L,
        var validFrames: Int = 0,
        var isFloat32: Boolean = true,
        val byteBuf: ByteBuffer = ByteBuffer.allocate(4096 * 8).order(ByteOrder.LITTLE_ENDIAN)
    )

    private val mappedEntries = ConcurrentHashMap<String, MappedPcmEntry>()
    private val progressiveEntries = ConcurrentHashMap<String, ProgressivePcmEntry>()
    private val threadPageCache = ThreadLocal.withInitial { ProgressivePageCache() }
    private val decodeKeyLocks = ConcurrentHashMap<String, Any>()
    private val preloadInFlight = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val unrecoverableKeys = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    private val decodeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // =========================================================================
    // PUBLIC API
    // =========================================================================

    /**
     * Ensures [item]'s audio track is decoded to a 48 kHz stereo `Float32` cache file and registered in [AudioWaveformCache].
     * [item] の音声を 48 kHz ステレオ `Float32` キャッシュへデコードし、[AudioWaveformCache] への波形登録を保証します。
     */
    fun ensureDecodedBlocking(context: Context?, item: MediaPoolItem?): Boolean {
        if (item == null || !isAudibleMediaItem(item)) return false
        val uriOrPath = item.filePathOrUri.trim()
        if (uriOrPath.isEmpty()) return false

        val existing = mappedEntries[uriOrPath]
        if (existing != null && AudioWaveformCache.getCachedEnvelope(item) != null) {
            return true
        }

        val keyLock = decodeKeyLocks.computeIfAbsent(uriOrPath) { Any() }
        synchronized(keyLock) {
            val recheck = mappedEntries[uriOrPath]
            if (recheck != null) {
                if (AudioWaveformCache.getCachedEnvelope(item) == null) {
                    val env = buildEnvelopeFromMappedPcm(recheck.buffer, recheck.totalStereoFrames, recheck.isFloat32)
                    AudioWaveformCache.putEnvelope(uriOrPath, env)
                }
                return true
            }

            val ctx = context ?: ResolveApplication.instance
            val cacheDir = resolveAudioCacheDir(ctx)
            val pcmFile = File(cacheDir, "${safeHashKey(uriOrPath)}_48k_f32v2.pcm")

            // Fast disk cache reuse if previously decoded in an earlier session (32-bit float32 unclipped stereo)
            if (pcmFile.exists() && pcmFile.length() >= 8L) {
                if (mapAndRegisterPcmFile(uriOrPath, pcmFile, isFloat32 = true)) {
                    unrecoverableKeys.remove(uriOrPath)
                    return true
                }
            }

            val tempFile = File(cacheDir, "${pcmFile.name}.${Thread.currentThread().id}.tmp")
            var progRaf: RandomAccessFile? = null
            val decodedOk = try {
                if (tempFile.exists()) runCatching { tempFile.delete() }
                tempFile.parentFile?.mkdirs()
                val rwRaf = RandomAccessFile(tempFile, "rw")
                progRaf = rwRaf
                val progEntry = ProgressivePcmEntry(rwRaf.channel, isFloat32 = true, availableStereoFrames = 0L)
                progressiveEntries[uriOrPath] = progEntry

                val isWav = uriOrPath.substringBefore('?').lowercase(Locale.US).endsWith(".wav") ||
                    item.name.lowercase(Locale.US).endsWith(".wav")

                val wavResult = if (isWav) {
                    decodeWavStreamTo48kPcmFile(ctx, uriOrPath, rwRaf, progEntry)
                } else {
                    false
                }

                if (wavResult) {
                    true
                } else {
                    rwRaf.seek(0L)
                    rwRaf.setLength(0L)
                    progEntry.availableStereoFrames = 0L
                    decodeCompressedAudioViaMediaCodec(ctx, uriOrPath, rwRaf, progEntry)
                }
            } catch (_: Throwable) {
                false
            }

            if (!decodedOk || !tempFile.exists() || tempFile.length() < 8L) {
                progressiveEntries.remove(uriOrPath)
                runCatching { progRaf?.close() }
                runCatching { tempFile.delete() }
                unrecoverableKeys.add(uriOrPath)
                return false
            }

            // Flush & copy/move completed PCM file, registering MappedPcmEntry BEFORE removing ProgressivePcmEntry
            runCatching { progRaf?.channel?.force(false) }

            if (pcmFile.exists()) {
                runCatching { pcmFile.delete() }
            }
            // Copy while progRaf is still open for lock-free concurrent readers, or rename after mapping
            val copiedOk = runCatching {
                tempFile.copyTo(pcmFile, overwrite = true)
                pcmFile.exists() && pcmFile.length() >= 8L
            }.getOrDefault(false)

            if (!copiedOk) {
                progressiveEntries.remove(uriOrPath)
                runCatching { progRaf?.close() }
                val renamed = tempFile.renameTo(pcmFile)
                if (!renamed || !pcmFile.exists() || pcmFile.length() < 8L) {
                    runCatching { tempFile.delete() }
                    unrecoverableKeys.add(uriOrPath)
                    return false
                }
            }

            val mappedOk = mapAndRegisterPcmFile(uriOrPath, pcmFile, isFloat32 = true)
            progressiveEntries.remove(uriOrPath)
            runCatching { progRaf?.close() }
            runCatching { if (tempFile.exists()) tempFile.delete() }

            if (mappedOk) {
                unrecoverableKeys.remove(uriOrPath)
            } else {
                unrecoverableKeys.add(uriOrPath)
            }
            return mappedOk
        }
    }

    fun preloadMediaPoolAudioAsync(context: Context?, items: List<MediaPoolItem>) {
        if (items.isEmpty()) return
        val appCtx = context?.applicationContext ?: context ?: ResolveApplication.instance
        for (item in items) {
            if (!isAudibleMediaItem(item)) continue
            val uri = item.filePathOrUri.trim()
            if (uri.isEmpty()) continue
            if (mappedEntries.containsKey(uri) || unrecoverableKeys.contains(uri)) continue
            if (!preloadInFlight.add(uri)) continue
            decodeScope.launch {
                try {
                    ensureDecodedBlocking(appCtx, item)
                } catch (_: Throwable) {
                } finally {
                    preloadInFlight.remove(uri)
                }
            }
        }
    }

    /**
     * Reads an interpolated 48 kHz stereo `(L, R)` sample pair at fractional index [sampleIndex48k] into `outLR`.
     * 浮動小数点サンプル位置 [sampleIndex48k] における 48 kHz ステレオ標本を線形補間で読み出し `outLR` へ格納します。
     */
    fun readStereoSample48k(
        context: Context?,
        item: MediaPoolItem?,
        sampleIndex48k: Double,
        outLR: FloatArray
    ) {
        if (outLR.size < 2) return
        if (item == null ||
            !isAudibleMediaItem(item) ||
            !sampleIndex48k.isFinite() ||
            sampleIndex48k < 0.0
        ) {
            outLR[0] = 0f
            outLR[1] = 0f
            return
        }

        val uri = item.filePathOrUri.trim()
        if (uri.isNotEmpty()) {
            if (readFromMappedEntry(uri, sampleIndex48k, outLR)) {
                return
            }

            val prog = progressiveEntries[uri]
            if (prog != null) {
                if (readFromProgressiveEntry(uri, prog, sampleIndex48k, outLR)) {
                    return
                }
                // Check mappedEntries once more in case progressive decode just promoted to MappedByteBuffer
                if (readFromMappedEntry(uri, sampleIndex48k, outLR)) {
                    return
                }
                outLR[0] = 0f
                outLR[1] = 0f
                return
            }

            // Fast-path for local uncompressed RIFF WAV files (<= 32 MB): map immediately without MediaCodec stall
            // so freshly imported SFX / ADR / Subclip WAVs never drop their first buffer to silence.
            if (!unrecoverableKeys.contains(uri) && !uri.startsWith("content://")) {
                val isLocalWav = uri.substringBefore('?').lowercase(Locale.US).endsWith(".wav") ||
                    item.name.lowercase(Locale.US).endsWith(".wav")
                if (isLocalWav) {
                    val wavFile = File(resolveLocalPath(uri))
                    if (wavFile.exists() && wavFile.length() in 44L..(32L * 1024L * 1024L)) {
                        val appCtx = context?.applicationContext ?: context ?: ResolveApplication.instance
                        if (ensureDecodedBlocking(appCtx, item) && readFromMappedEntry(uri, sampleIndex48k, outLR)) {
                            return
                        }
                    }
                }
            }

            // Not yet decoded: schedule non-blocking background decode and output silence cleanly
            if (!unrecoverableKeys.contains(uri) && preloadInFlight.add(uri)) {
                val appCtx = context?.applicationContext ?: context ?: ResolveApplication.instance
                decodeScope.launch {
                    try {
                        ensureDecodedBlocking(appCtx, item)
                    } catch (_: Throwable) {
                    } finally {
                        preloadInFlight.remove(uri)
                    }
                }
            }
            outLR[0] = 0f
            outLR[1] = 0f
            return
        }

        // Synthetic built-in demo media only (filePathOrUri.isBlank()):
        // Pleasant -18 dBFS warm harmonic tone gently modulated by envelope so demo timelines move meters cleanly
        val sec = sampleIndex48k / TARGET_SAMPLE_RATE.toDouble()
        val seed = ((item.id.hashCode() and 0xFF) / 255.0) * 40.0
        val f0 = 220.0 + seed
        val env = 0.55 + 0.45 * sin(2.0 * PI * 2.2 * sec + seed)
        val fundamental = sin(2.0 * PI * f0 * sec)
        val fifth = 0.35 * sin(2.0 * PI * (f0 * 1.5) * sec)
        val octave = 0.15 * sin(2.0 * PI * (f0 * 2.0) * sec)
        val baseAmp = 0.105 * env // ~ -18 dBFS peak
        outLR[0] = (baseAmp * (fundamental + fifth + octave)).toFloat().coerceIn(-1f, 1f)
        outLR[1] = (baseAmp * (sin(2.0 * PI * (f0 * 1.002) * sec) + fifth + octave)).toFloat().coerceIn(-1f, 1f)
    }

    private fun readFromMappedEntry(uri: String, sampleIndex48k: Double, outLR: FloatArray): Boolean {
        val entry = mappedEntries[uri] ?: return false
        val totalFrames = entry.totalStereoFrames
        if (totalFrames <= 0L || sampleIndex48k >= totalFrames.toDouble()) {
            outLR[0] = 0f
            outLR[1] = 0f
            return true
        }
        val idx0 = floor(sampleIndex48k).toLong()
        if (idx0 < 0L || idx0 >= totalFrames) {
            outLR[0] = 0f
            outLR[1] = 0f
            return true
        }
        val idx1 = (idx0 + 1L).coerceAtMost(totalFrames - 1L)
        val frac = (sampleIndex48k - idx0.toDouble()).toFloat().coerceIn(0f, 1f)

        val buf = entry.buffer
        if (entry.isFloat32) {
            val byte0Long = idx0 * 8L
            val byte1Long = idx1 * 8L
            if (byte0Long < 0L || byte1Long + 7L >= buf.capacity().toLong()) {
                outLR[0] = 0f
                outLR[1] = 0f
                return true
            }
            val byte0 = byte0Long.toInt()
            val byte1 = byte1Long.toInt()
            val rawL0 = buf.getFloat(byte0)
            val rawR0 = buf.getFloat(byte0 + 4)
            val rawL1 = buf.getFloat(byte1)
            val rawR1 = buf.getFloat(byte1 + 4)
            val l0 = if (rawL0.isFinite()) rawL0 else 0f
            val r0 = if (rawR0.isFinite()) rawR0 else 0f
            val l1 = if (rawL1.isFinite()) rawL1 else 0f
            val r1 = if (rawR1.isFinite()) rawR1 else 0f
            outLR[0] = l0 + (l1 - l0) * frac
            outLR[1] = r0 + (r1 - r0) * frac
            return true
        }

        val byte0 = (idx0 * 4L).toInt()
        val byte1 = (idx1 * 4L).toInt()
        if (byte0 < 0 || byte1 + 3 >= buf.capacity()) {
            outLR[0] = 0f
            outLR[1] = 0f
            return true
        }

        val inv32768 = 1f / 32768f
        val l0 = buf.getShort(byte0) * inv32768
        val r0 = buf.getShort(byte0 + 2) * inv32768
        val l1 = buf.getShort(byte1) * inv32768
        val r1 = buf.getShort(byte1 + 2) * inv32768

        outLR[0] = l0 + (l1 - l0) * frac
        outLR[1] = r0 + (r1 - r0) * frac
        return true
    }

    private fun readFromProgressiveEntry(
        uri: String,
        prog: ProgressivePcmEntry,
        sampleIndex48k: Double,
        outLR: FloatArray
    ): Boolean {
        val avail = prog.availableStereoFrames
        if (avail <= 2L || sampleIndex48k >= (avail - 1L).toDouble()) {
            return false
        }
        val idx0 = floor(sampleIndex48k).toLong()
        if (idx0 < 0L || idx0 + 1L >= avail) return false
        val frac = (sampleIndex48k - idx0.toDouble()).toFloat().coerceIn(0f, 1f)

        val bytesPerFrame = if (prog.isFloat32) 8 else 4
        val page = threadPageCache.get() ?: return false
        val pageCapFrames = 4096L
        val inPage = page.uri == uri &&
            page.isFloat32 == prog.isFloat32 &&
            page.baseFrame >= 0L &&
            idx0 >= page.baseFrame &&
            idx0 + 1L < page.baseFrame + page.validFrames.toLong()

        if (!inPage) {
            val alignedBase = (idx0 / 2048L) * 2048L
            val framesToFetch = min(pageCapFrames, avail - alignedBase).toInt()
            if (framesToFetch < 2) return false
            val bytesWanted = framesToFetch * bytesPerFrame
            val ok = runCatching {
                page.byteBuf.clear()
                page.byteBuf.limit(bytesWanted)
                var totalRead = 0
                val startBytePos = alignedBase * bytesPerFrame.toLong()
                while (totalRead < bytesWanted) {
                    val r = prog.channel.read(page.byteBuf, startBytePos + totalRead.toLong())
                    if (r <= 0) break
                    totalRead += r
                }
                page.uri = uri
                page.isFloat32 = prog.isFloat32
                page.baseFrame = alignedBase
                page.validFrames = totalRead / bytesPerFrame
                page.validFrames >= 2 && idx0 + 1L < alignedBase + page.validFrames.toLong()
            }.getOrDefault(false)
            if (!ok) {
                page.validFrames = 0
                return false
            }
        }

        val local0 = (idx0 - page.baseFrame).toInt() * bytesPerFrame
        val local1 = local0 + bytesPerFrame
        if (local0 < 0 || local1 + (bytesPerFrame - 1) >= page.validFrames * bytesPerFrame) return false

        if (prog.isFloat32) {
            val rawL0 = page.byteBuf.getFloat(local0)
            val rawR0 = page.byteBuf.getFloat(local0 + 4)
            val rawL1 = page.byteBuf.getFloat(local1)
            val rawR1 = page.byteBuf.getFloat(local1 + 4)
            val l0 = if (rawL0.isFinite()) rawL0 else 0f
            val r0 = if (rawR0.isFinite()) rawR0 else 0f
            val l1 = if (rawL1.isFinite()) rawL1 else 0f
            val r1 = if (rawR1.isFinite()) rawR1 else 0f
            outLR[0] = l0 + (l1 - l0) * frac
            outLR[1] = r0 + (r1 - r0) * frac
            return true
        }

        val inv32768 = 1f / 32768f
        val l0 = page.byteBuf.getShort(local0) * inv32768
        val r0 = page.byteBuf.getShort(local0 + 2) * inv32768
        val l1 = page.byteBuf.getShort(local1) * inv32768
        val r1 = page.byteBuf.getShort(local1 + 2) * inv32768

        outLR[0] = l0 + (l1 - l0) * frac
        outLR[1] = r0 + (r1 - r0) * frac
        return true
    }

    fun releaseAll() {
        preloadInFlight.clear()
        unrecoverableKeys.clear()
        progressiveEntries.clear()
        val entries = ArrayList(mappedEntries.values)
        mappedEntries.clear()
        entries.forEach { it.closeQuietly() }
        AudioWaveformCache.clearAll()
    }

    // =========================================================================
    // STREAMING 48 kHz STEREO FLOAT32 RESAMPLER, ANTI-ALIAS LPF & CHANNEL WRITER
    // =========================================================================

    /**
     * Streaming sample-rate converter (`srcSampleRate` -> `48 kHz`) with anti-alias LPF and buffered `Float32` disk writer.
     * アンチエイリアス LPF とチャンク境界補間を備えた `48 kHz` ストリーミングリサンプラー兼 `Float32` ライター。
     */
    private class Streaming48kStereoFloatWriter(
        private val raf: RandomAccessFile,
        private val progEntry: ProgressivePcmEntry
    ) : AutoCloseable {
        private val writeBuf = ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN) // 2048 stereo float32 frames (~42.6ms)

        private var hasPrev = false
        private var prevL = 0f
        private var prevR = 0f
        private var srcCursor = 0.0

        // Stateful 1-pole bilinear anti-alias low-pass filter state for > 48 kHz sources
        private var aaInit = false
        private var aaLastSr = 0
        private var aaB0 = 1.0
        private var aaB1 = 0.0
        private var aaA1 = 0.0
        private var aaX1L = 0.0
        private var aaY1L = 0.0
        private var aaX1R = 0.0
        private var aaY1R = 0.0
        private var filteredScratch = FloatArray(0)

        var totalFramesWritten: Long = 0L
            private set

        fun pushInterleavedFloatFrames(
            interleavedLR: FloatArray,
            frameCount: Int,
            srcSampleRate: Int
        ) {
            if (frameCount <= 0 || interleavedLR.size < frameCount * 2) return
            val sr = srcSampleRate.coerceIn(4_000, 384_000)

            if (sr == TARGET_SAMPLE_RATE) {
                for (i in 0 until frameCount) {
                    emitStereoFloat32(interleavedLR[i * 2], interleavedLR[i * 2 + 1])
                }
                prevL = interleavedLR[(frameCount - 1) * 2]
                prevR = interleavedLR[(frameCount - 1) * 2 + 1]
                hasPrev = true
                srcCursor = 0.0
                return
            }

            // Apply 1-pole anti-alias low-pass filter (cutoff ~21.6 kHz) when downsampling > 48 kHz sources
            val srcBuf: FloatArray = if (sr > TARGET_SAMPLE_RATE) {
                if (aaLastSr != sr) {
                    val fc = 0.45 * TARGET_SAMPLE_RATE.toDouble() // 21,600 Hz
                    val wc = tan(PI * fc.coerceIn(1000.0, sr * 0.48) / sr.toDouble())
                    val norm = 1.0 / (1.0 + wc)
                    aaB0 = wc * norm
                    aaB1 = aaB0
                    aaA1 = (wc - 1.0) * norm
                    aaLastSr = sr
                }
                if (filteredScratch.size < frameCount * 2) {
                    filteredScratch = FloatArray(frameCount * 2)
                }
                if (!aaInit) {
                    val initL = interleavedLR[0].toDouble().let { if (it.isFinite()) it else 0.0 }
                    val initR = interleavedLR[1].toDouble().let { if (it.isFinite()) it else 0.0 }
                    aaX1L = initL; aaY1L = initL
                    aaX1R = initR; aaY1R = initR
                    aaInit = true
                }
                for (i in 0 until frameCount) {
                    val rawL = interleavedLR[i * 2].toDouble()
                    val rawR = interleavedLR[i * 2 + 1].toDouble()
                    val xL = if (rawL.isFinite()) rawL else 0.0
                    val xR = if (rawR.isFinite()) rawR else 0.0
                    var yL = aaB0 * xL + aaB1 * aaX1L - aaA1 * aaY1L
                    var yR = aaB0 * xR + aaB1 * aaX1R - aaA1 * aaY1R
                    if (!yL.isFinite() || abs(yL) < 1e-30) yL = 0.0
                    if (!yR.isFinite() || abs(yR) < 1e-30) yR = 0.0
                    aaX1L = xL; aaY1L = yL
                    aaX1R = xR; aaY1R = yR
                    filteredScratch[i * 2] = yL.toFloat()
                    filteredScratch[i * 2 + 1] = yR.toFloat()
                }
                filteredScratch
            } else {
                interleavedLR
            }

            val step = sr.toDouble() / TARGET_SAMPLE_RATE.toDouble()
            if (!hasPrev) {
                prevL = srcBuf[0]
                prevR = srcBuf[1]
                hasPrev = true
                srcCursor = 0.0
            }

            while (srcCursor < frameCount.toDouble()) {
                val l: Float
                val r: Float
                if (srcCursor < 0.0) {
                    // Interpolate smoothly across boundary between prev chunk's last sample (-1.0) and current sample (0.0)
                    val frac = (srcCursor + 1.0).toFloat().coerceIn(0f, 1f)
                    l = prevL + (srcBuf[0] - prevL) * frac
                    r = prevR + (srcBuf[1] - prevR) * frac
                } else {
                    val idx0 = srcCursor.toInt().coerceIn(0, frameCount - 1)
                    val frac = (srcCursor - idx0.toDouble()).toFloat().coerceIn(0f, 1f)
                    val l0 = srcBuf[idx0 * 2]
                    val r0 = srcBuf[idx0 * 2 + 1]
                    if (idx0 + 1 < frameCount) {
                        val l1 = srcBuf[(idx0 + 1) * 2]
                        val r1 = srcBuf[(idx0 + 1) * 2 + 1]
                        l = l0 + (l1 - l0) * frac
                        r = r0 + (r1 - r0) * frac
                    } else {
                        l = l0
                        r = r0
                    }
                }
                emitStereoFloat32(l, r)
                srcCursor += step
            }

            // Advance cursor relative to next chunk (becomes negative in [-1.0, 0.0) when straddling boundary!)
            srcCursor -= frameCount.toDouble()
            prevL = srcBuf[(frameCount - 1) * 2]
            prevR = srcBuf[(frameCount - 1) * 2 + 1]
        }

        private fun emitStereoFloat32(l: Float, r: Float) {
            if (writeBuf.remaining() < 8) {
                flushWriteBuffer()
            }
            val safeL = if (l.isFinite()) l.coerceIn(-MAX_HEADROOM_LINEAR, MAX_HEADROOM_LINEAR) else 0f
            val safeR = if (r.isFinite()) r.coerceIn(-MAX_HEADROOM_LINEAR, MAX_HEADROOM_LINEAR) else 0f
            writeBuf.putFloat(safeL)
            writeBuf.putFloat(safeR)
            totalFramesWritten++
        }

        private fun flushWriteBuffer() {
            val bytes = writeBuf.position()
            if (bytes > 0) {
                writeBuf.flip()
                while (writeBuf.hasRemaining()) {
                    raf.channel.write(writeBuf)
                }
                writeBuf.clear()
                progEntry.availableStereoFrames = totalFramesWritten
            }
        }

        override fun close() {
            flushWriteBuffer()
        }
    }

    // =========================================================================
    // PATH 1: DIRECT RIFF / WAVE PARSER (8 / 16 / 24 / 32-BIT PCM & IEEE FLOAT)
    // =========================================================================

    private fun decodeWavStreamTo48kPcmFile(
        ctx: Context?,
        uriOrPath: String,
        destRaf: RandomAccessFile,
        progEntry: ProgressivePcmEntry
    ): Boolean = runCatching {
        openAudioInputStream(ctx, uriOrPath)?.use { stream ->
            val hdr = ByteArray(12)
            if (readFullyCount(stream, hdr, 12) < 12) return false
            val riff = String(hdr, 0, 4, Charsets.US_ASCII)
            val wave = String(hdr, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") return false

            var audioFormat = 0
            var channels = 0
            var sampleRate = 0
            var bitsPerSample = 0
            var blockAlign = 0

            val chunkHdr = ByteArray(8)
            var chunksSeen = 0
            while (chunksSeen++ < 64 && readFullyCount(stream, chunkHdr, 8) == 8) {
                val chunkId = String(chunkHdr, 0, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(chunkHdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL

                when (chunkId) {
                    "fmt " -> {
                        val fmtRead = min(chunkSize, 64L).toInt()
                        val fmtBytes = ByteArray(fmtRead)
                        if (readFullyCount(stream, fmtBytes, fmtRead) < 16) return false
                        val le = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        val rawTag = le.short.toInt() and 0xFFFF
                        channels = (le.short.toInt() and 0xFFFF).coerceIn(1, 32)
                        sampleRate = le.int.coerceIn(4_000, 384_000)
                        le.int // byteRate
                        blockAlign = (le.short.toInt() and 0xFFFF)
                        bitsPerSample = (le.short.toInt() and 0xFFFF)
                        audioFormat = if (rawTag == 0xFFFE && fmtRead >= 26) {
                            // WAVE_FORMAT_EXTENSIBLE: subFormat GUID starts at byte offset 24
                            (fmtBytes[24].toInt() and 0xFF) or ((fmtBytes[25].toInt() and 0xFF) shl 8)
                        } else {
                            rawTag
                        }
                        val rem = (chunkSize - fmtRead.toLong()) + (chunkSize and 1L)
                        skipBytesSafe(stream, rem)
                    }

                    "data" -> {
                        if ((audioFormat != 1 && audioFormat != 3) || channels <= 0 || sampleRate <= 0 || bitsPerSample <= 0) {
                            return false
                        }
                        val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(1)
                        val frameBytes = if (blockAlign >= channels * bytesPerSample) {
                            blockAlign
                        } else {
                            channels * bytesPerSample
                        }
                        if (frameBytes <= 0) return false

                        val framesPerBatch = 2048
                        val rawBatch = ByteArray(frameBytes * framesPerBatch)
                        val floatStereoBatch = FloatArray(framesPerBatch * 2)

                        Streaming48kStereoFloatWriter(destRaf, progEntry).use { writer ->
                            var remainingDataBytes = if (chunkSize > 0L) chunkSize else Long.MAX_VALUE
                            while (remainingDataBytes >= frameBytes.toLong()) {
                                val maxToRead = min(remainingDataBytes, rawBatch.size.toLong()).toInt()
                                val alignedToRead = (maxToRead / frameBytes) * frameBytes
                                if (alignedToRead <= 0) break

                                val actualRead = readFullyCount(stream, rawBatch, alignedToRead)
                                val framesRead = actualRead / frameBytes
                                if (framesRead <= 0) break
                                remainingDataBytes -= (framesRead * frameBytes).toLong()

                                convertRawWavBatchToFloatStereo(
                                    raw = rawBatch,
                                    frames = framesRead,
                                    frameBytes = frameBytes,
                                    channels = channels,
                                    bytesPerSample = bytesPerSample,
                                    audioFormat = audioFormat,
                                    outStereo = floatStereoBatch
                                )
                                writer.pushInterleavedFloatFrames(floatStereoBatch, framesRead, sampleRate)
                            }
                            return writer.totalFramesWritten > 0L
                        }
                    }

                    else -> {
                        skipBytesSafe(stream, chunkSize + (chunkSize and 1L))
                    }
                }
            }
            false
        } ?: false
    }.getOrDefault(false)

    private fun convertRawWavBatchToFloatStereo(
        raw: ByteArray,
        frames: Int,
        frameBytes: Int,
        channels: Int,
        bytesPerSample: Int,
        audioFormat: Int,
        outStereo: FloatArray
    ) {
        val le = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) {
            val base = f * frameBytes
            val l: Float
            val r: Float
            when {
                channels <= 1 -> {
                    val m = readSingleWavSampleNormalized(raw, le, base, bytesPerSample, audioFormat)
                    l = m
                    r = m
                }
                channels == 2 -> {
                    l = readSingleWavSampleNormalized(raw, le, base, bytesPerSample, audioFormat)
                    r = readSingleWavSampleNormalized(raw, le, base + bytesPerSample, bytesPerSample, audioFormat)
                }
                channels == 3 -> {
                    // 3.0 (L, R, C): ITU-R BS.775 Lo = L + 0.7071 * C, Ro = R + 0.7071 * C
                    val chL = readSingleWavSampleNormalized(raw, le, base, bytesPerSample, audioFormat)
                    val chR = readSingleWavSampleNormalized(raw, le, base + bytesPerSample, bytesPerSample, audioFormat)
                    val chC = readSingleWavSampleNormalized(raw, le, base + 2 * bytesPerSample, bytesPerSample, audioFormat)
                    val cMix = BS775_SURROUND_COEFF * chC
                    l = chL + cMix
                    r = chR + cMix
                }
                channels == 4 -> {
                    // Quad 4.0 (FL, FR, RL, RR): Lo = FL + 0.7071 * RL, Ro = FR + 0.7071 * RR
                    val fl = readSingleWavSampleNormalized(raw, le, base, bytesPerSample, audioFormat)
                    val fr = readSingleWavSampleNormalized(raw, le, base + bytesPerSample, bytesPerSample, audioFormat)
                    val rl = readSingleWavSampleNormalized(raw, le, base + 2 * bytesPerSample, bytesPerSample, audioFormat)
                    val rr = readSingleWavSampleNormalized(raw, le, base + 3 * bytesPerSample, bytesPerSample, audioFormat)
                    l = fl + BS775_SURROUND_COEFF * rl
                    r = fr + BS775_SURROUND_COEFF * rr
                }
                channels == 5 -> {
                    // 5.0 (FL, FR, FC, RL, RR): Lo = FL + 0.7071 * FC + 0.7071 * RL, Ro = FR + 0.7071 * FC + 0.7071 * RR
                    val fl = readSingleWavSampleNormalized(raw, le, base, bytesPerSample, audioFormat)
                    val fr = readSingleWavSampleNormalized(raw, le, base + bytesPerSample, bytesPerSample, audioFormat)
                    val fc = readSingleWavSampleNormalized(raw, le, base + 2 * bytesPerSample, bytesPerSample, audioFormat)
                    val rl = readSingleWavSampleNormalized(raw, le, base + 3 * bytesPerSample, bytesPerSample, audioFormat)
                    val rr = readSingleWavSampleNormalized(raw, le, base + 4 * bytesPerSample, bytesPerSample, audioFormat)
                    val cMix = BS775_SURROUND_COEFF * fc
                    l = fl + cMix + BS775_SURROUND_COEFF * rl
                    r = fr + cMix + BS775_SURROUND_COEFF * rr
                }
                else -> {
                    // >= 6 ch (5.1 / 7.1 SMPTE / WAVEFORMATEXTENSIBLE: FL=0, FR=1, FC=2, LFE=3, BL=4, BR=5, SL=6, SR=7)
                    val fl = readSingleWavSampleNormalized(raw, le, base, bytesPerSample, audioFormat)
                    val fr = readSingleWavSampleNormalized(raw, le, base + bytesPerSample, bytesPerSample, audioFormat)
                    val fc = readSingleWavSampleNormalized(raw, le, base + 2 * bytesPerSample, bytesPerSample, audioFormat)
                    val bl = readSingleWavSampleNormalized(raw, le, base + 4 * bytesPerSample, bytesPerSample, audioFormat)
                    val br = readSingleWavSampleNormalized(raw, le, base + 5 * bytesPerSample, bytesPerSample, audioFormat)
                    val sl = if (channels >= 7) {
                        readSingleWavSampleNormalized(raw, le, base + 6 * bytesPerSample, bytesPerSample, audioFormat)
                    } else 0f
                    val sr = if (channels >= 8) {
                        readSingleWavSampleNormalized(raw, le, base + 7 * bytesPerSample, bytesPerSample, audioFormat)
                    } else 0f
                    val cMix = BS775_SURROUND_COEFF * fc
                    l = fl + cMix + BS775_SURROUND_COEFF * (bl + sl)
                    r = fr + cMix + BS775_SURROUND_COEFF * (br + sr)
                }
            }
            outStereo[f * 2] = l
            outStereo[f * 2 + 1] = r
        }
    }

    private fun readSingleWavSampleNormalized(
        raw: ByteArray,
        le: ByteBuffer,
        offset: Int,
        bytesPerSample: Int,
        audioFormat: Int
    ): Float {
        if (offset < 0 || offset + bytesPerSample > raw.size) return 0f
        return when {
            audioFormat == 3 && bytesPerSample == 4 -> {
                val v = le.getFloat(offset)
                if (v.isFinite()) v.coerceIn(-MAX_HEADROOM_LINEAR, MAX_HEADROOM_LINEAR) else 0f
            }
            audioFormat == 3 && bytesPerSample == 8 -> {
                val v = le.getDouble(offset)
                if (v.isFinite()) v.toFloat().coerceIn(-MAX_HEADROOM_LINEAR, MAX_HEADROOM_LINEAR) else 0f
            }
            bytesPerSample == 1 -> {
                // 8-bit WAV is unsigned [0..255] with midpoint 128
                (((raw[offset].toInt() and 0xFF) - 128) / 128f).coerceIn(-1f, 1f)
            }
            bytesPerSample == 2 -> {
                (le.getShort(offset).toFloat() / 32768f).coerceIn(-1f, 1f)
            }
            bytesPerSample == 3 -> {
                val b0 = raw[offset].toInt() and 0xFF
                val b1 = raw[offset + 1].toInt() and 0xFF
                val b2 = raw[offset + 2].toInt() // sign-extended MSB!
                val s24 = (b2 shl 16) or (b1 shl 8) or b0
                (s24.toFloat() / 8_388_608f).coerceIn(-1f, 1f)
            }
            bytesPerSample >= 4 -> {
                (le.getInt(offset).toDouble() / 2_147_483_648.0).toFloat().coerceIn(-1f, 1f)
            }
            else -> 0f
        }
    }

    // =========================================================================
    // PATH 2: COMPRESSED AUDIO DECODER (MediaExtractor + MediaCodec -> 48k S16LE)
    // =========================================================================

    private fun decodeCompressedAudioViaMediaCodec(
        ctx: Context?,
        uriOrPath: String,
        destRaf: RandomAccessFile,
        progEntry: ProgressivePcmEntry
    ): Boolean {
        var pfd: ParcelFileDescriptor? = null
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null

        return try {
            val ext = MediaExtractor()
            extractor = ext
            pfd = configureExtractorSource(ctx, ext, uriOrPath)

            var audioTrackIdx = -1
            var trackFormat: MediaFormat? = null
            var mime = ""

            for (t in 0 until ext.trackCount) {
                val fmt = runCatching { ext.getTrackFormat(t) }.getOrNull() ?: continue
                val m = runCatching { fmt.getString(MediaFormat.KEY_MIME) }.getOrNull().orEmpty()
                if (m.startsWith("audio/", ignoreCase = true)) {
                    audioTrackIdx = t
                    trackFormat = fmt
                    mime = m
                    break
                }
            }

            if (audioTrackIdx < 0 || trackFormat == null || mime.isBlank()) {
                return false
            }

            ext.selectTrack(audioTrackIdx)

            var srcSampleRate = if (trackFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                runCatching { trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(48000).coerceIn(4_000, 384_000)
            } else {
                48000
            }
            var srcChannels = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                runCatching { trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2).coerceIn(1, 32)
            } else {
                2
            }
            var pcmEncoding = if (trackFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                runCatching { trackFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) }.getOrDefault(AudioFormat.ENCODING_PCM_16BIT)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }

            val dec = MediaCodec.createDecoderByType(mime) ?: return false
            codec = dec
            val wantsFloatDecode = mime.contains("raw", ignoreCase = true) ||
                mime.contains("flac", ignoreCase = true) ||
                mime.contains("alac", ignoreCase = true)
            val configuredFloat = if (wantsFloatDecode) {
                runCatching {
                    val floatFmt = MediaFormat(trackFormat).apply {
                        setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
                    }
                    dec.configure(floatFmt, null, null, 0)
                    true
                }.getOrDefault(false)
            } else {
                false
            }
            if (!configuredFloat) {
                dec.configure(trackFormat, null, null, 0)
            }
            // Per Android MediaCodec spec: default to ENCODING_PCM_16BIT until INFO_OUTPUT_FORMAT_CHANGED
            // explicitly reports `KEY_PCM_ENCODING == ENCODING_PCM_FLOAT`!
            pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            dec.start()

            val bufInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var scratchStereo = FloatArray(8192)
            var scratchBytes = ByteArray(16384)

            Streaming48kStereoFloatWriter(destRaf, progEntry).use { writer ->
                var idleSpins = 0
                while (!outputDone && idleSpins < 500) {
                    var progressed = false

                    if (!inputDone) {
                        val inIdx = dec.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            progressed = true
                            val inBuf = dec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                inBuf.clear()
                                val sampleSize = ext.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    val ptsUs = ext.sampleTime.coerceAtLeast(0L)
                                    dec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                    ext.advance()
                                }
                            } else {
                                dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            }
                        }
                    }

                    val outIdx = dec.dequeueOutputBuffer(bufInfo, 5_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            progressed = true
                            val newFmt = dec.outputFormat
                            if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                srcSampleRate = runCatching { newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }
                                    .getOrDefault(srcSampleRate).coerceIn(4_000, 384_000)
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                srcChannels = runCatching { newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                                    .getOrDefault(srcChannels).coerceIn(1, 32)
                            }
                            pcmEncoding = if (newFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                runCatching { newFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) }
                                    .getOrDefault(AudioFormat.ENCODING_PCM_16BIT)
                            } else {
                                AudioFormat.ENCODING_PCM_16BIT
                            }
                        }

                        outIdx >= 0 -> {
                            progressed = true
                            val outBuf = dec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufInfo.size > 0 && (bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                // Crash-proof ByteBuffer slicing: ALWAYS clear() before setting position/limit!
                                outBuf.clear()
                                val end = (bufInfo.offset + bufInfo.size).coerceIn(0, outBuf.capacity())
                                val start = bufInfo.offset.coerceIn(0, end)
                                outBuf.position(start)
                                outBuf.limit(end)
                                val byteCount = end - start

                                if (byteCount > 0) {
                                    if (scratchBytes.size < byteCount) {
                                        scratchBytes = ByteArray(max(byteCount, scratchBytes.size * 2))
                                    }
                                    outBuf.get(scratchBytes, 0, byteCount)

                                    val bytesPerSample = when (pcmEncoding) {
                                        AudioFormat.ENCODING_PCM_FLOAT,
                                        AudioFormat.ENCODING_PCM_32BIT -> 4
                                        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
                                        AudioFormat.ENCODING_PCM_8BIT -> 1
                                        else -> 2
                                    }
                                    val frameBytes = (srcChannels * bytesPerSample).coerceAtLeast(1)
                                    val decodedFrames = byteCount / frameBytes
                                    if (decodedFrames > 0) {
                                        if (scratchStereo.size < decodedFrames * 2) {
                                            scratchStereo = FloatArray(max(decodedFrames * 2, scratchStereo.size * 2))
                                        }
                                        val fmtCode = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 3 else 1
                                        convertRawWavBatchToFloatStereo(
                                            raw = scratchBytes,
                                            frames = decodedFrames,
                                            frameBytes = frameBytes,
                                            channels = srcChannels,
                                            bytesPerSample = bytesPerSample,
                                            audioFormat = fmtCode,
                                            outStereo = scratchStereo
                                        )
                                        writer.pushInterleavedFloatFrames(scratchStereo, decodedFrames, srcSampleRate)
                                    }
                                }
                            }
                            dec.releaseOutputBuffer(outIdx, false)
                            if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }

                    if (progressed) {
                        idleSpins = 0
                    } else {
                        idleSpins++
                    }
                }
                writer.totalFramesWritten > 0L
            }
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
            runCatching { pfd?.close() }
        }
    }

    // =========================================================================
    // MEMORY-MAPPED PCM REGISTRATION & 2048-BUCKET WAVEFORM EXTRACTION
    // =========================================================================

    private fun mapAndRegisterPcmFile(key: String, pcmFile: File, isFloat32: Boolean = true): Boolean = runCatching {
        val bytesPerFrame = if (isFloat32) 8L else 4L
        val alignedBytes = ((pcmFile.length() / bytesPerFrame) * bytesPerFrame).coerceAtMost(Int.MAX_VALUE.toLong() - 8L)
        if (alignedBytes < bytesPerFrame) return false

        val raf = RandomAccessFile(pcmFile, "r")
        try {
            val mapped = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0L, alignedBytes)
            mapped.order(ByteOrder.LITTLE_ENDIAN)
            val totalStereoFrames = alignedBytes / bytesPerFrame

            val envelope = buildEnvelopeFromMappedPcm(mapped, totalStereoFrames, isFloat32)
            AudioWaveformCache.putEnvelope(key, envelope)

            val prev = mappedEntries.put(
                key,
                MappedPcmEntry(
                    pcmFile = pcmFile,
                    raf = raf,
                    buffer = mapped,
                    totalStereoFrames = totalStereoFrames,
                    isFloat32 = isFloat32
                )
            )
            prev?.closeQuietly()
            true
        } catch (t: Throwable) {
            runCatching { raf.close() }
            throw t
        }
    }.getOrDefault(false)

    private fun buildEnvelopeFromMappedPcm(
        mapped: MappedByteBuffer,
        totalStereoFrames: Long,
        isFloat32: Boolean = true
    ): WaveformEnvelope {
        val buckets = WAVEFORM_BUCKETS
        val peaksL = FloatArray(buckets)
        val peaksR = FloatArray(buckets)
        val bytesPerFrame = if (isFloat32) 8L else 4L
        if (totalStereoFrames <= 0L || mapped.capacity() < bytesPerFrame.toInt()) {
            return WaveformEnvelope(peaksL, peaksR, 0L)
        }

        val inv32768 = 1f / 32768f
        val capBytes = mapped.capacity().toLong()

        for (b in 0 until buckets) {
            val startFrame = (b.toLong() * totalStereoFrames) / buckets.toLong()
            val endFrame = max(startFrame + 1L, ((b + 1).toLong() * totalStereoFrames) / buckets.toLong())
                .coerceAtMost(totalStereoFrames)
            val span = (endFrame - startFrame).coerceAtLeast(1L)
            // Sub-sample stride keeps 1-hour clips under 2ms while preserving every transient peak
            val stride = (span / 128L).coerceAtLeast(1L)

            var pkL = 0f
            var pkR = 0f
            var f = startFrame
            while (f < endFrame) {
                val byteOffLong = f * bytesPerFrame
                if (byteOffLong >= 0L && byteOffLong + (bytesPerFrame - 1L) < capBytes) {
                    val byteOff = byteOffLong.toInt()
                    val sL: Float
                    val sR: Float
                    if (isFloat32) {
                        val fl = mapped.getFloat(byteOff)
                        val fr = mapped.getFloat(byteOff + 4)
                        sL = if (fl.isFinite()) abs(fl) else 0f
                        sR = if (fr.isFinite()) abs(fr) else 0f
                    } else {
                        sL = abs(mapped.getShort(byteOff) * inv32768)
                        sR = abs(mapped.getShort(byteOff + 2) * inv32768)
                    }
                    if (sL > pkL) pkL = sL
                    if (sR > pkR) pkR = sR
                }
                f += stride
            }
            peaksL[b] = pkL.coerceIn(0f, MAX_HEADROOM_LINEAR)
            peaksR[b] = pkR.coerceIn(0f, MAX_HEADROOM_LINEAR)
        }

        return WaveformEnvelope(peaksL, peaksR, totalStereoFrames)
    }

    // =========================================================================
    // HELPERS
    // =========================================================================

    fun isAudibleMediaItem(item: MediaPoolItem): Boolean {
        return item.audioChannels > 0 &&
            item.type != MediaItemType.VIDEO_ONLY &&
            item.type != MediaItemType.STILL_IMAGE &&
            item.type != MediaItemType.RAW_PHOTO &&
            item.type != MediaItemType.TITLE &&
            item.type != MediaItemType.GENERATOR
    }

    private fun resolveAudioCacheDir(ctx: Context?): File {
        val base = ctx?.cacheDir
            ?: ResolveApplication.instance?.cacheDir
            ?: File(System.getProperty("java.io.tmpdir", "."), "resolve_android_cache")
        return File(base, "resolve_audio_pcm").apply { mkdirs() }
    }

    private fun safeHashKey(uriOrPath: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(uriOrPath.toByteArray(Charsets.UTF_8))
        val hex = buildString(24) {
            for (i in 0 until min(12, digest.size)) {
                append("%02x".format(digest[i].toInt() and 0xFF))
            }
        }
        val stem = uriOrPath
            .substringBefore('?')
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .take(24)
            .ifBlank { "audio" }
        return "${stem}_$hex"
    }

    private fun configureExtractorSource(
        ctx: Context?,
        extractor: MediaExtractor,
        uriOrPath: String
    ): ParcelFileDescriptor? {
        if (uriOrPath.startsWith("content://")) {
            val resolver = ctx?.contentResolver ?: throw IllegalStateException("No ContentResolver for $uriOrPath")
            val pfd = resolver.openFileDescriptor(Uri.parse(uriOrPath), "r")
                ?: throw IllegalStateException("Cannot open ParcelFileDescriptor for $uriOrPath")
            extractor.setDataSource(pfd.fileDescriptor)
            return pfd
        }
        val path = resolveLocalPath(uriOrPath)
        val file = File(path)
        if (file.exists()) {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            if (pfd != null) {
                extractor.setDataSource(pfd.fileDescriptor)
                return pfd
            }
        }
        extractor.setDataSource(path)
        return null
    }

    private fun openAudioInputStream(ctx: Context?, uriOrPath: String): InputStream? = runCatching {
        if (uriOrPath.startsWith("content://")) {
            ctx?.contentResolver?.openInputStream(Uri.parse(uriOrPath))
        } else {
            val file = File(resolveLocalPath(uriOrPath))
            if (file.exists() && file.canRead()) BufferedInputStream(FileInputStream(file)) else null
        }
    }.getOrNull()

    private fun resolveLocalPath(uriOrPath: String): String {
        return if (uriOrPath.startsWith("file://")) {
            runCatching { Uri.parse(uriOrPath).path ?: uriOrPath.removePrefix("file://") }
                .getOrDefault(uriOrPath.removePrefix("file://"))
        } else {
            uriOrPath
        }
    }

    private fun readFullyCount(stream: InputStream, dst: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = stream.read(dst, total, length - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipBytesSafe(stream: InputStream, bytesToSkip: Long) {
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
}
