/**
 * BookCut Studio — MediaPool, Folder, MediaPoolItem & Timeline Scripting DOM
 *
 * Implements `ScriptRuntime` method bindings for asset management and non-linear editorial automation:
 * - `ScriptMediaPool` & `ScriptFolder`: bin hierarchy navigation (`GetRootFolder`, `AddSubFolder`),
 *   media/timeline import (`ImportMedia`, `ImportTimelineFromFile`, `ImportFolderFromFile`), and timeline
 *   assembly (`CreateEmptyTimeline`, `CreateTimelineFromClips`, `AppendToTimeline` with subclip range dicts)
 * - `ScriptMediaPoolItem`: clip properties, camera/slate metadata, markers, flags, proxy linking, and audio transcription
 * - `ScriptTimeline`: track/clip queries (`GetItemListInTrack`), interchange export (`.fcpxml`, `.edl`, `.aaf`,
 *   `.drt`, `.srt`, `.vtt`, `.csv`, `.ale`), AI editorial (`RemoveSilence`, `CreateSubtitlesFromAudio`, `DetectSceneCuts`),
 *   stills capture (`GrabStill`, `GrabAllStills`), compound clips, and generator / Fusion title insertion
 *
 * 日本語概要:
 * メディアプール・ビン階層・メディアアイテムおよびタイムライン編集操作向けのスクリプト DOM 実装です。
 * - ビン管理、メディア取込、空タイムライン作成、サブクリップ範囲指定付き `AppendToTimeline` 構築
 * - メディアアイテムのプロパティ・メタデータ・マーカー・フラグ・プロキシ連携・文字起こし制御
 * - タイムライン上のトラック／クリップ操作、各種交換フォーマット出力、無音削除・自動字幕・シーンカット検出、
 *   ギャラリー静止画キャプチャ (`GrabStill` / `GrabAllStills`)、ジェネレータ／Fusion タイトル挿入を評価
 */
package io.github.bookcut.studio.engine.scripting

import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.FusionPipe
import io.github.bookcut.studio.core.model.FusionPortRole
import io.github.bookcut.studio.core.model.GalleryStill
import io.github.bookcut.studio.core.model.MarkerModel
import io.github.bookcut.studio.core.model.MediaBin
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.MediaTranscription
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineClipProperties
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TimelineTrack
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TranscriptionSegment
import io.github.bookcut.studio.core.model.TranscriptionWord
import io.github.bookcut.studio.core.model.UndoStackDomain
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.ResolveInterchangeEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.duplicateTimelineInProject
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.ensureProjectHasActiveTimeline
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.importMediaPathsIntoProject
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.nextScriptId
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.normalizeTimelineAudioClipsInProject
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.parseAutoCaptionOptions
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong
import kotlinx.coroutines.runBlocking

/**
 * Evaluates `MediaPool` DOM methods (bins, media/timeline import, `CreateEmptyTimeline`, `AppendToTimeline`, metadata export).
 *
 * 日本語: メディアプールのビン操作・メディア取込・タイムライン生成・追記メソッドを評価します。
 */
