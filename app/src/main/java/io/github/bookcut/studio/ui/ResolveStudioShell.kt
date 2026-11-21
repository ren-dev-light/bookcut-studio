/**
 * Root desktop application shell, Full-Page / Cinema Viewer overlays, and OS drag-and-drop host
 * for BookCut Studio (`io.github.bookcut.studio.ui`).
 *
 * Coordinates the 14-menu desktop bar, active 8-page workspace routing (`Media`, `Photo`, `Cut`, `Edit`,
 * `VFX`, `Color`, `Audio`, `Deliver`), bottom page switcher, non-blocking floating HUDs/scopes/console,
 * single-window menu hover overlay, global modal host, hardware keyboard shortcut dispatching, text-field
 * focus token tracking, and multi-window external file drag-and-drop ingestion.
 *
 * 【日本語】
 * BookCut Studio の最上位デスクトップアプリケーションシェル、フルページ／シネマビューアオーバーレイ、
 * およびOSマルチウィンドウ・ドラッグ＆ドロップ受け入れホスト。
 * 全14メニューバー、8つの制作ページ（`Media`、`Photo`、`Cut`、`Edit`、`VFX`、`Color`、`Audio`、`Deliver`）の切り替え、
 * 下部ページスイッチャー、非ブロッキング型フローティングHUD・ビデオスコープ・コンソール、グローバルモーダル群、
 * ハードウェアキーボードショートカット制御、テキスト入力フォーカス管理を一元的に統合します。
 */
package io.github.bookcut.studio.ui

