/**
 * BookCut Studio — Cut Page Top Toolbar, Media Pool Drawer, Drag Source & Multi-Cam Sync Bin Drawer
 * (`CutMediaAndSyncDrawers.kt`).
 *
 * Houses the Cut Page's asset ingestion and multi-camera Sync Bin selection components:
 * - [RawSyncCandidate] & [SyncAngleEntry]: Synchronized camera angle models with frame offset & range status.
 * - [triggerSyncBinLiveOverwriteCut]: Places synchronized `V2` video-only cutaways without `.mod()` wrap-around
 *   while preserving `V1` primary story and `A1` master dialogue audio.
 * - [CutTopToolbar]: 6-tab left drawer selector (`Media Pool`, `Sync Bin`, `Transitions`, `Titles`,
 *   `Effects`, `Keyframes`), Timeline selector/resolution pill, and right-side `Inspector` / `Mixer` toggles.
 * - [CutMediaPoolDrawer], [CutMediaPoolItemContextMenu], [CutMediaClipCard], & [cutPayloadDragSource].
 * - [CutSyncBinDrawer]: Synchronized multi-angle timeline strip (`Angles 1..9`) with sync mode pills
 *   (`Timecode`, `Audio`, `In`, `Out`), `Live Overwrite` toggle, and one-click `Place on V2` cutaway button.
 *
 * 【日本語概要】
 * BookCut Studio — カットページ上部ツールバー・メディアプールドロワー・ドラッグソース＆マルチカム・シンクビンドロワー
 * (`CutMediaAndSyncDrawers.kt`)。
 * - [RawSyncCandidate] / [SyncAngleEntry]：マルチカム／個別カメラ素材の同期オフセットと有効範囲モデル。
 * - [triggerSyncBinLiveOverwriteCut]：`V1` 本線と `A1` マスター音声を保護したまま、同期フレームで `V2` へ映像カットアウェイを配置。
 * - [CutTopToolbar]：左側6種アセットドロワー切替、タイムライン選択・解像度バッジ、右側インスペクタ／ミキサー表示トグル。
 * - [CutMediaPoolDrawer] / [CutMediaClipCard]：メディア一覧・検索・ソート・右クリックメニュー・即時ドラッグ。
 * - [CutSyncBinDrawer]：同期基準切替（タイムコード／音声／イン／アウト）とアングル `1..9` の同期フィルムストリップ＆`V2` 配置UI。
 */

package io.github.bookcut.studio.ui.cut

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed as lazyListItemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.gfx.ProceduralFrameGenerator
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.ui.media.evaluateSmartBinDefinition
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.nle.TimelinePointerZoneKind
import io.github.bookcut.studio.engine.nle.TrackHoverHitResult
import io.github.bookcut.studio.engine.nle.TrimOperation
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.edit.ResolveCompactAudioMixer
import io.github.bookcut.studio.ui.edit.ResolveDockedKeyframesPanel
import io.github.bookcut.studio.ui.edit.ResolveNleInspectorPanel
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import java.util.Locale
import java.util.UUID
import kotlin.math.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density

/**
 * Unpacked camera candidate from either a `MULTICAM_CLIP` container or a standalone bin video asset.
 *
 * 【日本語】マルチカムクリップまたはビン内ビデオ素材から展開されたシンクビン同期候補モデル。
 */
internal data class RawSyncCandidate(
    val item: MediaPoolItem,
    val precomputedMulticamAngle: MulticamAngle? = null,
    val parentMulticamId: String? = null
)

/**
 * Evaluated Sync Bin camera angle (`1..9`) holding its frame offset relative to `V1` and instantaneous sync state.
 *
 * 【日本語】`V1` 主映像に対する同期フレームオフセットと現在プレイヘッドでの同期有効範囲状態を持つカメラアングル情報。
 */
internal data class SyncAngleEntry(
    val angleIndex: Int,
    val item: MediaPoolItem,
    val syncOffsetFrames: Long,
    val currentCamFrame: Long,
    val isInSyncRange: Boolean,
    val syncBadge: String
)


/**
 * Performs Cut Page Sync Bin `Live Overwrite` / `Place on Top` (`F12`) / `Source Overwrite`
 * onto `V2` (creating `V2` if needed) with `targetAudioTrack = 0` so `V1` and `A1` master audio stay 100% untouched:
 * - Synchronizes source start frame via `(timelineFrame - syncOffsetFrames)` with ZERO `.mod()` wrap-around!
 * - Honors `[tl.markInFrame .. tl.markOutFrame]` if marked, else `[angleClip.markInFrame .. angleClip.markOutFrame]` if marked,
 *   else `minOf(5 * fps, remainingFrames)` (~5s cutaway) when paused, or responsive live duration during playback!
 *
 * 【日本語】シンクビンで選択されたカメラアングルを `V1` および `A1` マスター音声を保持したまま `V2` トラックへフレーム同期（ラップアラウンドなし）でカットアウェイ配置／ライブ上書きします。
 */
