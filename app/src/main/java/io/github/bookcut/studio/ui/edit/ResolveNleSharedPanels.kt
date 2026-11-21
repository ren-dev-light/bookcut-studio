/**
 * BookCut Studio — Shared 6-Tab NLE Editorial Inspector Shell & Primary `"Video"` / `"Caption"` Tab
 * (`ResolveNleSharedPanels.kt`).
 *
 * Implements [ResolveNleInspectorPanel], shared between the Edit Page and Cut Page:
 * - Resolves single/multi-clip selections, edit-point transition targets, and linked Video/Audio clip pairs.
 * - Synchronizes `Text+` typography edits into the underlying node composition (`syncClipIfTextPlus`).
 * - Hosts Full-Clip Inspector Presets (`Presets ▾`), the 6-tab switcher (`Video`/`Caption`, `Audio`,
 *   `Effects`, `Transition`, `Image`, `File`), and the complete `"Video"` tab (`Caption | Track` dual-mode
 *   Subtitle styling with broadcast CPS counter, Rich Title / Japanese 5-element Telop typography,
 *   OGraf graphic controls, Transform with ganged X/Y keyframes, Cropping, Dynamic Zoom, 32-mode Composite
 *   & Opacity, Speed Change retiming, Stabilization, and Lens Correction), delegating secondary tabs to
 *   [NleInspectorSecondaryTabsContent].
 *
 * 【日本語概要】
 * BookCut Studio — エディット／カット共通 6タブNLE編集インスペクタ本体＆「ビデオ／キャプション」タブ (`ResolveNleSharedPanels.kt`)。
 * エディットページとカットページで共有される [ResolveNleInspectorPanel] を実装します：
 * - 単一／複数クリップ選択、編集点トランジション対象、およびリンクされた映像・音声ペアの自動解決。
 * - `Text+` タイトル属性と内部コンポジションノードの自動同期、およびクリップ全体プリセット (`Presets ▾`) の保存・適用。
 * - 「ビデオ」タブ（字幕の `Caption | Track` 2モード編集＋CPS文字数計測、リッチタイトル／日本語5層テロップ組版、
 *   OGrafグラフィック制御、キーフレーム連動トランスフォーム、クロップ、ダイナミックズーム、全32種コンポジット合成モード、
 *   速度変更リタイム、スタビライズ、レンズ補正）を描画し、他5タブを [NleInspectorSecondaryTabsContent] へ委譲します。
 */

package io.github.bookcut.studio.ui.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.viewer.ResolveStereoPeakMeter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Full 6-tab Editorial Inspector (`Video`, `Audio`, `Effects`, `Transition`, `Image`, `File`)
 * shared between the Edit Page and Cut Page.
 *
 * 【日本語】エディットページとカットページで共有される6タブ統合インスペクタ（ビデオ／オーディオ／エフェクト／トランジション／イメージ／ファイル）。
 */
