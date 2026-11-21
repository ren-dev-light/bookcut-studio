/*
 * BookCut Studio — Camera Card Clone Tool, Checksum Verification, Proxies & Render Cache
 * (core/state/ResolveViewModelCloneAndProxies.kt)
 *
 * [English]
 * Implements verified camera-card media offloading (`executeCloneJobSuspend`) with streaming
 * CRC32 / MD5 / SHA-256 / xxHash64 verification and ASC `.mhl` Media Hash List generation, plus
 * Proxy Media transcoding/linking/unlinking, Replace Clip relinking, Optimized Media generation
 * and cleanup, and Smart/User Render Cache file purging.
 *
 * Data-Integrity Invariants:
 * 1. Read-Back Checksum Verification: Clone jobs compute source digests while streaming to disk,
 *    verify written byte counts, re-read the destination file to confirm digest parity, and emit
 *    a standard `.mhl` manifest before marking a job `Verified`.
 * 2. Non-Destructive Media Substitution: Proxy and Optimized Media paths attach alongside camera
 *    originals on [MediaPoolItem] so timelines seamlessly switch decode targets without altering edits.
 *
 * [日本語]
 * カメラカード等のメディア検証付きクローンコピー (`executeCloneJobSuspend`、CRC32 / MD5 / SHA-256 /
 * xxHash64 検証および `.mhl` マニフェスト出力)、プロキシメディアの生成・リンク・解除、クリップ差し替え、
 * 最適化メディア (Optimized Media) の生成・削除、およびレンダーキャッシュ削除を実装します。
 *
 * データ整合性の不変条件:
 * 1. 書き戻し再検証付きクローン: ストリーム書き込み中のソースハッシュ計算に加え、書き込み完了後のサイズ検証と
 *    出力ファイルの再読み込みハッシュ照合を通過した場合のみ `.mhl` を出力して検証完了とします。
 * 2. 非破壊メディア代替: プロキシおよび最適化メディアはカメラオリジナルを保持したまま [MediaPoolItem] に紐付けられ、
 *    編集タイムライン構造を変えずにデコード対象を切り替えられます。
 */
package io.github.bookcut.studio.core.state

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.deliver.CloneMhlEntry
import io.github.bookcut.studio.engine.deliver.DeliverRenderEngine
import io.github.bookcut.studio.engine.deliver.MediaCloneChecksumEngine
import io.github.bookcut.studio.engine.media.DecodePrecision
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Stream descriptor for a single file discovered during a Camera Card Clone job (local file or SAF document).
 * クローンジョブで検出された単一コピー対象ファイル（ローカルパスまたは SAF ドキュメント）のストリーム記述子。
 */
internal data class CloneSourceStreamSpec(
    val relativePath: String,
    val expectedBytes: Long,
    val localCanonicalPath: String?,
    val openStream: () -> InputStream?
)

internal fun ResolveViewModelImpl.executeCloneJobAsyncImpl(jobId: String) {
    appScope.launch(Dispatchers.IO) {
        executeCloneJobSuspend(jobId)
    }
}

/**
 * Executes a verified Camera Card Clone job on `Dispatchers.IO`: streams source files to destination
 * while computing checksums, verifies written sizes and read-back hashes, and writes an `.mhl` manifest.
 *
 * `Dispatchers.IO` 上で検証付きクローンジョブを実行します。コピー中のハッシュ計算に加え、書き込みサイズ検証と
 * 出力ファイルの再読み込みハッシュ照合を行い、完了時に `.mhl` マニフェストを生成します。
 */
