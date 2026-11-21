/*
 * BookCut Studio — Project CRUD, Archives (.dra/.drp), Interchange & Media/LUT Ingestion
 * (core/state/ResolveViewModelProjectAndImport.kt)
 *
 * [English]
 * Manages multi-project creation, switching, deletion, saving (`Save` / `Save As`), `.drp` JSON
 * serialization, `.dra` self-contained project archive import/export, timeline snapshots/backups,
 * NLE timeline/metadata interchange (FCPXML, EDL, AAF, SRT/WebVTT, CSV, ALE, `.drt`, `.drb`),
 * Android SAF picker triggers, `.cube` 3D LUT registration, and probed media ingestion.
 *
 * Persistence & Invariant Rules:
 * 1. Clean Undo Boundary on Project Switch: Creating, opening, or deleting the active project stops
 *    shuttle transport, purges cross-project Undo stacks, and preloads media-pool audio asynchronously.
 * 2. Frame-Rate & Resolution Prompts: Importing the first video clip into an unlocked, timeline-free
 *    project surfaces non-destructive FPS / resolution adaptation prompts when clip metadata differs.
 *
 * [日本語]
 * プロジェクトの作成・切替・削除・保存（上書き / 別名保存）、`.drp` シリアライズ、メディア同梱 `.dra` アーカイブの
 * 入出力、タイムラインバックアップと復元、各種インターチェンジ形式（FCPXML・EDL・AAF・SRT/VTT・CSV・ALE・
 * `.drt`・`.drb`）、Android SAF ファイル選択フック、`.cube` 3D LUT 登録、およびメディア取り込みを管理します。
 *
 * 永続化・状態不変条件:
 * 1. プロジェクト切替時の履歴境界: プロジェクトの新規作成・オープン・削除時には再生を停止し、Undo スタックを
 *    クリアした上でメディアプールの音声プリロードを開始します。
 * 2. FPS・解像度不一致プロンプト: タイムライン未作成（FPS 未ロック）状態でプロジェクト設定と異なる映像素材を
 *    取り込んだ際、非破壊の確認プロンプト状態をセットします。
 */
package io.github.bookcut.studio.core.state

import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.color.CubeLutEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.ResolveInterchangeEngine
import io.github.bookcut.studio.engine.media.MediaProbeResult
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =========================================================================
// PROJECT MANAGEMENT, PERSISTENCE (.drp), ARCHIVES (.dra), MEDIA & LUT IMPORT
// プロジェクト管理・永続化 (.drp/.dra)・インターチェンジ・メディア & LUT 取り込み
// =========================================================================

/**
 * Creates a fresh [ResolveProject] with unlocked timeline frame rate, switches to the Cut page,
 * clears cross-project Undo history, and persists the initial `.drp` file.
 *
 * タイムライン FPS 未ロック状態の新規プロジェクトを作成し、Undo 履歴を初期化して `.drp` を保存します。
 */
internal fun ResolveViewModelImpl.createNewProjectImpl(name: String, mediaLocation: String, tab: ProjectDatabaseTab) {
    shuttleStopK()
    val cleanName = name.trim().ifBlank { "Untitled Project" }
    val newId = "proj_${UUID.randomUUID().toString().take(8)}"
    val now = System.currentTimeMillis()
    val exportDir = exportsDir.absolutePath
    // A newly created project has NO timelines yet, so Timeline Frame Rate is UNLOCKED!
    val defaultPreset = _uiState.value.userPreferences.defaultProjectSettingsPreset
    val resolvedSettings = (defaultPreset ?: ProjectSettings())
        .clampedForFreeEdition()
        .copy(
            projectMediaLocation = mediaLocation.ifBlank { storageRootDir.absolutePath },
            isTimelineFrameRateLocked = false
        )
    val newProject = ResolveProject(
        id = newId,
        name = cleanName,
        databaseTab = tab,
        createdAtEpochMs = now,
        modifiedAtEpochMs = now,
        settings = resolvedSettings,
        deliverSettings = DeliverRenderSettings(
            customFileName = cleanName,
            targetDirectory = exportDir,
            width = resolvedSettings.timelineResolutionWidth,
            height = resolvedSettings.timelineResolutionHeight,
            frameRate = resolvedSettings.timelineFrameRate
        ),
        photoDeliverSettings = PhotoDeliverSettings(
            fileNamePrefix = cleanName,
            targetDirectory = exportDir
        )
    )
    // Undo stacks are purged on project switch/creation!
    undoManager.purgeAll()
    persistProjectSilently(newProject)

    _uiState.update { current ->
        current.copy(
            projects = listOf(newProject) + current.projects,
            activeProjectId = newId,
            currentPage = ResolvePage.CUT,
            isEdited = false,
            showProjectManager = false,
            showCreateProjectDialog = false,
            selectedBinId = "master",
            selectedMediaPoolItemIds = emptySet(),
            sourceViewerMediaId = null,
            selectedTimelineClipIds = emptySet(),
            statusBannerMessage = "Created project '$cleanName'"
        )
    }
}

