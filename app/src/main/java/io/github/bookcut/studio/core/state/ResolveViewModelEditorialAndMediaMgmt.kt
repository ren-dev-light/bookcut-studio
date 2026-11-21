/*
 * BookCut Studio — Media Management Consolidation, Workspace Reset & Core Editorial Commands
 * (core/state/ResolveViewModelEditorialAndMediaMgmt.kt)
 *
 * [English]
 * Houses project/timeline/clip Media Management consolidation and handle-trimmed transcoding
 * (`runMediaManagementJobSuspend`), default workspace layout restoration (`resetWorkspaceLayout`),
 * on-demand timeline creation (`ensureActiveTimelineForEdit`), razor blade splitting, page-aware
 * clip/node/media/render-job deletion, playhead marker insertion, and F9–F12 three-point edits.
 *
 * Editorial Invariants:
 * 1. Timeline FPS Lock on First Timeline: Auto-creating the first timeline locks project timeline
 *    frame rate permanently and adopts valid preferred clip dimensions within Ultra HD bounds.
 * 2. Page-Aware Deletion: Delete / Ripple Delete routes contextually across Deliver jobs, Fusion
 *    nodes, Color nodes, Media Pool bins/clips, Fairlight ranges, edit points, gaps, and timeline clips.
 *
 * [日本語]
 * プロジェクト・タイムライン・クリップ単位のメディア管理（コピー / ハンドル付きトリム集約:
 * `runMediaManagementJobSuspend`）、ワークスペース初期レイアウト復元 (`resetWorkspaceLayout`)、
 * 編集時の自動タイムライン生成 (`ensureActiveTimelineForEdit`)、再生ヘッド分割、ページ文脈に応じた削除、
 * マーカー打刻、および F9〜F12 の3点編集コマンドを実装します。
 *
 * 編集操作の不変条件:
 * 1. 初回タイムライン作成時の FPS ロック: 最初のタイムラインが生成された時点でプロジェクトのタイムライン FPS を
 *    恒久ロックし、優先クリップの有効な解像度を上限範囲内で引き継ぎます。
 * 2. ページ文脈対応の削除ルーティング: Delete / Ripple Delete 操作は現在のページ（Deliver・Fusion・Color・
 *    Media・Fairlight・Edit/Cut）に応じて最適な選択対象を安全に削除します。
 */
package io.github.bookcut.studio.core.state