internal suspend fun ResolveViewModelImpl.executeCloneJobSuspendImpl(jobId: String): Boolean = withContext(Dispatchers.IO) {
    val initialProj = _uiState.value.activeProject
    val job = initialProj.cloneJobs.firstOrNull { it.id == jobId } ?: return@withContext false
    updateCloneJobState(initialProj.id, jobId, progress = 1, status = "Copying...")

    val rawSrc = job.sourcePath.trim()
    val rawDst = job.destinationPath.trim().removePrefix("file://")
        .ifBlank { File(exportsDir, "Backups").absolutePath }

    runCatching {
        if (rawSrc.isEmpty()) {
            throw IllegalArgumentException("Source media path is empty")
        }

        val sourceItems = resolveCloneSourceSpecs(rawSrc)
        if (sourceItems.isEmpty()) {
            throw IllegalArgumentException("No readable media files found at '$rawSrc'")
        }

        var dstCandidate = File(rawDst)
        if (sourceItems.size == 1 &&
            dstCandidate.name.equals(sourceItems.first().relativePath, ignoreCase = true) &&
            !dstCandidate.isDirectory
        ) {
            dstCandidate = dstCandidate.parentFile ?: dstCandidate
        }

        val dstRoot = if (runCatching { dstCandidate.mkdirs(); dstCandidate.isDirectory && dstCandidate.canWrite() }.getOrDefault(false)) {
            dstCandidate
        } else if (rawDst.startsWith("/storage/emulated/0/Movies/BookCut Studio Media")) {
            File(storageRootDir, "Backups").apply { mkdirs() }
        } else {
            throw IllegalStateException("Destination directory cannot be created or written: $rawDst")
        }

        val totalExpectedBytes = sourceItems.sumOf { it.expectedBytes.coerceAtLeast(0L) }.coerceAtLeast(1L)
        var copiedBytes = 0L
        val mhlEntries = ArrayList<CloneMhlEntry>(sourceItems.size)
        val buf = ByteArray(65_536)
        var lastVerifiedHex = ""

        for (spec in sourceItems) {
            val safeRelPath = spec.relativePath
                .split('/', '\\')
                .filter { it.isNotBlank() && it != "." && it != ".." }
                .joinToString(File.separator)
                .ifBlank { "Cloned_Media.bin" }
            val dstFile = File(dstRoot, safeRelPath)
            dstFile.parentFile?.mkdirs()

            val dstCanonical = runCatching { dstFile.canonicalPath }.getOrDefault(dstFile.absolutePath)
            if (spec.localCanonicalPath != null && spec.localCanonicalPath == dstCanonical) {
                throw IllegalArgumentException("Source and destination refer to the same file '${dstFile.name}'")
            }

            val srcStream = spec.openStream()
                ?: throw IllegalStateException("Unable to open source stream for '${spec.relativePath}'")

            val (srcHex, bytesWritten) = srcStream.use { input ->
                copyAndComputeChecksum(
                    srcStream = input,
                    dst = dstFile,
                    checksumType = job.checksumType,
                    buf = buf
                ) { delta ->
                    copiedBytes += delta
                    val pct = ((copiedBytes * 85L) / max(totalExpectedBytes, copiedBytes)).toInt().coerceIn(1, 85)
                    updateCloneJobState(initialProj.id, jobId, progress = pct, status = "Copying ${dstFile.name}...")
                }
            }

            updateCloneJobState(initialProj.id, jobId, progress = 92, status = "Verifying ${dstFile.name}...")
            if (!dstFile.exists() || dstFile.length() != bytesWritten) {
                throw IllegalStateException(
                    "Written file size mismatch on '${dstFile.name}' (${dstFile.length()} != $bytesWritten)"
                )
            }
            if (spec.expectedBytes > 0L && dstFile.length() != spec.expectedBytes) {
                throw IllegalStateException(
                    "Incomplete copy on '${dstFile.name}' (${dstFile.length()} of ${spec.expectedBytes} bytes)"
                )
            }

            var verifiedBytes = 0L
            val verifyHex = BufferedInputStream(FileInputStream(dstFile)).use { verifyStream ->
                MediaCloneChecksumEngine.computeChecksum(
                    inputStream = verifyStream,
                    type = job.checksumType,
                    bufferSize = buf.size
                ) { n -> verifiedBytes += n }
            }
            if (verifiedBytes != bytesWritten) {
                throw IllegalStateException(
                    "Verification read size mismatch on '${dstFile.name}' ($verifiedBytes != $bytesWritten)"
                )
            }
            if (job.checksumType != CloneChecksumType.NONE && !srcHex.equals(verifyHex, ignoreCase = true)) {
                throw IllegalStateException(
                    "Checksum mismatch on '${dstFile.name}' ($srcHex != $verifyHex)"
                )
            }

            lastVerifiedHex = verifyHex
            mhlEntries.add(
                CloneMhlEntry(
                    relativeFileName = safeRelPath.replace(File.separatorChar, '/'),
                    fileSize = dstFile.length(),
                    checksumType = job.checksumType,
                    hashHex = verifyHex
                )
            )
        }

        val mhlFile = File(dstRoot, "${dstRoot.name.ifBlank { "Clone" }}_${System.currentTimeMillis() % 100000}.mhl")
        mhlFile.writeText(MediaCloneChecksumEngine.buildMhlXml(mhlEntries), Charsets.UTF_8)

        updateCloneJobState(
            initialProj.id,
            jobId,
            progress = 100,
            status = "Verified (${job.checksumType.label} + .mhl)",
            computedHash = lastVerifiedHex
        )
        _uiState.update {
            it.copy(statusBannerMessage = "Clone verified (${sourceItems.size} file(s), ${mhlFile.name} written)")
        }
        true
    }.getOrElse { err ->
        val reason = err.message?.takeIf { it.isNotBlank() } ?: "Source media could not be opened or read"
        updateCloneJobState(initialProj.id, jobId, progress = 0, status = "Failed: $reason")
        _uiState.update {
            it.copy(statusBannerMessage = "Clone failed: $reason")
        }
        false
    }
}

internal fun ResolveViewModelImpl.resolveCloneSourceSpecs(rawSrc: String): List<CloneSourceStreamSpec> {
    if (rawSrc.startsWith("content://", ignoreCase = true)) {
        val ctx = appContext ?: ResolveApplication.instance
            ?: throw IllegalStateException("Android ContentResolver unavailable for SAF URI '$rawSrc'")
        val resolver = ctx.contentResolver
            ?: throw IllegalStateException("Android ContentResolver unavailable for SAF URI '$rawSrc'")
        val uri = Uri.parse(rawSrc)

        val treeDoc = runCatching { DocumentFile.fromTreeUri(ctx, uri) }.getOrNull()
        if (treeDoc != null && treeDoc.isDirectory) {
            val collected = ArrayList<CloneSourceStreamSpec>()
            fun collectTree(dir: DocumentFile, prefix: String, depth: Int) {
                if (depth > 8) return
                for (child in dir.listFiles()) {
                    if (child.isDirectory) {
                        val sub = sanitizeCloneFileName(child.name ?: "Folder")
                        collectTree(child, if (prefix.isEmpty()) sub else "$prefix/$sub", depth + 1)
                    } else if (child.isFile && child.canRead()) {
                        val fName = sanitizeCloneFileName(child.name ?: resolveSafUriDisplayNameAndSize(ctx, child.uri).first)
                        val rel = if (prefix.isEmpty()) fName else "$prefix/$fName"
                        val childUri = child.uri
                        collected.add(
                            CloneSourceStreamSpec(
                                relativePath = rel,
                                expectedBytes = child.length().coerceAtLeast(0L),
                                localCanonicalPath = null,
                                openStream = { resolver.openInputStream(childUri) }
                            )
                        )
                    }
                }
            }
            collectTree(treeDoc, "", 0)
            if (collected.isEmpty()) {
                throw IllegalArgumentException("Selected SAF folder contains no readable files")
            }
            return collected
        }

        val (displayName, sizeBytes) = resolveSafUriDisplayNameAndSize(ctx, uri)
        // Probe openInputStream upfront so unreadable / expired SAF URIs fail immediately with a clear error
        val probeOk = runCatching {
            resolver.openInputStream(uri)?.use { true } ?: false
        }.getOrDefault(false)
        if (!probeOk) {
            throw IllegalArgumentException("Unable to open SAF content URI '$rawSrc'")
        }
        return listOf(
            CloneSourceStreamSpec(
                relativePath = sanitizeCloneFileName(displayName),
                expectedBytes = sizeBytes.coerceAtLeast(0L),
                localCanonicalPath = null,
                openStream = { resolver.openInputStream(uri) }
            )
        )
    }

    val cleanLocalPath = if (rawSrc.startsWith("file://", ignoreCase = true)) {
        runCatching { Uri.parse(rawSrc).path }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: rawSrc.removePrefix("file://")
    } else {
        rawSrc
    }
    val srcRoot = File(cleanLocalPath)
    if (!srcRoot.exists() || !srcRoot.canRead()) {
        throw IllegalArgumentException("Source media cannot be opened or read: '$rawSrc'")
    }
    return when {
        srcRoot.isDirectory -> {
            val files = srcRoot.walkTopDown()
                .filter { it.isFile && it.canRead() }
                .map { file ->
                    val canon = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                    CloneSourceStreamSpec(
                        relativePath = file.relativeTo(srcRoot).invariantSeparatorsPath,
                        expectedBytes = file.length().coerceAtLeast(0L),
                        localCanonicalPath = canon,
                        openStream = { BufferedInputStream(FileInputStream(file)) }
                    )
                }
                .toList()
            if (files.isEmpty()) {
                throw IllegalArgumentException("Source folder contains no readable files: '$rawSrc'")
            }
            files
        }
        srcRoot.isFile -> {
            val canon = runCatching { srcRoot.canonicalPath }.getOrDefault(srcRoot.absolutePath)
            listOf(
                CloneSourceStreamSpec(
                    relativePath = sanitizeCloneFileName(srcRoot.name),
                    expectedBytes = srcRoot.length().coerceAtLeast(0L),
                    localCanonicalPath = canon,
                    openStream = { BufferedInputStream(FileInputStream(srcRoot)) }
                )
            )
        }
        else -> throw IllegalArgumentException("Unsupported source media path: '$rawSrc'")
    }
}

