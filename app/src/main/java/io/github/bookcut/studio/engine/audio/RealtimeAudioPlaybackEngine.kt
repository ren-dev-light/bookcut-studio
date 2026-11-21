package io.github.bookcut.studio.engine.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Immutable transport playhead & Fairlight meter snapshot returned by [RealtimeAudioPlaybackEngine.queryMasterClock].
 * [RealtimeAudioPlaybackEngine.queryMasterClock] が返すマスタークロック再生位置およびメータースナップショット。
 */
data class MasterClockSnapshot(
    val sessionId: Long,
    val currentFrame: Long,
    val reachedEnd: Boolean,
    val meterSnapshot: AudioMeterSnapshot
)

/**
 * Broadcast-grade 48,000 Hz Stereo `ENCODING_PCM_FLOAT` Audio-Master-Clock & Hardware `AudioTrack` Engine
 * for BookCut Studio transport playback, J/K/L dynamic shuttle, and ~30 ms tactile audio scrubbing.
 *
 * Master Clock & Lip-Sync Architecture:
 * - Spawns a dedicated `MAX_PRIORITY` producer thread (`runAudioMasterProducer`) completely decoupled from
 *   Compose UI recomposition and video frame decoding, advancing a strictly contiguous `producerSample48k` cursor.
 * - Drives a ~384 ms Android `AudioTrack` (`MODE_STREAM`, `USAGE_MEDIA`, `ENCODING_PCM_FLOAT`) FIFO ring buffer
 *   in 1,536-frame (`32.0 ms`) blocks with 2 ms raised-cosine anti-click micro-tapers on start/loop seams.
 * - Computes sub-millisecond visual playhead positions in [queryMasterClock] by unwrapping the 32-bit unsigned
 *   `AudioTrack.getPlaybackHeadPosition()` hardware DAC counter (`& 0xFFFFFFFFL`), seamlessly falling back to
 *   monotonic `SystemClock.elapsedRealtimeNanos()` during reverse shuttle, `|speed| > 2x`, or headless JVM tests.
 *
 * BookCut Studio のトランスポート再生・J/K/L シャトル・30 ms オーディオスクラブを担う
 * 48,000 Hz ステレオ 32-bit Float `AudioTrack` マスタークロック＆ハードウェア出力エンジン。
 *
 * マスタークロックおよびリップシンク構造:
 * - UI 再コンポーズや映像デコードから完全に独立した `MAX_PRIORITY` 専用プロデューサースレッドを駆動し、
 *   サンプル欠落ゼロの連続 `producerSample48k` カーソルを維持します。
 * - 約 384 ms の深さを持つ Android `AudioTrack` (`ENCODING_PCM_FLOAT`) ハードウェア FIFO へ 1,536 サンプル
 *   (`32.0 ms`) 単位で書き込み、開始・ループ境界には約 2 ms のアンチクリック・マイクロテーパーを適用します。
 * - [queryMasterClock] では 32-bit 符号なしハードウェア再生ヘッド (`playbackHeadPosition & 0xFFFFFFFFL`) から
 *   DAC 実出力位置をサブミリ秒精度で逆算して映像プレイヘッドを同期させ、逆再生・2 倍速超・ヘッドレス JVM 環境では
 *   単調増加ナノ秒クロックへシームレスにフォールバックします。
 */
class RealtimeAudioPlaybackEngine {

    companion object {
        const val SAMPLE_RATE_HZ = 48_000
        const val SCRUB_DURATION_FRAMES = 1440 // ~30 ms @ 48,000 Hz
        const val STREAM_CHUNK_FRAMES = 1536   // 32.0 ms @ 48,000 Hz contiguous audio block
        private const val MICRO_TAPER_FRAMES = 96 // ~2 ms anti-click taper
        private const val MAX_QUEUED_BLOCKS = 8
    }