internal fun triggerSyncBinLiveOverwriteCut(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    angleClip: MediaPoolItem,
    syncOffsetFrames: Long,
    liveOverwrite: Boolean,
    isPlaying: Boolean,
    useLiveGestureMutation: Boolean = false,
    forceOutOfRange: Boolean = false,
    fps: Double,
    customBannerPrefix: String? = null
): String? {
    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val defaultCutawayFrames = (safeFps * 5.0).roundToLong().coerceAtLeast(1L)
    val liveInitialFrames = (safeFps * 0.5).roundToLong().coerceAtLeast(6L)
    val ensuredTl = state.activeProject.activeTimeline ?: controller.ensureActiveTimelineForEdit(angleClip)
    var createdId: String? = null
    var skippedOutOfRange = false

    val banner = when {
        customBannerPrefix != null -> "$customBannerPrefix (Sync V2): ${angleClip.name}"
        liveOverwrite && isPlaying -> "Sync Bin Live Overwrite: ${angleClip.name}"
        else -> "Sync Bin Cut V2: ${angleClip.name}"
    }

    val applyTransform: (ResolveProject) -> ResolveProject = transform@{ proj ->
        val baseTl = proj.activeTimeline ?: proj.timelines.firstOrNull { it.id == ensuredTl.id } ?: return@transform proj
        var workingTl = baseTl
        while (workingTl.tracks.count { it.type == TrackType.VIDEO } < 2) {
            workingTl = TimelineEditEngine.addTrack(workingTl, TrackType.VIDEO)
        }
        val ph = workingTl.playheadFrame.coerceAtLeast(0L)
        val clipDurCap = angleClip.durationFrames.coerceAtLeast(1L)

        val tlIn = baseTl.markInFrame
        val tlOut = baseTl.markOutFrame
        val camIn = angleClip.markInFrame
        val camOut = angleClip.markOutFrame

        val resolvedCutaway: Triple<Long, Long, Long>? = when {
            isPlaying && liveOverwrite -> {
                val rawCam = ph - syncOffsetFrames
                if (rawCam !in 0L until clipDurCap && !forceOutOfRange) {
                    null
                } else {
                    val srcStart = rawCam.coerceIn(0L, (clipDurCap - 1L).coerceAtLeast(0L))
                    val rem = (clipDurCap - srcStart).coerceAtLeast(1L)
                    Triple(ph, srcStart, minOf(liveInitialFrames, rem))
                }
            }
            tlIn != null && tlOut != null && tlOut > tlIn -> {
                val rawStart = tlIn - syncOffsetFrames
                val rawEnd = tlOut - syncOffsetFrames
                val ovStart = maxOf(0L, rawStart)
                val ovEnd = minOf(clipDurCap, rawEnd)
                if (ovEnd > ovStart) {
                    val recStart = (tlIn + (ovStart - rawStart)).coerceAtLeast(0L)
                    Triple(recStart, ovStart, (ovEnd - ovStart).coerceAtLeast(1L))
                } else if (forceOutOfRange) {
                    val srcStart = rawStart.coerceIn(0L, (clipDurCap - 1L).coerceAtLeast(0L))
                    val dur = (tlOut - tlIn).coerceAtMost((clipDurCap - srcStart).coerceAtLeast(1L))
                    Triple(tlIn.coerceAtLeast(0L), srcStart, dur)
                } else {
                    null
                }
            }
            camIn != null && camOut != null && camOut > camIn -> {
                val srcStart = camIn.coerceIn(0L, (clipDurCap - 1L).coerceAtLeast(0L))
                val srcEnd = camOut.coerceIn(srcStart + 1L, clipDurCap)
                val rawRecStart = srcStart + syncOffsetFrames
                if (rawRecStart >= 0L) {
                    Triple(rawRecStart, srcStart, (srcEnd - srcStart).coerceAtLeast(1L))
                } else {
                    val overhang = -rawRecStart
                    val span = srcEnd - srcStart
                    if (overhang < span) {
                        Triple(0L, srcStart + overhang, (span - overhang).coerceAtLeast(1L))
                    } else if (forceOutOfRange) {
                        Triple(ph, srcStart, span.coerceAtLeast(1L))
                    } else {
                        null
                    }
                }
            }
            else -> {
                val rawCam = ph - syncOffsetFrames
                if (rawCam !in 0L until clipDurCap && !forceOutOfRange) {
                    null
                } else {
                    val srcStart = rawCam.coerceIn(0L, (clipDurCap - 1L).coerceAtLeast(0L))
                    val remainingFrames = (clipDurCap - srcStart).coerceAtLeast(1L)
                    Triple(ph, srcStart, minOf(defaultCutawayFrames, remainingFrames))
                }
            }
        }

        if (resolvedCutaway == null) {
            skippedOutOfRange = true
            return@transform proj
        }

        val (recStart, syncedSrcStart, dur) = resolvedCutaway

        // Pass temporary marked copy directly into executeEdit WITHOUT mutating proj.mediaPool!
        val tempCamClip = angleClip.copy(
            markInFrame = syncedSrcStart,
            markOutFrame = (syncedSrcStart + dur).coerceAtMost(clipDurCap)
        )
        val oldIds = workingTl.clips.map { it.id }.toSet()
        val editedTl = TimelineEditEngine.executeEdit(
            timeline = workingTl.copy(
                playheadFrame = recStart,
                markInFrame = null,
                markOutFrame = null
            ),
            mediaItem = tempCamClip,
            sourcePlayheadFrame = syncedSrcStart,
            action = EditActionType.OVERWRITE_F10,
            targetVideoTrack = 2,
            targetAudioTrack = 0,
            projectFps = safeFps,
            mediaPool = proj.mediaPool
        ).copy(
            markInFrame = baseTl.markInFrame,
            markOutFrame = baseTl.markOutFrame
        )
        val newClip = editedTl.clips.firstOrNull { it.id !in oldIds && it.trackType == TrackType.VIDEO && it.trackIndex == 2 }
        createdId = newClip?.id
        val finalTl = if (isPlaying && liveOverwrite) editedTl.copy(playheadFrame = ph) else editedTl
        proj.copy(
            timelines = proj.timelines.map { if (it.id == baseTl.id) finalTl else it }
        )
    }

    if (useLiveGestureMutation) {
        controller.mutateProjectLive(
            domain = UndoStackDomain.TIMELINE_EDITORIAL,
            bannerMessage = banner,
            transform = applyTransform
        )
    } else {
        controller.mutateProject(
            domain = UndoStackDomain.TIMELINE_EDITORIAL,
            bannerMessage = banner,
            transform = applyTransform
        )
    }

    if (skippedOutOfRange) {
        controller.updateUi {
            it.copy(statusBannerMessage = "'${angleClip.name}' is out of sync range at current playhead")
        }
        return null
    }

    createdId?.let { cid ->
        controller.updateUi { it.copy(selectedTimelineClipIds = setOf(cid)) }
    }
    return createdId
}

/**
 * Top 30dp Cut Page bar hosting the 6 asset drawer mode buttons, active timeline dropdown, resolution badge,
 * Import Media shortcut, and right-side Inspector / Audio Mixer toggles.
 *
 * 【日本語】カットページ最上部（30dp）の6モードドロワー切替・タイムライン選択・解像度表示・メディア読込・右ドック切替ツールバー。
 */
@Composable
internal fun CutTopToolbar(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val drawers = listOf(
        "Media Pool" to Icons.Default.VideoLibrary,
        "Sync Bin" to Icons.Default.GridView,
        "Transitions" to Icons.Default.CompareArrows,
        "Titles" to Icons.Default.Title,
        "Effects" to Icons.Default.AutoFixHigh,
        "Keyframes" to Icons.Default.Timeline
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(ResolveColors.GlobalBarBg)
            .padding(horizontal = 8.dp)
    ) {
        Row(
            modifier = Modifier.align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            drawers.forEach { (name, icon) ->
                ResolveToolbarToggle(
                    label = name,
                    icon = icon,
                    active = state.cutLeftDrawer == name,
                    onClick = { controller.updateUi { it.copy(cutLeftDrawer = name) } }
                )
            }
        }

        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = state.activeProject.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary,
                maxLines = 1
            )
            if (state.isEdited) {
                Text(
                    text = "|  Edited",
                    fontSize = 11.sp,
                    color = ResolveColors.TextMuted,
                    maxLines = 1
                )
            }
        }

        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ResolveToolbarToggle(
                label = "Quick Export",
                icon = Icons.Default.IosShare,
                active = state.showQuickExportDialog,
                onClick = { controller.updateUi { it.copy(showQuickExportDialog = true) } }
            )
            ResolveToolbarToggle(
                label = "Mixer",
                icon = Icons.Default.Equalizer,
                active = state.cutShowMixer,
                onClick = { controller.updateUi { it.copy(cutShowMixer = !it.cutShowMixer) } }
            )
            ResolveToolbarToggle(
                label = "Inspector",
                icon = Icons.Default.Tune,
                active = state.cutShowInspector,
                onClick = { controller.updateUi { it.copy(cutShowInspector = !it.cutShowInspector) } }
            )
        }
    }
}