internal fun ResolveViewModelImpl.resolveSafUriDisplayNameAndSize(ctx: Context, uri: Uri): Pair<String, Long> {
    var queriedName: String? = null
    var queriedSize = 0L
    runCatching {
        ctx.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) queriedName = cursor.getString(nameIdx)?.trim()
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) queriedSize = cursor.getLong(sizeIdx).coerceAtLeast(0L)
            }
        }
    }
    val fallbackSeg = uri.lastPathSegment
        ?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
        ?.substringAfterLast('/')
        ?.substringAfterLast(':')
        ?.trim()
        .orEmpty()
    val candidate = queriedName?.takeIf { it.isNotEmpty() } ?: fallbackSeg
    val hasExt = candidate.contains('.') && candidate.substringAfterLast('.').length in 1..10
    if (candidate.isNotEmpty() && !candidate.all { it.isDigit() } && hasExt) {
        return candidate to queriedSize
    }
    val mime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()?.trim()?.lowercase(Locale.US).orEmpty()
    val ext = runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: when {
            mime == "video/quicktime" -> "mov"
            mime.startsWith("video/") -> "mp4"
            mime == "audio/wav" || mime == "audio/x-wav" -> "wav"
            mime.startsWith("audio/") -> "m4a"
            mime == "image/jpeg" -> "jpg"
            mime.contains("dng") -> "dng"
            mime.startsWith("image/") -> "png"
            else -> "bin"
        }
    val stem = candidate.trimEnd('.').takeIf { it.isNotEmpty() && !it.all(Char::isDigit) }
        ?: "Cloned_Clip_${uri.toString().hashCode().toUInt().toString(16)}"
    return "$stem.$ext" to queriedSize
}

internal fun ResolveViewModelImpl.sanitizeCloneFileName(raw: String): String =
    raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "Cloned_Media.bin" }

internal fun ResolveViewModelImpl.updateCloneJobState(
    projectId: String,
    jobId: String,
    progress: Int,
    status: String,
    computedHash: String? = null
) {
    _uiState.update { s ->
        s.copy(
            projects = s.projects.map { p ->
                if (p.id != projectId) p else p.copy(
                    cloneJobs = p.cloneJobs.map { cj ->
                        if (cj.id == jobId) {
                            cj.copy(
                                progressPercent = progress.toFloat(),
                                status = status,
                                computedHash = computedHash ?: cj.computedHash
                            )
                        } else cj
                    }
                )
            }
        )
    }
}

internal fun ResolveViewModelImpl.copyAndComputeChecksum(
    srcStream: InputStream,
    dst: File,
    checksumType: CloneChecksumType,
    buf: ByteArray,
    onBytes: (Long) -> Unit
): Pair<String, Long> {
    val hasher = MediaCloneChecksumEngine.StreamingHasher(checksumType)
    var totalWritten = 0L
    BufferedOutputStream(FileOutputStream(dst)).use { fos ->
        while (true) {
            val n = srcStream.read(buf)
            if (n <= 0) break
            fos.write(buf, 0, n)
            hasher.update(buf, 0, n)
            totalWritten += n.toLong()
            onBytes(n.toLong())
        }
        fos.flush()
    }
    return hasher.finishHex() to totalWritten
}

internal fun ResolveViewModelImpl.computeScaledTranscodeDimensions(
    srcW: Int,
    srcH: Int,
    scaleFactor: Float
): Pair<Int, Int> {
    val safeSrcW = srcW.takeIf { it > 0 } ?: 1920
    val safeSrcH = srcH.takeIf { it > 0 } ?: 1080
    val isVertical = safeSrcW < safeSrcH
    val maxW = if (isVertical) 2160 else 3840
    val maxH = if (isVertical) 3840 else 2160

    val safeScale = scaleFactor.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.05f, 1.0f) ?: 0.5f
    var scaledW = safeSrcW.toFloat() * safeScale
    var scaledH = safeSrcH.toFloat() * safeScale

    val minShortSide = 144f
    val shortSide = min(scaledW, scaledH).coerceAtLeast(1f)
    if (shortSide < minShortSide) {
        val boost = minShortSide / shortSide
        scaledW *= boost
        scaledH *= boost
    }
    if (scaledW > maxW.toFloat() || scaledH > maxH.toFloat()) {
        val fit = min(maxW.toFloat() / scaledW, maxH.toFloat() / scaledH)
        scaledW *= fit
        scaledH *= fit
    }
    val evenW = (((scaledW.roundToInt() + 1) / 2) * 2).coerceIn(144, maxW)
    val evenH = (((scaledH.roundToInt() + 1) / 2) * 2).coerceIn(144, maxH)
    return evenW to evenH
}

internal fun ResolveViewModelImpl.resolveProxyScaleFactor(resolutionSetting: String, srcW: Int, srcH: Int): Float {
    val norm = resolutionSetting.trim().lowercase(Locale.US)
    return when {
        norm.contains("original") || norm.contains("full") -> 1.0f
        norm.contains("eighth") || norm.contains("1/8") -> 0.125f
        norm.contains("quarter") || norm.contains("1/4") -> 0.25f
        norm.contains("half") || norm.contains("1/2") -> 0.5f
        else -> if (max(srcW, srcH) >= 3840) 0.25f else 0.5f
    }
}