@Composable
fun ResolveNleInspectorPanel(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    activeTab: String,
    onSelectTab: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val tlW = (if (timeline?.useCustomSettings == true) timeline.customWidth else project.settings.timelineResolutionWidth).coerceAtLeast(16)
    val tlH = (if (timeline?.useCustomSettings == true) timeline.customHeight else project.settings.timelineResolutionHeight).coerceAtLeast(16)

    val selectedClip: TimelineClip? = remember(timeline, state.selectedTimelineClipIds, state.selectedEditPoint) {
        if (timeline == null) return@remember null
        val selectedIds = state.selectedTimelineClipIds
        val fromClips = timeline.clips.firstOrNull { it.id in selectedIds && it.trackType == TrackType.SUBTITLE && selectedIds.size == 1 }
            ?: timeline.clips.firstOrNull { it.id in selectedIds && it.trackType == TrackType.VIDEO }
            ?: timeline.clips.firstOrNull { it.id in selectedIds }
        if (fromClips != null) return@remember fromClips

        val ep = state.selectedEditPoint ?: return@remember null
        val inClip = ep.incomingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
        val outClip = ep.outgoingClipId?.let { id -> timeline.clips.firstOrNull { it.id == id } }
        when {
            inClip?.startTransition != null -> inClip
            outClip?.endTransition != null -> outClip
            ep.side == EditPointSide.OUTGOING -> outClip ?: inClip
            else -> inClip ?: outClip
        }
    }

    // When a VIDEO clip is selected and Audio tab is open, resolve its linked AUDIO clip so Gain/Pan/Fades/Normalize affect real audio!
    val linkedAudioClip: TimelineClip? = remember(timeline, selectedClip) {
        if (timeline == null || selectedClip == null) null
        else if (selectedClip.trackType == TrackType.AUDIO) selectedClip
        else selectedClip.linkedClipId?.let { lid ->
            timeline.clips.firstOrNull { it.id == lid && it.trackType == TrackType.AUDIO }
        }
    }

    val selectedVideoClip: TimelineClip? = remember(timeline, selectedClip) {
        if (timeline == null || selectedClip == null) null
        else if (selectedClip.trackType == TrackType.VIDEO) selectedClip
        else selectedClip.linkedClipId?.let { lid ->
            timeline.clips.firstOrNull { it.id == lid && it.trackType == TrackType.VIDEO }
        }
    }

    val mediaItem: MediaPoolItem? = remember(project.mediaPool, selectedClip, state.selectedMediaPoolItemIds) {
        if (selectedClip?.mediaPoolItemId != null) {
            project.mediaPool.firstOrNull { it.id == selectedClip.mediaPoolItemId }
        } else if (selectedClip == null) {
            project.mediaPool.firstOrNull { it.id in state.selectedMediaPoolItemIds }
        } else null
    }

    fun activeSelectedClipIds(): Set<String> {
        val primaryId = selectedClip?.id ?: return emptySet()
        return if (state.selectedTimelineClipIds.size > 1 && primaryId in state.selectedTimelineClipIds) {
            state.selectedTimelineClipIds
        } else {
            setOf(primaryId)
        }
    }

    fun activeAudioTargetIds(): Set<String> {
        val baseIds = activeSelectedClipIds()
        if (baseIds.isEmpty()) return emptySet()
        val tlClips = timeline?.clips.orEmpty()
        val linkedPartnerIds = tlClips
            .filter { it.id in baseIds }
            .mapNotNull { it.linkedClipId }
        return baseIds + linkedPartnerIds + setOfNotNull(linkedAudioClip?.id)
    }

    fun syncClipIfTextPlus(before: TimelineClip, after: TimelineClip, proj: ResolveProject): TimelineClip {
        if (!after.generatorType.equals("Text+", ignoreCase = true) || after.properties == before.properties) {
            return after
        }
        // Keep Text+ normalized size anchored to 1080f (`fontSize / 1080f`) across all timeline resolutions.
        return after.copy(
            fusionComposition = FusionFlowEngine.syncClipPropsToFusionTextPlus(
                after.properties,
                after.fusionComposition,
                1080,
                1920
            )
        )
    }

    fun mutateSelectedClip(
        banner: String? = null,
        mutator: (TimelineClip) -> TimelineClip
    ) {
        val targetIds = activeSelectedClipIds()
        if (targetIds.isEmpty()) return
        val tlId = timeline?.id ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, banner) { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != tlId) tl else tl.copy(
                        clips = tl.clips.map { c ->
                            if (c.id in targetIds) syncClipIfTextPlus(c, mutator(c), proj) else c
                        }
                    )
                }
            )
        }
    }

    fun mutateProps(mutator: (TimelineClipProperties) -> TimelineClipProperties) {
        mutateSelectedClip { c -> c.copy(properties = mutator(c.properties)) }
    }

    fun mutateSelectedVideoClip(
        banner: String? = null,
        mutator: (TimelineClip) -> TimelineClip
    ) {
        val tlClips = timeline?.clips.orEmpty()
        val videoIds = (activeSelectedClipIds() + setOfNotNull(selectedVideoClip?.id))
            .filter { id -> tlClips.any { it.id == id && it.trackType == TrackType.VIDEO } }
            .toSet()
        if (videoIds.isEmpty()) return
        val tlId = timeline?.id ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, banner) { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != tlId) tl else tl.copy(
                        clips = tl.clips.map { c ->
                            if (c.id in videoIds) syncClipIfTextPlus(c, mutator(c), proj) else c
                        }
                    )
                }
            )
        }
    }

    fun mutateSubtitleTrackStyle(
        banner: String? = null,
        mutator: (TimelineClipProperties) -> TimelineClipProperties
    ) {
        val tlId = timeline?.id ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, banner) { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != tlId) tl else tl.copy(
                        subtitleTrackStyle = mutator(tl.subtitleTrackStyle)
                    )
                }
            )
        }
    }

    fun mutateAudioClipAndProps(
        banner: String? = null,
        mutator: (TimelineClip) -> TimelineClip
    ) {
        val targetIds = activeAudioTargetIds()
        if (targetIds.isEmpty()) return
        val tlId = timeline?.id ?: return
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, banner) { proj ->
            proj.copy(
                timelines = proj.timelines.map { tl ->
                    if (tl.id != tlId) tl else tl.copy(
                        clips = tl.clips.map { c -> if (c.id in targetIds) mutator(c) else c }
                    )
                }
            )
        }
    }

    fun mutateAudioProps(
        banner: String? = null,
        mutator: (TimelineClipProperties) -> TimelineClipProperties
    ) {
        mutateAudioClipAndProps(banner) { c -> c.copy(properties = mutator(c.properties)) }
    }

    fun presetsFor(section: InspectorSectionType): List<InspectorPreset> =
        state.inspectorPresets.filter { it.section == section }

    var fullClipPresetMenuOpen by remember { mutableStateOf(false) }
    var showFullClipSaveDialog by remember { mutableStateOf(false) }
    var fullClipPresetDraft by remember { mutableStateOf("") }

    if (showFullClipSaveDialog && selectedClip != null) {
        AlertDialog(
            onDismissRequest = { showFullClipSaveDialog = false },
            containerColor = ResolveColors.PanelBodyBg,
            titleContentColor = ResolveColors.TextPrimary,
            textContentColor = ResolveColors.TextSecondary,
            title = {
                Text(
                    text = "${rAuto("Save Preset...")} — ${rStr("Full Clip", "クリップ全体")}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(rStr("Preset Name", "プリセット名"), fontSize = 11.sp, color = ResolveColors.TextSecondary)
                    ResolveTextField(
                        value = fullClipPresetDraft,
                        onValueChange = { fullClipPresetDraft = it },
                        placeholder = "${selectedClip.name} Preset",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                ResolvePillButton(
                    text = rStr("Save", "保存"),
                    isPrimaryAccent = true,
                    onClick = {
                        val name = fullClipPresetDraft.trim().ifEmpty { "${selectedClip.name} Preset" }
                        controller.saveInspectorPreset(name, InspectorSectionType.FULL_CLIP, selectedClip.properties)
                        showFullClipSaveDialog = false
                    }
                )
            },
            dismissButton = {
                ResolvePillButton(
                    text = rStr("Cancel", "キャンセル"),
                    onClick = { showFullClipSaveDialog = false }
                )
            }
        )
    }

    val multiClipCount = state.selectedTimelineClipIds.size
    val headerTitle = when {
        selectedClip != null && multiClipCount > 1 && selectedClip.id in state.selectedTimelineClipIds ->
            "${selectedClip.name} (+${multiClipCount - 1})"
        selectedClip != null -> selectedClip.name
        mediaItem != null -> mediaItem.name
        else -> "Inspector"
    }

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(0.5.dp, ResolveColors.DockGutter)
    ) {
        // Top Header with inspected item title + Full-Clip [Presets ▾]
        ResolvePanelHeader(
            title = headerTitle,
            trailing = {
                if (selectedClip != null) {
                    val fullPresets = presetsFor(InspectorSectionType.FULL_CLIP)
                    Box {
                        Row(
                            modifier = Modifier
                                .height(20.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (fullPresets.isNotEmpty()) Color(0x24EE5340) else Color(0x16FFFFFF))
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                .clickable { fullClipPresetMenuOpen = true }
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                tint = Color(0xFFF5A623),
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = rStr("Presets ▾", "プリセット ▾"),
                                fontSize = 9.sp,
                                color = ResolveColors.TextPrimary
                            )
                        }
                        DropdownMenu(
                            expanded = fullClipPresetMenuOpen,
                            onDismissRequest = { fullClipPresetMenuOpen = false },
                            modifier = Modifier
                                .widthIn(min = 200.dp, max = 280.dp)
                                .background(ResolveColors.PanelHeaderBg)
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "+ ${rAuto("Save Preset...")}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = ResolveColors.CoralRed
                                    )
                                },
                                onClick = {
                                    fullClipPresetMenuOpen = false
                                    fullClipPresetDraft = "${selectedClip.name} ${fullPresets.size + 1}"
                                    showFullClipSaveDialog = true
                                },
                                modifier = Modifier.height(28.dp)
                            )
                            if (fullPresets.isNotEmpty()) {
                                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                                fullPresets.forEach { preset ->
                                    DropdownMenuItem(
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = preset.name,
                                                    fontSize = 11.sp,
                                                    color = ResolveColors.TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = rAuto("Delete Preset"),
                                                    tint = ResolveColors.TextMuted,
                                                    modifier = Modifier
                                                        .size(13.dp)
                                                        .clickable { controller.deleteInspectorPreset(preset.id) }
                                                )
                                            }
                                        },
                                        onClick = {
                                            fullClipPresetMenuOpen = false
                                            controller.applyInspectorPreset(preset.id, activeAudioTargetIds())
                                        },
                                        modifier = Modifier.height(28.dp)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    val linkedBadge = if (linkedAudioClip != null && selectedClip.trackType == TrackType.VIDEO) {
                        "+A${linkedAudioClip.trackIndex}"
                    } else ""
                    val prefix = when (selectedClip.trackType) {
                        TrackType.VIDEO -> "V"
                        TrackType.AUDIO -> "A"
                        TrackType.SUBTITLE -> "ST"
                    }
                    Text(
                        text = "$prefix${selectedClip.trackIndex}$linkedBadge",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextMuted
                    )
                }
            }
        )

        // 6-Tab Row: Video | Audio | Effects | Transition | Image | File — 6タブ切替ヘッダーバー
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NLE_INSPECTOR_TABS.forEach { tab ->
                val isSelected = activeTab == tab.id
                val tabLabel = if (tab.id == "Video" && selectedClip?.trackType == TrackType.SUBTITLE) {
                    rStr("Caption", "キャプション")
                } else {
                    rStr(tab.labelEn, tab.labelJa)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onSelectTab(tab.id) }
                        .padding(top = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Icon(
                        imageVector = if (tab.id == "Video" && selectedClip?.trackType == TrackType.SUBTITLE) {
                            Icons.Default.Subtitles
                        } else tab.icon,
                        contentDescription = tabLabel,
                        tint = if (isSelected) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = tabLabel,
                        fontSize = 9.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .height(2.dp)
                            .background(if (isSelected) ResolveColors.TextPrimary else Color.Transparent)
                    )
                }
            }
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        if (selectedClip == null) {
            // Empty inspector placeholder
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = rStr("Nothing to inspect", "検査対象がありません"),
                    fontSize = 15.sp,
                    color = ResolveColors.TextDisabled,
                    textAlign = TextAlign.Center
                )
            }
            return@Column
        }

        val props = selectedClip.properties
        val playheadFrame = timeline?.playheadFrame ?: selectedClip.recordStartFrame
        val localOffset = (playheadFrame - selectedClip.recordStartFrame)
            .coerceIn(0L, selectedClip.durationFrames.coerceAtLeast(0L))

        fun evalVideoParam(key: String, baseVal: Float): Float =
            if (isParamKeyframed(selectedClip, key)) {
                TimelineFrameCompositor.evaluateClipKeyframedValue(selectedClip, key, baseVal, playheadFrame)
            } else {
                baseVal
            }

        fun toggleVideoKeyframe(key: String, currentVal: Float, pairedGangKey: String? = null) {
            mutateSelectedClip("Toggled $key keyframe") { c ->
                val offset = (playheadFrame - c.recordStartFrame).coerceIn(0L, c.durationFrames.coerceAtLeast(0L))
                val existing = c.keyframes[key].orEmpty()
                val atKf = existing.any { it.frameOffset == offset }
                var nextMap = if (atKf) {
                    val rem = existing.filterNot { it.frameOffset == offset }
                    if (rem.isEmpty()) c.keyframes - key else c.keyframes + (key to rem)
                } else {
                    upsertKeyframeInMap(c.keyframes, key, offset, currentVal)
                }
                if (pairedGangKey != null && c.properties.zoomGang) {
                    val gangExisting = nextMap[pairedGangKey].orEmpty()
                    nextMap = if (atKf) {
                        val remG = gangExisting.filterNot { it.frameOffset == offset }
                        if (remG.isEmpty()) nextMap - pairedGangKey else nextMap + (pairedGangKey to remG)
                    } else {
                        upsertKeyframeInMap(nextMap, pairedGangKey, offset, currentVal)
                    }
                }
                c.copy(keyframes = nextMap)
            }
        }

        fun updateVideoParamAndOptionalKeyframe(
            key: String,
            newVal: Float,
            pairedGangKey: String? = null,
            propUpdater: (TimelineClipProperties) -> TimelineClipProperties
        ) {
            mutateSelectedClip { c ->
                val nextProps = propUpdater(c.properties)
                val offset = (playheadFrame - c.recordStartFrame).coerceIn(0L, c.durationFrames.coerceAtLeast(0L))
                var nextKfs = c.keyframes
                if (nextKfs[key]?.isNotEmpty() == true) {
                    nextKfs = upsertKeyframeInMap(nextKfs, key, offset, newVal)
                }
                if (pairedGangKey != null && nextProps.zoomGang && nextKfs[pairedGangKey]?.isNotEmpty() == true) {
                    nextKfs = upsertKeyframeInMap(nextKfs, pairedGangKey, offset, newVal)
                }
                c.copy(properties = nextProps, keyframes = nextKfs)
            }
        }

        var subtitleSubTab by remember { mutableStateOf("Caption") } // "Caption" | "Track"
        val scrollState = rememberScrollState()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scrollState)
        ) {
            when (activeTab) {
                "Video" -> {
                    // 0A. Dual-Tab Subtitle Inspector (`Caption | Track`) when a Subtitle clip is selected — 字幕クリップ選択時の個別キャプション／トラック共通スタイル2モード編集
                    if (selectedClip.trackType == TrackType.SUBTITLE && timeline != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ResolveColors.SubToolbarBg)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("Caption", "Track").forEach { sub ->
                                val isSubActive = subtitleSubTab == sub
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (isSubActive) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                                        .border(
                                            0.5.dp,
                                            if (isSubActive) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                            RoundedCornerShape(3.dp)
                                        )
                                        .clickable { subtitleSubTab = sub }
                                        .padding(vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (sub == "Track") "Track Style (ST${selectedClip.trackIndex})" else "Caption",
                                        fontSize = 10.sp,
                                        fontWeight = if (isSubActive) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSubActive) ResolveColors.TextPrimary else ResolveColors.TextSecondary
                                    )
                                }
                            }
                        }

                        if (subtitleSubTab == "Caption") {
                            ResolveInspectorSection(
                                title = "Caption Text & Region",
                                initiallyExpanded = true,
                                onReset = {
                                    mutateProps {
                                        it.copy(
                                            textContent = "Subtitle",
                                            subtitleRegion = 1,
                                            useTrackSubtitleStyle = true
                                        )
                                    }
                                }
                            ) {
                                Text("Caption Text", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                ResolveMultilineTitleTextField(
                                    value = props.textContent,
                                    onValueChange = { txt -> mutateProps { it.copy(textContent = txt) } },
                                    placeholder = "Enter subtitle caption..."
                                )

                                // Subtitle Regions R1..R3 + Broadcast CPS counter
                                val safeFps = project.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                                val durSec = (selectedClip.durationFrames.toDouble() / safeFps).coerceAtLeast(0.25)
                                val rawCps = props.textContent.length.toDouble() / durSec
                                val cps = if (rawCps.isFinite()) rawCps.roundToInt() else 0
                                val cpsOverLimit = cps > 20
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Region (R1..R3)", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        listOf(1 to "R1 Bottom", 2 to "R2 Top", 3 to "R3 Mid").forEach { (reg, lbl) ->
                                            val active = props.subtitleRegion == reg
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(3.dp))
                                                    .background(if (active) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                                                    .border(0.5.dp, if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                                    .clickable { mutateProps { it.copy(subtitleRegion = reg) } }
                                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                                            ) {
                                                Text(lbl, fontSize = 9.sp, color = ResolveColors.TextPrimary)
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = "Broadcast QC: ${props.textContent.length} chars  |  $cps CPS ${if (cpsOverLimit) "(>20 CPS Limit!)" else "(OK)"}",
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (cpsOverLimit) ResolveColors.CoralRed else ResolveColors.MeterSafeGreen
                                )

                                HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Style Mode", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        SmallToggleChip(
                                            label = "Use Track Style",
                                            active = props.useTrackSubtitleStyle,
                                            onClick = { mutateProps { it.copy(useTrackSubtitleStyle = true) } }
                                        )
                                        SmallToggleChip(
                                            label = "Customize Caption",
                                            active = !props.useTrackSubtitleStyle,
                                            onClick = {
                                                mutateProps { cur ->
                                                    val ts = timeline.subtitleTrackStyle
                                                    cur.copy(
                                                        useTrackSubtitleStyle = false,
                                                        fontFamily = ts.fontFamily,
                                                        fontWeight = ts.fontWeight,
                                                        fontItalic = ts.fontItalic,
                                                        fontSize = ts.fontSize,
                                                        textColorHex = ts.textColorHex,
                                                        textStrokeWidth = ts.textStrokeWidth,
                                                        textStrokeColorHex = ts.textStrokeColorHex,
                                                        textBackgroundOpacity = ts.textBackgroundOpacity,
                                                        textBackgroundColorHex = ts.textBackgroundColorHex,
                                                        textDropShadow = ts.textDropShadow,
                                                        textTracking = ts.textTracking,
                                                        textAlignment = ts.textAlignment
                                                    )
                                                }
                                            }
                                        )
                                    }
                                }

                                if (props.useTrackSubtitleStyle) {
                                    Text(
                                        text = "Inheriting shared Track Style. Switch to 'Track Style' above to format all captions at once, or click 'Customize Caption' to override this caption.",
                                        fontSize = 9.sp,
                                        color = ResolveColors.TextMuted
                                    )
                                } else {
                                    TypographyStyleControlsBlock(
                                        styleProps = props,
                                        defaultSize = 48f,
                                        onMutate = { mut -> mutateProps(mut) }
                                    )
                                }
                            }
                        } else {
                            // Subtitle `Track` sub-tab: edits `timeline.subtitleTrackStyle` shared across all captions!
                            val trackStyle = timeline.subtitleTrackStyle
                            ResolveInspectorSection(
                                title = "Shared Subtitle Track Style",
                                initiallyExpanded = true,
                                onReset = {
                                    mutateSubtitleTrackStyle("Reset Subtitle Track Style") {
                                        TimelineClipProperties(
                                            fontSize = 48f,
                                            textBackgroundOpacity = 0.55f,
                                            textDropShadow = true
                                        )
                                    }
                                }
                            ) {
                                Text(
                                    text = "Applies to all captions on ${timeline.name} with 'Use Track Style' enabled.",
                                    fontSize = 9.sp,
                                    color = ResolveColors.TextMuted
                                )
                                TypographyStyleControlsBlock(
                                    styleProps = trackStyle,
                                    defaultSize = 48f,
                                    onMutate = { mut -> mutateSubtitleTrackStyle(mutator = mut) }
                                )
                            }
                        }
                    } else if (
                        selectedClip.ografTemplateId != null ||
                        mediaItem?.type == MediaItemType.OGRAF ||
                        selectedClip.generatorType?.startsWith("OGraf:") == true
                    ) {
                        val templateLookupId = selectedClip.ografTemplateId
                            ?: selectedClip.generatorType?.removePrefix("OGraf:")
                        val activePackages = state.installedTemplatePackages.ifEmpty {
                            OgrafAndLottieEngine.builtInStarterPackages()
                        }
                        val ografManifest = OgrafAndLottieEngine.findTemplateManifest(
                            templateId = templateLookupId,
                            installedPackages = activePackages,
                            mediaItem = mediaItem
                        )
                        if (ografManifest != null) {
                            OgrafInspectorSections(
                                selectedClip = selectedClip,
                                manifest = ografManifest,
                                localOffset = localOffset,
                                onOpenWorkshop = {
                                    controller.updateUi {
                                        it.copy(
                                            editingWorkshopTemplateId = ografManifest.id,
                                            showMotionGraphicsWorkshopModal = true
                                        )
                                    }
                                },
                                onSaveToPowerBins = {
                                    controller.saveTimelineClipToPowerBins(selectedClip.id)
                                },
                                onMutateClip = { banner, mutator ->
                                    mutateSelectedClip(banner, mutator)
                                }
                            )
                        }
                    } else if (
                        mediaItem?.type == MediaItemType.LOTTIE ||
                        selectedClip.generatorType == "Lottie"
                    ) {
                        ResolveInspectorSection(
                            title = rStr("Lottie Vector Graphic", "Lottie ベクターグラフィック"),
                            initiallyExpanded = true,
                            onReset = {
                                mutateSelectedClip("Reset Lottie") { it.copy(isLoopingGraphic = true) }
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(rStr("Loop Graphic", "グラフィックをループ"), fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                SmallToggleChip(
                                    label = if (selectedClip.isLoopingGraphic) rStr("Loop On", "ループ ON") else rStr("Play Once", "1回再生"),
                                    active = selectedClip.isLoopingGraphic,
                                    onClick = { mutateSelectedClip { it.copy(isLoopingGraphic = !it.isLoopingGraphic) } }
                                )
                            }
                            ResolvePillButton(
                                text = rStr("Save Clip to Power Bins", "パワービンにクリップを保存"),
                                height = 22.dp,
                                onClick = { controller.saveTimelineClipToPowerBins(selectedClip.id) }
                            )
                        }
                    } else if (
                        selectedClip.generatorType in setOf("Text", "Text+", "Scroll", "MultiText", "Lower Third") ||
                        props.textContent.isNotBlank()
                    ) {
                        // 0B. Rich Title / Text+ / Scroll Credits Inspector (Japanese Telop Element 1..5 Parity) — リッチタイトル／Text+／日本語5層テロップ組版インスペクタ
                        ResolveInspectorSection(
                            title = if (selectedClip.generatorType == "Scroll") "Scroll Credits / Rich Title" else "Text+",
                            initiallyExpanded = true,
                            presets = presetsFor(InspectorSectionType.TEXT_PLUS),
                            onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.TEXT_PLUS, props) },
                            onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeSelectedClipIds()) },
                            onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                            onReset = {
                                mutateProps {
                                    it.copy(
                                        textContent = "Title",
                                        fontFamily = "Sans-Serif",
                                        fontWeight = "Regular",
                                        fontItalic = false,
                                        fontSize = 64f,
                                        textTracking = 0f,
                                        textAlignment = "Center",
                                        textFillEnabled = true,
                                        textFillOpacity = 1.0f,
                                        textColorHex = 0xFFFFFFFFL,
                                        textStrokeEnabled = true,
                                        textStrokeWidth = 0f,
                                        textStrokeColorHex = 0xFF000000L,
                                        textStrokeOpacity = 1.0f,
                                        textStrokeSoftness = 0f,
                                        textDropShadow = true,
                                        textShadowColorHex = 0xFF000000L,
                                        textShadowOpacity = 0.75f,
                                        textShadowOffsetX = 4f,
                                        textShadowOffsetY = 4f,
                                        textShadowBlur = 6f,
                                        textBackgroundEnabled = selectedClip.generatorType == "Lower Third",
                                        textBackgroundOpacity = if (selectedClip.generatorType == "Lower Third") 0.65f else 0f,
                                        textBackgroundColorHex = 0xFF000000L,
                                        textBackgroundCornerRadius = 12f,
                                        textBackgroundPaddingX = 22f,
                                        textBackgroundPaddingY = 12f,
                                        textBackgroundOffsetX = 0f,
                                        textBackgroundOffsetY = 0f,
                                        textBackgroundPerLine = false,
                                        textOuterStrokeEnabled = false,
                                        textOuterStrokeWidth = 6f,
                                        textOuterStrokeColorHex = 0xFFFFFFFFL,
                                        textOuterStrokeOpacity = 1.0f
                                    )
                                }
                            }
                        ) {
                            RichTitleTypographySection(
                                styleProps = props,
                                defaultSize = 64f,
                                onSaveTelopToPowerBins = {
                                    controller.saveTimelineClipToPowerBins(selectedClip.id)
                                },
                                onMutate = { mut -> mutateProps(mut) }
                            )
                        }
                    }

                    // 0C. Native Generator Color & Pattern Controls (`Solid Color`, `Four Color Gradient`, `Noise Gradient`, `Window`)
                    if (selectedClip.generatorType in setOf("Solid Color", "Four Color Gradient", "Noise Gradient", "Window")) {
                        ResolveInspectorSection(
                            title = "Generator (${selectedClip.generatorType})",
                            initiallyExpanded = true,
                            onReset = {
                                mutateProps {
                                    it.copy(
                                        generatorPrimaryColorHex = 0xFF2858A8L,
                                        generatorSecondaryColorHex = 0xFFE86A33L
                                    )
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Primary Color", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    GENERATOR_COLOR_SWATCHES.forEach { (hex, col) ->
                                        val active = (props.generatorPrimaryColorHex and 0xFFFFFFL) == (hex and 0xFFFFFFL)
                                        Box(
                                            modifier = Modifier
                                                .size(15.dp)
                                                .clip(CircleShape)
                                                .background(col)
                                                .border(
                                                    width = if (active) 2.dp else 0.5.dp,
                                                    color = if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                                    shape = CircleShape
                                                )
                                                .clickable { mutateProps { it.copy(generatorPrimaryColorHex = hex) } }
                                        )
                                    }
                                }
                            }
                            if (selectedClip.generatorType != "Solid Color") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Secondary Color", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        GENERATOR_COLOR_SWATCHES.forEach { (hex, col) ->
                                            val active = (props.generatorSecondaryColorHex and 0xFFFFFFL) == (hex and 0xFFFFFFL)
                                            Box(
                                                modifier = Modifier
                                                    .size(15.dp)
                                                    .clip(CircleShape)
                                                    .background(col)
                                                    .border(
                                                        width = if (active) 2.dp else 0.5.dp,
                                                        color = if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                                        shape = CircleShape
                                                    )
                                                    .clickable { mutateProps { it.copy(generatorSecondaryColorHex = hex) } }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 1. Transform (with interactive Keyframe Diamonds & Section Presets!) — トランスフォーム（キーフレームひし形＆セクションプリセット対応）
                    val dispZoomX = evalVideoParam("zoomX", props.zoomX)
                    val dispZoomY = if (props.zoomGang && !isParamKeyframed(selectedClip, "zoomY") && isParamKeyframed(selectedClip, "zoomX")) {
                        dispZoomX
                    } else {
                        evalVideoParam("zoomY", props.zoomY)
                    }
                    val dispPosX = evalVideoParam("positionX", props.positionX)
                    val dispPosY = evalVideoParam("positionY", props.positionY)
                    val dispRot = evalVideoParam("rotationAngle", props.rotationAngle)
                    val dispAnchorX = evalVideoParam("anchorX", props.anchorX)
                    val dispAnchorY = evalVideoParam("anchorY", props.anchorY)
                    val dispPitch = evalVideoParam("pitch", props.pitch)
                    val dispYaw = evalVideoParam("yaw", props.yaw)

                    ResolveInspectorSection(
                        title = "Transform",
                        enabled = props.transformEnabled,
                        onToggleEnabled = { en -> mutateProps { it.copy(transformEnabled = en) } },
                        initiallyExpanded = selectedClip.trackType != TrackType.SUBTITLE,
                        presets = presetsFor(InspectorSectionType.TRANSFORM),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.TRANSFORM, props) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeSelectedClipIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = {
                            mutateSelectedClip("Reset Transform") { c ->
                                c.copy(
                                    properties = c.properties.copy(
                                        zoomX = 1f, zoomY = 1f, zoomGang = true,
                                        positionX = 0f, positionY = 0f, rotationAngle = 0f,
                                        anchorX = 0f, anchorY = 0f, pitch = 0f, yaw = 0f,
                                        flipH = false, flipV = false
                                    ),
                                    keyframes = c.keyframes - setOf(
                                        "zoomX", "zoomY", "positionX", "positionY", "rotationAngle",
                                        "anchorX", "anchorY", "pitch", "yaw"
                                    )
                                )
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Zoom Gang X/Y", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                            Icon(
                                imageVector = if (props.zoomGang) Icons.Default.Link else Icons.Default.LinkOff,
                                contentDescription = "Gang Zoom X/Y",
                                tint = if (props.zoomGang) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable { mutateProps { it.copy(zoomGang = !it.zoomGang) } }
                            )
                        }
                        ResolveParameterSlider(
                            label = "Zoom X",
                            value = dispZoomX,
                            valueRange = 0.10f..4.00f,
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("zoomX", v, pairedGangKey = "zoomY") {
                                    it.copy(zoomX = v, zoomY = if (it.zoomGang) v else it.zoomY)
                                }
                            },
                            defaultValue = 1.00f,
                            decimals = 3,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "zoomX"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "zoomX", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("zoomX", dispZoomX, pairedGangKey = "zoomY") }
                        )
                        ResolveParameterSlider(
                            label = "Zoom Y",
                            value = dispZoomY,
                            valueRange = 0.10f..4.00f,
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("zoomY", v, pairedGangKey = "zoomX") {
                                    it.copy(zoomY = v, zoomX = if (it.zoomGang) v else it.zoomX)
                                }
                            },
                            defaultValue = 1.00f,
                            decimals = 3,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "zoomY"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "zoomY", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("zoomY", dispZoomY, pairedGangKey = "zoomX") }
                        )
                        ResolveParameterSlider(
                            label = "Position X",
                            value = dispPosX,
                            valueRange = -tlW.toFloat()..tlW.toFloat(),
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("positionX", v) { it.copy(positionX = v) }
                            },
                            defaultValue = 0f,
                            decimals = 2,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "positionX"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "positionX", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("positionX", dispPosX) }
                        )
                        ResolveParameterSlider(
                            label = "Position Y",
                            value = dispPosY,
                            valueRange = -tlH.toFloat()..tlH.toFloat(),
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("positionY", v) { it.copy(positionY = v) }
                            },
                            defaultValue = 0f,
                            decimals = 2,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "positionY"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "positionY", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("positionY", dispPosY) }
                        )
                        ResolveParameterSlider(
                            label = "Rotation Angle",
                            value = dispRot,
                            valueRange = -360f..360f,
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("rotationAngle", v) { it.copy(rotationAngle = v) }
                            },
                            defaultValue = 0f,
                            decimals = 2,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "rotationAngle"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "rotationAngle", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("rotationAngle", dispRot) }
                        )
                        ResolveParameterSlider(
                            label = "Anchor X",
                            value = dispAnchorX,
                            valueRange = -tlW.toFloat()..tlW.toFloat(),
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("anchorX", v) { it.copy(anchorX = v) }
                            },
                            defaultValue = 0f,
                            decimals = 2,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "anchorX"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "anchorX", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("anchorX", dispAnchorX) }
                        )
                        ResolveParameterSlider(
                            label = "Anchor Y",
                            value = dispAnchorY,
                            valueRange = -tlH.toFloat()..tlH.toFloat(),
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("anchorY", v) { it.copy(anchorY = v) }
                            },
                            defaultValue = 0f,
                            decimals = 2,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "anchorY"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "anchorY", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("anchorY", dispAnchorY) }
                        )
                        ResolveParameterSlider(
                            label = "Pitch",
                            value = dispPitch,
                            valueRange = -1.5f..1.5f,
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("pitch", v) { it.copy(pitch = v) }
                            },
                            defaultValue = 0f,
                            decimals = 3,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "pitch"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "pitch", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("pitch", dispPitch) }
                        )
                        ResolveParameterSlider(
                            label = "Yaw",
                            value = dispYaw,
                            valueRange = -1.5f..1.5f,
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("yaw", v) { it.copy(yaw = v) }
                            },
                            defaultValue = 0f,
                            decimals = 3,
                            enabled = props.transformEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "yaw"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "yaw", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("yaw", dispYaw) }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Flip", fontSize = 10.sp, color = ResolveColors.TextSecondary, modifier = Modifier.width(86.dp))
                            SmallToggleChip(
                                label = "Flip H",
                                active = props.flipH,
                                onClick = { mutateProps { it.copy(flipH = !it.flipH) } }
                            )
                            SmallToggleChip(
                                label = "Flip V",
                                active = props.flipV,
                                onClick = { mutateProps { it.copy(flipV = !it.flipV) } }
                            )
                        }
                    }

                    // 2. Cropping
                    val dispCropL = evalVideoParam("cropLeft", props.cropLeft)
                    val dispCropR = evalVideoParam("cropRight", props.cropRight)
                    val dispCropT = evalVideoParam("cropTop", props.cropTop)
                    val dispCropB = evalVideoParam("cropBottom", props.cropBottom)

                    ResolveInspectorSection(
                        title = "Cropping",
                        enabled = props.croppingEnabled,
                        onToggleEnabled = { en -> mutateProps { it.copy(croppingEnabled = en) } },
                        initiallyExpanded = false,
                        presets = presetsFor(InspectorSectionType.CROPPING),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.CROPPING, props) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeSelectedClipIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = {
                            mutateSelectedClip("Reset Cropping") { c ->
                                c.copy(
                                    properties = c.properties.copy(
                                        cropLeft = 0f, cropRight = 0f, cropTop = 0f, cropBottom = 0f,
                                        cropSoftness = 0f, retainImagePosition = false
                                    ),
                                    keyframes = c.keyframes - setOf("cropLeft", "cropRight", "cropTop", "cropBottom")
                                )
                            }
                        }
                    ) {
                        ResolveParameterSlider(
                            label = "Crop Left",
                            value = dispCropL,
                            valueRange = 0f..tlW.toFloat(),
                            onValueChange = { v -> updateVideoParamAndOptionalKeyframe("cropLeft", v) { it.copy(croppingEnabled = true, cropLeft = v) } },
                            defaultValue = 0f,
                            decimals = 1,
                            isKeyframed = isParamKeyframed(selectedClip, "cropLeft"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "cropLeft", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("cropLeft", dispCropL) }
                        )
                        ResolveParameterSlider(
                            label = "Crop Right",
                            value = dispCropR,
                            valueRange = 0f..tlW.toFloat(),
                            onValueChange = { v -> updateVideoParamAndOptionalKeyframe("cropRight", v) { it.copy(croppingEnabled = true, cropRight = v) } },
                            defaultValue = 0f,
                            decimals = 1,
                            isKeyframed = isParamKeyframed(selectedClip, "cropRight"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "cropRight", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("cropRight", dispCropR) }
                        )
                        ResolveParameterSlider(
                            label = "Crop Top",
                            value = dispCropT,
                            valueRange = 0f..tlH.toFloat(),
                            onValueChange = { v -> updateVideoParamAndOptionalKeyframe("cropTop", v) { it.copy(croppingEnabled = true, cropTop = v) } },
                            defaultValue = 0f,
                            decimals = 1,
                            isKeyframed = isParamKeyframed(selectedClip, "cropTop"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "cropTop", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("cropTop", dispCropT) }
                        )
                        ResolveParameterSlider(
                            label = "Crop Bottom",
                            value = dispCropB,
                            valueRange = 0f..tlH.toFloat(),
                            onValueChange = { v -> updateVideoParamAndOptionalKeyframe("cropBottom", v) { it.copy(croppingEnabled = true, cropBottom = v) } },
                            defaultValue = 0f,
                            decimals = 1,
                            isKeyframed = isParamKeyframed(selectedClip, "cropBottom"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "cropBottom", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("cropBottom", dispCropB) }
                        )
                        ResolveParameterSlider("Softness", props.cropSoftness, -100f..100f, { v -> mutateProps { it.copy(cropSoftness = v) } }, 0f, 1)
                        SmallToggleChip(
                            label = "Retain Image Position",
                            active = props.retainImagePosition,
                            onClick = { mutateProps { it.copy(retainImagePosition = !it.retainImagePosition) } }
                        )
                    }

                    // 3. Dynamic Zoom
                    ResolveInspectorSection(
                        title = "Dynamic Zoom",
                        enabled = props.dynamicZoomEnabled,
                        onToggleEnabled = { en -> mutateProps { it.copy(dynamicZoomEnabled = en) } },
                        initiallyExpanded = false,
                        presets = presetsFor(InspectorSectionType.DYNAMIC_ZOOM),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.DYNAMIC_ZOOM, props) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeSelectedClipIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = {
                            mutateProps {
                                it.copy(
                                    dynamicZoomEnabled = false,
                                    dynamicZoomEase = DynamicZoomEase.LINEAR,
                                    dynamicZoomStartLeft = 0.16f,
                                    dynamicZoomStartTop = 0.16f,
                                    dynamicZoomStartRight = 0.84f,
                                    dynamicZoomStartBottom = 0.84f,
                                    dynamicZoomEndLeft = 0f,
                                    dynamicZoomEndTop = 0f,
                                    dynamicZoomEndRight = 1f,
                                    dynamicZoomEndBottom = 1f
                                )
                            }
                        }
                    ) {
                        InspectorDropdownRow(
                            label = "Dynamic Zoom Ease",
                            selectedLabel = props.dynamicZoomEase.label,
                            options = DynamicZoomEase.entries.map { it.label },
                            onSelectIndex = { idx ->
                                val ease = DynamicZoomEase.entries.getOrElse(idx) { DynamicZoomEase.LINEAR }
                                mutateProps { it.copy(dynamicZoomEnabled = true, dynamicZoomEase = ease) }
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResolvePillButton(
                                text = rAuto("Swap"),
                                height = 22.dp,
                                onClick = {
                                    mutateProps { p ->
                                        p.copy(
                                            dynamicZoomEnabled = true,
                                            dynamicZoomStartLeft = p.dynamicZoomEndLeft,
                                            dynamicZoomStartTop = p.dynamicZoomEndTop,
                                            dynamicZoomStartRight = p.dynamicZoomEndRight,
                                            dynamicZoomStartBottom = p.dynamicZoomEndBottom,
                                            dynamicZoomEndLeft = p.dynamicZoomStartLeft,
                                            dynamicZoomEndTop = p.dynamicZoomStartTop,
                                            dynamicZoomEndRight = p.dynamicZoomStartRight,
                                            dynamicZoomEndBottom = p.dynamicZoomStartBottom
                                        )
                                    }
                                }
                            )
                        }
                    }

                    // 4. Composite (All 32 Composite Modes + Keyframable Opacity + Video Clip Fades)
                    val dispOpacity = evalVideoParam("opacity", props.opacity)
                    ResolveInspectorSection(
                        title = "Composite",
                        enabled = props.compositeEnabled,
                        onToggleEnabled = { en -> mutateProps { it.copy(compositeEnabled = en) } },
                        initiallyExpanded = selectedClip.trackType != TrackType.SUBTITLE,
                        presets = presetsFor(InspectorSectionType.COMPOSITE),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.COMPOSITE, props) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeSelectedClipIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = {
                            mutateSelectedClip("Reset Composite") { c ->
                                val resetFade = c.trackType == TrackType.VIDEO
                                c.copy(
                                    properties = c.properties.copy(
                                        compositeEnabled = true,
                                        compositeMode = CompositeMode.NORMAL,
                                        opacity = 100f,
                                        fadeInFrames = if (resetFade) 0L else c.properties.fadeInFrames,
                                        fadeOutFrames = if (resetFade) 0L else c.properties.fadeOutFrames
                                    ),
                                    keyframes = c.keyframes - "opacity"
                                )
                            }
                        }
                    ) {
                        InspectorDropdownRow(
                            label = "Composite Mode",
                            selectedLabel = props.compositeMode.displayName,
                            options = CompositeMode.entries.map { it.displayName },
                            onSelectIndex = { idx ->
                                val mode = CompositeMode.entries.getOrElse(idx) { CompositeMode.NORMAL }
                                mutateProps { it.copy(compositeMode = mode) }
                            }
                        )
                        ResolveParameterSlider(
                            label = "Opacity",
                            value = dispOpacity,
                            valueRange = 0f..100f,
                            onValueChange = { v ->
                                updateVideoParamAndOptionalKeyframe("opacity", v) { it.copy(opacity = v) }
                            },
                            defaultValue = 100f,
                            decimals = 2,
                            enabled = props.compositeEnabled,
                            isKeyframed = isParamKeyframed(selectedClip, "opacity"),
                            isAtKeyframe = isParamAtKeyframe(selectedClip, "opacity", localOffset),
                            onToggleKeyframe = { toggleVideoKeyframe("opacity", dispOpacity) }
                        )
                        if (selectedVideoClip != null) {
                            val vMaxFade = selectedVideoClip.durationFrames.coerceAtLeast(1L).toFloat()
                            ResolveParameterSlider(
                                label = "Fade In (f)",
                                value = selectedVideoClip.properties.fadeInFrames.toFloat().coerceIn(0f, vMaxFade),
                                valueRange = 0f..vMaxFade,
                                onValueChange = { v ->
                                    val safeF = v.takeIf { it.isFinite() }?.roundToLong()?.coerceAtLeast(0L) ?: 0L
                                    mutateSelectedVideoClip { vc ->
                                        val maxAllowed = (vc.durationFrames - vc.properties.fadeOutFrames).coerceAtLeast(0L)
                                        vc.copy(properties = vc.properties.copy(fadeInFrames = safeF.coerceIn(0L, maxAllowed)))
                                    }
                                },
                                defaultValue = 0f,
                                decimals = 0,
                                enabled = props.compositeEnabled
                            )
                            ResolveParameterSlider(
                                label = "Fade Out (f)",
                                value = selectedVideoClip.properties.fadeOutFrames.toFloat().coerceIn(0f, vMaxFade),
                                valueRange = 0f..vMaxFade,
                                onValueChange = { v ->
                                    val safeF = v.takeIf { it.isFinite() }?.roundToLong()?.coerceAtLeast(0L) ?: 0L
                                    mutateSelectedVideoClip { vc ->
                                        val maxAllowed = (vc.durationFrames - vc.properties.fadeInFrames).coerceAtLeast(0L)
                                        vc.copy(properties = vc.properties.copy(fadeOutFrames = safeF.coerceIn(0L, maxAllowed)))
                                    }
                                },
                                defaultValue = 0f,
                                decimals = 0,
                                enabled = props.compositeEnabled
                            )
                        }
                    }

                    // 5. Speed Change (wired to TimelineEditEngine.retimeClip so duration & linked audio stay synced!)
                    fun applyClipRetime(newSpeed: Float, newReverse: Boolean? = null, banner: String? = null) {
                        val tlId = timeline?.id ?: return
                        val targetIds = activeSelectedClipIds()
                        val ripple = state.currentPage == ResolvePage.CUT && state.cutRippleOn
                        val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
                        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, banner) { proj ->
                            proj.copy(
                                timelines = proj.timelines.map { tl ->
                                    if (tl.id != tlId) tl else {
                                        var updatedTl = tl
                                        val visited = HashSet<String>()
                                        targetIds.forEach { cid ->
                                            if (visited.add(cid)) {
                                                if (effLinked) {
                                                    updatedTl.clips.firstOrNull { it.id == cid }?.linkedClipId?.let { visited.add(it) }
                                                }
                                                updatedTl = TimelineEditEngine.retimeClip(
                                                    timeline = updatedTl,
                                                    clipId = cid,
                                                    newSpeedPercent = newSpeed,
                                                    reverseSpeed = newReverse,
                                                    rippleTimeline = ripple,
                                                    retimeLinked = effLinked
                                                )
                                            }
                                        }
                                        updatedTl
                                    }
                                }
                            )
                        }
                    }

                    ResolveInspectorSection(
                        title = "Speed Change",
                        initiallyExpanded = false,
                        presets = presetsFor(InspectorSectionType.SPEED_CHANGE),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.SPEED_CHANGE, props) },
                        onApplyPreset = { preset ->
                            applyClipRetime(preset.propertiesSnapshot.speedPercent, preset.propertiesSnapshot.reverseSpeed)
                            controller.applyInspectorPreset(preset.id, activeSelectedClipIds())
                        },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = {
                            val tlId = timeline?.id
                            val baseIds = activeSelectedClipIds()
                            val effLinked = state.editLinkedSelection && !state.unlinkedSelectionOverride
                            applyClipRetime(100f, newReverse = false, banner = "Reset Speed 100%")
                            if (tlId != null && baseIds.isNotEmpty()) {
                                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                    proj.copy(
                                        timelines = proj.timelines.map { tl ->
                                            if (tl.id != tlId) tl else {
                                                val expandedIds = TimelineEditEngine.expandWithLinkedIfEnabled(
                                                    tl,
                                                    baseIds,
                                                    effLinked
                                                )
                                                tl.copy(
                                                    clips = tl.clips.map { c ->
                                                        if (c.id in expandedIds) {
                                                            c.copy(
                                                                speedPoints = emptyList(),
                                                                properties = c.properties.copy(
                                                                    pitchCorrection = true,
                                                                    retimeProcess = "Project Settings"
                                                                )
                                                            )
                                                        } else c
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    ) {
                        ResolveParameterSlider(
                            label = "Speed %",
                            value = props.speedPercent,
                            valueRange = 10f..400f,
                            onValueChange = { v -> applyClipRetime(v) },
                            defaultValue = 100f,
                            decimals = 1
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(25f, 50f, 100f, 200f, 400f).forEach { preset ->
                                val active = abs(props.speedPercent - preset) < 0.5f
                                SmallToggleChip(
                                    label = "${preset.roundToInt()}%",
                                    active = active,
                                    onClick = { applyClipRetime(preset, banner = "Speed ${preset.roundToInt()}%") }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SmallToggleChip(
                                label = if (props.reverseSpeed) "Direction: Reverse" else "Direction: Forward",
                                active = props.reverseSpeed,
                                onClick = {
                                    applyClipRetime(
                                        newSpeed = props.speedPercent,
                                        newReverse = !props.reverseSpeed,
                                        banner = if (!props.reverseSpeed) "Reversed Clip" else "Forward Clip"
                                    )
                                }
                            )
                            SmallToggleChip(
                                label = "Pitch Correction",
                                active = props.pitchCorrection,
                                onClick = { mutateAudioProps { it.copy(pitchCorrection = !it.pitchCorrection) } }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResolvePillButton(
                                text = "Freeze Frame",
                                height = 22.dp,
                                onClick = {
                                    val tlId = timeline?.id ?: return@ResolvePillButton
                                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Freeze Frame") { proj ->
                                        proj.copy(
                                            timelines = proj.timelines.map { tl ->
                                                if (tl.id != tlId) tl else TimelineEditEngine.insertFreezeFrameSegment(
                                                    timeline = tl,
                                                    clipId = selectedClip.id,
                                                    timelineFrame = tl.playheadFrame
                                                )
                                            }
                                        )
                                    }
                                }
                            )
                            ResolvePillButton(
                                text = if (selectedClip.showRetimeControls) "Hide Retime HUD" else "Retime Controls",
                                height = 22.dp,
                                onClick = {
                                    mutateSelectedClip { it.copy(showRetimeControls = !it.showRetimeControls) }
                                }
                            )
                        }
                        val retimeOpts = listOf("Project Settings", "Nearest", "Frame Blend", "Optical Flow")
                        InspectorDropdownRow(
                            label = "Retime Process",
                            selectedLabel = props.retimeProcess,
                            options = retimeOpts,
                            onSelectIndex = { idx ->
                                val opt = retimeOpts.getOrElse(idx) { "Project Settings" }
                                mutateProps { it.copy(retimeProcess = opt) }
                            }
                        )
                    }

                    // 6. Stabilization
                    ResolveInspectorSection(
                        title = "Stabilization",
                        enabled = props.stabilizationEnabled,
                        onToggleEnabled = { en -> mutateProps { it.copy(stabilizationEnabled = en) } },
                        initiallyExpanded = false,
                        presets = presetsFor(InspectorSectionType.STABILIZATION),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.STABILIZATION, props) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeSelectedClipIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = { mutateProps { it.copy(stabilizationEnabled = false, stabilizationMode = "Perspective") } }
                    ) {
                        val stabModes = listOf("Perspective", "Similarity", "Translation")
                        InspectorDropdownRow(
                            label = "Mode",
                            selectedLabel = props.stabilizationMode,
                            options = stabModes,
                            onSelectIndex = { idx ->
                                val m = stabModes.getOrElse(idx) { "Perspective" }
                                mutateProps { it.copy(stabilizationMode = m) }
                            }
                        )
                        ResolvePillButton(
                            text = "Stabilize",
                            onClick = {
                                mutateSelectedClip("Stabilized ${selectedClip.name} (${props.stabilizationMode})") { c ->
                                    c.copy(properties = c.properties.copy(stabilizationEnabled = true, zoomX = maxOf(c.properties.zoomX, 1.04f), zoomY = maxOf(c.properties.zoomY, 1.04f)))
                                }
                            },
                            height = 22.dp
                        )
                    }

                    // 7. Lens Correction
                    ResolveInspectorSection(
                        title = "Lens Correction",
                        initiallyExpanded = false,
                        presets = presetsFor(InspectorSectionType.LENS_CORRECTION),
                        onSavePreset = { name -> controller.saveInspectorPreset(name, InspectorSectionType.LENS_CORRECTION, props) },
                        onApplyPreset = { preset -> controller.applyInspectorPreset(preset.id, activeSelectedClipIds()) },
                        onDeletePreset = { preset -> controller.deleteInspectorPreset(preset.id) },
                        onReset = { mutateProps { it.copy(lensDistortion = 0f) } }
                    ) {
                        ResolveParameterSlider(
                            label = "Distortion",
                            value = props.lensDistortion,
                            valueRange = -1.0f..1.0f,
                            onValueChange = { v -> mutateProps { it.copy(lensDistortion = v) } },
                            defaultValue = 0f,
                            decimals = 3
                        )
                    }
                }

                else -> {
                    // Secondary Inspector Tabs (`Audio`, `Effects`, `Transition`, `Image`, `File`) — 補助5タブの描画委譲
                    NleInspectorSecondaryTabsContent(
                        activeTab = activeTab,
                        controller = controller,
                        project = project,
                        timeline = timeline,
                        selectedClip = selectedClip,
                        linkedAudioClip = linkedAudioClip,
                        mediaItem = mediaItem,
                        props = props,
                        playheadFrame = playheadFrame,
                        activeAudioTargetIds = ::activeAudioTargetIds,
                        presetsFor = ::presetsFor,
                        onMutateSelectedClip = ::mutateSelectedClip,
                        onMutateAudioClipAndProps = ::mutateAudioClipAndProps
                    )
                }
            }
        }
    }
}