internal fun ScriptRuntime.evalScriptMediaPoolCall(method: String, args: List<Any?>): Any? {
    val state = controller.uiState.value
    val proj = state.activeProject
    return when (method) {
        "GetRootFolder" -> ScriptFolder("master")
        "GetCurrentFolder" -> ScriptFolder(state.selectedBinId.ifBlank { "master" })
        "SetCurrentFolder" -> {
            val folder = args.firstOrNull() as? ScriptRuntime.ScriptFolder ?: return false
            controller.updateUi { it.copy(selectedBinId = folder.binId) }
            true
        }
        "AddSubFolder" -> {
            val parentFolder = args.getOrNull(0) as? ScriptRuntime.ScriptFolder
            val folderName = args.getOrNull(1)?.toString()?.trim().orEmpty()
            if (folderName.isEmpty()) null else {
                val parentId = parentFolder?.binId ?: "master"
                val newBinId = nextScriptId("bin")
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(bins = p.bins + MediaBin(id = newBinId, name = folderName, parentBinId = parentId))
                }
                controller.updateUi { it.copy(selectedBinId = newBinId) }
                ScriptFolder(newBinId)
            }
        }
        "CreateEmptyTimeline" -> {
            val tlName = args.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Timeline ${proj.timelines.size + 1}"
            val newTlId = nextScriptId("timeline")
            val newTl = TimelineModel(id = newTlId, name = tlName)
            val container = MediaPoolItem(
                id = nextScriptId("media_tl"),
                binId = state.selectedBinId.ifBlank { "master" },
                name = tlName,
                type = MediaItemType.TIMELINE,
                width = proj.settings.timelineResolutionWidth,
                height = proj.settings.timelineResolutionHeight,
                fps = proj.settings.timelineFrameRate,
                durationFrames = newTl.durationFrames,
                videoCodec = "Timeline",
                linkedTimelineId = newTlId
            )
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    timelines = p.timelines + newTl,
                    activeTimelineId = newTlId,
                    mediaPool = p.mediaPool + container
                )
            }
            ScriptTimeline(newTlId)
        }
        "CreateTimelineFromClips" -> {
            val tlName = args.getOrNull(0)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Timeline ${proj.timelines.size + 1}"
            val clipRefs = extractMediaPoolItems(proj, args.getOrNull(1))
            val newTlId = nextScriptId("timeline")
            var workingTl = TimelineModel(id = newTlId, name = tlName)
            for (item in clipRefs) {
                workingTl = TimelineEditEngine.executeEdit(
                    timeline = workingTl,
                    mediaItem = item,
                    action = EditActionType.APPEND_AT_END_SHIFT_F12,
                    projectFps = proj.settings.timelineFrameRate,
                    mediaPool = proj.mediaPool
                )
            }
            val container = MediaPoolItem(
                id = nextScriptId("media_tl"),
                binId = state.selectedBinId.ifBlank { "master" },
                name = tlName,
                type = MediaItemType.TIMELINE,
                width = proj.settings.timelineResolutionWidth,
                height = proj.settings.timelineResolutionHeight,
                fps = proj.settings.timelineFrameRate,
                durationFrames = workingTl.durationFrames,
                videoCodec = "Timeline",
                linkedTimelineId = newTlId
            )
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    timelines = p.timelines + workingTl,
                    activeTimelineId = newTlId,
                    mediaPool = p.mediaPool + container
                )
            }
            ScriptTimeline(newTlId)
        }
        "AppendToTimeline" -> {
            val rawFirst = args.firstOrNull() ?: return emptyList<ScriptRuntime.ScriptTimelineItem>()
            val rawEntries: List<Any?> = when (rawFirst) {
                is List<*> -> rawFirst
                is Set<*> -> rawFirst.toList()
                is Iterable<*> -> rawFirst.toList()
                else -> listOf(rawFirst)
            }
            if (rawEntries.isEmpty()) return emptyList<ScriptRuntime.ScriptTimelineItem>()
            var targetTlId = ""
            var addedIds = emptyList<String>()
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                val ensured = ensureProjectHasActiveTimeline(p)
                var workingTl = ensured.activeTimeline!!
                targetTlId = workingTl.id
                val fps = if (workingTl.useCustomSettings) workingTl.customFps else ensured.settings.timelineFrameRate
                val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                val startTcOffset = TimecodeUtils.parseTimecodeToFrames(workingTl.startTimecode, safeFps).coerceAtLeast(0L)
                val newlyAddedOrdered = ArrayList<String>()

                for (entry in rawEntries) {
                    if (entry is Map<*, *>) {
                        val itemRef = entry["mediaPoolItem"] ?: entry["mediaPoolItemId"] ?: entry["clip"]
                        val item = extractMediaPoolItems(ensured, itemRef).firstOrNull() ?: continue
                        val hasExplicitPlacement = entry.containsKey("trackIndex") ||
                            entry.containsKey("track") ||
                            entry.containsKey("recordFrame") ||
                            entry.containsKey("startFrame") ||
                            entry.containsKey("endFrame") ||
                            entry.containsKey("mediaType")
                        if (!hasExplicitPlacement) {
                            val beforeSet = workingTl.clips.map { it.id }.toSet()
                            workingTl = TimelineEditEngine.executeEdit(
                                timeline = workingTl,
                                mediaItem = item,
                                action = EditActionType.APPEND_AT_END_SHIFT_F12,
                                projectFps = safeFps,
                                mediaPool = ensured.mediaPool
                            )
                            workingTl.clips.forEach { c ->
                                if (c.id !in beforeSet) newlyAddedOrdered.add(c.id)
                            }
                            continue
                        }

                        val trkIdx = (entry["trackIndex"] ?: entry["track"])
                            ?.let { toLong(it).toInt().coerceAtLeast(1) } ?: 1
                        val mediaTypeCode = entry["mediaType"]?.let { toLong(it).toInt() } ?: 0
                        val includeVideo = mediaTypeCode != 2 && item.type != MediaItemType.AUDIO
                        val includeAudio = mediaTypeCode != 1 && (item.audioChannels > 0 || item.type == MediaItemType.AUDIO)

                        if (includeVideo) {
                            while (workingTl.tracks.count { it.type == TrackType.VIDEO } < trkIdx) {
                                workingTl = TimelineEditEngine.addTrack(workingTl, TrackType.VIDEO)
                            }
                        }
                        if (includeAudio) {
                            while (workingTl.tracks.count { it.type == TrackType.AUDIO } < trkIdx) {
                                workingTl = TimelineEditEngine.addTrack(workingTl, TrackType.AUDIO)
                            }
                        }

                        val maxSrc = item.durationFrames.coerceAtLeast(1L)
                        val srcIn = (entry["startFrame"]?.let { toLong(it) }
                            ?: item.markInFrame
                            ?: item.subclipInFrame).coerceAtLeast(0L)
                        val rawEnd = entry["endFrame"]?.let { toLong(it) }
                            ?: item.markOutFrame
                            ?: item.subclipOutFrame
                            ?: maxSrc
                        // Clip append duration contract:
                        // - Video & Audio clips: endFrame is exclusive ((rawEnd - srcIn).coerceAtLeast(1L))
                        // - Still images (STILL_IMAGE / RAW_PHOTO): default to Standard Still Duration (5.0s * fps)
                        //   unless durationFrames is explicitly set or endFrame=1, startFrame=0 (1-frame still).
                        val isStillMedia = item.type == MediaItemType.STILL_IMAGE || item.type == MediaItemType.RAW_PHOTO
                        val dur = when {
                            entry.containsKey("durationFrames") -> toLong(entry["durationFrames"]).coerceAtLeast(1L)
                            isStillMedia && entry.containsKey("endFrame") && rawEnd == 1L && srcIn == 0L -> 1L
                            isStillMedia -> (5.0 * safeFps).roundToLong().coerceAtLeast(1L)
                            else -> (rawEnd - srcIn).coerceAtLeast(1L)
                        }

                        val primaryType = if (includeVideo) TrackType.VIDEO else TrackType.AUDIO
                        val trackTail = workingTl.clips
                            .filter { it.trackType == primaryType && it.trackIndex == trkIdx }
                            .maxOfOrNull { it.recordEndFrame } ?: 0L
                        val recStart = entry["recordFrame"]?.let { raw ->
                            val rf = toLong(raw)
                            if (startTcOffset > 0L && rf >= startTcOffset) (rf - startTcOffset).coerceAtLeast(0L)
                            else rf.coerceAtLeast(0L)
                        } ?: trackTail
                        val recEnd = recStart + dur

                        fun carveRangeOnTrack(clips: List<TimelineClip>, tType: TrackType, tIdx: Int): List<TimelineClip> {
                            val out = ArrayList<TimelineClip>(clips.size + 1)
                            for (c in clips) {
                                if (c.trackType != tType || c.trackIndex != tIdx) {
                                    out.add(c)
                                    continue
                                }
                                if (c.recordEndFrame <= recStart || c.recordStartFrame >= recEnd) {
                                    out.add(c)
                                } else if (c.recordStartFrame >= recStart && c.recordEndFrame <= recEnd) {
                                    // Fully overwritten
                                } else if (c.recordStartFrame < recStart && c.recordEndFrame > recEnd) {
                                    val leftDur = recStart - c.recordStartFrame
                                    val rightOff = recEnd - c.recordStartFrame
                                    val rightDur = c.recordEndFrame - recEnd
                                    out.add(c.copy(durationFrames = leftDur, linkedClipId = null))
                                    out.add(
                                        c.copy(
                                            id = nextScriptId("tl_split"),
                                            recordStartFrame = recEnd,
                                            durationFrames = rightDur,
                                            sourceStartFrame = c.sourceStartFrame + rightOff,
                                            linkedClipId = null
                                        )
                                    )
                                } else if (c.recordStartFrame < recStart) {
                                    out.add(c.copy(durationFrames = recStart - c.recordStartFrame))
                                } else {
                                    val trimHead = recEnd - c.recordStartFrame
                                    out.add(
                                        c.copy(
                                            recordStartFrame = recEnd,
                                            durationFrames = c.recordEndFrame - recEnd,
                                            sourceStartFrame = c.sourceStartFrame + trimHead
                                        )
                                    )
                                }
                            }
                            return out
                        }

                        var nextClips = workingTl.clips
                        if (includeVideo) nextClips = carveRangeOnTrack(nextClips, TrackType.VIDEO, trkIdx)
                        if (includeAudio) nextClips = carveRangeOnTrack(nextClips, TrackType.AUDIO, trkIdx)

                        val vId = if (includeVideo) nextScriptId("tl_v${trkIdx}") else null
                        val aId = if (includeAudio) nextScriptId("tl_a${trkIdx}") else null
                        if (vId != null) {
                            val vClip = TimelineClip(
                                id = vId,
                                mediaPoolItemId = item.id,
                                name = item.name,
                                trackType = TrackType.VIDEO,
                                trackIndex = trkIdx,
                                recordStartFrame = recStart,
                                durationFrames = dur,
                                sourceStartFrame = if (isStillMedia) 0L else srcIn,
                                sourceMaxFrames = if (isStillMedia) max(dur * 8L, 2400L) else maxSrc,
                                linkedClipId = aId,
                                fusionComposition = item.templateFusionComposition ?: FusionComposition.defaultPassthrough()
                            )
                            nextClips = nextClips + vClip
                            newlyAddedOrdered.add(vId)
                        }
                        if (aId != null) {
                            val aClip = TimelineClip(
                                id = aId,
                                mediaPoolItemId = item.id,
                                name = item.name,
                                trackType = TrackType.AUDIO,
                                trackIndex = trkIdx,
                                recordStartFrame = recStart,
                                durationFrames = dur,
                                sourceStartFrame = srcIn,
                                sourceMaxFrames = maxSrc,
                                linkedClipId = vId
                            )
                            nextClips = nextClips + aClip
                            if (vId == null) newlyAddedOrdered.add(aId)
                        }
                        workingTl = workingTl.copy(clips = nextClips)
                    } else {
                        val items = extractMediaPoolItems(ensured, entry)
                        for (item in items) {
                            val beforeSet = workingTl.clips.map { it.id }.toSet()
                            workingTl = TimelineEditEngine.executeEdit(
                                timeline = workingTl,
                                mediaItem = item,
                                action = EditActionType.APPEND_AT_END_SHIFT_F12,
                                projectFps = safeFps,
                                mediaPool = ensured.mediaPool
                            )
                            workingTl.clips.forEach { c ->
                                if (c.id !in beforeSet) newlyAddedOrdered.add(c.id)
                            }
                        }
                    }
                }
                addedIds = newlyAddedOrdered
                ensured.copy(
                    timelines = ensured.timelines.map { if (it.id == workingTl.id) workingTl else it }
                )
            }
            if (addedIds.isNotEmpty()) {
                val primarySelectId = controller.uiState.value.activeProject.timelines
                    .firstOrNull { it.id == targetTlId }
                    ?.clips
                    ?.lastOrNull { it.id in addedIds && it.trackType == TrackType.VIDEO }
                    ?.id ?: addedIds.last()
                controller.updateUi { it.copy(selectedTimelineClipIds = setOf(primarySelectId)) }
            }
            addedIds.map { cid -> ScriptTimelineItem(targetTlId, cid) }
        }
        "ImportMedia" -> {
            val rawArg = args.firstOrNull()
            val paths = when (rawArg) {
                is String -> listOf(rawArg)
                is List<*> -> rawArg.mapNotNull { it?.toString() }
                else -> emptyList()
            }.filter { it.isNotBlank() }
            if (paths.isEmpty()) return emptyList<ScriptRuntime.ScriptMediaPoolItem>()
            val ctx = context ?: ResolveApplication.instance
            val importedItems = importMediaPathsIntoProject(
                controller = controller,
                context = ctx,
                rawPaths = paths,
                targetBinId = state.selectedBinId.ifBlank { "master" }
            )
            importedItems.map { ScriptMediaPoolItem(it.id) }
        }
        "MoveClips" -> {
            val items = extractMediaPoolItems(proj, args.getOrNull(0))
            val targetFolder = args.getOrNull(1) as? ScriptRuntime.ScriptFolder ?: return false
            val moveIds = items.map { it.id }.toSet()
            if (moveIds.isEmpty()) return false
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    mediaPool = p.mediaPool.map { m ->
                        if (m.id in moveIds) m.copy(binId = targetFolder.binId) else m
                    }
                )
            }
            true
        }
        "AutoSyncAudio" -> {
            val items = extractMediaPoolItems(proj, args.getOrNull(0))
            val opts = args.getOrNull(1) as? Map<*, *>
            val modeVal = opts?.entries?.firstOrNull {
                it.key?.toString()?.contains("Mode", ignoreCase = true) == true ||
                    it.key?.toString()?.contains("AUDIO_SYNC_MODE", ignoreCase = true) == true
            }?.value
            // Scripting API sync mode: AUDIO_SYNC_WAV = 0 (Waveform), AUDIO_SYNC_TIMECODE = 1 (Timecode)
            val isTimecodeMode = (modeVal as? Number)?.toInt() == 1 ||
                modeVal?.toString()?.trim()?.lowercase(Locale.US) in setOf("1", "1.0", "timecode", "audio_sync_timecode")
            val byWaveform = !isTimecodeMode
            val appendTracks = opts?.entries?.firstOrNull {
                it.key?.toString()?.contains("append", ignoreCase = true) == true ||
                    it.key?.toString()?.contains("APPEND", ignoreCase = false) == true
            }?.value?.let { isTruthy(it) } ?: false

            val videoItems = items.filter { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY }
            val audioItems = items.filter { it.type == MediaItemType.AUDIO }
            if (videoItems.isEmpty() || audioItems.isEmpty()) return false
            val fps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            val ctx = context ?: ResolveApplication.instance
            val syncMap = HashMap<String, Pair<String, Long>>()
            for (v in videoItems) {
                val vStartF = TimecodeUtils.parseTimecodeToFrames(v.startTc, fps)
                val matchedAudio = if (!byWaveform) {
                    val vEndF = vStartF + v.durationFrames
                    audioItems.firstOrNull { a ->
                        val aStartF = TimecodeUtils.parseTimecodeToFrames(a.startTc, fps)
                        val aEndF = aStartF + a.durationFrames
                        maxOf(vStartF, aStartF) < minOf(vEndF, aEndF)
                    } ?: audioItems.first()
                } else {
                    audioItems.first()
                }
                val offset = if (byWaveform) {
                    RealMediaDecoder.computeWaveformSyncOffsetFrames(ctx, v, matchedAudio, fps, proj.mediaPool)
                } else {
                    val aStartF = TimecodeUtils.parseTimecodeToFrames(matchedAudio.startTc, fps)
                    vStartF - aStartF
                }
                syncMap[v.id] = matchedAudio.id to offset
            }
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    mediaPool = p.mediaPool.map { m ->
                        val pair = syncMap[m.id]
                        if (pair != null) {
                            m.copy(
                                type = if (m.type == MediaItemType.VIDEO_ONLY) MediaItemType.VIDEO else m.type,
                                syncedAudioMediaId = pair.first,
                                syncedAudioOffsetFrames = pair.second,
                                syncedAudioAppendTracks = appendTracks
                            )
                        } else m
                    }
                )
            }
            true
        }
        else -> null
    }
}

