package io.github.bookcut.studio.engine.gfx

import io.github.bookcut.studio.core.model.AnimEasePreset
import io.github.bookcut.studio.core.model.InstalledTemplatePackage
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.OgrafActionDuration
import io.github.bookcut.studio.core.model.OgrafCustomActionSpec
import io.github.bookcut.studio.core.model.OgrafManifest
import io.github.bookcut.studio.core.model.OgrafScheduledAction
import io.github.bookcut.studio.core.model.OgrafPropertySpec
import io.github.bookcut.studio.core.model.WorkshopLayerElement
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Native EBU OGraf v1.0, Motion Graphics Template Workshop & Bodymovin Lottie Facade for BookCut Studio.
 *
 * Responsibilities:
 * - Supplies built-in broadcast EBU OGraf v1.0 starter packages (including `modern-breaking-news-v2`,
 *   live scorebugs, callouts, and responsive multi-aspect lower thirds) and Workshop layer templates.
 * - Parses `.ograf.json` manifests (preserving JSON Schema / GDD property declaration order, action
 *   durations, and custom action schemas) and synthesizes editable layer trees when raw HTML/JS graphics
 *   are imported without pre-built layer metadata.
 * - Detects and probes Bodymovin Lottie JSON composition dimensions, frame rate (`fr`), and in/out frame
 *   duration (`ip`..`op`), and forwards frame rasterization to [renderOgrafFrameImpl] and [renderLottieFrameImpl].
 *
 * BookCut Studio ネイティブ EBU OGraf v1.0・モーショングラフィックステンプレート・Bodymovin Lottie 統合エンジン。
 *
 * 主な役割:
 * - 放送品質の組み込み EBU OGraf v1.0 スターターパッケージ（ニュース速報テロップ `modern-breaking-news-v2`、
 *   スポーツスコアバグ、コールアウト等）およびレイヤー型テンプレートを提供します。
 * - `.ograf.json` マニフェスト（GDD プロパティ定義順・アクション尺・カスタムアクション定義）を解析し、
 *   レイヤー情報を持たない汎用マニフェストから編集可能なレイヤーツリーを自動合成します。
 * - Bodymovin Lottie JSON の判定およびコンポジション解像度・FPS (`fr`)・尺 (`ip`..`op`) のプローブを行い、
 *   フレーム描画を [renderOgrafFrameImpl] および [renderLottieFrameImpl] へ委譲します。
 */
object OgrafAndLottieEngine {

    data class MediaProbeData(
        val width: Int,
        val height: Int,
        val fps: Double,
        val durationFrames: Long
    )

    internal val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    internal val HEX_COLOR_REGEX = Regex("^#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$")

    // =========================================================================
    // 1. BUILT-IN STARTER PACKAGES (EBU OGRAF + BOOKCUT WORKSHOP)
    // =========================================================================

    internal val cachedStarterPackages: List<InstalledTemplatePackage> by lazy {
        listOf(
            buildOfficialOgrafExamplesPackage(),
            buildWorkshopStarterPackage()
        )
    }

    fun builtInStarterPackages(): List<InstalledTemplatePackage> = cachedStarterPackages

    private fun buildOfficialOgrafExamplesPackage(): InstalledTemplatePackage {
        val breakingNews = OgrafManifest(
            id = "modern-breaking-news-v2",
            name = "Breaking News",
            description = "EBU OGraf v1 broadcast Breaking News lower third with live badge, dual banner, responsive layout, and scrolling ticker.",
            author = "BookCut Studio",
            version = "2.0.0",
            category = "Lower Thirds",
            durationSeconds = 11.0,
            supportsNonRealTime = true,
            properties = listOf(
                OgrafPropertySpec("liveBadgeText", "Live Badge Text", "string", "single-line", "LIVE"),
                OgrafPropertySpec("breakingText", "Breaking Banner", "string", "single-line", "BREAKING"),
                OgrafPropertySpec("newsText", "News Banner", "string", "single-line", "NEWS"),
                OgrafPropertySpec("categoryLabel", "Category Label", "string", "single-line", "WORLD REPORT"),
                OgrafPropertySpec("headline", "Main Headline", "string", "single-line", "BOOKCUT STUDIO UNVEILS NATIVE EBU OGRAF ENGINE"),
                OgrafPropertySpec("subtitle", "Subtitle", "string", "single-line", "Deterministic NRT HTML5 & Vector Graphics on Timeline"),
                OgrafPropertySpec("tickerText", "Ticker Crawl Text", "string", "multi-line", "BREAKING: EBU OGraf v1.0 Graphics Now Native in Cut, Edit & VFX  •  Full GDD Schema Inspector  •  Responsive 16:9 / 9:16 / 1:1 Support"),
                OgrafPropertySpec("primaryColor", "Primary Brand Color", "string", "color-rrggbb", "#D92525"),
                OgrafPropertySpec("accentColor", "Accent Color", "string", "color-rrggbb", "#F5A623"),
                OgrafPropertySpec("panelBgColor", "Panel Background", "string", "color-rrggbb", "#111622"),
                OgrafPropertySpec("headlineTextColor", "Headline Text Color", "string", "color-rrggbb", "#FFFFFF"),
                OgrafPropertySpec(
                    key = "layoutStyle",
                    title = "Layout Style",
                    type = "string",
                    gddType = "select",
                    defaultValue = "Standard",
                    enumValues = listOf("Standard", "Compact", "Centered"),
                    enumLabels = listOf("Standard", "Compact", "Centered")
                )
            ),
            actionDurations = listOf(
                OgrafActionDuration("playAction", 1200L),
                OgrafActionDuration("stopAction", 500L),
                OgrafActionDuration("updateAction", 350L)
            ),
            customActions = listOf(
                OgrafCustomActionSpec("flash_live", "Flash LIVE Alert", "Pulses LIVE alert badge and accent sweep", 600L),
                OgrafCustomActionSpec("sweep_bar", "Sweep Headline Bar", "Highlights headline panel border", 500L)
            ),
            builtInRendererStyle = "BreakingNews"
        )

        val sportMatchResult = OgrafManifest(
            id = "sports-match-result",
            name = "Sport Match Result",
            description = "EBU OGraf v1 broadcast Sport Match Result scoreboard graphic with team colors, scores, captions, and match status.",
            author = "BookCut Studio",
            version = "1.0.0",
            category = "Graphs",
            durationSeconds = 5.0,
            supportsNonRealTime = true,
            properties = listOf(
                OgrafPropertySpec("teamAName", "Team A Name", "string", "single-line", "TOKYO FC"),
                OgrafPropertySpec("teamAScore", "Team A Score", "integer", "single-line", "3", minimum = 0f, maximum = 999f),
                OgrafPropertySpec("teamAColor", "Team A Color", "string", "color-rrggbb", "#1E62D0"),
                OgrafPropertySpec("showTeamACaption", "Show Team A Caption", "boolean", "boolean", "true"),
                OgrafPropertySpec("teamBName", "Team B Name", "string", "single-line", "OSAKA UTD"),
                OgrafPropertySpec("teamBScore", "Team B Score", "integer", "single-line", "2", minimum = 0f, maximum = 999f),
                OgrafPropertySpec("teamBColor", "Team B Color", "string", "color-rrggbb", "#E63946"),
                OgrafPropertySpec("showTeamBCaption", "Show Team B Caption", "boolean", "boolean", "true"),
                OgrafPropertySpec(
                    key = "matchStatus",
                    title = "Match Status",
                    type = "string",
                    gddType = "select",
                    defaultValue = "FINAL",
                    enumValues = listOf("FINAL", "LIVE", "HALFTIME"),
                    enumLabels = listOf("FINAL", "LIVE", "HALFTIME")
                ),
                OgrafPropertySpec("scale", "Scoreboard Scale", "number", "single-line", "1.0", minimum = 0.5f, maximum = 2.0f)
            ),
            actionDurations = listOf(
                OgrafActionDuration("playAction", 1500L),
                OgrafActionDuration("stopAction", 500L),
                OgrafActionDuration("updateAction", 400L)
            ),
            customActions = listOf(
                OgrafCustomActionSpec("goal_flash", "Goal / Score Highlight", "Flashes active scoreboard highlight", 700L)
            ),
            builtInRendererStyle = "SportMatchResult"
        )

        return InstalledTemplatePackage(
            packageId = "pkg_bookcut_broadcast_ograf",
            packageName = "BookCut Broadcast OGraf Examples",
            author = "BookCut Studio",
            version = "1.0.0",
            sourceFormat = "OGraf",
            archived = false,
            templates = listOf(breakingNews, sportMatchResult)
        )
    }

