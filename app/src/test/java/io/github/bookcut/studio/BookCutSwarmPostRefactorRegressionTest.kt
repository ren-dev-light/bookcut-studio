/**
 * BookCut Studio — Post-Refactor Core, Localization,LUT/Macro Persistence & Virtual Bin Regression Suite.
 *
 * [English]
 * Verifies post-refactor invariants across `core/i18n`, `core/model`, `core/state`, and `core/input`:
 * 1. `ResolveI18n.tr` Japanese localization of rebranded Studio FX, Gallery Grade, Cloud Library,
 *    Template Workshop, `File > Import/Export` extension-suffixed menus, and `Help` menu items.
 * 2. `ProjectSettings` default `rawProfile` (`"Camera RAW"`) and `inputColorSpace` (`"Rec.709 (Scene)"`).
 * 3. `showSaveProjectAsDialog` integration with `hasAnyOpenModalOrMenu()`, `dismissAllModals()`,
 *    `"app.save_project_as"` command routing, and `"fairlight.automation_toggle"` `"Off"` -> `"Read"` promotion.
 * 4. `importCubeLutText(title, cubeText, applyToActiveNode)` catalog-only registration (`applyToActiveNode = false`)
 *    versus immediate Color-page active-node application (`applyToActiveNode = true`).
 * 5. Cross-session persistence of `publishWorkshopTemplate` (`fusionMacroComposition` + `sourceFormat = "Setting"`),
 *    `powerGradeStills` (`gallery_grades.json`), and custom keymaps (`keymap.json`) across `ResolveViewModelImpl` instances.
 * 6. `SourceTapeHelper` virtual Power Bin (`"power_master"`, `"__power_bin__"`, `"__power_bins__"`) and
 *    Smart Bin (`"smart_*"`, `"smart_smart_*"`) resolution without orphaning newly imported clips.
 *
 * [日本語]
 * リファクタリング後の `core/i18n`・`core/model`・`core/state`・`core/input` における回帰検証スイート：
 * 1. `ResolveI18n.tr` による再ブランディング済みメニュー・パネル項目（Studio FX、ギャラリーグレード、クラウドライブラリ、
 *    テンプレートワークショップ、拡張子付き読み込み／書き出しメニュー、ヘルプメニュー）の日本語翻訳検証。
 * 2. `ProjectSettings` の既定値（`rawProfile == "Camera RAW"`、`inputColorSpace == "Rec.709 (Scene)"`）検証。
 * 3. `showSaveProjectAsDialog` の `hasAnyOpenModalOrMenu()` / `dismissAllModals()` / `"app.save_project_as"` 連携、
 *    および `"fairlight.automation_toggle"` 実行時の `"Off"` → `"Read"` 自動昇格検証。
 * 4. Color ページ表示中における `importCubeLutText` のカタログ登録のみ（`applyToActiveNode = false`）と
 *    選択ノードへの即時適用（`applyToActiveNode = true`）の挙動分離検証。
 * 5. `publishWorkshopTemplate`（`fusionMacroComposition` および `sourceFormat = "Setting"`）、`powerGradeStills`
 *    （`gallery_grades.json`）、カスタムキーマップ（`keymap.json`）の再起動を跨ぐ永続化検証。
 * 6. `SourceTapeHelper` の仮想パワービン／スマートビン解決および新規クリップ読み込み時の `"master"` ビンへの安全なフォールバック検証。
 */
package io.github.bookcut.studio

