/**
 * Contextual workspace panel menu builders, editorial/track/grade mutation helpers, and persistent 8-page
 * Bottom Switcher bar (`ResolveBottomPageSwitcher`) for BookCut Studio.
 *
 * Provides page-aware panel toggle items for the `Workspace` menu, non-destructive timeline/clip/multicam/audio/VFX
 * helper mutations invoked by menu actions, and the customizable 8-page bottom navigation bar with vector glyphs
 * and right-click visibility/compact mode options.
 *
 * 【日本語】
 * ページ別のワークスペースパネルメニュー構築、メニューアクション用の非破壊タイムライン／クリップ変更ヘルパー群、
 * および8ページ切り替えボトムナビゲーションバー（[ResolveBottomPageSwitcher]）。
 * アクティブページに応じたパネル表示切替、マルチカム・速度・フラグ・クリップ色・トラック追加などの編集処理、
 * および右クリック設定・アイコン描画を備えた下部ページスイッチャーを提供します。
 */
package io.github.bookcut.studio.ui.chrome

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.LocalResolveUiLang
import io.github.bookcut.studio.core.i18n.ResolveI18n
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveLogoEmblem
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolvePlainTooltip
import io.github.bookcut.studio.core.ui.desktopContextMenu
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Returns contextual panel visibility toggle actions tailored to the currently active [ResolvePage] for the `Workspace` menu.
 *
 * 【日本語】現在アクティブな [ResolvePage] に応じたパネル表示切替メニュー項目リストを生成します。
 */