import android.content.ClipData
import android.net.Uri
import android.view.DragEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.bookcut.studio.core.i18n.LocalResolveUiLang
import io.github.bookcut.studio.core.i18n.ResolveUiLang
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.input.resolveHardwareShortcuts
import io.github.bookcut.studio.core.model.ColorNodeType
import io.github.bookcut.studio.core.model.ResolvePage
import io.github.bookcut.studio.core.model.TimecodeUtils
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.DaVinciResolveTheme
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.LocalTextFieldFocusNotifier
import io.github.bookcut.studio.core.ui.LocalTextFieldTokenTracker
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.engine.color.ScopeAnalysisResult
import io.github.bookcut.studio.engine.color.VideoScopesEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.ui.chrome.ResolveBottomPageSwitcher
import io.github.bookcut.studio.ui.chrome.ResolveGlobalTopMenuBar
import io.github.bookcut.studio.ui.chrome.ResolveTopMenuOverlayHost
import io.github.bookcut.studio.ui.chrome.rememberTopMenuBarControllerState
import io.github.bookcut.studio.ui.color.ColorPageScreen
import io.github.bookcut.studio.ui.color.FloatingVideoScopesWindow
import io.github.bookcut.studio.ui.cut.CutPageScreen
import io.github.bookcut.studio.ui.deliver.DeliverPageScreen
import io.github.bookcut.studio.ui.edit.EditPageScreen
import io.github.bookcut.studio.ui.fairlight.FairlightPageScreen
import io.github.bookcut.studio.ui.fusion.FusionPageScreen
import io.github.bookcut.studio.ui.media.MediaPageScreen
import io.github.bookcut.studio.ui.modals.DataBurnInFloatingWindow
import io.github.bookcut.studio.ui.modals.FloatingTimecodeWindow
import io.github.bookcut.studio.ui.modals.GoToTimecodeFloatingHud
import io.github.bookcut.studio.ui.modals.ResolveModalHost
import io.github.bookcut.studio.ui.modals.ScriptingAndAiConsoleWindow
import io.github.bookcut.studio.ui.modals.UndoHistoryFloatingWindow
import io.github.bookcut.studio.ui.photo.PhotoPageScreen
import io.github.bookcut.studio.ui.viewer.ResolveFrameViewport
import io.github.bookcut.studio.ui.viewer.ResolveViewerZoomDropdown
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Top-level BookCut Studio Desktop Application Shell for Google Book OS & Android Desktop.
 *
 * Hosts:
 * - Hierarchical 14-menu Desktop Bar (`ResolveGlobalTopMenuBar`) with Live Save & 5-minute Edited escalation
 * - All 8 Studio Pages (`Media`, `Photo`, `Cut`, `Edit`, `VFX`, `Color`, `Audio`, `Deliver`)
 * - Persistent 8-Page Bottom Switcher (`ResolveBottomPageSwitcher`) with right-click visibility & compact options
 * - Full-Bleed Cinema Viewer (`state.viewerCinemaMode`, `Ctrl+F` / `Esc`) with auto-revealing Transport Scrub HUD
 * - Global Modal Host (`Project Manager`, `Create New Project`, `Project Settings`, `Quick Export`, `New Timeline`,
 *   `New Photo Album`, `Preferences`, `Keyboard Customization`, `Clip Attributes`, `Modify Marker`)
 * - Non-blocking Draggable Floating Utility Windows (`GoToTimecodeFloatingHud`, `DataBurnInFloatingWindow`,
 *   `FloatingTimecodeWindow`, `UndoHistoryFloatingWindow`, `ScriptingAndAiConsoleWindow`, `FloatingVideoScopesWindow`)
 * - Full Hardware Keyboard Dispatcher (`resolveHardwareShortcuts`) with custom preset & override support
 * - Multi-Window Desktop File Drag-and-Drop Target (`dragAndDropTarget`)
 *
 * 【日本語】
 * Google Book OS およびデスクトップ環境向けの BookCut Studio ルートアプリケーションシェル。
 * 全14階層のトップメニューバー、8つのワークスペースページ、下部ページスイッチャー、フルページ／シネマビューア、
 * フローティングユーティリティ・スコープ・コンソール、グローバルモーダルホスト、ハードウェアショートカットディスパッチャー、
 * および外部メディア／LUT／テンプレート／`.drp` プロジェクトのドラッグ＆ドロップ取り込みを統合します。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ResolveStudioShell(
    viewModel: ResolveViewModelImpl,
    onExternalDropEvent: ((uris: List<Uri>, rawDragEvent: DragEvent) -> Unit)? = null
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val rootFocusRequester = remember { FocusRequester() }
    val topMenuBarState = rememberTopMenuBarControllerState()
    var isExternalDragHovering by remember { mutableStateOf(false) }
    val activeFocusTokens = remember { java.util.concurrent.ConcurrentHashMap.newKeySet<Any>() }
    val legacyExternalFocusToken = remember { Any() }

    fun syncTextFieldFocusState() {
        val anyFocused = activeFocusTokens.isNotEmpty()
        if (viewModel.uiState.value.isTextFieldFocused != anyFocused) {
            viewModel.updateUi { it.copy(isTextFieldFocused = anyFocused) }
        }
    }

    // Clear legacy un-tokenized focus slot across page switches so unmounted external fields never stick
    LaunchedEffect(state.currentPage) {
        if (activeFocusTokens.remove(legacyExternalFocusToken)) {
            syncTextFieldFocusState()
        }
    }

    // Ensure root receives hardware key events immediately on Google Book OS launch
    LaunchedEffect(Unit) {
        runCatching { rootFocusRequester.requestFocus() }
    }

    // Re-request root focus on page switches, when Cinema/Full-Page Viewer toggles, or when modals dismiss
    LaunchedEffect(state.currentPage, state.viewerCinemaMode, state.viewerFullPageMode, state.hasAnyOpenModalOrMenu()) {
        if (!state.isTextFieldFocused && !state.hasAnyOpenModalOrMenu()) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    // Auto-clear transient status banner after 4.5 seconds
    LaunchedEffect(state.statusBannerMessage) {
        if (state.statusBannerMessage != null) {
            delay(4500L)
            viewModel.updateUi { cur ->
                if (cur.statusBannerMessage == state.statusBannerMessage) {
                    cur.copy(statusBannerMessage = null)
                } else cur
            }
        }
    }

    val dropTarget = remember(onExternalDropEvent) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                isExternalDragHovering = true
            }

            override fun onExited(event: DragAndDropEvent) {
                isExternalDragHovering = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                isExternalDragHovering = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                isExternalDragHovering = false
                val androidEvent = runCatching { event.toAndroidDragEvent() }.getOrNull() ?: return false
                val uris = extractClipDataUris(androidEvent.clipData)
                if (uris.isEmpty()) return false
                if (onExternalDropEvent != null) {
                    onExternalDropEvent.invoke(uris, androidEvent)
                } else {
                    uris.forEach { uri ->
                        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "DroppedClip.mp4"
                        viewModel.importExternalMediaDescriptor(uri.toString(), name)
                    }
                }
                return true
            }
        }
    }

    DaVinciResolveTheme {
        CompositionLocalProvider(
            LocalResolveUiLang provides ResolveUiLang.fromPreference(state.userPreferences.uiLanguage),
            LocalTextFieldTokenTracker provides { token, focused ->
                if (focused) activeFocusTokens.add(token) else activeFocusTokens.remove(token)
                syncTextFieldFocusState()
            },
            LocalTextFieldFocusNotifier provides { focused ->
                if (focused) activeFocusTokens.add(legacyExternalFocusToken) else activeFocusTokens.remove(legacyExternalFocusToken)
                syncTextFieldFocusState()
            }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (state.viewerCinemaMode) ResolveColors.PureBlack else ResolveColors.GlobalBarBg)
                    .let { if (state.viewerCinemaMode) it else it.systemBarsPadding() }
                    .focusRequester(rootFocusRequester)
                    .focusable()
                    .resolveHardwareShortcuts(
                        state = state,
                        controller = viewModel,
                        onClearTextFocus = {
                            activeFocusTokens.clear()
                            focusManager.clearFocus(force = true)
                            viewModel.updateUi { it.copy(isTextFieldFocused = false) }
                            runCatching { rootFocusRequester.requestFocus() }
                        },
                        onSplitAtPlayhead = { viewModel.splitClipsAtPlayhead() },
                        onDeleteSelected = { ripple -> viewModel.deleteSelectedTimelineClips(ripple) },
                        onAddMarkerAtPlayhead = {
                            if (ResolveEditorialActions.addSmartMarkerAtPlayhead(state, viewModel) == null) {
                                viewModel.addMarkerAtPlayhead()
                            }
                        },
                        onAddColorSerialNode = { viewModel.appendColorNodeToActiveClip(ColorNodeType.SERIAL_CORRECTOR) },
                        onAddColorParallelNode = { viewModel.appendColorNodeToActiveClip(ColorNodeType.PARALLEL_MIXER) },
                        onAddColorLayerNode = { viewModel.appendColorNodeToActiveClip(ColorNodeType.LAYER_MIXER) },
                        onToggleSelectedColorNode = { viewModel.toggleSelectedColorNodeEnabled() },
                        onExecuteNleFKey = { fKey, isShift -> viewModel.executeFunctionKeyEdit(fKey, isShift) }
                    )
                    .dragAndDropTarget(
                        shouldStartDragAndDrop = { ev ->
                            runCatching { ev.mimeTypes().isNotEmpty() }.getOrDefault(false)
                        },
                        target = dropTarget
                    )
            ) {
                if (state.viewerCinemaMode) {
                    // Full-bleed distraction-free Cinema Viewer (`Ctrl+F` / `Esc` to exit)
                    ResolveCinemaViewerOverlay(
                        state = state,
                        controller = viewModel
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // 1. Desktop Menu Bar (14 Hierarchical Menus) / 14階層デスクトップメニューバー（ホバー即時展開）
                        ResolveGlobalTopMenuBar(
                            state = state,
                            controller = viewModel,
                            menuBarState = topMenuBarState
                        )
                        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                        // 2. Active Workspace Page or Full Page Viewer (`Shift+F`) / アクティブ制作ページまたはフルページビューア
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            if (state.viewerFullPageMode) {
                                ResolveFullPageViewerWorkspace(
                                    state = state,
                                    controller = viewModel
                                )
                            } else {
                                when (state.currentPage) {
                                    ResolvePage.MEDIA -> MediaPageScreen(state = state, controller = viewModel)
                                    ResolvePage.PHOTO -> PhotoPageScreen(state = state, controller = viewModel)
                                    ResolvePage.CUT -> CutPageScreen(state = state, controller = viewModel)
                                    ResolvePage.EDIT -> EditPageScreen(state = state, controller = viewModel)
                                    ResolvePage.FUSION -> FusionPageScreen(state = state, controller = viewModel)
                                    ResolvePage.COLOR -> ColorPageScreen(state = state, controller = viewModel)
                                    ResolvePage.FAIRLIGHT -> FairlightPageScreen(state = state, controller = viewModel)
                                    ResolvePage.DELIVER -> DeliverPageScreen(state = state, controller = viewModel)
                                }
                            }
                        }

                        // 3. Persistent Bottom 8-Page Navigation Bar / 下部8ページ切り替えナビゲーションバー
                        ResolveBottomPageSwitcher(
                            state = state,
                            controller = viewModel
                        )
                    }
                }

                // 4. Non-Blocking Draggable Floating Utility Windows & HUDs / ドラッグ可能なフローティングHUD・スコープ・コンソール
                GoToTimecodeFloatingHud(
                    state = state,
                    controller = viewModel
                )
                DataBurnInFloatingWindow(
                    state = state,
                    controller = viewModel
                )
                FloatingTimecodeWindow(
                    state = state,
                    controller = viewModel
                )
                UndoHistoryFloatingWindow(
                    state = state,
                    controller = viewModel
                )
                if (state.showScriptingConsoleWindow) {
                    ScriptingAndAiConsoleWindow(
                        state = state,
                        controller = viewModel,
                        onClose = { viewModel.updateUi { it.copy(showScriptingConsoleWindow = false) } }
                    )
                }
                if (state.showFloatingScopesWindow) {
                    val scopeCtx = LocalContext.current
                    val activeProj = state.activeProject
                    val activeTl = activeProj.activeTimeline
                    var globalScopeResult by remember {
                        mutableStateOf(VideoScopesEngine.analyzeFrame(IntArray(64 * 36), 64, 36))
                    }
                    LaunchedEffect(
                        activeProj,
                        activeTl?.id,
                        activeTl?.playheadFrame,
                        state.colorScopeLowPassFilter,
                        state.colorScopeExtents
                    ) {
                        globalScopeResult = withContext(Dispatchers.Default) {
                            val rendered = TimelineFrameCompositor.renderTimelineFrame(
                                context = scopeCtx,
                                project = activeProj,
                                timeline = activeTl,
                                frameIndex = activeTl?.playheadFrame ?: 0L,
                                width = 256,
                                height = 144,
                                bypassColorAndFusion = state.bypassColorAndFusion,
                                customLuts = viewModel.customLuts,
                                precision = DecodePrecision.FAST_SCRUB
                            )
                            VideoScopesEngine.analyzeFrame(
                                argbPixels = rendered.gradedPixels,
                                width = 256,
                                height = 144,
                                lowPassFilter = state.colorScopeLowPassFilter,
                                computeExtents = state.colorScopeExtents
                            )
                        }
                    }
                    FloatingVideoScopesWindow(
                        scopeData = globalScopeResult,
                        primaryScopeType = state.colorScopeType,
                        onSelectPrimaryScopeType = { st -> viewModel.updateUi { it.copy(colorScopeType = st) } },
                        scopesLayoutCount = state.colorScopesLayoutCount,
                        onChangeScopesLayoutCount = { c -> viewModel.updateUi { it.copy(colorScopesLayoutCount = c) } },
                        quadrantTypes = state.colorScopeQuadrantTypes,
                        onChangeQuadrantType = { idx, st ->
                            viewModel.updateUi { ui ->
                                val list = ui.colorScopeQuadrantTypes.toMutableList()
                                while (list.size < 4) list.add(st)
                                list[idx.coerceIn(0, 3)] = st
                                ui.copy(colorScopeQuadrantTypes = list)
                            }
                        },
                        showExtents = state.colorScopeExtents,
                        onToggleExtents = { viewModel.updateUi { it.copy(colorScopeExtents = !it.colorScopeExtents) } },
                        lowPassFilter = state.colorScopeLowPassFilter,
                        onToggleLowPassFilter = { viewModel.updateUi { it.copy(colorScopeLowPassFilter = !it.colorScopeLowPassFilter) } },
                        viewerHoveredRgb = state.viewerHoveredRgb,
                        viewerHoveredCoord = state.viewerHoveredCoord,
                        onClose = { viewModel.updateUi { it.copy(showFloatingScopesWindow = false) } }
                    )
                }

                // Status Toast Pill / ステータストースト通知ピル
                state.statusBannerMessage?.let { banner ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = 16.dp,
                                bottom = if (!state.viewerCinemaMode && state.showPageNavigation) 88.dp else 52.dp
                            )
                            .background(ResolveColors.ElevatedCardBg, RoundedCornerShape(4.dp))
                            .border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
                            .clickable { viewModel.updateUi { it.copy(statusBannerMessage = null) } }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = banner,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = ResolveColors.TextPrimary
                        )
                    }
                }

                // Multi-Window Drag-and-Drop Visual Drop Ring / マルチウィンドウ・ドラッグ＆ドロップ受け入れ枠
                if (isExternalDragHovering) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(4.dp)
                            .border(2.dp, ResolveColors.CoralRed, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .background(ResolveColors.GlobalBarBg.copy(alpha = 0.92f), RoundedCornerShape(6.dp))
                                .border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(6.dp))
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = rStr(
                                    "Drop Media, RAW Stills, .cube LUT, .drfx / .ograf / .lottie, or .drp Project into BookCut Studio",
                                    "メディア、RAW静止画、.cube LUT、.drfx / .ograf / .lottie、または .drp プロジェクトを BookCut Studio にドロップ"
                                ),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextPrimary
                            )
                        }
                    }
                }

                // 5. Single-Window Unified Top Menu Hover Overlay / 単一ウィンドウ統合型トップメニューオーバーレイ
                if (!state.viewerCinemaMode) {
                    ResolveTopMenuOverlayHost(
                        state = state,
                        controller = viewModel,
                        menuBarState = topMenuBarState
                    )
                }

                // 6. Global Modal Dialog Host / グローバルモーダルダイアログホスト
                ResolveModalHost(
                    state = state,
                    controller = viewModel
                )
            }
        }
    }
}

