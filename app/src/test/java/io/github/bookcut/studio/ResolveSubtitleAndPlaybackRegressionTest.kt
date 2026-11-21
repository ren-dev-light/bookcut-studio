/**
 * BookCut Studio — Subtitle Background Opacity, Embedded Captions & Media Playback Regression Test File.
 *
 * 日本語:
 * BookCut Studio の字幕背景透過（不透明度ゼロ）・MP4 埋め込み字幕・欠損メディア黒描画の回帰テストファイル。
 */
package io.github.bookcut.studio

import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Subtitle rendering, Deliver caption track, and timeline playback regression suite verifying that
 * zero subtitle/title background opacity (`0.0`) renders completely transparent without pill artifacts,
 * Deliver exports sidecar/burned-in/embedded MP4 caption tracks accurately, multi-node identity Color
 * graphs bypass cleanly with consistent subtitle caches, missing media renders pure black, smart cross
 * dissolves target interior cuts, and single-drag media insertion links V+A cleanly.
 *
 * 日本語:
 * 字幕描画・Deliver 字幕トラック出力・再生パイプラインの回帰テストスイート。
 * 字幕／タイトル背景不透明度 `0.0` 時に背景ボックスが完全透過となること、Deliver における字幕書き出しと
 * MP4 埋め込みキャプションの整合性、単位カラーノード時のバイパスとキャッシュ一貫性、リンク切れメディアの純黒描画、
 * ならびに単一ドラッグ操作による V+A リンク挿入を検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveSubtitleAndPlaybackRegressionTest {

    @Test
    fun testSubtitleAndTitleBackgroundOpacityZeroNeverSnapsBackToOpaque() {
        val ctx = RuntimeEnvironment.getApplication()
        val baseProject = ResolveDemoFactory.createStarterProject()
        val baseTl = baseProject.activeTimeline!!

        val solidBgClip = TimelineClip(
            id = "v1_solid_cyan",
            name = "Solid Color",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 48L,
            generatorType = "Solid Color",
            properties = TimelineClipProperties(
                generatorPrimaryColorHex = 0xFF40A0E0
            )
        )

        fun renderSubtitleAtBgOpacity(bgOpacity: Float): IntArray {
            val subClip = TimelineClip(
                id = "st1_test",
                name = "Subtitle 1",
                trackType = TrackType.SUBTITLE,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 48L,
                properties = TimelineClipProperties(
                    textContent = "OPACITY ZERO TEST",
                    fontSize = 52f,
                    textColorHex = 0xFFFFFFFF,
                    textBackgroundColorHex = 0xFF000000,
                    textBackgroundOpacity = bgOpacity,
                    textDropShadow = false,
                    textStrokeWidth = 0f,
                    useTrackSubtitleStyle = false
                )
            )
            val tl = baseTl.copy(
                clips = listOf(solidBgClip, subClip),
                subtitleTrackStyle = baseTl.subtitleTrackStyle.copy(
                    textBackgroundOpacity = bgOpacity,
                    textDropShadow = false
                )
            )
            val proj = baseProject.copy(timelines = listOf(tl), activeTimelineId = tl.id)
            return TimelineFrameCompositor.renderTimelinePixels(
                context = ctx,
                project = proj,
                timeline = tl,
                frameIndex = 10L,
                width = 640,
                height = 360,
                burnInSubtitles = true,
                precision = DecodePrecision.FRAME_ACCURATE
            )
        }

        val cleanTl = baseTl.copy(clips = listOf(solidBgClip))
        val cleanProj = baseProject.copy(timelines = listOf(cleanTl), activeTimelineId = cleanTl.id)
        val baselinePixels = TimelineFrameCompositor.renderTimelinePixels(
            context = ctx,
            project = cleanProj,
            timeline = cleanTl,
            frameIndex = 10L,
            width = 640,
            height = 360,
            burnInSubtitles = false,
            precision = DecodePrecision.FRAME_ACCURATE
        )

        val px70 = renderSubtitleAtBgOpacity(0.70f)
        val px20 = renderSubtitleAtBgOpacity(0.20f)
        val px00 = renderSubtitleAtBgOpacity(0.00f)

        fun countDarkenedPillPixels(px: IntArray): Int {
            var darkCount = 0
            for (y in 270 until 345) {
                for (x in 120 until 520) {
                    val c = px[y * 640 + x]
                    val base = baselinePixels[y * 640 + x]
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val br = (base ushr 16) and 0xFF
                    val bg = (base ushr 8) and 0xFF
                    val bb = base and 0xFF
                    if (r < br - 8 && g < bg - 8 && b < bb - 8) {
                        darkCount++
                    }
                }
            }
            return darkCount
        }

        val dark70 = countDarkenedPillPixels(px70)
        val dark20 = countDarkenedPillPixels(px20)
        val dark00 = countDarkenedPillPixels(px00)

        assertTrue("Expected visible dark background pill at opacity 0.70 (got $dark70)", dark70 > 800)
        assertTrue("Expected opacity 0.20 pill to have <= darkened pixels than 0.70", dark20 <= dark70)
        assertEquals(
            "Expected ZERO darkened background pill pixels when subtitle background opacity == 0.00f!",
            0,
            dark00
        )

        var whiteGlyphPixels = 0
        for (y in 270 until 345) {
            for (x in 120 until 520) {
                val c = px00[y * 640 + x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                if (r > 220 && g > 220 && b > 220) whiteGlyphPixels++
            }
        }
        assertTrue("Subtitle white glyph text must still render when background opacity is 0.00f", whiteGlyphPixels > 30)

        val textPlusZeroBg = TimelineClip(
            id = "v2_textplus_zero_bg",
            name = "Text+",
            trackType = TrackType.VIDEO,
            trackIndex = 2,
            recordStartFrame = 0L,
            durationFrames = 48L,
            generatorType = "Text+",
            properties = TimelineClipProperties(
                textContent = "NO DARK BOX",
                fontSize = 56f,
                textColorHex = 0xFFFFFFFF,
                textDropShadow = false,
                textStrokeEnabled = false,
                textStrokeWidth = 0f,
                textBackgroundEnabled = true,
                textBackgroundColorHex = 0xFF000000,
                textBackgroundOpacity = 0.0f
            )
        )
        val tpTl = baseTl.copy(clips = listOf(solidBgClip, textPlusZeroBg))
        val tpProj = baseProject.copy(timelines = listOf(tpTl), activeTimelineId = tpTl.id)
        val tpPx = TimelineFrameCompositor.renderTimelinePixels(
            context = ctx,
            project = tpProj,
            timeline = tpTl,
            frameIndex = 10L,
            width = 640,
            height = 360,
            burnInSubtitles = false,
            precision = DecodePrecision.FRAME_ACCURATE
        )

        var tpDarkPixels = 0
        for (i in tpPx.indices) {
            val c = tpPx[i]
            val base = baselinePixels[i]
            if (((c ushr 16) and 0xFF) < ((base ushr 16) and 0xFF) - 8 &&
                ((c ushr 8) and 0xFF) < ((base ushr 8) and 0xFF) - 8
            ) {
                tpDarkPixels++
            }
        }
        assertEquals("Text+ with textBackgroundOpacity=0f must not draw dark box", 0, tpDarkPixels)
    }

    @Test
    fun testDeliverDefaultSubtitleExportAndEmbeddedCaptionsMp4Track() = runBlocking {
        val defaultDeliver = DeliverRenderSettings()
        assertTrue("DeliverRenderSettings.exportSubtitle must default to true so ST1 captions export out-of-the-box", defaultDeliver.exportSubtitle)
        assertEquals("Burn into video", defaultDeliver.subtitleMode)

        val tmpDir = Files.createTempDirectory("resolve_sub_deliver_test").toFile()
        try {
            val baseProj = ResolveDemoFactory.createStarterProject()
            val baseTl = baseProj.activeTimeline!!
            val subClip = TimelineClip(
                id = "st1_embed_1",
                name = "Subtitle 1",
                trackType = TrackType.SUBTITLE,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 6L,
                properties = TimelineClipProperties(
                    textContent = "Embedded Caption Hello 日本語",
                    fontSize = 48f
                )
            )
            val shortV1 = TimelineClip(
                id = "v1_short",
                name = "Solid",
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 6L,
                generatorType = "Solid Color"
            )
            val tl = baseTl.copy(
                clips = listOf(shortV1, subClip),
                markInFrame = 0L,
                markOutFrame = 6L
            )
            val embeddedSettings = DeliverRenderSettings(
                preset = DeliverPresetType.YOUTUBE_1080P,
                format = "MP4",
                videoCodec = "H.264",
                width = 320,
                height = 180,
                frameRate = 24.0,
                renderEntireTimeline = false,
                exportSubtitle = true,
                subtitleMode = "Embedded captions",
                targetDirectory = tmpDir.absolutePath,
                customFileName = "EmbeddedTest",
                useTimelineNameToken = false
            )
            val outMp4 = File(tmpDir, "EmbeddedTest.mp4")
            val job = RenderQueueJob(
                id = "job_embed_test",
                jobNumber = 1,
                projectName = baseProj.name,
                timelineName = tl.name,
                settings = embeddedSettings,
                outputFilePath = outMp4.absolutePath
            )
            val proj = baseProj.copy(
                timelines = listOf(tl),
                activeTimelineId = tl.id,
                deliverSettings = embeddedSettings,
                renderQueue = listOf(job)
            )

            val renderRes = DeliverRenderEngine.renderTimelineJob(
                project = proj,
                timeline = tl,
                job = job,
                frameProvider = { _, w, h -> IntArray(w * h) { 0xFF102030.toInt() } },
                onProgress = { _, _ -> }
            )
            assertTrue("Expected Embedded captions MP4 render to succeed: ${renderRes.exceptionOrNull()}", renderRes.isSuccess)
            val finalMp4 = renderRes.getOrThrow()
            assertTrue("Expected output MP4 to exist", finalMp4.exists() && finalMp4.length() > 64L)

            val sidecarSrt = File(finalMp4.parentFile, "${finalMp4.nameWithoutExtension}.srt")
            assertTrue("Expected companion .srt sidecar to be written for Embedded captions", sidecarSrt.exists())
            assertTrue(sidecarSrt.readText(Charsets.UTF_8).contains("Embedded Caption Hello 日本語"))

            val mp4Bytes = finalMp4.readBytes()
            val mp4Ascii = String(mp4Bytes, Charsets.ISO_8859_1)
            assertTrue("Expected ISO-BMFF sbtl/tx3g timed-text track atom in MP4", mp4Ascii.contains("tx3g") || mp4Ascii.contains("sbtl"))
            assertTrue(
                "Expected UTF-8 subtitle payload inside MP4 container",
                String(mp4Bytes, Charsets.UTF_8).contains("Embedded Caption Hello 日本語")
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun testColorMultiNodeIdentityBypassAndSubtitleCacheConsistency() {
        val twoNeutralSerialNodes = ColorNodeGraph(
            nodes = listOf(
                ColorNode(id = "n1", nodeNumber = 1, label = "01", type = ColorNodeType.SERIAL_CORRECTOR),
                ColorNode(id = "n2", nodeNumber = 2, label = "02", type = ColorNodeType.SERIAL_CORRECTOR)
            ),
            connections = listOf(
                ColorGraphConnection(id = "c_in_1", fromNodeId = "source", toNodeId = "n1"),
                ColorGraphConnection(id = "c_1_2", fromNodeId = "n1", toNodeId = "n2"),
                ColorGraphConnection(id = "c_2_out", fromNodeId = "n2", toNodeId = "output")
            ),
            selectedNodeId = "n2"
        )
        assertFalse(
            "Multiple untouched serial corrector nodes must take O(1) identity bypass",
            ColorGradingEngine.hasActiveModifications(twoNeutralSerialNodes)
        )

        val gradedSecondNode = twoNeutralSerialNodes.copy(
            nodes = listOf(
                twoNeutralSerialNodes.nodes[0],
                twoNeutralSerialNodes.nodes[1].copy(contrast = 1.15f)
            )
        )
        assertTrue(
            "Modified second serial node must trigger color evaluation",
            ColorGradingEngine.hasActiveModifications(gradedSecondNode)
        )

        val ctx = RuntimeEnvironment.getApplication()
        val baseProj = ResolveDemoFactory.createStarterProject()
        val baseTl = baseProj.activeTimeline!!
        val solidClip = TimelineClip(
            id = "v1_solid",
            name = "Solid",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 24L,
            generatorType = "Solid Color",
            properties = TimelineClipProperties(generatorPrimaryColorHex = 0xFF223344)
        )
        val subClip = TimelineClip(
            id = "st1_cached",
            name = "Subtitle 1",
            trackType = TrackType.SUBTITLE,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 24L,
            properties = TimelineClipProperties(textContent = "Cached Subtitle Cue")
        )
        val tl = baseTl.copy(clips = listOf(solidClip, subClip))
        val proj = baseProj.copy(timelines = listOf(tl), activeTimelineId = tl.id)

        val frame3 = TimelineFrameCompositor.renderTimelinePixels(
            context = ctx, project = proj, timeline = tl, frameIndex = 3L,
            width = 480, height = 270, burnInSubtitles = true
        )
        val frame4 = TimelineFrameCompositor.renderTimelinePixels(
            context = ctx, project = proj, timeline = tl, frameIndex = 4L,
            width = 480, height = 270, burnInSubtitles = true
        )

        assertArrayEquals("Cached subtitle strip must render identically across consecutive frames", frame3, frame4)
    }

    @Test
    fun testOrphanedDeletedMediaRendersPureBlackAndSmartCrossDissolveTargetsInteriorCut() {
        val ctx = RuntimeEnvironment.getApplication()
        val baseProj = ResolveDemoFactory.createStarterProject()
        val baseTl = baseProj.activeTimeline!!

        // 1. Orphaned clip (mediaPoolItemId removed from mediaPool) must render PURE BLACK (#000000), never demo shapes!
        val orphanClip = TimelineClip(
            id = "v1_orphan",
            mediaPoolItemId = "deleted_user_video_id",
            name = "1664625266741.mp4",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 182L
        )
        val orphanTl = baseTl.copy(clips = listOf(orphanClip))
        val emptyPoolProj = baseProj.copy(mediaPool = emptyList(), timelines = listOf(orphanTl), activeTimelineId = orphanTl.id)

        val orphanPx = TimelineFrameCompositor.renderTimelinePixels(
            context = ctx,
            project = emptyPoolProj,
            timeline = orphanTl,
            frameIndex = 50L,
            width = 160,
            height = 90
        )
        assertTrue(
            "Orphaned clip after Media Pool delete must render pure black (0xFF000000), never cinema_gradient_shapes!",
            orphanPx.all { it == 0xFF000000.toInt() }
        )

        // 2. Smart Cross Dissolve when playhead is at frame 50 and cut between Clip A (0..182) and Clip B (182..336) is at 182
        val clipA = TimelineClip(
            id = "v1_a",
            name = "Red",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 182L,
            linkedClipId = "a1_a",
            generatorType = "Solid Color",
            properties = TimelineClipProperties(generatorPrimaryColorHex = 0xFFFF0000)
        )
        val clipB = TimelineClip(
            id = "v1_b",
            name = "Blue",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 182L,
            durationFrames = 154L,
            sourceStartFrame = 24L,
            linkedClipId = "a1_b",
            generatorType = "Solid Color",
            properties = TimelineClipProperties(generatorPrimaryColorHex = 0xFF0000FF)
        )
        val audA = TimelineClip(id = "a1_a", name = "Red", trackType = TrackType.AUDIO, trackIndex = 1, recordStartFrame = 0L, durationFrames = 182L, linkedClipId = "v1_a")
        val audB = TimelineClip(id = "a1_b", name = "Blue", trackType = TrackType.AUDIO, trackIndex = 1, recordStartFrame = 182L, durationFrames = 154L, linkedClipId = "v1_b")
        val twoClipTl = baseTl.copy(clips = listOf(clipA, clipB, audA, audB), playheadFrame = 50L)

        val withDissolve = io.github.bookcut.studio.engine.nle.TimelineEditEngine.applyTransitionSmart(
            timeline = twoClipTl,
            transition = TransitionSpec(type = "Cross Dissolve", durationFrames = 24L, alignment = "Center"),
            targetTrackType = TrackType.VIDEO,
            selectedClipIds = emptySet(),
            targetCutFrameOverride = 182L
        )
        val updatedB = withDissolve.clips.first { it.id == "v1_b" }
        val updatedAudB = withDissolve.clips.first { it.id == "a1_b" }
        assertNotNull("Cross Dissolve must attach to incoming clip at cut 182", updatedB.startTransition)
        assertEquals("Center", updatedB.startTransition?.alignment)
        assertNotNull("Linked audio clip must also receive Cross Fade transition", updatedAudB.startTransition)

        // Verify midpoint frame 182 blends Red + Blue (~50% / 50% purple!)
        val blendProj = baseProj.copy(timelines = listOf(withDissolve), activeTimelineId = withDissolve.id)
        val midPx = TimelineFrameCompositor.renderTimelinePixels(
            context = ctx, project = blendProj, timeline = withDissolve,
            frameIndex = 182L, width = 80, height = 45
        )
        val centerColor = midPx[22 * 80 + 40]
        val r = (centerColor ushr 16) and 0xFF
        val b = centerColor and 0xFF
        assertTrue("Cross Dissolve midpoint must blend Red ($r) and Blue ($b)", r in 90..165 && b in 90..165)
    }

    @Test
    fun testSingleDragInsertsLinkedVideoAndAudioAndNeverRendersDemoShapesForUserMediaOrTimelines() {
        // 1. Default MediaPoolItem & Timeline container items must NEVER carry proceduralPatternId or render cinema_gradient_shapes
        val importedCloudMp4 = MediaPoolItem(
            id = "media_cloud_pxl",
            name = "PXL_20240809_201752288.mp4",
            filePathOrUri = "content://com.google.android.apps.docs.storage/document/acc%3D1%3Bdoc%3D123",
            type = MediaItemType.VIDEO,
            width = 1920,
            height = 1080,
            fps = 30.0,
            durationFrames = 577L,
            audioChannels = 2
        )
        assertEquals("Real imported MP4 must have empty proceduralPatternId", "", importedCloudMp4.proceduralPatternId)

        val timelinePoolItem = MediaPoolItem(
            id = "tl_pool_1",
            name = "Timeline 1",
            type = MediaItemType.TIMELINE,
            width = 1920,
            height = 1080,
            fps = 30.0,
            durationFrames = 240L,
            linkedTimelineId = "tl_empty_1"
        )
        assertEquals("Timeline MediaPoolItem must have empty proceduralPatternId", "", timelinePoolItem.proceduralPatternId)

        val demoShapesPx = io.github.bookcut.studio.core.gfx.ProceduralFrameGenerator.generatePixels(
            "cinema_gradient_shapes", 80, 45, 0L
        )
        val tlThumbPx = io.github.bookcut.studio.engine.media.RealMediaDecoder.decodeFramePixels(
            context = null,
            item = timelinePoolItem,
            frameIndex = 0L,
            width = 80,
            height = 45
        )
        assertFalse(
            "Empty Timeline thumbnail must NEVER render cinema_gradient_shapes demo graphic!",
            tlThumbPx.contentEquals(demoShapesPx)
        )

        val uncachedRealFilmstrip = io.github.bookcut.studio.engine.media.RealMediaDecoder.decodeFilmstripThumbnailOrNull(
            context = null,
            item = importedCloudMp4.copy(proceduralPatternId = "cinema_gradient_shapes"), // even if legacy project had stale patternId!
            frameIndex = 0L,
            width = 88,
            height = 50
        )
        assertTrue(
            "Uncached real cloud MP4 filmstrip must return null (neutral loading slate), never fake demo shapes!",
            uncachedRealFilmstrip == null
        )

        // 2. Single drag of Video+Audio MP4 onto empty timeline inserts BOTH V1 and A1 linked together at frame 0
        val emptyTl = TimelineModel(
            id = "tl_empty_1",
            name = "Timeline 1",
            tracks = listOf(
                TimelineTrack(id = "v1", name = "Video 1", type = TrackType.VIDEO, index = 1),
                TimelineTrack(id = "a1", name = "Audio 1", type = TrackType.AUDIO, index = 1)
            ),
            clips = emptyList()
        )
        val afterSingleDrop = io.github.bookcut.studio.engine.nle.TimelineEditEngine.executeEdit(
            timeline = emptyTl,
            mediaItem = importedCloudMp4,
            sourcePlayheadFrame = 0L,
            action = io.github.bookcut.studio.engine.nle.EditActionType.APPEND_AT_END_SHIFT_F12,
            targetVideoTrack = 1,
            targetAudioTrack = 1,
            projectFps = 30.0,
            mediaPool = listOf(importedCloudMp4)
        )
        val v1Clips = afterSingleDrop.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
        val a1Clips = afterSingleDrop.clips.filter { it.trackType == TrackType.AUDIO && it.trackIndex == 1 }
        assertEquals("Single drag must insert 1 Video clip on V1", 1, v1Clips.size)
        assertEquals("Single drag must insert 1 Audio clip on A1", 1, a1Clips.size)
        assertEquals("V1 and A1 clips must be linked together", a1Clips.first().id, v1Clips.first().linkedClipId)
        assertEquals("A1 and V1 clips must be linked together", v1Clips.first().id, a1Clips.first().linkedClipId)
        assertEquals(0L, v1Clips.first().recordStartFrame)
        assertEquals(0L, a1Clips.first().recordStartFrame)
    }
}