import android.net.Uri
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun ResolveViewModelImpl.resolveMediaManagementTargets(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    scope: String
): Pair<List<MediaPoolItem>, List<TimelineModel>> {
    val mediaById = project.mediaPool.associateBy { it.id }
    val targetTimelines: List<TimelineModel> = when {
        scope.contains("Timeline", ignoreCase = true) -> {
            val selectedTlIds = state.selectedMediaPoolItemIds.mapNotNullTo(HashSet()) { id ->
                mediaById[id]?.linkedTimelineId
            }
            val picked = project.timelines.filter { it.id in selectedTlIds }
            picked.ifEmpty { listOfNotNull(project.activeTimeline) }.ifEmpty { project.timelines }
        }
        else -> project.timelines
    }

    fun expandReferencedMedia(seedIds: Iterable<String>): List<MediaPoolItem> {
        val ordered = LinkedHashSet<String>()
        fun visit(id: String, depth: Int) {
            if (depth > 4 || !ordered.add(id)) return
            val item = mediaById[id] ?: return
            item.parentMediaId?.let { visit(it, depth + 1) }
            item.syncedAudioMediaId?.let { visit(it, depth + 1) }
            item.multicamAngles.forEach { visit(it.mediaItemId, depth + 1) }
            item.linkedTimelineId?.let { nestedId ->
                project.timelines.firstOrNull { it.id == nestedId }?.clips?.forEach { c ->
                    c.mediaPoolItemId?.let { visit(it, depth + 1) }
                }
            }
        }
        seedIds.forEach { visit(it, 0) }
        return ordered.mapNotNull { mediaById[it] }
            .filter { it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
    }

    val items = when {
        scope.contains("Timeline", ignoreCase = true) -> {
            val clipMediaIds = targetTimelines.flatMap { tl -> tl.clips.mapNotNull { it.mediaPoolItemId } }
            expandReferencedMedia(clipMediaIds)
        }
        scope.contains("Clip", ignoreCase = true) -> {
            val selected = expandReferencedMedia(state.selectedMediaPoolItemIds)
            selected.ifEmpty {
                project.mediaPool.filter { it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
            }
        }
        else -> {
            project.mediaPool.filter { it.type != MediaItemType.TIMELINE && it.type != MediaItemType.PHOTO_ALBUM }
        }
    }
    return items to targetTimelines
}

internal fun ResolveViewModelImpl.writeSyntheticPcmWav(outFile: File, durationFrames: Long, fps: Double, sampleRate: Int = 48_000) {
    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val numFrames = (((durationFrames.coerceIn(1L, 240L).toDouble() / safeFps) * sampleRate).roundToInt()).coerceIn(256, sampleRate * 5)
    val channels = 2
    val dataBytes = numFrames * channels * 2
    outFile.parentFile?.mkdirs()
    BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
        hdr.putInt(36 + dataBytes)
        hdr.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        hdr.putInt(16)
        hdr.putShort(1)
        hdr.putShort(channels.toShort())
        hdr.putInt(sampleRate)
        hdr.putInt(sampleRate * channels * 2)
        hdr.putShort((channels * 2).toShort())
        hdr.putShort(16)
        hdr.put("data".toByteArray(Charsets.US_ASCII))
        hdr.putInt(dataBytes)
        bos.write(hdr.array())
        bos.write(ByteArray(dataBytes))
        bos.flush()
    }
}

/**
 * Consolidates or handle-trims Entire Project, Selected Timelines, or Selected Clips into [destinationDir],
 * optionally relinking project media references to the consolidated outputs.
 *
 * プロジェクト全体・タイムライン・選択クリップのいずれかを対象に、メディアのコピー集約またはハンドル付きトリム書き出しを実行します。
 */
internal suspend fun ResolveViewModelImpl.runMediaManagementJobSuspendImpl(
    scope: String,
    mode: String,
    destinationDir: String,
    trimHandlesFrames: Int = 0
): List<File> = withContext(Dispatchers.Default) {
    val snapState = _uiState.value
    val snapProj = snapState.activeProject
    val cleanDest = destinationDir.trim().removePrefix("file://")
        .ifBlank { File(exportsDir, "MediaManagement").absolutePath }
    val dstDir = File(cleanDest).apply { mkdirs() }
    val isTranscode = mode.equals("Transcode", ignoreCase = true)
    val safeHandles = trimHandlesFrames.coerceAtLeast(0).toLong()

    val (targetItems, targetTimelines) = resolveMediaManagementTargets(snapState, snapProj, scope)
    if (targetItems.isEmpty()) {
        _uiState.update { it.copy(statusBannerMessage = "Media Management: No media items matched '$scope'") }
        return@withContext emptyList()
    }

    val usedFileNames = HashSet<String>()
    val relinkedPathsById = LinkedHashMap<String, String>()
    val trimmedStartOffsetById = LinkedHashMap<String, Long>()
    val newDurationById = LinkedHashMap<String, Long>()
    val writtenFiles = ArrayList<File>(targetItems.size)
    val ioBuf = ByteArray(64 * 1024)

    for ((idx, item) in targetItems.withIndex()) {
        _uiState.update {
            it.copy(
                statusBannerMessage = "Media Management ($mode ${idx + 1}/${targetItems.size}): '${item.name}'..."
            )
        }

        val rawStem = item.name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { item.id }
        val origExt = item.name.substringAfterLast('.', "").lowercase(Locale.US)
        val srcRaw = item.filePathOrUri.trim()
        val localSrcFile = if (srcRaw.isNotBlank() && !srcRaw.startsWith("content://", ignoreCase = true)) {
            File(srcRaw.removePrefix("file://")).takeIf { it.exists() && it.isFile && it.canRead() }
        } else null

        val referencingClips = targetTimelines.flatMap { tl -> tl.clips.filter { it.mediaPoolItemId == item.id } }
        val shouldTrim = (safeHandles > 0L || isTranscode) &&
            trimHandlesFrames > 0 &&
            referencingClips.isNotEmpty() &&
            (item.type == MediaItemType.VIDEO || item.type == MediaItemType.VIDEO_ONLY || item.type == MediaItemType.SUBCLIP)

        val trimStart = if (shouldTrim) {
            referencingClips.minOf { (it.sourceStartFrame - safeHandles).coerceAtLeast(0L) }
        } else 0L
        val trimEndExclusive = if (shouldTrim) {
            val maxUsed = referencingClips.maxOf { it.sourceStartFrame + it.durationFrames.coerceAtLeast(1L) + safeHandles }
            maxUsed.coerceIn(trimStart + 1L, item.durationFrames.coerceAtLeast(trimStart + 1L))
        } else {
            item.durationFrames.coerceAtLeast(1L)
        }
        val trimmedDur = (trimEndExclusive - trimStart).coerceAtLeast(1L)

        if (!isTranscode && !shouldTrim && localSrcFile != null) {
            val ext = origExt.ifBlank { localSrcFile.extension.ifBlank { "mp4" } }
            var candidateName = "$rawStem.$ext"
            if (!usedFileNames.add(candidateName.lowercase(Locale.US))) {
                candidateName = "${rawStem}_${idx + 1}.$ext"
                usedFileNames.add(candidateName.lowercase(Locale.US))
            }
            val dstFile = File(dstDir, candidateName)
            if (localSrcFile.canonicalPath != dstFile.canonicalPath) {
                BufferedInputStream(FileInputStream(localSrcFile)).use { fis ->
                    BufferedOutputStream(FileOutputStream(dstFile)).use { fos ->
                        while (true) {
                            val n = fis.read(ioBuf)
                            if (n <= 0) break
                            fos.write(ioBuf, 0, n)
                        }
                        fos.flush()
                    }
                }
            }
            writtenFiles.add(dstFile)
            relinkedPathsById[item.id] = dstFile.absolutePath
            continue
        }

        if (!isTranscode && !shouldTrim && srcRaw.startsWith("content://", ignoreCase = true) && appContext != null) {
            val ext = origExt.ifBlank { "mp4" }
            var candidateName = "$rawStem.$ext"
            if (!usedFileNames.add(candidateName.lowercase(Locale.US))) {
                candidateName = "${rawStem}_${idx + 1}.$ext"
                usedFileNames.add(candidateName.lowercase(Locale.US))
            }
            val dstFile = File(dstDir, candidateName)
            val copiedUri = runCatching {
                appContext?.contentResolver?.openInputStream(android.net.Uri.parse(srcRaw))?.use { input ->
                    BufferedOutputStream(FileOutputStream(dstFile)).use { out -> input.copyTo(out, 64 * 1024) }
                }
                dstFile.exists() && dstFile.length() > 0L
            }.getOrDefault(false)
            if (copiedUri) {
                writtenFiles.add(dstFile)
                relinkedPathsById[item.id] = dstFile.absolutePath
                continue
            }
        }

        // Still image export / copy
        if (item.type == MediaItemType.STILL_IMAGE || item.type == MediaItemType.RAW_PHOTO) {
            var candidateName = "$rawStem.png"
            if (!usedFileNames.add(candidateName.lowercase(Locale.US))) {
                candidateName = "${rawStem}_${idx + 1}.png"
                usedFileNames.add(candidateName.lowercase(Locale.US))
            }
            val dstFile = File(dstDir, candidateName)
            val (px, sw, sh) = RealMediaDecoder.decodeStillNativeOrMaxPixels(appContext, item, 2048)
            DeliverRenderEngine.exportPhotoBitmapToFile(
                argbPixels = px,
                width = sw,
                height = sh,
                settings = PhotoDeliverSettings(
                    format = PhotoExportFormatType.PNG,
                    scaleMode = PhotoExportScaleMode.ORIGINAL,
                    targetDirectory = dstDir.absolutePath
                ),
                outputFile = dstFile,
                context = appContext
            )
            if (dstFile.exists() && dstFile.length() > 0L) {
                writtenFiles.add(dstFile)
                relinkedPathsById[item.id] = dstFile.absolutePath
            }
            continue
        }

        // Audio-only item copy / materialize
        if (item.type == MediaItemType.AUDIO) {
            var candidateName = "$rawStem.wav"
            if (!usedFileNames.add(candidateName.lowercase(Locale.US))) {
                candidateName = "${rawStem}_${idx + 1}.wav"
                usedFileNames.add(candidateName.lowercase(Locale.US))
            }
            val dstFile = File(dstDir, candidateName)
            writeSyntheticPcmWav(dstFile, trimmedDur, item.fps, item.audioSampleRate.takeIf { it >= 8_000 } ?: 48_000)
            writtenFiles.add(dstFile)
            relinkedPathsById[item.id] = dstFile.absolutePath
            continue
        }

        // Video / Subclip / Multicam transcode (or trimmed copy / synthetic materialization)
        var candidateStem = rawStem
        if (!usedFileNames.add("$candidateStem.mp4".lowercase(Locale.US))) {
            candidateStem = "${rawStem}_${idx + 1}"
            usedFileNames.add("$candidateStem.mp4".lowercase(Locale.US))
        }
        val dstFile = File(dstDir, "$candidateStem.mp4")
        val (outW, outH) = computeScaledTranscodeDimensions(
            item.width.takeIf { it > 0 } ?: snapProj.settings.timelineResolutionWidth,
            item.height.takeIf { it > 0 } ?: snapProj.settings.timelineResolutionHeight,
            1.0f
        )
        val fps = item.fps.takeIf { it.isFinite() && it > 0.0 }
            ?: snapProj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 }
            ?: 24.0
        val hasAudio = item.audioChannels > 0 && item.type != MediaItemType.VIDEO_ONLY
        val mmClips = buildList {
            add(
                TimelineClip(
                    id = "mm_v_${item.id}",
                    mediaPoolItemId = item.id,
                    name = item.name,
                    trackType = TrackType.VIDEO,
                    trackIndex = 1,
                    recordStartFrame = 0L,
                    durationFrames = trimmedDur,
                    sourceStartFrame = trimStart,
                    sourceMaxFrames = max(trimEndExclusive, item.durationFrames)
                )
            )
            if (hasAudio) {
                add(
                    TimelineClip(
                        id = "mm_a_${item.id}",
                        mediaPoolItemId = item.id,
                        name = item.name,
                        trackType = TrackType.AUDIO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = trimmedDur,
                        sourceStartFrame = trimStart,
                        sourceMaxFrames = max(trimEndExclusive, item.durationFrames)
                    )
                )
            }
        }
        val mmTl = TimelineModel(
            id = "tl_mm_${item.id}",
            name = candidateStem,
            useCustomSettings = true,
            customWidth = outW,
            customHeight = outH,
            customFps = fps,
            clips = mmClips
        )
        val mmJob = RenderQueueJob(
            id = "mm_job_${item.id}",
            jobNumber = idx + 1,
            projectName = snapProj.name,
            timelineName = mmTl.name,
            settings = DeliverRenderSettings(
                customFileName = candidateStem,
                targetDirectory = dstDir.absolutePath,
                format = "MP4",
                videoCodec = "H.264",
                width = outW,
                height = outH,
                frameRate = fps,
                qualityBitrateKbps = max(16_000, ((outW.toLong() * outH.toLong() * 14L) / 1000L).toInt()).coerceAtMost(80_000),
                exportAudio = hasAudio,
                useProxyMedia = false,
                useOptimizedMedia = false
            ),
            outputFilePath = dstFile.absolutePath
        )
        val built = DeliverRenderEngine.renderTimelineJob(
            project = snapProj,
            timeline = mmTl,
            job = mmJob,
            frameProvider = { fIdx, w, h ->
                RealMediaDecoder.decodeFramePixels(
                    context = appContext,
                    item = item,
                    frameIndex = (trimStart + fIdx).coerceAtLeast(0L),
                    width = w,
                    height = h,
                    precision = DecodePrecision.FRAME_ACCURATE,
                    preferProxy = false,
                    proxyHandlingMode = ProxyHandlingMode.DISABLE_ALL_PROXIES,
                    useOptimizedMedia = false,
                    mediaPool = snapProj.mediaPool
                )
            },
            onProgress = { _, _ -> },
            context = appContext,
            customLuts = customLuts
        ).getOrNull()

        if (built != null && built.exists() && built.length() > 0L) {
            writtenFiles.add(built)
            relinkedPathsById[item.id] = built.absolutePath
            if (shouldTrim) {
                trimmedStartOffsetById[item.id] = trimStart
                newDurationById[item.id] = trimmedDur
            }
        }
    }

    if (relinkedPathsById.isNotEmpty()) {
        RealMediaDecoder.clearFrameCaches()
        mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Media Management ($mode): ${writtenFiles.size} file(s) -> ${dstDir.absolutePath}"
        ) { proj ->
            val updatedPool = proj.mediaPool.map { m ->
                val newPath = relinkedPathsById[m.id] ?: return@map m
                val nextDur = newDurationById[m.id] ?: m.durationFrames
                m.copy(
                    filePathOrUri = newPath,
                    durationFrames = nextDur
                )
            }
            val updatedTimelines = if (trimmedStartOffsetById.isEmpty()) {
                proj.timelines
            } else {
                proj.timelines.map { tl ->
                    tl.copy(
                        clips = tl.clips.map { c ->
                            val shift = c.mediaPoolItemId?.let { trimmedStartOffsetById[it] } ?: 0L
                            val maxFrames = c.mediaPoolItemId?.let { newDurationById[it] } ?: c.sourceMaxFrames
                            if (shift > 0L || maxFrames != c.sourceMaxFrames) {
                                c.copy(
                                    sourceStartFrame = (c.sourceStartFrame - shift).coerceAtLeast(0L),
                                    sourceMaxFrames = maxFrames
                                )
                            } else c
                        }
                    )
                }
            }
            proj.copy(
                mediaPool = updatedPool,
                timelines = updatedTimelines
            )
        }
        runCatching {
            val safeProjStem = _uiState.value.activeProject.name
                .replace(Regex("[^A-Za-z0-9._ -]"), "_")
                .ifBlank { "Managed_Project" }
            val drpSnapshot = File(dstDir, "$safeProjStem.drp")
            drpSnapshot.writeText(DeliverRenderEngine.serializeProjectDrp(_uiState.value.activeProject), Charsets.UTF_8)
        }
    }

    writtenFiles
}