internal fun ScriptRuntime.extractMediaPoolItems(proj: ResolveProject, raw: Any?): List<MediaPoolItem> {
    val list = when (raw) {
        is List<*> -> raw
        null -> emptyList()
        else -> listOf(raw)
    }
    return list.mapNotNull { el ->
        when (el) {
            is ScriptRuntime.ScriptMediaPoolItem -> proj.mediaPool.firstOrNull { it.id == el.mediaId }
            is Map<*, *> -> {
                val sub = el["mediaPoolItem"] ?: el["clip"] ?: el["id"]
                when (sub) {
                    is ScriptRuntime.ScriptMediaPoolItem -> proj.mediaPool.firstOrNull { it.id == sub.mediaId }
                    is String -> proj.mediaPool.firstOrNull { it.id == sub || it.name == sub }
                    else -> null
                }
            }
            is String -> proj.mediaPool.firstOrNull { it.id == el || it.name == el }
            else -> null
        }
    }
}

/** Evaluates `Folder` (Media Bin) DOM methods (`GetName`, `GetClipList`, `GetSubFolderList`) / ビン操作を評価します。 */
internal fun ScriptRuntime.evalScriptFolderCall(binId: String, method: String): Any? {
    val proj = controller.uiState.value.activeProject
    val bin = proj.bins.firstOrNull { it.id == binId }
    return when (method) {
        "GetName" -> bin?.name ?: "Master"
        "GetClipList", "GetClips" -> {
            proj.mediaPool
                .filter { it.binId == binId }
                .map { ScriptMediaPoolItem(it.id) }
        }
        "GetSubFolderList", "GetSubFolders" -> {
            proj.bins
                .filter { !it.isPowerBin && it.parentBinId == binId }
                .map { ScriptFolder(it.id) }
        }
        else -> null
    }
}

internal fun ScriptRuntime.resolveScriptMediaPoolItem(mediaId: String): MediaPoolItem? =
    controller.uiState.value.activeProject.mediaPool.firstOrNull { it.id == mediaId }


/**
 * Evaluates `MediaPoolItem` DOM methods (`GetClipProperty`, `SetClipProperty`, `GetMetadata`, `SetMetadata`, markers, flags, transcription).
 *
 * 日本語: メディアプールアイテムのクリップ属性・スレートメタデータ・マーカー・文字起こし操作を評価します。
 */