internal fun buildContextualPanelMenuActions(
    state: ResolveWorkspaceState,
    controller: ResolveController
): List<ResolveMenuAction> {
    return when (state.currentPage) {
        ResolvePage.MEDIA -> listOf(
            ResolveMenuAction(
                label = "Media Storage",
                isChecked = state.mediaShowStorage,
                onSelect = { controller.updateUi { it.copy(mediaShowStorage = !it.mediaShowStorage) } }
            ),
            ResolveMenuAction(
                label = "Clone Tool",
                isChecked = state.mediaShowCloneTool,
                onSelect = { controller.updateUi { it.copy(mediaShowCloneTool = !it.mediaShowCloneTool) } }
            ),
            ResolveMenuAction(
                label = "Audio Meters",
                isChecked = state.mediaShowAudioMeters,
                onSelect = { controller.updateUi { it.copy(mediaShowAudioMeters = !it.mediaShowAudioMeters) } }
            ),
            ResolveMenuAction(
                label = "Metadata",
                isChecked = state.mediaShowMetadata,
                onSelect = { controller.updateUi { it.copy(mediaShowMetadata = !it.mediaShowMetadata) } }
            ),
            ResolveMenuAction(
                label = "Inspector",
                isChecked = state.mediaShowInspector,
                onSelect = { controller.updateUi { it.copy(mediaShowInspector = !it.mediaShowInspector) } }
            )
        )
        ResolvePage.PHOTO -> listOf(
            ResolveMenuAction(
                label = "Media Pool",
                isChecked = state.photoLeftDrawer == "Media Pool",
                onSelect = { controller.updateUi { it.copy(photoLeftDrawer = "Media Pool") } }
            ),
            ResolveMenuAction(
                label = "Effects",
                isChecked = state.photoLeftDrawer == "Effects",
                isDividerAfter = true,
                onSelect = { controller.updateUi { it.copy(photoLeftDrawer = "Effects") } }
            ),
            ResolveMenuAction(
                label = "Metadata",
                isChecked = state.photoShowMetadata,
                onSelect = { controller.updateUi { it.copy(photoShowMetadata = !it.photoShowMetadata) } }
            ),
            ResolveMenuAction(
                label = "Inspector",
                isChecked = state.photoShowInspector,
                onSelect = { controller.updateUi { it.copy(photoShowInspector = !it.photoShowInspector) } }
            )
        )
        ResolvePage.CUT -> listOf(
            ResolveMenuAction(
                label = "Media Pool",
                isChecked = state.cutLeftDrawer == "Media Pool",
                onSelect = { controller.updateUi { it.copy(cutLeftDrawer = "Media Pool") } }
            ),
            ResolveMenuAction(
                label = "Sync Bin",
                isChecked = state.cutLeftDrawer == "Sync Bin",
                onSelect = { controller.updateUi { it.copy(cutLeftDrawer = "Sync Bin") } }
            ),
            ResolveMenuAction(
                label = "Transitions",
                isChecked = state.cutLeftDrawer == "Transitions",
                onSelect = { controller.updateUi { it.copy(cutLeftDrawer = "Transitions") } }
            ),
            ResolveMenuAction(
                label = "Titles",
                isChecked = state.cutLeftDrawer == "Titles",
                onSelect = { controller.updateUi { it.copy(cutLeftDrawer = "Titles") } }
            ),
            ResolveMenuAction(
                label = "Effects",
                isChecked = state.cutLeftDrawer == "Effects",
                isDividerAfter = true,
                onSelect = { controller.updateUi { it.copy(cutLeftDrawer = "Effects") } }
            ),
            ResolveMenuAction(
                label = "Audio Mixer",
                isChecked = state.cutShowMixer,
                onSelect = { controller.updateUi { it.copy(cutShowMixer = !it.cutShowMixer) } }
            ),
            ResolveMenuAction(
                label = "Inspector",
                isChecked = state.cutShowInspector,
                onSelect = { controller.updateUi { it.copy(cutShowInspector = !it.cutShowInspector) } }
            )
        )
        ResolvePage.EDIT -> listOf(
            ResolveMenuAction(
                label = "Media Pool",
                isChecked = state.editShowMediaPool,
                onSelect = { controller.updateUi { it.copy(editShowMediaPool = !it.editShowMediaPool) } }
            ),
            ResolveMenuAction(
                label = "Effects Library",
                isChecked = state.editShowEffects,
                onSelect = { controller.updateUi { it.copy(editShowEffects = !it.editShowEffects) } }
            ),
            ResolveMenuAction(
                label = "Edit Index",
                isChecked = state.editShowIndex,
                onSelect = { controller.updateUi { it.copy(editShowIndex = !it.editShowIndex) } }
            ),
            ResolveMenuAction(
                label = "Sound Library",
                isChecked = state.editShowSoundLibrary,
                isDividerAfter = true,
                onSelect = { controller.updateUi { it.copy(editShowSoundLibrary = !it.editShowSoundLibrary) } }
            ),
            ResolveMenuAction(
                label = "Mixer",
                isChecked = state.editShowMixer,
                onSelect = { controller.updateUi { it.copy(editShowMixer = !it.editShowMixer) } }
            ),
            ResolveMenuAction(
                label = "Metadata",
                isChecked = state.editShowMetadata,
                onSelect = { controller.updateUi { it.copy(editShowMetadata = !it.editShowMetadata) } }
            ),
            ResolveMenuAction(
                label = "Inspector",
                isChecked = state.editShowInspector,
                onSelect = { controller.updateUi { it.copy(editShowInspector = !it.editShowInspector) } }
            )
        )
        ResolvePage.FUSION -> listOf(
            ResolveMenuAction(
                label = "Media Pool",
                isChecked = state.fusionShowMediaPool,
                onSelect = { controller.updateUi { it.copy(fusionShowMediaPool = !it.fusionShowMediaPool) } }
            ),
            ResolveMenuAction(
                label = "Effects Library",
                isChecked = state.fusionShowEffects,
                onSelect = { controller.updateUi { it.copy(fusionShowEffects = !it.fusionShowEffects) } }
            ),
            ResolveMenuAction(
                label = "Clips",
                isChecked = state.fusionShowClips,
                isDividerAfter = true,
                onSelect = { controller.updateUi { it.copy(fusionShowClips = !it.fusionShowClips) } }
            ),
            ResolveMenuAction(
                label = "Nodes",
                isChecked = state.fusionShowNodes,
                onSelect = { controller.updateUi { it.copy(fusionShowNodes = !it.fusionShowNodes) } }
            ),
            ResolveMenuAction(
                label = "Spline",
                isChecked = state.fusionShowSpline,
                onSelect = { controller.updateUi { it.copy(fusionShowSpline = !it.fusionShowSpline) } }
            ),
            ResolveMenuAction(
                label = "Keyframes",
                isChecked = state.fusionShowKeyframes,
                isDividerAfter = true,
                onSelect = { controller.updateUi { it.copy(fusionShowKeyframes = !it.fusionShowKeyframes) } }
            ),
            ResolveMenuAction(
                label = "Metadata",
                isChecked = state.fusionShowMetadata,
                onSelect = { controller.updateUi { it.copy(fusionShowMetadata = !it.fusionShowMetadata) } }
            ),
            ResolveMenuAction(
                label = "Inspector",
                isChecked = state.fusionShowInspector,
                onSelect = { controller.updateUi { it.copy(fusionShowInspector = !it.fusionShowInspector) } }
            )
        )
        ResolvePage.COLOR -> listOf(
            ResolveMenuAction(
                label = "Gallery",
                isChecked = state.colorShowGallery,
                onSelect = { controller.updateUi { it.copy(colorShowGallery = !it.colorShowGallery) } }
            ),
            ResolveMenuAction(
                label = "LUTs",
                isChecked = state.colorShowLuts,
                onSelect = { controller.updateUi { it.copy(colorShowLuts = !it.colorShowLuts) } }
            ),
            ResolveMenuAction(
                label = "Media Pool",
                isChecked = state.colorShowMediaPool,
                isDividerAfter = true,
                onSelect = { controller.updateUi { it.copy(colorShowMediaPool = !it.colorShowMediaPool) } }
            ),
            ResolveMenuAction(
                label = "Clips",
                isChecked = state.colorShowClips,
                onSelect = { controller.updateUi { it.copy(colorShowClips = !it.colorShowClips) } }
            ),
            ResolveMenuAction(
                label = "Timeline",
                isChecked = state.colorShowTimeline,
                onSelect = { controller.updateUi { it.copy(colorShowTimeline = !it.colorShowTimeline) } }
            ),
            ResolveMenuAction(
                label = "Nodes",
                isChecked = state.colorShowNodes,
                onSelect = { controller.updateUi { it.copy(colorShowNodes = !it.colorShowNodes) } }
            ),
            ResolveMenuAction(
                label = "Effects",
                isChecked = state.colorShowEffects,
                onSelect = { controller.updateUi { it.copy(colorShowEffects = !it.colorShowEffects) } }
            ),
            ResolveMenuAction(
                label = "Scopes",
                isChecked = state.colorRightPanelTab == "Scopes",
                onSelect = { controller.updateUi { it.copy(colorRightPanelTab = "Scopes") } }
            )
        )
        ResolvePage.FAIRLIGHT -> listOf(
            ResolveMenuAction(
                label = "Media Pool",
                isChecked = state.fairlightShowMediaPool,
                onSelect = { controller.updateUi { it.copy(fairlightShowMediaPool = !it.fairlightShowMediaPool) } }
            ),
            ResolveMenuAction(
                label = "Effects Library",
                isChecked = state.fairlightShowEffects,
                onSelect = { controller.updateUi { it.copy(fairlightShowEffects = !it.fairlightShowEffects) } }
            ),
            ResolveMenuAction(
                label = "Index",
                isChecked = state.fairlightShowIndex,
                onSelect = { controller.updateUi { it.copy(fairlightShowIndex = !it.fairlightShowIndex) } }
            ),
            ResolveMenuAction(
                label = "Sound Library",
                isChecked = state.fairlightShowSoundLibrary,
                onSelect = { controller.updateUi { it.copy(fairlightShowSoundLibrary = !it.fairlightShowSoundLibrary) } }
            ),
            ResolveMenuAction(
                label = "ADR",
                isChecked = state.fairlightShowAdr,
                isDividerAfter = true,
                onSelect = { controller.updateUi { it.copy(fairlightShowAdr = !it.fairlightShowAdr) } }
            ),
            ResolveMenuAction(
                label = "Meters",
                isChecked = state.fairlightShowMetersBridge,
                onSelect = { controller.updateUi { it.copy(fairlightShowMetersBridge = !it.fairlightShowMetersBridge) } }
            ),
            ResolveMenuAction(
                label = "Mixer",
                isChecked = state.fairlightShowMixer,
                onSelect = { controller.updateUi { it.copy(fairlightShowMixer = !it.fairlightShowMixer) } }
            ),
            ResolveMenuAction(
                label = "Inspector",
                isChecked = state.fairlightShowInspector,
                onSelect = { controller.updateUi { it.copy(fairlightShowInspector = !it.fairlightShowInspector) } }
            )
        )
        ResolvePage.DELIVER -> listOf(
            ResolveMenuAction(
                label = "Render Settings",
                isChecked = state.deliverShowRenderSettings,
                onSelect = { controller.updateUi { it.copy(deliverShowRenderSettings = !it.deliverShowRenderSettings) } }
            ),
            ResolveMenuAction(
                label = "Clips",
                isChecked = state.deliverShowClips,
                onSelect = { controller.updateUi { it.copy(deliverShowClips = !it.deliverShowClips) } }
            ),
            ResolveMenuAction(
                label = "Render Queue",
                isChecked = state.deliverShowRenderQueue,
                onSelect = { controller.updateUi { it.copy(deliverShowRenderQueue = !it.deliverShowRenderQueue) } }
            )
        )
    }
}