    private fun buildWorkshopStarterPackage(): InstalledTemplatePackage {
        val kineticPopTitle = OgrafManifest(
            id = "mw-kinetic-pop-title",
            name = "Kinetic Pop Title",
            description = "Bold kinetic typography title card with staggered pop-scale reveal, pill badge, and accent underline.",
            author = "BookCut Workshop",
            version = "1.2.0",
            category = "Titles",
            durationSeconds = 5.0,
            properties = listOf(
                OgrafPropertySpec("kickerText", "Top Badge", "string", "single-line", "NEW EPISODE"),
                OgrafPropertySpec("mainTitle", "Main Title", "string", "single-line", "MOTION WORKSHOP"),
                OgrafPropertySpec("subTagline", "Tagline", "string", "single-line", "BOOKCUT STUDIO GRAPHICS ENGINE"),
                OgrafPropertySpec("accentColor", "Accent Color", "string", "color-rrggbb", "#EE5340"),
                OgrafPropertySpec("titleColor", "Title Color", "string", "color-rrggbb", "#FFFFFF")
            ),
            actionDurations = listOf(
                OgrafActionDuration("playAction", 900L),
                OgrafActionDuration("stopAction", 500L)
            ),
            customActions = listOf(
                OgrafCustomActionSpec("pop_emphasis", "Pop Emphasis", "Triggers scale punch on headline", 450L)
            ),
            builtInRendererStyle = "WorkshopLayers",
            workshopLayers = listOf(
                WorkshopLayerElement(
                    id = "layer_kicker",
                    layerType = "PillBox",
                    name = "Top Kicker Pill",
                    textValue = "NEW EPISODE",
                    boundPropertyKey = "kickerText",
                    xNorm = 0.50f,
                    yNorm = 0.36f,
                    widthNorm = 0.24f,
                    heightNorm = 0.06f,
                    fontSizeSp = 24f,
                    fillColorHex = "#FFFFFF",
                    bgColorHex = "#EE5340",
                    bgOpacity = 0.95f,
                    cornerRadius = 18f,
                    introMotion = "PopScale",
                    holdMotion = "PulseGlow",
                    outroMotion = "PopOut",
                    introEase = AnimEasePreset.BACK,
                    outroEase = AnimEasePreset.CUBIC
                ),
                WorkshopLayerElement(
                    id = "layer_main_title",
                    layerType = "Text",
                    name = "Main Kinetic Title",
                    textValue = "MOTION WORKSHOP",
                    boundPropertyKey = "mainTitle",
                    xNorm = 0.50f,
                    yNorm = 0.49f,
                    widthNorm = 0.76f,
                    heightNorm = 0.14f,
                    fontSizeSp = 68f,
                    bold = true,
                    fillColorHex = "#FFFFFF",
                    secondaryColorHex = "#EE5340",
                    strokeColorHex = "#0E1015",
                    strokeWidth = 3f,
                    bgColorHex = "#10141D",
                    bgOpacity = 0.0f,
                    shadowOpacity = 0.70f,
                    glowStrength = 0.25f,
                    introMotion = "KineticStagger",
                    holdMotion = "SubtleFloat",
                    outroMotion = "SlideDown",
                    introEase = AnimEasePreset.BACK,
                    outroEase = AnimEasePreset.CUBIC,
                    staggerDelayMs = 110L
                ),
                WorkshopLayerElement(
                    id = "layer_accent_bar",
                    layerType = "AccentBar",
                    name = "Gradient Accent Line",
                    textValue = "",
                    boundPropertyKey = "accentColor",
                    xNorm = 0.50f,
                    yNorm = 0.58f,
                    widthNorm = 0.38f,
                    heightNorm = 0.012f,
                    fillColorHex = "#EE5340",
                    secondaryColorHex = "#F5A623",
                    useGradient = true,
                    cornerRadius = 6f,
                    glowStrength = 0.35f,
                    introMotion = "WipeReveal",
                    outroMotion = "WipeHide",
                    introEase = AnimEasePreset.EXPO,
                    staggerDelayMs = 180L
                ),
                WorkshopLayerElement(
                    id = "layer_sub_tagline",
                    layerType = "Text",
                    name = "Subtitle Tagline",
                    textValue = "BOOKCUT STUDIO GRAPHICS ENGINE",
                    boundPropertyKey = "subTagline",
                    xNorm = 0.50f,
                    yNorm = 0.65f,
                    widthNorm = 0.56f,
                    heightNorm = 0.07f,
                    fontSizeSp = 26f,
                    bold = true,
                    fillColorHex = "#D6DCE8",
                    bgOpacity = 0.0f,
                    introMotion = "SlideUp",
                    outroMotion = "FadeBlur",
                    introEase = AnimEasePreset.CUBIC,
                    staggerDelayMs = 240L
                )
            )
        )

        val creatorLowerThird = OgrafManifest(
            id = "mw-creator-lower-third",
            name = "Clean Creator Lower Third",
            description = "Minimal glassmorphic creator lower third with vertical accent bar, speaker name, and social handle.",
            author = "BookCut Workshop",
            version = "1.2.0",
            category = "Lower Thirds",
            durationSeconds = 6.0,
            properties = listOf(
                OgrafPropertySpec("speakerName", "Creator / Speaker Name", "string", "single-line", "STUDIO CREATOR"),
                OgrafPropertySpec("roleHandle", "Role / Handle", "string", "single-line", "@creator • Motion Designer"),
                OgrafPropertySpec("barColor", "Accent Bar Color", "string", "color-rrggbb", "#3AD29F"),
                OgrafPropertySpec("cardColor", "Card Background", "string", "color-rrggbb", "#141822")
            ),
            actionDurations = listOf(
                OgrafActionDuration("playAction", 850L),
                OgrafActionDuration("stopAction", 450L)
            ),
            builtInRendererStyle = "WorkshopLayers",
            workshopLayers = listOf(
                WorkshopLayerElement(
                    id = "lt_card",
                    layerType = "PillBox",
                    name = "Lower Third Card",
                    textValue = "",
                    boundPropertyKey = "cardColor",
                    xNorm = 0.28f,
                    yNorm = 0.82f,
                    widthNorm = 0.42f,
                    heightNorm = 0.13f,
                    fillColorHex = "#141822",
                    bgColorHex = "#141822",
                    bgOpacity = 0.90f,
                    strokeColorHex = "#2E3546",
                    strokeWidth = 1.5f,
                    cornerRadius = 12f,
                    shadowOpacity = 0.60f,
                    introMotion = "SlideLeft",
                    outroMotion = "SlideDown",
                    introEase = AnimEasePreset.EXPO
                ),
                WorkshopLayerElement(
                    id = "lt_accent",
                    layerType = "AccentBar",
                    name = "Left Accent Strip",
                    textValue = "",
                    boundPropertyKey = "barColor",
                    xNorm = 0.082f,
                    yNorm = 0.82f,
                    widthNorm = 0.009f,
                    heightNorm = 0.105f,
                    fillColorHex = "#3AD29F",
                    secondaryColorHex = "#3DA5F5",
                    useGradient = true,
                    cornerRadius = 5f,
                    introMotion = "PopScale",
                    outroMotion = "PopOut",
                    introEase = AnimEasePreset.BACK,
                    staggerDelayMs = 80L
                ),
                WorkshopLayerElement(
                    id = "lt_name",
                    layerType = "Text",
                    name = "Speaker Name",
                    textValue = "STUDIO CREATOR",
                    boundPropertyKey = "speakerName",
                    xNorm = 0.29f,
                    yNorm = 0.795f,
                    widthNorm = 0.36f,
                    heightNorm = 0.06f,
                    fontSizeSp = 38f,
                    bold = true,
                    fillColorHex = "#FFFFFF",
                    bgOpacity = 0f,
                    introMotion = "SlideLeft",
                    outroMotion = "FadeBlur",
                    introEase = AnimEasePreset.CUBIC,
                    staggerDelayMs = 130L
                ),
                WorkshopLayerElement(
                    id = "lt_role",
                    layerType = "Text",
                    name = "Role & Handle",
                    textValue = "@creator • Motion Designer",
                    boundPropertyKey = "roleHandle",
                    xNorm = 0.29f,
                    yNorm = 0.848f,
                    widthNorm = 0.36f,
                    heightNorm = 0.045f,
                    fontSizeSp = 22f,
                    bold = false,
                    fillColorHex = "#3AD29F",
                    bgOpacity = 0f,
                    introMotion = "SlideUp",
                    outroMotion = "FadeBlur",
                    introEase = AnimEasePreset.CUBIC,
                    staggerDelayMs = 200L
                )
            )
        )

        val calloutPointer = OgrafManifest(
            id = "mw-callout-pointer",
            name = "Animated Callout Pointer",
            description = "Precision HUD target ring, animated leader line, and spec callout badge for product & tutorial highlights.",
            author = "BookCut Workshop",
            version = "1.2.0",
            category = "Callouts",
            durationSeconds = 5.0,
            properties = listOf(
                OgrafPropertySpec("calloutTitle", "Callout Label", "string", "single-line", "32-BIT FLOAT PIPELINE"),
                OgrafPropertySpec("calloutDetail", "Detail Spec", "string", "single-line", "Linear Gamut • Zero Clipping"),
                OgrafPropertySpec("pointerColor", "HUD Accent Color", "string", "color-rrggbb", "#00E4F9"),
                OgrafPropertySpec("targetX", "Target X (0..1)", "number", "single-line", "0.42", minimum = 0.1f, maximum = 0.9f),
                OgrafPropertySpec("targetY", "Target Y (0..1)", "number", "single-line", "0.56", minimum = 0.1f, maximum = 0.9f)
            ),
            actionDurations = listOf(
                OgrafActionDuration("playAction", 900L),
                OgrafActionDuration("stopAction", 450L)
            ),
            builtInRendererStyle = "WorkshopLayers",
            workshopLayers = listOf(
                WorkshopLayerElement(
                    id = "callout_leader",
                    layerType = "CalloutPointer",
                    name = "HUD Leader & Ring",
                    textValue = "32-BIT FLOAT PIPELINE",
                    boundPropertyKey = "calloutTitle",
                    xNorm = 0.42f,
                    yNorm = 0.56f,
                    widthNorm = 0.34f,
                    heightNorm = 0.18f,
                    fontSizeSp = 28f,
                    bold = true,
                    fillColorHex = "#00E4F9",
                    secondaryColorHex = "#FFFFFF",
                    bgColorHex = "#101622",
                    bgOpacity = 0.88f,
                    cornerRadius = 8f,
                    introMotion = "WipeReveal",
                    holdMotion = "PulseGlow",
                    outroMotion = "WipeHide",
                    introEase = AnimEasePreset.EXPO
                ),
                WorkshopLayerElement(
                    id = "callout_sub",
                    layerType = "Text",
                    name = "Callout Detail",
                    textValue = "Linear Gamut • Zero Clipping",
                    boundPropertyKey = "calloutDetail",
                    xNorm = 0.65f,
                    yNorm = 0.43f,
                    widthNorm = 0.30f,
                    heightNorm = 0.045f,
                    fontSizeSp = 20f,
                    bold = false,
                    fillColorHex = "#C8D4E6",
                    bgOpacity = 0f,
                    introMotion = "SlideUp",
                    outroMotion = "FadeBlur",
                    introEase = AnimEasePreset.CUBIC,
                    staggerDelayMs = 220L
                )
            )
        )

        val metricBarGraph = OgrafManifest(
            id = "mw-metric-bar-graph",
            name = "Interactive Metric Bar Graph",
            description = "Data-driven animated benchmark comparison bars with percentage counters and gradient fills.",
            author = "BookCut Workshop",
            version = "1.2.0",
            category = "Graphs",
            durationSeconds = 6.0,
            properties = listOf(
                OgrafPropertySpec("graphTitle", "Chart Title", "string", "single-line", "RENDER THROUGHPUT BENCHMARK"),
                OgrafPropertySpec("bar1Label", "Metric A Label", "string", "single-line", "BookCut Neural + GPU"),
                OgrafPropertySpec("bar1Value", "Metric A Value", "number", "percentage", "94", minimum = 0f, maximum = 100f),
                OgrafPropertySpec("bar2Label", "Metric B Label", "string", "single-line", "Previous Gen Software"),
                OgrafPropertySpec("bar2Value", "Metric B Value", "number", "percentage", "52", minimum = 0f, maximum = 100f),
                OgrafPropertySpec("barPrimaryColor", "Primary Bar Color", "string", "color-rrggbb", "#3DA5F5")
            ),
            actionDurations = listOf(
                OgrafActionDuration("playAction", 1100L),
                OgrafActionDuration("stopAction", 500L)
            ),
            builtInRendererStyle = "WorkshopLayers",
            workshopLayers = listOf(
                WorkshopLayerElement(
                    id = "graph_panel",
                    layerType = "PillBox",
                    name = "Chart Backdrop Card",
                    textValue = "",
                    xNorm = 0.50f,
                    yNorm = 0.52f,
                    widthNorm = 0.68f,
                    heightNorm = 0.42f,
                    fillColorHex = "#121722",
                    bgColorHex = "#121722",
                    bgOpacity = 0.90f,
                    strokeColorHex = "#2B3344",
                    strokeWidth = 1.5f,
                    cornerRadius = 16f,
                    shadowOpacity = 0.65f,
                    introMotion = "PopScale",
                    outroMotion = "FadeBlur",
                    introEase = AnimEasePreset.CUBIC
                ),
                WorkshopLayerElement(
                    id = "graph_heading",
                    layerType = "Text",
                    name = "Chart Heading",
                    textValue = "RENDER THROUGHPUT BENCHMARK",
                    boundPropertyKey = "graphTitle",
                    xNorm = 0.50f,
                    yNorm = 0.38f,
                    widthNorm = 0.60f,
                    heightNorm = 0.06f,
                    fontSizeSp = 30f,
                    bold = true,
                    fillColorHex = "#FFFFFF",
                    bgOpacity = 0f,
                    introMotion = "SlideUp",
                    outroMotion = "FadeBlur",
                    staggerDelayMs = 90L
                ),
                WorkshopLayerElement(
                    id = "graph_bar_1",
                    layerType = "ProgressGraph",
                    name = "BookCut Neural + GPU",
                    textValue = "BookCut Neural + GPU",
                    boundPropertyKey = "bar1Value",
                    xNorm = 0.50f,
                    yNorm = 0.50f,
                    widthNorm = 0.58f,
                    heightNorm = 0.075f,
                    fontSizeSp = 22f,
                    fillColorHex = "#3DA5F5",
                    secondaryColorHex = "#3AD29F",
                    useGradient = true,
                    bgColorHex = "#222A3A",
                    bgOpacity = 0.95f,
                    cornerRadius = 10f,
                    introMotion = "WipeReveal",
                    outroMotion = "WipeHide",
                    introEase = AnimEasePreset.EXPO,
                    staggerDelayMs = 150L,
                    numericValue = 94f,
                    numericMax = 100f
                ),
                WorkshopLayerElement(
                    id = "graph_bar_2",
                    layerType = "ProgressGraph",
                    name = "Previous Gen Software",
                    textValue = "Previous Gen Software",
                    boundPropertyKey = "bar2Value",
                    xNorm = 0.50f,
                    yNorm = 0.62f,
                    widthNorm = 0.58f,
                    heightNorm = 0.075f,
                    fontSizeSp = 22f,
                    fillColorHex = "#EE5340",
                    secondaryColorHex = "#F5A623",
                    useGradient = true,
                    bgColorHex = "#222A3A",
                    bgOpacity = 0.95f,
                    cornerRadius = 10f,
                    introMotion = "WipeReveal",
                    outroMotion = "WipeHide",
                    introEase = AnimEasePreset.EXPO,
                    staggerDelayMs = 260L,
                    numericValue = 52f,
                    numericMax = 100f
                )
            )
        )

        val clipEffectPunch = OgrafManifest(
            id = "mw-clip-effect-punch",
            name = "Punch Zoom & Glow (Clip Effect)",
            description = "Dynamic clip effect applying eased zoom punch, optical halation glow, RGB edge split, and cinema vignette over timeline video.",
            author = "BookCut Workshop",
            version = "1.2.0",
            category = "Effects",
            durationSeconds = 4.0,
            properties = listOf(
                OgrafPropertySpec("zoomAmount", "Punch Zoom", "number", "single-line", "1.22", minimum = 1.0f, maximum = 2.0f),
                OgrafPropertySpec("glowIntensity", "Glow Strength", "number", "single-line", "0.42", minimum = 0.0f, maximum = 1.0f),
                OgrafPropertySpec("chromaticShift", "RGB Split", "number", "single-line", "0.28", minimum = 0.0f, maximum = 1.0f),
                OgrafPropertySpec("vignetteStrength", "Vignette", "number", "single-line", "0.35", minimum = 0.0f, maximum = 1.0f),
                OgrafPropertySpec("accentTint", "Glow Tint", "string", "color-rrggbb", "#FF5A36")
            ),
            actionDurations = listOf(
                OgrafActionDuration("playAction", 600L),
                OgrafActionDuration("stopAction", 500L)
            ),
            customActions = listOf(
                OgrafCustomActionSpec("impact_flash", "Impact Flash", "Adds beat-synced glow burst", 350L)
            ),
            builtInRendererStyle = "ClipEffectPunch"
        )

        return InstalledTemplatePackage(
            packageId = "pkg_bookcut_workshop_starter",
            packageName = "BookCut Motion Starter Pack",
            author = "BookCut Workshop",
            version = "1.2.0",
            sourceFormat = "Workshop",
            archived = false,
            templates = listOf(
                kineticPopTitle,
                creatorLowerThird,
                calloutPointer,
                metricBarGraph,
                clipEffectPunch
            )
        )
    }

