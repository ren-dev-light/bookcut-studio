package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.CompositeMode
import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.HslQualifierSpec
import io.github.bookcut.studio.core.model.PowerWindowShape
import io.github.bookcut.studio.core.model.PowerWindowSpec
import io.github.bookcut.studio.core.model.QualifierMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Power Windows, Matte Morphology, HSL/RGB/Luma/3D Qualifiers & Composite Math (`engine/color`).
 *
 * Implements Step 26 secondary isolation and shared compositing/sampling primitives:
 * 1. Tracked multi-window evaluation ([computeTrackedWindowDeltaImpl], [computeNodeKeyMatte],
 *    [evalSinglePowerWindow]) supporting `Circle`, `Linear` (4-edge independent softness),
 *    `Gradient`, `Polygon`, and closed cubic Bezier/Catmull-Rom `Curve` windows
 *    ([subdivideClosedCurveWindowPoints], [evalCustomPolygonWindow]) with aspect-corrected rotation,
 *    3D pitch/yaw foreshortening, additive union, and holdout mask subtraction.
 * 2. 5-stage Matte Finesse pipeline: pre-filter, `3x3` median speckle denoise ([median3x3Matte]),
 *    morphological `3x3` opening/closing for Clean Black / Clean White ([erode3x3Matte], [dilate3x3Matte]),
 *    blur + In/Out ratio choke, Black/White clip, and post-filter.
 * 3. 4-mode Qualifier keyer ([evalQualifierPixel]): `HSL` (with asymmetric hue symmetry), `RGB`, `LUM`,
 *    and Euclidean RGB `3D` include/subtract stroke swatches.
 * 4. 32-mode `CompositeMode` channel/luma/hue blend evaluator ([evalCompositeChannel]) and bilinear/HSL helpers.
 *
 * BookCut Studio Power Window・マット形態学フィルタ・4モードクオリファイア・合成数学ユーティリティ (`engine/color`)。
 * 1. トラッキング連動マルチPower Window評価 ([computeNodeKeyMatte], [evalSinglePowerWindow])：円形・4辺独立ソフトネス矩形・
 *    グラデーション・多角形・閉曲線ベジェ/Catmull-Romウィンドウ ([subdivideClosedCurveWindowPoints]) の符号付き距離フェザリングと、
 *    加算ユニオンおよび減算マスク合成を実装。
 * 2. 5段階マットフィネス処理：`3x3` メディアンノイズ除去 ([median3x3Matte])、`3x3` 収縮/膨張による Clean Black（オープニング）・
 *    Clean White（クロージング）([erode3x3Matte], [dilate3x3Matte])、In/Outエッジ拡縮、クリップ、ポストフィルタ。
 * 3. 4モード・クオリファイア ([evalQualifierPixel])：`HSL`（非対称色相シンメトリ対応）・`RGB`・`LUM`・3次元RGBスウォッチ (`3D`)。
 * 4. レイヤーミキサー用の全ブレンドモード評価 ([evalCompositeChannel]) およびバイリニア補間・HSL角度変換ヘルパーを提供します。
 */

/**
 * Computes the tracked `(dx, dy)` normalized shift for [node]'s Power Windows at [localClipFrame]
 * relative to the anchor keyframe in `node.tracker.trackedCenterOffsets`.
 *
 * `trackedCenterOffsets` の基準キーフレームに対する [localClipFrame] 時点のPower Window正規化移動量 `(dx, dy)` を補間算出します。
 */
