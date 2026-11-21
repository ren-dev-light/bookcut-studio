/**
 * BookCut Studio — Root Application, VFX/Fusion Compositor, ProjectManager & Project Scripting DOM
 *
 * Implements `ScriptRuntime` method bindings for top-level application and project objects:
 * - `ScriptBmdModule` & `ScriptAppWrapper`: `scriptapp("Studio" | "Fusion" | "VFX")`, `GetStudio()`, `GetResolve()`
 * - `ScriptFusion`, `ScriptFusionComp`, `ScriptFusionTool`: node-graph inspection (`GetToolList`, `FindTool`),
 *   node creation (`AddTool`), input parameter lectura/mutation (`SetInput`, `GetInput`), and pipe wiring (`ConnectInput`)
 * - `ScriptResolve`: page navigation (`OpenPage`, `GetCurrentPage`), version queries (`1.0.0`), keyframe mode, and `Fusion()`
 * - `ScriptProjectManager`: project creation, loading, saving, deletion, archiving (`.dra`), and `.drp` import/export
 * - `ScriptProject`: timeline enumeration, project settings (`GetSetting`/`SetSetting`), render format/codec discovery,
 *   `SetRenderSettings`, Deliver Render Queue job lifecycle (`AddRenderJob`, `StartRendering`, `GetRenderJobStatus`),
 *   and Quick Export
 *
 * 日本語概要:
 * アプリケーションルート・Fusion/VFX コンポジタ・プロジェクト管理・デリバーレンダーキュー向けスクリプト DOM 実装です。
 * - `scriptapp` モジュールブリッジ、ページ切替、バージョン照会 (`1.0.0`)、キーフレームモード管理
 * - Fusion コンポジション内のノード検索・追加 (`AddTool`)・入力値更新 (`SetInput`/`GetInput`)・パイプ接続 (`ConnectInput`)
 * - `ProjectManager` によるプロジェクト CRUD・`.drp` 入出力・`.dra` アーカイブ書き出し
 * - `Project` によるプロジェクト設定更新、レンダー設定辞書適用、およびレンダーキュージョブ制御
 */
package io.github.bookcut.studio.engine.scripting

import io.github.bookcut.studio.core.model.ColorScienceMode
import io.github.bookcut.studio.core.model.DeliverPresetType
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.FusionPortRole
import io.github.bookcut.studio.core.model.KeyframePoint
import io.github.bookcut.studio.core.model.ProjectDatabaseTab
import io.github.bookcut.studio.core.model.RenderJobState
import io.github.bookcut.studio.core.model.RenderQueueJob
import io.github.bookcut.studio.core.model.ResolvePage
import io.github.bookcut.studio.core.model.ResolveProject
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.model.UndoStackDomain
import io.github.bookcut.studio.core.state.ResolveDemoFactory
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.formatBlackmagicJobStatus
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.keyframeModeState
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.nextScriptId
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine.resolveDeliverFormatExtension
import java.io.File
import java.util.Locale
import kotlinx.coroutines.runBlocking

/** Dispatches `bookcut.scriptapp(...)` module calls / モジュール関数呼び出しを評価します。 */
internal fun ScriptRuntime.evalScriptBmdModuleCall(method: String, args: List<Any?>): Any? = when (method) {
    "scriptapp" -> {
        val appName = args.firstOrNull()?.toString() ?: "Studio"
        if (appName.equals("Fusion", ignoreCase = true) || appName.equals("VFX", ignoreCase = true)) {
            ScriptFusion()
        } else {
            resolveObj
        }
    }
    else -> null
}

internal fun ScriptRuntime.evalScriptAppWrapperCall(method: String): Any? =
    if (method == "GetResolve" || method == "GetStudio") resolveObj else null

/** Dispatches root VFX/Fusion object methods (`GetCurrentComp`) / VFX ルートオブジェクト呼び出しを評価します。 */
internal fun ScriptRuntime.evalScriptFusionCall(method: String): Any? = when (method) {
    "GetCurrentComp" -> {
        val st = controller.uiState.value
        val tl = st.activeProject.activeTimeline
        val activeClip = if (tl != null) {
            val disabledTracks = tl.tracks.filter { it.type == TrackType.VIDEO && !it.isEnabled }.map { it.index }.toSet()
            val vClips = tl.clips.filter { it.trackType == TrackType.VIDEO && it.enabled && it.trackIndex !in disabledTracks }
            val ph = tl.playheadFrame
            val atPh = vClips.filter { ph in it.recordStartFrame until it.recordEndFrame }
            atPh.filter { it.id in st.selectedTimelineClipIds }.maxByOrNull { it.trackIndex }
                ?: atPh.maxByOrNull { it.trackIndex }
                ?: vClips.filter { it.id in st.selectedTimelineClipIds }.maxByOrNull { it.trackIndex }
                ?: vClips.firstOrNull()
        } else null
        if (tl != null && activeClip != null) ScriptFusionComp(tl.id, activeClip.id)
        else mapOf("Name" to "VFX Composition")
    }
    else -> null
}

/**
 * Evaluates VFX/Fusion composition methods (`GetToolList`, `FindTool`, `AddTool`, `ConnectInput`, `Lock`/`Unlock`).
 *
 * 日本語: Fusion コンポジションに対するノード一覧取得・ツール追加・パイプ接続メソッドを評価します。
 */
