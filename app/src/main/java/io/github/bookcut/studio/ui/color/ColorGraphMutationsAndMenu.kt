/**
 * Immutable Color Node Graph Topology Mutations & Cursor-Anchored Node Context Menu (`ui.color`).
 *
 * `ColorGraphMutations` implements pure DAG topology transformations on `ColorNodeGraph`:
 * adding Serial (`Alt+S`), Pre-Serial (`Shift+S`), Parallel Mixer (`Alt+P`), Layer Mixer (`Alt+L`),
 * Outside (`Alt+O`), RGB/YRGB Splitter-Combiner (`Alt+Y`), Key Mixer (`Alt+K`), and Windowed Serial
 * nodes; node extraction (`E`), grade swapping, topological auto-layout cleanup, port wiring with
 * cycle rejection, and `buildColorNodeContextMenuEntries` for canvas and node-tile context menus.
 *
 * 日本語 (Japanese):
 * BookCut Studio カラーノードグラフの純粋トポロジ変更エンジンおよびノード右クリックメニュー構築 (`ui.color`)。
 * `ColorGraphMutations` はシリアル／前段シリアル／パラレルミキサー／レイヤーミキサー／アウトサイド／
 * RGBスプリッター＆コンバイナー／キーミキサー／ウィンドウ付きノードの追加、ノード抽出 (`E`)、グレード入替、
 * 自動整列クリーンアップ、循環参照を防止するRGB／Keyポート結線を提供し、あわせてキャンバスおよびノードタイル用の
 * コンテキストメニュー項目ビルダー `buildColorNodeContextMenuEntries` を実装します。
 */
package io.github.bookcut.studio.ui.color

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.color.BuiltInLuts
import kotlin.math.abs

/**
 * Pure functional topology operators for [ColorNodeGraph] (node insertion, extraction, swapping, port wiring, cycle prevention, and grid layout).
 * 日本語: [ColorNodeGraph] に対するノード追加・抽出・入替・ポート結線・循環検出・自動整列を提供する純粋関数オブジェクト。
 */
object ColorGraphMutations {

