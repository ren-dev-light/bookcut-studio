/**
 * BookCut Studio — Right Render Queue Job Manager, Interchange Exports & Preview Dialog (`ui.deliver`).
 *
 * Implements the right-hand Render Queue panel (`DeliverRenderQueuePanel`), one-click timeline
 * interchange export chips (`FCPXML`, `EDL`, `CSV`, `SRT`, `.drp` project archive), individual
 * `RenderQueueJobCard` items (live progress bar, ETA/elapsed timer, output file verification, reveal/share,
 * re-queue, cancel, delete), `Render All` / `Stop` execution controls, and `MetadataExportPreviewDialog`.
 *
 * 日本語:
 * BookCut Studio の右側レンダーキュー管理パネル・プロジェクト交換書き出し・プレビューダイアログ（`ui.deliver`）。
 * タイムライン交換フォーマット（`FCPXML`、`EDL`、`CSV`、`SRT`、`.drp`）のワンクリック書き出しチップ、
 * 各レンダージョブカード（進捗バー、残り時間、完了ファイル確認、再実行／削除）、`Render All` 一括レンダリング制御、
 * および書き出しメタデータ内容を確認するプレビューダイアログを提供します。
 */
package io.github.bookcut.studio.ui.deliver

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.ResolveInterchangeEngine
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Right-hand Render Queue manager with quick interchange chips (`FCPXML`/`EDL`/`CSV`/`SRT`/`.drp`), job list, and `Render All`.
 * 日本語: 交換形式クイック出力チップ・ジョブ一覧・`Render All` 一括レンダリング実行を備えた右側レンダーキューパネル。
 */