internal fun togglePageVisibility(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    page: ResolvePage
) {
    controller.updateUi { cur ->
        val nextSet = if (page in cur.visiblePages) {
            if (cur.visiblePages.size <= 1) cur.visiblePages else cur.visiblePages - page
        } else {
            cur.visiblePages + page
        }
        val nextCurrent = if (cur.currentPage in nextSet) {
            cur.currentPage
        } else {
            ResolvePage.entries.first { it in nextSet }
        }
        cur.copy(visiblePages = nextSet, currentPage = nextCurrent)
    }
}

internal fun applySpeedToSelectedClip(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    newSpeedPercent: Float,
    reverse: Boolean?
) {
    val tl = state.activeProject.activeTimeline ?: return
    val target = tl.clips.firstOrNull { it.id in state.selectedTimelineClipIds }
        ?: tl.clips.filter { it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
            .maxByOrNull { it.trackIndex }
        ?: return
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Changed '${target.name}' speed to ${newSpeedPercent.roundToInt()}%"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val retimed = TimelineEditEngine.retimeClip(
            timeline = curTl,
            clipId = target.id,
            newSpeedPercent = newSpeedPercent,
            reverseSpeed = reverse,
            rippleTimeline = state.currentPage == ResolvePage.CUT,
            retimeLinked = state.editLinkedSelection
        )
        val withControls = retimed.copy(
            clips = retimed.clips.map { c ->
                if (c.id == target.id) c.copy(showRetimeControls = true) else c
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) withControls else it })
    }
}

internal fun toggleFlagOnSelection(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    flagColor: String
) {
    val tlIds = state.selectedTimelineClipIds
    val mpIds = state.selectedMediaPoolItemIds
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Toggled $flagColor Flag") { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { item ->
                if (item.id !in mpIds) item
                else {
                    val nextFlags = if (flagColor in item.flags) item.flags - flagColor else item.flags + flagColor
                    item.copy(flags = nextFlags)
                }
            },
            timelines = proj.timelines.map { tl ->
                tl.copy(
                    clips = tl.clips.map { c ->
                        if (c.id !in tlIds) c
                        else {
                            val nextFlags = if (flagColor in c.flags) c.flags - flagColor else c.flags + flagColor
                            c.copy(flags = nextFlags)
                        }
                    }
                )
            }
        )
    }
}

internal fun clearFlagsOnSelection(state: ResolveWorkspaceState, controller: ResolveController) {
    val tlIds = state.selectedTimelineClipIds
    val mpIds = state.selectedMediaPoolItemIds
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Cleared Clip Flags") { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { if (it.id in mpIds) it.copy(flags = emptyList()) else it },
            timelines = proj.timelines.map { tl ->
                tl.copy(clips = tl.clips.map { if (it.id in tlIds) it.copy(flags = emptyList()) else it })
            }
        )
    }
}

internal fun bladeAtPlayhead(state: ResolveWorkspaceState, controller: ResolveController) {
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Split clip at Playhead") { proj ->
        val tl = proj.activeTimeline ?: return@mutateProject proj
        val effectiveSelectedIds = if (state.editLinkedSelection && state.selectedTimelineClipIds.isNotEmpty()) {
            val linked = tl.clips
                .filter { c ->
                    c.id in state.selectedTimelineClipIds ||
                        (c.linkedClipId != null && c.linkedClipId in state.selectedTimelineClipIds)
                }
                .flatMap { c -> listOfNotNull(c.id, c.linkedClipId) }
                .toSet()
            state.selectedTimelineClipIds + linked
        } else {
            state.selectedTimelineClipIds
        }
        val updatedTl = TimelineEditEngine.bladeSplitAtFrame(
            timeline = tl,
            frame = tl.playheadFrame,
            selectedClipIds = effectiveSelectedIds
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it })
    }
}

