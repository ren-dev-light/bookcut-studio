package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.model.AscCdlSpec
import io.github.bookcut.studio.core.model.ColorGroup
import io.github.bookcut.studio.core.model.ColorKeyframeSnapshot
import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.ColorNodeType
import io.github.bookcut.studio.core.model.ColorScienceMode
import io.github.bookcut.studio.core.model.ColorSizingSpec
import io.github.bookcut.studio.core.model.ColorSliceVector
import io.github.bookcut.studio.core.model.ColorTrackerSpec
import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.GamutMappingMethod
import io.github.bookcut.studio.core.model.HdrPaletteSpec
import io.github.bookcut.studio.core.model.HdrZoneSpec
import io.github.bookcut.studio.core.model.HslQualifierSpec
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.PhotoGradeVersion
import io.github.bookcut.studio.core.model.PhotoPrimaryAdjustments
import io.github.bookcut.studio.core.model.PowerWindowSpec
import io.github.bookcut.studio.core.model.ResolveColorSpace
import io.github.bookcut.studio.core.model.ResolveGammaCurve
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.ToneMappingMethod
import io.github.bookcut.studio.core.model.WarperMeshPoint
import io.github.bookcut.studio.core.state.ColorNodeStackLevel
import io.github.bookcut.studio.core.state.HighlightViewMode
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * BookCut Studio 32-Bit Floating-Point YRGB Color Grading & Photo Grading Core Engine (`engine/color`).
 *
 * Orchestrates multi-threaded strip-chunked node graph evaluation, multi-level clip grading
 * (`Input Sizing -> IDT -> Group Pre-Clip -> Clip/Remote Grade -> Group Post-Clip -> Timeline -> ODT`),
 * identity fast-paths, and dynamic/static keyframe graph interpolation ([ColorGradingEngine.lerpColorNodeGraph]).
 * Sibling files in `engine/color` implement automated matching & Photo Page pipelines
 * (`ColorAutoMatchAndPhotoPipeline.kt`), DAG mixer topology & 26-step corrector order
 * (`ColorGraphAndCorrectorEval.kt`), primary/HDR/curve/warper/FX kernels
 * (`ColorPrimaryCurvesAndFxKernels.kt`), and PowerWindows/Qualifiers/composite math
 * (`ColorWindowsQualifiersAndMath.kt`).
 *
 * Key pipeline invariants:
 * - Disconnected node invariant: ANY orphan node disables the entire clip grade.
 * - Exact 26-step intra-node pipeline order.
 * - Exact unity defaults: Pivot = `0.435`, Offset = `25.00`, Hue = `50.00`, Saturation = `50.00`,
 *   Lum Mix = `100.00`, Blur Radius = `0.50` (`<0.50` sharpens, `>0.50` blurs), RAW Sharpness = `10.0`.
 * - Photo Page <-> Color Node 1 `1:1` bidirectional sync.
 *
 * BookCut Studio 32bit浮動小数点 YRGB カラーグレーディング＆フォト現像コアエンジン (`engine/color`)。
 * マルチスレッド・ストリップ分割評価、マルチレベル・クリップパイプライン
 * （入力サイジング → カメラIDT → グループPre-Clip → クリップ/リモートグレード → グループPost-Clip → タイムライン → ODT）、
 * 単位変換（アイデンティティ）高速判定、およびダイナミック/スタティック・キーフレーム補間を統括します。
 * - 未接続ノード不変条件：グラフ内に孤立ノードが1つでも存在する場合、グレード全体を自動的にバイパスします。
 * - 厳密なユニティ基準値：Pivot = `0.435`、Offset = `25.00`、Hue = `50.00`、Saturation = `50.00`、
 *   Lum Mix = `100.00`、Blur Radius = `0.50`（`0.50`未満でシャープ、`0.50`超でブラー）、RAW Sharpness = `10.0`。
 */
object ColorGradingEngine {

    internal const val LUMA_R = 0.2126f
    internal const val LUMA_G = 0.7152f
    internal const val LUMA_B = 0.0722f
    internal const val EPS = 1e-5f
    internal const val PARALLEL_MIN_PIXELS = 96_000
    internal const val STRIP_THRESHOLD_PIXELS = 2_300_000
    internal const val STRIP_HEIGHT_ROWS = 270
    internal val EMPTY_FLOAT_ARRAY = FloatArray(0)

