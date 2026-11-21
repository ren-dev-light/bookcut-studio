/*
 * BookCut Studio — Immutable Workspace State, 3-Domain Undo Manager & Starter Factory
 * (core/state/ResolveWorkspaceState.kt)
 *
 * [English]
 * Houses the single immutable UI/workspace snapshot ([ResolveWorkspaceState]) observed across all
 * 8 BookCut Studio pages, the domain-isolated Undo/Redo engine ([ThreeDomainUndoManager]), and
 * the out-of-the-box starter project builder ([ResolveDemoFactory]).
 *
 * Key State & Memory Invariants:
 * 1. JVM Constructor Slot Budget: [ResolveWorkspaceState] groups cohesive sub-states into nested
 *    value containers ([MulticamWorkspaceUi], [AdrSessionUi], [McpRuntimeUi], [ColorPhotoWorkspaceUi])
 *    with read-only delegating getters so the primary constructor strictly stays below the JVM
 *    255-parameter limit (including Kotlin synthetic `$default` bitmask arguments).
 * 2. Cross-Domain Undo Isolation: [ThreeDomainUndoManager] maintains independent history stacks for
 *    `TIMELINE_EDITORIAL`, per-clip `FUSION_COMPOSITING`, and per-clip/per-photo `COLOR_AND_PHOTO`.
 *    When undoing or redoing in one domain, `mergeDomainSlice` splices only that domain's fields
 *    onto the live [ResolveProject] so edits in other domains are never overwritten.
 *
 * [日本語]
 * BookCut Studio の全8ページで購読される単一の不変 UI・ワークスペース状態 ([ResolveWorkspaceState])、
 * 3ドメイン分離型 Undo/Redo 履歴エンジン ([ThreeDomainUndoManager])、および初期スタータープロジェクト
 * 生成ファクトリ ([ResolveDemoFactory]) を定義します。
 *
 * 設計および状態管理上の不変条件:
 * 1. JVM コンストラクタ引数上限の厳守: Kotlin のデフォルト引数用合成コンストラクタを含め JVM の 255 スロット制限を
 *    超えないよう、関連 UI 状態をネストされたデータクラス ([MulticamWorkspaceUi]・[AdrSessionUi]・
 *    [McpRuntimeUi]・[ColorPhotoWorkspaceUi]) に集約し、読み取り専用の委譲プロパティを公開しています。
 * 2. ドメイン分離型スライスマージ: [ThreeDomainUndoManager] は編集 (`TIMELINE_EDITORIAL`)、クリップ単位の
 *    VFX (`FUSION_COMPOSITING`)、およびクリップ/写真単位のカラー (`COLOR_AND_PHOTO`) を独立したスタックで管理し、
 *    `mergeDomainSlice` により対象領域のみを現在の [ResolveProject] へ部分マージします。
 */
package io.github.bookcut.studio.core.state

import io.github.bookcut.studio.core.model.*

// =========================================================================
// Color & Viewer Workspace Mode Enumerations
// カラーページおよびビューア比較・サイジングモード列挙型
// =========================================================================

/**
 * Selects which tier of the 4-level grading hierarchy is currently displayed and edited in the Color Node Graph.
 * カラーノードグラフ上で現在表示・編集対象とする4階層グレーディングスタックのレベルを表します。
 */
enum class ColorNodeStackLevel(val label: String) {
    GROUP_PRE_CLIP("Group Pre-Clip"),
    CLIP("Clip"),
    GROUP_POST_CLIP("Group Post-Clip"),
    TIMELINE("Timeline")
}

/**
 * Controls Qualifier / Power Window matte highlight preview mode in the Color Viewer.
 * カラービューアにおけるクオリファイア / パワーウィンドウのマット・ハイライト表示モード。
 */
enum class HighlightViewMode(val label: String) {
    OFF("Off"),
    COLOR("Highlight"),
    BW_MATTE("Highlight B/W"),
    DIFFERENCE("Difference")
}

/**
 * Wipe geometry and blend mode when comparing the active clip against a Gallery Still or Timeline clip.
 * ギャラリースチルや別タイムラインクリップとのリファレンスワイプ比較形状・合成モード。
 */
enum class ReferenceWipeMode(val label: String) {
    HORIZONTAL("Horizontal"),
    VERTICAL("Vertical"),
    DIAGONAL("Diagonal"),
    MIX("Mix"),
    BOX("Box"),
    DIFFERENCE("Difference")
}

/**
 * Multi-up split-screen comparison source mode in the Color Viewer.
 * カラービューアの分割画面比較モード（オリジナル比較・選択クリップ・バージョン・ギャラリースチル）。
 */
enum class SplitScreenCompareMode(val label: String) {
    OFF("Off"),
    UNGRADED("Selected Clip vs Original"),
    SELECTED_CLIPS("Selected Clips"),
    VERSIONS("Versions"),
    GALLERY_STILLS("Gallery Stills")
}

/**
 * Active coordinate stage targeted by the Color Page Sizing palette.
 * カラーページのサイジングパレットが操作対象とする座標変換ステージ。
 */
enum class SizingPaletteMode(val label: String) {
    EDIT("Edit Sizing"),
    INPUT("Input Sizing"),
    OUTPUT("Output Sizing"),
    NODE("Node Sizing"),
    REFERENCE("Reference Sizing")
}

// =========================================================================
// Nested Sub-Workspace State Containers (Preserving JVM Constructor Budget)
// ネスト化されたサブ UI 状態コンテナ（JVM コンストラクタ引数スロット節約用）
// =========================================================================

/**
 * Multicam angle viewer grid, compound clip modal, and Cut Sync Bin angle state.
 * マルチカムグリッド表示、複合クリップ作成ダイアログ、および Cut ページ Sync Bin のアングル選択状態。
 */
data class MulticamWorkspaceUi(
    val gridLayout: String = "Default", // "Default", "1x2", "2x2", "3x3", "4x4"
    val gridPage: Int = 0,
    val showNewCompoundClipDialog: Boolean = false,
    val activeCutSyncBinAngleIndex: Int = 0
)

/**
 * Fairlight ADR cue recording/rehearsal state, audio bounce/export modals, strip popups, and automation latch sets.
 * Fairlight ADR 録音・リハーサル進行状態、音声バウンス/書き出しモーダル、ストリップ詳細ポップアップ、およびオートメーション状態。
 */
data class AdrSessionUi(
    val isRecording: Boolean = false,
    val countdownStep: Int = 0, // 3, 2, 1, 0
    val streamerProgress: Float = 0f,
    val prerollSeconds: Int = 3,
    val isRehearsing: Boolean = false,
    val deliverSelectedJobIds: Set<String> = emptySet(),
    val userPausedLoudness: Boolean = false,
    val showBounceMixModal: Boolean = false,
    val showExportAudioFilesModal: Boolean = false,
    val activeFairlightDynamicsStripId: String? = null,
    val activeFairlightEqStripId: String? = null,
    val activeFairlightVoiceLevelerStripId: String? = null,
    val touchedAutomationParams: Set<String> = emptySet(),
    val latchedAutomationParams: Set<String> = emptySet()
)

