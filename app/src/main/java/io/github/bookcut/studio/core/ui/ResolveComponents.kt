/**
 * Shared Desktop-Grade Studio UI Components, Focus Guards, and Pointer Gesture Modifiers for BookCut Studio.
 *
 * Architectural Role:
 * - Provides token-refcounted text-field focus tracking ([trackResolveTextFieldFocus], [ResolveTextField]) so single-key
 *   NLE shortcuts (`Space`, `J`/`K`/`L`, `I`/`O`, `A`/`T`/`W`/`B`) never steal keystrokes during text or spinbox entry.
 * - Supplies reusable Studio widgets: [ResolveLogoEmblem], [ResolvePillButton], [ResolveToolbarToggle], [ResolvePanelHeader],
 *   [ResolveInspectorSection] (with `Alt`-click bulk expand and section presets), [ResolveParameterSlider] (with label scrub,
 *   fine/coarse modifiers, inline numeric spinbox, and keyframe diamond), [ResolveCursorContextMenu] (cascading `▸` submenus),
 *   and [ResolveProxyBadgePill].
 * - Implements crash-proof Canvas typography ([safeDrawText]), unified right-click / stylus long-press context menus
 *   ([desktopContextMenu]), and cursor-anchored 2D viewport pan/zoom gestures ([resolveViewportGestures]).
 *
 * BookCut Studio 共通スタジオUIコンポーネント・フォーカス保護・デスクトップジェスチャー基盤
 *
 * アーキテクチャ上の役割:
 * - トークン参照カウント方式のテキスト入力フォーカス追跡（[trackResolveTextFieldFocus], [ResolveTextField]）により、
 *   文字・数値入力中に単一キーのNLEショートカット（`Space`, `J`/`K`/`L`, `I`/`O` 等）が誤発火するのを確実に防止します。
 * - 全ページ共通のスタジオUI部品（[ResolveLogoEmblem], [ResolvePillButton], [ResolveToolbarToggle], [ResolvePanelHeader],
 *   `Alt`+クリック一括開閉＆プリセット対応の [ResolveInspectorSection], ラベルドラッグ微調整・数値スピンボックス・キーフレーム菱形付きの
 *   [ResolveParameterSlider], 多階層カスケード対応の [ResolveCursorContextMenu], [ResolveProxyBadgePill]）を提供します。
 * - Canvas描画の制約クラッシュを防ぐ [safeDrawText]、右クリック／長押し統合の [desktopContextMenu]、およびカーソル基準の
 *   タイムライン／ノードグラフ拡大縮小・パン操作（[resolveViewportGestures]）を実装します。
 */
package io.github.bookcut.studio.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.composed
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import io.github.bookcut.studio.core.i18n.rAuto
import io.github.bookcut.studio.core.i18n.rStr
import io.github.bookcut.studio.core.model.InspectorPreset
import io.github.bookcut.studio.core.theme.ResolveColors
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

// CompositionLocals for keyboard focus guarding and `Alt+Click` Inspector bulk expand/collapse
// キーボードショートカット抑止用フォーカス追跡およびインスペクタ一括開閉シグナル用の CompositionLocal 群
val LocalTextFieldFocusNotifier = compositionLocalOf<(Boolean) -> Unit> { {} }
val LocalTextFieldTokenTracker = compositionLocalOf<((Any, Boolean) -> Unit)?> { null }
val LocalInspectorBulkExpandSignal = compositionLocalOf<Pair<Long, Boolean>> { 0L to true }
val LocalInspectorBulkExpandTrigger = compositionLocalOf<((Boolean) -> Unit)?> { null }

/**
 * Per-instance token-refcounted focus guard that registers a unique token while focused and
 * guarantees cleanup when the composable unmounts while focused, eliminating stuck
 * `isTextFieldFocused == true` states and field-to-field focus handoff races.
 *
 * インスタンス固有トークンによる参照カウント方式のフォーカス追跡モディファイア。
 * フォーカス保持中のアンマウント時も `DisposableEffect` で確実に登録解除し、フィールド間移動時の競合や
 * ショートカット無効化状態のまま固着する不具合を防ぎます。
 */
fun Modifier.trackResolveTextFieldFocus(
    onFocusChangedExtra: ((Boolean) -> Unit)? = null
): Modifier = composed {
    val tokenTracker = LocalTextFieldTokenTracker.current
    val legacyNotifier = LocalTextFieldFocusNotifier.current
    val focusToken = remember { Any() }
    var wasFocused by remember { mutableStateOf(false) }
    val latestTracker by rememberUpdatedState(tokenTracker)
    val latestLegacy by rememberUpdatedState(legacyNotifier)
    val latestExtra by rememberUpdatedState(onFocusChangedExtra)

    DisposableEffect(focusToken) {
        onDispose {
            val tracker = latestTracker
            if (tracker != null) {
                tracker(focusToken, false)
            } else if (wasFocused) {
                latestLegacy(false)
            }
            wasFocused = false
        }
    }

    this.onFocusChanged { focusState ->
        val focused = focusState.isFocused
        val tracker = latestTracker
        if (tracker != null) {
            tracker(focusToken, focused)
            wasFocused = focused
        } else if (wasFocused != focused) {
            wasFocused = focused
            latestLegacy(focused)
        }
        latestExtra?.invoke(focused)
    }
}

/**
 * BookCut Studio original geometric emblem (studio slate + book spine + play-cut prism)
 * rendered via Compose Canvas.
 * BookCut Studio 独自の幾何学エンブレム（スタジオスレート・ブック背表紙・再生カットプリズム）を Compose Canvas で描画します。
 */