    internal val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
    internal val parallelColorPool = Executors.newFixedThreadPool((workerCount - 1).coerceAtLeast(1)) { r ->
        Thread(r, "ResolveColorYrgbWorker").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    internal inline fun runParallelPixelChunks(
        count: Int,
        crossinline chunkWork: (startIdx: Int, endIdx: Int) -> Unit
    ) {
        if (count < PARALLEL_MIN_PIXELS || workerCount <= 1) {
            chunkWork(0, count)
            return
        }
        val chunks = min(workerCount, (count + 32_767) / 32_768).coerceAtLeast(1)
        if (chunks <= 1) {
            chunkWork(0, count)
            return
        }
        val step = (count + chunks - 1) / chunks
        val futures = ArrayList<Future<*>>(chunks - 1)
        for (c in 1 until chunks) {
            val s = c * step
            if (s >= count) break
            val e = min(count, s + step)
            futures.add(parallelColorPool.submit { chunkWork(s, e) })
        }
        // Run chunk 0 on the calling thread while worker threads process chunks 1..N-1 in parallel
        chunkWork(0, min(count, step))
        for (f in futures) {
            f.get()
        }
    }

    internal class NodeEvalOutput(
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val baseR: FloatArray,
        val baseG: FloatArray,
        val baseB: FloatArray,
        val key: FloatArray
    )

    /**
     * Evaluates [graph] across [sourcePixels] (`ARGB_8888`, [width] x [height]) in uncompressed
     * 32-bit float YRGB space.
     *
     * `ARGB_8888` フレームバッファに対して非圧縮 32bit 浮動小数点 YRGB 空間でノードグラフ [graph] を評価します。
     * 大解像度フレームで空間近傍フィルタを含まない場合は `270` 行単位の省メモリストリップ並列評価を自動選択します。
     */
    fun evaluateNodeGraph(
        sourcePixels: IntArray,
        width: Int,
        height: Int,
        graph: ColorNodeGraph,
        customLuts: Map<String, CubeLut3D> = emptyMap(),
        highlightMatteNodeId: String? = null,
        highlightMode: HighlightViewMode = HighlightViewMode.COLOR,
        timelineColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
        timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
        sharedNodes: Map<String, ColorNode> = emptyMap(),
        lut3dInterpolation: String = "Tetrahedral",
        localClipFrame: Long = 0L,
        captureCleanNodeInputId: String? = null,
        capturedCleanNodeInputOut: MutableMap<String, IntArray>? = null,
        capturePerNodeOutputs: MutableMap<String, IntArray>? = null
    ): IntArray = evaluateNodeGraphWithHighlightOdt(
        sourcePixels = sourcePixels,
        width = width,
        height = height,
        graph = graph,
        customLuts = customLuts,
        highlightMatteNodeId = highlightMatteNodeId,
        highlightMode = highlightMode,
        timelineColorSpace = timelineColorSpace,
        timelineGamma = timelineGamma,
        sharedNodes = sharedNodes,
        lut3dInterpolation = lut3dInterpolation,
        localClipFrame = localClipFrame,
        captureCleanNodeInputId = captureCleanNodeInputId,
        capturedCleanNodeInputOut = capturedCleanNodeInputOut,
        capturePerNodeOutputs = capturePerNodeOutputs
    )

    internal fun evaluateNodeGraphWithHighlightOdt(
        sourcePixels: IntArray,
        width: Int,
        height: Int,
        graph: ColorNodeGraph,
        customLuts: Map<String, CubeLut3D> = emptyMap(),
        highlightMatteNodeId: String? = null,
        highlightMode: HighlightViewMode = HighlightViewMode.COLOR,
        timelineColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
        timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
        sharedNodes: Map<String, ColorNode> = emptyMap(),
        lut3dInterpolation: String = "Tetrahedral",
        localClipFrame: Long = 0L,
        captureCleanNodeInputId: String? = null,
        capturedCleanNodeInputOut: MutableMap<String, IntArray>? = null,
        capturePerNodeOutputs: MutableMap<String, IntArray>? = null,
        highlightOdtOutSpace: ResolveColorSpace? = null,
        highlightOdtOutGamma: ResolveGammaCurve? = null,
        highlightOdtMaxInNits: Float = 1000f,
        highlightOdtMaxOutNits: Float = 100f
    ): IntArray {
        if (sourcePixels.isEmpty() || width <= 0 || height <= 0) {
            return sourcePixels.copyOf()
        }
        // Disconnected node invariant: bypass flag, empty graph, or ANY disconnected node disables entire grade!
        if (graph.bypassAllGrades || graph.nodes.isEmpty() || graph.hasDisconnectedNode()) {
            val passthrough = sourcePixels.copyOf()
            if (captureCleanNodeInputId != null && capturedCleanNodeInputOut != null &&
                graph.nodes.any { it.id == captureCleanNodeInputId }
            ) {
                capturedCleanNodeInputOut[captureCleanNodeInputId] = passthrough.copyOf()
            }
            if (capturePerNodeOutputs != null) {
                for (n in graph.nodes) {
                    capturePerNodeOutputs[n.id] = passthrough.copyOf()
                }
            }
            return passthrough
        }

        val count = min(sourcePixels.size, width * height)
        val effectiveGraph = if (sharedNodes.isEmpty()) {
            graph
        } else {
            graph.copy(
                nodes = graph.nodes.map { n ->
                    val shared = n.sharedNodeId?.let { sharedNodes[it] }
                    if (shared != null) {
                        shared.copy(
                            id = n.id,
                            nodeNumber = n.nodeNumber,
                            gridX = n.gridX,
                            gridY = n.gridY,
                            enabled = n.enabled,
                            sharedNodeId = n.sharedNodeId
                        )
                    } else n
                }
            )
        }

        val inv255 = 1f / 255f
        val needCapture = captureCleanNodeInputId != null || capturePerNodeOutputs != null
        val canEvaluateInStrips = !needCapture &&
            count > STRIP_THRESHOLD_PIXELS &&
            width > 0 &&
            height > STRIP_HEIGHT_ROWS &&
            count == width * height &&
            effectiveGraph.nodes.none { nodeUsesSpatialNeighborhood(it) }

        if (canEvaluateInStrips) {
            val outPixels = sourcePixels.copyOf()
            val maxStripPixels = width * STRIP_HEIGHT_ROWS
            val sharedStripR = FloatArray(maxStripPixels)
            val sharedStripG = FloatArray(maxStripPixels)
            val sharedStripB = FloatArray(maxStripPixels)

            var y0 = 0
            while (y0 < height) {
                val stripH = min(STRIP_HEIGHT_ROWS, height - y0)
                val stripCount = width * stripH
                val pixelOffset = y0 * width
                val stripR = if (stripCount == maxStripPixels) sharedStripR else FloatArray(stripCount)
                val stripG = if (stripCount == maxStripPixels) sharedStripG else FloatArray(stripCount)
                val stripB = if (stripCount == maxStripPixels) sharedStripB else FloatArray(stripCount)

                runParallelPixelChunks(stripCount) { startIdx, endIdx ->
                    for (i in startIdx until endIdx) {
                        val argb = sourcePixels[pixelOffset + i]
                        stripR[i] = ((argb ushr 16) and 0xFF) * inv255
                        stripG[i] = ((argb ushr 8) and 0xFF) * inv255
                        stripB[i] = (argb and 0xFF) * inv255
                    }
                }

                val stripOutPlanes = evaluateGraphInternal(
                    srcR = stripR,
                    srcG = stripG,
                    srcB = stripB,
                    width = width,
                    height = stripH,
                    count = stripCount,
                    graph = effectiveGraph,
                    customLuts = customLuts,
                    allowSpatialOps = true,
                    highlightMatteNodeId = highlightMatteNodeId,
                    highlightMode = highlightMode,
                    timelineColorSpace = timelineColorSpace,
                    timelineGamma = timelineGamma,
                    lut3dInterpolation = lut3dInterpolation,
                    localClipFrame = localClipFrame,
                    fullFrameHeight = height,
                    stripStartY = y0,
                    highlightOdtOutSpace = highlightOdtOutSpace,
                    highlightOdtOutGamma = highlightOdtOutGamma,
                    highlightOdtMaxInNits = highlightOdtMaxInNits,
                    highlightOdtMaxOutNits = highlightOdtMaxOutNits
                )

                val outR = stripOutPlanes[0]
                val outG = stripOutPlanes[1]
                val outB = stripOutPlanes[2]
                val outAlpha = if (stripOutPlanes.size >= 4) stripOutPlanes[3] else null
                runParallelPixelChunks(stripCount) { startIdx, endIdx ->
                    for (i in startIdx until endIdx) {
                        val dstIdx = pixelOffset + i
                        val aBits = if (outAlpha != null) {
                            val aOrig = (sourcePixels[dstIdx] ushr 24) and 0xFF
                            val aMod = (aOrig * outAlpha[i].coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
                            aMod shl 24
                        } else {
                            sourcePixels[dstIdx] and -0x1000000
                        }
                        val ri = safeRoundToByte(outR[i])
                        val gi = safeRoundToByte(outG[i])
                        val bi = safeRoundToByte(outB[i])
                        outPixels[dstIdx] = aBits or (ri shl 16) or (gi shl 8) or bi
                    }
                }
                y0 += STRIP_HEIGHT_ROWS
            }
            return outPixels
        }

        val srcR = FloatArray(count)
        val srcG = FloatArray(count)
        val srcB = FloatArray(count)

        runParallelPixelChunks(count) { startIdx, endIdx ->
            for (i in startIdx until endIdx) {
                val argb = sourcePixels[i]
                srcR[i] = ((argb ushr 16) and 0xFF) * inv255
                srcG[i] = ((argb ushr 8) and 0xFF) * inv255
                srcB[i] = (argb and 0xFF) * inv255
            }
        }

        val outPlanes = evaluateGraphInternal(
            srcR = srcR,
            srcG = srcG,
            srcB = srcB,
            width = width,
            height = height,
            count = count,
            graph = effectiveGraph,
            customLuts = customLuts,
            allowSpatialOps = true,
            highlightMatteNodeId = highlightMatteNodeId,
            highlightMode = highlightMode,
            timelineColorSpace = timelineColorSpace,
            timelineGamma = timelineGamma,
            lut3dInterpolation = lut3dInterpolation,
            localClipFrame = localClipFrame,
            fullFrameHeight = height,
            stripStartY = 0,
            sourceAlphaReference = sourcePixels,
            captureCleanNodeInputId = captureCleanNodeInputId,
            capturedCleanNodeInputOut = capturedCleanNodeInputOut,
            capturePerNodeOutputs = capturePerNodeOutputs,
            highlightOdtOutSpace = highlightOdtOutSpace,
            highlightOdtOutGamma = highlightOdtOutGamma,
            highlightOdtMaxInNits = highlightOdtMaxInNits,
            highlightOdtMaxOutNits = highlightOdtMaxOutNits
        )

        val outPixels = sourcePixels.copyOf()
        val outR = outPlanes[0]
        val outG = outPlanes[1]
        val outB = outPlanes[2]
        val outAlpha = if (outPlanes.size >= 4) outPlanes[3] else null
        runParallelPixelChunks(count) { startIdx, endIdx ->
            for (i in startIdx until endIdx) {
                val aBits = if (outAlpha != null) {
                    val aOrig = (sourcePixels[i] ushr 24) and 0xFF
                    val aMod = (aOrig * outAlpha[i].coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
                    aMod shl 24
                } else {
                    sourcePixels[i] and -0x1000000
                }
                val ri = safeRoundToByte(outR[i])
                val gi = safeRoundToByte(outG[i])
                val bi = safeRoundToByte(outB[i])
                outPixels[i] = aBits or (ri shl 16) or (gi shl 8) or bi
            }
        }
        return outPixels
    }

    internal fun nodeUsesSpatialNeighborhood(node: ColorNode): Boolean {
        if (!node.enabled) return false
        if (node.spatialNrLuma > EPS || node.spatialNrChroma > EPS) return true
        if (abs(node.rawSharpness - 10f) > 0.05f) return true
        if (abs(node.midtoneDetail + node.hdrPalette.midtoneDetail) > EPS) return true
        if (node.blurMix > EPS && (
                abs(node.blurRadius - 0.50f) > EPS ||
                    (!node.blurGangRgb && (
                        abs(node.blurRadiusR - 0.50f) > EPS ||
                            abs(node.blurRadiusG - 0.50f) > EPS ||
                            abs(node.blurRadiusB - 0.50f) > EPS
                        )) ||
                    abs(node.sharpenLevel) > EPS
                )
        ) return true
        if (abs(node.nodeZoom - 1f) > EPS ||
            abs(node.nodeWidthScale - 1f) > EPS ||
            abs(node.nodeHeightScale - 1f) > EPS ||
            abs(node.nodePan) > EPS ||
            abs(node.nodeTilt) > EPS ||
            abs(node.nodeRotate) > EPS ||
            abs(node.nodePitch) > EPS ||
            abs(node.nodeYaw) > EPS ||
            node.nodeFlipH ||
            node.nodeFlipV
        ) return true
        if (node.nodeEffects.any { it.enabled }) return true
        if (node.keyInputBlur > 0f) return true
        if (node.qualifier.enabled && (
                node.qualifier.preFilter > 0.1f ||
                    node.qualifier.denoise > 0.5f ||
                    node.qualifier.cleanBlack > EPS ||
                    node.qualifier.cleanWhite > EPS ||
                    node.qualifier.blurRadius > 0.5f ||
                    abs(node.qualifier.inOutRatio) > EPS ||
                    node.qualifier.postFilter > 0.1f
                )
        ) return true
        return false
    }

    /**
     * Evaluates a clip's full multi-level Color Page pipeline:
     * 1. Input Sizing (`clip.inputSizing`, or keyframed input sizing)
     * 2. RCM / ACES Input-to-Timeline Color Space Transform (`project.settings.colorScienceMode`)
     * 3. `Group Pre-Clip` Node Graph (if clip belongs to a `ColorGroup`)
     * 4. `Clip` Node Graph (Remote Grade `mediaItem.remoteColorNodeGraph` when `clip.useRemoteGrades`,
     *    or `clip.colorNodeGraph` / named version, interpolated across Dynamic/Static `clip.colorKeyframes`!)
     * 5. `Group Post-Clip` Node Graph (if clip belongs to a `ColorGroup`)
     *
     * クリップのマルチレベル・カラーパイプライン（入力サイジング → カラーマネジメント入力変換 →
     * グループPre-Clip → リモート/ローカルクリップグレード＋キーフレーム補間 → グループPost-Clip → ODT）を一貫評価します。
     */
    fun evaluateMultiLevelClipColorPipeline(
        sourcePixels: IntArray,
        width: Int,
        height: Int,
        project: ResolveProject,
        clip: TimelineClip,
        mediaItem: MediaPoolItem?,
        customLuts: Map<String, CubeLut3D> = emptyMap(),
        highlightMatteNodeId: String? = null,
        highlightMode: HighlightViewMode = HighlightViewMode.COLOR,
        applyRcmOutputTransform: Boolean = false,
        localClipFrame: Long = ((project.activeTimeline?.playheadFrame ?: clip.recordStartFrame) - clip.recordStartFrame).coerceAtLeast(0L),
        highlightStackLevel: ColorNodeStackLevel = ColorNodeStackLevel.CLIP,
        alreadyInTimelineWorkingSpace: Boolean = false,
        captureActiveStackCleanNodeInputId: String? = null,
        capturedCleanNodeInputOut: MutableMap<String, IntArray>? = null
    ): IntArray {
        if (sourcePixels.isEmpty() || width <= 0 || height <= 0) return sourcePixels.copyOf()
        var pixels = sourcePixels

        val (effectiveClipGraph, effectiveInputSizing) = resolveEffectiveClipGrade(
            clip = clip,
            mediaItem = mediaItem,
            localClipFrame = localClipFrame
        )

        // 1. Input Sizing (Global Stage #9)
        if (!effectiveInputSizing.isIdentity()) {
            pixels = applyColorSizingSpec(pixels, width, height, effectiveInputSizing, 0f)
        }

        val settings = project.settings
        val lutInterp = settings.lut3dInterpolation
        val isColorManaged = settings.colorScienceMode != ColorScienceMode.DAVINCI_YRGB
        val bypassClipRcm = clip.bypassColorManagement || (mediaItem?.bypassColorManagement ?: false)
        val tlSpace = ColorScienceEngine.resolveProjectTimelineColorSpace(settings)
        val tlGamma = ColorScienceEngine.resolveProjectTimelineGamma(settings)
        val inSpace = mediaItem?.inputColorSpace ?: ResolveColorSpace.REC_709
        val inGamma = mediaItem?.inputGamma ?: ResolveGammaCurve.GAMMA_2_4

        // 2. RCM / ACES Input -> Timeline Working Space
        if (isColorManaged && !alreadyInTimelineWorkingSpace && !bypassClipRcm && (inSpace != tlSpace || inGamma != tlGamma)) {
            pixels = transformPixelBufferColorSpace(
                pixels = pixels,
                width = width,
                height = height,
                inSpace = inSpace,
                inGamma = inGamma,
                outSpace = tlSpace,
                outGamma = tlGamma
            )
        }

        val outSpace = if (applyRcmOutputTransform && isColorManaged && !bypassClipRcm) {
            ColorScienceEngine.resolveProjectOutputColorSpace(settings)
        } else tlSpace
        val outGamma = if (applyRcmOutputTransform && isColorManaged && !bypassClipRcm) {
            ColorScienceEngine.resolveProjectOutputGamma(settings)
        } else tlGamma
        val needRcmOdt = applyRcmOutputTransform && isColorManaged && !bypassClipRcm && (tlSpace != outSpace || tlGamma != outGamma)
        val (odtMaxInNits, odtMaxOutNits) = if (needRcmOdt) {
            ColorScienceEngine.resolveRcmOdtNits(settings, tlGamma, outGamma)
        } else {
            1000f to 100f
        }

        val hlActive = highlightMatteNodeId != null && highlightMode != HighlightViewMode.OFF
        val group: ColorGroup? = clip.colorGroupId?.let { gid ->
            project.colorGroups.firstOrNull { it.id == gid }
        }

        // 3. Group Pre-Clip Graph (Global Stage #11)
        val hlPreId = if (hlActive && highlightStackLevel == ColorNodeStackLevel.GROUP_PRE_CLIP) highlightMatteNodeId else null
        val capPreId = if (highlightStackLevel == ColorNodeStackLevel.GROUP_PRE_CLIP) captureActiveStackCleanNodeInputId else null
        if (group != null && (hlPreId != null || capPreId != null || hasActiveModifications(group.preClipGraph))) {
            pixels = evaluateNodeGraphWithHighlightOdt(
                sourcePixels = pixels,
                width = width,
                height = height,
                graph = group.preClipGraph,
                customLuts = customLuts,
                highlightMatteNodeId = hlPreId,
                highlightMode = highlightMode,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                sharedNodes = project.sharedNodes,
                lut3dInterpolation = lutInterp,
                localClipFrame = localClipFrame,
                captureCleanNodeInputId = capPreId,
                capturedCleanNodeInputOut = capturedCleanNodeInputOut,
                highlightOdtOutSpace = if (hlPreId != null && needRcmOdt && highlightMode == HighlightViewMode.COLOR) outSpace else null,
                highlightOdtOutGamma = if (hlPreId != null && needRcmOdt && highlightMode == HighlightViewMode.COLOR) outGamma else null,
                highlightOdtMaxInNits = odtMaxInNits,
                highlightOdtMaxOutNits = odtMaxOutNits
            )
            if (hlPreId != null) {
                return pixels
            }
        }

        // 4. Clip Graph (Global Stage #13)
        val hlClipId = if (hlActive && highlightStackLevel == ColorNodeStackLevel.CLIP) highlightMatteNodeId else null
        val capClipId = if (highlightStackLevel == ColorNodeStackLevel.CLIP) captureActiveStackCleanNodeInputId else null
        if (hlClipId != null || capClipId != null || hasActiveModifications(effectiveClipGraph)) {
            pixels = evaluateNodeGraphWithHighlightOdt(
                sourcePixels = pixels,
                width = width,
                height = height,
                graph = effectiveClipGraph,
                customLuts = customLuts,
                highlightMatteNodeId = hlClipId,
                highlightMode = highlightMode,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                sharedNodes = project.sharedNodes,
                lut3dInterpolation = lutInterp,
                localClipFrame = localClipFrame,
                captureCleanNodeInputId = capClipId,
                capturedCleanNodeInputOut = capturedCleanNodeInputOut,
                highlightOdtOutSpace = if (hlClipId != null && needRcmOdt && highlightMode == HighlightViewMode.COLOR) outSpace else null,
                highlightOdtOutGamma = if (hlClipId != null && needRcmOdt && highlightMode == HighlightViewMode.COLOR) outGamma else null,
                highlightOdtMaxInNits = odtMaxInNits,
                highlightOdtMaxOutNits = odtMaxOutNits
            )
            if (hlClipId != null) {
                return pixels
            }
        }

        // 5. Group Post-Clip Graph (Global Stage #14)
        val hlPostId = if (hlActive && highlightStackLevel == ColorNodeStackLevel.GROUP_POST_CLIP) highlightMatteNodeId else null
        val capPostId = if (highlightStackLevel == ColorNodeStackLevel.GROUP_POST_CLIP) captureActiveStackCleanNodeInputId else null
        if (group != null && (hlPostId != null || capPostId != null || hasActiveModifications(group.postClipGraph))) {
            pixels = evaluateNodeGraphWithHighlightOdt(
                sourcePixels = pixels,
                width = width,
                height = height,
                graph = group.postClipGraph,
                customLuts = customLuts,
                highlightMatteNodeId = hlPostId,
                highlightMode = highlightMode,
                timelineColorSpace = tlSpace,
                timelineGamma = tlGamma,
                sharedNodes = project.sharedNodes,
                lut3dInterpolation = lutInterp,
                localClipFrame = localClipFrame,
                captureCleanNodeInputId = capPostId,
                capturedCleanNodeInputOut = capturedCleanNodeInputOut,
                highlightOdtOutSpace = if (hlPostId != null && needRcmOdt && highlightMode == HighlightViewMode.COLOR) outSpace else null,
                highlightOdtOutGamma = if (hlPostId != null && needRcmOdt && highlightMode == HighlightViewMode.COLOR) outGamma else null,
                highlightOdtMaxInNits = odtMaxInNits,
                highlightOdtMaxOutNits = odtMaxOutNits
            )
            if (hlPostId != null) {
                return pixels
            }
        }

        // Optional RCM Timeline -> Output ODT (when evaluating standalone outside TimelineFrameCompositor)
        if (needRcmOdt) {
            pixels = transformPixelBufferColorSpace(
                pixels = pixels,
                width = width,
                height = height,
                inSpace = tlSpace,
                inGamma = tlGamma,
                outSpace = outSpace,
                outGamma = outGamma,
                toneMapping = ToneMappingMethod.DAVINCI,
                maxInputNits = odtMaxInNits,
                maxOutputNits = odtMaxOutNits,
                gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
            )
        }

        return pixels
    }

    fun transformPixelBufferColorSpace(
        pixels: IntArray,
        width: Int,
        height: Int,
        inSpace: ResolveColorSpace,
        inGamma: ResolveGammaCurve,
        outSpace: ResolveColorSpace,
        outGamma: ResolveGammaCurve,
        toneMapping: ToneMappingMethod = ToneMappingMethod.NONE,
        maxInputNits: Float = 1000f,
        maxOutputNits: Float = 100f,
        gamutMapping: GamutMappingMethod = GamutMappingMethod.NONE
    ): IntArray {
        val count = min(pixels.size, width * height)
        if (count <= 0) return pixels.copyOf()
        val out = pixels.copyOf()
        val inv255 = 1f / 255f
        runParallelPixelChunks(count) { startIdx, endIdx ->
            val rgb = FloatArray(3)
            for (i in startIdx until endIdx) {
                val argb = pixels[i]
                val a = (argb ushr 24) and 0xFF
                rgb[0] = ((argb ushr 16) and 0xFF) * inv255
                rgb[1] = ((argb ushr 8) and 0xFF) * inv255
                rgb[2] = (argb and 0xFF) * inv255
                ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                    rgb = rgb,
                    inSpace = inSpace,
                    inGamma = inGamma,
                    outSpace = outSpace,
                    outGamma = outGamma,
                    toneMapping = toneMapping,
                    maxInputNits = maxInputNits,
                    maxOutputNits = maxOutputNits,
                    gamutMapping = gamutMapping
                )
                out[i] = (a shl 24) or
                    (safeRoundToByte(rgb[0]) shl 16) or
                    (safeRoundToByte(rgb[1]) shl 8) or
                    safeRoundToByte(rgb[2])
            }
        }
        return out
    }

    /**
     * Evaluates a `ColorSizingSpec` (`Input Sizing`, `Output Sizing`, or `Reference Sizing`)
     * plus optional `outputBlankingRatio` (`1.33`, `1.66`, `1.77`, `1.85`, `2.00`, `2.35`, `2.39`, `2.40`).
     */
    fun applyColorSizingSpec(
        pixels: IntArray,
        width: Int,
        height: Int,
        spec: ColorSizingSpec,
        outputBlankingRatio: Float = 0f
    ): IntArray {
        val count = min(pixels.size, width * height)
        if (count <= 0) return pixels.copyOf()
        val needSpatial = !spec.isIdentity()
        val needBlanking = outputBlankingRatio > 0.1f ||
            spec.blankingTop > EPS || spec.blankingBottom > EPS ||
            spec.blankingLeft > EPS || spec.blankingRight > EPS
        if (!needSpatial && !needBlanking) return pixels

        val inv255 = 1f / 255f
        var rBuf = FloatArray(count)
        var gBuf = FloatArray(count)
        var bBuf = FloatArray(count)
        val aBuf = IntArray(count)
        for (i in 0 until count) {
            val argb = pixels[i]
            aBuf[i] = (argb ushr 24) and 0xFF
            rBuf[i] = ((argb ushr 16) and 0xFF) * inv255
            gBuf[i] = ((argb ushr 8) and 0xFF) * inv255
            bBuf[i] = (argb and 0xFF) * inv255
        }

        if (needSpatial) {
            val sized = applyNodeSizingExtended(
                rArr = rBuf,
                gArr = gBuf,
                bArr = bBuf,
                width = width,
                height = height,
                zoom = spec.zoom,
                widthScale = spec.widthScale,
                heightScale = spec.heightScale,
                pan = spec.pan,
                tilt = spec.tilt,
                rotateDeg = spec.rotate,
                pitch = spec.pitch,
                yaw = spec.yaw,
                flipH = spec.flipH,
                flipV = spec.flipV
            )
            rBuf = sized[0]; gBuf = sized[1]; bBuf = sized[2]
        }

        var minX = (if (spec.blankingLeft > 1f) spec.blankingLeft.toInt() else (spec.blankingLeft * width).toInt()).coerceIn(0, width)
        var maxX = width - (if (spec.blankingRight > 1f) spec.blankingRight.toInt() else (spec.blankingRight * width).toInt()).coerceIn(0, width)
        var minY = (if (spec.blankingTop > 1f) spec.blankingTop.toInt() else (spec.blankingTop * height).toInt()).coerceIn(0, height)
        var maxY = height - (if (spec.blankingBottom > 1f) spec.blankingBottom.toInt() else (spec.blankingBottom * height).toInt()).coerceIn(0, height)

        if (outputBlankingRatio > 0.1f && width > 0 && height > 0) {
            val frameAspect = width.toFloat() / height.toFloat()
            if (outputBlankingRatio > frameAspect + 0.005f) {
                // Letterbox top & bottom
                val activeH = (width.toFloat() / outputBlankingRatio).roundToInt().coerceIn(1, height)
                val bar = (height - activeH) / 2
                minY = max(minY, bar)
                maxY = min(maxY, height - bar)
            } else if (outputBlankingRatio < frameAspect - 0.005f) {
                // Pillarbox left & right
                val activeW = (height.toFloat() * outputBlankingRatio).roundToInt().coerceIn(1, width)
                val bar = (width - activeW) / 2
                minX = max(minX, bar)
                maxX = min(maxX, width - bar)
            }
        }

        val out = IntArray(pixels.size)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                if (idx >= count) break
                if (x < minX || x >= maxX || y < minY || y >= maxY) {
                    out[idx] = (aBuf[idx] shl 24)
                } else {
                    out[idx] = (aBuf[idx] shl 24) or
                        (safeRoundToByte(rBuf[idx]) shl 16) or
                        (safeRoundToByte(gBuf[idx]) shl 8) or
                        safeRoundToByte(bBuf[idx])
                }
            }
        }
        return out
    }

