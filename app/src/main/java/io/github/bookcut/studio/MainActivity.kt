/**
 * Main Desktop Window Activity, SAF Document Bridge, and Multi-Window Drag-and-Drop Host for BookCut Studio.
 *
 * Architectural Role:
 * - Hosts the root Compose [ResolveStudioShell] inside a freeform-resizable desktop window without recreating
 *   playback/editor state across resize, maximize, or multi-display docking events.
 * - Bridges ViewModel file requests to Android Storage Access Framework (`OpenMultipleDocuments`, `OpenDocument`,
 *   `OpenDocumentTree`, `CreateDocument`), runtime media/microphone permissions, and `MediaStore` export sharing.
 * - Retains session-lifetime [DragAndDropPermissions] for cross-window drops and inspects incoming `content://` URIs
 *   (`Os.lseek` seekability probe + obfuscated segment recovery) so multi-GB 4K/8K footage streams directly via FD
 *   while non-seekable pipes stage safely to app storage.
 *
 * BookCut Studio メインデスクトップウィンドウ Activity（SAF・ドラッグ＆ドロップ・権限ブリッジ）
 *
 * アーキテクチャ上の役割:
 * - フリーフォームのリサイズ可能なデスクトップウィンドウ上でルートUI（[ResolveStudioShell]）をホストし、
 *   ウィンドウサイズ変更やドッキング時も再生・編集状態を破棄せず維持します。
 * - ViewModelからの入出力要求を Android SAF（ファイル選択・フォルダ選択・書き出し保存）、マイク／メディア実行時権限、
 *   および `MediaStore` 共有インテントへ接続します。
 * - マルチウィンドウからのドラッグ＆ドロップ権限（[DragAndDropPermissions]）をセッション中保持し、`Os.lseek` による
 *   シーク可否判定と難読化URIの拡張子復元により、大容量4K/8K映像のゼロコピーFD再生と安全なローカルステージングを両立します。
 */
package io.github.bookcut.studio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.view.DragAndDropPermissions
import android.view.DragEvent
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.deliver.MediaStoreExporter
import io.github.bookcut.studio.engine.gfx.DrfxPackageEngine
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import io.github.bookcut.studio.ui.ResolveStudioShell
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Main Desktop Window Activity for BookCut Studio on Google Book OS / Android Desktop.
 *
 * Supports:
 * - Freeform resizable desktop windowing (`minWidth="960dp"`, `defaultWidth="1600dp"`, zero reload on resize/dock)
 * - Persistent `DragAndDropPermissions` retention for multi-window file drops from Google Book OS Files / Linux VM
 * - Direct zero-copy FD / ContentResolver media probing (`RealMediaDecoder`) with NO file-size limit (4K/8K multi-GB video)
 * - SAF `OpenMultipleDocuments` / `OpenDocument` / `OpenDocumentTree` / `CreateDocument` for media, folders, `.cube` 3D LUTs, and `.drp` projects
 * - Runtime media & ADR microphone permission management + MediaStore / Chooser export opening
 *
 * BookCut Studio のメイン Activity 実装:
 * フリーフォームウィンドウ制御、外部ファイルドロップ権限の永続保持、ゼロコピーFDメディアプローブ、
 * SAF入出力ランチャー群（メディア・`.drp`・`.dra`・交換フォーマット・LUT・テンプレート）、およびADRマイク権限を統合管理します。
 */
class MainActivity : ComponentActivity() {

    private val resolveViewModel: ResolveViewModelImpl by viewModels()

    // Retained across session so dropped Google Book OS content:// URIs remain readable during playback & rendering
    // セッション終了までドロップ元 content:// URI の読み取り権限を保持するリスト
    private val retainedDropPermissions = ArrayList<DragAndDropPermissions>()
    private var pendingExportDrpPayload: String? = null
    private var pendingExportBinaryFile: File? = null
    private var pendingExportTemplateFile: File? = null
    private var pendingExportDirForPhoto: Boolean = false
    private var pendingAdrCueId: String? = null
    private var pendingInterchangeFormatHint: String = ""
    private var pendingLinkProxyMediaId: String? = null
    private var pendingReplaceClipMediaId: String? = null

    // ========================================================================
    // RUNTIME PERMISSION & SAF ACTIVITY RESULT LAUNCHERS
    // 実行時権限および SAF（Storage Access Framework）ランチャー群
    // ========================================================================

