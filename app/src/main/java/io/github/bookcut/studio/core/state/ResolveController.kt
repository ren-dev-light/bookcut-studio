/*
 * BookCut Studio — Unified Reactive Controller Contract (core/state/ResolveController.kt)
 *
 * [English]
 * Defines the central reactive state and command interface shared across all 8 BookCut Studio
 * workspaces (Media, Photo, Cut, Edit, Fusion, Color, Fairlight, Deliver), modal dialogs,
 * hardware shortcut dispatchers, scripting runtimes, and the MCP server.
 *
 * Architectural Invariants:
 * 1. Single Source of Truth: UI layers observe [ResolveController.uiState] as an immutable
 *    [StateFlow] snapshot and dispatch user intents exclusively through controller methods.
 * 2. Domain-Isolated Undo/Redo: Project mutations route through [ResolveController.mutateProject]
 *    or the continuous gesture lifecycle (`beginContinuousProjectGesture` -> `mutateProjectLive`
 *    -> `endContinuousProjectGesture`) to maintain separate editorial, VFX, and Color/Photo stacks.
 * 3. Safe Headless Defaults: Extended hooks provide non-throwing default implementations so
 *    lightweight preview/test harnesses can implement subsets without boilerplate.
 *
 * [日本語]
 * BookCut Studio の全8ページ（Media・Photo・Cut・Edit・Fusion・Color・Fairlight・Deliver）、
 * モーダルダイアログ、ハードウェアショートカットディスパッチャ、スクリプト実行環境、および
 * MCP サーバー間で共有される中核リアクティブ状態・コマンドインターフェースを定義します。
 *
 * アーキテクチャ上の不変条件:
 * 1. 単一の信頼できる情報源 (SSOT): UI 層は不変スナップショット [ResolveController.uiState] を購読し、
 *    すべてのユーザー操作を本インターフェース経由でディスパッチします。
 * 2. 3ドメイン分離 Undo/Redo: プロジェクト変更は [ResolveController.mutateProject] または連続ジェスチャ
 *    ライフサイクルを通じて記録され、編集・VFX・カラー/写真の履歴スタックを独立に保ちます。
 * 3. 安全なデフォルト実装: 拡張フックには例外を投げない既定実装を備え、テストや軽量プレビュー環境での
 *    部分実装を容易にしています。
 */
package io.github.bookcut.studio.core.state

import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.color.CubeLut3D
import java.io.File
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared controller contract injected into all 8 pages and modal dialogs so UI and Engine modules
 * have a unified, zero-collision reactive interface.
 *
 * 全8ページおよびモーダルダイアログに注入される共通コントローラ契約です。
 * UI モジュールとエンジン層の間で競合のない統一されたリアクティブ操作を提供します。
 */
interface ResolveController {
    // =========================================================================
    // Reactive Workspace State & 3D LUT Catalog
    // リアクティブ・ワークスペース状態 & 3D LUT カタログ
    // =========================================================================

    /**
     * Immutable reactive stream of the entire multi-page workspace state.
     * 全ページのワークスペース状態を保持する不変のリアクティブ [StateFlow]。
     */
    val uiState: StateFlow<ResolveWorkspaceState>

    /**
     * Active catalog of built-in and user-imported `.cube` 3D LUTs keyed by display name.
     * 表示名をキーとする内蔵およびユーザー読み込み済み `.cube` 3D LUT カタログ。
     */
    val customLuts: Map<String, CubeLut3D>
        get() = emptyMap()

    /**
     * Atomically updates transient UI panel/modal/selection flags without recording an Undo entry,
     * persisting preferences or Power Bins if modified and reconciling playback transport state.
     *
     * Undo 履歴を記録せずにパネル表示・選択などの一時的な UI 状態を原子的に更新します。
     * 環境設定や Power Bin が変化した場合は永続化し、再生トランスポート状態を同期します。
     */
    fun updateUi(transform: (ResolveWorkspaceState) -> ResolveWorkspaceState)

    // =========================================================================
    // Project Mutation, Continuous Gesture Coalescing & 3-Domain Undo/Redo
    // プロジェクト変更・連続ジェスチャ統合 & 3ドメイン Undo/Redo 履歴管理
    // =========================================================================

    /**
     * Records a snapshot in the appropriate Undo domain (`TIMELINE_EDITORIAL`, `FUSION_COMPOSITING`,
     * or `COLOR_AND_PHOTO`), enforces project invariants (locked timeline FPS, resolution clamps,
     * CDL vs. primary wheel reconciliation, smart render-cache invalidation), and applies [transform]
     * to the currently loaded [ResolveProject].
     *
     * 対象ドメインの Undo スタックへ変更前スナップショットを記録し、プロジェクト不変条件
     * （タイムライン FPS ロック、解像度上限、CDL とプライマリホイールの整合性、レンダーキャッシュ無効化）を
     * 強制した上で、現在開いている [ResolveProject] に [transform] を適用します。
     */
    fun mutateProject(
        domain: UndoStackDomain? = null,
        bannerMessage: String? = null,
        transform: (ResolveProject) -> ResolveProject
    )

