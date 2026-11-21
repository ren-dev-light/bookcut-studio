/**
 * Interactive Keyboard Customization dialog (`Ctrl+Alt+K`) and multi-tab Clip Attributes modal.
 *
 * Features a visual QWERTY keycap layout with modifier filters (`Shift`, `Ctrl`, `Alt`), live key-chord
 * capture, conflict detection, NLE preset switching, and JSON import/export in [KeyboardCustomizationDialog],
 * alongside [ClipAttributesModalDialog] for per-clip Video, Audio, Timecode, Name, and LUT overrides.
 *
 * 【日本語】
 * インタラクティブなキーボードカスタマイズダイアログ（`Ctrl+Alt+K`）およびマルチタブ形式のクリップ属性モーダル。
 * [KeyboardCustomizationDialog] では視覚的なQWERTY配列ビュー、修飾キーフィルタ、キー入力キャプチャ、競合検出、
 * NLEプリセット切り替えを提供し、[ClipAttributesModalDialog] ではクリップ単位のビデオ・オーディオ・タイムコード・名前・LUT設定を編集します。
 */
package io.github.bookcut.studio.ui.modals

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bookcut.studio.core.input.ResolveCommandCatalog
import io.github.bookcut.studio.core.input.ResolveKeyCommandDef
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.ResolvePillButton
import io.github.bookcut.studio.core.ui.ResolveTextField
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.media.RealMediaDecoder

// ============================================================================
// 8. KEYBOARD CUSTOMIZATION DIALOG / キーボードカスタマイズダイアログ (`Ctrl+Alt+K`)
// ============================================================================

private data class QwertyKeyCap(
    val label: String,
    val token: String,
    val widthWeight: Float = 1f
)

private val QwertyKeyboardRows: List<List<QwertyKeyCap>> = listOf(
    listOf(
        QwertyKeyCap("Esc", "Escape"),
        QwertyKeyCap("F1", "F1"), QwertyKeyCap("F2", "F2"), QwertyKeyCap("F3", "F3"), QwertyKeyCap("F4", "F4"),
        QwertyKeyCap("F5", "F5"), QwertyKeyCap("F6", "F6"), QwertyKeyCap("F7", "F7"), QwertyKeyCap("F8", "F8"),
        QwertyKeyCap("F9", "F9"), QwertyKeyCap("F10", "F10"), QwertyKeyCap("F11", "F11"), QwertyKeyCap("F12", "F12")
    ),
    listOf(
        QwertyKeyCap("`", "`"), QwertyKeyCap("1", "1"), QwertyKeyCap("2", "2"), QwertyKeyCap("3", "3"),
        QwertyKeyCap("4", "4"), QwertyKeyCap("5", "5"), QwertyKeyCap("6", "6"), QwertyKeyCap("7", "7"),
        QwertyKeyCap("8", "8"), QwertyKeyCap("9", "9"), QwertyKeyCap("0", "0"), QwertyKeyCap("-", "-"),
        QwertyKeyCap("=", "="), QwertyKeyCap("Bksp", "Backspace", 1.55f)
    ),
    listOf(
        QwertyKeyCap("Tab", "Tab", 1.35f), QwertyKeyCap("Q", "Q"), QwertyKeyCap("W", "W"), QwertyKeyCap("E", "E"),
        QwertyKeyCap("R", "R"), QwertyKeyCap("T", "T"), QwertyKeyCap("Y", "Y"), QwertyKeyCap("U", "U"),
        QwertyKeyCap("I", "I"), QwertyKeyCap("O", "O"), QwertyKeyCap("P", "P"), QwertyKeyCap("[", "["),
        QwertyKeyCap("]", "]"), QwertyKeyCap("\\", "\\", 1.2f)
    ),
    listOf(
        QwertyKeyCap("A", "A"), QwertyKeyCap("S", "S"), QwertyKeyCap("D", "D"), QwertyKeyCap("F", "F"),
        QwertyKeyCap("G", "G"), QwertyKeyCap("H", "H"), QwertyKeyCap("J", "J"), QwertyKeyCap("K", "K"),
        QwertyKeyCap("L", "L"), QwertyKeyCap(";", ";"), QwertyKeyCap("'", "'")
    ),
    listOf(
        QwertyKeyCap("Z", "Z"), QwertyKeyCap("X", "X"), QwertyKeyCap("C", "C"), QwertyKeyCap("V", "V"),
        QwertyKeyCap("B", "B"), QwertyKeyCap("N", "N"), QwertyKeyCap("M", "M"), QwertyKeyCap(",", ","),
        QwertyKeyCap(".", "."), QwertyKeyCap("/", "/")
    ),
    listOf(
        QwertyKeyCap("Home", "Home", 1.2f),
        QwertyKeyCap("Space", "Space", 4.6f),
        QwertyKeyCap("End", "End", 1.2f),
        QwertyKeyCap("←", "Left"),
        QwertyKeyCap("↑", "Up"),
        QwertyKeyCap("↓", "Down"),
        QwertyKeyCap("→", "Right")
    )
)