internal fun ResolveViewModelImpl.resolveOptimizedScaleFactor(resolutionSetting: String, srcW: Int, srcH: Int): Float {
    val norm = resolutionSetting.trim().lowercase(Locale.US)
    return when {
        norm.contains("original") || norm.contains("full") -> 1.0f
        norm.contains("eighth") || norm.contains("1/8") -> 0.125f
        norm.contains("quarter") || norm.contains("1/4") -> 0.25f
        norm.contains("half") || norm.contains("1/2") -> 0.5f
        else -> if (max(srcW, srcH) >= 3840) 0.5f else 1.0f
    }
}

internal fun ResolveViewModelImpl.resolveProxyDirectory(project: ResolveProject): File {
    val customRaw = project.settings.proxyGenerationLocationPath.trim()
        .removePrefix("file://")
        .takeIf {
            it.isNotBlank() &&
                !it.startsWith("content://", ignoreCase = true) &&
                !it.equals("Ask When Creating", ignoreCase = true)
        }
    if (customRaw != null) {
        val candidate = File(customRaw)
        if (runCatching { candidate.mkdirs(); candidate.exists() && candidate.canWrite() }.getOrDefault(false)) {
            return candidate
        }
    }
    return File(storageRootDir, "ProxyMedia").apply { mkdirs() }
}

/**
 * Generates quarter/half-resolution H.264 MP4 (or still) Proxy Media for [mediaId] and links the
 * resulting proxy file non-destructively onto the [MediaPoolItem].
 *
 * 指定された [mediaId] に対して縮小解像度のプロキシメディアを生成し、[MediaPoolItem] に非破壊リンクします。
 */
internal suspend fun ResolveViewModelImpl.generateProxyMediaSuspendImpl(mediaId: String): File? = withContext(Dispatchers.Default) {
    val proj = _uiState.value.activeProject
    val item = proj.mediaPool.firstOrNull { it.id == mediaId } ?: return@withContext null

    val srcW = item.width.takeIf { it > 0 } ?: proj.settings.timelineResolutionWidth.coerceAtLeast(320)
    val srcH = item.height.takeIf { it > 0 } ?: proj.settings.timelineResolutionHeight.coerceAtLeast(180)
    val scale = resolveProxyScaleFactor(proj.settings.proxyMediaResolution, srcW, srcH)
    val (proxyW, proxyH) = computeScaledTranscodeDimensions(srcW, srcH, scale)

    _uiState.update { s ->
        s.copy(
            projects = s.projects.map { p ->
                if (p.id != proj.id) p else p.copy(
                    mediaPool = p.mediaPool.map { m ->
                        if (m.id == mediaId) m.copy(proxyStatus = "Generating") else m
                    }
                )
            },
            statusBannerMessage = "Generating Proxy (${proxyW}x${proxyH}) for '${item.name}'..."
        )
    }

    val proxyDir = resolveProxyDirectory(proj)
    val fmtSpec = proj.settings.proxyMediaFormat.trim()
    val isIntraMov = fmtSpec.contains("ProRes", ignoreCase = true) || fmtSpec.contains("DNxHR", ignoreCase = true)
    val isHevc = fmtSpec.contains("H.265", ignoreCase = true) || fmtSpec.contains("HEVC", ignoreCase = true)
    val containerFmt = if (isIntraMov) "QuickTime" else "MP4"
    val videoCodec = when {
        isIntraMov -> fmtSpec
        isHevc -> "H.265"
        else -> "H.264"
    }
    val ext = if (isIntraMov) "mov" else "mp4"
    val bitrateKbps = when {
        isIntraMov -> max(18_000, ((proxyW.toLong() * proxyH.toLong() * 24L) / 1000L).toInt()).coerceAtMost(120_000)
        isHevc -> max(4_500, ((proxyW.toLong() * proxyH.toLong() * 8L) / 1000L).toInt()).coerceAtMost(45_000)
        else -> max(6_000, ((proxyW.toLong() * proxyH.toLong() * 10L) / 1000L).toInt()).coerceAtMost(50_000)
    }
    val gopFrames = if (isIntraMov) 1 else 12

    val proxyFile = File(proxyDir, "${item.id}_proxy.$ext")
    val fps = item.nativeFps.takeIf { it.isFinite() && it > 0.0 }
        ?: item.fps.takeIf { it.isFinite() && it > 0.0 }
        ?: proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 }
        ?: 24.0
    val durFrames = item.durationFrames.coerceAtLeast(1L)
    val srcStart = item.subclipInFrame.coerceAtLeast(0L)
    val srcMax = max(srcStart + durFrames, item.durationFrames.coerceAtLeast(1L))
    val hasAudio = item.audioChannels > 0 &&
        item.type != MediaItemType.VIDEO_ONLY &&
        item.type != MediaItemType.STILL_IMAGE &&
        item.type != MediaItemType.RAW_PHOTO

    val proxyClips = buildList {
        add(
            TimelineClip(
                id = "proxy_v_${item.id}",
                mediaPoolItemId = item.id,
                name = item.name,
                trackType = TrackType.VIDEO,
                trackIndex = 1,
                recordStartFrame = 0L,
                durationFrames = durFrames,
                sourceStartFrame = srcStart,
                sourceMaxFrames = srcMax
            )
        )
        if (hasAudio) {
            add(
                TimelineClip(
                    id = "proxy_a_${item.id}",
                    mediaPoolItemId = item.id,
                    name = item.name,
                    trackType = TrackType.AUDIO,
                    trackIndex = 1,
                    recordStartFrame = 0L,
                    durationFrames = durFrames,
                    sourceStartFrame = srcStart,
                    sourceMaxFrames = srcMax
                )
            )
        }
    }

    val tempTl = TimelineModel(
        id = "tl_proxy_${item.id}",
        name = "Proxy_${item.name}",
        useCustomSettings = true,
        customWidth = proxyW,
        customHeight = proxyH,
        customFps = fps,
        clips = proxyClips
    )
    val proxyJob = RenderQueueJob(
        id = "proxy_job_${item.id}",
        jobNumber = 1,
        projectName = proj.name,
        timelineName = tempTl.name,
        settings = DeliverRenderSettings(
            customFileName = "${item.id}_proxy",
            targetDirectory = proxyDir.absolutePath,
            format = containerFmt,
            videoCodec = videoCodec,
            width = proxyW,
            height = proxyH,
            frameRate = fps,
            qualityBitrateKbps = bitrateKbps,
            keyframeIntervalFrames = gopFrames,
            exportAudio = hasAudio,
            audioCodec = "AAC",
            audioSampleRate = item.audioSampleRate.takeIf { it >= 8_000 } ?: 48_000,
            useProxyMedia = false,
            useOptimizedMedia = false
        ),
        outputFilePath = proxyFile.absolutePath
    )
    val res = DeliverRenderEngine.renderTimelineJob(
        project = proj,
        timeline = tempTl,
        job = proxyJob,
        frameProvider = { fIdx, w, h ->
            RealMediaDecoder.decodeFramePixels(
                context = appContext,
                item = item,
                frameIndex = (srcStart + fIdx).coerceAtLeast(0L),
                width = w,
                height = h,
                precision = DecodePrecision.FRAME_ACCURATE,
                preferProxy = false,
                proxyHandlingMode = ProxyHandlingMode.DISABLE_ALL_PROXIES,
                useOptimizedMedia = false,
                mediaPool = proj.mediaPool
            )
        },
        onProgress = { _, _ -> },
        context = appContext,
        customLuts = customLuts
    )

    val builtFile = res.getOrNull()
    val isProxyValid = builtFile != null && builtFile.exists() && builtFile.length() > 512L && runCatching {
        RealMediaDecoder.probeMedia(
            context = appContext,
            uriOrPath = builtFile.absolutePath,
            fallbackName = builtFile.name,
            defaultFps = fps
        ).durationFrames > 0L
    }.getOrDefault(false)
    if (builtFile != null && isProxyValid) {
        RealMediaDecoder.clearFrameCaches()
        mutateProject(
            UndoStackDomain.TIMELINE_EDITORIAL,
            "Generated Proxy Media (${proxyW}x${proxyH} $videoCodec) for '${item.name}'"
        ) { p ->
            p.copy(
                mediaPool = p.mediaPool.map { m ->
                    if (m.id == mediaId) {
                        m.copy(
                            proxyStatus = "Available",
                            proxyFilePath = builtFile.absolutePath
                        )
                    } else m
                }
            )
        }
        builtFile
    } else {
        runCatching { if (builtFile != null && builtFile.exists()) builtFile.delete() }
        _uiState.update { s ->
            s.copy(
                projects = s.projects.map { p ->
                    if (p.id != proj.id) p else p.copy(
                        mediaPool = p.mediaPool.map { m ->
                            if (m.id == mediaId) m.copy(proxyStatus = "None") else m
                        }
                    )
                },
                statusBannerMessage = "Proxy generation failed for '${item.name}'"
            )
        }
        null
    }
}