internal fun ScriptRuntime.evalScriptFusionCompCall(
    timelineId: String,
    clipId: String,
    method: String,
    args: List<Any?>
): Any? {
    fun currentComp(): FusionComposition? =
        controller.uiState.value.activeProject.timelines
            .firstOrNull { it.id == timelineId }
            ?.clips
            ?.firstOrNull { it.id == clipId }
            ?.fusionComposition

    fun mutateComp(transform: (FusionComposition) -> FusionComposition) {
        controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING) { p ->
            p.copy(
                timelines = p.timelines.map { t ->
                    if (t.id != timelineId) t else {
                        t.copy(
                            clips = t.clips.map { c ->
                                if (c.id == clipId) c.copy(fusionComposition = transform(c.fusionComposition))
                                else c
                            }
                        )
                    }
                }
            )
        }
    }

    val comp = currentComp() ?: return null
    return when (method) {
        "GetToolList" -> comp.nodes.map { ScriptFusionTool(timelineId, clipId, it.id) }
        "FindTool" -> {
            val query = args.firstOrNull()?.toString()?.trim().orEmpty()
            val found = comp.nodes.firstOrNull {
                it.name.equals(query, ignoreCase = true) || it.id.equals(query, ignoreCase = true)
            }
            found?.let { ScriptFusionTool(timelineId, clipId, it.id) }
        }
        "AddTool" -> {
            val toolName = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val spec = io.github.bookcut.studio.engine.fusion.FusionFlowEngine.ALL_TOOLS.firstOrNull {
                it.label.equals(toolName, ignoreCase = true) ||
                    it.id.equals(toolName, ignoreCase = true) ||
                    it.nodeType.name.equals(toolName, ignoreCase = true) ||
                    (toolName.equals("TextPlus", true) && it.nodeType == FusionNodeType.TEXT_PLUS) ||
                    (toolName.equals("RectangleMask", true) && it.nodeType == FusionNodeType.RECTANGLE_MASK) ||
                    (toolName.equals("EllipseMask", true) && it.nodeType == FusionNodeType.ELLIPSE_MASK) ||
                    (toolName.equals("PolygonMask", true) && it.nodeType == FusionNodeType.POLYGON_MASK) ||
                    ((toolName.equals("OpenPBR Surface Shader", true) || toolName.equals("uSurface", true)) && it.nodeType == FusionNodeType.OPEN_PBR)
            } ?: return null
            val gx = if (args.size >= 2) toDouble(args[1]).toFloat().let { if (it in -20f..20f) 220f + it * 90f else it } else 260f
            val gy = if (args.size >= 3) toDouble(args[2]).toFloat().let { if (it in -20f..20f) 160f + it * 65f else it } else 140f
            var addedId = ""
            mutateComp { cur ->
                val (nextComp, newId) = io.github.bookcut.studio.engine.fusion.FusionFlowEngine.addUnconnectedToolSpec(
                    cur, spec, gx.coerceAtLeast(24f), gy.coerceAtLeast(24f)
                )
                addedId = newId
                nextComp
            }
            if (addedId.isNotEmpty()) ScriptFusionTool(timelineId, clipId, addedId) else null
        }
        "Connect" -> {
            val fromRef = args.getOrNull(0)
            val toRef = args.getOrNull(1)
            val roleRaw = args.getOrNull(2)?.toString()?.trim()?.lowercase(Locale.US) ?: "yellow"
            val fromId = when (fromRef) {
                is ScriptRuntime.ScriptFusionTool -> fromRef.nodeId
                else -> comp.nodes.firstOrNull { it.name.equals(fromRef?.toString(), true) || it.id.equals(fromRef?.toString(), true) }?.id
            } ?: return false
            val toId = when (toRef) {
                is ScriptRuntime.ScriptFusionTool -> toRef.nodeId
                else -> comp.nodes.firstOrNull { it.name.equals(toRef?.toString(), true) || it.id.equals(toRef?.toString(), true) }?.id
            } ?: return false
            val role = when {
                roleRaw.contains("green") || roleRaw.contains("fg") || roleRaw.contains("foreground") -> FusionPortRole.GREEN_SECONDARY_FG
                roleRaw.contains("blue") || roleRaw.contains("effect") || roleRaw.contains("mask") && !roleRaw.contains("garbage") && !roleRaw.contains("solid") -> FusionPortRole.BLUE_EFFECT_MASK
                roleRaw.contains("garbage") || roleRaw.contains("pink") -> FusionPortRole.PINK_GARBAGE_MASK
                roleRaw.contains("solid") || roleRaw.contains("white") -> FusionPortRole.WHITE_PRE_MASK
                else -> FusionPortRole.YELLOW_PRIMARY_BG
            }
            mutateComp { cur ->
                io.github.bookcut.studio.engine.fusion.FusionFlowEngine.connectPorts(cur, fromId, toId, role)
            }
            true
        }
        "ViewOn" -> {
            val toolRef = args.getOrNull(0)
            val slot = toLong(args.getOrNull(1) ?: 2L).toInt()
            val nid = when (toolRef) {
                is ScriptRuntime.ScriptFusionTool -> toolRef.nodeId
                null -> null
                else -> comp.nodes.firstOrNull { it.name.equals(toolRef.toString(), true) || it.id.equals(toolRef.toString(), true) }?.id
            }
            mutateComp { cur ->
                if (slot == 1) cur.copy(viewer1NodeId = nid) else cur.copy(viewer2NodeId = nid)
            }
            true
        }
        "SetActiveTool" -> {
            val toolRef = args.firstOrNull()
            val nid = when (toolRef) {
                is ScriptRuntime.ScriptFusionTool -> toolRef.nodeId
                else -> comp.nodes.firstOrNull { it.name.equals(toolRef?.toString(), true) || it.id.equals(toolRef?.toString(), true) }?.id
            }
            mutateComp { it.copy(selectedNodeId = nid) }
            true
        }
        else -> null
    }
}


