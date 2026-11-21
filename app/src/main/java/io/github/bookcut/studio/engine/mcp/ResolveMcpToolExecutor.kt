package io.github.bookcut.studio.engine.mcp

import io.github.bookcut.studio.core.model.AutoCaptionOptions
import io.github.bookcut.studio.core.model.DeliverPresetType
import io.github.bookcut.studio.core.model.LoudnessMeterReading
import io.github.bookcut.studio.core.model.MarkerModel
import io.github.bookcut.studio.core.model.MediaBin
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.MediaTranscription
import io.github.bookcut.studio.core.model.PhotoDeliverSettings
import io.github.bookcut.studio.core.model.PhotoExportFormatType
import io.github.bookcut.studio.core.model.RemoveSilenceOptions
import io.github.bookcut.studio.core.model.RenderJobState
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TranscriptionSegment
import io.github.bookcut.studio.core.model.TranscriptionWord
import io.github.bookcut.studio.core.model.UndoStackDomain
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.audio.TimelineAudioMixer
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.ResolveInterchangeEngine
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import java.io.File
import java.util.Base64
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToLong
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Synchronous MCP `tools/call` Dispatcher, Undo-Tracked Project Mutator, Loudness / Render / Interchange
 * Bridge, and Structured JSON Response Serializers for [ResolveMcpServer].
 *
 * Supported Tool Domains:
 * - **Project & Media Pool**: `get_project_info`, `set_project_settings`, `list_media_pool`, `import_media`, `create_bin`.
 * - **Editorial & AI Audio/Subtitles**: `create_timeline`, `duplicate_timeline`, `get_timeline_items`,
 *   `delete_gaps`, `ripple_delete_silence` / `remove_silence`, `transcribe_media`, `get_transcription`,
 *   `set_transcription`, `create_subtitles_from_audio` / `create_subtitles`, `create_vertical_short`, `add_marker`.
 * - **Color, Fairlight Loudness & Deliver**: `apply_auto_color`, `get_loudness`, `normalize_audio`,
 *   `auto_duck_bgm`, `add_render_job`, `start_rendering`, `render_timeline`, `export_interchange`,
 *   `export_frame_base64`, plus Python/Lua console execution (`execute_python`, `execute_lua`, `ai_edit_workflow`).
 *
 * [ResolveMcpServer] の `tools/call` ツール実行エンジン・Undo 履歴連動プロジェクト更新・
 * ラウドネス/書き出し/インターチェンジ連携・構造化 JSON シリアライザ。
 *
 * 対応ツールドメイン:
 * - **プロジェクト＆メディアプール**: 解像度/FPS/目標 LUFS 設定、メディアプローブ取り込み、ビン作成・一覧取得。
 * - **タイムライン編集＆AI 音声/字幕**: タイムライン作成・複製、ギャップ削除、無音リップル削除、文字起こし生成・編集、
 *   自動字幕 (`ST1`) 配置、9:16 縦型ショート自動変換、チャプターマーカー追加。
 * - **カラー・Fairlight ラウドネス・書き出し**: 自動カラーバランス、ITU-R BS.1770-4 ラウドネス計測・正規化、
 *   自動 BGM ダッキング、同期レンダー実行、FCPXML/EDL/AAF/SRT/VTT 書き出し、Base64 PNG フレーム取得、Python/Lua 実行。
 */

/**
 * Dispatches an MCP `tools/call` invocation by [toolName] against the active [ResolveController] and returns an MCP `CallToolResult` JSON object.
 * MCP `tools/call` のツール名 [toolName] と引数 [args] を解釈して実行し、MCP 準拠の `content` / `isError` JSON を返します。
 */
