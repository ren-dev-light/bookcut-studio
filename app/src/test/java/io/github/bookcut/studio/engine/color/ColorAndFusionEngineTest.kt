/**
 * BookCut Studio — Core Color Node Graph, 3D Cube LUT, Video Scopes & Node VFX Unit Test File.
 *
 * 日本語:
 * BookCut Studio のカラーノードグラフ・3D `.cube` LUT・ビデオスコープ・VFX 合成エンジンの単体テストファイル。
 */
package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.gfx.ProceduralFrameGenerator
import io.github.bookcut.studio.core.model.ColorGraphConnection
import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.ColorNodeType
import io.github.bookcut.studio.core.model.CompositeMode
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.FusionPipe
import io.github.bookcut.studio.core.model.FusionPortRole
import io.github.bookcut.studio.core.model.PhotoGradeVersion
import io.github.bookcut.studio.core.model.PhotoPrimaryAdjustments
import io.github.bookcut.studio.core.model.PhotoRawSettings
import io.github.bookcut.studio.core.model.PowerWindowShape
import io.github.bookcut.studio.core.model.PowerWindowSpec
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Core unit test suite for `ColorGradingEngine`, `CubeLutEngine`, `VideoScopesEngine`, and `FusionFlowEngine`,
 * verifying unity identity pixel preservation, `blurRadius = 0.50` sharpen/blur split, disconnected-node
 * grade bypass invariant, Layer Mixer vs commutative Parallel Mixer priority, Photo Node 1 round-trip &
 * 33-point `.cube` LUT export, tetrahedral neutral-axis invariance, Histogram/Parade/Waveform/Vectorscope
 * accuracy, and VFX Merge Porter-Duff transform concatenation with effect/garbage masking.
 *
 * 日本語:
 * カラーグレーディング・3D LUT・ビデオスコープ・VFX フローエンジンのコア単体テストスイート。
 * 初期値（Unity）でのピクセル無変化、`blurRadius = 0.50` を境とするシャープ／ブラー分岐、未接続ノード時のグレード無効化、
 * レイヤーミキサー優先順位とパラレルミキサー可換性、Photo ノード同期と 33 点 `.cube` 書き出し、四面体補間の無彩色軸保持、
 * 各種ビデオスコープ演算精度、および VFX Merge・座標変換連結・マスク適用を検証します。
 */
class ColorAndFusionEngineTest {

    @Test
    fun `unity identity check leaves pixels unchanged and blurRadius 0_50 splits sharpen vs blur`() {
        val width = 32
        val height = 24
        val source = ProceduralFrameGenerator.generatePixels("smpte_color_bars", width, height, 0L)

        // Default node explicitly asserting unity values
        val unityNode = ColorNode(
            id = "node_01",
            nodeNumber = 1,
            blurRadius = 0.50f,
            saturation = 50f,
            hue = 50f,
            contrast = 1f,
            pivot = 0.435f,
            offsetR = 25f,
            offsetG = 25f,
            offsetB = 25f,
            lumMix = 100f,
            keyOutputGain = 1f,
            keyOutputOffset = 0f
        )
        val graph = ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(unityNode))
        val output = ColorGradingEngine.evaluateNodeGraph(source, width, height, graph)

        for (i in source.indices) {
            val sr = (source[i] ushr 16) and 0xFF
            val sg = (source[i] ushr 8) and 0xFF
            val sb = source[i] and 0xFF
            val orCh = (output[i] ushr 16) and 0xFF
            val ogCh = (output[i] ushr 8) and 0xFF
            val obCh = output[i] and 0xFF
            assertTrue("Red channel drifted at $i: $sr vs $orCh", abs(sr - orCh) <= 1)
            assertTrue("Green channel drifted at $i: $sg vs $ogCh", abs(sg - ogCh) <= 1)
            assertTrue("Blue channel drifted at $i: $sb vs $obCh", abs(sb - obCh) <= 1)
        }