    // =========================================================================
    // 2. TEMPLATE LOOKUP & EBU OGraf v1 MANIFEST JSON PARSER
    // =========================================================================

    /**
     * Looks up an [OgrafManifest] by ID, template title, or media reference across installed and starter packages.
     * インストール済みおよび組み込みパッケージ群から ID・名称・メディア参照に基づき [OgrafManifest] を検索します。
     */
    fun findTemplateManifest(
        templateId: String?,
        installedPackages: List<InstalledTemplatePackage>,
        mediaItem: MediaPoolItem? = null
    ): OgrafManifest? {
        val itemManifest = mediaItem?.ografManifest
        if (itemManifest != null && (templateId.isNullOrBlank() || itemManifest.id == templateId)) {
            return itemManifest
        }
        if (templateId.isNullOrBlank()) {
            return itemManifest
        }

        val archivedPkgIds = installedPackages.asSequence()
            .filter { it.archived }
            .map { it.packageId }
            .toSet()

        for (pkg in installedPackages) {
            if (pkg.archived) continue
            pkg.templates.firstOrNull { it.id == templateId }?.let { return it }
        }
        for (pkg in builtInStarterPackages()) {
            if (pkg.packageId in archivedPkgIds) continue
            pkg.templates.firstOrNull { it.id == templateId }?.let { return it }
        }
        // Case-insensitive fallback
        for (pkg in installedPackages) {
            if (pkg.archived) continue
            pkg.templates.firstOrNull { it.id.equals(templateId, ignoreCase = true) }?.let { return it }
        }
        for (pkg in builtInStarterPackages()) {
            if (pkg.packageId in archivedPkgIds) continue
            pkg.templates.firstOrNull { it.id.equals(templateId, ignoreCase = true) }?.let { return it }
        }
        return itemManifest
    }

