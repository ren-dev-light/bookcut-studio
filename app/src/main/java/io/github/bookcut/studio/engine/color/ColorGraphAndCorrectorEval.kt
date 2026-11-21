package io.github.bookcut.studio.engine.color

import io.github.bookcut.studio.core.model.ColorGraphConnection
import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.ColorNodeType
import io.github.bookcut.studio.core.model.GamutMappingMethod
import io.github.bookcut.studio.core.model.KeyMixerMode
import io.github.bookcut.studio.core.model.QualifierMode
import io.github.bookcut.studio.core.model.ResolveColorSpace
import io.github.bookcut.studio.core.model.ResolveGammaCurve
import io.github.bookcut.studio.core.model.SplitterChannelMode
import io.github.bookcut.studio.core.model.ToneMappingMethod
import io.github.bookcut.studio.core.state.HighlightViewMode
import io.github.bookcut.studio.engine.color.ColorGradingEngine.NodeEvalOutput
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Color Node Graph DAG Topology, Mixer Nodes & Exact 26-Step Corrector Pipeline (`engine/color`).
 *
 * Implements:
 * 1. Reference-counted DAG evaluation ([evaluateGraphInternal]) evicting intermediate 32-bit float
 *    `NodeEvalOutput` planes immediately after their final downstream consumer, plus Highlight Matte
 *    preview modes (`COLOR` with optional RCM ODT, `BW_MATTE`, `DIFFERENCE`) and Alpha Output.
 * 2. Multi-branch mixer nodes: `PARALLEL_MIXER` ([evaluateParallelMixer] — commutative ancestor-delta blend),
 *    `LAYER_MIXER` ([evaluateLayerMixer] — bottom-most slot composites on top), `SPLITTER_COMBINER`
 *    ([evaluateSplitterCombiner] — `RGB`/`YUV`/`HSL`/`LAB`), `KEY_MIXER` ([evaluateKeyMixer]), & `OUTSIDE_NODE`.
 * 3. Exact 26-step intra-node corrector evaluation ([evaluateSingleCorrectorNode]), including ASC CDL
 *    `Slope/Offset/Power + Sat`, per-node analytical color spaces, selective channel bypass, and spill suppression.
 *
 * BookCut Studio カラーノードグラフ DAG トポロジー評価・各種ミキサー・厳密26ステップコレクター (`engine/color`)。
 * 1. 下流参照カウント付きメモ化DAG評価 ([evaluateGraphInternal]) により、不要になった32bit浮動小数点プレーンを即時解放し、
 *    ハイライトマット表示（`COLOR` / `BW_MATTE` / `DIFFERENCE`）およびアルファ出力をサポートします。
 * 2. 共通分岐祖先からの差分を可換合成するパラレルミキサー、最下段スロットを最前面合成するレイヤーミキサー、
 *    `RGB`/`YUV`/`HSL`/`LAB` 3チャンネル分離・統合を行うスプリッター/コンバイナー、キーミキサー、Outsideノードを実装。
 * 3. ASC CDL (`SOP + Sat`)・ノード別作業色空間・Step 1 クリーン入力基準セカンダリを含む厳密な26ステップ順序評価を実行します。
 */

// =========================================================================
// GRAPH TOPOLOGY & MIXER EVALUATION
// ノードグラフ DAG トポロジー解決およびパラレル/レイヤー/スプリッター/キーミキサー評価
// =========================================================================

