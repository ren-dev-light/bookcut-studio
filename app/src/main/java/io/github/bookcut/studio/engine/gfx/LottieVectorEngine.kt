package io.github.bookcut.studio.engine.gfx

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Pure-Kotlin Bodymovin Lottie JSON Scene-Graph Evaluator & Cubic-Bezier Vector Path Engine.
 *
 * Vector Pipeline:
 * - Evaluates precomp (`ty=0`), solid (`ty=1`), null (`ty=3`), and shape (`ty=4`) layers with hierarchical
 *   parent-link (`parent` -> `ind`) 2D affine matrix concatenation ([LottieMat2D]).
 * - Interpolates multi-dimensional keyframes (`ks`, `s`, `p`, `r`, `o`, colors, gradient stops) using
 *   Newton-Raphson / bisection cubic-Bezier temporal easing (`o.x/o.y`, `i.x/i.y`) and hold (`h=1`) steps.
 * - Tessellates parametric rectangles (`rc`), ellipses (`el`), polystars (`sr`), and arbitrary cubic-Bezier
 *   splines (`sh` with vertices `v`, in-tangents `i`, out-tangents `o`), applies arc-length Trim Paths (`tm`),
 *   and rasterizes solid fills (`fl`), linear/radial gradients (`gf`), and strokes (`st`) via [SoftwareSurface].
 *
 * 純 Kotlin 実装の Bodymovin Lottie JSON シーングラフ評価および 3 次ベジェベクターパスエンジン。
 *
 * ベクターパイプライン:
 * - プリコンプ (`ty=0`)・平面 (`ty=1`)・ヌル (`ty=3`)・シェイプ (`ty=4`) レイヤーと親子リンク (`parent` → `ind`) の
 *   2D アフィン変換行列 ([LottieMat2D]) を階層的に合成します。
 * - 3 次ベジェ時間イージング (`o` / `i` ハンドル) とホールド補間 (`h=1`) により、位置・スケール・回転・不透明度・
 *   RGB カラー・グラデーションストップのキーフレームを精密に補間します。
 * - 矩形 (`rc`)・楕円 (`el`)・ポリスター (`sr`)・自由ベジェスプライン (`sh`) を適応分割し、弧長ベースのトリムパス (`tm`)
 *   を適用した上で、塗り (`fl`)・線形/放射グラデーション (`gf`)・線 (`st`) を [SoftwareSurface] で描画します。
 */

/**
 * 2x3 affine transformation matrix `[m00 m01 m02; m10 m11 m12]` for hierarchical Lottie layer/group transforms.
 * Lottie レイヤーおよびシェイプグループの階層変換に用いる 2x3 アフィン変換行列。
 */
internal class LottieMat2D(
    val m00: Float, val m01: Float, val m02: Float,
    val m10: Float, val m11: Float, val m12: Float
) {
    fun preConcat(child: LottieMat2D): LottieMat2D = LottieMat2D(
        m00 = m00 * child.m00 + m01 * child.m10,
        m01 = m00 * child.m01 + m01 * child.m11,
        m02 = m00 * child.m02 + m01 * child.m12 + m02,
        m10 = m10 * child.m00 + m11 * child.m10,
        m11 = m10 * child.m01 + m11 * child.m11,
        m12 = m10 * child.m02 + m11 * child.m12 + m12
    )

    fun mapX(x: Float, y: Float): Float = m00 * x + m01 * y + m02
    fun mapY(x: Float, y: Float): Float = m10 * x + m11 * y + m12
    fun approxScale(): Float = hypot(m00, m10).coerceAtLeast(0.001f)

    companion object {
        val IDENTITY = LottieMat2D(1f, 0f, 0f, 0f, 1f, 0f)

        fun fromTransform(
            px: Float, py: Float,
            ax: Float, ay: Float,
            sxPct: Float, syPct: Float,
            rotDeg: Float
        ): LottieMat2D {
            val sx = sxPct / 100f
            val sy = syPct / 100f
            val rad = (rotDeg * PI.toFloat()) / 180f
            val c = cos(rad)
            val s = sin(rad)
            val a00 = c * sx
            val a01 = -s * sy
            val a10 = s * sx
            val a11 = c * sy
            val tx = px - (a00 * ax + a01 * ay)
            val ty = py - (a10 * ax + a11 * ay)
            return LottieMat2D(a00, a01, tx, a10, a11, ty)
        }
    }
}

/**
 * Flattened polyline subpath produced by Bezier tessellation and consumed by scanline fill / AA stroke rasterizers.
 * ベジェ曲線分割およびトリムパス処理によって生成される折れ線サブパス表現。
 */
internal data class LottieSubPath(
    val pointsX: FloatArray,
    val pointsY: FloatArray,
    val closed: Boolean
)