internal object CutDragCursorTracker {
    var pointerInRoot by mutableStateOf(Offset.Zero)
}

/**
 * Stable desktop mouse drag source keyed on `Unit` with `rememberUpdatedState` so updating
 * `activeDragPayload` mid-drag NEVER cancels the gesture!
 *
 * 【日本語】`Unit` キーと `rememberUpdatedState` により、ドラッグ中に `activeDragPayload` が更新されてもジェスチャーが途切れないカットページ用ドラッグソース修飾子。
 */
internal fun Modifier.cutPayloadDragSource(
    payload: ResolveDragPayload,
    controller: ResolveController,
    onCommitDrop: (ResolveDragPayload, Offset) -> Unit
): Modifier = composed {
    var originInRoot by remember { mutableStateOf(Offset.Zero) }
    val currentPayload by rememberUpdatedState(payload)
    val currentController by rememberUpdatedState(controller)
    val currentCommitDrop by rememberUpdatedState(onCommitDrop)

    this
        .onGloballyPositioned { coords ->
            originInRoot = coords.boundsInRoot().topLeft
        }
        .pointerInput(Unit) {
            var currentRootPos = Offset.Zero
            var activePayloadSnapshot: ResolveDragPayload? = null
            detectDragGestures(
                onDragStart = { startOffset ->
                    val snap = currentPayload
                    activePayloadSnapshot = snap
                    currentRootPos = originInRoot + startOffset
                    CutDragCursorTracker.pointerInRoot = currentRootPos
                    currentController.updateUi { it.copy(activeDragPayload = snap) }
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    currentRootPos += dragAmount
                    CutDragCursorTracker.pointerInRoot = currentRootPos
                },
                onDragEnd = {
                    val snap = activePayloadSnapshot ?: currentPayload
                    activePayloadSnapshot = null
                    CutDragCursorTracker.pointerInRoot = Offset.Zero
                    currentCommitDrop(snap, currentRootPos)
                },
                onDragCancel = {
                    activePayloadSnapshot = null
                    CutDragCursorTracker.pointerInRoot = Offset.Zero
                    currentController.updateUi { it.copy(activeDragPayload = null) }
                }
            )
        }
}

/**
 * Cut Page Media Pool asset drawer supporting Bin navigation, Thumbnail/Filmstrip/List views, sorting,
 * Source Clip / Source Tape loading, and drag-and-drop onto the viewer or dual timelines.
 *
 * 【日本語】ビン階層移動・表示モード切替・ソート・ソーステープ読込・デュアルタイムラインへのドラッグを備えたカット用メディアプールドロワー。
 */