    /**
     * Parses an EBU OGraf v1.0 `.ograf.json` manifest string into an [OgrafManifest], preserving up to 20 GDD properties.
     * EBU OGraf v1.0 `.ograf.json` マニフェスト文字列を解析し、GDD プロパティ定義順を維持した [OgrafManifest] を生成します。
     */
    fun parseOgrafManifestJson(
        jsonText: String,
        fallbackName: String = "OGraf Graphic"
    ): OgrafManifest? {
        val trimmed = jsonText.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null

        val root = try {
            lenientJson.parseToJsonElement(trimmed) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: return null

        // Reject pure Bodymovin Lottie JSON if passed to OGraf parser
        if (isLottieObject(root) && !root.containsKey("schema") && !root.containsKey("main") && !root.containsKey("v_bookcut") && !root.containsKey("v_bmd")) {
            return null
        }

        val name = root["name"].strOrNull()?.takeIf { it.isNotBlank() } ?: fallbackName
        val id = root["id"].strOrNull()?.takeIf { it.isNotBlank() } ?: slugifyId(name)
        val description = root["description"].strOrNull() ?: ""
        val version = root["version"].strOrNull()?.takeIf { it.isNotBlank() } ?: "1.0.0"
        val author = when (val authElem = root["author"]) {
            is JsonObject -> authElem["name"].strOrNull() ?: "BookCut Studio"
            is JsonPrimitive -> authElem.strOrNull() ?: "BookCut Studio"
            else -> "BookCut Studio"
        }
        val supportsNrt = root["supportsNonRealTime"].boolOrNull() ?: true

        val vExt = (root["v_bookcut"] as? JsonObject) ?: (root["v_bmd"] as? JsonObject)
        val rawDurationSec = vExt?.get("duration").doubleOrNull()
            ?: root["duration"].doubleOrNull()
            ?: 5.0

        val parsedActions = ArrayList<OgrafActionDuration>(4)
        fun parseActionsNode(elem: JsonElement?) {
            when (elem) {
                is JsonArray -> {
                    for (item in elem) {
                        val obj = item as? JsonObject ?: continue
                        val type = obj["type"].strOrNull() ?: obj["action"].strOrNull() ?: continue
                        val rawMs = obj["durationMs"].doubleOrNull() ?: obj["duration"].doubleOrNull() ?: continue
                        val ms = normalizeDurationToMs(rawMs)
                        val cid = obj["customActionId"].strOrNull() ?: obj["id"].strOrNull()
                        if (parsedActions.none { it.type == type && it.customActionId == cid }) {
                            parsedActions.add(OgrafActionDuration(type, ms, cid))
                        }
                    }
                }
                is JsonObject -> {
                    for ((actKey, actVal) in elem.entries) {
                        val rawNum = when (actVal) {
                            is JsonPrimitive -> actVal.doubleOrNull()
                            is JsonObject -> actVal["durationMs"].doubleOrNull() ?: actVal["duration"].doubleOrNull()
                            else -> null
                        } ?: continue
                        val ms = normalizeDurationToMs(rawNum)
                        if (parsedActions.none { it.type == actKey }) {
                            parsedActions.add(OgrafActionDuration(actKey, ms))
                        }
                    }
                }
                else -> {}
            }
        }
        parseActionsNode(root["actionDurations"])
        parseActionsNode(vExt?.get("actionDurations"))
        if (parsedActions.isEmpty()) {
            parsedActions.add(OgrafActionDuration("playAction", 800L))
            parsedActions.add(OgrafActionDuration("stopAction", 500L))
        }

        val customActions = ArrayList<OgrafCustomActionSpec>(4)
        (root["customActions"] as? JsonArray)?.forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            val cid = obj["id"].strOrNull()?.takeIf { it.isNotBlank() } ?: return@forEach
            val cname = obj["name"].strOrNull()?.takeIf { it.isNotBlank() } ?: obj["title"].strOrNull() ?: cid
            val cdesc = obj["description"].strOrNull() ?: ""
            val durFromMap = parsedActions.firstOrNull { it.type == "customAction" && it.customActionId == cid }?.durationMs
            val durMs = obj["durationMs"].longOrNull()
                ?: obj["duration"].doubleOrNull()?.let(::normalizeDurationToMs)
                ?: durFromMap
                ?: 450L
            customActions.add(OgrafCustomActionSpec(cid, cname, cdesc, durMs))
        }

        // Parse schema.properties in exact JSON declaration order (up to 20 properties)
        val properties = ArrayList<OgrafPropertySpec>(20)
        val schemaProps = (root["schema"] as? JsonObject)?.get("properties") as? JsonObject
        if (schemaProps != null) {
            for ((propKey, propElem) in schemaProps.entries.take(20)) {
                val propObj = propElem as? JsonObject ?: continue
                val rawType = (propObj["type"].strOrNull() ?: "string").lowercase(Locale.US)
                val title = propObj["title"].strOrNull()?.takeIf { it.isNotBlank() } ?: humanizePropertyKey(propKey)
                val rawGdd = propObj["gddType"].strOrNull()
                val pattern = propObj["pattern"].strOrNull()
                val format = propObj["format"].strOrNull()
                val minimum = propObj["minimum"].floatOrNull()
                val maximum = propObj["maximum"].floatOrNull()

                val enumVals = (propObj["enum"] as? JsonArray)
                    ?.mapNotNull { it.primitiveStringOrNull() }
                    .orEmpty()

                val gddOptions = propObj["gddOptions"] as? JsonObject
                val labelsElem = gddOptions?.get("labels")
                val resolvedEnumValues: List<String>
                val resolvedEnumLabels: List<String>
                when (labelsElem) {
                    is JsonObject -> {
                        resolvedEnumValues = if (enumVals.isNotEmpty()) enumVals else labelsElem.keys.toList()
                        resolvedEnumLabels = resolvedEnumValues.map { v ->
                            labelsElem[v].primitiveStringOrNull() ?: v
                        }
                    }
                    is JsonArray -> {
                        resolvedEnumValues = enumVals
                        val rawLabels = labelsElem.mapNotNull { it.primitiveStringOrNull() }
                        resolvedEnumLabels = if (rawLabels.size == resolvedEnumValues.size) {
                            rawLabels
                        } else {
                            resolvedEnumValues.mapIndexed { idx, v -> rawLabels.getOrElse(idx) { v } }
                        }
                    }
                    else -> {
                        resolvedEnumValues = enumVals
                        resolvedEnumLabels = enumVals
                    }
                }

                val rawDefault = propObj["default"].primitiveStringOrNull() ?: ""
                val isHexPattern = pattern != null &&
                    pattern.contains("#") &&
                    (pattern.contains("0-9a-fA-F") || pattern.contains("0-9A-Fa-f") || pattern.contains("hex", ignoreCase = true))
                val isHexDefault = HEX_COLOR_REGEX.matches(rawDefault.trim())
                val isColorField = rawGdd == "color-rrggbb" ||
                    rawGdd == "color-rrggbbaa" ||
                    format.equals("color", ignoreCase = true) ||
                    isHexPattern ||
                    isHexDefault

                val effectiveGddType = when {
                    resolvedEnumValues.isNotEmpty() || rawGdd == "select" -> "select"
                    isColorField -> {
                        if (rawGdd == "color-rrggbbaa" || rawDefault.trim().length == 9 || pattern?.contains("{8}") == true) {
                            "color-rrggbbaa"
                        } else {
                            "color-rrggbb"
                        }
                    }
                    !rawGdd.isNullOrBlank() -> rawGdd
                    rawType == "boolean" -> "boolean"
                    rawType == "integer" || rawType == "number" -> "single-line"
                    else -> "single-line"
                }

                val effectiveDefault = when {
                    rawDefault.isNotEmpty() -> rawDefault
                    resolvedEnumValues.isNotEmpty() -> resolvedEnumValues.first()
                    isColorField -> "#FFFFFF"
                    rawType == "boolean" -> "false"
                    rawType == "integer" -> (minimum?.roundToInt() ?: 0).toString()
                    rawType == "number" -> (minimum ?: 0f).toString()
                    else -> ""
                }

                properties.add(
                    OgrafPropertySpec(
                        key = propKey,
                        title = title,
                        type = rawType,
                        gddType = effectiveGddType,
                        defaultValue = effectiveDefault,
                        minimum = minimum,
                        maximum = maximum,
                        enumValues = resolvedEnumValues,
                        enumLabels = resolvedEnumLabels
                    )
                )
            }
        }

        val propKeys = properties.map { it.key }.toSet()
        val explicitStyle = vExt?.get("builtInRendererStyle").strOrNull()
        val inferredStyle = when {
            !explicitStyle.isNullOrBlank() -> explicitStyle
            id.contains("breaking-news", ignoreCase = true) || ("liveBadgeText" in propKeys && "headline" in propKeys) -> "BreakingNews"
            id.contains("sports-match", ignoreCase = true) || id.contains("sport-match", ignoreCase = true) || ("teamAName" in propKeys && "teamBName" in propKeys) -> "SportMatchResult"
            id.contains("clip-effect", ignoreCase = true) -> "ClipEffectPunch"
            else -> "WorkshopLayers"
        }

        val explicitCategory = vExt?.get("category").strOrNull() ?: root["category"].strOrNull()
        val inferredCategory = when {
            !explicitCategory.isNullOrBlank() -> explicitCategory
            inferredStyle == "BreakingNews" || name.contains("Lower Third", ignoreCase = true) -> "Lower Thirds"
            inferredStyle == "SportMatchResult" || name.contains("Result", ignoreCase = true) || name.contains("Graph", ignoreCase = true) || name.contains("Score", ignoreCase = true) -> "Graphs"
            inferredStyle == "ClipEffectPunch" || name.contains("Effect", ignoreCase = true) -> "Effects"
            name.contains("Callout", ignoreCase = true) -> "Callouts"
            else -> "Titles"
        }

        val roundTrippedLayers = (vExt?.get("workshopLayers") as? JsonArray)?.mapNotNull { elem ->
            try {
                lenientJson.decodeFromJsonElement(WorkshopLayerElement.serializer(), elem)
            } catch (_: Throwable) {
                null
            }
        }.orEmpty()

        val finalLayers = if (roundTrippedLayers.isNotEmpty() || inferredStyle != "WorkshopLayers") {
            roundTrippedLayers
        } else {
            synthesizeLayersFromProperties(name, properties)
        }

        return OgrafManifest(
            id = id,
            name = name,
            description = description,
            author = author,
            version = version,
            category = inferredCategory,
            durationSeconds = if (rawDurationSec.isFinite() && rawDurationSec > 0.0) rawDurationSec else 5.0,
            supportsNonRealTime = supportsNrt,
            properties = properties,
            actionDurations = parsedActions,
            customActions = customActions,
            builtInRendererStyle = inferredStyle,
            workshopLayers = finalLayers
        )
    }