/**
 * Switches the active workspace to [projectId], resetting transport and Undo stacks and preloading
 * media-pool audio waveforms in the background.
 *
 * 指定された [projectId] のプロジェクトを開き、再生停止・Undo クリア・音声プリロードを実行します。
 */
internal fun ResolveViewModelImpl.openProjectImpl(projectId: String) {
    shuttleStopK()
    val target = _uiState.value.projects.firstOrNull { it.id == projectId } ?: return
    // Purge all 3 undo domains when switching projects!
    undoManager.purgeAll()
    FairlightDspEngine.resetState()
    val firstMediaId = target.mediaPool.firstOrNull()?.id
    val firstClip = target.activeTimeline?.clips?.firstOrNull()
    _uiState.update { current ->
        val initialSelectedClipIds = if (firstClip != null) {
            if (current.editLinkedSelection && firstClip.linkedClipId != null) {
                setOf(firstClip.id, firstClip.linkedClipId)
            } else {
                setOf(firstClip.id)
            }
        } else {
            emptySet()
        }
        current.copy(
            activeProjectId = target.id,
            currentPage = ResolvePage.CUT,
            isEdited = false,
            firstUnsavedEditEpochMs = null,
            showProjectManager = false,
            showCreateProjectDialog = false,
            showSaveProjectAsDialog = false,
            selectedBinId = "master",
            selectedMediaPoolItemIds = setOfNotNull(firstMediaId),
            sourceViewerMediaId = firstMediaId,
            sourceViewerFrame = 0L,
            cutSourceTapeFrame = 0L,
            selectedTimelineClipIds = initialSelectedClipIds,
            selectedEditPoint = null,
            selectedTimelineGap = null,
            fairlightRangeSelection = null,
            timelineStackBreadcrumbs = emptyList(),
            renderedCacheFramesByClipId = emptyMap(),
            renderCacheRevision = current.renderCacheRevision + 1L,
            statusBannerMessage = "Opened project '${target.name}'"
        )
    }
    RealAudioDecoder.preloadMediaPoolAudioAsync(appContext, target.mediaPool)
}

internal fun ResolveViewModelImpl.deleteProjectImpl(projectId: String) {
    // The currently open project cannot be deleted!
    if (projectId == _uiState.value.activeProjectId) {
        _uiState.update {
            it.copy(statusBannerMessage = "Cannot delete the currently open project. Open or create another project first.")
        }
        return
    }
    runCatching { File(projectsDir, "$projectId.drp").delete() }
    _uiState.update { current ->
        val remaining = current.projects.filterNot { it.id == projectId }
        val safeList = remaining.ifEmpty {
            listOf(ResolveDemoFactory.createStarterProject())
        }
        current.copy(
            projects = safeList,
            statusBannerMessage = "Deleted project"
        )
    }
}

internal fun ResolveViewModelImpl.saveCurrentProjectImpl() {
    val currentProj = _uiState.value.activeProject.copy(modifiedAtEpochMs = System.currentTimeMillis())
    val ok = persistProjectSilently(currentProj)
    _uiState.update { s ->
        s.copy(
            projects = s.projects.map { if (it.id == currentProj.id) currentProj else it },
            isEdited = !ok,
            firstUnsavedEditEpochMs = if (ok) null else s.firstUnsavedEditEpochMs,
            statusBannerMessage = if (ok) "Project '${currentProj.name}' saved (.drp)" else "Failed to save project"
        )
    }
}

internal fun ResolveViewModelImpl.saveProjectAsImpl(newName: String) {
    val clean = newName.trim().ifBlank { "${_uiState.value.activeProject.name} Copy" }
    val newId = "proj_${UUID.randomUUID().toString().take(8)}"
    val now = System.currentTimeMillis()
    val cloned = _uiState.value.activeProject.copy(
        id = newId,
        name = clean,
        createdAtEpochMs = now,
        modifiedAtEpochMs = now
    )
    persistProjectSilently(cloned)
    _uiState.update { s ->
        s.copy(
            projects = listOf(cloned) + s.projects,
            activeProjectId = newId,
            isEdited = false,
            firstUnsavedEditEpochMs = null,
            statusBannerMessage = "Saved project as '$clean'"
        )
    }
}