@Composable
fun ResolveLogoEmblem(
    modifier: Modifier = Modifier.size(16.dp),
    monochrome: Boolean = false
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val pad = size.minDimension * 0.08f
        val boxW = w - pad * 2f
        val boxH = h - pad * 2f
        val radius = CornerRadius(size.minDimension * 0.18f, size.minDimension * 0.18f)
        val slateBg = if (monochrome) Color(0xFF343842) else Color(0xFF222631)
        val clapperColor = if (monochrome) Color(0xFFBFC4CE) else Color(0xFF4F8CFF)
        val spineColor = if (monochrome) Color(0xFFDADADE) else Color(0xFFF5A623)
        val playColor = if (monochrome) Color(0xFFF0F3F8) else Color(0xFFF0F3F8)

        // Studio slate body / スタジオスレート本体
        drawRoundRect(
            color = slateBg,
            topLeft = Offset(pad, pad),
            size = Size(boxW, boxH),
            cornerRadius = radius
        )
        // Top clapper bar / 上部クラッパーバー
        val barH = boxH * 0.22f
        drawRoundRect(
            color = clapperColor,
            topLeft = Offset(pad, pad),
            size = Size(boxW, barH),
            cornerRadius = radius
        )
        // Book spine pillar / ブック背表紙ピラー
        drawRect(
            color = spineColor,
            topLeft = Offset(pad + boxW * 0.18f, pad + boxH * 0.35f),
            size = Size(boxW * 0.12f, boxH * 0.48f)
        )
        // Play-cut prism triangle / 再生カットプリズム三角形
        val prism = Path().apply {
            moveTo(pad + boxW * 0.40f, pad + boxH * 0.35f)
            lineTo(pad + boxW * 0.80f, pad + boxH * 0.59f)
            lineTo(pad + boxW * 0.40f, pad + boxH * 0.83f)
            close()
        }
        drawPath(path = prism, color = playColor)
    }
}

/**
 * Studio rounded pill outline button (used in Project Manager, Quick Export, and Deliver).
 * プロジェクトマネージャー、クイックエクスポート、デリバー等で使用されるカプセル型アウトラインボタン。
 */
@Composable
fun ResolvePillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPrimaryAccent: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 26.dp
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val borderColor = when {
        !enabled -> ResolveColors.TextDisabled
        isPrimaryAccent -> ResolveColors.CoralRed
        hovered -> ResolveColors.TextSecondary
        else -> ResolveColors.SubtleBorder
    }
    val bgColor = when {
        !enabled -> ResolveColors.InputFieldBg
        hovered -> ResolveColors.ElevatedCardBg
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .border(BorderStroke(1.dp, borderColor), RoundedCornerShape(50))
            .hoverable(interactionSource)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled,
            maxLines = 1
        )
    }
}

/**
 * Top toolbar panel toggle item (icon + label, white when active, muted gray when inactive).
 * 上部ツールバーのパネル開閉トグルボタン（アイコン＋自動翻訳ラベル、ホバー＆ツールチップ対応）。
 */
@Composable
fun ResolveToolbarToggle(
    label: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tooltip: String? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val fg = when {
        active -> ResolveColors.TextPrimary
        hovered -> ResolveColors.TextSecondary
        else -> ResolveColors.TextMuted
    }
    val content: @Composable () -> Unit = {
        Row(
            modifier = modifier
                .height(28.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (hovered) Color(0x18FFFFFF) else Color.Transparent)
                .hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) ResolveColors.TextPrimary else fg,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = rAuto(label),
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = fg,
                maxLines = 1
            )
        }
    }
    if (tooltip != null) {
        ResolvePlainTooltip(tooltip = rAuto(tooltip), content = content)
    } else {
        content()
    }
}

/**
 * Dark-styled Material3 plain tooltip wrapper used across toolbar buttons and compact icon controls.
 * ツールバーボタンやアイコンコントロールにダークテーマのツールチップを付与するラッパー。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResolvePlainTooltip(
    tooltip: String,
    content: @Composable () -> Unit
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = {
            PlainTooltip(
                containerColor = ResolveColors.PanelHeaderBg,
                contentColor = ResolveColors.TextPrimary
            ) {
                Text(tooltip, fontSize = 11.sp)
            }
        },
        state = rememberTooltipState()
    ) {
        content()
    }
}

/**
 * Standard 28dp dock panel title bar with optional muted subtitle and right-aligned action slot.
 * メディアプール・エフェクト・インスペクタ等の各ドック上部に配置される高さ28dpの標準パネルヘッダー。
 */
@Composable
fun ResolvePanelHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .background(ResolveColors.PanelHeaderBg)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rAuto(title),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = ResolveColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = rAuto(subtitle),
                fontSize = 11.sp,
                color = ResolveColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/**
 * Collapsible Inspector section header with enable dot, `Alt+Click` bulk expand/collapse, preset menu & reset button.
 * 有効化ドット、`Alt`+クリックによる全セクション一括開閉、プリセット保存／適用メニュー、リセットボタンを備えたインスペクタセクション。
 */