/**
 * Full Page Viewer (`Workspace > Viewer Mode > Full Page Viewer`, `Shift+F`).
 * Expands the active Source or Timeline Viewer across the entire workspace area while keeping
 * the top menu bar and bottom 8-page switcher accessible.
 *
 * 【日本語】
 * フルページビューア（`Workspace > Viewer Mode > Full Page Viewer` / `Shift+F`）。
 * トップメニューバーと下部8ページスイッチャーを表示したまま、中央ワークスペース全体にソースまたはタイムラインビューアと
 * トランスポート／スクラブバーを拡大表示します。
 */
@Composable
private fun ResolveFullPageViewerWorkspace(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val isSource = state.isSourceViewerFocused
    val sourceMedia = remember(project.mediaPool, state.sourceViewerMediaId, state.selectedMediaPoolItemIds) {
        val id = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull()
        project.mediaPool.firstOrNull { it.id == id }
    }
    val fps = remember(isSource, sourceMedia, timeline, project.settings.timelineFrameRate) {
        val raw = when {
            isSource && sourceMedia != null -> sourceMedia.fps
            timeline?.useCustomSettings == true -> timeline.customFps
            else -> project.settings.timelineFrameRate
        }
        raw.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    }
    val currentFrame = if (isSource) state.sourceViewerFrame else (timeline?.playheadFrame ?: 0L)
    val totalFrames = if (isSource) {
        (sourceMedia?.durationFrames ?: 240L).coerceAtLeast(1L)
    } else {
        (timeline?.durationFrames ?: 240L).coerceAtLeast(1L)
    }
    val startTc = if (isSource) sourceMedia?.startTc ?: "01:00:00:00" else timeline?.startTimecode ?: "01:00:00:00"
    val liveTc = remember(currentFrame, fps, startTc) {
        TimecodeUtils.framesToTimecode(currentFrame, fps, startTc)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.ViewerSurround)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ResolveViewerZoomDropdown(
                    currentPreset = state.viewerZoomPreset,
                    onSelectPreset = { preset ->
                        controller.updateUi {
                            it.copy(
                                viewerZoomPreset = preset,
                                viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                            )
                        }
                    }
                )
                Text(
                    text = if (isSource) "FULL PAGE VIEWER • SOURCE: ${sourceMedia?.name ?: "No Clip"}"
                    else "FULL PAGE VIEWER • ${timeline?.name ?: project.name}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = liveTc,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.CoralRed
                )
                ResolvePillButton(
                    text = "Exit Full Page (Shift+F)",
                    isPrimaryAccent = true,
                    height = 22.dp,
                    onClick = { ResolveEditorialActions.toggleFullPageViewer(state, controller) }
                )
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Expanded Viewport
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(ResolveColors.PureBlack)
        ) {
            ResolveFrameViewport(
                project = project,
                modifier = Modifier.fillMaxSize(),
                isSourceViewer = isSource,
                sourceMediaItem = sourceMedia,
                timeline = timeline,
                frameIndex = currentFrame,
                bypassColorAndFusion = state.bypassColorAndFusion,
                splitScreenWipe = state.colorSplitScreenWipe,
                showSafeAreaGuides = state.safeAreaEnabled,
                showActionSafe = state.showActionSafe,
                showTitleSafe = state.showTitleSafe,
                showCenterCrosshair = state.showCenterCrosshair,
                safeAreaAspectOverlay = state.safeAreaAspectOverlay,
                customLuts = controller.customLuts,
                isPlaying = state.isPlaying,
                viewerZoomPreset = state.viewerZoomPreset,
                viewerZoomResetSignal = state.viewerZoomResetSignal,
                onSelectZoomPreset = { preset ->
                    controller.updateUi {
                        it.copy(
                            viewerZoomPreset = preset,
                            viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                        )
                    }
                }
            )
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)
        // Transport & Scrubber strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .background(ResolveColors.PanelHeaderBg)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CinemaTransportIconButton(
                icon = Icons.Default.SkipPrevious,
                contentDescription = "Previous Edit",
                onClick = { controller.jumpPrevEditPoint() }
            )
            CinemaTransportIconButton(
                icon = Icons.Default.FastRewind,
                contentDescription = "Play Reverse (J)",
                onClick = { controller.shuttleReverseJ() }
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(ResolveColors.CoralRed)
                    .clickable { controller.togglePlayPause() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play / Stop",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
            CinemaTransportIconButton(
                icon = Icons.Default.FastForward,
                contentDescription = "Play Forward (L)",
                onClick = { controller.shuttleForwardL() }
            )
            CinemaTransportIconButton(
                icon = Icons.Default.SkipNext,
                contentDescription = "Next Edit",
                onClick = { controller.jumpNextEditPoint() }
            )
            Slider(
                value = currentFrame.toFloat().coerceIn(0f, (totalFrames - 1L).coerceAtLeast(1L).toFloat()),
                onValueChange = { raw ->
                    val target = raw.roundToLong().coerceIn(0L, (totalFrames - 1L).coerceAtLeast(0L))
                    if (isSource) controller.seekSourceFrame(target) else controller.seekTimelineFrame(target)
                },
                valueRange = 0f..(totalFrames - 1L).coerceAtLeast(1L).toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = ResolveColors.CoralRed,
                    activeTrackColor = ResolveColors.CoralRed,
                    inactiveTrackColor = ResolveColors.SubtleBorder
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(20.dp)
            )
            Text(
                text = TimecodeUtils.framesToTimecode(totalFrames, fps, startTc),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = ResolveColors.TextMuted
            )
        }
    }
}

