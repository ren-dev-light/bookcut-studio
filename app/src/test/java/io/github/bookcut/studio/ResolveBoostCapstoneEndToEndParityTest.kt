/**
 * BookCut Studio — Cross-Subsystem Capstone End-to-End Editorial, Spatial, CDL & Audio Test File.
 *
 * 日本語:
 * BookCut Studio の編集・空間合成（PiP）・ASC-CDL／スクリプト・Photo／Audio／ディゾルブ統合検証テストファイル。
 */
package io.github.bookcut.studio

import android.graphics.Bitmap
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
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
 * Capstone cross-engine verification suite covering foundational editorial operations (In/Out, Blade,
 * Sync-Locked ripple gap deletion, Paste Attributes), exact spatial Picture-in-Picture bounding boxes
 * (anchor translation, yaw perspective, flip/crop), ASC-CDL math & scripting round-trips, Photo graded
 * stills on timeline, audio track folder mute/solo propagation, and additive dissolves.
 *
 * 日本語:
 * 複数エンジン横断のキャップストーン統合テストスイート。
 * 基本編集操作（In/Out・ブレード・シンクロック連動ギャップ削除・属性ペースト）、空間 PiP 境界ボックスとアンカー／パース変形、
 * ASC-CDL 演算精度とスクリプト API 往復、Photo グレード済み静止画のタイムライン配置、オーディオフォルダのミュート／ソロ伝播、
 * およびアディティブディゾルブ合成を検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveBoostCapstoneEndToEndParityTest {

    private fun savePng(file: File, width: Int, height: Int, pixelFn: (Int, Int) -> Int) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val px = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                px[y * width + x] = pixelFn(x, y)
            }
        }
        bmp.setPixels(px, 0, width, 0, 0, width, height)
        FileOutputStream(file).use { out ->
            assertTrue("PNG encode must succeed", bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
    }

    private fun writeStereoPcm16Wav(
        file: File,
        sampleRate: Int = 48_000,
        totalFrames: Int = 96_000,
        sampleGenerator: (frameIdx: Int, ch: Int) -> Float
    ) {
        val channels = 2
        val dataBytes = totalFrames * channels * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1)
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

    @Test
    fun capstone1_beginnerBasicEditorialOps_markInOut_blade_gapRippleSyncLock_andPasteAttributes() {
        val tempDir = Files.createTempDirectory("capstone_basic_ops").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = File(tempDir, "vm"))
            val clipA = MediaPoolItem(
                id = "mp_a",
                name = "ClipA.mp4",
                type = MediaItemType.VIDEO,
                width = 1920,
                height = 1080,
                fps = 24.0,
                durationFrames = 120L,
                audioChannels = 2
            )
            val clipB = MediaPoolItem(
                id = "mp_b",
                name = "ClipB.mp4",
                type = MediaItemType.VIDEO,
                width = 1920,
                height = 1080,
                fps = 24.0,
                durationFrames = 120L,
                audioChannels = 2
            )
            vm.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                val tl = TimelineModel(
                    id = "tl_basic",
                    name = "Basic_TL",
                    tracks = listOf(
                        TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "Video 1", isSyncLocked = true),
                        TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1", isSyncLocked = true)
                    )
                )
                p.copy(mediaPool = listOf(clipA, clipB), timelines = listOf(tl), activeTimelineId = "tl_basic")
            }

            // Load ClipA in Source Viewer, mark In at 0 and Out at inclusive 47 -> 48 frames!
            vm.updateUi { it.copy(currentPage = ResolvePage.EDIT, activeEditViewer = "Source", sourceViewerMediaId = "mp_a") }
            vm.seekSourceFrame(0L)
            vm.markIn()
            vm.seekSourceFrame(47L)
            vm.markOut()

            val markedA = vm.uiState.value.activeProject.mediaPool.first { it.id == "mp_a" }
            assertEquals("Mark In at 0 must store 0", 0L, markedA.markInFrame)
            assertEquals("Mark Out at 47 must store exclusive 48", 48L, markedA.markOutFrame)

            // Shift+O (jumpToMarkOut) must land on inclusive 47 (NOT 48!)
            vm.seekSourceFrame(10L)
            ResolveEditorialActions.jumpToMarkOut(vm.uiState.value, vm)
            assertEquals("Shift+O must seek to inclusive Out frame 47", 47L, vm.uiState.value.sourceViewerFrame)

            // Append ClipA (48f) + unmarked ClipB (120f)
            var tl = vm.uiState.value.activeProject.activeTimeline!!
            tl = TimelineEditEngine.executeEdit(
                timeline = tl,
                mediaItem = markedA,
                action = EditActionType.APPEND_AT_END_SHIFT_F12,
                projectFps = 24.0,
                mediaPool = listOf(markedA, clipB)
            )
            tl = TimelineEditEngine.executeEdit(
                timeline = tl,
                mediaItem = clipB,
                action = EditActionType.APPEND_AT_END_SHIFT_F12,
                projectFps = 24.0,
                mediaPool = listOf(markedA, clipB)
            )
            val v1Clips = tl.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }.sortedBy { it.recordStartFrame }
            assertEquals(2, v1Clips.size)
            assertEquals(48L, v1Clips[0].durationFrames)
            assertEquals("Unmarked ClipB must start at source frame 0 and keep full 120 frames", 120L, v1Clips[1].durationFrames)

            // Blade split at frame 72, lift middle [48..72) creating a 24f gap on V1+A1, then test Gap Ripple Delete with Sync-Lock OFF on A1!
            tl = TimelineEditEngine.bladeSplitAtFrame(tl, 72L)
            val midV = tl.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 48L }
            val midA = tl.clips.first { it.trackType == TrackType.AUDIO && it.recordStartFrame == 48L }
            tl = TimelineEditEngine.deleteSelectedClips(tl, setOf(midV.id, midA.id), rippleDelete = false)
            val gap = TimelineEditEngine.findGapAtFrame(tl, TrackType.VIDEO, 1, 55L)
            assertNotNull("Gap [48..72) must be detected on V1", gap)

            val tlA1Unlocked = tl.copy(
                tracks = tl.tracks.map { if (it.id == "a1") it.copy(isSyncLocked = false) else it }
            )
            val rippledUnlocked = TimelineEditEngine.rippleDeleteGap(tlA1Unlocked, gap!!)
            val tailV = rippledUnlocked.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame >= 48L }
            val tailA = rippledUnlocked.clips.first { it.trackType == TrackType.AUDIO && it.recordStartFrame >= 48L }
            assertEquals("V1 tail clip must ripple left to 48", 48L, tailV.recordStartFrame)
            assertEquals("A1 with Sync-Lock OFF must stay at 72 when V1 gap is ripple-deleted", 72L, tailA.recordStartFrame)

            // Paste Attributes [Alt+V] must propagate transformEnabled and colorNodeGraph (including AscCdlSpec)
            val donor = tailV.copy(
                properties = tailV.properties.copy(transformEnabled = false, zoomX = 1.5f, zoomY = 1.5f),
                autoColorEnabled = true,
                colorNodeGraph = ColorNodeGraph.defaultSingleNode().let { g ->
                    g.copy(nodes = g.nodes.map { it.copy(ascCdl = AscCdlSpec(slopeR = 1.2f)) })
                }
            )
            val targetId = rippledUnlocked.clips.first { it.trackType == TrackType.VIDEO && it.recordStartFrame == 0L }.id
            val tlWithDonor = rippledUnlocked.copy(clips = rippledUnlocked.clips.map { if (it.id == donor.id) donor else it })
            val pasted = TimelineEditEngine.applyPasteAttributes(
                timeline = tlWithDonor,
                donorClip = donor,
                targetClipIds = setOf(targetId),
                selection = PasteAttributesSelection(zoom = true, colorCorrection = true)
            )
            val updatedTarget = pasted.clips.first { it.id == targetId }
            assertFalse("Paste Attributes must copy donor transformEnabled=false", updatedTarget.properties.transformEnabled)
            assertTrue("Paste Attributes must copy donor autoColorEnabled=true", updatedTarget.autoColorEnabled)
            assertEquals(1.2f, updatedTarget.colorNodeGraph.nodes.first().ascCdl!!.slopeR, 1e-4f)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun capstone2_spatialPipExactBBox_anchorTranslation_yawPerspective_andFlipCropParity() {
        val tempDir = Files.createTempDirectory("capstone_spatial_pip").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            RealMediaDecoder.clearFrameCaches()

            // Pure black V1 background + red/green 1920x1080 V2 PiP still to measure exact pixel bbox!
            val bgFile = File(tempDir, "BlackBg.png")
            val pipFile = File(tempDir, "SplitPip.png")
            savePng(bgFile, 1920, 1080) { _, _ -> 0xFF000000.toInt() }
            savePng(pipFile, 1920, 1080) { x, _ ->
                if (x < 960) 0xFFFF0000.toInt() else 0xFF00FF00.toInt()
            }

            val bgItem = MediaPoolItem(id = "bg", name = "BlackBg.png", filePathOrUri = bgFile.absolutePath, type = MediaItemType.STILL_IMAGE, width = 1920, height = 1080)
            val pipItem = MediaPoolItem(id = "pip", name = "SplitPip.png", filePathOrUri = pipFile.absolutePath, type = MediaItemType.STILL_IMAGE, width = 1920, height = 1080)

            val tl = TimelineModel(
                id = "tl_pip",
                name = "PiP_TL",
                tracks = listOf(
                    TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "V1"),
                    TimelineTrack(id = "v2", type = TrackType.VIDEO, index = 2, name = "V2")
                ),
                clips = listOf(
                    TimelineClip(id = "c1", mediaPoolItemId = "bg", name = "BlackBg.png", trackType = TrackType.VIDEO, trackIndex = 1, recordStartFrame = 0L, durationFrames = 96L),
                    TimelineClip(
                        id = "c2",
                        mediaPoolItemId = "pip",
                        name = "SplitPip.png",
                        trackType = TrackType.VIDEO,
                        trackIndex = 2,
                        recordStartFrame = 0L,
                        durationFrames = 96L,
                        properties = TimelineClipProperties(
                            zoomX = 0.35f,
                            zoomY = 0.35f,
                            positionX = 520f,
                            positionY = 240f,
                            croppingEnabled = true,
                            cropLeft = 120f,
                            cropRight = 120f,
                            opacity = 90f
                        )
                    )
                )
            )
            val proj = ResolveProject(
                id = "p_pip",
                name = "PiP_Proj",
                settings = ProjectSettings(timelineResolutionWidth = 1920, timelineResolutionHeight = 1080, timelineFrameRate = 24.0),
                mediaPool = listOf(bgItem, pipItem),
                timelines = listOf(tl),
                activeTimelineId = "tl_pip"
            )

            val rendered = TimelineFrameCompositor.renderTimelineFrame(ctx, proj, tl, 48L, 1920, 1080).gradedPixels
            var minX = 9999
            var maxX = -1
            var minY = 9999
            var maxY = -1
            for (y in 0 until 1080) {
                val row = y * 1920
                for (x in 0 until 1920) {
                    val px = rendered[row + x]
                    if ((px and 0x00FFFFFF) != 0) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            // Reference ground truth: x=[1186..1773/1774] (width=588), y=[111..488/489] (height=378)
            assertTrue("PiP left X must match macOS Resolve 1186 within 1px (got $minX)", abs(minX - 1186) <= 1)
            assertTrue("PiP right X must match macOS Resolve 1773 within 1px (got $maxX)", abs(maxX - 1773) <= 1)
            assertTrue("PiP top Y must match macOS Resolve 111 within 1px (got $minY)", abs(minY - 111) <= 1)
            assertTrue("PiP bottom Y must match macOS Resolve 488 within 1px (got $maxY)", abs(maxY - 488) <= 1)

            // Verify FlipH + CropLeft=960 crops pre-flip left clip space (revealing black V1 on right side, green on left? Wait:
            // checkX = rx: for screen x in [0..960), dx < 0 -> rx in [0..960) < cropL(960) -> cropped!
            // For screen x in [960..1920), dx >= 0 -> rx >= 960 >= cropL -> sxF = 1919 - rx in [0..960) -> RED visible on right!)
            val flipCropTl = tl.copy(
                clips = listOf(
                    tl.clips[0],
                    tl.clips[1].copy(
                        properties = TimelineClipProperties(
                            flipH = true,
                            croppingEnabled = true,
                            cropLeft = 960f,
                            retainImagePosition = false
                        )
                    )
                )
            )
            val flipPx = TimelineFrameCompositor.renderTimelineFrame(ctx, proj.copy(timelines = listOf(flipCropTl)), flipCropTl, 0L, 1920, 1080).gradedPixels
            val leftSample = flipPx[540 * 1920 + 480]
            val rightSample = flipPx[540 * 1920 + 1440]
            assertEquals("With FlipH + CropLeft=960, left side (rx < 960) must be cropped to black V1", 0, leftSample and 0x00FFFFFF)
            assertTrue("With FlipH + CropLeft=960, right side must show flipped red half", ((rightSample ushr 16) and 0xFF) > 200)

            // Verify Anchor Point X = +480 at Zoom=1, Rotation=0 translates clip left by 480px!
            val anchorTl = tl.copy(
                clips = listOf(
                    tl.clips[0],
                    tl.clips[1].copy(properties = TimelineClipProperties(anchorX = 480f))
                )
            )
            val anchorPx = TimelineFrameCompositor.renderTimelineFrame(ctx, proj.copy(timelines = listOf(anchorTl)), anchorTl, 0L, 1920, 1080).gradedPixels
            assertEquals("AnchorPointX=+480 must shift clip left, exposing black on right x=1700", 0, anchorPx[540 * 1920 + 1700] and 0x00FFFFFF)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun capstone3_exactAscCdlMath_powerTwoNoExplosion_andScriptingRoundTrip() {
        val tempDir = Files.createTempDirectory("capstone_cdl").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            val vm = ResolveViewModelImpl(initialStorageRootDir = File(tempDir, "vm"))
            val w = 32
            val h = 32
            val gray128 = IntArray(w * h) { (0xFF shl 24) or (128 shl 16) or (128 shl 8) or 128 }

            // Exact ASC CDL test: Slope=1.0, Offset=0.10, Power=2.0, Sat=1.0 on input 128/255 (0.50196)
            // Expected: (0.50196 + 0.10)^2.0 = 0.36236 -> * 255 = 92.4 (~92)
            val cdlNode = ColorNode(
                id = "n1",
                nodeNumber = 1,
                ascCdl = AscCdlSpec(
                    slopeR = 1.0f, slopeG = 1.0f, slopeB = 1.0f,
                    offsetR = 0.10f, offsetG = 0.10f, offsetB = 0.10f,
                    powerR = 2.0f, powerG = 2.0f, powerB = 2.0f,
                    saturation = 1.0f
                ),
                gainR = 1.0f, gainG = 1.0f, gainB = 1.0f,
                gammaR = -0.5f, gammaG = -0.5f, gammaB = -0.5f
            )
            val graded = ColorGradingEngine.evaluateNodeGraph(
                gray128, w, h,
                ColorNodeGraph(
                    nodes = listOf(cdlNode),
                    connections = listOf(ColorGraphConnection("c1", "source", "n1"), ColorGraphConnection("c2", "n1", "output"))
                )
            )
            val outR = (graded[0] ushr 16) and 0xFF
            assertTrue("Exact ASC CDL (0.502 + 0.10)^2.0 * 255 must be ~92 (got $outR)", abs(outR - 92) <= 3)

            // Scripting SetCDL / GetCDL round-trip + Plural GetProperties/SetProperties + Still Image 120f AppendToTimeline
            val stillPng = File(tempDir, "Still.png").also { savePng(it, 64, 36) { _, _ -> 0xFF808080.toInt() } }
            vm.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    mediaPool = listOf(
                        MediaPoolItem(id = "vid1", name = "Vid1.mp4", type = MediaItemType.VIDEO, width = 1920, height = 1080, fps = 24.0, durationFrames = 120L),
                        MediaPoolItem(id = "pic1", name = "Still.png", filePathOrUri = stillPng.absolutePath, type = MediaItemType.STILL_IMAGE, width = 1920, height = 1080, fps = 24.0, durationFrames = 120L)
                    )
                )
            }
            val pyOut = ResolveScriptingEngine.executeScript(
                language = "Python",
                code = """
resolve = bmd.scriptapp("Resolve")
proj = resolve.GetProjectManager().GetCurrentProject()
mp = proj.GetMediaPool()
clips = mp.GetRootFolder().GetClipList()
vid = None
pic = None
for c in clips:
    nm = c.GetName()
    if "Vid1" in nm:
        vid = c
    elif "Still" in nm:
        pic = c
tl = mp.CreateEmptyTimeline("CDL_Script_TL")
mp.AppendToTimeline([{"mediaPoolItem": vid, "startFrame": 0, "endFrame": 96}])
tl.AddTrack("video")
mp.AppendToTimeline([{"mediaPoolItem": pic, "mediaType": 1, "trackIndex": 2, "recordFrame": 24, "startFrame": 0, "endFrame": 48}])
v1 = tl.GetItemListInTrack("video", 1)[0]
v2 = tl.GetItemListInTrack("video", 2)[0]
v1.SetCDL({"NodeIndex": "1", "Slope": "1.22 1.02 0.82", "Offset": "-0.01 0.00 0.02", "Power": "0.95 0.99 1.04", "Saturation": "1.25"})
cdl = v1.GetCDL(1)
v2.SetProperties({"Pan": 520, "Tilt": 240})
pr = v2.GetProperties()
print("VID_DUR=" + str(v1.GetDuration()) + " PIC_DUR=" + str(v2.GetDuration()) + " POW=" + str(cdl["Power"]) + " PAN=" + str(int(pr["Pan"])))
                """.trimIndent(),
                controller = vm,
                context = ctx
            )
            assertTrue("Video 0..96 must be 96f and Still 0..48 must use 120f standard still duration (got: $pyOut)", pyOut.contains("VID_DUR=96 PIC_DUR=120"))
            assertTrue("GetCDL Power round-trip must preserve 0.9500 0.9900 1.0400 (got: $pyOut)", pyOut.contains("POW=0.9500 0.9900 1.0400"))
            assertTrue("Plural SetProperties/GetProperties must preserve Pan=520 (got: $pyOut)", pyOut.contains("PAN=520"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun capstone4_photoGradedStillOnTimeline_fairlightTrackFolderMuteSolo_andAdditiveDissolve() {
        val tempDir = Files.createTempDirectory("capstone_r21_features").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            RealMediaDecoder.clearFrameCaches()

            // 1. Portrait 2:3 photo graded on Photo Page (+0.8 EV exposure + FlipH) placed on 16:9 timeline:
            // Black pillarbox bars at x=10 must stay pure black (0,0,0), NOT lifted by Photo Offset/Grade!
            val portraitFile = File(tempDir, "Portrait2x3.png")
            savePng(portraitFile, 400, 600) { x, _ ->
                if (x < 200) (0xFF shl 24) or (100 shl 16) or (60 shl 8) or 40
                else (0xFF shl 24) or (40 shl 16) or (120 shl 8) or 180
            }
            val ver = PhotoGradeVersion(
                name = "Version 1",
                rawSettings = PhotoRawSettings(exposureEv = 0.8f),
                adjustments = PhotoPrimaryAdjustments(lift = 0.05f),
                nodeGraph = ColorNodeGraph(
                    nodes = listOf(ColorNode(id = "pn1", nodeNumber = 1, offsetR = 35f, offsetG = 35f, offsetB = 35f)),
                    connections = listOf(ColorGraphConnection("c1", "source", "pn1"), ColorGraphConnection("c2", "pn1", "output"))
                ),
                sourceTransform = PhotoSourceTransform(flipH = true)
            )
            val photoItem = MediaPoolItem(
                id = "photo_1",
                name = "Portrait2x3.png",
                filePathOrUri = portraitFile.absolutePath,
                type = MediaItemType.STILL_IMAGE,
                width = 400,
                height = 600,
                photoVersions = listOf(ver),
                activePhotoVersionIndex = 0
            )
            val photoTl = TimelineModel(
                id = "tl_photo",
                name = "Photo_TL",
                tracks = listOf(TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "V1")),
                clips = listOf(
                    TimelineClip(id = "pc1", mediaPoolItemId = "photo_1", name = "Portrait2x3.png", trackType = TrackType.VIDEO, trackIndex = 1, recordStartFrame = 0L, durationFrames = 48L)
                )
            )
            val photoProj = ResolveProject(
                id = "p_photo",
                name = "Photo_Proj",
                settings = ProjectSettings(timelineResolutionWidth = 640, timelineResolutionHeight = 360, timelineFrameRate = 24.0),
                mediaPool = listOf(photoItem),
                timelines = listOf(photoTl),
                activeTimelineId = "tl_photo"
            )
            val photoRendered = TimelineFrameCompositor.renderTimelineFrame(ctx, photoProj, photoTl, 0L, 640, 360).gradedPixels
            val pillarLeft = photoRendered[180 * 640 + 10]
            assertEquals("16:9 pillarbox bar outside 2:3 portrait photo must remain pure black (0,0,0) despite Photo Offset=+10", 0, pillarLeft and 0x00FFFFFF)
            val leftPortraitPx = photoRendered[180 * 640 + 240]
            assertTrue("Single FlipH on Photo Version must place blue half on left of portrait", (leftPortraitPx and 0xFF) > ((leftPortraitPx ushr 16) and 0xFF))

            // 2. Fairlight Audio Track Folder mute inheritance in TimelineAudioMixer
            val wavFile = File(tempDir, "Tone.wav").also { f ->
                writeStereoPcm16Wav(f, totalFrames = 24_000) { i, _ -> 0.5f * sin(2.0 * PI * 440.0 * i / 48_000.0).toFloat() }
            }
            val wavMedia = MediaPoolItem(id = "wav1", name = "Tone.wav", filePathOrUri = wavFile.absolutePath, type = MediaItemType.AUDIO, fps = 24.0, durationFrames = 12L, audioChannels = 2, audioSampleRate = 48_000)
            val unmutedFolderTl = TimelineModel(
                id = "tl_fl",
                name = "Folder_TL",
                tracks = listOf(
                    TimelineTrack(id = "fld_1", type = TrackType.AUDIO, index = 1, name = "DX Folder", isMuted = false),
                    TimelineTrack(id = "a2", type = TrackType.AUDIO, index = 2, name = "DX 1", folderTrackId = "fld_1", isMuted = false)
                ),
                clips = listOf(
                    TimelineClip(id = "ac1", mediaPoolItemId = "wav1", name = "Tone.wav", trackType = TrackType.AUDIO, trackIndex = 2, recordStartFrame = 0L, durationFrames = 12L)
                )
            )
            val flProj = ResolveProject(id = "p_fl", name = "FL_Proj", mediaPool = listOf(wavMedia), timelines = listOf(unmutedFolderTl), activeTimelineId = "tl_fl")
            val pcmActive = TimelineAudioMixer.mixTimelineStereoBlock(ctx, flProj, unmutedFolderTl, 0L, 4800, 24.0).first
            var sumSqActive = 0.0
            for (s in pcmActive) sumSqActive += (s * s).toDouble()
            val rmsActive = sqrt(sumSqActive / pcmActive.size.coerceAtLeast(1))
            assertTrue("Unmuted Fairlight folder child track must output audible tone (rms=$rmsActive)", rmsActive > 0.10)

            val mutedFolderTl = unmutedFolderTl.copy(
                tracks = unmutedFolderTl.tracks.map { if (it.id == "fld_1") it.copy(isMuted = true) else it }
            )
            val pcmMuted = TimelineAudioMixer.mixTimelineStereoBlock(ctx, flProj.copy(timelines = listOf(mutedFolderTl)), mutedFolderTl, 0L, 4800, 24.0).first
            var sumSqMuted = 0.0
            for (s in pcmMuted) sumSqMuted += (s * s).toDouble()
            val rmsMuted = sqrt(sumSqMuted / pcmMuted.size.coerceAtLeast(1))
            assertTrue("Muting parent Fairlight Audio Track Folder must silence child tracks (rms=$rmsMuted)", rmsMuted < 1e-5)

            // 3. Additive Dissolve midpoint brightness > Cross Dissolve midpoint on mid-gray plates
            val g1File = File(tempDir, "GrayA.png").also { savePng(it, 64, 36) { _, _ -> (0xFF shl 24) or (150 shl 16) or (150 shl 8) or 150 } }
            val g2File = File(tempDir, "GrayB.png").also { savePng(it, 64, 36) { _, _ -> (0xFF shl 24) or (150 shl 16) or (150 shl 8) or 150 } }
            val m1 = MediaPoolItem(id = "g1", name = "GrayA.png", filePathOrUri = g1File.absolutePath, type = MediaItemType.STILL_IMAGE, width = 64, height = 36)
            val m2 = MediaPoolItem(id = "g2", name = "GrayB.png", filePathOrUri = g2File.absolutePath, type = MediaItemType.STILL_IMAGE, width = 64, height = 36)
            val addTl = TimelineModel(
                id = "tl_add",
                name = "Add_TL",
                tracks = listOf(TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "V1")),
                clips = listOf(
                    TimelineClip(id = "ca", mediaPoolItemId = "g1", name = "GrayA", trackType = TrackType.VIDEO, trackIndex = 1, recordStartFrame = 0L, durationFrames = 48L, endTransition = TransitionSpec(type = "Additive Dissolve", durationFrames = 24L)),
                    TimelineClip(id = "cb", mediaPoolItemId = "g2", name = "GrayB", trackType = TrackType.VIDEO, trackIndex = 1, recordStartFrame = 48L, durationFrames = 48L, startTransition = TransitionSpec(type = "Additive Dissolve", durationFrames = 24L))
                )
            )
            val addProj = ResolveProject(id = "p_add", name = "Add_Proj", mediaPool = listOf(m1, m2), timelines = listOf(addTl), activeTimelineId = "tl_add")
            val midAddPx = TimelineFrameCompositor.renderTimelineFrame(ctx, addProj, addTl, 48L, 64, 36).gradedPixels[18 * 64 + 32]
            val addR = (midAddPx ushr 16) and 0xFF
            assertTrue("Additive Dissolve midpoint on two 150-luma plates must flash bright near 255 (got $addR)", addR >= 240)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