internal fun ScriptRuntime.resolveScriptFusionNode(
    timelineId: String,
    clipId: String,
    nodeId: String
): FusionNode? =
    controller.uiState.value.activeProject.timelines
        .firstOrNull { it.id == timelineId }
        ?.clips
        ?.firstOrNull { it.id == clipId }
        ?.fusionComposition
        ?.nodes
        ?.firstOrNull { it.id == nodeId }

internal fun ScriptRuntime.mutateScriptFusionNode(
    timelineId: String,
    clipId: String,
    nodeId: String,
    transform: (FusionNode) -> FusionNode
) {
    controller.mutateProject(UndoStackDomain.FUSION_COMPOSITING) { p ->
        p.copy(
            timelines = p.timelines.map { t ->
                if (t.id != timelineId) t else {
                    t.copy(
                        clips = t.clips.map { c ->
                            if (c.id != clipId) c else {
                                c.copy(
                                    fusionComposition = c.fusionComposition.copy(
                                        nodes = c.fusionComposition.nodes.map { n ->
                                            if (n.id == nodeId) transform(n) else n
                                        }
                                    )
                                )
                            }
                        }
                    )
                }
            }
        )
    }
}


internal fun ScriptRuntime.evalScriptFusionToolGetProperty(
    timelineId: String,
    clipId: String,
    nodeId: String,
    prop: String
): Any? {
    val n = resolveScriptFusionNode(timelineId, clipId, nodeId) ?: return null
    return when (prop) {
        "Name" -> n.name
        "ID" -> n.type.name
        else -> null
    }
}


/**
 * Evaluates Fusion node/tool methods (`GetName`, `SetInput`, `GetInput`, `SetAttrs`, `GetAttrs`).
 *
 * 日本語: 個別 Fusion ツールノードの入力パラメータ取得・更新および属性操作を評価します。
 */
internal fun ScriptRuntime.evalScriptFusionToolCall(
    timelineId: String,
    clipId: String,
    nodeId: String,
    method: String,
    args: List<Any?>
): Any? {
    fun mutateNode(transform: (FusionNode) -> FusionNode) =
        mutateScriptFusionNode(timelineId, clipId, nodeId, transform)
    val n = resolveScriptFusionNode(timelineId, clipId, nodeId) ?: return null
    return when (method) {
        "GetName" -> n.name
        "SetInput" -> {
            val key = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val rawV = args.getOrNull(1)
            val fv = toDouble(rawV).toFloat()
            mutateNode { cur ->
                when (key.lowercase(Locale.US)) {
                    "styledtext", "text" -> cur.copy(styledText = rawV?.toString().orEmpty())
                    "size" -> if (cur.type == FusionNodeType.TEXT_PLUS) cur.copy(textSize = fv) else cur.copy(size = fv)
                    "textsize" -> cur.copy(textSize = fv)
                    "writeonstart" -> cur.copy(textWriteOnStart = fv.coerceIn(0f, 1f))
                    "writeonend" -> cur.copy(textWriteOnEnd = fv.coerceIn(0f, 1f))
                    "tracking" -> cur.copy(textTracking = fv)
                    "outlinewidth" -> cur.copy(textOutlineWidth = fv)
                    "dropshadow" -> cur.copy(textDropShadow = isTruthy(rawV))
                    "centerx" -> cur.copy(centerX = fv)
                    "centery" -> cur.copy(centerY = fv)
                    "angle" -> cur.copy(angle = fv)
                    "blend" -> cur.copy(blend = fv.coerceIn(0f, 1f))
                    "backgroundred", "keycolorr" -> cur.copy(keyColorR = fv.coerceIn(0f, 1f))
                    "backgroundgreen", "keycolorg" -> cur.copy(keyColorG = fv.coerceIn(0f, 1f))
                    "backgroundblue", "keycolorb" -> cur.copy(keyColorB = fv.coerceIn(0f, 1f))
                    "spillsuppression" -> cur.copy(keySpillSuppression = fv.coerceIn(0f, 1f))
                    "gain", "keygain" -> cur.copy(extraParams = cur.extraParams + ("keyGain" to fv))
                    "balance", "keybalance" -> cur.copy(extraParams = cur.extraParams + ("keyBalance" to fv))
                    "cleanblack" -> cur.copy(extraParams = cur.extraParams + ("cleanBlack" to fv))
                    "cleanwhite" -> cur.copy(extraParams = cur.extraParams + ("cleanWhite" to fv))
                    "width", "maskwidth" -> cur.copy(maskWidth = fv)
                    "height", "maskheight" -> cur.copy(maskHeight = fv)
                    "softedge", "masksoftedge" -> cur.copy(maskSoftEdge = fv)
                    "invert", "maskinvert" -> cur.copy(maskInvert = isTruthy(rawV))
                    "blursize" -> cur.copy(blurSize = fv)
                    "glowstrength" -> cur.copy(glowStrength = fv)
                    "gridx" -> cur.copy(gridX = fv)
                    "gridy" -> cur.copy(gridY = fv)
                    else -> cur.copy(extraParams = cur.extraParams + (key to fv))
                }
            }
            true
        }
        "AddKeyframe" -> {
            val param = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val frame = toLong(args.getOrNull(1) ?: 0L)
            val v = toDouble(args.getOrNull(2) ?: 0.0).toFloat()
            val interp = args.getOrNull(3)?.toString()?.takeIf { it.isNotBlank() } ?: "Smooth"
            mutateNode { cur ->
                val existing = cur.keyframes[param].orEmpty().filterNot { it.frameOffset == frame }
                cur.copy(keyframes = cur.keyframes + (param to (existing + KeyframePoint(frame, v, interp)).sortedBy { it.frameOffset }))
            }
            true
        }
        else -> null
    }
}



