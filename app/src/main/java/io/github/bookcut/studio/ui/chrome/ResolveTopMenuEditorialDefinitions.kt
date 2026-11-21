/**
 * Hierarchical menu definitions for Menus 1–7 (`BookCut Studio`, `File`, `Edit`, `Trim`, `Timeline`, `Clip`, `Mark`)
 * and primary [buildMacOsMenuDefinitions] entry point.
 *
 * Wires application preferences, project/timeline I/O (`.drp`, `.fcpxml`, `.edl`, `.otio`), multi-domain Undo/Redo
 * history stacks, NLE trim/slip/slide commands, AI timeline operations, multicam/speed/retime controls, and
 * marker/flag/clip-color submenus, delegating Menus 8–14 to [buildMacOsWorkspaceAndPageMenuDefinitions].
 *
 * 【日本語】
 * トップメニュー前半（1〜7：`BookCut Studio`、`File`、`Edit`、`Trim`、`Timeline`、`Clip`、`Mark`）の階層定義と
 * [buildMacOsMenuDefinitions] エントリポイント。
 * 環境設定、プロジェクト・タイムライン入出力、Undo/Redo履歴、トリム・リップル編集、AIタイムライン機能、
 * マルチカム・リタイム操作、マーカー・フラグ・クリップ色設定を構築し、後半（8〜14）を [buildMacOsWorkspaceAndPageMenuDefinitions] と結合します。
 */
package io.github.bookcut.studio.ui.chrome

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.ui.ResolveStandardClipColors
import io.github.bookcut.studio.core.ui.ResolveStandardFlagColors
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Builds the complete 14-menu BookCut Studio desktop / Google Book OS menu hierarchy with 100% functional wiring.
 * Constructs Menus 1–7 (`BookCut Studio`, `File`, `Edit`, `Trim`, `Timeline`, `Clip`, `Mark`) and appends
 * Menus 8–14 via [buildMacOsWorkspaceAndPageMenuDefinitions].
 *
 * 【日本語】
 * BookCut Studio の全14デスクトップメニュー階層を構築するメイン関数。
 * メニュー1〜7（`BookCut Studio`、`File`、`Edit`、`Trim`、`Timeline`、`Clip`、`Mark`）を生成し、
 * [buildMacOsWorkspaceAndPageMenuDefinitions] で構築されるメニュー8〜14と連結して返します。
 */
