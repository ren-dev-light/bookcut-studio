/*
 * BookCut Studio — Composite Timeline Frame Evaluation, Deliver Render Queue & Photo Export
 * (core/state/ResolveViewModelDeliverRender.kt)
 *
 * [English]
 * Connects [ResolveViewModelImpl] to [TimelineFrameCompositor] and [DeliverRenderEngine] to evaluate
 * full-pipeline video frames (`renderCompositeTimelineFrame`), execute and cancel queued multi-format
 * Deliver render jobs (`startDeliverRenderJobs`, `runDeliverRenderAllSuspend`, `cancelDeliverRender`),
 * and batch-export graded stills from Photo Albums (`runPhotoQuickExportSuspend`).
 *
 * Render Pipeline Invariants:
 * 1. Export vs. Interactive Proxy Policy: Interactive viewer renders honor workspace proxy/optimized
 *    media preferences and populate Smart Render Cache markers, whereas Deliver exports default to
 *    camera originals unless `deliverSettings.useProxyMedia` is explicitly enabled.
 * 2. Scoped Storage Publishing: Completed local files are mirrored to Android `MediaStore` / SAF
 *    destinations when configured while reporting per-job progress and cancellation states cleanly.
 *
 * [日本語]
 * [TimelineFrameCompositor] と [DeliverRenderEngine] を連携させ、フルパイプライン合成フレーム評価
 * (`renderCompositeTimelineFrame`)、Deliver レンダーキューの非同期実行・進捗更新・キャンセル制御
 * (`startDeliverRenderJobs` / `runDeliverRenderAllSuspend` / `cancelDeliverRender`)、および
 * Photo アルバムの一括クイック書き出し (`runPhotoQuickExportSuspend`) を実装します。
 *
 * レンダーパイプラインの不変条件:
 * 1. プレビューと本番書き出しのデコード分離: 通常プレビュー時はプロキシ/最適化メディア設定を適用してレンダーキャッシュを
 *    記録する一方、Deliver 書き出し時は明示指定がない限りカメラオリジナル品質を優先します。
 * 2. Scoped Storage 連携: レンダリング完了ファイルは必要に応じて Android `MediaStore` や SAF 出力先へ発行され、
 *    ジョブ単位の進捗率・エラー・キャンセル状態をリアクティブに反映します。
 */
package io.github.bookcut.studio.core.state

import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.MediaStoreExporter
import io.github.bookcut.studio.engine.deliver.ResolveInterchangeEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =========================================================================
// FULL COMPOSITED + COLOR-GRADED TIMELINE FRAME EVALUATION & DELIVER RENDER
// フルパイプライン合成フレーム評価・Deliver レンダーキュー実行 & 写真一括書き出し
// =========================================================================

/**
 * Evaluates a complete timeline video frame at [frameIndex] (`width` x `height` `ARGB_8888`)
 * via the unified [TimelineFrameCompositor] pipeline, applying proxy/optimized media policies
 * and recording Smart/User Render Cache frame hits during interactive preview.
 *
 * [TimelineFrameCompositor] パイプラインを通じて指定フレームの最終合成映像 (`ARGB_8888`) を評価します。
 * プレビュー時はプロキシ/最適化メディア設定を反映し、レンダーキャッシュ済みフレームを記録します。
 */
