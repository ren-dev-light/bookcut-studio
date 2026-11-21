/**
 * BookCut Studio — Edit Page Effects Library, 17-Filter Edit Index, Sound Library & Immediate Drag Modifier
 * (`EditToolboxIndexAndSoundPanels.kt`).
 *
 * Houses the remaining left-dock editorial asset & inspection panels for the Edit Page:
 * - [EditEffectsLibraryPanel]: Categorized Toolbox (`Video Transitions`, `Audio Transitions`, `Titles`,
 *   `Generators` including `VFX Composition` / legacy `Fusion Composition` compatibility, `Studio FX`,
 *   `Audio FX`, `OGraf Packages`, and `Favorites`) supporting click-to-apply and drag-to-timeline/clip.
 * - [EditIndexPanel]: Searchable event list (`Edit Index | Tracks | Markers`) with all 17 editorial filter
 *   chips (`All`, `Video`, `Audio`, `Offline`, `VFX`, `Color`, `Flags`, `Markers`, `Retime`, etc.) that
 *   seeks the playhead and selects the target clip on click.
 * - [EditSoundLibraryPanel]: Searchable Foley & SFX library (`***` wildcard lists all sound assets) with
 *   instant playhead insertion onto patched audio tracks.
 * - [editImmediateDesktopDragSource]: `pointerInput(Unit)` immediate drag modifier without long-press delay.
 *
 * 【日本語概要】
 * BookCut Studio — エフェクトライブラリ・17種フィルタ編集インデックス・サウンドライブラリ＆即時ドラッグ修飾子
 * (`EditToolboxIndexAndSoundPanels.kt`)。
 * - [EditEffectsLibraryPanel]：トランジション、タイトル、ジェネレーター（`VFX Composition` および互換 `Fusion Composition` 対応）、
 *   映像／音声FX、OGrafパッケージ、お気に入りを統合したエフェクトライブラリ（クリック適用＆ドラッグ配置対応）。
 * - [EditIndexPanel]：17種類のフィルタチップを備え、クリックで該当タイムコードへジャンプ＆選択する編集インデックス。
 * - [EditSoundLibraryPanel]：`***` 全件検索に対応し、プレイヘッド位置へ効果音を即時配置できるサウンドライブラリ。
 * - [editImmediateDesktopDragSource]：長押し不要で即座にドラッグを開始するデスクトップ／タッチ共通ポインタ修飾子。
 */

package io.github.bookcut.studio.ui.edit

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.engine.nle.EditActionType
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Catalog entry inside the Edit Page Effects Library representing a built-in or OGraf transition, title,
 * generator, subtitle track template, video FX, or audio FX.
 *
 * 【日本語】エフェクトライブラリ内のトランジション・タイトル・ジェネレーター・字幕・映像／音声FX・OGraf項目を表すモデル。
 */
internal data class ToolboxEntry(
    val category: String,
    val name: String,
    val kind: String, // "VideoTransition", "AudioTransition", "Title", "Generator", "Subtitle", "VideoFX", "AudioFX", "OgrafTitle", "OgrafGenerator", "OgrafFX"
    val ografManifest: OgrafManifest? = null,
    val badge: String? = null
)

internal val EDIT_TOOLBOX_ENTRIES = listOf(
    // Video Transitions
    ToolboxEntry("Video Transitions", "Cross Dissolve", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Additive Dissolve", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Dip To Color Dissolve", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Non-Additive Dissolve", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Smooth Cut", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Blur Dissolve", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Diamond Iris", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Oval Iris", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Barn Door", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Push", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Slide", "VideoTransition"),
    ToolboxEntry("Video Transitions", "Split", "VideoTransition"),
    // Audio Transitions
    ToolboxEntry("Audio Transitions", "Cross Fade 0 dB", "AudioTransition"),
    ToolboxEntry("Audio Transitions", "Cross Fade +3 dB", "AudioTransition"),
    ToolboxEntry("Audio Transitions", "Cross Fade -3 dB", "AudioTransition"),
    // Titles & Subtitles
    ToolboxEntry("Titles", "Text+", "Title"),
    ToolboxEntry("Titles", "Text", "Title"),
    ToolboxEntry("Titles", "MultiText", "Title"),
    ToolboxEntry("Titles", "Lower Third", "Title"),
    ToolboxEntry("Titles", "Scroll", "Title"),
    ToolboxEntry("Titles", "Subtitles", "Subtitle"),
    // Adjustment Clip & Native Broadcast Generators
    ToolboxEntry("Generators", "Adjustment Clip", "Generator"),
    ToolboxEntry("Generators", "VFX Composition", "Generator"),
    ToolboxEntry("Generators", "SMPTE Color Bar", "Generator"),
    ToolboxEntry("Generators", "EBU Color Bar", "Generator"),
    ToolboxEntry("Generators", "HDR BT.2111 Color Bar", "Generator"),
    ToolboxEntry("Generators", "100 mV Steps", "Generator"),
    ToolboxEntry("Generators", "10 Step", "Generator"),
    ToolboxEntry("Generators", "Grey Scale", "Generator"),
    ToolboxEntry("Generators", "YCbCr Ramp", "Generator"),
    ToolboxEntry("Generators", "Window", "Generator"),
    ToolboxEntry("Generators", "Solid Color", "Generator"),
    ToolboxEntry("Generators", "Four Color Gradient", "Generator"),
    ToolboxEntry("Generators", "Noise Gradient", "Generator"),
    // Studio FX (Real Pixel Shaders in TimelineFrameCompositor)
    ToolboxEntry("Studio FX", "Gaussian Blur", "VideoFX"),
    ToolboxEntry("Studio FX", "Box Blur", "VideoFX"),
    ToolboxEntry("Studio FX", "Directional Blur", "VideoFX"),
    ToolboxEntry("Studio FX", "Zoom Blur", "VideoFX"),
    ToolboxEntry("Studio FX", "Radial Blur", "VideoFX"),
    ToolboxEntry("Studio FX", "Glow", "VideoFX"),
    ToolboxEntry("Studio FX", "Light Rays", "VideoFX"),
    ToolboxEntry("Studio FX", "Halation", "VideoFX"),
    ToolboxEntry("Studio FX", "Vignette", "VideoFX"),
    ToolboxEntry("Studio FX", "Film Grain", "VideoFX"),
    ToolboxEntry("Studio FX", "Film Look Creator", "VideoFX"),
    ToolboxEntry("Studio FX", "Chromatic Aberration", "VideoFX"),
    ToolboxEntry("Studio FX", "Prism Blur", "VideoFX"),
    ToolboxEntry("Studio FX", "Mosaic Blur", "VideoFX"),
    ToolboxEntry("Studio FX", "Drop Shadow", "VideoFX"),
    ToolboxEntry("Studio FX", "Camera Shake", "VideoFX"),
    ToolboxEntry("Studio FX", "Sharpen", "VideoFX"),
    ToolboxEntry("Studio FX", "Contrast Pop", "VideoFX"),
    // Audio FX
    ToolboxEntry("Audio FX", "Dialogue Leveler", "AudioFX"),
    ToolboxEntry("Audio FX", "Voice Isolation", "AudioFX"),
    ToolboxEntry("Audio FX", "Noise Reduction", "AudioFX"),
    ToolboxEntry("Audio FX", "Reverb", "AudioFX"),
    ToolboxEntry("Audio FX", "Limiter", "AudioFX"),
    ToolboxEntry("Audio FX", "Compressor", "AudioFX")
)

