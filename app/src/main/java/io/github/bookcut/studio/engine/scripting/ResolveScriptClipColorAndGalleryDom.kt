/**
 * BookCut Studio — TimelineItem, Color Node Graph / ASC-CDL & Gallery Scripting DOM
 *
 * Implements `ScriptRuntime` method bindings for clip-level editorial properties, color grading,
 * node graphs, and Gallery still / PowerGrade albums:
 * - `ScriptTimelineItem`: frame geometry (`GetStart`, `GetEnd`, `GetDuration`, `GetLeftOffset`, `GetRightOffset`),
 *   inspector properties (`GetProperty`/`SetProperty`, `GetProperties`/`SetProperties`), speed (`GetSpeed`/`SetSpeed`),
 *   markers/flags/clip color, mirrored ASC-CDL (`SetCDL`/`GetCDL`), node LUTs, `.cube` LUT export (`ExportLUT`),
 *   grade copying (`CopyGrades`), and per-clip Fusion composition management (`AddFusionComp`, `GetFusionCompByIndex`)
 * - `ScriptGraph`: 1-based corrector node inspection, enable/disable toggles, LUT assignment, `.drx` grade application, and reset
 * - `ScriptGallery`, `ScriptGalleryStillAlbum`, `ScriptGalleryStill`: still & PowerGrade album management and `.drx` + `.png` export/import
 *
 * 日本語概要:
 * タイムラインクリップ属性・カラーノードグラフ／ASC-CDL・ギャラリースチル操作向けのスクリプト DOM 実装です。
 * - `TimelineItem` の尺・オフセット取得、インスペクタ属性 (`GetProperties`/`SetProperties`)、速度変更 (`GetSpeed`/`SetSpeed`)、
 *   プライマリホイール連動 `SetCDL`/`GetCDL`、3D `.cube` LUT 適用／書き出し、グレードコピー、Fusion コンポ操作
 * - `Graph` によるノード単位の有効化切替・LUT 設定・`.drx` グレード適用・リセット
 * - `Gallery` / `GalleryStillAlbum` / `GalleryStill` によるスチル／パワーグレード管理および `.drx` 入出力を評価
 */
package io.github.bookcut.studio.engine.scripting

import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.AscCdlSpec
import io.github.bookcut.studio.core.model.ColorKeyframeSnapshot
import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.CompositeMode
import io.github.bookcut.studio.core.model.DynamicZoomEase
import io.github.bookcut.studio.core.model.GalleryStill
import io.github.bookcut.studio.core.model.PhotoDeliverSettings
import io.github.bookcut.studio.core.model.PhotoExportFormatType
import io.github.bookcut.studio.core.model.PhotoExportScaleMode
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.TransitionSpec
import io.github.bookcut.studio.core.model.UndoStackDomain
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.AudioSilenceAndTranscriptEngine
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.CubeLutEngine
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.applyAutoColorToTimelineClips
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.parseRemoveSilenceOptions
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun ScriptRuntime.resolveScriptTimelineClip(timelineId: String, clipId: String): TimelineClip? =
    controller.uiState.value.activeProject.timelines
        .firstOrNull { it.id == timelineId }
        ?.clips
        ?.firstOrNull { it.id == clipId }


/**
 * Evaluates `TimelineItem` DOM methods (geometry, properties, speed, markers, CDL, LUTs, grade copy, Fusion comps).
 *
 * 日本語: タイムライン上の個別クリップに対するトランスフォーム・速度・CDL・LUT・Fusion コンポ操作を評価します。
 */