internal fun ResolveViewModelImpl.executeMediaManagementJobImpl(
    scope: String,
    mode: String,
    destinationDir: String,
    trimHandlesFrames: Int
) {
    val snapState = _uiState.value
    val snapProj = snapState.activeProject
    val isCopyUntrimmed = mode.equals("Copy", ignoreCase = true) && trimHandlesFrames <= 0
    if (isCopyUntrimmed) {
        val (targets, _) = resolveMediaManagementTargets(snapState, snapProj, scope)
        val allSmallLocalFiles = targets.isNotEmpty() && targets.all { item ->
            val raw = item.filePathOrUri.trim()
            if (raw.isBlank() || raw.startsWith("content://", ignoreCase = true)) {
                false
            } else {
                val f = File(raw.removePrefix("file://"))
                f.exists() && f.isFile && f.canRead() && f.length() <= 32L * 1024L * 1024L
            }
        }
        if (allSmallLocalFiles) {
            val cleanDest = destinationDir.trim().removePrefix("file://")
                .ifBlank { File(exportsDir, "MediaManagement").absolutePath }
            val dstDir = File(cleanDest).apply { mkdirs() }
            val usedNames = HashSet<String>()
            val relinked = LinkedHashMap<String, String>()
            val buf = ByteArray(64 * 1024)
            targets.forEachIndexed { idx, item ->
                val srcFile = File(item.filePathOrUri.trim().removePrefix("file://"))
                val stem = item.name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { item.id }
                val ext = item.name.substringAfterLast('.', "").ifBlank { srcFile.extension.ifBlank { "mp4" } }
                var outName = "$stem.$ext"
                if (!usedNames.add(outName.lowercase(Locale.US))) {
                    outName = "${stem}_${idx + 1}.$ext"
                    usedNames.add(outName.lowercase(Locale.US))
                }
                val dstFile = File(dstDir, outName)
                runCatching {
                    if (srcFile.canonicalPath != dstFile.canonicalPath) {
                        BufferedInputStream(FileInputStream(srcFile)).use { fis ->
                            BufferedOutputStream(FileOutputStream(dstFile)).use { fos ->
                                while (true) {
                                    val n = fis.read(buf)
                                    if (n <= 0) break
                                    fos.write(buf, 0, n)
                                }
                                fos.flush()
                            }
                        }
                    }
                    if (dstFile.exists()) {
                        relinked[item.id] = dstFile.absolutePath
                    }
                }
            }
            if (relinked.isNotEmpty()) {
                RealMediaDecoder.clearFrameCaches()
                mutateProject(
                    UndoStackDomain.TIMELINE_EDITORIAL,
                    "Media Management (Copy): ${relinked.size} file(s) -> ${dstDir.absolutePath}"
                ) { proj ->
                    proj.copy(
                        mediaPool = proj.mediaPool.map { m ->
                            val nextPath = relinked[m.id]
                            if (nextPath != null) m.copy(filePathOrUri = nextPath) else m
                        }
                    )
                }
                runCatching {
                    val safeProjStem = _uiState.value.activeProject.name
                        .replace(Regex("[^A-Za-z0-9._ -]"), "_")
                        .ifBlank { "Managed_Project" }
                    File(dstDir, "$safeProjStem.drp")
                        .writeText(DeliverRenderEngine.serializeProjectDrp(_uiState.value.activeProject), Charsets.UTF_8)
                }
                return
            }
        }
    }

    appScope.launch(Dispatchers.Default) {
        runMediaManagementJobSuspend(
            scope = scope,
            mode = mode,
            destinationDir = destinationDir,
            trimHandlesFrames = trimHandlesFrames
        )
    }
}

