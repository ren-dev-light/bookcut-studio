/**
 * BookCut Studio — Desktop Compose Shell, Three-Domain Undo & Core Invariants Integration Test File.
 *
 * 日本語:
 * BookCut Studio のデスクトップ Compose シェル・3 系統独立 Undo・プロジェクト不変条件を検証する統合テストファイル。
 */
package io.github.bookcut.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.ui.ResolveStudioShell
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-End Application, Core Invariant, and Compose UI Shell
 * Integration Test Suite for BookCut Studio on Google Book OS.
 *
 * 日本語:
 * BookCut Studio のアプリケーション全体・コア不変条件・Compose UI シェル統合テストスイート。
 * 全 8 ページとグローバルモーダルの描画安定性、編集／Fusion／カラーの 3 系統独立 Undo 履歴分離、
 * タイムライン FPS ロック、単一アクティブ字幕トラック制約、未接続カラーノード時のグレード無効化、
 * `.drp` 永続化・写真クイック書き出し・Deliver レンダーキューの一連動作を検証します。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1600dp-h960dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveAppIntegrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allEightPagesAndGlobalModals_renderCleanlyInDesktopWindowWithoutCrash() {
        val tempRoot = Files.createTempDirectory("resolve21_ui_shell_test").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)

            // Verify default landing page is Cut
            assertEquals(ResolvePage.CUT, viewModel.uiState.value.currentPage)

            composeRule.setContent {
                Box(modifier = Modifier.size(1600.dp, 960.dp)) {
                    ResolveStudioShell(viewModel = viewModel)
                }
            }
            composeRule.waitForIdle()

            // Verify bottom 8-page switcher displays all 8 pages
            for (page in ResolvePage.entries) {
                assertTrue(
                    "Expected bottom bar label for ${page.displayName}",
                    composeRule.onAllNodesWithText(page.displayName, substring = false).fetchSemanticsNodes().isNotEmpty()
                )
            }

            // Cycle through every single page in workspace order:
            // Media -> Photo -> Cut -> Edit -> VFX -> Color -> Audio -> Deliver
            for (page in ResolvePage.entries) {
                viewModel.switchPage(page)
                composeRule.waitForIdle()
                assertEquals(page, viewModel.uiState.value.currentPage)
            }

            // Open and verify each global modal dialog
            viewModel.updateUi { it.copy(showProjectManager = true) }
            composeRule.waitForIdle()
            assertTrue(viewModel.uiState.value.showProjectManager)

            viewModel.updateUi { it.copy(showProjectManager = false, showCreateProjectDialog = true) }
            composeRule.waitForIdle()

            viewModel.updateUi { it.copy(showCreateProjectDialog = false, showProjectSettings = true) }
            composeRule.waitForIdle()

            viewModel.updateUi { it.copy(showProjectSettings = false, showQuickExportDialog = true) }
            composeRule.waitForIdle()

            viewModel.updateUi { it.copy(showQuickExportDialog = false, showNewTimelineDialog = true) }
            composeRule.waitForIdle()

            viewModel.updateUi { it.copy(showNewTimelineDialog = false, showNewPhotoAlbumDialog = true) }
            composeRule.waitForIdle()

            viewModel.updateUi { it.copy(showNewPhotoAlbumDialog = false) }
            composeRule.waitForIdle()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun threeIndependentUndoDomains_isolateEditorialFusionAndColor_andPurgeOnProjectSwitch() {
        val tempRoot = Files.createTempDirectory("resolve21_undo_domains").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)

            // 1. Mutate Editorial domain on EDIT page (add timeline marker at frame 12)
            viewModel.switchPage(ResolvePage.EDIT)
            viewModel.seekTimelineFrame(12L)
            viewModel.addMarkerAtPlayhead()
            assertEquals(true, viewModel.uiState.value.activeProject.activeTimeline?.markers?.any { it.frameId == 12L })
            assertTrue(viewModel.canUndo())

            // 2. Switch to FUSION: FUSION undo stack must initially be empty despite Editorial mutation!
            viewModel.switchPage(ResolvePage.FUSION)
            assertFalse("Fusion undo domain must be isolated from Editorial", viewModel.canUndo())

            val v1ClipId = viewModel.uiState.value.activeProject.activeTimeline!!.clips
                .first { it.trackType == TrackType.VIDEO }.id
            val initialFusionNodeCount = viewModel.uiState.value.activeProject.activeTimeline!!.clips
                .first { it.id == v1ClipId }.fusionComposition.nodes.size

            viewModel.mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Add Blur1 in Fusion") { proj ->
                proj.copy(
                    timelines = proj.timelines.map { tl ->
                        tl.copy(
                            clips = tl.clips.map { c ->
                                if (c.id != v1ClipId) c else {
                                    val blurNode = FusionNode(
                                        id = "blur_test_1",
                                        name = "Blur1",
                                        type = FusionNodeType.BLUR,
                                        gridX = 280f,
                                        gridY = 120f
                                    )
                                    c.copy(
                                        fusionComposition = c.fusionComposition.copy(
                                            nodes = c.fusionComposition.nodes + blurNode
                                        )
                                    )
                                }
                            }
                        )
                    }
                )
            }
            assertTrue(viewModel.canUndo())

            // 3. Switch to COLOR: COLOR/PHOTO undo stack must initially be empty despite Edit & Fusion mutations!
            viewModel.switchPage(ResolvePage.COLOR)
            assertFalse("Color/Photo undo domain must be isolated from Edit & Fusion", viewModel.canUndo())

            viewModel.updateUi { it.copy(selectedTimelineClipIds = setOf(v1ClipId)) }
            val initialColorNodes = viewModel.uiState.value.activeProject.activeTimeline!!.clips
                .first { it.id == v1ClipId }.colorNodeGraph.nodes.size
            viewModel.appendColorNodeToActiveClip(ColorNodeType.SERIAL_CORRECTOR)
            assertEquals(
                initialColorNodes + 1,
                viewModel.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == v1ClipId }.colorNodeGraph.nodes.size
            )
            assertTrue(viewModel.canUndo())

            // Undo on COLOR: reverts ONLY Color node addition; Edit marker & Fusion Blur1 remain intact!
            viewModel.undo()
            assertEquals(
                initialColorNodes,
                viewModel.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == v1ClipId }.colorNodeGraph.nodes.size
            )
            assertEquals(
                initialFusionNodeCount + 1,
                viewModel.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == v1ClipId }.fusionComposition.nodes.size
            )
            assertTrue(viewModel.uiState.value.activeProject.activeTimeline!!.markers.any { it.frameId == 12L })

            // Redo on COLOR restores Color node; then createNewProject purges all 3 Undo stacks
            viewModel.redo()
            assertTrue(viewModel.canUndo())

            viewModel.createNewProject("Google Book Feature Film", tempRoot.absolutePath, ProjectDatabaseTab.LOCAL)
            for (page in ResolvePage.entries) {
                viewModel.switchPage(page)
                assertFalse("Undo must be purged on ${page.displayName} after project creation", viewModel.canUndo())
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun timelineFrameRateLockAndFreeEditionMasteringLimits_obeyProjectInvariants() {
        val tempRoot = Files.createTempDirectory("resolve21_fps_lock").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)

            // Newly created project has NO timelines yet -> timelineFrameRate is UNLOCKED
            viewModel.createNewProject("Documentary 29.97", tempRoot.absolutePath, ProjectDatabaseTab.LOCAL)
            assertFalse(viewModel.uiState.value.activeProject.settings.isTimelineFrameRateLocked)

            // Change project FPS to 29.97 while unlocked + test 8K clamping to Ultra HD 3840x2160
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set 29.97fps & 8K attempt") { proj ->
                proj.copy(
                    settings = proj.settings.copy(
                        timelineFrameRate = 29.97,
                        timelineResolutionWidth = 7680,
                        timelineResolutionHeight = 4320
                    )
                )
            }
            assertEquals(29.97, viewModel.uiState.value.activeProject.settings.timelineFrameRate, 0.001)
            assertEquals(3840, viewModel.uiState.value.activeProject.settings.timelineResolutionWidth)
            assertEquals(2160, viewModel.uiState.value.activeProject.settings.timelineResolutionHeight)

            // Add first timeline -> project FPS permanently LOCKS at 29.97!
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Create Timeline 1") { proj ->
                val tl1 = TimelineModel(id = "tl_main", name = "Timeline 1")
                proj.copy(timelines = listOf(tl1), activeTimelineId = tl1.id)
            }
            assertTrue(viewModel.uiState.value.activeProject.settings.isTimelineFrameRateLocked)

            // Attempt to change project timelineFrameRate to 50.0 after timeline creation -> rejected (stays 29.97)!
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Attempt illegal FPS mutation") { proj ->
                proj.copy(settings = proj.settings.copy(timelineFrameRate = 50.0))
            }
            assertEquals(29.97, viewModel.uiState.value.activeProject.settings.timelineFrameRate, 0.001)

            // Creating a secondary timeline with `useCustomSettings = true` DOES allow custom 59.94 fps
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Create Custom 59.94 Timeline") { proj ->
                val tlCustom = TimelineModel(
                    id = "tl_custom_60",
                    name = "Timeline HFR",
                    useCustomSettings = true,
                    customWidth = 1080,
                    customHeight = 1920,
                    customFps = 59.94
                )
                proj.copy(timelines = proj.timelines + tlCustom, activeTimelineId = tlCustom.id)
            }
            assertEquals(59.94, viewModel.uiState.value.activeProject.activeTimeline!!.customFps, 0.001)
            assertEquals(29.97, viewModel.uiState.value.activeProject.settings.timelineFrameRate, 0.001)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun singleActiveSubtitleTrack_andDisconnectedColorNodeDisablesClipGrade() {
        val tempRoot = Files.createTempDirectory("resolve21_subtitle_and_color").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)

            // 1. Single Active Subtitle Track Law: adding ST2 enables ST2 and disables ST1
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Add ST2") { proj ->
                val tl = proj.activeTimeline!!
                val withSt2 = TimelineEditEngine.addTrack(tl, TrackType.SUBTITLE)
                proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) withSt2 else it })
            }
            val tracksAfterAdd = viewModel.uiState.value.activeProject.activeTimeline!!.tracks
                .filter { it.type == TrackType.SUBTITLE }
            assertTrue(tracksAfterAdd.size >= 2)
            assertEquals("Exactly 1 subtitle track may be active at once", 1, tracksAfterAdd.count { it.isEnabled })

            // Toggling ST2 ON must automatically turn ST1 OFF (at most 1 subtitle track active!)
            val st2Id = tracksAfterAdd.last().id
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Enable ST2") { proj ->
                val tl = proj.activeTimeline!!
                val toggled = TimelineEditEngine.toggleTrackEnabled(tl, st2Id)
                proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) toggled else it })
            }
            val tracksAfterToggle = viewModel.uiState.value.activeProject.activeTimeline!!.tracks
                .filter { it.type == TrackType.SUBTITLE }
            assertEquals(1, tracksAfterToggle.count { it.isEnabled })
            assertTrue(tracksAfterToggle.first { it.id == st2Id }.isEnabled)

            // 2. Color Node Graph Connectivity & Disconnected Node Law
            val v1Clip = viewModel.uiState.value.activeProject.activeTimeline!!.clips
                .first { it.trackType == TrackType.VIDEO }
            viewModel.updateUi { it.copy(selectedTimelineClipIds = setOf(v1Clip.id)) }

            // Boost Master Gain strongly on Node 1 so active grade visibly alters output pixels
            viewModel.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Boost Node 1 Gain") { proj ->
                proj.copy(
                    timelines = proj.timelines.map { tl ->
                        tl.copy(
                            clips = tl.clips.map { c ->
                                if (c.id != v1Clip.id) c else {
                                    val boostedNodes = c.colorNodeGraph.nodes.mapIndexed { idx, n ->
                                        if (idx == 0) n.copy(gainY = 1.85f, contrast = 1.45f) else n
                                    }
                                    c.copy(
                                        colorNodeGraph = c.colorNodeGraph.copy(nodes = boostedNodes),
                                        fusionComposition = FusionComposition.defaultPassthrough()
                                    )
                                }
                            },
                            timelineNodeGraph = ColorNodeGraph() // isolate clip grade
                        )
                    }
                )
            }

            // Append Serial Node via Alt+S helper -> must stay connected ("source" -> node_01 -> node_02 -> "output")
            viewModel.appendColorNodeToActiveClip(ColorNodeType.SERIAL_CORRECTOR)
            val connectedProj = viewModel.uiState.value.activeProject
            val connectedTl = connectedProj.activeTimeline!!
            val connectedGraph = connectedTl.clips.first { it.id == v1Clip.id }.colorNodeGraph
            assertFalse("Alt+S appended node must be wired cleanly", connectedGraph.hasDisconnectedNode())

            val gradedFrame = viewModel.renderCompositeTimelineFrame(
                project = connectedProj,
                timeline = connectedTl,
                frameIndex = v1Clip.recordStartFrame,
                width = 64,
                height = 36,
                bypassGrades = false
            )
            val bypassedFrame = viewModel.renderCompositeTimelineFrame(
                project = connectedProj,
                timeline = connectedTl,
                frameIndex = v1Clip.recordStartFrame,
                width = 64,
                height = 36,
                bypassGrades = true
            )
            assertFalse("Connected grade must alter rendered frame pixels", gradedFrame.contentEquals(bypassedFrame))

            // Add an orphan/disconnected node -> disables the ENTIRE clip grade!
            viewModel.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Add Orphan Node") { proj ->
                proj.copy(
                    timelines = proj.timelines.map { tl ->
                        tl.copy(
                            clips = tl.clips.map { c ->
                                if (c.id != v1Clip.id) c else {
                                    val orphan = ColorNode(id = "orphan_99", nodeNumber = 99)
                                    c.copy(colorNodeGraph = c.colorNodeGraph.copy(nodes = c.colorNodeGraph.nodes + orphan))
                                }
                            }
                        )
                    }
                )
            }
            val orphanProj = viewModel.uiState.value.activeProject
            val orphanTl = orphanProj.activeTimeline!!
            val orphanGraph = orphanTl.clips.first { it.id == v1Clip.id }.colorNodeGraph
            assertTrue(orphanGraph.hasDisconnectedNode())

            val disabledGradeFrame = viewModel.renderCompositeTimelineFrame(
                project = orphanProj,
                timeline = orphanTl,
                frameIndex = v1Clip.recordStartFrame,
                width = 64,
                height = 36,
                bypassGrades = false
            )
            assertArrayEquals(
                "Any disconnected node in ColorNodeGraph must disable the entire clip grade",
                bypassedFrame,
                disabledGradeFrame
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun photoNode1Sync_drpPersistence_photoQuickExport_andDeliverRenderQueue_succeedEndToEnd() = runTest {
        val tempRoot = Files.createTempDirectory("resolve21_e2e_deliver").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            viewModel.bindStorageDirectory(tempRoot)

            // 1. Photo Tab <-> Color Node 1 1:1 Synchronization
            val rawPhoto = viewModel.uiState.value.activeProject.mediaPool
                .first { it.type == MediaItemType.RAW_PHOTO }
            viewModel.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Adjust Photo Primaries") { proj ->
                proj.copy(
                    mediaPool = proj.mediaPool.map { item ->
                        if (item.id != rawPhoto.id) item else {
                            val updatedVer = item.photoVersions.first().copy(
                                adjustments = item.photoVersions.first().adjustments.copy(
                                    contrast = 1.32f,
                                    saturation = 68f,
                                    temp = 450f
                                )
                            )
                            item.copy(photoVersions = listOf(updatedVer) + item.photoVersions.drop(1))
                        }
                    }
                )
            }
            val syncedStill = viewModel.uiState.value.activeProject.mediaPool.first { it.id == rawPhoto.id }
            val syncedNode1 = syncedStill.photoVersions.first().nodeGraph.nodes.first()
            assertEquals(1.32f, syncedNode1.contrast, 0.001f)
            assertEquals(68f, syncedNode1.saturation, 0.001f)
            assertEquals(450f, syncedNode1.temp, 0.001f)

            // 2. Save `.drp` project & verify round-trip reload in a fresh ViewModel instance
            viewModel.saveCurrentProject()
            assertFalse("Project should be marked unedited right after Ctrl+S save", viewModel.uiState.value.isEdited)
            val savedDrpFiles = viewModel.projectsDir.listFiles { f -> f.extension == "drp" }.orEmpty()
            assertTrue("Expected persisted .drp file on disk", savedDrpFiles.isNotEmpty())

            val reloadedVm = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            reloadedVm.bindStorageDirectory(tempRoot)
            val reloadedStill = reloadedVm.uiState.value.activeProject.mediaPool.first { it.id == rawPhoto.id }
            assertEquals(1.32f, reloadedStill.photoVersions.first().adjustments.contrast, 0.001f)

            // 3. Run Photo Page Quick Export (scaled fast preview dimensions for test speed)
            viewModel.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Configure Photo Export") { proj ->
                proj.copy(
                    photoDeliverSettings = proj.photoDeliverSettings.copy(
                        format = PhotoExportFormatType.PNG,
                        exportEntireAlbum = false,
                        scaleMode = PhotoExportScaleMode.LONG_SIDE,
                        scaleLongSide = 160,
                        targetDirectory = viewModel.exportsDir.absolutePath
                    )
                )
            }
            viewModel.updateUi { it.copy(selectedMediaPoolItemIds = setOf(rawPhoto.id)) }
            val exportedPhotos = viewModel.runPhotoQuickExportSuspend()
            assertEquals(1, exportedPhotos.size)
            assertTrue(exportedPhotos.first().exists() && exportedPhotos.first().length() > 64L)

            // 4. Run Deliver Render Queue (FCPXML + WAV Audio Master) -> RenderJobState.COMPLETED
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Queue FCPXML & WAV Jobs") { proj ->
                val tl = proj.activeTimeline!!
                val xmlJob = RenderQueueJob(
                    id = "job_fcpxml_1",
                    jobNumber = 1,
                    projectName = proj.name,
                    timelineName = tl.name,
                    settings = proj.deliverSettings.copy(
                        preset = DeliverPresetType.FINAL_CUT_PRO_XML,
                        format = "FCPXML",
                        targetDirectory = viewModel.exportsDir.absolutePath
                    ),
                    outputFilePath = tempRoot.resolve("exports/Timeline_1.fcpxml").absolutePath,
                    state = RenderJobState.READY
                )
                val wavJob = RenderQueueJob(
                    id = "job_wav_2",
                    jobNumber = 2,
                    projectName = proj.name,
                    timelineName = tl.name,
                    settings = proj.deliverSettings.copy(
                        preset = DeliverPresetType.AUDIO_ONLY,
                        format = "WAV",
                        exportVideo = false,
                        exportAudio = true,
                        targetDirectory = viewModel.exportsDir.absolutePath
                    ),
                    outputFilePath = tempRoot.resolve("exports/Timeline_1_Master.wav").absolutePath,
                    state = RenderJobState.READY
                )
                proj.copy(renderQueue = listOf(xmlJob, wavJob))
            }

            val renderedOutputs = viewModel.runDeliverRenderAllSuspend()
            assertEquals(2, renderedOutputs.size)
            renderedOutputs.forEach { out ->
                assertTrue("Rendered output ${out.name} must exist and be non-empty", out.exists() && out.length() > 44L)
            }
            val finalQueue = viewModel.uiState.value.activeProject.renderQueue
            assertTrue(finalQueue.all { it.state == RenderJobState.COMPLETED && it.progressPercent == 100 })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun emptyTimeline_colorGradingMutations_updateTimelineNodeGraph() {
        val tempRoot = Files.createTempDirectory("resolve_empty_tl_color_test").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            // Fresh blank project with zero clips on Timeline 1
            viewModel.createNewProject("Empty Timeline Color Project", tempRoot.absolutePath)
            assertTrue(viewModel.uiState.value.activeProject.activeTimeline?.clips.isNullOrEmpty())

            // Adding serial nodes, printer light grading & saving Color Memory on an empty timeline must update timelineNodeGraph
            viewModel.appendColorNodeToActiveClip(ColorNodeType.SERIAL_CORRECTOR)
            viewModel.triggerPrinterLightHotkey("Red", 1f)
            val graphAfterAdd = viewModel.uiState.value.activeProject.activeTimeline!!.timelineNodeGraph
            assertEquals("Expected 2 nodes on timelineNodeGraph when no clips exist", 2, graphAfterAdd.nodes.size)
            val node2 = graphAfterAdd.nodes.first { it.id == graphAfterAdd.selectedNodeId }
            assertTrue("Expected Red offset > 25.00 after Printer Light +Red", node2.offsetR > 25.001f)

            viewModel.saveColorMemory("A")
            assertTrue(viewModel.uiState.value.activeProject.colorMemories.containsKey("A"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