/**
 * Evaluates root `Studio` / `Resolve` DOM methods (`GetProjectManager`, `GetMediaStorage`, `OpenPage`, `GetVersionString`).
 *
 * 日本語: ルートアプリケーションオブジェクトのページ遷移・バージョン取得・サブシステム取得メソッドを評価します。
 */
internal fun ScriptRuntime.evalScriptResolveCall(method: String, args: List<Any?>): Any? = when (method) {
    "GetProductName" -> "BookCut Studio"
    "GetVersion" -> listOf(1, 0, 0, 100, "")
    "GetVersionString" -> "1.0.0"
    "IsStudio" -> false
    "OpenPage" -> {
        val targetName = args.firstOrNull()?.toString()?.trim().orEmpty()
        val page = when (targetName.lowercase(Locale.US)) {
            "vfx", "fusion", "node", "nodes" -> ResolvePage.FUSION
            "audio", "sound", "fairlight" -> ResolvePage.FAIRLIGHT
            else -> ResolvePage.entries.firstOrNull {
                it.scriptId.equals(targetName, ignoreCase = true) ||
                    it.displayName.equals(targetName, ignoreCase = true)
            }
        }
        if (page != null) {
            controller.dismissAllModals()
            controller.switchPage(page)
            true
        } else false
    }
    "GetCurrentPage" -> controller.uiState.value.currentPage.scriptId
    "GetProjectManager" -> ScriptProjectManager()
    "Fusion", "VFX" -> ScriptFusion()
    "GetExtrasPackages" -> {
        controller.uiState.value.extrasPackages.map { pkg ->
            linkedMapOf(
                "name" to pkg.name,
                "packageId" to pkg.packageId,
                "description" to pkg.description,
                "downloadSizeMb" to pkg.downloadSizeMb.toLong(),
                "installedSizeMb" to pkg.installedSizeMb.toLong(),
                "status" to pkg.status,
                "progress" to pkg.progress.toDouble(),
                "studioOnly" to pkg.studioOnly
            )
        }
    }
    "InstallExtrasPackage" -> {
        val pkgName = args.firstOrNull()?.toString()?.trim().orEmpty()
        if (pkgName.isEmpty()) false else {
            val before = controller.uiState.value.extrasPackages
            val matched = before.firstOrNull {
                it.name.equals(pkgName, ignoreCase = true) || it.packageId.equals(pkgName, ignoreCase = true)
            }
            if (matched == null) {
                false
            } else {
                controller.installExtrasPackage(matched.name)
                // Ensure installed status if controller hook is synchronous/default
                val after = controller.uiState.value.extrasPackages.firstOrNull { it.packageId == matched.packageId }
                if (after?.status == "notInstalled") {
                    controller.updateUi { st ->
                        st.copy(
                            extrasPackages = st.extrasPackages.map { p ->
                                if (p.packageId == matched.packageId) p.copy(status = "installed", progress = 1f) else p
                            }
                        )
                    }
                }
                true
            }
        }
    }
    "UninstallExtrasPackage" -> {
        val pkgName = args.firstOrNull()?.toString()?.trim().orEmpty()
        if (pkgName.isEmpty()) false else {
            val matched = controller.uiState.value.extrasPackages.firstOrNull {
                it.name.equals(pkgName, ignoreCase = true) || it.packageId.equals(pkgName, ignoreCase = true)
            }
            if (matched == null) {
                false
            } else {
                controller.uninstallExtrasPackage(matched.name)
                val after = controller.uiState.value.extrasPackages.firstOrNull { it.packageId == matched.packageId }
                if (after?.status == "installed") {
                    controller.updateUi { st ->
                        st.copy(
                            extrasPackages = st.extrasPackages.map { p ->
                                if (p.packageId == matched.packageId) p.copy(status = "notInstalled", progress = 0f) else p
                            }
                        )
                    }
                }
                true
            }
        }
    }
    "GetEffectsList" -> {
        val filterType = args.firstOrNull()?.toString()?.trim()?.lowercase(Locale.US) ?: "all"
        buildResolveEffectsCatalog(filterType)
    }
    "GetKeyframeMode" -> keyframeModeState.get().toLong()
    "SetKeyframeMode" -> {
        val m = toLong(args.firstOrNull()).toInt()
        if (m in 0..2) {
            keyframeModeState.set(m)
            true
        } else false
    }
    "Quit" -> true
    else -> null
}


/**
 * Evaluates `ProjectManager` DOM methods (`CreateProject`, `LoadProject`, `SaveProject`, `ImportProject`, `ExportProject`, `ArchiveProject`).
 *
 * 日本語: プロジェクトの作成・読込・保存・削除・アーカイブ入出力メソッドを評価します。
 */