/**
 * Runtime status and HTTP endpoint URL of the embedded Model Context Protocol (MCP) server.
 * 内蔵 Model Context Protocol (MCP) サーバーの稼働状態と待受エンドポイント URL。
 */
data class McpRuntimeUi(
    val running: Boolean = false,
    val endpoint: String = "http://127.0.0.1:11440/mcp"
)

/**
 * Color & Photo workspace auxiliary toggles (Unmix, wipe source, qualifier scope focus, EXIF HUD, ripple grade).
 * カラーおよび写真ページの補助表示フラグ（Unmix、ワイプ参照元、スコープ連携、EXIF HUD、リップルグレード）。
 */
data class ColorPhotoWorkspaceUi(
    val unmixActive: Boolean = false,
    val wipeSourceMode: String = "Gallery", // "Gallery" or "Timeline"
    val wipeTimelineClipId: String? = null,
    val scopesDisplayQualifierFocus: Boolean = true,
    val photoShowExifHud: Boolean = false,
    val rippleNodeChanges: Boolean = false
)

/**
 * Complete immutable workspace state across all 8 BookCut Studio pages, floating utility windows,
 * dual-viewer transport focus, live audio meters, render-cache tracking, and clipboards.
 *
 * NOTE: Never add new primary constructor parameters here (JVM 255-slot synthetic `$default` limit);
 * extend one of the nested sub-state data classes instead.
 *
 * BookCut Studio 全8ページのパネル開閉、モーダル表示、デュアルビューアのフォーカス、ライブ音声メーター、
 * レンダーキャッシュ状態、および各種クリップボードを保持する不変ワークスペース状態です。
 *
 * 注意: JVM の 255 スロット上限を超えないよう、プライマリコンストラクタへ直接パラメータを追加せず、
 * ネストされたサブ状態データクラス側を拡張してください。
 */