@Composable
fun ResolveInspectorSection(
    title: String,
    enabled: Boolean = true,
    onToggleEnabled: ((Boolean) -> Unit)? = null,
    initiallyExpanded: Boolean = true,
    onReset: (() -> Unit)? = null,
    presets: List<InspectorPreset> = emptyList(),
    onSavePreset: ((String) -> Unit)? = null,
    onApplyPreset: ((InspectorPreset) -> Unit)? = null,
    onDeletePreset: ((InspectorPreset) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val bulkSignal = LocalInspectorBulkExpandSignal.current
    val bulkTrigger = LocalInspectorBulkExpandTrigger.current
    val displayTitle = rAuto(title)
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var presetMenuOpen by remember { mutableStateOf(false) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var presetNameDraft by remember { mutableStateOf("") }

    LaunchedEffect(bulkSignal.first) {
        if (bulkSignal.first > 0L) {
            expanded = bulkSignal.second
        }
    }

    if (showSavePresetDialog && onSavePreset != null) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            containerColor = ResolveColors.PanelBodyBg,
            titleContentColor = ResolveColors.TextPrimary,
            textContentColor = ResolveColors.TextSecondary,
            title = {
                Text(
                    text = "${rAuto("Save Preset...")} — $displayTitle",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = rStr("Preset Name", "プリセット名"),
                        fontSize = 11.sp,
                        color = ResolveColors.TextSecondary
                    )
                    ResolveTextField(
                        value = presetNameDraft,
                        onValueChange = { presetNameDraft = it },
                        placeholder = "$displayTitle Preset",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                ResolvePillButton(
                    text = rStr("Save", "保存"),
                    isPrimaryAccent = true,
                    onClick = {
                        val finalName = presetNameDraft.trim().ifEmpty { "$displayTitle Preset" }
                        onSavePreset(finalName)
                        showSavePresetDialog = false
                    }
                )
            },
            dismissButton = {
                ResolvePillButton(
                    text = rStr("Cancel", "キャンセル"),
                    onClick = { showSavePresetDialog = false }
                )
            }
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onToggleEnabled != null) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (enabled) ResolveColors.CoralRed else ResolveColors.TextDisabled)
                        .clickable { onToggleEnabled(!enabled) }
                )
                Spacer(Modifier.width(6.dp))
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        var lastTapMs = 0L
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val evMods = currentEvent.keyboardModifiers
                            val now = down.uptimeMillis
                            val isDouble = now - lastTapMs in 1L..320L
                            lastTapMs = if (isDouble) 0L else now
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    ch.consume()
                                    val nextExp = !expanded
                                    if (evMods.isAltPressed && bulkTrigger != null) {
                                        bulkTrigger.invoke(nextExp)
                                    } else {
                                        expanded = nextExp
                                    }
                                    break
                                }
                            }
                        }
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = displayTitle,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (enabled) ResolveColors.TextPrimary else ResolveColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (onSavePreset != null) {
                Box {
                    Row(
                        modifier = Modifier
                            .height(18.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (presets.isNotEmpty()) Color(0x22EE5340) else Color(0x16FFFFFF))
                            .border(
                                0.5.dp,
                                if (presets.isNotEmpty()) ResolveColors.CoralRed.copy(alpha = 0.65f) else ResolveColors.SubtleBorder,
                                RoundedCornerShape(3.dp)
                            )
                            .clickable { presetMenuOpen = true }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = rAuto("Inspector Presets"),
                            tint = if (presets.isNotEmpty()) Color(0xFFF5A623) else ResolveColors.TextMuted,
                            modifier = Modifier.size(11.dp)
                        )
                        if (presets.isNotEmpty()) {
                            Text(
                                text = presets.size.toString(),
                                fontSize = 9.sp,
                                color = ResolveColors.TextSecondary
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = presetMenuOpen,
                        onDismissRequest = { presetMenuOpen = false },
                        modifier = Modifier
                            .widthIn(min = 190.dp, max = 270.dp)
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
                                presetMenuOpen = false
                                presetNameDraft = "$displayTitle ${presets.size + 1}"
                                showSavePresetDialog = true
                            },
                            modifier = Modifier.height(28.dp)
                        )
                        if (presets.isNotEmpty()) {
                            HorizontalDivider(color = ResolveColors.SubtleBorder, thickness = 0.5.dp)
                            presets.forEach { preset ->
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
                                            if (onDeletePreset != null) {
                                                Spacer(Modifier.width(6.dp))
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = rAuto("Delete Preset"),
                                                    tint = ResolveColors.TextMuted,
                                                    modifier = Modifier
                                                        .size(13.dp)
                                                        .clickable {
                                                            onDeletePreset(preset)
                                                        }
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        presetMenuOpen = false
                                        onApplyPreset?.invoke(preset)
                                    },
                                    modifier = Modifier.height(28.dp)
                                )
                            }
                        } else {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = rStr("No saved presets yet", "保存されたプリセットはありません"),
                                        fontSize = 10.sp,
                                        color = ResolveColors.TextMuted
                                    )
                                },
                                onClick = { presetMenuOpen = false },
                                enabled = false,
                                modifier = Modifier.height(26.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.width(5.dp))
            }
            if (onReset != null) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reset $displayTitle",
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .clickable(onClick = onReset)
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = ResolveColors.TextMuted,
                modifier = Modifier
                    .size(15.dp)
                    .clickable { expanded = !expanded }
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ResolveColors.PanelBodyBg)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                content = content
            )
        }
    }
}

/**
 * Crash-proof Compose Canvas text helper that guarantees `maxWidth >= minWidth(0)` and never
 * exceeds Compose `Constraints` limits (262,142 px) even when clips/ticks scroll far off-screen
 * or freeform Google Book OS windows are resized down to tiny dimensions.
 *
 * 画面外への高速スクロール時やフリーフォームウィンドウの極小リサイズ時にも Compose `Constraints` 上限（262,142 px）や
 * 負のサイズ例外を起こさず安全に単一行テキストを描画する `DrawScope` 拡張ヘルパー。
 */