internal fun ScriptRuntime.evalScriptTimelineItemCall(
    timelineId: String,
    clipId: String,
    method: String,
    args: List<Any?>
): Any? {
    fun currentClip(): TimelineClip? = resolveScriptTimelineClip(timelineId, clipId)
    fun mutateThisClip(transform: (TimelineClip) -> TimelineClip) {
        controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
            p.copy(
                timelines = p.timelines.map { t ->
                    if (t.id != timelineId) t else {
                        t.copy(clips = t.clips.map { c -> if (c.id == clipId) transform(c) else c })
                    }
                }
            )
        }
    }

    val clip = currentClip() ?: return null
    return when (method) {
        "GetName" -> clip.name
        "GetDuration" -> clip.durationFrames
        "GetStart" -> clip.recordStartFrame
        "GetEnd" -> clip.recordEndFrame
        "GetLeftOffset" -> clip.sourceStartFrame
        "GetRightOffset" -> (clip.sourceStartFrame + clip.durationFrames)
        "GetMediaPoolItem" -> clip.mediaPoolItemId?.let { ScriptMediaPoolItem(it) }
        "GetProperty", "GetProperties" -> {
            val key = args.firstOrNull()?.toString()?.trim().orEmpty()
            val pr = clip.properties
            val all = linkedMapOf<String, Any>(
                "Pan" to pr.positionX.toDouble(),
                "Tilt" to pr.positionY.toDouble(),
                "ZoomX" to pr.zoomX.toDouble(),
                "ZoomY" to pr.zoomY.toDouble(),
                "ZoomGang" to pr.zoomGang,
                "RotationAngle" to pr.rotationAngle.toDouble(),
                "AnchorPointX" to pr.anchorX.toDouble(),
                "AnchorPointY" to pr.anchorY.toDouble(),
                "Pitch" to pr.pitch.toDouble(),
                "Yaw" to pr.yaw.toDouble(),
                "FlipX" to pr.flipH,
                "FlipY" to pr.flipV,
                "CropLeft" to pr.cropLeft.toDouble(),
                "CropRight" to pr.cropRight.toDouble(),
                "CropTop" to pr.cropTop.toDouble(),
                "CropBottom" to pr.cropBottom.toDouble(),
                "CropSoftness" to pr.cropSoftness.toDouble(),
                "CropRetain" to pr.retainImagePosition,
                "Opacity" to pr.opacity.toDouble(),
                "CompositeMode" to pr.compositeMode.displayName,
                "DynamicZoomEase" to pr.dynamicZoomEase.label,
                "Distortion" to pr.lensDistortion.toDouble(),
                "Volume" to pr.audioVolumeDb.toDouble(),
                "AudioVolume" to pr.audioVolumeDb.toDouble(),
                "AudioPan" to pr.audioPan.toDouble(),
                "VoiceIsolation" to pr.voiceIsolationEnabled,
                "DialogueLeveler" to pr.dialogueLevelerEnabled,
                "FadeIn" to pr.fadeInFrames,
                "FadeOut" to pr.fadeOutFrames,
                "Text" to pr.textContent,
                "FontSize" to pr.fontSize.toDouble()
            )
            if (key.isEmpty()) all else all.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
        }
        "SetProperty", "SetProperties" -> {
            val updates: Map<String, Any?> = if (args.firstOrNull() is Map<*, *>) {
                (args.first() as Map<*, *>).entries.associate { it.key.toString() to it.value }
            } else {
                val k = args.getOrNull(0)?.toString().orEmpty()
                if (k.isEmpty()) return false
                mapOf(k to args.getOrNull(1))
            }
            mutateThisClip { c ->
                var pr = c.properties
                for ((k, rawV) in updates) {
                    pr = applyClipPropertyUpdate(pr, k, rawV)
                }
                c.copy(properties = pr)
            }
            true
        }
        "GetSpeed" -> (clip.properties.speedPercent * (if (clip.properties.reverseSpeed) -1f else 1f)).toDouble()
        "SetSpeed" -> {
            val rawArg = args.firstOrNull() ?: return false
            val parsed = when (rawArg) {
                is Number -> rawArg.toDouble()
                else -> rawArg.toString().trim().toDoubleOrNull() ?: return false
            }
            if (!parsed.isFinite()) return false
            val reverse = parsed < 0.0
            val absSpeed = abs(parsed)
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(
                    timelines = p.timelines.map { t ->
                        if (t.id != timelineId) t else {
                            TimelineEditEngine.retimeClip(
                                timeline = t,
                                clipId = clipId,
                                newSpeedPercent = absSpeed.toFloat(),
                                reverseSpeed = reverse,
                                rippleTimeline = false
                            )
                        }
                    }
                )
            }
            true
        }
        "SetClipColor" -> {
            val color = args.firstOrNull()?.toString().orEmpty()
            mutateThisClip { it.copy(clipColor = color) }
            true
        }
        "GetClipColor" -> clip.clipColor
        "AddFlag" -> {
            val color = args.firstOrNull()?.toString()?.trim().orEmpty()
            if (color.isEmpty()) false else {
                mutateThisClip { c -> c.copy(flags = (c.flags + color).distinct()) }
                true
            }
        }
        "GetFlagList" -> clip.flags
        "ApplyAutoColor" -> {
            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
                applyAutoColorToTimelineClips(context, p, timelineId, setOf(clipId)).first
            }
            true
        }
        "ClearAutoColor" -> {
            controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
                p.copy(
                    timelines = p.timelines.map { t ->
                        if (t.id != timelineId) t else {
                            t.copy(
                                clips = t.clips.map { c ->
                                    if (c.id == clipId) {
                                        c.copy(
                                            autoColorEnabled = false,
                                            colorNodeGraph = ColorNodeGraph.defaultSingleNode()
                                        )
                                    } else c
                                }
                            )
                        }
                    }
                )
            }
            true
        }
        "GetCDL" -> {
            val requestedIdx = if (args.isNotEmpty()) toLong(args[0]).toInt().coerceAtLeast(1) else 1
            readClipCdlMap(timelineId, clipId, requestedIdx)
        }
        "SetCDL" -> {
            val dict = args.firstOrNull() as? Map<*, *> ?: return false
            applyClipCdlMap(timelineId, clipId, dict)
        }
        "GetNumNodes" -> {
            val proj = controller.uiState.value.activeProject
            resolveEffectiveScriptClipGraph(proj, clip).nodes.size
        }
        "GetNodeLabel" -> {
            val nodeIdx = toLong(args.firstOrNull()).toInt()
            val proj = controller.uiState.value.activeProject
            val g = resolveEffectiveScriptClipGraph(proj, clip)
            findNode1Based(g, nodeIdx)?.label
        }
        "SetNodeLabel" -> {
            val nodeIdx = toLong(args.getOrNull(0)).toInt()
            val label = args.getOrNull(1)?.toString() ?: return false
            val proj = controller.uiState.value.activeProject
            val g = resolveEffectiveScriptClipGraph(proj, clip)
            val targetNode = findNode1Based(g, nodeIdx) ?: return false
            if (clip.isNodeGraphLocked || targetNode.isLocked) return false
            mutateClipColorGraphInProject(timelineId, clipId) { graph ->
                val hit = findNode1Based(graph, nodeIdx) ?: return@mutateClipColorGraphInProject graph
                graph.copy(nodes = graph.nodes.map { n -> if (n.id == hit.id) n.copy(label = label) else n })
            }
        }
        "GetLUT" -> {
            val nodeIdx = toLong(args.firstOrNull()).toInt()
            val proj = controller.uiState.value.activeProject
            val g = resolveEffectiveScriptClipGraph(proj, clip)
            val node = findNode1Based(g, nodeIdx) ?: return null
            node.lutName.ifBlank { node.lutPathOrBuiltInId }
        }
        "SetLUT" -> {
            val nodeIdx = toLong(args.getOrNull(0)).toInt()
            val lutPath = args.getOrNull(1)?.toString()?.trim().orEmpty()
            applyLutToClipNode(timelineId, clipId, nodeIdx, lutPath)
        }
        "SetNodeEnabled" -> {
            val nodeIdx = toLong(args.getOrNull(0)).toInt()
            val enabled = isTruthy(args.getOrNull(1))
            val proj = controller.uiState.value.activeProject
            val g = resolveEffectiveScriptClipGraph(proj, clip)
            val targetNode = findNode1Based(g, nodeIdx) ?: return false
            if (clip.isNodeGraphLocked || targetNode.isLocked) return false
            mutateClipColorGraphInProject(timelineId, clipId) { graph ->
                val hit = findNode1Based(graph, nodeIdx) ?: return@mutateClipColorGraphInProject graph
                graph.copy(nodes = graph.nodes.map { n -> if (n.id == hit.id) n.copy(enabled = enabled) else n })
            }
        }
        "ExportLUT" -> {
            val rawType = args.getOrNull(0)
            val targetPath = args.getOrNull(1)?.toString()?.trim().orEmpty()
            if (targetPath.isEmpty()) return false
            val lutSize = when (rawType) {
                is Number -> when (rawType.toInt()) {
                    0 -> 17
                    1 -> 33
                    2 -> 65
                    17 -> 17
                    33 -> 33
                    65 -> 65
                    else -> 33
                }
                is String -> when {
                    rawType.contains("65") -> 65
                    rawType.contains("17") -> 17
                    rawType == "0" -> 17
                    rawType == "2" -> 65
                    else -> 33
                }
                else -> 33
            }
            val proj = controller.uiState.value.activeProject
            val tl = proj.timelines.firstOrNull { it.id == timelineId } ?: proj.activeTimeline ?: return false
            val mediaItem = clip.mediaPoolItemId?.let { mid -> proj.mediaPool.firstOrNull { it.id == mid } }
            val requestedFile = File(targetPath)
            val lutTitle = requestedFile.nameWithoutExtension.ifBlank { clip.name.substringBeforeLast('.').ifBlank { "ResolveGrade" } }
            val cubeText = CubeLutEngine.generateCubeFromMultiLevelPipeline(
                proj,
                tl,
                clip,
                mediaItem,
                customLuts = controller.customLuts,
                size = lutSize,
                title = lutTitle
            )
            runCatching {
                val appLutsDir = File(
                    io.github.bookcut.studio.ResolveApplication.instance?.filesDir
                        ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp"),
                    "LUTs"
                )
                var writtenFile = requestedFile
                val directOk = runCatching {
                    if (!writtenFile.isAbsolute) {
                        writtenFile = File(appLutsDir.apply { mkdirs() }, writtenFile.name)
                    } else {
                        writtenFile.parentFile?.mkdirs()
                    }
                    writtenFile.writeText(cubeText, Charsets.UTF_8)
                    writtenFile.exists() && writtenFile.length() > 0L
                }.getOrDefault(false)
                if (!directOk) {
                    val fallbackFile = File(appLutsDir.apply { mkdirs() }, requestedFile.name.ifBlank { "${lutTitle}.cube" })
                    fallbackFile.writeText(cubeText, Charsets.UTF_8)
                    writtenFile = fallbackFile
                }
                if (controller is ResolveViewModelImpl) {
                    controller.registerCubeLutCatalogOnly(lutTitle, cubeText)
                }
                val okCube = writtenFile.exists() && writtenFile.length() > 0L
                if (okCube) {
                    runCatching {
                        io.github.bookcut.studio.engine.deliver.MediaStoreExporter.publishRenderedFile(
                            io.github.bookcut.studio.ResolveApplication.instance,
                            writtenFile,
                            null
                        )
                    }
                }
                okCube
            }.getOrDefault(false)
        }
        "CopyGrades" -> {
            val rawTargets = args.firstOrNull() ?: return false
            val targetItems = when (rawTargets) {
                is ScriptRuntime.ScriptTimelineItem -> listOf(rawTargets)
                is Iterable<*> -> rawTargets.filterIsInstance<ScriptRuntime.ScriptTimelineItem>()
                else -> emptyList()
            }
            if (targetItems.isEmpty()) return false
            val proj = controller.uiState.value.activeProject
            val donorGraph = resolveEffectiveScriptClipGraph(proj, clip)
            var copiedAny = false
            for (tgt in targetItems) {
                val ok = mutateClipColorGraphInProject(tgt.timelineId, tgt.clipId) {
                    cloneScriptNodeGraph(donorGraph)
                }
                if (ok) copiedAny = true
            }
            copiedAny
        }
        "GetNodeGraph" -> {
            val layerIdx = if (args.isNotEmpty()) toLong(args[0]).toInt().coerceAtLeast(1) else 1
            ScriptGraph(timelineId, clipId, layerIdx)
        }
        "RippleDeleteSilence" -> {
            val dict = args.firstOrNull() as? Map<*, *>
            val opts = parseRemoveSilenceOptions(dict)
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                val curTl = p.timelines.firstOrNull { it.id == timelineId } ?: return@mutateProject p
                val (nextTl, _) = AudioSilenceAndTranscriptEngine.applyRippleDeleteSilence(
                    context = context,
                    project = p,
                    timeline = curTl,
                    targetClipIds = setOf(clipId),
                    options = opts
                )
                p.copy(timelines = p.timelines.map { if (it.id == timelineId) nextTl else it })
            }
            true
        }
        "AddTransition" -> {
            val trType = args.getOrNull(0)?.toString()?.takeIf { it.isNotBlank() }
                ?: if (clip.trackType == TrackType.AUDIO) "Cross Fade 0 dB" else "Cross Dissolve"
            val frames = toLong(args.getOrNull(1) ?: 24L).coerceAtLeast(2L)
            val bWidth = if (args.size >= 3) toDouble(args[2]).toFloat().coerceAtLeast(0f) else 0f
            val dipHex = if (args.size >= 4) toLong(args[3]) else 0xFF000000L
            val spec = TransitionSpec(
                type = trType,
                durationFrames = min(frames, clip.durationFrames.coerceAtLeast(2L)),
                borderWidth = bWidth,
                dipColorHex = dipHex
            )
            mutateThisClip { it.copy(startTransition = spec) }
            true
        }
        "GetFusionCompCount" -> 1L
        "GetFusionCompByIndex", "AddFusionComp" -> ScriptFusionComp(timelineId, clipId)
        "GetFades" -> {
            linkedMapOf(
                "fadeIn" to clip.properties.fadeInFrames,
                "fadeOut" to clip.properties.fadeOutFrames,
                "fadeInCurve" to clip.properties.fadeInCurve.toDouble(),
                "fadeOutCurve" to clip.properties.fadeOutCurve.toDouble()
            )
        }
        "SetFades" -> {
            val dict = args.firstOrNull() as? Map<*, *> ?: return false
            mutateThisClip { c ->
                val pr = c.properties
                val fIn = (dict["fadeIn"] ?: dict["fadeInFrames"])?.let(::toLong)?.coerceAtLeast(0L) ?: pr.fadeInFrames
                val fOut = (dict["fadeOut"] ?: dict["fadeOutFrames"])?.let(::toLong)?.coerceAtLeast(0L) ?: pr.fadeOutFrames
                val cIn = dict["fadeInCurve"]?.let(::toDouble)?.toFloat()?.coerceIn(-1f, 1f) ?: pr.fadeInCurve
                val cOut = dict["fadeOutCurve"]?.let(::toDouble)?.toFloat()?.coerceIn(-1f, 1f) ?: pr.fadeOutCurve
                c.copy(
                    properties = pr.copy(
                        fadeInFrames = fIn,
                        fadeOutFrames = fOut,
                        fadeInCurve = cIn,
                        fadeOutCurve = cOut
                    )
                )
            }
            true
        }
        else -> null
    }
}

