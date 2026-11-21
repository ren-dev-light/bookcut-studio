/**
 * Global desktop menu bar (`24dp`), single-window cascading hover overlay host, and menu state controller
 * for BookCut Studio.
 *
 * Implements [ResolveGlobalTopMenuBar], [TopMenuBarControllerState], and [ResolveTopMenuOverlayHost] inside
 * the main Compose window—eliminating OS `PopupLayout` focus theft while supporting immediate hover-to-switch
 * across all 14 menus, up to 3 cascading submenu levels, Live Save / 5-minute Edited escalation, and inline modal triggers.
 *
 * 【日本語】
 * BookCut Studio 全体のトップメニューバー（高さ `24dp`）、単一ウィンドウ型カスケードメニューオーバーレイ、
 * およびホバー・ジオメトリ状態コントローラー。
 * OSポップアップによるフォーカス奪取を防ぎつつ、全14メニュー間の即時ホバー展開、最大3階層のサブメニュー、
 * ライブ保存／未保存経過インジケーター、およびインラインダイアログ起動を統合管理します。
 */
package io.github.bookcut.studio.ui.chrome

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import io.github.bookcut.studio.core.i18n.LocalResolveUiLang
import io.github.bookcut.studio.core.i18n.ResolveI18n
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolveLogoEmblem
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private val MenuBarBg = Color(0xFF141517)

/**
 * Hierarchical desktop menu item model supporting nested cascading submenus,
 * dynamic checkmarks, color swatches, section headers, and keyboard shortcut hints.
 *
 * 【日本語】
 * ネストされたカスケードサブメニュー、動的チェックマーク、カラースウォッチ、セクション見出し、
 * およびショートカット表記をサポートするデスクトップメニュー項目モデル。
 */
data class ResolveMenuAction(
    val label: String,
    val shortcut: String = "",
    val enabled: Boolean = true,
    val isChecked: Boolean? = null,
    val isHeader: Boolean = false,
    val isDividerAfter: Boolean = false,
    val children: List<ResolveMenuAction> = emptyList(),
    val onSelect: () -> Unit = {},
    val swatchColor: Color? = null
)

/**
 * Shared single-window hover & geometry controller state coordinating [ResolveGlobalTopMenuBar]
 * and [ResolveTopMenuOverlayHost] without creating a focus-stealing OS `PopupLayout`.
 *
 * 【日本語】
 * OS標準ポップアップによるフォーカス奪取を回避し、単一ウィンドウ内で [ResolveGlobalTopMenuBar] と
 * [ResolveTopMenuOverlayHost] のホバー状態および矩形座標を同期するコントローラー状態クラス。
 */
@Stable
class TopMenuBarControllerState {
    var menus by mutableStateOf<List<Pair<String, List<ResolveMenuAction>>>>(emptyList())
    val pillBoundsInRoot = mutableStateMapOf<String, Rect>()
    var hoveredTopMenu by mutableStateOf<String?>(null)
    val hoveredPanelDepths = mutableStateMapOf<Int, Boolean>()
    val activeMenuPanelBoundsInRoot = mutableStateMapOf<Int, Rect>()
    val openSubmenuIndexByDepth = mutableStateMapOf<Int, Int?>()
    val submenuAnchorBoundsByDepth = mutableStateMapOf<Int, Rect>()
    var openedByHoverAtMs by mutableLongStateOf(0L)
    var openedByHoverMenuTitle by mutableStateOf<String?>(null)
    var menuSessionSawHover by mutableStateOf(false)

    fun resetSubmenusFrom(depth: Int) {
        val keys = openSubmenuIndexByDepth.keys.filter { it >= depth }
        keys.forEach { k ->
            openSubmenuIndexByDepth.remove(k)
            submenuAnchorBoundsByDepth.remove(k)
            activeMenuPanelBoundsInRoot.remove(k + 1)
            hoveredPanelDepths.remove(k + 1)
        }
    }

    fun clearActiveOverlayState() {
        openSubmenuIndexByDepth.clear()
        submenuAnchorBoundsByDepth.clear()
        activeMenuPanelBoundsInRoot.clear()
        hoveredPanelDepths.clear()
        menuSessionSawHover = false
    }
}

/**
 * Remembers a [TopMenuBarControllerState] instance across compositions for the shell's top menu bar.
 *
 * 【日本語】シェルのトップメニューバー用に [TopMenuBarControllerState] インスタンスを保持します。
 */
@Composable
fun rememberTopMenuBarControllerState(): TopMenuBarControllerState =
    remember { TopMenuBarControllerState() }

/**
 * Backward-compatible alias delegating directly to [ResolveGlobalTopMenuBar].
 *
 * 【日本語】[ResolveGlobalTopMenuBar] へ委譲する後方互換エイリアスコンポーザブル。
 */
@Composable
fun ResolveDesktopMenuBar(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    ResolveGlobalTopMenuBar(state = state, controller = controller)
}

private val CLOSED_TOP_MENU_STUBS: List<Pair<String, List<ResolveMenuAction>>> = listOf(
    "BookCut Studio" to emptyList(),
    "File" to emptyList(),
    "Edit" to emptyList(),
    "Trim" to emptyList(),
    "Timeline" to emptyList(),
    "Clip" to emptyList(),
    "Mark" to emptyList(),
    "View" to emptyList(),
    "Playback" to emptyList(),
    "VFX" to emptyList(),
    "Color" to emptyList(),
    "Audio" to emptyList(),
    "Workspace" to emptyList(),
    "Help" to emptyList()
)

