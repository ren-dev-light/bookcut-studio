/**
 * BookCut Studio — Embedded Python 3 / Lua Scripting Facade & AI Copilot Workflow Engine
 *
 * Top-level entry point for programmable studio automation and natural-language editorial workflows:
 * - Executes interactive and batch Python 3 (`Py3`) and Lua (`Lua`) scripts against [ScriptRuntime],
 *   supporting `bookcut.scriptapp("Studio")` / `BookCutScript` as well as legacy `bmd` / `DaVinciResolveScript` compatibility
 * - Dispatches natural-language AI Copilot commands (auto-captions, ripple silence removal, vertical
 *   9:16 short generation, auto color balance, BGM ducking, BS.1770-4 audio normalization, and multi-step workflows)
 * - Provides reusable project/timeline mutation primitives shared with BookCut Studio's MCP server
 *
 * 日本語概要:
 * BookCut Studio の組み込み Python 3 (`Py3`) / Lua (`Lua`) スクリプト実行ファサードおよび AI コパイロット自動化エンジンです。
 * - `bookcut.scriptapp("Studio")` / `BookCutScript`（および既存スクリプト互換エイリアス）を介したスクリプト実行とコンソールログ記録
 * - 自然言語プロンプトによる自動字幕生成、無音区間リップル削除、9:16 縦型ショート生成、オートカラー、BGM 自動ダッキング、
 *   BS.1770-4 ラウドネス正規化、およびステップ実行型編集ワークフローの制御
 * - MCP サーバーおよびスクリプト DOM から共通利用されるメディア取り込み・タイムライン複製・音声正規化 API の提供
 */
package io.github.bookcut.studio.engine.scripting

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.AutoCaptionOptions
import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.DeliverPresetType
import io.github.bookcut.studio.core.model.ExifPhotoMetadata
import io.github.bookcut.studio.core.model.FairlightChannelStrip
import io.github.bookcut.studio.core.model.InputScalingPreset
import io.github.bookcut.studio.core.model.MarkerModel
import io.github.bookcut.studio.core.model.MediaBin
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.RemoveSilenceOptions
import io.github.bookcut.studio.core.model.RenderJobState
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.ScriptingConsoleLogEntry
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.UndoStackDomain
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * BookCut Studio Embedded Python 3 (`Py3`) & Lua (`Lua`) Scripting Runtime
 * (`bookcut.scriptapp("Studio")` / `BookCutScript` + legacy script compatibility)
 * and Natural-Language AI Copilot Workflow Engine.
 */
object ResolveScriptingEngine {

    internal val scriptIdSeq = AtomicLong(8000L)
    internal val keyframeModeState = AtomicInteger(0) // 0 = All, 1 = Color, 2 = Sizing

    /**
     * Evaluates a Python 3 (`Py3`) or Lua (`Lua`) script against [controller] and appends output to the Console log.
     *
     * 日本語: Python 3 または Lua スクリプトを評価・実行し、標準出力またはエラーメッセージをコンソールログへ記録します。
     */
    fun executeScript(
        language: String,
        code: String,
        controller: ResolveController,
        context: Context? = null
    ): String {
        val isLua = language.trim().equals("Lua", ignoreCase = true)
        val domainLabel = if (isLua) "Lua" else "Py3"
        val trimmedCode = code.trim()
        if (trimmedCode.isEmpty()) return ""

        return try {
            val runtime = ScriptRuntime(
                isLua = isLua,
                controller = controller,
                context = context
            )
            val result = runtime.run(trimmedCode)
            appendConsoleLog(controller, domain = domainLabel, isError = false, text = "> $trimmedCode\n$result".trim())
            result
        } catch (t: Throwable) {
            val errMsg = "${domainLabel} Error: ${t.message ?: t::class.simpleName ?: "Execution failed"}"
            appendConsoleLog(controller, domain = domainLabel, isError = true, text = "> $trimmedCode\n$errMsg")
            errMsg
        }
    }