internal val drxJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun ScriptRuntime.cloneScriptNodeGraph(donor: ColorNodeGraph): ColorNodeGraph {
    if (donor.nodes.isEmpty()) return ColorNodeGraph.defaultSingleNode()
    val idMap = HashMap<String, String>(donor.nodes.size)
    val clonedNodes = donor.nodes.map { n ->
        val freshId = "node_${UUID.randomUUID().toString().take(6)}"
        idMap[n.id] = freshId
        n.copy(id = freshId)
    }
    val clonedConns = donor.connections.map { conn ->
        conn.copy(
            id = "conn_${UUID.randomUUID().toString().take(6)}",
            fromNodeId = idMap[conn.fromNodeId] ?: conn.fromNodeId,
            toNodeId = idMap[conn.toNodeId] ?: conn.toNodeId
        )
    }
    return donor.copy(
        nodes = clonedNodes,
        connections = clonedConns,
        selectedNodeId = idMap[donor.selectedNodeId] ?: clonedNodes.first().id
    )
}

internal fun ScriptRuntime.resolveEffectiveScriptClipGraph(proj: ResolveProject, clip: TimelineClip): ColorNodeGraph {
    val raw = if (clip.useRemoteGrades && clip.mediaPoolItemId != null) {
        proj.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }?.remoteColorNodeGraph ?: clip.colorNodeGraph
    } else {
        clip.colorNodeGraph
    }
    return if (raw.nodes.isEmpty()) ColorNodeGraph.defaultSingleNode() else raw
}