internal fun ResolveViewModelImpl.requestExportProjectArchiveDraImpl(projectId: String) {
    val proj = _uiState.value.projects.firstOrNull { it.id == projectId } ?: _uiState.value.activeProject
    appScope.launch(Dispatchers.IO) {
        val safeName = proj.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Project" }
        val outZip = File(exportsDir, "$safeName.dra")
        val res = runCatching {
            ResolveInterchangeEngine.exportProjectArchiveDra(proj, outZip, customLuts)
        }
        withContext(Dispatchers.Main) {
            res.fold(
                onSuccess = { archiveFile ->
                    onSystemExportDraRequested?.invoke(proj, archiveFile)
                    _uiState.update {
                        it.copy(
                            lastExportedUriOrPath = archiveFile.absolutePath,
                            statusBannerMessage = "Exported Project Archive '${archiveFile.name}' (${archiveFile.length() / 1024} KB)"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(statusBannerMessage = "Failed to export .dra archive: ${err.message}")
                    }
                }
            )
        }
    }
}

/**
 * Extracts and imports a self-contained `.dra` project archive (including bundled media files),
 * normalizing project invariants and activating the restored project.
 *
 * メディア同梱 `.dra` プロジェクトアーカイブを展開・読み込み、不変条件を正規化してアクティブ化します。
 */
internal fun ResolveViewModelImpl.importProjectArchiveDraFileImpl(draFile: File): Result<ResolveProject> = runCatching {
    val archivesRoot = File(storageRootDir, "archives").apply { mkdirs() }
    val unpacked = ResolveInterchangeEngine.importProjectArchiveDra(draFile, archivesRoot) { name, lut ->
        val key = name.ifBlank { lut.title }.ifBlank { "Custom LUT" }
        _customLuts[key] = lut
        if (lut.title.isNotBlank()) _customLuts[lut.title] = lut
    }
    val existingIds = _uiState.value.projects.map { it.id }.toSet()
    val imported = normalizeProjectInvariants(
        if (unpacked.id in existingIds) {
            unpacked.copy(
                id = "proj_${UUID.randomUUID().toString().take(8)}",
                name = "${unpacked.name} (Archive)",
                modifiedAtEpochMs = System.currentTimeMillis()
            )
        } else {
            unpacked.copy(modifiedAtEpochMs = System.currentTimeMillis())
        }
    )
    persistProjectSilently(imported)
    undoManager.purgeAll()
    _uiState.update { cur ->
        cur.copy(
            projects = listOf(imported) + cur.projects,
            activeProjectId = imported.id,
            currentPage = ResolvePage.CUT,
            customLutNames = _customLuts.keys.sorted(),
            isEdited = false,
            firstUnsavedEditEpochMs = null,
            showProjectManager = false,
            undoRevision = cur.undoRevision + 1L,
            statusBannerMessage = "Restored Project Archive '${imported.name}'"
        )
    }
    RealAudioDecoder.preloadMediaPoolAudioAsync(appContext, imported.mediaPool)
    imported
}.onFailure { err ->
    _uiState.update { it.copy(statusBannerMessage = "Failed to restore .dra archive: ${err.message}") }
}

/**
 * Captures an immutable snapshot of the active [TimelineModel] into the project's timeline backup history.
 * アクティブな [TimelineModel] の不変スナップショットをタイムラインバックアップ履歴へ保存します。
 */
internal fun ResolveViewModelImpl.createTimelineBackupImpl() {
    val cur = _uiState.value
    val tl = cur.activeProject.activeTimeline ?: return
    val entry = TimelineBackupEntry(
        id = "tlbak_${UUID.randomUUID().toString().take(8)}",
        timeline = tl,
        createdAtEpochMs = System.currentTimeMillis(),
        historyActionLabels = undoManager.exportEditorialActionLabels().takeLast(24)
    )
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Saved Timeline Backup for '${tl.name}'") { proj ->
        proj.copy(timelineBackups = (listOf(entry) + proj.timelineBackups).take(20))
    }
}

/**
 * Restores a previously saved timeline snapshot by [backupId] through the editorial Undo stack.
 * 指定された [backupId] のタイムラインバックアップを編集 Undo スタック経由で復元します。
 */
internal fun ResolveViewModelImpl.restoreTimelineBackupImpl(backupId: String) {
    val proj = _uiState.value.activeProject
    val entry = proj.timelineBackups.firstOrNull { it.id == backupId } ?: return
    val newTlId = "tl_${UUID.randomUUID().toString().take(8)}"
    val restoredName = "${entry.timeline.name} (Backup)"
    val restoredTl = entry.timeline.copy(id = newTlId, name = restoredName)
    val tlMedia = MediaPoolItem(
        id = "media_tl_${UUID.randomUUID().toString().take(6)}",
        name = restoredName,
        type = MediaItemType.TIMELINE,
        width = proj.settings.timelineResolutionWidth,
        height = proj.settings.timelineResolutionHeight,
        fps = proj.settings.timelineFrameRate,
        durationFrames = restoredTl.durationFrames,
        linkedTimelineId = newTlId
    )
    mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Restored Timeline Backup '$restoredName'") { p ->
        p.copy(
            mediaPool = p.mediaPool + tlMedia,
            timelines = p.timelines + restoredTl,
            activeTimelineId = newTlId
        )
    }
}