/**
 * Compact desktop menu & title bar (`24dp`, `#141517`) with all 14 hierarchical BookCut Studio
 * top-level menus, immediate hover-to-expand single-window overlay, Live Save / 5-minute Edited escalation,
 * Undo domain badge, and inline modal dialog hosts.
 *
 * 【日本語】
 * 全14系統のBookCut Studio階層トップメニュー、ホバー即時展開、ライブ保存／未保存経過表示、
 * Undoドメインバッジ、およびインラインダイアログホストを備えたコンパクトなデスクトップメニューバー（高さ `24dp`）。
 */
@Composable
fun ResolveGlobalTopMenuBar(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    menuBarState: TopMenuBarControllerState? = null
) {
    val context = LocalContext.current
    val effectiveMenuBarState = menuBarState ?: rememberTopMenuBarControllerState()

    var showAboutDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showSaveProjectAsModal by remember { mutableStateOf(false) }
    var showMediaManagementModal by remember { mutableStateOf(false) }
    var showCreateSubclipModal by remember { mutableStateOf(false) }
    var showPatchIoModal by remember { mutableStateOf(false) }
    var showBusFormatModal by remember { mutableStateOf(false) }
    var showBusAssignModal by remember { mutableStateOf(false) }
    var showLinkGroupModal by remember { mutableStateOf(false) }
    var showVcaGroupsModal by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showKeyboardReferenceDialog by remember { mutableStateOf(false) }
    var showWelcomeTutorialDialog by remember { mutableStateOf(false) }
    var showSystemDiagnosticsDialog by remember { mutableStateOf(false) }

    // 5-minute unsaved "Edited" escalation ticker (escalates from gray to CoralRed after 300s)
    var nowEpochMs by remember(state.isEdited, state.firstUnsavedEditEpochMs) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(state.isEdited, state.firstUnsavedEditEpochMs, state.userPreferences.liveSaveEnabled) {
        while (state.isEdited && !state.userPreferences.liveSaveEnabled) {
            nowEpochMs = System.currentTimeMillis()
            delay(10_000L)
        }
    }

    val project = state.activeProject
    val activeTimeline = project.activeTimeline
    val latestState = rememberUpdatedState(state)
    val currentState by latestState
    val currentController by rememberUpdatedState(controller)

    val menuStructuralKey = if (state.activeTopMenuName == null) {
        null
    } else {
        listOf(
            state.activeTopMenuName,
            state.undoRevision,
            state.currentPage,
            state.visiblePages,
            state.showPageNavigation,
            state.userPreferences,
            project.id,
            project.name,
            project.settings,
            project.mediaPool,
            project.timelineBackups,
            project.colorMemories,
            project.fairlightStrips,
            activeTimeline?.id,
            activeTimeline?.name,
            activeTimeline?.tracks,
            activeTimeline?.clips,
            state.selectedTimelineClipIds,
            state.selectedMediaPoolItemIds,
            state.sourceViewerMediaId,
            state.clipboardTimelineClips,
            state.clipboardPhotoVersion,
            state.isPlaying,
            state.loopPlayback,
            state.selectionFollowsPlayhead,
            state.timelinePlaybackResolution,
            state.useOptimizedMediaIfAvailable,
            state.bypassColorAndFusion,
            state.viewerCinemaMode,
            state.viewerEnhancedMode,
            state.viewerFullPageMode,
            state.viewerZoomPreset,
            state.viewerOverlayToolMode,
            state.safeAreaEnabled,
            state.safeAreaAspectOverlay,
            state.showActionSafe,
            state.showTitleSafe,
            state.showCenterCrosshair,
            state.showAudioWaveforms,
            state.timelineThumbnailMode,
            state.showHistoryWindow,
            state.showDataBurnInWindow,
            state.showFloatingTimecodeWindow,
            state.showFloatingScopesWindow,
            state.showScriptingConsoleWindow,
            state.editShowMediaPool,
            state.editShowEffects,
            state.editShowInspector,
            state.editShowMixer,
            state.editShowIndex,
            state.editShowMetadata,
            state.editShowSoundLibrary,
            state.editSnappingEnabled,
            state.editLinkedSelection,
            state.unlinkedSelectionOverride,
            state.editToolMode,
            state.editSourceViewerMode,
            state.multicamSwitchMode,
            state.timelineStackBreadcrumbs,
            state.cutLeftDrawer,
            state.cutShowInspector,
            state.cutShowMixer,
            state.cutFastReviewActive,
            state.fusionShowMediaPool,
            state.fusionShowEffects,
            state.fusionShowClips,
            state.fusionShowNodes,
            state.fusionShowSpline,
            state.fusionShowKeyframes,
            state.fusionShowMetadata,
            state.fusionShowInspector,
            state.fusionShowGrid,
            state.colorShowGallery,
            state.colorShowLuts,
            state.colorShowMediaPool,
            state.colorShowTimeline,
            state.colorShowClips,
            state.colorShowNodes,
            state.colorShowEffects,
            state.colorShowLightbox,
            state.colorRightPanelTab,
            state.colorScopesLayoutCount,
            state.colorSplitScreenWipe,
            state.colorSplitScreenMode,
            state.colorHighlightMattePreview,
            state.colorHighlightMode,
            state.colorViewerOverlayMode,
            state.colorShowPowerWindowOverlay,
            state.colorReferenceWipeActive,
            state.colorPrinterLightsHotkeysEnabled,
            state.fairlightShowMediaPool,
            state.fairlightShowEffects,
            state.fairlightShowIndex,
            state.fairlightShowSoundLibrary,
            state.fairlightShowMetersBridge,
            state.fairlightShowMixer,
            state.fairlightShowInspector,
            state.fairlightShowAdr,
            state.fairlightAutomationEnabled,
            state.fairlightAutomationMode,
            state.fairlightMonoFolddown,
            state.fairlightTimelineZoom,
            state.deliverShowRenderSettings,
            state.deliverShowClips,
            state.deliverShowRenderQueue,
            state.mediaShowStorage,
            state.mediaShowCloneTool,
            state.mediaShowAudioMeters,
            state.mediaShowMetadata,
            state.mediaShowInspector,
            state.photoLeftDrawer,
            state.photoShowMetadata,
            state.photoShowInspector
        )
    }

    val menus: List<Pair<String, List<ResolveMenuAction>>> = remember(menuStructuralKey, controller) {
        if (menuStructuralKey == null) {
            CLOSED_TOP_MENU_STUBS
        } else {
            buildMacOsMenuDefinitions(
                state = latestState.value,
                controller = controller,
                onOpenAbout = { showAboutDialog = true },
                onOpenSaveAs = { currentController.updateUi { it.copy(showSaveProjectAsDialog = true) } },
                onOpenMediaManagement = { showMediaManagementModal = true },
                onOpenChangeSpeed = { currentController.updateUi { it.copy(showChangeClipSpeedModal = true) } },
                onOpenBusFormat = { showBusFormatModal = true },
                onOpenReferenceManual = { showManualDialog = true },
                onOpenWelcomeTutorial = { showWelcomeTutorialDialog = true },
                onOpenSystemDiagnostics = { showSystemDiagnosticsDialog = true },
                onQuitApp = {
                    val snap = latestState.value
                    if (snap.isPlaying) currentController.shuttleStopK()
                    if (snap.userPreferences.liveSaveEnabled) currentController.saveCurrentProject()
                    currentController.updateUi { it.copy(statusBannerMessage = "Closing BookCut Studio...") }
                    (context as? Activity)?.finishAffinity()
                },
                onOpenNewFolder = { showNewFolderDialog = true },
                onOpenCreateSubclip = { showCreateSubclipModal = true },
                onOpenPatchIo = { showPatchIoModal = true },
                onOpenNormalizeAudio = { currentController.updateUi { it.copy(showNormalizeAudioModalGlobal = true) } },
                onOpenBusAssign = { showBusAssignModal = true },
                onOpenLinkGroup = { showLinkGroupModal = true },
                onOpenVcaGroups = { showVcaGroupsModal = true },
                onOpenKeyboardReference = { showKeyboardReferenceDialog = true },
                context = context
            )
        }
    }

    effectiveMenuBarState.menus = menus

    LaunchedEffect(state.activeTopMenuName) {
        if (state.activeTopMenuName == null) {
            effectiveMenuBarState.clearActiveOverlayState()
        } else {
            effectiveMenuBarState.resetSubmenusFrom(0)
        }
    }

    val isJa = LocalResolveUiLang.current.isJa || ResolveI18n.isJapanese(state.userPreferences.uiLanguage)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .background(MenuBarBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ResolveLogoEmblem(modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))

            menus.forEach { (menuTitle, _) ->
                val isOpen = state.activeTopMenuName == menuTitle
                val isHovered = effectiveMenuBarState.hoveredTopMenu == menuTitle

                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .onGloballyPositioned { coords ->
                            effectiveMenuBarState.pillBoundsInRoot[menuTitle] = coords.boundsInRoot()
                        }
                        .pointerInput(menuTitle) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val pointerType = event.changes.firstOrNull()?.type ?: PointerType.Mouse
                                    when (event.type) {
                                        PointerEventType.Enter, PointerEventType.Move -> {
                                            if (pointerType != PointerType.Touch) {
                                                effectiveMenuBarState.hoveredTopMenu = menuTitle
                                                effectiveMenuBarState.menuSessionSawHover = true
                                                if (currentState.activeTopMenuName != menuTitle) {
                                                    effectiveMenuBarState.openedByHoverAtMs = System.currentTimeMillis()
                                                    effectiveMenuBarState.openedByHoverMenuTitle = menuTitle
                                                    effectiveMenuBarState.resetSubmenusFrom(0)
                                                    currentController.updateUi { it.copy(activeTopMenuName = menuTitle) }
                                                }
                                            }
                                        }
                                        PointerEventType.Exit -> {
                                            if (effectiveMenuBarState.hoveredTopMenu == menuTitle) {
                                                effectiveMenuBarState.hoveredTopMenu = null
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        .clickable {
                            val now = System.currentTimeMillis()
                            val currentlyOpen = currentState.activeTopMenuName == menuTitle
                            val withinHoverGuard = currentlyOpen &&
                                effectiveMenuBarState.openedByHoverMenuTitle == menuTitle &&
                                (now - effectiveMenuBarState.openedByHoverAtMs) in 0L..300L
                            if (withinHoverGuard) {
                                currentController.updateUi { it.copy(activeTopMenuName = menuTitle) }
                            } else {
                                val nextMenu = if (currentlyOpen) null else menuTitle
                                if (nextMenu == null) {
                                    effectiveMenuBarState.openedByHoverMenuTitle = null
                                    effectiveMenuBarState.clearActiveOverlayState()
                                } else {
                                    effectiveMenuBarState.resetSubmenusFrom(0)
                                }
                                currentController.updateUi { it.copy(activeTopMenuName = nextMenu) }
                            }
                        }
                        .padding(vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                when {
                                    isOpen -> ResolveColors.ElevatedCardBg
                                    isHovered -> Color(0x18FFFFFF)
                                    else -> Color.Transparent
                                }
                            )
                            .padding(horizontal = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = ResolveI18n.tr(menuTitle, isJa),
                            fontSize = 11.sp,
                            fontWeight = if (menuTitle == "BookCut Studio" || isOpen) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isOpen || isHovered) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                            maxLines = 1
                        )
                    }
                }
            }

            // Clicking empty bar space dismisses any open top menu cleanly
            Spacer(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (state.activeTopMenuName != null) {
                            Modifier.pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Main)
                                        if (ev.type == PointerEventType.Press) {
                                            effectiveMenuBarState.clearActiveOverlayState()
                                            currentController.updateUi { it.copy(activeTopMenuName = null) }
                                        }
                                    }
                                }
                            }
                        } else Modifier
                    )
            )

            // Active Project & Timeline Title Readout
            val tlSummary = activeTimeline?.name ?: project.activePhotoAlbum?.name ?: "Untitled"
            Text(
                text = "${project.name} — $tlSummary",
                fontSize = 10.sp,
                color = ResolveColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 220.dp)
                    .clickable {
                        controller.updateUi { it.copy(activeTopMenuName = null, showProjectManager = true) }
                    }
            )
            Spacer(Modifier.width(10.dp))

            // Compact live status / banner message
            state.statusBannerMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                Box(
                    modifier = Modifier
                        .height(18.dp)
                        .background(ResolveColors.SubToolbarBg, RoundedCornerShape(3.dp))
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = msg,
                        fontSize = 10.sp,
                        color = ResolveColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
            }

            // Live Save indicator OR Unsaved "Edited" badge (escalating to CoralRed after 5 minutes!)
            if (state.userPreferences.liveSaveEnabled) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .clickable {
                            controller.updateUi { it.copy(activeTopMenuName = null, showPreferencesDialog = true) }
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(ResolveColors.MeterSafeGreen)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = ResolveI18n.tr("Live Save", isJa),
                        fontSize = 10.sp,
                        color = ResolveColors.TextSecondary
                    )
                }
                Spacer(Modifier.width(8.dp))
            } else if (state.isEdited) {
                val unsavedAgeMs = state.firstUnsavedEditEpochMs?.let { (nowEpochMs - it).coerceAtLeast(0L) } ?: 0L
                val isOverFiveMinutes = unsavedAgeMs >= 300_000L
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .clickable { controller.saveCurrentProject() }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(ResolveColors.CoralRed)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = ResolveI18n.tr("Edited", isJa),
                        fontSize = 10.sp,
                        fontWeight = if (isOverFiveMinutes) FontWeight.Bold else FontWeight.Normal,
                        color = if (isOverFiveMinutes) ResolveColors.CoralRed else ResolveColors.TextSecondary
                    )
                }
                Spacer(Modifier.width(8.dp))
            }

            val domainTag = when (state.currentPage.undoDomain) {
                UndoStackDomain.TIMELINE_EDITORIAL -> "Undo: Editorial"
                UndoStackDomain.FUSION_COMPOSITING -> "Undo: VFX"
                UndoStackDomain.COLOR_AND_PHOTO -> "Undo: Color/Photo"
            }
            Text(
                text = domainTag,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = if (state.showHistoryWindow) ResolveColors.CoralRed else ResolveColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .clickable {
                        controller.updateUi { it.copy(activeTopMenuName = null, showHistoryWindow = !it.showHistoryWindow) }
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }

        // Standalone fallback for unit tests that render ResolveGlobalTopMenuBar directly without ResolveStudioShell
        if (menuBarState == null && state.activeTopMenuName != null) {
            ResolveTopMenuOverlayHost(
                state = state,
                controller = controller,
                menuBarState = effectiveMenuBarState,
                inlineFallback = true
            )
        }
    }

    if (showAboutDialog) {
        AboutResolveDialog(onDismiss = { showAboutDialog = false })
    }
    if (showNewFolderDialog) {
        NewProjectFolderInlineDialog(
            existingFolders = state.projectManagerFolders,
            onCreateFolder = { folderName ->
                showNewFolderDialog = false
                val cleaned = folderName.trim().trim('/')
                if (cleaned.isNotEmpty()) {
                    controller.updateUi { cur ->
                        val updatedFolders = (cur.projectManagerFolders + cleaned).distinct()
                        cur.copy(
                            projectManagerFolders = updatedFolders,
                            showProjectManager = true,
                            statusBannerMessage = "Created Project Folder '$cleaned'"
                        )
                    }
                }
            },
            onDismiss = { showNewFolderDialog = false }
        )
    }
    if (showSaveProjectAsModal) {
        SaveProjectAsInlineDialog(
            initialName = "${project.name} Copy",
            onConfirm = { newName ->
                showSaveProjectAsModal = false
                controller.saveProjectAs(newName)
            },
            onDismiss = { showSaveProjectAsModal = false }
        )
    }
    if (showMediaManagementModal) {
        MediaManagementModalDialog(
            state = state,
            controller = controller,
            onDismiss = { showMediaManagementModal = false }
        )
    }
    if (showCreateSubclipModal) {
        CreateSubclipInlineDialog(
            state = state,
            controller = controller,
            onDismiss = { showCreateSubclipModal = false }
        )
    }
    if (showPatchIoModal) {
        FairlightPatchIoDialog(
            state = state,
            controller = controller,
            onDismiss = { showPatchIoModal = false }
        )
    }
    if (showBusFormatModal) {
        FairlightBusFormatDialog(
            state = state,
            controller = controller,
            onDismiss = { showBusFormatModal = false }
        )
    }
    if (showBusAssignModal) {
        FairlightBusAssignDialog(
            state = state,
            controller = controller,
            onDismiss = { showBusAssignModal = false }
        )
    }
    if (showLinkGroupModal) {
        FairlightLinkGroupDialog(
            state = state,
            controller = controller,
            onDismiss = { showLinkGroupModal = false }
        )
    }
    if (showVcaGroupsModal) {
        FairlightVcaGroupsDialog(
            state = state,
            controller = controller,
            onDismiss = { showVcaGroupsModal = false }
        )
    }
    if (showManualDialog) {
        ReferenceManualQuickDialog(
            onOpenKeyboardShortcuts = {
                showManualDialog = false
                showKeyboardReferenceDialog = true
            },
            onDismiss = { showManualDialog = false }
        )
    }
    if (showKeyboardReferenceDialog) {
        KeyboardShortcutsReferenceDialog(
            state = state,
            onOpenCustomization = {
                showKeyboardReferenceDialog = false
                controller.updateUi { it.copy(showKeyboardCustomizationDialog = true) }
            },
            onDismiss = { showKeyboardReferenceDialog = false }
        )
    }
    if (showWelcomeTutorialDialog) {
        WelcomeTutorialModalDialog(
            controller = controller,
            onDismiss = { showWelcomeTutorialDialog = false }
        )
    }
    if (showSystemDiagnosticsDialog) {
        SystemDiagnosticsModalDialog(
            state = state,
            onDismiss = { showSystemDiagnosticsDialog = false }
        )
    }
}