internal fun ResolveViewModelImpl.renderCompositeTimelineFrameImpl(
    project: ResolveProject,
    timeline: TimelineModel,
    frameIndex: Long,
    width: Int,
    height: Int,
    bypassGrades: Boolean = false,
    forDeliverExport: Boolean = false,
    proxyHandlingMode: ProxyHandlingMode? = null,
    useOptimizedMedia: Boolean? = null
): IntArray {
    val w = width.coerceIn(16, 3840)
    val h = height.coerceIn(16, 3840)
    val effectiveProxyMode = proxyHandlingMode ?: if (forDeliverExport) {
        if (project.deliverSettings.useProxyMedia) {
            ProxyHandlingMode.PREFER_PROXIES
        } else {
            ProxyHandlingMode.PREFER_CAMERA_ORIGINALS
        }
    } else {
        project.settings.proxyHandlingModeEnum
    }
    val effectiveOptMedia = useOptimizedMedia ?: if (forDeliverExport) {
        project.deliverSettings.useOptimizedMedia
    } else {
        _uiState.value.useOptimizedMediaIfAvailable
    }
    val pixels = TimelineFrameCompositor.renderTimelinePixels(
        context = appContext,
        project = project,
        timeline = timeline,
        frameIndex = frameIndex,
        width = w,
        height = h,
        bypassColorAndFusion = bypassGrades,
        customLuts = customLuts,
        proxyHandlingMode = effectiveProxyMode,
        useOptimizedMedia = effectiveOptMedia,
        forDeliverExport = forDeliverExport
    )
    if (!forDeliverExport && !bypassGrades) {
        recordRenderedTimelineCacheFrame(project, timeline, frameIndex)
    }
    return pixels
}

internal fun ResolveViewModelImpl.startDeliverRenderAllImpl() {
    startDeliverRenderJobs(null)
}

/**
 * Pre-marks matching `READY` render queue jobs as `RENDERING` synchronously and launches the
 * background Deliver Render Queue coroutine.
 *
 * 対象の `READY` レンダージョブを即座に `RENDERING` 状態へ遷移させ、バックグラウンド書き出しコルーチンを起動します。
 */
internal fun ResolveViewModelImpl.startDeliverRenderJobsImpl(jobIds: Set<String>?) {
    if (renderQueueJob?.isActive == true) return
    // Pre-mark targeted READY jobs as RENDERING synchronously so UI / Console scripts immediately observe RENDERING
    _uiState.update { s ->
        val activeP = s.activeProject
        val hasMatchingReady = activeP.renderQueue.any {
            it.state == RenderJobState.READY && (jobIds == null || it.id in jobIds)
        }
        if (!hasMatchingReady) s
        else {
            val updatedP = activeP.copy(
                renderQueue = activeP.renderQueue.map { j ->
                    if (j.state == RenderJobState.READY && (jobIds == null || j.id in jobIds)) {
                        j.copy(state = RenderJobState.RENDERING, progressPercent = 0, errorMessage = null)
                    } else j
                }
            )
            s.copy(projects = s.projects.map { if (it.id == updatedP.id) updatedP else it })
        }
    }
    renderQueueJob = appScope.launch {
        runDeliverRenderAllSuspend(targetJobIds = jobIds)
    }
}

internal suspend fun ResolveViewModelImpl.runDeliverRenderJobsSuspendImpl(targetJobIds: Set<String>? = null): List<File> =
    runDeliverRenderAllSuspend(targetJobIds)

internal fun ResolveViewModelImpl.cancelDeliverRenderImpl() {
    renderQueueJob?.cancel()
    renderQueueJob = null
    _uiState.update { s ->
        val updatedProjects = s.projects.map { proj ->
            proj.copy(
                renderQueue = proj.renderQueue.map { j ->
                    if (j.state == RenderJobState.RENDERING) {
                        j.copy(state = RenderJobState.CANCELLED, errorMessage = "Cancelled by user")
                    } else j
                }
            )
        }
        s.copy(
            projects = updatedProjects,
            statusBannerMessage = "Stopped Deliver render queue"
        )
    }
}

/**
 * Suspending Deliver Render Queue runner (callable directly by tests/MCP or via [startDeliverRenderAll]):
 * auto-creates a default render job when the queue is empty, executes video/audio/subtitle/interchange
 * exports sequentially, and publishes outputs to MediaStore when applicable.
 *
 * Deliver レンダーキューのサスペンド実行本体です。キューが空の場合は現在の設定から自動ジョブを生成し、
 * 順次レンダリング・進捗通知・MediaStore 公開を実行します。
 */
