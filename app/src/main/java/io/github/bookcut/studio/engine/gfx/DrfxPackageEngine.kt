package io.github.bookcut.studio.engine.gfx

import io.github.bookcut.studio.core.model.AnimCurveModifierSpec
import io.github.bookcut.studio.core.model.AnimCurveSource
import io.github.bookcut.studio.core.model.AnimCurveType
import io.github.bookcut.studio.core.model.AnimEasePreset
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.FusionPipe
import io.github.bookcut.studio.core.model.FusionPortRole
import io.github.bookcut.studio.core.model.InstalledTemplatePackage
import io.github.bookcut.studio.core.model.MacroExposedInput
import io.github.bookcut.studio.core.model.OgrafActionDuration
import io.github.bookcut.studio.core.model.OgrafManifest
import io.github.bookcut.studio.core.model.OgrafPropertySpec
import io.github.bookcut.studio.core.model.WorkshopLayerElement
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * BookCut Studio `.drfx` Bundle, `.ograf` EBU v1.0 Archive, `.lottie` DotLottie & Node `.setting` Macro Engine.
 *
 * Archive & Macro Pipeline:
 * - Imports `.drfx` / `.zip` template bundles (`Edit/Titles/...`, `Edit/Generators/...`, `Edit/Transitions/...`,
 *   `Edit/Effects/...`), standalone `.ograf` ZIPs (implementing the 5-step manifest discovery hierarchy),
 *   raw `.ograf.json` manifests, `.lottie` archives (`animations/<id>.json`), and Lua-structured `.setting` macros.
 * - Exports spec-compliant EBU OGraf v1.0 archives (`<id>.ograf.json` + Shadow-DOM `<id>.js` Web Component
 *   implementing `load`, `dispose`, `playAction`, `stopAction`, `updateAction`, `customAction`,
 *   `setActionsSchedule`, and deterministic NRT `goToTime({ timestamp })`) and multi-category `.drfx` bundles.
 * - Round-trips `MacroOperator` / `GroupOperator` `.setting` node graphs, `InstanceInput` parameter bindings,
 *   and `LUTLookup` `AnimCurves` modifiers via balanced Lua-table block parsing.
 *
 * BookCut Studio `.drfx` テンプレートバンドル・EBU v1.0 `.ograf` アーカイブ・`.lottie`・`.setting` マクロエンジン。
 *
 * アーカイブおよびマクロ解析パイプライン:
 * - `.drfx` / `.zip` バンドル（`Edit/Titles/`・`Generators/`・`Transitions/`・`Effects/` の自動カテゴリ振り分け）、
 *   5 段階マニフェスト探索規則に基づく `.ograf` アーカイブ、単体 `.ograf.json`、`.lottie` (`animations/<id>.json`)、
 *   およびノードマクロ `.setting` ファイルを統合インポートします。
 * - EBU OGraf v1.0 準拠の `.ograf` アーカイブ（`<id>.ograf.json` と Shadow DOM Web Component `<id>.js`：
 *   `playAction` / `stopAction` / `updateAction` / NRT `goToTime` 実装）および `.drfx` バンドルを書き出します。
 * - Lua テーブル構造の `MacroOperator` / `GroupOperator` `.setting` ファイル（`InstanceInput` 公開パラメータと
 *   `AnimCurves` モディファイアを含む）のシリアライズと括弧バランス構文解析を行います。
 */
object DrfxPackageEngine {

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    // =========================================================================
    // 1. UNIFIED BUNDLE & TEMPLATE IMPORT (.drfx, .ograf, .ograf.json, .lottie, .setting)
    // =========================================================================