/**
 * Parses and renders a Bodymovin Lottie JSON document at [localFrame] with aspect-preserving letterbox/pillarbox fit.
 * Bodymovin Lottie JSON を解析し、アスペクト比を維持した状態で指定フレーム [localFrame] をラスタライズします。
 */
internal fun OgrafAndLottieEngine.renderLottieFrameImpl(
    lottieJson: String,
    localFrame: Long,
    fps: Double,
    width: Int,
    height: Int,
    looping: Boolean = true
): IntArray {
    val outW = width.coerceAtLeast(1)
    val outH = height.coerceAtLeast(1)
    val outPixels = IntArray(outW * outH)

    val trimmed = lottieJson.trim().removePrefix("\uFEFF")
    if (!trimmed.startsWith("{")) return outPixels
    val root = try {
        lenientJson.parseToJsonElement(trimmed) as? JsonObject
    } catch (_: Throwable) {
        null
    } ?: return outPixels
    if (!isLottieObject(root)) return outPixels

    val compW = (root["w"].floatOrNull() ?: 1920f).coerceAtLeast(1f)
    val compH = (root["h"].floatOrNull() ?: 1080f).coerceAtLeast(1f)
    val compFr = (root["fr"].doubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 24.0)
    val ip = root["ip"].doubleOrNull() ?: 0.0
    val op = root["op"].doubleOrNull() ?: (ip + compFr * 5.0)
    val compSpan = max(1e-3, op - ip)
    val safeFps = fps.takeIf { it.isFinite() && it > 0.0 } ?: compFr

    val rawCompElapsed = (localFrame.toDouble() / safeFps) * compFr
    val compFrame = if (looping) {
        (ip + ((rawCompElapsed % compSpan + compSpan) % compSpan)).toFloat()
    } else {
        (ip + rawCompElapsed).coerceIn(ip, op).toFloat()
    }

    // Fit-center composition into (outW, outH)
    val fitScale = min(outW / compW, outH / compH)
    val offsetX = (outW - compW * fitScale) * 0.5f
    val offsetY = (outH - compH * fitScale) * 0.5f
    val rootMatrix = LottieMat2D(fitScale, 0f, offsetX, 0f, fitScale, offsetY)

    val assetsMap = HashMap<String, JsonObject>()
    (root["assets"] as? JsonArray)?.forEach { item ->
        val obj = item as? JsonObject ?: return@forEach
        val id = obj["id"].strOrNull() ?: return@forEach
        assetsMap[id] = obj
    }

    val surface = SoftwareSurface(outW, outH, outPixels)
    val layersArr = root["layers"] as? JsonArray ?: return outPixels
    renderLottieLayerList(
        surface = surface,
        layersArr = layersArr,
        assetsMap = assetsMap,
        frame = compFrame,
        baseMatrix = rootMatrix,
        baseOpacity = 1f,
        compW = compW,
        compH = compH,
        depth = 0
    )
    return surface.pixels
}

internal fun OgrafAndLottieEngine.renderLottieLayerList(
    surface: SoftwareSurface,
    layersArr: JsonArray,
    assetsMap: Map<String, JsonObject>,
    frame: Float,
    baseMatrix: LottieMat2D,
    baseOpacity: Float,
    compW: Float,
    compH: Float,
    depth: Int
) {
    if (depth > 6 || baseOpacity <= 0.002f) return
    val layersByInd = HashMap<Int, JsonObject>(layersArr.size)
    for (el in layersArr) {
        val obj = el as? JsonObject ?: continue
        val ind = obj["ind"].intOrNull()
        if (ind != null) layersByInd[ind] = obj
    }

    fun resolveLayerWorldMatrix(layerObj: JsonObject, visited: MutableSet<Int>): LottieMat2D {
        val ks = layerObj["ks"] as? JsonObject
        val localMat = evalLottieTransformMatrix(ks, frame)
        val parentInd = layerObj["parent"].intOrNull()
        if (parentInd != null && visited.add(parentInd)) {
            val parentObj = layersByInd[parentInd]
            if (parentObj != null) {
                val parentMat = resolveLayerWorldMatrix(parentObj, visited)
                return parentMat.preConcat(localMat)
            }
        }
        return baseMatrix.preConcat(localMat)
    }

    // Bodymovin stores top-most layer at index 0 -> paint back-to-front (last to 0)
    for (idx in layersArr.size - 1 downTo 0) {
        val layerObj = layersArr[idx] as? JsonObject ?: continue
        if (layerObj["hd"].boolOrNull() == true) continue
        val lIp = layerObj["ip"].floatOrNull() ?: -1e6f
        val lOp = layerObj["op"].floatOrNull() ?: 1e6f
        if (frame < lIp || frame >= lOp) continue

        val ty = layerObj["ty"].intOrNull() ?: continue
        val ks = layerObj["ks"] as? JsonObject
        val layerOpacity = (evalLottieScalar(ks?.get("o"), frame, 100f) / 100f).coerceIn(0f, 1f) * baseOpacity
        if (layerOpacity <= 0.002f) continue

        val worldMat = resolveLayerWorldMatrix(layerObj, HashSet())

        when (ty) {
            0 -> { // Precomp layer
                val refId = layerObj["refId"].strOrNull() ?: continue
                val asset = assetsMap[refId] ?: continue
                val subLayers = asset["layers"] as? JsonArray ?: continue
                val stTime = layerObj["st"].floatOrNull() ?: 0f
                val srStretch = (layerObj["sr"].floatOrNull() ?: 1f).takeIf { abs(it) > 1e-4f } ?: 1f
                val subFrame = (frame - stTime) / srStretch
                val subW = asset["w"].floatOrNull() ?: compW
                val subH = asset["h"].floatOrNull() ?: compH
                renderLottieLayerList(
                    surface = surface,
                    layersArr = subLayers,
                    assetsMap = assetsMap,
                    frame = subFrame,
                    baseMatrix = worldMat,
                    baseOpacity = layerOpacity,
                    compW = subW,
                    compH = subH,
                    depth = depth + 1
                )
            }
            1 -> { // Solid color layer
                val sw = layerObj["sw"].floatOrNull() ?: compW
                val sh = layerObj["sh"].floatOrNull() ?: compH
                val scHex = layerObj["sc"].strOrNull() ?: "#000000"
                val solidArgb = withAlphaMul(parseColorArgb(scHex, 0xFF000000.toInt()), layerOpacity)
                val path = buildRectSubPath(sw * 0.5f, sh * 0.5f, sw, sh, 0f, worldMat)
                surface.fillPolygonsScanline(listOf(path), solidArgb)
            }
            3 -> {
                // Null layer: transform-only parent anchor (handled via `layersByInd`)
            }
            4 -> { // Shape layer
                val shapes = layerObj["shapes"] as? JsonArray ?: continue
                evalLottieShapeItems(surface, shapes, frame, worldMat, layerOpacity)
            }
        }
    }
}