internal fun ResolveViewModelImpl.generateProxyMediaAsyncImpl(mediaId: String) {
    if (mediaId.isBlank()) return
    appScope.launch(Dispatchers.Default) {
        generateProxyMediaSuspend(mediaId)
    }
}

internal fun ResolveViewModelImpl.generateProxyMediaForClipsImpl(mediaIds: Set<String>) {
    val snap = _uiState.value
    val candidateIds = mediaIds.ifEmpty { snap.selectedMediaPoolItemIds }
    val validIds = snap.activeProject.mediaPool
        .filter {
            it.id in candidateIds &&
                it.type != MediaItemType.TIMELINE &&
                it.type != MediaItemType.PHOTO_ALBUM &&
                it.type != MediaItemType.AUDIO
        }
        .map { it.id }
    if (validIds.isEmpty()) return

    _uiState.update { s ->
        val activeId = s.activeProject.id
        s.copy(
            projects = s.projects.map { p ->
                if (p.id != activeId) p else p.copy(
                    mediaPool = p.mediaPool.map { m ->
                        if (m.id in validIds) m.copy(proxyStatus = "Generating") else m
                    }
                )
            },
            statusBannerMessage = "Generating Proxy Media for ${validIds.size} clip(s)..."
        )
    }

    appScope.launch(Dispatchers.Default) {
        var completed = 0
        for (id in validIds) {
            if (generateProxyMediaSuspend(id) != null) {
                completed++
            }
        }
        if (validIds.size > 1) {
            _uiState.update {
                it.copy(
                    renderCacheRevision = it.renderCacheRevision + 1L,
                    statusBannerMessage = "Generated Proxy Media for $completed/${validIds.size} clip(s)"
                )
            }
        }
    }
}

internal fun ResolveViewModelImpl.requestLinkProxyMediaImpl(mediaId: String) {
    val targetId = mediaId.ifBlank { _uiState.value.selectedMediaPoolItemIds.firstOrNull().orEmpty() }
    if (targetId.isBlank()) return
    val hook = onLinkProxyMediaRequested
    if (hook != null) {
        hook.invoke(targetId)
    } else {
        _uiState.update { it.copy(statusBannerMessage = "Select proxy media file to link") }
    }
}

/**
 * Links an external proxy media file or SAF URI onto [mediaId] for proxy-preferred playback.
 * 外部プロキシメディアのパスまたは SAF URI を指定された [mediaId] へ手動リンクします。
 */
internal fun ResolveViewModelImpl.linkProxyMediaPathImpl(mediaId: String, proxyPathOrUri: String) {
    val cleanId = mediaId.ifBlank { _uiState.value.selectedMediaPoolItemIds.firstOrNull().orEmpty() }
    val cleanRaw = proxyPathOrUri.trim()
    if (cleanId.isBlank() || cleanRaw.isBlank()) return
    val normalizedPath = if (cleanRaw.startsWith("file://", ignoreCase = true)) {
        runCatching { android.net.Uri.parse(cleanRaw).path }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: cleanRaw.removePrefix("file://")
    } else {
        cleanRaw
    }
    val itemName = _uiState.value.activeProject.mediaPool.firstOrNull { it.id == cleanId }?.name
        ?: _uiState.value.powerBinItems.firstOrNull { it.id == cleanId }?.name
        ?: "Clip"
    RealMediaDecoder.clearFrameCaches()
    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Linked Proxy Media for '$itemName'"
    ) { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { m ->
                if (m.id == cleanId) {
                    m.copy(
                        proxyFilePath = normalizedPath,
                        proxyStatus = "Available"
                    )
                } else m
            }
        )
    }
    var updatedPowerBins: List<MediaPoolItem>? = null
    _uiState.update { cur ->
        val nextPowerBins = if (cur.powerBinItems.any { it.id == cleanId }) {
            cur.powerBinItems.map { m ->
                if (m.id == cleanId) m.copy(proxyFilePath = normalizedPath, proxyStatus = "Available") else m
            }.also { updatedPowerBins = it }
        } else cur.powerBinItems
        cur.copy(
            powerBinItems = nextPowerBins,
            renderCacheRevision = cur.renderCacheRevision + 1L
        )
    }
    updatedPowerBins?.let { persistPowerBinItems(it) }
}