/**
 * Edit Page Lower-Left Effects Library (`Toolbox`, `Studio FX`, `Audio FX`) with immediate desktop drag-and-drop.
 *
 * 【日本語】トランジション・タイトル・ジェネレーター・Studio FX・Audio FX・OGrafを収めたエフェクトライブラリ（即時ドラッグ＆ドロップ対応）。
 */
@Composable
fun EditEffectsLibraryPanel(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    modifier: Modifier = Modifier,
    onDragMoveInRoot: ((Offset) -> Unit)? = null,
    onCommitDropPayload: ((ResolveDragPayload, Offset) -> Unit)? = null
) {
    val categories = listOf("All", "Favorites", "Video Transitions", "Audio Transitions", "Titles", "Generators", "Studio FX", "Audio FX")
    var selectedCategory by remember { mutableStateOf("All") }
    var searchQuery by remember { mutableStateOf("") }
    var headerMenuOpen by remember { mutableStateOf(false) }

    val allToolboxEntries = remember(state.installedTemplatePackages) {
        val activePackages = state.installedTemplatePackages
            .ifEmpty { OgrafAndLottieEngine.builtInStarterPackages() }
            .filter { !it.archived }
        val ografEntries = activePackages.flatMap { pkg ->
            val pkgBadge = if (pkg.sourceFormat.equals("Workshop", ignoreCase = true)) "Workshop" else "OGraf"
            pkg.templates.map { manifest ->
                val catLower = manifest.category.lowercase(Locale.US)
                val (mappedCat, mappedKind) = when {
                    catLower.contains("generator") -> "Generators" to "OgrafGenerator"
                    catLower.contains("transition") -> "Video Transitions" to "VideoTransition"
                    catLower.contains("effect") || catLower.contains("fx") -> "Studio FX" to "OgrafFX"
                    else -> "Titles" to "OgrafTitle"
                }
                ToolboxEntry(
                    category = mappedCat,
                    name = manifest.name,
                    kind = mappedKind,
                    ografManifest = manifest,
                    badge = pkgBadge
                )
            }
        }
        EDIT_TOOLBOX_ENTRIES + ografEntries
    }

    val visibleEntries = remember(allToolboxEntries, selectedCategory, searchQuery, state.favoriteEffectIds) {
        allToolboxEntries.filter { entry ->
            val catOk = when (selectedCategory) {
                "All" -> true
                "Favorites" -> entry.name in state.favoriteEffectIds
                else -> entry.category == selectedCategory
            }
            val qOk = searchQuery.isBlank() ||
                entry.name.contains(searchQuery.trim(), ignoreCase = true) ||
                (entry.badge?.contains(searchQuery.trim(), ignoreCase = true) == true)
            catOk && qOk
        }
    }

    fun applyToolboxEntry(entry: ToolboxEntry) {
        val ensuredTl = state.activeProject.activeTimeline ?: controller.ensureActiveTimelineForEdit(null)
        val fps = (if (ensuredTl.useCustomSettings) ensuredTl.customFps else state.activeProject.settings.timelineFrameRate)
            .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        when (entry.kind) {
            "VideoTransition", "AudioTransition" -> {
                val isAudioTrans = entry.kind == "AudioTransition"
                val durFrames = if (entry.name == "Smooth Cut") 6L else 24L
                val targetType = if (isAudioTrans) TrackType.AUDIO else TrackType.VIDEO
                val activeEp = state.selectedEditPoint?.takeIf { it.trackType == targetType }
                val centeredEp = activeEp?.let { ep ->
                    if (ep.outgoingClipId != null && ep.incomingClipId != null) {
                        ep.copy(side = EditPointSide.ROLL, isTransitionSelected = true)
                    } else {
                        ep.copy(isTransitionSelected = true)
                    }
                }
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Applied ${entry.name}") { p ->
                    p.copy(
                        timelines = p.timelines.map { t ->
                            if (t.id != ensuredTl.id) {
                                t
                            } else if (centeredEp != null) {
                                TimelineEditEngine.applyTransitionAtEditPoint(
                                    timeline = t,
                                    editPoint = centeredEp,
                                    transition = TransitionSpec(entry.name, durFrames, "Center"),
                                    applyLinkedAudioCrossfade = !isAudioTrans && state.editLinkedSelection
                                )
                            } else {
                                TimelineEditEngine.applyTransitionSmart(
                                    timeline = t,
                                    transition = TransitionSpec(entry.name, durFrames, "Center"),
                                    targetTrackType = targetType,
                                    selectedClipIds = state.selectedTimelineClipIds,
                                    targetCutFrameOverride = null
                                )
                            }
                        }
                    )
                }
                val jpName = when (entry.name) {
                    "Cross Dissolve" -> "クロスディゾルブ"
                    "Smooth Cut" -> "スムースカット"
                    else -> entry.name
                }
                val isJa = state.userPreferences.uiLanguage.contains("ja", ignoreCase = true) ||
                    state.userPreferences.uiLanguage.contains("日本語")
                val banner = if (isJa) {
                    "$jpName (${durFrames}f) をカット点に適用しました"
                } else {
                    "Applied ${entry.name} (${durFrames}f) at cut"
                }
                controller.updateUi { ui ->
                    ui.copy(
                        selectedEditPoint = centeredEp ?: ui.selectedEditPoint,
                        statusBannerMessage = banner
                    )
                }
            }
            "OgrafTitle", "OgrafGenerator" -> {
                val manifest = entry.ografManifest ?: return
                val targetTrackIndex = (ensuredTl.tracks.filter { it.type == TrackType.VIDEO && !it.isLocked }.maxOfOrNull { it.index } ?: 2)
                    .coerceAtLeast(state.patchedVideoTrackIndex.coerceAtLeast(2))
                val durFrames = (manifest.defaultClipDurationSeconds() * fps).roundToLong().coerceAtLeast(24L)
                val newClip = TimelineClip(
                    id = "tl_ograf_${UUID.randomUUID().toString().take(6)}",
                    mediaPoolItemId = null,
                    name = manifest.name,
                    trackType = TrackType.VIDEO,
                    trackIndex = targetTrackIndex,
                    recordStartFrame = ensuredTl.playheadFrame,
                    durationFrames = durFrames,
                    sourceMaxFrames = durFrames * 4L,
                    generatorType = "OGraf:${manifest.id}",
                    ografTemplateId = manifest.id,
                    ografValues = manifest.defaultValuesMap(),
                    ografScheduledActions = manifest.buildInitialSchedule(durFrames, fps)
                )
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Placed ${manifest.name} on V$targetTrackIndex") { p ->
                    p.copy(
                        timelines = p.timelines.map { t ->
                            if (t.id != ensuredTl.id) t else {
                                val withTrk = TimelineEditEngine.ensureTrackExists(t, TrackType.VIDEO, targetTrackIndex)
                                val cleared = TimelineEditEngine.clearRangesPreservingLinks(
                                    clips = withTrk.clips,
                                    ranges = listOf(Triple(TrackType.VIDEO, targetTrackIndex, newClip.recordStartFrame to newClip.recordEndFrame))
                                )
                                withTrk.copy(clips = cleared + newClip)
                            }
                        }
                    )
                }
                controller.updateUi { it.copy(selectedTimelineClipIds = setOf(newClip.id)) }
            }
            "Title", "Generator" -> {
                val targetTrackIndex = (ensuredTl.tracks.filter { it.type == TrackType.VIDEO && !it.isLocked }.maxOfOrNull { it.index } ?: 2)
                    .coerceAtLeast(state.patchedVideoTrackIndex.coerceAtLeast(2))
                val defaultTitleText = when {
                    entry.name == "Scroll" -> "Directed by\nDirector Name\nExecutive Producer\nStudio Production"
                    entry.kind == "Title" -> entry.name
                    else -> ""
                }
                val projW = state.activeProject.settings.timelineResolutionWidth.coerceAtLeast(1)
                val projH = state.activeProject.settings.timelineResolutionHeight.coerceAtLeast(1)
                val clipProps = TimelineClipProperties(
                    textContent = defaultTitleText
                )
                val initialFusionComp = when {
                    entry.name.equals("VFX Composition", ignoreCase = true) ||
                        entry.name.equals("Node Composition", ignoreCase = true) ||
                        entry.name.equals("Fusion Composition", ignoreCase = true) ->
                        FusionComposition.emptyGeneratorComposition()
                    entry.name.equals("Text+", ignoreCase = true) ->
                        FusionFlowEngine.syncClipPropsToFusionTextPlus(
                            clipProps,
                            FusionComposition.defaultTextPlus(
                                clipProps.textContent.ifEmpty { "Text+" },
                                clipProps.fontSize,
                                projH
                            ),
                            projH,
                            projW
                        )
                    else -> FusionComposition.defaultPassthrough()
                }
                val newClip = TimelineClip(
                    id = "tl_gen_${UUID.randomUUID().toString().take(6)}",
                    mediaPoolItemId = null,
                    name = entry.name,
                    trackType = TrackType.VIDEO,
                    trackIndex = targetTrackIndex,
                    recordStartFrame = ensuredTl.playheadFrame,
                    durationFrames = if (entry.name == "Scroll") 120L else 72L,
                    generatorType = entry.name,
                    properties = clipProps,
                    fusionComposition = initialFusionComp
                )
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Placed ${entry.name} on V$targetTrackIndex") { p ->
                    p.copy(
                        timelines = p.timelines.map { t ->
                            if (t.id != ensuredTl.id) t else {
                                val withTrk = TimelineEditEngine.ensureTrackExists(t, TrackType.VIDEO, targetTrackIndex)
                                val cleared = TimelineEditEngine.clearRangesPreservingLinks(
                                    clips = withTrk.clips,
                                    ranges = listOf(Triple(TrackType.VIDEO, targetTrackIndex, newClip.recordStartFrame to newClip.recordEndFrame))
                                )
                                withTrk.copy(clips = cleared + newClip)
                            }
                        }
                    )
                }
                controller.updateUi { it.copy(selectedTimelineClipIds = setOf(newClip.id)) }
            }
            "Subtitle" -> {
                val activeSt = ensuredTl.tracks.firstOrNull { it.type == TrackType.SUBTITLE && it.isEnabled && !it.isLocked }
                    ?: ensuredTl.tracks.firstOrNull { it.type == TrackType.SUBTITLE && !it.isLocked }
                val stIdx = activeSt?.index ?: 1
                val subClip = TimelineClip(
                    id = "tl_sub_${UUID.randomUUID().toString().take(6)}",
                    mediaPoolItemId = null,
                    name = "Subtitle",
                    trackType = TrackType.SUBTITLE,
                    trackIndex = stIdx,
                    recordStartFrame = ensuredTl.playheadFrame,
                    durationFrames = 60L,
                    properties = TimelineClipProperties(textContent = "New Caption", subtitleRegion = 1)
                )
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added Subtitle caption on ST$stIdx") { p ->
                    p.copy(
                        deliverSettings = p.deliverSettings.copy(exportSubtitle = true),
                        timelines = p.timelines.map { t ->
                            if (t.id != ensuredTl.id) t else {
                                val withSt = TimelineEditEngine.ensureTrackExists(t, TrackType.SUBTITLE, stIdx)
                                val cleared = TimelineEditEngine.clearRangesPreservingLinks(
                                    clips = withSt.clips,
                                    ranges = listOf(Triple(TrackType.SUBTITLE, stIdx, subClip.recordStartFrame to subClip.recordEndFrame))
                                )
                                withSt.copy(clips = cleared + subClip)
                            }
                        }
                    )
                }
                controller.updateUi { it.copy(selectedTimelineClipIds = setOf(subClip.id)) }
            }
            else -> {
                val isAudioFx = entry.kind == "AudioFX" || entry.category == "Audio FX"
                val desiredType = if (isAudioFx) TrackType.AUDIO else TrackType.VIDEO
                val baseSelected = ensuredTl.clips.filter { it.id in state.selectedTimelineClipIds }
                val routedSelectedIds: Set<String> = if (baseSelected.isNotEmpty()) {
                    val directTyped = baseSelected.filter { it.trackType == desiredType }.map { it.id }.toSet()
                    if (directTyped.isNotEmpty()) {
                        directTyped
                    } else {
                        val viaLinked = baseSelected.mapNotNull { sel ->
                            sel.linkedClipId?.let { lid ->
                                ensuredTl.clips.firstOrNull { it.id == lid && it.trackType == desiredType }?.id
                            }
                        }.toSet()
                        viaLinked.ifEmpty {
                            if (!isAudioFx) baseSelected.map { it.id }.toSet() else emptySet()
                        }
                    }
                } else {
                    emptySet()
                }
                val targetIds = routedSelectedIds.takeIf { it.isNotEmpty() }
                    ?: ensuredTl.clips.firstOrNull { c ->
                        c.trackType == desiredType &&
                            ensuredTl.playheadFrame in c.recordStartFrame until c.recordEndFrame
                    }?.let { setOf(it.id) }
                    ?: ensuredTl.clips.firstOrNull { it.trackType == desiredType }?.let { setOf(it.id) }
                    ?: if (!isAudioFx) ensuredTl.clips.firstOrNull()?.let { setOf(it.id) } else null
                if (targetIds == null) {
                    if (isAudioFx) {
                        controller.updateUi {
                            it.copy(statusBannerMessage = "Select or place an Audio clip to apply Audio FX")
                        }
                    }
                    return
                }
                val ografManifest = entry.ografManifest
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Added ${entry.name}") { p ->
                    p.copy(
                        timelines = p.timelines.map { t ->
                            if (t.id != ensuredTl.id) t else t.copy(
                                clips = t.clips.map { c ->
                                    if (c.id !in targetIds) c else {
                                        val fx = if (ografManifest != null) {
                                            AppliedEffectInstance(
                                                id = "fx_${UUID.randomUUID().toString().take(6)}",
                                                effectId = ografManifest.id,
                                                displayName = ografManifest.name,
                                                category = "OGraf FX",
                                                parameters = mapOf("Amount" to 1.0f, "Blend" to 1.0f)
                                            )
                                        } else {
                                            AppliedEffectInstance(
                                                id = "fx_${UUID.randomUUID().toString().take(6)}",
                                                effectId = entry.name.lowercase(Locale.US).replace(' ', '_'),
                                                displayName = entry.name,
                                                category = entry.category,
                                                parameters = mapOf("Amount" to 0.5f)
                                            )
                                        }
                                        c.copy(effects = c.effects + fx)
                                    }
                                }
                            )
                        }
                    )
                }
            }
        }
    }

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(0.5.dp, ResolveColors.DockGutter)
    ) {
        ResolvePanelHeader(
            title = "Effects",
            subtitle = "Toolbox (${visibleEntries.size})",
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .height(20.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ResolveColors.CoralRedDim)
                            .border(0.5.dp, ResolveColors.CoralRed, RoundedCornerShape(3.dp))
                            .clickable {
                                controller.updateUi {
                                    it.copy(
                                        editingWorkshopTemplateId = null,
                                        showMotionGraphicsWorkshopModal = true
                                    )
                                }
                            }
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = rStr("+ Workshop", "+ ワークショップ"),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextPrimary
                        )
                    }
                    Box {
                        Icon(
                            imageVector = Icons.Default.MoreHoriz,
                            contentDescription = "Effects Library Menu",
                            tint = ResolveColors.TextSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { headerMenuOpen = true }
                        )
                        DropdownMenu(
                            expanded = headerMenuOpen,
                            onDismissRequest = { headerMenuOpen = false },
                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = rAuto("Motion Graphics Workshop..."),
                                        fontSize = 11.sp,
                                        color = ResolveColors.TextPrimary
                                    )
                                },
                                onClick = {
                                    headerMenuOpen = false
                                    controller.updateUi {
                                        it.copy(
                                            editingWorkshopTemplateId = null,
                                            showMotionGraphicsWorkshopModal = true
                                        )
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = rAuto("Template & Package Manager..."),
                                        fontSize = 11.sp,
                                        color = ResolveColors.TextPrimary
                                    )
                                },
                                onClick = {
                                    headerMenuOpen = false
                                    controller.updateUi { it.copy(showPackageManagerModal = true) }
                                }
                            )
                            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = rStr("Import .drfx / .ograf...", ".drfx / .ograf を読み込む..."),
                                        fontSize = 11.sp,
                                        color = ResolveColors.CoralRed
                                    )
                                },
                                onClick = {
                                    headerMenuOpen = false
                                    controller.requestImportTemplateBundle()
                                }
                            )
                        }
                    }
                }
            }
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Search, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
            ResolveTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = rStr("Search Effects, Titles, OGraf...", "エフェクト・タイトル・OGrafを検索..."),
                modifier = Modifier.weight(1f)
            )
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Column(
                modifier = Modifier
                    .width(118.dp)
                    .fillMaxHeight()
                    .background(ResolveColors.SubToolbarBg)
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                categories.forEach { cat ->
                    val sel = selectedCategory == cat
                    Text(
                        text = rAuto(cat),
                        fontSize = 10.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (sel) ResolveColors.ElevatedCardBg else Color.Transparent)
                            .clickable { selectedCategory = cat }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxHeight().padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(
                    items = visibleEntries,
                    key = { idx, entry -> "${idx}_${entry.category}_${entry.ografManifest?.id ?: entry.name}" }
                ) { _, entry ->
                    var effectMenuOpen by remember { mutableStateOf(false) }
                    var effectMenuOffset by remember { mutableStateOf(Offset.Zero) }
                    val isFav = entry.name in state.favoriteEffectIds
                    val isTransition = entry.kind == "VideoTransition" || entry.kind == "AudioTransition"
                    val isStandardTransition = when (entry.kind) {
                        "VideoTransition" -> state.standardVideoTransitionType == entry.name
                        "AudioTransition" -> state.standardAudioTransitionType == entry.name
                        else -> false
                    }
                    val payload = remember(entry.name, entry.kind, entry.category, entry.ografManifest?.id) {
                        val dragEffectId = when {
                            (entry.kind == "OgrafTitle" || entry.kind == "OgrafGenerator") && entry.ografManifest != null ->
                                "OGraf:${entry.ografManifest.id}"
                            entry.kind == "OgrafFX" && entry.ografManifest != null ->
                                entry.ografManifest.id
                            else -> entry.kind
                        }
                        val dragCategory = if (entry.kind == "OgrafFX") "OGraf FX" else entry.category
                        ResolveDragPayload.EffectTemplate(
                            effectId = dragEffectId,
                            displayName = entry.name,
                            category = dragCategory
                        )
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .editImmediateDesktopDragSource(
                                    payload = payload,
                                    controller = controller,
                                    onDragMoveInRoot = onDragMoveInRoot,
                                    onCommitDropPayload = onCommitDropPayload
                                )
                                .desktopContextMenu { offset ->
                                    effectMenuOffset = offset
                                    effectMenuOpen = true
                                }
                                .clip(RoundedCornerShape(3.dp))
                                .background(ResolveColors.InputFieldBg)
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                                .clickable { applyToolboxEntry(entry) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DragGripIcon(
                                payload = payload,
                                controller = controller,
                                onDragMoveInRoot = onDragMoveInRoot,
                                onCommitDropPayload = onCommitDropPayload
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(entry.name, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (entry.badge != null) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(
                                                    if (entry.badge == "Workshop") Color(0x33EE5340) else Color(0x33F59E0B)
                                                )
                                                .border(
                                                    0.5.dp,
                                                    if (entry.badge == "Workshop") ResolveColors.CoralRed else Color(0xFFF59E0B),
                                                    RoundedCornerShape(3.dp)
                                                )
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = entry.badge,
                                                fontSize = 7.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (entry.badge == "Workshop") ResolveColors.CoralRed else Color(0xFFFBBF24)
                                            )
                                        }
                                    }
                                    if (isFav) {
                                        Icon(
                                            imageVector = Icons.Default.Star,
                                            contentDescription = "Favorite",
                                            tint = Color(0xFFF59E0B),
                                            modifier = Modifier.size(10.dp)
                                        )
                                    }
                                    if (isStandardTransition) {
                                        Text(
                                            text = "STD",
                                            fontSize = 7.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = ResolveColors.CoralRed
                                        )
                                    }
                                }
                                Text(rAuto(entry.category), fontSize = 8.sp, color = ResolveColors.TextMuted)
                            }
                            Text("+ Apply", fontSize = 9.sp, color = ResolveColors.CoralRed, fontWeight = FontWeight.Medium)
                        }

                        ResolveCursorContextMenu(
                            expanded = effectMenuOpen,
                            cursorOffsetPx = effectMenuOffset,
                            onDismissRequest = { effectMenuOpen = false },
                            items = buildList {
                                add(
                                    ResolveContextMenuEntry(
                                        label = "Apply to Selected Timeline Clip(s)",
                                        isDividerAfter = true,
                                        onClick = { applyToolboxEntry(entry) }
                                    )
                                )
                                if (entry.ografManifest != null) {
                                    add(
                                        ResolveContextMenuEntry(
                                            label = rAuto("Motion Graphics Workshop..."),
                                            isDividerAfter = true,
                                            onClick = {
                                                controller.updateUi {
                                                    it.copy(
                                                        editingWorkshopTemplateId = entry.ografManifest.id,
                                                        showMotionGraphicsWorkshopModal = true
                                                    )
                                                }
                                            }
                                        )
                                    )
                                }
                                add(
                                    ResolveContextMenuEntry(
                                        label = if (isFav) "Remove from Favorites" else "Add to Favorites",
                                        isDividerAfter = isTransition,
                                        onClick = {
                                            controller.updateUi { ui ->
                                                val nextFavs = if (isFav) ui.favoriteEffectIds - entry.name else ui.favoriteEffectIds + entry.name
                                                ui.copy(
                                                    favoriteEffectIds = nextFavs,
                                                    statusBannerMessage = if (isFav) "Removed '${entry.name}' from Favorites" else "Added '${entry.name}' to Favorites"
                                                )
                                            }
                                        }
                                    )
                                )
                                if (isTransition) {
                                    add(
                                        ResolveContextMenuEntry(
                                            label = "Set as Standard Transition",
                                            isChecked = isStandardTransition,
                                            onClick = {
                                                controller.updateUi { ui ->
                                                    if (entry.kind == "AudioTransition") {
                                                        ui.copy(
                                                            standardAudioTransitionType = entry.name,
                                                            statusBannerMessage = "Standard Audio Transition set to '${entry.name}'"
                                                        )
                                                    } else {
                                                        ui.copy(
                                                            standardVideoTransitionType = entry.name,
                                                            statusBannerMessage = "Standard Video Transition set to '${entry.name}'"
                                                        )
                                                    }
                                                }
                                            }
                                        )
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

internal val EDIT_INDEX_17_FILTERS = listOf(
    "All",
    "Video",
    "Audio",
    "Subtitles",
    "Offline",
    "VFX",
    "Color",
    "Flags",
    "Markers",
    "Keyframes",
    "SpeedChange",
    "Transitions",
    "Compound",
    "Multicam",
    "Adjustment",
    "Generators",
    "Titles"
)

/**
 * Edit Index (`Edit Index | Tracks | Markers`) with all 17 filter pills.
 *
 * 【日本語】17種の抽出フィルタピルを備えた編集インデックス（イベント一覧・トラック状態・マーカー一覧）。
 */
@Composable
fun EditIndexPanel(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val rawFps = if (timeline?.useCustomSettings == true) timeline.customFps else project.settings.timelineFrameRate
    val fps = rawFps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    var tab by remember { mutableStateOf("Edit Index") }
    var activeFilter by remember { mutableStateOf("All") }
    var searchQuery by remember { mutableStateOf("") }

    val mediaMap = remember(project.mediaPool) {
        project.mediaPool.associateBy { it.id }
    }

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(0.5.dp, ResolveColors.DockGutter)
    ) {
        ResolvePanelHeader(title = "Index", subtitle = timeline?.name ?: "")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("Edit Index", "Tracks", "Markers").forEach { t ->
                val active = tab == t
                Text(
                    text = t,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                    modifier = Modifier.clickable { tab = t }.padding(vertical = 4.dp)
                )
            }
            Spacer(Modifier.weight(1f))
            ResolveTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search index...",
                modifier = Modifier.width(120.dp)
            )
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        if (timeline == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No Active Timeline", fontSize = 11.sp, color = ResolveColors.TextMuted)
            }
        } else {
            when (tab) {
                "Edit Index" -> {
                    // 17 Filter Pills Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ResolveColors.SubToolbarBg)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        EDIT_INDEX_17_FILTERS.forEach { pill ->
                            val active = activeFilter == pill
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                                    .border(
                                        width = 0.5.dp,
                                        color = if (active) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .clickable { activeFilter = pill }
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = pill,
                                    fontSize = 8.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) ResolveColors.CoralRed else ResolveColors.TextSecondary
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                    val filteredClips = remember(timeline.clips, mediaMap, activeFilter, searchQuery) {
                        timeline.clips
                            .filter { c -> matchesEditIndexFilter(c, mediaMap[c.mediaPoolItemId], activeFilter) }
                            .filter { c ->
                                searchQuery.isBlank() ||
                                    c.name.contains(searchQuery.trim(), ignoreCase = true) ||
                                    c.properties.textContent.contains(searchQuery.trim(), ignoreCase = true)
                            }
                            .sortedWith(compareBy({ it.recordStartFrame }, { it.trackType.ordinal }, { it.trackIndex }))
                    }

                    if (filteredClips.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No events matching '$activeFilter'", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().padding(4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            itemsIndexed(
                                items = filteredClips,
                                key = { idx, c -> "${idx}_${c.id}" }
                            ) { idx, c ->
                                val isSel = c.id in state.selectedTimelineClipIds
                                val trCode = when (c.trackType) {
                                    TrackType.SUBTITLE -> "ST${c.trackIndex}"
                                    else -> "${c.trackType.name.first()}${c.trackIndex}"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(if (isSel) ResolveColors.ElevatedCardBg else ResolveColors.InputFieldBg, RoundedCornerShape(2.dp))
                                        .clickable {
                                            controller.seekTimelineFrame(c.recordStartFrame)
                                            val nextSel = TimelineEditEngine.expandWithLinkedIfEnabled(
                                                timeline = timeline,
                                                clipIds = setOf(c.id),
                                                expandLinked = state.editLinkedSelection
                                            )
                                            controller.updateUi { it.copy(selectedTimelineClipIds = nextSel) }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text("${idx + 1}", fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.TextMuted, modifier = Modifier.width(20.dp))
                                    Text(trCode, fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = ResolveColors.CoralRed, modifier = Modifier.width(26.dp))
                                    Text(c.name, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    if (abs(c.properties.speedPercent - 100f) > 0.5f || c.properties.reverseSpeed) {
                                        Text(
                                            text = "${if (c.properties.reverseSpeed) "-" else ""}${c.properties.speedPercent.toInt()}%",
                                            fontSize = 8.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color(0xFFF59E0B)
                                        )
                                    }
                                    Text(
                                        TimecodeUtils.framesToTimecode(c.recordStartFrame, fps, timeline.startTimecode),
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
                "Tracks" -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(
                            items = timeline.tracks,
                            key = { idx, tr -> "${idx}_${tr.id}" }
                        ) { _, tr ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${tr.type.name.take(2)}${tr.index} — ${tr.name}", fontSize = 10.sp, color = ResolveColors.TextPrimary)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = if (tr.isSyncLocked) "SYNC" else "UNSYNC",
                                        fontSize = 9.sp,
                                        color = if (tr.isSyncLocked) Color(0xFF38BDF8) else ResolveColors.TextMuted,
                                        modifier = Modifier.clickable {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                                proj.copy(
                                                    timelines = proj.timelines.map { tl ->
                                                        if (tl.id != timeline.id) tl else tl.copy(
                                                            tracks = tl.tracks.map { if (it.id == tr.id) it.copy(isSyncLocked = !it.isSyncLocked) else it }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                    Text(
                                        text = if (tr.isEnabled) "ON" else "OFF",
                                        fontSize = 9.sp,
                                        color = if (tr.isEnabled) ResolveColors.MeterSafeGreen else ResolveColors.TextMuted,
                                        modifier = Modifier.clickable {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                                proj.copy(
                                                    timelines = proj.timelines.map { tl ->
                                                        if (tl.id == timeline.id) TimelineEditEngine.toggleTrackEnabled(tl, tr.id) else tl
                                                    }
                                                )
                                            }
                                        }
                                    )
                                    Text(
                                        text = if (tr.isLocked) "LOCKED" else "UNLOCKED",
                                        fontSize = 9.sp,
                                        color = if (tr.isLocked) ResolveColors.CoralRed else ResolveColors.TextSecondary,
                                        modifier = Modifier.clickable {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                                proj.copy(
                                                    timelines = proj.timelines.map { tl ->
                                                        if (tl.id != timeline.id) tl else tl.copy(
                                                            tracks = tl.tracks.map { if (it.id == tr.id) it.copy(isLocked = !it.isLocked) else it }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                else -> {
                    val visibleMarkers = remember(timeline.markers, searchQuery) {
                        timeline.markers.filter { m ->
                            searchQuery.isBlank() ||
                                m.name.contains(searchQuery.trim(), ignoreCase = true) ||
                                m.note.contains(searchQuery.trim(), ignoreCase = true)
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(
                            items = visibleMarkers,
                            key = { idx, m -> "${idx}_${m.frameId}_${m.name}" }
                        ) { _, m ->
                            val dotColor = ResolveColors.MarkerColorPalette[m.color] ?: ResolveColors.VideoTrackBar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                                    .clickable { controller.seekTimelineFrame(m.frameId) }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(m.name, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1)
                                    if (m.note.isNotBlank()) {
                                        Text(m.note, fontSize = 8.5.sp, color = ResolveColors.TextMuted, maxLines = 1)
                                    }
                                }
                                Text(
                                    TimecodeUtils.framesToTimecode(m.frameId, fps, timeline.startTimecode),
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Tests whether timeline [clip] (and optional backing [mediaItem]) matches one of the 17 Edit Index filters.
 *
 * 【日本語】タイムラインクリップが編集インデックスの17種フィルタ条件に合致するか判定します。
 */
internal fun matchesEditIndexFilter(clip: TimelineClip, mediaItem: MediaPoolItem?, filter: String): Boolean {
    return when (filter) {
        "All" -> true
        "Video" -> clip.trackType == TrackType.VIDEO
        "Audio" -> clip.trackType == TrackType.AUDIO
        "Subtitles" -> clip.trackType == TrackType.SUBTITLE
        "Offline" -> {
            val uri = mediaItem?.filePathOrUri.orEmpty()
            uri.isNotBlank() && !uri.startsWith("content://") && !File(uri).exists()
        }
        "VFX" -> clip.effects.isNotEmpty() || clip.fusionComposition.nodes.size > 2
        "Color" -> {
            clip.colorNodeGraph.nodes.size > 1 || clip.colorNodeGraph.nodes.any { n ->
                abs(n.contrast - 1f) > 0.005f || abs(n.saturation - 50f) > 0.2f ||
                    abs(n.temp) > 1f || abs(n.tint) > 0.5f || abs(n.liftY) > 0.002f ||
                    abs(n.gammaY) > 0.002f || abs(n.gainY - 1f) > 0.005f || n.lutName.isNotBlank()
            }
        }
        "Flags" -> clip.flags.isNotEmpty() || mediaItem?.flags?.isNotEmpty() == true
        "Markers" -> clip.markers.isNotEmpty()
        "Keyframes" -> clip.keyframes.values.any { it.isNotEmpty() } || clip.colorKeyframes.isNotEmpty()
        "SpeedChange" -> abs(clip.properties.speedPercent - 100f) > 0.5f || clip.properties.reverseSpeed || clip.speedPoints.isNotEmpty()
        "Transitions" -> clip.startTransition != null || clip.endTransition != null
        "Compound" -> mediaItem?.type == MediaItemType.COMPOUND_CLIP || mediaItem?.type == MediaItemType.TIMELINE
        "Multicam" -> mediaItem?.type == MediaItemType.MULTICAM_CLIP
        "Adjustment" -> clip.generatorType.equals("Adjustment Clip", ignoreCase = true) || clip.name.equals("Adjustment Clip", ignoreCase = true)
        "Generators" -> !clip.generatorType.isNullOrBlank() &&
            !clip.generatorType.equals("Adjustment Clip", ignoreCase = true) &&
            !clip.generatorType.startsWith("OGraf:") &&
            clip.generatorType !in setOf("Text", "Text+", "MultiText", "Lower Third", "Scroll")
        "Titles" -> clip.generatorType in setOf("Text", "Text+", "MultiText", "Lower Third", "Scroll") ||
            clip.ografTemplateId != null ||
            clip.generatorType?.startsWith("OGraf:") == true ||
            mediaItem?.type == MediaItemType.OGRAF ||
            (clip.trackType == TrackType.VIDEO && clip.properties.textContent.isNotBlank())
        else -> true
    }
}

/**
 * Searchable Foley / Sound Library panel (`***` lists all assets).
 *
 * 【日本語】フォーリー／効果音アセットを検索（`***` で全件表示）してタイムラインへ配置するサウンドライブラリパネル。
 */
@Composable
fun EditSoundLibraryPanel(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("***") }
    val builtInSounds = remember {
        listOf(
            "Ambience_City_RoomTone.wav" to 144L,
            "Foley_Footsteps_Concrete.wav" to 48L,
            "Whoosh_Cinematic_Sub.wav" to 36L,
            "Camera_Shutter_Mechanical.wav" to 24L,
            "Ocean_Waves_Stereo_48k.wav" to 192L,
            "Impact_Trailer_Braam_48k.wav" to 72L,
            "Cloth_Rustle_Dialogue_Foley.wav" to 32L
        )
    }
    val matches = remember(query) {
        if (query.trim() == "***" || query.isBlank()) builtInSounds
        else builtInSounds.filter { it.first.contains(query.trim(), ignoreCase = true) }
    }

    Column(
        modifier = modifier
            .background(ResolveColors.PanelBodyBg)
            .border(0.5.dp, ResolveColors.DockGutter)
    ) {
        ResolvePanelHeader(title = "Sound Library", subtitle = "Local Sound DB")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Search, contentDescription = null, tint = ResolveColors.TextMuted, modifier = Modifier.size(13.dp))
            ResolveTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Type *** to list all SFX...",
                modifier = Modifier.weight(1f)
            )
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(
                items = matches,
                key = { idx, pair -> "${idx}_${pair.first}" }
            ) { _, (sfxName, durFrames) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sfxName, fontSize = 10.sp, color = ResolveColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("48 kHz Stereo • ${durFrames}f", fontSize = 8.sp, color = ResolveColors.TextMuted)
                    }
                    val patchedAudio = state.patchedAudioTrackIndex
                    val targetAudioIdx = if (patchedAudio > 0) patchedAudio else 1
                    ResolvePillButton(
                        text = "+ Insert A$targetAudioIdx",
                        height = 20.dp,
                        onClick = {
                            val ensuredTl = state.activeProject.activeTimeline ?: controller.ensureActiveTimelineForEdit(null)
                            val sfxMedia = MediaPoolItem(
                                id = "sfx_${UUID.randomUUID().toString().take(6)}",
                                name = sfxName,
                                type = MediaItemType.AUDIO,
                                width = 0,
                                height = 0,
                                durationFrames = durFrames,
                                audioChannels = 2,
                                videoCodec = "Linear PCM"
                            )
                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL, "Inserted SFX '$sfxName'") { proj ->
                                val safeFps = proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                                val withMedia = proj.copy(mediaPool = proj.mediaPool + sfxMedia)
                                withMedia.copy(
                                    timelines = withMedia.timelines.map { t ->
                                        if (t.id == ensuredTl.id) {
                                            TimelineEditEngine.executeEdit(
                                                timeline = t,
                                                mediaItem = sfxMedia,
                                                action = EditActionType.OVERWRITE_F10,
                                                targetVideoTrack = 0,
                                                targetAudioTrack = targetAudioIdx,
                                                projectFps = safeFps,
                                                mediaPool = withMedia.mediaPool
                                            )
                                        } else t
                                    }
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Six-dot drag handle indicator rendered beside draggable Effects Library and Sound Library rows.
 *
 * 【日本語】ドラッグ可能なエフェクト／サウンド項目行の左端に表示される6ドットグリップアイコン。
 */
@Composable
internal fun DragGripIcon(
    payload: ResolveDragPayload,
    controller: ResolveController,
    onDragMoveInRoot: ((Offset) -> Unit)?,
    onCommitDropPayload: ((ResolveDragPayload, Offset) -> Unit)?
) {
    Icon(
        imageVector = Icons.Default.DragIndicator,
        contentDescription = "Drag to Timeline",
        tint = ResolveColors.TextMuted,
        modifier = Modifier
            .size(12.dp)
            .editImmediateDesktopDragSource(
                payload = payload,
                controller = controller,
                onDragMoveInRoot = onDragMoveInRoot,
                onCommitDropPayload = onCommitDropPayload,
                slopDp = 2f
            )
    )
}

/**
 * Immediate desktop mouse & touch left-button drag source (`pointerInput(Unit)` + `rememberUpdatedState`):
 * - Replaces `detectDragGesturesAfterLongPress` so desktop left-click-and-drag starts immediately
 *   once movement exceeds [slopDp] (default `5dp`) without requiring any long-press hold!
 * - Does NOT consume `down` before [slopDp], so normal single-clicks and right-click context menus
 *   pass through cleanly to `.clickable` and `.desktopContextMenu`.
 * - Keyed on `Unit` with `rememberUpdatedState` so updating `activeDragPayload` never cancels the drag!
 *
 * 【日本語】長押し待機なしで指定スロップ（既定5dp）移動後に即座にドラッグを開始するポインタ修飾子。`Unit` キー＋`rememberUpdatedState` によりドラッグ中の状態更新でもジェスチャーが中断されません。
 */
internal fun Modifier.editImmediateDesktopDragSource(
    payload: ResolveDragPayload,
    controller: ResolveController,
    onDragMoveInRoot: ((Offset) -> Unit)?,
    onCommitDropPayload: ((ResolveDragPayload, Offset) -> Unit)?,
    slopDp: Float = 5f
): Modifier = composed {
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    val curPayload by rememberUpdatedState(payload)
    val curController by rememberUpdatedState(controller)
    val curMove by rememberUpdatedState(onDragMoveInRoot)
    val curCommit by rememberUpdatedState(onCommitDropPayload)

    this
        .onGloballyPositioned { coords -> rootOrigin = coords.positionInRoot() }
        .pointerInput(Unit) {
            val dragSlopPx = slopDp.dp.toPx().coerceAtLeast(2f)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val initialButtons = currentEvent.buttons
                if (initialButtons.isSecondaryPressed) return@awaitEachGesture

                var dragging = false
                var capturedPayload: ResolveDragPayload = curPayload
                var lastPosInRoot = rootOrigin + down.position

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull() ?: break
                        if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                            if (dragging) {
                                change.consume()
                                lastPosInRoot = rootOrigin + change.position
                                curController.updateUi { it.copy(activeDragPayload = null) }
                                curCommit?.invoke(capturedPayload, lastPosInRoot)
                            }
                            break
                        }

                        if (!dragging) {
                            val dist = (change.position - down.position).getDistance()
                            if (dist >= dragSlopPx) {
                                dragging = true
                                capturedPayload = curPayload
                                change.consume()
                                lastPosInRoot = rootOrigin + change.position
                                curMove?.invoke(lastPosInRoot)
                                curController.updateUi { it.copy(activeDragPayload = capturedPayload) }
                            }
                        } else {
                            change.consume()
                            lastPosInRoot = rootOrigin + change.position
                            curMove?.invoke(lastPosInRoot)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    if (dragging) {
                        curController.updateUi { it.copy(activeDragPayload = null) }
                    }
                    throw cancelled
                }
            }
        }
}