internal fun ScriptRuntime.evalScriptMediaPoolItemCall(
    mediaId: String,
    method: String,
    args: List<Any?>
): Any? {
    val item = resolveScriptMediaPoolItem(mediaId) ?: return null
    return when (method) {
        "GetName" -> item.name
        "GetMediaId" -> item.id
        "GetClipProperty" -> {
            val key = args.firstOrNull()?.toString()?.trim().orEmpty()
            val props = linkedMapOf(
                "Clip Name" to item.name,
                "File Path" to item.filePathOrUri,
                "Type" to item.type.label,
                "FPS" to item.fps.toString(),
                "Frames" to item.durationFrames.toString(),
                "Resolution" to "${item.width}x${item.height}",
                "Start TC" to item.startTc,
                "Audio Ch" to item.audioChannels.toString(),
                "Clip Color" to item.clipColor,
                "Camera #" to item.cameraAngle,
                "Angle" to item.cameraAngle,
                "Reel Name" to item.reelName,
                "Synced Audio" to (item.syncedAudioMediaId ?: "")
            )
            if (key.isEmpty()) props else (props[key] ?: "")
        }
        "SetClipProperty" -> {
            val key = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val value = args.getOrNull(1)?.toString().orEmpty()
            if (key.isEmpty()) false else {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(
                        mediaPool = p.mediaPool.map { m ->
                            if (m.id != mediaId) m else when (key) {
                                "Clip Name" -> m.copy(name = value)
                                "Start TC" -> m.copy(startTc = value)
                                "Camera #", "Angle" -> m.copy(cameraAngle = value)
                                "Reel Name" -> m.copy(reelName = value)
                                "Scene" -> m.copy(scene = value)
                                "Shot" -> m.copy(shot = value)
                                "Take" -> m.copy(take = value)
                                "Clip Color" -> m.copy(clipColor = value)
                                else -> m
                            }
                        }
                    )
                }
                true
            }
        }
        "SetClipColor" -> {
            val color = args.firstOrNull()?.toString().orEmpty()
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(mediaPool = p.mediaPool.map { if (it.id == mediaId) it.copy(clipColor = color) else it })
            }
            true
        }
        "TranscribeAudio" -> {
            val lang = args.firstOrNull()?.toString() ?: "Auto"
            val tr = AudioSilenceAndTranscriptEngine.generateClipTranscription(context, item, lang)
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(mediaPool = p.mediaPool.map { if (it.id == mediaId) it.copy(transcription = tr) else it })
            }
            true
        }
        "GetTranscription" -> {
            val tr = item.transcription ?: return emptyMap<String, Any>()
            linkedMapOf(
                "language" to tr.language,
                "segments" to tr.segments.map { seg ->
                    linkedMapOf(
                        "id" to seg.id,
                        "startFrame" to seg.startFrame,
                        "endFrame" to seg.endFrame,
                        "text" to seg.text,
                        "speaker" to seg.speaker,
                        "words" to seg.words.map { w ->
                            linkedMapOf(
                                "text" to w.text,
                                "startFrame" to w.startFrame,
                                "endFrame" to w.endFrame,
                                "isFiller" to w.isFiller,
                                "isSilence" to w.isSilence
                            )
                        }
                    )
                }
            )
        }
        "SetTranscription" -> {
            val rawTr = args.firstOrNull()
            val parsed = when (rawTr) {
                is Map<*, *> -> {
                    val lang = rawTr["language"]?.toString() ?: "ja"
                    val rawSegs = (rawTr["segments"] as? List<*>) ?: emptyList<Any?>()
                    val segs = rawSegs.mapIndexedNotNull { idx, rs ->
                        val m = rs as? Map<*, *> ?: return@mapIndexedNotNull null
                        val sFrame = toLong(m["startFrame"] ?: 0L)
                        val eFrame = toLong(m["endFrame"] ?: (sFrame + 24L)).coerceAtLeast(sFrame + 1L)
                        val txt = m["text"]?.toString() ?: ""
                        val spk = m["speaker"]?.toString() ?: "Speaker 1"
                        val rawW = (m["words"] as? List<*>) ?: emptyList<Any?>()
                        val words = rawW.mapNotNull { rw ->
                            val wm = rw as? Map<*, *> ?: return@mapNotNull null
                            val ws = toLong(wm["startFrame"] ?: sFrame)
                            val we = toLong(wm["endFrame"] ?: (ws + 6L)).coerceAtLeast(ws + 1L)
                            val wt = wm["text"]?.toString() ?: ""
                            TranscriptionWord(
                                text = wt,
                                startFrame = ws,
                                endFrame = we,
                                isFiller = isTruthy(wm["isFiller"]),
                                isSilence = isTruthy(wm["isSilence"]) || wt == "(...)"
                            )
                        }
                        TranscriptionSegment(
                            id = m["id"]?.toString() ?: "seg_${mediaId}_${idx + 1}",
                            startFrame = sFrame,
                            endFrame = eFrame,
                            text = txt,
                            speaker = spk,
                            words = words
                        )
                    }
                    MediaTranscription(language = lang, segments = segs)
                }
                is String -> {
                    val dur = item.durationFrames.coerceAtLeast(24L)
                    MediaTranscription(
                        language = "ja",
                        segments = listOf(
                            TranscriptionSegment(
                                id = "seg_${mediaId}_1",
                                startFrame = 0L,
                                endFrame = dur,
                                text = rawTr,
                                words = listOf(TranscriptionWord(text = rawTr, startFrame = 0L, endFrame = dur))
                            )
                        )
                    )
                }
                else -> null
            } ?: return false
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(mediaPool = p.mediaPool.map { if (it.id == mediaId) it.copy(transcription = parsed) else it })
            }
            true
        }
        "ClearTranscription" -> {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(mediaPool = p.mediaPool.map { if (it.id == mediaId) it.copy(transcription = null) else it })
            }
            true
        }
        else -> null
    }
}

internal fun ScriptRuntime.resolveScriptTimeline(timelineId: String): TimelineModel? =
    controller.uiState.value.activeProject.timelines.firstOrNull { it.id == timelineId }


/**
 * Evaluates `Timeline` DOM methods (tracks, items, timecode, markers, NLE interchange `Export`, AI tools, stills, generators).
 *
 * 日本語: タイムラインのトラック／クリップ操作、タイムコード制御、NLE エクスポート、AI 編集機能、静止画取得を評価します。
 */