internal fun ResolveViewModelImpl.requestImportInterchangeImpl(formatHint: String) {
    val hook = onImportInterchangeRequested
    if (hook != null) {
        hook.invoke(formatHint)
    } else {
        val hintLabel = formatHint.trim().ifBlank { "Interchange" }
        _uiState.update {
            it.copy(statusBannerMessage = "Ready to import $hintLabel file (.fcpxml, .xml, .edl, .aaf, .drt, .drb, .srt, .vtt, .csv, .ale)")
        }
    }
}

/**
 * Parses and imports timeline/subtitle/metadata interchange text payloads (FCPXML, CMX 3600 EDL,
 * Avid AAF, SRT/WebVTT subtitles, CSV/ALE metadata, `.drt` timelines, `.drb` bins, `.drx` grades).
 *
 * 各種インターチェンジテキスト（FCPXML・EDL・AAF・SRT/VTT・CSV/ALE・`.drt`・`.drb`・`.drx`）を解析し、
 * 現在のプロジェクトへタイムライン・字幕・メタデータ・グレードを取り込みます。
 */
internal fun ResolveViewModelImpl.importInterchangeTextImpl(fileName: String, content: String) {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    val trimmed = content.trimStart()
    runCatching {
        mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Imported '$fileName'") { proj ->
            when {
                ext == "drt" -> ResolveInterchangeEngine.importTimelineDrt(proj, content)
                ext == "drb" -> ResolveInterchangeEngine.importBinDrb(proj, content, _uiState.value.selectedBinId)
                ext == "fcpxml" || (ext == "xml" && content.contains("<fcpxml", ignoreCase = true)) ->
                    ResolveInterchangeEngine.importTimelineFcpxml(proj, content, fileName)
                ext == "aaf" || (ext == "xml" && content.contains("<AAF", ignoreCase = true)) ->
                    ResolveInterchangeEngine.importTimelineAaf(proj, content, fileName)
                ext == "edl" -> {
                    val activeTl = proj.activeTimeline
                    val cmxImported = ResolveInterchangeEngine.importTimelineCmx3600Edl(proj, content, fileName)
                    val newTl = cmxImported.timelines.lastOrNull { activeTl == null || it.id != activeTl.id }
                    if (activeTl != null &&
                        (newTl == null || newTl.clips.isEmpty()) &&
                        (content.contains("|C:ResolveColor", ignoreCase = true) || content.contains("*LOC:", ignoreCase = true))
                    ) {
                        val fps = (if (activeTl.useCustomSettings) activeTl.customFps else proj.settings.timelineFrameRate)
                            .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                        val markers = ResolveInterchangeEngine.importTimelineMarkersEdl(content, fps, activeTl.startTimecode)
                        if (markers.isNotEmpty()) {
                            var updatedTl: TimelineModel = activeTl
                            for (m in markers) {
                                updatedTl = TimelineEditEngine.addOrUpdateMarker(updatedTl!!, m)
                            }
                            proj.copy(timelines = proj.timelines.map { if (it.id == updatedTl.id) updatedTl else it })
                        } else {
                            cmxImported
                        }
                    } else {
                        cmxImported
                    }
                }
                ext == "srt" || ext == "vtt" || trimmed.startsWith("WEBVTT", ignoreCase = true) -> {
                    val imported = ResolveInterchangeEngine.importSubtitlesSrtIntoTimeline(proj, content, fileName)
                    imported.copy(deliverSettings = imported.deliverSettings.copy(exportSubtitle = true))
                }
                ext == "csv" || ext == "ale" || (trimmed.startsWith("Heading", ignoreCase = true) && content.contains("Column")) ->
                    ResolveInterchangeEngine.importMediaPoolMetadataCsvOrAle(proj, content, fileName)
                else -> ResolveInterchangeEngine.importTimelineFcpxml(proj, content, fileName)
            }
        }
    }.onFailure { err ->
        _uiState.update { it.copy(statusBannerMessage = "Failed to import '$fileName': ${err.message}") }
    }
}

/**
 * Serializes and exports the active timeline into external interchange formats (FCPXML, EDL, AAF, SRT, VTT, CSV, `.drt`).
 * アクティブタイムラインを指定された外部インターチェンジ形式（FCPXML・EDL・AAF・SRT・VTT・CSV・`.drt`）へ書き出します。
 */