internal fun OgrafAndLottieEngine.evalLottieShapeItems(
    surface: SoftwareSurface,
    items: JsonArray,
    frame: Float,
    parentMatrix: LottieMat2D,
    parentOpacity: Float
) {
    // Check if there is a group transform `ty == "tr"` at the end of `items`
    var groupMat = parentMatrix
    var groupOpacity = parentOpacity
    for (el in items) {
        val obj = el as? JsonObject ?: continue
        if (obj["ty"].strOrNull() == "tr") {
            groupMat = parentMatrix.preConcat(evalLottieTransformMatrix(obj, frame))
            val trOp = (evalLottieScalar(obj["o"], frame, 100f) / 100f).coerceIn(0f, 1f)
            groupOpacity *= trOp
        }
    }
    if (groupOpacity <= 0.002f) return

    // Find optional Trim Paths (`ty == "tm"`) in this group
    var trimStart = 0f
    var trimEnd = 1f
    var trimOffset = 0f
    var hasTrim = false
    for (el in items) {
        val obj = el as? JsonObject ?: continue
        if (obj["ty"].strOrNull() == "tm" && obj["hd"].boolOrNull() != true) {
            trimStart = (evalLottieScalar(obj["s"], frame, 0f) / 100f).coerceIn(0f, 1f)
            trimEnd = (evalLottieScalar(obj["e"], frame, 100f) / 100f).coerceIn(0f, 1f)
            trimOffset = evalLottieScalar(obj["o"], frame, 0f) / 360f
            hasTrim = true
        }
    }

    val collectedPaths = ArrayList<LottieSubPath>(4)

    for (el in items) {
        val obj = el as? JsonObject ?: continue
        if (obj["hd"].boolOrNull() == true) continue
        when (obj["ty"].strOrNull()) {
            "gr" -> {
                val subIt = obj["it"] as? JsonArray ?: continue
                evalLottieShapeItems(surface, subIt, frame, groupMat, groupOpacity)
            }
            "rc" -> {
                val pos = evalLottieVec2(obj["p"], frame, 0f, 0f)
                val sz = evalLottieVec2(obj["s"], frame, 100f, 100f)
                val rad = evalLottieScalar(obj["r"], frame, 0f)
                collectedPaths.add(buildRectSubPath(pos[0], pos[1], sz[0], sz[1], rad, groupMat))
            }
            "el" -> {
                val pos = evalLottieVec2(obj["p"], frame, 0f, 0f)
                val sz = evalLottieVec2(obj["s"], frame, 100f, 100f)
                collectedPaths.add(buildEllipseSubPath(pos[0], pos[1], sz[0] * 0.5f, sz[1] * 0.5f, groupMat))
            }
            "sr" -> {
                val syType = obj["sy"].intOrNull() ?: 1 // 1=Star, 2=Polygon
                val pts = evalLottieScalar(obj["pt"], frame, 5f).roundToInt().coerceIn(3, 64)
                val pos = evalLottieVec2(obj["p"], frame, 0f, 0f)
                val rot = evalLottieScalar(obj["r"], frame, 0f)
                val outerR = evalLottieScalar(obj["or"], frame, 50f)
                val innerR = if (syType == 1) evalLottieScalar(obj["ir"], frame, outerR * 0.5f) else outerR
                collectedPaths.add(buildPolystarSubPath(syType == 1, pts, pos[0], pos[1], outerR, innerR, rot, groupMat))
            }
            "sh" -> {
                val ksShape = obj["ks"]
                val sub = evalLottieBezierShape(ksShape, frame, groupMat)
                if (sub != null) collectedPaths.add(sub)
            }
            "fl" -> {
                if (collectedPaths.isNotEmpty()) {
                    val rgb = evalLottieColorRgb(obj["c"], frame)
                    val op = (evalLottieScalar(obj["o"], frame, 100f) / 100f).coerceIn(0f, 1f) * groupOpacity
                    val fillArgb = packFloatRgba(rgb[0], rgb[1], rgb[2], op)
                    val effectivePaths = if (hasTrim) collectedPaths.mapNotNull { trimSubPath(it, trimStart, trimEnd, trimOffset) } else collectedPaths
                    surface.fillPolygonsScanline(effectivePaths, fillArgb)
                }
            }
            "gf" -> {
                if (collectedPaths.isNotEmpty()) {
                    val gradType = obj["t"].intOrNull() ?: 1 // 1=Linear, 2=Radial
                    val sPt = evalLottieVec2(obj["s"], frame, -50f, 0f)
                    val ePt = evalLottieVec2(obj["e"], frame, 50f, 0f)
                    val op = (evalLottieScalar(obj["o"], frame, 100f) / 100f).coerceIn(0f, 1f) * groupOpacity
                    val stops = evalLottieGradientStops(obj["g"], frame)
                    val sx = groupMat.mapX(sPt[0], sPt[1])
                    val sy = groupMat.mapY(sPt[0], sPt[1])
                    val ex = groupMat.mapX(ePt[0], ePt[1])
                    val ey = groupMat.mapY(ePt[0], ePt[1])
                    val effectivePaths = if (hasTrim) collectedPaths.mapNotNull { trimSubPath(it, trimStart, trimEnd, trimOffset) } else collectedPaths
                    surface.fillPolygonsGradientScanline(effectivePaths, gradType == 2, sx, sy, ex, ey, stops, op)
                }
            }
            "st" -> {
                if (collectedPaths.isNotEmpty()) {
                    val rgb = evalLottieColorRgb(obj["c"], frame)
                    val op = (evalLottieScalar(obj["o"], frame, 100f) / 100f).coerceIn(0f, 1f) * groupOpacity
                    val strokeW = evalLottieScalar(obj["w"], frame, 2f) * groupMat.approxScale()
                    if (strokeW > 0.1f && op > 0.002f) {
                        val strokeArgb = packFloatRgba(rgb[0], rgb[1], rgb[2], op)
                        val effectivePaths = if (hasTrim) collectedPaths.mapNotNull { trimSubPath(it, trimStart, trimEnd, trimOffset) } else collectedPaths
                        for (sp in effectivePaths) {
                            surface.strokeSubPath(sp, strokeW, strokeArgb)
                        }
                    }
                }
            }
        }
    }
}

