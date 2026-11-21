/**
 * Hierarchical menu definitions for Menus 8–14 (`View`, `Playback`, `VFX`, `Color`, `Audio`, `Workspace`, `Help`).
 *
 * Connects viewer zoom/safe-area/split-screen overlays, J/K/L transport & render-cache policies, VFX node insertion,
 * Color corrector/still/memory-bank/LUT actions, Audio bus/patch/normalization/VCA dialogs, workspace panel visibility
 * & layout presets, Cinema/Full-Page viewer toggles, and Help/Codec Diagnostics dialogs.
 *
 * 【日本語】
 * トップメニュー後半（8〜14：`View`、`Playback`、`VFX`、`Color`、`Audio`、`Workspace`、`Help`）の階層定義。
 * ビューアのズーム・セーフエリア・分割比較表示、再生・プロキシ・レンダーキャッシュ制御、VFXノード追加、
 * カラーノード・メモリーバンク操作、オーディオバス・パッチ・正規化・VCA設定、ワークスペースパネル切り替え、
 * シネマ／フルページビューア、およびユーザーガイド・システム診断ダイアログを構築します。
 */
package io.github.bookcut.studio.ui.chrome

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ReferenceWipeMode
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.state.SplitScreenCompareMode
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Builds Menus 8–14 (`View`, `Playback`, `VFX`, `Color`, `Audio`, `Workspace`, `Help`) of the BookCut Studio
 * top menu bar with live checkmarks, color memory slots, active VFX node wiring, audio bus dialogs, and workspace presets.
 *
 * 【日本語】
 * BookCut Studio トップメニュー後半のメニュー8〜14（`View`、`Playback`、`VFX`、`Color`、`Audio`、`Workspace`、`Help`）を構築します。
 * ビューア表示状態、再生・キャッシュ設定、VFXノード挿入、カラーメモリー、オーディオバス設定、ワークスペース切替を連動させます。
 */
