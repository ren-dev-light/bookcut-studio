package io.github.bookcut.studio.engine.fusion

import io.github.bookcut.studio.core.model.AnimCurveModifierSpec
import io.github.bookcut.studio.core.model.AnimCurveSource
import io.github.bookcut.studio.core.model.AnimCurveType
import io.github.bookcut.studio.core.model.AnimEasePreset
import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.FusionPortRole
import io.github.bookcut.studio.core.model.KeyframePoint
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine.FusionImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * VFX Animation Splines, `Anim Curves` Easing, Simple Expressions (`=`), SAD Tracker & 59-Node Dispatcher (`engine/fusion`).
 *
 * Implements:
 * 1. `Anim Curves` modifier ([evaluateAnimCurveValueImpl]) supporting 11 analytic easing curves
 *    (`Sine`, `Quad`, `Cubic`, `Quart`, `Quint`, `Expo`, `Circ`, `Back`, `Elastic`, `Bounce`), custom splines,
 *    mirroring, time scale/offset, and `Duration` / `Transition` / `Custom` input sources.
 * 2. Keyframe spline evaluation ([evaluateKeyframeListImpl]) solving monotonic 2D cubic Bezier `x(u) = frame`
 *    via safeguarded Newton-Raphson + bisection, plus `Linear`, `Step`, `EaseIn`, `EaseOut`, and `Loop`.
 * 3. Safe recursive-descent `SimpleExprParser` ([evaluateSimpleExpressionImpl]) for `=` expressions
 *    (`time`, trig/math functions, `Shake`, `Perturb`, and live node parameter bindings).
 * 4. Coarse-to-fine SAD block-matching tracker with 1D parabolic sub-pixel refinement ([trackPatchSadImpl]).
 * 5. Exhaustive 59-node DAG evaluation dispatcher ([evalNode]) with cycle guard, memoization, and mask wiring.
 *
 * BookCut Studio VFX アニメーションスプライン・イージング・数式パーサー・SADトラッカー・59ノード評価ディスパッチャ (`engine/fusion`)。
 * 1. 全11種の解析的イージング関数・ミラー・スケールを備えた `Anim Curves` モディファイア ([evaluateAnimCurveValueImpl])。
 * 2. ニュートン・ラフソン法＋二分法で単調2D三次ベジェ `x(u) = frame` を解くキーフレーム補間 ([evaluateKeyframeListImpl])。
 * 3. `time`・数学関数・`Shake`・`Perturb`・ノード属性参照を安全に評価する再帰下降式パーサー (`SimpleExprParser`)。
 * 4. 放物線フィッティングによるサブピクセル精度を備えたブロックマッチングSADトラッカー ([trackPatchSadImpl])。
 * 5. タイムリマップ対応メモ化およびエフェクト/ガベージ/プリマスク解決を行う全59ノード種別ディスパッチャ ([evalNode])。
 */

// =========================================================================
// ANIM CURVES MODIFIER, KEYFRAME SPLINE & SIMPLE EXPRESSION (`=`) ENGINE
// Anim Curves モディファイア・2Dベジェキーフレーム補間・簡易式 (`=`) パーサー・SADトラッカー
// =========================================================================

/**
 * Evaluates the `Anim Curves` modifier (`Modify With -> Anim Curves`)
 * at normalized progress [normalizedProgress] in `[0..1]`, supporting all 11 easing
 * presets (`NONE`, `SINE`, `QUAD`, `CUBIC`, `QUART`, `QUINT`, `EXPO`, `CIRC`, `BACK`, `ELASTIC`,
 * `BOUNCE`) for `easeIn` / `easeOut`, `LINEAR`, and `CUSTOM` spline points, plus `timeOffset`,
 * `timeScale`, `mirror` (`0->1->0`), `invert` (`1->0`), `scale`, `offset`, `clipLow`, `clipHigh`.
 *
 * 正規化進行度 `normalizedProgress` に対して全11種イージング・カスタムスプライン・ミラー・反転・スケールを評価します。
 */
internal fun FusionFlowEngine.evaluateAnimCurveValueImpl(
    spec: AnimCurveModifierSpec,
    normalizedProgress: Float
): Float {
    val rawP = if (normalizedProgress.isFinite()) normalizedProgress else 0f
    val ts = if (spec.timeScale.isFinite()) spec.timeScale else 1f
    val to = if (spec.timeOffset.isFinite()) spec.timeOffset else 0f

    var t = ((rawP - to) * ts).coerceIn(0f, 1f)
    if (spec.mirror) {
        t = if (t <= 0.5f) t * 2f else (1f - t) * 2f
    }

    var rawY = when (spec.curveType) {
        AnimCurveType.LINEAR -> t
        AnimCurveType.CUSTOM -> {
            val sortedPts = if (spec.customPoints.size >= 2) {
                spec.customPoints.sortedBy { it.x }
            } else {
                listOf(CurveControlPoint(0f, 0f), CurveControlPoint(1f, 1f))
            }
            evalPiecewiseCurve(sortedPts, t)
        }
        AnimCurveType.EASING -> {
            val ei = spec.easeIn
            val eo = spec.easeOut
            when {
                ei == AnimEasePreset.NONE && eo == AnimEasePreset.NONE -> t
                ei != AnimEasePreset.NONE && eo == AnimEasePreset.NONE -> evalAnimEaseIn(ei, t)
                ei == AnimEasePreset.NONE && eo != AnimEasePreset.NONE -> evalAnimEaseOut(eo, t)
                else -> {
                    if (t < 0.5f) {
                        0.5f * evalAnimEaseIn(ei, t * 2f)
                    } else {
                        0.5f + 0.5f * evalAnimEaseOut(eo, (t - 0.5f) * 2f)
                    }
                }
            }
        }
    }

    if (spec.invert) {
        rawY = 1f - rawY
    }
    if (spec.clipLow) {
        rawY = max(0f, rawY)
    }
    if (spec.clipHigh) {
        rawY = min(1f, rawY)
    }

    val sc = if (spec.scale.isFinite()) spec.scale else 1f
    val off = if (spec.offset.isFinite()) spec.offset else 0f
    val result = off + rawY * sc
    return if (result.isFinite()) result else off
}