/**
 * Single-Window Unified Top Menu Hover Overlay (`depth = 0` primary panel + `depth = 1..3` cascading submenus).
 *
 * - Renders inside the main Compose window (never stealing OS window focus or blocking hover across the 14 top pills).
 * - Positions the primary panel flush (`0.dp` seam) at `y = anchorRect.bottom` (`24.dp`) and clamps `x` inside
 *   `rootWidth - panelWidth - 6.dp` so `Audio`, `Workspace`, and `Help` never clip off the right edge.
 * - Cascades `▸` submenus up to `depth = 3`, flipping left automatically near the right window edge.
 * - Auto-dismisses `160ms` after the pointer exits all top pills and menu panels, or immediately on outside click / `Escape`.
 *
 * 【日本語】
 * メインComposeウィンドウ内に描画される単一ウィンドウ統合型トップメニューオーバーレイ（第0階層＋最大3階層のサブメニュー）。
 * OSウィンドウフォーカスを奪わず、右端付近での自動左折り返し配置やポインター離脱160ms後の自動クローズ、
 * 外側クリック／`Escape` キーによる即時クローズを処理します。
 */
@Composable
fun ResolveTopMenuOverlayHost(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    menuBarState: TopMenuBarControllerState,
    inlineFallback: Boolean = false
) {
    val activeMenuName = state.activeTopMenuName
    val currentState by rememberUpdatedState(state)
    val currentController by rememberUpdatedState(controller)

    val isAnyTopPillHovered = menuBarState.hoveredTopMenu != null
    val isAnyPanelHovered = menuBarState.hoveredPanelDepths.values.any { it }

    LaunchedEffect(activeMenuName, isAnyTopPillHovered, isAnyPanelHovered, menuBarState.menuSessionSawHover) {
        if (activeMenuName != null && (isAnyTopPillHovered || isAnyPanelHovered)) {
            menuBarState.menuSessionSawHover = true
        }
        if (activeMenuName != null &&
            menuBarState.menuSessionSawHover &&
            !isAnyTopPillHovered &&
            !isAnyPanelHovered
        ) {
            delay(160L)
            if (currentState.activeTopMenuName != null &&
                menuBarState.hoveredTopMenu == null &&
                menuBarState.hoveredPanelDepths.values.none { it }
            ) {
                menuBarState.clearActiveOverlayState()
                currentController.updateUi { it.copy(activeTopMenuName = null) }
            }
        }
    }

    if (activeMenuName == null) return
    val menuIndex = menuBarState.menus.indexOfFirst { it.first == activeMenuName }
    val primaryItems = menuBarState.menus.getOrNull(menuIndex)?.second ?: return

    val dismissAll: () -> Unit = {
        menuBarState.clearActiveOverlayState()
        controller.updateUi { it.copy(activeTopMenuName = null) }
    }

    if (inlineFallback) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ResolveOverlayMenuColumn(
                items = primaryItems,
                depth = 0,
                menuBarState = menuBarState,
                maxPanelHeight = 460.dp,
                onDismissAll = dismissAll
            )
            var curItems = primaryItems
            for (d in 0..2) {
                val subIdx = menuBarState.openSubmenuIndexByDepth[d] ?: break
                val childItems = curItems.getOrNull(subIdx)?.children?.takeIf { it.isNotEmpty() } ?: break
                ResolveOverlayMenuColumn(
                    items = childItems,
                    depth = d + 1,
                    menuBarState = menuBarState,
                    maxPanelHeight = 460.dp,
                    onDismissAll = dismissAll
                )
                curItems = childItems
            }
        }
        return
    }

    val density = LocalDensity.current
    var rootSizePx by remember { mutableStateOf(IntSize.Zero) }
    var overlayOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var panel0SizePx by remember(activeMenuName) { mutableStateOf(IntSize.Zero) }
    var panel1SizePx by remember(activeMenuName, menuBarState.openSubmenuIndexByDepth[0]) { mutableStateOf(IntSize.Zero) }
    var panel2SizePx by remember(activeMenuName, menuBarState.openSubmenuIndexByDepth[1]) { mutableStateOf(IntSize.Zero) }
    var panel3SizePx by remember(activeMenuName, menuBarState.openSubmenuIndexByDepth[2]) { mutableStateOf(IntSize.Zero) }

    val margin6dpPx = with(density) { 6.dp.roundToPx() }
    val barHeight24dpPx = with(density) { 24.dp.roundToPx() }
    val overlap1dpPx = with(density) { 1.dp.roundToPx() }
    val alignTop4dpPx = with(density) { 4.dp.roundToPx() }
    val defaultWidthPx = with(density) { 268.dp.roundToPx() }
    val defaultSubWidthPx = with(density) { 244.dp.roundToPx() }

    val maxPanelHeightDp = if (rootSizePx.height > 0) {
        with(density) { (rootSizePx.height - barHeight24dpPx - margin6dpPx * 2).coerceAtLeast(180).toDp() }
    } else {
        520.dp
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { rootSizePx = it }
            .onGloballyPositioned { coords ->
                overlayOriginInRoot = coords.boundsInRoot().topLeft
            }
    ) {
        // Non-hover-blocking outside click catcher starting strictly at y = 24.dp so all 14 top pills at y = 0..24.dp
        // receive direct, unobstructed native hover & click events!
        var catcherOriginInRoot by remember { mutableStateOf(Offset.Zero) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 24.dp)
                .onGloballyPositioned { coords ->
                    catcherOriginInRoot = coords.boundsInRoot().topLeft
                }
                .pointerInput(activeMenuName) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            if (ev.type == PointerEventType.Press && ev.changes.none { it.isConsumed }) {
                                val firstPos = ev.changes.firstOrNull()?.position ?: Offset.Zero
                                val rootPos = catcherOriginInRoot + firstPos
                                val insideAnyMenuPanel = menuBarState.activeMenuPanelBoundsInRoot.values.any { rect ->
                                    rect.contains(rootPos)
                                }
                                if (!insideAnyMenuPanel) {
                                    ev.changes.forEach { it.consume() }
                                    dismissAll()
                                }
                            }
                        }
                    }
                }
        )

        // Depth 0: Primary Menu Panel (0.dp flush seam at y = anchorRect.bottom - overlayOriginInRoot.y == 24.dp)
        val anchorRect = menuBarState.pillBoundsInRoot[activeMenuName]
        val fallbackX = with(density) { (28 + menuIndex.coerceAtLeast(0) * 52).dp.roundToPx() }
        val rawPrimaryX = anchorRect?.let { (it.left - overlayOriginInRoot.x).roundToInt() } ?: fallbackX
        val effW0 = if (panel0SizePx.width > 0) panel0SizePx.width else defaultWidthPx
        val clampedPrimaryX = if (rootSizePx.width > 0) {
            val maxPrimaryX = (rootSizePx.width - effW0 - margin6dpPx).coerceAtLeast(margin6dpPx)
            rawPrimaryX.coerceIn(margin6dpPx, maxPrimaryX)
        } else {
            rawPrimaryX.coerceAtLeast(0)
        }
        val primaryY = anchorRect?.let { (it.bottom - overlayOriginInRoot.y).roundToInt() } ?: barHeight24dpPx

        Box(
            modifier = Modifier
                .offset { IntOffset(clampedPrimaryX, primaryY) }
                .onSizeChanged { panel0SizePx = it }
        ) {
            ResolveOverlayMenuColumn(
                items = primaryItems,
                depth = 0,
                menuBarState = menuBarState,
                maxPanelHeight = maxPanelHeightDp,
                onDismissAll = dismissAll
            )
        }

        // Depth 1..3: Cascading `▸` Submenu Panels
        var parentItems = primaryItems
        for (parentDepth in 0..2) {
            val openIdx = menuBarState.openSubmenuIndexByDepth[parentDepth] ?: break
            val subItems = parentItems.getOrNull(openIdx)?.children?.takeIf { it.isNotEmpty() } ?: break
            val childDepth = parentDepth + 1
            val childSizePx = when (childDepth) {
                1 -> panel1SizePx
                2 -> panel2SizePx
                else -> panel3SizePx
            }
            val effSubW = if (childSizePx.width > 0) childSizePx.width else defaultSubWidthPx
            val effSubH = if (childSizePx.height > 0) childSizePx.height else with(density) { (subItems.size * 26).dp.roundToPx() }

            val parentPanelRect = menuBarState.activeMenuPanelBoundsInRoot[parentDepth]
            val anchorRowRect = menuBarState.submenuAnchorBoundsByDepth[parentDepth]

            val parentRightPx = (
                parentPanelRect?.let { it.right - overlayOriginInRoot.x }
                    ?: anchorRowRect?.let { it.right - overlayOriginInRoot.x }
                    ?: (clampedPrimaryX + effW0).toFloat()
                ).roundToInt()
            val parentLeftPx = (
                parentPanelRect?.let { it.left - overlayOriginInRoot.x }
                    ?: anchorRowRect?.let { it.left - overlayOriginInRoot.x }
                    ?: clampedPrimaryX.toFloat()
                ).roundToInt()
            val rightCandidateX = parentRightPx - overlap1dpPx
            val fitsRight = rootSizePx.width <= 0 || (rightCandidateX + effSubW <= rootSizePx.width - margin6dpPx)
            val subX = if (fitsRight) {
                rightCandidateX
            } else {
                (parentLeftPx - effSubW + overlap1dpPx).coerceAtLeast(margin6dpPx)
            }

            val rawSubY = ((anchorRowRect?.let { it.top - overlayOriginInRoot.y } ?: primaryY.toFloat()).roundToInt()) - alignTop4dpPx
            val subY = if (rootSizePx.height > 0) {
                val maxSubY = (rootSizePx.height - effSubH - margin6dpPx).coerceAtLeast(barHeight24dpPx)
                rawSubY.coerceIn(barHeight24dpPx, maxSubY)
            } else {
                rawSubY.coerceAtLeast(barHeight24dpPx)
            }

            key(childDepth, openIdx) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(subX, subY) }
                        .onSizeChanged { measured ->
                            when (childDepth) {
                                1 -> panel1SizePx = measured
                                2 -> panel2SizePx = measured
                                else -> panel3SizePx = measured
                            }
                        }
                ) {
                    ResolveOverlayMenuColumn(
                        items = subItems,
                        depth = childDepth,
                        menuBarState = menuBarState,
                        maxPanelHeight = maxPanelHeightDp,
                        onDismissAll = dismissAll
                    )
                }
            }
            parentItems = subItems
        }
    }
}

