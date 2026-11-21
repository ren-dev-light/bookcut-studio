package io.github.bookcut.studio.core.input

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ReferenceWipeMode
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.state.SplitScreenCompareMode

/**
 * Hardware keyboard shortcut interceptor (`Modifier.resolveHardwareShortcuts`) for BookCut Studio.
 *
 * ### Dispatch Pipeline & Priority Order (English)
 * 1. **Priority 0 — `Escape` Recovery**: Dismisses the Go-To-Timecode HUD, clears active text-field focus,
 *    closes open top-bar menus, exits Cinema / Full-Page Viewer modes, or closes modal dialogs.
 * 2. **Modal Capture & Text-Input Bypass**: Yields all non-`Escape` keys while `KeyboardCustomizationDialog`
 *    is capturing key assignments; while `isTextFieldFocused` is active, allows only `Ctrl/Cmd+S`,
 *    `Ctrl/Cmd+Shift+S`, and `Ctrl/Cmd+,` so typing (`Space`, `Backspace`, `J/K/L`, `I/O`, arrows) is never stolen.
 * 3. **Custom User Overrides, Photo Single-Key Isolation & NLE Presets**: Evaluates `customKeymapOverrides`
 *    first, intercepts `PHOTO` page single-key culling/ratings (`0..5`, `P`/`U`/`X`, `I` EXIF HUD, `Left`/`Right`
 *    photo navigation, zoomed `Space` pan passthrough), and resolves non-default NLE presets while keeping
 *    Color/Photo grading chords prioritized on their respective pages.
 * 4. **Modifier & Single-Key Tiers**: Processes `Ctrl+Alt`, `Ctrl/Cmd` (+ `Shift`), `F9..F12` three-point edits,
 *    `Shift`, `Alt+Shift`, `Alt` (Color nodes, Audio Solo/Mute, Color Memories `Alt+1..8`, Multicam switch `Alt+1..9`),
 *    and unmodified single keys (Color Printer Lights numpad, Photo stars, VFX `1..2` viewer slots, Multicam `1..9`
 *    live angle cut / Sync Bin cutaway, `J/K/L` shuttle, tool modes `A/T/W/B`, and edit-point trimming `V/U/E/,/.`).
 *
 * ### ハードウェアキーボード・ディスパッチパイプライン（日本語）
 * 1. **優先度0 — `Escape` 復帰処理**: タイムコード移動HUDの終了、テキスト入力フォーカスの解除、上部メニューの閉鎖、
 *    シネマ／フルページビューアの解除、および開いているモーダルダイアログの一括クローズを最優先で行います。
 * 2. **キー割り当てキャプチャ・テキスト入力保護**: ショートカット設定ダイアログ表示中は `Escape` 以外の全キーを透過し、
 *    テキストフィールド入力中（`isTextFieldFocused`）は保存（`Ctrl/Cmd+S`）と環境設定（`Ctrl/Cmd+,`）以外の
 *    編集キーを一切横取りせず、安全な文字入力を保証します。
 * 3. **カスタム上書き・Photoページ単一キー分離・NLEプリセット解決**: ユーザー定義の `customKeymapOverrides` を最優先で評価し、
 *    `PHOTO` ページではレーティング（`0..5`）・セレクト判定（`P`/`U`/`X`）・EXIF表示（`I`）・写真送り（`Left`/`Right`）を
 *    分離処理して非表示タイムラインの誤変更を防止します。さらに他社NLEプリセット選択時も `COLOR` / `PHOTO` 固有操作の優先度を維持します。
 * 4. **修飾キー階層および単一キーNLE操作**: `Ctrl+Alt`、`Ctrl/Cmd`（+`Shift`）、`F9..F12`（3点編集）、`Shift`、`Alt+Shift`、
 *    `Alt`（ノード追加・トラックSolo/Mute・カラーメモリー読込・マルチカム切替）、および修飾なし単一キー
 *    （プリンターライト、J/K/Lシャトル、トリム・ナッジ、マルチカムライブカット等）を順次ディスパッチします。
 */

/**
 * Attaches BookCut Studio's page-aware hardware keyboard shortcut handler via [onPreviewKeyEvent].
 * Supports NLE keymap presets (`Studio Default`, `Final Cut Pro`, `Premiere Pro`, `Avid Media Composer`)
 * and live user overrides (`state.customKeymapOverrides`).
 *
 * BookCut Studio のページ認識型ハードウェアキーボードショートカット処理を [Modifier] に付与します。
 * 4種のNLEキーマッププリセットおよびユーザーカスタム上書き（`state.customKeymapOverrides`）に対応します。
 */