internal fun ScriptRuntime.evalScriptTimelineCall(
    timelineId: String,
    method: String,
    args: List<Any?>
): Any? {
    fun currentTl(): TimelineModel? = resolveScriptTimeline(timelineId)
    val proj = controller.uiState.value.activeProject
    val tl = currentTl() ?: return null
    return when (method) {
        "GetName" -> tl.name
        "SetName" -> {
            val n = args.firstOrNull()?.toString()?.trim().orEmpty()
            if (n.isEmpty()) false else {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(
                        timelines = p.timelines.map { if (it.id == timelineId) it.copy(name = n) else it },
                        mediaPool = p.mediaPool.map { if (it.linkedTimelineId == timelineId) it.copy(name = n) else it }
                    )
                }
                true
            }
        }
        "GetStartFrame" -> 0L
        "GetEndFrame" -> (tl.clips.maxOfOrNull { it.recordEndFrame } ?: tl.durationFrames)
        "GetTrackCount" -> {
            val trkType = parseTrackType(args.firstOrNull()?.toString()) ?: return 0L
            tl.tracks.count { it.type == trkType }.toLong()
        }
        "AddTrack" -> {
            val trkType = parseTrackType(args.firstOrNull()?.toString()) ?: return false
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    timelines = p.timelines.map {
                        if (it.id == timelineId) TimelineEditEngine.addTrack(it, trkType) else it
                    }
                )
            }
            true
        }
        "GetItemListInTrack" -> {
            val trkType = parseTrackType(args.getOrNull(0)?.toString()) ?: return emptyList<ScriptRuntime.ScriptTimelineItem>()
            val trkIdx = toLong(args.getOrNull(1) ?: 1L).toInt()
            tl.clips
                .filter { it.trackType == trkType && it.trackIndex == trkIdx }
                .sortedBy { it.recordStartFrame }
                .map { ScriptTimelineItem(timelineId, it.id) }
        }
        "AddMarker" -> {
            val frameId = toLong(args.getOrNull(0)).coerceAtLeast(0L)
            val color = args.getOrNull(1)?.toString()?.takeIf { it.isNotBlank() } ?: "Blue"
            val name = args.getOrNull(2)?.toString() ?: "Marker"
            val note = args.getOrNull(3)?.toString() ?: ""
            val dur = toLong(args.getOrNull(4) ?: 1L).coerceAtLeast(1L)
            val customData = args.getOrNull(5)?.toString() ?: ""
            val marker = MarkerModel(
                frameId = frameId,
                color = color,
                name = name,
                note = note,
                durationFrames = dur,
                customData = customData
            )
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    timelines = p.timelines.map {
                        if (it.id == timelineId) TimelineEditEngine.addOrUpdateMarker(it, marker) else it
                    }
                )
            }
            true
        }
        "GetMarkers" -> {
            val map = LinkedHashMap<Long, Map<String, Any>>()
            for (m in tl.markers.sortedBy { it.frameId }) {
                map[m.frameId] = linkedMapOf(
                    "color" to m.color,
                    "duration" to m.durationFrames,
                    "note" to m.note,
                    "name" to m.name,
                    "customData" to m.customData
                )
            }
            map
        }
        "GetMarkerByCustomData" -> {
            val targetCustomData = args.firstOrNull()?.toString().orEmpty()
            if (targetCustomData.isEmpty()) {
                emptyMap<String, Any>()
            } else {
                val hit = tl.markers.sortedBy { it.frameId }.firstOrNull { it.customData == targetCustomData }
                if (hit == null) {
                    emptyMap<String, Any>()
                } else {
                    linkedMapOf(
                        "color" to hit.color,
                        "duration" to hit.durationFrames,
                        "note" to hit.note,
                        "name" to hit.name,
                        "customData" to hit.customData,
                        "frameId" to hit.frameId
                    )
                }
            }
        }
        "UpdateMarkerCustomData" -> {
            val frameId = toLong(args.getOrNull(0))
            val newCustomData = args.getOrNull(1)?.toString() ?: ""
            val exists = tl.markers.any { it.frameId == frameId }
            if (!exists) {
                false
            } else {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(
                        timelines = p.timelines.map { t ->
                            if (t.id != timelineId) t
                            else t.copy(
                                markers = t.markers.map { m ->
                                    if (m.frameId == frameId) m.copy(customData = newCustomData) else m
                                }
                            )
                        }
                    )
                }
                true
            }
        }
        "DeleteMarkerAtFrame" -> {
            val frameNum = toLong(args.firstOrNull())
            val exists = tl.markers.any { it.frameId == frameNum }
            if (!exists) {
                false
            } else {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(
                        timelines = p.timelines.map { t ->
                            if (t.id != timelineId) t
                            else t.copy(markers = t.markers.filterNot { it.frameId == frameNum })
                        }
                    )
                }
                true
            }
        }
        "DeleteMarkersByColor" -> {
            val color = args.firstOrNull()?.toString()?.trim().orEmpty()
            if (color.isEmpty()) false else {
                val hadMatching = color.equals("All", ignoreCase = true) && tl.markers.isNotEmpty() ||
                    tl.markers.any { it.color.equals(color, ignoreCase = true) }
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(
                        timelines = p.timelines.map { t ->
                            if (t.id == timelineId) {
                                val kept = if (color.equals("All", ignoreCase = true)) {
                                    emptyList()
                                } else {
                                    t.markers.filterNot { it.color.equals(color, ignoreCase = true) }
                                }
                                t.copy(markers = kept)
                            } else t
                        }
                    )
                }
                hadMatching || tl.markers.isEmpty()
            }
        }
        "DetectSceneCuts" -> {
            val enabledVideos = tl.clips.filter { it.trackType == TrackType.VIDEO && it.enabled }
            if (enabledVideos.isEmpty()) {
                false
            } else {
                val minRec = enabledVideos.minOf { it.recordStartFrame }.coerceAtLeast(0L)
                val maxRec = enabledVideos.maxOf { it.recordEndFrame }.coerceAtLeast(minRec + 2L)
                val span = (maxRec - minRec).coerceAtLeast(2L)
                val stride = max(1L, span / 240L)
                val w = 160
                val h = 90
                val cutFrames = LinkedHashSet<Long>()
                val ctx = context ?: ResolveApplication.instance
                RealMediaDecoder.beginSceneCutAnalysis()
                try {
                    var prevPx: IntArray? = null
                    var f = minRec
                    while (f < maxRec) {
                        val px = TimelineFrameCompositor.renderTimelinePixels(
                            context = ctx,
                            project = proj,
                            timeline = tl,
                            frameIndex = f,
                            width = w,
                            height = h,
                            customLuts = controller.customLuts,
                            precision = DecodePrecision.FAST_SCRUB
                        )
                        val prev = prevPx
                        if (prev != null && f > minRec) {
                            val score = RealMediaDecoder.computeSceneCutConfidenceScore(prev, px, w, h)
                            if (score >= 42f) {
                                cutFrames.add(f)
                            }
                        }
                        prevPx = px
                        f += stride
                    }
                } finally {
                    RealMediaDecoder.endSceneCutAnalysis()
                }
                if (cutFrames.isNotEmpty()) {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                        p.copy(
                            timelines = p.timelines.map { curT ->
                                if (curT.id != timelineId) curT
                                else {
                                    var splitTl = curT
                                    for (cutF in cutFrames.sorted()) {
                                        splitTl = TimelineEditEngine.bladeSplitAtFrame(splitTl, cutF)
                                    }
                                    splitTl.copy(playheadFrame = curT.playheadFrame)
                                }
                            }
                        )
                    }
                }
                true
            }
        }
        "InsertAudioToCurrentTrackAtPlayhead" -> {
            val mediaPath = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val startOffsetSamples = toLong(args.getOrNull(1) ?: 0L).coerceAtLeast(0L)
            val durationSamples = toLong(args.getOrNull(2) ?: 0L).coerceAtLeast(0L)
            if (mediaPath.isEmpty()) {
                null
            } else {
                val existingItem = proj.mediaPool.firstOrNull {
                    it.filePathOrUri == mediaPath || it.id == mediaPath || it.name == mediaPath
                }
                val mediaItem = existingItem ?: importMediaPathsIntoProject(
                    controller = controller,
                    context = context,
                    rawPaths = listOf(mediaPath)
                ).firstOrNull()
                if (mediaItem == null) {
                    null
                } else {
                    val fps = (if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate)
                        .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                    val sr = mediaItem.audioSampleRate.takeIf { it >= 8000 } ?: 48_000
                    val srcStartFrames = ((startOffsetSamples.toDouble() / sr.toDouble()) * fps)
                        .roundToLong().coerceAtLeast(0L)
                    val durFrames = if (durationSamples > 0L) {
                        ((durationSamples.toDouble() / sr.toDouble()) * fps).roundToLong().coerceAtLeast(1L)
                    } else {
                        (mediaItem.durationFrames - srcStartFrames).coerceAtLeast(1L)
                    }
                    val targetAudioTrack = controller.uiState.value.patchedAudioTrackIndex.coerceAtLeast(1)
                    val newClipId = nextScriptId("clip_aud")
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                        val curTl = p.timelines.firstOrNull { it.id == timelineId } ?: return@mutateProject p
                        val tracksWithTarget = if (curTl.tracks.any { it.type == TrackType.AUDIO && it.index == targetAudioTrack }) {
                            curTl.tracks
                        } else {
                            (curTl.tracks + TimelineTrack(
                                id = "a$targetAudioTrack",
                                name = "Audio $targetAudioTrack",
                                type = TrackType.AUDIO,
                                index = targetAudioTrack
                            )).sortedWith(compareBy({ it.type.ordinal }, { it.index }))
                        }
                        val ph = curTl.playheadFrame.coerceAtLeast(0L)
                        val newClip = TimelineClip(
                            id = newClipId,
                            mediaPoolItemId = mediaItem.id,
                            name = mediaItem.name,
                            trackType = TrackType.AUDIO,
                            trackIndex = targetAudioTrack,
                            recordStartFrame = ph,
                            durationFrames = durFrames,
                            sourceStartFrame = srcStartFrames,
                            sourceMaxFrames = max(srcStartFrames + durFrames, mediaItem.durationFrames.coerceAtLeast(1L)),
                            enabled = true
                        )
                        val updatedTl = curTl.copy(
                            tracks = tracksWithTarget,
                            clips = curTl.clips + newClip
                        )
                        p.copy(timelines = p.timelines.map { if (it.id == timelineId) updatedTl else it })
                    }
                    ScriptTimelineItem(timelineId, newClipId)
                }
            }
        }
        "DeleteGaps" -> {
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    timelines = p.timelines.map {
                        if (it.id == timelineId) TimelineEditEngine.deleteAllGaps(it) else it
                    }
                )
            }
            true
        }
        "CreateSubtitlesFromAudio" -> {
            val dict = args.firstOrNull() as? Map<*, *>
            val opts = parseAutoCaptionOptions(dict)
            var created = 0
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                val curTl = p.timelines.firstOrNull { it.id == timelineId } ?: return@mutateProject p
                val (nextProj, cnt) = AudioSilenceAndTranscriptEngine.createSubtitlesOnTimeline(
                    context = context,
                    project = p,
                    timeline = curTl,
                    options = opts
                )
                created = cnt
                nextProj
            }
            created >= 0
        }
        "DuplicateTimeline" -> {
            val dupName = args.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotBlank() }
                ?: "${tl.name} Copy"
            var newTlId = ""
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                val curTl = p.timelines.firstOrNull { it.id == timelineId } ?: return@mutateProject p
                val (nextP, dupTl) = duplicateTimelineInProject(p, curTl, dupName)
                newTlId = dupTl.id
                nextP
            }
            if (newTlId.isNotEmpty()) ScriptTimeline(newTlId) else null
        }
        "NormalizeAudioLevel" -> {
            val rawItems = args.getOrNull(0)
            val dict = (args.getOrNull(1) as? Map<*, *>) ?: (rawItems as? Map<*, *>)
            val targetIds: Set<String> = when (rawItems) {
                is List<*> -> rawItems.mapNotNull { (it as? ScriptRuntime.ScriptTimelineItem)?.clipId }.toSet()
                is ScriptRuntime.ScriptTimelineItem -> setOf(rawItems.clipId)
                else -> emptySet()
            }
            val targetLevel = dict?.let {
                (it["targetLevel"] ?: it["targetLufs"] ?: it["level"])?.toString()?.toDoubleOrNull()
            } ?: -14.0
            val mode = dict?.get("normalizationMode")?.toString()
                ?: dict?.get("mode")?.toString()
                ?: "ITU-R BS.1770-4"
            val relativeMode = dict?.get("relative")?.let(::isTruthy)
                ?: dict?.get("relativeMode")?.let(::isTruthy)
                ?: false
            val vm = controller as? ResolveViewModelImpl
            val isLiveUiMain = context != null && runCatching {
                android.os.Looper.getMainLooper()?.thread === Thread.currentThread()
            }.getOrDefault(false)
            if (vm != null && !isLiveUiMain && controller.uiState.value.activeProject.activeTimeline?.id == timelineId) {
                runBlocking {
                    vm.normalizeSelectedAudioClipsSuspend(
                        clipIds = targetIds,
                        mode = mode,
                        targetLevel = targetLevel,
                        relativeMode = relativeMode
                    )
                }
            } else {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    normalizeTimelineAudioClipsInProject(context, p, timelineId, targetIds, targetLevel).first
                }
                if (targetIds.isNotEmpty() && vm != null) {
                    controller.normalizeSelectedAudioClips(targetIds, mode, targetLevel, relativeMode)
                }
            }
            true
        }
        "InsertTitleIntoTimeline" -> {
            val titleName = args.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "Text+"
            val isTextPlus = titleName.contains("Text+", ignoreCase = true)
            insertGeneratedClipOnVideoTrack(
                timelineId = timelineId,
                name = titleName,
                generatorType = if (isTextPlus) "Text+" else titleName,
                textContent = titleName,
                isFusionTitle = isTextPlus
            )
        }
        "InsertFusionTitleIntoTimeline", "InsertVFXTitleIntoTimeline" -> {
            val titleName = args.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "Text+"
            insertGeneratedClipOnVideoTrack(
                timelineId = timelineId,
                name = titleName,
                generatorType = "Text+",
                textContent = titleName,
                isFusionTitle = true
            )
        }
        "InsertGeneratorIntoTimeline" -> {
            val genName = args.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "Solid Color"
            insertGeneratedClipOnVideoTrack(
                timelineId = timelineId,
                name = genName,
                generatorType = genName,
                textContent = "",
                isFusionTitle = false
            )
        }
        "InsertFusionGeneratorIntoTimeline", "InsertVFXGeneratorIntoTimeline" -> {
            val genName = args.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "FastNoise"
            val matchedSpec = io.github.bookcut.studio.engine.fusion.FusionFlowEngine.ALL_TOOLS.firstOrNull {
                it.label.equals(genName, ignoreCase = true) ||
                    it.id.equals(genName, ignoreCase = true) ||
                    it.nodeType.name.equals(genName, ignoreCase = true) ||
                    (genName.contains("noise", ignoreCase = true) && it.nodeType == FusionNodeType.FAST_NOISE)
            }
            val genNodeType = matchedSpec?.nodeType ?: FusionNodeType.FAST_NOISE
            val genExtra = matchedSpec?.extraParams ?: emptyMap()
            val genNodeId = "vfxgen1"
            val genComp = FusionComposition(
                nodes = listOf(
                    FusionNode(
                        id = genNodeId,
                        name = matchedSpec?.label ?: genName,
                        type = genNodeType,
                        gridX = 160f,
                        gridY = 140f,
                        extraParams = genExtra
                    ),
                    FusionNode(
                        id = "mediaout1",
                        name = "MediaOut1",
                        type = FusionNodeType.MEDIA_OUT,
                        gridX = 480f,
                        gridY = 140f
                    )
                ),
                pipes = listOf(
                    FusionPipe(
                        id = "pipe_gen_out",
                        fromNodeId = genNodeId,
                        toNodeId = "mediaout1",
                        toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
                    )
                ),
                viewer1NodeId = genNodeId,
                viewer2NodeId = "mediaout1",
                selectedNodeId = genNodeId
            )
            insertGeneratedClipOnVideoTrack(
                timelineId = timelineId,
                name = genName,
                generatorType = "VFX Composition",
                textContent = "",
                isFusionTitle = false,
                explicitFusionComposition = genComp
            )
        }
        "InsertFusionCompositionIntoTimeline", "InsertVFXCompositionIntoTimeline" -> {
            val compName = args.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "VFX Composition"
            val emptyComp = FusionComposition(
                nodes = listOf(
                    FusionNode(
                        id = "mediaout1",
                        name = "MediaOut1",
                        type = FusionNodeType.MEDIA_OUT,
                        gridX = 480f,
                        gridY = 140f
                    )
                ),
                pipes = emptyList(),
                viewer1NodeId = null,
                viewer2NodeId = "mediaout1",
                selectedNodeId = "mediaout1"
            )
            insertGeneratedClipOnVideoTrack(
                timelineId = timelineId,
                name = compName,
                generatorType = "VFX Composition",
                textContent = "",
                isFusionTitle = false,
                explicitFusionComposition = emptyComp
            )
        }
        "CreateFusionClip", "CreateVFXClip", "CreateCompoundClip" -> {
            val isFusion = method == "CreateFusionClip" || method == "CreateVFXClip"
            val rawItems = toIterableItems(args.getOrNull(0))
            val infoMap = args.getOrNull(1) as? Map<*, *>
            val targetIds = rawItems.mapNotNull { (it as? ScriptRuntime.ScriptTimelineItem)?.clipId }.toSet()
            val chosenIds = targetIds.ifEmpty { controller.uiState.value.selectedTimelineClipIds }
            val targetClips = tl.clips.filter { it.id in chosenIds && it.trackType == TrackType.VIDEO }
            if (targetClips.isEmpty()) null else {
                val minStart = targetClips.minOf { it.recordStartFrame }
                val maxEnd = targetClips.maxOf { it.recordEndFrame }
                val dur = (maxEnd - minStart).coerceAtLeast(1L)
                val baseTrackIdx = targetClips.minOf { it.trackIndex }
                val nestedTlId = nextScriptId(if (isFusion) "tl_fc" else "tl_cc")
                val defaultContainerName = when {
                    method == "CreateVFXClip" -> "VFX Clip 1"
                    isFusion -> "Fusion Clip 1"
                    else -> "Compound Clip 1"
                }
                val clipName = (infoMap?.get("name")?.toString()?.takeIf { it.isNotBlank() })
                    ?: defaultContainerName
                val shiftedNestedClips = targetClips.map { c ->
                    c.copy(recordStartFrame = (c.recordStartFrame - minStart).coerceAtLeast(0L), linkedClipId = null)
                }
                val distinctVideoTracks = shiftedNestedClips.map { it.trackIndex }.distinct().sorted()
                val nestedTracks = distinctVideoTracks.mapIndexed { i, origTrk ->
                    TimelineTrack(id = "fc_v${i + 1}", name = "Video ${i + 1}", type = TrackType.VIDEO, index = i + 1)
                }
                val remappedNestedClips = shiftedNestedClips.map { c ->
                    c.copy(trackIndex = distinctVideoTracks.indexOf(c.trackIndex) + 1)
                }
                val nestedTl = TimelineModel(
                    id = nestedTlId,
                    name = clipName,
                    tracks = nestedTracks,
                    clips = remappedNestedClips
                )
                val multiComp = if (isFusion) {
                    FusionComposition.multiLayerFusionClip(
                        remappedNestedClips.groupBy { it.trackIndex }.entries.sortedBy { it.key }.map { (trkIdx, list) ->
                            trkIdx to list.firstOrNull()?.mediaPoolItemId
                        }
                    )
                } else {
                    FusionComposition.defaultPassthrough()
                }
                val mpItemId = nextScriptId(if (isFusion) "mp_fc" else "mp_cc")
                val containerCodec = when {
                    method == "CreateVFXClip" -> "VFX Clip"
                    isFusion -> "Fusion Clip"
                    else -> "Compound Clip"
                }
                val mpItem = MediaPoolItem(
                    id = mpItemId,
                    name = clipName,
                    type = MediaItemType.COMPOUND_CLIP,
                    width = proj.settings.timelineResolutionWidth,
                    height = proj.settings.timelineResolutionHeight,
                    fps = proj.settings.timelineFrameRate,
                    durationFrames = dur,
                    videoCodec = containerCodec,
                    audioChannels = 0,
                    audioSampleRate = 0,
                    linkedTimelineId = nestedTlId,
                    templateFusionComposition = multiComp
                )
                val outerClipId = nextScriptId(if (isFusion) "clip_fc" else "clip_cc")
                val outerClip = TimelineClip(
                    id = outerClipId,
                    mediaPoolItemId = mpItemId,
                    name = clipName,
                    trackType = TrackType.VIDEO,
                    trackIndex = baseTrackIdx,
                    recordStartFrame = minStart,
                    durationFrames = dur,
                    sourceStartFrame = 0L,
                    sourceMaxFrames = dur,
                    fusionComposition = multiComp
                )
                val removedAudioLinked = tl.clips.filter { it.id in chosenIds }.mapNotNull { it.linkedClipId }.toSet()
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(
                        mediaPool = p.mediaPool + mpItem,
                        timelines = p.timelines.map { t ->
                            if (t.id != timelineId) t else {
                                t.copy(clips = t.clips.filterNot { it.id in chosenIds || it.id in removedAudioLinked } + outerClip)
                            }
                        } + nestedTl
                    )
                }
                controller.updateUi { st -> st.copy(selectedTimelineClipIds = setOf(outerClipId)) }
                ScriptTimelineItem(timelineId, outerClipId)
            }
        }
        "Export" -> {
            val path = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val expType = args.getOrNull(1)?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
            val expSubtype = args.getOrNull(2)?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
            if (path.isEmpty()) false else {
                val fps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
                val ext = File(path).extension.uppercase(Locale.US)
                val kind = expType.ifBlank { ext }
                val isMarkersSubtype = expSubtype.contains("MARKER")
                val content = when {
                    kind.contains("EDL") && isMarkersSubtype ->
                        ResolveInterchangeEngine.exportTimelineMarkersEdl(proj, tl)
                    (kind.contains("CSV") || ext == "CSV") && isMarkersSubtype ->
                        ResolveInterchangeEngine.exportTimelineMarkersCsv(proj, tl)
                    kind == "EXPORT_TEXT_CSV" || kind == "EDIT_INDEX_CSV" ->
                        ResolveInterchangeEngine.exportTimelineEditIndexCsv(proj, tl)
                    kind.contains("CSV") ->
                        ResolveInterchangeEngine.exportTimelineEditIndexCsv(proj, tl)
                    kind.contains("SRT") -> DeliverRenderEngine.exportTimelineSubtitlesSrt(tl, fps)
                    kind.contains("VTT") -> DeliverRenderEngine.exportTimelineSubtitlesWebVtt(tl, fps)
                    kind.contains("EDL") -> DeliverRenderEngine.exportTimelineCmx3600Edl(proj, tl)
                    kind.contains("AAF") -> ResolveInterchangeEngine.exportTimelineAaf(proj, tl)
                    kind.contains("DRT") -> ResolveInterchangeEngine.exportTimelineDrt(proj, tl)
                    kind.contains("ALE") -> ResolveInterchangeEngine.exportMediaPoolMetadataAle(proj)
                    else -> DeliverRenderEngine.exportTimelineFcpxml(proj, tl)
                }
                runCatching {
                    val requestedFile = File(path)
                    var writtenFile = requestedFile
                    val directOk = runCatching {
                        writtenFile.parentFile?.mkdirs()
                        writtenFile.writeText(content, Charsets.UTF_8)
                        writtenFile.exists() && writtenFile.length() > 0L
                    }.getOrDefault(false)
                    if (!directOk) {
                        val safeFile = io.github.bookcut.studio.engine.deliver.MediaStoreExporter.resolveSafeLocalRenderFile(
                            context = io.github.bookcut.studio.ResolveApplication.instance,
                            requestedOutputPath = path,
                            fallbackFileName = requestedFile.name.ifBlank { "${tl.name}.edl" }
                        )
                        safeFile.parentFile?.mkdirs()
                        safeFile.writeText(content, Charsets.UTF_8)
                        writtenFile = safeFile
                    }
                    val okWrite = writtenFile.exists() && writtenFile.length() > 0L
                    if (okWrite) {
                        runCatching {
                            io.github.bookcut.studio.engine.deliver.MediaStoreExporter.publishRenderedFile(
                                io.github.bookcut.studio.ResolveApplication.instance,
                                writtenFile,
                                null
                            )
                        }
                    }
                    okWrite
                }.getOrDefault(false)
            }
        }
        "GetSetting" -> {
            val key = args.firstOrNull()?.toString()?.trim().orEmpty()
            val w = if (tl.useCustomSettings) tl.customWidth else proj.settings.timelineResolutionWidth
            val h = if (tl.useCustomSettings) tl.customHeight else proj.settings.timelineResolutionHeight
            val fps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
            val map = linkedMapOf(
                "useCustomSettings" to (if (tl.useCustomSettings) "1" else "0"),
                "timelineResolutionWidth" to w.toString(),
                "timelineResolutionHeight" to h.toString(),
                "timelineFrameRate" to fps.toString()
            )
            if (key.isEmpty()) map else (map[key] ?: "")
        }
        "SetSetting" -> {
            val key = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val v = args.getOrNull(1)?.toString()?.trim().orEmpty()
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    timelines = p.timelines.map { t ->
                        if (t.id != timelineId) t else {
                            val nextT = when (key) {
                                "useCustomSettings" -> t.copy(useCustomSettings = v == "1" || v.equals("true", true))
                                "timelineResolutionWidth" -> t.copy(useCustomSettings = true, customWidth = v.toIntOrNull() ?: t.customWidth)
                                "timelineResolutionHeight" -> t.copy(useCustomSettings = true, customHeight = v.toIntOrNull() ?: t.customHeight)
                                "timelineFrameRate" -> t.copy(useCustomSettings = true, customFps = v.toDoubleOrNull() ?: t.customFps)
                                else -> t
                            }.clampedForFreeEdition()
                            nextT
                        }
                    }
                )
            }
            true
        }
        "GetCurrentTimecode" -> {
            val fps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
            TimecodeUtils.framesToTimecode(tl.playheadFrame, fps, tl.startTimecode)
        }
        "SetCurrentTimecode" -> {
            val tc = args.firstOrNull()?.toString().orEmpty()
            val fps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
            val targetFrame = TimecodeUtils.resolveTimecodeEntry(tc, tl.playheadFrame, fps, tl.startTimecode)
            controller.seekTimelineFrame(targetFrame)
            true
        }
        "GrabStill" -> {
            grabStillOnTimelineAtFrame(proj, tl, tl.playheadFrame)
        }
        "GrabAllStills" -> {
            val frameSource = if (args.isNotEmpty()) toLong(args[0]).toInt() else 1
            grabAllStillsOnTimeline(proj, tl, frameSource)
        }
        else -> null
    }
}