    fun addSerialNode(graph: ColorNodeGraph): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
        val sel = graph.nodes.firstOrNull { it.id == graph.selectedNodeId } ?: graph.nodes.last()
        val nextNum = (graph.nodes.maxOfOrNull { it.nodeNumber } ?: 0) + 1
        val newId = "node_%02d_${System.nanoTime() % 10000}".format(nextNum)
        val hasOut = graph.connections.any { !it.isKeyChannel && it.fromNodeId == sel.id }
        val shiftedNodes = if (hasOut) {
            graph.nodes.map { n ->
                if (n.id != sel.id && n.gridX > sel.gridX + 20f && kotlin.math.abs(n.gridY - sel.gridY) < 60f) {
                    n.copy(gridX = n.gridX + 108f)
                } else {
                    n
                }
            }
        } else {
            graph.nodes
        }
        val newNode = ColorNode(
            id = newId,
            nodeNumber = nextNum,
            type = ColorNodeType.SERIAL_CORRECTOR,
            gridX = sel.gridX + 108f,
            gridY = sel.gridY
        )
        val rewired = if (hasOut) {
            graph.connections.map { c ->
                if (!c.isKeyChannel && c.fromNodeId == sel.id) c.copy(fromNodeId = newId) else c
            }
        } else {
            graph.connections + ColorGraphConnection(
                id = "c_${newId}_out",
                fromNodeId = newId,
                toNodeId = "output"
            )
        }
        val bridge = ColorGraphConnection(
            id = "c_${sel.id}_$newId",
            fromNodeId = sel.id,
            toNodeId = newId,
            isKeyChannel = false
        )
        return graph.copy(
            nodes = shiftedNodes + newNode,
            connections = rewired + bridge,
            selectedNodeId = newId
        )
    }

    /** Adds a new Serial Node pre-configured with an enabled Power Window (`CPW`, `LPW`, `PPW`, `PCW`). */
    fun addSerialNodeWithWindow(graph: ColorNodeGraph, shape: PowerWindowShape): ColorNodeGraph {
        val added = addSerialNode(graph)
        val newId = added.selectedNodeId
        val defaultPoints = if (shape == PowerWindowShape.POLYGON || shape == PowerWindowShape.CURVE) {
            listOf(
                CurveControlPoint(0.35f, 0.30f),
                CurveControlPoint(0.65f, 0.30f),
                CurveControlPoint(0.65f, 0.70f),
                CurveControlPoint(0.35f, 0.70f)
            )
        } else {
            emptyList()
        }
        val winLabel = when (shape) {
            PowerWindowShape.CIRCLE -> "CPW"
            PowerWindowShape.LINEAR -> "LPW"
            PowerWindowShape.POLYGON -> "PPW"
            PowerWindowShape.CURVE -> "PCW"
            PowerWindowShape.GRADIENT -> "GPW"
        }
        return added.copy(
            nodes = added.nodes.map { n ->
                if (n.id == newId) {
                    n.copy(
                        label = winLabel,
                        powerWindow = n.powerWindow.copy(
                            enabled = true,
                            shape = shape,
                            points = defaultPoints
                        )
                    )
                } else n
            }
        )
    }

    /** `Shift+S` inserts a new Serial Corrector BEFORE the currently selected node. */
    fun addSerialNodeBefore(graph: ColorNodeGraph): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
        val sel = graph.nodes.firstOrNull { it.id == graph.selectedNodeId } ?: graph.nodes.first()
        val nextNum = (graph.nodes.maxOfOrNull { it.nodeNumber } ?: 0) + 1
        val newId = "node_%02d_${System.nanoTime() % 10000}".format(nextNum)
        val newNode = ColorNode(
            id = newId,
            nodeNumber = nextNum,
            type = ColorNodeType.SERIAL_CORRECTOR,
            gridX = (sel.gridX - 96f).coerceAtLeast(28f),
            gridY = sel.gridY
        )
        val hasIn = graph.connections.any { !it.isKeyChannel && it.toNodeId == sel.id }
        val rewired = if (hasIn) {
            graph.connections.map { c ->
                if (!c.isKeyChannel && c.toNodeId == sel.id) c.copy(toNodeId = newId) else c
            }
        } else {
            graph.connections + ColorGraphConnection(
                id = "c_src_$newId",
                fromNodeId = "source",
                toNodeId = newId
            )
        }
        val bridge = ColorGraphConnection(
            id = "c_${newId}_${sel.id}",
            fromNodeId = newId,
            toNodeId = sel.id,
            isKeyChannel = false
        )
        return graph.copy(
            nodes = graph.nodes + newNode,
            connections = rewired + bridge,
            selectedNodeId = newId
        )
    }

    fun addParallelOrLayerBranch(graph: ColorNodeGraph, mixerType: ColorNodeType): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
        val sel = graph.nodes.firstOrNull { it.id == graph.selectedNodeId } ?: graph.nodes.last()
        val upstreamFromId = graph.connections
            .firstOrNull { !it.isKeyChannel && it.toNodeId == sel.id }
            ?.fromNodeId ?: "source"

        // Check if sel already feeds a mixer of this type
        val existingDownstreamMixer = graph.connections
            .filter { !it.isKeyChannel && it.fromNodeId == sel.id }
            .mapNotNull { conn -> graph.nodes.firstOrNull { it.id == conn.toNodeId } }
            .firstOrNull { it.type == ColorNodeType.PARALLEL_MIXER || it.type == ColorNodeType.LAYER_MIXER }

        val maxNum = graph.nodes.maxOfOrNull { it.nodeNumber } ?: 1
        val branchNum = maxNum + 1
        val branchId = "node_%02d_${System.nanoTime() % 10000}".format(branchNum)
        val branchNode = ColorNode(
            id = branchId,
            nodeNumber = branchNum,
            type = ColorNodeType.SERIAL_CORRECTOR,
            gridX = sel.gridX,
            gridY = (sel.gridY + 72f).coerceAtMost(240f)
        )

        if (existingDownstreamMixer != null) {
            val maxSlot = graph.connections
                .filter { !it.isKeyChannel && it.toNodeId == existingDownstreamMixer.id }
                .maxOfOrNull { it.inputSlotIndex } ?: 0
            val updatedMixer = existingDownstreamMixer.copy(type = mixerType)
            return graph.copy(
                nodes = graph.nodes.map { if (it.id == updatedMixer.id) updatedMixer else it } + branchNode,
                connections = graph.connections + listOf(
                    ColorGraphConnection("c_in_$branchId", upstreamFromId, branchId, isKeyChannel = false),
                    ColorGraphConnection("c_${branchId}_${updatedMixer.id}", branchId, updatedMixer.id, isKeyChannel = false, inputSlotIndex = maxSlot + 1)
                ),
                selectedNodeId = branchId
            )
        }

        val mixerNum = maxNum + 2
        val mixerId = "mixer_%02d_${System.nanoTime() % 10000}".format(mixerNum)
        val mixerNode = ColorNode(
            id = mixerId,
            nodeNumber = mixerNum,
            label = if (mixerType == ColorNodeType.LAYER_MIXER) "Layer" else "Parallel",
            type = mixerType,
            gridX = (sel.gridX + 116f).coerceAtMost(480f),
            gridY = sel.gridY + 34f
        )

        val rewiredDownstream = graph.connections.map { c ->
            if (!c.isKeyChannel && c.fromNodeId == sel.id) c.copy(fromNodeId = mixerId) else c
        }
        val newConns = listOf(
            ColorGraphConnection("c_in_$branchId", upstreamFromId, branchId, isKeyChannel = false),
            ColorGraphConnection("c_${sel.id}_$mixerId", sel.id, mixerId, isKeyChannel = false, inputSlotIndex = 0),
            ColorGraphConnection("c_${branchId}_$mixerId", branchId, mixerId, isKeyChannel = false, inputSlotIndex = 1)
        )
        return graph.copy(
            nodes = graph.nodes + listOf(branchNode, mixerNode),
            connections = rewiredDownstream + newConns,
            selectedNodeId = branchId
        )
    }

    fun addOutsideNode(graph: ColorNodeGraph): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
        val sel = graph.nodes.firstOrNull { it.id == graph.selectedNodeId } ?: graph.nodes.last()
        val nextNum = (graph.nodes.maxOfOrNull { it.nodeNumber } ?: 0) + 1
        val outId = "outside_%02d_${System.nanoTime() % 10000}".format(nextNum)
        val outNode = ColorNode(
            id = outId,
            nodeNumber = nextNum,
            label = "Outside",
            type = ColorNodeType.OUTSIDE_NODE,
            gridX = (sel.gridX + 112f).coerceAtMost(480f),
            gridY = (sel.gridY + 42f).coerceAtMost(240f)
        )
        val rewired = graph.connections.map { c ->
            if (!c.isKeyChannel && c.fromNodeId == sel.id) c.copy(fromNodeId = outId) else c
        }
        val rgbConn = ColorGraphConnection("c_rgb_${sel.id}_$outId", sel.id, outId, isKeyChannel = false)
        val keyConn = ColorGraphConnection("c_key_${sel.id}_$outId", sel.id, outId, isKeyChannel = true)
        return graph.copy(
            nodes = graph.nodes + outNode,
            connections = rewired + listOf(rgbConn, keyConn),
            selectedNodeId = outId
        )
    }

    /**
     * `Alt+Y` inserts a 1->3 Splitter node, 3 per-channel Corrector nodes
     * (`Ch 1`, `Ch 2`, `Ch 3`), and a 3->1 Combiner node in `RGB`, `YUV`, `HSL`, or `LAB` mode.
     */
    fun addSplitterCombinerNodes(
        graph: ColorNodeGraph,
        mode: SplitterChannelMode = SplitterChannelMode.RGB
    ): ColorNodeGraph {
        val base = if (graph.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else graph
        val sel = base.nodes.firstOrNull { it.id == base.selectedNodeId } ?: base.nodes.last()
        val maxNum = base.nodes.maxOfOrNull { it.nodeNumber } ?: 1
        val stamp = System.nanoTime() % 10000
        val splitId = "split_${maxNum + 1}_$stamp"
        val ch0Id = "ch0_${maxNum + 2}_$stamp"
        val ch1Id = "ch1_${maxNum + 3}_$stamp"
        val ch2Id = "ch2_${maxNum + 4}_$stamp"
        val combId = "comb_${maxNum + 5}_$stamp"

        val baseX = (sel.gridX + 90f).coerceAtMost(260f)
        val labels = when (mode) {
            SplitterChannelMode.RGB -> listOf("R", "G", "B")
            SplitterChannelMode.YUV -> listOf("Y", "U", "V")
            SplitterChannelMode.HSL -> listOf("H", "S", "L")
            SplitterChannelMode.LAB -> listOf("L*", "a*", "b*")
        }

        val splitNode = ColorNode(
            id = splitId,
            nodeNumber = maxNum + 1,
            label = "Split ${mode.label}",
            type = ColorNodeType.SPLITTER_COMBINER,
            splitterMode = mode,
            gridX = baseX,
            gridY = 96f
        )
        val n0 = ColorNode(id = ch0Id, nodeNumber = maxNum + 2, label = labels[0], gridX = baseX + 92f, gridY = 26f)
        val n1 = ColorNode(id = ch1Id, nodeNumber = maxNum + 3, label = labels[1], gridX = baseX + 92f, gridY = 96f)
        val n2 = ColorNode(id = ch2Id, nodeNumber = maxNum + 4, label = labels[2], gridX = baseX + 92f, gridY = 168f)
        val combNode = ColorNode(
            id = combId,
            nodeNumber = maxNum + 5,
            label = "Comb ${mode.label}",
            type = ColorNodeType.SPLITTER_COMBINER,
            splitterMode = mode,
            gridX = baseX + 186f,
            gridY = 96f
        )

        val hasOut = base.connections.any { !it.isKeyChannel && it.fromNodeId == sel.id }
        val rewired = if (hasOut) {
            base.connections.map { c ->
                if (!c.isKeyChannel && c.fromNodeId == sel.id) c.copy(fromNodeId = combId) else c
            }
        } else {
            base.connections + ColorGraphConnection("c_${combId}_out", combId, "output", isKeyChannel = false)
        }

        val addedConns = listOf(
            ColorGraphConnection("c_${sel.id}_$splitId", sel.id, splitId, isKeyChannel = false),
            ColorGraphConnection("c_${splitId}_$ch0Id", splitId, ch0Id, isKeyChannel = false, fromChannelSlot = 0),
            ColorGraphConnection("c_${splitId}_$ch1Id", splitId, ch1Id, isKeyChannel = false, fromChannelSlot = 1),
            ColorGraphConnection("c_${splitId}_$ch2Id", splitId, ch2Id, isKeyChannel = false, fromChannelSlot = 2),
            ColorGraphConnection("c_${ch0Id}_$combId", ch0Id, combId, isKeyChannel = false, inputSlotIndex = 0),
            ColorGraphConnection("c_${ch1Id}_$combId", ch1Id, combId, isKeyChannel = false, inputSlotIndex = 1),
            ColorGraphConnection("c_${ch2Id}_$combId", ch2Id, combId, isKeyChannel = false, inputSlotIndex = 2)
        )

        return base.copy(
            nodes = base.nodes + listOf(splitNode, n0, n1, n2, combNode),
            connections = rewired + addedConns,
            selectedNodeId = ch0Id
        )
    }

    /**
     * `Alt+K` adds a Key Mixer node combining upstream Blue Key mattes
     * and feeding a downstream serial Corrector node's Key input so the graph remains 100% connected!
     */
    fun addKeyMixerNode(graph: ColorNodeGraph): ColorNodeGraph {
        val base = if (graph.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else graph
        val sel = base.nodes.firstOrNull { it.id == base.selectedNodeId } ?: base.nodes.last()
        val maxNum = base.nodes.maxOfOrNull { it.nodeNumber } ?: 1
        val stamp = System.nanoTime() % 10000
        val kmId = "keymix_${maxNum + 1}_$stamp"
        val kmNode = ColorNode(
            id = kmId,
            nodeNumber = maxNum + 1,
            label = "KeyMix",
            type = ColorNodeType.KEY_MIXER,
            gridX = (sel.gridX + 64f).coerceAtMost(420f),
            gridY = (sel.gridY + 76f).coerceAtMost(240f)
        )

        // Find or create a downstream corrector node to receive the Key Mixer's Blue Key output
        val downstreamNodeId = base.connections
            .firstOrNull { !it.isKeyChannel && it.fromNodeId == sel.id && it.toNodeId != "output" }
            ?.toNodeId

        return if (downstreamNodeId != null) {
            base.copy(
                nodes = base.nodes + kmNode,
                connections = base.connections + listOf(
                    ColorGraphConnection("ck_${sel.id}_$kmId", sel.id, kmId, isKeyChannel = true, inputSlotIndex = 0),
                    ColorGraphConnection("ck_${kmId}_$downstreamNodeId", kmId, downstreamNodeId, isKeyChannel = true, inputSlotIndex = 0)
                ),
                selectedNodeId = kmId
            )
        } else {
            val targetId = "node_${maxNum + 2}_$stamp"
            val targetNode = ColorNode(
                id = targetId,
                nodeNumber = maxNum + 2,
                type = ColorNodeType.SERIAL_CORRECTOR,
                gridX = (sel.gridX + 132f).coerceAtMost(480f),
                gridY = sel.gridY
            )
            val rewired = base.connections.map { c ->
                if (!c.isKeyChannel && c.fromNodeId == sel.id) c.copy(fromNodeId = targetId) else c
            }
            base.copy(
                nodes = base.nodes + listOf(kmNode, targetNode),
                connections = rewired + listOf(
                    ColorGraphConnection("c_${sel.id}_$targetId", sel.id, targetId, isKeyChannel = false),
                    ColorGraphConnection("ck_${sel.id}_$kmId", sel.id, kmId, isKeyChannel = true, inputSlotIndex = 0),
                    ColorGraphConnection("ck_${kmId}_$targetId", kmId, targetId, isKeyChannel = true, inputSlotIndex = 0)
                ),
                selectedNodeId = targetId
            )
        }
    }

    /**
     * `Append Node Graph` appends all nodes & internal connections from [donorGraph]
     * onto the output tail of [targetGraph] without overwriting existing nodes!
     */
    fun appendNodeGraph(targetGraph: ColorNodeGraph, donorGraph: ColorNodeGraph): ColorNodeGraph {
        if (donorGraph.nodes.isEmpty()) return targetGraph
        if (targetGraph.nodes.isEmpty()) return donorGraph
        val baseMaxNum = targetGraph.nodes.maxOfOrNull { it.nodeNumber } ?: 1
        val maxX = targetGraph.nodes.maxOfOrNull { it.gridX } ?: 160f
        val stamp = System.nanoTime() % 10000

        val idMap = HashMap<String, String>(donorGraph.nodes.size)
        val clonedNodes = donorGraph.nodes.mapIndexed { idx, dn ->
            val newId = "app_${baseMaxNum + idx + 1}_$stamp"
            idMap[dn.id] = newId
            dn.copy(
                id = newId,
                nodeNumber = baseMaxNum + idx + 1,
                gridX = (maxX + 96f + idx * 78f).coerceAtMost(500f)
            )
        }

        // Find current terminal node feeding "output" in targetGraph
        val tailNodeId = targetGraph.connections
            .firstOrNull { !it.isKeyChannel && it.toNodeId == "output" }
            ?.fromNodeId ?: targetGraph.nodes.last().id

        val keptTargetConns = targetGraph.connections.filterNot { !it.isKeyChannel && it.toNodeId == "output" }
        val remappedDonorConns = donorGraph.connections.mapIndexed { idx, dc ->
            val mappedFrom = if (dc.fromNodeId == "source") tailNodeId else (idMap[dc.fromNodeId] ?: dc.fromNodeId)
            val mappedTo = if (dc.toNodeId == "output") "output" else (idMap[dc.toNodeId] ?: dc.toNodeId)
            dc.copy(id = "appc_${idx}_$stamp", fromNodeId = mappedFrom, toNodeId = mappedTo)
        }

        return targetGraph.copy(
            nodes = targetGraph.nodes + clonedNodes,
            connections = keptTargetConns + remappedDonorConns,
            selectedNodeId = clonedNodes.last().id
        )
    }

    fun disconnectSelectedNodePipe(graph: ColorNodeGraph): ColorNodeGraph {
        val selId = graph.selectedNodeId
        return graph.copy(
            connections = graph.connections.filterNot { !it.isKeyChannel && it.fromNodeId == selId }
        )
    }

    fun reconnectAllSerially(graph: ColorNodeGraph): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
        val ordered = graph.nodes.filter { it.type != ColorNodeType.KEY_MIXER }.sortedBy { it.nodeNumber }
        if (ordered.isEmpty()) return ColorNodeGraph.defaultSingleNode()
        val conns = mutableListOf<ColorGraphConnection>()
        conns += ColorGraphConnection("c_src_${ordered.first().id}", "source", ordered.first().id, isKeyChannel = false)
        for (i in 0 until ordered.lastIndex) {
            val cur = ordered[i]
            val nxt = ordered[i + 1]
            conns += ColorGraphConnection("c_${cur.id}_${nxt.id}", cur.id, nxt.id, isKeyChannel = false)
            if (nxt.type == ColorNodeType.OUTSIDE_NODE) {
                conns += ColorGraphConnection("ck_${cur.id}_${nxt.id}", cur.id, nxt.id, isKeyChannel = true)
            }
        }
        conns += ColorGraphConnection("c_${ordered.last().id}_out", ordered.last().id, "output", isKeyChannel = false)
        // Re-attach any Key Mixer nodes between first & last serial nodes
        val keyMixers = graph.nodes.filter { it.type == ColorNodeType.KEY_MIXER }
        for (km in keyMixers) {
            val srcId = ordered.first().id
            val dstId = ordered.last().id
            conns += ColorGraphConnection("ck_${srcId}_${km.id}", srcId, km.id, isKeyChannel = true)
            conns += ColorGraphConnection("ck_${km.id}_$dstId", km.id, dstId, isKeyChannel = true)
        }
        return graph.copy(connections = conns)
    }

    fun deleteNode(graph: ColorNodeGraph, nodeId: String): ColorNodeGraph {
        if (graph.nodes.size <= 1) return ColorNodeGraph.defaultSingleNode()
        if (graph.nodes.none { it.id == nodeId }) return graph
        val remaining = graph.nodes.filterNot { it.id == nodeId }
        val remainingById = remaining.associateBy { it.id }
        val inRgb = graph.connections.filter { !it.isKeyChannel && it.toNodeId == nodeId }
        val outRgb = graph.connections.filter { !it.isKeyChannel && it.fromNodeId == nodeId }
        val inKey = graph.connections.filter { it.isKeyChannel && it.toNodeId == nodeId }
        val outKey = graph.connections.filter { it.isKeyChannel && it.fromNodeId == nodeId }
        val cleaned = graph.connections.filterNot { it.fromNodeId == nodeId || it.toNodeId == nodeId }.toMutableList()
        val stamp = System.nanoTime() % 10000

        // Heal inline RGB connections while cleanly removing branch wires on multi-input mixers
        var healIdx = 0
        for (inc in inRgb) {
            for (outc in outRgb) {
                if (inc.fromNodeId == outc.toNodeId) continue
                val dstNode = remainingById[outc.toNodeId]
                val dstIsBranchMixer = dstNode != null && (
                    dstNode.type == ColorNodeType.PARALLEL_MIXER ||
                        dstNode.type == ColorNodeType.LAYER_MIXER
                    )
                val dstAlreadyHasOtherRgbInput = dstIsBranchMixer &&
                    cleaned.any { !it.isKeyChannel && it.toNodeId == outc.toNodeId }
                val srcStillFeedsSomethingElse = inc.fromNodeId == "source" ||
                    cleaned.any { !it.isKeyChannel && it.fromNodeId == inc.fromNodeId }
                if (dstAlreadyHasOtherRgbInput && srcStillFeedsSomethingElse) {
                    // Deleting a branch feeding a Parallel/Layer Mixer: remove branch cleanly without adding a duplicate bypass wire!
                    continue
                }
                val duplicateExists = cleaned.any {
                    !it.isKeyChannel &&
                        it.fromNodeId == inc.fromNodeId &&
                        it.toNodeId == outc.toNodeId &&
                        it.fromChannelSlot == inc.fromChannelSlot &&
                        it.inputSlotIndex == outc.inputSlotIndex
                }
                if (!duplicateExists) {
                    cleaned += ColorGraphConnection(
                        id = "c_heal_${nodeId}_${stamp}_${healIdx++}",
                        fromNodeId = inc.fromNodeId,
                        toNodeId = outc.toNodeId,
                        isKeyChannel = false,
                        inputSlotIndex = outc.inputSlotIndex,
                        fromChannelSlot = inc.fromChannelSlot
                    )
                }
            }
        }

        // Heal inline Key connections (without duplicating branches on Key Mixers)
        for (inc in inKey) {
            for (outc in outKey) {
                if (inc.fromNodeId == outc.toNodeId) continue
                val dstNode = remainingById[outc.toNodeId]
                val dstIsKeyMixer = dstNode?.type == ColorNodeType.KEY_MIXER
                val dstAlreadyHasOtherKeyInput = dstIsKeyMixer &&
                    cleaned.any { it.isKeyChannel && it.toNodeId == outc.toNodeId }
                val srcStillFeedsOtherKey = cleaned.any { it.isKeyChannel && it.fromNodeId == inc.fromNodeId }
                if (dstAlreadyHasOtherKeyInput && srcStillFeedsOtherKey) {
                    continue
                }
                val duplicateKey = cleaned.any {
                    it.isKeyChannel &&
                        it.fromNodeId == inc.fromNodeId &&
                        it.toNodeId == outc.toNodeId &&
                        it.inputSlotIndex == outc.inputSlotIndex
                }
                if (!duplicateKey) {
                    cleaned += ColorGraphConnection(
                        id = "ck_heal_${nodeId}_${stamp}_${healIdx++}",
                        fromNodeId = inc.fromNodeId,
                        toNodeId = outc.toNodeId,
                        isKeyChannel = true,
                        inputSlotIndex = outc.inputSlotIndex,
                        fromChannelSlot = inc.fromChannelSlot
                    )
                }
            }
        }

        val stillHasKeyOut = cleaned.any { it.isKeyChannel && it.toNodeId == "output" }
        val nextSelected = if (graph.selectedNodeId != nodeId && remaining.any { it.id == graph.selectedNodeId }) {
            graph.selectedNodeId
        } else {
            inRgb.firstOrNull()?.fromNodeId?.takeIf { uid -> remaining.any { it.id == uid } }
                ?: outRgb.firstOrNull()?.toNodeId?.takeIf { did -> remaining.any { it.id == did } }
                ?: remaining.last().id
        }
        return graph.copy(
            nodes = remaining,
            connections = cleaned,
            selectedNodeId = nextSelected,
            hasAlphaOutput = if (!stillHasKeyOut) false else graph.hasAlphaOutput
        )
    }

    /**
     * `Extract Current Node (E)` splices [nodeId] out of the active signal chain,
     * removing it from `graph.nodes` while healing its upstream RGB/Key pipes directly to its
     * downstream targets so `hasDisconnectedNode()` is never triggered.
     */
    fun extractNode(graph: ColorNodeGraph, nodeId: String = graph.selectedNodeId): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
        if (graph.nodes.none { it.id == nodeId }) return graph
        return ResolveEditorialActions.extractNodePreservingContinuity(graph.copy(selectedNodeId = nodeId))
    }

    /** `Alt+D` toggles bypass across the active graph while preserving individual `node.enabled` flags. */
    fun disableAllNodes(graph: ColorNodeGraph): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return graph
        return graph.copy(bypassAllGrades = !graph.bypassAllGrades)
    }

    fun connectPorts(
        graph: ColorNodeGraph,
        fromNodeId: String,
        toNodeId: String,
        isKeyChannel: Boolean,
        inputSlotIndex: Int = 0,
        fromChannelSlot: Int = 0,
        replaceTargetSlot: Boolean = false
    ): ColorNodeGraph {
        if (fromNodeId == toNodeId) return graph
        if (fromNodeId == "source" && isKeyChannel) return graph
        val toNode = graph.nodes.firstOrNull { it.id == toNodeId }
        val isMultiInput = toNode != null && (
            toNode.type == ColorNodeType.PARALLEL_MIXER ||
                toNode.type == ColorNodeType.LAYER_MIXER ||
                toNode.type == ColorNodeType.KEY_MIXER ||
                toNode.type == ColorNodeType.SPLITTER_COMBINER
            )
        val clampedReqSlot = if (toNode?.type == ColorNodeType.SPLITTER_COMBINER && !isKeyChannel) {
            inputSlotIndex.coerceIn(0, 2)
        } else {
            inputSlotIndex.coerceAtLeast(0)
        }
        val replaceExactSlot = replaceTargetSlot || (toNode?.type == ColorNodeType.SPLITTER_COMBINER && !isKeyChannel)
        val filtered = graph.connections.filterNot { c ->
            c.isKeyChannel == isKeyChannel && c.toNodeId == toNodeId && (
                !isMultiInput ||
                    (replaceExactSlot && c.inputSlotIndex == clampedReqSlot) ||
                    (c.fromNodeId == fromNodeId && c.inputSlotIndex == clampedReqSlot)
                )
        }
        val resolvedSlot = if (isMultiInput) {
            if (replaceExactSlot) {
                clampedReqSlot
            } else {
                val used = filtered.filter { it.isKeyChannel == isKeyChannel && it.toNodeId == toNodeId }.map { it.inputSlotIndex }.toSet()
                var s = clampedReqSlot
                while (s in used) s++
                s
            }
        } else 0
        val newConn = ColorGraphConnection(
            id = "cw_${fromNodeId}_${toNodeId}_${if (isKeyChannel) "k" else "rgb"}_${System.nanoTime() % 10000}",
            fromNodeId = fromNodeId,
            toNodeId = toNodeId,
            isKeyChannel = isKeyChannel,
            inputSlotIndex = resolvedSlot,
            fromChannelSlot = fromChannelSlot
        )
        val nextAlphaOut = if (isKeyChannel && toNodeId == "output") true else graph.hasAlphaOutput
        return graph.copy(
            connections = filtered + newConn,
            hasAlphaOutput = nextAlphaOut
        )
    }

    fun disconnectConnection(graph: ColorNodeGraph, connectionId: String): ColorNodeGraph {
        val target = graph.connections.firstOrNull { it.id == connectionId } ?: return graph
        val remaining = graph.connections.filterNot { it.id == connectionId }
        val stillHasKeyOut = remaining.any { it.isKeyChannel && it.toNodeId == "output" }
        return graph.copy(
            connections = remaining,
            hasAlphaOutput = if (target.isKeyChannel && target.toNodeId == "output" && !stillHasKeyOut) false else graph.hasAlphaOutput
        )
    }

    fun spliceNodeOntoConnection(graph: ColorNodeGraph, nodeId: String, connectionId: String): ColorNodeGraph {
        val conn = graph.connections.firstOrNull { it.id == connectionId } ?: return graph
        if (conn.isKeyChannel || conn.fromNodeId == nodeId || conn.toNodeId == nodeId) return graph
        val oldIn = graph.connections.filter { !it.isKeyChannel && it.toNodeId == nodeId }
        val oldOut = graph.connections.filter { !it.isKeyChannel && it.fromNodeId == nodeId }
        val cleaned = graph.connections.filterNot {
            it.id == connectionId || (!it.isKeyChannel && (it.fromNodeId == nodeId || it.toNodeId == nodeId))
        }.toMutableList()
        val nodesById = graph.nodes.associateBy { it.id }
        val stamp = System.nanoTime() % 10000
        var healIdx = 0

        // Heal nodeId's previous upstream -> downstream RGB pipe(s) before splicing onto connectionId
        for (inc in oldIn) {
            for (outc in oldOut) {
                if (inc.fromNodeId == outc.toNodeId) continue
                val dstNode = nodesById[outc.toNodeId]
                val dstIsBranchMixer = dstNode != null && (
                    dstNode.type == ColorNodeType.PARALLEL_MIXER ||
                        dstNode.type == ColorNodeType.LAYER_MIXER
                    )
                val dstHasOtherIn = dstIsBranchMixer &&
                    (cleaned.any { !it.isKeyChannel && it.toNodeId == outc.toNodeId } || conn.toNodeId == outc.toNodeId)
                val srcHasOtherOut = inc.fromNodeId == "source" ||
                    cleaned.any { !it.isKeyChannel && it.fromNodeId == inc.fromNodeId } ||
                    conn.fromNodeId == inc.fromNodeId
                if (dstHasOtherIn && srcHasOtherOut) continue
                val exists = cleaned.any {
                    !it.isKeyChannel &&
                        it.fromNodeId == inc.fromNodeId &&
                        it.toNodeId == outc.toNodeId &&
                        it.fromChannelSlot == inc.fromChannelSlot &&
                        it.inputSlotIndex == outc.inputSlotIndex
                }
                if (!exists) {
                    cleaned += ColorGraphConnection(
                        id = "cs_heal_${nodeId}_${stamp}_${healIdx++}",
                        fromNodeId = inc.fromNodeId,
                        toNodeId = outc.toNodeId,
                        isKeyChannel = false,
                        inputSlotIndex = outc.inputSlotIndex,
                        fromChannelSlot = inc.fromChannelSlot
                    )
                }
            }
        }

        val c1 = ColorGraphConnection("cs_in_${nodeId}_$stamp", conn.fromNodeId, nodeId, isKeyChannel = false, fromChannelSlot = conn.fromChannelSlot)
        val c2 = ColorGraphConnection("cs_out_${nodeId}_$stamp", nodeId, conn.toNodeId, isKeyChannel = false, inputSlotIndex = conn.inputSlotIndex)
        return graph.copy(connections = cleaned + listOf(c1, c2), selectedNodeId = nodeId)
    }

    /**
     * Topologically arranges all [ColorNode] `gridX`/`gridY` positions left-to-right without overlaps.
     */
    fun cleanupNodeGraph(graph: ColorNodeGraph): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return graph
        val validIds = graph.nodes.map { it.id }.toSet()
        val depthMap = HashMap<String, Int>(graph.nodes.size)
        graph.nodes.forEach { depthMap[it.id] = 0 }
        repeat(graph.nodes.size.coerceAtMost(64)) {
            var changed = false
            for (conn in graph.connections) {
                if (conn.fromNodeId in validIds && conn.toNodeId in validIds) {
                    val dFrom = depthMap[conn.fromNodeId] ?: 0
                    val dTo = depthMap[conn.toNodeId] ?: 0
                    if (dFrom + 1 > dTo) {
                        depthMap[conn.toNodeId] = dFrom + 1
                        changed = true
                    }
                }
            }
            if (!changed) return@repeat
        }
        val grouped = graph.nodes.groupBy { depthMap[it.id] ?: 0 }
        val arrangedById = HashMap<String, ColorNode>(graph.nodes.size)
        grouped.entries.sortedBy { it.key }.forEach { (depth, colNodes) ->
            val sortedCol = colNodes.sortedWith(compareBy<ColorNode> { it.gridY }.thenBy { it.nodeNumber })
            val startY = (96f - (sortedCol.size - 1) * 34f).coerceAtLeast(18f)
            sortedCol.forEachIndexed { rowIdx, node ->
                arrangedById[node.id] = node.copy(
                    gridX = 52f + depth * 108f,
                    gridY = (startY + rowIdx * 68f).coerceAtMost(246f)
                )
            }
        }
        return graph.copy(nodes = graph.nodes.map { arrangedById[it.id] ?: it })
    }

    /**
     * Resets color grading parameters on every unlocked node in [graph] while preserving topology & connections.
     */
    fun keepNodesResetGradesOnly(graph: ColorNodeGraph): ColorNodeGraph {
        if (graph.nodes.isEmpty()) return graph
        return graph.copy(
            bypassAllGrades = false,
            nodes = graph.nodes.map { n ->
                if (n.isLocked) n
                else ColorNode(
                    id = n.id,
                    nodeNumber = n.nodeNumber,
                    label = n.label,
                    nodeColor = n.nodeColor,
                    type = n.type,
                    enabled = n.enabled,
                    splitterMode = n.splitterMode,
                    gridX = n.gridX,
                    gridY = n.gridY,
                    isLocked = false,
                    useOfxAlpha = n.useOfxAlpha
                )
            }
        )
    }

    /**
     * Swaps grade parameters of [nodeId] with its upstream serial node while keeping IDs, numbers, positions & pipes.
     */
    fun swapWithPreviousSerialNode(graph: ColorNodeGraph, nodeId: String): ColorNodeGraph {
        val target = graph.nodes.firstOrNull { it.id == nodeId } ?: return graph
        if (target.isLocked) return graph
        val upstreamId = graph.connections
            .firstOrNull { !it.isKeyChannel && it.toNodeId == nodeId && it.fromNodeId != "source" }
            ?.fromNodeId
        val prev = (if (upstreamId != null) graph.nodes.firstOrNull { it.id == upstreamId } else null)
            ?: graph.nodes.filter { it.id != nodeId && it.nodeNumber < target.nodeNumber }.maxByOrNull { it.nodeNumber }
            ?: graph.nodes.firstOrNull { it.id != nodeId }
            ?: return graph
        if (prev.isLocked) return graph

        val swappedTarget = prev.copy(
            id = target.id,
            nodeNumber = target.nodeNumber,
            type = target.type,
            gridX = target.gridX,
            gridY = target.gridY,
            isLocked = target.isLocked
        )
        val swappedPrev = target.copy(
            id = prev.id,
            nodeNumber = prev.nodeNumber,
            type = prev.type,
            gridX = prev.gridX,
            gridY = prev.gridY,
            isLocked = prev.isLocked
        )
        return graph.copy(
            nodes = graph.nodes.map { n ->
                when (n.id) {
                    target.id -> swappedTarget
                    prev.id -> swappedPrev
                    else -> n
                }
            }
        )
    }
}

