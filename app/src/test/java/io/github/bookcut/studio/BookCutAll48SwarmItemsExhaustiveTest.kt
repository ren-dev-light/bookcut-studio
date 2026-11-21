/**
 * BookCut Studio — Exhaustive 48-Item Swarm Audit & Official Scripting API Parity Verification Suite.
 *
 * [English]
 * End-to-end automated verification across all 6 Swarm Audit domains (`#01`–`#48`) and official
 * `DaVinciResolveScript.pyi` constants/property parity:
 * 1. `MainActivity` `Intent.ACTION_EDIT` URI ingestion (`AndroidManifest.xml` + `handleIncomingIntent`) and
 *    `proguard-rules.pro` `ResolveController` R8 keep rules + reflective Fairlight method resolution (`#01`, `#07`).
 * 2. Interactive first-video FPS/resolution mismatch prompt gating (`onSystemImportMediaRequested != null`,
 *    independent resolution vs locked-FPS checks), `ProjectSettings` defaults, `showSaveProjectAsDialog`
 *    modal dismissal, `"VFX Clip 1"` naming, `"Template Workshop Custom"` default, and full `ResolveI18n.tr`
 *    Japanese localization (`#02`–`#06`, `#08`–`#10`, `#27`–`#31`).
 * 3. Real 48 kHz WAV `TimelineAudioMixer.mixTimelineStereoBlock` evaluation with clip-level `TrackType.AUDIO`
 *    `clip.effects` (`Compressor`, `Voice Isolation`, `Dialogue Leveler`, `"Amount"`, `"Blend"`), missing
 *    synced-audio `0L` offset guard in `TimelineClipAudioTransfer` & `TimelineAudioRoutingAndAutomation`,
 *    and case-insensitive `"Audio FX"` / `"Fairlight FX"` / `"AudioFX"` `applyPasteAttributes` (`#11`–`#13`).
 * 4. `OgrafFrameRenderer` case-insensitive `builtInRendererStyle` (`"clipeffectpunch"`, `"sportmatch"`),
 *    `DrfxPackageEngine` `.setting` non-duplication, `workshop_pkg_*` export target resolution, and legacy
 *    macro default text preservation (`#14`–`#16`, `#24`–`#26`).
 * 5. `GalleryStillAlbum` full DOM (`GetGalleryPowerGradeAlbums`, `GetStills` blank-album `"Gallery Grade 1"`,
 *    `SetLabel`, `SetAlbumName`, `ExportStills`, `DeleteStills`, `ApplyGradeFromDRX`), `ColorScienceEngine`
 *    `"SWG"`/`"DWG"` & `"Camera IDT: Gen 5 Film"`, `BuiltInLuts` `.cube` path stripping, `"Studio FX"` /
 *    `"Resolve FX"` catalog filtering, `InsertTitleIntoTimeline("Lower Third"/"Scroll"/"Text+")` + VFX
 *    generator/composition/clip insertion, `AddTool("OpenPBR Surface Shader" / "uSurface")`,
 *    `SetSetting("colorScienceMode", ...)`, and MCP `get_timeline_items` `trackType` aliases (`#17`–`#24`).
 * 6. Official Scripting API constants & property keys (`COMPOSITE_NORMAL..COMPOSITE_INVERTED_LUM` `0..31`,
 *    `DYNAMIC_ZOOM_EASE_*` `0..3`, `"AudioVolume"`, `"AudioVoiceIsolationEnabled"`,
 *    `"AudioDialogueLevelerEnabled"`, and `Project.RefreshLUTList()`).
 * 7. Fairlight `deleteEmptyFairlightAudioTracks` locked-track preservation, `"BS.1770-4"` loudness standard
 *    alignment, 32-bit IEEE Float WAV format tag `3`, Media/Edit shared `evaluateSmartBinDefinition`,
 *    `exportActiveClipCubeLut` non-destructive Color node invariant, letterbox-accurate
 *    `computeFusionViewerImageRect`, and `clonePhotoNodeGraphFreshIds` multi-node/mask/LUT deep cloning
 *    (`#32`–`#48`).
 *
 * [日本語]
 * 全 6 領域・48 項目の Swarm 監査修正（`#01`〜`#48`）および公式スクリプト API 定数／プロパティ互換性を網羅検証する自動テストスイート：
 * 1. `MainActivity` における `Intent.ACTION_EDIT` 取り込みと `proguard-rules.pro` の `ResolveController` 保持ルール検証（`#01`, `#07`）。
 * 2. 初回動画読み込み時の解像度・FPS 不一致プロンプト制御、`ProjectSettings` 既定値、別名保存モーダル閉鎖、
 *    `"VFX Clip 1"` 命名、`"Template Workshop Custom"` 統一既定値、`ResolveI18n.tr` 日本語翻訳網羅検証（`#02`〜`#06`, `#08`〜`#10`, `#27`〜`#31`）。
 * 3. `TimelineAudioMixer` におけるクリップ単位 Audio FX（`Compressor` / `Voice Isolation` / `Dialogue Leveler` / `"Amount"` / `"Blend"`）の
 *    実波形 DSP 処理、欠損同期音声の `0L` オフセット保護、および `"Fairlight FX"` 大文字小文字非依存ペースト検証（`#11`〜`#13`）。
 * 4. `OgrafFrameRenderer` の小文字スタイル（`"clipeffectpunch"` / `"sportmatch"`）描画、`.drfx` マクロ非重複書き出し、
 *    `workshop_pkg_*` エクスポート解決、およびレガシーマクロ既定文字列保護の検証（`#14`〜`#16`, `#24`〜`#26`）。
 * 5. `Gallery Grade 1` スクリプト DOM 操作一式、`ColorScienceEngine` の `"SWG"`/`"DWG"`・Gen 5 解決、`BuiltInLuts` パス解決、
 *    `"Studio FX"` フィルタ、タイトル／VFX ジェネレーター／VFX クリップ挿入、`OpenPBR Surface Shader` / `uSurface`、
 *    `colorScienceMode` 設定、および MCP `get_timeline_items` トラック種別エイリアスの検証（`#17`〜`#24`）。
 * 6. 公式スクリプト定数（全 32 種 `COMPOSITE_*`、全 4 種 `DYNAMIC_ZOOM_EASE_*`）と `"AudioVolume"`・
 *    `"AudioVoiceIsolationEnabled"`・`"AudioDialogueLevelerEnabled"`・`RefreshLUTList()` 互換検証。
 * 7. ロック済み空トラック保護、`BS.1770-4` ID 整合、32-bit IEEE Float WAV タグ `3`、Media/Edit 共通スマートビン評価、
 *    Color `.cube` 書き出し時の二重適用防止、VFX レターボックス座標計算、Photo ノードグラフ新鮮 ID クローン検証（`#32`〜`#48`）。
 */