internal fun ScriptRuntime.grabStillOnTimelineAtFrame(
    proj: ResolveProject,
    tl: TimelineModel,
    frame: Long
): ScriptRuntime.ScriptGalleryStill {
    val activeClip = tl.clips
        .filter { it.trackType == TrackType.VIDEO && it.enabled && frame in it.recordStartFrame until it.recordEndFrame }
        .maxByOrNull { it.trackIndex }
        ?: tl.clips.firstOrNull { it.trackType == TrackType.VIDEO }
    val mediaItem = activeClip?.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
    val localFrame = activeClip?.let { (frame - it.recordStartFrame).coerceAtLeast(0L) } ?: 0L
    val effectiveGraph = if (activeClip != null) {
        ColorGradingEngine.resolveEffectiveClipGrade(activeClip, mediaItem, localFrame).first
    } else {
        tl.timelineNodeGraph
    }
    val thumbW = 160
    val thumbH = 90
    val rendered = runCatching {
        TimelineFrameCompositor.renderTimelineFrame(
            context = context ?: ResolveApplication.instance,
            project = proj,
            timeline = tl,
            frameIndex = frame,
            width = thumbW,
            height = thumbH,
            bypassColorAndFusion = false,
            customLuts = controller.customLuts,
            precision = DecodePrecision.FAST_SCRUB
        ).gradedPixels.toList()
    }.getOrElse { List(thumbW * thumbH) { 0xFF1E2228.toInt() } }
    val fps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
    val albumName = proj.galleryStills.lastOrNull { !it.isPowerGrade }?.albumName?.ifBlank { "Stills 1" } ?: "Stills 1"
    val nextNum = proj.galleryStills.count { it.albumName == albumName } + 1
    val stillId = nextScriptId("still")
    val still = GalleryStill(
        id = stillId,
        label = "1.1.$nextNum",
        timecode = TimecodeUtils.framesToTimecode(frame, fps, tl.startTimecode),
        albumName = albumName,
        sourceMediaId = activeClip?.mediaPoolItemId,
        sourceFrameOffset = activeClip?.computeSourceFrameAt(frame) ?: 0L,
        nodeGraph = cloneScriptNodeGraph(effectiveGraph),
        thumbWidth = thumbW,
        thumbHeight = thumbH,
        previewArgbThumb = rendered
    )
    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
        p.copy(galleryStills = p.galleryStills + still)
    }
    return ScriptGalleryStill(proj.id, stillId)
}

