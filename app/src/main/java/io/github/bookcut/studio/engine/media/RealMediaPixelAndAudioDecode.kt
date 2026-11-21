package io.github.bookcut.studio.engine.media

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import io.github.bookcut.studio.ResolveApplication
import io.github.bookcut.studio.core.model.InputScalingPreset
import io.github.bookcut.studio.core.model.MediaItemType
import io.github.bookcut.studio.core.model.MediaPoolItem
import io.github.bookcut.studio.core.model.ProxyHandlingMode
import io.github.bookcut.studio.core.model.TimelineClip
import io.github.bookcut.studio.core.model.TimelineModel
import io.github.bookcut.studio.core.model.TrackType
import io.github.bookcut.studio.core.state.ResolveViewModelImpl
import io.github.bookcut.studio.engine.audio.AudioWaveformCache
import io.github.bookcut.studio.engine.audio.RealAudioDecoder
import io.github.bookcut.studio.engine.gfx.OgrafAndLottieEngine
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Video frame pixel decoding, subclip/proxy/container target resolution, still native-aspect decoding,
 * and waveform cross-correlation sync for [RealMediaDecoder].
 *
 * Pipeline overview:
 * - Resolves subclip source offsets, Optimized Media, and Proxy Handling modes (`PREFER_PROXIES`,
 *   `PREFER_CAMERA_ORIGINALS`, `DISABLE_ALL_PROXIES`) with automatic availability verification.
 * - Orchestrates multi-tier frame decoding: LRU exact/scrub pixel caches, sequential hardware
 *   `MediaExtractor` + `MediaCodec` streaming ([SequentialVideoStreamDecoder]) during active playback,
 *   pooled `MediaMetadataRetriever` random access during scrubbing, and native OGraf/Lottie rasterization.
 * - Computes zero-mean normalized Pearson cross-correlation over sub-frame RMS audio envelopes to
 *   align camera scratch audio with external field recorders (`computeWaveformSyncOffsetFramesImpl`).
 *
 * [RealMediaDecoder] の映像フレームピクセルデコード・サブクリップ/プロキシ解決・ネイティブ比率静止画デコード・
 * 波形相互相関オーディオ同期パイプライン。
 *
 * パイプライン概要:
 * - サブクリップ開始オフセット、最適化メディア、プロキシ優先モードを解決し、オフライン時は自動フォールバックします。
 * - LRU ピクセルキャッシュ、連続再生時のハードウェア `MediaExtractor` + `MediaCodec` ストリームデコーダ
 *   ([SequentialVideoStreamDecoder])、スクラブ時のプール済み `MediaMetadataRetriever`、および OGraf/Lottie
 *   ラスタライザを精度モード ([DecodePrecision]) に応じて最適に切り替えます。
 * - ゼロ平均正規化相互相関（ピアソン相関＋エネルギー重み付け）により、カメラ内蔵音声と外部レコーダー音声の
 *   フレーム単位の同期オフセットを算出します。
 */

/**
 * Checks whether a `content://` URI or local file path is readable, caching results with short TTL.
 * `content://` URI またはローカルファイルが読み取り可能か検査し、短い TTL で結果をキャッシュします。
 */
internal fun RealMediaDecoder.isMediaSourceAvailable(ctx: Context?, uriOrPath: String): Boolean {
    val trimmed = uriOrPath.trim()
    if (trimmed.isEmpty()) return false
    val appCtx = if (trimmed.startsWith("content://", ignoreCase = true)) {
        ctx ?: ResolveApplication.instance ?: return true
    } else {
        null
    }
    val nowMs = System.currentTimeMillis()
    mediaAvailabilityCache[trimmed]?.let { (cachedAtMs, available) ->
        val ttl = if (available) MEDIA_AVAILABILITY_TTL_MS else MEDIA_UNAVAILABLE_TTL_MS
        if (nowMs - cachedAtMs in 0L..ttl) {
            return available
        }
    }
    val available = if (trimmed.startsWith("content://", ignoreCase = true)) {
        val pfdOk = runCatching {
            appCtx!!.contentResolver.openFileDescriptor(Uri.parse(trimmed), "r")?.use { pfd ->
                pfd.statSize != 0L
            } ?: false
        }.getOrDefault(false)
        if (pfdOk) {
            true
        } else {
            runCatching {
                appCtx!!.contentResolver.openInputStream(Uri.parse(trimmed))?.use { stream ->
                    stream.read() >= 0
                } ?: false
            }.getOrDefault(false)
        }
    } else {
        val localPath = resolveLocalPath(trimmed)
        if (localPath.isEmpty()) {
            false
        } else {
            runCatching {
                val f = File(localPath)
                f.exists() && f.isFile && f.length() > 0L
            }.getOrDefault(false)
        }
    }
    if (mediaAvailabilityCache.size > 512) {
        mediaAvailabilityCache.clear()
    }
    mediaAvailabilityCache[trimmed] = nowMs to available
    return available
}

/**
 * Resolves subclip frame offsets, parent media items, Optimized Media, and Proxy file substitution.
 * サブクリップのフレームオフセット・親メディア・最適化メディア・プロキシパス置換を一括解決します。
 */
