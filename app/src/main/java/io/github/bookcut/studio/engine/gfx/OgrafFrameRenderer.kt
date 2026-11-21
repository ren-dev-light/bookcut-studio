package io.github.bookcut.studio.engine.gfx

import io.github.bookcut.studio.core.model.AnimCurveModifierSpec
import io.github.bookcut.studio.core.model.AnimCurveType
import io.github.bookcut.studio.core.model.AnimEasePreset
import io.github.bookcut.studio.core.model.OgrafManifest
import io.github.bookcut.studio.core.model.OgrafScheduledAction
import io.github.bookcut.studio.core.model.WorkshopLayerElement
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Deterministic Non-Real-Time (NRT) EBU OGraf v1.0 & Workshop Layer Frame Renderer.
 *
 * Rendering Pipeline:
 * - Evaluates scheduled EBU OGraf actions (`playAction` intro progression, arbitrary hold across NLE clip
 *   extensions, `stopAction` exit visibility, and `customAction` step/pulse triggers) into [ActionEvalState].
 * - Automatically adapts layouts across landscape (`16:9`), vertical short (`9:16`), and square (`1:1`)
 *   aspect ratios without clipping badges or lower-third banners.
 * - Dispatches specialized broadcast styles (`BreakingNews`, `SportMatch`, `ClipEffectPunch`) and general
 *   multi-layer `WorkshopLayers` compositions (with `AnimCurves` easing, shapes, progress bars, and CJK text)
 *   onto [SoftwareSurface].
 *
 * EBU OGraf v1.0 非リアルタイム (NRT) アクション評価およびマルチレイヤーフレームレンダラ。
 *
 * レンダリングパイプライン:
 * - スケジュールされた OGraf アクション (`playAction` インアニメーション、任意のクリップ長ホールド、
 *   `stopAction` アウトアニメーション、`customAction` パルス/ステップ) を [ActionEvalState] として決定論的に評価します。
 * - 横型 (`16:9`)・縦型ショート (`9:16`)・正方形 (`1:1`) のアスペクト比に応じたレスポンシブ配置を自動計算します。
 * - ニュース速報・スポーツスコア・エフェクトパンチ等の専用放送スタイル、および `AnimCurves` イージングや日本語組版を
 *   備えた汎用レイヤーコンポジションを [SoftwareSurface] 上へアンチエイリアス描画します。
 */

/**
 * Evaluated per-frame OGraf action envelope state (`playAction`, `stopAction`, `customAction`).
 * フレームごとの OGraf アクション評価状態（イントロ進行度・アウトロ可視度・カスタムアクションパルス）。
 */
internal data class ActionEvalState(
    val effFrame: Long,
    val introProgress: Float,    // 0..1 across playAction
    val outroVisibility: Float,  // 1..0 across stopAction (0 on final frame when stop finishes)
    val customPulse: Float,      // 0..1..0 pulse during customAction
    val customStepCount: Int,
    val elapsedSeconds: Float
)

/**
 * Evaluates the OGraf action schedule at [localFrame] and renders the active template style onto an `ARGB_8888` buffer.
 * 指定フレーム [localFrame] における OGraf アクションスケジュールを評価し、対応スタイルを `ARGB_8888` 配列へ描画します。
 */
internal fun OgrafAndLottieEngine.renderOgrafFrameImpl(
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
): IntArray {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val totalPixels = w * h
    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
    val safeDurFrames = clipDurationFrames.coerceAtLeast(1L)

    val effFrame = if (looping) {
        ((localFrame % safeDurFrames) + safeDurFrames) % safeDurFrames
    } else {
        localFrame.coerceIn(0L, safeDurFrames - 1L)
    }

    val schedule = scheduledActions.ifEmpty {
        manifest.buildInitialSchedule(safeDurFrames, safeFps)
    }

    // 1. Evaluate Play (intro), Hold, Stop (outro), and Custom Actions
    val playAct = schedule.firstOrNull { it.type == "playAction" }
    val introProgress = if (playAct == null) {
        1f
    } else {
        val pStart = playAct.frameOffset.coerceAtLeast(0L)
        if (effFrame < pStart) {
            0f
        } else {
            val pFrames = max(1.0, (playAct.durationMs.coerceAtLeast(1L) / 1000.0) * safeFps)
            (((effFrame - pStart + 1L).toDouble()) / pFrames).toFloat().coerceIn(0f, 1f)
        }
    }

    val stopAct = schedule
        .filter { it.type == "stopAction" }
        .maxByOrNull { it.frameOffset }
    val outroVisibility = if (stopAct == null || effFrame < stopAct.frameOffset) {
        1f
    } else {
        val sFrames = max(1.0, (stopAct.durationMs.coerceAtLeast(1L) / 1000.0) * safeFps)
        val exitFrac = (((effFrame - stopAct.frameOffset + 1L).toDouble()) / sFrames).toFloat().coerceIn(0f, 1f)
        (1f - exitFrac).coerceIn(0f, 1f)
    }

    var customPulse = 0f
    var customSteps = 0
    for (act in schedule) {
        if (act.type == "customAction" && effFrame >= act.frameOffset) {
            customSteps++
            val cFrames = max(1.0, (act.durationMs.coerceAtLeast(100L) / 1000.0) * safeFps)
            val rel = (effFrame - act.frameOffset).toDouble() / cFrames
            if (rel in 0.0..1.0) {
                customPulse = max(customPulse, sin(rel * PI).toFloat())
            }
        }
    }

    val evalState = ActionEvalState(
        effFrame = effFrame,
        introProgress = introProgress,
        outroVisibility = outroVisibility,
        customPulse = customPulse,
        customStepCount = customSteps,
        elapsedSeconds = (effFrame.toDouble() / safeFps).toFloat()
    )

    val mergedValues = HashMap<String, String>(manifest.properties.size + values.size + 4)
    for (p in manifest.properties) {
        mergedValues[p.key] = p.defaultValue
    }
    mergedValues.putAll(values)

    val rendererStyleNorm = manifest.builtInRendererStyle.trim().lowercase(Locale.US)

    // Special full-frame video filter style: ClipEffectPunch
    if (rendererStyleNorm == "clipeffectpunch") {
        return renderClipEffectPunch(w, h, mergedValues, evalState, backgroundArgb)
    }

    val basePixels = if (backgroundArgb != null && backgroundArgb.isNotEmpty()) {
        if (backgroundArgb.size == totalPixels) {
            backgroundArgb.copyOf()
        } else {
            IntArray(totalPixels) { idx -> if (idx < backgroundArgb.size) backgroundArgb[idx] else 0 }
        }
    } else {
        IntArray(totalPixels)
    }

    if (introProgress <= 1e-4f || outroVisibility <= 1e-4f) {
        return basePixels
    }

    val surface = SoftwareSurface(w, h, basePixels)
    when (rendererStyleNorm) {
        "clipeffectpunch" -> return renderClipEffectPunch(w, h, mergedValues, evalState, backgroundArgb)
        "breakingnews" -> renderBreakingNewsStyle(surface, mergedValues, evalState)
        "sportmatchresult", "sportmatch" -> renderSportMatchResultStyle(surface, mergedValues, evalState)
        else -> {
            val layers = manifest.workshopLayers.ifEmpty {
                synthesizeLayersFromProperties(manifest.name, manifest.properties)
            }
            renderWorkshopLayersStyle(surface, manifest, layers, mergedValues, evalState)
        }
    }
    return surface.pixels
}