/**
 * Clears linked proxy paths on [mediaIds] so playback falls back to camera originals or optimized media.
 * 指定された [mediaIds] のプロキシリンクを解除し、カメラオリジナル（または最適化メディア）参照へ戻します。
 */
internal fun ResolveViewModelImpl.unlinkProxyMediaImpl(mediaIds: Set<String>) {
    val targets = mediaIds.ifEmpty { _uiState.value.selectedMediaPoolItemIds }
    if (targets.isEmpty()) return
    RealMediaDecoder.clearFrameCaches()
    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Unlinked Proxy Media (${targets.size} clip(s))"
    ) { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { m ->
                if (m.id in targets) {
                    m.copy(
                        proxyFilePath = null,
                        proxyStatus = "None"
                    )
                } else m
            }
        )
    }
    var updatedPowerBins: List<MediaPoolItem>? = null
    _uiState.update { cur ->
        val nextPowerBins = if (cur.powerBinItems.any { it.id in targets }) {
            cur.powerBinItems.map { m ->
                if (m.id in targets) m.copy(proxyFilePath = null, proxyStatus = "None") else m
            }.also { updatedPowerBins = it }
        } else cur.powerBinItems
        cur.copy(
            powerBinItems = nextPowerBins,
            renderCacheRevision = cur.renderCacheRevision + 1L,
            statusBannerMessage = "Unlinked Proxy Media (${targets.size} clip(s))"
        )
    }
    updatedPowerBins?.let { persistPowerBinItems(it) }
}

internal fun ResolveViewModelImpl.requestReplaceMediaClipImpl(mediaId: String) {
    val targetId = mediaId.ifBlank { _uiState.value.selectedMediaPoolItemIds.firstOrNull().orEmpty() }
    if (targetId.isBlank()) return
    val hook = onReplaceMediaClipRequested
    if (hook != null) {
        hook.invoke(targetId)
    } else {
        _uiState.update { it.copy(statusBannerMessage = "Select replacement media file") }
    }
}

internal fun ResolveViewModelImpl.replaceMediaClipPathImpl(
    mediaId: String,
    newPathOrUri: String,
    displayName: String?
) {
    val targetId = mediaId.ifBlank { _uiState.value.selectedMediaPoolItemIds.firstOrNull().orEmpty() }
    val cleanUri = newPathOrUri.trim()
    if (targetId.isBlank() || cleanUri.isBlank()) return
    appScope.launch(Dispatchers.IO) {
        replaceMediaClipPathSuspend(targetId, cleanUri, displayName)
    }
}

/**
 * Relinks an existing [MediaPoolItem] and its timeline clip references to [newPathOrUri], re-probing
 * technical metadata while preserving editorial trims, keyframes, and grades.
 *
 * 既存の編集点・キーフレーム・カラーグレードを維持したまま、[MediaPoolItem] の参照先メディアを差し替えます。
 */
internal suspend fun ResolveViewModelImpl.replaceMediaClipPathSuspendImpl(
    mediaId: String,
    newPathOrUri: String,
    displayName: String? = null
): MediaPoolItem? = withContext(Dispatchers.IO) {
    val targetId = mediaId.ifBlank { _uiState.value.selectedMediaPoolItemIds.firstOrNull().orEmpty() }
    val cleanUri = newPathOrUri.trim()
    if (targetId.isBlank() || cleanUri.isBlank()) return@withContext null

    val snapProj = _uiState.value.activeProject
    val existing = snapProj.mediaPool.firstOrNull { it.id == targetId } ?: return@withContext null
    val normalizedPath = if (cleanUri.startsWith("file://", ignoreCase = true)) {
        runCatching { android.net.Uri.parse(cleanUri).path }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: cleanUri.removePrefix("file://")
    } else {
        cleanUri
    }
    val resolvedName = displayName?.trim()?.takeIf { it.isNotBlank() }
        ?: normalizedPath.substringAfterLast('/').substringAfterLast('\\').takeIf { it.isNotBlank() }
        ?: existing.name

    val defaultFps = existing.fps.takeIf { it.isFinite() && it > 0.0 }
        ?: snapProj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 }
        ?: 24.0
    val probe = RealMediaDecoder.probeMedia(
        context = appContext,
        uriOrPath = normalizedPath,
        fallbackName = resolvedName,
        defaultFps = defaultFps
    )
    val probedFps = probe.fps.takeIf { it.isFinite() && it > 0.0 } ?: defaultFps
    val probedDur = probe.durationFrames.coerceAtLeast(1L)
    val updatedItem = existing.copy(
        name = resolvedName,
        filePathOrUri = normalizedPath,
        type = if (existing.type == MediaItemType.SUBCLIP || existing.type == MediaItemType.MULTICAM_CLIP) {
            existing.type
        } else {
            probe.type
        },
        width = if (probe.type == MediaItemType.AUDIO) 0 else probe.width.coerceAtLeast(1),
        height = if (probe.type == MediaItemType.AUDIO) 0 else probe.height.coerceAtLeast(1),
        fps = probedFps,
        nativeFps = probedFps,
        durationFrames = probedDur,
        startTc = probe.startTc.ifBlank { existing.startTc },
        videoCodec = probe.videoCodec.ifBlank { existing.videoCodec },
        audioCodec = probe.audioCodec.ifBlank { existing.audioCodec },
        audioChannels = probe.audioChannels.coerceAtLeast(0),
        audioSampleRate = if (probe.audioChannels > 0) probe.audioSampleRate.coerceAtLeast(8_000) else 0,
        bitDepth = probe.bitDepth.coerceIn(8, 32),
        proxyFilePath = null,
        proxyStatus = "None",
        optimizedMediaFilePath = null,
        optimizedMediaStatus = "None"
    )

    RealMediaDecoder.clearFrameCaches()
    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        "Replaced clip '${existing.name}' with '$resolvedName'"
    ) { proj ->
        proj.copy(
            mediaPool = proj.mediaPool.map { m -> if (m.id == targetId) updatedItem else m },
            timelines = proj.timelines.map { tl ->
                tl.copy(
                    clips = tl.clips.map { tc ->
                        if (tc.mediaPoolItemId == targetId) {
                            tc.copy(
                                name = if (tc.name == existing.name) resolvedName else tc.name,
                                sourceMaxFrames = max(tc.sourceStartFrame + tc.durationFrames, probedDur)
                            )
                        } else tc
                    }
                )
            }
        )
    }
    _uiState.update { it.copy(renderCacheRevision = it.renderCacheRevision + 1L) }

    if (updatedItem.audioChannels > 0 || updatedItem.type == MediaItemType.AUDIO || updatedItem.type == MediaItemType.VIDEO) {
        RealAudioDecoder.preloadMediaPoolAudioAsync(appContext, listOf(updatedItem))
    }
    updatedItem
}