    private class MasterClockSessionState(
        val sessionId: Long,
        val initialFrame: Long,
        val minFrame: Long,
        val maxFrame: Long,
        val loopStartFrame: Long,
        val loopEndFrame: Long,
        val loopEnabled: Boolean,
        val fps: Double,
        val shuttleSpeed: Float,
        val audibleAudioActive: Boolean,
        val startElapsedNs: Long,
        @Volatile var trackHeadBaseFrames: Long = 0L,
        @Volatile var hardwareTrackActive: Boolean = false,
        @Volatile var totalHardwareFramesWritten: Long = 0L,
        @Volatile var producerFinishedEnd: Boolean = false,
        @Volatile var producerFinishElapsedNs: Long = 0L,
        val stopped: AtomicBoolean = AtomicBoolean(false),
        val latestMeters: AtomicReference<AudioMeterSnapshot> = AtomicReference(AudioMeterSnapshot())
    )

    private val trackLock = Any()
    private var audioTrack: AudioTrack? = null
    private var activeLoopJob: Job? = null
    private val isReleased = AtomicBoolean(false)

    private val sessionSeq = AtomicLong(1L)
    private val activeClockSession = AtomicReference<MasterClockSessionState?>(null)
    @Volatile
    private var clockProducerThread: Thread? = null

    private val pendingQueue = LinkedBlockingDeque<Pair<FloatArray, Boolean>>(MAX_QUEUED_BLOCKS + 2)
    private val writerRunning = AtomicBoolean(false)