        // Verify BlurRadius < 0.50 sharpens while > 0.50 blurs across a mid-contrast vertical step edge
        val edgeW = 16
        val edgeH = 16
        val stepFrame = IntArray(edgeW * edgeH) { idx ->
            val x = idx % edgeW
            val v = if (x < edgeW / 2) 90 else 160
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val sharpGraph = ColorNodeGraph.defaultSingleNode().copy(
            nodes = listOf(unityNode.copy(blurRadius = 0.20f))
        )
        val blurGraph = ColorNodeGraph.defaultSingleNode().copy(
            nodes = listOf(unityNode.copy(blurRadius = 0.90f))
        )
        val sharpened = ColorGradingEngine.evaluateNodeGraph(stepFrame, edgeW, edgeH, sharpGraph)
        val blurred = ColorGradingEngine.evaluateNodeGraph(stepFrame, edgeW, edgeH, blurGraph)

        val midRow = 8 * edgeW
        val leftNearEdge = midRow + (edgeW / 2 - 1)
        val rightNearEdge = midRow + (edgeW / 2)
        val sharpJump = ((sharpened[rightNearEdge] and 0xFF) - (sharpened[leftNearEdge] and 0xFF))
        val blurJump = ((blurred[rightNearEdge] and 0xFF) - (blurred[leftNearEdge] and 0xFF))
        assertTrue("Sharpen (<0.50) must accentuate step contrast (>70), got $sharpJump", sharpJump > 70)
        assertTrue("Blur (>0.50) must soften step contrast (<70), got $blurJump", blurJump < 70)

        // Verify Step 17 Offset (25.0 unity) completely ignores Lum Mix
        val offsetLum100 = ColorGradingEngine.evaluateNodeGraph(
            stepFrame, edgeW, edgeH,
            ColorNodeGraph.defaultSingleNode().copy(
                nodes = listOf(unityNode.copy(offsetR = 45f, lumMix = 100f))
            )
        )
        val offsetLum0 = ColorGradingEngine.evaluateNodeGraph(
            stepFrame, edgeW, edgeH,
            ColorNodeGraph.defaultSingleNode().copy(
                nodes = listOf(unityNode.copy(offsetR = 45f, lumMix = 0f))
            )
        )
        assertArrayEquals(offsetLum100, offsetLum0)
    }

    @Test
    fun `disconnected node invariant disables entire clip grade`() {
        val w = 16
        val h = 16
        val gray = IntArray(w * h) { 0xFF808080.toInt() }

        val strongRedNode = ColorNode(
            id = "node_01",
            nodeNumber = 1,
            gainR = 1.8f,
            gainG = 0.2f,
            gainB = 0.2f,
            lumMix = 0f
        )
        val orphanNode = ColorNode(id = "node_orphan", nodeNumber = 2, saturation = 0f)

        val disconnectedGraph = ColorNodeGraph(
            nodes = listOf(strongRedNode, orphanNode),
            connections = listOf(
                ColorGraphConnection(id = "c1", fromNodeId = "source", toNodeId = "node_01"),
                ColorGraphConnection(id = "c2", fromNodeId = "node_01", toNodeId = "output")
                // node_orphan is intentionally left disconnected!
            ),
            selectedNodeId = "node_01"
        )

        assertTrue(disconnectedGraph.hasDisconnectedNode())
        val ungradedResult = ColorGradingEngine.evaluateNodeGraph(gray, w, h, disconnectedGraph)
        assertArrayEquals("Orphan node MUST bypass entire clip grade", gray, ungradedResult)

        // Deleting the orphan node restores the Connected-Graph invariant and activates Node 1
        val validGraph = disconnectedGraph.copy(nodes = listOf(strongRedNode))
        assertFalse(validGraph.hasDisconnectedNode())
        val gradedResult = ColorGradingEngine.evaluateNodeGraph(gray, w, h, validGraph)
        val outR = (gradedResult[0] ushr 16) and 0xFF
        val outB = gradedResult[0] and 0xFF
        assertTrue("Connected graph must apply grade ($outR vs $outB)", outR > 200 && outB < 40)
    }

