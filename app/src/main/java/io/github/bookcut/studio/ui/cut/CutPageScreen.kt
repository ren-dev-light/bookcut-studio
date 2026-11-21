/**
 * BookCut Studio — Cut Page Root Screen & Fast-Turnaround Assembly Orchestrator (`CutPageScreen.kt`).
 *
 * Coordinates BookCut Studio's high-speed dual-timeline Cut Page:
 * - Builds the virtual concatenated **Source Tape** reel across active bin clips for rapid review.
 * - Computes multi-camera **Sync Bin** angle alignment (`Timecode`, `Audio`, `In`, `Out`) against the
 *   primary `V1` clip under the playhead and drives batched single-undo **Live Overwrite** onto `V2`
 *   (keeping `V1` picture and `A1` master audio 100% intact).
 * - Tracks the **Smart Indicator** (`▽`) at the nearest `V1` edit point for zero-hunting Smart Inserts,
 *   Transition applications, and `Close Up` / `Ripple Overwrite` / `Place on Top` / `Source Overwrite` cuts.
 * - Routes drag-and-drop commits across the Combined Viewer, Upper Overview Timeline, and Lower Fixed-Zoom
 *   Detail Timeline alongside the optional right-hand Editorial Inspector / Compact Audio Mixer dock.
 *
 * 【日本語概要】
 * BookCut Studio — カットページ・ルート画面＆高速デュアルタイムライン編集オーケストレーター (`CutPageScreen.kt`)。
 * スピード重視のカット編集ワークフロー全体を統括します：
 * - ビン内クリップを仮想連結した**ソーステープ (Source Tape)** の構築と高速スクラブ確認。
 * - `V1` 主映像に対する**シンクビン (Sync Bin)** マルチカメラ同期計算（タイムコード／音声／イン点／アウト点）と、
 *   `V1` 映像および `A1` マスター音声を一切損なわず `V2` へフレーム同期配置する単一Undoバッチ型**ライブオーバーライト**。
 * - 最寄りの `V1` 編集点を自動捕捉する**スマートインジケータ (`▽`)** と6種のスマート編集コマンド、ドラッグ＆ドロップ先判定、
 *   および上部全体タイムライン＋下部固定ズーム詳細タイムラインのデュアル構成を制御します。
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
import io.github.bookcut.studio.ui.media.evaluateSmartBinDefinition
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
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
 * Page 3 — BookCut Studio Cut Page.
 *
 * Implements fast-turnaround dual-timeline Cut Page workflows:
 * - Left 6-mode Radio Asset Drawer (`Media Pool`, `Sync Bin`, `Transitions`, `Titles`, `Effects`, `Keyframes`).
 * - Single Combined Viewer (`Source Clip` / `Source Tape` virtual concatenated bin reel with breadcrumbs / `Timeline` + 2x2 / 3x3 `Sync Bin` multiview).
 * - All 9 Viewer Tools (`Transform`, `Crop`, `Dynamic Zoom`, `Composite`, `Audio`, `Speed`, `Stabilize`, `Studio FX`, `Color`),
 *   permanently visible `Cut` / `Dissolve` / `Smooth Cut` transition quick buttons, and `Fast Review` (`state.cutFastReviewActive`).
 * - Dual Timeline: Interactive Edge-to-Edge Upper Overview Timeline (with Viewport indicator & clip move/reorder drag) +
 *   Fixed-Zoom Center-Anchored Playhead Lower Timeline with dynamic `V1..Vn` video tracks, `A1..An` green/teal waveform lanes,
 *   and time-varied filmstrip slice thumbnails (`clip.sourceStartFrame + sliceOffset`).
 *
 * 【日本語】
 * ページ3 — BookCut Studio カットページ。
 * - 左側6モードアセットドロワー（メディアプール・シンクビン・トランジション・タイトル・エフェクト・キーフレーム）。
 * - 単一コンバインドビューア（ソースクリップ／ソーステープ／タイムライン／2x2・3x3シンクビンマルチビュー）と9種のクイックツール、ファストレビュー再生。
 * - デュアルタイムライン：全体俯瞰の上部オーバービュータイムライン（ビューポート枠＆クリップ並べ替え対応）と、
 *   中央固定プレイヘッド・固定ズームの下部ディテールタイムライン（`Vn..V1` 時系列フィルムストリップ＋`A1..An` 音声波形）。
 */