internal fun buildMacOsWorkspaceAndPageMenuDefinitions(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    primarySelectedClip: TimelineClip?,
    onOpenBusFormat: () -> Unit,
    onOpenPatchIo: () -> Unit,
    onOpenNormalizeAudio: () -> Unit,
    onOpenBusAssign: () -> Unit,
    onOpenLinkGroup: () -> Unit,
    onOpenVcaGroups: () -> Unit,
    onOpenReferenceManual: () -> Unit,
    onOpenKeyboardReference: () -> Unit,
    onOpenWelcomeTutorial: () -> Unit,
    onOpenSystemDiagnostics: () -> Unit
): List<Pair<String, List<ResolveMenuAction>>> {
    val project = state.activeProject
    val activeTimeline = project.activeTimeline
    val memorySlots = listOf("A", "B", "C", "D", "E", "F", "G", "H")
    val activeFusionClip = FusionFlowEngine.resolveActiveFusionClip(activeTimeline, state.selectedTimelineClipIds)
    val activeFusionNode = activeFusionClip?.fusionComposition?.let { comp ->
        comp.nodes.firstOrNull { it.id == comp.selectedNodeId }
    }
    val contextualWorkspacePanelItems = buildContextualPanelMenuActions(state, controller)

    return listOf(
        // 8. View / 表示メニュー
        "View" to listOf(
            ResolveMenuAction(
                label = "Zoom",
                children = listOf(
                    ResolveMenuAction(
                        label = "Zoom In",
                        shortcut = "Ctrl+=",
                        onSelect = {
                            controller.updateUi { cur ->
                                val nextZoom = (cur.photoViewerZoom * 1.25f).coerceIn(0.125f, 16f)
                                val nextTlZoom = (cur.editTimelineZoom * 1.25f).coerceIn(0.15f, 12f)
                                val nextFlZoom = (cur.fairlightTimelineZoom * 1.25f).coerceIn(0.15f, 8f)
                                cur.copy(
                                    photoViewerZoom = nextZoom,
                                    editTimelineZoom = nextTlZoom,
                                    fairlightTimelineZoom = nextFlZoom,
                                    viewerZoomPreset = "${(nextZoom * 100f).roundToInt()}%",
                                    viewerZoomResetSignal = cur.viewerZoomResetSignal + 1L
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Zoom Out",
                        shortcut = "Ctrl+-",
                        isDividerAfter = true,
                        onSelect = {
                            controller.updateUi { cur ->
                                val nextZoom = (cur.photoViewerZoom / 1.25f).coerceIn(0.125f, 16f)
                                val nextTlZoom = (cur.editTimelineZoom / 1.25f).coerceIn(0.15f, 12f)
                                val nextFlZoom = (cur.fairlightTimelineZoom / 1.25f).coerceIn(0.15f, 8f)
                                cur.copy(
                                    photoViewerZoom = nextZoom,
                                    editTimelineZoom = nextTlZoom,
                                    fairlightTimelineZoom = nextFlZoom,
                                    viewerZoomPreset = "${(nextZoom * 100f).roundToInt()}%",
                                    viewerZoomResetSignal = cur.viewerZoomResetSignal + 1L
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Zoom to Fit",
                        shortcut = "Shift+Z",
                        isChecked = state.viewerZoomPreset == "Fit",
                        isDividerAfter = true,
                        onSelect = {
                            ResolveEditorialActions.handleShiftZFitZoom(state, controller)
                            controller.updateUi {
                                it.copy(
                                    viewerZoomPreset = "Fit",
                                    photoViewerZoom = 1.0f,
                                    photoViewerPanX = 0f,
                                    photoViewerPanY = 0f,
                                    viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "50%",
                        isChecked = state.viewerZoomPreset == "50%",
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    viewerZoomPreset = "50%",
                                    photoViewerZoom = 0.5f,
                                    viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "100%",
                        isChecked = state.viewerZoomPreset == "100%",
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    viewerZoomPreset = "100%",
                                    photoViewerZoom = 1.0f,
                                    viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "200%",
                        isChecked = state.viewerZoomPreset == "200%",
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    viewerZoomPreset = "200%",
                                    photoViewerZoom = 2.0f,
                                    viewerZoomResetSignal = it.viewerZoomResetSignal + 1L
                                )
                            }
                        }
                    )
                )
            ),
            ResolveMenuAction(
                label = "Safe Area",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction(
                        label = "On / Off",
                        isChecked = state.safeAreaEnabled,
                        isDividerAfter = true,
                        onSelect = { controller.updateUi { it.copy(safeAreaEnabled = !it.safeAreaEnabled) } }
                    ),
                    ResolveMenuAction(
                        label = "Action",
                        isChecked = state.showActionSafe,
                        onSelect = {
                            controller.updateUi {
                                it.copy(safeAreaEnabled = true, showActionSafe = !it.showActionSafe)
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Title",
                        isChecked = state.showTitleSafe,
                        onSelect = {
                            controller.updateUi {
                                it.copy(safeAreaEnabled = true, showTitleSafe = !it.showTitleSafe)
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Center",
                        isChecked = state.showCenterCrosshair,
                        isDividerAfter = true,
                        onSelect = {
                            controller.updateUi {
                                it.copy(safeAreaEnabled = true, showCenterCrosshair = !it.showCenterCrosshair)
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Aspect 2.39:1",
                        isChecked = abs(state.safeAreaAspectOverlay - 2.39f) < 0.01f,
                        onSelect = {
                            controller.updateUi { it.copy(safeAreaEnabled = true, safeAreaAspectOverlay = 2.39f) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Aspect 1.85:1",
                        isChecked = abs(state.safeAreaAspectOverlay - 1.85f) < 0.01f,
                        onSelect = {
                            controller.updateUi { it.copy(safeAreaEnabled = true, safeAreaAspectOverlay = 1.85f) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Aspect 16:9",
                        isChecked = abs(state.safeAreaAspectOverlay - (16f / 9f)) < 0.02f,
                        onSelect = {
                            controller.updateUi { it.copy(safeAreaEnabled = true, safeAreaAspectOverlay = 16f / 9f) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Aspect Off",
                        isChecked = state.safeAreaAspectOverlay <= 0.01f,
                        onSelect = {
                            controller.updateUi { it.copy(safeAreaAspectOverlay = 0f) }
                        }
                    )
                )
            ),
            ResolveMenuAction(
                label = "Bypass Color and VFX",
                shortcut = "Shift+D",
                isChecked = state.bypassColorAndFusion,
                onSelect = {
                    controller.updateUi { it.copy(bypassColorAndFusion = !it.bypassColorAndFusion) }
                }
            ),
            ResolveMenuAction(
                label = "Viewer Overlay",
                children = listOf(
                    "Transform" to "Transform",
                    "Crop" to "Crop",
                    "Dynamic Zoom" to "DynamicZoom",
                    "VFX Overlay" to "VFXOverlay",
                    "Power Window" to "PowerWindow",
                    "Qualifier" to "Qualifier",
                    "Annotations" to "Annotations"
                ).mapIndexed { idx, (label, modeKey) ->
                    ResolveMenuAction(
                        label = label,
                        isChecked = state.viewerOverlayToolMode == modeKey,
                        isDividerAfter = idx == 6,
                        onSelect = {
                            controller.updateUi { cur ->
                                cur.copy(
                                    viewerOverlayToolMode = modeKey,
                                    colorShowPowerWindowOverlay = true,
                                    colorViewerOverlayMode = when (modeKey) {
                                        "Qualifier" -> "Qualifier"
                                        "PowerWindow" -> "Window"
                                        else -> cur.colorViewerOverlayMode
                                    },
                                    photoShowOnCanvasHud = true,
                                    statusBannerMessage = "Viewer Overlay: $label"
                                )
                            }
                        }
                    )
                } + ResolveMenuAction(
                    label = "Off",
                    isChecked = state.viewerOverlayToolMode == "Off",
                    onSelect = {
                        controller.updateUi {
                            it.copy(
                                viewerOverlayToolMode = "Off",
                                colorShowPowerWindowOverlay = false,
                                photoShowOnCanvasHud = false,
                                statusBannerMessage = "Viewer Overlay: Off"
                            )
                        }
                    }
                )
            ),
            ResolveMenuAction(
                label = "Show Audio Waveforms",
                isChecked = state.showAudioWaveforms,
                onSelect = {
                    controller.updateUi {
                        val next = !it.showAudioWaveforms
                        it.copy(
                            showAudioWaveforms = next,
                            statusBannerMessage = if (next) "Audio Waveforms Shown" else "Audio Waveforms Hidden"
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Timeline Thumbnail Mode",
                isDividerAfter = true,
                children = listOf(
                    "Film" to "Film",
                    "Head / Tail" to "HeadTail",
                    "Head" to "Head",
                    "Off" to "Off"
                ).map { (label, modeValue) ->
                    ResolveMenuAction(
                        label = label,
                        isChecked = state.timelineThumbnailMode == modeValue,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    timelineThumbnailMode = modeValue,
                                    statusBannerMessage = "Timeline Thumbnails: $label"
                                )
                            }
                        }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Split Screen",
                children = listOf(
                    ResolveMenuAction(
                        label = "Off",
                        isChecked = state.colorSplitScreenMode == SplitScreenCompareMode.OFF,
                        isDividerAfter = true,
                        onSelect = {
                            controller.updateUi {
                                it.copy(colorSplitScreenMode = SplitScreenCompareMode.OFF)
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Selected Clip vs Original",
                        isChecked = state.colorSplitScreenMode == SplitScreenCompareMode.UNGRADED,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorSplitScreenMode = SplitScreenCompareMode.UNGRADED,
                                    colorReferenceWipeActive = false,
                                    colorSplitScreenWipe = false
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Versions",
                        isChecked = state.colorSplitScreenMode == SplitScreenCompareMode.VERSIONS,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorSplitScreenMode = SplitScreenCompareMode.VERSIONS,
                                    colorReferenceWipeActive = false,
                                    colorSplitScreenWipe = false
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Selected Clips",
                        isChecked = state.colorSplitScreenMode == SplitScreenCompareMode.SELECTED_CLIPS,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorSplitScreenMode = SplitScreenCompareMode.SELECTED_CLIPS,
                                    colorReferenceWipeActive = false,
                                    colorSplitScreenWipe = false
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Gallery Stills",
                        isChecked = state.colorSplitScreenMode == SplitScreenCompareMode.GALLERY_STILLS,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorSplitScreenMode = SplitScreenCompareMode.GALLERY_STILLS,
                                    colorReferenceWipeActive = false,
                                    colorSplitScreenWipe = false
                                )
                            }
                        }
                    )
                )
            ),
            ResolveMenuAction(
                label = "Highlight",
                children = listOf(
                    ResolveMenuAction(
                        label = "Off",
                        isChecked = state.colorHighlightMode == HighlightViewMode.OFF && !state.colorHighlightMattePreview,
                        isDividerAfter = true,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorHighlightMode = HighlightViewMode.OFF,
                                    colorHighlightMattePreview = false
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Highlight Color",
                        shortcut = "Shift+H",
                        isChecked = state.colorHighlightMode == HighlightViewMode.COLOR,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorHighlightMode = HighlightViewMode.COLOR,
                                    colorHighlightMattePreview = true
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Highlight B/W",
                        shortcut = "Alt+Shift+H",
                        isChecked = state.colorHighlightMode == HighlightViewMode.BW_MATTE,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorHighlightMode = HighlightViewMode.BW_MATTE,
                                    colorHighlightMattePreview = true
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Highlight Difference",
                        isChecked = state.colorHighlightMode == HighlightViewMode.DIFFERENCE,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorHighlightMode = HighlightViewMode.DIFFERENCE,
                                    colorHighlightMattePreview = true
                                )
                            }
                        }
                    )
                )
            ),
            ResolveMenuAction(
                label = "Reference Wipe Mode",
                children = listOf(
                    ReferenceWipeMode.HORIZONTAL,
                    ReferenceWipeMode.VERTICAL,
                    ReferenceWipeMode.DIAGONAL,
                    ReferenceWipeMode.BOX,
                    ReferenceWipeMode.MIX,
                    ReferenceWipeMode.DIFFERENCE
                ).mapIndexed { idx, mode ->
                    ResolveMenuAction(
                        label = mode.label,
                        isChecked = state.colorReferenceWipeMode == mode,
                        isDividerAfter = idx == 5,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorReferenceWipeMode = mode,
                                    colorReferenceWipeActive = true,
                                    colorSplitScreenWipe = true,
                                    colorSplitScreenMode = SplitScreenCompareMode.OFF
                                )
                            }
                        }
                    )
                } + ResolveMenuAction(
                    label = "Invert Wipe",
                    shortcut = "Alt+W",
                    isChecked = state.colorReferenceWipeInvert,
                    onSelect = {
                        controller.updateUi {
                            it.copy(colorReferenceWipeInvert = !it.colorReferenceWipeInvert)
                        }
                    }
                )
            ),
            ResolveMenuAction(
                label = "Reference Wipe Source",
                children = listOf(
                    ResolveMenuAction(
                        label = "Gallery Still",
                        isChecked = !state.colorWipeSourceMode.equals("Timeline", ignoreCase = true),
                        onSelect = {
                            controller.updateUi {
                                it.copy(colorPhotoUi = it.colorPhotoUi.copy(wipeSourceMode = "Gallery"))
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Timeline",
                        isChecked = state.colorWipeSourceMode.equals("Timeline", ignoreCase = true),
                        onSelect = {
                            controller.updateUi {
                                it.copy(colorPhotoUi = it.colorPhotoUi.copy(wipeSourceMode = "Timeline"))
                            }
                        }
                    )
                )
            ),
            ResolveMenuAction(
                label = "Unmix",
                isChecked = state.colorUnmixActive,
                onSelect = {
                    controller.updateUi {
                        val nextUnmix = !it.colorUnmixActive
                        it.copy(
                            colorPhotoUi = it.colorPhotoUi.copy(unmixActive = nextUnmix),
                            statusBannerMessage = if (nextUnmix) "Unmix Active" else "Unmix Off"
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Stills",
                children = listOf(
                    ResolveMenuAction("Grab Still", shortcut = "Ctrl+Alt+G", onSelect = {
                        controller.grabColorStillFromActiveViewer()
                    }),
                    ResolveMenuAction(
                        label = "Play Still (Reference Wipe)",
                        shortcut = "Ctrl+W",
                        isChecked = state.colorReferenceWipeActive || state.colorSplitScreenWipe,
                        onSelect = {
                            controller.updateUi {
                                val next = !(it.colorReferenceWipeActive || it.colorSplitScreenWipe)
                                it.copy(
                                    colorReferenceWipeActive = next,
                                    colorSplitScreenWipe = next,
                                    colorSplitScreenMode = if (next) SplitScreenCompareMode.OFF else it.colorSplitScreenMode
                                )
                            }
                        }
                    )
                )
            ),
            ResolveMenuAction(
                label = "Window Outline",
                children = listOf(
                    ResolveMenuAction(
                        label = "On",
                        isChecked = state.colorShowPowerWindowOverlay && state.colorViewerOverlayMode == "Window",
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorShowPowerWindowOverlay = true,
                                    colorViewerOverlayMode = "Window",
                                    viewerOverlayToolMode = "PowerWindow",
                                    statusBannerMessage = "Window Outline: On"
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Off",
                        isChecked = !state.colorShowPowerWindowOverlay,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorShowPowerWindowOverlay = false,
                                    viewerOverlayToolMode = if (it.viewerOverlayToolMode == "PowerWindow") "Off" else it.viewerOverlayToolMode,
                                    statusBannerMessage = "Window Outline: Off"
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Only UI",
                        isChecked = state.colorShowPowerWindowOverlay && state.colorViewerOverlayMode == "OnlyUI",
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorShowPowerWindowOverlay = true,
                                    colorViewerOverlayMode = "OnlyUI",
                                    statusBannerMessage = "Window Outline: Only UI"
                                )
                            }
                        }
                    )
                )
            )
        ),

        // 9. Playback / 再生・キャッシュメニュー
        "Playback" to listOf(
            ResolveMenuAction(
                label = if (state.isPlaying) "Stop" else "Play / Stop",
                shortcut = "Space",
                onSelect = { controller.togglePlayPause() }
            ),
            ResolveMenuAction("Play Reverse", shortcut = "J", onSelect = { controller.shuttleReverseJ() }),
            ResolveMenuAction("Stop", shortcut = "K", onSelect = { controller.shuttleStopK() }),
            ResolveMenuAction("Play Forward", shortcut = "L", isDividerAfter = true, onSelect = { controller.shuttleForwardL() }),
            ResolveMenuAction(
                label = "Fast Review",
                isChecked = state.cutFastReviewActive,
                onSelect = {
                    controller.updateUi {
                        val next = !it.cutFastReviewActive
                        it.copy(
                            cutFastReviewActive = next,
                            statusBannerMessage = if (next) "Cut Fast Review Active (Variable Speed)" else "Fast Review Off"
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Loop",
                shortcut = "Ctrl+/",
                isChecked = state.loopPlayback,
                isDividerAfter = true,
                onSelect = { controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) } }
            ),
            ResolveMenuAction(
                label = "Timeline Playback Resolution",
                children = TimelinePlaybackResolution.entries.map { res ->
                    ResolveMenuAction(
                        label = res.displayName,
                        isChecked = state.timelinePlaybackResolution == res,
                        onSelect = { controller.setTimelinePlaybackResolution(res) }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Proxy Handling",
                children = ProxyHandlingMode.entries.map { mode ->
                    ResolveMenuAction(
                        label = mode.displayName,
                        isChecked = project.settings.proxyHandlingModeEnum == mode,
                        onSelect = { controller.setProxyHandlingMode(mode) }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Use Optimized Media If Available",
                isChecked = state.useOptimizedMediaIfAvailable,
                onSelect = {
                    controller.updateUi {
                        val next = !it.useOptimizedMediaIfAvailable
                        it.copy(
                            useOptimizedMediaIfAvailable = next,
                            statusBannerMessage = if (next) "Optimized Media Playback Enabled" else "Optimized Media Playback Disabled"
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Delete Optimized Media",
                isDividerAfter = true,
                onSelect = { controller.deleteOptimizedMedia(false) }
            ),
            ResolveMenuAction(
                label = "Render Cache",
                children = listOf("None", "Smart", "User").map { mode ->
                    ResolveMenuAction(
                        label = mode,
                        isChecked = project.settings.renderCacheMode == mode,
                        onSelect = {
                            controller.mutateProject(
                                UndoStackDomain.TIMELINE_EDITORIAL,
                                "Render Cache Mode: $mode"
                            ) { proj ->
                                proj.copy(settings = proj.settings.copy(renderCacheMode = mode))
                            }
                        }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Delete Render Cache",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("All", onSelect = { controller.deleteRenderCache("All") }),
                    ResolveMenuAction("Unused", onSelect = { controller.deleteRenderCache("Unused") }),
                    ResolveMenuAction("Selected Clips", onSelect = { controller.deleteRenderCache("Selected") })
                )
            ),
            ResolveMenuAction("Step One Frame Forward", shortcut = "Right", onSelect = { controller.stepFrames(1L) }),
            ResolveMenuAction("Step One Frame Reverse", shortcut = "Left", onSelect = { controller.stepFrames(-1L) }),
            ResolveMenuAction("Step One Second Forward", shortcut = "Shift+Right", onSelect = {
                ResolveEditorialActions.stepOneSecond(state, controller, forward = true)
            }),
            ResolveMenuAction("Step One Second Reverse", shortcut = "Shift+Left", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.stepOneSecond(state, controller, forward = false)
            }),
            ResolveMenuAction(
                label = "Go To",
                children = listOf(
                    ResolveMenuAction("Go To Timecode...", shortcut = "=", isDividerAfter = true, onSelect = {
                        controller.updateUi { it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "") }
                    }),
                    ResolveMenuAction("Next Clip", shortcut = "'", onSelect = {
                        ResolveEditorialActions.jumpToClipBoundary(state, controller, next = true)
                    }),
                    ResolveMenuAction("Previous Clip", shortcut = ";", onSelect = {
                        ResolveEditorialActions.jumpToClipBoundary(state, controller, next = false)
                    }),
                    ResolveMenuAction("Next Edit", shortcut = "Down", onSelect = { controller.jumpNextEditPoint() }),
                    ResolveMenuAction("Previous Edit", shortcut = "Up", isDividerAfter = true, onSelect = { controller.jumpPrevEditPoint() }),
                    ResolveMenuAction("Timeline Start", shortcut = "Home", onSelect = { controller.seekTimelineFrame(0L) }),
                    ResolveMenuAction("Timeline End", shortcut = "End", isDividerAfter = true, onSelect = {
                        controller.seekTimelineFrame(activeTimeline?.durationFrames ?: 0L)
                    }),
                    ResolveMenuAction("In", shortcut = "Shift+I", onSelect = {
                        ResolveEditorialActions.jumpToMarkIn(state, controller)
                    }),
                    ResolveMenuAction("Out", shortcut = "Shift+O", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.jumpToMarkOut(state, controller)
                    }),
                    ResolveMenuAction("Next Marker", shortcut = "Shift+Down", onSelect = {
                        ResolveEditorialActions.jumpToMarker(state, controller, next = true)
                    }),
                    ResolveMenuAction("Previous Marker", shortcut = "Shift+Up", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.jumpToMarker(state, controller, next = false)
                    }),
                    ResolveMenuAction("Next Keyframe", shortcut = "]", onSelect = {
                        ResolveEditorialActions.jumpToKeyframe(state, controller, next = true)
                    }),
                    ResolveMenuAction("Previous Keyframe", shortcut = "[", onSelect = {
                        ResolveEditorialActions.jumpToKeyframe(state, controller, next = false)
                    })
                )
            )
        ),

        // 10. VFX / VFXノード合成メニュー
        "VFX" to listOf(
            ResolveMenuAction("Select Tool...", shortcut = "Shift+Space", isDividerAfter = true, onSelect = {
                if (state.currentPage != ResolvePage.FUSION) {
                    controller.switchPage(ResolvePage.FUSION)
                }
                controller.updateUi { it.copy(showFusionToolSelectPopup = true) }
            }),
            ResolveMenuAction(
                label = "Insert Tool",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("Blur", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.BLUR) }),
                    ResolveMenuAction("Transform", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.TRANSFORM) }),
                    ResolveMenuAction("Merge", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.MERGE) }),
                    ResolveMenuAction("Text+", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.TEXT_PLUS) }),
                    ResolveMenuAction("ColorCorrector", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.COLOR_CORRECTOR) }),
                    ResolveMenuAction("DeltaKeyer", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.DELTA_KEYER) }),
                    ResolveMenuAction("Polygon", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.POLYGON_MASK) }),
                    ResolveMenuAction("Tracker", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.TRACKER) }),
                    ResolveMenuAction("Renderer3D", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.RENDERER_3D) }),
                    ResolveMenuAction("pEmitter", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.P_EMITTER) }),
                    ResolveMenuAction("OpenPBR (v21)", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.OPEN_PBR) }),
                    ResolveMenuAction("Saver", onSelect = { appendFusionNodeToActiveClip(state, controller, FusionNodeType.SAVER) })
                )
            ),
            ResolveMenuAction(
                label = "Arrange Tools",
                children = listOf(
                    ResolveMenuAction("To Grid", onSelect = {
                        ResolveEditorialActions.arrangeFusionToolsToGrid(state, controller)
                    }),
                    ResolveMenuAction("To Connected", onSelect = {
                        ResolveEditorialActions.arrangeFusionToolsToConnected(state, controller)
                    })
                )
            ),
            ResolveMenuAction(
                label = "Show Grid",
                isChecked = state.fusionShowGrid,
                onSelect = {
                    controller.updateUi {
                        val next = !it.fusionShowGrid
                        it.copy(
                            fusionShowGrid = next,
                            statusBannerMessage = if (next) "Node Flow Grid Shown" else "Node Flow Grid Hidden"
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Pass Through",
                shortcut = "Ctrl+P",
                isChecked = activeFusionNode != null && !activeFusionNode.enabled,
                isDividerAfter = true,
                onSelect = { ResolveEditorialActions.toggleFusionNodePassThrough(state, controller) }
            ),
            ResolveMenuAction("Render All Savers", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.renderAllFusionSavers(state, controller)
            }),
            ResolveMenuAction("Reset Default Composition", onSelect = {
                val clipId = FusionFlowEngine.resolveActiveFusionClip(activeTimeline, state.selectedTimelineClipIds)?.id
                if (clipId != null) {
                    controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING, "Reset Default VFX Composition") { proj ->
                        val resH = proj.settings.timelineResolutionHeight.coerceAtLeast(1)
                        val resW = proj.settings.timelineResolutionWidth.coerceAtLeast(1)
                        proj.copy(
                            timelines = proj.timelines.map { tl ->
                                tl.copy(
                                    clips = tl.clips.map { c ->
                                        if (c.id != clipId) c
                                        else {
                                            val resetComp = when {
                                                c.generatorType.equals("VFX Composition", ignoreCase = true) || c.generatorType.equals("Fusion Composition", ignoreCase = true) ->
                                                    FusionComposition.emptyGeneratorComposition()
                                                c.generatorType.equals("Text+", ignoreCase = true) ->
                                                    FusionFlowEngine.syncClipPropsToFusionTextPlus(
                                                        c.properties,
                                                        FusionComposition.defaultTextPlus(
                                                            c.properties.textContent.ifEmpty { "Text+" },
                                                            c.properties.fontSize,
                                                            resH
                                                        ),
                                                        resH,
                                                        resW
                                                    )
                                                else -> FusionComposition.defaultPassthrough()
                                            }
                                            c.copy(fusionComposition = resetComp)
                                        }
                                    }
                                )
                            }
                        )
                    }
                }
            })
        ),

        // 11. Color / カラーグレーディングメニュー
        "Color" to listOf(
            ResolveMenuAction("Auto Color", shortcut = "Alt+A", onSelect = {
                controller.autoColorBalanceActiveClip()
            }),
            ResolveMenuAction("Shot Match to Reference Still", isDividerAfter = true, onSelect = {
                controller.shotMatchActiveClipToReference()
            }),
            ResolveMenuAction(
                label = "Nodes",
                children = listOf(
                    ResolveMenuAction("Previous Node", onSelect = {
                        ResolveEditorialActions.selectAdjacentColorNode(state, controller, -1)
                    }),
                    ResolveMenuAction("Next Node", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.selectAdjacentColorNode(state, controller, +1)
                    }),
                    ResolveMenuAction("Add Serial Node", shortcut = "Alt+S", onSelect = {
                        controller.appendColorNodeToActiveClip(ColorNodeType.SERIAL_CORRECTOR)
                    }),
                    ResolveMenuAction("Add Serial Before", shortcut = "Shift+S", onSelect = {
                        controller.prependSerialColorNodeBefore()
                    }),
                    ResolveMenuAction("Add Serial Node + CPW", shortcut = "Alt+C", onSelect = {
                        controller.appendSerialColorNodeWithWindow(PowerWindowShape.CIRCLE)
                    }),
                    ResolveMenuAction("Add Serial Node + LPW", shortcut = "Alt+Q", onSelect = {
                        controller.appendSerialColorNodeWithWindow(PowerWindowShape.LINEAR)
                    }),
                    ResolveMenuAction("Add Serial Node + PPW", onSelect = {
                        controller.appendSerialColorNodeWithWindow(PowerWindowShape.POLYGON)
                    }),
                    ResolveMenuAction("Add Serial Node + PCW", shortcut = "Alt+G", isDividerAfter = true, onSelect = {
                        controller.appendSerialColorNodeWithWindow(PowerWindowShape.GRADIENT)
                    }),
                    ResolveMenuAction("Add Parallel Node", shortcut = "Alt+P", onSelect = {
                        controller.appendColorNodeToActiveClip(ColorNodeType.PARALLEL_MIXER)
                    }),
                    ResolveMenuAction("Add Layer Node", shortcut = "Alt+L", onSelect = {
                        controller.appendColorNodeToActiveClip(ColorNodeType.LAYER_MIXER)
                    }),
                    ResolveMenuAction("Add Outside Node", shortcut = "Alt+O", onSelect = {
                        controller.appendColorNodeToActiveClip(ColorNodeType.OUTSIDE_NODE)
                    }),
                    ResolveMenuAction("Add Splitter Combiner", shortcut = "Alt+Y", isDividerAfter = true, onSelect = {
                        controller.appendColorNodeToActiveClip(ColorNodeType.SPLITTER_COMBINER)
                    }),
                    ResolveMenuAction("Extract Current Node", shortcut = "E", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.extractCurrentColorNode(state, controller)
                    }),
                    ResolveMenuAction("Toggle Node Enable", shortcut = "Ctrl+D", onSelect = {
                        controller.toggleSelectedColorNodeEnabled()
                    }),
                    ResolveMenuAction("Disable All Nodes", shortcut = "Alt+D", onSelect = {
                        controller.disableAllColorNodesInCurrentStack()
                    })
                )
            ),
            ResolveMenuAction(
                label = "Node Stack Level",
                isDividerAfter = true,
                children = listOf(
                    ColorNodeStackLevel.GROUP_PRE_CLIP,
                    ColorNodeStackLevel.CLIP,
                    ColorNodeStackLevel.GROUP_POST_CLIP,
                    ColorNodeStackLevel.TIMELINE
                ).map { level ->
                    ResolveMenuAction(
                        label = level.label,
                        isChecked = state.colorNodeStackLevel == level,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorNodeStackLevel = level,
                                    statusBannerMessage = "Node Stack Level: ${level.label}"
                                )
                            }
                        }
                    )
                }
            ),
            ResolveMenuAction("Grab Still", shortcut = "Ctrl+Alt+G", onSelect = {
                controller.grabColorStillFromActiveViewer()
            }),
            ResolveMenuAction(
                label = "Play Still / Reference Wipe",
                shortcut = "Ctrl+W",
                isChecked = state.colorReferenceWipeActive || state.colorSplitScreenWipe,
                onSelect = {
                    controller.updateUi {
                        val next = !(it.colorReferenceWipeActive || it.colorSplitScreenWipe)
                        it.copy(
                            colorReferenceWipeActive = next,
                            colorSplitScreenWipe = next,
                            colorSplitScreenMode = if (next) SplitScreenCompareMode.OFF else it.colorSplitScreenMode
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Invert Wipe",
                shortcut = "Alt+W",
                isChecked = state.colorReferenceWipeInvert,
                isDividerAfter = true,
                onSelect = {
                    controller.updateUi {
                        it.copy(colorReferenceWipeInvert = !it.colorReferenceWipeInvert)
                    }
                }
            ),
            ResolveMenuAction("Previous Clip", shortcut = ";", onSelect = {
                ResolveEditorialActions.jumpToClipBoundary(state, controller, next = false)
            }),
            ResolveMenuAction("Next Clip", shortcut = "'", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.jumpToClipBoundary(state, controller, next = true)
            }),
            ResolveMenuAction(
                label = "Ripple Node Changes",
                isChecked = state.colorRippleNodeChanges,
                onSelect = {
                    controller.updateUi {
                        val next = !it.colorRippleNodeChanges
                        it.copy(
                            colorPhotoUi = it.colorPhotoUi.copy(rippleNodeChanges = next),
                            statusBannerMessage = if (next) "Ripple Node Changes: ON" else "Ripple Node Changes: OFF"
                        )
                    }
                }
            ),
            ResolveMenuAction("Ripple Node Changes to Selected Clips", onSelect = {
                ResolveEditorialActions.rippleNodeGradeToSelectedClips(state, controller)
            }),
            ResolveMenuAction(
                label = "Apply Grade From",
                children = listOf(
                    ResolveMenuAction("One Clip Prior", shortcut = "=", onSelect = {
                        controller.applyGradeFromClipsPrior(1)
                    }),
                    ResolveMenuAction("Two Clips Prior", shortcut = "-", onSelect = {
                        controller.applyGradeFromClipsPrior(2)
                    })
                )
            ),
            ResolveMenuAction(
                label = "Memories",
                children = memorySlots.mapIndexed { idx, slot ->
                    ResolveMenuAction(
                        label = "Load Memory $slot",
                        shortcut = "Alt+${idx + 1}",
                        enabled = project.colorMemories.containsKey(slot),
                        isDividerAfter = idx == memorySlots.lastIndex,
                        onSelect = { controller.loadColorMemory(slot) }
                    )
                } + memorySlots.mapIndexed { idx, slot ->
                    ResolveMenuAction(
                        label = "Save Memory $slot",
                        shortcut = "Ctrl+${idx + 1}",
                        isChecked = project.colorMemories.containsKey(slot),
                        onSelect = { controller.saveColorMemory(slot) }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Versions",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("Add Version", shortcut = "Ctrl+Y", isDividerAfter = true, onSelect = {
                        controller.addColorGradeVersion()
                    }),
                    ResolveMenuAction("Previous Version", shortcut = "Ctrl+B", onSelect = {
                        controller.switchColorGradeVersion(-1)
                    }),
                    ResolveMenuAction("Next Version", shortcut = "Ctrl+N", onSelect = {
                        controller.switchColorGradeVersion(+1)
                    })
                )
            ),
            ResolveMenuAction(
                label = "Printer Light Hotkeys",
                isChecked = state.colorPrinterLightsHotkeysEnabled,
                onSelect = {
                    controller.updateUi {
                        it.copy(colorPrinterLightsHotkeysEnabled = !it.colorPrinterLightsHotkeysEnabled)
                    }
                }
            ),
            ResolveMenuAction(
                label = "Printer Lights Step",
                isDividerAfter = true,
                children = listOf(
                    Triple("Full", 1.0f, state.colorPrinterLightStepScale > 0.75f),
                    Triple("Half", 0.5f, state.colorPrinterLightStepScale in 0.36f..0.75f),
                    Triple("Quarter", 0.25f, state.colorPrinterLightStepScale <= 0.35f)
                ).map { (stepLabel, scaleVal, checked) ->
                    ResolveMenuAction(
                        label = stepLabel,
                        isChecked = checked,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    colorPrinterLightStepScale = scaleVal,
                                    statusBannerMessage = "Printer Lights Step: $stepLabel ($scaleVal)"
                                )
                            }
                        }
                    )
                }
            ),
            ResolveMenuAction("Generate 33 Point 3D LUT (.cube)", onSelect = {
                controller.exportActiveClipCubeLut(33)
            }),
            ResolveMenuAction("Generate 65 Point 3D LUT (.cube)", isDividerAfter = true, onSelect = {
                controller.exportActiveClipCubeLut(65)
            }),
            ResolveMenuAction(
                label = "Reset",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("Selected Node", onSelect = {
                        ResolveEditorialActions.resetSelectedColorNode(state, controller)
                    }),
                    ResolveMenuAction("Keep Nodes", onSelect = {
                        ResolveEditorialActions.resetColorNodesKeepStructure(state, controller)
                    }),
                    ResolveMenuAction("All Grades and Nodes", shortcut = "Ctrl+Home", onSelect = {
                        ResolveEditorialActions.resetAllGradesAndNodes(state, controller)
                    })
                )
            ),
            ResolveMenuAction(
                label = "Lightbox View",
                isChecked = state.colorShowLightbox,
                onSelect = {
                    controller.switchPage(ResolvePage.COLOR)
                    controller.updateUi { it.copy(colorShowLightbox = !it.colorShowLightbox) }
                }
            )
        ),

        // 12. Audio / オーディオ・バスメニュー
        "Audio" to listOf(
            ResolveMenuAction(
                label = "Automation",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction(
                        label = "Enable Automation",
                        shortcut = "Ctrl+Alt+A",
                        isChecked = state.fairlightAutomationEnabled,
                        isDividerAfter = true,
                        onSelect = {
                            controller.updateUi {
                                val next = !it.fairlightAutomationEnabled
                                it.copy(
                                    fairlightAutomationEnabled = next,
                                    fairlightAutomationMode = if (next && it.fairlightAutomationMode == "Off") "Read" else it.fairlightAutomationMode
                                )
                            }
                        }
                    )
                ) + listOf("Off", "Read", "Touch", "Latch", "Trim").map { mode ->
                    ResolveMenuAction(
                        label = mode,
                        isChecked = state.fairlightAutomationMode == mode,
                        onSelect = {
                            controller.updateUi {
                                it.copy(
                                    fairlightAutomationMode = mode,
                                    fairlightAutomationEnabled = mode != "Off"
                                )
                            }
                        }
                    )
                }
            ),
            ResolveMenuAction("Patch Input/Output...", onSelect = onOpenPatchIo),
            ResolveMenuAction("Normalize Audio Levels...", onSelect = {
                onOpenNormalizeAudio()
                controller.updateUi { it.copy(showNormalizeAudioModalGlobal = true) }
            }),
            ResolveMenuAction("Ripple Delete Silence...", onSelect = {
                controller.updateUi { it.copy(showRippleDeleteSilenceModal = true) }
            }),
            ResolveMenuAction("Bounce Mix to Track...", shortcut = "Ctrl+Alt+B", onSelect = {
                controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(showBounceMixModal = true)) }
            }),
            ResolveMenuAction("Export Audio Files...", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(showExportAudioFilesModal = true)) }
            }),
            ResolveMenuAction("Bus Format...", onSelect = onOpenBusFormat),
            ResolveMenuAction("Bus Assign...", onSelect = onOpenBusAssign),
            ResolveMenuAction("Link Group...", onSelect = onOpenLinkGroup),
            ResolveMenuAction("VCA Groups...", isDividerAfter = true, onSelect = onOpenVcaGroups),
            ResolveMenuAction(
                label = "Immersive Audio",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction(
                        label = "Binaural Render Toggle",
                        isChecked = project.fairlightStrips.any { it.binauralMonitoring },
                        onSelect = {
                            controller.mutateProject(
                                UndoStackDomain.TIMELINE_EDITORIAL,
                                "Toggled Binaural Monitoring"
                            ) { proj ->
                                val nextBin = !proj.fairlightStrips.any { it.binauralMonitoring }
                                proj.copy(
                                    fairlightStrips = proj.fairlightStrips.map { it.copy(binauralMonitoring = nextBin) }
                                )
                            }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Mono Folddown",
                        shortcut = "Alt+Shift+M",
                        isChecked = state.fairlightMonoFolddown,
                        onSelect = {
                            controller.updateUi { it.copy(fairlightMonoFolddown = !it.fairlightMonoFolddown) }
                        }
                    )
                )
            ),
            ResolveMenuAction("Reset All Meters", onSelect = {
                FairlightDspEngine.resetRealtimeLoudness()
                controller.updateUi {
                    it.copy(
                        loudnessReading = LoudnessMeterReading(standard = project.settings.loudnessScaleName),
                        liveAudioLeftDb = -60f,
                        liveAudioRightDb = -60f,
                        liveTrackPeaksDb = emptyMap(),
                        liveGainReductionDb = emptyMap(),
                        statusBannerMessage = "Reset All Audio Loudness & Peak Meters"
                    )
                }
            })
        ),

        // 13. Workspace / ワークスペース・パネルメニュー
        "Workspace" to listOf(
            ResolveMenuAction(
                label = "Switch to Page",
                children = ResolvePage.entries.map { page ->
                    val pageShortcut = when (page) {
                        ResolvePage.MEDIA -> "Shift+2"
                        ResolvePage.PHOTO -> "Shift+0"
                        ResolvePage.CUT -> "Shift+3"
                        ResolvePage.EDIT -> "Shift+4"
                        ResolvePage.FUSION -> "Shift+5"
                        ResolvePage.COLOR -> "Shift+6"
                        ResolvePage.FAIRLIGHT -> "Shift+7"
                        ResolvePage.DELIVER -> "Shift+8"
                    }
                    ResolveMenuAction(
                        label = page.displayName,
                        shortcut = pageShortcut,
                        isChecked = state.currentPage == page,
                        onSelect = {
                            if (state.colorShowLightbox && page != ResolvePage.COLOR) {
                                controller.updateUi { it.copy(colorShowLightbox = false) }
                            }
                            controller.switchPage(page)
                        }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Show Page",
                children = ResolvePage.entries.map { page ->
                    ResolveMenuAction(
                        label = page.displayName,
                        isChecked = page in state.visiblePages,
                        onSelect = { togglePageVisibility(state, controller, page) }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Show Page Navigation",
                isChecked = state.showPageNavigation,
                onSelect = { controller.updateUi { it.copy(showPageNavigation = !it.showPageNavigation) } }
            ),
            ResolveMenuAction(
                label = "Show Panel in Workspace",
                children = contextualWorkspacePanelItems
            ),
            ResolveMenuAction("Active Panel Selection", shortcut = "Tab", isDividerAfter = true, onSelect = {
                controller.toggleEditViewerFocus()
            }),
            ResolveMenuAction(
                label = "Viewer Mode",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction(
                        label = "Full Page Viewer",
                        shortcut = "Shift+F",
                        isChecked = state.viewerFullPageMode,
                        onSelect = { ResolveEditorialActions.toggleFullPageViewer(state, controller) }
                    ),
                    ResolveMenuAction(
                        label = "Enhanced Viewer",
                        shortcut = "Alt+F",
                        isChecked = state.viewerEnhancedMode,
                        onSelect = { ResolveEditorialActions.toggleEnhancedViewer(state, controller) }
                    ),
                    ResolveMenuAction(
                        label = "Cinema Viewer",
                        shortcut = "Ctrl+F",
                        isChecked = state.viewerCinemaMode,
                        onSelect = {
                            controller.updateUi {
                                val next = !it.viewerCinemaMode
                                it.copy(
                                    viewerCinemaMode = next,
                                    viewerFullPageMode = if (next) false else it.viewerFullPageMode
                                )
                            }
                        }
                    )
                )
            ),
            ResolveMenuAction(
                label = "Data Burn-In...",
                isChecked = state.showDataBurnInWindow,
                onSelect = { controller.updateUi { it.copy(showDataBurnInWindow = !it.showDataBurnInWindow) } }
            ),
            ResolveMenuAction(
                label = "Scene Cut Detection...",
                isChecked = state.showSceneCutDetectorModal,
                onSelect = {
                    val targetMediaId = primarySelectedClip?.mediaPoolItemId
                        ?: state.selectedMediaPoolItemIds.firstOrNull()
                        ?: activeTimeline?.clips?.firstOrNull { it.trackType == TrackType.VIDEO && it.mediaPoolItemId != null }?.mediaPoolItemId
                        ?: state.sourceViewerMediaId
                        ?: project.mediaPool.firstOrNull { it.type == MediaItemType.VIDEO || it.type == MediaItemType.VIDEO_ONLY }?.id
                    controller.updateUi {
                        it.copy(
                            sceneCutTargetMediaId = targetMediaId,
                            showSceneCutDetectorModal = true
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Timecode Window",
                isChecked = state.showFloatingTimecodeWindow,
                onSelect = { controller.updateUi { it.copy(showFloatingTimecodeWindow = !it.showFloatingTimecodeWindow) } }
            ),
            ResolveMenuAction(
                label = "Video Scopes",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction(
                        label = "On / Off",
                        shortcut = "Ctrl+Shift+W",
                        isChecked = state.showFloatingScopesWindow,
                        isDividerAfter = true,
                        onSelect = {
                            controller.updateUi { it.copy(showFloatingScopesWindow = !it.showFloatingScopesWindow) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "1-Up",
                        isChecked = state.colorScopesLayoutCount == 1,
                        onSelect = {
                            controller.updateUi { it.copy(colorScopesLayoutCount = 1, showFloatingScopesWindow = true) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "2-Up",
                        isChecked = state.colorScopesLayoutCount == 2,
                        onSelect = {
                            controller.updateUi { it.copy(colorScopesLayoutCount = 2, showFloatingScopesWindow = true) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "4-Up",
                        isChecked = state.colorScopesLayoutCount == 4,
                        onSelect = {
                            controller.updateUi { it.copy(colorScopesLayoutCount = 4, showFloatingScopesWindow = true) }
                        }
                    )
                )
            ),
            ResolveMenuAction(
                label = "Console",
                isChecked = state.showScriptingConsoleWindow,
                onSelect = {
                    controller.updateUi { it.copy(showScriptingConsoleWindow = !it.showScriptingConsoleWindow) }
                }
            ),
            ResolveMenuAction(
                label = "Scripts",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("AI Rough Cut (Silence + Fillers)", onSelect = {
                        controller.executeAiCopilotPrompt("AI Rough Cut (Silence + Fillers)")
                    }),
                    ResolveMenuAction("AI Auto Subtitles (JP/EN)", onSelect = {
                        controller.executeAiCopilotPrompt("AI Auto Subtitles (JP/EN)")
                    }),
                    ResolveMenuAction("AI 9:16 Vertical Short Cutdown", onSelect = {
                        controller.executeAiCopilotPrompt("AI 9:16 Vertical Short Cutdown")
                    }),
                    ResolveMenuAction("AI YouTube -14 LUFS Finish", isDividerAfter = true, onSelect = {
                        controller.executeAiCopilotPrompt("AI YouTube -14 LUFS Finish")
                    }),
                    ResolveMenuAction("Open Console...", onSelect = {
                        controller.updateUi { it.copy(showScriptingConsoleWindow = true) }
                    })
                )
            ),
            ResolveMenuAction(
                label = "Motion Graphics Workshop...",
                onSelect = {
                    controller.updateUi { it.copy(showMotionGraphicsWorkshopModal = true) }
                }
            ),
            ResolveMenuAction(
                label = "Template & Package Manager...",
                isDividerAfter = true,
                onSelect = {
                    controller.updateUi { it.copy(showPackageManagerModal = true) }
                }
            ),
            ResolveMenuAction("Reset UI Layout", onSelect = {
                controller.resetWorkspaceLayout()
                controller.updateUi {
                    it.copy(
                        showPageNavigation = true,
                        pageNavIconsAndLabels = true,
                        visiblePages = ResolvePage.entries.toSet(),
                        viewerCinemaMode = false,
                        viewerFullPageMode = false,
                        viewerEnhancedMode = false,
                        mediaShowStorage = true,
                        mediaShowCloneTool = false,
                        mediaShowAudioMeters = true,
                        mediaShowMetadata = true,
                        mediaShowInspector = false,
                        photoLeftDrawer = "Media Pool",
                        photoShowMetadata = false,
                        photoShowInspector = true,
                        editShowMediaPool = true,
                        editShowEffects = true,
                        editShowInspector = true,
                        colorShowGallery = true,
                        colorShowLightbox = false,
                        statusBannerMessage = "Workspace layout reset to BookCut Studio defaults"
                    )
                }
            })
        ),

        // 14. Help / ヘルプ＆システム診断メニュー
        "Help" to listOf(
            ResolveMenuAction("BookCut Studio User Guide", onSelect = onOpenReferenceManual),
            ResolveMenuAction("Keyboard Shortcuts Reference", isDividerAfter = true, onSelect = onOpenKeyboardReference),
            ResolveMenuAction("Welcome Tour", onSelect = onOpenWelcomeTutorial),
            ResolveMenuAction("System & GPU/Codec Diagnostics", onSelect = onOpenSystemDiagnostics)
        )
    )
}
