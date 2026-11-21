package io.github.bookcut.studio.core.input

import androidx.compose.ui.input.key.*
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.core.state.ReferenceWipeMode
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.state.SplitScreenCompareMode

/**
 * Command catalog, NLE keymap preset definitions, key-event chord normalization, and command-ID
 * router for BookCut Studio's keyboard & menu input subsystem.
 *
 * ### Architectural Role (English)
 * - Defines [ResolveKeyCommandDef], the canonical metadata record binding a stable semantic command ID
 *   (e.g., `"edit.split_clip"`, `"color.add_serial"`) to default key chords across four industry NLE
 *   presets (`"Studio Default"`, `"Final Cut Pro"`, `"Premiere Pro"`, `"Avid Media Composer"`), while
 *   retaining backward-compatible resolution for legacy persisted default preset identifiers.
 * - Exposes [ResolveCommandCatalog], consumed by [resolveHardwareShortcuts], the top-bar menu chrome
 *   (`ResolveGlobalChrome`), and `KeyboardCustomizationDialog` to format live [KeyEvent] presses into
 *   canonical `"Ctrl+Alt+Shift+<Token>"` strings and resolve user overrides (`customKeymapOverrides`).
 * - Implements [dispatchCommandId], routing resolved command IDs to [ResolveController] and
 *   [ResolveEditorialActions] with strict page-isolation guards (preventing hidden timeline edits while
 *   working on the `PHOTO` or `DELIVER` pages).
 *
 * ### アーキテクチャ上の役割（日本語）
 * - **BookCut Studio** のハードウェアキーボード処理（[resolveHardwareShortcuts]）、上部グローバルメニュー
 *   （`ResolveGlobalChrome`）、およびショートカットカスタマイズ画面（`KeyboardCustomizationDialog`）で共有される
 *   コマンドカタログとプリセット解決基盤を提供します。
 * - [ResolveKeyCommandDef] により、`Application` / `Edit` / `Trim` / `Mark` / `Playback` / `Color` /
 *   `VFX` / `Audio` の8カテゴリにわたる全コマンドIDと4種のNLEキーマッププリセット（`"Studio Default"` 等、
 *   および保存済み設定との互換性を保つ旧プリセット別名）を一元管理します。
 * - [ResolveCommandCatalog.formatKeyEventToChord] が物理キー入力を正規化されたコード文字列
 *   （`"Ctrl+Alt+Shift+<Key>"` 順）へ変換し、[dispatchCommandId] が現在のページ状態に応じた安全ガード
 *   （`PHOTO` や `DELIVER` ページ表示中に裏側のタイムラインを誤編集しない保護など）を適用して実行します。
 */

/**
 * Canonical keyboard command definition shared by [resolveHardwareShortcuts],
 * `ResolveGlobalChrome`, and `KeyboardCustomizationDialog`.
 *
 * ハードウェアショートカット、グローバルメニュー、およびキー割り当てダイアログ間で共有される
 * 正規キーボードコマンド定義データクラスです。
 */
data class ResolveKeyCommandDef(
    val id: String,
    val category: String,
    val label: String,
    val resolveChord: String,
    val fcpChord: String = resolveChord,
    val premiereChord: String = resolveChord,
    val avidChord: String = resolveChord
) {
    /**
     * Resolves the built-in chord for [preset], supporting both `"Studio Default"` and legacy
     * persisted preset identifiers via the default branch.
     *
     * 指定されたキーマッププリセット名に対応する標準ショートカット文字列を返します。
     */
    fun defaultChordForPreset(preset: String): String = when (preset) {
        "Studio Default", "DaVinci Resolve" -> resolveChord
        "Final Cut Pro" -> fcpChord
        "Premiere Pro" -> premiereChord
        "Avid Media Composer" -> avidChord
        else -> resolveChord
    }
}

/**
 * Central registry of NLE keyboard presets, command categories, default bindings, and
 * [KeyEvent]-to-chord formatting utilities.
 *
 * 全NLEキーマッププリセット、コマンドカテゴリ、標準ショートカット一覧、および
 * [KeyEvent] から正規化コード文字列への変換ユーティリティを提供するシングルトンカタログです。
 */
object ResolveCommandCatalog {
    /**
     * User-selectable NLE keyboard layout presets shown in Keyboard Customization.
     * キーボードカスタマイズ画面で選択可能なNLEキーマッププリセット一覧。
     */
    val presets: List<String> = listOf(
        "Studio Default",
        "Final Cut Pro",
        "Premiere Pro",
        "Avid Media Composer"
    )

    /**
     * Functional command groups used to organize menus and shortcut tables.
     * メニューおよびショートカット一覧の分類に使用する8つの機能カテゴリ。
     */
    val categories: List<String> = listOf(
        "Application",
        "Edit",
        "Trim",
        "Mark",
        "Playback",
        "Color",
        "VFX",
        "Audio"
    )