internal fun FusionFlowEngine.evalEaseOutBounce(u: Float): Float {
    val x = u.coerceIn(0f, 1f)
    val n1 = 7.5625f
    val d1 = 2.75f
    return when {
        x < 1f / d1 -> n1 * x * x
        x < 2f / d1 -> {
            val xm = x - 1.5f / d1
            n1 * xm * xm + 0.75f
        }
        x < 2.5f / d1 -> {
            val xm = x - 2.25f / d1
            n1 * xm * xm + 0.9375f
        }
        else -> {
            val xm = x - 2.625f / d1
            n1 * xm * xm + 0.984375f
        }
    }
}

internal fun FusionFlowEngine.evalAnimEaseIn(preset: AnimEasePreset, uRaw: Float): Float {
    val u = uRaw.coerceIn(0f, 1f)
    return when (preset) {
        AnimEasePreset.NONE -> u
        AnimEasePreset.SINE -> 1f - cos((u * PI.toFloat()) * 0.5f)
        AnimEasePreset.QUAD -> u * u
        AnimEasePreset.CUBIC -> u * u * u
        AnimEasePreset.QUART -> u * u * u * u
        AnimEasePreset.QUINT -> u * u * u * u * u
        AnimEasePreset.EXPO -> if (u <= 0f) 0f else 2f.pow(10f * u - 10f)
        AnimEasePreset.CIRC -> 1f - sqrt((1f - u * u).coerceAtLeast(0f))
        AnimEasePreset.BACK -> {
            val c1 = 1.70158f
            val c3 = c1 + 1f
            c3 * u * u * u - c1 * u * u
        }
        AnimEasePreset.ELASTIC -> {
            when {
                u <= 0f -> 0f
                u >= 1f -> 1f
                else -> {
                    val c4 = (2f * PI.toFloat()) / 3f
                    -(2f.pow(10f * u - 10f)) * sin((u * 10f - 10.75f) * c4)
                }
            }
        }
        AnimEasePreset.BOUNCE -> 1f - evalEaseOutBounce(1f - u)
    }
}

internal fun FusionFlowEngine.evalAnimEaseOut(preset: AnimEasePreset, uRaw: Float): Float {
    val u = uRaw.coerceIn(0f, 1f)
    return when (preset) {
        AnimEasePreset.NONE -> u
        AnimEasePreset.BOUNCE -> evalEaseOutBounce(u)
        else -> 1f - evalAnimEaseIn(preset, 1f - u)
    }
}

/**
 * Evaluates keyframe spline (`Linear`, `Smooth` cubic Bezier, `Step`, `EaseIn`, `EaseOut`, `Loop`),
 * `Anim Curves` modifier (`node.animCurves[paramName]`), AND optional Simple Expression
 * (`node.expressions[paramName]`) at [frameIndex].
 */
internal fun FusionFlowEngine.evaluateAnimatedParamImpl(
    node: FusionNode,
    paramName: String,
    baseValue: Float,
    frameIndex: Long,
    totalDurationFrames: Long = 120L,
    transitionProgress: Float? = null
): Float {
    var current = baseValue
    val kfs = node.keyframes[paramName]
    if (!kfs.isNullOrEmpty()) {
        current = evaluateKeyframeList(
            keyframes = kfs,
            frameIndex = frameIndex,
            loop = (node.extraParams["splineLoop"] ?: 0f) > 0.5f
        )
    }
    val animSpec = node.animCurves[paramName]
    if (animSpec != null) {
        val durDenom = (totalDurationFrames - 1L).coerceAtLeast(1L).toFloat()
        val durProg = (frameIndex.toFloat() / durDenom).coerceIn(0f, 1f)
        val normProg = when (animSpec.source) {
            AnimCurveSource.DURATION -> durProg
            AnimCurveSource.TRANSITION -> (transitionProgress ?: durProg).coerceIn(0f, 1f)
            AnimCurveSource.CUSTOM -> {
                val customKey = "animCurveInput_$paramName"
                val customBase = node.extraParams[customKey] ?: node.extraParams["animCurveInput"]
                if (customBase != null || node.keyframes.containsKey(customKey)) {
                    val rawCustom = node.keyframes[customKey]?.takeIf { it.isNotEmpty() }
                        ?.let { evaluateKeyframeList(it, frameIndex) }
                        ?: (customBase ?: durProg)
                    rawCustom.coerceIn(0f, 1f)
                } else {
                    durProg
                }
            }
        }
        current = evaluateAnimCurveValue(animSpec, normProg)
    }
    val expr = node.expressions[paramName]
    if (!expr.isNullOrBlank()) {
        val evaluated = evaluateSimpleExpression(expr, frameIndex, current, node)
        if (evaluated != null && evaluated.isFinite()) {
            current = evaluated
        }
    }
    return if (current.isFinite()) current else baseValue
}