internal fun ScriptRuntime.grabAllStillsOnTimeline(
    proj: ResolveProject,
    tl: TimelineModel,
    stillFrameSource: Int
): List<ScriptRuntime.ScriptGalleryStill> {
    val videoClips = tl.clips
        .filter { it.trackType == TrackType.VIDEO && it.enabled }
        .sortedWith(compareBy<TimelineClip> { it.recordStartFrame }.thenBy { it.trackIndex })
    if (videoClips.isEmpty()) return emptyList()
    val fps = if (tl.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate
    val albumName = proj.galleryStills.lastOrNull { !it.isPowerGrade }?.albumName?.ifBlank { "Stills 1" } ?: "Stills 1"
    var countInAlbum = proj.galleryStills.count { it.albumName == albumName }
    val thumbW = 160
    val thumbH = 90
    val newStills = ArrayList<GalleryStill>(videoClips.size)

    for (clip in videoClips) {
        val sampleFrame = if (stillFrameSource == 2) {
            clip.recordStartFrame + clip.durationFrames / 2L
        } else {
            clip.recordStartFrame
        }
        val mediaItem = clip.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
        val localFrame = (sampleFrame - clip.recordStartFrame).coerceAtLeast(0L)
        val effectiveGraph = ColorGradingEngine.resolveEffectiveClipGrade(clip, mediaItem, localFrame).first
        val rendered = runCatching {
            TimelineFrameCompositor.renderTimelineFrame(
                context = context ?: ResolveApplication.instance,
                project = proj,
                timeline = tl,
                frameIndex = sampleFrame,
                width = thumbW,
                height = thumbH,
                bypassColorAndFusion = false,
                customLuts = controller.customLuts,
                precision = DecodePrecision.FAST_SCRUB
            ).gradedPixels.toList()
        }.getOrElse { List(thumbW * thumbH) { 0xFF1E2228.toInt() } }
        countInAlbum++
        newStills.add(
            GalleryStill(
                id = nextScriptId("still"),
                label = "1.1.$countInAlbum",
                timecode = TimecodeUtils.framesToTimecode(sampleFrame, fps, tl.startTimecode),
                albumName = albumName,
                sourceMediaId = clip.mediaPoolItemId,
                sourceFrameOffset = clip.computeSourceFrameAt(sampleFrame),
                nodeGraph = cloneScriptNodeGraph(effectiveGraph),
                thumbWidth = thumbW,
                thumbHeight = thumbH,
                previewArgbThumb = rendered
            )
        )
    }
    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
        p.copy(galleryStills = p.galleryStills + newStills)
    }
    return newStills.map { ScriptGalleryStill(proj.id, it.id) }
}