internal fun OgrafAndLottieEngine.evalLottieTransformMatrix(ks: JsonObject?, frame: Float): LottieMat2D {
    if (ks == null) return LottieMat2D.IDENTITY
    val anchor = evalLottieVec2(ks["a"], frame, 0f, 0f)
    val posObj = ks["p"] as? JsonObject
    val pos = if (posObj?.get("s")?.boolOrNull() == true) {
        floatArrayOf(
            evalLottieScalar(posObj["x"], frame, 0f),
            evalLottieScalar(posObj["y"], frame, 0f)
        )
    } else {
        evalLottieVec2(ks["p"], frame, 0f, 0f)
    }
    val scale = evalLottieVec2(ks["s"], frame, 100f, 100f)
    val rot = evalLottieScalar(ks["r"] ?: ks["rz"], frame, 0f)
    return LottieMat2D.fromTransform(pos[0], pos[1], anchor[0], anchor[1], scale[0], scale[1], rot)
}

internal fun OgrafAndLottieEngine.evalLottieScalar(prop: JsonElement?, frame: Float, defaultVal: Float): Float {
    val obj = prop as? JsonObject ?: return (prop as? JsonPrimitive)?.floatOrNull() ?: defaultVal
    val animated = (obj["a"].intOrNull() ?: 0) == 1
    val k = obj["k"] ?: return defaultVal
    if (!animated) {
        return when (k) {
            is JsonPrimitive -> k.floatOrNull() ?: defaultVal
            is JsonArray -> k.firstOrNull()?.floatOrNull() ?: defaultVal
            else -> defaultVal
        }
    }
    val kfArray = k as? JsonArray ?: return defaultVal
    return interpolateLottieKeyframes(kfArray, frame, 1, floatArrayOf(defaultVal))[0]
}