data class ResolveWorkspaceState(
    val projects: List<ResolveProject> = listOf(ResolveDemoFactory.createStarterProject()),
    val activeProjectId: String = "proj_starter_1",
    // Default landing page when creating/opening a project is Cut!
    val currentPage: ResolvePage = ResolvePage.CUT,
    val isEdited: Boolean = false,
    val statusBannerMessage: String? = null,

    // Transport & Playback / トランスポート・再生状態
    val isPlaying: Boolean = false,
    val shuttleSpeed: Float = 0f, // 0f stopped, 1f play, -1/-2/-4/-8 J, +1/+2/+4/+8 L
    val loopPlayback: Boolean = true,
    val bypassColorAndFusion: Boolean = false, // Shift+D in Timeline Viewer

    // Global Modals & Floating Utility Windows / グローバルモーダル & フローティングウィンドウ
    val showProjectManager: Boolean = false,
    val showCreateProjectDialog: Boolean = false,
    val showProjectSettings: Boolean = false,
    val showPreferencesDialog: Boolean = false,
    val showKeyboardCustomizationDialog: Boolean = false,
    val showQuickExportDialog: Boolean = false, // Mutates to Photo Quick Export when currentPage == PHOTO!
    val showNewTimelineDialog: Boolean = false,
    val showNewPhotoAlbumDialog: Boolean = false,
    val showClipAttributesDialog: Boolean = false,
    val clipAttributesTargetIds: Set<String> = emptySet(),
    val showModifyMarkerDialog: Boolean = false,
    val editingMarkerFrame: Long? = null,
    val editingMarkerClipId: String? = null,
    val showGoToTimecodeHud: Boolean = false,
    val goToTimecodeInitialBuffer: String = "",
    val showDataBurnInWindow: Boolean = false,
    val showFloatingTimecodeWindow: Boolean = false,
    val timecodeWindowMode: String = "TCR", // TCR, FCR, TCG, FCG
    val showHistoryWindow: Boolean = false,
    val showSceneCutDetectorModal: Boolean = false,
    val sceneCutTargetMediaId: String? = null,
    val showNewMulticamDialog: Boolean = false,
    val showPasteAttributesDialog: Boolean = false,
    val showChangeClipSpeedModal: Boolean = false,
    val showFloatingScopesWindow: Boolean = false,
    val activeTopMenuName: String? = null,
    val undoRevision: Long = 0L,
    val firstUnsavedEditEpochMs: Long? = null,
    val systemPreferences: SystemPreferencesState = SystemPreferencesState(),
    val userPreferences: UserPreferencesState = UserPreferencesState(),
    val activeKeymapPreset: String = "Studio Default",
    val customKeymapOverrides: Map<String, String> = emptyMap(),
    val pendingFpsMismatchMediaId: String? = null,
    val pendingFpsMismatchValue: Double? = null,

    // Selection & Active Bins/Clips / 選択中のビン・メディア・タイムラインクリップ・編集点
    val selectedBinId: String = "master",
    val selectedMediaPoolItemIds: Set<String> = setOf("media_clip_1"),
    val sourceViewerMediaId: String? = "media_clip_1",
    val sourceViewerFrame: Long = 0L,
    val selectedTimelineClipIds: Set<String> = setOf("tl_clip_v1_1", "tl_clip_a1_1"),
    val unlinkedSelectionOverride: Boolean = false,
    val selectedEditPoint: SelectedEditPoint? = null,
    val selectedTimelineGap: SelectedTimelineGap? = null,

    // Page 1: Media Page Panel Toggles / ページ1: Media ページパネル表示
    val mediaShowStorage: Boolean = true,
    val mediaShowCloneTool: Boolean = false,
    val mediaShowAudioMeters: Boolean = true,
    val mediaShowMetadata: Boolean = true,
    val mediaShowInspector: Boolean = false,

    // Page 2: Photo Page Panel & Viewer Toggles / ページ2: Photo ページパネル & ビューア設定
    val photoLeftDrawer: String = "Media Pool", // "Media Pool" or "Effects"
    val photoShowMetadata: Boolean = false,
    val photoShowInspector: Boolean = true,
    val photoViewerMode: String = "Single",     // "Single", "ContactSheet", "SplitCompare"
    val photoShowOnCanvasHud: Boolean = false,
    val photoActiveCanvasTool: String = "Transform", // "Transform", "Crop", "Tone", "Mask"
    val photoInspectorTab: String = "Photo",    // "RAW", "Photo", "Effects", "File"
    val photoScopeType: ScopeViewType = ScopeViewType.HISTOGRAM,

    // Page 3: Cut Page Radio Drawer & Modes / ページ3: Cut ページドロワー & ビューアモード
    val cutLeftDrawer: String = "Media Pool", // "Media Pool", "Sync Bin", "Transitions", "Titles", "Effects", "Keyframes"
    val cutViewerMode: String = "Timeline",   // "Source Clip", "Source Tape", "Timeline"
    val cutLastSourceViewerMode: String = "Source Clip",
    val cutShowMixer: Boolean = false,
    val cutShowInspector: Boolean = false,
    val cutRippleOn: Boolean = true,

    // Page 4: Edit Page Additive & Radio Splits / ページ4: Edit ページパネル分割 & 編集ツール設定
    val editShowMediaPool: Boolean = true,
    val editShowEffects: Boolean = true,
    val editShowIndex: Boolean = false, // Radio replacement for Effects in lower-left
    val editShowSoundLibrary: Boolean = false,
    val editShowMixer: Boolean = true,
    val editShowMetadata: Boolean = false,
    val editShowInspector: Boolean = true,
    val editToolMode: EditToolMode = EditToolMode.SELECTION,
    val editSnappingEnabled: Boolean = true,
    val editLinkedSelection: Boolean = true,
    val editPositionLock: Boolean = false,
    val editTimelineZoom: Float = 1.0f, // px-per-frame multiplier
    val editInspectorTab: String = "Video", // "Video", "Audio", "Effects", "Transition", "Image", "File"
    val editDimAudio: Boolean = false,
    val multicamSwitchMode: MediaDragInsertMode = MediaDragInsertMode.VIDEO_ONLY,
    val multicamUi: MulticamWorkspaceUi = MulticamWorkspaceUi(),
    val fairlightTimelineZoom: Float = 1.15f,
    val showSaveProjectAsDialog: Boolean = false,

    // Page 5: Fusion Page Splits / ページ5: Fusion ページパネル表示
    val fusionShowMediaPool: Boolean = false,
    val fusionShowEffects: Boolean = false,
    val fusionShowClips: Boolean = false,
    val fusionShowNodes: Boolean = true,
    val fusionShowSpline: Boolean = false,
    val fusionShowKeyframes: Boolean = false,
    val fusionShowMetadata: Boolean = false,
    val fusionShowInspector: Boolean = true,

    // Page 6: Color Page Palettes & Modes / ページ6: Color ページパレット・スコープ・ワイプ設定
    val colorShowGallery: Boolean = true,
    val colorShowLuts: Boolean = false,
    val colorShowMediaPool: Boolean = false,
    val colorShowClips: Boolean = true,
    val colorShowTimeline: Boolean = true,
    val colorShowNodes: Boolean = true,
    val colorShowEffects: Boolean = false,
    val colorShowLightbox: Boolean = false,
    val colorLeftPaletteTab: String = "Wheels", // "RAW", "Match", "Wheels", "Bars", "Log", "HDR", "RGBMixer", "Motion"
    // 10 Center Palette tabs
    val colorCenterPaletteTab: String = "Curves", // "Curves", "ColorSlice", "Warper", "Qualifier", "Window", "Tracker", "Blur", "Key", "Sizing", "3D"
    val colorRightPanelTab: String = "Scopes", // "Keyframes", "Scopes", "Info"
    val colorScopeType: ScopeViewType = ScopeViewType.PARADE,
    val colorSplitScreenWipe: Boolean = false,
    val colorHighlightMattePreview: Boolean = false,
    val colorNodeStackLevel: ColorNodeStackLevel = ColorNodeStackLevel.CLIP,
    val colorHighlightMode: HighlightViewMode = HighlightViewMode.OFF,
    val colorReferenceWipeActive: Boolean = false,
    val colorReferenceWipeMode: ReferenceWipeMode = ReferenceWipeMode.HORIZONTAL,
    val colorReferenceWipePosition: Float = 0.5f,
    val colorReferenceWipeInvert: Boolean = false,
    val colorReferenceStillId: String? = null,
    val colorReferenceSizing: ColorSizingSpec = ColorSizingSpec(),
    val colorSplitScreenMode: SplitScreenCompareMode = SplitScreenCompareMode.OFF,
    val colorSizingMode: SizingPaletteMode = SizingPaletteMode.EDIT,
    val colorPrinterLightsHotkeysEnabled: Boolean = false,
    val colorPrinterLightStepScale: Float = 1.0f, // 1.0 = Full, 0.5 = Half, 0.25 = Quarter
    val colorWaveformColorize: Boolean = true,
    val colorVectorscope2xZoom: Boolean = false,
    val colorCieGamutOverlay: ResolveColorSpace = ResolveColorSpace.REC_709,
    val colorQualifierPickerMode: String = "Select", // "Select", "Add", "Subtract", "WhiteBalance", "BlackPoint", "WhitePoint"

    // Page 7: Fairlight Page Panels / ページ7: Fairlight ページパネル & ラウドネス計測値
    val fairlightShowMediaPool: Boolean = false,
    val fairlightShowEffects: Boolean = false,
    val fairlightShowIndex: Boolean = false,
    val fairlightShowSoundLibrary: Boolean = false,
    val fairlightShowAdr: Boolean = false,
    val fairlightShowMixer: Boolean = true,
    val fairlightShowMetersBridge: Boolean = true, // Collapsing hides top bridge + floating video viewer!
    val fairlightShowInspector: Boolean = false,
    val loudnessReading: LoudnessMeterReading = LoudnessMeterReading(),

    // Page 8: Deliver Page Panels / ページ8: Deliver ページパネル & タブ状態
    val deliverShowRenderSettings: Boolean = true,
    val deliverShowClips: Boolean = false,
    val deliverShowRenderQueue: Boolean = true,
    val deliverActiveTab: String = "Video", // "Video", "Audio", "File"

    // Dual-Viewer Focus, Source Patching, Live Audio Metering, Drag-Drop & Custom Assets
    // デュアルビューア・ソースパッチ・ライブ音声メーター・レンダーキャッシュ・クリップボード
    val activeEditViewer: String = "Timeline", // "Source" or "Timeline"
    val editSourceViewerMode: String = "Clip", // "Clip", "Audio", "Multicam", "SourceTape"
    val patchedVideoTrackIndex: Int = 1,
    val patchedAudioTrackIndex: Int = 1,
    val activeDragPayload: ResolveDragPayload? = null,
    val liveAudioLeftDb: Float = -60f,
    val liveAudioRightDb: Float = -60f,
    val liveTrackPeaksDb: Map<Int, Pair<Float, Float>> = emptyMap(),
    val liveGainReductionDb: Map<String, Float> = emptyMap(),
    val liveEqSpectrumBinsDb: FloatArray? = null,
    val lastExportedUriOrPath: String? = null,
    val customStorageFolders: List<String> = emptyList(),
    val customLutNames: List<String> = emptyList(),
    val colorQualifierEyedropperActive: Boolean = false,
    val colorShowPowerWindowOverlay: Boolean = true,
    val colorViewerOverlayMode: String = "Window", // Window, Qualifier, Tracker, MagicMask, OpenFX, ColorChart
    val colorShowPickerRgbOverlay: Boolean = false,
    val colorScopesLayoutCount: Int = 1, // 1, 2, 4
    val colorScopeQuadrantTypes: List<ScopeViewType> = listOf(
        ScopeViewType.PARADE,
        ScopeViewType.WAVEFORM,
        ScopeViewType.VECTORSCOPE,
        ScopeViewType.HISTOGRAM
    ),
    val colorScopeExtents: Boolean = false,
    val colorScopeLowPassFilter: Boolean = false,
    val viewerHoveredRgb: Triple<Float, Float, Float>? = null,
    val viewerHoveredCoord: Pair<Float, Float>? = null,
    val safeAreaEnabled: Boolean = false,
    val showActionSafe: Boolean = true,
    val showTitleSafe: Boolean = true,
    val showCenterCrosshair: Boolean = false,
    val safeAreaAspectOverlay: Float = 0f,
    val viewerCinemaMode: Boolean = false,
    val showPowerBins: Boolean = true,
    val showPageNavigation: Boolean = true,
    val pageNavIconsAndLabels: Boolean = true,
    val visiblePages: Set<ResolvePage> = ResolvePage.entries.toSet(),
    val cutSourceTapeFrame: Long = 0L,
    val cutFastReviewActive: Boolean = false,
    val previousEditTimelineZoom: Float? = null,
    val fairlightAutomationEnabled: Boolean = false,
    val fairlightAutomationMode: String = "Off", // Off, Read, Touch, Latch, Trim
    val fairlightControlRoomVolumeDb: Float = 0f,
    val fairlightControlRoomMuted: Boolean = false,
    val fairlightMonoFolddown: Boolean = false,
    val fairlightFloatingVideoViewer: Boolean = false,
    val adrSessionUi: AdrSessionUi = AdrSessionUi(),
    val powerGradeStills: List<GalleryStill> = emptyList(),
    val powerBinItems: List<MediaPoolItem> = emptyList(),
    val clipboardTimelineClips: List<TimelineClip> = emptyList(),
    val clipboardGradeNodeGraph: ColorNodeGraph? = null,
    val clipboardPhotoVersion: PhotoGradeVersion? = null,
    val fairlightActiveTool: String = "Pointer", // "Pointer", "Range", "Edit", "Blade", "Pencil"
    val fairlightRangeSelection: FairlightTimeRange? = null,
    val clipboardPhotoRawExt: String = "",
    val photoViewerZoom: Float = 1.0f,
    val photoViewerPanX: Float = 0f,
    val photoViewerPanY: Float = 0f,
    val viewerZoomPreset: String = "Fit", // "Fit", "25%", "50%", "100%", "200%", "400%"
    val viewerZoomResetSignal: Long = 0L,
    val selectionFollowsPlayhead: Boolean = false,
    val timelineStackBreadcrumbs: List<String> = emptyList(),
    val showFusionToolSelectPopup: Boolean = false,
    val activeFairlightFxModalKey: String? = null,
    val activeFairlightPannerStripId: String? = null,
    val timelinePlaybackResolution: TimelinePlaybackResolution = TimelinePlaybackResolution.FULL,
    val useOptimizedMediaIfAvailable: Boolean = true,
    val renderCacheRevision: Long = 0L,
    val renderedCacheFramesByClipId: Map<String, Set<Long>> = emptyMap(),
    val viewerOverlayToolMode: String = "Off", // Off, Transform, Crop, DynamicZoom, FusionOverlay, PowerWindow, Qualifier, Annotations
    val showAudioWaveforms: Boolean = true,
    val timelineThumbnailMode: String = "Film", // Film, HeadTail, Head, Off
    val fusionShowGrid: Boolean = true,
    val viewerFullPageMode: Boolean = false,
    val viewerEnhancedMode: Boolean = false,
    val newTimelineUseSelectedClips: Boolean = false,
    val projectManagerFolders: List<String> = listOf("Projects", "Commercials", "Archive"),
    val clipboardMediaPoolItems: List<MediaPoolItem> = emptyList(),
    val clipboardFusionNodes: List<FusionNode> = emptyList(),
    val clipboardFairlightStrip: FairlightChannelStrip? = null,
    val favoriteEffectIds: Set<String> = emptySet(),
    val standardVideoTransitionType: String = "Cross Dissolve",
    val standardAudioTransitionType: String = "Cross Fade 0 dB",
    val pendingResolutionMismatchMediaId: String? = null,

    // AI, MCP, Silence, Subtitles, Inspector Presets, OGraf & Workshop State
    // AI・MCP・無音削除・自動字幕・インスペクタプリセット・OGraf & Workshop 状態
    val showExtrasDownloadManagerDialog: Boolean = false,
    val showSetupAiAssistantsDialog: Boolean = false,
    val showScriptingConsoleWindow: Boolean = false,
    val showRippleDeleteSilenceModal: Boolean = false,
    val showCreateSubtitlesFromAudioModal: Boolean = false,
    val showAudioTranscriptionModal: Boolean = false,
    val transcriptionTargetMediaId: String? = null,
    val showChangeClipDurationModal: Boolean = false,
    val showNormalizeAudioModalGlobal: Boolean = false,
    val showPackageManagerModal: Boolean = false,
    val showMotionGraphicsWorkshopModal: Boolean = false,
    val editingWorkshopTemplateId: String? = null,
    val showCreateMacroModal: Boolean = false,
    val extrasPackages: List<ExtrasPackageInfo> = ExtrasPackageInfo.defaultResolve212Catalog(),
    val consoleLogEntries: List<ScriptingConsoleLogEntry> = emptyList(),
    val inspectorPresets: List<InspectorPreset> = emptyList(),
    val installedTemplatePackages: List<InstalledTemplatePackage> = emptyList(),
    val mcpRuntimeUi: McpRuntimeUi = McpRuntimeUi(),
    val colorPhotoUi: ColorPhotoWorkspaceUi = ColorPhotoWorkspaceUi(),

    // Guard for hardware single-key shortcuts / テキスト入力フォーカス中の単一キーショートカット抑止フラグ
    val isTextFieldFocused: Boolean = false
) {
    // -------------------------------------------------------------------------
    // Flat Delegating Getters for Nested Sub-Workspace Containers
    // ネスト化されたサブ状態コンテナへのフラットな読み取り専用委譲プロパティ
    // -------------------------------------------------------------------------
    val multicamGridLayout: String get() = multicamUi.gridLayout
    val multicamGridPage: Int get() = multicamUi.gridPage
    val showNewCompoundClipDialog: Boolean get() = multicamUi.showNewCompoundClipDialog
    val activeCutSyncBinAngleIndex: Int get() = multicamUi.activeCutSyncBinAngleIndex

    val isAdrRecording: Boolean get() = adrSessionUi.isRecording
    val adrCountdownStep: Int get() = adrSessionUi.countdownStep
    val adrStreamerProgress: Float get() = adrSessionUi.streamerProgress
    val adrPrerollSeconds: Int get() = adrSessionUi.prerollSeconds
    val isAdrRehearsing: Boolean get() = adrSessionUi.isRehearsing
    val deliverSelectedJobIds: Set<String> get() = adrSessionUi.deliverSelectedJobIds
    val userPausedLoudness: Boolean get() = adrSessionUi.userPausedLoudness
    val showBounceMixModal: Boolean get() = adrSessionUi.showBounceMixModal
    val showExportAudioFilesModal: Boolean get() = adrSessionUi.showExportAudioFilesModal
    val activeFairlightDynamicsStripId: String? get() = adrSessionUi.activeFairlightDynamicsStripId
    val activeFairlightEqStripId: String? get() = adrSessionUi.activeFairlightEqStripId
    val activeFairlightVoiceLevelerStripId: String? get() = adrSessionUi.activeFairlightVoiceLevelerStripId

    val mcpServerRunning: Boolean get() = mcpRuntimeUi.running
    val mcpServerEndpoint: String get() = mcpRuntimeUi.endpoint

    val colorUnmixActive: Boolean get() = colorPhotoUi.unmixActive
    val colorWipeSourceMode: String get() = colorPhotoUi.wipeSourceMode
    val colorWipeTimelineClipId: String? get() = colorPhotoUi.wipeTimelineClipId
    val colorScopesDisplayQualifierFocus: Boolean get() = colorPhotoUi.scopesDisplayQualifierFocus
    val photoShowExifHud: Boolean get() = colorPhotoUi.photoShowExifHud
    val colorRippleNodeChanges: Boolean get() = colorPhotoUi.rippleNodeChanges

    /**
     * Resolves the currently active [ResolveProject] from [projects], falling back to the first
     * available project or a fresh starter project so callers never encounter a null project.
     *
     * [projects] リストから現在アクティブな [ResolveProject] を解決します（該当なし時は先頭またはスターターにフォールバック）。
     */
    val activeProject: ResolveProject
        get() = projects.firstOrNull { it.id == activeProjectId }
            ?: projects.firstOrNull()
            ?: ResolveDemoFactory.createStarterProject()

    /**
     * True when transport, shuttle, In/Out marks, and frame-step commands should target the
     * Source Viewer (or Cut Source Tape) rather than the active Timeline playhead.
     *
     * トランスポート操作やイン/アウト点打刻の対象がタイムラインではなくソースビューア（または Source Tape）である場合に `true`。
     */
    val isSourceViewerFocused: Boolean
        get() = currentPage == ResolvePage.MEDIA ||
            (currentPage == ResolvePage.CUT && cutLeftDrawer != "Sync Bin" && (cutViewerMode == "Source Clip" || cutViewerMode == "Source Tape")) ||
            (currentPage == ResolvePage.EDIT && activeEditViewer == "Source" && editSourceViewerMode != "Multicam")

    /**
     * Returns true if any top-bar menu, modal dialog, floating tool popup, or mismatch prompt is open,
     * used by hardware keyboard routing (`Escape` dismissal and single-key shortcut gating).
     *
     * トップメニュー・モーダルダイアログ・ポップアップのいずれかが開いているかを判定します（`Escape` キー閉鎖やショートカット制御に使用）。
     */
    fun hasAnyOpenModalOrMenu(): Boolean =
        activeTopMenuName != null ||
            showProjectManager ||
            showCreateProjectDialog ||
            showSaveProjectAsDialog ||
            showProjectSettings ||
            showPreferencesDialog ||
            showKeyboardCustomizationDialog ||
            showQuickExportDialog ||
            showNewTimelineDialog ||
            showNewPhotoAlbumDialog ||
            showClipAttributesDialog ||
            showModifyMarkerDialog ||
            showGoToTimecodeHud ||
            showDataBurnInWindow ||
            showHistoryWindow ||
            showSceneCutDetectorModal ||
            showNewMulticamDialog ||
            showNewCompoundClipDialog ||
            showPasteAttributesDialog ||
            showChangeClipSpeedModal ||
            showExtrasDownloadManagerDialog ||
            showSetupAiAssistantsDialog ||
            showRippleDeleteSilenceModal ||
            showCreateSubtitlesFromAudioModal ||
            showAudioTranscriptionModal ||
            showChangeClipDurationModal ||
            showNormalizeAudioModalGlobal ||
            showPackageManagerModal ||
            showMotionGraphicsWorkshopModal ||
            showCreateMacroModal ||
            showFusionToolSelectPopup ||
            showBounceMixModal ||
            showExportAudioFilesModal ||
            activeFairlightFxModalKey != null ||
            activeFairlightPannerStripId != null ||
            activeFairlightDynamicsStripId != null ||
            activeFairlightEqStripId != null ||
            activeFairlightVoiceLevelerStripId != null ||
            pendingFpsMismatchMediaId != null ||
            pendingResolutionMismatchMediaId != null
}