fun DrawScope.safeDrawText(
    textMeasurer: TextMeasurer,
    text: String,
    topLeft: Offset,
    style: TextStyle,
    maxWidthPx: Float = Float.POSITIVE_INFINITY
) {
    if (text.isEmpty() || !topLeft.x.isFinite() || !topLeft.y.isFinite()) return
    if (size.width <= 4f || size.height <= 4f) return
    if (topLeft.x < -4096f || topLeft.y < -512f) return
    val availW = minOf(maxWidthPx, size.width - topLeft.x)
    val availH = size.height - topLeft.y
    if (!availW.isFinite() || !availH.isFinite() || availW < 4f || availH < 4f) return
    drawText(
        textMeasurer = textMeasurer,
        text = text,
        style = style,
        topLeft = topLeft,
        overflow = TextOverflow.Clip,
        softWrap = false,
        maxLines = 1,
        size = Size(availW.coerceIn(1f, 8192f), availH.coerceIn(1f, 2048f))
    )
}

/**
 * Compact studio parameter slider + clickable numeric spinbox + optional `[◆]` keyframe diamond + reset icon.
 * Supports label horizontal drag scrubbing (`Shift` = 10x fine, `Alt` = 3x coarse), double-click to reset,
 * mouse wheel / trackpad scroll adjustment, and `Up`/`Down` arrow stepping inside the numeric field.
 *
 * スタジオ仕様の高密度パラメータスライダー＋クリック編集対応数値スピンボックス＋キーフレーム菱形 `[◆]`＋リセットボタン。
 * ラベル横ドラッグによる連続スクラブ（`Shift` で10倍微調整、`Alt` で3倍高速調整）、ダブルクリック初期化、
 * マウスホイール増減、および数値欄での上下矢印キー増減に対応します。
 */