internal fun ResolveViewModelImpl.exportActiveTimelineInterchangeImpl(format: String) {
    val cur = _uiState.value
    val proj = cur.activeProject
    val tl = proj.activeTimeline
    val fmtUpper = format.trim().uppercase(Locale.US)
    if (tl == null && fmtUpper != "CSV" && fmtUpper != "ALE") {
        _uiState.update { it.copy(statusBannerMessage = "No active timeline to export") }
        return
    }
    val safeStem = (tl?.name ?: proj.name).replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Timeline_1" }
    val nameSuffix = when (fmtUpper) {
        "MARKERS_EDL", "MARKERS_CSV" -> "_Markers"
        "EDIT_INDEX_CSV" -> "_EditIndex"
        else -> ""
    }
    val (ext, payload) = when (fmtUpper) {
        "DRT" -> "drt" to ResolveInterchangeEngine.exportTimelineDrt(proj, tl!!)
        "FCPXML", "XML" -> "fcpxml" to DeliverRenderEngine.exportTimelineFcpxml(proj, tl!!)
        "EDL" -> "edl" to DeliverRenderEngine.exportTimelineCmx3600Edl(proj, tl!!)
        "MARKERS_EDL" -> "edl" to ResolveInterchangeEngine.exportTimelineMarkersEdl(proj, tl!!)
        "MARKERS_CSV" -> "csv" to ResolveInterchangeEngine.exportTimelineMarkersCsv(proj, tl!!)
        "EDIT_INDEX_CSV" -> "csv" to ResolveInterchangeEngine.exportTimelineEditIndexCsv(proj, tl!!)
        "SRT" -> {
            val fps = (if (tl!!.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate).coerceAtLeast(1.0)
            "srt" to DeliverRenderEngine.exportTimelineSubtitlesSrt(tl, fps)
        }
        "VTT", "WEBVTT" -> {
            val fps = (if (tl!!.useCustomSettings) tl.customFps else proj.settings.timelineFrameRate).coerceAtLeast(1.0)
            "vtt" to DeliverRenderEngine.exportTimelineSubtitlesWebVtt(tl, fps)
        }
        "AAF" -> "aaf" to ResolveInterchangeEngine.exportTimelineAaf(proj, tl!!)
        "CSV" -> "csv" to ResolveInterchangeEngine.exportMediaPoolMetadataCsv(proj)
        "ALE" -> "ale" to ResolveInterchangeEngine.exportMediaPoolMetadataAle(proj, cur.selectedBinId)
        else -> "fcpxml" to DeliverRenderEngine.exportTimelineFcpxml(proj, tl!!)
    }
    val outFile = File(exportsDir, "$safeStem$nameSuffix.$ext")
    runCatching {
        outFile.parentFile?.mkdirs()
        outFile.writeText(payload, Charsets.UTF_8)
    }
    onSystemExportTextRequested?.invoke(outFile.name, payload)
    _uiState.update {
        it.copy(
            lastExportedUriOrPath = outFile.absolutePath,
            statusBannerMessage = "Exported ${outFile.name} (${outFile.absolutePath})"
        )
    }
}

internal fun ResolveViewModelImpl.exportActiveBinDrbImpl() {
    val cur = _uiState.value
    val proj = cur.activeProject
    val binId = cur.selectedBinId.ifBlank { "master" }
    val binName = proj.bins.firstOrNull { it.id == binId }?.name ?: "Master"
    val safeStem = binName.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Bin" }
    val payload = ResolveInterchangeEngine.exportBinDrb(proj, binId)
    val outFile = File(exportsDir, "$safeStem.drb")
    runCatching {
        outFile.parentFile?.mkdirs()
        outFile.writeText(payload, Charsets.UTF_8)
    }
    onSystemExportTextRequested?.invoke(outFile.name, payload)
    _uiState.update {
        it.copy(
            lastExportedUriOrPath = outFile.absolutePath,
            statusBannerMessage = "Exported Bin '${outFile.name}'"
        )
    }
}

/**
 * Serializes [project] to `projects/<id>.drp` quietly without mutating UI banner state (used by Live Save).
 * UI バナーを変更せずに [project] を `projects/<id>.drp` へバックグラウンド保存します（Live Save 等で使用）。
 */
internal fun ResolveViewModelImpl.persistProjectSilently(project: ResolveProject): Boolean = runCatching {
    val drpText = DeliverRenderEngine.serializeProjectDrp(project)
    val outFile = File(projectsDir, "${project.id}.drp")
    outFile.parentFile?.mkdirs()
    outFile.writeText(drpText, Charsets.UTF_8)
    true
}.getOrDefault(false)

internal fun ResolveViewModelImpl.requestImportMediaFromSystemImpl() {
    val hook = onSystemImportMediaRequested
    if (hook != null) {
        hook.invoke()
    } else {
        _uiState.update { it.copy(statusBannerMessage = "Select media from Media Storage or system file picker") }
    }
}

internal fun ResolveViewModelImpl.requestImportDrpProjectImpl() {
    val hook = onSystemImportDrpRequested
    if (hook != null) {
        hook.invoke()
    } else {
        _uiState.update { it.copy(statusBannerMessage = "Ready to import Project (.drp)") }
    }
}

internal fun ResolveViewModelImpl.requestExportDrpProjectImpl(projectId: String) {
    val proj = _uiState.value.projects.firstOrNull { it.id == projectId } ?: _uiState.value.activeProject
    val serialized = DeliverRenderEngine.serializeProjectDrp(proj)
    val safeName = proj.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Project" }
    val localOut = File(exportsDir, "$safeName.drp")
    runCatching {
        localOut.parentFile?.mkdirs()
        localOut.writeText(serialized, Charsets.UTF_8)
    }
    onSystemExportDrpRequested?.invoke(proj, serialized)
    _uiState.update {
        it.copy(statusBannerMessage = "Exported '${proj.name}.drp' (${localOut.absolutePath})")
    }
}

internal fun ResolveViewModelImpl.requestBrowseExportDirectoryImpl(forPhotoExport: Boolean) {
    val hook = onBrowseExportDirectoryRequested
    if (hook != null) {
        hook.invoke(forPhotoExport)
    } else {
        _uiState.update {
            it.copy(statusBannerMessage = "Export directory set to ${exportsDir.absolutePath}")
        }
    }
}

internal fun ResolveViewModelImpl.onExportDirectorySelectedImpl(uriOrPath: String, forPhotoExport: Boolean) {
    if (uriOrPath.isBlank()) return
    mutateProject(
        domain = if (forPhotoExport) UndoStackDomain.COLOR_AND_PHOTO else UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Updated export folder: $uriOrPath"
    ) { proj ->
        if (forPhotoExport) {
            proj.copy(photoDeliverSettings = proj.photoDeliverSettings.copy(targetDirectory = uriOrPath))
        } else {
            proj.copy(deliverSettings = proj.deliverSettings.copy(targetDirectory = uriOrPath))
        }
    }
}

internal fun ResolveViewModelImpl.requestAddMediaStorageFolderImpl() {
    val hook = onAddMediaStorageFolderRequested
    if (hook != null) {
        hook.invoke()
    } else {
        _uiState.update {
            it.copy(statusBannerMessage = "Use system folder picker to mount Media Storage directory")
        }
    }
}

internal fun ResolveViewModelImpl.addCustomStorageFolderImpl(uriOrPath: String) {
    if (uriOrPath.isBlank()) return
    _uiState.update { cur ->
        val updated = (cur.customStorageFolders + uriOrPath).distinct()
        cur.copy(
            customStorageFolders = updated,
            statusBannerMessage = "Mounted folder in Media Storage"
        )
    }
}

internal fun ResolveViewModelImpl.requestImportCubeLutImpl() {
    val hook = onImportCubeLutRequested
    if (hook != null) {
        hook.invoke()
    } else {
        _uiState.update {
            it.copy(statusBannerMessage = "Select a .cube 3D LUT file to import")
        }
    }
}

internal fun ResolveViewModelImpl.openOrShareExportedFileImpl(pathOrUri: String?) {
    val resolved = pathOrUri?.takeIf { it.isNotBlank() } ?: _uiState.value.lastExportedUriOrPath
    if (resolved.isNullOrBlank()) {
        _uiState.update { it.copy(statusBannerMessage = "No rendered master available yet") }
        return
    }
    val hook = onOpenOrShareExportedFile
    if (hook != null) {
        hook.invoke(resolved)
    } else {
        _uiState.update { it.copy(statusBannerMessage = "Rendered master: $resolved") }
    }
}

/**
 * Imports a serialized `.drp` project string into the Project Manager database and opens it.
 */
internal fun ResolveViewModelImpl.importProjectFromDrpTextImpl(drpText: String): Result<ResolveProject> = runCatching {
    val parsed = DeliverRenderEngine.deserializeProjectDrp(drpText)
    val existingIds = _uiState.value.projects.map { it.id }.toSet()
    val imported = normalizeProjectInvariants(
        if (parsed.id in existingIds) {
            parsed.copy(
                id = "proj_${UUID.randomUUID().toString().take(8)}",
                name = "${parsed.name} (Imported)",
                modifiedAtEpochMs = System.currentTimeMillis()
            )
        } else {
            parsed.copy(modifiedAtEpochMs = System.currentTimeMillis())
        }
    )
    persistProjectSilently(imported)
    undoManager.purgeAll()
    _uiState.update { cur ->
        cur.copy(
            projects = listOf(imported) + cur.projects,
            activeProjectId = imported.id,
            currentPage = ResolvePage.CUT,
            showProjectManager = false,
            statusBannerMessage = "Imported project '${imported.name}'"
        )
    }
    RealAudioDecoder.preloadMediaPoolAudioAsync(appContext, imported.mediaPool)
    imported
}.onFailure { err ->
    _uiState.update { it.copy(statusBannerMessage = "Invalid .drp file: ${err.message}") }
}

internal fun ResolveViewModelImpl.registerCubeLutCatalogOnlyImpl(title: String, cubeText: String): Result<CubeLut3D> = runCatching {
    val fallbackTitle = title.trim().ifBlank { "Custom LUT" }
    val lut = CubeLutEngine.parseCubeLut(cubeText, fallbackTitle)
    _customLuts[lut.title] = lut
    _uiState.update { cur ->
        cur.copy(customLutNames = _customLuts.keys.sorted())
    }
    lut
}

/**
 * Parses and registers an IRIDAS `.cube` 3D LUT into the live LUT catalog,
 * and optionally applies it immediately if [applyToActiveNode] is true and the user is on the Color page.
 *
 * IRIDAS `.cube` 3D LUT を解析してライブ LUT カタログへ登録し、
 * [applyToActiveNode] が有効かつ Color ページ表示中の場合は選択中ノードへ即座に適用します。
 */
internal fun ResolveViewModelImpl.importCubeLutTextImpl(
    title: String,
    cubeText: String,
    applyToActiveNode: Boolean = true
): CubeLut3D? = runCatching {
    val fallbackTitle = title.trim().ifBlank { "Custom LUT" }
    val lut = CubeLutEngine.parseCubeLut(cubeText, fallbackTitle)
    _customLuts[lut.title] = lut

    if (applyToActiveNode && _uiState.value.currentPage == ResolvePage.COLOR) {
        mutateActiveColorGraph(
            bannerMessage = "Applied 3D LUT '${lut.title}' (${lut.size}³)",
            checkSelectedNodeLock = true
        ) { graph ->
            val selId = graph.selectedNodeId
            graph.copy(
                nodes = graph.nodes.map { n ->
                    if (n.id == selId) {
                        n.copy(lutName = lut.title, lutPathOrBuiltInId = lut.title)
                    } else n
                }
            )
        }
    }

    _uiState.update { cur ->
        cur.copy(
            customLutNames = _customLuts.keys.sorted(),
            statusBannerMessage = "Imported 3D LUT '${lut.title}' (${lut.size}³)"
        )
    }
    lut
}.onFailure { err ->
    _uiState.update { it.copy(statusBannerMessage = "Failed to parse .cube LUT: ${err.message}") }
}.getOrNull()

internal fun ResolveViewModelImpl.importCubeLutFromTextImpl(fileName: String, cubeContent: String): Result<CubeLut3D> =
    importCubeLutText(fileName.substringBeforeLast('.'), cubeContent)?.let { Result.success(it) }
        ?: Result.failure(IllegalArgumentException("Failed to parse .cube LUT '$fileName'"))

/**
 * Imports pre-probed media metadata directly into the active Media Pool bin with zero file copying.
 */
/**
 * Registers a probed video, audio, or still/RAW asset into the active bin of the Media Pool,
 * auto-creating Photo Versions for stills and surfacing FPS/resolution mismatch prompts if needed.
 *
 * プローブ済みメディア（映像・音声・静止画/RAW）をメディアプールの現在ビンへ登録し、
 * 必要に応じて FPS / 解像度の不一致確認プロンプトを設定します。
 */
internal fun ResolveViewModelImpl.importProbedMediaImpl(
    uriOrPath: String,
    displayName: String,
    fileSizeBytes: Long = 0L,
    probe: MediaProbeResult
): MediaPoolItem {
    val beforeProj = _uiState.value.activeProject
    val activeBin = SourceTapeHelper.writableTargetBinId(_uiState.value.selectedBinId, beforeProj.bins)
    val itemType = probe.type
    val safeFps = probe.fps.takeIf { it.isFinite() && it > 0.0 }
        ?: beforeProj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 }
        ?: 24.0
    val nativeProbedFps = probe.fps.takeIf { it.isFinite() && it > 0.0 } ?: safeFps
    val newItem = MediaPoolItem(
        id = "media_${UUID.randomUUID().toString().take(8)}",
        binId = activeBin,
        name = displayName.ifBlank { "Clip_${System.currentTimeMillis() % 10000}.mp4" },
        filePathOrUri = uriOrPath,
        type = itemType,
        width = if (itemType == MediaItemType.AUDIO) 0 else probe.width.coerceAtLeast(1),
        height = if (itemType == MediaItemType.AUDIO) 0 else probe.height.coerceAtLeast(1),
        fps = safeFps,
        nativeFps = nativeProbedFps,
        durationFrames = probe.durationFrames.coerceAtLeast(1L),
        startTc = probe.startTc.ifBlank { "01:00:00:00" },
        audioChannels = probe.audioChannels.coerceAtLeast(0),
        audioSampleRate = if (probe.audioChannels > 0) probe.audioSampleRate.coerceAtLeast(8_000) else 0,
        videoCodec = probe.videoCodec,
        audioCodec = probe.audioCodec,
        bitDepth = probe.bitDepth.coerceIn(8, 32),
        exif = probe.exif,
        proceduralPatternId = ""
    )

    val shouldCheckFirstVideoMismatch = onSystemImportMediaRequested != null &&
        (newItem.type == MediaItemType.VIDEO || newItem.type == MediaItemType.VIDEO_ONLY) &&
        beforeProj.timelines.isEmpty() &&
        beforeProj.mediaPool.none { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY }

    val targetDomain = if (_uiState.value.currentPage == ResolvePage.PHOTO && newItem.isStillOrPhotoContainer) {
        UndoStackDomain.COLOR_AND_PHOTO
    } else {
        UndoStackDomain.TIMELINE_EDITORIAL
    }

    val sizeInfo = if (fileSizeBytes > 1024L * 1024L) {
        " (${fileSizeBytes / (1024L * 1024L)} MB)"
    } else ""

    mutateProject(targetDomain, "Imported '${newItem.name}'$sizeInfo to Media Pool") { proj ->
        val updatedAlbums = if (newItem.type == MediaItemType.STILL_IMAGE || newItem.type == MediaItemType.RAW_PHOTO) {
            val activeAlbumId = proj.activePhotoAlbum?.id
            if (activeAlbumId != null) {
                proj.photoAlbums.map { album ->
                    if (album.id == activeAlbumId && newItem.id !in album.photoMediaIds) {
                        album.copy(
                            photoMediaIds = album.photoMediaIds + newItem.id,
                            selectedPhotoMediaId = newItem.id
                        )
                    } else album
                }
            } else {
                val createdAlbum = PhotoAlbum(
                    id = "album_${UUID.randomUUID().toString().take(6)}",
                    name = "Photo Album 1",
                    photoMediaIds = listOf(newItem.id),
                    selectedPhotoMediaId = newItem.id
                )
                listOf(createdAlbum)
            }
        } else {
            proj.photoAlbums
        }

        proj.copy(
            mediaPool = proj.mediaPool + newItem,
            photoAlbums = updatedAlbums,
            activePhotoAlbumId = proj.activePhotoAlbumId ?: updatedAlbums.firstOrNull()?.id
        )
    }

    _uiState.update { cur ->
        val settings = cur.activeProject.settings
        val fpsDiffers = shouldCheckFirstVideoMismatch &&
            !settings.isTimelineFrameRateLocked &&
            abs(newItem.fps - settings.timelineFrameRate) > 0.02
        val resDiffers = shouldCheckFirstVideoMismatch &&
            newItem.width > 0 && newItem.height > 0 &&
            (newItem.width != settings.timelineResolutionWidth || newItem.height != settings.timelineResolutionHeight)
        cur.copy(
            selectedMediaPoolItemIds = setOf(newItem.id),
            sourceViewerMediaId = newItem.id,
            sourceViewerFrame = 0L,
            pendingResolutionMismatchMediaId = if (resDiffers) newItem.id else cur.pendingResolutionMismatchMediaId,
            pendingFpsMismatchMediaId = if (fpsDiffers) newItem.id else cur.pendingFpsMismatchMediaId,
            pendingFpsMismatchValue = if (fpsDiffers) newItem.fps else cur.pendingFpsMismatchValue
        )
    }

    if (newItem.audioChannels > 0 || newItem.type == MediaItemType.AUDIO || newItem.type == MediaItemType.VIDEO) {
        RealAudioDecoder.preloadMediaPoolAudioAsync(appContext, listOf(newItem))
    }
    return newItem
}

/**
 * Imports external media files or dragged-and-dropped URIs into the active bin of the Media Pool.
 */
internal fun ResolveViewModelImpl.importExternalMediaDescriptorImpl(
    uriOrPath: String,
    displayName: String,
    fileSizeBytes: Long = 0L,
    localFileForProbe: File? = null
): MediaPoolItem {
    val defaultFps = _uiState.value.activeProject.settings.timelineFrameRate
        .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val probeTarget = localFileForProbe?.takeIf { it.exists() }?.absolutePath ?: uriOrPath
    val probe = RealMediaDecoder.probeMedia(
        context = appContext,
        uriOrPath = probeTarget,
        fallbackName = displayName,
        defaultFps = defaultFps
    )
    return importProbedMedia(
        uriOrPath = uriOrPath,
        displayName = displayName,
        fileSizeBytes = fileSizeBytes,
        probe = probe
    )
}