    /**
     * Captures the baseline [ResolveProject] prior to an interactive drag/slider/wheel gesture so
     * intermediate frames applied via [mutateProjectLive] coalesce into a single Undo step on release.
     *
     * スライダーやカラーホイール等の連続ドラッグ開始時に基準となる [ResolveProject] を保持し、
     * [mutateProjectLive] による中間フレーム更新を終了時の単一 Undo 履歴へ統合します。
     */
    fun beginContinuousProjectGesture(domain: UndoStackDomain? = null) {}

    /**
     * Applies a low-latency live project update during an active drag gesture without pushing
     * per-frame snapshots onto the Undo stack.
     *
     * ドラッグ操作中のリアルタイム更新を適用します（フレームごとの Undo スタック積みを抑止）。
     */
    fun mutateProjectLive(
        domain: UndoStackDomain? = null,
        bannerMessage: String? = null,
        transform: (ResolveProject) -> ResolveProject
    ) {
        mutateProject(domain, bannerMessage, transform)
    }

    /**
     * Commits the coalesced continuous gesture into the active Undo domain stack and triggers
     * background Live Save persistence when enabled.
     *
     * 連続ジェスチャの最終差分を単一の Undo エントリとして確定し、Live Save 有効時は非同期保存を行います。
     */
    fun endContinuousProjectGesture(bannerMessage: String? = null) {}

    /**
     * Switches the active workspace page and reconciles page-specific selection and transport routing.
     * アクティブなワークスペースページを切り替え、ページ固有の選択状態と再生ルーティングを同期します。
     */
    fun switchPage(page: ResolvePage)

    /**
     * Reverts the most recent action within the current page's isolated Undo domain and clip/photo scope.
     * 現在のページに対応する Undo ドメインおよびクリップ/写真スコープの直前操作を取り消します。
     */
    fun undo()

    /**
     * Re-applies the most recently undone action within the current page's Undo domain and scope.
     * 現在のページの Undo ドメインおよびスコープで最後に取り消した操作をやり直します。
     */
    fun redo()

    fun canUndo(): Boolean
    fun canRedo(): Boolean
    fun peekUndoActionLabel(): String? = null
    fun peekRedoActionLabel(): String? = null
    fun getActiveHistory(): Pair<List<UndoHistoryItem>, Int> = emptyList<UndoHistoryItem>() to -1
    fun jumpToHistoryIndex(targetCursor: Int) {}

    /**
     * Closes all open top-bar menus, modal dialogs, popups, and pending mismatch prompts at once.
     * 開いているすべてのトップメニュー、モーダルダイアログ、ポップアップ、確認プロンプトを一括で閉じます。
     */
    fun dismissAllModals() {
        updateUi {
            it.copy(
                activeTopMenuName = null,
                showProjectManager = false,
                showCreateProjectDialog = false,
                showSaveProjectAsDialog = false,
                showProjectSettings = false,
                showPreferencesDialog = false,
                showKeyboardCustomizationDialog = false,
                showQuickExportDialog = false,
                showNewTimelineDialog = false,
                showNewPhotoAlbumDialog = false,
                showClipAttributesDialog = false,
                showModifyMarkerDialog = false,
                showGoToTimecodeHud = false,
                showDataBurnInWindow = false,
                showHistoryWindow = false,
                showSceneCutDetectorModal = false,
                showNewMulticamDialog = false,
                multicamUi = it.multicamUi.copy(showNewCompoundClipDialog = false),
                showPasteAttributesDialog = false,
                showChangeClipSpeedModal = false,
                showExtrasDownloadManagerDialog = false,
                showSetupAiAssistantsDialog = false,
                showRippleDeleteSilenceModal = false,
                showCreateSubtitlesFromAudioModal = false,
                showAudioTranscriptionModal = false,
                showChangeClipDurationModal = false,
                showNormalizeAudioModalGlobal = false,
                showPackageManagerModal = false,
                showMotionGraphicsWorkshopModal = false,
                showCreateMacroModal = false,
                showFusionToolSelectPopup = false,
                activeFairlightFxModalKey = null,
                activeFairlightPannerStripId = null,
                adrSessionUi = it.adrSessionUi.copy(
                    showBounceMixModal = false,
                    showExportAudioFilesModal = false,
                    activeFairlightDynamicsStripId = null,
                    activeFairlightEqStripId = null,
                    activeFairlightVoiceLevelerStripId = null
                ),
                pendingFpsMismatchMediaId = null,
                pendingFpsMismatchValue = null,
                pendingResolutionMismatchMediaId = null
            )
        }
    }

