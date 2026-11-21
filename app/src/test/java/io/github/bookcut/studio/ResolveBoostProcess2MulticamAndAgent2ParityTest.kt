/**
 * BookCut Studio — Multicam Sync/Live Cut, Audio Waveform/Timecode Sync & Compound Clip Test File.
 *
 * 日本語:
 * BookCut Studio のマルチカム同期／ライブスイッチ・音声自動同期・複合クリップ分解を検証するテストファイル。
 */
package io.github.bookcut.studio

import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TrimOperation
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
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
 * Multicam, audio synchronization, and compound-clip verification suite covering multicam angle sync
 * offsets across compositor/viewer/mixer with zero-jump flattening, Open-in-Timeline grade propagation,
 * video-only live angle cuts, roll trims preserving A1 audio, timecode & long-clip waveform auto-sync,
 * and V2 compound clip decomposition without disturbing V1 clips.
 *
 * 日本語:
 * マルチカム編集・音声自動同期・複合クリップの検証テストスイート。
 * コンポジタ／ビューア／ミキサー間のマルチカム同期オフセット整合性とフレームずれのないフラット化、
 * タイムライン展開時のカラー伝播、映像のみのライブカット、タイムコードおよび長尺 PCM 波形による音声自動同期、
 * ならびに V1 を損なわない V2 複合クリップ分解とクリップ尺一括変更のエッジケースを検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveBoostProcess2MulticamAndAgent2ParityTest {

    private fun writeWindowedToneWav(
        file: File,
        sampleRate: Int = 48_000,
        totalDurationSec: Double,
        toneStartSec: Double,
        toneEndSec: Double,
        amp: Float = 0.7f,
        freqHz: Double = 440.0
    ) {
        val totalFrames = (sampleRate * totalDurationSec).toInt().coerceAtLeast(1)
        val toneStartSample = (sampleRate * toneStartSec).toInt()
        val toneEndSample = (sampleRate * toneEndSec).toInt()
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
            val s: Short = if (i in toneStartSample until toneEndSample) {
                (sin(2.0 * Math.PI * freqHz * i.toDouble() / sampleRate) * amp * 32767.0)
                    .toInt().coerceIn(-32768, 32767).toShort()
            } else {
                0
            }
            buf.putShort(s)
            buf.putShort(s)
        }
        file.writeBytes(buf.array())
    }

    @Test
    fun boostWf2_multicamSyncOffsetParity_acrossCompositorSourceViewerAudioMixer_andZeroJumpFlatten() {
        val tempDir = Files.createTempDirectory("boost_wf2_mc_sync").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            // Cam 1 started 24 frames (1.0s @ 24fps) BEFORE Cam 2:
            // Cam 1 WAV is silent during pre-roll [0.0s .. 1.0s) and plays a 0.7f tone on [1.0s .. 3.0s).
            // Cam 2 WAV plays a 0.85f tone on [2.0s .. 4.0s) so [0.0s .. 1.0s) in multicam time is silent on Cam 2.
            val cam1File = File(tempDir, "cam1.wav").also {
                writeWindowedToneWav(it, totalDurationSec = 4.0, toneStartSec = 1.0, toneEndSec = 3.0, amp = 0.70f, freqHz = 440.0)
            }
            val cam2File = File(tempDir, "cam2.wav").also {
                writeWindowedToneWav(it, totalDurationSec = 4.0, toneStartSec = 2.0, toneEndSec = 4.0, amp = 0.85f, freqHz = 880.0)
            }

            val cam1Audio = MediaPoolItem(
                id = "mp_cam1_wav",
                name = "Cam1_Audio.wav",
                filePathOrUri = cam1File.absolutePath,
                type = MediaItemType.AUDIO,
                fps = 24.0,
                durationFrames = 96L,
                audioChannels = 2
            )
            val cam2Audio = MediaPoolItem(
                id = "mp_cam2_wav",
                name = "Cam2_Audio.wav",
                filePathOrUri = cam2File.absolutePath,
                type = MediaItemType.AUDIO,
                fps = 24.0,
                durationFrames = 96L,
                audioChannels = 2
            )
            val cam1 = MediaPoolItem(
                id = "mp_cam1",
                name = "Cam1_Wide.mp4",
                filePathOrUri = "",
                type = MediaItemType.VIDEO,
                fps = 24.0,
                durationFrames = 96L,
                startTc = "01:00:00:00",
                proceduralPatternId = "demo_1",
                syncedAudioMediaId = cam1Audio.id
            )
            val cam2 = MediaPoolItem(
                id = "mp_cam2",
                name = "Cam2_Tight.mp4",
                filePathOrUri = "",
                type = MediaItemType.VIDEO,
                fps = 24.0,
                durationFrames = 96L,
                startTc = "01:00:01:00",
                proceduralPatternId = "demo_2",
                syncedAudioMediaId = cam2Audio.id
            )
            val mcItem = MediaPoolItem(
                id = "mp_mc_sync",
                name = "Interview Multicam",
                type = MediaItemType.MULTICAM_CLIP,
                fps = 24.0,
                durationFrames = 72L,
                startTc = "01:00:01:00",
                multicamAngles = listOf(
                    MulticamAngle(angleIndex = 0, mediaItemId = cam1.id, angleName = "Angle 1", syncOffsetFrames = 24L),
                    MulticamAngle(angleIndex = 1, mediaItemId = cam2.id, angleName = "Angle 2", syncOffsetFrames = 0L)
                )
            )

            val w = 64
            val h = 36
            val tracks = listOf(
                TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1"),
                TimelineTrack("a1", TrackType.AUDIO, 1, "Audio 1")
            )

            // Direct reference: Cam 1 at frame 24 vs Cam 1 at frame 0
            val directTl = TimelineModel(
                id = "tl_direct",
                name = "Direct Cam1",
                tracks = tracks,
                clips = listOf(TimelineClip("v_dir", cam1.id, cam1.name, TrackType.VIDEO, 1, 0L, 72L, 0L, 96L))
            )
            val baseProj = ResolveProject(
                id = "proj_mc",
                name = "MC Parity",
                mediaPool = listOf(cam1Audio, cam2Audio, cam1, cam2, mcItem),
                timelines = listOf(directTl),
                activeTimelineId = directTl.id
            )
            val cam1Frame0 = TimelineFrameCompositor.renderTimelinePixels(ctx, baseProj, directTl, frameIndex = 0L, width = w, height = h)
            val cam1Frame24 = TimelineFrameCompositor.renderTimelinePixels(ctx, baseProj, directTl, frameIndex = 24L, width = w, height = h)
            assertFalse("Procedural Cam1 frame 0 and frame 24 must differ visually!", cam1Frame0.contentEquals(cam1Frame24))

            // Multicam timeline at frame 0 (Angle 1 has syncOffsetFrames = +24L!)
            val mcClipV = TimelineClip("mc_v", mcItem.id, mcItem.name, TrackType.VIDEO, 1, 0L, 72L, 0L, 72L, linkedClipId = "mc_a", activeMulticamVideoAngle = 0)
            val mcClipA = TimelineClip("mc_a", mcItem.id, mcItem.name, TrackType.AUDIO, 1, 0L, 72L, 0L, 72L, linkedClipId = "mc_v", activeMulticamAudioAngle = 0)
            val mcTl = TimelineModel(id = "tl_mc_main", name = "Main Edit", tracks = tracks, clips = listOf(mcClipV, mcClipA))
            val (projWithNested, _) = TimelineEditEngine.ensureMulticamAngleTimeline(
                baseProj.copy(timelines = listOf(mcTl), activeTimelineId = mcTl.id),
                mcItem.id
            )!!

            // 1. Program Timeline Compositor MUST render Cam1 at +24 (NOT frozen at 0)!
            val mcProgramPixels = TimelineFrameCompositor.renderTimelinePixels(ctx, projWithNested, mcTl, frameIndex = 0L, width = w, height = h)
            assertArrayEquals(
                "Multicam Program Viewer at frame 0 with syncOffsetFrames=+24 MUST match Cam1 frame 24!",
                cam1Frame24,
                mcProgramPixels
            )

            // 2. Source Viewer Compositor MUST ALSO render Cam1 at +24!
            val updatedMcItem = projWithNested.mediaPool.first { it.id == mcItem.id }
            val mcSourcePixels = TimelineFrameCompositor.renderSingleClipSourcePixels(
                context = ctx,
                project = projWithNested,
                clip = mcClipV,
                mediaItem = updatedMcItem,
                localFrame = 0L,
                width = w,
                height = h
            )
            assertArrayEquals(
                "Multicam Source Viewer at localFrame=0 MUST match Cam1 frame 24!",
                cam1Frame24,
                mcSourcePixels
            )

            // 3. Audio Mixer at frame 0 MUST play Cam1's [1.0s..] 0.70f tone (NOT Cam1's [0..1s] silence)
            //    AND at frame 55 (2.29s -> Cam1 = 3.29s silent, Cam2 = 2.29s loud 0.85f) MUST stay silent on Angle 1 (never mixing Angle 2 via linkedTimelineId!)
            val (pcmAt0, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = ctx,
                project = projWithNested,
                timeline = mcTl,
                startSample48k = 2000L, // frame 1 in multicam -> frame 25 in Cam1 (1.04s -> active 0.70f tone!)
                frameCount = 2000,
                fps = 24.0,
                offlineRender = true
            )
            val peakAt0 = pcmAt0.maxOf { abs(it) }
            assertTrue("Multicam Audio Mixer at frame 1 must play synced Cam1 tone (> 0.50), got $peakAt0", peakAt0 > 0.50f)

            val (pcmAt55, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = ctx,
                project = projWithNested,
                timeline = mcTl,
                startSample48k = 55L * 2000L,
                frameCount = 2000,
                fps = 24.0,
                offlineRender = true
            )
            val peakAt55 = pcmAt55.maxOf { abs(it) }
            assertTrue(
                "Multicam clip with linkedTimelineId MUST NOT mix inactive Angle 2 audio into Angle 1 (expected ~0.0, got $peakAt55)!",
                peakAt55 < 0.02f
            )

            // 4. Flatten Multicam Clip MUST produce ZERO visual jump at frame 0!
            val flattenedTl = TimelineEditEngine.flattenMulticamClips(
                timeline = mcTl,
                mediaPool = projWithNested.mediaPool,
                clipIds = setOf("mc_v"),
                projectTimelines = projWithNested.timelines
            )
            val flatPixels = TimelineFrameCompositor.renderTimelinePixels(
                ctx,
                projWithNested.copy(timelines = projWithNested.timelines.map { if (it.id == mcTl.id) flattenedTl else it }),
                flattenedTl,
                frameIndex = 0L,
                width = w,
                height = h
            )
            assertArrayEquals(
                "Flatten Multicam Clip MUST preserve exact visual frame with ZERO offset jump!",
                mcProgramPixels,
                flatPixels
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf2_openInTimelineSyncAndColorPropagation_videoOnlyLiveCuts_rollTrimPreservesA1_andMultiFlatten() {
        val ctx = RuntimeEnvironment.getApplication()
        val cam1 = MediaPoolItem("c1", name = "Cam1.mp4", type = MediaItemType.VIDEO, fps = 24.0, durationFrames = 200L, proceduralPatternId = "demo_1")
        val cam2 = MediaPoolItem("c2", name = "Cam2.mp4", type = MediaItemType.VIDEO, fps = 24.0, durationFrames = 200L, proceduralPatternId = "demo_2")
        val cam3 = MediaPoolItem("c3", name = "Cam3.mp4", type = MediaItemType.VIDEO, fps = 24.0, durationFrames = 200L, proceduralPatternId = "demo_3")
        val mc = MediaPoolItem(
            id = "mc_3cam",
            name = "3Cam Concert",
            type = MediaItemType.MULTICAM_CLIP,
            fps = 24.0,
            durationFrames = 120L,
            multicamAngles = listOf(
                MulticamAngle(0, cam1.id, "Cam 1", syncOffsetFrames = 0L),
                MulticamAngle(1, cam2.id, "Cam 2", syncOffsetFrames = 10L),
                MulticamAngle(2, cam3.id, "Cam 3", syncOffsetFrames = 20L)
            )
        )
        val mainTl = TimelineModel(
            id = "tl_concert",
            name = "Concert Edit",
            tracks = listOf(
                TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1"),
                TimelineTrack("a1", TrackType.AUDIO, 1, "Master Audio")
            ),
            clips = listOf(
                TimelineClip("v_mc", mc.id, mc.name, TrackType.VIDEO, 1, 0L, 120L, 0L, 120L, linkedClipId = "a_mc", activeMulticamVideoAngle = 0),
                TimelineClip("a_mc", mc.id, mc.name, TrackType.AUDIO, 1, 0L, 120L, 0L, 120L, linkedClipId = "v_mc", activeMulticamAudioAngle = 0)
            )
        )
        val initProj = ResolveProject("p_concert", "Concert", mediaPool = listOf(cam1, cam2, cam3, mc), timelines = listOf(mainTl), activeTimelineId = mainTl.id)

        // Step 1: Open in Timeline -> tweak Cam 2 sync offset from 10L -> 16L AND apply warm camera-matching grade on Cam 2!
        val (projWithNested, nestedTlId) = TimelineEditEngine.ensureMulticamAngleTimeline(initProj, mc.id)!!
        val warmCam2Graph = ColorNodeGraph(
            nodes = listOf(ColorNode(id = "n1", nodeNumber = 1, label = "Cam2 WB", gainR = 1.45f, gainB = 0.75f)),
            connections = listOf(
                ColorGraphConnection("in_n1", "source", "n1"),
                ColorGraphConnection("n1_out", "n1", "output")
            ),
            selectedNodeId = "n1"
        )
        val tweakedNestedTl = projWithNested.timelines.first { it.id == nestedTlId }.let { ntl ->
            ntl.copy(
                clips = ntl.clips.map { c ->
                    if (c.trackType == TrackType.VIDEO && c.trackIndex == 2) {
                        c.copy(sourceStartFrame = 16L, colorNodeGraph = warmCam2Graph)
                    } else c
                }
            )
        }
        val syncedProj = TimelineEditEngine.syncMulticamAnglesFromNestedTimeline(
            projWithNested.copy(timelines = projWithNested.timelines.map { if (it.id == nestedTlId) tweakedNestedTl else it }),
            nestedTlId
        )
        val syncedAngle2 = syncedProj.mediaPool.first { it.id == mc.id }.multicamAngles.first { it.angleIndex == 1 }
        assertEquals("Nudging Cam 2 sourceStartFrame inside Open in Timeline must sync back to MulticamAngle!", 16L, syncedAngle2.syncOffsetFrames)

        // Step 2: Live Video-Only cuts at 30 (Angle 2), 60 (Angle 3), 90 (Angle 1) — plus out-of-range Angle 9 must be ignored!
        var curTl = mainTl
        val vAt0 = curTl.clips.first { it.trackType == TrackType.VIDEO }
        curTl = TimelineEditEngine.cutOrSwitchMulticamAngle(curTl, vAt0.id, newAngleIndex = 1, atFrame = 30L, cutAtPlayhead = true, switchVideo = true, switchAudio = false, maxAngleCount = 3)
        val vAt30 = curTl.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 30L }
        curTl = TimelineEditEngine.cutOrSwitchMulticamAngle(curTl, vAt30.id, newAngleIndex = 2, atFrame = 60L, cutAtPlayhead = true, switchVideo = true, switchAudio = false, maxAngleCount = 3)
        val vAt60 = curTl.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 60L }
        curTl = TimelineEditEngine.cutOrSwitchMulticamAngle(curTl, vAt60.id, newAngleIndex = 0, atFrame = 90L, cutAtPlayhead = true, switchVideo = true, switchAudio = false, maxAngleCount = 3)
        // Out-of-range angle 8 (key 9 on 3-angle clip) must be a clean no-op:
        val vAt90 = curTl.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 90L }
        val afterInvalidCut = TimelineEditEngine.cutOrSwitchMulticamAngle(curTl, vAt90.id, newAngleIndex = 8, atFrame = 105L, cutAtPlayhead = true, switchVideo = true, switchAudio = false, maxAngleCount = 3)
        assertEquals("Out-of-range angle cut must be ignored!", 4, afterInvalidCut.clips.count { it.trackType == TrackType.VIDEO })
        assertEquals("A1 master audio must remain 1 unbroken clip [0..120]!", 1, curTl.clips.count { it.trackType == TrackType.AUDIO })

        // Step 3: Roll-Trimming (`T`) the Video-Only Multicam cut at frame 60 both left (-8f -> 52) and right (+18f -> 70)
        // MUST NOT lock up against A1 or chop A1's head at frame 0!
        val seg2Id = curTl.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 30L }.id
        val rolledLeft = TimelineEditEngine.trimClip(curTl, seg2Id, TrimOperation.ROLL, deltaFrames = -8L, trimLinked = true)
        assertEquals("Roll-trim left on Video-Only Multicam cut must move cut from 60 to 52!", 52L, rolledLeft.clips.first { it.id == seg2Id }.recordEndFrame)
        val rolledRight = TimelineEditEngine.trimClip(rolledLeft, seg2Id, TrimOperation.ROLL, deltaFrames = +18L, trimLinked = true)
        assertEquals("Roll-trim right on Video-Only Multicam cut must move cut from 52 to 70!", 70L, rolledRight.clips.first { it.id == seg2Id }.recordEndFrame)
        val masterAudio = rolledRight.clips.single { it.trackType == TrackType.AUDIO }
        assertEquals("Master A1 recordStartFrame must stay 0 after rolling V1 multicam cuts!", 0L, masterAudio.recordStartFrame)
        assertEquals("Master A1 durationFrames must stay 120 after rolling V1 multicam cuts!", 120L, masterAudio.durationFrames)

        // Step 4: Multi-selection Flatten Multicam Clip across all 4 V1 segments transfers Cam 2's nested Color grade!
        val allVideoIds = rolledRight.clips.filter { it.trackType == TrackType.VIDEO }.map { it.id }.toSet()
        val flattened = TimelineEditEngine.flattenMulticamClips(
            timeline = rolledRight,
            mediaPool = syncedProj.mediaPool,
            clipIds = allVideoIds,
            projectTimelines = syncedProj.timelines
        )
        val flatCam2Seg = flattened.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 30L }
        assertEquals("Flattened segment 2 must point directly to Cam2 media item", cam2.id, flatCam2Seg.mediaPoolItemId)
        assertEquals("Flattened Cam 2 sourceStartFrame must equal 30 + tweaked syncOffset(16) = 46!", 46L, flatCam2Seg.sourceStartFrame)
        assertEquals(
            "Camera-level Color grade from Open in Timeline must transfer onto flattened Cam 2 segment!",
            1.45f,
            flatCam2Seg.colorNodeGraph.nodes.first().gainR,
            0.01f
        )
    }

    @Test
    fun boostWf2_autoSyncAudioTimecodeSign_longClipWaveformScale_appendTracksPlacement_andMulticamTransportFocus() {
        val tempDir = Files.createTempDirectory("boost_wf2_autosync").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            // 1. Verify > 25s clip waveform sync time-scale integrity (36s external WAV where clap/tone occurs at 6.0s..8.0s,
            //    paired with 10s camera clip where clap/tone occurs at 2.0s..4.0s -> external WAV started 4.0s = 96f earlier -> lag = +96f!)
            val extWav = File(tempDir, "zoom_f6_36s.wav").also {
                writeWindowedToneWav(it, totalDurationSec = 36.0, toneStartSec = 6.0, toneEndSec = 8.0, amp = 0.8f, freqHz = 500.0)
            }
            val camScratch = File(tempDir, "bcam_10s.wav").also {
                writeWindowedToneWav(it, totalDurationSec = 10.0, toneStartSec = 2.0, toneEndSec = 4.0, amp = 0.6f, freqHz = 500.0)
            }
            val camItem = MediaPoolItem(
                id = "mp_v_only",
                name = "BCam_Take1.mov",
                filePathOrUri = camScratch.absolutePath,
                type = MediaItemType.VIDEO,
                fps = 24.0,
                durationFrames = 240L, // 10s
                startTc = "01:00:04:00"
            )
            val wavItem = MediaPoolItem(
                id = "mp_ext_wav",
                name = "ZoomF6_Take1.wav",
                filePathOrUri = extWav.absolutePath,
                type = MediaItemType.AUDIO,
                fps = 24.0,
                durationFrames = 864L, // 36s (> 25s cap!)
                startTc = "01:00:00:00"
            )
            RealMediaDecoder.registerMediaPoolItems(listOf(camItem, wavItem))
            val wfOffset = RealMediaDecoder.computeWaveformSyncOffsetFrames(
                context = ctx,
                referenceItem = camItem,
                candidateItem = wavItem,
                fps = 24.0,
                mediaPool = listOf(camItem, wavItem)
            )
            assertTrue(
                "Waveform sync against a 36s (>25s) external WAV must NOT squash time axis (expected ~+96f, got $wfOffset)!",
                abs(wfOffset - 96L) <= 3L
            )

            // 2. Verify Auto Sync Audio -> Based on Timecode + Append Tracks via ViewModel/EditorialActions:
            //    Video starts at 01:00:04:00, Audio starts at 01:00:00:00 -> offset MUST be +96 frames (vTc - aTc, NEVER -96!),
            //    VIDEO_ONLY upgraded to VIDEO, and Append Tracks places scratch on A1 + synced external WAV on A2!
            val vmDir = Files.createTempDirectory("boost_wf2_vm").toFile()
            val vm = ResolveViewModelImpl(initialStorageRootDir = vmDir)
            val videoOnlyCam = camItem.copy(type = MediaItemType.VIDEO_ONLY)
            val emptyTl = TimelineModel(
                id = "tl_dual",
                name = "Dual System",
                tracks = listOf(
                    TimelineTrack("v1", TrackType.VIDEO, 1, "V1"),
                    TimelineTrack("a1", TrackType.AUDIO, 1, "A1")
                )
            )
            val syncProj = ResolveProject(
                id = "p_sync",
                name = "SyncProj",
                mediaPool = listOf(videoOnlyCam, wavItem),
                timelines = listOf(emptyTl),
                activeTimelineId = emptyTl.id
            )
            vm.updateUi {
                it.copy(
                    projects = listOf(syncProj),
                    activeProjectId = syncProj.id,
                    selectedMediaPoolItemIds = setOf(videoOnlyCam.id, wavItem.id)
                )
            }
            ResolveEditorialActions.autoSyncSelectedMediaAudio(
                state = vm.uiState.value,
                controller = vm,
                byWaveform = false,
                appendTracks = true,
                context = ctx
            )
            val syncedCam = vm.uiState.value.activeProject.mediaPool.first { it.id == videoOnlyCam.id }
            assertEquals("Auto Sync Audio by Timecode MUST compute +96 (vTc - aTc), NOT -96!", 96L, syncedCam.syncedAudioOffsetFrames)
            assertTrue("syncedAudioAppendTracks must be true", syncedCam.syncedAudioAppendTracks)
            assertEquals("VIDEO_ONLY clip must upgrade to VIDEO when external audio is synced!", MediaItemType.VIDEO, syncedCam.type)

            val editedTl = TimelineEditEngine.executeEdit(
                timeline = emptyTl,
                mediaItem = syncedCam,
                action = EditActionType.OVERWRITE_F10,
                targetVideoTrack = 1,
                targetAudioTrack = 1,
                projectFps = 24.0,
                mediaPool = vm.uiState.value.activeProject.mediaPool
            )
            val a1Clip = editedTl.clips.firstOrNull { it.trackType == TrackType.AUDIO && it.trackIndex == 1 }
            val a2Clip = editedTl.clips.firstOrNull { it.trackType == TrackType.AUDIO && it.trackIndex == 2 }
            assertNotNull("Append Tracks edit must place camera scratch audio on A1", a1Clip)
            assertNotNull("Append Tracks edit must ALSO append synced external WAV on A2!", a2Clip)
            assertEquals("Appended A2 clip must reference external WAV", wavItem.id, a2Clip!!.mediaPoolItemId)
            assertEquals("Appended A2 clip sourceStartFrame must include +96f synced offset!", 96L, a2Clip.sourceStartFrame)

            // 3. Verify isSourceViewerFocused is FALSE during Edit Multicam & Cut Sync Bin so Space/L drives Timeline playback!
            val editMulticamState = ResolveWorkspaceState(
                currentPage = ResolvePage.EDIT,
                activeEditViewer = "Source",
                editSourceViewerMode = "Multicam"
            )
            assertFalse("Edit Multicam Viewer must drive Timeline transport (isSourceViewerFocused == false)!", editMulticamState.isSourceViewerFocused)
            val cutSyncBinState = ResolveWorkspaceState(
                currentPage = ResolvePage.CUT,
                cutLeftDrawer = "Sync Bin",
                cutViewerMode = "Source Clip"
            )
            assertFalse("Cut Sync Bin must drive Timeline transport (isSourceViewerFocused == false)!", cutSyncBinState.isSourceViewerFocused)
            vmDir.deleteRecursively()
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf2_decomposeCompoundClipOnV2PreservesV1_andAllFourChangeClipsDurationAgent2EdgeCases() {
        val m1 = MediaPoolItem("m_aroll", name = "ARoll.mp4", type = MediaItemType.VIDEO, fps = 24.0, durationFrames = 300L)
        val m2 = MediaPoolItem("m_broll", name = "BRoll.mp4", type = MediaItemType.VIDEO, fps = 24.0, durationFrames = 300L)
        val still = MediaPoolItem("m_still", name = "Slide.png", type = MediaItemType.STILL_IMAGE, fps = 24.0, durationFrames = 120L)

        // Part A: Compound Clip created from V2 + V3 overlays MUST decompose back onto V2 + V3 WITHOUT wiping V1 A-Roll!
        val layeredTl = TimelineModel(
            id = "tl_layered",
            name = "Layered",
            tracks = listOf(
                TimelineTrack("v1", TrackType.VIDEO, 1, "V1"),
                TimelineTrack("v2", TrackType.VIDEO, 2, "V2"),
                TimelineTrack("v3", TrackType.VIDEO, 3, "V3"),
                TimelineTrack("a1", TrackType.AUDIO, 1, "A1")
            ),
            clips = listOf(
                TimelineClip("v1_aroll", m1.id, "ARoll", TrackType.VIDEO, 1, 0L, 200L, 0L, 300L, linkedClipId = "a1_aroll"),
                TimelineClip("a1_aroll", m1.id, "ARoll", TrackType.AUDIO, 1, 0L, 200L, 0L, 300L, linkedClipId = "v1_aroll"),
                TimelineClip("v2_pip1", m2.id, "PiP1", TrackType.VIDEO, 2, 20L, 60L, 0L, 300L),
                TimelineClip("v3_pip2", m2.id, "PiP2", TrackType.VIDEO, 3, 40L, 60L, 10L, 300L)
            )
        )
        val proj0 = ResolveProject("p_comp", "Comp", mediaPool = listOf(m1, m2, still), timelines = listOf(layeredTl), activeTimelineId = layeredTl.id)
        val projComp = TimelineEditEngine.createCompoundClip(
            project = proj0,
            timelineId = layeredTl.id,
            selectedClipIds = setOf("v2_pip1", "v3_pip2"),
            compoundName = "PiP Stack"
        )
        val compClip = projComp.activeTimeline!!.clips.first { it.name == "PiP Stack" }
        assertEquals("Compound clip formed from V2+V3 must sit on V2", 2, compClip.trackIndex)

        val projDecomp = TimelineEditEngine.decomposeCompoundClip(projComp, layeredTl.id, compClip.id)
        val decompTl = projDecomp.activeTimeline!!
        val survivingV1 = decompTl.clips.firstOrNull { it.id == "v1_aroll" }
        assertNotNull("Decompose in Place of V2 Compound Clip MUST NOT wipe V1 underneath!", survivingV1)
        assertEquals("V1 A-Roll duration must remain 200 frames intact!", 200L, survivingV1!!.durationFrames)
        assertTrue("PiP1 must unpack back onto V2 at frame 20", decompTl.clips.any { it.name == "PiP1" && it.trackIndex == 2 && it.recordStartFrame == 20L })
        assertTrue("PiP2 must unpack back onto V3 at frame 40", decompTl.clips.any { it.name == "PiP2" && it.trackIndex == 3 && it.recordStartFrame == 40L })

        // Part B: Agent-2 `changeClipsDuration` (`Ctrl+D`) all 4 edge cases:
        val durTl = TimelineModel(
            id = "tl_dur",
            name = "Duration Edge Cases",
            tracks = listOf(
                TimelineTrack("v1", TrackType.VIDEO, 1, "V1", isSyncLocked = true),
                TimelineTrack("v2", TrackType.VIDEO, 2, "V2", isSyncLocked = true),
                TimelineTrack("a1", TrackType.AUDIO, 1, "A1", isSyncLocked = true),
                TimelineTrack("st1", TrackType.SUBTITLE, 1, "Sub 1", isSyncLocked = true)
            ),
            clips = listOf(
                TimelineClip("c_still", still.id, "Slide.png", TrackType.VIDEO, 2, 0L, 120L, 0L, 120L),
                TimelineClip("c_v1", m1.id, "Shot1", TrackType.VIDEO, 1, 0L, 60L, 0L, 200L, linkedClipId = "c_a1"),
                TimelineClip("c_a1", m1.id, "Shot1", TrackType.AUDIO, 1, 0L, 60L, 0L, 200L, linkedClipId = "c_v1"),
                TimelineClip("c_v1_next", m2.id, "Shot2", TrackType.VIDEO, 1, 60L, 50L, 0L, 200L, linkedClipId = "c_a1_next"),
                TimelineClip("c_a1_next", m2.id, "Shot2", TrackType.AUDIO, 1, 60L, 50L, 0L, 200L, linkedClipId = "c_v1_next"),
                TimelineClip("c_sub_next", null, "Caption", TrackType.SUBTITLE, 1, 60L, 40L, 0L, 40L, properties = TimelineClipProperties(textContent = "Hi")),
                TimelineClip("c_fast", m1.id, "Fast200", TrackType.VIDEO, 1, 200L, 40L, 0L, 120L, properties = TimelineClipProperties(speedPercent = 200f))
            )
        )
        val pool = listOf(m1, m2, still)

        // 1) Still image extension past initial 120f -> 360f (15s)
        val extendedStillTl = TimelineEditEngine.changeClipsDuration(
            timeline = durTl,
            clipIds = setOf("c_still"),
            newDurationFrames = 360L,
            fps = 24.0,
            ripple = false,
            expandLinked = true,
            mediaPool = pool
        )
        assertEquals("Media Pool STILL_IMAGE must extend past 120f to 360f!", 360L, extendedStillTl.clips.first { it.id == "c_still" }.durationFrames)

        // 2) Unlinked (`expandLinked = false`): changing V1 duration leaves A1 unchanged!
        val unlinkedDurTl = TimelineEditEngine.changeClipsDuration(
            timeline = durTl,
            clipIds = setOf("c_v1"),
            newDurationFrames = 40L,
            fps = 24.0,
            ripple = false,
            expandLinked = false,
            mediaPool = pool
        )
        assertEquals(40L, unlinkedDurTl.clips.first { it.id == "c_v1" }.durationFrames)
        assertEquals("With expandLinked=false, A1 duration MUST stay 60!", 60L, unlinkedDurTl.clips.first { it.id == "c_a1" }.durationFrames)

        // 3) SpeedPercent=200% handle clamp: 120 source frames @ 200% speed has maxAllowed = 60 timeline frames (NOT 120!)
        val fastClampedTl = TimelineEditEngine.changeClipsDuration(
            timeline = durTl,
            clipIds = setOf("c_fast"),
            newDurationFrames = 100L,
            fps = 24.0,
            ripple = false,
            expandLinked = true,
            mediaPool = pool
        )
        assertEquals("200%-speed clip with 120 source frames must clamp duration at 60 timeline frames!", 60L, fastClampedTl.clips.first { it.id == "c_fast" }.durationFrames)

        // 4) Ripple = true on linked V1+A1 (+30f -> 60..90) MUST shift V1_next, A1_next, AND sync-locked ST1_next by +30f ONCE (to 90, NOT 120 or 60)!
        val rippledDurTl = TimelineEditEngine.changeClipsDuration(
            timeline = durTl,
            clipIds = setOf("c_v1", "c_a1"),
            newDurationFrames = 90L,
            fps = 24.0,
            ripple = true,
            expandLinked = true,
            mediaPool = pool
        )
        assertEquals(90L, rippledDurTl.clips.first { it.id == "c_v1_next" }.recordStartFrame)
        assertEquals(90L, rippledDurTl.clips.first { it.id == "c_a1_next" }.recordStartFrame)
        assertEquals("Sync-locked Subtitle track ST1 must ripple by +30f ONCE to 90!", 90L, rippledDurTl.clips.first { it.id == "c_sub_next" }.recordStartFrame)
    }
}