internal fun ColorGradingEngine.evaluateGraphInternal(
    srcR: FloatArray,
    srcG: FloatArray,
    srcB: FloatArray,
    width: Int,
    height: Int,
    count: Int,
    graph: ColorNodeGraph,
    customLuts: Map<String, CubeLut3D>,
    allowSpatialOps: Boolean,
    highlightMatteNodeId: String?,
    highlightMode: HighlightViewMode = HighlightViewMode.COLOR,
    timelineColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
    lut3dInterpolation: String = "Tetrahedral",
    localClipFrame: Long = 0L,
    fullFrameHeight: Int = height,
    stripStartY: Int = 0,
    sourceAlphaReference: IntArray? = null,
    captureCleanNodeInputId: String? = null,
    capturedCleanNodeInputOut: MutableMap<String, IntArray>? = null,
    capturePerNodeOutputs: MutableMap<String, IntArray>? = null,
    highlightOdtOutSpace: ResolveColorSpace? = null,
    highlightOdtOutGamma: ResolveGammaCurve? = null,
    highlightOdtMaxInNits: Float = 1000f,
    highlightOdtMaxOutNits: Float = 100f
): Array<FloatArray> {
    val nodesById = graph.nodes.associateBy { it.id }
    val needBasePlanes = graph.nodes.any { it.enabled && it.type == ColorNodeType.PARALLEL_MIXER } ||
        (highlightMatteNodeId != null && highlightMode == HighlightViewMode.DIFFERENCE)
    val fullKey = FloatArray(count) { 1f }
    val sourceOutput = NodeEvalOutput(
        r = srcR,
        g = srcG,
        b = srcB,
        baseR = if (needBasePlanes) srcR else EMPTY_FLOAT_ARRAY,
        baseG = if (needBasePlanes) srcG else EMPTY_FLOAT_ARRAY,
        baseB = if (needBasePlanes) srcB else EMPTY_FLOAT_ARRAY,
        key = fullKey
    )

    val outConns = graph.connections
        .filter { !it.isKeyChannel && it.toNodeId == "output" }
        .sortedBy { it.inputSlotIndex }
    val terminalNodeId = if (outConns.isNotEmpty()) outConns.last().fromNodeId else graph.nodes.last().id
    val outKeyConn = if (graph.hasAlphaOutput) {
        graph.connections
            .filter { it.isKeyChannel && it.toNodeId == "output" }
            .sortedBy { it.inputSlotIndex }
            .lastOrNull()
    } else null

    fun packPlanesToArgb(rPlane: FloatArray, gPlane: FloatArray, bPlane: FloatArray): IntArray {
        val packed = IntArray(count)
        for (i in 0 until count) {
            val aBits = if (sourceAlphaReference != null && i < sourceAlphaReference.size) {
                sourceAlphaReference[i] and -0x1000000
            } else {
                0xFF shl 24
            }
            packed[i] = aBits or
                (safeRoundToByte(rPlane[i]) shl 16) or
                (safeRoundToByte(gPlane[i]) shl 8) or
                safeRoundToByte(bPlane[i])
        }
        return packed
    }

    fun findUpstreamSplitterForCombiner(combinerId: String): ColorNode? {
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(combinerId)
        visited.add(combinerId)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (c in graph.connections) {
                if (!c.isKeyChannel && c.toNodeId == cur && c.fromNodeId != "source" && visited.add(c.fromNodeId)) {
                    val cand = nodesById[c.fromNodeId]
                    if (cand != null && cand.type == ColorNodeType.SPLITTER_COMBINER) {
                        val inCnt = graph.connections.count { !it.isKeyChannel && it.toNodeId == cand.id }
                        if (inCnt < 3) return cand
                    }
                    queue.addLast(c.fromNodeId)
                }
            }
        }
        return null
    }

    fun findLowestCommonRgbAncestor(branchNodeIds: List<String>): String {
        if (branchNodeIds.isEmpty()) return "source"
        val branchDistMaps = branchNodeIds.map { startId ->
            val dist = HashMap<String, Int>()
            val queue = ArrayDeque<Pair<String, Int>>()
            dist[startId] = 0
            queue.addLast(startId to 0)
            while (queue.isNotEmpty()) {
                val (cur, d) = queue.removeFirst()
                if (cur == "source") continue
                val inConns = graph.connections.filter { !it.isKeyChannel && it.toNodeId == cur }
                if (inConns.isEmpty()) {
                    if ("source" !in dist) {
                        dist["source"] = d + 1
                        queue.addLast("source" to (d + 1))
                    }
                } else {
                    for (c in inConns) {
                        val prev = c.fromNodeId
                        if (prev !in dist) {
                            dist[prev] = d + 1
                            queue.addLast(prev to (d + 1))
                        }
                    }
                }
            }
            if ("source" !in dist) {
                dist["source"] = (dist.values.maxOrNull() ?: 0) + 1
            }
            dist
        }
        var common = branchDistMaps.first().keys.toSet()
        for (k in 1 until branchDistMaps.size) {
            common = common.intersect(branchDistMaps[k].keys)
        }
        if (common.isEmpty()) return "source"
        return common.minWithOrNull(
            compareBy<String> { cand -> branchDistMaps.sumOf { it[cand] ?: 1_000_000 } }
                .thenBy { cand -> if (cand == "source") 1 else 0 }
        ) ?: "source"
    }

    // Exact downstream read-count tracking so upstream NodeEvalOutput buffers are evicted
    // from memo immediately after their last downstream consumer finishes reading them.
    val remainingReads = HashMap<String, Int>(graph.nodes.size + 2)
    val countedSet = HashSet<String>(graph.nodes.size + 2)
    val parallelAncestorById = HashMap<String, String>()
    fun countReadsFrom(id: String) {
        remainingReads[id] = (remainingReads[id] ?: 0) + 1
        if (!countedSet.add(id)) return
        val n = nodesById[id] ?: return
        val rgbIn = graph.connections
            .filter { !it.isKeyChannel && it.toNodeId == n.id }
            .sortedBy { it.inputSlotIndex }
        val keyIn = graph.connections
            .filter { it.isKeyChannel && it.toNodeId == n.id }
            .sortedBy { it.inputSlotIndex }
        when (n.type) {
            ColorNodeType.PARALLEL_MIXER -> {
                rgbIn.forEach { countReadsFrom(it.fromNodeId) }
                keyIn.forEach { countReadsFrom(it.fromNodeId) }
                if (n.enabled && rgbIn.size > 1) {
                    val ancId = findLowestCommonRgbAncestor(rgbIn.map { it.fromNodeId })
                    parallelAncestorById[n.id] = ancId
                    if (ancId != "source") {
                        countReadsFrom(ancId)
                    }
                }
            }
            ColorNodeType.SPLITTER_COMBINER -> rgbIn.forEach { countReadsFrom(it.fromNodeId) }
            ColorNodeType.LAYER_MIXER -> {
                rgbIn.forEach { countReadsFrom(it.fromNodeId) }
                keyIn.forEach { countReadsFrom(it.fromNodeId) }
            }
            ColorNodeType.KEY_MIXER -> keyIn.forEach { countReadsFrom(it.fromNodeId) }
            ColorNodeType.SERIAL_CORRECTOR,
            ColorNodeType.OUTSIDE_NODE -> {
                rgbIn.firstOrNull()?.let { countReadsFrom(it.fromNodeId) }
                if (keyIn.isNotEmpty()) countReadsFrom(keyIn.first().fromNodeId)
            }
        }
    }
    countReadsFrom(terminalNodeId)
    if (outKeyConn != null) {
        countReadsFrom(outKeyConn.fromNodeId)
    }
    if (highlightMatteNodeId != null) {
        countReadsFrom(highlightMatteNodeId)
    }
    val wantCleanCapture = captureCleanNodeInputId != null &&
        capturedCleanNodeInputOut != null &&
        nodesById.containsKey(captureCleanNodeInputId)
    if (wantCleanCapture) {
        countReadsFrom(captureCleanNodeInputId!!)
    }
    if (capturePerNodeOutputs != null) {
        for (n in graph.nodes) {
            countReadsFrom(n.id)
        }
    }

    val memo = HashMap<String, NodeEvalOutput>(graph.nodes.size + 2)
    memo["source"] = sourceOutput
    val visiting = HashSet<String>()

    fun consumeNodeRead(id: String) {
        if (id == "source") return
        val rem = (remainingReads[id] ?: 1) - 1
        if (rem <= 0) {
            remainingReads.remove(id)
            memo.remove(id)
        } else {
            remainingReads[id] = rem
        }
    }

    fun extractSplitterChannel(upstream: NodeEvalOutput, splitterNode: ColorNode, slot: Int): NodeEvalOutput {
        val chIdx = slot.coerceIn(0, 2)
        val mono = FloatArray(count)
        val tmp = FloatArray(3)
        for (i in 0 until count) {
            tmp[0] = upstream.r[i]
            tmp[1] = upstream.g[i]
            tmp[2] = upstream.b[i]
            when (splitterNode.splitterMode) {
                SplitterChannelMode.RGB -> Unit
                SplitterChannelMode.YUV -> ColorScienceEngine.rgbToYuvInPlace(tmp)
                SplitterChannelMode.HSL -> ColorScienceEngine.rgbToHsl01InPlace(tmp)
                SplitterChannelMode.LAB -> ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                    rgb = tmp,
                    inSpace = timelineColorSpace,
                    inGamma = timelineGamma,
                    outSpace = ResolveColorSpace.CIE_LAB,
                    outGamma = ResolveGammaCurve.LINEAR
                )
            }
            mono[i] = tmp[chIdx]
        }
        return NodeEvalOutput(
            r = mono,
            g = mono.copyOf(),
            b = mono.copyOf(),
            baseR = if (needBasePlanes) mono else EMPTY_FLOAT_ARRAY,
            baseG = if (needBasePlanes) mono else EMPTY_FLOAT_ARRAY,
            baseB = if (needBasePlanes) mono else EMPTY_FLOAT_ARRAY,
            key = upstream.key
        )
    }

    fun evalNodeById(nodeId: String): NodeEvalOutput {
        memo[nodeId]?.let { cached ->
            consumeNodeRead(nodeId)
            return cached
        }
        if (!visiting.add(nodeId)) {
            return sourceOutput
        }
        val node = nodesById[nodeId]
        if (node == null) {
            visiting.remove(nodeId)
            return sourceOutput
        }

        val rgbInConns = graph.connections
            .filter { !it.isKeyChannel && it.toNodeId == node.id }
            .sortedBy { it.inputSlotIndex }
        val keyInConns = graph.connections
            .filter { it.isKeyChannel && it.toNodeId == node.id }
            .sortedBy { it.inputSlotIndex }

        fun evalRgbConn(conn: ColorGraphConnection): NodeEvalOutput {
            val upOut = evalNodeById(conn.fromNodeId)
            val upNode = nodesById[conn.fromNodeId]
            if (upNode != null && upNode.enabled && upNode.type == ColorNodeType.SPLITTER_COMBINER) {
                val upRgbInCount = graph.connections.count { !it.isKeyChannel && it.toNodeId == upNode.id }
                if (upRgbInCount < 3) {
                    return extractSplitterChannel(upOut, upNode, conn.fromChannelSlot)
                }
            }
            return upOut
        }

        val result = when (node.type) {
            ColorNodeType.PARALLEL_MIXER -> {
                val evalBranches = rgbInConns.map { evalRgbConn(it) }
                val evalKeys = keyInConns.map { evalNodeById(it.fromNodeId) }
                if (node.id == captureCleanNodeInputId && capturedCleanNodeInputOut != null) {
                    val up = evalBranches.firstOrNull() ?: sourceOutput
                    capturedCleanNodeInputOut[node.id] = packPlanesToArgb(up.r, up.g, up.b)
                }
                val splitAncestor = if (node.enabled && evalBranches.size > 1) {
                    val ancId = parallelAncestorById[node.id] ?: "source"
                    if (ancId == "source") sourceOutput else evalNodeById(ancId)
                } else {
                    sourceOutput
                }
                evaluateParallelMixer(
                    node = node,
                    rgbInConns = evalBranches,
                    keyInConns = evalKeys,
                    splitAncestor = splitAncestor,
                    fallback = sourceOutput,
                    count = count,
                    needBasePlanes = needBasePlanes
                )
            }
            ColorNodeType.LAYER_MIXER -> {
                val evalRgb = rgbInConns.map { conn -> conn to evalRgbConn(conn) }
                val evalKey = keyInConns.map { conn -> conn to evalNodeById(conn.fromNodeId) }
                if (node.id == captureCleanNodeInputId && capturedCleanNodeInputOut != null) {
                    val up = evalRgb.firstOrNull()?.second ?: sourceOutput
                    capturedCleanNodeInputOut[node.id] = packPlanesToArgb(up.r, up.g, up.b)
                }
                evaluateLayerMixer(
                    node = node,
                    rgbInConns = evalRgb,
                    keyInConns = evalKey,
                    fallback = sourceOutput,
                    count = count
                )
            }
            ColorNodeType.SPLITTER_COMBINER -> {
                val evalBranches = rgbInConns.map { evalRgbConn(it) }
                val upstreamSplitter = if (evalBranches.size >= 3) findUpstreamSplitterForCombiner(node.id) else null
                val effMode = when {
                    upstreamSplitter != null && !upstreamSplitter.enabled -> SplitterChannelMode.RGB
                    upstreamSplitter != null -> upstreamSplitter.splitterMode
                    else -> node.splitterMode
                }
                val recombined = evaluateSplitterCombiner(
                    node = node,
                    rgbInConns = evalBranches,
                    fallback = sourceOutput,
                    count = count,
                    effectiveMode = effMode,
                    timelineColorSpace = timelineColorSpace,
                    timelineGamma = timelineGamma
                )
                if (node.id == captureCleanNodeInputId && capturedCleanNodeInputOut != null) {
                    val up = if (evalBranches.size >= 3) recombined else (evalBranches.firstOrNull() ?: sourceOutput)
                    capturedCleanNodeInputOut[node.id] = packPlanesToArgb(up.r, up.g, up.b)
                }
                recombined
            }
            ColorNodeType.KEY_MIXER -> {
                val evalKeys = keyInConns.map { evalNodeById(it.fromNodeId) }
                if (node.id == captureCleanNodeInputId && capturedCleanNodeInputOut != null) {
                    capturedCleanNodeInputOut[node.id] = packPlanesToArgb(sourceOutput.r, sourceOutput.g, sourceOutput.b)
                }
                evaluateKeyMixer(
                    node = node,
                    keyInConns = evalKeys,
                    fallback = sourceOutput,
                    count = count
                )
            }
            ColorNodeType.SERIAL_CORRECTOR,
            ColorNodeType.OUTSIDE_NODE -> {
                val primaryUpstream = rgbInConns.firstOrNull()?.let { evalRgbConn(it) } ?: sourceOutput
                if (node.id == captureCleanNodeInputId && capturedCleanNodeInputOut != null) {
                    capturedCleanNodeInputOut[node.id] = packPlanesToArgb(
                        primaryUpstream.r,
                        primaryUpstream.g,
                        primaryUpstream.b
                    )
                }
                val rawKey: FloatArray? = when {
                    keyInConns.isNotEmpty() -> evalNodeById(keyInConns.first().fromNodeId).key
                    node.type == ColorNodeType.OUTSIDE_NODE && rgbInConns.isNotEmpty() -> primaryUpstream.key
                    else -> null
                }
                val effectiveInKey: FloatArray? = if (rawKey != null && node.type == ColorNodeType.OUTSIDE_NODE) {
                    // Outside Node automatically inverts upstream key input!
                    FloatArray(count) { i -> (1f - rawKey[i]).coerceIn(0f, 1f) }
                } else {
                    rawKey
                }
                evaluateSingleCorrectorNode(
                    node = node,
                    inR = primaryUpstream.r,
                    inG = primaryUpstream.g,
                    inB = primaryUpstream.b,
                    inKey = effectiveInKey,
                    width = width,
                    height = height,
                    count = count,
                    customLuts = customLuts,
                    allowSpatialOps = allowSpatialOps,
                    timelineColorSpace = timelineColorSpace,
                    timelineGamma = timelineGamma,
                    lut3dInterpolation = lut3dInterpolation,
                    localClipFrame = localClipFrame,
                    needBasePlanes = needBasePlanes,
                    fullFrameHeight = fullFrameHeight,
                    stripStartY = stripStartY
                )
            }
        }

        if (capturePerNodeOutputs != null) {
            capturePerNodeOutputs[node.id] = packPlanesToArgb(result.r, result.g, result.b)
        }

        visiting.remove(nodeId)
        memo[nodeId] = result
        consumeNodeRead(nodeId)
        return result
    }

    // Evaluate terminal connection(s) feeding "output"
    val terminal = if (outConns.isNotEmpty()) {
        val conn = outConns.last()
        val upOut = evalNodeById(conn.fromNodeId)
        val upNode = nodesById[conn.fromNodeId]
        if (upNode != null && upNode.enabled && upNode.type == ColorNodeType.SPLITTER_COMBINER) {
            val upRgbInCount = graph.connections.count { !it.isKeyChannel && it.toNodeId == upNode.id }
            if (upRgbInCount < 3) extractSplitterChannel(upOut, upNode, conn.fromChannelSlot) else upOut
        } else {
            upOut
        }
    } else {
        evalNodeById(graph.nodes.last().id)
    }

    if (wantCleanCapture) {
        val capId = captureCleanNodeInputId!!
        if (!capturedCleanNodeInputOut!!.containsKey(capId)) {
            evalNodeById(capId)
        } else {
            consumeNodeRead(capId)
        }
    }
    if (capturePerNodeOutputs != null) {
        for (n in graph.nodes) {
            if (!capturePerNodeOutputs.containsKey(n.id)) {
                evalNodeById(n.id)
            } else {
                consumeNodeRead(n.id)
            }
        }
    }

    // Shift+H / Alt+Shift+H / Ctrl+Shift+H Highlight Matte preview modes
    if (highlightMatteNodeId != null) {
        val targetOut = evalNodeById(highlightMatteNodeId)
        val hlR = FloatArray(count)
        val hlG = FloatArray(count)
        val hlB = FloatArray(count)
        when (highlightMode) {
            HighlightViewMode.OFF -> {
                if (outKeyConn != null) {
                    val keyOutNode = evalNodeById(outKeyConn.fromNodeId)
                    return arrayOf(terminal.r, terminal.g, terminal.b, keyOutNode.key)
                }
                return arrayOf(terminal.r, terminal.g, terminal.b)
            }
            HighlightViewMode.COLOR -> {
                val applyHlOdt = highlightOdtOutSpace != null && highlightOdtOutGamma != null &&
                    (highlightOdtOutSpace != timelineColorSpace || highlightOdtOutGamma != timelineGamma)
                val tmpRgb = if (applyHlOdt) FloatArray(3) else EMPTY_FLOAT_ARRAY
                for (i in 0 until count) {
                    val m = targetOut.key[i].coerceIn(0f, 1f)
                    if (m <= EPS) {
                        hlR[i] = 0.5f
                        hlG[i] = 0.5f
                        hlB[i] = 0.5f
                    } else {
                        var cr = targetOut.r[i]
                        var cg = targetOut.g[i]
                        var cb = targetOut.b[i]
                        if (applyHlOdt) {
                            tmpRgb[0] = cr; tmpRgb[1] = cg; tmpRgb[2] = cb
                            ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                                rgb = tmpRgb,
                                inSpace = timelineColorSpace,
                                inGamma = timelineGamma,
                                outSpace = highlightOdtOutSpace!!,
                                outGamma = highlightOdtOutGamma!!,
                                toneMapping = ToneMappingMethod.DAVINCI,
                                maxInputNits = highlightOdtMaxInNits,
                                maxOutputNits = highlightOdtMaxOutNits,
                                gamutMapping = GamutMappingMethod.SATURATION_COMPRESSION
                            )
                            cr = tmpRgb[0]; cg = tmpRgb[1]; cb = tmpRgb[2]
                        }
                        hlR[i] = 0.5f * (1f - m) + cr * m
                        hlG[i] = 0.5f * (1f - m) + cg * m
                        hlB[i] = 0.5f * (1f - m) + cb * m
                    }
                }
            }
            HighlightViewMode.BW_MATTE -> {
                for (i in 0 until count) {
                    val m = targetOut.key[i].coerceIn(0f, 1f)
                    hlR[i] = m
                    hlG[i] = m
                    hlB[i] = m
                }
            }
            HighlightViewMode.DIFFERENCE -> {
                for (i in 0 until count) {
                    hlR[i] = (0.5f + (targetOut.r[i] - targetOut.baseR[i]) * 2f).coerceIn(0f, 1f)
                    hlG[i] = (0.5f + (targetOut.g[i] - targetOut.baseG[i]) * 2f).coerceIn(0f, 1f)
                    hlB[i] = (0.5f + (targetOut.b[i] - targetOut.baseB[i]) * 2f).coerceIn(0f, 1f)
                }
            }
        }
        return arrayOf(hlR, hlG, hlB)
    }

    if (outKeyConn != null) {
        val keyOutNode = evalNodeById(outKeyConn.fromNodeId)
        return arrayOf(terminal.r, terminal.g, terminal.b, keyOutNode.key)
    }

    return arrayOf(terminal.r, terminal.g, terminal.b)
}

