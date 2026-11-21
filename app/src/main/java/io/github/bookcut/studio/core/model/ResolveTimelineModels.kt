/**
 * Timeline & Non-Linear Editorial (NLE) Data Models for BookCut Studio (Cut & Edit Pages).
 *
 * Architectural Role:
 * - Models multi-track Video (`V`), Audio (`A`), and Subtitle (`ST`) timelines ([TimelineModel], [TimelineTrack], [TimelineClip]).
 * - Encapsulates NLE trim/blade/selection tools ([EditToolMode], [SelectedEditPoint], [SelectedTimelineGap]),
 *   32-mode layer compositing ([CompositeMode]), transitions ([TransitionSpec]), Bézier parameter keyframes ([KeyframePoint]),
 *   and analytical variable-speed smoothstep ramp integration ([TimelineClip.integrateSpeedOffsetFrames]).
 *
 * BookCut Studio タイムライン＆ノンリニア編集（NLE）モデル（カット・エディットページ）
 *
 * アーキテクチャ上の役割:
 * - ビデオ（`V`）・オーディオ（`A`）・字幕（`ST`）のマルチトラック構造（[TimelineModel], [TimelineTrack], [TimelineClip]）を定義します。
 * - トリム／ブレード／編集点選択（[EditToolMode], [SelectedEditPoint], [SelectedTimelineGap]）、32種類の合成ブレンドモード（[CompositeMode]）、
 *   トランジション（[TransitionSpec]）、ベジェキーフレーム（[KeyframePoint]）、および解析的スムーズステップ積分による可変速度リタイム計算を保持します。
 */
package io.github.bookcut.studio.core.model

import kotlinx.serialization.Serializable

// ============================================================================
// PAGES 3 & 4: CUT & EDIT TIMELINE MODELS
// ページ3・4: カット＆エディット タイムライン編集モデル
// ============================================================================

/**
 * Fundamental timeline lane category (Video, Audio, or Subtitle).
 * タイムライントラックの基本種別（ビデオ・オーディオ・字幕）。
 */
@Serializable
enum class TrackType {
    VIDEO,
    AUDIO,
    SUBTITLE
}

/**
 * Active pointer editorial tool on the Cut and Edit timelines (`A`, `T`, `W`, `B`).
 * エディット／カットタイムラインの編集ポインタツールモード（選択 `A`・トリム `T`・ダイナミックトリム `W`・ブレード `B`）。
 */
@Serializable
enum class EditToolMode(val label: String, val shortcut: String) {
    SELECTION("Selection Mode", "A"),
    TRIM("Trim Edit Mode", "T"),
    DYNAMIC_TRIM("Dynamic Trim Mode", "W"),
    BLADE("Blade Edit Mode", "B")
}

/**
 * `Trim > Edit Point Type` (shortcut `U`):
 * Cycles through `Outgoing` (`]`) -> `Centered (Roll)` (`][`) -> `Incoming` (`[`).
 *
 * トリム編集点タイプ（ショートカット `U`）:
 * アウト側（`]`）→ センター／ロール（`][`）→ イン側（`[`）の順で切り替わります。
 */
@Serializable
enum class EditPointSide(val label: String, val bracketGlyph: String) {
    OUTGOING("Outgoing", "]"),
    ROLL("Centered (Roll)", "]["),
    INCOMING("Incoming", "[");

    fun nextCycle(hasOutgoing: Boolean = true, hasIncoming: Boolean = true): EditPointSide = when {
        hasOutgoing && !hasIncoming -> OUTGOING
        !hasOutgoing && hasIncoming -> INCOMING
        this == OUTGOING -> if (hasOutgoing && hasIncoming) ROLL else INCOMING
        this == ROLL -> INCOMING
        else -> OUTGOING
    }
}

/**
 * Represents a directly selected edit point (cut seam or clip head/tail boundary) on a timeline track,
 * distinct from selecting an entire clip body.
 *
 * クリップ本体ではなく、タイムライン上のカット点（編集点／イン・アウト端）を直接選択している状態を表します。
 */
@Serializable
data class SelectedEditPoint(
    val trackType: TrackType,
    val trackIndex: Int,
    val cutFrame: Long,
    val outgoingClipId: String? = null,
    val incomingClipId: String? = null,
    val side: EditPointSide = EditPointSide.ROLL,
    val isTransitionSelected: Boolean = false,
    val unlinkedOverride: Boolean = false
)