internal suspend fun ResolveViewModelImpl.runDeliverRenderAllSuspendImpl(targetJobIds: Set<String>? = null): List<File> {
    shuttleStopK()
    val initialProj = _uiState.value.activeProject
    val timeline = initialProj.activeTimeline ?: return emptyList()

    val hasReady = initialProj.renderQueue.any {
        (it.state == RenderJobState.READY || it.state == RenderJobState.RENDERING) &&
            (targetJobIds == null || it.id in targetJobIds)
    }
    if (!hasReady && targetJobIds == null) {
        val settings = initialProj.deliverSettings
        val outDir = settings.targetDirectory.ifBlank { exportsDir.absolutePath }
        val ext = when (settings.format.uppercase(Locale.US)) {
            "FCPXML" -> "fcpxml"
            "EDL" -> "edl"
            "SRT" -> "srt"
            "VTT", "WEBVTT" -> "vtt"
            "AAF" -> "aaf"
            "WAV" -> "wav"
            "AAC", "M4A" -> "m4a"
            "PNG", "PNG SEQUENCE" -> "png"
            "TIFF", "TIFF SEQUENCE" -> "tif"
            "DPX", "DPX SEQUENCE" -> "dpx"
            "EXR", "OPENEXR" -> "exr"
            "MKV" -> "mkv"
            "QUICKTIME", "MOV" -> "mov"
            else -> "mp4"
        }
        val rawStem = if (settings.useTimelineNameToken) timeline.name else settings.customFileName
        val expandedStem = ResolveInterchangeEngine.resolveDeliverFilenameTokens(
            rawTemplate = "${settings.filePrefix}${rawStem.trim().ifBlank { timeline.name }}${settings.fileSuffix}",
            project = initialProj,
            timeline = timeline,
            width = settings.width,
            height = settings.height,
            fps = settings.frameRate,
            codec = settings.videoCodec
        )
        val fileStem = expandedStem.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Timeline_1" }
        val outPath = if (outDir.startsWith("content://", ignoreCase = true)) {
            File(exportsDir, "$fileStem.$ext").absolutePath
        } else {
            File(outDir, "$fileStem.$ext").absolutePath
        }
        val preservedCustomName = if (!settings.renderSingleClip || settings.customFileName.contains('%')) {
            settings.customFileName
        } else {
            fileStem
        }
        val autoJob = RenderQueueJob(
            id = "job_${UUID.randomUUID().toString().take(6)}",
            jobNumber = initialProj.renderQueue.size + 1,
            projectName = initialProj.name,
            timelineId = timeline.id,
            timelineName = timeline.name,
            settings = settings.copy(targetDirectory = outDir, customFileName = preservedCustomName),
            markInFrameSnapshot = timeline.markInFrame,
            markOutFrameSnapshot = timeline.markOutFrame,
            outputFilePath = outPath,
            state = RenderJobState.READY
        )
        _uiState.update { s ->
            val p = s.activeProject
            val updated = p.copy(renderQueue = p.renderQueue + autoJob)
            s.copy(projects = s.projects.map { if (it.id == updated.id) updated else it })
        }
    }

    val renderedFiles = ArrayList<File>()
    val readyJobIds = _uiState.value.activeProject.renderQueue
        .filter {
            (it.state == RenderJobState.READY || it.state == RenderJobState.RENDERING) &&
                (targetJobIds == null || it.id in targetJobIds)
        }
        .map { it.id }

    for (jobId in readyJobIds) {
        val snapState = _uiState.value
        val snapProj = snapState.activeProject
        val job = snapProj.renderQueue.firstOrNull { it.id == jobId } ?: continue
        val jobTimeline = (if (job.timelineId.isNotBlank()) {
            snapProj.timelines.firstOrNull { it.id == job.timelineId }
        } else null)
            ?: snapProj.timelines.firstOrNull { it.name == job.timelineName }
            ?: snapProj.activeTimeline
            ?: continue

        val startedMs = System.currentTimeMillis()
        updateRenderJob(snapProj.id, jobId) {
            it.copy(state = RenderJobState.RENDERING, progressPercent = 0, errorMessage = null)
        }

        val tlFps = (if (jobTimeline.useCustomSettings) jobTimeline.customFps else snapProj.settings.timelineFrameRate)
            .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val safeJobFps = job.settings.frameRate
            .takeIf { it.isFinite() && it > 0.0 }
            ?.coerceIn(12.0, 60.0)
            ?: tlFps.coerceIn(12.0, 60.0)
        val resolvedStem = ResolveInterchangeEngine.resolveDeliverFilenameTokens(
            rawTemplate = "${job.settings.filePrefix}${job.settings.customFileName}${job.settings.fileSuffix}",
            project = snapProj,
            timeline = jobTimeline,
            width = job.settings.width,
            height = job.settings.height,
            fps = safeJobFps,
            codec = job.settings.videoCodec
        )
        val effectiveCustomFileName = if (!job.settings.renderSingleClip || job.settings.customFileName.contains('%')) {
            job.settings.customFileName
        } else {
            resolvedStem.ifBlank { job.settings.customFileName }
        }
        val bypassGrades = job.settings.flatPassMode.equals("Always On", ignoreCase = true) ||
            (job.settings.flatPassMode.equals("With clip settings", ignoreCase = true) && snapState.bypassColorAndFusion)
        val clampedJobSettings = job.settings.copy(
            customFileName = effectiveCustomFileName,
            width = job.settings.width.coerceIn(64, 3840),
            height = job.settings.height.coerceIn(64, 3840),
            frameRate = safeJobFps,
            targetDirectory = job.settings.targetDirectory.ifBlank { exportsDir.absolutePath },
            flatPassMode = if (bypassGrades) "Always On" else job.settings.flatPassMode
        )
        val normalizedJob = job.copy(
            timelineId = job.timelineId.ifBlank { jobTimeline.id },
            settings = clampedJobSettings
        )
        val safDir = clampedJobSettings.targetDirectory.takeIf { it.startsWith("content://", ignoreCase = true) }
        val jobProject = snapProj.copy(deliverSettings = clampedJobSettings)

        val result = try {
            DeliverRenderEngine.renderTimelineJob(
                project = jobProject,
                timeline = jobTimeline,
                job = normalizedJob,
                onProgress = { pct, fpsRate ->
                    val elapsedSec = ((System.currentTimeMillis() - startedMs) / 1000L).coerceAtLeast(0L)
                    val safeFpsRate = fpsRate.takeIf { it.isFinite() } ?: 0f
                    updateRenderJob(snapProj.id, jobId) {
                        it.copy(
                            state = RenderJobState.RENDERING,
                            progressPercent = pct.coerceIn(0, 99),
                            currentFps = safeFpsRate,
                            elapsedSeconds = elapsedSec
                        )
                    }
                },
                context = appContext,
                safDirectoryUri = safDir,
                customLuts = customLuts
            )
        } catch (ce: CancellationException) {
            updateRenderJob(snapProj.id, jobId) {
                it.copy(state = RenderJobState.CANCELLED, errorMessage = "Cancelled")
            }
            throw ce
        }

        val totalElapsed = ((System.currentTimeMillis() - startedMs) / 1000L).coerceAtLeast(1L)
        result.fold(
            onSuccess = { outFile ->
                renderedFiles.add(outFile)
                val resolvedPublishedUri = safDir?.takeIf { it.isNotBlank() } ?: outFile.absolutePath
                updateRenderJob(snapProj.id, jobId) {
                    it.copy(
                        state = RenderJobState.COMPLETED,
                        progressPercent = 100,
                        outputFilePath = outFile.absolutePath,
                        publishedUri = it.publishedUri.ifBlank { resolvedPublishedUri },
                        elapsedSeconds = totalElapsed
                    )
                }
                _uiState.update {
                    it.copy(
                        showQuickExportDialog = false,
                        lastExportedUriOrPath = outFile.absolutePath,
                        statusBannerMessage = "Render completed: ${outFile.name} (${outFile.length() / 1024} KB)"
                    )
                }
            },
            onFailure = { err ->
                updateRenderJob(snapProj.id, jobId) {
                    it.copy(
                        state = RenderJobState.FAILED,
                        errorMessage = err.message ?: "Render failed",
                        elapsedSeconds = totalElapsed
                    )
                }
                _uiState.update {
                    it.copy(statusBannerMessage = "Render failed: ${err.message}")
                }
            }
        )
    }
    return renderedFiles
}