@Composable
internal fun DeliverRenderQueuePanel(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    timeline: TimelineModel,
    fps: Double,
    defaultExportDir: String,
    editingJobId: String?,
    onEditJob: (RenderQueueJob) -> Unit,
    onTriggerMetadataExport: (String, String, String) -> Unit,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val jobs = project.renderQueue
    val selectedJobIds = state.adrSessionUi.deliverSelectedJobIds
    var anchorJobId by remember(project.id) { mutableStateOf<String?>(null) }

    fun setSelectedJobIds(next: Set<String>) {
        controller.updateUi { ui ->
            ui.copy(adrSessionUi = ui.adrSessionUi.copy(deliverSelectedJobIds = next))
        }
    }

    // Prune stale IDs if jobs were deleted
    LaunchedEffect(jobs) {
        val validIds = jobs.map { it.id }.toSet()
        if (selectedJobIds.any { it !in validIds }) {
            setSelectedJobIds(selectedJobIds.intersect(validIds))
        }
        if (anchorJobId != null && anchorJobId !in validIds) {
            anchorJobId = null
        }
    }

    fun estimateJobFrames(job: RenderQueueJob): Long {
        val jobTl = project.timelines.firstOrNull { job.timelineId.isNotBlank() && it.id == job.timelineId }
            ?: project.timelines.firstOrNull { it.name == job.timelineName }
            ?: timeline
        val tlTotal = maxOf(
            jobTl.clips.maxOfOrNull { it.recordEndFrame } ?: 0L,
            jobTl.durationFrames,
            1L
        )
        val jIn = if (!job.settings.renderEntireTimeline && job.markInFrameSnapshot != null) {
            job.markInFrameSnapshot.coerceAtLeast(0L)
        } else {
            0L
        }
        val jOut = when {
            job.settings.renderEntireTimeline || job.markOutFrameSnapshot == null -> maxOf(tlTotal, jIn + 1L)
            job.markOutFrameSnapshot >= jIn -> maxOf(job.markOutFrameSnapshot, jIn + 1L)
            else -> maxOf(tlTotal, jIn + 1L)
        }
        return (jOut - jIn).coerceAtLeast(1L)
    }

    val readyOrRenderingCount = jobs.count { it.state == RenderJobState.READY || it.state == RenderJobState.RENDERING }
    val isCurrentlyRendering = jobs.any { it.state == RenderJobState.RENDERING }
    val hasCompletedJobs = jobs.any { it.state == RenderJobState.COMPLETED }

    val lastJobRightClickNano = remember { AtomicLong(0L) }
    var emptyQueueMenuOpen by remember { mutableStateOf(false) }
    var emptyQueueMenuOffset by remember { mutableStateOf(Offset.Zero) }

    val renderSelectedAction: (Set<String>) -> Unit = { targets ->
        if (targets.isNotEmpty() && !isCurrentlyRendering) {
            if (jobs.any { it.id in targets && it.state != RenderJobState.READY }) {
                controller.mutateProject(null) { proj ->
                    proj.copy(
                        renderQueue = proj.renderQueue.map { j ->
                            if (j.id in targets && j.state != RenderJobState.READY) {
                                j.copy(state = RenderJobState.READY, progressPercent = 0, errorMessage = null)
                            } else j
                        }
                    )
                }
            }
            controller.startDeliverRenderJobs(targets)
        }
    }

    val clearRenderedAction: () -> Unit = {
        val completedIds = jobs.filter { it.state == RenderJobState.COMPLETED }.map { it.id }.toSet()
        if (completedIds.isNotEmpty()) {
            controller.deleteDeliverRenderJobs(completedIds)
        }
    }

    val resetAllStatusesAction: () -> Unit = {
        if (jobs.isNotEmpty() && !isCurrentlyRendering) {
            controller.mutateProject(null, "Reset All Render Job Statuses") { proj ->
                proj.copy(
                    renderQueue = proj.renderQueue.map { j ->
                        j.copy(
                            state = RenderJobState.READY,
                            progressPercent = 0,
                            currentFps = 0f,
                            elapsedSeconds = 0L,
                            errorMessage = null
                        )
                    }
                )
            }
        }
    }

    val deleteAllJobsAction: () -> Unit = {
        val allIds = jobs.map { it.id }.toSet()
        if (allIds.isNotEmpty()) {
            controller.deleteDeliverRenderJobs(allIds)
        }
    }

    Column(
        modifier = modifier.background(ResolveColors.PanelBodyBg)
    ) {
        ResolvePanelHeader(
            title = rStr("Render Queue", "レンダーキュー"),
            subtitle = when {
                selectedJobIds.isNotEmpty() -> "${selectedJobIds.size}/${jobs.size} Selected"
                jobs.isEmpty() -> rStr("0 Jobs", "0 ジョブ")
                else -> rStr("${jobs.size} Jobs", "${jobs.size} ジョブ")
            }
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (jobs.isNotEmpty()) {
                    val allSelected = selectedJobIds.size == jobs.size
                    Text(
                        text = if (allSelected) rStr("Select None", "選択解除") else rStr("Select All", "すべて選択"),
                        fontSize = 9.sp,
                        color = ResolveColors.TextSecondary,
                        modifier = Modifier.clickable {
                            setSelectedJobIds(if (allSelected) emptySet() else jobs.map { it.id }.toSet())
                        }
                    )
                    Text(
                        text = rStr("Clear All", "すべてクリア"),
                        fontSize = 9.sp,
                        color = ResolveColors.TextMuted,
                        modifier = Modifier.clickable {
                            deleteAllJobsAction()
                        }
                    )
                }
            }
        }

        // Quick Timeline Interchange Export Bar: [FCPXML], [AAF], [EDL], [SRT], [VTT]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            QuickInterchangeChip(
                label = "FCPXML",
                onClick = {
                    val xml = DeliverRenderEngine.exportTimelineFcpxml(project, timeline)
                    val safeName = timeline.name.replace(" ", "_")
                    onTriggerMetadataExport("Final Cut Pro FCPXML 1.10", "$safeName.fcpxml", xml)
                },
                modifier = Modifier.weight(1f)
            )
            QuickInterchangeChip(
                label = "AAF",
                onClick = {
                    val aaf = ResolveInterchangeEngine.exportTimelineAaf(project, timeline)
                    val safeName = timeline.name.replace(" ", "_")
                    onTriggerMetadataExport("SMPTE AAF 1.1", "$safeName.aaf", aaf)
                },
                modifier = Modifier.weight(1f)
            )
            QuickInterchangeChip(
                label = "EDL",
                onClick = {
                    val edl = DeliverRenderEngine.exportTimelineCmx3600Edl(project, timeline)
                    val safeName = timeline.name.replace(" ", "_")
                    onTriggerMetadataExport("CMX 3600 EDL", "$safeName.edl", edl)
                },
                modifier = Modifier.weight(1f)
            )
            QuickInterchangeChip(
                label = "SRT",
                onClick = {
                    val srtStart = if (!project.deliverSettings.renderEntireTimeline && timeline.markInFrame != null) {
                        timeline.markInFrame.coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    val srtEnd = when {
                        project.deliverSettings.renderEntireTimeline || timeline.markOutFrame == null -> Long.MAX_VALUE
                        timeline.markOutFrame >= srtStart -> maxOf(timeline.markOutFrame, srtStart + 1L)
                        else -> Long.MAX_VALUE
                    }
                    val srt = DeliverRenderEngine.exportTimelineSubtitlesSrt(timeline, fps, srtStart, srtEnd)
                    val safeName = timeline.name.replace(" ", "_")
                    onTriggerMetadataExport("SubRip Subtitles (.srt)", "$safeName.srt", srt)
                },
                modifier = Modifier.weight(1f)
            )
            QuickInterchangeChip(
                label = "VTT",
                onClick = {
                    val vttStart = if (!project.deliverSettings.renderEntireTimeline && timeline.markInFrame != null) {
                        timeline.markInFrame.coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    val vttEnd = when {
                        project.deliverSettings.renderEntireTimeline || timeline.markOutFrame == null -> Long.MAX_VALUE
                        timeline.markOutFrame >= vttStart -> maxOf(timeline.markOutFrame, vttStart + 1L)
                        else -> Long.MAX_VALUE
                    }
                    val vtt = DeliverRenderEngine.exportTimelineSubtitlesWebVtt(timeline, fps, vttStart, vttEnd)
                    val safeName = timeline.name.replace(" ", "_")
                    onTriggerMetadataExport("WebVTT Subtitles (.vtt)", "$safeName.vtt", vtt)
                },
                modifier = Modifier.weight(1f)
            )
        }
        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

        // Queued Jobs List + Empty Render Queue Area Click-to-Deselect & Right-Click Menu
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(jobs) {
                    detectTapGestures {
                        if (selectedJobIds.isNotEmpty()) {
                            setSelectedJobIds(emptySet())
                        }
                    }
                }
                .desktopContextMenu { offsetPx ->
                    if (System.nanoTime() - lastJobRightClickNano.get() < 80_000_000L) return@desktopContextMenu
                    emptyQueueMenuOffset = offsetPx
                    emptyQueueMenuOpen = true
                }
        ) {
            if (jobs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No Jobs in Render Queue", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = ResolveColors.TextSecondary)
                        Text(
                            text = "Configure your deliverable on the left and click 'Add to Render Queue'.",
                            fontSize = 10.sp,
                            color = ResolveColors.TextMuted
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(jobs, key = { idx, job -> "${idx}_${job.id}" }) { jobIdx, job ->
                        val isSelected = job.id in selectedJobIds
                        val jobEstFrames = estimateJobFrames(job)
                        RenderQueueJobCard(
                            job = job,
                            estimatedTimelineFrames = jobEstFrames,
                            isSelected = isSelected,
                            isEditing = editingJobId == job.id,
                            isQueueRendering = isCurrentlyRendering,
                            hasCompletedJobs = hasCompletedJobs,
                            onNotifyRightClick = {
                                lastJobRightClickNano.set(System.nanoTime())
                                if (job.id !in selectedJobIds) {
                                    setSelectedJobIds(setOf(job.id))
                                    anchorJobId = job.id
                                }
                            },
                            onSelectCard = { shiftHeld, ctrlOrMetaHeld ->
                                when {
                                    shiftHeld -> {
                                        val anchorIdx = anchorJobId?.let { aid -> jobs.indexOfFirst { it.id == aid } }
                                            ?.takeIf { it >= 0 } ?: jobIdx
                                        val lo = min(anchorIdx, jobIdx)
                                        val hi = max(anchorIdx, jobIdx)
                                        val rangeIds = jobs.subList(lo, hi + 1).map { it.id }.toSet()
                                        setSelectedJobIds(if (ctrlOrMetaHeld) selectedJobIds + rangeIds else rangeIds)
                                    }
                                    ctrlOrMetaHeld -> {
                                        val next = if (isSelected) selectedJobIds - job.id else selectedJobIds + job.id
                                        setSelectedJobIds(next)
                                        anchorJobId = job.id
                                    }
                                    else -> {
                                        setSelectedJobIds(setOf(job.id))
                                        anchorJobId = job.id
                                    }
                                }
                            },
                            onToggleSelect = {
                                val next = if (isSelected) selectedJobIds - job.id else selectedJobIds + job.id
                                setSelectedJobIds(next)
                                anchorJobId = job.id
                            },
                            onEdit = { onEditJob(job) },
                            onDuplicate = {
                                val nextNum = (project.renderQueue.maxOfOrNull { it.jobNumber } ?: 0) + 1
                                val origFile = File(job.outputFilePath)
                                val dupName = "${origFile.nameWithoutExtension}_copy$nextNum.${origFile.extension.ifBlank { "mp4" }}"
                                val dupPath = File(origFile.parentFile ?: File(defaultExportDir), dupName).absolutePath
                                val duplicated = job.copy(
                                    id = "job_${UUID.randomUUID().toString().take(8)}",
                                    jobNumber = nextNum,
                                    outputFilePath = dupPath,
                                    publishedUri = "",
                                    state = RenderJobState.READY,
                                    progressPercent = 0,
                                    currentFps = 0f,
                                    elapsedSeconds = 0L,
                                    errorMessage = null
                                )
                                controller.mutateProject(null, "Duplicated Job ${job.jobNumber} -> Job $nextNum") { proj ->
                                    proj.copy(renderQueue = proj.renderQueue + duplicated)
                                }
                            },
                            onReRender = {
                                controller.mutateProject(null, "Re-rendering Job ${job.jobNumber}") { proj ->
                                    proj.copy(
                                        renderQueue = proj.renderQueue.map { j ->
                                            if (j.id == job.id) {
                                                j.copy(state = RenderJobState.READY, progressPercent = 0, errorMessage = null)
                                            } else j
                                        }
                                    )
                                }
                                controller.startDeliverRenderJobs(setOf(job.id))
                            },
                            onRenderSelected = {
                                renderSelectedAction(selectedJobIds.ifEmpty { setOf(job.id) })
                            },
                            onClearRendered = clearRenderedAction,
                            onResetAllStatuses = resetAllStatusesAction,
                            onDeleteAllJobs = deleteAllJobsAction,
                            onOpenOrShare = {
                                val targetPathOrUri = job.publishedUri.ifBlank { job.outputFilePath }
                                controller.openOrShareExportedFile(targetPathOrUri)
                            },
                            onResetStatus = {
                                controller.mutateProject(null, "Reset Job ${job.jobNumber} to Ready") { proj ->
                                    proj.copy(
                                        renderQueue = proj.renderQueue.map { j ->
                                            if (j.id == job.id) j.copy(state = RenderJobState.READY, progressPercent = 0, errorMessage = null) else j
                                        }
                                    )
                                }
                            },
                            onDelete = {
                                controller.deleteDeliverRenderJobs(setOf(job.id))
                            }
                        )
                    }
                }
            }

            ResolveCursorContextMenu(
                expanded = emptyQueueMenuOpen,
                cursorOffsetPx = emptyQueueMenuOffset,
                onDismissRequest = { emptyQueueMenuOpen = false },
                items = listOf(
                    ResolveContextMenuEntry(
                        label = "Render Selected",
                        enabled = selectedJobIds.isNotEmpty() && !isCurrentlyRendering,
                        onClick = { renderSelectedAction(selectedJobIds) }
                    ),
                    ResolveContextMenuEntry(
                        label = "Clear Rendered",
                        enabled = hasCompletedJobs,
                        onClick = clearRenderedAction
                    ),
                    ResolveContextMenuEntry(
                        label = "Reset All Job Statuses",
                        enabled = jobs.isNotEmpty() && !isCurrentlyRendering,
                        isDividerAfter = true,
                        onClick = resetAllStatusesAction
                    ),
                    ResolveContextMenuEntry(
                        label = "Delete All Jobs",
                        enabled = jobs.isNotEmpty(),
                        onClick = deleteAllJobsAction
                    )
                )
            )
        }

        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 1.dp)

        // Sticky Bottom Footer: `[Stop Render]` while active, `[Render Selected]` or `[Render All]` otherwise!
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val activeJob = jobs.firstOrNull { it.state == RenderJobState.RENDERING }
            val liveFooterEta = if (activeJob != null) {
                val pct = activeJob.progressPercent.coerceIn(0, 99)
                val activeJobFrames = estimateJobFrames(activeJob)
                val etaSec = when {
                    pct >= 2 && activeJob.elapsedSeconds > 0L ->
                        ((activeJob.elapsedSeconds.toDouble() * (100 - pct).toDouble()) / pct.toDouble()).roundToLong()
                    activeJob.currentFps > 0.1f -> {
                        val remFrames = (activeJobFrames.toDouble() * (100 - pct) / 100.0)
                        (remFrames / activeJob.currentFps.toDouble()).roundToLong()
                    }
                    else -> 0L
                }
                "Encoding • ETA ${formatSecondsHhMmSs(etaSec)}"
            } else {
                when {
                    selectedJobIds.isNotEmpty() -> "${selectedJobIds.size} Selected"
                    readyOrRenderingCount > 0 -> "$readyOrRenderingCount Ready"
                    jobs.isNotEmpty() -> "All Completed"
                    else -> "Queue Idle"
                }
            }

            Text(
                text = liveFooterEta,
                fontSize = 10.sp,
                fontFamily = if (isCurrentlyRendering) FontFamily.Monospace else FontFamily.SansSerif,
                color = if (isCurrentlyRendering) ResolveColors.CoralRed else ResolveColors.TextSecondary
            )

            if (isCurrentlyRendering) {
                ResolvePillButton(
                    text = rStr("Stop Render", "レンダー停止"),
                    isPrimaryAccent = true,
                    enabled = true,
                    onClick = {
                        controller.cancelDeliverRender()
                    }
                )
            } else if (selectedJobIds.isNotEmpty()) {
                ResolvePillButton(
                    text = rStr("Render Selected (${selectedJobIds.size})", "選択項目をレンダー (${selectedJobIds.size})"),
                    isPrimaryAccent = true,
                    enabled = true,
                    onClick = {
                        renderSelectedAction(selectedJobIds)
                    }
                )
            } else {
                ResolvePillButton(
                    text = rStr("Render All", "すべてレンダー"),
                    isPrimaryAccent = true,
                    enabled = jobs.isNotEmpty(),
                    onClick = {
                        if (jobs.none { it.state == RenderJobState.READY }) {
                            controller.mutateProject(null) { proj ->
                                proj.copy(
                                    renderQueue = proj.renderQueue.map { j ->
                                        j.copy(state = RenderJobState.READY, progressPercent = 0, errorMessage = null)
                                    }
                                )
                            }
                        }
                        controller.startDeliverRenderAll()
                    }
                )
            }
        }
    }
}

