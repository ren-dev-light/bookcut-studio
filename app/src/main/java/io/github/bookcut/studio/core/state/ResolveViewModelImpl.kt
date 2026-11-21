/*
 * BookCut Studio — Primary Workspace ViewModel, State Core & 3-Domain Undo Orchestrator
 * (core/state/ResolveViewModelImpl.kt)
 *
 * [English]
 * Primary Android [ViewModel] and [ResolveController] implementation coordinating reactive UI
 * state ([ResolveWorkspaceState]), persistent storage directories, Model Context Protocol (MCP)
 * server lifecycle, project invariant normalization, Smart Render Cache invalidation, and
 * 3-domain Undo/Redo history across all 8 BookCut Studio pages.
 *
 * State-Flow & Concurrency Invariants:
 * 1. Atomic Project Transitions: Discrete edits (`mutateProject`) and coalesced slider/wheel
 *    gestures (`beginContinuousProjectGesture` -> `mutateProjectLive` -> `endContinuousProjectGesture`)
 *    synchronize on `undoManager`, enforce locked timeline frame rates once a timeline exists,
 *    reconcile manual Primary Wheel edits against ASC-CDL metadata, and compute surgical clip-level
 *    Smart Render Cache invalidations before publishing to `_uiState`.
 * 2. Modular Feature Delegation: Heavy subsystem implementations live in 8 cohesive sibling
 *    extension files (`ResolveViewModelTransport.kt` .. `ResolveViewModelAiScriptingAndTemplates.kt`)
 *    while 1-line `override` and `public` member forwarders remain inside [ResolveViewModelImpl]
 *    for 100% source and binary compatibility.
 *
 * [日本語]
 * BookCut Studio 全8ページのリアクティブ状態 ([ResolveWorkspaceState])、永続ストレージ管理、
 * 内蔵 MCP サーバー同期、プロジェクト不変条件の正規化、スマートレンダーキャッシュ無効化判定、および
 * 3ドメイン分離型 Undo/Redo 履歴を統括する中核 [ViewModel] / [ResolveController] 実装です。
 *
 * 状態遷移・並行処理の不変条件:
 * 1. 原子的プロジェクト更新: 単発変更 (`mutateProject`) と連続ジェスチャ更新 (`mutateProjectLive`) は
 *    `undoManager` ロック下で直列化され、タイムライン作成後のフレームレート不変ロック、プライマリホイール手動操作時の
 *    ASC-CDL リセット整合、および影響クリップのみのレンダーキャッシュ無効化を計算してから `_uiState` に反映します。
 * 2. 機能別モジュール分割: 各サブシステムの実処理は同一パッケージ内の8つの拡張ファイルへ分離し、
 *    [ResolveViewModelImpl] 本体には 1 行の `override` / `public` フォワーダを保持することで完全な互換性を維持します。
 */
package io.github.bookcut.studio.core.state

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.audio.RealtimeAudioPlaybackEngine
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.ColorGradingEngine
import io.github.bookcut.studio.engine.color.CubeLut3D
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.mcp.ResolveMcpServer
import io.github.bookcut.studio.engine.media.MediaProbeResult
import io.github.bookcut.studio.engine.nle.TimelineEditEngine
import io.github.bookcut.studio.engine.render.TimelineFrameCompositor
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Production [ViewModel] & [ResolveController] orchestrating all 8 BookCut Studio pages:
 * - 3-domain isolated Undo/Redo stacks (`Media/Cut/Edit/Fairlight/Deliver` vs `Fusion VFX` vs `Color/Photo`)
 * - Immutable Timeline Frame Rate Lock enforcement once a timeline exists
 * - Ultra HD (3840x2160 / 2160x3840 @ <=60fps) mastering enforcement
 * - Real-time J/K/L dynamic shuttle playback ticker + 48 kHz AudioTrack playback + ITU-R BS.1770-4 Loudness
 * - `.drp` project persistence, `.cube` 3D LUT ingestion, ADR voiceover recording, Photo Quick Export, and Deliver Render Queue
 *
 * BookCut Studio 全8ページを統括する本番用 [ViewModel] / [ResolveController] 実装クラスです。
 * 3ドメイン分離型 Undo/Redo、タイムライン作成後の FPS 不変ロック、UHD 解像度制限、48 kHz マスタークロック再生、
 * `.drp` / `.dra` 永続化、ADR 録音、カラーグレーディング、Deliver 書き出しを一元管理します。
 */