    val allCommands: List<ResolveKeyCommandDef> = listOf(
        // Application
        ResolveKeyCommandDef("app.preferences", "Application", "Preferences...", "Ctrl+,"),
        ResolveKeyCommandDef("app.keyboard_customization", "Application", "Keyboard Customization...", "Ctrl+Alt+K", fcpChord = "Ctrl+Alt+K", premiereChord = "Ctrl+Alt+K", avidChord = "Ctrl+Alt+K"),
        ResolveKeyCommandDef("app.project_manager", "Application", "Project Manager...", "Shift+1"),
        ResolveKeyCommandDef("app.project_settings", "Application", "Project Settings...", "Shift+9"),
        ResolveKeyCommandDef("app.save_project", "Application", "Save Project", "Ctrl+S"),
        ResolveKeyCommandDef("app.save_project_as", "Application", "Save Project As...", "Ctrl+Shift+S"),
        ResolveKeyCommandDef("app.new_timeline", "Application", "New Timeline...", "Ctrl+N"),
        ResolveKeyCommandDef("app.new_bin", "Application", "New Bin", "Ctrl+Shift+N"),
        ResolveKeyCommandDef("app.import_media", "Application", "Import Media...", "Ctrl+I"),
        ResolveKeyCommandDef("app.import_timeline", "Application", "Import Timeline...", "Ctrl+Shift+I"),
        ResolveKeyCommandDef("app.quick_export", "Application", "Quick Export...", "Ctrl+E", premiereChord = "Ctrl+M"),
        ResolveKeyCommandDef("app.full_page_viewer", "Application", "Full Page Viewer", "Shift+F"),
        ResolveKeyCommandDef("app.enhanced_viewer", "Application", "Enhanced Viewer", "Alt+F"),
        ResolveKeyCommandDef("app.cinema_viewer", "Application", "Cinema Viewer", "Ctrl+F", premiereChord = "Ctrl+`"),
        ResolveKeyCommandDef("app.video_scopes", "Application", "Video Scopes", "Ctrl+Shift+W"),
        ResolveKeyCommandDef("app.active_panel", "Application", "Active Panel Selection", "Tab"),
        ResolveKeyCommandDef("workspace.toggleSourceTimelineViewer", "Application", "Source/Timeline Viewer", "Q"),
        ResolveKeyCommandDef("app.page_media", "Application", "Switch to Media Page", "Shift+2"),
        ResolveKeyCommandDef("app.page_photo", "Application", "Switch to Photo Page", "Shift+0"),
        ResolveKeyCommandDef("app.page_cut", "Application", "Switch to Cut Page", "Shift+3"),
        ResolveKeyCommandDef("app.page_edit", "Application", "Switch to Edit Page", "Shift+4"),
        ResolveKeyCommandDef("app.page_fusion", "Application", "Switch to VFX Page", "Shift+5"),
        ResolveKeyCommandDef("app.page_color", "Application", "Switch to Color Page", "Shift+6"),
        ResolveKeyCommandDef("app.page_fairlight", "Application", "Switch to Audio Page", "Shift+7"),
        ResolveKeyCommandDef("app.page_deliver", "Application", "Switch to Deliver Page", "Shift+8"),

        // Edit
        ResolveKeyCommandDef("edit.undo", "Edit", "Undo", "Ctrl+Z"),
        ResolveKeyCommandDef("edit.redo", "Edit", "Redo", "Ctrl+Shift+Z"),
        ResolveKeyCommandDef("edit.cut", "Edit", "Cut", "Ctrl+X"),
        ResolveKeyCommandDef("edit.copy", "Edit", "Copy", "Ctrl+C"),
        ResolveKeyCommandDef("edit.paste", "Edit", "Paste", "Ctrl+V"),
        ResolveKeyCommandDef("edit.paste_insert", "Edit", "Paste Insert", "Ctrl+Shift+V"),
        ResolveKeyCommandDef("edit.paste_attributes", "Edit", "Paste Attributes...", "Alt+V", fcpChord = "Ctrl+Shift+V", premiereChord = "Ctrl+Alt+V"),
        ResolveKeyCommandDef("edit.ripple_cut", "Edit", "Ripple Cut", "Ctrl+Shift+X"),
        ResolveKeyCommandDef("edit.insert", "Edit", "Insert", "F9"),
        ResolveKeyCommandDef("edit.overwrite", "Edit", "Overwrite", "F10"),
        ResolveKeyCommandDef("edit.rippleOverwrite", "Edit", "Ripple Overwrite", "Shift+F10"),
        ResolveKeyCommandDef("edit.replace", "Edit", "Replace", "F11"),
        ResolveKeyCommandDef("edit.fitToFill", "Edit", "Fit to Fill", "Shift+F11"),
        ResolveKeyCommandDef("edit.placeOnTop", "Edit", "Place on Top", "F12"),
        ResolveKeyCommandDef("edit.appendAtEnd", "Edit", "Append at End", "Shift+F12"),
        ResolveKeyCommandDef("edit.delete", "Edit", "Delete Selected", "Backspace"),
        ResolveKeyCommandDef("edit.ripple_delete", "Edit", "Ripple Delete", "Shift+Backspace"),
        ResolveKeyCommandDef("edit.select_all", "Edit", "Select All", "Ctrl+A"),
        ResolveKeyCommandDef("edit.deselect_all", "Edit", "Deselect All", "Ctrl+Shift+A"),
        ResolveKeyCommandDef("edit.split_clip", "Edit", "Split Clip", "Ctrl+\\", fcpChord = "Ctrl+B", premiereChord = "Ctrl+K", avidChord = "H"),
        ResolveKeyCommandDef("edit.join_clip", "Edit", "Join Clip", "Alt+\\"),
        ResolveKeyCommandDef("edit.add_transition", "Edit", "Add Transition", "Ctrl+T", fcpChord = "Ctrl+T", premiereChord = "Ctrl+D", avidChord = "\\"),
        ResolveKeyCommandDef("edit.change_clip_speed", "Edit", "Change Clip Speed...", "R", fcpChord = "Ctrl+J", premiereChord = "Ctrl+R"),
        ResolveKeyCommandDef("edit.change_clip_duration", "Edit", "Change Clip Duration...", "Ctrl+D", premiereChord = "Ctrl+Shift+D"),
        ResolveKeyCommandDef("edit.move_clips_up", "Edit", "Move Clips Up", "Alt+Up"),
        ResolveKeyCommandDef("edit.move_clips_down", "Edit", "Move Clips Down", "Alt+Down"),
        ResolveKeyCommandDef("edit.retime_controls", "Edit", "Retime Controls", "Ctrl+R"),
        ResolveKeyCommandDef("edit.retime_curve", "Edit", "Retime Curve", "Shift+C"),
        ResolveKeyCommandDef("edit.freeze_frame", "Edit", "Freeze Frame", "Shift+R", fcpChord = "Alt+F"),
        ResolveKeyCommandDef("edit.swap_clip_left", "Edit", "Swap Clips Towards Left", "Ctrl+Shift+,"),
        ResolveKeyCommandDef("edit.swap_clip_right", "Edit", "Swap Clips Towards Right", "Ctrl+Shift+."),
        ResolveKeyCommandDef("edit.enable_clip", "Edit", "Enable Clip", "D", fcpChord = "V", premiereChord = "Shift+E"),
        ResolveKeyCommandDef("edit.link_clips", "Edit", "Link Clips", "Ctrl+Alt+L", premiereChord = "Ctrl+L"),
        ResolveKeyCommandDef("edit.linked_selection", "Edit", "Linked Selection", "Ctrl+Shift+L"),
        ResolveKeyCommandDef("edit.snapping", "Edit", "Snapping", "N", premiereChord = "S"),

        // Trim
        ResolveKeyCommandDef("trim.selection_mode", "Trim", "Selection Mode", "A", fcpChord = "A", premiereChord = "V", avidChord = "F8"),
        ResolveKeyCommandDef("trim.trim_mode", "Trim", "Trim Edit Mode", "T", fcpChord = "T", premiereChord = "B", avidChord = "U"),
        ResolveKeyCommandDef("trim.dynamic_trim", "Trim", "Dynamic Trim Mode", "W"),
        ResolveKeyCommandDef("trim.blade_mode", "Trim", "Blade Edit Mode", "B", fcpChord = "B", premiereChord = "C", avidChord = "H"),
        ResolveKeyCommandDef("trim.select_nearest_edit", "Trim", "Select Nearest Edit Point", "V"),
        ResolveKeyCommandDef("trim.toggle_roll_ripple", "Trim", "Toggle Roll / Ripple", "U"),
        ResolveKeyCommandDef("trim.extend_edit", "Trim", "Extend Edit", "E"),
        ResolveKeyCommandDef("trim.nudge_left", "Trim", "Nudge One Frame Left", ","),
        ResolveKeyCommandDef("trim.nudge_right", "Trim", "Nudge One Frame Right", "."),
        ResolveKeyCommandDef("trim.nudge_multiframe_left", "Trim", "Nudge Multiframe Left", "Shift+,"),
        ResolveKeyCommandDef("trim.nudge_multiframe_right", "Trim", "Nudge Multiframe Right", "Shift+."),
        ResolveKeyCommandDef("trim.start_to_playhead", "Trim", "Trim Start to Playhead", "Shift+[", fcpChord = "Alt+[", premiereChord = "Q"),
        ResolveKeyCommandDef("trim.end_to_playhead", "Trim", "Trim End to Playhead", "Shift+]", fcpChord = "Alt+]", premiereChord = "W"),
        ResolveKeyCommandDef("trim.ripple_start_to_playhead", "Trim", "Ripple Start to Playhead", "Ctrl+Shift+["),
        ResolveKeyCommandDef("trim.ripple_end_to_playhead", "Trim", "Ripple End to Playhead", "Ctrl+Shift+]"),
        ResolveKeyCommandDef("trim.fade_in_playhead", "Trim", "Fade In to Playhead", "Ctrl+Alt+D"),
        ResolveKeyCommandDef("trim.fade_out_playhead", "Trim", "Fade Out to Playhead", "Ctrl+Alt+G"),

        // Mark
        ResolveKeyCommandDef("mark.in", "Mark", "Mark In", "I"),
        ResolveKeyCommandDef("mark.out", "Mark", "Mark Out", "O"),
        ResolveKeyCommandDef("mark.clip", "Mark", "Mark Clip", "X", fcpChord = "X", premiereChord = "X", avidChord = "T"),
        ResolveKeyCommandDef("mark.selected", "Mark", "Mark Selected", "Shift+A"),
        ResolveKeyCommandDef("mark.match_frame", "Mark", "Match Frame", "F"),
        ResolveKeyCommandDef("mark.clear_in", "Mark", "Clear In", "Alt+I"),
        ResolveKeyCommandDef("mark.clear_out", "Mark", "Clear Out", "Alt+O"),
        ResolveKeyCommandDef("mark.clear_in_out", "Mark", "Clear In and Out", "Alt+X"),
        ResolveKeyCommandDef("mark.create_subclip", "Mark", "Create Subclip", "Alt+B", premiereChord = "Ctrl+U"),
        ResolveKeyCommandDef("mark.add_marker", "Mark", "Add Marker", "M"),
        ResolveKeyCommandDef("mark.modify_marker", "Mark", "Modify Marker...", "Ctrl+M"),
        ResolveKeyCommandDef("mark.delete_marker", "Mark", "Delete Marker at Playhead", "Alt+M"),

        // Playback
        ResolveKeyCommandDef("playback.play_stop", "Playback", "Play / Stop", "Space"),
        ResolveKeyCommandDef("playback.reverse", "Playback", "Play Reverse", "J"),
        ResolveKeyCommandDef("playback.stop", "Playback", "Stop", "K"),
        ResolveKeyCommandDef("playback.forward", "Playback", "Play Forward", "L"),
        ResolveKeyCommandDef("playback.loop", "Playback", "Loop Playback", "Ctrl+/"),
        ResolveKeyCommandDef("playback.step_back_1s", "Playback", "Step One Second Reverse", "Shift+Left"),
        ResolveKeyCommandDef("playback.step_fwd_1s", "Playback", "Step One Second Forward", "Shift+Right"),
        ResolveKeyCommandDef("playback.goto_tc", "Playback", "Go To Timecode...", "="),
        ResolveKeyCommandDef("playback.prev_clip", "Playback", "Previous Clip", ";"),
        ResolveKeyCommandDef("playback.next_clip", "Playback", "Next Clip", "'"),
        ResolveKeyCommandDef("playback.goto_in", "Playback", "Go To In", "Shift+I", avidChord = "Q"),
        ResolveKeyCommandDef("playback.goto_out", "Playback", "Go To Out", "Shift+O"),
        ResolveKeyCommandDef("playback.prev_marker", "Playback", "Previous Marker", "Shift+Up"),
        ResolveKeyCommandDef("playback.next_marker", "Playback", "Next Marker", "Shift+Down"),
        ResolveKeyCommandDef("playback.zoom_to_fit", "Playback", "Zoom to Fit", "Shift+Z"),
        ResolveKeyCommandDef("playback.bypass_grades", "Playback", "Bypass Color and VFX", "Shift+D"),

        // Color
        ResolveKeyCommandDef("color.add_serial", "Color", "Add Serial Node", "Alt+S"),
        ResolveKeyCommandDef("color.add_serial_before", "Color", "Add Serial Node Before", "Shift+S"),
        ResolveKeyCommandDef("color.add_parallel", "Color", "Add Parallel Node", "Alt+P"),
        ResolveKeyCommandDef("color.add_layer", "Color", "Add Layer Node", "Alt+L"),
        ResolveKeyCommandDef("color.add_outside", "Color", "Add Outside Node", "Alt+O"),
        ResolveKeyCommandDef("color.add_splitter", "Color", "Add Splitter Combiner", "Alt+Y"),
        ResolveKeyCommandDef("color.add_window_circle", "Color", "Add Serial Node + CPW", "Alt+C"),
        ResolveKeyCommandDef("color.add_window_linear", "Color", "Add Serial Node + LPW", "Alt+Q"),
        ResolveKeyCommandDef("color.add_window_gradient", "Color", "Add Serial Node + PCW", "Alt+G"),
        ResolveKeyCommandDef("color.auto_color", "Color", "Auto Color", "Alt+A"),
        ResolveKeyCommandDef("color.extract_node", "Color", "Extract Current Node", "E"),
        ResolveKeyCommandDef("color.toggle_node", "Color", "Toggle Node Enable", "Ctrl+D"),
        ResolveKeyCommandDef("color.disable_all_nodes", "Color", "Disable All Nodes", "Alt+D"),
        ResolveKeyCommandDef("color.grab_still", "Color", "Grab Still", "Ctrl+Alt+G"),
        ResolveKeyCommandDef("color.play_still", "Color", "Play Still", "Ctrl+W"),
        ResolveKeyCommandDef("color.invert_wipe", "Color", "Invert Wipe", "Alt+W"),
        ResolveKeyCommandDef("color.cycle_wipe_mode", "Color", "Cycle Wipe Mode", "Alt+Shift+W"),
        ResolveKeyCommandDef("color.highlight", "Color", "Highlight Matte", "Shift+H"),
        ResolveKeyCommandDef("color.add_version", "Color", "Add Version", "Ctrl+Y"),
        ResolveKeyCommandDef("color.prev_version", "Color", "Previous Version", "Ctrl+B"),
        ResolveKeyCommandDef("color.next_version", "Color", "Next Version", "Ctrl+N"),
        ResolveKeyCommandDef("color.apply_one_prior", "Color", "Apply Grade From One Clip Prior", "="),
        ResolveKeyCommandDef("color.apply_two_prior", "Color", "Apply Grade From Two Clips Prior", "-"),
        ResolveKeyCommandDef("color.save_memory_a", "Color", "Save Memory A", "Ctrl+1"),
        ResolveKeyCommandDef("color.save_memory_b", "Color", "Save Memory B", "Ctrl+2"),
        ResolveKeyCommandDef("color.save_memory_c", "Color", "Save Memory C", "Ctrl+3"),
        ResolveKeyCommandDef("color.save_memory_d", "Color", "Save Memory D", "Ctrl+4"),
        ResolveKeyCommandDef("color.save_memory_e", "Color", "Save Memory E", "Ctrl+5"),
        ResolveKeyCommandDef("color.save_memory_f", "Color", "Save Memory F", "Ctrl+6"),
        ResolveKeyCommandDef("color.save_memory_g", "Color", "Save Memory G", "Ctrl+7"),
        ResolveKeyCommandDef("color.save_memory_h", "Color", "Save Memory H", "Ctrl+8"),
        ResolveKeyCommandDef("color.load_memory_a", "Color", "Load Memory A", "Alt+1"),
        ResolveKeyCommandDef("color.load_memory_b", "Color", "Load Memory B", "Alt+2"),
        ResolveKeyCommandDef("color.load_memory_c", "Color", "Load Memory C", "Alt+3"),
        ResolveKeyCommandDef("color.load_memory_d", "Color", "Load Memory D", "Alt+4"),
        ResolveKeyCommandDef("color.load_memory_e", "Color", "Load Memory E", "Alt+5"),
        ResolveKeyCommandDef("color.load_memory_f", "Color", "Load Memory F", "Alt+6"),
        ResolveKeyCommandDef("color.load_memory_g", "Color", "Load Memory G", "Alt+7"),
        ResolveKeyCommandDef("color.load_memory_h", "Color", "Load Memory H", "Alt+8"),
        ResolveKeyCommandDef("color.reset_all", "Color", "Reset All Grades and Nodes", "Ctrl+Home"),

        // VFX
        ResolveKeyCommandDef("fusion.select_tool", "VFX", "Select Tool...", "Shift+Space"),
        ResolveKeyCommandDef("fusion.pass_through", "VFX", "Pass Through Selected Node", "Ctrl+P"),

        // Audio
        ResolveKeyCommandDef("fairlight.automation_toggle", "Audio", "Toggle Automation Follows Edit", "Ctrl+Alt+A"),
        ResolveKeyCommandDef("fairlight.mono_folddown", "Audio", "Toggle Mono Folddown", "Alt+Shift+M"),
        ResolveKeyCommandDef("fairlight.bounce_mix", "Audio", "Bounce Mix to Track...", "Ctrl+Alt+B"),
        ResolveKeyCommandDef("fairlight.toggle_solo", "Audio", "Toggle Track Solo", "Alt+S"),
        ResolveKeyCommandDef("fairlight.toggle_mute", "Audio", "Toggle Track Mute", "Alt+M")
    )