/**
 * Generates high-speed intra-frame Optimized Media assets for [mediaIds] to accelerate complex playback.
 * 選択された [mediaIds] に対して再生負荷を軽減する最適化メディア (Optimized Media) を生成します。
 */
internal suspend fun ResolveViewModelImpl.generateOptimizedMediaSuspendImpl(mediaIds: Set<String>): List<File> = withContext(Dispatchers.Default) {
    val snap = _uiState.value
    val candidateIds = mediaIds.ifEmpty { snap.selectedMediaPoolItemIds }
    val targets = snap.activeProject.mediaPool.filter {
        it.id in candidateIds &&
            it.type != MediaItemType.TIMELINE &&
            it.type != MediaItemType.PHOTO_ALBUM &&
            it.type != MediaItemType.AUDIO
    }
    if (targets.isEmpty()) return@withContext emptyList()

    val optDir = File(storageRootDir, "OptimizedMedia").apply { mkdirs() }
    val activeProjId = snap.activeProject.id
    val targetIdSet = targets.map { it.id }.toSet()
    _uiState.update { s ->
        s.copy(
            projects = s.projects.map { p ->
                if (p.id != activeProjId) p else p.copy(
                    mediaPool = p.mediaPool.map { m ->
                        if (m.id in targetIdSet) m.copy(optimizedMediaStatus = "Generating") else m
                    }
                )
            },
            statusBannerMessage = "Generating Optimized Media for ${targets.size} clip(s)..."
        )
    }

    val generated = ArrayList<File>(targets.size)
    for (item in targets) {
        val proj = _uiState.value.activeProject
        val srcW = item.width.takeIf { it > 0 } ?: proj.settings.timelineResolutionWidth.coerceAtLeast(320)
        val srcH = item.height.takeIf { it > 0 } ?: proj.settings.timelineResolutionHeight.coerceAtLeast(180)
        val scale = resolveOptimizedScaleFactor(proj.settings.optimizedMediaResolution, srcW, srcH)
        val (optW, optH) = computeScaledTranscodeDimensions(srcW, srcH, scale)

        val optFmt = proj.settings.optimizedMediaFormat.trim().ifBlank { "DNxHR HQX" }
        val isMov = optFmt.contains("DNxHR", ignoreCase = true) || optFmt.contains("ProRes", ignoreCase = true)
        val isHevc = optFmt.contains("H.265", ignoreCase = true) || optFmt.contains("HEVC", ignoreCase = true)
        val container = if (isMov) "QuickTime" else "MP4"
        val ext = if (isMov) "mov" else "mp4"
        val codec = when {
            isMov -> optFmt
            isHevc -> "H.265"
            else -> "H.264"
        }
        val bitrateKbps = max(35_000, ((optW.toLong() * optH.toLong() * 32L) / 1000L).toInt()).coerceAtMost(180_000)
        val fps = item.fps.takeIf { it.isFinite() && it > 0.0 }
            ?: proj.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 }
            ?: 24.0
        val durFrames = item.durationFrames.coerceAtLeast(1L)
        val srcStart = item.subclipInFrame.coerceAtLeast(0L)
        val srcMax = max(srcStart + durFrames, item.durationFrames.coerceAtLeast(1L))
        val hasAudio = item.audioChannels > 0 &&
            item.type != MediaItemType.VIDEO_ONLY &&
            item.type != MediaItemType.STILL_IMAGE &&
            item.type != MediaItemType.RAW_PHOTO

        val outFile = File(optDir, "${item.id}_optimized.$ext")
        val optClips = buildList {
            add(
                TimelineClip(
                    id = "opt_v_${item.id}",
                    mediaPoolItemId = item.id,
                    name = item.name,
                    trackType = TrackType.VIDEO,
                    trackIndex = 1,
                    recordStartFrame = 0L,
                    durationFrames = durFrames,
                    sourceStartFrame = srcStart,
                    sourceMaxFrames = srcMax
                )
            )
            if (hasAudio) {
                add(
                    TimelineClip(
                        id = "opt_a_${item.id}",
                        mediaPoolItemId = item.id,
                        name = item.name,
                        trackType = TrackType.AUDIO,
                        trackIndex = 1,
                        recordStartFrame = 0L,
                        durationFrames = durFrames,
                        sourceStartFrame = srcStart,
                        sourceMaxFrames = srcMax
                    )
                )
            }
        }
        val tempTl = TimelineModel(
            id = "tl_opt_${item.id}",
            name = "Opt_${item.name}",
            useCustomSettings = true,
            customWidth = optW,
            customHeight = optH,
            customFps = fps,
            clips = optClips
        )
        val optJob = RenderQueueJob(
            id = "opt_job_${item.id}",
            jobNumber = 1,
            projectName = proj.name,
            timelineName = tempTl.name,
            settings = DeliverRenderSettings(
                customFileName = "${item.id}_optimized",
                targetDirectory = optDir.absolutePath,
                format = container,
                videoCodec = codec,
                width = optW,
                height = optH,
                frameRate = fps,
                qualityBitrateKbps = bitrateKbps,
                keyframeIntervalFrames = 1,
                exportAudio = hasAudio,
                audioCodec = "AAC",
                audioSampleRate = item.audioSampleRate.takeIf { it >= 8_000 } ?: 48_000,
                useProxyMedia = false,
                useOptimizedMedia = false
            ),
            outputFilePath = outFile.absolutePath
        )
        val res = DeliverRenderEngine.renderTimelineJob(
            project = proj,
            timeline = tempTl,
            job = optJob,
            frameProvider = { fIdx, w, h ->
                RealMediaDecoder.decodeFramePixels(
                    context = appContext,
                    item = item,
                    frameIndex = (srcStart + fIdx).coerceAtLeast(0L),
                    width = w,
                    height = h,
                    precision = DecodePrecision.FRAME_ACCURATE,
                    preferProxy = false,
                    proxyHandlingMode = ProxyHandlingMode.DISABLE_ALL_PROXIES,
                    useOptimizedMedia = false,
                    mediaPool = proj.mediaPool
                )
            },
            onProgress = { _, _ -> },
            context = appContext,
            customLuts = customLuts
        )
        val built = res.getOrNull()
        if (built != null && built.exists() && built.length() > 0L) {
            generated.add(built)
            RealMediaDecoder.clearFrameCaches()
            mutateProject(
                UndoStackDomain.TIMELINE_EDITORIAL,
                "Generated Optimized Media (${optW}x${optH} $codec) for '${item.name}'"
            ) { p ->
                p.copy(
                    mediaPool = p.mediaPool.map { m ->
                        if (m.id == item.id) {
                            m.copy(
                                optimizedMediaStatus = "Available",
                                optimizedMediaFilePath = built.absolutePath
                            )
                        } else m
                    }
                )
            }
        } else {
            _uiState.update { s ->
                s.copy(
                    projects = s.projects.map { p ->
                        if (p.id != proj.id) p else p.copy(
                            mediaPool = p.mediaPool.map { m ->
                                if (m.id == item.id) m.copy(optimizedMediaStatus = "None") else m
                            }
                        )
                    }
                )
            }
        }
    }
    _uiState.update { it.copy(renderCacheRevision = it.renderCacheRevision + 1L) }
    generated
}