class ResolveViewModelImpl(
    initialStorageRootDir: File = File(System.getProperty("java.io.tmpdir", "."), "bookcut_studio_store"),
    internal val externalScope: CoroutineScope? = null
) : ViewModel(), ResolveController {

    constructor(storageRootDir: File) : this(
        initialStorageRootDir = storageRootDir,
        externalScope = null
    )

    companion object {
        @Volatile
        var activeController: ResolveViewModelImpl? = null

        internal val presetsJson = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
            allowSpecialFloatingPointValues = true
        }
    }

    internal var appContext: Context? = ResolveApplication.instance
    internal var storageRootDir: File = initialStorageRootDir
    val projectsDir: File get() = File(storageRootDir, "projects").apply { mkdirs() }
    val exportsDir: File get() = File(storageRootDir, "exports").apply { mkdirs() }
    val presetsDir: File get() = File(storageRootDir, "presets").apply { mkdirs() }
    val templatesDir: File get() = File(storageRootDir, "templates").apply { mkdirs() }

    internal val appScope: CoroutineScope
        get() = externalScope ?: viewModelScope

    internal val undoManager = ThreeDomainUndoManager(maxDepth = 64)
    internal val audioEngine = RealtimeAudioPlaybackEngine()
    internal var mcpServer: ResolveMcpServer? = null
    internal var lastAppliedScriptingMode: String = ""
    internal var lastAppliedMcpPort: Int = -1

    internal val _uiState = MutableStateFlow(createInitialWorkspaceState())
    override val uiState: StateFlow<ResolveWorkspaceState> = _uiState.asStateFlow()

    internal val _customLuts = ConcurrentHashMap<String, CubeLut3D>(BuiltInLuts.catalog)
    override val customLuts: Map<String, CubeLut3D>
        get() = _customLuts

    // Host Activity SAF & permission hooks (bound by MainActivity on Google Book OS / Android)
    var onSystemImportMediaRequested: (() -> Unit)? = null
    var onSystemImportDrpRequested: (() -> Unit)? = null
    var onImportInterchangeRequested: ((formatHint: String) -> Unit)? = null
    var onLinkProxyMediaRequested: ((mediaId: String) -> Unit)? = null
    var onReplaceMediaClipRequested: ((mediaId: String) -> Unit)? = null
    var onSystemExportDrpRequested: ((project: ResolveProject, serializedDrp: String) -> Unit)? = null
    var onSystemExportDraRequested: ((project: ResolveProject, draFile: File) -> Unit)? = null
    var onSystemExportTextRequested: ((suggestedFileName: String, textPayload: String) -> Unit)? = null
    var onBrowseExportDirectoryRequested: ((forPhotoExport: Boolean) -> Unit)? = null
    var onAddMediaStorageFolderRequested: (() -> Unit)? = null
    var onImportCubeLutRequested: (() -> Unit)? = null
    var onImportTemplateBundleRequested: (() -> Unit)? = null
    var onExportTemplateBundleRequested: ((suggestedFileName: String, exportedFile: File) -> Unit)? = null
    var onOpenOrShareExportedFile: ((pathOrUri: String) -> Unit)? = null
    var onRequestRecordAudioPermission: ((cueId: String?) -> Unit)? = null

    init {
        activeController = this
        syncMcpServerWithPreferences()
    }

    internal data class PlaybackTransportConfig(
        val isSourceViewerFocused: Boolean,
        val isCutSourceTape: Boolean = false,
        val targetId: String,
        val shuttleSpeed: Float,
        val loopPlayback: Boolean,
        val minFrame: Long,
        val maxFrame: Long,
        val loopStartFrame: Long,
        val loopEndFrame: Long,
        val fps: Double
    )

    internal var playbackJob: Job? = null
    internal var scrubJob: Job? = null
    internal var renderQueueJob: Job? = null
    internal var adrRecordJob: Job? = null

    @Volatile
    internal var activePlaybackConfig: PlaybackTransportConfig? = null

    @Volatile
    internal var activeClockSessionId: Long = 0L

    @Volatile
    internal var adrStopSignal: Boolean = false

    /**
     * Constructs the initial workspace state with a configured starter project and any persisted
     * preferences, Inspector presets, Power Bins, and starter/user template packages.
     *
     * スタータープロジェクトおよび保存済み環境設定・プリセット・Power Bin・テンプレート群を読み込み、初期状態を構築します。
     */
    private fun createInitialWorkspaceState(): ResolveWorkspaceState {
        val starter = ResolveDemoFactory.createStarterProject()
        val defaultExportDir = File(storageRootDir, "exports").absolutePath
        val configuredStarter = starter.copy(
            settings = starter.settings.copy(
                projectMediaLocation = storageRootDir.absolutePath,
                isTimelineFrameRateLocked = starter.timelines.isNotEmpty()
            ),
            deliverSettings = starter.deliverSettings.copy(targetDirectory = defaultExportDir),
            photoDeliverSettings = starter.photoDeliverSettings.copy(targetDirectory = defaultExportDir)
        )
        val (loadedSysPrefs, loadedUserPrefs) = loadPersistedPreferences(storageRootDir)
        val (loadedKeymapPreset, loadedKeymapOverrides) = loadPersistedKeymap(storageRootDir)
        return ResolveWorkspaceState(
            projects = listOf(configuredStarter),
            activeProjectId = configuredStarter.id,
            currentPage = ResolvePage.CUT,
            customLutNames = BuiltInLuts.catalog.keys.sorted(),
            systemPreferences = loadedSysPrefs,
            userPreferences = loadedUserPrefs,
            activeKeymapPreset = loadedKeymapPreset,
            customKeymapOverrides = loadedKeymapOverrides,
            inspectorPresets = loadPersistedInspectorPresets(storageRootDir),
            powerGradeStills = loadPersistedGalleryGrades(storageRootDir),
            powerBinItems = loadPersistedPowerBinItems(storageRootDir),
            installedTemplatePackages = loadMergedTemplatePackages(storageRootDir)
        )
    }

    private fun loadMergedTemplatePackages(rootDir: File): List<InstalledTemplatePackage> {
        val starters = runCatching { OgrafAndLottieEngine.builtInStarterPackages() }.getOrElse { emptyList() }
        val file = File(File(rootDir, "presets"), "template_packages.json")
        if (!file.isFile || file.length() <= 2L) return starters
        val persisted = runCatching {
            presetsJson.decodeFromString(
                ListSerializer(InstalledTemplatePackage.serializer()),
                file.readText(Charsets.UTF_8)
            )
        }.getOrElse { emptyList() }
        if (persisted.isEmpty()) return starters
        val persistedById = persisted.associateBy { it.packageId }
        val merged = ArrayList<InstalledTemplatePackage>(starters.size + persisted.size)
        val seenIds = HashSet<String>()
        for (starter in starters) {
            val overridePkg = persistedById[starter.packageId]
            merged.add(overridePkg ?: starter)
            seenIds.add(starter.packageId)
        }
        for (pkg in persisted) {
            if (seenIds.add(pkg.packageId)) {
                merged.add(pkg)
            }
        }
        return merged
    }

    internal fun persistTemplatePackages(packages: List<InstalledTemplatePackage>) {
        runCatching {
            val outFile = File(presetsDir, "template_packages.json")
            outFile.writeText(
                presetsJson.encodeToString(ListSerializer(InstalledTemplatePackage.serializer()), packages),
                Charsets.UTF_8
            )
        }
    }

    private fun loadPersistedInspectorPresets(rootDir: File): List<InspectorPreset> {
        val file = File(File(rootDir, "presets"), "inspector_presets.json")
        if (!file.isFile || file.length() <= 2L) return emptyList()
        return runCatching {
            presetsJson.decodeFromString(
                ListSerializer(InspectorPreset.serializer()),
                file.readText(Charsets.UTF_8)
            )
        }.getOrElse { emptyList() }
    }

    internal fun persistInspectorPresets(presets: List<InspectorPreset>) {
        runCatching {
            val outFile = File(presetsDir, "inspector_presets.json")
            outFile.writeText(
                presetsJson.encodeToString(ListSerializer(InspectorPreset.serializer()), presets),
                Charsets.UTF_8
            )
        }
    }

    private fun loadPersistedPowerBinItems(rootDir: File): List<MediaPoolItem> {
        val file = File(File(rootDir, "presets"), "power_bins.json")
        if (!file.isFile || file.length() <= 2L) return emptyList()
        return runCatching {
            presetsJson.decodeFromString(
                ListSerializer(MediaPoolItem.serializer()),
                file.readText(Charsets.UTF_8)
            )
        }.getOrElse { emptyList() }
    }

    internal fun persistPowerBinItems(items: List<MediaPoolItem>) {
        runCatching {
            val outFile = File(presetsDir, "power_bins.json")
            outFile.writeText(
                presetsJson.encodeToString(ListSerializer(MediaPoolItem.serializer()), items),
                Charsets.UTF_8
            )
        }
    }

    private fun loadPersistedGalleryGrades(rootDir: File): List<GalleryStill> {
        val file = File(File(rootDir, "presets"), "gallery_grades.json")
        if (!file.isFile || file.length() <= 2L) return emptyList()
        return runCatching {
            presetsJson.decodeFromString(
                ListSerializer(GalleryStill.serializer()),
                file.readText(Charsets.UTF_8)
            )
        }.getOrElse { emptyList() }
    }

    internal fun persistGalleryGrades(stills: List<GalleryStill>) {
        runCatching {
            val outFile = File(presetsDir, "gallery_grades.json")
            outFile.writeText(
                presetsJson.encodeToString(ListSerializer(GalleryStill.serializer()), stills),
                Charsets.UTF_8
            )
        }
    }

    private fun loadPersistedKeymap(rootDir: File): Pair<String, Map<String, String>> {
        val file = File(File(rootDir, "presets"), "keymap.json")
        if (!file.isFile || file.length() <= 2L) {
            return "Studio Default" to emptyMap()
        }
        return runCatching {
            val rootObj = presetsJson.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val preset = rootObj["activeKeymapPreset"]?.jsonPrimitive?.content?.ifBlank { "Studio Default" }
                ?: "Studio Default"
            val overrides = rootObj["customKeymapOverrides"]?.let {
                presetsJson.decodeFromJsonElement(MapSerializer(String.serializer(), String.serializer()), it)
            } ?: emptyMap()
            preset to overrides
        }.getOrElse { "Studio Default" to emptyMap() }
    }

    internal fun persistKeymap(preset: String, overrides: Map<String, String>) {
        runCatching {
            val payload = buildJsonObject {
                put("activeKeymapPreset", JsonPrimitive(preset))
                put(
                    "customKeymapOverrides",
                    presetsJson.encodeToJsonElement(MapSerializer(String.serializer(), String.serializer()), overrides)
                )
            }
            val outFile = File(presetsDir, "keymap.json")
            outFile.writeText(
                presetsJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), payload),
                Charsets.UTF_8
            )
        }
    }

    private fun loadPersistedPreferences(rootDir: File): Pair<SystemPreferencesState, UserPreferencesState> {
        val file = File(File(rootDir, "presets"), "preferences.json")
        if (!file.isFile || file.length() <= 2L) {
            return SystemPreferencesState() to UserPreferencesState()
        }
        return runCatching {
            val rootObj = presetsJson.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val sys = rootObj["system"]?.let {
                presetsJson.decodeFromJsonElement(SystemPreferencesState.serializer(), it)
            } ?: SystemPreferencesState()
            val usr = rootObj["user"]?.let {
                presetsJson.decodeFromJsonElement(UserPreferencesState.serializer(), it)
            } ?: UserPreferencesState()
            sys to usr
        }.getOrElse { SystemPreferencesState() to UserPreferencesState() }
    }

    internal fun persistPreferences(sys: SystemPreferencesState, usr: UserPreferencesState) {
        runCatching {
            val payload = buildJsonObject {
                put("system", presetsJson.encodeToJsonElement(SystemPreferencesState.serializer(), sys))
                put("user", presetsJson.encodeToJsonElement(UserPreferencesState.serializer(), usr))
            }
            val outFile = File(presetsDir, "preferences.json")
            outFile.writeText(presetsJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), payload), Charsets.UTF_8)
        }
    }

    /**
     * Starts, rebinds, or stops the embedded HTTP JSON-RPC MCP server whenever `externalScriptingMode`
     * (`None` / `Local` / `Network`) or `mcpServerPort` changes in System Preferences.
     *
     * システム環境設定の外部スクリプトモード (`None` / `Local` / `Network`) やポート番号に応じて、
     * 内蔵 MCP サーバーの起動・再バインド・停止を同期します。
     */
    internal fun syncMcpServerWithPreferences() {
        runCatching {
            val sys = _uiState.value.systemPreferences
            val mode = sys.externalScriptingMode.trim()
            val preferredPort = sys.mcpServerPort.coerceIn(1024, 65535)
            val shouldRun = mode.equals("Local", ignoreCase = true) || mode.equals("Network", ignoreCase = true)
            if (!shouldRun) {
                runCatching { mcpServer?.stop() }
                lastAppliedScriptingMode = "None"
                lastAppliedMcpPort = preferredPort
                _uiState.update {
                    it.copy(
                        mcpRuntimeUi = McpRuntimeUi(
                            running = false,
                            endpoint = "http://127.0.0.1:$preferredPort/mcp"
                        )
                    )
                }
                return
            }

            val server = mcpServer ?: ResolveMcpServer(this, appContext).also { mcpServer = it }
            if (!server.isRunning || !lastAppliedScriptingMode.equals(mode, ignoreCase = true) || lastAppliedMcpPort != preferredPort) {
                runCatching { server.stop() }
                runCatching { server.start(mode = mode, preferredPort = preferredPort) }
                lastAppliedScriptingMode = mode
                lastAppliedMcpPort = preferredPort
            }
            val running = runCatching { server.isRunning }.getOrDefault(false)
            val endpoint = runCatching { server.endpointUrl }.getOrDefault("http://127.0.0.1:$preferredPort/mcp")
            _uiState.update {
                it.copy(
                    mcpRuntimeUi = McpRuntimeUi(
                        running = running,
                        endpoint = endpoint
                    )
                )
            }
        }
    }

    /**
     * Binds Android application [Context] so media decoders, audio preloaders, and Scoped Storage exporters operate seamlessly.
     */
    fun bindApplicationContext(context: Context) {
        appContext = context.applicationContext ?: context
        RealAudioDecoder.preloadMediaPoolAudioAsync(appContext, _uiState.value.activeProject.mediaPool)
    }

    /**
     * Binds Android `filesDir` / external media storage from `MainActivity` and loads any saved `.drp` projects.
     */
    fun bindStorageDirectory(rootDir: File) {
        storageRootDir = rootDir.apply { mkdirs() }
        val loaded = loadPersistedProjects()
        val (loadedSysPrefs, loadedUserPrefs) = loadPersistedPreferences(storageRootDir)
        val (loadedKeymapPreset, loadedKeymapOverrides) = loadPersistedKeymap(storageRootDir)
        val loadedInspectorPresets = loadPersistedInspectorPresets(storageRootDir)
        val loadedGalleryGrades = loadPersistedGalleryGrades(storageRootDir)
        val loadedPowerBins = loadPersistedPowerBinItems(storageRootDir)
        val loadedPackages = loadMergedTemplatePackages(storageRootDir)
        val presetsFolder = File(storageRootDir, "presets")
        val prefsExist = File(presetsFolder, "preferences.json").isFile
        val keymapExist = File(presetsFolder, "keymap.json").isFile
        val galleryGradesExist = File(presetsFolder, "gallery_grades.json").isFile
        if (loaded.isNotEmpty()) {
            _uiState.update { current ->
                val mergedById = LinkedHashMap<String, ResolveProject>()
                loaded.forEach { p -> mergedById[p.id] = normalizeProjectInvariants(p) }
                if (mergedById.isEmpty()) {
                    current.projects.forEach { p -> mergedById[p.id] = normalizeProjectInvariants(p) }
                }
                val safeProjects = mergedById.values.toList().ifEmpty {
                    listOf(ResolveDemoFactory.createStarterProject())
                }
                val activeId = if (safeProjects.any { it.id == current.activeProjectId }) {
                    current.activeProjectId
                } else {
                    safeProjects.first().id
                }
                current.copy(
                    projects = safeProjects,
                    activeProjectId = activeId,
                    systemPreferences = if (prefsExist) loadedSysPrefs else current.systemPreferences,
                    userPreferences = if (prefsExist) loadedUserPrefs else current.userPreferences,
                    activeKeymapPreset = if (keymapExist) loadedKeymapPreset else current.activeKeymapPreset,
                    customKeymapOverrides = if (keymapExist) loadedKeymapOverrides else current.customKeymapOverrides,
                    inspectorPresets = if (loadedInspectorPresets.isNotEmpty()) loadedInspectorPresets else current.inspectorPresets,
                    powerGradeStills = if (galleryGradesExist) loadedGalleryGrades else current.powerGradeStills,
                    powerBinItems = if (loadedPowerBins.isNotEmpty()) loadedPowerBins else current.powerBinItems,
                    installedTemplatePackages = loadedPackages
                )
            }
        } else {
            // Ensure starter project paths point to bound Android storage
            val exportPath = exportsDir.absolutePath
            _uiState.update { current ->
                current.copy(
                    projects = current.projects.map { proj ->
                        proj.copy(
                            settings = proj.settings.copy(projectMediaLocation = storageRootDir.absolutePath),
                            deliverSettings = if (proj.deliverSettings.targetDirectory.isBlank()) {
                                proj.deliverSettings.copy(targetDirectory = exportPath)
                            } else proj.deliverSettings,
                            photoDeliverSettings = if (proj.photoDeliverSettings.targetDirectory.isBlank()) {
                                proj.photoDeliverSettings.copy(targetDirectory = exportPath)
                            } else proj.photoDeliverSettings
                        )
                    },
                    systemPreferences = if (prefsExist) loadedSysPrefs else current.systemPreferences,
                    userPreferences = if (prefsExist) loadedUserPrefs else current.userPreferences,
                    activeKeymapPreset = if (keymapExist) loadedKeymapPreset else current.activeKeymapPreset,
                    customKeymapOverrides = if (keymapExist) loadedKeymapOverrides else current.customKeymapOverrides,
                    inspectorPresets = if (loadedInspectorPresets.isNotEmpty()) loadedInspectorPresets else current.inspectorPresets,
                    powerGradeStills = if (galleryGradesExist) loadedGalleryGrades else current.powerGradeStills,
                    powerBinItems = if (loadedPowerBins.isNotEmpty()) loadedPowerBins else current.powerBinItems,
                    installedTemplatePackages = loadedPackages
                )
            }
        }
        syncMcpServerWithPreferences()
        RealAudioDecoder.preloadMediaPoolAudioAsync(appContext, _uiState.value.activeProject.mediaPool)
    }

    internal fun loadPersistedProjects(): List<ResolveProject> {
        val dir = projectsDir
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("drp", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?: return emptyList()
        return files.mapNotNull { file ->
            if (file.length() > 64L * 1024L * 1024L) return@mapNotNull null
            runCatching {
                DeliverRenderEngine.deserializeProjectDrp(file.readText(Charsets.UTF_8))
            }.getOrNull()
        }
    }

    /**
     * Enforces core project invariants on every project mutation:
     * 1. Timeline FPS locks permanently as soon as `timelines.isNotEmpty()`.
     * 2. Timeline mastering resolution clamps up to Ultra HD (3840x2160 or 2160x3840 vertical) and 60fps.
     * 3. Photo Primary Adjustments stay 1:1 synchronized with PhotoGradeVersion's Node 1.
     */
    private fun didPrimaryWheelsChange(b: ColorNode, a: ColorNode): Boolean =
        b.liftY != a.liftY || b.liftR != a.liftR || b.liftG != a.liftG || b.liftB != a.liftB ||
            b.gammaY != a.gammaY || b.gammaR != a.gammaR || b.gammaG != a.gammaG || b.gammaB != a.gammaB ||
            b.gainY != a.gainY || b.gainR != a.gainR || b.gainG != a.gainG || b.gainB != a.gainB ||
            b.offsetR != a.offsetR || b.offsetG != a.offsetG || b.offsetB != a.offsetB ||
            b.saturation != a.saturation || b.lumMix != a.lumMix || b.contrast != a.contrast

    private fun reconcileGraphManualWheelsVsCdl(
        beforeGraph: ColorNodeGraph?,
        afterGraph: ColorNodeGraph
    ): ColorNodeGraph {
        if (beforeGraph == null || beforeGraph === afterGraph) return afterGraph
        if (afterGraph.nodes.none { it.ascCdl != null }) return afterGraph
        val beforeById = beforeGraph.nodes.associateBy { it.id }
        var changed = false
        val nextNodes = afterGraph.nodes.map { a ->
            val b = beforeById[a.id]
            if (b != null && b.ascCdl != null && a.ascCdl == b.ascCdl && didPrimaryWheelsChange(b, a)) {
                changed = true
                a.copy(ascCdl = null)
            } else {
                a
            }
        }
        return if (changed) afterGraph.copy(nodes = nextNodes) else afterGraph
    }

    private fun reconcileManualPrimaryWheelVsCdl(
        before: ResolveProject,
        after: ResolveProject
    ): ResolveProject {
        if (before === after) return after
        val beforeTlMap = if (before.timelines === after.timelines) emptyMap() else before.timelines.associateBy { it.id }
        val nextTimelines = if (before.timelines === after.timelines) {
            after.timelines
        } else {
            after.timelines.map { tl ->
                val bTl = beforeTlMap[tl.id]
                if (bTl == null || bTl === tl) {
                    tl
                } else {
                    val nextTlGraph = reconcileGraphManualWheelsVsCdl(bTl.timelineNodeGraph, tl.timelineNodeGraph)
                    val nextClips = if (bTl.clips === tl.clips) {
                        tl.clips
                    } else {
                        val bClipMap = bTl.clips.associateBy { it.id }
                        tl.clips.map { c ->
                            val bClip = bClipMap[c.id]
                            if (bClip == null || bClip === c) {
                                c
                            } else {
                                val nextG = reconcileGraphManualWheelsVsCdl(bClip.colorNodeGraph, c.colorNodeGraph)
                                val nextExtra = if (bClip.extraGradeVersions === c.extraGradeVersions) {
                                    c.extraGradeVersions
                                } else {
                                    c.extraGradeVersions.mapValues { (ver, g) ->
                                        reconcileGraphManualWheelsVsCdl(bClip.extraGradeVersions[ver], g)
                                    }
                                }
                                val nextKfs = if (bClip.colorKeyframes === c.colorKeyframes) {
                                    c.colorKeyframes
                                } else {
                                    c.colorKeyframes.map { kf ->
                                        val bKf = bClip.colorKeyframes.firstOrNull { it.localFrameOffset == kf.localFrameOffset }
                                            ?: bClip
                                                .let { ColorKeyframeSnapshot(0L, true, it.colorNodeGraph, it.inputSizing) }
                                        val rg = reconcileGraphManualWheelsVsCdl(bKf.graph, kf.graph)
                                        if (rg === kf.graph) kf else kf.copy(graph = rg)
                                    }
                                }
                                if (nextG === c.colorNodeGraph && nextExtra == c.extraGradeVersions && nextKfs == c.colorKeyframes) {
                                    c
                                } else {
                                    c.copy(colorNodeGraph = nextG, extraGradeVersions = nextExtra, colorKeyframes = nextKfs)
                                }
                            }
                        }
                    }
                    if (nextTlGraph === tl.timelineNodeGraph && nextClips == tl.clips) tl
                    else tl.copy(timelineNodeGraph = nextTlGraph, clips = nextClips)
                }
            }
        }

        val nextMediaPool = if (before.mediaPool === after.mediaPool) {
            after.mediaPool
        } else {
            val bPoolMap = before.mediaPool.associateBy { it.id }
            after.mediaPool.map { m ->
                val bItem = bPoolMap[m.id]
                val rg = m.remoteColorNodeGraph
                if (bItem == null || bItem === m || rg == null) {
                    m
                } else {
                    val nextRg = reconcileGraphManualWheelsVsCdl(bItem.remoteColorNodeGraph, rg)
                    if (nextRg === rg) m else m.copy(remoteColorNodeGraph = nextRg)
                }
            }
        }

        val nextGroups = if (before.colorGroups === after.colorGroups) {
            after.colorGroups
        } else {
            val bGrpMap = before.colorGroups.associateBy { it.id }
            after.colorGroups.map { grp ->
                val bGrp = bGrpMap[grp.id]
                if (bGrp == null || bGrp === grp) {
                    grp
                } else {
                    val pre = reconcileGraphManualWheelsVsCdl(bGrp.preClipGraph, grp.preClipGraph)
                    val post = reconcileGraphManualWheelsVsCdl(bGrp.postClipGraph, grp.postClipGraph)
                    if (pre === grp.preClipGraph && post === grp.postClipGraph) grp
                    else grp.copy(preClipGraph = pre, postClipGraph = post)
                }
            }
        }

        val nextShared = if (before.sharedNodes === after.sharedNodes) {
            after.sharedNodes
        } else {
            after.sharedNodes.mapValues { (sid, aNode) ->
                val bNode = before.sharedNodes[sid]
                if (bNode != null && bNode.ascCdl != null && aNode.ascCdl == bNode.ascCdl && didPrimaryWheelsChange(bNode, aNode)) {
                    aNode.copy(ascCdl = null)
                } else {
                    aNode
                }
            }
        }

        return after.copy(
            timelines = nextTimelines,
            mediaPool = nextMediaPool,
            colorGroups = nextGroups,
            sharedNodes = nextShared
        )
    }

    /**
     * Enforces core project invariants on every load, Undo/Redo, and project mutation:
     * permanent FPS lock once any timeline exists, Ultra HD resolution bounds, procedural slate cleanup,
     * Photo adjustments <-> Node 1 sync, and OGraf auto-stop schedule alignment.
     *
     * プロジェクト読み込み・変更・Undo/Redo 時に不変条件（タイムライン存在時の FPS ロック、UHD 解像度制限、
     * Photo 現像値と Node 1 の同期、OGraf 自動停止スケジュール整合）を正規化します。
     */
    internal fun normalizeProjectInvariants(project: ResolveProject): ResolveProject {
        val fpsLocked = project.settings.isTimelineFrameRateLocked || project.timelines.isNotEmpty()
        val safePbFps = project.settings.playbackFrameRate
            .takeIf { it.isFinite() && it > 0.0 }
            ?.coerceIn(16.0, 60.0)
            ?: 24.0
        val clampedSettings = project.settings
            .clampedForFreeEdition()
            .copy(
                isTimelineFrameRateLocked = fpsLocked,
                playbackFrameRate = safePbFps
            )

        val syncedMediaPool = project.mediaPool.map { rawItem ->
            val shouldClearPattern = rawItem.filePathOrUri.isNotBlank() ||
                rawItem.type == MediaItemType.TIMELINE ||
                rawItem.type == MediaItemType.PHOTO_ALBUM ||
                rawItem.type == MediaItemType.COMPOUND_CLIP ||
                rawItem.type == MediaItemType.MULTICAM_CLIP ||
                rawItem.proceduralPatternId == "color_bars"
            val item = if (shouldClearPattern && rawItem.proceduralPatternId.isNotEmpty()) {
                rawItem.copy(proceduralPatternId = "")
            } else {
                rawItem
            }
            if (!item.isStillOrPhotoContainer || item.photoVersions.isEmpty()) {
                item
            } else {
                val syncedVersions = item.photoVersions.map { ver ->
                    val nodes = ver.nodeGraph.nodes
                    if (nodes.isEmpty()) {
                        ver
                    } else {
                        val node1 = nodes.first()
                        val updatedNode1 = ColorGradingEngine.syncPhotoAdjustmentsToNode1(ver.adjustments, node1)
                        if (updatedNode1 == node1) ver else {
                            ver.copy(nodeGraph = ver.nodeGraph.copy(nodes = listOf(updatedNode1) + nodes.drop(1)))
                        }
                    }
                }
                item.copy(photoVersions = syncedVersions)
            }
        }

        val clampedTimelines = project.timelines.map { rawTl ->
            val tl = rawTl.clampedForFreeEdition()
            val effFps = (if (tl.useCustomSettings) tl.customFps else clampedSettings.timelineFrameRate)
                .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            if (tl.clips.any { c -> c.ografScheduledActions.any { it.isAutoStop } }) {
                tl.copy(clips = tl.clips.map { c -> TimelineEditEngine.syncOgrafAutoStopSchedule(c, effFps) })
            } else {
                tl
            }
        }

        return project.copy(
            settings = clampedSettings,
            mediaPool = syncedMediaPool,
            timelines = clampedTimelines
        )
    }

    internal fun resolveRenderCacheDir(project: ResolveProject): File {
        val customPath = project.settings.cacheFilesLocationPath.trim()
            .removePrefix("file://")
            .takeIf { it.isNotBlank() && !it.startsWith("content://", ignoreCase = true) }
        if (customPath != null) {
            val candidate = File(customPath, "RenderCache")
            if (runCatching { candidate.mkdirs(); candidate.exists() && candidate.canWrite() }.getOrDefault(false)) {
                return candidate
            }
        }
        return File(storageRootDir, "RenderCache").apply { mkdirs() }
    }

    internal fun doesClipNeedRenderCache(
        project: ResolveProject,
        timeline: TimelineModel,
        clip: TimelineClip
    ): Boolean {
        if (clip.trackType != TrackType.VIDEO || !clip.enabled) return false
        val mode = project.settings.renderCacheMode.trim()
        val colorOut = clip.renderCacheColorOutput.trim()
        val fusionOut = clip.renderCacheFusionOutput.trim()
        if (mode.equals("User", ignoreCase = true)) {
            return colorOut.equals("On", ignoreCase = true) || fusionOut.equals("On", ignoreCase = true)
        }
        if (!mode.equals("Smart", ignoreCase = true)) return false
        if (colorOut.equals("Off", ignoreCase = true) && fusionOut.equals("Off", ignoreCase = true)) {
            return false
        }
        if (colorOut.equals("On", ignoreCase = true) || fusionOut.equals("On", ignoreCase = true)) {
            return true
        }
        val remoteModified = clip.useRemoteGrades &&
            clip.mediaPoolItemId != null &&
            project.mediaPool.firstOrNull { it.id == clip.mediaPoolItemId }
                ?.remoteColorNodeGraph
                ?.let { TimelineFrameCompositor.isColorGraphModified(it) } == true
        val colorModified = !colorOut.equals("Off", ignoreCase = true) && (
            TimelineFrameCompositor.isColorGraphModified(clip.colorNodeGraph) ||
                remoteModified ||
                TimelineFrameCompositor.isColorGraphModified(timeline.timelineNodeGraph)
            )
        val fusionModified = !fusionOut.equals("Off", ignoreCase = true) &&
            !TimelineFrameCompositor.isFusionPassthrough(clip.fusionComposition)
        val fxOrRetimeModified = clip.effects.any { it.enabled } ||
            abs(clip.properties.speedPercent - 100f) > 0.05f ||
            clip.properties.reverseSpeed ||
            clip.speedPoints.isNotEmpty() ||
            clip.properties.stabilizationEnabled ||
            !clip.properties.superScaleMode.equals("None", ignoreCase = true)
        return colorModified || fusionModified || fxOrRetimeModified
    }

    /**
     * Computes the exact set of timeline clip IDs whose Smart/User Render Cache frames must be
     * invalidated due to color science, media source, Fusion, OpenFX, speed, or node-graph changes.
     *
     * カラーサイエンス・ソースメディア・Fusion・エフェクト・速度・ノードグラフ等の変更差分を検査し、
     * レンダーキャッシュを無効化すべきタイムラインクリップ ID 集合を算出します。
     */
    private fun computeInvalidatedRenderCacheClipIds(
        before: ResolveProject,
        after: ResolveProject
    ): Set<String> {
        val invalidated = HashSet<String>()
        val globalChanged = before.settings.colorScienceMode != after.settings.colorScienceMode ||
            before.settings.timelineColorSpace != after.settings.timelineColorSpace ||
            before.settings.outputColorSpace != after.settings.outputColorSpace ||
            before.settings.renderCacheFormat != after.settings.renderCacheFormat ||
            after.settings.renderCacheMode.equals("None", ignoreCase = true)
        if (globalChanged) {
            before.timelines.forEach { tl -> tl.clips.forEach { invalidated.add(it.id) } }
            after.timelines.forEach { tl -> tl.clips.forEach { invalidated.add(it.id) } }
            return invalidated
        }

        val beforeMediaById = before.mediaPool.associateBy { it.id }
        val changedMediaIds = after.mediaPool.mapNotNullTo(HashSet()) { item ->
            val prev = beforeMediaById[item.id]
            if (prev == null ||
                prev.filePathOrUri != item.filePathOrUri ||
                prev.remoteColorNodeGraph != item.remoteColorNodeGraph ||
                prev.inputLutName != item.inputLutName ||
                prev.inputColorSpace != item.inputColorSpace ||
                prev.inputGamma != item.inputGamma ||
                prev.fps != item.fps ||
                prev.orientationDegrees != item.orientationDegrees ||
                prev.flipHorizontal != item.flipHorizontal ||
                prev.flipVertical != item.flipVertical ||
                prev.pixelAspectRatio != item.pixelAspectRatio ||
                prev.dataLevels != item.dataLevels ||
                prev.alphaMode != item.alphaMode
            ) item.id else null
        }

        val beforeTlById = before.timelines.associateBy { it.id }
        val afterClipIds = HashSet<String>()
        for (tl in after.timelines) {
            val prevTl = beforeTlById[tl.id]
            val tlGradeChanged = prevTl == null ||
                prevTl.timelineNodeGraph != tl.timelineNodeGraph ||
                prevTl.outputSizing != tl.outputSizing
            val prevClipsById = prevTl?.clips?.associateBy { it.id }.orEmpty()
            for (c in tl.clips) {
                afterClipIds.add(c.id)
                if (tlGradeChanged) {
                    invalidated.add(c.id)
                    continue
                }
                val b = prevClipsById[c.id]
                if (b == null ||
                    (c.mediaPoolItemId != null && c.mediaPoolItemId in changedMediaIds) ||
                    b.mediaPoolItemId != c.mediaPoolItemId ||
                    b.colorNodeGraph != c.colorNodeGraph ||
                    b.fusionComposition != c.fusionComposition ||
                    b.effects != c.effects ||
                    b.properties != c.properties ||
                    b.speedPoints != c.speedPoints ||
                    b.inputSizing != c.inputSizing ||
                    b.activeGradeVersionName != c.activeGradeVersionName ||
                    b.colorKeyframes != c.colorKeyframes ||
                    (c.renderCacheColorOutput.equals("Off", ignoreCase = true) &&
                        c.renderCacheFusionOutput.equals("Off", ignoreCase = true)) ||
                    !doesClipNeedRenderCache(after, tl, c)
                ) {
                    invalidated.add(c.id)
                }
            }
        }
        for (tl in before.timelines) {
            for (c in tl.clips) {
                if (c.id !in afterClipIds) {
                    invalidated.add(c.id)
                }
            }
        }
        return invalidated
    }

    /**
     * Records a rendered composite frame index into `renderedCacheFramesByClipId` (and touches a
     * `.rcache` marker file under `RenderCache/`) when `project.settings.renderCacheMode` is
     * `"Smart"` or `"User"` so timeline clips transition from Red (unrendered) -> Blue (cached).
     */
    fun recordRenderedTimelineCacheFrame(
        project: ResolveProject,
        timeline: TimelineModel?,
        frameIndex: Long
    ) {
        val tl = timeline ?: return
        val mode = project.settings.renderCacheMode.trim()
        if (!mode.equals("Smart", ignoreCase = true) && !mode.equals("User", ignoreCase = true)) return

        val enabledVideoTracks = tl.tracks
            .filter { it.type == TrackType.VIDEO && it.isEnabled }
            .map { it.index }
            .toSet()

        val qualifyingClips = tl.clips.filter { clip ->
            clip.trackType == TrackType.VIDEO &&
                clip.enabled &&
                (enabledVideoTracks.isEmpty() || clip.trackIndex in enabledVideoTracks) &&
                frameIndex in clip.recordStartFrame until clip.recordEndFrame &&
                doesClipNeedRenderCache(project, tl, clip)
        }
        if (qualifyingClips.isEmpty()) return

        var addedClipIds: MutableList<String>? = null
        _uiState.update { current ->
            var updatedMap: MutableMap<String, Set<Long>>? = null
            for (clip in qualifyingClips) {
                val existing = (updatedMap ?: current.renderedCacheFramesByClipId)[clip.id]
                if (existing == null || frameIndex !in existing) {
                    if (updatedMap == null) {
                        updatedMap = LinkedHashMap(current.renderedCacheFramesByClipId)
                    }
                    val nextSet = if (existing.isNullOrEmpty()) {
                        setOf(frameIndex)
                    } else {
                        existing + frameIndex
                    }
                    updatedMap[clip.id] = nextSet
                    if (addedClipIds == null) addedClipIds = ArrayList(qualifyingClips.size)
                    addedClipIds!!.add(clip.id)
                }
            }
            if (updatedMap == null) current else current.copy(renderedCacheFramesByClipId = updatedMap)
        }

        val touched = addedClipIds
        if (!touched.isNullOrEmpty()) {
            appScope.launch(Dispatchers.IO) {
                runCatching {
                    val cacheDir = resolveRenderCacheDir(project)
                    for (clipId in touched) {
                        val markerFile = File(cacheDir, "${clipId}.rcache")
                        if (!markerFile.exists()) {
                            markerFile.writeText("BookCutRenderCache v1.0 clip=$clipId fmt=${project.settings.renderCacheFormat}\n", Charsets.UTF_8)
                        }
                    }
                }
            }
        }
    }

    /**
     * Updates transient workspace UI state, auto-persisting Preferences / Power Bins on change
     * and reconciling the master-clock playback ticker.
     *
     * 一時的な UI 状態を更新し、環境設定や Power Bin の変更時には自動保存を行った上で再生ティッカーを同期します。
     */
    override fun updateUi(transform: (ResolveWorkspaceState) -> ResolveWorkspaceState) {
        val prev = _uiState.value
        _uiState.update(transform)
        val next = _uiState.value
        if (prev.systemPreferences != next.systemPreferences || prev.userPreferences != next.userPreferences) {
            persistPreferences(next.systemPreferences, next.userPreferences)
            if (prev.systemPreferences != next.systemPreferences) {
                syncMcpServerWithPreferences()
            }
        }
        if (prev.powerBinItems != next.powerBinItems) {
            persistPowerBinItems(next.powerBinItems)
        }
        if (prev.powerGradeStills != next.powerGradeStills) {
            persistGalleryGrades(next.powerGradeStills)
        }
        if (prev.activeKeymapPreset != next.activeKeymapPreset || prev.customKeymapOverrides != next.customKeymapOverrides) {
            persistKeymap(next.activeKeymapPreset, next.customKeymapOverrides)
        }
        syncPlaybackTicker()
    }

    private fun resolveActiveUndoScopeId(
        state: ResolveWorkspaceState,
        domain: UndoStackDomain
    ): String? = when (domain) {
        UndoStackDomain.TIMELINE_EDITORIAL -> null
        UndoStackDomain.FUSION_COMPOSITING -> {
            resolveActiveColorClip(state)?.id?.let { "clip:$it" } ?: "global"
        }
        UndoStackDomain.COLOR_AND_PHOTO -> {
            if (state.currentPage == ResolvePage.PHOTO) {
                val proj = state.activeProject
                val photoId = state.selectedMediaPoolItemIds.firstOrNull { id ->
                    proj.mediaPool.firstOrNull { it.id == id }?.let {
                        it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
                    } == true
                } ?: proj.activePhotoAlbum?.selectedPhotoMediaId
                    ?: proj.mediaPool.firstOrNull {
                        it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
                    }?.id
                photoId?.let { "photo:$it" } ?: "global"
            } else if (state.colorNodeStackLevel == ColorNodeStackLevel.CLIP) {
                resolveActiveColorClip(state)?.id?.let { "clip:$it" } ?: "global"
            } else {
                "global"
            }
        }
    }

    private fun inferMutationScopeId(
        state: ResolveWorkspaceState,
        domain: UndoStackDomain,
        before: ResolveProject,
        after: ResolveProject
    ): String? = when (domain) {
        UndoStackDomain.TIMELINE_EDITORIAL -> null
        UndoStackDomain.FUSION_COMPOSITING -> {
            val beforeClips = before.timelines.flatMap { it.clips }.associateBy { it.id }
            val changedFusionClips = after.timelines.flatMap { it.clips }.filter { c ->
                val b = beforeClips[c.id]
                b != null && b.fusionComposition != c.fusionComposition
            }
            if (changedFusionClips.size == 1) {
                "clip:${changedFusionClips.first().id}"
            } else {
                resolveActiveUndoScopeId(state, domain)
            }
        }
        UndoStackDomain.COLOR_AND_PHOTO -> {
            if (state.currentPage == ResolvePage.PHOTO) {
                val beforePhotos = before.mediaPool.associateBy { it.id }
                val changedPhotos = after.mediaPool.filter { item ->
                    val b = beforePhotos[item.id]
                    b != null && (b.photoVersions != item.photoVersions ||
                        b.photoRatingStars != item.photoRatingStars ||
                        b.photoCullState != item.photoCullState ||
                        b.activePhotoVersionIndex != item.activePhotoVersionIndex)
                }
                if (changedPhotos.size == 1) {
                    "photo:${changedPhotos.first().id}"
                } else {
                    resolveActiveUndoScopeId(state, domain)
                }
            } else if (state.colorNodeStackLevel == ColorNodeStackLevel.CLIP) {
                val beforeClips = before.timelines.flatMap { it.clips }.associateBy { it.id }
                val changedColorClips = after.timelines.flatMap { it.clips }.filter { c ->
                    val b = beforeClips[c.id]
                    b != null && (b.colorNodeGraph != c.colorNodeGraph ||
                        b.inputSizing != c.inputSizing ||
                        b.extraGradeVersions != c.extraGradeVersions ||
                        b.activeGradeVersionName != c.activeGradeVersionName ||
                        b.colorKeyframes != c.colorKeyframes)
                }
                if (changedColorClips.size == 1) {
                    "clip:${changedColorClips.first().id}"
                } else {
                    resolveActiveUndoScopeId(state, domain)
                }
            } else {
                "global"
            }
        }
    }

    internal var activeGestureBeforeProject: ResolveProject? = null
    internal var activeGestureDomain: UndoStackDomain? = null

    private fun flushActiveContinuousGestureLocked(fallbackBanner: String? = null): ResolveProject? {
        val before = activeGestureBeforeProject ?: return null
        val domain = activeGestureDomain ?: _uiState.value.currentPage.undoDomain
        activeGestureBeforeProject = null
        activeGestureDomain = null
        val snapshotState = _uiState.value
        val after = snapshotState.activeProject
        if (after == before || after.id != before.id) return null
        val scopeId = inferMutationScopeId(snapshotState, domain, before, after)
        val label = fallbackBanner?.takeIf { it.isNotBlank() } ?: when (domain) {
            UndoStackDomain.FUSION_COMPOSITING -> "VFX Composition Edit"
            UndoStackDomain.COLOR_AND_PHOTO -> if (snapshotState.currentPage == ResolvePage.PHOTO) "Photo Grade Edit" else "Color Grade Edit"
            UndoStackDomain.TIMELINE_EDITORIAL -> "Timeline Edit"
        }
        undoManager.recordSnapshot(
            domain = domain,
            beforeMutation = before,
            actionLabel = label,
            scopeId = scopeId,
            afterMutation = after
        )
        _uiState.update { current ->
            current.copy(
                undoRevision = current.undoRevision + 1L,
                statusBannerMessage = fallbackBanner ?: current.statusBannerMessage
            )
        }
        return if (snapshotState.userPreferences.liveSaveEnabled) after else null
    }

    /**
     * Opens a coalesced continuous project gesture (e.g., dragging a Color Wheel, fader, or trim handle),
     * flushing any previously unclosed gesture first.
     *
     * カラーホイールやフェーダー等の連続ドラッグ操作を開始し、開始時点のプロジェクトスナップショットを記録します。
     */
    override fun beginContinuousProjectGesture(domain: UndoStackDomain?) {
        var flushedToSave: ResolveProject? = null
        synchronized(undoManager) {
            if (activeGestureBeforeProject != null) {
                flushedToSave = flushActiveContinuousGestureLocked()
            }
            val snap = _uiState.value
            activeGestureBeforeProject = snap.activeProject
            activeGestureDomain = domain ?: snap.currentPage.undoDomain
        }
        flushedToSave?.let { proj ->
            appScope.launch(Dispatchers.IO) { persistProjectSilently(proj) }
        }
    }

    override fun mutateProjectLive(
        domain: UndoStackDomain?,
        bannerMessage: String?,
        transform: (ResolveProject) -> ResolveProject
    ) {
        synchronized(undoManager) {
            val snapshotState = _uiState.value
            if (activeGestureBeforeProject == null || activeGestureBeforeProject?.id != snapshotState.activeProject.id) {
                activeGestureBeforeProject = snapshotState.activeProject
                activeGestureDomain = domain ?: snapshotState.currentPage.undoDomain
            }
            val before = snapshotState.activeProject
            val rawAfter = transform(before)
            if (rawAfter == before) {
                if (bannerMessage != null) {
                    _uiState.update { it.copy(statusBannerMessage = bannerMessage) }
                }
                return
            }
            val preservedFpsSettings = if (before.settings.isTimelineFrameRateLocked || before.timelines.isNotEmpty()) {
                rawAfter.settings.copy(
                    timelineFrameRate = before.settings.timelineFrameRate,
                    isTimelineFrameRateLocked = true
                )
            } else {
                rawAfter.settings
            }
            val nowMs = max(before.modifiedAtEpochMs + 1L, System.currentTimeMillis())
            val reconciledAfter = reconcileManualPrimaryWheelVsCdl(before, rawAfter)
            val normalizedAfter = normalizeProjectInvariants(
                reconciledAfter.copy(
                    settings = preservedFpsSettings,
                    modifiedAtEpochMs = nowMs
                )
            )
            val invalidatedCacheClipIds = computeInvalidatedRenderCacheClipIds(before, normalizedAfter)
            _uiState.update { current ->
                val liveSave = current.userPreferences.liveSaveEnabled
                val nextCachedMap = if (invalidatedCacheClipIds.isEmpty() || current.renderedCacheFramesByClipId.isEmpty()) {
                    current.renderedCacheFramesByClipId
                } else {
                    current.renderedCacheFramesByClipId - invalidatedCacheClipIds
                }
                val nextCacheRev = if (invalidatedCacheClipIds.isNotEmpty() && nextCachedMap.size != current.renderedCacheFramesByClipId.size) {
                    current.renderCacheRevision + 1L
                } else {
                    current.renderCacheRevision
                }
                current.copy(
                    projects = current.projects.map { if (it.id == before.id) normalizedAfter else it },
                    isEdited = !liveSave,
                    firstUnsavedEditEpochMs = if (liveSave) null else (current.firstUnsavedEditEpochMs ?: nowMs),
                    renderedCacheFramesByClipId = nextCachedMap,
                    renderCacheRevision = nextCacheRev,
                    statusBannerMessage = bannerMessage ?: current.statusBannerMessage
                )
            }
        }
    }

    override fun endContinuousProjectGesture(bannerMessage: String?) {
        var projToSave: ResolveProject? = null
        synchronized(undoManager) {
            projToSave = flushActiveContinuousGestureLocked(bannerMessage)
        }
        projToSave?.let { proj ->
            appScope.launch(Dispatchers.IO) { persistProjectSilently(proj) }
        }
        syncPlaybackTicker()
    }

    /**
     * Atomically applies [transform] to the active [ResolveProject], enforcing locked timeline FPS,
     * ASC-CDL vs. wheel reconciliation, Smart Render Cache invalidation, scoped Undo recording, and Live Save.
     *
     * アクティブな [ResolveProject] に対して [transform] を原子的に適用し、FPS ロック維持・CDL 整合・
     * キャッシュ無効化・ドメイン別 Undo 記録・Live Save 非同期保存を一括実行します。
     */
    override fun mutateProject(
        domain: UndoStackDomain?,
        bannerMessage: String?,
        transform: (ResolveProject) -> ResolveProject
    ) {
        var liveSaveSnapshot: ResolveProject? = null
        var flushedGestureSave: ResolveProject? = null
        synchronized(undoManager) {
            if (activeGestureBeforeProject != null) {
                flushedGestureSave = flushActiveContinuousGestureLocked()
            }
            val snapshotState = _uiState.value
            val effectiveDomain = domain ?: snapshotState.currentPage.undoDomain
            val before = snapshotState.activeProject
            val rawAfter = transform(before)
            if (rawAfter == before) {
                if (bannerMessage != null) {
                    _uiState.update { it.copy(statusBannerMessage = bannerMessage) }
                }
                return
            }
            // Enforce immutable timeline FPS if before already had locked FPS!
            val preservedFpsSettings = if (before.settings.isTimelineFrameRateLocked || before.timelines.isNotEmpty()) {
                rawAfter.settings.copy(
                    timelineFrameRate = before.settings.timelineFrameRate,
                    isTimelineFrameRateLocked = true
                )
            } else {
                rawAfter.settings
            }
            // Auto-enable Deliver subtitle export whenever a new SUBTITLE clip is created/pasted/imported outside Deliver Page
            val effectiveDeliverSettings = if (
                snapshotState.currentPage != ResolvePage.DELIVER &&
                !rawAfter.deliverSettings.exportSubtitle &&
                rawAfter.deliverSettings.exportSubtitle == before.deliverSettings.exportSubtitle
            ) {
                val beforeSubIds = buildSet {
                    for (tl in before.timelines) {
                        for (c in tl.clips) {
                            if (c.trackType == TrackType.SUBTITLE) add(c.id)
                        }
                    }
                }
                val addedNewSubClip = rawAfter.timelines.any { tl ->
                    tl.clips.any { c -> c.trackType == TrackType.SUBTITLE && c.id !in beforeSubIds }
                }
                if (addedNewSubClip) rawAfter.deliverSettings.copy(exportSubtitle = true) else rawAfter.deliverSettings
            } else {
                rawAfter.deliverSettings
            }
            val nowMs = max(before.modifiedAtEpochMs + 1L, System.currentTimeMillis())
            val reconciledAfter = reconcileManualPrimaryWheelVsCdl(before, rawAfter)
            val normalizedAfter = normalizeProjectInvariants(
                reconciledAfter.copy(
                    settings = preservedFpsSettings,
                    deliverSettings = effectiveDeliverSettings,
                    modifiedAtEpochMs = nowMs
                )
            )
            val invalidatedCacheClipIds = computeInvalidatedRenderCacheClipIds(before, normalizedAfter)
            val scopeId = inferMutationScopeId(snapshotState, effectiveDomain, before, normalizedAfter)
            val label = bannerMessage?.takeIf { it.isNotBlank() } ?: when (effectiveDomain) {
                UndoStackDomain.FUSION_COMPOSITING -> "VFX Composition Edit"
                UndoStackDomain.COLOR_AND_PHOTO -> if (snapshotState.currentPage == ResolvePage.PHOTO) "Photo Grade Edit" else "Color Grade Edit"
                UndoStackDomain.TIMELINE_EDITORIAL -> "Timeline Edit"
            }
            undoManager.recordSnapshot(
                domain = effectiveDomain,
                beforeMutation = before,
                actionLabel = label,
                scopeId = scopeId,
                afterMutation = normalizedAfter
            )
            _uiState.update { current ->
                val liveSave = current.userPreferences.liveSaveEnabled
                if (liveSave) {
                    liveSaveSnapshot = normalizedAfter
                }
                val nextCachedMap = if (invalidatedCacheClipIds.isEmpty() || current.renderedCacheFramesByClipId.isEmpty()) {
                    current.renderedCacheFramesByClipId
                } else {
                    current.renderedCacheFramesByClipId - invalidatedCacheClipIds
                }
                val nextCacheRev = if (invalidatedCacheClipIds.isNotEmpty() && nextCachedMap.size != current.renderedCacheFramesByClipId.size) {
                    current.renderCacheRevision + 1L
                } else {
                    current.renderCacheRevision
                }
                current.copy(
                    projects = current.projects.map { if (it.id == before.id) normalizedAfter else it },
                    isEdited = !liveSave,
                    firstUnsavedEditEpochMs = if (liveSave) null else (current.firstUnsavedEditEpochMs ?: nowMs),
                    undoRevision = current.undoRevision + 1L,
                    renderedCacheFramesByClipId = nextCachedMap,
                    renderCacheRevision = nextCacheRev,
                    statusBannerMessage = bannerMessage ?: current.statusBannerMessage
                )
            }
        }
        (liveSaveSnapshot ?: flushedGestureSave)?.let { projToSave ->
            appScope.launch(Dispatchers.IO) {
                persistProjectSilently(projToSave)
            }
        }
        syncPlaybackTicker()
    }

    override fun switchPage(page: ResolvePage) {
        _uiState.update { current ->
            val proj = current.activeProject
            val nextMediaSelection = if (page == ResolvePage.PHOTO) {
                val validPhotoIds = current.selectedMediaPoolItemIds.filter { id ->
                    proj.mediaPool.firstOrNull { it.id == id }?.let {
                        it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
                    } == true
                }.toSet()
                validPhotoIds.ifEmpty {
                    val firstStill = proj.activePhotoAlbum?.selectedPhotoMediaId
                        ?: proj.mediaPool.firstOrNull {
                            it.type == MediaItemType.STILL_IMAGE || it.type == MediaItemType.RAW_PHOTO
                        }?.id
                    setOfNotNull(firstStill)
                }
            } else {
                current.selectedMediaPoolItemIds
            }

            current.copy(
                currentPage = page,
                activeTopMenuName = null,
                selectedMediaPoolItemIds = nextMediaSelection
            )
        }
        syncPlaybackTicker()
    }

    override fun toggleEditViewerFocus() {
        _uiState.update { current ->
            if (current.currentPage == ResolvePage.CUT) {
                if (current.cutViewerMode == "Timeline") {
                    val restoredSrc = current.cutLastSourceViewerMode.takeIf {
                        it == "Source Clip" || it == "Source Tape"
                    } ?: "Source Clip"
                    current.copy(
                        cutViewerMode = restoredSrc,
                        statusBannerMessage = "Cut Viewer Mode: $restoredSrc (Q)"
                    )
                } else {
                    current.copy(
                        cutLastSourceViewerMode = current.cutViewerMode,
                        cutViewerMode = "Timeline",
                        statusBannerMessage = "Cut Viewer Mode: Timeline (Q)"
                    )
                }
            } else {
                val nextFocus = if (current.activeEditViewer == "Source") "Timeline" else "Source"
                current.copy(
                    activeEditViewer = nextFocus,
                    statusBannerMessage = "Edit Viewer Focus: $nextFocus (Q)"
                )
            }
        }
        syncPlaybackTicker()
    }

    /**
     * Undoes the latest step in the active page's Undo domain and clip/photo scope, preserving edits
     * made in orthogonal domains.
     *
     * 現在のページの Undo ドメインおよびクリップ/写真スコープにおける直前の操作を取り消します。
     */
    override fun undo() {
        synchronized(undoManager) {
            if (activeGestureBeforeProject != null) {
                flushActiveContinuousGestureLocked()
            }
            val snap = _uiState.value
            val domain = snap.currentPage.undoDomain
            val scopeId = resolveActiveUndoScopeId(snap, domain)
            val actionLabel = undoManager.peekUndoLabel(domain, scopeId)
            val restored = undoManager.undo(domain, snap.activeProject, scopeId) ?: return
            val normalized = normalizeProjectInvariants(restored)
            _uiState.update { current ->
                val liveSave = current.userPreferences.liveSaveEnabled
                current.copy(
                    projects = current.projects.map { if (it.id == normalized.id) normalized else it },
                    isEdited = !liveSave,
                    undoRevision = current.undoRevision + 1L,
                    statusBannerMessage = "Undo: ${actionLabel ?: domainLabel(domain)}"
                )
            }
        }
        syncPlaybackTicker()
    }

    override fun redo() {
        synchronized(undoManager) {
            val snap = _uiState.value
            val domain = snap.currentPage.undoDomain
            val scopeId = resolveActiveUndoScopeId(snap, domain)
            val actionLabel = undoManager.peekRedoLabel(domain, scopeId)
            val restored = undoManager.redo(domain, snap.activeProject, scopeId) ?: return
            val normalized = normalizeProjectInvariants(restored)
            _uiState.update { current ->
                val liveSave = current.userPreferences.liveSaveEnabled
                current.copy(
                    projects = current.projects.map { if (it.id == normalized.id) normalized else it },
                    isEdited = !liveSave,
                    undoRevision = current.undoRevision + 1L,
                    statusBannerMessage = "Redo: ${actionLabel ?: domainLabel(domain)}"
                )
            }
        }
        syncPlaybackTicker()
    }

    override fun canUndo(): Boolean = synchronized(undoManager) {
        val s = _uiState.value
        val d = s.currentPage.undoDomain
        undoManager.canUndo(d, resolveActiveUndoScopeId(s, d))
    }

    override fun canRedo(): Boolean = synchronized(undoManager) {
        val s = _uiState.value
        val d = s.currentPage.undoDomain
        undoManager.canRedo(d, resolveActiveUndoScopeId(s, d))
    }

    override fun peekUndoActionLabel(): String? = synchronized(undoManager) {
        val s = _uiState.value
        val d = s.currentPage.undoDomain
        undoManager.peekUndoLabel(d, resolveActiveUndoScopeId(s, d))
    }

    override fun peekRedoActionLabel(): String? = synchronized(undoManager) {
        val s = _uiState.value
        val d = s.currentPage.undoDomain
        undoManager.peekRedoLabel(d, resolveActiveUndoScopeId(s, d))
    }

    override fun getActiveHistory(): Pair<List<UndoHistoryItem>, Int> = synchronized(undoManager) {
        val s = _uiState.value
        val d = s.currentPage.undoDomain
        undoManager.getHistory(d, resolveActiveUndoScopeId(s, d))
    }

    override fun jumpToHistoryIndex(targetCursor: Int) {
        synchronized(undoManager) {
            val snap = _uiState.value
            val domain = snap.currentPage.undoDomain
            val scopeId = resolveActiveUndoScopeId(snap, domain)
            val jumped = undoManager.jumpToCursor(domain, scopeId, targetCursor, snap.activeProject)
            val normalized = normalizeProjectInvariants(jumped)
            _uiState.update { current ->
                current.copy(
                    projects = current.projects.map { if (it.id == normalized.id) normalized else it },
                    isEdited = !current.userPreferences.liveSaveEnabled,
                    undoRevision = current.undoRevision + 1L,
                    statusBannerMessage = "Restored History state (${targetCursor + 1})"
                )
            }
        }
        syncPlaybackTicker()
    }

    private fun domainLabel(domain: UndoStackDomain): String = when (domain) {
        UndoStackDomain.TIMELINE_EDITORIAL -> "Editorial"
        UndoStackDomain.FUSION_COMPOSITING -> "VFX"
        UndoStackDomain.COLOR_AND_PHOTO -> "Color / Photo"
    }

    // =========================================================================
    // Modular Feature Extension Forwarders (100% Binary & Source Compatibility)
    // 機能別拡張ファイルへの 1 行委譲フォワーダ群（ソース・バイナリ完全互換維持）
    // =========================================================================

    // --- Transport, Shuttle & Playback Ticker Forwarders / トランスポート・シャトル委譲 ---
    override fun togglePlayPause() = togglePlayPauseImpl()
    override fun shuttleReverseJ() = shuttleReverseJImpl()
    override fun shuttleStopK() = shuttleStopKImpl()
    override fun shuttleForwardL() = shuttleForwardLImpl()
    override fun seekTimelineFrame(frame: Long) = seekTimelineFrameImpl(frame)
    override fun seekSourceFrame(frame: Long) = seekSourceFrameImpl(frame)
    override fun stepFrames(delta: Long) = stepFramesImpl(delta)
    override fun jumpPrevEditPoint() = jumpPrevEditPointImpl()
    override fun jumpNextEditPoint() = jumpNextEditPointImpl()
    override fun markIn() = markInImpl()
    override fun markOut() = markOutImpl()
    override fun clearMarkInOut() = clearMarkInOutImpl()

    // --- Project CRUD, Archives, Interchange & Media/LUT Import Forwarders / プロジェクト・入出力委譲 ---
    override fun createNewProject(name: String, mediaLocation: String, tab: ProjectDatabaseTab) = createNewProjectImpl(name, mediaLocation, tab)
    override fun openProject(projectId: String) = openProjectImpl(projectId)
    override fun deleteProject(projectId: String) = deleteProjectImpl(projectId)
    override fun saveCurrentProject() = saveCurrentProjectImpl()
    override fun saveProjectAs(newName: String) = saveProjectAsImpl(newName)
    override fun requestExportProjectArchiveDra(projectId: String) = requestExportProjectArchiveDraImpl(projectId)
    override fun importProjectArchiveDraFile(draFile: File): Result<ResolveProject> = importProjectArchiveDraFileImpl(draFile)
    override fun createTimelineBackup() = createTimelineBackupImpl()
    override fun restoreTimelineBackup(backupId: String) = restoreTimelineBackupImpl(backupId)
    override fun requestImportInterchange(formatHint: String) = requestImportInterchangeImpl(formatHint)
    override fun importInterchangeText(fileName: String, content: String) = importInterchangeTextImpl(fileName, content)
    override fun exportActiveTimelineInterchange(format: String) = exportActiveTimelineInterchangeImpl(format)
    override fun exportActiveBinDrb() = exportActiveBinDrbImpl()
    override fun requestImportMediaFromSystem() = requestImportMediaFromSystemImpl()
    override fun requestImportDrpProject() = requestImportDrpProjectImpl()
    override fun requestExportDrpProject(projectId: String) = requestExportDrpProjectImpl(projectId)
    override fun requestBrowseExportDirectory(forPhotoExport: Boolean) = requestBrowseExportDirectoryImpl(forPhotoExport)
    fun onExportDirectorySelected(uriOrPath: String, forPhotoExport: Boolean) = onExportDirectorySelectedImpl(uriOrPath, forPhotoExport)
    override fun requestAddMediaStorageFolder() = requestAddMediaStorageFolderImpl()
    fun addCustomStorageFolder(uriOrPath: String) = addCustomStorageFolderImpl(uriOrPath)
    override fun requestImportCubeLut() = requestImportCubeLutImpl()
    override fun openOrShareExportedFile(pathOrUri: String?) = openOrShareExportedFileImpl(pathOrUri)
    fun importProjectFromDrpText(drpText: String): Result<ResolveProject> = importProjectFromDrpTextImpl(drpText)
    fun registerCubeLutCatalogOnly(title: String, cubeText: String): Result<CubeLut3D> = registerCubeLutCatalogOnlyImpl(title, cubeText)
    override fun importCubeLutText(title: String, cubeText: String, applyToActiveNode: Boolean): CubeLut3D? = importCubeLutTextImpl(title, cubeText, applyToActiveNode)
    fun importCubeLutFromText(fileName: String, cubeContent: String): Result<CubeLut3D> = importCubeLutFromTextImpl(fileName, cubeContent)
    fun importProbedMedia(uriOrPath: String, displayName: String, fileSizeBytes: Long = 0L, probe: MediaProbeResult): MediaPoolItem = importProbedMediaImpl(uriOrPath, displayName, fileSizeBytes, probe)
    fun importExternalMediaDescriptor(uriOrPath: String, displayName: String, fileSizeBytes: Long = 0L, localFileForProbe: File? = null): MediaPoolItem = importExternalMediaDescriptorImpl(uriOrPath, displayName, fileSizeBytes, localFileForProbe)

    // --- Camera Clone, Proxies, Optimized Media & Render Cache Forwarders / クローン・プロキシ・キャッシュ委譲 ---
    override fun executeCloneJobAsync(jobId: String) = executeCloneJobAsyncImpl(jobId)
    suspend fun executeCloneJobSuspend(jobId: String): Boolean = executeCloneJobSuspendImpl(jobId)
    suspend fun generateProxyMediaSuspend(mediaId: String): File? = generateProxyMediaSuspendImpl(mediaId)
    override fun generateProxyMediaAsync(mediaId: String) = generateProxyMediaAsyncImpl(mediaId)
    override fun generateProxyMediaForClips(mediaIds: Set<String>) = generateProxyMediaForClipsImpl(mediaIds)
    override fun requestLinkProxyMedia(mediaId: String) = requestLinkProxyMediaImpl(mediaId)
    override fun linkProxyMediaPath(mediaId: String, proxyPathOrUri: String) = linkProxyMediaPathImpl(mediaId, proxyPathOrUri)
    override fun unlinkProxyMedia(mediaIds: Set<String>) = unlinkProxyMediaImpl(mediaIds)
    override fun requestReplaceMediaClip(mediaId: String) = requestReplaceMediaClipImpl(mediaId)
    override fun replaceMediaClipPath(mediaId: String, newPathOrUri: String, displayName: String?) = replaceMediaClipPathImpl(mediaId, newPathOrUri, displayName)
    suspend fun replaceMediaClipPathSuspend(mediaId: String, newPathOrUri: String, displayName: String? = null): MediaPoolItem? = replaceMediaClipPathSuspendImpl(mediaId, newPathOrUri, displayName)
    suspend fun generateOptimizedMediaSuspend(mediaIds: Set<String>): List<File> = generateOptimizedMediaSuspendImpl(mediaIds)
    override fun generateOptimizedMediaAsync(mediaIds: Set<String>) = generateOptimizedMediaAsyncImpl(mediaIds)
    override fun deleteOptimizedMedia(onlySelected: Boolean) = deleteOptimizedMediaImpl(onlySelected)
    override fun deleteRenderCache(mode: String) = deleteRenderCacheImpl(mode)

    // --- Media Management, Layout Reset & Editorial Forwarders / メディア管理・編集コマンド委譲 ---
    suspend fun runMediaManagementJobSuspend(scope: String, mode: String, destinationDir: String, trimHandlesFrames: Int = 0): List<File> = runMediaManagementJobSuspendImpl(scope, mode, destinationDir, trimHandlesFrames)
    override fun executeMediaManagementJob(scope: String, mode: String, destinationDir: String, trimHandlesFrames: Int) = executeMediaManagementJobImpl(scope, mode, destinationDir, trimHandlesFrames)
    override fun resetWorkspaceLayout() = resetWorkspaceLayoutImpl()
    override fun ensureActiveTimelineForEdit(preferredClip: MediaPoolItem?): TimelineModel = ensureActiveTimelineForEditImpl(preferredClip)
    fun splitClipsAtPlayhead() = splitClipsAtPlayheadImpl()
    fun deleteSelectedTimelineClips(ripple: Boolean) = deleteSelectedTimelineClipsImpl(ripple)
    fun addMarkerAtPlayhead() = addMarkerAtPlayheadImpl()
    fun executeFunctionKeyEdit(fKeyNumber: Int, isShift: Boolean) = executeFunctionKeyEditImpl(fKeyNumber, isShift)

    // --- Fairlight Loudness, ADR, Bounce & Audio Export Forwarders / Fairlight 音声処理委譲 ---
    fun measureTimelineAudioBs1770(project: ResolveProject, timeline: TimelineModel): LoudnessMeterReading = measureTimelineAudioBs1770Impl(project, timeline)
    fun measureClipAudioBs1770AndSamplePeak(project: ResolveProject, timeline: TimelineModel, audioClip: TimelineClip, fps: Double): Pair<LoudnessMeterReading, Double> = measureClipAudioBs1770AndSamplePeakImpl(project, timeline, audioClip, fps)
    override fun normalizeTimelineAudioClip(clipId: String, targetLufs: Double) = normalizeTimelineAudioClipImpl(clipId, targetLufs)
    override fun startOrStopAdrVoiceoverRecording(cueId: String?) = startOrStopAdrVoiceoverRecordingImpl(cueId)
    override fun rehearseAdrCue(cueId: String?, prerollSeconds: Int) = rehearseAdrCueImpl(cueId, prerollSeconds)
    override fun selectAdrCueTake(cueId: String, takeIndex: Int) = selectAdrCueTakeImpl(cueId, takeIndex)
    override fun deleteDeliverRenderJobs(jobIds: Set<String>) = deleteDeliverRenderJobsImpl(jobIds)
    override fun bounceMixToTrack(sourceBusOrLabel: String, bitDepth: Int, muteSourceTracks: Boolean, destinationTrackName: String) = bounceMixToTrackImpl(sourceBusOrLabel, bitDepth, muteSourceTracks, destinationTrackName)
    override fun exportAudioFiles(targetDirectory: String, bitDepth: Int, includeClipGain: Boolean, includeTrackFx: Boolean, exportStems: Boolean) = exportAudioFilesImpl(targetDirectory, bitDepth, includeClipGain, includeTrackFx, exportStems)

    // --- Color & Photo Node Graph, Versions, LUTs & Matching Forwarders / カラー・写真グレーディング委譲 ---
    override fun appendColorNodeToActiveClip(nodeType: ColorNodeType) = appendColorNodeToActiveClipImpl(nodeType)
    override fun appendSerialColorNodeWithWindow(shape: PowerWindowShape) = appendSerialColorNodeWithWindowImpl(shape)
    override fun prependSerialColorNodeBefore() = prependSerialColorNodeBeforeImpl()
    override fun toggleSelectedColorNodeEnabled() = toggleSelectedColorNodeEnabledImpl()
    override fun disableAllColorNodesInCurrentStack() = disableAllColorNodesInCurrentStackImpl()
    override fun switchColorGradeVersion(delta: Int) = switchColorGradeVersionImpl(delta)
    override fun applyGradeFromClipsPrior(stepsBack: Int) = applyGradeFromClipsPriorImpl(stepsBack)
    override fun saveColorMemory(slot: String) = saveColorMemoryImpl(slot)
    override fun loadColorMemory(slot: String) = loadColorMemoryImpl(slot)
    override fun addColorGradeVersion() = addColorGradeVersionImpl()
    override fun triggerPrinterLightHotkey(channel: String, step: Float) = triggerPrinterLightHotkeyImpl(channel, step)
    override fun grabColorStillFromActiveViewer() = grabColorStillFromActiveViewerImpl()
    override fun exportActiveClipCubeLut(pointSize: Int): String = exportActiveClipCubeLutImpl(pointSize)
    override fun autoColorBalanceActiveClip() = autoColorBalanceActiveClipImpl()
    override fun shotMatchActiveClipToReference(referenceStillId: String?) = shotMatchActiveClipToReferenceImpl(referenceStillId)

    // --- Composite Frame Evaluation, Deliver Render & Photo Export Forwarders / 合成評価・書き出し委譲 ---
    @JvmOverloads
    fun renderCompositeTimelineFrame(
        project: ResolveProject,
        timeline: TimelineModel,
        frameIndex: Long,
        width: Int,
        height: Int,
        bypassGrades: Boolean = false,
        forDeliverExport: Boolean = false,
        proxyHandlingMode: ProxyHandlingMode? = null,
        useOptimizedMedia: Boolean? = null
    ): IntArray = renderCompositeTimelineFrameImpl(project, timeline, frameIndex, width, height, bypassGrades, forDeliverExport, proxyHandlingMode, useOptimizedMedia)
    override fun startDeliverRenderAll() = startDeliverRenderAllImpl()
    override fun startDeliverRenderJobs(jobIds: Set<String>?) = startDeliverRenderJobsImpl(jobIds)
    suspend fun runDeliverRenderJobsSuspend(targetJobIds: Set<String>? = null): List<File> = runDeliverRenderJobsSuspendImpl(targetJobIds)
    override fun cancelDeliverRender() = cancelDeliverRenderImpl()
    suspend fun runDeliverRenderAllSuspend(targetJobIds: Set<String>? = null): List<File> = runDeliverRenderAllSuspendImpl(targetJobIds)
    override fun exportCurrentPhotoAlbumQuickExport() = exportCurrentPhotoAlbumQuickExportImpl()
    suspend fun runPhotoQuickExportSuspend(): List<File> = runPhotoQuickExportSuspendImpl()

    // --- Scripting, AI Workflows, Presets, Power Bins & Templates Forwarders / スクリプト・AI・テンプレート委譲 ---
    override fun executeConsoleScript(language: String, code: String): String = executeConsoleScriptImpl(language, code)
    override fun executeAiCopilotPrompt(prompt: String): String = executeAiCopilotPromptImpl(prompt)
    override fun installExtrasPackage(packageName: String) = installExtrasPackageImpl(packageName)
    override fun uninstallExtrasPackage(packageName: String) = uninstallExtrasPackageImpl(packageName)
    override fun executeRippleDeleteSilence(options: RemoveSilenceOptions, targetClipIds: Set<String>) = executeRippleDeleteSilenceImpl(options, targetClipIds)
    override fun executeCreateSubtitlesFromAudio(options: AutoCaptionOptions) = executeCreateSubtitlesFromAudioImpl(options)
    override fun transcribeMediaClips(mediaIds: Set<String>) = transcribeMediaClipsImpl(mediaIds)
    override fun saveInspectorPreset(name: String, section: InspectorSectionType, snapshot: TimelineClipProperties) = saveInspectorPresetImpl(name, section, snapshot)
    override fun applyInspectorPreset(presetId: String, targetClipIds: Set<String>) = applyInspectorPresetImpl(presetId, targetClipIds)
    override fun deleteInspectorPreset(presetId: String) = deleteInspectorPresetImpl(presetId)
    override fun saveTimelineClipToPowerBins(clipId: String) = saveTimelineClipToPowerBinsImpl(clipId)
    override fun normalizeSelectedAudioClips(clipIds: Set<String>, mode: String, targetLevel: Double, relativeMode: Boolean) = normalizeSelectedAudioClipsImpl(clipIds, mode, targetLevel, relativeMode)
    suspend fun normalizeSelectedAudioClipsSuspend(clipIds: Set<String>, mode: String, targetLevel: Double, relativeMode: Boolean) = normalizeSelectedAudioClipsSuspendImpl(clipIds, mode, targetLevel, relativeMode)
    override fun requestImportTemplateBundle() = requestImportTemplateBundleImpl()
    override fun requestExportTemplateBundle(packageId: String, asDrfx: Boolean) = requestExportTemplateBundleImpl(packageId, asDrfx)
    fun importTemplateBundleFile(file: File, addOgrafToMediaPool: Boolean = file.name.endsWith(".ograf", ignoreCase = true)): Result<InstalledTemplatePackage> = importTemplateBundleFileImpl(file, addOgrafToMediaPool)
    fun registerImportedTemplateBundleResult(res: Result<InstalledTemplatePackage>, addOgrafToMediaPool: Boolean = false): Result<InstalledTemplatePackage> = registerImportedTemplateBundleResultImpl(res, addOgrafToMediaPool)
    fun importOgrafManifestFromJson(displayName: String, uriOrPath: String, jsonText: String): MediaPoolItem? = importOgrafManifestFromJsonImpl(displayName, uriOrPath, jsonText)
    fun importLottieFromJson(displayName: String, uriOrPath: String, jsonText: String): MediaPoolItem? = importLottieFromJsonImpl(displayName, uriOrPath, jsonText)
    override fun publishWorkshopTemplate(
        manifest: OgrafManifest,
        packageName: String,
        insertOnTimeline: Boolean,
        fusionMacroComposition: FusionComposition?,
        sourceFormat: String
    ) = publishWorkshopTemplateImpl(manifest, packageName, insertOnTimeline, fusionMacroComposition, sourceFormat)
    override fun toggleTemplatePackageArchived(packageId: String) = toggleTemplatePackageArchivedImpl(packageId)
    override fun uninstallTemplatePackage(packageId: String) = uninstallTemplatePackageImpl(packageId)

    /**
     * Cancels all active playback, scrub, ADR recording, and Deliver render coroutines, stops the
     * MCP server, and releases native `AudioTrack` resources when the ViewModel is destroyed.
     *
     * ViewModel 破棄時に再生・スクラブ・ADR 録音・Deliver レンダリングの各コルーチンを停止し、
     * MCP サーバーおよびオーディオエンジン資源を解放します。
     */
    override fun onCleared() {
        if (activeController === this) {
            activeController = null
        }
        adrStopSignal = true
        adrRecordJob?.cancel()
        playbackJob?.cancel()
        scrubJob?.cancel()
        renderQueueJob?.cancel()
        runCatching { mcpServer?.stop() }
        mcpServer = null
        audioEngine.release()
        super.onCleared()
    }
}