/**
 * Broadcast Breaking News lower-third renderer (`modern-breaking-news-v2`) with live badge, dual banner, and scrolling ticker.
 * ライブバッジ・2 段バナー・スクロールティッカーを備えたニュース速報ローワーサード描画処理。
 */
internal fun OgrafAndLottieEngine.renderBreakingNewsStyle(
    surface: SoftwareSurface,
    vals: Map<String, String>,
    st: ActionEvalState
) {
    val w = surface.width.toFloat()
    val h = surface.height.toFloat()
    val aspect = w / h.coerceAtLeast(1f)
    val isVertical = aspect < 0.78f
    val isSquare = aspect in 0.78f..1.25f
    val minDim = min(w, h)

    val liveText = vals["liveBadgeText"]?.ifBlank { "LIVE" } ?: "LIVE"
    val breakingText = vals["breakingText"]?.ifBlank { "BREAKING" } ?: "BREAKING"
    val newsText = vals["newsText"]?.ifBlank { "NEWS" } ?: "NEWS"
    val categoryLabel = vals["categoryLabel"] ?: "WORLD REPORT"
    val headline = vals["headline"] ?: "BREAKING NEWS HEADLINE"
    val subtitle = vals["subtitle"] ?: ""
    val ticker = vals["tickerText"] ?: ""
    val layoutStyle = vals["layoutStyle"] ?: "Standard"

    val primaryArgb = parseColorArgb(vals["primaryColor"], 0xFFD92525.toInt())
    val accentArgb = parseColorArgb(vals["accentColor"], 0xFFF5A623.toInt())
    val panelBgArgb = parseColorArgb(vals["panelBgColor"], 0xFF111622.toInt())
    val headlineArgb = parseColorArgb(vals["headlineTextColor"], 0xFFFFFFFF.toInt())

    val introEase = easeOutCubic(st.introProgress)
    val exitEase = easeInOutCubic(st.outroVisibility)
    val masterVis = (introEase * exitEase).coerceIn(0f, 1f)
    if (masterVis <= 0.005f) return

    val compactMul = if (layoutStyle.equals("Compact", ignoreCase = true)) 0.80f else 1.0f
    val cardW = when {
        isVertical -> w * 0.88f
        isSquare -> w * 0.84f
        layoutStyle.equals("Compact", ignoreCase = true) -> w * 0.58f
        else -> w * 0.78f
    }
    val cardH = (if (isVertical) h * 0.17f else h * 0.21f) * compactMul
    val cardX = when {
        isVertical || isSquare || layoutStyle.equals("Centered", ignoreCase = true) -> (w - cardW) * 0.5f
        else -> w * 0.055f
    }
    val baseCardY = if (isVertical) h * 0.73f else h * 0.72f
    val slideOffset = (1f - masterVis) * cardH * 0.65f
    val cardY = baseCardY + slideOffset
    val cornerR = (minDim * 0.012f).coerceIn(3f, 16f)

    // 1. Soft drop shadow
    surface.drawSoftShadowRoundedRect(
        x = cardX,
        y = cardY + minDim * 0.008f,
        w = cardW,
        h = cardH,
        radius = cornerR,
        spread = minDim * 0.014f,
        colorArgb = withAlphaMul(0x88000000.toInt(), masterVis)
    )

    // 2. Main Dark Broadcast Headline Panel (wipes horizontally on intro)
    val wipeW = (cardW * easeOutExpo((st.introProgress * 1.15f).coerceIn(0f, 1f))).coerceAtLeast(4f)
    surface.fillGradientRoundedRect(
        x = cardX,
        y = cardY + cardH * 0.26f,
        w = cardW,
        h = cardH * 0.52f,
        radius = cornerR * 0.75f,
        colorStartArgb = withAlphaMul(panelBgArgb, masterVis * 0.95f),
        colorEndArgb = withAlphaMul(blendRgb(panelBgArgb, 0xFF1F293D.toInt(), 0.45f), masterVis * 0.95f),
        horizontal = true,
        clipRightX = cardX + wipeW
    )

    // Left vertical accent stripe + customAction flash
    val flashMix = (st.customPulse * 0.65f).coerceIn(0f, 1f)
    val stripeColor = blendRgb(primaryArgb, accentArgb, flashMix)
    surface.fillRoundedRect(
        x = cardX,
        y = cardY + cardH * 0.26f,
        w = (minDim * 0.011f).coerceAtLeast(4f),
        h = cardH * 0.52f * masterVis,
        radius = cornerR * 0.4f,
        colorArgb = withAlphaMul(stripeColor, masterVis)
    )

    // 3. Top Tier: LIVE Badge + BREAKING + NEWS + Category Pill
    val topTierH = cardH * 0.26f
    val topY = cardY
    val badgePop = easeOutBack(((st.introProgress - 0.08f) / 0.72f).coerceIn(0f, 1f)) * exitEase
    if (badgePop > 0.02f) {
        var curX = cardX
        val liveW = (cardH * 0.52f).coerceAtMost(cardW * 0.18f)
        val pulseAlpha = (0.85f + 0.15f * sin(st.elapsedSeconds * 6.0f) + st.customPulse * 0.15f).coerceIn(0f, 1f)
        surface.fillRoundedRect(
            x = curX,
            y = topY,
            w = liveW * badgePop,
            h = topTierH,
            radius = cornerR * 0.55f,
            colorArgb = withAlphaMul(primaryArgb, masterVis * pulseAlpha)
        )
        // Live dot
        val dotR = (topTierH * 0.18f).coerceAtLeast(2f)
        surface.fillCircle(
            cx = curX + topTierH * 0.42f,
            cy = topY + topTierH * 0.5f,
            radius = dotR,
            colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), masterVis)
        )
        surface.drawText(
            text = liveText,
            x = curX + topTierH * 0.72f,
            y = topY + topTierH * 0.5f,
            pxSize = topTierH * 0.56f,
            colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), masterVis),
            bold = true,
            alignH = 0
        )
        curX += liveW + minDim * 0.008f

        // BREAKING pill
        val brkW = (cardW * 0.22f).coerceAtLeast(topTierH * 2.2f)
        surface.fillRoundedRect(
            x = curX,
            y = topY,
            w = brkW * badgePop,
            h = topTierH,
            radius = cornerR * 0.45f,
            colorArgb = withAlphaMul(primaryArgb, masterVis)
        )
        surface.drawText(
            text = breakingText,
            x = curX + brkW * 0.5f,
            y = topY + topTierH * 0.5f,
            pxSize = topTierH * 0.58f,
            colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), masterVis),
            bold = true,
            alignH = 1
        )
        curX += brkW + minDim * 0.005f

        // NEWS accent pill
        val newsW = (cardW * 0.14f).coerceAtLeast(topTierH * 1.4f)
        surface.fillRoundedRect(
            x = curX,
            y = topY,
            w = newsW * badgePop,
            h = topTierH,
            radius = cornerR * 0.45f,
            colorArgb = withAlphaMul(accentArgb, masterVis)
        )
        surface.drawText(
            text = newsText,
            x = curX + newsW * 0.5f,
            y = topY + topTierH * 0.5f,
            pxSize = topTierH * 0.58f,
            colorArgb = withAlphaMul(0xFF10141C.toInt(), masterVis),
            bold = true,
            alignH = 1
        )
        curX += newsW + minDim * 0.010f

        if (categoryLabel.isNotBlank() && curX + topTierH * 1.5f < cardX + cardW) {
            surface.drawText(
                text = categoryLabel.uppercase(Locale.US),
                x = curX,
                y = topY + topTierH * 0.5f,
                pxSize = topTierH * 0.48f,
                colorArgb = withAlphaMul(accentArgb, masterVis * 0.95f),
                bold = true,
                alignH = 0
            )
        }
    }

    // 4. Headline & Subtitle Text inside Main Panel
    val textVis = (((st.introProgress - 0.18f) / 0.65f).coerceIn(0f, 1f) * exitEase).coerceIn(0f, 1f)
    if (textVis > 0.02f) {
        val padLeft = cardX + (minDim * 0.026f).coerceAtLeast(10f)
        val mainPanelTop = cardY + cardH * 0.26f
        val mainPanelH = cardH * 0.52f
        val maxHeadlineChars = if (isVertical) 28 else 52
        val clippedHeadline = if (headline.length > maxHeadlineChars) headline.take(maxHeadlineChars - 1) + "…" else headline

        val headlineY = if (subtitle.isNotBlank() && !layoutStyle.equals("Compact", ignoreCase = true)) {
            mainPanelTop + mainPanelH * 0.40f
        } else {
            mainPanelTop + mainPanelH * 0.52f
        }
        val headlinePx = (mainPanelH * (if (isVertical) 0.34f else 0.40f)).coerceAtLeast(9f)
        surface.drawText(
            text = clippedHeadline,
            x = padLeft,
            y = headlineY,
            pxSize = headlinePx,
            colorArgb = withAlphaMul(headlineArgb, textVis),
            bold = true,
            alignH = 0
        )

        if (subtitle.isNotBlank() && !layoutStyle.equals("Compact", ignoreCase = true)) {
            val maxSubChars = if (isVertical) 36 else 68
            val clippedSub = if (subtitle.length > maxSubChars) subtitle.take(maxSubChars - 1) + "…" else subtitle
            surface.drawText(
                text = clippedSub,
                x = padLeft,
                y = mainPanelTop + mainPanelH * 0.76f,
                pxSize = (mainPanelH * 0.23f).coerceAtLeast(7f),
                colorArgb = withAlphaMul(0xFFC8D2E4.toInt(), textVis * 0.92f),
                bold = false,
                alignH = 0
            )
        }
    }

    // 5. Bottom Ticker Crawl Strip
    if (ticker.isNotBlank() && !layoutStyle.equals("Compact", ignoreCase = true)) {
        val tickerTop = cardY + cardH * 0.80f
        val tickerH = cardH * 0.20f
        val tickerW = cardW * easeOutCubic(((st.introProgress - 0.22f) / 0.65f).coerceIn(0f, 1f))
        if (tickerW > 8f) {
            surface.fillRoundedRect(
                x = cardX,
                y = tickerTop,
                w = tickerW,
                h = tickerH,
                radius = cornerR * 0.45f,
                colorArgb = withAlphaMul(blendRgb(primaryArgb, 0xFF0B0E16.toInt(), 0.72f), masterVis * 0.96f)
            )
            surface.fillRoundedRect(
                x = cardX,
                y = tickerTop,
                w = cardW,
                h = (minDim * 0.003f).coerceAtLeast(1.5f),
                radius = 1f,
                colorArgb = withAlphaMul(accentArgb, masterVis)
            )
            val scrollChars = ((st.elapsedSeconds * 7f).toInt()) % ticker.length.coerceAtLeast(1)
            val rotatedTicker = (ticker.substring(scrollChars) + "   •   " + ticker.substring(0, scrollChars))
                .take(if (isVertical) 40 else 72)
            surface.drawText(
                text = rotatedTicker,
                x = cardX + minDim * 0.02f,
                y = tickerTop + tickerH * 0.52f,
                pxSize = (tickerH * 0.56f).coerceAtLeast(7f),
                colorArgb = withAlphaMul(0xFFF3F6FC.toInt(), masterVis),
                bold = false,
                alignH = 0
            )
        }
    }

    if (st.customPulse > 0.03f) {
        surface.strokeRoundedRect(
            x = cardX,
            y = cardY + cardH * 0.26f,
            w = cardW,
            h = cardH * 0.52f,
            radius = cornerR * 0.75f,
            strokeWidth = (minDim * 0.0045f).coerceAtLeast(2f),
            colorArgb = withAlphaMul(accentArgb, st.customPulse * masterVis)
        )
    }
}