/**
 * Selected empty gap span between two clips on a track, supporting ripple-delete gap operations.
 * トラック上のクリップ間に存在する空白（ギャップ）の選択状態。リップル削除等に使用します。
 */
@Serializable
data class SelectedTimelineGap(
    val trackType: TrackType,
    val trackIndex: Int,
    val startFrame: Long,
    val endFrame: Long
) {
    val durationFrames: Long
        get() = (endFrame - startFrame).coerceAtLeast(0L)
}

/**
 * Marquee-selected audio frame range on the Audio Page for range mute, delete, or level trim.
 * オーディオページでの範囲選択（特定トラックまたは全アンロック音声トラックの開始〜終了フレーム）。
 */
@Serializable
data class FairlightTimeRange(
    val trackIndex: Int = 0, // 0 = all unlocked audio tracks, >=1 = specific audio track / 0=全トラック, >=1=個別トラック
    val startFrame: Long,
    val endFrame: Long,
    val trackIndices: Set<Int> = emptySet()
) {
    val durationFrames: Long
        get() = (endFrame - startFrame).coerceAtLeast(0L)

    fun matchesTrackIndex(index: Int): Boolean =
        if (trackIndices.isNotEmpty()) index in trackIndices else (trackIndex <= 0 || trackIndex == index)
}

/**
 * Stream filter when dragging a source clip onto the timeline (Video+Audio, Video Only, or Audio Only).
 * ソースビューアやメディアプールからタイムラインへ配置する際のストリーム選択モード。
 */
@Serializable
enum class MediaDragInsertMode {
    VIDEO_AND_AUDIO,
    VIDEO_ONLY,
    AUDIO_ONLY
}

/**
 * Attribute checklist for `Edit > Paste Attributes` (`Alt+V`), including keyframe timing stretch options.
 * 「属性をペースト」（`Alt+V`）ダイアログでコピー対象とする映像・音声属性およびキーフレーム伸縮設定。
 */
@Serializable
data class PasteAttributesSelection(
    val zoom: Boolean = true,
    val position: Boolean = true,
    val rotationAngle: Boolean = true,
    val pitchYaw: Boolean = true,
    val flip: Boolean = true,
    val crop: Boolean = true,
    val dynamicZoom: Boolean = true,
    val composite: Boolean = true,
    val retimeEffects: Boolean = false,
    val stabilization: Boolean = true,
    val colorCorrection: Boolean = false,
    val fusionEffects: Boolean = false,
    val plugins: Boolean = true,
    val audioVolume: Boolean = true,
    val audioPan: Boolean = true,
    val voiceIsolationAndLeveler: Boolean = true,
    val audioPlugins: Boolean = true,
    val maintainTiming: Boolean = false // false = Stretch Keyframes to Fit, true = Maintain Timing / キーフレーム時間維持フラグ
)

/**
 * 32-mode layer blend and travel-matte compositing modes evaluated by the timeline compositor and Layer Mixer.
 * タイムラインコンポジタおよびレイヤーミキサーで評価される全32種類の合成ブレンド／トラベルマットモード。
 */
@Serializable
enum class CompositeMode(val displayName: String) {
    NORMAL("Normal"),
    ADD("Add"),
    SUBTRACT("Subtract"),
    DIFFERENCE("Difference"),
    MULTIPLY("Multiply"),
    SCREEN("Screen"),
    OVERLAY("Overlay"),
    HARD_LIGHT("Hard Light"),
    SOFT_LIGHT("Soft Light"),
    DARKEN("Darken"),
    LIGHTEN("Lighten"),
    COLOR_DODGE("Color Dodge"),
    COLOR_BURN("Color Burn"),
    EXCLUSION("Exclusion"),
    HUE("Hue"),
    SATURATE("Saturate"),
    COLORIZE("Colorize"),
    LUMA_MASK("Luma Mask"),
    DIVIDE("Divide"),
    LINEAR_DODGE("Linear Dodge"),
    LINEAR_BURN("Linear Burn"),
    LINEAR_LIGHT("Linear Light"),
    VIVID_LIGHT("Vivid Light"),
    PIN_LIGHT("Pin Light"),
    HARD_MIX("Hard Mix"),
    LIGHTER_COLOR("Lighter Color"),
    DARKER_COLOR("Darker Color"),
    FOREGROUND("Foreground"),
    ALPHA("Alpha"),
    INVERTED_ALPHA("Inverted Alpha"),
    LUM("Lum"),
    INVERTED_LUM("Inverted Lum")
}