/**
 * Parallel Mixer commutatively blends upstream delta adjustments
 * relative to the lowest common split ancestor `(ancR, ancG, ancB)`:
 * - Multi-node parallel chains (`Split -> N2a -> N2b -> ParallelMixer`) measure full branch deltas from `splitAncestor`.
 * - Unity branches (`max(|dR|, |dG|, |dB|) <= 1e-5f`) contribute `0` to active overlap weight so `Alt+P` produces zero shift.
 * - Disjoint Power Window / Qualifier branches apply at 100% strength while overlapping active branches blend smoothly.
 * - Honors external Blue Key input (`keyInConns`) + `keyOutputGain` / `keyOutputOffset` / `keyOutputInvert`.
 * - 最小共通分岐祖先 `(ancR, ancG, ancB)` からの各ブランチ差分 `ΔRGB` を可換合成します（未変更ブランチの重みはゼロ）。
 */
internal fun ColorGradingEngine.evaluateParallelMixer(
    node: ColorNode,
    rgbInConns: List<NodeEvalOutput>,
    keyInConns: List<NodeEvalOutput> = emptyList(),
    splitAncestor: NodeEvalOutput,
    fallback: NodeEvalOutput,
    count: Int,
    needBasePlanes: Boolean = true
): NodeEvalOutput {
    if (rgbInConns.isEmpty()) return fallback
    if (!node.enabled || rgbInConns.size == 1) return rgbInConns.first()

    val k = rgbInConns.size
    val invK = 1f / k.toFloat()
    val ancR = splitAncestor.r
    val ancG = splitAncestor.g
    val ancB = splitAncestor.b
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val baseR = if (needBasePlanes) FloatArray(count) else EMPTY_FLOAT_ARRAY
    val baseG = if (needBasePlanes) FloatArray(count) else EMPTY_FLOAT_ARRAY
    val baseB = if (needBasePlanes) FloatArray(count) else EMPTY_FLOAT_ARRAY
    val outKey = FloatArray(count)
    val gain = node.keyOutputGain.coerceIn(0f, 2f)
    val extKeyArr = keyInConns.firstOrNull()?.key

    for (i in 0 until count) {
        val bR = ancR[i]
        val bG = ancG[i]
        val bB = ancB[i]
        var sumDeltaR = 0f
        var sumDeltaG = 0f
        var sumDeltaB = 0f
        var activeWeight = 0f
        var sumActiveKey = 0f
        var activeKeyBranches = 0
        for (bIdx in 0 until k) {
            val branch = rgbInConns[bIdx]
            val dR = branch.r[i] - bR
            val dG = branch.g[i] - bG
            val dB = branch.b[i] - bB
            val maxDelta = max(abs(dR), max(abs(dG), abs(dB)))
            if (maxDelta > 1e-5f) {
                sumDeltaR += dR
                sumDeltaG += dG
                sumDeltaB += dB
                val brKey = if (branch.key.isNotEmpty()) branch.key[i].coerceIn(0f, 1f) else 1f
                val effKey = if (brKey > 1e-5f) brKey else 1f
                val ramp = ((maxDelta - 1e-5f) / 1e-3f).coerceIn(0f, 1f)
                activeWeight += effKey * ramp
                sumActiveKey += brKey
                activeKeyBranches++
            }
        }
        if (needBasePlanes) {
            baseR[i] = bR
            baseG[i] = bG
            baseB[i] = bB
        }
        val inK = if (extKeyArr != null && i < extKeyArr.size) {
            var kv = extKeyArr[i] * node.keyInputGain + node.keyInputOffset
            if (node.keyInputInvert) kv = 1f - kv
            kv.coerceIn(0f, 1f)
        } else {
            1f
        }
        var mixMask = inK * gain + node.keyOutputOffset
        if (node.keyOutputInvert) mixMask = 1f - mixMask
        mixMask = mixMask.coerceIn(0f, 2f)

        val denom = max(1f, activeWeight)
        outR[i] = bR + (sumDeltaR / denom) * mixMask
        outG[i] = bG + (sumDeltaG / denom) * mixMask
        outB[i] = bB + (sumDeltaB / denom) * mixMask
        val branchKeyVal = if (activeKeyBranches > 0) {
            sumActiveKey / activeKeyBranches.toFloat()
        } else {
            var sk = 0f
            for (bIdx in 0 until k) {
                val bk = rgbInConns[bIdx].key
                sk += if (bk.isNotEmpty()) bk[i] else 1f
            }
            sk * invK
        }
        val baseKeyVal = if (extKeyArr != null) (branchKeyVal * inK) else branchKeyVal
        var kOut = baseKeyVal * gain + node.keyOutputOffset
        if (node.keyOutputInvert) kOut = 1f - kOut
        outKey[i] = kOut.coerceIn(0f, 1f)
    }
    return NodeEvalOutput(outR, outG, outB, baseR, baseG, baseB, outKey)
}