/**
 * Chronological entry exposed to `Edit > History` and the floating History Window.
 * `Edit > History` サブメニューおよび History ウィンドウに表示される時系列履歴アイテム。
 */
data class UndoHistoryItem(
    val index: Int,
    val actionLabel: String,
    val timestampMs: Long
)

/**
 * 3 independent Undo/Redo domains per project, cleared only on project switch/close,
 * WITH Per-Clip isolation on VFX & Color/Photo AND full linear History Window support:
 * 1) `TIMELINE_EDITORIAL` (Media + Cut + Edit + Audio unified stack)
 * 2) `FUSION_COMPOSITING` (Per-Clip VFX composition stacks!)
 * 3) `COLOR_AND_PHOTO` (Per-Clip Color & Per-Photo stacks!)
 *
 * プロジェクトごとに独立した3つの Undo/Redo ドメインを管理する履歴エンジンです（プロジェクト切替・終了時のみクリア）。
 * 1) `TIMELINE_EDITORIAL`（Media・Cut・Edit・Fairlight 共通のタイムライン編集スタック）
 * 2) `FUSION_COMPOSITING`（クリップ単位で分離された VFX コンポジション履歴スタック）
 * 3) `COLOR_AND_PHOTO`（クリップ単位のカラーノードグラフ & 写真単位の現像履歴スタック）
 */