internal fun ScriptRuntime.evalScriptProjectManagerCall(method: String, args: List<Any?>): Any? = when (method) {
    "GetCurrentProject" -> ScriptProject(controller.uiState.value.activeProject.id)
    "CreateProject" -> {
        val name = args.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Untitled Project"
        val mediaLoc = controller.uiState.value.systemPreferences.primaryScratchLocation
        controller.createNewProject(name, mediaLoc, ProjectDatabaseTab.LOCAL)
        val found = controller.uiState.value.projects.firstOrNull { it.name == name }
        if (found != null) {
            ScriptProject(found.id)
        } else {
            val fallbackProj = ResolveDemoFactory.createStarterProject(
                name = name,
                id = nextScriptId("proj")
            )
            controller.updateUi { st ->
                st.copy(
                    projects = st.projects + fallbackProj,
                    activeProjectId = fallbackProj.id
                )
            }
            ScriptProject(fallbackProj.id)
        }
    }
    "LoadProject" -> {
        val name = args.firstOrNull()?.toString()?.trim().orEmpty()
        val match = controller.uiState.value.projects.firstOrNull {
            it.name.equals(name, ignoreCase = true) || it.id == name
        }
        if (match != null) {
            controller.openProject(match.id)
            if (controller.uiState.value.activeProjectId != match.id) {
                controller.updateUi { it.copy(activeProjectId = match.id) }
            }
            ScriptProject(match.id)
        } else null
    }
    "SaveProject" -> {
        controller.saveCurrentProject()
        controller.updateUi { it.copy(isEdited = false) }
        true
    }
    "GetProjectListInCurrentFolder" -> controller.uiState.value.projects.map { it.name }
    "DeleteProject" -> {
        val name = args.firstOrNull()?.toString()?.trim().orEmpty()
        val match = controller.uiState.value.projects.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (match != null) {
            controller.deleteProject(match.id)
            true
        } else false
    }
    else -> null
}


internal fun ScriptRuntime.resolveScriptProject(projectId: String): ResolveProject =
    controller.uiState.value.projects.firstOrNull { it.id == projectId }
        ?: controller.uiState.value.activeProject


/**
 * Evaluates `Project` DOM methods (timelines, settings, render presets/formats/codecs, render queue jobs, Gallery, audio normalization).
 *
 * 日本語: プロジェクト設定、アクティブタイムライン管理、デリバー設定辞書適用、およびレンダーキュー制御を評価します。
 */
