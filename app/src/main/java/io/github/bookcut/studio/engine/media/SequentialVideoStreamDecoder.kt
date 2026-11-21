package io.github.bookcut.studio.engine.media

import android.content.Context
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.InputScalingPreset
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Hardware-accelerated sequential video stream decoder (`MediaExtractor` + `MediaCodec`)
 * with lookahead ring-buffering and zero-allocation strided `YUV_420_888` / `YCBCR_P010` -> `ARGB_8888` scaling.
 *
 * Architecture & Codec Pipeline:
 * - Maintains an LRU pool of up to [MAX_ACTIVE_STREAMS] concurrent [StreamDecoderSession] worker threads
 *   (automatically tightened to 3 sessions for Ultra-HD `> 2.3 MP` targets to protect hardware codec slots).
 * - Each session drives an dedicated `MediaExtractor` + `MediaCodec` pipeline configured with
 *   `COLOR_FormatYUV420Flexible`, keeping [LOOKAHEAD_FRAMES] decoded frames ahead of `targetPtsUs` and
 *   [RETAIN_BEHIND_FRAMES] behind in a zero-GC `IntArray` ring buffer.
 * - Backward jumps or forward leaps `> 1.5s` trigger `SEEK_TO_PREVIOUS_SYNC` + `codec.flush()` followed by
 *   fast-forward packet feeding without color-converting pre-roll frames far before `targetPtsUs`.
 * - Converts 8-bit `YUV_420_888` and 10-bit `YCBCR_P010` (`format == 54` MSB) planes directly into scaled,
 *   rotated, PAR-corrected BT.709 `ARGB_8888` buffers across a multi-threaded row-band worker pool.
 *
 * ハードウェアアクセラレーション対応の連続ビデオストリームデコーダ (`MediaExtractor` + `MediaCodec`)。
 * 先読みリングバッファとゼロアロケーション `YUV_420_888` / `YCBCR_P010` → `ARGB_8888` スケーリングを実装します。
 *
 * アーキテクチャとコーデックパイプライン:
 * - 最大 [MAX_ACTIVE_STREAMS] 本（UHD 解像度時はハードウェアデコーダ枠保護のため最大 3 本）の
 *   [StreamDecoderSession] ワーカースレッドを LRU プールで管理します。
 * - 各セッションは `MediaExtractor` と `MediaCodec` (`COLOR_FormatYUV420Flexible`) を連続駆動し、
 *   要求 PTS の前後に [RETAIN_BEHIND_FRAMES] / [LOOKAHEAD_FRAMES] フレームを保持する再利用リングバッファで
 *   フレームごとのキーフレーム再シーク負荷を解消します。
 * - 逆方向シークや `1.5 秒` を超えるジャンプ時は `SEEK_TO_PREVIOUS_SYNC` と `codec.flush()` を実行し、
 *   ターゲット直前まで YUV→RGB 変換をスキップして高速デコードします。
 * - 8-bit `YUV_420_888` および 10-bit `YCBCR_P010` プレーンの `rowStride` / `pixelStride` を事前計算テーブルで解決し、
 *   並列スレッドプールによる行バンド分割で BT.709 `ARGB_8888` へ高速変換します。
 */
object SequentialVideoStreamDecoder {

    internal const val MAX_ACTIVE_STREAMS = 4
    internal const val MAX_POOL_TOTAL_BYTES = 160L * 1024L * 1024L // <= 160 MB total stream ring-buffer ceiling across all tracks
    private const val RING_BUFFER_CAPACITY_SD = 8
    private const val LOOKAHEAD_FRAMES_SD = 4
    private const val RETAIN_BEHIND_FRAMES_SD = 2
    private const val RING_BUFFER_CAPACITY_HD = 4
    private const val LOOKAHEAD_FRAMES_HD = 2
    private const val RETAIN_BEHIND_FRAMES_HD = 1
    private const val PARALLEL_YUV_MIN_PIXELS = 350_000L
    private const val IDLE_SHUTDOWN_NS = 10_000_000_000L
    private const val IDLE_WAIT_STEP_NS = 200_000_000L