internal fun OgrafAndLottieEngine.evalLottieVec2(prop: JsonElement?, frame: Float, defX: Float, defY: Float): FloatArray {
    val def = floatArrayOf(defX, defY)
    val obj = prop as? JsonObject ?: return def
    val animated = (obj["a"].intOrNull() ?: 0) == 1
    val k = obj["k"] ?: return def
    if (!animated) {
        val arr = k as? JsonArray ?: return def
        return floatArrayOf(
            arr.getOrNull(0).floatOrNull() ?: defX,
            arr.getOrNull(1).floatOrNull() ?: defY
        )
    }
    val kfArray = k as? JsonArray ?: return def
    return interpolateLottieKeyframes(kfArray, frame, 2, def)
}

internal fun OgrafAndLottieEngine.evalLottieColorRgb(prop: JsonElement?, frame: Float): FloatArray {
    val def = floatArrayOf(1f, 1f, 1f)
    val obj = prop as? JsonObject ?: return def
    val animated = (obj["a"].intOrNull() ?: 0) == 1
    val k = obj["k"] ?: return def
    val raw = if (!animated) {
        val arr = k as? JsonArray ?: return def
        floatArrayOf(
            arr.getOrNull(0).floatOrNull() ?: 1f,
            arr.getOrNull(1).floatOrNull() ?: 1f,
            arr.getOrNull(2).floatOrNull() ?: 1f
        )
    } else {
        val kfArray = k as? JsonArray ?: return def
        interpolateLottieKeyframes(kfArray, frame, 3, def)
    }
    // Normalize 0..255 colors if exported in 8-bit mode instead of 0..1
    val scale = if (raw[0] > 1.05f || raw[1] > 1.05f || raw[2] > 1.05f) 1f / 255f else 1f
    return floatArrayOf(
        (raw[0] * scale).coerceIn(0f, 1f),
        (raw[1] * scale).coerceIn(0f, 1f),
        (raw[2] * scale).coerceIn(0f, 1f)
    )
}

internal fun OgrafAndLottieEngine.evalLottieGradientStops(gElem: JsonElement?, frame: Float): FloatArray {
    val gObj = gElem as? JsonObject ?: return floatArrayOf(0f, 1f, 1f, 1f, 1f, 0.2f, 0.5f, 1f)
    val stopCount = (gObj["p"].intOrNull() ?: 2).coerceAtLeast(2)
    val kObj = gObj["k"] as? JsonObject ?: return floatArrayOf(0f, 1f, 1f, 1f, 1f, 0.2f, 0.5f, 1f)
    val animated = (kObj["a"].intOrNull() ?: 0) == 1
    val kVal = kObj["k"]
    val flatLen = stopCount * 4
    val def = FloatArray(flatLen) { idx -> if (idx % 4 == 0) idx / (flatLen - 4f).coerceAtLeast(1f) else 1f }
    return if (!animated) {
        val arr = kVal as? JsonArray ?: return def
        FloatArray(min(arr.size, flatLen).coerceAtLeast(8)) { i -> arr.getOrNull(i).floatOrNull() ?: 0f }
    } else {
        val kfArray = kVal as? JsonArray ?: return def
        interpolateLottieKeyframes(kfArray, frame, flatLen, def)
    }
}

internal fun OgrafAndLottieEngine.interpolateLottieKeyframes(
    kfArray: JsonArray,
    frame: Float,
    dims: Int,
    fallback: FloatArray
): FloatArray {
    if (kfArray.isEmpty()) return fallback
    fun readVec(elem: JsonElement?): FloatArray? {
        return when (elem) {
            is JsonArray -> FloatArray(dims) { i -> elem.getOrNull(i).floatOrNull() ?: fallback.getOrElse(i) { 0f } }
            is JsonPrimitive -> {
                val v = elem.floatOrNull() ?: return null
                FloatArray(dims) { v }
            }
            else -> null
        }
    }

    val kfs = kfArray.mapNotNull { it as? JsonObject }
    if (kfs.isEmpty()) return fallback
    val firstT = kfs.first()["t"].floatOrNull() ?: 0f
    if (frame <= firstT) {
        return readVec(kfs.first()["s"]) ?: fallback
    }

    for (i in 0 until kfs.size - 1) {
        val cur = kfs[i]
        val next = kfs[i + 1]
        val t0 = cur["t"].floatOrNull() ?: continue
        val t1 = next["t"].floatOrNull() ?: continue
        if (frame < t1 || i == kfs.size - 2) {
            val sVec = readVec(cur["s"]) ?: fallback
            val eVec = readVec(cur["e"]) ?: readVec(next["s"]) ?: sVec
            if (frame >= t1) return eVec
            if ((cur["h"].intOrNull() ?: 0) == 1 || t1 - t0 <= 1e-5f) return sVec
            val linearT = ((frame - t0) / (t1 - t0)).coerceIn(0f, 1f)
            val easedT = evalLottieCubicBezierEase(cur["o"], cur["i"], linearT)
            return FloatArray(dims) { d -> sVec[d] + (eVec[d] - sVec[d]) * easedT }
        }
    }
    return readVec(kfs.last()["s"] ?: kfs.last()["e"]) ?: fallback
}