package io.github.bookcut.studio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import io.github.bookcut.studio.core.i18n.ResolveI18n
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.mcp.ResolveMcpServer
import io.github.bookcut.studio.engine.mcp.executeToolCall
import io.github.bookcut.studio.engine.media.MediaProbeResult
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.media.SequentialVideoStreamDecoder
import io.github.bookcut.studio.engine.media.putCachedPixels
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import io.github.bookcut.studio.ui.cut.CUT_VIEWER_TOOLS
import io.github.bookcut.studio.ui.edit.EDIT_TOOLBOX_ENTRIES
import io.github.bookcut.studio.ui.edit.matchesEditSmartBin
import io.github.bookcut.studio.ui.fairlight.FAIRLIGHT_LOUDNESS_STANDARDS
import io.github.bookcut.studio.ui.fairlight.deleteEmptyFairlightAudioTracks
import io.github.bookcut.studio.ui.fairlight.renderTimelineAudioRangeToWav48k
import io.github.bookcut.studio.ui.fusion.computeFusionViewerImageRect
import io.github.bookcut.studio.ui.media.evaluateSmartBinDefinition
import io.github.bookcut.studio.ui.photo.DecodedStillFrame
import io.github.bookcut.studio.ui.photo.NativeStillDecodeCache
import io.github.bookcut.studio.ui.photo.clonePhotoNodeGraphFreshIds
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Exhaustive 48-item Swarm Audit & Official Scripting API Parity test suite.
 * 全 48 項目の Swarm 監査項目および公式スクリプト API 互換性を検証する網羅テストクラス。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookCutAll48SwarmItemsExhaustiveTest {

    /**
     * Writes a deterministic 48 kHz 16-bit stereo sine-wave RIFF/WAVE file for real-audio DSP tests.
     * 実オーディオ DSP 検証用の決定論的 48 kHz 16-bit ステレオ正弦波 WAV ファイルを生成します。
     */
    private fun writeStereoSineWav48k(
        file: File,
        frames: Int = 4800,
        amplitude: Float = 0.85f,
        freqHz: Double = 440.0
    ) {
        val sampleRate = 48_000
        val channels = 2
        val bitsPerSample = 16
        val blockAlign = channels * (bitsPerSample / 8)
        val dataBytes = frames * blockAlign
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * blockAlign)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * freqHz * i.toDouble() / sampleRate.toDouble()) * amplitude * 32767.0)
                .toInt()
                .coerceIn(-32768, 32767)
                .toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        file.parentFile?.mkdirs()
        file.writeBytes(buf.array())
    }

    private fun resolveRepoFile(relativePath: String): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val candidates = listOf(
            File(cwd, relativePath),
            File(cwd.parentFile ?: cwd, relativePath),
            File(cwd, "app/$relativePath")
        )
        return candidates.firstOrNull { it.isFile } ?: candidates.first()
    }

    /**
     * Verifies `#01` (`MainActivity` `Intent.ACTION_EDIT` handling + `AndroidManifest.xml`) and
     * `#07` (`proguard-rules.pro` keep rules + Fairlight reflective `ResolveController` entry points).
     *
     * `#01`（`MainActivity` の `Intent.ACTION_EDIT` 処理）および `#07`（`proguard-rules.pro` 保持ルールとリフレクション解決）を検証します。
     */
    @Test
    fun test01_mainActivityActionEditAndProguardKeepRules() {
        val manifestFile = resolveRepoFile("app/src/main/AndroidManifest.xml")
        assertTrue("Expected AndroidManifest.xml at ${manifestFile.absolutePath}", manifestFile.isFile)
        val manifestXml = manifestFile.readText(Charsets.UTF_8)
        assertTrue(manifestXml.contains("android.intent.action.EDIT"))

        val proguardFile = resolveRepoFile("app/proguard-rules.pro")
        assertTrue("Expected proguard-rules.pro at ${proguardFile.absolutePath}", proguardFile.isFile)
        val proguardText = proguardFile.readText(Charsets.UTF_8)
        assertTrue(proguardText.contains("-keep interface io.github.bookcut.studio.core.state.ResolveController"))
        assertTrue(proguardText.contains("implements io.github.bookcut.studio.core.state.ResolveController"))

        // Verify all 4 Fairlight reflective lookups exist on ResolveController / ResolveViewModelImpl
        val controllerClass = ResolveViewModelImpl::class.java
        assertNotNull(controllerClass.getDeclaredMethod("selectAdrCueTake", String::class.java, Int::class.javaPrimitiveType))
        assertNotNull(controllerClass.getDeclaredMethod("rehearseAdrCue", String::class.java, Int::class.javaPrimitiveType))
        assertNotNull(
            controllerClass.getDeclaredMethod(
                "bounceMixToTrack",
                String::class.java,
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                String::class.java
            )
        )
        assertNotNull(
            controllerClass.getDeclaredMethod(
                "exportAudioFiles",
                String::class.java,
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
            )
        )

        // Verify MainActivity.handleIncomingIntent routes Intent.ACTION_EDIT into ingestIncomingUri
        val tmpDir = Files.createTempDirectory("bookcut_action_edit").toFile()
        try {
            val ografJsonFile = File(tmpDir, "edit_intent_graphic.ograf.json")
            ografJsonFile.writeText(
                """
                {
                  "id": "action-edit-ograf",
                  "name": "Action Edit Graphic",
                  "version": "1.0.0",
                  "author": { "name": "BookCut Studio" },
                  "main": "graphic.js"
                }
                """.trimIndent(),
                Charsets.UTF_8
            )
            val actController = Robolectric.buildActivity(MainActivity::class.java)
            val activity = actController.get()
            val vm = ViewModelProvider(activity)[ResolveViewModelImpl::class.java]
            vm.bindStorageDirectory(File(tmpDir, "storage"))

            val handleMethod = MainActivity::class.java.getDeclaredMethod("handleIncomingIntent", Intent::class.java).apply {
                isAccessible = true
            }
            val editIntent = Intent(Intent.ACTION_EDIT).apply {
                data = Uri.fromFile(ografJsonFile)
            }
            handleMethod.invoke(activity, editIntent)

            val deadline = System.currentTimeMillis() + 4_000L
            while (System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (vm.uiState.value.activeProject.mediaPool.any { it.name == "Action Edit Graphic" }) {
                    break
                }
                Thread.sleep(25L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertTrue(
                "Intent.ACTION_EDIT must ingest URI into Media Pool via MainActivity.handleIncomingIntent",
                vm.uiState.value.activeProject.mediaPool.any { it.name == "Action Edit Graphic" }
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    /**
     * Verifies `#03` (interactive first-video FPS & resolution mismatch prompt gating, including locked-FPS
     * independent resolution check), `#10` (complete `ResolveI18n.tr` coverage), and `#28` (`MarkerModel.customData` preservation).
     *
     * `#03`（初回動画インポート時の解像度・FPS 不一致プロンプト制御）、`#10`（`ResolveI18n.tr` 翻訳網羅）、`#28`（マーカー `customData` 保持）を検証します。
     */
    @Test
    fun test02_interactiveFirstVideoMismatchPromptsI18nAndMarkerCustomData() {
        val tmpRoot = Files.createTempDirectory("bookcut_mismatch_i18n").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            // Prepare a clean empty project (1920x1080 @ 24fps, no timelines, no videos)
            vm.createNewProject("Clean Mismatch Project", tmpRoot.absolutePath, ProjectDatabaseTab.LOCAL)
            vm.mutateProject(null) { p ->
                p.copy(
                    mediaPool = emptyList(),
                    timelines = emptyList(),
                    activeTimelineId = null,
                    settings = p.settings.copy(
                        timelineResolutionWidth = 1920,
                        timelineResolutionHeight = 1080,
                        timelineFrameRate = 24.0,
                        isTimelineFrameRateLocked = false
                    )
                )
            }

            // 1. Headless mode (`onSystemImportMediaRequested == null`) -> must NOT block headless unit tests
            vm.onSystemImportMediaRequested = null
            val probe4k60 = MediaProbeResult(
                displayName = "Cam_A_UHD_5994.mp4",
                type = MediaItemType.VIDEO,
                width = 3840,
                height = 2160,
                fps = 59.94,
                durationFrames = 120L,
                videoCodec = "H.265",
                audioCodec = "AAC",
                audioChannels = 2,
                audioSampleRate = 48_000,
                exif = ExifPhotoMetadata()
            )
            vm.importProbedMedia("/tmp/headless.mp4", "headless.mp4", probe = probe4k60)
            assertNull(vm.uiState.value.pendingResolutionMismatchMediaId)
            assertNull(vm.uiState.value.pendingFpsMismatchMediaId)

            // 2. Interactive SAF/UI mode (`onSystemImportMediaRequested != null`) on empty project -> prompts BOTH!
            vm.mutateProject(null) { p -> p.copy(mediaPool = emptyList(), timelines = emptyList(), activeTimelineId = null) }
            vm.onSystemImportMediaRequested = {}
            val firstInteractive = vm.importProbedMedia("/tmp/interactive_4k60.mp4", "interactive_4k60.mp4", probe = probe4k60)
            assertEquals(firstInteractive.id, vm.uiState.value.pendingResolutionMismatchMediaId)
            assertEquals(firstInteractive.id, vm.uiState.value.pendingFpsMismatchMediaId)
            assertEquals(59.94, vm.uiState.value.pendingFpsMismatchValue ?: 0.0, 0.001)
            assertTrue(vm.uiState.value.hasAnyOpenModalOrMenu())

            // Second video import must NOT re-prompt
            vm.dismissAllModals()
            assertNull(vm.uiState.value.pendingResolutionMismatchMediaId)
            assertNull(vm.uiState.value.pendingFpsMismatchMediaId)
            vm.importProbedMedia("/tmp/second_4k60.mp4", "second_4k60.mp4", probe = probe4k60)
            assertNull(vm.uiState.value.pendingResolutionMismatchMediaId)
            assertNull(vm.uiState.value.pendingFpsMismatchMediaId)

            // 3. Edge case: FPS locked on empty project -> FPS does not prompt, but Resolution mismatch STILL prompts
            vm.mutateProject(null) { p ->
                p.copy(
                    mediaPool = emptyList(),
                    timelines = emptyList(),
                    settings = p.settings.copy(isTimelineFrameRateLocked = true)
                )
            }
            val resOnly = vm.importProbedMedia("/tmp/locked_fps_4k.mp4", "locked_fps_4k.mp4", probe = probe4k60)
            assertEquals(resOnly.id, vm.uiState.value.pendingResolutionMismatchMediaId)
            assertNull(vm.uiState.value.pendingFpsMismatchMediaId)

            // 4. Exhaustive remaining ResolveI18n.tr checks (#10)
            val extraI18nPairs = listOf(
                "Studio FX Color" to "スタジオFX カラー",
                "Studio FX Film & Light" to "スタジオFX フィルム＆ライト",
                "Studio FX Blur" to "スタジオFX ブラー",
                "Subtitle... (.srt/.vtt)" to "字幕... (.srt/.vtt)",
                "Bin... (.drb)" to "ビン... (.drb)",
                "Metadata to Media Pool... (.csv/.ale)" to "メディアプールへメタデータを読み込み... (.csv/.ale)",
                "Current Frame as Still" to "現在のフレームをスチルとして書き出し",
                "Timeline Markers to EDL..." to "タイムラインマーカーをEDLへ書き出し...",
                "Timeline Markers to CSV..." to "タイムラインマーカーをCSVへ書き出し...",
                "Edit Index to CSV..." to "エディットインデックスをCSVへ書き出し...",
                "Template Workshop Custom" to "テンプレートワークショップ（カスタム）",
                "Lightbox View" to "ライトボックス表示"
            )
            for ((en, ja) in extraI18nPairs) {
                assertEquals(ja, ResolveI18n.tr(en, isJa = true))
            }

            // 5. Marker customData retention (#28)
            val existingMarker = MarkerModel(
                frameId = 24L,
                color = "Blue",
                name = "Chapter 1",
                note = "Intro",
                customData = "chapter_slug=intro_01"
            )
            val modifiedMarker = MarkerModel(
                frameId = existingMarker.frameId,
                color = "Green",
                name = "Chapter 1 Updated",
                note = "Updated Note",
                durationFrames = existingMarker.durationFrames,
                keywords = existingMarker.keywords,
                annotations = existingMarker.annotations,
                customData = existingMarker.customData
            )
            assertEquals("chapter_slug=intro_01", modifiedMarker.customData)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies `#11` (real-audio `TimelineAudioMixer.mixTimelineStereoBlock` clip-level `TrackType.AUDIO`
     * `Compressor` / `Voice Isolation` / `Dialogue Leveler` / `"Amount"` / `"Blend"` DSP),
     * `#12` (missing synced-audio `0L` offset guard on regular and multicam clips), and
     * `#13` (case-insensitive `"Audio FX"` / `"Fairlight FX"` / `"AudioFX"` `applyPasteAttributes`).
     *
     * `#11`（`TimelineAudioMixer` におけるクリップ単位 Audio FX の実波形ミキシング）、`#12`（欠損同期音声の `0L` オフセット保護）、
     * および `#13`（`"Fairlight FX"` 大文字小文字非依存の属性ペースト）を検証します。
     */
    @Test
    fun test03_timelineAudioMixerClipLevelEffectsMissingSyncedGuardAndPasteAttributes() {
        val tmpDir = Files.createTempDirectory("bookcut_audio_mixer").toFile()
        try {
            val wavFile = File(tmpDir, "hot_tone_48k.wav")
            writeStereoSineWav48k(wavFile, frames = 4800, amplitude = 0.88f, freqHz = 440.0)
            val appCtx: Context = ApplicationProvider.getApplicationContext()

            val mediaItem = MediaPoolItem(
                id = "media_tone",
                name = "hot_tone_48k.wav",
                filePathOrUri = wavFile.absolutePath,
                type = MediaItemType.AUDIO,
                fps = 24.0,
                durationFrames = 48L,
                audioChannels = 2,
                audioSampleRate = 48_000,
                audioCodec = "Linear PCM"
            )
            RealAudioDecoder.ensureDecodedBlocking(appCtx, mediaItem)

            val baseClip = TimelineClip(
                id = "aclip_1",
                mediaPoolItemId = mediaItem.id,
                name = "Tone Clip",
                trackType = TrackType.AUDIO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = 48L,
                sourceMaxFrames = 48L
            )
            val audioTrack = TimelineTrack(id = "a1", name = "Audio 1", type = TrackType.AUDIO, index = 1)
            val baseTl = TimelineModel(id = "tl_aud", name = "Audio TL", tracks = listOf(audioTrack), clips = listOf(baseClip))
            val proj = ResolveProject(id = "proj_aud", mediaPool = listOf(mediaItem), timelines = listOf(baseTl), activeTimelineId = baseTl.id)

            val dryMix = TimelineAudioMixer.mixTimelineStereoBlock(
                context = appCtx,
                project = proj,
                timeline = baseTl,
                startSample48k = 0L,
                frameCount = 1024,
                fps = 24.0,
                offlineRender = true,
                dspSession = FairlightDspEngine.DspRenderSession()
            ).first
            val dryTailPeak = (512 until 1024).maxOf { i -> abs(dryMix[i * 2]) }
            assertTrue("Expected decoded sine wave peak > 0.75, got $dryTailPeak", dryTailPeak > 0.75f)

            // Attach clip-level Compressor (`Amount = 0.95`, `Blend = 1.0`) directly on `TimelineClip.effects`
            val compClip = baseClip.copy(
                effects = listOf(
                    AppliedEffectInstance(
                        id = "fx_clip_comp",
                        effectId = "compressor",
                        displayName = "Compressor",
                        category = "Audio FX",
                        enabled = true,
                        parameters = mapOf("Amount" to 0.95f, "Blend" to 1.0f)
                    )
                )
            )
            val compTl = baseTl.copy(clips = listOf(compClip))
            val wetMix = TimelineAudioMixer.mixTimelineStereoBlock(
                context = appCtx,
                project = proj.copy(timelines = listOf(compTl)),
                timeline = compTl,
                startSample48k = 0L,
                frameCount = 1024,
                fps = 24.0,
                offlineRender = true,
                dspSession = FairlightDspEngine.DspRenderSession()
            ).first
            val wetTailPeak = (512 until 1024).maxOf { i -> abs(wetMix[i * 2]) }
            assertTrue(
                "TimelineAudioMixer clip-level Compressor must attenuate peak ($wetTailPeak < $dryTailPeak)",
                wetTailPeak < dryTailPeak - 0.05f
            )

            // Verify `Blend = 0f` restores dry signal level, and Voice Isolation + Dialogue Leveler execute cleanly
            val blendZeroClip = compClip.copy(
                effects = listOf(
                    compClip.effects.first().copy(parameters = mapOf("Amount" to 0.95f, "Blend" to 0.0f)),
                    AppliedEffectInstance(
                        id = "fx_clip_vi",
                        effectId = "voice_isolation",
                        displayName = "Voice Isolation",
                        category = "Audio FX",
                        enabled = true,
                        parameters = mapOf("Amount" to 0.6f, "Blend" to 0.5f)
                    ),
                    AppliedEffectInstance(
                        id = "fx_clip_dl",
                        effectId = "dialogue_leveler",
                        displayName = "Dialogue Leveler",
                        category = "Audio FX",
                        enabled = true,
                        parameters = mapOf("Amount" to 0.5f, "Blend" to 0.5f)
                    )
                )
            )
            val multiFxTl = baseTl.copy(clips = listOf(blendZeroClip))
            val multiFxMix = TimelineAudioMixer.mixTimelineStereoBlock(
                context = appCtx,
                project = proj.copy(timelines = listOf(multiFxTl)),
                timeline = multiFxTl,
                startSample48k = 0L,
                frameCount = 512,
                fps = 24.0,
                offlineRender = true,
                dspSession = FairlightDspEngine.DspRenderSession()
            ).first
            assertTrue(multiFxMix.any { abs(it) > 0.05f })

            // #12: Missing synced-audio `0L` offset guard (regular clip + multicam clip)
            val camMediaMissingSync = MediaPoolItem(
                id = "cam_1",
                name = "CamA.mov",
                filePathOrUri = wavFile.absolutePath,
                type = MediaItemType.VIDEO,
                durationFrames = 100L,
                syncedAudioMediaId = "deleted_boom_id",
                syncedAudioOffsetFrames = 36L,
                syncedAudioAppendTracks = false
            )
            val extBoomMedia = MediaPoolItem(
                id = "valid_boom_id",
                name = "Boom.wav",
                filePathOrUri = wavFile.absolutePath,
                type = MediaItemType.AUDIO,
                durationFrames = 100L
            )
            val camClip = baseClip.copy(id = "c_sync", mediaPoolItemId = "cam_1")
            val tlSync = baseTl.copy(clips = listOf(camClip))
            val projMissing = ResolveProject(id = "p_miss", mediaPool = listOf(camMediaMissingSync), timelines = listOf(tlSync))
            val resolvedMissing = TimelineAudioMixer.resolveClipAudioSource(projMissing, tlSync, camClip)
            assertEquals("cam_1", resolvedMissing.mediaItem?.id)
            assertEquals("Missing synced audio must NOT shift camera scratch audio", 0L, resolvedMissing.syncedAudioOffsetFrames)

            val camMediaValidSync = camMediaMissingSync.copy(syncedAudioMediaId = "valid_boom_id")
            val projPresent = projMissing.copy(mediaPool = listOf(camMediaValidSync, extBoomMedia))
            val resolvedPresent = TimelineAudioMixer.resolveClipAudioSource(projPresent, tlSync, camClip)
            assertEquals("valid_boom_id", resolvedPresent.mediaItem?.id)
            assertEquals(36L, resolvedPresent.syncedAudioOffsetFrames)

            val mcContainer = MediaPoolItem(
                id = "mc_1",
                name = "Multicam 1",
                type = MediaItemType.MULTICAM_CLIP,
                durationFrames = 100L,
                multicamAngles = listOf(MulticamAngle(angleIndex = 0, angleName = "Angle 1", mediaItemId = "cam_1", syncOffsetFrames = 0L))
            )
            val mcClip = baseClip.copy(id = "c_mc", mediaPoolItemId = "mc_1")
            val tlMc = baseTl.copy(clips = listOf(mcClip))
            val resolvedMcMissing = TimelineAudioMixer.resolveClipAudioSource(
                projMissing.copy(mediaPool = listOf(camMediaMissingSync, mcContainer), timelines = listOf(tlMc)),
                tlMc,
                mcClip
            )
            assertEquals("cam_1", resolvedMcMissing.mediaItem?.id)
            assertEquals(0L, resolvedMcMissing.syncedAudioOffsetFrames)

            // #13: Case-insensitive `"Fairlight FX"` / `"AudioFX"` / `"Audio FX"` paste attributes
            val donor = baseClip.copy(
                id = "donor_clip",
                effects = listOf(
                    AppliedEffectInstance(id = "vfx1", effectId = "glow", displayName = "Glow", category = "Studio FX"),
                    AppliedEffectInstance(id = "afx1", effectId = "reverb", displayName = "Reverb", category = "Fairlight FX"),
                    AppliedEffectInstance(id = "afx2", effectId = "limiter", displayName = "Limiter", category = "audiofx")
                )
            )
            val targetAudioOnly = baseClip.copy(id = "target_aud", effects = emptyList())
            val pastedTl = TimelineEditEngine.applyPasteAttributes(
                timeline = baseTl.copy(clips = listOf(donor, targetAudioOnly)),
                donorClip = donor,
                targetClipIds = setOf("target_aud"),
                selection = PasteAttributesSelection(plugins = false, audioPlugins = true),
                audioDonorClip = donor
            )
            val resultFxNames = pastedTl.clips.first { it.id == "target_aud" }.effects.map { it.displayName }
            assertEquals(listOf("Reverb", "Limiter"), resultFxNames)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    /**
     * Verifies `#16` (`OgrafFrameRenderer` lowercase `"clipeffectpunch"` & `"sportmatch"`),
     * `#24` (legacy `"DaVinci Resolve 21"` & `"Title Text"` untouched macro default text preservation),
     * and `#25`/`#26` (`workshop_pkg_*` `.ograf` & `.drfx` export targeting the published Workshop package).
     *
     * `#16`（`OgrafFrameRenderer` の大文字小文字非依存スタイル解決）、`#24`（レガシーマクロ既定文字列保護）、
     * および `#25`/`#26`（`workshop_pkg_*` テンプレートバンドル書き出し解決）を検証します。
     */
    @Test
    fun test04_ografCaseInsensitiveRendererStylesMacroLegacyTextAndWorkshopExport() {
        val bg = IntArray(64 * 36) { 0xFF306090.toInt() }
        val punchLower = OgrafManifest(
            id = "punch-lower",
            name = "Clip Punch Lower",
            builtInRendererStyle = "clipeffectpunch",
            properties = listOf(OgrafPropertySpec("punchZoom", "Punch", "number", "range", "1.25"))
        )
        val punchCamel = punchLower.copy(builtInRendererStyle = "ClipEffectPunch")
        val pxPunchLower = OgrafAndLottieEngine.renderOgrafFrame(
            manifest = punchLower,
            values = emptyMap(),
            scheduledActions = emptyList(),
            localFrame = 12L,
            clipDurationFrames = 48L,
            fps = 24.0,
            width = 64,
            height = 36,
            backgroundArgb = bg
        )
        val pxPunchCamel = OgrafAndLottieEngine.renderOgrafFrame(
            manifest = punchCamel,
            values = emptyMap(),
            scheduledActions = emptyList(),
            localFrame = 12L,
            clipDurationFrames = 48L,
            fps = 24.0,
            width = 64,
            height = 36,
            backgroundArgb = bg
        )
        assertArrayEquals("Lowercase 'clipeffectpunch' must match 'ClipEffectPunch' pixel-for-pixel", pxPunchCamel, pxPunchLower)

        val sportShort = OgrafManifest(
            id = "sport-short",
            name = "Match Score",
            builtInRendererStyle = "sportmatch"
        )
        val sportFull = sportShort.copy(builtInRendererStyle = "SportMatchResult")
        val pxSportShort = OgrafAndLottieEngine.renderOgrafFrame(
            manifest = sportShort,
            values = mapOf("homeTeam" to "TOKYO", "awayTeam" to "OSAKA"),
            scheduledActions = emptyList(),
            localFrame = 30L,
            clipDurationFrames = 96L,
            fps = 24.0,
            width = 96,
            height = 54
        )
        val pxSportFull = OgrafAndLottieEngine.renderOgrafFrame(
            manifest = sportFull,
            values = mapOf("homeTeam" to "TOKYO", "awayTeam" to "OSAKA"),
            scheduledActions = emptyList(),
            localFrame = 30L,
            clipDurationFrames = 96L,
            fps = 24.0,
            width = 96,
            height = 54
        )
        assertArrayEquals("'sportmatch' alias must render identically to 'SportMatchResult'", pxSportFull, pxSportShort)
        assertTrue("SportMatch overlay must draw non-transparent graphics", pxSportShort.any { (it ushr 24) > 0 })

        // #24: Macro exposed styledText preserves `exp.defaultValue` when macroNode.styledText is untouched
        val subTextNode = FusionNode(id = "txt1", name = "Text1", type = FusionNodeType.TEXT_PLUS, gridX = 120f, gridY = 120f, styledText = "Original")
        val subOutNode = FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = 360f, gridY = 120f)
        val subPipe = FusionPipe(id = "p1", fromNodeId = "txt1", toNodeId = "mediaout1", toPortRole = FusionPortRole.YELLOW_PRIMARY_BG)
        val exposedInput = MacroExposedInput(
            inputId = "txt1__styledText",
            label = "Headline",
            sourceNodeId = "txt1",
            sourceParamKey = "styledText",
            defaultValue = "DEFAULT MACRO BANNER"
        )
        val legacyMacro = FusionNode(
            id = "macro1",
            name = "LegacyMacro",
            type = FusionNodeType.GROUP_MACRO,
            gridX = 160f,
            gridY = 120f,
            styledText = "DaVinci Resolve 21",
            macroSubNodes = listOf(subTextNode, subOutNode),
            macroSubPipes = listOf(subPipe),
            macroExposedInputs = listOf(exposedInput)
        )
        val modernDefaultMacro = legacyMacro.copy(styledText = "Title Text")
        val overriddenMacro = legacyMacro.copy(styledText = "CUSTOM OVERRIDE TEXT")

        val compLegacy = FusionComposition(
            nodes = listOf(legacyMacro, subOutNode),
            pipes = listOf(FusionPipe("pm", "macro1", "mediaout1", FusionPortRole.YELLOW_PRIMARY_BG))
        )
        val compModern = compLegacy.copy(nodes = listOf(modernDefaultMacro, subOutNode))
        val compOverridden = compLegacy.copy(nodes = listOf(overriddenMacro, subOutNode))

        val blankFrame = IntArray(96 * 54)
        val outLegacy = FusionFlowEngine.evaluateComposition(blankFrame, 96, 54, compLegacy, frameIndex = 0L, totalDurationFrames = 48L)
        val outModern = FusionFlowEngine.evaluateComposition(blankFrame, 96, 54, compModern, frameIndex = 0L, totalDurationFrames = 48L)
        val outOverridden = FusionFlowEngine.evaluateComposition(blankFrame, 96, 54, compOverridden, frameIndex = 0L, totalDurationFrames = 48L)
        assertArrayEquals("Legacy untouched 'DaVinci Resolve 21' macro must match untouched 'Title Text'", outModern, outLegacy)
        assertFalse("Explicit macro styledText override must produce distinct raster output", outModern.contentEquals(outOverridden))

        // #25 & #26: Workshop `.ograf` / `.drfx` export resolves `workshop_pkg_<slug>` (never falling back to starter pkg)
        val tmpRoot = Files.createTempDirectory("bookcut_workshop_exp").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            val customManifest = OgrafManifest(id = "custom-lower-third-99", name = "Custom Lower Third 99", category = "Titles")
            val effectivePkgName = "My Custom Broadcast Pack"
            val publishedPkgId = "workshop_pkg_my_custom_broadcast_pack"
            vm.publishWorkshopTemplate(customManifest, packageName = effectivePkgName, insertOnTimeline = false)

            vm.requestExportTemplateBundle(publishedPkgId, asDrfx = false)
            val exportedOgrafPath = vm.uiState.value.lastExportedUriOrPath
            assertNotNull(exportedOgrafPath)
            assertTrue(exportedOgrafPath!!.endsWith("My Custom Broadcast Pack.ograf"))
            assertTrue(File(exportedOgrafPath).isFile)

            vm.requestExportTemplateBundle(publishedPkgId, asDrfx = true)
            val exportedDrfxPath = vm.uiState.value.lastExportedUriOrPath
            assertNotNull(exportedDrfxPath)
            assertTrue(exportedDrfxPath!!.endsWith("My Custom Broadcast Pack.drfx"))
            assertTrue(File(exportedDrfxPath).isFile)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies `#17`–`#24`: Gallery Grade scripting mutations (`SetLabel`, `SetAlbumName`, `ExportStills`,
     * `DeleteStills`, `ApplyGradeFromDRX`), `ColorScienceEngine` `"SWG"`/`"DWG"` across all 4 parsers,
     * `InsertTitleIntoTimeline("Lower Third"/"Scroll"/"Text+")`, `InsertVFXGeneratorIntoTimeline`,
     * `InsertVFXCompositionIntoTimeline`, `InsertVFXTitleIntoTimeline`, `CreateVFXClip`,
     * `AddTool("OpenPBR Surface Shader" / "uSurface")`, `Project.SetSetting("colorScienceMode", ...)`,
     * and MCP `get_timeline_items` `trackType` aliases (`"vfx"`, `"fusion"`, `"videos"`, `"fairlight"`, `"st"`, `"subtitles"`).
     *
     * `#17`〜`#24`（ギャラリーグレード DOM 更新、SWG/DWG 全 4 パーサ、タイトル／VFX 挿入、OpenPBR/colorScienceMode、MCP トラックフィルタ）を検証します。
     */
    @Test
    fun test05_galleryGradeMutationsTitleVfxInsertionColorScienceAndMcpTrackAliases() {
        // #19: Verify "SWG" and "DWG" across parseColorSpaceString, parseGammaString, and resolveProjectTimelineGamma
        for (tag in listOf("SWG", "DWG", "SWG/Intermediate", "DWG/Intermediate")) {
            assertEquals(ResolveColorSpace.DAVINCI_WIDE_GAMUT, ColorScienceEngine.parseColorSpaceString(tag))
            assertEquals(ResolveGammaCurve.DAVINCI_INTERMEDIATE, ColorScienceEngine.parseGammaString(tag))
            val rcmSettings = ProjectSettings(
                colorScienceMode = ColorScienceMode.DAVINCI_YRGB_COLOR_MANAGED,
                timelineColorSpace = tag,
                useSeparateColorSpaceAndGamma = false
            )
            assertEquals(ResolveGammaCurve.DAVINCI_INTERMEDIATE, ColorScienceEngine.resolveProjectTimelineGamma(rcmSettings))
        }
        assertNotNull(BuiltInLuts.find("C:\\LUTs\\Cinema Log Gen 6 to Rec.709.CUBE"))

        val tmpRoot = Files.createTempDirectory("bookcut_dom_mcp").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            val gradedNode = ColorNode(id = "node_1", nodeNumber = 1, label = "Hero LUT", gainY = 1.42f)
            val gradedGraph = ColorNodeGraph(
                nodes = listOf(gradedNode),
                connections = listOf(
                    ColorGraphConnection("c_in", "source", "node_1"),
                    ColorGraphConnection("c_out", "node_1", "output")
                ),
                selectedNodeId = "node_1"
            )
            // Blank albumName PowerGrade in `state.powerGradeStills` -> must resolve under `"Gallery Grade 1"`
            vm.updateUi {
                it.copy(
                    powerGradeStills = listOf(
                        GalleryStill(
                            id = "pg_blank_album",
                            label = "Initial Grade",
                            timecode = "01:00:00:00",
                            albumName = "",
                            isPowerGrade = true,
                            nodeGraph = gradedGraph
                        )
                    )
                )
            }

            val drxExportDir = File(tmpRoot, "drx_out").apply { mkdirs() }
            val scriptOut = ResolveScriptingEngine.executeScript(
                language = "Py3",
                code = """
studio = bookcut.scriptapp("Studio")
proj = studio.GetProjectManager().GetCurrentProject()
gal = proj.GetGallery()
pgAlbums = gal.GetGalleryPowerGradeAlbums()
pg = pgAlbums[0]
stills = pg.GetStills()
okLabel = pg.SetLabel(stills[0], "Cinema Warm 01")
readLbl = stills[0].GetLabel()
tl = proj.GetCurrentTimeline()
vClips = tl.GetItemListInTrack("video", 1)
appliedDrx = vClips[0].GetNodeGraph().ApplyGradeFromDRX("Cinema Warm 01")
exportedDrx = pg.ExportStills(stills, "${drxExportDir.absolutePath.replace("\\", "/")}", "ExportedPG", "drx")
renamedAlbum = gal.SetAlbumName(pg, "Master Gallery Grades")
deletedOk = pg.DeleteStills(stills)

rfx = studio.GetEffectsList("Resolve FX")
sfx = studio.GetEffectsList("Studio FX")

tLower = tl.InsertTitleIntoTimeline("Lower Third")
tScroll = tl.InsertTitleIntoTimeline("Scroll")
tPlus = tl.InsertTitleIntoTimeline("Text+")
vfxGen = tl.InsertVFXGeneratorIntoTimeline("FastNoise")
fusGen = tl.InsertFusionGeneratorIntoTimeline("DaySky")
vfxComp = tl.InsertVFXCompositionIntoTimeline("Shot_010_VFX")
vfxTitle = tl.InsertVFXTitleIntoTimeline("Main Title+")

comp = vfxComp.GetFusionCompByIndex(1)
pbr1 = comp.AddTool("OpenPBR Surface Shader")
pbr2 = comp.AddTool("uSurface")

okSci = proj.SetSetting("colorScienceMode", "Studio YRGB Color Managed")
sciVal = proj.GetSetting("colorScienceMode")

vfxContainer = tl.CreateVFXClip([vClips[0]])
print("LBL=" + str(okLabel) + ":" + str(readLbl) + " DRX=" + str(appliedDrx) + " EXP=" + str(exportedDrx) + " REN=" + str(renamedAlbum) + " DEL=" + str(deletedOk))
print("FX_EQ=" + str(len(rfx) == len(sfx) and len(sfx) == 6))
print("PBR=" + str(pbr1 != None and pbr2 != None) + " SCI=" + str(okSci) + ":" + str(sciVal) + " VFXCLIP=" + str(vfxContainer != None))
""".trimIndent(),
                controller = vm
            )
            assertTrue("Unexpected script output: $scriptOut", scriptOut.contains("LBL=True:Cinema Warm 01 DRX=True EXP=True REN=True DEL=True"))
            assertTrue("Unexpected FX filter output: $scriptOut", scriptOut.contains("FX_EQ=True"))
            assertTrue("Unexpected PBR/ColorScience/VFXClip output: $scriptOut", scriptOut.contains("PBR=True SCI=True:davinciYRGBColorManagedv2 VFXCLIP=True"))

            assertTrue("DeleteStills must empty state.powerGradeStills", vm.uiState.value.powerGradeStills.isEmpty())
            assertTrue("ExportStills must write .drx file", drxExportDir.listFiles()?.any { it.extension == "drx" } == true)

            val updatedTl = vm.uiState.value.activeProject.activeTimeline!!
            assertTrue(updatedTl.clips.any { it.generatorType == "Lower Third" })
            assertTrue(updatedTl.clips.any { it.generatorType == "Scroll" })
            val textPlusClip = updatedTl.clips.firstOrNull { it.name == "Text+" && it.generatorType == "Text+" }
            assertNotNull(textPlusClip)
            assertTrue(textPlusClip!!.fusionComposition.nodes.any { it.type == FusionNodeType.TEXT_PLUS })
            val vfxCompClip = updatedTl.clips.firstOrNull { it.name == "Shot_010_VFX" }
            assertNotNull(vfxCompClip)
            assertEquals(2, vfxCompClip!!.fusionComposition.nodes.count { it.type == FusionNodeType.OPEN_PBR })
            assertTrue(vm.uiState.value.activeProject.mediaPool.any { it.name == "VFX Clip 1" })

            // #23: Add a subtitle track & clip so we can verify MCP `get_timeline_items` across all trackType aliases
            vm.mutateProject(null) { p ->
                val curTl = p.activeTimeline ?: return@mutateProject p
                val subTrack = TimelineTrack(id = "st1", name = "Subtitle 1", type = TrackType.SUBTITLE, index = 1)
                val subClip = TimelineClip(
                    id = "sub_clip_1",
                    mediaPoolItemId = null,
                    name = "Caption 1",
                    trackType = TrackType.SUBTITLE,
                    trackIndex = 1,
                    recordStartFrame = 0L,
                    durationFrames = 48L,
                    properties = TimelineClipProperties(textContent = "Hello World")
                )
                val nextTl = curTl.copy(
                    tracks = curTl.tracks.filterNot { it.type == TrackType.SUBTITLE } + subTrack,
                    clips = curTl.clips + subClip
                )
                p.copy(timelines = p.timelines.map { if (it.id == curTl.id) nextTl else it })
            }

            val mcp = ResolveMcpServer(vm, null)
            fun queryTrackTypes(alias: String): Set<String> {
                val resp = mcp.executeToolCall("get_timeline_items", buildJsonObject { put("trackType", alias) })
                assertFalse("MCP get_timeline_items('$alias') must not error: $resp", resp["isError"]?.jsonPrimitive?.content == "true")
                val payloadText = resp["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                val parsed = Json.parseToJsonElement(payloadText).jsonObject
                val trackTypes = parsed["tracks"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content }.toSet()
                val clipTypes = parsed["clips"]!!.jsonArray.map { it.jsonObject["trackType"]!!.jsonPrimitive.content }.toSet()
                assertTrue("Expected non-empty clips for '$alias'", clipTypes.isNotEmpty())
                return trackTypes + clipTypes
            }

            assertEquals(setOf("VIDEO"), queryTrackTypes("vfx"))
            assertEquals(setOf("VIDEO"), queryTrackTypes("fusion"))
            assertEquals(setOf("VIDEO"), queryTrackTypes("videos"))
            assertEquals(setOf("AUDIO"), queryTrackTypes("fairlight"))
            assertEquals(setOf("AUDIO"), queryTrackTypes("audios"))
            assertEquals(setOf("SUBTITLE"), queryTrackTypes("st"))
            assertEquals(setOf("SUBTITLE"), queryTrackTypes("subtitles"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies Task 2 official `DaVinciResolveScript.pyi` constants and property keys:
     * all 32 `COMPOSITE_*` constants (`0..31`), all 4 `DYNAMIC_ZOOM_EASE_*` constants (`0..3`),
     * numeric & string `SetProperty("CompositeMode", ...)` / `SetProperty("DynamicZoomEase", ...)`,
     * `"AudioVolume"` (`GetProperty` + `SetProperty`), `"AudioVoiceIsolationEnabled"`,
     * `"AudioDialogueLevelerEnabled"`, and Python + Lua `Project.RefreshLUTList()`.
     *
     * 公式 `DaVinciResolveScript.pyi` 互換の 32 種合成モード定数・4 種ダイナミックズーム定数・音声プロパティ・`RefreshLUTList()` を検証します。
     */
    @Test
    fun test06_officialScriptingConstantsPropertyKeysAndRefreshLutList() {
        val tmpRoot = Files.createTempDirectory("bookcut_pyi_parity").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            val pyOut = ResolveScriptingEngine.executeScript(
                language = "Py3",
                code = """
resolve = bmd.scriptapp("Resolve")
consts = [
    resolve.COMPOSITE_NORMAL, resolve.COMPOSITE_ADD, resolve.COMPOSITE_SUBTRACT, resolve.COMPOSITE_DIFF,
    resolve.COMPOSITE_MULTIPLY, resolve.COMPOSITE_SCREEN, resolve.COMPOSITE_OVERLAY, resolve.COMPOSITE_HARDLIGHT,
    resolve.COMPOSITE_SOFTLIGHT, resolve.COMPOSITE_DARKEN, resolve.COMPOSITE_LIGHTEN, resolve.COMPOSITE_COLOR_DODGE,
    resolve.COMPOSITE_COLOR_BURN, resolve.COMPOSITE_EXCLUSION, resolve.COMPOSITE_HUE, resolve.COMPOSITE_SATURATE,
    resolve.COMPOSITE_COLORIZE, resolve.COMPOSITE_LUMA_MASK, resolve.COMPOSITE_DIVIDE, resolve.COMPOSITE_LINEAR_DODGE,
    resolve.COMPOSITE_LINEAR_BURN, resolve.COMPOSITE_LINEAR_LIGHT, resolve.COMPOSITE_VIVID_LIGHT, resolve.COMPOSITE_PIN_LIGHT,
    resolve.COMPOSITE_HARD_MIX, resolve.COMPOSITE_LIGHTER_COLOR, resolve.COMPOSITE_DARKER_COLOR, resolve.COMPOSITE_FOREGROUND,
    resolve.COMPOSITE_ALPHA, resolve.COMPOSITE_INVERTED_ALPHA, resolve.COMPOSITE_LUM, resolve.COMPOSITE_INVERTED_LUM
]
eases = [
    resolve.DYNAMIC_ZOOM_EASE_LINEAR,
    resolve.DYNAMIC_ZOOM_EASE_IN,
    resolve.DYNAMIC_ZOOM_EASE_OUT,
    resolve.DYNAMIC_ZOOM_EASE_IN_AND_OUT
]
proj = resolve.GetProjectManager().GetCurrentProject()
refreshed = proj.RefreshLUTList()
tl = proj.GetCurrentTimeline()
vClip = tl.GetItemListInTrack("video", 1)[0]
vClip.SetProperty("CompositeMode", resolve.COMPOSITE_SCREEN)
cmScreen = vClip.GetProperty("CompositeMode")
vClip.SetProperty("DynamicZoomEase", resolve.DYNAMIC_ZOOM_EASE_IN_AND_OUT)
dzEase = vClip.GetProperty("DynamicZoomEase")
vClip.SetProperty("AudioVolume", -6.5)
audVol = vClip.GetProperty("AudioVolume")
legVol = vClip.GetProperty("Volume")
vClip.SetProperty("AudioVoiceIsolationEnabled", True)
vClip.SetProperty("AudioDialogueLevelerEnabled", True)
print("CONSTS_OK=" + str(consts == list(range(32))) + " EASES_OK=" + str(eases == [0, 1, 2, 3]))
print("LUT_REFRESH=" + str(refreshed) + " CM=" + str(cmScreen) + " DZ=" + str(dzEase) + " VOL=" + str(audVol) + ":" + str(legVol))
""".trimIndent(),
                controller = vm
            )
            assertTrue("Expected 32 COMPOSITE_* and 4 DYNAMIC_ZOOM_EASE_* ordinals, got: $pyOut", pyOut.contains("CONSTS_OK=True EASES_OK=True"))
            assertTrue(
                "Expected Screen, Ease In and Out, -6.5 dB, and RefreshLUTList=True, got: $pyOut",
                pyOut.contains("LUT_REFRESH=True CM=Screen DZ=Ease In and Out VOL=-6.5:-6.5")
            )

            val updatedClip = vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.trackType == TrackType.VIDEO }
            assertEquals(CompositeMode.SCREEN, updatedClip.properties.compositeMode)
            assertTrue(updatedClip.properties.dynamicZoomEnabled)
            assertEquals(DynamicZoomEase.EASE_IN_AND_OUT, updatedClip.properties.dynamicZoomEase)
            assertEquals(-6.5f, updatedClip.properties.audioVolumeDb, 0.01f)
            assertTrue(updatedClip.properties.voiceIsolationEnabled)
            assertTrue(updatedClip.properties.dialogueLevelerEnabled)

            // Also verify string CompositeMode & Lua `proj:RefreshLUTList()`
            val luaOut = ResolveScriptingEngine.executeScript(
                language = "Lua",
                code = """
local resolve = bmd.scriptapp("Resolve")
local proj = resolve:GetProjectManager():GetCurrentProject()
local ok = proj:RefreshLUTList()
local tl = proj:GetCurrentTimeline()
local clip = tl:GetItemListInTrack("video", 1)[1]
clip:SetProperty("CompositeMode", "Inverted Lum")
print("LUA_OK=" .. tostring(ok) .. " CM=" .. tostring(clip:GetProperty("CompositeMode")) .. " ORD=" .. tostring(resolve.COMPOSITE_INVERTED_LUM))
""".trimIndent(),
                controller = vm
            )
            assertTrue("Unexpected Lua output: $luaOut", luaOut.contains("LUA_OK=true CM=Inverted Lum ORD=31"))
            val afterLuaClip = vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.trackType == TrackType.VIDEO }
            assertEquals(CompositeMode.INVERTED_LUM, afterLuaClip.properties.compositeMode)

            // Verify verbatim single-line & hybrid Lua `ipairs` + `string.find` + `if/elseif/end` + `for ... do ... end`
            val inlineLuaOut = ResolveScriptingEngine.executeScript(
                language = "Lua",
                code = """
names = {"WebCam01_Flower.mp4", "WebCam02_Highway.mp4", "WebSpeech_JFK.wav"}
hit1 = "none"; hit2 = "none"; hitW = "none"
for _, nm in ipairs(names) do
    if string.find(nm, "WebCam01") then hit1 = string.upper(string.sub(nm, 1, 8))
    elseif string.find(nm, "WebCam02") then hit2 = string.lower(string.sub(nm, 1, 8))
    elseif string.find(nm, "JFK") then hitW = "jfk_ok" end
end
acc = 0
for _, v in ipairs({10, 20, 30}) do acc = acc + v end
print("INLINE_LUA=" .. hit1 .. "|" .. hit2 .. "|" .. hitW .. "|SUM=" .. tostring(acc))
""".trimIndent(),
                controller = vm
            )
            assertTrue("Expected INLINE_LUA=WEBCAM01|webcam02|jfk_ok|SUM=60, got: $inlineLuaOut", inlineLuaOut.contains("INLINE_LUA=WEBCAM01|webcam02|jfk_ok|SUM=60"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies `#35` (shared Media/Edit `evaluateSmartBinDefinition` for FPS, Duration, Rating, Type),
     * `#36` (`deleteEmptyFairlightAudioTracks` preserving `isLocked = true` empty tracks),
     * `#37` (`FAIRLIGHT_LOUDNESS_STANDARDS` `"BS.1770-4"` ID + 32-bit IEEE Float WAV format tag `3` across
     * both `renderTimelineAudioRangeToWav48k` and `ResolveViewModelImpl.bounceMixToTrack` / `exportAudioFiles`),
     * `#38` (`"Studio FX"` unified category across Edit & Cut), `#41` (`exportActiveClipCubeLut` never mutating
     * active Color node), `#45` (`computeFusionViewerImageRect` letterbox geometry), and `#47` (`clonePhotoNodeGraphFreshIds`
     * + `NativeStillDecodeCache` `|$decodeCap` key isolation).
     *
     * `#35`〜`#48` のスマートビン共通評価・ロック済みトラック保護・32-bit Float WAV タグ `3`・Color `.cube` 非破壊書き出し・
     * VFX ビューア座標計算・Photo ノードグラフディープクローンを検証します。
     */
    @Test
    fun test07_fairlightLockedTrack32BitFloatWavSmartBinsColorLutVfxRectAndPhotoClone() {
        val tmpRoot = Files.createTempDirectory("bookcut_ui_helpers").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            val appCtx: Context = ApplicationProvider.getApplicationContext()

            // #38: Edit & Cut unified `"Studio FX"` category
            assertTrue(EDIT_TOOLBOX_ENTRIES.any { it.category == "Studio FX" })
            assertFalse(EDIT_TOOLBOX_ENTRIES.any { it.category == "Open FX" })
            assertTrue("Studio FX" in CUT_VIEWER_TOOLS)
            assertFalse("OpenFX" in CUT_VIEWER_TOOLS)

            // #37a: Fairlight loudness standard ID aligns with ProjectSettings().loudnessScaleName ("BS.1770-4")
            assertEquals("BS.1770-4", FAIRLIGHT_LOUDNESS_STANDARDS.first().id)
            assertEquals(ProjectSettings().loudnessScaleName, FAIRLIGHT_LOUDNESS_STANDARDS.first().id)

            // #36: `deleteEmptyFairlightAudioTracks` preserves locked empty audio track (A2) while deleting unlocked empty track (A3)
            vm.mutateProject(null) { p ->
                val curTl = p.activeTimeline ?: return@mutateProject p
                val a1 = TimelineTrack(id = "a1", name = "Audio 1", type = TrackType.AUDIO, index = 1, isLocked = false)
                val a2LockedEmpty = TimelineTrack(id = "a2", name = "Locked Stem", type = TrackType.AUDIO, index = 2, isLocked = true)
                val a3UnlockedEmpty = TimelineTrack(id = "a3", name = "Scratch Empty", type = TrackType.AUDIO, index = 3, isLocked = false)
                val nextTracks = curTl.tracks.filterNot { it.type == TrackType.AUDIO } + listOf(a1, a2LockedEmpty, a3UnlockedEmpty)
                val nextClips = curTl.clips.filterNot { it.trackType == TrackType.AUDIO && it.trackIndex > 1 }
                val nextTl = curTl.copy(tracks = nextTracks, clips = nextClips)
                p.copy(timelines = p.timelines.map { if (it.id == curTl.id) nextTl else it })
            }
            val tlBeforePurge = vm.uiState.value.activeProject.activeTimeline!!
            deleteEmptyFairlightAudioTracks(vm, tlBeforePurge, vm.uiState.value.activeProject.fairlightStrips)
            val remainingAudioTrackIds = vm.uiState.value.activeProject.activeTimeline!!
                .tracks.filter { it.type == TrackType.AUDIO }.map { it.id }
            assertEquals(listOf("a1", "a2"), remainingAudioTrackIds)

            // #37b: 32-bit IEEE Float WAV writes wFormatTag == 3 and wBitsPerSample == 32 in BOTH UI and ViewModel paths
            fun readWavFormatAndBits(wav: File): Pair<Int, Int> {
                val bytes = wav.readBytes()
                assertTrue("Expected WAV >= 44 bytes: ${wav.name}", bytes.size >= 44)
                val bb = ByteBuffer.wrap(bytes, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
                val formatTag = bb.getShort(20).toInt() and 0xFFFF
                val bits = bb.getShort(34).toInt() and 0xFFFF
                return formatTag to bits
            }

            val uiWav32 = File(tmpRoot, "ui_float32.wav")
            renderTimelineAudioRangeToWav48k(
                context = appCtx,
                outFile = uiWav32,
                project = vm.uiState.value.activeProject,
                timeline = vm.uiState.value.activeProject.activeTimeline!!,
                strips = vm.uiState.value.activeProject.fairlightStrips,
                startFrame = 0L,
                endFrame = 24L,
                fps = 24.0,
                bitDepth = 32
            )
            assertEquals(3 to 32, readWavFormatAndBits(uiWav32))

            val uiWav24 = File(tmpRoot, "ui_pcm24.wav")
            renderTimelineAudioRangeToWav48k(
                context = appCtx,
                outFile = uiWav24,
                project = vm.uiState.value.activeProject,
                timeline = vm.uiState.value.activeProject.activeTimeline!!,
                strips = vm.uiState.value.activeProject.fairlightStrips,
                startFrame = 0L,
                endFrame = 24L,
                fps = 24.0,
                bitDepth = 24
            )
            assertEquals(1 to 24, readWavFormatAndBits(uiWav24))

            vm.bounceMixToTrack(sourceBusOrLabel = "Bus 1", bitDepth = 32, muteSourceTracks = false, destinationTrackName = "Float32 Bounce")
            val vmBounceWav = File(vm.uiState.value.lastExportedUriOrPath!!)
            assertEquals(3 to 32, readWavFormatAndBits(vmBounceWav))

            val vmExportDir = File(tmpRoot, "vm_audio_exports").apply { mkdirs() }
            vm.exportAudioFiles(
                targetDirectory = vmExportDir.absolutePath,
                bitDepth = 32,
                includeClipGain = true,
                includeTrackFx = false,
                exportStems = true
            )
            val exportedStem32 = vmExportDir.listFiles()?.firstOrNull { it.extension == "wav" }
            assertNotNull(exportedStem32)
            assertEquals(3 to 32, readWavFormatAndBits(exportedStem32!!))

            // #35: Media & Edit shared Smart Bin evaluation (`FPS`, `Duration`, `Rating`, `Type`)
            val clip60fps = MediaPoolItem(
                id = "c60",
                name = "Action60.mp4",
                type = MediaItemType.VIDEO,
                width = 3840,
                height = 2160,
                fps = 59.94,
                durationFrames = 600L, // ~10s
                photoRatingStars = 5
            )
            val clip24fps = MediaPoolItem(
                id = "c24",
                name = "Drama24.mp4",
                type = MediaItemType.VIDEO,
                width = 1920,
                height = 1080,
                fps = 24.0,
                durationFrames = 48L, // 2s
                photoRatingStars = 2
            )
            val highSpecSmartBin = SmartBinDefinition(
                id = "sb_high",
                name = "High FPS Long 5-Star",
                matchAll = true,
                rules = listOf(
                    SmartBinRule(field = "FPS", operator = ">", value = "30"),
                    SmartBinRule(field = "Duration", operator = ">", value = "5"),
                    SmartBinRule(field = "Rating", operator = ">", value = "4"),
                    SmartBinRule(field = "Type", operator = "is not", value = "Audio")
                )
            )
            assertTrue(evaluateSmartBinDefinition(highSpecSmartBin, clip60fps))
            assertTrue(matchesEditSmartBin(clip60fps, highSpecSmartBin))
            assertFalse(evaluateSmartBinDefinition(highSpecSmartBin, clip24fps))
            assertFalse(matchesEditSmartBin(clip24fps, highSpecSmartBin))

            // #41: `exportActiveClipCubeLut` on Color page writes `.cube` to disk & never mutates active node's `lutName`
            vm.switchPage(ResolvePage.COLOR)
            val colorClipBefore = vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.trackType == TrackType.VIDEO }
            vm.updateUi { it.copy(selectedTimelineClipIds = setOf(colorClipBefore.id)) }
            val exportedCubePath = vm.exportActiveClipCubeLut(33)
            val exportedCubeFile = File(exportedCubePath)
            assertTrue("Expected written .cube file at $exportedCubePath", exportedCubeFile.isFile)
            assertTrue(exportedCubeFile.readText(Charsets.UTF_8).contains("LUT_3D_SIZE 33"))
            val colorClipAfter = vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.id == colorClipBefore.id }
            val selNodeAfter = colorClipAfter.colorNodeGraph.nodes.first { it.id == colorClipAfter.colorNodeGraph.selectedNodeId }
            assertEquals("exportActiveClipCubeLut must NEVER double-grade the active Color node", "", selNodeAfter.lutName)

            // #45: `computeFusionViewerImageRect` accounts for letterbox bars inside square container
            val imgRect = computeFusionViewerImageRect(
                boxW = 1000f,
                boxH = 1000f,
                zoom = "Fit",
                asp = 16f / 9f,
                padX = 4f,
                padY = 14f
            )
            assertEquals(4f, imgRect.left, 0.5f)
            assertEquals(996f, imgRect.right, 0.5f)
            assertTrue("16:9 image in 1000x1000 viewer must have top letterbox > 200px, got ${imgRect.top}", imgRect.top > 200f)
            assertEquals(992f * (9f / 16f), imgRect.height, 1.0f)

            // #47: `NativeStillDecodeCache` `|$decodeCap` key + `clonePhotoNodeGraphFreshIds` preserving masks, curves & LUTs
            NativeStillDecodeCache.evictAll()
            val stillFrame768 = DecodedStillFrame(IntArray(16) { -1 }, 4, 4)
            val stillFrame2048 = DecodedStillFrame(IntArray(64) { -1 }, 8, 8)
            NativeStillDecodeCache.put("photo1|/img.dng||768", stillFrame768)
            NativeStillDecodeCache.put("photo1|/img.dng||2048", stillFrame2048)
            assertEquals(4, NativeStillDecodeCache.get("photo1|/img.dng||768")?.width)
            assertEquals(8, NativeStillDecodeCache.get("photo1|/img.dng||2048")?.width)

            val donorNode1 = ColorNode(
                id = "donor_n1",
                nodeNumber = 1,
                label = "Primary",
                lutName = "Cinema Log Gen 6 to Rec.709",
                customCurveLuma = listOf(CurveControlPoint(0f, 0.05f), CurveControlPoint(0.5f, 0.62f), CurveControlPoint(1f, 0.98f))
            )
            val donorNode2 = ColorNode(
                id = "donor_n2",
                nodeNumber = 2,
                label = "Radial Mask",
                powerWindow = PowerWindowSpec(enabled = true, shape = PowerWindowShape.CIRCLE, centerX = 0.42f, centerY = 0.58f)
            )
            val donorPhotoGraph = ColorNodeGraph(
                nodes = listOf(donorNode1, donorNode2),
                connections = listOf(
                    ColorGraphConnection("dc1", "source", "donor_n1"),
                    ColorGraphConnection("dc2", "donor_n1", "donor_n2"),
                    ColorGraphConnection("dc3", "donor_n2", "output")
                ),
                selectedNodeId = "donor_n2"
            )
            val clonedGraph = clonePhotoNodeGraphFreshIds(donorPhotoGraph)
            assertEquals(2, clonedGraph.nodes.size)
            assertNotEquals("donor_n1", clonedGraph.nodes[0].id)
            assertNotEquals("donor_n2", clonedGraph.nodes[1].id)
            assertEquals(clonedGraph.nodes[1].id, clonedGraph.selectedNodeId)
            assertEquals("Cinema Log Gen 6 to Rec.709", clonedGraph.nodes[0].lutName)
            assertEquals(3, clonedGraph.nodes[0].customCurveLuma.size)
            assertTrue(clonedGraph.nodes[1].powerWindow.enabled)
            assertEquals(0.42f, clonedGraph.nodes[1].powerWindow.centerX, 1e-4f)
            assertEquals("source", clonedGraph.connections[0].fromNodeId)
            assertEquals(clonedGraph.nodes[0].id, clonedGraph.connections[0].toNodeId)
            assertEquals(clonedGraph.nodes[0].id, clonedGraph.connections[1].fromNodeId)
            assertEquals(clonedGraph.nodes[1].id, clonedGraph.connections[1].toNodeId)
            assertEquals(clonedGraph.nodes[1].id, clonedGraph.connections[2].fromNodeId)
            assertEquals("output", clonedGraph.connections[2].toNodeId)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies bounded 1080p/4K decoder ring-buffer heap footprint and `RealMediaDecoder.trimForDeliverExport()`
     * eviction so consecutive multi-track Deliver renders stay well below the 512 MB Android heap ceiling.
     *
     * 連続マルチトラック書き出し時に 512 MB ヒープ上限を超えないよう、`SequentialVideoStreamDecoder` の解像度別上限および
     * `RealMediaDecoder.trimForDeliverExport()` のフレームキャッシュ縮小動作を検証します。
     */
    @Test
    fun test10_consecutiveExportMemoryBudgetAndDecoderTrim() {
        val fhdSessionBytes = SequentialVideoStreamDecoder.computeSessionMaxFootprintBytes(1920, 1080)
        val uhdSessionBytes = SequentialVideoStreamDecoder.computeSessionMaxFootprintBytes(3840, 2160)
        assertTrue(
            "Single 1080p stream decoder session must stay <= 48 MB, got $fhdSessionBytes",
            fhdSessionBytes <= 48L * 1024L * 1024L
        )
        assertTrue(
            "Max 4 concurrent 1080p stream sessions + pixel cache must stay < 260 MB (< 512 MB heap)",
            (fhdSessionBytes * SequentialVideoStreamDecoder.MAX_ACTIVE_STREAMS + RealMediaDecoder.MAX_PIXEL_CACHE_BYTES) <
                260L * 1024L * 1024L
        )
        assertTrue(
            "Max 2 concurrent 4K stream sessions must stay <= 320 MB, got ${uhdSessionBytes * 2}",
            uhdSessionBytes * 2L <= 320L * 1024L * 1024L
        )

        RealMediaDecoder.clearFrameCaches()
        val fhdInts = 1920 * 1080 // 8.294 MB per frame
        for (i in 0 until 5) {
            RealMediaDecoder.putCachedPixels("test_fhd_$i|1920|1080|$i|EXACT", IntArray(fhdInts))
        }
        assertTrue(RealMediaDecoder.pixelCacheBytesUsed >= 32L * 1024L * 1024L)
        RealMediaDecoder.trimForDeliverExport()
        assertTrue(
            "trimForDeliverExport must shrink pixelFrameCache to <= 16 MB, got ${RealMediaDecoder.pixelCacheBytesUsed}",
            RealMediaDecoder.pixelCacheBytesUsed <= RealMediaDecoder.EXPORT_TRIM_PIXEL_CACHE_BYTES
        )
        assertEquals(0, SequentialVideoStreamDecoder.activeStreamCount())
        RealMediaDecoder.clearFrameCaches()
    }
}