internal fun FusionFlowEngine.evaluateKeyframeListImpl(
    keyframes: List<KeyframePoint>,
    frameIndex: Long,
    loop: Boolean = false
): Float {
    if (keyframes.isEmpty()) return 0f
    val sorted = if (keyframes.size <= 1) keyframes else keyframes.sortedBy { it.frameOffset }
    if (sorted.size == 1) return sorted[0].value

    val first = sorted.first()
    val last = sorted.last()
    val span = (last.frameOffset - first.frameOffset).coerceAtLeast(1L)
    val effFrame = if (loop && last.frameOffset > first.frameOffset) {
        val rel = ((frameIndex - first.frameOffset) % span + span) % span
        first.frameOffset + rel
    } else {
        frameIndex
    }

    if (effFrame <= first.frameOffset) return first.value
    if (effFrame >= last.frameOffset) return last.value

    var segIdx = 0
    for (i in 0 until sorted.size - 1) {
        if (effFrame >= sorted[i].frameOffset && effFrame <= sorted[i + 1].frameOffset) {
            segIdx = i
            break
        }
    }
    val k0 = sorted[segIdx]
    val k1 = sorted[segIdx + 1]
    val dt = (k1.frameOffset - k0.frameOffset).toFloat()
    if (dt <= EPS) return k1.value
    val t = ((effFrame - k0.frameOffset).toFloat() / dt).coerceIn(0f, 1f)

    return when (k0.interpolation.trim().lowercase()) {
        "step", "stepout", "hold" -> k0.value
        "stepin" -> if (t >= 1f - EPS) k1.value else k0.value
        "linear" -> k0.value + (k1.value - k0.value) * t
        "easein" -> k0.value + (k1.value - k0.value) * (t * t)
        "easeout" -> {
            val inv = 1f - t
            k0.value + (k1.value - k0.value) * (1f - inv * inv)
        }
        else -> {
            // Smooth 2D Cubic Bezier solving x(u) = effFrame with monotonic handleOutX / handleInX
            val x0 = k0.frameOffset.toFloat()
            val x3 = k1.frameOffset.toFloat()
            val rawOutDx = if (k0.handleOutX.isFinite()) k0.handleOutX else (dt / 3f)
            val rawInDx = if (k1.handleInX.isFinite()) k1.handleInX else (-dt / 3f)
            val x1 = (x0 + rawOutDx.coerceAtLeast(0f)).coerceIn(x0, x3)
            val x2 = (x3 + rawInDx.coerceAtMost(0f)).coerceIn(x0, x3)
            val targetX = effFrame.toFloat()
            var lo = 0f
            var hi = 1f
            var uParam = t
            for (iter in 0 until 6) {
                val inv = 1f - uParam
                val inv2 = inv * inv
                val u2 = uParam * uParam
                val bx = inv2 * inv * x0 + 3f * inv2 * uParam * x1 + 3f * inv * u2 * x2 + u2 * uParam * x3
                val err = bx - targetX
                if (abs(err) <= 1e-4f) break
                if (err < 0f) lo = uParam else hi = uParam
                val dbx = 3f * inv2 * (x1 - x0) + 6f * inv * uParam * (x2 - x1) + 3f * u2 * (x3 - x2)
                uParam = if (dbx > 1e-5f) {
                    val cand = uParam - err / dbx
                    if (cand > lo && cand < hi) cand else 0.5f * (lo + hi)
                } else {
                    0.5f * (lo + hi)
                }
            }
            val p0 = k0.value
            val p3 = k1.value
            val p1 = p0 + k0.handleOutY
            val p2 = p3 + k1.handleInY
            val invU = 1f - uParam
            val invU2 = invU * invU
            val u2 = uParam * uParam
            invU2 * invU * p0 + 3f * invU2 * uParam * p1 + 3f * invU * u2 * p2 + u2 * uParam * p3
        }
    }
}

/**
 * Safe recursive-descent evaluator for Fusion Simple Expressions (`time`, `sin`, `cos`, `abs`,
 * `min`, `max`, `Shake(min, max)`, `Perturb(speed)`, and node parameter identifiers).
 */
internal fun FusionFlowEngine.evaluateSimpleExpressionImpl(
    rawExpression: String,
    frameIndex: Long,
    currentValue: Float = 0f,
    node: FusionNode? = null
): Float? {
    val expr = rawExpression.trim().removePrefix("=").trim()
    if (expr.isEmpty()) return null
    val parser = SimpleExprParser(expr, frameIndex, currentValue, node)
    return try {
        val res = parser.parseExpression()
        if (res.isFinite()) res else null
    } catch (_: Throwable) {
        null
    }
}