internal fun ResolveMcpServer.executeToolCall(toolName: String, args: JsonObject): JsonObject {
    return try {
        val outText: String = when (toolName) {
            "get_project_info" -> {
                buildProjectInfoJson(controller.uiState.value.activeProject).toString()
            }

            "set_project_settings" -> {
                val w = args["width"]?.jsonPrimitive?.intOrNull
                val h = args["height"]?.jsonPrimitive?.intOrNull
                val fps = args["frameRate"]?.jsonPrimitive?.doubleOrNull
                val lufs = args["targetLoudnessLufs"]?.jsonPrimitive?.doubleOrNull
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Updated Project Settings") { p ->
                    val s = p.settings
                    val nextS = s.copy(
                        timelineResolutionWidth = w ?: s.timelineResolutionWidth,
                        timelineResolutionHeight = h ?: s.timelineResolutionHeight,
                        timelineFrameRate = if (s.isTimelineFrameRateLocked || fps == null) s.timelineFrameRate else fps,
                        targetLoudnessLufs = lufs ?: s.targetLoudnessLufs
                    ).clampedForFreeEdition()
                    p.copy(settings = nextS)
                }
                buildProjectInfoJson(controller.uiState.value.activeProject).toString()
            }

            "list_media_pool" -> {
                val filterBin = args["binId"]?.jsonPrimitive?.contentOrNull
                val proj = controller.uiState.value.activeProject
                buildJsonObject {
                    putJsonArray("bins") {
                        for (b in proj.bins) {
                            add(buildJsonObject {
                                put("id", b.id)
                                put("name", b.name)
                                put("parentBinId", b.parentBinId ?: "")
                                put("isPowerBin", b.isPowerBin)
                            })
                        }
                    }
                    putJsonArray("items") {
                        for (item in proj.mediaPool) {
                            if (!filterBin.isNullOrBlank() && item.binId != filterBin) continue
                            add(buildJsonObject {
                                put("id", item.id)
                                put("binId", item.binId)
                                put("name", item.name)
                                put("type", item.type.name)
                                put("width", item.width)
                                put("height", item.height)
                                put("fps", item.fps)
                                put("durationFrames", item.durationFrames)
                                put("startTc", item.startTc)
                                put("cameraAngle", item.cameraAngle)
                                put("linkedTimelineId", item.linkedTimelineId ?: "")
                                put("syncedAudioMediaId", item.syncedAudioMediaId ?: "")
                                put("syncedAudioOffsetFrames", item.syncedAudioOffsetFrames)
                                put("syncedAudioAppendTracks", item.syncedAudioAppendTracks)
                                put("multicamAnglesCount", item.multicamAngles.size)
                                put("hasTranscription", item.transcription != null)
                            })
                        }
                    }
                }.toString()
            }

            "import_media" -> {
                val pathsFromArray = (args["paths"] as? JsonArray)
                    ?.mapNotNull { el -> (el as? JsonPrimitive)?.contentOrNull?.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                val singleFallback = (args["paths"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (args["path"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                val paths = if (pathsFromArray.isNotEmpty()) {
                    pathsFromArray
                } else if (singleFallback != null) {
                    listOf(singleFallback)
                } else {
                    emptyList()
                }
                if (paths.isEmpty()) {
                    return buildToolContent("Missing or empty 'paths' array in import_media", isError = true)
                }
                val targetBinId = args["binId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                val importedItems = ResolveScriptingEngine.importMediaPathsIntoProject(
                    controller = controller,
                    context = context,
                    rawPaths = paths,
                    targetBinId = targetBinId,
                    bannerMessage = "MCP: Imported ${paths.size} Media Clip(s)"
                )
                buildJsonObject {
                    put("importedCount", importedItems.size)
                    putJsonArray("clipIds") {
                        for (item in importedItems) {
                            add(JsonPrimitive(item.id))
                        }
                    }
                    putJsonArray("items") {
                        for (item in importedItems) {
                            add(buildJsonObject {
                                put("id", item.id)
                                put("binId", item.binId)
                                put("name", item.name)
                                put("filePathOrUri", item.filePathOrUri)
                                put("type", item.type.name)
                                put("width", item.width)
                                put("height", item.height)
                                put("fps", item.fps)
                                put("durationFrames", item.durationFrames)
                                put("videoCodec", item.videoCodec)
                                put("audioCodec", item.audioCodec)
                                put("audioChannels", item.audioChannels)
                                put("audioSampleRate", item.audioSampleRate)
                                put("bitDepth", item.bitDepth)
                            })
                        }
                    }
                }.toString()
            }

            "create_bin" -> {
                val name = args["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (name.isEmpty()) return buildToolContent("Missing 'name'", isError = true)
                val parentId = args["parentBinId"]?.jsonPrimitive?.contentOrNull?.ifBlank { "master" } ?: "master"
                val newId = "bin_mcp_${idGen.incrementAndGet()}"
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Created Bin '$name'") { p ->
                    p.copy(bins = p.bins + MediaBin(id = newId, name = name, parentBinId = parentId))
                }
                buildJsonObject {
                    put("id", newId)
                    put("name", name)
                    put("parentBinId", parentId)
                }.toString()
            }

            "create_timeline" -> {
                val name = args["name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { "MCP Timeline" } ?: "MCP Timeline"
                val customW = args["width"]?.jsonPrimitive?.intOrNull
                val customH = args["height"]?.jsonPrimitive?.intOrNull
                val newTlId = "tl_mcp_${idGen.incrementAndGet()}"
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Created Timeline '$name'") { p ->
                    val useCustom = customW != null || customH != null
                    val tl = TimelineModel(
                        id = newTlId,
                        name = name,
                        useCustomSettings = useCustom,
                        customWidth = customW ?: p.settings.timelineResolutionWidth,
                        customHeight = customH ?: p.settings.timelineResolutionHeight,
                        customFps = p.settings.timelineFrameRate
                    ).clampedForFreeEdition()
                    val container = MediaPoolItem(
                        id = "media_tl_${idGen.incrementAndGet()}",
                        binId = "master",
                        name = name,
                        type = MediaItemType.TIMELINE,
                        width = if (tl.useCustomSettings) tl.customWidth else p.settings.timelineResolutionWidth,
                        height = if (tl.useCustomSettings) tl.customHeight else p.settings.timelineResolutionHeight,
                        fps = p.settings.timelineFrameRate,
                        durationFrames = tl.durationFrames,
                        videoCodec = "Timeline",
                        linkedTimelineId = newTlId
                    )
                    p.copy(
                        timelines = p.timelines + tl,
                        activeTimelineId = newTlId,
                        mediaPool = p.mediaPool + container
                    )
                }
                buildJsonObject {
                    put("timelineId", newTlId)
                    put("name", name)
                }.toString()
            }

            "duplicate_timeline" -> {
                val reqTlId = args["timelineId"]?.jsonPrimitive?.contentOrNull
                val reqName = args["name"]?.jsonPrimitive?.contentOrNull
                var createdId = ""
                var createdName = ""
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Duplicated Timeline") { p ->
                    val src = if (!reqTlId.isNullOrBlank()) {
                        p.timelines.firstOrNull { it.id == reqTlId }
                    } else {
                        p.activeTimeline
                    } ?: return@mutateProject p
                    val targetName = reqName?.takeIf { it.isNotBlank() } ?: "${src.name} (Backup)"
                    val (nextP, dup) = ResolveScriptingEngine.duplicateTimelineInProject(p, src, targetName)
                    createdId = dup.id
                    createdName = dup.name
                    nextP
                }
                buildJsonObject {
                    put("timelineId", createdId)
                    put("name", createdName)
                }.toString()
            }

            "get_timeline_items" -> {
                val trackFilter = args["trackType"]?.jsonPrimitive?.contentOrNull
                val proj = controller.uiState.value.activeProject
                buildTimelineItemsJson(proj, proj.activeTimeline, trackFilter).toString()
            }

            "delete_gaps" -> {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Deleted Gaps") { p ->
                    val tl = p.activeTimeline ?: return@mutateProject p
                    val closed = TimelineEditEngine.deleteAllGaps(tl)
                    p.copy(timelines = p.timelines.map { if (it.id == tl.id) closed else it })
                }
                buildJsonObject { put("deletedGaps", true) }.toString()
            }

            "ripple_delete_silence", "remove_silence" -> {
                val opts = RemoveSilenceOptions(
                    thresholdDb = args["thresholdDb"]?.jsonPrimitive?.floatOrNull ?: -25.0f,
                    preHeadFrames = args["preHeadFrames"]?.jsonPrimitive?.intOrNull ?: 0,
                    postTailFrames = args["postTailFrames"]?.jsonPrimitive?.intOrNull ?: 0,
                    minimumToStripFrames = args["minimumToStripFrames"]?.jsonPrimitive?.intOrNull ?: 24,
                    crossFadeAudio = args["crossFadeAudio"]?.jsonPrimitive?.booleanOrNull ?: true
                )
                var strippedCount = 0
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Ripple Delete Silence") { p ->
                    val tl = p.activeTimeline ?: return@mutateProject p
                    val (nextTl, cnt) = AudioSilenceAndTranscriptEngine.applyRippleDeleteSilence(
                        context = context,
                        project = p,
                        timeline = tl,
                        targetClipIds = emptySet(),
                        options = opts
                    )
                    strippedCount = cnt
                    p.copy(timelines = p.timelines.map { if (it.id == tl.id) nextTl else it })
                }
                buildJsonObject {
                    put("strippedSegmentsCount", strippedCount)
                    put("thresholdDb", opts.thresholdDb)
                    put("crossFadeAudio", opts.crossFadeAudio)
                }.toString()
            }

            "transcribe_media" -> {
                val targetMediaId = args["mediaId"]?.jsonPrimitive?.contentOrNull
                val lang = args["language"]?.jsonPrimitive?.contentOrNull ?: "Auto"
                var count = 0
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Transcribe Media") { p ->
                    val updatedPool = p.mediaPool.map { item ->
                        val match = if (!targetMediaId.isNullOrBlank()) {
                            item.id == targetMediaId || item.name == targetMediaId
                        } else {
                            item.type == MediaItemType.VIDEO || item.type == MediaItemType.AUDIO
                        }
                        if (match) {
                            count++
                            val tr = AudioSilenceAndTranscriptEngine.generateClipTranscription(context, item, lang)
                            item.copy(transcription = tr)
                        } else item
                    }
                    p.copy(mediaPool = updatedPool)
                }
                buildJsonObject {
                    put("transcribedCount", count)
                    put("language", lang)
                }.toString()
            }

            "get_transcription" -> {
                val mediaId = args["mediaId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val item = controller.uiState.value.activeProject.mediaPool.firstOrNull {
                    it.id == mediaId || it.name == mediaId
                } ?: return buildToolContent("Media item not found: $mediaId", isError = true)
                val tr = item.transcription ?: AudioSilenceAndTranscriptEngine.generateClipTranscription(context, item, "Auto")
                encodeTranscriptionJson(item.id, tr).toString()
            }

            "set_transcription" -> {
                val mediaId = args["mediaId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val lang = args["language"]?.jsonPrimitive?.contentOrNull ?: "ja"
                val item = controller.uiState.value.activeProject.mediaPool.firstOrNull {
                    it.id == mediaId || it.name == mediaId
                } ?: return buildToolContent("Media item not found: $mediaId", isError = true)

                val segArray = args["segments"] as? JsonArray
                val newTranscript: MediaTranscription = if (segArray != null && segArray.isNotEmpty()) {
                    val segs = segArray.mapIndexedNotNull { idx, el ->
                        val so = el as? JsonObject ?: return@mapIndexedNotNull null
                        val sf = so["startFrame"]?.jsonPrimitive?.longOrNull ?: 0L
                        val ef = (so["endFrame"]?.jsonPrimitive?.longOrNull ?: (sf + 24L)).coerceAtLeast(sf + 1L)
                        val txt = so["text"]?.jsonPrimitive?.contentOrNull ?: ""
                        val spk = so["speaker"]?.jsonPrimitive?.contentOrNull ?: "Speaker 1"
                        val wArr = so["words"] as? JsonArray
                        val words = wArr?.mapNotNull { wel ->
                            val wo = wel as? JsonObject ?: return@mapNotNull null
                            val ws = wo["startFrame"]?.jsonPrimitive?.longOrNull ?: sf
                            val we = (wo["endFrame"]?.jsonPrimitive?.longOrNull ?: (ws + 6L)).coerceAtLeast(ws + 1L)
                            val wt = wo["text"]?.jsonPrimitive?.contentOrNull ?: ""
                            TranscriptionWord(
                                text = wt,
                                startFrame = ws,
                                endFrame = we,
                                isFiller = wo["isFiller"]?.jsonPrimitive?.booleanOrNull ?: false,
                                isSilence = wo["isSilence"]?.jsonPrimitive?.booleanOrNull ?: (wt == "(...)")
                            )
                        } ?: emptyList()
                        TranscriptionSegment(
                            id = so["id"]?.jsonPrimitive?.contentOrNull ?: "seg_${item.id}_${idx + 1}",
                            startFrame = sf,
                            endFrame = ef,
                            text = txt,
                            speaker = spk,
                            words = words
                        )
                    }
                    MediaTranscription(language = lang, segments = segs)
                } else {
                    val plain = args["text"]?.jsonPrimitive?.contentOrNull ?: ""
                    val dur = item.durationFrames.coerceAtLeast(24L)
                    val tokens = plain.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.ifEmpty { listOf(plain) }
                    val words = tokens.mapIndexed { idx, tok ->
                        val ws = (dur * idx) / tokens.size
                        val we = if (idx == tokens.lastIndex) dur else maxOf(ws + 1L, (dur * (idx + 1)) / tokens.size)
                        TranscriptionWord(text = tok, startFrame = ws, endFrame = we, isSilence = tok == "(...)")
                    }
                    MediaTranscription(
                        language = lang,
                        segments = listOf(
                            TranscriptionSegment(
                                id = "seg_${item.id}_1",
                                startFrame = 0L,
                                endFrame = dur,
                                text = plain,
                                words = words
                            )
                        )
                    )
                }

                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Set Transcription") { p ->
                    p.copy(
                        mediaPool = p.mediaPool.map { if (it.id == item.id) it.copy(transcription = newTranscript) else it }
                    )
                }
                encodeTranscriptionJson(item.id, newTranscript).toString()
            }

            "create_subtitles_from_audio", "create_subtitles" -> {
                val requestedChars = args["charsPerLine"]?.jsonPrimitive?.intOrNull
                    ?: args["maxCharsPerLine"]?.jsonPrimitive?.intOrNull
                    ?: 42
                val opts = AutoCaptionOptions(
                    language = args["language"]?.jsonPrimitive?.contentOrNull ?: "Auto",
                    captionPreset = args["captionPreset"]?.jsonPrimitive?.contentOrNull ?: "Subtitle Default",
                    charsPerLine = requestedChars.coerceIn(1, 60),
                    lineBreak = args["lineBreak"]?.jsonPrimitive?.contentOrNull ?: "Single",
                    gapFrames = (args["gapFrames"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 10),
                    extendedLanguageSupport = args["extendedLanguageSupport"]?.jsonPrimitive?.booleanOrNull ?: false,
                    includeSpeakerName = args["includeSpeakerName"]?.jsonPrimitive?.booleanOrNull ?: false
                )
                var createdCount = 0
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Create Subtitles from Audio") { p ->
                    val tl = p.activeTimeline ?: return@mutateProject p
                    val (nextP, cnt) = AudioSilenceAndTranscriptEngine.createSubtitlesOnTimeline(
                        context = context,
                        project = p,
                        timeline = tl,
                        options = opts
                    )
                    createdCount = cnt
                    nextP
                }
                buildJsonObject {
                    put("createdSubtitlesCount", createdCount)
                    put("charsPerLine", opts.charsPerLine)
                    put("captionPreset", opts.captionPreset)
                }.toString()
            }

            "create_vertical_short" -> {
                val customName = args["name"]?.jsonPrimitive?.contentOrNull
                var summary = ""
                var newId = ""
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Created 9:16 Vertical Short") { p ->
                    val (nextP, msg) = ResolveScriptingEngine.createVerticalShortTimeline(context, p, customName)
                    summary = msg
                    newId = nextP.activeTimelineId.orEmpty()
                    nextP
                }
                buildJsonObject {
                    put("timelineId", newId)
                    put("width", 1080)
                    put("height", 1920)
                    put("summary", summary)
                }.toString()
            }

            "add_marker" -> {
                val rawFrame = args["frameId"]?.jsonPrimitive?.longOrNull
                    ?: args["frame"]?.jsonPrimitive?.longOrNull
                    ?: 0L
                val frameId = rawFrame.coerceAtLeast(0L)
                val color = args["color"]?.jsonPrimitive?.contentOrNull?.ifBlank { "Blue" } ?: "Blue"
                val name = args["name"]?.jsonPrimitive?.contentOrNull ?: "Marker"
                val note = args["note"]?.jsonPrimitive?.contentOrNull ?: ""
                val dur = (args["durationFrames"]?.jsonPrimitive?.longOrNull ?: 1L).coerceAtLeast(1L)
                val customData = args["customData"]?.jsonPrimitive?.contentOrNull ?: ""
                val marker = MarkerModel(
                    frameId = frameId,
                    color = color,
                    name = name,
                    note = note,
                    durationFrames = dur,
                    customData = customData
                )
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Added Marker '$name'") { p ->
                    val tl = p.activeTimeline ?: return@mutateProject p
                    val updatedTl = TimelineEditEngine.addOrUpdateMarker(tl, marker)
                    p.copy(timelines = p.timelines.map { if (it.id == tl.id) updatedTl else it })
                }
                buildJsonObject {
                    put("added", true)
                    put("frameId", frameId)
                    put("color", color)
                    put("name", name)
                    put("customData", customData)
                }.toString()
            }

            "apply_auto_color" -> {
                val clipId = args["clipId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val targetSet = setOfNotNull(clipId)
                var gradedCount = 0
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "MCP: Auto Color Balance") { p ->
                    val tl = p.activeTimeline ?: return@mutateProject p
                    val (nextP, cnt) = ResolveScriptingEngine.applyAutoColorToTimelineClips(context, p, tl.id, targetSet)
                    gradedCount = cnt
                    nextP
                }
                buildJsonObject { put("gradedClipsCount", gradedCount) }.toString()
            }

            "get_loudness" -> {
                val proj = controller.uiState.value.activeProject
                val reqTlId = args["timelineId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val tl = (if (reqTlId != null) proj.timelines.firstOrNull { it.id == reqTlId } else proj.activeTimeline)
                    ?: return buildToolContent("No active timeline for get_loudness", isError = true)
                val reqClipId = args["clipId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val vm = controller as? ResolveViewModelImpl
                val rawFps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
                val safeFps = (if (rawFps.isFinite() && rawFps > 0.0) rawFps else 24.0).coerceIn(1.0, 240.0)

                fun safeFinite(v: Float, fallback: Double = -70.0): Double =
                    if (v.isFinite()) v.toDouble() else fallback

                if (reqClipId != null) {
                    val rawClip = tl.clips.firstOrNull { it.id == reqClipId }
                        ?: return buildToolContent("Clip not found: $reqClipId", isError = true)
                    val linked = rawClip.linkedClipId?.let { lid -> tl.clips.firstOrNull { it.id == lid } }
                    val audClip = when {
                        rawClip.trackType == TrackType.AUDIO -> rawClip
                        linked?.trackType == TrackType.AUDIO -> linked
                        else -> rawClip
                    }
                    val (rawReading, rawSamplePeakDb) = if (vm != null) {
                        vm.measureClipAudioBs1770AndSamplePeak(proj, tl, audClip, safeFps)
                    } else {
                        measureTimelineFallbackBs1770(proj, tl.copy(clips = listOf(audClip)), safeFps) to -24.0
                    }
                    val volOffsetDb = audClip.properties.audioVolumeDb.toDouble()
                    buildJsonObject {
                        put("timelineId", tl.id)
                        put("clipId", audClip.id)
                        put("clipName", audClip.name)
                        put("standard", proj.settings.loudnessScaleName)
                        put("integratedLufs", safeFinite(rawReading.integratedLufs) + volOffsetDb)
                        put("shortTermLufs", safeFinite(rawReading.shortTermLufs) + volOffsetDb)
                        put("momentaryLufs", safeFinite(rawReading.momentaryLufs) + volOffsetDb)
                        put("loudnessRangeLu", safeFinite(rawReading.loudnessRangeLu, 0.0))
                        put("truePeakDbtp", safeFinite(rawReading.truePeakDbtp) + volOffsetDb)
                        put("samplePeakDbfs", rawSamplePeakDb + volOffsetDb)
                        put("audioVolumeDb", audClip.properties.audioVolumeDb)
                        put("targetLoudnessLufs", proj.settings.targetLoudnessLufs)
                    }.toString()
                } else {
                    val reading = if (vm != null) {
                        vm.measureTimelineAudioBs1770(proj, tl)
                    } else {
                        measureTimelineFallbackBs1770(proj, tl, safeFps)
                    }
                    buildJsonObject {
                        put("timelineId", tl.id)
                        put("timelineName", tl.name)
                        put("standard", reading.standard)
                        put("integratedLufs", safeFinite(reading.integratedLufs))
                        put("shortTermLufs", safeFinite(reading.shortTermLufs))
                        put("momentaryLufs", safeFinite(reading.momentaryLufs))
                        put("loudnessRangeLu", safeFinite(reading.loudnessRangeLu, 0.0))
                        put("truePeakDbtp", safeFinite(reading.truePeakDbtp))
                        put("targetLoudnessLufs", proj.settings.targetLoudnessLufs)
                    }.toString()
                }
            }

            "normalize_audio" -> {
                val targetLufs = args["targetLufs"]?.jsonPrimitive?.doubleOrNull
                    ?: args["targetLevel"]?.jsonPrimitive?.doubleOrNull
                    ?: -14.0
                val mode = args["mode"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: "ITU-R BS.1770-4"
                val relativeMode = args["relativeMode"]?.jsonPrimitive?.booleanOrNull ?: false
                val singleId = args["clipId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                val arrayIds = (args["clipIds"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                    ?.toSet()
                    .orEmpty()
                val targetClipIds = if (arrayIds.isNotEmpty()) arrayIds else setOfNotNull(singleId)

                val vm = controller as? ResolveViewModelImpl
                val isLiveUiMain = context != null && runCatching {
                    android.os.Looper.getMainLooper()?.thread === Thread.currentThread()
                }.getOrDefault(false)

                var count = 0
                if (vm != null && !isLiveUiMain) {
                    val beforeTl = controller.uiState.value.activeProject.activeTimeline
                    count = beforeTl?.clips?.count {
                        it.trackType == TrackType.AUDIO && (targetClipIds.isEmpty() || it.id in targetClipIds)
                    } ?: 0
                    runBlocking {
                        vm.normalizeSelectedAudioClipsSuspend(
                            clipIds = targetClipIds,
                            mode = mode,
                            targetLevel = targetLufs,
                            relativeMode = relativeMode
                        )
                    }
                } else {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Normalized Audio ($targetLufs LUFS)") { p ->
                        val tl = p.activeTimeline ?: return@mutateProject p
                        val (nextP, cnt) = ResolveScriptingEngine.normalizeTimelineAudioClipsInProject(
                            context = context,
                            project = p,
                            timelineId = tl.id,
                            targetClipIds = targetClipIds,
                            targetLufs = targetLufs
                        )
                        count = cnt
                        nextP
                    }
                }
                val afterClips = controller.uiState.value.activeProject.activeTimeline?.clips
                    ?.filter { it.trackType == TrackType.AUDIO && (targetClipIds.isEmpty() || it.id in targetClipIds) }
                    .orEmpty()
                buildJsonObject {
                    put("normalizedClipsCount", count)
                    put("mode", mode)
                    put("targetLufs", targetLufs)
                    put("relativeMode", relativeMode)
                    putJsonArray("clips") {
                        for (c in afterClips) {
                            add(buildJsonObject {
                                put("id", c.id)
                                put("name", c.name)
                                put("audioVolumeDb", c.properties.audioVolumeDb)
                            })
                        }
                    }
                }.toString()
            }

            "auto_duck_bgm" -> {
                val dialIdx = args["dialogueTrackIndex"]?.jsonPrimitive?.intOrNull ?: 1
                val bgmIdx = args["bgmTrackIndex"]?.jsonPrimitive?.intOrNull ?: 2
                val duckDb = args["duckAmountDb"]?.jsonPrimitive?.floatOrNull ?: 14f
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Enabled Sidechain BGM Ducking") { p ->
                    val tl = p.activeTimeline ?: return@mutateProject p
                    ResolveScriptingEngine.applyAutoDuckBgmOnProject(p, tl.id, dialIdx, bgmIdx, duckDb)
                }
                buildJsonObject {
                    put("sidechainDuckingEnabled", true)
                    put("dialogueTrackIndex", dialIdx)
                    put("bgmTrackIndex", bgmIdx)
                    put("duckAmountDb", duckDb)
                }.toString()
            }

            "add_render_job" -> {
                val presetStr = args["preset"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val customName = args["customFileName"]?.jsonPrimitive?.contentOrNull
                val targetDir = args["targetDirectory"]?.jsonPrimitive?.contentOrNull
                var jobId = ""
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Added Render Job") { p ->
                    val tl = p.activeTimeline ?: TimelineModel(id = "tl_1", name = "Timeline 1")
                    val normPresetKey = presetStr.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
                    val matchedPreset = DeliverPresetType.entries.firstOrNull {
                        it.displayName.equals(presetStr, ignoreCase = true) ||
                            it.name.equals(presetStr, ignoreCase = true) ||
                            it.name.equals(normPresetKey, ignoreCase = true)
                    } ?: p.deliverSettings.preset
                    val isPcm = matchedPreset == DeliverPresetType.AUDIO_ONLY ||
                        matchedPreset == DeliverPresetType.PRORES_422_HQ ||
                        matchedPreset == DeliverPresetType.DNXHR_MASTER
                    val del = p.deliverSettings.copy(
                        preset = matchedPreset,
                        format = matchedPreset.defaultFormat,
                        videoCodec = matchedPreset.defaultVideoCodec,
                        exportVideo = matchedPreset.exportVideo,
                        exportAudio = matchedPreset.exportAudio,
                        audioCodec = if (isPcm) "Linear PCM" else "AAC",
                        audioBitDepth = if (isPcm) 24 else 16,
                        customFileName = customName?.takeIf { it.isNotBlank() } ?: tl.name,
                        useTimelineNameToken = customName.isNullOrBlank(),
                        targetDirectory = targetDir ?: p.deliverSettings.targetDirectory,
                        width = if (tl.useCustomSettings) tl.customWidth else matchedPreset.defaultWidth,
                        height = if (tl.useCustomSettings) tl.customHeight else matchedPreset.defaultHeight
                    )
                    val ext = ResolveScriptingEngine.resolveDeliverFormatExtension(del.format)
                    val jobNum = (p.renderQueue.maxOfOrNull { it.jobNumber } ?: 0) + 1
                    jobId = "job_mcp_${idGen.incrementAndGet()}"
                    val outDir = del.targetDirectory.ifBlank { p.settings.projectMediaLocation }
                    val job = RenderQueueJob(
                        id = jobId,
                        jobNumber = jobNum,
                        projectName = p.name,
                        timelineId = tl.id,
                        timelineName = tl.name,
                        settings = del,
                        markInFrameSnapshot = tl.markInFrame,
                        markOutFrameSnapshot = tl.markOutFrame,
                        outputFilePath = "$outDir/${del.customFileName}.$ext",
                        state = RenderJobState.READY
                    )
                    p.copy(deliverSettings = del, renderQueue = p.renderQueue + job)
                }
                buildJsonObject { put("jobId", jobId) }.toString()
            }

            "start_rendering" -> {
                val vm = controller as? ResolveViewModelImpl
                val isLiveUiMain = context != null && runCatching {
                    android.os.Looper.getMainLooper()?.thread === Thread.currentThread()
                }.getOrDefault(false)
                if (vm != null && !isLiveUiMain) {
                    runBlocking {
                        vm.runDeliverRenderJobsSuspend(null)
                    }
                } else {
                    controller.startDeliverRenderAll()
                }
                buildJsonObject {
                    put("started", true)
                    put("queuedJobs", controller.uiState.value.activeProject.renderQueue.size)
                }.toString()
            }

            "render_timeline" -> {
                val presetStr = args["preset"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val outputPathArg = args["outputPath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val targetDirArg = args["targetDirectory"]?.jsonPrimitive?.contentOrNull?.trim()
                val customNameArg = args["customFileName"]?.jsonPrimitive?.contentOrNull?.trim()
                val formatArg = args["format"]?.jsonPrimitive?.contentOrNull?.trim()
                val videoCodecArg = args["videoCodec"]?.jsonPrimitive?.contentOrNull?.trim()
                val markInArg = args["markIn"]?.jsonPrimitive?.longOrNull
                val markOutInclusiveArg = args["markOut"]?.jsonPrimitive?.longOrNull
                val chaptersArg = args["chaptersFromMarkers"]?.jsonPrimitive?.booleanOrNull
                val chapterColorArg = args["chapterMarkerColor"]?.jsonPrimitive?.contentOrNull?.trim()
                val exportSubtitleArg = args["exportSubtitle"]?.jsonPrimitive?.booleanOrNull
                val subtitleModeArg = args["subtitleMode"]?.jsonPrimitive?.contentOrNull?.trim()

                val vm = controller as? ResolveViewModelImpl
                var jobId = ""
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "MCP: Render Timeline") { p ->
                    val baseTl = p.activeTimeline ?: TimelineModel(id = "tl_1", name = "Timeline 1")
                    val updatedTl = if (markInArg != null || markOutInclusiveArg != null) {
                        val inF = (markInArg ?: baseTl.markInFrame ?: 0L).coerceAtLeast(0L)
                        val outExclusive = markOutInclusiveArg?.let { (it + 1L).coerceAtLeast(inF + 1L) }
                            ?: baseTl.markOutFrame?.coerceAtLeast(inF + 1L)
                        baseTl.copy(markInFrame = inF, markOutFrame = outExclusive)
                    } else {
                        baseTl
                    }
                    val matchedPreset = if (presetStr.isNotEmpty()) {
                        val normPresetKey = presetStr.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
                        DeliverPresetType.entries.firstOrNull {
                            it.displayName.equals(presetStr, ignoreCase = true) ||
                                it.name.equals(presetStr, ignoreCase = true) ||
                                it.name.equals(normPresetKey, ignoreCase = true)
                        }
                    } else null
                    val basePreset = matchedPreset ?: p.deliverSettings.preset
                    val resolvedFmt = formatArg?.takeIf { it.isNotEmpty() }
                        ?: matchedPreset?.defaultFormat
                        ?: p.deliverSettings.format
                    val resolvedVCodec = videoCodecArg?.takeIf { it.isNotEmpty() }
                        ?: matchedPreset?.defaultVideoCodec
                        ?: p.deliverSettings.videoCodec
                    val isAudioOnly = resolvedFmt.equals("WAV", ignoreCase = true) || basePreset == DeliverPresetType.AUDIO_ONLY
                    val isPcm = isAudioOnly ||
                        basePreset == DeliverPresetType.PRORES_422_HQ ||
                        basePreset == DeliverPresetType.DNXHR_MASTER ||
                        resolvedVCodec.contains("ProRes", ignoreCase = true) ||
                        resolvedVCodec.contains("DNxHR", ignoreCase = true)

                    val parsedOutFile = outputPathArg.takeIf { it.isNotEmpty() }?.let { File(it) }
                    val fallbackDir = vm?.exportsDir?.absolutePath
                        ?: p.deliverSettings.targetDirectory.ifBlank { p.settings.projectMediaLocation }
                    val finalDir = parsedOutFile?.parent?.takeIf { it.isNotEmpty() }
                        ?: targetDirArg?.takeIf { it.isNotEmpty() }
                        ?: p.deliverSettings.targetDirectory.ifBlank { fallbackDir }
                    val finalStem = parsedOutFile?.nameWithoutExtension?.takeIf { it.isNotEmpty() }
                        ?: customNameArg?.takeIf { it.isNotEmpty() }
                        ?: updatedTl.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Timeline_1" }

                    val useInOut = (markInArg != null || markOutInclusiveArg != null) ||
                        (!p.deliverSettings.renderEntireTimeline && updatedTl.markInFrame != null && updatedTl.markOutFrame != null)

                    val jobSettings = p.deliverSettings.copy(
                        preset = basePreset,
                        customFileName = finalStem,
                        useTimelineNameToken = false,
                        targetDirectory = finalDir,
                        renderSingleClip = true,
                        exportVideo = !isAudioOnly && (matchedPreset?.exportVideo ?: p.deliverSettings.exportVideo),
                        exportAudio = matchedPreset?.exportAudio ?: p.deliverSettings.exportAudio,
                        format = resolvedFmt,
                        videoCodec = if (isAudioOnly) "None" else resolvedVCodec,
                        width = if (updatedTl.useCustomSettings) updatedTl.customWidth else (matchedPreset?.defaultWidth ?: p.deliverSettings.width),
                        height = if (updatedTl.useCustomSettings) updatedTl.customHeight else (matchedPreset?.defaultHeight ?: p.deliverSettings.height),
                        frameRate = if (updatedTl.useCustomSettings) updatedTl.customFps else p.settings.timelineFrameRate,
                        audioCodec = if (isPcm) "Linear PCM" else "AAC",
                        audioBitDepth = if (isPcm) 24 else 16,
                        renderEntireTimeline = !useInOut,
                        chaptersFromMarkers = chaptersArg
                            ?: if (matchedPreset == DeliverPresetType.YOUTUBE_1080P || matchedPreset == DeliverPresetType.YOUTUBE_2160P) true else p.deliverSettings.chaptersFromMarkers,
                        chapterMarkerColor = chapterColorArg?.takeIf { it.isNotEmpty() } ?: p.deliverSettings.chapterMarkerColor,
                        exportSubtitle = exportSubtitleArg ?: p.deliverSettings.exportSubtitle,
                        subtitleMode = subtitleModeArg?.takeIf { it.isNotEmpty() } ?: p.deliverSettings.subtitleMode
                    )
                    val ext = parsedOutFile?.extension?.takeIf { it.isNotEmpty() }
                        ?: ResolveScriptingEngine.resolveDeliverFormatExtension(jobSettings.format)
                    val finalOutPath = parsedOutFile?.absolutePath ?: File(finalDir, "$finalStem.$ext").absolutePath
                    val jobNum = (p.renderQueue.maxOfOrNull { it.jobNumber } ?: 0) + 1
                    jobId = "job_mcp_${idGen.incrementAndGet()}"
                    val job = RenderQueueJob(
                        id = jobId,
                        jobNumber = jobNum,
                        projectName = p.name,
                        timelineId = updatedTl.id,
                        timelineName = updatedTl.name,
                        settings = jobSettings,
                        markInFrameSnapshot = updatedTl.markInFrame,
                        markOutFrameSnapshot = updatedTl.markOutFrame,
                        outputFilePath = finalOutPath,
                        state = RenderJobState.READY
                    )
                    p.copy(
                        timelines = if (p.timelines.any { it.id == updatedTl.id }) {
                            p.timelines.map { if (it.id == updatedTl.id) updatedTl else it }
                        } else {
                            p.timelines + updatedTl
                        },
                        activeTimelineId = updatedTl.id,
                        deliverSettings = jobSettings,
                        renderQueue = p.renderQueue + job
                    )
                }

                val isLiveUiMain = context != null && runCatching {
                    android.os.Looper.getMainLooper()?.thread === Thread.currentThread()
                }.getOrDefault(false)
                if (vm != null && !isLiveUiMain) {
                    runBlocking {
                        vm.runDeliverRenderJobsSuspend(setOf(jobId))
                    }
                } else {
                    controller.startDeliverRenderJobs(setOf(jobId))
                }

                val finishedJob = controller.uiState.value.activeProject.renderQueue.firstOrNull { it.id == jobId }
                val outFile = finishedJob?.outputFilePath?.let { File(it) }
                val statusStr = finishedJob?.let { ResolveScriptingEngine.formatBlackmagicJobStatus(it.state) } ?: "Unknown"
                buildJsonObject {
                    put("jobId", jobId)
                    put("status", statusStr)
                    put("completionPercentage", finishedJob?.progressPercent ?: 0)
                    put("outputPath", finishedJob?.outputFilePath.orEmpty())
                    put("publishedUri", finishedJob?.publishedUri.orEmpty())
                    put("exists", outFile?.exists() == true)
                    put("byteSize", if (outFile?.exists() == true) outFile.length() else 0L)
                    if (!finishedJob?.errorMessage.isNullOrBlank()) {
                        put("error", finishedJob?.errorMessage)
                    }
                }.toString()
            }

            "export_interchange" -> {
                val fmtRaw = args["format"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (fmtRaw.isEmpty()) {
                    return buildToolContent("Missing 'format' in export_interchange", isError = true)
                }
                val fmtUpper = fmtRaw.uppercase(Locale.US)
                val markerColor = args["markerColorFilter"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                val proj = controller.uiState.value.activeProject
                val tl = proj.activeTimeline
                if (tl == null && fmtUpper != "CSV" && fmtUpper != "ALE") {
                    return buildToolContent("No active timeline for export_interchange ($fmtUpper)", isError = true)
                }
                val fps = if (tl != null) {
                    (if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate).coerceAtLeast(1.0)
                } else {
                    proj.settings.timelineFrameRate.coerceAtLeast(1.0)
                }
                val (ext, suffix, payload) = when (fmtUpper) {
                    "FCPXML", "XML" -> Triple("fcpxml", "", DeliverRenderEngine.exportTimelineFcpxml(proj, tl!!))
                    "EDL" -> Triple("edl", "", DeliverRenderEngine.exportTimelineCmx3600Edl(proj, tl!!))
                    "MARKERS_EDL" -> Triple("edl", "_Markers", ResolveInterchangeEngine.exportTimelineMarkersEdl(proj, tl!!, markerColor))
                    "MARKERS_CSV" -> Triple("csv", "_Markers", ResolveInterchangeEngine.exportTimelineMarkersCsv(proj, tl!!, markerColor))
                    "EDIT_INDEX_CSV" -> Triple("csv", "_EditIndex", ResolveInterchangeEngine.exportTimelineEditIndexCsv(proj, tl!!))
                    "AAF" -> Triple("aaf", "", ResolveInterchangeEngine.exportTimelineAaf(proj, tl!!))
                    "SRT" -> Triple("srt", "", DeliverRenderEngine.exportTimelineSubtitlesSrt(tl!!, fps))
                    "VTT", "WEBVTT" -> Triple("vtt", "", DeliverRenderEngine.exportTimelineSubtitlesWebVtt(tl!!, fps))
                    "DRT" -> Triple("drt", "", ResolveInterchangeEngine.exportTimelineDrt(proj, tl!!))
                    "CSV" -> Triple("csv", "_Metadata", ResolveInterchangeEngine.exportMediaPoolMetadataCsv(proj))
                    "ALE" -> Triple("ale", "_Metadata", ResolveInterchangeEngine.exportMediaPoolMetadataAle(proj))
                    else -> return buildToolContent("Unsupported export_interchange format: $fmtRaw", isError = true)
                }
                val vm = controller as? ResolveViewModelImpl
                val requestedPath = args["outputPath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val safeStem = (tl?.name ?: proj.name).replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Timeline_1" }
                val defaultDir = vm?.exportsDir ?: File(System.getProperty("java.io.tmpdir", "."), "bookcut_mcp_exports").apply { mkdirs() }
                val outFile = if (requestedPath.isNotEmpty()) File(requestedPath) else File(defaultDir, "$safeStem$suffix.$ext")
                outFile.parentFile?.mkdirs()
                outFile.writeText(payload, Charsets.UTF_8)
                controller.updateUi {
                    it.copy(
                        lastExportedUriOrPath = outFile.absolutePath,
                        statusBannerMessage = "MCP: Exported ${outFile.name}"
                    )
                }
                buildJsonObject {
                    put("format", fmtUpper)
                    put("outputPath", outFile.absolutePath)
                    put("exists", outFile.exists())
                    put("byteSize", outFile.length())
                    put("preview", payload.take(400))
                }.toString()
            }

            "get_extras_packages" -> {
                val pkgs = controller.uiState.value.extrasPackages
                buildJsonArray {
                    for (pkg in pkgs) {
                        add(buildJsonObject {
                            put("name", pkg.name)
                            put("packageId", pkg.packageId)
                            put("description", pkg.description)
                            put("downloadSizeMb", pkg.downloadSizeMb)
                            put("installedSizeMb", pkg.installedSizeMb)
                            put("status", pkg.status)
                            put("studioOnly", pkg.studioOnly)
                        })
                    }
                }.toString()
            }

            "execute_python" -> {
                val code = args["code"]?.jsonPrimitive?.contentOrNull.orEmpty()
                ResolveScriptingEngine.executeScript("Py3", code, controller, context)
            }

            "execute_lua" -> {
                val code = args["code"]?.jsonPrimitive?.contentOrNull.orEmpty()
                ResolveScriptingEngine.executeScript("Lua", code, controller, context)
            }

            "ai_edit_workflow" -> {
                val prompt = args["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty()
                ResolveScriptingEngine.executeAiCopilotPrompt(prompt, controller, context)
            }

            "export_frame_base64" -> {
                val proj = controller.uiState.value.activeProject
                val tl = proj.activeTimeline
                val frame = args["frame"]?.jsonPrimitive?.longOrNull ?: (tl?.playheadFrame ?: 0L)
                val w = (args["width"]?.jsonPrimitive?.intOrNull ?: 640).coerceIn(64, 1920)
                val h = (args["height"]?.jsonPrimitive?.intOrNull ?: 360).coerceIn(64, 1920)

                val rendered = TimelineFrameCompositor.renderTimelineFrame(
                    context = context,
                    project = proj,
                    timeline = tl,
                    frameIndex = frame.coerceAtLeast(0L),
                    width = w,
                    height = h,
                    burnInSubtitles = true,
                    burnInData = proj.settings.dataBurnInConfig.hasAnyEnabled
                )

                val tmpFile = File.createTempFile("bookcut_mcp_frame_", ".png")
                val base64Png = try {
                    DeliverRenderEngine.exportPhotoBitmapToFile(
                        argbPixels = rendered.gradedPixels,
                        width = w,
                        height = h,
                        settings = PhotoDeliverSettings(format = PhotoExportFormatType.PNG),
                        outputFile = tmpFile,
                        context = context
                    )
                    val bytes = if (tmpFile.exists()) tmpFile.readBytes() else ByteArray(0)
                    Base64.getEncoder().encodeToString(bytes)
                } finally {
                    runCatching { tmpFile.delete() }
                }

                buildJsonObject {
                    put("frame", frame)
                    put("width", w)
                    put("height", h)
                    put("mimeType", "image/png")
                    put("base64Png", base64Png)
                }.toString()
            }

            else -> {
                return buildToolContent("Unknown MCP tool: $toolName", isError = true)
            }
        }

        ResolveScriptingEngine.appendConsoleLog(
            controller = controller,
            domain = "MCP",
            isError = false,
            text = "tools/call '$toolName' -> OK"
        )
        buildToolContent(outText, isError = false)
    } catch (t: Throwable) {
        val err = "MCP tool '$toolName' error: ${t.message ?: t::class.simpleName}"
        ResolveScriptingEngine.appendConsoleLog(
            controller = controller,
            domain = "MCP",
            isError = true,
            text = err
        )
        buildToolContent(err, isError = true)
    }
}

// =========================================================================
// JSON SERIALIZATION HELPERS
// =========================================================================

internal fun ResolveMcpServer.buildProjectInfoJson(proj: ResolveProject): JsonObject {
    val activeTl = proj.activeTimeline
    return buildJsonObject {
        put("id", proj.id)
        put("name", proj.name)
        put("productVersion", "1.0.0")
        put("studioEdition", false)
        put("timelineResolutionWidth", proj.settings.timelineResolutionWidth)
        put("timelineResolutionHeight", proj.settings.timelineResolutionHeight)
        put("timelineFrameRate", proj.settings.timelineFrameRate)
        put("targetLoudnessLufs", proj.settings.targetLoudnessLufs)
        put("colorScienceMode", proj.settings.colorScienceMode.displayName)
        put("mediaPoolCount", proj.mediaPool.size)
        put("timelineCount", proj.timelines.size)
        put("activeTimelineId", activeTl?.id ?: "")
        put("activeTimelineName", activeTl?.name ?: "")
        put("renderQueueCount", proj.renderQueue.size)
    }
}

internal fun ResolveMcpServer.buildTimelineItemsJson(
    proj: ResolveProject,
    tl: TimelineModel?,
    trackFilter: String? = null
): JsonObject {
    if (tl == null) {
        return buildJsonObject {
            put("error", "No active timeline")
            putJsonArray("clips") {}
        }
    }
    val filterLower = trackFilter?.trim()?.lowercase(Locale.US).orEmpty()
    val hasTrackFilter = filterLower.isNotEmpty() && filterLower != "all"
    val matchedTrackType: TrackType? = when (filterLower) {
        "", "all" -> null
        "v", "vid", "video", "videos", "vfx", "fusion" -> TrackType.VIDEO
        "a", "aud", "audio", "audios", "fairlight", "sound" -> TrackType.AUDIO
        "s", "st", "sub", "subs", "subtitle", "subtitles", "caption", "captions" -> TrackType.SUBTITLE
        else -> TrackType.entries.firstOrNull { it.name.startsWith(filterLower.uppercase(Locale.US)) }
    }
    return buildJsonObject {
        put("timelineId", tl.id)
        put("name", tl.name)
        put("width", if (tl.useCustomSettings) tl.customWidth else proj.settings.timelineResolutionWidth)
        put("height", if (tl.useCustomSettings) tl.customHeight else proj.settings.timelineResolutionHeight)
        put("fps", if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate)
        put("durationFrames", tl.clips.maxOfOrNull { it.recordEndFrame } ?: tl.durationFrames)
        put("playheadFrame", tl.playheadFrame)
        putJsonArray("tracks") {
            for (t in tl.tracks) {
                if (hasTrackFilter && (matchedTrackType == null || t.type != matchedTrackType)) continue
                add(buildJsonObject {
                    put("id", t.id)
                    put("type", t.type.name)
                    put("index", t.index)
                    put("name", t.name)
                    put("isEnabled", t.isEnabled)
                    put("isLocked", t.isLocked)
                    put("isMuted", t.isMuted)
                })
            }
        }
        putJsonArray("clips") {
            for (c in tl.clips.sortedWith(compareBy({ it.trackType.ordinal }, { it.trackIndex }, { it.recordStartFrame }))) {
                if (hasTrackFilter && (matchedTrackType == null || c.trackType != matchedTrackType)) continue
                add(buildJsonObject {
                    put("id", c.id)
                    put("name", c.name)
                    put("trackType", c.trackType.name)
                    put("trackIndex", c.trackIndex)
                    put("recordStartFrame", c.recordStartFrame)
                    put("recordEndFrame", c.recordEndFrame)
                    put("durationFrames", c.durationFrames)
                    put("sourceStartFrame", c.sourceStartFrame)
                    put("mediaPoolItemId", c.mediaPoolItemId ?: "")
                    put("linkedClipId", c.linkedClipId ?: "")
                    put("enabled", c.enabled)
                    put("activeMulticamVideoAngle", c.activeMulticamVideoAngle)
                    put("activeMulticamAudioAngle", c.activeMulticamAudioAngle)
                    put("speedPercent", c.properties.speedPercent)
                    put("effectsCount", c.effects.size)
                    put("textContent", c.properties.textContent)
                    put("zoomX", c.properties.zoomX)
                    put("audioVolumeDb", c.properties.audioVolumeDb)
                    put("autoColorEnabled", c.autoColorEnabled)
                })
            }
        }
        putJsonArray("markers") {
            for (m in tl.markers.sortedBy { it.frameId }) {
                add(buildJsonObject {
                    put("frameId", m.frameId)
                    put("color", m.color)
                    put("name", m.name)
                    put("note", m.note)
                    put("durationFrames", m.durationFrames)
                    put("customData", m.customData)
                })
            }
        }
    }
}

/**
 * Streams the timeline mix in 4,096-sample chunks through [FairlightDspEngine.StreamingBs1770Session] for headless loudness measurement.
 * 4,096 サンプル単位でタイムラインミックスを [FairlightDspEngine.StreamingBs1770Session] に流し、BS.1770-4 ラウドネスを計測します。
 */
internal fun ResolveMcpServer.measureTimelineFallbackBs1770(
    proj: ResolveProject,
    tl: TimelineModel,
    fps: Double
): LoudnessMeterReading {
    val mediaById = proj.mediaPool.associateBy { it.id }
    tl.clips.mapNotNull { it.mediaPoolItemId }.distinct().forEach { mid ->
        mediaById[mid]?.let { item ->
            runCatching { RealAudioDecoder.ensureDecodedBlocking(context, item) }
        }
    }
    val maxEnd = (tl.clips.maxOfOrNull { it.recordEndFrame } ?: tl.durationFrames).coerceAtLeast(1L)
    val totalSamples = (((maxEnd.toDouble() / fps.coerceAtLeast(1.0)) * 48_000.0).roundToLong()).coerceAtLeast(256L)
    val lufsSession = FairlightDspEngine.StreamingBs1770Session(48_000)
    val dspSession = FairlightDspEngine.DspRenderSession()
    var off = 0L
    while (off < totalSamples) {
        val cnt = min(4096L, totalSamples - off).toInt().coerceAtLeast(1)
        val mixed = TimelineAudioMixer.mixTimelineStereoBlock(
            context = context,
            project = proj,
            timeline = tl,
            startSample48k = off,
            frameCount = cnt,
            fps = fps,
            customStrips = proj.fairlightStrips,
            monitorDim = false,
            offlineRender = true,
            dspSession = dspSession
        ).first
        lufsSession.pushInterleavedStereo(mixed, cnt)
        off += cnt.toLong()
    }
    return lufsSession.finish().copy(standard = proj.settings.loudnessScaleName)
}

internal fun ResolveMcpServer.encodeTranscriptionJson(mediaId: String, tr: MediaTranscription): JsonObject =
    buildJsonObject {
        put("mediaId", mediaId)
        put("language", tr.language)
        putJsonArray("segments") {
            for (seg in tr.segments) {
                add(buildJsonObject {
                    put("id", seg.id)
                    put("startFrame", seg.startFrame)
                    put("endFrame", seg.endFrame)
                    put("text", seg.text)
                    put("speaker", seg.speaker)
                    putJsonArray("words") {
                        for (w in seg.words) {
                            add(buildJsonObject {
                                put("text", w.text)
                                put("startFrame", w.startFrame)
                                put("endFrame", w.endFrame)
                                put("isFiller", w.isFiller)
                                put("isSilence", w.isSilence)
                            })
                        }
                    }
                })
            }
        }
    }