fun Modifier.resolveHardwareShortcuts(
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onClearTextFocus: () -> Unit,
    onSplitAtPlayhead: () -> Unit,
    onDeleteSelected: (ripple: Boolean) -> Unit,
    onAddMarkerAtPlayhead: () -> Unit,
    onAddColorSerialNode: () -> Unit,
    onAddColorParallelNode: () -> Unit,
    onAddColorLayerNode: () -> Unit,
    onToggleSelectedColorNode: () -> Unit,
    onExecuteNleFKey: (Int, Boolean) -> Unit // (fKeyNumber 9..12, isShift)
): Modifier = this.onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

    val isCmdOrCtrl = event.isCtrlPressed || event.isMetaPressed
    val isShift = event.isShiftPressed
    val isAlt = event.isAltPressed

    // Priority 0: Escape cleanly exits text focus, Cinema Viewer, or any open modal / menu!
    // 優先度0: EscapeキーでタイムコードHUD・テキストフォーカス・メニュー・シネマ表示・各種モーダルを安全に解除
    if (event.key == Key.Escape) {
        if (state.showGoToTimecodeHud) {
            onClearTextFocus()
            controller.updateUi { it.copy(showGoToTimecodeHud = false, goToTimecodeInitialBuffer = "") }
            return@onPreviewKeyEvent true
        }
        if (state.isTextFieldFocused) {
            onClearTextFocus()
            return@onPreviewKeyEvent true
        }
        if (state.activeTopMenuName != null) {
            controller.updateUi { it.copy(activeTopMenuName = null) }
            return@onPreviewKeyEvent true
        }
        if (state.viewerCinemaMode) {
            controller.updateUi { it.copy(viewerCinemaMode = false) }
            return@onPreviewKeyEvent true
        }
        if (state.viewerFullPageMode) {
            controller.updateUi { it.copy(viewerFullPageMode = false) }
            return@onPreviewKeyEvent true
        }
        if (state.hasAnyOpenModalOrMenu()) {
            controller.dismissAllModals()
            return@onPreviewKeyEvent true
        }
    }

    // Do not intercept shortcuts when Keyboard Customization modal is capturing key assignments
    // キーボードカスタマイズ画面でのキー割り当てキャプチャ中はショートカットを横取りしない
    if (state.showKeyboardCustomizationDialog && event.key != Key.Escape) {
        return@onPreviewKeyEvent false
    }

    // While a text field has focus, only allow non-text-editing app chords (Save / Preferences)
    // テキスト入力フォーカス中は文字入力を妨げないアプリ共通ショートカット（保存・環境設定）のみ許可
    if (state.isTextFieldFocused) {
        if (isCmdOrCtrl && !isAlt) {
            when (event.key) {
                Key.S -> {
                    if (isShift) controller.updateUi { it.copy(showSaveProjectAsDialog = true) }
                    else controller.saveCurrentProject()
                    return@onPreviewKeyEvent true
                }
                Key.Comma -> if (!isShift) {
                    controller.updateUi { it.copy(showPreferencesDialog = true) }
                    return@onPreviewKeyEvent true
                }
            }
        }
        return@onPreviewKeyEvent false
    }

    // 1. Check Custom User Keymap Overrides & Page-Specific Photo Culling / Non-Default NLE Presets
    // 1. ユーザー個別キー割り当て、Photoページ専用キー分離、および非標準NLEプリセットの解決
    val chord = ResolveCommandCatalog.formatKeyEventToChord(event)
    if (chord != null) {
        val customMatchedCmdId = state.customKeymapOverrides.entries
            .firstOrNull { (_, customChord) -> customChord.equals(chord, ignoreCase = true) }
            ?.key
        if (customMatchedCmdId != null) {
            if (dispatchCommandId(
                    cmdId = customMatchedCmdId,
                    state = state,
                    controller = controller,
                    onSplitAtPlayhead = onSplitAtPlayhead,
                    onDeleteSelected = onDeleteSelected,
                    onAddColorSerialNode = onAddColorSerialNode,
                    onAddColorParallelNode = onAddColorParallelNode,
                    onAddColorLayerNode = onAddColorLayerNode,
                    onToggleSelectedColorNode = onToggleSelectedColorNode,
                    onExecuteNleFKey = onExecuteNleFKey
                )
            ) {
                return@onPreviewKeyEvent true
            }
        }
    }

    // Intercept Photo Page Culling, EXIF HUD, Zoomed Spacebar Pan & Single-Key Isolation BEFORE video timeline / NLE preset shortcuts!
    if (state.currentPage == ResolvePage.PHOTO && !isCmdOrCtrl && !isAlt && !isShift) {
        val photoNumberKey = when (event.key) {
            Key.Zero, Key.NumPad0 -> 0
            Key.One, Key.NumPad1 -> 1
            Key.Two, Key.NumPad2 -> 2
            Key.Three, Key.NumPad3 -> 3
            Key.Four, Key.NumPad4 -> 4
            Key.Five, Key.NumPad5 -> 5
            else -> null
        }
        if (photoNumberKey != null) {
            ResolveEditorialActions.setPhotoRatingOrCull(state, controller, stars = photoNumberKey)
            return@onPreviewKeyEvent true
        }
        when (event.key) {
            Key.P -> {
                ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.PICK)
                return@onPreviewKeyEvent true
            }
            Key.U -> {
                ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.NEUTRAL)
                return@onPreviewKeyEvent true
            }
            Key.X -> {
                ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.REJECT)
                return@onPreviewKeyEvent true
            }
            Key.I -> {
                controller.updateUi {
                    val nextHud = !it.photoShowExifHud
                    it.copy(
                        colorPhotoUi = it.colorPhotoUi.copy(photoShowExifHud = nextHud),
                        statusBannerMessage = if (nextHud) "Photo EXIF Overlay: ON (I)" else "Photo EXIF Overlay: OFF (I)"
                    )
                }
                return@onPreviewKeyEvent true
            }
            Key.Spacebar -> {
                if (state.photoViewerZoom > 1.01f) {
                    return@onPreviewKeyEvent false
                }
                controller.togglePlayPause()
                return@onPreviewKeyEvent true
            }
            Key.DirectionLeft -> {
                ResolveEditorialActions.stepPhotoSelection(state, controller, delta = -1)
                return@onPreviewKeyEvent true
            }
            Key.DirectionRight -> {
                ResolveEditorialActions.stepPhotoSelection(state, controller, delta = 1)
                return@onPreviewKeyEvent true
            }
            Key.Backspace, Key.Delete -> {
                ResolveEditorialActions.dispatchPageAwareDelete(
                    state = state,
                    controller = controller,
                    ripple = event.key == Key.Delete,
                    fallbackTimelineDelete = onDeleteSelected
                )
                return@onPreviewKeyEvent true
            }
            else -> {
                // Never let editorial single keys (D, E, V, B, A, T, R, F, Y, M, [, ], ,, .) mutate hidden timeline on Photo page!
                return@onPreviewKeyEvent false
            }
        }
    }

    if (chord != null && state.activeKeymapPreset != "Studio Default" && state.activeKeymapPreset != "DaVinci Resolve") {
        // On Color/Photo pages, page-specific Color commands ALWAYS take priority over NLE timeline preset bindings!
        if (state.currentPage == ResolvePage.COLOR) {
            val colorCmd = ResolveCommandCatalog.allCommands.firstOrNull { cmd ->
                cmd.category == "Color" &&
                    ResolveCommandCatalog.effectiveChord(cmd, state.activeKeymapPreset, state.customKeymapOverrides)
                        .equals(chord, ignoreCase = true)
            }
            if (colorCmd != null &&
                dispatchCommandId(
                    cmdId = colorCmd.id,
                    state = state,
                    controller = controller,
                    onSplitAtPlayhead = onSplitAtPlayhead,
                    onDeleteSelected = onDeleteSelected,
                    onAddColorSerialNode = onAddColorSerialNode,
                    onAddColorParallelNode = onAddColorParallelNode,
                    onAddColorLayerNode = onAddColorLayerNode,
                    onToggleSelectedColorNode = onToggleSelectedColorNode,
                    onExecuteNleFKey = onExecuteNleFKey
                )
            ) {
                return@onPreviewKeyEvent true
            }
        }
        if (state.currentPage == ResolvePage.PHOTO) {
            val photoAllowedIds = setOf(
                "color.add_version", "color.prev_version", "color.next_version",
                "color.save_memory_a", "color.save_memory_b", "color.save_memory_c", "color.save_memory_d",
                "color.save_memory_e", "color.save_memory_f", "color.save_memory_g", "color.save_memory_h",
                "color.load_memory_a", "color.load_memory_b", "color.load_memory_c", "color.load_memory_d",
                "color.load_memory_e", "color.load_memory_f", "color.load_memory_g", "color.load_memory_h",
                "color.reset_all"
            )
            val photoColorCmd = ResolveCommandCatalog.allCommands.firstOrNull { cmd ->
                cmd.id in photoAllowedIds &&
                    ResolveCommandCatalog.effectiveChord(cmd, state.activeKeymapPreset, state.customKeymapOverrides)
                        .equals(chord, ignoreCase = true)
            }
            if (photoColorCmd != null &&
                dispatchCommandId(
                    cmdId = photoColorCmd.id,
                    state = state,
                    controller = controller,
                    onSplitAtPlayhead = onSplitAtPlayhead,
                    onDeleteSelected = onDeleteSelected,
                    onAddColorSerialNode = onAddColorSerialNode,
                    onAddColorParallelNode = onAddColorParallelNode,
                    onAddColorLayerNode = onAddColorLayerNode,
                    onToggleSelectedColorNode = onToggleSelectedColorNode,
                    onExecuteNleFKey = onExecuteNleFKey
                )
            ) {
                return@onPreviewKeyEvent true
            }
        }

        val presetMatched = ResolveCommandCatalog.allCommands.firstOrNull { cmd ->
            val eff = ResolveCommandCatalog.effectiveChord(cmd, state.activeKeymapPreset, state.customKeymapOverrides)
            val allowedOnPage = when (state.currentPage) {
                ResolvePage.PHOTO ->
                    cmd.category == "Application" || cmd.id in setOf("edit.undo", "edit.redo", "edit.copy", "edit.paste", "edit.paste_attributes")
                ResolvePage.DELIVER ->
                    (cmd.category in setOf("Application", "Playback", "Mark") && cmd.id != "mark.create_subclip") ||
                        cmd.id in setOf("edit.undo", "edit.redo", "edit.delete", "edit.ripple_delete", "edit.select_all", "edit.deselect_all")
                else -> true
            }
            allowedOnPage && eff != cmd.resolveChord && eff.equals(chord, ignoreCase = true)
        }
        if (presetMatched != null &&
            dispatchCommandId(
                cmdId = presetMatched.id,
                state = state,
                controller = controller,
                onSplitAtPlayhead = onSplitAtPlayhead,
                onDeleteSelected = onDeleteSelected,
                onAddColorSerialNode = onAddColorSerialNode,
                onAddColorParallelNode = onAddColorParallelNode,
                onAddColorLayerNode = onAddColorLayerNode,
                onToggleSelectedColorNode = onToggleSelectedColorNode,
                onExecuteNleFKey = onExecuteNleFKey
            )
        ) {
            return@onPreviewKeyEvent true
        }
    }

    // 2. Ctrl/Cmd + Alt chords (`Ctrl+Alt+K`, `Ctrl+Alt+G`, `Ctrl+Alt+D`, `Ctrl+Alt+L`, `Ctrl+Alt+A`, `Ctrl+Alt+B`)
    // 2. Ctrl/Cmd + Alt 複合ショートカット（キー設定・バウンス・スチル保存/フェード・リンク・オートメーション）
    if (isCmdOrCtrl && isAlt && !isShift) {
        when (event.key) {
            Key.K -> {
                controller.updateUi { it.copy(showKeyboardCustomizationDialog = !it.showKeyboardCustomizationDialog) }
                return@onPreviewKeyEvent true
            }
            Key.B -> {
                controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(showBounceMixModal = true)) }
                return@onPreviewKeyEvent true
            }
            Key.G -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    ResolveEditorialActions.grabColorStill(state, controller)
                } else if (state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.fadeOutToPlayhead(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.D -> {
                if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.fadeInToPlayhead(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.L -> {
                if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.toggleLinkSelectedTimelineClips(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.A -> {
                controller.updateUi {
                    val next = !it.fairlightAutomationEnabled
                    it.copy(
                        fairlightAutomationEnabled = next,
                        fairlightAutomationMode = if (next && it.fairlightAutomationMode == "Off") "Read" else it.fairlightAutomationMode
                    )
                }
                return@onPreviewKeyEvent true
            }
        }
    }

    // 3. Global Ctrl / Cmd (+ optional Shift, no Alt) shortcuts
    // 3. グローバル Ctrl / Cmd（+ Shift）ショートカット群（Undo/Redo・保存・分割・コピー＆ペースト・ズーム・カラーメモリー保存）
    if (isCmdOrCtrl && !isAlt) {
        when (event.key) {
            Key.Spacebar -> if (state.currentPage == ResolvePage.FUSION) {
                controller.updateUi { it.copy(showFusionToolSelectPopup = true) }
                return@onPreviewKeyEvent true
            }
            Key.P -> if (!isShift) {
                if (state.currentPage == ResolvePage.FUSION) {
                    ResolveEditorialActions.toggleFusionNodePassThrough(state, controller)
                    return@onPreviewKeyEvent true
                }
                if (state.currentPage == ResolvePage.MEDIA ||
                    ((state.currentPage == ResolvePage.CUT || state.currentPage == ResolvePage.EDIT) && state.isSourceViewerFocused)
                ) {
                    ResolveEditorialActions.setSourcePosterFrame(state, controller)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Comma -> {
                if (isShift) {
                    if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                        ResolveEditorialActions.swapSelectedClipAdjacent(state, controller, directionLeft = true)
                    }
                } else {
                    controller.updateUi { it.copy(showPreferencesDialog = true) }
                }
                return@onPreviewKeyEvent true
            }
            Key.Period -> if (isShift) {
                if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.swapSelectedClipAdjacent(state, controller, directionLeft = false)
                }
                return@onPreviewKeyEvent true
            }
            Key.LeftBracket -> if (isShift) {
                if (state.currentPage in setOf(ResolvePage.CUT, ResolvePage.EDIT, ResolvePage.FAIRLIGHT)) {
                    ResolveEditorialActions.rippleTrimStartToPlayhead(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.RightBracket -> if (isShift) {
                if (state.currentPage in setOf(ResolvePage.CUT, ResolvePage.EDIT, ResolvePage.FAIRLIGHT)) {
                    ResolveEditorialActions.rippleTrimEndToPlayhead(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.Z -> {
                if (isShift) controller.redo() else controller.undo()
                return@onPreviewKeyEvent true
            }
            Key.Y -> if (!isShift) {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.addColorGradeVersion()
                } else {
                    controller.redo()
                }
                return@onPreviewKeyEvent true
            }
            Key.S -> {
                if (isShift) {
                    controller.updateUi { it.copy(showSaveProjectAsDialog = true) }
                } else {
                    controller.saveCurrentProject()
                }
                return@onPreviewKeyEvent true
            }
            Key.N -> {
                if (isShift) {
                    ResolveEditorialActions.createNewBinInSelectedFolder(state, controller)
                } else if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.switchColorGradeVersion(+1)
                } else {
                    controller.updateUi { it.copy(showNewTimelineDialog = true) }
                }
                return@onPreviewKeyEvent true
            }
            Key.E -> if (!isShift) {
                controller.updateUi { it.copy(showQuickExportDialog = true) }
                return@onPreviewKeyEvent true
            }
            Key.Q -> if (isShift) {
                controller.updateUi { it.copy(showQuickExportDialog = true) }
                return@onPreviewKeyEvent true
            }
            Key.F -> if (!isShift) {
                controller.updateUi {
                    val next = !it.viewerCinemaMode
                    it.copy(
                        viewerCinemaMode = next,
                        viewerFullPageMode = if (next) false else it.viewerFullPageMode
                    )
                }
                return@onPreviewKeyEvent true
            }
            Key.W -> {
                if (isShift) {
                    controller.updateUi { it.copy(showFloatingScopesWindow = !it.showFloatingScopesWindow) }
                    return@onPreviewKeyEvent true
                } else if (state.currentPage == ResolvePage.COLOR) {
                    controller.updateUi {
                        val next = !(it.colorReferenceWipeActive || it.colorSplitScreenWipe)
                        it.copy(
                            colorReferenceWipeActive = next,
                            colorSplitScreenWipe = next,
                            colorSplitScreenMode = if (next) SplitScreenCompareMode.OFF else it.colorSplitScreenMode
                        )
                    }
                    return@onPreviewKeyEvent true
                }
            }
            Key.I -> {
                if (isShift) {
                    controller.requestImportInterchange("timeline")
                } else {
                    controller.requestImportMediaFromSystem()
                }
                return@onPreviewKeyEvent true
            }
            Key.B -> if (!isShift) {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.switchColorGradeVersion(-1)
                } else if (state.currentPage != ResolvePage.DELIVER) {
                    onSplitAtPlayhead()
                }
                return@onPreviewKeyEvent true
            }
            Key.Backslash -> if (!isShift) {
                if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                    onSplitAtPlayhead()
                }
                return@onPreviewKeyEvent true
            }
            Key.X -> {
                if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.cutSelectedClips(state, controller, ripple = isShift)
                }
                return@onPreviewKeyEvent true
            }
            Key.C -> if (!isShift) {
                if (state.currentPage == ResolvePage.PHOTO) {
                    ResolveEditorialActions.copyActivePhotoGrade(state, controller)
                } else if (state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.copySelectedClips(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.V -> {
                if (state.currentPage == ResolvePage.PHOTO) {
                    if (isShift) {
                        controller.updateUi { it.copy(showPasteAttributesDialog = true) }
                    } else {
                        ResolveEditorialActions.pasteClipboardPhotoGrade(state, controller)
                    }
                } else if (state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = isShift)
                }
                return@onPreviewKeyEvent true
            }
            Key.A -> {
                when (state.currentPage) {
                    ResolvePage.PHOTO -> {
                        val visibleIds = ResolveEditorialActions.computeVisibleFilteredPhotos(state.activeProject).map { it.id }.toSet()
                        controller.updateUi {
                            it.copy(selectedMediaPoolItemIds = if (isShift) emptySet() else visibleIds)
                        }
                    }
                    ResolvePage.DELIVER -> {
                        val allIds = state.activeProject.renderQueue
                            .filter { it.state != RenderJobState.RENDERING }
                            .map { it.id }
                            .toSet()
                        controller.updateUi {
                            it.copy(adrSessionUi = it.adrSessionUi.copy(deliverSelectedJobIds = if (isShift) emptySet() else allIds))
                        }
                    }
                    else -> {
                        if (isShift) ResolveEditorialActions.deselectAllTimelineClips(controller)
                        else ResolveEditorialActions.selectAllTimelineClips(state, controller)
                    }
                }
                return@onPreviewKeyEvent true
            }
            Key.L -> if (isShift) {
                controller.updateUi { it.copy(editLinkedSelection = !it.editLinkedSelection) }
                return@onPreviewKeyEvent true
            }
            Key.R -> if (!isShift) {
                if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.toggleRetimeControls(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.T -> if (!isShift) {
                if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                    ResolveEditorialActions.addDefaultTransition(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.M -> if (!isShift) {
                if (state.currentPage != ResolvePage.PHOTO) {
                    ResolveEditorialActions.openModifyMarkerAtPlayhead(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.Slash -> if (!isShift) {
                controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) }
                return@onPreviewKeyEvent true
            }
            Key.D -> if (!isShift) {
                when (state.currentPage) {
                    ResolvePage.COLOR, ResolvePage.PHOTO -> {
                        onToggleSelectedColorNode()
                        return@onPreviewKeyEvent true
                    }
                    ResolvePage.FUSION -> {
                        ResolveEditorialActions.toggleFusionNodePassThrough(state, controller)
                        return@onPreviewKeyEvent true
                    }
                    ResolvePage.CUT, ResolvePage.EDIT, ResolvePage.FAIRLIGHT -> {
                        controller.updateUi { it.copy(showChangeClipDurationModal = true) }
                        return@onPreviewKeyEvent true
                    }
                    else -> Unit
                }
            }
            Key.Equals, Key.NumPadAdd -> {
                controller.updateUi {
                    if (it.currentPage == ResolvePage.FAIRLIGHT) {
                        val curZoom = it.fairlightTimelineZoom.takeIf { z -> z.isFinite() } ?: 1.0f
                        it.copy(fairlightTimelineZoom = (curZoom * 1.2f).coerceIn(0.15f, 8f))
                    } else {
                        val curZoom = it.editTimelineZoom.takeIf { z -> z.isFinite() } ?: 1.0f
                        it.copy(editTimelineZoom = (curZoom * 1.2f).coerceIn(0.2f, 8f))
                    }
                }
                return@onPreviewKeyEvent true
            }
            Key.Minus, Key.NumPadSubtract -> {
                controller.updateUi {
                    if (it.currentPage == ResolvePage.FAIRLIGHT) {
                        val curZoom = it.fairlightTimelineZoom.takeIf { z -> z.isFinite() } ?: 1.0f
                        it.copy(fairlightTimelineZoom = (curZoom / 1.2f).coerceIn(0.15f, 8f))
                    } else {
                        val curZoom = it.editTimelineZoom.takeIf { z -> z.isFinite() } ?: 1.0f
                        it.copy(editTimelineZoom = (curZoom / 1.2f).coerceIn(0.2f, 8f))
                    }
                }
                return@onPreviewKeyEvent true
            }
            Key.MoveHome -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) {
                ResolveEditorialActions.resetAllGradesAndNodes(state, controller)
                return@onPreviewKeyEvent true
            }
            Key.One, Key.NumPad1 -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) { controller.saveColorMemory("A"); return@onPreviewKeyEvent true }
            Key.Two, Key.NumPad2 -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) { controller.saveColorMemory("B"); return@onPreviewKeyEvent true }
            Key.Three, Key.NumPad3 -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) { controller.saveColorMemory("C"); return@onPreviewKeyEvent true }
            Key.Four, Key.NumPad4 -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) { controller.saveColorMemory("D"); return@onPreviewKeyEvent true }
            Key.Five, Key.NumPad5 -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) { controller.saveColorMemory("E"); return@onPreviewKeyEvent true }
            Key.Six, Key.NumPad6 -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) { controller.saveColorMemory("F"); return@onPreviewKeyEvent true }
            Key.Seven, Key.NumPad7 -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) { controller.saveColorMemory("G"); return@onPreviewKeyEvent true }
            Key.Eight, Key.NumPad8 -> if (!isShift && (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO)) { controller.saveColorMemory("H"); return@onPreviewKeyEvent true }
        }
    }

    // 4. Function keys F9..F12 (Three-point NLE edit operations)
    // 4. ファンクションキー F9..F12（インサート・オーバーライト・リプレース・Fit to Fill・Place on Top・末尾追加）
    if (!isCmdOrCtrl && !isAlt && state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
        when (event.key) {
            Key.F9 -> { onExecuteNleFKey(9, isShift); return@onPreviewKeyEvent true }
            Key.F10 -> { onExecuteNleFKey(10, isShift); return@onPreviewKeyEvent true }
            Key.F11 -> { onExecuteNleFKey(11, isShift); return@onPreviewKeyEvent true }
            Key.F12 -> { onExecuteNleFKey(12, isShift); return@onPreviewKeyEvent true }
        }
    }

    // 5. Shift + Key shortcuts (no Ctrl/Cmd, no Alt)
    // 5. Shift + 単一キー（ページ切替 Shift+0..9、グレードバイパス、全体表示ズーム、フリーズフレーム、1秒送り、In/Out移動）
    if (isShift && !isCmdOrCtrl && !isAlt) {
        val fastNudge = state.userPreferences.defaultFastNudgeFrames.coerceIn(1, 120).toLong()
        when (event.key) {
            Key.One -> { controller.updateUi { it.copy(showProjectManager = !it.showProjectManager) }; return@onPreviewKeyEvent true }
            Key.Two -> { controller.switchPage(ResolvePage.MEDIA); return@onPreviewKeyEvent true }
            Key.Zero -> { controller.switchPage(ResolvePage.PHOTO); return@onPreviewKeyEvent true }
            Key.Three -> { controller.switchPage(ResolvePage.CUT); return@onPreviewKeyEvent true }
            Key.Four -> { controller.switchPage(ResolvePage.EDIT); return@onPreviewKeyEvent true }
            Key.Five -> { controller.switchPage(ResolvePage.FUSION); return@onPreviewKeyEvent true }
            Key.Six -> { controller.switchPage(ResolvePage.COLOR); return@onPreviewKeyEvent true }
            Key.Seven -> { controller.switchPage(ResolvePage.FAIRLIGHT); return@onPreviewKeyEvent true }
            Key.Eight -> { controller.switchPage(ResolvePage.DELIVER); return@onPreviewKeyEvent true }
            Key.Nine -> { controller.updateUi { it.copy(showProjectSettings = !it.showProjectSettings) }; return@onPreviewKeyEvent true }
            Key.Spacebar -> if (state.currentPage == ResolvePage.FUSION) {
                controller.updateUi { it.copy(showFusionToolSelectPopup = true) }
                return@onPreviewKeyEvent true
            }
            Key.D -> { controller.updateUi { it.copy(bypassColorAndFusion = !it.bypassColorAndFusion) }; return@onPreviewKeyEvent true }
            Key.S -> if (state.currentPage == ResolvePage.COLOR) {
                controller.prependSerialColorNodeBefore()
                return@onPreviewKeyEvent true
            }
            Key.H -> if (state.currentPage == ResolvePage.COLOR) {
                controller.updateUi {
                    val nextOn = !(it.colorHighlightMode != HighlightViewMode.OFF || it.colorHighlightMattePreview)
                    it.copy(
                        colorHighlightMode = if (nextOn) HighlightViewMode.COLOR else HighlightViewMode.OFF,
                        colorHighlightMattePreview = nextOn
                    )
                }
                return@onPreviewKeyEvent true
            }
            Key.Z -> {
                ResolveEditorialActions.handleShiftZFitZoom(state, controller)
                return@onPreviewKeyEvent true
            }
            Key.R -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                ResolveEditorialActions.freezeFrameAtPlayhead(state, controller)
                return@onPreviewKeyEvent true
            }
            Key.C -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                ResolveEditorialActions.toggleRetimeCurve(state, controller)
                return@onPreviewKeyEvent true
            }
            Key.A -> if (state.currentPage != ResolvePage.PHOTO) {
                ResolveEditorialActions.markSelectedClips(state, controller)
                return@onPreviewKeyEvent true
            }
            Key.F -> {
                ResolveEditorialActions.toggleFullPageViewer(state, controller)
                return@onPreviewKeyEvent true
            }
            Key.Backspace, Key.Delete -> {
                ResolveEditorialActions.dispatchPageAwareDelete(
                    state = state,
                    controller = controller,
                    ripple = true,
                    fallbackTimelineDelete = onDeleteSelected
                )
                return@onPreviewKeyEvent true
            }
            Key.DirectionLeft -> if (state.currentPage != ResolvePage.PHOTO) { ResolveEditorialActions.stepOneSecond(state, controller, forward = false); return@onPreviewKeyEvent true }
            Key.DirectionRight -> if (state.currentPage != ResolvePage.PHOTO) { ResolveEditorialActions.stepOneSecond(state, controller, forward = true); return@onPreviewKeyEvent true }
            Key.DirectionUp -> if (state.currentPage != ResolvePage.PHOTO) { ResolveEditorialActions.jumpToMarker(state, controller, next = false); return@onPreviewKeyEvent true }
            Key.DirectionDown -> if (state.currentPage != ResolvePage.PHOTO) { ResolveEditorialActions.jumpToMarker(state, controller, next = true); return@onPreviewKeyEvent true }
            Key.I -> if (state.currentPage != ResolvePage.PHOTO) { ResolveEditorialActions.jumpToMarkIn(state, controller); return@onPreviewKeyEvent true }
            Key.O -> if (state.currentPage != ResolvePage.PHOTO) { ResolveEditorialActions.jumpToMarkOut(state, controller); return@onPreviewKeyEvent true }
            Key.LeftBracket -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) { ResolveEditorialActions.trimStartToPlayhead(state, controller); return@onPreviewKeyEvent true }
            Key.RightBracket -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) { ResolveEditorialActions.trimEndToPlayhead(state, controller); return@onPreviewKeyEvent true }
            Key.Comma -> if (state.currentPage != ResolvePage.PHOTO) { ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, -fastNudge); return@onPreviewKeyEvent true }
            Key.Period -> if (state.currentPage != ResolvePage.PHOTO) { ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, fastNudge); return@onPreviewKeyEvent true }
            Key.Equals -> if (state.currentPage != ResolvePage.PHOTO) {
                controller.updateUi { it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "+") }
                return@onPreviewKeyEvent true
            }
        }
    }

    // 6. Alt + Shift shortcuts
    // 6. Alt + Shift ショートカット（ハイライトマット切替・リファレンスワイプモード巡回・モノラルフォールドダウン）
    if (isAlt && isShift && !isCmdOrCtrl) {
        when (event.key) {
            Key.H -> if (state.currentPage == ResolvePage.COLOR) {
                controller.updateUi {
                    val modes = HighlightViewMode.entries
                    val nextMode = modes[(modes.indexOf(it.colorHighlightMode) + 1) % modes.size]
                    it.copy(
                        colorHighlightMode = nextMode,
                        colorHighlightMattePreview = nextMode != HighlightViewMode.OFF
                    )
                }
                return@onPreviewKeyEvent true
            }
            Key.W -> if (state.currentPage == ResolvePage.COLOR) {
                controller.updateUi {
                    val modes = ReferenceWipeMode.entries
                    val nextMode = modes[(modes.indexOf(it.colorReferenceWipeMode) + 1) % modes.size]
                    it.copy(
                        colorReferenceWipeMode = nextMode,
                        colorReferenceWipeActive = true,
                        colorSplitScreenWipe = true,
                        colorSplitScreenMode = SplitScreenCompareMode.OFF,
                        statusBannerMessage = "Reference Wipe Mode: ${nextMode.label}"
                    )
                }
                return@onPreviewKeyEvent true
            }
            Key.M -> {
                controller.updateUi { it.copy(fairlightMonoFolddown = !it.fairlightMonoFolddown) }
                return@onPreviewKeyEvent true
            }
        }
    }

    // 7. Alt shortcuts (no Ctrl/Cmd, no Shift)
    // 7. Alt 単一キー（カラーノード追加、トラックSolo/Mute、ポスターフレーム解除、サブクリップ作成、上下トラック移動、メモリー読込・マルチカム切替）
    if (isAlt && !isCmdOrCtrl && !isShift) {
        when (event.key) {
            Key.S -> {
                when (state.currentPage) {
                    ResolvePage.COLOR -> { onAddColorSerialNode(); return@onPreviewKeyEvent true }
                    ResolvePage.FAIRLIGHT -> { ResolveEditorialActions.toggleFairlightTrackSolo(state, controller); return@onPreviewKeyEvent true }
                    else -> Unit
                }
            }
            Key.P -> {
                if (state.currentPage == ResolvePage.COLOR) {
                    onAddColorParallelNode()
                    return@onPreviewKeyEvent true
                }
                if (state.currentPage == ResolvePage.MEDIA ||
                    ((state.currentPage == ResolvePage.CUT || state.currentPage == ResolvePage.EDIT) && state.isSourceViewerFocused)
                ) {
                    ResolveEditorialActions.clearSourcePosterFrame(state, controller)
                    return@onPreviewKeyEvent true
                }
            }
            Key.L -> if (state.currentPage == ResolvePage.COLOR) { onAddColorLayerNode(); return@onPreviewKeyEvent true }
            Key.C -> if (state.currentPage == ResolvePage.COLOR) {
                controller.appendSerialColorNodeWithWindow(PowerWindowShape.CIRCLE)
                return@onPreviewKeyEvent true
            }
            Key.Q -> if (state.currentPage == ResolvePage.COLOR) {
                controller.appendSerialColorNodeWithWindow(PowerWindowShape.LINEAR)
                return@onPreviewKeyEvent true
            }
            Key.G -> if (state.currentPage == ResolvePage.COLOR) {
                controller.appendSerialColorNodeWithWindow(PowerWindowShape.GRADIENT)
                return@onPreviewKeyEvent true
            }
            Key.A -> if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                controller.autoColorBalanceActiveClip()
                return@onPreviewKeyEvent true
            }
            Key.O -> {
                if (state.currentPage == ResolvePage.COLOR) {
                    controller.appendColorNodeToActiveClip(ColorNodeType.OUTSIDE_NODE)
                } else if (state.currentPage != ResolvePage.PHOTO) {
                    ResolveEditorialActions.clearMarkOutOnly(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.I -> {
                if (state.currentPage != ResolvePage.PHOTO) {
                    ResolveEditorialActions.clearMarkInOnly(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.Y -> if (state.currentPage == ResolvePage.COLOR) {
                controller.appendColorNodeToActiveClip(ColorNodeType.SPLITTER_COMBINER)
                return@onPreviewKeyEvent true
            }
            Key.K -> if (state.currentPage == ResolvePage.COLOR) {
                controller.appendColorNodeToActiveClip(ColorNodeType.KEY_MIXER)
                return@onPreviewKeyEvent true
            }
            Key.D -> if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                controller.disableAllColorNodesInCurrentStack()
                return@onPreviewKeyEvent true
            }
            Key.W -> if (state.currentPage == ResolvePage.COLOR) {
                controller.updateUi {
                    val nextInv = !it.colorReferenceWipeInvert
                    it.copy(
                        colorReferenceWipeInvert = nextInv,
                        statusBannerMessage = if (nextInv) "Reference Wipe Inverted (Alt+W)" else "Reference Wipe Normal (Alt+W)"
                    )
                }
                return@onPreviewKeyEvent true
            }
            Key.X -> { if (state.currentPage != ResolvePage.PHOTO) controller.clearMarkInOut(); return@onPreviewKeyEvent true }
            Key.B -> { if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.createSubclipFromSourceInOut(state, controller); return@onPreviewKeyEvent true }
            Key.M -> {
                if (state.currentPage == ResolvePage.FAIRLIGHT) {
                    ResolveEditorialActions.toggleFairlightTrackMute(state, controller)
                } else if (state.currentPage != ResolvePage.PHOTO) {
                    ResolveEditorialActions.deleteMarkerAtPlayhead(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.V -> { if (state.currentPage != ResolvePage.DELIVER) controller.updateUi { it.copy(showPasteAttributesDialog = true) }; return@onPreviewKeyEvent true }
            Key.Backslash -> { if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.joinAdjacentSplitClips(state, controller); return@onPreviewKeyEvent true }
            Key.N -> { controller.updateUi { it.copy(showNewTimelineDialog = true) }; return@onPreviewKeyEvent true }
            Key.F -> {
                ResolveEditorialActions.toggleEnhancedViewer(state, controller)
                return@onPreviewKeyEvent true
            }
            Key.DirectionUp -> if (state.currentPage in setOf(ResolvePage.CUT, ResolvePage.EDIT, ResolvePage.FAIRLIGHT)) {
                ResolveEditorialActions.moveSelectedClipsVertical(state, controller, up = true)
                return@onPreviewKeyEvent true
            }
            Key.DirectionDown -> if (state.currentPage in setOf(ResolvePage.CUT, ResolvePage.EDIT, ResolvePage.FAIRLIGHT)) {
                ResolveEditorialActions.moveSelectedClipsVertical(state, controller, up = false)
                return@onPreviewKeyEvent true
            }
            Key.One, Key.NumPad1 -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.loadColorMemory("A")
                    return@onPreviewKeyEvent true
                }
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 1, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Two, Key.NumPad2 -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.loadColorMemory("B")
                    return@onPreviewKeyEvent true
                }
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 2, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Three, Key.NumPad3 -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.loadColorMemory("C")
                    return@onPreviewKeyEvent true
                }
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 3, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Four, Key.NumPad4 -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.loadColorMemory("D")
                    return@onPreviewKeyEvent true
                }
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 4, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Five, Key.NumPad5 -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.loadColorMemory("E")
                    return@onPreviewKeyEvent true
                }
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 5, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Six, Key.NumPad6 -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.loadColorMemory("F")
                    return@onPreviewKeyEvent true
                }
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 6, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Seven, Key.NumPad7 -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.loadColorMemory("G")
                    return@onPreviewKeyEvent true
                }
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 7, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Eight, Key.NumPad8 -> {
                if (state.currentPage == ResolvePage.COLOR || state.currentPage == ResolvePage.PHOTO) {
                    controller.loadColorMemory("H")
                    return@onPreviewKeyEvent true
                }
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 8, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
            Key.Nine, Key.NumPad9 -> {
                if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) &&
                    ResolveEditorialActions.isMulticamContextActive(state)
                ) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(state, controller, 9, cutAtPlayhead = false)
                    return@onPreviewKeyEvent true
                }
            }
        }
    }

    // 8. Unmodified single-key NLE transport, trim, mark, Photo ratings & Multicam angles
    // 8. 修飾なし単一キー（プリンターライト、数字キー評価/ビューア割当/マルチカムカット、J/K/Lトランスポート、A/T/W/Bモード、V/U/Eトリム）
    if (!isCmdOrCtrl && !isAlt && !isShift) {
        if (state.currentPage == ResolvePage.COLOR && state.colorPrinterLightsHotkeysEnabled) {
            when (event.key) {
                Key.NumPadAdd -> { controller.triggerPrinterLightHotkey("Master", +1f); return@onPreviewKeyEvent true }
                Key.NumPadSubtract -> { controller.triggerPrinterLightHotkey("Master", -1f); return@onPreviewKeyEvent true }
                Key.NumPad7 -> { controller.triggerPrinterLightHotkey("Red", +1f); return@onPreviewKeyEvent true }
                Key.NumPad4 -> { controller.triggerPrinterLightHotkey("Red", -1f); return@onPreviewKeyEvent true }
                Key.NumPad8 -> { controller.triggerPrinterLightHotkey("Green", +1f); return@onPreviewKeyEvent true }
                Key.NumPad5 -> { controller.triggerPrinterLightHotkey("Green", -1f); return@onPreviewKeyEvent true }
                Key.NumPad9 -> { controller.triggerPrinterLightHotkey("Blue", +1f); return@onPreviewKeyEvent true }
                Key.NumPad6 -> { controller.triggerPrinterLightHotkey("Blue", -1f); return@onPreviewKeyEvent true }
                Key.NumPad1 -> { controller.triggerPrinterLightHotkey("Cyan", +1f); return@onPreviewKeyEvent true }
                Key.NumPad0 -> { controller.triggerPrinterLightHotkey("Cyan", -1f); return@onPreviewKeyEvent true }
                Key.NumPad2 -> { controller.triggerPrinterLightHotkey("Magenta", +1f); return@onPreviewKeyEvent true }
                Key.NumPadDot -> { controller.triggerPrinterLightHotkey("Magenta", -1f); return@onPreviewKeyEvent true }
                Key.NumPad3 -> { controller.triggerPrinterLightHotkey("Yellow", +1f); return@onPreviewKeyEvent true }
                Key.NumPadEnter -> { controller.triggerPrinterLightHotkey("Yellow", -1f); return@onPreviewKeyEvent true }
                Key.NumPadDivide -> {
                    controller.updateUi {
                        val (nextScale, label) = when {
                            it.colorPrinterLightStepScale > 0.75f -> 0.5f to "Half (0.5)"
                            it.colorPrinterLightStepScale > 0.35f -> 0.25f to "Quarter (0.25)"
                            else -> 1.0f to "Full (1.0)"
                        }
                        it.copy(
                            colorPrinterLightStepScale = nextScale,
                            statusBannerMessage = "Printer Lights Step: $label"
                        )
                    }
                    return@onPreviewKeyEvent true
                }
            }
        }

        // Photo Page 0..5 star ratings, Fusion 1..2 viewer assignment, OR Cut/Edit Multicam 1..9 angle switch/cut!
        val numberKey = when (event.key) {
            Key.Zero, Key.NumPad0 -> 0
            Key.One, Key.NumPad1 -> 1
            Key.Two, Key.NumPad2 -> 2
            Key.Three, Key.NumPad3 -> 3
            Key.Four, Key.NumPad4 -> 4
            Key.Five, Key.NumPad5 -> 5
            Key.Six, Key.NumPad6 -> 6
            Key.Seven, Key.NumPad7 -> 7
            Key.Eight, Key.NumPad8 -> 8
            Key.Nine, Key.NumPad9 -> 9
            else -> null
        }
        if (numberKey != null) {
            if (state.currentPage == ResolvePage.PHOTO && numberKey in 0..5) {
                ResolveEditorialActions.setPhotoRatingOrCull(state, controller, stars = numberKey)
                return@onPreviewKeyEvent true
            }
            if (state.currentPage == ResolvePage.FUSION && (numberKey == 1 || numberKey == 2)) {
                ResolveEditorialActions.toggleFusionViewerAssignment(state, controller, viewerSlot = numberKey)
                return@onPreviewKeyEvent true
            }
            if ((state.currentPage == ResolvePage.EDIT || state.currentPage == ResolvePage.CUT) && numberKey in 1..9) {
                if (ResolveEditorialActions.isMulticamContextActive(state)) {
                    ResolveEditorialActions.switchOrCutMulticamAngle(
                        state = state,
                        controller = controller,
                        angleNumber1Based = numberKey,
                        cutAtPlayhead = true
                    )
                    return@onPreviewKeyEvent true
                }
            }
        }

        when (event.key) {
            Key.Equals -> {
                if (state.currentPage == ResolvePage.COLOR) {
                    controller.applyGradeFromClipsPrior(1)
                } else {
                    controller.updateUi { it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "") }
                }
                return@onPreviewKeyEvent true
            }
            Key.Plus, Key.NumPadAdd -> {
                controller.updateUi { it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "+") }
                return@onPreviewKeyEvent true
            }
            Key.Minus -> {
                if (state.currentPage == ResolvePage.COLOR) {
                    controller.applyGradeFromClipsPrior(2)
                } else {
                    controller.updateUi { it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "-") }
                }
                return@onPreviewKeyEvent true
            }
            Key.NumPadSubtract -> {
                controller.updateUi { it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "-") }
                return@onPreviewKeyEvent true
            }
            Key.Spacebar -> { controller.togglePlayPause(); return@onPreviewKeyEvent true }
            Key.Tab, Key.Q -> { controller.toggleEditViewerFocus(); return@onPreviewKeyEvent true }
            Key.J -> { controller.shuttleReverseJ(); return@onPreviewKeyEvent true }
            Key.K -> { controller.shuttleStopK(); return@onPreviewKeyEvent true }
            Key.L -> { controller.shuttleForwardL(); return@onPreviewKeyEvent true }
            Key.I -> { controller.markIn(); return@onPreviewKeyEvent true }
            Key.O -> { controller.markOut(); return@onPreviewKeyEvent true }
            Key.F -> if (state.currentPage in setOf(ResolvePage.CUT, ResolvePage.EDIT, ResolvePage.FAIRLIGHT, ResolvePage.COLOR)) {
                ResolveEditorialActions.matchFrameAtPlayhead(state, controller)
                return@onPreviewKeyEvent true
            }
            Key.R -> {
                when (state.currentPage) {
                    ResolvePage.FAIRLIGHT -> {
                        controller.updateUi { it.copy(fairlightActiveTool = "Range") }
                        return@onPreviewKeyEvent true
                    }
                    ResolvePage.EDIT, ResolvePage.CUT -> {
                        controller.updateUi { it.copy(showChangeClipSpeedModal = true) }
                        return@onPreviewKeyEvent true
                    }
                    ResolvePage.DELIVER -> return@onPreviewKeyEvent true
                    else -> Unit
                }
            }
            Key.X -> {
                if (state.currentPage == ResolvePage.PHOTO) {
                    ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.REJECT)
                } else {
                    ResolveEditorialActions.markClipAtPlayhead(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.P -> {
                when (state.currentPage) {
                    ResolvePage.PHOTO -> {
                        ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.PICK)
                        return@onPreviewKeyEvent true
                    }
                    ResolvePage.FAIRLIGHT -> {
                        controller.updateUi { it.copy(fairlightActiveTool = "Pencil") }
                        return@onPreviewKeyEvent true
                    }
                    else -> Unit
                }
            }
            Key.A -> {
                when (state.currentPage) {
                    ResolvePage.FAIRLIGHT -> controller.updateUi { it.copy(fairlightActiveTool = "Pointer") }
                    ResolvePage.DELIVER, ResolvePage.PHOTO -> Unit
                    else -> controller.updateUi { it.copy(editToolMode = EditToolMode.SELECTION) }
                }
                return@onPreviewKeyEvent true
            }
            Key.T -> {
                if (state.currentPage != ResolvePage.DELIVER &&
                    state.currentPage != ResolvePage.PHOTO &&
                    state.currentPage != ResolvePage.FAIRLIGHT
                ) {
                    controller.updateUi { it.copy(editToolMode = EditToolMode.TRIM) }
                }
                return@onPreviewKeyEvent true
            }
            Key.W -> {
                when (state.currentPage) {
                    ResolvePage.FAIRLIGHT -> controller.updateUi { it.copy(fairlightActiveTool = "Edit") }
                    ResolvePage.DELIVER, ResolvePage.PHOTO -> Unit
                    else -> controller.updateUi { it.copy(editToolMode = EditToolMode.DYNAMIC_TRIM) }
                }
                return@onPreviewKeyEvent true
            }
            Key.B -> {
                when (state.currentPage) {
                    ResolvePage.FAIRLIGHT -> controller.updateUi { it.copy(fairlightActiveTool = "Blade") }
                    ResolvePage.DELIVER, ResolvePage.PHOTO -> Unit
                    else -> controller.updateUi { it.copy(editToolMode = EditToolMode.BLADE) }
                }
                return@onPreviewKeyEvent true
            }
            Key.V -> {
                if (state.currentPage != ResolvePage.DELIVER && state.currentPage != ResolvePage.PHOTO) {
                    ResolveEditorialActions.selectNearestEditPoint(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.U -> {
                when (state.currentPage) {
                    ResolvePage.PHOTO -> ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.NEUTRAL)
                    ResolvePage.DELIVER -> Unit
                    else -> ResolveEditorialActions.toggleRollRippleMode(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.E -> {
                when (state.currentPage) {
                    ResolvePage.COLOR -> ResolveEditorialActions.extractCurrentColorNode(state, controller)
                    ResolvePage.DELIVER, ResolvePage.PHOTO -> Unit
                    else -> ResolveEditorialActions.extendEditToPlayhead(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.D -> {
                if (state.currentPage != ResolvePage.DELIVER && state.currentPage != ResolvePage.PHOTO) {
                    ResolveEditorialActions.toggleSelectedClipsEnabled(state, controller)
                }
                return@onPreviewKeyEvent true
            }
            Key.N -> { controller.updateUi { it.copy(editSnappingEnabled = !it.editSnappingEnabled) }; return@onPreviewKeyEvent true }
            Key.M -> {
                ResolveEditorialActions.handleMarkerShortcutM(state, controller, onAddMarkerAtPlayhead)
                return@onPreviewKeyEvent true
            }
            Key.Comma -> { ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, -1L); return@onPreviewKeyEvent true }
            Key.Period -> { ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, 1L); return@onPreviewKeyEvent true }
            Key.Semicolon -> { ResolveEditorialActions.jumpToClipBoundary(state, controller, next = false); return@onPreviewKeyEvent true }
            Key.Apostrophe -> { ResolveEditorialActions.jumpToClipBoundary(state, controller, next = true); return@onPreviewKeyEvent true }
            Key.LeftBracket -> { ResolveEditorialActions.jumpToKeyframe(state, controller, next = false); return@onPreviewKeyEvent true }
            Key.RightBracket -> { ResolveEditorialActions.jumpToKeyframe(state, controller, next = true); return@onPreviewKeyEvent true }
            Key.Delete -> {
                ResolveEditorialActions.dispatchPageAwareDelete(
                    state = state,
                    controller = controller,
                    ripple = true,
                    fallbackTimelineDelete = onDeleteSelected
                )
                return@onPreviewKeyEvent true
            }
            Key.Backspace -> {
                ResolveEditorialActions.dispatchPageAwareDelete(
                    state = state,
                    controller = controller,
                    ripple = false,
                    fallbackTimelineDelete = onDeleteSelected
                )
                return@onPreviewKeyEvent true
            }
            Key.DirectionLeft -> { controller.stepFrames(-1L); return@onPreviewKeyEvent true }
            Key.DirectionRight -> { controller.stepFrames(1L); return@onPreviewKeyEvent true }
            Key.DirectionUp -> { controller.jumpPrevEditPoint(); return@onPreviewKeyEvent true }
            Key.DirectionDown -> { controller.jumpNextEditPoint(); return@onPreviewKeyEvent true }
            Key.MoveHome -> { controller.seekTimelineFrame(0L); return@onPreviewKeyEvent true }
            Key.MoveEnd -> {
                val endFrame = state.activeProject.activeTimeline?.durationFrames ?: 0L
                controller.seekTimelineFrame(endFrame)
                return@onPreviewKeyEvent true
            }
        }
    }

    false
}