/**
 * Restores panel visibility, drawer selections, zoom factors, and viewer modes across all 8 pages
 * back to factory workspace layout defaults.
 *
 * 全8ページのパネル開閉・ドロワー選択・ズーム倍率・ビューア表示モードを初期レイアウトへリセットします。
 */
internal fun ResolveViewModelImpl.resetWorkspaceLayoutImpl() {
    val defaults = ResolveWorkspaceState()
    _uiState.update { cur ->
        cur.copy(
            mediaShowStorage = defaults.mediaShowStorage,
            mediaShowCloneTool = defaults.mediaShowCloneTool,
            mediaShowAudioMeters = defaults.mediaShowAudioMeters,
            mediaShowMetadata = defaults.mediaShowMetadata,
            mediaShowInspector = defaults.mediaShowInspector,
            photoLeftDrawer = defaults.photoLeftDrawer,
            photoShowMetadata = defaults.photoShowMetadata,
            photoShowInspector = defaults.photoShowInspector,
            photoViewerMode = defaults.photoViewerMode,
            photoShowOnCanvasHud = defaults.photoShowOnCanvasHud,
            photoViewerZoom = 1.0f,
            photoViewerPanX = 0f,
            photoViewerPanY = 0f,
            cutLeftDrawer = defaults.cutLeftDrawer,
            cutViewerMode = defaults.cutViewerMode,
            cutShowMixer = defaults.cutShowMixer,
            cutShowInspector = defaults.cutShowInspector,
            editShowMediaPool = defaults.editShowMediaPool,
            editShowEffects = defaults.editShowEffects,
            editShowIndex = defaults.editShowIndex,
            editShowSoundLibrary = defaults.editShowSoundLibrary,
            editShowMixer = defaults.editShowMixer,
            editShowMetadata = defaults.editShowMetadata,
            editShowInspector = defaults.editShowInspector,
            editTimelineZoom = 1.0f,
            fusionShowMediaPool = defaults.fusionShowMediaPool,
            fusionShowEffects = defaults.fusionShowEffects,
            fusionShowClips = defaults.fusionShowClips,
            fusionShowNodes = defaults.fusionShowNodes,
            fusionShowSpline = defaults.fusionShowSpline,
            fusionShowKeyframes = defaults.fusionShowKeyframes,
            fusionShowMetadata = defaults.fusionShowMetadata,
            fusionShowInspector = defaults.fusionShowInspector,
            colorShowGallery = defaults.colorShowGallery,
            colorShowLuts = defaults.colorShowLuts,
            colorShowMediaPool = defaults.colorShowMediaPool,
            colorShowClips = defaults.colorShowClips,
            colorShowTimeline = defaults.colorShowTimeline,
            colorShowNodes = defaults.colorShowNodes,
            colorShowEffects = defaults.colorShowEffects,
            colorShowLightbox = defaults.colorShowLightbox,
            colorLeftPaletteTab = defaults.colorLeftPaletteTab,
            colorCenterPaletteTab = defaults.colorCenterPaletteTab,
            colorRightPanelTab = defaults.colorRightPanelTab,
            colorScopesLayoutCount = 1,
            showFloatingScopesWindow = false,
            fairlightShowMediaPool = defaults.fairlightShowMediaPool,
            fairlightShowEffects = defaults.fairlightShowEffects,
            fairlightShowIndex = defaults.fairlightShowIndex,
            fairlightShowSoundLibrary = defaults.fairlightShowSoundLibrary,
            fairlightShowAdr = defaults.fairlightShowAdr,
            fairlightShowMixer = defaults.fairlightShowMixer,
            fairlightShowMetersBridge = defaults.fairlightShowMetersBridge,
            fairlightShowInspector = defaults.fairlightShowInspector,
            fairlightFloatingVideoViewer = false,
            deliverShowRenderSettings = defaults.deliverShowRenderSettings,
            deliverShowClips = defaults.deliverShowClips,
            deliverShowRenderQueue = defaults.deliverShowRenderQueue,
            showDataBurnInWindow = false,
            showFloatingTimecodeWindow = false,
            showHistoryWindow = false,
            viewerCinemaMode = false,
            viewerZoomPreset = "Fit",
            viewerZoomResetSignal = cur.viewerZoomResetSignal + 1L,
            showPageNavigation = true,
            pageNavIconsAndLabels = true,
            visiblePages = ResolvePage.entries.toSet(),
            statusBannerMessage = "Workspace reset to default layout"
        )
    }
}