    /**
     * Imports a `.drfx`, `.ograf`, `.ograf.json`, `.lottie`, `.json`, or `.setting` file into [targetTemplatesDir].
     * `.drfx`・`.ograf`・`.lottie`・`.setting` 等のテンプレートファイルを解析し [targetTemplatesDir] へ導入します。
     */
    fun importBundleFile(
        file: File,
        targetTemplatesDir: File
    ): Result<InstalledTemplatePackage> = runCatching {
        require(file.exists() && file.isFile && file.length() > 0L) {
            "Template bundle file does not exist or is empty: ${file.name}"
        }
        targetTemplatesDir.mkdirs()

        val rawFileName = file.name
        val lowerName = rawFileName.lowercase(Locale.US)
        val stem = stripTemplateExtensions(rawFileName)
        val safeFolderStem = sanitizeFileStem(stem).ifBlank { "imported_template" }
        val pkgDir = File(targetTemplatesDir, "${safeFolderStem}_${System.currentTimeMillis() % 100000L}")
        pkgDir.mkdirs()

        // 1. Raw Fusion `.setting` macro text file
        if (lowerName.endsWith(".setting")) {
            val text = file.readText(Charsets.UTF_8)
            val savedFile = File(pkgDir, rawFileName)
            file.copyTo(savedFile, overwrite = true)
            val manifest = parseFusionSettingFile(text, stem)
            val macroComp = parseFusionSettingComposition(text, manifest)
            return@runCatching InstalledTemplatePackage(
                packageId = "pkg_setting_${sanitizeId(stem)}",
                packageName = manifest.name,
                author = manifest.author,
                version = manifest.version,
                sourceFormat = "Setting",
                archived = false,
                templates = listOf(manifest),
                fusionMacroComposition = macroComp,
                installedFilePath = savedFile.absolutePath
            )
        }

        // 2. Raw `.ograf.json` or `.json` (OGraf manifest or Bodymovin Lottie JSON)
        if (lowerName.endsWith(".ograf.json") || (lowerName.endsWith(".json") && !isZipMagic(file))) {
            val text = file.readText(Charsets.UTF_8)
            val savedFile = File(pkgDir, rawFileName)
            file.copyTo(savedFile, overwrite = true)
            if (OgrafAndLottieEngine.isLottieJson(text)) {
                val probe = OgrafAndLottieEngine.parseLottieDimensionsAndDuration(text)
                val durSec = if (probe != null && probe.fps > 0.0) probe.durationFrames / probe.fps else 5.0
                val lottieManifest = OgrafManifest(
                    id = "lottie-${sanitizeId(stem)}",
                    name = stem,
                    description = "Bodymovin Lottie Vector Graphic (${probe?.width ?: 1920}x${probe?.height ?: 1080})",
                    author = "Lottie Animation",
                    category = "Titles",
                    durationSeconds = durSec.coerceAtLeast(1.0)
                )
                return@runCatching InstalledTemplatePackage(
                    packageId = "pkg_lottie_${sanitizeId(stem)}",
                    packageName = stem,
                    author = "Lottie",
                    sourceFormat = "OGraf",
                    templates = listOf(lottieManifest),
                    installedFilePath = savedFile.absolutePath
                )
            }
            val manifest = OgrafAndLottieEngine.parseOgrafManifestJson(text, fallbackName = stem)
                ?: error("Invalid .ograf.json manifest in ${file.name}")
            return@runCatching InstalledTemplatePackage(
                packageId = "pkg_ograf_${sanitizeId(manifest.id)}",
                packageName = manifest.name,
                author = manifest.author,
                version = manifest.version,
                sourceFormat = "OGraf",
                archived = false,
                templates = listOf(manifest),
                installedFilePath = savedFile.absolutePath
            )
        }

        // 3. ZIP-based containers: `.ograf`, `.lottie`, `.drfx`, `.zip`
        require(isZipMagic(file)) {
            "Unsupported or corrupt archive format: ${file.name}"
        }
        val entries = readZipEntriesToMemory(file.readBytes(), pkgDir)
        require(entries.isNotEmpty()) { "Archive '${file.name}' contains no files." }

        // 3a. `.lottie` dotLottie archive (`animations/<id>.json`)
        val dotLottieAnims = entries.keys.filter {
            val norm = it.lowercase(Locale.US)
            (norm.startsWith("animations/") || norm.contains("/animations/")) && norm.endsWith(".json")
        }
        if (lowerName.endsWith(".lottie") || (dotLottieAnims.isNotEmpty() && entries.keys.none { it.endsWith(".ograf.json", true) || it.endsWith(".setting", true) })) {
            val animEntry = dotLottieAnims.firstOrNull()
                ?: entries.keys.firstOrNull { it.endsWith(".json", true) && !it.endsWith("manifest.json", true) }
                ?: error("No animation JSON found inside .lottie archive '${file.name}'")
            val animJson = entries.getValue(animEntry).toString(Charsets.UTF_8)
            val probe = OgrafAndLottieEngine.parseLottieDimensionsAndDuration(animJson)
            val durSec = if (probe != null && probe.fps > 0.0) probe.durationFrames / probe.fps else 5.0
            val lottieManifest = OgrafManifest(
                id = "lottie-${sanitizeId(stem)}",
                name = stem,
                description = "dotLottie Vector Animation (${probe?.width ?: 1920}x${probe?.height ?: 1080} @ ${probe?.fps ?: 24.0}fps)",
                author = "dotLottie",
                category = "Titles",
                durationSeconds = durSec.coerceAtLeast(1.0)
            )
            val savedCopy = File(pkgDir, rawFileName)
            file.copyTo(savedCopy, overwrite = true)
            return@runCatching InstalledTemplatePackage(
                packageId = "pkg_lottie_${sanitizeId(stem)}",
                packageName = stem,
                author = "dotLottie",
                sourceFormat = "OGraf",
                templates = listOf(lottieManifest),
                installedFilePath = savedCopy.absolutePath
            )
        }

        // 3b. Standalone `.ograf` archive (5-step manifest discovery order)
        if (lowerName.endsWith(".ograf")) {
            val manifest = parseOgrafFromZipEntries(entries, stem)
                ?: error("No valid .ograf.json manifest found in '${file.name}'")
            val savedCopy = File(pkgDir, rawFileName)
            file.copyTo(savedCopy, overwrite = true)
            return@runCatching InstalledTemplatePackage(
                packageId = "pkg_ograf_${sanitizeId(manifest.id)}",
                packageName = manifest.name,
                author = manifest.author,
                version = manifest.version,
                sourceFormat = "OGraf",
                archived = false,
                templates = listOf(manifest),
                installedFilePath = savedCopy.absolutePath
            )
        }

        // 3c. `.drfx` / `.zip` bundle scanning `Edit/Titles/...`, `Edit/Generators/...`, `Edit/Transitions/...`, `Edit/Effects/...`
        val discoveredTemplates = ArrayList<OgrafManifest>()
        var firstMacroComp: FusionComposition? = null
        val consumedManifestPaths = HashSet<String>()

        for ((entryPath, bytes) in entries) {
            val lower = entryPath.lowercase(Locale.US)
            val folderCat = inferCategoryFromDrfxPath(entryPath)

            when {
                lower.endsWith(".ograf.json") -> {
                    consumedManifestPaths.add(entryPath)
                    val fallback = stripTemplateExtensions(entryPath.substringAfterLast('/'))
                    val parsed = OgrafAndLottieEngine.parseOgrafManifestJson(bytes.toString(Charsets.UTF_8), fallback)
                    if (parsed != null) {
                        val jsCompanion = findCompanionJsSource(entries, entryPath)
                        val withCat = if (folderCat != null) parsed.copy(category = folderCat) else parsed
                        discoveredTemplates.add(
                            if (jsCompanion.isNotBlank()) withCat.copy(rawJavaScriptSource = jsCompanion) else withCat
                        )
                    }
                }
                lower.endsWith(".ograf") -> {
                    val subStem = stripTemplateExtensions(entryPath.substringAfterLast('/'))
                    val subEntries = readZipEntriesToMemory(bytes, null)
                    val parsed = parseOgrafFromZipEntries(subEntries, subStem)
                    if (parsed != null) {
                        discoveredTemplates.add(if (folderCat != null) parsed.copy(category = folderCat) else parsed)
                    }
                }
                lower.endsWith(".setting") -> {
                    val subStem = stripTemplateExtensions(entryPath.substringAfterLast('/'))
                    val settingText = bytes.toString(Charsets.UTF_8)
                    val parsed = parseFusionSettingFile(settingText, subStem)
                    val finalManifest = if (folderCat != null) parsed.copy(category = folderCat) else parsed
                    discoveredTemplates.add(finalManifest)
                    if (firstMacroComp == null) {
                        firstMacroComp = parseFusionSettingComposition(settingText, finalManifest)
                    }
                }
            }
        }

        // Fallback: if a `.zip` was actually a standalone `.ograf` archive without `Edit/...` folders
        if (discoveredTemplates.isEmpty()) {
            parseOgrafFromZipEntries(entries, stem)?.let { discoveredTemplates.add(it) }
        }

        require(discoveredTemplates.isNotEmpty()) {
            "No OGraf (.ograf / .ograf.json) or Fusion (.setting) templates found inside '${file.name}'."
        }

        val savedCopy = File(pkgDir, rawFileName)
        file.copyTo(savedCopy, overwrite = true)
        val firstAuthor = discoveredTemplates.first().author
        val firstVer = discoveredTemplates.first().version
        val fmt = if (lowerName.endsWith(".drfx") || entries.keys.any { inferCategoryFromDrfxPath(it) != null }) {
            "DRFX"
        } else {
            "OGraf"
        }

        InstalledTemplatePackage(
            packageId = "pkg_${fmt.lowercase(Locale.US)}_${sanitizeId(stem)}",
            packageName = stem,
            author = firstAuthor,
            version = firstVer,
            sourceFormat = fmt,
            archived = false,
            templates = discoveredTemplates.distinctBy { it.id },
            fusionMacroComposition = firstMacroComp,
            installedFilePath = savedCopy.absolutePath
        )
    }

    /**
     * Implements the 5-step `.ograf` manifest discovery order:
     * 1. `<archiveStem>.ograf.json` in root
     * 2. `manifest.ograf.json` in root
     * 3. Any single `*.ograf.json` in root
     * 4. Top-level subfolder `<dir>/<archiveStem>.ograf.json`, `<dir>/<dir>.ograf.json`, or `<dir>/manifest.ograf.json`
     * 5. Any `*.ograf.json` (or OGraf `manifest.json`) anywhere in the archive tree.
     */
    private fun parseOgrafFromZipEntries(
        entries: Map<String, ByteArray>,
        archiveStem: String
    ): OgrafManifest? {
        val paths = entries.keys.toList()
        val chosenPath = selectOgrafManifestEntry5Step(paths, archiveStem) ?: return null
        val jsonText = entries[chosenPath]?.toString(Charsets.UTF_8) ?: return null
        val parsed = OgrafAndLottieEngine.parseOgrafManifestJson(jsonText, fallbackName = archiveStem) ?: return null
        val jsCode = findCompanionJsSource(entries, chosenPath)
        return if (jsCode.isNotBlank()) parsed.copy(rawJavaScriptSource = jsCode) else parsed
    }

