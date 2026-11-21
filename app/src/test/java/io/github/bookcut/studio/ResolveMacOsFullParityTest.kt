/**
 * BookCut Studio — Desktop NLE Full Feature & Compose Window Verification Test File.
 *
 * 日本語:
 * BookCut Studio のデスクトップ NLE 全機能（Undo・編集・VFX・カラー・オーディオ・モーダル）総合検証テストファイル。
 */
package io.github.bookcut.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.core.state.ThreeDomainUndoManager
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.MhlHashEntry
import io.github.bookcut.studio.engine.deliver.ResolveInterchangeEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TimelinePointerZoneKind
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.ResolveStudioShell
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Comprehensive Desktop NLE Full Parity Verification Suite:
 * 1. Per-Clip Scoped Undo/Redo, Linear History Cursor Jump, & Active Project Delete Lock
 * 2. Adjustment Clip Grading, Compound Clip Recursion/Decomposition, Multicam Live Cut, Trim, Speed Ramps, & OpenFX
 * 3. Fusion 59+ Node Catalog (2D, Text+, Roto, Keyers, 3D Renderer, Particle Solver), Bezier Keyframes, & `=` Expressions
 * 4. Color Remote Grades, Dynamic vs Static Keyframes, Sharpen vs Blur, Tetrahedral 3D LUT, 24-Patch Chart Solver, & CIE 1976 Scopes
 * 5. Fairlight 14-Plugin DSP Catalog, Zero-Click Stateful Biquad Continuity, 2048-pt FFT RTA, BS.1770-4 Loudness, Baseline TIFF, & Round-Trip Interchange
 * 6. Global Modals, Floating Windows, & Cinema Viewer Compose Desktop Verification
 *
 * 日本語:
 * デスクトップ NLE 全機能パリティ検証スイート：
 * 1. クリップ単位のスコープ付き Undo/Redo、履歴カーソルジャンプ、使用中プロジェクトの削除ロック
 * 2. 調整クリップ・複合クリップ再帰評価と分解・マルチカム・トリム・速度ランプ・OpenFX の実ピクセル処理
 * 3. VFX 全ノードカタログ（2D・Text+・ロト・キーヤー・3D・パーティクル）、ベジェ補間、エクスプレッション評価
 * 4. リモートグレード、ダイナミック／スタティックキーフレーム、四面体補間 3D LUT、カラーチャート照合
 * 5. 14 種オーディオ FX、クリックノイズのない状態保持双二次 EQ、2048 点 FFT RTA、BS.1770-4 ラウドネス
 * 6. グローバルモーダル、フローティングウィンドウ、およびシネマビューアの Compose 描画検証
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1600dp-h960dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveMacOsFullParityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun perClipScopedUndoHistoryCursor_andActiveProjectDeleteLock_matchMacOsResolve() {
        val tempRoot = Files.createTempDirectory("resolve21_parity_undo_proj").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            val openProjId = viewModel.uiState.value.activeProjectId

            // 1. Active Project Delete Lock: cannot delete the currently open project!
            viewModel.deleteProject(openProjId)
            assertTrue(
                "Currently open project must never be deleted",
                viewModel.uiState.value.projects.any { it.id == openProjId }
            )
            assertTrue(
                viewModel.uiState.value.statusBannerMessage?.contains("Cannot delete", ignoreCase = true) == true
            )

            // 2. Per-Clip Scoped Undo/Redo & Linear History Cursor Jump
            val undoMgr = ThreeDomainUndoManager()
            val baseProj = viewModel.uiState.value.activeProject
            val baseTl = baseProj.activeTimeline!!
            val videoClips = baseTl.clips.filter { it.trackType == TrackType.VIDEO }
            assertTrue("Starter timeline should contain at least 2 video clips", videoClips.size >= 2)
            val clipA = videoClips[0].id
            val clipB = videoClips[1].id

            fun setClipGainR(proj: ResolveProject, clipId: String, gainR: Float): ResolveProject =
                proj.copy(
                    timelines = proj.timelines.map { tl ->
                        tl.copy(
                            clips = tl.clips.map { c ->
                                if (c.id == clipId) {
                                    val updatedNodes = c.colorNodeGraph.nodes.mapIndexed { idx, n ->
                                        if (idx == 0) n.copy(gainR = gainR) else n
                                    }
                                    c.copy(colorNodeGraph = c.colorNodeGraph.copy(nodes = updatedNodes))
                                } else c
                            }
                        )
                    }
                )

            // Mutate Clip A twice and Clip B once on COLOR_AND_PHOTO domain
            val stepA1 = setClipGainR(baseProj, clipA, 1.35f)
            undoMgr.recordSnapshot(UndoStackDomain.COLOR_AND_PHOTO, baseProj, "Primary Gain +0.35", scopeId = clipA)

            val stepA2 = setClipGainR(stepA1, clipA, 1.75f)
            undoMgr.recordSnapshot(UndoStackDomain.COLOR_AND_PHOTO, stepA1, "Primary Gain +0.75", scopeId = clipA)

            val stepAB = setClipGainR(stepA2, clipB, 0.55f)
            undoMgr.recordSnapshot(UndoStackDomain.COLOR_AND_PHOTO, stepA2, "Clip B Cool Gain", scopeId = clipB)

            // Undoing scoped to Clip A MUST revert Clip A (1.75 -> 1.35) WITHOUT touching Clip B (0.55)!
            val afterUndoClipA = undoMgr.undo(UndoStackDomain.COLOR_AND_PHOTO, stepAB, scopeId = clipA)
            assertNotNull(afterUndoClipA)
            val aNodeAfterUndo = afterUndoClipA!!.activeTimeline!!.clips.first { it.id == clipA }.colorNodeGraph.nodes.first()
            val bNodeAfterUndo = afterUndoClipA.activeTimeline!!.clips.first { it.id == clipB }.colorNodeGraph.nodes.first()
            assertEquals(1.35f, aNodeAfterUndo.gainR, 1e-4f)
            assertEquals("Undoing Clip A must preserve Clip B's grade", 0.55f, bNodeAfterUndo.gainR, 1e-4f)

            // Linear History cursor jump on Clip A: jump back to -1 (initial 1.0f), then forward to index 1 (1.75f)
            val (historyItems, cursorAfterOneUndo) = undoMgr.getHistory(UndoStackDomain.COLOR_AND_PHOTO, scopeId = clipA)
            assertEquals(2, historyItems.size)
            assertEquals(0, cursorAfterOneUndo)

            val jumpedToInitial = undoMgr.jumpToCursor(UndoStackDomain.COLOR_AND_PHOTO, clipA, -1, afterUndoClipA)
            assertEquals(
                1.0f,
                jumpedToInitial.activeTimeline!!.clips.first { it.id == clipA }.colorNodeGraph.nodes.first().gainR,
                1e-4f
            )

            val jumpedToLatest = undoMgr.jumpToCursor(UndoStackDomain.COLOR_AND_PHOTO, clipA, 1, jumpedToInitial)
            assertEquals(
                1.75f,
                jumpedToLatest.activeTimeline!!.clips.first { it.id == clipA }.colorNodeGraph.nodes.first().gainR,
                1e-4f
            )
            assertEquals(
                0.55f,
                jumpedToLatest.activeTimeline!!.clips.first { it.id == clipB }.colorNodeGraph.nodes.first().gainR,
                1e-4f
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun adjustmentClip_compoundClipRecursion_multicamTrimSpeedAndOpenFx_processRealPixels() {
        val baseProj = ResolveDemoFactory.createStarterProject()
        val tl = baseProj.activeTimeline!!
        val w = 64
        val h = 36

        // 1. Adjustment Clip on V2 grades underlying V1 composite instead of drawing solid card!
        val baselineFrame = TimelineFrameCompositor.renderTimelineFrame(
            context = null,
            project = baseProj,
            timeline = tl,
            frameIndex = 10L,
            width = w,
            height = h
        ).gradedPixels

        val redTintGraph = ColorNodeGraph.defaultSingleNode().let { g ->
            g.copy(nodes = g.nodes.map { it.copy(gainR = 1.85f, gainB = 0.35f) })
        }
        val adjClip = TimelineClip(
            id = "tl_adj_v2",
            mediaPoolItemId = null,
            name = "Adjustment Clip",
            generatorType = "Adjustment Clip",
            trackType = TrackType.VIDEO,
            trackIndex = 2,
            recordStartFrame = 0L,
            durationFrames = 48L,
            colorNodeGraph = redTintGraph
        )
        val tlWithV2Track = tl.copy(
            tracks = tl.tracks + TimelineTrack(id = "v2", type = TrackType.VIDEO, index = 2, name = "Video 2"),
            clips = tl.clips + adjClip
        )
        val adjRendered = TimelineFrameCompositor.renderTimelineFrame(
            context = null,
            project = baseProj.copy(timelines = listOf(tlWithV2Track)),
            timeline = tlWithV2Track,
            frameIndex = 10L,
            width = w,
            height = h
        ).gradedPixels

        var avgBaseR = 0.0
        var avgAdjR = 0.0
        var avgBaseB = 0.0
        var avgAdjB = 0.0
        for (i in baselineFrame.indices) {
            avgBaseR += (baselineFrame[i] ushr 16) and 0xFF
            avgBaseB += baselineFrame[i] and 0xFF
            avgAdjR += (adjRendered[i] ushr 16) and 0xFF
            avgAdjB += adjRendered[i] and 0xFF
        }
        assertTrue("Adjustment Clip gainR=1.85 must boost underlying V1 red channel", avgAdjR > avgBaseR + 400.0)
        assertTrue("Adjustment Clip gainB=0.35 must attenuate underlying V1 blue channel", avgAdjB < avgBaseB - 200.0)

        // 2. Compound Clip Creation -> Recursive Nested Render -> Decompose in Place
        val firstV1 = tl.clips.first { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
        val compoundedProj = TimelineEditEngine.createCompoundClip(
            project = baseProj,
            timelineId = tl.id,
            selectedClipIds = setOf(firstV1.id),
            compoundName = "Nested Scene 1"
        )
        val compTl = compoundedProj.timelines.first { it.id == tl.id }
        val compClip = compTl.clips.first { it.name == "Nested Scene 1" && it.trackType == TrackType.VIDEO }
        val nestedRender = TimelineFrameCompositor.renderTimelineFrame(
            context = null,
            project = compoundedProj,
            timeline = compTl,
            frameIndex = compClip.recordStartFrame + 5L,
            width = w,
            height = h
        ).gradedPixels
        assertTrue("Recursive Compound Clip render must produce non-black video pixels", nestedRender.any { (it and 0x00FFFFFF) != 0 })

        val decomposedProj = TimelineEditEngine.decomposeCompoundClip(
            project = compoundedProj,
            timelineId = tl.id,
            compoundClipId = compClip.id
        )
        val decompTl = decomposedProj.timelines.first { it.id == tl.id }
        assertFalse("Decomposed timeline must remove Compound Clip wrapper", decompTl.clips.any { it.id == compClip.id })
        assertTrue(
            "Decomposed timeline must restore underlying media clip",
            decompTl.clips.any { it.mediaPoolItemId == firstV1.mediaPoolItemId && it.recordStartFrame == firstV1.recordStartFrame }
        )

        // 3. Multicam Live Cut at Playhead + Roll / Slip / Slide + Speed Points + Reverse Speed
        val mcCutTl = TimelineEditEngine.cutOrSwitchMulticamAngle(
            timeline = tl.copy(playheadFrame = firstV1.recordStartFrame + 12L),
            clipId = firstV1.id,
            newAngleIndex = 2,
            cutAtPlayhead = true,
            switchVideo = true
        )
        val rightHalfMc = mcCutTl.clips.firstOrNull {
            it.trackType == TrackType.VIDEO && it.recordStartFrame == firstV1.recordStartFrame + 12L
        }
        assertNotNull("Live multicam cut must blade-split clip at playhead", rightHalfMc)
        assertEquals(2, rightHalfMc!!.activeMulticamVideoAngle)

        val slippedTl = TimelineEditEngine.slipClip(
            timeline = tl,
            clipId = firstV1.id,
            deltaFrames = 4L
        )
        assertEquals(firstV1.durationFrames, slippedTl.clips.first { it.id == firstV1.id }.durationFrames)

        val speedClip = firstV1.copy(
            sourceStartFrame = 10L,
            durationFrames = 40L,
            speedPoints = listOf(
                SpeedPoint(timelineOffsetFrames = 0L, speedPercent = 200f),
                SpeedPoint(timelineOffsetFrames = 20L, speedPercent = 50f)
            )
        )
        val srcAt0 = speedClip.computeSourceFrameAt(speedClip.recordStartFrame)
        val srcAt20 = speedClip.computeSourceFrameAt(speedClip.recordStartFrame + 20L)
        val srcAt30 = speedClip.computeSourceFrameAt(speedClip.recordStartFrame + 30L)
        assertEquals(10L, srcAt0)
        assertEquals(50L, srcAt20) // 20 frames @ 200% = +40 source frames
        assertEquals(55L, srcAt30) // next 10 frames @ 50% = +5 source frames

        val revClip = firstV1.copy(
            sourceStartFrame = 10L,
            durationFrames = 20L,
            properties = firstV1.properties.copy(reverseSpeed = true, speedPercent = 100f)
        )
        assertTrue(revClip.computeSourceFrameAt(revClip.recordStartFrame) > revClip.computeSourceFrameAt(revClip.recordStartFrame + 15L))

        // 4. Real OpenFX Shaders (Gaussian Blur, Vignette, Film Grain, Glow) modify pixels
        for (fxName in listOf("Gaussian Blur", "Vignette", "Film Grain", "Glow")) {
            val fxClip = firstV1.copy(
                effects = listOf(
                    AppliedEffectInstance(
                        id = "ofx_$fxName",
                        effectId = fxName.lowercase().replace(' ', '_'),
                        displayName = fxName,
                        category = "Studio FX",
                        enabled = true,
                        parameters = mapOf("Strength" to 0.75f, "Radius" to 0.65f, "Amount" to 0.70f)
                    )
                )
            )
            val fxTl = tl.copy(clips = tl.clips.map { if (it.id == firstV1.id) fxClip else it })
            val fxPixels = TimelineFrameCompositor.renderTimelineFrame(
                context = null,
                project = baseProj.copy(timelines = listOf(fxTl)),
                timeline = fxTl,
                frameIndex = firstV1.recordStartFrame + 4L,
                width = w,
                height = h
            ).gradedPixels
            assertFalse("OpenFX '$fxName' must alter rendered frame pixels", fxPixels.contentEquals(baselineFrame))
        }
    }

    @Test
    fun fusionAllToolsCatalog_3dAndParticles_bezierKeyframesAndExpressions_evaluateRealPixels() {
        val w = 64
        val h = 36
        val mediaIn = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val r = (x * 255) / (w - 1)
            val g = 180
            val b = (y * 255) / (h - 1)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        // 1. Verify ALL_TOOLS catalog has >= 59 tools and key generators/filters/subtools execute cleanly
        assertTrue("Expected full Fusion tool catalog (>= 59 specs)", FusionFlowEngine.ALL_TOOLS.size >= 59)
        for (spec in FusionFlowEngine.ALL_TOOLS) {
            val baseComp = FusionComposition.defaultPassthrough()
            val inserted = FusionFlowEngine.insertToolSpecAfterSelected(baseComp, spec)
            val out = FusionFlowEngine.evaluateComposition(mediaIn, w, h, inserted, frameIndex = 8L)
            assertEquals("Tool ${spec.label} must return exact frame buffer size", w * h, out.size)
        }

        // 2. Verify Text+ renders visible white glyph pixels over black background
        val blackBg = IntArray(w * h) { 0xFF000000.toInt() }
        val textComp = FusionFlowEngine.insertQuickToolNode(FusionComposition.defaultPassthrough(), FusionNodeType.TEXT_PLUS)
        val textPixels = FusionFlowEngine.evaluateComposition(blackBg, w, h, textComp, frameIndex = 0L)
        assertTrue("Text+ must rasterize visible bright glyph pixels over black background", textPixels.any { (it and 0x00FFFFFF) != 0 })

        // 3. Verify 3D Scene Pipeline: Shape3D -> Merge3D (+ Camera3D + PointLight3D) -> Renderer3D -> MediaOut1
        val comp3d = FusionComposition(
            nodes = listOf(
                FusionNode(id = "s3d", name = "Shape3D1", type = FusionNodeType.SHAPE_3D, gridX = 0f, gridY = 0f, colorR = 0.95f, colorG = 0.35f, colorB = 0.2f),
                FusionNode(id = "cam3d", name = "Camera3D1", type = FusionNodeType.CAMERA_3D, gridX = 0f, gridY = 1f, extraParams = mapOf("camFov" to 45f, "camZ" to 3.0f)),
                FusionNode(id = "lit3d", name = "PointLight1", type = FusionNodeType.POINT_LIGHT_3D, gridX = 0f, gridY = 2f),
                FusionNode(id = "m3d", name = "Merge3D1", type = FusionNodeType.MERGE_3D, gridX = 1f, gridY = 0f),
                FusionNode(id = "r3d", name = "Renderer3D1", type = FusionNodeType.RENDERER_3D, gridX = 2f, gridY = 0f),
                FusionNode(id = "out", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 3f, gridY = 0f)
            ),
            pipes = listOf(
                FusionPipe("p1", "s3d", "m3d", FusionPortRole.MAGENTA_PARTICLE_3D),
                FusionPipe("p2", "cam3d", "m3d", FusionPortRole.GREEN_SECONDARY_FG),
                FusionPipe("p3", "lit3d", "m3d", FusionPortRole.BLUE_EFFECT_MASK),
                FusionPipe("p4", "m3d", "r3d", FusionPortRole.MAGENTA_PARTICLE_3D),
                FusionPipe("p5", "r3d", "out", FusionPortRole.YELLOW_PRIMARY_BG)
            ),
            selectedNodeId = "r3d"
        )
        val out3d = FusionFlowEngine.evaluateComposition(blackBg, w, h, comp3d, frameIndex = 5L)
        assertTrue("3D Renderer3D Z-buffer pipeline must shade visible 3D mesh pixels", out3d.any { (it and 0x00FFFFFF) != 0 })

        // 4. Verify Lagrangian Particle Solver: pEmitter -> pTurbulence -> pRender -> MediaOut1
        val compParticles = FusionComposition(
            nodes = listOf(
                FusionNode(id = "pem", name = "pEmitter1", type = FusionNodeType.P_EMITTER, gridX = 0f, gridY = 0f, extraParams = mapOf("pRate" to 24f, "pLife" to 40f, "pVel" to 0.02f)),
                FusionNode(id = "pturb", name = "pTurbulence1", type = FusionNodeType.P_TURBULENCE, gridX = 1f, gridY = 0f, extraParams = mapOf("pTurb" to 0.005f)),
                FusionNode(id = "prn", name = "pRender1", type = FusionNodeType.P_RENDER, gridX = 2f, gridY = 0f),
                FusionNode(id = "out", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 3f, gridY = 0f)
            ),
            pipes = listOf(
                FusionPipe("pp1", "pem", "pturb", FusionPortRole.MAGENTA_PARTICLE_3D),
                FusionPipe("pp2", "pturb", "prn", FusionPortRole.MAGENTA_PARTICLE_3D),
                FusionPipe("pp3", "prn", "out", FusionPortRole.YELLOW_PRIMARY_BG)
            ),
            selectedNodeId = "prn"
        )
        val outParticles = FusionFlowEngine.evaluateComposition(blackBg, w, h, compParticles, frameIndex = 12L)
        assertTrue("Lagrangian Particle system at frame 12 must render live particle sprites", outParticles.any { (it and 0x00FFFFFF) != 0 })

        // 5. Verify Smooth Bezier Keyframes & `=` Simple Expressions across time
        val animComp = FusionComposition(
            nodes = listOf(
                FusionNode(id = "in", name = "MediaIn1", type = FusionNodeType.MEDIA_IN, gridX = 0f, gridY = 0f),
                FusionNode(
                    id = "bc",
                    name = "BrightnessContrast1",
                    type = FusionNodeType.BRIGHTNESS_CONTRAST,
                    gridX = 1f,
                    gridY = 0f,
                    keyframes = mapOf(
                        "ccBrightness" to listOf(
                            KeyframePoint(frameOffset = 0L, value = -0.35f, interpolation = "Smooth"),
                            KeyframePoint(frameOffset = 20L, value = 0.45f, interpolation = "Smooth")
                        )
                    ),
                    expressions = mapOf("ccSaturation" to "= 0.2 + 0.04 * time")
                ),
                FusionNode(id = "out", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 2f, gridY = 0f)
            ),
            pipes = listOf(
                FusionPipe("kp1", "in", "bc", FusionPortRole.YELLOW_PRIMARY_BG),
                FusionPipe("kp2", "bc", "out", FusionPortRole.YELLOW_PRIMARY_BG)
            )
        )
        val f0 = FusionFlowEngine.evaluateComposition(mediaIn, w, h, animComp, frameIndex = 0L)
        val f10 = FusionFlowEngine.evaluateComposition(mediaIn, w, h, animComp, frameIndex = 10L)
        val f20 = FusionFlowEngine.evaluateComposition(mediaIn, w, h, animComp, frameIndex = 20L)
        val sumLuma0 = f0.sumOf { ((it ushr 16) and 0xFF) + ((it ushr 8) and 0xFF) + (it and 0xFF) }
        val sumLuma10 = f10.sumOf { ((it ushr 16) and 0xFF) + ((it ushr 8) and 0xFF) + (it and 0xFF) }
        val sumLuma20 = f20.sumOf { ((it ushr 16) and 0xFF) + ((it ushr 8) and 0xFF) + (it and 0xFF) }
        assertTrue("Bezier keyframe + expression must monotonically brighten from frame 0 -> 10 -> 20", sumLuma0 < sumLuma10 && sumLuma10 < sumLuma20)
    }

    @Test
    fun colorRemoteGrades_dynamicVsStaticKeyframes_sharpenTetrahedralLut_chartMatchAndScopes() {
        // 1. Remote Grades & Dynamic vs Static Color Keyframes
        val localGraph = ColorNodeGraph.defaultSingleNode()
        val remoteGraph = localGraph.copy(nodes = localGraph.nodes.map { it.copy(gainR = 1.60f) })
        val mediaItem = MediaPoolItem(
            id = "mp_remote",
            binId = "master",
            name = "RemoteClip.mov",
            type = MediaItemType.VIDEO,
            remoteColorNodeGraph = remoteGraph
        )
        val remoteClip = TimelineClip(
            id = "c_rem",
            mediaPoolItemId = "mp_remote",
            name = "RemoteClip.mov",
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 48L,
            useRemoteGrades = true,
            colorNodeGraph = localGraph
        )
        val (resolvedRemote, _) = ColorGradingEngine.resolveEffectiveClipGrade(remoteClip, mediaItem, 0L)
        assertEquals(1.60f, resolvedRemote.nodes.first().gainR, 1e-4f)

        val g0 = localGraph.copy(nodes = localGraph.nodes.map { it.copy(gainG = 1.0f) })
        val g20 = localGraph.copy(nodes = localGraph.nodes.map { it.copy(gainG = 2.0f) })
        val dynClip = remoteClip.copy(
            useRemoteGrades = false,
            colorKeyframes = listOf(
                ColorKeyframeSnapshot(localFrameOffset = 0L, isDynamic = true, graph = g0),
                ColorKeyframeSnapshot(localFrameOffset = 20L, isDynamic = true, graph = g20)
            )
        )
        val staticClip = remoteClip.copy(
            useRemoteGrades = false,
            colorKeyframes = listOf(
                ColorKeyframeSnapshot(localFrameOffset = 0L, isDynamic = false, graph = g0),
                ColorKeyframeSnapshot(localFrameOffset = 20L, isDynamic = false, graph = g20)
            )
        )
        assertEquals(1.5f, ColorGradingEngine.resolveEffectiveClipGrade(dynClip, null, 10L).first.nodes.first().gainG, 1e-3f)
        assertEquals(1.0f, ColorGradingEngine.resolveEffectiveClipGrade(staticClip, null, 10L).first.nodes.first().gainG, 1e-3f)
        assertEquals(2.0f, ColorGradingEngine.resolveEffectiveClipGrade(staticClip, null, 20L).first.nodes.first().gainG, 1e-3f)

        // 2. Sharpen (blurRadius < 0.50f) increases edge contrast vs Unity (0.50f) vs Blur (> 0.50f)
        val ew = 32
        val eh = 16
        val stepEdge = IntArray(ew * eh) { idx ->
            val v = if ((idx % ew) < ew / 2) 72 else 184
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val sharpenGraph = localGraph.copy(nodes = localGraph.nodes.map { it.copy(blurRadius = 0.18f, blurRadiusR = 0.18f, blurRadiusG = 0.18f, blurRadiusB = 0.18f) })
        val blurGraph = localGraph.copy(nodes = localGraph.nodes.map { it.copy(blurRadius = 0.92f, blurRadiusR = 0.92f, blurRadiusG = 0.92f, blurRadiusB = 0.92f) })
        val sharpened = ColorGradingEngine.evaluateNodeGraph(stepEdge, ew, eh, sharpenGraph)
        val blurred = ColorGradingEngine.evaluateNodeGraph(stepEdge, ew, eh, blurGraph)
        val rowMid = (eh / 2) * ew
        val edgeJumpUnity = ((stepEdge[rowMid + ew / 2] and 0xFF) - (stepEdge[rowMid + ew / 2 - 1] and 0xFF))
        val edgeJumpSharp = ((sharpened[rowMid + ew / 2] and 0xFF) - (sharpened[rowMid + ew / 2 - 1] and 0xFF))
        val edgeJumpBlur = ((blurred[rowMid + ew / 2] and 0xFF) - (blurred[rowMid + ew / 2 - 1] and 0xFF))
        assertTrue("Sharpen (radius < 0.50) must accentuate step edge beyond unity", edgeJumpSharp > edgeJumpUnity)
        assertTrue("Blur (radius > 0.50) must soften step edge below unity", edgeJumpBlur < edgeJumpUnity)

        // 3. Tetrahedral vs Trilinear 3D LUT neutral-axis purity
        val lutTable = FloatArray(2 * 2 * 2 * 3)
        // Set neutral diagonal (0,0,0)=(0,0,0) and (1,1,1)=(1,1,1), but warp off-diagonal vertex (1,0,0) strongly
        for (bi in 0..1) {
            for (gi in 0..1) {
                for (ri in 0..1) {
                    val off = ((bi * 2 + gi) * 2 + ri) * 3
                    if (ri == 1 && gi == 0 && bi == 0) {
                        lutTable[off] = 1.0f; lutTable[off + 1] = 0.35f; lutTable[off + 2] = 0.0f
                    } else {
                        lutTable[off] = ri.toFloat(); lutTable[off + 1] = gi.toFloat(); lutTable[off + 2] = bi.toFloat()
                    }
                }
            }
        }
        val testLut = CubeLut3D("TestSimplex", size = 2, tableRgb = lutTable)
        val tetGray = testLut.sampleTetrahedral(0.5f, 0.5f, 0.5f)
        val triGray = testLut.sampleTrilinear(0.5f, 0.5f, 0.5f)
        assertEquals("Tetrahedral diagonal must stay pure neutral 0.50 without off-axis cross-talk", 0.5f, tetGray[1], 1e-5f)
        assertTrue("Trilinear averages all 8 corners including warped (1,0,0)", abs(triGray[1] - 0.5f) > 0.02f)

        // 4. 24-Patch Color Chart Solver & CIE 1976 u'v' + Extents Video Scopes
        val cw = 96
        val ch = 64
        val warmChart = IntArray(cw * ch) { idx ->
            val x = (idx % cw).toFloat() / cw
            val y = (idx / cw).toFloat() / ch
            val col = ((x * 6f).toInt()).coerceIn(0, 5)
            val row = ((y * 4f).toInt()).coerceIn(0, 3)
            val pIdx = (row * 6 + col) * 3
            // Simulate warm tungsten cast (R*1.15, B*0.70)
            val r = (ColorGradingEngine.MACBETH_24_SRGB[pIdx] * 1.15f * 255f).toInt().coerceIn(0, 255)
            val g = (ColorGradingEngine.MACBETH_24_SRGB[pIdx + 1] * 255f).toInt().coerceIn(0, 255)
            val b = (ColorGradingEngine.MACBETH_24_SRGB[pIdx + 2] * 0.70f * 255f).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val fullCorners = listOf(
            CurveControlPoint(0f, 0f),
            CurveControlPoint(1f, 0f),
            CurveControlPoint(1f, 1f),
            CurveControlPoint(0f, 1f)
        )
        val matchedNode = ColorGradingEngine.computeColorChartMatchNode(
            sourcePixels = warmChart,
            width = cw,
            height = ch,
            baseNode = localGraph.nodes.first(),
            chartCorners = fullCorners
        )
        assertTrue(
            "24-patch chart solver must boost cool blue gain relative to red gain to neutralize warm cast",
            matchedNode.gainB > matchedNode.gainR
        )

        val scopeRes = VideoScopesEngine.analyzeFrame(warmChart, cw, ch, lowPassFilter = true, computeExtents = true)
        assertTrue("CIE 1976 u'v' histogram must populate chromaticity bins", scopeRes.cie1976Bins.any { it > 0 })
        val (u65, v65) = VideoScopesEngine.xyToUvPrime(0.3127f, 0.3290f)
        assertEquals(0.1978f, u65, 1e-3f)
        assertEquals(0.4683f, v65, 1e-3f)
    }

    @Test
    fun fairlight14FxCatalog_statefulZeroClickEq_rtaFftBs1770_baselineTiffAndInterchangeRoundTrips() {
        val tempDir = Files.createTempDirectory("resolve21_parity_audio_io").toFile()
        try {
            val sr = 48_000
            val frames = 1024
            val testSignal = FloatArray(frames * 2) { idx ->
                val f = idx / 2
                val s = 0.45 * sin(2.0 * PI * 1000.0 * f / sr) + 0.15 * sin(2.0 * PI * 220.0 * f / sr)
                s.toFloat()
            }

            // 1. All 14 Fairlight FX plugins produce finite, non-silent stereo audio
            assertEquals(14, FairlightDspEngine.FAIRLIGHT_FX_CATALOG.size)
            for (pluginName in FairlightDspEngine.FAIRLIGHT_FX_CATALOG) {
                FairlightDspEngine.resetState("fx_test_$pluginName")
                val strip = FairlightChannelStrip(
                    id = "fx_test_$pluginName",
                    targetTrackOrBusId = "a1",
                    label = "A1",
                    eqEnabled = false,
                    inserts = listOf(
                        AppliedEffectInstance(
                            id = "ins_$pluginName",
                            effectId = pluginName.lowercase(),
                            displayName = pluginName,
                            category = "Audio FX",
                            enabled = true,
                            parameters = FairlightDspEngine.defaultParametersForFx(pluginName)
                        )
                    )
                )
                val outBuf = FairlightDspEngine.processStereoBuffer(testSignal.copyOf(), sr, strip)
                assertTrue("Plugin '$pluginName' must produce finite samples", outBuf.all { it.isFinite() })
                assertTrue("Plugin '$pluginName' must produce non-silent output", outBuf.any { abs(it) > 1e-4f })
            }

            // 2. Zero-click stateful Biquad continuity across two 512-frame chunks vs single 1024-frame pass
            val eqStrip = FairlightChannelStrip(
                id = "eq_continuity",
                targetTrackOrBusId = "a1",
                label = "A1",
                eqEnabled = true,
                eqBands = FairlightChannelStrip.defaultSixBands().map { b ->
                    if (b.bandNumber == 4) b.copy(enabled = true, gainDb = 9.0f, frequencyHz = 1000f, qFactor = 2.2f) else b
                }
            )
            FairlightDspEngine.resetState("eq_continuity")
            val singlePass = FairlightDspEngine.processStereoBuffer(testSignal.copyOf(), sr, eqStrip)

            FairlightDspEngine.resetState("eq_continuity")
            val halfA = testSignal.copyOfRange(0, frames) // 512 stereo frames = 1024 floats
            val halfB = testSignal.copyOfRange(frames, frames * 2)
            FairlightDspEngine.processStereoBuffer(halfA, sr, eqStrip)
            val halfBProcessed = FairlightDspEngine.processStereoBuffer(halfB, sr, eqStrip)
            for (i in halfBProcessed.indices) {
                assertEquals(
                    "Stateful Biquad chunk boundary must match single-pass sample $i without discontinuity",
                    singlePass[frames + i],
                    halfBProcessed[i],
                    1e-4f
                )
            }

            // 3. 2048-pt Hann FFT RTA Spectrum & BS.1770-4 Loudness
            val sine2048 = FloatArray(2048 * 2) { idx ->
                (0.5 * sin(2.0 * PI * 1000.0 * (idx / 2) / sr)).toFloat()
            }
            val rtaBins = FairlightDspEngine.computeLiveRtaSpectrum64BinsDb(sine2048, sr)
            assertEquals(64, rtaBins.size)
            val peakBin = rtaBins.indices.maxByOrNull { rtaBins[it] } ?: 0
            assertTrue("1 kHz sine wave FFT peak bin ($peakBin) must fall in midrange log bins", peakBin in 28..44)

            val loud = FairlightDspEngine.analyzeLoudnessBs1770(sine2048, sr)
            assertTrue("BS.1770-4 momentary loudness must be finite", loud.momentaryLufs.isFinite())
            assertTrue("True Peak dBTP for 0.5 amplitude sine (~ -6 dBTP) must be in [-8..-4]", loud.truePeakDbtp in -8.5f..-4.0f)

            // 4. Genuine Baseline Uncompressed Little-Endian TIFF (8-bit & 16-bit) magic 49 49 2A 00
            val imgW = 16
            val imgH = 12
            val px = IntArray(imgW * imgH) { 0xFF3388CC.toInt() }
            val tiffFile = File(tempDir, "master_still_16bit.tif")
            val okTiff = DeliverRenderEngine.exportPhotoBitmapToFile(
                argbPixels = px,
                width = imgW,
                height = imgH,
                settings = PhotoDeliverSettings(format = PhotoExportFormatType.TIFF, bitDepth = 16, resolutionPpi = 300),
                outputFile = tiffFile,
                context = null
            )
            assertTrue("16-bit Baseline TIFF export must succeed", okTiff)
            val tiffHeader = tiffFile.readBytes().take(4).toByteArray()
            assertArrayEquals(
                "TIFF file must start with genuine Little-Endian Baseline TIFF magic 49 49 2A 00",
                byteArrayOf(0x49, 0x49, 0x2A, 0x00),
                tiffHeader
            )
            assertTrue("16-bit RGB 16x12 TIFF payload must exceed uncompressed pixel byte count", tiffFile.length() >= imgW * imgH * 6)

            // 5. `%` Filename Token Resolution & Full Round-Trip Interchange (.drt, .drb, .dra, .fcpxml, .edl, .srt, .aaf, .csv, .mhl)
            val proj = ResolveDemoFactory.createStarterProject()
            val tl = proj.activeTimeline!!
            val resolvedName = ResolveInterchangeEngine.resolveDeliverFilenameTokens(
                rawTemplate = "%Project Name_%Timeline Name_%Clip Number_%Resolution",
                project = proj,
                timeline = tl,
                clipIndexOneBased = 7,
                width = 3840,
                height = 2160
            )
            assertTrue(resolvedName.contains(tl.name))
            assertTrue(resolvedName.contains("007"))
            assertTrue(resolvedName.contains("3840x2160"))

            // .drt round-trip
            val drtText = ResolveInterchangeEngine.exportTimelineDrt(proj, tl)
            val afterDrt = ResolveInterchangeEngine.importTimelineDrt(proj, drtText)
            assertEquals(proj.timelines.size + 1, afterDrt.timelines.size)

            // .drb round-trip
            val drbText = ResolveInterchangeEngine.exportBinDrb(proj, "master")
            val afterDrb = ResolveInterchangeEngine.importBinDrb(proj, drbText, "master")
            assertTrue(afterDrb.bins.size > proj.bins.size)

            // .dra ZIP Project Archive round-trip
            val draZip = File(tempDir, "TestArchive.dra")
            ResolveInterchangeEngine.exportProjectArchiveDra(proj, draZip)
            assertTrue(draZip.exists() && draZip.length() > 128L)
            val extractedDir = File(tempDir, "extracted_dra")
            val restoredDraProj = ResolveInterchangeEngine.importProjectArchiveDra(draZip, extractedDir)
            assertEquals(proj.timelines.size, restoredDraProj.timelines.size)

            // FCPXML, CMX 3600 EDL, SRT, AAF, CSV, and ASC-MHL round-trips
            val fcpxml = DeliverRenderEngine.exportTimelineFcpxml(proj, tl)
            val afterFcpxml = ResolveInterchangeEngine.importTimelineFcpxml(proj, fcpxml, "Imported FCPXML")
            assertEquals(proj.timelines.size + 1, afterFcpxml.timelines.size)
            assertTrue(afterFcpxml.timelines.last().clips.isNotEmpty())

            val edl = DeliverRenderEngine.exportTimelineCmx3600Edl(proj, tl)
            val afterEdl = ResolveInterchangeEngine.importTimelineCmx3600Edl(proj, edl, "Imported EDL")
            assertEquals(proj.timelines.size + 1, afterEdl.timelines.size)
            assertTrue(afterEdl.timelines.last().clips.isNotEmpty())

            val srtSample = "1\n00:00:01,000 --> 00:00:03,000\nHello BookCut Studio!\n\n"
            val projWithSub = ResolveInterchangeEngine.importSubtitlesSrtIntoTimeline(proj, srtSample, "Subtitles.srt")
            assertTrue(projWithSub.activeTimeline!!.clips.any { it.trackType == TrackType.SUBTITLE && it.properties.textContent.contains("Hello BookCut") })

            val aaf = ResolveInterchangeEngine.exportTimelineAaf(proj, tl)
            val afterAaf = ResolveInterchangeEngine.importTimelineAaf(proj, aaf, "Imported AAF")
            assertEquals(proj.timelines.size + 1, afterAaf.timelines.size)
            assertTrue(afterAaf.timelines.last().clips.isNotEmpty())

            val csv = ResolveInterchangeEngine.exportMediaPoolMetadataCsv(proj)
            assertTrue(csv.contains("File Name"))
            val afterCsv = ResolveInterchangeEngine.importMediaPoolMetadataCsvOrAle(proj, csv)
            assertEquals(proj.mediaPool.size, afterCsv.mediaPool.size)

            val mhlXml = ResolveInterchangeEngine.buildMhlXml(
                listOf(MhlHashEntry("Clip001.mov", 1048576L, "xxhash64", "0123456789abcdef", 1794420000000L))
            )
            assertTrue(mhlXml.contains("<hashlist") && mhlXml.contains("0123456789abcdef"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun newModalsAndFloatingWindows_renderCleanlyInComposeDesktopShell() {
        val tempRoot = Files.createTempDirectory("resolve21_parity_modals_ui").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            composeRule.setContent {
                Box(modifier = Modifier.size(1600.dp, 960.dp)) {
                    ResolveStudioShell(viewModel = viewModel)
                }
            }
            composeRule.waitForIdle()

            // Exercise every newly added macOS Resolve modal & floating utility window
            viewModel.updateUi { it.copy(showPreferencesDialog = true) }
            composeRule.waitForIdle()

            viewModel.updateUi { it.copy(showPreferencesDialog = false, showKeyboardCustomizationDialog = true) }
            composeRule.waitForIdle()

            viewModel.updateUi {
                it.copy(
                    showKeyboardCustomizationDialog = false,
                    showClipAttributesDialog = true,
                    clipAttributesTargetIds = setOf("media_clip_1")
                )
            }
            composeRule.waitForIdle()

            viewModel.updateUi {
                it.copy(
                    showClipAttributesDialog = false,
                    showGoToTimecodeHud = true,
                    goToTimecodeInitialBuffer = "+12"
                )
            }
            composeRule.waitForIdle()

            viewModel.updateUi {
                it.copy(
                    showGoToTimecodeHud = false,
                    showDataBurnInWindow = true,
                    showFloatingTimecodeWindow = true,
                    showHistoryWindow = true,
                    showFloatingScopesWindow = true
                )
            }
            composeRule.waitForIdle()

            viewModel.updateUi {
                it.copy(
                    showDataBurnInWindow = false,
                    showFloatingTimecodeWindow = false,
                    showHistoryWindow = false,
                    showFloatingScopesWindow = false,
                    viewerCinemaMode = true
                )
            }
            composeRule.waitForIdle()
            assertTrue(viewModel.uiState.value.viewerCinemaMode)

            viewModel.updateUi { it.copy(viewerCinemaMode = false) }
            composeRule.waitForIdle()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun editPointHoverCursors_selectionCenterRoll_rollerCycling_extendNudgeTransitionAndThroughEditParity() {
        val tempRoot = Files.createTempDirectory("resolve21_edit_point_parity").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            viewModel.updateUi { it.copy(currentPage = ResolvePage.EDIT, editToolMode = EditToolMode.SELECTION) }

            val tl0 = viewModel.uiState.value.activeProject.activeTimeline!!
            val v1Clips = tl0.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }.sortedBy { it.recordStartFrame }
            assertEquals(2, v1Clips.size)
            assertEquals(120L, v1Clips[0].recordEndFrame)
            assertEquals(120L, v1Clips[1].recordStartFrame)

            // 1. Selection Mode (`A`) pointer hit-testing around frame 120 (`cutX = 480f` at `pxPerFrame = 4f`)
            val pxPerF = 4f
            val cutX = 120f * pxPerF // 480f
            val leftResizeHit = TimelineEditEngine.hitTestTrackPointerZone(
                clipsOnTrack = v1Clips,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                pointerX = cutX - 10f,
                pointerY = 28f,
                laneHeightPx = 56f,
                pxPerFrame = pxPerF,
                toolMode = EditToolMode.SELECTION
            )
            assertEquals(TimelinePointerZoneKind.OUTGOING_RESIZE, leftResizeHit.kind)
            assertEquals(EditPointSide.OUTGOING, leftResizeHit.editPointSide)
            assertFalse("Clip 1 has 120 tail handle frames -> Green roller (not at media limit)", leftResizeHit.atMediaHandleLimit)

            val centerRollHit = TimelineEditEngine.hitTestTrackPointerZone(
                clipsOnTrack = v1Clips,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                pointerX = cutX,
                pointerY = 28f,
                laneHeightPx = 56f,
                pxPerFrame = pxPerF,
                toolMode = EditToolMode.SELECTION
            )
            assertEquals("Selection Mode (A) center seam MUST resolve to CENTER_ROLL", TimelinePointerZoneKind.CENTER_ROLL, centerRollHit.kind)
            assertEquals(EditPointSide.ROLL, centerRollHit.editPointSide)

            val rightResizeHit = TimelineEditEngine.hitTestTrackPointerZone(
                clipsOnTrack = v1Clips,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                pointerX = cutX + 10f,
                pointerY = 28f,
                laneHeightPx = 56f,
                pxPerFrame = pxPerF,
                toolMode = EditToolMode.SELECTION
            )
            assertEquals(TimelinePointerZoneKind.INCOMING_RESIZE, rightResizeHit.kind)
            assertEquals(EditPointSide.INCOMING, rightResizeHit.editPointSide)
            assertFalse("Clip 2 has 24 head handle frames -> Green roller", rightResizeHit.atMediaHandleLimit)

            // Frame 0 start edge has sourceStartFrame == 0 -> Red media-limit indicator!
            val headZeroLimitHit = TimelineEditEngine.hitTestTrackPointerZone(
                clipsOnTrack = v1Clips,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                pointerX = 2f,
                pointerY = 28f,
                laneHeightPx = 56f,
                pxPerFrame = pxPerF,
                toolMode = EditToolMode.SELECTION
            )
            assertEquals(TimelinePointerZoneKind.INCOMING_RESIZE, headZeroLimitHit.kind)
            assertTrue("Zero head handle at frame 0 must flag atMediaHandleLimit = true (Red roller)", headZeroLimitHit.atMediaHandleLimit)

            // Top-corner Fade-In / Fade-Out hover handles
            val fadeInHit = TimelineEditEngine.hitTestTrackPointerZone(
                clipsOnTrack = v1Clips,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                pointerX = 2f,
                pointerY = 5f,
                laneHeightPx = 56f,
                pxPerFrame = pxPerF,
                toolMode = EditToolMode.SELECTION
            )
            assertEquals(TimelinePointerZoneKind.FADE_IN_HANDLE, fadeInHit.kind)

            // 2. Trim Edit Mode (`T`) hit-testing: Ripple on left/right of seam, Roll on center, Slip upper, Slide lower
            val trimLeftRipple = TimelineEditEngine.hitTestTrackPointerZone(
                clipsOnTrack = v1Clips,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                pointerX = cutX - 10f,
                pointerY = 28f,
                laneHeightPx = 56f,
                pxPerFrame = pxPerF,
                toolMode = EditToolMode.TRIM
            )
            assertEquals(TimelinePointerZoneKind.OUTGOING_RIPPLE, trimLeftRipple.kind)
            val slipUpper = TimelineEditEngine.hitTestTrackPointerZone(
                clipsOnTrack = v1Clips,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                pointerX = 200f,
                pointerY = 18f,
                laneHeightPx = 56f,
                pxPerFrame = pxPerF,
                toolMode = EditToolMode.TRIM
            )
            val slideLower = TimelineEditEngine.hitTestTrackPointerZone(
                clipsOnTrack = v1Clips,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                pointerX = 200f,
                pointerY = 44f,
                laneHeightPx = 56f,
                pxPerFrame = pxPerF,
                toolMode = EditToolMode.TRIM
            )
            assertEquals(TimelinePointerZoneKind.SLIP_UPPER, slipUpper.kind)
            assertEquals(TimelinePointerZoneKind.SLIDE_LOWER, slideLower.kind)

            // 3. `V` Select Nearest Edit Point -> `U` Cycle Outgoing / Roll / Incoming -> `,`/`.` Nudge -> `E` Extend
            viewModel.seekTimelineFrame(112L)
            ResolveEditorialActions.selectNearestEditPoint(viewModel.uiState.value, viewModel)
            val selectedV = viewModel.uiState.value.selectedEditPoint
            assertNotNull(selectedV)
            assertEquals(120L, selectedV!!.cutFrame)
            assertEquals(EditPointSide.ROLL, selectedV.side)

            // Cycle `U`: ROLL -> INCOMING -> OUTGOING -> ROLL
            ResolveEditorialActions.toggleRollRippleMode(viewModel.uiState.value, viewModel)
            assertEquals(EditPointSide.INCOMING, viewModel.uiState.value.selectedEditPoint!!.side)
            ResolveEditorialActions.toggleRollRippleMode(viewModel.uiState.value, viewModel)
            assertEquals(EditPointSide.OUTGOING, viewModel.uiState.value.selectedEditPoint!!.side)
            ResolveEditorialActions.toggleRollRippleMode(viewModel.uiState.value, viewModel)
            assertEquals(EditPointSide.ROLL, viewModel.uiState.value.selectedEditPoint!!.side)

            // Nudge Roll `-5` frames (`Shift+,`): cut moves `120 -> 115`, total timeline duration stays `216`!
            ResolveEditorialActions.nudgeSelectionOrPlayhead(viewModel.uiState.value, viewModel, -5L)
            val tlAfterRoll = viewModel.uiState.value.activeProject.activeTimeline!!
            val v1AfterRoll = tlAfterRoll.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }.sortedBy { it.recordStartFrame }
            assertEquals(115L, viewModel.uiState.value.selectedEditPoint!!.cutFrame)
            assertEquals(115L, v1AfterRoll[0].recordEndFrame)
            assertEquals(115L, v1AfterRoll[1].recordStartFrame)
            assertEquals("Roll Trim must preserve total timeline duration (216f)", 216L, v1AfterRoll[1].recordEndFrame)

            // `E` Extend Edit to Playhead (`playhead = 128L`): rolls cut `115 -> 128`!
            viewModel.seekTimelineFrame(128L)
            ResolveEditorialActions.extendEditToPlayhead(viewModel.uiState.value, viewModel)
            assertEquals(128L, viewModel.uiState.value.selectedEditPoint!!.cutFrame)

            // 4. `Ctrl+T` Apply Transition at Edit Point + `Delete` Remove Transition
            ResolveEditorialActions.toggleRollRippleMode(viewModel.uiState.value, viewModel) // INCOMING `[` -> Left align
            ResolveEditorialActions.addDefaultTransition(viewModel.uiState.value, viewModel)
            val clip2WithTr = viewModel.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == v1Clips[1].id }
            assertNotNull("Ctrl+T on selected edit point must attach Cross Dissolve", clip2WithTr.startTransition)
            assertEquals("Left", clip2WithTr.startTransition!!.alignment)

            viewModel.deleteSelectedTimelineClips(ripple = false)
            val clip2RemovedTr = viewModel.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == v1Clips[1].id }
            assertNull("Delete on edit point with transition must remove transition without deleting clips", clip2RemovedTr.startTransition)

            // 5. Through-Edit Split & Heal (`Delete` rejoins continuous split clip!)
            viewModel.seekTimelineFrame(60L)
            viewModel.updateUi { it.copy(selectedTimelineClipIds = emptySet(), selectedEditPoint = null) }
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Split at 60") { proj ->
                val curTl = proj.activeTimeline!!
                val split = TimelineEditEngine.bladeSplitAtFrame(curTl, 60L, emptySet())
                proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) split else it })
            }
            val splitV1 = viewModel.uiState.value.activeProject.activeTimeline!!.clips
                .filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
                .sortedBy { it.recordStartFrame }
            assertEquals(3, splitV1.size)
            assertTrue("Blade split must be recognized as a Through Edit", TimelineEditEngine.isThroughEditPair(splitV1[0], splitV1[1]))

            viewModel.seekTimelineFrame(60L)
            ResolveEditorialActions.selectNearestEditPoint(viewModel.uiState.value, viewModel)
            assertEquals(60L, viewModel.uiState.value.selectedEditPoint!!.cutFrame)
            viewModel.deleteSelectedTimelineClips(ripple = false)
            val healedV1 = viewModel.uiState.value.activeProject.activeTimeline!!.clips
                .filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
                .sortedBy { it.recordStartFrame }
            assertEquals("Deleting a Through Edit must heal the two halves back into 2 total V1 clips", 2, healedV1.size)
            assertEquals(128L, healedV1[0].durationFrames)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
