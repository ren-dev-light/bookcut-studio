/**
 * BookCut Studio — Scoped Storage & SAF Master Export Publisher
 *
 * Implements a permission-safe two-stage export architecture for Android 10–17 Scoped Storage:
 * 1. Staging Stage: Resolves a fast, seekable local [File] inside an app-owned directory
 *    (`filesDir/BookCutExports`) whenever a caller requests a restricted shared-storage path
 *    (such as `/storage/emulated/0/...`), preventing `EACCES` failures in `MediaMuxer` and
 *    `RandomAccessFile` atom post-processors.
 * 2. Publishing Stage: Atomically publishes completed video, audio, still/cinema image, and
 *    interchange masters into user-granted SAF tree URIs (`DocumentFile`) and Android `MediaStore`
 *    collections (`IS_PENDING = 1` -> stream copy -> `IS_PENDING = 0`).
 *
 * 日本語概要:
 * BookCut Studio のデリバー書き出しおよびフォト高速書き出し向けの Android 10〜17 Scoped Storage /
 * SAF（Storage Access Framework）マスター公開エンジンです。
 * 1. ステージング段階: `/storage/emulated/0/...` などの直接書き込みが制限された共有ストレージパスを自動検出し、
 *    `MediaMuxer` や `RandomAccessFile`（MP4 チャプター／字幕アトム注入等）が確実にランダムアクセス可能な
 *    アプリ専有領域（`filesDir/BookCutExports`）の一時マスターファイルへ安全にルーティングします。
 * 2. 公開段階: 書き出し完了後、ユーザー指定の SAF フォルダツリー（`DocumentFile`）および Android `MediaStore`
 *    （`IS_PENDING = 1` による排他確保 → 64 KiB ストリーム転送 → `IS_PENDING = 0` による原子的公開）へ反映します。
 */
package io.github.bookcut.studio.engine.deliver

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import io.github.bookcut.studio.ResolveApplication
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Result descriptor returned after staging and publishing a rendered deliverable.
 *
 * 日本語: ローカル書き出し完了および MediaStore / SAF への公開処理の結果を表すデータクラスです。
 *
 * @property localFile Seekable local file written by the render engine / レンダーエンジンが書き込んだローカル実体ファイル
 * @property publishedUri Content URI in SAF or `MediaStore` when running on Android, or `null` in headless JVM / 公開された `content://` URI
 * @property displayPath Human-readable destination label for Deliver UI badges / UI 表示用の保存先パス文字列
 */
data class PublishedExportResult(
    val localFile: File,
    val publishedUri: String? = null,
    val displayPath: String = localFile.absolutePath
) {
    val uri: String?
        get() = publishedUri
}

/**
 * Android 10–17 Scoped Storage & SAF master export publisher for BookCut Studio Deliver & Photo Quick Export.
 *
 * Guarantees that `MediaMuxer` and file writers always render to a fast, seekable, permission-safe local `File`
 * (never failing with `EACCES` on `/storage/emulated/0/...`), and then atomically publishes finished masters
 * into Android `MediaStore` (`Movies/BookCut Studio`, `Music/BookCut Studio`, `Pictures/BookCut Studio`,
 * or `Download/BookCut Studio`) as well as any user-selected SAF directory tree URI.
 *
 * 日本語: Scoped Storage 制約下でも `EACCES` 権限エラーを起こさずローカル高速書き込みと共有メディア公開を両立するエクスポータです。
 */
object MediaStoreExporter {

    // Shared storage mount prefixes blocked from raw POSIX open() under Android 10+ Scoped Storage
    // 日本語: Android 10 以降の Scoped Storage で直接 POSIX 書き込みが制限される共有ストレージ接頭辞一覧
    private val RESTRICTED_SHARED_STORAGE_PREFIXES = listOf(
        "/storage/emulated/",
        "/sdcard/",
        "/mnt/sdcard/",
        "/storage/self/primary/"
    )

    // Thread-safe lookup table mapping local staged master paths to their published content:// URIs
    // 日本語: ローカル書き出しパスから公開済み content:// URI を逆引きするためのスレッドセーフキャッシュ
    private val publishedUriByLocalPath = ConcurrentHashMap<String, String>()

    /**
     * Looks up a previously published `content://` URI for [localPath], if recorded during this session.
     *
     * 日本語: 指定されたローカルパスに対応する公開済み `content://` URI をキャッシュから検索します。
     */
    fun findCachedPublishedUri(localPath: String): String? {
        val norm = localPath.trim().removePrefix("file://")
        if (norm.isEmpty()) return null
        return publishedUriByLocalPath[norm] ?: runCatching { publishedUriByLocalPath[File(norm).absolutePath] }.getOrNull()
    }