/**
 * Layer Mixer composites in ascending `inputSlotIndex` order so the
 * BOTTOM-MOST input connector (highest `inputSlotIndex`) has the HIGHEST visual priority (top layer)!
 * `inputSlotIndex` 昇順に重ね合わせることで、最下段コネクタを最上位レイヤーとしてブレンド合成します。
 */
internal fun ColorGradingEngine.evaluateLayerMixer(
    node: ColorNode,
    rgbInConns: List<Pair<ColorGraphConnection, NodeEvalOutput>>,
    keyInConns: List<Pair<ColorGraphConnection, NodeEvalOutput>>,
    fallback: NodeEvalOutput,
    count: Int
): NodeEvalOutput {
    if (rgbInConns.isEmpty()) return fallback
    if (!node.enabled) return rgbInConns.first().second

    val sorted = rgbInConns.sortedBy { it.first.inputSlotIndex }
    val keyBySlot = keyInConns.associate { it.first.inputSlotIndex to it.second.key }
    val keyByFromNode = keyInConns.associate { it.first.fromNodeId to it.second.key }

    val bottomBg = sorted.first().second
    val accR = bottomBg.r.copyOf()
    val accG = bottomBg.g.copyOf()
    val accB = bottomBg.b.copyOf()
    val accKey = bottomBg.key.copyOf()

    for (layerIdx in 1 until sorted.size) {
        val (conn, fgOut) = sorted[layerIdx]
        val explicitKey = keyBySlot[conn.inputSlotIndex] ?: keyByFromNode[conn.fromNodeId]
        val layerAlphaArr = explicitKey ?: fgOut.key

        for (i in 0 until count) {
            var alpha = layerAlphaArr[i] * node.keyOutputGain + node.keyOutputOffset
            if (node.keyOutputInvert) alpha = 1f - alpha
            alpha = alpha.coerceIn(0f, 1f)
            if (alpha <= 0f) continue
            val br = accR[i]
            val bg = accG[i]
            val bb = accB[i]
            val fr = fgOut.r[i]
            val fg = fgOut.g[i]
            val fb = fgOut.b[i]

            val blendedR = evalCompositeChannel(br, fr, br, bg, bb, fr, fg, fb, 0, node.layerCompositeMode)
            val blendedG = evalCompositeChannel(bg, fg, br, bg, bb, fr, fg, fb, 1, node.layerCompositeMode)
            val blendedB = evalCompositeChannel(bb, fb, br, bg, bb, fr, fg, fb, 2, node.layerCompositeMode)

            accR[i] = br + (blendedR - br) * alpha
            accG[i] = bg + (blendedG - bg) * alpha
            accB[i] = bb + (blendedB - bb) * alpha
            accKey[i] = max(accKey[i], alpha)
        }
    }

    return NodeEvalOutput(
        r = accR,
        g = accG,
        b = accB,
        baseR = bottomBg.baseR,
        baseG = bottomBg.baseG,
        baseB = bottomBg.baseB,
        key = accKey
    )
}

/**
 * Splitter/Combiner recombines 3 channel branches (`RGB`, `YUV`, `HSL`, or `LAB`),
 * or passes upstream RGB through when acting as the upstream 1-input Splitter node.
 */
internal fun ColorGradingEngine.evaluateSplitterCombiner(
    node: ColorNode,
    rgbInConns: List<NodeEvalOutput>,
    fallback: NodeEvalOutput,
    count: Int,
    effectiveMode: SplitterChannelMode = node.splitterMode,
    timelineColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4
): NodeEvalOutput {
    if (rgbInConns.isEmpty()) return fallback
    // Always recombine 3-channel branches even when !node.enabled so disabling Combiner never outputs monochrome Ch0!
    if (rgbInConns.size < 3) return rgbInConns.first()
    val ch0 = rgbInConns[0]
    val ch1 = rgbInConns[1]
    val ch2 = rgbInConns[2]
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val tmp = FloatArray(3)
    for (i in 0 until count) {
        tmp[0] = ch0.r[i]
        tmp[1] = ch1.g[i]
        tmp[2] = ch2.b[i]
        when (effectiveMode) {
            SplitterChannelMode.RGB -> Unit
            SplitterChannelMode.YUV -> ColorScienceEngine.yuvToRgbInPlace(tmp)
            SplitterChannelMode.HSL -> ColorScienceEngine.hsl01ToRgbInPlace(tmp)
            SplitterChannelMode.LAB -> ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                rgb = tmp,
                inSpace = ResolveColorSpace.CIE_LAB,
                inGamma = ResolveGammaCurve.LINEAR,
                outSpace = timelineColorSpace,
                outGamma = timelineGamma
            )
        }
        outR[i] = tmp[0]
        outG[i] = tmp[1]
        outB[i] = tmp[2]
    }
    return NodeEvalOutput(
        r = outR,
        g = outG,
        b = outB,
        baseR = ch0.baseR,
        baseG = ch1.baseG,
        baseB = ch2.baseB,
        key = ch0.key
    )
}

/**
 * Key Mixer (`Alt+K`) combines multiple upstream Blue Key / Matte inputs
 * via `ADD`, `SUBTRACT`, `INTERSECT`, `MAX`, or `MIN`, plus Key Output Gain / Offset / Invert.
 */
internal fun ColorGradingEngine.evaluateKeyMixer(
    node: ColorNode,
    keyInConns: List<NodeEvalOutput>,
    fallback: NodeEvalOutput,
    count: Int
): NodeEvalOutput {
    if (keyInConns.isEmpty()) return fallback
    if (!node.enabled) return keyInConns.first()
    val outKey = FloatArray(count)
    for (i in 0 until count) {
        var acc = keyInConns[0].key[i].coerceIn(0f, 1f)
        for (k in 1 until keyInConns.size) {
            val next = keyInConns[k].key[i].coerceIn(0f, 1f)
            acc = when (node.keyMixerMode) {
                KeyMixerMode.ADD -> (acc + next).coerceIn(0f, 1f)
                KeyMixerMode.SUBTRACT -> (acc - next).coerceIn(0f, 1f)
                KeyMixerMode.INTERSECT, KeyMixerMode.MIN -> min(acc, next)
                KeyMixerMode.MAX -> max(acc, next)
            }
        }
        var finalK = acc * node.keyOutputGain + node.keyOutputOffset
        if (node.keyOutputInvert) finalK = 1f - finalK
        outKey[i] = finalK.coerceIn(0f, 1f)
    }
    return NodeEvalOutput(
        r = fallback.r,
        g = fallback.g,
        b = fallback.b,
        baseR = fallback.baseR,
        baseG = fallback.baseG,
        baseB = fallback.baseB,
        key = outKey
    )
}

// =========================================================================
// EXACT 26-STEP INTRA-NODE CORRECTOR EVALUATION
// ノード内部の厳密な26ステップ・コレクター処理パイプライン
// =========================================================================