internal fun ResolveViewModelImpl.updateRenderJob(
    projectId: String,
    jobId: String,
    transform: (RenderQueueJob) -> RenderQueueJob
) {
    _uiState.update { s ->
        s.copy(
            projects = s.projects.map { proj ->
                if (proj.id != projectId) proj else {
                    proj.copy(
                        renderQueue = proj.renderQueue.map { j -> if (j.id == jobId) transform(j) else j }
                    )
                }
            }
        )
    }
}

internal fun ResolveViewModelImpl.exportCurrentPhotoAlbumQuickExportImpl() {
    appScope.launch {
        runPhotoQuickExportSuspend()
    }
}

/**
 * Suspending Photo Page batch / single still exporter.
 * Decodes real native camera stills via [RealMediaDecoder.decodeStillNativeOrMaxPixels],
 * evaluates each still's active [PhotoGradeVersion], and publishes via [DeliverRenderEngine.exportPhotoBitmapToFile].
 */
/**
 * Batch-exports picked/filtered stills from the active Photo Album with full RAW/Node-Graph grading,
 * scaling, JPEG/PNG/TIFF/WebP encoding, and optional MediaStore publishing.
 *
 * アクティブな Photo アルバム内の対象写真を現像・ノードグラフ適用の上で一括書き出しします。
 */