/**
 * Solves `x(u) = xTarget` on a 1D cubic Bezier easing curve `(0,0) -> (ox,oy) -> (ix,iy) -> (1,1)` via binary search.
 * 二分探索により 3 次ベジェ時間イージング曲線から進行度 `y(u)` を逆算します。
 */
internal fun OgrafAndLottieEngine.evalLottieCubicBezierEase(oElem: JsonElement?, iElem: JsonElement?, xTarget: Float): Float {
    val oObj = oElem as? JsonObject ?: return xTarget
    val iObj = iElem as? JsonObject ?: return xTarget
    fun firstNum(e: JsonElement?, def: Float): Float = when (e) {
        is JsonPrimitive -> e.floatOrNull() ?: def
        is JsonArray -> e.firstOrNull()?.floatOrNull() ?: def
        else -> def
    }
    val x1 = firstNum(oObj["x"], 0f).coerceIn(0f, 1f)
    val y1 = firstNum(oObj["y"], 0f)
    val x2 = firstNum(iObj["x"], 1f).coerceIn(0f, 1f)
    val y2 = firstNum(iObj["y"], 1f)
    if (abs(x1 - y1) < 1e-4f && abs(x2 - y2) < 1e-4f) return xTarget

    // Solve cubic Bezier x(u) = xTarget via bisection + Newton-Raphson
    fun bez(u: Float, p1: Float, p2: Float): Float {
        val inv = 1f - u
        return 3f * inv * inv * u * p1 + 3f * inv * u * u * p2 + u * u * u
    }
    var lo = 0f
    var hi = 1f
    var u = xTarget
    repeat(10) {
        val xEst = bez(u, x1, x2)
        val err = xEst - xTarget
        if (abs(err) < 1e-4f) return bez(u, y1, y2)
        if (err < 0f) lo = u else hi = u
        val inv = 1f - u
        val dx = 3f * inv * inv * x1 + 6f * inv * u * (x2 - x1) + 3f * u * u * (1f - x2)
        u = if (abs(dx) > 1e-4f) {
            val cand = u - err / dx
            if (cand in lo..hi) cand else 0.5f * (lo + hi)
        } else {
            0.5f * (lo + hi)
        }
    }
    return bez(u, y1, y2)
}

internal fun OgrafAndLottieEngine.buildRectSubPath(
    cx: Float,
    cy: Float,
    w: Float,
    h: Float,
    cornerRad: Float,
    mat: LottieMat2D
): LottieSubPath {
    val hw = abs(w) * 0.5f
    val hh = abs(h) * 0.5f
    val r = cornerRad.coerceIn(0f, min(hw, hh))
    val xs = ArrayList<Float>(32)
    val ys = ArrayList<Float>(32)
    fun addPt(lx: Float, ly: Float) {
        xs.add(mat.mapX(lx, ly))
        ys.add(mat.mapY(lx, ly))
    }
    if (r <= 0.5f) {
        addPt(cx - hw, cy - hh)
        addPt(cx + hw, cy - hh)
        addPt(cx + hw, cy + hh)
        addPt(cx - hw, cy + hh)
    } else {
        val arcSteps = 5
        val corners = arrayOf(
            floatArrayOf(cx + hw - r, cy - hh + r, -PI.toFloat() * 0.5f, 0f),
            floatArrayOf(cx + hw - r, cy + hh - r, 0f, PI.toFloat() * 0.5f),
            floatArrayOf(cx - hw + r, cy + hh - r, PI.toFloat() * 0.5f, PI.toFloat()),
            floatArrayOf(cx - hw + r, cy - hh + r, PI.toFloat(), PI.toFloat() * 1.5f)
        )
        for (c in corners) {
            for (s in 0..arcSteps) {
                val ang = c[2] + (c[3] - c[2]) * (s.toFloat() / arcSteps)
                addPt(c[0] + cos(ang) * r, c[1] + sin(ang) * r)
            }
        }
    }
    return LottieSubPath(xs.toFloatArray(), ys.toFloatArray(), closed = true)
}