internal class SimpleExprParser(
    private val src: String,
    private val frameIndex: Long,
    private val currentValue: Float,
    private val node: FusionNode?
) {
    private var pos = 0

    private fun skipWs() {
        while (pos < src.length && src[pos].isWhitespace()) pos++
    }

    fun parseExpression(): Float {
        var v = parseTerm()
        while (true) {
            skipWs()
            if (pos >= src.length) break
            when (src[pos]) {
                '+' -> { pos++; v += parseTerm() }
                '-' -> { pos++; v -= parseTerm() }
                else -> break
            }
        }
        return v
    }

    private fun parseTerm(): Float {
        var v = parseFactor()
        while (true) {
            skipWs()
            if (pos >= src.length) break
            when (src[pos]) {
                '*' -> { pos++; v *= parseFactor() }
                '/' -> {
                    pos++
                    val d = parseFactor()
                    v = if (abs(d) > 1e-7f) v / d else 0f
                }
                '%' -> {
                    pos++
                    val d = parseFactor()
                    v = if (abs(d) > 1e-7f) v % d else 0f
                }
                else -> break
            }
        }
        return v
    }

    private fun parseFactor(): Float {
        skipWs()
        if (pos >= src.length) return 0f
        val ch = src[pos]
        if (ch == '+') { pos++; return parseFactor() }
        if (ch == '-') { pos++; return -parseFactor() }
        if (ch == '(') {
            pos++
            val v = parseExpression()
            skipWs()
            if (pos < src.length && src[pos] == ')') pos++
            return v
        }
        if (ch.isDigit() || ch == '.') {
            val start = pos
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.' || src[pos] == 'e' || src[pos] == 'E')) {
                if ((src[pos] == 'e' || src[pos] == 'E') && pos + 1 < src.length && (src[pos + 1] == '+' || src[pos + 1] == '-')) {
                    pos += 2
                } else {
                    pos++
                }
            }
            return src.substring(start, pos).toFloatOrNull() ?: 0f
        }
        if (ch.isLetter() || ch == '_') {
            val start = pos
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_' || src[pos] == '.')) {
                pos++
            }
            val ident = src.substring(start, pos)
            skipWs()
            if (pos < src.length && src[pos] == '(') {
                pos++
                val args = ArrayList<Float>(4)
                skipWs()
                if (pos < src.length && src[pos] != ')') {
                    args.add(parseExpression())
                    while (true) {
                        skipWs()
                        if (pos < src.length && src[pos] == ',') {
                            pos++
                            args.add(parseExpression())
                        } else break
                    }
                }
                skipWs()
                if (pos < src.length && src[pos] == ')') pos++
                return evalFunction(ident, args)
            }
            return resolveVariable(ident)
        }
        pos++
        return 0f
    }

    private fun evalFunction(name: String, args: List<Float>): Float {
        val a0 = args.getOrElse(0) { 0f }
        val a1 = args.getOrElse(1) { 1f }
        val a2 = args.getOrElse(2) { 1f }
        return when (name.lowercase()) {
            "sin" -> sin(a0)
            "sind" -> sin(a0 * PI.toFloat() / 180f)
            "cos" -> cos(a0)
            "cosd" -> cos(a0 * PI.toFloat() / 180f)
            "tan" -> tan(a0)
            "abs" -> abs(a0)
            "sqrt" -> sqrt(max(0f, a0))
            "exp" -> exp(a0.coerceIn(-40f, 40f))
            "floor" -> floor(a0)
            "ceil" -> ceil(a0)
            "round" -> a0.roundToInt().toFloat()
            "min" -> min(a0, a1)
            "max" -> max(a0, a1)
            "pow" -> a0.pow(a1)
            "clamp" -> a0.coerceIn(min(a1, a2), max(a1, a2))
            "lerp", "mix" -> a0 + (a1 - a0) * a2
            "shake" -> {
                val lo = if (args.isEmpty()) -0.05f else a0
                val hi = if (args.size < 2) 0.05f else a1
                val spd = if (args.size >= 3) a2.coerceAtLeast(0.01f) else 1f
                val n = FusionFlowEngine.valueNoise3D(frameIndex.toFloat() * 0.37f * spd, 11.3f, 5.7f)
                lo + (hi - lo) * n
            }
            "perturb" -> {
                val spd = if (args.isEmpty()) 1f else a0.coerceAtLeast(0.01f)
                val strength = if (args.size >= 2) a1 else 1f
                val n = FusionFlowEngine.valueNoise3D(frameIndex.toFloat() * 0.09f * spd, 23.1f, 7.9f) * 2f - 1f
                if (args.size >= 2) n * strength else (0.5f + 0.5f * n)
            }
            else -> 0f
        }
    }

    private fun resolveVariable(ident: String): Float {
        val key = ident.substringAfterLast('.')
        return when (key.lowercase()) {
            "time", "frame", "t" -> frameIndex.toFloat()
            "pi" -> PI.toFloat()
            "value", "self" -> currentValue
            "centerx" -> node?.centerX ?: 0.5f
            "centery" -> node?.centerY ?: 0.5f
            "size" -> node?.size ?: 1f
            "sizey" -> node?.sizeY ?: 1f
            "angle" -> node?.angle ?: 0f
            "blend" -> node?.blend ?: 1f
            "blursize" -> node?.blurSize ?: 5f
            "glowstrength" -> node?.glowStrength ?: 0.6f
            "cclift" -> node?.ccLift ?: 0f
            "ccgamma" -> node?.ccGamma ?: 1f
            "cccontrast" -> node?.ccContrast ?: 1f
            "ccbrightness" -> node?.ccBrightness ?: 0f
            "ccsaturation" -> node?.ccSaturation ?: 1f
            "cchueshift" -> node?.ccHueShift ?: 0f
            "colorr", "red" -> node?.colorR ?: 1f
            "colorg", "green" -> node?.colorG ?: 1f
            "colorb", "blue" -> node?.colorB ?: 1f
            "colora", "alpha" -> node?.colorA ?: 1f
            "textsize" -> node?.textSize ?: 0.08f
            "writeonstart", "textwriteonstart" -> node?.textWriteOnStart ?: 0f
            "writeonend", "textwriteonend" -> node?.textWriteOnEnd ?: 1f
            "maskwidth", "width" -> node?.maskWidth ?: 0.5f
            "maskheight", "height" -> node?.maskHeight ?: 0.5f
            "masksoftedge", "softedge" -> node?.maskSoftEdge ?: 0.02f
            "speedfactor" -> node?.speedFactor ?: 1f
            else -> node?.extraParams?.get(key) ?: FusionFlowEngine.defaultExtraParamValue(key)
        }
    }
}

/**
 * Returns the default uninitialized value for an `extraParams` key (`1f` for unity Gain/Gamma/Contrast/Saturation/Zoom keys, `0f` otherwise).
 */
internal fun FusionFlowEngine.defaultExtraParamValueImpl(key: String): Float {
    return when (key) {
        "textLineSpacing" -> 1.2f
        "wbTemp" -> 6500f
        "dveZ", "zoom", "cleanWhite", "clipHigh" -> 1f
        else -> {
            val lower = key.lowercase()
            if (lower.contains("gain") ||
                lower.contains("gamma") ||
                lower.contains("contrast") ||
                lower.contains("saturation") ||
                lower.contains("satshadows") ||
                lower.contains("satmidtones") ||
                lower.contains("sathighlights")
            ) {
                1f
            } else {
                0f
            }
        }
    }
}

/**
 * Step-hold evaluation for animated `Text+` `StyledText` keyframes at [frameIndex].
 */
internal fun FusionFlowEngine.evaluateStyledTextAtImpl(node: FusionNode, frameIndex: Long): String {
    if (node.styledTextKeyframes.isEmpty()) return node.styledText
    return node.styledTextKeyframes.entries
        .filter { it.key <= frameIndex }
        .maxByOrNull { it.key }?.value
        ?: node.styledTextKeyframes.entries.minByOrNull { it.key }?.value
        ?: node.styledText
}

/**
 * Toggles a keyframe for [paramName] at [localFrame], ensuring `extraParams` keys (`ccGain`, `bcGain`, etc.)
 * also write their current/default value into `node.extraParams`.
 */
internal fun FusionFlowEngine.toggleKeyframeAtCurrentFrameImpl(
    node: FusionNode,
    paramName: String,
    localFrame: Long,
    fallbackDefault: Float? = null
): FusionNode {
    val baseVal = if (paramName in BUILTIN_ANIMATED_FIELDS) {
        fallbackDefault ?: 0f
    } else {
        node.extraParams[paramName] ?: fallbackDefault ?: defaultExtraParamValue(paramName)
    }
    val effectiveVal = evaluateAnimatedParam(node, paramName, baseVal, localFrame)
    val m = node.keyframes.toMutableMap()
    val list = m[paramName].orEmpty()
    val isAtKf = list.any { it.frameOffset == localFrame }
    if (isAtKf) {
        val filtered = list.filterNot { it.frameOffset == localFrame }
        if (filtered.isEmpty()) m.remove(paramName) else m[paramName] = filtered
    } else {
        m[paramName] = (list + KeyframePoint(localFrame, effectiveVal, "Smooth")).sortedBy { it.frameOffset }
    }
    val nextExtra = if (paramName !in BUILTIN_ANIMATED_FIELDS && paramName !in node.extraParams) {
        node.extraParams + (paramName to effectiveVal)
    } else {
        node.extraParams
    }
    return node.copy(keyframes = m, extraParams = nextExtra)
}