internal fun RealMediaDecoder.resolveSubclipAndProxyTargetImpl(
    item: MediaPoolItem,
    requestedFrameIndex: Long,
    preferProxy: Boolean = true,
    mediaPool: Collection<MediaPoolItem>? = null,
    proxyHandlingMode: ProxyHandlingMode = if (preferProxy) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.DISABLE_ALL_PROXIES,
    useOptimizedMedia: Boolean = false,
    context: Context? = null
): Triple<MediaPoolItem, String, Long> {
    if (mediaPool != null) {
        registerMediaPoolItems(mediaPool)
    }
    if (item.id.isNotBlank()) {
        knownMediaItemsById[item.id] = item
    }

    val parentItem: MediaPoolItem? = item.parentMediaId?.takeIf { it.isNotBlank() }?.let { pid ->
        mediaPool?.firstOrNull { it.id == pid } ?: knownMediaItemsById[pid]
    }

    val isSubclip = item.type == MediaItemType.SUBCLIP || item.subclipInFrame > 0L || item.subclipOutFrame != null
    val subIn = item.subclipInFrame.coerceAtLeast(0L)
    val subOut = item.subclipOutFrame
    val localClamped: Long = if (isSubclip) {
        if (subOut != null && subOut > subIn) {
            requestedFrameIndex.coerceIn(0L, (subOut - subIn - 1L).coerceAtLeast(0L))
        } else if (item.durationFrames > 0L) {
            requestedFrameIndex.coerceIn(0L, (item.durationFrames - 1L).coerceAtLeast(0L))
        } else {
            requestedFrameIndex.coerceAtLeast(0L)
        }
    } else {
        requestedFrameIndex.coerceAtLeast(0L)
    }

    val baseUri = item.filePathOrUri.trim().ifBlank { parentItem?.filePathOrUri?.trim().orEmpty() }
    val ownProxy = item.proxyFilePath?.trim()?.takeIf { it.isNotBlank() }
    val parentProxy = parentItem?.proxyFilePath?.trim()?.takeIf { it.isNotBlank() }
    val candidateProxy = ownProxy ?: parentProxy
    val ownOptimized = item.optimizedMediaFilePath?.trim()?.takeIf { it.isNotBlank() }
    val parentOptimized = parentItem?.optimizedMediaFilePath?.trim()?.takeIf { it.isNotBlank() }
    val candidateOptimized = ownOptimized ?: parentOptimized
    val ctx = context ?: ResolveApplication.instance

    // Authoritative media resolution priority:
    // 1. Optimized Media (if enabled & available)
    // 2. Proxy Handling Mode (`Prefer Proxies` vs `Prefer Camera Originals` vs `Disable All Proxies`)
    val activeUri = if (useOptimizedMedia && !candidateOptimized.isNullOrBlank() && isMediaSourceAvailable(ctx, candidateOptimized)) {
        candidateOptimized
    } else {
        when (proxyHandlingMode) {
            ProxyHandlingMode.PREFER_PROXIES -> {
                if (!candidateProxy.isNullOrBlank() && isMediaSourceAvailable(ctx, candidateProxy)) {
                    candidateProxy
                } else {
                    baseUri
                }
            }
            ProxyHandlingMode.PREFER_CAMERA_ORIGINALS -> {
                if (baseUri.isNotBlank() && isMediaSourceAvailable(ctx, baseUri)) {
                    baseUri
                } else if (!candidateProxy.isNullOrBlank() && isMediaSourceAvailable(ctx, candidateProxy)) {
                    candidateProxy
                } else {
                    baseUri
                }
            }
            ProxyHandlingMode.DISABLE_ALL_PROXIES -> baseUri
        }
    }

    val parentOrigUri = parentItem?.filePathOrUri?.trim()
    val isSubclipOwnTranscode = isSubclip && activeUri.isNotBlank() && (
        (ownProxy != null && activeUri == ownProxy && ownProxy != item.filePathOrUri.trim() && ownProxy != parentOrigUri && ownProxy != parentProxy) ||
            (ownOptimized != null && activeUri == ownOptimized && ownOptimized != item.filePathOrUri.trim() && ownOptimized != parentOrigUri && ownOptimized != parentOptimized)
        )

    val effectiveFrameOnSource: Long = if (isSubclip) {
        if (isSubclipOwnTranscode) {
            localClamped
        } else {
            val shifted = subIn + localClamped
            if (subOut != null && subOut > subIn) {
                shifted.coerceIn(subIn, (subOut - 1L).coerceAtLeast(subIn))
            } else {
                shifted
            }
        }
    } else {
        localClamped
    }

    val mergedPattern = if (activeUri.isNotBlank()) {
        ""
    } else {
        item.proceduralPatternId.ifBlank {
            parentItem?.proceduralPatternId.orEmpty()
        }.takeUnless { it == "color_bars" }.orEmpty()
    }
    val maxSourceDuration = when {
        isSubclipOwnTranscode -> item.durationFrames.coerceAtLeast(1L)
        parentItem != null && parentItem.durationFrames > 0L -> parentItem.durationFrames
        isSubclip -> max(item.subclipOutFrame ?: 0L, item.subclipInFrame + item.durationFrames.coerceAtLeast(1L))
        else -> item.durationFrames
    }
    val resolvedNativeFps = item.nativeFps.takeIf { it.isFinite() && it > 0.0 }
        ?: parentItem?.nativeFps?.takeIf { it.isFinite() && it > 0.0 }
        ?: 0.0
    val effectiveItem = item.copy(
        filePathOrUri = activeUri,
        proceduralPatternId = mergedPattern,
        durationFrames = maxSourceDuration,
        width = if (item.width > 0) item.width else (parentItem?.width ?: 1920),
        height = if (item.height > 0) item.height else (parentItem?.height ?: 1080),
        fps = if (item.fps > 0.0) item.fps else (parentItem?.fps ?: 24.0),
        nativeFps = resolvedNativeFps
    )
    return Triple(effectiveItem, activeUri, effectiveFrameOnSource)
}

/**
 * Recursively resolves representative poster media and source frame for nested Timeline, Compound, Multicam, or Photo Album items.
 * ネストされたタイムライン・複合クリップ・マルチカム・フォトアルバムの代表ポスターフレームを再帰解決します。
 */
