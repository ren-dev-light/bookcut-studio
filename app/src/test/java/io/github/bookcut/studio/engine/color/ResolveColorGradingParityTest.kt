/**
 * BookCut Studio — Photometric Color Science, 26-Step Node Pipeline, Curves & Scopes Parity Test File.
 *
 * 日本語:
 * BookCut Studio のカラーサイエンス変換・26 段階ノード処理・8 種カーブ・HDR ゾーン・スコープ検証テストファイル。
 */
package io.github.bookcut.studio.engine.color

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ReferenceWipeMode
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.core.state.SizingPaletteMode
import io.github.bookcut.studio.core.state.SplitScreenCompareMode
import io.github.bookcut.studio.ui.ResolveStudioShell
import io.github.bookcut.studio.ui.color.ColorGraphMutations
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Comprehensive Color Science, 26-Step Node Pipeline,
 * Multi-Level Node Stack, Grading Palettes, Scopes, and Compose UI Parity Suite.
 *
 * 日本語:
 * カラーサイエンス（OETF/EOTF 往復・色域変換行列・トーンマッピング）、ノード別色空間と選択チャンネル処理、
 * 非カスケード 8 種カスタムカーブ＆ソフトクリップ、HDR 6 ゾーン測光ホイール＆プリンターライト、
 * 減法混色カラースライス＆カラーワーパーメッシュ、3D クオリファイア＆複数パワーウィンドウホールドアウト、
 * スプリッター／コンバイナー・4 階層ノードスタック・`.cube` 出力・CIE 色度図・256×256 パレードスコープ、
 * ならびにカラーページ Compose UI 操作一式を検証する包括テストスイートです。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1992dp-h1245dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveColorGradingParityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun packArgb(r: Int, g: Int, b: Int, a: Int = 255): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun unpackRgbFloat(argb: Int): FloatArray = floatArrayOf(
        ((argb ushr 16) and 0xFF) / 255f,
        ((argb ushr 8) and 0xFF) / 255f,
        (argb and 0xFF) / 255f
    )

    @Test
    fun colorScienceEngine_oetfEotfRoundTrips_gamutMatrices_andCstToneMapping_areAccurate() {
        val curvesToVerify = listOf(
            ResolveGammaCurve.DAVINCI_INTERMEDIATE,
            ResolveGammaCurve.ACES_CCT,
            ResolveGammaCurve.SONY_SLOG3,
            ResolveGammaCurve.ARRI_LOGC3,
            ResolveGammaCurve.ARRI_LOGC4,
            ResolveGammaCurve.BMD_FILM_GEN5,
            ResolveGammaCurve.CINEON_FILM_LOG,
            ResolveGammaCurve.ST2084_PQ,
            ResolveGammaCurve.HLG,
            ResolveGammaCurve.REC_709_SCENE,
            ResolveGammaCurve.SRGB,
            ResolveGammaCurve.GAMMA_2_4
        )
        val linearSamples = listOf(0.002f, 0.018f, 0.18f, 0.50f, 0.90f, 2.50f)
        for (curve in curvesToVerify) {
            for (lin in linearSamples) {
                val enc = ColorScienceEngine.encodeGammaScalar(lin, curve)
                val dec = ColorScienceEngine.decodeGammaScalar(enc, curve)
                assertEquals(
                    "Round-trip failed for $curve at linear=$lin",
                    lin,
                    dec,
                    max(1e-3f, lin * 0.006f)
                )
            }
        }

        // Studio Wide Gamut <-> Rec.709 neutral D65 white & 18% gray preservation
        val grayDwg = floatArrayOf(
            ColorScienceEngine.encodeGammaScalar(0.18f, ResolveGammaCurve.DAVINCI_INTERMEDIATE),
            ColorScienceEngine.encodeGammaScalar(0.18f, ResolveGammaCurve.DAVINCI_INTERMEDIATE),
            ColorScienceEngine.encodeGammaScalar(0.18f, ResolveGammaCurve.DAVINCI_INTERMEDIATE)
        )
        ColorScienceEngine.convertRgbBetweenSpacesInPlace(
            rgb = grayDwg,
            inSpace = ResolveColorSpace.DAVINCI_WIDE_GAMUT,
            inGamma = ResolveGammaCurve.DAVINCI_INTERMEDIATE,
            outSpace = ResolveColorSpace.REC_709,
            outGamma = ResolveGammaCurve.GAMMA_2_4
        )
        val expected709 = ColorScienceEngine.encodeGammaScalar(0.18f, ResolveGammaCurve.GAMMA_2_4)
        assertEquals(expected709, grayDwg[0], 0.004f)
        assertEquals(expected709, grayDwg[1], 0.004f)
        assertEquals(expected709, grayDwg[2], 0.004f)

        // CST Studio Luminance Tone Mapping & Saturation Compression compresses 8.0 linear HDR highlight cleanly into [0..1] SDR
        val hdrSample = floatArrayOf(
            ColorScienceEngine.encodeGammaScalar(8.0f, ResolveGammaCurve.DAVINCI_INTERMEDIATE),
            ColorScienceEngine.encodeGammaScalar(2.0f, ResolveGammaCurve.DAVINCI_INTERMEDIATE),
            ColorScienceEngine.encodeGammaScalar(0.1f, ResolveGammaCurve.DAVINCI_INTERMEDIATE)
        )
        val cstSpec = ColorSpaceTransformSpec(
            enabled = true,
            inputColorSpace = ResolveColorSpace.DAVINCI_WIDE_GAMUT,
            inputGamma = ResolveGammaCurve.DAVINCI_INTERMEDIATE,
            outputColorSpace = ResolveColorSpace.REC_709,
            outputGamma = ResolveGammaCurve.GAMMA_2_4,
            toneMapping = ToneMappingMethod.DAVINCI,
            maxInputNits = 1000f,
            maxOutputNits = 100f,
            gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
        )
        ColorScienceEngine.applyColorSpaceTransformInPlace(hdrSample, cstSpec)
        assertTrue("Tone-mapped R must remain within [0, 1], got ${hdrSample[0]}", hdrSample[0] in 0.5f..1.0f)
        assertTrue("Gamut-mapped G must remain non-negative, got ${hdrSample[1]}", hdrSample[1] in 0.0f..1.0f)
        assertTrue("Gamut-mapped B must remain non-negative, got ${hdrSample[2]}", hdrSample[2] in 0.0f..1.0f)
    }

    @Test
    fun perNodeColorSpaceAndSelectiveChannels_hsvCh2SaturationBoostPreservesHueAndValue() {
        // Pure coral-orange pixel: R=200, G=110, B=60
        val src = IntArray(16) { packArgb(200, 110, 60) }
        val hsvSatNode = ColorNode(
            id = "node_01",
            nodeNumber = 1,
            nodeColorSpace = ResolveColorSpace.HSV,
            enableChannel1 = false, // Lock Hue!
            enableChannel2 = true,  // Boost Saturation via Gain!
            enableChannel3 = false, // Lock Value!
            lumMix = 0f,
            gainG = 1.45f
        )
        val graph = ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(hsvSatNode))
        val out = ColorGradingEngine.evaluateNodeGraph(src, 4, 4, graph)

        val inRgb = unpackRgbFloat(src[0])
        val outRgb = unpackRgbFloat(out[0])
        val inVal = max(inRgb[0], max(inRgb[1], inRgb[2]))
        val outVal = max(outRgb[0], max(outRgb[1], outRgb[2]))
        val inSat = (inVal - min(inRgb[0], min(inRgb[1], inRgb[2]))) / inVal
        val outSat = (outVal - min(outRgb[0], min(outRgb[1], outRgb[2]))) / outVal

        // Value (Channel 3) must remain locked, while HSV Saturation (Channel 2) increases substantially!
        assertEquals("HSV Value (Channel 3) must stay locked", inVal, outVal, 0.015f)
        assertTrue("HSV Saturation (Channel 2) must increase ($inSat -> $outSat)", outSat > inSat + 0.12f)
    }

    @Test
    fun allEightCurveModes_nonCascadingHueRule_periodicRedWrap_andSoftClip_workAccurately() {
        // 1. Non-cascading Hue vs Hue + Hue vs Sat rule:
        // Shift Red (hue ~0.0) toward Yellow (hue ~0.16), AND desaturate Yellow (x=0.167, y=0.0) in the SAME node.
        // Because Hue vs Sat samples the node's ORIGINAL input hue (Red, not the shifted Yellow),
        // the shifted Red pixel must KEEP its high saturation rather than getting desaturated by Yellow's notch!
        val redPixel = IntArray(4) { packArgb(230, 40, 40) }
        val nonCascadeNode = ColorNode(
            id = "node_01",
            nodeNumber = 1,
            hueVsHueCurve = listOf(
                CurveControlPoint(0.0f, 0.72f),
                CurveControlPoint(0.16f, 0.50f),
                CurveControlPoint(0.84f, 0.50f),
                CurveControlPoint(1.0f, 0.72f)
            ),
            hueVsSatCurve = listOf(
                CurveControlPoint(0.0f, 0.50f),
                CurveControlPoint(0.08f, 0.50f),
                CurveControlPoint(0.167f, 0.02f), // Heavy desat at Yellow!
                CurveControlPoint(0.28f, 0.50f),
                CurveControlPoint(1.0f, 0.50f)
            )
        )
        val out = ColorGradingEngine.evaluateNodeGraph(
            redPixel,
            2,
            2,
            ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(nonCascadeNode))
        )
        val rgb = unpackRgbFloat(out[0])
        val maxC = max(rgb[0], max(rgb[1], rgb[2]))
        val minC = min(rgb[0], min(rgb[1], rgb[2]))
        // Hue shifted toward orange/yellow (G rose from 0.157 -> >0.21), yet chroma stays vibrant (>0.45) because input was Red!
        assertTrue("Expected Red hue to shift toward Yellow/Orange, G=${rgb[1]}", rgb[1] > 0.21f)
        assertTrue("Non-cascading rule must preserve chroma (${maxC - minC})", (maxC - minC) > 0.45f)

        // 2. Soft Clip High knee rolls off bright highlights smoothly below 1.0
        val bright = IntArray(4) { packArgb(250, 250, 250) }
        val softClipNode = ColorNode(id = "node_01", softClipHigh = 45f, softClipHighSoft = 50f)
        val scOut = ColorGradingEngine.evaluateNodeGraph(
            bright,
            2,
            2,
            ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(softClipNode))
        )
        val scR = (scOut[0] ushr 16) and 0xFF
        assertTrue("Soft Clip High should roll off 250 highlight ($scR)", scR < 245)
    }

    @Test
    fun hdrSixZonePhotometricEngine_andPrinterLights_followResolveMath() {
        // Dark shadow pixel vs bright highlight pixel
        val pixels = intArrayOf(packArgb(28, 28, 28), packArgb(225, 225, 225))
        val hdrSpec = HdrPaletteSpec(
            shadow = HdrZoneSpec(exposure = 1.5f, zoneBoundaryEv = -1.0f, falloff = 0.25f),
            specular = HdrZoneSpec(exposure = -1.2f, zoneBoundaryEv = 1.5f, falloff = 0.25f)
        )
        val hdrNode = ColorNode(id = "node_01", hdrPalette = hdrSpec)
        val out = ColorGradingEngine.evaluateNodeGraph(
            pixels,
            2,
            1,
            ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(hdrNode))
        )
        val shadowAfter = (out[0] ushr 16) and 0xFF
        val specAfter = (out[1] ushr 16) and 0xFF
        assertTrue("Shadow zone +1.5 EV should lift dark pixel (28 -> $shadowAfter)", shadowAfter > 36)
        assertTrue("Specular zone -1.2 EV should compress bright pixel (225 -> $specAfter)", specAfter < 215)

        // Printer Lights: Full (+1.0), Half (+0.5), Quarter (+0.25), and subtractive Cyan/Magenta/Yellow
        val base = ColorNode(id = "n1") // offset = 25, 25, 25
        val afterRedHalf = ColorGradingEngine.applyPrinterLightStep(base, "Red", +1f, 0.5f)
        assertEquals(25.5f, afterRedHalf.offsetR, 1e-4f)
        assertEquals(25.0f, afterRedHalf.offsetG, 1e-4f)

        val afterCyanFull = ColorGradingEngine.applyPrinterLightStep(base, "Cyan", +1f, 1.0f)
        assertEquals("Subtractive +Cyan must lower Red offset", 24.0f, afterCyanFull.offsetR, 1e-4f)
        val afterMagentaQtr = ColorGradingEngine.applyPrinterLightStep(base, "Magenta", +1f, 0.25f)
        assertEquals("Subtractive +Magenta must lower Green offset", 24.75f, afterMagentaQtr.offsetG, 1e-4f)
    }

    @Test
    fun colorSliceSubtractiveDensity_andColorWarperMesh_isolateChromaWithoutPollutingNeutrals() {
        // ColorSlice subtractive density darkens saturated Red while leaving pure neutral white/gray untouched!
        val redAndGray = intArrayOf(packArgb(220, 45, 45), packArgb(200, 200, 200))
        val sliceNode = ColorNode(
            id = "node_01",
            colorSlice = ColorSliceSpec(
                red = ColorSliceVector(density = 0.75f, saturation = 0.35f)
            )
        )
        val sliceOut = ColorGradingEngine.evaluateNodeGraph(
            redAndGray,
            2,
            1,
            ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(sliceNode))
        )
        val redLumaBefore = 0.2126f * 220 + 0.7152f * 45 + 0.0722f * 45
        val rAfter = unpackRgbFloat(sliceOut[0])
        val redLumaAfter = (0.2126f * rAfter[0] + 0.7152f * rAfter[1] + 0.0722f * rAfter[2]) * 255f
        val grayAfterR = (sliceOut[1] ushr 16) and 0xFF
        assertTrue("Subtractive density must deepen/darken saturated Red ($redLumaBefore -> $redLumaAfter)", redLumaAfter < redLumaBefore - 8f)
        assertEquals("Neutral gray must remain untouched by ColorSlice density", 200, grayAfterR)

        // Color Warper Hue-Sat spiderweb mesh: warp Red spoke (spoke 0, ring 4) without shifting Cyan (opposite spoke 6)!
        val redAndCyan = intArrayOf(packArgb(220, 50, 50), packArgb(45, 210, 215))
        val warpNode = ColorNode(
            id = "node_01",
            colorWarper = ColorWarperSpec(
                mode = ColorWarperMode.HUE_SAT,
                gridSpokes = 12,
                gridRings = 6,
                points = listOf(
                    WarperMeshPoint(ring = 4, spoke = 0, dAngleOrChroma = 28f, dRadiusOrLuma = 0.15f),
                    WarperMeshPoint(ring = 4, spoke = 6, dAngleOrChroma = 0f, dRadiusOrLuma = 0f, pinned = true)
                )
            )
        )
        val warpOut = ColorGradingEngine.evaluateNodeGraph(
            redAndCyan,
            2,
            1,
            ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(warpNode))
        )
        assertNotEquals("Warped Red spoke must change Red pixel", redAndCyan[0], warpOut[0])
        val cyanOrigG = (redAndCyan[1] ushr 8) and 0xFF
        val cyanOutG = (warpOut[1] ushr 8) and 0xFF
        assertTrue("Opposite pinned Cyan spoke must remain stable ($cyanOrigG vs $cyanOutG)", abs(cyanOrigG - cyanOutG) <= 3)
    }

    @Test
    fun qualifier3DSwatches_multiWindowHoldoutMask_andPerChannelBlurMist_functionCleanly() {
        // 3D Qualifier with +Include swatch on Blue and -Subtract swatch on Sky-Cyan
        val blueAndCyan = intArrayOf(packArgb(30, 60, 220), packArgb(30, 180, 220))
        val qual3dNode = ColorNode(
            id = "node_01",
            gainR = 2.0f, // Boost R strongly wherever matte == 1
            lumMix = 0f,
            qualifier = HslQualifierSpec(
                enabled = true,
                mode = QualifierMode.THREE_D,
                swatches3D = listOf(
                    Qualifier3DSwatch(r = 30 / 255f, g = 60 / 255f, b = 220 / 255f, radius = 0.25f, softness = 0.08f, isSubtract = false),
                    Qualifier3DSwatch(r = 30 / 255f, g = 180 / 255f, b = 220 / 255f, radius = 0.20f, softness = 0.05f, isSubtract = true)
                )
            )
        )
        val qualOut = ColorGradingEngine.evaluateNodeGraph(
            blueAndCyan,
            2,
            1,
            ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(qual3dNode))
        )
        val blueRedAfter = (qualOut[0] ushr 16) and 0xFF
        val cyanRedAfter = (qualOut[1] ushr 16) and 0xFF
        assertTrue("Included 3D swatch should boost Blue's R channel (30 -> $blueRedAfter)", blueRedAfter > 48)
        assertTrue("Subtracted 3D swatch should protect Cyan's R channel (30 -> $cyanRedAfter)", cyanRedAfter <= 35)

        // Multi-PowerWindow Stack: large outer Circle window + inner Holdout Mask (isSubtractMask = true)
        val w = 9
        val h = 9
        val uniform = IntArray(w * h) { packArgb(100, 100, 100) }
        val holdoutNode = ColorNode(
            id = "node_01",
            offsetR = 35f, offsetG = 35f, offsetB = 35f,
            powerWindow = PowerWindowSpec(enabled = true, shape = PowerWindowShape.LINEAR, centerX = 0.5f, centerY = 0.5f, sizeX = 0.9f, sizeY = 0.9f, softness = 0f),
            extraPowerWindows = listOf(
                PowerWindowSpec(id = "win_2", enabled = true, shape = PowerWindowShape.LINEAR, centerX = 0.5f, centerY = 0.5f, sizeX = 0.3f, sizeY = 0.3f, softness = 0f, isSubtractMask = true)
            )
        )
        val winOut = ColorGradingEngine.evaluateNodeGraph(
            uniform,
            w,
            h,
            ColorNodeGraph.defaultSingleNode().copy(nodes = listOf(holdoutNode))
        )
        val centerR = (winOut[4 * w + 4] ushr 16) and 0xFF // Inside subtracted holdout mask -> ungraded (~100)
        val ringR = (winOut[1 * w + 4] ushr 16) and 0xFF   // Inside outer window, outside holdout -> graded (100 + 26 = 126)
        assertEquals("Center pixel inside Holdout Mask must stay ungraded", 100, centerR)
        assertTrue("Ring pixel outside Holdout Mask must receive grade ($ringR)", ringR >= 124)
    }

    @Test
    fun splitterCombinerYuv_keyMixerIntersect_fourLevelStack_cubeExport_andCieScope_verifyEndToEnd() {
        // 1. Splitter/Combiner YUV round-trip & luma-only adjustment without disconnected-node trip
        var splitGraph = ColorGraphMutations.addSplitterCombinerNodes(ColorNodeGraph.defaultSingleNode(), SplitterChannelMode.YUV)
        assertFalse("Splitter/Combiner graph must have zero disconnected nodes", splitGraph.hasDisconnectedNode())
        val testImg = IntArray(16) { idx -> packArgb(60 + idx * 10, 120, 190 - idx * 5) }
        val roundTrip = ColorGradingEngine.evaluateNodeGraph(testImg, 4, 4, splitGraph)
        for (i in testImg.indices) {
            val a = unpackRgbFloat(testImg[i])
            val b = unpackRgbFloat(roundTrip[i])
            assertEquals(a[0], b[0], 0.02f)
            assertEquals(a[1], b[1], 0.02f)
            assertEquals(a[2], b[2], 0.02f)
        }

        // 2. Key Mixer node graph topology must also be valid (connected via Blue Key pipes!)
        val keyMixGraph = ColorGraphMutations.addKeyMixerNode(ColorNodeGraph.defaultSingleNode())
        assertFalse("Key Mixer graph wired via Blue Key pipes must not be flagged disconnected", keyMixGraph.hasDisconnectedNode())

        // 3. 4-Level Node Stack (Group Pre-Clip -> Clip -> Group Post-Clip) + Shared Node resolution
        val sharedLutNode = ColorNode(id = "shared_1", sharedNodeId = "shared_1", offsetB = 28f)
        val group = ColorGroup(
            id = "grp_1",
            name = "Scene 1",
            preClipGraph = ColorNodeGraph.defaultSingleNode().copy(
                nodes = listOf(ColorNode(id = "node_01", offsetR = 28f))
            ),
            postClipGraph = ColorNodeGraph.defaultSingleNode().copy(
                nodes = listOf(ColorNode(id = "node_01", sharedNodeId = "shared_1"))
            )
        )
        val clip = TimelineClip(
            id = "c1",
            mediaPoolItemId = "m1",
            name = "Shot 1",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 48L,
            colorGroupId = "grp_1",
            colorNodeGraph = ColorNodeGraph.defaultSingleNode().copy(
                nodes = listOf(ColorNode(id = "node_01", offsetG = 28f))
            )
        )
        val proj = ResolveDemoFactory.createStarterProject().copy(
            colorGroups = listOf(group),
            sharedNodes = mapOf("shared_1" to sharedLutNode)
        )
        val baseGray = IntArray(4) { packArgb(100, 100, 100) }
        val multiOut = ColorGradingEngine.evaluateMultiLevelClipColorPipeline(
            sourcePixels = baseGray,
            width = 2,
            height = 2,
            project = proj,
            clip = clip,
            mediaItem = null
        )
        val mRgb = unpackRgbFloat(multiOut[0])
        // Base gray is 100/255 = 0.3921; Pre-Clip (+3 Offset R), Clip (+3 Offset G), Post-Clip Shared (+3 Offset B) -> ~0.4235
        assertTrue("Pre-Clip R boost missing (${mRgb[0]})", mRgb[0] > 0.415f)
        assertTrue("Clip G boost missing (${mRgb[1]})", mRgb[1] > 0.415f)
        assertTrue("Post-Clip Shared Node B boost missing (${mRgb[2]})", mRgb[2] > 0.415f)

        // 4. 33-point .cube 3D LUT export & parse round-trip
        val warmGraph = ColorNodeGraph.defaultSingleNode().copy(
            nodes = listOf(ColorNode(id = "node_01", gainR = 1.18f, gainB = 0.85f, contrast = 1.08f))
        )
        val cubeText = CubeLutEngine.generateCubeFromNodeGraph(warmGraph, size = 17, title = "WarmLookTest")
        val parsedLut = CubeLutEngine.parseCubeLut(cubeText)
        assertEquals(17, parsedLut.size)
        val sampled = parsedLut.sampleTetrahedral(0.5f, 0.5f, 0.5f)
        assertTrue("Exported LUT should warm mid-gray (R=${sampled[0]} > B=${sampled[2]})", sampled[0] > sampled[2] + 0.08f)

        // 5. Output Blanking 2.39:1 letterboxes top & bottom rows to pure black while preserving center row
        val fullWhite = IntArray(16 * 16) { packArgb(220, 220, 220) }
        val blanked = ColorGradingEngine.applyColorSizingSpec(fullWhite, 16, 16, ColorSizingSpec(), outputBlankingRatio = 2.39f)
        assertEquals("Top row must be letterboxed to black", 0, (blanked[8] ushr 16) and 0xFF)
        assertEquals("Center row must remain active picture", 220, (blanked[8 * 16 + 8] ushr 16) and 0xFF)

        // 6. CIE 1931 xy Chromaticity Scope bins populate for visible pixels
        val scopeRes = VideoScopesEngine.analyzeFrame(testImg, 4, 4)
        assertTrue("CIE 1931 xy histogram must accumulate non-zero bins", scopeRes.cie1931Bins.sum() > 0)
    }

    @Test
    fun colorPageComposeUi_switchesAllPalettesCurvesScopesNodeTypesVersionsAndMemoriesCleanly() {
        val tempRoot = Files.createTempDirectory("resolve21_color_parity_ui").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            viewModel.switchPage(ResolvePage.COLOR)

            composeRule.setContent {
                Box(modifier = Modifier.size(1992.dp, 1245.dp)) {
                    ResolveStudioShell(viewModel = viewModel)
                }
            }
            composeRule.waitForIdle()

            // Verify all Left Palette tabs render cleanly without crash
            for (leftTab in listOf("RAW", "Match", "Wheels", "Bars", "Log", "HDR", "RGBMixer", "Motion")) {
                viewModel.updateUi { it.copy(colorLeftPaletteTab = leftTab) }
                composeRule.waitForIdle()
                assertEquals(leftTab, viewModel.uiState.value.colorLeftPaletteTab)
            }

            // Verify all 10 Free-edition Center Palette tabs & sub-modes render cleanly
            for (centerTab in listOf("Curves", "ColorSlice", "Warper", "Qualifier", "Window", "Tracker", "Blur", "Key", "Sizing", "3D")) {
                viewModel.updateUi { it.copy(colorCenterPaletteTab = centerTab) }
                composeRule.waitForIdle()
                assertEquals(centerTab, viewModel.uiState.value.colorCenterPaletteTab)
            }

            // Cycle all 5 Sizing modes & all 5 Video Scopes including CIE 1931 xy
            for (sm in SizingPaletteMode.entries) {
                viewModel.updateUi { it.copy(colorCenterPaletteTab = "Sizing", colorSizingMode = sm) }
                composeRule.waitForIdle()
            }
            for (sc in ScopeViewType.entries) {
                viewModel.updateUi { it.copy(colorRightPanelTab = "Scopes", colorScopeType = sc) }
                composeRule.waitForIdle()
                assertEquals(sc, viewModel.uiState.value.colorScopeType)
            }
            assertTrue(
                "CIE 1931 xy scope selector should be present",
                composeRule.onAllNodesWithText("CIE", substring = true).fetchSemanticsNodes().isNotEmpty()
            )

            // Add Outside, Splitter/Combiner, and Key Mixer nodes & verify zero disconnected nodes
            viewModel.appendColorNodeToActiveClip(ColorNodeType.OUTSIDE_NODE)
            composeRule.waitForIdle()
            viewModel.appendColorNodeToActiveClip(ColorNodeType.SPLITTER_COMBINER)
            composeRule.waitForIdle()
            viewModel.appendColorNodeToActiveClip(ColorNodeType.KEY_MIXER)
            composeRule.waitForIdle()

            val activeClip = viewModel.uiState.value.activeProject.activeTimeline!!.clips.first { it.trackType == TrackType.VIDEO }
            assertFalse("Complex multi-node graph must remain connected", activeClip.colorNodeGraph.hasDisconnectedNode())

            // Grade Versions, Memories, Reference Wipe & Split Screen modes
            viewModel.addColorGradeVersion()
            viewModel.saveColorMemory("A")
            viewModel.loadColorMemory("A")
            viewModel.updateUi {
                it.copy(
                    colorReferenceWipeActive = true,
                    colorReferenceWipeMode = ReferenceWipeMode.DIAGONAL,
                    colorHighlightMode = HighlightViewMode.BW_MATTE,
                    colorNodeStackLevel = ColorNodeStackLevel.TIMELINE
                )
            }
            composeRule.waitForIdle()
            viewModel.updateUi {
                it.copy(
                    colorReferenceWipeActive = false,
                    colorSplitScreenMode = SplitScreenCompareMode.VERSIONS,
                    colorShowEffects = true
                )
            }
            composeRule.waitForIdle()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun gangedCustomCurves_evaluatesOncePerChannel_notDoubleApplied() {
        // When Custom Curves are Ganged (curveGangYrgb = true), all 4 curve lists
        // mirror the same spline and evaluate ONCE per R, G, B channel (NOT Luma + RGB = 2x!).
        val liftedMidCurve = listOf(
            CurveControlPoint(0f, 0f),
            CurveControlPoint(0.5f, 0.70f),
            CurveControlPoint(1f, 1f)
        )
        val gangedNode = ColorNode(
            id = "n1",
            nodeNumber = 1,
            curveGangYrgb = true,
            customCurveLuma = liftedMidCurve,
            customCurveR = liftedMidCurve,
            customCurveG = liftedMidCurve,
            customCurveB = liftedMidCurve
        )
        val graph = ColorNodeGraph(
            nodes = listOf(gangedNode),
            connections = listOf(
                ColorGraphConnection("c1", "source", "n1"),
                ColorGraphConnection("c2", "n1", "output")
            ),
            selectedNodeId = "n1"
        )
        val midGray = IntArray(4) { packArgb(128, 128, 128) }
        val graded = ColorGradingEngine.evaluateNodeGraph(midGray, 2, 2, graph)
        val outR = (graded[0] ushr 16) and 0xFF
        val outG = (graded[0] ushr 8) and 0xFF
        val outB = graded[0] and 0xFF
        // 0.70 * 255 = 178.5 -> ~179 (if double-applied it would jump to ~230!)
        assertTrue("Ganged curve at 0.5 -> 0.70 must output ~179, got R=$outR", outR in 174..184)
        assertEquals(outR, outG)
        assertEquals(outG, outB)
    }

    @Test
    fun videoScopesEngine_256x256ParadeAndSpikeResistantHistogram_matchesResolveReference() {
        assertEquals(256, VideoScopesEngine.DEFAULT_PARADE_COLS)
        assertEquals(256, VideoScopesEngine.DEFAULT_PARADE_BINS)

        // 1. Empty timeline black frame: 100% of pixels sit at bin 0 (no synthetic rainbow pattern!)
        val blackFrame = IntArray(64 * 36) { 0xFF000000.toInt() }
        val blackScopes = VideoScopesEngine.analyzeFrame(blackFrame, 64, 36)
        assertEquals(64 * 36, blackScopes.histogramR[0])
        assertEquals(0, (1..255).sumOf { blackScopes.histogramR[it] })
        val bin0TotalR = (0 until blackScopes.paradeCols).sumOf { c -> blackScopes.paradeR[c] }
        assertEquals(64 * 36, bin0TotalR)

        // 2. Smooth gradient with a huge bin-0 clipping spike: reference peak resists crushing interior tonal curve
        val w = 256
        val h = 100
        val mixed = IntArray(w * h) { idx ->
            val y = idx / w
            val x = idx % w
            if (y < 25) 0xFF000000.toInt() // 25% solid black letterbox -> 6,400 hits in bin 0!
            else packArgb(x, (x * 3) / 4, 255 - x) // 75% smooth gradient -> ~75 hits per interior bin
        }
        val fullScopes = VideoScopesEngine.analyzeFrame(mixed, w, h)
        val inputHist = VideoScopesEngine.analyzeHistogramOnly(mixed, w, h)
        assertArrayEquals(fullScopes.histogramR, inputHist.histogramR)
        assertArrayEquals(fullScopes.histogramG, inputHist.histogramG)
        assertArrayEquals(fullScopes.histogramB, inputHist.histogramB)
        assertArrayEquals(fullScopes.histogramLuma, inputHist.histogramLuma)

        val refPeak = VideoScopesEngine.computeHistogramReferencePeak(
            fullScopes.histogramR,
            fullScopes.histogramG,
            fullScopes.histogramB,
            fullScopes.histogramLuma
        )
        // Interior bins have ~75-100 hits while bin 0 has >6,400 hits; refPeak must scale to interior (~130-450), not 6,400!
        assertTrue("Spike-resistant refPeak ($refPeak) must not be dominated by bin-0 letterbox (6400)", refPeak in 80f..800f)
    }
}