@Composable
fun ResolveParameterSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    defaultValue: Float,
    decimals: Int = 2,
    enabled: Boolean = true,
    isKeyframed: Boolean = false,
    isAtKeyframe: Boolean = false,
    onToggleKeyframe: (() -> Unit)? = null
) {
    val safeStart = if (valueRange.start.isFinite()) valueRange.start else 0f
    val safeEnd = if (valueRange.endInclusive.isFinite() && valueRange.endInclusive > safeStart) {
        valueRange.endInclusive
    } else {
        safeStart + 0.0001f
    }
    val safeRange = safeStart..safeEnd
    val safeValue = if (value.isFinite()) value.coerceIn(safeStart, safeEnd) else safeStart
    val safeDefault = if (defaultValue.isFinite()) defaultValue.coerceIn(safeStart, safeEnd) else safeStart
    val safeDecimals = decimals.coerceIn(0, 6)

    val focusManager = LocalFocusManager.current
    var isEditingText by remember { mutableStateOf(false) }
    var textDraft by remember(safeValue, safeDecimals, isEditingText) {
        mutableStateOf(String.format(Locale.US, "%.${safeDecimals}f", safeValue))
    }

    fun commitTextDraft() {
        val parsed = textDraft.trim().toFloatOrNull()
        if (parsed != null && parsed.isFinite()) {
            onValueChange(parsed.coerceIn(safeStart, safeEnd))
        } else {
            textDraft = String.format(Locale.US, "%.${safeDecimals}f", safeValue)
        }
        isEditingText = false
    }

    val latestValue by rememberUpdatedState(safeValue)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestStart by rememberUpdatedState(safeStart)
    val latestEnd by rememberUpdatedState(safeEnd)
    val latestDefault by rememberUpdatedState(safeDefault)
    val latestEnabled by rememberUpdatedState(enabled)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = if (enabled) ResolveColors.TextSecondary else ResolveColors.TextDisabled,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .width(if (onToggleKeyframe != null) 78.dp else 86.dp)
                .pointerInput(Unit) {
                    var lastTapMs = 0L
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!latestEnabled) return@awaitEachGesture
                        val now = down.uptimeMillis
                        if (now - lastTapMs in 1L..300L) {
                            down.consume()
                            lastTapMs = 0L
                            latestOnValueChange(latestDefault)
                            return@awaitEachGesture
                        }
                        lastTapMs = now
                        val startVal = latestValue
                        var prevX = down.position.x
                        var accumVal = startVal
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                            if (!ch.pressed) break
                            val stepDx = ch.position.x - prevX
                            prevX = ch.position.x
                            if (kotlin.math.abs(stepDx) > 0.25f && stepDx.isFinite()) {
                                ch.consume()
                                val mods = ev.keyboardModifiers
                                val sens = when {
                                    mods.isShiftPressed -> 1800f // 10x fine precision
                                    mods.isAltPressed -> 60f     // 3x coarse scrub
                                    else -> 180f
                                }
                                val span = (latestEnd - latestStart).coerceAtLeast(0.0001f)
                                accumVal = (accumVal + (stepDx / sens) * span).coerceIn(latestStart, latestEnd)
                                if (accumVal.isFinite()) latestOnValueChange(accumVal)
                            }
                        }
                    }
                }
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(20.dp)
                .pointerInput(Unit) {
                    var lastTapMs = 0L
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!latestEnabled) return@awaitEachGesture
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val pad = 6.dp.toPx()
                        val trackW = (w - pad * 2f).coerceAtLeast(1f)
                        fun xToVal(px: Float): Float {
                            val frac = ((px - pad) / trackW).coerceIn(0f, 1f)
                            return (latestStart + frac * (latestEnd - latestStart)).coerceIn(latestStart, latestEnd)
                        }
                        val now = down.uptimeMillis
                        if (now - lastTapMs in 1L..280L) {
                            down.consume()
                            lastTapMs = 0L
                            latestOnValueChange(latestDefault)
                            return@awaitEachGesture
                        }
                        lastTapMs = now
                        down.consume()
                        val initVal = xToVal(down.position.x)
                        if (initVal.isFinite()) latestOnValueChange(initVal)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                            if (!ch.pressed) break
                            ch.consume()
                            val v = xToVal(ch.position.x)
                            if (v.isFinite()) latestOnValueChange(v)
                        }
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Scroll && latestEnabled) {
                                val delta = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                                val scroll = if (kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)) delta.x else -delta.y
                                if (kotlin.math.abs(scroll) > 0.01f && scroll.isFinite()) {
                                    ev.changes.forEach { it.consume() }
                                    val mods = ev.keyboardModifiers
                                    val stepScale = when {
                                        mods.isShiftPressed -> 0.002f
                                        mods.isAltPressed -> 0.05f
                                        else -> 0.015f
                                    }
                                    val span = (latestEnd - latestStart).coerceAtLeast(0.0001f)
                                    val next = (latestValue + scroll * stepScale * span).coerceIn(latestStart, latestEnd)
                                    if (next.isFinite()) latestOnValueChange(next)
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.width <= 4f || size.height <= 4f) return@Canvas
                val pad = 6.dp.toPx()
                val trackW = (size.width - pad * 2f).coerceAtLeast(1f)
                val cy = size.height / 2f
                val span = (safeEnd - safeStart).coerceAtLeast(0.0001f)
                val frac = ((safeValue - safeStart) / span).coerceIn(0f, 1f)
                val defFrac = ((safeDefault - safeStart) / span).coerceIn(0f, 1f)
                val thumbX = pad + frac * trackW
                val defX = pad + defFrac * trackW

                drawLine(
                    color = ResolveColors.InputFieldBg,
                    start = Offset(pad, cy),
                    end = Offset(pad + trackW, cy),
                    strokeWidth = 3.5.dp.toPx()
                )
                drawLine(
                    color = if (enabled) ResolveColors.TextMuted else ResolveColors.TextDisabled.copy(alpha = 0.4f),
                    start = Offset(kotlin.math.min(defX, thumbX), cy),
                    end = Offset(kotlin.math.max(defX, thumbX), cy),
                    strokeWidth = 3.5.dp.toPx()
                )
                drawCircle(
                    color = if (enabled) {
                        if (kotlin.math.abs(safeValue - safeDefault) > span * 0.002f) ResolveColors.CoralRed else ResolveColors.TextPrimary
                    } else ResolveColors.TextDisabled,
                    radius = 5.dp.toPx(),
                    center = Offset(thumbX, cy)
                )
            }
        }
        Box(
            modifier = Modifier
                .width(50.dp)
                .height(20.dp)
                .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
                .border(
                    0.5.dp,
                    if (isEditingText) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                    RoundedCornerShape(3.dp)
                )
                .clickable(enabled = enabled && !isEditingText) {
                    textDraft = String.format(Locale.US, "%.${safeDecimals}f", safeValue)
                    isEditingText = true
                },
            contentAlignment = Alignment.Center
        ) {
            if (isEditingText && enabled) {
                BasicTextField(
                    value = textDraft,
                    onValueChange = { textDraft = it },
                    singleLine = true,
                    cursorBrush = SolidColor(ResolveColors.CoralRed),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        commitTextDraft()
                        focusManager.clearFocus()
                    }),
                    textStyle = TextStyle(
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 3.dp)
                        .onPreviewKeyEvent { kev ->
                            if (kev.type == KeyEventType.KeyDown && (kev.key == Key.DirectionUp || kev.key == Key.DirectionDown)) {
                                val sign = if (kev.key == Key.DirectionUp) 1f else -1f
                                val baseUnit = Math.pow(10.0, -safeDecimals.coerceAtMost(3).toDouble()).toFloat()
                                val mult = if (kev.isShiftPressed) 10f else 1f
                                val curNum = textDraft.trim().toFloatOrNull() ?: safeValue
                                val stepped = (curNum + sign * baseUnit * mult).coerceIn(safeStart, safeEnd)
                                textDraft = String.format(Locale.US, "%.${safeDecimals}f", stepped)
                                latestOnValueChange(stepped)
                                true
                            } else false
                        }
                        .trackResolveTextFieldFocus { focused ->
                            if (!focused && isEditingText) {
                                commitTextDraft()
                            }
                        }
                )
            } else {
                Text(
                    text = String.format(Locale.US, "%.${safeDecimals}f", safeValue),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (enabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled
                )
            }
        }
        if (onToggleKeyframe != null) {
            val diamondColor = when {
                !enabled -> ResolveColors.TextDisabled
                isAtKeyframe -> ResolveColors.CoralRed
                isKeyframed -> Color(0xFFE5A93B)
                else -> ResolveColors.TextMuted
            }
            Canvas(
                modifier = Modifier
                    .size(12.dp)
                    .clickable(enabled = enabled, onClick = onToggleKeyframe)
            ) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val r = size.minDimension * 0.42f
                val path = Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx + r, cy)
                    lineTo(cx, cy + r)
                    lineTo(cx - r, cy)
                    close()
                }
                drawPath(path = path, color = diamondColor)
            }
        }
        Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Reset $label",
            tint = if (safeValue != safeDefault && enabled) ResolveColors.TextSecondary else ResolveColors.TextDisabled,
            modifier = Modifier
                .size(12.dp)
                .clickable(enabled = enabled) { onValueChange(safeDefault) }
        )
    }
}