internal fun stepMulticamAngle(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    delta: Int
) {
    val projSnap = state.activeProject
    val tlSnap = projSnap.activeTimeline ?: return
    val ph = tlSnap.playheadFrame
    val mcMediaIds = projSnap.mediaPool
        .filter { it.type == MediaItemType.MULTICAM_CLIP && it.multicamAngles.isNotEmpty() }
        .map { it.id }
        .toSet()

    val targetClip = tlSnap.clips
        .filter { it.enabled && ph in it.recordStartFrame until it.recordEndFrame && it.mediaPoolItemId in mcMediaIds }
        .sortedWith(compareByDescending<TimelineClip> { it.trackType == TrackType.VIDEO }.thenByDescending { it.trackIndex })
        .firstOrNull()
        ?: tlSnap.clips.firstOrNull { it.id in state.selectedTimelineClipIds && it.mediaPoolItemId in mcMediaIds }
        ?: tlSnap.clips.firstOrNull { ph in it.recordStartFrame until it.recordEndFrame }
        ?: return

    val mcMedia = targetClip.mediaPoolItemId?.let { mid -> projSnap.mediaPool.firstOrNull { it.id == mid } }
    val angleCount = mcMedia?.multicamAngles
        ?.map { it.angleIndex }
        ?.distinct()
        ?.size
        ?.takeIf { it > 0 }
        ?: 4

    val curAngle = if (state.multicamSwitchMode == MediaDragInsertMode.AUDIO_ONLY) {
        val mate = targetClip.linkedClipId?.let { lid -> tlSnap.clips.firstOrNull { it.id == lid } }
        (targetClip.takeIf { it.trackType == TrackType.AUDIO } ?: mate ?: targetClip).activeMulticamAudioAngle
    } else {
        val mate = targetClip.linkedClipId?.let { lid -> tlSnap.clips.firstOrNull { it.id == lid } }
        (targetClip.takeIf { it.trackType == TrackType.VIDEO } ?: mate ?: targetClip).activeMulticamVideoAngle
    }
    val nextIdx = ((curAngle + delta) % angleCount + angleCount) % angleCount
    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, nextIdx + 1, cutAtPlayhead = false)
}

internal fun flattenSelectedMulticamClips(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val projSnap = state.activeProject
    val tlSnap = projSnap.activeTimeline ?: return
    val multicamMediaIds = projSnap.mediaPool
        .filter { it.type == MediaItemType.MULTICAM_CLIP && it.multicamAngles.isNotEmpty() }
        .map { it.id }
        .toSet()
    if (multicamMediaIds.isEmpty()) {
        controller.updateUi { it.copy(statusBannerMessage = "No Multicam Clips found in project") }
        return
    }

    val selectedMcIds = tlSnap.clips
        .filter { it.id in state.selectedTimelineClipIds && it.mediaPoolItemId in multicamMediaIds }
        .map { it.id }
        .toSet()
    val targetIds = selectedMcIds.ifEmpty {
        val underPlayhead = tlSnap.clips
            .filter {
                it.enabled &&
                    it.mediaPoolItemId in multicamMediaIds &&
                    tlSnap.playheadFrame in it.recordStartFrame until it.recordEndFrame
            }
            .sortedWith(
                compareBy<TimelineClip> { if (it.trackType == TrackType.VIDEO) 0 else 1 }
                    .thenByDescending { it.trackIndex }
            )
            .firstOrNull()
        setOfNotNull(underPlayhead?.id)
    }

    if (targetIds.isEmpty()) {
        controller.updateUi { it.copy(statusBannerMessage = "Select a Multicam Clip on the timeline to flatten") }
        return
    }

    controller.mutateProject(
        domain = UndoStackDomain.TIMELINE_EDITORIAL,
        bannerMessage = "Flattened Multicam Clip"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updatedTl = TimelineEditEngine.flattenMulticamClips(
            timeline = curTl,
            mediaPool = proj.mediaPool,
            clipIds = targetIds,
            projectTimelines = proj.timelines
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

internal fun disableOccludedVideoClips(controller: ResolveController) {
    var disabledCount = 0
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Disabled unused occluded video clips") { proj ->
        val tl = proj.activeTimeline ?: return@mutateProject proj
        val enabledTrackIndices = tl.tracks
            .filter { it.type == TrackType.VIDEO && it.isEnabled }
            .map { it.index }
            .toSet()
        val videoClips = tl.clips.filter { it.trackType == TrackType.VIDEO && it.enabled && it.trackIndex in enabledTrackIndices }
        val updatedClips = tl.clips.map { clip ->
            if (clip.trackType != TrackType.VIDEO || !clip.enabled) return@map clip
            val fullyCoveredAbove = videoClips.any { upper ->
                upper.id != clip.id &&
                    upper.trackIndex > clip.trackIndex &&
                    upper.properties.opacity >= 99.5f &&
                    upper.recordStartFrame <= clip.recordStartFrame &&
                    upper.recordEndFrame >= clip.recordEndFrame
            }
            if (fullyCoveredAbove) {
                disabledCount++
                clip.copy(enabled = false)
            } else clip
        }
        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) tl.copy(clips = updatedClips) else it })
    }
    if (disabledCount == 0) {
        controller.updateUi { it.copy(statusBannerMessage = "Clean Up Video Tracks: No occluded video clips found") }
    }
}

internal fun deleteSelectedClips(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    rippleDelete: Boolean = false
) {
    ResolveEditorialActions.dispatchPageAwareDelete(
        state = state,
        controller = controller,
        ripple = rippleDelete
    )
}

internal fun deleteTimelineGaps(controller: ResolveController) {
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Deleted Timeline Gaps") { proj ->
        val tl = proj.activeTimeline ?: return@mutateProject proj
        val updatedTl = TimelineEditEngine.deleteAllTimelineGaps(tl)
        proj.copy(timelines = proj.timelines.map { if (it.id == tl.id) updatedTl else it })
    }
}