internal fun RealMediaDecoder.resolveContainerPosterTarget(
    item: MediaPoolItem,
    requestedFrameIndex: Long,
    mediaPool: Collection<MediaPoolItem>?,
    timelines: Collection<TimelineModel>? = null,
    multicamAngleIndex: Int = 0,
    depth: Int = 0
): Pair<MediaPoolItem, Long>? {
    if (depth >= 4) return null
    val activeProj = ResolveViewModelImpl.activeController?.uiState?.value?.activeProject
    val pool = mediaPool ?: activeProj?.mediaPool.orEmpty()
    val tls = timelines ?: activeProj?.timelines.orEmpty()
    fun lookupMedia(id: String?): MediaPoolItem? {
        if (id.isNullOrBlank() || id == item.id) return null
        return pool.firstOrNull { it.id == id } ?: knownMediaItemsById[id]
    }
    return when (item.type) {
        MediaItemType.TIMELINE, MediaItemType.COMPOUND_CLIP -> {
            val tl = tls.firstOrNull {
                (item.linkedTimelineId != null && it.id == item.linkedTimelineId) ||
                    (item.linkedTimelineId == null && it.name == item.name)
            } ?: return null
            val videoClips = tl.clips.filter {
                it.trackType == TrackType.VIDEO && it.enabled && it.mediaPoolItemId != null && it.mediaPoolItemId != item.id
            }.sortedWith(compareByDescending<TimelineClip> { it.trackIndex }.thenBy { it.recordStartFrame })
            val probeFrame = if (requestedFrameIndex >= 0L) requestedFrameIndex else tl.playheadFrame
            val repClip = videoClips.firstOrNull { probeFrame in it.recordStartFrame until it.recordEndFrame }
                ?: videoClips.minByOrNull { it.recordStartFrame }
                ?: return null
            val repMedia = lookupMedia(repClip.mediaPoolItemId) ?: return null
            val sampleTlFrame = probeFrame.coerceIn(
                repClip.recordStartFrame,
                (repClip.recordEndFrame - 1L).coerceAtLeast(repClip.recordStartFrame)
            )
            val srcFrame = repClip.computeSourceFrameAt(sampleTlFrame).coerceAtLeast(0L)
            if (repMedia.type == MediaItemType.MULTICAM_CLIP ||
                repMedia.type == MediaItemType.COMPOUND_CLIP ||
                repMedia.type == MediaItemType.TIMELINE
            ) {
                resolveContainerPosterTarget(
                    item = repMedia,
                    requestedFrameIndex = srcFrame,
                    mediaPool = pool,
                    timelines = tls,
                    multicamAngleIndex = repClip.activeMulticamVideoAngle,
                    depth = depth + 1
                )
            } else {
                repMedia to srcFrame
            }
        }
        MediaItemType.PHOTO_ALBUM -> {
            val album = activeProj?.photoAlbums?.firstOrNull {
                (item.linkedPhotoAlbumId != null && it.id == item.linkedPhotoAlbumId) ||
                    (item.linkedPhotoAlbumId == null && it.name == item.name)
            } ?: return null
            val targetPhotoId = album.selectedPhotoMediaId ?: album.photoMediaIds.firstOrNull() ?: return null
            val photoItem = lookupMedia(targetPhotoId) ?: return null
            photoItem to 0L
        }
        MediaItemType.MULTICAM_CLIP -> {
            val safeAngleIdx = multicamAngleIndex.coerceAtLeast(0)
            val probe = requestedFrameIndex.coerceAtLeast(0L)
            val linkedTl = item.linkedTimelineId?.let { tid -> tls.firstOrNull { it.id == tid } }
            if (linkedTl != null) {
                val targetTrackIdx = safeAngleIdx + 1
                val trackClips = linkedTl.clips
                    .filter {
                        it.trackType == TrackType.VIDEO &&
                            it.enabled &&
                            it.trackIndex == targetTrackIdx &&
                            it.mediaPoolItemId != null &&
                            it.mediaPoolItemId != item.id
                    }
                    .sortedBy { it.recordStartFrame }
                val nestedClip = trackClips.firstOrNull { probe in it.recordStartFrame until it.recordEndFrame }
                    ?: trackClips.lastOrNull { probe >= it.recordStartFrame }
                    ?: trackClips.firstOrNull()
                val nestedMedia = nestedClip?.let { lookupMedia(it.mediaPoolItemId) }
                if (nestedClip != null && nestedMedia != null) {
                    val rawSrc = nestedClip.computeSourceFrameAt(probe)
                    val maxValid = (nestedMedia.durationFrames - 1L).coerceAtLeast(0L)
                    val clamped = if (nestedMedia.durationFrames > 0L) rawSrc.coerceIn(0L, maxValid) else rawSrc.coerceAtLeast(0L)
                    return nestedMedia to clamped
                }
            }
            val matchingAngles = item.multicamAngles.filter { it.angleIndex == safeAngleIdx }
            val chosenAngle = matchingAngles.firstOrNull { ang ->
                val m = lookupMedia(ang.mediaItemId)
                val availDur = ((m?.durationFrames ?: 0L) - ang.syncOffsetFrames).coerceAtLeast(1L)
                probe >= ang.timelineStartOffsetFrames && probe < ang.timelineStartOffsetFrames + availDur
            } ?: matchingAngles.lastOrNull { probe >= it.timelineStartOffsetFrames }
                ?: matchingAngles.firstOrNull()
                ?: item.multicamAngles.getOrNull(safeAngleIdx)
                ?: item.multicamAngles.firstOrNull()
                ?: return null
            val angleItem = lookupMedia(chosenAngle.mediaItemId) ?: return null
            val rawFrame = probe - chosenAngle.timelineStartOffsetFrames + chosenAngle.syncOffsetFrames
            val maxValid = (angleItem.durationFrames - 1L).coerceAtLeast(0L)
            val clampedFrame = if (angleItem.durationFrames > 0L) rawFrame.coerceIn(0L, maxValid) else rawFrame.coerceAtLeast(0L)
            angleItem to clampedFrame
        }
        else -> null
    }
}

/**
 * Decodes a timeline filmstrip thumbnail `IntArray` (`ARGB_8888`), falling back across cache, retriever, and stream decoder.
 * タイムラインフィルムストリップ用の `ARGB_8888` サムネイル配列をキャッシュ・Retriever・ストリームデコーダから取得します。
 */
internal fun RealMediaDecoder.decodeFilmstripThumbnailOrNullImpl(
    context: Context?,
    item: MediaPoolItem?,
    frameIndex: Long,
    width: Int,
    height: Int,
    scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_FULL_FRAME_WITH_CROP,
    mediaPool: Collection<MediaPoolItem>? = null,
    multicamAngleIndex: Int = 0,
    timelines: Collection<TimelineModel>? = null,
    proxyHandlingMode: ProxyHandlingMode = ResolveViewModelImpl.activeController?.uiState?.value?.activeProject?.settings?.proxyHandlingModeEnum
        ?: ProxyHandlingMode.PREFER_PROXIES,
    useOptimizedMedia: Boolean = true
): IntArray? {
    if (item == null || item.type == MediaItemType.AUDIO) return null
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val ctx = context ?: ResolveApplication.instance
    if (item.type == MediaItemType.MULTICAM_CLIP ||
        item.type == MediaItemType.COMPOUND_CLIP ||
        item.type == MediaItemType.TIMELINE ||
        item.type == MediaItemType.PHOTO_ALBUM
    ) {
        val resolvedContainer = resolveContainerPosterTarget(
            item = item,
            requestedFrameIndex = frameIndex.coerceAtLeast(0L),
            mediaPool = mediaPool,
            timelines = timelines,
            multicamAngleIndex = multicamAngleIndex
        )
        if (resolvedContainer != null && resolvedContainer.first.id != item.id) {
            return decodeFilmstripThumbnailOrNull(
                context = ctx,
                item = resolvedContainer.first,
                frameIndex = resolvedContainer.second,
                width = w,
                height = h,
                scalingPreset = scalingPreset,
                mediaPool = mediaPool,
                multicamAngleIndex = 0,
                timelines = timelines,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia
            )
        }
    }
    val (resolvedItem, uriOrPath, targetSourceFrame) = resolveSubclipAndProxyTarget(
        item = item,
        requestedFrameIndex = frameIndex,
        preferProxy = proxyHandlingMode == ProxyHandlingMode.PREFER_PROXIES,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        context = ctx
    )
    if (uriOrPath.isBlank()) {
        if (resolvedItem.proceduralPatternId.isNotBlank()) {
            return generateProceduralWithSourceAttributes(
                patternId = resolvedItem.proceduralPatternId,
                dstW = w,
                dstH = h,
                frameIndex = targetSourceFrame,
                scalingPreset = scalingPreset,
                item = resolvedItem
            )
        }
        return null
    }
    val isStill = resolvedItem.type == MediaItemType.STILL_IMAGE ||
        resolvedItem.type == MediaItemType.RAW_PHOTO ||
        hasStillOrRawExtension(uriOrPath)
    val clampedFrame = if (isStill) {
        0L
    } else if (resolvedItem.durationFrames > 0L) {
        targetSourceFrame.coerceIn(0L, (resolvedItem.durationFrames - 1L).coerceAtLeast(0L))
    } else {
        targetSourceFrame.coerceAtLeast(0L)
    }
    val attrTag = sourceVideoAttrCacheTag(resolvedItem)
    val exactKey = "$uriOrPath|$w|$h|$clampedFrame|${scalingPreset.name}$attrTag|EXACT"
    val scrubKey = "$uriOrPath|$w|$h|$clampedFrame|${scalingPreset.name}$attrTag|SCRUB"
    getCachedPixels(exactKey)?.let { return it.copyOf() }
    getCachedPixels(scrubKey)?.let { return it.copyOf() }

    val decoded = if (isStill) {
        decodeStillOrRawScaledPixels(ctx, uriOrPath, w, h, scalingPreset, resolvedItem)
    } else {
        decodeVideoFramePixelsInternal(
            ctx = ctx,
            item = resolvedItem,
            uriOrPath = uriOrPath,
            frameIndex = clampedFrame,
            dstW = w,
            dstH = h,
            scalingPreset = scalingPreset,
            precision = DecodePrecision.THUMBNAIL,
            exactKey = exactKey,
            scrubKey = scrubKey
        ) ?: SequentialVideoStreamDecoder.acquirePlaybackFrame(
            context = ctx,
            item = resolvedItem,
            frameIndex = clampedFrame,
            dstW = w,
            dstH = h,
            scalingPreset = scalingPreset,
            allowWaitMs = 240L,
            exactPtsRequired = false,
            streamOwnerKey = "thumb_${resolvedItem.id}"
        )?.also { streamed ->
            if (streamed.size == w * h) {
                putCachedPixels(scrubKey, streamed)
            }
        }
    }
    if (decoded != null) return decoded

    val fallbackProxyUri = item.proxyFilePath?.trim()?.takeIf { it.isNotBlank() }
        ?: item.parentMediaId?.takeIf { it.isNotBlank() }?.let { pid ->
            (mediaPool?.firstOrNull { it.id == pid } ?: knownMediaItemsById[pid])?.proxyFilePath?.trim()?.takeIf { it.isNotBlank() }
        }
    if (proxyHandlingMode == ProxyHandlingMode.PREFER_CAMERA_ORIGINALS &&
        !fallbackProxyUri.isNullOrBlank() &&
        fallbackProxyUri != uriOrPath &&
        isMediaSourceAvailable(ctx, fallbackProxyUri)
    ) {
        return decodeFilmstripThumbnailOrNull(
            context = ctx,
            item = item,
            frameIndex = frameIndex,
            width = w,
            height = h,
            scalingPreset = scalingPreset,
            mediaPool = mediaPool,
            multicamAngleIndex = multicamAngleIndex,
            timelines = timelines,
            proxyHandlingMode = ProxyHandlingMode.PREFER_PROXIES,
            useOptimizedMedia = false
        )
    }
    return null
}