/**
 * Temporal easing curve applied to Inspector Dynamic Zoom (Ken Burns) motion.
 * インスペクタ「ダイナミックズーム」の開始枠〜終了枠補間に適用されるイージング種別。
 */
@Serializable
enum class DynamicZoomEase(val label: String) {
    LINEAR("Linear"),
    EASE_IN("Ease In"),
    EASE_OUT("Ease Out"),
    EASE_IN_AND_OUT("Ease In and Out")
}

/**
 * Variable-speed control point on a clip's Retime Curve (`smoothRamp = true` enables cubic smoothstep ramp).
 * クリップの可変速度リタイムポイント（`smoothRamp = true` で滑らかな加減速ランプ補間を有効化）。
 */
@Serializable
data class SpeedPoint(
    val timelineOffsetFrames: Long,
    val speedPercent: Float = 100f,
    val smoothRamp: Boolean = false
)

/**
 * Dynamic or static Color Node Graph keyframe snapshot stored at a clip-local frame offset.
 * カラーページの動的補間（Dynamic）またはステップ保持（Static）用ノードグラフ・キーフレームスナップショット。
 */
@Serializable
data class ColorKeyframeSnapshot(
    val localFrameOffset: Long,
    val isDynamic: Boolean = true, // true = Dynamic (smooth interpolation), false = Static (step hold)
    val graph: ColorNodeGraph,
    val inputSizing: ColorSizingSpec = ColorSizingSpec()
)

/**
 * Generic scalar parameter keyframe with optional cubic Bézier tangents (`handleIn`/`handleOut`).
 * インスペクタ・VFX・オーディオオートメーション共通の1次元パラメータキーフレーム（ベジェハンドル対応）。
 */
@Serializable
data class KeyframePoint(
    val frameOffset: Long,
    val value: Float,
    val interpolation: String = "Linear", // Linear, Smooth, StepIn, StepOut, EaseIn, EaseOut
    val handleInX: Float = -4f,
    val handleInY: Float = 0f,
    val handleOutX: Float = 4f,
    val handleOutY: Float = 0f
)

/**
 * Video or audio transition specification attached to a clip's head (`startTransition`) or tail (`endTransition`).
 * クリップ先頭または末尾に適用されるビデオ／オーディオトランジション仕様（ディゾルブ・ワイプ・等パワーフェード等）。
 */
@Serializable
data class TransitionSpec(
    val type: String = "Cross Dissolve", // Cross Dissolve, Additive Dissolve, Dip To Color Dissolve, Smooth Cut, Barn Door, Cross Fade 0 dB
    val durationFrames: Long = 24L,
    val alignment: String = "Center",    // Left, Center, Right
    val dipColorHex: Long = 0xFF000000,
    val borderWidth: Float = 0f,
    val borderFeather: Float = 0f,
    val ease: String = "None",           // None, In, Out, In & Out
    val direction: String = "Left",      // Left, Right, Up, Down
    val reverse: Boolean = false,
    val audioFadeShape: String = "Equal Power" // Linear, Equal Power, Logarithmic
)

/**
 * Parameterized Studio FX, VFX, or Audio FX plugin instance stacked on a clip, color node, or mixer strip.
 * クリップ・カラーノード・ミキサーストリップに挿入されたエフェクトプラグインのインスタンスとパラメータ値。
 */
@Serializable
data class AppliedEffectInstance(
    val id: String,
    val effectId: String,
    val displayName: String,
    val category: String = "Studio FX", // VFX, Studio FX, Audio FX
    val enabled: Boolean = true,
    val parameters: Map<String, Float> = emptyMap()
)

/**
 * Inspector parameters for a timeline clip: Video Transform, Cropping, Dynamic Zoom, Composite,
 * Speed/Retime, Stabilization, Audio Gain/Pan/Fades/AI Voice tools, and Multi-Layer Text+ Shading.
 *
 * タイムラインクリップのインスペクタ全属性:
 * 映像の変形・クロップ・ダイナミックズーム・合成・速度変更・スタビライズ、音声のゲイン・パン・フェード・
 * AIボイス処理、および5層シェーディング対応テキスト属性を保持します。
 */