internal fun ScriptRuntime.insertGeneratedClipOnVideoTrack(
    timelineId: String,
    name: String,
    generatorType: String?,
    textContent: String,
    isFusionTitle: Boolean,
    explicitFusionComposition: FusionComposition? = null
): ScriptRuntime.ScriptTimelineItem {
    val clipId = nextScriptId("tl_gen")
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
        val curTl = p.timelines.firstOrNull { it.id == timelineId } ?: return@mutateProject p
        val fps = if (curTl.useCustomSettings) curTl.customFps else p.settings.timelineFrameRate
        val dur = (fps * 5.0).roundToLong().coerceAtLeast(24L)
        val targetTrackIdx = curTl.tracks
            .filter { it.type == TrackType.VIDEO && !it.isLocked }
            .maxOfOrNull { it.index } ?: 1
        val startFrame = curTl.playheadFrame.coerceAtLeast(0L)

        val fusionComp = explicitFusionComposition ?: if (isFusionTitle) {
            FusionComposition(
                nodes = listOf(
                    FusionNode(
                        id = "textplus1",
                        name = "Text1",
                        type = FusionNodeType.TEXT_PLUS,
                        gridX = 160f,
                        gridY = 140f,
                        styledText = textContent.ifBlank { name }
                    ),
                    FusionNode(
                        id = "mediaout1",
                        name = "MediaOut1",
                        type = FusionNodeType.MEDIA_OUT,
                        gridX = 480f,
                        gridY = 140f
                    )
                ),
                pipes = listOf(
                    FusionPipe(
                        id = "pipe_txt_out",
                        fromNodeId = "textplus1",
                        toNodeId = "mediaout1",
                        toPortRole = FusionPortRole.YELLOW_PRIMARY_BG
                    )
                ),
                viewer1NodeId = "textplus1",
                viewer2NodeId = "mediaout1",
                selectedNodeId = "textplus1"
            )
        } else {
            FusionComposition.defaultPassthrough()
        }

        val newClip = TimelineClip(
            id = clipId,
            mediaPoolItemId = null,
            name = name,
            trackType = TrackType.VIDEO,
            trackIndex = targetTrackIdx,
            recordStartFrame = startFrame,
            durationFrames = dur,
            sourceStartFrame = 0L,
            sourceMaxFrames = dur,
            generatorType = generatorType,
            properties = TimelineClipProperties(textContent = textContent),
            fusionComposition = fusionComp
        )
        val updatedTl = curTl.copy(clips = curTl.clips + newClip)
        p.copy(timelines = p.timelines.map { if (it.id == timelineId) updatedTl else it })
    }
    return ScriptTimelineItem(timelineId, clipId)
}