internal fun ResolveViewModelImpl.generateOptimizedMediaAsyncImpl(mediaIds: Set<String>) {
    appScope.launch(Dispatchers.Default) {
        generateOptimizedMediaSuspend(mediaIds)
    }
}

/**
 * Deletes generated Optimized Media files from disk and clears `optimizedMediaPath` references.
 * 生成済みの最適化メディアファイルを削除し、[MediaPoolItem] 上の参照をクリアします。
 */
internal fun ResolveViewModelImpl.deleteOptimizedMediaImpl(onlySelected: Boolean) {
    val cur = _uiState.value
    val proj = cur.activeProject
    val selectedIds = cur.selectedMediaPoolItemIds
    val targetItems = if (onlySelected) {
        proj.mediaPool.filter { it.id in selectedIds }
    } else {
        proj.mediaPool
    }
    val targetIds = targetItems.map { it.id }.toSet()

    for (item in targetItems) {
        val optPath = item.optimizedMediaFilePath?.trim()?.removePrefix("file://")
        if (!optPath.isNullOrBlank() && !optPath.startsWith("content://", ignoreCase = true)) {
            runCatching { File(optPath).takeIf { it.exists() && it.isFile }?.delete() }
        }
    }
    if (!onlySelected) {
        val optDir = File(storageRootDir, "OptimizedMedia")
        if (optDir.exists() && optDir.isDirectory) {
            optDir.listFiles()?.forEach { f -> runCatching { if (f.isFile) f.delete() } }
        }
    }

    RealMediaDecoder.clearFrameCaches()
    mutateProject(
        UndoStackDomain.TIMELINE_EDITORIAL,
        if (onlySelected) "Deleted Selected Optimized Media" else "Deleted All Optimized Media"
    ) { p ->
        p.copy(
            mediaPool = p.mediaPool.map { m ->
                if (m.id in targetIds) {
                    m.copy(optimizedMediaFilePath = null, optimizedMediaStatus = "None")
                } else m
            }
        )
    }
    _uiState.update { it.copy(renderCacheRevision = it.renderCacheRevision + 1L) }
}

/**
 * Purges disk `.rcache` files and in-memory cached frame sets according to [mode] (`All`, `Unused`, `Selected`).
 * 指定モード (`All` / `Unused` / `Selected`) に従ってディスク上の `.rcache` とメモリ上のキャッシュ記録を削除します。
 */
internal fun ResolveViewModelImpl.deleteRenderCacheImpl(mode: String) {
    val cur = _uiState.value
    val proj = cur.activeProject
    val normalizedMode = when {
        mode.equals("Selected", ignoreCase = true) -> "Selected"
        mode.equals("Unused", ignoreCase = true) -> "Unused"
        else -> "All"
    }

    val cacheDirs = buildList {
        add(File(storageRootDir, "RenderCache"))
        val customDir = resolveRenderCacheDir(proj)
        if (customDir.absolutePath != first().absolutePath) {
            add(customDir)
        }
    }

    val nextCacheMap: Map<String, Set<Long>> = when (normalizedMode) {
        "Selected" -> {
            val selectedClipIds = cur.selectedTimelineClipIds.ifEmpty {
                setOfNotNull(resolveActiveColorClip(cur)?.id)
            }
            for (dir in cacheDirs) {
                if (!dir.exists()) continue
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && selectedClipIds.any { id -> f.name == "$id.rcache" || f.name.startsWith("${id}_") }) {
                        runCatching { f.delete() }
                    }
                }
            }
            cur.renderedCacheFramesByClipId - selectedClipIds
        }
        "Unused" -> {
            val activeUsedClipIds = HashSet<String>()
            for (tl in proj.timelines) {
                for (c in tl.clips) {
                    if (doesClipNeedRenderCache(proj, tl, c)) {
                        activeUsedClipIds.add(c.id)
                    }
                }
            }
            for (dir in cacheDirs) {
                if (!dir.exists()) continue
                dir.listFiles()?.forEach { f ->
                    val keep = activeUsedClipIds.any { id -> f.name == "$id.rcache" || f.name.startsWith("${id}_") }
                    if (f.isFile && !keep) {
                        runCatching { f.delete() }
                    }
                }
            }
            cur.renderedCacheFramesByClipId.filterKeys { it in activeUsedClipIds }
        }
        else -> {
            for (dir in cacheDirs) {
                if (!dir.exists()) continue
                dir.walkBottomUp().forEach { f ->
                    if (f != dir) runCatching { f.delete() }
                }
            }
            emptyMap()
        }
    }

    RealMediaDecoder.clearFrameCaches()
    _uiState.update { s ->
        s.copy(
            renderedCacheFramesByClipId = nextCacheMap,
            renderCacheRevision = s.renderCacheRevision + 1L,
            statusBannerMessage = "Deleted Render Cache ($normalizedMode)"
        )
    }
}