internal fun ScriptRuntime.findNode1Based(graph: ColorNodeGraph, oneBasedIdx: Int): ColorNode? {
    if (oneBasedIdx < 1) return null
    return graph.nodes.firstOrNull { it.nodeNumber == oneBasedIdx }
        ?: graph.nodes.getOrNull(oneBasedIdx - 1)
}

internal fun ScriptRuntime.mutateClipColorGraphInProject(
    timelineId: String,
    clipId: String,
    transform: (ColorNodeGraph) -> ColorNodeGraph
): Boolean {
    val snapProj = controller.uiState.value.activeProject
    val snapTl = snapProj.timelines.firstOrNull { it.id == timelineId } ?: return false
    val snapClip = snapTl.clips.firstOrNull { it.id == clipId } ?: return false
    if (snapClip.isNodeGraphLocked) return false

    controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
        val tl = p.timelines.firstOrNull { it.id == timelineId } ?: return@mutateProject p
        val targetClip = tl.clips.firstOrNull { it.id == clipId } ?: return@mutateProject p
        if (targetClip.isNodeGraphLocked) return@mutateProject p

        val baseG = resolveEffectiveScriptClipGraph(p, targetClip)
        val nextG = transform(baseG)
        val remoteMediaId = if (targetClip.useRemoteGrades) targetClip.mediaPoolItemId else null

        val nextTimelines = p.timelines.map { t ->
            if (t.id != timelineId && remoteMediaId == null) t
            else t.copy(
                clips = t.clips.map { c ->
                    when {
                        t.id == timelineId && c.id == clipId -> {
                            val nextExtra = if (c.activeGradeVersionName.isNotBlank()) {
                                c.extraGradeVersions + (c.activeGradeVersionName to nextG)
                            } else c.extraGradeVersions
                            val nextKfs = if (c.colorKeyframes.isEmpty()) emptyList() else {
                                val localF = (tl.playheadFrame - c.recordStartFrame)
                                    .coerceIn(0L, (c.durationFrames - 1L).coerceAtLeast(0L))
                                val exIdx = c.colorKeyframes.indexOfFirst { it.localFrameOffset == localF }
                                if (exIdx >= 0) {
                                    c.colorKeyframes.mapIndexed { idx, kf -> if (idx == exIdx) kf.copy(graph = nextG) else kf }
                                } else {
                                    (c.colorKeyframes + ColorKeyframeSnapshot(
                                        localFrameOffset = localF,
                                        isDynamic = c.colorKeyframes.lastOrNull()?.isDynamic ?: true,
                                        graph = nextG,
                                        inputSizing = c.inputSizing
                                    )).sortedBy { it.localFrameOffset }
                                }
                            }
                            c.copy(
                                colorNodeGraph = nextG,
                                extraGradeVersions = nextExtra,
                                colorKeyframes = nextKfs
                            )
                        }
                        remoteMediaId != null && c.useRemoteGrades && c.mediaPoolItemId == remoteMediaId ->
                            c.copy(colorNodeGraph = nextG)
                        else -> c
                    }
                }
            )
        }
        val nextPool = if (remoteMediaId == null) {
            p.mediaPool
        } else {
            p.mediaPool.map { m ->
                if (m.id == remoteMediaId) m.copy(remoteColorNodeGraph = nextG) else m
            }
        }
        p.copy(timelines = nextTimelines, mediaPool = nextPool)
    }
    return true
}