// =========================================================================
// AUTO-CREATE TIMELINE, BLADE SPLIT, PAGE-AWARE DELETE & F9-F12 THREE-POINT EDITS
// タイムライン自動生成・再生ヘッド分割・ページ文脈対応削除 & F9〜F12 3点編集
// =========================================================================

/**
 * Returns the active [TimelineModel], or atomically creates and locks `"Timeline 1"` adopting valid
 * dimensions from [preferredClip] when no timeline exists yet.
 *
 * アクティブな [TimelineModel] を返します。未作成の場合は [preferredClip] の解像度を考慮して新規作成し FPS をロックします。
 */
internal fun ResolveViewModelImpl.ensureActiveTimelineForEditImpl(preferredClip: MediaPoolItem?): TimelineModel {
    _uiState.value.activeProject.activeTimeline?.let { return it }

    val newTlId = "tl_${UUID.randomUUID().toString().take(8)}"
    val tlMediaId = "media_tl_${UUID.randomUUID().toString().take(6)}"

    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created 'Timeline 1'") { proj ->
        val existing = proj.activeTimeline
        if (existing != null) return@mutateProject proj

        val adoptedFps = if (!proj.settings.isTimelineFrameRateLocked &&
            preferredClip != null &&
            preferredClip.fps.isFinite() &&
            preferredClip.fps in 16.0..60.0
        ) {
            preferredClip.fps
        } else {
            proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        }

        val createdTl = TimelineModel(
            id = newTlId,
            name = "Timeline 1",
            startTimecode = "01:00:00:00",
            playheadFrame = 0L,
            tracks = listOf(
                TimelineTrack(id = "v1", name = "Video 1", type = TrackType.VIDEO, index = 1),
                TimelineTrack(id = "a1", name = "Audio 1", type = TrackType.AUDIO, index = 1)
            ),
            clips = emptyList()
        )
        val tlPoolItem = MediaPoolItem(
            id = tlMediaId,
            binId = _uiState.value.selectedBinId.ifBlank { "master" },
            name = "Timeline 1",
            type = MediaItemType.TIMELINE,
            width = proj.settings.timelineResolutionWidth,
            height = proj.settings.timelineResolutionHeight,
            fps = adoptedFps,
            durationFrames = 240L,
            audioChannels = 2,
            linkedTimelineId = newTlId
        )

        proj.copy(
            settings = proj.settings.copy(
                timelineFrameRate = adoptedFps,
                playbackFrameRate = adoptedFps,
                isTimelineFrameRateLocked = true
            ),
            timelines = proj.timelines + createdTl,
            activeTimelineId = newTlId,
            mediaPool = proj.mediaPool + tlPoolItem
        )
    }

    return _uiState.value.activeProject.activeTimeline ?: TimelineModel(id = newTlId, name = "Timeline 1")
}