    /**
     * Resolves the canonical `.ograf.json` entry path inside a ZIP archive using the 5-step priority hierarchy.
     * 5 段階の優先探索ルールに従い、ZIP アーカイブ内の正規 `.ograf.json` エントリパスを特定します。
     */
    internal fun selectOgrafManifestEntry5Step(
        entryPaths: List<String>,
        archiveStem: String
    ): String? {
        val rootEntries = entryPaths.filter { !it.contains('/') }
        val targetRootExact = "${archiveStem}.ograf.json"

        // Step 1: `<archiveStem>.ograf.json` at root
        rootEntries.firstOrNull { it.equals(targetRootExact, ignoreCase = true) }?.let { return it }

        // Step 2: `manifest.ograf.json` at root
        rootEntries.firstOrNull { it.equals("manifest.ograf.json", ignoreCase = true) }?.let { return it }

        // Step 3: Any `*.ograf.json` at root
        rootEntries.filter { it.endsWith(".ograf.json", ignoreCase = true) }
            .minOrNull()
            ?.let { return it }

        // Step 4: Single-depth subfolder `<folder>/<archiveStem>.ograf.json` or `<folder>/<folder>.ograf.json` or `<folder>/manifest.ograf.json`
        val depth1 = entryPaths.filter { p -> p.count { it == '/' } == 1 }
        depth1.firstOrNull { p ->
            val dir = p.substringBefore('/')
            val name = p.substringAfter('/')
            name.equals(targetRootExact, ignoreCase = true) ||
                name.equals("$dir.ograf.json", ignoreCase = true) ||
                name.equals("manifest.ograf.json", ignoreCase = true)
        }?.let { return it }

        // Step 5: Any `*.ograf.json` (or `manifest.json`) anywhere in archive
        entryPaths.filter { it.endsWith(".ograf.json", ignoreCase = true) }
            .sortedBy { it.count { ch -> ch == '/' } }
            .firstOrNull()
            ?.let { return it }

        return entryPaths.firstOrNull { it.substringAfterLast('/').equals("manifest.json", ignoreCase = true) }
    }

    private fun findCompanionJsSource(entries: Map<String, ByteArray>, manifestEntryPath: String): String {
        val parentPrefix = if (manifestEntryPath.contains('/')) {
            manifestEntryPath.substringBeforeLast('/') + "/"
        } else {
            ""
        }
        val jsKey = entries.keys.firstOrNull { k ->
            k.startsWith(parentPrefix) && (k.endsWith(".js", ignoreCase = true) || k.endsWith(".mjs", ignoreCase = true))
        } ?: entries.keys.firstOrNull {
            it.endsWith(".js", ignoreCase = true) || it.endsWith(".mjs", ignoreCase = true)
        }
        return jsKey?.let { entries[it]?.toString(Charsets.UTF_8) }.orEmpty()
    }

    private fun inferCategoryFromDrfxPath(entryPath: String): String? {
        val lower = entryPath.replace('\\', '/').lowercase(Locale.US)
        return when {
            lower.contains("edit/effects/") || lower.startsWith("effects/") -> "Effects"
            lower.contains("edit/generators/") || lower.startsWith("generators/") -> "Generators"
            lower.contains("edit/transitions/") || lower.startsWith("transitions/") -> "Transitions"
            lower.contains("lower third") || lower.contains("lowerthird") -> "Lower Thirds"
            lower.contains("callout") -> "Callouts"
            lower.contains("graph") || lower.contains("chart") -> "Graphs"
            lower.contains("edit/titles/") || lower.startsWith("titles/") -> "Titles"
            else -> null
        }
    }

    // =========================================================================
    // 2. SPEC-COMPLIANT `.ograf` & `.drfx` ARCHIVE EXPORT
    // =========================================================================

    /**
     * Exports an [OgrafManifest] as a spec-compliant EBU v1.0 `.ograf` ZIP containing `<id>.ograf.json` and `<id>.js`.
     * [OgrafManifest] からマニフェスト JSON と Shadow DOM Web Component JS を生成し `.ograf` ZIP として書き出します。
     */
    fun exportAsOgrafArchive(
        manifest: OgrafManifest,
        outFile: File
    ): Result<File> = runCatching {
        outFile.parentFile?.mkdirs()
        val safeId = sanitizeId(manifest.id.ifBlank { manifest.name }).ifBlank { "bookcut-ograf" }
        val manifestJson = buildOgrafManifestJsonString(manifest, "$safeId.js")
        val jsSource = buildOgrafWebComponentJs(manifest, safeId)

        ZipOutputStream(FileOutputStream(outFile).buffered()).use { zos ->
            putZipUtf8(zos, "$safeId.ograf.json", manifestJson)
            putZipUtf8(zos, "$safeId.js", jsSource)
        }
        outFile
    }

    /**
     * Packages an [InstalledTemplatePackage] into a `.drfx` ZIP structured under `Edit/<Category>/<Package>/`.
     * [InstalledTemplatePackage] を `Edit/<カテゴリ>/<パッケージ名>/` 階層の `.drfx` バンドルとして書き出します。
     */
    fun exportAsDrfxBundle(
        pkg: InstalledTemplatePackage,
        outFile: File
    ): Result<File> = runCatching {
        outFile.parentFile?.mkdirs()
        val safePkgFolder = sanitizeFolderName(pkg.packageName).ifBlank { "CustomTemplates" }
        val templates = if (pkg.templates.isNotEmpty()) {
            pkg.templates
        } else {
            listOf(
                OgrafManifest(
                    id = sanitizeId(pkg.packageName),
                    name = pkg.packageName,
                    author = pkg.author,
                    version = pkg.version
                )
            )
        }

        ZipOutputStream(FileOutputStream(outFile).buffered()).use { zos ->
            for (tpl in templates) {
                val editSubDir = when (tpl.category.lowercase(Locale.US)) {
                    "effects" -> "Edit/Effects"
                    "generators" -> "Edit/Generators"
                    "transitions" -> "Edit/Transitions"
                    else -> "Edit/Titles/OGraf"
                }
                val safeTplFolder = sanitizeFolderName(tpl.name).ifBlank { sanitizeId(tpl.id) }
                val safeId = sanitizeId(tpl.id.ifBlank { tpl.name }).ifBlank { "graphic" }

                if (pkg.sourceFormat.equals("Setting", ignoreCase = true) && pkg.fusionMacroComposition != null) {
                    val settingDir = editSubDir.removeSuffix("/OGraf")
                    val comp = pkg.fusionMacroComposition
                    val exposed = comp.nodes.flatMap { it.macroExposedInputs }
                    val settingContent = serializeFusionMacroSetting(
                        macroName = tpl.name,
                        nodes = comp.nodes,
                        pipes = comp.pipes,
                        exposedInputs = exposed,
                        asGroup = true
                    )
                    putZipUtf8(zos, "$settingDir/$safePkgFolder/$safeTplFolder.setting", settingContent)
                } else {
                    val dirPrefix = "$editSubDir/$safePkgFolder/$safeTplFolder"
                    val manifestJson = buildOgrafManifestJsonString(tpl, "$safeId.js")
                    val jsSource = buildOgrafWebComponentJs(tpl, safeId)
                    putZipUtf8(zos, "$dirPrefix/$safeId.ograf.json", manifestJson)
                    putZipUtf8(zos, "$dirPrefix/$safeId.js", jsSource)
                }
            }
        }
        outFile
    }