    private val requestMediaPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Trigger subtle state refresh so Media Page storage browser can immediately rescan device media
        // 権限応答後にメディアページのストレージブラウザを即時再スキャンさせるための軽微なUI更新
        resolveViewModel.updateUi { it }
    }

    /**
     * Requests `RECORD_AUDIO` runtime permission before starting Audio Page ADR voiceover capture.
     * オーディオページのADRアフレコ録音開始前にマイク権限（`RECORD_AUDIO`）を要求します。
     */
    private val requestRecordAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val cueId = pendingAdrCueId
        pendingAdrCueId = null
        if (granted) {
            resolveViewModel.startOrStopAdrVoiceoverRecording(cueId)
        } else {
            resolveViewModel.updateUi {
                it.copy(statusBannerMessage = "Microphone permission is required for ADR voiceover recording")
            }
        }
    }

    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        uris.forEach { uri ->
            takePersistableReadIfPossible(uri)
            ingestIncomingUri(uri)
        }
    }

    private val pickDrpLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            takePersistableReadIfPossible(uri)
            ingestIncomingUri(uri, forceDrp = true)
        }
    }

    private val pickInterchangeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val hint = pendingInterchangeFormatHint
        pendingInterchangeFormatHint = ""
        if (uri != null) {
            takePersistableReadIfPossible(uri)
            ingestIncomingUri(uri, forceDrp = false, forceInterchangeHint = hint)
        }
    }

    private val pickLinkProxyLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val mediaId = pendingLinkProxyMediaId
        pendingLinkProxyMediaId = null
        if (uri != null && !mediaId.isNullOrBlank()) {
            takePersistableReadIfPossible(uri)
            lifecycleScope.launch(Dispatchers.IO) {
                val (displayName, sizeBytes) = resolveUriDisplayNameAndSize(uri)
                val (effectivePathOrUri, _) = stageUriToLocalMediaStoreIfNeeded(uri, displayName, sizeBytes)
                withContext(Dispatchers.Main) {
                    resolveViewModel.linkProxyMediaPath(mediaId, effectivePathOrUri)
                }
            }
        }
    }

    private val pickReplaceClipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val mediaId = pendingReplaceClipMediaId
        pendingReplaceClipMediaId = null
        if (uri != null && !mediaId.isNullOrBlank()) {
            takePersistableReadIfPossible(uri)
            lifecycleScope.launch(Dispatchers.IO) {
                val (displayName, sizeBytes) = resolveUriDisplayNameAndSize(uri)
                val (effectivePathOrUri, _) = stageUriToLocalMediaStoreIfNeeded(uri, displayName, sizeBytes)
                resolveViewModel.replaceMediaClipPathSuspend(mediaId, effectivePathOrUri, displayName)
            }
        }
    }

    private val pickCubeLutLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            takePersistableReadIfPossible(uri)
            ingestIncomingUri(uri, forceCube = true)
        }
    }

    private val pickTemplateBundleLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            takePersistableReadIfPossible(uri)
            ingestIncomingUri(uri, forceTemplateBundle = true)
        }
    }

    private val exportTemplateBundleLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        val srcFile = pendingExportTemplateFile
        pendingExportTemplateFile = null
        if (uri != null && srcFile != null && srcFile.exists()) {
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        srcFile.inputStream().use { it.copyTo(out) }
                    }
                }
            }
        }
    }

    private val pickExportDirectoryLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        val forPhoto = pendingExportDirForPhoto
        if (treeUri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            resolveViewModel.onExportDirectorySelected(treeUri.toString(), forPhoto)
        }
    }

    private val pickStorageFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            resolveViewModel.addCustomStorageFolder(treeUri.toString())
        }
    }

    private val exportDrpLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        val payload = pendingExportDrpPayload
        val binFile = pendingExportBinaryFile
        pendingExportDrpPayload = null
        pendingExportBinaryFile = null
        if (uri != null) {
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        when {
                            binFile != null && binFile.exists() -> binFile.inputStream().use { it.copyTo(out) }
                            payload != null -> out.write(payload.toByteArray(Charsets.UTF_8))
                        }
                    }
                }
            }
        }
    }

    /**
     * Binds application storage, wires ViewModel SAF callbacks, processes launch/new intents, and mounts [ResolveStudioShell].
     * アプリ専用ストレージとViewModelのSAFコールバック群を接続し、起動インテント処理後に [ResolveStudioShell] を描画します。
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        resolveViewModel.bindApplicationContext(applicationContext)
        val storageRoot = File(getExternalFilesDir(null) ?: filesDir, "BookCutStudio")
        resolveViewModel.bindStorageDirectory(storageRoot)

        requestRuntimeMediaPermissionsIfNeeded()

        resolveViewModel.onSystemImportMediaRequested = {
            runCatching {
                pickMediaLauncher.launch(arrayOf("*/*"))
            }
        }
        resolveViewModel.onSystemImportDrpRequested = {
            runCatching {
                pickDrpLauncher.launch(arrayOf("*/*"))
            }
        }
        resolveViewModel.onImportInterchangeRequested = { formatHint ->
            pendingInterchangeFormatHint = formatHint
            runCatching {
                pickInterchangeLauncher.launch(arrayOf("*/*"))
            }
        }
        resolveViewModel.onLinkProxyMediaRequested = { mediaId ->
            pendingLinkProxyMediaId = mediaId
            runCatching {
                pickLinkProxyLauncher.launch(arrayOf("video/*", "*/*"))
            }
        }
        resolveViewModel.onReplaceMediaClipRequested = { mediaId ->
            pendingReplaceClipMediaId = mediaId
            runCatching {
                pickReplaceClipLauncher.launch(arrayOf("*/*"))
            }
        }
        resolveViewModel.onSystemExportDrpRequested = { project, serializedDrp ->
            pendingExportBinaryFile = null
            pendingExportDrpPayload = serializedDrp
            val safeName = project.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Project" }
            runCatching {
                exportDrpLauncher.launch("$safeName.drp")
            }
        }
        resolveViewModel.onSystemExportDraRequested = { project, draFile ->
            pendingExportDrpPayload = null
            pendingExportBinaryFile = draFile
            val safeName = project.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "Project" }
            runCatching {
                exportDrpLauncher.launch("$safeName.dra")
            }
        }
        resolveViewModel.onSystemExportTextRequested = { suggestedFileName, textPayload ->
            pendingExportBinaryFile = null
            pendingExportDrpPayload = textPayload
            runCatching {
                exportDrpLauncher.launch(suggestedFileName)
            }
        }
        resolveViewModel.onBrowseExportDirectoryRequested = { forPhotoExport ->
            pendingExportDirForPhoto = forPhotoExport
            runCatching {
                pickExportDirectoryLauncher.launch(null)
            }
        }
        resolveViewModel.onAddMediaStorageFolderRequested = {
            runCatching {
                pickStorageFolderLauncher.launch(null)
            }
        }
        resolveViewModel.onImportCubeLutRequested = {
            runCatching {
                pickCubeLutLauncher.launch(arrayOf("*/*"))
            }
        }
        resolveViewModel.onImportTemplateBundleRequested = {
            runCatching {
                pickTemplateBundleLauncher.launch(arrayOf("*/*"))
            }
        }
        resolveViewModel.onExportTemplateBundleRequested = { suggestedFileName, exportedFile ->
            pendingExportTemplateFile = exportedFile
            runCatching {
                exportTemplateBundleLauncher.launch(suggestedFileName)
            }
        }
        resolveViewModel.onRequestRecordAudioPermission = { cueId ->
            pendingAdrCueId = cueId
            runCatching {
                requestRecordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        resolveViewModel.onOpenOrShareExportedFile = { pathOrUri ->
            openOrShareExportedMaster(pathOrUri)
        }

        handleIncomingIntent(intent)
        addOnNewIntentListener { nextIntent ->
            handleIncomingIntent(nextIntent)
        }

        setContent {
            ResolveStudioShell(
                viewModel = resolveViewModel,
                onExternalDropEvent = { uris, dragEvent ->
                    handleDesktopDragDrop(uris, dragEvent)
                }
            )
        }
    }

    /**
     * Requests granular Android 13+ (`READ_MEDIA_VIDEO/AUDIO/IMAGES`) or legacy `READ_EXTERNAL_STORAGE` permissions when missing.
     * Android 13以降のメディア別権限（映像・音声・画像）または従来の外部ストレージ読み取り権限を未付与時にリクエストします。
     */
    private fun requestRuntimeMediaPermissionsIfNeeded() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_IMAGES
            )
        } else {
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }.filter { perm ->
            ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED
        }

        if (needed.isNotEmpty()) {
            runCatching {
                requestMediaPermissionsLauncher.launch(needed.toTypedArray())
            }
        }
    }

    /**
     * Acquires and retains cross-window [DragAndDropPermissions] and ingests all dropped [uris].
     * 外部ウィンドウからのドラッグ＆ドロップ権限を取得・保持し、ドロップされた全URIを取り込みます。
     */
    private fun handleDesktopDragDrop(uris: List<Uri>, dragEvent: DragEvent) {
        runCatching { requestDragAndDropPermissions(dragEvent) }
            .getOrNull()
            ?.let { perm -> retainedDropPermissions.add(perm) }
        uris.forEach { uri ->
            takePersistableReadIfPossible(uri)
            ingestIncomingUri(uri)
        }
    }

    /**
     * Handles `ACTION_VIEW`, `ACTION_EDIT`, `ACTION_SEND`, and `ACTION_SEND_MULTIPLE` file/media intents sent from OS file managers.
     * OSのファイラーや共有シートから渡された `ACTION_VIEW` / `ACTION_EDIT` / `ACTION_SEND` / `ACTION_SEND_MULTIPLE` インテントを処理します。
     */
    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        val canPersist = (incoming.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0
        when (incoming.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> {
                incoming.data?.let { uri ->
                    if (canPersist) takePersistableReadIfPossible(uri)
                    ingestIncomingUri(uri)
                }
            }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val singleUri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: incoming.data
                singleUri?.let { uri ->
                    if (canPersist) takePersistableReadIfPossible(uri)
                    ingestIncomingUri(uri)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val list = incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                list.forEach { uri ->
                    if (canPersist) takePersistableReadIfPossible(uri)
                    ingestIncomingUri(uri)
                }
            }
        }
    }

    private fun takePersistableReadIfPossible(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun queryUriByteLength(uri: Uri, fallbackSize: Long): Long {
        val afdLen = runCatching {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length
            }
        }.getOrNull()
        return if (afdLen != null && afdLen >= 0L) afdLen else fallbackSize
    }

    private fun inferInterchangeExtensionFromHint(hint: String?): String {
        val h = hint?.trim()?.lowercase(Locale.US).orEmpty()
        return when {
            h.contains("drb") -> "drb"
            h.contains("drt") -> "drt"
            h.contains("vtt") -> "vtt"
            h.contains("srt") -> "srt"
            h.contains("ale") -> "ale"
            h.contains("csv") -> "csv"
            h.contains("edl") -> "edl"
            h.contains("aaf") -> "aaf"
            else -> "fcpxml"
        }
    }

    // ========================================================================
    // UNIFIED URI INGESTION, PIPE STAGING & EXPORT SHARING PIPELINE
    // 統合URIインポート振り分け・非シークパイプ退避・書き出しマスター共有処理
    // ========================================================================

    /**
     * Central asynchronous URI ingestion router:
     * Dispatches `.drfx`/`.ograf`/`.setting` template bundles, `.lottie`/`.json` vector/OGraf manifests,
     * `.dra` project archives, NLE interchange files (`.fcpxml`, `.edl`, `.srt`, `.vtt`, `.aaf`, `.ale`, `.drt`, `.drb`),
     * `.drp` project files, `.cube` 3D LUTs, and general video/audio/RAW/still media.
     *
     * 外部URI取り込みの統合ルーター（IOスレッド実行）:
     * 拡張子および呼び出し元ヒントに基づき、テンプレートバンドル（`.drfx`/`.ograf`/`.setting`）、Lottie/OGraf JSON、
     * プロジェクトアーカイブ（`.dra`）、タイムライン交換形式（`.fcpxml`/`.edl`/`.srt`/`.aaf` 等）、プロジェクト（`.drp`）、
     * 3D LUT（`.cube`）、および通常の映像・音声・静止画メディアプローブへ安全に振り分けます。
     */
    private fun ingestIncomingUri(
        uri: Uri,
        forceDrp: Boolean = false,
        forceCube: Boolean = false,
        forceInterchangeHint: String? = null,
        forceTemplateBundle: Boolean = false
    ) {
        val hintLower = forceInterchangeHint?.trim()?.lowercase(Locale.US)
        lifecycleScope.launch(Dispatchers.IO) {
            val (displayName, sizeBytes) = resolveUriDisplayNameAndSize(uri)
            val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)

            when {
                ext in setOf("drfx", "ograf", "setting") ||
                    (forceTemplateBundle && ext !in setOf("lottie", "json")) -> {
                    val stageDir = File(cacheDir, "bundle_stage_${System.currentTimeMillis()}").apply { mkdirs() }
                    val cleanName = displayName.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { "TemplateBundle.drfx" }
                    val effectiveName = if (cleanName.contains('.')) cleanName else "$cleanName.drfx"
                    val stagedFile = File(stageDir, effectiveName)
                    val copied = runCatching {
                        contentResolver.openInputStream(uri)?.use { input ->
                            stagedFile.outputStream().use { out -> input.copyTo(out) }
                        }
                        stagedFile.exists() && stagedFile.length() > 0L
                    }.getOrDefault(false)
                    val bundleResult = if (copied) {
                        DrfxPackageEngine.importBundleFile(stagedFile, resolveViewModel.templatesDir)
                    } else {
                        Result.failure(IllegalArgumentException("Unable to read template bundle '$displayName'"))
                    }
                    withContext(Dispatchers.Main) {
                        resolveViewModel.registerImportedTemplateBundleResult(bundleResult, addOgrafToMediaPool = ext == "ograf")
                    }
                    runCatching { stageDir.deleteRecursively() }
                }
                ext in setOf("lottie", "json") -> {
                    val maxJsonBytes = 32L * 1024L * 1024L
                    val actualLen = queryUriByteLength(uri, sizeBytes)
                    if (actualLen > maxJsonBytes || sizeBytes > maxJsonBytes) {
                        withContext(Dispatchers.Main) {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Cannot import '$displayName': exceeds 32 MB JSON/Lottie limit")
                            }
                        }
                        return@launch
                    }
                    val (effectiveUriStr, _) = stageUriToLocalMediaStoreIfNeeded(uri, displayName, sizeBytes)
                    val rawBytes = runCatching {
                        if (!effectiveUriStr.startsWith("content://", ignoreCase = true) && File(effectiveUriStr).exists()) {
                            File(effectiveUriStr).readBytes()
                        } else {
                            contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        }
                    }.getOrNull()
                    val jsonText = extractLottieOrManifestJsonText(rawBytes)
                    if (jsonText.isNullOrBlank()) {
                        withContext(Dispatchers.Main) {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Unable to parse '$displayName' as OGraf or Lottie JSON")
                            }
                        }
                    } else {
                        val fallbackTitle = displayName
                            .removeSuffix(".ograf.json")
                            .substringBeforeLast('.')
                            .ifBlank { "OGraf Graphic" }
                        val isExplicitOgrafName = displayName.endsWith(".ograf.json", ignoreCase = true)
                        val isLottie = !isExplicitOgrafName && OgrafAndLottieEngine.isLottieJson(jsonText)
                        val parsedOgraf = if (!isLottie) {
                            OgrafAndLottieEngine.parseOgrafManifestJson(jsonText, fallbackTitle)
                        } else {
                            null
                        }
                        withContext(Dispatchers.Main) {
                            when {
                                isLottie -> {
                                    resolveViewModel.importLottieFromJson(displayName, effectiveUriStr, jsonText)
                                }
                                parsedOgraf != null -> {
                                    resolveViewModel.importOgrafManifestFromJson(displayName, effectiveUriStr, jsonText)
                                }
                                else -> {
                                    resolveViewModel.updateUi {
                                        it.copy(statusBannerMessage = "Unable to parse '$displayName' as OGraf or Lottie JSON")
                                    }
                                }
                            }
                        }
                    }
                }
                ext == "dra" || hintLower == "dra" -> {
                    val tempDra = File(cacheDir, "import_${System.currentTimeMillis()}.dra")
                    val copied = runCatching {
                        contentResolver.openInputStream(uri)?.use { input ->
                            tempDra.outputStream().use { out -> input.copyTo(out) }
                        }
                        tempDra.exists() && tempDra.length() > 0L
                    }.getOrDefault(false)
                    withContext(Dispatchers.Main) {
                        if (copied) {
                            resolveViewModel.importProjectArchiveDraFile(tempDra)
                        } else {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Unable to read .dra project archive '$displayName'")
                            }
                        }
                    }
                    runCatching { tempDra.delete() }
                }
                ext in setOf("drt", "drb", "fcpxml", "xml", "edl", "srt", "vtt", "aaf", "csv", "ale", "otio") ||
                    (!hintLower.isNullOrBlank() && ext != "drp" && ext != "cube") -> {
                    val maxInterchangeBytes = 64L * 1024L * 1024L
                    val actualLen = queryUriByteLength(uri, sizeBytes)
                    if (actualLen > maxInterchangeBytes || sizeBytes > maxInterchangeBytes) {
                        withContext(Dispatchers.Main) {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Cannot import '$displayName': exceeds 64 MB limit")
                            }
                        }
                        return@launch
                    }
                    val text = runCatching {
                        contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()
                    val effectiveFileName = if (ext.isNotBlank()) {
                        displayName
                    } else {
                        "${displayName.ifBlank { "Imported_Timeline" }}.${inferInterchangeExtensionFromHint(hintLower)}"
                    }
                    withContext(Dispatchers.Main) {
                        if (!text.isNullOrBlank()) {
                            resolveViewModel.importInterchangeText(effectiveFileName, text)
                        } else {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Unable to read '$displayName'")
                            }
                        }
                    }
                }
                forceDrp || ext == "drp" -> {
                    val maxDrpBytes = 64L * 1024L * 1024L
                    val actualLen = queryUriByteLength(uri, sizeBytes)
                    if (actualLen > maxDrpBytes || sizeBytes > maxDrpBytes) {
                        withContext(Dispatchers.Main) {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Cannot import '$displayName' as .drp project: file exceeds 64 MB limit")
                            }
                        }
                        return@launch
                    }
                    val text = runCatching {
                        contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                            val sb = StringBuilder()
                            val buf = CharArray(8192)
                            var totalChars = 0L
                            while (true) {
                                val read = reader.read(buf)
                                if (read <= 0) break
                                totalChars += read
                                if (totalChars > maxDrpBytes) {
                                    throw IllegalArgumentException("Project file exceeds 64 MB text limit")
                                }
                                sb.append(buf, 0, read)
                            }
                            sb.toString()
                        }
                    }.getOrNull()
                    withContext(Dispatchers.Main) {
                        if (!text.isNullOrBlank()) {
                            resolveViewModel.importProjectFromDrpText(text)
                        } else {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Unable to read .drp project '$displayName'")
                            }
                        }
                    }
                }
                forceCube || ext == "cube" -> {
                    val maxCubeBytes = 32L * 1024L * 1024L
                    val actualLen = queryUriByteLength(uri, sizeBytes)
                    if (actualLen > maxCubeBytes || sizeBytes > maxCubeBytes) {
                        withContext(Dispatchers.Main) {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Cannot import '$displayName' as .cube LUT: file exceeds 32 MB limit")
                            }
                        }
                        return@launch
                    }
                    val text = runCatching {
                        contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()
                    withContext(Dispatchers.Main) {
                        if (!text.isNullOrBlank()) {
                            resolveViewModel.importCubeLutText(displayName.substringBeforeLast('.'), text)
                        } else {
                            resolveViewModel.updateUi {
                                it.copy(statusBannerMessage = "Unable to read .cube 3D LUT '$displayName'")
                            }
                        }
                    }
                }
                else -> {
                    val defaultFps = resolveViewModel.uiState.value.activeProject.settings.timelineFrameRate
                        .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                    val (effectivePathOrUri, effectiveSizeBytes) = stageUriToLocalMediaStoreIfNeeded(uri, displayName, sizeBytes)
                    importMediaFromUri(
                        uriOrPath = effectivePathOrUri,
                        displayName = displayName,
                        fileSizeBytes = effectiveSizeBytes,
                        defaultFps = defaultFps
                    )
                }
            }
        }
    }

    /**
     * Probes video/audio/still metadata via [RealMediaDecoder.probeMedia] on `Dispatchers.IO` and registers the asset in the Media Pool.
     * [RealMediaDecoder.probeMedia] でメディア情報を解析し、メインスレッドでメディアプールへ登録します。
     */
    private suspend fun importMediaFromUri(
        uriOrPath: String,
        displayName: String,
        fileSizeBytes: Long,
        defaultFps: Double
    ) {
        val probe = RealMediaDecoder.probeMedia(
            context = applicationContext,
            uriOrPath = uriOrPath,
            fallbackName = displayName,
            defaultFps = defaultFps
        )
        withContext(Dispatchers.Main) {
            resolveViewModel.importProbedMedia(
                uriOrPath = uriOrPath,
                displayName = displayName,
                fileSizeBytes = fileSizeBytes,
                probe = probe
            )
        }
    }

    /**
     * Tests `Os.lseek(fd, 0, SEEK_CUR)` on a `content://` descriptor to detect virtual/cloud pipe streams that cannot random-seek.
     * `Os.lseek` を用いて対象の `content://` ファイルディスクリプタがランダムシーク不可能なパイプストリームかを判定します。
     */
    private fun isContentUriUnseekablePipe(uri: Uri): Boolean {
        return try {
            val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return true
            pfd.use {
                try {
                    Os.lseek(it.fileDescriptor, 0L, OsConstants.SEEK_CUR)
                    false
                } catch (_: ErrnoException) {
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        } catch (_: Throwable) {
            true
        }
    }

    /**
     * Keeps seekable `file://` and persisted `content://` URIs zero-copy, while staging transient or unseekable pipe URIs
     * into `filesDir/bookcut_studio_store/ImportedMedia` (bounded by available disk space) so reopened projects never go offline.
     *
     * シーク可能かつ永続権限のあるURIはゼロコピーのまま維持し、一時権限URIや非シークパイプURIのみ空き容量に応じた上限内で
     * アプリ内ストレージへ安全にステージングコピーすることで、次回起動時のメディアオフラインを防ぎます。
     */
    private fun stageUriToLocalMediaStoreIfNeeded(
        uri: Uri,
        displayName: String,
        knownSizeBytes: Long
    ): Pair<String, Long> {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: uri.toString()
            val len = runCatching { File(path).length() }.getOrDefault(0L)
            return path to (if (len > 0L) len else knownSizeBytes)
        }
        if (!uri.scheme.equals("content", ignoreCase = true)) {
            return uri.toString() to knownSizeBytes
        }

        val hasPersistedRead = runCatching {
            contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        }.getOrDefault(false)
        val nonPersistableExternal = uri.authority != "media" && !hasPersistedRead
        val unseekablePipe = isContentUriUnseekablePipe(uri)
        if (!nonPersistableExternal && !unseekablePipe) {
            return uri.toString() to knownSizeBytes
        }

        val usableBytes = runCatching { filesDir.usableSpace }.getOrDefault(0L)
        val twoPointFiveGbBytes = (2.5 * 1024.0 * 1024.0 * 1024.0).toLong()
        val maxStageBytes = if (usableBytes > twoPointFiveGbBytes) {
            2048L * 1024L * 1024L
        } else {
            512L * 1024L * 1024L
        }
        val measuredBytes = queryUriByteLength(uri, knownSizeBytes)
        if (measuredBytes > maxStageBytes || knownSizeBytes > maxStageBytes) {
            return uri.toString() to maxOf(measuredBytes, knownSizeBytes)
        }

        val importDir = File(filesDir, "bookcut_studio_store/ImportedMedia").apply { mkdirs() }
        val sanitized = displayName.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifBlank { "Imported_Clip.mp4" }
        val isCompoundOgrafJson = sanitized.endsWith(".ograf.json", ignoreCase = true)
        val dotIdx = if (isCompoundOgrafJson) {
            sanitized.length - ".ograf.json".length
        } else {
            sanitized.lastIndexOf('.')
        }
        val baseStem = (if (dotIdx > 0) sanitized.substring(0, dotIdx) else sanitized).ifBlank { "Imported_Clip" }
        val extSuffix = if (dotIdx > 0 && dotIdx < sanitized.length) sanitized.substring(dotIdx) else ".mp4"
        val uriHash = uri.toString().hashCode().toUInt().toString(16)
        var uniqueSafeName = "$baseStem$extSuffix"
        var stagedFile = File(importDir, uniqueSafeName)
        if (stagedFile.exists()) {
            uniqueSafeName = "${baseStem}_$uriHash$extSuffix"
            stagedFile = File(importDir, uniqueSafeName)
            var suffixSeq = 2
            while (stagedFile.exists() && suffixSeq < 1000) {
                uniqueSafeName = "${baseStem}_${uriHash}_$suffixSeq$extSuffix"
                stagedFile = File(importDir, uniqueSafeName)
                suffixSeq++
            }
        }

        val copiedBytes = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                stagedFile.outputStream().use { output ->
                    val buf = ByteArray(65_536)
                    var total = 0L
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > maxStageBytes) {
                            val capMb = maxStageBytes / (1024L * 1024L)
                            throw IllegalArgumentException("Exceeds $capMb MB local staging cap")
                        }
                        output.write(buf, 0, r)
                    }
                    output.flush()
                    total
                }
            } ?: -1L
        }.getOrDefault(-1L)

        return if (copiedBytes > 0L && stagedFile.exists() && stagedFile.length() > 0L) {
            stagedFile.absolutePath to stagedFile.length()
        } else {
            runCatching { if (stagedFile.exists()) stagedFile.delete() }
            uri.toString() to maxOf(measuredBytes, knownSizeBytes, 0L)
        }
    }

    /**
     * Publishes a rendered master file (or first frame of an image sequence) to `MediaStore` if needed,
     * then launches `ACTION_VIEW` (falling back to `ACTION_SEND` chooser) so the user can inspect or share it immediately.
     *
     * 書き出し完了したマスターファイル（連番出力時は先頭フレーム）の `MediaStore` 公開URIを解決し、
     * OSのメディアプレイヤー（`ACTION_VIEW`）または共有チューザー（`ACTION_SEND`）で即座に開きます。
     */
    private fun openOrShareExportedMaster(pathOrUri: String) {
        if (pathOrUri.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            val cleanInput = pathOrUri.trim()
            val shareUri: Uri? = when {
                cleanInput.startsWith("content://", ignoreCase = true) -> {
                    runCatching { Uri.parse(cleanInput) }.getOrNull()
                }
                else -> {
                    val cleanPath = cleanInput.removePrefix("file://")
                    val jobPublished = resolveViewModel.uiState.value.activeProject.renderQueue
                        .firstOrNull {
                            (it.outputFilePath == cleanInput || it.outputFilePath == cleanPath) &&
                                it.publishedUri.startsWith("content://", ignoreCase = true)
                        }
                        ?.publishedUri
                        ?: MediaStoreExporter.findCachedPublishedUri(cleanPath)

                    val existingUri = jobPublished?.let { runCatching { Uri.parse(it) }.getOrNull() }
                        ?.takeIf { uri ->
                            runCatching {
                                contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
                            }.getOrDefault(true)
                        }

                    if (existingUri != null) {
                        existingUri
                    } else {
                        val localFile = File(cleanPath)
                        when {
                            localFile.isDirectory && localFile.exists() -> {
                                val firstFrame = localFile.listFiles()
                                    ?.filter { it.isFile && it.length() > 0L }
                                    ?.sortedBy { it.name }
                                    ?.firstOrNull()
                                if (firstFrame != null) {
                                    val cachedChild = MediaStoreExporter.findCachedPublishedUri(firstFrame.absolutePath)
                                        ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                    cachedChild ?: MediaStoreExporter.publishRenderedFile(applicationContext, firstFrame)
                                        .publishedUri
                                        ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                } else {
                                    null
                                }
                            }
                            localFile.isFile && localFile.length() > 0L -> {
                                val pub = MediaStoreExporter.publishRenderedFile(applicationContext, localFile)
                                pub.publishedUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
                            }
                            else -> null
                        }
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (shareUri == null) {
                    resolveViewModel.updateUi {
                        it.copy(statusBannerMessage = "Exported file ready at: $pathOrUri")
                    }
                    return@withContext
                }
                val mime = inferMimeType(pathOrUri, contentResolver.getType(shareUri))
                val viewed = runCatching {
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(shareUri, mime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(viewIntent)
                    true
                }.getOrDefault(false)

                if (!viewed) {
                    runCatching {
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = mime
                            putExtra(Intent.EXTRA_STREAM, shareUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(sendIntent, "Open / Share Rendered Master"))
                    }.onFailure {
                        resolveViewModel.updateUi {
                            it.copy(statusBannerMessage = "Master published to MediaStore: $shareUri")
                        }
                    }
                }
            }
        }
    }

    /**
     * Extracts animation or OGraf manifest JSON from either raw UTF-8 bytes or a ZIP-packaged `.lottie` / `.ograf` archive (`PK\x03\x04`).
     * 生のUTF-8バイト列またはZIP形式（`.lottie` / `.ograf`）アーカイブ内からアニメーション／OGrafマニフェストJSONを抽出します。
     */
    private fun extractLottieOrManifestJsonText(rawBytes: ByteArray?): String? {
        if (rawBytes == null || rawBytes.isEmpty()) return null
        val isZipArchive = rawBytes.size >= 4 &&
            rawBytes[0] == 0x50.toByte() &&
            rawBytes[1] == 0x4B.toByte() &&
            rawBytes[2] == 0x03.toByte() &&
            rawBytes[3] == 0x04.toByte()
        if (!isZipArchive) {
            return runCatching { rawBytes.toString(Charsets.UTF_8) }.getOrNull()
        }
        return runCatching {
            val jsonEntries = LinkedHashMap<String, String>()
            ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.endsWith(".json", ignoreCase = true)) {
                        jsonEntries[entry.name.replace('\\', '/')] = zis.readBytes().toString(Charsets.UTF_8)
                    }
                    zis.closeEntry()
                }
            }
            jsonEntries.entries.firstOrNull { (k, _) ->
                val lower = k.lowercase(Locale.US)
                (lower.startsWith("animations/") || lower.contains("/animations/")) && lower.endsWith(".json")
            }?.value
                ?: jsonEntries.entries.firstOrNull { (k, _) -> k.endsWith(".ograf.json", ignoreCase = true) }?.value
                ?: jsonEntries.entries.firstOrNull { (k, _) -> !k.substringAfterLast('/').equals("manifest.json", ignoreCase = true) }?.value
                ?: jsonEntries.values.firstOrNull()
        }.getOrNull()
    }

    private fun inferMimeType(pathOrUri: String, resolverMime: String?): String {
        if (!resolverMime.isNullOrBlank() && resolverMime != "application/octet-stream") {
            return resolverMime
        }
        return when (pathOrUri.substringAfterLast('.', "").lowercase(Locale.US)) {
            "mp4", "m4v" -> "video/mp4"
            "mov", "qt" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mxf" -> "application/mxf"
            "wav", "bwf" -> "audio/wav"
            "m4a", "aac" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "tif", "tiff" -> "image/tiff"
            "heic", "heif" -> "image/heic"
            "dpx" -> "image/x-dpx"
            "exr" -> "image/x-exr"
            "aaf" -> "application/octet-stream"
            "json", "drp", "dra", "drpreset" -> "application/json"
            "drfx", "ograf", "lottie" -> "application/zip"
            "srt", "vtt", "edl", "fcpxml", "xml", "csv", "ale", "drt", "drb", "setting", "txt" -> "text/plain"
            else -> "*/*"
        }
    }

    private fun inferExtensionFromMimeFallback(mime: String?): String? {
        val lower = mime?.trim()?.lowercase(Locale.US).orEmpty()
        return when {
            lower.isEmpty() || lower == "*/*" || lower == "application/octet-stream" -> null
            lower == "video/mp4" -> "mp4"
            lower == "video/quicktime" -> "mov"
            lower == "video/x-matroska" || lower == "video/webm" -> if (lower.endsWith("webm")) "webm" else "mkv"
            lower == "video/3gpp" -> "3gp"
            lower == "video/mp2t" -> "mts"
            lower == "video/x-msvideo" || lower == "video/avi" -> "avi"
            lower == "audio/wav" || lower == "audio/x-wav" || lower == "audio/wave" -> "wav"
            lower == "audio/mpeg" || lower == "audio/mp3" -> "mp3"
            lower == "audio/flac" || lower == "audio/x-flac" -> "flac"
            lower == "audio/mp4" || lower == "audio/x-m4a" -> "m4a"
            lower == "audio/aac" -> "aac"
            lower == "audio/ogg" || lower == "application/ogg" -> "ogg"
            lower == "audio/opus" -> "opus"
            lower == "audio/aiff" || lower == "audio/x-aiff" -> "aiff"
            lower == "image/jpeg" || lower == "image/jpg" -> "jpg"
            lower == "image/png" -> "png"
            lower == "image/webp" -> "webp"
            lower == "image/heic" -> "heic"
            lower == "image/heif" -> "heif"
            lower == "image/tiff" -> "tiff"
            lower == "image/bmp" -> "bmp"
            lower.contains("dng") -> "dng"
            lower == "application/json" -> "json"
            lower.startsWith("video/") -> "mp4"
            lower.startsWith("audio/") -> "wav"
            lower.startsWith("image/") -> "png"
            else -> null
        }
    }

    private fun isObfuscatedUriSegment(segment: String): Boolean {
        val s = segment.trim()
        if (s.isEmpty()) return true
        return s.contains("acc=", ignoreCase = true) ||
            s.contains(";doc=", ignoreCase = true) ||
            s.contains("acc%3D", ignoreCase = true) ||
            s.startsWith("msf:", ignoreCase = true) ||
            s.startsWith("raw:", ignoreCase = true) ||
            s.startsWith("document:", ignoreCase = true) ||
            s.startsWith("image:", ignoreCase = true) ||
            s.startsWith("video:", ignoreCase = true) ||
            s.startsWith("audio:", ignoreCase = true) ||
            s.all { it.isDigit() }
    }

    /**
     * Queries `OpenableColumns.DISPLAY_NAME` & `SIZE` and reconstructs a clean filename + extension even when
     * Android document providers return opaque segments (`msf:1000042`, `document:primary:...`, numeric IDs).
     *
     * `OpenableColumns` から表示名とバイトサイズを取得し、プロバイダが `msf:` や数値ID等の難読化セグメントを返した場合でも
     * MIMEタイプから適切な拡張子を復元した安全なファイル名を返します。
     */
    private fun resolveUriDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name: String? = null
        var size = 0L
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                    }
                }
        }
        val fallbackSegment = uri.lastPathSegment
            ?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
            ?.substringAfterLast('/')
            ?.trim()
            .orEmpty()
        val rawCandidate = name?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackSegment
        val obfuscated = isObfuscatedUriSegment(rawCandidate)
        val dotIdx = rawCandidate.lastIndexOf('.')
        val validExt = if (!obfuscated && dotIdx > 0 && dotIdx < rawCandidate.lastIndex) {
            rawCandidate.substring(dotIdx + 1)
                .lowercase(Locale.US)
                .takeIf { it.length in 1..10 && it.all(Char::isLetterOrDigit) }
                .orEmpty()
        } else {
            ""
        }

        val cleanName = if (obfuscated || validExt.isEmpty()) {
            val mime = runCatching { contentResolver.getType(uri) }.getOrNull()?.trim()
            val mappedExt = if (!mime.isNullOrBlank()) {
                runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) }
                    .getOrNull()
                    ?.lowercase(Locale.US)
                    ?.takeIf { it.isNotBlank() }
                    ?: inferExtensionFromMimeFallback(mime)
            } else {
                null
            }
            val finalExt = mappedExt ?: "mp4"
            if (obfuscated) {
                "Imported_Clip.$finalExt"
            } else {
                "${rawCandidate.trimEnd('.')}.$finalExt"
            }
        } else {
            rawCandidate
        }
        return cleanName to size
    }
}