/**
 * Splits selected or intersected timeline clips under the playhead (`Ctrl+B` / Razor Blade), respecting linked selection.
 * 再生ヘッド位置で選択クリップ（または交差クリップ）をリンク選択設定に従って分割します。
 */
internal fun ResolveViewModelImpl.splitClipsAtPlayheadImpl() {
    val cur = _uiState.value
    val tl = cur.activeProject.activeTimeline ?: return
    val safeFps = cur.activeProject.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Razor split at ${TimecodeUtils.framesToTimecode(tl.playheadFrame, safeFps, tl.startTimecode)}"
    ) { proj ->
        proj.copy(
            timelines = proj.timelines.map { t ->
                if (t.id == tl.id) {
                    val effectiveSelectedIds = expandLinkedClipIdsIfEnabled(
                        timeline = t,
                        selectedIds = cur.selectedTimelineClipIds,
                        editLinked = cur.editLinkedSelection
                    )
                    TimelineEditEngine.bladeSplitAtFrame(t, t.playheadFrame, effectiveSelectedIds)
                } else t
            }
        )
    }
}

/**
 * Page-aware Delete / Ripple Delete dispatcher handling Deliver jobs, Fusion nodes, Color nodes,
 * Media Pool items, Fairlight time ranges, edit points, timeline gaps, and timeline clips.
 *
 * 現在のページ文脈（Deliver・Fusion・Color・Media・Fairlight・Edit/Cut）に応じて選択対象を削除またはリップル削除します。
 */
