/**
 * Color-Accurate Dark Post-Production Design System & Material3 Theme for BookCut Studio.
 *
 * Architectural Role:
 * - Defines neutral low-glare studio grays ([ResolveColors]) engineered so surrounding UI chrome never biases
 *   human chromatic adaptation while grading HDR/SDR video or inspecting Video Scopes.
 * - Standardizes semantic color tokens for Video/Audio/Subtitle timeline lanes, VFX flow-graph connector ports,
 *   Color Node RGB/Key pipes, Audio DSP blocks & loudness meters, and the 16-color Clip/Marker palettes.
 * - Configures dense desktop NLE typography ([ResolveTypography], including monospace timecode labels) and the root
 *   Compose Material3 theme wrapper.
 *
 * BookCut Studio ポストプロダクション向けダークデザインシステム＆Material3テーマ
 *
 * アーキテクチャ上の役割:
 * - カラーグレーディングやスコープ確認時に視覚の色順応を妨げないニュートラルな低輝度グレー階層（[ResolveColors]）を定義します。
 * - ビデオ／オーディオ／字幕トラック色、VFXノードの入出力ポート色、カラーノードのRGB／キーパイプ色、オーディオメーター色、
 *   および全16色のクリップ／マーカー標準カラーパレットを一元管理します。
 * - 高密度デスクトップNLEに最適化したタイポグラフィ（[ResolveTypography]・等幅タイムコード対応）とルートテーマを提供します。
 */
package io.github.bookcut.studio.core.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Studio dark color palette and semantic surface hierarchy tokens for BookCut Studio.
 * BookCut Studio のサーフェス階層およびセマンティックカラートークン定義。
 */
object ResolveColors {
    // Structural & Surface Hierarchy / 構造・サーフェス背景階層（暗→明）
    val PureBlack = Color(0xFF000000)          // Active page pill & Scopes canvas / アクティブページピル・スコープ背景
    val DockGutter = Color(0xFF080808)         // 1dp structural divider between major docks / ドック境界線
    val GlobalBarBg = Color(0xFF17181A)        // Top toolbar (30dp) & Bottom 8-page switcher (37dp) / 上下グローバルバー
    val ViewerSurround = Color(0xFF1A1A1A)     // Viewer letterbox & VFX node grid background / ビューア余白・ノード背景
    val PanelHeaderBg = Color(0xFF1E1E22)      // Media Pool, Effects, Inspector, Render Settings headers / パネルヘッダー
    val InputFieldBg = Color(0xFF1F1F1F)       // Recessed spinboxes, search inputs, timecode fields / 入力フィールド背景
    val SubToolbarBg = Color(0xFF212126)       // Viewer header, Edit mode strip, Ruler, Color Node canvas / サブツールバー
    val PanelBodyBg = Color(0xFF28282E)        // Inspector body, Media Pool body, Timeline track lanes, Mixer / パネル本体
    val ElevatedCardBg = Color(0xFF2F3037)     // Hovered cards, active tool tiles, presets / ホバーカード・選択タイル
    val TokenChipBg = Color(0xFF3C3F44)        // Variable filename pill tokens (e.g. Timeline Name) / トークンチップ背景
    val SubtleBorder = Color(0xFF36373F)       // Pill button outlines, input borders, node borders / 境界線

    // Typography Hierarchy / テキスト明度階層
    val TextPrimary = Color(0xFFFFFFFF)        // Active controls, values, selected tabs / 主要テキスト・数値
    val TextSecondary = Color(0xFFC6C7CC)      // Inspector labels, clip names / ラベル・クリップ名
    val TextMuted = Color(0xFF929292)          // Inactive toolbar icons/labels, ruler ticks / 非アクティブ要素・目盛り
    val TextDisabled = Color(0xFF434346)       // Disabled controls (e.g. non-RAW tab on JPEG) / 無効化コントロール

    // Primary Brand & Selection Accents / ブランドアクセント・再生ヘッド・選択枠
    val CoralRed = Color(0xFFE64B3D)           // Active page underline, Playhead, selection/focus outline, Bus 1
    val CoralRedDim = Color(0xFF5A2320)        // Active destination track patch [V1]/[A1] maroon fill
    val AutoTrackActive = Color(0xFFD8D8DC)    // Active Auto-Select / Snapping / Linked icon tint

    // Timeline Track & Clip Semantic Colors / タイムライントラック・クリップ種別カラー
    val VideoTrackBar = Color(0xFF538AB1)
    val VideoClipFill = Color(0xFF4376A1)
    val VideoClipHeader = Color(0xFF335C80)
    val AudioTrackBar = Color(0xFF539E77)
    val AudioClipFill = Color(0xFF448F64)
    val AudioClipHeader = Color(0xFF2F6B49)
    val AudioWaveform = Color(0xFFDBF0E4)
    val SubtitleTrackBar = Color(0xFFC6BDA7)
    val SubtitleClipFill = Color(0xFF7D7463)

    // VFX Node & Connector Semantic Colors / VFXノード・コネクタポート識別色
    val FusionActiveNode = Color(0xFF79A8D0)
    val FusionIdleNode = Color(0xFF3A3D45)
    val FusionPipeYellowBg = Color(0xFFF8CD1C)   // Yellow Triangle: Primary / Background Input (sets DoD) / 黄: 背景入力
    val FusionPortGreenFg = Color(0xFF43C667)    // Green Triangle: Secondary / Foreground Input / 緑: 前景入力
    val FusionPortBlueMask = Color(0xFF4098F4)   // Blue Triangle: Effect Mask Input / 青: エフェクトマスク入力
    val FusionPortPinkGarbage = Color(0xFFE968B0)// Pink Triangle: Occlusion / Garbage Mask / 桃: ガベージマスク
    val FusionPortWhitePre = Color(0xFFE6E6EA)   // White Triangle: Pre-Mask / Auxiliary Map / 白: 補助マップ
    val FusionOutputSquare = Color(0xFFEFEFF2)   // White Square: Active Output / 白四角: 出力ポート
    val FusionErrorRed = Color(0xFFE63939)       // Red Square: Node Error / 赤: ノードエラー

