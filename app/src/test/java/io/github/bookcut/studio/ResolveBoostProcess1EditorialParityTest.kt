/**
 * BookCut Studio — Timeline Editorial Operations, Ripple Sync, Speed Ramps & Freeze-Frame Test File.
 *
 * 日本語:
 * BookCut Studio のタイムライン編集（リップル削除・リップシンク保持・速度ランプ・フリーズフレーム）検証テストファイル。
 */
package io.github.bookcut.studio

import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TrimOperation
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Editorial engine verification suite testing ripple deletion across spanning music beds, timeline
 * In/Out range Lift vs Extract, unlinked ripple trim lip-sync preservation, Place-on-Top layer stacking,
 * multi-track append, per-segment speed ramps, boundary freeze frames, single-step gesture undo,
 * Cut viewer source/timeline toggle, and Paste Attributes video fade scaling.
 *
 * 日本語:
 * タイムライン編集エンジンの詳細動作検証スイート。
 * BGM トラックを跨ぐリップル削除、範囲指定リフト／エクストラクト、非リンクリップルトリム時のリップシンク維持、
 * 最上位トラック配置（Place on Top）、セグメント別スピードランプ、境界フリーズフレーム、ドラッグ操作の単一 Undo 記録、
 * および属性ペースト時のビデオフェード反映を検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResolveBoostProcess1EditorialParityTest {

    @Test
    fun boostWf1_rippleDeleteOverSpanningMusicBed_andTimelineRangeLiftAndExtract() {
        val baseTl = TimelineModel(
            id = "tl_bgm",
            name = "Dialogue Over BGM",
            tracks = listOf(
                TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1", isAutoSelect = true, isSyncLocked = true),
                TimelineTrack("a1", TrackType.AUDIO, 1, "Dialogue", isAutoSelect = true, isSyncLocked = true),
                TimelineTrack("a2", TrackType.AUDIO, 2, "Music Bed", isAutoSelect = false, isSyncLocked = true)
            ),
            clips = listOf(
                TimelineClip("v1_1", "m1", "Shot1", TrackType.VIDEO, 1, 0L, 40L, 0L, 120L, linkedClipId = "a1_1"),
                TimelineClip("a1_1", "m1", "Shot1", TrackType.AUDIO, 1, 0L, 40L, 0L, 120L, linkedClipId = "v1_1"),
                TimelineClip("v1_2", "m2", "Shot2", TrackType.VIDEO, 1, 40L, 40L, 0L, 120L, linkedClipId = "a1_2"),
                TimelineClip("a1_2", "m2", "Shot2", TrackType.AUDIO, 1, 40L, 40L, 0L, 120L, linkedClipId = "v1_2"),
                TimelineClip("v1_3", "m3", "Shot3", TrackType.VIDEO, 1, 80L, 40L, 0L, 120L, linkedClipId = "a1_3"),
                TimelineClip("a1_3", "m3", "Shot3", TrackType.AUDIO, 1, 80L, 40L, 0L, 120L, linkedClipId = "v1_3"),
                TimelineClip("bgm_1", "m_bgm", "BGM", TrackType.AUDIO, 2, 0L, 500L, 0L, 500L)
            )
        )

        // 1. Ripple-deleting Shot 2 (40..80) MUST ripple Shot 3 to 40..80 even though BGM (0..500) spans across [40..80)!
        val afterRipple = TimelineEditEngine.deleteSelectedClips(
            timeline = baseTl,
            clipIds = setOf("v1_2", "a1_2"),
            rippleDelete = true
        )
        val shot3V = afterRipple.clips.first { it.id == "v1_3" }
        val shot3A = afterRipple.clips.first { it.id == "a1_3" }
        val bgm = afterRipple.clips.first { it.id == "bgm_1" }
        assertEquals("Shot 3 V1 must ripple left to frame 40 over spanning BGM!", 40L, shot3V.recordStartFrame)
        assertEquals("Shot 3 A1 must ripple left to frame 40 in lockstep with V1!", 40L, shot3A.recordStartFrame)
        assertEquals("Spanning BGM on A2 must remain intact at 0..500", 500L, bgm.durationFrames)

        // 2. Lift [20..60] on Auto-Selected tracks (V1+A1, leaving A2 BGM untouched!)
        val afterLift = TimelineEditEngine.liftOrExtractTimelineRange(
            timeline = afterRipple.copy(markInFrame = 20L, markOutFrame = 60L),
            rangeStart = 20L,
            rangeEnd = 60L,
            rippleExtract = false
        )
        val remShot3V = afterLift.clips.first { it.name == "Shot3" && it.trackType == TrackType.VIDEO }
        val remShot3A = afterLift.clips.first { it.name == "Shot3" && it.trackType == TrackType.AUDIO }
        assertEquals(60L, remShot3V.recordStartFrame)
        assertEquals(remShot3A.id, remShot3V.linkedClipId)

        // 3. Extract (Ripple Delete) [20..60] closes the 40f gap so Shot3 remnant lands at frame 20!
        val afterExtract = TimelineEditEngine.liftOrExtractTimelineRange(
            timeline = afterRipple.copy(
                markInFrame = 20L,
                markOutFrame = 60L,
                markers = listOf(MarkerModel(frameId = 70L, color = "Blue", name = "PostCue"))
            ),
            rangeStart = 20L,
            rangeEnd = 60L,
            rippleExtract = true
        )
        val extShot3V = afterExtract.clips.first { it.name == "Shot3" && it.trackType == TrackType.VIDEO }
        val extShot3A = afterExtract.clips.first { it.name == "Shot3" && it.trackType == TrackType.AUDIO }
        assertEquals("Extract [20..60] must pull remnant at 60 left to 20!", 20L, extShot3V.recordStartFrame)
        assertEquals("Extract [20..60] must keep V1 and A1 synchronized at 20!", 20L, extShot3A.recordStartFrame)
        assertEquals("Downstream marker at 70 must ripple left by 40 to 30!", 30L, afterExtract.markers.first().frameId)
    }

    @Test
    fun boostWf1_unlinkedRippleTrimPreservesLipSync_placeOnTopAboveAllLayers_andAppendAcrossTracks() {
        val m1 = MediaPoolItem(id = "m1", name = "Cam1.mp4", type = MediaItemType.VIDEO, durationFrames = 240L, fps = 24.0, audioChannels = 2)
        val m2 = MediaPoolItem(id = "m2", name = "Cam2.mp4", type = MediaItemType.VIDEO, durationFrames = 240L, fps = 24.0, audioChannels = 2)
        val tl = TimelineModel(
            id = "tl_jcut_t",
            name = "Trim Mode J-Cut",
            tracks = listOf(
                TimelineTrack("v1", TrackType.VIDEO, 1, "V1"),
                TimelineTrack("v2", TrackType.VIDEO, 2, "V2"),
                TimelineTrack("v3", TrackType.VIDEO, 3, "V3"),
                TimelineTrack("a1", TrackType.AUDIO, 1, "A1")
            ),
            clips = listOf(
                TimelineClip("c1_v", m1.id, "C1", TrackType.VIDEO, 1, 0L, 120L, 0L, 240L, linkedClipId = "c1_a"),
                TimelineClip("c1_a", m1.id, "C1", TrackType.AUDIO, 1, 0L, 120L, 0L, 240L, linkedClipId = "c1_v"),
                TimelineClip("c2_v", m2.id, "C2", TrackType.VIDEO, 1, 120L, 100L, 24L, 240L, linkedClipId = "c2_a"),
                TimelineClip("c2_a", m2.id, "C2", TrackType.AUDIO, 1, 120L, 100L, 24L, 240L, linkedClipId = "c2_v"),
                TimelineClip("c3_top", m1.id, "OverlayV3", TrackType.VIDEO, 3, 0L, 300L, 0L, 300L)
            ),
            playheadFrame = 10L
        )

        // 1. Alt+Drag RIPPLE_START (-15f) on c2_a in Trim Mode MUST create a J-cut (c2_a: 105..220, src=9) WITHOUT desyncing c2_v!
        val jCutTl = TimelineEditEngine.trimClip(
            timeline = tl,
            clipId = "c2_a",
            operation = TrimOperation.RIPPLE_START,
            deltaFrames = -15L,
            trimLinked = false
        )
        val c2v = jCutTl.clips.first { it.id == "c2_v" }
        val c2a = jCutTl.clips.first { it.id == "c2_a" }
        assertEquals("J-cut audio head must move left to 105", 105L, c2a.recordStartFrame)
        assertEquals("Video cut must remain at 120", 120L, c2v.recordStartFrame)
        assertEquals(
            "At frame 120, c2_v and c2_a MUST play the exact same source frame (24) — zero lip-sync drift!",
            c2v.computeSourceFrameAt(120L),
            c2a.computeSourceFrameAt(120L)
        )

        // 2. Place on Top (F12) at playhead=10 where V1 and V3 are occupied (V2 empty) MUST place on V4 above V3!
        val onTopTl = TimelineEditEngine.executeEdit(
            timeline = jCutTl,
            mediaItem = m2.copy(markInFrame = 0L, markOutFrame = 48L),
            action = EditActionType.PLACE_ON_TOP_F12,
            targetVideoTrack = 1,
            targetAudioTrack = 1,
            projectFps = 24.0
        )
        val placedTop = onTopTl.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 10L }
        assertEquals("F12 Place on Top must place on V4 above occupied V3 (not hidden on V2)!", 4, placedTop.trackIndex)

        // 3. Append at End (Shift+F12) MUST append at 300 (after V3's 0..300 clip), never overwriting V3!
        val appendedTl = TimelineEditEngine.executeEdit(
            timeline = onTopTl,
            mediaItem = m2.copy(markInFrame = 0L, markOutFrame = 24L),
            action = EditActionType.APPEND_AT_END_SHIFT_F12,
            targetVideoTrack = 1,
            targetAudioTrack = 1,
            projectFps = 24.0
        )
        val appVid = appendedTl.clips.maxByOrNull { it.recordStartFrame }!!
        assertEquals("Shift+F12 Append must start at timeline max end (300)!", 300L, appVid.recordStartFrame)
    }

    @Test
    fun boostWf1_perSegmentSpeedRamp_andBoundaryFreezeFramePreservesLinkedSync() {
        val baseTl = TimelineModel(
            id = "tl_retime",
            name = "Retime Ramp",
            tracks = listOf(
                TimelineTrack("v1", TrackType.VIDEO, 1, "V1"),
                TimelineTrack("a1", TrackType.AUDIO, 1, "A1")
            ),
            clips = listOf(
                TimelineClip("v1", "m1", "Action", TrackType.VIDEO, 1, 0L, 120L, 0L, 240L, linkedClipId = "a1"),
                TimelineClip("a1", "m1", "Action", TrackType.AUDIO, 1, 0L, 120L, 0L, 240L, linkedClipId = "v1")
            )
        )

        // Add two linear Speed Points at 40 and 80 (both 100% -> 3 segments of 40 source frames each!)
        val withPt1 = TimelineEditEngine.addOrUpdateSpeedPoint(baseTl, "v1", 40L, 100f, smoothRamp = false)
        val withPt2 = TimelineEditEngine.addOrUpdateSpeedPoint(withPt1, "v1", 80L, 100f, smoothRamp = false)

        // Retime ONLY middle segment (segmentIndex = 1: source 40..80) to 400% -> middle segment becomes 10 frames (40..50), total = 90f!
        val ramped = TimelineEditEngine.retimeSpeedSegment(
            timeline = withPt2,
            clipId = "v1",
            segmentIndex = 1,
            newSpeedPercent = 400f,
            rippleTimeline = false,
            retimeLinked = true
        )
        val rv = ramped.clips.first { it.id == "v1" }
        val ra = ramped.clips.first { it.id == "a1" }
        assertEquals("Total duration must shrink from 120 to 90 (40 + 10 + 40)", 90L, rv.durationFrames)
        assertEquals("Linked A1 duration must match V1 (90)", 90L, ra.durationFrames)
        assertEquals("Second speed point must shift from 80 to 50 to stay anchored to source frame 80!", 50L, rv.speedPoints[1].timelineOffsetFrames)
        assertEquals("End of clip must still reach source frame 119!", 119L, rv.computeSourceFrameAt(89L))

        // Boundary Freeze Frame at timelineFrame = 0L (recordStartFrame) must insert 48f freeze AND shift both V1 & A1 to 48!
        val frozenAtStart = TimelineEditEngine.insertFreezeFrameSegment(
            timeline = baseTl,
            clipId = "v1",
            timelineFrame = 0L,
            freezeDurationFrames = 48L
        )
        val movingV = frozenAtStart.clips.first { it.id == "v1" }
        val movingA = frozenAtStart.clips.first { it.id == "a1" }
        val frzClip = frozenAtStart.clips.first { it.id != "v1" && it.trackType == TrackType.VIDEO }
        assertEquals(0L, frzClip.recordStartFrame)
        assertEquals(48L, frzClip.durationFrames)
        assertEquals(0f, frzClip.properties.speedPercent, 0.001f)
        assertEquals("Moving V1 must shift right to 48", 48L, movingV.recordStartFrame)
        assertEquals("Linked A1 must ALSO shift right to 48 keeping 100% lip-sync!", 48L, movingA.recordStartFrame)
    }

    @Test
    fun boostWf1_liveGestureSingleUndo_cutViewerToggleQ_andPasteAttributesVideoFades() {
        val tmpRoot = Files.createTempDirectory("boost_wf1_vm").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)

            // 1. Q on Cut Page toggles cutViewerMode between Timeline and Source Clip!
            assertEquals(ResolvePage.CUT, vm.uiState.value.currentPage)
            assertEquals("Timeline", vm.uiState.value.cutViewerMode)
            vm.toggleEditViewerFocus()
            assertEquals("Source Clip", vm.uiState.value.cutViewerMode)
            vm.toggleEditViewerFocus()
            assertEquals("Timeline", vm.uiState.value.cutViewerMode)

            // 2. Continuous drag gesture (20 live frame steps) must undo in ONE single Ctrl+Z!
            val tlBefore = vm.uiState.value.activeProject.activeTimeline!!
            val clipId = tlBefore.clips.first { it.trackType == TrackType.VIDEO }.id
            val origStart = tlBefore.clips.first { it.id == clipId }.recordStartFrame

            vm.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
            for (step in 1..20) {
                vm.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(
                        timelines = p.timelines.map { t ->
                            if (t.id != tlBefore.id) t else TimelineEditEngine.nudgeClips(t, setOf(clipId), 1L, expandLinked = true)
                        }
                    )
                }
            }
            vm.endContinuousProjectGesture("Dragged Clip +20f")
            assertEquals(origStart + 20L, vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == clipId }.recordStartFrame)

            // Single undo MUST revert all 20 frames at once!
            vm.undo()
            assertEquals(
                "Single Undo must revert the entire 20-step continuous drag gesture back to origStart!",
                origStart,
                vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == clipId }.recordStartFrame
            )

            // 3. Paste Attributes from V1 (fadeIn=18) + A1 (fadeIn=0) must preserve V2 video fadeIn=18!
            val pasteTl = TimelineModel(
                id = "tl_pa",
                name = "Paste Fades",
                tracks = listOf(TimelineTrack("v1", TrackType.VIDEO, 1, "V1"), TimelineTrack("a1", TrackType.AUDIO, 1, "A1")),
                clips = listOf(
                    TimelineClip("dv", "m1", "DonorV", TrackType.VIDEO, 1, 0L, 60L, properties = TimelineClipProperties(fadeInFrames = 18L, opacity = 85f)),
                    TimelineClip("da", "m1", "DonorA", TrackType.AUDIO, 1, 0L, 60L, properties = TimelineClipProperties(fadeInFrames = 0L, audioVolumeDb = -3f)),
                    TimelineClip("tv", "m2", "TargetV", TrackType.VIDEO, 1, 60L, 60L),
                    TimelineClip("ta", "m2", "TargetA", TrackType.AUDIO, 1, 60L, 60L)
                )
            )
            val dv = pasteTl.clips.first { it.id == "dv" }
            val da = pasteTl.clips.first { it.id == "da" }
            val pasted = TimelineEditEngine.applyPasteAttributes(
                timeline = pasteTl,
                donorClip = dv,
                audioDonorClip = da,
                targetClipIds = setOf("tv", "ta"),
                selection = PasteAttributesSelection(composite = true, audioVolume = true)
            )
            assertEquals("Target Video clip must receive DonorV's 18f video fade!", 18L, pasted.clips.first { it.id == "tv" }.properties.fadeInFrames)
            assertEquals("Target Audio clip must receive DonorA's 0f audio fade and -3dB volume!", 0L, pasted.clips.first { it.id == "ta" }.properties.fadeInFrames)
            assertEquals(-3f, pasted.clips.first { it.id == "ta" }.properties.audioVolumeDb, 0.01f)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }
}