private fun localizeMenuItemLabel(raw: String, isJa: Boolean): String {
    if (!isJa) return raw
    if (raw.startsWith("Undo ")) return "${ResolveI18n.tr("Undo", true)} ${raw.removePrefix("Undo ")}"
    if (raw.startsWith("Redo ")) return "${ResolveI18n.tr("Redo", true)} ${raw.removePrefix("Redo ")}"
    return ResolveI18n.tr(raw, true)
}

@Composable
private fun ResolveOverlayMenuColumn(
    items: List<ResolveMenuAction>,
    depth: Int,
    menuBarState: TopMenuBarControllerState,
    maxPanelHeight: androidx.compose.ui.unit.Dp,
    onDismissAll: () -> Unit
) {
    val isJa = LocalResolveUiLang.current.isJa
    var hoveredRowIndex by remember(items, depth) { mutableStateOf<Int?>(null) }

    DisposableEffect(depth) {
        onDispose {
            menuBarState.hoveredPanelDepths.remove(depth)
            menuBarState.activeMenuPanelBoundsInRoot.remove(depth)
        }
    }

    // 90ms diagonal submenu grace when hovering a sibling row without children
    LaunchedEffect(hoveredRowIndex, depth) {
        val idx = hoveredRowIndex ?: return@LaunchedEffect
        val item = items.getOrNull(idx) ?: return@LaunchedEffect
        if (item.children.isEmpty() && menuBarState.openSubmenuIndexByDepth[depth] != null) {
            delay(90L)
            if (menuBarState.hoveredPanelDepths[depth + 1] != true && hoveredRowIndex == idx) {
                menuBarState.resetSubmenusFrom(depth)
            }
        }
    }

    Column(
        modifier = Modifier
            .width(IntrinsicSize.Max)
            .widthIn(min = if (depth == 0) 248.dp else 228.dp, max = 336.dp)
            .heightIn(max = maxPanelHeight)
            .shadow(10.dp, RoundedCornerShape(4.dp))
            .clip(RoundedCornerShape(4.dp))
            .background(ResolveColors.PanelHeaderBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
            .onGloballyPositioned { coords ->
                menuBarState.activeMenuPanelBoundsInRoot[depth] = coords.boundsInRoot()
            }
            .pointerInput(depth) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        val pType = ev.changes.firstOrNull()?.type ?: PointerType.Mouse
                        when (ev.type) {
                            PointerEventType.Enter, PointerEventType.Move -> {
                                if (pType != PointerType.Touch) {
                                    menuBarState.hoveredPanelDepths[depth] = true
                                    menuBarState.menuSessionSawHover = true
                                }
                            }
                            PointerEventType.Exit -> {
                                menuBarState.hoveredPanelDepths[depth] = false
                                hoveredRowIndex = null
                            }
                        }
                    }
                }
            }
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp)
    ) {
        items.forEachIndexed { index, item ->
            if (item.isHeader) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = item.label.uppercase(Locale.US),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                val hasChildren = item.children.isNotEmpty()
                val isSubmenuOpen = menuBarState.openSubmenuIndexByDepth[depth] == index && hasChildren
                val isHovered = hoveredRowIndex == index
                val highlighted = (isHovered || isSubmenuOpen) && item.enabled
                var rowRectInRoot by remember { mutableStateOf<Rect?>(null) }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(25.dp)
                        .background(
                            if (highlighted) ResolveColors.CoralRed.copy(alpha = 0.88f)
                            else Color.Transparent
                        )
                        .onGloballyPositioned { coords ->
                            val rect = coords.boundsInRoot()
                            rowRectInRoot = rect
                            if (menuBarState.openSubmenuIndexByDepth[depth] == index) {
                                menuBarState.submenuAnchorBoundsByDepth[depth] = rect
                            }
                        }
                        .pointerInput(index, hasChildren, item.enabled) {
                            awaitPointerEventScope {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Main)
                                    val pType = ev.changes.firstOrNull()?.type ?: PointerType.Mouse
                                    when (ev.type) {
                                        PointerEventType.Enter, PointerEventType.Move -> {
                                            if (pType != PointerType.Touch) {
                                                hoveredRowIndex = index
                                                if (hasChildren && item.enabled) {
                                                    rowRectInRoot?.let { menuBarState.submenuAnchorBoundsByDepth[depth] = it }
                                                    if (menuBarState.openSubmenuIndexByDepth[depth] != index) {
                                                        menuBarState.resetSubmenusFrom(depth + 1)
                                                        menuBarState.openSubmenuIndexByDepth[depth] = index
                                                    }
                                                }
                                            }
                                        }
                                        PointerEventType.Exit -> {
                                            if (hoveredRowIndex == index) {
                                                hoveredRowIndex = null
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        .clickable(enabled = item.enabled) {
                            if (hasChildren) {
                                rowRectInRoot?.let { menuBarState.submenuAnchorBoundsByDepth[depth] = it }
                                if (menuBarState.openSubmenuIndexByDepth[depth] == index) {
                                    menuBarState.resetSubmenusFrom(depth)
                                } else {
                                    menuBarState.resetSubmenusFrom(depth + 1)
                                    menuBarState.openSubmenuIndexByDepth[depth] = index
                                }
                            } else {
                                onDismissAll()
                                item.onSelect()
                            }
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.swatchColor != null) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(item.swatchColor)
                                .border(
                                    0.75.dp,
                                    if (item.isChecked == true) Color.White else Color(0x66000000),
                                    RoundedCornerShape(2.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (item.isChecked == true) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(9.dp)
                                )
                            }
                        }
                        Spacer(Modifier.width(7.dp))
                    } else {
                        Box(modifier = Modifier.width(16.dp), contentAlignment = Alignment.CenterStart) {
                            if (item.isChecked == true) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = if (highlighted) Color.White else ResolveColors.CoralRed,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = localizeMenuItemLabel(item.label, isJa),
                        fontSize = 11.sp,
                        color = when {
                            !item.enabled -> ResolveColors.TextDisabled
                            highlighted -> Color.White
                            else -> ResolveColors.TextPrimary
                        },
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (item.shortcut.isNotEmpty()) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = item.shortcut,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = when {
                                !item.enabled -> ResolveColors.TextDisabled
                                highlighted -> Color(0xFFEAEAEA)
                                else -> ResolveColors.TextMuted
                            }
                        )
                    }

                    if (hasChildren) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Submenu",
                            tint = when {
                                !item.enabled -> ResolveColors.TextDisabled
                                highlighted -> Color.White
                                else -> ResolveColors.TextMuted
                            },
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            if (item.isDividerAfter) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 3.dp),
                    thickness = 0.5.dp,
                    color = ResolveColors.SubtleBorder
                )
            }
        }
    }
}