    /** Fast detector checking if any node in [graph] is non-unity. */
    fun hasActiveModifications(graph: ColorNodeGraph): Boolean {
        if (graph.bypassAllGrades || graph.nodes.isEmpty() || graph.hasDisconnectedNode()) return false
        if (graph.hasAlphaOutput && graph.connections.any { it.isKeyChannel && it.toNodeId == "output" }) return true
        if (graph.connections.any { it.isKeyChannel }) return true
        if (graph.nodes.any { it.enabled && it.type != ColorNodeType.SERIAL_CORRECTOR }) return true
        return graph.nodes.any { it.enabled && !isNodeIdentity(it) }
    }

    fun isNodeIdentity(node: ColorNode): Boolean {
        if (node.ascCdl != null) return false
        if (node.sharedNodeId != null) return false
        if (node.type != ColorNodeType.SERIAL_CORRECTOR) return false
        if (!node.enableChannel1 || !node.enableChannel2 || !node.enableChannel3) return false
        if (node.nodeColorSpace != ResolveColorSpace.USE_TIMELINE || node.nodeGamma != ResolveGammaCurve.USE_TIMELINE) return false
        if (node.cst.enabled || node.nodeEffects.any { it.enabled }) return false
        if (abs(node.rawExposureEv) > EPS ||
            abs(node.rawColorTemp - 5600f) > 5f ||
            abs(node.rawTint) > EPS ||
            node.rawHighlightRecovery ||
            abs(node.rawSharpness - 10f) > 0.05f
        ) return false
        if (abs(node.spatialNrLuma) > EPS || abs(node.spatialNrChroma) > EPS) return false
        if (abs(node.shadows) > EPS || abs(node.highlights) > EPS ||
            abs(node.midtoneDetail) > EPS || abs(node.colorBoost) > EPS
        ) return false
        if (abs(node.temp) > EPS || abs(node.tint) > EPS) return false
        if (!isHdrIdentity(node)) return false
        if (abs(node.liftY) > EPS || abs(node.liftR) > EPS || abs(node.liftG) > EPS || abs(node.liftB) > EPS) return false
        if (abs(node.gammaY) > EPS || abs(node.gammaR) > EPS || abs(node.gammaG) > EPS || abs(node.gammaB) > EPS) return false
        if (abs(node.gainY - 1f) > EPS || abs(node.gainR - 1f) > EPS ||
            abs(node.gainG - 1f) > EPS || abs(node.gainB - 1f) > EPS
        ) return false
        if (abs(node.contrast - 1f) > EPS) return false
        if (!isIdentityCurve(node.customCurveLuma) || !isIdentityCurve(node.customCurveR) ||
            !isIdentityCurve(node.customCurveG) || !isIdentityCurve(node.customCurveB)
        ) return false
        if (!isFlatMidCurve(node.hueVsHueCurve) || !isFlatMidCurve(node.hueVsSatCurve) ||
            !isFlatMidCurve(node.hueVsLumCurve) || !isFlatMidCurve(node.lumVsSatCurve) ||
            !isFlatMidCurve(node.satVsSatCurve) || !isFlatMidCurve(node.satVsLumCurve)
        ) return false
        if (abs(node.offsetR - 25f) > EPS || abs(node.offsetG - 25f) > EPS || abs(node.offsetB - 25f) > EPS) return false
        if (abs(node.logShadowR) > EPS || abs(node.logShadowG) > EPS || abs(node.logShadowB) > EPS ||
            abs(node.logMidtoneR) > EPS || abs(node.logMidtoneG) > EPS || abs(node.logMidtoneB) > EPS ||
            abs(node.logHighlightR) > EPS || abs(node.logHighlightG) > EPS || abs(node.logHighlightB) > EPS
        ) return false
        if (abs(node.hue - 50f) > EPS || abs(node.saturation - 50f) > EPS) return false
        if (node.lutName.isNotBlank() || node.lutPathOrBuiltInId.isNotBlank()) return false
        if (!isIdentityColorSlice(node.colorSlice)) return false
        if (abs(node.warperHueShift) > EPS || abs(node.warperChromaScale - 1f) > EPS ||
            node.colorWarper.points.any { abs(it.dAngleOrChroma) > EPS || abs(it.dRadiusOrLuma) > EPS } ||
            node.colorWarper.chromaLumaPoints.any { abs(it.dAngleOrChroma) > EPS || abs(it.dRadiusOrLuma) > EPS }
        ) return false
        if (node.rgbMonochrome ||
            abs(node.rgbOutRR - 1f) > EPS || abs(node.rgbOutRG) > EPS || abs(node.rgbOutRB) > EPS ||
            abs(node.rgbOutGR) > EPS || abs(node.rgbOutGG - 1f) > EPS || abs(node.rgbOutGB) > EPS ||
            abs(node.rgbOutBR) > EPS || abs(node.rgbOutBG) > EPS || abs(node.rgbOutBB - 1f) > EPS
        ) return false
        if (node.softClipLow > EPS || node.softClipHigh > EPS ||
            (!node.softClipGangRgb && (
                node.softClipLowR > EPS || node.softClipLowG > EPS || node.softClipLowB > EPS ||
                    node.softClipHighR > EPS || node.softClipHighG > EPS || node.softClipHighB > EPS
                ))
        ) return false
        if (node.blurMix > EPS && (
                abs(node.blurRadius - 0.50f) > EPS ||
                    (!node.blurGangRgb && (
                        abs(node.blurRadiusR - 0.50f) > EPS ||
                            abs(node.blurRadiusG - 0.50f) > EPS ||
                            abs(node.blurRadiusB - 0.50f) > EPS
                        )) ||
                    abs(node.sharpenLevel) > EPS
                )
        ) return false
        if (abs(node.nodeZoom - 1f) > EPS || abs(node.nodePan) > EPS ||
            abs(node.nodeTilt) > EPS || abs(node.nodeRotate) > EPS ||
            abs(node.nodeWidthScale - 1f) > EPS || abs(node.nodeHeightScale - 1f) > EPS ||
            abs(node.nodePitch) > EPS || abs(node.nodeYaw) > EPS ||
            node.nodeFlipH || node.nodeFlipV
        ) return false
        if (abs(node.keyOutputGain - 1f) > EPS || abs(node.keyOutputOffset) > EPS || node.keyOutputInvert) return false
        if (abs(node.keyInputGain - 1f) > EPS || abs(node.keyInputOffset) > EPS || node.keyInputInvert) return false
        if (abs(node.qualifierKeyGain - 1f) > EPS || abs(node.qualifierKeyOffset) > EPS) return false
        if (node.qualifier.enabled || node.powerWindow.enabled || node.extraPowerWindows.any { it.enabled }) return false
        return true
    }