/**
 * Focus-guarded single-line text input that notifies root keyboard dispatcher so single-letter
 * NLE shortcuts (Space, J/K/L, I/O, A/T/W/B) never steal characters while typing.
 *
 * ルートのキーボードショートカットディスパッチャと連動するフォーカス保護付き1行テキスト入力フィールド。
 * 入力中は `Space` や `J`/`K`/`L` 等の単一キー編集ショートカットを自動的にブロックします。
 */
@Composable
fun ResolveTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    monospace: Boolean = false,
    enabled: Boolean = true
) {
    var isFocused by remember { mutableStateOf(false) }
    val borderColor = if (isFocused) ResolveColors.CoralRed else ResolveColors.SubtleBorder
    Box(
        modifier = modifier
            .height(26.dp)
            .background(ResolveColors.InputFieldBg, RoundedCornerShape(3.dp))
            .border(1.dp, borderColor, RoundedCornerShape(3.dp))
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty() && placeholder.isNotEmpty()) {
            Text(
                text = placeholder,
                fontSize = 11.sp,
                color = ResolveColors.TextMuted,
                maxLines = 1
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            cursorBrush = SolidColor(ResolveColors.CoralRed),
            textStyle = TextStyle(
                color = if (enabled) ResolveColors.TextPrimary else ResolveColors.TextDisabled,
                fontSize = 11.sp,
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif
            ),
            modifier = Modifier
                .fillMaxWidth()
                .trackResolveTextFieldFocus { focused ->
                    isFocused = focused
                }
        )
    }
}

/**
 * Desktop mouse/trackpad secondary right-click AND touch/stylus long-press context menu trigger.
 * デスクトップのマウス／トラックパッド右クリックおよびタッチ／スタイラス長押しの両方でコンテキストメニューを開くモディファイア。
 */