@Composable
internal fun CutMediaPoolDrawer(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onCommitDrop: (ResolveDragPayload, Offset) -> Unit
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    var searchQuery by remember { mutableStateOf("") }
    var listViewMode by remember { mutableStateOf(false) }
    var renameBinTarget by remember { mutableStateOf<MediaBin?>(null) }
    var renameBinDraft by remember { mutableStateOf("") }
    var emptyPoolMenuExpanded by remember { mutableStateOf(false) }
    var emptyPoolMenuOffset by remember { mutableStateOf(Offset.Zero) }
    val proxiesDisabledGlobally = project.settings.proxyHandlingModeEnum == ProxyHandlingMode.DISABLE_ALL_PROXIES

    val usedMediaIds = remember(timeline?.clips) {
        timeline?.clips?.mapNotNull { it.mediaPoolItemId }?.toSet().orEmpty()
    }
    val bins = remember(project.bins) { project.bins.filter { !it.isPowerBin } }
    val isPowerSelected = SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) ||
        project.bins.any { it.id == state.selectedBinId && it.isPowerBin }
    val activeSmartBin = remember(project.smartBins, state.selectedBinId) {
        SourceTapeHelper.resolveSmartBin(state.selectedBinId, project.smartBins)
    }
    val activeBin = if (!isPowerSelected && activeSmartBin == null) {
        bins.firstOrNull { it.id == state.selectedBinId } ?: bins.firstOrNull()
    } else {
        null
    }

    val visibleItems = remember(project.mediaPool, project.bins, project.smartBins, state.powerBinItems, state.selectedBinId, searchQuery) {
        val sourceList = when {
            isPowerSelected -> {
                val fromPool = project.mediaPool.filter {
                    it.binId == state.selectedBinId ||
                        (SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) && SourceTapeHelper.isVirtualPowerBinId(it.binId))
                }
                (state.powerBinItems + fromPool).distinctBy { it.id }
            }
            activeSmartBin != null -> {
                project.mediaPool.filter { evaluateSmartBinDefinition(activeSmartBin, it) }
            }
            else -> {
                project.mediaPool.filter { state.selectedBinId == "master" || it.binId == state.selectedBinId }
            }
        }
        sourceList.filter { item ->
            searchQuery.isBlank() || item.name.contains(searchQuery, ignoreCase = true)
        }.distinctBy { it.id }
    }

    fun createNewBinInCutPool(parentBinId: String?) {
        val nextIdx = project.bins.count { !it.isPowerBin } + 1
        val newBin = MediaBin(
            id = "bin_${UUID.randomUUID().toString().take(8)}",
            name = "Bin $nextIdx",
            parentBinId = parentBinId
        )
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Created '${newBin.name}'") { proj ->
            proj.copy(bins = proj.bins + newBin)
        }
        controller.updateUi { it.copy(selectedBinId = newBin.id) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ResolvePlainTooltip("Import Media (Ctrl+I)") {
                Icon(
                    imageVector = Icons.Default.CreateNewFolder,
                    contentDescription = "Import Media",
                    tint = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable { controller.requestImportMediaFromSystem() }
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                bins.forEachIndexed { idx, bin ->
                    val isCurrent = !isPowerSelected && activeSmartBin == null && bin.id == (activeBin?.id ?: "master")
                    var binMenuOpen by remember { mutableStateOf(false) }
                    var binMenuOffset by remember { mutableStateOf(Offset.Zero) }
                    val binTint = resolveClipColorOrNull(bin.binColor)
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier
                                .desktopContextMenu { off ->
                                    controller.updateUi { it.copy(selectedBinId = bin.id) }
                                    binMenuOffset = off
                                    binMenuOpen = true
                                }
                                .clickable {
                                    controller.updateUi { it.copy(selectedBinId = bin.id) }
                                }
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        ) {
                            if (binTint != null) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(binTint)
                                )
                            }
                            Text(
                                text = bin.name,
                                fontSize = 11.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) ResolveColors.TextPrimary else ResolveColors.TextMuted
                            )
                        }
                        ResolveCursorContextMenu(
                            expanded = binMenuOpen,
                            cursorOffsetPx = binMenuOffset,
                            onDismissRequest = { binMenuOpen = false },
                            items = listOf(
                                ResolveContextMenuEntry(
                                    label = "New Bin",
                                    shortcut = "Ctrl+Shift+N",
                                    onClick = { createNewBinInCutPool(bin.id) }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Rename",
                                    enabled = bin.id != "master",
                                    onClick = {
                                        renameBinTarget = bin
                                        renameBinDraft = bin.name
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Delete",
                                    enabled = bin.id != "master",
                                    onClick = {
                                        if (bin.id != "master") {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Bin '${bin.name}'") { proj ->
                                                proj.copy(
                                                    bins = proj.bins.filterNot { it.id == bin.id },
                                                    mediaPool = proj.mediaPool.map { item ->
                                                        if (item.binId == bin.id) item.copy(binId = bin.parentBinId ?: "master") else item
                                                    }
                                                )
                                            }
                                            if (state.selectedBinId == bin.id) {
                                                controller.updateUi { it.copy(selectedBinId = bin.parentBinId ?: "master") }
                                            }
                                        }
                                    }
                                )
                            )
                        )
                    }
                    if (idx < bins.lastIndex) {
                        Text("/", fontSize = 10.sp, color = ResolveColors.TextDisabled)
                    }
                }
                if (project.smartBins.isNotEmpty()) {
                    Text("|", fontSize = 10.sp, color = ResolveColors.TextDisabled)
                    project.smartBins.forEachIndexed { sbIdx, sb ->
                        val isSbActive = activeSmartBin?.id == sb.id
                        Text(
                            text = sb.name,
                            fontSize = 10.sp,
                            fontWeight = if (isSbActive) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSbActive) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.clickable {
                                controller.updateUi { it.copy(selectedBinId = sb.id) }
                            }
                        )
                        if (sbIdx < project.smartBins.lastIndex) {
                            Text("·", fontSize = 10.sp, color = ResolveColors.TextDisabled)
                        }
                    }
                }
                if (state.showPowerBins && state.powerBinItems.isNotEmpty()) {
                    Text("|", fontSize = 10.sp, color = ResolveColors.TextDisabled)
                    val isPower = isPowerSelected
                    Text(
                        text = "Power Bins",
                        fontSize = 10.sp,
                        fontWeight = if (isPower) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isPower) ResolveColors.CoralRed else ResolveColors.TextMuted,
                        modifier = Modifier.clickable {
                            controller.updateUi { it.copy(selectedBinId = "power_master") }
                        }
                    )
                }
            }

            ResolveTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search bin...",
                modifier = Modifier.width(110.dp)
            )

            Icon(
                imageVector = if (listViewMode) Icons.Default.GridView else Icons.Default.ViewList,
                contentDescription = "Toggle View",
                tint = ResolveColors.TextSecondary,
                modifier = Modifier
                    .size(15.dp)
                    .clickable { listViewMode = !listViewMode }
            )
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                val change = event.changes.firstOrNull()
                                if (change != null && !change.isConsumed) {
                                    change.consume()
                                    emptyPoolMenuOffset = change.position
                                    emptyPoolMenuExpanded = true
                                }
                            }
                        }
                    }
                }
        ) {
            if (listViewMode) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    lazyListItemsIndexed(
                        visibleItems,
                        key = { idx, item -> "${idx}_${item.id}" }
                    ) { _, item ->
                        val isSelected = item.id in state.selectedMediaPoolItemIds
                        var rowMenuOpen by remember { mutableStateOf(false) }
                        var rowMenuOffset by remember { mutableStateOf(Offset.Zero) }
                        val clipSwatch = resolveClipColorOrNull(item.clipColor)
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(26.dp)
                                    .background(if (isSelected) ResolveColors.CoralRedDim else Color.Transparent)
                                    .cutPayloadDragSource(
                                        payload = ResolveDragPayload.MediaPoolClip(item.id),
                                        controller = controller,
                                        onCommitDrop = onCommitDrop
                                    )
                                    .desktopContextMenu { off ->
                                        if (item.id !in state.selectedMediaPoolItemIds) {
                                            controller.updateUi { it.copy(selectedMediaPoolItemIds = setOf(item.id)) }
                                        }
                                        rowMenuOffset = off
                                        rowMenuOpen = true
                                    }
                                    .clickable {
                                        controller.updateUi {
                                            it.copy(
                                                selectedMediaPoolItemIds = setOf(item.id),
                                                sourceViewerMediaId = item.id,
                                                sourceViewerFrame = item.markInFrame ?: item.posterFrame ?: 0L
                                            )
                                        }
                                    }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (clipSwatch != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(clipSwatch)
                                    )
                                }
                                Text(item.name, fontSize = 11.sp, color = ResolveColors.TextPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                ResolveProxyBadgePill(
                                    hasProxy = !item.proxyFilePath.isNullOrBlank() || item.proxyStatus == "Ready" || item.proxyStatus == "Linked",
                                    proxyStatus = item.proxyStatus,
                                    proxiesDisabledGlobally = proxiesDisabledGlobally,
                                    hasOptimized = !item.optimizedMediaFilePath.isNullOrBlank()
                                )
                                Text(
                                    "${item.width}x${item.height}  ${"%.2f".format(Locale.US, item.fps)}fps",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextMuted
                                )
                            }
                            CutMediaPoolItemContextMenu(
                                expanded = rowMenuOpen,
                                cursorOffsetPx = rowMenuOffset,
                                onDismiss = { rowMenuOpen = false },
                                item = item,
                                state = state,
                                controller = controller
                            )
                        }
                        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 112.dp),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(visibleItems, key = { idx, item -> "${idx}_${item.id}" }) { _, item ->
                        CutMediaClipCard(
                            item = item,
                            isSelected = item.id in state.selectedMediaPoolItemIds,
                            isUsedInTimeline = item.id in usedMediaIds,
                            proxiesDisabledGlobally = proxiesDisabledGlobally,
                            state = state,
                            controller = controller,
                            onCommitDrop = onCommitDrop,
                            onHoverScrubFrame = { scrubFrame ->
                                controller.updateUi {
                                    it.copy(
                                        sourceViewerMediaId = item.id,
                                        sourceViewerFrame = scrubFrame
                                    )
                                }
                            },
                            onSelectLabel = {
                                controller.updateUi {
                                    it.copy(
                                        selectedMediaPoolItemIds = setOf(item.id),
                                        sourceViewerMediaId = item.id,
                                        sourceViewerFrame = item.markInFrame ?: item.posterFrame ?: 0L
                                    )
                                }
                            },
                            onDoubleClickOpenSource = {
                                if (item.type == MediaItemType.TIMELINE && item.linkedTimelineId != null) {
                                    controller.mutateProject(null) { proj ->
                                        proj.copy(activeTimelineId = item.linkedTimelineId)
                                    }
                                } else {
                                    controller.updateUi {
                                        it.copy(
                                            selectedMediaPoolItemIds = setOf(item.id),
                                            sourceViewerMediaId = item.id,
                                            sourceViewerFrame = item.markInFrame ?: item.posterFrame ?: 0L,
                                            cutViewerMode = "Source Clip"
                                        )
                                    }
                                }
                            }
                        )
                    }
                }
            }

            ResolveCursorContextMenu(
                expanded = emptyPoolMenuExpanded,
                cursorOffsetPx = emptyPoolMenuOffset,
                onDismissRequest = { emptyPoolMenuExpanded = false },
                items = listOf(
                    ResolveContextMenuEntry(
                        label = "Import Media...",
                        shortcut = "Ctrl+I",
                        onClick = { controller.requestImportMediaFromSystem() }
                    ),
                    ResolveContextMenuEntry(
                        label = "New Bin",
                        shortcut = "Ctrl+Shift+N",
                        onClick = { createNewBinInCutPool(SourceTapeHelper.writableTargetBinId(state.selectedBinId, project.bins)) }
                    ),
                    ResolveContextMenuEntry(
                        label = "Create New Timeline...",
                        shortcut = "Ctrl+N",
                        isDividerAfter = true,
                        onClick = {
                            controller.updateUi {
                                it.copy(newTimelineUseSelectedClips = false, showNewTimelineDialog = true)
                            }
                        }
                    ),
                    ResolveContextMenuEntry(
                        label = "Paste",
                        shortcut = "Ctrl+V",
                        enabled = state.clipboardMediaPoolItems.isNotEmpty(),
                        onClick = {
                            val targetBin = SourceTapeHelper.writableTargetBinId(state.selectedBinId, project.bins)
                            val pasted = state.clipboardMediaPoolItems.map { clip ->
                                clip.copy(
                                    id = "mp_${UUID.randomUUID().toString().take(8)}",
                                    binId = targetBin
                                )
                            }
                            if (pasted.isNotEmpty()) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Pasted ${pasted.size} Media Pool clip(s)") { proj ->
                                    proj.copy(mediaPool = proj.mediaPool + pasted)
                                }
                                controller.updateUi { it.copy(selectedMediaPoolItemIds = pasted.map { c -> c.id }.toSet()) }
                            }
                        }
                    )
                )
            )
        }
    }

    renameBinTarget?.let { binTarget ->
        AlertDialog(
            onDismissRequest = { renameBinTarget = null },
            containerColor = ResolveColors.ElevatedCardBg,
            titleContentColor = ResolveColors.TextPrimary,
            textContentColor = ResolveColors.TextSecondary,
            title = { Text("Rename Bin", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                ResolveTextField(
                    value = renameBinDraft,
                    onValueChange = { renameBinDraft = it },
                    placeholder = "Bin name",
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                ResolvePillButton(
                    text = "Rename",
                    isPrimaryAccent = true,
                    onClick = {
                        val trimmed = renameBinDraft.trim()
                        if (trimmed.isNotEmpty()) {
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Renamed Bin to '$trimmed'") { proj ->
                                proj.copy(bins = proj.bins.map { if (it.id == binTarget.id) it.copy(name = trimmed) else it })
                            }
                        }
                        renameBinTarget = null
                    }
                )
            },
            dismissButton = {
                ResolvePillButton(text = "Cancel", onClick = { renameBinTarget = null })
            }
        )
    }
}