/**
 * Master NLE frame pixel decoder routing across OGraf/Lottie, still/RAW, `SequentialVideoStreamDecoder` (`MediaCodec`),
 * pooled `MediaMetadataRetriever`, procedural generators, and Media Offline slates.
 *
 * 精度モード ([DecodePrecision]) に応じて OGraf/Lottie・静止画/RAW・`MediaCodec` 連続ストリーム・
 * プール済み `MediaMetadataRetriever`・プロシージャル生成・Media Offline スレートを切り替える中核フレームデコーダ。
 */
internal fun RealMediaDecoder.decodeFramePixelsImpl(
    context: Context?,
    item: MediaPoolItem?,
    frameIndex: Long,
    width: Int,
    height: Int,
    scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
    precision: DecodePrecision = DecodePrecision.FAST_SCRUB,
    preferProxy: Boolean = true,
    mediaPool: Collection<MediaPoolItem>? = null,
    proxyHandlingMode: ProxyHandlingMode = if (preferProxy) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.DISABLE_ALL_PROXIES,
    useOptimizedMedia: Boolean = false,
    streamOwnerKey: String? = null
): IntArray {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val inSceneCutBatch = activeSceneCutBatchCount.get() > 0 && w == 160 && h == 90 && precision == DecodePrecision.PLAYBACK_STREAM
    val isSceneCutStream = streamOwnerKey?.startsWith("scenecut_") == true || inSceneCutBatch
    val effectiveStreamOwnerKey = when {
        !isSceneCutStream -> streamOwnerKey
        streamOwnerKey != null && streamOwnerKey.startsWith("scenecut_") -> streamOwnerKey
        else -> "scenecut_${streamOwnerKey ?: item?.id ?: "tl"}"
    }
    if (precision == DecodePrecision.PLAYBACK_STREAM && !isSceneCutStream) {
        lastPlaybackStreamMs = System.currentTimeMillis()
    }

    if (item == null) {
        return IntArray(w * h) { 0xFF000000.toInt() }
    }
    if (item.type == MediaItemType.AUDIO) {
        return generateAudioSlatePixels(w, h, frameIndex)
    }

    val ctx = context ?: ResolveApplication.instance
    val (resolvedItem, uriOrPath, targetSourceFrame) = resolveSubclipAndProxyTarget(
        item = item,
        requestedFrameIndex = frameIndex,
        preferProxy = preferProxy,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        context = ctx
    )

    // Native OGraf (.ograf / .ograf.json / MediaItemType.OGRAF) & Lottie (.lottie / Bodymovin .json / MediaItemType.LOTTIE)
    val uriLower = uriOrPath.lowercase(Locale.US)
    val isOgrafSource = resolvedItem.type == MediaItemType.OGRAF ||
        item.type == MediaItemType.OGRAF ||
        uriLower.endsWith(".ograf") ||
        uriLower.endsWith(".ograf.json")
    if (isOgrafSource) {
        val safeFps = sanitizeFps(resolvedItem.fps, 24.0)
        val clipDur = resolvedItem.durationFrames.coerceAtLeast(1L)
        val manifest = resolvedItem.ografManifest
            ?: item.ografManifest
            ?: (if (uriOrPath.isNotBlank()) {
                readMediaTextUtf8(ctx, uriOrPath)?.let { OgrafAndLottieEngine.parseOgrafManifestJson(it, resolvedItem.name) }
            } else null)
            ?: OgrafAndLottieEngine.findTemplateManifest(resolvedItem.id, OgrafAndLottieEngine.builtInStarterPackages(), resolvedItem)
        if (manifest != null) {
            return OgrafAndLottieEngine.renderOgrafFrame(
                manifest = manifest,
                values = manifest.defaultValuesMap(),
                scheduledActions = manifest.buildInitialSchedule(clipDur, safeFps),
                localFrame = targetSourceFrame.coerceAtLeast(0L),
                clipDurationFrames = clipDur,
                fps = safeFps,
                width = w,
                height = h,
                looping = false
            )
        }
    }

    val isLottieCandidate = resolvedItem.type == MediaItemType.LOTTIE ||
        item.type == MediaItemType.LOTTIE ||
        uriLower.endsWith(".lottie") ||
        (uriLower.endsWith(".json") && !uriLower.endsWith(".ograf.json"))
    if (isLottieCandidate) {
        val lottieJson = resolvedItem.lottieJsonPayload?.takeIf { it.isNotBlank() }
            ?: item.lottieJsonPayload?.takeIf { it.isNotBlank() }
            ?: (if (uriOrPath.isNotBlank()) readMediaTextUtf8(ctx, uriOrPath) else null)
        if (!lottieJson.isNullOrBlank() &&
            (resolvedItem.type == MediaItemType.LOTTIE || item.type == MediaItemType.LOTTIE || uriLower.endsWith(".lottie") || OgrafAndLottieEngine.isLottieJson(lottieJson))
        ) {
            val safeFps = sanitizeFps(resolvedItem.fps, 24.0)
            return OgrafAndLottieEngine.renderLottieFrame(
                lottieJson = lottieJson,
                localFrame = targetSourceFrame.coerceAtLeast(0L),
                fps = safeFps,
                width = w,
                height = h,
                looping = true
            )
        }
    }

    if (uriOrPath.isBlank()) {
        resolveContainerPosterTarget(item, targetSourceFrame, mediaPool)?.let { (childMedia, childFrame) ->
            return decodeFramePixels(
                context = ctx,
                item = childMedia,
                frameIndex = childFrame,
                width = w,
                height = h,
                scalingPreset = scalingPreset,
                precision = precision,
                preferProxy = preferProxy,
                mediaPool = mediaPool,
                proxyHandlingMode = proxyHandlingMode,
                useOptimizedMedia = useOptimizedMedia,
                streamOwnerKey = streamOwnerKey
            )
        }
        if (item.type == MediaItemType.TIMELINE || item.type == MediaItemType.COMPOUND_CLIP) {
            return generateEmptyTimelineSlatePixels(w, h)
        }
        if (resolvedItem.proceduralPatternId.isNotBlank()) {
            return generateProceduralWithSourceAttributes(
                patternId = resolvedItem.proceduralPatternId,
                dstW = w,
                dstH = h,
                frameIndex = targetSourceFrame,
                scalingPreset = scalingPreset,
                item = resolvedItem
            )
        }
        return IntArray(w * h) { 0xFF000000.toInt() }
    }

    val isStill = resolvedItem.type == MediaItemType.STILL_IMAGE ||
        resolvedItem.type == MediaItemType.RAW_PHOTO ||
        hasStillOrRawExtension(uriOrPath)

    val clampedFrame = if (isStill) {
        0L
    } else if (resolvedItem.durationFrames > 0L) {
        targetSourceFrame.coerceIn(0L, (resolvedItem.durationFrames - 1L).coerceAtLeast(0L))
    } else {
        targetSourceFrame.coerceAtLeast(0L)
    }

    val frameByteSize = w.toLong() * h.toLong() * 4L
    val canUsePixelCache = frameByteSize <= MAX_SINGLE_CACHED_FRAME_BYTES && !isSceneCutStream
    val attrTag = sourceVideoAttrCacheTag(resolvedItem)
    val exactKey = "$uriOrPath|$w|$h|$clampedFrame|${scalingPreset.name}$attrTag|EXACT"
    val scrubKey = "$uriOrPath|$w|$h|$clampedFrame|${scalingPreset.name}$attrTag|SCRUB"

    if (canUsePixelCache) {
        getCachedPixels(exactKey)?.let { return it.copyOf() }
    }

    // Detect consecutive forward frame progression (real-time playback OR export / proxy transcode)
    val ownerTag = effectiveStreamOwnerKey?.takeIf { it.isNotBlank() } ?: uriOrPath
    val streamSeqKey = "$ownerTag|$uriOrPath|$w|$h|${scalingPreset.name}$attrTag"
    val prevDecodedFrame = if (!isStill) lastDecodedFrameByStreamKey[streamSeqKey] else null
    if (!isStill) {
        if (lastDecodedFrameByStreamKey.size > 64) {
            lastDecodedFrameByStreamKey.clear()
        }
        lastDecodedFrameByStreamKey[streamSeqKey] = clampedFrame
    }
    val isConsecutiveForward = prevDecodedFrame != null && clampedFrame in (prevDecodedFrame + 1L)..(prevDecodedFrame + 2L)

    // Hardware MediaCodec sequential stream path during transport playback, frame-accurate decode, OR consecutive export/proxy frames
    if (!isStill && (precision == DecodePrecision.PLAYBACK_STREAM || isConsecutiveForward || precision == DecodePrecision.FRAME_ACCURATE)) {
        val waitMs = when {
            isSceneCutStream -> 350L
            precision == DecodePrecision.PLAYBACK_STREAM -> 26L
            precision == DecodePrecision.FRAME_ACCURATE && (isConsecutiveForward || clampedFrame == 0L) -> 2_500L
            precision == DecodePrecision.FRAME_ACCURATE -> 1_200L
            else -> 42L
        }
        val exactPtsOnly = precision == DecodePrecision.FRAME_ACCURATE || isSceneCutStream
        SequentialVideoStreamDecoder.acquirePlaybackFrame(
            context = ctx,
            item = resolvedItem,
            frameIndex = clampedFrame,
            dstW = w,
            dstH = h,
            scalingPreset = scalingPreset,
            allowWaitMs = waitMs,
            exactPtsRequired = exactPtsOnly,
            streamOwnerKey = effectiveStreamOwnerKey
        )?.let { streamed ->
            if (streamed.size == w * h) {
                // Cache single-frame random seeks, but avoid copying sequential forward video frames into pixelFrameCache
                if (canUsePixelCache && precision == DecodePrecision.FRAME_ACCURATE && !isConsecutiveForward) {
                    putCachedPixels(exactKey, streamed)
                }
                return streamed
            }
        }
    }

    if (canUsePixelCache && precision != DecodePrecision.FRAME_ACCURATE && precision != DecodePrecision.PLAYBACK_STREAM) {
        getCachedPixels(scrubKey)?.let { cachedScrub ->
            if (precision == DecodePrecision.FAST_SCRUB) {
                scheduleBackgroundExactFrameFill(ctx, resolvedItem, clampedFrame, w, h, scalingPreset, exactKey)
            }
            return cachedScrub.copyOf()
        }
    }

    val decoded: IntArray? = if (isStill) {
        decodeStillOrRawScaledPixels(ctx, uriOrPath, w, h, scalingPreset, resolvedItem)
    } else {
        decodeVideoFramePixelsInternal(
            ctx = ctx,
            item = resolvedItem,
            uriOrPath = uriOrPath,
            frameIndex = clampedFrame,
            dstW = w,
            dstH = h,
            scalingPreset = scalingPreset,
            precision = precision,
            exactKey = exactKey,
            scrubKey = scrubKey
        )
    }

    val resolvedDecoded: IntArray? = if (decoded == null && !isStill) {
        // Seamless MediaExtractor + MediaCodec fallback when in-process MediaMetadataRetriever cannot open
        // the container/path (e.g. binder-accessible paths or codecs only exposed via MediaCodec).
        SequentialVideoStreamDecoder.acquirePlaybackFrame(
            context = ctx,
            item = resolvedItem,
            frameIndex = clampedFrame,
            dstW = w,
            dstH = h,
            scalingPreset = scalingPreset,
            allowWaitMs = 1_200L,
            exactPtsRequired = precision == DecodePrecision.FRAME_ACCURATE || isSceneCutStream,
            streamOwnerKey = effectiveStreamOwnerKey ?: "fallback_${w}x${h}"
        )?.also { fb ->
            if (canUsePixelCache && fb.size == w * h) {
                if (precision == DecodePrecision.FRAME_ACCURATE) putCachedPixels(exactKey, fb)
                else putCachedPixels(scrubKey, fb)
            }
        }
    } else {
        decoded
    }

    if (resolvedDecoded != null && resolvedDecoded.size == w * h) {
        if (canUsePixelCache && (isStill || precision == DecodePrecision.FRAME_ACCURATE)) {
            putCachedPixels(exactKey, resolvedDecoded)
            return resolvedDecoded.copyOf()
        }
        return resolvedDecoded
    }

    // If camera original decode failed while Prefer Camera Originals is active, fall back seamlessly to proxy media if available
    val fallbackProxyUri = item.proxyFilePath?.trim()?.takeIf { it.isNotBlank() }
        ?: item.parentMediaId?.takeIf { it.isNotBlank() }?.let { pid ->
            (mediaPool?.firstOrNull { it.id == pid } ?: knownMediaItemsById[pid])?.proxyFilePath?.trim()?.takeIf { it.isNotBlank() }
        }
    if (proxyHandlingMode == ProxyHandlingMode.PREFER_CAMERA_ORIGINALS &&
        !fallbackProxyUri.isNullOrBlank() &&
        fallbackProxyUri != uriOrPath &&
        isMediaSourceAvailable(ctx, fallbackProxyUri)
    ) {
        return decodeFramePixels(
            context = ctx,
            item = item,
            frameIndex = frameIndex,
            width = w,
            height = h,
            scalingPreset = scalingPreset,
            precision = precision,
            preferProxy = true,
            mediaPool = mediaPool,
            proxyHandlingMode = ProxyHandlingMode.PREFER_PROXIES,
            useOptimizedMedia = false,
            streamOwnerKey = streamOwnerKey
        )
    }

    // If proxy / optimized media decode failed, retry seamlessly with original full-res source path
    val origUri = item.filePathOrUri.trim()
    if (origUri.isNotBlank() && origUri != uriOrPath && proxyHandlingMode != ProxyHandlingMode.DISABLE_ALL_PROXIES) {
        return decodeFramePixels(
            context = ctx,
            item = item,
            frameIndex = frameIndex,
            width = w,
            height = h,
            scalingPreset = scalingPreset,
            precision = precision,
            preferProxy = false,
            mediaPool = mediaPool,
            proxyHandlingMode = ProxyHandlingMode.DISABLE_ALL_PROXIES,
            useOptimizedMedia = false,
            streamOwnerKey = streamOwnerKey
        )
    }

    // Hold nearest cached frame for the same source URI & dimensions if a concurrent cloud SAF read transiently missed
    findAnyCachedPixelsForUriAndSize(uriOrPath, w, h, attrTag)?.let { return it }

    if (ctx != null && !isMediaSourceAvailable(ctx, uriOrPath)) {
        return generateMediaOfflinePixels(w, h)
    }

    if (ctx == null && item.proceduralPatternId.isNotBlank()) {
        return generateProceduralWithSourceAttributes(
            patternId = item.proceduralPatternId,
            dstW = w,
            dstH = h,
            frameIndex = clampedFrame,
            scalingPreset = scalingPreset,
            item = resolvedItem
        )
    }

    return IntArray(w * h) { 0xFF000000.toInt() }
}