fun buildMacOsMenuDefinitions(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onOpenAbout: () -> Unit,
    onOpenSaveAs: () -> Unit,
    onOpenMediaManagement: () -> Unit,
    onOpenChangeSpeed: () -> Unit,
    onOpenBusFormat: () -> Unit,
    onOpenReferenceManual: () -> Unit,
    onOpenWelcomeTutorial: () -> Unit,
    onOpenSystemDiagnostics: () -> Unit,
    onQuitApp: () -> Unit,
    onOpenNewFolder: () -> Unit = {
        controller.updateUi { it.copy(showProjectManager = true) }
    },
    onOpenCreateSubclip: () -> Unit = {
        ResolveEditorialActions.createSubclipFromSourceInOut(state, controller)
    },
    onOpenPatchIo: () -> Unit = {},
    onOpenNormalizeAudio: () -> Unit = {},
    onOpenBusAssign: () -> Unit = {},
    onOpenLinkGroup: () -> Unit = {},
    onOpenVcaGroups: () -> Unit = {},
    onOpenKeyboardReference: () -> Unit = {
        controller.updateUi { it.copy(showKeyboardCustomizationDialog = true) }
    },
    context: Context? = null
): List<Pair<String, List<ResolveMenuAction>>> {
    val project = state.activeProject
    val activeTimeline = project.activeTimeline
    val fastNudge = state.userPreferences.defaultFastNudgeFrames.coerceIn(1, 120).toLong()

    val undoLabel = controller.peekUndoActionLabel()?.takeIf { it.isNotBlank() }
    val redoLabel = controller.peekRedoActionLabel()?.takeIf { it.isNotBlank() }
    val (historyEntries, historyCursor) = controller.getActiveHistory()

    val selectedTlClips = activeTimeline?.clips?.filter { it.id in state.selectedTimelineClipIds }.orEmpty()
    val primarySelectedClip = selectedTlClips.firstOrNull()
        ?: activeTimeline?.let { tl ->
            tl.clips.filter { it.enabled && tl.playheadFrame in it.recordStartFrame until it.recordEndFrame }
                .maxByOrNull { it.trackIndex }
        }
    val primarySelectedMediaItem = project.mediaPool.firstOrNull { it.id in state.selectedMediaPoolItemIds }
        ?: primarySelectedClip?.mediaPoolItemId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }

    val targetProxyOrOptMediaIds: Set<String> = buildSet {
        selectedTlClips.mapNotNullTo(this) { it.mediaPoolItemId }
        addAll(state.selectedMediaPoolItemIds)
        if (isEmpty()) {
            primarySelectedClip?.mediaPoolItemId?.let { add(it) }
            state.sourceViewerMediaId?.let { add(it) }
        }
    }

    val historySubmenu = buildList {
        val recentTopFirst = historyEntries.takeLast(16).reversed()
        if (recentTopFirst.isEmpty()) {
            add(
                ResolveMenuAction(
                    label = "Initial State",
                    isChecked = true,
                    isDividerAfter = true,
                    onSelect = { controller.jumpToHistoryIndex(-1) }
                )
            )
        } else {
            recentTopFirst.forEach { entry ->
                add(
                    ResolveMenuAction(
                        label = entry.actionLabel,
                        isChecked = entry.index == historyCursor,
                        onSelect = { controller.jumpToHistoryIndex(entry.index) }
                    )
                )
            }
            add(
                ResolveMenuAction(
                    label = "Initial State",
                    isChecked = historyCursor < 0,
                    isDividerAfter = true,
                    onSelect = { controller.jumpToHistoryIndex(-1) }
                )
            )
        }
        add(
            ResolveMenuAction(
                label = "Open History Window...",
                isChecked = state.showHistoryWindow,
                onSelect = { controller.updateUi { it.copy(showHistoryWindow = true) } }
            )
        )
    }

    val activeClipColor = primarySelectedClip?.clipColor ?: primarySelectedMediaItem?.clipColor.orEmpty()

    val clipColorSubmenu = ResolveStandardClipColors.mapIndexed { idx, (colorName, swatch) ->
        ResolveMenuAction(
            label = colorName,
            isChecked = activeClipColor.equals(colorName, ignoreCase = true),
            isDividerAfter = idx == ResolveStandardClipColors.lastIndex,
            swatchColor = swatch,
            onSelect = { setSelectedClipColor(state, controller, colorName) }
        )
    } + ResolveMenuAction(
        label = "Clear Clip Color",
        isChecked = activeClipColor.isBlank(),
        onSelect = { setSelectedClipColor(state, controller, "") }
    )

    val flagSubmenuColors = ResolveStandardFlagColors.take(7)
    val backupFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    val timelineBackupItems = buildList {
        add(
            ResolveMenuAction(
                label = "Create Timeline Backup",
                isDividerAfter = project.timelineBackups.isNotEmpty(),
                onSelect = { controller.createTimelineBackup() }
            )
        )
        project.timelineBackups.takeLast(10).reversed().forEach { backup ->
            val timeLabel = runCatching { backupFormat.format(Date(backup.createdAtEpochMs)) }.getOrDefault("Snapshot")
            add(
                ResolveMenuAction(
                    label = "Restore: ${backup.timeline.name} ($timeLabel)",
                    onSelect = { controller.restoreTimelineBackup(backup.id) }
                )
            )
        }
    }

    return listOf(
        // 1. BookCut Studio / アプリケーションメニュー
        "BookCut Studio" to listOf(
            ResolveMenuAction("About BookCut Studio", isDividerAfter = true, onSelect = onOpenAbout),
            ResolveMenuAction("Preferences...", shortcut = "Ctrl+,", onSelect = {
                controller.updateUi { it.copy(showPreferencesDialog = true) }
            }),
            ResolveMenuAction("Keyboard Customization...", shortcut = "Ctrl+Alt+K", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(showKeyboardCustomizationDialog = true) }
            }),
            ResolveMenuAction("Extras Download Manager...", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(showExtrasDownloadManagerDialog = true) }
            }),
            ResolveMenuAction("Quit BookCut Studio", shortcut = "Ctrl+Q", onSelect = onQuitApp)
        ),

        // 2. File / ファイルメニュー
        "File" to listOf(
            ResolveMenuAction("New Project", onSelect = {
                controller.updateUi { it.copy(showCreateProjectDialog = true) }
            }),
            ResolveMenuAction("New Folder...", onSelect = onOpenNewFolder),
            ResolveMenuAction("New Timeline...", shortcut = "Ctrl+N", onSelect = {
                controller.updateUi { it.copy(showNewTimelineDialog = true) }
            }),
            ResolveMenuAction("New Bin", shortcut = "Ctrl+Shift+N", onSelect = {
                ResolveEditorialActions.createNewBinInSelectedFolder(state, controller)
            }),
            ResolveMenuAction("New Photo Album...", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(showNewPhotoAlbumDialog = true) }
            }),
            ResolveMenuAction("Save Project", shortcut = "Ctrl+S", onSelect = {
                controller.saveCurrentProject()
            }),
            ResolveMenuAction("Save Project As...", shortcut = "Ctrl+Shift+S", isDividerAfter = true, onSelect = onOpenSaveAs),
            ResolveMenuAction("Project Manager...", shortcut = "Shift+1", onSelect = {
                controller.updateUi { it.copy(showProjectManager = true) }
            }),
            ResolveMenuAction("Project Settings...", shortcut = "Shift+9", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(showProjectSettings = true) }
            }),
            ResolveMenuAction(
                label = "Import",
                children = listOf(
                    ResolveMenuAction("Media...", shortcut = "Ctrl+I", onSelect = {
                        controller.requestImportMediaFromSystem()
                    }),
                    ResolveMenuAction("Timeline... (.fcpxml/.edl/.aaf/.drt)", shortcut = "Ctrl+Shift+I", onSelect = {
                        controller.requestImportInterchange("timeline")
                    }),
                    ResolveMenuAction("XML / AAF / EDL...", onSelect = {
                        controller.requestImportInterchange("xml_aaf_edl")
                    }),
                    ResolveMenuAction("Bin... (.drb)", onSelect = {
                        controller.requestImportInterchange("drb")
                    }),
                    ResolveMenuAction("Subtitle... (.srt/.vtt)", isDividerAfter = true, onSelect = {
                        controller.requestImportInterchange("srt")
                    }),
                    ResolveMenuAction("Template Bundle (.drfx / .ograf / .lottie)...", isDividerAfter = true, onSelect = {
                        controller.requestImportTemplateBundle()
                    }),
                    ResolveMenuAction("Project... (.drp)", onSelect = {
                        controller.requestImportDrpProject()
                    }),
                    ResolveMenuAction("Project Archive... (.dra)", isDividerAfter = true, onSelect = {
                        controller.requestImportInterchange("dra")
                    }),
                    ResolveMenuAction("Metadata to Media Pool... (.csv/.ale)", onSelect = {
                        controller.requestImportInterchange("csv")
                    })
                )
            ),
            ResolveMenuAction(
                label = "Export",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("Project... (.drp)", onSelect = {
                        controller.requestExportDrpProject(project.id)
                    }),
                    ResolveMenuAction("Project Archive... (.dra)", isDividerAfter = true, onSelect = {
                        controller.requestExportProjectArchiveDra(project.id)
                    }),
                    ResolveMenuAction(
                        label = "Timeline...",
                        children = listOf(
                            ResolveMenuAction("Compatible .drt Timeline (.drt)", onSelect = {
                                controller.exportActiveTimelineInterchange("drt")
                            }),
                            ResolveMenuAction("Final Cut Pro XML (.fcpxml)", onSelect = {
                                controller.exportActiveTimelineInterchange("fcpxml")
                            }),
                            ResolveMenuAction("CMX 3600 EDL (.edl)", onSelect = {
                                controller.exportActiveTimelineInterchange("edl")
                            }),
                            ResolveMenuAction("Avid AAF (.aaf)", onSelect = {
                                controller.exportActiveTimelineInterchange("aaf")
                            })
                        )
                    ),
                    ResolveMenuAction("Bin... (.drb)", onSelect = {
                        controller.exportActiveBinDrb()
                    }),
                    ResolveMenuAction("Current Frame as Still", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.grabColorStill(state, controller)
                    }),
                    ResolveMenuAction("Subtitle (.srt)", onSelect = {
                        controller.exportActiveTimelineInterchange("srt")
                    }),
                    ResolveMenuAction("Subtitle (.vtt)", isDividerAfter = true, onSelect = {
                        controller.exportActiveTimelineInterchange("vtt")
                    }),
                    ResolveMenuAction("Metadata from Media Pool (.csv)", onSelect = {
                        controller.exportActiveTimelineInterchange("csv")
                    }),
                    ResolveMenuAction("Metadata from Media Pool (.ale)", isDividerAfter = true, onSelect = {
                        controller.exportActiveTimelineInterchange("ale")
                    }),
                    ResolveMenuAction("Timeline Markers to EDL...", onSelect = {
                        controller.exportActiveTimelineInterchange("MARKERS_EDL")
                    }),
                    ResolveMenuAction("Timeline Markers to CSV...", onSelect = {
                        controller.exportActiveTimelineInterchange("MARKERS_CSV")
                    }),
                    ResolveMenuAction("Edit Index to CSV...", onSelect = {
                        controller.exportActiveTimelineInterchange("EDIT_INDEX_CSV")
                    })
                )
            ),
            ResolveMenuAction("Quick Export...", shortcut = "Ctrl+E", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(showQuickExportDialog = true) }
            }),
            ResolveMenuAction("Media Management...", isDividerAfter = true, onSelect = onOpenMediaManagement),
            ResolveMenuAction("Setup AI Assistants...", onSelect = {
                controller.updateUi { it.copy(showSetupAiAssistantsDialog = true) }
            })
        ),

        // 3. Edit / 編集メニュー
        "Edit" to listOf(
            ResolveMenuAction(
                label = if (undoLabel != null) "Undo $undoLabel" else "Undo",
                shortcut = "Ctrl+Z",
                enabled = controller.canUndo(),
                onSelect = { controller.undo() }
            ),
            ResolveMenuAction(
                label = if (redoLabel != null) "Redo $redoLabel" else "Redo",
                shortcut = "Ctrl+Shift+Z",
                enabled = controller.canRedo(),
                onSelect = { controller.redo() }
            ),
            ResolveMenuAction(
                label = "History",
                isDividerAfter = true,
                children = historySubmenu
            ),
            ResolveMenuAction("Cut", shortcut = "Ctrl+X", onSelect = {
                ResolveEditorialActions.cutSelectedClips(state, controller, ripple = false)
            }),
            ResolveMenuAction("Ripple Cut", shortcut = "Ctrl+Shift+X", onSelect = {
                ResolveEditorialActions.cutSelectedClips(state, controller, ripple = true)
            }),
            ResolveMenuAction("Copy", shortcut = "Ctrl+C", onSelect = {
                ResolveEditorialActions.copySelectedClips(state, controller)
            }),
            ResolveMenuAction(
                label = "Paste",
                shortcut = "Ctrl+V",
                enabled = state.clipboardTimelineClips.isNotEmpty() || state.clipboardPhotoVersion != null,
                onSelect = {
                    ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = false)
                }
            ),
            ResolveMenuAction(
                label = "Paste Insert",
                shortcut = "Ctrl+Shift+V",
                enabled = state.clipboardTimelineClips.isNotEmpty(),
                onSelect = {
                    ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = true)
                }
            ),
            ResolveMenuAction("Paste Attributes...", shortcut = "Alt+V", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(showPasteAttributesDialog = true) }
            }),
            ResolveMenuAction("Delete Selected", shortcut = "Backspace", onSelect = {
                deleteSelectedClips(state, controller, rippleDelete = false)
            }),
            ResolveMenuAction("Ripple Delete", shortcut = "Shift+Backspace", isDividerAfter = true, onSelect = {
                deleteSelectedClips(state, controller, rippleDelete = true)
            }),
            ResolveMenuAction("Select All", shortcut = "Ctrl+A", onSelect = {
                ResolveEditorialActions.selectAllTimelineClips(state, controller)
            }),
            ResolveMenuAction("Deselect All", shortcut = "Ctrl+Shift+A", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.deselectAllTimelineClips(controller)
            }),
            ResolveMenuAction(
                label = "Multicam",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction(
                        label = "Video and Audio",
                        isChecked = state.multicamSwitchMode == MediaDragInsertMode.VIDEO_AND_AUDIO,
                        onSelect = {
                            controller.updateUi { it.copy(multicamSwitchMode = MediaDragInsertMode.VIDEO_AND_AUDIO) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Video Only",
                        isChecked = state.multicamSwitchMode == MediaDragInsertMode.VIDEO_ONLY,
                        onSelect = {
                            controller.updateUi { it.copy(multicamSwitchMode = MediaDragInsertMode.VIDEO_ONLY) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Audio Only",
                        isChecked = state.multicamSwitchMode == MediaDragInsertMode.AUDIO_ONLY,
                        isDividerAfter = true,
                        onSelect = {
                            controller.updateUi { it.copy(multicamSwitchMode = MediaDragInsertMode.AUDIO_ONLY) }
                        }
                    ),
                    ResolveMenuAction(
                        label = "Previous Angle",
                        onSelect = { stepMulticamAngle(state, controller, -1) }
                    ),
                    ResolveMenuAction(
                        label = "Next Angle",
                        isDividerAfter = true,
                        onSelect = { stepMulticamAngle(state, controller, +1) }
                    )
                ) + (1..4).map { angleNum ->
                    ResolveMenuAction(
                        label = "Cut to Angle $angleNum",
                        shortcut = "$angleNum",
                        isDividerAfter = angleNum == 4,
                        onSelect = {
                            ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, angleNum, cutAtPlayhead = true)
                        }
                    )
                } + (1..4).map { angleNum ->
                    ResolveMenuAction(
                        label = "Switch to Angle $angleNum",
                        shortcut = "Alt+$angleNum",
                        onSelect = {
                            ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, angleNum, cutAtPlayhead = false)
                        }
                    )
                }
            ),
            ResolveMenuAction("Delete Gaps", onSelect = {
                deleteTimelineGaps(controller)
            })
        ),

        // 4. Trim / トリムメニュー
        "Trim" to listOf(
            ResolveMenuAction(
                label = "Selection Mode",
                shortcut = "A",
                isChecked = state.editToolMode == EditToolMode.SELECTION,
                onSelect = {
                    controller.updateUi {
                        it.copy(
                            editToolMode = EditToolMode.SELECTION,
                            fairlightActiveTool = if (it.currentPage == ResolvePage.FAIRLIGHT) "Pointer" else it.fairlightActiveTool
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Trim Edit Mode",
                shortcut = "T",
                isChecked = state.editToolMode == EditToolMode.TRIM,
                onSelect = { controller.updateUi { it.copy(editToolMode = EditToolMode.TRIM) } }
            ),
            ResolveMenuAction(
                label = "Dynamic Trim Mode",
                shortcut = "W",
                isChecked = state.editToolMode == EditToolMode.DYNAMIC_TRIM,
                onSelect = { controller.updateUi { it.copy(editToolMode = EditToolMode.DYNAMIC_TRIM) } }
            ),
            ResolveMenuAction(
                label = "Blade Edit Mode",
                shortcut = "B",
                isChecked = state.editToolMode == EditToolMode.BLADE,
                isDividerAfter = true,
                onSelect = {
                    controller.updateUi {
                        it.copy(
                            editToolMode = EditToolMode.BLADE,
                            fairlightActiveTool = if (it.currentPage == ResolvePage.FAIRLIGHT) "Blade" else it.fairlightActiveTool
                        )
                    }
                }
            ),
            ResolveMenuAction("Select Nearest Edit Point", shortcut = "V", onSelect = {
                ResolveEditorialActions.selectNearestEditPoint(state, controller)
            }),
            ResolveMenuAction("Toggle Roll / Ripple", shortcut = "U", onSelect = {
                ResolveEditorialActions.toggleRollRippleMode(state, controller)
            }),
            ResolveMenuAction("Extend Edit", shortcut = "E", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.extendEditToPlayhead(state, controller)
            }),
            ResolveMenuAction(
                label = "Nudge",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("One Frame Left", shortcut = ",", onSelect = {
                        ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, -1L)
                    }),
                    ResolveMenuAction("One Frame Right", shortcut = ".", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, 1L)
                    }),
                    ResolveMenuAction("Multiframe Left", shortcut = "Shift+,", onSelect = {
                        ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, -fastNudge)
                    }),
                    ResolveMenuAction("Multiframe Right", shortcut = "Shift+.", onSelect = {
                        ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, fastNudge)
                    })
                )
            ),
            ResolveMenuAction("Trim Start to Playhead", shortcut = "Shift+[", onSelect = {
                ResolveEditorialActions.trimStartToPlayhead(state, controller)
            }),
            ResolveMenuAction("Trim End to Playhead", shortcut = "Shift+]", onSelect = {
                ResolveEditorialActions.trimEndToPlayhead(state, controller)
            }),
            ResolveMenuAction("Ripple Start to Playhead", shortcut = "Ctrl+Shift+[", onSelect = {
                ResolveEditorialActions.rippleTrimStartToPlayhead(state, controller)
            }),
            ResolveMenuAction("Ripple End to Playhead", shortcut = "Ctrl+Shift+]", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.rippleTrimEndToPlayhead(state, controller)
            }),
            ResolveMenuAction("Fade In to Playhead", shortcut = "Ctrl+Alt+D", onSelect = {
                ResolveEditorialActions.fadeInToPlayhead(state, controller)
            }),
            ResolveMenuAction("Fade Out to Playhead", shortcut = "Ctrl+Alt+G", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.fadeOutToPlayhead(state, controller)
            }),
            ResolveMenuAction(
                label = "Snapping",
                shortcut = "N",
                isChecked = state.editSnappingEnabled,
                onSelect = { controller.updateUi { it.copy(editSnappingEnabled = !it.editSnappingEnabled) } }
            )
        ),

        // 5. Timeline / タイムラインメニュー
        "Timeline" to listOf(
            ResolveMenuAction("Create New Timeline...", shortcut = "Ctrl+N", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(showNewTimelineDialog = true) }
            }),
            ResolveMenuAction("New Compound Clip...", onSelect = {
                controller.updateUi { it.copy(multicamUi = it.multicamUi.copy(showNewCompoundClipDialog = true)) }
            }),
            ResolveMenuAction("New VFX Clip...", onSelect = {
                ResolveEditorialActions.createCompoundClip(state, controller, isFusionClip = true)
            }),
            ResolveMenuAction("New Adjustment Clip", onSelect = {
                ResolveEditorialActions.insertAdjustmentClipAtPlayhead(state, controller)
            }),
            ResolveMenuAction("Decompose in Place", onSelect = {
                ResolveEditorialActions.decomposeCompoundClipInPlace(state, controller)
            }),
            ResolveMenuAction("Flatten Multicam Clip", onSelect = {
                flattenSelectedMulticamClips(state, controller)
            }),
            ResolveMenuAction(
                label = "Multicam Editing",
                isChecked = state.currentPage == ResolvePage.EDIT && state.editSourceViewerMode == "Multicam",
                isDividerAfter = true,
                onSelect = {
                    val turningOff = state.currentPage == ResolvePage.EDIT && state.editSourceViewerMode == "Multicam"
                    val nextMode = if (turningOff) "Clip" else "Multicam"
                    if (state.currentPage != ResolvePage.EDIT) {
                        controller.switchPage(ResolvePage.EDIT)
                    }
                    controller.updateUi {
                        it.copy(
                            editSourceViewerMode = nextMode,
                            activeEditViewer = if (nextMode == "Multicam") "Timeline" else it.activeEditViewer,
                            statusBannerMessage = if (nextMode == "Multicam") "Multicam Editing Enabled" else "Multicam Editing Disabled"
                        )
                    }
                }
            ),
            ResolveMenuAction(
                label = "Selection Follows Playhead",
                isChecked = state.selectionFollowsPlayhead,
                isDividerAfter = true,
                onSelect = {
                    controller.updateUi { it.copy(selectionFollowsPlayhead = !it.selectionFollowsPlayhead) }
                }
            ),
            ResolveMenuAction("Split Clip", shortcut = "Ctrl+\\", onSelect = {
                bladeAtPlayhead(state, controller)
            }),
            ResolveMenuAction("Join Clip", shortcut = "Alt+\\", onSelect = {
                ResolveEditorialActions.joinAdjacentSplitClips(state, controller)
            }),
            ResolveMenuAction("Swap Clips Towards Left", shortcut = "Ctrl+Shift+,", onSelect = {
                ResolveEditorialActions.swapSelectedClipAdjacent(state, controller, directionLeft = true)
            }),
            ResolveMenuAction("Swap Clips Towards Right", shortcut = "Ctrl+Shift+.", onSelect = {
                ResolveEditorialActions.swapSelectedClipAdjacent(state, controller, directionLeft = false)
            }),
            ResolveMenuAction("Add Transition", shortcut = "Ctrl+T", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.addDefaultTransition(state, controller)
            }),
            ResolveMenuAction(
                label = "Add Track",
                children = listOf(
                    ResolveMenuAction("Add Video Track", onSelect = {
                        addTrackToActiveTimeline(controller, TrackType.VIDEO)
                    }),
                    ResolveMenuAction("Add Audio Track (Stereo)", onSelect = {
                        addTrackToActiveTimeline(controller, TrackType.AUDIO, audioFormat = "2.0")
                    }),
                    ResolveMenuAction("Add Audio Track (Mono)", onSelect = {
                        addTrackToActiveTimeline(controller, TrackType.AUDIO, audioFormat = "1.0")
                    }),
                    ResolveMenuAction("Add Audio Track (5.1)", onSelect = {
                        addTrackToActiveTimeline(controller, TrackType.AUDIO, audioFormat = "5.1")
                    }),
                    ResolveMenuAction("Add Audio Track (Adaptive)", onSelect = {
                        addTrackToActiveTimeline(controller, TrackType.AUDIO, audioFormat = "Adaptive")
                    }),
                    ResolveMenuAction("Add Subtitle Track", onSelect = {
                        addTrackToActiveTimeline(controller, TrackType.SUBTITLE)
                    })
                )
            ),
            ResolveMenuAction("Delete Empty Tracks", onSelect = {
                ResolveEditorialActions.deleteEmptyTracks(state, controller)
            }),
            ResolveMenuAction(
                label = "Clean Up Video Tracks",
                children = listOf(
                    ResolveMenuAction("Flatten Unused Clips", onSelect = {
                        ResolveEditorialActions.flattenUnusedClips(state, controller)
                    }),
                    ResolveMenuAction("Disable Unused Clips", onSelect = {
                        disableOccludedVideoClips(controller)
                    }),
                    ResolveMenuAction("Delete Empty Gaps", onSelect = {
                        deleteTimelineGaps(controller)
                    })
                )
            ),
            ResolveMenuAction(
                label = "Output Blanking",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction(
                        label = "Reset (Off)",
                        isChecked = abs((activeTimeline?.outputBlankingRatio ?: 0f) - 0f) < 0.01f,
                        isDividerAfter = true,
                        onSelect = { setTimelineOutputBlanking(controller, 0f) }
                    )
                ) + listOf(1.33f, 1.66f, 1.77f, 1.85f, 2.00f, 2.35f, 2.39f, 2.40f).map { ratio ->
                    ResolveMenuAction(
                        label = "%.2f:1".format(Locale.US, ratio),
                        isChecked = abs((activeTimeline?.outputBlankingRatio ?: 0f) - ratio) < 0.01f,
                        onSelect = { setTimelineOutputBlanking(controller, ratio) }
                    )
                }
            ),
            ResolveMenuAction("Scene Cut Detection...", onSelect = {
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
            }),
            ResolveMenuAction("Detect Audio Cuts", onSelect = {
                ResolveEditorialActions.detectAudioCutsOnTimeline(state, controller)
            }),
            ResolveMenuAction("Bounce Mix to Track...", shortcut = "Ctrl+Alt+B", onSelect = {
                controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(showBounceMixModal = true)) }
            }),
            ResolveMenuAction("Export Audio Files...", onSelect = {
                controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(showExportAudioFilesModal = true)) }
            }),
            ResolveMenuAction("Audio Normalization...", onSelect = {
                controller.updateUi { it.copy(showNormalizeAudioModalGlobal = true) }
            }),
            ResolveMenuAction("Ripple Delete Silence...", isDividerAfter = true, onSelect = {
                controller.updateUi { it.copy(showRippleDeleteSilenceModal = true) }
            }),
            ResolveMenuAction(
                label = "AI Tools",
                children = listOf(
                    ResolveMenuAction("Create Subtitles from Audio...", onSelect = {
                        controller.updateUi { it.copy(showCreateSubtitlesFromAudioModal = true) }
                    }),
                    ResolveMenuAction("Audio Transcription...", onSelect = {
                        controller.updateUi {
                            it.copy(
                                transcriptionTargetMediaId = primarySelectedMediaItem?.id,
                                showAudioTranscriptionModal = true
                            )
                        }
                    }),
                    ResolveMenuAction("Auto Balance Selected Clips", onSelect = {
                        autoBalanceSelectedClips(state, controller)
                    })
                )
            ),
            ResolveMenuAction(
                label = "Audio Transcription",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("Transcribe Audio", onSelect = {
                        controller.updateUi {
                            it.copy(
                                transcriptionTargetMediaId = primarySelectedMediaItem?.id,
                                showAudioTranscriptionModal = true
                            )
                        }
                    }),
                    ResolveMenuAction("Clear Audio Transcription", onSelect = {
                        clearSelectedAudioTranscriptions(state, controller)
                    })
                )
            ),
            ResolveMenuAction(
                label = "Timeline Backup",
                children = timelineBackupItems
            )
        ),

        // 6. Clip / クリップメニュー
        "Clip" to listOf(
            ResolveMenuAction(
                label = "Change Clip Speed...",
                shortcut = "R",
                onSelect = {
                    onOpenChangeSpeed()
                    controller.updateUi { it.copy(showChangeClipSpeedModal = true) }
                }
            ),
            ResolveMenuAction(
                label = "Change Clip Duration...",
                shortcut = "Ctrl+D",
                onSelect = {
                    controller.updateUi { it.copy(showChangeClipDurationModal = true) }
                }
            ),
            ResolveMenuAction(
                label = "Retime Controls",
                shortcut = "Ctrl+R",
                isChecked = primarySelectedClip?.showRetimeControls == true,
                onSelect = { ResolveEditorialActions.toggleRetimeControls(state, controller) }
            ),
            ResolveMenuAction(
                label = "Retime Curve",
                shortcut = "Shift+C",
                isChecked = primarySelectedClip?.showInlineCurves == true,
                onSelect = { ResolveEditorialActions.toggleRetimeCurve(state, controller) }
            ),
            ResolveMenuAction(
                label = "Retime Speed Presets",
                children = listOf(
                    ResolveMenuAction("+200% Fast Forward", onSelect = {
                        applySpeedToSelectedClip(state, controller, newSpeedPercent = 200f, reverse = null)
                    }),
                    ResolveMenuAction("50% Half Speed", onSelect = {
                        applySpeedToSelectedClip(state, controller, newSpeedPercent = 50f, reverse = null)
                    }),
                    ResolveMenuAction("100% Normal Speed", onSelect = {
                        applySpeedToSelectedClip(state, controller, newSpeedPercent = 100f, reverse = false)
                    }),
                    ResolveMenuAction(
                        label = "Reverse Speed",
                        isChecked = primarySelectedClip?.properties?.reverseSpeed == true,
                        onSelect = {
                            val nextRev = !(primarySelectedClip?.properties?.reverseSpeed ?: false)
                            applySpeedToSelectedClip(
                                state = state,
                                controller = controller,
                                newSpeedPercent = primarySelectedClip?.properties?.speedPercent ?: 100f,
                                reverse = nextRev
                            )
                        }
                    )
                )
            ),
            ResolveMenuAction("Freeze Frame", shortcut = "Shift+R", onSelect = {
                ResolveEditorialActions.freezeFrameAtPlayhead(state, controller)
            }),
            ResolveMenuAction("Reset Retime", isDividerAfter = true, onSelect = {
                ResolveEditorialActions.resetRetimeOnSelectedClips(state, controller)
            }),
            ResolveMenuAction("New Compound Clip...", onSelect = {
                controller.updateUi { it.copy(multicamUi = it.multicamUi.copy(showNewCompoundClipDialog = true)) }
            }),
            ResolveMenuAction("New Multicam Clip...", onSelect = {
                controller.updateUi { it.copy(showNewMulticamDialog = true) }
            }),
            ResolveMenuAction(
                label = "Open in Timeline",
                enabled = run {
                    selectedTlClips.any { cl ->
                        val m = cl.mediaPoolItemId?.let { mid -> project.mediaPool.firstOrNull { it.id == mid } }
                        m?.type == MediaItemType.COMPOUND_CLIP || m?.type == MediaItemType.MULTICAM_CLIP
                    } || (primarySelectedClip?.mediaPoolItemId?.let { mid ->
                        val m = project.mediaPool.firstOrNull { it.id == mid }
                        m?.type == MediaItemType.COMPOUND_CLIP || m?.type == MediaItemType.MULTICAM_CLIP
                    } == true) || project.mediaPool.any { m ->
                        m.id in state.selectedMediaPoolItemIds &&
                            (m.type == MediaItemType.COMPOUND_CLIP || m.type == MediaItemType.MULTICAM_CLIP)
                    }
                },
                isDividerAfter = true,
                onSelect = {
                    ResolveEditorialActions.openNestedContainerInTimeline(state, controller)
                }
            ),
            ResolveMenuAction(
                label = "Multicam Cut",
                children = (1..9).map { angleNum ->
                    val checkedAngle = if (state.multicamSwitchMode == MediaDragInsertMode.AUDIO_ONLY) {
                        val mate = primarySelectedClip?.linkedClipId?.let { lid ->
                            activeTimeline?.clips?.firstOrNull { it.id == lid }
                        }
                        (primarySelectedClip?.takeIf { it.trackType == TrackType.AUDIO } ?: mate ?: primarySelectedClip)
                            ?.activeMulticamAudioAngle ?: -1
                    } else {
                        val mate = primarySelectedClip?.linkedClipId?.let { lid ->
                            activeTimeline?.clips?.firstOrNull { it.id == lid }
                        }
                        (primarySelectedClip?.takeIf { it.trackType == TrackType.VIDEO } ?: mate ?: primarySelectedClip)
                            ?.activeMulticamVideoAngle ?: -1
                    }
                    ResolveMenuAction(
                        label = "Cut to Angle $angleNum",
                        shortcut = "$angleNum",
                        isChecked = checkedAngle == (angleNum - 1),
                        onSelect = {
                            ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, angleNum, cutAtPlayhead = true)
                        }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Multicam Switch",
                children = (1..9).map { angleNum ->
                    val checkedAngle = if (state.multicamSwitchMode == MediaDragInsertMode.AUDIO_ONLY) {
                        val mate = primarySelectedClip?.linkedClipId?.let { lid ->
                            activeTimeline?.clips?.firstOrNull { it.id == lid }
                        }
                        (primarySelectedClip?.takeIf { it.trackType == TrackType.AUDIO } ?: mate ?: primarySelectedClip)
                            ?.activeMulticamAudioAngle ?: -1
                    } else {
                        val mate = primarySelectedClip?.linkedClipId?.let { lid ->
                            activeTimeline?.clips?.firstOrNull { it.id == lid }
                        }
                        (primarySelectedClip?.takeIf { it.trackType == TrackType.VIDEO } ?: mate ?: primarySelectedClip)
                            ?.activeMulticamVideoAngle ?: -1
                    }
                    ResolveMenuAction(
                        label = "Switch to Angle $angleNum",
                        shortcut = "Alt+$angleNum",
                        isChecked = checkedAngle == (angleNum - 1),
                        onSelect = {
                            ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, angleNum, cutAtPlayhead = false)
                        }
                    )
                }
            ),
            ResolveMenuAction(
                label = "Flatten Multicam Clip",
                isDividerAfter = true,
                onSelect = { flattenSelectedMulticamClips(state, controller) }
            ),
            ResolveMenuAction(
                label = "Auto Sync Audio",
                isDividerAfter = true,
                children = listOf(
                    ResolveMenuAction("Based on Timecode", onSelect = {
                        ResolveEditorialActions.autoSyncSelectedMediaAudio(
                            state = state,
                            controller = controller,
                            byWaveform = false,
                            appendTracks = false,
                            context = context
                        )
                    }),
                    ResolveMenuAction("Based on Timecode and Append Tracks", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.autoSyncSelectedMediaAudio(
                            state = state,
                            controller = controller,
                            byWaveform = false,
                            appendTracks = true,
                            context = context
                        )
                    }),
                    ResolveMenuAction("Based on Waveform", onSelect = {
                        ResolveEditorialActions.autoSyncSelectedMediaAudio(
                            state = state,
                            controller = controller,
                            byWaveform = true,
                            appendTracks = false,
                            context = context
                        )
                    }),
                    ResolveMenuAction("Based on Waveform and Append Tracks", onSelect = {
                        ResolveEditorialActions.autoSyncSelectedMediaAudio(
                            state = state,
                            controller = controller,
                            byWaveform = true,
                            appendTracks = true,
                            context = context
                        )
                    })
                )
            ),
            ResolveMenuAction(
                label = "Generate Proxy Media",
                enabled = targetProxyOrOptMediaIds.isNotEmpty(),
                onSelect = { controller.generateProxyMediaForClips(targetProxyOrOptMediaIds) }
            ),
            ResolveMenuAction(
                label = "Link Proxy Media...",
                enabled = targetProxyOrOptMediaIds.isNotEmpty(),
                onSelect = {
                    targetProxyOrOptMediaIds.firstOrNull()?.let { controller.requestLinkProxyMedia(it) }
                }
            ),
            ResolveMenuAction(
                label = "Unlink Proxy Media",
                enabled = targetProxyOrOptMediaIds.isNotEmpty(),
                onSelect = { controller.unlinkProxyMedia(targetProxyOrOptMediaIds) }
            ),
            ResolveMenuAction(
                label = "Generate Optimized Media",
                enabled = targetProxyOrOptMediaIds.isNotEmpty(),
                isDividerAfter = true,
                onSelect = { controller.generateOptimizedMediaAsync(targetProxyOrOptMediaIds) }
            ),
            ResolveMenuAction("Clip Attributes...", onSelect = {
                ResolveEditorialActions.openClipAttributes(state, controller)
            }),
            ResolveMenuAction(
                label = "Audio Operations",
                children = listOf(
                    ResolveMenuAction(
                        label = "Trim Audio Levels",
                        isDividerAfter = true,
                        children = listOf(
                            ResolveMenuAction("Increase by 1 dB", onSelect = {
                                trimSelectedAudioClipLevels(state, controller, +1f)
                            }),
                            ResolveMenuAction("Decrease by 1 dB", isDividerAfter = true, onSelect = {
                                trimSelectedAudioClipLevels(state, controller, -1f)
                            }),
                            ResolveMenuAction("Increase by 3 dB", onSelect = {
                                trimSelectedAudioClipLevels(state, controller, +3f)
                            }),
                            ResolveMenuAction("Decrease by 3 dB", onSelect = {
                                trimSelectedAudioClipLevels(state, controller, -3f)
                            })
                        )
                    ),
                    ResolveMenuAction("Ripple Delete Silence...", onSelect = {
                        controller.updateUi { it.copy(showRippleDeleteSilenceModal = true) }
                    }),
                    ResolveMenuAction("Normalize Audio Levels...", onSelect = {
                        controller.updateUi { it.copy(showNormalizeAudioModalGlobal = true) }
                    })
                )
            ),
            ResolveMenuAction(
                label = "Clip Color",
                isDividerAfter = true,
                children = clipColorSubmenu
            ),
            ResolveMenuAction(
                label = "Enable Clip",
                shortcut = "D",
                isChecked = primarySelectedClip?.enabled ?: true,
                onSelect = { ResolveEditorialActions.toggleSelectedClipsEnabled(state, controller) }
            ),
            ResolveMenuAction(
                label = "Link Clips",
                shortcut = "Ctrl+Alt+L",
                isChecked = selectedTlClips.any { it.linkedClipId != null } || primarySelectedClip?.linkedClipId != null,
                onSelect = { ResolveEditorialActions.toggleLinkSelectedTimelineClips(state, controller) }
            ),
            ResolveMenuAction(
                label = "Linked Selection",
                shortcut = "Ctrl+Shift+L",
                isChecked = state.editLinkedSelection,
                isDividerAfter = true,
                onSelect = {
                    controller.updateUi {
                        val next = !it.editLinkedSelection
                        it.copy(
                            editLinkedSelection = next,
                            statusBannerMessage = if (next) "Linked Selection Enabled" else "Linked Selection Off"
                        )
                    }
                }
            ),
            ResolveMenuAction("Open in VFX Page", onSelect = {
                val tl = state.activeProject.activeTimeline
                val rawClip = primarySelectedClip
                val videoClip = when {
                    rawClip == null -> FusionFlowEngine.resolveActiveFusionClip(tl, state.selectedTimelineClipIds)
                    rawClip.trackType == TrackType.VIDEO -> rawClip
                    rawClip.trackType == TrackType.AUDIO && rawClip.linkedClipId != null ->
                        tl?.clips?.firstOrNull { it.id == rawClip.linkedClipId && it.trackType == TrackType.VIDEO }
                            ?: FusionFlowEngine.resolveActiveFusionClip(tl, state.selectedTimelineClipIds)
                    else -> FusionFlowEngine.resolveActiveFusionClip(tl, state.selectedTimelineClipIds)
                }
                if (videoClip != null) {
                    val ph = tl?.playheadFrame ?: 0L
                    if (ph !in videoClip.recordStartFrame until videoClip.recordEndFrame) {
                        controller.seekTimelineFrame(videoClip.recordStartFrame)
                    }
                    controller.updateUi { it.copy(selectedTimelineClipIds = setOf(videoClip.id)) }
                }
                controller.switchPage(ResolvePage.FUSION)
            }),
            ResolveMenuAction("Open in Color Page", onSelect = {
                primarySelectedClip?.let { clip ->
                    controller.updateUi { it.copy(selectedTimelineClipIds = setOf(clip.id)) }
                }
                controller.switchPage(ResolvePage.COLOR)
            })
        ),

        // 7. Mark / マークメニュー
        "Mark" to buildList {
            if (state.currentPage == ResolvePage.PHOTO) {
                val visiblePhotos = ResolveEditorialActions.computeVisibleFilteredPhotos(project)
                val albumSelId = project.activePhotoAlbum?.selectedPhotoMediaId
                val activePhoto = visiblePhotos.firstOrNull { it.id == albumSelId }
                    ?: visiblePhotos.firstOrNull { it.id in state.selectedMediaPoolItemIds }
                    ?: visiblePhotos.firstOrNull()
                add(
                    ResolveMenuAction(
                        label = "Flag Pick",
                        shortcut = "P",
                        isChecked = activePhoto?.photoCullState == PhotoCullState.PICK,
                        onSelect = {
                            ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.PICK)
                        }
                    )
                )
                add(
                    ResolveMenuAction(
                        label = "Flag Reject",
                        shortcut = "X",
                        isChecked = activePhoto?.photoCullState == PhotoCullState.REJECT,
                        onSelect = {
                            ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.REJECT)
                        }
                    )
                )
                add(
                    ResolveMenuAction(
                        label = "Clear Flag",
                        shortcut = "U",
                        isChecked = activePhoto?.photoCullState == PhotoCullState.NEUTRAL,
                        isDividerAfter = true,
                        onSelect = {
                            ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.NEUTRAL)
                        }
                    )
                )
                add(
                    ResolveMenuAction(
                        label = "Set Rating",
                        isDividerAfter = true,
                        children = (0..5).map { starCount ->
                            ResolveMenuAction(
                                label = if (starCount == 0) "0 Stars (Unrated)" else "$starCount Star${if (starCount == 1) "" else "s"}",
                                shortcut = starCount.toString(),
                                isChecked = (activePhoto?.photoRatingStars ?: 0) == starCount,
                                onSelect = {
                                    ResolveEditorialActions.setPhotoRatingOrCull(state, controller, stars = starCount)
                                }
                            )
                        }
                    )
                )
            }
            addAll(
                listOf(
                    ResolveMenuAction("Mark In", shortcut = "I", onSelect = { controller.markIn() }),
                    ResolveMenuAction("Mark Out", shortcut = "O", onSelect = { controller.markOut() }),
                    ResolveMenuAction("Mark Clip", shortcut = "X", onSelect = {
                        ResolveEditorialActions.markClipAtPlayhead(state, controller)
                    }),
                    ResolveMenuAction("Mark Selected", shortcut = "Shift+A", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.markSelectedClips(state, controller)
                    }),
                    ResolveMenuAction("Clear In", shortcut = "Alt+I", onSelect = {
                        ResolveEditorialActions.clearMarkInOnly(state, controller)
                    }),
                    ResolveMenuAction("Clear Out", shortcut = "Alt+O", onSelect = {
                        ResolveEditorialActions.clearMarkOutOnly(state, controller)
                    }),
                    ResolveMenuAction("Clear In and Out", shortcut = "Alt+X", isDividerAfter = true, onSelect = {
                        controller.clearMarkInOut()
                    }),
                    ResolveMenuAction("Match Frame", shortcut = "F", onSelect = {
                        ResolveEditorialActions.matchFrameAtPlayhead(state, controller)
                    }),
                    ResolveMenuAction("Create Subclip...", shortcut = "Alt+B", isDividerAfter = true, onSelect = onOpenCreateSubclip),
                    ResolveMenuAction("Add Marker", shortcut = "M", onSelect = {
                        ResolveEditorialActions.addSmartMarkerAtPlayhead(state, controller)
                    }),
                    ResolveMenuAction("Modify Marker...", shortcut = "Ctrl+M", onSelect = {
                        ResolveEditorialActions.openModifyMarkerAtPlayhead(state, controller)
                    }),
                    ResolveMenuAction("Delete Marker at Playhead", shortcut = "Alt+M", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.deleteMarkerAtPlayhead(state, controller)
                    }),
                    ResolveMenuAction("Convert In and Out to Duration Marker", onSelect = {
                        ResolveEditorialActions.convertInOutToDurationMarker(state, controller)
                    }),
                    ResolveMenuAction("Convert Duration Marker to In and Out", isDividerAfter = true, onSelect = {
                        ResolveEditorialActions.convertDurationMarkerToInOut(state, controller)
                    }),
                    ResolveMenuAction(
                        label = "Add Flag",
                        children = flagSubmenuColors.mapIndexed { idx, (flagColor, swatch) ->
                            ResolveMenuAction(
                                label = flagColor,
                                isChecked = primarySelectedClip?.flags?.contains(flagColor) == true ||
                                    primarySelectedMediaItem?.flags?.contains(flagColor) == true,
                                isDividerAfter = idx == flagSubmenuColors.lastIndex,
                                swatchColor = swatch,
                                onSelect = { toggleFlagOnSelection(state, controller, flagColor) }
                            )
                        } + ResolveMenuAction("Clear Flags", onSelect = { clearFlagsOnSelection(state, controller) })
                    ),
                    ResolveMenuAction(
                        label = "Set Clip Color",
                        children = clipColorSubmenu
                    )
                )
            )
        }
    ) + buildMacOsWorkspaceAndPageMenuDefinitions(
        state = state,
        controller = controller,
        primarySelectedClip = primarySelectedClip,
        onOpenBusFormat = onOpenBusFormat,
        onOpenPatchIo = onOpenPatchIo,
        onOpenNormalizeAudio = onOpenNormalizeAudio,
        onOpenBusAssign = onOpenBusAssign,
        onOpenLinkGroup = onOpenLinkGroup,
        onOpenVcaGroups = onOpenVcaGroups,
        onOpenReferenceManual = onOpenReferenceManual,
        onOpenKeyboardReference = onOpenKeyboardReference,
        onOpenWelcomeTutorial = onOpenWelcomeTutorial,
        onOpenSystemDiagnostics = onOpenSystemDiagnostics
    )
}