@Serializable
data class TimelineClipProperties(
    // Video Transform / 映像トランスフォーム
    val transformEnabled: Boolean = true,
    val zoomX: Float = 1f,
    val zoomY: Float = 1f,
    val zoomGang: Boolean = true,
    val positionX: Float = 0f,
    val positionY: Float = 0f,
    val rotationAngle: Float = 0f,
    val anchorX: Float = 0f,
    val anchorY: Float = 0f,
    val pitch: Float = 0f,
    val yaw: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    // Cropping / クロップ
    val croppingEnabled: Boolean = false,
    val cropLeft: Float = 0f,
    val cropRight: Float = 0f,
    val cropTop: Float = 0f,
    val cropBottom: Float = 0f,
    val cropSoftness: Float = 0f,
    val retainImagePosition: Boolean = false,
    // Dynamic Zoom (default: Green Start inner rect -> Red End full frame = Zoom Out; Swap flips to Zoom In!)
    // ダイナミックズーム（既定は内側緑枠→全体赤枠のズームアウト。「入れ替え」でズームインに反転）
    val dynamicZoomEnabled: Boolean = false,
    val dynamicZoomEase: DynamicZoomEase = DynamicZoomEase.LINEAR,
    val dynamicZoomStartLeft: Float = 0.16f,
    val dynamicZoomStartTop: Float = 0.16f,
    val dynamicZoomStartRight: Float = 0.84f,
    val dynamicZoomStartBottom: Float = 0.84f,
    val dynamicZoomEndLeft: Float = 0f,
    val dynamicZoomEndTop: Float = 0f,
    val dynamicZoomEndRight: Float = 1f,
    val dynamicZoomEndBottom: Float = 1f,
    // Composite / 合成モード・不透明度
    val compositeEnabled: Boolean = true,
    val compositeMode: CompositeMode = CompositeMode.NORMAL,
    val opacity: Float = 100f, // 0..100
    // Speed / Retime / 速度変更・リタイム
    val speedPercent: Float = 100f, // Retime Speed positive; negative allowed via Reverse Segment
    val reverseSpeed: Boolean = false,
    val pitchCorrection: Boolean = true,
    val retimeProcess: String = "Project Settings", // Nearest, Frame Blend, Optical Flow
    // Stabilization & Lens & Per-Clip Scaling / スタビライズ・レンズ補正・個別スケーリング
    val stabilizationEnabled: Boolean = false,
    val stabilizationMode: String = "Perspective",
    val lensDistortion: Float = 0f,
    val inputScalingOverride: InputScalingPreset? = null,
    val superScaleMode: String = "None",
    // Audio Clip Properties / オーディオクリップ属性・AI音声処理・フェード
    val audioVolumeDb: Float = 0f, // -100 .. +30 dB
    val audioPan: Float = 0f,      // -100 .. +100
    val pitchSemitones: Float = 0f,
    val voiceIsolationEnabled: Boolean = false,
    val voiceIsolationAmount: Int = 50,
    val dialogueLevelerEnabled: Boolean = false,
    val dialogueLevelerBgReduction: Boolean = true,
    val dialogueLevelerSoftness: Float = 50f,
    val dialogueLevelerOutputGainDb: Float = 0f,
    val fadeInFrames: Long = 0L,
    val fadeOutFrames: Long = 0L,
    val fadeInCurve: Float = 0f,   // -1 = Log, 0 = Linear, +1 = Equal Power S-Curve
    val fadeOutCurve: Float = 0f,
    val elasticWaveEnabled: Boolean = false,
    val elasticWaveMode: String = "General Purpose", // General Purpose, Voice
    // Title / Subtitle / Generator Payload / タイトル・字幕・ジェネレーター属性
    val textContent: String = "",
    val fontFamily: String = "Sans-Serif",
    val fontWeight: String = "Regular",
    val fontItalic: Boolean = false,
    val fontSize: Float = 64f,
    val textColorHex: Long = 0xFFFFFFFF,
    val textBackgroundOpacity: Float = 0f,
    val textBackgroundColorHex: Long = 0xFF000000,
    val textStrokeWidth: Float = 0f,
    val textStrokeColorHex: Long = 0xFF000000,
    val textDropShadow: Boolean = true,
    val textTracking: Float = 0f,
    val textAlignment: String = "Center", // Left, Center, Right
    val useTrackSubtitleStyle: Boolean = true,
    val generatorPrimaryColorHex: Long = 0xFF2858A8,
    val generatorSecondaryColorHex: Long = 0xFFE86A33,
    val subtitleRegion: Int = 1, // R1..R3
    // Text+ Multi-Layer Shading (Elements 1..5: Fill, Inner Outline, Drop Shadow, Rounded Background Box 座布団, Outer Outline 二重縁取り)
    val textFillEnabled: Boolean = true,
    val textFillOpacity: Float = 1.0f,
    val textStrokeEnabled: Boolean = true,
    val textStrokeOpacity: Float = 1.0f,
    val textStrokeSoftness: Float = 0f,
    val textShadowColorHex: Long = 0xFF000000,
    val textShadowOpacity: Float = 0.75f,
    val textShadowOffsetX: Float = 4f,
    val textShadowOffsetY: Float = 4f,
    val textShadowBlur: Float = 6f,
    val textBackgroundEnabled: Boolean = false,
    val textBackgroundCornerRadius: Float = 12f,
    val textBackgroundPaddingX: Float = 22f,
    val textBackgroundPaddingY: Float = 12f,
    val textBackgroundOffsetX: Float = 0f,
    val textBackgroundOffsetY: Float = 0f,
    val textBackgroundPerLine: Boolean = false,
    val textOuterStrokeEnabled: Boolean = false,
    val textOuterStrokeWidth: Float = 6f,
    val textOuterStrokeColorHex: Long = 0xFFFFFFFF,
    val textOuterStrokeOpacity: Float = 1.0f,
    val audioDuckingKeySend: Boolean = false,
    val audioDuckingListen: Boolean = false,
    val audioDuckingAmountDb: Float = 14f
)