class ThreeDomainUndoManager(private val maxDepth: Int = 64) {
    private data class SnapshotEntry(
        val actionLabel: String,
        val timestampMs: Long,
        val beforeProject: ResolveProject,
        val afterProject: ResolveProject? = null,
        val targetClipOrMediaId: String? = null
    )

    private class ScopedStack {
        val undoStack = ArrayDeque<SnapshotEntry>()
        val redoStack = ArrayDeque<SnapshotEntry>()
    }

    private val stacks = HashMap<String, ScopedStack>()

    private fun stackKey(domain: UndoStackDomain, scopeId: String?): String = when (domain) {
        UndoStackDomain.TIMELINE_EDITORIAL -> "EDITORIAL"
        UndoStackDomain.FUSION_COMPOSITING -> "FUSION:${scopeId?.takeIf { it.isNotBlank() } ?: "global"}"
        UndoStackDomain.COLOR_AND_PHOTO -> "COLOR:${scopeId?.takeIf { it.isNotBlank() } ?: "global"}"
    }

    private fun getStack(domain: UndoStackDomain, scopeId: String?): ScopedStack =
        stacks.getOrPut(stackKey(domain, scopeId)) { ScopedStack() }

    /**
     * Pushes a new Undo snapshot into the scoped stack for [domain], evicting the oldest entry
     * past [maxDepth] and clearing any branched Redo tail.
     *
     * 指定された [domain] と [scopeId] のスタックへ変更前スナップショットを追加し、Redo スタックをクリアします。
     */
    fun recordSnapshot(
        domain: UndoStackDomain,
        beforeMutation: ResolveProject,
        actionLabel: String = "Edit Action",
        scopeId: String? = null,
        afterMutation: ResolveProject? = null
    ) {
        val st = getStack(domain, scopeId)
        if (st.undoStack.size >= maxDepth) st.undoStack.removeFirst()
        st.undoStack.addLast(
            SnapshotEntry(
                actionLabel = actionLabel.ifBlank { "Edit Action" },
                timestampMs = System.currentTimeMillis(),
                beforeProject = beforeMutation,
                afterProject = afterMutation,
                targetClipOrMediaId = scopeId
            )
        )
        st.redoStack.clear()
    }

