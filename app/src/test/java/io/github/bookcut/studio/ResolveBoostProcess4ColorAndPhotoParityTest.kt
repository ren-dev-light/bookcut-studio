/**
 * BookCut Studio — Color Managed Pipeline, Node Topologies, Remote Grades, LUT Export & Photo Test File.
 *
 * 日本語:
 * BookCut Studio のカラーマネジメント・ノードトポロジ・リモートグレード・LUT 出力・Photo 現像テストファイル。
 */
package io.github.bookcut.studio

import android.graphics.Bitmap
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.CubeLutEngine
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import io.github.bookcut.studio.ui.color.ColorGraphMutations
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
 * Color grading and Photo development verification suite covering HDR zone exposure without double-IDT
 * artifacts on Adjustment/Compound clips, complex node topologies (matte-only nodes, alpha output,
 * Splitter/Combiner bypass, Parallel Mixer node deletion), multi-level stack highlight isolation,
 * Power Window & Qualifier continuity, Remote Grades, node locking, 33pt/65pt `.cube` LUT export,
 * and Photo film grain, crop-independent effects, and wide-gamut CIE scopes.
 *
 * 日本語:
 * カラーグレーディングおよび Photo 現像エンジンの検証テストスイート。
 * カラーマネジメント環境下での HDR ゾーン露出と二重 IDT 防止、複雑なノード構成（マット専用ノード・アルファ出力・
 * スプリッター／コンバイナー・パラレルミキサー削除）、マルチレベルスタックのハイライト表示、パワーウィンドウと
 * クオリファイア連続性、リモートグレード、33/65 点 `.cube` LUT 書き出し、Photo フィルムグレイン・CIE スコープを検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveBoostProcess4ColorAndPhotoParityTest {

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
    fun boostWf4_hdrPaletteNoDoubleExposure_andRcmAdjustmentAndCompoundNoDoubleIdt() {
        val tempDir = Files.createTempDirectory("boost_wf4_hdr_rcm").toFile()
        try {
            val ctx = RuntimeEnvironment.getApplication()
            RealMediaDecoder.clearFrameCaches()
            val w = 64
            val h = 36

            // 1. HDR Palette mirrored field deduplication: UI sets BOTH hdrGlobalExp AND hdrPalette.global.exposure = +1.0f
            val midGray = IntArray(w * h) { (0xFF shl 24) or (90 shl 16) or (90 shl 8) or 90 }
            val legacyOnlyNode = ColorNode(id = "n1", nodeNumber = 1, hdrGlobalExp = 1.0f)
            val mirroredUiNode = ColorNode(
                id = "n1",
                nodeNumber = 1,
                hdrGlobalExp = 1.0f,
                hdrPalette = HdrPaletteSpec(global = HdrZoneSpec(exposure = 1.0f))
            )
            val outLegacy = ColorGradingEngine.evaluateNodeGraph(
                midGray, w, h,
                ColorNodeGraph(
                    nodes = listOf(legacyOnlyNode),
                    connections = listOf(
                        ColorGraphConnection("c1", "source", "n1"),
                        ColorGraphConnection("c2", "n1", "output")
                    )
                )
            )
            val outMirrored = ColorGradingEngine.evaluateNodeGraph(
                midGray, w, h,
                ColorNodeGraph(
                    nodes = listOf(mirroredUiNode),
                    connections = listOf(
                        ColorGraphConnection("c1", "source", "n1"),
                        ColorGraphConnection("c2", "n1", "output")
                    )
                )
            )
            val rLegacy = (outLegacy[0] ushr 16) and 0xFF
            val rMirrored = (outMirrored[0] ushr 16) and 0xFF
            assertTrue("+1 EV HDR Global exposure must brighten mid-gray (got $rMirrored)", rMirrored > 115)
            assertTrue(
                "Mirrored UI HDR Global exposure must NOT double-expose (+2 EV) vs single +1 EV (legacy=$rLegacy, mirrored=$rMirrored)",
                abs(rLegacy - rMirrored) <= 2
            )

            // 2. RCM v2 (Studio Wide Gamut / Studio Intermediate -> Rec.709 Gamma 2.4):
            // An ungraded Adjustment Clip on V2 MUST NOT apply a second IDT to underneath V1 pixels!
            val platePng = File(tempDir, "WarmPlate.png")
            savePng(platePng, w, h) { _, _ -> (0xFF shl 24) or (200 shl 16) or (120 shl 8) or 60 }
            val mediaPlate = MediaPoolItem(
                id = "mp_warm",
                name = "WarmPlate.png",
                filePathOrUri = platePng.absolutePath,
                type = MediaItemType.STILL_IMAGE,
                width = w,
                height = h,
                inputColorSpace = ResolveColorSpace.REC_709,
                inputGamma = ResolveGammaCurve.GAMMA_2_4
            )
            val v1Clip = TimelineClip(
                id = "tl_v1",
                mediaPoolItemId = mediaPlate.id,
                name = "WarmPlate",
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 48L,
                sourceStartFrame = 0L,
                sourceMaxFrames = 48L
            )
            val rcmSettings = ProjectSettings(
                timelineResolutionWidth = w,
                timelineResolutionHeight = h,
                colorScienceMode = ColorScienceMode.DAVINCI_YRGB_COLOR_MANAGED,
                timelineColorSpace = ResolveColorSpace.DAVINCI_WIDE_GAMUT.displayName,
                outputColorSpace = "Rec.709 Gamma 2.4"
            )
            val baseTl = TimelineModel(
                id = "tl_rcm",
                name = "RCM Timeline",
                tracks = listOf(
                    TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1"),
                    TimelineTrack("v2", TrackType.VIDEO, 2, "Video 2")
                ),
                clips = listOf(v1Clip)
            )
            val projDirect = ResolveDemoFactory.createStarterProject().copy(
                settings = rcmSettings,
                mediaPool = listOf(mediaPlate),
                timelines = listOf(baseTl),
                activeTimelineId = baseTl.id
            )
            val pxDirect = TimelineFrameCompositor.renderTimelinePixels(ctx, projDirect, baseTl, 10L, w, h)

            val adjClip = TimelineClip(
                id = "tl_adj_v2",
                mediaPoolItemId = null,
                name = "Adjustment Clip",
                trackType = TrackType.VIDEO,
                trackIndex = 2,
                recordStartFrame = 0L,
                durationFrames = 48L,
                sourceStartFrame = 0L,
                sourceMaxFrames = 48L,
                generatorType = "Adjustment Clip"
            )
            val adjTl = baseTl.copy(clips = listOf(v1Clip, adjClip))
            val projWithAdj = projDirect.copy(timelines = listOf(adjTl))
            val pxWithAdj = TimelineFrameCompositor.renderTimelinePixels(ctx, projWithAdj, adjTl, 10L, w, h)

            val rDir = (pxDirect[w * (h / 2) + (w / 2)] ushr 16) and 0xFF
            val rAdj = (pxWithAdj[w * (h / 2) + (w / 2)] ushr 16) and 0xFF
            assertTrue(
                "Ungraded Adjustment Clip in RCM v2 must NOT double-IDT underlying V1 track (direct=$rDir, withAdj=$rAdj)!",
                abs(rDir - rAdj) <= 3
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf4_nodeGraphTopologies_matteOnlyNode_alphaOutput_splitterCombinerDisable_andParallelDelete() {
        val w = 40
        val h = 24

        // 1. Matte-only Serial node (RGB In + Blue Key Out, no RGB Out) must NOT trip hasDisconnectedNode()!
        val matteNode = ColorNode(
            id = "n_matte",
            nodeNumber = 1,
            powerWindow = PowerWindowSpec(enabled = true, shape = PowerWindowShape.LINEAR, centerX = 0.5f, centerY = 0.5f, sizeX = 0.25f, sizeY = 0.25f, softness = 0f)
        )
        val gradeNode = ColorNode(id = "n_grade", nodeNumber = 2, gainR = 1.8f)
        val matteGraph = ColorNodeGraph(
            nodes = listOf(matteNode, gradeNode),
            connections = listOf(
                ColorGraphConnection("c_src_m", "source", "n_matte", isKeyChannel = false),
                ColorGraphConnection("c_src_g", "source", "n_grade", isKeyChannel = false),
                ColorGraphConnection("ck_m_g", "n_matte", "n_grade", isKeyChannel = true),
                ColorGraphConnection("c_g_out", "n_grade", "output", isKeyChannel = false)
            ),
            selectedNodeId = "n_grade"
        )
        assertFalse("Matte-only node with RGB In + Blue Key Out must NOT be flagged disconnected!", matteGraph.hasDisconnectedNode())
        val gray = IntArray(w * h) { 0xFF808080.toInt() }
        val matteGraded = ColorGradingEngine.evaluateNodeGraph(gray, w, h, matteGraph)
        val centerR = (matteGraded[(h / 2) * w + (w / 2)] ushr 16) and 0xFF
        val cornerR = (matteGraded[0] ushr 16) and 0xFF
        assertTrue("Center inside Matte-only node window must receive Red gain (got $centerR)", centerR > 180)
        assertEquals("Corner outside Matte-only node window must remain ungraded 128", 128, cornerR)

        // 2. Alpha Output (`hasAlphaOutput = true` + Blue Key wire to "output") must modulate output alpha!
        val alphaGraph = ColorNodeGraph(
            nodes = listOf(matteNode),
            connections = listOf(
                ColorGraphConnection("c_src_m", "source", "n_matte", isKeyChannel = false),
                ColorGraphConnection("c_m_out", "n_matte", "output", isKeyChannel = false),
                ColorGraphConnection("ck_m_out", "n_matte", "output", isKeyChannel = true)
            ),
            hasAlphaOutput = true
        )
        val alphaOut = ColorGradingEngine.evaluateNodeGraph(gray, w, h, alphaGraph)
        val centerA = (alphaOut[(h / 2) * w + (w / 2)] ushr 24) and 0xFF
        val cornerA = (alphaOut[0] ushr 24) and 0xFF
        assertEquals("Inside PowerWindow must remain opaque 255 on Alpha Output", 255, centerA)
        assertEquals("Outside PowerWindow must become transparent 0 on Alpha Output", 0, cornerA)

        // 3. Disabling a Splitter/Combiner node (`Ctrl+D`) must preserve full RGB color, NOT output monochrome Ch0!
        val warmSrc = IntArray(w * h) { (0xFF shl 24) or (220 shl 16) or (110 shl 8) or 45 }
        val base1 = ColorNodeGraph.defaultSingleNode()
        val splitGraph = ColorGraphMutations.addParallelOrLayerBranch(base1, ColorNodeType.SPLITTER_COMBINER)
        val combiner = splitGraph.nodes.last { it.type == ColorNodeType.SPLITTER_COMBINER }
        val disabledCombGraph = splitGraph.copy(
            nodes = splitGraph.nodes.map { if (it.id == combiner.id) it.copy(enabled = false) else it }
        )
        val splitOut = ColorGradingEngine.evaluateNodeGraph(warmSrc, w, h, disabledCombGraph)
        val outPx = splitOut[0]
        assertTrue("Disabled Combiner must preserve R~220 (got ${(outPx ushr 16) and 0xFF})", abs(((outPx ushr 16) and 0xFF) - 220) <= 3)
        assertTrue("Disabled Combiner must preserve G~110 (got ${(outPx ushr 8) and 0xFF})", abs(((outPx ushr 8) and 0xFF) - 110) <= 3)
        assertTrue("Disabled Combiner must preserve B~45 (got ${outPx and 0xFF})", abs((outPx and 0xFF) - 45) <= 3)

        // 4. Deleting one branch of a Parallel Mixer must keep the Parallel Mixer intact (NOT flatten to serial)!
        val parGraph = ColorGraphMutations.addParallelOrLayerBranch(
            ColorGraphMutations.addParallelOrLayerBranch(base1, ColorNodeType.PARALLEL_MIXER),
            ColorNodeType.PARALLEL_MIXER
        )
        val branchNodes = parGraph.nodes.filter { it.type == ColorNodeType.SERIAL_CORRECTOR }
        assertTrue("Should have >= 3 corrector branches", branchNodes.size >= 3)
        val afterBranchDelete = ColorGraphMutations.deleteNode(parGraph, branchNodes.last().id)
        assertFalse("Deleting a Parallel branch must leave zero disconnected nodes", afterBranchDelete.hasDisconnectedNode())
        assertTrue(
            "Deleting one Parallel branch must preserve the Parallel Mixer node!",
            afterBranchDelete.nodes.any { it.type == ColorNodeType.PARALLEL_MIXER }
        )
    }

    @Test
    fun boostWf4_highlightAllStackLevels_cleanRcmSurround_powerWindowContinuity_andQualifierInOutRatio() {
        val w = 64
        val h = 36
        val vividBlue = IntArray(w * h) { (0xFF shl 24) or (20 shl 16) or (90 shl 8) or 230 }

        // 1. Highlight mode on GROUP_PRE_CLIP in RCM v2 must short-circuit downstream stack AND keep #808080 surround unshifted!
        val preWinNode = ColorNode(
            id = "pre_01",
            nodeNumber = 1,
            powerWindow = PowerWindowSpec(enabled = true, shape = PowerWindowShape.LINEAR, centerX = 0.5f, centerY = 0.5f, sizeX = 0.25f, sizeY = 0.25f, softness = 0f)
        )
        val group = ColorGroup(
            id = "grp_1",
            name = "Group 1",
            preClipGraph = ColorNodeGraph(
                nodes = listOf(preWinNode),
                connections = listOf(
                    ColorGraphConnection("c1", "source", "pre_01"),
                    ColorGraphConnection("c2", "pre_01", "output")
                ),
                selectedNodeId = "pre_01"
            ),
            postClipGraph = ColorNodeGraph(
                nodes = listOf(ColorNode(id = "post_01", nodeNumber = 1, gainR = 2.0f)),
                connections = listOf(
                    ColorGraphConnection("p1", "source", "post_01"),
                    ColorGraphConnection("p2", "post_01", "output")
                )
            )
        )
        val clip = TimelineClip(
            id = "tl_c1",
            mediaPoolItemId = "mp_1",
            name = "Clip 1",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 48L,
            sourceStartFrame = 0L,
            sourceMaxFrames = 48L,
            colorGroupId = group.id
        )
        val rcmProj = ResolveDemoFactory.createStarterProject().copy(
            settings = ProjectSettings(
                colorScienceMode = ColorScienceMode.DAVINCI_YRGB_COLOR_MANAGED,
                timelineColorSpace = ResolveColorSpace.DAVINCI_WIDE_GAMUT.displayName,
                outputColorSpace = "Rec.709 Gamma 2.4"
            ),
            colorGroups = listOf(group)
        )
        val hlPixels = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
            sourcePixels = vividBlue,
            width = w,
            height = h,
            project = rcmProj,
            clip = clip,
            mediaItem = null,
            highlightMatteNodeId = "pre_01",
            highlightMode = HighlightViewMode.COLOR,
            applyRcmOutputTransform = true,
            highlightStackLevel = ColorNodeStackLevel.GROUP_PRE_CLIP
        )
        val outsideCorner = hlPixels[0]
        val outR = (outsideCorner ushr 16) and 0xFF
        val outG = (outsideCorner ushr 8) and 0xFF
        val outB = outsideCorner and 0xFF
        assertTrue("Highlight surround outside window must stay neutral ~128 gray (got R=$outR G=$outG B=$outB)", abs(outR - 128) <= 3 && abs(outG - 128) <= 3 && abs(outB - 128) <= 3)
        val insideCenter = hlPixels[(h / 2) * w + (w / 2)]
        assertTrue("Highlight center inside window must show blue image (B=${insideCenter and 0xFF})", (insideCenter and 0xFF) > 180)

        // 2. PowerWindow Pan continuity across 1.0f -> 2.0f (zero 100x jump at 1.5f!)
        val gray = IntArray(w * h) { 0xFF808080.toInt() }
        fun evalAtPan(panVal: Float): Int {
            val g = ColorNodeGraph(
                nodes = listOf(
                    ColorNode(
                        id = "n1",
                        nodeNumber = 1,
                        gainR = 2.0f,
                        powerWindow = PowerWindowSpec(enabled = true, shape = PowerWindowShape.LINEAR, centerX = 0.5f, centerY = 0.5f, sizeX = 0.2f, sizeY = 0.2f, pan = panVal, softness = 20f)
                    )
                ),
                connections = listOf(ColorGraphConnection("c1", "source", "n1"), ColorGraphConnection("c2", "n1", "output"))
            )
            val px = ColorGradingEngine.evaluateNodeGraph(gray, w, h, g)
            // Sample right edge of window (x = ~0.70 * w)
            return (px[(h / 2) * w + (w * 70 / 100)] ushr 16) and 0xFF
        }
        val rPan1 = evalAtPan(1.0f)
        val rPan2 = evalAtPan(2.0f)
        assertTrue("Pan=1.0 -> Pan=2.0 (+1% shift) must be continuous without 100x teleportation (r1=$rPan1, r2=$rPan2)", abs(rPan2 - rPan1) <= 25)

        // 3. Qualifier In/Out Ratio must work even when blurRadius == 0f!
        val gradSrc = IntArray(w * h) { idx ->
            val x = idx % w
            val lum = (x * 255) / (w - 1)
            (0xFF shl 24) or (lum shl 16) or (lum shl 8) or lum
        }
        fun evalQualInOut(ratio: Float): Int {
            val qNode = ColorNode(
                id = "nq",
                nodeNumber = 1,
                gainR = 2.0f,
                qualifier = HslQualifierSpec(
                    enabled = true,
                    mode = QualifierMode.LUM,
                    hueEnabled = false,
                    satEnabled = false,
                    lumEnabled = true,
                    lumLow = 40f,
                    lumHigh = 100f,
                    lumSoftness = 30f,
                    blurRadius = 0f,
                    inOutRatio = ratio
                )
            )
            val g = ColorNodeGraph(
                nodes = listOf(qNode),
                connections = listOf(ColorGraphConnection("c1", "source", "nq"), ColorGraphConnection("c2", "nq", "output"))
            )
            val out = ColorGradingEngine.evaluateNodeGraph(gradSrc, w, h, g)
            var boostedCount = 0
            for (px in out) {
                val r = (px ushr 16) and 0xFF
                val gCh = (px ushr 8) and 0xFF
                if (r > gCh + 10) boostedCount++
            }
            return boostedCount
        }
        val expanded = evalQualInOut(80f)
        val contracted = evalQualInOut(-80f)
        assertTrue(
            "Qualifier In/Out Ratio +80 vs -80 must expand/contract soft matte even when blurRadius == 0 (expanded=$expanded, contracted=$contracted)!",
            expanded != contracted
        )
    }

    @Test
    fun boostWf4_remoteGrades_nodeLock_pythonSetCdlNode2Power_and33Pt65PtCubeLutExport() {
        val tempDir = Files.createTempDirectory("boost_wf4_script_lut").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = File(tempDir, "vm_store"))
            val clipId = vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.trackType == TrackType.VIDEO }.id
            val mediaId = vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == clipId }.mediaPoolItemId!!

            // 1. Enable Remote Grades on the video clip and verify Alt+S & Printer Lights mutate remoteColorNodeGraph!
            vm.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
                p.copy(
                    mediaPool = p.mediaPool.map {
                        if (it.id == mediaId) it.copy(remoteColorNodeGraph = ColorNodeGraph.defaultSingleNode()) else it
                    },
                    timelines = p.timelines.map { tl ->
                        tl.copy(clips = tl.clips.map { if (it.id == clipId) it.copy(useRemoteGrades = true) else it })
                    }
                )
            }
            vm.switchPage(ResolvePage.COLOR)
            vm.updateUi { it.copy(selectedTimelineClipIds = setOf(clipId), colorNodeStackLevel = ColorNodeStackLevel.CLIP) }

            vm.appendColorNodeToActiveClip(ColorNodeType.SERIAL_CORRECTOR)
            val remoteAfterAppend = vm.uiState.value.activeProject.mediaPool.first { it.id == mediaId }.remoteColorNodeGraph!!
            assertEquals("Alt+S under Remote Grades must append Node 2 to remoteColorNodeGraph!", 2, remoteAfterAppend.nodes.size)

            // 2. Lock Node 2 and verify toggleSelectedColorNodeEnabled respects node.isLocked!
            vm.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
                p.copy(
                    mediaPool = p.mediaPool.map { item ->
                        if (item.id != mediaId) item else {
                            val rg = item.remoteColorNodeGraph!!
                            item.copy(remoteColorNodeGraph = rg.copy(nodes = rg.nodes.map { n ->
                                if (n.id == rg.selectedNodeId) n.copy(isLocked = true) else n
                            }))
                        }
                    }
                )
            }
            vm.toggleSelectedColorNodeEnabled()
            val lockedSelected = vm.uiState.value.activeProject.mediaPool.first { it.id == mediaId }
                .remoteColorNodeGraph!!.nodes.last()
            assertTrue("Locked node must remain enabled when Ctrl+D is pressed!", lockedSelected.enabled)

            // Unlock Node 2 for Python SetCDL & LUT export test
            vm.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
                p.copy(
                    mediaPool = p.mediaPool.map { item ->
                        if (item.id != mediaId) item else {
                            val rg = item.remoteColorNodeGraph!!
                            item.copy(remoteColorNodeGraph = rg.copy(nodes = rg.nodes.map { it.copy(isLocked = false) }))
                        }
                    }
                )
            }

            // 3. Python Scripting: SetCDL on NodeIndex 2 WITH Power + SetNodeLabel + GetNumNodes + ExportLUT (33pt & 65pt)
            val lut33File = File(tempDir, "Grade33.cube")
            val lut65File = File(tempDir, "Grade65.cube")
            val pyCode = """
resolve = bmd.scriptapp("Resolve")
proj = resolve.GetProjectManager().GetCurrentProject()
tl = proj.GetCurrentTimeline()
item = tl.GetItemListInTrack("video", 1)[0]
n_count = item.GetNumNodes()
item.SetNodeLabel(2, "GoldenHour_CDL")
ok_cdl = item.SetCDL({"NodeIndex": "2", "Slope": "1.24 1.03 0.80", "Offset": "-0.02 0.00 0.03", "Power": "0.94 0.98 1.05", "Saturation": "1.30"})
lbl2 = item.GetNodeLabel(2)
ok33 = item.ExportLUT(resolve.EXPORT_LUT_33PTCUBE, "${lut33File.absolutePath.replace("\\", "/")}")
ok65 = item.ExportLUT(resolve.EXPORT_LUT_65PTCUBE, "${lut65File.absolutePath.replace("\\", "/")}")
still = tl.GrabStill()
print("NODES=" + str(n_count) + " CDL=" + str(ok_cdl) + " LBL=" + str(lbl2) + " LUT33=" + str(ok33) + " LUT65=" + str(ok65))
""".trimIndent()
            val out = ResolveScriptingEngine.executeScript("Python", pyCode, vm)
            assertTrue("Python Color script must succeed: $out", out.contains("NODES=2") && out.contains("CDL=True") && out.contains("LBL=GoldenHour_CDL"))

            val updatedGraph = vm.uiState.value.activeProject.mediaPool.first { it.id == mediaId }.remoteColorNodeGraph!!
            val n1 = updatedGraph.nodes[0]
            val n2 = updatedGraph.nodes[1]
            assertEquals("Node 1 gainR must remain untouched at 1.0f when SetCDL targets NodeIndex 2!", 1.0f, n1.gainR, 1e-4f)
            assertEquals("Node 2 gainR must equal CDL Slope R 1.24", 1.24f, n2.gainR, 1e-3f)
            assertEquals("Node 2 Power R=0.94 must map to gammaR = 1 - 0.94 = +0.06", 0.06f, n2.gammaR, 1e-3f)
            assertEquals("Node 2 Power B=1.05 must map to gammaB = 1 - 1.05 = -0.05", -0.05f, n2.gammaB, 1e-3f)
            assertTrue("Timeline.GrabStill() must append a still to galleryStills", vm.uiState.value.activeProject.galleryStills.isNotEmpty())

            assertTrue("Exported 33-point .cube file must exist", lut33File.isFile)
            assertTrue("Exported 65-point .cube file must exist", lut65File.isFile)
            val parsed33 = CubeLutEngine.parseCubeLut("Grade33", lut33File.readText())
            val parsed65 = CubeLutEngine.parseCubeLut("Grade65", lut65File.readText())
            assertEquals("33-pt LUT size must be 33", 33, parsed33.size)
            assertEquals("65-pt LUT size must be 65", 65, parsed65.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun boostWf4_photoEffects_filmGrain_cropScaleIndependence_customLut_andWideGamutCieScopes() {
        val w = 80
        val h = 45
        val basePhoto = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val r = (60 + (x * 160) / w).coerceIn(0, 255)
            val g = (80 + (y * 120) / h).coerceIn(0, 255)
            val b = 120
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        // 1. Photo Effects: CineFocus ("cine_focus"), Sharpen ("sharpen"), Contrast Pop ("contrast_pop"), and Film Grain ("film_grain")
        for (fxId in listOf("cine_focus", "sharpen", "contrast_pop", "colored_border", "comic_book", "film_grain")) {
            val ver = PhotoGradeVersion(
                appliedEffects = listOf(AppliedEffectInstance(id = fxId, effectId = fxId, displayName = fxId, enabled = true, parameters = mapOf("amount" to 0.7f, "strength" to 0.7f)))
            )
            val fxOut = ColorGradingEngine.evaluatePhotoVersion(basePhoto, w, h, isRaw = false, version = ver)
            assertFalse("Photo effect '$fxId' must NOT be a silent no-op!", basePhoto.contentEquals(fxOut))
        }

        // 2. Photo Crop resolution independence (`cropLeft = 480f` = 25% of 1920 reference width across both 80x45 and 320x180!)
        val cropVer = PhotoGradeVersion(
            sourceCropping = PhotoSourceCropping(cropLeft = 480f)
        )
        val thumbOut = ColorGradingEngine.evaluatePhotoVersion(basePhoto, w, h, isRaw = false, version = cropVer)
        assertEquals("Pixel x=10 (< 25% of 80) must be cropped black/transparent", 0, (thumbOut[(h / 2) * w + 10] ushr 16) and 0xFF)
        assertTrue("Pixel x=30 (> 25% of 80) must remain uncropped!", ((thumbOut[(h / 2) * w + 30] ushr 16) and 0xFF) > 60)

        // 3. Custom .cube LUT inside PhotoGradeVersion.nodeGraph must apply when passed to evaluatePhotoVersion!
        val warmCubeText = """
            TITLE "WarmBoost"
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 0.8 0.0
            1.0 0.8 0.0
            0.0 0.0 0.5
            1.0 0.0 0.5
            0.0 0.8 0.5
            1.0 0.8 0.5
        """.trimIndent()
        val warmLut = CubeLutEngine.parseCubeLut("WarmBoost", warmCubeText)
        val lutPhotoVer = PhotoGradeVersion(
            nodeGraph = ColorNodeGraph(
                nodes = listOf(ColorNode(id = "node_01", nodeNumber = 1, lutName = "WarmBoost")),
                connections = listOf(
                    ColorGraphConnection("c1", "source", "node_01"),
                    ColorGraphConnection("c2", "node_01", "output")
                )
            )
        )
        val lutPhotoOut = ColorGradingEngine.evaluatePhotoVersion(
            basePhoto, w, h, isRaw = false, version = lutPhotoVer,
            customLuts = mapOf("WarmBoost" to warmLut)
        )
        val origB = basePhoto[0] and 0xFF
        val lutB = lutPhotoOut[0] and 0xFF
        assertTrue("Custom .cube LUT on PhotoVersion must halve Blue channel (orig=$origB, lut=$lutB)!", lutB < origB - 30)

        // 4. Wide-gamut Rec.2020 CIE 1931 xy scope analysis + Left/Right Reference Wipe Parade split!
        val rec2020Green = IntArray(32 * 32) { (0xFF shl 24) or (0 shl 16) or (255 shl 8) or 0 }
        val focus2020 = VideoScopesEngine.projectRgbToScopeFocus(
            0f, 1f, 0f,
            colorSpace = ResolveColorSpace.REC_2020,
            gamma = ResolveGammaCurve.GAMMA_2_4
        )
        assertTrue("Rec.2020 pure green CIE y (${focus2020.cieY}) must exceed Rec.709 green y=0.600!", focus2020.cieY > 0.70f)

        val wipedFrame = IntArray(64 * 36) { idx ->
            val x = idx % 64
            if (x < 32) (0xFF shl 24) or (30 shl 16) or (120 shl 8) or 220 // Ocean left (low R, high B)
            else (0xFF shl 24) or (230 shl 16) or (140 shl 8) or 40        // Sunset right (high R, low B)
        }
        val scopeRes = VideoScopesEngine.analyzeFrame(wipedFrame, 64, 36)
        val pCols = scopeRes.paradeCols
        val pBins = scopeRes.paradeBins
        var leftPeakBinR = 0; var leftMaxCount = -1
        var rightPeakBinR = 0; var rightMaxCount = -1
        for (b in 0 until pBins) {
            var lc = 0
            for (c in 0 until (pCols / 2)) lc += scopeRes.paradeR[b * pCols + c]
            if (lc > leftMaxCount) { leftMaxCount = lc; leftPeakBinR = b }
            var rc = 0
            for (c in (pCols / 2) until pCols) rc += scopeRes.paradeR[b * pCols + c]
            if (rc > rightMaxCount) { rightMaxCount = rc; rightPeakBinR = b }
        }
        assertTrue(
            "Wiped frame Parade Red must split low on left ($leftPeakBinR) vs high on right ($rightPeakBinR)!",
            rightPeakBinR > leftPeakBinR + 100
        )
    }
}