    // =========================================================================
    // Transport, J/K/L Dynamic Shuttle, Frame Stepping & In/Out Marks
    // トランスポート制御・J/K/L シャトル再生・コマ送り & イン/アウト点操作
    // =========================================================================

    fun togglePlayPause()
    fun shuttleReverseJ()
    fun shuttleStopK()
    fun shuttleForwardL()
    fun seekTimelineFrame(frame: Long)
    fun seekSourceFrame(frame: Long)
    fun stepFrames(delta: Long)
    fun jumpPrevEditPoint()
    fun jumpNextEditPoint()
    fun markIn()
    fun markOut()
    fun clearMarkInOut()

    // =========================================================================
    // Project Lifecycle, Persistence (.drp) & Deliver / Photo Export Triggers
    // プロジェクト管理・永続化 (.drp) & Deliver / 写真書き出しトリガー
    // =========================================================================

    fun createNewProject(name: String, mediaLocation: String, tab: ProjectDatabaseTab = ProjectDatabaseTab.LOCAL)
    fun openProject(projectId: String)
    fun deleteProject(projectId: String)
    fun saveCurrentProject()
    fun requestImportMediaFromSystem()
    fun requestImportDrpProject()
    fun requestExportDrpProject(projectId: String)
    fun startDeliverRenderAll()
    fun exportCurrentPhotoAlbumQuickExport()

    // =========================================================================
    // Extended Real-Media, SAF, Dual-Viewer Focus & Fairlight ADR / Loudness Hooks
    // 実メディア・SAF 連携・デュアルビューア切替 & Fairlight ADR / ラウドネス拡張フック
    // =========================================================================

    fun cancelDeliverRender() {}
    fun openOrShareExportedFile(pathOrUri: String? = null) {}
    fun requestBrowseExportDirectory(forPhotoExport: Boolean = false) {}
    fun requestAddMediaStorageFolder() {}
    fun requestImportCubeLut() {}
    fun importCubeLutText(title: String, cubeText: String, applyToActiveNode: Boolean = true): CubeLut3D? = null
    fun toggleEditViewerFocus() {
        updateUi {
            it.copy(activeEditViewer = if (it.activeEditViewer == "Source") "Timeline" else "Source")
        }
    }
    fun normalizeTimelineAudioClip(clipId: String, targetLufs: Double = -14.0) {}
    fun startOrStopAdrVoiceoverRecording(cueId: String? = null) {}
    fun ensureActiveTimelineForEdit(preferredClip: MediaPoolItem? = null): TimelineModel =
        uiState.value.activeProject.activeTimeline ?: TimelineModel(id = "tl_default", name = "Timeline 1")

    // =========================================================================
    // Color & Photo Node Graph, Grade Versions, Memories, Printer Lights & Matching
    // カラー/写真ノードグラフ・グレードバージョン・メモリ・プリンターライト & ショットマッチ
    // =========================================================================

    fun appendColorNodeToActiveClip(nodeType: ColorNodeType) {}
    fun appendSerialColorNodeWithWindow(shape: PowerWindowShape) {}
    fun prependSerialColorNodeBefore() {}
    fun toggleSelectedColorNodeEnabled() {}
    fun disableAllColorNodesInCurrentStack() {}
    fun applyGradeFromClipsPrior(stepsBack: Int) {}
    fun saveColorMemory(slot: String) {}
    fun loadColorMemory(slot: String) {}
    fun addColorGradeVersion() {}
    fun switchColorGradeVersion(delta: Int) {}
    fun triggerPrinterLightHotkey(channel: String, step: Float) {}
    fun grabColorStillFromActiveViewer() {}
    fun exportActiveClipCubeLut(pointSize: Int = 33): String = ""
    fun shotMatchActiveClipToReference(referenceStillId: String? = null) {}
    fun autoColorBalanceActiveClip() {}

    // =========================================================================
    // Archives (.dra), Interchange, Backups, Clone, Proxies, Cache & Audio Bounce
    // プロジェクトアーカイブ (.dra)・相互運用形式・クローン・プロキシ・キャッシュ & 音声バウンス
    // =========================================================================