    fun canUndo(domain: UndoStackDomain, scopeId: String? = null): Boolean =
        getStack(domain, scopeId).undoStack.isNotEmpty()

    fun canRedo(domain: UndoStackDomain, scopeId: String? = null): Boolean =
        getStack(domain, scopeId).redoStack.isNotEmpty()

    fun peekUndoLabel(domain: UndoStackDomain, scopeId: String? = null): String? =
        getStack(domain, scopeId).undoStack.lastOrNull()?.actionLabel

    fun peekRedoLabel(domain: UndoStackDomain, scopeId: String? = null): String? =
        getStack(domain, scopeId).redoStack.lastOrNull()?.actionLabel

    /**
     * Returns `(chronologicalEntriesOldestFirst, appliedCursor)` where `appliedCursor == undoStack.size - 1`
     * (`-1` means all actions undone to initial state).
     * - `Edit > History` submenu displays `entries.takeLast(20).reversed()` (most recent at TOP).
     * - `History Window` displays `entries` directly (most recent at BOTTOM).
     *
     * 古い順の全履歴リストと現在適用されているカーソル位置 (`undoStack.size - 1`、初期状態は `-1`) を返します。
     */
    fun getHistory(domain: UndoStackDomain, scopeId: String? = null): Pair<List<UndoHistoryItem>, Int> {
        val st = getStack(domain, scopeId)
        val applied = st.undoStack.toList()
        val undone = st.redoStack.toList().reversed()
        val combined = ArrayList<UndoHistoryItem>(applied.size + undone.size)
        applied.forEachIndexed { idx, e ->
            combined.add(UndoHistoryItem(index = idx, actionLabel = e.actionLabel, timestampMs = e.timestampMs))
        }
        undone.forEachIndexed { idx, e ->
            combined.add(UndoHistoryItem(index = applied.size + idx, actionLabel = e.actionLabel, timestampMs = e.timestampMs))
        }
        return combined to (applied.size - 1)
    }

    /**
     * Steps backward or forward along the scoped Undo/Redo chain until `undoStack.size - 1 == targetCursor`.
     * 指定カーソル位置に到達するまで対象スコープの Undo または Redo を順次適用します。
     */
    fun jumpToCursor(
        domain: UndoStackDomain,
        scopeId: String?,
        targetCursor: Int,
        current: ResolveProject
    ): ResolveProject {
        var working = current
        val st = getStack(domain, scopeId)
        val clampedTarget = targetCursor.coerceIn(-1, st.undoStack.size + st.redoStack.size - 1)
        while (st.undoStack.size - 1 > clampedTarget && st.undoStack.isNotEmpty()) {
            working = undo(domain, working, scopeId) ?: break
        }
        while (st.undoStack.size - 1 < clampedTarget && st.redoStack.isNotEmpty()) {
            working = redo(domain, working, scopeId) ?: break
        }
        return working
    }

    fun undo(domain: UndoStackDomain, current: ResolveProject, scopeId: String? = null): ResolveProject? {
        val st = getStack(domain, scopeId)
        if (st.undoStack.isEmpty()) return null
        val entry = st.undoStack.removeLast()
        st.redoStack.addLast(entry.copy(afterProject = current))
        return mergeDomainSlice(domain, targetBase = current, domainSnapshot = entry.beforeProject, scopeId = entry.targetClipOrMediaId ?: scopeId)
    }

    fun redo(domain: UndoStackDomain, current: ResolveProject, scopeId: String? = null): ResolveProject? {
        val st = getStack(domain, scopeId)
        if (st.redoStack.isEmpty()) return null
        val entry = st.redoStack.removeLast()
        val snap = entry.afterProject ?: return null
        st.undoStack.addLast(entry.copy(beforeProject = current))
        return mergeDomainSlice(domain, targetBase = current, domainSnapshot = snap, scopeId = entry.targetClipOrMediaId ?: scopeId)
    }

    fun exportEditorialActionLabels(): List<String> =
        getStack(UndoStackDomain.TIMELINE_EDITORIAL, null).undoStack.map { it.actionLabel }

    fun purgeAll() {
        stacks.clear()
    }