/**
 * Pill button triggering immediate timeline interchange or metadata export from the Render Queue header.
 * 日本語: レンダーキュー上部から各種交換フォーマット書き出しを即時実行するピルボタン。
 */
@Composable
internal fun QuickInterchangeChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(22.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(ResolveColors.ElevatedCardBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 9.sp, fontWeight = FontWeight.Medium, color = ResolveColors.TextPrimary, maxLines = 1)
    }
}

/**
 * Individual render job card displaying codec/resolution summary, progress bar, elapsed/ETA time, and file actions.
 * 日本語: ジョブごとの出力仕様・進捗バー・経過／残り時間・完了ファイル操作を表示するレンダージョブカード。
 */
@Composable
internal fun RenderQueueJobCard(
    job: RenderQueueJob,
    estimatedTimelineFrames: Long,
    isSelected: Boolean,
    isEditing: Boolean,
    isQueueRendering: Boolean,
    hasCompletedJobs: Boolean,
    onNotifyRightClick: () -> Unit,
    onSelectCard: (shiftHeld: Boolean, ctrlOrMetaHeld: Boolean) -> Unit,
    onToggleSelect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onReRender: () -> Unit,
    onRenderSelected: () -> Unit,
    onClearRendered: () -> Unit,
    onResetAllStatuses: () -> Unit,
    onDeleteAllJobs: () -> Unit,
    onOpenOrShare: () -> Unit,
    onResetStatus: () -> Unit,
    onDelete: () -> Unit
) {
    var contextOpen by remember { mutableStateOf(false) }
    var contextOffset by remember { mutableStateOf(Offset.Zero) }
    var lastModifiersShift by remember { mutableStateOf(false) }
    var lastModifiersCtrlMeta by remember { mutableStateOf(false) }
    val safeCurrentFps = job.currentFps.takeIf { it.isFinite() } ?: 0f
    val pctClamped = job.progressPercent.coerceIn(0, 100)
    val safeProgress = (pctClamped.toFloat() / 100f).let {
        if (it.isFinite()) it.coerceIn(0f, 1f) else 0f
    }

    val liveEtaSec = remember(pctClamped, job.elapsedSeconds, safeCurrentFps, estimatedTimelineFrames) {
        when {
            pctClamped >= 2 && job.elapsedSeconds > 0L ->
                ((job.elapsedSeconds.toDouble() * (100 - pctClamped).toDouble()) / pctClamped.toDouble()).roundToLong()
            safeCurrentFps > 0.1f -> {
                val remFrames = estimatedTimelineFrames.coerceAtLeast(1L).toDouble() * (100 - pctClamped) / 100.0
                (remFrames / safeCurrentFps.toDouble()).roundToLong()
            }
            else -> 0L
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(job.id) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.type == PointerEventType.Press) {
                            lastModifiersShift = ev.keyboardModifiers.isShiftPressed
                            lastModifiersCtrlMeta = ev.keyboardModifiers.isCtrlPressed || ev.keyboardModifiers.isMetaPressed
                        }
                    }
                }
            }
            .desktopContextMenu { offsetPx ->
                onNotifyRightClick()
                contextOffset = offsetPx
                contextOpen = true
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(if (isSelected) ResolveColors.ElevatedCardBg else ResolveColors.SubToolbarBg)
                .border(
                    width = if (isEditing || isSelected) 1.5.dp else 1.dp,
                    color = when {
                        isEditing -> ResolveColors.CoralRed
                        isSelected -> ResolveColors.FairlightEqCyan
                        job.state == RenderJobState.COMPLETED -> ResolveColors.RenderCompleteGreen
                        job.state == RenderJobState.RENDERING -> ResolveColors.CoralRed
                        else -> ResolveColors.SubtleBorder
                    },
                    shape = RoundedCornerShape(4.dp)
                )
                .clickable {
                    onSelectCard(lastModifiersShift, lastModifiersCtrlMeta)
                }
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Top Row: Multi-select Checkbox + Job Number + Status/ETA Badge + Duplicate + Edit + Delete ×
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onToggleSelect() },
                        modifier = Modifier.size(14.dp),
                        colors = CheckboxDefaults.colors(checkedColor = ResolveColors.FairlightEqCyan)
                    )
                    Text(
                        text = "Job ${job.jobNumber}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.TextPrimary
                    )
                    val (badgeBg, badgeText) = when (job.state) {
                        RenderJobState.READY -> ResolveColors.TokenChipBg to "Ready"
                        RenderJobState.RENDERING -> ResolveColors.CoralRedDim to
                            "$pctClamped% • ${"%.1f".format(Locale.US, safeCurrentFps)} fps • ETA ${formatSecondsHhMmSs(liveEtaSec)}"
                        RenderJobState.COMPLETED -> ResolveColors.RenderCompleteGreen to
                            "Completed in ${formatSecondsHhMmSs(job.elapsedSeconds.coerceAtLeast(1L))}"
                        RenderJobState.FAILED -> ResolveColors.FairlightMuteRed to "Failed"
                        RenderJobState.CANCELLED -> ResolveColors.TextDisabled to "Cancelled"
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(badgeBg)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(badgeText, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Duplicate Job",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(13.dp).clickable(onClick = onDuplicate)
                    )
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit Job",
                        tint = ResolveColors.TextSecondary,
                        modifier = Modifier.size(13.dp).clickable(onClick = onEdit)
                    )
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove Job",
                        tint = ResolveColors.TextMuted,
                        modifier = Modifier.size(14.dp).clickable(onClick = onDelete)
                    )
                }
            }

            Text(
                text = "${job.projectName} — ${job.timelineName}",
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = ResolveColors.TextPrimary
            )

            val audioSummary = if (job.settings.exportAudio) {
                " • ${job.settings.audioCodec} ${job.settings.audioBitDepth}-bit" +
                    if (job.settings.normalizeAudioOnExport) " (${job.settings.normalizeTargetLufs.toInt()} LUFS)" else ""
            } else ""
            Text(
                text = "${job.settings.preset.displayName} • ${job.settings.format} (${job.settings.videoCodec}) • ${job.settings.width}×${job.settings.height}$audioSummary",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = job.outputFilePath,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (job.state == RenderJobState.RENDERING) {
                LinearProgressIndicator(
                    progress = { safeProgress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = ResolveColors.CoralRed,
                    trackColor = ResolveColors.InputFieldBg
                )
            }

            if (job.state != RenderJobState.RENDERING) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (job.state == RenderJobState.COMPLETED) {
                        ResolvePillButton(
                            text = "Reveal / Share",
                            height = 22.dp,
                            onClick = onOpenOrShare
                        )
                    }
                    if (job.state == RenderJobState.COMPLETED || job.state == RenderJobState.FAILED || job.state == RenderJobState.CANCELLED) {
                        ResolvePillButton(
                            text = "Re-render",
                            height = 22.dp,
                            onClick = onReRender
                        )
                    }
                    ResolvePillButton(
                        text = "Duplicate",
                        height = 22.dp,
                        onClick = onDuplicate
                    )
                }
            }

            if (!job.errorMessage.isNullOrBlank()) {
                Text(job.errorMessage, fontSize = 9.sp, color = ResolveColors.CoralRed)
            }
        }

        ResolveCursorContextMenu(
            expanded = contextOpen,
            cursorOffsetPx = contextOffset,
            onDismissRequest = { contextOpen = false },
            items = buildList {
                if (job.state == RenderJobState.COMPLETED) {
                    add(
                        ResolveContextMenuEntry(
                            label = "Reveal in Files / Share",
                            onClick = onOpenOrShare
                        )
                    )
                }
                add(
                    ResolveContextMenuEntry(
                        label = "Render Selected",
                        enabled = !isQueueRendering,
                        onClick = onRenderSelected
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Re-render Job Now",
                        enabled = !isQueueRendering,
                        onClick = onReRender
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Edit Job Settings",
                        onClick = onEdit
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Duplicate Job",
                        onClick = onDuplicate
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Clear Render Status (Ready)",
                        enabled = job.state != RenderJobState.RENDERING,
                        isDividerAfter = true,
                        onClick = onResetStatus
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Clear Rendered",
                        enabled = hasCompletedJobs,
                        onClick = onClearRendered
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Reset All Job Statuses",
                        enabled = !isQueueRendering,
                        isDividerAfter = true,
                        onClick = onResetAllStatuses
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Delete Job",
                        enabled = true,
                        onClick = onDelete
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Delete All Jobs",
                        enabled = true,
                        onClick = onDeleteAllJobs
                    )
                )
            }
        )
    }
}

/**
 * Modal dialog previewing exported `FCPXML`, `EDL`, `CSV`, or `SRT` content with clipboard copy support.
 * 日本語: 書き出された `FCPXML`・`EDL`・`CSV`・`SRT` 等の内容をプレビューしクリップボードへコピーできるダイアログ。
 */
@Composable
internal fun MetadataExportPreviewDialog(
    preview: MetadataExportPreview,
    onOpenOrShare: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(660.dp)
                .heightIn(max = 460.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(ResolveColors.PanelBodyBg)
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Timeline Export — ${preview.title}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary
                )
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close",
                    tint = ResolveColors.TextSecondary,
                    modifier = Modifier.size(16.dp).clickable(onClick = onDismiss)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Saved to: ${preview.savedFilePath}",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = ResolveColors.AudioTrackBar
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.8.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    Text(
                        text = preview.content.ifBlank { "(No subtitle events on active track)" },
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextPrimary
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ResolvePillButton(text = "Reveal / Share", onClick = onOpenOrShare)
                ResolvePillButton(text = "Done", isPrimaryAccent = true, onClick = onDismiss)
            }
        }
    }
}