internal fun trimSelectedAudioClipLevels(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    deltaDb: Float
) {
    val tl = state.activeProject.activeTimeline ?: return
    val baseSelected = state.selectedTimelineClipIds
    val targetIds = buildSet {
        tl.clips.forEach { clip ->
            if (clip.id in baseSelected) {
                add(clip.id)
                clip.linkedClipId?.let { add(it) }
            }
        }
        if (isEmpty()) {
            tl.clips.filter { it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                .forEach { c ->
                    add(c.id)
                    c.linkedClipId?.let { add(it) }
                }
        }
    }
    if (targetIds.isEmpty()) return
    val signLabel = if (deltaDb >= 0f) "+${deltaDb.roundToInt()} dB" else "${deltaDb.roundToInt()} dB"
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Trimmed Audio Levels ($signLabel)"
    ) { proj ->
        val curTl = proj.activeTimeline ?: return@mutateProject proj
        val updatedTl = curTl.copy(
            clips = curTl.clips.map { clip ->
                if (clip.id in targetIds) {
                    val nextVol = (clip.properties.audioVolumeDb + deltaDb).coerceIn(-100f, 30f)
                    clip.copy(properties = clip.properties.copy(audioVolumeDb = nextVol))
                } else clip
            }
        )
        proj.copy(timelines = proj.timelines.map { if (it.id == curTl.id) updatedTl else it })
    }
}

internal fun autoBalanceSelectedClips(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    ResolveEditorialActions.autoBalanceSelectedClips(state, controller)
}

internal fun clearSelectedAudioTranscriptions(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val projSnap = state.activeProject
    val tl = projSnap.activeTimeline
    val targetMediaIds = buildSet {
        addAll(state.selectedMediaPoolItemIds)
        tl?.clips?.filter { it.id in state.selectedTimelineClipIds }?.mapNotNullTo(this) { it.mediaPoolItemId }
        if (isEmpty()) {
            state.sourceViewerMediaId?.let { add(it) }
            projSnap.mediaPool.filter { it.transcription != null }.mapTo(this) { it.id }
        }
    }
    if (targetMediaIds.isEmpty()) return
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Cleared Audio Transcription"
    ) { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { item ->
                if (item.id in targetMediaIds) item.copy(transcription = null) else item
            }
        )
    }
}

internal fun addTrackToActiveTimeline(
    controller: ResolveController,
    type: TrackType,
    audioFormat: String = "2.0"
) {
    val fmtSuffix = if (type == TrackType.AUDIO) " ($audioFormat)" else ""
    controller.mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Added ${type.name.lowercase().replaceFirstChar { it.uppercase() }} track$fmtSuffix"
    ) { proj ->
        val tl = proj.activeTimeline ?: return@mutateProject proj
        val nextIndex = (tl.tracks.filter { it.type == type }.maxOfOrNull { it.index } ?: 0) + 1
        val prefix = when (type) {
            TrackType.VIDEO -> "v"
            TrackType.AUDIO -> "a"
            TrackType.SUBTITLE -> "st"
        }
        val label = when (type) {
            TrackType.VIDEO -> "Video $nextIndex"
            TrackType.AUDIO -> "Audio $nextIndex"
            TrackType.SUBTITLE -> "Subtitle $nextIndex"
        }
        // Only 1 Subtitle track enabled at a time
        val updatedExisting = if (type == TrackType.SUBTITLE) {
            tl.tracks.map { if (it.type == TrackType.SUBTITLE) it.copy(isEnabled = false) else it }
        } else {
            tl.tracks
        }
        val newTrack = TimelineTrack(
            id = "$prefix$nextIndex",
            type = type,
            index = nextIndex,
            name = label,
            isEnabled = true,
            audioFormat = if (type == TrackType.AUDIO) audioFormat else "2.0"
        )
        val updatedStrips = if (type == TrackType.AUDIO) {
            proj.fairlightStrips + FairlightChannelStrip(
                id = "strip_$prefix$nextIndex",
                targetTrackOrBusId = "$prefix$nextIndex",
                label = label,
                isBus = false,
                busFormat = audioFormat
            )
        } else proj.fairlightStrips
        proj.copy(
            timelines = proj.timelines.map { if (it.id == tl.id) it.copy(tracks = updatedExisting + newTrack) else it },
            fairlightStrips = updatedStrips
        )
    }
}

/**
 * Non-destructive Clip Color setter: updates `clipColor` on selected Media Pool & Timeline clips
 * while strictly preserving custom `name`!
 *
 * 【日本語】選択中のメディアプール項目およびタイムラインクリップのカスタム名を保持したまま `clipColor` のみを非破壊更新します。
 */
internal fun setSelectedClipColor(state: ResolveWorkspaceState, controller: ResolveController, colorName: String) {
    val tlClipIds = state.selectedTimelineClipIds
    val mpIds = state.selectedMediaPoolItemIds
    val label = colorName.ifBlank { "Default" }
    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Set Clip Color: $label") { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { if (it.id in mpIds) it.copy(clipColor = colorName) else it },
            timelines = proj.timelines.map { tl ->
                tl.copy(clips = tl.clips.map { if (it.id in tlClipIds) it.copy(clipColor = colorName) else it })
            }
        )
    }
}