internal fun ColorGradingEngine.evaluateSingleCorrectorNode(
    node: ColorNode,
    inR: FloatArray,
    inG: FloatArray,
    inB: FloatArray,
    inKey: FloatArray?,
    width: Int,
    height: Int,
    count: Int,
    customLuts: Map<String, CubeLut3D>,
    allowSpatialOps: Boolean,
    timelineColorSpace: ResolveColorSpace = ResolveColorSpace.REC_709,
    timelineGamma: ResolveGammaCurve = ResolveGammaCurve.GAMMA_2_4,
    lut3dInterpolation: String = "Tetrahedral",
    localClipFrame: Long = 0L,
    needBasePlanes: Boolean = true,
    fullFrameHeight: Int = height,
    stripStartY: Int = 0
): NodeEvalOutput {
    // Step 1: Node Input
    if (!node.enabled) {
        val passthroughKey = inKey?.copyOf() ?: FloatArray(count) { 1f }
        return NodeEvalOutput(
            r = inR.copyOf(),
            g = inG.copyOf(),
            b = inB.copyOf(),
            baseR = if (needBasePlanes) inR else EMPTY_FLOAT_ARRAY,
            baseG = if (needBasePlanes) inG else EMPTY_FLOAT_ARRAY,
            baseB = if (needBasePlanes) inB else EMPTY_FLOAT_ARRAY,
            key = passthroughKey
        )
    }

    var rArr = inR.copyOf()
    var gArr = inG.copyOf()
    var bArr = inB.copyOf()

    // Optional Per-Node Color Space & Gamma Conversion
    // Note: For HSV / YUV per-node working space, only linearize/re-encode gamma when node.nodeGamma != USE_TIMELINE.
    val effNodeSpace = if (node.nodeColorSpace == ResolveColorSpace.USE_TIMELINE) timelineColorSpace else node.nodeColorSpace
    val effNodeGamma = if (node.nodeGamma == ResolveGammaCurve.USE_TIMELINE) timelineGamma else node.nodeGamma
    val nodeTransferGamma = if (
        (effNodeSpace == ResolveColorSpace.HSV || effNodeSpace == ResolveColorSpace.YUV) &&
        node.nodeGamma == ResolveGammaCurve.USE_TIMELINE
    ) {
        ResolveGammaCurve.USE_TIMELINE
    } else {
        effNodeGamma
    }
    val useCustomNodeSpace = effNodeSpace != timelineColorSpace || effNodeGamma != timelineGamma
    if (useCustomNodeSpace) {
        runParallelPixelChunks(count) { startIdx, endIdx ->
            val tmp = FloatArray(3)
            for (i in startIdx until endIdx) {
                tmp[0] = rArr[i]; tmp[1] = gArr[i]; tmp[2] = bArr[i]
                ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                    rgb = tmp,
                    inSpace = timelineColorSpace,
                    inGamma = timelineGamma,
                    outSpace = effNodeSpace,
                    outGamma = nodeTransferGamma
                )
                rArr[i] = tmp[0]; gArr[i] = tmp[1]; bArr[i] = tmp[2]
            }
        }
    }

    // Preserve pre-grade node-space channels when selective Channels 1/2/3 are disabled
    val origCh1 = if (!node.enableChannel1) rArr.copyOf() else null
    val origCh2 = if (!node.enableChannel2) gArr.copyOf() else null
    val origCh3 = if (!node.enableChannel3) bArr.copyOf() else null

    // Step 2: Camera RAW Decode Adjustments (Exposure EV, Color Temp 5600K unity, Tint, Highlight Recovery, Sharpness 10.0 unity)
    val hasRawAdjustments = abs(node.rawExposureEv) > EPS ||
        abs(node.rawColorTemp - 5600f) > 5f ||
        abs(node.rawTint) > EPS ||
        node.rawHighlightRecovery ||
        abs(node.rawSharpness - 10f) > 0.05f
    if (hasRawAdjustments) {
        val evGain = 2f.pow(node.rawExposureEv.coerceIn(-5f, 5f))
        val rawTempNorm = ((node.rawColorTemp - 5600f) / 4400f).coerceIn(-1.5f, 1.5f)
        val rawTintNorm = (node.rawTint / 150f).coerceIn(-1.5f, 1.5f)
        val rawWbR = (1f + 0.30f * rawTempNorm + 0.12f * rawTintNorm).coerceAtLeast(0.1f) * evGain
        val rawWbG = (1f - 0.04f * rawTempNorm - 0.22f * rawTintNorm).coerceAtLeast(0.1f) * evGain
        val rawWbB = (1f - 0.32f * rawTempNorm + 0.12f * rawTintNorm).coerceAtLeast(0.1f) * evGain
        for (i in 0 until count) {
            var rr = rArr[i] * rawWbR
            var gg = gArr[i] * rawWbG
            var bb = bArr[i] * rawWbB
            if (node.rawHighlightRecovery) {
                val maxCh = maxOf(rr, gg, bb)
                if (maxCh > 0.85f) {
                    val t = ((maxCh - 0.85f) / 0.65f).coerceIn(0f, 1f)
                    val avg = (rr + gg + bb) / 3f
                    rr += (avg - rr) * 0.45f * t
                    gg += (avg - gg) * 0.45f * t
                    bb += (avg - bb) * 0.45f * t
                }
            }
            rArr[i] = rr
            gArr[i] = gg
            bArr[i] = bb
        }
        if (allowSpatialOps && width >= 3 && height >= 3 && abs(node.rawSharpness - 10f) > 0.05f) {
            // RAW Sharpness unity = 10.0 (0..100 scale)
            val rawDetail = ((node.rawSharpness - 10f) * 1.1f).coerceIn(-40f, 100f)
            applyMidtoneDetail(rArr, gArr, bArr, width, height, rawDetail)
        }
    }

    // Step 3: Spatial Noise Reduction (Temporal NR -> Spatial NR)
    if (allowSpatialOps && width >= 3 && height >= 3 &&
        (node.spatialNrLuma > EPS || node.spatialNrChroma > EPS)
    ) {
        val radiusBoost = when (node.spatialNrRadius) {
            "Large" -> 1.35f
            "Medium" -> 1.15f
            else -> 1.0f
        }
        applySpatialNoiseReduction(rArr, gArr, bArr, width, height, node.spatialNrLuma * radiusBoost, node.spatialNrChroma * radiusBoost)
    }

    // Step 4: Node Visual FX (Halation, Film Grain, Film Look Creator, Glow, Vignette, Dehaze, Blur)
    if (node.nodeEffects.isNotEmpty()) {
        for (fx in node.nodeEffects) {
            if (fx.enabled) {
                applyNodeResolveFx(rArr, gArr, bArr, width, height, count, fx, allowSpatialOps)
            }
        }
    }

    // Step 9: Shadow & Highlight Recovery
    val hasShadHigh = abs(node.shadows) > EPS || abs(node.highlights) > EPS
    if (hasShadHigh) {
        val shAmt = (node.shadows / 100f) * 0.45f
        val hiAmt = (node.highlights / 100f) * 0.45f
        for (i in 0 until count) {
            val r = rArr[i]
            val g = gArr[i]
            val b = bArr[i]
            val lum = (LUMA_R * r + LUMA_G * g + LUMA_B * b).coerceIn(0f, 1f)
            val sw = (1f - lum) * (1f - lum)
            val hw = lum * lum
            val delta = shAmt * sw + hiAmt * hw
            rArr[i] = r + delta
            gArr[i] = g + delta
            bArr[i] = b + delta
        }
    }

    // Step 10: Midtone Detail + HDR Midtone Detail
    val totalMidDetail = node.midtoneDetail + node.hdrPalette.midtoneDetail
    if (allowSpatialOps && width >= 3 && height >= 3 && abs(totalMidDetail) > EPS) {
        applyMidtoneDetail(rArr, gArr, bArr, width, height, totalMidDetail)
    }

    // Pre-resolve LUT & Curve flags outside tight per-pixel loop
    val activeLut: CubeLut3D? = resolveNodeLut(node, customLuts)
    val hasCst = node.cst.enabled
    val hasColorBoost = abs(node.colorBoost) > EPS
    val hasTempTint = abs(node.temp) > EPS || abs(node.tint) > EPS
    val hasHdr = !isHdrIdentity(node)
    val cdlSpec = node.ascCdl
    val hasAscCdl = cdlSpec != null
    val hasPrimaries = cdlSpec == null && (
        abs(node.liftY) > EPS || abs(node.liftR) > EPS || abs(node.liftG) > EPS || abs(node.liftB) > EPS ||
            abs(node.gammaY) > EPS || abs(node.gammaR) > EPS || abs(node.gammaG) > EPS || abs(node.gammaB) > EPS ||
            abs(node.gainY - 1f) > EPS || abs(node.gainR - 1f) > EPS || abs(node.gainG - 1f) > EPS || abs(node.gainB - 1f) > EPS
        )
    val hasContrast = abs(node.contrast - 1f) > EPS
    val intY = (node.curveIntensityY / 100f).coerceIn(0f, 1f)
    val intR = (node.curveIntensityR / 100f).coerceIn(0f, 1f)
    val intG = (node.curveIntensityG / 100f).coerceIn(0f, 1f)
    val intB = (node.curveIntensityB / 100f).coerceIn(0f, 1f)
    val hasCurveY = !isIdentityCurve(node.customCurveLuma) && intY > EPS
    val hasCurveR = !isIdentityCurve(node.customCurveR) && intR > EPS
    val hasCurveG = !isIdentityCurve(node.customCurveG) && intG > EPS
    val hasCurveB = !isIdentityCurve(node.customCurveB) && intB > EPS
    val sortedCurveY = if (hasCurveY) node.customCurveLuma.sortedBy { it.x } else emptyList()
    val sortedCurveR = if (hasCurveR) node.customCurveR.sortedBy { it.x } else emptyList()
    val sortedCurveG = if (hasCurveG) node.customCurveG.sortedBy { it.x } else emptyList()
    val sortedCurveB = if (hasCurveB) node.customCurveB.sortedBy { it.x } else emptyList()

    // Step 20 Secondary HSL / Luma / Sat Curves
    val hasHueVsHue = !isFlatMidCurve(node.hueVsHueCurve)
    val hasHueVsSat = !isFlatMidCurve(node.hueVsSatCurve)
    val hasHueVsLum = !isFlatMidCurve(node.hueVsLumCurve)
    val hasLumVsSat = !isFlatMidCurve(node.lumVsSatCurve)
    val hasSatVsSat = !isFlatMidCurve(node.satVsSatCurve)
    val hasSatVsLum = !isFlatMidCurve(node.satVsLumCurve)
    val hasAnySecondaryCurve = hasHueVsHue || hasHueVsSat || hasHueVsLum || hasLumVsSat || hasSatVsSat || hasSatVsLum
    val periodicHvH = if (hasHueVsHue) buildPeriodicHueSpline(node.hueVsHueCurve) else emptyList()
    val periodicHvS = if (hasHueVsSat) buildPeriodicHueSpline(node.hueVsSatCurve) else emptyList()
    val periodicHvL = if (hasHueVsLum) buildPeriodicHueSpline(node.hueVsLumCurve) else emptyList()
    val sortedLvS = if (hasLumVsSat) node.lumVsSatCurve.sortedBy { it.x } else emptyList()
    val sortedSvS = if (hasSatVsSat) node.satVsSatCurve.sortedBy { it.x } else emptyList()
    val sortedSvL = if (hasSatVsLum) node.satVsLumCurve.sortedBy { it.x } else emptyList()

    val offR = (node.offsetR - 25f) * 0.01f
    val offG = (node.offsetG - 25f) * 0.01f
    val offB = (node.offsetB - 25f) * 0.01f
    val hasOffset = abs(offR) > EPS || abs(offG) > EPS || abs(offB) > EPS
    val hasLogWheels = abs(node.logShadowR) > EPS || abs(node.logShadowG) > EPS || abs(node.logShadowB) > EPS ||
        abs(node.logMidtoneR) > EPS || abs(node.logMidtoneG) > EPS || abs(node.logMidtoneB) > EPS ||
        abs(node.logHighlightR) > EPS || abs(node.logHighlightG) > EPS || abs(node.logHighlightB) > EPS

    val effSat = if (cdlSpec != null) 50f else node.saturation
    val hasHueSat = abs(node.hue - 50f) > EPS || abs(effSat - 50f) > EPS
    val hueRad = ((node.hue - 50f) / 50f) * PI.toFloat()
    val cosHue = cos(hueRad)
    val sinHue = sin(hueRad)
    val satScale = (effSat / 50f).coerceAtLeast(0f)

    val hasColorSlice = !isIdentityColorSlice(node.colorSlice)
    val hasGlobalWarper = abs(node.warperHueShift) > EPS || abs(node.warperChromaScale - 1f) > EPS
    val hasMeshWarper = node.colorWarper.points.any { abs(it.dAngleOrChroma) > EPS || abs(it.dRadiusOrLuma) > EPS } ||
        node.colorWarper.chromaLumaPoints.any { abs(it.dAngleOrChroma) > EPS || abs(it.dRadiusOrLuma) > EPS }
    val warperRad = (node.warperHueShift * PI.toFloat()) / 180f
    val cosWarp = cos(warperRad)
    val sinWarp = sin(warperRad)

    val hasRgbMixer = node.rgbMonochrome ||
        abs(node.rgbOutRR - 1f) > EPS || abs(node.rgbOutRG) > EPS || abs(node.rgbOutRB) > EPS ||
        abs(node.rgbOutGR) > EPS || abs(node.rgbOutGG - 1f) > EPS || abs(node.rgbOutGB) > EPS ||
        abs(node.rgbOutBR) > EPS || abs(node.rgbOutBG) > EPS || abs(node.rgbOutBB - 1f) > EPS

    val hasSoftClip = node.softClipLow > EPS || node.softClipHigh > EPS ||
        (!node.softClipGangRgb && (
            node.softClipLowR > EPS || node.softClipLowG > EPS || node.softClipLowB > EPS ||
                node.softClipHighR > EPS || node.softClipHighG > EPS || node.softClipHighB > EPS
            ))

    val anyPerPixelColorStep = hasColorBoost || hasTempTint || hasHdr || hasAscCdl || hasPrimaries ||
        hasContrast || hasCurveY || hasCurveR || hasCurveG || hasCurveB ||
        hasOffset || hasLogWheels || hasHueSat || activeLut != null || hasCst ||
        hasAnySecondaryCurve || hasColorSlice || hasGlobalWarper || hasMeshWarper ||
        hasRgbMixer || hasSoftClip

    if (anyPerPixelColorStep) {
        val lumMixFrac = (node.lumMix / 100f).coerceIn(0f, 1f)
        val tNorm = (node.temp / 4000f).coerceIn(-2f, 2f)
        val mNorm = (node.tint / 150f).coerceIn(-2f, 2f)
        val wbR = (1f + 0.32f * tNorm + 0.14f * mNorm).coerceAtLeast(0.05f)
        val wbG = (1f - 0.04f * tNorm - 0.24f * mNorm).coerceAtLeast(0.05f)
        val wbB = (1f - 0.34f * tNorm + 0.14f * mNorm).coerceAtLeast(0.05f)
        val hdrWorkingGamma = if (
            effNodeSpace == ResolveColorSpace.HSV ||
            effNodeSpace == ResolveColorSpace.YUV ||
            effNodeSpace == ResolveColorSpace.CIE_LAB
        ) {
            ResolveGammaCurve.LINEAR
        } else {
            effNodeGamma
        }

        runParallelPixelChunks(count) { startIdx, endIdx ->
            val tmpRgb = FloatArray(3)
            for (i in startIdx until endIdx) {
                var r = rArr[i]
                var g = gArr[i]
                var b = bArr[i]

                // Step 11: Color Boost
                if (hasColorBoost) {
                    val lum = LUMA_R * r + LUMA_G * g + LUMA_B * b
                    val chroma = (maxOf(r, g, b) - minOf(r, g, b)).coerceIn(0f, 1f)
                    val vibWeight = (1f - chroma) * (1f - 0.5f * chroma)
                    val boost = (1f + (node.colorBoost / 100f) * vibWeight).coerceAtLeast(0f)
                    r = lum + (r - lum) * boost
                    g = lum + (g - lum) * boost
                    b = lum + (b - lum) * boost
                }

                // Step 12: Temperature / Tint
                if (hasTempTint) {
                    r *= wbR
                    g *= wbG
                    b *= wbB
                }

                // Step 13: HDR Palette — Global & 6 Photometric EV Zones
                if (hasHdr) {
                    applyHdrPalettePixelInto(r, g, b, node, hdrWorkingGamma, tmpRgb)
                    r = tmpRgb[0]
                    g = tmpRgb[1]
                    b = tmpRgb[2]
                }

                // Step 14: Exact ASC CDL SOP+Sat (when present) OR Primaries Lift / Gamma / Gain + YRGB Lum Mix
                if (cdlSpec != null) {
                    r = (r * cdlSpec.slopeR + cdlSpec.offsetR).coerceIn(0f, 1f).pow(cdlSpec.powerR.coerceAtLeast(0.05f))
                    g = (g * cdlSpec.slopeG + cdlSpec.offsetG).coerceIn(0f, 1f).pow(cdlSpec.powerG.coerceAtLeast(0.05f))
                    b = (b * cdlSpec.slopeB + cdlSpec.offsetB).coerceIn(0f, 1f).pow(cdlSpec.powerB.coerceAtLeast(0.05f))
                    if (abs(cdlSpec.saturation - 1f) > 1e-4f) {
                        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                        r = (luma + (r - luma) * cdlSpec.saturation).coerceIn(0f, 1f)
                        g = (luma + (g - luma) * cdlSpec.saturation).coerceIn(0f, 1f)
                        b = (luma + (b - luma) * cdlSpec.saturation).coerceIn(0f, 1f)
                    }
                } else if (hasPrimaries) {
                    val yIn = LUMA_R * r + LUMA_G * g + LUMA_B * b
                    val rgbR = applyPrimaryChannel(r, node.liftR + node.liftY, node.gammaR + node.gammaY, node.gainR * node.gainY)
                    val rgbG = applyPrimaryChannel(g, node.liftG + node.liftY, node.gammaG + node.gammaY, node.gainG * node.gainY)
                    val rgbB = applyPrimaryChannel(b, node.liftB + node.liftY, node.gammaB + node.gammaY, node.gainB * node.gainY)

                    if (lumMixFrac > EPS) {
                        val yTarget = applyPrimaryChannel(yIn, node.liftY, node.gammaY, node.gainY)
                        val yRgb = LUMA_R * rgbR + LUMA_G * rgbG + LUMA_B * rgbB
                        val lumaComp = (yTarget - yRgb) * lumMixFrac
                        r = rgbR + lumaComp
                        g = rgbG + lumaComp
                        b = rgbB + lumaComp
                    } else {
                        r = rgbR
                        g = rgbG
                        b = rgbB
                    }
                }

                // Step 15: Contrast / Pivot (0.435 = unity)
                if (hasContrast) {
                    val p = node.pivot
                    val c = node.contrast
                    r = p + (r - p) * c
                    g = p + (g - p) * c
                    b = p + (b - p) * c
                }

                // Step 16: Custom YRGB Curves + Per-Channel Intensity
                // When Ganged (`curveGangYrgb == true`) and all 4 curves match, the pipeline
                // evaluates a single RGB tone curve per channel, NOT Luma + RGB twice!
                val useEditableBezier = node.editableSplines
                val gangedIdenticalRgb = node.curveGangYrgb && hasCurveY &&
                    node.customCurveLuma == node.customCurveR &&
                    node.customCurveLuma == node.customCurveG &&
                    node.customCurveLuma == node.customCurveB
                if (gangedIdenticalRgb) {
                    r += (evalCurveSpline(sortedCurveR, r, useEditableBezier) - r) * (intY * intR)
                    g += (evalCurveSpline(sortedCurveG, g, useEditableBezier) - g) * (intY * intG)
                    b += (evalCurveSpline(sortedCurveB, b, useEditableBezier) - b) * (intY * intB)
                } else {
                    if (hasCurveY) {
                        val yIn = LUMA_R * r + LUMA_G * g + LUMA_B * b
                        val yDelta = (evalCurveSpline(sortedCurveY, yIn, useEditableBezier) - yIn) * intY
                        r += yDelta
                        g += yDelta
                        b += yDelta
                    }
                    if (hasCurveR) r += (evalCurveSpline(sortedCurveR, r, useEditableBezier) - r) * intR
                    if (hasCurveG) g += (evalCurveSpline(sortedCurveG, g, useEditableBezier) - g) * intG
                    if (hasCurveB) b += (evalCurveSpline(sortedCurveB, b, useEditableBezier) - b) * intB
                }

                // Step 17: Log Controls + Offset (25.00 = unity; IGNORES Lum Mix!)
                if (hasOffset) {
                    r += offR
                    g += offG
                    b += offB
                }
                if (hasLogWheels) {
                    val lum = (LUMA_R * r + LUMA_G * g + LUMA_B * b).coerceIn(0f, 1f)
                    val low = min(node.logLowRange, node.logHighRange)
                    val high = max(node.logLowRange, node.logHighRange)
                    val feather = 0.08f
                    val wSh = 1f - smoothstep(low - feather, low + feather, lum)
                    val wHi = smoothstep(high - feather, high + feather, lum)
                    val wMid = (1f - wSh - wHi).coerceAtLeast(0f)
                    r += node.logShadowR * wSh + node.logMidtoneR * wMid + node.logHighlightR * wHi
                    g += node.logShadowG * wSh + node.logMidtoneG * wMid + node.logHighlightG * wHi
                    b += node.logShadowB * wSh + node.logMidtoneB * wMid + node.logHighlightB * wHi
                }

                // Step 18: Hue (50 unity) & Saturation (50 unity) in Rec.709 YCbCr
                if (hasHueSat) {
                    val y = LUMA_R * r + LUMA_G * g + LUMA_B * b
                    val cb = (b - y) / 1.8556f
                    val cr = (r - y) / 1.5748f
                    val cb2 = (cb * cosHue - cr * sinHue) * satScale
                    val cr2 = (cb * sinHue + cr * cosHue) * satScale
                    r = y + 1.5748f * cr2
                    b = y + 1.8556f * cb2
                    g = (y - LUMA_R * r - LUMA_B * b) / LUMA_G
                }

                // Step 19: 1D or 3D LUT + Color Space Transform
                if (activeLut != null) {
                    if (lut3dInterpolation.equals("Trilinear", ignoreCase = true)) {
                        val tri = activeLut.sampleTrilinear(r, g, b)
                        r = tri[0]
                        g = tri[1]
                        b = tri[2]
                    } else {
                        activeLut.sampleTetrahedralInto(r, g, b, tmpRgb)
                        r = tmpRgb[0]
                        g = tmpRgb[1]
                        b = tmpRgb[2]
                    }
                }
                if (hasCst) {
                    tmpRgb[0] = r; tmpRgb[1] = g; tmpRgb[2] = b
                    ColorScienceEngine.applyColorSpaceTransformInPlace(
                        rgb = tmpRgb,
                        spec = node.cst,
                        timelineSpace = effNodeSpace,
                        timelineGamma = effNodeGamma
                    )
                    r = tmpRgb[0]; g = tmpRgb[1]; b = tmpRgb[2]
                }

                // Step 20: Secondary Curves
                // CRITICAL INVARIANT: Hue vs * curves sample selector hue from Step-1 clean node input!
                if (hasAnySecondaryCurve) {
                    val inInt = (node.hslCurveInputIntensity / 100f).coerceIn(0f, 1f)
                    val outInt = (node.hslCurveOutputIntensity / 100f).coerceIn(0f, 1f)
                    val selR = r + (inR[i] - r) * inInt
                    val selG = g + (inG[i] - g) * inInt
                    val selB = b + (inB[i] - b) * inInt
                    applySecondaryCurvesPixelInto(
                        rIn = r,
                        gIn = g,
                        bIn = b,
                        cleanStep1R = selR,
                        cleanStep1G = selG,
                        cleanStep1B = selB,
                        hasHueVsHue = hasHueVsHue,
                        periodicHvH = periodicHvH,
                        hasHueVsSat = hasHueVsSat,
                        periodicHvS = periodicHvS,
                        hasHueVsLum = hasHueVsLum,
                        periodicHvL = periodicHvL,
                        hasLumVsSat = hasLumVsSat,
                        sortedLvS = sortedLvS,
                        hasSatVsSat = hasSatVsSat,
                        sortedSvS = sortedSvS,
                        hasSatVsLum = hasSatVsLum,
                        sortedSvL = sortedSvL,
                        outRgb = tmpRgb
                    )
                    r += (tmpRgb[0] - r) * outInt
                    g += (tmpRgb[1] - g) * outInt
                    b += (tmpRgb[2] - b) * outInt
                }

                // Step 21: ColorSlice (7 subtractive filmic density paddles) & Color Warper
                if (hasColorSlice) {
                    applyColorSlicePixelInto(r, g, b, node.colorSlice, tmpRgb)
                    r = tmpRgb[0]
                    g = tmpRgb[1]
                    b = tmpRgb[2]
                }
                if (hasGlobalWarper) {
                    val y = LUMA_R * r + LUMA_G * g + LUMA_B * b
                    val cb = (b - y) / 1.8556f
                    val cr = (r - y) / 1.5748f
                    val cb2 = (cb * cosWarp - cr * sinWarp) * node.warperChromaScale
                    val cr2 = (cb * sinWarp + cr * cosWarp) * node.warperChromaScale
                    r = y + 1.5748f * cr2
                    b = y + 1.8556f * cb2
                    g = (y - LUMA_R * r - LUMA_B * b) / LUMA_G
                }
                if (hasMeshWarper) {
                    applyColorWarperMeshPixelInto(r, g, b, node.colorWarper, tmpRgb)
                    r = tmpRgb[0]
                    g = tmpRgb[1]
                    b = tmpRgb[2]
                }

                // Step 22: Channel Mix / RGB Mixer (with Monochrome & Preserve Luminance)
                if (hasRgbMixer) {
                    if (node.rgbMonochrome) {
                        val defaultMatrix = abs(node.rgbOutRR - 1f) <= EPS &&
                            abs(node.rgbOutRG) <= EPS && abs(node.rgbOutRB) <= EPS
                        var wr = if (defaultMatrix) LUMA_R else node.rgbOutRR
                        var wg = if (defaultMatrix) LUMA_G else node.rgbOutRG
                        var wb = if (defaultMatrix) LUMA_B else node.rgbOutRB
                        if (node.rgbPreserveLuminance) {
                            val sum = wr + wg + wb
                            if (abs(sum) > EPS) {
                                wr /= sum; wg /= sum; wb /= sum
                            }
                        }
                        val mono = wr * r + wg * g + wb * b
                        r = mono; g = mono; b = mono
                    } else {
                        var rr = node.rgbOutRR; var rg = node.rgbOutRG; var rb = node.rgbOutRB
                        var gr = node.rgbOutGR; var gg = node.rgbOutGG; var gb = node.rgbOutGB
                        var br = node.rgbOutBR; var bg = node.rgbOutBG; var bb = node.rgbOutBB
                        if (node.rgbPreserveLuminance) {
                            val sumR = rr + rg + rb
                            if (abs(sumR) > EPS) { rr /= sumR; rg /= sumR; rb /= sumR }
                            val sumG = gr + gg + gb
                            if (abs(sumG) > EPS) { gr /= sumG; gg /= sumG; gb /= sumG }
                            val sumB = br + bg + bb
                            if (abs(sumB) > EPS) { br /= sumB; bg /= sumB; bb /= sumB }
                        }
                        val nr = rr * r + rg * g + rb * b
                        val ng = gr * r + gg * g + gb * b
                        val nb = br * r + bg * g + bb * b
                        r = nr; g = ng; b = nb
                    }
                }

                // Step 23: Soft Clip (destructive float knee & clamp)
                if (hasSoftClip) {
                    val lowR = if (node.softClipGangRgb) node.softClipLow else (node.softClipLow + node.softClipLowR)
                    val lowG = if (node.softClipGangRgb) node.softClipLow else (node.softClipLow + node.softClipLowG)
                    val lowB = if (node.softClipGangRgb) node.softClipLow else (node.softClipLow + node.softClipLowB)
                    val highR = if (node.softClipGangRgb) node.softClipHigh else (node.softClipHigh + node.softClipHighR)
                    val highG = if (node.softClipGangRgb) node.softClipHigh else (node.softClipHigh + node.softClipHighG)
                    val highB = if (node.softClipGangRgb) node.softClipHigh else (node.softClipHigh + node.softClipHighB)
                    r = applySoftClip(r, lowR, highR, node.softClipLowSoft, node.softClipHighSoft)
                    g = applySoftClip(g, lowG, highG, node.softClipLowSoft, node.softClipHighSoft)
                    b = applySoftClip(b, lowB, highB, node.softClipLowSoft, node.softClipHighSoft)
                }

                rArr[i] = r
                gArr[i] = g
                bArr[i] = b
            }
        }
    }

    // Step 24: Blur / Sharpen / Mist (0.50f = UNITY! <0.50f sharpens, >0.50f blurs!)
    val radR = if (node.blurGangRgb) node.blurRadius else node.blurRadiusR
    val radG = if (node.blurGangRgb) node.blurRadius else node.blurRadiusG
    val radB = if (node.blurGangRgb) node.blurRadius else node.blurRadiusB
    val needBlurSharpenMist = allowSpatialOps && width >= 3 && height >= 3 && node.blurMix > EPS && (
        abs(radR - 0.50f) > EPS ||
            abs(radG - 0.50f) > EPS ||
            abs(radB - 0.50f) > EPS
        )
    if (needBlurSharpenMist) {
        applyBlurSharpenMistNode(rArr, gArr, bArr, width, height, node, radR, radG, radB)
    }

    // Step 25: Node Sizing (Pan, Tilt, Zoom, Width, Height, Rotate, Pitch, Yaw, FlipH/V)
    if (allowSpatialOps && (
            abs(node.nodeZoom - 1f) > EPS ||
                abs(node.nodeWidthScale - 1f) > EPS ||
                abs(node.nodeHeightScale - 1f) > EPS ||
                abs(node.nodePan) > EPS ||
                abs(node.nodeTilt) > EPS ||
                abs(node.nodeRotate) > EPS ||
                abs(node.nodePitch) > EPS ||
                abs(node.nodeYaw) > EPS ||
                node.nodeFlipH ||
                node.nodeFlipV
            )
    ) {
        val sized = applyNodeSizingExtended(
            rArr = rArr,
            gArr = gArr,
            bArr = bArr,
            width = width,
            height = height,
            zoom = node.nodeZoom,
            widthScale = node.nodeWidthScale,
            heightScale = node.nodeHeightScale,
            pan = node.nodePan,
            tilt = node.nodeTilt,
            rotateDeg = node.nodeRotate,
            pitch = node.nodePitch,
            yaw = node.nodeYaw,
            flipH = node.nodeFlipH,
            flipV = node.nodeFlipV
        )
        rArr = sized[0]
        gArr = sized[1]
        bArr = sized[2]
    }

    // Restore any disabled selective node channels before exiting node working color space
    if (origCh1 != null) System.arraycopy(origCh1, 0, rArr, 0, count)
    if (origCh2 != null) System.arraycopy(origCh2, 0, gArr, 0, count)
    if (origCh3 != null) System.arraycopy(origCh3, 0, bArr, 0, count)

    if (useCustomNodeSpace) {
        runParallelPixelChunks(count) { startIdx, endIdx ->
            val tmp = FloatArray(3)
            for (i in startIdx until endIdx) {
                tmp[0] = rArr[i]; tmp[1] = gArr[i]; tmp[2] = bArr[i]
                ColorScienceEngine.convertRgbBetweenSpacesInPlace(
                    rgb = tmp,
                    inSpace = effNodeSpace,
                    inGamma = nodeTransferGamma,
                    outSpace = timelineColorSpace,
                    outGamma = timelineGamma
                )
                rArr[i] = tmp[0]; gArr[i] = tmp[1]; bArr[i] = tmp[2]
            }
        }
    }

    // Step 26: Qualifier (evaluated on Step 1 clean input!) + Multi-PowerWindow + Key Input/Output
    val keyMatte = computeNodeKeyMatte(
        node = node,
        cleanR = inR,
        cleanG = inG,
        cleanB = inB,
        inKey = inKey,
        width = width,
        height = height,
        count = count,
        allowSpatialOps = allowSpatialOps,
        localClipFrame = localClipFrame,
        fullFrameHeight = fullFrameHeight,
        stripStartY = stripStartY
    )

    val hasDespill = node.qualifier.enabled && node.qualifier.despill > EPS
    val despillAmt = if (hasDespill) {
        (if (node.qualifier.despill > 1f) node.qualifier.despill / 100f else node.qualifier.despill).coerceIn(0f, 1f)
    } else 0f

    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    runParallelPixelChunks(count) { startIdx, endIdx ->
        for (i in startIdx until endIdx) {
            val m = keyMatte[i]
            var orVal: Float
            var ogVal: Float
            var obVal: Float
            if (m >= 1f - EPS) {
                orVal = rArr[i]
                ogVal = gArr[i]
                obVal = bArr[i]
            } else if (m <= EPS) {
                orVal = inR[i]
                ogVal = inG[i]
                obVal = inB[i]
            } else {
                orVal = inR[i] + (rArr[i] - inR[i]) * m
                ogVal = inG[i] + (gArr[i] - inG[i]) * m
                obVal = inB[i] + (bArr[i] - inB[i]) * m
            }
            if (hasDespill) {
                val qual = node.qualifier
                val spillMask = if (qual.mode == QualifierMode.HSL && qual.hueEnabled) {
                    val hsl = rgbToHslDeg(orVal, ogVal, obVal)
                    val angDist = angularDistanceDeg(hsl[0], qual.hueCenter)
                    val hueMatch = 1f - smoothstep(qual.hueWidth * 0.4f, qual.hueWidth * 0.9f + 25f, angDist)
                    max(m, hueMatch * hsl[1])
                } else {
                    m
                }
                val suppress = (despillAmt * spillMask).coerceIn(0f, 1f)
                if (suppress > EPS) {
                    val lum = LUMA_R * orVal + LUMA_G * ogVal + LUMA_B * obVal
                    if (qual.mode == QualifierMode.HSL && qual.hueEnabled && qual.hueCenter in 75f..165f && ogVal > max(orVal, obVal)) {
                        val neutralG = min(ogVal, 0.5f * (orVal + obVal))
                        val ng = ogVal + (neutralG - ogVal) * suppress
                        val comp = (ogVal - ng) * 0.35f
                        ogVal = ng
                        orVal += comp
                        obVal += comp
                    } else if (qual.mode == QualifierMode.HSL && qual.hueEnabled && qual.hueCenter in 195f..275f && obVal > max(orVal, ogVal)) {
                        val neutralB = min(obVal, 0.5f * (orVal + ogVal))
                        val nb = obVal + (neutralB - obVal) * suppress
                        val comp = (obVal - nb) * 0.15f
                        obVal = nb
                        orVal += comp
                        ogVal += comp
                    } else {
                        orVal = lum + (orVal - lum) * (1f - suppress)
                        ogVal = lum + (ogVal - lum) * (1f - suppress)
                        obVal = lum + (obVal - lum) * (1f - suppress)
                    }
                }
            }
            outR[i] = orVal
            outG[i] = ogVal
            outB[i] = obVal
        }
    }

    return NodeEvalOutput(
        r = outR,
        g = outG,
        b = outB,
        baseR = if (needBasePlanes) inR else EMPTY_FLOAT_ARRAY,
        baseG = if (needBasePlanes) inG else EMPTY_FLOAT_ARRAY,
        baseB = if (needBasePlanes) inB else EMPTY_FLOAT_ARRAY,
        key = keyMatte
    )
}