/**
 * Right-click context menu for Cut Page Media Pool cards (Smart Insert, Append, Ripple Overwrite,
 * Place on Top, New Timeline from Clips, Multicam Sync, Clip Attributes, Flags & Clip Color).
 *
 * 【日本語】カットページのメディアプールクリップ用右クリックコンテキストメニュー。
 */
@Composable
internal fun CutMediaPoolItemContextMenu(
    expanded: Boolean,
    cursorOffsetPx: Offset = Offset.Zero,
    onDismiss: () -> Unit,
    item: MediaPoolItem,
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    if (!expanded) return
    val context = LocalContext.current
    val targetIds = remember(item.id, state.selectedMediaPoolItemIds) {
        if (item.id in state.selectedMediaPoolItemIds && state.selectedMediaPoolItemIds.isNotEmpty()) {
            state.selectedMediaPoolItemIds
        } else {
            setOf(item.id)
        }
    }
    val nestedContainerItem = remember(item, targetIds, state.activeProject.mediaPool) {
        if (item.type == MediaItemType.COMPOUND_CLIP || item.type == MediaItemType.MULTICAM_CLIP) {
            item
        } else {
            state.activeProject.mediaPool.firstOrNull {
                it.id in targetIds && (it.type == MediaItemType.COMPOUND_CLIP || it.type == MediaItemType.MULTICAM_CLIP)
            }
        }
    }
    val canEditIntoTimeline = item.type != MediaItemType.PHOTO_ALBUM
    val hasProxy = !item.proxyFilePath.isNullOrBlank() || item.proxyStatus == "Ready" || item.proxyStatus == "Linked"

    fun executeClipEditAction(action: EditActionType, label: String) {
        val project = state.activeProject
        val ensuredTl = project.activeTimeline ?: controller.ensureActiveTimelineForEdit(item)
        val rawFps = if (ensuredTl.useCustomSettings) ensuredTl.customFps else project.settings.timelineFrameRate
        val effectiveFps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val sourcePlayhead = if (state.sourceViewerMediaId == item.id) state.sourceViewerFrame else (item.markInFrame ?: 0L)
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "$label: ${item.name}") { proj ->
            val withMedia = if (proj.mediaPool.none { it.id == item.id } && state.powerBinItems.any { it.id == item.id }) {
                proj.copy(mediaPool = proj.mediaPool + item.copy(binId = "master"))
            } else proj
            val curTl = withMedia.activeTimeline ?: withMedia.timelines.firstOrNull { it.id == ensuredTl.id } ?: return@mutateProject withMedia
            val updatedTl = TimelineEditEngine.executeEdit(
                timeline = curTl,
                mediaItem = item,
                sourcePlayheadFrame = sourcePlayhead,
                action = action,
                targetVideoTrack = 1,
                targetAudioTrack = 1,
                projectFps = effectiveFps,
                mediaPool = withMedia.mediaPool
            )
            withMedia.copy(timelines = withMedia.timelines.map { if (it.id == curTl.id) updatedTl else it })
        }
    }

    val colorSubmenu = buildList {
        ResolveStandardClipColors.forEach { (colorName, swatch) ->
            add(
                ResolveContextMenuEntry(
                    label = colorName,
                    swatchColor = swatch,
                    isChecked = item.clipColor.equals(colorName, ignoreCase = true),
                    onClick = {
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Clip Color: $colorName") { proj ->
                            proj.copy(
                                mediaPool = proj.mediaPool.map { mp ->
                                    if (mp.id in targetIds) mp.copy(clipColor = colorName) else mp
                                }
                            )
                        }
                    }
                )
            )
        }
        add(
            ResolveContextMenuEntry(
                label = "Clear Clip Color",
                enabled = item.clipColor.isNotBlank(),
                onClick = {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Clip Color") { proj ->
                        proj.copy(
                            mediaPool = proj.mediaPool.map { mp ->
                                if (mp.id in targetIds) mp.copy(clipColor = "") else mp
                            }
                        )
                    }
                }
            )
        )
    }

    val entries = buildList {
        add(
            ResolveContextMenuEntry(
                label = "Smart Insert",
                shortcut = "F9",
                enabled = canEditIntoTimeline,
                onClick = { executeClipEditAction(EditActionType.SMART_INSERT, "Smart Insert") }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Append to End",
                shortcut = "Shift+F12",
                enabled = canEditIntoTimeline,
                onClick = { executeClipEditAction(EditActionType.APPEND_AT_END_SHIFT_F12, "Append to End") }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Place on Top",
                shortcut = "F12",
                enabled = canEditIntoTimeline,
                onClick = { executeClipEditAction(EditActionType.PLACE_ON_TOP_F12, "Place on Top") }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Ripple Overwrite",
                shortcut = "Shift+F10",
                enabled = canEditIntoTimeline,
                isDividerAfter = true,
                onClick = { executeClipEditAction(EditActionType.RIPPLE_OVERWRITE_SHIFT_F10, "Ripple Overwrite") }
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Create New Timeline Using Selected Clips...",
                onClick = {
                    controller.updateUi {
                        it.copy(
                            selectedMediaPoolItemIds = targetIds,
                            newTimelineUseSelectedClips = true,
                            showNewTimelineDialog = true
                        )
                    }
                }
            )
        )
        val isPowerContext = SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) ||
            state.activeProject.bins.any { it.id == state.selectedBinId && it.isPowerBin }
        if (!isPowerContext && item.type != MediaItemType.TIMELINE && item.type != MediaItemType.PHOTO_ALBUM) {
            add(
                ResolveContextMenuEntry(
                    label = "Create New Multicam Clip…",
                    onClick = {
                        controller.updateUi {
                            it.copy(
                                selectedMediaPoolItemIds = targetIds,
                                showNewMulticamDialog = true
                            )
                        }
                    }
                )
            )
        }
        if (nestedContainerItem != null) {
            add(
                ResolveContextMenuEntry(
                    label = "Open in Timeline",
                    onClick = {
                        controller.updateUi {
                            it.copy(
                                selectedMediaPoolItemIds = targetIds,
                                cutViewerMode = "Timeline"
                            )
                        }
                        ResolveEditorialActions.openNestedContainerInTimeline(
                            state.copy(selectedMediaPoolItemIds = targetIds),
                            controller,
                            nestedContainerItem.id
                        )
                    }
                )
            )
        }
        add(
            ResolveContextMenuEntry(
                label = "Open in Source Clip Viewer",
                isDividerAfter = true,
                onClick = {
                    controller.updateUi {
                        it.copy(
                            selectedMediaPoolItemIds = targetIds,
                            sourceViewerMediaId = item.id,
                            sourceViewerFrame = item.markInFrame ?: item.posterFrame ?: 0L,
                            cutViewerMode = "Source Clip"
                        )
                    }
                }
            )
        )
        if (item.type != MediaItemType.TIMELINE && item.type != MediaItemType.PHOTO_ALBUM) {
            add(
                ResolveContextMenuEntry(
                    label = "Auto Sync Audio (By Waveform)",
                    onClick = {
                        controller.updateUi { it.copy(selectedMediaPoolItemIds = targetIds) }
                        ResolveEditorialActions.autoSyncSelectedMediaAudio(
                            state = state.copy(selectedMediaPoolItemIds = targetIds),
                            controller = controller,
                            byWaveform = true,
                            appendTracks = false,
                            context = context
                        )
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Auto Sync Audio (By Timecode)",
                    isDividerAfter = true,
                    onClick = {
                        controller.updateUi { it.copy(selectedMediaPoolItemIds = targetIds) }
                        ResolveEditorialActions.autoSyncSelectedMediaAudio(
                            state = state.copy(selectedMediaPoolItemIds = targetIds),
                            controller = controller,
                            byWaveform = false,
                            appendTracks = false,
                            context = context
                        )
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Generate Proxy Media",
                    onClick = { controller.generateProxyMediaForClips(targetIds) }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Link Proxy Media...",
                    onClick = { controller.requestLinkProxyMedia(item.id) }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Unlink Proxy Media",
                    enabled = hasProxy,
                    isDividerAfter = true,
                    onClick = { controller.unlinkProxyMedia(targetIds) }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Scene Cut Detection...",
                    onClick = {
                        controller.updateUi {
                            it.copy(
                                showSceneCutDetectorModal = true,
                                sceneCutTargetMediaId = item.id
                            )
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Clip Attributes...",
                    onClick = {
                        controller.updateUi {
                            it.copy(
                                showClipAttributesDialog = true,
                                clipAttributesTargetIds = targetIds
                            )
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Set Poster Frame",
                    shortcut = "Ctrl+P",
                    onClick = {
                        val targetPoster = state.sourceViewerFrame
                            .takeIf { state.sourceViewerMediaId == item.id }
                            ?: (item.markInFrame ?: 0L)
                        val clamped = targetPoster.coerceIn(0L, (item.durationFrames - 1L).coerceAtLeast(0L))
                        if (state.powerBinItems.any { it.id == item.id } && state.activeProject.mediaPool.none { it.id == item.id }) {
                            controller.updateUi { st ->
                                st.copy(
                                    powerBinItems = st.powerBinItems.map { if (it.id == item.id) it.copy(posterFrame = clamped) else it },
                                    statusBannerMessage = "Set Poster Frame on '${item.name}' at ${clamped}f"
                                )
                            }
                        } else {
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Poster Frame on '${item.name}' at ${clamped}f") { proj ->
                                proj.copy(mediaPool = proj.mediaPool.map { if (it.id == item.id) it.copy(posterFrame = clamped) else it })
                            }
                        }
                    }
                )
            )
            if (item.posterFrame != null) {
                add(
                    ResolveContextMenuEntry(
                        label = "Clear Poster Frame",
                        onClick = {
                            if (state.powerBinItems.any { it.id == item.id } && state.activeProject.mediaPool.none { it.id == item.id }) {
                                controller.updateUi { st ->
                                    st.copy(
                                        powerBinItems = st.powerBinItems.map { if (it.id == item.id) it.copy(posterFrame = null) else it },
                                        statusBannerMessage = "Cleared Poster Frame on '${item.name}'"
                                    )
                                }
                            } else {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Poster Frame on '${item.name}'") { proj ->
                                    proj.copy(mediaPool = proj.mediaPool.map { if (it.id == item.id) it.copy(posterFrame = null) else it })
                                }
                            }
                        }
                    )
                )
            }
        }
        add(
            ResolveContextMenuEntry(
                label = "Clip Color",
                children = colorSubmenu,
                isDividerAfter = true
            )
        )
        add(
            ResolveContextMenuEntry(
                label = "Remove Selected Clips",
                shortcut = "Backspace",
                onClick = {
                    val removeFromPowerBin = SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) ||
                        state.activeProject.bins.any { it.id == state.selectedBinId && it.isPowerBin }
                    if (removeFromPowerBin) {
                        controller.updateUi { st ->
                            st.copy(
                                powerBinItems = st.powerBinItems.filterNot { it.id in targetIds },
                                selectedMediaPoolItemIds = st.selectedMediaPoolItemIds - targetIds,
                                statusBannerMessage = "Removed ${targetIds.size} clip(s) from Power Bins"
                            )
                        }
                    } else {
                        var removedTlClipIds: Set<String> = emptySet()
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Removed ${targetIds.size} clip(s) from Media Pool") { proj ->
                            val (updatedProj, purgedIds) = TimelineEditEngine.purgeMediaPoolItemsFromProject(proj, targetIds)
                            removedTlClipIds = purgedIds
                            updatedProj
                        }
                        controller.updateUi { st ->
                            val clearEp = st.selectedEditPoint?.let {
                                it.outgoingClipId in removedTlClipIds || it.incomingClipId in removedTlClipIds
                            } ?: false
                            st.copy(
                                selectedMediaPoolItemIds = st.selectedMediaPoolItemIds - targetIds,
                                selectedTimelineClipIds = st.selectedTimelineClipIds - removedTlClipIds,
                                selectedEditPoint = if (clearEp) null else st.selectedEditPoint,
                                sourceViewerMediaId = if (st.sourceViewerMediaId in targetIds) null else st.sourceViewerMediaId
                            )
                        }
                    }
                }
            )
        )
    }

    ResolveCursorContextMenu(
        expanded = expanded,
        cursorOffsetPx = cursorOffsetPx,
        onDismissRequest = onDismiss,
        items = entries
    )
}