    internal fun synthesizeLayersFromProperties(
        templateName: String,
        properties: List<OgrafPropertySpec>
    ): List<WorkshopLayerElement> {
        val textProps = properties.filter {
            it.type == "string" && !it.gddType.startsWith("color") && it.gddType != "select"
        }
        val colorProps = properties.filter { it.gddType.startsWith("color") }
        val numProps = properties.filter { it.type == "number" || it.type == "integer" }

        val primaryHex = colorProps.getOrNull(0)?.defaultValue?.takeIf { it.startsWith("#") } ?: "#EE5340"
        val bgHex = colorProps.getOrNull(1)?.defaultValue?.takeIf { it.startsWith("#") } ?: "#141822"
        val layers = ArrayList<WorkshopLayerElement>(5)

        layers.add(
            WorkshopLayerElement(
                id = "synth_card",
                layerType = "PillBox",
                name = "Backdrop Card",
                textValue = "",
                boundPropertyKey = colorProps.getOrNull(1)?.key ?: "",
                xNorm = 0.50f,
                yNorm = 0.78f,
                widthNorm = 0.62f,
                heightNorm = 0.16f,
                fillColorHex = bgHex,
                bgColorHex = bgHex,
                bgOpacity = 0.88f,
                strokeColorHex = primaryHex,
                strokeWidth = 1.8f,
                cornerRadius = 12f,
                introMotion = "SlideUp",
                outroMotion = "SlideDown"
            )
        )
        layers.add(
            WorkshopLayerElement(
                id = "synth_accent",
                layerType = "AccentBar",
                name = "Brand Accent",
                textValue = "",
                boundPropertyKey = colorProps.getOrNull(0)?.key ?: "",
                xNorm = 0.50f,
                yNorm = 0.71f,
                widthNorm = 0.58f,
                heightNorm = 0.010f,
                fillColorHex = primaryHex,
                secondaryColorHex = "#F5A623",
                useGradient = true,
                cornerRadius = 4f,
                introMotion = "WipeReveal",
                outroMotion = "WipeHide",
                staggerDelayMs = 80L
            )
        )
        val firstText = textProps.getOrNull(0)
        layers.add(
            WorkshopLayerElement(
                id = "synth_headline",
                layerType = "Text",
                name = firstText?.title ?: "Headline",
                textValue = firstText?.defaultValue?.ifBlank { templateName } ?: templateName,
                boundPropertyKey = firstText?.key ?: "",
                xNorm = 0.50f,
                yNorm = 0.76f,
                widthNorm = 0.56f,
                heightNorm = 0.07f,
                fontSizeSp = 38f,
                bold = true,
                fillColorHex = "#FFFFFF",
                bgOpacity = 0f,
                introMotion = "SlideUp",
                outroMotion = "FadeBlur",
                staggerDelayMs = 120L
            )
        )
        val secondText = textProps.getOrNull(1)
        if (secondText != null) {
            layers.add(
                WorkshopLayerElement(
                    id = "synth_subtitle",
                    layerType = "Text",
                    name = secondText.title,
                    textValue = secondText.defaultValue,
                    boundPropertyKey = secondText.key,
                    xNorm = 0.50f,
                    yNorm = 0.825f,
                    widthNorm = 0.54f,
                    heightNorm = 0.05f,
                    fontSizeSp = 22f,
                    bold = false,
                    fillColorHex = "#C8D2E2",
                    bgOpacity = 0f,
                    introMotion = "SlideUp",
                    outroMotion = "FadeBlur",
                    staggerDelayMs = 180L
                )
            )
        } else if (numProps.isNotEmpty()) {
            val np = numProps.first()
            layers.add(
                WorkshopLayerElement(
                    id = "synth_metric",
                    layerType = "ProgressGraph",
                    name = np.title,
                    textValue = np.title,
                    boundPropertyKey = np.key,
                    xNorm = 0.50f,
                    yNorm = 0.83f,
                    widthNorm = 0.52f,
                    heightNorm = 0.045f,
                    fontSizeSp = 20f,
                    fillColorHex = primaryHex,
                    numericValue = np.defaultValue.toFloatOrNull() ?: 75f,
                    numericMax = np.maximum ?: 100f
                )
            )
        }
        return layers
    }