@Composable
fun CutPageScreen(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val rawFps = if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate
    val fps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val playheadFrame = timeline?.playheadFrame ?: 0L
    val context = LocalContext.current

    LaunchedEffect(project.mediaPool.size) {
        RealAudioDecoder.preloadMediaPoolAudioAsync(context, project.mediaPool)
        RealMediaDecoder.registerMediaPoolItems(project.mediaPool)
    }

    val allCutTitleTemplates = remember(state.installedTemplatePackages) {
        val activePackages = state.installedTemplatePackages
            .ifEmpty { OgrafAndLottieEngine.builtInStarterPackages() }
            .filter { !it.archived }
        val ografTitles = activePackages.flatMap { pkg ->
            val badge = if (pkg.sourceFormat.equals("Workshop", ignoreCase = true)) "Workshop" else "OGraf"
            pkg.templates
                .filter { m ->
                    val cat = m.category.lowercase(Locale.US)
                    !cat.contains("generator") && !cat.contains("transition") && !cat.contains("effect") && !cat.contains("fx")
                }
                .map { manifest ->
                    val previewText = manifest.properties.firstOrNull { it.type == "string" }?.defaultValue?.ifBlank { manifest.name }
                        ?: manifest.name
                    CutTitleTemplate(
                        id = "OGraf:${manifest.id}",
                        name = manifest.name,
                        generatorType = "OGraf:${manifest.id}",
                        defaultText = previewText,
                        category = manifest.category,
                        ografManifest = manifest,
                        badge = badge
                    )
                }
        }
        CUT_TITLE_TEMPLATES + ografTitles
    }

    val allCutEffectEntries = remember(state.installedTemplatePackages) {
        val activePackages = state.installedTemplatePackages
            .ifEmpty { OgrafAndLottieEngine.builtInStarterPackages() }
            .filter { !it.archived }
        val ografEffects = activePackages.flatMap { pkg ->
            val badge = if (pkg.sourceFormat.equals("Workshop", ignoreCase = true)) "Workshop" else "OGraf"
            pkg.templates.mapNotNull { manifest ->
                val cat = manifest.category.lowercase(Locale.US)
                when {
                    cat.contains("generator") -> CutEffectEntry(
                        id = "OGraf:${manifest.id}",
                        displayName = manifest.name,
                        category = "Generators",
                        isGeneratorClip = true,
                        ografManifest = manifest,
                        badge = badge
                    )
                    cat.contains("effect") || cat.contains("fx") -> CutEffectEntry(
                        id = manifest.id,
                        displayName = manifest.name,
                        category = "OGraf FX",
                        isGeneratorClip = false,
                        ografManifest = manifest,
                        badge = badge
                    )
                    else -> null
                }
            }
        }
        CUT_EFFECT_ENTRIES + ografEffects
    }

    var selectedTitleTemplate by remember { mutableStateOf<CutTitleTemplate?>(null) }
    var selectedTransitionType by remember { mutableStateOf("Cross Dissolve") }
    var selectedEffectEntry by remember { mutableStateOf(CUT_EFFECT_ENTRIES.first()) }
    var activeSyncAngleIndex by remember { mutableIntStateOf(state.activeCutSyncBinAngleIndex.coerceAtLeast(0)) }
    var lastObservedWorkspaceAngleIdx by remember { mutableIntStateOf(state.activeCutSyncBinAngleIndex) }
    val liveGestureOpenRef = remember { booleanArrayOf(false) }
    var liveOverwriteEnabled by remember { mutableStateOf(true) }
    var syncMethod by remember { mutableStateOf("Timecode") } // Timecode, Audio, In, Out
    var syncMultiviewForce3x3 by remember { mutableStateOf(false) }
    var activeLiveOverwriteClipId by remember { mutableStateOf<String?>(null) }
    var boringDetectorEnabled by remember { mutableStateOf(false) }
    var showViewerToolsStrip by remember { mutableStateOf(false) }
    var activeViewerTool by remember { mutableStateOf("Transform") }
    var tcDisplayMode by remember { mutableStateOf("TCG") }
    var cutInspectorTab by remember { mutableStateOf("Video") }
    var timelineDropZoneInRoot by remember { mutableStateOf<Rect?>(null) }
    var upperTimelineCanvasInRoot by remember { mutableStateOf<Rect?>(null) }
    var lowerTimelineCanvasInRoot by remember { mutableStateOf<Rect?>(null) }
    var lowerTimelineLanesSnapshot by remember { mutableStateOf<List<CutTimelineLaneSpec>>(emptyList()) }
    var lowerTimelinePxPerFrame by remember { mutableFloatStateOf(12f) }
    var lowerVisibleHalfFrames by remember { mutableLongStateOf(96L) }

    val sourceTapeFrame = state.cutSourceTapeFrame
    val fastReviewActive = state.cutFastReviewActive

    DisposableEffect(Unit) {
        onDispose {
            if (liveGestureOpenRef[0]) {
                liveGestureOpenRef[0] = false
                controller.endContinuousProjectGesture("Sync Bin Live Overwrite")
            }
        }
    }

    // Live Overwrite continuous extension during playback when an angle cutaway is active on V2:
    // Batches all frame ticks into a single Undo entry ("Sync Bin Live Overwrite")! — 再生中のライブ上書きフレーム更新を単一のUndo履歴へ集約
    LaunchedEffect(state.isPlaying, playheadFrame, activeLiveOverwriteClipId, liveOverwriteEnabled) {
        if (!state.isPlaying || !liveOverwriteEnabled) {
            if (!state.isPlaying) activeLiveOverwriteClipId = null
            if (liveGestureOpenRef[0]) {
                liveGestureOpenRef[0] = false
                controller.endContinuousProjectGesture("Sync Bin Live Overwrite")
            }
            return@LaunchedEffect
        }
        val liveClipId = activeLiveOverwriteClipId ?: return@LaunchedEffect
        val tl = timeline ?: return@LaunchedEffect
        val liveClip = tl.clips.firstOrNull { it.id == liveClipId } ?: run {
            activeLiveOverwriteClipId = null
            if (liveGestureOpenRef[0]) {
                liveGestureOpenRef[0] = false
                controller.endContinuousProjectGesture("Sync Bin Live Overwrite")
            }
            return@LaunchedEffect
        }
        if (!liveGestureOpenRef[0]) {
            controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
            liveGestureOpenRef[0] = true
        }
        val maxAvailDur = (liveClip.sourceMaxFrames - liveClip.sourceStartFrame).coerceAtLeast(1L)
        val rawDesiredDur = (playheadFrame - liveClip.recordStartFrame).coerceAtLeast(1L)
        val clampedDur = rawDesiredDur.coerceAtMost(maxAvailDur)
        if (clampedDur > liveClip.durationFrames) {
            controller.mutateProjectLive(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                val curTl = proj.activeTimeline ?: return@mutateProjectLive proj
                val updatedClips = curTl.clips.map { c ->
                    if (c.id == liveClipId) {
                        c.copy(durationFrames = clampedDur)
                    } else c
                }
                proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) curTl.copy(clips = updatedClips) else it })
            }
        }
        if (rawDesiredDur >= maxAvailDur) {
            // Stop extending once this camera angle's media ends so it never loops or overruns!
            activeLiveOverwriteClipId = null
        }
    }

    // Compute synchronized Sync Bin angles (Timecode / Audio Waveform / In / Out) — タイムコード・波形・イン／アウト点に基づくシンクビン各アングル同期オフセット算出
    // Strictly excludes STILL_IMAGE and RAW_PHOTO, and unpacks MULTICAM_CLIP angles from project.mediaPool!
    val waveformOffsets = remember { mutableStateMapOf<String, Long>() }
    val rawSyncCandidates: List<RawSyncCandidate> = remember(project.mediaPool, project.bins, project.smartBins, state.powerBinItems, state.selectedBinId) {
        val poolById = project.mediaPool.associateBy { it.id }
        val originalClipsBinIds = project.bins
            .filter { it.name.equals("Original Clips", ignoreCase = true) }
            .map { it.id }
            .toSet()

        fun collectCandidates(scopeItems: List<MediaPoolItem>, skipOriginalClipsBins: Boolean): List<RawSyncCandidate> {
            val seenIds = LinkedHashSet<String>()
            val out = ArrayList<RawSyncCandidate>()
            // 1. Unpack MULTICAM_CLIP containers first (resolving source clips even if moved into "Original Clips" bin)
            for (item in scopeItems) {
                if (item.type == MediaItemType.MULTICAM_CLIP && item.multicamAngles.isNotEmpty()) {
                    for (angle in item.multicamAngles.sortedBy { it.angleIndex }) {
                        val resolved = poolById[angle.mediaItemId]
                        if (resolved != null &&
                            resolved.type != MediaItemType.STILL_IMAGE &&
                            resolved.type != MediaItemType.RAW_PHOTO &&
                            resolved.type != MediaItemType.AUDIO &&
                            seenIds.add(resolved.id)
                        ) {
                            out.add(
                                RawSyncCandidate(
                                    item = resolved,
                                    precomputedMulticamAngle = angle,
                                    parentMulticamId = item.id
                                )
                            )
                        }
                    }
                }
            }
            // 2. Include direct camera clips (VIDEO, VIDEO_ONLY, SUBCLIP — never STILL_IMAGE or RAW_PHOTO!)
            for (item in scopeItems) {
                if (skipOriginalClipsBins && item.binId in originalClipsBinIds && out.isNotEmpty()) continue
                if ((item.type == MediaItemType.VIDEO ||
                        item.type == MediaItemType.VIDEO_ONLY ||
                        item.type == MediaItemType.SUBCLIP) &&
                    seenIds.add(item.id)
                ) {
                    out.add(RawSyncCandidate(item = item))
                }
            }
            return out
        }

        val resolvedSmart = SourceTapeHelper.resolveSmartBin(state.selectedBinId, project.smartBins)
        val scopedItems = when {
            SourceTapeHelper.isVirtualPowerBinId(state.selectedBinId) -> state.powerBinItems
            resolvedSmart != null -> project.mediaPool.filter { evaluateSmartBinDefinition(resolvedSmart, it) }
            else -> project.mediaPool.filter { state.selectedBinId == "master" || it.binId == state.selectedBinId }
        }
        val scopedCandidates = collectCandidates(
            scopeItems = scopedItems,
            skipOriginalClipsBins = state.selectedBinId == "master"
        )
        val fallbackCandidates = if (scopedCandidates.isNotEmpty()) {
            scopedCandidates
        } else {
            collectCandidates(scopeItems = project.mediaPool, skipOriginalClipsBins = true)
                .ifEmpty { collectCandidates(scopeItems = project.mediaPool, skipOriginalClipsBins = false) }
        }
        fallbackCandidates.take(9)
    }

    val v1ClipAtPlayhead = remember(timeline, playheadFrame) {
        timeline?.clips?.firstOrNull {
            it.trackType == TrackType.VIDEO &&
                it.trackIndex == 1 &&
                it.enabled &&
                playheadFrame in it.recordStartFrame until it.recordEndFrame
        }
    }
    val v1MediaAtPlayhead = remember(v1ClipAtPlayhead?.mediaPoolItemId, project.mediaPool) {
        v1ClipAtPlayhead?.mediaPoolItemId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
    }

    // Compute instantaneous Sync Bin anchorMedia & v1SrcFrame under timeline.playheadFrame
    val syncAnchorPair: Pair<MediaPoolItem?, Long> = remember(
        v1ClipAtPlayhead,
        v1MediaAtPlayhead,
        rawSyncCandidates,
        project.mediaPool,
        playheadFrame
    ) {
        if (v1ClipAtPlayhead != null && v1MediaAtPlayhead != null) {
            if (v1MediaAtPlayhead.type == MediaItemType.MULTICAM_CLIP) {
                val mcSrcFrame = v1ClipAtPlayhead.computeSourceFrameAt(playheadFrame)
                val firstAngle = v1MediaAtPlayhead.multicamAngles.sortedBy { it.angleIndex }.firstOrNull()
                val firstAngleMedia = firstAngle?.let { ang -> project.mediaPool.firstOrNull { it.id == ang.mediaItemId } }
                if (firstAngle != null && firstAngleMedia != null) {
                    firstAngleMedia to (mcSrcFrame - firstAngle.timelineStartOffsetFrames + firstAngle.syncOffsetFrames)
                } else {
                    rawSyncCandidates.firstOrNull()?.item to mcSrcFrame
                }
            } else if (v1MediaAtPlayhead.type != MediaItemType.STILL_IMAGE && v1MediaAtPlayhead.type != MediaItemType.RAW_PHOTO) {
                v1MediaAtPlayhead to v1ClipAtPlayhead.computeSourceFrameAt(playheadFrame)
            } else {
                rawSyncCandidates.firstOrNull()?.item to playheadFrame
            }
        } else {
            rawSyncCandidates.firstOrNull()?.item to playheadFrame
        }
    }
    val anchorMedia = syncAnchorPair.first
    val v1SrcFrame = syncAnchorPair.second

    LaunchedEffect(syncMethod, anchorMedia?.id, rawSyncCandidates, project.mediaPool) {
        val ref = anchorMedia ?: return@LaunchedEffect
        if (syncMethod == "Audio" && rawSyncCandidates.isNotEmpty()) {
            waveformOffsets["${ref.id}->${ref.id}"] = 0L
            for (cand in rawSyncCandidates) {
                val key = "${ref.id}->${cand.item.id}"
                if (cand.item.id == ref.id) {
                    waveformOffsets[key] = 0L
                } else if (key !in waveformOffsets) {
                    val off = withContext(Dispatchers.IO) {
                        RealMediaDecoder.computeWaveformSyncOffsetFrames(
                            context = context,
                            videoItem = ref,
                            audioItem = cand.item,
                            fps = fps,
                            mediaPool = project.mediaPool
                        )
                    }
                    waveformOffsets[key] = off
                }
            }
        }
    }

    val syncAngleEntries: List<SyncAngleEntry> = remember(
        rawSyncCandidates,
        syncMethod,
        anchorMedia,
        v1SrcFrame,
        v1ClipAtPlayhead,
        v1MediaAtPlayhead,
        playheadFrame,
        fps,
        waveformOffsets.toMap()
    ) {
        val anchorCand = anchorMedia?.let { am -> rawSyncCandidates.firstOrNull { it.item.id == am.id } }
        val anchorTcFrames = anchorMedia?.let { TimecodeUtils.parseTimecodeToFrames(it.startTc, fps) } ?: 0L
        val v1AbsTc = anchorTcFrames + v1SrcFrame

        rawSyncCandidates.mapIndexed { idx, cand ->
            val camClip = cand.item
            val camDurCap = camClip.durationFrames.coerceAtLeast(1L)
            val (camFrame, badge) = if (
                v1ClipAtPlayhead != null &&
                v1MediaAtPlayhead?.type == MediaItemType.MULTICAM_CLIP &&
                cand.parentMulticamId == v1MediaAtPlayhead.id &&
                cand.precomputedMulticamAngle != null &&
                syncMethod == "Timecode"
            ) {
                val mcFrame = v1ClipAtPlayhead.computeSourceFrameAt(playheadFrame)
                val ang = cand.precomputedMulticamAngle
                val cf = mcFrame - ang.timelineStartOffsetFrames + ang.syncOffsetFrames
                val sign = if (ang.syncOffsetFrames >= 0L) "+" else ""
                cf to "MC ${sign}${ang.syncOffsetFrames}f"
            } else {
                when (syncMethod) {
                    "Timecode" -> {
                        val camStartTc = TimecodeUtils.parseTimecodeToFrames(camClip.startTc, fps)
                        val anchorAng = anchorCand?.precomputedMulticamAngle
                        val candAng = cand.precomputedMulticamAngle
                        if (anchorCand?.parentMulticamId != null &&
                            anchorCand.parentMulticamId == cand.parentMulticamId &&
                            anchorAng != null &&
                            candAng != null &&
                            camStartTc == anchorTcFrames &&
                            (candAng.syncOffsetFrames != 0L || candAng.timelineStartOffsetFrames != 0L ||
                                anchorAng.syncOffsetFrames != 0L || anchorAng.timelineStartOffsetFrames != 0L)
                        ) {
                            val mcFrame = v1SrcFrame + anchorAng.timelineStartOffsetFrames - anchorAng.syncOffsetFrames
                            val cf = mcFrame - candAng.timelineStartOffsetFrames + candAng.syncOffsetFrames
                            val relOff = candAng.syncOffsetFrames - candAng.timelineStartOffsetFrames
                            val sign = if (relOff >= 0L) "+" else ""
                            cf to "MC ${sign}${relOff}f"
                        } else {
                            val cf = v1AbsTc - camStartTc
                            cf to "TC ${camClip.startTc}"
                        }
                    }
                    "Audio" -> {
                        val wfLagFromAnchor = if (anchorMedia == null || camClip.id == anchorMedia.id) {
                            0L
                        } else {
                            waveformOffsets["${anchorMedia.id}->${camClip.id}"] ?: 0L
                        }
                        val cf = v1SrcFrame + wfLagFromAnchor
                        val sign = if (wfLagFromAnchor >= 0L) "+" else ""
                        cf to "WF ${sign}${wfLagFromAnchor}f"
                    }
                    "In" -> {
                        val anchorIn = anchorMedia?.markInFrame ?: 0L
                        val camIn = camClip.markInFrame ?: 0L
                        val cf = v1SrcFrame - (anchorIn - camIn)
                        cf to "IN ${camIn}f"
                    }
                    else -> {
                        val anchorOut = anchorMedia?.let { it.markOutFrame ?: it.durationFrames } ?: 0L
                        val camOut = camClip.markOutFrame ?: camClip.durationFrames
                        val cf = v1SrcFrame - (anchorOut - camOut)
                        cf to "OUT ${camOut}f"
                    }
                }
            }
            val inRange = camFrame in 0L until camDurCap
            val timelineStartOffset = playheadFrame - camFrame
            SyncAngleEntry(
                angleIndex = idx,
                item = camClip,
                syncOffsetFrames = timelineStartOffset,
                currentCamFrame = camFrame,
                isInSyncRange = inRange,
                syncBadge = badge
            )
        }
    }

    // Observe workspace `state.activeCutSyncBinAngleIndex` so hardware keys `1..9` stay 100% synced!
    LaunchedEffect(state.activeCutSyncBinAngleIndex, syncAngleEntries.size) {
        val clamped = if (syncAngleEntries.isEmpty()) 0 else state.activeCutSyncBinAngleIndex.coerceIn(0, syncAngleEntries.lastIndex)
        activeSyncAngleIndex = clamped
        if (state.activeCutSyncBinAngleIndex != lastObservedWorkspaceAngleIdx) {
            lastObservedWorkspaceAngleIdx = state.activeCutSyncBinAngleIndex
            if (state.cutLeftDrawer == "Sync Bin" && state.isPlaying && liveOverwriteEnabled) {
                val entry = syncAngleEntries.getOrNull(clamped)
                if (entry != null && entry.isInSyncRange) {
                    val existingV2AtPh = state.activeProject.activeTimeline?.clips?.firstOrNull {
                        it.trackType == TrackType.VIDEO &&
                            it.trackIndex == 2 &&
                            it.mediaPoolItemId == entry.item.id &&
                            abs(it.recordStartFrame - playheadFrame) <= 1L
                    }
                    if (existingV2AtPh != null) {
                        activeLiveOverwriteClipId = existingV2AtPh.id
                    } else {
                        if (!liveGestureOpenRef[0]) {
                            controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                            liveGestureOpenRef[0] = true
                        }
                        val created = triggerSyncBinLiveOverwriteCut(
                            state = state,
                            controller = controller,
                            angleClip = entry.item,
                            syncOffsetFrames = entry.syncOffsetFrames,
                            liveOverwrite = true,
                            isPlaying = true,
                            useLiveGestureMutation = true,
                            forceOutOfRange = false,
                            fps = fps
                        )
                        if (created != null) {
                            activeLiveOverwriteClipId = created
                        }
                    }
                }
            }
        }
    }

    // Smart Indicator: nearest edit point on V1 to current playhead — スマートインジケータ：現在プレイヘッドに最も近いV1編集点の自動検出
    val smartIndicatorFrame: Long = remember(timeline, playheadFrame) {
        if (timeline == null) return@remember 0L
        val sortedV1 = timeline.clips
            .filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 && it.enabled }
            .sortedBy { it.recordStartFrame }
        val interiorCuts = buildList {
            for (i in 0 until sortedV1.lastIndex) {
                if (abs(sortedV1[i + 1].recordStartFrame - sortedV1[i].recordEndFrame) <= 1L) {
                    add(sortedV1[i].recordEndFrame)
                }
            }
        }
        if (interiorCuts.isNotEmpty()) {
            interiorCuts.minByOrNull { abs(it - playheadFrame) } ?: 0L
        } else {
            val boundaryCuts = buildSet {
                add(0L)
                sortedV1.forEach { c ->
                    add(c.recordStartFrame)
                    add(c.recordEndFrame)
                }
            }
            boundaryCuts.minByOrNull { abs(it - playheadFrame) } ?: 0L
        }
    }

    // Concatenated Source Tape segments for active bin
    val tapeClips: List<MediaPoolItem> = remember(project.mediaPool, project.bins, project.smartBins, state.selectedBinId, state.powerBinItems) {
        SourceTapeHelper.collectSourceTapeClips(
            project = project,
            selectedBinId = state.selectedBinId,
            powerBinItems = state.powerBinItems,
            smartBinFilter = ::evaluateSmartBinDefinition
        )
    }
    val tapeSegments: List<SourceTapeSegment> = remember(tapeClips) {
        SourceTapeHelper.buildSegments(tapeClips)
    }
    val tapeTotalFrames = remember(tapeSegments) {
        tapeSegments.lastOrNull()?.tapeEndFrame?.coerceAtLeast(1L) ?: 1L
    }

    fun seekSourceTape(targetFrame: Long) {
        val clamped = targetFrame.coerceIn(0L, (tapeTotalFrames - 1L).coerceAtLeast(0L))
        val hit = SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, clamped)
        controller.updateUi {
            it.copy(
                cutSourceTapeFrame = clamped,
                sourceViewerMediaId = hit?.segment?.item?.id ?: it.sourceViewerMediaId,
                sourceViewerFrame = hit?.localFrame ?: 0L
            )
        }
    }

    LaunchedEffect(state.cutViewerMode, tapeSegments) {
        if (state.cutViewerMode == "Source Tape" && tapeSegments.isNotEmpty()) {
            val clamped = sourceTapeFrame.coerceIn(0L, (tapeTotalFrames - 1L).coerceAtLeast(0L))
            val hit = SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, clamped)
            if (hit != null && (state.sourceViewerMediaId != hit.segment.item.id || state.sourceViewerFrame != hit.localFrame)) {
                controller.updateUi {
                    it.copy(
                        cutSourceTapeFrame = clamped,
                        sourceViewerMediaId = hit.segment.item.id,
                        sourceViewerFrame = hit.localFrame
                    )
                }
            }
        }
    }

    fun resolveIncomingSourceItem(allowPoolFallback: Boolean = true): MediaPoolItem? {
        val tmpl = selectedTitleTemplate
        if (state.cutLeftDrawer == "Titles" && tmpl != null) {
            val durSec = tmpl.ografManifest?.defaultClipDurationSeconds() ?: 5.0
            return MediaPoolItem(
                id = tmpl.id,
                name = tmpl.name,
                type = MediaItemType.TITLE,
                width = project.settings.timelineResolutionWidth,
                height = project.settings.timelineResolutionHeight,
                fps = fps,
                durationFrames = (fps * durSec).roundToLong().coerceAtLeast(24L),
                ografManifest = tmpl.ografManifest
            )
        }
        if (state.cutLeftDrawer == "Sync Bin") {
            syncAngleEntries.getOrNull(activeSyncAngleIndex)?.item?.let { return it }
            syncAngleEntries.firstOrNull()?.item?.let { return it }
        }
        if (state.cutViewerMode == "Source Tape" && tapeSegments.isNotEmpty()) {
            SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, sourceTapeFrame)?.segment?.item?.let { segItem ->
                return (project.mediaPool + state.powerBinItems).firstOrNull { it.id == segItem.id } ?: segItem
            }
        }
        val explicit = (project.mediaPool + state.powerBinItems).firstOrNull {
            it.id == state.sourceViewerMediaId && it.type != MediaItemType.PHOTO_ALBUM
        } ?: (project.mediaPool + state.powerBinItems).firstOrNull {
            it.id in state.selectedMediaPoolItemIds && it.type != MediaItemType.PHOTO_ALBUM
        }
        if (explicit != null || !allowPoolFallback) return explicit
        return project.mediaPool.firstOrNull {
            it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY ||
                it.type == MediaItemType.SUBCLIP || it.type == MediaItemType.STILL_IMAGE ||
                it.type == MediaItemType.AUDIO || it.type == MediaItemType.OGRAF || it.type == MediaItemType.LOTTIE
        }
    }

    fun executeCutSmartAction(action: EditActionType, label: String) {
        // Sync Bin behavior: Place on Top (F12) & Source Overwrite place a frame-synced
        // V2 video-only cutaway from the selected Sync Bin angle while leaving V1 & A1 master audio untouched!
        if (state.cutLeftDrawer == "Sync Bin" &&
            (action == EditActionType.PLACE_ON_TOP_F12 || action == EditActionType.SOURCE_OVERWRITE)
        ) {
            val activeIdx = if (syncAngleEntries.isEmpty()) 0 else activeSyncAngleIndex.coerceIn(0, syncAngleEntries.lastIndex)
            val entry = syncAngleEntries.getOrNull(activeIdx) ?: return
            if (liveGestureOpenRef[0]) {
                liveGestureOpenRef[0] = false
                controller.endContinuousProjectGesture("Sync Bin Live Overwrite")
            }
            triggerSyncBinLiveOverwriteCut(
                state = state,
                controller = controller,
                angleClip = entry.item,
                syncOffsetFrames = entry.syncOffsetFrames,
                liveOverwrite = false,
                isPlaying = false,
                useLiveGestureMutation = false,
                forceOutOfRange = false,
                fps = fps,
                customBannerPrefix = label
            )
            return
        }

        val v1ClipUnderPlayhead = timeline?.clips
            ?.firstOrNull {
                it.trackType == TrackType.VIDEO && it.trackIndex == 1 && it.enabled &&
                    playheadFrame in it.recordStartFrame until it.recordEndFrame
            }
            ?: timeline?.clips
                ?.filter { it.trackType == TrackType.VIDEO && it.trackIndex == 1 && it.enabled }
                ?.minByOrNull { minOf(abs(playheadFrame - it.recordStartFrame), abs(playheadFrame - it.recordEndFrame)) }

        val srcItem = if (action == EditActionType.CLOSE_UP) {
            resolveIncomingSourceItem(allowPoolFallback = false)
                ?: project.mediaPool.firstOrNull { it.id == v1ClipUnderPlayhead?.mediaPoolItemId }
                ?: v1ClipUnderPlayhead?.let { v1c ->
                    MediaPoolItem(
                        id = v1c.mediaPoolItemId ?: "closeup_${v1c.id}",
                        name = v1c.name,
                        type = MediaItemType.VIDEO_ONLY,
                        width = project.settings.timelineResolutionWidth,
                        height = project.settings.timelineResolutionHeight,
                        fps = fps,
                        durationFrames = v1c.sourceMaxFrames.coerceAtLeast(v1c.durationFrames)
                    )
                }
                ?: resolveIncomingSourceItem(allowPoolFallback = true)
        } else {
            resolveIncomingSourceItem(allowPoolFallback = true)
        } ?: return

        val activeTitleTmpl = selectedTitleTemplate
        val ensuredTl = timeline ?: controller.ensureActiveTimelineForEdit(srcItem)
        val effectiveFps = (if (ensuredTl.useCustomSettings) ensuredTl.customFps else state.activeProject.settings.timelineFrameRate)
            .takeIf { it.isFinite() && it > 0.0 } ?: fps

        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "$label: ${srcItem.name}") { proj ->
            val withMedia = if (srcItem.type != MediaItemType.TITLE && proj.mediaPool.none { it.id == srcItem.id } && state.powerBinItems.any { it.id == srcItem.id }) {
                proj.copy(mediaPool = proj.mediaPool + srcItem.copy(binId = "master"))
            } else proj
            val currentTl = withMedia.activeTimeline ?: withMedia.timelines.firstOrNull { it.id == ensuredTl.id } ?: return@mutateProject withMedia
            val resolvedSrcPlayhead = if (state.cutViewerMode == "Source Tape" && tapeSegments.isNotEmpty()) {
                SourceTapeHelper.resolveAtGlobalFrame(tapeSegments, sourceTapeFrame)
                    ?.takeIf { it.segment.item.id == srcItem.id }?.localFrame
                    ?: (srcItem.markInFrame ?: 0L)
            } else if (state.sourceViewerMediaId == srcItem.id) {
                state.sourceViewerFrame
            } else {
                srcItem.markInFrame ?: 0L
            }
            var updatedTl = TimelineEditEngine.executeEdit(
                timeline = currentTl,
                mediaItem = srcItem,
                sourcePlayheadFrame = resolvedSrcPlayhead,
                action = action,
                targetVideoTrack = 1,
                targetAudioTrack = 1,
                projectFps = effectiveFps,
                mediaPool = withMedia.mediaPool
            )
            if (srcItem.type == MediaItemType.TITLE && activeTitleTmpl != null) {
                val oldIds = currentTl.clips.map { it.id }.toSet()
                val manifest = activeTitleTmpl.ografManifest
                updatedTl = updatedTl.copy(
                    clips = updatedTl.clips.map { c ->
                        if (c.id !in oldIds) {
                            if (manifest != null) {
                                c.copy(
                                    generatorType = "OGraf:${manifest.id}",
                                    ografTemplateId = manifest.id,
                                    ografValues = manifest.defaultValuesMap(),
                                    ografScheduledActions = manifest.buildInitialSchedule(c.durationFrames, effectiveFps)
                                )
                            } else {
                                val nextProps = c.properties.copy(textContent = activeTitleTmpl.defaultText)
                                val nextComp = if (activeTitleTmpl.generatorType.equals("Text+", ignoreCase = true)) {
                                    val pH = withMedia.settings.timelineResolutionHeight.coerceAtLeast(1)
                                    val pW = withMedia.settings.timelineResolutionWidth.coerceAtLeast(1)
                                    FusionFlowEngine.syncClipPropsToFusionTextPlus(
                                        nextProps,
                                        FusionComposition.defaultTextPlus(
                                            nextProps.textContent.ifEmpty { "Text+" },
                                            nextProps.fontSize,
                                            pH
                                        ),
                                        pH,
                                        pW
                                    )
                                } else {
                                    c.fusionComposition
                                }
                                c.copy(
                                    generatorType = activeTitleTmpl.generatorType,
                                    properties = nextProps,
                                    fusionComposition = nextComp
                                )
                            }
                        } else c
                    }
                )
            }
            withMedia.copy(
                timelines = withMedia.timelines.map { if (it.id == currentTl.id) updatedTl else it }
            )
        }
        if (state.cutViewerMode != "Timeline") {
            controller.updateUi { it.copy(cutViewerMode = "Timeline") }
        }
    }

    fun applyQuickTransitionAtSmartIndicator(
        transitionSpec: TransitionSpec?,
        actionLabel: String,
        audioTransition: Boolean = false
    ) {
        if (timeline == null) return
        val targetType = if (audioTransition) TrackType.AUDIO else TrackType.VIDEO
        val anchorCut = smartIndicatorFrame
        var appliedClipIds: Set<String> = emptySet()
        var appliedSpec: TransitionSpec? = null
        var appliedCutFrame: Long = anchorCut
        var prevPlayhead: Long = playheadFrame
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, actionLabel) { proj ->
            val currentTl = proj.activeTimeline ?: return@mutateProject proj
            prevPlayhead = currentTl.playheadFrame
            val nextTl = if (transitionSpec == null) {
                TimelineEditEngine.removeTransitionAtFrame(
                    timeline = currentTl,
                    cutFrame = anchorCut,
                    trackType = targetType
                )
            } else {
                val centeredSpec = transitionSpec.copy(alignment = transitionSpec.alignment.ifBlank { "Center" })
                TimelineEditEngine.applyTransitionSmart(
                    timeline = currentTl,
                    transition = centeredSpec,
                    targetTrackType = targetType,
                    selectedClipIds = emptySet(),
                    targetCutFrameOverride = anchorCut,
                    trimIfInsufficientHandles = true,
                    linkedSelection = state.editLinkedSelection && !state.unlinkedSelectionOverride
                )
            }
            if (transitionSpec != null) {
                val incoming = nextTl.clips
                    .filter { it.trackType == targetType && it.startTransition != null }
                    .minByOrNull { abs(it.recordStartFrame - anchorCut) }
                val outgoing = nextTl.clips
                    .filter { it.trackType == targetType && it.endTransition != null }
                    .minByOrNull { abs(it.recordEndFrame - anchorCut) }
                val matched = incoming ?: outgoing
                if (matched != null) {
                    appliedClipIds = if (state.editLinkedSelection) {
                        setOfNotNull(matched.id, matched.linkedClipId)
                    } else {
                        setOf(matched.id)
                    }
                    if (matched.id == incoming?.id) {
                        appliedSpec = matched.startTransition
                        appliedCutFrame = matched.recordStartFrame
                    } else {
                        appliedSpec = matched.endTransition
                        appliedCutFrame = matched.recordEndFrame
                    }
                }
            }
            proj.copy(timelines = proj.timelines.map { if (it.id == currentTl.id) nextTl else it })
        }
        val isJa = state.userPreferences.uiLanguage.contains("ja", ignoreCase = true) ||
            state.userPreferences.uiLanguage.contains("日本語")
        val specDone = appliedSpec
        if (transitionSpec == null) {
            val hardCutBanner = if (isJa) {
                "トランジションを解除しました（ハードカット）"
            } else {
                "Removed transition (Hard Cut)"
            }
            controller.updateUi {
                it.copy(
                    statusBannerMessage = hardCutBanner,
                    cutViewerMode = "Timeline"
                )
            }
        } else if (specDone != null) {
            val jpType = when (specDone.type) {
                "Cross Dissolve" -> "クロスディゾルブ"
                "Smooth Cut" -> "スムースカット"
                else -> specDone.type
            }
            val banner = if (isJa) {
                "$jpType (${specDone.durationFrames}f) をカット点に適用しました"
            } else {
                "Applied ${specDone.type} (${specDone.durationFrames}f) at cut"
            }
            controller.updateUi {
                it.copy(
                    selectedTimelineClipIds = if (appliedClipIds.isNotEmpty()) appliedClipIds else it.selectedTimelineClipIds,
                    selectedEditPoint = null,
                    statusBannerMessage = banner,
                    cutViewerMode = "Timeline"
                )
            }
            if (abs(prevPlayhead - appliedCutFrame) > 36L) {
                controller.seekTimelineFrame((appliedCutFrame - 18L).coerceAtLeast(0L))
            }
        }
    }

    fun applyCutEffectEntry(entry: CutEffectEntry) {
        if (entry.isGeneratorClip) {
            val ensuredTl = timeline ?: controller.ensureActiveTimelineForEdit(null)
            val ografManifest = entry.ografManifest
            val dur = ((ografManifest?.defaultClipDurationSeconds() ?: 5.0) * fps).roundToLong().coerceAtLeast(24L)
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Placed ${entry.displayName}") { proj ->
                val currentTl = proj.activeTimeline ?: proj.timelines.firstOrNull { it.id == ensuredTl.id } ?: return@mutateProject proj
                val withV2 = if (currentTl.tracks.none { it.type == TrackType.VIDEO && it.index == 2 }) {
                    TimelineEditEngine.addTrack(currentTl, TrackType.VIDEO)
                } else currentTl
                val newClip = if (ografManifest != null) {
                    TimelineClip(
                        id = "tl_ograf_${UUID.randomUUID().toString().take(8)}",
                        name = ografManifest.name,
                        trackType = TrackType.VIDEO,
                        trackIndex = 2,
                        recordStartFrame = currentTl.playheadFrame,
                        durationFrames = dur,
                        sourceMaxFrames = dur * 4,
                        generatorType = "OGraf:${ografManifest.id}",
                        ografTemplateId = ografManifest.id,
                        ografValues = ografManifest.defaultValuesMap(),
                        ografScheduledActions = ografManifest.buildInitialSchedule(dur, fps)
                    )
                } else {
                    TimelineClip(
                        id = "tl_gen_${UUID.randomUUID().toString().take(8)}",
                        name = entry.displayName,
                        trackType = TrackType.VIDEO,
                        trackIndex = 2,
                        recordStartFrame = currentTl.playheadFrame,
                        durationFrames = dur,
                        sourceMaxFrames = dur * 4,
                        generatorType = entry.displayName,
                        fusionComposition = if (entry.displayName.equals("VFX Composition", ignoreCase = true) || entry.displayName.equals("Fusion Composition", ignoreCase = true)) {
                            FusionComposition.emptyGeneratorComposition()
                        } else {
                            FusionComposition.defaultPassthrough()
                        }
                    )
                }
                val clearedV2 = TimelineEditEngine.clearRangesPreservingLinks(
                    clips = withV2.clips,
                    ranges = listOf(Triple(TrackType.VIDEO, 2, newClip.recordStartFrame to newClip.recordEndFrame))
                )
                val updated = withV2.copy(clips = clearedV2 + newClip)
                proj.copy(timelines = proj.timelines.map { if (it.id == currentTl.id) updated else it })
            }
            return
        }

        val tl = timeline ?: return
        val wantsAudioTarget = entry.category == "Audio FX"
        val desiredType = if (wantsAudioTarget) TrackType.AUDIO else TrackType.VIDEO
        val selectedClips = tl.clips.filter { it.id in state.selectedTimelineClipIds }
        val resolvedSelected = selectedClips.firstOrNull { it.trackType == desiredType }
            ?: selectedClips.firstNotNullOfOrNull { sel ->
                sel.linkedClipId?.let { lid -> tl.clips.firstOrNull { it.id == lid && it.trackType == desiredType } }
            }
            ?: if (!wantsAudioTarget) selectedClips.firstOrNull() else null
        val targetClip = resolvedSelected
            ?: tl.clips.firstOrNull {
                it.trackType == desiredType &&
                    playheadFrame in it.recordStartFrame until it.recordEndFrame
            }
            ?: tl.clips.firstOrNull { it.trackType == desiredType }
            ?: (if (!wantsAudioTarget) tl.clips.firstOrNull() else null)
            ?: return

        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Applied ${entry.displayName} to ${targetClip.name}") { proj ->
            val currentTl = proj.activeTimeline ?: return@mutateProject proj
            val isOgrafFx = entry.ografManifest != null || entry.category == "OGraf FX"
            val fxInstance = AppliedEffectInstance(
                id = "fx_${UUID.randomUUID().toString().take(8)}",
                effectId = entry.ografManifest?.id ?: entry.id,
                displayName = entry.displayName,
                category = if (isOgrafFx) "OGraf FX" else entry.category,
                enabled = true,
                parameters = mapOf("Amount" to if (isOgrafFx) 1.0f else 0.5f, "Blend" to 1.0f)
            )
            val updated = currentTl.copy(
                clips = currentTl.clips.map { c ->
                    if (c.id == targetClip.id) c.copy(effects = c.effects + fxInstance) else c
                }
            )
            proj.copy(timelines = proj.timelines.map { if (it.id == currentTl.id) updated else it })
        }
    }

    fun applySelectedCutEffect() {
        applyCutEffectEntry(selectedEffectEntry)
    }

    fun handleSyncBinAngleCut(entry: SyncAngleEntry) {
        activeSyncAngleIndex = entry.angleIndex
        lastObservedWorkspaceAngleIdx = entry.angleIndex
        controller.updateUi {
            it.copy(multicamUi = it.multicamUi.copy(activeCutSyncBinAngleIndex = entry.angleIndex))
        }

        if (!entry.isInSyncRange) {
            controller.updateUi {
                it.copy(
                    multicamUi = it.multicamUi.copy(activeCutSyncBinAngleIndex = entry.angleIndex),
                    statusBannerMessage = "Camera ${entry.angleIndex + 1} (${entry.item.name}) is out of sync range"
                )
            }
            return
        }

        val isLiveSession = state.isPlaying && liveOverwriteEnabled
        if (isLiveSession) {
            if (!liveGestureOpenRef[0]) {
                controller.beginContinuousProjectGesture(UndoStackDomain.TIMELINE_EDITORIAL)
                liveGestureOpenRef[0] = true
            }
            val newClipId = triggerSyncBinLiveOverwriteCut(
                state = state,
                controller = controller,
                angleClip = entry.item,
                syncOffsetFrames = entry.syncOffsetFrames,
                liveOverwrite = true,
                isPlaying = true,
                useLiveGestureMutation = true,
                forceOutOfRange = false,
                fps = fps
            )
            if (newClipId != null) {
                activeLiveOverwriteClipId = newClipId
            }
        } else {
            if (liveGestureOpenRef[0]) {
                liveGestureOpenRef[0] = false
                controller.endContinuousProjectGesture("Sync Bin Live Overwrite")
            }
            triggerSyncBinLiveOverwriteCut(
                state = state,
                controller = controller,
                angleClip = entry.item,
                syncOffsetFrames = entry.syncOffsetFrames,
                liveOverwrite = liveOverwriteEnabled,
                isPlaying = false,
                useLiveGestureMutation = false,
                forceOutOfRange = false,
                fps = fps
            )
        }
    }

    fun resolveCutTimelineDropTarget(rootPos: Offset): Triple<Long, TrackType, Int>? {
        val zone = timelineDropZoneInRoot
        if (zone != null && !zone.contains(rootPos)) return null
        val curTl = state.activeProject.activeTimeline
        val upperBounds = upperTimelineCanvasInRoot
        if (upperBounds != null && upperBounds.contains(rootPos)) {
            val tot = (curTl?.durationFrames ?: 240L).coerceAtLeast(24L)
            val frac = ((rootPos.x - upperBounds.left) / upperBounds.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val dropF = (frac * tot).roundToLong().coerceAtLeast(0L)
            val relY = rootPos.y - upperBounds.top
            val (tType, tIdx) = when {
                relY < 22f -> TrackType.VIDEO to 2
                relY >= 35f -> TrackType.AUDIO to 1
                else -> TrackType.VIDEO to 1
            }
            return Triple(dropF, tType, tIdx)
        }
        val lowerBounds = lowerTimelineCanvasInRoot
        if (lowerBounds != null && lowerBounds.contains(rootPos)) {
            val relX = rootPos.x - lowerBounds.left
            val centerX = lowerBounds.width * 0.5f
            val ph = curTl?.playheadFrame ?: 0L
            val pxPerF = lowerTimelinePxPerFrame.coerceAtLeast(0.5f)
            val dropF = (ph + ((relX - centerX) / pxPerF)).roundToLong().coerceAtLeast(0L)
            val relY = rootPos.y - lowerBounds.top
            val lanes = lowerTimelineLanesSnapshot
            val hitLane = lanes.firstOrNull { relY in it.topPx..(it.topPx + it.heightPx) }
            if (hitLane != null) {
                return Triple(dropF, hitLane.trackType, hitLane.trackIndex)
            }
            val topVideoLane = lanes.firstOrNull { it.trackType == TrackType.VIDEO }
            val firstAudioLane = lanes.firstOrNull { it.trackType == TrackType.AUDIO }
            return when {
                topVideoLane != null && relY < topVideoLane.topPx ->
                    Triple(dropF, TrackType.VIDEO, max(2, topVideoLane.trackIndex))
                firstAudioLane != null && relY >= firstAudioLane.topPx ->
                    Triple(dropF, TrackType.AUDIO, firstAudioLane.trackIndex)
                else -> Triple(dropF, TrackType.VIDEO, 1)
            }
        }
        if (zone != null && zone.contains(rootPos)) {
            return Triple(curTl?.playheadFrame ?: 0L, TrackType.VIDEO, 1)
        }
        return null
    }

    fun commitCutDropPayload(payload: ResolveDragPayload, rootReleasePos: Offset) {
        controller.updateUi { it.copy(activeDragPayload = null) }
        val (dropFrame, dropTrackType, dropTrackIdx) = resolveCutTimelineDropTarget(rootReleasePos) ?: return
        when (payload) {
            is ResolveDragPayload.MediaPoolClip -> {
                val media = (state.activeProject.mediaPool + state.powerBinItems).firstOrNull { it.id == payload.mediaItemId } ?: return
                if (media.type == MediaItemType.TIMELINE && media.linkedTimelineId != null) {
                    controller.mutateProject(null) { it.copy(activeTimelineId = media.linkedTimelineId) }
                    return
                }
                val ensuredTl = state.activeProject.activeTimeline ?: controller.ensureActiveTimelineForEdit(media)
                val effFps = (if (ensuredTl.useCustomSettings) ensuredTl.customFps else state.activeProject.settings.timelineFrameRate)
                    .takeIf { it.isFinite() && it > 0.0 } ?: fps

                val mediaHasVideo = media.type != MediaItemType.AUDIO
                val mediaHasAudio = media.audioChannels > 0 && media.type in setOf(
                    MediaItemType.VIDEO,
                    MediaItemType.AUDIO,
                    MediaItemType.SUBCLIP,
                    MediaItemType.COMPOUND_CLIP,
                    MediaItemType.MULTICAM_CLIP
                )
                val isAudioOnly = !mediaHasVideo || payload.insertMode == MediaDragInsertMode.AUDIO_ONLY
                val isVideoOnly = !mediaHasAudio || payload.insertMode == MediaDragInsertMode.VIDEO_ONLY
                val isPairedVA = !isAudioOnly && !isVideoOnly
                val targetV = when {
                    isAudioOnly -> 0
                    dropTrackType == TrackType.VIDEO && dropTrackIdx >= 2 -> dropTrackIdx
                    isPairedVA && dropTrackType == TrackType.AUDIO && dropTrackIdx >= 2 -> dropTrackIdx
                    else -> 1
                }
                val targetA = when {
                    isVideoOnly -> 0
                    dropTrackType == TrackType.AUDIO && dropTrackIdx >= 2 -> dropTrackIdx
                    isPairedVA && dropTrackType == TrackType.VIDEO && dropTrackIdx >= 2 -> dropTrackIdx
                    else -> 1
                }
                val isJa = state.userPreferences.uiLanguage.startsWith("ja", ignoreCase = true)
                val bannerMsg = if (!isAudioOnly && !isVideoOnly) {
                    if (isJa) "映像＋音声をタイムラインに配置: '${media.name}'" else "Dropped Video + Audio '${media.name}' onto timeline"
                } else {
                    "Dropped '${media.name}' onto timeline"
                }

                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, bannerMsg) { proj ->
                    val withMedia = if (proj.mediaPool.none { it.id == media.id }) {
                        proj.copy(mediaPool = proj.mediaPool + media)
                    } else proj
                    var currentTl = withMedia.activeTimeline ?: withMedia.timelines.firstOrNull { it.id == ensuredTl.id } ?: return@mutateProject withMedia
                    while (targetV >= 2 && currentTl.tracks.none { it.type == TrackType.VIDEO && it.index == targetV }) {
                        currentTl = TimelineEditEngine.addTrack(currentTl, TrackType.VIDEO)
                    }
                    while (targetA >= 2 && currentTl.tracks.none { it.type == TrackType.AUDIO && it.index == targetA }) {
                        currentTl = TimelineEditEngine.addTrack(currentTl, TrackType.AUDIO)
                    }
                    val editAction = when {
                        currentTl.clips.isEmpty() && targetV <= 1 && !isAudioOnly -> EditActionType.APPEND_AT_END_SHIFT_F12
                        targetV == 1 && !isAudioOnly && dropFrame >= currentTl.durationFrames -> EditActionType.APPEND_AT_END_SHIFT_F12
                        isAudioOnly || targetV >= 2 -> EditActionType.OVERWRITE_F10
                        else -> EditActionType.SMART_INSERT
                    }
                    val editedTl = TimelineEditEngine.executeEdit(
                        timeline = currentTl.copy(
                            playheadFrame = dropFrame,
                            markInFrame = null,
                            markOutFrame = null
                        ),
                        mediaItem = media,
                        sourcePlayheadFrame = 0L,
                        action = editAction,
                        targetVideoTrack = targetV,
                        targetAudioTrack = targetA,
                        projectFps = effFps,
                        mediaPool = withMedia.mediaPool
                    )
                    val updatedTl = editedTl.copy(
                        markInFrame = currentTl.markInFrame,
                        markOutFrame = currentTl.markOutFrame
                    )
                    withMedia.copy(timelines = withMedia.timelines.map { if (it.id == currentTl.id) updatedTl else it })
                }
                if (state.cutViewerMode != "Timeline") {
                    controller.updateUi { it.copy(cutViewerMode = "Timeline") }
                }
            }
            is ResolveDragPayload.EffectTemplate -> {
                when (payload.category) {
                    "Video Transition", "Audio Transition" -> {
                        val isAudio = payload.category == "Audio Transition"
                        val dur = if (payload.displayName == "Smooth Cut") 6L else 24L
                        val targetType = if (isAudio) TrackType.AUDIO else TrackType.VIDEO
                        val trackOverride = if ((isAudio && dropTrackType == TrackType.AUDIO) || (!isAudio && dropTrackType == TrackType.VIDEO)) {
                            dropTrackIdx
                        } else null
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Dropped ${payload.displayName}") { proj ->
                            val currentTl = proj.activeTimeline ?: return@mutateProject proj
                            val nextTl = TimelineEditEngine.applyTransitionSmart(
                                timeline = currentTl,
                                transition = TransitionSpec(type = payload.displayName, durationFrames = dur, alignment = "Center"),
                                targetTrackType = targetType,
                                selectedClipIds = emptySet(),
                                targetCutFrameOverride = dropFrame,
                                targetTrackIndexOverride = trackOverride,
                                trimIfInsufficientHandles = true,
                                linkedSelection = state.editLinkedSelection && !state.unlinkedSelectionOverride
                            )
                            proj.copy(timelines = proj.timelines.map { if (it.id == currentTl.id) nextTl else it })
                        }
                    }
                    "Title" -> {
                        val tmpl = allCutTitleTemplates.firstOrNull { it.id == payload.effectId }
                            ?: CutTitleTemplate(payload.effectId, payload.displayName, "Text+", payload.displayName, "Titles")
                        selectedTitleTemplate = tmpl
                        val ensuredTl = state.activeProject.activeTimeline ?: controller.ensureActiveTimelineForEdit(null)
                        val manifest = tmpl.ografManifest
                        val dur = ((manifest?.defaultClipDurationSeconds() ?: 5.0) * fps).roundToLong().coerceAtLeast(24L)
                        val targetV = if (dropTrackType == TrackType.VIDEO && dropTrackIdx >= 2) dropTrackIdx else 2
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Dropped Title '${tmpl.name}'") { proj ->
                            var currentTl = proj.activeTimeline ?: proj.timelines.firstOrNull { it.id == ensuredTl.id } ?: return@mutateProject proj
                            while (currentTl.tracks.count { it.type == TrackType.VIDEO } < targetV) {
                                currentTl = TimelineEditEngine.addTrack(currentTl, TrackType.VIDEO)
                            }
                            val endF = dropFrame + dur
                            val cleaned = currentTl.clips.filterNot {
                                it.trackType == TrackType.VIDEO && it.trackIndex == targetV &&
                                    it.recordStartFrame < endF && it.recordEndFrame > dropFrame
                            }
                            val titleClip = if (manifest != null) {
                                TimelineClip(
                                    id = "tl_ograf_${UUID.randomUUID().toString().take(8)}",
                                    name = manifest.name,
                                    trackType = TrackType.VIDEO,
                                    trackIndex = targetV,
                                    recordStartFrame = dropFrame,
                                    durationFrames = dur,
                                    sourceMaxFrames = dur * 4,
                                    generatorType = "OGraf:${manifest.id}",
                                    ografTemplateId = manifest.id,
                                    ografValues = manifest.defaultValuesMap(),
                                    ografScheduledActions = manifest.buildInitialSchedule(dur, fps)
                                )
                            } else {
                                val titleProps = TimelineClipProperties(textContent = tmpl.defaultText)
                                val pH = proj.settings.timelineResolutionHeight.coerceAtLeast(1)
                                val pW = proj.settings.timelineResolutionWidth.coerceAtLeast(1)
                                val titleComp = if (tmpl.generatorType.equals("Text+", ignoreCase = true)) {
                                    FusionFlowEngine.syncClipPropsToFusionTextPlus(
                                        titleProps,
                                        FusionComposition.defaultTextPlus(
                                            titleProps.textContent.ifEmpty { "Text+" },
                                            titleProps.fontSize,
                                            pH
                                        ),
                                        pH,
                                        pW
                                    )
                                } else {
                                    FusionComposition.defaultPassthrough()
                                }
                                TimelineClip(
                                    id = "tl_title_${UUID.randomUUID().toString().take(8)}",
                                    name = tmpl.name,
                                    trackType = TrackType.VIDEO,
                                    trackIndex = targetV,
                                    recordStartFrame = dropFrame,
                                    durationFrames = dur,
                                    sourceMaxFrames = dur * 4,
                                    generatorType = tmpl.generatorType,
                                    properties = titleProps,
                                    fusionComposition = titleComp
                                )
                            }
                            val updated = currentTl.copy(clips = cleaned + titleClip, playheadFrame = dropFrame)
                            proj.copy(timelines = proj.timelines.map { if (it.id == currentTl.id) updated else it })
                        }
                    }
                    else -> {
                        val entry = allCutEffectEntries.firstOrNull { it.id == payload.effectId }
                            ?: CutEffectEntry(
                                id = payload.effectId,
                                displayName = payload.displayName,
                                category = payload.category,
                                isGeneratorClip = payload.category == "Generators" || payload.displayName == "Adjustment Clip" || payload.effectId.startsWith("OGraf:")
                            )
                        if (entry.isGeneratorClip) {
                            val ensuredTl = state.activeProject.activeTimeline ?: controller.ensureActiveTimelineForEdit(null)
                            val manifest = entry.ografManifest ?: if (entry.id.startsWith("OGraf:")) {
                                OgrafAndLottieEngine.findTemplateManifest(entry.id.removePrefix("OGraf:"), state.installedTemplatePackages)
                            } else null
                            val dur = ((manifest?.defaultClipDurationSeconds() ?: 5.0) * fps).roundToLong().coerceAtLeast(24L)
                            val targetV = if (dropTrackType == TrackType.VIDEO && dropTrackIdx >= 2) dropTrackIdx else 2
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Dropped ${entry.displayName}") { proj ->
                                var currentTl = proj.activeTimeline ?: proj.timelines.firstOrNull { it.id == ensuredTl.id } ?: return@mutateProject proj
                                while (currentTl.tracks.count { it.type == TrackType.VIDEO } < targetV) {
                                    currentTl = TimelineEditEngine.addTrack(currentTl, TrackType.VIDEO)
                                }
                                val endF = dropFrame + dur
                                val cleaned = currentTl.clips.filterNot {
                                    it.trackType == TrackType.VIDEO && it.trackIndex == targetV &&
                                        it.recordStartFrame < endF && it.recordEndFrame > dropFrame
                                }
                                val genClip = if (manifest != null) {
                                    TimelineClip(
                                        id = "tl_ograf_${UUID.randomUUID().toString().take(8)}",
                                        name = manifest.name,
                                        trackType = TrackType.VIDEO,
                                        trackIndex = targetV,
                                        recordStartFrame = dropFrame,
                                        durationFrames = dur,
                                        sourceMaxFrames = dur * 4,
                                        generatorType = "OGraf:${manifest.id}",
                                        ografTemplateId = manifest.id,
                                        ografValues = manifest.defaultValuesMap(),
                                        ografScheduledActions = manifest.buildInitialSchedule(dur, fps)
                                    )
                                } else {
                                    TimelineClip(
                                        id = "tl_gen_${UUID.randomUUID().toString().take(8)}",
                                        name = entry.displayName,
                                        trackType = TrackType.VIDEO,
                                        trackIndex = targetV,
                                        recordStartFrame = dropFrame,
                                        durationFrames = dur,
                                        sourceMaxFrames = dur * 4,
                                        generatorType = entry.displayName,
                                        fusionComposition = if (entry.displayName.equals("VFX Composition", ignoreCase = true) || entry.displayName.equals("Fusion Composition", ignoreCase = true)) {
                                            FusionComposition.emptyGeneratorComposition()
                                        } else {
                                            FusionComposition.defaultPassthrough()
                                        }
                                    )
                                }
                                val updated = currentTl.copy(clips = cleaned + genClip, playheadFrame = dropFrame)
                                proj.copy(timelines = proj.timelines.map { if (it.id == currentTl.id) updated else it })
                            }
                        } else {
                            val curTl = state.activeProject.activeTimeline ?: return
                            val wantType = if (entry.category == "Audio FX") TrackType.AUDIO else TrackType.VIDEO
                            val targetClip = curTl.clips
                                .filter { it.enabled && it.trackType == wantType && dropFrame in it.recordStartFrame until it.recordEndFrame }
                                .firstOrNull { dropTrackType == wantType && it.trackIndex == dropTrackIdx }
                                ?: curTl.clips
                                    .filter { it.enabled && it.trackType == wantType && dropFrame in it.recordStartFrame until it.recordEndFrame }
                                    .maxByOrNull { it.trackIndex }
                                ?: return
                            val isOgrafFx = entry.ografManifest != null || entry.category == "OGraf FX"
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Applied ${entry.displayName} to ${targetClip.name}") { proj ->
                                val activeTl = proj.activeTimeline ?: return@mutateProject proj
                                val fxInstance = AppliedEffectInstance(
                                    id = "fx_${UUID.randomUUID().toString().take(8)}",
                                    effectId = entry.ografManifest?.id ?: entry.id,
                                    displayName = entry.displayName,
                                    category = if (isOgrafFx) "OGraf FX" else entry.category,
                                    enabled = true,
                                    parameters = mapOf("Amount" to if (isOgrafFx) 1.0f else 0.5f, "Blend" to 1.0f)
                                )
                                val updated = activeTl.copy(
                                    clips = activeTl.clips.map { c ->
                                        if (c.id == targetClip.id) c.copy(effects = c.effects + fxInstance) else c
                                    }
                                )
                                proj.copy(timelines = proj.timelines.map { if (it.id == activeTl.id) updated else it })
                            }
                        }
                    }
                }
            }
        }
    }

    var cutRootOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                cutRootOriginInRoot = coords.boundsInRoot().topLeft
            }
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.GlobalBarBg)
    ) {
        // =====================================================================
        // 1. TOP TOOLBAR (30dp, `#17181A` GlobalBarBg)
        // =====================================================================
        CutTopToolbar(
            state = state,
            controller = controller
        )

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // =====================================================================
        // 2. MAIN WORKSPACE + OPTIONAL RIGHT INSPECTOR / MIXER DOCK
        // =====================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                // UPPER HALF: Left Radio Drawer + Right Combined Cut Viewer
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.50f)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(0.46f)
                            .fillMaxHeight()
                            .background(ResolveColors.PanelBodyBg)
                    ) {
                        when (state.cutLeftDrawer) {
                            "Media Pool" -> CutMediaPoolDrawer(
                                state = state,
                                controller = controller,
                                onCommitDrop = ::commitCutDropPayload
                            )
                            "Sync Bin" -> CutSyncBinDrawer(
                                state = state,
                                syncAngles = syncAngleEntries,
                                syncMethod = syncMethod,
                                onSelectSyncMethod = { syncMethod = it },
                                activeAngleIndex = activeSyncAngleIndex,
                                liveOverwrite = liveOverwriteEnabled,
                                onToggleLiveOverwrite = { liveOverwriteEnabled = !liveOverwriteEnabled },
                                onSelectAngle = ::handleSyncBinAngleCut
                            )
                            "Transitions" -> CutTransitionsDrawer(
                                selectedType = selectedTransitionType,
                                favoriteEffectIds = state.favoriteEffectIds,
                                controller = controller,
                                onSelectAndApply = { transName, isAudio ->
                                    selectedTransitionType = transName
                                    val dur = if (transName == "Smooth Cut") 6L else 24L
                                    applyQuickTransitionAtSmartIndicator(
                                        TransitionSpec(type = transName, durationFrames = dur, alignment = "Center"),
                                        "Applied $transName at Smart Indicator",
                                        audioTransition = isAudio
                                    )
                                },
                                onCommitDrop = ::commitCutDropPayload
                            )
                            "Titles" -> CutTitlesDrawer(
                                templates = allCutTitleTemplates,
                                selectedTemplate = selectedTitleTemplate,
                                controller = controller,
                                onSelectTemplate = { tmpl -> selectedTitleTemplate = tmpl },
                                onQuickPlaceTitle = { tmpl ->
                                    selectedTitleTemplate = tmpl
                                    executeCutSmartAction(EditActionType.PLACE_ON_TOP_F12, "Place Title")
                                },
                                onCommitDrop = ::commitCutDropPayload
                            )
                            "Effects" -> CutEffectsDrawer(
                                entries = allCutEffectEntries,
                                selectedEntry = selectedEffectEntry,
                                controller = controller,
                                onSelectEntry = { selectedEffectEntry = it },
                                onDoubleClickApply = {
                                    selectedEffectEntry = it
                                    applySelectedCutEffect()
                                },
                                onCommitDrop = ::commitCutDropPayload
                            )
                            "Keyframes" -> ResolveDockedKeyframesPanel(
                                state = state,
                                controller = controller,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    CutCombinedViewerPanel(
                        state = state,
                        controller = controller,
                        tapeClips = tapeClips,
                        tapeSegments = tapeSegments,
                        tapeTotalFrames = tapeTotalFrames,
                        sourceTapeFrame = sourceTapeFrame,
                        onSeekSourceTape = ::seekSourceTape,
                        syncAngles = syncAngleEntries,
                        activeSyncAngleIndex = activeSyncAngleIndex,
                        liveOverwrite = liveOverwriteEnabled,
                        force3x3Grid = syncMultiviewForce3x3,
                        onToggleForce3x3Grid = { syncMultiviewForce3x3 = !syncMultiviewForce3x3 },
                        onCutSyncAngle = ::handleSyncBinAngleCut,
                        fastReviewActive = fastReviewActive,
                        onToggleFastReview = {
                            val next = !fastReviewActive
                            controller.updateUi { it.copy(cutFastReviewActive = next) }
                            if (next && !state.isPlaying) controller.togglePlayPause()
                        },
                        showViewerTools = showViewerToolsStrip,
                        onToggleViewerTools = { showViewerToolsStrip = !showViewerToolsStrip },
                        activeViewerTool = activeViewerTool,
                        onSelectViewerTool = { tool ->
                            activeViewerTool = tool
                            if (tool == "Dynamic Zoom") {
                                val curTl = state.activeProject.activeTimeline
                                val ph = curTl?.playheadFrame ?: 0L
                                val dzClip = curTl?.clips
                                    ?.filter { it.trackType == TrackType.VIDEO && it.enabled && ph in it.recordStartFrame until it.recordEndFrame }
                                    ?.maxByOrNull { it.trackIndex }
                                    ?: curTl?.clips?.firstOrNull { it.id in state.selectedTimelineClipIds && it.trackType == TrackType.VIDEO }
                                if (dzClip != null && !dzClip.properties.dynamicZoomEnabled) {
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Enabled Dynamic Zoom") { proj ->
                                        proj.copy(
                                            timelines = proj.timelines.map { tl ->
                                                if (tl.id != curTl?.id) tl else tl.copy(
                                                    clips = tl.clips.map { c ->
                                                        if (c.id == dzClip.id) c.copy(properties = c.properties.copy(dynamicZoomEnabled = true)) else c
                                                    }
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        tcDisplayMode = tcDisplayMode,
                        onCycleTcMode = {
                            val modes = listOf("TCG", "TCR", "FCG", "FCR")
                            tcDisplayMode = modes[(modes.indexOf(tcDisplayMode) + 1) % modes.size]
                        },
                        modifier = Modifier
                            .weight(0.54f)
                            .fillMaxHeight()
                    )
                }

                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // MIDDLE CONTEXTUAL ACTION STRIP (6 Smart Edit Buttons + Permanent Cut/Dissolve/Smooth Cut!)
                CutContextualActionStrip(
                    state = state,
                    controller = controller,
                    boringDetectorEnabled = boringDetectorEnabled,
                    onToggleBoringDetector = { boringDetectorEnabled = !boringDetectorEnabled },
                    onSmartEdit = ::executeCutSmartAction,
                    onQuickCutHard = {
                        applyQuickTransitionAtSmartIndicator(null, "Removed transition (Hard Cut)")
                    },
                    onQuickDissolve = {
                        applyQuickTransitionAtSmartIndicator(
                            TransitionSpec(type = "Cross Dissolve", durationFrames = 24L, alignment = "Center"),
                            "Applied Cross Dissolve at Smart Indicator"
                        )
                    },
                    onQuickSmoothCut = {
                        applyQuickTransitionAtSmartIndicator(
                            TransitionSpec(type = "Smooth Cut", durationFrames = 6L, alignment = "Center"),
                            "Applied Smooth Cut morph at Smart Indicator"
                        )
                    },
                    onApplyEffect = ::applySelectedCutEffect
                )

                HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                // LOWER DUAL-TIMELINE ARCHITECTURE
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.50f)
                        .onGloballyPositioned { coords ->
                            timelineDropZoneInRoot = coords.boundsInRoot()
                        }
                        .then(
                            if (state.activeDragPayload != null) {
                                Modifier.border(1.5.dp, ResolveColors.CoralRed)
                            } else {
                                Modifier
                            }
                        )
                ) {
                    // 1) Interactive Upper Full-Extent Overview Timeline (with Viewport Indicator + Clip Drag!) — 上段：シーケンス全体を常時表示するオーバービュータイムライン
                    CutUpperOverviewTimeline(
                        state = state,
                        controller = controller,
                        boringDetectorEnabled = boringDetectorEnabled,
                        lowerVisibleHalfFrames = lowerVisibleHalfFrames,
                        fps = fps,
                        onReportCanvasBounds = { upperTimelineCanvasInRoot = it }
                    )

                    HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                    // 2) Lower Fixed-Zoom Center-Anchored Playhead Detail Timeline (`Vn..V1` + `A1..An`) — 下段：中央固定プレイヘッド＆固定ズームの詳細タイムライン
                    CutLowerFixedDetailTimeline(
                        state = state,
                        controller = controller,
                        smartIndicatorFrame = smartIndicatorFrame,
                        fps = fps,
                        onReportHalfVisibleFrames = { halfF ->
                            if (abs(halfF - lowerVisibleHalfFrames) >= 2L) {
                                lowerVisibleHalfFrames = halfF
                            }
                        },
                        onReportDropLayout = { bounds, lanes, pxPerF ->
                            lowerTimelineCanvasInRoot = bounds
                            lowerTimelineLanesSnapshot = lanes
                            lowerTimelinePxPerFrame = pxPerF
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }

            if (state.cutShowInspector || state.cutShowMixer) {
                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                Column(
                    modifier = Modifier
                        .width(308.dp)
                        .fillMaxHeight()
                ) {
                    if (state.cutShowInspector) {
                        ResolveNleInspectorPanel(
                            state = state,
                            controller = controller,
                            activeTab = cutInspectorTab,
                            onSelectTab = { cutInspectorTab = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(if (state.cutShowMixer) 0.62f else 1f)
                        )
                    }
                    if (state.cutShowInspector && state.cutShowMixer) {
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
                    }
                    if (state.cutShowMixer) {
                        ResolveCompactAudioMixer(
                            state = state,
                            controller = controller,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(if (state.cutShowInspector) 0.38f else 1f)
                        )
                    }
                }
            }
        }
    }

    val activeCutDrag = state.activeDragPayload
    if (activeCutDrag != null && CutDragCursorTracker.pointerInRoot != Offset.Zero) {
        val isJa = state.userPreferences.uiLanguage.startsWith("ja", ignoreCase = true)
        val ghostLabel = when (activeCutDrag) {
            is ResolveDragPayload.MediaPoolClip -> {
                val dragged = (project.mediaPool + state.powerBinItems).firstOrNull { it.id == activeCutDrag.mediaItemId }
                val cName = dragged?.name ?: "Clip"
                val hasBothAV = dragged != null &&
                    dragged.type != MediaItemType.AUDIO &&
                    dragged.audioChannels > 0 &&
                    dragged.type in setOf(MediaItemType.VIDEO, MediaItemType.SUBCLIP, MediaItemType.COMPOUND_CLIP, MediaItemType.MULTICAM_CLIP)
                when (activeCutDrag.insertMode) {
                    MediaDragInsertMode.VIDEO_ONLY -> if (isJa) "映像のみ配置: $cName" else "Drop Video Only: $cName"
                    MediaDragInsertMode.AUDIO_ONLY -> if (isJa) "音声のみ配置: $cName" else "Drop Audio Only: $cName"
                    MediaDragInsertMode.VIDEO_AND_AUDIO -> if (hasBothAV) {
                        if (isJa) "映像＋音声を配置 (V1+A1): $cName" else "Drop Video + Audio (V1+A1): $cName"
                    } else {
                        if (isJa) "クリップを配置: $cName" else "Drop Clip: $cName"
                    }
                }
            }
            is ResolveDragPayload.EffectTemplate -> "${activeCutDrag.category}: ${activeCutDrag.displayName}"
        }
        val relX = (CutDragCursorTracker.pointerInRoot.x - cutRootOriginInRoot.x + 12f).takeIf { it.isFinite() } ?: 40f
        val relY = (CutDragCursorTracker.pointerInRoot.y - cutRootOriginInRoot.y - 18f).takeIf { it.isFinite() } ?: 40f
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        relX.roundToInt().coerceAtLeast(0),
                        relY.roundToInt().coerceAtLeast(0)
                    )
                }
                .background(ResolveColors.ElevatedCardBg, RoundedCornerShape(4.dp))
                .border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(
                text = ghostLabel,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = ResolveColors.TextPrimary
            )
        }
    }
    }
}