/**
 * Full-bleed distraction-free Cinema Viewer (`Workspace > Viewer Mode > Cinema Viewer`, `Ctrl+F`).
 * Surrounds the live composited frame in pure black (`#000000`) and reveals a floating Transport & Scrub HUD
 * on pointer movement, hover, or tap. Press `Esc` or `Ctrl+F` to exit cleanly.
 *
 * 【日本語】
 * 画面全体を純黒（`#000000`）で囲む没入型シネマビューアオーバーレイ（`Ctrl+F`）。
 * ポインター移動・ホバー・タップ時に上部ステータスバーと下部トランスポート＆スクラブHUDを自動表示し、
 * 無操作時は自動的にフェードアウトします（`Esc` または `Ctrl+F` で終了）。
 */
@Composable
private fun ResolveCinemaViewerOverlay(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val timeline = project.activeTimeline
    val isSource = state.isSourceViewerFocused
    val sourceMedia = remember(project.mediaPool, state.sourceViewerMediaId, state.selectedMediaPoolItemIds) {
        val id = state.sourceViewerMediaId ?: state.selectedMediaPoolItemIds.firstOrNull()
        project.mediaPool.firstOrNull { it.id == id }
    }

    val fps = remember(isSource, sourceMedia, timeline, project.settings.timelineFrameRate) {
        val raw = when {
            isSource && sourceMedia != null -> sourceMedia.fps
            timeline?.useCustomSettings == true -> timeline.customFps
            else -> project.settings.timelineFrameRate
        }
        raw.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    }

    val currentFrame = if (isSource) state.sourceViewerFrame else (timeline?.playheadFrame ?: 0L)
    val totalFrames = remember(isSource, sourceMedia, timeline) {
        if (isSource) {
            (sourceMedia?.durationFrames ?: 240L).coerceAtLeast(1L)
        } else {
            (timeline?.durationFrames ?: 240L).coerceAtLeast(1L)
        }
    }
    val startTc = if (isSource) {
        sourceMedia?.startTc ?: "01:00:00:00"
    } else {
        timeline?.startTimecode ?: "01:00:00:00"
    }
    val liveTc = remember(currentFrame, fps, startTc) {
        TimecodeUtils.framesToTimecode(currentFrame, fps, startTc)
    }

    var pointerActivityPulse by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var hudVisible by remember { mutableStateOf(true) }
    val hudHoverSource = remember { MutableInteractionSource() }
    val isHudHovered by hudHoverSource.collectIsHoveredAsState()

    val currentNotifyActivity by rememberUpdatedState(newValue = {
        pointerActivityPulse = System.currentTimeMillis()
        hudVisible = true
    })

    // Auto-hide Cinema HUD after 3 seconds of pointer inactivity when not hovering the transport bar
    LaunchedEffect(pointerActivityPulse, isHudHovered, state.isPlaying) {
        if (!isHudHovered) {
            delay(3200L)
            if (!isHudHovered) {
                hudVisible = false
            }
        } else {
            hudVisible = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ResolveColors.PureBlack)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.type == PointerEventType.Move ||
                            ev.type == PointerEventType.Press ||
                            ev.type == PointerEventType.Enter
                        ) {
                            currentNotifyActivity()
                        }
                    }
                }
            }
    ) {
        ResolveFrameViewport(
            project = project,
            modifier = Modifier.fillMaxSize(),
            isSourceViewer = isSource,
            sourceMediaItem = sourceMedia,
            timeline = timeline,
            frameIndex = currentFrame,
            bypassColorAndFusion = state.bypassColorAndFusion,
            splitScreenWipe = state.colorSplitScreenWipe,
            showSafeAreaGuides = state.safeAreaEnabled,
            showActionSafe = state.showActionSafe,
            showTitleSafe = state.showTitleSafe,
            showCenterCrosshair = state.showCenterCrosshair,
            safeAreaAspectOverlay = state.safeAreaAspectOverlay,
            customLuts = controller.customLuts,
            isPlaying = state.isPlaying,
            viewerZoomPreset = state.viewerZoomPreset,
            viewerZoomResetSignal = state.viewerZoomResetSignal,
            onSelectZoomPreset = { preset ->
                controller.updateUi {
                    it.copy(
                        viewerZoomPreset = preset,
                        viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                    )
                }
            }
        )

        if (hudVisible || isHudHovered) {
            // Top subtle Cinema header pill
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xD915161A))
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(20.dp))
                    .hoverable(hudHoverSource)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (isSource) {
                        "CINEMA VIEWER • SOURCE: ${sourceMedia?.name ?: "No Clip"}"
                    } else {
                        "CINEMA VIEWER • ${timeline?.name ?: project.name}"
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                ResolveViewerZoomDropdown(
                    currentPreset = state.viewerZoomPreset,
                    onSelectPreset = { preset ->
                        controller.updateUi {
                            it.copy(
                                viewerZoomPreset = preset,
                                viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                            )
                        }
                    }
                )

                ResolvePillButton(
                    text = if (state.bypassColorAndFusion) "Grades Bypassed (Shift+D)" else "Grades Active",
                    isPrimaryAccent = state.bypassColorAndFusion,
                    onClick = {
                        controller.updateUi { it.copy(bypassColorAndFusion = !it.bypassColorAndFusion) }
                    },
                    height = 22.dp
                )

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(ResolveColors.CoralRedDim)
                        .border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(12.dp))
                        .clickable { controller.updateUi { it.copy(viewerCinemaMode = false) } }
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CloseFullscreen,
                        contentDescription = "Exit Cinema Viewer",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Exit (Esc / Ctrl+F)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }

            // Bottom floating Transport & Scrub HUD
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 22.dp, start = 48.dp, end = 48.dp)
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xE615161A))
                    .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(8.dp))
                    .hoverable(hudHoverSource)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Slider(
                    value = currentFrame.toFloat().coerceIn(0f, (totalFrames - 1L).coerceAtLeast(1L).toFloat()),
                    onValueChange = { raw ->
                        val target = raw.roundToLong().coerceIn(0L, (totalFrames - 1L).coerceAtLeast(0L))
                        if (isSource) {
                            controller.seekSourceFrame(target)
                        } else {
                            controller.seekTimelineFrame(target)
                        }
                    },
                    valueRange = 0f..(totalFrames - 1L).coerceAtLeast(1L).toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = ResolveColors.CoralRed,
                        activeTrackColor = ResolveColors.CoralRed,
                        inactiveTrackColor = ResolveColors.SubtleBorder
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = liveTc,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = ResolveColors.CoralRed
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CinemaTransportIconButton(
                            icon = Icons.Default.SkipPrevious,
                            contentDescription = "Previous Edit",
                            onClick = { controller.jumpPrevEditPoint() }
                        )
                        CinemaTransportIconButton(
                            icon = Icons.Default.FastRewind,
                            contentDescription = "Play Reverse (J)",
                            onClick = { controller.shuttleReverseJ() }
                        )
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(ResolveColors.CoralRed)
                                .clickable { controller.togglePlayPause() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Play / Stop (Space)",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        CinemaTransportIconButton(
                            icon = Icons.Default.FastForward,
                            contentDescription = "Play Forward (L)",
                            onClick = { controller.shuttleForwardL() }
                        )
                        CinemaTransportIconButton(
                            icon = Icons.Default.SkipNext,
                            contentDescription = "Next Edit",
                            onClick = { controller.jumpNextEditPoint() }
                        )
                    }

                    Text(
                        text = TimecodeUtils.framesToTimecode(totalFrames, fps, startTc),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextMuted
                    )
                }
            }
        }
    }
}

/**
 * Circular transport button (`Skip`, `J` reverse shuttle, `L` forward shuttle) used in Full-Page and Cinema Viewer HUDs.
 *
 * 【日本語】フルページビューアおよびシネマビューアのトランスポートバーで使用される円形コントロールボタン。
 */
@Composable
private fun CinemaTransportIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(ResolveColors.ElevatedCardBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = ResolveColors.TextPrimary,
            modifier = Modifier.size(15.dp)
        )
    }
}

/**
 * Extracts all non-null content/file [Uri] items from an Android drag-and-drop [ClipData] payload.
 *
 * 【日本語】Android のドラッグ＆ドロップ [ClipData] ペイロードから有効な [Uri] リストを抽出します。
 */
private fun extractClipDataUris(clipData: ClipData?): List<Uri> {
    if (clipData == null) return emptyList()
    val list = ArrayList<Uri>(clipData.itemCount)
    for (i in 0 until clipData.itemCount) {
        clipData.getItemAt(i)?.uri?.let { list.add(it) }
    }
    return list
}