    /**
     * Ensures undoing inside Fusion ONLY reverts that clip's Fusion composition, undoing inside Color/Photo
     * ONLY reverts that clip's/photo's Color Node Graph & Grade without touching other clips, and undoing
     * inside Edit/Cut/Media/Fairlight reverts editorial, media pool, & Fairlight mixer changes cleanly!
     *
     * ドメインおよびスコープに応じた部分スライスマージを実行します:
     * - Fusion ドメイン: 対象クリップの `fusionComposition` のみを復元し、タイムライン構造やカラーグレードを維持。
     * - Color/Photo ドメイン: 対象クリップ/写真のノードグラフ・バージョン・アルバム状態のみを復元。
     * - Editorial ドメイン: タイムライン・メディアプール・Fairlight 構成を復元しつつ、生存クリップ上の最新 VFX/カラー状態を保持。
     */
    private fun mergeDomainSlice(
        domain: UndoStackDomain,
        targetBase: ResolveProject,
        domainSnapshot: ResolveProject,
        scopeId: String?
    ): ResolveProject = when (domain) {
        UndoStackDomain.FUSION_COMPOSITING -> {
            val snapCompsByClip = domainSnapshot.timelines
                .flatMap { it.clips }
                .associate { it.id to it.fusionComposition }
            val scopedClipId = scopeId?.removePrefix("clip:")?.takeIf { it.isNotBlank() && it != "global" }
            targetBase.copy(
                timelines = targetBase.timelines.map { tl ->
                    tl.copy(
                        clips = tl.clips.map { clip ->
                            if (scopedClipId != null && clip.id != scopedClipId) {
                                clip
                            } else {
                                snapCompsByClip[clip.id]?.let { clip.copy(fusionComposition = it) } ?: clip
                            }
                        }
                    )
                }
            )
        }
        UndoStackDomain.COLOR_AND_PHOTO -> {
            val snapClipsById = domainSnapshot.timelines
                .flatMap { it.clips }
                .associateBy { it.id }
            val snapPhotoMedia = domainSnapshot.mediaPool.associateBy { it.id }
            val scopedPhotoId = scopeId?.takeIf { it.startsWith("photo:") }?.removePrefix("photo:")
            val scopedClipId = scopeId
                ?.takeIf { it.isNotBlank() && it != "global" && !it.startsWith("photo:") && !it.startsWith("timeline:") }
                ?.removePrefix("clip:")
            targetBase.copy(
                photoAlbums = domainSnapshot.photoAlbums,
                activePhotoAlbumId = domainSnapshot.activePhotoAlbumId,
                galleryStills = domainSnapshot.galleryStills,
                colorGroups = domainSnapshot.colorGroups,
                colorMemories = domainSnapshot.colorMemories,
                sharedNodes = domainSnapshot.sharedNodes,
                mediaPool = targetBase.mediaPool.map { item ->
                    val snapItem = snapPhotoMedia[item.id]
                    if (snapItem != null && (scopedPhotoId == null || item.id == scopedPhotoId)) {
                        item.copy(
                            photoRatingStars = snapItem.photoRatingStars,
                            photoCullState = snapItem.photoCullState,
                            activePhotoVersionIndex = snapItem.activePhotoVersionIndex,
                            photoVersions = snapItem.photoVersions,
                            remoteColorNodeGraph = snapItem.remoteColorNodeGraph,
                            inputColorSpace = snapItem.inputColorSpace,
                            inputGamma = snapItem.inputGamma
                        )
                    } else item
                },
                timelines = targetBase.timelines.map { tl ->
                    val snapTl = domainSnapshot.timelines.firstOrNull { it.id == tl.id }
                    tl.copy(
                        timelineNodeGraph = if (scopedClipId == null && scopedPhotoId == null) {
                            snapTl?.timelineNodeGraph ?: tl.timelineNodeGraph
                        } else tl.timelineNodeGraph,
                        outputSizing = snapTl?.outputSizing ?: tl.outputSizing,
                        outputBlankingRatio = snapTl?.outputBlankingRatio ?: tl.outputBlankingRatio,
                        clips = tl.clips.map { clip ->
                            val snapClip = snapClipsById[clip.id]
                            if (snapClip != null && (scopedClipId == null || clip.id == scopedClipId)) {
                                clip.copy(
                                    colorNodeGraph = snapClip.colorNodeGraph,
                                    inputSizing = snapClip.inputSizing,
                                    colorGroupId = snapClip.colorGroupId,
                                    gradeVersionNames = snapClip.gradeVersionNames,
                                    extraGradeVersions = snapClip.extraGradeVersions,
                                    activeGradeVersionName = snapClip.activeGradeVersionName,
                                    useRemoteGrades = snapClip.useRemoteGrades,
                                    colorKeyframes = snapClip.colorKeyframes
                                )
                            } else clip
                        }
                    )
                }
            )
        }
        UndoStackDomain.TIMELINE_EDITORIAL -> {
            // Preserve current Fusion compositions & Color grades on surviving clips!
            val currentClipsById = targetBase.timelines.flatMap { it.clips }.associateBy { it.id }
            val currentPhotoByMedia = targetBase.mediaPool.associateBy { it.id }
            val currentTimelinesById = targetBase.timelines.associateBy { it.id }
            domainSnapshot.copy(
                photoAlbums = targetBase.photoAlbums,
                activePhotoAlbumId = targetBase.activePhotoAlbumId,
                galleryStills = targetBase.galleryStills,
                colorGroups = targetBase.colorGroups,
                colorMemories = targetBase.colorMemories,
                sharedNodes = targetBase.sharedNodes,
                mediaPool = domainSnapshot.mediaPool.map { item ->
                    val cur = currentPhotoByMedia[item.id]
                    if (cur != null) {
                        item.copy(
                            photoRatingStars = cur.photoRatingStars,
                            photoCullState = cur.photoCullState,
                            activePhotoVersionIndex = cur.activePhotoVersionIndex,
                            photoVersions = cur.photoVersions,
                            remoteColorNodeGraph = cur.remoteColorNodeGraph,
                            inputColorSpace = cur.inputColorSpace,
                            inputGamma = cur.inputGamma
                        )
                    } else item
                },
                timelines = domainSnapshot.timelines.map { tl ->
                    val curTl = currentTimelinesById[tl.id]
                    tl.copy(
                        timelineNodeGraph = curTl?.timelineNodeGraph ?: tl.timelineNodeGraph,
                        outputSizing = curTl?.outputSizing ?: tl.outputSizing,
                        outputBlankingRatio = curTl?.outputBlankingRatio ?: tl.outputBlankingRatio,
                        clips = tl.clips.map { clip ->
                            val curClip = currentClipsById[clip.id]
                            if (curClip != null) {
                                clip.copy(
                                    fusionComposition = curClip.fusionComposition,
                                    colorNodeGraph = curClip.colorNodeGraph,
                                    inputSizing = curClip.inputSizing,
                                    colorGroupId = curClip.colorGroupId,
                                    gradeVersionNames = curClip.gradeVersionNames,
                                    extraGradeVersions = curClip.extraGradeVersions,
                                    activeGradeVersionName = curClip.activeGradeVersionName,
                                    useRemoteGrades = curClip.useRemoteGrades,
                                    colorKeyframes = curClip.colorKeyframes
                                )
                            } else clip
                        }
                    )
                }
            )
        }
    }
}

/**
 * Creates a rich, ready-to-edit starter project ("New Project 1") (`sample_clip_1.mp4`,
 * `sample_clip_2.mp4`, `sample_photo.dng`, `sample_photo_2.jpg`, `Photo Album 1`, `Timeline 1`,
 * `Audio 1` + `Bus 1` mixer strips) so every page works out-of-the-box!
 *
 * 初回起動時から全8ページの機能（映像クリップ・RAW/JPEG 写真・写真アルバム・タイムライン・字幕・
 * Fairlight トラック/バス・ADR キュー）を即座に操作できる初期スタータープロジェクトを生成します。
 */