    // Color Page Node Graph & Scopes Colors / カラーノードポート・ビデオスコープ波形色
    val ColorRgbPortGreen = Color(0xFF49C766)    // Top Green RGB input/output port / 緑: RGBパイプポート
    val ColorKeyPortBlue = Color(0xFF3F94F0)     // Bottom Blue Key/Alpha port / 青: アルファキーポート
    val ScopeRed = Color(0xFFFF4444)
    val ScopeGreen = Color(0xFF44FF66)
    val ScopeBlue = Color(0xFF4488FF)
    val ScopeLuma = Color(0xFFE8E8EC)
    val ScopeGraticule = Color(0xFF2A2B30)

    // Audio Signal Flow & Metering Accents / オーディオ信号処理ブロック・ピークメーター色
    val FairlightFxAmber = Color(0xFFECA600)
    val FairlightDynGreen = Color(0xFF189160)
    val FairlightEqCyan = Color(0xFF00E4F9)
    val FairlightSoloSafeBlue = Color(0xFF3A88E9)
    val FairlightSoloYellow = Color(0xFFE2B93B)
    val FairlightMuteRed = Color(0xFFD94336)
    val MeterSafeGreen = Color(0xFF27C956)
    val MeterWarnYellow = Color(0xFFF2C935)
    val MeterClipRed = Color(0xFFFF3B30)

    // Deliver Render Status / デリバー完了ステータス色
    val RenderCompleteGreen = Color(0xFF1C7520)

    // Standard 16 Clip & Node Colors / 標準16色クリップ＆ノードカラーパレット
    val ClipColorPalette: Map<String, Color> = linkedMapOf(
        "Orange" to Color(0xFFE67E22),
        "Apricot" to Color(0xFFF39C6B),
        "Yellow" to Color(0xFFF1C40F),
        "Lime" to Color(0xFF88C440),
        "Olive" to Color(0xFF6E8B3D),
        "Green" to Color(0xFF3FA36C),
        "Teal" to Color(0xFF2A9D8F),
        "Navy" to Color(0xFF345995),
        "Blue" to Color(0xFF4376A1),
        "Purple" to Color(0xFF7D5BA6),
        "Violet" to Color(0xFF9B59B6),
        "Pink" to Color(0xFFD96B98),
        "Tan" to Color(0xFFC2A878),
        "Beige" to Color(0xFFD5C4A1),
        "Brown" to Color(0xFF8D5B4C),
        "Chocolate" to Color(0xFF5D3A2E)
    )

    // Standard 16 Marker & Flag Colors / 標準16色マーカー＆フラグカラーパレット
    val MarkerColorPalette: Map<String, Color> = linkedMapOf(
        "Blue" to Color(0xFF3B82F6),
        "Cyan" to Color(0xFF06B6D4),
        "Green" to Color(0xFF22C55E),
        "Yellow" to Color(0xFFEAB308),
        "Red" to Color(0xFFEF4444),
        "Pink" to Color(0xFFEC4899),
        "Purple" to Color(0xFFA855F7),
        "Fuchsia" to Color(0xFFD946EF),
        "Rose" to Color(0xFFF43F5E),
        "Lavender" to Color(0xFFA78BFA),
        "Sky" to Color(0xFF38BDF8),
        "Mint" to Color(0xFF34D399),
        "Lemon" to Color(0xFFFDE047),
        "Sand" to Color(0xFFD6BC8B),
        "Cocoa" to Color(0xFF8C5843),
        "Cream" to Color(0xFFF5EFE0)
    )
}

/**
 * Compact desktop NLE typography scale (`10sp`–`14sp`) with monospace timecode/numeric support in `labelSmall`.
 * デスクトップNLE向けの高密度タイポグラフィ定義（`labelSmall` はタイムコード・数値表示用の等幅フォント）。
 */
val ResolveTypography = Typography(
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        color = ResolveColors.TextPrimary
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        color = ResolveColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        color = ResolveColors.TextSecondary
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        color = ResolveColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        color = ResolveColors.TextPrimary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        color = ResolveColors.TextMuted
    )
)

private val ResolveDarkColorScheme = darkColorScheme(
    primary = ResolveColors.CoralRed,
    onPrimary = ResolveColors.TextPrimary,
    secondary = ResolveColors.VideoTrackBar,
    tertiary = ResolveColors.AudioTrackBar,
    background = ResolveColors.GlobalBarBg,
    surface = ResolveColors.PanelBodyBg,
    surfaceVariant = ResolveColors.SubToolbarBg,
    onBackground = ResolveColors.TextPrimary,
    onSurface = ResolveColors.TextPrimary,
    onSurfaceVariant = ResolveColors.TextSecondary,
    outline = ResolveColors.SubtleBorder
)

/**
 * Root Compose Material3 theme wrapper applying BookCut Studio's dark color scheme and NLE typography.
 * BookCut Studio 全体のダークカラースキームとNLEタイポグラフィを適用するルート Material3 テーマComposable。
 */
@Composable
fun DaVinciResolveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ResolveDarkColorScheme,
        typography = ResolveTypography,
        content = content
    )
}