    private fun buildOgrafManifestJsonString(manifest: OgrafManifest, mainJsFile: String): String {
        val jsonObj = buildJsonObject {
            put("\$schema", "https://ograf.ebu.io/v1/specification/json-schemas/graphics/schema.json")
            put("id", manifest.id.ifBlank { "bookcut-ograf-1" })
            put("name", manifest.name)
            put("description", manifest.description)
            put("version", manifest.version)
            put("author", buildJsonObject { put("name", manifest.author) })
            put("main", mainJsFile)
            put("supportsRealTime", false)
            put("supportsNonRealTime", true)

            put("actionDurations", buildJsonObject {
                manifest.actionDurations.forEach { ad ->
                    if (ad.customActionId == null) {
                        put(ad.type, ad.durationMs)
                    }
                }
            })

            if (manifest.customActions.isNotEmpty()) {
                put("customActions", buildJsonArray {
                    manifest.customActions.forEach { ca ->
                        add(buildJsonObject {
                            put("id", ca.id)
                            put("name", ca.name)
                            put("description", ca.description)
                            put("durationMs", ca.durationMs)
                        })
                    }
                })
            }

            put("v_bookcut", buildJsonObject {
                put("duration", manifest.defaultClipDurationSeconds())
                put("category", manifest.category)
                put("builtInRendererStyle", manifest.builtInRendererStyle)
                put("actionDurations", buildJsonArray {
                    manifest.actionDurations.forEach { ad ->
                        add(buildJsonObject {
                            put("type", ad.type)
                            put("durationMs", ad.durationMs)
                            if (ad.customActionId != null) put("customActionId", ad.customActionId)
                        })
                    }
                })
                if (manifest.workshopLayers.isNotEmpty()) {
                    put("workshopLayers", buildJsonArray {
                        manifest.workshopLayers.forEach { layer ->
                            add(prettyJson.encodeToJsonElement(WorkshopLayerElement.serializer(), layer))
                        }
                    })
                }
            })

            put("schema", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    manifest.properties.take(20).forEach { prop ->
                        put(prop.key, buildPropertySchemaObject(prop))
                    }
                })
            })
        }
        return prettyJson.encodeToString(JsonObject.serializer(), jsonObj)
    }

    private fun buildPropertySchemaObject(prop: OgrafPropertySpec): JsonObject = buildJsonObject {
        put("type", prop.type)
        put("title", prop.title)
        when (prop.type) {
            "boolean" -> put("default", prop.defaultValue.equals("true", ignoreCase = true))
            "integer" -> put("default", prop.defaultValue.toIntOrNull() ?: 0)
            "number" -> put("default", prop.defaultValue.toDoubleOrNull() ?: 0.0)
            else -> put("default", prop.defaultValue)
        }
        if (prop.gddType.isNotBlank()) {
            put("gddType", prop.gddType)
        }
        if (prop.gddType == "color-rrggbb") {
            put("pattern", "^#[0-9a-fA-F]{6}$")
        } else if (prop.gddType == "color-rrggbbaa") {
            put("pattern", "^#[0-9a-fA-F]{8}$")
        }
        prop.minimum?.let { put("minimum", it) }
        prop.maximum?.let { put("maximum", it) }
        if (prop.enumValues.isNotEmpty()) {
            put("enum", buildJsonArray {
                prop.enumValues.forEach { add(JsonPrimitive(it)) }
            })
            if (prop.enumLabels.isNotEmpty()) {
                put("gddOptions", buildJsonObject {
                    put("labels", buildJsonObject {
                        prop.enumValues.forEachIndexed { idx, v ->
                            put(v, prop.enumLabels.getOrElse(idx) { v })
                        }
                    })
                })
            }
        }
    }

    private fun buildOgrafWebComponentJs(manifest: OgrafManifest, safeId: String): String {
        if (manifest.rawJavaScriptSource.isNotBlank() && manifest.rawJavaScriptSource.contains("goToTime")) {
            return manifest.rawJavaScriptSource
        }
        val playMs = manifest.actionDurations.firstOrNull { it.type == "playAction" }?.durationMs ?: 800L
        val stopMs = manifest.actionDurations.firstOrNull { it.type == "stopAction" }?.durationMs ?: 500L
        val defaultsJson = buildJsonObject {
            manifest.properties.forEach { p -> put(p.key, p.defaultValue) }
        }.toString()
        val firstTextKey = manifest.properties.firstOrNull {
            it.type == "string" && !it.gddType.startsWith("color")
        }?.key ?: "headline"
        val secondTextKey = manifest.properties.filter {
            it.type == "string" && !it.gddType.startsWith("color")
        }.getOrNull(1)?.key ?: "subtitle"
        val primaryColorKey = manifest.properties.firstOrNull {
            it.gddType.startsWith("color")
        }?.key ?: "primaryColor"
        val cleanDocName = manifest.name.replace("*/", "")
        val escapedJsFallbackTitle = manifest.name.replace("\\", "\\\\").replace("\"", "\\\"")

        return """
/**
 * EBU OGraf v1.0 Non-Real-Time (NRT) Web Component for BookCut Studio
 * Template: $cleanDocName (${manifest.id})
 */
class BookCutOgrafGraphic extends HTMLElement {
    constructor() {
        super();
        this._shadow = this.attachShadow({ mode: "open" });
        this._state = Object.assign({}, $defaultsJson);
        this._schedule = [];
        this._timestampMs = 0;
        this._playDurationMs = $playMs;
        this._stopDurationMs = $stopMs;
        this._disposed = false;
    }

    async load(params = {}) {
        if (params && params.data && typeof params.data === "object") {
            Object.assign(this._state, params.data);
        }
        this._shadow.innerHTML = `
            <style>
                :host {
                    position: relative;
                    display: block;
                    width: 100%;
                    height: 100%;
                    overflow: hidden;
                    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                    pointer-events: none;
                }
                .ograf-stage {
                    position: absolute;
                    left: 6%;
                    right: 6%;
                    bottom: 10%;
                    display: flex;
                    flex-direction: column;
                    gap: 8px;
                    transform-origin: left bottom;
                    will-change: transform, opacity;
                }
                .ograf-accent {
                    height: 5px;
                    border-radius: 3px;
                    background: var(--ograf-accent, #EE5340);
                }
                .ograf-card {
                    background: rgba(17, 22, 34, 0.92);
                    border-left: 6px solid var(--ograf-accent, #EE5340);
                    border-radius: 10px;
                    padding: 18px 24px;
                    color: #FFFFFF;
                    box-shadow: 0 12px 32px rgba(0, 0, 0, 0.45);
                }
                .ograf-headline {
                    font-size: clamp(22px, 3.2vw, 48px);
                    font-weight: 800;
                    letter-spacing: 0.02em;
                    line-height: 1.15;
                }
                .ograf-sub {
                    margin-top: 6px;
                    font-size: clamp(14px, 1.8vw, 24px);
                    color: #C8D2E4;
                }
            </style>
            <div class="ograf-stage" id="stage">
                <div class="ograf-accent" id="accent"></div>
                <div class="ograf-card" id="card">
                    <div class="ograf-headline" id="headline"></div>
                    <div class="ograf-sub" id="sub"></div>
                </div>
            </div>
        `;
        this._renderAtTime(this._timestampMs);
        return { statusCode: 200 };
    }

    async dispose() {
        this._disposed = true;
        this._shadow.innerHTML = "";
        return { statusCode: 200 };
    }

    async playAction(params = {}) {
        this._renderAtTime(this._playDurationMs);
        return { statusCode: 200 };
    }

    async stopAction(params = {}) {
        this._renderAtTime(0);
        return { statusCode: 200 };
    }

    async updateAction(params = {}) {
        if (params && params.data && typeof params.data === "object") {
            Object.assign(this._state, params.data);
        }
        this._renderAtTime(this._timestampMs);
        return { statusCode: 200 };
    }

    async customAction(params = {}) {
        this._lastCustomActionId = params ? params.id : null;
        this._renderAtTime(this._timestampMs);
        return { statusCode: 200 };
    }

    async setActionsSchedule(params = {}) {
        const list = (params && Array.isArray(params.schedule)) ? params.schedule : (Array.isArray(params) ? params : []);
        this._schedule = list.slice();
        return { statusCode: 200 };
    }

    async goToTime(params = {}) {
        const ts = (params && typeof params.timestamp === "number") ? params.timestamp : 0;
        this._timestampMs = Math.max(0, ts);
        this._renderAtTime(this._timestampMs);
        return { statusCode: 200 };
    }

    _renderAtTime(tsMs) {
        if (this._disposed) return;
        const stage = this._shadow.getElementById("stage");
        const headlineEl = this._shadow.getElementById("headline");
        const subEl = this._shadow.getElementById("sub");
        if (!stage || !headlineEl || !subEl) return;

        let playStart = 0;
        let stopStart = Infinity;
        for (const item of this._schedule) {
            const actionName = item.action || item.type || "";
            const itemTs = typeof item.timestamp === "number" ? item.timestamp : 0;
            if (actionName === "playAction") playStart = itemTs;
            if (actionName === "stopAction") stopStart = itemTs;
        }

        const introRaw = tsMs < playStart ? 0 : Math.min(1, (tsMs - playStart) / Math.max(1, this._playDurationMs));
        const introEase = 1 - Math.pow(1 - introRaw, 3);
        const exitRaw = tsMs < stopStart ? 0 : Math.min(1, (tsMs - stopStart) / Math.max(1, this._stopDurationMs));
        const visibility = Math.max(0, Math.min(1, introEase * (1 - exitRaw)));

        const accent = this._state["$primaryColorKey"] || "#EE5340";
        stage.style.setProperty("--ograf-accent", accent);
        stage.style.opacity = String(visibility.toFixed(4));
        stage.style.transform = "translateY(" + ((1 - visibility) * 32).toFixed(2) + "px)";

        headlineEl.textContent = String(this._state["$firstTextKey"] ?? "$escapedJsFallbackTitle");
        subEl.textContent = String(this._state["$secondTextKey"] ?? "");
    }
}

const tagName = "ograf-${safeId.take(36)}";
if (typeof customElements !== "undefined" && !customElements.get(tagName)) {
    customElements.define(tagName, BookCutOgrafGraphic);
}
export default BookCutOgrafGraphic;
""".trimIndent()
    }

    // =========================================================================
    // 3. NODE MACRO / GROUP `.setting` SERIALIZER & PARSER
    // =========================================================================

    /**
     * Serializes a node subgraph, exposed `InstanceInput` controls, and `AnimCurves` modifiers into `.setting` Lua format.
     * ノード部分グラフ・公開 `InstanceInput`・`AnimCurves` モディファイアを `.setting` Lua テーブル形式へ変換します。
     */
    fun serializeFusionMacroSetting(
        macroName: String,
        nodes: List<FusionNode>,
        pipes: List<FusionPipe>,
        exposedInputs: List<MacroExposedInput>,
        asGroup: Boolean = true
    ): String {
        val opClass = if (asGroup) "GroupOperator" else "MacroOperator"
        val safeMacroIdent = sanitizeLuaIdentifier(macroName).ifBlank { "CustomMacro1" }
        val activeNodes = nodes.filter { it.type != FusionNodeType.MEDIA_IN && it.type != FusionNodeType.MEDIA_OUT }
            .ifEmpty { nodes }
        val nodesById = nodes.associateBy { it.id }

        val firstProc = activeNodes.firstOrNull()
        val lastProc = activeNodes.lastOrNull()

        val sb = StringBuilder(2048)
        sb.appendLine("{")
        sb.appendLine("\tTools = ordered() {")
        sb.appendLine("\t\t$safeMacroIdent = $opClass {")
        sb.appendLine("\t\t\tCtrlWZoom = false,")
        sb.appendLine("\t\t\tNameSet = true,")
        sb.appendLine("\t\t\tCustomData = {")
        sb.appendLine("\t\t\t\tGeneratorVersion = \"1.0.0\",")
        sb.appendLine("\t\t\t\tMacroDisplayName = \"${escapeLuaString(macroName)}\",")
        sb.appendLine("\t\t\t},")

        // Inputs table (MainInput1 + exposed MacroExposedInputs)
        sb.appendLine("\t\t\tInputs = ordered() {")
        if (firstProc != null && firstProc.type !in setOf(FusionNodeType.BACKGROUND, FusionNodeType.FAST_NOISE, FusionNodeType.TEXT_PLUS)) {
            val firstIdent = sanitizeLuaIdentifier(firstProc.name).ifBlank { firstProc.id }
            sb.appendLine("\t\t\t\tMainInput1 = InstanceInput {")
            sb.appendLine("\t\t\t\t\tSourceOp = \"$firstIdent\",")
            sb.appendLine("\t\t\t\t\tSource = \"Input\",")
            sb.appendLine("\t\t\t\t},")
        }
        exposedInputs.forEachIndexed { idx, exp ->
            val srcNode = nodesById[exp.sourceNodeId]
            val srcOpName = sanitizeLuaIdentifier(srcNode?.name ?: exp.sourceNodeId).ifBlank { "Tool1" }
            val inputKey = sanitizeLuaIdentifier(exp.inputId.ifBlank { "Input${idx + 1}" })
            sb.appendLine("\t\t\t\t$inputKey = InstanceInput {")
            sb.appendLine("\t\t\t\t\tSourceOp = \"$srcOpName\",")
            sb.appendLine("\t\t\t\t\tSource = \"${escapeLuaString(exp.sourceParamKey)}\",")
            sb.appendLine("\t\t\t\t\tName = \"${escapeLuaString(exp.label)}\",")
            val numDef = exp.defaultValue.toFloatOrNull()
            if (numDef != null) {
                sb.appendLine("\t\t\t\t\tDefault = ${String.format(Locale.US, "%.4f", numDef)},")
                sb.appendLine("\t\t\t\t\tMinScale = ${String.format(Locale.US, "%.4f", exp.minVal)},")
                sb.appendLine("\t\t\t\t\tMaxScale = ${String.format(Locale.US, "%.4f", exp.maxVal)},")
            } else if (exp.defaultValue.isNotEmpty()) {
                sb.appendLine("\t\t\t\t\tDefaultText = \"${escapeLuaString(exp.defaultValue)}\",")
            }
            sb.appendLine("\t\t\t\t},")
        }
        sb.appendLine("\t\t\t},")

        // Outputs table
        if (lastProc != null) {
            val lastIdent = sanitizeLuaIdentifier(lastProc.name).ifBlank { lastProc.id }
            sb.appendLine("\t\t\tOutputs = {")
            sb.appendLine("\t\t\t\tMainOutput1 = InstanceOutput {")
            sb.appendLine("\t\t\t\t\tSourceOp = \"$lastIdent\",")
            sb.appendLine("\t\t\t\t\tSource = \"Output\",")
            sb.appendLine("\t\t\t\t},")
            sb.appendLine("\t\t\t},")
        }
        sb.appendLine("\t\t\tViewInfo = GroupInfo { Pos = { 0, 0 } },")

        // Sub-Tools ordered table + AnimCurves modifiers
        sb.appendLine("\t\t\tTools = ordered() {")
        val animModifiers = ArrayList<Pair<String, AnimCurveModifierSpec>>()

        for (node in activeNodes) {
            val toolIdent = sanitizeLuaIdentifier(node.name).ifBlank { sanitizeLuaIdentifier(node.id) }
            val fusionClass = fusionLuaToolClass(node.type)
            sb.appendLine("\t\t\t\t$toolIdent = $fusionClass {")
            sb.appendLine("\t\t\t\t\tInputs = {")

            // Upstream pipes into this node
            pipes.filter { it.toNodeId == node.id }.forEach { p ->
                val fromNode = nodesById[p.fromNodeId]
                if (fromNode != null && fromNode.type != FusionNodeType.MEDIA_IN) {
                    val fromIdent = sanitizeLuaIdentifier(fromNode.name).ifBlank { fromNode.id }
                    val inField = when (p.toPortRole) {
                        FusionPortRole.GREEN_SECONDARY_FG -> "Foreground"
                        FusionPortRole.BLUE_EFFECT_MASK -> "EffectMask"
                        FusionPortRole.PINK_GARBAGE_MASK -> "GarbageMatte"
                        else -> if (node.type == FusionNodeType.MERGE) "Background" else "Input"
                    }
                    sb.appendLine("\t\t\t\t\t\t$inField = Input { SourceOp = \"$fromIdent\", Source = \"Output\" },")
                }
            }

            if (node.type == FusionNodeType.TEXT_PLUS) {
                sb.appendLine("\t\t\t\t\t\tStyledText = Input { Value = \"${escapeLuaString(node.styledText)}\" },")
                sb.appendLine("\t\t\t\t\t\tSize = Input { Value = ${fmtNum(node.textSize)} },")
                sb.appendLine("\t\t\t\t\t\tFont = Input { Value = \"${escapeLuaString(node.textFontFamily)}\" },")
                if (node.textBackgroundEnabled) {
                    sb.appendLine("\t\t\t\t\t\tEnabled4 = Input { Value = 1 },")
                    sb.appendLine("\t\t\t\t\t\tOpacity4 = Input { Value = ${fmtNum(node.textBackgroundOpacity)} },")
                }
                if (node.textOuterOutlineEnabled) {
                    sb.appendLine("\t\t\t\t\t\tEnabled5 = Input { Value = 1 },")
                    sb.appendLine("\t\t\t\t\t\tThickness5 = Input { Value = ${fmtNum(node.textOuterOutlineWidth)} },")
                }
            } else {
                sb.appendLine("\t\t\t\t\t\tSize = Input { Value = ${fmtNum(node.size)} },")
            }
            sb.appendLine("\t\t\t\t\t\tCenter = Input { Value = { ${fmtNum(node.centerX)}, ${fmtNum(node.centerY)} } },")
            sb.appendLine("\t\t\t\t\t\tAngle = Input { Value = ${fmtNum(node.angle)} },")
            sb.appendLine("\t\t\t\t\t\tBlend = Input { Value = ${fmtNum(node.blend)} },")

            node.animCurves.forEach { (paramKey, spec) ->
                val modIdent = "${toolIdent}_${sanitizeLuaIdentifier(paramKey)}_AnimCurves"
                animModifiers.add(modIdent to spec)
                sb.appendLine("\t\t\t\t\t\t${sanitizeLuaIdentifier(paramKey)} = Input { SourceOp = \"$modIdent\", Source = \"Value\" },")
            }

            sb.appendLine("\t\t\t\t\t},")
            sb.appendLine("\t\t\t\t\tViewInfo = OperatorInfo { Pos = { ${node.gridX.toInt()}, ${node.gridY.toInt()} } },")
            sb.appendLine("\t\t\t\t},")
        }

        for ((modIdent, spec) in animModifiers) {
            sb.appendLine("\t\t\t\t$modIdent = LUTLookup {")
            sb.appendLine("\t\t\t\t\tCtrlWShown = false,")
            sb.appendLine("\t\t\t\t\tInputs = {")
            sb.appendLine("\t\t\t\t\t\tSource = Input { Value = FuID { \"${spec.source.label}\" } },")
            sb.appendLine("\t\t\t\t\t\tCurve = Input { Value = FuID { \"${spec.curveType.label}\" } },")
            sb.appendLine("\t\t\t\t\t\tEaseIn = Input { Value = FuID { \"${spec.easeIn.label}\" } },")
            sb.appendLine("\t\t\t\t\t\tEaseOut = Input { Value = FuID { \"${spec.easeOut.label}\" } },")
            sb.appendLine("\t\t\t\t\t\tMirror = Input { Value = ${if (spec.mirror) 1 else 0} },")
            sb.appendLine("\t\t\t\t\t\tInvert = Input { Value = ${if (spec.invert) 1 else 0} },")
            sb.appendLine("\t\t\t\t\t\tScale = Input { Value = ${fmtNum(spec.scale)} },")
            sb.appendLine("\t\t\t\t\t\tOffset = Input { Value = ${fmtNum(spec.offset)} },")
            sb.appendLine("\t\t\t\t\t\tClipLow = Input { Value = ${if (spec.clipLow) 1 else 0} },")
            sb.appendLine("\t\t\t\t\t\tClipHigh = Input { Value = ${if (spec.clipHigh) 1 else 0} },")
            sb.appendLine("\t\t\t\t\t\tTimeScale = Input { Value = ${fmtNum(spec.timeScale)} },")
            sb.appendLine("\t\t\t\t\t\tTimeOffset = Input { Value = ${fmtNum(spec.timeOffset)} },")
            sb.appendLine("\t\t\t\t\t},")
            sb.appendLine("\t\t\t\t},")
        }

        sb.appendLine("\t\t\t},")
        sb.appendLine("\t\t},")
        sb.appendLine("\t},")
        sb.append("}")
        return sb.toString()
    }

    /**
     * Parses exposed `InstanceInput` schemas and preview metadata from a `MacroOperator` / `GroupOperator` `.setting` text.
     * `.setting` テキストから `InstanceInput` パラメータ定義とプレビュー用 [OgrafManifest] メタデータを抽出します。
     */
    fun parseFusionSettingFile(
        settingText: String,
        fallbackName: String
    ): OgrafManifest {
        val displayNameMatch = Regex("""MacroDisplayName\s*=\s*"([^"]+)"""").find(settingText)
        val opHeaderMatch = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(?:MacroOperator|GroupOperator)\s*\{""").find(settingText)
        val firstToolMatch = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(?:TextPlus|Transform|Merge|Blur|BrightnessContrast|ColorCorrector|Dissolve|Background)\s*\{""").find(settingText)

        val resolvedName = displayNameMatch?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
            ?: opHeaderMatch?.groupValues?.get(1)?.let(::humanizeCamelCase)
            ?: fallbackName.ifBlank { firstToolMatch?.groupValues?.get(1) ?: "Node Macro" }

        val properties = ArrayList<OgrafPropertySpec>(20)
        val instanceInputRegex = Regex("""([A-Za-z0-9_]+)\s*=\s*InstanceInput\s*\{([^{}]*)\}""")
        for (match in instanceInputRegex.findAll(settingText)) {
            if (properties.size >= 20) break
            val inputKey = match.groupValues[1]
            if (inputKey.startsWith("MainInput", ignoreCase = true)) continue
            val body = match.groupValues[2]
            val sourceParam = Regex("""Source\s*=\s*"([^"]+)"""").find(body)?.groupValues?.get(1) ?: inputKey
            val customLabel = Regex("""Name\s*=\s*"([^"]+)"""").find(body)?.groupValues?.get(1)
                ?: humanizeCamelCase(sourceParam)
            val defText = Regex("""DefaultText\s*=\s*"([^"]*)"""").find(body)?.groupValues?.get(1)
            val defNum = Regex("""Default\s*=\s*([-+]?[0-9]*\.?[0-9]+)""").find(body)?.groupValues?.get(1)
            val minScale = Regex("""MinScale\s*=\s*([-+]?[0-9]*\.?[0-9]+)""").find(body)?.groupValues?.get(1)?.toFloatOrNull()
            val maxScale = Regex("""MaxScale\s*=\s*([-+]?[0-9]*\.?[0-9]+)""").find(body)?.groupValues?.get(1)?.toFloatOrNull()

            val isText = defText != null || sourceParam.contains("Text", ignoreCase = true) || sourceParam.equals("Font", ignoreCase = true)
            val isColor = sourceParam.contains("Color", ignoreCase = true) || sourceParam.equals("Red", ignoreCase = true)
            properties.add(
                OgrafPropertySpec(
                    key = inputKey,
                    title = customLabel,
                    type = if (isText || isColor) "string" else "number",
                    gddType = when {
                        isColor -> "color-rrggbb"
                        isText -> "single-line"
                        else -> "single-line"
                    },
                    defaultValue = defText ?: defNum ?: if (isText) resolvedName else "1.0",
                    minimum = minScale,
                    maximum = maxScale
                )
            )
        }

        // If raw single-tool `.setting` without `InstanceInput` wrapper, extract StyledText / Size / Blend
        val styledTextVal = Regex("""StyledText\s*=\s*Input\s*\{\s*Value\s*=\s*"([^"]*)"""").find(settingText)?.groupValues?.get(1)
        if (properties.isEmpty()) {
            if (styledTextVal != null) {
                properties.add(OgrafPropertySpec("styledText", "Styled Text", "string", "single-line", styledTextVal))
            }
            val sizeVal = Regex("""Size\s*=\s*Input\s*\{\s*Value\s*=\s*([-+]?[0-9]*\.?[0-9]+)""").find(settingText)?.groupValues?.get(1)
            if (sizeVal != null) {
                properties.add(OgrafPropertySpec("size", "Size", "number", "single-line", sizeVal, 0.05f, 4.0f))
            }
            properties.add(OgrafPropertySpec("accentColor", "Accent Color", "string", "color-rrggbb", "#EE5340"))
        }

        val hasTextPlus = settingText.contains("TextPlus", ignoreCase = true) || styledTextVal != null
        val hasTransition = settingText.contains("\"Transition\"") || settingText.contains("Dissolve")
        val category = when {
            hasTransition -> "Transitions"
            hasTextPlus -> "Titles"
            else -> "Effects"
        }

        val firstTextProp = properties.firstOrNull { it.type == "string" && !it.gddType.startsWith("color") }
        val previewLayer = WorkshopLayerElement(
            id = "macro_preview_text",
            layerType = "Text",
            name = resolvedName,
            textValue = firstTextProp?.defaultValue ?: styledTextVal ?: resolvedName,
            boundPropertyKey = firstTextProp?.key ?: "",
            xNorm = 0.50f,
            yNorm = 0.52f,
            widthNorm = 0.68f,
            heightNorm = 0.14f,
            fontSizeSp = 52f,
            bold = true,
            fillColorHex = "#FFFFFF",
            bgColorHex = "#141822",
            bgOpacity = 0.78f,
            cornerRadius = 12f,
            introMotion = "PopScale",
            outroMotion = "FadeBlur"
        )

        return OgrafManifest(
            id = "macro-${sanitizeId(resolvedName)}",
            name = resolvedName,
            description = "Node Macro (.setting) — ${properties.size} exposed control(s)",
            author = "Node Macro Importer",
            version = "1.0.0",
            category = category,
            durationSeconds = 5.0,
            supportsNonRealTime = true,
            properties = properties,
            actionDurations = listOf(
                OgrafActionDuration("playAction", 700L),
                OgrafActionDuration("stopAction", 450L)
            ),
            builtInRendererStyle = "WorkshopLayers",
            workshopLayers = listOf(previewLayer)
        )
    }

    private fun extractBalancedLuaBlock(src: String, openBraceIdx: Int): String {
        if (openBraceIdx !in src.indices || src[openBraceIdx] != '{') return ""
        var depth = 0
        var inQuotes = false
        var idx = openBraceIdx
        while (idx < src.length) {
            val ch = src[idx]
            if (ch == '"' && (idx == 0 || src[idx - 1] != '\\')) {
                inQuotes = !inQuotes
            } else if (!inQuotes) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        return src.substring(openBraceIdx, idx + 1)
                    }
                }
            }
            idx++
        }
        return src.substring(openBraceIdx)
    }

    internal fun parseFusionSettingComposition(
        settingText: String,
        manifest: OgrafManifest = OgrafManifest(id = "setting_macro", name = "Setting Macro")
    ): FusionComposition {
        val subNodes = ArrayList<FusionNode>()
        val mediaIn = FusionNode(id = "mediain1", name = "MediaIn1", type = FusionNodeType.MEDIA_IN, gridX = 80f, gridY = 140f)
        subNodes.add(mediaIn)

        val numInputRegex = { fieldName: String ->
            Regex("""\b$fieldName\s*=\s*Input\s*\{\s*Value\s*=\s*([-+]?[0-9]*\.?[0-9]+)""")
        }
        val strInputRegex = { fieldName: String ->
            Regex("""\b$fieldName\s*=\s*Input\s*\{\s*Value\s*=\s*"([^"]*)"""")
        }
        val centerInputRegex = Regex("""\bCenter\s*=\s*Input\s*\{\s*Value\s*=\s*\{\s*([-+]?[0-9]*\.?[0-9]+)\s*,\s*([-+]?[0-9]*\.?[0-9]+)\s*\}""")

        val toolHeaderRegex = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(TextPlus|Transform|Merge|Blur|Glow|SoftGlow|BrightnessContrast|ColorCorrector|Dissolve|Background|FastNoise)\s*\{""")
        var gx = 230f
        for (m in toolHeaderRegex.findAll(settingText)) {
            val tName = m.groupValues[1]
            val tClass = m.groupValues[2]
            val toolBody = extractBalancedLuaBlock(settingText, m.range.last)
            val nType = when (tClass) {
                "TextPlus" -> FusionNodeType.TEXT_PLUS
                "Transform" -> FusionNodeType.TRANSFORM
                "Merge" -> FusionNodeType.MERGE
                "Blur" -> FusionNodeType.BLUR
                "Glow" -> FusionNodeType.GLOW
                "SoftGlow" -> FusionNodeType.SOFT_GLOW
                "BrightnessContrast" -> FusionNodeType.BRIGHTNESS_CONTRAST
                "ColorCorrector" -> FusionNodeType.COLOR_CORRECTOR
                "Dissolve" -> FusionNodeType.DISSOLVE
                "Background" -> FusionNodeType.BACKGROUND
                "FastNoise" -> FusionNodeType.FAST_NOISE
                else -> FusionNodeType.TRANSFORM
            }
            val id = tName.lowercase(Locale.US)
            val parsedSize = numInputRegex("Size").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull()
            val parsedAngle = numInputRegex("Angle").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull()
            val parsedBlend = numInputRegex("Blend").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull()
            val centerMatch = centerInputRegex.find(toolBody)
            val parsedCx = centerMatch?.groupValues?.get(1)?.toFloatOrNull()
            val parsedCy = centerMatch?.groupValues?.get(2)?.toFloatOrNull()
            val parsedBlur = (
                numInputRegex("XBlurSize").find(toolBody)
                    ?: numInputRegex("BlurSize").find(toolBody)
                    ?: numInputRegex("XGlowSize").find(toolBody)
                    ?: numInputRegex("GlowSize").find(toolBody)
                )?.groupValues?.get(1)?.toFloatOrNull()
            val parsedGlow = (numInputRegex("Glow").find(toolBody) ?: numInputRegex("Gain").find(toolBody))
                ?.groupValues?.get(1)?.toFloatOrNull()
            val parsedContrast = numInputRegex("Contrast").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull()
            val parsedSat = numInputRegex("Saturation").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull()
            val parsedBright = numInputRegex("Brightness").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull()
            val parsedLift = numInputRegex("Lift").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull()
            val parsedGamma = numInputRegex("Gamma").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull()

            var node = if (nType == FusionNodeType.TEXT_PLUS) {
                val txt = strInputRegex("StyledText").find(toolBody)?.groupValues?.get(1)
                    ?: Regex("""StyledText\s*=\s*Input\s*\{\s*Value\s*=\s*"([^"]*)"""").find(settingText)?.groupValues?.get(1)
                    ?: manifest.name
                val fontFam = strInputRegex("Font").find(toolBody)?.groupValues?.get(1) ?: "Sans-Serif"
                val bgEn = (numInputRegex("Enabled4").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f) > 0.5f
                val bgOp = numInputRegex("Opacity4").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull() ?: 0.7f
                val outEn = (numInputRegex("Enabled5").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f) > 0.5f
                val outThick = numInputRegex("Thickness5").find(toolBody)?.groupValues?.get(1)?.toFloatOrNull() ?: 5f
                FusionNode(
                    id = id,
                    name = tName,
                    type = nType,
                    gridX = gx,
                    gridY = 80f,
                    styledText = txt,
                    textSize = parsedSize ?: 0.08f,
                    textFontFamily = fontFam,
                    textBackgroundEnabled = bgEn,
                    textBackgroundOpacity = bgOp,
                    textOuterOutlineEnabled = outEn,
                    textOuterOutlineWidth = outThick
                )
            } else {
                FusionNode(
                    id = id,
                    name = tName,
                    type = nType,
                    gridX = gx,
                    gridY = 140f,
                    size = parsedSize ?: 1f
                )
            }
            if (parsedCx != null && parsedCy != null) node = node.copy(centerX = parsedCx, centerY = parsedCy)
            if (parsedAngle != null) node = node.copy(angle = parsedAngle)
            if (parsedBlend != null) node = node.copy(blend = parsedBlend)
            if (parsedBlur != null) node = node.copy(blurSize = parsedBlur)
            if (parsedGlow != null && (nType == FusionNodeType.GLOW || nType == FusionNodeType.SOFT_GLOW)) {
                node = node.copy(glowStrength = parsedGlow)
            }
            if (parsedContrast != null) node = node.copy(ccContrast = parsedContrast)
            if (parsedSat != null) node = node.copy(ccSaturation = parsedSat)
            if (parsedBright != null) node = node.copy(ccBrightness = parsedBright)
            if (parsedLift != null) node = node.copy(ccLift = parsedLift)
            if (parsedGamma != null) node = node.copy(ccGamma = parsedGamma)

            // Attach AnimCurves if referenced
            val hasAnim = settingText.contains("${tName}_") && settingText.contains("LUTLookup")
            val finalNode = if (hasAnim) {
                val srcStr = Regex("""Source\s*=\s*Input\s*\{\s*Value\s*=\s*FuID\s*\{\s*"([^"]+)"""").find(settingText)?.groupValues?.get(1)
                val easeOutStr = Regex("""EaseOut\s*=\s*Input\s*\{\s*Value\s*=\s*FuID\s*\{\s*"([^"]+)"""").find(settingText)?.groupValues?.get(1)
                val srcEnum = AnimCurveSource.entries.firstOrNull { it.label.equals(srcStr, true) } ?: AnimCurveSource.DURATION
                val eoEnum = AnimEasePreset.entries.firstOrNull { it.label.equals(easeOutStr, true) } ?: AnimEasePreset.CUBIC
                node.copy(
                    animCurves = mapOf(
                        "size" to AnimCurveModifierSpec(source = srcEnum, curveType = AnimCurveType.EASING, easeOut = eoEnum)
                    )
                )
            } else node
            subNodes.add(finalNode)
            gx += 140f
        }

        if (subNodes.size == 1) {
            subNodes.add(
                FusionNode(
                    id = "xf_macro1",
                    name = "Transform1",
                    type = FusionNodeType.TRANSFORM,
                    gridX = 240f,
                    gridY = 140f
                )
            )
            gx = 380f
        }

        val mediaOut = FusionNode(id = "mediaout1", name = "MediaOut1", type = FusionNodeType.MEDIA_OUT, gridX = gx, gridY = 140f)
        subNodes.add(mediaOut)

        val pipes = ArrayList<FusionPipe>()
        var prevId = mediaIn.id
        var i = 1
        while (i < subNodes.size) {
            val cur = subNodes[i]
            if (cur.type == FusionNodeType.TEXT_PLUS) {
                val nextNode = subNodes.getOrNull(i + 1)
                if (nextNode != null && nextNode.type == FusionNodeType.MERGE) {
                    pipes.add(FusionPipe("p_${prevId}_${nextNode.id}", prevId, nextNode.id, FusionPortRole.YELLOW_PRIMARY_BG))
                    pipes.add(FusionPipe("p_${cur.id}_${nextNode.id}", cur.id, nextNode.id, FusionPortRole.GREEN_SECONDARY_FG))
                    prevId = nextNode.id
                    i += 2
                } else {
                    val mergeId = "merge_auto_$i"
                    val mergeNode = FusionNode(id = mergeId, name = "Merge$i", type = FusionNodeType.MERGE, gridX = cur.gridX, gridY = 140f)
                    pipes.add(FusionPipe("p_${prevId}_$mergeId", prevId, mergeId, FusionPortRole.YELLOW_PRIMARY_BG))
                    pipes.add(FusionPipe("p_${cur.id}_$mergeId", cur.id, mergeId, FusionPortRole.GREEN_SECONDARY_FG))
                    subNodes.add(i + 1, mergeNode)
                    prevId = mergeId
                    i += 2
                }
            } else {
                pipes.add(FusionPipe("p_${prevId}_${cur.id}", prevId, cur.id, FusionPortRole.YELLOW_PRIMARY_BG))
                prevId = cur.id
                i++
            }
        }
        if (prevId != mediaOut.id) {
            pipes.add(FusionPipe("p_${prevId}_out", prevId, mediaOut.id, FusionPortRole.YELLOW_PRIMARY_BG))
        }

        return FusionComposition(
            nodes = subNodes,
            pipes = pipes,
            viewer1NodeId = mediaIn.id,
            viewer2NodeId = mediaOut.id,
            selectedNodeId = subNodes.getOrNull(1)?.id ?: mediaIn.id
        )
    }

    // =========================================================================
    // 4. ZIP & STRING UTILITIES
    // =========================================================================

    private fun isZipMagic(file: File): Boolean {
        if (file.length() < 4L) return false
        return try {
            file.inputStream().use { ins ->
                val b0 = ins.read()
                val b1 = ins.read()
                val b2 = ins.read()
                val b3 = ins.read()
                b0 == 0x50 && b1 == 0x4B && (b2 == 0x03 || b2 == 0x05 || b2 == 0x07) && (b3 == 0x04 || b3 == 0x06 || b3 == 0x08)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun readZipEntriesToMemory(zipBytes: ByteArray, extractToDir: File?): LinkedHashMap<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        val canonicalRoot = extractToDir?.canonicalPath
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val cleanName = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory &&
                    cleanName.isNotEmpty() &&
                    !cleanName.startsWith("__MACOSX/") &&
                    !cleanName.substringAfterLast('/').startsWith("._")
                ) {
                    val data = zis.readBytes()
                    map[cleanName] = data
                    if (extractToDir != null && canonicalRoot != null) {
                        val target = File(extractToDir, cleanName)
                        if (target.canonicalPath.startsWith(canonicalRoot + File.separator)) {
                            target.parentFile?.mkdirs()
                            target.writeBytes(data)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return map
    }

    private fun putZipUtf8(zos: ZipOutputStream, entryPath: String, content: String) {
        val entry = ZipEntry(entryPath.replace('\\', '/'))
        zos.putNextEntry(entry)
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun fusionLuaToolClass(type: FusionNodeType): String = when (type) {
        FusionNodeType.TEXT_PLUS -> "TextPlus"
        FusionNodeType.TRANSFORM -> "Transform"
        FusionNodeType.MERGE -> "Merge"
        FusionNodeType.DISSOLVE -> "Dissolve"
        FusionNodeType.BACKGROUND -> "Background"
        FusionNodeType.FAST_NOISE -> "FastNoise"
        FusionNodeType.BLUR -> "Blur"
        FusionNodeType.DIRECTIONAL_BLUR -> "DirectionalBlur"
        FusionNodeType.GLOW -> "Glow"
        FusionNodeType.SOFT_GLOW -> "SoftGlow"
        FusionNodeType.COLOR_CORRECTOR -> "ColorCorrector"
        FusionNodeType.BRIGHTNESS_CONTRAST -> "BrightnessContrast"
        FusionNodeType.RECTANGLE_MASK -> "RectangleMask"
        FusionNodeType.ELLIPSE_MASK -> "EllipseMask"
        FusionNodeType.POLYGON_MASK -> "Polygon"
        FusionNodeType.DELTA_KEYER -> "DeltaKeyer"
        else -> type.label.filter { it.isLetterOrDigit() }.ifBlank { "Transform" }
    }

    private fun stripTemplateExtensions(fileName: String): String {
        var s = fileName.trim()
        val suffixes = listOf(".ograf.json", ".ograf", ".drfx", ".lottie", ".setting", ".json", ".zip")
        for (ext in suffixes) {
            if (s.lowercase(Locale.US).endsWith(ext)) {
                s = s.dropLast(ext.length)
                break
            }
        }
        return s.ifBlank { "Template" }
    }

    private fun sanitizeId(raw: String): String =
        raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')

    private fun sanitizeFileStem(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_')

    private fun sanitizeFolderName(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|]+"), "_").trim()

    private fun sanitizeLuaIdentifier(raw: String): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9_]+"), "")
        if (cleaned.isEmpty()) return ""
        return if (cleaned[0].isDigit()) "_$cleaned" else cleaned
    }

    private fun escapeLuaString(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")

    private fun humanizeCamelCase(raw: String): String =
        raw.replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replace('_', ' ')
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }

    private fun fmtNum(v: Float): String =
        String.format(Locale.US, "%.4f", if (v.isFinite()) v else 0f)
}