/**
 * Resolves version snapshot overrides + animated keyframes, Anim Curves modifiers & expressions at [frameIndex].
 */
internal fun FusionFlowEngine.resolveAnimatedNodeImpl(
    node: FusionNode,
    frameIndex: Long,
    totalDurationFrames: Long = 120L,
    transitionProgress: Float? = null
): FusionNode {
    val snap = node.versionSnapshots[node.activeVersion]
    if (node.keyframes.isEmpty() &&
        node.expressions.isEmpty() &&
        node.animCurves.isEmpty() &&
        node.styledTextKeyframes.isEmpty() &&
        snap.isNullOrEmpty()
    ) {
        return node
    }
    fun base(name: String, fallback: Float): Float = snap?.get(name) ?: fallback
    fun eval(name: String, fallback: Float): Float = evaluateAnimatedParam(
        node = node,
        paramName = name,
        baseValue = base(name, fallback),
        frameIndex = frameIndex,
        totalDurationFrames = totalDurationFrames,
        transitionProgress = transitionProgress
    )

    val map = HashMap<String, Float>(node.extraParams)
    snap?.forEach { (k, v) -> if (k.startsWith("extra.")) map[k.removePrefix("extra.")] = v }
    val allExtraKeys = (map.keys + node.keyframes.keys + node.expressions.keys + node.animCurves.keys)
        .filterNot { it in BUILTIN_ANIMATED_FIELDS }
    val updatedExtra = if (allExtraKeys.isEmpty() && snap.isNullOrEmpty()) {
        node.extraParams
    } else {
        for (k in allExtraKeys) {
            if (node.keyframes.containsKey(k) || node.expressions.containsKey(k) || node.animCurves.containsKey(k)) {
                val baseExtra = map[k] ?: defaultExtraParamValue(k)
                map[k] = evaluateAnimatedParam(
                    node = node,
                    paramName = k,
                    baseValue = baseExtra,
                    frameIndex = frameIndex,
                    totalDurationFrames = totalDurationFrames,
                    transitionProgress = transitionProgress
                )
            }
        }
        map
    }

    val resolvedStyledText = evaluateStyledTextAt(node, frameIndex)

    return node.copy(
        styledText = resolvedStyledText,
        blend = eval("blend", node.blend),
        mergeSubtractiveAdditive = eval("mergeSubtractiveAdditive", node.mergeSubtractiveAdditive),
        mergeAlphaGain = eval("mergeAlphaGain", node.mergeAlphaGain),
        mergeBurnIn = eval("mergeBurnIn", node.mergeBurnIn),
        centerX = eval("centerX", node.centerX),
        centerY = eval("centerY", node.centerY),
        size = eval("size", node.size),
        sizeY = eval("sizeY", node.sizeY),
        pivotX = eval("pivotX", node.pivotX),
        pivotY = eval("pivotY", node.pivotY),
        angle = eval("angle", node.angle),
        cornerTopLeftX = eval("cornerTopLeftX", node.cornerTopLeftX),
        cornerTopLeftY = eval("cornerTopLeftY", node.cornerTopLeftY),
        cornerTopRightX = eval("cornerTopRightX", node.cornerTopRightX),
        cornerTopRightY = eval("cornerTopRightY", node.cornerTopRightY),
        cornerBottomLeftX = eval("cornerBottomLeftX", node.cornerBottomLeftX),
        cornerBottomLeftY = eval("cornerBottomLeftY", node.cornerBottomLeftY),
        cornerBottomRightX = eval("cornerBottomRightX", node.cornerBottomRightX),
        cornerBottomRightY = eval("cornerBottomRightY", node.cornerBottomRightY),
        ccLift = eval("ccLift", node.ccLift),
        ccGamma = eval("ccGamma", node.ccGamma),
        ccContrast = eval("ccContrast", node.ccContrast),
        ccBrightness = eval("ccBrightness", node.ccBrightness),
        ccSaturation = eval("ccSaturation", node.ccSaturation),
        ccHueShift = eval("ccHueShift", node.ccHueShift),
        textSize = eval("textSize", node.textSize),
        textTracking = eval("textTracking", node.textTracking),
        textWriteOnStart = eval("textWriteOnStart", node.textWriteOnStart),
        textWriteOnEnd = eval("textWriteOnEnd", node.textWriteOnEnd),
        textOutlineWidth = eval("textOutlineWidth", node.textOutlineWidth),
        textBackgroundOpacity = eval("textBackgroundOpacity", node.textBackgroundOpacity),
        textBackgroundCornerRadius = eval("textBackgroundCornerRadius", node.textBackgroundCornerRadius),
        textBackgroundPaddingX = eval("textBackgroundPaddingX", node.textBackgroundPaddingX),
        textBackgroundPaddingY = eval("textBackgroundPaddingY", node.textBackgroundPaddingY),
        textOuterOutlineWidth = eval("textOuterOutlineWidth", node.textOuterOutlineWidth),
        colorR = eval("colorR", node.colorR),
        colorG = eval("colorG", node.colorG),
        colorB = eval("colorB", node.colorB),
        colorA = eval("colorA", node.colorA),
        blurSize = eval("blurSize", node.blurSize),
        glowStrength = eval("glowStrength", node.glowStrength),
        noiseDetail = eval("noiseDetail", node.noiseDetail),
        noiseContrast = eval("noiseContrast", node.noiseContrast),
        noiseSeetheRate = eval("noiseSeetheRate", node.noiseSeetheRate),
        keyColorR = eval("keyColorR", node.keyColorR),
        keyColorG = eval("keyColorG", node.keyColorG),
        keyColorB = eval("keyColorB", node.keyColorB),
        keyTolerance = eval("keyTolerance", node.keyTolerance),
        keySoftness = eval("keySoftness", node.keySoftness),
        keySpillSuppression = eval("keySpillSuppression", node.keySpillSuppression),
        maskWidth = eval("maskWidth", node.maskWidth),
        maskHeight = eval("maskHeight", node.maskHeight),
        maskCornerRadius = eval("maskCornerRadius", node.maskCornerRadius),
        maskBorderWidth = eval("maskBorderWidth", node.maskBorderWidth),
        maskSoftEdge = eval("maskSoftEdge", node.maskSoftEdge),
        speedFactor = eval("speedFactor", node.speedFactor),
        extraParams = updatedExtra
    )
}

