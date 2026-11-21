/**
 * BookCut Studio — Hierarchical Media Storage Browser & Checksum Clone Tool (`ui.media`).
 *
 * Implements the upper-left Media Storage volume/directory tree (including app-private `BookCutExports`
 * discovery and automatic numbered image-sequence grouping vs individual frame view) and the camera-card
 * Checksum Clone Tool supporting `XXHash64`, `MD5`, `SHA-256`, `CRC32`, `SHA-1`, and `SHA-512` verified
 * backups with `.mhl` Media Hash List manifest status.
 *
 * 日本語:
 * BookCut Studio の階層型メディアストレージブラウザ＆チェックサム・クローンツール（`ui.media`）。
 * 端末ストレージおよび `BookCutExports` 出力フォルダのツリー表示・連番静止画シーケンス自動グループ化機能と、
 * `XXHash64`／`MD5`／`SHA-256`／`CRC32`／`SHA-1`／`SHA-512` ハッシュ照合および `.mhl` マニフェスト生成に対応した
 * カメラカード・クローンバックアップ UI を提供します。
 */
package io.github.bookcut.studio.ui.media

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.core.state.ResolveWorkspaceState
import io.github.bookcut.studio.core.theme.ResolveColors
import io.github.bookcut.studio.core.ui.*
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.media.DeviceMediaEntry
import io.github.bookcut.studio.engine.media.RealMediaDecoder
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ============================================================================
// UPPER-LEFT: HIERARCHICAL MEDIA STORAGE TREE + FRAME SEQUENCE GROUPER
// ============================================================================

/**
 * Node model representing a mounted storage volume or directory entry in the Media Storage tree.
 * 日本語: メディアストレージ階層ツリー内のボリュームまたはディレクトリを表すノードモデル。
 */
internal data class StorageVolumeNode(
    val pathKey: String,
    val label: String,
    val depth: Int,
    val childrenPaths: List<String>
)

internal val FRAME_SEQUENCE_REGEX = Regex("""^(.*?)(\d{2,6})\.([A-Za-z0-9]+)$""")
internal val SEQUENCE_ELIGIBLE_EXTS = setOf("png", "jpg", "jpeg", "tif", "tiff", "dng", "exr", "bmp", "webp")

/**
 * Collapses numbered still-image sequences (e.g., `render_0001.exr..0120.exr`) into single frame-sequence entries.
 * 日本語: 連番静止画ファイル群（EXR／DPX／PNG／DNG 等）を単一のフレームシーケンス項目へ集約します。
 */
internal fun groupStorageFrameSequences(
    entries: List<DeviceMediaEntry>,
    showIndividualFrames: Boolean
): List<DeviceMediaEntry> {
    if (showIndividualFrames || entries.size < 2) return entries

    data class SeqGroupKey(val bucket: String, val prefix: String, val padLen: Int, val ext: String)
    data class ParsedSeqItem(val entry: DeviceMediaEntry, val frameNum: Int, val rawDigits: String)

    val grouped = LinkedHashMap<SeqGroupKey, MutableList<ParsedSeqItem>>()
    val passthrough = ArrayList<DeviceMediaEntry>()

    for (entry in entries) {
        val m = FRAME_SEQUENCE_REGEX.matchEntire(entry.displayName)
        val extLower = m?.groupValues?.getOrNull(3)?.lowercase(Locale.US).orEmpty()
        if (m != null && extLower in SEQUENCE_ELIGIBLE_EXTS) {
            val prefix = m.groupValues[1]
            val digits = m.groupValues[2]
            val num = digits.toIntOrNull()
            if (num != null) {
                val key = SeqGroupKey(entry.folderBucket, prefix, digits.length, extLower)
                grouped.getOrPut(key) { ArrayList() }.add(ParsedSeqItem(entry, num, digits))
                continue
            }
        }
        passthrough.add(entry)
    }

    val result = ArrayList<DeviceMediaEntry>(passthrough.size + grouped.size)
    for ((key, items) in grouped) {
        if (items.size < 2) {
            result.add(items.first().entry)
        } else {
            val sorted = items.sortedBy { it.frameNum }
            val first = sorted.first()
            val last = sorted.last()
            val totalBytes = sorted.sumOf { it.entry.sizeBytes.coerceAtLeast(0L) }
            val frameCount = sorted.size
            val origExt = first.entry.displayName.substringAfterLast('.', key.ext)
            val seqName = "${key.prefix}[${first.rawDigits}-${last.rawDigits}].$origExt"
            result.add(
                DeviceMediaEntry(
                    id = "seq_${first.entry.id}_${last.frameNum}",
                    displayName = seqName,
                    uriOrPath = first.entry.uriOrPath,
                    bucketName = key.bucket,
                    type = MediaItemType.VIDEO_ONLY,
                    sizeBytes = totalBytes,
                    width = first.entry.width.coerceAtLeast(1920),
                    height = first.entry.height.coerceAtLeast(1080),
                    durationMs = ((frameCount * 1000L) / 24L).coerceAtLeast(42L),
                    mimeType = "video/x-image-sequence",
                    dateModifiedSec = first.entry.dateModifiedSec
                )
            )
        }
    }
    result.addAll(passthrough)
    return result
}

/**
 * Extracts a clean volume/folder hierarchy path from a device media entry for the Media Storage tree.
 * 日本語: デバイスメディア項目からメディアストレージツリー表示用の階層フォルダパスを抽出します。
 */