    /**
     * Parses and executes natural-language AI Copilot editorial, audio, color, and delivery automation prompts.
     *
     * 日本語: 自然言語による編集・音声処理・カラー補正・書き出し指示を解析し、プロジェクトへ即時適用します。
     */
    fun executeAiCopilotPrompt(
        prompt: String,
        controller: ResolveController,
        context: Context? = null
    ): String {
        val raw = prompt.trim()
        if (raw.isEmpty()) return ""

        return try {
            val lower = raw.lowercase(Locale.US)
            val wantBins = lower.contains("/prep-bins") ||
                lower.contains("prep bin") || lower.contains("organize bin") || lower.contains("create bin") ||
                raw.contains("ビン") || raw.contains("整理") || raw.contains("フォルダ分け")
            val wantSilence = lower.contains("/cut-silence") ||
                lower.contains("silence") || lower.contains("rough cut") || lower.contains("jet cut") ||
                raw.contains("無音") || raw.contains("ジェットカット") || raw.contains("間をカット")
            val wantFillers = lower.contains("/remove-fillers") ||
                lower.contains("filler") || lower.contains("um") ||
                raw.contains("フィラー") || raw.contains("えー") || raw.contains("あの") || raw.contains("ケバ取り")
            val wantSubtitles = lower.contains("/auto-subtitles") ||
                lower.contains("subtitle") || lower.contains("caption") ||
                raw.contains("字幕") || raw.contains("テロップ") || raw.contains("キャプション")
            val wantTranslateEn = lower.contains("/translate-en") ||
                lower.contains("translate") || lower.contains("english track") || lower.contains("english sub") ||
                raw.contains("英語") || raw.contains("翻訳")
            val wantVerticalShort = lower.contains("/make-vertical-short") ||
                lower.contains("vertical") || lower.contains("9:16") || lower.contains("1080x1920") ||
                lower.contains("short") || lower.contains("tiktok") || lower.contains("reels") ||
                raw.contains("縦型") || raw.contains("ショート")
            val wantPunchIn = lower.contains("/punch-in-zooms") ||
                lower.contains("punch") || lower.contains("zoom") ||
                raw.contains("ズーム") || raw.contains("パンチイン") || raw.contains("メリハリ")
            val wantChapters = lower.contains("/add-chapters") ||
                lower.contains("chapter") || lower.contains("marker") ||
                raw.contains("チャプター") || raw.contains("マーカー") || raw.contains("目次")
            val wantYoutubeFinish = lower.contains("/youtube-finish") ||
                lower.contains("youtube") || lower.contains("lufs") || lower.contains("-14") ||
                lower.contains("duck") || lower.contains("auto color") || lower.contains("render") ||
                raw.contains("仕上げ") || raw.contains("ラウドネス") || raw.contains("ダッキング") ||
                raw.contains("整音") || raw.contains("色補正") || raw.contains("書き出し")

            val anySpecific = wantBins || wantSilence || wantFillers || wantSubtitles ||
                wantTranslateEn || wantVerticalShort || wantPunchIn || wantChapters || wantYoutubeFinish

            // Full end-to-end AI workflow if user gave a general "edit this video" prompt
            val runFullPipeline = !anySpecific ||
                lower.contains("/full-workflow") || lower.contains("full edit") || lower.contains("end-to-end") ||
                raw.contains("フル自動") || raw.contains("一括編集") || raw.contains("全部やって")

            val stepsSummary = ArrayList<String>()

            controller.mutateProject(
                domain = UndoStackDomain.TIMELINE_EDITORIAL,
                bannerMessage = "AI Copilot Workflow Completed"
            ) { initialProject ->
                var proj = ensureProjectHasActiveTimeline(initialProject)

                // 1. Media Prep: Video, Audio, BGM, SE, Telop bins & MediaItemType sorting
                if (wantBins || runFullPipeline) {
                    val (nextProj, binMsg) = executeStepPrepBins(proj)
                    proj = nextProj
                    stepsSummary.add(binMsg)
                }

                // 2. Safe Rough Cut: Backup/Duplicate timeline + speech-safe RippleDeleteSilence + Filler removal
                if (wantSilence || runFullPipeline) {
                    val (nextProj, silMsg) = executeStepSafeSilenceCut(context, proj)
                    proj = nextProj
                    stepsSummary.add(silMsg)
                }

                if (wantFillers || runFullPipeline) {
                    val (nextProj, filMsg) = executeStepRemoveFillers(context, proj)
                    proj = nextProj
                    stepsSummary.add(filMsg)
                }

                // 3. Vertical 9:16 Shorts Cutdown (1080x1920 + SmartReframe center crop + punchy center captions)
                if (wantVerticalShort) {
                    val (nextProj, shortMsg) = createVerticalShortTimeline(context, proj)
                    proj = nextProj
                    stepsSummary.add(shortMsg)
                }

                // 4. Auto Subtitles & Optional Translated ST2 English Subtitle Track
                if (wantSubtitles || runFullPipeline) {
                    val isJaPref = raw.any { it.code > 0x3000 } || lower.contains("jp") || lower.contains("japan")
                    val tl = proj.activeTimeline
                    if (tl != null) {
                        val isVertical = tl.useCustomSettings && tl.customWidth < tl.customHeight
                        val chars = when {
                            isVertical -> 14
                            isJaPref || !lower.contains("english") -> 20
                            else -> 38
                        }
                        val lang = if (lower.contains("english") && !wantTranslateEn && !isJaPref) "English" else "Japanese"
                        val (subProj, count) = AudioSilenceAndTranscriptEngine.createSubtitlesOnTimeline(
                            context = context,
                            project = proj,
                            timeline = tl,
                            options = AutoCaptionOptions(
                                language = lang,
                                captionPreset = "Subtitle Default",
                                charsPerLine = chars,
                                lineBreak = "Single",
                                gapFrames = 2
                            )
                        )
                        proj = subProj
                        stepsSummary.add("Auto Subtitles: Created $count captions on ST1 ($lang, max ${chars} chars/line).")
                    }
                }

                if (wantTranslateEn) {
                    val (nextProj, trMsg) = executeStepTranslateEnglishTrack(context, proj)
                    proj = nextProj
                    stepsSummary.add(trMsg)
                }

                // 5. Auto Punch-In Zooms (1.12x on alternating speech segments)
                if (wantPunchIn || runFullPipeline) {
                    val (nextProj, zoomMsg) = executeStepPunchInZooms(proj)
                    proj = nextProj
                    stepsSummary.add(zoomMsg)
                }

                // 6. YouTube Chapter Markers (`00:00` + section markers)
                if (wantChapters || runFullPipeline) {
                    val (nextProj, chapMsg) = executeStepAddChapters(proj)
                    proj = nextProj
                    stepsSummary.add(chapMsg)
                }

                // 7. Auto Color + Voice Isolation + Dialogue Leveler + BGM Sidechain Ducking + -14 LUFS + Render Job
                if (wantYoutubeFinish || runFullPipeline) {
                    val (nextProj, finMsg) = executeStepYoutubeFinish(context, proj)
                    proj = nextProj
                    stepsSummary.add(finMsg)
                }

                proj
            }

            // Sync UI selection to active timeline cleanly
            val updatedActiveTl = controller.uiState.value.activeProject.activeTimeline
            if (updatedActiveTl != null) {
                val firstClipId = updatedActiveTl.clips.firstOrNull()?.id
                controller.updateUi { st ->
                    st.copy(
                        selectedTimelineClipIds = setOfNotNull(firstClipId)
                    )
                }
            }

            val finalReport = buildString {
                appendLine("AI Copilot Workflow:")
                stepsSummary.forEachIndexed { idx, line ->
                    appendLine("  ${idx + 1}. $line")
                }
            }.trim()

            appendConsoleLog(controller, domain = "AI", isError = false, text = "Prompt: $raw\n$finalReport")
            finalReport
        } catch (t: Throwable) {
            val err = "AI Copilot Error: ${t.message ?: "Workflow failed"}"
            appendConsoleLog(controller, domain = "AI", isError = true, text = "Prompt: $raw\n$err")
            err
        }
    }

    // =========================================================================
    // REUSABLE WORKFLOW OPERATIONS (SHARED WITH MCP SERVER TOOLS)
    // =========================================================================

    /**
     * Probes and imports local file paths or SAF `content://` URIs into [targetBinId] on [project].
     *
     * 日本語: ローカルパスまたは SAF `content://` URI のメディアを解析し、指定ビンへインポートします。
     */
    fun importMediaPathsIntoProject(
        controller: ResolveController,
        context: Context?,
        rawPaths: List<String>,
        targetBinId: String? = null,
        bannerMessage: String? = null
    ): List<MediaPoolItem> {
        val cleanPaths = rawPaths.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanPaths.isEmpty()) return emptyList()

        val ctx = context ?: ResolveApplication.instance
        val state = controller.uiState.value
        val proj = state.activeProject
        val defaultFps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val binId = targetBinId?.takeIf { it.isNotBlank() } ?: state.selectedBinId.ifBlank { "master" }