    fun saveProjectAs(newName: String) {}
    fun requestExportProjectArchiveDra(projectId: String) {}
    fun importProjectArchiveDraFile(draFile: File): Result<ResolveProject> =
        Result.failure(UnsupportedOperationException("DRA archive import not bound"))
    fun requestImportInterchange(formatHint: String = "") { requestImportDrpProject() }
    fun createTimelineBackup() {}
    fun restoreTimelineBackup(backupId: String) {}
    fun importInterchangeText(fileName: String, content: String) {}
    fun exportActiveTimelineInterchange(format: String) {}
    fun exportActiveBinDrb() {}
    fun executeCloneJobAsync(jobId: String) {}
    fun generateProxyMediaAsync(mediaId: String) {}
    fun generateProxyMediaForClips(mediaIds: Set<String>) {
        mediaIds.forEach { generateProxyMediaAsync(it) }
    }
    fun requestLinkProxyMedia(mediaId: String) {}
    fun linkProxyMediaPath(mediaId: String, proxyPathOrUri: String) {}
    fun unlinkProxyMedia(mediaIds: Set<String>) {}
    fun requestReplaceMediaClip(mediaId: String) {}
    fun replaceMediaClipPath(mediaId: String, newPathOrUri: String, displayName: String? = null) {}
    fun generateOptimizedMediaAsync(mediaIds: Set<String>) {}
    fun deleteOptimizedMedia(onlySelected: Boolean = false) {}
    fun deleteRenderCache(mode: String = "All") {}
    fun setTimelinePlaybackResolution(resolution: TimelinePlaybackResolution) {
        updateUi {
            it.copy(
                timelinePlaybackResolution = resolution,
                statusBannerMessage = "Timeline Playback Resolution: ${resolution.displayName}"
            )
        }
    }
    fun setProxyHandlingMode(mode: ProxyHandlingMode) {
        mutateProject(null, "Proxy Handling: ${mode.displayName}") { p ->
            p.copy(settings = p.settings.copy(proxyMediaMode = mode.displayName))
        }
    }
    fun executeMediaManagementJob(
        scope: String,
        mode: String,
        destinationDir: String,
        trimHandlesFrames: Int = 0
    ) {}
    fun startDeliverRenderJobs(jobIds: Set<String>? = null) { startDeliverRenderAll() }
    fun deleteDeliverRenderJobs(jobIds: Set<String>) {}
    fun bounceMixToTrack(
        sourceBusOrLabel: String = "Bus 1",
        bitDepth: Int = 24,
        muteSourceTracks: Boolean = false,
        destinationTrackName: String = "Bounced Mix"
    ) {}
    fun exportAudioFiles(
        targetDirectory: String = "",
        bitDepth: Int = 24,
        includeClipGain: Boolean = true,
        includeTrackFx: Boolean = false,
        exportStems: Boolean = false
    ) {}
    fun rehearseAdrCue(cueId: String? = null, prerollSeconds: Int = 3) {}
    fun selectAdrCueTake(cueId: String, takeIndex: Int) {}
    fun resetWorkspaceLayout() {}

    // =========================================================================
    // Scripting Console, AI Copilot, Silence/Subtitles, Presets, OGraf & Workshop
    // スクリプトコンソール・AI Copilot・無音削除/自動字幕・プリセット・OGraf & Workshop
    // =========================================================================

    fun executeConsoleScript(language: String, code: String): String = ""
    fun executeAiCopilotPrompt(prompt: String): String = ""
    fun installExtrasPackage(packageName: String) {}
    fun uninstallExtrasPackage(packageName: String) {}
    fun executeRippleDeleteSilence(options: RemoveSilenceOptions, targetClipIds: Set<String> = emptySet()) {}
    fun executeCreateSubtitlesFromAudio(options: AutoCaptionOptions) {}
    fun transcribeMediaClips(mediaIds: Set<String>) {}
    fun saveInspectorPreset(name: String, section: InspectorSectionType, snapshot: TimelineClipProperties) {}
    fun applyInspectorPreset(presetId: String, targetClipIds: Set<String> = emptySet()) {}
    fun deleteInspectorPreset(presetId: String) {}
    fun saveTimelineClipToPowerBins(clipId: String) {}
    fun normalizeSelectedAudioClips(
        clipIds: Set<String>,
        mode: String = "ITU-R BS.1770-4",
        targetLevel: Double = -14.0,
        relativeMode: Boolean = false
    ) {
        clipIds.forEach { normalizeTimelineAudioClip(it, targetLevel) }
    }
    fun requestImportTemplateBundle() {}
    fun requestExportTemplateBundle(packageId: String, asDrfx: Boolean = true) {}
    fun publishWorkshopTemplate(
        manifest: OgrafManifest,
        packageName: String = "Template Workshop Custom",
        insertOnTimeline: Boolean = false,
        fusionMacroComposition: FusionComposition? = null,
        sourceFormat: String = "Workshop"
    ) {}
    fun toggleTemplatePackageArchived(packageId: String) {}
    fun uninstallTemplatePackage(packageId: String) {}
}