internal fun deriveHierarchicalBucketPath(entry: DeviceMediaEntry): String {
    val rawBucket = entry.folderBucket.trim().ifBlank { "Internal Storage" }
    if (rawBucket.contains('/')) return rawBucket.trim('/')
    val path = entry.uriOrPath.trim()
    if (path.startsWith("/") && path.count { it == '/' } >= 3) {
        val parent = File(path).parentFile
        val grand = parent?.parentFile
        if (parent != null && grand != null && grand.name.isNotBlank() && grand.name != "0" && grand.name != "emulated") {
            return "${grand.name}/${parent.name}"
        }
    }
    return rawBucket
}

/**
 * Hierarchical device storage & `BookCutExports` folder browser with sequence grouping and one-click Media Pool import.
 * 日本語: 端末ストレージおよび `BookCutExports` を階層表示し、連番シーケンス集約とメディアプールへの取り込みを行うパネル。
 */
@Composable
internal fun MediaStoragePanel(
    state: ResolveWorkspaceState,
    project: ResolveProject,
    selectedBinId: String,
    controller: ResolveController,
    revealStorageSignal: Pair<Long, MediaPoolItem>? = null,
    onPreviewStorageEntry: (MediaPoolItem) -> Unit,
    onImportedItem: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var refreshNonce by remember { mutableIntStateOf(0) }
    var isScanning by remember { mutableStateOf(false) }
    var deviceEntries by remember { mutableStateOf<List<DeviceMediaEntry>>(emptyList()) }
    var selectedPathKey by remember { mutableStateOf("All Media") }
    var expandedVolumePaths by remember { mutableStateOf(setOf("Movies", "Camera", "Music", "Studio Exports")) }
    var showIndividualFrames by remember { mutableStateOf(false) } // false = Frame Sequence mode (default)
    var favoriteFolderPaths by remember { mutableStateOf(emptySet<String>()) }
    var highlightedEntryId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refreshNonce, state.customStorageFolders) {
        isScanning = true
        val scanned = withContext(Dispatchers.IO) {
            val base = RealMediaDecoder.queryAccessibleDeviceMedia(context).toMutableList()

            // Include rendered exports & subdirectories inside app-private BookCutExports
            runCatching {
                val exportsDir = File(context.filesDir, "BookCutExports")
                if (exportsDir.exists()) {
                    exportsDir.walkTopDown().maxDepth(3).forEach { f ->
                        if (f.isFile && f.length() > 0L) {
                            val ext = f.extension.lowercase(Locale.US)
                            val lowerFileName = f.name.lowercase(Locale.US)
                            val iType = when {
                                ext == "ograf" || lowerFileName.endsWith(".ograf.json") -> MediaItemType.OGRAF
                                ext == "lottie" -> MediaItemType.LOTTIE
                                ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "tif", "tiff", "bmp") -> MediaItemType.STILL_IMAGE
                                ext in setOf("dng", "braw", "r3d", "cr2", "cr3", "nef", "arw", "raf") -> MediaItemType.RAW_PHOTO
                                ext in setOf("wav", "mp3", "aac", "flac", "m4a", "ogg", "opus", "aiff", "aif") -> MediaItemType.AUDIO
                                ext in setOf("mp4", "mov", "mkv", "webm", "3gp", "m2ts", "mts", "m4v", "avi", "mxf") -> MediaItemType.VIDEO
                                else -> null
                            }
                            if (iType != null && base.none { it.uriOrPath == f.absolutePath }) {
                                val relParent = f.parentFile?.relativeToOrNull(exportsDir)?.path?.replace('\\', '/').orEmpty()
                                val bucketPath = if (relParent.isNotBlank()) "Studio Exports/$relParent" else "Studio Exports"
                                base.add(
                                    DeviceMediaEntry(
                                        id = "exp_${f.absolutePath.hashCode()}",
                                        displayName = f.name,
                                        uriOrPath = f.absolutePath,
                                        bucketName = bucketPath,
                                        type = iType,
                                        sizeBytes = f.length(),
                                        width = if (iType == MediaItemType.AUDIO) 0 else 1920,
                                        height = if (iType == MediaItemType.AUDIO) 0 else 1080,
                                        durationMs = 5000L,
                                        mimeType = "",
                                        dateModifiedSec = f.lastModified() / 1000L
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Recursively scan user-mounted SAF folders (up to 2 subfolder levels) via DocumentFile
            fun scanDocDir(docDir: DocumentFile, pathPrefix: String, depth: Int) {
                if (depth > 2) return
                docDir.listFiles().take(200).forEach { doc ->
                    if (doc.isDirectory) {
                        val subName = doc.name?.takeIf { it.isNotBlank() } ?: return@forEach
                        scanDocDir(doc, "$pathPrefix/$subName", depth + 1)
                    } else if (doc.isFile) {
                        val dName = doc.name ?: return@forEach
                        val lowerName = dName.lowercase(Locale.US)
                        val ext = dName.substringAfterLast('.', "").lowercase(Locale.US)
                        val iType = when {
                            ext == "ograf" || lowerName.endsWith(".ograf.json") -> MediaItemType.OGRAF
                            ext == "lottie" -> MediaItemType.LOTTIE
                            ext in setOf("dng", "braw", "r3d", "cr2", "cr3", "nef", "arw", "raf", "rw2", "orf", "pef") -> MediaItemType.RAW_PHOTO
                            ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "tif", "tiff", "bmp") -> MediaItemType.STILL_IMAGE
                            ext in setOf("wav", "mp3", "aac", "flac", "m4a", "ogg", "opus", "aiff", "aif") -> MediaItemType.AUDIO
                            ext in setOf("mp4", "mov", "mkv", "webm", "3gp", "m2ts", "mts", "ts", "m4v", "avi", "mxf") -> MediaItemType.VIDEO
                            else -> null
                        }
                        if (iType != null) {
                            base.add(
                                DeviceMediaEntry(
                                    id = doc.uri.toString(),
                                    displayName = dName,
                                    uriOrPath = doc.uri.toString(),
                                    bucketName = pathPrefix,
                                    type = iType,
                                    sizeBytes = doc.length(),
                                    width = if (iType == MediaItemType.AUDIO) 0 else 1920,
                                    height = if (iType == MediaItemType.AUDIO) 0 else 1080,
                                    durationMs = 5000L,
                                    mimeType = doc.type.orEmpty(),
                                    dateModifiedSec = doc.lastModified() / 1000L
                                )
                            )
                        }
                    }
                }
            }

            state.customStorageFolders.forEach { treeUriStr ->
                runCatching {
                    val treeUri = Uri.parse(treeUriStr)
                    val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return@runCatching
                    val folderLabel = rootDoc.name?.takeIf { it.isNotBlank() } ?: "Mounted Volume"
                    scanDocDir(rootDoc, folderLabel, 0)
                }
            }

            base.distinctBy { it.uriOrPath.ifBlank { it.id } }
        }
        deviceEntries = scanned
        isScanning = false
    }

    val entryWithHierarchy = remember(deviceEntries) {
        deviceEntries.map { it to deriveHierarchicalBucketPath(it) }
    }

    val treeNodes = remember(entryWithHierarchy, expandedVolumePaths) {
        val allPaths = LinkedHashSet<String>()
        for ((_, fullPath) in entryWithHierarchy) {
            val parts = fullPath.split('/').filter { it.isNotBlank() }
            var accum = ""
            for (p in parts) {
                accum = if (accum.isEmpty()) p else "$accum/$p"
                allPaths.add(accum)
            }
        }
        val sortedPaths = allPaths.sorted()
        val childrenMap = sortedPaths.associateWith { parent ->
            sortedPaths.filter { cand ->
                cand.startsWith("$parent/") && !cand.removePrefix("$parent/").contains('/')
            }
        }
        val visibleNodes = ArrayList<StorageVolumeNode>()
        visibleNodes.add(StorageVolumeNode("All Media", "All Volumes", 0, emptyList()))

        fun appendVisible(pathKey: String, depth: Int) {
            val label = pathKey.substringAfterLast('/')
            val kids = childrenMap[pathKey].orEmpty()
            visibleNodes.add(StorageVolumeNode(pathKey, label, depth, kids))
            if (pathKey in expandedVolumePaths) {
                kids.forEach { child -> appendVisible(child, depth + 1) }
            }
        }
        sortedPaths.filter { !it.contains('/') }.forEach { rootVol ->
            appendVisible(rootVol, 0)
        }
        visibleNodes
    }

    val filteredEntries = remember(entryWithHierarchy, selectedPathKey, showIndividualFrames) {
        val pathFiltered = if (selectedPathKey == "All Media") {
            entryWithHierarchy.map { it.first }
        } else {
            entryWithHierarchy
                .filter { (_, path) -> path == selectedPathKey || path.startsWith("$selectedPathKey/") }
                .map { it.first }
        }
        groupStorageFrameSequences(pathFiltered, showIndividualFrames)
    }

    fun importEntryToPool(
        entry: DeviceMediaEntry,
        targetBinOverride: String? = null,
        onImportedId: ((String) -> Unit)? = null
    ) {
        coroutineScope.launch {
            val defaultFps = project.settings.timelineFrameRate.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
            val isSeq = entry.mimeType == "video/x-image-sequence"
            val probe = withContext(Dispatchers.IO) {
                RealMediaDecoder.probeMedia(
                    context = context,
                    uriOrPath = entry.uriOrPath,
                    fallbackName = entry.displayName,
                    defaultFps = defaultFps
                )
            }
            val safeFps = probe.fps.takeIf { it.isFinite() && it > 0.0 } ?: defaultFps
            val nativeProbedFps = probe.fps.takeIf { it.isFinite() && it > 0.0 } ?: safeFps
            val seqFrames = if (isSeq) {
                (((entry.durationMs / 1000.0) * safeFps).roundToLong()).coerceAtLeast(24L)
            } else {
                probe.durationFrames.coerceAtLeast(1L)
            }
            val newId = "media_${UUID.randomUUID().toString().take(8)}"
            val isPowerImport = targetBinOverride == null && (
                SourceTapeHelper.isVirtualPowerBinId(selectedBinId) ||
                    state.activeProject.bins.any { it.id == selectedBinId && it.isPowerBin }
                )
            val targetBin = when {
                targetBinOverride != null -> targetBinOverride
                isPowerImport -> if (state.activeProject.bins.any { it.id == selectedBinId && it.isPowerBin }) selectedBinId else "power_master"
                else -> SourceTapeHelper.writableTargetBinId(selectedBinId, state.activeProject.bins)
            }
            val resolvedType = if (isSeq) MediaItemType.VIDEO_ONLY else probe.type
            val effectiveAudioChannels = if (isSeq) 0 else probe.audioChannels.coerceAtLeast(0)
            val effectiveAudioSampleRate = if (effectiveAudioChannels > 0) probe.audioSampleRate.coerceAtLeast(8_000) else 0
            val item = MediaPoolItem(
                id = newId,
                binId = targetBin,
                name = entry.displayName,
                filePathOrUri = entry.uriOrPath,
                type = resolvedType,
                width = if (resolvedType == MediaItemType.AUDIO) 0 else probe.width.coerceAtLeast(1),
                height = if (resolvedType == MediaItemType.AUDIO) 0 else probe.height.coerceAtLeast(1),
                fps = safeFps,
                nativeFps = nativeProbedFps,
                durationFrames = seqFrames,
                startTc = probe.startTc.ifBlank { "01:00:00:00" },
                audioChannels = effectiveAudioChannels,
                audioSampleRate = effectiveAudioSampleRate,
                videoCodec = if (isSeq) "Image Sequence" else probe.videoCodec,
                audioCodec = probe.audioCodec,
                bitDepth = probe.bitDepth.coerceIn(8, 32),
                exif = probe.exif,
                proceduralPatternId = ""
            )
            if (isPowerImport) {
                controller.updateUi { st ->
                    st.copy(
                        showPowerBins = true,
                        powerBinItems = st.powerBinItems + item,
                        selectedMediaPoolItemIds = setOf(newId),
                        sourceViewerMediaId = newId,
                        sourceViewerFrame = 0L,
                        statusBannerMessage = "Imported '${entry.displayName}' into Power Bins"
                    )
                }
            } else {
                controller.mutateProject(
                    domain = UndoStackDomain.TIMELINE_EDITORIAL,
                    bannerMessage = "Imported '${entry.displayName}' into Media Pool"
                ) { proj ->
                    val updatedAlbums = if (item.type == MediaItemType.STILL_IMAGE || item.type == MediaItemType.RAW_PHOTO) {
                        val activeAlb = proj.activePhotoAlbum
                        if (activeAlb != null) {
                            proj.photoAlbums.map { alb ->
                                if (alb.id == activeAlb.id && item.id !in alb.photoMediaIds) {
                                    alb.copy(photoMediaIds = alb.photoMediaIds + item.id, selectedPhotoMediaId = item.id)
                                } else alb
                            }
                        } else {
                            listOf(
                                PhotoAlbum(
                                    id = "album_${UUID.randomUUID().toString().take(6)}",
                                    name = "Photo Album 1",
                                    photoMediaIds = listOf(item.id),
                                    selectedPhotoMediaId = item.id
                                )
                            )
                        }
                    } else proj.photoAlbums

                    proj.copy(
                        mediaPool = proj.mediaPool + item,
                        photoAlbums = updatedAlbums,
                        activePhotoAlbumId = proj.activePhotoAlbumId ?: updatedAlbums.firstOrNull()?.id
                    )
                }
                controller.updateUi {
                    it.copy(
                        selectedMediaPoolItemIds = setOf(newId),
                        sourceViewerMediaId = newId,
                        sourceViewerFrame = 0L
                    )
                }
            }
            if (item.audioChannels > 0 || item.type == MediaItemType.AUDIO || item.type == MediaItemType.VIDEO) {
                RealAudioDecoder.preloadMediaPoolAudioAsync(context, listOf(item))
            }
            onImportedItem()
            onImportedId?.invoke(newId)
        }
    }

    fun addFolderToMediaPoolAsBin(folderPathKey: String, folderLabel: String) {
        val rawFolderEntries = entryWithHierarchy
            .filter { (_, path) -> path == folderPathKey || path.startsWith("$folderPathKey/") }
            .map { it.first }
        val grouped = groupStorageFrameSequences(rawFolderEntries, showIndividualFrames)
        val newBinId = "bin_${UUID.randomUUID().toString().take(6)}"
        val binTitle = folderLabel.ifBlank { folderPathKey.substringAfterLast('/') }.ifBlank { "Storage Bin" }
        controller.mutateProject(
            domain = UndoStackDomain.TIMELINE_EDITORIAL,
            bannerMessage = "Added folder '$binTitle' to Media Pool as Bin (${grouped.size} clip(s))"
        ) { proj ->
            proj.copy(
                bins = proj.bins + MediaBin(id = newBinId, name = binTitle, parentBinId = "master")
            )
        }
        controller.updateUi { it.copy(selectedBinId = newBinId) }
        grouped.forEach { entry ->
            val alreadyInBin = state.activeProject.mediaPool.any {
                it.binId == newBinId && ((entry.uriOrPath.isNotBlank() && it.filePathOrUri == entry.uriOrPath) || it.name == entry.displayName)
            }
            if (!alreadyInBin) {
                importEntryToPool(entry, targetBinOverride = newBinId)
            }
        }
    }

    LaunchedEffect(revealStorageSignal?.first, entryWithHierarchy) {
        val targetItem = revealStorageSignal?.second ?: return@LaunchedEffect
        val matched = entryWithHierarchy.firstOrNull { (entry, _) ->
            (targetItem.filePathOrUri.isNotBlank() && entry.uriOrPath == targetItem.filePathOrUri) ||
                entry.displayName.equals(targetItem.name, ignoreCase = true)
        }
        if (matched != null) {
            val (entry, bucketPath) = matched
            val ancestors = LinkedHashSet<String>()
            var accum = ""
            bucketPath.split('/').filter { it.isNotBlank() }.forEach { seg ->
                accum = if (accum.isEmpty()) seg else "$accum/$seg"
                ancestors.add(accum)
            }
            expandedVolumePaths = expandedVolumePaths + ancestors
            selectedPathKey = bucketPath
            highlightedEntryId = entry.id
        } else {
            selectedPathKey = "All Media"
            highlightedEntryId = null
        }
    }

    Column(modifier = modifier.background(ResolveColors.PanelBodyBg)) {
        ResolvePanelHeader(
            title = "Media Storage",
            subtitle = if (isScanning) "Scanning..." else "${selectedPathKey.substringAfterLast('/')} (${filteredEntries.size})"
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Frame Sequence vs Individual Frames Toggle
                ResolvePlainTooltip(
                    tooltip = if (showIndividualFrames) "Showing Individual Frames (Click for Frame Sequences)" else "Grouping Frame Sequences (Click for Individual Frames)"
                ) {
                    Box(
                        modifier = Modifier
                            .height(21.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (!showIndividualFrames) ResolveColors.CoralRedDim else ResolveColors.InputFieldBg)
                            .border(
                                0.5.dp,
                                if (!showIndividualFrames) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                RoundedCornerShape(4.dp)
                            )
                            .clickable { showIndividualFrames = !showIndividualFrames }
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (showIndividualFrames) "Indiv. Frames" else "Seq [01-N]",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (!showIndividualFrames) ResolveColors.CoralRed else ResolveColors.TextSecondary
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh Device Storage",
                    tint = ResolveColors.TextSecondary,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable { refreshNonce++ }
                )
                ResolvePillButton(
                    text = "+ Folder",
                    height = 21.dp,
                    onClick = { controller.requestAddMediaStorageFolder() }
                )
                ResolvePillButton(
                    text = "Import...",
                    isPrimaryAccent = true,
                    height = 21.dp,
                    onClick = { controller.requestImportMediaFromSystem() }
                )
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // Left Hierarchical Volume & Sub-Directory Tree (+ Favorites)
            LazyColumn(
                modifier = Modifier
                    .width(166.dp)
                    .fillMaxHeight()
                    .background(Color(0xFF1F2024))
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (favoriteFolderPaths.isNotEmpty()) {
                    item(key = "fav_header") {
                        Text(
                            text = "FAVORITES",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ResolveColors.TextMuted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                    itemsIndexed(
                        favoriteFolderPaths.sorted(),
                        key = { idx, favPath -> "fav_${idx}_$favPath" }
                    ) { _, favPath ->
                        val favLabel = favPath.substringAfterLast('/')
                        val favSelected = selectedPathKey == favPath
                        var favMenuOpen by remember { mutableStateOf(false) }
                        var favMenuOffset by remember { mutableStateOf(Offset.Zero) }
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (favSelected) ResolveColors.ElevatedCardBg else Color.Transparent)
                                    .desktopContextMenu { offset ->
                                        selectedPathKey = favPath
                                        favMenuOffset = offset
                                        favMenuOpen = true
                                    }
                                    .clickable { selectedPathKey = favPath }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = Color(0xFFF8CD1C),
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = favLabel,
                                    fontSize = 10.sp,
                                    color = if (favSelected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            ResolveCursorContextMenu(
                                expanded = favMenuOpen,
                                cursorOffsetPx = favMenuOffset,
                                onDismissRequest = { favMenuOpen = false },
                                items = listOf(
                                    ResolveContextMenuEntry(
                                        label = "Add Folder to Media Pool as Bin",
                                        onClick = { addFolderToMediaPoolAsBin(favPath, favLabel) }
                                    ),
                                    ResolveContextMenuEntry(
                                        label = "Remove Folder from Favorites",
                                        onClick = {
                                            favoriteFolderPaths = favoriteFolderPaths - favPath
                                            controller.updateUi { it.copy(statusBannerMessage = "Removed '$favLabel' from Storage Favorites") }
                                        }
                                    )
                                )
                            )
                        }
                    }
                    item(key = "fav_div") {
                        HorizontalDivider(
                            color = ResolveColors.SubtleBorder,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(vertical = 3.dp)
                        )
                    }
                }

                itemsIndexed(treeNodes, key = { idx, node -> "${idx}_${node.pathKey}" }) { _, node ->
                    val selected = selectedPathKey == node.pathKey
                    val hasChildren = node.childrenPaths.isNotEmpty()
                    val isExpanded = node.pathKey in expandedVolumePaths
                    val isFav = node.pathKey in favoriteFolderPaths
                    var folderMenuOpen by remember { mutableStateOf(false) }
                    var folderMenuOffset by remember { mutableStateOf(Offset.Zero) }
                    Box {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(3.dp))
                                .background(if (selected) ResolveColors.ElevatedCardBg else Color.Transparent)
                                .desktopContextMenu { offset ->
                                    selectedPathKey = node.pathKey
                                    folderMenuOffset = offset
                                    folderMenuOpen = true
                                }
                                .clickable { selectedPathKey = node.pathKey }
                                .padding(
                                    start = (4 + node.depth * 12).dp,
                                    end = 4.dp,
                                    top = 4.dp,
                                    bottom = 4.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (hasChildren) {
                                Icon(
                                    imageVector = if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                                    contentDescription = "Toggle Subfolders",
                                    tint = ResolveColors.TextMuted,
                                    modifier = Modifier
                                        .size(13.dp)
                                        .clickable {
                                            expandedVolumePaths = if (isExpanded) {
                                                expandedVolumePaths - node.pathKey
                                            } else {
                                                expandedVolumePaths + node.pathKey
                                            }
                                        }
                                )
                            } else if (node.pathKey != "All Media") {
                                Spacer(Modifier.width(13.dp))
                            }

                            Icon(
                                imageVector = when {
                                    node.pathKey == "All Media" -> Icons.Default.Storage
                                    node.depth == 0 -> Icons.Default.SdStorage
                                    isExpanded -> Icons.Default.FolderOpen
                                    else -> Icons.Default.Folder
                                },
                                contentDescription = null,
                                tint = if (selected) Color(0xFF6AB0E8) else ResolveColors.TextMuted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = node.label,
                                fontSize = 10.sp,
                                color = if (selected) ResolveColors.TextPrimary else ResolveColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isFav) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = Color(0xFFF8CD1C),
                                    modifier = Modifier.size(10.dp)
                                )
                            }
                        }

                        ResolveCursorContextMenu(
                            expanded = folderMenuOpen,
                            cursorOffsetPx = folderMenuOffset,
                            onDismissRequest = { folderMenuOpen = false },
                            items = listOf(
                                ResolveContextMenuEntry(
                                    label = "Add Folder to Media Pool as Bin",
                                    enabled = node.pathKey != "All Media",
                                    isDividerAfter = true,
                                    onClick = { addFolderToMediaPoolAsBin(node.pathKey, node.label) }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Add Folder to Favorites",
                                    enabled = node.pathKey != "All Media" && !isFav,
                                    onClick = {
                                        favoriteFolderPaths = favoriteFolderPaths + node.pathKey
                                        controller.updateUi { it.copy(statusBannerMessage = "Added '${node.label}' to Storage Favorites") }
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Remove Folder from Favorites",
                                    enabled = isFav,
                                    onClick = {
                                        favoriteFolderPaths = favoriteFolderPaths - node.pathKey
                                        controller.updateUi { it.copy(statusBannerMessage = "Removed '${node.label}' from Storage Favorites") }
                                    }
                                )
                            )
                        )
                    }
                }
            }

            VerticalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

            // Right Storage File List (`pointerInput(Unit)` + `rememberUpdatedState`)
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (filteredEntries.isEmpty() && !isScanning) {
                    item(key = "empty_storage_hint") {
                        Text(
                            text = "No accessible media files in this location. Use '+ Folder' or 'Import...' to add media.",
                            fontSize = 11.sp,
                            color = ResolveColors.TextMuted,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                itemsIndexed(
                    filteredEntries,
                    key = { idx, entry -> "${idx}_${entry.id}_${entry.displayName}" }
                ) { _, entry ->
                    val existingInPool = project.mediaPool.firstOrNull {
                        (entry.uriOrPath.isNotBlank() && it.filePathOrUri == entry.uriOrPath && entry.mimeType != "video/x-image-sequence") ||
                            it.name == entry.displayName
                    }
                    val isRevealed = highlightedEntryId == entry.id
                    val latestEntry by rememberUpdatedState(entry)
                    val latestExisting by rememberUpdatedState(existingInPool)
                    val latestState by rememberUpdatedState(state)
                    val latestProject by rememberUpdatedState(project)
                    var fileMenuOpen by remember { mutableStateOf(false) }
                    var fileMenuOffset by remember { mutableStateOf(Offset.Zero) }

                    Box {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (isRevealed) ResolveColors.CoralRedDim else ResolveColors.SubToolbarBg)
                                .border(
                                    width = if (isRevealed) 1.dp else 0.5.dp,
                                    color = if (isRevealed) ResolveColors.CoralRed else ResolveColors.SubtleBorder,
                                    shape = RoundedCornerShape(4.dp)
                                )
                                .desktopContextMenu { offset ->
                                    fileMenuOffset = offset
                                    fileMenuOpen = true
                                }
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onTap = {
                                            val curEntry = latestEntry
                                            val curExisting = latestExisting
                                            if (curExisting != null) {
                                                selectMediaPoolItem(curExisting, latestState, controller)
                                            } else {
                                                val defaultFps = latestProject.settings.timelineFrameRate
                                                    .takeIf { it.isFinite() && it > 0.0 } ?: 24.0
                                                val estFrames = if (curEntry.durationMs > 0L) {
                                                    (((curEntry.durationMs / 1000.0) * defaultFps)
                                                        .takeIf { it.isFinite() }?.roundToLong() ?: 48L).coerceAtLeast(1L)
                                                } else 120L
                                                val isSeqEntry = curEntry.mimeType == "video/x-image-sequence"
                                                val initAudioCh = if (!isSeqEntry && (curEntry.itemType == MediaItemType.AUDIO || curEntry.itemType == MediaItemType.VIDEO)) 2 else 0
                                                onPreviewStorageEntry(
                                                    MediaPoolItem(
                                                        id = "preview_${curEntry.id}",
                                                        name = curEntry.displayName,
                                                        filePathOrUri = curEntry.uriOrPath,
                                                        type = curEntry.itemType,
                                                        width = curEntry.width.coerceAtLeast(if (curEntry.itemType == MediaItemType.AUDIO) 0 else 1280),
                                                        height = curEntry.height.coerceAtLeast(if (curEntry.itemType == MediaItemType.AUDIO) 0 else 720),
                                                        fps = defaultFps,
                                                        nativeFps = defaultFps,
                                                        durationFrames = estFrames,
                                                        videoCodec = if (isSeqEntry) "Image Sequence" else "H.264",
                                                        audioChannels = initAudioCh,
                                                        audioSampleRate = if (initAudioCh > 0) 48_000 else 0
                                                    )
                                                )
                                            }
                                        },
                                        onDoubleTap = {
                                            val curExisting = latestExisting
                                            if (curExisting == null) {
                                                importEntryToPool(latestEntry)
                                            } else {
                                                selectMediaPoolItem(curExisting, latestState, controller)
                                            }
                                        }
                                    )
                                }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = when {
                                    entry.mimeType == "video/x-image-sequence" -> Icons.Default.BurstMode
                                    entry.itemType == MediaItemType.AUDIO -> Icons.Default.GraphicEq
                                    entry.itemType == MediaItemType.RAW_PHOTO || entry.itemType == MediaItemType.STILL_IMAGE -> Icons.Default.Image
                                    else -> Icons.Default.Movie
                                },
                                contentDescription = null,
                                tint = if (entry.mimeType == "video/x-image-sequence") ResolveColors.CoralRed else ResolveColors.TextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.displayName,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = ResolveColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sizeMb = if (entry.sizeBytes > 0L) {
                                    "%.1f MB".format(Locale.US, entry.sizeBytes / (1024.0 * 1024.0))
                                } else entry.folderBucket
                                val seqTag = if (entry.mimeType == "video/x-image-sequence") "Sequence • " else ""
                                val dimText = if (entry.width > 0 && entry.height > 0) "$seqTag${entry.width}x${entry.height} • $sizeMb" else "$seqTag$sizeMb"
                                Text(
                                    text = dimText,
                                    fontSize = 9.sp,
                                    color = ResolveColors.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            ResolvePillButton(
                                text = if (existingInPool != null) "In Pool" else "+ Pool",
                                enabled = existingInPool == null,
                                height = 20.dp,
                                onClick = { importEntryToPool(entry) }
                            )
                        }

                        val canDetectCuts = entry.itemType == MediaItemType.VIDEO ||
                            entry.itemType == MediaItemType.VIDEO_ONLY ||
                            entry.mimeType == "video/x-image-sequence"
                        ResolveCursorContextMenu(
                            expanded = fileMenuOpen,
                            cursorOffsetPx = fileMenuOffset,
                            onDismissRequest = { fileMenuOpen = false },
                            items = listOf(
                                ResolveContextMenuEntry(
                                    label = "Add into Media Pool",
                                    enabled = existingInPool == null,
                                    onClick = { importEntryToPool(entry) }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Add into Media Pool and Create Timeline",
                                    isDividerAfter = true,
                                    onClick = {
                                        if (existingInPool != null) {
                                            controller.updateUi {
                                                it.copy(
                                                    selectedMediaPoolItemIds = setOf(existingInPool.id),
                                                    sourceViewerMediaId = existingInPool.id,
                                                    newTimelineUseSelectedClips = true,
                                                    showNewTimelineDialog = true
                                                )
                                            }
                                        } else {
                                            importEntryToPool(entry) { importedId ->
                                                controller.updateUi {
                                                    it.copy(
                                                        selectedMediaPoolItemIds = setOf(importedId),
                                                        sourceViewerMediaId = importedId,
                                                        newTimelineUseSelectedClips = true,
                                                        showNewTimelineDialog = true
                                                    )
                                                }
                                            }
                                        }
                                    }
                                ),
                                ResolveContextMenuEntry(
                                    label = "Scene Cut Detection...",
                                    enabled = canDetectCuts,
                                    onClick = {
                                        if (existingInPool != null) {
                                            controller.updateUi {
                                                it.copy(
                                                    showSceneCutDetectorModal = true,
                                                    sceneCutTargetMediaId = existingInPool.id
                                                )
                                            }
                                        } else {
                                            importEntryToPool(entry) { importedId ->
                                                controller.updateUi {
                                                    it.copy(
                                                        showSceneCutDetectorModal = true,
                                                        sceneCutTargetMediaId = importedId
                                                    )
                                                }
                                            }
                                        }
                                    }
                                )
                            )
                        )
                    }
                }
            }
        }
    }
}

// ============================================================================
// UPPER-CENTER OPTIONAL: CLONE TOOL (`executeCloneJobAsync`, `.mhl` verification)
// ============================================================================

/**
 * Checksum-verified camera card backup & clone queue UI (`XXHash64`, `MD5`, `SHA-256`, `CRC32`, `.mhl` verification).
 * 日本語: チェックサム検証（`XXHash64`／`MD5`／`SHA-256` 等）および `.mhl` マニフェスト出力に対応したクローンバックアップパネル。
 */
@Composable
internal fun MediaCloneToolPanel(
    project: ResolveProject,
    activeSourceMedia: MediaPoolItem?,
    controller: ResolveController,
    modifier: Modifier = Modifier
) {
    var selectedChecksum by remember { mutableStateOf(CloneChecksumType.XXHASH64) }
    var checksumDropdownOpen by remember { mutableStateOf(false) }
    var showAddPathEditor by remember { mutableStateOf(false) }

    val defaultSrc = remember(activeSourceMedia?.id, activeSourceMedia?.filePathOrUri) {
        activeSourceMedia?.filePathOrUri.orEmpty()
    }
    val defaultDst = remember(project.settings.projectMediaLocation) {
        "${project.settings.projectMediaLocation.trimEnd('/', '\\')}/Backups"
    }
    var customSourceDraft by remember(defaultSrc) { mutableStateOf(defaultSrc) }
    var customDestDraft by remember(defaultDst) { mutableStateOf(defaultDst) }

    Column(
        modifier = modifier.background(Color(0xFF212226))
    ) {
        ResolvePanelHeader(title = "Clone Tool") {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(ResolveColors.InputFieldBg)
                        .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(3.dp))
                        .clickable { checksumDropdownOpen = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = selectedChecksum.label,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = ResolveColors.TextPrimary
                    )
                    Icon(
                        imageVector = Icons.Default.ExpandMore,
                        contentDescription = "Select Checksum Type",
                        tint = ResolveColors.TextMuted,
                        modifier = Modifier.size(13.dp)
                    )
                }

                DropdownMenu(
                    expanded = checksumDropdownOpen,
                    onDismissRequest = { checksumDropdownOpen = false },
                    modifier = Modifier.background(ResolveColors.PanelHeaderBg)
                ) {
                    listOf(
                        CloneChecksumType.XXHASH64,
                        CloneChecksumType.MD5,
                        CloneChecksumType.SHA256,
                        CloneChecksumType.CRC32,
                        CloneChecksumType.SHA1,
                        CloneChecksumType.SHA512,
                        CloneChecksumType.NONE
                    ).forEach { csType ->
                        DropdownMenuItem(
                            text = { Text(csType.label, fontSize = 11.sp, color = ResolveColors.TextPrimary) },
                            onClick = {
                                checksumDropdownOpen = false
                                selectedChecksum = csType
                            }
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Add Source / Add Destination Drawer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ResolveColors.SubToolbarBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "+ Source / Destination",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ResolveColors.TextSecondary,
                    modifier = Modifier.clickable { showAddPathEditor = !showAddPathEditor }
                )
                Icon(
                    imageVector = if (showAddPathEditor) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = ResolveColors.TextMuted,
                    modifier = Modifier.size(14.dp).clickable { showAddPathEditor = !showAddPathEditor }
                )
            }
            if (showAddPathEditor) {
                ResolveTextField(
                    value = customSourceDraft,
                    onValueChange = { customSourceDraft = it },
                    placeholder = "Source Card / File Path...",
                    monospace = true,
                    modifier = Modifier.fillMaxWidth()
                )
                ResolveTextField(
                    value = customDestDraft,
                    onValueChange = { customDestDraft = it },
                    placeholder = "Destination Backup Folder...",
                    monospace = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Queue Body
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(10.dp)
        ) {
            if (project.cloneJobs.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("No jobs in Queue", fontSize = 14.sp, color = Color(0xFF56575E))
                    Spacer(Modifier.height(4.dp))
                    Text("Add Source & Destination to generate ASC-MHL backup", fontSize = 9.sp, color = ResolveColors.TextMuted)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(project.cloneJobs, key = { idx, job -> "${idx}_${job.id}" }) { _, job ->
                        val safeProgress = ((job.progressPercent.takeIf { it.isFinite() } ?: 0f) / 100f).coerceIn(0f, 1f)
                        val isFailed = job.status.startsWith("Failed", ignoreCase = true)
                        val isVerified = !isFailed && (job.status.contains("Verified", ignoreCase = true) ||
                            job.status.contains("Complete", ignoreCase = true) ||
                            (job.progressPercent >= 99.9f && job.computedHash.isNotBlank()))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(ResolveColors.PanelBodyBg)
                                .border(0.5.dp, ResolveColors.SubtleBorder, RoundedCornerShape(4.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = job.sourcePath.substringAfterLast('/'),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ResolveColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isVerified) {
                                    Box(
                                        modifier = Modifier
                                            .background(Color(0x283AD29F), RoundedCornerShape(3.dp))
                                            .border(0.5.dp, ResolveColors.MeterSafeGreen, RoundedCornerShape(3.dp))
                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = ".mhl",
                                            fontSize = 8.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = ResolveColors.MeterSafeGreen
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(
                                    text = job.checksumType.label,
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = ResolveColors.CoralRed
                                )
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove Clone Job",
                                    tint = ResolveColors.TextMuted,
                                    modifier = Modifier
                                        .size(13.dp)
                                        .clickable {
                                            controller.mutateProject(UndoStackDomain.TIMELINE_EDITORIAL) { proj ->
                                                proj.copy(cloneJobs = proj.cloneJobs.filterNot { it.id == job.id })
                                            }
                                        }
                                )
                            }
                            Text(
                                text = "→ ${job.destinationPath}",
                                fontSize = 9.sp,
                                color = ResolveColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            LinearProgressIndicator(
                                progress = { safeProgress },
                                modifier = Modifier.fillMaxWidth().height(3.dp),
                                color = if (isVerified) ResolveColors.MeterSafeGreen else ResolveColors.CoralRed,
                                trackColor = ResolveColors.InputFieldBg
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${job.status} (${(safeProgress * 100f).roundToInt()}%)",
                                    fontSize = 9.sp,
                                    color = when {
                                        isFailed -> ResolveColors.CoralRed
                                        isVerified -> ResolveColors.MeterSafeGreen
                                        else -> ResolveColors.TextSecondary
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                if (job.computedHash.isNotBlank()) {
                                    Text(
                                        text = job.computedHash.take(16),
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = ResolveColors.TextPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = ResolveColors.DockGutter, thickness = 1.dp)

        // Bottom Bar: [Add Job] | [Clone]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            ResolvePillButton(
                text = "Add Job",
                height = 24.dp,
                onClick = {
                    val srcPath = customSourceDraft.trim().ifBlank { defaultSrc }
                    val dstPath = customDestDraft.trim().ifBlank { defaultDst }
                    val newJob = CloneJob(
                        id = "clone_${UUID.randomUUID().toString().take(8)}",
                        sourcePath = srcPath,
                        destinationPath = dstPath,
                        checksumType = selectedChecksum,
                        status = "Ready"
                    )
                    controller.mutateProject(
                        domain = UndoStackDomain.TIMELINE_EDITORIAL,
                        bannerMessage = "Added '${srcPath.substringAfterLast('/')}' to Clone Queue (${selectedChecksum.label})"
                    ) { proj ->
                        proj.copy(cloneJobs = proj.cloneJobs + newJob)
                    }
                }
            )

            ResolvePillButton(
                text = "Clone",
                isPrimaryAccent = project.cloneJobs.isNotEmpty(),
                enabled = project.cloneJobs.isNotEmpty(),
                height = 24.dp,
                onClick = {
                    val jobIds = project.cloneJobs.map { it.id }
                    controller.updateUi {
                        it.copy(statusBannerMessage = "Cloning & verifying ${jobIds.size} job(s) (${selectedChecksum.label} + .mhl)...")
                    }
                    jobIds.forEach { jid -> controller.executeCloneJobAsync(jid) }
                }
            )
        }
    }
}