/**
 * Builds the cursor-anchored context menu entries for either an empty node-graph canvas background or a specific [ColorNode] tile.
 * 日本語: ノードグラフの空白キャンバスまたは個別 [ColorNode] タイルに応じた右クリックメニュー項目リストを構築します。
 */
internal fun buildColorNodeContextMenuEntries(
    graph: ColorNodeGraph,
    targetNode: ColorNode?,
    allLutNames: List<String>,
    sharedNodes: List<ColorNode>,
    onSaveSharedNode: ((ColorNode) -> Unit)?,
    onApplyClipsPrior: ((Int) -> Unit)?,
    onGenerateCubeLut: ((Int) -> Unit)?,
    onStartRenameNode: (ColorNode) -> Unit,
    onMutateGraph: (String?, (ColorNodeGraph) -> ColorNodeGraph) -> Unit
): List<ResolveContextMenuEntry> {
    return if (targetNode == null) {
        // Dedicated Empty Node Graph Canvas Context Menu
        buildList {
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial Node",
                    shortcut = "Alt+S",
                    onClick = { onMutateGraph("Added Serial Node (Alt+S)") { ColorGraphMutations.addSerialNode(it) } }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Parallel Node",
                    shortcut = "Alt+P",
                    onClick = {
                        onMutateGraph("Added Parallel Mixer (Alt+P)") {
                            ColorGraphMutations.addParallelOrLayerBranch(it, ColorNodeType.PARALLEL_MIXER)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Layer Mixer Node",
                    shortcut = "Alt+L",
                    onClick = {
                        onMutateGraph("Added Layer Mixer (Alt+L)") {
                            ColorGraphMutations.addParallelOrLayerBranch(it, ColorNodeType.LAYER_MIXER)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial + CPW",
                    shortcut = "Alt+C",
                    onClick = {
                        onMutateGraph("Added Serial Node + Circular Power Window") {
                            ColorGraphMutations.addSerialNodeWithWindow(it, PowerWindowShape.CIRCLE)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial + LPW",
                    shortcut = "Alt+Q",
                    onClick = {
                        onMutateGraph("Added Serial Node + Linear Power Window") {
                            ColorGraphMutations.addSerialNodeWithWindow(it, PowerWindowShape.LINEAR)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial + PPW",
                    onClick = {
                        onMutateGraph("Added Serial Node + Polygon Power Window") {
                            ColorGraphMutations.addSerialNodeWithWindow(it, PowerWindowShape.POLYGON)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial + PCW",
                    isDividerAfter = true,
                    onClick = {
                        onMutateGraph("Added Serial Node + Curve Power Window") {
                            ColorGraphMutations.addSerialNodeWithWindow(it, PowerWindowShape.CURVE)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Cleanup Node Graph",
                    isDividerAfter = true,
                    onClick = {
                        onMutateGraph("Cleaned up Color Node Graph") { ColorGraphMutations.cleanupNodeGraph(it) }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Apply Grade From One Clip Prior",
                    shortcut = "=",
                    enabled = onApplyClipsPrior != null,
                    onClick = { onApplyClipsPrior?.invoke(1) }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Apply Grade From Two Clips Prior",
                    shortcut = "-",
                    enabled = onApplyClipsPrior != null,
                    isDividerAfter = true,
                    onClick = { onApplyClipsPrior?.invoke(2) }
                )
            )
            if (onGenerateCubeLut != null) {
                add(
                    ResolveContextMenuEntry(
                        label = "Generate 33 Point Cube LUT",
                        onClick = { onGenerateCubeLut(33) }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Generate 65 Point Cube LUT",
                        isDividerAfter = true,
                        onClick = { onGenerateCubeLut(65) }
                    )
                )
            }
            add(
                ResolveContextMenuEntry(
                    label = "Keep Nodes (Reset Grades Only)",
                    onClick = {
                        onMutateGraph("Reset All Node Grades (Kept Topology)") {
                            ColorGraphMutations.keepNodesResetGradesOnly(it)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Reset All Grades and Nodes",
                    onClick = {
                        onMutateGraph("Reset All Grades and Nodes") { ColorNodeGraph.defaultSingleNode() }
                    }
                )
            )
        }
    } else {
        // Color Node Tile Context Menu (Node Label, Change Node Type, Use OFX Alpha, Lock, Swap)
        buildList {
            add(
                ResolveContextMenuEntry(
                    label = "Node Label...",
                    enabled = !targetNode.isLocked,
                    onClick = {
                        onStartRenameNode(targetNode)
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Change Node Type",
                    enabled = !targetNode.isLocked,
                    children = listOf(
                        ResolveContextMenuEntry(
                            label = "To Serial Node",
                            isChecked = targetNode.type == ColorNodeType.SERIAL_CORRECTOR,
                            onClick = {
                                onMutateGraph("Changed Node ${targetNode.nodeNumber} to Serial Corrector") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(type = ColorNodeType.SERIAL_CORRECTOR) else n
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "To Parallel Mixer",
                            isChecked = targetNode.type == ColorNodeType.PARALLEL_MIXER,
                            onClick = {
                                onMutateGraph("Changed Node ${targetNode.nodeNumber} to Parallel Mixer") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(type = ColorNodeType.PARALLEL_MIXER) else n
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "To Layer Mixer",
                            isChecked = targetNode.type == ColorNodeType.LAYER_MIXER,
                            onClick = {
                                onMutateGraph("Changed Node ${targetNode.nodeNumber} to Layer Mixer") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(type = ColorNodeType.LAYER_MIXER) else n
                                    })
                                }
                            }
                        )
                    )
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Node Color",
                    enabled = !targetNode.isLocked,
                    children = listOf(
                        ResolveContextMenuEntry(
                            label = "Default",
                            isChecked = targetNode.nodeColor.isBlank(),
                            isDividerAfter = true,
                            onClick = {
                                onMutateGraph("Cleared Node Color") { g ->
                                    g.copy(nodes = g.nodes.map { n -> if (n.id == targetNode.id) n.copy(nodeColor = "") else n })
                                }
                            }
                        )
                    ) + ResolveStandardClipColors.map { (cName, swatch) ->
                        ResolveContextMenuEntry(
                            label = cName,
                            swatchColor = swatch,
                            isChecked = targetNode.nodeColor.equals(cName, ignoreCase = true),
                            onClick = {
                                onMutateGraph("Set Node Color: $cName") { g ->
                                    g.copy(nodes = g.nodes.map { n -> if (n.id == targetNode.id) n.copy(nodeColor = cName) else n })
                                }
                            }
                        )
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Lock Node",
                    isChecked = targetNode.isLocked,
                    onClick = {
                        onMutateGraph(
                            if (!targetNode.isLocked) "Locked Node ${targetNode.nodeNumber}" else "Unlocked Node ${targetNode.nodeNumber}"
                        ) { g ->
                            g.copy(nodes = g.nodes.map { n ->
                                if (n.id == targetNode.id) n.copy(isLocked = !n.isLocked) else n
                            })
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Use OFX Alpha",
                    enabled = !targetNode.isLocked,
                    isChecked = targetNode.useOfxAlpha,
                    onClick = {
                        onMutateGraph(
                            if (!targetNode.useOfxAlpha) "Enabled Use OFX Alpha" else "Disabled Use OFX Alpha"
                        ) { g ->
                            g.copy(nodes = g.nodes.map { n ->
                                if (n.id == targetNode.id) n.copy(useOfxAlpha = !n.useOfxAlpha) else n
                            })
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Swap Node",
                    enabled = !targetNode.isLocked && graph.nodes.size > 1,
                    isDividerAfter = true,
                    onClick = {
                        onMutateGraph("Swapped Node ${targetNode.nodeNumber} Grade") { g ->
                            ColorGraphMutations.swapWithPreviousSerialNode(g, targetNode.id)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial Node",
                    shortcut = "Alt+S",
                    onClick = { onMutateGraph("Added Serial Node") { ColorGraphMutations.addSerialNode(it) } }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial Node Before",
                    shortcut = "Shift+S",
                    onClick = { onMutateGraph("Added Serial Node Before") { ColorGraphMutations.addSerialNodeBefore(it) } }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Parallel Node",
                    shortcut = "Alt+P",
                    onClick = {
                        onMutateGraph("Added Parallel Mixer") {
                            ColorGraphMutations.addParallelOrLayerBranch(it, ColorNodeType.PARALLEL_MIXER)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Layer Mixer Node",
                    shortcut = "Alt+L",
                    onClick = {
                        onMutateGraph("Added Layer Mixer") {
                            ColorGraphMutations.addParallelOrLayerBranch(it, ColorNodeType.LAYER_MIXER)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Outside Node",
                    shortcut = "Alt+O",
                    onClick = { onMutateGraph("Added Outside Node") { ColorGraphMutations.addOutsideNode(it) } }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Splitter/Combiner RGB",
                    shortcut = "Alt+Y",
                    onClick = {
                        onMutateGraph("Added RGB Splitter/Combiner") {
                            ColorGraphMutations.addSplitterCombinerNodes(it, SplitterChannelMode.RGB)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Key Mixer Node",
                    shortcut = "Alt+K",
                    onClick = { onMutateGraph("Added Key Mixer Node") { ColorGraphMutations.addKeyMixerNode(it) } }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial + CPW",
                    shortcut = "Alt+C",
                    onClick = {
                        onMutateGraph("Added Serial Node + Circular Power Window") {
                            ColorGraphMutations.addSerialNodeWithWindow(it, PowerWindowShape.CIRCLE)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial + LPW",
                    shortcut = "Alt+Q",
                    onClick = {
                        onMutateGraph("Added Serial Node + Linear Power Window") {
                            ColorGraphMutations.addSerialNodeWithWindow(it, PowerWindowShape.LINEAR)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial + PPW",
                    onClick = {
                        onMutateGraph("Added Serial Node + Polygon Power Window") {
                            ColorGraphMutations.addSerialNodeWithWindow(it, PowerWindowShape.POLYGON)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Add Serial + PCW",
                    onClick = {
                        onMutateGraph("Added Serial Node + Curve Power Window") {
                            ColorGraphMutations.addSerialNodeWithWindow(it, PowerWindowShape.CURVE)
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Extract Current Node",
                    shortcut = "E",
                    enabled = !targetNode.isLocked,
                    onClick = {
                        onMutateGraph("Extracted Current Node (E)") { ColorGraphMutations.extractNode(it, targetNode.id) }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = if (graph.hasAlphaOutput) "Remove Alpha Output" else "Add Alpha Output",
                    isChecked = graph.hasAlphaOutput,
                    isDividerAfter = true,
                    onClick = {
                        onMutateGraph("Toggled Alpha Output") { g ->
                            val next = !g.hasAlphaOutput
                            if (next) {
                                ColorGraphMutations.connectPorts(g.copy(hasAlphaOutput = true), targetNode.id, "output", isKeyChannel = true)
                            } else {
                                g.copy(hasAlphaOutput = false, connections = g.connections.filterNot { it.isKeyChannel && it.toNodeId == "output" })
                            }
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Node Cache",
                    enabled = !targetNode.isLocked,
                    children = listOf("Auto", "On", "Off").map { cm ->
                        ResolveContextMenuEntry(
                            label = cm,
                            isChecked = targetNode.nodeCacheMode == cm,
                            onClick = {
                                onMutateGraph("Node Cache -> $cm") { g ->
                                    g.copy(nodes = g.nodes.map { n -> if (n.id == targetNode.id) n.copy(nodeCacheMode = cm) else n })
                                }
                            }
                        )
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "LUT",
                    enabled = !targetNode.isLocked,
                    children = listOf(
                        ResolveContextMenuEntry(
                            label = "No LUT",
                            isChecked = targetNode.lutName.isEmpty(),
                            isDividerAfter = allLutNames.isNotEmpty(),
                            onClick = {
                                onMutateGraph("Cleared Node LUT") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(lutName = "", lutPathOrBuiltInId = "") else n
                                    })
                                }
                            }
                        )
                    ) + allLutNames.map { ln ->
                        val lutTitle = BuiltInLuts.catalog[ln]?.title ?: ln
                        ResolveContextMenuEntry(
                            label = lutTitle,
                            isChecked = targetNode.lutName == lutTitle || targetNode.lutPathOrBuiltInId == ln,
                            onClick = {
                                onMutateGraph("Applied 3D LUT: $lutTitle") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(lutName = lutTitle, lutPathOrBuiltInId = ln) else n
                                    })
                                }
                            }
                        )
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Composite Mode",
                    enabled = !targetNode.isLocked,
                    children = CompositeMode.entries.map { cm ->
                        ResolveContextMenuEntry(
                            label = cm.displayName,
                            isChecked = targetNode.layerCompositeMode == cm,
                            onClick = {
                                onMutateGraph("Composite Mode -> ${cm.displayName}") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(layerCompositeMode = cm) else n
                                    })
                                }
                            }
                        )
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Color Space",
                    enabled = !targetNode.isLocked,
                    children = listOf(
                        ResolveColorSpace.USE_TIMELINE,
                        ResolveColorSpace.DAVINCI_WIDE_GAMUT,
                        ResolveColorSpace.REC_709,
                        ResolveColorSpace.HSV,
                        ResolveColorSpace.YUV,
                        ResolveColorSpace.CIE_LAB,
                        ResolveColorSpace.ACES_AP1
                    ).map { cs ->
                        ResolveContextMenuEntry(
                            label = cs.displayName,
                            isChecked = targetNode.nodeColorSpace == cs,
                            onClick = {
                                onMutateGraph("Set Node Color Space: ${cs.displayName}") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(nodeColorSpace = cs) else n
                                    })
                                }
                            }
                        )
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Gamma",
                    enabled = !targetNode.isLocked,
                    children = listOf(
                        ResolveGammaCurve.USE_TIMELINE,
                        ResolveGammaCurve.LINEAR,
                        ResolveGammaCurve.DAVINCI_INTERMEDIATE,
                        ResolveGammaCurve.GAMMA_2_4,
                        ResolveGammaCurve.REC_709_SCENE,
                        ResolveGammaCurve.ACES_CCT,
                        ResolveGammaCurve.ST2084_PQ
                    ).map { gm ->
                        ResolveContextMenuEntry(
                            label = gm.displayName,
                            isChecked = targetNode.nodeGamma == gm,
                            onClick = {
                                onMutateGraph("Set Node Gamma: ${gm.displayName}") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(nodeGamma = gm) else n
                                    })
                                }
                            }
                        )
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Channels",
                    enabled = !targetNode.isLocked,
                    isDividerAfter = onSaveSharedNode == null && sharedNodes.isEmpty(),
                    children = listOf(
                        ResolveContextMenuEntry(
                            label = "Channel 1",
                            isChecked = targetNode.enableChannel1,
                            onClick = {
                                onMutateGraph("Toggled Node Channel 1") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(enableChannel1 = !n.enableChannel1) else n
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Channel 2",
                            isChecked = targetNode.enableChannel2,
                            onClick = {
                                onMutateGraph("Toggled Node Channel 2") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(enableChannel2 = !n.enableChannel2) else n
                                    })
                                }
                            }
                        ),
                        ResolveContextMenuEntry(
                            label = "Channel 3",
                            isChecked = targetNode.enableChannel3,
                            onClick = {
                                onMutateGraph("Toggled Node Channel 3") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) n.copy(enableChannel3 = !n.enableChannel3) else n
                                    })
                                }
                            }
                        )
                    )
                )
            )
            if (onSaveSharedNode != null) {
                add(
                    ResolveContextMenuEntry(
                        label = "Save as Shared Node",
                        enabled = !targetNode.isLocked,
                        isDividerAfter = sharedNodes.isEmpty() && targetNode.sharedNodeId == null,
                        onClick = { onSaveSharedNode(targetNode) }
                    )
                )
            }
            if (sharedNodes.isNotEmpty()) {
                sharedNodes.forEachIndexed { shIdx, sh ->
                    val sid = sh.sharedNodeId ?: sh.id
                    val shLabel = sh.label.ifEmpty { "Shared ${shIdx + 1}" }
                    add(
                        ResolveContextMenuEntry(
                            label = "Link Shared Node ($shLabel)",
                            enabled = !targetNode.isLocked,
                            isChecked = targetNode.sharedNodeId == sid,
                            isDividerAfter = shIdx == sharedNodes.lastIndex && targetNode.sharedNodeId == null,
                            onClick = {
                                onMutateGraph("Linked Shared Node ($shLabel)") { g ->
                                    g.copy(nodes = g.nodes.map { n ->
                                        if (n.id == targetNode.id) sh.copy(
                                            id = n.id,
                                            nodeNumber = n.nodeNumber,
                                            gridX = n.gridX,
                                            gridY = n.gridY,
                                            enabled = n.enabled,
                                            sharedNodeId = sid
                                        ) else n
                                    })
                                }
                            }
                        )
                    )
                }
            }
            if (targetNode.sharedNodeId != null) {
                add(
                    ResolveContextMenuEntry(
                        label = "Unlock Shared Node",
                        enabled = !targetNode.isLocked,
                        isDividerAfter = true,
                        onClick = {
                            onMutateGraph("Unlocked Shared Node ${targetNode.nodeNumber}") { g ->
                                g.copy(nodes = g.nodes.map { n ->
                                    if (n.id == targetNode.id) n.copy(sharedNodeId = null) else n
                                })
                            }
                        }
                    )
                )
            }
            if (onGenerateCubeLut != null) {
                add(
                    ResolveContextMenuEntry(
                        label = "Generate 33 Point Cube LUT",
                        onClick = { onGenerateCubeLut(33) }
                    )
                )
                add(
                    ResolveContextMenuEntry(
                        label = "Generate 65 Point Cube LUT",
                        isDividerAfter = true,
                        onClick = { onGenerateCubeLut(65) }
                    )
                )
            }
            add(
                ResolveContextMenuEntry(
                    label = "Toggle Enable/Disable Node",
                    shortcut = "Ctrl+D",
                    isChecked = targetNode.enabled,
                    onClick = {
                        onMutateGraph("Toggled Node Enable") { g ->
                            g.copy(nodes = g.nodes.map { n ->
                                if (n.id == targetNode.id) n.copy(enabled = !n.enabled) else n
                            })
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Disable/Enable All Nodes",
                    shortcut = "Alt+D",
                    isChecked = graph.bypassAllGrades,
                    onClick = {
                        onMutateGraph("Toggled All Nodes (Alt+D)") { ColorGraphMutations.disableAllNodes(it) }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Reset Selected Node Grade",
                    enabled = !targetNode.isLocked,
                    onClick = {
                        onMutateGraph("Reset Node ${targetNode.nodeNumber} Grade") { g ->
                            g.copy(
                                nodes = g.nodes.map { n ->
                                    if (n.id == targetNode.id) {
                                        ColorNode(
                                            id = n.id,
                                            nodeNumber = n.nodeNumber,
                                            label = n.label,
                                            nodeColor = n.nodeColor,
                                            type = n.type,
                                            splitterMode = n.splitterMode,
                                            useOfxAlpha = n.useOfxAlpha,
                                            gridX = n.gridX,
                                            gridY = n.gridY
                                        )
                                    } else n
                                }
                            )
                        }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Delete Selected Node",
                    shortcut = "Del",
                    enabled = !targetNode.isLocked,
                    onClick = {
                        onMutateGraph("Deleted Color Node") { ColorGraphMutations.deleteNode(it, targetNode.id) }
                    }
                )
            )
            add(
                ResolveContextMenuEntry(
                    label = "Reset Entire Node Graph",
                    onClick = {
                        onMutateGraph("Reset All Nodes") { ColorNodeGraph.defaultSingleNode() }
                    }
                )
            )
        }
    }
}