import io.github.bookcut.studio.core.i18n.ResolveI18n
import io.github.bookcut.studio.core.input.ResolveEditorialActions
import io.github.bookcut.studio.core.input.dispatchCommandId
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.FairlightDspEngine
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.ColorScienceEngine
import io.github.bookcut.studio.engine.gfx.DrfxPackageEngine
import io.github.bookcut.studio.engine.media.MediaProbeResult
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import io.github.bookcut.studio.ui.media.evaluateSmartBinDefinition
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Post-refactor regression test suite covering BookCut Studio core contracts, localization,
 * cross-restart state persistence, LUT registration gating, and virtual bin resolution.
 *
 * BookCut Studio コア契約・日本語ローカライズ・状態永続化・LUT登録制御・仮想ビン解決の回帰テストクラス。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BookCutSwarmPostRefactorRegressionTest {

    private fun buildIdentity2x2Cube(title: String): String = buildString {
        appendLine("TITLE \"$title\"")
        appendLine("LUT_3D_SIZE 2")
        appendLine("0.0 0.0 0.0")
        appendLine("1.0 0.0 0.0")
        appendLine("0.0 1.0 0.0")
        appendLine("1.0 1.0 0.0")
        appendLine("0.0 0.0 1.0")
        appendLine("1.0 0.0 1.0")
        appendLine("0.0 1.0 1.0")
        appendLine("1.0 1.0 1.0")
    }

    /**
     * Verifies `ResolveI18n.tr` translates all newly rebranded Studio menus, panels, Import/Export
     * extension-suffixed labels, and Help menu items into Japanese when `isJa = true`.
     *
     * 新規再ブランディング項目・拡張子付き入出力メニュー・ヘルプ項目が `ResolveI18n.tr` で正しく日本語化されることを検証します。
     */
    @Test
    fun i18nTranslatesRebrandedStudioMenusAndPanelsToJapanese() {
        val expectedJaPairs = listOf(
            "Studio FX" to "スタジオFX",
            "Open FX" to "オープンFX",
            "VFX Composition" to "VFXコンポジション",
            "VFX Overlay" to "VFXオーバーレイ",
            "AI Object Mask" to "AIオブジェクトマスク",
            "Gallery Grade" to "ギャラリーグレード",
            "Gallery Grade 1" to "ギャラリーグレード 1",
            "Cloud Library" to "クラウドライブラリ",
            "Template Workshop" to "テンプレートワークショップ",
            "Compatible .drt Timeline (.drt)" to "互換 .drt タイムライン (.drt)",
            "Timeline... (.fcpxml/.edl/.aaf/.drt)" to "タイムライン... (.fcpxml/.edl/.aaf/.drt)",
            "Project... (.drp)" to "プロジェクト... (.drp)",
            "Project Archive... (.dra)" to "プロジェクトアーカイブ... (.dra)",
            "BookCut Studio User Guide" to "BookCut Studio ユーザーガイド",
            "Keyboard Shortcuts Reference" to "キーボードショートカット一覧",
            "Welcome Tour" to "ウェルカムツアー",
            "System & GPU/Codec Diagnostics" to "システム＆GPU/コーデック診断"
        )

        for ((en, expectedJa) in expectedJaPairs) {
            assertEquals("English mode must preserve '$en'", en, ResolveI18n.tr(en, isJa = false))
            assertEquals("Japanese mode must translate '$en'", expectedJa, ResolveI18n.tr(en, isJa = true))
        }
    }

    /**
     * Verifies `ProjectSettings` defaults align with Camera RAW selector pills and Color Management input space.
     *
     * `ProjectSettings` のデフォルト値（`rawProfile` および `inputColorSpace`）が UI 設定項目と一致することを検証します。
     */
    @Test
    fun projectSettingsDefaultsMatchCameraRawAndInputColorSpace() {
        val defaults = ProjectSettings()
        assertEquals("Camera RAW", defaults.rawProfile)
        assertEquals("Rec.709 (Scene)", defaults.inputColorSpace)
    }

    /**
     * Verifies `showSaveProjectAsDialog` participates in modal detection/dismissal and shortcut command routing,
     * and `"fairlight.automation_toggle"` promotes `"Off"` to `"Read"` when enabled.
     *
     * 別名保存ダイアログの開閉検知・一括閉鎖・コマンド起動、およびオーディオオートメーション有効化時の `"Read"` 昇格を検証します。
     */
    @Test
    fun saveProjectAsModalLifecycleAndFairlightAutomationTogglePromoteRead() {
        val tmpRoot = Files.createTempDirectory("bookcut_reg_modals").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            assertFalse(vm.uiState.value.showSaveProjectAsDialog)
            assertFalse(vm.uiState.value.hasAnyOpenModalOrMenu())

            val handledSaveAs = dispatchCommandId(
                cmdId = "app.save_project_as",
                state = vm.uiState.value,
                controller = vm,
                onSplitAtPlayhead = {},
                onDeleteSelected = {},
                onAddColorSerialNode = {},
                onAddColorParallelNode = {},
                onAddColorLayerNode = {},
                onToggleSelectedColorNode = {}
            )
            assertTrue(handledSaveAs)
            assertTrue(vm.uiState.value.showSaveProjectAsDialog)
            assertTrue(vm.uiState.value.hasAnyOpenModalOrMenu())

            vm.dismissAllModals()
            assertFalse(vm.uiState.value.showSaveProjectAsDialog)
            assertFalse(vm.uiState.value.hasAnyOpenModalOrMenu())

            assertEquals("Off", vm.uiState.value.fairlightAutomationMode)
            assertFalse(vm.uiState.value.fairlightAutomationEnabled)
            val handledAuto = dispatchCommandId(
                cmdId = "fairlight.automation_toggle",
                state = vm.uiState.value,
                controller = vm,
                onSplitAtPlayhead = {},
                onDeleteSelected = {},
                onAddColorSerialNode = {},
                onAddColorParallelNode = {},
                onAddColorLayerNode = {},
                onToggleSelectedColorNode = {}
            )
            assertTrue(handledAuto)
            assertTrue(vm.uiState.value.fairlightAutomationEnabled)
            assertEquals("Read", vm.uiState.value.fairlightAutomationMode)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies `importCubeLutText(..., applyToActiveNode = false)` on the Color page registers the `.cube` LUT
     * without mutating the active clip's node, whereas `applyToActiveNode = true` applies it to the selected node.
     *
     * Color ページ上で `applyToActiveNode = false` 指定時はノードを変更せずカタログ登録のみ行い、
     * `applyToActiveNode = true` 指定時はアクティブノードへ LUT を適用することを検証します。
     */
    @Test
    fun importCubeLutTextHonorsApplyToActiveNodeFlagOnColorPage() {
        val tmpRoot = Files.createTempDirectory("bookcut_reg_lut").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            vm.switchPage(ResolvePage.COLOR)
            assertEquals(ResolvePage.COLOR, vm.uiState.value.currentPage)

            val initialClip = vm.uiState.value.activeProject.activeTimeline!!
                .clips.first { it.trackType == TrackType.VIDEO }
            vm.updateUi { it.copy(selectedTimelineClipIds = setOf(initialClip.id)) }
            val graphBefore = vm.uiState.value.activeProject.activeTimeline!!
                .clips.first { it.id == initialClip.id }
                .colorNodeGraph
            val nodeBefore = graphBefore.nodes.first { it.id == graphBefore.selectedNodeId }
            assertEquals("", nodeBefore.lutName)

            val catalogOnlyLut = vm.importCubeLutText(
                title = "CatalogOnlyLut",
                cubeText = buildIdentity2x2Cube("CatalogOnlyLut"),
                applyToActiveNode = false
            )
            assertNotNull(catalogOnlyLut)
            assertEquals("CatalogOnlyLut", catalogOnlyLut!!.title)
            assertTrue("CatalogOnlyLut" in vm.customLuts)
            assertTrue("CatalogOnlyLut" in vm.uiState.value.customLutNames)

            val graphAfterCatalogOnly = vm.uiState.value.activeProject.activeTimeline!!
                .clips.first { it.id == initialClip.id }
                .colorNodeGraph
            val nodeAfterCatalogOnly = graphAfterCatalogOnly.nodes.first { it.id == graphAfterCatalogOnly.selectedNodeId }
            assertEquals(
                "applyToActiveNode = false must not mutate the selected Color node",
                "",
                nodeAfterCatalogOnly.lutName
            )

            val appliedLut = vm.importCubeLutText(
                title = "AppliedGradeLut",
                cubeText = buildIdentity2x2Cube("AppliedGradeLut"),
                applyToActiveNode = true
            )
            assertNotNull(appliedLut)
            val graphAfterApply = vm.uiState.value.activeProject.activeTimeline!!
                .clips.first { it.id == initialClip.id }
                .colorNodeGraph
            val nodeAfterApply = graphAfterApply.nodes.first { it.id == graphAfterApply.selectedNodeId }
            assertEquals("AppliedGradeLut", nodeAfterApply.lutName)
            assertEquals("AppliedGradeLut", nodeAfterApply.lutPathOrBuiltInId)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies `publishWorkshopTemplate` (with `fusionMacroComposition` and `sourceFormat = "Setting"`),
     * `powerGradeStills` (`gallery_grades.json`), and custom keymaps (`keymap.json`) persist across
     * a second `ResolveViewModelImpl(storageDir)` instance.
     *
     * ワークショップマクロ（`fusionMacroComposition` + `sourceFormat = "Setting"`）、ギャラリーグレード、
     * およびカスタムキーマップが別インスタンス再生成後も保持されることを検証します。
     */
    @Test
    fun workshopMacroGalleryGradesAndKeymapPersistAcrossViewModelRestart() {
        val tmpRoot = Files.createTempDirectory("bookcut_reg_persist").toFile()
        try {
            val vm1 = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            val macroComp = FusionComposition.defaultTextPlus(styledText = "MACRO NODE", fontSizePx = 72f)
            val manifest = OgrafManifest(
                id = "macro_lower_third_1",
                name = "Macro Lower Third",
                category = "Titles"
            )
            vm1.publishWorkshopTemplate(
                manifest = manifest,
                packageName = "",
                insertOnTimeline = false,
                fusionMacroComposition = macroComp,
                sourceFormat = "Setting"
            )

            val savedStill = GalleryStill(
                id = "pg_still_1",
                label = "Teal Orange Master",
                timecode = "01:00:02:12",
                albumName = "Gallery Grade 1",
                isPowerGrade = true,
                nodeGraph = ColorNodeGraph.defaultSingleNode()
            )
            vm1.updateUi {
                it.copy(
                    powerGradeStills = listOf(savedStill),
                    activeKeymapPreset = "Premiere Pro",
                    customKeymapOverrides = mapOf("edit.blade_at_playhead" to "Ctrl+K")
                )
            }

            assertTrue(File(File(tmpRoot, "presets"), "template_packages.json").isFile)
            assertTrue(File(File(tmpRoot, "presets"), "gallery_grades.json").isFile)
            assertTrue(File(File(tmpRoot, "presets"), "keymap.json").isFile)

            val vm2 = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            val restoredPkg = vm2.uiState.value.installedTemplatePackages.firstOrNull {
                it.packageId == "workshop_pkg_template_workshop_custom"
            }
            assertNotNull("Default blank packageName must resolve to 'Template Workshop Custom'", restoredPkg)
            assertEquals("Template Workshop Custom", restoredPkg!!.packageName)
            assertEquals("Setting", restoredPkg.sourceFormat)
            assertNotNull("fusionMacroComposition must survive restart", restoredPkg.fusionMacroComposition)
            assertEquals(macroComp.nodes.size, restoredPkg.fusionMacroComposition!!.nodes.size)

            assertEquals(1, vm2.uiState.value.powerGradeStills.size)
            assertEquals("Teal Orange Master", vm2.uiState.value.powerGradeStills.first().label)
            assertEquals("Gallery Grade 1", vm2.uiState.value.powerGradeStills.first().albumName)

            assertEquals("Premiere Pro", vm2.uiState.value.activeKeymapPreset)
            assertEquals("Ctrl+K", vm2.uiState.value.customKeymapOverrides["edit.blade_at_playhead"])
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies `SourceTapeHelper` virtual Power Bin and Smart Bin helpers resolve all UI aliases
     * (`"power_master"`, `"__power_bin__"`, `"__power_bins__"`, `"smart_*"`, `"smart_smart_*"`),
     * prevents orphaning newly imported clips, and creates rebranded `"VFX Clip"` compound items.
     *
     * `SourceTapeHelper` の仮想パワービン／スマートビン解決、新規読み込みクリップの孤立防止、
     * および `"VFX Clip"` 生成名称を検証します。
     */
    @Test
    fun sourceTapeHelperResolvesVirtualPowerAndSmartBinsWithoutOrphaningClips() {
        assertTrue(SourceTapeHelper.isVirtualPowerBinId("power_master"))
        assertTrue(SourceTapeHelper.isVirtualPowerBinId("__power_bin__"))
        assertTrue(SourceTapeHelper.isVirtualPowerBinId("__power_bins__"))
        assertFalse(SourceTapeHelper.isVirtualPowerBinId("master"))

        val smartDef = SmartBinDefinition(
            id = "smart_interviews",
            name = "Interviews",
            rules = listOf(SmartBinRule(field = "Clip Name", operator = "contains", value = "Interview"))
        )
        assertEquals(smartDef, SourceTapeHelper.resolveSmartBin("smart_interviews", listOf(smartDef)))
        assertEquals(smartDef, SourceTapeHelper.resolveSmartBin("smart_smart_interviews", listOf(smartDef)))
        assertNull(SourceTapeHelper.resolveSmartBin("master", listOf(smartDef)))

        val bins = listOf(
            MediaBin(id = "master", name = "Master"),
            MediaBin(id = "bin_broll", name = "B-Roll"),
            MediaBin(id = "power_master", name = "Master", isPowerBin = true)
        )
        assertEquals("bin_broll", SourceTapeHelper.writableTargetBinId("bin_broll", bins))
        assertEquals("master", SourceTapeHelper.writableTargetBinId("power_master", bins))
        assertEquals("master", SourceTapeHelper.writableTargetBinId("__power_bins__", bins))
        assertEquals("master", SourceTapeHelper.writableTargetBinId("smart_interviews", bins))
        assertEquals("master", SourceTapeHelper.writableTargetBinId("smart_smart_interviews", bins))

        val masterClip = MediaPoolItem(id = "m_int", binId = "master", name = "Interview_A.mp4", type = MediaItemType.VIDEO, durationFrames = 48L)
        val brollClip = MediaPoolItem(id = "m_broll", binId = "bin_broll", name = "City_Skyline.mp4", type = MediaItemType.VIDEO, durationFrames = 48L)
        val projPowerClip = MediaPoolItem(id = "m_pbin", binId = "power_master", name = "Logo_Sting.mp4", type = MediaItemType.VIDEO, durationFrames = 24L)
        val globalPowerClip = MediaPoolItem(id = "g_pbin", binId = "master", name = "Shared_LowerThird.mp4", type = MediaItemType.VIDEO, durationFrames = 36L)
        val project = ResolveProject(
            id = "proj_bins",
            bins = bins,
            smartBins = listOf(smartDef),
            mediaPool = listOf(masterClip, brollClip, projPowerClip)
        )

        for (virtualPowerId in listOf("power_master", "__power_bin__", "__power_bins__")) {
            val powerClips = SourceTapeHelper.collectSourceTapeClips(
                project = project,
                selectedBinId = virtualPowerId,
                powerBinItems = listOf(globalPowerClip)
            )
            assertEquals(setOf("g_pbin", "m_pbin"), powerClips.map { it.id }.toSet())
        }

        val smartTapeDefault = SourceTapeHelper.collectSourceTapeClips(
            project = project,
            selectedBinId = "smart_smart_interviews"
        )
        assertEquals(listOf("m_int"), smartTapeDefault.map { it.id })

        val smartTapeCustom = SourceTapeHelper.collectSourceTapeClips(
            project = project,
            selectedBinId = "smart_interviews",
            smartBinFilter = { def, item -> def.id == "smart_interviews" && item.id == "m_broll" }
        )
        assertEquals(listOf("m_broll"), smartTapeCustom.map { it.id })

        val tmpRoot = Files.createTempDirectory("bookcut_reg_bins").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            vm.updateUi { it.copy(selectedBinId = "__power_bins__") }
            val imported = vm.importProbedMedia(
                uriOrPath = "/tmp/clip_virtual_bin.mp4",
                displayName = "clip_virtual_bin.mp4",
                probe = MediaProbeResult(
                    displayName = "clip_virtual_bin.mp4",
                    type = MediaItemType.VIDEO,
                    width = 1920,
                    height = 1080,
                    fps = 24.0,
                    durationFrames = 48L,
                    videoCodec = "H.264",
                    audioCodec = "AAC",
                    audioChannels = 2,
                    audioSampleRate = 48_000,
                    exif = ExifPhotoMetadata()
                )
            )
            assertEquals("Importing while virtual Power Bin is active must target 'master'", "master", imported.binId)
            assertNull("Headless unit-test import must not trigger mismatch modal", vm.uiState.value.pendingResolutionMismatchMediaId)

            val vClipId = vm.uiState.value.activeProject.activeTimeline!!.clips.first { it.trackType == TrackType.VIDEO }.id
            vm.updateUi { it.copy(selectedTimelineClipIds = setOf(vClipId), selectedBinId = "smart_smart_interviews") }
            ResolveEditorialActions.createCompoundClip(vm.uiState.value, vm, isFusionClip = true)
            val createdVfxMedia = vm.uiState.value.activeProject.mediaPool.last { it.type == MediaItemType.COMPOUND_CLIP }
            assertTrue(createdVfxMedia.name.startsWith("VFX Clip "))
            assertEquals("VFX Clip", createdVfxMedia.videoCodec)
            assertEquals("master", createdVfxMedia.binId)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies ColorScienceEngine rebranded IDT/SWG parsers, BuiltInLuts `.cube` path stripping,
     * Gallery Grade scripting bridge (`state.powerGradeStills`), and `.drfx` `.setting` non-duplication.
     *
     * ColorScienceEngine の再ブランディング色空間解決、BuiltInLuts の `.cube` パス解決、
     * スクリプトからの `Gallery Grade 1` 参照、および `.drfx` マクロ書き出し時の重複防止を検証します。
     */
    @Test
    fun colorScienceLutGalleryScriptingAndDrfxMacroBundleRoundTripCleanly() {
        assertEquals(
            ResolveColorSpace.BMD_WIDE_GAMUT_GEN5,
            ColorScienceEngine.parseColorSpaceString("Camera IDT: Gen 5 Film")
        )
        assertEquals(
            ResolveColorSpace.BMD_WIDE_GAMUT_GEN5,
            ColorScienceEngine.parseColorSpaceString("Camera Input: Gen 5 Film")
        )
        assertEquals(ResolveColorSpace.DAVINCI_WIDE_GAMUT, ColorScienceEngine.parseColorSpaceString("SWG"))
        assertEquals(ResolveColorSpace.DAVINCI_WIDE_GAMUT, ColorScienceEngine.parseColorSpaceString("DWG"))

        assertEquals(
            "Cinema Log Gen 6 to Rec.709",
            BuiltInLuts.resolveKey("LUTs/Cinema Log Gen 6 to Rec.709.cube")
        )
        assertEquals(
            "Cinema Log Gen 6 to Rec.709",
            BuiltInLuts.resolveKey("Cinema Log Gen 6")
        )

        val tmpRoot = Files.createTempDirectory("bookcut_reg_engine").toFile()
        try {
            val vm = ResolveViewModelImpl(initialStorageRootDir = tmpRoot)
            vm.updateUi {
                it.copy(
                    powerGradeStills = listOf(
                        GalleryStill(
                            id = "pg_101",
                            label = "Golden Hour Look",
                            timecode = "01:00:00:00",
                            albumName = "Gallery Grade 1",
                            isPowerGrade = true,
                            nodeGraph = ColorNodeGraph.defaultSingleNode()
                        )
                    )
                )
            }
            val pyOut = ResolveScriptingEngine.executeScript(
                language = "Py3",
                code = """
studio = bookcut.scriptapp("Studio")
proj = studio.GetProjectManager().GetCurrentProject()
gal = proj.GetGallery()
pgs = gal.GetGalleryPowerGradeAlbums()
stills = pgs[0].GetStills()
fx = studio.GetEffectsList("Studio FX")
print("PG_COUNT=" + str(len(pgs)) + " STILLS=" + str(len(stills)) + " FX=" + str(len(fx) > 0))
""".trimIndent(),
                controller = vm
            )
            assertTrue("Expected PG_COUNT=1 STILLS=1 FX=True but got: $pyOut", pyOut.contains("PG_COUNT=1 STILLS=1 FX=True"))

            val macroPkg = InstalledTemplatePackage(
                packageId = "pkg_macro_test",
                packageName = "Node Macros",
                author = "BookCut Studio",
                sourceFormat = "Setting",
                templates = listOf(OgrafManifest(id = "macro-test-title", name = "Test Macro Title", category = "Titles")),
                fusionMacroComposition = FusionComposition.defaultTextPlus("MACRO")
            )
            val drfxFile = File(tmpRoot, "test_macro.drfx")
            assertTrue(DrfxPackageEngine.exportAsDrfxBundle(macroPkg, drfxFile).isSuccess)
            val reimported = DrfxPackageEngine.importBundleFile(drfxFile, File(tmpRoot, "unpacked")).getOrThrow()
            assertEquals("Re-importing a .setting .drfx bundle must not duplicate templates", 1, reimported.templates.size)
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    /**
     * Verifies Smart Bin `"Type is ..."` / `"Resolution > 1920x1080"` evaluation and clip-level Audio FX DSP processing.
     *
     * スマートビンの Type 完全一致・解像度数値比較、およびクリップ単位 Audio FX の DSP 音声処理を検証します。
     */
    @Test
    fun smartBinEvaluatorAndClipLevelAudioFxDspOperateAccurately() {
        val audioItem = MediaPoolItem(id = "a1", name = "Boom.wav", type = MediaItemType.AUDIO, durationFrames = 48L, fps = 24.0)
        val hdVideo = MediaPoolItem(id = "v_hd", name = "ShotHD.mp4", type = MediaItemType.VIDEO, width = 1920, height = 1080, durationFrames = 96L, fps = 24.0)
        val uhdVideo = MediaPoolItem(id = "v_4k", name = "Shot4K.mp4", type = MediaItemType.VIDEO, width = 3840, height = 2160, durationFrames = 96L, fps = 24.0)

        val audioOnlyBin = SmartBinDefinition(
            id = "sb_audio",
            name = "Audio Only",
            rules = listOf(SmartBinRule(field = "Type", operator = "is", value = "Audio"))
        )
        assertTrue(evaluateSmartBinDefinition(audioOnlyBin, audioItem))
        assertFalse(evaluateSmartBinDefinition(audioOnlyBin, hdVideo))

        val gtHdBin = SmartBinDefinition(
            id = "sb_gt_hd",
            name = "Above 1080p",
            rules = listOf(SmartBinRule(field = "Resolution", operator = ">", value = "1920x1080"))
        )
        assertFalse("1920x1080 must NOT match > 1920x1080", evaluateSmartBinDefinition(gtHdBin, hdVideo))
        assertTrue("3840x2160 MUST match > 1920x1080", evaluateSmartBinDefinition(gtHdBin, uhdVideo))

        val frames = 256
        val buf = FloatArray(frames * 2) { idx -> if (idx % 2 == 0) 0.85f else -0.85f }
        val beforePeak = buf.maxOf { kotlin.math.abs(it) }
        FairlightDspEngine.applyClipEffectsStateful(
            clipStateKey = "test_clip_comp",
            interleavedStereo = buf,
            numFrames = frames,
            sampleRate = 48_000,
            effects = listOf(
                AppliedEffectInstance(
                    id = "inst_comp_1",
                    effectId = "fx_compressor",
                    displayName = "Compressor",
                    category = "Audio FX",
                    enabled = true,
                    parameters = mapOf("Amount" to 0.9f, "Blend" to 1.0f)
                )
            ),
            dspSession = FairlightDspEngine.DspRenderSession()
        )
        val afterTailPeak = (frames / 2 until frames).maxOf { f -> kotlin.math.abs(buf[f * 2]) }
        assertTrue("Clip-level Compressor must attenuate 0.85 peak signal (got $afterTailPeak vs $beforePeak)", afterTailPeak < beforePeak - 0.05f)
    }
}