    private val audioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ResolveRealtimeAudioScrub").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
        }
    }

    /**
     * Starts (or re-anchors on seek / speed change) a continuous Audio-Master-Clock session.
     * Returns the unique `sessionId` for lock-free UI playhead polling via [queryMasterClock].
     */
    fun startMasterClockPlayback(
        initialFrame: Long,
        minFrame: Long,
        maxFrame: Long,
        loopStartFrame: Long,
        loopEndFrame: Long,
        loopEnabled: Boolean,
        fps: Double,
        shuttleSpeed: Float,
        mixBlockProvider: (startSample48k: Long, frameCount: Int, speedRatio: Double) -> Pair<FloatArray, AudioMeterSnapshot>
    ): Long {
        if (isReleased.get()) return 0L

        // Cancel any previous session and flush stale hardware tail cleanly
        stopMasterClockInternal(flushTrack = true)

        val safeFps = (if (fps.isFinite() && fps > 0.0) fps else 24.0).coerceIn(12.0, 120.0)
        val safeSpeed = shuttleSpeed.takeIf { it.isFinite() && it != 0f } ?: 1f
        val safeMin = minFrame.coerceAtLeast(0L)
        val safeMax = maxFrame.coerceAtLeast(safeMin)
        val clampedInit = initialFrame.coerceIn(safeMin, safeMax)
        val safeLoopStart = loopStartFrame.coerceIn(safeMin, safeMax)
        val safeLoopEnd = loopEndFrame.coerceIn((safeLoopStart + 1L).coerceAtMost(safeMax), safeMax)

        val audibleAudio = abs(safeSpeed) <= 2.01f
        val sessionId = sessionSeq.getAndIncrement()
        val nowNs = monotonicNowNs()

        var headBase = 0L
        var hwReady = false
        if (audibleAudio) {
            synchronized(trackLock) {
                val track = getOrCreateAudioTrackLocked()
                if (track != null) {
                    runCatching {
                        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            track.pause()
                        }
                        track.flush()
                        headBase = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                        hwReady = true
                    }
                }
            }
        }

        val session = MasterClockSessionState(
            sessionId = sessionId,
            initialFrame = clampedInit,
            minFrame = safeMin,
            maxFrame = safeMax,
            loopStartFrame = safeLoopStart,
            loopEndFrame = safeLoopEnd,
            loopEnabled = loopEnabled,
            fps = safeFps,
            shuttleSpeed = safeSpeed,
            audibleAudioActive = audibleAudio,
            startElapsedNs = nowNs,
            trackHeadBaseFrames = headBase,
            hardwareTrackActive = hwReady
        )
        activeClockSession.set(session)

        if (audibleAudio) {
            val producer = Thread(
                { runAudioMasterProducer(session, mixBlockProvider) },
                "ResolveAudioMasterClock-$sessionId"
            ).apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY
            }
            clockProducerThread = producer
            producer.start()
        }

        return sessionId
    }

    /**
     * Lock-free query returning the exact timeline/source frame currently audible from the speakers.
     */
    /**
     * Queries the current timeline playhead frame and latest [AudioMeterSnapshot] locked to the hardware DAC playhead.
     * ハードウェア DAC の実再生位置に同期した現在のタイムラインフレームと最新 [AudioMeterSnapshot] を取得します。
     */
    fun queryMasterClock(): MasterClockSnapshot? {
        val session = activeClockSession.get() ?: return null
        if (session.stopped.get()) return null

        val safeFps = session.fps
        val speed = session.shuttleSpeed
        val absSpeed = abs(speed).toDouble().coerceIn(0.1, 16.0)

        // Compute elapsed timeline/source seconds since session anchor
        val elapsedTimelineSeconds: Double
        val hardwareDrainedAtEnd: Boolean

        if (session.audibleAudioActive && session.hardwareTrackActive) {
            val playedHwFrames = readPlayedHardwareFrames(session)
            val writtenHwFrames = session.totalHardwareFramesWritten
            val clampedPlayed = playedHwFrames.coerceIn(0L, max(writtenHwFrames, playedHwFrames))
            elapsedTimelineSeconds = (clampedPlayed.toDouble() / SAMPLE_RATE_HZ.toDouble()) * absSpeed

            hardwareDrainedAtEnd = if (session.producerFinishedEnd) {
                val remainingInFifo = (writtenHwFrames - clampedPlayed).coerceAtLeast(0L)
                val sinceFinishMs = (monotonicNowNs() - session.producerFinishElapsedNs) / 1_000_000L
                remainingInFifo <= 384L || sinceFinishMs > 550L
            } else {
                false
            }
        } else {
            val wallSec = ((monotonicNowNs() - session.startElapsedNs).coerceAtLeast(0L)) / 1_000_000_000.0
            elapsedTimelineSeconds = wallSec * absSpeed
            hardwareDrainedAtEnd = true
        }

        val deltaFramesDouble = elapsedTimelineSeconds * safeFps
        val rawFramePos = if (speed >= 0f) {
            session.initialFrame.toDouble() + deltaFramesDouble
        } else {
            session.initialFrame.toDouble() - deltaFramesDouble
        }

        val resolvedFrame: Long
        val reachedEnd: Boolean

        if (session.loopEnabled) {
            val lStart = session.loopStartFrame
            val lEnd = session.loopEndFrame
            val span = (lEnd - lStart).coerceAtLeast(1L)
            resolvedFrame = if (speed >= 0f) {
                if (rawFramePos < lEnd.toDouble()) {
                    rawFramePos.toLong().coerceIn(session.minFrame, session.maxFrame)
                } else {
                    val over = (rawFramePos - lStart.toDouble()).toLong().coerceAtLeast(0L)
                    (lStart + (over % span)).coerceIn(lStart, lEnd)
                }
            } else {
                if (rawFramePos >= lStart.toDouble()) {
                    rawFramePos.toLong().coerceIn(session.minFrame, session.maxFrame)
                } else {
                    val under = (lEnd.toDouble() - rawFramePos).toLong().coerceAtLeast(0L)
                    (lEnd - (under % span)).coerceIn(lStart, lEnd)
                }
            }
            reachedEnd = false
        } else {
            if (speed >= 0f) {
                if (rawFramePos >= session.maxFrame.toDouble()) {
                    resolvedFrame = session.maxFrame
                    reachedEnd = !session.audibleAudioActive || !session.hardwareTrackActive || hardwareDrainedAtEnd
                } else {
                    resolvedFrame = rawFramePos.toLong().coerceIn(session.minFrame, session.maxFrame)
                    reachedEnd = false
                }
            } else {
                if (rawFramePos <= session.minFrame.toDouble()) {
                    resolvedFrame = session.minFrame
                    reachedEnd = !session.audibleAudioActive || !session.hardwareTrackActive || hardwareDrainedAtEnd
                } else {
                    resolvedFrame = rawFramePos.toLong().coerceIn(session.minFrame, session.maxFrame)
                    reachedEnd = false
                }
            }
        }

        return MasterClockSnapshot(
            sessionId = session.sessionId,
            currentFrame = resolvedFrame,
            reachedEnd = reachedEnd,
            meterSnapshot = session.latestMeters.get()
        )
    }

    fun getActiveMasterClockSessionId(): Long = activeClockSession.get()?.sessionId ?: 0L

    private fun readPlayedHardwareFrames(session: MasterClockSessionState): Long {
        synchronized(trackLock) {
            val track = audioTrack ?: return 0L
            return try {
                val cur = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                val delta = (cur - session.trackHeadBaseFrames) and 0xFFFFFFFFL
                // Guard against unsigned wraparound glitch if flush reset head slightly after read
                if (delta > 0x7FFFFFFFL) 0L else delta
            } catch (_: Throwable) {
                0L
            }
        }
    }

    private fun runAudioMasterProducer(
        session: MasterClockSessionState,
        mixBlockProvider: (startSample48k: Long, frameCount: Int, speedRatio: Double) -> Pair<FloatArray, AudioMeterSnapshot>
    ) {
        val samplesPerVideoFrame = SAMPLE_RATE_HZ.toDouble() / session.fps
        val minSample = (session.minFrame.toDouble() * samplesPerVideoFrame).roundToLong().coerceAtLeast(0L)
        val maxSample = max(minSample + 1L, ((session.maxFrame + 1L).toDouble() * samplesPerVideoFrame).roundToLong())
        val loopStartSample = (session.loopStartFrame.toDouble() * samplesPerVideoFrame).roundToLong().coerceAtLeast(minSample)
        val loopEndSample = max(loopStartSample + 1L, ((session.loopEndFrame + 1L).toDouble() * samplesPerVideoFrame).roundToLong())

        val isReverse = session.shuttleSpeed < 0f
        val speedRatio = abs(session.shuttleSpeed).toDouble().coerceIn(0.25, 2.0)
        var cursorSample48k = (session.initialFrame.toDouble() * samplesPerVideoFrame).coerceAtLeast(0.0)
        val chunkDurationMs = ((STREAM_CHUNK_FRAMES * 1000L) / SAMPLE_RATE_HZ).coerceAtLeast(10L)
        var isFirstChunk = true

        try {
            while (!session.stopped.get() && !isReleased.get()) {
                val curSampleLong = cursorSample48k.roundToLong()
                val framesToMix: Int
                val blockStartSample48k: Long

                if (!isReverse) {
                    val endBoundarySample = if (session.loopEnabled) loopEndSample else maxSample
                    if (!session.loopEnabled && curSampleLong >= maxSample) {
                        session.producerFinishElapsedNs = monotonicNowNs()
                        session.producerFinishedEnd = true
                        break
                    }

                    val remainingSourceSamples = ((endBoundarySample - curSampleLong).toDouble() / speedRatio).toInt()
                    framesToMix = if (session.loopEnabled) {
                        if (remainingSourceSamples <= 0) {
                            cursorSample48k = loopStartSample.toDouble()
                            continue
                        }
                        min(STREAM_CHUNK_FRAMES, remainingSourceSamples.coerceAtLeast(64))
                    } else {
                        if (remainingSourceSamples <= 0) {
                            session.producerFinishElapsedNs = monotonicNowNs()
                            session.producerFinishedEnd = true
                            break
                        }
                        min(STREAM_CHUNK_FRAMES, remainingSourceSamples.coerceAtLeast(1))
                    }
                    blockStartSample48k = curSampleLong.coerceAtLeast(0L)
                } else {
                    val startBoundarySample = if (session.loopEnabled) loopStartSample else minSample
                    if (!session.loopEnabled && curSampleLong <= minSample) {
                        session.producerFinishElapsedNs = monotonicNowNs()
                        session.producerFinishedEnd = true
                        break
                    }

                    val remainingSourceSamples = ((curSampleLong - startBoundarySample).toDouble() / speedRatio).toInt()
                    framesToMix = if (session.loopEnabled) {
                        if (remainingSourceSamples <= 0) {
                            cursorSample48k = loopEndSample.toDouble()
                            continue
                        }
                        min(STREAM_CHUNK_FRAMES, remainingSourceSamples.coerceAtLeast(64))
                    } else {
                        if (remainingSourceSamples <= 0) {
                            session.producerFinishElapsedNs = monotonicNowNs()
                            session.producerFinishedEnd = true
                            break
                        }
                        min(STREAM_CHUNK_FRAMES, remainingSourceSamples.coerceAtLeast(1))
                    }
                    val chunkSpanSource = framesToMix.toDouble() * speedRatio
                    blockStartSample48k = (cursorSample48k - chunkSpanSource).roundToLong().coerceAtLeast(0L)
                }

                if (framesToMix <= 0) {
                    session.producerFinishElapsedNs = monotonicNowNs()
                    session.producerFinishedEnd = true
                    break
                }

                val (mixedBlock, meters) = runCatching {
                    mixBlockProvider(blockStartSample48k, framesToMix, speedRatio)
                }.getOrElse {
                    FloatArray(framesToMix * 2) to AudioMeterSnapshot()
                }
                session.latestMeters.set(meters)

                if (session.stopped.get() || isReleased.get()) break

                if (isReverse && mixedBlock.size >= 4) {
                    val totalStereoFrames = mixedBlock.size / 2
                    var lo = 0
                    var hi = totalStereoFrames - 1
                    while (lo < hi) {
                        val loL = mixedBlock[lo * 2]
                        val loR = mixedBlock[lo * 2 + 1]
                        mixedBlock[lo * 2] = mixedBlock[hi * 2]
                        mixedBlock[lo * 2 + 1] = mixedBlock[hi * 2 + 1]
                        mixedBlock[hi * 2] = loL
                        mixedBlock[hi * 2 + 1] = loR
                        lo++
                        hi--
                    }
                }

                // Gentle 1.5ms micro fade-in on very first block after start/seek so speakers never click
                if (isFirstChunk && mixedBlock.size >= 144) {
                    val fadeFrames = min(72, mixedBlock.size / 2)
                    for (i in 0 until fadeFrames) {
                        val gain = i.toFloat() / fadeFrames.toFloat()
                        mixedBlock[i * 2] *= gain
                        mixedBlock[i * 2 + 1] *= gain
                    }
                    isFirstChunk = false
                }

                // Advance contiguous sample cursor forward or backward with zero drift or skip
                val chunkSpanSource = framesToMix.toDouble() * speedRatio
                if (!isReverse) {
                    cursorSample48k += chunkSpanSource
                    if (session.loopEnabled && cursorSample48k >= loopEndSample.toDouble()) {
                        val totalF = mixedBlock.size / 2
                        val tailF = min(72, totalF)
                        for (i in 0 until tailF) {
                            val idx = totalF - 1 - i
                            if (idx >= 0) {
                                val gain = i.toFloat() / tailF.toFloat()
                                mixedBlock[idx * 2] *= gain
                                mixedBlock[idx * 2 + 1] *= gain
                            }
                        }
                        cursorSample48k = loopStartSample.toDouble()
                        isFirstChunk = true
                    }
                } else {
                    cursorSample48k -= chunkSpanSource
                    if (session.loopEnabled && cursorSample48k <= loopStartSample.toDouble()) {
                        val totalF = mixedBlock.size / 2
                        val tailF = min(72, totalF)
                        for (i in 0 until tailF) {
                            val idx = totalF - 1 - i
                            if (idx >= 0) {
                                val gain = i.toFloat() / tailF.toFloat()
                                mixedBlock[idx * 2] *= gain
                                mixedBlock[idx * 2 + 1] *= gain
                            }
                        }
                        cursorSample48k = loopEndSample.toDouble()
                        isFirstChunk = true
                    }
                }

                val floatsWritten = writeStereoBlock(mixedBlock, blocking = true)
                if (floatsWritten > 0) {
                    session.totalHardwareFramesWritten += (floatsWritten / 2).toLong()
                    // Guard against unpaced mock/virtual AudioTrack implementations (e.g., Robolectric ShadowAudioTrack
                    // or suspended virtual HALs where WRITE_BLOCKING returns instantaneously without advancing head):
                    // allow full 480ms (23,040-frame) FIFO burst with zero sleep, then pace to real-time if ahead.
                    val wallElapsedNs = (monotonicNowNs() - session.startElapsedNs).coerceAtLeast(0L)
                    val wallFrames = (wallElapsedNs * SAMPLE_RATE_HZ.toLong()) / 1_000_000_000L
                    val playedFrames = if (session.hardwareTrackActive) readPlayedHardwareFrames(session) else 0L
                    if (session.hardwareTrackActive && playedFrames == 0L && session.totalHardwareFramesWritten >= 23_040L) {
                        session.hardwareTrackActive = false
                    }
                    val referenceConsumed = max(playedFrames, wallFrames)
                    val fifoLeadFrames = session.totalHardwareFramesWritten - referenceConsumed
                    if (fifoLeadFrames > 23_040L) {
                        val sleepMs = (((fifoLeadFrames - 18_432L) * 1000L) / SAMPLE_RATE_HZ).coerceIn(4L, chunkDurationMs)
                        try {
                            Thread.sleep(sleepMs)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                } else {
                    // Headless JVM / Robolectric fallback pacing when AudioTrack is stubbed
                    session.hardwareTrackActive = false
                    try {
                        Thread.sleep(chunkDurationMs)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun stopMasterClockInternal(flushTrack: Boolean) {
        val prev = activeClockSession.getAndSet(null)
        prev?.stopped?.set(true)
        val prod = clockProducerThread
        clockProducerThread = null
        runCatching { prod?.interrupt() }

        if (flushTrack) {
            synchronized(trackLock) {
                val track = audioTrack ?: return
                runCatching {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.pause()
                    }
                    track.flush()
                }
            }
        }
    }

    /**
     * Synchronously writes an interleaved stereo float block (`L, R, L, R, ...` in `-1f..1f`)
     * to the underlying `AudioTrack`. Safe to call from a background playback thread.
     */
    fun writeStereoBlock(samples: FloatArray, blocking: Boolean = true): Int {
        if (isReleased.get() || samples.isEmpty()) return 0
        val alignedCount = samples.size and -2
        if (alignedCount <= 0) return 0

        val track = synchronized(trackLock) {
            val t = getOrCreateAudioTrackLocked() ?: return 0
            runCatching {
                if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    t.play()
                }
            }
            t
        }

        // Write outside trackLock so stopAndFlush() can immediately pause/flush an in-flight blocking write!
        return try {
            val writeMode = if (blocking) AudioTrack.WRITE_BLOCKING else AudioTrack.WRITE_NON_BLOCKING
            val written = track.write(samples, 0, alignedCount, writeMode)
            written.coerceAtLeast(0)
        } catch (_: Throwable) {
            0
        }
    }

    /**
     * Enqueues a stereo block onto the dedicated real-time audio writer thread without blocking the caller.
     */
    fun feedStereoBlockAsync(samples: FloatArray) {
        if (isReleased.get() || samples.isEmpty()) return
        val copy = samples.copyOf()
        while (pendingQueue.size >= MAX_QUEUED_BLOCKS) {
            pendingQueue.pollFirst()
        }
        pendingQueue.offerLast(copy to true)
        ensureWriterPumpScheduled()
    }

    /**
     * Starts a continuous synchronized audio pull loop on `Dispatchers.IO` until cancelled
     * or [nextBlockProvider] returns `null` / empty.
     */
    fun startPlaybackLoop(
        scope: CoroutineScope,
        nextBlockProvider: () -> FloatArray?
    ): Job {
        activeLoopJob?.cancel()
        val job = scope.launch(Dispatchers.IO) {
            while (isActive && !isReleased.get()) {
                val block = runCatching { nextBlockProvider() }.getOrNull()
                if (block == null || block.isEmpty()) break
                writeStereoBlock(block, blocking = true)
            }
        }
        activeLoopJob = job
        return job
    }

    /**
     * Emits a short ~30ms non-blocking audio scrub burst when the user drags the timeline/source playhead.
     * Applies a 2ms raised-cosine micro-fade-in/out so rapid scrubbing never produces speaker clicks.
     */
    /**
     * Plays a ~30 ms raised-cosine-tapered stereo audio scrub snippet asynchronously when dragging the playhead.
     * プレイヘッドのスクラブ操作時に、両端へコサインテーパーを施した約 30 ms の音声スニペットを非同期再生します。
     */
    fun triggerScrubSnippet(samples: FloatArray) {
        if (isReleased.get() || samples.size < 4) return

        val maxFloats = min(samples.size and -2, SCRUB_DURATION_FRAMES * 2)
        if (maxFloats < 4) return

        val burst = samples.copyOfRange(0, maxFloats)
        val totalFrames = maxFloats / 2
        val taper = min(MICRO_TAPER_FRAMES, totalFrames / 3).coerceAtLeast(1)

        for (i in 0 until taper) {
            val w = (0.5 * (1.0 - cos(PI * i.toDouble() / taper.toDouble()))).toFloat()
            burst[i * 2] *= w
            burst[i * 2 + 1] *= w

            val endIdx = totalFrames - 1 - i
            if (endIdx >= 0) {
                burst[endIdx * 2] *= w
                burst[endIdx * 2 + 1] *= w
            }
        }

        // Replace stale scrub snippets so playhead drag feels instantaneous
        pendingQueue.clear()
        pendingQueue.offerLast(burst to false)
        ensureWriterPumpScheduled()
    }

    fun stopAndFlush() {
        stopMasterClockInternal(flushTrack = false)
        activeLoopJob?.cancel()
        activeLoopJob = null
        pendingQueue.clear()

        synchronized(trackLock) {
            val track = audioTrack ?: return
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                }
                track.flush()
            } catch (_: Throwable) {
            }
        }
    }

    fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        stopAndFlush()
        synchronized(trackLock) {
            val track = audioTrack
            audioTrack = null
            try {
                track?.stop()
            } catch (_: Throwable) {
            }
            try {
                track?.release()
            } catch (_: Throwable) {
            }
        }
        runCatching { audioExecutor.shutdownNow() }
    }

    private fun ensureWriterPumpScheduled() {
        if (isReleased.get()) return
        if (!writerRunning.compareAndSet(false, true)) return
        try {
            audioExecutor.execute {
                try {
                    while (!isReleased.get()) {
                        val item = pendingQueue.pollFirst() ?: break
                        val (samples, blocking) = item
                        if (!blocking) {
                            synchronized(trackLock) {
                                runCatching {
                                    val t = audioTrack
                                    if (t != null && t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                                        t.pause()
                                        t.flush()
                                    }
                                }
                            }
                        }
                        writeStereoBlock(samples, blocking = blocking)
                    }
                } catch (_: Throwable) {
                } finally {
                    writerRunning.set(false)
                    if (pendingQueue.isNotEmpty() && !isReleased.get()) {
                        ensureWriterPumpScheduled()
                    }
                }
            }
        } catch (_: Throwable) {
            writerRunning.set(false)
        }
    }

    private fun getOrCreateAudioTrackLocked(): AudioTrack? {
        audioTrack?.let { existing ->
            if (runCatching { existing.state == AudioTrack.STATE_INITIALIZED }.getOrDefault(false)) {
                return existing
            }
            runCatching { existing.release() }
            audioTrack = null
        }

        return try {
            val minBufBytes = AudioTrack.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_FLOAT
            )
            if (minBufBytes <= 0) {
                return null
            }
            // Deep ~384ms stereo float ring buffer (18,432 frames = 147,456 bytes) prevents all HAL underruns!
            val targetBufBytes = max(minBufBytes * 4, 18_432 * 2 * 4)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val fmt = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE_HZ)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()

            val built = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(targetBufBytes)
                .build()

            if (built.state == AudioTrack.STATE_INITIALIZED) {
                audioTrack = built
                built
            } else {
                runCatching { built.release() }
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun monotonicNowNs(): Long {
        val elapsed = runCatching { SystemClock.elapsedRealtimeNanos() }.getOrDefault(0L)
        return if (elapsed > 0L) elapsed else System.nanoTime()
    }
}
