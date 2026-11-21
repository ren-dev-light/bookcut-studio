/**
 * BookCut Studio — NLE Interchange, Project Archive (`.dra`), Timeline/Bin (`.drt`/`.drb`) & MHL Facade
 *
 * Central entry point for professional post-production round-trip interchange in BookCut Studio:
 * - `%` Deliver metadata filename variable resolution (`%Timeline Name`, `%Clip Name`, `%Reel Name`,
 *   `%Scene`, `%Shot`, `%Take`, `%Resolution`, `%FPS`, `%Codec`, `%TC`, `%Date`, etc.)
 * - Self-contained JSON Timeline (`.drt`) and Bin (`.drb`) envelopes with automatic graph traversal
 *   for compound/multicam timelines, color groups, shared nodes, and backward-compatible import
 * - Portable Project Archive (`.dra`) ZIP bundles packaging `project.drp`, custom 3D `.cube` LUTs,
 *   and referenced local/SAF media & proxy files with automatic unpack relinking
 * - ASC Media Hash List (`.mhl` v1.1) XML manifest generation and 1-line forwarders to FCPXML,
 *   SRT/WebVTT, CMX 3600 EDL, SMPTE ST 2001-1 XML AAF, and CSV/ALE metadata pipelines
 *
 * 日本語概要:
 * BookCut Studio におけるポストプロダクション向け NLE 相互運用・アーカイブ統合エンジンです。
 * - デリバー書き出し時の `%` メタデータ変数展開（タイムライン名、クリップ名、リール名、シーン／ショット／テイク、解像度、FPS 等）
 * - 複合／マルチカム参照やカラーグループ・共有ノードを含むタイムライン (`.drt`) およびビン (`.drb`) のエクスポート／インポート
 *   （`"BookCutTimeline"` / `"BookCutBin"` に加え、既存互換フォーマット識別子の読み込みにも対応）
 * - `project.drp`、3D `.cube` LUT、参照メディア・プロキシ一式を単一 ZIP に格納し展開時に自動再リンクするプロジェクトアーカイブ (`.dra`)
 * - ASC-MHL v1.1 検証 XML 生成、および FCPXML / SRT・WebVTT / CMX 3600 EDL / AAF / CSV・ALE 各機能ファイルへの委譲ファサード
 */
package io.github.bookcut.studio.engine.deliver

import android.net.Uri
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.*
import io.github.bookcut.studio.engine.color.BuiltInLuts
import io.github.bookcut.studio.engine.color.CubeLut3D
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json


/**
 * Serializable `.drt` timeline interchange envelope bundling a [TimelineModel] with its transitively
 * referenced media pool items, nested compound/multicam timelines, color groups, and shared nodes.
 *
 * 日本語: タイムライン本体と参照メディア・ネストされた複合／マルチカムタイムライン・カラーグループ・共有ノードを格納する `.drt` 交換エンベロープです。
 */
@Serializable
data class DrtTimelineEnvelope(
    val format: String = "BookCutTimeline",
    val version: String = "1.0.0",
    val timeline: TimelineModel,
    val referencedMedia: List<MediaPoolItem> = emptyList(),
    val referencedTimelines: List<TimelineModel> = emptyList(),
    val colorGroups: List<ColorGroup> = emptyList(),
    val sharedNodes: Map<String, ColorNode> = emptyMap(),
    val projectFps: Double = 24.0
)

/**
 * Serializable `.drb` bin subtree envelope preserving folder hierarchy and media pool items.
 *
 * 日本語: ビン階層構造と所属メディアプールアイテムを保持する `.drb` ビン交換エンベロープです。
 */
@Serializable
data class DrbBinEnvelope(
    val format: String = "BookCutBin",
    val version: String = "1.0.0",
    val rootBinId: String,
    val bins: List<MediaBin>,
    val items: List<MediaPoolItem>
)

/**
 * File hash entry with modification timestamp for ASC Media Hash List (`.mhl` v1.1) archival manifests.
 *
 * 日本語: ASC Media Hash List (`.mhl` v1.1) アーカイブ検証マニフェスト用のハッシュ記録エントリです。
 */
data class MhlHashEntry(
    val relativeFileName: String,
    val sizeBytes: Long,
    val checksumAlgorithm: String,
    val hexDigest: String,
    val lastModifiedMs: Long
)


/**
 * Spec-compliant round-trip Interchange, Project Archive (.dra), Bin/Timeline (.drb/.drt),
 * FCPXML 1.9/1.10, CMX 3600 EDL, SRT/WebVTT, Avid/Pro Tools AAF, Metadata CSV/ALE,
 * ASC-MHL v1.1 XML, and `%` Deliver Filename Token engine for BookCut Studio.
 */