    /**
     * Resolves the active shortcut string for [cmd], prioritizing user [overrides] over [preset] defaults.
     * ユーザーによる個別上書き（[overrides]）を最優先し、未設定時は [preset] の既定ショートカットを返します。
     */
    fun effectiveChord(
        cmd: ResolveKeyCommandDef,
        preset: String,
        overrides: Map<String, String>
    ): String = overrides[cmd.id] ?: cmd.defaultChordForPreset(preset)

    /**
     * Normalizes a Compose [KeyEvent] into a canonical `"Ctrl+Alt+Shift+<Key>"` chord string
     * (treating Meta/Command as `"Ctrl"` for cross-platform desktop/tablet parity), or `null`
     * if only a bare modifier key was pressed.
     *
     * 物理 [KeyEvent] を `"Ctrl+Alt+Shift+<Key>"` 形式の正規コード文字列へ変換します
     * （Meta/Command キーは `"Ctrl"` に統合し、修飾キー単体の押下時は `null` を返します）。
     */
    fun formatKeyEventToChord(event: KeyEvent): String? {
        val k = event.key
        if (k == Key.CtrlLeft || k == Key.CtrlRight ||
            k == Key.ShiftLeft || k == Key.ShiftRight ||
            k == Key.AltLeft || k == Key.AltRight ||
            k == Key.MetaLeft || k == Key.MetaRight
        ) return null

        val base = keyDisplayToken(k) ?: return null
        val parts = ArrayList<String>(4)
        if (event.isCtrlPressed || event.isMetaPressed) parts.add("Ctrl")
        if (event.isAltPressed) parts.add("Alt")
        if (event.isShiftPressed) parts.add("Shift")
        parts.add(base)
        return parts.joinToString("+")
    }