internal fun ColorGradingEngine.computeTrackedWindowDeltaImpl(node: ColorNode, localClipFrame: Long): Pair<Float, Float> {
    val trackOffsets = node.tracker.trackedCenterOffsets
    if (trackOffsets.isEmpty() || node.tracker.frameMode) return 0f to 0f
    val sortedKeys = trackOffsets.keys.sorted()
    val anchorPt = trackOffsets[sortedKeys.first()] ?: CurveControlPoint(0.5f, 0.5f)
    val curPt = trackOffsets[localClipFrame] ?: run {
        when {
            localClipFrame <= sortedKeys.first() -> anchorPt
            localClipFrame >= sortedKeys.last() -> trackOffsets.getValue(sortedKeys.last())
            else -> {
                var loIdx = 0
                for (k in 0 until sortedKeys.size - 1) {
                    if (localClipFrame in sortedKeys[k]..sortedKeys[k + 1]) {
                        loIdx = k
                        break
                    }
                }
                val f0 = sortedKeys[loIdx]
                val f1 = sortedKeys[loIdx + 1]
                val p0 = trackOffsets.getValue(f0)
                val p1 = trackOffsets.getValue(f1)
                val frac = ((localClipFrame - f0).toFloat() / (f1 - f0).coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                CurveControlPoint(p0.x + (p1.x - p0.x) * frac, p0.y + (p1.y - p0.y) * frac)
            }
        }
    }
    val dx = if (node.tracker.panEnabled) (curPt.x - anchorPt.x) else 0f
    val dy = if (node.tracker.tiltEnabled) (curPt.y - anchorPt.y) else 0f
    return dx to dy
}

internal fun ColorGradingEngine.computeNodeKeyMatte(
    node: ColorNode,
    cleanR: FloatArray,
    cleanG: FloatArray,
    cleanB: FloatArray,
    inKey: FloatArray?,
    width: Int,
    height: Int,
    count: Int,
    allowSpatialOps: Boolean,
    localClipFrame: Long = 0L,
    fullFrameHeight: Int = height,
    stripStartY: Int = 0
): FloatArray {
    val qual = node.qualifier
    val trackedWindowShift: Pair<Float, Float> = if (allowSpatialOps) {
        computeTrackedWindowDelta(node, localClipFrame)
    } else {
        0f to 0f
    }
    val allWindows = if (allowSpatialOps) {
        (listOf(node.powerWindow) + node.extraPowerWindows)
            .filter { it.enabled }
            .map { pw ->
                val dx = trackedWindowShift.first
                val dy = trackedWindowShift.second
                if (abs(dx) > EPS || abs(dy) > EPS) {
                    pw.copy(
                        centerX = (pw.centerX + dx).coerceIn(-0.5f, 1.5f),
                        centerY = (pw.centerY + dy).coerceIn(-0.5f, 1.5f),
                        points = if (pw.points.isEmpty()) pw.points else pw.points.map { pt ->
                            pt.copy(x = pt.x + dx, y = pt.y + dy)
                        }
                    )
                } else pw
            }
    } else {
        emptyList()
    }
    val hasQual = qual.enabled
    val hasWin = allWindows.isNotEmpty()

    if (inKey == null && !hasQual && !hasWin) {
        var uniformKey = 1f * node.keyOutputGain + node.keyOutputOffset
        if (node.keyOutputInvert) uniformKey = 1f - uniformKey
        val clamped = uniformKey.coerceIn(0f, 1f)
        return FloatArray(count) { clamped }
    }

    // 1. Upstream Key Input conditioning (Gain, Offset, Invert, Blur)
    var conditionedInKey: FloatArray? = null
    if (inKey != null) {
        var kArr = FloatArray(count) { i ->
            var kv = inKey[i] * node.keyInputGain + node.keyInputOffset
            if (node.keyInputInvert) kv = 1f - kv
            kv.coerceIn(0f, 1f)
        }
        if (allowSpatialOps && width >= 3 && height >= 3 && node.keyInputBlur > 0.25f) {
            kArr = boxBlurSeparable(kArr, width, height, safeRoundToInt(node.keyInputBlur * 0.25f, 1).coerceIn(1, 16))
        }
        conditionedInKey = kArr
    }

    // 2. Qualifier (HSL / RGB / LUM / 3D) + Full Matte Finesse on Step-1 clean RGB
    var qualMatte: FloatArray? = null
    if (hasQual) {
        var qSrcR = cleanR
        var qSrcG = cleanG
        var qSrcB = cleanB
        if (allowSpatialOps && width >= 3 && height >= 3 && qual.preFilter > 0.1f) {
            val pr = safeRoundToInt(qual.preFilter * 0.2f, 1).coerceIn(1, 10)
            qSrcR = boxBlurSeparable(cleanR, width, height, pr)
            qSrcG = boxBlurSeparable(cleanG, width, height, pr)
            qSrcB = boxBlurSeparable(cleanB, width, height, pr)
        }

        var qArr = FloatArray(count)
        for (i in 0 until count) {
            qArr[i] = evalQualifierPixel(qSrcR[i], qSrcG[i], qSrcB[i], qual)
        }

        // Matte Finesse Stage A: Denoise (3x3 median speckle removal)
        if (allowSpatialOps && width >= 3 && height >= 3 && qual.denoise > 0.5f) {
            qArr = median3x3Matte(qArr, width, height, (qual.denoise / 100f).coerceIn(0f, 1f))
        }

        // Matte Finesse Stage B: Morphological Clean Black (3x3 opening) & Clean White (3x3 closing)
        if (qual.cleanBlack > EPS) {
            val lo = (qual.cleanBlack / 250f).coerceIn(0f, 0.42f)
            if (allowSpatialOps && width >= 3 && height >= 3) {
                val cbMix = (qual.cleanBlack / 100f).coerceIn(0f, 1f)
                val opened = dilate3x3Matte(erode3x3Matte(qArr, width, height), width, height)
                for (i in 0 until count) {
                    val blended = qArr[i] * (1f - cbMix) + opened[i] * cbMix
                    qArr[i] = ((blended - lo) / (1f - lo)).coerceIn(0f, 1f)
                }
            } else {
                for (i in 0 until count) {
                    qArr[i] = ((qArr[i] - lo) / (1f - lo)).coerceIn(0f, 1f)
                }
            }
        }
        if (qual.cleanWhite > EPS) {
            val hi = (1f - qual.cleanWhite / 250f).coerceIn(0.58f, 1f)
            if (allowSpatialOps && width >= 3 && height >= 3) {
                val cwMix = (qual.cleanWhite / 100f).coerceIn(0f, 1f)
                val closed = erode3x3Matte(dilate3x3Matte(qArr, width, height), width, height)
                for (i in 0 until count) {
                    val blended = qArr[i] * (1f - cwMix) + closed[i] * cwMix
                    qArr[i] = (blended / hi).coerceIn(0f, 1f)
                }
            } else {
                for (i in 0 until count) {
                    qArr[i] = (qArr[i] / hi).coerceIn(0f, 1f)
                }
            }
        }

        // Matte Finesse Stage C: Blur Radius + In/Out Ratio edge choke/expand (works even when blurRadius == 0f!)
        if (allowSpatialOps && width >= 3 && height >= 3 && qual.blurRadius > 0.5f) {
            val r = safeRoundToInt(qual.blurRadius * 0.25f, 1).coerceIn(1, 20)
            qArr = boxBlurSeparable(qArr, width, height, r)
        }
        if (abs(qual.inOutRatio) > EPS) {
            val ratioNorm = (qual.inOutRatio / 100f).coerceIn(-1f, 1f)
            if (allowSpatialOps && width >= 3 && height >= 3 && qual.blurRadius <= 0.5f) {
                val morph = if (ratioNorm > 0f) dilate3x3Matte(qArr, width, height) else erode3x3Matte(qArr, width, height)
                val mAmt = abs(ratioNorm) * 0.5f
                for (i in 0 until count) {
                    qArr[i] = qArr[i] * (1f - mAmt) + morph[i] * mAmt
                }
            }
            if (ratioNorm > 0f) {
                val hi = (1f - ratioNorm * 0.85f).coerceIn(0.05f, 1f)
                for (i in 0 until count) {
                    qArr[i] = smoothstep(0f, hi, qArr[i])
                }
            } else {
                val lo = ((-ratioNorm) * 0.85f).coerceIn(0f, 0.95f)
                for (i in 0 until count) {
                    qArr[i] = smoothstep(lo, 1f, qArr[i])
                }
            }
        }

        // Matte Finesse Stage D: Black Clip & White Clip
        val bClip = (qual.blackClip / 100f).coerceIn(0f, 0.95f)
        val wClip = (qual.whiteClip / 100f).coerceIn(bClip + 0.02f, 1f)
        if (bClip > EPS || wClip < 1f - EPS) {
            for (i in 0 until count) {
                qArr[i] = ((qArr[i] - bClip) / (wClip - bClip)).coerceIn(0f, 1f)
            }
        }

        // Matte Finesse Stage E: Post-Filter
        if (allowSpatialOps && width >= 3 && height >= 3 && qual.postFilter > 0.1f) {
            val pr = safeRoundToInt(qual.postFilter * 0.2f, 1).coerceIn(1, 8)
            qArr = boxBlurSeparable(qArr, width, height, pr)
        }

        for (i in 0 until count) {
            var qv = if (qual.invert) 1f - qArr[i] else qArr[i]
            qv = (qv * node.qualifierKeyGain + node.qualifierKeyOffset).coerceIn(0f, 1f)
            qArr[i] = qv
        }
        qualMatte = qArr
    }

    // Precompute smooth closed Catmull-Rom / cubic Bezier subdivisions once per CURVE PowerWindow
    val preparedWindows: List<PowerWindowSpec> = if (hasWin) {
        allWindows.map { pw ->
            if (pw.shape == PowerWindowShape.CURVE && pw.points.size >= 3) {
                pw.copy(points = subdivideClosedCurveWindowPoints(pw.points, 10))
            } else {
                pw
            }
        }
    } else {
        emptyList()
    }

    val outKey = FloatArray(count)
    val invW = 1f / width.coerceAtLeast(1).toFloat()
    val invH = 1f / fullFrameHeight.coerceAtLeast(1).toFloat()

    for (i in 0 until count) {
        var m = conditionedInKey?.get(i) ?: 1f

        // Boolean Intersection with Qualifier
        if (qualMatte != null) {
            m *= qualMatte[i]
        }

        // Multi-PowerWindow Stack: Union for additive windows, Holdout Subtraction for Mask windows
        if (hasWin) {
            val pxNorm = ((i % width) + 0.5f) * invW
            val pyNorm = ((stripStartY + (i / width)) + 0.5f) * invH
            var winAcc = 0f
            var initializedAdditive = false
            for (pw in preparedWindows) {
                val wm = evalSinglePowerWindow(pxNorm, pyNorm, pw, width, fullFrameHeight)
                if (pw.isSubtractMask) {
                    if (!initializedAdditive) {
                        winAcc = 1f
                        initializedAdditive = true
                    }
                    winAcc *= (1f - wm)
                } else {
                    winAcc = if (!initializedAdditive) {
                        initializedAdditive = true
                        wm
                    } else {
                        max(winAcc, wm)
                    }
                }
            }
            m *= winAcc.coerceIn(0f, 1f)
        }

        var outM = m * node.keyOutputGain + node.keyOutputOffset
        if (node.keyOutputInvert) outM = 1f - outM
        outKey[i] = outM.coerceIn(0f, 1f)
    }
    return outKey
}

internal fun ColorGradingEngine.subdivideClosedCurveWindowPoints(
    pts: List<CurveControlPoint>,
    segmentsPerSpan: Int = 10
): List<CurveControlPoint> {
    val n = pts.size
    if (n < 3 || segmentsPerSpan <= 1) return pts
    val out = ArrayList<CurveControlPoint>(n * segmentsPerSpan)
    for (i in 0 until n) {
        val pPrev = pts[(i - 1 + n) % n]
        val p0 = pts[i]
        val p1 = pts[(i + 1) % n]
        val pNext = pts[(i + 2) % n]
        val hasOut = abs(p0.outTangentX) > EPS || abs(p0.outTangentY) > EPS
        val hasIn = abs(p1.inTangentX) > EPS || abs(p1.inTangentY) > EPS
        val c0x = if (hasOut) p0.x + p0.outTangentX else p0.x + (p1.x - pPrev.x) / 6f
        val c0y = if (hasOut) p0.y + p0.outTangentY else p0.y + (p1.y - pPrev.y) / 6f
        val c1x = if (hasIn) p1.x + p1.inTangentX else p1.x - (pNext.x - p0.x) / 6f
        val c1y = if (hasIn) p1.y + p1.inTangentY else p1.y - (pNext.y - p0.y) / 6f
        for (s in 0 until segmentsPerSpan) {
            val t = s.toFloat() / segmentsPerSpan.toFloat()
            val u = 1f - t
            val b0 = u * u * u
            val b1 = 3f * u * u * t
            val b2 = 3f * u * t * t
            val b3 = t * t * t
            out.add(
                CurveControlPoint(
                    x = b0 * p0.x + b1 * c0x + b2 * c1x + b3 * p1.x,
                    y = b0 * p0.y + b1 * c0y + b2 * c1y + b3 * p1.y
                )
            )
        }
    }
    return out
}

internal fun ColorGradingEngine.evalSinglePowerWindow(
    pxNorm: Float,
    pyNorm: Float,
    pw: PowerWindowSpec,
    width: Int = 1920,
    fullFrameHeight: Int = 1080
): Float {
    val panOff = pw.pan / 100f
    val tiltOff = -pw.tilt / 100f
    val winCx = pw.centerX + panOff
    val winCy = pw.centerY + tiltOff
    val rotRad = (-pw.rotate * PI.toFloat()) / 180f
    val cosW = cos(rotRad)
    val sinW = sin(rotRad)
    val frameAspect = width.coerceAtLeast(1).toFloat() / fullFrameHeight.coerceAtLeast(1).toFloat()
    val invFrameAspect = 1f / frameAspect.coerceAtLeast(1e-4f)
    val aspectRatioMod = (pw.aspect / 50f).coerceIn(0.1f, 4f)
    val pitchRad = (pw.pitch * PI.toFloat()) / 180f
    val yawRad = (pw.yaw * PI.toFloat()) / 180f
    val cosPitch = cos(pitchRad).coerceAtLeast(0.15f)
    val cosYaw = cos(yawRad).coerceAtLeast(0.15f)
    val rx = (pw.sizeX * aspectRatioMod * cosYaw).coerceAtLeast(0.005f)
    val ry = (pw.sizeY * cosPitch).coerceAtLeast(0.005f)
    val baseSoft = (pw.softness / 100f).coerceAtLeast(0.002f)
    val inSoft = if (pw.insideSoftness >= 0f) (pw.insideSoftness / 100f).coerceAtLeast(0.001f) else baseSoft
    val outSoft = if (pw.outsideSoftness >= 0f) (pw.outsideSoftness / 100f).coerceAtLeast(0.001f) else baseSoft
    val winOpacity = (pw.opacity / 100f).coerceIn(0f, 1f)

    val nx = pxNorm - winCx
    val ny = pyNorm - winCy
    // Aspect-corrected pixel-space rotation matching ColorPageScreen's Canvas rotate(pw.rotate, pivot = Offset(cx, cy))
    val rawLx = nx * cosW - (ny * invFrameAspect) * sinW
    val rawLy = (nx * frameAspect) * sinW + ny * cosW
    val persp = if (abs(pw.pitch) > EPS || abs(pw.yaw) > EPS) {
        (1f + sin(pitchRad) * (rawLy / ry.coerceAtLeast(0.05f)) * 0.22f + sin(yawRad) * (rawLx / rx.coerceAtLeast(0.05f)) * 0.22f)
            .coerceAtLeast(0.25f)
    } else {
        1f
    }
    val lx = rawLx / persp
    val ly = rawLy / persp

    var wm = when (pw.shape) {
        PowerWindowShape.CIRCLE -> {
            val hasDirectionalSoft = pw.softEdge1 >= 0f || pw.softEdge2 >= 0f || pw.softEdge3 >= 0f || pw.softEdge4 >= 0f
            val effOutSoft = if (hasDirectionalSoft) {
                val softY = if (ly < 0f) {
                    if (pw.softEdge1 >= 0f) (pw.softEdge1 / 100f).coerceAtLeast(0.001f) else outSoft
                } else {
                    if (pw.softEdge2 >= 0f) (pw.softEdge2 / 100f).coerceAtLeast(0.001f) else outSoft
                }
                val softX = if (lx < 0f) {
                    if (pw.softEdge3 >= 0f) (pw.softEdge3 / 100f).coerceAtLeast(0.001f) else outSoft
                } else {
                    if (pw.softEdge4 >= 0f) (pw.softEdge4 / 100f).coerceAtLeast(0.001f) else outSoft
                }
                val ax = abs(lx / rx)
                val ay = abs(ly / ry)
                val sumA = (ax + ay).coerceAtLeast(1e-4f)
                (softX * ax + softY * ay) / sumA
            } else {
                outSoft
            }
            val d = hypot(lx / rx, ly / ry)
            1f - smoothstep(1f - inSoft, 1f + effOutSoft, d)
        }
        PowerWindowShape.LINEAR -> {
            val hasDirectionalSoft = pw.softEdge1 >= 0f || pw.softEdge2 >= 0f || pw.softEdge3 >= 0f || pw.softEdge4 >= 0f
            if (hasDirectionalSoft) {
                val sTop = if (pw.softEdge1 >= 0f) (pw.softEdge1 / 100f).coerceAtLeast(0.001f) else outSoft
                val sBot = if (pw.softEdge2 >= 0f) (pw.softEdge2 / 100f).coerceAtLeast(0.001f) else outSoft
                val sLeft = if (pw.softEdge3 >= 0f) (pw.softEdge3 / 100f).coerceAtLeast(0.001f) else outSoft
                val sRight = if (pw.softEdge4 >= 0f) (pw.softEdge4 / 100f).coerceAtLeast(0.001f) else outSoft
                val ux = lx / rx
                val uy = ly / ry
                val mx = if (ux < 0f) 1f - smoothstep(1f - inSoft, 1f + sLeft, -ux)
                else 1f - smoothstep(1f - inSoft, 1f + sRight, ux)
                val my = if (uy < 0f) 1f - smoothstep(1f - inSoft, 1f + sTop, -uy)
                else 1f - smoothstep(1f - inSoft, 1f + sBot, uy)
                mx * my
            } else {
                val d = max(abs(lx / rx), abs(ly / ry))
                1f - smoothstep(1f - inSoft, 1f + outSoft, d)
            }
        }
        PowerWindowShape.POLYGON,
        PowerWindowShape.CURVE -> {
            if (pw.points.size >= 3) {
                // Transform pixel into normalized polygon coordinate space around (centerX, centerY)
                val tx = pw.centerX + lx
                val ty = pw.centerY + ly
                evalCustomPolygonWindow(tx, ty, pw.points, inSoft * 0.35f, outSoft * 0.35f)
            } else {
                val ax = abs(lx / rx)
                val ay = abs(ly / ry)
                val d = max(max(ax, ay), (ax + ay) * 0.76f)
                1f - smoothstep(1f - inSoft, 1f + outSoft, d)
            }
        }
        PowerWindowShape.GRADIENT -> {
            val gInSoft = if (pw.softEdge1 >= 0f) (pw.softEdge1 / 100f).coerceAtLeast(0.001f) else inSoft
            val gOutSoft = if (pw.softEdge2 >= 0f) (pw.softEdge2 / 100f).coerceAtLeast(0.001f) else outSoft
            val proj = (lx / rx) * 0.5f + 0.5f
            1f - smoothstep(0.5f - gInSoft * 2f, 0.5f + gOutSoft * 2f, proj)
        }
    }
    if (pw.invert) wm = 1f - wm
    wm = 1f - winOpacity + winOpacity * wm
    return wm.coerceIn(0f, 1f)
}

/**
 * Signed-distance 2D polygon feathering for custom `Polygon` / `Curve` Power Windows.
 *
 * レイキャスティング内外判定と線分最短距離に基づくカスタム多角形/曲線ウィンドウの符号付き距離 (SDF) フェザリング。
 */
internal fun ColorGradingEngine.evalCustomPolygonWindow(
    px: Float,
    py: Float,
    pts: List<CurveControlPoint>,
    inSoft: Float,
    outSoft: Float
): Float {
    var inside = false
    var minDistSq = Float.MAX_VALUE
    val n = pts.size
    var j = n - 1
    for (i in 0 until n) {
        val xi = pts[i].x; val yi = pts[i].y
        val xj = pts[j].x; val yj = pts[j].y
        if (((yi > py) != (yj > py)) && (px < (xj - xi) * (py - yi) / ((yj - yi).let { if (abs(it) < 1e-6f) 1e-6f else it }) + xi)) {
            inside = !inside
        }
        val vx = xj - xi; val vy = yj - yi
        val lenSq = vx * vx + vy * vy
        val t = if (lenSq > 1e-8f) (((px - xi) * vx + (py - yi) * vy) / lenSq).coerceIn(0f, 1f) else 0f
        val projX = xi + t * vx
        val projY = yi + t * vy
        val dSq = (px - projX) * (px - projX) + (py - projY) * (py - projY)
        if (dSq < minDistSq) minDistSq = dSq
        j = i
    }
    val dist = sqrt(minDistSq)
    // Signed distance: negative inside polygon, positive outside polygon
    val signedDist = if (inside) -dist else dist
    return 1f - smoothstep(-inSoft.coerceAtLeast(1e-4f), outSoft.coerceAtLeast(1e-4f), signedDist)
}

internal fun ColorGradingEngine.erode3x3Matte(src: FloatArray, width: Int, height: Int): FloatArray {
    val out = FloatArray(width * height)
    for (y in 0 until height) {
        val y0 = max(0, y - 1); val y2 = min(height - 1, y + 1)
        for (x in 0 until width) {
            val x0 = max(0, x - 1); val x2 = min(width - 1, x + 1)
            var minV = 1f
            for (ny in y0..y2) {
                val row = ny * width
                for (nx in x0..x2) {
                    val v = src[row + nx]
                    if (v < minV) minV = v
                }
            }
            out[y * width + x] = minV
        }
    }
    return out
}

internal fun ColorGradingEngine.dilate3x3Matte(src: FloatArray, width: Int, height: Int): FloatArray {
    val out = FloatArray(width * height)
    for (y in 0 until height) {
        val y0 = max(0, y - 1); val y2 = min(height - 1, y + 1)
        for (x in 0 until width) {
            val x0 = max(0, x - 1); val x2 = min(width - 1, x + 1)
            var maxV = 0f
            for (ny in y0..y2) {
                val row = ny * width
                for (nx in x0..x2) {
                    val v = src[row + nx]
                    if (v > maxV) maxV = v
                }
            }
            out[y * width + x] = maxV
        }
    }
    return out
}

internal fun ColorGradingEngine.median3x3Matte(src: FloatArray, width: Int, height: Int, mix: Float): FloatArray {
    val out = FloatArray(width * height)
    val win = FloatArray(9)
    for (y in 0 until height) {
        val y0 = max(0, y - 1); val y2 = min(height - 1, y + 1)
        for (x in 0 until width) {
            val x0 = max(0, x - 1); val x2 = min(width - 1, x + 1)
            var k = 0
            for (ny in y0..y2) {
                for (nx in x0..x2) {
                    win[k++] = src[ny * width + nx]
                }
            }
            win.sort(0, k)
            val med = win[k / 2]
            val idx = y * width + x
            out[idx] = src[idx] * (1f - mix) + med * mix
        }
    }
    return out
}

/**
 * Evaluates all 4 Qualifier Modes (`HSL`, `RGB`, `LUM`, `3D` Swatches).
 *
 * 全4種のクオリファイアモード（`HSL` 色相/彩度/輝度・`RGB`・`LUM`・3次元ユークリッド距離スウォッチ `3D`）のマット値を算出します。
 */
internal fun ColorGradingEngine.evalQualifierPixel(r: Float, g: Float, b: Float, q: HslQualifierSpec): Float {
    return when (q.mode) {
        QualifierMode.HSL -> {
            val hsl = rgbToHslDeg(r, g, b)
            val hue = hsl[0]
            val sat = hsl[1] * 100f
            val lum = (LUMA_R * r + LUMA_G * g + LUMA_B * b).coerceIn(0f, 1f) * 100f

            val mH = if (!q.hueEnabled) 1f else {
                val dHue = angularDistanceDeg(hue, q.hueCenter)
                val halfW = q.hueWidth * 0.5f
                val signedDelta = ((hue - q.hueCenter + 540f) % 360f) - 180f
                val symScale = if (signedDelta >= 0f) (1f + q.hueSymmetry * 0.01f).coerceAtLeast(0.1f) else (1f - q.hueSymmetry * 0.01f).coerceAtLeast(0.1f)
                val hSoft = (q.hueSoftness * symScale).coerceAtLeast(0.5f)
                1f - smoothstep(halfW, halfW + hSoft, dHue)
            }
            val mS = if (!q.satEnabled) 1f else {
                val sLowSoft = (if (q.satLowSoft >= 0f) q.satLowSoft else q.satSoftness).coerceAtLeast(0.5f)
                val sHighSoft = (if (q.satHighSoft >= 0f) q.satHighSoft else q.satSoftness).coerceAtLeast(0.5f)
                smoothstep(q.satLow - sLowSoft, q.satLow, sat) *
                    (1f - smoothstep(q.satHigh, q.satHigh + sHighSoft, sat))
            }
            val mL = if (!q.lumEnabled) 1f else {
                val lLowSoft = (if (q.lumLowSoft >= 0f) q.lumLowSoft else q.lumSoftness).coerceAtLeast(0.5f)
                val lHighSoft = (if (q.lumHighSoft >= 0f) q.lumHighSoft else q.lumSoftness).coerceAtLeast(0.5f)
                smoothstep(q.lumLow - lLowSoft, q.lumLow, lum) *
                    (1f - smoothstep(q.lumHigh, q.lumHigh + lHighSoft, lum))
            }
            (mH * mS * mL).coerceIn(0f, 1f)
        }
        QualifierMode.RGB -> {
            val r100 = r.coerceIn(0f, 1f) * 100f
            val g100 = g.coerceIn(0f, 1f) * 100f
            val b100 = b.coerceIn(0f, 1f) * 100f
            val rs = q.redSoft.coerceAtLeast(0.5f)
            val gs = q.greenSoft.coerceAtLeast(0.5f)
            val bs = q.blueSoft.coerceAtLeast(0.5f)
            val mR = smoothstep(q.redLow - rs, q.redLow, r100) * (1f - smoothstep(q.redHigh, q.redHigh + rs, r100))
            val mG = smoothstep(q.greenLow - gs, q.greenLow, g100) * (1f - smoothstep(q.greenHigh, q.greenHigh + gs, g100))
            val mB = smoothstep(q.blueLow - bs, q.blueLow, b100) * (1f - smoothstep(q.blueHigh, q.blueHigh + bs, b100))
            (mR * mG * mB).coerceIn(0f, 1f)
        }
        QualifierMode.LUM -> {
            val lum = (LUMA_R * r + LUMA_G * g + LUMA_B * b).coerceIn(0f, 1f) * 100f
            val lLowSoft = (if (q.lumLowSoft >= 0f) q.lumLowSoft else q.lumSoftness).coerceAtLeast(0.5f)
            val lHighSoft = (if (q.lumHighSoft >= 0f) q.lumHighSoft else q.lumSoftness).coerceAtLeast(0.5f)
            (smoothstep(q.lumLow - lLowSoft, q.lumLow, lum) *
                (1f - smoothstep(q.lumHigh, q.lumHigh + lHighSoft, lum))).coerceIn(0f, 1f)
        }
        QualifierMode.THREE_D -> {
            if (q.swatches3D.isEmpty()) {
                // Fallback to HSL if no 3D stroke swatches sampled yet
                evalQualifierPixel(r, g, b, q.copy(mode = QualifierMode.HSL))
            } else {
                var inc = 0f
                var hasInclude = false
                for (sw in q.swatches3D) {
                    if (!sw.isSubtract) {
                        hasInclude = true
                        val dist = sqrt((r - sw.r) * (r - sw.r) + (g - sw.g) * (g - sw.g) + (b - sw.b) * (b - sw.b))
                        val w = 1f - smoothstep(sw.radius, sw.radius + sw.softness.coerceAtLeast(0.01f), dist)
                        if (w > inc) inc = w
                    }
                }
                var matte = if (hasInclude) inc else 1f
                for (sw in q.swatches3D) {
                    if (sw.isSubtract) {
                        val dist = sqrt((r - sw.r) * (r - sw.r) + (g - sw.g) * (g - sw.g) + (b - sw.b) * (b - sw.b))
                        val ex = 1f - smoothstep(sw.radius, sw.radius + sw.softness.coerceAtLeast(0.01f), dist)
                        matte *= (1f - ex)
                    }
                }
                matte.coerceIn(0f, 1f)
            }
        }
    }
}

internal fun ColorGradingEngine.resolveNodeLut(node: ColorNode, customLuts: Map<String, CubeLut3D>): CubeLut3D? {
    val candidates = listOf(node.lutPathOrBuiltInId.trim(), node.lutName.trim()).filter { it.isNotEmpty() }
    if (candidates.isEmpty()) return null
    for (key in candidates) {
        customLuts[key]?.let { return it }
        BuiltInLuts.find(key)?.let { return it }
        customLuts.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.let { return it }
    }
    return null
}

// =========================================================================
// COMPOSITE MODES & MATH UTILITIES
// コンポジット合成ブレンドモードおよびバイリニア補間・HSL数学ユーティリティ
// =========================================================================

internal fun ColorGradingEngine.evalCompositeChannel(
    b: Float,
    f: Float,
    br: Float, bg: Float, bb: Float,
    fr: Float, fg: Float, fb: Float,
    channel: Int,
    mode: CompositeMode
): Float {
    return when (mode) {
        CompositeMode.NORMAL, CompositeMode.FOREGROUND -> f
        CompositeMode.ADD, CompositeMode.LINEAR_DODGE -> b + f
        CompositeMode.SUBTRACT -> b - f
        CompositeMode.DIFFERENCE -> abs(f - b)
        CompositeMode.MULTIPLY -> b * f
        CompositeMode.SCREEN -> 1f - (1f - b) * (1f - f)
        CompositeMode.OVERLAY -> if (b < 0.5f) 2f * b * f else 1f - 2f * (1f - b) * (1f - f)
        CompositeMode.HARD_LIGHT -> if (f < 0.5f) 2f * b * f else 1f - 2f * (1f - b) * (1f - f)
        CompositeMode.SOFT_LIGHT -> (1f - 2f * f) * b * b + 2f * f * b
        CompositeMode.DARKEN -> min(b, f)
        CompositeMode.LIGHTEN -> max(b, f)
        CompositeMode.COLOR_DODGE -> if (f >= 1f - EPS) 1f else (b / (1f - f)).coerceAtMost(1f)
        CompositeMode.COLOR_BURN -> if (f <= EPS) 0f else 1f - ((1f - b) / f).coerceAtMost(1f)
        CompositeMode.EXCLUSION -> b + f - 2f * b * f
        CompositeMode.DIVIDE -> if (abs(f) <= EPS) b else b / f
        CompositeMode.LINEAR_BURN -> b + f - 1f
        CompositeMode.LINEAR_LIGHT -> b + 2f * f - 1f
        CompositeMode.VIVID_LIGHT -> if (f < 0.5f) {
            if (f <= EPS) 0f else 1f - (1f - b) / (2f * f)
        } else {
            if (f >= 1f - EPS) 1f else b / (2f * (1f - f))
        }
        CompositeMode.PIN_LIGHT -> if (f < 0.5f) min(b, 2f * f) else max(b, 2f * f - 1f)
        CompositeMode.HARD_MIX -> if (b + f >= 1f) 1f else 0f
        CompositeMode.LIGHTER_COLOR -> {
            val lumB = LUMA_R * br + LUMA_G * bg + LUMA_B * bb
            val lumF = LUMA_R * fr + LUMA_G * fg + LUMA_B * fb
            if (lumF > lumB) f else b
        }
        CompositeMode.DARKER_COLOR -> {
            val lumB = LUMA_R * br + LUMA_G * bg + LUMA_B * bb
            val lumF = LUMA_R * fr + LUMA_G * fg + LUMA_B * fb
            if (lumF < lumB) f else b
        }
        CompositeMode.LUM -> {
            val lumB = LUMA_R * br + LUMA_G * bg + LUMA_B * bb
            val lumF = LUMA_R * fr + LUMA_G * fg + LUMA_B * fb
            b + (lumF - lumB)
        }
        CompositeMode.INVERTED_LUM -> {
            val lumB = LUMA_R * br + LUMA_G * bg + LUMA_B * bb
            val lumF = 1f - (LUMA_R * fr + LUMA_G * fg + LUMA_B * fb)
            b + (lumF - lumB)
        }
        CompositeMode.COLORIZE -> {
            val lumB = LUMA_R * br + LUMA_G * bg + LUMA_B * bb
            val lumF = LUMA_R * fr + LUMA_G * fg + LUMA_B * fb
            f + (lumB - lumF)
        }
        CompositeMode.HUE,
        CompositeMode.SATURATE,
        CompositeMode.LUMA_MASK,
        CompositeMode.ALPHA,
        CompositeMode.INVERTED_ALPHA -> {
            val lumF = (LUMA_R * fr + LUMA_G * fg + LUMA_B * fb).coerceIn(0f, 1f)
            when (mode) {
                CompositeMode.LUMA_MASK, CompositeMode.ALPHA -> b * lumF
                CompositeMode.INVERTED_ALPHA -> b * (1f - lumF)
                CompositeMode.SATURATE -> {
                    val satF = (maxOf(fr, fg, fb) - minOf(fr, fg, fb)).coerceAtLeast(0f)
                    val lumB = LUMA_R * br + LUMA_G * bg + LUMA_B * bb
                    lumB + (b - lumB) * (1f + satF)
                }
                else -> {
                    // HUE: adopt foreground hue angle while keeping background luma & chroma magnitude
                    val lumB = LUMA_R * br + LUMA_G * bg + LUMA_B * bb
                    val cbB = (bb - lumB) / 1.8556f; val crB = (br - lumB) / 1.5748f
                    val magB = hypot(cbB, crB)
                    val lumFg = LUMA_R * fr + LUMA_G * fg + LUMA_B * fb
                    val cbF = (fb - lumFg) / 1.8556f; val crF = (fr - lumFg) / 1.5748f
                    val angF = atan2(crF, cbF)
                    val nCb = cos(angF) * magB
                    val nCr = sin(angF) * magB
                    val outR = lumB + 1.5748f * nCr
                    val outB = lumB + 1.8556f * nCb
                    val outG = (lumB - LUMA_R * outR - LUMA_B * outB) / LUMA_G
                    when (channel) {
                        0 -> outR
                        1 -> outG
                        else -> outB
                    }
                }
            }
        }
    }
}

internal fun ColorGradingEngine.sampleBilinearImpl(plane: FloatArray, width: Int, height: Int, sx: Float, sy: Float): Float {
    val cx = sx.coerceIn(0f, (width - 1).toFloat())
    val cy = sy.coerceIn(0f, (height - 1).toFloat())
    val x0 = cx.toInt().coerceIn(0, width - 1)
    val y0 = cy.toInt().coerceIn(0, height - 1)
    val x1 = (x0 + 1).coerceAtMost(width - 1)
    val y1 = (y0 + 1).coerceAtMost(height - 1)
    val fx = cx - x0
    val fy = cy - y0
    val v00 = plane[y0 * width + x0]
    val v10 = plane[y0 * width + x1]
    val v01 = plane[y1 * width + x0]
    val v11 = plane[y1 * width + x1]
    val top = v00 * (1f - fx) + v10 * fx
    val bot = v01 * (1f - fx) + v11 * fx
    return top * (1f - fy) + bot * fy
}

internal fun ColorGradingEngine.smoothstepImpl(edge0: Float, edge1: Float, x: Float): Float {
    val span = edge1 - edge0
    if (abs(span) < 1e-6f) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / span).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun ColorGradingEngine.angularDistanceDegImpl(a: Float, b: Float): Float {
    val d = abs((a - b) % 360f)
    return if (d > 180f) 360f - d else d
}

/**
 * Returns `[hueDeg (0..360), sat (0..1), light (0..1)]`.
 */
internal fun ColorGradingEngine.rgbToHslDegImpl(rIn: Float, gIn: Float, bIn: Float): FloatArray {
    val r = rIn.coerceIn(0f, 1f)
    val g = gIn.coerceIn(0f, 1f)
    val b = bIn.coerceIn(0f, 1f)
    val maxC = maxOf(r, g, b)
    val minC = minOf(r, g, b)
    val delta = maxC - minC
    val l = 0.5f * (maxC + minC)
    if (delta < 1e-6f) return floatArrayOf(0f, 0f, l)
    val s = delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-5f)
    var h = when (maxC) {
        r -> 60f * (((g - b) / delta) % 6f)
        g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    if (h < 0f) h += 360f
    return floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}