    private val threadCounter = AtomicInteger(1)
    private val yuvThreadCounter = AtomicInteger(1)
    private val yuvWorkerCount = min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
    private val yuvWorkerPool = if (yuvWorkerCount > 1) {
        Executors.newFixedThreadPool(yuvWorkerCount) { r ->
            Thread(r, "ResolveYuvWorker-${yuvThreadCounter.getAndIncrement()}").apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY + 1).coerceAtMost(Thread.MAX_PRIORITY)
            }
        }
    } else {
        null
    }
    private val poolLock = Any()
    private val activeStreams = object : LinkedHashMap<String, StreamDecoderSession>(8, 0.75f, true) {}

    /**
     * Acquires a decoded, scaled, and attribute-transformed `ARGB_8888` frame at [frameIndex]
     * from an active or newly spawned [StreamDecoderSession], waiting up to [allowWaitMs].
     *
     * 指定された [frameIndex] に対応するスケーリング・属性適用済み `ARGB_8888` フレームを
     * ストリームセッションから取得します（最大 [allowWaitMs] ミリ秒待機）。
     */
    fun acquirePlaybackFrame(
        context: Context?,
        item: MediaPoolItem?,
        frameIndex: Long,
        dstW: Int,
        dstH: Int,
        scalingPreset: InputScalingPreset,
        allowWaitMs: Long = 12L,
        exactPtsRequired: Boolean = false,
        streamOwnerKey: String? = null
    ): IntArray? {
        if (item == null || item.type != MediaItemType.VIDEO && item.type != MediaItemType.VIDEO_ONLY) {
            return null
        }
        val uriOrPath = item.filePathOrUri.trim()
        if (uriOrPath.isBlank()) return null

        val w = dstW.coerceAtLeast(16)
        val h = dstH.coerceAtLeast(16)
        val containerFps = item.nativeFps.takeIf { it.isFinite() && it > 0.0 } ?: item.fps
        val safeFps = containerFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val clampedFrame = if (item.durationFrames > 0L) {
            frameIndex.coerceIn(0L, (item.durationFrames - 1L).coerceAtLeast(0L))
        } else {
            frameIndex.coerceAtLeast(0L)
        }
        val targetPtsUs = ((clampedFrame.toDouble() * 1_000_000.0) / safeFps).roundToLong().coerceAtLeast(0L)
        val frameDurUs = (1_000_000.0 / safeFps).roundToLong().coerceIn(8_000L, 100_000L)

        val clipOrientDeg = ((item.orientationDegrees % 360) + 360) % 360
        val flipH = item.flipHorizontal
        val flipV = item.flipVertical
        val parFactor = RealMediaDecoder.resolvePixelAspectRatioFactor(item.pixelAspectRatio)
        val expandVideoLevels = item.dataLevels.trim().equals("Video", ignoreCase = true)
        val invertAlpha = item.alphaMode.trim().equals("Invert", ignoreCase = true)
        val attrTag = if (clipOrientDeg == 0 && !flipH && !flipV && abs(parFactor - 1f) < 1e-4f && !expandVideoLevels && !invertAlpha) {
            ""
        } else {
            "|rot=$clipOrientDeg|fh=$flipH|fv=$flipV|par=$parFactor|dl=$expandVideoLevels|invA=$invertAlpha"
        }

        val ctx = (context?.applicationContext ?: context) ?: ResolveApplication.instance
        val sessionKey = "${streamOwnerKey?.takeIf { it.isNotBlank() } ?: uriOrPath}|$uriOrPath|${w}x${h}|${scalingPreset.name}$attrTag"

        var toClose: List<StreamDecoderSession> = emptyList()
        val session: StreamDecoderSession? = synchronized(poolLock) {
            val existing = activeStreams[sessionKey]
            if (existing != null && existing.isHealthy()) {
                existing
            } else {
                existing?.closeAsync()
                activeStreams.remove(sessionKey)
                val created = StreamDecoderSession(
                    ctx = ctx,
                    uriOrPath = uriOrPath,
                    dstW = w,
                    dstH = h,
                    scalingPreset = scalingPreset,
                    nominalFrameDurUs = frameDurUs,
                    clipOrientationDegrees = clipOrientDeg,
                    flipHorizontal = flipH,
                    flipVertical = flipV,
                    parFactor = parFactor,
                    expandVideoLevels = expandVideoLevels,
                    invertAlpha = invertAlpha
                )
                if (!created.start()) {
                    created.closeAsync()
                    null
                } else {
                    activeStreams[sessionKey] = created
                    val maxAllowed = if (w.toLong() * h.toLong() > 2_300_000L) 2 else MAX_ACTIVE_STREAMS
                    val evicted = ArrayList<StreamDecoderSession>(2)
                    while (activeStreams.size > maxAllowed ||
                        (activeStreams.size > 1 && computeActivePoolBytesLocked() > MAX_POOL_TOTAL_BYTES)
                    ) {
                        val eldestKey = activeStreams.entries.firstOrNull()?.key ?: break
                        if (eldestKey == sessionKey) break
                        activeStreams.remove(eldestKey)?.let { evicted.add(it) }
                    }
                    toClose = evicted
                    created
                }
            }
        }
        toClose.forEach { it.closeAsync() }

        return session?.requestFrameAtPts(
            targetPtsUs = targetPtsUs,
            frameDurUs = frameDurUs,
            allowWaitMs = allowWaitMs,
            exactPtsRequired = exactPtsRequired
        )
    }

    /**
     * Evicts and asynchronously releases all active decoder sessions matching [streamOwnerKeyPrefix].
     * 指定プレフィックスに一致するアクティブなデコーダセッションをプールから除外し非同期解放します。
     */
    fun releaseStreamOwner(streamOwnerKeyPrefix: String) {
        if (streamOwnerKeyPrefix.isBlank()) return
        val sessions = synchronized(poolLock) {
            val matched = ArrayList<StreamDecoderSession>()
            val iterator = activeStreams.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key.startsWith("$streamOwnerKeyPrefix|") || entry.key.startsWith(streamOwnerKeyPrefix)) {
                    matched.add(entry.value)
                    iterator.remove()
                }
            }
            matched
        }
        sessions.forEach { it.closeAsync() }
    }

    @JvmOverloads
    fun releaseAll(waitForWorkerShutdownMs: Long = 0L) {
        val sessions = synchronized(poolLock) {
            val copy = ArrayList(activeStreams.values)
            activeStreams.clear()
            copy
        }
        sessions.forEach { it.closeAsync() }
        if (waitForWorkerShutdownMs > 0L && sessions.isNotEmpty()) {
            val deadlineNs = System.nanoTime() + waitForWorkerShutdownMs * 1_000_000L
            for (s in sessions) {
                val remMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
                if (System.nanoTime() >= deadlineNs) break
                s.awaitWorkerExit(remMs)
            }
        }
    }

    /**
     * Computes the worst-case heap footprint (bytes) of a single stream decoder session at `(dstW x dstH)`.
     * 単一ストリームデコーダセッションの解像度別最大ヒープ使用量（バイト）を算出します。
     */
    internal fun computeSessionMaxFootprintBytes(dstW: Int, dstH: Int): Long {
        val pixels = dstW.coerceAtLeast(16).toLong() * dstH.coerceAtLeast(16).toLong()
        val maxTotalBuffers = when {
            pixels > 2_300_000L -> 4L
            pixels >= 850_000L -> (RING_BUFFER_CAPACITY_HD + 1).toLong()
            else -> (RING_BUFFER_CAPACITY_SD + 1).toLong()
        }
        val argbPoolBytes = pixels * 4L * maxTotalBuffers
        val yuvScratchBytes = pixels * 2L
        return argbPoolBytes + yuvScratchBytes
    }

    internal fun activeStreamCount(): Int = synchronized(poolLock) { activeStreams.size }

    internal fun estimatedActivePoolBytes(): Long = synchronized(poolLock) { computeActivePoolBytesLocked() }

    private fun computeActivePoolBytesLocked(): Long {
        var sum = 0L
        for (s in activeStreams.values) {
            sum += s.estimatedMaxFootprintBytes
        }
        return sum
    }

    // =========================================================================
    // PER-STREAM HARDWARE MEDIACODEC RING-BUFFER WORKER
    // ストリーム別ハードウェア MediaCodec リングバッファワーカー
    // =========================================================================

    private class DecodedFrameSlot(
        var ptsUs: Long,
        val pixels: IntArray
    )

    private class StreamDecoderSession(
        private val ctx: Context?,
        private val uriOrPath: String,
        private val dstW: Int,
        private val dstH: Int,
        private val scalingPreset: InputScalingPreset,
        private val nominalFrameDurUs: Long,
        private val clipOrientationDegrees: Int = 0,
        private val flipHorizontal: Boolean = false,
        private val flipVertical: Boolean = false,
        private val parFactor: Float = 1f,
        private val expandVideoLevels: Boolean = false,
        private val invertAlpha: Boolean = false
    ) {
        private val lock = ReentrantLock()
        private val stateChanged = lock.newCondition()
        private val closed = AtomicBoolean(false)
        private val fatalError = AtomicBoolean(false)

        private val pixelCount = dstW.toLong() * dstH.toLong()
        private val isUltraHd = pixelCount > 2_300_000L
        private val isHighDef = pixelCount >= 850_000L
        private val sessionRingCapacity = when {
            isUltraHd -> 3
            isHighDef -> RING_BUFFER_CAPACITY_HD
            else -> RING_BUFFER_CAPACITY_SD
        }
        private val sessionLookaheadFrames = when {
            isUltraHd -> 1
            isHighDef -> LOOKAHEAD_FRAMES_HD
            else -> LOOKAHEAD_FRAMES_SD
        }
        private val sessionRetainBehindFrames = when {
            isUltraHd -> 1
            isHighDef -> RETAIN_BEHIND_FRAMES_HD
            else -> RETAIN_BEHIND_FRAMES_SD
        }
        private val maxTotalSessionBuffers = sessionRingCapacity + 1
        val estimatedMaxFootprintBytes: Long = computeSessionMaxFootprintBytes(dstW, dstH)

        private val ring = ArrayDeque<DecodedFrameSlot>(sessionRingCapacity + 1)
        private val freePixelPool = ArrayDeque<IntArray>(maxTotalSessionBuffers)

        private var targetPtsUs: Long = 0L
        private var lastDecodedPtsUs: Long = Long.MIN_VALUE
        private var streamDurationUs: Long = Long.MAX_VALUE
        private var reachedEos: Boolean = false
        private var workerThread: Thread? = null
        @Volatile
        private var lastRequestNanoTime: Long = System.nanoTime()

        // Reusable plane copy arrays & precomputed 1D coordinate/stride tables on worker thread to avoid per-frame GC allocations
        private var yPlaneScratch = ByteArray(0)
        private var uPlaneScratch = ByteArray(0)
        private var vPlaneScratch = ByteArray(0)
        private var xMapSrc = IntArray(0)
        private var yMapSrc = IntArray(0)
        private var yOffForDx = IntArray(0)
        private var uOffForDx = IntArray(0)
        private var vOffForDx = IntArray(0)
        private var rawCoordForDy = IntArray(0)
        private var cachedMapKey: Long = 0L
        private var cachedStrideCropKey: Long = 0L

        fun isHealthy(): Boolean = !closed.get() && !fatalError.get()

        fun start(): Boolean {
            if (closed.get()) return false
            lastRequestNanoTime = System.nanoTime()
            // Skip redundant throwaway MediaExtractor on the caller thread for real Android content:// URIs;
            // keep the pre-flight check when ctx == null or non-content path so headless JVM unit tests fail fast (<0.1ms).
            val skipCallerPreflight = ctx != null && uriOrPath.startsWith("content://", ignoreCase = true)
            val preflightOk = if (skipCallerPreflight) {
                true
            } else {
                runCatching {
                    val probeExt = MediaExtractor()
                    var pfd: ParcelFileDescriptor? = null
                    try {
                        pfd = configureDataSource(ctx, probeExt, uriOrPath)
                        var foundVideo = false
                        for (t in 0 until probeExt.trackCount) {
                            val fmt = probeExt.getTrackFormat(t) ?: continue
                            val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                            if (mime.startsWith("video/", ignoreCase = true)) {
                                foundVideo = true
                                break
                            }
                        }
                        foundVideo
                    } finally {
                        runCatching { probeExt.release() }
                        runCatching { pfd?.close() }
                    }
                }.getOrDefault(false)
            }

            if (!preflightOk) {
                fatalError.set(true)
                return false
            }

            val t = Thread(
                { runDecoderLoop() },
                "ResolveVideoStreamDecoder-${threadCounter.getAndIncrement()}"
            ).apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY + 1).coerceAtMost(Thread.MAX_PRIORITY)
            }
            workerThread = t
            t.start()
            return true
        }

        fun closeAsync() {
            if (!closed.compareAndSet(false, true)) return
            lock.withLock {
                ring.clear()
                freePixelPool.clear()
                stateChanged.signalAll()
            }
            runCatching { workerThread?.interrupt() }
        }

        fun awaitWorkerExit(maxWaitMs: Long) {
            val t = workerThread ?: return
            if (!t.isAlive || Thread.currentThread() === t) return
            runCatching { t.join(maxWaitMs.coerceIn(1L, 1_000L)) }
        }

        fun requestFrameAtPts(
            targetPtsUs: Long,
            frameDurUs: Long,
            allowWaitMs: Long,
            exactPtsRequired: Boolean = false
        ): IntArray? {
            if (!isHealthy()) return null
            lastRequestNanoTime = System.nanoTime()
            val clampedTarget = if (streamDurationUs < Long.MAX_VALUE && streamDurationUs > frameDurUs) {
                targetPtsUs.coerceIn(0L, streamDurationUs - (frameDurUs / 2L).coerceAtLeast(1_000L))
            } else {
                targetPtsUs.coerceAtLeast(0L)
            }
            val exactToleranceUs = max(frameDurUs * 3L / 4L, 14_000L)
            val fallbackBehindUs = max(frameDurUs * 5L, 180_000L)

            lock.withLock {
                this.targetPtsUs = clampedTarget
                pruneBehindLocked(clampedTarget, frameDurUs)
                stateChanged.signalAll()

                findBestMatchLocked(clampedTarget, exactToleranceUs)?.let { hit ->
                    return hit.pixels.copyOf()
                }

                val effectiveWaitMs = if (ring.isEmpty() && allowWaitMs in 1L..39L) 42L else allowWaitMs
                if (effectiveWaitMs > 0L && !closed.get() && !fatalError.get()) {
                    var remainingNs = effectiveWaitMs * 1_000_000L
                    while (remainingNs > 0L && !closed.get() && !fatalError.get()) {
                        remainingNs = try {
                            stateChanged.awaitNanos(remainingNs)
                        } catch (_: InterruptedException) {
                            break
                        }
                        findBestMatchLocked(clampedTarget, exactToleranceUs)?.let { hit ->
                            return hit.pixels.copyOf()
                        }
                        if (reachedEos && ring.isNotEmpty()) {
                            return ring.last().pixels.copyOf()
                        }
                    }
                }

                if (exactPtsRequired) {
                    return null
                }

                // Non-blocking recent-frame hold while the next frame finishes hardware decode
                return findRecentHoldLocked(clampedTarget, fallbackBehindUs, exactToleranceUs * 2L)?.pixels?.copyOf()
            }
        }

        private fun findBestMatchLocked(targetUs: Long, toleranceUs: Long): DecodedFrameSlot? {
            if (ring.isEmpty()) return null
            var best: DecodedFrameSlot? = null
            var bestDist = Long.MAX_VALUE
            for (slot in ring) {
                val dist = abs(slot.ptsUs - targetUs)
                if (dist <= toleranceUs && dist < bestDist) {
                    best = slot
                    bestDist = dist
                }
            }
            if (best != null) return best
            if (reachedEos && targetUs >= ring.last().ptsUs) {
                return ring.last()
            }
            return null
        }

        private fun findRecentHoldLocked(
            targetUs: Long,
            maxBehindUs: Long,
            maxAheadUs: Long
        ): DecodedFrameSlot? {
            if (ring.isEmpty()) return null
            var best: DecodedFrameSlot? = null
            var bestScore = Long.MAX_VALUE
            for (slot in ring) {
                val delta = targetUs - slot.ptsUs
                if (delta in 0L..maxBehindUs) {
                    if (delta < bestScore) {
                        bestScore = delta
                        best = slot
                    }
                } else if (delta < 0L && -delta <= maxAheadUs) {
                    val penalty = (-delta) + 8_000L
                    if (penalty < bestScore) {
                        bestScore = penalty
                        best = slot
                    }
                }
            }
            return best
        }

        private fun pruneBehindLocked(targetUs: Long, frameDurUs: Long) {
            val minKeepPts = targetUs - (frameDurUs * sessionRetainBehindFrames.toLong())
            while (ring.size > 2 && ring.first().ptsUs < minKeepPts) {
                val evicted = ring.removeFirst()
                if (!closed.get() && ring.size + freePixelPool.size < maxTotalSessionBuffers) {
                    freePixelPool.addLast(evicted.pixels)
                }
            }
        }

        private fun obtainPixelBufferLocked(): IntArray {
            val total = dstW * dstH
            while (freePixelPool.isNotEmpty()) {
                val candidate = freePixelPool.removeFirst()
                if (candidate.size == total) return candidate
            }
            return IntArray(total)
        }

        private fun clearRingLocked() {
            while (ring.isNotEmpty()) {
                val slot = ring.removeFirst()
                if (!closed.get() && ring.size + freePixelPool.size < maxTotalSessionBuffers) {
                    freePixelPool.addLast(slot.pixels)
                }
            }
        }

        private fun runDecoderLoop() {
            var pfd: ParcelFileDescriptor? = null
            var extractor: MediaExtractor? = null
            var codec: MediaCodec? = null

            try {
                val ext = MediaExtractor()
                extractor = ext
                pfd = configureDataSource(ctx, ext, uriOrPath)

                var videoTrackIdx = -1
                var trackFmt: MediaFormat? = null
                var mime = ""

                for (t in 0 until ext.trackCount) {
                    val fmt = runCatching { ext.getTrackFormat(t) }.getOrNull() ?: continue
                    val m = runCatching { fmt.getString(MediaFormat.KEY_MIME) }.getOrNull().orEmpty()
                    if (m.startsWith("video/", ignoreCase = true)) {
                        videoTrackIdx = t
                        trackFmt = fmt
                        mime = m
                        break
                    }
                }

                if (videoTrackIdx < 0 || trackFmt == null || mime.isBlank()) {
                    fatalError.set(true)
                    lock.withLock { stateChanged.signalAll() }
                    return
                }

                ext.selectTrack(videoTrackIdx)

                val durUs = if (trackFmt.containsKey(MediaFormat.KEY_DURATION)) {
                    runCatching { trackFmt.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(Long.MAX_VALUE)
                } else {
                    Long.MAX_VALUE
                }
                var rotationDeg = if (trackFmt.containsKey(MediaFormat.KEY_ROTATION)) {
                    runCatching { trackFmt.getInteger(MediaFormat.KEY_ROTATION) }.getOrDefault(0)
                } else {
                    0
                }

                lock.withLock {
                    if (durUs > 0L) streamDurationUs = durUs
                }

                // Request flexible YUV 4:2:0 + hardware SDR tone-mapping on Android 12+ for 10-bit HDR sources
                runCatching {
                    trackFmt.setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        trackFmt.setInteger(
                            MediaFormat.KEY_COLOR_TRANSFER_REQUEST,
                            MediaFormat.COLOR_TRANSFER_SDR_VIDEO
                        )
                    }
                }
                // Low-latency operating rate hint for smooth desktop NLE playback
                runCatching {
                    trackFmt.setInteger(MediaFormat.KEY_OPERATING_RATE, 120)
                    trackFmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
                }

                val dec = MediaCodec.createDecoderByType(mime)
                if (dec == null) {
                    fatalError.set(true)
                    lock.withLock { stateChanged.signalAll() }
                    return
                }
                codec = dec
                dec.configure(trackFmt, null, null, 0)
                dec.start()

                val bufInfo = MediaCodec.BufferInfo()
                var inputEos = false
                var outputEos = false
                var pendingSeekTargetPtsUs: Long = Long.MIN_VALUE

                // Seek right to initial targetPtsUs if playback started mid-clip
                val initialTarget = lock.withLock { targetPtsUs }
                if (initialTarget > nominalFrameDurUs * 2L) {
                    ext.seekTo(initialTarget, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    pendingSeekTargetPtsUs = initialTarget
                }

                while (!closed.get()) {
                    var desiredPts: Long = 0L
                    var shouldWait = false
                    var needHardwareSeek = false

                    lock.withLock {
                        desiredPts = targetPtsUs
                        val lookaheadLimitUs = desiredPts + nominalFrameDurUs * sessionLookaheadFrames.toLong()
                        val seekJumpForwardThreshold = max(nominalFrameDurUs * 36L, 1_400_000L)

                        if (lastDecodedPtsUs == Long.MIN_VALUE) {
                            needHardwareSeek = if (pendingSeekTargetPtsUs == Long.MIN_VALUE) {
                                desiredPts > seekJumpForwardThreshold
                            } else {
                                desiredPts < pendingSeekTargetPtsUs - nominalFrameDurUs * 4L ||
                                    desiredPts > pendingSeekTargetPtsUs + seekJumpForwardThreshold
                            }
                            if (!needHardwareSeek && outputEos) {
                                shouldWait = true
                            }
                        } else {
                            if (pendingSeekTargetPtsUs != Long.MIN_VALUE && desiredPts < pendingSeekTargetPtsUs) {
                                pendingSeekTargetPtsUs = desiredPts
                            }
                            val jumpedBackward =
                                desiredPts < lastDecodedPtsUs - nominalFrameDurUs * (sessionRetainBehindFrames + 1).toLong() &&
                                    ring.none { abs(it.ptsUs - desiredPts) <= nominalFrameDurUs }
                            val forwardAnchorPts = if (pendingSeekTargetPtsUs != Long.MIN_VALUE) {
                                max(lastDecodedPtsUs, pendingSeekTargetPtsUs)
                            } else {
                                lastDecodedPtsUs
                            }
                            val jumpedFarAhead = desiredPts > forwardAnchorPts + seekJumpForwardThreshold

                            if (jumpedBackward || jumpedFarAhead) {
                                needHardwareSeek = true
                            } else if (outputEos || (lastDecodedPtsUs >= lookaheadLimitUs && ring.isNotEmpty())) {
                                shouldWait = true
                            }
                        }

                        if (shouldWait && !closed.get()) {
                            if (System.nanoTime() - lastRequestNanoTime > IDLE_SHUTDOWN_NS) {
                                closed.set(true)
                            } else {
                                try {
                                    stateChanged.awaitNanos(IDLE_WAIT_STEP_NS)
                                } catch (_: InterruptedException) {
                                    return
                                }
                                if (!closed.get() && System.nanoTime() - lastRequestNanoTime > IDLE_SHUTDOWN_NS) {
                                    closed.set(true)
                                }
                            }
                        }
                    }

                    if (closed.get()) break
                    if (shouldWait) continue

                    if (needHardwareSeek) {
                        runCatching { dec.flush() }
                        ext.seekTo(desiredPts.coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        pendingSeekTargetPtsUs = desiredPts
                        inputEos = false
                        outputEos = false
                        lock.withLock {
                            clearRingLocked()
                            lastDecodedPtsUs = Long.MIN_VALUE
                            reachedEos = false
                        }
                    }

                    // 1. Feed compressed access units
                    if (!inputEos) {
                        for (feedIter in 0 until (if (lastDecodedPtsUs == Long.MIN_VALUE) 10 else 4)) {
                            val inIdx = dec.dequeueInputBuffer(2_500L)
                            if (inIdx < 0) break
                            val inBuf = dec.getInputBuffer(inIdx)
                            if (inBuf == null) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                                break
                            }
                            inBuf.clear()
                            val sampleSize = ext.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                                break
                            } else {
                                val pts = ext.sampleTime.coerceAtLeast(0L)
                                dec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                ext.advance()
                            }
                        }
                    }

                    // 2. Drain decoded video frame(s)
                    if (!outputEos) {
                        val outTimeoutUs = if (lastDecodedPtsUs == Long.MIN_VALUE) 8_000L else 4_000L
                        val outIdx = dec.dequeueOutputBuffer(bufInfo, outTimeoutUs)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val newFmt = runCatching { dec.outputFormat }.getOrNull()
                                if (newFmt != null && newFmt.containsKey(MediaFormat.KEY_ROTATION)) {
                                    rotationDeg = runCatching {
                                        newFmt.getInteger(MediaFormat.KEY_ROTATION)
                                    }.getOrDefault(rotationDeg)
                                }
                            }
                            outIdx >= 0 -> {
                                val isEos = (bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                                val pts = bufInfo.presentationTimeUs.coerceAtLeast(0L)
                                val currentTarget = lock.withLock { targetPtsUs }

                                // Fast-forward pre-roll skip: skip YUV->RGB conversion if > 2 frames before target!
                                val convertThresholdPts = currentTarget - nominalFrameDurUs * 2L
                                val shouldConvert = bufInfo.size > 0 && (pts >= convertThresholdPts || isEos || inputEos)

                                var convertedPixels: IntArray? = null
                                if (shouldConvert) {
                                    val destArray = lock.withLock { obtainPixelBufferLocked() }
                                    val img = runCatching { dec.getOutputImage(outIdx) }.getOrNull()
                                    if (img != null) {
                                        try {
                                            val ok = convertImageToScaledArgb(
                                                image = img,
                                                rotationDegrees = rotationDeg,
                                                dstW = dstW,
                                                dstH = dstH,
                                                scalingPreset = scalingPreset,
                                                outArgb = destArray
                                            )
                                            if (ok) {
                                                convertedPixels = destArray
                                            }
                                        } finally {
                                            runCatching { img.close() }
                                        }
                                    }
                                    if (convertedPixels == null) {
                                        lock.withLock {
                                            if (!closed.get() && ring.size + freePixelPool.size < maxTotalSessionBuffers) {
                                                freePixelPool.addLast(destArray)
                                            }
                                        }
                                    }
                                }

                                runCatching { dec.releaseOutputBuffer(outIdx, false) }

                                lock.withLock {
                                    lastDecodedPtsUs = pts
                                    if (pendingSeekTargetPtsUs != Long.MIN_VALUE) {
                                        val seekCatchupThreshold = max(nominalFrameDurUs * 18L, 700_000L)
                                        if (isEos || pts >= pendingSeekTargetPtsUs - seekCatchupThreshold) {
                                            pendingSeekTargetPtsUs = Long.MIN_VALUE
                                        }
                                    }
                                    if (convertedPixels != null && !closed.get()) {
                                        while (ring.size >= sessionRingCapacity) {
                                            val dropped = ring.removeFirst()
                                            if (ring.size + freePixelPool.size < maxTotalSessionBuffers) {
                                                freePixelPool.addLast(dropped.pixels)
                                            }
                                        }
                                        ring.addLast(DecodedFrameSlot(pts, convertedPixels))
                                    }
                                    if (isEos) {
                                        outputEos = true
                                        reachedEos = true
                                    }
                                    stateChanged.signalAll()
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                fatalError.set(true)
                lock.withLock { stateChanged.signalAll() }
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor?.release() }
                runCatching { pfd?.close() }
                lock.withLock {
                    ring.clear()
                    freePixelPool.clear()
                    stateChanged.signalAll()
                }
                yPlaneScratch = ByteArray(0)
                uPlaneScratch = ByteArray(0)
                vPlaneScratch = ByteArray(0)
            }
        }

        // =====================================================================
        // FAST ZERO-ALLOCATION STRIDED YUV_420_888 / P010 -> SCALED ARGB
        // =====================================================================

        private fun convertImageToScaledArgb(
            image: Image,
            rotationDegrees: Int,
            dstW: Int,
            dstH: Int,
            scalingPreset: InputScalingPreset,
            outArgb: IntArray
        ): Boolean {
            val planes = image.planes ?: return false
            if (planes.size < 3 || outArgb.size < dstW * dstH) return false

            val imgW = image.width
            val imgH = image.height
            if (imgW <= 0 || imgH <= 0) return false

            val crop = runCatching { image.cropRect }.getOrNull()
            val cropL = (crop?.left ?: 0).coerceIn(0, imgW - 1)
            val cropT = (crop?.top ?: 0).coerceIn(0, imgH - 1)
            val cropR = (crop?.right ?: imgW).coerceIn(cropL + 1, imgW)
            val cropB = (crop?.bottom ?: imgH).coerceIn(cropT + 1, imgH)
            val cropW = (cropR - cropL).coerceAtLeast(1)
            val cropH = (cropB - cropT).coerceAtLeast(1)

            val normRot = (((rotationDegrees + clipOrientationDegrees) % 360) + 360) % 360
            val swapWH = normRot == 90 || normRot == 270
            val orientedSrcW = if (swapWH) cropH else cropW
            val orientedSrcH = if (swapWH) cropW else cropH

            val yPlane = planes[0]
            val uPlane = planes[1]
            val vPlane = planes[2]

            val yBuf = yPlane.buffer ?: return false
            val uBuf = uPlane.buffer ?: return false
            val vBuf = vPlane.buffer ?: return false

            val yLen = yBuf.remaining()
            val uLen = uBuf.remaining()
            val vLen = vBuf.remaining()
            if (yLen <= 0 || uLen <= 0 || vLen <= 0) return false

            if (yPlaneScratch.size < yLen) yPlaneScratch = ByteArray(yLen)
            if (uPlaneScratch.size < uLen) uPlaneScratch = ByteArray(uLen)
            if (vPlaneScratch.size < vLen) vPlaneScratch = ByteArray(vLen)

            val yPos = yBuf.position()
            val uPos = uBuf.position()
            val vPos = vBuf.position()
            yBuf.get(yPlaneScratch, 0, yLen)
            uBuf.get(uPlaneScratch, 0, uLen)
            vBuf.get(vPlaneScratch, 0, vLen)
            yBuf.position(yPos)
            uBuf.position(uPos)
            vBuf.position(vPos)

            val isP010 = image.format == 54 // ImageFormat.YCBCR_P010 (16-bit little-endian MSB at +1)
            val msbOffset = if (isP010) 1 else 0
            val yRowStride = yPlane.rowStride
            val yPixStride = yPlane.pixelStride
            val uRowStride = uPlane.rowStride
            val uPixStride = uPlane.pixelStride
            val vRowStride = vPlane.rowStride
            val vPixStride = vPlane.pixelStride

            // Compute destination active sub-rect preserving InputScalingPreset + Pixel Aspect Ratio
            val effectiveDisplayW = orientedSrcW.toFloat() * parFactor
            val effectiveDisplayH = orientedSrcH.toFloat()
            val srcAspect = (effectiveDisplayW / effectiveDisplayH.coerceAtLeast(1f)).coerceAtLeast(1e-4f)
            val dstAspect = dstW.toFloat() / dstH.toFloat()

            val (drawW, drawH) = when (scalingPreset) {
                InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT -> {
                    if (srcAspect > dstAspect) dstW.toFloat() to (dstW.toFloat() / srcAspect)
                    else (dstH.toFloat() * srcAspect) to dstH.toFloat()
                }
                InputScalingPreset.SCALE_FULL_FRAME_WITH_CROP -> {
                    if (srcAspect > dstAspect) (dstH.toFloat() * srcAspect) to dstH.toFloat()
                    else dstW.toFloat() to (dstW.toFloat() / srcAspect)
                }
                InputScalingPreset.CENTER_CROP_NO_RESIZING -> effectiveDisplayW to effectiveDisplayH
                InputScalingPreset.STRETCH_FRAME_TO_ALL_CORNERS -> dstW.toFloat() to dstH.toFloat()
            }

            val leftF = (dstW.toFloat() - drawW) * 0.5f
            val topF = (dstH.toFloat() - drawH) * 0.5f
            val fitLeft = leftF.roundToInt().coerceIn(0, dstW)
            val fitRight = (leftF + drawW).roundToInt().coerceIn(fitLeft, dstW)
            val fitTop = topF.roundToInt().coerceIn(0, dstH)
            val fitBottom = (topF + drawH).roundToInt().coerceIn(fitTop, dstH)

            if (fitLeft >= fitRight || fitTop >= fitBottom) {
                outArgb.fill(0, 0, dstW * dstH)
                return true
            }

            // Fill top & bottom letterbox margins with transparent 0x00000000 so V2+ aspect-mismatched clips show V1 underneath
            if (fitTop > 0) {
                outArgb.fill(0, 0, fitTop * dstW)
            }
            if (fitBottom < dstH) {
                outArgb.fill(0, fitBottom * dstW, dstW * dstH)
            }

            val flipBits = (if (flipHorizontal) 1L else 0L) or (if (flipVertical) 2L else 0L)
            val mapKey = (orientedSrcW.toLong() shl 44) or
                (orientedSrcH.toLong() shl 28) or
                (dstW.toLong() shl 14) or
                dstH.toLong() xor
                (normRot.toLong() shl 56) xor
                (flipBits shl 60) xor
                parFactor.toBits().toLong() xor
                scalingPreset.ordinal.toLong()

            val strideCropKey = (cropL.toLong() shl 48) xor
                (cropT.toLong() shl 36) xor
                (yRowStride.toLong() shl 24) xor
                (uRowStride.toLong() shl 12) xor
                vRowStride.toLong() xor
                ((yPixStride.toLong() shl 40) or (uPixStride.toLong() shl 32) or (vPixStride.toLong() shl 24) or msbOffset.toLong())

            if (cachedMapKey != mapKey ||
                cachedStrideCropKey != strideCropKey ||
                xMapSrc.size != dstW ||
                yMapSrc.size != dstH ||
                yOffForDx.size != dstW ||
                rawCoordForDy.size != dstH
            ) {
                if (xMapSrc.size != dstW) xMapSrc = IntArray(dstW)
                if (yMapSrc.size != dstH) yMapSrc = IntArray(dstH)
                if (yOffForDx.size != dstW) yOffForDx = IntArray(dstW)
                if (uOffForDx.size != dstW) uOffForDx = IntArray(dstW)
                if (vOffForDx.size != dstW) vOffForDx = IntArray(dstW)
                if (rawCoordForDy.size != dstH) rawCoordForDy = IntArray(dstH)

                val safeDrawW = drawW.coerceAtLeast(1f)
                val safeDrawH = drawH.coerceAtLeast(1f)
                for (dx in 0 until dstW) {
                    val u = ((dx + 0.5f - leftF) / safeDrawW) * orientedSrcW.toFloat()
                    val baseOx = u.toInt().coerceIn(0, orientedSrcW - 1)
                    val ox = if (flipHorizontal) (orientedSrcW - 1 - baseOx) else baseOx
                    xMapSrc[dx] = ox
                    if (!swapWH) {
                        val rawX = if (normRot == 180) cropL + (cropW - 1 - ox) else cropL + ox
                        val uvX = rawX shr 1
                        yOffForDx[dx] = rawX * yPixStride + msbOffset
                        uOffForDx[dx] = uvX * uPixStride + msbOffset
                        vOffForDx[dx] = uvX * vPixStride + msbOffset
                    } else {
                        val rawY = if (normRot == 90) cropT + (cropH - 1 - ox) else cropT + ox
                        val uvY = rawY shr 1
                        yOffForDx[dx] = rawY * yRowStride
                        uOffForDx[dx] = uvY * uRowStride
                        vOffForDx[dx] = uvY * vRowStride
                    }
                }
                for (dy in 0 until dstH) {
                    val v = ((dy + 0.5f - topF) / safeDrawH) * orientedSrcH.toFloat()
                    val baseOy = v.toInt().coerceIn(0, orientedSrcH - 1)
                    val oy = if (flipVertical) (orientedSrcH - 1 - baseOy) else baseOy
                    yMapSrc[dy] = oy
                    rawCoordForDy[dy] = when (normRot) {
                        0 -> cropT + oy
                        180 -> cropT + (cropH - 1 - oy)
                        90 -> cropL + oy
                        else -> cropL + (cropW - 1 - oy) // 270
                    }
                }
                cachedMapKey = mapKey
                cachedStrideCropKey = strideCropKey
            }

            val yArr = yPlaneScratch
            val uArr = uPlaneScratch
            val vArr = vPlaneScratch
            val yDx = yOffForDx
            val uDx = uOffForDx
            val vDx = vOffForDx
            val dyCoord = rawCoordForDy
            val contentAlphaBits = if (invertAlpha) 0 else -0x1000000
            val expandVid = expandVideoLevels

            fun convertRowBand(bandStartY: Int, bandEndY: Int) {
                for (dy in bandStartY until bandEndY) {
                    val dstRow = dy * dstW
                    if (fitLeft > 0) {
                        outArgb.fill(0, dstRow, dstRow + fitLeft)
                    }
                    if (fitRight < dstW) {
                        outArgb.fill(0, dstRow + fitRight, dstRow + dstW)
                    }

                    val rcDy = dyCoord[dy]
                    val yBase: Int
                    val uBase: Int
                    val vBase: Int
                    if (!swapWH) {
                        yBase = rcDy * yRowStride
                        val uvY = rcDy shr 1
                        uBase = uvY * uRowStride
                        vBase = uvY * vRowStride
                    } else {
                        yBase = rcDy * yPixStride + msbOffset
                        val uvX = rcDy shr 1
                        uBase = uvX * uPixStride + msbOffset
                        vBase = uvX * vPixStride + msbOffset
                    }

                    for (dx in fitLeft until fitRight) {
                        val yIdx = yBase + yDx[dx]
                        val uIdx = uBase + uDx[dx]
                        val vIdx = vBase + vDx[dx]

                        val yVal = if (yIdx in 0 until yLen) (yArr[yIdx].toInt() and 0xFF) else 16
                        val uVal = if (uIdx in 0 until uLen) (uArr[uIdx].toInt() and 0xFF) - 128 else 0
                        val vVal = if (vIdx in 0 until vLen) (vArr[vIdx].toInt() and 0xFF) - 128 else 0

                        // BT.709 integer fixed-point YUV -> RGB
                        val ySub = yVal - 16
                        val c = (if (ySub > 0) ySub else 0) * 298
                        val r = (c + 459 * vVal + 128) shr 8
                        val g = (c - 55 * uVal - 136 * vVal + 128) shr 8
                        val b = (c + 541 * uVal + 128) shr 8

                        var rc = if (r < 0) 0 else if (r > 255) 255 else r
                        var gc = if (g < 0) 0 else if (g > 255) 255 else g
                        var bc = if (b < 0) 0 else if (b > 255) 255 else b
                        if (expandVid) {
                            rc = (((rc - 16) * 255 + 109) / 219).coerceIn(0, 255)
                            gc = (((gc - 16) * 255 + 109) / 219).coerceIn(0, 255)
                            bc = (((bc - 16) * 255 + 109) / 219).coerceIn(0, 255)
                        }
                        outArgb[dstRow + dx] = contentAlphaBits or (rc shl 16) or (gc shl 8) or bc
                    }
                }
            }

            val activeW = fitRight - fitLeft
            val activeH = fitBottom - fitTop
            val pool = yuvWorkerPool
            if (activeW.toLong() * activeH.toLong() >= PARALLEL_YUV_MIN_PIXELS &&
                pool != null &&
                yuvWorkerCount > 1 &&
                activeH >= yuvWorkerCount
            ) {
                val bands = min(yuvWorkerCount, activeH)
                val futures = ArrayList<Future<*>>(bands - 1)
                for (b in 1 until bands) {
                    val bStart = fitTop + (activeH * b) / bands
                    val bEnd = fitTop + (activeH * (b + 1)) / bands
                    if (bStart < bEnd) {
                        futures.add(pool.submit { convertRowBand(bStart, bEnd) })
                    }
                }
                val band0End = fitTop + activeH / bands
                if (fitTop < band0End) {
                    convertRowBand(fitTop, band0End)
                }
                for (f in futures) {
                    f.get()
                }
            } else {
                convertRowBand(fitTop, fitBottom)
            }
            return true
        }
    }

    private fun configureDataSource(
        ctx: Context?,
        extractor: MediaExtractor,
        uriOrPath: String
    ): ParcelFileDescriptor? {
        if (uriOrPath.startsWith("content://", ignoreCase = true)) {
            val pfd = RealMediaDecoder.openSeekableOrStagedPfd(ctx, uriOrPath)
            extractor.setDataSource(pfd.fileDescriptor)
            return pfd
        }
        val cleanPath = if (uriOrPath.startsWith("file://", ignoreCase = true)) {
            Uri.parse(uriOrPath).path ?: uriOrPath.removePrefix("file://")
        } else {
            uriOrPath
        }
        val file = File(cleanPath)
        if (file.exists()) {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            if (pfd != null) {
                extractor.setDataSource(pfd.fileDescriptor)
                return pfd
            }
        }
        extractor.setDataSource(cleanPath)
        return null
    }
}
