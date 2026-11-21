/**
 * BookCut Studio — NLE Three/Four-Point Edit Rules, Trim Math, Audio Biquad/LUFS & Checksum/Deliver Test File.
 *
 * 日本語:
 * BookCut Studio の 3 点／4 点編集規則・トリム演算・オーディオ EQ／BS.1770 ラウドネス・チェックサム／Deliver 単体テストファイル。
 */
package io.github.bookcut.studio.engine.nle

import io.github.bookcut.studio.core.model.AppliedEffectInstance
import io.github.bookcut.studio.core.model.CloneChecksumType
import io.github.bookcut.studio.core.model.EqFilterShape
import io.github.bookcut.studio.core.model.FairlightChannelStrip
import io.github.bookcut.studio.core.model.FairlightDynamicsSettings
import io.github.bookcut.studio.core.model.FairlightEqBand
import io.github.bookcut.studio.core.model.FairlightStageBlock
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.PhotoDeliverSettings
import io.github.bookcut.studio.core.model.PhotoExportFormatType
import io.github.bookcut.studio.core.model.PhotoExportScaleMode
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.MediaCloneChecksumEngine
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic unit test suite for `TimelineEditEngine`, `FairlightDspEngine`, `MediaCloneChecksumEngine`,
 * and `DeliverRenderEngine`, verifying 4-point edit precedence, Fit-to-Fill & Ripple Overwrite, backtimed
 * 3-point edits, Sync-Lock & Track-Lock invariants, Cut Smart Insert / Place-on-Top / Close-Up / Source
 * Overwrite, single-active-subtitle-track rule, Blade/Lift/Ripple/Gaps/Timecode shorthand, Resize/Ripple/
 * Roll/Slip/Slide trims, 6-band EQ & Dynamics curves, BS.1770-4 loudness, `XXHash64`/`.mhl` checksums,
 * and `.drp` / `FCPXML` / `EDL` / `SRT` / Photo 6-mode scaling exports.
 *
 * 日本語:
 * NLE 編集エンジン・オーディオ DSP・クローンチェックサム・Deliver 書き出しエンジンの単体テストスイート。
 * 4 点編集優先規則、Fit to Fill・リップル上書き、バックタイム 3 点編集、シンクロック／トラックロック保護条件、
 * Cut ページのスマート挿入・クローズアップ・ソース上書き、単一アクティブ字幕トラック制約、ブレード・ギャップ削除、
 * 各種トリム（リサイズ／リップル／ロール／スリップ／スライド）、EQ・ダイナミクス応答と BS.1770-4 ラウドネス、
 * 純 Kotlin `XXHash64` と `.mhl` マニフェスト生成、および `.drp`／`FCPXML`／`EDL`／`SRT`／写真スケール出力を検証します。
 */
class NleAudioDeliverEngineTest {

    // =========================================================================
    // 1. NLE 3-POINT & 4-POINT PRECEDENCE & EDITORIAL ACTIONS
    // =========================================================================

    @Test
    fun fourPointPrecedence_insertAndOverwrite_timelineDurationWinsAndIgnoresSourceOut() {
        val baseClip = TimelineClip(
            id = "base_v1",
            mediaPoolItemId = "mp_base",
            name = "Base_Shot.mov",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 120L,
            sourceStartFrame = 0L,
            sourceMaxFrames = 500L
        )
        val fourPointTimeline = TimelineModel(
            id = "tl_4pt",
            clips = listOf(baseClip),
            markInFrame = 20L,
            markOutFrame = 60L, // 40 frames on timeline
            playheadFrame = 0L
        )
        val fourPointSource = MediaPoolItem(
            id = "mp_src",
            name = "Incoming_B_Roll.mov",
            type = MediaItemType.VIDEO,
            durationFrames = 200L,
            markInFrame = 10L,
            markOutFrame = 90L // 80 frames marked in source (ignored for standard 4-point!)
        )

        // OVERWRITE (F10): Timeline [20..60) wins -> 40f duration starting from sourceIn=10, total timeline stays 120f
        val overwritten = TimelineEditEngine.executeEdit(
            timeline = fourPointTimeline,
            mediaItem = fourPointSource,
            action = EditActionType.OVERWRITE_F10
        )
        val owIncomingV1 = overwritten.clips.firstOrNull {
            it.trackType == TrackType.VIDEO && it.mediaPoolItemId == "mp_src"
        }
        assertNotNull(owIncomingV1)
        assertEquals(20L, owIncomingV1!!.recordStartFrame)
        assertEquals(40L, owIncomingV1.durationFrames)
        assertEquals(10L, owIncomingV1.sourceStartFrame)
        assertEquals(120L, overwritten.clips.filter { it.trackType == TrackType.VIDEO }.maxOf { it.recordEndFrame })

        // INSERT (F9): Timeline [20..60) wins -> 40f inserted at 20, splitting base [0..120) -> [0..20) + [60..160)
        val inserted = TimelineEditEngine.executeEdit(
            timeline = fourPointTimeline,
            mediaItem = fourPointSource,
            action = EditActionType.INSERT_F9
        )
        val insIncomingV1 = inserted.clips.firstOrNull {
            it.trackType == TrackType.VIDEO && it.mediaPoolItemId == "mp_src"
        }
        assertNotNull(insIncomingV1)
        assertEquals(20L, insIncomingV1!!.recordStartFrame)
        assertEquals(40L, insIncomingV1.durationFrames)
        assertEquals(10L, insIncomingV1.sourceStartFrame)
        assertEquals(160L, inserted.clips.filter { it.trackType == TrackType.VIDEO }.maxOf { it.recordEndFrame })
    }