/**
 * Decodes a normalized mono PCM / amplitude envelope chunk for waveform cross-correlation
 * (`Auto Sync Audio -> Sync by Waveform` on the Media Page).
 */
internal fun RealMediaDecoder.decodeAudioPcmChunkImpl(
    context: Context?,
    item: MediaPoolItem?,
    sampleRateHz: Int = 400,
    maxDurationSec: Float = 30f,
    mediaPool: Collection<MediaPoolItem>? = null
): FloatArray {
    if (item == null) return FloatArray(0)
    val (resolved, resolvedPath, _) = resolveSubclipAndProxyTarget(
        item = item,
        requestedFrameIndex = 0L,
        preferProxy = false,
        mediaPool = mediaPool,
        context = context
    )
    val safeRate = sampleRateHz.coerceIn(50, 16_000)
    val safeFps = sanitizeFps(item.fps.takeIf { it > 0.0 } ?: resolved.fps, 24.0)
    val isSubclip = item.type == MediaItemType.SUBCLIP || item.subclipInFrame > 0L || item.subclipOutFrame != null
    val subInSec = if (isSubclip) {
        item.subclipInFrame.coerceAtLeast(0L).toDouble() / safeFps
    } else {
        0.0
    }
    val itemDurFrames = if (isSubclip && item.subclipOutFrame != null && item.subclipOutFrame > item.subclipInFrame) {
        (item.subclipOutFrame - item.subclipInFrame).coerceAtLeast(1L)
    } else {
        item.durationFrames.takeIf { it > 0L } ?: resolved.durationFrames.coerceAtLeast(1L)
    }
    val totalSec = (itemDurFrames.toDouble() / safeFps).toFloat()
        .coerceIn(0.25f, maxDurationSec.coerceAtLeast(1f))
    val outCount = (totalSec * safeRate).roundToInt().coerceIn(16, 48_000)

    val ctx = context ?: ResolveApplication.instance
    val decodedOk = if (resolvedPath.isNotBlank()) {
        runCatching { RealAudioDecoder.ensureDecodedBlocking(ctx, resolved) }.getOrDefault(false)
    } else {
        false
    }
    val directEnv = AudioWaveformCache.getDirectEnvelope(resolved)
    if (decodedOk && directEnv != null && directEnv.totalSourceSamples48k > 0L) {
        val totalFrames48k = directEnv.totalSourceSamples48k
        val windowSamples48k = 48_000.0 / safeRate.toDouble()
        val tapStep = max(1.0, windowSamples48k / 32.0)
        val scratch = FloatArray(2)
        return FloatArray(outCount) { idx ->
            val winStart = (subInSec * 48_000.0) + idx.toDouble() * windowSamples48k
            val winEnd = min(totalFrames48k.toDouble(), winStart + windowSamples48k)
            if (winStart >= totalFrames48k.toDouble() || winEnd <= winStart) {
                0f
            } else {
                var sumSq = 0.0
                var taps = 0
                var s = max(0.0, winStart)
                while (s < winEnd) {
                    RealAudioDecoder.readStereoSample48k(ctx, resolved, s, scratch)
                    val l = scratch[0].toDouble()
                    val r = scratch[1].toDouble()
                    sumSq += 0.5 * (l * l + r * r)
                    taps++
                    s += tapStep
                }
                if (taps > 0) sqrt(sumSq / taps.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
            }
        }
    }

    val env = directEnv ?: AudioWaveformCache.getCachedEnvelope(
        item = resolved,
        mediaPool = mediaPool?.toList().orEmpty()
    )
    if (env != null && env.bucketCount > 0) {
        val fullFileDurSec = if (env.totalSourceSamples48k > 0L) {
            (env.totalSourceSamples48k.toDouble() / 48_000.0).coerceAtLeast(0.05)
        } else {
            (resolved.durationFrames.coerceAtLeast(1L).toDouble() / safeFps).coerceAtLeast(0.05)
        }
        val subInFrac = (subInSec / fullFileDurSec).toFloat().coerceIn(0f, 0.999f)
        val subSpanFrac = (totalSec.toDouble() / fullFileDurSec).toFloat()
            .coerceIn(0.001f, (1f - subInFrac).coerceAtLeast(0.001f))
        return FloatArray(outCount) { idx ->
            val f0 = subInFrac + (idx.toFloat() / outCount.toFloat()) * subSpanFrac
            val f1 = subInFrac + ((idx + 1).toFloat() / outCount.toFloat()) * subSpanFrac
            env.samplePeakMono(f0, f1)
        }
    }

    // Deterministic synthetic clap/envelope fallback at real-time scale when operating on unbacked synthetic items
    val seed = (resolved.reelName.ifBlank { resolved.scene.ifBlank { "sync_slate" } }.hashCode() and 0x7FF)
    val clapSec = 1.2f + (seed % 7) * 0.25f
    return FloatArray(outCount) { idx ->
        val sec = subInSec.toFloat() + (idx.toFloat() / safeRate.toFloat())
        val dt = sec - clapSec
        val clap = exp(-(dt * dt) * 180.0).toFloat()
        val body = 0.22f * abs(sin(sec * 7.4 + seed * 0.01)).toFloat()
        (clap + body).coerceIn(0f, 1f)
    }
}

/**
 * Computes best audio sync offset (in video frames) between a camera video item and external audio item
 * using zero-mean normalized cross-correlation over [decodeAudioPcmChunk].
 * Positive return value means the external audio starts `offsetFrames` earlier than the video start
 * (i.e. sample `audio[frame + offsetFrames]` aligns with `video[frame]`).
 */
internal fun RealMediaDecoder.computeWaveformSyncOffsetFramesImpl(
    context: Context?,
    videoItem: MediaPoolItem,
    audioItem: MediaPoolItem,
    fps: Double = videoItem.fps,
    mediaPool: Collection<MediaPoolItem>? = null
): Long {
    val safeFps = sanitizeFps(fps, 24.0)
    val samplesPerFrame = 8
    val envRate = (safeFps * samplesPerFrame).roundToInt().coerceIn(96, 960)
    val vEnv = decodeAudioPcmChunk(context, videoItem, sampleRateHz = envRate, maxDurationSec = 45f, mediaPool = mediaPool)
    val aEnv = decodeAudioPcmChunk(context, audioItem, sampleRateHz = envRate, maxDurationSec = 45f, mediaPool = mediaPool)
    if (vEnv.size < 8 || aEnv.size < 8) return 0L

    val totalEnergyV = vEnv.sumOf { (it * it).toDouble() }.coerceAtLeast(1e-12)
    val totalEnergyA = aEnv.sumOf { (it * it).toDouble() }.coerceAtLeast(1e-12)
    val maxLagSamples = min(max(vEnv.size, aEnv.size) - 12, envRate * 35).coerceAtLeast(0)
    var bestLagSamples = 0
    var bestScore = -1e9

    for (lag in -maxLagSamples..maxLagSamples) {
        val startV = max(0, -lag)
        val endV = min(vEnv.size, aEnv.size - lag)
        val overlap = endV - startV
        if (overlap < 12) continue

        var sumV = 0.0
        var sumA = 0.0
        var winEnergyV = 0.0
        var winEnergyA = 0.0
        for (i in startV until endV) {
            val vv = vEnv[i].toDouble()
            val aa = aEnv[i + lag].toDouble()
            sumV += vv
            sumA += aa
            winEnergyV += vv * vv
            winEnergyA += aa * aa
        }
        // Reject pure-silence sub-windows (which otherwise have 1.0 constant-offset cosine similarity!)
        // and require the overlap window to capture meaningful signal energy from both clips.
        if (winEnergyV < totalEnergyV * 0.05 || winEnergyA < totalEnergyA * 0.05) continue

        val localMeanV = sumV / overlap.toDouble()
        val localMeanA = sumA / overlap.toDouble()
        var cov = 0.0
        var varV = 0.0
        var varA = 0.0
        for (i in startV until endV) {
            val dv = vEnv[i].toDouble() - localMeanV
            val da = aEnv[i + lag].toDouble() - localMeanA
            cov += dv * da
            varV += dv * dv
            varA += da * da
        }
        if (varV <= 1e-8 || varA <= 1e-8) continue
        val pearson = cov / sqrt(varV * varA)
        val energyWeight = sqrt((winEnergyV / totalEnergyV).coerceIn(0.0, 1.0) * (winEnergyA / totalEnergyA).coerceIn(0.0, 1.0))
        val score = pearson * (0.85 + 0.15 * energyWeight)
        if (score > bestScore) {
            bestScore = score
            bestLagSamples = lag
        }
    }
    return (bestLagSamples.toDouble() / samplesPerFrame.toDouble()).roundToLong()
}

/**
 * Decodes a still or RAW photo up to [maxDimension] on its longest edge while applying source orientation and alpha/level attributes.
 * 静止画または RAW 写真を長辺 [maxDimension] 以下でデコードし、回転・反転・データレベル属性を適用します。
 */
internal fun RealMediaDecoder.decodeStillNativeOrMaxPixelsImpl(
    context: Context?,
    item: MediaPoolItem,
    maxDimension: Int = 4096
): Triple<IntArray, Int, Int> {
    val safeMax = maxDimension.coerceIn(64, 8192)
    val ctx = context ?: ResolveApplication.instance
    val uriOrPath = item.filePathOrUri.trim()

    if (uriOrPath.isNotBlank()) {
        val nativeBmp = ensureSoftwareArgbBitmap(decodeOrientedStillBitmap(ctx, uriOrPath, reqW = safeMax, reqH = safeMax))
        if (nativeBmp != null && nativeBmp.width > 0 && nativeBmp.height > 0) {
            try {
                val srcW = nativeBmp.width
                val srcH = nativeBmp.height
                val longest = max(srcW, srcH)
                val scaledCandidate = if (longest > safeMax) {
                    val scale = safeMax.toFloat() / longest.toFloat()
                    val outW = (srcW * scale).roundToInt().coerceAtLeast(1)
                    val outH = (srcH * scale).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(nativeBmp, outW, outH, true) ?: nativeBmp
                } else {
                    nativeBmp
                }
                val finalBmp = ensureSoftwareArgbBitmap(scaledCandidate) ?: nativeBmp
                val outW = finalBmp.width.coerceAtLeast(1)
                val outH = finalBmp.height.coerceAtLeast(1)
                val px = IntArray(outW * outH)
                finalBmp.getPixels(px, 0, outW, 0, 0, outW, outH)
                if (finalBmp !== nativeBmp) finalBmp.recycle()
                return applySourceAttributesToNativePixels(px, outW, outH, item)
            } catch (_: Throwable) {
            } finally {
                runCatching { nativeBmp.recycle() }
            }
        }
    }

    // Procedural fallback for synthetic stills or headless JVM tests
    val rawW = item.width.coerceAtLeast(64)
    val rawH = item.height.coerceAtLeast(64)
    val cap = min(safeMax, 1920)
    val longest = max(rawW, rawH).coerceAtLeast(1)
    val scale = if (longest > cap) cap.toFloat() / longest.toFloat() else 1f
    val w = (rawW * scale).roundToInt().coerceAtLeast(1)
    val h = (rawH * scale).roundToInt().coerceAtLeast(1)
    val fallbackPx = if (uriOrPath.isBlank() && item.proceduralPatternId.isNotBlank()) {
        generateSafeProceduralPixels(
            patternId = item.proceduralPatternId,
            w = w,
            h = h,
            frameIndex = 0L
        )
    } else if (ctx != null && uriOrPath.isNotBlank() && !isMediaSourceAvailable(ctx, uriOrPath)) {
        return Triple(generateMediaOfflinePixels(w, h), w, h)
    } else {
        IntArray(w * h) { 0xFF000000.toInt() }
    }
    return applySourceAttributesToNativePixels(fallbackPx, w, h, item)
}

/**
 * Decodes a still image (`STILL_IMAGE` / `RAW_PHOTO`) at its native aspect ratio bounded by [maxDim]
 * without pre-pillarboxing into `16:9`, returning `(pixels, natW, natH)` or `null` if native dimensions
 * cannot be determined (`mediaItem.width <= 0 || mediaItem.height <= 0` and no bitmap decoded).
 */
internal fun RealMediaDecoder.decodeStillNativeAspectPixelsImpl(
    context: Context?,
    item: MediaPoolItem,
    maxDim: Int,
    mediaPool: Collection<MediaPoolItem>? = null,
    proxyHandlingMode: ProxyHandlingMode = ProxyHandlingMode.PREFER_PROXIES,
    useOptimizedMedia: Boolean = false
): Triple<IntArray, Int, Int>? {
    val safeMax = maxDim.coerceIn(16, 8192)
    val ctx = context ?: ResolveApplication.instance
    val (resolvedItem, uriOrPath, _) = resolveSubclipAndProxyTarget(
        item = item,
        requestedFrameIndex = 0L,
        preferProxy = proxyHandlingMode == ProxyHandlingMode.PREFER_PROXIES,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia,
        context = ctx
    )

    if (uriOrPath.isNotBlank()) {
        val nativeBmp = ensureSoftwareArgbBitmap(
            decodeOrientedStillBitmap(ctx, uriOrPath, reqW = safeMax, reqH = safeMax)
        )
        if (nativeBmp != null && nativeBmp.width > 0 && nativeBmp.height > 0) {
            try {
                val srcW = nativeBmp.width
                val srcH = nativeBmp.height
                val longest = max(srcW, srcH)
                val scaledCandidate = if (longest > safeMax) {
                    val scale = safeMax.toFloat() / longest.toFloat()
                    val outW = (srcW * scale).roundToInt().coerceAtLeast(1)
                    val outH = (srcH * scale).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(nativeBmp, outW, outH, true) ?: nativeBmp
                } else {
                    nativeBmp
                }
                val finalBmp = ensureSoftwareArgbBitmap(scaledCandidate) ?: nativeBmp
                val outW = finalBmp.width.coerceAtLeast(1)
                val outH = finalBmp.height.coerceAtLeast(1)
                val px = IntArray(outW * outH)
                finalBmp.getPixels(px, 0, outW, 0, 0, outW, outH)
                if (finalBmp !== nativeBmp) runCatching { finalBmp.recycle() }
                return applySourceAttributesToNativePixels(px, outW, outH, resolvedItem)
            } catch (_: Throwable) {
            } finally {
                runCatching { nativeBmp.recycle() }
            }
        }
        if (ctx != null && !isMediaSourceAvailable(ctx, uriOrPath)) {
            return null
        }
    }

    if (item.width <= 0 || item.height <= 0) {
        return null
    }
    val rawW = item.width
    val rawH = item.height
    val longest = max(rawW, rawH).coerceAtLeast(1)
    val scale = if (longest > safeMax) safeMax.toFloat() / longest.toFloat() else 1f
    val natW = (rawW * scale).roundToInt().coerceAtLeast(1)
    val natH = (rawH * scale).roundToInt().coerceAtLeast(1)
    val pat = resolvedItem.proceduralPatternId.ifBlank { item.proceduralPatternId }
    if (pat.isNotBlank() && (uriOrPath.isBlank() || ctx == null)) {
        val rawPx = generateSafeProceduralPixels(pat, natW, natH, 0L)
        return applySourceAttributesToNativePixels(rawPx, natW, natH, resolvedItem)
    }
    if (uriOrPath.isBlank()) {
        val blackPx = IntArray(natW * natH) { 0xFF000000.toInt() }
        return applySourceAttributesToNativePixels(blackPx, natW, natH, resolvedItem)
    }
    return null
}

/**
 * Convenience wrapper decoding an `ARGB_8888` Android [Bitmap] via [RealMediaDecoder.decodeFramePixels].
 * [RealMediaDecoder.decodeFramePixels] を用いて `ARGB_8888` の [Bitmap] を生成するラッパー関数。
 */
internal fun RealMediaDecoder.decodeBitmapImpl(
    context: Context?,
    item: MediaPoolItem?,
    frameIndex: Long,
    width: Int,
    height: Int,
    scalingPreset: InputScalingPreset = InputScalingPreset.SCALE_ENTIRE_IMAGE_TO_FIT,
    precision: DecodePrecision = DecodePrecision.THUMBNAIL,
    preferProxy: Boolean = true,
    mediaPool: Collection<MediaPoolItem>? = null,
    proxyHandlingMode: ProxyHandlingMode = if (preferProxy) ProxyHandlingMode.PREFER_PROXIES else ProxyHandlingMode.DISABLE_ALL_PROXIES,
    useOptimizedMedia: Boolean = false
): Bitmap {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    val px = decodeFramePixels(
        context = context,
        item = item,
        frameIndex = frameIndex,
        width = w,
        height = h,
        scalingPreset = scalingPreset,
        precision = precision,
        preferProxy = preferProxy,
        mediaPool = mediaPool,
        proxyHandlingMode = proxyHandlingMode,
        useOptimizedMedia = useOptimizedMedia
    )
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}