internal fun appendFusionNodeToActiveClip(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    nodeType: FusionNodeType
) {
    val clipId = FusionFlowEngine.resolveActiveFusionClip(
        state.activeProject.activeTimeline,
        state.selectedTimelineClipIds
    )?.id ?: return
    controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Inserted ${nodeType.label} into Node Flow") { proj ->
        val resH = proj.settings.timelineResolutionHeight.coerceAtLeast(1)
        val resW = proj.settings.timelineResolutionWidth.coerceAtLeast(1)
        proj.copy(
            timelines = proj.timelines.map { tl ->
                tl.copy(
                    clips = tl.clips.map { clip ->
                        if (clip.id != clipId) return@map clip
                        val nextComp = FusionFlowEngine.insertQuickToolNode(
                            comp = clip.fusionComposition,
                            type = nodeType
                        )
                        val nextProps = if (clip.generatorType.equals("Text+", ignoreCase = true)) {
                            FusionFlowEngine.syncFusionTextPlusToClipProps(nextComp, clip.properties, resH, resW)
                        } else {
                            clip.properties
                        }
                        clip.copy(
                            fusionComposition = nextComp,
                            properties = nextProps
                        )
                    }
                )
            }
        )
    }
}

internal fun setTimelineOutputBlanking(controller: ResolveController, ratio: Float) {
    val label = if (ratio <= 0.1f) "Off" else "%.2f:1".format(Locale.US, ratio)
    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO, "Output Blanking set to $label") { proj ->
        val tlId = proj.activeTimeline?.id ?: return@mutateProject proj
        proj.copy(
            timelines = proj.timelines.map { tl ->
                if (tl.id == tlId) tl.copy(outputBlankingRatio = ratio) else tl
            }
        )
    }
}

/**
 * BookCut Studio Bottom Page Switcher Bar (`#17181A`):
 * - Honors `state.showPageNavigation`, `state.visiblePages`, and `state.pageNavIconsAndLabels` (`Icons and Labels` `37dp` vs `Icons Only` `28dp`).
 * - Right-click (`desktopContextMenu`) or Options button opens context menu with `Show Page Navigation`, `Icons Only`, `Icons and Labels`, and visibility checkmarks for all 8 pages.
 *
 * 【日本語】
 * BookCut Studio 下部8ページ切り替えスイッチャーバー（`#17181A`）。
 * 「アイコンとラベル（`37dp`）」「アイコンのみ（`28dp`）」の表示切替および各ページの表示／非表示カスタマイズ、右クリックメニューに対応します。
 */