    @Test
    fun fourPointExceptions_fitToFillRetimesSpeed_andRippleOverwriteShiftsDownstream() {
        val c1 = TimelineClip(
            id = "c1",
            mediaPoolItemId = "m1",
            name = "Shot_1",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 50L
        )
        val c2 = TimelineClip(
            id = "c2",
            mediaPoolItemId = "m2",
            name = "Shot_2",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 50L,
            durationFrames = 50L
        )
        val tl = TimelineModel(
            id = "tl_exc",
            clips = listOf(c1, c2),
            markInFrame = 10L,
            markOutFrame = 30L // 20f timeline slot
        )
        val src = MediaPoolItem(
            id = "mp_action",
            name = "Action_Clip.mov",
            type = MediaItemType.VIDEO,
            durationFrames = 240L,
            markInFrame = 15L,
            markOutFrame = 75L // 60f source range
        )

        // FIT TO FILL (Shift+F11): 60f source squeezed into 20f timeline slot -> 300% speed!
        val fitResult = TimelineEditEngine.executeEdit(
            timeline = tl,
            mediaItem = src,
            action = EditActionType.FIT_TO_FILL_SHIFT_F11
        )
        val fitClip = fitResult.clips.first { it.trackType == TrackType.VIDEO && it.mediaPoolItemId == "mp_action" }
        assertEquals(10L, fitClip.recordStartFrame)
        assertEquals(20L, fitClip.durationFrames)
        assertEquals(15L, fitClip.sourceStartFrame)
        assertEquals(300.0f, fitClip.properties.speedPercent, 0.01f)

        // RIPPLE OVERWRITE (Shift+F10): Replaces 20f slot [10..30) with 60f source at 100% speed, rippling downstream +40f!
        val rippleOwResult = TimelineEditEngine.executeEdit(
            timeline = tl,
            mediaItem = src,
            action = EditActionType.RIPPLE_OVERWRITE_SHIFT_F10
        )
        val rowClip = rippleOwResult.clips.first { it.trackType == TrackType.VIDEO && it.mediaPoolItemId == "mp_action" }
        val shiftedC2 = rippleOwResult.clips.first { it.id == "c2" }
        assertEquals(10L, rowClip.recordStartFrame)
        assertEquals(60L, rowClip.durationFrames)
        assertEquals(100.0f, rowClip.properties.speedPercent, 0.01f)
        assertEquals(90L, shiftedC2.recordStartFrame) // 50 + (60 - 20) = 90
        assertEquals(140L, shiftedC2.recordEndFrame)
    }

    @Test
    fun threePointBacktimedEdits_sourceBacktimeAndTimelineBacktime() {
        val emptyTlOutOnly = TimelineModel(
            id = "tl_bt1",
            markInFrame = null,
            markOutFrame = 100L
        )
        val srcBounded = MediaPoolItem(
            id = "mp_bt1",
            name = "BacktimeSrc.mov",
            type = MediaItemType.VIDEO_ONLY,
            durationFrames = 200L,
            markInFrame = 20L,
            markOutFrame = 70L // 50f
        )
        val res1 = TimelineEditEngine.executeEdit(
            timeline = emptyTlOutOnly,
            mediaItem = srcBounded,
            action = EditActionType.OVERWRITE_F10
        )
        val clip1 = res1.clips.single()
        assertEquals(50L, clip1.recordStartFrame) // 100 - 50
        assertEquals(50L, clip1.durationFrames)
        assertEquals(20L, clip1.sourceStartFrame)

        val tlBounded = TimelineModel(
            id = "tl_bt2",
            markInFrame = 10L,
            markOutFrame = 40L // 30f
        )
        val srcOutOnly = MediaPoolItem(
            id = "mp_bt2",
            name = "BacktimeTl.mov",
            type = MediaItemType.VIDEO_ONLY,
            durationFrames = 200L,
            markInFrame = null,
            markOutFrame = 90L
        )
        val res2 = TimelineEditEngine.executeEdit(
            timeline = tlBounded,
            mediaItem = srcOutOnly,
            action = EditActionType.OVERWRITE_F10
        )
        val clip2 = res2.clips.single()
        assertEquals(10L, clip2.recordStartFrame)
        assertEquals(30L, clip2.durationFrames)
        assertEquals(60L, clip2.sourceStartFrame) // 90 - 30
    }

    @Test
    fun insertSyncLockAndTrackLockInvariants_bridgingClipProtectedWhenSyncLockOff() {
        val tracks = listOf(
            TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "Video 1", isSyncLocked = true),
            TimelineTrack(id = "v2", type = TrackType.VIDEO, index = 2, name = "Video 2", isLocked = true, isSyncLocked = true),
            TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1", isSyncLocked = true),
            TimelineTrack(id = "a2", type = TrackType.AUDIO, index = 2, name = "Music Bed", isSyncLocked = false)
        )
        val v1Clip = TimelineClip(id = "v1_c", name = "V1", trackType = TrackType.VIDEO, trackIndex = 1, recordStartFrame = 0L, durationFrames = 200L)
        val v2Locked = TimelineClip(id = "v2_c", name = "LockedWatermark", trackType = TrackType.VIDEO, trackIndex = 2, recordStartFrame = 0L, durationFrames = 200L)
        val a2Music = TimelineClip(id = "a2_c", name = "MusicBed", trackType = TrackType.AUDIO, trackIndex = 2, recordStartFrame = 0L, durationFrames = 200L)

        val tl = TimelineModel(
            id = "tl_locks",
            tracks = tracks,
            clips = listOf(v1Clip, v2Locked, a2Music),
            playheadFrame = 50L
        )
        val insertMedia = MediaPoolItem(
            id = "mp_ins",
            name = "InsertCut.mov",
            type = MediaItemType.VIDEO,
            durationFrames = 40L
        )

        val resSyncOff = TimelineEditEngine.executeEdit(
            timeline = tl,
            mediaItem = insertMedia,
            action = EditActionType.INSERT_F9,
            targetVideoTrack = 1,
            targetAudioTrack = 1
        )
        // Music bed on A2 (Sync Lock OFF) MUST NOT be split or shifted!
        val a2ClipsAfter = resSyncOff.clips.filter { it.trackType == TrackType.AUDIO && it.trackIndex == 2 }
        assertEquals(1, a2ClipsAfter.size)
        assertEquals(0L, a2ClipsAfter.single().recordStartFrame)
        assertEquals(200L, a2ClipsAfter.single().durationFrames)