/**
 * Broadcast Sport Match scorebug renderer with team crests, score animation, and custom goal/card flash banner.
 * チームカラー・スコア表示・ゴール/カード通知フラッシュを備えたスポーツ中継スコアバグ描画処理。
 */
internal fun OgrafAndLottieEngine.renderSportMatchResultStyle(
    surface: SoftwareSurface,
    vals: Map<String, String>,
    st: ActionEvalState
) {
    val w = surface.width.toFloat()
    val h = surface.height.toFloat()
    val aspect = w / h.coerceAtLeast(1f)
    val isVertical = aspect < 0.78f
    val minDim = min(w, h)

    val teamAName = vals["teamAName"]?.ifBlank { "TEAM A" } ?: "TEAM A"
    val teamAScoreTarget = (vals["teamAScore"]?.toIntOrNull() ?: 0).coerceIn(0, 999)
    val teamAColor = parseColorArgb(vals["teamAColor"], 0xFF1E62D0.toInt())
    val showCapA = vals["showTeamACaption"]?.equals("true", ignoreCase = true) != false

    val teamBName = vals["teamBName"]?.ifBlank { "TEAM B" } ?: "TEAM B"
    val teamBScoreTarget = (vals["teamBScore"]?.toIntOrNull() ?: 0).coerceIn(0, 999)
    val teamBColor = parseColorArgb(vals["teamBColor"], 0xFFE63946.toInt())
    val showCapB = vals["showTeamBCaption"]?.equals("true", ignoreCase = true) != false

    val matchStatus = (vals["matchStatus"] ?: "FINAL").uppercase(Locale.US)
    val userScale = (vals["scale"]?.toFloatOrNull() ?: 1.0f).coerceIn(0.5f, 2.0f)

    val introEase = easeOutBack(st.introProgress)
    val scoreCountFrac = easeOutCubic(((st.introProgress - 0.15f) / 0.75f).coerceIn(0f, 1f))
    val exitEase = easeInOutCubic(st.outroVisibility)
    val vis = (easeOutCubic(st.introProgress) * exitEase).coerceIn(0f, 1f)
    if (vis <= 0.005f) return

    val dispScoreA = (teamAScoreTarget * scoreCountFrac).roundToInt()
    val dispScoreB = (teamBScoreTarget * scoreCountFrac).roundToInt()

    val baseBoardW = (if (isVertical) w * 0.88f else w * 0.66f) * userScale.coerceIn(0.6f, 1.35f)
    val boardW = baseBoardW.coerceAtMost(w * 0.94f)
    val boardH = (if (isVertical) h * 0.12f else h * 0.15f) * userScale.coerceIn(0.65f, 1.35f)
    val cx = w * 0.5f
    val cy = (if (isVertical) h * 0.80f else h * 0.82f) + (1f - vis) * boardH * 0.55f
    val scaleAnim = (0.86f + 0.14f * introEase).coerceIn(0.5f, 1.12f)
    val effW = boardW * scaleAnim
    val effH = boardH * scaleAnim
    val left = cx - effW * 0.5f
    val top = cy - effH * 0.5f
    val cornerR = (effH * 0.18f).coerceIn(4f, 18f)

    // Shadow + Main Chassis
    surface.drawSoftShadowRoundedRect(
        x = left,
        y = top + minDim * 0.008f,
        w = effW,
        h = effH,
        radius = cornerR,
        spread = minDim * 0.014f,
        colorArgb = withAlphaMul(0x88000000.toInt(), vis)
    )
    surface.fillRoundedRect(
        x = left,
        y = top,
        w = effW,
        h = effH,
        radius = cornerR,
        colorArgb = withAlphaMul(0xFF101520.toInt(), vis * 0.95f)
    )

    // Left Team A Color Wing & Score Box
    val wingW = effW * 0.39f
    val scoreBoxW = effH * 0.82f
    surface.fillGradientRoundedRect(
        x = left,
        y = top,
        w = wingW,
        h = effH,
        radius = cornerR,
        colorStartArgb = withAlphaMul(teamAColor, vis * 0.92f),
        colorEndArgb = withAlphaMul(blendRgb(teamAColor, 0xFF101520.toInt(), 0.62f), vis * 0.95f),
        horizontal = true
    )

    // Right Team B Color Wing
    surface.fillGradientRoundedRect(
        x = left + effW - wingW,
        y = top,
        w = wingW,
        h = effH,
        radius = cornerR,
        colorStartArgb = withAlphaMul(blendRgb(teamBColor, 0xFF101520.toInt(), 0.62f), vis * 0.95f),
        colorEndArgb = withAlphaMul(teamBColor, vis * 0.92f),
        horizontal = true
    )

    // Center Status + Score Pods
    val centerPodW = effW - wingW * 2f + scoreBoxW * 1.4f
    val centerLeft = cx - centerPodW * 0.5f
    surface.fillRoundedRect(
        x = centerLeft,
        y = top + effH * 0.08f,
        w = centerPodW,
        h = effH * 0.84f,
        radius = cornerR * 0.7f,
        colorArgb = withAlphaMul(0xFF0A0D14.toInt(), vis * 0.96f)
    )

    // Status pill at top-center (`LIVE` red, `HALFTIME` amber, `FINAL` slate)
    val statusColor = when (matchStatus) {
        "LIVE" -> 0xFFE02828.toInt()
        "HALFTIME" -> 0xFFF5A623.toInt()
        else -> 0xFF344056.toInt()
    }
    val pillW = (effW * 0.16f).coerceAtLeast(effH * 0.9f)
    val pillH = effH * 0.28f
    surface.fillRoundedRect(
        x = cx - pillW * 0.5f,
        y = top - pillH * 0.45f,
        w = pillW,
        h = pillH,
        radius = pillH * 0.45f,
        colorArgb = withAlphaMul(statusColor, vis)
    )
    surface.drawText(
        text = matchStatus,
        x = cx,
        y = top - pillH * 0.45f + pillH * 0.52f,
        pxSize = (pillH * 0.58f).coerceAtLeast(7f),
        colorArgb = withAlphaMul(if (matchStatus == "HALFTIME") 0xFF10131A.toInt() else 0xFFFFFFFF.toInt(), vis),
        bold = true,
        alignH = 1
    )

    // Team Names & Scores
    surface.drawText(
        text = teamAName.take(14),
        x = left + (wingW - scoreBoxW * 0.5f) * 0.5f,
        y = cy,
        pxSize = (effH * 0.30f).coerceAtLeast(8f),
        colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), vis),
        bold = true,
        alignH = 1
    )
    surface.drawText(
        text = teamBName.take(14),
        x = left + effW - (wingW - scoreBoxW * 0.5f) * 0.5f,
        y = cy,
        pxSize = (effH * 0.30f).coerceAtLeast(8f),
        colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), vis),
        bold = true,
        alignH = 1
    )

    surface.drawText(
        text = dispScoreA.toString(),
        x = cx - centerPodW * 0.26f,
        y = cy + effH * 0.03f,
        pxSize = (effH * 0.48f).coerceAtLeast(10f),
        colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), vis),
        bold = true,
        alignH = 1
    )
    surface.drawText(
        text = "-",
        x = cx,
        y = cy + effH * 0.02f,
        pxSize = (effH * 0.36f).coerceAtLeast(8f),
        colorArgb = withAlphaMul(0xFF8C96AA.toInt(), vis),
        bold = true,
        alignH = 1
    )
    surface.drawText(
        text = dispScoreB.toString(),
        x = cx + centerPodW * 0.26f,
        y = cy + effH * 0.03f,
        pxSize = (effH * 0.48f).coerceAtLeast(10f),
        colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), vis),
        bold = true,
        alignH = 1
    )

    // Optional Team Captions & Ratio Comparison Strip underneath
    if (showCapA || showCapB) {
        val capY = top + effH + effH * 0.16f
        val barH = (effH * 0.10f).coerceAtLeast(3f)
        val totalScore = (teamAScoreTarget + teamBScoreTarget).coerceAtLeast(1)
        val ratioA = if (teamAScoreTarget == 0 && teamBScoreTarget == 0) 0.5f else teamAScoreTarget.toFloat() / totalScore
        if (capY + barH < h) {
            surface.fillRoundedRect(
                x = left + effW * 0.08f,
                y = capY,
                w = effW * 0.84f,
                h = barH,
                radius = barH * 0.5f,
                colorArgb = withAlphaMul(teamBColor, vis * 0.82f)
            )
            surface.fillRoundedRect(
                x = left + effW * 0.08f,
                y = capY,
                w = effW * 0.84f * ratioA * scoreCountFrac,
                h = barH,
                radius = barH * 0.5f,
                colorArgb = withAlphaMul(teamAColor, vis * 0.95f)
            )
        }
    }

    if (st.customPulse > 0.03f) {
        surface.strokeRoundedRect(
            x = left,
            y = top,
            w = effW,
            h = effH,
            radius = cornerR,
            strokeWidth = (minDim * 0.005f).coerceAtLeast(2f),
            colorArgb = withAlphaMul(0xFFF5A623.toInt(), st.customPulse * vis)
        )
    }
}

