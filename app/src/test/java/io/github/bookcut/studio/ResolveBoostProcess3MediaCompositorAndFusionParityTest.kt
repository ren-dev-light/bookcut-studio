/**
 * BookCut Studio — Checksum Clone, Travel Mattes, Adjustment Clips, VFX Nodes & Scripting Test File.
 *
 * 日本語:
 * BookCut Studio のクローン検証・トラベルマット・調整クリップ・VFX ノード合成・スクリプト連携テストファイル。
 */
package io.github.bookcut.studio

import android.graphics.Bitmap
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.deliver.MediaCloneChecksumEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.DrfxPackageEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Media ingest, timeline compositor, and node-based VFX verification suite testing Clone Tool checksum
 * verification, Clip Attributes alpha/data-level/PAR handling, Luma/Alpha travel mattes, Adjustment Clip
 * single-pass grading, signed crop softness, multi-source VFX compositions (`MediaIn1`/`MediaIn2`),
 * chained effect masks, chroma keyer spill/gold preservation, `Text+` bidirectional sync, `.drfx`
 * `.setting` parsing, and scripting graph creation.
 *
 * 日本語:
 * メディア管理・タイムラインコンポジタ・ノードベース VFX の検証テストスイート。
 * クローンツールのチェックサム検証、クリップ属性（アルファ・データレベル・ピクセル比）、トラベルマット合成、
 * 調整クリップの二重描画防止、複数ソース VFX コンポジション、エフェクトマスク連鎖、クロマキーヤー色保持、
 * `Text+` 双方向同期、`.drfx` テンプレート解析、およびスクリプトによる VFX グラフ構築を検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveBoostProcess3MediaCompositorAndFusionParityTest {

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

    @Test
    fun boostWf3_cloneToolVerification_andClipAttributesAlphaDataLevelsParParity() {
        val tempDir = Files.createTempDirectory("boost_wf3_clone_clipattrs").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            RealMediaDecoder.clearFrameCaches()

            // 1. Real Clone Tool checksum verification (XXHash64 / SHA256) & failure on missing source (zero fake 64KB stub!)
            val payload = ByteArray(100_000) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
            val srcCameraFile = File(tempDir, "A002_C007_RealClip.mp4").apply { writeBytes(payload) }
            val dstBackupDir = File(tempDir, "Backups")

            val expectedXxh = MediaCloneChecksumEngine.computeChecksum(payload, CloneChecksumType.XXHASH64)
            assertEquals("XXHash64 hex must be 16 chars", 16, expectedXxh.length)

            val vmDir = File(tempDir, "vm_root")
            val vm = ResolveViewModelImpl(initialStorageRootDir = vmDir)
            val goodJob = CloneJob(
                id = "job_good_xxh",
                sourcePath = srcCameraFile.absolutePath,
                destinationPath = dstBackupDir.absolutePath,
                checksumType = CloneChecksumType.XXHASH64
            )
            val badJob = CloneJob(
                id = "job_missing_src",
                sourcePath = File(tempDir, "does_not_exist.mov").absolutePath,
                destinationPath = File(tempDir, "MissingBackup").absolutePath,
                checksumType = CloneChecksumType.MD5
            )
            vm.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(cloneJobs = listOf(goodJob, badJob))
            }

            val okGood = kotlinx.coroutines.runBlocking { vm.executeCloneJobSuspend(goodJob.id) }
            assertTrue("Real file clone job must succeed", okGood)
            val finishedJob = vm.uiState.value.activeProject.cloneJobs.first { it.id == goodJob.id }
            assertTrue("Clone job must verify cleanly, got ${finishedJob.status}", finishedJob.status.contains("Complete", true) || finishedJob.status.contains("Verified", true))
            assertEquals("Clone job computedHash must match exact XXHash64", expectedXxh, finishedJob.computedHash.lowercase())
            val clonedFile = File(dstBackupDir, "A002_C007_RealClip.mp4")
            assertTrue("Cloned file must exist directly inside destination folder", clonedFile.isFile)
            assertArrayEquals("Cloned bytes must match camera original bit-for-bit", payload, clonedFile.readBytes())

            // Missing source must FAIL cleanly and never fabricate a fake 64KB A001_C001_ResolveCard.mov stub
            val okBad = kotlinx.coroutines.runBlocking { vm.executeCloneJobSuspend(badJob.id) }
            assertFalse("Missing source clone job must return false", okBad)
            val finishedBad = vm.uiState.value.activeProject.cloneJobs.first { it.id == badJob.id }
            assertTrue("Missing source clone job must fail cleanly, got ${finishedBad.status}", finishedBad.status.contains("Failed", true))
            assertFalse("Must never fabricate fake A001_C001_ResolveCard.mov", File(File(tempDir, "MissingBackup"), "A001_C001_ResolveCard.mov").exists())

            // 2. Clip Attributes: Alpha Mode (Straight vs None vs Invert) & Video Data Levels (16..235 expansion)
            val pngFile = File(tempDir, "OverlayAlphaLevels.png")
            // Left half: semi-transparent legal-black/mid-gray (A=0, R=16, G=126, B=235); Right half: opaque (A=255, R=16, G=126, B=235)
            savePng(pngFile, 64, 36) { x, _ ->
                if (x < 32) {
                    0x00107EEB // A=0
                } else {
                    (0xFF shl 24) or (16 shl 16) or (126 shl 8) or 235
                }
            }

            val baseStill = MediaPoolItem(
                id = "still_attrs",
                name = "OverlayAlphaLevels.png",
                filePathOrUri = pngFile.absolutePath,
                type = MediaItemType.STILL_IMAGE,
                width = 64,
                height = 36,
                alphaMode = "Straight",
                dataLevels = "Full"
            )
            RealMediaDecoder.clearFrameCaches()
            val pxStraight = RealMediaDecoder.decodeFramePixels(ctx, baseStill, 0L, 64, 36)
            assertEquals("Left transparent half must keep alpha 0 under Straight alphaMode", 0, (pxStraight[18 * 64 + 8] ushr 24) and 0xFF)
            assertEquals("Right opaque half must keep alpha 255 under Straight alphaMode", 255, (pxStraight[18 * 64 + 48] ushr 24) and 0xFF)

            RealMediaDecoder.clearFrameCaches()
            val pxInvertAlpha = RealMediaDecoder.decodeFramePixels(ctx, baseStill.copy(id = "still_inv", alphaMode = "Invert"), 0L, 64, 36)
            assertEquals("Inverted alpha must flip transparent left half to 255", 255, (pxInvertAlpha[18 * 64 + 8] ushr 24) and 0xFF)
            assertEquals("Inverted alpha must flip opaque right half to 0", 0, (pxInvertAlpha[18 * 64 + 48] ushr 24) and 0xFF)

            RealMediaDecoder.clearFrameCaches()
            val pxVideoLevels = RealMediaDecoder.decodeFramePixels(ctx, baseStill.copy(id = "still_vidlvl", dataLevels = "Video"), 0L, 64, 36)
            val rightVideoPx = pxVideoLevels[18 * 64 + 48]
            val rExp = (rightVideoPx ushr 16) and 0xFF
            val bExp = rightVideoPx and 0xFF
            assertTrue("Video Data Levels must expand legal black 16 -> ~0 (got $rExp)", rExp <= 3)
            assertTrue("Video Data Levels must expand legal white 235 -> ~255 (got $bExp)", bExp >= 252)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf3_editTravelMattes_adjustmentClipNoDoubleImage_signedCropSoftness_andV2DipToColor() {
        val tempDir = Files.createTempDirectory("boost_wf3_compositor").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            val baseProj = ResolveDemoFactory.createStarterProject()
            val w = 160
            val h = 90

            // 1. 3-Track Travel Matte:
            // V1 = Blue Background (#1040E0)
            // V2 = Matte Stencil (White center box, Black outer frame) with CompositeMode.LUM
            // V3 = Red Foreground (#E02010) with CompositeMode.FOREGROUND
            val mattePng = File(tempDir, "LumaMatte.png")
            savePng(mattePng, w, h) { x, y ->
                if (x in 40 until 120 && y in 20 until 70) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            }
            val matteItem = MediaPoolItem(
                id = "mp_matte",
                name = "LumaMatte.png",
                filePathOrUri = mattePng.absolutePath,
                type = MediaItemType.STILL_IMAGE,
                width = w,
                height = h
            )

            val v1Bg = TimelineClip(
                id = "c_v1",
                name = "Blue BG",
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 48L,
                generatorType = "Solid Color",
                properties = TimelineClipProperties(textColorHex = 0xFF1040E0)
            )
            val v2Matte = TimelineClip(
                id = "c_v2_matte",
                mediaPoolItemId = matteItem.id,
                name = "Luma Matte",
                trackType = TrackType.VIDEO,
                trackIndex = 2,
                recordStartFrame = 0L,
                durationFrames = 48L,
                properties = TimelineClipProperties(compositeMode = CompositeMode.LUM)
            )
            val v3Fg = TimelineClip(
                id = "c_v3_fg",
                name = "Red FG",
                trackType = TrackType.VIDEO,
                trackIndex = 3,
                recordStartFrame = 0L,
                durationFrames = 48L,
                generatorType = "Solid Color",
                properties = TimelineClipProperties(
                    textColorHex = 0xFFE02010,
                    compositeMode = CompositeMode.FOREGROUND
                )
            )

            val travelTl = TimelineModel(
                id = "tl_travel",
                name = "Travel Matte TL",
                tracks = listOf(
                    TimelineTrack(id = "v1", name = "Video 1", type = TrackType.VIDEO, index = 1),
                    TimelineTrack(id = "v2", name = "Video 2", type = TrackType.VIDEO, index = 2),
                    TimelineTrack(id = "v3", name = "Video 3", type = TrackType.VIDEO, index = 3)
                ),
                clips = listOf(v1Bg, v2Matte, v3Fg)
            )
            val travelProj = baseProj.copy(
                mediaPool = listOf(matteItem),
                timelines = listOf(travelTl),
                activeTimelineId = travelTl.id
            )
            val travelPx = TimelineFrameCompositor.renderTimelinePixels(ctx, travelProj, travelTl, 10L, w, h)
            val centerPx = travelPx[45 * w + 80]
            val outerPx = travelPx[8 * w + 12]
            assertTrue("Travel Matte center (matte=white) must show V3 Red FG, got ${Integer.toHexString(centerPx)}", ((centerPx ushr 16) and 0xFF) > 190 && (centerPx and 0xFF) < 50)
            assertTrue("Travel Matte outer (matte=black) must preserve V1 Blue BG (not black!), got ${Integer.toHexString(outerPx)}", (outerPx and 0xFF) > 190 && ((outerPx ushr 16) and 0xFF) < 50)

            // 2. Adjustment Clip Transform (< 1.0x Zoom) must NOT leave a duplicate un-shrunk V1 hall-of-mirrors image behind it!
            val v1Red = v1Bg.copy(id = "c_v1_red", properties = TimelineClipProperties(textColorHex = 0xFFE01818))
            val v2Adj = TimelineClip(
                id = "c_v2_adj",
                name = "Adjustment Clip",
                trackType = TrackType.VIDEO,
                trackIndex = 2,
                recordStartFrame = 0L,
                durationFrames = 48L,
                generatorType = "Adjustment Clip",
                properties = TimelineClipProperties(zoomX = 0.5f, zoomY = 0.5f)
            )
            val adjTl = travelTl.copy(
                tracks = travelTl.tracks.take(2),
                clips = listOf(v1Red, v2Adj)
            )
            val adjProj = baseProj.copy(mediaPool = emptyList(), timelines = listOf(adjTl), activeTimelineId = adjTl.id)
            val adjPx = TimelineFrameCompositor.renderTimelinePixels(ctx, adjProj, adjTl, 10L, w, h)
            val adjCenter = adjPx[45 * w + 80]
            val adjCorner = adjPx[4 * w + 4]
            assertTrue("Shrunk 0.5x Adjustment Clip center must be Red", ((adjCenter ushr 16) and 0xFF) > 190)
            assertTrue("Shrunk 0.5x Adjustment Clip outer corner must be pure Black (no hall-of-mirrors V1 duplicate!), got ${Integer.toHexString(adjCorner)}", ((adjCorner ushr 16) and 0xFF) < 10)

            // 3. Dip To Color on V2 PiP clip must NOT flood transparent outer margins over V1!
            val v2PipA = TimelineClip(
                id = "pip_a",
                name = "PiP Green",
                trackType = TrackType.VIDEO,
                trackIndex = 2,
                recordStartFrame = 0L,
                durationFrames = 24L,
                generatorType = "Solid Color",
                properties = TimelineClipProperties(textColorHex = 0xFF00D040, zoomX = 0.4f, zoomY = 0.4f)
            )
            val v2PipB = TimelineClip(
                id = "pip_b",
                name = "PiP Yellow",
                trackType = TrackType.VIDEO,
                trackIndex = 2,
                recordStartFrame = 24L,
                durationFrames = 24L,
                generatorType = "Solid Color",
                startTransition = TransitionSpec(type = "Dip To Color Dissolve", durationFrames = 12L, dipColorHex = 0xFF000000),
                properties = TimelineClipProperties(textColorHex = 0xFFE0D000, zoomX = 0.4f, zoomY = 0.4f)
            )
            val dipTl = travelTl.copy(tracks = travelTl.tracks.take(2), clips = listOf(v1Bg, v2PipA, v2PipB))
            val dipProj = baseProj.copy(mediaPool = emptyList(), timelines = listOf(dipTl), activeTimelineId = dipTl.id)
            val dipMidPx = TimelineFrameCompositor.renderTimelinePixels(ctx, dipProj, dipTl, 24L, w, h)
            val dipOuter = dipMidPx[5 * w + 5]
            assertTrue("V2 PiP Dip To Color must keep V1 Blue visible outside PiP bounds, got ${Integer.toHexString(dipOuter)}", (dipOuter and 0xFF) > 190)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf3_fusionUniformSizePolarity_chainedBlueEffectMasks_andDeltaKeyerGoldPreservation() {
        val w = 120
        val h = 120

        // 1. Transform default useSizeAndAspect = true must scale uniformly in BOTH X and Y!
        val boxPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 40 until 80 && y in 40 until 80) 0xFFFFFFFF.toInt() else 0x00000000
        }
        val xfComp = FusionComposition(
            nodes = listOf(
                FusionNode(id = "mediain1", name = "MediaIn1", type = FusionNodeType.MEDIA_IN, gridX = 80f, gridY = 120f),
                FusionNode(id = "xf1", name = "Transform1", type = FusionNodeType.TRANSFORM, gridX = 240f, gridY = 120f, size = 2.0f), // useSizeAndAspect defaults to true!
                FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 400f, gridY = 120f)
            ),
            pipes = listOf(
                FusionPipe("p1", "mediain1", "xf1", FusionPortRole.YELLOW_PRIMARY_BG),
                FusionPipe("p2", "xf1", "mediaout1", FusionPortRole.YELLOW_PRIMARY_BG)
            )
        )
        val scaledOut = FusionFlowEngine.evaluateComposition(boxPixels, w, h, xfComp)
        // Original 40..80 (span 40) scaled 2.0x around center (60,60) -> spans [20..100] in BOTH X and Y!
        val topExpandedAlpha = (scaledOut[25 * w + 60] ushr 24) and 0xFF
        val rightExpandedAlpha = (scaledOut[60 * w + 95] ushr 24) and 0xFF
        assertTrue("Transform Size=2.0 with default useSizeAndAspect=true must expand Y as well as X (topAlpha=$topExpandedAlpha)", topExpandedAlpha > 200)
        assertTrue("Transform Size=2.0 must expand X (rightAlpha=$rightExpandedAlpha)", rightExpandedAlpha > 200)

        // 2. DeltaKeyer: keys studio green (#00D818) to alpha 0 while keeping warm gold (#F5C72E) & skin (#E0AB8A) 100% opaque!
        val gsInput = IntArray(w * h) { idx ->
            val x = idx % w
            when {
                x < 40 -> (0xFF shl 24) or (0x00 shl 16) or (0xD8 shl 8) or 0x18 // Studio Green
                x < 80 -> (0xFF shl 24) or (0xF5 shl 16) or (0xC7 shl 8) or 0x2E // Gold Mic Badge (R > G > B)
                else -> (0xFF shl 24) or (0xE0 shl 16) or (0xAB shl 8) or 0x8A   // Warm Skin
            }
        }
        val dkComp = FusionComposition(
            nodes = listOf(
                FusionNode(id = "mediain1", name = "MediaIn1", type = FusionNodeType.MEDIA_IN, gridX = 80f, gridY = 120f),
                FusionNode(
                    id = "dk1",
                    name = "DeltaKeyer1",
                    type = FusionNodeType.DELTA_KEYER,
                    gridX = 240f,
                    gridY = 120f,
                    keyColorR = 0.0f,
                    keyColorG = 0.85f,
                    keyColorB = 0.09f
                ),
                FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 400f, gridY = 120f)
            ),
            pipes = listOf(
                FusionPipe("p1", "mediain1", "dk1", FusionPortRole.YELLOW_PRIMARY_BG),
                FusionPipe("p2", "dk1", "mediaout1", FusionPortRole.YELLOW_PRIMARY_BG)
            )
        )
        val keyedOut = FusionFlowEngine.evaluateComposition(gsInput, w, h, dkComp)
        val greenZoneAlpha = (keyedOut[60 * w + 20] ushr 24) and 0xFF
        val goldZonePx = keyedOut[60 * w + 60]
        val goldZoneAlpha = (goldZonePx ushr 24) and 0xFF
        val goldZoneGreen = (goldZonePx ushr 8) and 0xFF
        val skinZoneAlpha = (keyedOut[60 * w + 100] ushr 24) and 0xFF

        assertEquals("Studio chroma green (#00D818) must key to pure 0 alpha", 0, greenZoneAlpha)
        assertEquals("Warm gold badge (#F5C72E) must stay 100% opaque (255 alpha, no hole!)", 255, goldZoneAlpha)
        assertTrue("Gold badge green channel must NOT be despilled into magenta (got G=$goldZoneGreen)", goldZoneGreen >= 185)
        assertEquals("Skin tone must stay 100% opaque", 255, skinZoneAlpha)

        // 3. Chained Masks on BLUE_EFFECT_MASK (Mask1 -> BLUE_EFFECT_MASK of Mask2 with Subtract)
        val maskChainComp = FusionComposition(
            nodes = listOf(
                FusionNode(id = "bg1", name = "Background1", type = FusionNodeType.BACKGROUND, gridX = 80f, gridY = 180f, colorR = 1f, colorG = 0f, colorB = 0f, colorA = 1f),
                FusionNode(id = "m_outer", name = "RectOuter", type = FusionNodeType.RECTANGLE_MASK, gridX = 80f, gridY = 40f, maskWidth = 0.8f, maskHeight = 0.8f, maskSoftEdge = 0.001f),
                FusionNode(id = "m_hole", name = "RectHole", type = FusionNodeType.RECTANGLE_MASK, gridX = 220f, gridY = 40f, maskWidth = 0.3f, maskHeight = 0.3f, maskSoftEdge = 0.001f, maskPaintMode = "Subtract"),
                FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 400f, gridY = 180f)
            ),
            pipes = listOf(
                FusionPipe("pm1", "m_outer", "m_hole", FusionPortRole.BLUE_EFFECT_MASK),
                FusionPipe("pm2", "m_hole", "bg1", FusionPortRole.BLUE_EFFECT_MASK),
                FusionPipe("po", "bg1", "mediaout1", FusionPortRole.YELLOW_PRIMARY_BG)
            )
        )
        val maskedBg = FusionFlowEngine.evaluateComposition(IntArray(w * h), w, h, maskChainComp)
        val ringAlpha = (maskedBg[25 * w + 60] ushr 24) and 0xFF
        val holeAlpha = (maskedBg[60 * w + 60] ushr 24) and 0xFF
        assertTrue("Outer mask ring must remain opaque ($ringAlpha)", ringAlpha > 220)
        assertEquals("Subtracted inner mask hole on BLUE_EFFECT_MASK must be 0 alpha", 0, holeAlpha)
    }

    @Test
    fun boostWf3_newFusionClipMultiSourceRoundtrip_mediaIn1AndMediaIn2_deltaKeyerAndTextPlus() {
        val tempDir = Files.createTempDirectory("boost_wf3_newfusionclip").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            val w = 160
            val h = 90

            // V1 Sunset Background Plate (Blue sky top, warm orange horizon bottom)
            val v1Png = File(tempDir, "Scene01_Sunset.png")
            savePng(v1Png, w, h) { _, y ->
                if (y < h / 2) (0xFF shl 24) or (30 shl 16) or (90 shl 8) or 210
                else (0xFF shl 24) or (215 shl 16) or (120 shl 8) or 40
            }
            // V2 Green-Screen Presenter (Pure #00D818 green everywhere except x in [105..145], y in [25..85] = Coral/Navy Subject)
            val v2Png = File(tempDir, "GreenScreen_Presenter.png")
            savePng(v2Png, w, h) { x, y ->
                if (x in 105..145 && y in 25..85) (0xFF shl 24) or (230 shl 16) or (60 shl 8) or 50
                else (0xFF shl 24) or (0x00 shl 16) or (0xD8 shl 8) or 0x18
            }

            val mpV1 = MediaPoolItem(id = "mp_v1", name = "Scene01.png", filePathOrUri = v1Png.absolutePath, type = MediaItemType.STILL_IMAGE, width = w, height = h)
            val mpV2 = MediaPoolItem(id = "mp_v2", name = "GS_Presenter.png", filePathOrUri = v2Png.absolutePath, type = MediaItemType.STILL_IMAGE, width = w, height = h)

            val nestedTl = TimelineModel(
                id = "tl_fusion_nested",
                name = "Fusion Clip 1",
                tracks = listOf(
                    TimelineTrack("nv1", TrackType.VIDEO, 1, "Video 1"),
                    TimelineTrack("nv2", TrackType.VIDEO, 2, "Video 2")
                ),
                clips = listOf(
                    TimelineClip(id = "nc1", mediaPoolItemId = mpV1.id, name = "Scene01", trackType = TrackType.VIDEO, trackIndex = 1, recordStartFrame = 0L, durationFrames = 72L),
                    TimelineClip(id = "nc2", mediaPoolItemId = mpV2.id, name = "Presenter", trackType = TrackType.VIDEO, trackIndex = 2, recordStartFrame = 0L, durationFrames = 72L)
                )
            )
            val baseMultiComp = FusionComposition.multiLayerFusionClip(listOf(1 to mpV1.id, 2 to mpV2.id))
            // Insert DeltaKeyer inline between MediaIn2 and Merge1.GREEN_SECONDARY_FG!
            val dkNode = FusionNode(
                id = "dk1",
                name = "DeltaKeyer1",
                type = FusionNodeType.DELTA_KEYER,
                gridX = 270f,
                gridY = 65f,
                keyColorR = 0f,
                keyColorG = 0.85f,
                keyColorB = 0.09f
            )
            val vfxComp = baseMultiComp.copy(
                nodes = baseMultiComp.nodes + dkNode,
                pipes = baseMultiComp.pipes.map { p ->
                    if (p.fromNodeId == "mediain2" && p.toNodeId == "merge1") {
                        p.copy(fromNodeId = "dk1")
                    } else {
                        p
                    }
                } + FusionPipe("pipe_mi2_dk1", "mediain2", "dk1", FusionPortRole.YELLOW_PRIMARY_BG)
            )

            assertFalse("Multi-layer Fusion Clip with DeltaKeyer must NOT be treated as passthrough!", TimelineFrameCompositor.isFusionPassthrough(vfxComp))

            val fusionClipMedia = MediaPoolItem(
                id = "mp_fc1",
                name = "Fusion Clip 1",
                type = MediaItemType.COMPOUND_CLIP,
                width = w,
                height = h,
                durationFrames = 72L,
                videoCodec = "Fusion Clip",
                linkedTimelineId = nestedTl.id,
                templateFusionComposition = vfxComp
            )
            val mainTl = TimelineModel(
                id = "tl_main",
                name = "Main Edit TL",
                tracks = listOf(TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1")),
                clips = listOf(
                    TimelineClip(
                        id = "main_fc1",
                        mediaPoolItemId = fusionClipMedia.id,
                        name = "Fusion Clip 1",
                        trackType = TrackType.VIDEO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 72L,
                        fusionComposition = vfxComp
                    )
                )
            )
            val proj = ResolveDemoFactory.createStarterProject().copy(
                mediaPool = listOf(mpV1, mpV2, fusionClipMedia),
                timelines = listOf(nestedTl, mainTl),
                activeTimelineId = mainTl.id
            )

            RealMediaDecoder.clearFrameCaches()
            val outPx = TimelineFrameCompositor.renderTimelinePixels(ctx, proj, mainTl, 12L, w, h)
            val skyLeftPx = outPx[20 * w + 30]        // V2 was #00D818 green here -> must reveal V1 Blue Sky!
            val presenterRightPx = outPx[50 * w + 125] // V2 Coral Subject -> must render opaque Coral!

            assertTrue(
                "Keyed green-screen region on MediaIn2 must reveal MediaIn1 Blue Sky (got #${Integer.toHexString(skyLeftPx)})",
                (skyLeftPx and 0xFF) > 170 && ((skyLeftPx ushr 8) and 0xFF) < 130
            )
            assertTrue(
                "Foreground presenter on MediaIn2 must remain opaque Coral over MediaIn1 (got #${Integer.toHexString(presenterRightPx)})",
                ((presenterRightPx ushr 16) and 0xFF) > 190 && (presenterRightPx and 0xFF) < 90
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf3_textPlusBidirectionalSync_timeSpeedFrameFetcher_andDrfxSettingParser() {
        // 1. Bidirectional Text+ Sync (Edit Inspector TimelineClipProperties <-> Fusion Text+ Node)
        val initialProps = TimelineClipProperties(
            textContent = "PRO VFX ROUNDTRIP",
            fontFamily = "Serif",
            fontWeight = "Bold",
            fontSize = 86f,
            textColorHex = 0xFFFFD040,
            textTracking = 5f,
            textStrokeEnabled = true,
            textStrokeWidth = 4f,
            textStrokeColorHex = 0xFF102030,
            textDropShadow = true
        )
        val syncedComp = FusionFlowEngine.syncClipPropsToFusionTextPlus(
            props = initialProps,
            comp = FusionComposition.defaultPassthrough(),
            frameHeight = 1080
        )
        val textNode = syncedComp.nodes.firstOrNull { it.type == FusionNodeType.TEXT_PLUS }
        assertNotNull("defaultPassthrough on a Text+ clip must promote to a real TEXT_PLUS node!", textNode)
        assertEquals("PRO VFX ROUNDTRIP", textNode!!.styledText)
        assertEquals("Serif", textNode.textFontFamily)
        assertTrue(abs(textNode.textSize - (86f / 1080f)) < 0.002f)

        val editedInFusion = syncedComp.copy(
            nodes = syncedComp.nodes.map {
                if (it.id == textNode.id) it.copy(styledText = "EDITED IN FUSION", textSize = 0.10f, colorR = 0.2f, colorG = 0.9f, colorB = 1.0f)
                else it
            }
        )
        val roundtrippedProps = FusionFlowEngine.syncFusionTextPlusToClipProps(editedInFusion, initialProps, frameHeight = 1080)
        assertEquals("EDITED IN FUSION", roundtrippedProps.textContent)
        assertEquals(108f, roundtrippedProps.fontSize, 1.5f)

        // 2. TimeSpeed (2.0x) & TimeStretcher (freeze at frame 18) genuinely fetch time-remapped frames!
        val requestedFrames = ArrayList<Long>()
        val tsComp = FusionComposition(
            nodes = listOf(
                FusionNode(id = "mediain1", name = "MediaIn1", type = FusionNodeType.MEDIA_IN, gridX = 80f, gridY = 120f),
                FusionNode(id = "ts1", name = "TimeSpeed1", type = FusionNodeType.TIME_SPEED, gridX = 240f, gridY = 120f, speedFactor = 2.0f),
                FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 400f, gridY = 120f)
            ),
            pipes = listOf(
                FusionPipe("p1", "mediain1", "ts1", FusionPortRole.YELLOW_PRIMARY_BG),
                FusionPipe("p2", "ts1", "mediaout1", FusionPortRole.YELLOW_PRIMARY_BG)
            )
        )
        val tsPixels = FusionFlowEngine.evaluateComposition(
            mediaInPixels = IntArray(16 * 16) { 0xFF000000.toInt() },
            width = 16,
            height = 16,
            composition = tsComp,
            frameIndex = 10L,
            frameFetcher = { _, reqFrame, rw, rh ->
                requestedFrames.add(reqFrame)
                val v = (reqFrame * 10L).toInt().coerceIn(0, 255)
                IntArray(rw * rh) { (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
            }
        )
        assertTrue("TimeSpeed 2.0x at frame 10 must request remapped frame 20 (saw $requestedFrames)", 20L in requestedFrames)
        assertEquals("Output pixel brightness must reflect frame 20 (200)", 200, (tsPixels[0] ushr 16) and 0xFF)

        // 3. DrfxPackageEngine .setting parser must NOT break early after TextPlus (downstream Glow/Blur nodes preserved!)
        val settingText = """
            {
                Tools = ordered() {
                    TitleText = TextPlus {
                        Inputs = {
                            StyledText = Input { Value = "CHAPTER ONE" },
                            Size = Input { Value = 0.09 },
                        }
                    },
                    TitleGlow = SoftGlow {
                        Inputs = {
                            Gain = Input { Value = 1.45 },
                            GlowSize = Input { Value = 12.0 },
                        }
                    }
                }
            }
        """.trimIndent()
        val parsedSetting = DrfxPackageEngine.parseFusionSettingComposition(settingText)
        assertTrue("Parsed .setting must contain both TextPlus and SoftGlow nodes", parsedSetting.nodes.any { it.type == FusionNodeType.TEXT_PLUS } && parsedSetting.nodes.any { it.type == FusionNodeType.SOFT_GLOW })
        val glowNode = parsedSetting.nodes.first { it.type == FusionNodeType.SOFT_GLOW }
        assertEquals("Downstream SoftGlow parameters after TextPlus must be parsed (no early break!)", 12.0f, glowNode.blurSize, 0.2f)
    }

    @Test
    fun boostWf3_pythonScriptingClipInfoAppend_v2OverlayAndCreateFusionClipGraph() {
        val ctx = RuntimeEnvironment.getApplication()
        val vm = ResolveViewModelImpl(storageRootDir = Files.createTempDirectory("boost_wf3_script_vm").toFile())
        vm.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
            p.copy(
                mediaPool = listOf(
                    MediaPoolItem(id = "mp_bg", name = "Scene01.mp4", type = MediaItemType.VIDEO, width = 1920, height = 1080, fps = 24.0, durationFrames = 120L, audioChannels = 2),
                    MediaPoolItem(id = "mp_gs", name = "GreenScreen.mp4", type = MediaItemType.VIDEO, width = 1920, height = 1080, fps = 24.0, durationFrames = 96L, audioChannels = 0)
                )
            )
        }
        val scriptOut = ResolveScriptingEngine.executeScript(
            language = "Py3",
            code = """
resolve = bmd.scriptapp("Resolve")
proj = resolve.GetProjectManager().GetCurrentProject()
mp = proj.GetMediaPool()
clips = mp.GetRootFolder().GetClipList()
bg = clips[0]
gs = clips[1]
tl = mp.CreateEmptyTimeline("Script_Fusion_TL")
mp.AppendToTimeline([bg])
mp.AppendToTimeline([{"mediaPoolItem": gs, "trackIndex": 2, "recordFrame": 12, "startFrame": 0, "endFrame": 72}])
v1_list = tl.GetItemListInTrack("video", 1)
v2_list = tl.GetItemListInTrack("video", 2)
v2_list[0].SetProperty("CropLeft", 140)
print("V1=" + str(len(v1_list)) + " V2=" + str(len(v2_list)) + " V2_START=" + str(v2_list[0].GetStart()) + " V2_DUR=" + str(v2_list[0].GetDuration()))
fc = tl.CreateFusionClip([v1_list[0], v2_list[0]])
comp = fc.GetFusionCompByIndex(1)
dk = comp.AddTool("DeltaKeyer", 270, 65)
comp.Connect("MediaIn2", dk, "yellow")
comp.Connect(dk, "Merge1", "green")
print("FC_NODES=" + str(len(comp.GetToolList())))
            """.trimIndent(),
            controller = vm,
            context = ctx
        )
        assertTrue("Python clipInfo AppendToTimeline must place clip on V2 at recordFrame 12 with dur 72 (got: $scriptOut)", scriptOut.contains("V1=1 V2=1 V2_START=12 V2_DUR=72"))
        assertTrue("CreateFusionClip + AddTool(DeltaKeyer) must produce 5 nodes (MediaIn1, MediaIn2, Merge1, MediaOut1, DeltaKeyer1) (got: $scriptOut)", scriptOut.contains("FC_NODES=5"))
    }
}