        // Locked V2 track MUST NOT be split or shifted!
        val v2ClipsAfter = resSyncOff.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 2 }
        assertEquals(1, v2ClipsAfter.size)
        assertEquals(200L, v2ClipsAfter.single().durationFrames)

        // Now turn Sync Lock ON for A2 -> bridging music bed splits and ripples right by +40f!
        val tlSyncOn = tl.copy(
            tracks = tl.tracks.map { if (it.id == "a2") it.copy(isSyncLocked = true) else it }
        )
        val resSyncOn = TimelineEditEngine.executeEdit(
            timeline = tlSyncOn,
            mediaItem = insertMedia,
            action = EditActionType.INSERT_F9,
            targetVideoTrack = 1,
            targetAudioTrack = 1
        )
        val a2Split = resSyncOn.clips
            .filter { it.trackType == TrackType.AUDIO && it.trackIndex == 2 }
            .sortedBy { it.recordStartFrame }
        assertEquals(2, a2Split.size)
        assertEquals(0L, a2Split[0].recordStartFrame)
        assertEquals(50L, a2Split[0].durationFrames)
        assertEquals(90L, a2Split[1].recordStartFrame)
        assertEquals(150L, a2Split[1].durationFrames)
    }

    @Test
    fun cutPageSmartInsert_placeOnTopFiveFrameSnap_closeUp_sourceOverwrite_andReplace() {
        val v1a = TimelineClip(
            id = "v1a",
            mediaPoolItemId = "mp_interview",
            name = "Interview_A",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 100L
        )
        val v1b = TimelineClip(
            id = "v1b",
            mediaPoolItemId = "mp_interview2",
            name = "Interview_B",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 100L,
            durationFrames = 100L
        )
        val baseTl = TimelineModel(
            id = "tl_cut",
            startTimecode = "01:00:00:00",
            clips = listOf(v1a, v1b),
            playheadFrame = 82L // Nearest cut on Track 1 is 100L!
        )
        val bRoll = MediaPoolItem(
            id = "mp_broll",
            name = "BRoll.mov",
            type = MediaItemType.VIDEO_ONLY,
            durationFrames = 50L
        )

        // 1. SMART_INSERT snaps to cut 100L without splitting v1a!
        val smartRes = TimelineEditEngine.executeEdit(
            timeline = baseTl,
            mediaItem = bRoll,
            action = EditActionType.SMART_INSERT
        )
        val smartInserted = smartRes.clips.first { it.mediaPoolItemId == "mp_broll" }
        assertEquals(100L, smartInserted.recordStartFrame)
        assertEquals(50L, smartInserted.durationFrames)
        assertEquals(100L, smartRes.clips.first { it.id == "v1a" }.durationFrames)
        assertEquals(150L, smartRes.clips.first { it.id == "v1b" }.recordStartFrame)

        // 2. PLACE_ON_TOP (F12) 5-frame proximity rule: playhead=96 (4f away <= 5) snaps to 100; playhead=90 (10f away > 5) stays 90!
        val potSnapped = TimelineEditEngine.executeEdit(
            timeline = baseTl.copy(playheadFrame = 96L),
            mediaItem = bRoll,
            action = EditActionType.PLACE_ON_TOP_F12
        )
        val potClipSnap = potSnapped.clips.first { it.mediaPoolItemId == "mp_broll" }
        assertEquals(2, potClipSnap.trackIndex)
        assertEquals(100L, potClipSnap.recordStartFrame)

        val potUnsnapped = TimelineEditEngine.executeEdit(
            timeline = baseTl.copy(playheadFrame = 90L),
            mediaItem = bRoll,
            action = EditActionType.PLACE_ON_TOP_F12
        )
        val potClipRaw = potUnsnapped.clips.first { it.mediaPoolItemId == "mp_broll" }
        assertEquals(2, potClipRaw.trackIndex)
        assertEquals(90L, potClipRaw.recordStartFrame)

        // 3. CLOSE_UP creates Video Track 2 with 1.5x zoom above playhead!
        val interviewMedia = MediaPoolItem(
            id = "mp_interview",
            name = "Interview_A.mov",
            type = MediaItemType.VIDEO,
            durationFrames = 200L
        )
        val closeUpRes = TimelineEditEngine.executeEdit(
            timeline = baseTl.copy(playheadFrame = 30L),
            mediaItem = interviewMedia,
            action = EditActionType.CLOSE_UP
        )
        val cuClip = closeUpRes.clips.first { it.trackType == TrackType.VIDEO && it.trackIndex == 2 }
        assertEquals(30L, cuClip.recordStartFrame)
        assertEquals(70L, cuClip.durationFrames) // Remainder of v1a [30..100)
        assertEquals(30L, cuClip.sourceStartFrame)
        assertEquals(1.5f, cuClip.properties.zoomX, 0.001f)
        assertEquals(1.5f, cuClip.properties.zoomY, 0.001f)

        // 4. SOURCE_OVERWRITE: overlapping timecode places synced cutaway on V2; non-overlapping is strict NO-OP!
        val syncedBCam = MediaPoolItem(
            id = "mp_bcam_ok",
            name = "BCam_Synced.mov",
            type = MediaItemType.VIDEO_ONLY,
            startTc = "01:00:02:00", // Frame 48 relative to 01:00:00:00 @ 24fps
            durationFrames = 72L
        )
        val srcOwOk = TimelineEditEngine.executeEdit(
            timeline = baseTl,
            mediaItem = syncedBCam,
            action = EditActionType.SOURCE_OVERWRITE,
            projectFps = 24.0
        )
        val bCamPlaced = srcOwOk.clips.firstOrNull { it.mediaPoolItemId == "mp_bcam_ok" }
        assertNotNull(bCamPlaced)
        assertEquals(2, bCamPlaced!!.trackIndex)
        assertEquals(48L, bCamPlaced.recordStartFrame)
        assertEquals(72L, bCamPlaced.durationFrames)

        val disjointBCam = syncedBCam.copy(id = "mp_bcam_disjoint", startTc = "03:00:00:00")
        val srcOwNoOp = TimelineEditEngine.executeEdit(
            timeline = baseTl,
            mediaItem = disjointBCam,
            action = EditActionType.SOURCE_OVERWRITE,
            projectFps = 24.0
        )
        assertEquals(baseTl, srcOwNoOp)

        // 5. REPLACE (F11) syncs sourcePlayheadFrame to timeline playheadFrame & APPEND_AT_END places at tail
        val repMedia = MediaPoolItem(id = "mp_rep", name = "Replace.mov", type = MediaItemType.VIDEO_ONLY, durationFrames = 240L)
        val repRes = TimelineEditEngine.executeEdit(
            timeline = baseTl.copy(playheadFrame = 25L), // 25f into v1a [0..100)
            mediaItem = repMedia,
            sourcePlayheadFrame = 60L,
            action = EditActionType.REPLACE_F11
        )
        val replacedV1a = repRes.clips.first { it.mediaPoolItemId == "mp_rep" }
        assertEquals(0L, replacedV1a.recordStartFrame)
        assertEquals(100L, replacedV1a.durationFrames)
        assertEquals(35L, replacedV1a.sourceStartFrame) // 60 - 25 = 35

        val appendedRes = TimelineEditEngine.executeEdit(
            timeline = baseTl.copy(playheadFrame = 10L),
            mediaItem = bRoll,
            action = EditActionType.APPEND_AT_END_SHIFT_F12
        )
        val appendedClip = appendedRes.clips.first { it.mediaPoolItemId == "mp_broll" }
        assertEquals(200L, appendedClip.recordStartFrame)
    }

    // =========================================================================
    // 2. SINGLE ACTIVE SUBTITLE TRACK INVARIANT
    // =========================================================================

    @Test
    fun singleActiveSubtitleTrackInvariant_enablingOneDisablesAllOthers() {
        var tl = TimelineModel(id = "tl_subs") // st1 enabled by default
        tl = TimelineEditEngine.addTrack(tl, TrackType.SUBTITLE) // st2
        tl = TimelineEditEngine.addTrack(tl, TrackType.SUBTITLE) // st3

        val subTracksInitial = tl.tracks.filter { it.type == TrackType.SUBTITLE }
        assertEquals(3, subTracksInitial.size)
        assertEquals(listOf("st1"), subTracksInitial.filter { it.isEnabled }.map { it.id })

        // Enable st2 -> st1 MUST automatically disable!
        tl = TimelineEditEngine.toggleTrackEnabled(tl, "st2")
        assertEquals(
            listOf("st2"),
            tl.tracks.filter { it.type == TrackType.SUBTITLE && it.isEnabled }.map { it.id }
        )

        // Enable st3 -> st2 MUST automatically disable!
        tl = TimelineEditEngine.toggleTrackEnabled(tl, "st3")
        assertEquals(
            listOf("st3"),
            tl.tracks.filter { it.type == TrackType.SUBTITLE && it.isEnabled }.map { it.id }
        )

        // Toggling st3 off leaves 0 enabled subtitle tracks (permitted: max 1 active)
        tl = TimelineEditEngine.toggleTrackEnabled(tl, "st3")
        assertTrue(tl.tracks.filter { it.type == TrackType.SUBTITLE && it.isEnabled }.isEmpty())
    }

    // =========================================================================
    // 3. BLADE SPLIT, RIPPLE VS LIFT DELETE, TRIM OPS & TIMECODE SHORTHAND
    // =========================================================================

    @Test
    fun bladeSplit_liftVsRippleDelete_deleteAllGaps_andTimecodeShorthand() {
        val project = ResolveDemoFactory.createStarterProject()
        val starterTl = project.activeTimeline!!

        // Blade split at frame 48 across Auto-Select tracks
        val splitTl = TimelineEditEngine.bladeSplitAtFrame(starterTl, frame = 48L)
        val v1Clips = splitTl.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }.sortedBy { it.recordStartFrame }
        assertEquals(3, v1Clips.size)
        assertEquals(0L to 48L, v1Clips[0].recordStartFrame to v1Clips[0].recordEndFrame)
        assertEquals(48L to 120L, v1Clips[1].recordStartFrame to v1Clips[1].recordEndFrame)
        assertEquals(48L, v1Clips[1].sourceStartFrame)
        assertEquals(120L to 216L, v1Clips[2].recordStartFrame to v1Clips[2].recordEndFrame)

        // Lift Delete (rippleDelete = false) leaves gap [48..120)
        val midV1 = v1Clips[1]
        val midA1 = splitTl.clips.first { it.trackType == TrackType.AUDIO && it.recordStartFrame == 48L }
        val lifted = TimelineEditEngine.deleteSelectedClips(
            timeline = splitTl,
            clipIds = setOf(midV1.id, midA1.id),
            rippleDelete = false
        )
        val tailAfterLift = lifted.clips.first { it.id == "tl_clip_v1_2" }
        assertEquals(120L, tailAfterLift.recordStartFrame)

        // Delete All Gaps closes full-vertical gap [48..120) -> shifts [120..216) left by 72f to [48..144)
        // (first remove subtitle bridging or note subtitle tracks are excluded from editorial gap islands)
        val gapsClosed = TimelineEditEngine.deleteAllGaps(lifted)
        assertEquals(48L, gapsClosed.clips.first { it.id == "tl_clip_v1_2" }.recordStartFrame)

        // Ripple Delete (rippleDelete = true) on linked V1+A1 pair [48..120) ripples downstream ONCE (-72f -> 48L)!
        val rippled = TimelineEditEngine.deleteSelectedClips(
            timeline = splitTl,
            clipIds = setOf(midV1.id, midA1.id),
            rippleDelete = true
        )
        assertEquals(48L, rippled.clips.first { it.id == "tl_clip_v1_2" }.recordStartFrame)
        assertEquals(48L, rippled.clips.first { it.id == "tl_clip_a1_2" }.recordStartFrame)

        // Timecode "." = "00" shorthand
        assertEquals(360L, TimecodeUtils.parseTimecodeToFrames("15.", 24.0)) // 00:00:15:00 @ 24fps
        assertEquals(1440L, TimecodeUtils.parseTimecodeToFrames("1..", 24.0)) // 00:01:00:00 @ 24fps
        assertEquals("00:00:15:00", TimecodeUtils.framesToTimecode(360L, 24.0, "00:00:00:00"))
    }

    @Test
    fun trimOperations_resizeRippleRollSlipSlide_andMoveClip() {
        val c1 = TimelineClip(
            id = "c1",
            name = "A",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 100L,
            sourceStartFrame = 20L,
            sourceMaxFrames = 400L
        )
        val c2 = TimelineClip(
            id = "c2",
            name = "B",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 100L,
            durationFrames = 100L,
            sourceStartFrame = 40L,
            sourceMaxFrames = 400L
        )
        val c3 = TimelineClip(
            id = "c3",
            name = "C",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 200L,
            durationFrames = 60L,
            sourceStartFrame = 30L,
            sourceMaxFrames = 400L
        )
        val tl = TimelineModel(id = "tl_trim", clips = listOf(c1, c2, c3))

        // RESIZE_START (+15f on c1 -> [15..100), srcStart=35, c2 unchanged at 100)
        val rStart = TimelineEditEngine.trimClip(tl, "c1", TrimOperation.RESIZE_START, 15L)
        val rStartC1 = rStart.clips.first { it.id == "c1" }
        assertEquals(15L, rStartC1.recordStartFrame)
        assertEquals(85L, rStartC1.durationFrames)
        assertEquals(35L, rStartC1.sourceStartFrame)
        assertEquals(100L, rStart.clips.first { it.id == "c2" }.recordStartFrame)

        // RESIZE_END (-20f on c1 -> [0..80), c2 unchanged at 100)
        val rEnd = TimelineEditEngine.trimClip(tl, "c1", TrimOperation.RESIZE_END, -20L)
        assertEquals(80L, rEnd.clips.first { it.id == "c1" }.durationFrames)
        assertEquals(100L, rEnd.clips.first { it.id == "c2" }.recordStartFrame)

        // RIPPLE_START (+10f on c1 -> [0..90), srcStart=30, c2 shifts left to 90)
        val ripStart = TimelineEditEngine.trimClip(tl, "c1", TrimOperation.RIPPLE_START, 10L)
        assertEquals(90L, ripStart.clips.first { it.id == "c1" }.durationFrames)
        assertEquals(30L, ripStart.clips.first { it.id == "c1" }.sourceStartFrame)
        assertEquals(90L, ripStart.clips.first { it.id == "c2" }.recordStartFrame)

        // RIPPLE_END (+25f on c1 -> [0..125), c2 shifts right to 125, c3 shifts right to 225)
        val ripEnd = TimelineEditEngine.trimClip(tl, "c1", TrimOperation.RIPPLE_END, 25L)
        assertEquals(125L, ripEnd.clips.first { it.id == "c1" }.durationFrames)
        assertEquals(125L, ripEnd.clips.first { it.id == "c2" }.recordStartFrame)
        assertEquals(225L, ripEnd.clips.first { it.id == "c3" }.recordStartFrame)

        // ROLL (+15f on c1/c2 cut -> c1=[0..115), c2=[115..200) srcStart=55, c3 unchanged at 200!)
        val rolled = TimelineEditEngine.trimClip(tl, "c1", TrimOperation.ROLL, 15L)
        assertEquals(115L, rolled.clips.first { it.id == "c1" }.durationFrames)
        val rolledC2 = rolled.clips.first { it.id == "c2" }
        assertEquals(115L, rolledC2.recordStartFrame)
        assertEquals(85L, rolledC2.durationFrames)
        assertEquals(55L, rolledC2.sourceStartFrame)
        assertEquals(200L, rolled.clips.first { it.id == "c3" }.recordStartFrame)

        // SLIP (+12f right drag on c2 -> position [100..200) unchanged, media shifts right so sourceStartFrame 40 -> 28)
        val slipped = TimelineEditEngine.trimClip(tl, "c2", TrimOperation.SLIP, 12L)
        val slippedC2 = slipped.clips.first { it.id == "c2" }
        assertEquals(100L, slippedC2.recordStartFrame)
        assertEquals(100L, slippedC2.durationFrames)
        assertEquals(28L, slippedC2.sourceStartFrame)

        // SLIDE (+10f on c2 -> c1=[0..110), c2=[110..210) src=40, c3=[210..260) src=40; total end stays 260!)
        val slid = TimelineEditEngine.trimClip(tl, "c2", TrimOperation.SLIDE, 10L)
        assertEquals(110L, slid.clips.first { it.id == "c1" }.durationFrames)
        assertEquals(110L, slid.clips.first { it.id == "c2" }.recordStartFrame)
        assertEquals(40L, slid.clips.first { it.id == "c2" }.sourceStartFrame)
        assertEquals(210L, slid.clips.first { it.id == "c3" }.recordStartFrame)
        assertEquals(50L, slid.clips.first { it.id == "c3" }.durationFrames)
        assertEquals(260L, slid.clips.maxOf { it.recordEndFrame })

        // moveClip onto Track 2 & findNearestEditPoint
        val moved = TimelineEditEngine.moveClip(tl, "c2", newStartFrame = 40L, newTrackIndex = 2)
        val movedC2 = moved.clips.first { it.id == "c2" }
        assertEquals(2, movedC2.trackIndex)
        assertEquals(40L, movedC2.recordStartFrame)
        assertEquals(100L, TimelineEditEngine.findNearestEditPoint(tl, fromFrame = 50L, forward = true))
        assertEquals(100L, TimelineEditEngine.findNearestEditPoint(tl, fromFrame = 150L, forward = false))
    }

    // =========================================================================
    // 4. FAIRLIGHT 6-BAND EQ, DYNAMICS, REORDERABLE FX/DY/EQ & BS.1770-4 LUFS
    // =========================================================================

    @Test
    fun fairlightEqCurve_dynamicsCurve_reorderableSignalFlow_andBs1770Loudness() {
        // 1. 6-Band Parametric EQ analytical transfer response
        val defaultBands = FairlightChannelStrip.defaultSixBands()
        assertEquals(0.0f, FairlightDspEngine.computeEqCurveDb(defaultBands, 1000f), 0.05f)

        val boostedBell = listOf(
            FairlightEqBand(1, enabled = true, shape = EqFilterShape.HPF_12, frequencyHz = 180f, qFactor = 0.707f),
            FairlightEqBand(3, enabled = true, shape = EqFilterShape.BELL, frequencyHz = 1000f, gainDb = 9.0f, qFactor = 2.0f),
            FairlightEqBand(6, enabled = true, shape = EqFilterShape.LPF_12, frequencyHz = 12000f, qFactor = 0.707f)
        )
        assertTrue(FairlightDspEngine.computeEqCurveDb(boostedBell, 30f) < -20.0f)
        assertEquals(9.0f, FairlightDspEngine.computeEqCurveDb(boostedBell, 1000f), 0.25f)
        assertTrue(FairlightDspEngine.computeEqCurveDb(boostedBell, 20000f) < -6.0f)

        // 2. Dynamics transfer curve (Gate -> Compressor -> Limiter -> Make-Up)
        val dynOff = FairlightDynamicsSettings(enabled = false)
        assertEquals(-12.0f, FairlightDspEngine.computeDynamicsOutputDb(dynOff, -12.0f), 0.001f)

        val dynComp = FairlightDynamicsSettings(
            enabled = true,
            gateEnabled = true,
            gateThresholdDb = -40f,
            gateRangeDb = 24f,
            compressorEnabled = true,
            compThresholdDb = -20f,
            compRatio = 4.0f,
            limiterEnabled = true,
            limiterThresholdDb = -1.0f,
            makeUpGainDb = 2.0f
        )
        // Input -8 dBFS -> 12 dB above -20 threshold -> -20 + 12/4 = -17 dB -> +2 dB makeup = -15 dB
        assertEquals(-15.0f, FairlightDspEngine.computeDynamicsOutputDb(dynComp, -8.0f), 0.01f)
        // Input -50 dBFS -> 10 dB below -40 gate threshold -> full 24 dB gate range attenuation + 2 dB makeup = -72 dB
        assertEquals(-72.0f, FairlightDspEngine.computeDynamicsOutputDb(dynComp, -50.0f), 0.01f)
        // Limiter brickwall ceiling check (0 dBFS with no comp & 0 makeup -> clamped at -1.0 dBFS)
        val dynLimOnly = FairlightDynamicsSettings(
            enabled = true,
            compressorEnabled = false,
            limiterEnabled = true,
            limiterThresholdDb = -1.0f
        )
        assertEquals(-1.0f, FairlightDspEngine.computeDynamicsOutputDb(dynLimOnly, 0.0f), 0.01f)

        // 3. Reorderable FX -> DY -> EQ vs FX -> EQ -> DY non-linear stage order verification
        val sr = 48000
        val frames = 4800
        val testTone = FloatArray(frames * 2)
        val ampMinus12 = 10.0.pow(-12.0 / 20.0).toFloat()
        for (i in 0 until frames) {
            val s = (ampMinus12 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat()
            testTone[i * 2] = s
            testTone[i * 2 + 1] = s
        }

        val stripDyThenEq = FairlightChannelStrip(
            id = "s1",
            targetTrackOrBusId = "a1",
            label = "Audio 1",
            inserts = listOf(
                AppliedEffectInstance(
                    id = "fx1",
                    effectId = "gain",
                    displayName = "Gain",
                    category = "Audio FX",
                    parameters = mapOf("gainDb" to 0.0f)
                )
            ),
            dynamics = FairlightDynamicsSettings(
                enabled = true,
                compressorEnabled = false,
                limiterEnabled = true,
                limiterThresholdDb = -6.0f,
                compAttackMs = 0.1f,
                compReleaseMs = 20.0f
            ),
            eqEnabled = true,
            eqBands = listOf(
                FairlightEqBand(3, enabled = true, shape = EqFilterShape.BELL, frequencyHz = 1000f, gainDb = 12.0f, qFactor = 1.0f)
            ),
            panX = 0.0f,
            faderDb = 0.0f
        )
        // Reorder EQ (index 2) before DYNAMICS (index 1) -> [INSERT_FX, EQ, DYNAMICS]
        val stripEqThenDy = FairlightDspEngine.reorderStageBlock(stripDyThenEq, fromIndex = 2, toIndex = 1)
        assertEquals(
            listOf(FairlightStageBlock.INSERT_FX, FairlightStageBlock.EQ, FairlightStageBlock.DYNAMICS),
            stripEqThenDy.effectsOrder
        )

        val outDyThenEq = FairlightDspEngine.processStereoBuffer(testTone, sr, stripDyThenEq)
        val outEqThenDy = FairlightDspEngine.processStereoBuffer(testTone, sr, stripEqThenDy)
        val steadyPeakDyEq = (frames / 2 until frames).maxOf { abs(outDyThenEq[it * 2]) }
        val steadyPeakEqDy = (frames / 2 until frames).maxOf { abs(outEqThenDy[it * 2]) }
        // When EQ (+12dB) runs AFTER -6dB Limiter, output exceeds when Limiter catches the +12dB EQ boost!
        assertTrue("Expected DY->EQ peak ($steadyPeakDyEq) > EQ->DY peak ($steadyPeakEqDy)", steadyPeakDyEq > steadyPeakEqDy * 1.4f)

        // Polarity invert, hard-left pan, and -100 dB (-inf) fader mute
        val hardLeftInverted = FairlightChannelStrip(
            id = "s_pan",
            targetTrackOrBusId = "a1",
            label = "PanTest",
            polarityInverted = true,
            eqEnabled = false,
            panX = -1.0f,
            faderDb = 0.0f
        )
        val panOut = FairlightDspEngine.processStereoBuffer(floatArrayOf(0.5f, 0.5f), sr, hardLeftInverted)
        assertEquals(-0.5f, panOut[0], 0.001f)
        assertEquals(0.0f, panOut[1], 0.001f)

        val mutedOut = FairlightDspEngine.processStereoBuffer(
            floatArrayOf(0.8f, 0.8f),
            sr,
            hardLeftInverted.copy(faderDb = -100.0f)
        )
        assertEquals(0.0f, mutedOut[0], 0.0001f)
        assertEquals(0.0f, mutedOut[1], 0.0001f)

        // 4. ITU-R BS.1770-4 K-weighted Loudness & True Peak calibration (997 Hz @ -14 dBFS stereo -> ~ -14.0 LUFS)
        val lufsFrames = sr * 4 // 4 seconds
        val sineMinus14 = FloatArray(lufsFrames * 2)
        val ampMinus14 = 10.0.pow(-14.0 / 20.0)
        for (i in 0 until lufsFrames) {
            val v = (ampMinus14 * sin(2.0 * PI * 997.0 * i / sr)).toFloat()
            sineMinus14[i * 2] = v
            sineMinus14[i * 2 + 1] = v
        }
        val meter = FairlightDspEngine.analyzeLoudnessBs1770(sineMinus14, sr)
        assertEquals(-14.0f, meter.integratedLufs, 0.35f)
        assertEquals(-14.0f, meter.momentaryLufs, 0.35f)
        assertEquals(-14.0f, meter.shortTermLufs, 0.35f)
        assertEquals(-14.0f, meter.truePeakDbtp, 0.25f)

        val silenceMeter = FairlightDspEngine.analyzeLoudnessBs1770(FloatArray(sr * 2), sr)
        assertEquals(-70.0f, silenceMeter.integratedLufs, 0.01f)
    }

    // =========================================================================
    // 5. CLONE CHECKSUM ENGINE & DELIVER INTERCHANGE / PHOTO / RENDER ENGINE
    // =========================================================================

    @Test
    fun checksumEngine_verifiesStandardVectorsAndPureKotlinXxHash64AndMhlXml() {
        val crcInput = "123456789".toByteArray(Charsets.US_ASCII)
        val abcInput = "abc".toByteArray(Charsets.US_ASCII)
        val emptyInput = ByteArray(0)

        assertEquals("", MediaCloneChecksumEngine.computeChecksum(crcInput, CloneChecksumType.NONE))
        assertEquals("cbf43926", MediaCloneChecksumEngine.computeChecksum(crcInput, CloneChecksumType.CRC32))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", MediaCloneChecksumEngine.computeChecksum(abcInput, CloneChecksumType.MD5))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", MediaCloneChecksumEngine.computeChecksum(abcInput, CloneChecksumType.SHA1))
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            MediaCloneChecksumEngine.computeChecksum(abcInput, CloneChecksumType.SHA256)
        )
        assertEquals(128, MediaCloneChecksumEngine.computeChecksum(abcInput, CloneChecksumType.SHA512).length)

        // Official xxHash64 (seed = 0) empty vector + multi-stripe (>= 64B) avalanche verification
        assertEquals("ef46db3751d8e999", MediaCloneChecksumEngine.computeChecksum(emptyInput, CloneChecksumType.XXHASH64))
        val stripeBufA = ByteArray(96) { idx -> (idx * 7 + 3).toByte() }
        val stripeBufB = stripeBufA.copyOf().also { it[65] = (it[65].toInt() xor 0x01).toByte() }
        val xxhA = MediaCloneChecksumEngine.computeChecksum(stripeBufA, CloneChecksumType.XXHASH64)
        val xxhB = MediaCloneChecksumEngine.computeChecksum(stripeBufB, CloneChecksumType.XXHASH64)
        assertEquals(16, xxhA.length)
        assertNotEquals(xxhA, xxhB)

        val mhl = MediaCloneChecksumEngine.buildMhlXml("A001_C001 & R&D.braw", 4096L, CloneChecksumType.XXHASH64, xxhA)
        assertTrue(mhl.contains("<hashlist version=\"1.1\">"))
        assertTrue(mhl.contains("<file>A001_C001 &amp; R&amp;D.braw</file>"))
        assertTrue(mhl.contains("<xxhash64>$xxhA</xxhash64>"))
    }

    @Test
    fun deliverEngine_drpRoundTrip_fcpxmlEdlSrt_sixPhotoScaleModes_andRenderJob() = runTest {
        val project = ResolveDemoFactory.createStarterProject()
        val timeline = project.activeTimeline!!

        // 1. .drp Project JSON round-trip
        val drp = DeliverRenderEngine.serializeProjectDrp(project)
        val restored = DeliverRenderEngine.deserializeProjectDrp(drp)
        assertEquals(project.name, restored.name)
        assertEquals(project.mediaPool.size, restored.mediaPool.size)
        assertEquals(timeline.clips.size, restored.activeTimeline!!.clips.size)

        // 2. FCPXML v1.10, CMX 3600 EDL, and SRT Subtitle exports
        val fcpxml = DeliverRenderEngine.exportTimelineFcpxml(project, timeline)
        assertTrue(fcpxml.contains("<fcpxml version=\"1.10\">"))
        assertTrue(fcpxml.contains("<spine>"))
        assertTrue(fcpxml.contains("<caption"))

        val edl = DeliverRenderEngine.exportTimelineCmx3600Edl(project, timeline)
        assertTrue(edl.contains("TITLE: Timeline 1"))
        assertTrue(edl.contains("FCM: NON-DROP FRAME"))
        assertTrue(edl.contains("D    012")) // 12-frame Cross Dissolve on Shot 2
        assertTrue(edl.contains("* LOC:"))

        val srt = DeliverRenderEngine.exportTimelineSubtitlesSrt(timeline, 24.0)
        assertTrue(srt.contains("1\n00:00:00,500 --> 00:00:04,000"))
        assertTrue(srt.contains("BookCut Studio — Google Book OS"))

        // Verify SRT export strictly obeys the Single Active Subtitle Track invariant
        val tlWithSt2 = TimelineEditEngine.toggleTrackEnabled(
            TimelineEditEngine.addTrack(timeline, TrackType.SUBTITLE),
            "st2"
        ).let { t ->
            t.copy(
                clips = t.clips + TimelineClip(
                    id = "tl_clip_st2_1",
                    name = "Spanish Sub",
                    trackType = TrackType.SUBTITLE,
                    trackIndex = 2,
                    recordStartFrame = 24L,
                    durationFrames = 48L,
                    properties = TimelineClipProperties(textContent = "Bienvenido a BookCut Studio")
                )
            )
        }
        val srtSt2 = DeliverRenderEngine.exportTimelineSubtitlesSrt(tlWithSt2, 24.0)
        assertTrue(srtSt2.contains("Bienvenido a BookCut Studio"))
        assertFalse(srtSt2.contains("BookCut Studio — Google Book OS"))

        // 3. All 6 PhotoExportScaleModes on 6000x4000 (3:2, 24 MP) sensor
        assertEquals(
            6000 to 4000,
            DeliverRenderEngine.computePhotoExportDimensions(
                6000, 4000, PhotoDeliverSettings(scaleMode = PhotoExportScaleMode.ORIGINAL)
            )
        )
        assertEquals(
            1620 to 1080,
            DeliverRenderEngine.computePhotoExportDimensions(
                6000, 4000, PhotoDeliverSettings(scaleMode = PhotoExportScaleMode.WIDTH_AND_HEIGHT, scaleWidth = 1920, scaleHeight = 1080)
            )
        )
        assertEquals(
            1620 to 1080,
            DeliverRenderEngine.computePhotoExportDimensions(
                6000, 4000, PhotoDeliverSettings(scaleMode = PhotoExportScaleMode.SHORT_SIDE, scaleShortSide = 1080)
            )
        )
        assertEquals(
            3000 to 2000,
            DeliverRenderEngine.computePhotoExportDimensions(
                6000, 4000, PhotoDeliverSettings(scaleMode = PhotoExportScaleMode.LONG_SIDE, scaleLongSide = 3000)
            )
        )
        assertEquals(
            1500 to 1000,
            DeliverRenderEngine.computePhotoExportDimensions(
                6000, 4000, PhotoDeliverSettings(scaleMode = PhotoExportScaleMode.PERCENTAGE, scalePercent = 25)
            )
        )
        assertEquals(
            3000 to 2000,
            DeliverRenderEngine.computePhotoExportDimensions(
                6000, 4000, PhotoDeliverSettings(scaleMode = PhotoExportScaleMode.MEGAPIXELS, scaleMegapixels = 6.0f)
            )
        )

        // 4. Photo still file export (verifies headless PNG output & PNG magic header)
        val tmpDir = Files.createTempDirectory("resolve_deliver_test").toFile()
        try {
            val photoOut = java.io.File(tmpDir, "RAW_Sunset_DNG.png")
            val srcPixels = IntArray(64 * 48) { 0xFF336699.toInt() }
            val okPhoto = DeliverRenderEngine.exportPhotoBitmapToFile(
                argbPixels = srcPixels,
                width = 64,
                height = 48,
                settings = PhotoDeliverSettings(
                    format = PhotoExportFormatType.PNG,
                    scaleMode = PhotoExportScaleMode.PERCENTAGE,
                    scalePercent = 50
                ),
                outputFile = photoOut
            )
            assertTrue(okPhoto)
            assertTrue(photoOut.exists() && photoOut.length() > 32L)
            val pngMagic = photoOut.readBytes().take(4)
            assertEquals(listOf(0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte()), pngMagic)

            // 5. Timeline Video Render Queue Job (In/Out Range [12..20) + Companion SRT sidecar)
            val rangedTl = timeline.copy(markInFrame = 12L, markOutFrame = 20L)
            val mp4File = java.io.File(tmpDir, "Timeline_1_Master.mp4")
            val job = RenderQueueJob(
                id = "job_1",
                jobNumber = 1,
                projectName = project.name,
                timelineName = rangedTl.name,
                settings = project.deliverSettings.copy(
                    width = 320,
                    height = 180,
                    frameRate = 24.0,
                    renderEntireTimeline = false,
                    exportSubtitle = true,
                    subtitleMode = "As separate SRT file"
                ),
                outputFilePath = mp4File.absolutePath
            )

            val renderedFrames = mutableListOf<Long>()
            var finalProgress = 0
            val renderResult = DeliverRenderEngine.renderTimelineJob(
                project = project,
                timeline = rangedTl,
                job = job,
                frameProvider = { frameIdx, w, h ->
                    renderedFrames.add(frameIdx)
                    IntArray(w * h) { 0xFF102030.toInt() }
                },
                onProgress = { pct, _ -> finalProgress = pct }
            )

            assertTrue(renderResult.isSuccess)
            assertEquals(mp4File.absolutePath, renderResult.getOrThrow().absolutePath)
            assertTrue(mp4File.exists() && mp4File.length() > 0L)
            assertEquals((12L until 20L).toList(), renderedFrames)
            assertEquals(100, finalProgress)
            assertTrue(java.io.File(tmpDir, "Timeline_1_Master.srt").exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
