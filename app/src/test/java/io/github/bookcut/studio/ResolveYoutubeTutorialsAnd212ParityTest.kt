/**
 * BookCut Studio — AI Editing, MCP Server, Japanese Telop Shading, MP4 Chapters & OGraf/Lottie Test File.
 *
 * 日本語:
 * BookCut Studio の AI 編集・MCP サーバー・日本語 UI／テロップ装飾・MP4 チャプター・モーショングラフィックス検証テストファイル。
 */
package io.github.bookcut.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.bookcut.studio.core.i18n.ResolveI18n
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.DrfxPackageEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.mcp.ResolveMcpServer
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import io.github.bookcut.studio.ui.ResolveStudioShell
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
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
 * Comprehensive End-to-End Verification Suite for AI, Localization, Chapters, & Motion Graphics Workflows:
 * 1. AI Editing, Embedded Localhost MCP Server (`POST /mcp`),
 *    `ResolveScriptingEngine` (`Py3`/`Lua`), `Ripple Delete Silence...`, & `Create Subtitles from Audio...`
 * 2. Live `日本語` UI Localization, `Inspector Presets` (multi-clip + persistence),
 *    `Text+` 5-Pass Multi-Element Shading (`座布団` + `二重縁取り` + shadow-behind-stroke),
 *    `Dynamic Zoom` default & `Swap`, `Ctrl+D` Clip Duration, `Alt+Up` Track Move, Power Bins Telop reuse,
 *    and Sidechain Audio Ducking recovery during Voice silence
 * 3. Deliver `Chapters from Markers` (`マーカーからチャプターを作成`): ISO-BMFF `moov > udta > chpl` UTF-8
 *    MP4 chapter atom injection + YouTube `MM:SS` timestamp `.chapters.txt` generation
 * 4. Motion Graphics (EBU `OGraf`, `Lottie`,
 *    `.drfx` Package Manager, VFX `Macro` & duration-adaptive `Anim Curves` Modifier)
 *
 * 日本語:
 * AI 編集・日本語ローカライズ・チャプター出力・モーショングラフィックスの総合検証テストスイート：
 * 1. ローカルホスト MCP サーバー（`POST /mcp`）、スクリプトエンジン（`Py3`/`Lua`）、無音リップル削除、音声からの自動字幕生成
 * 2. ライブ `日本語` UI 切替、インスペクタプリセット、`Text+` 5 パス多重装飾（座布団＋二重縁取り＋ドロップシャドウ）、
 *    ダイナミックズーム、Power Bins テロップ再利用、音声無音区間のサイドチェインダッキング復帰
 * 3. Deliver「マーカーからチャプターを作成」（MP4 `chpl` チャプターアトム埋め込み＋YouTube 用 `.chapters.txt` 生成）
 * 4. モーショングラフィックス（EBU `OGraf`、`Lottie`、`.drfx` パッケージ管理、VFX マクロ、`Anim Curves` モディファイア）
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1600dp-h960dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResolveYoutubeTutorialsAnd212ParityTest {

    @get:Rule
    val composeRule = createComposeRule()

    /**
     * Writes a valid 48 kHz 16-bit stereo RIFF/WAVE file with explicit loud speech spans and silent gaps.
     */
    private fun writeSegmentedSpeechWav(
        outFile: File,
        durationSeconds: Double,
        fps: Double,
        loudFrameRanges: List<Pair<Long, Long>>,
        sampleRate: Int = 48000
    ) {
        val totalSamples = (durationSeconds * sampleRate).toInt().coerceAtLeast(1024)
        val dataBytes = totalSamples * 4 // 16-bit stereo = 4 bytes/frame
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(2) // Stereo
            putInt(sampleRate)
            putInt(sampleRate * 4)
            putShort(4)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()

        val pcm = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in 0 until totalSamples) {
            val tlFrame = ((s.toDouble() / sampleRate.toDouble()) * fps).toLong()
            val isLoud = loudFrameRanges.any { (startF, endF) -> tlFrame in startF until endF }
            val amp = if (isLoud) {
                (sin(2.0 * PI * 440.0 * s / sampleRate) * 14000.0).toInt().toShort()
            } else {
                0.toShort()
            }
            pcm.putShort(amp)
            pcm.putShort(amp)
        }
        RandomAccessFile(outFile, "rw").use { raf ->
            raf.setLength(0L)
            raf.write(header)
            raf.write(pcm.array())
        }
    }

    @Test
    fun test1_aiEditing_mcpServer_scriptingEngine_silenceCut_and_autoSubtitles() {
        val ctx = RuntimeEnvironment.getApplication()
        val tempDir = Files.createTempDirectory("resolve_ai_mcp_test").toFile()
        try {
            val vm = ResolveViewModelImpl(storageRootDir = tempDir)

            // 1. Embedded Localhost MCP Server JSON-RPC 2.0 round-trip (Claude / Antigravity / Codex protocol)
            val mcp = ResolveMcpServer(controller = vm, context = ctx)
            val started = mcp.start(mode = "Local", preferredPort = 19440)
            assertTrue("MCP Server must bind localhost cleanly", started)
            assertTrue(mcp.isRunning)
            try {
                val url = URL(mcp.endpointUrl)
                fun postJsonRpc(payload: String): String {
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        connectTimeout = 3000
                        readTimeout = 3000
                    }
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    return conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
                }

                val initResp = postJsonRpc(
                    """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}"""
                )
                assertTrue("MCP initialize must return protocolVersion & serverInfo", initResp.contains("bookcut-studio"))

                val toolsResp = postJsonRpc("""{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""")
                assertTrue("MCP tools/list must expose ripple_delete_silence", toolsResp.contains("ripple_delete_silence"))
                assertTrue("MCP tools/list must expose execute_python", toolsResp.contains("execute_python"))

                val callResp = postJsonRpc(
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_project_info","arguments":{}}}"""
                )
                assertTrue("MCP get_project_info must return active project name", callResp.contains(vm.uiState.value.activeProject.name))
            } finally {
                mcp.stop()
            }

            // 2. ResolveScriptingEngine (Python 3 + AI Copilot workflows)
            val pyOut = ResolveScriptingEngine.executeScript(
                language = "Py3",
                code = """
                    resolve.GetVersionString()
                    resolve.GetExtrasPackages()
                """.trimIndent(),
                controller = vm,
                context = ctx
            )
            assertTrue("Py3 GetVersionString must report 1.0.0", pyOut.contains("1.0.0"))
            assertTrue("Py3 GetExtrasPackages must include AI IntelliSearch", pyOut.contains("AI IntelliSearch"))

            // 3. Real PCM `Clip > Audio Operations > Ripple Delete Silence...`
            // 6-second WAV @ 24fps (144 frames): speech at [0..24) and [72..108), silence at [24..72) (48f) and [108..144) (36f)
            val speechWav = File(tempDir, "interview_take.wav")
            writeSegmentedSpeechWav(
                outFile = speechWav,
                durationSeconds = 6.0,
                fps = 24.0,
                loudFrameRanges = listOf(0L to 24L, 72L to 108L)
            )
            val mediaItem = MediaPoolItem(
                id = "m_speech",
                name = "interview_take.wav",
                filePathOrUri = speechWav.absolutePath,
                type = MediaItemType.VIDEO,
                durationFrames = 144L,
                fps = 24.0,
                audioChannels = 2,
                audioSampleRate = 48000
            )
            val tlBefore = TimelineModel(
                id = "tl_silence",
                name = "Silence Cut Test",
                tracks = listOf(
                    TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1"),
                    TimelineTrack("a1", TrackType.AUDIO, 1, "Audio 1")
                ),
                clips = listOf(
                    TimelineClip(
                        id = "v_int",
                        mediaPoolItemId = mediaItem.id,
                        name = "Interview V",
                        trackType = TrackType.VIDEO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 144L,
                        linkedClipId = "a_int"
                    ),
                    TimelineClip(
                        id = "a_int",
                        mediaPoolItemId = mediaItem.id,
                        name = "Interview A",
                        trackType = TrackType.AUDIO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = 144L,
                        linkedClipId = "v_int"
                    )
                )
            )
            val projWithSpeech = vm.uiState.value.activeProject.copy(
                mediaPool = vm.uiState.value.activeProject.mediaPool + mediaItem,
                timelines = listOf(tlBefore),
                activeTimelineId = tlBefore.id
            )
            val (tlAfterSilence, strippedCount) = AudioSilenceAndTranscriptEngine.applyRippleDeleteSilence(
                context = ctx,
                project = projWithSpeech,
                timeline = tlBefore,
                targetClipIds = setOf("a_int"),
                options = RemoveSilenceOptions(
                    thresholdDb = -25.0f,
                    preHeadFrames = 2,
                    postTailFrames = 2,
                    minimumToStripFrames = 20,
                    crossFadeAudio = true
                )
            )
            assertTrue("Must strip at least 2 silent gaps", strippedCount >= 2)
            val totalKeptAudioFrames = tlAfterSilence.clips
                .filter { it.trackType == TrackType.AUDIO }
                .sumOf { it.durationFrames }
            assertTrue(
                "Total timeline audio duration after stripping silence ($totalKeptAudioFrames f) must be markedly shorter than 144f",
                totalKeptAudioFrames in 55L..80L
            )
            assertEquals(
                "Linked V1 and A1 clip counts must remain synced after Ripple Delete Silence",
                tlAfterSilence.clips.count { it.trackType == TrackType.VIDEO },
                tlAfterSilence.clips.count { it.trackType == TrackType.AUDIO }
            )

            // 4. `Timeline > Create Subtitles from Audio...`
            val (projSubtitled, subCount) = AudioSilenceAndTranscriptEngine.createSubtitlesOnTimeline(
                context = ctx,
                project = projWithSpeech.copy(timelines = listOf(tlAfterSilence)),
                timeline = tlAfterSilence,
                options = AutoCaptionOptions(language = "Japanese", charsPerLine = 20)
            )
            assertTrue("Create Subtitles from Audio must populate ST1 captions", subCount >= 1)
            val stClips = projSubtitled.activeTimeline!!.clips.filter { it.trackType == TrackType.SUBTITLE }
            assertEquals(subCount, stClips.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun test2_japaneseTutorials_uiLanguage_inspectorPresets_textPlusShading_dynamicZoom_and_sidechainDucking() {
        val ctx = RuntimeEnvironment.getApplication()
        val tempDir = Files.createTempDirectory("resolve_jp_tutorials_test").toFile()
        try {
            // 1. Live Japanese UI Localization (`Preferences > User > UI Settings > Language: 日本語`)
            assertEquals("Edit", ResolveI18n.tr("Edit", isJa = false))
            assertEquals("エディット", ResolveI18n.tr("Edit", isJa = true))
            assertEquals("マーカーからチャプターを作成", ResolveI18n.tr("Chapters from Markers", isJa = true))
            assertEquals("無音部分をリップル削除...", ResolveI18n.tr("Ripple Delete Silence...", isJa = true))

            // 2. Dynamic Zoom Default Direction (Zoom Out: Green inner -> Red full) & Editorial Shortcuts
            val defaultProps = TimelineClipProperties()
            assertTrue("Default Dynamic Zoom Start (Green) must be inner zoomed rect", defaultProps.dynamicZoomStartLeft > 0f)
            assertEquals("Default Dynamic Zoom End (Red) must be full-frame 0..1", 0f, defaultProps.dynamicZoomEndLeft, 1e-4f)
            assertEquals(1f, defaultProps.dynamicZoomEndRight, 1e-4f)

            // 3. `Ctrl+D` Change Clip Duration, `Edit > Delete Gaps`, & `Alt+Up` Vertical Track Move
            val baseTl = TimelineModel(
                id = "tl_edit_ops",
                name = "Ops",
                tracks = listOf(TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1")),
                clips = listOf(
                    TimelineClip("c1", null, "Title 1", TrackType.VIDEO, 1, 0L, 48L, generatorType = "Text+"),
                    TimelineClip("c2", null, "Title 2", TrackType.VIDEO, 1, 100L, 48L, generatorType = "Text+")
                )
            )
            val durChanged = TimelineEditEngine.changeClipsDuration(baseTl, setOf("c1"), newDurationFrames = 90L)
            assertEquals(90L, durChanged.clips.first { it.id == "c1" }.durationFrames)

            val gapClosed = TimelineEditEngine.deleteAllTimelineGaps(durChanged)
            assertEquals("Delete Gaps must close the 90..100 gap so c2 starts at 90", 90L, gapClosed.clips.first { it.id == "c2" }.recordStartFrame)

            val movedUp = TimelineEditEngine.moveSelectedClipsVerticalTrack(gapClosed, setOf("c2"), trackDelta = +1)
            assertEquals("Alt+Up must move c2 onto auto-created Video 2", 2, movedUp.clips.first { it.id == "c2" }.trackIndex)
            assertTrue(movedUp.tracks.any { it.type == TrackType.VIDEO && it.index == 2 })

            // 4. Inspector Presets (Save + Multi-Clip Apply + Power Bins Telop Save)
            val vm = ResolveViewModelImpl(storageRootDir = tempDir)
            vm.mutateProject { p -> p.copy(timelines = listOf(movedUp), activeTimelineId = movedUp.id) }
            vm.saveInspectorPreset(
                name = "Punch Zoom 1.25x",
                section = InspectorSectionType.TRANSFORM,
                snapshot = TimelineClipProperties(zoomX = 1.25f, zoomY = 1.25f, positionY = -24f)
            )
            val savedPreset = vm.uiState.value.inspectorPresets.firstOrNull { it.name == "Punch Zoom 1.25x" }
            assertNotNull("Inspector Preset must be saved in workspace state", savedPreset)
            vm.applyInspectorPreset(savedPreset!!.id, targetClipIds = setOf("c1", "c2"))
            val updatedClips = vm.uiState.value.activeProject.activeTimeline!!.clips
            assertEquals(1.25f, updatedClips.first { it.id == "c1" }.properties.zoomX, 1e-4f)
            assertEquals(1.25f, updatedClips.first { it.id == "c2" }.properties.zoomX, 1e-4f)

            // 5. Text+ 5-Pass Multi-Element Shading Rendering (Fill + Inner Stroke + Outer Stroke + Shadow + Rounded 座布団)
            val styledTitleClip = TimelineClip(
                id = "telop_jp",
                name = "Japanese Telop",
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 60L,
                generatorType = "Text+",
                properties = TimelineClipProperties(
                    textContent = "完全攻略テロップ",
                    fontSize = 84f,
                    textColorHex = 0xFFFFEB3B,
                    textStrokeEnabled = true,
                    textStrokeWidth = 6f,
                    textStrokeColorHex = 0xFFD92525,
                    textOuterStrokeEnabled = true,
                    textOuterStrokeWidth = 6f,
                    textOuterStrokeColorHex = 0xFFFFFFFF,
                    textDropShadow = true,
                    textShadowOpacity = 0.8f,
                    textBackgroundEnabled = true,
                    textBackgroundOpacity = 0.85f,
                    textBackgroundColorHex = 0xFF141824,
                    textBackgroundCornerRadius = 18f,
                    textBackgroundPaddingX = 28f,
                    textBackgroundPaddingY = 14f
                )
            )
            val telopTl = TimelineModel(
                id = "tl_telop",
                name = "Telop",
                tracks = listOf(TimelineTrack("v1", TrackType.VIDEO, 1, "Video 1")),
                clips = listOf(styledTitleClip)
            )
            val telopProj = vm.uiState.value.activeProject.copy(timelines = listOf(telopTl), activeTimelineId = telopTl.id)
            val renderedTelop = TimelineFrameCompositor.renderTimelineFrame(
                context = ctx,
                project = telopProj,
                timeline = telopTl,
                frameIndex = 10L,
                width = 640,
                height = 360,
                precision = DecodePrecision.FRAME_ACCURATE
            )
            val nonBlackPixels = renderedTelop.gradedPixels.count { (it and 0x00FFFFFF) != 0 }
            assertTrue("5-element styled Japanese Text+ telop must render visible pixels", nonBlackPixels > 500)

            // 6. Sidechain Ducking Recovery Bug Fix Verification:
            // Voice on A1 speaks at [0..24) and is SILENT at [24..72); BGM on A2 plays continuously [0..72).
            // BGM MUST duck during [0..24) AND recover to loud un-ducked level during [36..60)!
            val voiceWav = File(tempDir, "voice_a1.wav")
            val bgmWav = File(tempDir, "bgm_a2.wav")
            writeSegmentedSpeechWav(voiceWav, durationSeconds = 3.0, fps = 24.0, loudFrameRanges = listOf(0L to 24L))
            writeSegmentedSpeechWav(bgmWav, durationSeconds = 3.0, fps = 24.0, loudFrameRanges = listOf(0L to 72L))
            val mVoice = MediaPoolItem(id = "mv", name = "voice.wav", filePathOrUri = voiceWav.absolutePath, type = MediaItemType.AUDIO, durationFrames = 72L, fps = 24.0, audioChannels = 2, audioSampleRate = 48000)
            val mBgm = MediaPoolItem(id = "mb", name = "bgm.wav", filePathOrUri = bgmWav.absolutePath, type = MediaItemType.AUDIO, durationFrames = 72L, fps = 24.0, audioChannels = 2, audioSampleRate = 48000)
            val duckTl = TimelineModel(
                id = "tl_duck",
                name = "Ducking",
                tracks = listOf(
                    TimelineTrack("a1", TrackType.AUDIO, 1, "Voice"),
                    TimelineTrack("a2", TrackType.AUDIO, 2, "BGM")
                ),
                clips = listOf(
                    TimelineClip("cv", "mv", "Voice", TrackType.AUDIO, 1, 0L, 24L, properties = TimelineClipProperties(audioDuckingKeySend = true)),
                    TimelineClip("cb", "mb", "BGM", TrackType.AUDIO, 2, 0L, 72L, properties = TimelineClipProperties(audioDuckingListen = true, audioDuckingAmountDb = 16f))
                )
            )
            val duckProj = telopProj.copy(
                mediaPool = listOf(mVoice, mBgm),
                timelines = listOf(duckTl),
                activeTimelineId = duckTl.id,
                fairlightStrips = listOf(
                    FairlightChannelStrip(
                        id = "strip_a1",
                        targetTrackOrBusId = "a1",
                        label = "A1",
                        dynamics = FairlightDynamicsSettings(enabled = true, sidechainSend = true)
                    ),
                    FairlightChannelStrip(
                        id = "strip_a2",
                        targetTrackOrBusId = "a2",
                        label = "A2",
                        dynamics = FairlightDynamicsSettings(
                            enabled = true,
                            compressorEnabled = true,
                            sidechainListen = true,
                            compThresholdDb = -30f,
                            compRatio = 8f
                        )
                    )
                )
            )
            // Mix full stereo master block during voice active vs during voice gap:
            // Actually check track 2 (onlyTrackIndex = 2) with full sidechain pass!
            val chunkFrames = 4096
            val (stereoDuringVoice, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = ctx,
                project = duckProj,
                timeline = duckTl,
                startSample48k = 4096L,
                frameCount = chunkFrames,
                fps = 24.0,
                onlyTrackIndex = 2
            )
            val (stereoDuringSilence, _) = TimelineAudioMixer.mixTimelineStereoBlock(
                context = ctx,
                project = duckProj,
                timeline = duckTl,
                startSample48k = 96000L,
                frameCount = chunkFrames,
                fps = 24.0,
                onlyTrackIndex = 2
            )
            fun rmsOfFloatStereo(samples: FloatArray): Double {
                if (samples.isEmpty()) return 0.0
                var sumSq = 0.0
                for (v in samples) {
                    val d = v.toDouble()
                    sumSq += d * d
                }
                return kotlin.math.sqrt(sumSq / samples.size)
            }
            val rmsDucked = rmsOfFloatStereo(stereoDuringVoice)
            val rmsRecovered = rmsOfFloatStereo(stereoDuringSilence)
            assertTrue(
                "BGM RMS during voice silence ($rmsRecovered) must recover above ducked RMS ($rmsDucked)",
                rmsRecovered > rmsDucked * 1.25
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun test3_deliverChaptersFromMarkers_mp4ChplAtom_and_youtubeTimestamps() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val outDir = Files.createTempDirectory("resolve_chapters_export").toFile()
        try {
            val baseProj = ResolveDemoFactory.createStarterProject()
            val activeTl = baseProj.activeTimeline!!
            val tl = activeTl.copy(
                clips = activeTl.clips.take(1).map { c -> c.copy(recordStartFrame = 0L, durationFrames = 12L) },
                markers = listOf(
                    MarkerModel(frameId = 0L, color = "Blue", name = "オープニング"),
                    MarkerModel(frameId = 6L, color = "Blue", name = "カット編集の基本"),
                    MarkerModel(frameId = 10L, color = "Red", name = "別色マーカー")
                )
            )
            val outMp4 = File(outDir, "YouTubeChapterTest.mp4")
            val settings = DeliverRenderSettings(
                preset = DeliverPresetType.YOUTUBE_1080P,
                customFileName = "YouTubeChapterTest",
                useTimelineNameToken = false,
                targetDirectory = outDir.absolutePath,
                format = "MP4",
                videoCodec = "H.264",
                width = 320,
                height = 180,
                frameRate = 24.0,
                exportAudio = false,
                chaptersFromMarkers = true,
                chapterMarkerColor = "Blue"
            )
            val job = RenderQueueJob(
                id = "job_chpl",
                jobNumber = 1,
                projectName = baseProj.name,
                timelineName = tl.name,
                settings = settings,
                outputFilePath = outMp4.absolutePath
            )
            val proj = baseProj.copy(timelines = listOf(tl), activeTimelineId = tl.id, deliverSettings = settings)
            val solidFrame = IntArray(320 * 180) { 0xFF1E3A5F.toInt() }
            val exportResult = DeliverRenderEngine.renderTimelineJob(
                project = proj,
                timeline = tl,
                job = job,
                frameProvider = { _, _, _ -> solidFrame },
                onProgress = { _, _ -> },
                context = ctx
            )
            assertTrue("Deliver render must succeed: ${exportResult.exceptionOrNull()}", exportResult.isSuccess)
            val renderedFile: File = exportResult.getOrThrow()
            assertTrue("Rendered MP4 must exist", renderedFile.exists() && renderedFile.length() > 64L)
            val mp4Bytes = renderedFile.readBytes()
            val asciiScan = String(mp4Bytes, Charsets.ISO_8859_1)
            assertTrue("MP4 container must contain ISO-BMFF 'chpl' chapter box", asciiScan.contains("chpl"))
            val utf8Scan = String(mp4Bytes, Charsets.UTF_8)
            assertTrue("Embedded MP4 chpl box must contain UTF-8 Japanese marker title 'オープニング'", utf8Scan.contains("オープニング"))
            assertFalse("Filtered-out Red marker must not be included when Blue is selected", utf8Scan.contains("別色マーカー"))

            val chaptersTxt = File(renderedFile.parentFile, "${renderedFile.nameWithoutExtension}.chapters.txt")
            assertTrue("Companion YouTube .chapters.txt must be written", chaptersTxt.exists())
            val txtContent = chaptersTxt.readText(Charsets.UTF_8)
            assertTrue(txtContent.contains("00:00 オープニング"))
        } finally {
            outDir.deleteRecursively()
        }
    }

    @Test
    fun test4_motionGraphics_ograf_lottie_drfxBundle_and_fusionAnimCurves() {
        val tempDir = Files.createTempDirectory("resolve_mograph_test").toFile()
        try {
            // 1. Built-in OGraf (`Breaking News` & `Sport Match Result`) + Workshop Starter Pack
            val starterPacks = OgrafAndLottieEngine.builtInStarterPackages()
            assertTrue("Must pre-seed at least 2 template packages", starterPacks.size >= 2)
            val breakingNews = OgrafAndLottieEngine.findTemplateManifest("modern-breaking-news-v2", starterPacks)
            assertNotNull("Official Breaking News OGraf template must be discoverable", breakingNews)

            // Render intro frame (frame 5) vs mid-hold frame (frame 60) vs auto-stop tail frame
            val clipDur = 120L
            val schedule = breakingNews!!.buildInitialSchedule(clipDurationFrames = clipDur, fps = 24.0)
            assertTrue("Initial schedule must include playAction and auto stopAction", schedule.any { it.isAutoStop && it.type == "stopAction" })

            val midPixels = OgrafAndLottieEngine.renderOgrafFrame(
                manifest = breakingNews,
                values = breakingNews.defaultValuesMap() + ("headline" to "BOOKCUT STUDIO OGRAF LIVE"),
                scheduledActions = schedule,
                localFrame = 60L,
                clipDurationFrames = clipDur,
                fps = 24.0,
                width = 640,
                height = 360
            )
            assertTrue("Rendered OGraf frame must have visible graphic pixels", midPixels.count { (it ushr 24) > 16 } > 1000)

            // Verify auto-follow `stopAction` when clip is extended on Edit timeline
            val ografClip = TimelineClip(
                id = "og_1",
                name = "Breaking News",
                trackType = TrackType.VIDEO,
                trackIndex = 2,
                recordStartFrame = 0L,
                durationFrames = 120L,
                generatorType = "OGraf:${breakingNews.id}",
                ografTemplateId = breakingNews.id,
                ografValues = breakingNews.defaultValuesMap(),
                ografScheduledActions = schedule
            )
            val tl = TimelineModel("tl_og", "OGraf", tracks = listOf(TimelineTrack("v2", TrackType.VIDEO, 2, "V2")), clips = listOf(ografClip))
            val extendedTl = TimelineEditEngine.changeClipsDuration(tl, setOf("og_1"), newDurationFrames = 240L, fps = 24.0)
            val newStopOffset = extendedTl.clips.first().ografScheduledActions.first { it.type == "stopAction" }.frameOffset
            assertEquals("Auto stopAction (500ms = 12f @ 24fps) must automatically shift to 240 - 12 = 228", 228L, newStopOffset)

            // 2. Bodymovin Lottie `.json` Vector Probing & Frame Rendering
            val sampleLottie = """
                {
                  "v": "5.7.4",
                  "fr": 30,
                  "ip": 0,
                  "op": 60,
                  "w": 512,
                  "h": 512,
                  "layers": [
                    {
                      "ty": 4,
                      "nm": "Badge",
                      "ip": 0,
                      "op": 60,
                      "ks": {
                        "o": { "a": 0, "k": 100 },
                        "r": { "a": 0, "k": 0 },
                        "p": { "a": 0, "k": [256, 256, 0] },
                        "a": { "a": 0, "k": [0, 0, 0] },
                        "s": { "a": 0, "k": [100, 100, 100] }
                      },
                      "shapes": [
                        { "ty": "el", "p": { "a": 0, "k": [0, 0] }, "s": { "a": 0, "k": [240, 240] } },
                        { "ty": "fl", "c": { "a": 0, "k": [0.93, 0.32, 0.25, 1] }, "o": { "a": 0, "k": 100 } }
                      ]
                    }
                  ]
                }
            """.trimIndent()
            assertTrue(OgrafAndLottieEngine.isLottieJson(sampleLottie))
            val probe = OgrafAndLottieEngine.parseLottieDimensionsAndDuration(sampleLottie)
            assertNotNull(probe)
            assertEquals(512, probe!!.width)
            assertEquals(60L, probe.durationFrames)
            val lottieFrame = OgrafAndLottieEngine.renderLottieFrame(sampleLottie, localFrame = 15L, fps = 30.0, width = 256, height = 256)
            assertTrue("Rendered Lottie vector ellipse must contain opaque pixels", lottieFrame.count { (it ushr 24) > 128 } > 400)

            // 3. `.ograf` & `.drfx` Export + Re-Import Round-Trip
            val ografOut = File(tempDir, "BreakingNews.ograf")
            assertTrue(DrfxPackageEngine.exportAsOgrafArchive(breakingNews, ografOut).isSuccess)
            ZipFile(ografOut).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toList()
                assertTrue("Exported .ograf must contain .ograf.json manifest", names.any { it.endsWith(".ograf.json") })
                assertTrue("Exported .ograf must contain WebComponent .js", names.any { it.endsWith(".js") })
            }

            val drfxOut = File(tempDir, "WorkshopStarter.drfx")
            assertTrue(DrfxPackageEngine.exportAsDrfxBundle(starterPacks.first(), drfxOut).isSuccess)
            val reimported = DrfxPackageEngine.importBundleFile(drfxOut, File(tempDir, "installed")).getOrThrow()
            assertTrue("Re-imported .drfx bundle must preserve templates", reimported.templates.isNotEmpty())

            // 4. Fusion `Anim Curves` Duration-Adaptive Easing Math
            val cubicSpec = AnimCurveModifierSpec(
                source = AnimCurveSource.DURATION,
                curveType = AnimCurveType.EASING,
                easeIn = AnimEasePreset.NONE,
                easeOut = AnimEasePreset.CUBIC,
                scale = 2.0f,
                offset = 0.5f
            )
            val vStart = FusionFlowEngine.evaluateAnimCurveValue(cubicSpec, 0f)
            val vEnd = FusionFlowEngine.evaluateAnimCurveValue(cubicSpec, 1f)
            assertEquals(0.5f, vStart, 1e-3f)
            assertEquals(2.5f, vEnd, 1e-3f)

            val mirroredSpec = cubicSpec.copy(mirror = true, scale = 1f, offset = 0f)
            assertEquals("Mirrored AnimCurve must return to 0 at u=1.0", 0f, FusionFlowEngine.evaluateAnimCurveValue(mirroredSpec, 1f), 1e-3f)
            assertTrue("Mirrored AnimCurve must peak near 1.0 at u=0.5", abs(FusionFlowEngine.evaluateAnimCurveValue(mirroredSpec, 0.5f) - 1f) < 0.05f)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun test5_visualComposeVerification_allNewModalsAndJapaneseUi() {
        val tempDir = Files.createTempDirectory("resolve_visual_verify").toFile()
        val artifactDir = File(tempDir, "screenshots").apply { mkdirs() }
        try {
            val vm = ResolveViewModelImpl(storageRootDir = tempDir)

            // Seed a rich timeline with Japanese Text+ 5-element telop, OGraf Breaking News clip, and YouTube chapter markers
            val breakingNews = OgrafAndLottieEngine.findTemplateManifest("modern-breaking-news-v2", vm.uiState.value.installedTemplatePackages)!!
            vm.saveInspectorPreset(
                name = "YouTube Telop Gold",
                section = InspectorSectionType.TEXT_PLUS,
                snapshot = TimelineClipProperties(fontSize = 72f, textColorHex = 0xFFF1C40F, textStrokeWidth = 6f)
            )
            vm.mutateProject { proj ->
                val tl = proj.activeTimeline ?: return@mutateProject proj
                val telopClip = TimelineClip(
                    id = "tl_jp_telop",
                    name = "Text+ 完全攻略テロップ",
                    trackType = TrackType.VIDEO,
                    trackIndex = 2,
                    recordStartFrame = 0L,
                    durationFrames = 120L,
                    generatorType = "Text+",
                    properties = TimelineClipProperties(
                        textContent = "BookCut Studio 完全攻略",
                        fontSize = 74f,
                        textColorHex = 0xFFFFEB3B,
                        textStrokeEnabled = true,
                        textStrokeWidth = 6f,
                        textStrokeColorHex = 0xFFD92525,
                        textOuterStrokeEnabled = true,
                        textOuterStrokeWidth = 6f,
                        textOuterStrokeColorHex = 0xFFFFFFFF,
                        textDropShadow = true,
                        textBackgroundEnabled = true,
                        textBackgroundOpacity = 0.85f,
                        textBackgroundColorHex = 0xFF141824,
                        textBackgroundCornerRadius = 16f
                    )
                )
                val updatedTl = tl.copy(
                    tracks = tl.tracks + TimelineTrack("v2_telop", TrackType.VIDEO, 2, "Video 2"),
                    clips = tl.clips + telopClip,
                    markers = listOf(
                        MarkerModel(frameId = 0L, color = "Blue", name = "オープニング"),
                        MarkerModel(frameId = 72L, color = "Blue", name = "AI無音カット解説"),
                        MarkerModel(frameId = 144L, color = "Blue", name = "OGrafモーショングラフィックス")
                    )
                )
                proj.copy(
                    timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it },
                    deliverSettings = proj.deliverSettings.copy(
                        preset = DeliverPresetType.YOUTUBE_1080P,
                        format = "MP4",
                        chaptersFromMarkers = true,
                        chapterMarkerColor = "Blue"
                    )
                )
            }

            composeRule.setContent {
                Box(modifier = Modifier.size(1600.dp, 960.dp)) {
                    ResolveStudioShell(viewModel = vm)
                }
            }
            composeRule.waitForIdle()

            fun captureCompositeDesktopPng(fileName: String) {
                if (!artifactDir.exists()) return
                composeRule.waitForIdle()
                composeRule.runOnIdle {
                    val views = WindowInspector.getGlobalWindowViews().filter { it.isShown && it.width > 0 && it.height > 0 }
                    if (views.isEmpty()) return@runOnIdle
                    val rootW = views.maxOf { it.width }.coerceAtLeast(1600)
                    val rootH = views.maxOf { it.height }.coerceAtLeast(960)
                    val bmp = Bitmap.createBitmap(rootW, rootH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.drawColor(android.graphics.Color.rgb(20, 21, 23))
                    val loc = IntArray(2)
                    for (v in views) {
                        v.getLocationOnScreen(loc)
                        val dx = if (views.size == 1) 0f else ((rootW - v.width) / 2f).coerceAtLeast(0f)
                        val dy = if (views.size == 1) 0f else ((rootH - v.height) / 2f).coerceAtLeast(0f)
                        canvas.save()
                        canvas.translate(
                            if (loc[0] > 0) loc[0].toFloat() else dx,
                            if (loc[1] > 0) loc[1].toFloat() else dy
                        )
                        v.draw(canvas)
                        canvas.restore()
                    }
                    FileOutputStream(File(artifactDir, fileName)).use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                    }
                    bmp.recycle()
                }
            }

            // Shot 1: Japanese UI + File > Setup AI Assistants... (Claude Desktop, Claude Code, Codex, Google Antigravity, Grok + Live MCP)
            vm.updateUi {
                it.copy(
                    currentPage = ResolvePage.EDIT,
                    userPreferences = it.userPreferences.copy(uiLanguage = "日本語 (Japanese)"),
                    showSetupAiAssistantsDialog = true
                )
            }
            captureCompositeDesktopPng("verify_yt_1_ai_mcp_setup.png")

            // Shot 2: Clip > Audio Operations > Ripple Delete Silence... + Scripting & AI Copilot Console
            ResolveScriptingEngine.executeAiCopilotPrompt("/prep-bins", vm)
            vm.updateUi {
                it.copy(
                    showSetupAiAssistantsDialog = false,
                    showScriptingConsoleWindow = true,
                    showRippleDeleteSilenceModal = true
                )
            }
            captureCompositeDesktopPng("verify_yt_2_silence_and_console.png")

            // Shot 3: Japanese Edit Page + Text+ 5-Element Shading Inspector + Inspector Presets
            vm.updateUi {
                it.copy(
                    showScriptingConsoleWindow = false,
                    showRippleDeleteSilenceModal = false,
                    selectedTimelineClipIds = setOf("tl_jp_telop"),
                    editShowInspector = true,
                    editInspectorTab = "Video"
                )
            }
            captureCompositeDesktopPng("verify_yt_3_jp_ui_textplus_presets.png")

            // Shot 4: Motion Graphics Workshop & OGraf Designer
            vm.updateUi {
                it.copy(
                    editingWorkshopTemplateId = breakingNews.id,
                    showMotionGraphicsWorkshopModal = true
                )
            }
            captureCompositeDesktopPng("verify_yt_4_motion_workshop_ograf.png")

            // Shot 5: Deliver Page (Japanese UI) with Chapters from Markers (`マーカーからチャプターを作成`)
            vm.updateUi {
                it.copy(
                    showMotionGraphicsWorkshopModal = false,
                    currentPage = ResolvePage.DELIVER
                )
            }
            captureCompositeDesktopPng("verify_yt_5_deliver_chapters.png")
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