internal fun OgrafAndLottieEngine.buildEllipseSubPath(
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    mat: LottieMat2D
): LottieSubPath {
    val segs = 40
    val xs = FloatArray(segs)
    val ys = FloatArray(segs)
    for (i in 0 until segs) {
        val ang = (i.toFloat() / segs) * 2f * PI.toFloat()
        val lx = cx + cos(ang) * rx
        val ly = cy + sin(ang) * ry
        xs[i] = mat.mapX(lx, ly)
        ys[i] = mat.mapY(lx, ly)
    }
    return LottieSubPath(xs, ys, closed = true)
}

internal fun OgrafAndLottieEngine.buildPolystarSubPath(
    isStar: Boolean,
    points: Int,
    cx: Float,
    cy: Float,
    outerR: Float,
    innerR: Float,
    rotDeg: Float,
    mat: LottieMat2D
): LottieSubPath {
    val totalVerts = if (isStar) points * 2 else points
    val xs = FloatArray(totalVerts)
    val ys = FloatArray(totalVerts)
    val baseRad = ((rotDeg - 90f) * PI.toFloat()) / 180f
    for (i in 0 until totalVerts) {
        val r = if (isStar && (i and 1) == 1) innerR else outerR
        val ang = baseRad + (i.toFloat() / totalVerts) * 2f * PI.toFloat()
        val lx = cx + cos(ang) * r
        val ly = cy + sin(ang) * r
        xs[i] = mat.mapX(lx, ly)
        ys[i] = mat.mapY(lx, ly)
    }
    return LottieSubPath(xs, ys, closed = true)
}