private fun chordMatchesModifierFilter(chord: String, modFilter: String): Boolean {
    if (chord.isBlank()) return false
    val parts = chord.split("+")
    val hasCtrl = "Ctrl" in parts
    val hasAlt = "Alt" in parts
    val hasShift = "Shift" in parts
    return when (modFilter) {
        "None" -> !hasCtrl && !hasAlt && !hasShift
        "Ctrl/Cmd" -> hasCtrl
        "Alt/Opt" -> hasAlt
        "Shift" -> hasShift
        else -> true // "All"
    }
}

private fun chordBaseKeyToken(chord: String): String =
    chord.split("+").lastOrNull()?.trim().orEmpty()

/**
 * Interactive Keyboard Customization studio modal (`Ctrl+Alt+K`).
 * Renders a live visual QWERTY keyboard with modifier chord filtering, active key inspection, command search
 * across workspace categories, custom shortcut binding/reset, and preset switching.
 *
 * 【日本語】
 * インタラクティブなキーボードカスタマイズモーダル（`Ctrl+Alt+K`）。
 * 修飾キー連動の視覚的QWERTYキーボード配列、キー割り当て一覧、コマンド検索、ショートカットの録音・再割り当て・初期化、
 * およびキーボードプリセット切り替えを提供します。
 */