    /**
     * Maps a Compose [Key] code (including numpad digits and function keys) to its canonical display token.
     * Compose の [Key] コード（テンキー数字やファンクションキーを含む）を表示・照合用トークンへ変換します。
     */
    fun keyDisplayToken(key: Key): String? = when (key) {
        Key.A -> "A"; Key.B -> "B"; Key.C -> "C"; Key.D -> "D"; Key.E -> "E"
        Key.F -> "F"; Key.G -> "G"; Key.H -> "H"; Key.I -> "I"; Key.J -> "J"
        Key.K -> "K"; Key.L -> "L"; Key.M -> "M"; Key.N -> "N"; Key.O -> "O"
        Key.P -> "P"; Key.Q -> "Q"; Key.R -> "R"; Key.S -> "S"; Key.T -> "T"
        Key.U -> "U"; Key.V -> "V"; Key.W -> "W"; Key.X -> "X"; Key.Y -> "Y"; Key.Z -> "Z"
        Key.Zero, Key.NumPad0 -> "0"
        Key.One, Key.NumPad1 -> "1"
        Key.Two, Key.NumPad2 -> "2"
        Key.Three, Key.NumPad3 -> "3"
        Key.Four, Key.NumPad4 -> "4"
        Key.Five, Key.NumPad5 -> "5"
        Key.Six, Key.NumPad6 -> "6"
        Key.Seven, Key.NumPad7 -> "7"
        Key.Eight, Key.NumPad8 -> "8"
        Key.Nine, Key.NumPad9 -> "9"
        Key.Comma -> ","
        Key.Period -> "."
        Key.Semicolon -> ";"
        Key.Apostrophe -> "'"
        Key.Slash -> "/"
        Key.Backslash -> "\\"
        Key.LeftBracket -> "["
        Key.RightBracket -> "]"
        Key.Equals -> "="
        Key.Minus -> "-"
        Key.Grave -> "`"
        Key.Spacebar -> "Space"
        Key.Tab -> "Tab"
        Key.Backspace -> "Backspace"
        Key.Delete -> "Delete"
        Key.DirectionUp -> "Up"
        Key.DirectionDown -> "Down"
        Key.DirectionLeft -> "Left"
        Key.DirectionRight -> "Right"
        Key.MoveHome -> "Home"
        Key.MoveEnd -> "End"
        Key.F1 -> "F1"; Key.F2 -> "F2"; Key.F3 -> "F3"; Key.F4 -> "F4"
        Key.F5 -> "F5"; Key.F6 -> "F6"; Key.F7 -> "F7"; Key.F8 -> "F8"
        Key.F9 -> "F9"; Key.F10 -> "F10"; Key.F11 -> "F11"; Key.F12 -> "F12"
        Key.NumPadAdd -> "NumPad+"
        Key.NumPadSubtract -> "NumPad-"
        else -> null
    }
}