/**
 * Compact hover-scrubbable Media Pool card for the Cut Page with duration badge, audio/proxy icons, and In/Out bar.
 *
 * 【日本語】ホバースクラブ・尺バッジ・イン／アウト範囲バーを備えたカットページ用メディアクリップカード。
 */
@Composable
internal fun CutMediaClipCard(
    item: MediaPoolItem,
    isSelected: Boolean,
    isUsedInTimeline: Boolean,
    proxiesDisabledGlobally: Boolean,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onCommitDrop: (ResolveDragPayload, Offset) -> Unit,
    onHoverScrubFrame: (Long) -> Unit,
    onSelectLabel: () -> Unit,
    onDoubleClickOpenSource: () -> Unit
) {
    var hoverNormX by remember { mutableFloatStateOf(0.25f) }
    var isHoveringThumb by remember { mutableStateOf(false) }
    var cardMenuOpen by remember { mutableStateOf(false) }
    var cardMenuOffset by remember { mutableStateOf(Offset.Zero) }
    val currentItem by rememberUpdatedState(item)
    val currentHoverScrub by rememberUpdatedState(onHoverScrubFrame)
    val currentSelectLabel by rememberUpdatedState(onSelectLabel)
    val currentDoubleOpen by rememberUpdatedState(onDoubleClickOpenSource)

    val scrubFrame = remember(hoverNormX, item.durationFrames) {
        val safeNorm = hoverNormX.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        (safeNorm * (item.durationFrames - 1L).coerceAtLeast(0L)).roundToLong()
    }

    val thumbBitmap = RealMediaDecoder.rememberMediaThumbnailBitmap(
        item = item,
        frameIndex = if (isHoveringThumb) scrubFrame else (item.posterFrame ?: item.markInFrame ?: 0L),
        width = 128,
        height = 72,
        mediaPool = state.activeProject.mediaPool
    )
    val clipSwatch = resolveClipColorOrNull(item.clipColor)

    Box {
    Column(
        modifier = Modifier
            .width(116.dp)
            .desktopContextMenu { off ->
                if (item.id !in state.selectedMediaPoolItemIds) {
                    controller.updateUi { it.copy(selectedMediaPoolItemIds = setOf(item.id)) }
                }
                cardMenuOffset = off
                cardMenuOpen = true
            }
            .cutPayloadDragSource(
                payload = ResolveDragPayload.MediaPoolClip(item.id),
                controller = controller,
                onCommitDrop = onCommitDrop
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(66.dp)
                .clip(RoundedCornerShape(4.dp))
                .border(
                    width = if (isSelected) 1.5.dp else 0.5.dp,
                    color = if (isSelected) ResolveColors.CoralRed else (clipSwatch ?: ResolveColors.SubtleBorder),
                    shape = RoundedCornerShape(4.dp)
                )
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pos = ev.changes.firstOrNull()?.position ?: continue
                            when (ev.type) {
                                PointerEventType.Enter, PointerEventType.Move -> {
                                    isHoveringThumb = true
                                    if (size.width > 0 && pos.x.isFinite()) {
                                        val frac = (pos.x / size.width).coerceIn(0f, 1f)
                                        hoverNormX = frac
                                        val f = (frac * (currentItem.durationFrames - 1L).coerceAtLeast(0L)).roundToLong()
                                        currentHoverScrub(f)
                                    }
                                }
                                PointerEventType.Exit -> {
                                    isHoveringThumb = false
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { currentSelectLabel() },
                        onDoubleTap = { currentDoubleOpen() }
                    )
                }
        ) {
            Image(
                bitmap = thumbBitmap,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.fillMaxSize()
            )

            if (clipSwatch != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(clipSwatch)
                        .border(0.5.dp, Color(0xAA000000), CircleShape)
                )
            }

            ResolveProxyBadgePill(
                hasProxy = !item.proxyFilePath.isNullOrBlank() || item.proxyStatus == "Ready" || item.proxyStatus == "Linked",
                proxyStatus = item.proxyStatus,
                proxiesDisabledGlobally = proxiesDisabledGlobally,
                hasOptimized = !item.optimizedMediaFilePath.isNullOrBlank(),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
            )

            val badgeText = when (item.type) {
                MediaItemType.TIMELINE -> "TL"
                MediaItemType.COMPOUND_CLIP -> "CMP"
                MediaItemType.MULTICAM_CLIP -> "MC"
                MediaItemType.SUBCLIP -> "SUB"
                MediaItemType.PHOTO_ALBUM -> "ALB"
                MediaItemType.RAW_PHOTO -> "RAW"
                MediaItemType.OGRAF -> "OGF"
                MediaItemType.LOTTIE -> "LOT"
                MediaItemType.VIDEO -> "♪"
                else -> null
            }
            if (badgeText != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(3.dp)
                        .background(Color(0xB0000000), RoundedCornerShape(2.dp))
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                ) {
                    Text(badgeText, fontSize = 8.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }

            if (isUsedInTimeline) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(ResolveColors.CoralRed)
                )
            }

            if (isHoveringThumb) {
                val safeHover = hoverNormX.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(1.5.dp)
                        .offset(x = (114.dp * safeHover))
                        .background(Color.White)
                )
            }
        }

        Spacer(Modifier.height(3.dp))

        Text(
            text = item.name,
            fontSize = 10.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(2.dp))
                .background(if (isSelected) ResolveColors.ElevatedCardBg else Color.Transparent)
                .clickable(onClick = onSelectLabel)
                .padding(horizontal = 3.dp, vertical = 2.dp)
        )
    }
    CutMediaPoolItemContextMenu(
        expanded = cardMenuOpen,
        cursorOffsetPx = cardMenuOffset,
        onDismiss = { cardMenuOpen = false },
        item = item,
        state = state,
        controller = controller
    )
    }
}