    /**
     * Resolves a clip's active grade & input sizing at [localClipFrame]:
     * - Honors `clip.useRemoteGrades` (`mediaItem.remoteColorNodeGraph`)
     * - Honors named Local Grade Versions (`clip.extraGradeVersions[clip.activeGradeVersionName]`)
     * - Evaluates `clip.colorKeyframes` (`Dynamic` smooth linear interpolation vs `Static` step hold)
     */
    fun resolveEffectiveClipGrade(
        clip: TimelineClip,
        mediaItem: MediaPoolItem?,
        localClipFrame: Long
    ): Pair<ColorNodeGraph, ColorSizingSpec> {
        val baseGraph = when {
            clip.useRemoteGrades && mediaItem?.remoteColorNodeGraph != null -> mediaItem.remoteColorNodeGraph
            !clip.useRemoteGrades && clip.activeGradeVersionName != "Version 1" ->
                clip.extraGradeVersions[clip.activeGradeVersionName] ?: clip.colorNodeGraph
            else -> clip.colorNodeGraph
        }
        val baseSizing = clip.inputSizing
        val kfList = clip.colorKeyframes
        if (kfList.isEmpty()) return baseGraph to baseSizing

        val sorted = if (kfList.size <= 1) kfList else kfList.sortedBy { it.localFrameOffset }
        if (localClipFrame <= sorted.first().localFrameOffset) {
            return sorted.first().graph to sorted.first().inputSizing
        }
        if (localClipFrame >= sorted.last().localFrameOffset) {
            return sorted.last().graph to sorted.last().inputSizing
        }

        for (i in 0 until sorted.size - 1) {
            val k0 = sorted[i]
            val k1 = sorted[i + 1]
            if (localClipFrame in k0.localFrameOffset..k1.localFrameOffset) {
                if (!k0.isDynamic) {
                    // Static keyframe holds exact snapshot until k1.localFrameOffset
                    return if (localClipFrame == k1.localFrameOffset) {
                        k1.graph to k1.inputSizing
                    } else {
                        k0.graph to k0.inputSizing
                    }
                }
                val span = (k1.localFrameOffset - k0.localFrameOffset).coerceAtLeast(1L)
                val t = ((localClipFrame - k0.localFrameOffset).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                return lerpColorNodeGraph(k0.graph, k1.graph, t) to lerpColorSizingSpec(k0.inputSizing, k1.inputSizing, t)
            }
        }
        return baseGraph to baseSizing
    }

    private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun lerpHueDeg(a: Float, b: Float, t: Float): Float {
        val delta = ((b - a + 540f) % 360f) - 180f
        return ((a + delta * t) % 360f + 360f) % 360f
    }

    private fun lerpHdrZone(a: HdrZoneSpec, b: HdrZoneSpec, t: Float): HdrZoneSpec =
        a.copy(
            exposure = lerpF(a.exposure, b.exposure, t),
            saturation = lerpF(a.saturation, b.saturation, t),
            colorX = lerpF(a.colorX, b.colorX, t),
            colorY = lerpF(a.colorY, b.colorY, t),
            zoneBoundaryEv = lerpF(a.zoneBoundaryEv, b.zoneBoundaryEv, t),
            falloff = lerpF(a.falloff, b.falloff, t)
        )

    private fun lerpHdrPalette(a: HdrPaletteSpec, b: HdrPaletteSpec, t: Float): HdrPaletteSpec =
        a.copy(
            global = lerpHdrZone(a.global, b.global, t),
            black = lerpHdrZone(a.black, b.black, t),
            dark = lerpHdrZone(a.dark, b.dark, t),
            shadow = lerpHdrZone(a.shadow, b.shadow, t),
            light = lerpHdrZone(a.light, b.light, t),
            highlight = lerpHdrZone(a.highlight, b.highlight, t),
            specular = lerpHdrZone(a.specular, b.specular, t),
            temp = lerpF(a.temp, b.temp, t),
            tint = lerpF(a.tint, b.tint, t),
            contrast = lerpF(a.contrast, b.contrast, t),
            pivotEv = lerpF(a.pivotEv, b.pivotEv, t),
            blackOffset = lerpF(a.blackOffset, b.blackOffset, t),
            midtoneDetail = lerpF(a.midtoneDetail, b.midtoneDetail, t),
            hue = lerpF(a.hue, b.hue, t)
        )

    private fun lerpWarperPoints(
        a: List<WarperMeshPoint>,
        b: List<WarperMeshPoint>,
        t: Float
    ): List<WarperMeshPoint> {
        if (a.isEmpty() && b.isEmpty()) return emptyList()
        val bByKey = b.associateBy { it.spoke to it.ring }
        val aKeys = HashSet<Pair<Int, Int>>(a.size + b.size)
        val merged = ArrayList<WarperMeshPoint>(a.size + b.size)
        for (p0 in a) {
            val key = p0.spoke to p0.ring
            aKeys.add(key)
            val p1 = bByKey[key]
            if (p1 != null) {
                merged.add(
                    p0.copy(
                        dAngleOrChroma = lerpF(p0.dAngleOrChroma, p1.dAngleOrChroma, t),
                        dRadiusOrLuma = lerpF(p0.dRadiusOrLuma, p1.dRadiusOrLuma, t),
                        pinned = if (t < 0.5f) p0.pinned else p1.pinned
                    )
                )
            } else {
                merged.add(
                    p0.copy(
                        dAngleOrChroma = lerpF(p0.dAngleOrChroma, 0f, t),
                        dRadiusOrLuma = lerpF(p0.dRadiusOrLuma, 0f, t)
                    )
                )
            }
        }
        for (p1 in b) {
            val key = p1.spoke to p1.ring
            if (key !in aKeys) {
                merged.add(
                    p1.copy(
                        dAngleOrChroma = lerpF(0f, p1.dAngleOrChroma, t),
                        dRadiusOrLuma = lerpF(0f, p1.dRadiusOrLuma, t)
                    )
                )
            }
        }
        return merged
    }

    private fun lerpQualifier(a: HslQualifierSpec, b: HslQualifierSpec, t: Float): HslQualifierSpec =
        a.copy(
            hueCenter = lerpHueDeg(a.hueCenter, b.hueCenter, t),
            hueWidth = lerpF(a.hueWidth, b.hueWidth, t),
            hueSoftness = lerpF(a.hueSoftness, b.hueSoftness, t),
            hueSymmetry = lerpF(a.hueSymmetry, b.hueSymmetry, t),
            satLow = lerpF(a.satLow, b.satLow, t),
            satHigh = lerpF(a.satHigh, b.satHigh, t),
            satSoftness = lerpF(a.satSoftness, b.satSoftness, t),
            satLowSoft = lerpF(a.satLowSoft, b.satLowSoft, t),
            satHighSoft = lerpF(a.satHighSoft, b.satHighSoft, t),
            lumLow = lerpF(a.lumLow, b.lumLow, t),
            lumHigh = lerpF(a.lumHigh, b.lumHigh, t),
            lumSoftness = lerpF(a.lumSoftness, b.lumSoftness, t),
            lumLowSoft = lerpF(a.lumLowSoft, b.lumLowSoft, t),
            lumHighSoft = lerpF(a.lumHighSoft, b.lumHighSoft, t),
            redLow = lerpF(a.redLow, b.redLow, t),
            redHigh = lerpF(a.redHigh, b.redHigh, t),
            redSoft = lerpF(a.redSoft, b.redSoft, t),
            greenLow = lerpF(a.greenLow, b.greenLow, t),
            greenHigh = lerpF(a.greenHigh, b.greenHigh, t),
            greenSoft = lerpF(a.greenSoft, b.greenSoft, t),
            blueLow = lerpF(a.blueLow, b.blueLow, t),
            blueHigh = lerpF(a.blueHigh, b.blueHigh, t),
            blueSoft = lerpF(a.blueSoft, b.blueSoft, t),
            preFilter = lerpF(a.preFilter, b.preFilter, t),
            cleanBlack = lerpF(a.cleanBlack, b.cleanBlack, t),
            cleanWhite = lerpF(a.cleanWhite, b.cleanWhite, t),
            denoise = lerpF(a.denoise, b.denoise, t),
            blurRadius = lerpF(a.blurRadius, b.blurRadius, t),
            inOutRatio = lerpF(a.inOutRatio, b.inOutRatio, t),
            blackClip = lerpF(a.blackClip, b.blackClip, t),
            whiteClip = lerpF(a.whiteClip, b.whiteClip, t),
            postFilter = lerpF(a.postFilter, b.postFilter, t),
            despill = lerpF(a.despill, b.despill, t)
        )

    private fun lerpCurvePoints(
        a: List<CurveControlPoint>,
        b: List<CurveControlPoint>,
        t: Float
    ): List<CurveControlPoint> {
        if (a.size != b.size || a.isEmpty()) return if (t < 0.5f) a else b
        return List(a.size) { idx ->
            val p0 = a[idx]
            val p1 = b[idx]
            CurveControlPoint(
                x = lerpF(p0.x, p1.x, t),
                y = lerpF(p0.y, p1.y, t),
                inTangentX = lerpF(p0.inTangentX, p1.inTangentX, t),
                inTangentY = lerpF(p0.inTangentY, p1.inTangentY, t),
                outTangentX = lerpF(p0.outTangentX, p1.outTangentX, t),
                outTangentY = lerpF(p0.outTangentY, p1.outTangentY, t)
            )
        }
    }

    private fun lerpSliceVec(a: ColorSliceVector, b: ColorSliceVector, t: Float): ColorSliceVector =
        ColorSliceVector(
            density = lerpF(a.density, b.density, t),
            saturation = lerpF(a.saturation, b.saturation, t),
            hueShift = lerpF(a.hueShift, b.hueShift, t),
            centerShift = lerpF(a.centerShift, b.centerShift, t)
        )

    private fun lerpPowerWindow(a: PowerWindowSpec, b: PowerWindowSpec, t: Float): PowerWindowSpec =
        a.copy(
            centerX = lerpF(a.centerX, b.centerX, t),
            centerY = lerpF(a.centerY, b.centerY, t),
            sizeX = lerpF(a.sizeX, b.sizeX, t),
            sizeY = lerpF(a.sizeY, b.sizeY, t),
            aspect = lerpF(a.aspect, b.aspect, t),
            pan = lerpF(a.pan, b.pan, t),
            tilt = lerpF(a.tilt, b.tilt, t),
            rotate = lerpF(a.rotate, b.rotate, t),
            softness = lerpF(a.softness, b.softness, t),
            opacity = lerpF(a.opacity, b.opacity, t),
            insideSoftness = lerpF(a.insideSoftness, b.insideSoftness, t),
            outsideSoftness = lerpF(a.outsideSoftness, b.outsideSoftness, t),
            softEdge1 = lerpF(a.softEdge1, b.softEdge1, t),
            softEdge2 = lerpF(a.softEdge2, b.softEdge2, t),
            softEdge3 = lerpF(a.softEdge3, b.softEdge3, t),
            softEdge4 = lerpF(a.softEdge4, b.softEdge4, t),
            pitch = lerpF(a.pitch, b.pitch, t),
            yaw = lerpF(a.yaw, b.yaw, t),
            points = lerpCurvePoints(a.points, b.points, t)
        )

    fun lerpColorSizingSpec(a: ColorSizingSpec, b: ColorSizingSpec, t: Float): ColorSizingSpec =
        a.copy(
            pan = lerpF(a.pan, b.pan, t),
            tilt = lerpF(a.tilt, b.tilt, t),
            zoom = lerpF(a.zoom, b.zoom, t),
            rotate = lerpF(a.rotate, b.rotate, t),
            widthScale = lerpF(a.widthScale, b.widthScale, t),
            heightScale = lerpF(a.heightScale, b.heightScale, t),
            pitch = lerpF(a.pitch, b.pitch, t),
            yaw = lerpF(a.yaw, b.yaw, t),
            flipH = if (t < 0.5f) a.flipH else b.flipH,
            flipV = if (t < 0.5f) a.flipV else b.flipV,
            blankingTop = lerpF(a.blankingTop, b.blankingTop, t),
            blankingBottom = lerpF(a.blankingBottom, b.blankingBottom, t),
            blankingLeft = lerpF(a.blankingLeft, b.blankingLeft, t),
            blankingRight = lerpF(a.blankingRight, b.blankingRight, t)
        )

    fun lerpColorNodeGraph(a: ColorNodeGraph, b: ColorNodeGraph, t: Float): ColorNodeGraph {
        val bById = b.nodes.associateBy { it.id }
        val bByNum = b.nodes.associateBy { it.nodeNumber }
        val lerpedNodes = a.nodes.map { n0 ->
            val n1 = bById[n0.id] ?: bByNum[n0.nodeNumber] ?: return@map n0
            n0.copy(
                rawExposureEv = lerpF(n0.rawExposureEv, n1.rawExposureEv, t),
                rawColorTemp = lerpF(n0.rawColorTemp, n1.rawColorTemp, t),
                rawTint = lerpF(n0.rawTint, n1.rawTint, t),
                rawSharpness = lerpF(n0.rawSharpness, n1.rawSharpness, t),
                spatialNrLuma = lerpF(n0.spatialNrLuma, n1.spatialNrLuma, t),
                spatialNrChroma = lerpF(n0.spatialNrChroma, n1.spatialNrChroma, t),
                shadows = lerpF(n0.shadows, n1.shadows, t),
                highlights = lerpF(n0.highlights, n1.highlights, t),
                midtoneDetail = lerpF(n0.midtoneDetail, n1.midtoneDetail, t),
                colorBoost = lerpF(n0.colorBoost, n1.colorBoost, t),
                temp = lerpF(n0.temp, n1.temp, t),
                tint = lerpF(n0.tint, n1.tint, t),
                hdrGlobalExp = lerpF(n0.hdrGlobalExp, n1.hdrGlobalExp, t),
                hdrBlackExp = lerpF(n0.hdrBlackExp, n1.hdrBlackExp, t),
                hdrDarkExp = lerpF(n0.hdrDarkExp, n1.hdrDarkExp, t),
                hdrShadowExp = lerpF(n0.hdrShadowExp, n1.hdrShadowExp, t),
                hdrLightExp = lerpF(n0.hdrLightExp, n1.hdrLightExp, t),
                hdrHighlightExp = lerpF(n0.hdrHighlightExp, n1.hdrHighlightExp, t),
                hdrSpecularExp = lerpF(n0.hdrSpecularExp, n1.hdrSpecularExp, t),
                hdrPalette = lerpHdrPalette(n0.hdrPalette, n1.hdrPalette, t),
                liftY = lerpF(n0.liftY, n1.liftY, t),
                liftR = lerpF(n0.liftR, n1.liftR, t),
                liftG = lerpF(n0.liftG, n1.liftG, t),
                liftB = lerpF(n0.liftB, n1.liftB, t),
                gammaY = lerpF(n0.gammaY, n1.gammaY, t),
                gammaR = lerpF(n0.gammaR, n1.gammaR, t),
                gammaG = lerpF(n0.gammaG, n1.gammaG, t),
                gammaB = lerpF(n0.gammaB, n1.gammaB, t),
                gainY = lerpF(n0.gainY, n1.gainY, t),
                gainR = lerpF(n0.gainR, n1.gainR, t),
                gainG = lerpF(n0.gainG, n1.gainG, t),
                gainB = lerpF(n0.gainB, n1.gainB, t),
                lumMix = lerpF(n0.lumMix, n1.lumMix, t),
                ascCdl = if (n0.ascCdl != null || n1.ascCdl != null) {
                    val c0 = n0.ascCdl ?: AscCdlSpec()
                    val c1 = n1.ascCdl ?: AscCdlSpec()
                    AscCdlSpec(
                        slopeR = lerpF(c0.slopeR, c1.slopeR, t),
                        slopeG = lerpF(c0.slopeG, c1.slopeG, t),
                        slopeB = lerpF(c0.slopeB, c1.slopeB, t),
                        offsetR = lerpF(c0.offsetR, c1.offsetR, t),
                        offsetG = lerpF(c0.offsetG, c1.offsetG, t),
                        offsetB = lerpF(c0.offsetB, c1.offsetB, t),
                        powerR = lerpF(c0.powerR, c1.powerR, t),
                        powerG = lerpF(c0.powerG, c1.powerG, t),
                        powerB = lerpF(c0.powerB, c1.powerB, t),
                        saturation = lerpF(c0.saturation, c1.saturation, t)
                    )
                } else null,
                contrast = lerpF(n0.contrast, n1.contrast, t),
                pivot = lerpF(n0.pivot, n1.pivot, t),
                curveIntensityY = lerpF(n0.curveIntensityY, n1.curveIntensityY, t),
                curveIntensityR = lerpF(n0.curveIntensityR, n1.curveIntensityR, t),
                curveIntensityG = lerpF(n0.curveIntensityG, n1.curveIntensityG, t),
                curveIntensityB = lerpF(n0.curveIntensityB, n1.curveIntensityB, t),
                customCurveLuma = lerpCurvePoints(n0.customCurveLuma, n1.customCurveLuma, t),
                customCurveR = lerpCurvePoints(n0.customCurveR, n1.customCurveR, t),
                customCurveG = lerpCurvePoints(n0.customCurveG, n1.customCurveG, t),
                customCurveB = lerpCurvePoints(n0.customCurveB, n1.customCurveB, t),
                hueVsHueCurve = lerpCurvePoints(n0.hueVsHueCurve, n1.hueVsHueCurve, t),
                hueVsSatCurve = lerpCurvePoints(n0.hueVsSatCurve, n1.hueVsSatCurve, t),
                hueVsLumCurve = lerpCurvePoints(n0.hueVsLumCurve, n1.hueVsLumCurve, t),
                lumVsSatCurve = lerpCurvePoints(n0.lumVsSatCurve, n1.lumVsSatCurve, t),
                satVsSatCurve = lerpCurvePoints(n0.satVsSatCurve, n1.satVsSatCurve, t),
                satVsLumCurve = lerpCurvePoints(n0.satVsLumCurve, n1.satVsLumCurve, t),
                hslCurveInputIntensity = lerpF(n0.hslCurveInputIntensity, n1.hslCurveInputIntensity, t),
                hslCurveOutputIntensity = lerpF(n0.hslCurveOutputIntensity, n1.hslCurveOutputIntensity, t),
                offsetR = lerpF(n0.offsetR, n1.offsetR, t),
                offsetG = lerpF(n0.offsetG, n1.offsetG, t),
                offsetB = lerpF(n0.offsetB, n1.offsetB, t),
                logShadowR = lerpF(n0.logShadowR, n1.logShadowR, t),
                logShadowG = lerpF(n0.logShadowG, n1.logShadowG, t),
                logShadowB = lerpF(n0.logShadowB, n1.logShadowB, t),
                logMidtoneR = lerpF(n0.logMidtoneR, n1.logMidtoneR, t),
                logMidtoneG = lerpF(n0.logMidtoneG, n1.logMidtoneG, t),
                logMidtoneB = lerpF(n0.logMidtoneB, n1.logMidtoneB, t),
                logHighlightR = lerpF(n0.logHighlightR, n1.logHighlightR, t),
                logHighlightG = lerpF(n0.logHighlightG, n1.logHighlightG, t),
                logHighlightB = lerpF(n0.logHighlightB, n1.logHighlightB, t),
                logLowRange = lerpF(n0.logLowRange, n1.logLowRange, t),
                logHighRange = lerpF(n0.logHighRange, n1.logHighRange, t),
                hue = lerpF(n0.hue, n1.hue, t),
                saturation = lerpF(n0.saturation, n1.saturation, t),
                colorSlice = n0.colorSlice.copy(
                    center = lerpF(n0.colorSlice.center, n1.colorSlice.center, t),
                    globalSat = lerpF(n0.colorSlice.globalSat, n1.colorSlice.globalSat, t),
                    globalDensity = lerpF(n0.colorSlice.globalDensity, n1.colorSlice.globalDensity, t),
                    denDepth = lerpF(n0.colorSlice.denDepth, n1.colorSlice.denDepth, t),
                    satBalance = lerpF(n0.colorSlice.satBalance, n1.colorSlice.satBalance, t),
                    satDepth = lerpF(n0.colorSlice.satDepth, n1.colorSlice.satDepth, t),
                    globalHue = lerpF(n0.colorSlice.globalHue, n1.colorSlice.globalHue, t),
                    skinClean = lerpF(n0.colorSlice.skinClean, n1.colorSlice.skinClean, t),
                    skinUndertone = lerpF(n0.colorSlice.skinUndertone, n1.colorSlice.skinUndertone, t),
                    skinTan = lerpF(n0.colorSlice.skinTan, n1.colorSlice.skinTan, t),
                    red = lerpSliceVec(n0.colorSlice.red, n1.colorSlice.red, t),
                    skin = lerpSliceVec(n0.colorSlice.skin, n1.colorSlice.skin, t),
                    yellow = lerpSliceVec(n0.colorSlice.yellow, n1.colorSlice.yellow, t),
                    green = lerpSliceVec(n0.colorSlice.green, n1.colorSlice.green, t),
                    cyan = lerpSliceVec(n0.colorSlice.cyan, n1.colorSlice.cyan, t),
                    blue = lerpSliceVec(n0.colorSlice.blue, n1.colorSlice.blue, t),
                    magenta = lerpSliceVec(n0.colorSlice.magenta, n1.colorSlice.magenta, t)
                ),
                warperHueShift = lerpF(n0.warperHueShift, n1.warperHueShift, t),
                warperChromaScale = lerpF(n0.warperChromaScale, n1.warperChromaScale, t),
                colorWarper = n0.colorWarper.copy(
                    chromaAxisAngleDeg = lerpF(n0.colorWarper.chromaAxisAngleDeg, n1.colorWarper.chromaAxisAngleDeg, t),
                    lowRange = lerpF(n0.colorWarper.lowRange, n1.colorWarper.lowRange, t),
                    highRange = lerpF(n0.colorWarper.highRange, n1.colorWarper.highRange, t),
                    points = lerpWarperPoints(n0.colorWarper.points, n1.colorWarper.points, t),
                    chromaLumaPoints = lerpWarperPoints(n0.colorWarper.chromaLumaPoints, n1.colorWarper.chromaLumaPoints, t)
                ),
                rgbOutRR = lerpF(n0.rgbOutRR, n1.rgbOutRR, t),
                rgbOutRG = lerpF(n0.rgbOutRG, n1.rgbOutRG, t),
                rgbOutRB = lerpF(n0.rgbOutRB, n1.rgbOutRB, t),
                rgbOutGR = lerpF(n0.rgbOutGR, n1.rgbOutGR, t),
                rgbOutGG = lerpF(n0.rgbOutGG, n1.rgbOutGG, t),
                rgbOutGB = lerpF(n0.rgbOutGB, n1.rgbOutGB, t),
                rgbOutBR = lerpF(n0.rgbOutBR, n1.rgbOutBR, t),
                rgbOutBG = lerpF(n0.rgbOutBG, n1.rgbOutBG, t),
                rgbOutBB = lerpF(n0.rgbOutBB, n1.rgbOutBB, t),
                softClipLow = lerpF(n0.softClipLow, n1.softClipLow, t),
                softClipHigh = lerpF(n0.softClipHigh, n1.softClipHigh, t),
                softClipLowSoft = lerpF(n0.softClipLowSoft, n1.softClipLowSoft, t),
                softClipHighSoft = lerpF(n0.softClipHighSoft, n1.softClipHighSoft, t),
                softClipLowR = lerpF(n0.softClipLowR, n1.softClipLowR, t),
                softClipLowG = lerpF(n0.softClipLowG, n1.softClipLowG, t),
                softClipLowB = lerpF(n0.softClipLowB, n1.softClipLowB, t),
                softClipHighR = lerpF(n0.softClipHighR, n1.softClipHighR, t),
                softClipHighG = lerpF(n0.softClipHighG, n1.softClipHighG, t),
                softClipHighB = lerpF(n0.softClipHighB, n1.softClipHighB, t),
                blurRadius = lerpF(n0.blurRadius, n1.blurRadius, t),
                blurRadiusR = lerpF(n0.blurRadiusR, n1.blurRadiusR, t),
                blurRadiusG = lerpF(n0.blurRadiusG, n1.blurRadiusG, t),
                blurRadiusB = lerpF(n0.blurRadiusB, n1.blurRadiusB, t),
                blurHvRatio = lerpF(n0.blurHvRatio, n1.blurHvRatio, t),
                blurScaling = lerpF(n0.blurScaling, n1.blurScaling, t),
                sharpenLevel = lerpF(n0.sharpenLevel, n1.sharpenLevel, t),
                sharpenCoringSoftness = lerpF(n0.sharpenCoringSoftness, n1.sharpenCoringSoftness, t),
                blurMix = lerpF(n0.blurMix, n1.blurMix, t),
                nodeZoom = lerpF(n0.nodeZoom, n1.nodeZoom, t),
                nodePan = lerpF(n0.nodePan, n1.nodePan, t),
                nodeTilt = lerpF(n0.nodeTilt, n1.nodeTilt, t),
                nodeRotate = lerpF(n0.nodeRotate, n1.nodeRotate, t),
                nodeWidthScale = lerpF(n0.nodeWidthScale, n1.nodeWidthScale, t),
                nodeHeightScale = lerpF(n0.nodeHeightScale, n1.nodeHeightScale, t),
                nodePitch = lerpF(n0.nodePitch, n1.nodePitch, t),
                nodeYaw = lerpF(n0.nodeYaw, n1.nodeYaw, t),
                qualifier = lerpQualifier(n0.qualifier, n1.qualifier, t),
                powerWindow = lerpPowerWindow(n0.powerWindow, n1.powerWindow, t),
                extraPowerWindows = n0.extraPowerWindows.mapIndexed { wi, pw0 ->
                    val pw1 = n1.extraPowerWindows.getOrNull(wi)
                    if (pw1 != null) lerpPowerWindow(pw0, pw1, t) else pw0
                },
                keyOutputGain = lerpF(n0.keyOutputGain, n1.keyOutputGain, t),
                keyOutputOffset = lerpF(n0.keyOutputOffset, n1.keyOutputOffset, t),
                keyInputGain = lerpF(n0.keyInputGain, n1.keyInputGain, t),
                keyInputOffset = lerpF(n0.keyInputOffset, n1.keyInputOffset, t),
                keyInputBlur = lerpF(n0.keyInputBlur, n1.keyInputBlur, t),
                qualifierKeyGain = lerpF(n0.qualifierKeyGain, n1.qualifierKeyGain, t),
                qualifierKeyOffset = lerpF(n0.qualifierKeyOffset, n1.qualifierKeyOffset, t)
            )
        }
        return a.copy(nodes = lerpedNodes)
    }

    /**
     * Authoritative X-Rite ColorChecker Classic 24-patch D65 sRGB/Rec.709 reference triplets (6 cols x 4 rows):
     * Rows 0..2 = 18 chromatic & skin/foliage patches; Row 3 = 6 neutral patches (White 90% -> Black 3.1%).
     *
     * 標準 24パッチ・カラーチャートの D65 sRGB/Rec.709 基準RGB値（6列×4行：上3行＝有彩色18パッチ、最下行＝無彩色6パッチ）。
     */
    val MACBETH_24_SRGB: FloatArray = floatArrayOf(
        // Row 0: Dark Skin, Light Skin, Blue Sky, Foliage, Blue Flower, Bluish Green
        0.451f, 0.322f, 0.267f,  0.761f, 0.588f, 0.510f,  0.384f, 0.478f, 0.616f,
        0.341f, 0.424f, 0.263f,  0.522f, 0.502f, 0.694f,  0.404f, 0.741f, 0.667f,
        // Row 1: Orange, Purplish Blue, Moderate Red, Purple, Yellow Green, Orange Yellow
        0.839f, 0.494f, 0.173f,  0.314f, 0.357f, 0.651f,  0.757f, 0.353f, 0.388f,
        0.369f, 0.235f, 0.424f,  0.616f, 0.737f, 0.251f,  0.878f, 0.639f, 0.180f,
        // Row 2: Blue, Green, Red, Yellow, Magenta, Cyan
        0.220f, 0.239f, 0.588f,  0.275f, 0.580f, 0.286f,  0.686f, 0.212f, 0.235f,
        0.906f, 0.780f, 0.122f,  0.733f, 0.337f, 0.584f,  0.031f, 0.522f, 0.631f,
        // Row 3: White 9.5, Neutral 8, Neutral 6.5, Neutral 5, Neutral 3.5, Black 2
        0.953f, 0.953f, 0.949f,  0.784f, 0.784f, 0.784f,  0.627f, 0.627f, 0.627f,
        0.478f, 0.478f, 0.475f,  0.333f, 0.333f, 0.333f,  0.204f, 0.204f, 0.204f
    )

    // =========================================================================
    // 1-LINE PUBLIC & INTERNAL MEMBER FORWARDERS (ZERO-BREAKAGE MODULE API)
    // 1行メンバーフォワーダー（外部呼び出し互換性を100%維持する委譲API）
    // =========================================================================

    fun computeAutoColorNode(sourcePixels: IntArray, width: Int, height: Int, baseNode: ColorNode): ColorNode =
        computeAutoColorNodeImpl(sourcePixels, width, height, baseNode)

    fun computeShotMatchNode(
        sourcePixels: IntArray, srcWidth: Int, srcHeight: Int,
        referencePixels: IntArray, refWidth: Int, refHeight: Int, baseNode: ColorNode
    ): ColorNode = computeShotMatchNodeImpl(sourcePixels, srcWidth, srcHeight, referencePixels, refWidth, refHeight, baseNode)

    fun computeColorChartMatchNode(
        sourcePixels: IntArray, width: Int, height: Int, baseNode: ColorNode,
        chartCorners: List<CurveControlPoint> = emptyList(),
        sourceGamma: ResolveGammaCurve = ResolveGammaCurve.REC_709_SCENE,
        targetColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
        targetGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
        colorTempKelvin: Float = 6500f,
        sourceColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709
    ): ColorNode = computeColorChartMatchNodeImpl(
        sourcePixels, width, height, baseNode, chartCorners,
        sourceGamma, targetColorSpace, targetGamma, colorTempKelvin, sourceColorSpace
    )

    fun trackWindowPatchSad(
        prevPixels: IntArray, currPixels: IntArray, width: Int, height: Int,
        prevCenterX: Float, prevCenterY: Float, panEnabled: Boolean = true, tiltEnabled: Boolean = true
    ): CurveControlPoint = trackWindowPatchSadImpl(prevPixels, currPixels, width, height, prevCenterX, prevCenterY, panEnabled, tiltEnabled)

    fun buildStabilizedSnapshotsFromTrack(
        baseGraph: ColorNodeGraph, baseInputSizing: ColorSizingSpec, targetNodeId: String, trackerSpec: ColorTrackerSpec
    ): List<ColorKeyframeSnapshot> = buildStabilizedSnapshotsFromTrackImpl(baseGraph, baseInputSizing, targetNodeId, trackerSpec)

    fun applyWhiteBalanceEyedropper(rSample: Float, gSample: Float, bSample: Float, node: ColorNode): ColorNode =
        applyWhiteBalanceEyedropperImpl(rSample, gSample, bSample, node)

    fun applyBlackPointPicker(rSample: Float, gSample: Float, bSample: Float, node: ColorNode): ColorNode =
        applyBlackPointPickerImpl(rSample, gSample, bSample, node)

    fun applyWhitePointPicker(rSample: Float, gSample: Float, bSample: Float, node: ColorNode): ColorNode =
        applyWhitePointPickerImpl(rSample, gSample, bSample, node)

    fun applyPrinterLightStep(node: ColorNode, channel: String, stepPoints: Float, calibrationStep: Float = 1.0f): ColorNode =
        applyPrinterLightStepImpl(node, channel, stepPoints, calibrationStep)

    fun syncPhotoAdjustmentsToNode1(adjustments: PhotoPrimaryAdjustments, baseNode: ColorNode): ColorNode =
        syncPhotoAdjustmentsToNode1Impl(adjustments, baseNode)

    fun extractPhotoAdjustmentsFromNode1(node1: ColorNode): PhotoPrimaryAdjustments =
        extractPhotoAdjustmentsFromNode1Impl(node1)

    fun evaluatePhotoVersion(
        sourcePixels: IntArray, width: Int, height: Int, isRaw: Boolean, version: PhotoGradeVersion,
        customLuts: Map<String, CubeLut3D> = emptyMap(), sharedNodes: Map<String, ColorNode> = emptyMap()
    ): IntArray = evaluatePhotoVersionImpl(sourcePixels, width, height, isRaw, version, customLuts, sharedNodes)

    internal fun evaluateGraphColorOnlyFloat(
        inR: FloatArray, inG: FloatArray, inB: FloatArray, graph: ColorNodeGraph,
        customLuts: Map<String, CubeLut3D> = emptyMap(), sharedNodes: Map<String, ColorNode> = emptyMap(),
        timelineColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
        timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
        lut3dInterpolation: String = "Tetrahedral"
    ): Array<FloatArray> = evaluateGraphColorOnlyFloatImpl(
        inR, inG, inB, graph, customLuts, sharedNodes, timelineColorSpace, timelineGamma, lut3dInterpolation
    )

    fun generateNodePreviewThumbnail(pixels: IntArray, width: Int, height: Int, thumbW: Int = 72, thumbH: Int = 42): IntArray =
        generateNodePreviewThumbnailImpl(pixels, width, height, thumbW, thumbH)

    internal fun buildPeriodicHueSpline(points: List<CurveControlPoint>): List<CurveControlPoint> =
        buildPeriodicHueSplineImpl(points)

    internal fun evalCurveSpline(sorted: List<CurveControlPoint>, x: Float, useBezierTangents: Boolean = false): Float =
        evalCurveSplineImpl(sorted, x, useBezierTangents)

    internal fun boxBlurAnisotropic(src: FloatArray, width: Int, height: Int, radX: Int, radY: Int): FloatArray =
        boxBlurAnisotropicImpl(src, width, height, radX, radY)

    internal fun boxBlurSeparable(src: FloatArray, width: Int, height: Int, radius: Int): FloatArray =
        boxBlurSeparableImpl(src, width, height, radius)

    fun computeTrackedWindowDelta(node: ColorNode, localClipFrame: Long): Pair<Float, Float> =
        computeTrackedWindowDeltaImpl(node, localClipFrame)

    internal fun sampleBilinear(plane: FloatArray, width: Int, height: Int, sx: Float, sy: Float): Float =
        sampleBilinearImpl(plane, width, height, sx, sy)

    internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float =
        smoothstepImpl(edge0, edge1, x)

    internal fun angularDistanceDeg(a: Float, b: Float): Float =
        angularDistanceDegImpl(a, b)

    internal fun rgbToHslDeg(rIn: Float, gIn: Float, bIn: Float): FloatArray =
        rgbToHslDegImpl(rIn, gIn, bIn)
}