    @Test
    fun `Layer Mixer enforces bottom-input priority while Parallel Mixer is commutative`() {
        val w = 16
        val h = 16
        val midGray = IntArray(w * h) { 0xFF808080.toInt() }

        // Branch A turns pixels pure Red; Branch B turns pixels pure Blue
        val branchRed = ColorNode(id = "n_red", nodeNumber = 1, gainR = 2f, gainG = 0f, gainB = 0f, lumMix = 0f)
        val branchBlue = ColorNode(id = "n_blue", nodeNumber = 2, gainR = 0f, gainG = 0f, gainB = 2f, lumMix = 0f)

        // 1. PARALLEL MIXER: commutative average regardless of inputSlotIndex order
        val parallelMixer = ColorNode(id = "p_mix", nodeNumber = 3, type = ColorNodeType.PARALLEL_MIXER)
        val pGraphOrder1 = ColorNodeGraph(
            nodes = listOf(branchRed, branchBlue, parallelMixer),
            connections = listOf(
                ColorGraphConnection("c1", "source", "n_red"),
                ColorGraphConnection("c2", "source", "n_blue"),
                ColorGraphConnection("c3", "n_red", "p_mix", inputSlotIndex = 0),
                ColorGraphConnection("c4", "n_blue", "p_mix", inputSlotIndex = 1),
                ColorGraphConnection("c5", "p_mix", "output")
            )
        )
        val pGraphOrder2 = pGraphOrder1.copy(
            connections = listOf(
                ColorGraphConnection("c1", "source", "n_red"),
                ColorGraphConnection("c2", "source", "n_blue"),
                ColorGraphConnection("c3", "n_red", "p_mix", inputSlotIndex = 1),
                ColorGraphConnection("c4", "n_blue", "p_mix", inputSlotIndex = 0),
                ColorGraphConnection("c5", "p_mix", "output")
            )
        )
        val pOut1 = ColorGradingEngine.evaluateNodeGraph(midGray, w, h, pGraphOrder1)
        val pOut2 = ColorGradingEngine.evaluateNodeGraph(midGray, w, h, pGraphOrder2)
        assertArrayEquals("Parallel Mixer must be 100% commutative wrt inputSlotIndex", pOut1, pOut2)
        val pR = (pOut1[0] ushr 16) and 0xFF
        val pG = (pOut1[0] ushr 8) and 0xFF
        val pB = pOut1[0] and 0xFF
        assertTrue("Parallel Mixer averages Red & Blue deltas into magenta ($pR, $pG, $pB)", pR > 110 && pB > 110 && pG < 10)

        // 2. LAYER MIXER: bottom input (highest inputSlotIndex) has highest visual priority!
        val layerMixer = ColorNode(
            id = "l_mix",
            nodeNumber = 3,
            type = ColorNodeType.LAYER_MIXER,
            layerCompositeMode = CompositeMode.NORMAL
        )
        val lGraphBlueBottom = pGraphOrder1.copy(
            nodes = listOf(branchRed, branchBlue, layerMixer),
            connections = pGraphOrder1.connections.map { c ->
                c.copy(
                    fromNodeId = if (c.fromNodeId == "p_mix") "l_mix" else c.fromNodeId,
                    toNodeId = if (c.toNodeId == "p_mix") "l_mix" else c.toNodeId
                )
            }
        )
        val lOutBlue = ColorGradingEngine.evaluateNodeGraph(midGray, w, h, lGraphBlueBottom)
        assertEquals("Layer Mixer slot 1 (Blue) must override slot 0 (Red)", 0, (lOutBlue[0] ushr 16) and 0xFF)
        assertTrue("Layer Mixer slot 1 (Blue) must output full Blue", (lOutBlue[0] and 0xFF) > 240)

        val lGraphRedBottom = pGraphOrder2.copy(
            nodes = listOf(branchRed, branchBlue, layerMixer),
            connections = pGraphOrder2.connections.map { c ->
                c.copy(
                    fromNodeId = if (c.fromNodeId == "p_mix") "l_mix" else c.fromNodeId,
                    toNodeId = if (c.toNodeId == "p_mix") "l_mix" else c.toNodeId
                )
            }
        )
        val lOutRed = ColorGradingEngine.evaluateNodeGraph(midGray, w, h, lGraphRedBottom)
        assertTrue("Swapping bottom slot to Red must output full Red", ((lOutRed[0] ushr 16) and 0xFF) > 240)
        assertEquals("Swapping bottom slot to Red must occlude Blue", 0, lOutRed[0] and 0xFF)
    }