object ResolveDemoFactory {
    fun createStarterProject(name: String = "New Project 1", id: String = "proj_starter_1"): ResolveProject {
        val clip1 = MediaPoolItem(
            id = "media_clip_1",
            name = "sample_clip_1.mp4",
            type = MediaItemType.VIDEO,
            width = 1920,
            height = 1080,
            fps = 24.0,
            durationFrames = 240L,
            proceduralPatternId = "cinema_gradient_shapes"
        )
        val clip2 = MediaPoolItem(
            id = "media_clip_2",
            name = "sample_clip_2.mp4",
            type = MediaItemType.VIDEO,
            width = 1920,
            height = 1080,
            fps = 24.0,
            durationFrames = 192L,
            proceduralPatternId = "smpte_color_bars"
        )
        val photo1 = MediaPoolItem(
            id = "media_photo_1",
            name = "sample_photo.dng",
            type = MediaItemType.RAW_PHOTO,
            width = 3840,
            height = 2560,
            fps = 24.0,
            durationFrames = 120L,
            videoCodec = "CinemaDNG RAW 12-bit",
            bitDepth = 12,
            photoRatingStars = 5,
            photoCullState = PhotoCullState.PICK,
            proceduralPatternId = "colorchecker_horizon_sunset",
            exif = ExifPhotoMetadata(
                cameraMakeModel = "Cinema Camera 6K",
                lensModel = "35mm T1.5 Cine",
                iso = 400,
                shutterSpeed = "1/100s",
                aperture = "f/2.0",
                whiteBalanceKelvin = 5600,
                focalLengthMm = 35
            )
        )
        val photo2 = MediaPoolItem(
            id = "media_photo_2",
            name = "sample_photo_2.jpg",
            type = MediaItemType.STILL_IMAGE,
            width = 1920,
            height = 1280,
            fps = 24.0,
            durationFrames = 120L,
            videoCodec = "JPEG",
            bitDepth = 8,
            photoRatingStars = 4,
            photoCullState = PhotoCullState.PICK,
            proceduralPatternId = "colorchecker_twilight",
            exif = ExifPhotoMetadata(
                cameraMakeModel = "Mirrorless 60MP Camera",
                lensModel = "24-70mm f/2.8 Zoom",
                iso = 200,
                shutterSpeed = "1/250s",
                aperture = "f/4.0",
                whiteBalanceKelvin = 5200,
                focalLengthMm = 50
            )
        )
        val albumContainer = MediaPoolItem(
            id = "media_album_1",
            name = "Photo Album 1",
            type = MediaItemType.PHOTO_ALBUM,
            width = 3840,
            height = 2560,
            durationFrames = 2L,
            videoCodec = "Photo Album",
            linkedPhotoAlbumId = "album_1"
        )
        val timelineContainer = MediaPoolItem(
            id = "media_timeline_1",
            name = "Timeline 1",
            type = MediaItemType.TIMELINE,
            width = 1920,
            height = 1080,
            fps = 24.0,
            durationFrames = 216L,
            videoCodec = "Timeline",
            linkedTimelineId = "timeline_1"
        )

        val photoAlbum = PhotoAlbum(
            id = "album_1",
            name = "Photo Album 1",
            photoMediaIds = listOf(photo1.id, photo2.id),
            selectedPhotoMediaId = photo1.id
        )

        val tlClipV1 = TimelineClip(
            id = "tl_clip_v1_1",
            mediaPoolItemId = clip1.id,
            name = clip1.name,
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 120L,
            sourceStartFrame = 0L,
            sourceMaxFrames = 240L,
            linkedClipId = "tl_clip_a1_1"
        )
        val tlClipA1 = TimelineClip(
            id = "tl_clip_a1_1",
            mediaPoolItemId = clip1.id,
            name = clip1.name,
            trackType = TrackType.AUDIO,
            trackIndex = 1,
            recordStartFrame = 0L,
            durationFrames = 120L,
            sourceStartFrame = 0L,
            sourceMaxFrames = 240L,
            linkedClipId = "tl_clip_v1_1"
        )
        val tlClipV2 = TimelineClip(
            id = "tl_clip_v1_2",
            mediaPoolItemId = clip2.id,
            name = clip2.name,
            trackType = TrackType.VIDEO,
            trackIndex = 1,
            recordStartFrame = 120L,
            durationFrames = 96L,
            sourceStartFrame = 24L,
            sourceMaxFrames = 192L,
            linkedClipId = "tl_clip_a1_2",
            startTransition = TransitionSpec(type = "Cross Dissolve", durationFrames = 12L)
        )
        val tlClipA2 = TimelineClip(
            id = "tl_clip_a1_2",
            mediaPoolItemId = clip2.id,
            name = clip2.name,
            trackType = TrackType.AUDIO,
            trackIndex = 1,
            recordStartFrame = 120L,
            durationFrames = 96L,
            sourceStartFrame = 24L,
            sourceMaxFrames = 192L,
            linkedClipId = "tl_clip_v1_2"
        )
        val tlSub1 = TimelineClip(
            id = "tl_clip_st1_1",
            mediaPoolItemId = null,
            name = "Subtitle 1",
            trackType = TrackType.SUBTITLE,
            trackIndex = 1,
            recordStartFrame = 12L,
            durationFrames = 84L,
            properties = TimelineClipProperties(
                textContent = "BookCut Studio — Google Book OS",
                subtitleRegion = 1
            )
        )

        val timeline = TimelineModel(
            id = "timeline_1",
            name = "Timeline 1",
            clips = listOf(tlClipV1, tlClipA1, tlClipV2, tlClipA2, tlSub1),
            markers = listOf(
                MarkerModel(frameId = 0L, color = "Blue", name = "Scene 1 Start", note = "Opening hero shot"),
                MarkerModel(frameId = 120L, color = "Cyan", name = "Color Bars Cut", note = "Calibration reference")
            )
        )

        val strips = listOf(
            FairlightChannelStrip(id = "strip_a1", targetTrackOrBusId = "a1", label = "Audio 1", isBus = false),
            FairlightChannelStrip(id = "strip_bus1", targetTrackOrBusId = "bus1", label = "Bus 1", isBus = true)
        )

        val adr = listOf(
            AdrCueItem(
                id = "adr_1",
                cueNumber = 1,
                characterName = "Narrator",
                inFrame = 12L,
                outFrame = 84L,
                dialogueText = "Welcome to BookCut Studio on Google Book OS."
            )
        )

        return ResolveProject(
            id = id,
            name = name,
            settings = ProjectSettings(isTimelineFrameRateLocked = true), // Locked because Timeline 1 exists!
            mediaPool = listOf(clip1, clip2, photo1, photo2, albumContainer, timelineContainer),
            photoAlbums = listOf(photoAlbum),
            activePhotoAlbumId = photoAlbum.id,
            timelines = listOf(timeline),
            activeTimelineId = timeline.id,
            fairlightStrips = strips,
            adrCues = adr
        )
    }
}