@Composable
fun ResolveBottomPageSwitcher(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val showNestedBreadcrumbBar = state.timelineStackBreadcrumbs.isNotEmpty() &&
        state.currentPage in setOf(ResolvePage.CUT, ResolvePage.COLOR, ResolvePage.FAIRLIGHT, ResolvePage.FUSION)
    if (!state.showPageNavigation && !showNestedBreadcrumbBar) return

    val isJa = LocalResolveUiLang.current.isJa || ResolveI18n.isJapanese(state.userPreferences.uiLanguage)
    var showContextMenu by remember { mutableStateOf(false) }
    val showLabels = state.pageNavIconsAndLabels
    val barHeight = if (showLabels) 37.dp else 28.dp
    val pillWidth = if (showLabels) 88.dp else 52.dp
    val visibleOrderedPages = remember(state.visiblePages) {
        ResolvePage.entries.filter { it in state.visiblePages }.ifEmpty { ResolvePage.entries }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (showNestedBreadcrumbBar) {
            val project = state.activeProject
            val activeTimelineName = project.activeTimeline?.name ?: "Nested Timeline"
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(Color(0xFF1F222A))
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Layers,
                    contentDescription = "Nested Timeline Stack",
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier.size(12.dp)
                )
                state.timelineStackBreadcrumbs.forEach { parentTlId ->
                    val parentName = project.timelines.firstOrNull { it.id == parentTlId }?.name ?: "Parent Timeline"
                    Text(
                        text = parentName,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = ResolveColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable {
                            ResolveEditorialActions.closeNestedTimelineToBreadcrumb(state, controller, parentTlId)
                        }
                    )
                    Text("›", fontSize = 11.sp, color = ResolveColors.TextMuted)
                }
                Text(
                    text = activeTimelineName,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.CoralRed,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.weight(1f))
                ResolvePillButton(
                    text = "← Back to Parent Timeline",
                    height = 17.dp,
                    onClick = {
                        ResolveEditorialActions.closeNestedTimelineToBreadcrumb(
                            state,
                            controller,
                            state.timelineStackBreadcrumbs.lastOrNull()
                        )
                    }
                )
            }
        }
        if (state.showPageNavigation) {
            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .background(ResolveColors.GlobalBarBg)
                .desktopContextMenu { showContextMenu = true }
                .padding(horizontal = 14.dp)
        ) {
            // Left Branding
            Row(
                modifier = Modifier.align(Alignment.CenterStart),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ResolveLogoEmblem(modifier = Modifier.size(if (showLabels) 16.dp else 14.dp))
                Text(
                    text = "BookCut Studio",
                    fontSize = if (showLabels) 11.sp else 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextSecondary,
                    maxLines = 1
                )
            }

            // Center Visible Pages Switcher
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleOrderedPages.forEach { page ->
                    val isActive = state.currentPage == page
                    val interactionSource = remember { MutableInteractionSource() }
                    val isHovered by interactionSource.collectIsHoveredAsState()

                    Box(
                        modifier = Modifier
                            .width(pillWidth)
                            .fillMaxHeight()
                            .background(
                                when {
                                    isActive -> ResolveColors.PureBlack
                                    isHovered -> Color(0x14FFFFFF)
                                    else -> Color.Transparent
                                }
                            )
                            .hoverable(interactionSource)
                            .desktopContextMenu { showContextMenu = true }
                            .clickable {
                                if (state.colorShowLightbox) {
                                    controller.updateUi { it.copy(colorShowLightbox = false) }
                                }
                                controller.switchPage(page)
                            }
                    ) {
                        if (showLabels) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(bottom = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                ResolvePageGlyph(
                                    page = page,
                                    active = isActive,
                                    hovered = isHovered
                                )
                                Text(
                                    text = ResolveI18n.tr(page.displayName, isJa),
                                    fontSize = 10.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    color = when {
                                        isActive -> ResolveColors.TextPrimary
                                        isHovered -> ResolveColors.TextSecondary
                                        else -> ResolveColors.TextMuted
                                    },
                                    maxLines = 1
                                )
                            }
                        } else {
                            Box(modifier = Modifier.align(Alignment.Center)) {
                                ResolvePlainTooltip(tooltip = ResolveI18n.tr(page.displayName, isJa)) {
                                    ResolvePageGlyph(
                                        page = page,
                                        active = isActive,
                                        hovered = isHovered
                                    )
                                }
                            }
                        }

                        if (isActive) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(ResolveColors.CoralRed)
                            )
                        }
                    }
                }
            }

            // Right Global Modal Triggers + Context Menu Trigger
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.colorShowLightbox && state.currentPage == ResolvePage.COLOR) {
                    ResolvePillButton(
                        text = "Exit Lightbox",
                        onClick = { controller.updateUi { it.copy(colorShowLightbox = false) } },
                        isPrimaryAccent = true,
                        height = 22.dp
                    )
                }

                if (state.viewerFullPageMode) {
                    ResolvePillButton(
                        text = "Exit Full Page (Shift+F)",
                        onClick = { ResolveEditorialActions.toggleFullPageViewer(state, controller) },
                        isPrimaryAccent = true,
                        height = 22.dp
                    )
                }

                ResolvePlainTooltip(tooltip = ResolveI18n.tr("Extras Download Manager", isJa)) {
                    IconButton(
                        onClick = { controller.updateUi { it.copy(showExtrasDownloadManagerDialog = true) } },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Extras Download Manager",
                            tint = if (state.showExtrasDownloadManagerDialog) ResolveColors.CoralRed else ResolveColors.TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                ResolvePlainTooltip(tooltip = "${ResolveI18n.tr("Project Manager", isJa)} (Shift+1)") {
                    IconButton(
                        onClick = { controller.updateUi { it.copy(showProjectManager = true) } },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Home,
                            contentDescription = "Project Manager",
                            tint = if (state.showProjectManager) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                ResolvePlainTooltip(tooltip = "${ResolveI18n.tr("Project Settings", isJa)} (Shift+9)") {
                    IconButton(
                        onClick = { controller.updateUi { it.copy(showProjectSettings = true) } },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Project Settings",
                            tint = if (state.showProjectSettings) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Box {
                    ResolvePlainTooltip(tooltip = "Page Navigation Options") {
                        IconButton(
                            onClick = { showContextMenu = true },
                            modifier = Modifier.size(22.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Page Switcher Menu",
                                tint = ResolveColors.TextMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showContextMenu,
                        onDismissRequest = { showContextMenu = false },
                        modifier = Modifier
                            .widthIn(min = 210.dp)
                            .background(ResolveColors.PanelHeaderBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    ) {
                        ResolveMenuPanelContent(
                            items = buildList {
                                add(
                                    ResolveMenuAction(
                                        label = "Show Page Navigation",
                                        isChecked = state.showPageNavigation,
                                        isDividerAfter = true,
                                        onSelect = {
                                            controller.updateUi { it.copy(showPageNavigation = !it.showPageNavigation) }
                                        }
                                    )
                                )
                                add(
                                    ResolveMenuAction(
                                        label = "Icons Only",
                                        isChecked = !state.pageNavIconsAndLabels,
                                        onSelect = {
                                            controller.updateUi { it.copy(pageNavIconsAndLabels = false) }
                                        }
                                    )
                                )
                                add(
                                    ResolveMenuAction(
                                        label = "Icons and Labels",
                                        isChecked = state.pageNavIconsAndLabels,
                                        isDividerAfter = true,
                                        onSelect = {
                                            controller.updateUi { it.copy(pageNavIconsAndLabels = true) }
                                        }
                                    )
                                )
                                ResolvePage.entries.forEach { page ->
                                    add(
                                        ResolveMenuAction(
                                            label = page.displayName,
                                            isChecked = page in state.visiblePages,
                                            onSelect = { togglePageVisibility(state, controller, page) }
                                        )
                                    )
                                }
                            },
                            onDismissAll = { showContextMenu = false }
                        )
                    }
                }
            }
        }
        }
    }
}

/**
 * Custom crisp vector glyphs rendered on `Canvas` for the 8 BookCut Studio workspace page icons.
 *
 * 【日本語】全8ワークスペースページ用に `Canvas` 上でシャープに描画されるカスタムベクターアイコン。
 */
@Composable
private fun ResolvePageGlyph(
    page: ResolvePage,
    active: Boolean,
    hovered: Boolean
) {
    val baseTint = when {
        active -> ResolveColors.TextPrimary
        hovered -> ResolveColors.TextSecondary
        else -> ResolveColors.TextMuted
    }
    Canvas(modifier = Modifier.size(15.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.35f, cap = StrokeCap.Round)
        when (page) {
            ResolvePage.MEDIA -> {
                drawRoundRect(
                    color = baseTint,
                    topLeft = Offset(w * 0.12f, h * 0.18f),
                    size = Size(w * 0.76f, h * 0.64f),
                    cornerRadius = CornerRadius(2f, 2f),
                    style = stroke
                )
                drawLine(baseTint, Offset(w * 0.32f, h * 0.18f), Offset(w * 0.32f, h * 0.82f), strokeWidth = 1.2f)
                drawLine(baseTint, Offset(w * 0.68f, h * 0.18f), Offset(w * 0.68f, h * 0.82f), strokeWidth = 1.2f)
                if (active) {
                    drawCircle(ResolveColors.CoralRed, radius = w * 0.10f, center = Offset(w * 0.50f, h * 0.50f))
                }
            }
            ResolvePage.PHOTO -> {
                drawRoundRect(
                    color = baseTint,
                    topLeft = Offset(w * 0.10f, h * 0.28f),
                    size = Size(w * 0.80f, h * 0.56f),
                    cornerRadius = CornerRadius(2.5f, 2.5f),
                    style = stroke
                )
                drawLine(baseTint, Offset(w * 0.34f, h * 0.20f), Offset(w * 0.54f, h * 0.20f), strokeWidth = 1.5f)
                if (active) {
                    val lensCenter = Offset(w * 0.50f, h * 0.56f)
                    val r = w * 0.17f
                    drawArc(Color(0xFFEE5340), -90f, 120f, false, Offset(lensCenter.x - r, lensCenter.y - r), Size(r * 2, r * 2), style = Stroke(1.8f))
                    drawArc(Color(0xFF3AD29F), 30f, 120f, false, Offset(lensCenter.x - r, lensCenter.y - r), Size(r * 2, r * 2), style = Stroke(1.8f))
                    drawArc(Color(0xFF3DA5F5), 150f, 120f, false, Offset(lensCenter.x - r, lensCenter.y - r), Size(r * 2, r * 2), style = Stroke(1.8f))
                } else {
                    drawCircle(baseTint, radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.56f), style = stroke)
                }
                drawCircle(if (active) Color(0xFFF8CD1C) else baseTint, radius = 1.3f, center = Offset(w * 0.82f, h * 0.16f))
            }
            ResolvePage.CUT -> {
                drawRoundRect(
                    color = baseTint,
                    topLeft = Offset(w * 0.12f, h * 0.25f),
                    size = Size(w * 0.76f, h * 0.52f),
                    cornerRadius = CornerRadius(2f, 2f),
                    style = stroke
                )
                drawLine(
                    color = if (active) ResolveColors.CoralRed else baseTint,
                    start = Offset(w * 0.62f, h * 0.12f),
                    end = Offset(w * 0.38f, h * 0.88f),
                    strokeWidth = 1.7f
                )
            }
            ResolvePage.EDIT -> {
                drawLine(baseTint, Offset(w * 0.12f, h * 0.30f), Offset(w * 0.88f, h * 0.30f), strokeWidth = 1.8f)
                drawLine(baseTint, Offset(w * 0.12f, h * 0.52f), Offset(w * 0.88f, h * 0.52f), strokeWidth = 1.8f)
                drawLine(baseTint, Offset(w * 0.12f, h * 0.74f), Offset(w * 0.88f, h * 0.74f), strokeWidth = 1.8f)
                drawLine(
                    color = if (active) ResolveColors.CoralRed else baseTint,
                    start = Offset(w * 0.50f, h * 0.12f),
                    end = Offset(w * 0.50f, h * 0.88f),
                    strokeWidth = 1.6f
                )
            }
            ResolvePage.FUSION -> {
                drawLine(baseTint, Offset(w * 0.18f, h * 0.82f), Offset(w * 0.72f, h * 0.28f), strokeWidth = 1.8f)
                val starColor = if (active) Color(0xFFF8CD1C) else baseTint
                drawCircle(starColor, radius = 1.6f, center = Offset(w * 0.80f, h * 0.20f))
                drawCircle(starColor, radius = 1.3f, center = Offset(w * 0.54f, h * 0.18f))
                drawCircle(starColor, radius = 1.3f, center = Offset(w * 0.84f, h * 0.46f))
            }
            ResolvePage.COLOR -> {
                val cx = w * 0.50f
                val cy = h * 0.50f
                val ringColors = listOf(
                    Color(0xFFEE5340), Color(0xFFF8CD1C), Color(0xFF3AD29F),
                    Color(0xFF3DA5F5), Color(0xFF9B59B6), Color(0xFFE968B0)
                )
                drawCircle(baseTint, radius = 1.6f, center = Offset(cx, cy))
                for (i in 0 until 6) {
                    val rad = Math.toRadians((i * 60 - 90).toDouble())
                    val dotColor = if (active) ringColors[i] else baseTint
                    drawCircle(
                        color = dotColor,
                        radius = 1.65f,
                        center = Offset(cx + (w * 0.30f * cos(rad)).toFloat(), cy + (h * 0.30f * sin(rad)).toFloat())
                    )
                }
            }
            ResolvePage.FAIRLIGHT -> {
                val noteColor = if (active) Color(0xFF43C667) else baseTint
                drawLine(baseTint, Offset(w * 0.34f, h * 0.24f), Offset(w * 0.78f, h * 0.16f), strokeWidth = 1.8f)
                drawLine(baseTint, Offset(w * 0.34f, h * 0.24f), Offset(w * 0.34f, h * 0.72f), strokeWidth = 1.4f)
                drawLine(baseTint, Offset(w * 0.78f, h * 0.16f), Offset(w * 0.78f, h * 0.66f), strokeWidth = 1.4f)
                drawCircle(noteColor, radius = 2.3f, center = Offset(w * 0.27f, h * 0.74f))
                drawCircle(noteColor, radius = 2.3f, center = Offset(w * 0.71f, h * 0.68f))
            }
            ResolvePage.DELIVER -> {
                val rocketColor = if (active) Color(0xFF6893AA) else baseTint
                val p = Path().apply {
                    moveTo(w * 0.82f, h * 0.18f)
                    lineTo(w * 0.56f, h * 0.26f)
                    lineTo(w * 0.24f, h * 0.58f)
                    lineTo(w * 0.42f, h * 0.76f)
                    lineTo(w * 0.74f, h * 0.44f)
                    close()
                }
                drawPath(p, color = rocketColor, style = stroke)
                drawLine(
                    color = if (active) ResolveColors.CoralRed else baseTint,
                    start = Offset(w * 0.26f, h * 0.74f),
                    end = Offset(w * 0.14f, h * 0.86f),
                    strokeWidth = 1.6f
                )
            }
        }
    }
}