fun Modifier.desktopContextMenu(
    onSecondaryClick: (Offset) -> Unit
): Modifier = composed {
    val latestOnSecondaryClick by rememberUpdatedState(onSecondaryClick)
    this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    val change = event.changes.firstOrNull() ?: continue
                    change.consume()
                    latestOnSecondaryClick(change.position)
                    continue
                }
                if (event.type == PointerEventType.Press && event.changes.size == 1) {
                    val down = event.changes.first()
                    if (down.type == PointerType.Touch || down.type == PointerType.Stylus) {
                        val startPos = down.position
                        val slop = viewConfiguration.touchSlop
                        var cancelled = false
                        val releasedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val next = awaitPointerEvent()
                                val cur = next.changes.firstOrNull { it.id == down.id }
                                if (cur == null || !cur.pressed) break
                                if ((cur.position - startPos).getDistance() > slop || next.changes.count { it.pressed } > 1) {
                                    cancelled = true
                                    break
                                }
                            }
                            true
                        }
                        if (releasedEarly == null && !cancelled) {
                            latestOnSecondaryClick(startPos)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Standard 16 Clip / Bin / Track colors.
 * クリップ・ビン・トラック用の標準16色パレット。
 */
val ResolveStandardClipColors: List<Pair<String, Color>> = listOf(
    "Orange" to Color(0xFFE67E22),
    "Apricot" to Color(0xFFF39C6B),
    "Yellow" to Color(0xFFF1C40F),
    "Lime" to Color(0xFF9BC53D),
    "Olive" to Color(0xFF6B8E23),
    "Green" to Color(0xFF2ECC71),
    "Teal" to Color(0xFF1ABC9C),
    "Navy" to Color(0xFF2C5282),
    "Blue" to Color(0xFF3498DB),
    "Purple" to Color(0xFF8E44AD),
    "Violet" to Color(0xFF9B59B6),
    "Pink" to Color(0xFFE84393),
    "Tan" to Color(0xFFD2B48C),
    "Beige" to Color(0xFFE5D3B3),
    "Brown" to Color(0xFF8D5524),
    "Chocolate" to Color(0xFF5D3A1A)
)

/**
 * Standard 16 Flag colors.
 * フラグ・マーカー用の標準16色パレット。
 */
val ResolveStandardFlagColors: List<Pair<String, Color>> = listOf(
    "Blue" to Color(0xFF3498DB),
    "Cyan" to Color(0xFF00BCD4),
    "Green" to Color(0xFF2ECC71),
    "Yellow" to Color(0xFFF1C40F),
    "Red" to Color(0xFFE74C3C),
    "Pink" to Color(0xFFE84393),
    "Purple" to Color(0xFF9B59B6),
    "Fuchsia" to Color(0xFFD946EF),
    "Rose" to Color(0xFFF43F5E),
    "Lavender" to Color(0xFFA78BFA),
    "Sky" to Color(0xFF38BDF8),
    "Mint" to Color(0xFF34D399),
    "Lemon" to Color(0xFFFDE047),
    "Sand" to Color(0xFFD6B588),
    "Cocoa" to Color(0xFF785549),
    "Cream" to Color(0xFFF5F0E1)
)

/**
 * Resolves a case-insensitive clip or flag color name into its [Color] swatch, or `null` if unset.
 * クリップカラー名またはフラグカラー名（大文字小文字不問）から対応する [Color] を返します。
 */
fun resolveClipColorOrNull(name: String?): Color? {
    if (name.isNullOrBlank()) return null
    return ResolveStandardClipColors.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
        ?: ResolveStandardFlagColors.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
}

/**
 * Converts a local pointer [Offset] captured by [desktopContextMenu] into a [DpOffset]
 * so `DropdownMenu` opens directly under the right-click cursor position.
 *
 * [desktopContextMenu] で取得したローカルピクセル座標 [Offset] を [DpOffset] に変換し、
 * 右クリックしたカーソル直下にコンテキストメニューを表示させます。
 */
@Composable
fun cursorOffsetToDpOffset(offsetPx: Offset): DpOffset {
    val density = LocalDensity.current
    if (!offsetPx.x.isFinite() || !offsetPx.y.isFinite()) return DpOffset(0.dp, 0.dp)
    return with(density) {
        DpOffset(
            x = offsetPx.x.coerceAtLeast(0f).toDp(),
            y = offsetPx.y.coerceAtLeast(0f).toDp()
        )
    }
}

/**
 * Hierarchical context menu item supporting nested cascading `▸` submenus, checkmarks,
 * color swatches, keyboard shortcut hints, and section dividers.
 *
 * ネストされた `▸` サブメニュー、チェックマーク、カラースウォッチ、ショートカット表記、区切り線に対応したコンテキストメニュー項目。
 */
data class ResolveContextMenuEntry(
    val label: String,
    val shortcut: String = "",
    val enabled: Boolean = true,
    val isChecked: Boolean? = null,
    val swatchColor: Color? = null,
    val isHeader: Boolean = false,
    val isDividerAfter: Boolean = false,
    val children: List<ResolveContextMenuEntry> = emptyList(),
    val onClick: () -> Unit = {}
)

/**
 * Cursor-anchored desktop context menu supporting hover/click cascading submenus.
 * カーソル位置にアンカー表示され、ホバーおよびクリックで多階層サブメニューを展開するデスクトップ型コンテキストメニュー。
 */
@Composable
fun ResolveCursorContextMenu(
    expanded: Boolean,
    cursorOffsetPx: Offset = Offset.Zero,
    onDismissRequest: () -> Unit,
    items: List<ResolveContextMenuEntry>
) {
    if (!expanded || items.isEmpty()) return
    DropdownMenu(
        expanded = true,
        onDismissRequest = onDismissRequest,
        offset = cursorOffsetToDpOffset(cursorOffsetPx),
        modifier = Modifier
            .widthIn(min = 228.dp, max = 310.dp)
            .background(ResolveColors.PanelHeaderBg)
            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
    ) {
        ResolveContextMenuColumnContent(
            items = items,
            onDismissAll = onDismissRequest,
            depth = 0
        )
    }
}

@Composable
private fun ResolveContextMenuColumnContent(
    items: List<ResolveContextMenuEntry>,
    onDismissAll: () -> Unit,
    depth: Int
) {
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
            val isSubOpen = openSubmenuIndex == index && hasChildren
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()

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
                val highlighted = (hovered || isSubOpen) && item.enabled
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(25.dp)
                        .background(
                            if (highlighted) ResolveColors.CoralRed.copy(alpha = 0.88f)
                            else Color.Transparent
                        )
                        .hoverable(interaction)
                        .clickable(enabled = item.enabled) {
                            if (hasChildren) {
                                openSubmenuIndex = if (openSubmenuIndex == index) null else index
                            } else {
                                onDismissAll()
                                item.onClick()
                            }
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.swatchColor != null) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(item.swatchColor)
                                .border(
                                    0.5.dp,
                                    if (item.isChecked == true) Color.White else Color(0x66000000),
                                    RoundedCornerShape(2.dp)
                                )
                        )
                        Spacer(Modifier.width(7.dp))
                    } else if (items.any { it.isChecked != null }) {
                        Box(modifier = Modifier.width(15.dp), contentAlignment = Alignment.CenterStart) {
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
                        text = item.label,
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
                        Spacer(Modifier.width(10.dp))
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

                if (isSubOpen && depth < 4) {
                    DropdownMenu(
                        expanded = true,
                        onDismissRequest = { openSubmenuIndex = null },
                        offset = DpOffset(224.dp, (-25).dp),
                        properties = PopupProperties(focusable = false),
                        modifier = Modifier
                            .widthIn(min = 196.dp, max = 280.dp)
                            .background(ResolveColors.PanelHeaderBg)
                            .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                    ) {
                        ResolveContextMenuColumnContent(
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

/**
 * `PRX` / `OPT` Media Pool & Timeline proxy/optimized media badge pill.
 * メディアプールおよびタイムラインクリップ上に表示されるプロキシ（`PRX`）／最適化メディア（`OPT`）状態バッジ。
 */
@Composable
fun ResolveProxyBadgePill(
    hasProxy: Boolean,
    proxyStatus: String = "None",
    proxiesDisabledGlobally: Boolean = false,
    hasOptimized: Boolean = false,
    modifier: Modifier = Modifier
) {
    val isGenerating = proxyStatus.equals("Generating", ignoreCase = true)
    if (!hasProxy && !isGenerating && !hasOptimized) return
    val text = when {
        isGenerating -> "PRX…"
        hasProxy && proxiesDisabledGlobally -> "PRX OFF"
        hasProxy -> "PRX"
        else -> "OPT"
    }
    val bg = when {
        isGenerating -> Color(0xFFD97706)
        hasProxy && proxiesDisabledGlobally -> Color(0x99383B42)
        hasProxy -> Color(0xCC6D28D9)
        else -> Color(0xCC0284C7)
    }
    Box(
        modifier = modifier
            .background(bg, RoundedCornerShape(2.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = if (proxiesDisabledGlobally && !isGenerating) ResolveColors.TextMuted else Color.White,
            maxLines = 1
        )
    }
}

/**
 * Google Book OS / Desktop Timeline & Node Graph viewport gestures:
 * - Ctrl/Alt/Cmd + Scroll Wheel -> Cursor-anchored zoom
 * - 2-Finger Trackpad Scroll / Shift+Wheel -> Horizontal & vertical pan (or track height zoom when [onTrackHeightZoom] is supplied)
 * - Middle-Click Drag -> 2D pan
 * - 2-Finger Touchscreen / Trackpad Pinch -> Cursor-anchored zoom
 *
 * デスクトップ／タッチ対応のタイムライン＆ノードグラフ共通ビューポートジェスチャー:
 * - `Alt`/`Ctrl`/`Cmd`＋ホイール: カーソル位置を基準とした拡大縮小
 * - `Shift`＋ホイール: トラック高さズーム（または水平スクロール）
 * - 2本指スクロール／中ボタンドラッグ: 2Dパン移動
 * - 2本指ピンチ操作: ピンチ中心を基準とした拡大縮小
 */
fun Modifier.resolveViewportGestures(
    onCursorAnchoredZoom: (zoomFactor: Float, cursorX: Float) -> Unit,
    onPanPx: (deltaX: Float, deltaY: Float) -> Unit,
    onTrackHeightZoom: ((scaleDelta: Float) -> Unit)? = null
): Modifier = composed {
    val latestOnZoom by rememberUpdatedState(onCursorAnchoredZoom)
    val latestOnPan by rememberUpdatedState(onPanPx)
    val latestOnTrackHeight by rememberUpdatedState(onTrackHeightZoom)
    this.pointerInput(Unit) {
        awaitPointerEventScope {
            var lastMiddlePos: Offset? = null
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Scroll) {
                    val change = event.changes.firstOrNull() ?: continue
                    val delta = change.scrollDelta
                    val mods = event.keyboardModifiers
                    val trackHeightCb = latestOnTrackHeight
                    if (mods.isAltPressed || (trackHeightCb == null && (mods.isCtrlPressed || mods.isMetaPressed))) {
                        val factor = if (delta.y < 0f) 1.15f else (1f / 1.15f)
                        if (change.position.x.isFinite()) {
                            latestOnZoom(factor, change.position.x)
                        }
                    } else if (mods.isShiftPressed && trackHeightCb != null) {
                        val factor = if (delta.y < 0f) 1.10f else (1f / 1.10f)
                        trackHeightCb(factor)
                    } else if (mods.isShiftPressed || (trackHeightCb != null && (mods.isCtrlPressed || mods.isMetaPressed))) {
                        if (delta.y.isFinite()) latestOnPan(delta.y * 48f, 0f)
                    } else {
                        if (delta.x.isFinite() && delta.y.isFinite()) {
                            latestOnPan(delta.x * 44f, delta.y * 32f)
                        }
                    }
                    change.consume()
                }
                if (event.buttons.isTertiaryPressed) {
                    val pos = event.changes.firstOrNull()?.position
                    if (pos != null && pos.x.isFinite() && pos.y.isFinite()) {
                        lastMiddlePos?.let { prev ->
                            val drag = pos - prev
                            if (drag.x.isFinite() && drag.y.isFinite()) {
                                latestOnPan(-drag.x, -drag.y)
                            }
                        }
                        lastMiddlePos = pos
                        event.changes.forEach { it.consume() }
                    }
                } else {
                    lastMiddlePos = null
                }
                val pressed = event.changes.filter { it.pressed }
                if (pressed.size >= 2) {
                    val zoom = event.calculateZoom()
                    val centroid = event.calculateCentroid(useCurrent = true)
                    if (zoom.isFinite() &&
                        zoom in 0.05f..20f &&
                        zoom != 1f &&
                        centroid != Offset.Unspecified &&
                        centroid.x.isFinite() &&
                        centroid.y.isFinite()
                    ) {
                        latestOnZoom(zoom, centroid.x)
                        pressed.forEach { it.consume() }
                    }
                }
            }
        }
    }
}

/**
 * Desktop-grade [Dialog] wrapper that guarantees hardware `Escape` key dismissal on Google Book OS / Android Desktop
 * sub-windows whether a child text field is focused (`onPreviewKeyEvent`) or no child has focus yet (`OnUnhandledKeyEventListener`).
 *
 * Google Book OS / Android デスクトップの独立ダイアログウィンドウにおいて、子テキスト欄フォーカス中（`onPreviewKeyEvent`）と
 * 未フォーカス状態（`OnUnhandledKeyEventListener`）の双方で物理 `Escape` キーによる確実な閉鎖を保証するダイアログラッパー。
 */
@Composable
fun ResolveDesktopDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit
) {
    val latestDismiss by rememberUpdatedState(onDismissRequest)
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        val dialogView = LocalView.current
        val escFocusRequester = remember { FocusRequester() }
        DisposableEffect(dialogView) {
            val listener = android.view.View.OnUnhandledKeyEventListener { _, event ->
                if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                    event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE
                ) {
                    latestDismiss()
                    true
                } else {
                    false
                }
            }
            dialogView.addOnUnhandledKeyEventListener(listener)
            onDispose {
                dialogView.removeOnUnhandledKeyEventListener(listener)
            }
        }
        LaunchedEffect(Unit) {
            runCatching { escFocusRequester.requestFocus() }
        }
        Box(
            modifier = Modifier
                .focusRequester(escFocusRequester)
                .focusable()
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                        latestDismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}