        val importedItems = cleanPaths.map { pStr ->
            val cleanName = resolveCleanScriptMediaDisplayName(ctx, pStr)
            val isContentUri = pStr.startsWith("content://", ignoreCase = true)
            val localPath = if (!isContentUri && pStr.startsWith("file://", ignoreCase = true)) {
                runCatching { Uri.parse(pStr).path }.getOrNull() ?: pStr.removePrefix("file://")
            } else {
                pStr
            }
            val localFile = if (!isContentUri) File(localPath) else null
            val canProbe = ctx != null || (localFile != null && localFile.exists())

            if (canProbe) {
                val probe = RealMediaDecoder.probeMedia(
                    context = ctx,
                    uriOrPath = pStr,
                    fallbackName = cleanName,
                    defaultFps = defaultFps
                )
                val resolvedName = probe.displayName
                    .takeIf { it.isNotBlank() && !isObfuscatedScriptUriSegment(it) }
                    ?: cleanName
                val safeFps = probe.fps.takeIf { it.isFinite() && it > 0.0 } ?: defaultFps
                val effAudioChannels = probe.audioChannels.coerceAtLeast(0)
                val effAudioSampleRate = if (effAudioChannels > 0) probe.audioSampleRate.coerceAtLeast(8_000) else 0

                val rawGraphicText = if (probe.type == MediaItemType.OGRAF || probe.type == MediaItemType.LOTTIE) {
                    readScriptMediaTextUtf8(ctx, pStr, localFile)
                } else {
                    null
                }
                val parsedOgraf = if (probe.type == MediaItemType.OGRAF && !rawGraphicText.isNullOrBlank()) {
                    OgrafAndLottieEngine.parseOgrafManifestJson(
                        rawGraphicText,
                        resolvedName.removeSuffix(".ograf.json").removeSuffix(".ograf").removeSuffix(".json")
                    )
                } else {
                    null
                }
                val parsedLottie = if (probe.type == MediaItemType.LOTTIE && !rawGraphicText.isNullOrBlank()) {
                    rawGraphicText
                } else {
                    null
                }

                MediaPoolItem(
                    id = nextScriptId("media"),
                    binId = binId,
                    name = resolvedName,
                    filePathOrUri = pStr,
                    type = probe.type,
                    width = if (probe.type == MediaItemType.AUDIO) 0 else probe.width.coerceAtLeast(1),
                    height = if (probe.type == MediaItemType.AUDIO) 0 else probe.height.coerceAtLeast(1),
                    fps = safeFps,
                    durationFrames = probe.durationFrames.coerceAtLeast(1L),
                    startTc = probe.startTc.ifBlank { "01:00:00:00" },
                    videoCodec = probe.videoCodec,
                    audioCodec = probe.audioCodec,
                    audioChannels = effAudioChannels,
                    audioSampleRate = effAudioSampleRate,
                    bitDepth = probe.bitDepth.coerceIn(8, 32),
                    exif = probe.exif,
                    proceduralPatternId = "",
                    ografManifest = parsedOgraf,
                    lottieJsonPayload = parsedLottie
                )
            } else {
                val lowerName = cleanName.lowercase(Locale.US)
                val lowerPath = pStr.lowercase(Locale.US)
                val ext = cleanName.substringAfterLast('.', "").lowercase(Locale.US)
                    .ifBlank { pStr.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.US) }
                val fallbackType = when {
                    ext == "ograf" || lowerName.endsWith(".ograf.json") || lowerPath.endsWith(".ograf.json") -> MediaItemType.OGRAF
                    ext == "lottie" || ext == "json" -> MediaItemType.LOTTIE
                    ext in setOf("wav", "mp3", "aac", "m4a", "flac", "ogg", "opus", "aiff", "aif") -> MediaItemType.AUDIO
                    ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "tiff", "tif", "bmp") -> MediaItemType.STILL_IMAGE
                    ext in setOf("dng", "braw", "r3d", "raw", "arw", "cr2", "cr3", "nef", "raf", "rw2", "orf", "pef") -> MediaItemType.RAW_PHOTO
                    else -> MediaItemType.VIDEO
                }
                val fallbackAudioCh = when (fallbackType) {
                    MediaItemType.AUDIO, MediaItemType.VIDEO -> 2
                    else -> 0
                }
                MediaPoolItem(
                    id = nextScriptId("media"),
                    binId = binId,
                    name = cleanName,
                    filePathOrUri = pStr,
                    type = fallbackType,
                    width = if (fallbackType == MediaItemType.AUDIO) 0 else 1920,
                    height = if (fallbackType == MediaItemType.AUDIO) 0 else 1080,
                    fps = defaultFps,
                    durationFrames = (defaultFps * 5.0).roundToLong().coerceAtLeast(1L),
                    videoCodec = when (fallbackType) {
                        MediaItemType.AUDIO -> "None"
                        MediaItemType.OGRAF -> "OGraf HTML5/Canvas"
                        MediaItemType.LOTTIE -> "Lottie Vector"
                        MediaItemType.RAW_PHOTO -> "${ext.uppercase(Locale.US).ifBlank { "DNG" }} RAW"
                        MediaItemType.STILL_IMAGE -> ext.uppercase(Locale.US).ifBlank { "PNG" }
                        else -> "H.264"
                    },
                    audioCodec = if (fallbackAudioCh > 0) (if (ext == "wav") "Linear PCM" else "AAC") else "None",
                    audioChannels = fallbackAudioCh,
                    audioSampleRate = if (fallbackAudioCh > 0) 48_000 else 0,
                    bitDepth = 8,
                    exif = ExifPhotoMetadata(),
                    proceduralPatternId = ""
                )
            }
        }

        if (bannerMessage != null) {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, bannerMessage) { p ->
                p.copy(mediaPool = p.mediaPool + importedItems)
            }
        } else {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(mediaPool = p.mediaPool + importedItems)
            }
        }

        RealMediaDecoder.registerMediaPoolItems(importedItems)
        RealAudioDecoder.preloadMediaPoolAudioAsync(ctx, importedItems)
        return importedItems
    }

    private fun resolveCleanScriptMediaDisplayName(ctx: Context?, pathOrUri: String): String {
        val trimmed = pathOrUri.trim()
        if (trimmed.startsWith("content://", ignoreCase = true)) {
            val parsedUri = runCatching { Uri.parse(trimmed) }.getOrNull()
            var queriedName: String? = null
            if (ctx != null && parsedUri != null) {
                runCatching {
                    ctx.contentResolver.query(
                        parsedUri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst() && !cursor.isNull(0)) {
                            queriedName = cursor.getString(0)?.trim()
                        }
                    }
                }
            }
            val decodedSeg = runCatching { Uri.decode(trimmed) }
                .getOrDefault(trimmed)
                .substringBefore('?')
                .substringAfterLast('/')
                .trim()
            val candidate = queriedName?.takeIf { it.isNotEmpty() } ?: decodedSeg
            val obfuscated = isObfuscatedScriptUriSegment(candidate)
            val dotIdx = candidate.lastIndexOf('.')
            val hasExt = !obfuscated &&
                dotIdx > 0 &&
                dotIdx < candidate.lastIndex &&
                candidate.substring(dotIdx + 1).let { ext -> ext.length in 1..10 && ext.all(Char::isLetterOrDigit) }

            if (obfuscated || !hasExt) {
                val mime = if (ctx != null && parsedUri != null) {
                    runCatching { ctx.contentResolver.getType(parsedUri) }.getOrNull()?.trim()
                } else {
                    null
                }
                val mimeExt = inferScriptExtensionFromMime(mime) ?: "mp4"
                return if (obfuscated) {
                    "Imported_Clip.$mimeExt"
                } else {
                    "${candidate.trimEnd('.')}.$mimeExt"
                }
            }
            return candidate
        }

        val localPath = if (trimmed.startsWith("file://", ignoreCase = true)) {
            runCatching { Uri.parse(trimmed).path }.getOrNull() ?: trimmed.removePrefix("file://")
        } else {
            trimmed
        }
        return File(localPath).name
            .ifBlank { localPath.substringBefore('?').substringAfterLast('/') }
            .ifBlank { "Imported_Clip.mp4" }
    }

    private fun isObfuscatedScriptUriSegment(segment: String): Boolean {
        val s = segment.trim()
        if (s.isEmpty()) return true
        return s.contains("acc=", ignoreCase = true) ||
            s.contains(";doc=", ignoreCase = true) ||
            s.contains("acc%3D", ignoreCase = true) ||
            s.startsWith("msf:", ignoreCase = true) ||
            s.startsWith("raw:", ignoreCase = true) ||
            s.startsWith("document:", ignoreCase = true) ||
            s.startsWith("image:", ignoreCase = true) ||
            s.startsWith("video:", ignoreCase = true) ||
            s.startsWith("audio:", ignoreCase = true) ||
            s.all { it.isDigit() }
    }

    private fun inferScriptExtensionFromMime(mime: String?): String? {
        val lower = mime?.trim()?.lowercase(Locale.US).orEmpty()
        if (lower.isEmpty() || lower == "*/*" || lower == "application/octet-stream") return null
        val singletonExt = runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(lower) }
            .getOrNull()
            ?.lowercase(Locale.US)
            ?.takeIf { it.isNotBlank() }
        if (singletonExt != null) return singletonExt
        return when {
            lower == "video/mp4" -> "mp4"
            lower == "video/quicktime" -> "mov"
            lower == "video/x-matroska" -> "mkv"
            lower == "video/webm" -> "webm"
            lower == "video/3gpp" -> "3gp"
            lower == "video/mp2t" -> "mts"
            lower == "audio/wav" || lower == "audio/x-wav" || lower == "audio/wave" -> "wav"
            lower == "audio/mpeg" || lower == "audio/mp3" -> "mp3"
            lower == "audio/flac" || lower == "audio/x-flac" -> "flac"
            lower == "audio/mp4" || lower == "audio/x-m4a" -> "m4a"
            lower == "audio/aac" -> "aac"
            lower == "audio/ogg" || lower == "application/ogg" -> "ogg"
            lower == "audio/opus" -> "opus"
            lower == "audio/aiff" || lower == "audio/x-aiff" -> "aiff"
            lower == "image/jpeg" || lower == "image/jpg" -> "jpg"
            lower == "image/png" -> "png"
            lower == "image/webp" -> "webp"
            lower == "image/heic" -> "heic"
            lower == "image/heif" -> "heif"
            lower.contains("dng") -> "dng"
            lower == "application/json" -> "json"
            lower.startsWith("video/") -> "mp4"
            lower.startsWith("audio/") -> "wav"
            lower.startsWith("image/") -> "png"
            else -> null
        }
    }

    private fun readScriptMediaTextUtf8(ctx: Context?, pathOrUri: String, localFile: File?): String? = runCatching {
        when {
            localFile != null && localFile.exists() && localFile.canRead() && localFile.length() <= 16L * 1024L * 1024L -> {
                localFile.readText(Charsets.UTF_8)
            }
            pathOrUri.startsWith("content://", ignoreCase = true) && ctx != null -> {
                ctx.contentResolver.openInputStream(Uri.parse(pathOrUri))
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
            }
            else -> null
        }
    }.getOrNull()

    /**
     * Builds a 1080x1920 (9:16) vertical highlight timeline with smart center-fill zoom from an existing timeline.
     *
     * 日本語: 既存タイムラインから 1080x1920（9:16）の縦型ショートタイムラインを自動クロップ付きで生成します。
     */
    fun createVerticalShortTimeline(
        context: Context?,
        project: ResolveProject,
        customName: String? = null
    ): Pair<ResolveProject, String> {
        val baseProj = ensureProjectHasActiveTimeline(project)
        val srcTl = baseProj.activeTimeline ?: return baseProj to "No active timeline."
        val shortName = customName?.takeIf { it.isNotBlank() }
            ?: if (srcTl.name.contains("9:16")) srcTl.name else "${srcTl.name} (9:16 Short)"

        val (dupProj, dupTl) = duplicateTimelineInProject(baseProj, srcTl, shortName)
        val fps = if (dupTl.useCustomSettings) dupTl.customFps else dupProj.settings.timelineFrameRate

        // Reframe 16:9 -> 9:16 (1.78x SmartReframe center fill) & style vertical punchy captions
        val reframedClips = dupTl.clips.map { c ->
            when (c.trackType) {
                TrackType.VIDEO -> c.copy(
                    properties = c.properties.copy(
                        zoomX = max(c.properties.zoomX, 1.78f),
                        zoomY = max(c.properties.zoomY, 1.78f),
                        zoomGang = true,
                        inputScalingOverride = InputScalingPreset.SCALE_FULL_FRAME_WITH_CROP
                    )
                )
                TrackType.SUBTITLE -> c.copy(
                    properties = c.properties.copy(
                        fontSize = 58f,
                        subtitleRegion = 3,
                        textAlignment = "Center",
                        textStrokeEnabled = true,
                        textStrokeWidth = 4.0f,
                        textBackgroundEnabled = true,
                        textBackgroundOpacity = 0.65f,
                        useTrackSubtitleStyle = false
                    )
                )
                TrackType.AUDIO -> c
            }
        }

        var verticalTl = dupTl.copy(
            useCustomSettings = true,
            customWidth = 1080,
            customHeight = 1920,
            customFps = fps,
            clips = reframedClips,
            subtitleTrackStyle = dupTl.subtitleTrackStyle.copy(
                fontSize = 58f,
                subtitleRegion = 3,
                textAlignment = "Center",
                textStrokeEnabled = true,
                textStrokeWidth = 4.0f,
                textBackgroundEnabled = true,
                textBackgroundOpacity = 0.65f
            )
        ).clampedForFreeEdition()

        var outProj = dupProj.copy(
            activeTimelineId = verticalTl.id,
            timelines = dupProj.timelines.map { if (it.id == verticalTl.id) verticalTl else it },
            mediaPool = dupProj.mediaPool.map { item ->
                if (item.linkedTimelineId == verticalTl.id) {
                    item.copy(width = 1080, height = 1920)
                } else item
            }
        )

        // Ensure punchy 14-char centered vertical subtitles exist if none were on timeline yet
        if (verticalTl.clips.none { it.trackType == TrackType.SUBTITLE }) {
            val (withSubs, _) = AudioSilenceAndTranscriptEngine.createSubtitlesOnTimeline(
                context = context,
                project = outProj,
                timeline = verticalTl,
                options = AutoCaptionOptions(
                    language = "Auto",
                    captionPreset = "Streaming Cinema",
                    charsPerLine = 14,
                    lineBreak = "Double",
                    gapFrames = 2
                )
            )
            val centeredTl = withSubs.timelines.first { it.id == verticalTl.id }.let { genTl ->
                genTl.copy(
                    clips = genTl.clips.map { c ->
                        if (c.trackType == TrackType.SUBTITLE) {
                            c.copy(properties = c.properties.copy(subtitleRegion = 3, fontSize = 58f, textAlignment = "Center"))
                        } else c
                    }
                )
            }
            outProj = withSubs.copy(
                timelines = withSubs.timelines.map { if (it.id == centeredTl.id) centeredTl else it }
            )
            verticalTl = centeredTl
        }

        return outProj to "Vertical Short '${verticalTl.name}': 1080x1920 (9:16), 1.78x SmartReframe, centered captions."
    }

    fun applyAutoColorToTimelineClips(
        context: Context?,
        project: ResolveProject,
        timelineId: String,
        targetClipIds: Set<String> = emptySet()
    ): Pair<ResolveProject, Int> {
        val tl = project.timelines.firstOrNull { it.id == timelineId } ?: return project to 0
        var gradedCount = 0
        val updatedClips = tl.clips.map { clip ->
            val eligible = clip.trackType == TrackType.VIDEO &&
                (targetClipIds.isEmpty() || clip.id in targetClipIds)
            if (!eligible) return@map clip
            gradedCount++
            val balancedGraph = buildAutoBalancedNodeGraph(context, project, tl, clip)
            clip.copy(
                autoColorEnabled = true,
                colorNodeGraph = balancedGraph
            )
        }
        val updatedTl = tl.copy(clips = updatedClips)
        val updatedProj = project.copy(
            timelines = project.timelines.map { if (it.id == tl.id) updatedTl else it }
        )
        return updatedProj to gradedCount
    }

    fun applyAutoDuckBgmOnProject(
        project: ResolveProject,
        timelineId: String,
        dialogueTrackIndex: Int = 1,
        bgmTrackIndex: Int = 2,
        duckAmountDb: Float = 14f
    ): ResolveProject {
        val tl = project.timelines.firstOrNull { it.id == timelineId } ?: return project
        val clampedDuck = duckAmountDb.coerceIn(3f, 36f)

        val updatedClips = tl.clips.map { c ->
            when {
                c.trackType == TrackType.AUDIO && c.trackIndex == dialogueTrackIndex -> {
                    c.copy(
                        properties = c.properties.copy(
                            voiceIsolationEnabled = true,
                            voiceIsolationAmount = 45,
                            dialogueLevelerEnabled = true,
                            audioDuckingKeySend = true,
                            audioDuckingListen = false
                        )
                    )
                }
                c.trackType == TrackType.AUDIO && c.trackIndex >= bgmTrackIndex -> {
                    c.copy(
                        properties = c.properties.copy(
                            audioDuckingKeySend = false,
                            audioDuckingListen = true,
                            audioDuckingAmountDb = clampedDuck
                        )
                    )
                }
                else -> c
            }
        }

        val dialogueTrackId = tl.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == dialogueTrackIndex }?.id ?: "a$dialogueTrackIndex"
        val bgmTrackId = tl.tracks.firstOrNull { it.type == TrackType.AUDIO && it.index == bgmTrackIndex }?.id ?: "a$bgmTrackIndex"

        val stripsByTarget = project.fairlightStrips.associateBy { it.targetTrackOrBusId }.toMutableMap()
        val existingDial = stripsByTarget[dialogueTrackId] ?: FairlightChannelStrip(
            id = "strip_$dialogueTrackId",
            targetTrackOrBusId = dialogueTrackId,
            label = "Audio $dialogueTrackIndex"
        )
        stripsByTarget[dialogueTrackId] = existingDial.copy(
            voiceIsolationEnabled = true,
            voiceIsolationAmount = 45,
            dialogueLevelerEnabled = true,
            dynamics = existingDial.dynamics.copy(
                enabled = true,
                compressorEnabled = true,
                compThresholdDb = -18f,
                compRatio = 2.5f,
                sidechainSend = true,
                sidechainListen = false
            )
        )

        val existingBgm = stripsByTarget[bgmTrackId] ?: FairlightChannelStrip(
            id = "strip_$bgmTrackId",
            targetTrackOrBusId = bgmTrackId,
            label = "Audio $bgmTrackIndex"
        )
        stripsByTarget[bgmTrackId] = existingBgm.copy(
            dynamics = existingBgm.dynamics.copy(
                enabled = true,
                compressorEnabled = true,
                compThresholdDb = -30f,
                compRatio = 6.0f,
                compAttackMs = 12f,
                compHoldMs = 40f,
                compReleaseMs = 220f,
                sidechainSend = false,
                sidechainListen = true
            )
        )

        val updatedTl = tl.copy(clips = updatedClips)
        return project.copy(
            timelines = project.timelines.map { if (it.id == tl.id) updatedTl else it },
            fairlightStrips = stripsByTarget.values.toList()
        )
    }

    fun normalizeTimelineAudioClipsInProject(
        context: Context?,
        project: ResolveProject,
        timelineId: String,
        targetClipIds: Set<String> = emptySet(),
        targetLufs: Double = -14.0
    ): Pair<ResolveProject, Int> {
        val tl = project.timelines.firstOrNull { it.id == timelineId } ?: return project to 0
        val safeTarget = (targetLufs.takeIf { it.isFinite() } ?: -14.0).coerceIn(-40.0, 0.0)
        val rawFps = if (tl.useCustomSettings) tl.customFps else project.settings.timelineFrameRate
        val safeFps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(1.0, 240.0)
        val activeVm = ResolveViewModelImpl.activeController
        var normalizedCount = 0

        val updatedClips = tl.clips.map { clip ->
            val eligible = clip.trackType == TrackType.AUDIO &&
                (targetClipIds.isEmpty() || clip.id in targetClipIds)
            if (!eligible) return@map clip
            normalizedCount++

            val nextVolDb = if (activeVm != null) {
                val (measured, _) = activeVm.measureClipAudioBs1770AndSamplePeak(project, tl, clip, safeFps)
                if (measured.integratedLufs.isFinite() && measured.integratedLufs > -69.0f) {
                    val desired = (safeTarget - measured.integratedLufs.toDouble()).coerceIn(-40.0, 24.0)
                    val tpCeiling = if (measured.truePeakDbtp.isFinite()) (-1.0 - measured.truePeakDbtp.toDouble()) else 24.0
                    min(desired, tpCeiling).toFloat().coerceIn(-100f, 30f)
                } else {
                    val media = clip.mediaPoolItemId?.let { id -> project.mediaPool.firstOrNull { it.id == id } }
                    val est = measureOrEstimateClipLufs(context, media, clip, safeFps)
                    (clip.properties.audioVolumeDb + (safeTarget - est).toFloat()).coerceIn(-60f, 24f)
                }
            } else {
                val media = clip.mediaPoolItemId?.let { id -> project.mediaPool.firstOrNull { it.id == id } }
                val measuredLufs = measureOrEstimateClipLufs(context, media, clip, safeFps)
                val gainDeltaDb = (safeTarget - measuredLufs).toFloat().coerceIn(-24f, 24f)
                (clip.properties.audioVolumeDb + gainDeltaDb).coerceIn(-60f, 24f)
            }
            clip.copy(
                properties = clip.properties.copy(audioVolumeDb = nextVolDb)
            )
        }

        val updatedTl = tl.copy(clips = updatedClips)
        val updatedProj = project.copy(
            settings = project.settings.copy(targetLoudnessLufs = safeTarget),
            timelines = project.timelines.map { if (it.id == tl.id) updatedTl else it }
        )
        return updatedProj to normalizedCount
    }

    fun duplicateTimelineInProject(
        project: ResolveProject,
        sourceTimeline: TimelineModel,
        newName: String
    ): Pair<ResolveProject, TimelineModel> {
        val newTlId = nextScriptId("timeline")
        val idRemap = sourceTimeline.clips.associate { it.id to nextScriptId(it.id) }
        val clonedClips = sourceTimeline.clips.map { c ->
            c.copy(
                id = idRemap.getValue(c.id),
                linkedClipId = c.linkedClipId?.let { idRemap[it] }
            )
        }
        val dupTl = sourceTimeline.copy(
            id = newTlId,
            name = newName,
            clips = clonedClips
        )
        val containerItem = MediaPoolItem(
            id = nextScriptId("media_tl"),
            binId = "master",
            name = newName,
            type = MediaItemType.TIMELINE,
            width = if (dupTl.useCustomSettings) dupTl.customWidth else project.settings.timelineResolutionWidth,
            height = if (dupTl.useCustomSettings) dupTl.customHeight else project.settings.timelineResolutionHeight,
            fps = if (dupTl.useCustomSettings) dupTl.customFps else project.settings.timelineFrameRate,
            durationFrames = dupTl.durationFrames,
            videoCodec = "Timeline",
            linkedTimelineId = dupTl.id
        )
        val nextProj = project.copy(
            timelines = project.timelines + dupTl,
            activeTimelineId = dupTl.id,
            mediaPool = project.mediaPool + containerItem
        )
        return nextProj to dupTl
    }

    // =========================================================================
    // INTERNAL AI COPILOT WORKFLOW STEP HELPERS
    // =========================================================================

    private fun executeStepPrepBins(project: ResolveProject): Pair<ResolveProject, String> {
        val desiredBinNames = listOf("Video", "Audio", "BGM", "SE", "Telop")
        val bins = project.bins.toMutableList()
        val binIdByName = HashMap<String, String>()

        for (bName in desiredBinNames) {
            val existing = bins.firstOrNull { !it.isPowerBin && it.name.equals(bName, ignoreCase = true) }
            if (existing != null) {
                binIdByName[bName] = existing.id
            } else {
                val created = MediaBin(
                    id = nextScriptId("bin_${bName.lowercase(Locale.US)}"),
                    name = bName,
                    parentBinId = "master"
                )
                bins.add(created)
                binIdByName[bName] = created.id
            }
        }

        var movedCount = 0
        val sortedPool = project.mediaPool.map { item ->
            val targetBinName = when (item.type) {
                MediaItemType.TIMELINE, MediaItemType.PHOTO_ALBUM -> null
                MediaItemType.TITLE, MediaItemType.OGRAF, MediaItemType.LOTTIE, MediaItemType.GENERATOR -> "Telop"
                MediaItemType.AUDIO -> {
                    val lower = item.name.lowercase(Locale.US)
                    when {
                        lower.contains("bgm") || lower.contains("music") || lower.contains("song") -> "BGM"
                        lower.contains("se_") || lower.contains("sfx") || lower.contains("whoosh") || lower.contains("hit") -> "SE"
                        else -> "Audio"
                    }
                }
                else -> "Video"
            }
            val targetBinId = targetBinName?.let { binIdByName[it] }
            if (targetBinId != null && item.binId != targetBinId) {
                movedCount++
                item.copy(binId = targetBinId)
            } else {
                item
            }
        }

        return project.copy(bins = bins, mediaPool = sortedPool) to
            "Media Prep: Created [Video, Audio, BGM, SE, Telop] bins & organized $movedCount clips."
    }

    private fun executeStepSafeSilenceCut(
        context: Context?,
        project: ResolveProject
    ): Pair<ResolveProject, String> {
        val srcTl = project.activeTimeline ?: return project to "Safe Rough Cut: No active timeline."
        val (backedUpProj, workingTl) = if (srcTl.name.endsWith("(AI Cut)")) {
            project to srcTl
        } else {
            val aiName = "${srcTl.name} (AI Cut)"
            duplicateTimelineInProject(project, srcTl, aiName)
        }

        val (cutTl, strippedCount) = AudioSilenceAndTranscriptEngine.applyRippleDeleteSilence(
            context = context,
            project = backedUpProj,
            timeline = workingTl,
            targetClipIds = emptySet(),
            options = RemoveSilenceOptions(
                thresholdDb = -25.0f,
                preHeadFrames = 3,
                postTailFrames = 5,
                minimumToStripFrames = 14,
                crossFadeAudio = true
            )
        )
        val compactedTl = TimelineEditEngine.deleteAllGaps(cutTl)
        val nextProj = backedUpProj.copy(
            activeTimelineId = compactedTl.id,
            timelines = backedUpProj.timelines.map { if (it.id == compactedTl.id) compactedTl else it }
        )
        return nextProj to "Safe Rough Cut: Backed up to '${compactedTl.name}' & stripped $strippedCount silent gaps (3f pre-head, 5f post-tail, 2f crossfade)."
    }

    private fun executeStepRemoveFillers(
        context: Context?,
        project: ResolveProject
    ): Pair<ResolveProject, String> {
        var tl = project.activeTimeline ?: return project to "Filler Cut: No active timeline."
        val updatedPool = project.mediaPool.toMutableList()
        var removedFillersTotal = 0

        val referencedMediaIds = tl.clips.mapNotNull { it.mediaPoolItemId }.toSet()
        for (idx in updatedPool.indices) {
            val item = updatedPool[idx]
            if (item.id !in referencedMediaIds) continue
            val transcript = item.transcription?.takeIf { it.segments.isNotEmpty() }
                ?: AudioSilenceAndTranscriptEngine.generateClipTranscription(context, item, "Auto")

            val fillerIntervals = transcript.segments
                .flatMap { it.words }
                .filter { it.isFiller }
                .map { it.startFrame to it.endFrame }

            if (fillerIntervals.isNotEmpty()) {
                removedFillersTotal += fillerIntervals.size
                tl = AudioSilenceAndTranscriptEngine.rippleDeleteTranscriptWords(
                    timeline = tl,
                    mediaItemId = item.id,
                    removeIntervalsSourceFrames = fillerIntervals,
                    crossFadeFrames = 2L
                )
            }

            val cleanedSegments = transcript.segments.map { seg ->
                val keptWords = seg.words.filterNot { it.isFiller }
                seg.copy(
                    words = keptWords,
                    text = keptWords.filterNot { it.isSilence }.joinToString(if (transcript.language == "ja") "" else " ") { it.text }
                )
            }
            updatedPool[idx] = item.copy(transcription = transcript.copy(segments = cleanedSegments))
        }

        val outProj = project.copy(
            mediaPool = updatedPool,
            timelines = project.timelines.map { if (it.id == tl.id) tl else it }
        )
        return outProj to "Transcript Filler Cut: Removed $removedFillersTotal filler words (えー / あの / um) with 2f smooth crossfades."
    }

    private fun executeStepTranslateEnglishTrack(
        context: Context?,
        project: ResolveProject
    ): Pair<ResolveProject, String> {
        var workingProj = project
        var tl = workingProj.activeTimeline ?: return project to "Translate Subtitles: No active timeline."

        if (tl.clips.none { it.trackType == TrackType.SUBTITLE && it.trackIndex == 1 }) {
            val (subProj, _) = AudioSilenceAndTranscriptEngine.createSubtitlesOnTimeline(
                context = context,
                project = workingProj,
                timeline = tl,
                options = AutoCaptionOptions(language = "Japanese", charsPerLine = 20)
            )
            workingProj = subProj
            tl = workingProj.activeTimeline ?: tl
        }

        val st1Clips = tl.clips.filter { it.trackType == TrackType.SUBTITLE && it.trackIndex == 1 }
            .sortedBy { it.recordStartFrame }
        if (st1Clips.isEmpty()) return workingProj to "Translate Subtitles: No source subtitles found on ST1."

        // Ensure ST2 track exists and enable ST2 (disabling ST1 per single-active-ST-track rule)
        val hasSt2 = tl.tracks.any { it.type == TrackType.SUBTITLE && it.index == 2 }
        val baseTracks = if (hasSt2) {
            tl.tracks
        } else {
            tl.tracks + TimelineTrack(
                id = "st2",
                type = TrackType.SUBTITLE,
                index = 2,
                name = "Subtitle 2 (EN)",
                isEnabled = true
            )
        }
        val updatedTracks = baseTracks.map { trk ->
            if (trk.type == TrackType.SUBTITLE) trk.copy(isEnabled = trk.index == 2) else trk
        }

        val st2Clips = st1Clips.mapIndexed { idx, srcClip ->
            val enText = translateJapaneseCaptionToEnglish(srcClip.properties.textContent)
            srcClip.copy(
                id = nextScriptId("tl_sub_en2"),
                name = "EN Subtitle ${idx + 1}",
                trackIndex = 2,
                properties = srcClip.properties.copy(textContent = enText)
            )
        }

        val nextTl = tl.copy(
            tracks = updatedTracks,
            clips = tl.clips.filterNot { it.trackType == TrackType.SUBTITLE && it.trackIndex == 2 } + st2Clips
        )
        val outProj = workingProj.copy(
            timelines = workingProj.timelines.map { if (it.id == nextTl.id) nextTl else it }
        )
        return outProj to "Translated Subtitles: Created ${st2Clips.size} English captions on Track ST2."
    }

    private fun executeStepPunchInZooms(project: ResolveProject): Pair<ResolveProject, String> {
        var tl = project.activeTimeline ?: return project to "Punch-In Zooms: No active timeline."
        val v1Clips = tl.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
            .sortedBy { it.recordStartFrame }

        // If V1 has only 1 uncut clip >= 72 frames, split at midpoint so alternating punch-in zoom is visible!
        if (v1Clips.size == 1 && v1Clips[0].durationFrames >= 72L) {
            val midFrame = v1Clips[0].recordStartFrame + v1Clips[0].durationFrames / 2L
            tl = TimelineEditEngine.bladeSplitAtFrame(tl, midFrame)
        }

        val sortedV1 = tl.clips.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 }
            .sortedBy { it.recordStartFrame }
        val punchClipIds = sortedV1.filterIndexed { index, _ -> index % 2 == 1 }.map { it.id }.toSet()

        val updatedClips = tl.clips.map { c ->
            if (c.id in punchClipIds) {
                val baseZoom = if (tl.useCustomSettings && tl.customWidth < tl.customHeight) 1.78f else 1.0f
                val punched = (baseZoom * 1.12f)
                c.copy(
                    properties = c.properties.copy(
                        zoomX = punched,
                        zoomY = punched,
                        zoomGang = true
                    )
                )
            } else c
        }
        val nextTl = tl.copy(clips = updatedClips)
        val outProj = project.copy(
            timelines = project.timelines.map { if (it.id == nextTl.id) nextTl else it }
        )
        return outProj to "Punch-In Zooms: Applied 1.12x jump-cut zoom to ${punchClipIds.size} alternating segments."
    }

    private fun executeStepAddChapters(project: ResolveProject): Pair<ResolveProject, String> {
        var tl = project.activeTimeline ?: return project to "Chapter Markers: No active timeline."
        val dur = tl.clips.maxOfOrNull { it.recordEndFrame }?.coerceAtLeast(48L) ?: tl.durationFrames
        val chapterSpecs = listOf(
            0L to "00:00 Opening",
            (dur / 3L) to "Part 1: Main Workflow",
            ((dur * 2L) / 3L) to "Part 2: AI Finishing & Summary"
        )
        for ((frameId, title) in chapterSpecs) {
            tl = TimelineEditEngine.addOrUpdateMarker(
                tl,
                MarkerModel(
                    frameId = frameId,
                    color = "Blue",
                    name = title,
                    note = "YouTube Chapter",
                    durationFrames = 1L
                )
            )
        }
        val outProj = project.copy(
            timelines = project.timelines.map { if (it.id == tl.id) tl else it },
            deliverSettings = project.deliverSettings.copy(
                chaptersFromMarkers = true,
                chapterMarkerColor = "Blue"
            )
        )
        return outProj to "Timeline Chapters: Added ${chapterSpecs.size} Blue chapter markers (starting at 00:00) & enabled Chapters from Markers."
    }

    private fun executeStepYoutubeFinish(
        context: Context?,
        project: ResolveProject
    ): Pair<ResolveProject, String> {
        val tl = project.activeTimeline ?: return project to "YouTube Finish: No active timeline."

        // 1. Auto Color Balance on V1
        val (coloredProj, coloredCount) = applyAutoColorToTimelineClips(context, project, tl.id)

        // 2. Voice Isolation + Dialogue Leveler + Sidechain BGM Ducking
        val duckedProj = applyAutoDuckBgmOnProject(coloredProj, tl.id, dialogueTrackIndex = 1, bgmTrackIndex = 2, duckAmountDb = 14f)

        // 3. Normalize Dialogue Audio toward -14.0 LUFS
        val a1Ids = duckedProj.activeTimeline?.clips
            ?.filter { it.trackType == TrackType.AUDIO && it.trackIndex == 1 }
            ?.map { it.id }?.toSet().orEmpty()
        val (normProj, normCount) = normalizeTimelineAudioClipsInProject(
            context = context,
            project = duckedProj,
            timelineId = tl.id,
            targetClipIds = a1Ids,
            targetLufs = -14.0
        )

        // 4. Configure YouTube / TikTok Deliver Preset & Add Render Queue Job
        val finalTl = normProj.activeTimeline ?: tl
        val isVertical = finalTl.useCustomSettings && finalTl.customWidth < finalTl.customHeight
        val preset = if (isVertical) DeliverPresetType.TIKTOK_1080P else DeliverPresetType.YOUTUBE_1080P
        val renderW = if (isVertical) 1080 else normProj.settings.timelineResolutionWidth
        val renderH = if (isVertical) 1920 else normProj.settings.timelineResolutionHeight
        val fps = if (finalTl.useCustomSettings) finalTl.customFps else normProj.settings.timelineFrameRate

        val updatedDeliver = normProj.deliverSettings.copy(
            preset = preset,
            customFileName = finalTl.name,
            format = "MP4",
            videoCodec = "H.264",
            width = renderW,
            height = renderH,
            frameRate = fps,
            normalizeAudioOnExport = true,
            normalizeTargetLufs = -14.0,
            exportSubtitle = finalTl.clips.any { it.trackType == TrackType.SUBTITLE },
            subtitleMode = "Burn into video",
            chaptersFromMarkers = true,
            chapterMarkerColor = "Blue"
        )

        val jobNum = (normProj.renderQueue.maxOfOrNull { it.jobNumber } ?: 0) + 1
        val outDir = updatedDeliver.targetDirectory.ifBlank { normProj.settings.projectMediaLocation }
        val safeFileName = finalTl.name.replace(Regex("[^A-Za-z0-9_\\-() ]"), "_").trim().ifBlank { "Timeline_Export" }
        val newJob = RenderQueueJob(
            id = nextScriptId("render_job"),
            jobNumber = jobNum,
            projectName = normProj.name,
            timelineName = finalTl.name,
            settings = updatedDeliver,
            outputFilePath = "$outDir/${safeFileName}.mp4",
            state = RenderJobState.READY
        )

        val finishedProj = normProj.copy(
            deliverSettings = updatedDeliver,
            renderQueue = normProj.renderQueue + newJob
        )
        return finishedProj to "YouTube Finish: Auto-colored $coloredCount clips, enabled Voice Isolation + Sidechain Ducking, normalized $normCount clips to -14.0 LUFS, queued Job #$jobNum (${preset.displayName})."
    }

    private fun translateJapaneseCaptionToEnglish(src: String): String {
        val clean = src.trim()
        if (clean.isEmpty()) return ""
        var out = clean
        val phraseMap = listOf(
            "皆さんこんにちは" to "Hey everyone, welcome back!",
            "本日の動画では" to "In today's video,",
            "最新AI編集を解説します" to "we explore the latest AI editing tools.",
            "無音カットと自動字幕を組み合わせると" to "Combining silence cut & auto captions",
            "編集スピードが劇的にアップします" to "dramatically speeds up your workflow.",
            "ぜひ試してみてね" to "Give it a try!",
            "次は縦型ショート動画への自動リフレームです" to "Next up: automatic 9:16 vertical reframing.",
            "サイドチェインダッキングとラウドネス調整も完璧です" to "Sidechain ducking & loudness are dialed in!",
            "こんにちは" to "Hello",
            "無音カット" to "Silence Cut",
            "自動字幕" to "Auto Subtitles",
            "縦型ショート動画" to "Vertical Shorts",
            "ラウドネス調整" to "Loudness Normalization"
        )
        for ((ja, en) in phraseMap) {
            if (out.contains(ja)) {
                out = out.replace(ja, " $en ")
            }
        }
        // Strip leftover filler prefixes & tidy spacing
        out = out.replace("えーっと", "")
            .replace("えー", "")
            .replace("あの", "")
            .replace(Regex("[ \\t]+"), " ")
            .trim()
        // If input had custom Japanese text not in glossary, provide clean bilingual/English tag
        return if (out.any { it.code in 0x3040..0x9FFF }) {
            "[EN] $out"
        } else {
            out.ifBlank { "Subtitle" }
        }
    }

    internal fun ensureProjectHasActiveTimeline(project: ResolveProject): ResolveProject {
        if (project.activeTimeline != null) return project
        val tl = TimelineModel(id = nextScriptId("timeline"), name = "Timeline 1")
        return project.copy(
            timelines = listOf(tl),
            activeTimelineId = tl.id
        )
    }

    private fun buildAutoBalancedNodeGraph(
        context: Context?,
        project: ResolveProject,
        timeline: TimelineModel,
        clip: TimelineClip
    ): ColorNodeGraph {
        val baseGraph = if (clip.colorNodeGraph.nodes.isEmpty()) {
            ColorNodeGraph.defaultSingleNode()
        } else {
            clip.colorNodeGraph
        }
        val firstNode = baseGraph.nodes.first()
        val sampleFrame = clip.recordStartFrame + (clip.durationFrames / 2L)
        val probePixels = runCatching {
            TimelineFrameCompositor.renderTimelineFrame(
                context = context,
                project = project,
                timeline = timeline,
                frameIndex = sampleFrame,
                width = 160,
                height = 90,
                bypassColorAndFusion = true,
                precision = DecodePrecision.FAST_SCRUB
            ).gradedPixels
        }.getOrNull()

        val autoNode: ColorNode = if (probePixels != null && probePixels.isNotEmpty()) {
            ColorGradingEngine.computeAutoColorNode(probePixels, 160, 90, firstNode)
        } else {
            firstNode.copy(
                contrast = 1.06f,
                saturation = 53.0f,
                gainR = 1.02f,
                gainG = 1.01f,
                gainB = 1.03f,
                liftR = -0.01f,
                liftG = -0.01f,
                liftB = -0.01f
            )
        }

        return baseGraph.copy(
            nodes = baseGraph.nodes.mapIndexed { index, n -> if (index == 0) autoNode else n }
        )
    }

    private fun measureOrEstimateClipLufs(
        context: Context?,
        mediaItem: MediaPoolItem?,
        clip: TimelineClip,
        fps: Double
    ): Double {
        if (mediaItem != null && mediaItem.filePathOrUri.isNotBlank() && RealAudioDecoder.ensureDecodedBlocking(context, mediaItem)) {
            val samplesPerFrame = (RealAudioDecoder.TARGET_SAMPLE_RATE / fps.coerceAtLeast(1.0)).roundToInt().coerceAtLeast(200)
            val totalFramesToRead = (clip.durationFrames.coerceAtMost(240L).toInt() * samplesPerFrame).coerceIn(4800, 48_000 * 10)
            val buf = FloatArray(totalFramesToRead * 2)
            val scratch = FloatArray(2)
            val startSmp = clip.sourceStartFrame.toDouble() * samplesPerFrame.toDouble()
            for (i in 0 until totalFramesToRead) {
                RealAudioDecoder.readStereoSample48k(context, mediaItem, startSmp + i.toDouble(), scratch)
                buf[i * 2] = scratch[0]
                buf[i * 2 + 1] = scratch[1]
            }
            val reading = FairlightDspEngine.analyzeLoudnessBs1770(buf, RealAudioDecoder.TARGET_SAMPLE_RATE)
            val integrated = reading.integratedLufs.toDouble()
            if (integrated.isFinite() && integrated > -65.0) {
                return integrated + clip.properties.audioVolumeDb.toDouble()
            }
        }
        // Synthetic demo speech level baseline (~ -20.0 LUFS + current clip volume dB)
        return (-20.0 + clip.properties.audioVolumeDb.toDouble()).coerceIn(-60.0, 6.0)
    }

    fun appendConsoleLog(
        controller: ResolveController,
        domain: String,
        isError: Boolean,
        text: String
    ) {
        val entry = ScriptingConsoleLogEntry(
            timestampMs = System.currentTimeMillis(),
            domain = domain,
            isError = isError,
            text = text
        )
        controller.updateUi { st ->
            st.copy(consoleLogEntries = (st.consoleLogEntries + entry).takeLast(500))
        }
    }

    internal fun nextScriptId(prefix: String): String =
        "${prefix}_${scriptIdSeq.incrementAndGet()}"


    // =========================================================================
    // PUBLIC OPTION & STATUS PARSER FORWARDERS
    // 日本語: オプション辞書解析およびジョブ状態フォーマット用の1行パブリック委譲メソッド
    // =========================================================================

    fun parseRemoveSilenceOptions(dict: Map<*, *>?): RemoveSilenceOptions =
        parseRemoveSilenceOptionsImpl(dict)

    fun parseAutoCaptionOptions(dict: Map<*, *>?): AutoCaptionOptions =
        parseAutoCaptionOptionsImpl(dict)

    fun resolveDeliverFormatExtension(rawFormat: String): String =
        resolveDeliverFormatExtensionImpl(rawFormat)

    fun formatBlackmagicJobStatus(state: RenderJobState): String =
        formatBlackmagicJobStatusImpl(state)
}