    @Test
    fun `Photo Node 1 1_to_1 round-trip and 33-point cube export excludes RAW and Effects`() {
        val originalAdj = PhotoPrimaryAdjustments(
            enabled = true,
            temp = 650f,
            tint = -18f,
            lift = 0.04f,
            gamma = -0.08f,
            gain = 1.22f,
            contrast = 1.15f,
            pivot = 0.435f,
            midtoneDetails = 25f,
            shadows = 15f,
            highlights = -20f,
            saturation = 64f,
            hue = 48f,
            colorBoost = 18f
        )

        val baseNodeWithWindow = ColorNode(
            id = "node_01",
            nodeNumber = 1,
            powerWindow = PowerWindowSpec(enabled = true, shape = PowerWindowShape.CIRCLE, sizeX = 0.4f)
        )
        val syncedNode = ColorGradingEngine.syncPhotoAdjustmentsToNode1(originalAdj, baseNodeWithWindow)
        assertTrue("Secondary PowerWindow on Node 1 must be preserved", syncedNode.powerWindow.enabled)

        val extractedAdj = ColorGradingEngine.extractPhotoAdjustmentsFromNode1(syncedNode)
        assertEquals(originalAdj.temp, extractedAdj.temp, 1e-5f)
        assertEquals(originalAdj.tint, extractedAdj.tint, 1e-5f)
        assertEquals(originalAdj.lift, extractedAdj.lift, 1e-5f)
        assertEquals(originalAdj.gamma, extractedAdj.gamma, 1e-5f)
        assertEquals(originalAdj.gain, extractedAdj.gain, 1e-5f)
        assertEquals(originalAdj.contrast, extractedAdj.contrast, 1e-5f)
        assertEquals(originalAdj.pivot, extractedAdj.pivot, 1e-5f)
        assertEquals(originalAdj.midtoneDetails, extractedAdj.midtoneDetails, 1e-5f)
        assertEquals(originalAdj.shadows, extractedAdj.shadows, 1e-5f)
        assertEquals(originalAdj.highlights, extractedAdj.highlights, 1e-5f)
        assertEquals(originalAdj.saturation, extractedAdj.saturation, 1e-5f)
        assertEquals(originalAdj.hue, extractedAdj.hue, 1e-5f)
        assertEquals(originalAdj.colorBoost, extractedAdj.colorBoost, 1e-5f)

        // Verify RAW settings apply ONLY when isRaw == true, and Sharpness = 10f is unity
        val w = 16; val h = 16
        val gray = IntArray(w * h) { 0xFF606060.toInt() }
        val rawUnityVersion = PhotoGradeVersion(rawSettings = PhotoRawSettings(exposureEv = 0f, sharpness = 10f))
        assertArrayEquals(gray, ColorGradingEngine.evaluatePhotoVersion(gray, w, h, isRaw = true, version = rawUnityVersion))

        val rawBoostVersion = PhotoGradeVersion(rawSettings = PhotoRawSettings(exposureEv = 1.5f, sharpness = 10f))
        val nonRawOut = ColorGradingEngine.evaluatePhotoVersion(gray, w, h, isRaw = false, version = rawBoostVersion)
        val rawOut = ColorGradingEngine.evaluatePhotoVersion(gray, w, h, isRaw = true, version = rawBoostVersion)
        assertArrayEquals("JPEG/Raster (isRaw=false) must ignore RAW exposure", gray, nonRawOut)
        assertTrue("RAW still (isRaw=true) must apply +1.5 EV exposure", (rawOut[0] and 0xFF) > (gray[0] and 0xFF) + 80)

        // 33-point .cube export bakes ONLY PhotoPrimaryAdjustments (never RAW or Effects!)
        val unityCubeText = CubeLutEngine.generate33PointCubeFromPhotoPrimaries(
            adjustments = PhotoPrimaryAdjustments(),
            title = "UnityPhotoCheck"
        )
        val parsedUnity = CubeLutEngine.parseCubeLut(unityCubeText)
        assertEquals("UnityPhotoCheck", parsedUnity.title)
        assertEquals(33, parsedUnity.size)
        assertEquals(33 * 33 * 33 * 3, parsedUnity.tableRgb.size)
        val midSample = parsedUnity.sampleTetrahedral(0.5f, 0.25f, 0.75f)
        assertEquals(0.5f, midSample[0], 1e-4f)
        assertEquals(0.25f, midSample[1], 1e-4f)
        assertEquals(0.75f, midSample[2], 1e-4f)
    }

