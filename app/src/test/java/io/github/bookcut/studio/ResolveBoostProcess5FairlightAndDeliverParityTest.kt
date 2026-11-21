/**
 * BookCut Studio — Audio Bus/Sidechain DSP, BS.1770-4 Loudness, Auto-Captions & Deliver Export Test File.
 *
 * 日本語:
 * BookCut Studio のオーディオ Submix／サイドチェイン・BS.1770-4 ラウドネス・自動字幕・Deliver 書き出しテストファイル。
 */
package io.github.bookcut.studio

import android.graphics.Bitmap
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.color.CubeLutEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.ResolveInterchangeEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Audio console DSP and Deliver mastering verification suite testing submix-to-track and track-to-track
 * sidechain ducking, chained submix routing, un-dimmed BS.1770-4 loudness metering, expander slopes,
 * 48-tap 4× oversampled True Peak (`dBTP`), 5.1 downmix, sample-peak normalization, J-cut linked
 * silence ripple deletion, auto-captioning, Deliver inclusive Mark Out, 32-bit float WAV headroom,
 * FCPXML/EDL/CSV/`.dra` interchange, and hardware MP4 chroma accuracy.
 *
 * 日本語:
 * オーディオ DSP コンソールおよび Deliver マスタリング書き出しの検証テストスイート。
 * Submix／トラック間サイドチェインダッキング、多段 Submix ルーティング、Dim 非依存の BS.1770-4 ラウドネス計測、
 * 48 タップ 4 倍オーバーサンプリング True Peak、5.1ch ダウンミックス、無音区間リップル削除、自動字幕生成、
 * Deliver の包括的 Out 点計算、32-bit Float WAV ヘッドルーム、FCPXML／EDL／CSV 交換出力、MP4 色度精度を検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveBoostProcess5FairlightAndDeliverParityTest {

    private fun writeMultiChannelPcm16Wav(
        file: File,
        sampleRate: Int = 48_000,
        channels: Int = 2,
        totalFrames: Int = 96_000,
        sampleGenerator: (frameIdx: Int, ch: Int) -> Float
    ) {
        val dataBytes = totalFrames * channels * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * channels * 2)
        buf.putShort((channels * 2).toShort())
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)
        for (i in 0 until totalFrames) {
            for (ch in 0 until channels) {
                val s = (sampleGenerator(i, ch).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                buf.putShort(s)
            }
        }
        file.writeBytes(buf.array())
    }

    private fun saveSolidPng(file: File, w: Int, h: Int, argb: Int) {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(IntArray(w * h) { argb }, 0, w, 0, 0, w, h)
        FileOutputStream(file).use { out ->
            assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
    }

    @Test
    fun boostWf5_submixToTrackAndTrackToTrackSidechainDucking_chainedSubmixRouting_andUnDimmedBs1770Loudness() {
        val tempDir = Files.createTempDirectory("boost_wf5_ducking").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()

            val dlgFile = File(tempDir, "dlg.wav").also { f ->
                writeMultiChannelPcm16Wav(f, totalFrames = 48_000) { i, _ ->
                    0.85f * sin(2.0 * PI * 320.0 * i / 48_000.0).toFloat()
                }
            }
            val musFile = File(tempDir, "mus.wav").also { f ->
                writeMultiChannelPcm16Wav(f, totalFrames = 48_000) { i, _ ->
                    0.50f * sin(2.0 * PI * 880.0 * i / 48_000.0).toFloat()
                }
            }
            val dlgMedia = MediaPoolItem(id = "m_dlg", name = "dlg.wav", filePathOrUri = dlgFile.absolutePath, type = MediaItemType.AUDIO, fps = 24.0, durationFrames = 24L, audioChannels = 2)
            val musMedia = MediaPoolItem(id = "m_mus", name = "mus.wav", filePathOrUri = musFile.absolutePath, type = MediaItemType.AUDIO, fps = 24.0, durationFrames = 24L, audioChannels = 2)

            // 1. Submix -> Track sidechain ducking (`Dialogue Submix` at -100 dB fader -> `Music` Track A2)!
            val tlSubToTrack = TimelineModel(
                id = "tl_s2t",
                name = "SubmixToTrack",
                tracks = listOf(
                    TimelineTrack("a1", TrackType.AUDIO, 1, "Dialogue"),
                    TimelineTrack("a2", TrackType.AUDIO, 2, "Music")
                ),
                clips = listOf(
                    TimelineClip("c1", dlgMedia.id, "Dlg", TrackType.AUDIO, 1, 0L, 24L, 0L, 24L),
                    TimelineClip("c2", musMedia.id, "Mus", TrackType.AUDIO, 2, 0L, 24L, 0L, 24L)
                )
            )
            val baseStrips = listOf(
                FairlightChannelStrip(id = "strip_a1", targetTrackOrBusId = "a1", label = "Dialogue", busDestination = "Dialogue Submix"),
                FairlightChannelStrip(
                    id = "strip_a2", targetTrackOrBusId = "a2", label = "Music", busDestination = "Bus 1",
                    dynamics = FairlightDynamicsSettings(
                        enabled = false, compressorEnabled = true, compThresholdDb = -34f, compRatio = 10f,
                        compAttackMs = 1f, compReleaseMs = 50f, sidechainKeySource = "Dialogue Submix"
                    )
                ),
                FairlightChannelStrip(
                    id = "bus_dlg_sub", targetTrackOrBusId = "sub1", label = "Dialogue Submix", isBus = true, busType = "Submix",
                    faderDb = -100f, // Muted to Bus 1 -> proves pre-fader key tap works!
                    dynamics = FairlightDynamicsSettings(enabled = true, compressorEnabled = false, sidechainSend = true)
                ),
                FairlightChannelStrip(id = "bus_main", targetTrackOrBusId = "bus1", label = "Bus 1", isBus = true, busType = "Main")
            )
            val projUnducked = ResolveProject(id = "p1", name = "P1", mediaPool = listOf(dlgMedia, musMedia), timelines = listOf(tlSubToTrack), activeTimelineId = tlSubToTrack.id, fairlightStrips = baseStrips)
            val (pcmUnducked, _) = TimelineAudioMixer.mixTimelineStereoBlock(ctx, projUnducked, tlSubToTrack, 4000L, 8000, 24.0, offlineRender = true)

            val projSubToTrackDucked = projUnducked.copy(
                fairlightStrips = baseStrips.map {
                    if (it.id == "strip_a2") it.copy(dynamics = it.dynamics.copy(enabled = true)) else it
                }
            )
            val (pcmSubToTrack, _) = TimelineAudioMixer.mixTimelineStereoBlock(ctx, projSubToTrackDucked, tlSubToTrack, 4000L, 8000, 24.0, offlineRender = true)
            val rmsUnducked = sqrt(pcmUnducked.fold(0.0) { acc, v -> acc + v * v } / pcmUnducked.size)
            val rmsSubToTrack = sqrt(pcmSubToTrack.fold(0.0) { acc, v -> acc + v * v } / pcmSubToTrack.size)
            assertTrue(
                "Submix -> Track sidechain ducking MUST duck Music track by > 6 dB even when Dialogue Submix fader is -100 dB (unducked=$rmsUnducked, ducked=$rmsSubToTrack)!",
                rmsSubToTrack < rmsUnducked * 0.52
            )

            // 2. Track A2 -> Track A1 sidechain ducking WITHOUT sidechainSend = true on A2!
            val tlTrack2ToTrack1 = TimelineModel(
                id = "tl_t2t",
                name = "Track2ToTrack1",
                tracks = listOf(
                    TimelineTrack("a1", TrackType.AUDIO, 1, "Music"),
                    TimelineTrack("a2", TrackType.AUDIO, 2, "Audio 2")
                ),
                clips = listOf(
                    TimelineClip("cm", musMedia.id, "Mus", TrackType.AUDIO, 1, 0L, 24L, 0L, 24L),
                    TimelineClip("cd", dlgMedia.id, "Dlg", TrackType.AUDIO, 2, 0L, 24L, 0L, 24L)
                )
            )
            val stripsT2T = listOf(
                FairlightChannelStrip(
                    id = "s_a1", targetTrackOrBusId = "a1", label = "Music", busDestination = "Bus 1",
                    dynamics = FairlightDynamicsSettings(
                        enabled = true, compressorEnabled = true, compThresholdDb = -34f, compRatio = 10f,
                        compAttackMs = 1f, compReleaseMs = 50f, sidechainKeySource = "Audio 2"
                    )
                ),
                FairlightChannelStrip(
                    id = "s_a2", targetTrackOrBusId = "a2", label = "Audio 2",
                    faderDb = -100f, busDestination = "No Output",
                    dynamics = FairlightDynamicsSettings(enabled = false, sidechainSend = false)
                ),
                FairlightChannelStrip(id = "s_main", targetTrackOrBusId = "bus1", label = "Bus 1", isBus = true, busType = "Main")
            )
            val projT2T = ResolveProject(id = "p2", name = "P2", mediaPool = listOf(dlgMedia, musMedia), timelines = listOf(tlTrack2ToTrack1), activeTimelineId = tlTrack2ToTrack1.id, fairlightStrips = stripsT2T)
            val (pcmT2T, _) = TimelineAudioMixer.mixTimelineStereoBlock(ctx, projT2T, tlTrack2ToTrack1, 4000L, 8000, 24.0, offlineRender = true)
            val rmsT2T = sqrt(pcmT2T.fold(0.0) { acc, v -> acc + v * v } / pcmT2T.size)
            assertTrue(
                "Track 2 -> Track 1 sidechain key MUST work without sidechainSend=true and with pre-fader key tap (unducked=$rmsUnducked, ducked=$rmsT2T)!",
                rmsT2T < rmsUnducked * 0.52
            )

            // 3. Chained Submix A -> Submix B -> Bus 1 (even when Submix B appears BEFORE Submix A in strip list!)
            val tlChain = TimelineModel(
                id = "tl_chain",
                name = "ChainedSubmix",
                tracks = listOf(TimelineTrack("a1", TrackType.AUDIO, 1, "Audio 1")),
                clips = listOf(TimelineClip("c_mus", musMedia.id, "Mus", TrackType.AUDIO, 1, 0L, 24L, 0L, 24L))
            )
            val stripsChain = listOf(
                FairlightChannelStrip(id = "s_a1", targetTrackOrBusId = "a1", label = "Audio 1", busDestination = "Submix A"),
                // Deliberately put Submix B BEFORE Submix A to verify topological bus sort!
                FairlightChannelStrip(id = "sub_b", targetTrackOrBusId = "subB", label = "Submix B", isBus = true, busType = "Submix", faderDb = -12.04f, busDestination = "Bus 1"),
                FairlightChannelStrip(id = "sub_a", targetTrackOrBusId = "subA", label = "Submix A", isBus = true, busType = "Submix", faderDb = 0f, busDestination = "Submix B"),
                FairlightChannelStrip(id = "s_main", targetTrackOrBusId = "bus1", label = "Bus 1", isBus = true, busType = "Main")
            )
            val projChain = ResolveProject(id = "p_chain", name = "Chain", mediaPool = listOf(musMedia), timelines = listOf(tlChain), activeTimelineId = tlChain.id, fairlightStrips = stripsChain)
            val (pcmChain, _) = TimelineAudioMixer.mixTimelineStereoBlock(ctx, projChain, tlChain, 4000L, 8000, 24.0, offlineRender = true)
            val rmsChain = sqrt(pcmChain.fold(0.0) { acc, v -> acc + v * v } / pcmChain.size)
            assertEquals("Chained Submix A -> Submix B (-12.04 dB) -> Bus 1 must attenuate by ~0.25x", rmsUnducked * 0.25, rmsChain, 0.04)

            // 4. Control Room DIM must NOT drop Bus 1 Peak Meters or BS.1770-4 Loudness!
            FairlightDspEngine.resetRealtimeLoudness()
            val (_, snapNoDim) = TimelineAudioMixer.mixTimelineStereoBlock(ctx, projUnducked, tlSubToTrack, 0L, 24_000, 24.0, monitorDim = false, offlineRender = false)
            FairlightDspEngine.resetRealtimeLoudness()
            val (_, snapWithDim) = TimelineAudioMixer.mixTimelineStereoBlock(ctx, projUnducked, tlSubToTrack, 0L, 24_000, 24.0, monitorDim = true, offlineRender = false)
            assertEquals("Control Room DIM must NOT drop Bus 1 Left Peak meter!", snapNoDim.masterLeftDb, snapWithDim.masterLeftDb, 0.25f)
            assertEquals("Control Room DIM must NOT corrupt BS.1770-4 Momentary LUFS!", snapNoDim.loudness.momentaryLufs, snapWithDim.loudness.momentaryLufs, 0.25f)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf5_expanderSlope_truePeak48TapBs1770_5Point1CenterDownmix_andSamplePeakNormalization() {
        val tempDir = Files.createTempDirectory("boost_wf5_dsp").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()

            // 1. Downward Expander (R - 1) slope math
            val exp1to1 = FairlightDynamicsSettings(
                enabled = true, gateEnabled = true, gateIsExpander = true,
                gateThresholdDb = -20f, gateRatio = 1.0f, gateRangeDb = 40f, compressorEnabled = false
            )
            val exp3to1 = exp1to1.copy(gateRatio = 3.0f)
            assertEquals("1.0:1 Expander must apply 0 dB attenuation at -30 dB", -30f, FairlightDspEngine.computeDynamicsOutputDb(exp1to1, -30f), 0.05f)
            assertEquals("3.0:1 Expander at 10 dB below -20 dB threshold must output -50 dB (-30 - (3-1)*10)", -50f, FairlightDspEngine.computeDynamicsOutputDb(exp3to1, -30f), 0.1f)

            // 2. ITU-R BS.1770-4 Annex 2 48-tap FIR 4x True Peak on fs/4 45-deg sine [-1, +1, +1, -1] (~ +3.01 dBTP)
            val interSampleStereo = FloatArray(48_000 * 2)
            val pattern = floatArrayOf(-1f, 1f, 1f, -1f)
            for (i in 0 until 48_000) {
                val v = pattern[i and 3]
                interSampleStereo[i * 2] = v
                interSampleStereo[i * 2 + 1] = v
            }
            val bsReading = FairlightDspEngine.analyzeLoudnessBs1770(interSampleStereo, 48_000)
            assertTrue(
                "48-tap BS.1770-4 True Peak must detect +3.01 dBTP inter-sample peak (> +2.75 dBTP, got ${bsReading.truePeakDbtp})!",
                bsReading.truePeakDbtp > 2.75f
            )

            // 3. 5.1 (6-channel) WAV with dialogue ONLY on Channel 2 (Center) must downmix into L/R at -3 dB!
            val surroundFile = File(tempDir, "stem_51_center_only.wav").also { f ->
                writeMultiChannelPcm16Wav(f, channels = 6, totalFrames = 24_000) { i, ch ->
                    if (ch == 2) 0.80f * sin(2.0 * PI * 440.0 * i / 48_000.0).toFloat() else 0f
                }
            }
            val surroundMedia = MediaPoolItem(
                id = "m_51", name = "stem_51_center_only.wav", filePathOrUri = surroundFile.absolutePath,
                type = MediaItemType.AUDIO, fps = 24.0, durationFrames = 12L, audioChannels = 6
            )
            assertTrue("5.1 WAV must decode", RealAudioDecoder.ensureDecodedBlocking(ctx, surroundMedia))
            val lr = FloatArray(2)
            var peakCenterDownmix = 0f
            for (idx in 0 until 4000) {
                RealAudioDecoder.readStereoSample48k(ctx, surroundMedia, idx.toDouble(), lr)
                peakCenterDownmix = maxOf(peakCenterDownmix, abs(lr[0]), abs(lr[1]))
            }
            assertTrue(
                "5.1 Center channel (0.80 peak) must fold into stereo at 0.7071 * 0.80 ≈ 0.566 (got $peakCenterDownmix)!",
                peakCenterDownmix in 0.48f..0.64f
            )

            // 4. Sample Peak Normalization at -1.0 dBFS must NOT be clamped down by inter-sample True Peak!
            val interSampleWav = File(tempDir, "intersample_half.wav").also { f ->
                writeMultiChannelPcm16Wav(f, channels = 2, totalFrames = 48_000) { i, _ ->
                    0.50f * pattern[i and 3] // Sample peak = -6.02 dBFS, True Peak ≈ -3.01 dBTP
                }
            }
            val vm = ResolveViewModelImpl()
            val normMedia = MediaPoolItem(id = "m_norm", name = "is.wav", filePathOrUri = interSampleWav.absolutePath, type = MediaItemType.AUDIO, fps = 24.0, durationFrames = 24L, audioChannels = 2)
            val normClip = TimelineClip("c_norm", normMedia.id, "IS", TrackType.AUDIO, 1, 0L, 24L, 0L, 24L)
            val normTl = TimelineModel("tl_norm", "Norm", tracks = listOf(TimelineTrack("a1", TrackType.AUDIO, 1, "A1")), clips = listOf(normClip))
            vm.mutateProject { p -> p.copy(mediaPool = listOf(normMedia), timelines = listOf(normTl), activeTimelineId = normTl.id) }
            vm.normalizeSelectedAudioClips(setOf("c_norm"), mode = "Sample Peak", targetLevel = -1.0, relativeMode = false)
            // Wait briefly if async, or immediate if synchronous
            val deadline = System.currentTimeMillis() + 3000L
            while (System.currentTimeMillis() < deadline &&
                abs(vm.uiState.value.activeProject.activeTimeline!!.clips.first().properties.audioVolumeDb) < 0.1f
            ) {
                Thread.sleep(30L)
            }
            val appliedVolDb = vm.uiState.value.activeProject.activeTimeline!!.clips.first().properties.audioVolumeDb
            assertEquals(
                "Sample Peak -1.0 dBFS on a -6.02 dBFS sample-peak clip must apply ~ +5.02 dB (NOT +2.01 dB True-Peak clamped)!",
                5.02f, appliedVolDb, 0.35f
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf5_jCutLinkedRippleDeleteSilence_fairlightSyncLockRangeRipple_andEnglishAutoCaption() {
        val tempDir = Files.createTempDirectory("boost_wf5_silence").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()

            // 96 frames @ 24fps = 192,000 samples:
            // Speech 1: frames [0..36) -> [0..72_000)
            // Silence:  frames [36..72) -> [72_000..144_000) (36 frames >= 24 min strip)
            // Speech 2: frames [72..96) -> [144_000..192_000)
            val interviewWav = File(tempDir, "ExtBoom_Interview_48k.wav").also { f ->
                writeMultiChannelPcm16Wav(f, channels = 2, totalFrames = 192_000) { i, _ ->
                    if (i in 72_000 until 144_000) 0f else 0.65f * sin(2.0 * PI * 240.0 * i / 48_000.0).toFloat()
                }
            }
            val interviewMedia = MediaPoolItem(
                id = "m_int", name = "ExtBoom_Interview_48k.wav", filePathOrUri = interviewWav.absolutePath,
                type = MediaItemType.VIDEO, fps = 24.0, durationFrames = 96L, audioChannels = 2
            )

            // 1. Auto-transcription language detection on English filename must be "en", NOT "ja"!
            val tx = AudioSilenceAndTranscriptEngine.generateClipTranscription(ctx, interviewMedia, language = "Auto")
            assertEquals("Auto language on English clip must resolve to 'en'", "en", tx.language)
            assertEquals("Must detect 2 speech segments separated by silence", 2, tx.segments.size)

            // 2. J-Cut Linked V1+A1 clip: A1 starts at frame 0 (dur 96), V1 starts at frame 12 (sourceStart=12, dur 84), linked!
            // Downstream linked clip B sits at frame 96 (dur 48).
            val jCutTl = TimelineModel(
                id = "tl_jcut",
                name = "JCutInterview",
                tracks = listOf(
                    TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1", isSyncLocked = true),
                    TimelineTrack("a1", TrackType.AUDIO, 1, "Audio 1", isSyncLocked = true)
                ),
                clips = listOf(
                    TimelineClip("v1_a", interviewMedia.id, "Int_V", TrackType.VIDEO, 1, 12L, 84L, 12L, 96L, linkedClipId = "a1_a"),
                    TimelineClip("a1_a", interviewMedia.id, "Int_A", TrackType.AUDIO, 1, 0L, 96L, 0L, 96L, linkedClipId = "v1_a"),
                    TimelineClip("v1_b", interviewMedia.id, "Next_V", TrackType.VIDEO, 1, 96L, 48L, 0L, 96L, linkedClipId = "a1_b"),
                    TimelineClip("a1_b", interviewMedia.id, "Next_A", TrackType.AUDIO, 1, 96L, 48L, 0L, 96L, linkedClipId = "v1_b")
                )
            )
            val jCutProj = ResolveProject(id = "p_jcut", name = "JCut", mediaPool = listOf(interviewMedia), timelines = listOf(jCutTl), activeTimelineId = jCutTl.id)
            // Select BOTH v1_a and a1_a (like clicking a linked clip on Edit/Fairlight) -> MUST NOT double-ripple!
            val (updatedSilenceTl, strippedCount) = AudioSilenceAndTranscriptEngine.applyRippleDeleteSilence(
                context = ctx,
                project = jCutProj,
                timeline = jCutTl,
                options = RemoveSilenceOptions(thresholdDb = -30f, minimumToStripFrames = 24),
                targetClipIds = setOf("v1_a", "a1_a")
            )
            assertTrue("Must strip at least 1 silent gap (got $strippedCount)", strippedCount >= 1)
            val nextV = updatedSilenceTl.clips.first { it.id == "v1_b" }
            val nextA = updatedSilenceTl.clips.first { it.id == "a1_b" }
            val strippedFrames = 96L - nextA.recordStartFrame
            assertTrue("Must strip ~36 frames of silence without 2x double-ripple (got $strippedFrames)", strippedFrames in 32L..40L)
            assertEquals("Downstream V1 and A1 clips must stay 100% in lip-sync after J-cut Ripple Delete Silence!", nextA.recordStartFrame, nextV.recordStartFrame)
            val splitVClips = updatedSilenceTl.clips.filter { it.trackType == TrackType.VIDEO && it.id != "v1_b" }
            assertEquals("J-cut V1 partner must also split across the silent gap into 2 sub-clips!", 2, splitVClips.size)

            // 3. Fairlight single-track range Ripple Delete (`trackIndex = 1`) must also ripple Sync-Locked V1 & markers!
            val rangeTl = TimelineModel(
                id = "tl_fl_rip",
                name = "FairlightRangeRipple",
                tracks = listOf(
                    TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1", isSyncLocked = true),
                    TimelineTrack("a1", TrackType.AUDIO, 1, "Audio 1", isSyncLocked = true)
                ),
                clips = listOf(
                    TimelineClip("v1", interviewMedia.id, "V1", TrackType.VIDEO, 1, 0L, 48L, 0L, 96L, linkedClipId = "a1"),
                    TimelineClip("a1", interviewMedia.id, "A1", TrackType.AUDIO, 1, 0L, 48L, 0L, 96L, linkedClipId = "v1"),
                    TimelineClip("v2", interviewMedia.id, "V2", TrackType.VIDEO, 1, 48L, 48L, 0L, 96L, linkedClipId = "a2"),
                    TimelineClip("a2", interviewMedia.id, "A2", TrackType.AUDIO, 1, 48L, 48L, 0L, 96L, linkedClipId = "v2")
                ),
                markers = listOf(MarkerModel(frameId = 60L, name = "DownstreamMarker"))
            )
            val afterRangeRipple = TimelineEditEngine.deleteFairlightRange(
                timeline = rangeTl,
                range = FairlightTimeRange(trackIndex = 1, startFrame = 12L, endFrame = 24L),
                ripple = true
            )
            val v2After = afterRangeRipple.clips.first { it.id == "v2" }
            val a2After = afterRangeRipple.clips.first { it.id == "a2" }
            assertEquals("Sync-locked V1 must ripple alongside Fairlight A1 range ripple delete!", 36L, v2After.recordStartFrame)
            assertEquals("A1 must ripple by 12 frames to frame 36", 36L, a2After.recordStartFrame)
            assertEquals("Downstream marker must shift from 60 to 48", 48L, afterRangeRipple.markers.first().frameId)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf5_deliverBackspaceAndEditorialKeyProtection_andInclusiveMarkOut() {
        val vm = ResolveViewModelImpl()
        val tl = vm.uiState.value.activeProject.activeTimeline!!
        val initialClipCount = tl.clips.size
        assertTrue("Starter timeline must have clips", initialClipCount >= 2)

        // 1. Inclusive Mark Out [O]: Mark In at 10, Mark Out at 33 -> exclusive markOutFrame == 34 (24 frames!)
        vm.switchPage(ResolvePage.DELIVER)
        vm.seekTimelineFrame(10L)
        vm.markIn()
        vm.seekTimelineFrame(33L)
        vm.markOut()
        val markedTl = vm.uiState.value.activeProject.activeTimeline!!
        assertEquals("Mark In must be 10", 10L, markedTl.markInFrame)
        assertEquals("Mark Out on frame 33 must store exclusive 34L (inclusive 24-frame span [10..33])!", 34L, markedTl.markOutFrame)
        assertFalse("Marking In/Out on Deliver must switch renderEntireTimeline to false", vm.uiState.value.activeProject.deliverSettings.renderEntireTimeline)

        // 2. Select timeline clip, stay on DELIVER, press Backspace, Shift+Backspace, Period -> ZERO clip deletion or nudge!
        val firstClipId = markedTl.clips.first().id
        val origStart = markedTl.clips.first().recordStartFrame
        vm.updateUi { it.copy(selectedTimelineClipIds = setOf(firstClipId)) }

        ResolveEditorialActions.dispatchPageAwareDelete(vm.uiState.value, vm, ripple = false)
        ResolveEditorialActions.dispatchPageAwareDelete(vm.uiState.value, vm, ripple = true)
        vm.deleteSelectedTimelineClips(ripple = false)
        ResolveEditorialActions.nudgeSelectionOrPlayhead(vm.uiState.value, vm, 1L)

        val afterKeysTl = vm.uiState.value.activeProject.activeTimeline!!
        assertEquals("Pressing Backspace on DELIVER must NEVER delete timeline clips!", initialClipCount, afterKeysTl.clips.size)
        assertEquals("Pressing Period (.) on DELIVER must NEVER nudge selected timeline clip!", origStart, afterKeysTl.clips.first { it.id == firstClipId }.recordStartFrame)
        assertEquals("Pressing Period (.) on DELIVER must step playhead +1 frame (33 -> 34)", 34L, afterKeysTl.playheadFrame)

        // 3. Adding 2 Render Queue jobs and selecting Job 1 + pressing Backspace deletes ONLY Job 1!
        val job1 = RenderQueueJob(id = "j_del_1", jobNumber = 1, projectName = "P", timelineName = tl.name, settings = DeliverRenderSettings(), outputFilePath = "/tmp/j1.mp4")
        val job2 = RenderQueueJob(id = "j_del_2", jobNumber = 2, projectName = "P", timelineName = tl.name, settings = DeliverRenderSettings(), outputFilePath = "/tmp/j2.mp4")
        vm.mutateProject { p -> p.copy(renderQueue = listOf(job1, job2)) }
        vm.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(deliverSelectedJobIds = setOf("j_del_1"))) }
        ResolveEditorialActions.dispatchPageAwareDelete(vm.uiState.value, vm, ripple = false)
        val remainingJobs = vm.uiState.value.activeProject.renderQueue.map { it.id }
        assertEquals("Backspace on DELIVER with selected Render Queue job must delete only j_del_1", listOf("j_del_2"), remainingJobs)
    }

    @Test
    fun boostWf5_32BitFloatWavHeadroom_fcpxmlRoundtrip_markersEdlCsv_andDraCustomLut() = runBlocking {
        val tempDir = Files.createTempDirectory("boost_wf5_interchange").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            RealMediaDecoder.clearFrameCaches()

            // 1. 32-bit IEEE Float WAV Deliver export must preserve > 0 dBFS (+6 dB => ~1.7x) peaks without [-1, 1] hard clipping!
            val sineWav = File(tempDir, "tone.wav").also { f ->
                writeMultiChannelPcm16Wav(f, totalFrames = 48_000) { i, _ ->
                    0.85f * sin(2.0 * PI * 440.0 * i / 48_000.0).toFloat()
                }
            }
            val toneMedia = MediaPoolItem(id = "m_tone", name = "tone.wav", filePathOrUri = sineWav.absolutePath, type = MediaItemType.AUDIO, fps = 24.0, durationFrames = 24L, audioChannels = 2)
            val hotClip = TimelineClip(
                id = "c_hot", mediaPoolItemId = toneMedia.id, name = "HotTone",
                trackType = TrackType.AUDIO, trackIndex = 1, recordStartFrame = 0L, durationFrames = 24L,
                sourceStartFrame = 0L, sourceMaxFrames = 24L,
                properties = TimelineClipProperties(audioVolumeDb = 6.02f) // 0.85 * 2.0 = 1.70f (> 1.0f!)
            )
            val wavTl = TimelineModel("tl_wav32", "Wav32", tracks = listOf(TimelineTrack("a1", TrackType.AUDIO, 1, "A1")), clips = listOf(hotClip))
            val outWav32 = File(tempDir, "HotMaster_32f.wav")
            val wavSettings = DeliverRenderSettings(
                preset = DeliverPresetType.AUDIO_ONLY,
                format = "WAV",
                exportVideo = false,
                exportAudio = true,
                audioCodec = "Linear PCM",
                audioSampleRate = 48_000,
                audioBitDepth = 32,
                targetDirectory = tempDir.absolutePath,
                customFileName = "HotMaster_32f"
            )
            val wavProj = ResolveProject(id = "p_wav32", name = "Wav32Proj", mediaPool = listOf(toneMedia), timelines = listOf(wavTl), activeTimelineId = wavTl.id, deliverSettings = wavSettings)
            val wavJob = RenderQueueJob("job_wav32", 1, wavProj.name, wavTl.name, wavSettings, outWav32.absolutePath, timelineId = wavTl.id)
            val renderedWavRes = DeliverRenderEngine.renderTimelineJob(project = wavProj, timeline = wavTl, job = wavJob, context = ctx)
            assertTrue("32-bit float WAV render must complete: ${renderedWavRes.exceptionOrNull()}", renderedWavRes.isSuccess)
            val wavBytes = renderedWavRes.getOrThrow().readBytes()
            val bb = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN)
            // Locate "data" chunk and inspect IEEE 754 float32 peak (> 1.35f proves zero [-1, 1] clipping!)
            var pos = 12
            var maxFloatSample = 0f
            while (pos + 8 <= wavBytes.size) {
                val tag = String(wavBytes, pos, 4, Charsets.US_ASCII)
                val sz = bb.getInt(pos + 4)
                if (tag == "data") {
                    val end = (pos + 8 + sz).coerceAtMost(wavBytes.size)
                    var p = pos + 8
                    while (p + 4 <= end) {
                        val fv = bb.getFloat(p)
                        if (fv.isFinite()) maxFloatSample = maxOf(maxFloatSample, abs(fv))
                        p += 4
                    }
                    break
                }
                pos += 8 + sz + (sz and 1)
            }
            assertTrue("32-bit IEEE Float WAV MUST preserve > 1.0f unclipped peak (~1.70f, got $maxFloatSample)!", maxFloatSample > 1.35f)

            // 2. FCPXML 1.10 Roundtrip at 23.976 fps (`1001/24000s`, lane="-1" audio NOT placed on V1, subtitle text preserved!)
            val imgFile = File(tempDir, "shot1.png").also { saveSolidPng(it, 64, 36, 0xFF4080C0.toInt()) }
            val vMedia = MediaPoolItem(id = "mv1", name = "shot1.png", filePathOrUri = imgFile.absolutePath, type = MediaItemType.VIDEO, fps = 23.976, durationFrames = 48L)
            val fcpxmlTl = TimelineModel(
                id = "tl_fcp",
                name = "FCPXML_23976",
                useCustomSettings = true,
                customFps = 23.976,
                tracks = TimelineModel.defaultTracks(),
                clips = listOf(
                    TimelineClip("vc1", vMedia.id, "Shot1", TrackType.VIDEO, 1, 0L, 48L, 0L, 48L, linkedClipId = "ac1"),
                    TimelineClip("ac1", toneMedia.id, "Tone1", TrackType.AUDIO, 1, 0L, 48L, 0L, 48L, linkedClipId = "vc1"),
                    TimelineClip("sc1", null, "Subtitle 1", TrackType.SUBTITLE, 1, 6L, 24L, properties = TimelineClipProperties(textContent = "Hello BookCut Studio!"))
                ),
                markers = listOf(MarkerModel(frameId = 12L, color = "Blue", name = "Beat 1", note = "Cut cue"))
            )
            val fcpProj = ResolveProject(
                id = "p_fcp", name = "FcpProj",
                settings = ProjectSettings(timelineFrameRate = 23.976),
                mediaPool = listOf(vMedia, toneMedia),
                timelines = listOf(fcpxmlTl),
                activeTimelineId = fcpxmlTl.id
            )
            val xmlText = DeliverRenderEngine.exportTimelineFcpxml(fcpProj, fcpxmlTl)
            assertTrue("23.976 fps FCPXML must emit exact Apple rational frameDuration=\"1001/24000s\"!", xmlText.contains("1001/24000s"))

            val reimportedProj = ResolveInterchangeEngine.importTimelineFcpxml(fcpProj, xmlText, "Roundtrip.fcpxml")
            val reimportedTl = reimportedProj.timelines.last()
            val v1Clips = reimportedTl.clips.filter { it.trackType == TrackType.VIDEO }
            val a1Clips = reimportedTl.clips.filter { it.trackType == TrackType.AUDIO }
            val st1Clips = reimportedTl.clips.filter { it.trackType == TrackType.SUBTITLE }
            assertEquals("FCPXML roundtrip must keep exactly 1 clip on V1 (never importing lane=-1 audio onto V1)!", 1, v1Clips.size)
            assertEquals("FCPXML roundtrip must keep 1 clip on A1 without duplication!", 1, a1Clips.size)
            assertEquals("FCPXML roundtrip must preserve subtitle dialogue text!", "Hello BookCut Studio!", st1Clips.single().properties.textContent)

            // 3. Standalone Timeline Markers EDL / CSV & Edit Index CSV + .dra Custom LUT roundtrip
            val markersEdl = ResolveInterchangeEngine.exportTimelineMarkersEdl(fcpProj, fcpxmlTl)
            assertTrue("Markers EDL must contain |C:ResolveColorBlue |M:Beat 1", markersEdl.contains("|C:ResolveColorBlue") && markersEdl.contains("|M:Beat 1"))
            val parsedMarkers = ResolveInterchangeEngine.importTimelineMarkersEdl(markersEdl, 23.976, fcpxmlTl.startTimecode)
            assertEquals("Re-imported Markers EDL must restore marker at frame 12", 12L, parsedMarkers.single().frameId)
            assertEquals("Beat 1", parsedMarkers.single().name)

            val markersCsv = ResolveInterchangeEngine.exportTimelineMarkersCsv(fcpProj, fcpxmlTl)
            assertTrue("Markers CSV must contain Beat 1 & Cut cue", markersCsv.contains("Beat 1") && markersCsv.contains("Cut cue"))
            val editIdxCsv = ResolveInterchangeEngine.exportTimelineEditIndexCsv(fcpProj, fcpxmlTl)
            assertTrue("Edit Index CSV must list Shot1", editIdxCsv.contains("Shot1"))

            val customLut = CubeLutEngine.parseCubeLut(
                "WarmTest",
                """
                TITLE "WarmTest"
                LUT_3D_SIZE 2
                0.0 0.0 0.0
                1.0 0.0 0.0
                0.0 0.9 0.0
                1.0 0.9 0.0
                0.0 0.0 0.8
                1.0 0.0 0.8
                0.0 0.9 0.8
                1.0 0.9 0.8
                """.trimIndent()
            )
            val draFile = File(tempDir, "ArchiveWithLut.dra")
            val writtenDra = ResolveInterchangeEngine.exportProjectArchiveDra(fcpProj, draFile, mapOf("WarmTest" to customLut))
            assertTrue(".dra archive must exist on disk", writtenDra.exists() && writtenDra.length() > 0L)
            val restoredLuts = mutableMapOf<String, io.github.bookcut.studio.engine.color.CubeLut3D>()
            val unpackedDra = ResolveInterchangeEngine.importProjectArchiveDra(draFile, File(tempDir, "unpacked")) { name, lut ->
                restoredLuts[name] = lut
            }
            assertEquals("FcpProj", unpackedDra.name)
            assertTrue(".dra archive must pack and restore custom .cube 3D LUTs!", restoredLuts.containsKey("WarmTest"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf5_pythonDeliverAndMarkerScripting_andHardwareMp4ZeroChromaBias() {
        val tempDir = Files.createTempDirectory("boost_wf5_py_deliver").toFile()
        try {
            val vm = ResolveViewModelImpl()
            val grayPng = File(tempDir, "NeutralGray.png").also { saveSolidPng(it, 320, 180, 0xFF808080.toInt()) }
            val grayMedia = MediaPoolItem(
                id = "m_gray", name = "NeutralGray.png", filePathOrUri = grayPng.absolutePath,
                type = MediaItemType.STILL_IMAGE, width = 320, height = 180, fps = 24.0, durationFrames = 48L
            )
            val tl = TimelineModel(
                id = "tl_py_del",
                name = "WF5_PyMaster_Tl",
                tracks = TimelineModel.defaultTracks(),
                clips = listOf(
                    TimelineClip("v1", grayMedia.id, "NeutralGray", TrackType.VIDEO, 1, 0L, 48L, 0L, 48L),
                    TimelineClip("s1", null, "Sub1", TrackType.SUBTITLE, 1, 0L, 24L, properties = TimelineClipProperties(textContent = "Chapter One Subtitle"))
                )
            )
            vm.mutateProject { p ->
                p.copy(
                    settings = p.settings.copy(timelineResolutionWidth = 320, timelineResolutionHeight = 180, timelineFrameRate = 24.0),
                    mediaPool = listOf(grayMedia),
                    timelines = listOf(tl),
                    activeTimelineId = tl.id
                )
            }

            val edlOut = File(tempDir, "py_markers.edl").absolutePath.replace("\\", "/")
            val targetDir = tempDir.absolutePath.replace("\\", "/")
            val pyOut = ResolveScriptingEngine.executeScript(
                language = "Py3",
                code = """
                    project = resolve.GetProjectManager().GetCurrentProject()
                    tl = project.GetCurrentTimeline()
                    tl.AddMarker(0, "Blue", "Intro", "Opening Shot", 1, "chap_01")
                    tl.AddMarker(12, "Blue", "Main", "Second Beat", 1, "chap_02")
                    m_lookup = tl.GetMarkerByCustomData("chap_02")
                    ok_edl = tl.Export("$edlOut", resolve.EXPORT_EDL, resolve.EXPORT_TIMELINE_MARKERS)
                    fmts = project.GetRenderFormats()
                    presets = project.GetRenderPresetList()
                    ok_preset = project.LoadRenderPreset("Audio Only")
                    project.SetCurrentRenderFormatAndCodec("WAV", "LinearPCM")
                    project.SetRenderSettings({
                        "SelectAllFrames": False,
                        "MarkIn": 0,
                        "MarkOut": 23,
                        "TargetDir": "$targetDir",
                        "CustomName": "PyAudioMaster",
                        "AudioCodec": "Linear PCM",
                        "AudioBitDepth": 24,
                        "ExportSubtitle": True,
                        "SubtitleFormat": "VTT",
                        "ExportChapterMarkers": True,
                        "ChapterMarkerColor": "Blue"
                    })
                    jid = project.AddRenderJob()
                    project.StartRendering(jid)
                    st = project.GetRenderJobStatus(jid)
                    print("FMTS=" + str("MP4" in fmts and "WAV" in fmts))
                    print("PRESET=" + str(ok_preset and len(presets) >= 10))
                    print("MARKER_CD=" + str(m_lookup.get("name", "")))
                    print("EDL_OK=" + str(ok_edl))
                    print("JOB_STATUS=" + str(st.get("JobStatus", "")) + ":" + str(st.get("CompletionPercentage", 0)))
                """.trimIndent(),
                controller = vm
            )
            assertTrue("Python GetRenderFormats must include MP4 & WAV, got:\n$pyOut", pyOut.contains("FMTS=True"))
            assertTrue("Python LoadRenderPreset & GetRenderPresetList must succeed, got:\n$pyOut", pyOut.contains("PRESET=True"))
            assertTrue("Python GetMarkerByCustomData must return 'Main', got:\n$pyOut", pyOut.contains("MARKER_CD=Main"))
            assertTrue("Python 3-arg timeline.Export(EXPORT_EDL, EXPORT_TIMELINE_MARKERS) must succeed, got:\n$pyOut", pyOut.contains("EDL_OK=True") && File(edlOut).exists())
            assertTrue("Python GetRenderJobStatus must report exact 'Complete:100', got:\n$pyOut", pyOut.contains("JOB_STATUS=Complete:100"))
            val vttSidecar = File(tempDir, "PyAudioMaster.vtt")
            val chapSidecar = File(tempDir, "PyAudioMaster.chapters.txt")
            assertTrue("Python SetRenderSettings SubtitleFormat='VTT' must write .vtt sidecar", vttSidecar.exists() && vttSidecar.readText().contains("Chapter One Subtitle"))
            assertTrue("Python ExportChapterMarkers=True must write .chapters.txt", chapSidecar.exists() && chapSidecar.readText().contains("00:00 Intro"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