internal suspend fun ResolveViewModelImpl.runPhotoQuickExportSuspendImpl(): List<File> = withContext(Dispatchers.Default) {
    val state = _uiState.value
    val proj = state.activeProject
    val settings = proj.photoDeliverSettings
    val rawTargetDir = settings.targetDirectory.ifBlank { exportsDir.absolutePath }
    val safDir = rawTargetDir.takeIf { it.startsWith("content://", ignoreCase = true) }
    val localOutDir = if (safDir != null) {
        exportsDir
    } else {
        File(rawTargetDir)
    }
    val mediaById = proj.mediaPool.associateBy { it.id }

    val targetStills: List<MediaPoolItem> = if (settings.exportEntireAlbum) {
        val album = proj.activePhotoAlbum
        if (album != null) {
            val fc = album.filterCriteria
            val rawItems = album.photoMediaIds.distinct().mapNotNull { mediaById[it] }
                .filter { item ->
                    if (!fc.enabled) {
                        true
                    } else {
                        val passesPick = !fc.picksOnly || item.photoCullState == PhotoCullState.PICK
                        val passesReject = !fc.hideRejected || item.photoCullState != PhotoCullState.REJECT
                        val passesStars = item.photoRatingStars >= fc.minStars
                        val passesFlag = fc.requiredFlagColor == null || fc.requiredFlagColor in item.flags
                        val passesColor = fc.requiredClipColor == null || item.clipColor == fc.requiredClipColor
                        passesPick && passesReject && passesStars && passesFlag && passesColor
                    }
                }
            val sorted = when (album.sortOrder) {
                PhotoSortOrder.FILE_NAME -> rawItems.sortedBy { it.name.lowercase(Locale.US) }
                PhotoSortOrder.DATE_ADDED -> rawItems
                PhotoSortOrder.RATING -> rawItems.sortedWith(
                    compareByDescending<MediaPoolItem> { it.photoRatingStars }
                        .thenBy { it.name.lowercase(Locale.US) }
                )
                PhotoSortOrder.COLOR_TAG -> rawItems.sortedBy { it.clipColor }
            }
            if (album.ascending) sorted else sorted.reversed()
        } else {
            proj.mediaPool.filter { it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO }
        }
    } else {
        val selectedIds = state.selectedMediaPoolItemIds
        val picked = proj.mediaPool.filter {
            it.id in selectedIds && (it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO)
        }
        picked.ifEmpty {
            listOfNotNull(
                proj.activePhotoAlbum?.selectedPhotoMediaId?.let { mediaById[it] }
                    ?: proj.mediaPool.firstOrNull { it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO }
            )
        }
    }

    val exported = ArrayList<File>()
    val prefix = settings.fileNamePrefix.trim()
        .ifBlank { proj.activePhotoAlbum?.name ?: "Photo Export" }
        .replace(Regex("[^A-Za-z0-9._ -]"), "_")

    targetStills.forEachIndexed { idx, still ->
        val maxDim = when {
            settings.scaleMode == PhotoExportScaleMode.ORIGINAL ->
                maxOf(still.width, still.height, if (appContext != null) 4096 else 2048).coerceIn(256, 8192)
            appContext != null ->
                maxOf(settings.scaleLongSide, settings.scaleWidth, settings.scaleHeight, 4096).coerceIn(256, 8192)
            else ->
                maxOf(settings.scaleLongSide, settings.scaleWidth, settings.scaleHeight, 1280).coerceIn(128, 4096)
        }
        val (basePixels, evalW, evalH) = RealMediaDecoder.decodeStillNativeOrMaxPixels(
            context = appContext,
            item = still,
            maxDimension = maxDim
        )
        val activeVersion = still.photoVersions.getOrElse(still.activePhotoVersionIndex) {
            still.photoVersions.firstOrNull() ?: PhotoGradeVersion()
        }
        val gradedPixels = ColorGradingEngine.evaluatePhotoVersion(
            basePixels,
            evalW,
            evalH,
            still.isRawStill,
            activeVersion,
            customLuts = customLuts,
            sharedNodes = proj.sharedNodes
        )

        val effectiveSettings = if (settings.scaleMode == PhotoExportScaleMode.ORIGINAL) {
            settings.copy(
                scaleMode = PhotoExportScaleMode.WIDTH_AND_HEIGHT,
                scaleWidth = evalW,
                scaleHeight = evalH
            )
        } else {
            settings
        }
        val fileName = "%s - %02d.%s".format(prefix, idx + 1, settings.format.extension)
        val requestedPath = if (safDir != null) "" else File(localOutDir, fileName).absolutePath
        val safeOutFile = MediaStoreExporter.resolveSafeLocalRenderFile(
            context = appContext,
            requestedOutputPath = requestedPath,
            fallbackFileName = fileName
        )
        val ok = DeliverRenderEngine.exportPhotoBitmapToFile(
            argbPixels = gradedPixels,
            width = evalW,
            height = evalH,
            settings = effectiveSettings,
            outputFile = safeOutFile,
            context = appContext,
            safDirectoryUri = safDir
        )
        if (ok) exported.add(safeOutFile)
    }

    _uiState.update { cur ->
        cur.copy(
            showQuickExportDialog = false,
            lastExportedUriOrPath = exported.lastOrNull()?.absolutePath ?: cur.lastExportedUriOrPath,
            statusBannerMessage = if (exported.isNotEmpty()) {
                "Photo Quick Export completed: ${exported.size} still(s) saved"
            } else {
                "No matching stills to export in current Photo Album"
            }
        )
    }
    exported
}