    /**
     * Records a mapping from [localPath] (and its canonical/absolute form) to [publishedUri].
     *
     * 日本語: ローカルファイルパスと公開先 `content://` URI の対応関係をキャッシュへ登録します。
     */
    fun recordPublishedUri(localPath: String, publishedUri: String?) {
        val norm = localPath.trim().removePrefix("file://")
        if (norm.isNotEmpty() && !publishedUri.isNullOrBlank()) {
            publishedUriByLocalPath[norm] = publishedUri
            runCatching { publishedUriByLocalPath[File(norm).absolutePath] = publishedUri }
        }
    }

    /**
     * Maps container, audio, still/cinema image, and NLE interchange extensions to standard MIME types.
     *
     * 日本語: 映像・音声・静止画／シネマ連番・タイムライン交換フォーマットの拡張子を標準 MIME タイプへ変換します。
     */
    fun mimeTypeForExtension(extensionOrFileName: String): String {
        val ext = extensionOrFileName
            .substringAfterLast('.', extensionOrFileName)
            .lowercase(Locale.US)
            .trim()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mov", "qt" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mxf" -> "application/mxf"
            "wav", "bwf" -> "audio/wav"
            "m4a", "aac" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "tif", "tiff" -> "image/tiff"
            "heic", "heif" -> "image/heic"
            "dpx" -> "image/x-dpx"
            "exr" -> "image/x-exr"
            "fcpxml", "xml", "mhl" -> "application/xml"
            "aaf" -> "application/octet-stream"
            "edl", "srt", "vtt", "csv", "ale", "cube", "txt" -> "text/plain"
            "drp", "dra", "drt", "drb", "drpreset", "json" -> "application/json"
            else -> "application/octet-stream"
        }
    }

    /**
     * Resolves a writable, seekable local [File] for rendering. If [requestedOutputPath] points to a
     * `content://` URI or a restricted shared storage location outside the app's sandbox, transparently
     * redirects to `BookCutExports[/subfolder]/<sanitizedName>`.
     *
     * 日本語: レンダリング出力用の書き込み・シーク可能なローカル [File] を解決します。
     * [requestedOutputPath] が `content://` URI またはアプリ外共有ストレージを指す場合は、自動的にアプリ管理下の
     * `BookCutExports` ディレクトリ配下へ安全なファイルパスを割り当てます。
     */
    @JvmOverloads
    fun resolveSafeLocalRenderFile(
        context: Context?,
        requestedOutputPath: String,
        fallbackFileName: String,
        subfolder: String = ""
    ): File {
        val effectiveContext = context ?: ResolveApplication.instance
        val safeFallbackName = sanitizeFileName(fallbackFileName.ifBlank { "Timeline_1_Master.mp4" })
        val safeSubfolder = sanitizeSubfolder(subfolder)

        val trimmedPath = requestedOutputPath.trim()
        if (trimmedPath.isNotBlank() && !trimmedPath.startsWith("content://", ignoreCase = true)) {
            val normalizedPath = trimmedPath.removePrefix("file://")
            val rawCandidate = File(normalizedPath)
            val candidate = if (safeSubfolder.isNotEmpty() && rawCandidate.parentFile?.name != safeSubfolder) {
                File(File(rawCandidate.parentFile ?: File("."), safeSubfolder), rawCandidate.name)
            } else {
                rawCandidate
            }
            val parent = candidate.parentFile
            if (parent != null && !isRestrictedSharedStoragePath(effectiveContext, candidate)) {
                try {
                    if (!parent.exists()) {
                        parent.mkdirs()
                    }
                    if (parent.exists() && parent.isDirectory && parent.canWrite()) {
                        return candidate
                    }
                } catch (_: Throwable) {
                    // Fall through to app-private BookCutExports directory / アプリ専用ディレクトリへフォールバック
                }
            }
        }

        val extractedName = if (trimmedPath.isNotBlank() && !trimmedPath.startsWith("content://", ignoreCase = true)) {
            sanitizeFileName(File(trimmedPath.removePrefix("file://")).name.ifBlank { safeFallbackName })
        } else {
            safeFallbackName
        }

        val baseRoot = resolveAppExportsDirectory(effectiveContext)
        val exportRoot = if (safeSubfolder.isNotEmpty()) File(baseRoot, safeSubfolder) else baseRoot
        exportRoot.mkdirs()
        return File(exportRoot, extractedName)
    }

    /**
     * Publishes a completed [localFile] (or every frame/stem inside a rendered directory) to both
     * the optional [safDirectoryUri] tree and the appropriate Android `MediaStore` collection.
     *
     * 日本語: 書き出し完了した単一ファイル、または連番画像・ステム音声フォルダ内の全ファイルを、
     * ユーザー選択の SAF ディレクトリ（指定時）および Android `MediaStore` コレクションへ公開します。
     */
    @JvmOverloads
    fun publishRenderedFile(
        context: Context?,
        localFile: File,
        safDirectoryUri: String? = null,
        subfolderOverride: String = ""
    ): PublishedExportResult {
        val effectiveContext = context ?: ResolveApplication.instance
        if (!localFile.exists() || effectiveContext == null) {
            return PublishedExportResult(
                localFile = localFile,
                publishedUri = null,
                displayPath = localFile.absolutePath
            )
        }

        // Support image sequence or stem folders seamlessly by publishing child files in sorted frame order
        // 日本語: DPX/EXR/TIFF/PNG 連番フォルダや WAV ステムフォルダの場合、フレーム順（名前順）に全子ファイルを順次公開
        if (localFile.isDirectory) {
            val children = localFile.listFiles()
                ?.filter { it.isFile && it.length() > 0L }
                ?.sortedBy { it.name }
                .orEmpty()
            var firstResult: PublishedExportResult? = null
            val childSub = sanitizeSubfolder(
                if (subfolderOverride.isNotBlank()) "$subfolderOverride/${localFile.name}" else localFile.name
            )
            for (child in children) {
                val res = publishSingleFileInternal(effectiveContext, child, safDirectoryUri, childSub)
                if (firstResult == null) firstResult = res
            }
            recordPublishedUri(localFile.absolutePath, firstResult?.publishedUri)
            return PublishedExportResult(
                localFile = localFile,
                publishedUri = firstResult?.publishedUri,
                displayPath = firstResult?.displayPath?.substringBeforeLast('/') ?: localFile.absolutePath
            )
        }

        if (localFile.length() <= 0L) {
            return PublishedExportResult(
                localFile = localFile,
                publishedUri = null,
                displayPath = localFile.absolutePath
            )
        }

        return publishSingleFileInternal(
            effectiveContext = effectiveContext,
            localFile = localFile,
            safDirectoryUri = safDirectoryUri,
            subfolderOverride = sanitizeSubfolder(subfolderOverride)
        )
    }

    /**
     * Executes two-target publishing for a single non-empty [localFile]:
     * 1. SAF `DocumentFile` tree stream copy (creating intermediate subfolders and replacing stale entries).
     * 2. Atomic `MediaStore` insertion with `IS_PENDING = 1` so gallery/media indexers never scan half-written files.
     *
     * 日本語: 単一ファイルに対する 2 段階公開処理を実行します。
     * 1. SAF ツリー URI が有効な場合、サブフォルダを自動生成した上で `DocumentFile` ストリームへ書き出します。
     * 2. `MediaStore` に対して `IS_PENDING = 1` で仮登録し、全バイト転送完了後に `IS_PENDING = 0` へ更新することで
     *    メディアスキャナが書き込み途中の不完全なファイルを読み取るのを防止します。
     */
    private fun publishSingleFileInternal(
        effectiveContext: Context,
        localFile: File,
        safDirectoryUri: String?,
        subfolderOverride: String
    ): PublishedExportResult {
        val baseSpec = classifyExportTarget(localFile)
        val targetSpec = if (subfolderOverride.isNotEmpty()) {
            baseSpec.copy(relativePath = "${baseSpec.relativePath}/$subfolderOverride")
        } else {
            baseSpec
        }
        var safPublishedUri: Uri? = null
        var safDisplayPath: String? = null

        // 1. Copy into user-selected SAF tree directory if provided / ユーザー指定の SAF フォルダツリーへコピー
        if (!safDirectoryUri.isNullOrBlank() && safDirectoryUri.startsWith("content://", ignoreCase = true)) {
            try {
                val treeUri = Uri.parse(safDirectoryUri)
                var treeDir = if (treeUri != null) DocumentFile.fromTreeUri(effectiveContext, treeUri) else null
                if (treeDir != null && treeDir.canWrite() && subfolderOverride.isNotEmpty()) {
                    for (seg in subfolderOverride.split('/').filter { it.isNotBlank() }) {
                        treeDir = treeDir?.findFile(seg)?.takeIf { it.isDirectory }
                            ?: treeDir?.createDirectory(seg)
                    }
                }
                if (treeDir != null && treeDir.canWrite()) {
                    try {
                        treeDir.findFile(localFile.name)?.delete()
                    } catch (_: Throwable) {
                    }
                    val docTarget = treeDir.createFile(targetSpec.mimeType, localFile.name)
                    if (docTarget != null) {
                        var copiedBytes = 0L
                        val outStream = try {
                            effectiveContext.contentResolver.openOutputStream(docTarget.uri, "wt")
                        } catch (_: Throwable) {
                            effectiveContext.contentResolver.openOutputStream(docTarget.uri)
                        }
                        outStream?.use { os ->
                            FileInputStream(localFile).use { fis ->
                                copiedBytes = fis.copyTo(os, bufferSize = 64 * 1024)
                            }
                            os.flush()
                        }
                        if (copiedBytes > 0L) {
                            safPublishedUri = docTarget.uri
                            val folderLabel = treeDir.name?.takeIf { it.isNotBlank() } ?: "Selected Folder"
                            safDisplayPath = "$folderLabel/${localFile.name}"
                        }
                    }
                }
            } catch (_: Throwable) {
                // Continue to MediaStore publishing even if SAF tree grant expired / SAF 権限失効時も MediaStore 公開は継続
            }
        }

        // 2. Atomically publish into Android MediaStore with IS_PENDING = 1 -> copy -> IS_PENDING = 0
        // 日本語: Android MediaStore への原子的公開（IS_PENDING = 1 で仮確保 → 64 KiB 転送 → IS_PENDING = 0 で確定）
        var mediaStoreUri: Uri? = null
        try {
            val resolver = effectiveContext.contentResolver
            val collection = targetSpec.collectionUri
            if (resolver != null && collection != null) {
                try {
                    resolver.delete(
                        collection,
                        "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND (" +
                            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR " +
                            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?)",
                        arrayOf(localFile.name, "${targetSpec.relativePath}/", targetSpec.relativePath)
                    )
                } catch (_: Throwable) {
                    // Ignore if row does not exist or belongs to another package / 既存行が無い場合や他アプリ所有行は無視
                }

                val pendingValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, localFile.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, targetSpec.mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, targetSpec.relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }

                val insertedUri = resolver.insert(collection, pendingValues)
                if (insertedUri != null) {
                    var copiedBytes = 0L
                    try {
                        resolver.openOutputStream(insertedUri)?.use { os ->
                            FileInputStream(localFile).use { fis ->
                                copiedBytes = fis.copyTo(os, bufferSize = 64 * 1024)
                            }
                            os.flush()
                        }
                    } catch (_: Throwable) {
                        copiedBytes = 0L
                    }

                    if (copiedBytes > 0L) {
                        val readyValues = ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }
                        try {
                            resolver.update(insertedUri, readyValues, null, null)
                        } catch (_: Throwable) {
                        }
                        mediaStoreUri = insertedUri
                    } else {
                        try {
                            resolver.delete(insertedUri, null, null)
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Safe no-op in headless JVM / Robolectric unit tests / ヘッドレス JVM テスト環境では安全にスキップ
        }

        val finalUriString = safPublishedUri?.toString() ?: mediaStoreUri?.toString()
        recordPublishedUri(localFile.absolutePath, finalUriString)
        val finalDisplayPath = when {
            safDisplayPath != null -> safDisplayPath
            mediaStoreUri != null -> "${targetSpec.relativePath}/${localFile.name}"
            else -> localFile.absolutePath
        }

        return PublishedExportResult(
            localFile = localFile,
            publishedUri = finalUriString,
            displayPath = finalDisplayPath
        )
    }

    private data class ExportMediaStoreSpec(
        val collectionUri: Uri?,
        val relativePath: String,
        val mimeType: String
    )

    /**
     * Routes output files into `Movies/BookCut Studio`, `Music/BookCut Studio`, `Pictures/BookCut Studio`,
     * or `Download/BookCut Studio` (for DPX, OpenEXR, XML/EDL/AAF/DRP/DRA interchange artifacts).
     *
     * 日本語: 拡張子に応じて適切な MediaStore コレクション（Movies / Music / Pictures / Download）を選択します。
     */
    private fun classifyExportTarget(file: File): ExportMediaStoreSpec {
        val ext = file.extension.lowercase(Locale.US)
        val mime = mimeTypeForExtension(ext)
        return when (ext) {
            "mp4", "m4v", "mov", "qt", "mkv", "webm" -> ExportMediaStoreSpec(
                collectionUri = safeUri { MediaStore.Video.Media.EXTERNAL_CONTENT_URI },
                relativePath = "Movies/BookCut Studio",
                mimeType = mime
            )
            "wav", "bwf", "m4a", "aac", "mp3" -> ExportMediaStoreSpec(
                collectionUri = safeUri { MediaStore.Audio.Media.EXTERNAL_CONTENT_URI },
                relativePath = "Music/BookCut Studio",
                mimeType = mime
            )
            "png", "jpg", "jpeg", "webp", "tif", "tiff", "heic", "heif" -> ExportMediaStoreSpec(
                collectionUri = safeUri { MediaStore.Images.Media.EXTERNAL_CONTENT_URI },
                relativePath = "Pictures/BookCut Studio",
                mimeType = mime
            )
            else -> ExportMediaStoreSpec(
                collectionUri = safeUri { MediaStore.Downloads.EXTERNAL_CONTENT_URI },
                relativePath = "Download/BookCut Studio",
                mimeType = mime
            )
        }
    }

    private inline fun safeUri(block: () -> Uri?): Uri? = try {
        block()
    } catch (_: Throwable) {
        null
    }

    /**
     * Detects whether [candidate] lies under shared external storage outside our own `/Android/data/<pkg>/` sandbox.
     *
     * 日本語: 候補パスがアプリ固有サンドボックス（`/Android/data/<pkg>/`）外の制限付き共有ストレージ領域かどうかを判定します。
     */
    private fun isRestrictedSharedStoragePath(context: Context?, candidate: File): Boolean {
        val absPath = candidate.absolutePath.replace('\\', '/')
        val matchesSharedRoot = RESTRICTED_SHARED_STORAGE_PREFIXES.any { prefix ->
            absPath.startsWith(prefix, ignoreCase = true)
        }
        if (!matchesSharedRoot) return false

        // Allow app-owned external sandbox directories (/storage/emulated/0/Android/data/<pkg>/...)
        // 日本語: アプリ自身が所有する外部サンドボックスディレクトリ配下は直接書き込み可能として許可
        if (absPath.contains("/Android/data/", ignoreCase = true)) {
            val allowedAppDirs = buildList {
                try { context?.filesDir?.absolutePath?.let(::add) } catch (_: Throwable) {}
                try { context?.cacheDir?.absolutePath?.let(::add) } catch (_: Throwable) {}
                try { context?.getExternalFilesDir(null)?.absolutePath?.let(::add) } catch (_: Throwable) {}
                try { context?.externalCacheDir?.absolutePath?.let(::add) } catch (_: Throwable) {}
            }
            if (allowedAppDirs.any { dir -> dir.isNotBlank() && absPath.startsWith(dir.replace('\\', '/')) }) {
                return false
            }
        }
        return true
    }

    private fun resolveAppExportsDirectory(context: Context?): File {
        try {
            val filesDir = context?.filesDir
            if (filesDir != null) {
                val dir = File(filesDir, "BookCutExports")
                dir.mkdirs()
                if (dir.exists() && dir.canWrite()) return dir
            }
        } catch (_: Throwable) {
        }

        try {
            val cacheDir = context?.cacheDir
            if (cacheDir != null) {
                val dir = File(cacheDir, "BookCutExports")
                dir.mkdirs()
                if (dir.exists() && dir.canWrite()) return dir
            }
        } catch (_: Throwable) {
        }

        val tmpBase = System.getProperty("java.io.tmpdir")?.takeIf { it.isNotBlank() } ?: "."
        return File(tmpBase, "BookCutExports").apply { mkdirs() }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .replace('/', '_')
            .replace('\\', '_')
            .replace(':', '_')
            .replace('*', '_')
            .replace('?', '_')
            .replace('"', '_')
            .replace('<', '_')
            .replace('>', '_')
            .replace('|', '_')
            .trim()
        return cleaned.ifBlank { "Timeline_1_Master.mp4" }
    }

    /**
     * Strips path-traversal (`..`) and filesystem-reserved characters from user-configured deliver subfolders.
     *
     * 日本語: ユーザー指定サブフォルダ名からパストラバーサル（`..`）やファイルシステム予約文字を無害化します。
     */
    private fun sanitizeSubfolder(raw: String): String {
        if (raw.isBlank()) return ""
        return raw.replace('\\', '/')
            .split('/')
            .map { seg ->
                seg.replace("..", "")
                    .replace(':', '_')
                    .replace('*', '_')
                    .replace('?', '_')
                    .replace('"', '_')
                    .replace('<', '_')
                    .replace('>', '_')
                    .replace('|', '_')
                    .trim()
            }
            .filter { it.isNotBlank() && it != "." }
            .joinToString("/")
    }
}
