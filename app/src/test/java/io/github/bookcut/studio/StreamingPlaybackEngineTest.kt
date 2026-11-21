/**
 * BookCut Studio — Audio-Master-Clock Streaming Playback, Shuttle Stride & Multi-Core Frame Test File.
 *
 * 日本語:
 * BookCut Studio のオーディオマスタークロック連続再生・倍速シャトル・マルチコア映像合成テストファイル。
 */
package io.github.bookcut.studio

import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.AudioMeterSnapshot
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.audio.RealtimeAudioPlaybackEngine
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.viewer.computeAspectEvenDimensions
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Collections
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Real-time streaming playback and master-clock synchronization test suite verifying gapless 48 kHz
 * audio sample generation under UI stalls, accurate 2× forward shuttle stride and loop wrap-around,
 * phase-continuous direct WAV streaming across buffer boundaries, bit-exact multi-core Full HD color
 * grading & even-pixel viewport sizing, and playback immunity against unrelated UI state mutations.
 *
 * 日本語:
 * リアルタイム・ストリーミング再生およびオーディオマスタークロック同期の検証テストスイート。
 * UI 負荷時でも欠落のない 48 kHz 連続音声サンプル生成、2 倍速シャトル再生とループ境界処理、
 * ページ境界を跨ぐ WAV 直接ストリーミングの位相連続性、マルチコア Full HD カラー処理のビット完全一致と
 * 偶数解像度計算（`computeAspectEvenDimensions`）、および無関係な UI 更新で再生が途切れないことを検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamingPlaybackEngineTest {

    private data class MixCall(val startSample48k: Long, val frameCount: Int, val speedRatio: Double)

    @Test
    fun audioMasterClock_producesStrictlyContiguousSamplesWithoutGapsUnderUiStalls() {
        val engine = RealtimeAudioPlaybackEngine()
        val calls = Collections.synchronizedList(ArrayList<MixCall>())

        try {
            val sessionId = engine.startMasterClockPlayback(
                initialFrame = 0L,
                minFrame = 0L,
                maxFrame = 240L,
                loopStartFrame = 0L,
                loopEndFrame = 240L,
                loopEnabled = false,
                fps = 24.0,
                shuttleSpeed = 1.0f
            ) { startSample48k, frameCount, speedRatio ->
                calls.add(MixCall(startSample48k, frameCount, speedRatio))
                val stereo = FloatArray(frameCount * 2) { idx ->
                    val frame = startSample48k + (idx / 2)
                    (0.25 * sin(2.0 * PI * 440.0 * frame.toDouble() / 48_000.0)).toFloat()
                }
                stereo to AudioMeterSnapshot(masterLeftDb = -12f, masterRightDb = -12f)
            }

            assertTrue("Expected positive session ID", sessionId > 0L)

            // Simulate severe irregular UI/video main-thread stalls (95ms, 10ms, 130ms)
            Thread.sleep(95L)
            val snap1 = engine.queryMasterClock()
            assertNotNull(snap1)
            Thread.sleep(10L)
            val snap2 = engine.queryMasterClock()
            assertNotNull(snap2)
            Thread.sleep(130L)
            val snap3 = engine.queryMasterClock()
            assertNotNull(snap3)

            engine.stopAndFlush()

            val recorded = calls.toList()
            assertTrue("Expected at least 4 contiguous 32ms audio blocks, got ${recorded.size}", recorded.size >= 4)
            assertEquals("First block must anchor at sample 0", 0L, recorded.first().startSample48k)

            for (i in 1 until recorded.size) {
                val prev = recorded[i - 1]
                val cur = recorded[i]
                assertEquals(1.0, cur.speedRatio, 1e-6)
                val expectedStart = prev.startSample48k + prev.frameCount.toLong()
                assertEquals(
                    "Audio block $i skipped or overlapped samples! prev=${prev.startSample48k}+${prev.frameCount}, cur=${cur.startSample48k}",
                    expectedStart,
                    cur.startSample48k
                )
            }
        } finally {
            engine.release()
        }
    }

    @Test
    fun audioMasterClock_2xForwardShuttleAdvancesAt2xStrideAndLoopsCleanly() {
        val engine = RealtimeAudioPlaybackEngine()
        val calls = Collections.synchronizedList(ArrayList<MixCall>())

        try {
            // Loop from frame 0..3 at 24fps -> loopEndSample = 4 * 2000 = 8000 samples
            engine.startMasterClockPlayback(
                initialFrame = 0L,
                minFrame = 0L,
                maxFrame = 24L,
                loopStartFrame = 0L,
                loopEndFrame = 3L,
                loopEnabled = true,
                fps = 24.0,
                shuttleSpeed = 2.0f
            ) { startSample48k, frameCount, speedRatio ->
                calls.add(MixCall(startSample48k, frameCount, speedRatio))
                FloatArray(frameCount * 2) { 0.1f } to AudioMeterSnapshot()
            }

            Thread.sleep(180L)
            engine.stopAndFlush()

            val recorded = calls.toList()
            assertTrue("Expected multiple blocks at 2x shuttle, got ${recorded.size}", recorded.size >= 3)
            assertEquals(2.0, recorded[0].speedRatio, 1e-6)

            // Verify wrap back to loopStartSample (0L) occurred after reaching loopEndSample (8000L)
            val wrappedIndices = (1 until recorded.size).filter { recorded[it].startSample48k == 0L }
            assertTrue("Expected loop wrap back to sample 0L, calls=$recorded", wrappedIndices.isNotEmpty())
        } finally {
            engine.release()
        }
    }

    @Test
    fun wavDirectStreamingAndTimelineSpeedRatio_preservesContinuousSineWaveAcrossPageBoundaries() {
        val context = RuntimeEnvironment.getApplication()
        val tempDir = Files.createTempDirectory("resolve_stream_wav").toFile()
        try {
            val wavFile = File(tempDir, "tone_48k.wav")
            val totalFrames = 24_000 // 0.5 sec @ 48 kHz (crosses six 4096-frame page boundaries!)
            writeStereo16BitWav(wavFile, sampleRate = 48_000, frames = totalFrames, freqHz = 440.0)

            val item = MediaPoolItem(
                id = "wav_tone_1",
                name = wavFile.name,
                filePathOrUri = wavFile.absolutePath,
                type = MediaItemType.AUDIO,
                fps = 24.0,
                durationFrames = 12L,
                audioChannels = 2,
                audioSampleRate = 48_000
            )

            // Decode into 48kHz stereo PCM stream and verify zero-gap continuity across 4096-frame page boundary
            assertTrue(RealAudioDecoder.ensureDecodedBlocking(context, item))
            val lr = FloatArray(2)
            var prevSample = Float.NaN
            for (s in 4090..4105) {
                RealAudioDecoder.readStereoSample48k(context, item, s.toDouble(), lr)
                if (!prevSample.isNaN()) {
                    val stepDelta = abs(lr[0] - prevSample)
                    assertTrue(
                        "Unexpected waveform discontinuity ($stepDelta) across page boundary at sample $s",
                        stepDelta < 0.08f
                    )
                }
                prevSample = lr[0]
            }
            assertTrue("Expected non-silent decoded WAV amplitude", abs(prevSample) > 0.01f || abs(lr[1]) > 0.01f)

            // Verify TimelineAudioMixer speedRatio = 2.0 resamples cleanly without silence
            val project = ResolveProject(
                id = "p_audio",
                name = "Audio Test",
                mediaPool = listOf(item),
                timelines = listOf(
                    TimelineModel(
                        id = "tl_audio",
                        name = "TL 1",
                        tracks = listOf(TimelineTrack(id = "a1", name = "Audio 1", type = TrackType.AUDIO, index = 1)),
                        clips = listOf(
                            TimelineClip(
                                id = "c_a1",
                                mediaPoolItemId = item.id,
                                name = item.name,
                                trackType = TrackType.AUDIO,
                                trackIndex = 1,
                                recordStartFrame = 0L,
                                durationFrames = 12L,
                                sourceStartFrame = 0L,
                                sourceMaxFrames = 12L
                            )
                        )
                    )
                ),
                activeTimelineId = "tl_audio"
            )
            val (mixed2x, snap2x) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = context,
                project = project,
                timeline = project.activeTimeline!!,
                startSample48k = 0L,
                frameCount = 1536,
                fps = 24.0,
                speedRatio = 2.0
            )
            assertEquals(1536 * 2, mixed2x.size)
            assertTrue("Expected audible peak dB at 2x shuttle, got ${snap2x.masterLeftDb}", snap2x.masterLeftDb > -30f)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun multiCoreFullHdColorGradingAndHdViewportDimensions_areBitExactAndZeroCopySafe() {
        val context = RuntimeEnvironment.getApplication()

        // 1. Verify HD / Full-HD aspect dimensions (16:9 horizontal and 9:16 vertical)
        assertEquals(1280 to 720, computeAspectEvenDimensions(1920, 1080, 1280))
        assertEquals(1920 to 1080, computeAspectEvenDimensions(1920, 1080, 1920))
        assertEquals(720 to 1280, computeAspectEvenDimensions(1080, 1920, 1280))
        assertEquals(1080 to 1920, computeAspectEvenDimensions(1080, 1920, 1920))

        // 2. Verify multi-core Full-HD (1920x1080 = 2,073,600 px) matches single-thread (<96,000 px) bit-for-bit!
        val lutId = BuiltInLuts.catalog.keys.first()
        val complexNode = ColorNode(
            id = "node_01",
            nodeNumber = 1,
            temp = 350f,
            tint = -12f,
            contrast = 1.16f,
            liftR = 0.02f,
            gammaG = 0.05f,
            gainB = 1.08f,
            saturation = 58f,
            colorBoost = 15f,
            lutName = lutId,
            lutPathOrBuiltInId = lutId,
            colorSlice = ColorSliceSpec(
                center = 0.1f,
                red = ColorSliceVector(density = 0.15f, saturation = 0.12f, hueShift = 0.05f),
                skin = ColorSliceVector(density = 0.08f, saturation = 0.06f, hueShift = 0f)
            )
        )
        val graph = ColorNodeGraph(
            nodes = listOf(complexNode),
            connections = listOf(
                ColorGraphConnection("c1", "source", "node_01"),
                ColorGraphConnection("c2", "node_01", "output")
            ),
            selectedNodeId = "node_01"
        )

        val palette = IntArray(256) { idx ->
            val r = (idx * 37) and 0xFF
            val g = (idx * 73 + 40) and 0xFF
            val b = (255 - idx) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        // Single-threaded reference (256x1 = 256 pixels < PARALLEL_MIN_PIXELS)
        val singleOut = ColorGradingEngine.evaluateNodeGraph(
            sourcePixels = palette,
            width = 256,
            height = 1,
            graph = graph,
            customLuts = BuiltInLuts.catalog
        )

        // Multi-core Full-HD buffer (1920x1080 = 2,073,600 pixels >= PARALLEL_MIN_PIXELS)
        val fhdW = 1920
        val fhdH = 1080
        val fhdInput = IntArray(fhdW * fhdH) { i -> palette[i and 0xFF] }
        val fhdOut = ColorGradingEngine.evaluateNodeGraph(
            sourcePixels = fhdInput,
            width = fhdW,
            height = fhdH,
            graph = graph,
            customLuts = BuiltInLuts.catalog
        )

        for (k in 0 until 256) {
            assertEquals("Mismatch at sample $k on row 0", singleOut[k], fhdOut[k])
            val midIdx = (540 * fhdW) + k
            assertEquals("Mismatch at mid-frame index $midIdx", singleOut[k], fhdOut[midIdx])
            val tailIdx = (1079 * fhdW) + k
            assertEquals("Mismatch at bottom-row index $tailIdx", singleOut[tailIdx and 0xFF], fhdOut[tailIdx])
        }

        // 3. Verify PLAYBACK_STREAM + TimelineFrameCompositor zero-copy V1 rendering at 1280x720 HD
        val starter = ResolveDemoFactory.createStarterProject()
        val hdTimelinePixels = TimelineFrameCompositor.renderTimelinePixels(
            context = context,
            project = starter,
            timeline = starter.activeTimeline,
            frameIndex = 12L,
            width = 1280,
            height = 720,
            precision = DecodePrecision.PLAYBACK_STREAM
        )
        assertEquals(1280 * 720, hdTimelinePixels.size)
        assertTrue("Expected non-black HD timeline frame", hdTimelinePixels.any { (it and 0x00FFFFFF) != 0 })
    }

    @Test
    fun viewModelMasterClock_unrelatedUiUpdatesDoNotInterruptActivePlaybackSession() {
        val tempRoot = Files.createTempDirectory("resolve_vm_pb").toFile()
        val vm = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
        try {
            vm.bindApplicationContext(RuntimeEnvironment.getApplication())
            assertFalse(vm.uiState.value.isPlaying)

            vm.togglePlayPause()
            assertTrue(vm.uiState.value.isPlaying)
            assertEquals(1f, vm.uiState.value.shuttleSpeed, 1e-5f)

            // Unrelated UI state changes (inspector tab, selection) MUST NOT stop or reset playback!
            vm.updateUi { it.copy(editInspectorTab = "Audio") }
            assertTrue(vm.uiState.value.isPlaying)

            // Seek while playing re-anchors cleanly without stopping
            vm.seekTimelineFrame(24L)
            assertTrue(vm.uiState.value.isPlaying)
            assertEquals(24L, vm.uiState.value.activeProject.activeTimeline?.playheadFrame)

            // L shuttle steps 1x -> 2x
            vm.shuttleForwardL()
            assertEquals(2f, vm.uiState.value.shuttleSpeed, 1e-5f)

            vm.shuttleStopK()
            assertFalse(vm.uiState.value.isPlaying)
            assertEquals(0f, vm.uiState.value.shuttleSpeed, 1e-5f)
        } finally {
            vm.shuttleStopK()
            RealMediaDecoder.releaseAll()
            tempRoot.deleteRecursively()
        }
    }

    private fun writeStereo16BitWav(file: File, sampleRate: Int, frames: Int, freqHz: Double) {
        val channels = 2
        val pcmBytes = frames * channels * 2
        FileOutputStream(file).use { fos ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(pcmBytes + 36)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1.toShort())
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(sampleRate * channels * 2)
                putShort((channels * 2).toShort())
                putShort(16.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(pcmBytes)
            }.array()
            fos.write(header)

            val buf = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                val s = (sin(2.0 * PI * freqHz * i.toDouble() / sampleRate.toDouble()) * 16_000.0).toInt().toShort()
                buf.putShort(s)
                buf.putShort(s)
            }
            fos.write(buf.array())
        }
    }
}