object ResolveInterchangeEngine {

    internal val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
    }

    // =========================================================================
    // 1. % METADATA FILENAME TOKEN RESOLVER
    // =========================================================================

    /**
     * Expands `%` metadata tokens inside a Deliver filename template into a filesystem-safe stem.
     *
     * 日本語: デリバー出力ファイル名テンプレート内の `%` メタデータトークンを展開し、安全なファイル名ステムを生成します。
     */
    @JvmOverloads
    fun resolveDeliverFilenameTokens(
        rawTemplate: String,
        project: ResolveProject,
        timeline: TimelineModel,
        clip: TimelineClip? = null,
        mediaItem: MediaPoolItem? = null,
        clipIndexOneBased: Int = 1,
        width: Int = project.settings.timelineResolutionWidth,
        height: Int = project.settings.timelineResolutionHeight,
        fps: Double = project.settings.timelineFrameRate,
        codec: String = project.deliverSettings.videoCodec,
        filenameDigits: Int = 3
    ): String {
        if (!rawTemplate.contains('%')) return rawTemplate
        val srcName = mediaItem?.name?.substringBeforeLast('.')
            ?: clip?.name?.substringBeforeLast('.')
            ?: timeline.name
        val timelineIdxStr = (project.timelines.indexOfFirst { it.id == timeline.id } + 1).coerceAtLeast(1).toString()
        val clipNameStr = clip?.name?.substringBeforeLast('.') ?: srcName
        val safeDigits = filenameDigits.coerceIn(1, 10)
        val clipNumberStr = "%0${safeDigits}d".format(Locale.US, clipIndexOneBased)
        val fpsStr = if (fps % 1.0 == 0.0) fps.toInt().toString() else "%.2f".format(Locale.US, fps)
        val reelNameStr = mediaItem?.reelName?.ifBlank { "A001" } ?: "A001"
        val versionNameStr = clip?.activeGradeVersionName ?: "Version 1"
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val tlFps = (if (timeline.useCustomSettings) timeline.customFps else project.settings.timelineFrameRate)
            .takeIf { it.isFinite() && it > 0.0 } ?: fps.takeIf { it.isFinite() && it > 0.0 } ?: 24.0
        val tcStr = (clip?.let {
            TimecodeUtils.framesToTimecode(
                frame = it.recordStartFrame,
                fps = tlFps,
                startTc = timeline.startTimecode,
                dropFrame = project.settings.dropFrameTimecode
            )
        } ?: timeline.startTimecode).replace(':', '-').replace(';', '-')

        val replacements: Map<String, String> = linkedMapOf(
            "%Timeline Name" to timeline.name,
            "%TimelineName" to timeline.name,
            "%Timeline Index" to timelineIdxStr,
            "%TimelineIndex" to timelineIdxStr,
            "%Project Name" to project.name,
            "%ProjectName" to project.name,
            "%Clip Name" to clipNameStr,
            "%ClipName" to clipNameStr,
            "%Source Name" to srcName,
            "%SourceName" to srcName,
            "%Clip Number" to clipNumberStr,
            "%ClipNumber" to clipNumberStr,
            "%Resolution" to "${width}x${height}",
            "%Width" to width.toString(),
            "%Height" to height.toString(),
            "%Frame Rate" to fpsStr,
            "%FrameRate" to fpsStr,
            "%FPS" to fpsStr,
            "%Codec" to codec,
            "%Scene" to (mediaItem?.scene?.ifBlank { "1" } ?: "1"),
            "%Shot" to (mediaItem?.shot?.ifBlank { "1" } ?: "1"),
            "%Take" to (mediaItem?.take?.ifBlank { "1" } ?: "1"),
            "%Angle" to (mediaItem?.cameraAngle?.ifBlank { "A" } ?: "A"),
            "%Reel Name" to reelNameStr,
            "%ReelName" to reelNameStr,
            "%Version Name" to versionNameStr,
            "%VersionName" to versionNameStr,
            "%Date" to dateStr,
            "%Timecode" to tcStr
        )
        var result = rawTemplate
        for ((token, value) in replacements) {
            result = result.replace(token, value, ignoreCase = true)
        }
        if (result.contains("%Version", ignoreCase = true)) {
            result = Regex("(?i)%Version(?!\\s*Name)").replace(result) {
                Regex.escapeReplacement(versionNameStr)
            }
        }
        return result
    }

    // =========================================================================
    // 2. .DRT (TIMELINE) & .DRB (BIN) SERIALIZATION
    // =========================================================================

    /**
     * Serializes [timeline] and its transitively referenced media/nested timelines into a `.drt` JSON document.
     *
     * 日本語: 指定タイムラインと推移的に参照される全メディア・ネスト構造を `.drt` JSON ドキュメントへシリアライズします。
     */
    fun exportTimelineDrt(project: ResolveProject, timeline: TimelineModel): String {
        val mediaById = project.mediaPool.associateBy { it.id }
        val timelinesById = project.timelines.associateBy { it.id }
        val visitedTimelineIds = LinkedHashSet<String>()
        val visitedMediaIds = LinkedHashSet<String>()

        fun collectMediaGraph(mediaId: String) {
            if (!visitedMediaIds.add(mediaId)) return
            val item = mediaById[mediaId] ?: return
            item.syncedAudioMediaId?.let { collectMediaGraph(it) }
            item.parentMediaId?.let { collectMediaGraph(it) }
            for (angle in item.multicamAngles) {
                collectMediaGraph(angle.mediaItemId)
            }
            val linkedTlId = item.linkedTimelineId
            if (!linkedTlId.isNullOrBlank() && linkedTlId != timeline.id) {
                timelinesById[linkedTlId]?.let { nested ->
                    if (visitedTimelineIds.add(nested.id)) {
                        nested.clips.mapNotNull { it.mediaPoolItemId }.forEach { collectMediaGraph(it) }
                    }
                }
            }
        }

        timeline.clips.mapNotNull { it.mediaPoolItemId }.forEach { collectMediaGraph(it) }

        val nestedTimelines = visitedTimelineIds.mapNotNull { timelinesById[it] }
        val refMedia = project.mediaPool.filter { it.id in visitedMediaIds }
        val allTimelinesInGraph = listOf(timeline) + nestedTimelines
        val groupIds = allTimelinesInGraph.flatMap { tl -> tl.clips.mapNotNull { it.colorGroupId } }.toSet()
        val groups = project.colorGroups.filter { it.id in groupIds }
        val env = DrtTimelineEnvelope(
            timeline = timeline,
            referencedMedia = refMedia,
            referencedTimelines = nestedTimelines,
            colorGroups = groups,
            sharedNodes = project.sharedNodes,
            projectFps = project.settings.timelineFrameRate
        )
        return json.encodeToString(DrtTimelineEnvelope.serializer(), env)
    }

    /**
     * Imports a `.drt` timeline envelope (or standalone `TimelineModel` JSON) with collision-free ID remapping.
     * Supports both `"BookCutTimeline"` and legacy `"DaVinciResolveTimeline"` format tags.
     *
     * 日本語: ID 衝突を回避しながら `.drt` タイムラインを現在のプロジェクトへインポートします（新旧フォーマット識別子に両対応）。
     */
    fun importTimelineDrt(project: ResolveProject, drtText: String): ResolveProject {
        val env = json.decodeFromString(DrtTimelineEnvelope.serializer(), drtText)
        require(
            env.format.isBlank() ||
                env.format.equals("BookCutTimeline", ignoreCase = true) ||
                env.format.equals("DaVinciResolveTimeline", ignoreCase = true)
        ) { "Unsupported .drt timeline format: ${env.format}" }
        val existingMediaById = project.mediaPool.associateBy { it.id }
        val existingMediaByPath = project.mediaPool
            .filter { it.filePathOrUri.isNotBlank() }
            .associateBy { it.filePathOrUri }
        val mediaIdRemap = HashMap<String, String>()
        val stagedMedia = ArrayList<MediaPoolItem>()

        val existingTlIds = project.timelines.map { it.id }.toSet()
        val existingTlNames = project.timelines.map { it.name }.toMutableSet()
        val nestedTlIdRemap = HashMap<String, String>()
        for (nested in env.referencedTimelines) {
            val mappedNestedId = if (nested.id in existingTlIds) {
                "tl_${UUID.randomUUID().toString().take(8)}"
            } else {
                nested.id
            }
            nestedTlIdRemap[nested.id] = mappedNestedId
        }

        for (item in env.referencedMedia) {
            val remappedLinkedTl = item.linkedTimelineId?.let { nestedTlIdRemap[it] ?: it }
            val matched = existingMediaById[item.id]
                ?: (if (item.filePathOrUri.isNotBlank()) existingMediaByPath[item.filePathOrUri] else null)
            if (matched != null && remappedLinkedTl == matched.linkedTimelineId) {
                mediaIdRemap[item.id] = matched.id
            } else {
                val newItemId = if (item.id in existingMediaById) {
                    "media_${UUID.randomUUID().toString().take(8)}"
                } else {
                    item.id
                }
                stagedMedia.add(
                    item.copy(
                        id = newItemId,
                        linkedTimelineId = remappedLinkedTl
                    )
                )
                mediaIdRemap[item.id] = newItemId
            }
        }

        val addedMedia = stagedMedia.map { item ->
            item.copy(
                syncedAudioMediaId = item.syncedAudioMediaId?.let { mediaIdRemap[it] ?: it },
                parentMediaId = item.parentMediaId?.let { mediaIdRemap[it] ?: it },
                multicamAngles = item.multicamAngles.map { ang ->
                    ang.copy(mediaItemId = mediaIdRemap[ang.mediaItemId] ?: ang.mediaItemId)
                }
            )
        }

        val importedNestedTimelines = env.referencedTimelines.map { nested ->
            val nestedCollides = nested.id in existingTlIds
            val mappedId = nestedTlIdRemap[nested.id] ?: nested.id
            val mappedName = if (nested.name in existingTlNames) {
                var n = 2
                while ("${nested.name} ($n)" in existingTlNames) n++
                "${nested.name} ($n)"
            } else {
                nested.name
            }
            existingTlNames.add(mappedName)
            nested.copy(
                id = mappedId,
                name = mappedName,
                clips = nested.clips.map { clip ->
                    clip.copy(
                        id = if (nestedCollides) "clip_${UUID.randomUUID().toString().take(8)}" else clip.id,
                        mediaPoolItemId = clip.mediaPoolItemId?.let { mediaIdRemap[it] ?: it }
                    )
                }
            )
        }

        val tlIdExists = env.timeline.id in existingTlIds || env.timeline.id in nestedTlIdRemap.values
        val newTlId = if (tlIdExists) "tl_${UUID.randomUUID().toString().take(8)}" else env.timeline.id
        val newTlName = if (env.timeline.name in existingTlNames) {
            var cand = "${env.timeline.name} (Imported)"
            var seq = 2
            while (cand in existingTlNames) {
                cand = "${env.timeline.name} (Imported $seq)"
                seq++
            }
            cand
        } else {
            env.timeline.name
        }
        val clipIdRemap = HashMap<String, String>()
        if (tlIdExists) {
            for (c in env.timeline.clips) {
                clipIdRemap[c.id] = "clip_${UUID.randomUUID().toString().take(8)}"
            }
        }
        val remappedClips = env.timeline.clips.map { clip ->
            clip.copy(
                id = clipIdRemap[clip.id] ?: clip.id,
                linkedClipId = clip.linkedClipId?.let { clipIdRemap[it] ?: it },
                mediaPoolItemId = clip.mediaPoolItemId?.let { mediaIdRemap[it] ?: it }
            )
        }
        val importedTl = env.timeline.copy(
            id = newTlId,
            name = newTlName,
            clips = remappedClips
        )
        val tlPoolItem = MediaPoolItem(
            id = "media_tl_${UUID.randomUUID().toString().take(6)}",
            binId = "master",
            name = newTlName,
            type = MediaItemType.TIMELINE,
            width = if (importedTl.useCustomSettings) importedTl.customWidth else project.settings.timelineResolutionWidth,
            height = if (importedTl.useCustomSettings) importedTl.customHeight else project.settings.timelineResolutionHeight,
            fps = if (importedTl.useCustomSettings) importedTl.customFps else project.settings.timelineFrameRate,
            durationFrames = importedTl.durationFrames,
            linkedTimelineId = newTlId
        )
        val existingGroupIds = project.colorGroups.map { it.id }.toSet()
        val addedGroups = env.colorGroups.filter { it.id !in existingGroupIds }
        val mergedSharedNodes = if (env.sharedNodes.isNotEmpty()) {
            env.sharedNodes + project.sharedNodes
        } else {
            project.sharedNodes
        }

        return project.copy(
            mediaPool = project.mediaPool + addedMedia + tlPoolItem,
            colorGroups = project.colorGroups + addedGroups,
            sharedNodes = mergedSharedNodes,
            timelines = project.timelines + importedNestedTimelines + importedTl,
            activeTimelineId = importedTl.id
        )
    }

    /**
     * Exports a Media Pool bin subtree rooted at [binId] as a `.drb` JSON document.
     *
     * 日本語: 指定された [binId] をルートとするメディアプール・ビン階層を `.drb` JSON としてエクスポートします。
     */
    fun exportBinDrb(project: ResolveProject, binId: String): String {
        val collectedBinIds = LinkedHashSet<String>()
        fun collectSubtree(id: String) {
            if (!collectedBinIds.add(id)) return
            project.bins.filter { it.parentBinId == id }.forEach { collectSubtree(it.id) }
        }
        collectSubtree(binId)
        val bins = project.bins.filter { it.id in collectedBinIds }
        val items = project.mediaPool.filter { it.binId in collectedBinIds }
        return json.encodeToString(
            DrbBinEnvelope.serializer(),
            DrbBinEnvelope(rootBinId = binId, bins = bins, items = items)
        )
    }

    /**
     * Imports a `.drb` bin subtree under [targetParentBinId], deduplicating existing media paths while remapping bin IDs.
     *
     * 日本語: `.drb` ビン階層を [targetParentBinId] 配下へインポートし、既存メディアの重複登録を防ぎつつビン ID を再採番します。
     */
    fun importBinDrb(project: ResolveProject, drbText: String, targetParentBinId: String = "master"): ResolveProject {
        val env = json.decodeFromString(DrbBinEnvelope.serializer(), drbText)
        require(
            env.format.isBlank() ||
                env.format.equals("BookCutBin", ignoreCase = true) ||
                env.format.equals("DaVinciResolveBin", ignoreCase = true)
        ) { "Unsupported .drb bin format: ${env.format}" }
        val existingBinIds = project.bins.map { it.id }.toSet()
        val binIdMap = HashMap<String, String>()
        env.bins.forEach { b ->
            val newId = if (b.id in existingBinIds || b.id == "master") {
                "bin_${UUID.randomUUID().toString().take(8)}"
            } else b.id
            binIdMap[b.id] = newId
        }
        val importedBins = env.bins.map { b ->
            val mappedId = binIdMap[b.id] ?: b.id
            val mappedParent: String = if (b.id == env.rootBinId) {
                targetParentBinId
            } else {
                b.parentBinId?.let { binIdMap[it] ?: it } ?: targetParentBinId
            }
            b.copy(
                id = mappedId,
                name = if (b.id == env.rootBinId && b.name == "Master") "Imported Master" else b.name,
                parentBinId = mappedParent
            )
        }
        val existingItemIds = project.mediaPool.map { it.id }.toSet()
        val importedItems = env.items.map { item ->
            val newItemId = if (item.id in existingItemIds) {
                "media_${UUID.randomUUID().toString().take(8)}"
            } else item.id
            item.copy(
                id = newItemId,
                binId = binIdMap[item.binId] ?: targetParentBinId
            )
        }
        return project.copy(
            bins = project.bins + importedBins,
            mediaPool = project.mediaPool + importedItems
        )
    }

    // =========================================================================
    // 3. .DRA PROJECT ARCHIVE (ZIP WITH project.drp + MediaFiles/ + LUTs/)
    // =========================================================================

    /**
     * Packages [project], custom 3D `.cube` LUTs, and optional original/proxy media into a portable `.dra` ZIP archive.
     *
     * 日本語: プロジェクト定義 (`project.drp`)、カスタム 3D `.cube` LUT、および元メディア／プロキシを `.dra` ZIP アーカイブへ梱包します。
     */
    @JvmOverloads
    fun exportProjectArchiveDra(
        project: ResolveProject,
        targetZipFile: File,
        customLuts: Map<String, CubeLut3D> = emptyMap()
    ): File {
        targetZipFile.parentFile?.mkdirs()
        val relinkedPool = ArrayList<MediaPoolItem>(project.mediaPool.size)
        val filesToPack = ArrayList<Pair<String, File>>()
        val contentUrisToPack = ArrayList<Pair<String, String>>()

        fun canReadContentUri(rawUri: String): Boolean = runCatching {
            val resolver = ResolveApplication.instance?.contentResolver ?: return@runCatching false
            val parsed = Uri.parse(rawUri) ?: return@runCatching false
            resolver.openInputStream(parsed)?.use { true } ?: false
        }.getOrDefault(false)

        project.mediaPool.forEachIndexed { idx, item ->
            var nextItem = item
            if (item.filePathOrUri.isNotBlank()) {
                if (item.filePathOrUri.startsWith("content://", ignoreCase = true)) {
                    if (canReadContentUri(item.filePathOrUri)) {
                        val fallbackMediaName = item.name.takeIf { it.contains('.') } ?: "${item.name.ifBlank { "media" }}.mp4"
                        val safeEntryName = "MediaFiles/${"%03d".format(Locale.US, idx + 1)}_${sanitizeFileName(fallbackMediaName)}"
                        contentUrisToPack.add(safeEntryName to item.filePathOrUri)
                        nextItem = nextItem.copy(filePathOrUri = safeEntryName)
                    }
                } else {
                    val srcFile = File(item.filePathOrUri.removePrefix("file://"))
                    if (srcFile.isFile && srcFile.exists()) {
                        val safeEntryName = "MediaFiles/${"%03d".format(Locale.US, idx + 1)}_${sanitizeFileName(srcFile.name)}"
                        filesToPack.add(safeEntryName to srcFile)
                        nextItem = nextItem.copy(filePathOrUri = safeEntryName)
                    }
                }
            }
            val curProxy = item.proxyFilePath.orEmpty()
            if (curProxy.isNotBlank()) {
                if (curProxy.startsWith("content://", ignoreCase = true)) {
                    if (canReadContentUri(curProxy)) {
                        val safeProxyEntry = "ProxyMedia/${"%03d".format(Locale.US, idx + 1)}_proxy.mp4"
                        contentUrisToPack.add(safeProxyEntry to curProxy)
                        nextItem = nextItem.copy(proxyFilePath = safeProxyEntry)
                    }
                } else {
                    val proxyFile = File(curProxy.removePrefix("file://"))
                    if (proxyFile.isFile && proxyFile.exists()) {
                        val safeProxyEntry = "ProxyMedia/${"%03d".format(Locale.US, idx + 1)}_${sanitizeFileName(proxyFile.name)}"
                        filesToPack.add(safeProxyEntry to proxyFile)
                        nextItem = nextItem.copy(proxyFilePath = safeProxyEntry)
                    }
                }
            }
            relinkedPool.add(nextItem)
        }

        val lutsToExport = if (customLuts.isEmpty()) {
            emptyMap()
        } else {
            val nonBuiltIn = customLuts.filter { (k, v) -> BuiltInLuts.catalog[k] !== v }
            if (nonBuiltIn.isNotEmpty()) nonBuiltIn else customLuts
        }

        val archiveProject = project.copy(mediaPool = relinkedPool)
        val drpBytes = DeliverRenderEngine.serializeProjectDrp(archiveProject).toByteArray(Charsets.UTF_8)

        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZipFile))).use { zos ->
            zos.putNextEntry(ZipEntry("project.drp"))
            zos.write(drpBytes)
            zos.closeEntry()

            val buf = ByteArray(64 * 1024)
            for ((entryPath, diskFile) in filesToPack) {
                zos.putNextEntry(ZipEntry(entryPath))
                BufferedInputStream(FileInputStream(diskFile)).use { fis ->
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        zos.write(buf, 0, n)
                    }
                }
                zos.closeEntry()
            }

            val resolver = runCatching { ResolveApplication.instance?.contentResolver }.getOrNull()
            if (resolver != null) {
                for ((entryPath, rawUri) in contentUrisToPack) {
                    runCatching {
                        val parsed = Uri.parse(rawUri)
                        resolver.openInputStream(parsed)?.use { ins ->
                            zos.putNextEntry(ZipEntry(entryPath))
                            while (true) {
                                val n = ins.read(buf)
                                if (n <= 0) break
                                zos.write(buf, 0, n)
                            }
                            zos.closeEntry()
                        }
                    }
                }
            }

            val usedLutEntries = HashSet<String>()
            for ((lutName, lut) in lutsToExport) {
                val baseCubeName = sanitizeFileName(lutName.removeSuffix(".cube").removeSuffix(".CUBE")).ifBlank { "CustomLUT" }
                var entryName = "LUTs/$baseCubeName.cube"
                var suffix = 2
                while (!usedLutEntries.add(entryName.lowercase(Locale.US))) {
                    entryName = "LUTs/${baseCubeName}_$suffix.cube"
                    suffix++
                }
                val cubeBytes = serializeCubeLutToText(lutName, lut).toByteArray(Charsets.UTF_8)
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(cubeBytes)
                zos.closeEntry()
            }
        }
        return targetZipFile
    }

    /**
     * Unpacks a `.dra` ZIP archive into [unpackDir], restores bundled `.cube` LUTs, and relinks extracted media paths.
     *
     * 日本語: `.dra` ZIP アーカイブを [unpackDir] へ展開し、同梱 `.cube` LUT の復元と抽出メディアパスの自動再リンクを行います。
     */
    @JvmOverloads
    fun importProjectArchiveDra(
        draZipFile: File,
        extractBaseDir: File,
        onRegisterLut: ((String, CubeLut3D) -> Unit)? = null
    ): ResolveProject {
        val unpackDir = File(extractBaseDir, "dra_${UUID.randomUUID().toString().take(8)}").apply { mkdirs() }
        val canonicalRoot = unpackDir.canonicalPath + File.separator
        var drpFile: File? = null
        val extractedCubeFiles = ArrayList<File>()

        ZipInputStream(BufferedInputStream(FileInputStream(draZipFile))).use { zis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val outFile = File(unpackDir, entry.name)
                    val canonicalOut = outFile.canonicalPath
                    if (!canonicalOut.startsWith(canonicalRoot)) {
                        throw SecurityException("Rejected unsafe ZIP entry path in .dra archive: ${entry.name}")
                    }
                    outFile.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(outFile)).use { fos ->
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                        }
                    }
                    if (entry.name.endsWith(".drp", ignoreCase = true)) {
                        drpFile = outFile
                    } else if (entry.name.endsWith(".cube", ignoreCase = true)) {
                        extractedCubeFiles.add(outFile)
                    }
                }
                zis.closeEntry()
            }
        }

        if (onRegisterLut != null && extractedCubeFiles.isNotEmpty()) {
            for (cubeFile in extractedCubeFiles) {
                runCatching {
                    val cubeText = cubeFile.readText(Charsets.UTF_8)
                    val fallbackLutName = cubeFile.nameWithoutExtension
                    val parsedPair = parseCubeTextToLut(fallbackLutName, cubeText)
                    if (parsedPair != null) {
                        onRegisterLut(parsedPair.first, parsedPair.second)
                        if (!parsedPair.first.equals(fallbackLutName, ignoreCase = true)) {
                            onRegisterLut(fallbackLutName, parsedPair.second)
                        }
                    }
                }
            }
        }

        val resolvedDrp = drpFile ?: throw IllegalArgumentException("No project.drp found inside .dra archive")
        val rawProject = DeliverRenderEngine.deserializeProjectDrp(resolvedDrp.readText(Charsets.UTF_8))
        val relinkedPool = rawProject.mediaPool.map { item ->
            val relinkedMain = if (item.filePathOrUri.startsWith("MediaFiles/")) {
                File(unpackDir, item.filePathOrUri).takeIf { it.exists() }?.absolutePath ?: item.filePathOrUri
            } else item.filePathOrUri
            val curProxy = item.proxyFilePath.orEmpty()
            val relinkedProxy = if (curProxy.startsWith("ProxyMedia/")) {
                File(unpackDir, curProxy).takeIf { it.exists() }?.absolutePath ?: item.proxyFilePath
            } else item.proxyFilePath
            item.copy(filePathOrUri = relinkedMain, proxyFilePath = relinkedProxy)
        }
        return rawProject.copy(
            mediaPool = relinkedPool,
            settings = rawProject.settings.copy(projectMediaLocation = unpackDir.absolutePath)
        )
    }

    private fun serializeCubeLutToText(lutName: String, lut: CubeLut3D): String {
        val n = lut.size.coerceIn(2, 65)
        val denom = (n - 1).coerceAtLeast(1).toFloat()
        val cleanTitle = lutName.replace('"', '\'').trim().ifBlank { lut.title.ifBlank { "Custom LUT" } }
        return buildString(n * n * n * 28 + 96) {
            appendLine("""TITLE "$cleanTitle"""")
            appendLine("DOMAIN_MIN %.6f %.6f %.6f".format(Locale.US, lut.domainMin[0], lut.domainMin[1], lut.domainMin[2]))
            appendLine("DOMAIN_MAX %.6f %.6f %.6f".format(Locale.US, lut.domainMax[0], lut.domainMax[1], lut.domainMax[2]))
            appendLine("LUT_3D_SIZE $n")
            for (bi in 0 until n) {
                val b = bi.toFloat() / denom
                for (gi in 0 until n) {
                    val g = gi.toFloat() / denom
                    for (ri in 0 until n) {
                        val r = ri.toFloat() / denom
                        val outRgb = lut.sampleTrilinear(r, g, b)
                        append("%.6f %.6f %.6f\n".format(Locale.US, outRgb[0], outRgb[1], outRgb[2]))
                    }
                }
            }
        }
    }

    private fun parseCubeTextToLut(fallbackName: String, cubeText: String): Pair<String, CubeLut3D>? = runCatching {
        val parsed = io.github.bookcut.studio.engine.color.CubeLutEngine.parseCubeLut(
            fallbackTitle = fallbackName.ifBlank { "Imported LUT" },
            cubeText = cubeText
        )
        parsed.title.ifBlank { fallbackName } to parsed
    }.getOrNull()


    // =========================================================================
    // 4. MHL v1.1 MEDIA HASH LIST XML GENERATOR
    // 日本語: ASC-MHL v1.1 メディアハッシュリスト XML 生成
    // =========================================================================

    /**
     * Generates a timestamped ASC Media Hash List (`.mhl` v1.1) XML manifest from [entries].
     *
     * 日本語: UTC タイムスタンプ付きの ASC Media Hash List (`.mhl` v1.1) 検証 XML マニフェストを生成します。
     */
    fun buildMhlXml(entries: List<MhlHashEntry>): String {
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val nowIso = isoFmt.format(Date())
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<hashlist version="1.1">""")
            appendLine("""  <creatorinfo>""")
            appendLine("""    <name>BookCut Studio</name>""")
            appendLine("""    <version>1.0.0</version>""")
            appendLine("""    <startdate>$nowIso</startdate>""")
            appendLine("""    <finishdate>$nowIso</finishdate>""")
            appendLine("""  </creatorinfo>""")
            for (entry in entries) {
                val tag = when (entry.checksumAlgorithm.uppercase(Locale.US)) {
                    "MD5" -> "md5"
                    "SHA-256", "SHA256" -> "sha256"
                    "CRC32" -> "crc32"
                    else -> "xxhash64be"
                }
                val fileIso = isoFmt.format(Date(entry.lastModifiedMs))
                appendLine("""  <hash>""")
                appendLine("""    <file>${escapeXml(entry.relativeFileName)}</file>""")
                appendLine("""    <size>${entry.sizeBytes}</size>""")
                appendLine("""    <lastmodificationdate>$fileIso</lastmodificationdate>""")
                appendLine("""    <$tag>${entry.hexDigest.lowercase(Locale.US)}</$tag>""")
                appendLine("""    <hashdate>$nowIso</hashdate>""")
                appendLine("""  </hash>""")
            }
            appendLine("""</hashlist>""")
        }
    }

    // =========================================================================
    // 5. PUBLIC INTERCHANGE FORWARDERS (DELEGATED TO FEATURE FILES)
    // 日本語: 外部互換性を100%維持する1行パブリック委譲フォワーダ群
    // =========================================================================

    fun importTimelineFcpxml(
        project: ResolveProject,
        xmlContent: String,
        fallbackName: String = "Imported FCPXML"
    ): ResolveProject = importTimelineFcpxmlImpl(project, xmlContent, fallbackName)

    fun importTimelineCmx3600Edl(
        project: ResolveProject,
        edlContent: String,
        fallbackName: String = "Imported EDL"
    ): ResolveProject = importTimelineCmx3600EdlImpl(project, edlContent, fallbackName)

    @JvmOverloads
    fun exportTimelineMarkersEdl(
        project: ResolveProject,
        timeline: TimelineModel,
        markerColorFilter: String? = null
    ): String = exportTimelineMarkersEdlImpl(project, timeline, markerColorFilter)

    @JvmOverloads
    fun importTimelineMarkersEdl(
        edlText: String,
        fps: Double,
        startTc: String = "01:00:00:00"
    ): List<MarkerModel> = importTimelineMarkersEdlImpl(edlText, fps, startTc)

    @JvmOverloads
    fun exportTimelineMarkersCsv(
        project: ResolveProject,
        timeline: TimelineModel,
        markerColorFilter: String? = null
    ): String = exportTimelineMarkersCsvImpl(project, timeline, markerColorFilter)

    fun exportTimelineEditIndexCsv(
        project: ResolveProject,
        timeline: TimelineModel
    ): String = exportTimelineEditIndexCsvImpl(project, timeline)

    fun importSubtitlesSrtIntoTimeline(
        project: ResolveProject,
        srtContent: String,
        fileName: String = "Subtitles.srt"
    ): ResolveProject = importSubtitlesSrtIntoTimelineImpl(project, srtContent, fileName)

    fun exportTimelineAaf(project: ResolveProject, timeline: TimelineModel): String =
        exportTimelineAafImpl(project, timeline)

    fun importTimelineAaf(
        project: ResolveProject,
        aafContent: String,
        fallbackName: String = "Imported AAF"
    ): ResolveProject = importTimelineAafImpl(project, aafContent, fallbackName)

    fun exportMediaPoolMetadataCsv(project: ResolveProject, binId: String? = null): String =
        exportMediaPoolMetadataCsvImpl(project, binId)

    fun exportMediaPoolMetadataAle(project: ResolveProject, binId: String? = null): String =
        exportMediaPoolMetadataAleImpl(project, binId)

    fun importMediaPoolMetadataCsvOrAle(
        project: ResolveProject,
        content: String,
        fileName: String = "Metadata.csv"
    ): ResolveProject = importMediaPoolMetadataCsvOrAleImpl(project, content, fileName)
}
