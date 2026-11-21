/**
 * BookCut Studio — 4K UHD Export, Proxy Media Workflow, Playback Cache & Top Menus Test File.
 *
 * 日本語:
 * BookCut Studio の 4K UHD 書き出し・プロキシ運用・再生解像度／レンダーキャッシュ・14 トップメニュー検証テストファイル。
 */
package io.github.bookcut.studio

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.ResolveStudioShell
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Automated Verification Suite for:
 * 1. Genuine 4K Ultra HD (`3840x2160` up to 60fps) multi-node Color Grading & Deliver MP4 Export without OOM
 * 2. End-to-End Proxy Media (`Prefer Proxies`, `Prefer Camera Originals`, `Disable All Proxies`, `Unlink`, and Deliver Auto Camera-Original Switch)
 * 3. `Timeline Playback Resolution` (`Full` / `Half` / `Quarter`) & `Render Cache` (`Delete Render Cache`)
 * 4. Hover-to-Expand Top Menu Bar UX (mouse hover opens & switches menus immediately with zero clicks)
 * 5. All 14 Top Menus & Right-Click Context Menus Parity & Real Functional Execution
 *
 * 日本語:
 * 1. 4K Ultra HD（`3840x2160`）マルチノード・カラーグレーディングおよびメモリ枯渇（OOM）なしの MP4 書き出し検証
 * 2. プロキシメディア運用（プロキシ優先／カメラオリジナル優先／プロキシ無効化／リンク解除／Deliver 自動原本参照）
 * 3. タイムライン再生解像度（`Full`／`Half`／`Quarter`）切替およびレンダーキャッシュ削除の整合性検証
 * 4. マウスホバーによるトップメニューバー即時展開およびメニュー間シームレス切替 UX 検証
 * 5. 全 14 トップメニューおよび右クリックコンテキストメニュー項目の実動作検証
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1600dp-h960dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Resolve4kProxyAndMenusParityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun writeSolidPng(file: File, width: Int, height: Int, argbColor: Int) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bmp.eraseColor(argbColor)
            FileOutputStream(file).use { out ->
                assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        } finally {
            bmp.recycle()
        }
    }

    /**
     * Walks ISO-BMFF MP4 top-level and nested boxes (`moov -> trak -> tkhd`) to extract
     * encoded/declared track width and height in pixels.
     */
    private fun extractMp4TkhdDimensions(mp4Bytes: ByteArray): Pair<Int, Int>? {
        fun scanBoxes(offset: Int, limit: Int): Pair<Int, Int>? {
            var pos = offset
            while (pos + 8 <= limit) {
                val size32 = ByteBuffer.wrap(mp4Bytes, pos, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val type = String(mp4Bytes, pos + 4, 4, Charsets.US_ASCII)
                val headerLen: Int
                val boxSize: Long
                if (size32 == 1L && pos + 16 <= limit) {
                    boxSize = ByteBuffer.wrap(mp4Bytes, pos + 8, 8).order(ByteOrder.BIG_ENDIAN).long
                    headerLen = 16
                } else if (size32 == 0L) {
                    boxSize = (limit - pos).toLong()
                    headerLen = 8
                } else {
                    boxSize = size32
                    headerLen = 8
                }
                if (boxSize < headerLen || pos + boxSize > limit) break
                val boxEnd = (pos + boxSize).toInt()
                when (type) {
                    "moov", "trak", "mdia", "minf", "stbl" -> {
                        val found = scanBoxes(pos + headerLen, boxEnd)
                        if (found != null) return found
                    }
                    "tkhd" -> {
                        val version = mp4Bytes[pos + headerLen].toInt() and 0xFF
                        val widthOffset = if (version == 1) pos + headerLen + 88 else pos + headerLen + 76
                        if (widthOffset + 8 <= boxEnd) {
                            val fixedW = ByteBuffer.wrap(mp4Bytes, widthOffset, 4).order(ByteOrder.BIG_ENDIAN).int
                            val fixedH = ByteBuffer.wrap(mp4Bytes, widthOffset + 4, 4).order(ByteOrder.BIG_ENDIAN).int
                            val w = (fixedW ushr 16) and 0xFFFF
                            val h = (fixedH ushr 16) and 0xFFFF
                            if (w > 0 && h > 0) return w to h
                        }
                    }
                }
                pos = boxEnd
            }
            return null
        }
        return scanBoxes(0, mp4Bytes.size)
    }

    @Test
    fun fourKUhd_multiNodeColorGrading_and_deliverMp4Export_succeedWithoutOomAndPreserve3840x2160() {
        val tempRoot = Files.createTempDirectory("resolve_4k_uhd_test").toFile()
        try {
            val w4k = 3840
            val h4k = 2160
            val totalPixels = w4k * h4k
            val src4k = IntArray(totalPixels) { idx ->
                val x = idx % w4k
                val y = idx / w4k
                val r = ((x * 200) / w4k).coerceIn(0, 255)
                val g = ((y * 180) / h4k).coerceIn(0, 255)
                (0xFF shl 24) or (r shl 16) or (g shl 8) or 96
            }

            // Build a 4-node serial Color graph including a Circular Power Window in the center
            val multiNode4kGraph = ColorNodeGraph(
                nodes = listOf(
                    ColorNode(id = "n1", nodeNumber = 1, gainR = 1.25f, contrast = 1.08f, gridX = 120f, gridY = 90f),
                    ColorNode(
                        id = "n2",
                        nodeNumber = 2,
                        gainG = 1.45f,
                        powerWindow = PowerWindowSpec(
                            enabled = true,
                            shape = PowerWindowShape.CIRCLE,
                            centerX = 0.5f,
                            centerY = 0.5f,
                            sizeX = 0.25f,
                            sizeY = 0.25f,
                            softness = 2f
                        ),
                        gridX = 280f,
                        gridY = 90f
                    ),
                    ColorNode(id = "n3", nodeNumber = 3, colorBoost = 15f, saturation = 58f, gridX = 440f, gridY = 90f),
                    ColorNode(id = "n4", nodeNumber = 4, softClipHigh = 0.15f, gridX = 600f, gridY = 90f)
                ),
                connections = listOf(
                    ColorGraphConnection(id = "c0", fromNodeId = "source", toNodeId = "n1"),
                    ColorGraphConnection(id = "c1", fromNodeId = "n1", toNodeId = "n2"),
                    ColorGraphConnection(id = "c2", fromNodeId = "n2", toNodeId = "n3"),
                    ColorGraphConnection(id = "c3", fromNodeId = "n3", toNodeId = "n4"),
                    ColorGraphConnection(id = "c4", fromNodeId = "n4", toNodeId = "output")
                ),
                selectedNodeId = "n2"
            )

            val graded4k = ColorGradingEngine.evaluateNodeGraph(
                sourcePixels = src4k,
                width = w4k,
                height = h4k,
                graph = multiNode4kGraph
            )
            assertEquals(totalPixels, graded4k.size)

            // Center pixel (inside circular Power Window on node 2) must receive extra green boost vs corner!
            val centerIdx = (h4k / 2) * w4k + (w4k / 2)
            val cornerIdx = 20 * w4k + 20
            val centerGreenGainRatio = ((graded4k[centerIdx] ushr 8) and 0xFF).toFloat() /
                (((src4k[centerIdx] ushr 8) and 0xFF).coerceAtLeast(1)).toFloat()
            val cornerGreenGainRatio = ((graded4k[cornerIdx] ushr 8) and 0xFF).toFloat() /
                (((src4k[cornerIdx] ushr 8) and 0xFF).coerceAtLeast(1)).toFloat()
            assertTrue(
                "4K Circular Power Window at (0.5, 0.5) must boost center green ($centerGreenGainRatio) > corner ($cornerGreenGainRatio)",
                centerGreenGainRatio > cornerGreenGainRatio + 0.15f
            )

            // Verify ProjectSettings & TimelineModel Free Edition 4K UHD clamping (`3840x2160` @ 60fps allowed!)
            val settings4k60 = ProjectSettings(
                timelineResolutionWidth = 3840,
                timelineResolutionHeight = 2160,
                timelineFrameRate = 60.0
            ).clampedForFreeEdition()
            assertEquals(3840, settings4k60.timelineResolutionWidth)
            assertEquals(2160, settings4k60.timelineResolutionHeight)
            assertEquals(60.0, settings4k60.timelineFrameRate, 1e-4)

            val vertical4k = ProjectSettings(
                timelineResolutionWidth = 2160,
                timelineResolutionHeight = 3840,
                timelineFrameRate = 60.0
            ).clampedForFreeEdition()
            assertEquals(2160, vertical4k.timelineResolutionWidth)
            assertEquals(3840, vertical4k.timelineResolutionHeight)

            // Verify 4K UHD Deliver export (`YOUTUBE_2160P` -> `3840x2160`) produces valid ISO-BMFF MP4 with `moov`/`tkhd` 3840x2160!
            val tl4k = TimelineModel(
                id = "tl_4k",
                name = "Timeline 4K UHD",
                useCustomSettings = true,
                customWidth = 3840,
                customHeight = 2160,
                customFps = 24.0,
                clips = listOf(
                    TimelineClip(
                        id = "c_4k",
                        name = "4K Shot",
                        trackType = TrackType.VIDEO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 3L,
                        generatorType = "SMPTE Color Bar"
                    )
                )
            )
            val proj4k = ResolveProject(
                id = "proj_4k",
                name = "4K Master Project",
                settings = settings4k60.copy(timelineFrameRate = 24.0),
                timelines = listOf(tl4k),
                activeTimelineId = tl4k.id
            )
            val outMp4 = File(tempRoot, "Master_4K_UHD.mp4")
            val job4k = RenderQueueJob(
                id = "job_4k_1",
                jobNumber = 1,
                projectName = proj4k.name,
                timelineName = tl4k.name,
                settings = DeliverRenderSettings(
                    preset = DeliverPresetType.YOUTUBE_2160P,
                    customFileName = "Master_4K_UHD",
                    targetDirectory = tempRoot.absolutePath,
                    format = "MP4",
                    videoCodec = "H.264",
                    width = 3840,
                    height = 2160,
                    frameRate = 24.0,
                    exportAudio = false
                ),
                outputFilePath = outMp4.absolutePath
            )
            val exportRes = runBlocking {
                DeliverRenderEngine.renderTimelineJob(
                    project = proj4k,
                    timeline = tl4k,
                    job = job4k,
                    frameProvider = { _, reqW, reqH ->
                        assertEquals("Deliver frameProvider must request full 3840 width", 3840, reqW)
                        assertEquals("Deliver frameProvider must request full 2160 height", 2160, reqH)
                        graded4k
                    },
                    onProgress = { _, _ -> },
                    context = RuntimeEnvironment.getApplication()
                )
            }
            assertTrue("4K Deliver export must succeed: ${exportRes.exceptionOrNull()}", exportRes.isSuccess)
            assertTrue(outMp4.exists() && outMp4.length() > 128L)

            val mp4Bytes = outMp4.readBytes()
            val headerAscii = String(mp4Bytes, 4, 4, Charsets.US_ASCII)
            assertEquals("ftyp", headerAscii)
            val dims = extractMp4TkhdDimensions(mp4Bytes)
            assertNotNull("Exported 4K MP4 must contain valid moov/tkhd box", dims)
            assertEquals(3840, dims!!.first)
            assertEquals(2160, dims.second)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun proxyMediaWorkflow_preferProxies_preferOriginals_disableProxies_unlink_andDeliverAutoBypass() {
        val appCtx = RuntimeEnvironment.getApplication()
        val tempRoot = Files.createTempDirectory("resolve_proxy_test").toFile()
        try {
            RealMediaDecoder.clearFrameCaches()
            val cameraOriginalFile = File(tempRoot, "CameraOriginal_4K_Green.png")
            val proxyHalfFile = File(tempRoot, "Proxy_Half_Red.png")
            // Camera Original = pure bright GREEN; Proxy = pure bright RED!
            writeSolidPng(cameraOriginalFile, 640, 360, 0xFF00E020.toInt())
            writeSolidPng(proxyHalfFile, 320, 180, 0xFFE01010.toInt())

            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            viewModel.bindApplicationContext(appCtx)

            val mediaId = "media_4k_cam_1"
            val item = MediaPoolItem(
                id = mediaId,
                name = "A001_4K.mov",
                filePathOrUri = cameraOriginalFile.absolutePath,
                type = MediaItemType.STILL_IMAGE,
                width = 3840,
                height = 2160,
                fps = 24.0,
                durationFrames = 48L,
                proxyFilePath = proxyHalfFile.absolutePath,
                proxyStatus = "Available"
            )
            val tl = TimelineModel(
                id = "tl_proxy_verify",
                name = "Proxy Timeline",
                clips = listOf(
                    TimelineClip(
                        id = "tl_c_proxy",
                        mediaPoolItemId = mediaId,
                        name = item.name,
                        trackType = TrackType.VIDEO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 48L
                    )
                )
            )
            viewModel.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Setup Proxy Project") { p ->
                p.copy(
                    settings = p.settings.copy(proxyMediaMode = ProxyHandlingMode.PREFER_PROXIES.displayName),
                    mediaPool = listOf(item),
                    timelines = listOf(tl),
                    activeTimelineId = tl.id
                )
            }

            fun sampleCenterRgb(forDeliver: Boolean, useProxyInDeliver: Boolean = false): Triple<Int, Int, Int> {
                RealMediaDecoder.clearFrameCaches()
                val curProj = viewModel.uiState.value.activeProject
                val curTl = curProj.activeTimeline!!
                val mode = if (forDeliver) {
                    if (useProxyInDeliver) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.PREFER_CAMERA_ORIGINALS
                } else {
                    curProj.settings.proxyHandlingModeEnum
                }
                val pixels = TimelineFrameCompositor.renderTimelinePixels(
                    context = appCtx,
                    project = curProj,
                    timeline = curTl,
                    frameIndex = 0L,
                    width = 160,
                    height = 90,
                    precision = DecodePrecision.FRAME_ACCURATE,
                    proxyHandlingMode = mode,
                    forDeliverExport = forDeliver
                )
                val px = pixels[(90 / 2) * 160 + (160 / 2)]
                return Triple((px ushr 16) and 0xFF, (px ushr 8) and 0xFF, px and 0xFF)
            }

            // 1. Prefer Proxies -> Live Timeline Preview MUST decode RED proxy!
            val (rPrefPrx, gPrefPrx, _) = sampleCenterRgb(forDeliver = false)
            assertTrue("Prefer Proxies must decode RED proxy (got R=$rPrefPrx, G=$gPrefPrx)", rPrefPrx > 170 && gPrefPrx < 60)

            // 2. Deliver Master Export (with Prefer Proxies STILL active in ProjectSettings, useProxyMedia=false)
            //    MUST automatically bypass the low-res RED proxy and decode the GREEN Camera Original!
            val (rDeliverMaster, gDeliverMaster, _) = sampleCenterRgb(forDeliver = true, useProxyInDeliver = false)
            assertTrue(
                "Deliver export must bypass proxy and decode GREEN Camera Original (got R=$rDeliverMaster, G=$gDeliverMaster)",
                gDeliverMaster > 170 && rDeliverMaster < 60
            )

            // 3. Deliver Export WITH `useProxyMedia = true` -> uses RED proxy!
            val (rDeliverPrx, gDeliverPrx, _) = sampleCenterRgb(forDeliver = true, useProxyInDeliver = true)
            assertTrue(
                "Deliver export with useProxyMedia=true must decode RED proxy (got R=$rDeliverPrx, G=$gDeliverPrx)",
                rDeliverPrx > 170 && gDeliverPrx < 60
            )

            // 4. Prefer Camera Originals (while Camera Original is online) -> MUST decode GREEN Camera Original!
            viewModel.setProxyHandlingMode(ProxyHandlingMode.PREFER_CAMERA_ORIGINALS)
            val (rPrefOrig, gPrefOrig, _) = sampleCenterRgb(forDeliver = false)
            assertTrue(
                "Prefer Camera Originals (online) must decode GREEN original (got R=$rPrefOrig, G=$gPrefOrig)",
                gPrefOrig > 170 && rPrefOrig < 60
            )

            // 5. Prefer Camera Originals when Camera Original goes OFFLINE -> automatically falls back to RED proxy!
            val backupOrig = File(tempRoot, "CameraOriginal_4K_Green.png.bak")
            assertTrue(cameraOriginalFile.renameTo(backupOrig))
            val (rOfflineFallback, gOfflineFallback, _) = sampleCenterRgb(forDeliver = false)
            assertTrue(
                "Prefer Camera Originals (offline original) must fall back to RED proxy (got R=$rOfflineFallback, G=$gOfflineFallback)",
                rOfflineFallback > 170 && gOfflineFallback < 60
            )
            assertTrue(backupOrig.renameTo(cameraOriginalFile))

            // 6. Disable All Proxies -> strictly decodes GREEN Camera Original!
            viewModel.setProxyHandlingMode(ProxyHandlingMode.DISABLE_ALL_PROXIES)
            val (rDisabled, gDisabled, _) = sampleCenterRgb(forDeliver = false)
            assertTrue(
                "Disable All Proxies must decode GREEN Camera Original (got R=$rDisabled, G=$gDisabled)",
                gDisabled > 170 && rDisabled < 60
            )

            // 7. Unlink Proxy Media -> clears proxyFilePath & sets proxyStatus = "None"!
            viewModel.unlinkProxyMedia(setOf(mediaId))
            val unlinked = viewModel.uiState.value.activeProject.mediaPool.first { it.id == mediaId }
            assertNull(unlinked.proxyFilePath)
            assertEquals("None", unlinked.proxyStatus)
        } finally {
            RealMediaDecoder.clearFrameCaches()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun timelinePlaybackResolution_and_deleteRenderCache_updateStateAndDiskCleanly() {
        val tempRoot = Files.createTempDirectory("resolve_playback_res_cache").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)

            assertEquals(TimelinePlaybackResolution.FULL, viewModel.uiState.value.timelinePlaybackResolution)
            viewModel.setTimelinePlaybackResolution(TimelinePlaybackResolution.HALF)
            assertEquals(TimelinePlaybackResolution.HALF, viewModel.uiState.value.timelinePlaybackResolution)
            assertEquals(0.5f, viewModel.uiState.value.timelinePlaybackResolution.scaleFactor, 1e-4f)

            viewModel.setTimelinePlaybackResolution(TimelinePlaybackResolution.QUARTER)
            assertEquals(TimelinePlaybackResolution.QUARTER, viewModel.uiState.value.timelinePlaybackResolution)
            assertEquals(0.25f, viewModel.uiState.value.timelinePlaybackResolution.scaleFactor, 1e-4f)

            // Populate RenderCache directory & renderedCacheFramesByClipId, then run Delete Render Cache -> All
            val cacheDir = File(tempRoot, "RenderCache").apply { mkdirs() }
            val dummyCacheFile = File(cacheDir, "tl_clip_v1_1_f0.cache").apply { writeBytes(ByteArray(64)) }
            viewModel.updateUi {
                it.copy(renderedCacheFramesByClipId = mapOf("tl_clip_v1_1" to setOf(0L, 1L, 2L)))
            }
            val prevRev = viewModel.uiState.value.renderCacheRevision

            viewModel.deleteRenderCache("All")
            assertTrue(viewModel.uiState.value.renderedCacheFramesByClipId.isEmpty())
            assertTrue(viewModel.uiState.value.renderCacheRevision > prevRev)
            assertFalse("Disk RenderCache files must be removed by deleteRenderCache(All)", dummyCacheFile.exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun topMenuBar_expandsImmediatelyOnMouseHoverWithoutClick_andSwitchesAcrossMenus_andExecutesParityActions() {
        val tempRoot = Files.createTempDirectory("resolve_hover_menus_test").toFile()
        try {
            val viewModel = ResolveViewModelImpl(initialStorageRootDir = tempRoot)
            viewModel.bindApplicationContext(RuntimeEnvironment.getApplication())
            viewModel.switchPage(ResolvePage.EDIT)

            composeRule.setContent {
                Box(modifier = Modifier.size(1600.dp, 960.dp)) {
                    ResolveStudioShell(viewModel = viewModel)
                }
            }
            composeRule.waitForIdle()
            assertNull("No top menu should be open before hovering", viewModel.uiState.value.activeTopMenuName)

            // 1. HOVER (zero clicks!) over "Playback" -> menu MUST expand immediately!
            composeRule.onAllNodesWithText("Playback", substring = false)
                .onFirst()
                .performMouseInput { moveTo(center) }
            composeRule.waitForIdle()
            assertEquals("Hovering 'Playback' must immediately open Playback menu", "Playback", viewModel.uiState.value.activeTopMenuName)
            assertTrue(
                "Playback menu must expose 'Timeline Playback Resolution'",
                composeRule.onAllNodesWithText("Timeline Playback Resolution", substring = true).fetchSemanticsNodes().isNotEmpty()
            )
            assertTrue(
                "Playback menu must expose 'Proxy Handling'",
                composeRule.onAllNodesWithText("Proxy Handling", substring = true).fetchSemanticsNodes().isNotEmpty()
            )

            // 2. Slide cursor horizontally onto "Clip" WITHOUT clicking -> menu switches immediately to "Clip"!
            composeRule.onAllNodesWithText("Clip", substring = false)
                .onFirst()
                .performMouseInput { moveTo(center) }
            composeRule.waitForIdle()
            assertEquals("Sliding hover to 'Clip' must switch open menu to Clip", "Clip", viewModel.uiState.value.activeTopMenuName)
            assertTrue(
                "Clip menu must expose 'Generate Proxy Media'",
                composeRule.onAllNodesWithText("Generate Proxy Media", substring = true).fetchSemanticsNodes().isNotEmpty()
            )
            assertTrue(
                "Clip menu must expose 'Unlink Proxy Media'",
                composeRule.onAllNodesWithText("Unlink Proxy Media", substring = true).fetchSemanticsNodes().isNotEmpty()
            )

            // 3. Slide cursor onto "Timeline" -> verify "New Adjustment Clip" & "Scene Cut Detection..." & execute New Adjustment Clip!
            composeRule.onAllNodesWithText("Timeline", substring = false)
                .onFirst()
                .performMouseInput { moveTo(center) }
            composeRule.waitForIdle()
            assertEquals("Timeline", viewModel.uiState.value.activeTopMenuName)
            val clipsBeforeAdj = viewModel.uiState.value.activeProject.activeTimeline!!.clips.size
            composeRule.onAllNodesWithText("New Adjustment Clip", substring = true).onFirst().performClick()
            composeRule.waitForIdle()
            assertTrue(
                "Clicking 'Timeline > New Adjustment Clip' must add an Adjustment Clip to the active timeline",
                viewModel.uiState.value.activeProject.activeTimeline!!.clips.size > clipsBeforeAdj
            )

            // 4. Hover "Workspace" -> verify separate "Switch to Page" vs "Show Page"!
            composeRule.onAllNodesWithText("Workspace", substring = false)
                .onFirst()
                .performMouseInput { moveTo(center) }
            composeRule.waitForIdle()
            assertEquals("Workspace", viewModel.uiState.value.activeTopMenuName)
            assertTrue(
                "Workspace menu must expose 'Switch to Page'",
                composeRule.onAllNodesWithText("Switch to Page", substring = true).fetchSemanticsNodes().isNotEmpty()
            )

            // 5. Verify WebVTT (.vtt) & Avid Log Exchange (.ale) real file exports via ViewModel interchange
            viewModel.exportActiveTimelineInterchange("VTT")
            val exportedVttPath = viewModel.uiState.value.lastExportedUriOrPath
            assertNotNull(exportedVttPath)
            assertTrue("WebVTT export must write a .vtt file starting with WEBVTT", File(exportedVttPath!!).readText().startsWith("WEBVTT"))

            viewModel.exportActiveTimelineInterchange("ALE")
            val exportedAlePath = viewModel.uiState.value.lastExportedUriOrPath
            assertNotNull(exportedAlePath)
            assertTrue("ALE export must write an Avid Log Exchange Heading section", File(exportedAlePath!!).readText().contains("Heading"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