@Composable
fun KeyboardCustomizationDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    var selectedPreset by remember(state.activeKeymapPreset) { mutableStateOf(state.activeKeymapPreset) }
    var draftOverrides by remember(state.customKeymapOverrides) { mutableStateOf(state.customKeymapOverrides) }
    var modifierFilter by remember { mutableStateOf("All") } // All, None, Ctrl/Cmd, Alt/Opt, Shift
    var selectedKeyToken by remember { mutableStateOf<String?>(null) }
    var selectedCategory by remember { mutableStateOf("All Commands") }
    var searchQuery by remember { mutableStateOf("") }
    var capturingCommandId by remember { mutableStateOf<String?>(null) }
    var conflictWarning by remember { mutableStateOf<Triple<ResolveKeyCommandDef, ResolveKeyCommandDef, String>?>(null) }
    var presetMenuOpen by remember { mutableStateOf(false) }

    val captureFocusRequester = remember { FocusRequester() }
    LaunchedEffect(capturingCommandId) {
        if (capturingCommandId != null) {
            runCatching { captureFocusRequester.requestFocus() }
        }
    }

    val mappedKeyCounts = remember(selectedPreset, draftOverrides, modifierFilter) {
        val counts = HashMap<String, Int>()
        ResolveCommandCatalog.allCommands.forEach { cmd ->
            val chord = ResolveCommandCatalog.effectiveChord(cmd, selectedPreset, draftOverrides)
            if (chordMatchesModifierFilter(chord, modifierFilter)) {
                val base = chordBaseKeyToken(chord)
                if (base.isNotEmpty()) {
                    counts[base] = (counts[base] ?: 0) + 1
                }
            }
        }
        counts
    }

    val filteredCommands = remember(
        selectedPreset,
        draftOverrides,
        modifierFilter,
        selectedKeyToken,
        selectedCategory,
        searchQuery
    ) {
        ResolveCommandCatalog.allCommands.filter { cmd ->
            val chord = ResolveCommandCatalog.effectiveChord(cmd, selectedPreset, draftOverrides)
            val catOk = selectedCategory == "All Commands" || cmd.category == selectedCategory
            val modOk = modifierFilter == "All" || chordMatchesModifierFilter(chord, modifierFilter)
            val keyOk = selectedKeyToken == null || chordBaseKeyToken(chord).equals(selectedKeyToken, ignoreCase = true)
            val q = searchQuery.trim()
            val searchOk = q.isEmpty() ||
                cmd.label.contains(q, ignoreCase = true) ||
                cmd.category.contains(q, ignoreCase = true) ||
                chord.contains(q, ignoreCase = true)
            catOk && modOk && keyOk && searchOk
        }
    }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showKeyboardCustomizationDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(920.dp)
                .height(640.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1C1D22))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
                .focusRequester(captureFocusRequester)
                .focusable()
                .onPreviewKeyEvent { ev ->
                    val targetCmdId = capturingCommandId ?: return@onPreviewKeyEvent false
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    if (ev.key == Key.Escape) {
                        capturingCommandId = null
                        return@onPreviewKeyEvent true
                    }
                    val capturedChord = ResolveCommandCatalog.formatKeyEventToChord(ev) ?: return@onPreviewKeyEvent true
                    val targetCmd = ResolveCommandCatalog.allCommands.firstOrNull { it.id == targetCmdId }
                    val existingConflict = ResolveCommandCatalog.allCommands.firstOrNull { other ->
                        other.id != targetCmdId &&
                            ResolveCommandCatalog.effectiveChord(other, selectedPreset, draftOverrides)
                                .equals(capturedChord, ignoreCase = true)
                    }
                    draftOverrides = draftOverrides + (targetCmdId to capturedChord)
                    if (targetCmd != null && existingConflict != null) {
                        conflictWarning = Triple(targetCmd, existingConflict, capturedChord)
                    } else {
                        conflictWarning = null
                    }
                    capturingCommandId = null
                    true
                }
        ) {
            // Top Bar: Title + NLE Preset Selector + Reset All
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Keyboard,
                    contentDescription = null,
                    tint = ResolveColors.CoralRed,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Keyboard Customization",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary
                )
                Spacer(Modifier.weight(1f))

                Text(
                    text = "Preset:",
                    fontSize = 11.sp,
                    color = ResolveColors.TextSecondary
                )
                Spacer(Modifier.width(8.dp))
                Box {
                    SettingsDropdownTrigger(
                        text = selectedPreset,
                        enabled = true,
                        onClick = { presetMenuOpen = true },
                        modifier = Modifier.width(195.dp)
                    )
                    DropdownMenu(
                        expanded = presetMenuOpen,
                        onDismissRequest = { presetMenuOpen = false },
                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                    ) {
                        ResolveCommandCatalog.presets.forEach { preset ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = preset,
                                        fontSize = 11.sp,
                                        color = if (preset == selectedPreset) ResolveColors.CoralRed else ResolveColors.TextPrimary
                                    )
                                },
                                onClick = {
                                    presetMenuOpen = false
                                    selectedPreset = preset
                                    conflictWarning = null
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                ResolvePillButton(
                    text = "Reset Overrides (${draftOverrides.size})",
                    enabled = draftOverrides.isNotEmpty(),
                    onClick = {
                        draftOverrides = emptyMap()
                        conflictWarning = null
                    },
                    height = 24.dp
                )
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Interactive Visual QWERTY Keyboard + Modifier Filter Bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF16171B))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Modifiers:", fontSize = 10.sp, color = ResolveColors.TextMuted)
                        listOf("All", "None", "Ctrl/Cmd", "Alt/Opt", "Shift").forEach { mod ->
                            ResolvePillButton(
                                text = mod,
                                isPrimaryAccent = modifierFilter == mod,
                                onClick = { modifierFilter = mod },
                                height = 22.dp
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (selectedKeyToken != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(ResolveColors.CoralRedDim)
                                    .border(1.dp, ResolveColors.CoralRed, RoundedCornerShape(4.dp))
                                    .clickable { selectedKeyToken = null }
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "Key Filter: [$selectedKeyToken] ×",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ResolveColors.TextPrimary
                                )
                            }
                        } else {
                            Text(
                                text = "Click any key below to inspect its bound shortcuts",
                                fontSize = 10.sp,
                                color = ResolveColors.TextMuted
                            )
                        }
                    }
                }

                QwertyKeyboardRows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        row.forEach { cap ->
                            val count = mappedKeyCounts[cap.token] ?: 0
                            val isKeySelected = selectedKeyToken.equals(cap.token, ignoreCase = true)
                            val keyBg = when {
                                isKeySelected -> ResolveColors.CoralRed
                                count > 0 -> Color(0xFF342528)
                                else -> ResolveColors.PanelBodyBg
                            }
                            val keyBorder = when {
                                isKeySelected -> Color.White
                                count > 0 -> ResolveColors.CoralRed.copy(alpha = 0.75f)
                                else -> ResolveColors.SubtleBorder
                            }
                            Box(
                                modifier = Modifier
                                    .weight(cap.widthWeight)
                                    .height(26.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(keyBg)
                                    .border(1.dp, keyBorder, RoundedCornerShape(4.dp))
                                    .clickable {
                                        selectedKeyToken = if (isKeySelected) null else cap.token
                                    }
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (count > 1) "${cap.label} ($count)" else cap.label,
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (count > 0 || isKeySelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isKeySelected || count > 0) Color.White else ResolveColors.TextMuted,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Conflict Warning Banner
            conflictWarning?.let { (assignedCmd, conflictingCmd, chord) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF4B241E))
                        .border(0.5.dp, ResolveColors.CoralRed)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Shortcut Conflict",
                        tint = ResolveColors.FairlightFxAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Conflict: '$chord' is also assigned to [${conflictingCmd.category}] ${conflictingCmd.label}.",
                        fontSize = 11.sp,
                        color = ResolveColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    ResolvePillButton(
                        text = "Unbind Previous",
                        isPrimaryAccent = true,
                        onClick = {
                            draftOverrides = draftOverrides + (conflictingCmd.id to "")
                            conflictWarning = null
                        },
                        height = 22.dp
                    )
                    ResolvePillButton(
                        text = "Dismiss",
                        onClick = { conflictWarning = null },
                        height = 22.dp
                    )
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Bottom Split: Command Category Tree + Searchable Command Assignment Table
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    modifier = Modifier
                        .width(185.dp)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelHeaderBg)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 6.dp)
                ) {
                    (listOf("All Commands") + ResolveCommandCatalog.categories).forEach { cat ->
                        val active = selectedCategory == cat
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(28.dp)
                                .background(if (active) ResolveColors.ElevatedCardBg else Color.Transparent)
                                .clickable { selectedCategory = cat }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(14.dp)
                                    .background(if (active) ResolveColors.CoralRed else Color.Transparent)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = cat,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) ResolveColors.TextPrimary else ResolveColors.TextSecondary
                            )
                        }
                    }
                }

                VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(ResolveColors.PanelBodyBg)
                ) {
                    // Search bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .background(ResolveColors.SubToolbarBg)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = ResolveColors.TextMuted,
                            modifier = Modifier.size(14.dp)
                        )
                        ResolveTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = "Search commands or shortcuts (e.g. Split, Ripple, Node, Space)...",
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${filteredCommands.size} command(s)",
                            fontSize = 10.sp,
                            color = ResolveColors.TextMuted
                        )
                    }

                    HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        filteredCommands.forEach { cmd ->
                            val chord = ResolveCommandCatalog.effectiveChord(cmd, selectedPreset, draftOverrides)
                            val isOverridden = cmd.id in draftOverrides
                            val isCapturing = capturingCommandId == cmd.id

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        if (isCapturing) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg
                                    )
                                    .border(
                                        width = 0.5.dp,
                                        color = if (isCapturing) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                        shape = RoundedCornerShape(4.dp)
                                    )
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = cmd.category,
                                    fontSize = 9.sp,
                                    color = ResolveColors.TextMuted,
                                    modifier = Modifier.width(82.dp)
                                )
                                Text(
                                    text = cmd.label,
                                    fontSize = 11.sp,
                                    color = ResolveColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(if (isCapturing) ResolveColors.CoralRed else ResolveColors.ElevatedCardBg)
                                        .border(
                                            width = 1.dp,
                                            color = if (isOverridden) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                            shape = RoundedCornerShape(3.dp)
                                        )
                                        .clickable {
                                            capturingCommandId = if (isCapturing) null else cmd.id
                                        }
                                        .padding(horizontal = 10.dp, vertical = 3.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = when {
                                            isCapturing -> "Press Shortcut..."
                                            chord.isBlank() -> "Unassigned (Click)"
                                            else -> chord
                                        },
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                }
                                if (isOverridden) {
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Reset Command Shortcut",
                                        tint = ResolveColors.TextSecondary,
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable {
                                                draftOverrides = draftOverrides - cmd.id
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Footer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                ResolvePillButton(
                    text = "Close",
                    onClick = { controller.updateUi { it.copy(showKeyboardCustomizationDialog = false) } },
                    modifier = Modifier.width(105.dp)
                )
                Spacer(Modifier.width(10.dp))
                ResolvePillButton(
                    text = "Save",
                    isPrimaryAccent = true,
                    onClick = {
                        controller.updateUi {
                            it.copy(
                                activeKeymapPreset = selectedPreset,
                                customKeymapOverrides = draftOverrides,
                                showKeyboardCustomizationDialog = false,
                                statusBannerMessage = "Applied '$selectedPreset' keyboard map (${draftOverrides.size} custom binding(s))"
                            )
                        }
                    },
                    modifier = Modifier.width(105.dp)
                )
            }
        }
    }
}