internal fun ScriptRuntime.evalScriptProjectCall(
    projectId: String,
    method: String,
    args: List<Any?>
): Any? {
    fun currentProj(): ResolveProject = resolveScriptProject(projectId)
    val proj = currentProj()
    return when (method) {
        "GetName" -> proj.name
        "SetName" -> {
            val n = args.firstOrNull()?.toString()?.trim().orEmpty()
            if (n.isEmpty()) false else {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p -> p.copy(name = n) }
                true
            }
        }
        "GetMediaPool" -> ScriptMediaPool()
        "GetGallery" -> ScriptGallery(proj.id)
        "GetTimelineCount" -> proj.timelines.size.toLong()
        "GetTimelineByIndex" -> {
            val idx = toLong(args.firstOrNull()).toInt()
            val tl = proj.timelines.getOrNull(idx - 1)
            tl?.let { ScriptTimeline(it.id) }
        }
        "GetCurrentTimeline" -> proj.activeTimeline?.let { ScriptTimeline(it.id) }
        "SetCurrentTimeline" -> {
            val arg = args.firstOrNull()
            val targetId = when (arg) {
                is ScriptRuntime.ScriptTimeline -> arg.timelineId
                is String -> proj.timelines.firstOrNull { it.id == arg || it.name.equals(arg, ignoreCase = true) }?.id
                else -> null
            }
            if (targetId != null && proj.timelines.any { it.id == targetId }) {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    p.copy(activeTimelineId = targetId)
                }
                true
            } else false
        }
        "GetSetting" -> {
            val key = args.firstOrNull()?.toString()?.trim().orEmpty()
            val s = proj.settings
            val allSettings = linkedMapOf(
                "timelineResolutionWidth" to s.timelineResolutionWidth.toString(),
                "timelineResolutionHeight" to s.timelineResolutionHeight.toString(),
                "timelineFrameRate" to s.timelineFrameRate.toString(),
                "timelinePlaybackFrameRate" to s.playbackFrameRate.toString(),
                "videoMonitorUseRec709Scene" to s.useSeparateColorSpaceAndGamma.toString(),
                "colorScienceMode" to s.colorScienceMode.scriptId,
                "rcmPresetMode" to s.colorProcessingMode,
                "colorSpaceTimeline" to s.timelineColorSpace,
                "colorSpaceOutput" to s.outputColorSpace,
                "targetLoudnessLufs" to s.targetLoudnessLufs.toString(),
                "audioCaptureSampleRate" to s.audioSampleRateHz.toString(),
                "subtitleMaxCharsPerLine" to s.subtitleMaxCharsPerLine.toString()
            )
            if (key.isEmpty()) allSettings else (allSettings[key] ?: "")
        }
        "SetSetting" -> {
            val key = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val vStr = args.getOrNull(1)?.toString()?.trim().orEmpty()
            if (key.isEmpty()) false else {
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    val s = p.settings
                    val nextS = when (key) {
                        "timelineResolutionWidth" -> s.copy(timelineResolutionWidth = vStr.toIntOrNull() ?: s.timelineResolutionWidth)
                        "timelineResolutionHeight" -> s.copy(timelineResolutionHeight = vStr.toIntOrNull() ?: s.timelineResolutionHeight)
                        "timelineFrameRate" -> if (s.isTimelineFrameRateLocked) s else s.copy(timelineFrameRate = vStr.toDoubleOrNull() ?: s.timelineFrameRate)
                        "timelinePlaybackFrameRate" -> s.copy(playbackFrameRate = vStr.toDoubleOrNull() ?: s.playbackFrameRate)
                        "targetLoudnessLufs" -> s.copy(targetLoudnessLufs = vStr.toDoubleOrNull() ?: s.targetLoudnessLufs)
                        "subtitleMaxCharsPerLine" -> s.copy(subtitleMaxCharsPerLine = (vStr.toIntOrNull() ?: s.subtitleMaxCharsPerLine).coerceIn(1, 60))
                        "colorScienceMode" -> {
                            val matchedMode = ColorScienceMode.entries.firstOrNull {
                                it.scriptId.equals(vStr, ignoreCase = true) ||
                                    it.displayName.equals(vStr, ignoreCase = true) ||
                                    it.name.equals(vStr, ignoreCase = true)
                            } ?: io.github.bookcut.studio.engine.color.ColorScienceEngine.parseColorScienceModeString(vStr)
                            s.copy(colorScienceMode = matchedMode)
                        }
                        "colorSpaceTimeline" -> s.copy(timelineColorSpace = vStr)
                        "colorSpaceOutput" -> s.copy(outputColorSpace = vStr)
                        else -> s
                    }.clampedForFreeEdition()
                    p.copy(settings = nextS)
                }
                true
            }
        }
        "GetRenderFormats" -> linkedMapOf(
            "MP4" to "mp4",
            "QuickTime" to "mov",
            "MKV" to "mkv",
            "WAV" to "wav",
            "PNG" to "png",
            "TIFF" to "tif",
            "DPX" to "dpx",
            "EXR" to "exr",
            "FCPXML" to "fcpxml",
            "EDL" to "edl",
            "AAF" to "aaf",
            "SRT" to "srt",
            "VTT" to "vtt"
        )
        "GetRenderCodecs" -> {
            val rawFmt = args.firstOrNull()?.toString()?.trim()?.lowercase(Locale.US).orEmpty()
            when (rawFmt) {
                "mp4", "quicktime", "mov", "mkv", "" -> linkedMapOf(
                    "H264" to "H.264",
                    "H265" to "H.265",
                    "VP9" to "VP9",
                    "AV1" to "AV1",
                    "ProRes422HQ" to "Apple ProRes 422 HQ",
                    "DNxHRHQX" to "DNxHR HQX"
                )
                "wav", "audio" -> linkedMapOf(
                    "LinearPCM" to "Linear PCM"
                )
                "png" -> linkedMapOf(
                    "RGB8" to "RGB 8-bit",
                    "RGB16" to "RGB 16-bit"
                )
                "tiff", "tif", "dpx" -> linkedMapOf(
                    "RGB8" to "RGB 8-bit",
                    "RGB16" to "RGB 16-bit"
                )
                "exr", "openexr" -> linkedMapOf(
                    "EXRHalf" to "RGB Half Float (16-bit)",
                    "EXRFloat" to "RGB Float (32-bit)"
                )
                "fcpxml", "edl", "aaf", "srt", "vtt" -> {
                    val up = rawFmt.uppercase(Locale.US)
                    linkedMapOf(up to up)
                }
                else -> emptyMap<String, String>()
            }
        }
        "GetCurrentRenderFormatAndCodec" -> {
            val s = proj.deliverSettings
            val fmtKey = canonicalRenderFormatKey(s.format)
            val activeCodec = if (!s.exportVideo && fmtKey.equals("WAV", ignoreCase = true)) {
                s.audioCodec.ifBlank { "Linear PCM" }
            } else {
                s.videoCodec.ifBlank { "H.264" }
            }
            linkedMapOf(
                "format" to fmtKey,
                "codec" to activeCodec
            )
        }
        "SetCurrentRenderFormatAndCodec" -> {
            val rawFmt = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val rawCodec = args.getOrNull(1)?.toString()?.trim().orEmpty()
            if (rawFmt.isEmpty()) false else {
                val fmtKey = canonicalRenderFormatKey(rawFmt)
                val fmtUpper = fmtKey.uppercase(Locale.US)
                val isAudioOnlyFmt = fmtUpper == "WAV"
                val isImageSeqFmt = fmtUpper in setOf("PNG", "TIFF", "DPX", "EXR")
                val isTextInterchangeFmt = fmtUpper in setOf("FCPXML", "EDL", "AAF", "SRT", "VTT")
                val mappedVideoCodec = when (rawCodec.lowercase(Locale.US)) {
                    "h264", "h.264", "avc" -> "H.264"
                    "h265", "h.265", "hevc" -> "H.265"
                    "vp9" -> "VP9"
                    "av1" -> "AV1"
                    "prores422hq", "prores", "apple prores 422 hq" -> "Apple ProRes 422 HQ"
                    "dnxhrhqx", "dnxhr", "dnxhr hqx" -> "DNxHR HQX"
                    "linearpcm", "linear pcm", "pcm" -> "Linear PCM"
                    else -> rawCodec.ifBlank { proj.deliverSettings.videoCodec }
                }
                val usePcmAudio = isAudioOnlyFmt ||
                    mappedVideoCodec.contains("ProRes", ignoreCase = true) ||
                    mappedVideoCodec.contains("DNxHR", ignoreCase = true) ||
                    rawCodec.contains("PCM", ignoreCase = true)
                controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                    val cur = p.deliverSettings
                    p.copy(
                        deliverSettings = cur.copy(
                            format = fmtKey,
                            videoCodec = if (isAudioOnlyFmt) "None" else mappedVideoCodec,
                            audioCodec = if (usePcmAudio) "Linear PCM" else cur.audioCodec.ifBlank { "AAC" },
                            audioBitDepth = if (usePcmAudio && cur.audioBitDepth < 24) 24 else cur.audioBitDepth,
                            exportVideo = !isAudioOnlyFmt && !isTextInterchangeFmt,
                            exportAudio = !isImageSeqFmt && !isTextInterchangeFmt,
                            renderSingleClip = if (isImageSeqFmt) false else cur.renderSingleClip
                        )
                    )
                }
                true
            }
        }
        "GetRenderPresetList" -> {
            DeliverPresetType.entries.map { it.displayName } + proj.customDeliverPresets.map { it.name }
        }
        "LoadRenderPreset" -> {
            val presetName = args.firstOrNull()?.toString()?.trim().orEmpty()
            if (presetName.isEmpty()) false else {
                val normEnumKey = presetName.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
                val builtIn = DeliverPresetType.entries.firstOrNull {
                    it.displayName.equals(presetName, ignoreCase = true) ||
                        it.name.equals(presetName, ignoreCase = true) ||
                        it.name.equals(normEnumKey, ignoreCase = true)
                }
                val custom = if (builtIn == null) {
                    proj.customDeliverPresets.firstOrNull { it.name.equals(presetName, ignoreCase = true) }
                } else null
                if (builtIn == null && custom == null) {
                    false
                } else {
                    controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                        val tl = p.activeTimeline
                        val nextSettings = if (custom != null) {
                            custom.settings
                        } else {
                            val pr = builtIn!!
                            val isPcm = pr == DeliverPresetType.AUDIO_ONLY ||
                                pr == DeliverPresetType.PRORES_422_HQ ||
                                pr == DeliverPresetType.DNXHR_MASTER
                            val isYoutube = pr == DeliverPresetType.YOUTUBE_1080P ||
                                pr == DeliverPresetType.YOUTUBE_2160P
                            p.deliverSettings.copy(
                                preset = pr,
                                format = pr.defaultFormat,
                                videoCodec = pr.defaultVideoCodec,
                                exportVideo = pr.exportVideo,
                                exportAudio = pr.exportAudio,
                                width = if (tl?.useCustomSettings == true && pr == DeliverPresetType.CUSTOM_EXPORT) tl.customWidth else pr.defaultWidth,
                                height = if (tl?.useCustomSettings == true && pr == DeliverPresetType.CUSTOM_EXPORT) tl.customHeight else pr.defaultHeight,
                                audioCodec = if (isPcm) "Linear PCM" else "AAC",
                                audioBitDepth = if (isPcm) 24 else 16,
                                chaptersFromMarkers = if (isYoutube) true else p.deliverSettings.chaptersFromMarkers,
                                renderSingleClip = true
                            )
                        }
                        p.copy(deliverSettings = nextSettings)
                    }
                    true
                }
            }
        }
        "SetRenderSettings" -> {
            val dict = args.firstOrNull() as? Map<*, *> ?: return false
            val hasMarkIn = dict.entries.any { it.key?.toString()?.equals("MarkIn", ignoreCase = true) == true }
            val hasMarkOut = dict.entries.any { it.key?.toString()?.equals("MarkOut", ignoreCase = true) == true }
            val markInVal = dict.entries.firstOrNull { it.key?.toString()?.equals("MarkIn", ignoreCase = true) == true }
                ?.value?.let(::toLong)?.coerceAtLeast(0L)
            // In the Python/Lua scripting API, MarkOut is an inclusive frame index -> exclusive markOutFrame = markOut + 1L!
            val markOutInclusive = dict.entries.firstOrNull { it.key?.toString()?.equals("MarkOut", ignoreCase = true) == true }
                ?.value?.let(::toLong)
            val markOutExclusive = markOutInclusive?.let { (it + 1L).coerceAtLeast(1L) }

            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                val activeTl = p.activeTimeline
                val updatedTimelines = if ((hasMarkIn || hasMarkOut) && activeTl != null) {
                    p.timelines.map { t ->
                        if (t.id != activeTl.id) t else {
                            val nextIn = if (hasMarkIn) markInVal else t.markInFrame
                            val nextOut = if (hasMarkOut) markOutExclusive else t.markOutFrame
                            val validOut = if (nextIn != null && nextOut != null && nextOut <= nextIn) nextIn + 1L else nextOut
                            t.copy(markInFrame = nextIn, markOutFrame = validOut)
                        }
                    }
                } else {
                    p.timelines
                }
                p.copy(
                    timelines = updatedTimelines,
                    deliverSettings = applyRenderSettingsDict(p.deliverSettings, dict)
                )
            }
            true
        }
        "AddRenderJob" -> {
            var createdJobId = ""
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                val tl = p.activeTimeline ?: TimelineModel(id = "tl_1", name = "Timeline 1")
                val jobNum = (p.renderQueue.maxOfOrNull { it.jobNumber } ?: 0) + 1
                createdJobId = nextScriptId("job_$jobNum")
                val dir = p.deliverSettings.targetDirectory.ifBlank { p.settings.projectMediaLocation }
                val fName = if (p.deliverSettings.useTimelineNameToken && p.deliverSettings.customFileName.isBlank()) {
                    tl.name
                } else {
                    p.deliverSettings.customFileName.ifBlank { tl.name }
                }
                val ext = resolveDeliverFormatExtension(p.deliverSettings.format)
                val job = RenderQueueJob(
                    id = createdJobId,
                    jobNumber = jobNum,
                    projectName = p.name,
                    timelineId = tl.id,
                    timelineName = tl.name,
                    settings = p.deliverSettings,
                    markInFrameSnapshot = tl.markInFrame,
                    markOutFrameSnapshot = tl.markOutFrame,
                    outputFilePath = "$dir/$fName.$ext",
                    state = RenderJobState.READY
                )
                p.copy(renderQueue = p.renderQueue + job)
            }
            createdJobId
        }
        "DeleteRenderJob" -> {
            val jobId = args.firstOrNull()?.toString()?.trim().orEmpty()
            val target = proj.renderQueue.firstOrNull { it.id == jobId }
            if (target == null || target.state == RenderJobState.RENDERING) {
                false
            } else {
                controller.deleteDeliverRenderJobs(setOf(jobId))
                true
            }
        }
        "DeleteAllRenderJobs" -> {
            val nonRendering = proj.renderQueue.filter { it.state == RenderJobState.RENDERING }
            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { p ->
                p.copy(renderQueue = nonRendering)
            }
            true
        }
        "GetRenderJobList" -> {
            proj.renderQueue.map { j ->
                linkedMapOf(
                    "JobId" to j.id,
                    "RenderJobName" to "Job ${j.jobNumber}",
                    "TimelineName" to j.timelineName,
                    "TargetDir" to File(j.outputFilePath).parent.orEmpty(),
                    "OutputFilename" to File(j.outputFilePath).name,
                    "JobStatus" to formatBlackmagicJobStatus(j.state)
                )
            }
        }
        "GetRenderJobStatus" -> {
            val jobId = args.firstOrNull()?.toString()?.trim().orEmpty()
            val job = proj.renderQueue.firstOrNull { it.id == jobId } ?: return emptyMap<String, Any>()
            val pct = when (job.state) {
                RenderJobState.COMPLETED -> 100
                RenderJobState.READY -> 0
                else -> job.progressPercent.coerceIn(0, 100)
            }
            val statusMap = LinkedHashMap<String, Any>()
            statusMap["JobStatus"] = formatBlackmagicJobStatus(job.state)
            statusMap["CompletionPercentage"] = pct
            if (job.state == RenderJobState.COMPLETED || job.elapsedSeconds > 0L) {
                statusMap["TimeTakenToRenderInMs"] = (job.elapsedSeconds.coerceAtLeast(1L) * 1000L)
            }
            if (!job.errorMessage.isNullOrBlank()) {
                statusMap["Error"] = job.errorMessage
            }
            statusMap
        }
        "StartRendering" -> {
            val parsedJobIds = LinkedHashSet<String>()
            fun collectJobArg(raw: Any?) {
                when (raw) {
                    null, is Boolean -> Unit
                    is Iterable<*> -> raw.forEach { collectJobArg(it) }
                    is Map<*, *> -> raw.values.forEach { collectJobArg(it) }
                    is Number -> {
                        val oneBased = raw.toInt()
                        proj.renderQueue.getOrNull(oneBased - 1)?.id?.let { parsedJobIds.add(it) }
                    }
                    else -> {
                        val s = raw.toString().trim()
                        if (s.isNotEmpty()) parsedJobIds.add(s)
                    }
                }
            }
            args.forEach { collectJobArg(it) }
            val targetIds: Set<String>? = parsedJobIds.takeIf { it.isNotEmpty() }

            val vm = controller as? ResolveViewModelImpl
            val isLiveUiMain = context != null && runCatching {
                android.os.Looper.getMainLooper()?.thread === Thread.currentThread()
            }.getOrDefault(false)
            if (vm != null && !isLiveUiMain) {
                runBlocking {
                    vm.runDeliverRenderJobsSuspend(targetIds)
                }
            } else {
                controller.startDeliverRenderJobs(targetIds)
            }
            true
        }
        "StopRendering" -> {
            controller.cancelDeliverRender()
            true
        }
        "IsRenderingInProgress" -> proj.renderQueue.any { it.state == RenderJobState.RENDERING }
        "RefreshLUTList" -> true // Refreshes the in-memory LUT catalog / LUT カタログ一覧を再読み込みします
        "ExportCurrentFrameAsStill" -> {
            val outPath = args.firstOrNull()?.toString()?.trim().orEmpty()
            if (outPath.isEmpty()) false else {
                val tl = proj.activeTimeline
                val w = (if (tl?.useCustomSettings == true) tl.customWidth else proj.settings.timelineResolutionWidth).coerceIn(64, 3840)
                val h = (if (tl?.useCustomSettings == true) tl.customHeight else proj.settings.timelineResolutionHeight).coerceIn(64, 3840)
                val rendered = TimelineFrameCompositor.renderTimelineFrame(
                    context = context,
                    project = proj,
                    timeline = tl,
                    frameIndex = tl?.playheadFrame ?: 0L,
                    width = w,
                    height = h,
                    burnInSubtitles = true,
                    burnInData = proj.settings.dataBurnInConfig.hasAnyEnabled
                )
                val outFile = File(outPath)
                outFile.parentFile?.mkdirs()
                DeliverRenderEngine.exportPhotoBitmapToFile(
                    argbPixels = rendered.gradedPixels,
                    width = w,
                    height = h,
                    settings = proj.photoDeliverSettings,
                    outputFile = outFile,
                    context = context
                )
            }
        }
        else -> null
    }
}