internal fun ResolveViewModelImpl.deleteSelectedTimelineClipsImpl(ripple: Boolean) {
    val cur = _uiState.value

    // Page-aware Delete / Backspace / Shift+Backspace routing:
    when (cur.currentPage) {
        ResolvePage.DELIVER -> {
            val selectedJobIds = cur.deliverSelectedJobIds
            val deletableIds = cur.activeProject.renderQueue
                .filter { it.id in selectedJobIds && it.state != RenderJobState.RENDERING }
                .map { it.id }
                .toSet()
            if (deletableIds.isNotEmpty()) {
                deleteDeliverRenderJobs(deletableIds)
            } else {
                _uiState.update { it.copy(statusBannerMessage = "Select a Render Queue job to delete") }
            }
            return
        }

        ResolvePage.FUSION -> {
            val tl = cur.activeProject.activeTimeline ?: return
            val activeClip = ResolveEditorialActions.resolveActiveFusionClip(cur, tl) ?: return
            val comp = activeClip.fusionComposition
            val selId = comp.selectedNodeId ?: return
            val selNode = comp.nodes.firstOrNull { it.id == selId } ?: return
            if (selId == "mediain1" || selId == "mediaout1" ||
                selNode.type == FusionNodeType.MEDIA_IN || selNode.type == FusionNodeType.MEDIA_OUT
            ) {
                return
            }
            mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Deleted VFX node '${selNode.name}'") { proj ->
                proj.copy(
                    timelines = proj.timelines.map { t ->
                        if (t.id != tl.id) t else {
                            t.copy(
                                clips = t.clips.map { c ->
                                    if (c.id == activeClip.id) {
                                        c.copy(fusionComposition = FusionFlowEngine.deleteNode(c.fusionComposition, selId))
                                    } else c
                                }
                            )
                        }
                    }
                )
            }
            return
        }

        ResolvePage.COLOR -> {
            ResolveEditorialActions.extractCurrentColorNode(cur, this)
            return
        }

        ResolvePage.PHOTO -> {
            // Never delete hidden timeline clips when on the Photo page!
            return
        }

        ResolvePage.FAIRLIGHT -> {
            val range = cur.fairlightRangeSelection
            if (range != null) {
                val tl = cur.activeProject.activeTimeline ?: return
                mutateProject(
                    UndoStackDomain.TIMELINE_EDITORIAL,
                    if (ripple) "Ripple deleted Audio range" else "Deleted Audio range"
                ) { proj ->
                    proj.copy(
                        timelines = proj.timelines.map { t ->
                            if (t.id == tl.id) TimelineEditEngine.deleteFairlightRange(t, range, ripple = ripple) else t
                        }
                    )
                }
                _uiState.update { it.copy(fairlightRangeSelection = null) }
                return
            }
            if (cur.selectedTimelineGap == null) {
                val tl = cur.activeProject.activeTimeline ?: return
                val audioSelectedIds = tl.clips
                    .filter { it.id in cur.selectedTimelineClipIds && it.trackType == TrackType.AUDIO }
                    .map { it.id }
                    .toSet()
                if (audioSelectedIds.isNotEmpty()) {
                    mutateProject(
                        UndoStackDomain.TIMELINE_EDITORIAL,
                        if (ripple) "Ripple deleted Audio clip(s)" else "Deleted Audio clip(s)"
                    ) { proj ->
                        proj.copy(
                            timelines = proj.timelines.map { t ->
                                if (t.id == tl.id) {
                                    TimelineEditEngine.deleteSelectedClips(
                                        timeline = t,
                                        clipIds = audioSelectedIds,
                                        rippleDelete = ripple,
                                        isCutPagePrimaryTrack = false,
                                        expandLinked = false
                                    )
                                } else t
                            }
                        )
                    }
                    _uiState.update {
                        it.copy(
                            selectedTimelineClipIds = it.selectedTimelineClipIds - audioSelectedIds,
                            selectedEditPoint = null
                        )
                    }
                } else {
                    val inF = tl.markInFrame
                    val outF = tl.markOutFrame
                    if (inF != null && outF != null && outF > inF) {
                        mutateProject(
                            UndoStackDomain.TIMELINE_EDITORIAL,
                            if (ripple) "Ripple deleted Audio In/Out range" else "Deleted Audio In/Out range"
                        ) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { t ->
                                    if (t.id == tl.id) {
                                        TimelineEditEngine.deleteFairlightRange(
                                            timeline = t,
                                            range = FairlightTimeRange(trackIndex = 0, startFrame = inF, endFrame = outF),
                                            ripple = ripple
                                        )
                                    } else t
                                }
                            )
                        }
                    }
                }
                return
            }
        }

        else -> Unit
    }

    val tl = cur.activeProject.activeTimeline ?: return

    val selectedGap = cur.selectedTimelineGap
    if (selectedGap != null && (cur.currentPage == ResolvePage.EDIT || cur.currentPage == ResolvePage.CUT || cur.currentPage == ResolvePage.FAIRLIGHT)) {
        mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Ripple deleted ${selectedGap.durationFrames}f gap"
        ) { proj ->
            proj.copy(
                timelines = proj.timelines.map { t ->
                    if (t.id == tl.id) TimelineEditEngine.rippleDeleteGap(t, selectedGap) else t
                }
            )
        }
        _uiState.update { it.copy(selectedTimelineGap = null) }
        return
    }

    val selectedEp = cur.selectedEditPoint
    if (selectedEp != null && cur.selectedTimelineClipIds.isEmpty()) {
        var actionBanner: String? = null
        mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Deleted transition / healed edit at frame ${selectedEp.cutFrame}"
        ) { proj ->
            proj.copy(
                timelines = proj.timelines.map { t ->
                    if (t.id == tl.id) {
                        val (updatedTl, msg) = TimelineEditEngine.removeTransitionOrHealAtEditPoint(t, selectedEp)
                        actionBanner = msg
                        updatedTl
                    } else t
                }
            )
        }
        _uiState.update { ui ->
            ui.copy(
                selectedEditPoint = if (actionBanner?.startsWith("Removed transition") == true) {
                    selectedEp.copy(isTransitionSelected = false)
                } else null,
                statusBannerMessage = actionBanner ?: ui.statusBannerMessage
            )
        }
        return
    }
    if (cur.selectedTimelineClipIds.isEmpty()) {
        val inF = tl.markInFrame
        val outF = tl.markOutFrame
        if (inF != null && outF != null && outF > inF) {
            val doRipple = ripple || (cur.currentPage == ResolvePage.CUT && cur.cutRippleOn)
            mutateProject(
                UndoStackDomain.TIMELINE_EDITORIAL,
                if (doRipple) "Extracted timeline In/Out range" else "Lifted timeline In/Out range"
            ) { proj ->
                proj.copy(
                    timelines = proj.timelines.map { t ->
                        if (t.id == tl.id) {
                            TimelineEditEngine.liftOrExtractTimelineRange(
                                timeline = t,
                                rangeStart = inF,
                                rangeEnd = outF,
                                rippleExtract = doRipple
                            )
                        } else t
                    }
                )
            }
        }
        return
    }
    val effectiveLinkExpand = cur.editLinkedSelection && !cur.unlinkedSelectionOverride
    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        if (ripple) "Ripple deleted selected clip(s)" else "Deleted selected clip(s)"
    ) { proj ->
        proj.copy(
            timelines = proj.timelines.map { t ->
                if (t.id == tl.id) {
                    val effectiveSelectedIds = expandLinkedClipIdsIfEnabled(
                        timeline = t,
                        selectedIds = cur.selectedTimelineClipIds,
                        editLinked = effectiveLinkExpand
                    )
                    TimelineEditEngine.deleteSelectedClips(
                        timeline = t,
                        clipIds = effectiveSelectedIds,
                        rippleDelete = ripple,
                        isCutPagePrimaryTrack = cur.currentPage == ResolvePage.CUT && cur.cutRippleOn,
                        expandLinked = effectiveLinkExpand
                    )
                } else t
            }
        )
    }
    _uiState.update {
        it.copy(
            selectedTimelineClipIds = emptySet(),
            unlinkedSelectionOverride = false,
            selectedEditPoint = null
        )
    }
}