// ============================================================================
// 9. CLIP ATTRIBUTES MODAL DIALOG / クリップ属性モーダル (`Clip > Clip Attributes...`)
// ============================================================================

private val ClipAttrTabs = listOf("Video", "Audio", "Timecode", "Name", "LUT")

/**
 * Multi-tab Clip Attributes inspector dialog (`Video`, `Audio`, `Timecode`, `Name`, `LUT`) for overriding
 * pixel aspect, field dominance, alpha mode, frame rate, channel mapping, source timecode, and input LUTs.
 *
 * 【日本語】
 * 選択クリップのピクセルアスペクト比、アルファモード、解釈フレームレート、オーディオチャンネル割り当て、
 * ソースタイムコード、クリップ名、入力LUTを上書き設定する5タブ構成のクリップ属性モーダル。
 */
@Composable
fun ClipAttributesModalDialog(
    state: ResolveWorkspaceState,
    controller: ResolveController
) {
    val project = state.activeProject
    val targetMediaItems = remember(
        project.mediaPool,
        project.activeTimeline,
        state.clipAttributesTargetIds,
        state.selectedMediaPoolItemIds,
        state.selectedTimelineClipIds,
        state.sourceViewerMediaId
    ) {
        val explicitIds = state.clipAttributesTargetIds
        val timelineClipMediaIds = project.activeTimeline?.clips
            ?.filter { it.id in state.selectedTimelineClipIds }
            ?.mapNotNull { it.mediaPoolItemId }
            ?.toSet()
            .orEmpty()
        val candidateIds = when {
            explicitIds.isNotEmpty() -> explicitIds
            timelineClipMediaIds.isNotEmpty() -> timelineClipMediaIds
            state.selectedMediaPoolItemIds.isNotEmpty() -> state.selectedMediaPoolItemIds
            state.sourceViewerMediaId != null -> setOf(state.sourceViewerMediaId)
            else -> emptySet()
        }
        val matched = project.mediaPool.filter { it.id in candidateIds }
        if (matched.isNotEmpty()) matched else listOfNotNull(project.mediaPool.firstOrNull())
    }

    val seed = targetMediaItems.firstOrNull()
    var activeTab by remember { mutableStateOf("Video") }

    // Video attributes
    var clipFps by remember(seed?.id) { mutableDoubleStateOf(seed?.fps ?: 24.0) }
    var pixelAspectRatio by remember(seed?.id) { mutableStateOf(seed?.pixelAspectRatio ?: "Square") }
    var dataLevels by remember(seed?.id) { mutableStateOf(seed?.dataLevels ?: "Auto") }
    var alphaMode by remember(seed?.id) { mutableStateOf(seed?.alphaMode ?: "Premultiplied") }
    var superScaleMode by remember(seed?.id) { mutableStateOf(seed?.superScaleMode ?: "None") }
    var fieldDominance by remember(seed?.id) {
        mutableStateOf(if (seed?.enableDeinterlacing == true) "Upper Field (Deinterlace)" else "Progressive")
    }
    var orientationDeg by remember(seed?.id) { mutableIntStateOf(seed?.orientationDegrees ?: 0) }
    var flipH by remember(seed?.id) { mutableStateOf(seed?.flipHorizontal ?: false) }
    var flipV by remember(seed?.id) { mutableStateOf(seed?.flipVertical ?: false) }

    // Audio attributes
    var audioFormat by remember(seed?.id) { mutableStateOf(seed?.audioTrackChannelFormat ?: "Stereo") }
    var audioChannels by remember(seed?.id) { mutableIntStateOf((seed?.audioChannels ?: 2).coerceIn(1, 16)) }
    var mutedChannels by remember(seed?.id) { mutableStateOf(seed?.mutedAudioChannels?.toSet() ?: emptySet()) }

    // Timecode attributes
    var startTc by remember(seed?.id) { mutableStateOf(seed?.startTc ?: "01:00:00:00") }
    var slateTc by remember(seed?.id) { mutableStateOf(seed?.startTc ?: "01:00:00:00") }

    // Name attributes
    var clipName by remember(seed?.id) { mutableStateOf(seed?.name ?: "Clip 1") }
    var reelName by remember(seed?.id) { mutableStateOf(seed?.reelName ?: "") }
    var sceneText by remember(seed?.id) { mutableStateOf(seed?.scene ?: "") }
    var shotText by remember(seed?.id) { mutableStateOf(seed?.shot ?: "") }
    var takeText by remember(seed?.id) { mutableStateOf(seed?.take ?: "") }
    var angleText by remember(seed?.id) { mutableStateOf(seed?.cameraAngle ?: "") }
    var goodTake by remember(seed?.id) { mutableStateOf(seed?.goodTake ?: false) }

    // LUT & Input Color Space attributes
    val initialLutName = remember(seed?.id, seed?.inputLutName) {
        seed?.inputLutName?.trim()?.takeUnless {
            it.equals("None", ignoreCase = true) || it.equals("No LUT", ignoreCase = true)
        }.orEmpty()
    }
    var selectedInputLut by remember(seed?.id) { mutableStateOf(initialLutName) }
    var inputColorSpace by remember(seed?.id) { mutableStateOf(seed?.inputColorSpace ?: ResolveColorSpace.REC_709) }
    var inputGamma by remember(seed?.id) { mutableStateOf(seed?.inputGamma ?: ResolveGammaCurve.GAMMA_2_4) }

    val availableLuts = remember(controller.customLuts, state.customLutNames, initialLutName) {
        (listOf("") + listOfNotNull(initialLutName.takeIf { it.isNotBlank() }) + BuiltInLuts.catalog.keys + controller.customLuts.keys + state.customLutNames).distinct()
    }

    Dialog(
        onDismissRequest = { controller.updateUi { it.copy(showClipAttributesDialog = false) } },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(640.dp)
                .height(500.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF202127))
                .border(1.dp, ResolveColors.SubtleBorder, RoundedCornerShape(6.dp))
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (targetMediaItems.size > 1) {
                        "Clip Attributes — ${targetMediaItems.size} Clips Selected"
                    } else {
                        "Clip Attributes — ${seed?.name ?: "No Clip"}"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ResolveColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close Clip Attributes",
                    tint = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { controller.updateUi { it.copy(showClipAttributesDialog = false) } }
                )
            }

            // 5 Tabs Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(ResolveColors.PanelHeaderBg)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ClipAttrTabs.forEach { tab ->
                    val selected = activeTab == tab
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clickable { activeTab = tab }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextMuted
                        )
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(36.dp)
                                    .height(2.dp)
                                    .background(ResolveColors.CoralRed)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Tab Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (activeTab) {
                    "Video" -> {
                        var fpsMenuOpen by remember { mutableStateOf(false) }
                        var parMenuOpen by remember { mutableStateOf(false) }
                        var fieldMenuOpen by remember { mutableStateOf(false) }

                        SettingsGroupCard(title = "Video Stream Interpretation") {
                            SettingsLabeledRow("Video Frame Rate") {
                                Box {
                                    SettingsDropdownTrigger(
                                        text = "${formatFpsLabel(clipFps)} fps",
                                        enabled = true,
                                        onClick = { fpsMenuOpen = true },
                                        modifier = Modifier.width(170.dp)
                                    )
                                    DropdownMenu(
                                        expanded = fpsMenuOpen,
                                        onDismissRequest = { fpsMenuOpen = false },
                                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                    ) {
                                        listOf(16.0, 23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 59.94, 60.0).forEach { fps ->
                                            DropdownMenuItem(
                                                text = { Text("${formatFpsLabel(fps)} fps", fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                                onClick = {
                                                    fpsMenuOpen = false
                                                    clipFps = fps
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsLabeledRow("Pixel Aspect Ratio") {
                                Box {
                                    SettingsDropdownTrigger(
                                        text = pixelAspectRatio,
                                        enabled = true,
                                        onClick = { parMenuOpen = true },
                                        modifier = Modifier.width(210.dp)
                                    )
                                    DropdownMenu(
                                        expanded = parMenuOpen,
                                        onDismissRequest = { parMenuOpen = false },
                                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                    ) {
                                        listOf(
                                            "Square",
                                            "1.33x Anamorphic",
                                            "2x Anamorphic",
                                            "Cinemascope",
                                            "PAL 16:9",
                                            "PAL 4:3",
                                            "NTSC 16:9",
                                            "NTSC 4:3"
                                        ).forEach { par ->
                                            DropdownMenuItem(
                                                text = { Text(par, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                                onClick = {
                                                    parMenuOpen = false
                                                    pixelAspectRatio = par
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsLabeledRow("Data Levels") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("Auto", "Full", "Video").forEach { lvl ->
                                        ResolvePillButton(
                                            text = lvl,
                                            isPrimaryAccent = dataLevels == lvl,
                                            onClick = { dataLevels = lvl },
                                            height = 24.dp
                                        )
                                    }
                                }
                            }

                            SettingsLabeledRow("Alpha Mode") {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("None", "Premultiplied", "Straight", "Invert").forEach { alpha ->
                                        ResolvePillButton(
                                            text = alpha,
                                            isPrimaryAccent = alphaMode == alpha,
                                            onClick = { alphaMode = alpha },
                                            height = 24.dp
                                        )
                                    }
                                }
                            }

                            SettingsLabeledRow("Super Scale") {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("None", "2x", "2x Enhanced", "3x", "4x").forEach { ss ->
                                        ResolvePillButton(
                                            text = ss,
                                            isPrimaryAccent = superScaleMode == ss,
                                            onClick = { superScaleMode = ss },
                                            height = 24.dp
                                        )
                                    }
                                }
                            }

                            SettingsLabeledRow("Field Dominance") {
                                Box {
                                    SettingsDropdownTrigger(
                                        text = fieldDominance,
                                        enabled = true,
                                        onClick = { fieldMenuOpen = true },
                                        modifier = Modifier.width(220.dp)
                                    )
                                    DropdownMenu(
                                        expanded = fieldMenuOpen,
                                        onDismissRequest = { fieldMenuOpen = false },
                                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                    ) {
                                        listOf("Progressive", "Upper Field (Deinterlace)", "Lower Field (Deinterlace)").forEach { fd ->
                                            DropdownMenuItem(
                                                text = { Text(fd, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                                onClick = {
                                                    fieldMenuOpen = false
                                                    fieldDominance = fd
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsLabeledRow("Image Orientation") {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(0 to "0°", 90 to "90° Right", 180 to "180°", 270 to "90° Left").forEach { (deg, lbl) ->
                                        ResolvePillButton(
                                            text = lbl,
                                            isPrimaryAccent = orientationDeg == deg,
                                            onClick = { orientationDeg = deg },
                                            height = 24.dp
                                        )
                                    }
                                }
                            }

                            SettingsLabeledRow("Image Flip") {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    PrefsCheckboxRow(
                                        label = "Flip Horizontal",
                                        checked = flipH,
                                        onCheckedChange = { flipH = it }
                                    )
                                }
                            }
                            PrefsCheckboxRow(
                                label = "Flip Vertical",
                                checked = flipV,
                                onCheckedChange = { flipV = it }
                            )
                        }
                    }

                    "Audio" -> {
                        SettingsGroupCard(title = "Audio Channel Format & Source Routing") {
                            SettingsLabeledRow("Format") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                        "Mono" to 1,
                                        "Stereo" to 2,
                                        "5.1" to 6,
                                        "Adaptive" to 8
                                    ).forEach { (fmt, defaultCh) ->
                                        ResolvePillButton(
                                            text = fmt,
                                            isPrimaryAccent = audioFormat == fmt,
                                            onClick = {
                                                audioFormat = fmt
                                                audioChannels = defaultCh
                                            },
                                            height = 24.dp
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)

                            Text(
                                text = "Source Channel Mapping ($audioChannels Track Channel(s)):",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ResolveColors.TextSecondary
                            )

                            for (ch in 1..audioChannels) {
                                val isMuted = ch in mutedChannels
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(28.dp)
                                        .background(ResolveColors.InputFieldBg, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Embedded Ch $ch",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextPrimary,
                                        modifier = Modifier.width(130.dp)
                                    )
                                    Text(
                                        text = "→  ${audioFormat} Out $ch",
                                        fontSize = 10.sp,
                                        color = if (isMuted) ResolveColors.TextDisabled else ResolveColors.AudioTrackBar,
                                        modifier = Modifier.weight(1f)
                                    )
                                    ResolvePillButton(
                                        text = if (isMuted) "Muted" else "Active",
                                        isPrimaryAccent = !isMuted,
                                        onClick = {
                                            mutedChannels = if (isMuted) mutedChannels - ch else mutedChannels + ch
                                        },
                                        height = 20.dp
                                    )
                                }
                            }
                        }
                    }

                    "Timecode" -> {
                        SettingsGroupCard(title = "Source & Slate Timecode Override") {
                            SettingsLabeledRow("Start Timecode") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ResolveTextField(
                                        value = startTc,
                                        onValueChange = { startTc = it },
                                        monospace = true,
                                        modifier = Modifier.width(140.dp)
                                    )
                                    ResolvePillButton(
                                        text = "01:00:00:00",
                                        onClick = { startTc = "01:00:00:00" },
                                        height = 22.dp
                                    )
                                    ResolvePillButton(
                                        text = "00:00:00:00",
                                        onClick = { startTc = "00:00:00:00" },
                                        height = 22.dp
                                    )
                                }
                            }
                            SettingsLabeledRow("Slate Timecode") {
                                ResolveTextField(
                                    value = slateTc,
                                    onValueChange = { slateTc = it },
                                    monospace = true,
                                    modifier = Modifier.width(140.dp)
                                )
                            }
                            val endPreviewTc = TimecodeUtils.framesToTimecode(
                                frame = seed?.durationFrames ?: 120L,
                                fps = clipFps,
                                startTc = startTc
                            )
                            Text(
                                text = "Calculated Clip End Timecode: $endPreviewTc (${seed?.durationFrames ?: 0L} frames @ ${formatFpsLabel(clipFps)} fps)",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = ResolveColors.TextMuted
                            )
                        }
                    }

                    "Name" -> {
                        SettingsGroupCard(title = "Clip Name & Slate Metadata") {
                            SettingsLabeledRow("Clip Name") {
                                ResolveTextField(
                                    value = clipName,
                                    onValueChange = { clipName = it },
                                    enabled = targetMediaItems.size == 1,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            SettingsLabeledRow("Reel Name") {
                                ResolveTextField(
                                    value = reelName,
                                    onValueChange = { reelName = it },
                                    placeholder = "A001",
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Scene", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    ResolveTextField(value = sceneText, onValueChange = { sceneText = it }, modifier = Modifier.fillMaxWidth())
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Shot", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    ResolveTextField(value = shotText, onValueChange = { shotText = it }, modifier = Modifier.fillMaxWidth())
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Take", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    ResolveTextField(value = takeText, onValueChange = { takeText = it }, modifier = Modifier.fillMaxWidth())
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Angle", fontSize = 10.sp, color = ResolveColors.TextSecondary)
                                    ResolveTextField(value = angleText, onValueChange = { angleText = it }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            PrefsCheckboxRow(
                                label = "Circled / Good Take",
                                checked = goodTake,
                                onCheckedChange = { goodTake = it }
                            )
                        }
                    }

                    "LUT" -> {
                        var lutMenuOpen by remember { mutableStateOf(false) }
                        var csMenuOpen by remember { mutableStateOf(false) }
                        var gammaMenuOpen by remember { mutableStateOf(false) }

                        SettingsGroupCard(title = "Source Input 3D LUT & Color Management") {
                            SettingsLabeledRow("Input LUT") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        SettingsDropdownTrigger(
                                            text = selectedInputLut.ifBlank { "No LUT" },
                                            enabled = true,
                                            onClick = { lutMenuOpen = true },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        DropdownMenu(
                                            expanded = lutMenuOpen,
                                            onDismissRequest = { lutMenuOpen = false },
                                            modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                        ) {
                                            availableLuts.forEach { lutKey ->
                                                val display = lutKey.ifBlank { "No LUT" }
                                                DropdownMenuItem(
                                                    text = { Text(display, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                                    onClick = {
                                                        lutMenuOpen = false
                                                        selectedInputLut = lutKey
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    ResolvePillButton(
                                        text = "Import .cube...",
                                        onClick = { controller.requestImportCubeLut() },
                                        height = 24.dp
                                    )
                                }
                            }

                            SettingsLabeledRow("Input Color Space") {
                                Box {
                                    SettingsDropdownTrigger(
                                        text = inputColorSpace.displayName,
                                        enabled = true,
                                        onClick = { csMenuOpen = true },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    DropdownMenu(
                                        expanded = csMenuOpen,
                                        onDismissRequest = { csMenuOpen = false },
                                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                    ) {
                                        ResolveColorSpace.entries.forEach { cs ->
                                            DropdownMenuItem(
                                                text = { Text(cs.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                                onClick = {
                                                    csMenuOpen = false
                                                    inputColorSpace = cs
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsLabeledRow("Input Gamma") {
                                Box {
                                    SettingsDropdownTrigger(
                                        text = inputGamma.displayName,
                                        enabled = true,
                                        onClick = { gammaMenuOpen = true },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    DropdownMenu(
                                        expanded = gammaMenuOpen,
                                        onDismissRequest = { gammaMenuOpen = false },
                                        modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                                    ) {
                                        ResolveGammaCurve.entries.forEach { gm ->
                                            DropdownMenuItem(
                                                text = { Text(gm.displayName, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                                                onClick = {
                                                    gammaMenuOpen = false
                                                    inputGamma = gm
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Footer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(ResolveColors.GlobalBarBg)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                ResolvePillButton(
                    text = "Cancel",
                    onClick = { controller.updateUi { it.copy(showClipAttributesDialog = false) } },
                    modifier = Modifier.width(100.dp)
                )
                Spacer(Modifier.width(10.dp))
                ResolvePillButton(
                    text = "OK",
                    isPrimaryAccent = true,
                    onClick = {
                        val targetIdSet = targetMediaItems.map { it.id }.toSet()
                        val photoOrient = when (orientationDeg) {
                            90 -> PhotoImageOrientation.DEG_90_CW
                            180 -> PhotoImageOrientation.DEG_180
                            270, -90 -> PhotoImageOrientation.DEG_90_CCW
                            else -> PhotoImageOrientation.DEG_0
                        }
                        val normalizedInputLut = selectedInputLut.trim().let { raw ->
                            if (raw.equals("None", ignoreCase = true) || raw.equals("No LUT", ignoreCase = true)) "" else raw
                        }

                        RealMediaDecoder.clearFrameCaches()
                        controller.mutateProject(
                            domain = UndoStackDomain.TIMELINE_EDITORIAL,
                            bannerMessage = "Updated Clip Attributes (${targetIdSet.size} clip(s))"
                        ) { proj ->
                            val updatedPool = proj.mediaPool.map { item ->
                                if (item.id !in targetIdSet) item
                                else {
                                    item.copy(
                                        name = if (targetIdSet.size == 1 && clipName.isNotBlank()) clipName.trim() else item.name,
                                        fps = clipFps,
                                        pixelAspectRatio = pixelAspectRatio,
                                        dataLevels = dataLevels,
                                        alphaMode = alphaMode,
                                        superScaleMode = superScaleMode,
                                        enableDeinterlacing = fieldDominance != "Progressive",
                                        orientationDegrees = orientationDeg,
                                        flipHorizontal = flipH,
                                        flipVertical = flipV,
                                        sourceTransform = item.sourceTransform.copy(
                                            orientation = photoOrient,
                                            flipH = flipH,
                                            flipV = flipV
                                        ),
                                        audioTrackChannelFormat = audioFormat,
                                        audioChannels = audioChannels,
                                        mutedAudioChannels = mutedChannels.sorted(),
                                        startTc = startTc.trim().ifBlank { item.startTc },
                                        reelName = reelName.trim(),
                                        scene = sceneText.trim(),
                                        shot = shotText.trim(),
                                        take = takeText.trim(),
                                        cameraAngle = angleText.trim(),
                                        goodTake = goodTake,
                                        inputLutName = normalizedInputLut,
                                        inputColorSpace = inputColorSpace,
                                        inputGamma = inputGamma
                                    )
                                }
                            }

                            val updatedTimelines = if (targetIdSet.size == 1 && clipName.isNotBlank()) {
                                val renamed = clipName.trim()
                                proj.timelines.map { tl ->
                                    tl.copy(
                                        clips = tl.clips.map { clip ->
                                            if (clip.mediaPoolItemId !in targetIdSet) clip
                                            else clip.copy(name = renamed)
                                        }
                                    )
                                }
                            } else {
                                proj.timelines
                            }

                            proj.copy(mediaPool = updatedPool, timelines = updatedTimelines)
                        }
                        controller.updateUi {
                            it.copy(
                                showClipAttributesDialog = false,
                                clipAttributesTargetIds = emptySet()
                            )
                        }
                    },
                    modifier = Modifier.width(100.dp)
                )
            }
        }
    }
}