/**
 * Placed clip instance on a timeline track (`V1..Vn`, `A1..An`, or `ST1..STn`), owning its record/source
 * frame bounds, transitions, effects, keyframes, Color node graph, VFX composition, and speed curve.
 *
 * タイムライントラック上に配置された単一クリップインスタンス。
 * タイムライン開始位置・尺・ソースIn位置・トランジション・エフェクト・キーフレーム・カラーノードグラフ・
 * VFXコンポジション・可変速度ポイント・OGrafインスタンス値を保持します。
 */
@Serializable
data class TimelineClip(
    val id: String,
    val mediaPoolItemId: String? = null,
    val name: String,
    val trackType: TrackType,
    val trackIndex: Int, // 1-based (V1=1, A1=1, ST1=1)
    val recordStartFrame: Long,
    val durationFrames: Long,
    val sourceStartFrame: Long = 0L,
    val sourceMaxFrames: Long = 2400L,
    val enabled: Boolean = true,
    val positionLocked: Boolean = false,
    val linkedClipId: String? = null,
    val clipColor: String = "",
    val flags: List<String> = emptyList(),
    val markers: List<MarkerModel> = emptyList(),
    val properties: TimelineClipProperties = TimelineClipProperties(),
    val startTransition: TransitionSpec? = null,
    val endTransition: TransitionSpec? = null,
    val effects: List<AppliedEffectInstance> = emptyList(),
    val keyframes: Map<String, List<KeyframePoint>> = emptyMap(),
    val colorNodeGraph: ColorNodeGraph = ColorNodeGraph.defaultSingleNode(),
    val fusionComposition: FusionComposition = FusionComposition.defaultPassthrough(),
    val generatorType: String? = null, // null for normal clip, or "Solid Color", "SMPTE Color Bar", "Four Color Gradient", "Text+"
    // Color Page Input Sizing, Color Groups, & Multi-Version Grades / カラー入力サイジング・グループ・複数バージョン
    val inputSizing: ColorSizingSpec = ColorSizingSpec(),
    val colorGroupId: String? = null,
    val gradeVersionNames: List<String> = listOf("Version 1"),
    val extraGradeVersions: Map<String, ColorNodeGraph> = emptyMap(),
    val activeGradeVersionName: String = "Version 1",
    val useRemoteGrades: Boolean = false,
    val colorKeyframes: List<ColorKeyframeSnapshot> = emptyList(),
    // Retime Speed Ramp, Multicam Angle, & Inline Keyframe/Curve Expansion / リタイム・マルチカムアングル・インライン表示
    val speedPoints: List<SpeedPoint> = emptyList(),
    val activeMulticamVideoAngle: Int = 0,
    val activeMulticamAudioAngle: Int = 0,
    val showInlineKeyframes: Boolean = false,
    val showInlineCurves: Boolean = false,
    val activeInlineCurveParam: String = "",
    val showRetimeControls: Boolean = false,
    val renderCacheColorOutput: String = "Auto", // Auto, On, Off
    val renderCacheFusionOutput: String = "Auto", // Auto, On, Off
    val isNodeGraphLocked: Boolean = false,
    // OGraf, Lottie & Motion Graphics Template Instance State / OGraf・Lottieテンプレート状態
    val ografTemplateId: String? = null,
    val ografValues: Map<String, String> = emptyMap(),
    val ografScheduledActions: List<OgrafScheduledAction> = emptyList(),
    val isLoopingGraphic: Boolean = false,
    val autoColorEnabled: Boolean = false,
    val bypassColorManagement: Boolean = false
) {
    val recordEndFrame: Long
        get() = recordStartFrame + durationFrames

    /**
     * Analytically integrates piecewise constant and cubic-smoothstep speed segments from clip start (`0.0`)
     * up to [localOffsetFrames] to yield exact fractional source-frame displacement.
     *
     * クリップ先頭から [localOffsetFrames] までの速度曲線を解析的に積分し（スムーズランプ区間は3次エルミート多項式
     * $S(t) = 3t^2 - 2t^3$ の定積分 $u^3 - 0.5u^4$ を使用）、正確なソースフレーム変位を算出します。
     */
    fun integrateSpeedOffsetFrames(localOffsetFrames: Double): Double {
        val target = localOffsetFrames.coerceAtLeast(0.0)
        val baseSpeed = (properties.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(0f, 10000f) / 100.0
        if (speedPoints.isEmpty()) {
            return target * baseSpeed
        }
        val sorted = speedPoints.sortedBy { it.timelineOffsetFrames }
        var accumSrc = 0.0
        var prevTl = 0.0
        var curSpeed = baseSpeed
        for (i in sorted.indices) {
            val pt = sorted[i]
            val segEnd = pt.timelineOffsetFrames.toDouble().coerceAtLeast(prevTl)
            val nextSpeed = (pt.speedPercent.takeIf { it.isFinite() } ?: 100f).coerceIn(0f, 10000f) / 100.0
            val segLen = segEnd - prevTl
            if (target <= segEnd) {
                val dt = target - prevTl
                if (pt.smoothRamp && segLen > 1e-6) {
                    val u = (dt / segLen).coerceIn(0.0, 1.0)
                    // Integral of smoothstep S(t) = 3t^2 - 2t^3 over [0, u] is u^3 - 0.5*u^4
                    val smoothInt = (u * u * u) - 0.5 * (u * u * u * u)
                    accumSrc += segLen * (curSpeed * u + (nextSpeed - curSpeed) * smoothInt)
                } else {
                    accumSrc += dt * curSpeed
                }
                return accumSrc
            } else {
                if (pt.smoothRamp && segLen > 1e-6) {
                    // Integral of smoothstep over [0, 1] is 0.5 -> exact trapezoidal average (curSpeed + nextSpeed)/2
                    accumSrc += segLen * 0.5 * (curSpeed + nextSpeed)
                } else {
                    accumSrc += segLen * curSpeed
                }
                prevTl = segEnd
                curSpeed = nextSpeed
            }
        }
        if (target > prevTl) {
            accumSrc += (target - prevTl) * curSpeed
        }
        return accumSrc
    }

    /**
     * Maps a timeline [timelineFrame] to the corresponding source media frame, accounting for speed ramps and reverse playback.
     * タイムラインフレーム位置から、速度ランプおよび逆再生を考慮したソースメディア上のフレーム番号を計算します。
     */
    fun computeSourceFrameAt(timelineFrame: Long): Long {
        val rel = (timelineFrame - recordStartFrame).coerceAtLeast(0L)
        val offset = kotlin.math.round(integrateSpeedOffsetFrames(rel.toDouble())).toLong()
        return if (properties.reverseSpeed) {
            val maxLocal = (durationFrames - 1L).coerceAtLeast(0L)
            val span = kotlin.math.round(integrateSpeedOffsetFrames(maxLocal.toDouble())).toLong()
            (sourceStartFrame + span - offset).coerceAtLeast(0L)
        } else {
            (sourceStartFrame + offset).coerceAtLeast(0L)
        }
    }
}

/**
 * Header state for a Video (`V`), Audio (`A`), or Subtitle (`ST`) track lane, including patch/lock/solo/mute flags.
 * ビデオ・オーディオ・字幕トラックのヘッダー状態（有効化・ロック・自動選択・シンクロック・ミュート・ソロ等）。
 */
@Serializable
data class TimelineTrack(
    val id: String,
    val type: TrackType,
    val index: Int, // 1-based: V1, V2, A1, A2, ST1
    val name: String,
    val isEnabled: Boolean = true,     // Video visibility / Subtitle active track (only 1 ST track enabled at once!)
    val isLocked: Boolean = false,     // Track lock (still permits Color grading!)
    val isAutoSelect: Boolean = true,  // [<>] Auto Track Selector
    val isSyncLocked: Boolean = true,  // Sync Lock ON by default
    val isMuted: Boolean = false,
    val isSolo: Boolean = false,
    val isSoloSafe: Boolean = false,
    val isRecordArmed: Boolean = false,
    val audioFormat: String = "2.0",   // 1.0 Mono, 2.0 Stereo, 5.1, Adaptive
    val trackColor: String = "",
    val folderTrackId: String? = null, // Audio Track Folder / Submix parent ID
    val isCollapsed: Boolean = false   // Track Folder collapse toggle
)

/**
 * Self-contained NLE timeline sequence containing tracks, clips, markers, In/Out marks, playhead,
 * timeline-level post-clip Color node graph, output sizing/blanking, and shared subtitle styling.
 *
 * 独立したタイムラインシーケンスモデル。
 * トラック群・クリップ群・マーカー・I/O範囲・再生ヘッド位置・タイムライン全体のカラーノードグラフ・
 * 出力ブランキングおよび字幕共通スタイルを保持します。
 */
@Serializable
data class TimelineModel(
    val id: String,
    val name: String = "Timeline 1",
    val startTimecode: String = "01:00:00:00",
    val useCustomSettings: Boolean = false,
    val customWidth: Int = 1920,
    val customHeight: Int = 1080,
    val customFps: Double = 24.0,
    val tracks: List<TimelineTrack> = defaultTracks(),
    val clips: List<TimelineClip> = emptyList(),
    val markers: List<MarkerModel> = emptyList(),
    val markInFrame: Long? = null,
    val markOutFrame: Long? = null,
    val playheadFrame: Long = 0L,
    val timelineNodeGraph: ColorNodeGraph = ColorNodeGraph.defaultSingleNode(),
    val outputSizing: ColorSizingSpec = ColorSizingSpec(),
    val outputBlankingRatio: Float = 0f, // 0f = Off, or 1.33, 1.66, 1.77, 1.85, 2.00, 2.35, 2.39, 2.40
    val subtitleTrackStyle: TimelineClipProperties = TimelineClipProperties(
        fontSize = 48f,
        textBackgroundOpacity = 0.55f,
        textDropShadow = true
    ),
    val loudnessHistoryLufs: Map<Long, Float> = emptyMap()
) {
    val durationFrames: Long
        get() = clips.maxOfOrNull { it.recordEndFrame }?.coerceAtLeast(240L) ?: 240L

    /**
     * Ensures custom timeline dimensions are even-aligned and within UHD (3840x2160 / 2160x3840) & 16..60 fps bounds.
     * カスタムタイムライン設定使用時に偶数ピクセル解像度およびUHD・16〜60fpsの上限内にクランプします。
     */
    fun clampedForFreeEdition(): TimelineModel {
        if (!useCustomSettings) return this
        val vertical = customWidth < customHeight
        val maxW = if (vertical) 2160 else 3840
        val maxH = if (vertical) 3840 else 2160
        val safeFps = (customFps.takeIf { it.isFinite() } ?: 24.0).coerceIn(16.0, 60.0)
        return copy(
            customWidth = ((customWidth.coerceIn(256, maxW)) / 2 * 2).coerceAtLeast(256),
            customHeight = ((customHeight.coerceIn(256, maxH)) / 2 * 2).coerceAtLeast(256),
            customFps = safeFps
        )
    }

    companion object {
        fun defaultTracks(): List<TimelineTrack> = listOf(
            TimelineTrack(id = "v1", type = TrackType.VIDEO, index = 1, name = "Video 1"),
            TimelineTrack(id = "a1", type = TrackType.AUDIO, index = 1, name = "Audio 1"),
            TimelineTrack(id = "st1", type = TrackType.SUBTITLE, index = 1, name = "Subtitle 1", isEnabled = true)
        )
    }
}