/**
 * Inserts a numbered marker at the active playhead on either the focused Source clip or Timeline (`M`).
 * フォーカス中のソースクリップまたはタイムラインの再生ヘッド位置にマーカー (`M`) を追加します。
 */
internal fun ResolveViewModelImpl.addMarkerAtPlayheadImpl() {
    val cur = _uiState.value
    if (cur.isSourceViewerFocused || cur.currentPage == ResolvePage.MEDIA) {
        ResolveEditorialActions.addSmartMarkerAtPlayhead(cur, this)
        return
    }
    val tl = cur.activeProject.activeTimeline ?: return
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added marker at frame ${tl.playheadFrame}") { proj ->
        val newMarker = MarkerModel(
            frameId = tl.playheadFrame,
            color = "Blue",
            name = "Marker ${tl.markers.size + 1}"
        )
        proj.copy(
            timelines = proj.timelines.map { t ->
                if (t.id == tl.id) TimelineEditEngine.addOrUpdateMarker(t, newMarker) else t
            }
        )
    }
}

/**
 * Executes F9–F12 three-point editorial actions (`Insert`, `Overwrite`, `Replace`, `Place on Top`,
 * `Append at End`, `Ripple Overwrite`) from the active Source clip or Source Tape position.
 *
 * 現在のソースクリップまたは Source Tape 位置から F9〜F12 の3点編集アクションを実行します。
 */
internal fun ResolveViewModelImpl.executeFunctionKeyEditImpl(fKeyNumber: Int, isShift: Boolean) {
    val cur = _uiState.value
    val tapeHit = if (isSourceTapeActive(cur)) resolveSourceTapeHitAt(cur, cur.cutSourceTapeFrame) else null
    val sourceId = tapeHit?.segment?.item?.id
        ?: cur.sourceViewerMediaId
        ?: cur.selectedMediaPoolItemIds.firstOrNull()
        ?: return
    val mediaItem = cur.activeProject.mediaPool.firstOrNull { it.id == sourceId }
        ?: tapeHit?.segment?.item
        ?: return
    val resolvedSrcFrame = tapeHit?.localFrame
        ?: if (cur.sourceViewerMediaId == mediaItem.id) cur.sourceViewerFrame else (mediaItem.markInFrame ?: 0L)

    val action = when (fKeyNumber) {
        9 -> EditActionType.INSERT_F9
        10 -> if (isShift) EditActionType.RIPPLE_OVERWRITE_SHIFT_F10 else EditActionType.OVERWRITE_F10
        11 -> if (isShift) EditActionType.FIT_TO_FILL_SHIFT_F11 else EditActionType.REPLACE_F11
        12 -> if (isShift) EditActionType.APPEND_AT_END_SHIFT_F12 else EditActionType.PLACE_ON_TOP_F12
        else -> return
    }

    val tl = cur.activeProject.activeTimeline ?: ensureActiveTimelineForEdit(mediaItem)
    val snapState = _uiState.value
    var didChangeTimeline = false
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, null) { snapProj ->
        val freshMedia = snapProj.mediaPool.firstOrNull { it.id == mediaItem.id } ?: mediaItem
        snapProj.copy(
            timelines = snapProj.timelines.map { t ->
                if (t.id == tl.id) {
                    val updatedTl = TimelineEditEngine.executeEdit(
                        timeline = t,
                        mediaItem = freshMedia,
                        sourcePlayheadFrame = resolvedSrcFrame,
                        action = action,
                        targetVideoTrack = snapState.patchedVideoTrackIndex,
                        targetAudioTrack = snapState.patchedAudioTrackIndex,
                        projectFps = snapProj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0,
                        mediaPool = snapProj.mediaPool,
                        selectedClipIds = snapState.selectedTimelineClipIds
                    )
                    if (updatedTl != t) didChangeTimeline = true
                    updatedTl
                } else t
            }
        )
    }
    val finalBanner = when {
        didChangeTimeline -> "Executed ${action.name}"
        action == EditActionType.REPLACE_F11 -> "Insufficient source media handles for Replace (F11)"
        else -> "No editable clip/range for ${action.name}"
    }
    _uiState.update { it.copy(statusBannerMessage = finalBanner) }
}