/**
 * Recursive cascading menu column used by [ResolveBottomPageSwitcher]'s options popup.
 *
 * 【日本語】[ResolveBottomPageSwitcher] のオプションポップアップ等で使用される再帰的メニューパネル描画コンポーザブル。
 */
@Composable
internal fun ResolveMenuPanelContent(
    items: List<ResolveMenuAction>,
    onDismissAll: () -> Unit,
    depth: Int = 0
) {
    val isJa = LocalResolveUiLang.current.isJa
    var openSubmenuIndex by remember { mutableStateOf<Int?>(null) }

    items.forEachIndexed { index, item ->
        if (item.isHeader) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = item.label.uppercase(Locale.US),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            val hasChildren = item.children.isNotEmpty()
            val isSubmenuOpen = openSubmenuIndex == index && hasChildren
            val interactionSource = remember { MutableInteractionSource() }
            val hovered by interactionSource.collectIsHoveredAsState()

            LaunchedEffect(hovered, hasChildren, item.enabled) {
                if (hovered) {
                    if (hasChildren && item.enabled) {
                        openSubmenuIndex = index
                    } else if (!hasChildren) {
                        delay(85L)
                        if (openSubmenuIndex != null && openSubmenuIndex != index) {
                            openSubmenuIndex = null
                        }
                    }
                }
            }

            Box(modifier = Modifier.fillMaxWidth()) {
                val highlighted = (hovered || isSubmenuOpen) && item.enabled
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(25.dp)
                        .background(
                            if (highlighted) ResolveColors.CoralRed.copy(alpha = 0.88f)
                            else Color.Transparent
                        )
                        .hoverable(interactionSource)
                        .clickable(enabled = item.enabled) {
                            if (hasChildren) {
                                openSubmenuIndex = if (openSubmenuIndex == index) null else index
                            } else {
                                onDismissAll()
                                item.onSelect()
                            }
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.width(16.dp), contentAlignment = Alignment.CenterStart) {
                        if (item.isChecked == true) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = if (highlighted) Color.White else ResolveColors.CoralRed,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                    Text(
                        text = localizeMenuItemLabel(item.label, isJa),
                        fontSize = 11.sp,
                        color = when {
                            !item.enabled -> ResolveColors.TextDisabled
                            highlighted -> Color.White
                            else -> ResolveColors.TextPrimary
                        },
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.shortcut.isNotEmpty()) {
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = item.shortcut,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = when {
                                !item.enabled -> ResolveColors.TextDisabled
                                highlighted -> Color(0xFFEAEAEA)
                                else -> ResolveColors.TextMuted
                            }
                        )
                    }
                    if (hasChildren) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Submenu",
                            tint = when {
                                !item.enabled -> ResolveColors.TextDisabled
                                highlighted -> Color.White
                                else -> ResolveColors.TextMuted
                            },
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                if (isSubmenuOpen && depth < 4) {
                    DropdownMenu(
                        expanded = true,
                        onDismissRequest = { openSubmenuIndex = null },
                        offset = DpOffset(244.dp, (-25).dp),
                        properties = PopupProperties(focusable = false),
                        modifier = Modifier
                            .widthIn(min = 228.dp, max = 300.dp)
                            .background(ResolveColors.PanelHeaderBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    ) {
                        ResolveMenuPanelContent(
                            items = item.children,
                            onDismissAll = onDismissAll,
                            depth = depth + 1
                        )
                    }
                }
            }
        }

        if (item.isDividerAfter) {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 3.dp),
                thickness = 0.5.dp,
                color = ResolveColors.SubtleBorder
            )
        }
    }
}