/**
 * Multi-camera Sync Bin drawer displaying synchronized horizontal angle lanes (`Angles 1..9`) aligned
 * against the active `V1` clip around a center sync playhead, with `Timecode`/`Audio`/`In`/`Out` sync modes.
 *
 * 【日本語】`V1` クリップ基準で同期されたカメラアングル `1..9` のタイムライン帯を表示し、同期モード切替や `V2` カットアウェイ配置を行うシンクビンドロワー。
 */
@Composable
internal fun CutSyncBinDrawer(
    state: ResolveWorkspaceState,
    syncAngles: List<SyncAngleEntry>,
    syncMethod: String,
    onSelectSyncMethod: (String) -> Unit,
    activeAngleIndex: Int,
    liveOverwrite: Boolean,
    onToggleLiveOverwrite: () -> Unit,
    onSelectAngle: (SyncAngleEntry) -> Unit
) {
    val project = state.activeProject
    val playhead = project.activeTimeline?.playheadFrame ?: 0L

    val syncSpanFrames = remember(syncAngles, playhead) {
        val rawMin = syncAngles.minOfOrNull { it.syncOffsetFrames } ?: 0L
        val rawMax = syncAngles.maxOfOrNull { it.syncOffsetFrames + it.item.durationFrames.coerceAtLeast(1L) } ?: 240L
        val minStart = minOf(0L, playhead, rawMin)
        val maxEnd = maxOf(playhead + 1L, rawMax)
        (maxEnd - minStart).coerceAtLeast(120L) to minStart
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text("Sync Bin", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ResolveColors.TextPrimary)
            listOf("Timecode", "Audio", "In", "Out").forEach { mode ->
                val active = syncMethod == mode
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (active) ResolveColors.ElevatedCardBg else Color.Transparent)
                        .border(0.5.dp, if (active) ResolveColors.CoralRed else Color.Transparent, RoundedCornerShape(3.dp))
                        .clickable { onSelectSyncMethod(mode) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = mode,
                        fontSize = 9.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) ResolveColors.TextPrimary else ResolveColors.TextMuted
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (liveOverwrite) ResolveColors.CoralRed else ResolveColors.InputFieldBg)
                    .border(0.5.dp, if (liveOverwrite) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    .clickable(onClick = onToggleLiveOverwrite)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (liveOverwrite) Color.White else ResolveColors.TextMuted)
                    )
                    Text(
                        text = "Live Overwrite",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val (totalSpan, minStart) = syncSpanFrames
            syncAngles.forEach { entry ->
                val clip = entry.item
                val idx = entry.angleIndex
                val isSelectedAngle = idx == activeAngleIndex
                val inSync = entry.isInSyncRange
                val relStartFrac = ((entry.syncOffsetFrames - minStart).toFloat() / totalSpan.toFloat()).coerceIn(0f, 0.85f)
                val relWidthFrac = (clip.durationFrames.coerceAtLeast(1L).toFloat() / totalSpan.toFloat()).coerceIn(0.15f, (1f - relStartFrac).coerceAtLeast(0.15f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(ResolveColors.SubToolbarBg, RoundedCornerShape(4.dp))
                        .border(
                            width = if (isSelectedAngle) 1.dp else 0.5.dp,
                            color = if (isSelectedAngle) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                            shape = RoundedCornerShape(4.dp)
                        )
                        .clickable { onSelectAngle(entry) }
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Camera Angle Number Trigger [1..9]
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                when {
                                    isSelectedAngle && inSync -> ResolveColors.CoralRed
                                    isSelectedAngle -> ResolveColors.CoralRedDim
                                    else -> ResolveColors.InputFieldBg
                                }
                            )
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${idx + 1}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = if (inSync) Color.White else ResolveColors.TextMuted
                        )
                    }

                    // Synchronized Filmstrip Lane positioned by real Sync Offset
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFF141519))
                    ) {
                        val fullW = maxWidth
                        val barOffset = fullW * relStartFrac
                        val barWidth = (fullW * relWidthFrac).coerceAtLeast(56.dp)
                        Box(
                            modifier = Modifier
                                .offset(x = barOffset)
                                .width(barWidth)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(ResolveColors.VideoClipFill)
                        ) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                repeat(4) { tile ->
                                    val stepFrames = (clip.durationFrames / 4L).coerceAtLeast(1L)
                                    val bmp = RealMediaDecoder.rememberMediaThumbnailBitmap(
                                        item = clip,
                                        frameIndex = (tile * stepFrames).coerceIn(0L, (clip.durationFrames - 1L).coerceAtLeast(0L)),
                                        width = 80,
                                        height = 45,
                                        mediaPool = project.mediaPool
                                    )
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    )
                                }
                            }
                            if (!inSync) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color(0x8A0B0C10))
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .height(13.dp)
                                    .background(if (inSync) Color(0xCC223E58) else Color(0xCC1E222B))
                                    .padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Camera ${idx + 1} • ${clip.name}",
                                    fontSize = 8.sp,
                                    color = if (inSync) Color.White else ResolveColors.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (inSync) entry.syncBadge else "Out of Sync",
                                    fontSize = 7.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (inSync) Color(0xFF93C5FD) else ResolveColors.TextMuted,
                                    maxLines = 1
                                )
                            }
                        }

                        // Global Sync Playhead across all synchronized angles
                        val normP = ((playhead - minStart).toFloat() / totalSpan.toFloat()).coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(2.dp)
                                .offset(x = fullW * normP)
                                .background(ResolveColors.CoralRed)
                        )
                    }
                }
            }
        }
    }
}
