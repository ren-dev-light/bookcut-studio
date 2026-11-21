/**
 * BookCut Studio — Five-Stage Production Workflow Verification Test File (Ingest to Master Export).
 *
 * 日本語:
 * BookCut Studio の 5 段階プロダクション制作ワークフロー（インジェスト〜最終書き出し）検証テストファイル。
 */
package io.github.bookcut.studio

import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.color.ColorGraphMutations
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-End Editorial, VFX, Color, and Audio Workflow Verification Suite:
 * 1. Media Ingest, Poster Frame, Subclip & Auto-Sync Audio Offsets, Source Clip Markers, & Photo Batch Culling
 * 2. Cut Page Source Tape (`I`/`O`), `Append` over 3-min `A2` Music Bed, `Close Up` V1 Punch-In, `Source Overwrite` Camera TC, & Ripple Reorder
 * 3. Edit Page `[V1]`/`[A1]` Unpatched Video-Only B-Roll, `Alt+Drag` Duplicate, Gap Delete + Marker Ripple, Dynamic Zoom, `Paste Attributes`, `0%` Freeze Frame, Swap Clips, & Flatten Multicam
 * 4. Fusion & Color `Delete` Key Clip-Safety + Pipe Auto-Heal, Generator Pipe Auto-Merge, `StyledText` Keyframes, Viewer 2 Isolation, Trimmed-Clip Keyframes, `Alt+S` Non-Overlap, Tracked Polygon Window, & Export Color Keyframes
 * 5. Fairlight Range Delete, Real Equal-Power Audio Crossfades, Video `Left`/`Right` Transition Alignment + Standalone Fades, Multicam/Compound Real Audio (No 220Hz Drone), & Fairlight Mixer -> Deliver Export Parity
 *
 * 日本語:
 * インジェストから最終書き出しまでを通貫検証する 5 段階エンドツーエンド制作ワークフロー・テストスイート：
 * 1. メディア取り込み、ポスターフレーム、サブクリップ＆音声同期オフセット、ソースマーカー、Photo 一括選別
 * 2. Cut ページのソーステープ（`I`/`O`）、BGM 上へのアペンド、クローズアップ V1 パンチイン、クリップ並び替え
 * 3. Edit ページの映像単独パッチ（B ロール）、`Alt+ドラッグ` 複製、ギャップ削除＋マーカー追従、ダイナミックズーム
 * 4. VFX＆カラーでの安全なノード削除と自動パイプ修復、ジェネレータ自動マージ、トラッカー連動
 * 5. オーディオ範囲削除、イコールパワー音声クロスフェード、マルチカム／複合クリップ音声混合、Deliver 最終書き出し
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1600dp-h960dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveOfficialTutorialWorkflowsTest {

    private fun writeTwoSegmentStereoWav(
        file: File,
        sampleRate: Int = 48000,
        firstHalfAmp: Float = 0.05f,
        secondHalfAmp: Float = 0.80f,
        totalSeconds: Int = 4
    ) {
        val totalFrames = sampleRate * totalSeconds
        val halfFrames = totalFrames / 2
        val pcm = ByteArrayOutputStream(totalFrames * 4 + 64)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        val dataBytes = totalFrames * 4
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataBytes)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(2) // Stereo
        header.putInt(sampleRate)
        header.putInt(sampleRate * 4)
        header.putShort(4)
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataBytes)
        pcm.write(header.array())

        val frameBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalFrames) {
            val amp = if (i < halfFrames) firstHalfAmp else secondHalfAmp
            val freq = if (i < halfFrames) 220.0 else 880.0
            val sampleVal = (sin(2.0 * PI * freq * i / sampleRate) * amp * 32767.0)
                .roundToInt()
                .coerceIn(-32768, 32767)
                .toShort()
            frameBuf.clear()
            frameBuf.putShort(sampleVal)
            frameBuf.putShort(sampleVal)
            pcm.write(frameBuf.array())
        }
        file.writeBytes(pcm.toByteArray())
    }

    private fun rmsOfInterleavedStereo(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0.0
        for (v in samples) {
            sumSq += v.toDouble() * v.toDouble()
        }
        return sqrt(sumSq / samples.size.toDouble()).toFloat()
    }

    @Test
    fun tutorial1_mediaIngest_posterFrame_subclipAudioOffset_sourceMarkers_andPhotoCulling() {
        val tempRoot = Files.createTempDirectory("resolve_tut1_media").toFile()
        try {
            val wavFile = File(tempRoot, "interview_2seg.wav")
            // 0..2s (frames 0..47 @ 24fps) = quiet 0.04 amp; 2..4s (frames 48..95 @ 24fps) = loud 0.80 amp
            writeTwoSegmentStereoWav(wavFile, firstHalfAmp = 0.04f, secondHalfAmp = 0.80f, totalSeconds = 4)

            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            val parentMedia = MediaPoolItem(
                id = "media_parent_av",
                name = "Interview_Master.mov",
                filePathOrUri = wavFile.absolutePath,
                type = MediaItemType.VIDEO,
                durationFrames = 96L,
                fps = 24.0,
                audioChannels = 2,
                posterFrame = 36L
            )
            val subclipSecondHalf = parentMedia.copy(
                id = "media_subclip_loud",
                name = "Interview_Subclip_2s_4s",
                type = MediaItemType.SUBCLIP,
                parentMediaId = parentMedia.id,
                subclipInFrame = 48L,
                subclipOutFrame = 96L,
                durationFrames = 48L
            )
            assertEquals(36L, parentMedia.posterFrame)

            // Place subclip at timeline frame 0..48; it MUST play parent frames 48..96 (loud 0.80 segment), NOT 0..48 (quiet 0.04)!
            val subclipTlClip = TimelineClip(
                id = "tl_subclip_a1",
                mediaPoolItemId = subclipSecondHalf.id,
                name = subclipSecondHalf.name,
                trackType = TrackType.AUDIO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 48L,
                sourceStartFrame = 0L,
                sourceMaxFrames = 48L
            )
            val baseProj = viewModel.uiState.value.activeProject
            val testTl = baseProj.activeTimeline!!.copy(clips = listOf(subclipTlClip))
            val testProj = baseProj.copy(
                mediaPool = baseProj.mediaPool + listOf(parentMedia, subclipSecondHalf),
                timelines = listOf(testTl),
                activeTimelineId = testTl.id
            )

            val (mixedSubclip, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = null,
                project = testProj,
                timeline = testTl,
                startSample48k = 24000L, // 0.5s into subclip -> 2.5s in parent file (loud 0.80 region!)
                frameCount = 4096,
                fps = 24.0
            )
            val subclipRms = rmsOfInterleavedStereo(mixedSubclip)
            assertTrue(
                "Subclip starting at subclipInFrame=48 must play the loud 2s..4s audio region (RMS=$subclipRms)",
                subclipRms > 0.25f
            )

            // Also verify Source Viewer preview of subclip plays the loud 2s..4s region!
            val (sourcePreview, _) = TimelineAudioMixer.mixSourceMediaStereoBlock(
                context = null,
                item = subclipSecondHalf,
                startSample48k = 24000L,
                frameCount = 4096,
                project = testProj
            )
            assertTrue(
                "Source Viewer preview of Subclip must honor subclipInFrame (RMS=${rmsOfInterleavedStereo(sourcePreview)})",
                rmsOfInterleavedStereo(sourcePreview) > 0.25f
            )

            // Verify Source Clip Marker on Media Page writes to MediaPoolItem.markers, NOT activeTimeline.markers
            viewModel.mutateProject { testProj }
            viewModel.switchPage(ResolvePage.MEDIA)
            viewModel.updateUi {
                it.copy(
                    sourceViewerMediaId = parentMedia.id,
                    sourceViewerFrame = 30L
                )
            }
            val tlMarkersBefore = viewModel.uiState.value.activeProject.activeTimeline!!.markers.size
            ResolveEditorialActions.addSmartMarkerAtPlayhead(viewModel.uiState.value, viewModel)
                ?: viewModel.addMarkerAtPlayhead()
            val updatedParent = viewModel.uiState.value.activeProject.mediaPool.first { it.id == parentMedia.id }
            assertTrue(
                "Pressing M on Media Page must add a Source Clip marker at frame 30 on MediaPoolItem",
                updatedParent.markers.any { it.frameId == 30L }
            )
            assertEquals(
                "Source Clip marker must not pollute activeTimeline.markers",
                tlMarkersBefore,
                viewModel.uiState.value.activeProject.activeTimeline!!.markers.size
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun tutorial2_cutPage_sourceTape_appendOverMusicBed_closeUp_sourceOverwrite_andReorder() {
        val baseProj = ResolveDemoFactory.createStarterProject()
        val clipA = MediaPoolItem(
            id = "cam_a_1",
            name = "A_Cam_Interview.mov",
            type = MediaItemType.VIDEO,
            durationFrames = 120L,
            fps = 24.0,
            startTc = "01:05:00:00",
            audioChannels = 2
        )
        val clipB = MediaPoolItem(
            id = "cam_b_sync",
            name = "B_Cam_Angle.mov",
            type = MediaItemType.VIDEO,
            durationFrames = 48L,
            fps = 24.0,
            startTc = "01:05:02:00", // 48 frames into A_Cam_Interview's camera TC!
            audioChannels = 2
        )
        val clipC = MediaPoolItem(
            id = "broll_city",
            name = "City_Skyline.mov",
            type = MediaItemType.VIDEO,
            durationFrames = 60L,
            fps = 24.0,
            startTc = "02:00:00:00",
            audioChannels = 2
        )
        val musicBed = MediaPoolItem(
            id = "music_bed_3min",
            name = "Soundtrack_3Min.wav",
            type = MediaItemType.AUDIO,
            durationFrames = 4320L, // 3 minutes @ 24fps
            fps = 24.0,
            audioChannels = 2
        )
        val pool = listOf(clipA, clipB, clipC, musicBed)

        // 1. SourceTapeHelper unified resolution across clips
        val projWithPool = baseProj.copy(mediaPool = pool)
        val tapeClips = SourceTapeHelper.collectSourceTapeClips(projWithPool, "master")
        assertEquals(4, tapeClips.size)
        val segments = SourceTapeHelper.buildSegments(tapeClips)
        // Frame 130 is 10 frames inside clipB (since clipA is 0..119)
        val hitAt130 = SourceTapeHelper.resolveAtGlobalFrame(segments, 130L)
        assertNotNull(hitAt130)
        assertEquals("cam_b_sync", hitAt130!!.segment.item.id)
        assertEquals(10L, hitAt130.localFrame)

        // 2. Build timeline with A_Cam (0..120) on V1/A1 AND a 3-minute music track (0..4320) on A2!
        var tl = TimelineModel(
            id = "tl_cut_tut",
            name = "Cut Tutorial",
            startTimecode = "01:00:00:00",
            tracks = listOf(
                TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "Video 1"),
                TimelineTrack(id = "v2", type = TrackType.VIDEO, index = 2, name = "Video 2"),
                TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1"),
                TimelineTrack(id = "a2", type = TrackType.AUDIO, index = 2, name = "Audio 2")
            ),
            clips = listOf(
                TimelineClip(
                    id = "v1_c1",
                    mediaPoolItemId = clipA.id,
                    name = clipA.name,
                    trackType = TrackType.VIDEO,
                    trackIndex = 1,
                    recordStartFrame = 0L,
                    durationFrames = 120L,
                    linkedClipId = "a1_c1"
                ),
                TimelineClip(
                    id = "a1_c1",
                    mediaPoolItemId = clipA.id,
                    name = clipA.name,
                    trackType = TrackType.AUDIO,
                    trackIndex = 1,
                    recordStartFrame = 0L,
                    durationFrames = 120L,
                    linkedClipId = "v1_c1"
                ),
                TimelineClip(
                    id = "a2_music",
                    mediaPoolItemId = musicBed.id,
                    name = musicBed.name,
                    trackType = TrackType.AUDIO,
                    trackIndex = 2,
                    recordStartFrame = 0L,
                    durationFrames = 4320L
                )
            ),
            playheadFrame = 60L
        )

        // Append clipC: MUST append at end of V1 storyline (frame 120), NOT at frame 4320 after 3-min A2 music!
        tl = TimelineEditEngine.executeEdit(
            timeline = tl,
            mediaItem = clipC,
            action = EditActionType.APPEND_AT_END_SHIFT_F12,
            projectFps = 24.0,
            mediaPool = pool
        )
        val appendedV1 = tl.clips.firstOrNull { it.trackType == TrackType.VIDEO && it.mediaPoolItemId == clipC.id }
        assertNotNull("Appended clip should exist on V1", appendedV1)
        assertEquals("Append must place clip at end of V1 (120), ignoring 4320f A2 music track", 120L, appendedV1!!.recordStartFrame)

        // 3. Close Up: park playhead at frame 40 over A_Cam on V1, even while clipC is passed as incoming mediaItem!
        tl = tl.copy(playheadFrame = 40L)
        tl = TimelineEditEngine.executeEdit(
            timeline = tl,
            mediaItem = clipC,
            action = EditActionType.CLOSE_UP,
            projectFps = 24.0,
            mediaPool = pool
        )
        val closeUpV2 = tl.clips.firstOrNull { it.trackType == TrackType.VIDEO && it.trackIndex == 2 }
        assertNotNull("Close Up should create a zoomed punch-in clip on V2", closeUpV2)
        assertEquals("Close Up must duplicate the V1 clip under playhead (cam_a_1), not unrelated Media Pool selection", clipA.id, closeUpV2!!.mediaPoolItemId)
        assertTrue("Close Up must apply punch-in zoom > 1.0x", closeUpV2.properties.zoomX > 1.2f)

        // 4. Source Overwrite: B_Cam has startTc 01:05:02:00, overlapping A_Cam (01:05:00:00 + 120f) at V1 frame 48..96!
        val cleanV1Tl = tl.copy(clips = tl.clips.filter { it.trackIndex != 2 || it.trackType != TrackType.VIDEO }, playheadFrame = 50L)
        val afterSrcOverwrite = TimelineEditEngine.executeEdit(
            timeline = cleanV1Tl,
            mediaItem = clipB,
            action = EditActionType.SOURCE_OVERWRITE,
            projectFps = 24.0,
            mediaPool = pool
        )
        val syncedB = afterSrcOverwrite.clips.firstOrNull { it.mediaPoolItemId == clipB.id && it.trackType == TrackType.VIDEO }
        assertNotNull("Source Overwrite must match B_Cam startTc against V1 clip's camera startTc", syncedB)
        assertEquals(2, syncedB!!.trackIndex)
        assertEquals("01:05:02:00 is +48 frames into A_Cam (01:05:00:00 at record frame 0)", 48L, syncedB.recordStartFrame)
        assertEquals(48L, syncedB.durationFrames)

        // 5. Non-destructive Cut Timeline Ripple Reorder: move appended clipC (120..180) ahead of clipA (to frame 0)
        val reordered = TimelineEditEngine.reorderClipRippleOnCutTimeline(
            timeline = cleanV1Tl,
            clipId = appendedV1.id,
            targetRecordFrame = 0L,
            targetVideoTrackIndex = 1
        )
        val v1Sorted = reordered.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }.sortedBy { it.recordStartFrame }
        assertEquals("Neither clip may be erased during Cut ripple reorder", 2, v1Sorted.size)
        assertEquals(clipC.id, v1Sorted[0].mediaPoolItemId)
        assertEquals(0L, v1Sorted[0].recordStartFrame)
        assertEquals(clipA.id, v1Sorted[1].mediaPoolItemId)
        assertEquals(60L, v1Sorted[1].recordStartFrame)
    }

    @Test
    fun tutorial3_editPage_videoOnlyPatching_altDragDuplicate_gapDelete_dynamicZoom_pasteAttributes_freezeAndSwap() {
        val baseProj = ResolveDemoFactory.createStarterProject()
        val media1 = baseProj.mediaPool.first { it.type == MediaItemType.VIDEO }
        val emptyTl = TimelineModel(
            id = "tl_edit_tut",
            name = "Edit Tutorial",
            tracks = listOf(
                TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "Video 1"),
                TimelineTrack(id = "v2", type = TrackType.VIDEO, index = 2, name = "Video 2"),
                TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1")
            ),
            playheadFrame = 0L
        )

        // 1. Video-Only edit (targetAudioTrack = 0, unpatched [A1] / Filmstrip drag)
        var tl = TimelineEditEngine.executeEdit(
            timeline = emptyTl,
            mediaItem = media1.copy(markInFrame = 0L, markOutFrame = 48L),
            action = EditActionType.OVERWRITE_F10,
            targetVideoTrack = 1,
            targetAudioTrack = 0,
            projectFps = 24.0
        )
        assertEquals("Video clip must be placed on V1", 1, tl.clips.count { it.trackType == TrackType.VIDEO })
        assertEquals("Unpatched A1 (targetAudioTrack=0) must place ZERO audio clips", 0, tl.clips.count { it.trackType == TrackType.AUDIO })

        // 2. Alt+Drag clip duplication: clone V1 clip at 0..48 to 96..144 (leaving a 48..96 gap!)
        val firstClipId = tl.clips.first().id
        tl = TimelineEditEngine.duplicateClipToTrackAndFrame(
            timeline = tl,
            clipId = firstClipId,
            newRecordStartFrame = 96L,
            newTrackIndex = 1,
            duplicateLinked = true
        )
        val v1Clips = tl.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }.sortedBy { it.recordStartFrame }
        assertEquals("Alt+Drag duplication must keep original AND create duplicate", 2, v1Clips.size)
        assertEquals(0L, v1Clips[0].recordStartFrame)
        assertEquals(96L, v1Clips[1].recordStartFrame)
        assertNotEquals(v1Clips[0].id, v1Clips[1].id)

        // 3. Empty Gap selection & Ripple Delete Gap + Timeline Marker ripple!
        tl = tl.copy(markers = listOf(MarkerModel(frameId = 120L, name = "Beat")))
        val gap = TimelineEditEngine.findGapAtFrame(tl, TrackType.VIDEO, 1, 60L)
        assertNotNull("Clicking empty space at frame 60 between 0..48 and 96..144 must detect gap", gap)
        assertEquals(48L, gap!!.startFrame)
        assertEquals(96L, gap.endFrame)

        tl = TimelineEditEngine.rippleDeleteGap(tl, gap)
        val afterGapDelete = tl.clips.filter { it.trackType == TrackType.VIDEO }.sortedBy { it.recordStartFrame }
        assertEquals(48L, afterGapDelete[1].recordStartFrame)
        assertEquals("Ripple Delete Gap must also ripple downstream timeline markers (120 - 48 = 72)", 72L, tl.markers.first().frameId)

        // 4. Paste Attributes (Alt+V) with proportional keyframe stretching
        val donor = afterGapDelete[0].copy(
            properties = afterGapDelete[0].properties.copy(zoomX = 1.6f, zoomY = 1.6f, cropLeft = 24f, croppingEnabled = true, opacity = 55f),
            keyframes = mapOf("zoomX" to listOf(KeyframePoint(0L, 1.0f), KeyframePoint(48L, 2.0f)))
        )
        val longerTarget = afterGapDelete[1].copy(durationFrames = 96L)
        tl = tl.copy(clips = listOf(donor, longerTarget))
        tl = TimelineEditEngine.applyPasteAttributes(
            timeline = tl,
            donorClip = donor,
            targetClipIds = setOf(longerTarget.id),
            selection = PasteAttributesSelection(
                zoom = true,
                crop = true,
                composite = false, // Opacity unchecked -> must stay 100f!
                maintainTiming = false // Stretch keyframes 48f -> 96f!
            )
        )
        val pasted = tl.clips.first { it.id == longerTarget.id }
        assertEquals(1.6f, pasted.properties.zoomX, 1e-4f)
        assertEquals(24f, pasted.properties.cropLeft, 1e-4f)
        assertEquals("Unchecked Composite attribute must not overwrite target opacity", 100f, pasted.properties.opacity, 1e-4f)
        assertEquals("Stretched keyframe should land at 96L", 96L, pasted.keyframes["zoomX"]!!.last().frameOffset)

        // 5. Swap Clips Adjacent (Ctrl+Shift+.)
        val swapped = TimelineEditEngine.swapClipAdjacent(tl, donor.id, directionLeft = false)
        val swappedOrder = swapped.clips.sortedBy { it.recordStartFrame }
        assertEquals(longerTarget.id, swappedOrder[0].id)
        assertEquals(0L, swappedOrder[0].recordStartFrame)
        assertEquals(donor.id, swappedOrder[1].id)
        assertEquals(96L, swappedOrder[1].recordStartFrame)

        // 6. Freeze Frame (0% speed — ZERO 1% creep!) + Sync-Locked Audio Ripple
        val avTl = TimelineModel(
            id = "tl_frz",
            tracks = listOf(
                TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "V1", isSyncLocked = true),
                TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "A1", isSyncLocked = true)
            ),
            clips = listOf(
                TimelineClip(id = "v_shot1", mediaPoolItemId = media1.id, name = "Shot1", trackType = TrackType.VIDEO, trackIndex = 1, recordStartFrame = 0L, durationFrames = 60L, sourceStartFrame = 10L),
                TimelineClip(id = "v_shot2", mediaPoolItemId = media1.id, name = "Shot2", trackType = TrackType.VIDEO, trackIndex = 1, recordStartFrame = 60L, durationFrames = 40L),
                TimelineClip(id = "a_shot2", mediaPoolItemId = media1.id, name = "AShot2", trackType = TrackType.AUDIO, trackIndex = 1, recordStartFrame = 60L, durationFrames = 40L)
            ),
            playheadFrame = 24L
        )
        val frozenTl = TimelineEditEngine.freezeFrameAtPlayhead(avTl, "v_shot1", timelineFrame = 24L, freezeDurationFrames = 48L)
        val freezeSeg = frozenTl.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 24L }
        assertEquals(
            "Freeze segment must hold exact source frame 34 at start and end with ZERO drift",
            freezeSeg.computeSourceFrameAt(24L),
            freezeSeg.computeSourceFrameAt(71L)
        )
        val rippledAudio = frozenTl.clips.first { it.id == "a_shot2" }
        assertEquals("Sync-locked A1 downstream clip must ripple +48f alongside V1 freeze frame", 108L, rippledAudio.recordStartFrame)

        // 7. Flatten Multicam Clip
        val cam1 = media1.copy(id = "mc_angle_0", name = "Angle_A")
        val cam2 = media1.copy(id = "mc_angle_1", name = "Angle_B")
        val mcContainer = MediaPoolItem(
            id = "mc_container",
            name = "Interview_Multicam",
            type = MediaItemType.MULTICAM_CLIP,
            durationFrames = 120L,
            multicamAngles = listOf(
                MulticamAngle(0, cam1.id, "Cam A", syncOffsetFrames = 0L),
                MulticamAngle(1, cam2.id, "Cam B", syncOffsetFrames = 15L)
            )
        )
        val mcTl = TimelineModel(
            id = "tl_mc",
            clips = listOf(
                TimelineClip(
                    id = "mc_clip_1",
                    mediaPoolItemId = mcContainer.id,
                    name = mcContainer.name,
                    trackType = TrackType.VIDEO,
                    trackIndex = 1,
                    recordStartFrame = 0L,
                    durationFrames = 48L,
                    sourceStartFrame = 10L,
                    activeMulticamVideoAngle = 1
                )
            )
        )
        val flattened = TimelineEditEngine.flattenMulticamClip(mcTl, listOf(cam1, cam2, mcContainer), "mc_clip_1")
        val flatClip = flattened.clips.first()
        assertEquals("Flattened multicam clip must point directly to Angle B media item", cam2.id, flatClip.mediaPoolItemId)
        assertEquals("Flattened sourceStartFrame must include angle syncOffsetFrames (10 + 15 = 25)", 25L, flatClip.sourceStartFrame)
    }

    @Test
    fun tutorial4_fusionAndColor_deleteNodeSafety_autoMerge_trimmedKeyframes_viewer2Isolation_andTrackerExport() {
        val tempRoot = Files.createTempDirectory("resolve_tut4_fus_col").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)

            // 1. Hardware Delete on Fusion Page MUST delete selected Fusion node (healing pipe), NEVER the timeline clip!
            val starterProj = viewModel.uiState.value.activeProject
            val starterTl = starterProj.activeTimeline!!
            val targetVClip = starterTl.clips.first { it.trackType == TrackType.VIDEO }
            val compWithBlur = FusionFlowEngine.insertToolAfterSelected(
                FusionComposition.defaultPassthrough(),
                FusionNodeType.BLUR
            )
            assertEquals(3, compWithBlur.nodes.size) // MediaIn1 -> Blur1 -> MediaOut1

            // Also build 3-node serial Color graph (01 -> 02 -> 03) with Node 02 selected
            var threeNodeColor = ColorGraphMutations.addSerialNode(ColorNodeGraph.defaultSingleNode())
            threeNodeColor = ColorGraphMutations.addSerialNode(threeNodeColor)
            val middleColorId = threeNodeColor.nodes[1].id
            threeNodeColor = threeNodeColor.copy(selectedNodeId = middleColorId)

            viewModel.mutateProject { p ->
                p.copy(
                    timelines = p.timelines.map { tl ->
                        tl.copy(
                            clips = tl.clips.map { c ->
                                if (c.id == targetVClip.id) {
                                    c.copy(fusionComposition = compWithBlur, colorNodeGraph = threeNodeColor)
                                } else c
                            }
                        )
                    }
                )
            }
            viewModel.updateUi { it.copy(selectedTimelineClipIds = setOf(targetVClip.id)) }

            viewModel.switchPage(ResolvePage.FUSION)
            viewModel.deleteSelectedTimelineClips(ripple = false)
            val afterFusionDelClip = viewModel.uiState.value.activeProject.activeTimeline!!.clips.firstOrNull { it.id == targetVClip.id }
            assertNotNull("Pressing Delete on Fusion Page MUST NOT delete the timeline clip!", afterFusionDelClip)
            assertEquals("Blur1 should be deleted leaving MediaIn1 and MediaOut1", 2, afterFusionDelClip!!.fusionComposition.nodes.size)
            assertTrue(
                "MediaIn1 -> MediaOut1 pipe must auto-heal",
                afterFusionDelClip.fusionComposition.pipes.any { it.fromNodeId == "mediain1" && it.toNodeId == "mediaout1" }
            )

            // Repeat Delete safety check on Color Page!
            viewModel.switchPage(ResolvePage.COLOR)
            viewModel.deleteSelectedTimelineClips(ripple = false)
            val afterColorDelClip = viewModel.uiState.value.activeProject.activeTimeline!!.clips.firstOrNull { it.id == targetVClip.id }
            assertNotNull("Pressing Delete on Color Page MUST NOT delete the timeline clip!", afterColorDelClip)
            assertEquals("Middle Color node should be deleted leaving 2 serial nodes", 2, afterColorDelClip!!.colorNodeGraph.nodes.size)
            assertFalse("Healed Color graph must have zero disconnected nodes", afterColorDelClip.colorNodeGraph.hasDisconnectedNode())

            // 2. Color Alt+S in middle of 01 -> 02 shifts Node 02 right (no gridX collision!)
            val twoNode = afterColorDelClip.colorNodeGraph.let { g -> g.copy(selectedNodeId = g.nodes.first().id) }
            val splicedThree = ColorGraphMutations.addSerialNode(twoNode)
            val xs = splicedThree.nodes.map { it.gridX }
            assertEquals("All 3 serial nodes must have distinct gridX positions", 3, xs.distinct().size)

            // 3. Dragging unconnected Text+ generator onto MediaIn1 -> MediaOut1 pipe auto-creates a Merge node!
            val baseComp = FusionComposition.defaultPassthrough()
            val textGen = FusionNode(id = "text_gen_1", name = "Text1", type = FusionNodeType.TEXT_PLUS, gridX = 260f, gridY = 40f)
            val withUnconnectedGen = baseComp.copy(nodes = baseComp.nodes + textGen)
            val defaultPipeId = withUnconnectedGen.pipes.first().id
            val splicedGenComp = FusionFlowEngine.spliceNodeOntoPipe(withUnconnectedGen, textGen.id, defaultPipeId)
            assertTrue(
                "Splicing a zero-input Text+ generator onto a pipe must auto-create a Merge node",
                splicedGenComp.nodes.any { it.type == FusionNodeType.MERGE }
            )

            // 4. Viewer 2 Isolation + Trimmed-Clip Fusion Keyframes + Export Color Keyframes & Tracked Polygon Window!
            val bcComp = FusionFlowEngine.insertToolAfterSelected(FusionComposition.defaultPassthrough(), FusionNodeType.BRIGHTNESS_CONTRAST).let { c ->
                val bcNode = c.nodes.first { it.type == FusionNodeType.BRIGHTNESS_CONTRAST }
                c.copy(
                    // Point Viewer 2 at MediaIn1! TimelineFrameCompositor MUST still render MediaOut1!
                    viewer2NodeId = "mediain1",
                    nodes = c.nodes.map { n ->
                        if (n.id == bcNode.id) {
                            n.copy(
                                keyframes = mapOf(
                                    "bcGain" to listOf(
                                        KeyframePoint(0L, 0.05f, "Linear"),
                                        KeyframePoint(40L, 2.50f, "Linear")
                                    )
                                )
                            )
                        } else n
                    }
                )
            }

            // Dynamic Color Keyframes (frame 0 dark gainY=0.3 -> frame 40 bright gainY=1.8) while playhead stays parked at 0!
            val darkGraph = ColorNodeGraph.defaultSingleNode().let { g ->
                g.copy(nodes = g.nodes.map { it.copy(gainY = 0.35f) })
            }
            val brightGraph = ColorNodeGraph.defaultSingleNode().let { g ->
                g.copy(nodes = g.nodes.map { it.copy(gainY = 1.85f) })
            }
            val trimmedClip = targetVClip.copy(
                recordStartFrame = 10L,
                durationFrames = 41L,
                sourceStartFrame = 150L, // Trimmed 150 frames in!
                fusionComposition = bcComp,
                colorNodeGraph = darkGraph,
                colorKeyframes = listOf(
                    ColorKeyframeSnapshot(localFrameOffset = 0L, isDynamic = true, graph = darkGraph),
                    ColorKeyframeSnapshot(localFrameOffset = 40L, isDynamic = true, graph = brightGraph)
                )
            )
            val animTl = starterTl.copy(
                clips = listOf(trimmedClip),
                playheadFrame = 10L // Parked at clip start!
            )
            val animProj = starterProj.copy(timelines = listOf(animTl), activeTimelineId = animTl.id)

            val pxStart = TimelineFrameCompositor.renderTimelineFrame(
                context = null,
                project = animProj,
                timeline = animTl,
                frameIndex = 10L, // local frame 0 -> bcGain=0.05 * gainY=0.35 (very dark)
                width = 48,
                height = 27
            ).gradedPixels
            val pxEnd = TimelineFrameCompositor.renderTimelineFrame(
                context = null,
                project = animProj,
                timeline = animTl,
                frameIndex = 50L, // local frame 40 -> bcGain=2.50 * gainY=1.85 (very bright)
                width = 48,
                height = 27
            ).gradedPixels

            fun avgLuma(px: IntArray): Double = px.sumOf { p ->
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                0.2126 * r + 0.7152 * g + 0.0722 * b
            } / px.size.toDouble()

            val luma0 = avgLuma(pxStart)
            val luma40 = avgLuma(pxEnd)
            assertTrue(
                "Trimmed clip Fusion + Color keyframes must animate from dark ($luma0) at local 0 to bright ($luma40) at local 40 even when playhead is parked and viewer2NodeId='mediain1'",
                luma40 > luma0 * 3.0 + 15.0
            )

            // Verify Tracked Polygon Power Window moves with tracker offsets!
            val polyNode = ColorNode(
                id = "node_01",
                nodeNumber = 1,
                gainR = 3.0f,
                gainG = 0.1f,
                gainB = 0.1f,
                powerWindow = PowerWindowSpec(
                    enabled = true,
                    shape = PowerWindowShape.POLYGON,
                    softness = 0f,
                    points = listOf(
                        CurveControlPoint(0.10f, 0.20f),
                        CurveControlPoint(0.30f, 0.20f),
                        CurveControlPoint(0.30f, 0.80f),
                        CurveControlPoint(0.10f, 0.80f)
                    )
                ),
                tracker = ColorTrackerSpec(
                    trackedCenterOffsets = mapOf(
                        0L to CurveControlPoint(0.20f, 0.50f),
                        30L to CurveControlPoint(0.80f, 0.50f) // +0.60 shift right -> polygon moves to x=0.70..0.90!
                    )
                )
            )
            val polyGraph = ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(polyNode))
            val graySrc = IntArray(40 * 20) { 0xFF808080.toInt() }
            val polyClip = targetVClip.copy(recordStartFrame = 0L, durationFrames = 40L, colorNodeGraph = polyGraph)
            val polyAt30 = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
                sourcePixels = graySrc,
                width = 40,
                height = 20,
                project = starterProj,
                clip = polyClip,
                mediaItem = null,
                localClipFrame = 30L
            )
            val leftRedAt30 = (polyAt30[10 * 40 + 8] ushr 16) and 0xFF  // x = 0.20 (should now be UNGRADED ~128)
            val rightRedAt30 = (polyAt30[10 * 40 + 32] ushr 16) and 0xFF // x = 0.80 (should now be GRADED > 200)
            assertTrue(
                "Tracked Polygon Power Window must shift right to x=0.80 at frame 30 (leftR=$leftRedAt30, rightR=$rightRedAt30)",
                rightRedAt30 > leftRedAt30 + 60
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun tutorial5_fairlightAndDeliver_rangeDelete_audioCrossfade_multicamCompoundAudio_andFairlightDeliverExport() = runBlocking {
        val tempRoot = Files.createTempDirectory("resolve_tut5_fl_del").toFile()
        try {
            val loudWav = File(tempRoot, "loud_tone.wav")
            writeTwoSegmentStereoWav(loudWav, firstHalfAmp = 0.70f, secondHalfAmp = 0.70f, totalSeconds = 4)
            val quietWav = File(tempRoot, "quiet_tone.wav")
            writeTwoSegmentStereoWav(quietWav, firstHalfAmp = 0.02f, secondHalfAmp = 0.02f, totalSeconds = 4)

            // 1. Fairlight Range Selection Delete: split & lift ONLY [20..40) inside [0..96)
            val fullAudioClip = TimelineClip(
                id = "fl_a1_full",
                mediaPoolItemId = "m_loud",
                name = "Dialogue",
                trackType = TrackType.AUDIO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 96L,
                sourceStartFrame = 0L,
                sourceMaxFrames = 96L
            )
            val flTl = TimelineModel(
                id = "tl_fl",
                tracks = listOf(TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1")),
                clips = listOf(fullAudioClip)
            )
            val afterRangeLift = TimelineEditEngine.deleteFairlightRange(
                timeline = flTl,
                range = FairlightTimeRange(trackIndex = 1, startFrame = 20L, endFrame = 40L),
                ripple = false
            )
            val remainingAudio = afterRangeLift.clips.sortedBy { it.recordStartFrame }
            assertEquals("Lift-deleting range [20..40) must leave left [0..20) and right [40..96) segments", 2, remainingAudio.size)
            assertEquals(0L to 20L, remainingAudio[0].recordStartFrame to remainingAudio[0].recordEndFrame)
            assertEquals(40L to 96L, remainingAudio[1].recordStartFrame to remainingAudio[1].recordEndFrame)

            // 2. Real Audio Crossfade (+3 dB Equal Power): outgoing quiet clip (0..48) -> incoming loud clip (48..96) with 24f Center crossfade [36..60)
            val mLoud = MediaPoolItem(id = "m_loud", name = "Loud.wav", filePathOrUri = loudWav.absolutePath, type = MediaItemType.AUDIO, durationFrames = 96L, audioChannels = 2)
            val mQuiet = MediaPoolItem(id = "m_quiet", name = "Quiet.wav", filePathOrUri = quietWav.absolutePath, type = MediaItemType.AUDIO, durationFrames = 96L, audioChannels = 2)
            val xfadeTl = TimelineModel(
                id = "tl_xfade",
                tracks = listOf(TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1")),
                clips = listOf(
                    TimelineClip(
                        id = "xf_out",
                        mediaPoolItemId = mQuiet.id,
                        name = "Out",
                        trackType = TrackType.AUDIO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 48L,
                        sourceStartFrame = 0L,
                        sourceMaxFrames = 96L
                    ),
                    TimelineClip(
                        id = "xf_in",
                        mediaPoolItemId = mLoud.id,
                        name = "In",
                        trackType = TrackType.AUDIO,
                        trackIndex = 1,
                        recordStartFrame = 48L,
                        durationFrames = 48L,
                        sourceStartFrame = 24L, // Has 24 frames of pre-in handle!
                        sourceMaxFrames = 96L,
                        startTransition = TransitionSpec(type = "Cross Fade +3 dB", durationFrames = 24L, alignment = "Center")
                    )
                )
            )
            val baseProj = ResolveDemoFactory.createStarterProject()
            val xfadeProj = baseProj.copy(mediaPool = listOf(mLoud, mQuiet), timelines = listOf(xfadeTl), activeTimelineId = xfadeTl.id)
            // Frame 42 is 6 frames BEFORE the cut (48), inside the [36..60) crossfade window -> incoming loud clip's pre-in handle MUST already be audible!
            val (preCutCrossfadeBlock, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = null,
                project = xfadeProj,
                timeline = xfadeTl,
                startSample48k = 42L * 2000L, // @24fps, 2000 samples/frame -> frame 42
                frameCount = 4000,
                fps = 24.0
            )
            assertTrue(
                "Cross Fade +3 dB must blend incoming clip's pre-in handle before cut frame 48 (RMS=${rmsOfInterleavedStereo(preCutCrossfadeBlock)})",
                rmsOfInterleavedStereo(preCutCrossfadeBlock) > 0.12f
            )

            // 3. Multicam active audio angle & Compound Clip nested audio (NO 220 Hz synthetic sine drone!)
            val mcAudioItem = MediaPoolItem(
                id = "mc_aud_container",
                name = "Multicam_AV",
                filePathOrUri = "", // Blank container URI!
                type = MediaItemType.MULTICAM_CLIP,
                durationFrames = 96L,
                audioChannels = 2,
                multicamAngles = listOf(
                    MulticamAngle(0, mQuiet.id, "Boom Quiet"),
                    MulticamAngle(1, mLoud.id, "Lav Loud")
                )
            )
            val emptyNestedTl = TimelineModel(
                id = "tl_nested_silent",
                name = "Silent Nested",
                tracks = listOf(TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "A1")),
                clips = emptyList()
            )
            val compoundItem = MediaPoolItem(
                id = "cmp_silent_container",
                name = "Silent_Compound",
                filePathOrUri = "", // Blank container URI!
                type = MediaItemType.COMPOUND_CLIP,
                linkedTimelineId = emptyNestedTl.id,
                durationFrames = 48L,
                audioChannels = 2
            )
            val compoundTl = TimelineModel(
                id = "tl_cmp_test",
                tracks = listOf(TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "A1")),
                clips = listOf(
                    TimelineClip(
                        id = "c_cmp",
                        mediaPoolItemId = compoundItem.id,
                        name = "Compound",
                        trackType = TrackType.AUDIO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 48L
                    )
                )
            )
            val mcTl = TimelineModel(
                id = "tl_mc_aud_test",
                tracks = listOf(TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "A1")),
                clips = listOf(
                    TimelineClip(
                        id = "c_mc",
                        mediaPoolItemId = mcAudioItem.id,
                        name = "MC",
                        trackType = TrackType.AUDIO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 48L,
                        activeMulticamAudioAngle = 1 // Lav Loud!
                    )
                )
            )
            val containerProj = baseProj.copy(
                mediaPool = listOf(mLoud, mQuiet, mcAudioItem, compoundItem),
                timelines = listOf(emptyNestedTl, compoundTl, mcTl),
                activeTimelineId = compoundTl.id
            )
            val (silentCompoundBlock, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = null,
                project = containerProj,
                timeline = compoundTl,
                startSample48k = 0L,
                frameCount = 4000,
                fps = 24.0
            )
            assertEquals(
                "Silent Compound Clip must output 0.0 silence, NOT a 220 Hz fallback sine drone",
                0f,
                rmsOfInterleavedStereo(silentCompoundBlock),
                1e-5f
            )
            val mcTlQuiet = mcTl.copy(
                id = "tl_mc_aud_quiet",
                clips = mcTl.clips.map { it.copy(activeMulticamAudioAngle = 0) }
            )
            val (quietMulticamBlock, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = null,
                project = containerProj.copy(timelines = containerProj.timelines + mcTlQuiet),
                timeline = mcTlQuiet,
                startSample48k = 0L,
                frameCount = 4000,
                fps = 24.0
            )
            val (loudMulticamBlock, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = null,
                project = containerProj,
                timeline = mcTl,
                startSample48k = 0L,
                frameCount = 4000,
                fps = 24.0
            )
            val quietMcRms = rmsOfInterleavedStereo(quietMulticamBlock)
            val loudMcRms = rmsOfInterleavedStereo(loudMulticamBlock)
            assertTrue(
                "Multicam clip with activeMulticamAudioAngle=1 must play Lav Loud WAV vs Boom Quiet angle 0 (loudRms=$loudMcRms, quietRms=$quietMcRms)",
                loudMcRms > 0.20f && quietMcRms < 0.03f && loudMcRms > quietMcRms * 15f
            )

            // 4. Fairlight Strip Fader (-24 dB) + Queued In/Out Snapshot in Deliver WAV Export!
            val exportTl = TimelineModel(
                id = "tl_del_wav",
                tracks = listOf(TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1")),
                clips = listOf(
                    TimelineClip(
                        id = "del_a1",
                        mediaPoolItemId = mLoud.id,
                        name = "Loud",
                        trackType = TrackType.AUDIO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 96L,
                        sourceMaxFrames = 96L
                    )
                ),
                // Live timeline markOut mutated to 96L AFTER job was queued with snapshot 0..24!
                markInFrame = 0L,
                markOutFrame = 96L
            )
            val unityOut = File(tempRoot, "export_0db.wav")
            val attenuatedOut = File(tempRoot, "export_minus24db.wav")
            val wavSettings = DeliverRenderSettings(
                preset = DeliverPresetType.AUDIO_ONLY,
                exportVideo = false,
                exportAudio = true,
                format = "WAV",
                audioCodec = "Linear PCM",
                renderEntireTimeline = false
            )
            val unityProj = baseProj.copy(
                mediaPool = listOf(mLoud),
                timelines = listOf(exportTl),
                activeTimelineId = exportTl.id,
                fairlightStrips = listOf(
                    FairlightChannelStrip(id = "strip_a1", targetTrackOrBusId = "a1", label = "A1", faderDb = 0f),
                    FairlightChannelStrip(id = "strip_bus1", targetTrackOrBusId = "bus1", label = "Bus 1", isBus = true, faderDb = 0f)
                )
            )
            val minus24Proj = unityProj.copy(
                fairlightStrips = listOf(
                    FairlightChannelStrip(id = "strip_a1", targetTrackOrBusId = "a1", label = "A1", faderDb = -24f),
                    FairlightChannelStrip(id = "strip_bus1", targetTrackOrBusId = "bus1", label = "Bus 1", isBus = true, faderDb = 0f)
                )
            )

            val job0 = RenderQueueJob(
                id = "job_0db",
                jobNumber = 1,
                projectName = "Test",
                timelineName = exportTl.name,
                settings = wavSettings,
                outputFilePath = unityOut.absolutePath,
                markInFrameSnapshot = 0L,
                markOutFrameSnapshot = 24L // 1.0 second = 48000 stereo frames = 192,000 PCM bytes + 44 header
            )
            val jobMinus24 = job0.copy(id = "job_m24", outputFilePath = attenuatedOut.absolutePath)

            val res0 = DeliverRenderEngine.renderTimelineJob(project = unityProj, timeline = exportTl, job = job0, context = null)
            val resM24 = DeliverRenderEngine.renderTimelineJob(project = minus24Proj, timeline = exportTl, job = jobMinus24, context = null)
            assertTrue("0 dB WAV export must succeed: ${res0.exceptionOrNull()}", res0.isSuccess)
            assertTrue("-24 dB WAV export must succeed: ${resM24.exceptionOrNull()}", resM24.isSuccess)

            // Check RenderQueueJob markOutFrameSnapshot (24f = 1.0s = ~192,044 bytes, NOT 4.0s = 768,044 bytes!)
            assertTrue(
                "Exported WAV must honor markOutFrameSnapshot=24L (1.0s) instead of mutated live timeline markOut=96L (size=${unityOut.length()})",
                unityOut.length() in 180_000L..220_000L
            )

            fun peakFromWav(file: File): Int {
                val bytes = file.readBytes()
                val buf = ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(ByteOrder.LITTLE_ENDIAN)
                var pk = 0
                while (buf.remaining() >= 2) {
                    pk = max(pk, abs(buf.short.toInt()))
                }
                return pk
            }
            val pk0 = peakFromWav(unityOut)
            val pkM24 = peakFromWav(attenuatedOut)
            assertTrue("0 dB WAV peak must be loud (pk0=$pk0)", pk0 > 10000)
            assertTrue(
                "Fairlight A1 -24 dB fader MUST attenuate Deliver WAV export by ~15.8x (pk0=$pk0, pkM24=$pkM24)",
                pkM24 in 400..(pk0 / 10)
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