/**
 * Clip Effect overlay renderer applying zoom/shake/chromatic vignette accents over `backgroundArgb`.
 * 背景映像 `backgroundArgb` に対してズーム・シェイク・ビネットアクセントを合成するクリップエフェクト描画処理。
 */
internal fun OgrafAndLottieEngine.renderClipEffectPunch(
    w: Int,
    h: Int,
    vals: Map<String, String>,
    st: ActionEvalState,
    backgroundArgb: IntArray?
): IntArray {
    val total = w * h
    val src = if (backgroundArgb != null && backgroundArgb.size >= total) {
        backgroundArgb
    } else {
        // Standalone preview backdrop when rendered in Workshop / Package Manager without a video clip underneath
        IntArray(total) { idx ->
            val x = idx % w
            val y = idx / w
            val u = x.toFloat() / w.coerceAtLeast(1)
            val v = y.toFloat() / h.coerceAtLeast(1)
            val grid = if ((x % max(8, w / 16) == 0) || (y % max(8, h / 9) == 0)) 28 else 0
            val r = ((32 + 95 * u) + grid).roundToInt().coerceIn(0, 255)
            val g = ((38 + 64 * (1f - v)) + grid).roundToInt().coerceIn(0, 255)
            val b = ((62 + 110 * v) + grid).roundToInt().coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    val maxZoom = (vals["zoomAmount"]?.toFloatOrNull() ?: 1.22f).coerceIn(1.0f, 2.5f)
    val glowStrength = (vals["glowIntensity"]?.toFloatOrNull() ?: 0.42f).coerceIn(0f, 1.5f)
    val chroma = (vals["chromaticShift"]?.toFloatOrNull() ?: 0.28f).coerceIn(0f, 1.5f)
    val vig = (vals["vignetteStrength"]?.toFloatOrNull() ?: 0.35f).coerceIn(0f, 1f)
    val tintArgb = parseColorArgb(vals["accentTint"], 0xFFFF5A36.toInt())
    val tintR = ((tintArgb ushr 16) and 0xFF) / 255f
    val tintG = ((tintArgb ushr 8) and 0xFF) / 255f
    val tintB = (tintArgb and 0xFF) / 255f

    val envelope = (easeOutBack(st.introProgress) * easeInOutCubic(st.outroVisibility)).coerceIn(0f, 1.15f)
    val activeZoom = 1f + (maxZoom - 1f) * envelope + st.customPulse * 0.08f
    val invZoom = 1f / activeZoom.coerceAtLeast(0.2f)
    val chromaPx = chroma * envelope * (w * 0.012f)
    val glowEnv = (glowStrength * envelope + st.customPulse * 0.25f).coerceIn(0f, 1.2f)

    val out = IntArray(total)
    val cx = w * 0.5f
    val cy = h * 0.5f

    for (y in 0 until h) {
        val ny = (y - cy) / cy.coerceAtLeast(1f)
        val sy = (cy + (y - cy) * invZoom).roundToInt().coerceIn(0, h - 1)
        val sRow = sy * w
        val dRow = y * w
        for (x in 0 until w) {
            val nx = (x - cx) / cx.coerceAtLeast(1f)
            val sxCenter = cx + (x - cx) * invZoom
            val sxR = (sxCenter - chromaPx * nx).roundToInt().coerceIn(0, w - 1)
            val sxG = sxCenter.roundToInt().coerceIn(0, w - 1)
            val sxB = (sxCenter + chromaPx * nx).roundToInt().coerceIn(0, w - 1)

            val pR = src[sRow + sxR]
            val pG = src[sRow + sxG]
            val pB = src[sRow + sxB]

            var rf = ((pR ushr 16) and 0xFF) / 255f
            var gf = ((pG ushr 8) and 0xFF) / 255f
            var bf = (pB and 0xFF) / 255f
            val a8 = (pG ushr 24) and 0xFF

            val r2 = nx * nx + ny * ny
            if (glowEnv > 0.005f) {
                val luma = 0.2126f * rf + 0.7152f * gf + 0.0722f * bf
                val radial = max(0f, 1f - r2 * 0.55f)
                val boost = glowEnv * (0.35f * radial + 0.65f * luma * luma)
                rf += boost * tintR
                gf += boost * tintG
                bf += boost * tintB
            }
            if (vig > 0.005f) {
                val vFactor = (1f - vig * envelope * (r2 * 0.55f)).coerceIn(0.15f, 1f)
                rf *= vFactor
                gf *= vFactor
                bf *= vFactor
            }

            val r8 = (rf * 255f).roundToInt().coerceIn(0, 255)
            val g8 = (gf * 255f).roundToInt().coerceIn(0, 255)
            val b8 = (bf * 255f).roundToInt().coerceIn(0, 255)
            out[dRow + x] = (a8 shl 24) or (r8 shl 16) or (g8 shl 8) or b8
        }
    }
    return out
}

/**
 * General-purpose multi-layer motion graphics renderer evaluating property bindings, intro/outro motions, and `AnimCurves`.
 * プロパティバインディング・イントロ/アウトロモーション・`AnimCurves` を評価する汎用マルチレイヤー描画処理。
 */
internal fun OgrafAndLottieEngine.renderWorkshopLayersStyle(
    surface: SoftwareSurface,
    manifest: OgrafManifest,
    layers: List<WorkshopLayerElement>,
    vals: Map<String, String>,
    st: ActionEvalState
) {
    val w = surface.width.toFloat()
    val h = surface.height.toFloat()
    val aspect = w / h.coerceAtLeast(1f)
    val isVertical = aspect < 0.78f
    val isSquare = aspect in 0.78f..1.25f
    val refScale = (min(w, h) / 1080f).coerceAtLeast(0.12f)
    val playMs = manifest.actionDurations.firstOrNull { it.type == "playAction" }?.durationMs?.coerceAtLeast(100L) ?: 800L

    // Global custom property overrides (e.g., accentColor, titleColor, targetX, targetY)
    val globalAccentHex = vals["accentColor"] ?: vals["barColor"] ?: vals["pointerColor"] ?: vals["barPrimaryColor"]
    val targetXOverride = vals["targetX"]?.toFloatOrNull()
    val targetYOverride = vals["targetY"]?.toFloatOrNull()

    for (layer in layers) {
        val boundVal = if (layer.boundPropertyKey.isNotBlank()) vals[layer.boundPropertyKey] else null
        // Boolean visibility binding
        if (boundVal != null && (boundVal.equals("false", ignoreCase = true) || boundVal == "0")) {
            val propSpec = manifest.properties.firstOrNull { it.key == layer.boundPropertyKey }
            if (propSpec?.type == "boolean") continue
        }

        // Staggered intro progress with AnimCurveModifierSpec easing!
        val delayFrac = (layer.staggerDelayMs.toFloat() / playMs.toFloat()).coerceIn(0f, 0.75f)
        val localIntroRaw = if (st.introProgress <= delayFrac) {
            0f
        } else {
            ((st.introProgress - delayFrac) / (1f - delayFrac).coerceAtLeast(0.1f)).coerceIn(0f, 1f)
        }
        val introSpec = AnimCurveModifierSpec(
            curveType = if (layer.introEase == AnimEasePreset.NONE) AnimCurveType.LINEAR else AnimCurveType.EASING,
            easeIn = AnimEasePreset.NONE,
            easeOut = layer.introEase
        )
        val outroSpec = AnimCurveModifierSpec(
            curveType = if (layer.outroEase == AnimEasePreset.NONE) AnimCurveType.LINEAR else AnimCurveType.EASING,
            easeIn = AnimEasePreset.NONE,
            easeOut = layer.outroEase
        )
        val introEased = FusionFlowEngine.evaluateAnimCurveValue(introSpec, localIntroRaw)
        val outroEased = FusionFlowEngine.evaluateAnimCurveValue(outroSpec, st.outroVisibility)
        val alphaVis = (localIntroRaw.coerceIn(0f, 1f) * outroEased.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        if (alphaVis <= 0.005f) continue

        // Responsive coordinate adaptation for 9:16 vertical Shorts & 1:1 square
        val baseNormX = if (layer.layerType == "CalloutPointer" && targetXOverride != null) targetXOverride else layer.xNorm
        val baseNormY = if (layer.layerType == "CalloutPointer" && targetYOverride != null) targetYOverride else layer.yNorm
        val effWidthNorm = when {
            isVertical -> (layer.widthNorm * 1.38f).coerceAtMost(0.90f)
            isSquare -> (layer.widthNorm * 1.15f).coerceAtMost(0.88f)
            else -> layer.widthNorm
        }
        val effNormX = if (isVertical && abs(baseNormX - 0.5f) < 0.25f) 0.5f else baseNormX.coerceIn(0.06f, 0.94f)

        var dxPx = 0f
        var dyPx = 0f
        var scaleMul = 1f
        var wipeFrac = 1f

        val invIntro = 1f - introEased
        when (layer.introMotion) {
            "SlideUp" -> dyPx += invIntro * h * 0.085f
            "SlideLeft" -> dxPx -= invIntro * w * 0.10f
            "PopScale" -> scaleMul *= (0.25f + 0.75f * introEased).coerceAtLeast(0.05f)
            "WipeReveal" -> wipeFrac *= introEased.coerceIn(0f, 1f)
            "KineticStagger" -> {
                dyPx += invIntro * h * 0.055f
                scaleMul *= (0.72f + 0.28f * introEased).coerceAtLeast(0.1f)
            }
            "FadeBlur" -> scaleMul *= (0.94f + 0.06f * introEased)
        }

        val invOutro = 1f - outroEased
        if (st.outroVisibility < 0.999f) {
            when (layer.outroMotion) {
                "SlideDown" -> dyPx += invOutro * h * 0.085f
                "SlideRight" -> dxPx += invOutro * w * 0.10f
                "PopOut" -> scaleMul *= outroEased.coerceAtLeast(0.05f)
                "WipeHide" -> wipeFrac *= outroEased.coerceIn(0f, 1f)
                "FadeBlur" -> {}
            }
        }

        // Hold continuous motion + customAction pulse
        var extraGlow = st.customPulse * 0.35f
        scaleMul *= (1f + st.customPulse * 0.05f)
        when (layer.holdMotion) {
            "SubtleFloat" -> dyPx += sin(st.elapsedSeconds * 2.4f) * h * 0.008f
            "PulseGlow" -> extraGlow += 0.18f * (0.5f + 0.5f * sin(st.elapsedSeconds * 4.2f))
            "TickerScroll" -> dxPx -= ((st.elapsedSeconds * 40f) % (w * 0.25f))
        }

        val fillHex = when {
            boundVal != null && boundVal.trim().startsWith("#") -> boundVal.trim()
            layer.layerType == "AccentBar" && !globalAccentHex.isNullOrBlank() && globalAccentHex.startsWith("#") -> globalAccentHex
            else -> layer.fillColorHex
        }
        val bgHex = if (boundVal != null && boundVal.trim().startsWith("#") && layer.layerType == "PillBox" && layer.textValue.isEmpty()) {
            boundVal.trim()
        } else {
            layer.bgColorHex
        }

        val fillArgb = parseColorArgb(fillHex, 0xFFFFFFFF.toInt())
        val secArgb = parseColorArgb(layer.secondaryColorHex, 0xFFEE5340.toInt())
        val bgArgb = parseColorArgb(bgHex, 0xFF141820.toInt())
        val strokeArgb = parseColorArgb(layer.strokeColorHex, 0xFF000000.toInt())

        val cx = effNormX * w + dxPx
        val cy = baseNormY * h + dyPx
        val boxW = (effWidthNorm * w * scaleMul).coerceAtLeast(4f)
        val boxH = (layer.heightNorm * h * scaleMul).coerceAtLeast(4f)
        val left = cx - boxW * 0.5f
        val top = cy - boxH * 0.5f
        val cornerR = (layer.cornerRadius * refScale * scaleMul).coerceAtLeast(0f)

        val resolvedText = if (boundVal != null && !boundVal.trim().startsWith("#")) {
            boundVal
        } else {
            layer.textValue
        }

        when (layer.layerType) {
            "PillBox" -> {
                if (layer.shadowOpacity > 0.02f) {
                    surface.drawSoftShadowRoundedRect(
                        x = left,
                        y = top + 5f * refScale,
                        w = boxW,
                        h = boxH,
                        radius = cornerR,
                        spread = 10f * refScale,
                        colorArgb = withAlphaMul(0xFF000000.toInt(), layer.shadowOpacity * alphaVis * 0.65f)
                    )
                }
                if (layer.glowStrength + extraGlow > 0.02f) {
                    surface.drawSoftShadowRoundedRect(
                        x = left,
                        y = top,
                        w = boxW,
                        h = boxH,
                        radius = cornerR,
                        spread = 14f * refScale,
                        colorArgb = withAlphaMul(fillArgb, (layer.glowStrength + extraGlow).coerceAtMost(0.9f) * alphaVis * 0.45f)
                    )
                }
                val cardColor = if (layer.textValue.isEmpty()) fillArgb else bgArgb
                if (layer.useGradient) {
                    surface.fillGradientRoundedRect(
                        x = left,
                        y = top,
                        w = boxW,
                        h = boxH,
                        radius = cornerR,
                        colorStartArgb = withAlphaMul(cardColor, layer.bgOpacity * alphaVis),
                        colorEndArgb = withAlphaMul(secArgb, layer.bgOpacity * alphaVis),
                        horizontal = true,
                        clipRightX = left + boxW * wipeFrac
                    )
                } else {
                    surface.fillRoundedRect(
                        x = left,
                        y = top,
                        w = boxW * wipeFrac,
                        h = boxH,
                        radius = cornerR,
                        colorArgb = withAlphaMul(cardColor, layer.bgOpacity * alphaVis)
                    )
                }
                if (layer.strokeWidth > 0.1f) {
                    surface.strokeRoundedRect(
                        x = left,
                        y = top,
                        w = boxW * wipeFrac,
                        h = boxH,
                        radius = cornerR,
                        strokeWidth = (layer.strokeWidth * refScale).coerceAtLeast(1f),
                        colorArgb = withAlphaMul(strokeArgb, alphaVis)
                    )
                }
                if (resolvedText.isNotBlank() && wipeFrac > 0.2f) {
                    surface.drawText(
                        text = resolvedText,
                        x = cx,
                        y = cy,
                        pxSize = (layer.fontSizeSp * refScale * scaleMul).coerceAtLeast(8f),
                        colorArgb = withAlphaMul(fillArgb, alphaVis),
                        bold = layer.bold,
                        fontFamily = layer.fontFamily,
                        alignH = 1
                    )
                }
            }

            "AccentBar" -> {
                val barW = (boxW * wipeFrac).coerceAtLeast(2f)
                if (layer.glowStrength + extraGlow > 0.02f) {
                    surface.drawSoftShadowRoundedRect(
                        x = left,
                        y = top,
                        w = barW,
                        h = boxH,
                        radius = cornerR,
                        spread = 10f * refScale,
                        colorArgb = withAlphaMul(fillArgb, (layer.glowStrength + extraGlow).coerceAtMost(1f) * alphaVis * 0.5f)
                    )
                }
                if (layer.useGradient) {
                    surface.fillGradientRoundedRect(
                        x = left,
                        y = top,
                        w = boxW,
                        h = boxH,
                        radius = cornerR,
                        colorStartArgb = withAlphaMul(fillArgb, alphaVis),
                        colorEndArgb = withAlphaMul(secArgb, alphaVis),
                        horizontal = boxW >= boxH,
                        clipRightX = left + barW
                    )
                } else {
                    surface.fillRoundedRect(
                        x = left,
                        y = top,
                        w = barW,
                        h = boxH,
                        radius = cornerR,
                        colorArgb = withAlphaMul(fillArgb, alphaVis)
                    )
                }
            }

            "CalloutPointer" -> {
                val ringR = (min(w, h) * 0.024f * scaleMul).coerceAtLeast(5f)
                val hudColor = if (!globalAccentHex.isNullOrBlank() && globalAccentHex.startsWith("#")) {
                    parseColorArgb(globalAccentHex, fillArgb)
                } else fillArgb
                // Pulsing target concentric rings
                surface.strokeCircle(
                    cx = cx,
                    cy = cy,
                    radius = ringR * (1f + 0.18f * sin(st.elapsedSeconds * 5f)),
                    strokeWidth = (2.5f * refScale).coerceAtLeast(1.5f),
                    colorArgb = withAlphaMul(hudColor, alphaVis)
                )
                surface.fillCircle(
                    cx = cx,
                    cy = cy,
                    radius = (ringR * 0.32f).coerceAtLeast(2f),
                    colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), alphaVis)
                )
                // Angled knee & horizontal shelf
                val dirX = if (cx > w * 0.62f) -1f else 1f
                val kneeX = cx + dirX * boxW * 0.32f * wipeFrac
                val kneeY = cy - boxH * 0.65f * wipeFrac
                val shelfEndX = kneeX + dirX * boxW * 0.68f * wipeFrac
                val lineThick = (2.6f * refScale).coerceAtLeast(1.5f)
                surface.drawAaLine(cx, cy, kneeX, kneeY, lineThick, withAlphaMul(hudColor, alphaVis))
                surface.drawAaLine(kneeX, kneeY, shelfEndX, kneeY, lineThick, withAlphaMul(hudColor, alphaVis))

                if (wipeFrac > 0.35f && resolvedText.isNotBlank()) {
                    val badgeW = boxW * 0.72f
                    val badgeH = (layer.fontSizeSp * refScale * 1.65f).coerceAtLeast(14f)
                    val badgeLeft = if (dirX > 0f) kneeX else shelfEndX
                    val badgeTop = kneeY - badgeH - 4f * refScale
                    if (layer.bgOpacity > 0.02f) {
                        surface.fillRoundedRect(
                            x = badgeLeft,
                            y = badgeTop,
                            w = badgeW,
                            h = badgeH,
                            radius = cornerR,
                            colorArgb = withAlphaMul(bgArgb, layer.bgOpacity * alphaVis)
                        )
                    }
                    surface.drawText(
                        text = resolvedText,
                        x = badgeLeft + badgeW * 0.5f,
                        y = badgeTop + badgeH * 0.52f,
                        pxSize = (layer.fontSizeSp * refScale).coerceAtLeast(8f),
                        colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), alphaVis),
                        bold = layer.bold,
                        fontFamily = layer.fontFamily,
                        alignH = 1
                    )
                }
            }

            "ScoreBar", "ProgressGraph" -> {
                val maxVal = layer.numericMax.coerceAtLeast(1f)
                val curVal = (boundVal?.toFloatOrNull() ?: layer.numericValue).coerceIn(0f, maxVal)
                val fillRatio = ((curVal / maxVal) * wipeFrac).coerceIn(0f, 1f)
                val labelText = layer.name.ifBlank { layer.textValue }

                // Track background
                val trackBgOpacity = layer.bgOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                if (trackBgOpacity > 0.005f) {
                    surface.fillRoundedRect(
                        x = left,
                        y = top + boxH * 0.38f,
                        w = boxW,
                        h = boxH * 0.62f,
                        radius = cornerR,
                        colorArgb = withAlphaMul(bgArgb, trackBgOpacity * alphaVis)
                    )
                }
                // Animated value bar
                val barFillColor = if (!globalAccentHex.isNullOrBlank() && globalAccentHex.startsWith("#") && layer.id.endsWith("1")) {
                    parseColorArgb(globalAccentHex, fillArgb)
                } else fillArgb
                if (fillRatio > 0.005f) {
                    if (layer.useGradient) {
                        surface.fillGradientRoundedRect(
                            x = left,
                            y = top + boxH * 0.38f,
                            w = boxW,
                            h = boxH * 0.62f,
                            radius = cornerR,
                            colorStartArgb = withAlphaMul(barFillColor, alphaVis),
                            colorEndArgb = withAlphaMul(secArgb, alphaVis),
                            horizontal = true,
                            clipRightX = left + boxW * fillRatio
                        )
                    } else {
                        surface.fillRoundedRect(
                            x = left,
                            y = top + boxH * 0.38f,
                            w = boxW * fillRatio,
                            h = boxH * 0.62f,
                            radius = cornerR,
                            colorArgb = withAlphaMul(barFillColor, alphaVis)
                        )
                    }
                }
                val fontPx = (layer.fontSizeSp * refScale * 0.85f).coerceAtLeast(7f)
                surface.drawText(
                    text = labelText,
                    x = left + 4f * refScale,
                    y = top + boxH * 0.16f,
                    pxSize = fontPx,
                    colorArgb = withAlphaMul(0xFFE6ECF8.toInt(), alphaVis),
                    bold = true,
                    fontFamily = layer.fontFamily,
                    alignH = 0
                )
                val pctReadout = "${(curVal * wipeFrac).roundToInt()}%"
                surface.drawText(
                    text = pctReadout,
                    x = left + boxW - 4f * refScale,
                    y = top + boxH * 0.16f,
                    pxSize = fontPx,
                    colorArgb = withAlphaMul(0xFFFFFFFF.toInt(), alphaVis),
                    bold = true,
                    fontFamily = "Monospace",
                    alignH = 2
                )
            }

            else -> { // "Text" layer
                val pxSize = (layer.fontSizeSp * refScale * scaleMul * (if (isVertical) 0.82f else 1f)).coerceAtLeast(8f)
                if (layer.bgOpacity > 0.02f) {
                    if (layer.shadowOpacity > 0.02f) {
                        surface.drawSoftShadowRoundedRect(
                            x = left,
                            y = top + 4f * refScale,
                            w = boxW * wipeFrac,
                            h = boxH,
                            radius = cornerR,
                            spread = 8f * refScale,
                            colorArgb = withAlphaMul(0xFF000000.toInt(), layer.shadowOpacity * alphaVis * 0.6f)
                        )
                    }
                    surface.fillRoundedRect(
                        x = left,
                        y = top,
                        w = boxW * wipeFrac,
                        h = boxH,
                        radius = cornerR,
                        colorArgb = withAlphaMul(bgArgb, layer.bgOpacity * alphaVis)
                    )
                }
                val textColor = if (vals["titleColor"]?.startsWith("#") == true && layer.id.contains("title")) {
                    parseColorArgb(vals["titleColor"], fillArgb)
                } else fillArgb

                if (resolvedText.isNotBlank()) {
                    surface.drawText(
                        text = resolvedText,
                        x = cx,
                        y = cy,
                        pxSize = pxSize,
                        colorArgb = withAlphaMul(textColor, alphaVis),
                        bold = layer.bold,
                        fontFamily = layer.fontFamily,
                        alignH = 1,
                        strokeWidthPx = layer.strokeWidth * refScale,
                        strokeColorArgb = withAlphaMul(strokeArgb, alphaVis),
                        shadowAlpha = layer.shadowOpacity * alphaVis
                    )
                }
            }
        }
    }
}