/**
 * Real Sum-of-Absolute-Differences (SAD) block-matching tracker with sub-pixel parabolic refinement.
 * Coordinates are in Fusion normalized `[0..1]` space (`(0,0)` = bottom-left, `(1,1)` = top-right).
 *
 * 粗密探索と1次元放物線補間によるサブピクセル精度を備えたブロックマッチングSADポイントトラッカー。
 */
internal fun FusionFlowEngine.trackPatchSadImpl(
    prevPixels: IntArray,
    currPixels: IntArray,
    width: Int,
    height: Int,
    centerX: Float,
    centerY: Float,
    patternHalfSizeNorm: Float = 0.045f,
    searchHalfSizeNorm: Float = 0.11f
): Pair<Float, Float> {
    if (width < 8 || height < 8 || prevPixels.size < width * height || currPixels.size < width * height) {
        return centerX to centerY
    }
    val cx = (centerX * width).roundToInt().coerceIn(2, width - 3)
    val cy = ((1f - centerY) * height).roundToInt().coerceIn(2, height - 3)
    val patR = max(3, (min(width, height) * patternHalfSizeNorm).roundToInt()).coerceAtMost(20)
    val srchR = max(4, (min(width, height) * searchHalfSizeNorm).roundToInt()).coerceAtMost(44)
    val step = if (patR > 10) 2 else 1

    fun luma(px: IntArray, x: Int, y: Int): Int {
        val c = px[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        return (r * 54 + g * 183 + b * 19) shr 8
    }

    fun sadAt(dx: Int, dy: Int): Long {
        val tx = cx + dx
        val ty = cy + dy
        if (tx < 1 || tx >= width - 1 || ty < 1 || ty >= height - 1) return Long.MAX_VALUE / 2
        var sum = 0L
        var py = -patR
        while (py <= patR) {
            var px = -patR
            while (px <= patR) {
                val p0 = luma(prevPixels, cx + px, cy + py)
                val p1 = luma(currPixels, tx + px, ty + py)
                val c0 = prevPixels[(cy + py).coerceIn(0, height - 1) * width + (cx + px).coerceIn(0, width - 1)]
                val c1 = currPixels[(ty + py).coerceIn(0, height - 1) * width + (tx + px).coerceIn(0, width - 1)]
                val dr = abs(((c0 ushr 16) and 0xFF) - ((c1 ushr 16) and 0xFF))
                val db = abs((c0 and 0xFF) - (c1 and 0xFF))
                sum += abs(p0 - p1) * 2 + dr + db
                px += step
            }
            py += step
        }
        return sum
    }

    var bestDx = 0
    var bestDy = 0
    var bestCost = sadAt(0, 0)
    val coarseStep = if (srchR > 16) 2 else 1
    var dy = -srchR
    while (dy <= srchR) {
        var dx = -srchR
        while (dx <= srchR) {
            val c = sadAt(dx, dy)
            if (c < bestCost) {
                bestCost = c
                bestDx = dx
                bestDy = dy
            }
            dx += coarseStep
        }
        dy += coarseStep
    }
    if (coarseStep > 1) {
        for (ry in -1..1) {
            for (rx in -1..1) {
                val c = sadAt(bestDx + rx, bestDy + ry)
                if (c < bestCost) {
                    bestCost = c
                    bestDx += rx
                    bestDy += ry
                }
            }
        }
    }

    // Sub-pixel 1D parabolic fit
    val cL = sadAt(bestDx - 1, bestDy).toFloat()
    val cR = sadAt(bestDx + 1, bestDy).toFloat()
    val cC = bestCost.toFloat()
    val denomX = 2f * (cL - 2f * cC + cR)
    val subX = if (abs(denomX) > 1f) ((cL - cR) / denomX).coerceIn(-0.5f, 0.5f) else 0f

    val cU = sadAt(bestDx, bestDy - 1).toFloat()
    val cD = sadAt(bestDx, bestDy + 1).toFloat()
    val denomY = 2f * (cU - 2f * cC + cD)
    val subY = if (abs(denomY) > 1f) ((cU - cD) / denomY).coerceIn(-0.5f, 0.5f) else 0f

    val nextNormX = ((cx + bestDx + subX) / width.toFloat()).coerceIn(0.01f, 0.99f)
    val nextNormY = (1f - ((cy + bestDy + subY) / height.toFloat())).coerceIn(0.01f, 0.99f)
    return nextNormX to nextNormY
}

// =========================================================================
// NODE DAG EVALUATION DISPATCHER (EXHAUSTIVE OVER ALL 59 NODE TYPES)
// 全59種類の FusionNodeType を網羅する再帰的ノードDAG評価ディスパッチャ
// =========================================================================

internal fun FusionFlowEngine.evalNode(
    nodeId: String,
    composition: FusionComposition,
    nodesById: Map<String, FusionNode>,
    mediaInImage: FusionImage,
    defaultWidth: Int,
    defaultHeight: Int,
    currentFrame: Long,
    rootFrameIndex: Long = currentFrame,
    totalDurationFrames: Long = 120L,
    transitionProgress: Float? = null,
    hasTimeRemap: Boolean = false,
    frameFetcher: ((FusionNode, Long, Int, Int) -> IntArray?)? = null,
    memo: MutableMap<String, FusionImage>,
    visiting: MutableSet<String>,
    findUpstream: (String, FusionPortRole, Long) -> FusionImage?
): FusionImage {
    val memoKey = if (hasTimeRemap) "$nodeId@$currentFrame" else nodeId
    memo[memoKey]?.let { return it }
    val rawNode = nodesById[nodeId] ?: return FusionImage.transparent(defaultWidth, defaultHeight)
    if (visiting.size > 256 || !visiting.add(memoKey)) {
        return FusionImage.transparent(defaultWidth, defaultHeight)
    }

    val node = resolveAnimatedNode(rawNode, currentFrame, totalDurationFrames, transitionProgress)

    val upstreamYellowFrame: Long = if (node.enabled && node.blend > EPS) {
        when (node.type) {
            FusionNodeType.TIME_SPEED -> {
                val delayFrames = (node.extraParams["timeDelay"] ?: 0f).roundToLong()
                ((currentFrame - delayFrames).toDouble() * node.speedFactor.toDouble())
                    .roundToLong()
                    .coerceAtLeast(0L)
            }
            FusionNodeType.TIME_STRETCHER -> {
                val srcTime = node.extraParams["sourceTime"] ?: currentFrame.toFloat()
                srcTime.roundToLong().coerceAtLeast(0L)
            }
            else -> currentFrame
        }
    } else {
        currentFrame
    }

    val yellowBg = findUpstream(nodeId, FusionPortRole.YELLOW_PRIMARY_BG, upstreamYellowFrame)

    // Disabled node or Blend == 0 (except Dissolve / MediaIn / MediaOut) skips processing and passes Yellow input through
    val bypassForZeroBlend = node.blend <= EPS &&
        node.type != FusionNodeType.MEDIA_IN &&
        node.type != FusionNodeType.MEDIA_OUT &&
        node.type != FusionNodeType.DISSOLVE
    if (!node.enabled || bypassForZeroBlend) {
        val passthrough = yellowBg ?: if (node.type == FusionNodeType.MEDIA_IN) {
            mediaInImage
        } else {
            FusionImage.transparent(defaultWidth, defaultHeight)
        }
        visiting.remove(memoKey)
        memo[memoKey] = passthrough
        return passthrough
    }

    val rawEffectMask = findUpstream(nodeId, FusionPortRole.BLUE_EFFECT_MASK, currentFrame)?.flattened()
    val blueEffectMask = if (rawEffectMask != null && node.applyMaskInverted) invertAlphaMask(rawEffectMask) else rawEffectMask
    val pinkGarbageMask = findUpstream(nodeId, FusionPortRole.PINK_GARBAGE_MASK, currentFrame)?.flattened()
    val whitePreMask = findUpstream(nodeId, FusionPortRole.WHITE_PRE_MASK, currentFrame)?.flattened()

    if (!node.ografTemplateId.isNullOrBlank()) {
        val ografImg = evalOgrafFusionNode(
            node = node,
            yellowBg = yellowBg,
            defaultWidth = defaultWidth,
            defaultHeight = defaultHeight,
            currentFrame = currentFrame,
            totalDurationFrames = totalDurationFrames,
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
        visiting.remove(memoKey)
        memo[memoKey] = ografImg
        return ografImg
    }

    val result: FusionImage = when (node.type) {
        // I/O
        FusionNodeType.MEDIA_IN -> evalMediaInNode(
            node = node,
            mediaInImage = mediaInImage,
            defaultWidth = defaultWidth,
            defaultHeight = defaultHeight,
            currentFrame = currentFrame,
            rootFrameIndex = rootFrameIndex,
            frameFetcher = frameFetcher,
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
        FusionNodeType.MEDIA_OUT -> evalMediaOutNode(
            node = node,
            input = yellowBg ?: FusionImage.transparent(defaultWidth, defaultHeight),
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
        FusionNodeType.LOADER -> evalLoaderNode(
            node = node,
            upstream = yellowBg,
            width = defaultWidth,
            height = defaultHeight,
            currentFrame = currentFrame,
            frameFetcher = frameFetcher,
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
        FusionNodeType.SAVER -> evalSaverNode(node, yellowBg ?: mediaInImage, blueEffectMask, pinkGarbageMask)

        // Generators
        FusionNodeType.BACKGROUND -> evalBackgroundNode(node, defaultWidth, defaultHeight, currentFrame, blueEffectMask, pinkGarbageMask)
        FusionNodeType.FAST_NOISE -> evalFastNoiseNode(node, defaultWidth, defaultHeight, currentFrame, whitePreMask, blueEffectMask, pinkGarbageMask)
        FusionNodeType.TEXT_PLUS -> evalTextPlusNode(node, yellowBg, defaultWidth, defaultHeight, blueEffectMask, pinkGarbageMask)
        FusionNodeType.PAINT -> evalPaintNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)

        // Color
        FusionNodeType.COLOR_CORRECTOR -> evalColorCorrectorNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.BRIGHTNESS_CONTRAST -> evalBrightnessContrastNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.COLOR_CURVES -> evalColorCurvesNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.HUE_CURVES -> evalHueCurvesNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)

        // Composite & Transform
        FusionNodeType.MERGE -> evalMergeNode(
            node = node,
            bgInput = yellowBg,
            fgInput = findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame),
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask,
            defaultWidth = defaultWidth,
            defaultHeight = defaultHeight
        )
        FusionNodeType.DISSOLVE -> evalDissolveNode(
            node = node,
            bgInput = yellowBg,
            fgInput = findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame),
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask,
            defaultWidth = defaultWidth,
            defaultHeight = defaultHeight
        )
        FusionNodeType.CHANNEL_BOOLEANS -> evalChannelBooleansNode(
            node = node,
            bgInput = (yellowBg ?: mediaInImage).flattened(),
            fgInput = findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame)?.flattened(),
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
        FusionNodeType.TRANSFORM -> evalTransformNode(
            node = node,
            input = yellowBg ?: FusionImage.transparent(defaultWidth, defaultHeight),
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
        FusionNodeType.CROP -> evalCropNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.LETTERBOX -> evalLetterboxNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.CORNER_PIN -> evalCornerPinNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.DVE -> evalDveNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.GRID_WARP -> evalGridWarpNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.DISPLACE -> evalDisplaceNode(
            node = node,
            input = (yellowBg ?: mediaInImage).flattened(),
            dispMap = (findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame) ?: whitePreMask)?.flattened(),
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
        FusionNodeType.DUPLICATE -> evalDuplicateNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)

        // Filter / Optical
        FusionNodeType.BLUR -> evalBlurNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.DIRECTIONAL_BLUR -> evalDirectionalBlurNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.DEFOCUS -> evalDefocusNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.SHARPEN -> evalSharpenNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.SOFT_GLOW -> evalSoftGlowNode(node, (yellowBg ?: mediaInImage).flattened(), whitePreMask, blueEffectMask, pinkGarbageMask)
        FusionNodeType.GLOW -> evalGlowNode(node, (yellowBg ?: mediaInImage).flattened(), whitePreMask, blueEffectMask, pinkGarbageMask)
        FusionNodeType.SHADOW -> evalShadowNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.VIGNETTE -> evalVignetteNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.FILM_GRAIN -> evalFilmGrainNode(node, (yellowBg ?: mediaInImage).flattened(), currentFrame, blueEffectMask, pinkGarbageMask)
        FusionNodeType.TRAILS -> evalTrailsNode(node, (yellowBg ?: mediaInImage).flattened(), currentFrame, blueEffectMask, pinkGarbageMask)

        // Keyers & Masks
        FusionNodeType.DELTA_KEYER -> evalDeltaKeyerNode(node, (yellowBg ?: mediaInImage).flattened(), whitePreMask, pinkGarbageMask, blueEffectMask)
        FusionNodeType.CHROMA_KEYER -> evalChromaKeyerNode(node, (yellowBg ?: mediaInImage).flattened(), whitePreMask, pinkGarbageMask, blueEffectMask)
        FusionNodeType.LUMA_KEYER -> evalLumaKeyerNode(node, (yellowBg ?: mediaInImage).flattened(), blueEffectMask, pinkGarbageMask)
        FusionNodeType.ULTRA_KEYER -> evalUltraKeyerNode(node, (yellowBg ?: mediaInImage).flattened(), whitePreMask, pinkGarbageMask, blueEffectMask)
        FusionNodeType.MATTE_CONTROL -> evalMatteControlNode(
            node = node,
            input = (yellowBg ?: mediaInImage).flattened(),
            fgMatte = findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame)?.flattened(),
            solidMatte = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
        FusionNodeType.RECTANGLE_MASK,
        FusionNodeType.ELLIPSE_MASK,
        FusionNodeType.POLYGON_MASK,
        FusionNodeType.BSPLINE_MASK -> evalMaskNode(
            node = node,
            chainedUpstreamMask = (blueEffectMask ?: yellowBg)?.flattened(),
            garbageMask = pinkGarbageMask,
            defaultWidth = defaultWidth,
            defaultHeight = defaultHeight
        )
        FusionNodeType.BITMAP_MASK -> evalBitmapMaskNode(
            node = node,
            sourceInput = (yellowBg ?: mediaInImage).flattened(),
            garbageMask = pinkGarbageMask
        )

        // Tracking, Time & Macro
        FusionNodeType.TRACKER -> evalTrackerNode(
            node = node,
            rawNode = rawNode,
            bgInput = (yellowBg ?: mediaInImage).flattened(),
            fgInput = findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame),
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask,
            frameIndex = currentFrame
        )
        FusionNodeType.PLANAR_TRACKER -> evalPlanarTrackerNode(
            node = node,
            rawNode = rawNode,
            bgInput = (yellowBg ?: mediaInImage).flattened(),
            fgInput = findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame)?.flattened(),
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask,
            frameIndex = currentFrame
        )
        FusionNodeType.TIME_SPEED -> evalTimeSpeedNode(node, (yellowBg ?: mediaInImage).flattened(), currentFrame, blueEffectMask, pinkGarbageMask)
        FusionNodeType.TIME_STRETCHER -> evalTimeStretcherNode(node, (yellowBg ?: mediaInImage).flattened(), currentFrame, blueEffectMask, pinkGarbageMask)
        FusionNodeType.GROUP_MACRO -> evalGroupMacroNode(
            node = node,
            input = (yellowBg ?: mediaInImage).flattened(),
            fgInput = findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame)?.flattened(),
            defaultWidth = defaultWidth,
            defaultHeight = defaultHeight,
            frameIndex = currentFrame,
            totalDurationFrames = totalDurationFrames,
            transitionProgress = transitionProgress,
            frameFetcher = frameFetcher,
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )

        // 3D Scene Graph & OpenPBR
        FusionNodeType.OPEN_PBR -> evalOpenPbrNode(node, yellowBg?.flattened(), defaultWidth, defaultHeight, blueEffectMask, pinkGarbageMask)
        FusionNodeType.SHAPE_3D,
        FusionNodeType.IMAGE_PLANE_3D,
        FusionNodeType.MERGE_3D,
        FusionNodeType.CAMERA_3D,
        FusionNodeType.POINT_LIGHT_3D,
        FusionNodeType.RENDERER_3D -> eval3DWorkspaceNode(
            rootNode = node,
            composition = composition,
            nodesById = nodesById,
            mediaInImage = mediaInImage,
            defaultWidth = defaultWidth,
            defaultHeight = defaultHeight,
            frameIndex = currentFrame,
            totalDurationFrames = totalDurationFrames,
            transitionProgress = transitionProgress,
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask,
            findUpstream = findUpstream
        )

        // Particle System
        FusionNodeType.P_EMITTER,
        FusionNodeType.P_DIRECTIONAL_FORCE,
        FusionNodeType.P_TURBULENCE,
        FusionNodeType.P_RENDER -> evalParticleWorkspaceNode(
            rootNode = node,
            composition = composition,
            nodesById = nodesById,
            defaultWidth = defaultWidth,
            defaultHeight = defaultHeight,
            frameIndex = currentFrame,
            totalDurationFrames = totalDurationFrames,
            transitionProgress = transitionProgress,
            bg2D = if (node.type == FusionNodeType.P_RENDER) findUpstream(nodeId, FusionPortRole.GREEN_SECONDARY_FG, currentFrame)?.flattened() else null,
            effectMask = blueEffectMask,
            garbageMask = pinkGarbageMask
        )
    }

    visiting.remove(memoKey)
    memo[memoKey] = result
    return result
}