    @Test
    fun `cube parser BuiltInLuts catalog and tetrahedral neutral axis invariance`() {
        val requiredBuiltIns = listOf(
            "Cinema Log Gen 6 to Rec.709",
            "Rec.709 Print Film Warm (2383-Style) D65",
            "Rec.709 Print Film Cool (3513-Style) D65",
            "Cinematic Teal & Orange",
            "Bleach Bypass",
            "Monochrome Silver"
        )
        for (name in requiredBuiltIns) {
            assertTrue("Missing built-in LUT: $name", BuiltInLuts.catalog.containsKey(name))
        }

        // Construct a 2x2x2 .cube where neutral vertices (0,0,0)->(0,0,0) and (1,1,1)->(1,1,1) are pure gray,
        // while off-axis vertex (1,0,0) has a strong green tint (0.9, 0.4, 0.0).
        // Tetrahedral interpolation MUST keep the neutral diagonal (0.4, 0.4, 0.4) strictly gray (R=G=B=0.4),
        // whereas Trilinear mixes off-axis vertices!
        val cubeStr = """
            # Test 2x2x2 LUT
            TITLE "Tetrahedral Neutral Test"
            DOMAIN_MIN 0.0 0.0 0.0
            DOMAIN_MAX 1.0 1.0 1.0
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            0.9 0.4 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent()

        val lut = CubeLutEngine.parseCubeLut(cubeStr)
        assertEquals("Tetrahedral Neutral Test", lut.title)
        assertEquals(2, lut.size)

        val neutralTet = lut.sampleTetrahedral(0.42f, 0.42f, 0.42f)
        assertEquals(0.42f, neutralTet[0], 1e-5f)
        assertEquals(0.42f, neutralTet[1], 1e-5f)
        assertEquals(0.42f, neutralTet[2], 1e-5f)

        // Verify all 6 simplex orderings on an identity 5-point LUT
        val idCube = CubeLutEngine.generateCubeFromNodeGraph(ColorNodeGraph.defaultSingleNode(), size = 5, title = "Id5")
        val idLut = CubeLutEngine.parseCubeLut(idCube)
        val testPoints = listOf(
            floatArrayOf(0.8f, 0.5f, 0.2f), // R >= G >= B
            floatArrayOf(0.8f, 0.2f, 0.5f), // R >= B >= G
            floatArrayOf(0.5f, 0.2f, 0.8f), // B >= R >= G
            floatArrayOf(0.5f, 0.8f, 0.2f), // G >= R >= B
            floatArrayOf(0.2f, 0.8f, 0.5f), // G >= B >= R
            floatArrayOf(0.2f, 0.5f, 0.8f)  // B >= G >= R
        )
        for (pt in testPoints) {
            val sTet = idLut.sampleTetrahedral(pt[0], pt[1], pt[2])
            val sTri = idLut.sampleTrilinear(pt[0], pt[1], pt[2])
            for (ch in 0..2) {
                assertEquals(pt[ch], sTet[ch], 1e-5f)
                assertEquals(pt[ch], sTri[ch], 1e-5f)
            }
        }
    }

    @Test
    fun `VideoScopesEngine accurately computes Histogram Parade Waveform and Vectorscope`() {
        val w = 64
        val h = 32
        val total = w * h

        // 1. Uniform neutral gray (128, 128, 128) -> hits center of Vectorscope & exact bin 128 of histograms
        val neutralFrame = IntArray(total) { 0xFF808080.toInt() }
        val neutralScopes = VideoScopesEngine.analyzeFrame(neutralFrame, w, h)
        assertEquals(total, neutralScopes.histogramR[128])
        assertEquals(total, neutralScopes.histogramG[128])
        assertEquals(total, neutralScopes.histogramB[128])
        assertEquals(total, neutralScopes.histogramLuma[128])
        val centerIdx = (neutralScopes.vectorscopeDim / 2) * neutralScopes.vectorscopeDim + (neutralScopes.vectorscopeDim / 2)
        assertEquals("Neutral gray must land at exact Cb=0, Cr=0 origin", total, neutralScopes.vectorscopeBins[centerIdx])

        // 2. Left half Pure Red (255,0,0), Right half Pure Blue (0,0,255)
        val splitFrame = IntArray(total) { idx ->
            if ((idx % w) < w / 2) 0xFFFF0000.toInt() else 0xFF0000FF.toInt()
        }
        val splitScopes = VideoScopesEngine.analyzeFrame(splitFrame, w, h)
        assertEquals(total / 2, splitScopes.histogramR[255])
        assertEquals(total / 2, splitScopes.histogramR[0])
        assertEquals(total, splitScopes.histogramG[0])
        assertEquals(total / 2, splitScopes.histogramB[255])
        assertEquals(total, splitScopes.paradeR.sum())
        assertEquals(total, splitScopes.waveformLuma.sum())
        assertEquals(total, splitScopes.vectorscopeBins.sum())

        // Top bin (127) of Parade R must have hits ONLY in left half columns (0..63)
        val topBinRow = (splitScopes.paradeBins - 1) * splitScopes.paradeCols
        var leftRedHits = 0
        var rightRedHits = 0
        for (c in 0 until splitScopes.paradeCols) {
            if (c < splitScopes.paradeCols / 2) leftRedHits += splitScopes.paradeR[topBinRow + c]
            else rightRedHits += splitScopes.paradeR[topBinRow + c]
        }
        assertEquals(total / 2, leftRedHits)
        assertEquals(0, rightRedHits)
    }

    @Test
    fun `Fusion Merge Porter-Duff Transform concatenation and Blue-Pink Masking`() {
        val w = 32
        val h = 32
        val baseBlue = IntArray(w * h) { 0xFF0000FF.toInt() }

        // 1. Transform Concatenation Invariant:
        // XF1 translates image completely off-screen (centerX = 2.0); XF2 translates it back (centerX = -1.0 -> net 0.5).
        // When flattenTransform == false on XF1, matrices concatenate into identity and 100% of pixels survive!
        // When flattenTransform == true on XF1, XF1 rasterizes off-screen to transparent empty canvas!
        val concatComp = FusionComposition(
            nodes = listOf(
                FusionNode("mi", "MediaIn1", FusionNodeType.MEDIA_IN, 0f, 0f),
                FusionNode("xf1", "Transform1", FusionNodeType.TRANSFORM, 100f, 0f, centerX = 2.0f, flattenTransform = false),
                FusionNode("xf2", "Transform2", FusionNodeType.TRANSFORM, 200f, 0f, centerX = -1.0f, flattenTransform = false),
                FusionNode("mo", "MediaOut1", FusionNodeType.MEDIA_OUT, 300f, 0f)
            ),
            pipes = listOf(
                FusionPipe("p1", "mi", "xf1", FusionPortRole.YELLOW_PRIMARY_BG),
                FusionPipe("p2", "xf1", "xf2", FusionPortRole.YELLOW_PRIMARY_BG),
                FusionPipe("p3", "xf2", "mo", FusionPortRole.YELLOW_PRIMARY_BG)
            )
        )
        val concatPixels = FusionFlowEngine.evaluateComposition(baseBlue, w, h, concatComp)
        assertEquals("Concatenated transforms must preserve pixels losslessly", 0xFF0000FF.toInt(), concatPixels[w * 16 + 16])

        val flattenedComp = concatComp.copy(
            nodes = concatComp.nodes.map { if (it.id == "xf1") it.copy(flattenTransform = true) else it }
        )
        val flattenedPixels = FusionFlowEngine.evaluateComposition(baseBlue, w, h, flattenedComp)
        assertEquals("Flattened off-screen transform must clip to transparent 0", 0, flattenedPixels[w * 16 + 16])

        // 2. Merge Porter-Duff (Over vs In vs Held Out) + Blue Effect Mask & Pink Garbage Mask:
        // BG = opaque Blue; FG = opaque Red masked by centered RectangleMask (width=0.5, height=0.5)
        // with a smaller centered Pink Garbage Mask (width=0.2, height=0.2) punching a hole in the center!
        val maskedMergeComp = FusionComposition(
            nodes = listOf(
                FusionNode("mi", "MediaIn1", FusionNodeType.MEDIA_IN, 0f, 100f),
                FusionNode("fg_red", "Background1", FusionNodeType.BACKGROUND, 0f, 0f, colorR = 1f, colorG = 0f, colorB = 0f, colorA = 1f),
                FusionNode("rect_mask", "Rectangle1", FusionNodeType.RECTANGLE_MASK, 0f, -80f, maskWidth = 0.6f, maskHeight = 0.6f, maskSoftEdge = 0.001f),
                FusionNode("garb_mask", "Ellipse1", FusionNodeType.ELLIPSE_MASK, 0f, -160f, maskWidth = 0.25f, maskHeight = 0.25f, maskSoftEdge = 0.001f),
                FusionNode("mrg", "Merge1", FusionNodeType.MERGE, 150f, 100f, mergeApplyMode = "Normal", mergeOperator = "Over"),
                FusionNode("mo", "MediaOut1", FusionNodeType.MEDIA_OUT, 300f, 100f)
            ),
            pipes = listOf(
                FusionPipe("p_garb", "garb_mask", "rect_mask", FusionPortRole.PINK_GARBAGE_MASK),
                FusionPipe("p_eff", "rect_mask", "mrg", FusionPortRole.BLUE_EFFECT_MASK),
                FusionPipe("p_bg", "mi", "mrg", FusionPortRole.YELLOW_PRIMARY_BG),
                FusionPipe("p_fg", "fg_red", "mrg", FusionPortRole.GREEN_SECONDARY_FG),
                FusionPipe("p_out", "mrg", "mo", FusionPortRole.YELLOW_PRIMARY_BG)
            )
        )
        val mergedOut = FusionFlowEngine.evaluateComposition(baseBlue, w, h, maskedMergeComp)
        val cornerPx = mergedOut[0] // Outside Rectangle -> BG Blue
        val ringPx = mergedOut[8 * w + 8] // Inside 0.6 Rectangle, outside 0.25 Pink Garbage Ellipse -> FG Red!
        val centerHolePx = mergedOut[16 * w + 16] // Inside Pink Garbage Ellipse -> reverts to BG Blue!

        assertEquals("Outside Effect Mask must remain BG Blue", 0xFF0000FF.toInt(), cornerPx)
        assertEquals("Inside Effect Mask ring must composite FG Red", 0xFFFF0000.toInt(), ringPx)
        assertEquals("Inside Pink Garbage Mask hole must exclude FG and show BG Blue", 0xFF0000FF.toInt(), centerHolePx)

        // Verify Porter-Duff "In" vs "Held Out" against an alpha-masked BG
        val bgCutoutComp = FusionComposition(
            nodes = listOf(
                FusionNode("bg_half", "BgHalf", FusionNodeType.RECTANGLE_MASK, 0f, 0f, maskWidth = 0.5f, maskHeight = 0.5f, maskSoftEdge = 0.001f),
                FusionNode("fg_green", "FgGreen", FusionNodeType.BACKGROUND, 0f, 80f, colorR = 0f, colorG = 1f, colorB = 0f, colorA = 1f),
                FusionNode("mrg_in", "MergeIn", FusionNodeType.MERGE, 140f, 0f, mergeOperator = "In"),
                FusionNode("mo", "MediaOut1", FusionNodeType.MEDIA_OUT, 280f, 0f)
            ),
            pipes = listOf(
                FusionPipe("p1", "bg_half", "mrg_in", FusionPortRole.YELLOW_PRIMARY_BG),
                FusionPipe("p2", "fg_green", "mrg_in", FusionPortRole.GREEN_SECONDARY_FG),
                FusionPipe("p3", "mrg_in", "mo", FusionPortRole.YELLOW_PRIMARY_BG)
            )
        )
        val inPixels = FusionFlowEngine.evaluateComposition(baseBlue, w, h, bgCutoutComp)
        assertEquals("Porter-Duff 'In' clips FG inside BG alpha", 0xFF00FF00.toInt(), inPixels[16 * w + 16])
        assertEquals("Porter-Duff 'In' is transparent outside BG alpha", 0, inPixels[0])

        val heldOutComp = bgCutoutComp.copy(
            nodes = bgCutoutComp.nodes.map { if (it.id == "mrg_in") it.copy(mergeOperator = "Held Out") else it }
        )
        val heldOutPixels = FusionFlowEngine.evaluateComposition(baseBlue, w, h, heldOutComp)
        assertEquals("Porter-Duff 'Held Out' punches out BG alpha center", 0, heldOutPixels[16 * w + 16])
        assertEquals("Porter-Duff 'Held Out' keeps FG outside BG alpha", 0xFF00FF00.toInt(), heldOutPixels[0])

        // 3. Graph insert & delete pipe healing round-trip
        val passthrough = FusionComposition.defaultPassthrough()
        val withBlur = FusionFlowEngine.insertNodeAfterSelected(passthrough, FusionNodeType.BLUR)
        assertEquals(3, withBlur.nodes.size)
        val insertedId = withBlur.selectedNodeId!!
        val healed = FusionFlowEngine.deleteNode(withBlur, insertedId)
        assertEquals(2, healed.nodes.size)
        assertEquals(1, healed.pipes.size)
        assertEquals("mediain1", healed.pipes.first().fromNodeId)
        assertEquals("mediaout1", healed.pipes.first().toNodeId)
    }
}