internal fun OgrafAndLottieEngine.evalLottieBezierShape(
    ksElem: JsonElement?,
    frame: Float,
    mat: LottieMat2D
): LottieSubPath? {
    val ksObj = ksElem as? JsonObject ?: return null
    val animated = (ksObj["a"].intOrNull() ?: 0) == 1
    val k = ksObj["k"] ?: return null

    data class RawShapeData(val vx: FloatArray, val vy: FloatArray, val ix: FloatArray, val iy: FloatArray, val ox: FloatArray, val oy: FloatArray, val closed: Boolean)

    fun parseShapeObj(el: JsonElement?): RawShapeData? {
        val obj = when (el) {
            is JsonObject -> el
            is JsonArray -> el.firstOrNull() as? JsonObject
            else -> null
        } ?: return null
        val vArr = obj["v"] as? JsonArray ?: return null
        val iArr = obj["i"] as? JsonArray
        val oArr = obj["o"] as? JsonArray
        val n = vArr.size
        if (n < 2) return null
        val vx = FloatArray(n); val vy = FloatArray(n)
        val ix = FloatArray(n); val iy = FloatArray(n)
        val ox = FloatArray(n); val oy = FloatArray(n)
        for (idx in 0 until n) {
            val vp = vArr[idx] as? JsonArray
            vx[idx] = vp?.getOrNull(0).floatOrNull() ?: 0f
            vy[idx] = vp?.getOrNull(1).floatOrNull() ?: 0f
            val ip = iArr?.getOrNull(idx) as? JsonArray
            ix[idx] = ip?.getOrNull(0).floatOrNull() ?: 0f
            iy[idx] = ip?.getOrNull(1).floatOrNull() ?: 0f
            val op = oArr?.getOrNull(idx) as? JsonArray
            ox[idx] = op?.getOrNull(0).floatOrNull() ?: 0f
            oy[idx] = op?.getOrNull(1).floatOrNull() ?: 0f
        }
        return RawShapeData(vx, vy, ix, iy, ox, oy, obj["c"].boolOrNull() ?: false)
    }

    val shape: RawShapeData = if (!animated) {
        parseShapeObj(k) ?: return null
    } else {
        val kfArr = k as? JsonArray ?: return null
        val kfs = kfArr.mapNotNull { it as? JsonObject }
        if (kfs.isEmpty()) return null
        var chosen: RawShapeData? = null
        for (idx in 0 until kfs.size - 1) {
            val cur = kfs[idx]
            val next = kfs[idx + 1]
            val t0 = cur["t"].floatOrNull() ?: continue
            val t1 = next["t"].floatOrNull() ?: continue
            if (frame <= t0) {
                chosen = parseShapeObj(cur["s"]); break
            }
            if (frame < t1) {
                val s0 = parseShapeObj(cur["s"]) ?: break
                val s1 = parseShapeObj(cur["e"] ?: next["s"]) ?: s0
                if (s0.vx.size == s1.vx.size) {
                    val lt = ((frame - t0) / (t1 - t0).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
                    val et = evalLottieCubicBezierEase(cur["o"], cur["i"], lt)
                    val n = s0.vx.size
                    chosen = RawShapeData(
                        vx = FloatArray(n) { s0.vx[it] + (s1.vx[it] - s0.vx[it]) * et },
                        vy = FloatArray(n) { s0.vy[it] + (s1.vy[it] - s0.vy[it]) * et },
                        ix = FloatArray(n) { s0.ix[it] + (s1.ix[it] - s0.ix[it]) * et },
                        iy = FloatArray(n) { s0.iy[it] + (s1.iy[it] - s0.iy[it]) * et },
                        ox = FloatArray(n) { s0.ox[it] + (s1.ox[it] - s0.ox[it]) * et },
                        oy = FloatArray(n) { s0.oy[it] + (s1.oy[it] - s0.oy[it]) * et },
                        closed = s0.closed
                    )
                } else {
                    chosen = s0
                }
                break
            }
        }
        chosen ?: parseShapeObj(kfs.last()["s"] ?: kfs.last()["e"]) ?: return null
    }

    val n = shape.vx.size
    val segCount = if (shape.closed) n else n - 1
    val stepsPerSeg = 10
    val outX = ArrayList<Float>(segCount * stepsPerSeg + 1)
    val outY = ArrayList<Float>(segCount * stepsPerSeg + 1)

    for (s in 0 until segCount) {
        val nIdx = (s + 1) % n
        val p0x = shape.vx[s]; val p0y = shape.vy[s]
        val c0x = p0x + shape.ox[s]; val c0y = p0y + shape.oy[s]
        val p1x = shape.vx[nIdx]; val p1y = shape.vy[nIdx]
        val c1x = p1x + shape.ix[nIdx]; val c1y = p1y + shape.iy[nIdx]
        val isStraight = abs(shape.ox[s]) < 0.01f && abs(shape.oy[s]) < 0.01f && abs(shape.ix[nIdx]) < 0.01f && abs(shape.iy[nIdx]) < 0.01f
        val subSteps = if (isStraight) 1 else stepsPerSeg
        val limit = if (s == segCount - 1 && !shape.closed) subSteps else subSteps - 1
        for (step in 0..limit) {
            val t = step.toFloat() / subSteps
            val inv = 1f - t
            val lx = inv * inv * inv * p0x + 3f * inv * inv * t * c0x + 3f * inv * t * t * c1x + t * t * t * p1x
            val ly = inv * inv * inv * p0y + 3f * inv * inv * t * c0y + 3f * inv * t * t * c1y + t * t * t * p1y
            outX.add(mat.mapX(lx, ly))
            outY.add(mat.mapY(lx, ly))
        }
    }
    if (outX.size < 2) return null
    return LottieSubPath(outX.toFloatArray(), outY.toFloatArray(), shape.closed)
}

/**
 * Slices a [LottieSubPath] along normalized arc-length `[startPct, endPct]` + `offsetDeg` (`tm` Trim Paths operator).
 * 正規化弧長に基づきサブパスを切り出す Lottie トリムパス (`tm`) 演算処理。
 */
internal fun OgrafAndLottieEngine.trimSubPath(
    src: LottieSubPath,
    rawStart: Float,
    rawEnd: Float,
    offsetTurns: Float
): LottieSubPath? {
    if (abs(rawEnd - rawStart) <= 1e-4f) return null
    if (abs(rawEnd - rawStart) >= 0.999f) return src

    val n = src.pointsX.size
    if (n < 2) return null
    val segCount = if (src.closed) n else n - 1
    val cumLen = FloatArray(segCount + 1)
    for (i in 0 until segCount) {
        val ni = (i + 1) % n
        cumLen[i + 1] = cumLen[i] + hypot(src.pointsX[ni] - src.pointsX[i], src.pointsY[ni] - src.pointsY[i])
    }
    val totalLen = cumLen[segCount]
    if (totalLen <= 0.5f) return null

    val loRaw = min(rawStart, rawEnd) + offsetTurns
    val hiRaw = max(rawStart, rawEnd) + offsetTurns
    val span = (hiRaw - loRaw).coerceIn(0f, 1f)
    val sNorm = ((loRaw % 1f) + 1f) % 1f
    val eNorm = sNorm + span

    fun sampleAtDist(d: Float): Pair<Float, Float> {
        val wrapped = ((d % totalLen) + totalLen) % totalLen
        var seg = 0
        while (seg < segCount - 1 && cumLen[seg + 1] < wrapped) seg++
        val segLen = (cumLen[seg + 1] - cumLen[seg]).coerceAtLeast(1e-4f)
        val t = ((wrapped - cumLen[seg]) / segLen).coerceIn(0f, 1f)
        val ni = (seg + 1) % n
        return (src.pointsX[seg] + (src.pointsX[ni] - src.pointsX[seg]) * t) to
            (src.pointsY[seg] + (src.pointsY[ni] - src.pointsY[seg]) * t)
    }

    val samples = max(8, (span * segCount * 2).roundToInt().coerceAtMost(128))
    val xs = FloatArray(samples + 1)
    val ys = FloatArray(samples + 1)
    for (i in 0..samples) {
        val f = sNorm + (eNorm - sNorm) * (i.toFloat() / samples)
        val (px, py) = sampleAtDist(f * totalLen)
        xs[i] = px
        ys[i] = py
    }
    return LottieSubPath(xs, ys, closed = false)
}