internal fun ScriptRuntime.readClipCdlMap(
    timelineId: String,
    clipId: String,
    nodeIndex: Int = 1
): Map<String, String>? {
    val proj = controller.uiState.value.activeProject
    val clip = proj.timelines.firstOrNull { it.id == timelineId }?.clips?.firstOrNull { it.id == clipId }
        ?: return null
    val graph = resolveEffectiveScriptClipGraph(proj, clip)
    val n = findNode1Based(graph, nodeIndex) ?: graph.nodes.firstOrNull() ?: ColorNode(id = "node_01")
    val cdl = n.ascCdl
    if (cdl != null) {
        return linkedMapOf(
            "NodeIndex" to nodeIndex.toString(),
            "Slope" to String.format(Locale.US, "%.4f %.4f %.4f", cdl.slopeR, cdl.slopeG, cdl.slopeB),
            "Offset" to String.format(Locale.US, "%.4f %.4f %.4f", cdl.offsetR, cdl.offsetG, cdl.offsetB),
            "Power" to String.format(Locale.US, "%.4f %.4f %.4f", cdl.powerR, cdl.powerG, cdl.powerB),
            "Saturation" to String.format(Locale.US, "%.4f", cdl.saturation)
        )
    }
    val powR = (1f / (1f + n.gammaR).coerceAtLeast(0.08f)).coerceIn(0.1f, 8f)
    val powG = (1f / (1f + n.gammaG).coerceAtLeast(0.08f)).coerceIn(0.1f, 8f)
    val powB = (1f / (1f + n.gammaB).coerceAtLeast(0.08f)).coerceIn(0.1f, 8f)
    val sat = (n.saturation / 50.0f).coerceIn(0f, 4f)
    return linkedMapOf(
        "NodeIndex" to nodeIndex.toString(),
        "Slope" to String.format(Locale.US, "%.4f %.4f %.4f", n.gainR, n.gainG, n.gainB),
        "Offset" to String.format(Locale.US, "%.4f %.4f %.4f", n.liftR, n.liftG, n.liftB),
        "Power" to String.format(Locale.US, "%.4f %.4f %.4f", powR, powG, powB),
        "Saturation" to String.format(Locale.US, "%.4f", sat)
    )
}

internal fun ScriptRuntime.applyClipCdlMap(
    timelineId: String,
    clipId: String,
    dict: Map<*, *>
): Boolean {
    fun dictVal(key: String): String? =
        dict.entries.firstOrNull { it.key?.toString()?.equals(key, ignoreCase = true) == true }
            ?.value?.toString()?.trim()

    val nodeIdx = dictVal("NodeIndex")?.toIntOrNull() ?: 1
    val proj = controller.uiState.value.activeProject
    val clip = proj.timelines.firstOrNull { it.id == timelineId }?.clips?.firstOrNull { it.id == clipId }
        ?: return false
    val graph = resolveEffectiveScriptClipGraph(proj, clip)
    val targetNode = findNode1Based(graph, nodeIdx) ?: return false
    if (clip.isNodeGraphLocked || targetNode.isLocked) return false

    val slope = dictVal("Slope")?.split(Regex("\\s+"))?.mapNotNull { it.toFloatOrNull() }
    val offset = dictVal("Offset")?.split(Regex("\\s+"))?.mapNotNull { it.toFloatOrNull() }
    val power = dictVal("Power")?.split(Regex("\\s+"))?.mapNotNull { it.toFloatOrNull() }
    val sat = dictVal("Saturation")?.toFloatOrNull()

    return mutateClipColorGraphInProject(timelineId, clipId) { g ->
        val hit = findNode1Based(g, nodeIdx) ?: return@mutateClipColorGraphInProject g
        val prevCdl = hit.ascCdl
        val sR = slope?.getOrNull(0) ?: prevCdl?.slopeR ?: hit.gainR
        val sG = slope?.getOrNull(1) ?: slope?.getOrNull(0) ?: prevCdl?.slopeG ?: hit.gainG
        val sB = slope?.getOrNull(2) ?: slope?.getOrNull(0) ?: prevCdl?.slopeB ?: hit.gainB
        val oR = offset?.getOrNull(0) ?: prevCdl?.offsetR ?: hit.liftR
        val oG = offset?.getOrNull(1) ?: offset?.getOrNull(0) ?: prevCdl?.offsetG ?: hit.liftG
        val oB = offset?.getOrNull(2) ?: offset?.getOrNull(0) ?: prevCdl?.offsetB ?: hit.liftB
        val defPowR = prevCdl?.powerR ?: (1f / (1f + hit.gammaR).coerceAtLeast(0.08f)).coerceIn(0.05f, 8.0f)
        val defPowG = prevCdl?.powerG ?: (1f / (1f + hit.gammaG).coerceAtLeast(0.08f)).coerceIn(0.05f, 8.0f)
        val defPowB = prevCdl?.powerB ?: (1f / (1f + hit.gammaB).coerceAtLeast(0.08f)).coerceIn(0.05f, 8.0f)
        val pR = (power?.getOrNull(0) ?: defPowR).coerceIn(0.05f, 8.0f)
        val pG = (power?.getOrNull(1) ?: power?.getOrNull(0) ?: defPowG).coerceIn(0.05f, 8.0f)
        val pB = (power?.getOrNull(2) ?: power?.getOrNull(0) ?: defPowB).coerceIn(0.05f, 8.0f)
        val satVal = (sat ?: prevCdl?.saturation ?: (hit.saturation / 50f)).coerceIn(0f, 4f)
        val cdlSpec = AscCdlSpec(
            slopeR = sR,
            slopeG = sG,
            slopeB = sB,
            offsetR = oR,
            offsetG = oG,
            offsetB = oB,
            powerR = pR,
            powerG = pG,
            powerB = pB,
            saturation = satVal
        )
        val updated = hit.copy(
            ascCdl = cdlSpec,
            lumMix = 0f,
            gainY = 1f,
            gainR = sR,
            gainG = sG,
            gainB = sB,
            liftY = 0f,
            liftR = oR,
            liftG = oG,
            liftB = oB,
            gammaY = 0f,
            gammaR = (1f - pR).coerceIn(-3f, 0.9f),
            gammaG = (1f - pG).coerceIn(-3f, 0.9f),
            gammaB = (1f - pB).coerceIn(-3f, 0.9f),
            saturation = (satVal * 50f).coerceIn(0f, 100f)
        )
        g.copy(nodes = g.nodes.map { n -> if (n.id == hit.id) updated else n })
    }
}