    // =========================================================================
    // 3. LOTTIE DETECTION & PROBE API
    // =========================================================================

    fun isLottieJson(jsonText: String): Boolean {
        val trimmed = jsonText.trim().removePrefix("\uFEFF")
        if (trimmed.length < 20 || !trimmed.startsWith("{")) return false
        if (!trimmed.contains("\"layers\"") || !trimmed.contains("\"fr\"")) return false
        val root = try {
            lenientJson.parseToJsonElement(trimmed) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: return false
        return isLottieObject(root)
    }

    internal fun isLottieObject(root: JsonObject): Boolean {
        val hasVersion = root["v"] is JsonPrimitive
        val hasFr = root["fr"]?.doubleOrNull() != null
        val hasIp = root["ip"]?.doubleOrNull() != null
        val hasOp = root["op"]?.doubleOrNull() != null
        val hasLayers = root["layers"] is JsonArray
        return hasVersion && hasFr && hasIp && hasOp && hasLayers
    }

    /**
     * Extracts composition width (`w`), height (`h`), frame rate (`fr`), and frame count (`op - ip`) from Lottie JSON.
     * Bodymovin Lottie JSON から幅 (`w`)・高さ (`h`)・フレームレート (`fr`)・総フレーム数 (`op - ip`) を抽出します。
     */
    fun parseLottieDimensionsAndDuration(
        jsonText: String,
        defaultFps: Double = 24.0
    ): MediaProbeData? {
        val trimmed = jsonText.trim().removePrefix("\uFEFF")
        if (!trimmed.startsWith("{")) return null
        val root = try {
            lenientJson.parseToJsonElement(trimmed) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: return null
        if (!isLottieObject(root)) return null

        val w = (root["w"].intOrNull() ?: 1920).coerceIn(16, 8192)
        val h = (root["h"].intOrNull() ?: 1080).coerceIn(16, 8192)
        val fr = (root["fr"].doubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: defaultFps).coerceIn(1.0, 240.0)
        val ip = root["ip"].doubleOrNull() ?: 0.0
        val op = root["op"].doubleOrNull() ?: (ip + fr * 5.0)
        val durFrames = ceil(max(1.0, op - ip)).toLong().coerceAtLeast(1L)
        return MediaProbeData(width = w, height = h, fps = fr, durationFrames = durFrames)
    }


    // =========================================================================
    // 4. FRAME RENDERER FORWARDERS / フレームレンダラ委譲メソッド
    // =========================================================================

    /**
     * Renders a deterministic Non-Real-Time (NRT) EBU OGraf frame into an `ARGB_8888` pixel buffer.
     * 非リアルタイム (NRT) スケジュールに基づき EBU OGraf の指定フレームを `ARGB_8888` 配列へ描画します。
     */
    fun renderOgrafFrame(
        manifest: OgrafManifest,
        values: Map<String, String>,
        scheduledActions: List<OgrafScheduledAction>,
        localFrame: Long,
        clipDurationFrames: Long,
        fps: Double,
        width: Int,
        height: Int,
        looping: Boolean = false,
        backgroundArgb: IntArray? = null
    ): IntArray = renderOgrafFrameImpl(
        manifest = manifest,
        values = values,
        scheduledActions = scheduledActions,
        localFrame = localFrame,
        clipDurationFrames = clipDurationFrames,
        fps = fps,
        width = width,
        height = height,
        looping = looping,
        backgroundArgb = backgroundArgb
    )

    /**
     * Evaluates and rasterizes a Bodymovin Lottie JSON animation at [localFrame] into an `ARGB_8888` buffer.
     * Bodymovin Lottie JSON アニメーションの指定フレーム [localFrame] を評価・ラスタライズし `ARGB_8888` 配列を返します。
     */
    fun renderLottieFrame(
        lottieJson: String,
        localFrame: Long,
        fps: Double,
        width: Int,
        height: Int,
        looping: Boolean = true
    ): IntArray = renderLottieFrameImpl(
        lottieJson = lottieJson,
        localFrame = localFrame,
        fps = fps,
        width = width,
        height = height,
        looping = looping
    )
}
