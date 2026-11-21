/**
 * BookCut Studio — Professional J-Cut/L-Cut, Vertical Overlay, Parallel Node & Ducking Workflow Test File.
 *
 * 日本語:
 * BookCut Studio のプロ編集ワークフロー（J/L カット・縦型透過重畳・パラレルノード・ダッキング・SRT）テストファイル。
 */
package io.github.bookcut.studio

import android.graphics.Bitmap
import android.graphics.Color
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TrimOperation
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.color.ColorGraphMutations
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Professional post-production workflow suite verifying J-cut/L-cut unlinked trims, slip edits, and
 * ripple deletes, transparent `9:16` vertical overlays on V2 with reverse playback and smooth speed
 * ramps, Color Parallel Mixer zero-dilution math and Extract Node grade preservation, and Audio submix
 * sidechain ducking, handleless unity crossfades, and In/Out-rebased SRT subtitle export.
 *
 * 日本語:
 * プロフェッショナル編集・グレーディング・整音ワークフロー検証スイート。
 * J カット／L カット非リンクトリムとスリップ・リップル削除、V2 上の透過 `9:16` オーバーレイと逆再生／スムーズ速度ランプ、
 * カラーのパラレルミキサー減衰防止およびノード抽出時のグレード維持、Submix サイドチェインダッキング、
 * ハンドルなしクロスフェードの音量維持、ならびに In/Out 基準の SRT 字幕タイムコードリベース書き出しを検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveProWorkflowsOneToOneParityTest {

    private fun writeStereoSineWav(file: File, sampleRate: Int = 48_000, durationSec: Double = 2.0, amp: Float = 0.6f, freqHz: Double = 440.0) {
        val totalFrames = (sampleRate * durationSec).toInt()
        val dataBytes = totalFrames * 4
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(2) // Stereo
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 4)
        buf.putShort(4)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)
        for (i in 0 until totalFrames) {
            val s = (sin(2.0 * Math.PI * freqHz * i.toDouble() / sampleRate) * amp * 32767.0)
                .toInt().coerceIn(-32768, 32767).toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        file.writeBytes(buf.array())
    }

    @Test
    fun proWorkflow1_jCutLinkedTrimSlipRippleDelete_bladeSplitFallback_andInsertRightHalfLink() {
        val media = MediaPoolItem(
            id = "mp_interview",
            name = "Interview_A.mp4",
            type = MediaItemType.VIDEO,
            width = 1920,
            height = 1080,
            fps = 24.0,
            durationFrames = 400L,
            audioChannels = 2
        )
        val baseTracks = listOf(
            TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1", isSyncLocked = true, isAutoSelect = true),
            TimelineTrack("a1", TrackType.AUDIO, 1, "Audio 1", isSyncLocked = true, isAutoSelect = true)
        )

        // 3 linked V+A clips: Clip 1 (0..100), Clip 2 with 20f J-Cut (V1: 100..200, A1: 80..200), Clip 3 (200..300)
        val c1v = TimelineClip("v1_1", media.id, "C1", TrackType.VIDEO, 1, 0L, 100L, 50L, 400L, linkedClipId = "a1_1")
        val c1a = TimelineClip("a1_1", media.id, "C1", TrackType.AUDIO, 1, 0L, 80L, 50L, 400L, linkedClipId = "v1_1")
        val c2v = TimelineClip("v1_2", media.id, "C2", TrackType.VIDEO, 1, 100L, 100L, 150L, 400L, linkedClipId = "a1_2")
        val c2a = TimelineClip("a1_2", media.id, "C2", TrackType.AUDIO, 1, 80L, 120L, 130L, 400L, linkedClipId = "v1_2")
        val c3v = TimelineClip("v1_3", media.id, "C3", TrackType.VIDEO, 1, 200L, 100L, 250L, 400L, linkedClipId = "a1_3")
        val c3a = TimelineClip("a1_3", media.id, "C3", TrackType.AUDIO, 1, 200L, 100L, 250L, 400L, linkedClipId = "v1_3")
        val jCutTl = TimelineModel(id = "tl_jcut", name = "J-Cut Edit", tracks = baseTracks, clips = listOf(c1v, c1a, c2v, c2a, c3v, c3a))

        // Step 1A: Linked SLIP on J-Cut Clip 2 must slip BOTH V1_2 and A1_2 by identical frame offset (keeping 20f J-cut lip-sync!)
        val slipped = TimelineEditEngine.trimClip(jCutTl, "v1_2", TrimOperation.SLIP, deltaFrames = 10L, trimLinked = true)
        val s2v = slipped.clips.first { it.id == "v1_2" }
        val s2a = slipped.clips.first { it.id == "a1_2" }
        assertEquals(
            "J-cut audio sourceStartFrame must stay 20f ahead of video sourceStartFrame after linked SLIP",
            20L,
            s2v.sourceStartFrame - s2a.sourceStartFrame
        )

        // Step 1B: Linked RESIZE_END on J-Cut Clip 2 tail must trim BOTH V1_2 and A1_2 together
        val resized = TimelineEditEngine.trimClip(jCutTl, "v1_2", TrimOperation.RESIZE_END, deltaFrames = -15L, trimLinked = true)
        assertEquals(185L, resized.clips.first { it.id == "v1_2" }.recordEndFrame)
        assertEquals(185L, resized.clips.first { it.id == "a1_2" }.recordEndFrame)

        // Step 1C: Ripple Delete of J-Cut Clip 2 must NEVER desynchronize downstream Clip 3's V1 and A1!
        val rippled = TimelineEditEngine.deleteSelectedClips(
            timeline = jCutTl,
            clipIds = setOf("v1_2", "a1_2"),
            rippleDelete = true
        )
        val afterC3v = rippled.clips.first { it.id == "v1_3" }
        val afterC3a = rippled.clips.first { it.id == "a1_3" }
        assertEquals(
            "Downstream V1 and A1 must remain 100% frame-synced after ripple-deleting a J-cut clip!",
            afterC3v.recordStartFrame,
            afterC3a.recordStartFrame
        )

        // Step 1D: Cmd+B bladeSplitAtFrame with ONLY v1_1 selected must split BOTH v1_1 and linked a1_1;
        // AND when v1_1 (0..100) is selected while playhead is at 250 (inside Clip 3), it must split Clip 3!
        val splitLinked = TimelineEditEngine.bladeSplitAtFrame(jCutTl, frame = 40L, selectedClipIds = setOf("v1_1"))
        assertEquals("Both V1_1 and linked A1_1 must be split at frame 40", 8, splitLinked.clips.size)
        val splitOffSel = TimelineEditEngine.bladeSplitAtFrame(jCutTl, frame = 250L, selectedClipIds = setOf("v1_1"))
        assertEquals("Blade split when selection is off-playhead must split Clip 3 under playhead", 8, splitOffSel.clips.size)

        // Step 1E: F9 Insert in the middle of a linked V1+A1 clip must keep the right-half remnants linked to each other!
        val singleClipTl = TimelineModel(
            id = "tl_ins",
            name = "Insert Link Test",
            playheadFrame = 50L,
            tracks = baseTracks,
            clips = listOf(
                TimelineClip("v_main", media.id, "Main", TrackType.VIDEO, 1, 0L, 100L, 0L, 400L, linkedClipId = "a_main"),
                TimelineClip("a_main", media.id, "Main", TrackType.AUDIO, 1, 0L, 100L, 0L, 400L, linkedClipId = "v_main")
            )
        )
        val bRoll = media.copy(id = "mp_broll", name = "BRoll.mp4", durationFrames = 30L)
        val afterInsert = TimelineEditEngine.executeEdit(
            timeline = singleClipTl,
            mediaItem = bRoll,
            sourcePlayheadFrame = 0L,
            action = EditActionType.INSERT_F9,
            targetVideoTrack = 1,
            targetAudioTrack = 1,
            projectFps = 24.0,
            mediaPool = listOf(media, bRoll)
        )
        val rightV = afterInsert.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 80L }
        val rightA = afterInsert.clips.first { it.trackType == TrackType.AUDIO && it.recordStartFrame == 80L }
        assertEquals("Bisected right-half V1 must stay linked to right-half A1 after F9 Insert", rightA.id, rightV.linkedClipId)
        assertEquals("Bisected right-half A1 must stay linked to right-half V1 after F9 Insert", rightV.id, rightA.linkedClipId)
    }

    @Test
    fun proWorkflow2And3_transparent9x16OverlayOnV2_reverseSpeedExactBounds_andSmoothSpeedRamp() {
        // 1. Verify 9:16 portrait bitmap scaled into 16:9 has 0x00000000 transparent pillarbox margins (preserving V1 underneath!)
        val portraitBmp = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val scaled16x9 = RealMediaDecoder.applyInputScalingToPixels(
            srcBitmap = portraitBmp,
            dstW = 160,
            dstH = 90,
            preset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT
        )
        val leftMarginPixel = scaled16x9[45 * 160 + 5]
        val centerPixel = scaled16x9[45 * 160 + 80]
        assertEquals("9:16 pillarbox margin must have alpha = 0 so V2 does not black out V1!", 0, (leftMarginPixel ushr 24) and 0xFF)
        assertEquals("Center of 9:16 image must remain opaque red", 255, (centerPixel ushr 24) and 0xFF)

        // 2. Verify reversed 100-frame clip maps [0..99] -> [99..0] without off-by-1 frame 100
        val revClip = TimelineClip(
            id = "c_rev",
            name = "Rev",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 100L,
            sourceStartFrame = 0L,
            sourceMaxFrames = 100L,
            properties = TimelineClipProperties(speedPercent = 100f, reverseSpeed = true)
        )
        assertEquals(99L, revClip.computeSourceFrameAt(0L))
        assertEquals(0L, revClip.computeSourceFrameAt(99L))

        // 3. Verify Smooth SpeedPoint Bezier/smoothstep integration differs smoothly from step jump
        val rampClip = revClip.copy(
            properties = TimelineClipProperties(speedPercent = 100f, reverseSpeed = false),
            speedPoints = listOf(SpeedPoint(timelineOffsetFrames = 40L, speedPercent = 300f, smoothRamp = true))
        )
        // Over [0..40], smoothRamp integrates average of 1.0x and 3.0x = 2.0x * 40 = 80 frames!
        assertEquals(80L, rampClip.computeSourceFrameAt(40L))
    }

    @Test
    fun proWorkflow4_colorParallelMixerZeroDilution_andContextMenuExtractNodePreservesGrade() {
        val w = 32
        val h = 18
        val midGray = IntArray(w * h) { 0xFF808080.toInt() }

        // Node 1 boosts Red Gain strongly; adding a unity Parallel Node (Alt+P) must NOT cut Node 1's grade in half!
        val n1 = ColorNode(id = "n1", nodeNumber = 1, label = "01", gainR = 1.5f)
        val singleGraph = ColorNodeGraph(
            nodes = listOf(n1),
            connections = listOf(
                ColorGraphConnection("c_src_n1", "source", "n1"),
                ColorGraphConnection("c_n1_out", "n1", "output")
            ),
            selectedNodeId = "n1"
        )
        val singleOut = ColorGradingEngine.evaluateNodeGraph(midGray, w, h, singleGraph)
        val rSingle = (singleOut[0] ushr 16) and 0xFF

        val parallelGraph = ColorGraphMutations.addParallelOrLayerBranch(singleGraph, ColorNodeType.PARALLEL_MIXER)
        val parallelOut = ColorGradingEngine.evaluateNodeGraph(midGray, w, h, parallelGraph)
        val rParallel = (parallelOut[0] ushr 16) and 0xFF
        assertTrue("Node 1 Red Gain must boost mid-gray above 150 (was $rSingle)", rSingle > 150)
        assertTrue(
            "Adding a unity Parallel branch (Alt+P) must NOT dilute Node 1's grade (single=$rSingle, parallel=$rParallel)!",
            abs(rSingle - rParallel) <= 2
        )

        // Context-menu Extract Node must remove extracted node cleanly without leaving disconnected orphan!
        val twoSerial = ColorNodeGraph(
            nodes = listOf(
                ColorNode(id = "n1", nodeNumber = 1, label = "01", gainR = 1.5f),
                ColorNode(id = "n2", nodeNumber = 2, label = "02", gainB = 0.6f)
            ),
            connections = listOf(
                ColorGraphConnection("c_src_n1", "source", "n1"),
                ColorGraphConnection("c_n1_n2", "n1", "n2"),
                ColorGraphConnection("c_n2_out", "n2", "output")
            ),
            selectedNodeId = "n2"
        )
        val afterExtract = ColorGraphMutations.extractNode(twoSerial, "n2")
        assertFalse("Extract Node must never leave a disconnected node in graph.nodes!", afterExtract.hasDisconnectedNode())
        val extractedOut = ColorGradingEngine.evaluateNodeGraph(midGray, w, h, afterExtract)
        assertEquals("Remaining Node 1 grade must stay 100% active after extracting Node 2", rSingle, (extractedOut[0] ushr 16) and 0xFF)
    }

    @Test
    fun proWorkflow5_fairlightSubmixSidechainDucking_handlelessCrossfadeUnity_andInOutSrtRebasing() {
        val tempDir = Files.createTempDirectory("pro_wf5_test").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            val voiceFile = File(tempDir, "dialogue.wav").also { writeStereoSineWav(it, amp = 0.85f, freqHz = 300.0) }
            val musicFile = File(tempDir, "music.wav").also { writeStereoSineWav(it, amp = 0.50f, freqHz = 880.0) }

            val voiceItem = MediaPoolItem(id = "m_voice", name = "dialogue.wav", filePathOrUri = voiceFile.absolutePath, type = MediaItemType.AUDIO, fps = 24.0, durationFrames = 48L, audioChannels = 2)
            val musicItem = MediaPoolItem(id = "m_music", name = "music.wav", filePathOrUri = musicFile.absolutePath, type = MediaItemType.AUDIO, fps = 24.0, durationFrames = 48L, audioChannels = 2)

            // 1. Untrimmed butt-cut audio crossfade (sourceStartFrame = 0, sourceMaxFrames = 48) must NOT dip or DC-click!
            val buttCutTl = TimelineModel(
                id = "tl_xfade",
                name = "ButtCut Crossfade",
                tracks = listOf(TimelineTrack("a1", TrackType.AUDIO, 1, "Audio 1")),
                clips = listOf(
                    TimelineClip("c1", musicItem.id, "M1", TrackType.AUDIO, 1, 0L, 48L, 0L, 48L),
                    TimelineClip(
                        "c2", musicItem.id, "M2", TrackType.AUDIO, 1, 48L, 48L, 0L, 48L,
                        startTransition = TransitionSpec("Cross Fade +3 dB", durationFrames = 24L, alignment = "Center")
                    )
                )
            )
            val buttProj = ResolveProject(id = "p_xf", name = "XF", mediaPool = listOf(musicItem), timelines = listOf(buttCutTl), activeTimelineId = buttCutTl.id)
            // Mix pre-cut window [40..44] where c2 has no pre-roll handle -> c1 must play at full ~0.50 amplitude without attenuation!
            val (preCutPcm, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = ctx,
                project = buttProj,
                timeline = buttCutTl,
                startSample48k = 40L * 2000L,
                frameCount = 4000,
                fps = 24.0,
                offlineRender = true
            )
            var peakPreCut = 0f
            for (v in preCutPcm) peakPreCut = maxOf(peakPreCut, abs(v))
            assertTrue("Untrimmed butt-cut crossfade must hold unity amplitude (> 0.42) instead of dipping, got $peakPreCut", peakPreCut > 0.42f)

            // 2. Submix Bus Sidechain Ducking: Dialogue Bus (sidechainSend = true) -> Music Bus (sidechainKeySource = "Any Sidechain")
            val duckTl = TimelineModel(
                id = "tl_duck",
                name = "Submix Ducking",
                tracks = listOf(
                    TimelineTrack("a1", TrackType.AUDIO, 1, "Dialogue"),
                    TimelineTrack("a2", TrackType.AUDIO, 2, "Music")
                ),
                clips = listOf(
                    TimelineClip("c_dlg", voiceItem.id, "Dlg", TrackType.AUDIO, 1, 0L, 48L, 0L, 48L),
                    TimelineClip("c_mus", musicItem.id, "Mus", TrackType.AUDIO, 2, 0L, 48L, 0L, 48L)
                )
            )
            val stripsNoDuck = listOf(
                FairlightChannelStrip(id = "strip_a1", targetTrackOrBusId = "a1", label = "Dialogue", busDestination = "Dialogue Bus"),
                FairlightChannelStrip(id = "strip_a2", targetTrackOrBusId = "a2", label = "Music", busDestination = "Music Bus"),
                FairlightChannelStrip(
                    id = "bus_dlg", targetTrackOrBusId = "sub1", label = "Dialogue Bus", isBus = true, busType = "Submix",
                    faderDb = -100f, // Mute Dialogue Bus to Bus 1 so output measures ONLY Music Bus!
                    dynamics = FairlightDynamicsSettings(enabled = true, compressorEnabled = false, sidechainSend = true)
                ),
                FairlightChannelStrip(
                    id = "bus_mus", targetTrackOrBusId = "sub2", label = "Music Bus", isBus = true, busType = "Submix",
                    dynamics = FairlightDynamicsSettings(
                        enabled = false, compressorEnabled = true, compThresholdDb = -32f, compRatio = 8f,
                        compAttackMs = 1f, compReleaseMs = 50f, sidechainKeySource = "None"
                    )
                ),
                FairlightChannelStrip(id = "bus_main", targetTrackOrBusId = "bus1", label = "Bus 1", isBus = true, busType = "Main")
            )
            val projUnducked = ResolveProject(id = "p_duck", name = "Duck", mediaPool = listOf(voiceItem, musicItem), timelines = listOf(duckTl), activeTimelineId = duckTl.id, fairlightStrips = stripsNoDuck)
            val (pcmUnducked, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = ctx,
                project = projUnducked,
                timeline = duckTl,
                startSample48k = 4000L,
                frameCount = 8000,
                fps = 24.0,
                offlineRender = true
            )

            val stripsDucked = stripsNoDuck.map {
                if (it.id == "bus_mus") it.copy(dynamics = it.dynamics.copy(enabled = true, sidechainKeySource = "Any Sidechain")) else it
            }
            val projDucked = projUnducked.copy(fairlightStrips = stripsDucked)
            val (pcmDucked, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = ctx,
                project = projDucked,
                timeline = duckTl,
                startSample48k = 4000L,
                frameCount = 8000,
                fps = 24.0,
                offlineRender = true
            )

            val rmsUnducked = sqrt(pcmUnducked.fold(0.0) { acc, v -> acc + v * v } / pcmUnducked.size)
            val rmsDucked = sqrt(pcmDucked.fold(0.0) { acc, v -> acc + v * v } / pcmDucked.size)
            assertTrue(
                "Music Submix Bus must measurably duck when Dialogue Submix Bus sends Sidechain Key (unducked=$rmsUnducked, ducked=$rmsDucked)!",
                rmsDucked < rmsUnducked * 0.72
            )

            // 3. Deliver In/Out Range .srt export must filter to [startFrame, endFrameExclusive) and rebase timestamps to 00:00:00,000!
            val subTl = TimelineModel(
                id = "tl_srt",
                name = "SRT Range",
                tracks = listOf(TimelineTrack("st1", TrackType.SUBTITLE, 1, "Subtitle 1")),
                clips = listOf(
                    TimelineClip("s1", null, "Cue1", TrackType.SUBTITLE, 1, 0L, 48L, properties = TimelineClipProperties(textContent = "Outside Intro")),
                    TimelineClip("s2", null, "Cue2", TrackType.SUBTITLE, 1, 240L, 48L, properties = TimelineClipProperties(textContent = "In-Range Dialogue"))
                )
            )
            val srtText = DeliverRenderEngine.exportTimelineSubtitlesSrt(
                timeline = subTl,
                fps = 24.0,
                startFrame = 240L,
                endFrameExclusive = 480L
            )
            assertFalse("Cue before markInFrame must be excluded from In/Out SRT", srtText.contains("Outside Intro"))
            assertTrue("Cue at markInFrame (240) must start at 00:00:00,000 in rebased SRT, got:\n$srtText", srtText.contains("00:00:00,000 --> 00:00:02,000"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