internal fun ScriptRuntime.applyLutToClipNode(
    timelineId: String,
    clipId: String,
    nodeIdx: Int,
    lutPath: String
): Boolean {
    val proj = controller.uiState.value.activeProject
    val clip = proj.timelines.firstOrNull { it.id == timelineId }?.clips?.firstOrNull { it.id == clipId }
        ?: return false
    val graph = resolveEffectiveScriptClipGraph(proj, clip)
    val targetNode = findNode1Based(graph, nodeIdx) ?: return false
    if (clip.isNodeGraphLocked || targetNode.isLocked) return false

    if (lutPath.isEmpty()) {
        return mutateClipColorGraphInProject(timelineId, clipId) { g ->
            val hit = findNode1Based(g, nodeIdx) ?: return@mutateClipColorGraphInProject g
            g.copy(nodes = g.nodes.map { n -> if (n.id == hit.id) n.copy(lutName = "", lutPathOrBuiltInId = "") else n })
        }
    }

    val candidateFile = File(lutPath)
    var resolvedTitle = lutPath
    var resolvedId = lutPath

    if (candidateFile.exists() && candidateFile.isFile) {
        val cubeText = runCatching { candidateFile.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        val fileTitle = candidateFile.nameWithoutExtension.ifBlank { "CustomLUT" }
        val parsed = if (controller is ResolveViewModelImpl) {
            controller.registerCubeLutCatalogOnly(fileTitle, cubeText).getOrNull()
        } else {
            controller.importCubeLutText(fileTitle, cubeText, applyToActiveNode = false)
        } ?: return false
        resolvedTitle = parsed.title
        resolvedId = parsed.title
    } else {
        val matchedKey = controller.customLuts.keys.firstOrNull { it.equals(lutPath, ignoreCase = true) }
            ?: BuiltInLuts.resolveKey(lutPath)
        if (matchedKey != null) {
            resolvedTitle = matchedKey
            resolvedId = matchedKey
        } else if (lutPath.endsWith(".cube", ignoreCase = true) || lutPath.startsWith("/")) {
            return false
        }
    }

    return mutateClipColorGraphInProject(timelineId, clipId) { g ->
        val hit = findNode1Based(g, nodeIdx) ?: return@mutateClipColorGraphInProject g
        g.copy(
            nodes = g.nodes.map { n ->
                if (n.id == hit.id) n.copy(lutName = resolvedTitle, lutPathOrBuiltInId = resolvedId) else n
            }
        )
    }
}

/**
 * Evaluates `Graph` (Color Node Graph) DOM methods (`GetNumNodes`, `SetLUT`, `GetLUT`, `SetNodeEnabled`, `ApplyGradeFromDRX`, `ResetAllGrades`).
 *
 * 日本語: カラーノードグラフに対するノード数取得・LUT 設定・有効化切替・`.drx` 適用・全リセットを評価します。
 */
internal fun ScriptRuntime.evalScriptGraphCall(
    timelineId: String,
    clipId: String,
    layerIdx: Int,
    method: String,
    args: List<Any?>
): Any? {
    val proj = controller.uiState.value.activeProject
    val clip = proj.timelines.firstOrNull { it.id == timelineId }?.clips?.firstOrNull { it.id == clipId }
        ?: return null
    val effectiveGraph = resolveEffectiveScriptClipGraph(proj, clip)
    return when (method) {
        "GetNumNodes" -> effectiveGraph.nodes.size
        "GetNodeLabel" -> {
            val idx = toLong(args.firstOrNull()).toInt()
            findNode1Based(effectiveGraph, idx)?.label
        }
        "SetNodeLabel" -> {
            val idx = toLong(args.getOrNull(0)).toInt()
            val label = args.getOrNull(1)?.toString() ?: return false
            val target = findNode1Based(effectiveGraph, idx) ?: return false
            if (clip.isNodeGraphLocked || target.isLocked) return false
            mutateClipColorGraphInProject(timelineId, clipId) { g ->
                val hit = findNode1Based(g, idx) ?: return@mutateClipColorGraphInProject g
                g.copy(nodes = g.nodes.map { n -> if (n.id == hit.id) n.copy(label = label) else n })
            }
        }
        "GetLUT" -> {
            val idx = toLong(args.firstOrNull()).toInt()
            val node = findNode1Based(effectiveGraph, idx) ?: return null
            node.lutName.ifBlank { node.lutPathOrBuiltInId }
        }
        "SetLUT" -> {
            val idx = toLong(args.getOrNull(0)).toInt()
            val lutPath = args.getOrNull(1)?.toString()?.trim().orEmpty()
            applyLutToClipNode(timelineId, clipId, idx, lutPath)
        }
        "SetNodeEnabled" -> {
            val idx = toLong(args.getOrNull(0)).toInt()
            val enabled = isTruthy(args.getOrNull(1))
            val target = findNode1Based(effectiveGraph, idx) ?: return false
            if (clip.isNodeGraphLocked || target.isLocked) return false
            mutateClipColorGraphInProject(timelineId, clipId) { g ->
                val hit = findNode1Based(g, idx) ?: return@mutateClipColorGraphInProject g
                g.copy(nodes = g.nodes.map { n -> if (n.id == hit.id) n.copy(enabled = enabled) else n })
            }
        }
        "GetCDL" -> {
            val idx = if (args.isNotEmpty()) toLong(args[0]).toInt().coerceAtLeast(1) else 1
            readClipCdlMap(timelineId, clipId, idx)
        }
        "SetCDL" -> {
            val dict = args.firstOrNull() as? Map<*, *> ?: return false
            applyClipCdlMap(timelineId, clipId, dict)
        }
        "ResetAllGrades" -> {
            mutateClipColorGraphInProject(timelineId, clipId) { ColorNodeGraph.defaultSingleNode() }
        }
        "ApplyGradeFromDRX" -> {
            val path = args.getOrNull(0)?.toString()?.trim().orEmpty()
            if (path.isEmpty()) return false
            val drxFile = File(path)
            val loadedGraph: ColorNodeGraph? = if (drxFile.exists() && drxFile.isFile) {
                val txt = runCatching { drxFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
                runCatching { drxJson.decodeFromString(ColorNodeGraph.serializer(), txt) }.getOrNull()
                    ?: runCatching { drxJson.decodeFromString(GalleryStill.serializer(), txt).nodeGraph }.getOrNull()
            } else {
                val allStills = (proj.galleryStills + controller.uiState.value.powerGradeStills).distinctBy { it.id }
                allStills.firstOrNull { it.id == path || it.label == path }?.nodeGraph
            }
            if (loadedGraph == null) return false
            mutateClipColorGraphInProject(timelineId, clipId) {
                cloneScriptNodeGraph(loadedGraph)
            }
        }
        else -> null
    }
}

private fun matchesScriptGalleryAlbum(still: GalleryStill, targetAlbumName: String, isPowerGrade: Boolean): Boolean {
    if (still.isPowerGrade != isPowerGrade) return false
    val defaultAlbum = if (isPowerGrade) "Gallery Grade 1" else "Stills 1"
    val effAlbum = still.albumName.ifBlank { defaultAlbum }
    if (effAlbum.equals(targetAlbumName, ignoreCase = true)) return true
    if (isPowerGrade &&
        (targetAlbumName.equals("Gallery Grade 1", ignoreCase = true) ||
            targetAlbumName.equals("PowerGrade 1", ignoreCase = true)) &&
        (effAlbum.equals("Gallery Grade 1", ignoreCase = true) ||
            effAlbum.equals("PowerGrade 1", ignoreCase = true))
    ) {
        return true
    }
    return false
}

/**
 * Evaluates `Gallery` DOM methods (`GetGalleryStillAlbums`, `GetGalleryPowerGradeAlbums`, `GetAlbumName`, `SetAlbumName`, `CreateGalleryStillAlbum`).
 *
 * 日本語: ギャラリー内のスチルアルバム／パワーグレードアルバム一覧取得・名称変更・新規作成を評価します。
 */
internal fun ScriptRuntime.evalScriptGalleryCall(
    gallery: ScriptRuntime.ScriptGallery,
    projectId: String,
    method: String,
    args: List<Any?>
): Any? {
    fun currentProj(): ResolveProject = resolveScriptProject(projectId)
    val proj = currentProj()
    return when (method) {
        "GetGalleryStillAlbums" -> {
            val names = proj.galleryStills
                .filterNot { it.isPowerGrade }
                .map { it.albumName.ifBlank { "Stills 1" } }
                .distinct()
                .ifEmpty { listOf("Stills 1") }
            names.map { ScriptGalleryStillAlbum(projectId, it, isPowerGrade = false) }
        }
        "GetGalleryPowerGradeAlbums" -> {
            val allStills = (proj.galleryStills + controller.uiState.value.powerGradeStills).distinctBy { it.id }
            val names = allStills
                .filter { it.isPowerGrade }
                .map { it.albumName.ifBlank { "Gallery Grade 1" } }
                .distinctBy { it.lowercase(Locale.US) }
                .ifEmpty { listOf("Gallery Grade 1") }
            names.map { ScriptGalleryStillAlbum(projectId, it, isPowerGrade = true) }
        }
        "GetAlbumName" -> {
            (args.firstOrNull() as? ScriptRuntime.ScriptGalleryStillAlbum)?.albumName
        }
        "SetAlbumName" -> {
            val album = args.getOrNull(0) as? ScriptRuntime.ScriptGalleryStillAlbum ?: return false
            val newName = args.getOrNull(1)?.toString()?.trim().orEmpty()
            if (newName.isEmpty()) return false
            val oldName = album.albumName
            if (proj.galleryStills.any { matchesScriptGalleryAlbum(it, oldName, album.isPowerGrade) }) {
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
                    p.copy(
                        galleryStills = p.galleryStills.map { s ->
                            if (matchesScriptGalleryAlbum(s, oldName, album.isPowerGrade)) {
                                s.copy(albumName = newName)
                            } else s
                        }
                    )
                }
            }
            if (controller.uiState.value.powerGradeStills.any { matchesScriptGalleryAlbum(it, oldName, album.isPowerGrade) }) {
                controller.updateUi { st ->
                    st.copy(
                        powerGradeStills = st.powerGradeStills.map { s ->
                            if (matchesScriptGalleryAlbum(s, oldName, album.isPowerGrade)) {
                                s.copy(albumName = newName)
                            } else s
                        }
                    )
                }
            }
            if (gallery.currentStillAlbumName == oldName) gallery.currentStillAlbumName = newName
            album.albumName = newName
            true
        }
        "GetCurrentStillAlbum" -> {
            val fallback = proj.galleryStills.firstOrNull { !it.isPowerGrade }?.albumName?.ifBlank { "Stills 1" }
                ?: gallery.currentStillAlbumName
            ScriptGalleryStillAlbum(projectId, fallback, isPowerGrade = false)
        }
        "SetCurrentStillAlbum" -> {
            val album = args.firstOrNull() as? ScriptRuntime.ScriptGalleryStillAlbum ?: return false
            gallery.currentStillAlbumName = album.albumName
            true
        }
        "CreateGalleryStillAlbum" -> {
            val existingCount = proj.galleryStills.filterNot { it.isPowerGrade }.map { it.albumName }.distinct().size
            val newName = "Stills ${existingCount + 2}"
            gallery.currentStillAlbumName = newName
            ScriptGalleryStillAlbum(projectId, newName, isPowerGrade = false)
        }
        else -> null
    }
}

/**
 * Evaluates `GalleryStillAlbum` DOM methods (`GetStills`, `GetLabel`, `SetLabel`, `ImportStills`, `ExportStills`, `DeleteStills`).
 *
 * 日本語: ギャラリースチルアルバム内のスチル取得・ラベル編集・`.drx` インポート／エクスポート・削除を評価します。
 */
internal fun ScriptRuntime.evalScriptGalleryStillAlbumCall(
    projectId: String,
    albumName: String,
    isPowerGrade: Boolean,
    method: String,
    args: List<Any?>
): Any? {
    fun currentProj(): ResolveProject = resolveScriptProject(projectId)
    val proj = currentProj()
    val combinedStills = (proj.galleryStills + controller.uiState.value.powerGradeStills).distinctBy { it.id }
    return when (method) {
        "GetStills" -> {
            combinedStills
                .filter { matchesScriptGalleryAlbum(it, albumName, isPowerGrade) }
                .map { ScriptGalleryStill(projectId, it.id) }
        }
        "GetLabel" -> {
            val stillRef = args.firstOrNull() as? ScriptRuntime.ScriptGalleryStill ?: return null
            combinedStills.firstOrNull { it.id == stillRef.stillId }?.label
        }
        "SetLabel" -> {
            val stillRef = args.getOrNull(0) as? ScriptRuntime.ScriptGalleryStill ?: return false
            val newLabel = args.getOrNull(1)?.toString().orEmpty()
            val inProj = proj.galleryStills.any { it.id == stillRef.stillId }
            val inPg = controller.uiState.value.powerGradeStills.any { it.id == stillRef.stillId }
            if (!inProj && !inPg) return false
            if (inProj) {
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
                    p.copy(
                        galleryStills = p.galleryStills.map { s ->
                            if (s.id == stillRef.stillId) s.copy(label = newLabel) else s
                        }
                    )
                }
            }
            if (inPg) {
                controller.updateUi { st ->
                    st.copy(
                        powerGradeStills = st.powerGradeStills.map { s ->
                            if (s.id == stillRef.stillId) s.copy(label = newLabel) else s
                        }
                    )
                }
            }
            true
        }
        "DeleteStills" -> {
            val raw = args.firstOrNull() ?: return false
            val targets = when (raw) {
                is ScriptRuntime.ScriptGalleryStill -> setOf(raw.stillId)
                is Iterable<*> -> raw.filterIsInstance<ScriptRuntime.ScriptGalleryStill>().map { it.stillId }.toSet()
                else -> emptySet()
            }
            if (targets.isEmpty()) return false
            if (proj.galleryStills.any { it.id in targets }) {
                controller.mutateProject(UndoStackDomain.COLOR_AND_PHOTO) { p ->
                    p.copy(galleryStills = p.galleryStills.filterNot { it.id in targets })
                }
            }
            if (controller.uiState.value.powerGradeStills.any { it.id in targets }) {
                controller.updateUi { st ->
                    st.copy(powerGradeStills = st.powerGradeStills.filterNot { it.id in targets })
                }
            }
            true
        }
        "ExportStills" -> {
            val raw = args.getOrNull(0) ?: return false
            val folderPath = args.getOrNull(1)?.toString()?.trim().orEmpty()
            val filePrefix = args.getOrNull(2)?.toString()?.trim().orEmpty().ifBlank { "Still" }
            val formatRaw = args.getOrNull(3)?.toString()?.trim()?.lowercase(Locale.US).orEmpty().ifBlank { "png" }
            if (folderPath.isEmpty()) return false
            val targets = when (raw) {
                is ScriptRuntime.ScriptGalleryStill -> listOf(raw.stillId)
                is Iterable<*> -> raw.filterIsInstance<ScriptRuntime.ScriptGalleryStill>().map { it.stillId }
                else -> emptyList()
            }
            if (targets.isEmpty()) return false
            val outDir = File(folderPath).apply { mkdirs() }
            var exportedCount = 0
            targets.forEachIndexed { idx, sid ->
                val still = combinedStills.firstOrNull { it.id == sid } ?: return@forEachIndexed
                val stem = "${filePrefix}_${still.label.replace('.', '_')}_${idx + 1}"
                val drxFile = File(outDir, "$stem.drx")
                runCatching {
                    drxFile.writeText(drxJson.encodeToString(ColorNodeGraph.serializer(), still.nodeGraph), Charsets.UTF_8)
                }
                if (formatRaw == "drx") {
                    if (drxFile.exists()) exportedCount++
                } else {
                    val fmt = when (formatRaw) {
                        "jpg", "jpeg" -> PhotoExportFormatType.JPEG
                        "webp" -> PhotoExportFormatType.WEBP
                        "tif", "tiff" -> PhotoExportFormatType.TIFF
                        else -> PhotoExportFormatType.PNG
                    }
                    val imgFile = File(outDir, "$stem.${fmt.extension}")
                    val w = still.thumbWidth.coerceAtLeast(16)
                    val h = still.thumbHeight.coerceAtLeast(16)
                    val px = if (still.previewArgbThumb.size >= w * h) {
                        still.previewArgbThumb.toIntArray()
                    } else {
                        IntArray(w * h) { 0xFF1E2228.toInt() }
                    }
                    val ok = DeliverRenderEngine.exportPhotoBitmapToFile(
                        argbPixels = px,
                        width = w,
                        height = h,
                        settings = PhotoDeliverSettings(
                            format = fmt,
                            scaleMode = PhotoExportScaleMode.ORIGINAL,
                            targetDirectory = outDir.absolutePath
                        ),
                        outputFile = imgFile,
                        context = context ?: ResolveApplication.instance
                    )
                    if (ok) exportedCount++
                }
            }
            exportedCount > 0
        }
        else -> null
    }
}

/** Evaluates `GalleryStill` DOM methods (`GetLabel`) / 個別ギャラリースチルのラベル参照を評価します。 */
internal fun ScriptRuntime.evalScriptGalleryStillCall(
    projectId: String,
    stillId: String,
    method: String,
    args: List<Any?>
): Any? {
    val state = controller.uiState.value
    val proj = state.projects.firstOrNull { it.id == projectId } ?: state.activeProject
    val still = (proj.galleryStills + state.powerGradeStills).firstOrNull { it.id == stillId } ?: return null
    return when (method) {
        "GetLabel" -> still.label
        else -> null
    }
}