/**
 * Executes a semantic [cmdId] from [ResolveCommandCatalog.allCommands] against [state] and [controller].
 *
 * ### Page-Safety & Routing Rules (English / 日本語)
 * - **Photo & Deliver Timeline Isolation (`PHOTO` / `DELIVER` 保護)**: Prevents timeline razor, cut,
 *   trim, retime, and three-point edit commands from mutating an off-screen timeline while the user
 *   is culling photos or managing render jobs.
 * - **Context-Sensitive Clipboard & Selection (ページ別クリップボード・全選択)**: Routes `edit.copy` /
 *   `edit.paste` to Photo grade versions on `PHOTO`, and `edit.select_all` / `edit.deselect_all` to
 *   filtered album photos (`PHOTO`) or idle Render Queue jobs (`DELIVER`).
 *
 * @return `true` if [cmdId] was recognized and handled (or intentionally no-op guarded for the active page),
 *   or `false` if unrecognized or declined (e.g., zoomed-in Photo viewer `Space` pan passthrough).
 */
internal fun dispatchCommandId(
    cmdId: String,
    state: ResolveWorkspaceState,
    controller: ResolveController,
    onSplitAtPlayhead: () -> Unit,
    onDeleteSelected: (Boolean) -> Unit,
    onAddColorSerialNode: () -> Unit,
    onAddColorParallelNode: () -> Unit,
    onAddColorLayerNode: () -> Unit,
    onToggleSelectedColorNode: () -> Unit,
    onExecuteNleFKey: (Int, Boolean) -> Unit = { _, _ -> }
): Boolean {
    val fastNudge = state.userPreferences.defaultFastNudgeFrames.coerceIn(1, 120).toLong()
    when (cmdId) {
        "app.preferences" -> controller.updateUi { it.copy(showPreferencesDialog = true) }
        "app.keyboard_customization" -> controller.updateUi { it.copy(showKeyboardCustomizationDialog = true) }
        "app.project_manager" -> controller.updateUi { it.copy(showProjectManager = !it.showProjectManager) }
        "app.project_settings" -> controller.updateUi { it.copy(showProjectSettings = !it.showProjectSettings) }
        "app.save_project" -> controller.saveCurrentProject()
        "app.save_project_as" -> controller.updateUi { it.copy(showSaveProjectAsDialog = true) }
        "app.new_timeline" -> controller.updateUi { it.copy(showNewTimelineDialog = true) }
        "app.new_bin" -> ResolveEditorialActions.createNewBinInSelectedFolder(state, controller)
        "app.import_media" -> controller.requestImportMediaFromSystem()
        "app.import_timeline" -> controller.requestImportInterchange("timeline")
        "app.quick_export" -> controller.updateUi { it.copy(showQuickExportDialog = true) }
        "app.full_page_viewer" -> ResolveEditorialActions.toggleFullPageViewer(state, controller)
        "app.enhanced_viewer" -> ResolveEditorialActions.toggleEnhancedViewer(state, controller)
        "app.cinema_viewer" -> controller.updateUi {
            val next = !it.viewerCinemaMode
            it.copy(
                viewerCinemaMode = next,
                viewerFullPageMode = if (next) false else it.viewerFullPageMode
            )
        }
        "app.video_scopes" -> controller.updateUi { it.copy(showFloatingScopesWindow = !it.showFloatingScopesWindow) }
        "app.active_panel" -> controller.toggleEditViewerFocus()
        "workspace.toggleSourceTimelineViewer" -> controller.toggleEditViewerFocus()
        "app.page_media" -> controller.switchPage(ResolvePage.MEDIA)
        "app.page_photo" -> controller.switchPage(ResolvePage.PHOTO)
        "app.page_cut" -> controller.switchPage(ResolvePage.CUT)
        "app.page_edit" -> controller.switchPage(ResolvePage.EDIT)
        "app.page_fusion" -> controller.switchPage(ResolvePage.FUSION)
        "app.page_color" -> controller.switchPage(ResolvePage.COLOR)
        "app.page_fairlight" -> controller.switchPage(ResolvePage.FAIRLIGHT)
        "app.page_deliver" -> controller.switchPage(ResolvePage.DELIVER)
        "edit.undo" -> controller.undo()
        "edit.redo" -> controller.redo()
        "edit.cut" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.cutSelectedClips(state, controller, ripple = false)
        "edit.copy" -> {
            if (state.currentPage == ResolvePage.PHOTO) {
                ResolveEditorialActions.copyActivePhotoGrade(state, controller)
            } else if (state.currentPage != ResolvePage.DELIVER) {
                ResolveEditorialActions.copySelectedClips(state, controller)
            }
        }
        "edit.paste" -> {
            if (state.currentPage == ResolvePage.PHOTO) {
                ResolveEditorialActions.pasteClipboardPhotoGrade(state, controller)
            } else if (state.currentPage != ResolvePage.DELIVER) {
                ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = false)
            }
        }
        "edit.paste_insert" -> {
            if (state.currentPage == ResolvePage.PHOTO) {
                controller.updateUi { it.copy(showPasteAttributesDialog = true) }
            } else if (state.currentPage != ResolvePage.DELIVER) {
                ResolveEditorialActions.pasteClipsAtPlayhead(state, controller, insertRipple = true)
            }
        }
        "edit.paste_attributes" -> if (state.currentPage != ResolvePage.DELIVER) controller.updateUi { it.copy(showPasteAttributesDialog = true) }
        "edit.ripple_cut" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.cutSelectedClips(state, controller, ripple = true)
        "edit.insert" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) onExecuteNleFKey(9, false)
        "edit.overwrite" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) onExecuteNleFKey(10, false)
        "edit.rippleOverwrite" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) onExecuteNleFKey(10, true)
        "edit.replace" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) onExecuteNleFKey(11, false)
        "edit.fitToFill" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) onExecuteNleFKey(11, true)
        "edit.placeOnTop" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) onExecuteNleFKey(12, false)
        "edit.appendAtEnd" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) onExecuteNleFKey(12, true)
        "edit.delete" -> ResolveEditorialActions.dispatchPageAwareDelete(
            state = state,
            controller = controller,
            ripple = false,
            fallbackTimelineDelete = onDeleteSelected
        )
        "edit.ripple_delete" -> ResolveEditorialActions.dispatchPageAwareDelete(
            state = state,
            controller = controller,
            ripple = true,
            fallbackTimelineDelete = onDeleteSelected
        )
        "edit.select_all" -> {
            when (state.currentPage) {
                ResolvePage.PHOTO -> {
                    val visibleIds = ResolveEditorialActions.computeVisibleFilteredPhotos(state.activeProject).map { it.id }.toSet()
                    controller.updateUi { it.copy(selectedMediaPoolItemIds = visibleIds) }
                }
                ResolvePage.DELIVER -> {
                    val allIds = state.activeProject.renderQueue
                        .filter { it.state != RenderJobState.RENDERING }
                        .map { it.id }
                        .toSet()
                    controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(deliverSelectedJobIds = allIds)) }
                }
                else -> ResolveEditorialActions.selectAllTimelineClips(state, controller)
            }
        }
        "edit.deselect_all" -> {
            when (state.currentPage) {
                ResolvePage.PHOTO -> controller.updateUi { it.copy(selectedMediaPoolItemIds = emptySet()) }
                ResolvePage.DELIVER -> controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(deliverSelectedJobIds = emptySet())) }
                else -> ResolveEditorialActions.deselectAllTimelineClips(controller)
            }
        }
        "edit.split_clip" -> {
            if (state.currentPage == ResolvePage.PHOTO || state.currentPage == ResolvePage.DELIVER) {
                // Never razor-split timeline when invoked on Photo or Deliver page
            } else {
                onSplitAtPlayhead()
            }
        }
        "edit.join_clip" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.joinAdjacentSplitClips(state, controller)
        "edit.add_transition" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.addDefaultTransition(state, controller)
        "edit.change_clip_speed" -> {
            if (state.currentPage == ResolvePage.FAIRLIGHT) {
                controller.updateUi { it.copy(fairlightActiveTool = "Range") }
            } else if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) {
                controller.updateUi { it.copy(showChangeClipSpeedModal = true) }
            }
        }
        "edit.change_clip_duration" -> {
            when (state.currentPage) {
                ResolvePage.COLOR, ResolvePage.PHOTO -> onToggleSelectedColorNode()
                ResolvePage.FUSION -> ResolveEditorialActions.toggleFusionNodePassThrough(state, controller)
                ResolvePage.DELIVER -> Unit
                else -> controller.updateUi { it.copy(showChangeClipDurationModal = true) }
            }
        }
        "edit.move_clips_up" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.moveSelectedClipsVertical(state, controller, up = true)
        "edit.move_clips_down" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.moveSelectedClipsVertical(state, controller, up = false)
        "edit.retime_controls" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.toggleRetimeControls(state, controller)
        "edit.retime_curve" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.toggleRetimeCurve(state, controller)
        "edit.freeze_frame" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.freezeFrameAtPlayhead(state, controller)
        "edit.swap_clip_left" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.swapSelectedClipAdjacent(state, controller, directionLeft = true)
        "edit.swap_clip_right" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.swapSelectedClipAdjacent(state, controller, directionLeft = false)
        "edit.enable_clip" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.toggleSelectedClipsEnabled(state, controller)
        "edit.link_clips" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.toggleLinkSelectedTimelineClips(state, controller)
        "edit.linked_selection" -> controller.updateUi { it.copy(editLinkedSelection = !it.editLinkedSelection) }
        "edit.snapping" -> controller.updateUi { it.copy(editSnappingEnabled = !it.editSnappingEnabled) }
        "trim.selection_mode" -> {
            when (state.currentPage) {
                ResolvePage.FAIRLIGHT -> controller.updateUi { it.copy(fairlightActiveTool = "Pointer") }
                ResolvePage.PHOTO, ResolvePage.DELIVER -> Unit
                else -> controller.updateUi { it.copy(editToolMode = EditToolMode.SELECTION) }
            }
        }
        "trim.trim_mode" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER && state.currentPage != ResolvePage.FAIRLIGHT) {
            controller.updateUi { it.copy(editToolMode = EditToolMode.TRIM) }
        }
        "trim.dynamic_trim" -> {
            when (state.currentPage) {
                ResolvePage.FAIRLIGHT -> controller.updateUi { it.copy(fairlightActiveTool = "Edit") }
                ResolvePage.PHOTO, ResolvePage.DELIVER -> Unit
                else -> controller.updateUi { it.copy(editToolMode = EditToolMode.DYNAMIC_TRIM) }
            }
        }
        "trim.blade_mode" -> {
            when (state.currentPage) {
                ResolvePage.FAIRLIGHT -> controller.updateUi { it.copy(fairlightActiveTool = "Blade") }
                ResolvePage.PHOTO, ResolvePage.DELIVER -> Unit
                else -> controller.updateUi { it.copy(editToolMode = EditToolMode.BLADE) }
            }
        }
        "trim.select_nearest_edit" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.selectNearestEditPoint(state, controller)
        "trim.toggle_roll_ripple" -> {
            when (state.currentPage) {
                ResolvePage.PHOTO -> ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.NEUTRAL)
                ResolvePage.DELIVER -> Unit
                else -> ResolveEditorialActions.toggleRollRippleMode(state, controller)
            }
        }
        "trim.extend_edit" -> {
            when (state.currentPage) {
                ResolvePage.COLOR -> ResolveEditorialActions.extractCurrentColorNode(state, controller)
                ResolvePage.PHOTO, ResolvePage.DELIVER -> Unit
                else -> ResolveEditorialActions.extendEditToPlayhead(state, controller)
            }
        }
        "trim.nudge_left" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, -1L)
        "trim.nudge_right" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, 1L)
        "trim.nudge_multiframe_left" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, -fastNudge)
        "trim.nudge_multiframe_right" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.nudgeSelectionOrPlayhead(state, controller, fastNudge)
        "trim.start_to_playhead" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.trimStartToPlayhead(state, controller)
        "trim.end_to_playhead" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.trimEndToPlayhead(state, controller)
        "trim.ripple_start_to_playhead" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.rippleTrimStartToPlayhead(state, controller)
        "trim.ripple_end_to_playhead" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.rippleTrimEndToPlayhead(state, controller)
        "trim.fade_in_playhead" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.fadeInToPlayhead(state, controller)
        "trim.fade_out_playhead" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.fadeOutToPlayhead(state, controller)
        "mark.in" -> {
            if (state.currentPage == ResolvePage.PHOTO) {
                controller.updateUi {
                    it.copy(colorPhotoUi = it.colorPhotoUi.copy(photoShowExifHud = !it.photoShowExifHud))
                }
            } else {
                controller.markIn()
            }
        }
        "mark.out" -> if (state.currentPage != ResolvePage.PHOTO) controller.markOut()
        "mark.clip" -> {
            if (state.currentPage == ResolvePage.PHOTO) {
                ResolveEditorialActions.setPhotoRatingOrCull(state, controller, explicitCull = PhotoCullState.REJECT)
            } else {
                ResolveEditorialActions.markClipAtPlayhead(state, controller)
            }
        }
        "mark.selected" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.markSelectedClips(state, controller)
        "mark.match_frame" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.matchFrameAtPlayhead(state, controller)
        "mark.clear_in" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.clearMarkInOnly(state, controller)
        "mark.clear_out" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.clearMarkOutOnly(state, controller)
        "mark.clear_in_out" -> if (state.currentPage != ResolvePage.PHOTO) controller.clearMarkInOut()
        "mark.create_subclip" -> if (state.currentPage != ResolvePage.PHOTO && state.currentPage != ResolvePage.DELIVER) ResolveEditorialActions.createSubclipFromSourceInOut(state, controller)
        "mark.add_marker" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.handleMarkerShortcutM(state, controller)
        "mark.modify_marker" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.openModifyMarkerAtPlayhead(state, controller)
        "mark.delete_marker" -> {
            if (state.currentPage == ResolvePage.FAIRLIGHT) {
                ResolveEditorialActions.toggleFairlightTrackMute(state, controller)
            } else if (state.currentPage != ResolvePage.PHOTO) {
                ResolveEditorialActions.deleteMarkerAtPlayhead(state, controller)
            }
        }
        "playback.play_stop" -> {
            if (state.currentPage == ResolvePage.PHOTO && state.photoViewerZoom > 1.01f) {
                return false
            }
            controller.togglePlayPause()
        }
        "playback.reverse" -> controller.shuttleReverseJ()
        "playback.stop" -> controller.shuttleStopK()
        "playback.forward" -> controller.shuttleForwardL()
        "playback.loop" -> controller.updateUi { it.copy(loopPlayback = !it.loopPlayback) }
        "playback.step_back_1s" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.stepOneSecond(state, controller, forward = false)
        "playback.step_fwd_1s" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.stepOneSecond(state, controller, forward = true)
        "playback.goto_tc" -> if (state.currentPage != ResolvePage.PHOTO) controller.updateUi { it.copy(showGoToTimecodeHud = true, goToTimecodeInitialBuffer = "") }
        "playback.prev_clip" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.jumpToClipBoundary(state, controller, next = false)
        "playback.next_clip" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.jumpToClipBoundary(state, controller, next = true)
        "playback.goto_in" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.jumpToMarkIn(state, controller)
        "playback.goto_out" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.jumpToMarkOut(state, controller)
        "playback.prev_marker" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.jumpToMarker(state, controller, next = false)
        "playback.next_marker" -> if (state.currentPage != ResolvePage.PHOTO) ResolveEditorialActions.jumpToMarker(state, controller, next = true)
        "playback.zoom_to_fit" -> ResolveEditorialActions.handleShiftZFitZoom(state, controller)
        "playback.bypass_grades" -> controller.updateUi { it.copy(bypassColorAndFusion = !it.bypassColorAndFusion) }
        "color.add_serial" -> onAddColorSerialNode()
        "color.add_serial_before" -> controller.prependSerialColorNodeBefore()
        "color.add_parallel" -> onAddColorParallelNode()
        "color.add_layer" -> onAddColorLayerNode()
        "color.add_outside" -> controller.appendColorNodeToActiveClip(ColorNodeType.OUTSIDE_NODE)
        "color.add_splitter" -> controller.appendColorNodeToActiveClip(ColorNodeType.SPLITTER_COMBINER)
        "color.add_window_circle" -> controller.appendSerialColorNodeWithWindow(PowerWindowShape.CIRCLE)
        "color.add_window_linear" -> controller.appendSerialColorNodeWithWindow(PowerWindowShape.LINEAR)
        "color.add_window_gradient" -> controller.appendSerialColorNodeWithWindow(PowerWindowShape.GRADIENT)
        "color.auto_color" -> controller.autoColorBalanceActiveClip()
        "color.extract_node" -> ResolveEditorialActions.extractCurrentColorNode(state, controller)
        "color.toggle_node" -> onToggleSelectedColorNode()
        "color.disable_all_nodes" -> controller.disableAllColorNodesInCurrentStack()
        "color.grab_still" -> ResolveEditorialActions.grabColorStill(state, controller)
        "color.play_still" -> controller.updateUi {
            val next = !(it.colorReferenceWipeActive || it.colorSplitScreenWipe)
            it.copy(
                colorReferenceWipeActive = next,
                colorSplitScreenWipe = next,
                colorSplitScreenMode = if (next) SplitScreenCompareMode.OFF else it.colorSplitScreenMode
            )
        }
        "color.invert_wipe" -> controller.updateUi {
            val nextInv = !it.colorReferenceWipeInvert
            it.copy(
                colorReferenceWipeInvert = nextInv,
                statusBannerMessage = if (nextInv) "Reference Wipe Inverted (Alt+W)" else "Reference Wipe Normal (Alt+W)"
            )
        }
        "color.cycle_wipe_mode" -> controller.updateUi {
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
        "color.highlight" -> controller.updateUi {
            val nextOn = !(it.colorHighlightMode != HighlightViewMode.OFF || it.colorHighlightMattePreview)
            it.copy(
                colorHighlightMode = if (nextOn) HighlightViewMode.COLOR else HighlightViewMode.OFF,
                colorHighlightMattePreview = nextOn
            )
        }
        "color.add_version" -> controller.addColorGradeVersion()
        "color.prev_version" -> controller.switchColorGradeVersion(-1)
        "color.next_version" -> controller.switchColorGradeVersion(+1)
        "color.apply_one_prior" -> controller.applyGradeFromClipsPrior(1)
        "color.apply_two_prior" -> controller.applyGradeFromClipsPrior(2)
        "color.save_memory_a" -> controller.saveColorMemory("A")
        "color.save_memory_b" -> controller.saveColorMemory("B")
        "color.save_memory_c" -> controller.saveColorMemory("C")
        "color.save_memory_d" -> controller.saveColorMemory("D")
        "color.save_memory_e" -> controller.saveColorMemory("E")
        "color.save_memory_f" -> controller.saveColorMemory("F")
        "color.save_memory_g" -> controller.saveColorMemory("G")
        "color.save_memory_h" -> controller.saveColorMemory("H")
        "color.load_memory_a" -> controller.loadColorMemory("A")
        "color.load_memory_b" -> controller.loadColorMemory("B")
        "color.load_memory_c" -> controller.loadColorMemory("C")
        "color.load_memory_d" -> controller.loadColorMemory("D")
        "color.load_memory_e" -> controller.loadColorMemory("E")
        "color.load_memory_f" -> controller.loadColorMemory("F")
        "color.load_memory_g" -> controller.loadColorMemory("G")
        "color.load_memory_h" -> controller.loadColorMemory("H")
        "color.reset_all" -> ResolveEditorialActions.resetAllGradesAndNodes(state, controller)
        "fusion.select_tool" -> controller.updateUi { it.copy(showFusionToolSelectPopup = true) }
        "fusion.pass_through" -> ResolveEditorialActions.toggleFusionNodePassThrough(state, controller)
        "fairlight.automation_toggle" -> controller.updateUi {
            val next = !it.fairlightAutomationEnabled
            it.copy(
                fairlightAutomationEnabled = next,
                fairlightAutomationMode = if (next && it.fairlightAutomationMode == "Off") "Read" else it.fairlightAutomationMode
            )
        }
        "fairlight.mono_folddown" -> controller.updateUi { it.copy(fairlightMonoFolddown = !it.fairlightMonoFolddown) }
        "fairlight.bounce_mix" -> controller.updateUi { it.copy(adrSessionUi = it.adrSessionUi.copy(showBounceMixModal = true)) }
        "fairlight.toggle_solo" -> ResolveEditorialActions.toggleFairlightTrackSolo(state, controller)
        "fairlight.toggle_mute" -> ResolveEditorialActions.toggleFairlightTrackMute(state, controller)
        else -> return false
    }
    return true
}
